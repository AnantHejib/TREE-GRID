"""Regression tests for evaluation math and fail-closed model promotion.

Run: python -m unittest discover -s training/yolo11s_seg -p 'test_*.py'
No trained model, training run, network access or GPU is used by these tests.
"""

import csv
import hashlib
import math
import sys
import tempfile
import unittest
from pathlib import Path
from types import SimpleNamespace
from unittest.mock import patch

import cv2
import numpy as np

from evaluate_boundaries import (
    centre_band_errors, centre_band_width, cylinder_dbh_cm, evaluate, load_measurements,
)
from validation_gate import Thresholds, deploy_validated_artifact, deployment_failures


def passing_metrics(artifact: bytes = b"candidate") -> dict:
    return dict(
        runtime="exported_litert", evaluated_artifact_sha256=hashlib.sha256(artifact).hexdigest(),
        mask_map50=0.9, mean_boundary_f1=0.9, median_centre_width_error=0.04,
        dbh_mae_cm=0.7, dbh_p95_error_cm=1.9, rejection_rate=0.05,
        false_positive_rate=0.0, dbh_samples=35, negative_images=10,
        missing_measurements=0, invalid_truth_images=0,
    )


class DeploymentGateTests(unittest.TestCase):
    def test_good_exported_candidate_passes(self):
        self.assertEqual([], deployment_failures(passing_metrics(), Thresholds()))

    def test_non_finite_thresholds_are_not_a_gate_bypass(self):
        with self.assertRaises(ValueError):
            Thresholds(max_dbh_mae_cm=float("nan"))
        with self.assertRaises(ValueError):
            Thresholds(min_dbh_samples=0)

    def test_pytorch_metrics_cannot_promote_export(self):
        report = passing_metrics()
        report["runtime"] = "pytorch_diagnostic"
        self.assertTrue(deployment_failures(report, Thresholds()))

    def test_nan_missing_coverage_and_high_rejection_do_not_pass(self):
        for key, value in (("dbh_mae_cm", float("nan")), ("dbh_p95_error_cm", None),
                           ("missing_measurements", 1), ("rejection_rate", 0.4),
                           ("invalid_truth_images", 1), ("negative_images", 0), ("dbh_samples", 2)):
            with self.subTest(key=key):
                report = passing_metrics()
                report[key] = value
                self.assertTrue(deployment_failures(report, Thresholds()))

    def test_rejected_candidate_preserves_existing_app_weights(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            source, destination = root / "candidate.tflite", root / "deployed.tflite"
            source.write_bytes(b"candidate")
            destination.write_bytes(b"existing")
            for evaluation_only, report in ((True, passing_metrics()), (False, {})):
                with self.assertRaises(RuntimeError):
                    deploy_validated_artifact(source, destination, report, Thresholds(), evaluation_only)
                self.assertEqual(b"existing", destination.read_bytes())

    def test_artifact_change_after_evaluation_prevents_copy(self):
        with tempfile.TemporaryDirectory() as directory:
            source, destination = Path(directory) / "candidate.tflite", Path(directory) / "app.tflite"
            source.write_bytes(b"different")
            with self.assertRaisesRegex(RuntimeError, "changed after evaluation"):
                deploy_validated_artifact(source, destination, passing_metrics(), Thresholds())
            self.assertFalse(destination.exists())

    def test_passed_exact_candidate_is_copied(self):
        with tempfile.TemporaryDirectory() as directory:
            source = Path(directory) / "candidate.tflite"
            destination = Path(directory) / "assets" / "app.tflite"
            source.write_bytes(b"candidate")
            deploy_validated_artifact(source, destination, passing_metrics(), Thresholds())
            self.assertEqual(b"candidate", destination.read_bytes())


class MeasurementEvaluationTests(unittest.TestCase):
    def setUp(self):
        self.truth = np.zeros((100, 100), dtype=bool)
        self.truth[:, 30:70] = True

    def test_pixel_width_and_each_boundary_are_measured(self):
        predicted = np.zeros_like(self.truth)
        predicted[:, 33:73] = True
        errors = centre_band_errors(predicted, self.truth)
        self.assertEqual(40, centre_band_width(predicted))
        self.assertEqual(0, errors["width_error"])
        self.assertEqual(3, errors["left_error_px"])
        self.assertEqual(3, errors["right_error_px"])

    def test_missing_middle_row_is_not_skipped(self):
        predicted = self.truth.copy()
        predicted[50, :] = False
        self.assertIsNone(centre_band_width(predicted))
        self.assertIsNone(centre_band_errors(predicted, self.truth))

    def test_disconnected_stems_and_clipped_edges_are_rejected(self):
        for start, end in ((45, 55), (0, 31)):
            predicted = self.truth.copy()
            if start == 0:
                predicted[:, start:end] = True
            else:
                predicted[:, start:end] = False
            self.assertIsNone(centre_band_width(predicted))

    def test_known_cylinder_and_distance_scaling(self):
        distance, radius, focal = 2.0, 0.2, 1200.0
        width = 2 * focal * math.tan(math.asin(radius / (distance + radius)))
        self.assertAlmostEqual(40, cylinder_dbh_cm(distance, width, focal))
        self.assertAlmostEqual(42, cylinder_dbh_cm(distance * 1.05, width, focal))

    def test_invalid_geometry_is_rejected(self):
        for distance in (0, -1, float("nan"), float("inf")):
            with self.assertRaises(ValueError):
                cylinder_dbh_cm(distance, 100, 1000)

    def test_metadata_rejects_unconfirmed_height_and_duplicate_ids(self):
        row = dict(image_id="tree.jpg", distance_m=2, focal_length_px=1000, dbh_cm=30,
                   image_width_px=100, image_height_px=100, phone_id="phone", site_id="site",
                   tree_id="tree", breast_height_confirmed="true")
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / "measurements.csv"
            for rows in ([{**row, "breast_height_confirmed": "false"}], [row, row],
                         [{**row, "distance_m": "nan"}]):
                with path.open("w", newline="", encoding="utf-8") as stream:
                    writer = csv.DictWriter(stream, fieldnames=list(row))
                    writer.writeheader()
                    writer.writerows(rows)
                with self.assertRaises(ValueError):
                    load_measurements(path)

    def test_model_misses_are_reported_even_without_measurement_metadata(self):
        # Fake inference only tests accounting; it does not claim model quality.
        with tempfile.TemporaryDirectory() as directory:
            dataset = Path(directory)
            image_dir, mask_dir = dataset / "images/test", dataset / "masks/test"
            image_dir.mkdir(parents=True)
            mask_dir.mkdir(parents=True)
            image = image_dir / "tree.png"
            cv2.imwrite(str(image), np.zeros((100, 100, 3), dtype=np.uint8))
            cv2.imwrite(str(mask_dir / "tree.png"), self.truth.astype(np.uint8) * 255)
            artifact = dataset / "fixture.tflite"
            artifact.write_bytes(b"fake-model-for-accounting-test")
            result = SimpleNamespace(path=str(image), masks=None)
            fake_model = SimpleNamespace(predict=lambda **kwargs: iter([result]))
            with patch.dict(sys.modules, {"ultralytics": SimpleNamespace(YOLO=lambda *a, **k: fake_model)}):
                report = evaluate(artifact, dataset, "test", 640, "cpu")
            self.assertEqual(1, report["missing_measurements"])
            self.assertEqual(1, report["rejections"])
            self.assertEqual(1.0, report["rejection_rate"])
            self.assertEqual(0, report["dbh_samples"])
            self.assertNotIn("dbh_mae_cm", report)
            self.assertTrue(deployment_failures(report, Thresholds()))


if __name__ == "__main__":
    unittest.main()

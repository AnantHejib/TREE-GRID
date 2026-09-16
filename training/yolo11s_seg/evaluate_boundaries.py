"""Evaluate segmentation quality with DBH-oriented trunk edge metrics."""

from __future__ import annotations

import argparse
import csv
import hashlib
import json
import math
import os
from pathlib import Path

import cv2
import numpy as np

os.environ.setdefault("YOLO_CONFIG_DIR", str(Path(__file__).with_name(".ultralytics")))

def parse_args() -> argparse.Namespace:
    parser = argparse.ArgumentParser()
    parser.add_argument("weights", type=Path)
    parser.add_argument("--dataset", type=Path, default=Path(__file__).with_name("dataset"))
    parser.add_argument("--split", choices=("val", "test"), default="test")
    parser.add_argument("--imgsz", type=int, default=640)
    parser.add_argument("--device", default=None)
    parser.add_argument("--output", type=Path)
    parser.add_argument("--measurements", type=Path, help="CSV with image_id,distance_m,focal_length_px,dbh_cm")
    return parser.parse_args()


def binary_boundary(mask: np.ndarray) -> np.ndarray:
    kernel = np.ones((3, 3), np.uint8)
    return cv2.morphologyEx(mask.astype(np.uint8), cv2.MORPH_GRADIENT, kernel).astype(bool)


def boundary_f1(prediction: np.ndarray, truth: np.ndarray, tolerance: int) -> float:
    pred_edge = binary_boundary(prediction)
    true_edge = binary_boundary(truth)
    if not pred_edge.any() and not true_edge.any():
        return 1.0
    if not pred_edge.any() or not true_edge.any():
        return 0.0
    distance_to_truth = cv2.distanceTransform((~true_edge).astype(np.uint8), cv2.DIST_L2, 3)
    distance_to_pred = cv2.distanceTransform((~pred_edge).astype(np.uint8), cv2.DIST_L2, 3)
    precision = float((distance_to_truth[pred_edge] <= tolerance).mean())
    recall = float((distance_to_pred[true_edge] <= tolerance).mean())
    return 2.0 * precision * recall / max(precision + recall, 1e-9)


def band_edges(mask: np.ndarray) -> tuple[np.ndarray, np.ndarray] | None:
    """One continuous stem at the fixed 0.5 measurement line, with nearby support.

    Do not bridge disconnected stems or silently omit rows with missing masks.
    Pixel edges are half-open, so width is right - left, including the last pixel.
    """
    height, width = mask.shape
    row = int(height * 0.5)
    radius = max(1, round(height * 0.02))
    edges = []
    for y in range(max(0, row - radius), min(height, row + radius + 1)):
        columns = np.flatnonzero(mask[y])
        if len(columns) < 2 or columns[0] == 0 or columns[-1] == width - 1:
            return None
        if np.any(np.diff(columns) != 1):
            return None
        edges.append((columns[0], columns[-1] + 1))
    values = np.array(edges, dtype=float)
    return values[:, 0], values[:, 1]


def centre_band_errors(prediction: np.ndarray, truth: np.ndarray) -> dict[str, float] | None:
    predicted = band_edges(prediction)
    expected = band_edges(truth)
    if predicted is None or expected is None:
        return None
    left, right = predicted
    true_left, true_right = expected
    true_width = true_right - true_left
    return {
        "width_error": float(np.median(np.abs((right - left) - true_width) / true_width)),
        "edge_error": float(np.median((np.abs(left - true_left) + np.abs(right - true_right)) / (2 * true_width))),
        "left_error_px": float(np.median(np.abs(left - true_left))),
        "right_error_px": float(np.median(np.abs(right - true_right))),
    }


def centre_band_width(mask: np.ndarray) -> float | None:
    edges = band_edges(mask)
    return float(np.median(edges[1] - edges[0])) if edges is not None else None


def cylinder_dbh_cm(distance_m: float, width_px: float, focal_px: float) -> float:
    if any(not math.isfinite(value) or value <= 0 for value in (distance_m, width_px, focal_px)):
        raise ValueError("Distance, width and focal length must be finite and positive")
    half_angle = np.arctan(width_px / (2.0 * focal_px))
    sine = np.sin(half_angle)
    return float(2.0 * distance_m * sine / (1.0 - sine) * 100.0)


def load_measurements(path: Path | None) -> dict[str, dict]:
    if path is None:
        return {}
    with path.open(newline="", encoding="utf-8") as stream:
        rows = {}
        for row in csv.DictReader(stream):
            image_id = Path(row["image_id"]).stem
            if not image_id or image_id in rows:
                raise ValueError(f"Duplicate or empty image ID: {image_id}")
            measurement = dict(row)
            for name in ("distance_m", "focal_length_px", "dbh_cm", "image_width_px", "image_height_px"):
                value = float(row[name])
                if not math.isfinite(value) or value <= 0:
                    raise ValueError(f"{image_id}: {name} must be finite and positive")
                measurement[name] = value
            for name in ("phone_id", "site_id", "tree_id"):
                if not row.get(name, "").strip():
                    raise ValueError(f"{image_id}: {name} is required")
            if row.get("breast_height_confirmed", "").lower() != "true":
                raise ValueError(f"{image_id}: physical breast height must be confirmed at image y=0.5")
            rows[image_id] = measurement
        return rows


def load_truth_mask(dataset: Path, split: str, image_path: Path, shape: tuple[int, int]) -> np.ndarray:
    mask_path = dataset / "masks" / split / f"{image_path.stem}.png"
    truth_raw = cv2.imread(str(mask_path), cv2.IMREAD_GRAYSCALE) if mask_path.exists() else None
    if truth_raw is not None:
        if truth_raw.shape != shape:
            raise ValueError(f"Image/mask dimensions differ: {image_path.name}")
        return truth_raw > 0

    label_path = dataset / "labels" / split / f"{image_path.stem}.txt"
    if not label_path.exists():
        raise FileNotFoundError(f"No mask or segmentation label for {image_path.name}")
    height, width = shape
    truth = np.zeros((height, width), dtype=np.uint8)
    for line in label_path.read_text(encoding="utf-8").splitlines():
        values = [float(value) for value in line.split()]
        coordinates = values[1:]
        if len(values) < 7 or values[0] != 0 or len(coordinates) % 2 or any(
            not math.isfinite(value) or not 0 <= value <= 1 for value in coordinates
        ):
            raise ValueError(f"Invalid one-class segmentation label: {label_path}")
        polygon = np.array([
            [round(coordinates[index] * width), round(coordinates[index + 1] * height)]
            for index in range(0, len(coordinates), 2)
        ], dtype=np.int32)
        cv2.fillPoly(truth, [polygon], 1)
    return truth.astype(bool)


def evaluate(
    weights: Path,
    dataset: Path,
    split: str,
    imgsz: int,
    device: str | None,
    measurements: Path | None = None,
) -> dict:
    from ultralytics import YOLO

    image_dir = dataset / "images" / split
    expected_images = {path.resolve() for path in image_dir.iterdir()
                       if path.suffix.lower() in {".jpg", ".jpeg", ".png", ".webp"}}
    if len({path.stem for path in expected_images}) != len(expected_images):
        raise ValueError("Evaluation image IDs must be unique, regardless of file extension")
    evaluated_images = set()
    model = YOLO(str(weights), task="segment")
    values: dict[str, list[float]] = {"iou": [], "dice": [], "boundary_f1": [], "width_error": [], "edge_error": [], "dbh_error_cm": []}
    measurement_rows = load_measurements(measurements)
    records = []
    positive_images = negative_images = false_positives = rejections = missing_measurements = invalid_truth = 0
    results = model.predict(source=str(image_dir), imgsz=imgsz, device=device, retina_masks=True,
                            conf=0.35, rect=False, stream=True, verbose=False)
    for result in results:
        result_path = Path(result.path)
        if result_path.resolve() in evaluated_images:
            raise ValueError(f"Image evaluated twice: {result_path}")
        evaluated_images.add(result_path.resolve())
        source_image = cv2.imread(str(result_path), cv2.IMREAD_COLOR)
        if source_image is None:
            raise FileNotFoundError(result_path)
        truth = load_truth_mask(dataset, split, result_path, source_image.shape[:2])
        prediction = np.zeros_like(truth)
        if result.masks is not None and len(result.masks.data):
            masks = result.masks.data.cpu().numpy()
            confidences = result.boxes.conf.cpu().numpy()
            centres = result.boxes.xywhn[:, 0].cpu().numpy()
            selected = int(np.argmax(confidences - 0.20 * np.abs(centres - 0.5)))
            resized = cv2.resize(masks[selected], (truth.shape[1], truth.shape[0]), interpolation=cv2.INTER_LINEAR)
            prediction = resized >= 0.5
        intersection = np.logical_and(prediction, truth).sum()
        union = np.logical_or(prediction, truth).sum()
        values["iou"].append(float(intersection / max(union, 1)))
        values["dice"].append(float(2 * intersection / max(prediction.sum() + truth.sum(), 1)))
        tolerance = max(2, round(min(truth.shape) * 0.003))
        if truth.any():
            values["boundary_f1"].append(boundary_f1(prediction, truth, tolerance))
        record = {"image_id": result_path.name, "accepted": False}
        records.append(record)
        if not truth.any():
            negative_images += 1
            false_positives += int(prediction.any())
            record["negative_scene"] = True
            record["false_positive"] = bool(prediction.any())
            continue
        positive_images += 1
        if band_edges(truth) is None:
            invalid_truth += 1
            record["reason"] = "truth must identify one complete target trunk at the measurement band"
            continue
        errors = centre_band_errors(prediction, truth)
        if errors is not None:
            record.update(errors)
            values["width_error"].append(errors["width_error"])
            values["edge_error"].append(errors["edge_error"])
        else:
            rejections += 1
            record["reason"] = "missing, clipped or disconnected predicted measurement boundary"
        measurement = measurement_rows.get(Path(result.path).stem)
        if measurement is None:
            missing_measurements += 1
            record["metadata_error"] = "missing measurement metadata"
        else:
            record.update({key: measurement[key] for key in ("phone_id", "site_id", "tree_id")})
            if (measurement["image_height_px"], measurement["image_width_px"]) != source_image.shape[:2]:
                raise ValueError(f"{result_path.name}: focal-length metadata belongs to different image dimensions")
        predicted_width = centre_band_width(prediction)
        if measurement is not None and predicted_width is not None:
            predicted_dbh = cylinder_dbh_cm(
                measurement["distance_m"], predicted_width, measurement["focal_length_px"]
            )
            error_cm = abs(predicted_dbh - measurement["dbh_cm"])
            values["dbh_error_cm"].append(error_cm)
            record.update(accepted=True, predicted_dbh_cm=predicted_dbh,
                          reference_dbh_cm=measurement["dbh_cm"], dbh_error_cm=error_cm)
    if not values["iou"]:
        raise RuntimeError(f"No images evaluated in {image_dir}")
    if evaluated_images != expected_images:
        raise RuntimeError("Runtime did not evaluate the complete held-out image set")
    metrics = {
        "runtime": "exported_litert" if weights.suffix.lower() == ".tflite" else "pytorch_diagnostic",
        "evaluated_artifact_sha256": hashlib.sha256(weights.read_bytes()).hexdigest(),
        "inference_size": imgsz,
        "positive_images": positive_images,
        "negative_images": negative_images,
        "missing_measurements": missing_measurements,
        "invalid_truth_images": invalid_truth,
        "rejections": rejections,
        "rejection_rate": rejections / positive_images if positive_images else None,
        "false_positive_rate": false_positives / negative_images if negative_images else None,
        "images": float(len(values["iou"])),
        "mean_iou": float(np.mean(values["iou"])),
        "mean_dice": float(np.mean(values["dice"])),
        "mean_boundary_f1": float(np.mean(values["boundary_f1"])) if values["boundary_f1"] else None,
        "median_centre_width_error": float(np.median(values["width_error"])) if values["width_error"] else 1.0,
        "median_centre_edge_error": float(np.median(values["edge_error"])) if values["edge_error"] else 1.0,
        "dbh_samples": len(values["dbh_error_cm"]),
        "per_image": records,
    }
    if values["dbh_error_cm"]:
        metrics.update({
            "dbh_samples": float(len(values["dbh_error_cm"])),
            "dbh_mae_cm": float(np.mean(values["dbh_error_cm"])),
            "dbh_p95_error_cm": float(np.percentile(values["dbh_error_cm"], 95)),
        })
    return metrics


def main() -> None:
    args = parse_args()
    metrics = evaluate(args.weights, args.dataset, args.split, args.imgsz, args.device, args.measurements)
    rendered = json.dumps(metrics, indent=2, allow_nan=False)
    print(rendered)
    output = args.output or args.weights.with_name("boundary_metrics.json")
    output.write_text(rendered + "\n", encoding="utf-8")


if __name__ == "__main__":
    main()

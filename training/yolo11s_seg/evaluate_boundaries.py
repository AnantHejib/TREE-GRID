"""Evaluate segmentation quality with DBH-oriented trunk edge metrics."""

from __future__ import annotations

import argparse
import csv
import json
import os
from pathlib import Path

import cv2
import numpy as np

os.environ.setdefault("YOLO_CONFIG_DIR", str(Path(__file__).with_name(".ultralytics")))

from ultralytics import YOLO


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


def centre_band_errors(prediction: np.ndarray, truth: np.ndarray) -> tuple[float, float] | None:
    height = truth.shape[0]
    width_errors: list[float] = []
    edge_errors: list[float] = []
    for y in range(int(height * 0.40), int(height * 0.61)):
        true_x = np.flatnonzero(truth[y])
        pred_x = np.flatnonzero(prediction[y])
        if len(true_x) < 2 or len(pred_x) < 2:
            continue
        true_width = float(true_x[-1] - true_x[0] + 1)
        pred_width = float(pred_x[-1] - pred_x[0] + 1)
        width_errors.append(abs(pred_width - true_width) / true_width)
        edge_errors.append((abs(pred_x[0] - true_x[0]) + abs(pred_x[-1] - true_x[-1])) / (2 * true_width))
    if not width_errors:
        return None
    return float(np.median(width_errors)), float(np.median(edge_errors))


def centre_band_width(mask: np.ndarray) -> float | None:
    widths: list[float] = []
    for y in range(int(mask.shape[0] * 0.40), int(mask.shape[0] * 0.61)):
        columns = np.flatnonzero(mask[y])
        if len(columns) >= 2:
            widths.append(float(columns[-1] - columns[0] + 1))
    return float(np.median(widths)) if widths else None


def cylinder_dbh_cm(distance_m: float, width_px: float, focal_px: float) -> float:
    half_angle = np.arctan(width_px / (2.0 * focal_px))
    sine = np.sin(half_angle)
    return float(2.0 * distance_m * sine / (1.0 - sine) * 100.0)


def load_measurements(path: Path | None) -> dict[str, dict[str, float]]:
    if path is None or not path.exists():
        return {}
    with path.open(newline="", encoding="utf-8") as stream:
        rows = {}
        for row in csv.DictReader(stream):
            rows[Path(row["image_id"]).stem] = {
                "distance_m": float(row["distance_m"]),
                "focal_length_px": float(row["focal_length_px"]),
                "dbh_cm": float(row["dbh_cm"]),
            }
        return rows


def load_truth_mask(dataset: Path, split: str, image_path: Path, shape: tuple[int, int]) -> np.ndarray:
    mask_path = dataset / "masks" / split / f"{image_path.stem}.png"
    truth_raw = cv2.imread(str(mask_path), cv2.IMREAD_GRAYSCALE) if mask_path.exists() else None
    if truth_raw is not None:
        return truth_raw > 0

    label_path = dataset / "labels" / split / f"{image_path.stem}.txt"
    if not label_path.exists():
        raise FileNotFoundError(f"No mask or segmentation label for {image_path.name}")
    height, width = shape
    truth = np.zeros((height, width), dtype=np.uint8)
    for line in label_path.read_text(encoding="utf-8").splitlines():
        values = [float(value) for value in line.split()]
        coordinates = values[1:]
        if len(coordinates) < 6 or len(coordinates) % 2:
            continue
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
) -> dict[str, float]:
    image_dir = dataset / "images" / split
    mask_dir = dataset / "masks" / split
    model = YOLO(str(weights))
    values: dict[str, list[float]] = {"iou": [], "dice": [], "boundary_f1": [], "width_error": [], "edge_error": [], "dbh_error_cm": []}
    measurement_rows = load_measurements(measurements)
    results = model.predict(source=str(image_dir), imgsz=imgsz, device=device, retina_masks=True, stream=True, verbose=False)
    for result in results:
        result_path = Path(result.path)
        source_image = cv2.imread(str(result_path), cv2.IMREAD_COLOR)
        if source_image is None:
            raise FileNotFoundError(result_path)
        truth = load_truth_mask(dataset, split, result_path, source_image.shape[:2])
        prediction = np.zeros_like(truth)
        if result.masks is not None and len(result.masks.data):
            masks = result.masks.data.cpu().numpy()
            confidences = result.boxes.conf.cpu().numpy()
            centres = result.boxes.xywhn[:, 0].cpu().numpy()
            selected = int(np.argmax(confidences - 0.35 * np.abs(centres - 0.5)))
            resized = cv2.resize(masks[selected], (truth.shape[1], truth.shape[0]), interpolation=cv2.INTER_LINEAR)
            prediction = resized >= 0.5
        intersection = np.logical_and(prediction, truth).sum()
        union = np.logical_or(prediction, truth).sum()
        values["iou"].append(float(intersection / max(union, 1)))
        values["dice"].append(float(2 * intersection / max(prediction.sum() + truth.sum(), 1)))
        tolerance = max(2, round(min(truth.shape) * 0.003))
        values["boundary_f1"].append(boundary_f1(prediction, truth, tolerance))
        errors = centre_band_errors(prediction, truth)
        if errors is not None:
            values["width_error"].append(errors[0])
            values["edge_error"].append(errors[1])
        measurement = measurement_rows.get(Path(result.path).stem)
        predicted_width = centre_band_width(prediction)
        if measurement is not None and predicted_width is not None:
            predicted_dbh = cylinder_dbh_cm(
                measurement["distance_m"], predicted_width, measurement["focal_length_px"]
            )
            values["dbh_error_cm"].append(abs(predicted_dbh - measurement["dbh_cm"]))
    if not values["iou"]:
        raise RuntimeError(f"No images evaluated in {image_dir}")
    metrics = {
        "images": float(len(values["iou"])),
        "mean_iou": float(np.mean(values["iou"])),
        "mean_dice": float(np.mean(values["dice"])),
        "mean_boundary_f1": float(np.mean(values["boundary_f1"])),
        "median_centre_width_error": float(np.median(values["width_error"])) if values["width_error"] else 1.0,
        "median_centre_edge_error": float(np.median(values["edge_error"])) if values["edge_error"] else 1.0,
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
    rendered = json.dumps(metrics, indent=2)
    print(rendered)
    output = args.output or args.weights.with_name("boundary_metrics.json")
    output.write_text(rendered + "\n", encoding="utf-8")


if __name__ == "__main__":
    main()

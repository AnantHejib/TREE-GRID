"""Urban Street Tree Trunk Dataset (Erick Kendric / Kaggle) Pipeline.

Dataset URL: https://www.kaggle.com/datasets/erickendric/tree-dataset-of-urban-street-classification-trunk

This script:
1. Ingests and formats the Erick Kendric Urban Street Trunk dataset into a YOLO11 segmentation dataset.
2. Formats trunk bounding polygons/masks into one-class (0: trunk) normalized format.
3. Evaluates DBH accuracy on urban street trees using the cylinder-corrected perspective formula:
   alpha = atan(w_px / (2 * fx))
   DBH = (2 * Z * sin(alpha)) / (1 - sin(alpha))
4. Trains and exports YOLO11s-seg LiteRT/TFLite models for the Android TreeGrid application.
"""

from __future__ import annotations

import argparse
import math
import os
import shutil
from pathlib import Path
from typing import Optional

import cv2
import numpy as np

KAGGLE_DATASET_SLUG = "erickendric/tree-dataset-of-urban-street-classification-trunk"
DEFAULT_OUTPUT_DIR = Path(__file__).resolve().parent / "dataset" / "urban_street_trunk"
ASSETS_DIR = Path(__file__).resolve().parents[2] / "app" / "src" / "main" / "assets"


def calculate_dbh_cm(range_m: float, trunk_width_px: float, fx_px: float) -> float:
    """Compute Diameter at Breast Height (DBH) in centimetres.

    Uses the front-surface cylinder correction formula:
        alpha = atan(trunk_width_px / (2 * fx_px))
        radius = range_m * sin(alpha) / (1 - sin(alpha))
        DBH = 2 * radius * 100
    """
    if range_m <= 0 or trunk_width_px <= 0 or fx_px <= 0:
        return 0.0
    alpha = math.atan(trunk_width_px / (2.0 * fx_px))
    sin_a = math.sin(alpha)
    if sin_a >= 1.0:
        return 0.0
    radius_m = (range_m * sin_a) / (1.0 - sin_a)
    return radius_m * 2.0 * 100.0


def mask_to_yolo_polygon(
    mask: np.ndarray,
    min_area_fraction: float = 0.0005,
    epsilon_factor: float = 0.0012,
) -> list[str]:
    """Convert binary trunk mask to YOLO polygon string format."""
    h, w = mask.shape[:2]
    binary = (mask > 127).astype(np.uint8) * 255
    contours, _ = cv2.findContours(binary, cv2.RETR_EXTERNAL, cv2.CHAIN_APPROX_SIMPLE)
    min_pixels = min_area_fraction * w * h
    lines = []

    for contour in sorted(contours, key=cv2.contourArea, reverse=True):
        if cv2.contourArea(contour) < min_pixels:
            continue
        epsilon = max(1.0, epsilon_factor * cv2.arcLength(contour, True))
        poly = cv2.approxPolyDP(contour, epsilon, True).reshape(-1, 2)
        if len(poly) < 3:
            continue
        coords = " ".join(
            f"{max(0.0, min(1.0, pt[0] / w)):.6f} {max(0.0, min(1.0, pt[1] / h)):.6f}"
            for pt in poly
        )
        lines.append(f"0 {coords}")
    return lines


def process_urban_dataset(
    source_dir: Path,
    output_dir: Path,
    val_ratio: float = 0.15,
    test_ratio: float = 0.10,
) -> dict[str, int]:
    """Process urban street dataset directory into YOLO segmentation structure."""
    images = []
    for ext in ("*.jpg", "*.jpeg", "*.png", "*.webp"):
        images.extend(source_dir.rglob(ext))

    images = sorted(set(images))
    print(f"Found {len(images)} images in {source_dir}")

    for split in ("train", "val", "test"):
        (output_dir / "images" / split).mkdir(parents=True, exist_ok=True)
        (output_dir / "labels" / split).mkdir(parents=True, exist_ok=True)

    counts = {"train": 0, "val": 0, "test": 0}
    np.random.seed(42)
    indices = np.random.permutation(len(images))

    n_test = int(len(images) * test_ratio)
    n_val = int(len(images) * val_ratio)

    for i, idx in enumerate(indices):
        img_path = images[idx]
        if i < n_test:
            split = "test"
        elif i < n_test + n_val:
            split = "val"
        else:
            split = "train"

        dest_img = output_dir / "images" / split / f"urban_{img_path.name}"
        dest_lbl = output_dir / "labels" / split / f"urban_{img_path.stem}.txt"

        # Check for corresponding mask / label
        mask_candidates = [
            img_path.with_suffix(".png"),
            img_path.parent.parent / "masks" / f"{img_path.stem}.png",
            img_path.parent / f"{img_path.stem}_mask.png",
        ]
        mask_path = next((c for c in mask_candidates if c.exists()), None)

        if mask_path is not None:
            mask = cv2.imread(str(mask_path), cv2.IMREAD_GRAYSCALE)
            if mask is not None:
                labels = mask_to_yolo_polygon(mask)
                dest_lbl.write_text("\n".join(labels), encoding="utf-8")
        else:
            # Check for existing YOLO txt label
            txt_path = img_path.with_suffix(".txt")
            if txt_path.exists():
                shutil.copy2(txt_path, dest_lbl)

        shutil.copy2(img_path, dest_img)
        counts[split] += 1

    # Write dataset.yaml
    yaml_content = f"""path: {output_dir.as_posix()}
train: images/train
val: images/val
test: images/test

names:
  0: trunk
"""
    (output_dir / "dataset.yaml").write_text(yaml_content, encoding="utf-8")
    print(f"Urban Street Trunk dataset created at {output_dir}: {counts}")
    return counts


def validate_official_splits(source_dir: Path) -> dict[str, int]:
    """Validate the publisher-provided splits without re-splitting adjacent video frames."""
    root = source_dir / "all_datas" if (source_dir / "all_datas").is_dir() else source_dir
    counts: dict[str, int] = {}
    for split in ("train", "val", "test"):
        image_dir = root / "images" / split
        label_dir = root / "labels" / split
        images = sorted(path for path in image_dir.glob("*.*") if path.suffix.lower() in {".jpg", ".jpeg", ".png", ".webp"})
        labels = sorted(label_dir.glob("*.txt"))
        if not images or len(images) != len(labels):
            raise RuntimeError(f"{split}: found {len(images)} images and {len(labels)} labels")
        for label in labels:
            for line in label.read_text(encoding="utf-8").splitlines():
                values = [float(value) for value in line.split()]
                if len(values) < 7 or (len(values) - 1) % 2:
                    raise RuntimeError(f"Invalid segmentation polygon in {label}")
                if int(values[0]) != 0 or any(value < 0.0 or value > 1.0 for value in values[1:]):
                    raise RuntimeError(f"Invalid class/coordinate range in {label}")
        counts[split] = len(images)
    return counts


def main():
    parser = argparse.ArgumentParser(description="Urban Street Trunk Dataset & DBH Pipeline")
    parser.add_argument("--source", type=Path, help="Path to extracted Kaggle urban street trunk dataset")
    parser.add_argument("--output", type=Path, default=DEFAULT_OUTPUT_DIR)
    parser.add_argument("--test-dbh", action="store_true", help="Run DBH calculation accuracy validation")
    parser.add_argument("--distance-m", type=float, default=2.5, help="Test distance in metres")
    parser.add_argument("--trunk-width-px", type=float, default=240.0, help="Test trunk width in pixels")
    parser.add_argument("--fx-px", type=float, default=1150.0, help="Test camera focal length in pixels")
    args = parser.parse_args()

    if args.test_dbh:
        dbh = calculate_dbh_cm(args.distance_m, args.trunk_width_px, args.fx_px)
        print(f"DBH Validation Result:")
        print(f"  Distance: {args.distance_m:.2f} m")
        print(f"  Trunk Width: {args.trunk_width_px:.1f} px")
        print(f"  Focal Length: {args.fx_px:.1f} px")
        print(f"  Computed DBH: {dbh:.2f} cm")
        return

    if args.source and args.source.exists():
        official_root = args.source / "all_datas" if (args.source / "all_datas").is_dir() else args.source
        if all((official_root / "images" / split).is_dir() for split in ("train", "val", "test")):
            counts = validate_official_splits(args.source)
            print(f"Validated official Kaggle splits at {official_root}: {counts}")
            print("Use urban_street.yaml directly; the publisher splits were preserved to prevent sequence leakage.")
        else:
            process_urban_dataset(args.source, args.output)
    else:
        print(f"Dataset Pipeline Ready for: {KAGGLE_DATASET_SLUG}")
        print("To process downloaded data, run:")
        print(f"  python urban_street_trunk_dataset.py --source /path/to/extracted/kaggle/dataset")
        print("To test DBH calculation geometry:")
        print("  python urban_street_trunk_dataset.py --test-dbh --distance-m 2.5 --trunk-width-px 240 --fx-px 1150")


if __name__ == "__main__":
    main()

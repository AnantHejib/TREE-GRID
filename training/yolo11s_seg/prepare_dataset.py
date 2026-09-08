"""Convert binary trunk masks into a one-class YOLO segmentation dataset."""

from __future__ import annotations

import argparse
import os
import shutil
from pathlib import Path

import cv2


IMAGE_SUFFIXES = (".jpg", ".jpeg", ".png", ".webp")
SPLITS = ("train", "val", "test")


def parse_args() -> argparse.Namespace:
    parser = argparse.ArgumentParser()
    parser.add_argument("source", type=Path, help="Folder containing data/images and data/binary_masks")
    parser.add_argument("--output", type=Path, default=Path(__file__).with_name("dataset"))
    parser.add_argument("--min-area", type=float, default=0.0002, help="Minimum contour area as image fraction")
    parser.add_argument("--simplify", type=float, default=0.001, help="Polygon epsilon as perimeter fraction")
    return parser.parse_args()


def find_data_root(source: Path) -> Path:
    candidates = [source, source / "data"]
    candidates.extend(path.parent for path in source.rglob("images"))
    for candidate in candidates:
        if (candidate / "images").is_dir() and (candidate / "binary_masks").is_dir():
            return candidate
    raise FileNotFoundError("Could not find sibling images/ and binary_masks/ directories")


def install_image(source: Path, destination: Path) -> None:
    destination.parent.mkdir(parents=True, exist_ok=True)
    try:
        os.link(source, destination)
    except OSError:
        shutil.copy2(source, destination)


def mask_to_yolo(mask_path: Path, min_area: float, simplify: float) -> tuple[list[str], tuple[int, int]]:
    mask = cv2.imread(str(mask_path), cv2.IMREAD_GRAYSCALE)
    if mask is None:
        raise ValueError(f"Unreadable mask: {mask_path}")
    height, width = mask.shape
    binary = (mask > 0).astype("uint8") * 255
    contours, _ = cv2.findContours(binary, cv2.RETR_EXTERNAL, cv2.CHAIN_APPROX_NONE)
    labels: list[str] = []
    minimum_pixels = min_area * width * height
    for contour in sorted(contours, key=cv2.contourArea, reverse=True):
        if cv2.contourArea(contour) < minimum_pixels:
            continue
        epsilon = max(0.5, simplify * cv2.arcLength(contour, True))
        polygon = cv2.approxPolyDP(contour, epsilon, True).reshape(-1, 2)
        if len(polygon) < 3:
            continue
        coordinates = " ".join(
            f"{max(0.0, min(1.0, x / width)):.6f} {max(0.0, min(1.0, y / height)):.6f}"
            for x, y in polygon
        )
        labels.append(f"0 {coordinates}")
    return labels, (width, height)


def main() -> None:
    args = parse_args()
    data_root = find_data_root(args.source.resolve())
    output = args.output.resolve()
    seen: dict[str, str] = {}
    totals: dict[str, tuple[int, int]] = {}

    for split in SPLITS:
        image_dir = data_root / "images" / split
        mask_dir = data_root / "binary_masks" / split
        if not image_dir.is_dir() or not mask_dir.is_dir():
            raise FileNotFoundError(f"Missing {split} image or mask directory under {data_root}")
        image_out = output / "images" / split
        label_out = output / "labels" / split
        mask_out = output / "masks" / split
        image_out.mkdir(parents=True, exist_ok=True)
        label_out.mkdir(parents=True, exist_ok=True)
        mask_out.mkdir(parents=True, exist_ok=True)

        images = sorted(path for path in image_dir.iterdir() if path.suffix.lower() in IMAGE_SUFFIXES)
        labelled = 0
        for image_path in images:
            previous = seen.setdefault(image_path.stem, split)
            if previous != split:
                raise ValueError(f"Sample leakage: {image_path.stem} is in both {previous} and {split}")
            mask_path = mask_dir / f"{image_path.stem}.png"
            if not mask_path.exists():
                raise FileNotFoundError(f"No mask for {image_path}")
            labels, (mask_width, mask_height) = mask_to_yolo(mask_path, args.min_area, args.simplify)
            image = cv2.imread(str(image_path), cv2.IMREAD_COLOR)
            if image is None:
                raise ValueError(f"Unreadable image: {image_path}")
            if (image.shape[1], image.shape[0]) != (mask_width, mask_height):
                raise ValueError(f"Image/mask size mismatch for {image_path.stem}")
            install_image(image_path, image_out / image_path.name)
            install_image(mask_path, mask_out / mask_path.name)
            (label_out / f"{image_path.stem}.txt").write_text("\n".join(labels), encoding="utf-8")
            labelled += bool(labels)
        totals[split] = (len(images), labelled)

    print(f"Prepared YOLO segmentation data at {output}")
    for split, (images, labelled) in totals.items():
        print(f"{split}: {images} images, {labelled} with trunk polygons")


if __name__ == "__main__":
    main()

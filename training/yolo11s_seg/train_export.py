"""Train a one-class YOLO11s-seg trunk model and export it for the Android app."""

from __future__ import annotations

import argparse
import json
import os
import shutil
from pathlib import Path

import yaml

os.environ.setdefault("YOLO_CONFIG_DIR", str(Path(__file__).with_name(".ultralytics")))

from ultralytics import YOLO

from evaluate_boundaries import evaluate


def parse_args() -> argparse.Namespace:
    parser = argparse.ArgumentParser()
    parser.add_argument("--data", type=Path, default=Path(__file__).with_name("urban_street.yaml"))
    parser.add_argument("--model", default="yolo11s-seg.pt")
    parser.add_argument("--epochs", type=int, default=100)
    parser.add_argument("--imgsz", type=int, default=640)
    parser.add_argument("--batch", type=int, default=4)
    parser.add_argument("--device", default="0")
    parser.add_argument("--workers", type=int, default=2)
    parser.add_argument("--seed", type=int, default=42)
    parser.add_argument("--min-mask-map50", type=float, default=0.75)
    parser.add_argument("--min-boundary-f1", type=float, default=0.80)
    parser.add_argument("--max-width-error", type=float, default=0.08)
    parser.add_argument("--max-dbh-mae-cm", type=float, default=1.5)
    parser.add_argument("--max-dbh-p95-cm", type=float, default=3.0)
    parser.add_argument("--measurements", type=Path, help="Held-out CSV with image_id,distance_m,focal_length_px,dbh_cm")
    parser.add_argument(
        "--allow-unmeasured-export",
        action="store_true",
        help="Export a boundary-validated segmentation model without claiming absolute DBH validation",
    )
    parser.add_argument("--min-train-images", type=int, default=100)
    parser.add_argument("--allow-small-dataset", action="store_true", help="Development only; never deploy these weights")
    parser.add_argument(
        "--android-assets",
        type=Path,
        default=Path(__file__).parents[2] / "app" / "src" / "main" / "assets",
    )
    return parser.parse_args()


def main() -> None:
    args = parse_args()
    dataset_config = yaml.safe_load(args.data.read_text(encoding="utf-8"))
    configured_root = Path(dataset_config["path"])
    dataset_root = configured_root if configured_root.is_absolute() else args.data.resolve().parent / configured_root
    dataset_root = dataset_root.resolve()
    runtime_data = dict(dataset_config)
    runtime_data["path"] = dataset_root.as_posix()
    runtime_yaml = Path(__file__).with_name(".ultralytics") / "urban_street.runtime.yaml"
    runtime_yaml.parent.mkdir(parents=True, exist_ok=True)
    runtime_yaml.write_text(yaml.safe_dump(runtime_data, sort_keys=False), encoding="utf-8")
    train_image_dir = dataset_root / "images" / "train"
    train_count = sum(1 for path in train_image_dir.iterdir() if path.suffix.lower() in {".jpg", ".jpeg", ".png", ".webp"})
    if train_count < args.min_train_images and not args.allow_small_dataset:
        raise RuntimeError(
            f"Only {train_count} training images found; at least {args.min_train_images} camera-specific images are required. "
            "Collect labelled field data or pass --allow-small-dataset for a non-deployable pipeline check."
        )
    model = YOLO(args.model)
    train_result = model.train(
        data=str(runtime_yaml),
        epochs=args.epochs,
        imgsz=args.imgsz,
        batch=args.batch,
        device=args.device,
        workers=args.workers,
        project=str(Path(__file__).with_name("runs") / "dbh"),
        name="yolo11s_trunk_seg",
        single_cls=True,
        seed=args.seed,
        deterministic=True,
        patience=40,
        save_period=10,
        optimizer="AdamW",
        lr0=0.0015,
        lrf=0.01,
        weight_decay=0.0005,
        warmup_epochs=5,
        cos_lr=True,
        close_mosaic=max(10, min(30, args.epochs // 5)),
        degrees=6.0,
        translate=0.10,
        scale=0.40,
        shear=2.0,
        perspective=0.0005,
        flipud=0.0,
        fliplr=0.5,
        hsv_h=0.012,
        hsv_s=0.45,
        hsv_v=0.30,
        mosaic=0.15,
        mixup=0.0,
        copy_paste=0.10,
        overlap_mask=True,
        mask_ratio=4,
        plots=True,
    )

    best_weights = Path(train_result.save_dir) / "weights" / "best.pt"
    trained = YOLO(str(best_weights))
    validation = trained.val(data=str(runtime_yaml), imgsz=args.imgsz, device=args.device, split="test")
    mask_map50 = float(validation.seg.map50)
    boundary_metrics = evaluate(
        best_weights, dataset_root, "test", args.imgsz, args.device, args.measurements
    )
    report = {"mask_map50": mask_map50, **boundary_metrics}
    (best_weights.parent / "deployment_metrics.json").write_text(
        json.dumps(report, indent=2) + "\n", encoding="utf-8"
    )
    print(json.dumps(report, indent=2))
    failures = []
    if mask_map50 < args.min_mask_map50:
        failures.append(f"mask mAP50 {mask_map50:.3f} < {args.min_mask_map50:.3f}")
    if boundary_metrics["mean_boundary_f1"] < args.min_boundary_f1:
        failures.append(
            f"boundary F1 {boundary_metrics['mean_boundary_f1']:.3f} < {args.min_boundary_f1:.3f}"
        )
    if boundary_metrics["median_centre_width_error"] > args.max_width_error:
        failures.append(
            "centre width error "
            f"{boundary_metrics['median_centre_width_error']:.3f} > {args.max_width_error:.3f}"
        )
    if args.measurements is None and not args.allow_unmeasured_export:
        failures.append("tape-measured camera/distance metadata CSV was not provided")
    elif boundary_metrics.get("dbh_mae_cm", float("inf")) > args.max_dbh_mae_cm:
        failures.append(
            f"DBH MAE {boundary_metrics.get('dbh_mae_cm', float('inf')):.2f} cm > {args.max_dbh_mae_cm:.2f} cm"
        )
    if args.measurements is not None and boundary_metrics.get("dbh_p95_error_cm", float("inf")) > args.max_dbh_p95_cm:
        failures.append(
            f"DBH p95 {boundary_metrics.get('dbh_p95_error_cm', float('inf')):.2f} cm > {args.max_dbh_p95_cm:.2f} cm"
        )
    if args.allow_small_dataset:
        failures.append("small-dataset override is active; weights are evaluation-only")
    if failures:
        raise RuntimeError("Model not deployed: " + "; ".join(failures))

    # Current Ultralytics LiteRT export. w8a32 keeps FP32 activations and avoids
    # representative-dataset calibration while quantizing weights.
    exported = Path(
        trained.export(
            format="litert",
            imgsz=args.imgsz,
            quantize="w8a32",
            nms=False,
            end2end=False,
            device="cpu",
        )
    )
    if exported.is_dir():
        candidates = sorted(exported.rglob("*.tflite"))
        if len(candidates) != 1:
            raise RuntimeError(f"Expected one LiteRT model in {exported}, found {len(candidates)}")
        exported = candidates[0]
    args.android_assets.mkdir(parents=True, exist_ok=True)
    destination = args.android_assets / "yolo11s_trunk_seg.tflite"
    shutil.copy2(exported, destination)
    print(f"Android model written to: {destination.resolve()}")


if __name__ == "__main__":
    main()

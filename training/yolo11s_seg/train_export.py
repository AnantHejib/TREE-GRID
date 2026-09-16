"""Train a one-class YOLO11s-seg trunk model and export it for the Android app."""

from __future__ import annotations

import argparse
import json
import os
from pathlib import Path

import yaml

os.environ.setdefault("YOLO_CONFIG_DIR", str(Path(__file__).with_name(".ultralytics")))

from evaluate_boundaries import evaluate, load_measurements
from validation_gate import Thresholds, deploy_validated_artifact


def parse_args() -> argparse.Namespace:
    parser = argparse.ArgumentParser()
    parser.add_argument("--data", type=Path, default=Path(__file__).with_name("dataset.yaml"))
    parser.add_argument("--epochs", type=int, default=250)
    parser.add_argument("--imgsz", type=int, default=768)
    parser.add_argument("--export-imgsz", type=int, default=640, help="Exact fixed deployment inference size")
    parser.add_argument("--batch", type=int, default=4)
    parser.add_argument("--device", default="0")
    parser.add_argument("--workers", type=int, default=2)
    parser.add_argument("--seed", type=int, default=42)
    parser.add_argument("--min-mask-map50", type=float, default=0.75)
    parser.add_argument("--min-boundary-f1", type=float, default=0.80)
    parser.add_argument("--max-width-error", type=float, default=0.08)
    parser.add_argument("--max-dbh-mae-cm", type=float, default=1.5)
    parser.add_argument("--max-dbh-p95-cm", type=float, default=3.0)
    parser.add_argument("--max-rejection-rate", type=float, default=0.10)
    parser.add_argument("--max-false-positive-rate", type=float, default=0.05)
    parser.add_argument("--min-dbh-samples", type=int, default=30)
    parser.add_argument("--min-negative-samples", type=int, default=10)
    parser.add_argument("--measurements", type=Path, help="Held-out CSV with image_id,distance_m,focal_length_px,dbh_cm")
    parser.add_argument("--min-train-images", type=int, default=100)
    parser.add_argument("--allow-small-dataset", action="store_true", help="Development only; never deploy these weights")
    parser.add_argument(
        "--android-assets",
        type=Path,
        default=Path(__file__).parents[2] / "app" / "src" / "main" / "assets",
    )
    return parser.parse_args()


def main() -> None:
    from ultralytics import YOLO

    args = parse_args()
    dataset_config = yaml.safe_load(args.data.read_text(encoding="utf-8"))
    configured_root = Path(dataset_config["path"])
    dataset_root = configured_root if configured_root.is_absolute() else args.data.resolve().parent / configured_root
    train_image_dir = dataset_root / "images" / "train"
    train_count = sum(1 for path in train_image_dir.iterdir() if path.suffix.lower() in {".jpg", ".jpeg", ".png", ".webp"})
    if train_count < args.min_train_images and not args.allow_small_dataset:
        raise RuntimeError(
            f"Only {train_count} training images found; at least {args.min_train_images} camera-specific images are required. "
            "Collect labelled field data or pass --allow-small-dataset for a non-deployable pipeline check."
        )
    if not args.allow_small_dataset and not load_measurements(args.measurements):
        raise RuntimeError("Provide real tape-measured capture metadata before deployment training")
    model = YOLO("yolo11s-seg.pt")
    train_result = model.train(
        data=str(args.data),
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
        close_mosaic=30,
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
    validation = trained.val(data=str(args.data), imgsz=args.imgsz, device=args.device, split="test")
    mask_map50 = float(validation.seg.map50)
    boundary_metrics = evaluate(
        best_weights, dataset_root, "test", args.imgsz, args.device, args.measurements
    )
    report = {"mask_map50": mask_map50, **boundary_metrics}
    (best_weights.parent / "pytorch_diagnostic_metrics.json").write_text(
        json.dumps(report, indent=2, allow_nan=False) + "\n", encoding="utf-8"
    )

    # Current Ultralytics LiteRT export. w8a32 keeps FP32 activations and avoids
    # representative-dataset calibration while quantizing weights.
    exported = Path(
        trained.export(
            format="litert",
            imgsz=args.export_imgsz,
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
    if not exported.is_file() or exported.suffix.lower() != ".tflite":
        raise RuntimeError(f"Export did not produce a LiteRT artifact: {exported}")

    # Validation of best.pt cannot prove that quantization/export preserved edges.
    # Run the exact output artifact through the LiteRT backend before promotion.
    exported_model = YOLO(str(exported), task="segment")
    exported_validation = exported_model.val(
        data=str(args.data), imgsz=args.export_imgsz, device="cpu", split="test", batch=1, rect=False
    )
    exported_report = evaluate(
        exported, dataset_root, "test", args.export_imgsz, "cpu", args.measurements
    )
    exported_report["mask_map50"] = float(exported_validation.seg.map50)
    exported_report["pytorch_diagnostic_metrics"] = "pytorch_diagnostic_metrics.json"
    (best_weights.parent / "deployment_metrics.json").write_text(
        json.dumps(exported_report, indent=2, allow_nan=False) + "\n", encoding="utf-8"
    )
    print(json.dumps({key: value for key, value in exported_report.items() if key != "per_image"}, indent=2))
    limits = Thresholds(
        min_mask_map50=args.min_mask_map50,
        min_boundary_f1=args.min_boundary_f1,
        max_width_error=args.max_width_error,
        max_dbh_mae_cm=args.max_dbh_mae_cm,
        max_dbh_p95_cm=args.max_dbh_p95_cm,
        max_rejection_rate=args.max_rejection_rate,
        max_false_positive_rate=args.max_false_positive_rate,
        min_dbh_samples=args.min_dbh_samples,
        min_negative_samples=args.min_negative_samples,
    )
    destination = args.android_assets / "yolo11s_trunk_seg.tflite"
    deploy_validated_artifact(exported, destination, exported_report, limits, args.allow_small_dataset)
    print(f"Android model written to: {destination.resolve()}")


if __name__ == "__main__":
    main()

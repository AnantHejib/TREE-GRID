"""Deployment checks independent of ML dependencies; missing results never pass."""

from __future__ import annotations

import math
import hashlib
from dataclasses import dataclass
from pathlib import Path
from typing import Any


@dataclass(frozen=True)
class Thresholds:
    min_mask_map50: float = 0.75
    min_boundary_f1: float = 0.80
    max_width_error: float = 0.08
    max_dbh_mae_cm: float = 1.5
    max_dbh_p95_cm: float = 3.0
    max_rejection_rate: float = 0.10
    max_false_positive_rate: float = 0.05
    min_dbh_samples: int = 30
    min_negative_samples: int = 10

    def __post_init__(self) -> None:
        for name, value in vars(self).items():
            if not math.isfinite(value) or value < 0:
                raise ValueError(f"{name} must be finite and non-negative")
            if name.endswith("samples") and (value < 1 or int(value) != value):
                raise ValueError(f"{name} must be a positive whole number")
            if not name.endswith(("samples", "cm")) and value > 1:
                raise ValueError(f"{name} must be a fraction between zero and one")


def deployment_failures(metrics: dict[str, Any], limits: Thresholds) -> list[str]:
    failures: list[str] = []
    checks = (
        ("mask_map50", limits.min_mask_map50, True),
        ("mean_boundary_f1", limits.min_boundary_f1, True),
        ("median_centre_width_error", limits.max_width_error, False),
        ("dbh_mae_cm", limits.max_dbh_mae_cm, False),
        ("dbh_p95_error_cm", limits.max_dbh_p95_cm, False),
        ("rejection_rate", limits.max_rejection_rate, False),
        ("false_positive_rate", limits.max_false_positive_rate, False),
        ("dbh_samples", limits.min_dbh_samples, True),
        ("negative_images", limits.min_negative_samples, True),
    )
    for name, limit, minimum in checks:
        value = metrics.get(name)
        if not isinstance(value, (int, float)) or not math.isfinite(value):
            failures.append(f"{name} is missing or non-finite")
        elif (value < limit if minimum else value > limit):
            failures.append(f"{name} {value:.4g} {'<' if minimum else '>'} {limit:.4g}")
    for name in ("missing_measurements", "invalid_truth_images"):
        value = metrics.get(name)
        if not isinstance(value, (int, float)) or not math.isfinite(value) or value != 0:
            failures.append(f"{name} must be zero, got {value!r}")
    if not metrics.get("evaluated_artifact_sha256") or metrics.get("runtime") != "exported_litert":
        failures.append("the exported LiteRT artifact must be evaluated and hashed")
    return failures


def deploy_validated_artifact(
    source: Path, destination: Path, metrics: dict[str, Any], limits: Thresholds,
    evaluation_only: bool = False,
) -> None:
    """Do not touch existing app weights until the exact candidate passes."""
    failures = deployment_failures(metrics, limits)
    if evaluation_only:
        failures.append("small-dataset override is active; weights are evaluation-only")
    if source.suffix.lower() != ".tflite":
        failures.append("candidate must be a LiteRT .tflite artifact")
    if failures:
        raise RuntimeError("Model not deployed: " + "; ".join(failures))
    payload = source.read_bytes()
    if hashlib.sha256(payload).hexdigest() != metrics["evaluated_artifact_sha256"]:
        raise RuntimeError("Model not deployed: artifact changed after evaluation")
    destination.parent.mkdir(parents=True, exist_ok=True)
    pending = destination.with_name(destination.name + ".pending")
    pending.write_bytes(payload)
    pending.replace(destination)

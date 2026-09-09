# DBH trunk model decision and contract

## Decision

Plain YOLO object detection is not suitable as the DBH measuring stage. A box is optimized to localize an object, not to place both bark boundaries with metrology-grade pixel accuracy. A custom YOLO **segmentation** model can be used to select one trunk among several trees, but its low-resolution mask must still be refined against the original captured pixels.

The selected model path is now a custom, one-class **YOLO11s-seg** model. It is used after capture on the detected trunk ROI:

- one class: `trunk`;
- inference only on the detected trunk ROI after capture;
- LiteRT `w8a32` deployment at 640x640;
- YOLO instance segmentation proposes the trunk region;
- an adaptive HSV profile is calculated from the proposal's inner DBH band;
- HSV agreement supports the Sobel boundary score and confidence, without assuming all bark is brown;
- the high-resolution Sobel/IQR stage remains responsible for final left and right measurement edges.
- calibrated camera intrinsics are scaled to the exact captured resolution;
- lens-to-nearest-bark distance and the refined angular width drive the cylinder-corrected DBH calculation;
- range, edge and focal-calibration uncertainty are propagated into a visible `± cm` result.

The live `YoloTreeDetector` remains a fast classical paired-boundary detector for camera guidance. Captured-image processing automatically loads `yolo11s_trunk_seg.tflite` when present. Measurements carry quality flag `0x10` when the model is absent or rejected.

When a live trunk is detected, an adaptive HSV profile refines the proposed bark boundary at nine vertical positions. The camera feed renders that contour with a translucent brown fill and a thick brown boundary. This gives immediate operator guidance. The saved DBH still comes from the captured full-resolution image, adaptive HSV evidence and high-resolution boundary refinement rather than from the display overlay.

Train and export with `training/yolo11s_seg/train_export.py`. Stock COCO weights are only the starting checkpoint; they are not a trained trunk-boundary solution.

The reproducible training flow is:

```powershell
cd training/yolo11s_seg
.venv\Scripts\python.exe prepare_dataset.py <extracted-dataset-folder>
.venv\Scripts\python.exe train_export.py --device 0 --batch 4 --measurements measurements.csv
```

`prepare_dataset.py` converts binary masks to one-class YOLO polygons, preserves the published train/validation/test split, rejects sample-name leakage, verifies every image/mask pair, and retains the original masks for boundary evaluation. `train_export.py` uses deterministic AdamW training, camera-realistic geometry/colour augmentation, early stopping, a held-out test evaluation, and deployment gates. It refuses deployment with fewer than 100 training images and does not copy a LiteRT model into the app when any gate fails.

The measurement CSV follows `training/yolo11s_seg/measurements.example.csv`. Each held-out image must include the capture-resolution focal length, measured lens-to-bark distance, and diameter-tape DBH. Phone and site IDs are retained so results can be grouped without leaking the same tree or site across splits.

## LiteRT model contract

Place the validated model at:

`app/src/main/assets/yolo11s_trunk_seg.tflite`

The YOLO11 adapter accepts NCHW or NHWC model input, FLOAT32/UINT8/INT8 tensors, and the standard two-output Ultralytics segmentation layout (detections/mask coefficients plus mask prototypes). It selects the strongest centred trunk instance and reconstructs its mask before high-resolution refinement.

The older single-mask adapter remains supported through `dbh_segmenter.tflite`:

- input: `[1, N, N, 3]`, square RGB, FLOAT32/UINT8/INT8;
- input real-value convention: RGB channels normalized to `0..1` before quantization;
- output: `[1, N, N]` or `[1, N, N, 1]`;
- output: one probability or logit per pixel for the selected trunk;
- supported output types: FLOAT32/UINT8/INT8.

A YOLO export must use the `yolo11s_trunk_seg.tflite` filename. Do not rename it to `dbh_segmenter.tflite`; that filename uses the separate single-mask tensor contract.

## Training data

Train and validate with images from the same phone-camera families and capture workflow used by the app. Include:

- rough and smooth bark, light and dark bark;
- shadows, backlighting, wet bark and motion blur;
- vines, moss, low branches and partial occlusion;
- leaning trunks and non-circular stems;
- multiple trees behind or beside the selected trunk;
- the full supported distance and DBH ranges.

Split by tree and site, not by random image, so frames of the same tree never appear in both training and validation sets. Labels must be boundary-accurate around the DBH band; coarse polygon labels will directly become diameter bias.

The public baseline dataset and its required credit are recorded in `training/yolo11s_seg/DATASET_ATTRIBUTION.md`. It is a starting domain dataset, not a substitute for phone-specific field data.

## Acceptance gate

Do not promote a model based only on mask mAP or IoU. For every held-out image, log:

1. left-boundary error in original-image pixels;
2. right-boundary error in original-image pixels;
3. resulting DBH absolute error against diameter tape;
4. error grouped by phone, range, DBH, lighting, bark and occlusion;
5. failure/retake rate and 95th-percentile error;
6. FLOAT32 versus INT8 boundary and DBH regression.

The model is acceptable only when the product's field DBH error target is met on unseen trees and sites. Keep the annotated evidence overlay and Retake path even after the model passes.

The automated gates are mask mAP50 >= 0.75, boundary F1 >= 0.80, median centre-band mask-width error <= 8%, DBH MAE <= 1.5 cm, and 95th-percentile DBH error <= 3.0 cm. These thresholds are deployment gates, not claims about the current nine-image sample dataset.

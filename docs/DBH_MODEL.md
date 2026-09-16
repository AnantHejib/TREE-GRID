# DBH trunk model decision and contract

## Decision

Plain YOLO object detection is not suitable as the DBH measuring stage. A box is optimized to localize an object, not to place both bark boundaries with metrology-grade pixel accuracy. A custom YOLO **segmentation** model can be used to select one trunk among several trees, but its low-resolution mask must still be refined against the original captured pixels.

The supported trained-model path is a custom, one-class **YOLO11s-seg** model. No validated trained trunk weights are currently bundled. The app can load the optional model for live guidance and captured-image analysis:

- one class: `trunk`;
- aspect-preserving letterbox inference, with masks mapped back to the source image;
- LiteRT `w8a32` deployment at 640x640;
- YOLO instance segmentation proposes the trunk region;
- an adaptive HSV profile is calculated from the proposal's inner DBH band;
- HSV agreement supports the Sobel boundary score and confidence, without assuming all bark is brown;
- the high-resolution Sobel/IQR stage remains responsible for final left and right measurement edges.
- camera intrinsics must match the rotated and cropped capture used for measurement;
- lens-to-nearest-bark distance and the refined angular width drive the cylinder-corrected DBH calculation;
- range, edge and focal-calibration uncertainty are propagated into a visible `± cm` result.

Classical paired-boundary/HSV detection remains a fallback when trained weights are unavailable. Installing software changes does not establish field accuracy or constitute model fine-tuning. Measurements carry quality flag `0x10` when the segmentation model is absent or rejected.

When a live trunk is detected, an adaptive HSV profile refines the proposed bark boundary at nine vertical positions. The camera feed renders that contour with a translucent brown fill and a thick brown boundary. This gives immediate operator guidance. The saved DBH still comes from the captured full-resolution image, adaptive HSV evidence and high-resolution boundary refinement rather than from the display overlay.

Train and export with `training/yolo11s_seg/train_export.py`. Stock COCO weights are only the starting checkpoint; they are not a trained trunk-boundary solution.

The training flow, once real labelled field data and measurement metadata are available, is:

```powershell
cd training/yolo11s_seg
.venv\Scripts\python.exe prepare_dataset.py <extracted-dataset-folder>
.venv\Scripts\python.exe train_export.py --device 0 --batch 4 --export-imgsz 640 --measurements measurements.csv
```

`prepare_dataset.py` converts binary masks to one-class YOLO polygons, preserves the supplied train/validation/test split, rejects sample-name leakage, verifies every image/mask pair, and retains the original masks for boundary evaluation. Sample names do not prove distinct trees or sites: the dataset owner must also audit those groups before training.

`train_export.py` uses deterministic AdamW training, camera-realistic geometry/colour augmentation, early stopping and held-out evaluation. It defaults to at least 100 training images; this is a pipeline floor, not proof that 100 images are sufficient. `--allow-small-dataset` permits a development run but always prevents deployment.

PyTorch `best.pt` metrics are saved as `pytorch_diagnostic_metrics.json`. They cannot authorize deployment. The script exports the actual `.tflite` candidate, then runs mask mAP and original-image boundary/DBH evaluation using the Ultralytics LiteRT backend at the exact deployment input size. Only that candidate's metrics can pass promotion. A missing runtime, failed export or inference, missing metadata, non-finite metrics, insufficient samples, or failed gate leaves existing app weights untouched. The candidate SHA-256 in `deployment_metrics.json` must match the copied bytes.

The measurement CSV follows `training/yolo11s_seg/measurements.example.csv`. The sample rows contain illustrative values and `breast_height_confirmed=false`; replace them with real field measurements. Each positive held-out image must include:

- its unique image ID and actual image width/height in pixels;
- focal length in pixels for those exact image dimensions and camera crop;
- measured lens-to-nearest-bark distance in metres and tape/caliper DBH in centimetres;
- phone, site and tree IDs;
- `breast_height_confirmed=true` only when the image's centre line was physically aligned to the survey's breast-height mark (normally 1.3 m).

All numeric metadata must be finite and positive. Incorrect dimensions, duplicate IDs and unconfirmed measurement height stop evaluation. Negative scenes such as poles, walls and empty backgrounds have empty masks and do not require DBH metadata. The boundary evaluation mask must identify one target stem at the measurement line; a mask combining disconnected trees is rejected as an invalid reference rather than measured across both trunks.

## LiteRT model contract

Place the validated model at:

`app/src/main/assets/yolo11s_trunk_seg.tflite`

The YOLO11 adapter accepts NCHW or NHWC model input, FLOAT32/UINT8/INT8 tensors, and the standard two-output Ultralytics segmentation layout (detections/mask coefficients plus mask prototypes). It selects a centred trunk instance and reconstructs its mask before high-resolution refinement. Coordinate mapping must preserve the image aspect ratio and remove letterbox padding before using the mask in source-image pixels.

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

The default automated gates for the exported artifact are:

| Check | Required result |
| --- | --- |
| Mask mAP50 | >= 0.75 |
| Mean boundary F1 on positive images | >= 0.80 |
| Median centre-band width error | <= 8% |
| DBH mean absolute error | <= 1.5 cm |
| DBH 95th-percentile absolute error | <= 3.0 cm |
| Missing/clipped/disconnected predicted band | <= 10% of positive images |
| False positive masks in negative scenes | <= 5% |
| Valid DBH samples | >= 30 |
| Negative scenes | >= 10 |
| Missing measurement metadata or invalid reference bands | 0 |

These sample counts are minimum checks, not statistical certification or a guarantee of generalization. Rejections are counted explicitly: a model cannot hide missed trees by reporting error only on its easiest detections. Per-image results include left/right pixel error, width error, DBH error, phone/site/tree IDs and reasons for rejection. Thresholds are development targets, not accuracy achieved by the current app.

The exported-model evaluator measures a narrow fixed band at image `y=0.5 +/- 0.02`, where the operator has aligned a physical breast-height mark. It uses the cylinder formula with lens-to-nearest-bark distance. This measures the exported segmentation stage through the Python LiteRT backend. It does **not** reproduce Android's custom decoder, high-resolution HSV/Sobel refinement, CameraX crops, device lens distortion or real rangefinder timing. Device testing against tape measurements remains mandatory after the model gate passes; passing this script alone is not a production accuracy claim.

## Device field verification

Use unseen trees and each supported phone/lens. Physically mark the measurement height, record tape/caliper DBH and lens-to-bark distance, and retain the exact captured image, calibration, range timestamp and app result. Repeat captures at several distances and lighting conditions. Compare original-image overlays against both visible trunk edges and verify preview-to-capture coordinate mapping. Report retake rate as well as error on accepted captures; investigate systematic error by phone and distance before release. An ESP32 requires an actual range sensor, a measured lens/sensor offset and synchronized readings; GPS is for geotagging, not lens-to-tree range.

Run evaluation regression checks without a model or GPU:

```powershell
python -m unittest discover -s training/yolo11s_seg -p 'test_*.py'
```

These tests validate metric accounting, known-cylinder geometry and deployment safeguards using synthetic fixtures. They do not demonstrate field detection or DBH accuracy.

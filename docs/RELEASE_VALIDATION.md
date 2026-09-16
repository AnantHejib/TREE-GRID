# Release validation record: CV/DBH and TreePod protocol 2

This is a development build ready for device testing, not a field-accuracy or
production-release certification.

## Implemented

- One CameraX viewport for analysis, preview and capture; matching crop/rotation
  and per-frame camera metadata mapping. Unsupported transforms block measurement.
- Fixed breast-height guide, fresh stable boundaries, marked-height confirmation,
  phone-level guidance, explicit distance/error input and checked TreePod offset.
- Trunk segmentation integration with aspect-preserving letterboxing; HSV/edges
  remain an explicitly labelled fallback because no trained weights are bundled.
- Independent still-image confirmation, multi-row consistency, lean/taper checks,
  actual edge-ray geometry and stated uncertainty assumptions in saved evidence.
- Phone location permission refresh, password-protected TreePod connection,
  sample freshness checks and synchronized range attached to external JPEGs.
- Firmware sensor/camera workers, five-new-sample range stability gate, bounded
  capture polling, capture-ID validation, frame-buffer lifetime management and
  an optional Espressif camera adapter with no assumed pin map.
- Legacy AR simulated measurements cannot be saved as real survey data.

## Verification

- Android `:app:testDebugUnitTest :app:assembleDebug :app:lintDebug`: passed.
  49 unit tests, zero failures; lint has 0 errors and 108 warnings. The warnings
  remain work for a wider release review; this change does not claim a clean lint report.
- Training/evaluation `python -m unittest discover -s training/yolo11s_seg
  -p 'test_*.py' -v`: 14 tests passed. These test the validation machinery, not
  a trained model's detection accuracy.
- ESP32 base firmware and optional camera-adapter environment: both compile/link
  checks passed for the generic esp32dev target. That does not establish
  compatibility with the user's physical board. Base static RAM: 46,724 bytes;
  camera-adapter static RAM: 51,248 bytes (runtime camera buffers are additional).
- No phone/emulator or ESP32 is attached for runtime verification. No firmware
  was flashed, and no production service was deployed.

## Required to finish hardware and field release

Supply the exact ESP32 board, camera, rangefinder, IMU, battery circuit and pin
map. Implement and validate their adapters in `firmware/treepod-esp32`, with
measured intrinsics and camera/rangefinder offsets. See its README for the wire
contract and timestamp requirements. The current weak hardware defaults return
unavailable; they are not working drivers for unspecified hardware.

Supply representative labelled trunk photos and tape DBH/distance/height-mark
metadata, train and validate the exported model, then run the entire Android
pipeline on the target phones. Grey/lichen bark, forks, shadows, background poles,
close/wide trunks, movement and missed detections must be included. Report error
and rejection rates; do not label propagated uncertainty as achieved accuracy.

Before public release, finish signing/store configuration and verify the deployed
auth/cloud-sync service with separate accounts/phones. This task did not deploy or
certify that infrastructure.

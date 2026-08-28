# Kinetics TreeGrid — TREE-GRID

> Precision forestry measurement & AR tree analysis for Android

[![License: MIT](https://img.shields.io/badge/License-MIT-green.svg)](LICENSE)
[![Platform](https://img.shields.io/badge/Platform-Android%208.0%2B-brightgreen)](https://developer.android.com)
[![Build](https://img.shields.io/badge/Build-Passing-success)](app/build/outputs/apk/debug/)

---

## What it does

**Kinetics TreeGrid** is an Android app for field foresters and arborists that uses your phone's camera and optional LiDAR hardware to:

- **Measure DBH** (Diameter at Breast Height) using computer vision
- **Detect tree trunks and branches** with a real-time two-stage CV detector
- **AR overlay** — bounding boxes, keypoints, and a DBH caliper line drawn live over the camera feed
- **Calculate diameter** from pixel width + known sensor distance using a cylinder-corrected formula:
  ```
  D = 2 · Z · sin(α) / (1 − sin(α))      where α = atan(W_px / 2·fx)
  ```
- **Tree height, crown spread, and volume** estimation
- **Machine calibration** with full Brown-Conrady lens distortion correction
- **Session history** — all measurements saved locally

---

## Screenshots

| Home | DBH AR Mode | Branch Detection |
|---|---|---|
| _See /docs/screenshots_ | _See /docs/screenshots_ | _See /docs/screenshots_ |

---

## Quick Start

### Requirements
- Android 8.0 (API 26) or higher
- Camera permission (required)
- Optional: Kinetics TreePod hardware for LiDAR ranging

### Install (Sideload Debug APK)
1. Download `app-debug.apk` from [Releases](../../releases)
2. On your Android phone, enable **Settings → Security → Install unknown apps**
3. Open the APK and install

### Build from Source
```bash
# Clone the repo
git clone https://github.com/AnantHejib/TREE-GRID.git
cd TREE-GRID

# Open in Android Studio (Ladybug or later)
# Or build via command line:

./gradlew assembleDebug

# APK output:
# app/build/outputs/apk/debug/app-debug.apk
```

**Requirements for building:**
- JDK 21
- Android SDK API 35
- Android Studio Ladybug (2024.2+)

---

## Project Structure

```
TreeSurveyApp/
├── app/src/main/java/com/treesurvey/app/
│   ├── domain/
│   │   ├── YoloTreeDetector.kt       # Two-stage CV: trunk + branch detection
│   │   ├── DbhProcessor.kt           # Full CV pipeline (Brown-Conrady, Sobel, IQR)
│   │   ├── ArTreeTracker.kt          # AR measurement engine
│   │   └── MeasurementCoordinator.kt # Orchestrates capture → processing
│   ├── ui/
│   │   ├── screens/                  # All app screens (Home, DBH, AR, History…)
│   │   ├── viewmodels/               # ViewModels
│   │   └── theme/                    # Color palette, typography, shapes
│   ├── data/                         # Room DB + local repository
│   └── network/                      # BLE / WiFi telemetry from TreePod
└── app/src/main/assets/
    └── dbh_segmenter.tflite          # On-device segmentation model
```

---

## CV Pipeline

```
Camera Frame
     │
     ▼  [STAGE 1]
 Tree Trunk Detection
 • Vertical edge density scan
 • IQR-robust width estimate
 • DBH caliper at 1.3 m keypoint
     │
     ▼  [STAGE 2 — nested inside trunk box]
 Branch Detection
 • Diagonal gradient Hough scan
 • Fork junction + tip keypoints
 • Branch inclination angle
     │
     ▼
 Diameter Calculation
 α = atan(W_px / 2·fx)
 D_cyl = 2·Z·sin(α) / (1−sin(α))  ← primary output
```

---

## License

[MIT License](LICENSE) — © 2026 Kinetics Labs / Anant Hejib

---

## Contributing

Pull requests welcome. For major changes please open an issue first.

1. Fork the repo
2. Create your feature branch (`git checkout -b feature/my-feature`)
3. Commit your changes (`git commit -m 'Add my feature'`)
4. Push to the branch (`git push origin feature/my-feature`)
5. Open a Pull Request

# Kinetics TreeGrid — TREE-GRID

> Precision forestry measurement & AR tree analysis for Android

[![License: MIT](https://img.shields.io/badge/License-MIT-green.svg)](LICENSE)
[![Platform](https://img.shields.io/badge/Platform-Android%208.0%2B-brightgreen)](https://developer.android.com)
[![Build](https://img.shields.io/badge/Build-Passing-success)](app/build/outputs/apk/debug/)

---

## Photos and survey map

The app supports annotated **Save to Photos**, per-tree **PDF reports**, foreground phone GPS geotags, manually corrected tree coordinates, and a map of accepted tree survey points. Existing records are preserved by the Room v1-to-v2 migration.

The startup screen lets a surveyor connect an ESP32 TreePod or continue with the phone. The main workflow creates a tree with DBH and location first, then attaches height and crown measurements to that same tree ID. The map renders one dot per tree and includes the linked measurements in its popup. Profile and settings are available from the account icon; dark appearance, location requirement, automatic calibration, and advanced CV diagnostics are stored locally. The supplied cloud API powers the sign-in/sign-up form and synchronizes records and annotated photos between phones after deployment.

Read the [field workflow and device checks](docs/SURVEY_WORKFLOW.md) and [PostGIS server setup](server/README.md). The map works with local points; shared cross-device surveys require deployment of the supplied authenticated API and PostGIS database. Phone GPS is explicitly labelled as a surveyor-position estimate.

The matching ESP32 PlatformIO environment is in [`firmware/treepod-esp32`](firmware/treepod-esp32/README.md). Its network protocol is ready; sensor and camera drivers must be filled in after the exact TreePod board modules and pins are selected.

## Multi-phone cloud sync

The included server now supports account signup/login, Argon2 password hashes, signed sessions, PostGIS tree records, and persistent annotated photo storage. Enter the deployed HTTPS address in **Profile & settings** on every phone. Accepted located trees upload automatically; the app refreshes when it resumes and also provides manual sync actions. Android encrypts the session token with Android Keystore. A live server, domain, TLS certificate, database, and photo volume must still be deployed using [`server/README.md`](server/README.md).

On Android 10 and newer, saving the app's own images to `Pictures/TreeGrid` through MediaStore does not require broad photo-library access. The app requests camera and foreground location together for DBH, writes only its own exported image, and uses the system document picker for PDF destinations.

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

### Phone-camera DBH workflow

1. Measure the distance from the phone camera lens to the nearest bark surface and enter it in metres (or use a valid TreePod range).
2. Hold the phone at 1.3 m above ground and frame one trunk through the centre guide.
3. Follow the live `Move camera left` / `Move camera right` guidance. Capture is enabled only after the detector finds two persistent trunk boundaries and the trunk remains centred for several frames.
4. CameraX captures a full-resolution JPEG; the app corrects its rotation and derives focal length from the selected camera's Camera2 intrinsics or physical lens metadata.
5. The app refines both edges across several high-resolution rows, rejects outliers, calculates cylinder-corrected DBH, and saves an annotated evidence image.
6. Successful DBH results are automatically added to **Measurement History → DBH**, including captures you subsequently retake. Tap **View evidence** for the full image, date, distance and measurement. **Save evidence** accepts the reading after the database write completes; errors remain on the result screen for retry.

Evidence is stored locally on this phone, not uploaded. Existing history entries with a valid image path also show previews. Older entries without an image show an unavailable message; unindexed old JPEGs cannot be reconstructed as measurements. Updating the installed app preserves its data when the package and signing key match. Do not uninstall or clear app data if you want to retain evidence.

The image supplies trunk width in pixels, but it cannot provide metric scale by itself. Accurate DBH therefore requires both a trustworthy lens-to-bark distance and phone-camera calibration. The app now scales intrinsics to the exact capture resolution and reports propagated range/edge/focal uncertainty with every result. If camera metadata is unavailable, it marks the result with the estimated-optics quality flag (`0x08`); high estimated uncertainty is flagged as `0x20`.

Model selection, tensor requirements, training data, and field acceptance gates are documented in [`docs/DBH_MODEL.md`](docs/DBH_MODEL.md). The current repository does not include trained YOLO or trunk-segmentation weights; the live detector is classical CV, and the app reports model fallback with quality flag `0x10`.

---

## Screenshots

| Home | DBH AR Mode | Branch Detection |
|---|---|---|
| _See /docs/screenshots_ | _See /docs/screenshots_ | _See /docs/screenshots_ |

---

## Quick Start

### Requirements
- Android 10 (API 29) or higher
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
    └── dbh_segmenter.tflite          # Optional trained segmentation model
```

---

## CV Pipeline

```
Camera Frame
     │
     ▼  [STAGE 1]
 Tree Trunk Detection
 • Persistent paired-boundary scan
 • No synthetic fallback detection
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

[MIT License](LICENSE) — © 2026 Kinetic Foundry

---

## Contributing

Pull requests welcome. For major changes please open an issue first.

1. Fork the repo
2. Create your feature branch (`git checkout -b feature/my-feature`)
3. Commit your changes (`git commit -m 'Add my feature'`)
4. Push to the branch (`git push origin feature/my-feature`)
5. Open a Pull Request

## Field survey update

Survey, Map and Records share consistent navigation. Home shows local survey counts and a primary DBH capture action. Expand a record to view its annotated photo, save it to Photos, export a PDF or correct coordinates.

See [survey workflow](docs/SURVEY_WORKFLOW.md) and [PostGIS server setup](server/README.md), including the optional HTTPS proxy. Live sharing requires a deployed server.

GitHub Actions builds the APK, runs unit tests and lint, checks PostGIS, and exercises emulator navigation. APKs, reports and screenshots are workflow artifacts.


## DBH and TreePod integration status

The DBH screen uses a shared CameraX viewport for preview, live analysis and
capture; it measures the confirmed 1.3 m mark using consistent edge rows, a
checked lens-to-bark distance and mapped camera intrinsics. Detection loss or
stale readings remove capture readiness. HSV supports boundary refinement;
without validated trunk weights this remains a labelled classical fallback.
Uncertainty on the result is propagated from stated assumptions, not a measured
field accuracy claim. The obsolete simulated AR save path is disabled.

See [DBH training and field validation](docs/DBH_MODEL.md) and the
[TreePod firmware setup and protocol](firmware/treepod-esp32/README.md).
Firmware protocol 2 adds password connection, sample freshness, separate sensor
and camera tasks, and capture-ID/range-bound JPEG retrieval. Physical drivers
still require the actual board/sensors, pins and calibration. Neither a successful
build nor the model deployment gate replaces real-device and tape validation.

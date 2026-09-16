# TreePod ESP32 firmware (protocol 2)

This firmware and the Android client use the same capture contract. The protocol
and sampling pipeline are implemented; the physical board drivers still need the
actual board, rangefinder, IMU, camera, battery circuit, pin map and calibration.
The defaults report unavailable hardware, never invented readings. Do not flash
the generic `esp32dev` target onto a different board.

## Build

1. Copy `include/secrets.example.h` to ignored `include/secrets.h`. Set a unique
   12-63 character ASCII Wi-Fi password, SSID and serial. The sample password is
   rejected at startup. The Android connection screen accepts this password.
2. Select the actual PlatformIO board. Run `python -m platformio run` here.
3. Only after confirming board and pins, use `python -m platformio run -t upload`.

Windows: if GCC reports `CreateProcess: No such file or directory` on a long
workspace path, use a short `PLATFORMIO_CORE_DIR` (or its existing NTFS 8.3 path).
Long expanded compiler include arguments can exceed Windows process limits.

## Readings and capture

- A sensor task polls the hardware adapter every 10 ms. Its read must be bounded
  to 20 ms; return false when there is no NEW physical sample. Preserve its actual
  `millis()` timestamp instead of timestamping cached data again.
- A five-sample median requires quality >=0.8 and spread <=max(2 cm, 1% of range).
  This is a stability criterion, not an accuracy claim. Invalid samples reset
  acquisition. A sample older than 250 ms cannot support capture.
- Telemetry is sent at 20 Hz with sequence, sample age, validity and motion flags.
  Invalid values are JSON null, with zero range quality. Android ignores capture
  acknowledgements as telemetry and rejects stale readings and negative/positive
  excessive yaw rates equally.
- A separate camera task handles one capture. It verifies range/IMU stability
  before and after a fresh JPEG. A JPEG has a maximum size of 4 MiB. It is kept
  for retries, protected from replacement for 15 seconds and released at 30
  seconds. Requests with the same ID are idempotent.
- The synchronous HTTP server sends bounded JPEG chunks, with a 5-second transfer
  deadline. Sensor sampling continues during transfer; WebSocket servicing can
  pause during the transfer. This is still-image capture, not continuous video.
- Missing camera drivers return HTTP 503, never `capture_pending` indefinitely.

## Wire contract

`GET http://192.168.4.1:8081/handshake` returns `protocol_version: 2`, sensor
capabilities and measured calibration. Android refuses older firmware for this
capture workflow. `ws://192.168.4.1:8080/telemetry` carries telemetry and accepts
`{"cmd":"capture","measurement_id":"<UUID>"}`.

`GET /capture/{measurement_id}/jpeg` returns:

| HTTP | Meaning |
|---|---|
| 200 | JPEG; `X-Measurement-Id`, `X-Capture-Millis`, `X-Range-M` belong to this capture |
| 202 | Capture in progress; retry |
| 404 | Command not received or capture expired |
| 409 | Another capture owns the buffer |
| 422 | Calibration, range/motion or fresh-frame validation failed |
| 503 | Camera/worker/driver unavailable |

Android polls with a 12-second deadline, checks ID, content type, length and JPEG
markers, and uses the range attached to the JPEG for external-camera DBH. Phone
camera DBH uses a fresh range plus the user-confirmed sensor-to-phone-lens offset;
zero offset is not assumed. Hardware calibration must define range to the camera
lens/nearest bark surface, not an uncorrected sensor origin.

## Implement the physical board

Add `src/board_hardware.cpp` implementing the functions in `include/hardware.h`.
Do not replace the networking code to add a sensor. Supply the sensor's documented
error estimate to the app separately; median spread is not its uncertainty.

For an Espressif parallel camera, `src/esp_camera_adapter.cpp` is available behind
`TREEPOD_USE_ESP_CAMERA`. Supply `configureTreePodCamera(camera_config_t&)` with
actual pins, clock, JPEG resolution and PSRAM policy; supply the matching
`cameraCalibration()`. The adapter uses a single owned frame buffer, drops frames
from before the trigger, checks dimensions and returns buffers on every release.
No board-specific pins are guessed. See the [Espressif camera API](https://github.com/espressif/esp32-camera).

Before field release, validate timestamp alignment, range offset, IMU axes/sign,
Wi-Fi loss/reconnect, battery brownout, capture retry and JPEG memory use on the
actual board. Measure known cylinders and real trunks with a tape across multiple
phones/distances; see [DBH model and field validation](../../docs/DBH_MODEL.md).

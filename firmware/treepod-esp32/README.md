# TreePod ESP32 firmware environment

This PlatformIO project implements the network contract already used by the TreeGrid Android app:

- ESP32 Wi-Fi access point configured in `include/secrets.h`
- `GET http://192.168.4.1:8081/handshake`
- WebSocket telemetry at `ws://192.168.4.1:8080/telemetry`
- Capture commands containing `cmd` and `measurement_id`
- Reserved JPEG route at `/capture/{measurement_id}/jpeg`

Copy `include/secrets.example.h` to `include/secrets.h`, choose a strong local access-point password, install PlatformIO, and run `pio run` or `pio run -t upload`.

The hardware adapters in `src/main.cpp` deliberately report unavailable sensors until the exact camera module, rangefinder, IMU, battery circuit, and pins are selected. Implement `readSensors()`, the readiness functions, and JPEG capture for that board before field use. The Android app can still run DBH with its phone camera and connect to the TreePod later from the startup or Survey screen.

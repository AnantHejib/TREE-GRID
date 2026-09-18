# Treepod_V3 Firmware & Hardware Diagnostic Suite

This directory contains the embedded firmware and hardware test suite for the **Treepod_V3** tree survey device.

---

## 1. Hardware Architecture & Detected Specs

- **Microcontroller**: Autables ESP32-S3 CAM N16R8
  - **Flash**: 16 MB
  - **PSRAM**: 8 MB Octal PSRAM (OPI)
  - **Interface**: Type-C CH343 High-Speed Serial (`COM9`)
- **LiDAR Sensor**: PONO TSD20 Single-Point ToF (0.05m – 20m, 200Hz)
- **Display**: 1.3" 128x64 I2C OLED (SH1106 Driver, Address `0x3C`)
- **IMU**: M5Stack MPU6886 6-Axis Motion Sensor (Address `0x68`)
- **Power Management**:
  - 18650 Li-ion 3.7V Battery Cell
  - DFRobot Multi-output DC-DC Buck Converter (3.3V / 5V rails)
  - Battery Monitoring: MAX17048 I2C Fuel Gauge (`0x36`) or ADC Voltage Divider (GPIO 1)

---

## 2. Pin Mapping Table

| Component | Signal | ESP32-S3 Pin | Notes |
|---|---|---|---|
| **TSD20 LiDAR** | TX | **GPIO 42** (RX2) | Connects to ESP32 RX |
| **TSD20 LiDAR** | RX | **GPIO 41** (TX2) | Connects to ESP32 TX |
| **TSD20 LiDAR** | VCC & GND | 3.3V / GND | Powered by Buck Converter 3.3V rail |
| **SH1106 OLED** | SDA | **GPIO 20** | Shared I2C Bus |
| **SH1106 OLED** | SCL | **GPIO 21** | Shared I2C Bus |
| **MPU6886 IMU** | SDA | **GPIO 20** | Shared I2C Bus |
| **MPU6886 IMU** | SCL | **GPIO 21** | Shared I2C Bus |
| **Battery Divider** | ADC Sense | **GPIO 1** | Optional ADC battery monitor divider |
| **MAX17048** (if installed) | SDA / SCL | **GPIO 20 / 21** | Auto-detected at address `0x36` |

---

## 3. Directory Layout

```
firmware/
├── bin/
│   └── arduino-cli.exe          # Local embedded CLI toolchain
├── tests/                       # Modular Component Test Sketches
│   ├── 01_tof_tsd20_test/       # Code 1: TSD20 ToF LiDAR distance test
│   ├── 02_oled_sh1106_test/     # Code 2: 1.3" SH1106 OLED test
│   ├── 03_imu_mpu6886_test/     # Code 3: MPU6886 IMU & calibration test
│   ├── 04_battery_power_test/   # Code 4: Battery & Buck converter power test
│   └── 05_hardware_diagnostic_all/ # Complete hardware scan & self-test
├── treepod_v3/
│   └── treepod_v3.ino           # Unified Production Firmware for Treepod_V3
├── compile.bat                  # 1-Click build script
├── flash.bat                    # 1-Click upload to COM9
├── monitor.bat                  # 1-Click serial monitor at 115200 baud
├── monitor.py                   # Python-based color serial console
└── treepod-esp32/
    └── platformio.ini           # PlatformIO project configuration
```

---

## 4. How to Test Individual Modules

Each hardware module can be tested in isolation before flashing the full firmware:

1. **TSD20 LiDAR Test**:
   ```cmd
   compile.bat tests\01_tof_tsd20_test\01_tof_tsd20_test.ino
   flash.bat tests\01_tof_tsd20_test\01_tof_tsd20_test.ino COM9
   ```
2. **OLED Screen Test**:
   ```cmd
   compile.bat tests\02_oled_sh1106_test\02_oled_sh1106_test.ino
   flash.bat tests\02_oled_sh1106_test\02_oled_sh1106_test.ino COM9
   ```
3. **MPU6886 IMU & Calibration**:
   ```cmd
   compile.bat tests\03_imu_mpu6886_test\03_imu_mpu6886_test.ino
   flash.bat tests\03_imu_mpu6886_test\03_imu_mpu6886_test.ino COM9
   ```
4. **Battery & Power Rail**:
   ```cmd
   compile.bat tests\04_battery_power_test\04_battery_power_test.ino
   flash.bat tests\04_battery_power_test\04_battery_power_test.ino COM9
   ```
5. **Full Hardware Diagnostics**:
   ```cmd
   compile.bat tests\05_hardware_diagnostic_all\05_hardware_diagnostic_all.ino
   flash.bat tests\05_hardware_diagnostic_all\05_hardware_diagnostic_all.ino COM9
   ```

---

## 5. Running the Unified `Treepod_V3` Firmware

The unified firmware combines all sensors into a cohesive system:
- Streams real-time distance and tilt angles to the **1.3" OLED**.
- Broadcasts JSON telemetry frames over **WebSockets (port 8080)** for the Android app.
- Serves HTTP configuration and handshake on **port 8081**.
- Creates Wi-Fi Access Point: **`Treepod_V3`** (Password: `treepod2026`).

To compile and upload `Treepod_V3`:
```cmd
compile.bat treepod_v3\treepod_v3.ino
flash.bat treepod_v3\treepod_v3.ino COM9
monitor.bat COM9
```

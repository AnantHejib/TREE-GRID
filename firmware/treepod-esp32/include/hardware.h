#pragma once
#include <Arduino.h>

// Implement these functions in board_hardware.cpp for the installed sensors.
// Timestamp a NEW physical sample with millis(); never timestamp cached data anew.
struct SensorReading {
  float rangeM = NAN;
  float rangeQuality = 0;
  float pitchDeg = NAN;
  float rollDeg = NAN;
  float yawRateDegS = NAN;
  int batteryPercent = -1;
  uint32_t sampledAtMs = 0;
  bool rangeValid = false;
  bool imuValid = false;
};
struct CameraCalibration {
  const char *id = "UNCONFIGURED";
  int width = 0, height = 0;
  float fx = 0, fy = 0, cx = 0, cy = 0;
  float k1 = 0, k2 = 0, p1 = 0, p2 = 0;
  float laserX = 0, laserY = 0, imuOffsetDeg = 0;
};
struct JpegFrame {
  const uint8_t *data = nullptr;
  size_t size = 0;
  uint32_t capturedAtMs = 0;
  void *handle = nullptr;
};
void beginHardware();
// Bounded read (<=20 ms). Return false when no new sample is available.
bool readHardwareSample(SensorReading &sample);
bool cameraReady();
CameraCalibration cameraCalibration();
// Return a NEW JPEG after trigger, owned until releaseCameraFrame. Max 4 MiB.
bool acquireCameraFrame(JpegFrame &frame);
void releaseCameraFrame(JpegFrame &frame);

void beginCameraHardware();

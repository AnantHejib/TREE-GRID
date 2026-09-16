#include "hardware.h"
// Weak defaults keep unconfigured hardware explicitly unavailable. Board-specific
// strong definitions replace these without modifying network/protocol code.
void __attribute__((weak)) beginHardware() {}
bool __attribute__((weak)) readHardwareSample(SensorReading &) { return false; }
bool __attribute__((weak)) cameraReady() { return false; }
CameraCalibration __attribute__((weak)) cameraCalibration() { return {}; }
bool __attribute__((weak)) acquireCameraFrame(JpegFrame &) { return false; }
void __attribute__((weak)) releaseCameraFrame(JpegFrame &frame) { frame = {}; }

void __attribute__((weak)) beginCameraHardware() {}

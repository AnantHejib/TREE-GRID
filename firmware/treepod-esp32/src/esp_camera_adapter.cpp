// Enable TREEPOD_USE_ESP_CAMERA only for a confirmed esp32-camera board.
// Supply configureTreePodCamera() with its exact pins/clock/resolution and a
// matching cameraCalibration() in board_hardware.cpp. No guessed pin mapping.
#ifdef TREEPOD_USE_ESP_CAMERA
#include "hardware.h"
#include <esp_camera.h>
#include <esp_timer.h>
static bool initialized = false;
bool __attribute__((weak)) configureTreePodCamera(camera_config_t &) { return false; }
void beginCameraHardware() {
  camera_config_t config = {};
  if (!configureTreePodCamera(config)) return;
  config.pixel_format = PIXFORMAT_JPEG;
  // One owned frame minimizes RAM and prevents a queued stream consuming CPU.
  config.fb_count = 1;
  initialized = esp_camera_init(&config) == ESP_OK;
}
bool cameraReady() { return initialized; }
bool acquireCameraFrame(JpegFrame &out) {
  if (!initialized) return false;
  const int64_t triggerUs = esp_timer_get_time();
  for (int attempt = 0; attempt < 3; ++attempt) {
    camera_fb_t *fb = esp_camera_fb_get();
    if (!fb) return false;
    const int64_t frameUs = int64_t(fb->timestamp.tv_sec) * 1000000LL + fb->timestamp.tv_usec;
    const auto cal = cameraCalibration();
    const bool valid = fb->format == PIXFORMAT_JPEG && fb->width == size_t(cal.width) &&
        fb->height == size_t(cal.height) && frameUs >= triggerUs && frameUs - triggerUs <= 3000000;
    if (valid) {
      out.data = fb->buf; out.size = fb->len; out.handle = fb;
      out.capturedAtMs = uint32_t(frameUs / 1000); return true;
    }
    esp_camera_fb_return(fb);
  }
  return false;
}
void releaseCameraFrame(JpegFrame &frame) {
  if (frame.handle) esp_camera_fb_return(static_cast<camera_fb_t *>(frame.handle));
  frame = {};
}
#endif

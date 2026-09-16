#include <Arduino.h>
#include <ArduinoJson.h>
#include <WebServer.h>
#include <WebSocketsServer.h>
#include <WiFi.h>
#include "secrets.h"
#include "hardware.h"
#include "range_window.h"

WebServer controlServer(8081);
WebSocketsServer telemetryServer(8080);
QueueHandle_t sensorQueue;
QueueHandle_t captureQueue;
SemaphoreHandle_t captureMutex;
struct CaptureJob { char id[65]; };
struct CaptureState {
  char id[65] = {};
  int status = 404;
  uint32_t startedAt = 0;
  JpegFrame jpeg;
  SensorReading sample;
} captureState;
SensorReading latest;
bool workersReady = false;
bool networkingReady = false;

bool fresh(const SensorReading &s) { return uint32_t(millis() - s.sampledAtMs) <= 250; }
bool stable(const SensorReading &s) {
  return fresh(s) && s.rangeValid && s.imuValid && isfinite(s.yawRateDegS) &&
      fabsf(s.yawRateDegS) < 2.5f && isfinite(s.pitchDeg) && isfinite(s.rollDeg);
}
bool calibrated(const CameraCalibration &c) {
  return c.id && strcmp(c.id, "UNCONFIGURED") && c.width > 0 && c.height > 0 &&
      isfinite(c.fx) && isfinite(c.fy) && c.fx > 0 && c.fy > 0 &&
      isfinite(c.cx) && isfinite(c.cy) && c.cx >= 0 && c.cx < c.width && c.cy >= 0 && c.cy < c.height;
}

void sensorTask(void *) {
  RangeWindow window;
  SensorReading sample;
  for (;;) {
    if (readHardwareSample(sample)) {
      float median = NAN, spread = NAN;
      const bool valid = sample.rangeValid && window.push(sample.rangeM, sample.rangeQuality,
          sample.sampledAtMs, millis(), median, spread);
      if (!sample.rangeValid) window.reset();
      sample.rangeValid = valid;
      // Median spread is a stability check, NOT claimed rangefinder accuracy.
      sample.rangeM = valid ? median : NAN;
      if (!valid) sample.rangeQuality = 0;
      xQueueOverwrite(sensorQueue, &sample);
    }
    vTaskDelay(pdMS_TO_TICKS(10));
  }
}

void cameraTask(void *) {
  CaptureJob job;
  for (;;) {
    if (xQueueReceive(captureQueue, &job, portMAX_DELAY) != pdTRUE) continue;
    SensorReading before;
    xQueuePeek(sensorQueue, &before, 0);
    JpegFrame frame;
    int status = 503;
    if (cameraReady() && calibrated(cameraCalibration())) {
      status = 422;
      if (stable(before)) {
        const uint32_t triggerMs = millis();
        if (acquireCameraFrame(frame)) {
          SensorReading after;
          xQueuePeek(sensorQueue, &after, 0);
          const bool jpegOk = frame.data && frame.size >= 4 && frame.size <= 4 * 1024 * 1024 &&
              frame.data[0] == 0xff && frame.data[1] == 0xd8 &&
              frame.data[frame.size - 2] == 0xff && frame.data[frame.size - 1] == 0xd9;
          const bool newFrame = uint32_t(frame.capturedAtMs - triggerMs) <= 3000;
          status = jpegOk && newFrame && stable(after) &&
              fabsf(after.rangeM - before.rangeM) <= fmaxf(0.02f, before.rangeM * 0.01f) ? 200 : 422;
        } else status = 503;
      }
    }
    xSemaphoreTake(captureMutex, portMAX_DELAY);
    if (status == 200) { captureState.jpeg = frame; captureState.sample = before; }
    else releaseCameraFrame(frame);
    captureState.status = status;
    xSemaphoreGive(captureMutex);
  }
}

void sendHandshake() {
  JsonDocument response;
  response["protocol_version"] = 2;
  response["serial"] = TREEPOD_SERIAL;
  response["firmware"] = TREEPOD_FIRMWARE_VERSION;
  response["camera_ok"] = workersReady && cameraReady();
  response["range_ok"] = workersReady && fresh(latest) && latest.rangeValid;
  response["imu_ok"] = workersReady && fresh(latest) && latest.imuValid;
  response["battery_pct"] = latest.batteryPercent;
  const auto c = cameraCalibration();
  response["calibrated"] = calibrated(c);
  JsonObject cal = response["calibration"].to<JsonObject>();
  cal["id"] = c.id; cal["img_w"] = c.width; cal["img_h"] = c.height;
  cal["fx"] = c.fx; cal["fy"] = c.fy; cal["cx"] = c.cx; cal["cy"] = c.cy;
  cal["k1"] = c.k1; cal["k2"] = c.k2; cal["p1"] = c.p1; cal["p2"] = c.p2;
  cal["laser_x"] = c.laserX; cal["laser_y"] = c.laserY; cal["imu_laser_offset_deg"] = c.imuOffsetDeg;
  String body; serializeJson(response, body);
  controlServer.sendHeader("Cache-Control", "no-store");
  controlServer.send(200, "application/json", body);
}

bool validId(const char *id) {
  if (!id) return false;
  const size_t n = strlen(id);
  if (!n || n > 64) return false;
  for (size_t i = 0; i < n; ++i) if (!isalnum(static_cast<unsigned char>(id[i])) && id[i] != '-') return false;
  return true;
}
void onTelemetryEvent(uint8_t client, WStype_t type, uint8_t *payload, size_t length) {
  if (type != WStype_TEXT || length > 256) return;
  JsonDocument command;
  if (deserializeJson(command, payload, length) != DeserializationError::Ok || command["cmd"] != "capture") return;
  const char *id = command["measurement_id"] | "";
  if (!validId(id) || !workersReady) return;
  xSemaphoreTake(captureMutex, portMAX_DELAY);
  if (strcmp(id, captureState.id) == 0) { xSemaphoreGive(captureMutex); return; } // idempotent retry
  // Keep completed capture for 15 seconds so a second phone cannot steal it.
  if (captureState.status == 202 || (captureState.id[0] && uint32_t(millis() - captureState.startedAt) < 15000)) {
    xSemaphoreGive(captureMutex);
    telemetryServer.sendTXT(client, "{\"event\":\"capture_busy\"}"); return;
  }
  releaseCameraFrame(captureState.jpeg);
  strlcpy(captureState.id, id, sizeof(captureState.id));
  captureState.startedAt = millis();
  captureState.status = cameraReady() ? 202 : 503;
  if (captureState.status == 202) {
    CaptureJob job; strlcpy(job.id, id, sizeof(job.id));
    if (xQueueSend(captureQueue, &job, 0) != pdTRUE) captureState.status = 503;
  }
  xSemaphoreGive(captureMutex);
}

void handleMissingRoute() {
  const String uri = controlServer.uri();
  if (controlServer.method() != HTTP_GET || !uri.startsWith("/capture/") || !uri.endsWith("/jpeg")) {
    controlServer.send(404, "text/plain", "Not found"); return;
  }
  const String id = uri.substring(9, uri.length() - 5);
  if (!validId(id.c_str())) { controlServer.send(400, "text/plain", "Invalid ID"); return; }
  if (!workersReady) { controlServer.send(503, "text/plain", "Hardware workers unavailable"); return; }
  xSemaphoreTake(captureMutex, portMAX_DELAY);
  controlServer.sendHeader("Cache-Control", "no-store");
  if (id != captureState.id) {
    const int status = captureState.id[0] ? 409 : 404;
    controlServer.send(status, "text/plain", "Capture not available for this ID");
  } else if (captureState.status == 200) {
    controlServer.sendHeader("X-Measurement-Id", captureState.id);
    controlServer.sendHeader("X-Capture-Millis", String(captureState.jpeg.capturedAtMs));
    controlServer.sendHeader("X-Range-M", String(captureState.sample.rangeM, 4));
    controlServer.setContentLength(captureState.jpeg.size);
    controlServer.send(200, "image/jpeg", "");
    WiFiClient connection = controlServer.client();
    size_t sent = 0;
    const uint32_t start = millis();
    while (sent < captureState.jpeg.size && connection.connected() && uint32_t(millis() - start) < 5000) {
      const size_t n = connection.write(captureState.jpeg.data + sent, min(size_t(4096), captureState.jpeg.size - sent));
      if (!n) break;
      sent += n; yield();
    }
    if (sent != captureState.jpeg.size) connection.stop();
  } else {
    if (captureState.status == 202) controlServer.sendHeader("Retry-After", "1");
    controlServer.send(captureState.status, "text/plain", captureState.status == 202 ? "Capturing" : "Hardware or synchronized sample unavailable");
  }
  xSemaphoreGive(captureMutex);
}

void publishTelemetry() {
  static uint32_t lastSent = 0, sequence = 0;
  if (uint32_t(millis() - lastSent) < 50) return;
  lastSent = millis();
  JsonDocument frame;
  const bool valid = workersReady && fresh(latest) && latest.rangeValid;
  frame["sequence"] = ++sequence; frame["uptime_ms"] = millis();
  frame["sample_age_ms"] = uint32_t(millis() - latest.sampledAtMs);
  frame["range_valid"] = valid;
  frame["range_m"] = valid ? latest.rangeM : NAN;
  frame["range_quality"] = valid ? latest.rangeQuality : 0;
  frame["pitch_deg"] = latest.imuValid ? latest.pitchDeg : NAN;
  frame["roll_deg"] = latest.imuValid ? latest.rollDeg : NAN;
  frame["yaw_rate_deg_s"] = latest.imuValid ? latest.yawRateDegS : NAN;
  frame["motion_stable"] = workersReady && stable(latest);
  frame["battery_pct"] = latest.batteryPercent;
  frame["pod_state"] = valid && latest.imuValid ? "READY" : "SENSOR_ERROR";
  char body[512]; const size_t n = serializeJson(frame, body, sizeof(body));
  if (n < sizeof(body)) telemetryServer.broadcastTXT(body, n);
}

void setup() {
  Serial.begin(115200);
  if (strlen(TREEPOD_AP_PASSWORD) < 12 || !strcmp(TREEPOD_AP_PASSWORD, "replace-with-12-or-more-characters")) {
    Serial.println("Configure a unique TreePod Wi-Fi password before use."); return;
  }
  beginHardware();
  beginCameraHardware();
  sensorQueue = xQueueCreate(1, sizeof(SensorReading));
  captureQueue = xQueueCreate(1, sizeof(CaptureJob));
  captureMutex = xSemaphoreCreateMutex();
  if (!sensorQueue || !captureQueue || !captureMutex) return;
  xQueueOverwrite(sensorQueue, &latest);
  const bool sensorOk = xTaskCreate(sensorTask, "sensors", 4096, nullptr, 2, nullptr) == pdPASS;
  const bool cameraOk = xTaskCreate(cameraTask, "camera", 6144, nullptr, 1, nullptr) == pdPASS;
  workersReady = sensorOk && cameraOk;
  WiFi.mode(WIFI_AP);
  WiFi.setSleep(false);
  if (!WiFi.softAP(TREEPOD_AP_SSID, TREEPOD_AP_PASSWORD, 1, false, 3)) return;
  controlServer.on("/handshake", HTTP_GET, sendHandshake);
  controlServer.onNotFound(handleMissingRoute);
  controlServer.begin(); telemetryServer.begin();
  telemetryServer.enableHeartbeat(5000, 3000, 2);
  telemetryServer.onEvent(onTelemetryEvent);
  networkingReady = true;
}
void loop() {
  if (!networkingReady) { delay(100); return; }
  if (sensorQueue) xQueuePeek(sensorQueue, &latest, 0);
  controlServer.handleClient(); telemetryServer.loop(); publishTelemetry();
  if (captureMutex && xSemaphoreTake(captureMutex, 0) == pdTRUE) {
    if (captureState.status != 202 && captureState.id[0] && uint32_t(millis() - captureState.startedAt) > 30000) {
      releaseCameraFrame(captureState.jpeg); captureState = {};
    }
    xSemaphoreGive(captureMutex);
  }
  delay(1);
}

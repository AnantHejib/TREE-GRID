#include <Arduino.h>
#include <ArduinoJson.h>
#include <WebServer.h>
#include <WebSocketsServer.h>
#include <WiFi.h>
#include "secrets.h"

WebServer controlServer(8081);
WebSocketsServer telemetryServer(8080);

// Replace these functions with the selected rangefinder, IMU, battery, and
// camera board drivers. Keeping hardware access behind this interface lets the
// Android protocol remain stable when sensors change.
struct SensorReading {
  float rangeM = 0.0f;
  float rangeQuality = 0.0f;
  float pitchDeg = 0.0f;
  float rollDeg = 0.0f;
  float yawRateDegS = 0.0f;
  int batteryPercent = 0;
};

SensorReading readSensors() { return {}; }
bool cameraReady() { return false; }
bool rangefinderReady() { return false; }
bool imuReady() { return false; }

void sendHandshake() {
  JsonDocument response;
  response["serial"] = TREEPOD_SERIAL;
  response["firmware"] = TREEPOD_FIRMWARE_VERSION;
  response["camera_ok"] = cameraReady();
  response["range_ok"] = rangefinderReady();
  response["imu_ok"] = imuReady();
  response["battery_pct"] = readSensors().batteryPercent;
  JsonObject calibration = response["calibration"].to<JsonObject>();
  calibration["id"] = "UNCONFIGURED";
  calibration["img_w"] = 0;
  calibration["img_h"] = 0;
  calibration["fx"] = 0;
  calibration["fy"] = 0;
  calibration["cx"] = 0;
  calibration["cy"] = 0;
  calibration["k1"] = 0;
  calibration["k2"] = 0;
  calibration["p1"] = 0;
  calibration["p2"] = 0;
  calibration["laser_x"] = 0;
  calibration["laser_y"] = 0;
  calibration["imu_laser_offset_deg"] = 0;
  String body;
  serializeJson(response, body);
  controlServer.send(200, "application/json", body);
}

void handleMissingRoute() {
  if (controlServer.uri().startsWith("/capture/") && controlServer.uri().endsWith("/jpeg")) {
    controlServer.send(503, "text/plain", "Camera driver is not configured for this TreePod board");
    return;
  }
  controlServer.send(404, "text/plain", "Not found");
}

void onTelemetryEvent(uint8_t client, WStype_t type, uint8_t *payload, size_t length) {
  if (type != WStype_TEXT) return;
  JsonDocument command;
  if (deserializeJson(command, payload, length) != DeserializationError::Ok) return;
  if (command["cmd"] == "capture") {
    // The Android app fetches /capture/{measurement_id}/jpeg after this command.
    // Store a freshly captured JPEG by that ID when the final camera board is selected.
    telemetryServer.sendTXT(client, "{\"event\":\"capture_pending\"}");
  }
}

void publishTelemetry() {
  static uint32_t lastSent = 0;
  if (millis() - lastSent < 50) return;
  lastSent = millis();
  const SensorReading reading = readSensors();
  JsonDocument frame;
  frame["range_m"] = reading.rangeM;
  frame["range_quality"] = reading.rangeQuality;
  frame["pitch_deg"] = reading.pitchDeg;
  frame["roll_deg"] = reading.rollDeg;
  frame["yaw_rate_deg_s"] = reading.yawRateDegS;
  frame["battery_pct"] = reading.batteryPercent;
  frame["pod_state"] = rangefinderReady() && imuReady() ? "READY" : "SENSOR_ERROR";
  String body;
  serializeJson(frame, body);
  telemetryServer.broadcastTXT(body);
}

void setup() {
  Serial.begin(115200);
  WiFi.mode(WIFI_AP);
  WiFi.softAP(TREEPOD_AP_SSID, TREEPOD_AP_PASSWORD);
  controlServer.on("/handshake", HTTP_GET, sendHandshake);
  controlServer.onNotFound(handleMissingRoute);
  controlServer.begin();
  telemetryServer.begin();
  telemetryServer.onEvent(onTelemetryEvent);
}

void loop() {
  controlServer.handleClient();
  telemetryServer.loop();
  publishTelemetry();
}


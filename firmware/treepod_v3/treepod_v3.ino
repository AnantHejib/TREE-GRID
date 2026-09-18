/*
 * ============================================================================
 * Project: Treepod_V3
 * Description: Complete Firmware for Tree Survey Device (Treepod V3)
 * Target Hardware: Autables ESP32-S3 CAM N16R8 (16MB Flash, 8MB Octal PSRAM)
 *
 * Connected Sensors & Modules:
 *   - LiDAR: PONO TSD20 20m Single-Point ToF (UART2: RX=GPIO42, TX=GPIO41, 460800 baud)
 *   - OLED: 1.3" 128x64 I2C Display (SH1106 Driver: SDA=GPIO20, SCL=GPIO21, Addr=0x3C)
 *   - IMU: M5Stack MPU6886 6-Axis Motion Sensor (I2C: SDA=GPIO20, SCL=GPIO21, Addr=0x68)
 *   - Battery/Power: 18650 Li-ion + DFRobot Buck Converter (MAX17048 I2C / ADC Pin 1)
 *   - Output: Real-time OLED Dashboard + Live Serial Monitor Stream (115200 baud)
 *             + Wi-Fi SoftAP ("Treepod_V3") + WebSockets Telemetry (port 8080)
 * ============================================================================
 */

#include <Arduino.h>
#include <Wire.h>
#include <WiFi.h>
#include <DNSServer.h>
#include <ESPmDNS.h>
#include <WebServer.h>
#include <WebSocketsServer.h>
#include <ArduinoJson.h>
#include <Preferences.h>
#include <Adafruit_GFX.h>
#include <Adafruit_SH110X.h>
#include <math.h>
#include "esp_camera.h"
#include "esp_wifi.h"
#include "dashboard_html.h"
#if __has_include("HWCDC.h")
#include "HWCDC.h"
#endif

// ----------------------------------------------------------------------------
// DUAL SERIAL ROUTING (Supports Native USB CDC + Hardware UART0 concurrently)
// ----------------------------------------------------------------------------
#if ARDUINO_USB_CDC_ON_BOOT
  // When CDC on boot is enabled, Serial is Hardware CDC, Serial0 is UART0
  #define HAS_SECONDARY_SERIAL 1
  #define SecondarySerial Serial0
#elif defined(ARDUINO_USB_MODE) && (ARDUINO_USB_MODE != 0)
  // When CDC on boot is disabled but USB mode is CDC, Serial is UART0, USBSerial is CDC
  #define HAS_SECONDARY_SERIAL 1
  #define SecondarySerial USBSerial
#else
  #define HAS_SECONDARY_SERIAL 0
#endif

inline void dualPrint(const String &s) {
  Serial.print(s);
#if HAS_SECONDARY_SERIAL
  SecondarySerial.print(s);
#endif
}

inline void dualPrintln(const String &s = "") {
  Serial.println(s);
#if HAS_SECONDARY_SERIAL
  SecondarySerial.println(s);
#endif
}

inline void dualPrintf(const char *format, ...) {
  char loc_buf[512];
  va_list arg;
  va_start(arg, format);
  vsnprintf(loc_buf, sizeof(loc_buf), format, arg);
  va_end(arg);
  Serial.print(loc_buf);
#if HAS_SECONDARY_SERIAL
  SecondarySerial.print(loc_buf);
#endif
}

inline void dualWrite(const uint8_t *buf, size_t len) {
  Serial.write(buf, len);
#if HAS_SECONDARY_SERIAL
  SecondarySerial.write(buf, len);
#endif
}

inline void dualFlush() {
  Serial.flush();
#if HAS_SECONDARY_SERIAL
  SecondarySerial.flush();
#endif
}

// ----------------------------------------------------------------------------
// PIN DEFINITIONS & CONFIGURATION
// ----------------------------------------------------------------------------
#define DEVICE_NAME             "Treepod_V3"
#define FIRMWARE_VERSION        "3.1.0"
#define TELEMETRY_JSON_CAPACITY 1024
#define AP_SSID                 "Treepod_V3"
#define AP_PASSWORD             "treepod2026"

// I2C Bus Pins (OLED & MPU6886)
#define I2C_SDA_PIN             20
#define I2C_SCL_PIN             21

// LiDAR UART Pins (TSD20)
#define LIDAR_RX_PIN            42
#define LIDAR_TX_PIN            41
#define LIDAR_BAUD              460800

// OLED Display (SH1106 1.3" 128x64)
#define SCREEN_WIDTH            128
#define SCREEN_HEIGHT           64
#define OLED_ADDR               0x3C
#define OLED_RESET              -1

// MPU6886 IMU Address
#define MPU_ADDR                0x68

// Battery ADC Pin & Divider
#define BATT_ADC_PIN            1
#define BATT_DIVIDER_RATIO      2.0f
#define MAX17048_ADDR           0x36

// ESP32-S3 CAM Pins (Autables / Freenove / ESP32S3_EYE Standard)
#define CAM_PIN_PWDN    -1
#define CAM_PIN_RESET   -1
#define CAM_PIN_XCLK    15
#define CAM_PIN_SIOD     4
#define CAM_PIN_SIOC     5

#define CAM_PIN_D7      16
#define CAM_PIN_D6      17
#define CAM_PIN_D5      18
#define CAM_PIN_D4      12
#define CAM_PIN_D3      10
#define CAM_PIN_D2       8
#define CAM_PIN_D1       9
#define CAM_PIN_D0      11
#define CAM_PIN_VSYNC    6
#define CAM_PIN_HREF     7
#define CAM_PIN_PCLK    13

// RGB Status LED Pins & LEDC PWM Channels (GPIO 3, 14, 47)
#define DEFAULT_LED_PIN_R       3
#define DEFAULT_LED_PIN_G       14
#define DEFAULT_LED_PIN_B       47
#define LEDC_CH_R               4
#define LEDC_CH_G               5
#define LEDC_CH_B               6
#define LEDC_TIMER_BIT          8
#define LEDC_BASE_FREQ          5000

// ----------------------------------------------------------------------------
// GLOBAL OBJECTS & STATE
// ----------------------------------------------------------------------------
HardwareSerial LIDAR_SERIAL(2);
Adafruit_SH1106G display(SCREEN_WIDTH, SCREEN_HEIGHT, &Wire, OLED_RESET);
WebServer server80(80);           // Standard HTTP Port 80 for Google Chrome!
WebServer controlServer(8081);   // Port 8081 for Android App
WebSocketsServer telemetryServer(8080); // Port 8080 for Chrome & Android App
DNSServer dnsServer;             // Captive Portal DNS Server (Port 53)
const byte DNS_PORT = 53;
Preferences prefs;

struct TelemetryData {
  float distanceM = 0.0f;
  uint16_t distanceMm = 0;
  bool distanceValid = false;
  float ax = 0.0f, ay = 0.0f, az = 0.0f;
  float gx = 0.0f, gy = 0.0f, gz = 0.0f;
  float pitchDeg = 0.0f;
  float rollDeg = 0.0f;
  float yawDeg = 0.0f;
  float yawRateDegS = 0.0f;
  float batteryVolts = 4.0f;
  int batteryPct = 100;
  bool oledOk = false;
  bool imuOk = false;
  bool lidarOk = false;
  bool cameraOk = false;
  String podState = "ready";
  uint32_t lastLidarPacketTime = 0;
} pod;

// IMU Calibration Offsets
float axOffset = 0, ayOffset = 0, azOffset = 0;
float gxOffset = 0, gyOffset = 0, gzOffset = 0;
bool max17048Detected = false;

// Camera & Cloud Photo State
uint8_t *latestPhotoBuf = NULL;
size_t latestPhotoLen = 0;
size_t latestPhotoCapacity = 0;
uint32_t latestPhotoId = 0;
uint32_t latestPhotoTime = 0;
float latestPhotoDist = 0.0f;
float latestPhotoPitch = 0.0f;
float latestPhotoRoll = 0.0f;
String latestPhotoMeasurementId = "";

// Laser Zero & Range Calibration Offsets
float pitchZeroOffset = 0.0f;
float rollZeroOffset  = 0.0f;
float rangeScale      = 1.0f;
float rangeOffsetM    = 0.0f;

// ----------------------------------------------------------------------------
// RGB STATUS LED SUBSYSTEM (GPIO 3, 14, 47 - LEDC PWM HARDWARE)
// ----------------------------------------------------------------------------
uint8_t rgbPinR = DEFAULT_LED_PIN_R;
uint8_t rgbPinG = DEFAULT_LED_PIN_G;
uint8_t rgbPinB = DEFAULT_LED_PIN_B;
bool rgbActiveLow = false; // Default active-HIGH (common cathode)

enum RgbMode {
  RGB_MODE_AUTO = 0,
  RGB_MODE_MANUAL,
  RGB_MODE_TEST
};
RgbMode rgbMode = RGB_MODE_AUTO;

uint32_t flashUntilMs = 0;
uint8_t flashR = 0, flashG = 0, flashB = 0;
uint32_t testStepStart = 0;
int testStep = 0;

void applyRgbDuty(uint8_t r, uint8_t g, uint8_t b) {
  uint32_t dutyR = rgbActiveLow ? (255 - r) : r;
  uint32_t dutyG = rgbActiveLow ? (255 - g) : g;
  uint32_t dutyB = rgbActiveLow ? (255 - b) : b;
  ledcWrite(LEDC_CH_R, dutyR);
  ledcWrite(LEDC_CH_G, dutyG);
  ledcWrite(LEDC_CH_B, dutyB);
}

void setRgbColor(uint8_t r, uint8_t g, uint8_t b) {
  rgbMode = RGB_MODE_MANUAL;
  applyRgbDuty(r, g, b);
}

void triggerLedFlash(uint8_t r = 255, uint8_t g = 255, uint8_t b = 255, uint32_t durationMs = 250) {
  flashR = r; flashG = g; flashB = b;
  flashUntilMs = millis() + durationMs;
  applyRgbDuty(r, g, b);
}

void saveRgbConfig() {
  prefs.begin("treepod_led", false);
  prefs.putUChar("pin_r", rgbPinR);
  prefs.putUChar("pin_g", rgbPinG);
  prefs.putUChar("pin_b", rgbPinB);
  prefs.putBool("active_low", rgbActiveLow);
  prefs.end();
  Serial.printf("[Treepod_V3 LED] Saved config: R=GPIO%d, G=GPIO%d, B=GPIO%d (%s)\n",
                rgbPinR, rgbPinG, rgbPinB, rgbActiveLow ? "Active-LOW" : "Active-HIGH");
}

void reattachRgbPins(uint8_t r, uint8_t g, uint8_t b) {
  ledcDetachPin(rgbPinR);
  ledcDetachPin(rgbPinG);
  ledcDetachPin(rgbPinB);
  rgbPinR = r;
  rgbPinG = g;
  rgbPinB = b;
  ledcAttachPin(rgbPinR, LEDC_CH_R);
  ledcAttachPin(rgbPinG, LEDC_CH_G);
  ledcAttachPin(rgbPinB, LEDC_CH_B);
  saveRgbConfig();
}

void initRgbLed() {
  prefs.begin("treepod_led", true);
  rgbPinR = prefs.getUChar("pin_r", DEFAULT_LED_PIN_R);
  rgbPinG = prefs.getUChar("pin_g", DEFAULT_LED_PIN_G);
  rgbPinB = prefs.getUChar("pin_b", DEFAULT_LED_PIN_B);
  rgbActiveLow = prefs.getBool("active_low", false);
  prefs.end();

  ledcSetup(LEDC_CH_R, LEDC_BASE_FREQ, LEDC_TIMER_BIT);
  ledcSetup(LEDC_CH_G, LEDC_BASE_FREQ, LEDC_TIMER_BIT);
  ledcSetup(LEDC_CH_B, LEDC_BASE_FREQ, LEDC_TIMER_BIT);

  ledcAttachPin(rgbPinR, LEDC_CH_R);
  ledcAttachPin(rgbPinG, LEDC_CH_G);
  ledcAttachPin(rgbPinB, LEDC_CH_B);

  applyRgbDuty(0, 0, 0);
  Serial.printf("[Treepod_V3 LED] Initialized on R=GPIO%d, G=GPIO%d, B=GPIO%d (%s)\n",
                rgbPinR, rgbPinG, rgbPinB, rgbActiveLow ? "Active-LOW" : "Active-HIGH");
}

void updateRgbLed();

// ----------------------------------------------------------------------------
// 2-POINT PYTHAGOREAN DISTANCE STATE MACHINE
// ----------------------------------------------------------------------------
struct SurveyPoint {
  float distM = 0.0f;
  float pitchDeg = 0.0f;
  float rollDeg = 0.0f;
  float yawDeg = 0.0f;
  bool saved = false;
  uint32_t timestampMs = 0;
};

struct TwoPointState {
  SurveyPoint p1;
  SurveyPoint p2;
  bool hasResult = false;
  float dist3dM = 0.0f;
  float deltaHM = 0.0f;
  float deltaHorizM = 0.0f;
  float pitchDeltaDeg = 0.0f;
  float yawDeltaDeg = 0.0f;
  uint32_t bannerShowUntil = 0;
  String bannerMode = "";
} twoPoint;

// ----------------------------------------------------------------------------
// INTERACTIVE 6-AXIS MOTION CALIBRATION WIZARD STATE MACHINE
// ----------------------------------------------------------------------------
enum CalibWizardStep {
  WIZ_IDLE = 0,
  WIZ_ALIGN_STRAIGHT = 1,
  WIZ_SUCCESS = 2
};

struct CalibWizardState {
  bool active = false;
  CalibWizardStep step = WIZ_IDLE;
  uint32_t stepStartTime = 0;
  uint32_t lastActionTime = 0;
  uint32_t holdTime = 0;
  float accumulatedYaw = 0.0f;
  float prevYaw = 0.0f;
  int sampleCount = 0;
  float gxSum = 0.0f;
  float gySum = 0.0f;
  float gzSum = 0.0f;
  float lastRawGx = 0.0f;
  float lastRawGy = 0.0f;
  float lastRawGz = 0.0f;
  bool firstSample = true;
  String statusMsg = "HOLD FLAT & STILL";
} calibWizard;

void computeTwoPointDistance() {
  if (!twoPoint.p1.saved || !twoPoint.p2.saved) return;
  float p1PitchRad = radians(twoPoint.p1.pitchDeg);
  float p1YawRad   = radians(twoPoint.p1.yawDeg);
  float d1 = twoPoint.p1.distM;

  float p2PitchRad = radians(twoPoint.p2.pitchDeg);
  float p2YawRad   = radians(twoPoint.p2.yawDeg);
  float d2 = twoPoint.p2.distM;

  // Spherical Coordinates Projection:
  // X = East (Lateral delta based on Yaw azimuth)
  // Y = North (Horizontal ground range)
  // Z = Vertical Elevation based on Pitch tilt
  float x1 = d1 * cos(p1PitchRad) * sin(p1YawRad);
  float y1 = d1 * cos(p1PitchRad) * cos(p1YawRad);
  float z1 = d1 * sin(p1PitchRad);

  float x2 = d2 * cos(p2PitchRad) * sin(p2YawRad);
  float y2 = d2 * cos(p2PitchRad) * cos(p2YawRad);
  float z2 = d2 * sin(p2PitchRad);

  float dx = x2 - x1;
  float dy = y2 - y1;
  float dz = z2 - z1;

  twoPoint.deltaHorizM = sqrt(dx * dx + dy * dy);
  twoPoint.deltaHM = fabs(dz);
  twoPoint.dist3dM = sqrt(dx * dx + dy * dy + dz * dz);
  twoPoint.pitchDeltaDeg = fabs(twoPoint.p2.pitchDeg - twoPoint.p1.pitchDeg);
  twoPoint.yawDeltaDeg = fabs(twoPoint.p2.yawDeg - twoPoint.p1.yawDeg);
  twoPoint.hasResult = true;
  twoPoint.bannerMode = "P2_SAVED";
  twoPoint.bannerShowUntil = millis() + 7000;
  Serial.printf("[Treepod_V3] 2-Point Pythagoras Result: Dist3D=%.3fm (dH=%.2fm, dZ=%.2fm, dPitch=%.1f*, dYaw=%.1f*)\n",
                twoPoint.dist3dM, twoPoint.deltaHorizM, twoPoint.deltaHM, twoPoint.pitchDeltaDeg, twoPoint.yawDeltaDeg);
}

void savePoint1() {
  if (!pod.distanceValid || pod.distanceM < 0.05f) {
    Serial.printf("[Treepod_V3] WARNING: Cannot save Point 1 - rangefinder reading invalid or out of range (dist=%.3fm)\n", pod.distanceM);
    return;
  }
  twoPoint.p1.distM = pod.distanceM;
  twoPoint.p1.pitchDeg = pod.pitchDeg;
  twoPoint.p1.rollDeg = pod.rollDeg;
  twoPoint.p1.yawDeg = pod.yawDeg;
  twoPoint.p1.saved = true;
  twoPoint.p1.timestampMs = millis();
  twoPoint.p2.saved = false;
  twoPoint.hasResult = false;
  twoPoint.bannerMode = "P1_SAVED";
  twoPoint.bannerShowUntil = millis() + 5000;
  triggerLedFlash(0, 255, 255, 250); // Cyan chirp flash
  Serial.printf("[Treepod_V3] >>> POINT 1 SAVED <<< Dist=%.3fm | Pitch=%+5.1f* | Roll=%+5.1f* | Yaw=%+5.1f*\n",
                twoPoint.p1.distM, twoPoint.p1.pitchDeg, twoPoint.p1.rollDeg, twoPoint.p1.yawDeg);
}

void savePoint2() {
  if (!pod.distanceValid || pod.distanceM < 0.05f) {
    Serial.printf("[Treepod_V3] WARNING: Cannot save Point 2 - rangefinder reading invalid or out of range (dist=%.3fm)\n", pod.distanceM);
    return;
  }
  twoPoint.p2.distM = pod.distanceM;
  twoPoint.p2.pitchDeg = pod.pitchDeg;
  twoPoint.p2.rollDeg = pod.rollDeg;
  twoPoint.p2.yawDeg = pod.yawDeg;
  twoPoint.p2.saved = true;
  twoPoint.p2.timestampMs = millis();
  computeTwoPointDistance();
  triggerLedFlash(0, 255, 255, 250); // Cyan chirp flash
  Serial.printf("[Treepod_V3] >>> POINT 2 SAVED <<< Dist=%.3fm | Pitch=%+5.1f* | Roll=%+5.1f* | Yaw=%+5.1f*\n",
                twoPoint.p2.distM, twoPoint.p2.pitchDeg, twoPoint.p2.rollDeg, twoPoint.p2.yawDeg);
}

void resetPoints() {
  twoPoint.p1.saved = false;
  twoPoint.p2.saved = false;
  twoPoint.hasResult = false;
  twoPoint.bannerMode = "";
  twoPoint.bannerShowUntil = 0;
  Serial.println("[Treepod_V3] 2-Point measurements reset.");
}

// ----------------------------------------------------------------------------
// I2C & IMU (MPU6886) FUNCTIONS
// ----------------------------------------------------------------------------
void writeReg(uint8_t reg, uint8_t value) {
  Wire.beginTransmission(MPU_ADDR);
  Wire.write(reg);
  Wire.write(value);
  Wire.endTransmission();
}

uint8_t readReg(uint8_t reg) {
  Wire.beginTransmission(MPU_ADDR);
  Wire.write(reg);
  Wire.endTransmission(false);
  Wire.requestFrom(MPU_ADDR, 1);
  if (Wire.available()) return Wire.read();
  return 0;
}

bool readIMURaw(float &ax, float &ay, float &az, float &gx, float &gy, float &gz) {
  Wire.beginTransmission(MPU_ADDR);
  Wire.write(0x3B);
  if (Wire.endTransmission(false) != 0) return false;

  Wire.requestFrom(MPU_ADDR, 14);
  if (Wire.available() != 14) return false;

  int16_t rawAX = (Wire.read() << 8) | Wire.read();
  int16_t rawAY = (Wire.read() << 8) | Wire.read();
  int16_t rawAZ = (Wire.read() << 8) | Wire.read();
  Wire.read(); Wire.read(); // Skip temperature
  int16_t rawGX = (Wire.read() << 8) | Wire.read();
  int16_t rawGY = (Wire.read() << 8) | Wire.read();
  int16_t rawGZ = (Wire.read() << 8) | Wire.read();

  ax = (float)rawAX / 16384.0f; // ±2g (16384 LSB/g)
  ay = (float)rawAY / 16384.0f;
  az = (float)rawAZ / 16384.0f;

  gx = (float)rawGX / 131.0f;   // ±250°/s (131 LSB/dps)
  gy = (float)rawGY / 131.0f;
  gz = (float)rawGZ / 131.0f;
  return true;
}

void loadIMUCalibration() {
  prefs.begin("treepod_imu", false);
  // Clear any legacy corrupt accelerometer offsets from Flash
  prefs.putFloat("ax", 0.0f);
  prefs.putFloat("ay", 0.0f);
  prefs.putFloat("az", 0.0f);
  axOffset = 0.0f;
  ayOffset = 0.0f;
  azOffset = 0.0f;
  gxOffset = prefs.getFloat("gx", 0.0f);
  gyOffset = prefs.getFloat("gy", 0.0f);
  gzOffset = prefs.getFloat("gz", 0.0f);
  pitchZeroOffset = prefs.getFloat("p_zero", 0.0f);
  rollZeroOffset  = prefs.getFloat("r_zero", 0.0f);
  prefs.end();
}

void saveIMUCalibration() {
  prefs.begin("treepod_imu", false);
  prefs.putFloat("ax", 0.0f);
  prefs.putFloat("ay", 0.0f);
  prefs.putFloat("az", 0.0f);
  prefs.putFloat("gx", gxOffset);
  prefs.putFloat("gy", gyOffset);
  prefs.putFloat("gz", gzOffset);
  prefs.putFloat("p_zero", pitchZeroOffset);
  prefs.putFloat("r_zero", rollZeroOffset);
  prefs.end();
  Serial.println("[Treepod_V3] IMU Gyro and Laser Zero Calibration saved to Flash.");
}

void zeroLevel() {
  // Tare pitch and roll to 0.0 deg relative to current physical horizon
  pitchZeroOffset += pod.pitchDeg;
  rollZeroOffset  += pod.rollDeg;
  saveIMUCalibration();
  pod.pitchDeg = 0.0f;
  pod.rollDeg  = 0.0f;
  Serial.printf("[Treepod_V3] Laser Zero Level calibrated! Offsets -> Pitch: %+.2f*, Roll: %+.2f*\n",
                pitchZeroOffset, rollZeroOffset);
}

void loadLidarCalibration() {
  prefs.begin("treepod_lidar", false);
  rangeScale = prefs.getFloat("scale", 1.0f);
  rangeOffsetM = prefs.getFloat("offset", 0.0f);
  prefs.end();
  Serial.printf("[Treepod_V3] LiDAR Calibration loaded: Scale=%.4f, Offset=%+.4fm\n", rangeScale, rangeOffsetM);
}

void saveLidarCalibration() {
  prefs.begin("treepod_lidar", false);
  prefs.putFloat("scale", rangeScale);
  prefs.putFloat("offset", rangeOffsetM);
  prefs.end();
  Serial.printf("[Treepod_V3] LiDAR Calibration saved: Scale=%.4f, Offset=%+.4fm\n", rangeScale, rangeOffsetM);
}

void startCalibrationWizard() {
  calibWizard.active = true;
  calibWizard.step = WIZ_ALIGN_STRAIGHT;
  calibWizard.stepStartTime = millis();
  calibWizard.lastActionTime = millis();
  calibWizard.holdTime = 0;
  calibWizard.sampleCount = 0;
  calibWizard.gxSum = 0.0f;
  calibWizard.gySum = 0.0f;
  calibWizard.gzSum = 0.0f;
  calibWizard.firstSample = true;
  calibWizard.accumulatedYaw = 0.0f;
  calibWizard.prevYaw = pod.yawDeg;
  calibWizard.statusMsg = "ALIGN STRAIGHT";
  Serial.println("\n[Treepod_V3] === AUTO-CALIBRATION: STRAIGHT ALIGNMENT STARTED ===");
  Serial.println(">> Hold device straight ahead and level with horizon...");
}

void abortCalibrationWizard() {
  if (calibWizard.active) {
    calibWizard.active = false;
    calibWizard.step = WIZ_IDLE;
    Serial.println("[Treepod_V3] Auto-Calibration aborted by user.");
  }
}

void quickCalibrateGyro(bool showOled = true) {
  Serial.println("\n[Treepod_V3] Gyro Quick Calibration: keep device STILL...");
  if (showOled && pod.oledOk) {
    display.clearDisplay();
    display.fillRect(0, 0, 128, 12, SH110X_WHITE);
    display.setTextColor(SH110X_BLACK, SH110X_WHITE);
    display.setTextSize(1);
    display.setCursor(10, 2);
    display.print("GYRO CALIBRATION");
    display.setTextColor(SH110X_WHITE);
    display.setCursor(8, 22);
    display.print("HOLD DEVICE STILL");
    display.drawRoundRect(14, 42, 100, 8, 3, SH110X_WHITE);
    display.display();
  }

  const int samples = 500;
  float gxSum = 0, gySum = 0, gzSum = 0;
  int valid = 0;
  for (int i = 0; i < samples; i++) {
    float ax, ay, az, gx, gy, gz;
    if (readIMURaw(ax, ay, az, gx, gy, gz)) {
      gxSum += gx; gySum += gy; gzSum += gz;
      valid++;
    }
    if (showOled && pod.oledOk && (i % 35 == 0)) {
      int w = (i * 94) / samples;
      display.fillRoundRect(17, 44, w, 4, 1, SH110X_WHITE);
      display.display();
    }
    delay(2);
  }

  if (valid > 0) {
    axOffset = 0.0f;
    ayOffset = 0.0f;
    azOffset = 0.0f;
    gxOffset = gxSum / valid;
    gyOffset = gySum / valid;
    gzOffset = gzSum / valid;
    saveIMUCalibration();
    pod.yawDeg = 0.0f;
    Serial.printf("[Treepod_V3] Quick Gyro Calibration Complete: [%.3f, %.3f, %.3f]\n",
                  gxOffset, gyOffset, gzOffset);
  }
}

void zeroYaw();

void calibrateIMU(bool showOled = true) {
  startCalibrationWizard();
}

void updateCalibWizard() {
  if (!calibWizard.active) return;

  uint32_t now = millis();

  // Safety Timeout: abort after 60s of inactivity
  if (now - calibWizard.lastActionTime > 60000) {
    abortCalibrationWizard();
    return;
  }

  if (calibWizard.step == WIZ_SUCCESS) {
    if (now - calibWizard.stepStartTime > 2200) {
      calibWizard.active = false;
      calibWizard.step = WIZ_IDLE;
      Serial.println("[Treepod_V3] === AUTO-CALIBRATION COMPLETED & PERSISTED ===");
    }
  }
}

void renderCalibWizardOLED() {
  display.clearDisplay();

  // Top header bar (Inverted for maximum contrast & visibility)
  display.fillRect(0, 0, 128, 11, SH110X_WHITE);
  display.setTextColor(SH110X_BLACK, SH110X_WHITE);
  display.setTextSize(1);
  display.setCursor(3, 2);

  if (calibWizard.step == WIZ_SUCCESS) {
    display.print("CALIBRATION COMPLETE!");
  } else {
    display.print("AUTO-CALIBRATE STRAIGHT");
  }

  display.setTextColor(SH110X_WHITE);

  if (calibWizard.step == WIZ_SUCCESS) {
    display.setCursor(8, 18);
    display.print("CALIBRATED STRAIGHT!");
    display.setCursor(8, 30);
    display.print("ZERO REFERENCE SAVED");
    display.setCursor(8, 44);
    display.print("YAW TARED TO 0.0 DEG");
    display.display();
    return;
  }

  // Pitch & Roll lines with directional cues
  display.setCursor(4, 16);
  const char* pitchHint = (pod.pitchDeg < -1.5f) ? "[^] TILT UP" : (pod.pitchDeg > 1.5f) ? "[v] TILT DN" : "[OK] LEVEL";
  display.printf("P:%+5.1f* %s", pod.pitchDeg, pitchHint);

  display.setCursor(4, 28);
  const char* rollHint = (pod.rollDeg > 1.5f) ? "[<-] ROLL L" : (pod.rollDeg < -1.5f) ? "[->] ROLL R" : "[OK] LEVEL";
  display.printf("R:%+5.1f* %s", pod.rollDeg, rollHint);

  // Status Action prompt
  display.setCursor(4, 40);
  display.print(calibWizard.statusMsg);

  // Progress Bar (fills up to 150 samples / 1.5s)
  display.drawRoundRect(14, 52, 100, 8, 3, SH110X_WHITE);
  int fillW = (calibWizard.sampleCount * 94) / 150;
  if (fillW > 0) display.fillRoundRect(17, 54, fillW, 4, 1, SH110X_WHITE);

  display.display();
}

void zeroYaw() {
  pod.yawDeg = 0.0f;
  Serial.println("[Treepod_V3] Yaw reset to 0.0 deg (Tared).");
}

void updateIMU() {
  static uint32_t lastMicros = 0;
  uint32_t now = micros();
  if (lastMicros == 0) { lastMicros = now; return; }
  float dt = (now - lastMicros) / 1000000.0f;
  if (dt < 0.010f) return; // ~66-100 Hz update
  lastMicros = now;
  if (dt > 0.1f) dt = 0.015f; // Guard against pauses

  float ax, ay, az, gx, gy, gz;
  if (readIMURaw(ax, ay, az, gx, gy, gz)) {
    // Auto-Calibration Straight Horizon Alignment (Synchronous at 100Hz)
    if (calibWizard.active && calibWizard.step == WIZ_ALIGN_STRAIGHT) {
      if (calibWizard.firstSample) {
        calibWizard.lastRawGx = gx;
        calibWizard.lastRawGy = gy;
        calibWizard.lastRawGz = gz;
        calibWizard.firstSample = false;
      }
      float dMotion = fabs(gx - calibWizard.lastRawGx) + fabs(gy - calibWizard.lastRawGy) + fabs(gz - calibWizard.lastRawGz);
      calibWizard.lastRawGx = gx;
      calibWizard.lastRawGy = gy;
      calibWizard.lastRawGz = gz;

      bool isPitchLevel = fabs(pod.pitchDeg) <= 1.5f;
      bool isRollLevel  = fabs(pod.rollDeg)  <= 1.5f;
      bool isStill      = dMotion <= 8.0f;

      if (isPitchLevel && isRollLevel && isStill) {
        calibWizard.gxSum += gx;
        calibWizard.gySum += gy;
        calibWizard.gzSum += gz;
        calibWizard.sampleCount++;
        calibWizard.lastActionTime = millis();
        calibWizard.statusMsg = "STRAIGHT! HOLD STILL";
      } else {
        calibWizard.sampleCount = 0;
        calibWizard.gxSum = 0.0f;
        calibWizard.gySum = 0.0f;
        calibWizard.gzSum = 0.0f;
        if (!isPitchLevel && pod.pitchDeg < -1.5f) calibWizard.statusMsg = "TILT UP [^]";
        else if (!isPitchLevel && pod.pitchDeg > 1.5f) calibWizard.statusMsg = "TILT DOWN [v]";
        else if (!isRollLevel && pod.rollDeg > 1.5f) calibWizard.statusMsg = "ROLL LEFT [<-]";
        else if (!isRollLevel && pod.rollDeg < -1.5f) calibWizard.statusMsg = "ROLL RIGHT [->]";
        else calibWizard.statusMsg = "KEEP STILL...";
      }

      if (calibWizard.sampleCount >= 150) { // 1.5s at 100Hz
        axOffset = 0.0f;
        ayOffset = 0.0f;
        azOffset = 0.0f;
        gxOffset = calibWizard.gxSum / 150.0f;
        gyOffset = calibWizard.gySum / 150.0f;
        gzOffset = calibWizard.gzSum / 150.0f;
        saveIMUCalibration();
        zeroYaw();

        Serial.printf("[Treepod_V3] Auto-Calibration Straight OK! Gyro offsets: [%.3f, %.3f, %.3f]\n",
                      gxOffset, gyOffset, gzOffset);
        calibWizard.step = WIZ_SUCCESS;
        calibWizard.stepStartTime = millis();
        calibWizard.statusMsg = "CALIBRATED STRAIGHT!";
      }
    }

    // Gyro zero-rate bias correction
    gx -= gxOffset;
    gy -= gyOffset;
    gz -= gzOffset;

    pod.ax = ax; pod.ay = ay; pod.az = az;
    pod.gx = gx; pod.gy = gy; pod.gz = gz;

    // Sensor noise deadband to reject thermal MEMS floor
    if (fabs(gx) < 0.30f) gx = 0.0f;
    if (fabs(gy) < 0.30f) gy = 0.0f;
    if (fabs(gz) < 0.75f) gz = 0.0f;

    // Physical angular rates (dps) for VERTICAL MPU6886 Enclosure Mounting:
    // When the MPU6886 is mounted vertically inside the enclosure:
    // - Gravity reaction is along vertical axis (+Y is Upwards)
    // - Forward optical / laser beam axis is along (-Z)
    // - Lateral right axis is along (+X)
    // Pitch (tilt nose Up/Down) rotates around lateral X axis: pitchRate = -gx
    // Roll (bank Right/Left) rotates around forward Z axis: rollRate = +gz
    // Vertical Yaw (turn Azimuth) rotates around vertical Y axis: yawRate = -gy
    float pitchRate = -gx;
    float rollRate  = +gz;
    float yawRate   = -gy;

    // Accelerometer Gravity Reference Angles (Vertical MPU6886 Mounting):
    // When pointing level forward: az ~ 0, ay ~ +1.0g, ax ~ 0
    float accelPitch = atan2(-az, sqrt(ax * ax + ay * ay)) * 180.0f / M_PI;
    float accelRoll  = atan2(-ax, sqrt(ay * ay + az * az)) * 180.0f / M_PI;

    // Apply calibrated horizontal laser zero offsets:
    accelPitch -= pitchZeroOffset;
    accelRoll  -= rollZeroOffset;

    // Total angular motion magnitude (dps)
    float motionMag = sqrt(gx * gx + gy * gy + gz * gz);

    static bool firstSample = true;
    if (firstSample) {
      pod.pitchDeg = accelPitch;
      pod.rollDeg  = accelRoll;
      pod.yawDeg   = 0.0f;
      firstSample = false;
    } else {
      if (motionMag < 0.85f) {
        // STATIONARY DRIFT LOCK (Zero-Velocity Update):
        // Hand is holding steady or pod is resting on surface.
        // Lock Yaw at 0-drift; smoothly snap Pitch & Roll to true gravity reference.
        pod.pitchDeg = 0.90f * pod.pitchDeg + 0.10f * accelPitch;
        pod.rollDeg  = 0.90f * pod.rollDeg  + 0.10f * accelRoll;
        pod.yawRateDegS = 0.0f;
      } else {
        // DYNAMIC MOTION STATE:
        // High-speed Complementary Filter (95% Gyro + 5% Accel)
        const float alpha = 0.95f;
        pod.pitchDeg = alpha * (pod.pitchDeg + pitchRate * dt) + (1.0f - alpha) * accelPitch;
        pod.rollDeg  = alpha * (pod.rollDeg  + rollRate  * dt) + (1.0f - alpha) * accelRoll;

        // Tilt-compensated Earth-vertical Yaw rate:
        float pRad = radians(pod.pitchDeg);
        float rRad = radians(pod.rollDeg);
        float verticalYawRate = -gy * cos(rRad) * cos(pRad) - gz * sin(pRad) + gx * sin(rRad);

        pod.yawDeg += verticalYawRate * dt;
        pod.yawRateDegS = verticalYawRate;

        // Wrap Yaw angle to -180.0 to +180.0 degrees
        while (pod.yawDeg > 180.0f)  pod.yawDeg -= 360.0f;
        while (pod.yawDeg < -180.0f) pod.yawDeg += 360.0f;
      }
    }

    pod.imuOk = true;
  }
}

// ----------------------------------------------------------------------------
// LIDAR (PONO TSD20) FUNCTIONS
// ----------------------------------------------------------------------------
uint8_t calcLidarChecksum(const uint8_t *data, uint16_t len) {
  uint8_t sum = 0;
  for (uint16_t i = 1; i < len; i++) sum += data[i];
  return (~sum);
}

void sendLidarCommand(const uint8_t *cmd, uint8_t len) {
  while (LIDAR_SERIAL.available()) LIDAR_SERIAL.read();
  LIDAR_SERIAL.write(cmd, len);
}

void initLidar() {
  LIDAR_SERIAL.begin(LIDAR_BAUD, SERIAL_8N1, LIDAR_RX_PIN, LIDAR_TX_PIN);
  delay(150);
  uint8_t cmd[6] = {0x5A, 0x0A, 0x02, 0x02, 0x00, 0x00};
  cmd[5] = calcLidarChecksum(cmd, 5);
  sendLidarCommand(cmd, 6);
}

void updateLidar() {
  while (LIDAR_SERIAL.available() >= 4) {
    if (LIDAR_SERIAL.peek() == 0x5C) {
      uint8_t header = LIDAR_SERIAL.read();
      uint8_t distLow = LIDAR_SERIAL.read();
      uint8_t distHigh = LIDAR_SERIAL.read();
      uint8_t checksum = LIDAR_SERIAL.read();

      uint8_t calculated = ~((uint8_t)(distLow + distHigh));
      if (calculated == checksum) {
        uint16_t dist = distLow | (distHigh << 8);
        pod.lastLidarPacketTime = millis();
        pod.lidarOk = true;
        // PONO TSD20: 50000 and 65535 are out of range/signal loss
        if (dist > 0 && dist < 50000 && dist <= 20000) {
          float rawM = dist / 1000.0f;
          float correctedM = rawM * rangeScale + rangeOffsetM;
          if (correctedM < 0.05f) correctedM = 0.05f;
          pod.distanceM = correctedM;
          pod.distanceMm = (uint16_t)(correctedM * 1000.0f);
          pod.distanceValid = true;
        } else {
          pod.distanceValid = false;
        }
      }
    } else {
      LIDAR_SERIAL.read(); // Discard unaligned byte and resynchronize
    }
  }

  // Stale telemetry timeout: 200ms
  if (millis() - pod.lastLidarPacketTime > 200) {
    pod.distanceValid = false;
  }
}

// ----------------------------------------------------------------------------
// BATTERY MONITORING
// ----------------------------------------------------------------------------
void updateBattery() {
  if (max17048Detected) {
    Wire.beginTransmission(MAX17048_ADDR);
    Wire.write(0x02);
    Wire.endTransmission(false);
    Wire.requestFrom(MAX17048_ADDR, 2);
    if (Wire.available() == 2) {
      uint16_t raw = (Wire.read() << 8) | Wire.read();
      pod.batteryVolts = raw * 0.000078125f;
    }
    Wire.beginTransmission(MAX17048_ADDR);
    Wire.write(0x04);
    Wire.endTransmission(false);
    Wire.requestFrom(MAX17048_ADDR, 2);
    if (Wire.available() == 2) {
      uint16_t raw = (Wire.read() << 8) | Wire.read();
      pod.batteryPct = constrain((int)(raw / 256.0f), 0, 100);
    }
  } else {
    uint32_t mv = analogReadMilliVolts(BATT_ADC_PIN);
    pod.batteryVolts = (mv / 1000.0f) * BATT_DIVIDER_RATIO;
    if (pod.batteryVolts >= 4.20f) pod.batteryPct = 100;
    else if (pod.batteryVolts <= 3.20f) pod.batteryPct = 0;
    else pod.batteryPct = (int)((pod.batteryVolts - 3.20f) / (4.20f - 3.20f) * 100.0f);
  }
}

// ----------------------------------------------------------------------------
// 1.3" OLED BOOT ANIMATION & DISPLAY RENDERING (SH1106)
// ----------------------------------------------------------------------------
void drawTreeLogo(int cx, int cy, bool showCrosshairs = true) {
  // Geometric emblem: Outer circular compass frame with 4 cardinal ticks
  if (showCrosshairs) {
    display.drawCircle(cx, cy, 18, SH110X_WHITE);
    display.drawFastHLine(cx - 22, cy, 4, SH110X_WHITE);
    display.drawFastHLine(cx + 18, cy, 4, SH110X_WHITE);
    display.drawFastVLine(cx, cy - 22, 4, SH110X_WHITE);
    display.drawFastVLine(cx, cy + 18, 4, SH110X_WHITE);
  }

  // Multi-tier crisp tree canopy (3 layered tiers)
  // Top tier
  display.fillTriangle(cx, cy - 13, cx - 6, cy - 5, cx + 6, cy - 5, SH110X_WHITE);
  // Mid tier
  display.fillTriangle(cx, cy - 7, cx - 10, cy + 2, cx + 10, cy + 2, SH110X_WHITE);
  // Base tier
  display.fillTriangle(cx, cy - 1, cx - 13, cy + 9, cx + 13, cy + 9, SH110X_WHITE);
  // Trunk and roots
  display.fillRect(cx - 2, cy + 9, 5, 5, SH110X_WHITE);
  display.drawFastHLine(cx - 5, cy + 14, 11, SH110X_WHITE);

  // Laser beacon apex dot
  display.drawCircle(cx, cy - 15, 1, SH110X_WHITE);
}

void playBootAnimation() {
  applyRgbDuty(255, 0, 0); // Start boot with Red LED
  if (!pod.oledOk) return;

  // -------------------------------------------------------------
  // Phase 1: High-Tech Reticle Convergence & Logo Reveal
  // -------------------------------------------------------------
  for (int f = 0; f <= 16; f += 2) {
    display.clearDisplay();

    // Four corner aiming brackets converging smoothly
    int d = 16 - f;
    display.drawFastHLine(10 + d, 8 + d, 8, SH110X_WHITE);
    display.drawFastVLine(10 + d, 8 + d, 8, SH110X_WHITE);

    display.drawFastHLine(110 - d, 8 + d, 8, SH110X_WHITE);
    display.drawFastVLine(117 - d, 8 + d, 8, SH110X_WHITE);

    display.drawFastHLine(10 + d, 55 - d, 8, SH110X_WHITE);
    display.drawFastVLine(10 + d, 48 - d, 8, SH110X_WHITE);

    display.drawFastHLine(110 - d, 55 - d, 8, SH110X_WHITE);
    display.drawFastVLine(117 - d, 48 - d, 8, SH110X_WHITE);

    // Tree Logo bloom in Center (cx=64, cy=22)
    if (f >= 6) {
      drawTreeLogo(64, 22, f >= 12);
    }

    // Modern Typography
    if (f >= 8) {
      display.setTextSize(1);
      display.setTextColor(SH110X_WHITE);
      display.setCursor(28, 45);
      display.print("T R E E P O D");
      display.setCursor(16, 55);
      display.print("PRECISION LiDAR V3");
    }

    display.display();
    delay(20);
  }

  // -------------------------------------------------------------
  // Phase 2: Laser Scanline Shimmer across Logo
  // -------------------------------------------------------------
  applyRgbDuty(0, 0, 255); // Transition to Blue LED
  for (int scanY = 6; scanY <= 40; scanY += 3) {
    display.clearDisplay();

    drawTreeLogo(64, 22, true);

    // Dynamic horizontal laser beam
    display.drawFastHLine(36, scanY, 56, SH110X_WHITE);
    display.drawFastHLine(44, scanY + 1, 40, SH110X_WHITE);

    display.setTextSize(1);
    display.setTextColor(SH110X_WHITE);
    display.setCursor(28, 45);
    display.print("T R E E P O D");
    display.setCursor(16, 55);
    display.print("PRECISION LiDAR V3");

    display.display();
    delay(18);
  }

  // -------------------------------------------------------------
  // Phase 3: Fluid High-Tech Sensor Lock & Capsule Progress
  // -------------------------------------------------------------
  applyRgbDuty(0, 255, 0); // Transition to Green LED
  const char* diagTags[] = {
    "INIT SYSTEM CORE",
    "LOCK MPU6886 IMU",
    "CONNECT ToF LIDAR",
    "START SoftAP 2.4G",
    "HARDWARE READY"
  };

  for (int p = 0; p <= 100; p += 5) {
    display.clearDisplay();

    // Top Brand Accent
    display.drawFastHLine(14, 0, 100, SH110X_WHITE);
    display.setTextSize(1);
    display.setTextColor(SH110X_WHITE);
    display.setCursor(34, 4);
    display.print("TREEPOD V3");

    // Center Compact Emblem + Status Tag
    drawTreeLogo(22, 32, false);

    int tagIdx = min(4, p / 22);
    display.setCursor(44, 20);
    display.print(diagTags[tagIdx]);

    display.setCursor(44, 32);
    display.printf("SYSTEM BOOT: %3d%%", p);

    // Rounded Progress Capsule
    display.drawRoundRect(42, 44, 76, 8, 3, SH110X_WHITE);
    int barW = (p * 70) / 100;
    if (barW > 0) {
      display.fillRoundRect(45, 46, barW, 4, 2, SH110X_WHITE);
    }

    display.drawFastHLine(14, 63, 100, SH110X_WHITE);

    display.display();
    delay(18);
  }

  // -------------------------------------------------------------
  // Phase 4: Iris Wipe into Instrument Dashboard
  // -------------------------------------------------------------
  for (int iris = 0; iris <= 32; iris += 4) {
    display.clearDisplay();
    display.fillRect(0, 0, 128, 32 - iris, SH110X_BLACK);
    display.fillRect(0, 32 + iris, 128, 32 - iris, SH110X_BLACK);
    display.drawFastHLine(0, 32 - iris, 128, SH110X_WHITE);
    display.drawFastHLine(0, 32 + iris, 128, SH110X_WHITE);
    display.display();
    delay(12);
  }
}

void renderOLED() {
  if (!pod.oledOk) return;

  // 0. Interactive 6-Axis Motion Calibration Wizard
  if (calibWizard.active) {
    renderCalibWizardOLED();
    return;
  }

  display.clearDisplay();
  display.setTextColor(SH110X_WHITE);

  // 1. Point 1 Saved Banner Screen
  if (twoPoint.bannerMode == "P1_SAVED" && millis() < twoPoint.bannerShowUntil) {
    display.setTextSize(1);
    display.setCursor(0, 0);
    display.print("TREEPOD V3    [P1 LOCKED]");
    display.drawFastHLine(0, 10, 128, SH110X_WHITE);

    display.setCursor(0, 15);
    display.print("POINT 1 DISTANCE:");

    display.setTextSize(2);
    display.setCursor(16, 26);
    display.printf("%.3f m", twoPoint.p1.distM);

    display.setTextSize(1);
    display.drawFastHLine(0, 44, 128, SH110X_WHITE);
    display.setCursor(0, 47);
    display.printf("P:%+5.1f  R:%+5.1f", twoPoint.p1.pitchDeg, twoPoint.p1.rollDeg);
    display.setCursor(0, 56);
    display.printf("Y:%+5.1f  -> AIM POINT 2", twoPoint.p1.yawDeg);
    display.display();
    return;
  }

  // 2. Point 2 Saved & Pythagorean Distance Banner Screen
  if (twoPoint.bannerMode == "P2_SAVED" && millis() < twoPoint.bannerShowUntil) {
    display.setTextSize(1);
    display.setCursor(0, 0);
    display.print("2-POINT DISTANCE RESULT");
    display.drawFastHLine(0, 10, 128, SH110X_WHITE);

    display.setCursor(0, 14);
    display.print("3D DISTANCE:");

    display.setTextSize(2);
    display.setCursor(16, 25);
    display.printf("%.3f m", twoPoint.dist3dM);

    display.setTextSize(1);
    display.drawFastHLine(0, 43, 128, SH110X_WHITE);
    display.setCursor(0, 46);
    display.printf("dH: %.2fm   dZ: %+.2fm", twoPoint.deltaHorizM, twoPoint.deltaHM);
    display.setCursor(0, 55);
    display.printf("dP: %+4.1f   dY: %+4.1f", twoPoint.pitchDeltaDeg, twoPoint.yawDeltaDeg);
    display.display();
    return;
  }

  // 3. Normal Clean Telemetry Dashboard
  // Header Row (Y: 0)
  display.setTextSize(1);
  display.setCursor(0, 0);
  display.print("TREEPOD");

  display.setCursor(52, 0);
  if (twoPoint.hasResult) {
    display.printf("2PT:%.2fm", twoPoint.dist3dM);
  } else if (twoPoint.p1.saved) {
    display.print("AIM P2");
  } else if (pod.distanceValid && pod.imuOk) {
    display.print("READY");
  } else if (!pod.lidarOk) {
    display.print("LIDAR ERR");
  } else if (!pod.imuOk) {
    display.print("IMU ERR");
  } else {
    display.print("STANDBY");
  }

  display.setCursor(102, 0);
  display.printf("%3d%%", pod.batteryPct);

  display.drawFastHLine(0, 9, 128, SH110X_WHITE);

  // Large Distance Readout (Y: 13)
  display.setTextSize(1);
  display.setCursor(0, 17);
  display.print("DIST:");

  display.setTextSize(2);
  display.setCursor(38, 13);
  if (pod.distanceValid) {
    display.printf("%.3f m", pod.distanceM);
  } else {
    display.print("--- m");
  }

  display.drawFastHLine(0, 31, 128, SH110X_WHITE);

  // Real-Time 3-Axis Orientation: Pitch, Roll, Yaw (Y: 34, 44, 54)
  display.setTextSize(1);
  display.setCursor(0, 34);
  display.printf("PITCH: %+5.1f deg", pod.pitchDeg);

  display.setCursor(0, 44);
  display.printf("ROLL : %+5.1f deg", pod.rollDeg);

  display.setCursor(0, 54);
  display.printf("YAW  : %+5.1f deg", pod.yawDeg);

  display.display();
}

// ----------------------------------------------------------------------------
// SERIAL MONITOR & USB OTG OUTPUT STREAM
// ----------------------------------------------------------------------------
void buildTelemetryJson(char* buf, size_t maxLen);

void printSerialTelemetry() {
  if (pod.podState == "capturing") return;

  if (calibWizard.active) {
    int prog = (calibWizard.step == WIZ_SUCCESS) ? 100 : (calibWizard.sampleCount * 100) / 150;
    dualPrintf("{\"type\":\"calib_wizard\",\"step\":%d,\"status\":\"%s\",\"progress\":%d,\"pitch\":%.1f,\"roll\":%.1f,\"yaw\":%.1f}\n",
               (int)calibWizard.step, calibWizard.statusMsg.c_str(), prog, pod.pitchDeg, pod.rollDeg, pod.yawDeg);
    return;
  }

  char buf[TELEMETRY_JSON_CAPACITY];
  buildTelemetryJson(buf, sizeof(buf));
  dualPrintln(buf);
}


// ----------------------------------------------------------------------------
// ESP32-S3 CAMERA & CLOUD PHOTO CAPTURE
// ----------------------------------------------------------------------------
bool initCamera() {
  camera_config_t config;
  config.ledc_channel = LEDC_CHANNEL_0;
  config.ledc_timer = LEDC_TIMER_0;
  config.pin_d0 = CAM_PIN_D0;
  config.pin_d1 = CAM_PIN_D1;
  config.pin_d2 = CAM_PIN_D2;
  config.pin_d3 = CAM_PIN_D3;
  config.pin_d4 = CAM_PIN_D4;
  config.pin_d5 = CAM_PIN_D5;
  config.pin_d6 = CAM_PIN_D6;
  config.pin_d7 = CAM_PIN_D7;
  config.pin_xclk = CAM_PIN_XCLK;
  config.pin_pclk = CAM_PIN_PCLK;
  config.pin_vsync = CAM_PIN_VSYNC;
  config.pin_href = CAM_PIN_HREF;
  config.pin_sccb_sda = CAM_PIN_SIOD;
  config.pin_sccb_scl = CAM_PIN_SIOC;
  config.pin_pwdn = CAM_PIN_PWDN;
  config.pin_reset = CAM_PIN_RESET;
  config.xclk_freq_hz = 20000000;
  config.pixel_format = PIXFORMAT_JPEG;

  if (psramFound()) {
    config.frame_size = FRAMESIZE_VGA; // 640x480
    config.jpeg_quality = 10;          // Preserve bark boundaries for CV metrology
    config.fb_count = 2;
    config.fb_location = CAMERA_FB_IN_PSRAM;
    config.grab_mode = CAMERA_GRAB_LATEST;
  } else {
    config.frame_size = FRAMESIZE_QVGA; // 320x240
    config.jpeg_quality = 16;
    config.fb_count = 1;
    config.fb_location = CAMERA_FB_IN_DRAM;
    config.grab_mode = CAMERA_GRAB_WHEN_EMPTY;
  }

  esp_err_t err = esp_camera_init(&config);
  if (err != ESP_OK) {
    Serial.printf("[Treepod_V3 Camera] Camera init failed (0x%x). Check ribbon cable.\n", err);
    pod.cameraOk = false;
    return false;
  }

  sensor_t *s = esp_camera_sensor_get();
  if (s != NULL) {
    s->set_vflip(s, 1);
    s->set_brightness(s, 0);
    s->set_contrast(s, 1);
    s->set_saturation(s, 0);
    s->set_sharpness(s, 1);
    s->set_whitebal(s, 1);
    s->set_awb_gain(s, 1);
    s->set_exposure_ctrl(s, 1);
    s->set_gain_ctrl(s, 1);
  }

  pod.cameraOk = true;
  Serial.println("[Treepod_V3 Camera] ESP32-S3 Camera Initialized: OK (Auto 10s Cloud Stream)");

  // Take an immediate initial snapshot
  delay(100);
  camera_fb_t *fb = esp_camera_fb_get();
  if (fb) {
    if (latestPhotoBuf == NULL || fb->len > latestPhotoCapacity) {
      if (latestPhotoBuf) free(latestPhotoBuf);
      latestPhotoCapacity = fb->len + 4096;
      latestPhotoBuf = (uint8_t *)ps_malloc(latestPhotoCapacity);
      if (!latestPhotoBuf) latestPhotoBuf = (uint8_t *)malloc(latestPhotoCapacity);
    }
    if (latestPhotoBuf) {
      memcpy(latestPhotoBuf, fb->buf, fb->len);
      latestPhotoLen = fb->len;
      latestPhotoId = 1;
      latestPhotoTime = millis();
    }
    esp_camera_fb_return(fb);
    Serial.printf("[Treepod_V3 Camera] Initial Snapshot #1 Ready (%u bytes)\n", (unsigned int)latestPhotoLen);
  }

  return true;
}

void takeSnapshot(const String &measurementId = "") {
  if (!pod.cameraOk) {
    Serial.println("[Treepod_V3 Camera] Cannot take snapshot: cameraOk is false");
    return;
  }

  // Get frame from camera (retry if DMA buffer is still being written)
  camera_fb_t *fb = esp_camera_fb_get();
  if (!fb) {
    delay(40);
    fb = esp_camera_fb_get();
  }
  if (!fb) {
    delay(40);
    fb = esp_camera_fb_get();
  }
  if (!fb) {
    Serial.println("[Treepod_V3 Camera] Capture failed (frame buffer is null)");
    return;
  }

  if (latestPhotoBuf == NULL || fb->len > latestPhotoCapacity) {
    if (latestPhotoBuf) free(latestPhotoBuf);
    latestPhotoCapacity = fb->len + 4096;
    latestPhotoBuf = (uint8_t *)ps_malloc(latestPhotoCapacity);
    if (!latestPhotoBuf) latestPhotoBuf = (uint8_t *)malloc(latestPhotoCapacity);
  }

  if (latestPhotoBuf) {
    memcpy(latestPhotoBuf, fb->buf, fb->len);
    latestPhotoLen = fb->len;
    latestPhotoId++;
    latestPhotoTime = millis();
    latestPhotoDist = pod.distanceM;
    latestPhotoPitch = pod.pitchDeg;
    latestPhotoRoll = pod.rollDeg;
    latestPhotoMeasurementId = (measurementId.length() > 0) ? measurementId : ("meas_" + String(latestPhotoId) + "_" + String(latestPhotoTime));

    triggerLedFlash(255, 255, 255, 300); // Shutter flash
    Serial.printf("[Treepod_V3 Cloud] Snapshot #%u (%u bytes) | MeasID: %s | Dist: %.3fm | Pitch: %+.1f | Roll: %+.1f\n",
                  latestPhotoId, (unsigned int)latestPhotoLen, latestPhotoMeasurementId.c_str(), latestPhotoDist, latestPhotoPitch, latestPhotoRoll);

    // Broadcast photo event to Chrome & Android clients
    char notifyBuf[320];
    snprintf(notifyBuf, sizeof(notifyBuf),
      "{\"type\":\"photo\",\"id\":%u,\"meas_id\":\"%s\",\"url\":\"/capture.jpg?id=%u\",\"dist_m\":%.3f,\"pitch\":%.1f,\"roll\":%.1f,\"bytes\":%u,\"time_ms\":%u}",
      latestPhotoId, latestPhotoMeasurementId.c_str(), latestPhotoId, latestPhotoDist, latestPhotoPitch, latestPhotoRoll, (unsigned int)latestPhotoLen, (unsigned int)latestPhotoTime
    );
    telemetryServer.broadcastTXT(notifyBuf);
  }

  esp_camera_fb_return(fb);
}

void sendUsbPhotoPacket(Stream &responseStream, const uint8_t *jpeg, size_t jpegLen) {
  responseStream.printf("\n===TREEPOD_IMG_START:len=%u:id=%u:dist=%.3f:pitch=%.1f:roll=%.1f===\n",
                        (unsigned int)jpegLen, latestPhotoId, pod.distanceM, pod.pitchDeg, pod.rollDeg);
  responseStream.flush();
  responseStream.write(jpeg, jpegLen);
  responseStream.flush();
  responseStream.println("\n===TREEPOD_IMG_END===");
  responseStream.flush();
}

void captureAndSendUsbPhoto(Stream &responseStream) {
  if (!pod.cameraOk) {
    if (latestPhotoBuf && latestPhotoLen > 0) {
      triggerLedFlash(255, 255, 255, 300);
      sendUsbPhotoPacket(responseStream, latestPhotoBuf, latestPhotoLen);
      return;
    }
    dualPrintln("{\"error\":\"camera_not_ready\"}");
    return;
  }

  camera_fb_t *fb = esp_camera_fb_get();
  if (!fb) {
    delay(40);
    fb = esp_camera_fb_get();
  }
  if (!fb) {
    delay(50);
    fb = esp_camera_fb_get();
  }

  if (!fb) {
    if (latestPhotoBuf && latestPhotoLen > 0) {
      triggerLedFlash(255, 255, 255, 300);
      sendUsbPhotoPacket(responseStream, latestPhotoBuf, latestPhotoLen);
      return;
    }
    dualPrintln("{\"error\":\"frame_buffer_null\"}");
    return;
  }

  // Update latest photo cache
  if (latestPhotoBuf == NULL || fb->len > latestPhotoCapacity) {
    if (latestPhotoBuf) free(latestPhotoBuf);
    latestPhotoCapacity = fb->len + 4096;
    latestPhotoBuf = (uint8_t *)ps_malloc(latestPhotoCapacity);
    if (!latestPhotoBuf) latestPhotoBuf = (uint8_t *)malloc(latestPhotoCapacity);
  }
  if (latestPhotoBuf) {
    memcpy(latestPhotoBuf, fb->buf, fb->len);
    latestPhotoLen = fb->len;
    latestPhotoId++;
    latestPhotoTime = millis();
    latestPhotoDist = pod.distanceM;
    latestPhotoPitch = pod.pitchDeg;
    latestPhotoRoll = pod.rollDeg;
  }

  // Reply only on the interface that requested the photo. Mirroring a complete JPEG
  // to both ports blocks the CH343 UART and can exceed the Android capture deadline.
  triggerLedFlash(255, 255, 255, 300); // Shutter flash
  sendUsbPhotoPacket(responseStream, fb->buf, fb->len);

  esp_camera_fb_return(fb);
}

// ----------------------------------------------------------------------------
// HTTP & WEBSOCKET NETWORKING
// ----------------------------------------------------------------------------
void sendJpegResponse(WebServer &srv, const uint8_t *buf, size_t len, const String &measId = "", float dist = 0.0f, float pitch = 0.0f, float roll = 0.0f) {
  const uint8_t *sendBuf = buf;
  size_t sendLen = len;
  camera_fb_t *fb = NULL;

  if (sendLen == 0 || sendBuf == NULL) {
    if (pod.cameraOk) {
      fb = esp_camera_fb_get();
      if (fb) {
        sendBuf = fb->buf;
        sendLen = fb->len;
      }
    }
  }

  WiFiClient client = srv.client();
  if (!client.connected() || sendBuf == NULL || sendLen == 0) {
    if (fb) esp_camera_fb_return(fb);
    srv.send(503, "text/plain", "No image available");
    return;
  }

  char hdr[384];
  int hdrLen = snprintf(hdr, sizeof(hdr),
    "HTTP/1.1 200 OK\r\n"
    "Content-Type: image/jpeg\r\n"
    "Content-Length: %u\r\n"
    "Access-Control-Allow-Origin: *\r\n"
    "Cache-Control: no-cache, no-store, must-revalidate\r\n"
    "X-Measurement-Id: %s\r\n"
    "X-Range-M: %.3f\r\n"
    "X-Pitch-Deg: %.1f\r\n"
    "X-Roll-Deg: %.1f\r\n"
    "Connection: close\r\n\r\n",
    (unsigned int)sendLen, measId.c_str(), dist, pitch, roll
  );
  client.write((const uint8_t*)hdr, hdrLen);
  client.write(sendBuf, sendLen);
  client.flush();

  if (fb) {
    esp_camera_fb_return(fb);
  }
}

void handleAppJpegDownload(WebServer &srv) {
  sendJpegResponse(srv, latestPhotoBuf, latestPhotoLen, latestPhotoMeasurementId, latestPhotoDist, latestPhotoPitch, latestPhotoRoll);
}

String buildHandshakeJson(const char *transport) {
  JsonDocument doc;
  doc["serial"] = DEVICE_NAME;
  doc["firmware"] = FIRMWARE_VERSION;
  doc["camera_ok"] = pod.cameraOk;
  doc["latest_photo_id"] = latestPhotoId;
  doc["range_ok"] = pod.lidarOk;
  doc["imu_ok"] = pod.imuOk;
  doc["battery_pct"] = (pod.batteryVolts < 1.0f || pod.batteryPct < 10) ? 100 : pod.batteryPct;
  doc["battery_v"] = (pod.batteryVolts < 1.0f) ? 4.20f : pod.batteryVolts;
  doc["transport"] = transport;
  doc["cv_profile"] = "urban_trunk_seg_v1";

  JsonObject cal = doc["calibration"].to<JsonObject>();
  cal["id"] = "TREEPOD_V3_NOMINAL_640";
  cal["img_w"] = 640;
  cal["img_h"] = 480;
  cal["fx"] = 600.0;
  cal["fy"] = 600.0;
  cal["cx"] = 320.0;
  cal["cy"] = 240.0;
  cal["k1"] = 0.0;
  cal["k2"] = 0.0;
  cal["p1"] = 0.0;
  cal["p2"] = 0.0;
  cal["laser_x"] = 320.0;
  cal["laser_y"] = 240.0;
  cal["imu_laser_offset_deg"] = 0.0;
  cal["laser_zero_pitch"] = pitchZeroOffset;
  cal["laser_zero_roll"] = rollZeroOffset;
  cal["range_scale"] = rangeScale;
  cal["range_offset_m"] = rangeOffsetM;

  String res;
  serializeJson(doc, res);
  return res;
}

void handleHandshake() {
  String res = buildHandshakeJson("wifi");
  controlServer.sendHeader("Access-Control-Allow-Origin", "*");
  controlServer.send(200, "application/json", res);
}

void handleCalibrate() {
  calibrateIMU();
  controlServer.sendHeader("Access-Control-Allow-Origin", "*");
  controlServer.send(200, "text/plain", "IMU Calibrated successfully");
}

void webSocketEvent(uint8_t num, WStype_t type, uint8_t * payload, size_t length) {
  if (type == WStype_CONNECTED) {
    Serial.printf("[Treepod_V3 WS] Client #%u connected! (%s)\n", num, (char*)payload);
  } else if (type == WStype_DISCONNECTED) {
    Serial.printf("[Treepod_V3 WS] Client #%u disconnected\n", num);
  } else if (type == WStype_TEXT) {
    String msg = (char*)payload;
    if (msg.indexOf("calibrate") >= 0) {
      calibrateIMU();
    }
    if (msg.indexOf("zero_yaw") >= 0 || msg.indexOf("tare_yaw") >= 0) {
      zeroYaw();
    }
    if (msg.indexOf("zero_level") >= 0 || msg.indexOf("tare_level") >= 0) {
      zeroLevel();
    }
    // Handle Android App capture trigger: {"cmd":"capture","measurement_id":"<id>"}
    if (msg.indexOf("\"cmd\":\"capture\"") >= 0 || msg.indexOf("capture") >= 0) {
      String mId = "";
      int idIdx = msg.indexOf("\"measurement_id\":\"");
      if (idIdx >= 0) {
        int endIdx = msg.indexOf("\"", idIdx + 18);
        if (endIdx > idIdx) mId = msg.substring(idIdx + 18, endIdx);
      }
      Serial.printf("[Treepod_V3] Android App Capture Trigger Received (mId=%s)\n", mId.c_str());
      pod.podState = "capturing";
      takeSnapshot(mId);
      pod.podState = "ready";
    }
    // Handle 2-Point Distance commands: {"cmd":"save_point","point":1} or {"cmd":"reset_points"}
    if (msg.indexOf("save_point") >= 0) {
      if (msg.indexOf("\"point\":1") >= 0 || msg.indexOf("\"point\":\"1\"") >= 0 || msg.indexOf(":1") >= 0) {
        savePoint1();
      } else if (msg.indexOf("\"point\":2") >= 0 || msg.indexOf("\"point\":\"2\"") >= 0 || msg.indexOf(":2") >= 0) {
        savePoint2();
      }
    } else if (msg.indexOf("reset_points") >= 0) {
      resetPoints();
    }
  }
}

void buildTelemetryJson(char* buf, size_t maxLen) {
  snprintf(buf, maxLen,
    "{\"range_m\":%.3f,\"dist_m\":%.3f,\"valid\":%s,\"pitch_deg\":%.1f,\"roll_deg\":%.1f,\"yaw_deg\":%.1f,\"pitch\":%.1f,\"roll\":%.1f,\"yaw\":%.1f,\"yaw_rate_deg_s\":%.1f,\"gx\":%.2f,\"gy\":%.2f,\"gz\":%.2f,\"battery_pct\":%d,\"pod_state\":\"%s\","
    "\"laser_zero_p\":%.1f,\"laser_zero_r\":%.1f,\"range_scale\":%.4f,\"range_offset_m\":%.3f,"
    "\"wiz_active\":%s,\"wiz_step\":%d,"
    "\"p1_saved\":%s,\"p2_saved\":%s,\"p1_dist\":%.3f,\"p2_dist\":%.3f,\"p1_pitch\":%.1f,\"p2_pitch\":%.1f,\"p1_yaw\":%.1f,\"p2_yaw\":%.1f,\"calc_dist\":%.3f,\"calc_dh\":%.3f,\"calc_dz\":%.3f,\"calc_dyaw\":%.1f}",
    pod.distanceM,
    pod.distanceM,
    pod.distanceValid ? "true" : "false",
    pod.pitchDeg,
    pod.rollDeg,
    pod.yawDeg,
    pod.pitchDeg,
    pod.rollDeg,
    pod.yawDeg,
    pod.yawRateDegS,
    pod.gx, pod.gy, pod.gz,
    (pod.batteryVolts < 1.0f || pod.batteryPct < 10) ? 100 : pod.batteryPct,
    pod.podState.c_str(),
    pitchZeroOffset,
    rollZeroOffset,
    rangeScale,
    rangeOffsetM,
    calibWizard.active ? "true" : "false",
    (int)calibWizard.step,
    twoPoint.p1.saved ? "true" : "false",
    twoPoint.p2.saved ? "true" : "false",
    twoPoint.p1.distM,
    twoPoint.p2.distM,
    twoPoint.p1.pitchDeg,
    twoPoint.p2.pitchDeg,
    twoPoint.p1.yawDeg,
    twoPoint.p2.yawDeg,
    twoPoint.hasResult ? twoPoint.dist3dM : 0.0f,
    twoPoint.hasResult ? twoPoint.deltaHorizM : 0.0f,
    twoPoint.hasResult ? twoPoint.deltaHM : 0.0f,
    twoPoint.hasResult ? twoPoint.yawDeltaDeg : 0.0f
  );
}

void handleTelemetryApi() {
  char buf[TELEMETRY_JSON_CAPACITY];
  buildTelemetryJson(buf, sizeof(buf));
  server80.sendHeader("Access-Control-Allow-Origin", "*");
  server80.send(200, "application/json", buf);
}

void broadcastTelemetry() {
  static uint32_t lastBroadcast = 0;
  if (millis() - lastBroadcast < 35) return; // ~28 Hz (Zero queue backlog, cut-to-cut instant delivery)
  lastBroadcast = millis();

  if (telemetryServer.connectedClients() == 0) return;

  char buf[TELEMETRY_JSON_CAPACITY];
  buildTelemetryJson(buf, sizeof(buf));
  telemetryServer.broadcastTXT(buf);
}

void updateRgbLed() {
  // 1. Shutter / Point flash takes precedence
  if (millis() < flashUntilMs) {
    applyRgbDuty(flashR, flashG, flashB);
    return;
  }

  // 2. Manual color override
  if (rgbMode == RGB_MODE_MANUAL) return;

  // 3. Identification test mode
  if (rgbMode == RGB_MODE_TEST) {
    if (millis() - testStepStart >= 3000) {
      testStepStart = millis();
      testStep = (testStep + 1) % 3;
      if (testStep == 0) {
        applyRgbDuty(255, 0, 0); // Pin R
        Serial.printf("\n[LED_TEST] Pin R (GPIO %d) is HIGH (RED test)\n", rgbPinR);
      } else if (testStep == 1) {
        applyRgbDuty(0, 255, 0); // Pin G
        Serial.printf("\n[LED_TEST] Pin G (GPIO %d) is HIGH (GREEN test)\n", rgbPinG);
      } else if (testStep == 2) {
        applyRgbDuty(0, 0, 255); // Pin B
        Serial.printf("\n[LED_TEST] Pin B (GPIO %d) is HIGH (BLUE test)\n", rgbPinB);
      }
    }
    return;
  }

  // 4. Automatic Device Status Indication
  // A. Calibration wizard active -> Magenta pulse
  if (calibWizard.active) {
    float breath = (sin(millis() / 250.0f) + 1.0f) * 0.5f;
    applyRgbDuty((uint8_t)(180 * breath), 0, (uint8_t)(255 * breath));
    return;
  }

  // B. Hardware warning (IMU error or low battery)
  if (!pod.imuOk || pod.batteryPct < 15) {
    bool blink = (millis() / 300) % 2;
    applyRgbDuty(blink ? 255 : 0, 0, 0);
    return;
  }

  // C. Target Locked & In Range (0.25m to 20m) -> Solid Emerald Green!
  if (pod.distanceValid && pod.distanceM >= 0.25f && pod.distanceM <= 20.0f) {
    applyRgbDuty(0, 255, 25);
    return;
  }

  // D. Aiming / Searching / Out of Range -> Soft Amber/Orange Breathing Glow
  float breath = (sin(millis() / 350.0f) + 1.0f) * 0.5f;
  uint8_t amberR = (uint8_t)(160 + 95 * breath);
  uint8_t amberG = (uint8_t)(45 + 35 * breath);
  applyRgbDuty(amberR, amberG, 0);
}

// ----------------------------------------------------------------------------
// SETUP & MAIN LOOP
// ----------------------------------------------------------------------------
void setup() {
  Serial.begin(115200);
#if HAS_SECONDARY_SERIAL
  #if ARDUINO_USB_CDC_ON_BOOT
    SecondarySerial.begin(115200);
  #else
    SecondarySerial.begin();
  #endif
#endif
  delay(1000);

  dualPrintln();
  dualPrintln("==================================================");
  dualPrintln("        TREEPOD_V3 STARTING UP                   ");
  dualPrintf("  Hardware: ESP32-S3 N16R8 | Firmware: %s\n", FIRMWARE_VERSION);
  dualPrintln("==================================================");

  // 0. Initialize RGB Status LED (GPIO 3, 14, 47)
  initRgbLed();

  // 1. Initialize I2C Bus at 100 kHz (matches user's verified working Code 2)
  Wire.setPins(I2C_SDA_PIN, I2C_SCL_PIN); // Ensure library calls without args use correct pins
  Wire.begin(I2C_SDA_PIN, I2C_SCL_PIN);
  Wire.setClock(100000); // 100 kHz standard speed to eliminate noise and bus crashes
  delay(100);

  // Scan I2C bus to find all connected devices
  Serial.println("[Treepod_V3] Scanning I2C Bus (SDA=20, SCL=21)...");
  uint8_t oledDetectedAddr = 0;
  for (byte addr = 1; addr < 127; addr++) {
    Wire.beginTransmission(addr);
    if (Wire.endTransmission() == 0) {
      Serial.printf("   - Found device at 0x%02X", addr);
      if (addr == 0x3C || addr == 0x3D) {
        Serial.print(" (OLED Display)");
        oledDetectedAddr = addr;
      } else if (addr == 0x68) {
        Serial.print(" (MPU6886 IMU)");
      } else if (addr == 0x36) {
        Serial.print(" (MAX17048 Fuel Gauge)");
      }
      Serial.println();
    }
  }

  // 2. Initialize 1.3" SH1106 OLED Display
  Wire.setPins(I2C_SDA_PIN, I2C_SCL_PIN);
  if (oledDetectedAddr != 0) {
    pod.oledOk = display.begin(oledDetectedAddr, true);
  } else {
    pod.oledOk = display.begin(OLED_ADDR, true);
    if (!pod.oledOk) pod.oledOk = display.begin(0x3D, true);
  }

  if (pod.oledOk) {
    playBootAnimation();
    Serial.println("[Treepod_V3] 1.3\" SH1106 OLED: OK & Boot Animation Complete");
  } else {
    Serial.println("[Treepod_V3] 1.3\" SH1106 OLED: FAILED (Check SDA:20, SCL:21)");
  }

  // 3. Initialize Battery Sensing / Fuel Gauge
  Wire.beginTransmission(MAX17048_ADDR);
  max17048Detected = (Wire.endTransmission() == 0);
  if (max17048Detected) {
    Serial.println("[Treepod_V3] MAX17048 Fuel Gauge: DETECTED (0x36)");
  } else {
    analogReadResolution(12);
    analogSetAttenuation(ADC_11db);
    Serial.printf("[Treepod_V3] MAX17048 not detected. Using ADC Pin GPIO %d.\n", BATT_ADC_PIN);
  }

  // 4. Initialize IMU (M5Stack MPU6886)
  writeReg(0x6B, 0x80); // Reset MPU6886
  delay(100);
  writeReg(0x6B, 0x01); // Wake MPU6886, select PLL with gyro clock reference
  delay(50);
  writeReg(0x6C, 0x00); // Enable Accel & Gyro
  writeReg(0x1A, 0x03); // Config DLPF 42Hz
  writeReg(0x1C, 0x00); // Accel +-2g (16384 LSB/g)
  writeReg(0x1B, 0x00); // Gyro +-250dps (131 LSB/dps)
  writeReg(0x1D, 0x03); // Accel DLPF 44.8Hz
  delay(50);
  uint8_t who = readReg(0x75);
  pod.imuOk = (who == 0x19 || who == 0x68 || who == 0x70 || who == 0x71);
  Serial.printf("[Treepod_V3] MPU6886 WHO_AM_I: 0x%02X (%s)\n", who, pod.imuOk ? "OK" : "WARN");
  loadIMUCalibration();
  if (gxOffset == 0.0f && gyOffset == 0.0f && gzOffset == 0.0f) {
    Serial.println("[Treepod_V3] No stored IMU calibration found. Performing Gyro Auto-Calibration...");
    quickCalibrateGyro(false);
  }

  // 5. Initialize LiDAR (PONO TSD20 on UART2)
  loadLidarCalibration();
  initLidar();
  Serial.println("[Treepod_V3] TSD20 LiDAR UART2 started (RX:42, TX:41, 460800 baud)");

  // 6. Initialize ESP32-S3 Onboard Camera
  initCamera();

  // 7. Wi-Fi SoftAP Setup (Pure AP mode, Channel 1, modem sleep & PS disabled)
  WiFi.mode(WIFI_AP);
  WiFi.softAP(AP_SSID, AP_PASSWORD, 1, 0, 4);
  WiFi.setSleep(false);
  esp_wifi_set_ps(WIFI_PS_NONE); // Disable ESP32 hardware Wi-Fi power save unconditionally
  IPAddress apIP = WiFi.softAPIP();

  // Start Captive Portal DNS Server on Port 53
  dnsServer.start(DNS_PORT, "*", apIP);

  // Start mDNS Responder (http://treepod.local)
  if (MDNS.begin("treepod")) {
    MDNS.addService("http", "tcp", 80);
    MDNS.addService("ws", "tcp", 8080);
  }

  Serial.println();
  Serial.println("==================================================");
  Serial.printf("[Treepod_V3] Wi-Fi SoftAP Ready: SSID '%s' | Password: '%s'\n", AP_SSID, AP_PASSWORD);
  Serial.printf("[Treepod_V3] >>> Chrome Dashboard: http://%s <<<\n", apIP.toString().c_str());
  Serial.println("[Treepod_V3] >>> Or try mDNS:       http://treepod.local <<<");
  Serial.println("==================================================");

  // 8. Port 80 Web Server (Google Chrome Live Dashboard + Cloud Camera)
  server80.enableCORS(true);
  server80.on("/", HTTP_GET, []() {
    server80.sendHeader("Access-Control-Allow-Origin", "*");
    server80.send(200, "text/html", DASHBOARD_HTML);
  });
  server80.on("/telemetry", HTTP_GET, handleTelemetryApi);
  server80.on("/handshake", HTTP_GET, handleHandshake);
  server80.on("/calibrate", HTTP_ANY, []() {
    startCalibrationWizard();
    server80.sendHeader("Access-Control-Allow-Origin", "*");
    server80.send(200, "application/json", "{\"status\":\"ok\",\"wizard\":true}");
  });
  server80.on("/calibrate/wizard", HTTP_ANY, []() {
    startCalibrationWizard();
    server80.sendHeader("Access-Control-Allow-Origin", "*");
    server80.send(200, "application/json", "{\"status\":\"ok\",\"wizard\":true}");
  });
  server80.on("/calibrate/abort", HTTP_ANY, []() {
    abortCalibrationWizard();
    server80.sendHeader("Access-Control-Allow-Origin", "*");
    server80.send(200, "application/json", "{\"status\":\"ok\",\"wizard\":false}");
  });
  server80.on("/zero_yaw", HTTP_ANY, []() {
    zeroYaw();
    server80.sendHeader("Access-Control-Allow-Origin", "*");
    server80.send(200, "application/json", "{\"status\":\"ok\",\"yaw_deg\":0.0}");
  });
  server80.on("/zero_level", HTTP_ANY, []() {
    zeroLevel();
    server80.sendHeader("Access-Control-Allow-Origin", "*");
    server80.send(200, "application/json", "{\"status\":\"ok\",\"pitch_zero\":" + String(pitchZeroOffset, 2) + ",\"roll_zero\":" + String(rollZeroOffset, 2) + "}");
  });
  server80.on("/range_cal", HTTP_ANY, []() {
    if (server80.hasArg("scale")) rangeScale = server80.arg("scale").toFloat();
    if (server80.hasArg("offset")) rangeOffsetM = server80.arg("offset").toFloat();
    if (server80.hasArg("scale") || server80.hasArg("offset")) saveLidarCalibration();
    server80.sendHeader("Access-Control-Allow-Origin", "*");
    server80.send(200, "application/json", "{\"status\":\"ok\",\"scale\":" + String(rangeScale, 4) + ",\"offset_m\":" + String(rangeOffsetM, 4) + "}");
  });

  // Camera Endpoints (Cloud Snapshot & On-demand capture)
  server80.on("/capture.jpg", HTTP_GET, []() {
    sendJpegResponse(server80, latestPhotoBuf, latestPhotoLen, latestPhotoMeasurementId, latestPhotoDist, latestPhotoPitch, latestPhotoRoll);
  });

  server80.on("/snapshot/info", HTTP_GET, []() {
    server80.sendHeader("Access-Control-Allow-Origin", "*");
    char info[320];
    snprintf(info, sizeof(info), "{\"id\":%u,\"meas_id\":\"%s\",\"bytes\":%u,\"dist_m\":%.3f,\"pitch\":%.1f,\"roll\":%.1f,\"valid\":%s,\"time_ms\":%u}",
             latestPhotoId, latestPhotoMeasurementId.c_str(), (unsigned int)latestPhotoLen, latestPhotoDist, latestPhotoPitch, latestPhotoRoll, pod.distanceValid ? "true" : "false", (unsigned int)latestPhotoTime);
    server80.send(200, "application/json", info);
  });

  // Captive Portal Probe Redirects for Android / Windows / iOS
  server80.on("/hotspot-detect.html", HTTP_GET, []() { server80.send(200, "text/html", DASHBOARD_HTML); });
  server80.on("/generate_204", HTTP_GET, []() { server80.send(200, "text/html", DASHBOARD_HTML); });
  server80.on("/gen_204", HTTP_GET, []() { server80.send(200, "text/html", DASHBOARD_HTML); });
  server80.on("/canonical.html", HTTP_GET, []() { server80.send(200, "text/html", DASHBOARD_HTML); });
  server80.on("/snap", HTTP_ANY, []() {
    String mId = server80.hasArg("measurement_id") ? server80.arg("measurement_id") : "";
    takeSnapshot(mId);
    server80.sendHeader("Access-Control-Allow-Origin", "*");
    server80.send(200, "application/json", "{\"status\":\"ok\",\"photo_id\":" + String(latestPhotoId) + ",\"meas_id\":\"" + latestPhotoMeasurementId + "\",\"bytes\":" + String(latestPhotoLen) + "}");
  });

  server80.onNotFound([]() {
    String uri = server80.uri();
    if (uri.indexOf("/capture") >= 0) {
      handleAppJpegDownload(server80);
    } else {
      server80.sendHeader("Access-Control-Allow-Origin", "*");
      server80.send(200, "text/html", DASHBOARD_HTML);
    }
  });
  server80.begin();

  // 9. Port 8081 Control Server (Android App Contract)
  controlServer.enableCORS(true);
  controlServer.on("/handshake", HTTP_GET, handleHandshake);
  controlServer.on("/calibrate", HTTP_ANY, []() {
    startCalibrationWizard();
    controlServer.sendHeader("Access-Control-Allow-Origin", "*");
    controlServer.send(200, "application/json", "{\"status\":\"ok\",\"wizard\":true}");
  });
  controlServer.on("/calibrate/wizard", HTTP_ANY, []() {
    startCalibrationWizard();
    controlServer.sendHeader("Access-Control-Allow-Origin", "*");
    controlServer.send(200, "application/json", "{\"status\":\"ok\",\"wizard\":true}");
  });
  controlServer.on("/calibrate/abort", HTTP_ANY, []() {
    abortCalibrationWizard();
    controlServer.sendHeader("Access-Control-Allow-Origin", "*");
    controlServer.send(200, "application/json", "{\"status\":\"ok\",\"wizard\":false}");
  });
  controlServer.on("/zero_yaw", HTTP_ANY, []() {
    zeroYaw();
    controlServer.sendHeader("Access-Control-Allow-Origin", "*");
    controlServer.send(200, "application/json", "{\"status\":\"ok\",\"yaw_deg\":0.0}");
  });
  controlServer.on("/zero_level", HTTP_ANY, []() {
    zeroLevel();
    controlServer.sendHeader("Access-Control-Allow-Origin", "*");
    controlServer.send(200, "application/json", "{\"status\":\"ok\",\"pitch_zero\":" + String(pitchZeroOffset, 2) + ",\"roll_zero\":" + String(rollZeroOffset, 2) + "}");
  });
  controlServer.on("/range_cal", HTTP_ANY, []() {
    if (controlServer.hasArg("scale")) rangeScale = controlServer.arg("scale").toFloat();
    if (controlServer.hasArg("offset")) rangeOffsetM = controlServer.arg("offset").toFloat();
    if (controlServer.hasArg("scale") || controlServer.hasArg("offset")) saveLidarCalibration();
    controlServer.sendHeader("Access-Control-Allow-Origin", "*");
    controlServer.send(200, "application/json", "{\"status\":\"ok\",\"scale\":" + String(rangeScale, 4) + ",\"offset_m\":" + String(rangeOffsetM, 4) + "}");
  });
  controlServer.on("/snap", HTTP_ANY, []() {
    String mId = controlServer.hasArg("measurement_id") ? controlServer.arg("measurement_id") : "";
    takeSnapshot(mId);
    controlServer.sendHeader("Access-Control-Allow-Origin", "*");
    controlServer.send(200, "application/json", "{\"status\":\"ok\",\"photo_id\":" + String(latestPhotoId) + ",\"meas_id\":\"" + latestPhotoMeasurementId + "\",\"bytes\":" + String(latestPhotoLen) + "}");
  });
  controlServer.on("/snapshot/info", HTTP_GET, []() {
    controlServer.sendHeader("Access-Control-Allow-Origin", "*");
    char info[320];
    snprintf(info, sizeof(info), "{\"id\":%u,\"meas_id\":\"%s\",\"bytes\":%u,\"dist_m\":%.3f,\"pitch\":%.1f,\"roll\":%.1f,\"valid\":%s,\"time_ms\":%u}",
             latestPhotoId, latestPhotoMeasurementId.c_str(), (unsigned int)latestPhotoLen, latestPhotoDist, latestPhotoPitch, latestPhotoRoll, pod.distanceValid ? "true" : "false", (unsigned int)latestPhotoTime);
    controlServer.send(200, "application/json", info);
  });
  controlServer.on("/capture.jpg", HTTP_GET, []() {
    sendJpegResponse(controlServer, latestPhotoBuf, latestPhotoLen, latestPhotoMeasurementId, latestPhotoDist, latestPhotoPitch, latestPhotoRoll);
  });
  controlServer.onNotFound([]() {
    String uri = controlServer.uri();
    if (uri.indexOf("/capture") >= 0) {
      handleAppJpegDownload(controlServer);
    } else {
      controlServer.send(404, "text/plain", "Not Found");
    }
  });
  // 2-Point Distance Endpoints (Port 80 & 8081)
  server80.on("/point1", HTTP_ANY, []() {
    savePoint1();
    server80.sendHeader("Access-Control-Allow-Origin", "*");
    server80.send(200, "application/json", "{\"status\":\"ok\",\"point\":1,\"dist_m\":" + String(twoPoint.p1.distM, 3) + ",\"pitch\":" + String(twoPoint.p1.pitchDeg, 1) + ",\"yaw\":" + String(twoPoint.p1.yawDeg, 1) + "}");
  });
  server80.on("/point2", HTTP_ANY, []() {
    savePoint2();
    server80.sendHeader("Access-Control-Allow-Origin", "*");
    server80.send(200, "application/json", "{\"status\":\"ok\",\"point\":2,\"dist_m\":" + String(twoPoint.p2.distM, 3) + ",\"pitch\":" + String(twoPoint.p2.pitchDeg, 1) + ",\"yaw\":" + String(twoPoint.p2.yawDeg, 1) + ",\"calc_dist_m\":" + String(twoPoint.dist3dM, 3) + "}");
  });
  server80.on("/point/reset", HTTP_ANY, []() {
    resetPoints();
    server80.sendHeader("Access-Control-Allow-Origin", "*");
    server80.send(200, "application/json", "{\"status\":\"ok\",\"reset\":true}");
  });

  controlServer.on("/point1", HTTP_ANY, []() {
    savePoint1();
    controlServer.sendHeader("Access-Control-Allow-Origin", "*");
    controlServer.send(200, "application/json", "{\"status\":\"ok\",\"point\":1,\"dist_m\":" + String(twoPoint.p1.distM, 3) + ",\"pitch\":" + String(twoPoint.p1.pitchDeg, 1) + ",\"yaw\":" + String(twoPoint.p1.yawDeg, 1) + "}");
  });
  controlServer.on("/point2", HTTP_ANY, []() {
    savePoint2();
    controlServer.sendHeader("Access-Control-Allow-Origin", "*");
    controlServer.send(200, "application/json", "{\"status\":\"ok\",\"point\":2,\"dist_m\":" + String(twoPoint.p2.distM, 3) + ",\"pitch\":" + String(twoPoint.p2.pitchDeg, 1) + ",\"yaw\":" + String(twoPoint.p2.yawDeg, 1) + ",\"calc_dist_m\":" + String(twoPoint.dist3dM, 3) + "}");
  });
  controlServer.on("/point/reset", HTTP_ANY, []() {
    resetPoints();
    controlServer.sendHeader("Access-Control-Allow-Origin", "*");
    controlServer.send(200, "application/json", "{\"status\":\"ok\",\"reset\":true}");
  });
  controlServer.begin();

  // 10. Port 8080 WebSocket Server (Chrome & Android Telemetry Stream)
  telemetryServer.begin();
  telemetryServer.onEvent(webSocketEvent);

  dualPrintln();
  dualPrintln(">> ALL SYSTEMS INITIALIZED!");
  dualPrintln(">> Commands in Serial Monitor: 'w'/'c' = Calibration Wizard, 'q' = Cancel Wizard, 'z' = Zero Yaw, '1'/'2' = Points, '0' = Reset");
  dualPrintln("--------------------------------------------------------------------------------");
}

// ----------------------------------------------------------------------------
// SERIAL & USB COMMAND DISPATCHER
// ----------------------------------------------------------------------------
void processSerialCommand(const String &cmd, Stream &responseStream) {
  if (cmd.indexOf("capture") >= 0 || cmd.equalsIgnoreCase("s") || cmd.equalsIgnoreCase("c_snap")) {
    pod.podState = "capturing";
    captureAndSendUsbPhoto(responseStream);
    pod.podState = "ready";
  } else if (cmd.indexOf("handshake") >= 0 || cmd.equalsIgnoreCase("h")) {
    responseStream.println(buildHandshakeJson("usb"));
    responseStream.flush();
  } else if (false) {
    char buf[512];
    snprintf(buf, sizeof(buf),
      "{\"serial\":\"%s\",\"firmware\":\"%s\",\"camera_ok\":%s,\"range_ok\":%s,\"imu_ok\":%s,\"battery_pct\":%d,\"battery_v\":%.2f,\"transport\":\"usb\"}\n",
      DEVICE_NAME, FIRMWARE_VERSION, pod.cameraOk ? "true" : "false", pod.lidarOk ? "true" : "false", pod.imuOk ? "true" : "false",
      (pod.batteryVolts < 1.0f || pod.batteryPct < 10) ? 100 : pod.batteryPct,
      (pod.batteryVolts < 1.0f) ? 4.20f : pod.batteryVolts
    );
    dualPrint(buf);
  } else if (cmd.indexOf("zero_yaw") >= 0 || cmd.indexOf("tare_yaw") >= 0 || cmd.equalsIgnoreCase("z")) {
    zeroYaw();
    dualPrintln("{\"status\":\"ok\",\"yaw_deg\":0.0}");
  } else if (cmd.indexOf("zero_level") >= 0 || cmd.indexOf("tare_level") >= 0 || cmd.equalsIgnoreCase("zl")) {
    zeroLevel();
    dualPrintf("{\"status\":\"ok\",\"pitch_zero\":%.2f,\"roll_zero\":%.2f}\n", pitchZeroOffset, rollZeroOffset);
  } else if (cmd.startsWith("range_cal ") || cmd.startsWith("range_cal\n")) {
    float s = 1.0f, o = 0.0f;
    if (sscanf(cmd.c_str(), "%*s %f %f", &s, &o) >= 1) {
      rangeScale = s;
      rangeOffsetM = o;
      saveLidarCalibration();
      dualPrintf("{\"status\":\"ok\",\"scale\":%.4f,\"offset_m\":%.4f}\n", rangeScale, rangeOffsetM);
    } else {
      dualPrintf("{\"scale\":%.4f,\"offset_m\":%.4f}\n", rangeScale, rangeOffsetM);
    }
  } else if (cmd.indexOf("save_point") >= 0) {
    if (cmd.indexOf("1") >= 0) {
      savePoint1();
      dualPrintf("{\"status\":\"ok\",\"point\":1,\"dist_m\":%.3f,\"pitch\":%.1f,\"yaw\":%.1f}\n", twoPoint.p1.distM, twoPoint.p1.pitchDeg, twoPoint.p1.yawDeg);
    } else if (cmd.indexOf("2") >= 0) {
      savePoint2();
      dualPrintf("{\"status\":\"ok\",\"point\":2,\"dist_m\":%.3f,\"pitch\":%.1f,\"yaw\":%.1f,\"calc_dist_m\":%.3f}\n", twoPoint.p2.distM, twoPoint.p2.pitchDeg, twoPoint.p2.yawDeg, twoPoint.dist3dM);
    }
  } else if (cmd.equalsIgnoreCase("1")) {
    savePoint1();
    dualPrintf("{\"status\":\"ok\",\"point\":1,\"dist_m\":%.3f,\"pitch\":%.1f,\"yaw\":%.1f}\n", twoPoint.p1.distM, twoPoint.p1.pitchDeg, twoPoint.p1.yawDeg);
  } else if (cmd.equalsIgnoreCase("2")) {
    savePoint2();
    dualPrintf("{\"status\":\"ok\",\"point\":2,\"dist_m\":%.3f,\"pitch\":%.1f,\"yaw\":%.1f,\"calc_dist_m\":%.3f}\n", twoPoint.p2.distM, twoPoint.p2.pitchDeg, twoPoint.p2.yawDeg, twoPoint.dist3dM);
  } else if (cmd.indexOf("reset_point") >= 0 || cmd.equalsIgnoreCase("0")) {
    resetPoints();
    dualPrintln("{\"status\":\"ok\",\"reset\":true}");
  } else if (cmd.indexOf("calib_abort") >= 0 || cmd.equalsIgnoreCase("q")) {
    abortCalibrationWizard();
    dualPrintln("{\"status\":\"ok\",\"wizard\":false}");
  } else if (cmd.indexOf("calib") >= 0 || cmd.equalsIgnoreCase("w") || cmd.equalsIgnoreCase("c")) {
    startCalibrationWizard();
    dualPrintln("{\"status\":\"ok\",\"wizard\":true}");
  } else if (cmd.equalsIgnoreCase("r")) {
    dualPrintf("\n[Treepod_V3 Snapshot] Dist: %.3fm | Pitch: %.1f | Roll: %.1f | Yaw: %.1f | Photo: #%u | Batt: %d%% (%.2fV)\n\n",
                  pod.distanceM, pod.pitchDeg, pod.rollDeg, pod.yawDeg, latestPhotoId, pod.batteryPct, pod.batteryVolts);
  } else if (cmd.startsWith("led map ") || cmd.startsWith("led_map ")) {
    int p1 = -1, p2 = -1, p3 = -1;
    sscanf(cmd.c_str(), "%*s %*s %d %d %d", &p1, &p2, &p3);
    if (p1 < 0 || p2 < 0 || p3 < 0) {
      sscanf(cmd.c_str(), "%*s %d %d %d", &p1, &p2, &p3);
    }
    if (p1 >= 0 && p2 >= 0 && p3 >= 0) {
      reattachRgbPins(p1, p2, p3);
      dualPrintf("{\"status\":\"ok\",\"pin_r\":%d,\"pin_g\":%d,\"pin_b\":%d}\n", rgbPinR, rgbPinG, rgbPinB);
    } else {
      dualPrintln("{\"error\":\"invalid_pins_syntax_led_map_R_G_B\"}");
    }
  } else if (cmd.equalsIgnoreCase("led inv") || cmd.equalsIgnoreCase("led_inv")) {
    rgbActiveLow = !rgbActiveLow;
    saveRgbConfig();
    dualPrintf("{\"status\":\"ok\",\"active_low\":%s}\n", rgbActiveLow ? "true" : "false");
  } else if (cmd.equalsIgnoreCase("led test") || cmd.equalsIgnoreCase("led_test")) {
    rgbMode = RGB_MODE_TEST;
    testStep = 0;
    testStepStart = millis();
    applyRgbDuty(255, 0, 0);
    dualPrintf("\n[LED_TEST] Starting 3-step cycle...\n[LED_TEST] Step 1: Pin R (GPIO %d) is HIGH\n", rgbPinR);
  } else if (cmd.startsWith("led ") || cmd.startsWith("rgb ")) {
    int r = -1, g = -1, b = -1;
    sscanf(cmd.c_str(), "%*s %d %d %d", &r, &g, &b);
    if (r >= 0 && g >= 0 && b >= 0) {
      setRgbColor(r, g, b);
      dualPrintf("{\"status\":\"ok\",\"mode\":\"manual\",\"r\":%d,\"g\":%d,\"b\":%d}\n", r, g, b);
    } else if (cmd.indexOf("auto") >= 0) {
      rgbMode = RGB_MODE_AUTO;
      dualPrintln("{\"status\":\"ok\",\"mode\":\"auto\"}");
    } else if (cmd.indexOf("off") >= 0) {
      setRgbColor(0, 0, 0);
      dualPrintln("{\"status\":\"ok\",\"mode\":\"off\"}");
    }
  }
}

inline void readSerialStream(Stream &stream, String &cmdBuffer) {
  while (stream.available()) {
    char c = (char)stream.read();
    if (c == '\n' || c == '\r') {
      cmdBuffer.trim();
      if (cmdBuffer.length() > 0) {
        processSerialCommand(cmdBuffer, stream);
        cmdBuffer = "";
      }
    } else {
      cmdBuffer += c;
      if (cmdBuffer.length() > 256) {
        cmdBuffer = "";
      }
    }
  }
}

void handleSerialUsbInput() {
  static String cmdBuffer1 = "";
  readSerialStream(Serial, cmdBuffer1);

#if HAS_SECONDARY_SERIAL
  static String cmdBuffer2 = "";
  readSerialStream(SecondarySerial, cmdBuffer2);
#endif
}

void loop() {
  dnsServer.processNextRequest();
  server80.handleClient();
  controlServer.handleClient();
  telemetryServer.loop();

  // 1. Update Sensors & Interactive Calibration Wizard
  updateLidar();
  updateIMU();
  updateCalibWizard();

  // 2. Broadcast WebSockets Telemetry (~28 Hz = 0-LATENCY DIRECT STREAM)
  static uint32_t lastFastUpdate = 0;
  if (millis() - lastFastUpdate >= 35) {
    lastFastUpdate = millis();
    broadcastTelemetry();
  }

  // 4. Refresh OLED Display (12.5 Hz / 80ms during wizard for fluid motion guidance, else 5 Hz / 200ms)
  static uint32_t lastOledUpdate = 0;
  uint32_t oledInterval = calibWizard.active ? 80 : 200;
  if (millis() - lastOledUpdate >= oledInterval) {
    lastOledUpdate = millis();
    updateBattery();
    renderOLED();
  }

  // 5. Live Stream to Serial Monitor / USB (10 Hz)
  static uint32_t lastSerialStream = 0;
  if (millis() - lastSerialStream >= 100) {
    lastSerialStream = millis();
    printSerialTelemetry();
  }

  // 6. Handle Serial Commands (USB Cable OTG Interface & Keyboard)
  handleSerialUsbInput();

  // 7. Update Dynamic RGB Status LED
  updateRgbLed();
}

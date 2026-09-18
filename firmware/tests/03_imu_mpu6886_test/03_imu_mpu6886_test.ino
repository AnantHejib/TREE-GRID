/*
 * Treepod_V3 Hardware Test 03: M5Stack MPU6886 6-Axis IMU
 *
 * Board: ESP32-S3 (Autables ESP32-S3 CAM N16R8)
 * Sensor: MPU6886 6-Axis Motion Sensor (I2C Address: 0x68)
 * Pins:
 *   ESP32 SDA (GPIO 20) -> MPU6886 SDA
 *   ESP32 SCL (GPIO 21) -> MPU6886 SCL
 *   Power: 3.3V & GND
 * Features:
 *   - Automatic WHO_AM_I detection (expected: 0x19)
 *   - Accelerometer ±2g, Gyroscope ±250°/s
 *   - Non-volatile calibration saved to ESP32 Flash (Preferences)
 *   - Computes Roll (X) and Pitch (Y) angles in degrees
 */

#include <Arduino.h>
#include <Wire.h>
#include <Preferences.h>
#include <math.h>

#define SDA_PIN 20
#define SCL_PIN 21
#define MPU_ADDR 0x68

Preferences prefs;

// Calibration offsets
float axOffset = 0;
float ayOffset = 0;
float azOffset = 0;
float gxOffset = 0;
float gyOffset = 0;
float gzOffset = 0;

void writeReg(uint8_t reg, uint8_t value)
{
  Wire.beginTransmission(MPU_ADDR);
  Wire.write(reg);
  Wire.write(value);
  Wire.endTransmission();
}

uint8_t readReg(uint8_t reg)
{
  Wire.beginTransmission(MPU_ADDR);
  Wire.write(reg);
  Wire.endTransmission(false);
  Wire.requestFrom(MPU_ADDR, 1);
  if (Wire.available()) return Wire.read();
  return 0;
}

bool readIMU(float &ax, float &ay, float &az, float &gx, float &gy, float &gz)
{
  Wire.beginTransmission(MPU_ADDR);
  Wire.write(0x3B);
  Wire.endTransmission(false);

  Wire.requestFrom(MPU_ADDR, 14);
  if (Wire.available() != 14) return false;

  int16_t rawAX = (Wire.read() << 8) | Wire.read();
  int16_t rawAY = (Wire.read() << 8) | Wire.read();
  int16_t rawAZ = (Wire.read() << 8) | Wire.read();

  // Temperature (discarded or raw)
  Wire.read();
  Wire.read();

  int16_t rawGX = (Wire.read() << 8) | Wire.read();
  int16_t rawGY = (Wire.read() << 8) | Wire.read();
  int16_t rawGZ = (Wire.read() << 8) | Wire.read();

  // ±2g = 16384 LSB/g
  ax = (float)rawAX / 16384.0f;
  ay = (float)rawAY / 16384.0f;
  az = (float)rawAZ / 16384.0f;

  // ±250°/s = 131 LSB/(°/s)
  gx = (float)rawGX / 131.0f;
  gy = (float)rawGY / 131.0f;
  gz = (float)rawGZ / 131.0f;

  return true;
}

void saveCalibration()
{
  prefs.begin("treepod_imu", false);
  prefs.putFloat("ax", axOffset);
  prefs.putFloat("ay", ayOffset);
  prefs.putFloat("az", azOffset);
  prefs.putFloat("gx", gxOffset);
  prefs.putFloat("gy", gyOffset);
  prefs.putFloat("gz", gzOffset);
  prefs.end();
  Serial.println(">> [Treepod_V3] IMU Calibration saved to Flash Preferences.");
}

void loadCalibration()
{
  prefs.begin("treepod_imu", true);
  axOffset = prefs.getFloat("ax", 0);
  ayOffset = prefs.getFloat("ay", 0);
  azOffset = prefs.getFloat("az", 0);
  gxOffset = prefs.getFloat("gx", 0);
  gyOffset = prefs.getFloat("gy", 0);
  gzOffset = prefs.getFloat("gz", 0);
  prefs.end();
}

void calibrate()
{
  Serial.println();
  Serial.println("==========================================");
  Serial.println(" Treepod_V3 - MPU6886 CALIBRATION");
  Serial.println(" Place sensor completely flat & still.");
  Serial.println(" Starting sampling in 2 seconds...");
  Serial.println("==========================================");

  delay(2000);

  const int samples = 1000;
  float axSum = 0, aySum = 0, azSum = 0;
  float gxSum = 0, gySum = 0, gzSum = 0;
  int validSamples = 0;

  for (int i = 0; i < samples; i++)
  {
    float ax, ay, az, gx, gy, gz;
    if (readIMU(ax, ay, az, gx, gy, gz))
    {
      axSum += ax; aySum += ay; azSum += az;
      gxSum += gx; gySum += gy; gzSum += gz;
      validSamples++;
    }
    delay(3);
    if (i % 100 == 0) Serial.print(".");
  }
  Serial.println();

  if (validSamples == 0)
  {
    Serial.println("[ERROR] Failed to sample MPU6886.");
    return;
  }

  axOffset = axSum / validSamples;
  ayOffset = aySum / validSamples;
  azOffset = (azSum / validSamples) - 1.0f; // Expecting 1g on Z axis when flat

  gxOffset = gxSum / validSamples;
  gyOffset = gySum / validSamples;
  gzOffset = gzSum / validSamples;

  saveCalibration();

  Serial.println(">> Calibration Offsets:");
  Serial.printf("   Accel: X=%.5f, Y=%.5f, Z=%.5f\n", axOffset, ayOffset, azOffset);
  Serial.printf("   Gyro : X=%.5f, Y=%.5f, Z=%.5f\n", gxOffset, gyOffset, gzOffset);
}

void readAngles()
{
  float ax, ay, az, gx, gy, gz;
  if (!readIMU(ax, ay, az, gx, gy, gz))
  {
    Serial.println("[ERROR] IMU Read Failed");
    return;
  }

  // Apply calibration
  ax -= axOffset;
  ay -= ayOffset;
  az -= azOffset;
  gx -= gxOffset;
  gy -= gyOffset;
  gz -= gzOffset;

  // Calculate Roll (X) and Pitch (Y) angles
  float pitch = atan2(ay, sqrt(ax * ax + az * az)) * 180.0f / M_PI;
  float roll  = atan2(-ax, sqrt(ay * ay + az * az)) * 180.0f / M_PI;

  Serial.printf("[Treepod_V3 IMU] Pitch: %6.2f deg | Roll: %6.2f deg | Accel: [%.2f, %.2f, %.2f] g | Gyro Z: %.2f dps\n",
                pitch, roll, ax, ay, az, gz);
}

void setup()
{
  Serial.begin(115200);
  delay(1000);

  Serial.println();
  Serial.println("==========================================");
  Serial.println(" Treepod_V3 - MPU6886 IMU Test");
  Serial.println(" ESP32-S3 SDA=GPIO20, SCL=GPIO21, Addr=0x68");
  Serial.println("==========================================");

  Wire.begin(SDA_PIN, SCL_PIN);

  // Wake MPU6886
  writeReg(0x6B, 0x00);
  delay(50);
  // Accelerometer ±2g
  writeReg(0x1C, 0x00);
  // Gyroscope ±250°/s
  writeReg(0x1B, 0x00);
  delay(50);

  uint8_t whoAmI = readReg(0x75);
  Serial.printf(">> WHO_AM_I Register: 0x%02X\n", whoAmI);

  if (whoAmI == 0x19)
  {
    Serial.println(">> MPU6886 detected and verified!");
  }
  else
  {
    Serial.printf(">> [WARNING] Unexpected WHO_AM_I: 0x%02X (Expected 0x19)\n", whoAmI);
  }

  loadCalibration();
  Serial.println(">> Loaded existing calibration from Flash.");
  Serial.println(">> Send 'c' in Serial Monitor to re-calibrate.");
}

void loop()
{
  if (Serial.available())
  {
    char c = Serial.read();
    if (c == 'c' || c == 'C') calibrate();
  }

  static uint32_t lastPrint = 0;
  if (millis() - lastPrint >= 100)
  {
    lastPrint = millis();
    readAngles();
  }
}

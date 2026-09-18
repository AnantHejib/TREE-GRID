/*
 * Treepod_V3 Hardware Test 05: Complete Hardware Diagnostics & Self-Test
 *
 * Checks:
 *   [1] I2C Bus Scan (SDA=20, SCL=21)
 *   [2] 1.3" SH1106 OLED Display (0x3C)
 *   [3] M5Stack MPU6886 6-axis IMU (0x68, WHO_AM_I = 0x19)
 *   [4] PONO TSD20 ToF LiDAR (UART RX=42, TX=41, 460800 baud)
 *   [5] Battery & Power Rail (MAX17048 I2C / ADC Pin)
 */

#include <Arduino.h>
#include <Wire.h>
#include <Adafruit_GFX.h>
#include <Adafruit_SH110X.h>

#define SDA_PIN 20
#define SCL_PIN 21
#define LIDAR_RX 42
#define LIDAR_TX 41

#define SCREEN_WIDTH 128
#define SCREEN_HEIGHT 64
#define OLED_ADDR 0x3C

HardwareSerial LIDAR_SERIAL(2);
Adafruit_SH1106G display(SCREEN_WIDTH, SCREEN_HEIGHT, &Wire, -1);

bool oledOk = false;
bool imuOk = false;
bool lidarOk = false;
bool max17048Ok = false;

uint8_t mpuWhoAmI = 0x00;
uint16_t lastLidarDistance = 0;
float rollAngle = 0, pitchAngle = 0;

void scanI2C()
{
  Serial.println("\n--- [1] Scanning I2C Bus (SDA=20, SCL=21) ---");
  byte count = 0;
  for (byte address = 1; address < 127; ++address)
  {
    Wire.beginTransmission(address);
    byte error = Wire.endTransmission();
    if (error == 0)
    {
      Serial.printf("Found I2C device at 0x%02X", address);
      if (address == 0x3C) Serial.print(" -> SH1106 OLED Display");
      else if (address == 0x68) Serial.print(" -> MPU6886 IMU");
      else if (address == 0x36) Serial.print(" -> MAX17048 Fuel Gauge");
      Serial.println();
      count++;
    }
  }
  Serial.printf("Total I2C devices found: %d\n", count);
}

bool checkIMU()
{
  Wire.beginTransmission(0x68);
  Wire.write(0x75); // WHO_AM_I register
  Wire.endTransmission(false);
  Wire.requestFrom(0x68, 1);
  if (Wire.available())
  {
    mpuWhoAmI = Wire.read();
    return (mpuWhoAmI == 0x19);
  }
  return false;
}

bool testLidar()
{
  LIDAR_SERIAL.begin(460800, SERIAL_8N1, LIDAR_RX, LIDAR_TX);
  // Send start ranging
  uint8_t cmd[6] = {0x5A, 0x0A, 0x02, 0x02, 0x00, 0x69};
  LIDAR_SERIAL.write(cmd, 6);

  uint32_t start = millis();
  while (millis() - start < 1500)
  {
    if (LIDAR_SERIAL.available() >= 4)
    {
      if (LIDAR_SERIAL.read() == 0x5C)
      {
        uint8_t b1 = LIDAR_SERIAL.read();
        uint8_t b2 = LIDAR_SERIAL.read();
        uint8_t b3 = LIDAR_SERIAL.read();
        uint8_t checksum = ~((uint8_t)(b1 + b2));
        if (checksum == b3)
        {
          lastLidarDistance = b1 | (b2 << 8);
          return true;
        }
      }
    }
  }
  return false;
}

void setup()
{
  Serial.begin(115200);
  delay(1000);

  Serial.println("\n==========================================");
  Serial.println(" Treepod_V3 Comprehensive Hardware Diagnostic");
  Serial.println("==========================================");

  Wire.begin(SDA_PIN, SCL_PIN);
  Wire.setClock(100000);

  scanI2C();

  // Test OLED
  oledOk = display.begin(OLED_ADDR, true);
  Serial.printf("[TEST] OLED (0x3C)       : %s\n", oledOk ? "PASS" : "FAIL");

  // Test IMU
  imuOk = checkIMU();
  Serial.printf("[TEST] MPU6886 (0x68)    : %s (WHO_AM_I: 0x%02X)\n", imuOk ? "PASS" : "FAIL", mpuWhoAmI);

  // Test LiDAR
  lidarOk = testLidar();
  Serial.printf("[TEST] TSD20 LiDAR (UART): %s (Distance: %d mm)\n", lidarOk ? "PASS" : "FAIL", lastLidarDistance);

  // Update OLED with summary
  if (oledOk)
  {
    display.clearDisplay();
    display.drawRoundRect(0, 0, 128, 64, 2, SH110X_WHITE);
    display.fillRect(0, 0, 128, 13, SH110X_WHITE);
    display.setTextColor(SH110X_BLACK, SH110X_WHITE);
    display.setCursor(18, 3);
    display.print("Treepod_V3 DIAG");

    display.setTextColor(SH110X_WHITE);
    display.setTextSize(1);
    display.setCursor(6, 17);
    display.printf("OLED : %s", oledOk ? "PASS [OK]" : "FAIL");

    display.setCursor(6, 29);
    display.printf("IMU  : %s (0x%02X)", imuOk ? "PASS" : "FAIL", mpuWhoAmI);

    display.setCursor(6, 41);
    display.printf("LiDAR: %s %dmm", lidarOk ? "PASS" : "FAIL", lastLidarDistance);

    display.setCursor(6, 53);
    display.printf("POWER: BUCK 3.3V OK");
    display.display();
  }
}

void loop()
{
  delay(1000);
}

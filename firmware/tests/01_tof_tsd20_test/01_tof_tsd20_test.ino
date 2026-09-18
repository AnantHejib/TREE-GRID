/*
 * Treepod_V3 Hardware Test 01: PONO TSD20 ToF LiDAR Sensor
 *
 * Board: ESP32-S3 (Autables ESP32-S3 CAM N16R8)
 * Sensor: PONO TSD20 20m Single-Point LiDAR (UART, 200Hz, 460800 baud)
 * Pins:
 *   ESP32 RX (GPIO 42) -> TSD20 TX
 *   ESP32 TX (GPIO 41) -> TSD20 RX
 *   Power: 3.3V - 3.6V & GND
 */

#include <Arduino.h>

#define RX_PIN 42
#define TX_PIN 41

HardwareSerial LIDAR_SERIAL(2);

uint8_t lidarBuffer[4];

uint8_t calcChecksum(const uint8_t *data, uint16_t len)
{
  uint8_t sum = 0;
  for (uint16_t i = 1; i < len; i++)
  {
    sum += data[i];
  }
  return (~sum);
}

// Send command via UART
void sendCommand(const uint8_t *cmd, uint8_t len)
{
  while (LIDAR_SERIAL.available())
    LIDAR_SERIAL.read();
  LIDAR_SERIAL.write(cmd, len);
  Serial.print("[TSD20] Sent: ");
  for (int i = 0; i < len; i++)
  {
    if (cmd[i] < 0x10) Serial.print("0");
    Serial.print(cmd[i], HEX);
    Serial.print(" ");
  }
  Serial.println();
}

// Receive a response that starts with 0x5A
bool readResponse(uint8_t *buffer, uint8_t expectedLen, uint32_t timeout = 1000)
{
  uint32_t start = millis();
  bool headerFound = false;
  uint8_t index = 0;
  Serial.print("[TSD20] Received: ");
  while ((millis() - start) < timeout)
  {
    if (LIDAR_SERIAL.available())
    {
      uint8_t byte = LIDAR_SERIAL.read();
      if (byte < 0x10) Serial.print("0");
      Serial.print((int)byte, HEX);
      Serial.print(" ");

      if (!headerFound)
      {
        if (byte == 0x5A)
        {
          buffer[0] = byte;
          index = 1;
          headerFound = true;
        }
      }
      else
      {
        buffer[index++] = byte;
        if (index >= expectedLen)
        {
          Serial.println();
          return true;
        }
      }
    }
  }
  Serial.println(" [TIMEOUT]");
  return false;
}

// Get distance measurement data
void readDistance()
{
  while (LIDAR_SERIAL.available() >= 4)
  {
    if (LIDAR_SERIAL.peek() == 0x5C)
    {
      lidarBuffer[0] = LIDAR_SERIAL.read();
      for (int i = 1; i < 4; i++)
      {
        lidarBuffer[i] = LIDAR_SERIAL.read();
      }

      uint8_t checksum = ~((uint8_t)(lidarBuffer[1] + lidarBuffer[2]));
      if (checksum == lidarBuffer[3])
      {
        uint16_t distance = lidarBuffer[1] | (lidarBuffer[2] << 8);
        if (distance != 65535)
        {
          Serial.print("[Treepod_V3 LiDAR] Distance: ");
          Serial.print(distance);
          Serial.print(" mm (");
          Serial.print(distance / 1000.0, 3);
          Serial.print(" m) | Delta: ");
        }
        else
        {
          Serial.print("[Treepod_V3 LiDAR] Out of range | Delta: ");
        }
        static uint32_t last = millis();
        uint32_t now = millis();
        Serial.print(now - last);
        Serial.println(" ms");
        last = now;
      }
      else
      {
        Serial.println("[TSD20] Checksum error");
      }
    }
    else
    {
      // Discard misaligned byte
      LIDAR_SERIAL.read();
    }
  }
}

// Get software version
void getVersion()
{
  Serial.println("[TSD20] Requesting Software Version...");
  uint8_t cmd[6] = {0x5A, 0x16, 0x02, 0x16, 0x16, 0x00};
  cmd[5] = calcChecksum(cmd, 5);
  sendCommand(cmd, 6);

  uint8_t response[6];
  if (readResponse(response, 6))
  {
    if (response[1] == 0x96)
    {
      uint8_t major = response[4];
      uint8_t minor = response[3];
      Serial.print(">> TSD20 Firmware Version: V");
      Serial.print((int)major);
      Serial.print(".");
      Serial.println((int)minor);
    }
    else
    {
      Serial.println("[TSD20] Unexpected version response");
    }
  }
}

// Get serial number
void getSerialNumber()
{
  Serial.println("[TSD20] Requesting Serial Number...");
  uint8_t cmd[8] = {0x5A, 0x0D, 0x04, 0x0D, 0x0D, 0x0D, 0x0D, 0xBA};
  cmd[7] = calcChecksum(cmd, 7);
  sendCommand(cmd, 8);

  uint8_t response[9];
  if (readResponse(response, 9))
  {
    if (response[1] == 0x8D)
    {
      uint32_t sn = 0;
      for (int i = 0; i < 4; i++)
      {
        sn |= response[3 + i] << (i * 8);
      }
      Serial.print(">> TSD20 Serial Number: S");
      Serial.println(sn);
    }
    else
    {
      Serial.println("[TSD20] Unexpected serial number response");
    }
  }
}

void startRanging()
{
  Serial.println("[TSD20] Starting distance measurement...");
  uint8_t cmd[6] = {0x5A, 0x0A, 0x02, 0x02, 0x00, 0x00};
  cmd[5] = calcChecksum(cmd, 5);
  sendCommand(cmd, 6);

  uint8_t response[6];
  if (readResponse(response, 6))
  {
    if (response[1] == 0x8A)
    {
      Serial.println(">> TSD20 Ranging started successfully.");
    }
  }
}

void setup()
{
  Serial.begin(115200);
  delay(1000);

  Serial.println();
  Serial.println("==========================================");
  Serial.println(" Treepod_V3 - TSD20 LiDAR Test");
  Serial.println(" ESP32-S3 RX=GPIO42, TX=GPIO41, Baud=460800");
  Serial.println("==========================================");

  LIDAR_SERIAL.begin(460800, SERIAL_8N1, RX_PIN, TX_PIN);

  delay(500);
  getVersion();
  delay(300);
  getSerialNumber();
  delay(300);
  startRanging();
  delay(300);

  Serial.println(">> Reading distance stream...");
}

void loop()
{
  readDistance();
}

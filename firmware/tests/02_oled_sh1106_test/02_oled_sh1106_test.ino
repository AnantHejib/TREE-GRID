/*
 * Treepod_V3 Hardware Test 02: SH1106 1.3" I2C OLED Display
 *
 * Board: ESP32-S3 (Autables ESP32-S3 CAM N16R8)
 * Display: 1.3" 128x64 OLED (Driver: SH1106, Address: 0x3C)
 * Pins:
 *   ESP32 SDA (GPIO 20) -> OLED SDA
 *   ESP32 SCL (GPIO 21) -> OLED SCL
 *   Power: 3.3V & GND
 */

#include <Arduino.h>
#include <Wire.h>
#include <Adafruit_GFX.h>
#include <Adafruit_SH110X.h>

#define SDA_PIN 20
#define SCL_PIN 21

#define SCREEN_WIDTH 128
#define SCREEN_HEIGHT 64
#define OLED_ADDR 0x3C
#define OLED_RESET -1

Adafruit_SH1106G display(SCREEN_WIDTH, SCREEN_HEIGHT, &Wire, OLED_RESET);

void setup()
{
  Serial.begin(115200);
  delay(1000);

  Serial.println();
  Serial.println("==========================================");
  Serial.println(" Treepod_V3 - SH1106 1.3\" OLED Test");
  Serial.println(" ESP32-S3 SDA=GPIO20, SCL=GPIO21, Addr=0x3C");
  Serial.println("==========================================");

  Wire.begin(SDA_PIN, SCL_PIN);
  Wire.setClock(400000); // 400kHz fast I2C

  if (!display.begin(OLED_ADDR, true))
  {
    Serial.println("[ERROR] SH1106 OLED initialization FAILED!");
    Serial.println("Check wiring: SDA->GPIO20, SCL->GPIO21, VCC->3.3V, GND->GND");
    while (1) { delay(500); }
  }

  Serial.println(">> SH1106 OLED initialized successfully!");

  display.clearDisplay();

  // Outer border with rounded look
  display.drawRoundRect(0, 0, 128, 64, 3, SH110X_WHITE);

  // Title header bar
  display.fillRect(0, 0, 128, 14, SH110X_WHITE);
  display.setTextColor(SH110X_BLACK, SH110X_WHITE);
  display.setTextSize(1);
  display.setCursor(24, 3);
  display.print("TREEPOD V3");

  // Content lines
  display.setTextColor(SH110X_WHITE);
  display.setCursor(8, 20);
  display.print("Display : SH1106 OK");

  display.setCursor(8, 32);
  display.print("I2C Bus : 0x3C (400k)");

  display.setCursor(8, 44);
  display.print("SDA:20  | SCL:21");

  // Battery bar indicator at bottom
  display.drawRect(8, 55, 30, 6, SH110X_WHITE);
  display.fillRect(10, 56, 20, 4, SH110X_WHITE);
  display.drawFastVLine(38, 56, 4, SH110X_WHITE); // positive terminal

  display.setCursor(44, 55);
  display.print("STATUS: READY");

  display.display();
  Serial.println(">> Test pattern rendered on OLED screen.");
}

void loop()
{
  static uint32_t counter = 0;
  static uint32_t lastTick = 0;

  if (millis() - lastTick >= 1000)
  {
    lastTick = millis();
    counter++;

    // Update bottom status with heartbeat counter
    display.fillRect(95, 44, 30, 8, SH110X_BLACK);
    display.setTextColor(SH110X_WHITE);
    display.setCursor(95, 44);
    display.print("#");
    display.print(counter);
    display.display();
  }
}

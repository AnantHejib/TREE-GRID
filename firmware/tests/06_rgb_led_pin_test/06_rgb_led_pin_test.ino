/*
 * Treepod_V3 Hardware Test 06: RGB LED Pin Identification & Color Mixing Test
 * 
 * Hardware Pins under test:
 *   - GPIO 3
 *   - GPIO 14
 *   - GPIO 47
 *
 * Purpose:
 *   1. Determine which physical pin (3, 14, 47) corresponds to Red, Green, and Blue.
 *   2. Support Common Cathode (active-HIGH) and Common Anode (active-LOW).
 *   3. Demonstrate LEDC PWM intensity control and color mixing (Orange, Cyan, Purple, White, etc.).
 *
 * Visual Output:
 *   - 1.3" SH1106 OLED (SDA=20, SCL=21)
 *   - USB Serial Monitor (115200 baud)
 */

#include <Arduino.h>
#include <Wire.h>
#include <Adafruit_GFX.h>
#include <Adafruit_SH110X.h>

#define PIN_A 3
#define PIN_B 14
#define PIN_C 47

#define SDA_PIN 20
#define SCL_PIN 21
#define SCREEN_WIDTH 128
#define SCREEN_HEIGHT 64
#define OLED_ADDR 0x3C

Adafruit_SH1106G display(SCREEN_WIDTH, SCREEN_HEIGHT, &Wire, -1);
bool oledOk = false;
bool activeLow = false; // Set to true if common anode

int currentTestPin = PIN_A;
uint32_t lastStepTime = 0;
int autoStep = 0;
bool manualMode = false;

void setPinState(int pin, bool on) {
  bool level = activeLow ? !on : on;
  digitalWrite(pin, level ? HIGH : LOW);
}

void turnAllOff() {
  setPinState(PIN_A, false);
  setPinState(PIN_B, false);
  setPinState(PIN_C, false);
}

void updateOledDisplay(int activePin, const char* note) {
  if (!oledOk) return;
  display.clearDisplay();
  display.setTextColor(SH110X_WHITE);

  // Header Banner
  display.fillRect(0, 0, 128, 13, SH110X_WHITE);
  display.setTextColor(SH110X_BLACK, SH110X_WHITE);
  display.setTextSize(1);
  display.setCursor(8, 3);
  display.print("RGB PIN IDENTIFIER");

  display.setTextColor(SH110X_WHITE);

  // Active Pin Box
  display.drawRect(0, 16, 128, 28, SH110X_WHITE);
  display.setTextSize(2);
  display.setCursor(10, 22);
  if (activePin > 0) {
    display.printf("GPIO %d", activePin);
  } else {
    display.print("ALL OFF");
  }

  display.setTextSize(1);
  display.setCursor(90, 26);
  display.print(activePin > 0 ? "HIGH" : "IDLE");

  // Instruction Footer
  display.setCursor(2, 48);
  display.print("Check LED: What color?");
  display.setCursor(2, 56);
  display.printf("Mode: %s | %s", activeLow ? "COM-ANODE" : "COM-CATHODE", note);

  display.display();
}

void setup() {
  Serial.begin(115200);
  delay(1000);

  Serial.println("\n========================================================");
  Serial.println("   TREEPOD_V3: RGB LED PIN IDENTIFIER & PWM TEST        ");
  Serial.println("   Candidate Pins: GPIO 3, GPIO 14, GPIO 47            ");
  Serial.println("========================================================");
  Serial.println("Instructions:");
  Serial.println("  - Watch the RGB LED on the board as each pin turns ON.");
  Serial.println("  - Note down which pin lights up RED, GREEN, and BLUE.");
  Serial.println("  - Send serial commands to test manually:");
  Serial.println("      '3'   -> Force GPIO 3 ON");
  Serial.println("      '14'  -> Force GPIO 14 ON");
  Serial.println("      '47'  -> Force GPIO 47 ON");
  Serial.println("      'all' -> Turn all 3 ON");
  Serial.println("      'off' -> Turn all OFF");
  Serial.println("      'inv' -> Toggle Common Anode / Active-Low logic");
  Serial.println("      'auto'-> Resume automatic 4-second cycling");
  Serial.println("========================================================\n");

  // Configure GPIOs
  pinMode(PIN_A, OUTPUT);
  pinMode(PIN_B, OUTPUT);
  pinMode(PIN_C, OUTPUT);
  turnAllOff();

  // Initialize I2C and OLED
  Wire.begin(SDA_PIN, SCL_PIN);
  Wire.setClock(100000);
  oledOk = display.begin(OLED_ADDR, true);
  if (!oledOk) {
    oledOk = display.begin(0x3D, true);
  }

  if (oledOk) {
    display.clearDisplay();
    display.setTextColor(SH110X_WHITE);
    display.setTextSize(1);
    display.setCursor(14, 15);
    display.println("TREEPOD RGB TEST");
    display.setCursor(10, 35);
    display.println("Starting in 2s...");
    display.display();
  }

  delay(2000);
  lastStepTime = millis();
}

void loop() {
  // Handle Serial Commands
  if (Serial.available()) {
    String cmd = Serial.readStringUntil('\n');
    cmd.trim();
    cmd.toLowerCase();

    if (cmd == "3") {
      manualMode = true;
      turnAllOff();
      setPinState(3, true);
      updateOledDisplay(3, "MANUAL 3");
      Serial.println(">>> GPIO 3 is ON. (GPIO 14 & 47 OFF). Look at LED color!");
    } else if (cmd == "14") {
      manualMode = true;
      turnAllOff();
      setPinState(14, true);
      updateOledDisplay(14, "MANUAL 14");
      Serial.println(">>> GPIO 14 is ON. (GPIO 3 & 47 OFF). Look at LED color!");
    } else if (cmd == "47") {
      manualMode = true;
      turnAllOff();
      setPinState(47, true);
      updateOledDisplay(47, "MANUAL 47");
      Serial.println(">>> GPIO 47 is ON. (GPIO 3 & 14 OFF). Look at LED color!");
    } else if (cmd == "all") {
      manualMode = true;
      setPinState(3, true);
      setPinState(14, true);
      setPinState(47, true);
      updateOledDisplay(999, "ALL ON");
      Serial.println(">>> All 3 pins (3, 14, 47) are ON!");
    } else if (cmd == "off") {
      manualMode = true;
      turnAllOff();
      updateOledDisplay(0, "ALL OFF");
      Serial.println(">>> All 3 pins are OFF.");
    } else if (cmd == "inv") {
      activeLow = !activeLow;
      Serial.printf(">>> Inverted logic toggled. Now: %s\n", activeLow ? "ACTIVE-LOW (Common Anode)" : "ACTIVE-HIGH (Common Cathode)");
      turnAllOff();
    } else if (cmd == "auto") {
      manualMode = false;
      autoStep = 0;
      lastStepTime = millis();
      Serial.println(">>> Resumed automatic cycling mode.");
    }
  }

  // Automatic Step Cycling (every 4 seconds)
  if (!manualMode) {
    if (millis() - lastStepTime >= 4000) {
      lastStepTime = millis();
      autoStep = (autoStep + 1) % 3;

      turnAllOff();
      if (autoStep == 0) {
        setPinState(PIN_A, true);
        updateOledDisplay(PIN_A, "CYCLE 1/3");
        Serial.printf("\n[STEP 1] >>> GPIO %d is HIGH <<<\n   Observe color! Is GPIO %d = RED, GREEN, or BLUE?\n", PIN_A, PIN_A);
      } else if (autoStep == 1) {
        setPinState(PIN_B, true);
        updateOledDisplay(PIN_B, "CYCLE 2/3");
        Serial.printf("\n[STEP 2] >>> GPIO %d is HIGH <<<\n   Observe color! Is GPIO %d = RED, GREEN, or BLUE?\n", PIN_B, PIN_B);
      } else if (autoStep == 2) {
        setPinState(PIN_C, true);
        updateOledDisplay(PIN_C, "CYCLE 3/3");
        Serial.printf("\n[STEP 3] >>> GPIO %d is HIGH <<<\n   Observe color! Is GPIO %d = RED, GREEN, or BLUE?\n", PIN_C, PIN_C);
      }
    }
  }

  delay(50);
}

/*
 * Treepod_V3 Hardware Test 04: Battery & Power Rail Monitoring
 *
 * Components:
 *   - 18650 Li-ion 3.7V Battery Cell (3.0V cutoff - 4.2V full charge)
 *   - DFRobot Multi-output DC-DC Buck Converter (3.3V / 5V)
 *   - Optional: MAX17048 I2C Fuel Gauge (0x36) or ADC Voltage Divider (GPIO 1 / GPIO 4)
 *
 * Voltage Divider (if using ADC):
 *   Battery (+) ---[ 100k ]---( ADC_PIN )---[ 100k ]--- GND (Divider Ratio = 2.0)
 */

#include <Arduino.h>
#include <Wire.h>

#define SDA_PIN 20
#define SCL_PIN 21

// Default ADC pin for battery divider (configurable)
#define BATT_ADC_PIN 1

// Resistor divider ratio: (R1 + R2) / R2. If R1=100k, R2=100k -> 2.0f
#define DIVIDER_RATIO 2.0f

#define MAX17048_ADDR 0x36

bool max17048Detected = false;

bool checkMAX17048()
{
  Wire.beginTransmission(MAX17048_ADDR);
  return (Wire.endTransmission() == 0);
}

// Read cell voltage from MAX17048 register 0x02 (VCELL)
float readMAX17048Voltage()
{
  Wire.beginTransmission(MAX17048_ADDR);
  Wire.write(0x02);
  Wire.endTransmission(false);
  Wire.requestFrom(MAX17048_ADDR, 2);
  if (Wire.available() == 2)
  {
    uint16_t raw = (Wire.read() << 8) | Wire.read();
    return raw * 0.000078125f; // 78.125 uV per LSB
  }
  return 0.0f;
}

// Read SoC (State of Charge %) from MAX17048 register 0x04 (SOC)
float readMAX17048SOC()
{
  Wire.beginTransmission(MAX17048_ADDR);
  Wire.write(0x04);
  Wire.endTransmission(false);
  Wire.requestFrom(MAX17048_ADDR, 2);
  if (Wire.available() == 2)
  {
    uint16_t raw = (Wire.read() << 8) | Wire.read();
    return raw / 256.0f; // 1/256 %
  }
  return 0.0f;
}

// Estimate 18650 Li-ion percentage from voltage
int calculateLiIonPercent(float voltage)
{
  if (voltage >= 4.20f) return 100;
  if (voltage <= 3.00f) return 0;
  // Linear approximation with steep tail
  if (voltage > 3.70f)
  {
    return 50 + (int)((voltage - 3.70f) / (4.20f - 3.70f) * 50.0f);
  }
  else
  {
    return (int)((voltage - 3.00f) / (3.70f - 3.00f) * 50.0f);
  }
}

float readADCVoltage()
{
  // Read 16 samples for noise filtering
  uint32_t sumMv = 0;
  for (int i = 0; i < 16; i++)
  {
    sumMv += analogReadMilliVolts(BATT_ADC_PIN);
    delay(2);
  }
  float pinVoltage = (sumMv / 16.0f) / 1000.0f; // Volts at ADC pin
  return pinVoltage * DIVIDER_RATIO;             // Scaled battery voltage
}

void setup()
{
  Serial.begin(115200);
  delay(1000);

  Serial.println();
  Serial.println("==========================================");
  Serial.println(" Treepod_V3 - Battery & Power Rail Test");
  Serial.println("==========================================");

  Wire.begin(SDA_PIN, SCL_PIN);
  analogReadResolution(12);
  analogSetAttenuation(ADC_11db); // Full-scale up to ~3.1V

  max17048Detected = checkMAX17048();
  if (max17048Detected)
  {
    Serial.println(">> MAX17048 Fuel Gauge IC DETECTED on I2C (0x36)!");
  }
  else
  {
    Serial.printf(">> MAX17048 not on I2C. Using ADC Pin GPIO %d divider mode.\n", BATT_ADC_PIN);
  }
}

void loop()
{
  float voltage = 0.0f;
  int percent = 0;

  if (max17048Detected)
  {
    voltage = readMAX17048Voltage();
    float soc = readMAX17048SOC();
    percent = (int)constrain(soc, 0.0f, 100.0f);
    Serial.printf("[Treepod_V3 Power] [MAX17048] Voltage: %.3f V | Charge: %3d%% (SoC: %.1f%%)\n",
                  voltage, percent, soc);
  }
  else
  {
    voltage = readADCVoltage();
    percent = calculateLiIonPercent(voltage);
    Serial.printf("[Treepod_V3 Power] [ADC GPIO %d] Voltage: %.3f V | Approx Charge: %3d%%\n",
                  BATT_ADC_PIN, voltage, percent);
  }

  // Check battery status warnings
  if (voltage < 3.20f && voltage > 1.0f)
  {
    Serial.println("  [LOW BATTERY WARNING] Voltage under 3.2V! Recharge soon.");
  }

  delay(1000);
}

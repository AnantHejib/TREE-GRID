"""
Treepod_V3 Serial Monitor
Reads live telemetry and status from ESP32-S3 on COM9
"""

import sys
import time
import serial
import serial.tools.list_ports

def find_esp_port():
    ports = serial.tools.list_ports.comports()
    for p in ports:
        if "CH343" in p.description or "1A86" in p.hwid or p.device == "COM9":
            return p.device
    return "COM9"

def main():
    port = sys.argv[1] if len(sys.argv) > 1 else find_esp_port()
    baud = int(sys.argv[2]) if len(sys.argv) > 2 else 115200

    print(f"==================================================")
    print(f" Treepod_V3 Interactive Serial Console")
    print(f" Port: {port} | Baud: {baud}")
    print(f" Hotkeys:")
    print(f"   [o] Toggle OLED Driver (SSD1306 0.96\" <-> SH1106 1.3\")")
    print(f"   [c] Calibrate IMU (keep device flat)")
    print(f"   [r] Take Telemetry Snapshot")
    print(f"   [Ctrl+C] Disconnect")
    print(f"==================================================")

    try:
        ser = serial.Serial(port, baud, timeout=0.05)
    except Exception as e:
        print(f"[ERROR] Could not open {port}: {e}")
        return

    # Try importing msvcrt for non-blocking Windows keyboard input
    try:
        import msvcrt
        has_kb = True
    except ImportError:
        has_kb = False

    try:
        while True:
            if ser.in_waiting:
                line = ser.readline().decode('utf-8', errors='replace').rstrip()
                if line:
                    timestamp = time.strftime("%H:%M:%S")
                    print(f"[{timestamp}] {line}")
            if has_kb and msvcrt.kbhit():
                ch = msvcrt.getch().decode('utf-8', errors='ignore')
                if ch:
                    ser.write(ch.encode('utf-8'))
            time.sleep(0.01)
    except KeyboardInterrupt:
        print("\nDisconnected.")
    finally:
        ser.close()

if __name__ == "__main__":
    main()

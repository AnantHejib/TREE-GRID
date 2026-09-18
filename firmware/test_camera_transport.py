"""One-shot TreePod camera transport diagnostic for the CH343 serial port."""

from __future__ import annotations

import argparse
import re
import time
from pathlib import Path

import serial


START = b"===TREEPOD_IMG_START"
END = b"===TREEPOD_IMG_END==="


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("port", nargs="?", default="COM9")
    parser.add_argument("--baud", type=int, default=115200)
    parser.add_argument("--timeout", type=float, default=20.0)
    parser.add_argument("--settle", type=float, default=3.0)
    parser.add_argument("--output", type=Path)
    args = parser.parse_args()

    with serial.Serial(args.port, args.baud, timeout=0.1, write_timeout=2) as port:
        # Opening a USB serial port can reset the ESP32. Wait for setup() to
        # finish so the capture command is not discarded by the bootloader.
        time.sleep(args.settle)
        port.reset_input_buffer()
        port.write(b'{"cmd":"capture","measurement_id":"transport_test"}\n')
        port.flush()

        started = time.monotonic()
        received = bytearray()
        expected = None
        while time.monotonic() - started < args.timeout:
            chunk = port.read(port.in_waiting or 1)
            if chunk:
                received.extend(chunk)
                start_at = received.find(START)
                if start_at >= 0 and expected is None:
                    line_end = received.find(b"\n", start_at)
                    if line_end >= 0:
                        match = re.search(rb"len=(\d+)", received[start_at:line_end])
                        expected = int(match.group(1)) if match else 0
                if received.find(END) >= 0:
                    elapsed = time.monotonic() - started
                    soi = received.find(b"\xff\xd8\xff")
                    eoi = received.find(b"\xff\xd9", soi + 3) if soi >= 0 else -1
                    jpeg_size = eoi + 2 - soi if eoi >= 0 else 0
                    if args.output and jpeg_size > 0:
                        args.output.write_bytes(received[soi : eoi + 2])
                    print(
                        f"PASS elapsed={elapsed:.2f}s expected={expected} "
                        f"jpeg={jpeg_size} total={len(received)}"
                    )
                    return 0 if jpeg_size >= 200 and (not expected or jpeg_size == expected) else 2

        printable = bytes(received[-1000:]).decode("utf-8", errors="replace")
        print(
            f"FAIL timeout={args.timeout:.1f}s expected={expected} "
            f"received={len(received)} tail={printable!r}"
        )
        return 1


if __name__ == "__main__":
    raise SystemExit(main())

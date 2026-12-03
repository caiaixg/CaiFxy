#!/usr/bin/env python3
"""Generate a simple launcher icon without external dependencies."""
import math
import os
import struct
import sys
import zlib

W = H = 72
BG = (27, 102, 184, 255)
FG = (255, 255, 255, 255)
CLEAR = (0, 0, 0, 0)


def pixel(x, y):
    dx = max(4 - x, 0, x - (W - 5))
    dy = max(4 - y, 0, y - (H - 5))
    if dx * dx + dy * dy > 12 * 12:
        return CLEAR
    d = math.hypot(x - 36, y - 44)
    arc = y <= 44 and any(abs(d - r) <= 2.0 for r in (9, 17, 25))
    dot = math.hypot(x - 36, y - 52) <= 4.0
    return FG if (arc or dot) else BG


def chunk(tag, data):
    return (struct.pack(">I", len(data)) + tag + data
            + struct.pack(">I", zlib.crc32(tag + data) & 0xffffffff))


def main():
    root = sys.argv[1] if len(sys.argv) > 1 else "."
    target_dir = os.path.join(root, "res", "drawable")
    os.makedirs(target_dir, exist_ok=True)
    rows = []
    for y in range(H):
        row = bytearray()
        for x in range(W):
            row.extend(pixel(x, y))
        rows.append(b"\x00" + bytes(row))
    raw = b"".join(rows)
    png = (b"\x89PNG\r\n\x1a\n"
           + chunk(b"IHDR", struct.pack(">IIBBBBB", W, H, 8, 6, 0, 0, 0))
           + chunk(b"IDAT", zlib.compress(raw, 9))
           + chunk(b"IEND", b""))
    with open(os.path.join(target_dir, "ic_launcher.png"), "wb") as f:
        f.write(png)
    print("icon written")


if __name__ == "__main__":
    main()

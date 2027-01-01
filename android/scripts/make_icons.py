#!/usr/bin/env python3
"""Genere les icones PNG de Laver Store (sans dependance externe)."""
import os
import struct
import zlib

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
SIZES = {"mdpi": 48, "hdpi": 72, "xhdpi": 96, "xxhdpi": 144, "xxxhdpi": 192}


def write_png(path, w, h, rows):
    raw = b"".join(b"\x00" + bytes(c for px in row for c in px) for row in rows)

    def chunk(tag, data):
        return (struct.pack(">I", len(data)) + tag + data
                + struct.pack(">I", zlib.crc32(tag + data) & 0xFFFFFFFF))

    png = (b"\x89PNG\r\n\x1a\n"
           + chunk(b"IHDR", struct.pack(">IIBBBBB", w, h, 8, 6, 0, 0, 0))
           + chunk(b"IDAT", zlib.compress(raw, 9))
           + chunk(b"IEND", b""))
    os.makedirs(os.path.dirname(path), exist_ok=True)
    with open(path, "wb") as f:
        f.write(png)


def rrect(u, v, x0, y0, x1, y1, r):
    if u < x0 or u > x1 or v < y0 or v > y1:
        return False
    cx = min(max(u, x0 + r), x1 - r)
    cy = min(max(v, y0 + r), y1 - r)
    return (u - cx) ** 2 + (v - cy) ** 2 <= r * r


def sample(u, v):
    """Retourne (r,g,b,a) pour un point normalise."""
    # fond arrondi
    if not rrect(u, v, 0.03, 0.03, 0.97, 0.97, 0.22):
        return (0, 0, 0, 0)
    t = min(1.0, max(0.0, (u + v) * 0.5))
    r = int(91 + (139 - 91) * t)
    g = int(140 + (92 - 140) * t)
    b = int(255 + (246 - 255) * t)
    # reflet en haut a gauche
    d = ((u - 0.25) ** 2 + (v - 0.2) ** 2) ** 0.5
    hi = max(0.0, 1.0 - d / 0.55) * 0.25
    r = min(255, int(r + (255 - r) * hi))
    g = min(255, int(g + (255 - g) * hi))
    b = min(255, int(b + (255 - b) * hi))

    white = False
    # hampe de la fleche
    if 0.435 <= u <= 0.565 and 0.19 <= v <= 0.53:
        white = True
    # pointe de la fleche
    if 0.52 <= v <= 0.76:
        half = 0.20 * (0.76 - v) / 0.24
        if abs(u - 0.5) <= half:
            white = True
    # bac de reception
    if rrect(u, v, 0.235, 0.80, 0.765, 0.885, 0.042):
        white = True
    if white:
        return (255, 255, 255, 255)
    return (r, g, b, 255)


def render(size, ss=4):
    rows = []
    for y in range(size):
        row = []
        for x in range(size):
            ar = ag = ab = aa = 0
            for sy in range(ss):
                for sx in range(ss):
                    u = (x + (sx + 0.5) / ss) / size
                    v = (y + (sy + 0.5) / ss) / size
                    r, g, b, a = sample(u, v)
                    ar += r * a
                    ag += g * a
                    ab += b * a
                    aa += a
            n = ss * ss
            if aa == 0:
                row.append((0, 0, 0, 0))
            else:
                row.append((ar // aa, ag // aa, ab // aa, aa // n))
        rows.append(row)
    return rows


def main():
    for density, size in SIZES.items():
        path = os.path.join(ROOT, "res", "mipmap-" + density, "ic_launcher.png")
        write_png(path, size, size, render(size))
        print("OK", path, size)


if __name__ == "__main__":
    main()

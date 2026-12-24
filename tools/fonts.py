#!/usr/bin/env python3
"""Caratteri della mappa (Noto Sans, OFL): latino, greco e cirillico veri; per il resto file vuoti validi, così un nome
in un altro alfabeto non blocca le etichette vicine."""
import urllib.request
from pathlib import Path

SRC = "https://raw.githubusercontent.com/protomaps/basemaps-assets/main/fonts"
OUT = Path(__file__).resolve().parent.parent / "app/src/main/assets/fonts"
VERI = {0, 256, 512, 768, 1024, 7680, 7936, 8192}


def campo(n, b):
    return bytes([n << 3 | 2, len(b)]) + b


for nome in ("Regular", "Medium", "Italic"):
    d = OUT / f"NotoSans{nome}"
    d.mkdir(parents=True, exist_ok=True)
    for a in range(0, 65536, 256):
        r = f"{a}-{a + 255}"
        f = d / f"{r}.pbf"
        if a in VERI:
            if not f.exists():
                f.write_bytes(urllib.request.urlopen(f"{SRC}/Noto%20Sans%20{nome}/{r}.pbf").read())
        else:
            f.write_bytes(campo(1, campo(1, f"NotoSans{nome}".encode()) + campo(2, r.encode())))

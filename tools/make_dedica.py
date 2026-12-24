#!/usr/bin/env python3
"""Crea il GPX con la dedica. Il testo si legge da un file (o da - per l'input standard) e non va nel repository.

    python3 tools/make_dedica.py --titolo "Per te" --firma "N." testo.txt > ~/dedica.gpx
"""
import argparse, sys
from xml.sax.saxutils import escape

a = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
a.add_argument("testo")
a.add_argument("--titolo", default="")
a.add_argument("--firma", default="")
a = a.parse_args()
text = (sys.stdin.buffer if a.testo == "-" else open(a.testo, "rb")).read().decode("utf-8").strip()
sys.stdout.buffer.write(f"""<?xml version="1.0" encoding="UTF-8"?>
<gpx version="1.1" creator="Gîu" xmlns="http://www.topografix.com/GPX/1/1" xmlns:giu="https://nicoborghi.github.io/giu-map/gpx/1">
<metadata><name>Gîu</name></metadata>
<extensions><giu:dedica><giu:titolo>{escape(a.titolo)}</giu:titolo><giu:testo>{escape(text)}</giu:testo><giu:firma>{escape(a.firma)}</giu:firma></giu:dedica></extensions>
</gpx>
""".encode())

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
<gpx version="1.1" creator="Crêuza" xmlns="http://www.topografix.com/GPX/1/1" xmlns:creuza="https://nicoborghi.github.io/creuza-map/gpx/1">
<metadata><name>Crêuza</name></metadata>
<extensions><creuza:dedica><creuza:titolo>{escape(a.titolo)}</creuza:titolo><creuza:testo>{escape(text)}</creuza:testo><creuza:firma>{escape(a.firma)}</creuza:firma></creuza:dedica></extensions>
</gpx>
""".encode())

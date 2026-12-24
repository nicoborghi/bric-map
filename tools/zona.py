#!/usr/bin/env python3
"""Prepara una zona qualsiasi del mondo da fonti pubbliche: OSM da Geofabrik, quote Copernicus (TINITALY in Italia).

Uso:  BRIC_DATA=<cartella dati> python tools/zona.py <id> <nome> <ovest,sud,est,nord> <estratto Geofabrik>...
Es.:  python tools/zona.py villach "Villach e dintorni" 13.3,46.35,14.3,46.85 europe/austria europe/slovenia europe/italy/nord-est
Servono tutti gli estratti che la zona tocca: quelli dei Paesi oltre confine danno i sentieri di là.
"""
import os, re, subprocess, sys
from pathlib import Path

DATA = Path(os.environ["BRIC_DATA"])


def main():
    if len(sys.argv) < 5:
        raise SystemExit(__doc__)
    rid, nome, bbox, *fonti = sys.argv[1:]
    if not re.fullmatch(r"[a-z0-9-]+", rid):
        raise SystemExit("id: solo minuscole, cifre e trattini")
    w, s, e, n = map(float, bbox.split(","))
    if not (-180 <= w < e <= 180 and -60 <= s < n <= 75):
        raise SystemExit("riquadro: ovest,sud,est,nord in gradi")
    if (e - w) * (n - s) > 6:
        raise SystemExit("riquadro troppo grande: al massimo 6 gradi quadrati")
    osm = DATA / "work" / rid / "osm"
    osm.mkdir(parents=True, exist_ok=True)
    for x in fonti:
        f = osm / (x.replace("/", "-") + ".osm.pbf")
        if not f.exists():
            subprocess.run(["curl", "-fL", "--retry", "3", "-sS", "-o", f"{f}.part", f"https://download.geofabrik.de/{x}-latest.osm.pbf"], check=True)
            os.rename(f"{f}.part", f)
    subprocess.run([sys.executable, Path(__file__).parent / "build_map.py"], check=True, env={
        **os.environ, "BRIC_REGION": rid, "BRIC_REGION_NAME": nome, "BRIC_BBOX": bbox, "BRIC_OSM": str(osm), "BRIC_COPERNICUS": "1"})


if __name__ == "__main__":
    main()

#!/usr/bin/env python3
"""Prepara le 20 regioni italiane: contorni allargati di 6 km ed estratti OSM, poi le genera e scrive il catalogo.

Uso:  BRIC_DATA=<cartella dati> python tools/regioni.py [prepara] [genera [id...]] [catalogo]
La Liguria resta un rettangolo più ampio della regione (vedi build_map.py), perché da Genova si cammina anche oltre confine.
"""
import hashlib, json, os, struct, subprocess, sys, zlib
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path

DATA = Path(os.environ["BRIC_DATA"])
HERE = Path(__file__).resolve().parent
AREE = DATA / "regioni"
# mappe pronte offerte dall'app: la Liguria è già dentro l'APK, il resto si scarica da OSM area per area
PUBBLICATE = ("emilia-romagna", "villach")
NOMI = {"Apulia": "Puglia", "Sicily": "Sicilia"}


def ident(n):
    return n.lower().replace("'", "-").replace(" ", "-")


def prepara():
    import shapely
    from shapely.ops import transform, unary_union
    AREE.mkdir(exist_ok=True)
    src = next((DATA / "ne").rglob("natural_earth_vector.gpkg"))
    prov = AREE / "province.geojson"
    prov.unlink(missing_ok=True)
    subprocess.run(["ogr2ogr", prov, src, "-sql", "select geom, region from ne_10m_admin_1_states_provinces where adm0_a3='ITA'"], check=True)
    by = {}
    for f in json.loads(prov.read_text())["features"]:
        by.setdefault(f["properties"]["region"], []).append(shapely.make_valid(shapely.geometry.shape(f["geometry"])))
    k = 0.74  # cos(42°): basta per un margine in km
    ext = []
    for reg, g in sorted(by.items()):
        name = NOMI.get(reg, reg)
        rid = ident(name)
        if rid == "liguria":
            continue
        a = transform(lambda x, y: (x * k, y), unary_union(g)).buffer(6 / 111.2).simplify(0.006)
        a = shapely.set_precision(transform(lambda x, y: (x / k, y), a), 0.001)
        polys = [shapely.Polygon(p.exterior) for p in (a.geoms if a.geom_type == "MultiPolygon" else [a]) if p.area > 0.001]
        geo = {"type": "MultiPolygon", "coordinates": [[[[round(x, 3), round(y, 3)] for x, y in p.exterior.coords]] for p in polys]}
        (AREE / f"{rid}.geojson").write_text(json.dumps({"type": "Feature", "properties": {"id": rid, "name": name}, "geometry": geo}, ensure_ascii=False))
        ext.append({"output": f"{rid}.osm.pbf", "output_format": "pbf", "multipolygon": geo["coordinates"]})
        print(rid, len(polys), "poligoni", sum(len(p.exterior.coords) for p in polys), "punti")
    # gli estratti OSM devono essere dello stesso giorno, altrimenti ai confini restano versioni doppie
    ita = DATA / "work" / "italia.osm.pbf"
    subprocess.run(["osmium", "merge", "--overwrite", *sorted((DATA / "osm").glob("*.osm.pbf")), "-o", ita], check=True)
    # una regione per volta: tutte insieme osmium supera i 54 GB di memoria
    for e in ext:
        cfg = AREE / "estratti.json"
        cfg.write_text(json.dumps({"directory": str(AREE), "extracts": [e]}))
        subprocess.run(["osmium", "extract", "--no-progress", "--overwrite", "-c", cfg, ita], check=True)
        print(e["output"], round((AREE / e["output"]).stat().st_size / 1e6), "MB", flush=True)


def genera(ids):
    # con quote mancanti build_map.py finirebbe senza errori, ma la zona avrebbe buchi nel rilievo
    attesi = {Path(x).name for x in (DATA / "dem" / "all.txt").read_text().split()}
    if mancanti := sorted(attesi - {p.name for p in (DATA / "dem").glob("*.zip")}):
        raise SystemExit(f"Mancano {len(mancanti)} ZIP TINITALY: {' '.join(mancanti)}")
    def one(rid):
        log = DATA / "work" / f"{rid}.log"
        with open(log, "w") as f:
            r = subprocess.run([sys.executable, HERE / "build_map.py"], env={**os.environ, "BRIC_REGION": rid}, stdout=f, stderr=subprocess.STDOUT)
        print(rid, "ok" if r.returncode == 0 else f"FALLITA, vedi {log}", flush=True)
        return r.returncode
    with ThreadPoolExecutor(int(os.environ.get("BRIC_PARALLELI", "3"))) as ex:
        if any(ex.map(one, ids or sorted(p.stem for p in AREE.glob("*.geojson") if p.stem != "province"))):
            raise SystemExit(1)


def verifica(p):
    """File integri e quote sotto i sentieri: se mancano tile TINITALY la zona nasce senza rilievo e senza errori."""
    import numpy as np
    d = DATA / "out" / p["id"]
    for f in p["files"]:
        b = (d / f["name"]).read_bytes()
        if len(b) != f["size"] or hashlib.sha256(b).hexdigest() != f["sha256"]:
            raise SystemExit(f"{f['name']}: non corrisponde al suo elenco")
    g, r = (d / f"{p['id']}.graph").read_bytes(), (d / f"{p['id']}.dem").read_bytes()
    n = struct.unpack("<4s9i3i", g[:52])[2]
    la, lo = np.frombuffer(g, "<i4", n, 52) / 1e7, np.frombuffer(g, "<i4", n, 52 + 4 * n) / 1e7
    _, _, w, h, B, nb, west, north, st, _ = struct.unpack("<4siiiiidddd", r[:56])
    off, base, bx = np.frombuffer(r, "<i4", nb + 1, 56), 56 + 4 * (nb + 1), -(-w // B)
    x, y = ((lo - west) / st).astype(int), ((north - la) / st).astype(int)
    key = np.where((x >= 0) & (x < w) & (y >= 0) & (y < h), (y // B) * bx + x // B, -1)
    order = np.argsort(key)
    ks, ok = key[order], 0
    for t in np.unique(ks):
        if t < 0 or off[t] == off[t + 1]:
            continue
        s = order[np.searchsorted(ks, t):np.searchsorted(ks, t, "right")]
        q = np.frombuffer(zlib.decompress(r[base + off[t]:base + off[t + 1]]), "<i2").reshape(B, B).astype(np.int32)
        q[:, 0] = np.cumsum(q[:, 0])
        ok += int((np.cumsum(q, 1).astype(np.int16)[y[s] % B, x[s] % B] != -32768).sum())
    return ok / n


def catalogo():
    packs = [json.loads(p.read_text()) for p in sorted((DATA / "out").glob("*/*.json"))]
    packs = sorted((p for p in packs if "files" in p), key=lambda p: p["name"])
    testo = json.dumps({"packs": [p for p in packs if p["id"] in PUBBLICATE]}, ensure_ascii=False)
    (DATA / "out" / "catalogo.json").write_text(testo)
    (HERE.parent / "app/src/main/assets/catalogo.json").write_text(testo)  # elenco iniziale, visibile anche senza rete
    povere = []
    for p in packs:
        q = verifica(p)
        print(f"{p['id']:24s} {sum(f['size'] for f in p['files']) / 1e6:6.0f} MB  quote {q:7.2%}")
        if q < 0.97:
            povere.append(p["id"])
    print("totale", round(sum(f["size"] for p in packs for f in p["files"]) / 1e9, 1), "GB")
    if povere:
        raise SystemExit("Quote mancanti sotto i sentieri: " + " ".join(povere))


if __name__ == "__main__":
    a = sys.argv[1:] or ["prepara", "genera", "catalogo"]
    if "prepara" in a:
        prepara()
    if "genera" in a:
        genera([x for x in a if x not in ("prepara", "genera", "catalogo")])
    if "catalogo" in a:
        catalogo()

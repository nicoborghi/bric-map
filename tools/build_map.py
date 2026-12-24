#!/usr/bin/env python3
"""Genera il pacchetto mappa offline di Bric da estratti OSM e TINITALY.

Uso:  BRIC_DATA=<cartella dati> python build_map.py [passi...]
Passi: extract dem graph poi contours tiles hillshade package (predefinito: tutti)
"""
import array, gzip, hashlib, json, math, os, struct, subprocess, sys, zlib
from collections import defaultdict
from pathlib import Path

import numpy as np

REGION = os.environ.get("BRIC_REGION", "liguria")
DATA = Path(os.environ["BRIC_DATA"])
# contorno preparato da regioni.py; senza contorno la zona è un rettangolo
AREA_FILE = DATA / "regioni" / f"{REGION}.geojson"
AREA = json.loads(AREA_FILE.read_text()) if AREA_FILE.exists() else None
REGION_NAME = AREA["properties"]["name"] if AREA else os.environ.get("BRIC_REGION_NAME", "Liguria e confini")
if AREA:
    _p = [c for poly in AREA["geometry"]["coordinates"] for c in poly[0]]
    BBOX = (math.floor(min(c[0] for c in _p) * 50) / 50, math.floor(min(c[1] for c in _p) * 50) / 50,
            math.ceil(max(c[0] for c in _p) * 50) / 50, math.ceil(max(c[1] for c in _p) * 50) / 50)
else:
    BBOX = tuple(float(x) for x in os.environ.get("BRIC_BBOX", "7.35,43.70,10.25,44.75").split(","))
WORK, OUT = DATA / "work" / REGION, DATA / "out" / REGION
HERE = Path(__file__).resolve().parent
VERSION = os.environ.get("BRIC_MAP_VERSION", "2026.12")


def run(*cmd):
    print("+", *[str(c) for c in cmd][:12], flush=True)
    subprocess.run([str(c) for c in cmd], check=True)


# ── Estratto OSM ──────────────────────────────────────────────
def extract():
    ready = DATA / "regioni" / f"{REGION}.osm.pbf"
    if AREA and ready.exists():
        (WORK / "region.osm.pbf").unlink(missing_ok=True)
        os.link(ready, WORK / "region.osm.pbf")
        run("osmium", "tags-filter", "--overwrite", WORK / "region.osm.pbf", "w/highway", "r/route=hiking,foot", "-o", WORK / "ways.osm.pbf")
        return
    parts = []
    jobs = []
    for src in sorted(Path(os.environ.get("BRIC_OSM", DATA / "osm")).glob("*.osm.pbf")):
        dst = WORK / f"clip-{src.name}"
        parts.append(dst)
        jobs.append(subprocess.Popen(["osmium", "extract", "--overwrite", "-b", ",".join(map(str, BBOX)), str(src), "-o", str(dst)]))
    if any(j.wait() for j in jobs):
        raise SystemExit("osmium extract fallito")
    run("osmium", "merge", "--overwrite", *parts, "-o", WORK / "region.osm.pbf")
    run("osmium", "tags-filter", "--overwrite", WORK / "region.osm.pbf", "w/highway", "r/route=hiking,foot", "-o", WORK / "ways.osm.pbf")


# ── Modello del terreno ───────────────────────────────────────
def copernicus():
    """Quote mondiali Copernicus GLO-30 (1 secondo d'arco) per le zone fuori dall'Italia; dove c'è, TINITALY sta sopra."""
    import urllib.error, urllib.request
    w, s, e, n = BBOX
    out, d = [], DATA / "copernicus"
    d.mkdir(exist_ok=True)
    for la in range(math.floor(s), math.ceil(n)):
        for lo in range(math.floor(w), math.ceil(e)):
            k = f"Copernicus_DSM_COG_10_{'NS'[la < 0]}{abs(la):02d}_00_{'EW'[lo < 0]}{abs(lo):03d}_00_DEM"
            f = d / f"{k}.tif"
            if not f.exists():
                try:
                    urllib.request.urlretrieve(f"https://copernicus-dem-30m.s3.amazonaws.com/{k}/{k}.tif", d / "parziale")
                except urllib.error.HTTPError as x:
                    if x.code != 404:
                        raise
                    print("solo mare:", k)
                    continue
                (d / "parziale").rename(f)
            out.append(f)
    return out


def dem():
    """Griglia a 1 secondo d'arco, passo verticale 0.5 m, blocchi 128x128 compressi."""
    import rasterio
    w, s, e, n = BBOX
    cop = copernicus() if os.environ.get("BRIC_COPERNICUS") else []
    tifs = []
    for z in sorted((DATA / "dem").glob("[ew]*_s10.zip")):
        tifs.append(f"/vsizip/{z}/" + next(n for n in __import__("zipfile").ZipFile(z).namelist() if n.endswith(".tif")))
    run("gdalbuildvrt", "-q", "-overwrite", WORK / "dem.vrt", *tifs)
    run("gdalwarp", "-q", "-overwrite", "-multi", "-wo", "NUM_THREADS=8", "-t_srs", "EPSG:4326", "-te", w, s, e, n,
        "-tr", 1 / 3600, 1 / 3600, "-r", "average", "-ot", "Float32", "-dstnodata", -9999, *(["-cutline", AREA_FILE] if AREA else []), *cop, WORK / "dem.vrt", WORK / "dem.tif")
    with rasterio.open(WORK / "dem.tif") as r:
        a = r.read(1)
    h, wd = a.shape
    q = np.where(a < -500, -32768, np.round(a * 2)).astype(np.int16)
    B = 128
    by, bx = math.ceil(h / B), math.ceil(wd / B)
    blobs = []
    for j in range(by):
        for i in range(bx):
            b = np.full((B, B), -32768, np.int16)
            part = q[j * B:(j + 1) * B, i * B:(i + 1) * B]
            b[:part.shape[0], :part.shape[1]] = part
            if (b == -32768).all():
                blobs.append(b"")
                continue
            d = b.copy().astype(np.int32)
            d[:, 1:] -= b[:, :-1]
            d[1:, 0] -= b[:-1, 0]
            blobs.append(zlib.compress(d.astype(np.int16).astype("<i2").tobytes(), 9))
    off = np.cumsum([0] + [len(b) for b in blobs]).astype("<i4")
    with open(OUT / f"{REGION}.dem", "wb") as f:
        f.write(struct.pack("<4siiiiidddd", b"CRZD", 1, wd, h, B, len(blobs), w, n, 1 / 3600, 0.5))
        f.write(off.tobytes())
        f.write(b"".join(blobs))
    print("dem", h, wd, os.path.getsize(OUT / f"{REGION}.dem") / 1e6, "MB")


# ── Grafo dei sentieri ────────────────────────────────────────
CLASS = {**dict.fromkeys(["path", "footway", "bridleway", "steps", "via_ferrata"], 0), "track": 1,
         **dict.fromkeys(["unclassified", "residential", "service", "living_street", "pedestrian", "cycleway", "road"], 2),
         **dict.fromkeys(["tertiary", "secondary", "primary", "tertiary_link", "secondary_link", "primary_link"], 3)}
SAC = {"hiking": 1, "mountain_hiking": 2, "demanding_mountain_hiking": 3, "alpine_hiking": 4,
       "demanding_alpine_hiking": 5, "difficult_alpine_hiking": 6}


def walkable(t):
    if t.get("highway") not in CLASS or t.get("area") == "yes":
        return False
    if t.get("foot") in ("no", "private"):
        return False
    return not (t.get("access") in ("no", "private") and t.get("foot") not in ("yes", "designated", "permissive"))


def graph():
    import osmium
    src = str(WORK / "ways.osm.pbf")
    routes = defaultdict(list)
    for r in osmium.FileProcessor(src, osmium.osm.RELATION):
        t = r.tags
        if t.get("route") in ("hiking", "foot"):
            entry = "\t".join((t.get(k) or "").replace("\t", " ").replace("\n", " ") for k in ("osmc:symbol", "ref", "name", "symbol"))
            for m in r.members:
                if m.type == "w":
                    routes[m.ref].append(entry)
    ways, use = [], defaultdict(int)
    for wy in osmium.FileProcessor(src, osmium.osm.NODE | osmium.osm.WAY).with_locations():
        if not wy.is_way() or not walkable(wy.tags):
            continue
        pts = [(n.ref, n.lat, n.lon) for n in wy.nodes if n.location.valid()]
        if len(pts) < 2:
            continue
        t = wy.tags
        flags = CLASS[t["highway"]]
        ways.append((wy.id, pts, flags, SAC.get(t.get("sac_scale"), 0), t.get("name") or t.get("ref") or ""))
        for p in pts:
            use[p[0]] += 1
        use[pts[0][0]] += 1
        use[pts[-1][0]] += 1
    strings, sidx = [], {}

    def intern(s):
        if not s:
            return -1
        if s not in sidx:
            sidx[s] = len(strings)
            strings.append(s)
        return sidx[s]

    nid, nlat, nlon = {}, [], []

    def node(p):
        if p[0] not in nid:
            nid[p[0]] = len(nlat)
            nlat.append(p[1])
            nlon.append(p[2])
        return nid[p[0]]

    E = {k: [] for k in ("a", "b", "len", "cls", "sac", "sym", "name")}
    pstart, plat, plon = [0], array.array("d"), array.array("d")
    feats = open(WORK / "trails.geojson", "w")
    feats.write('{"type":"FeatureCollection","features":[\n')
    first = True
    for wid, pts, cls, sac, name in ways:
        rel = sorted(set(routes.get(wid, [])), key=lambda s: (s.startswith("\t"), s))[:6]
        sym, nm = intern("\n".join(rel)), intern(name)
        if rel:
            best = rel[0].split("\t")
            f = {"type": "Feature", "properties": {"sym": best[0], "ref": best[1]},
                 "geometry": {"type": "LineString", "coordinates": [[round(p[2], 6), round(p[1], 6)] for p in pts]}}
            feats.write(("" if first else ",\n") + json.dumps(f))
            first = False
        st = 0
        for i in range(1, len(pts)):
            if use[pts[i][0]] > 1 or i == len(pts) - 1:
                seg = pts[st:i + 1]
                st = i
                L = 0.0
                for p, q in zip(seg, seg[1:]):
                    L += math.hypot((q[1] - p[1]) * 111195, (q[2] - p[2]) * 111195 * math.cos(math.radians(p[1])))
                if L <= 0:
                    continue
                for k, v in zip(E, (node(seg[0]), node(seg[-1]), L, cls, sac, sym, nm)):
                    E[k].append(v)
                for p in seg:
                    plat.append(p[1])
                    plon.append(p[2])
                pstart.append(len(plat))
    feats.write("\n]}\n")
    feats.close()
    nN, nE, nP = len(nlat), len(E["a"]), len(plat)
    a, b = np.array(E["a"], np.int64), np.array(E["b"], np.int64)
    ends = np.concatenate([a, b])
    code = np.concatenate([np.arange(nE) * 2, np.arange(nE) * 2 + 1])
    order = np.argsort(ends, kind="stable")
    adj_start = np.concatenate([[0], np.cumsum(np.bincount(ends, minlength=nN))])
    # indice spaziale: celle da 0.005 gradi
    cell = 0.005
    w, s, e, n = BBOX
    w, s, e, n = w - 0.05, s - 0.05, e + 0.05, n + 0.05
    gw, gh = math.ceil((e - w) / cell), math.ceil((n - s) / cell)
    la, lo, ps = np.array(plat), np.array(plon), np.array(pstart)
    cy = np.clip(((la - s) / cell).astype(int), 0, gh - 1)
    cx = np.clip(((lo - w) / cell).astype(int), 0, gw - 1)
    cells = defaultdict(set)
    for k in range(nE):
        i0, i1 = ps[k], ps[k + 1]
        for i in range(i0, i1 - 1):
            for y in range(min(cy[i], cy[i + 1]), max(cy[i], cy[i + 1]) + 1):
                for x in range(min(cx[i], cx[i + 1]), max(cx[i], cx[i + 1]) + 1):
                    cells[y * gw + x].add(k)
    cs, ce = [0], []
    for c in range(gw * gh):
        ce.extend(sorted(cells.get(c, ())))
        cs.append(len(ce))
    raw = [x.encode() for x in strings]
    soff = np.cumsum([0] + [len(x) for x in raw])
    E7 = lambda v: np.round(np.asarray(v) * 1e7).astype("<i4").tobytes()
    I4 = lambda v: np.asarray(v).astype("<i4").tobytes()
    pad = lambda x: x + b"\0" * (-len(x) % 4)
    with open(OUT / f"{REGION}.graph", "wb") as f:
        f.write(struct.pack("<4s9i3i", b"CRZG", 1, nN, nE, nP, gw, gh, len(ce), len(raw), int(soff[-1]),
                            round(s * 1e7), round(w * 1e7), round(cell * 1e7)))
        for blob in (E7(nlat), E7(nlon), I4(adj_start), I4(code[order]), I4(a), I4(b), I4(ps),
                     np.array(E["len"], "<f4").tobytes(), pad(np.array(E["cls"], np.uint8).tobytes()),
                     pad(np.array(E["sac"], np.uint8).tobytes()), I4(E["sym"]), I4(E["name"]),
                     E7(la), E7(lo), I4(cs), I4(ce), I4(soff), b"".join(raw)):
            f.write(blob)
    symb = sum(1 for x in E["sym"] if x >= 0)
    print(f"graph nodi={nN} archi={nE} punti={nP} con segnavia={symb} {os.path.getsize(OUT / f'{REGION}.graph') / 1e6:.1f} MB")


# ── Punti utili e toponimi ────────────────────────────────────
def poi_type(t):
    dw = t.get("drinking_water")
    if dw == "no":
        return None
    am, na, mm, to = t.get("amenity"), t.get("natural"), t.get("man_made"), t.get("tourism")
    if am == "drinking_water" or (dw == "yes" and (na == "spring" or am == "fountain" or mm in ("water_tap", "water_well"))):
        return "water"
    if na == "spring" or am == "fountain" or mm == "water_tap":
        return "water_unknown"
    if to == "alpine_hut":
        return "hut"
    if to == "wilderness_hut" or (am == "shelter" and t.get("shelter_type") in ("basic_hut", "weather_shelter", "lean_to")):
        return "bivouac"
    if to == "viewpoint":
        return "view"
    if na == "peak" and t.get("name"):
        return "peak"
    if (na == "saddle" or t.get("mountain_pass") == "yes") and t.get("name"):
        return "saddle"
    if t.get("place") in ("city", "town", "village", "hamlet", "suburb") and t.get("name"):
        return "place"
    return None


def poi():
    import osmium
    src, tmp = WORK / "region.osm.pbf", WORK / "poi.osm.pbf"
    run("osmium", "tags-filter", "--overwrite", src, "nw/amenity=drinking_water,fountain,shelter", "nw/natural=spring,peak,saddle",
        "nw/man_made=water_tap,water_well", "nw/tourism=alpine_hut,wilderness_hut,viewpoint", "n/mountain_pass", "n/place", "-o", tmp)
    rows, count = [], defaultdict(int)
    for o in osmium.FileProcessor(str(tmp), osmium.osm.NODE | osmium.osm.WAY).with_locations():
        ty = poi_type(o.tags) if len(o.tags) else None
        if not ty:
            continue
        if o.is_node():
            la, lo = o.lat, o.lon
        else:
            p = [(n.lat, n.lon) for n in o.nodes if n.location.valid()]
            if not p:
                continue
            la, lo = np.mean([x[0] for x in p]), np.mean([x[1] for x in p])
        name = (o.tags.get("name") or "").replace("\t", " ").replace("\n", " ")
        ele = (o.tags.get("ele") or "").replace(",", ".").split(" ")[0]
        rows.append((ty, f"{la:.6f}", f"{lo:.6f}", name, ele, o.tags.get("place") or ""))
        count[ty] += 1
    rows.sort()
    with open(OUT / f"{REGION}.poi", "wb") as raw, gzip.GzipFile(fileobj=raw, mode="wb", mtime=0) as f:
        f.write("\n".join("\t".join(r) for r in rows).encode())
    with open(WORK / "poi.geojson", "w") as f:
        json.dump({"type": "FeatureCollection", "features": [
            {"type": "Feature", "properties": {"kind": r[0], "name": r[3], "ele": r[4], "place": r[5]},
             "geometry": {"type": "Point", "coordinates": [float(r[2]), float(r[1])]}} for r in rows]}, f)
    print("poi", dict(count))


# ── Curve di livello, tile, ombreggiatura ─────────────────────
def contours():
    dst = WORK / "contours.gpkg"
    dst.unlink(missing_ok=True)
    run("gdalwarp", "-q", "-overwrite", "-tr", 1.5 / 3600, 1.5 / 3600, "-r", "cubicspline", WORK / "dem.tif", WORK / "dem_c.tif")
    run("gdal_contour", "-q", "-a", "ele", "-i", 50, "-snodata", -9999, "-f", "GPKG", "-nln", "contours", WORK / "dem_c.tif", dst)


def poly():
    """Contorno nel formato .poly di Osmosis, per limitare le tile."""
    f = WORK / "area.poly"
    rings = [p[0] for p in AREA["geometry"]["coordinates"]]
    f.write_text(REGION + "\n" + "".join(f"{i}\n" + "".join(f"  {x} {y}\n" for x, y in r) + "END\n" for i, r in enumerate(rings, 1)) + "END\n")
    return f


def tiles():
    wd = DATA / "water"
    shp = next(wd.rglob("water_polygons.shp"), None)
    if shp is None:
        run("unzip", "-q", "-o", wd / "water.zip", "-d", wd)
        shp = next(wd.rglob("water_polygons.shp"))
    w, s, e, n = BBOX
    sea = WORK / "sea.gpkg"
    sea.unlink(missing_ok=True)
    run("ogr2ogr", "-f", "GPKG", "-nln", "sea", "-clipsrc", w - .1, s - .1, e + .1, n + .1, sea, shp)
    run(os.environ.get("BRIC_JAVA25", "/usr/bin/java"), "-Xmx" + os.environ.get("BRIC_XMX", "10g"), "-jar", DATA / "tools" / "planetiler.jar", "generate-custom", f"--schema={HERE / 'map_schema.yml'}",
        *([f"--polygon={poly()}"] if AREA else []), f"--work={WORK}", f"--bounds={w},{s},{e},{n}", f"--output={OUT / (REGION + '.pmtiles')}", "--force", "--maxzoom=14",
        "--threads=" + os.environ.get("BRIC_THREADS", "12"), f"--tmpdir={WORK / 'tmp'}")


def hillshade():
    """Ombreggiatura raster precalcolata z8-12: nessun calcolo del rilievo sul telefono."""
    import io
    from PIL import Image
    from pmtiles.tile import Compression, TileType, zxy_to_tileid
    from pmtiles.writer import Writer
    import rasterio
    import mercantile
    run("gdaldem", "hillshade", "-q", "-multidirectional", "-s", 111120, "-z", 1.4, "-compute_edges", WORK / "dem.tif", WORK / "hs.tif")
    run("gdalwarp", "-q", "-overwrite", "-multi", "-t_srs", "EPSG:3857", "-r", "bilinear", "-srcnodata", 0, "-dstnodata", 0, WORK / "hs.tif", WORK / "hs3857.tif")
    todo = sorted((zxy_to_tileid(t.z, t.x, t.y), t) for t in mercantile.tiles(*BBOX, range(8, 13)))
    with rasterio.open(WORK / "hs3857.tif") as r:
        full, tr = r.read(1), r.transform

    def render(t):
        b = mercantile.xy_bounds(t)
        x0, x1 = (b.left - tr.c) / tr.a, (b.right - tr.c) / tr.a
        y0, y1 = (b.top - tr.f) / tr.e, (b.bottom - tr.f) / tr.e
        ix0, ix1, iy0, iy1 = math.floor(x0), math.ceil(x1), math.floor(y0), math.ceil(y1)
        win = np.zeros((iy1 - iy0, ix1 - ix0), np.uint8)
        sx0, sx1, sy0, sy1 = max(ix0, 0), min(ix1, full.shape[1]), max(iy0, 0), min(iy1, full.shape[0])
        if sx0 >= sx1 or sy0 >= sy1:
            return None
        win[sy0 - iy0:sy1 - iy0, sx0 - ix0:sx1 - ix0] = full[sy0:sy1, sx0:sx1]
        if not win.any():
            return None
        # scuro = ombra trasparente, chiaro o senza dati = nulla
        alpha = np.where(win == 0, 0, np.clip((190 - win.astype(float)) * 0.9, 0, 130)).astype(np.uint8)
        big = Image.fromarray(alpha).resize((512, 512), Image.BOX if t.z < 11 else Image.BILINEAR, box=(x0 - ix0, y0 - iy0, x1 - ix0, y1 - iy0))
        im = np.zeros((512, 512, 4), np.uint8)
        im[..., 0], im[..., 1], im[..., 2], im[..., 3] = 38, 52, 54, (np.asarray(big) // 6) * 6
        buf = io.BytesIO()
        Image.fromarray(im).save(buf, "WEBP", quality=55, method=4)
        return buf.getvalue()

    from concurrent.futures import ThreadPoolExecutor
    with open(OUT / f"{REGION}-rilievo.pmtiles", "wb") as f, ThreadPoolExecutor(12) as ex:
        wr = Writer(f)
        n = 0
        for (tid, _), data in zip(todo, ex.map(render, [t for _, t in todo])):
            if data:
                wr.write_tile(tid, data)
                n += 1
        wr.finalize({"tile_type": TileType.WEBP, "tile_compression": Compression.NONE, "min_zoom": 8, "max_zoom": 12,
                     "min_lon_e7": int(BBOX[0] * 1e7), "min_lat_e7": int(BBOX[1] * 1e7), "max_lon_e7": int(BBOX[2] * 1e7),
                     "max_lat_e7": int(BBOX[3] * 1e7), "center_zoom": 10, "center_lon_e7": int((BBOX[0] + BBOX[2]) * 5e6), "center_lat_e7": int((BBOX[1] + BBOX[3]) * 5e6)},
                    {"attribution": "TINITALY/1.1 INGV CC BY 4.0"})
    print("hillshade", n, "tile")


def package():
    files = []
    for suffix in (".pmtiles", "-rilievo.pmtiles", ".graph", ".dem", ".poi"):
        p = OUT / f"{REGION}{suffix}"
        files.append({"name": p.name, "size": p.stat().st_size, "sha256": hashlib.sha256(p.read_bytes()).hexdigest()})
    m = {"format": 1, "id": REGION, "name": REGION_NAME, "version": VERSION, "bbox": list(BBOX), "files": files,
         **({"outline": [[c for p in poly[0] for c in p] for poly in AREA["geometry"]["coordinates"]]} if AREA else {}),
         "attribution": "© OpenStreetMap contributors (ODbL) · TINITALY/1.1, INGV (CC BY 4.0)" + (" · Copernicus DEM: © DLR e.V. 2010-2014, © Airbus Defence and Space GmbH 2014-2018, provided under COPERNICUS by the European Union and ESA" if os.environ.get("BRIC_COPERNICUS") else "")}
    (OUT / f"{REGION}.json").write_text(json.dumps(m, ensure_ascii=False))
    print(REGION, f"totale {sum(x['size'] for x in files) / 1e6:.0f} MB")


if __name__ == "__main__":
    WORK.mkdir(parents=True, exist_ok=True)
    OUT.mkdir(parents=True, exist_ok=True)
    for step in sys.argv[1:] or ["extract", "dem", "graph", "poi", "contours", "tiles", "hillshade", "package"]:
        print("==", step, flush=True)
        globals()[step]()

#!/usr/bin/env python3
"""Genera gli stili MapLibre chiaro e scuro (app/src/main/assets/style-*.json)."""
import json
from pathlib import Path

OUT = Path(__file__).resolve().parent.parent / "app/src/main/assets"
LIGHT = dict(land="#F3F0E8", wood="#D5DEC6", scrub="#E1E5D0", grass="#E9EBD6", rock="#DDD9CF", town="#E6E0D6", sand="#EFE5C9", sea="#A9D3D6", lake="#9CCBD0",
             stream="#7FB9C1", contour="#A08F72", contour2="#8A7655", building="#CFC7BA", casing="#C9BFAE", major="#F2C98A", medium="#FBE6B8", minor="#FFFFFF",
             track="#8C6B3F", path="#7A3E22", hard="#A3271B", rail="#8F8B84", trail="#D8502F", text="#26393B", halo="#F8F6F0", water="#1C6E78", relief=0.55)
DARK = dict(land="#1B2425", wood="#1F2F28", scrub="#222E28", grass="#232E27", rock="#2A3031", town="#283031", sand="#33322A", sea="#0E3339", lake="#10393F",
            stream="#24606A", contour="#6B624F", contour2="#8A7D63", building="#364041", casing="#12191A", major="#8A6A3C", medium="#6B5B3C", minor="#4A5353",
            track="#B99566", path="#E0A17C", hard="#F07A62", rail="#5E6666", trail="#E2694A", text="#DDE7E5", halo="#141C1D", water="#7CC9D1", relief=0.75)


def z(*stops, base=1.4):
    out = ["interpolate", ["exponential", base], ["zoom"]]
    for a, b in stops:
        out += [a, b]
    return out


def style(c):
    L = []

    def add(id, type, layer=None, filt=None, layout=None, paint=None, minz=None, src="map"):
        d = {"id": id, "type": type}
        if layer:
            d |= {"source": src, "source-layer": layer}
        if minz is not None:
            d["minzoom"] = minz
        if filt:
            d["filter"] = filt
        if layout:
            d["layout"] = layout
        d["paint"] = paint or {}
        L.append(d)

    kind = lambda *k: ["in", ["get", "kind"], ["literal", list(k)]]
    # mondo a bassa risoluzione (Natural Earth): si vede ovunque non ci sia una zona scaricata
    W = lambda *a, **k: add(*a, **k, src="world")
    add("bg", "background", paint={"background-color": c["sea"]})
    W("world-land", "fill", "land", paint={"fill-color": c["land"]})
    W("world-urban", "fill", "urban", paint={"fill-color": c["town"]}, minz=6)
    W("world-lake", "fill", "lake", paint={"fill-color": c["lake"]}, minz=2)
    W("world-river", "line", "river", paint={"line-color": c["stream"], "line-width": z((4, .3), (8, 1.2))}, minz=4)
    W("world-road", "line", "road", paint={"line-color": c["casing"], "line-width": z((5, .4), (9, 1.8))}, minz=5)
    W("world-region", "line", "border", ["==", ["get", "kind"], "region"], paint={"line-color": c["contour"], "line-width": 0.7, "line-opacity": .6, "line-dasharray": [3, 2]}, minz=5)
    W("world-border", "line", "border", ["==", ["get", "kind"], "country"], paint={"line-color": c["contour2"], "line-width": z((1, .5), (7, 1.6))})
    # sotto le zone scaricate si copre la costa approssimativa del mondo
    L.append({"id": "cover", "type": "fill", "source": "cover", "minzoom": 7, "paint": {"fill-color": c["land"], "fill-antialias": False}})
    for n, ks, col in (("grass", ("meadow", "grassland", "farmland", "orchard", "vineyard"), "grass"), ("scrub", ("scrub", "heath"), "scrub"),
                       ("wood", ("wood", "forest"), "wood"), ("rock", ("bare_rock", "scree", "quarry"), "rock"),
                       ("town", ("residential", "industrial", "commercial"), "town"), ("sand", ("beach", "shingle"), "sand")):
        add("land-" + n, "fill", "land", kind(*ks), paint={"fill-color": c[col], "fill-antialias": False})
    L.append({"id": "relief", "type": "raster", "source": "relief", "paint": {"raster-opacity": c["relief"], "raster-fade-duration": 0}})
    add("sea", "fill", "water", ["==", ["get", "kind"], "sea"], paint={"fill-color": c["sea"]})
    add("lake", "fill", "water", ["==", ["get", "kind"], "lake"], paint={"fill-color": c["lake"]})
    idx = ["==", ["%", ["get", "ele"], 250], 0]
    add("contour", "line", "contour", ["!", idx], paint={"line-color": c["contour"], "line-width": 0.6, "line-opacity": z((12, .25), (14, .5))}, minz=12.5)
    add("contour-index", "line", "contour", idx, paint={"line-color": c["contour2"], "line-width": 1, "line-opacity": 0.6}, minz=12)
    add("stream", "line", "waterway", paint={"line-color": c["stream"], "line-width": z((11, .5), (16, 2.5))})
    add("building", "fill", "building", paint={"fill-color": c["building"]}, minz=14)
    add("rail", "line", "rail", paint={"line-color": c["rail"], "line-width": 1.2, "line-dasharray": [4, 2]})
    cap = {"line-cap": "round", "line-join": "round"}
    for k, w, mz in (("minor", ((12, .6), (14, 2), (17, 9)), 12), ("medium", ((10, .8), (14, 3.5), (17, 13)), 10), ("major", ((7, .6), (12, 2.4), (14, 4.5), (17, 16)), 7)):
        add(k + "-case", "line", "road", ["==", ["get", "kind"], k], cap, {"line-color": c["casing"], "line-width": z(*[(a, b + 1.2) for a, b in w])}, mz)
        add(k, "line", "road", ["==", ["get", "kind"], k], cap, {"line-color": c[k], "line-width": z(*w)}, mz)
    add("trail-glow", "line", "trail", None, cap, {"line-color": c["trail"], "line-width": z((10, 1.2), (13, 4), (16, 9)), "line-opacity": 0.28})
    add("track", "line", "road", ["==", ["get", "kind"], "track"], None, {"line-color": c["track"], "line-width": z((12, .6), (14, 1.4), (17, 3)), "line-dasharray": [5, 1.5]}, 12)
    hard = ["in", ["coalesce", ["get", "sac"], ""], ["literal", ["demanding_mountain_hiking", "alpine_hiking", "demanding_alpine_hiking", "difficult_alpine_hiking"]]]
    p = ["==", ["get", "kind"], "path"]
    add("path", "line", "road", ["all", p, ["!", hard]], None, {"line-color": c["path"], "line-width": z((12, .6), (14, 1.4), (17, 3)), "line-dasharray": [3, 1.6]}, 12)
    add("path-hard", "line", "road", ["all", p, hard], None, {"line-color": c["hard"], "line-width": z((12, .7), (14, 1.6), (17, 3)), "line-dasharray": [1.4, 1.6]}, 12)
    R, M, I = ["NotoSansRegular"], ["NotoSansMedium"], ["NotoSansItalic"]
    halo = {"text-halo-color": c["halo"], "text-halo-width": 1.4}
    add("contour-label", "symbol", "contour", idx, {"symbol-placement": "line", "text-field": ["to-string", ["get", "ele"]], "text-font": R, "text-size": 10},
        {"text-color": c["contour2"], **halo}, 13)
    add("stream-label", "symbol", "waterway", ["has", "name"], {"symbol-placement": "line", "text-field": ["get", "name"], "text-font": I, "text-size": 11},
        {"text-color": c["water"], **halo}, 13)
    add("road-label", "symbol", "road", ["has", "name"], {"symbol-placement": "line", "text-field": ["get", "name"], "text-font": R, "text-size": 11},
        {"text-color": c["text"], **halo}, 14.5)
    add("trail-sign", "symbol", "trail", ["all", ["has", "sym"], ["!=", ["get", "sym"], ""]],
        {"symbol-placement": "line", "symbol-spacing": 170, "icon-image": ["concat", "osmc|", ["get", "sym"]], "icon-size": 0.8, "icon-rotation-alignment": "viewport", "icon-padding": 6}, None, 12.5)
    for k, mz in (("view", 14), ("water_unknown", 13.5), ("water", 13), ("saddle", 13), ("bivouac", 12), ("hut", 11.5)):
        txt = ["get", "name"] if k in ("saddle", "bivouac", "hut") else ["step", ["zoom"], "", 15, ["coalesce", ["get", "name"], ""]]
        add("poi-" + k, "symbol", "poi", ["==", ["get", "kind"], k],
            {"icon-image": "poi|" + k, "icon-size": 0.75, "text-field": txt, "text-font": R, "text-size": 11, "text-offset": [0, 1.2], "text-anchor": "top", "text-optional": True},
            {"text-color": c["water"] if k.startswith("water") else c["text"], **halo}, mz)
    ele = ["case", ["!=", ["coalesce", ["get", "ele"], ""], ""], ["concat", ["get", "name"], "\n", ["get", "ele"], " m"], ["get", "name"]]
    add("peak", "symbol", "poi", ["==", ["get", "kind"], "peak"],
        {"icon-image": "poi|peak", "icon-size": 0.6, "text-field": ele, "text-font": M, "text-size": 11, "text-offset": [0, .8], "text-anchor": "top", "text-optional": True},
        {"text-color": c["text"], **halo}, 12)
    out = ["!", ["within", "{OUTLINE}"]]
    for k, f, size in (("country", M, z((1, 10), (6, 18), base=1)), ("city", R, z((4, 10), (9, 14), base=1)), ("capital", M, z((3, 11), (9, 17), base=1))):
        lay = {"text-field": ["get", "name"], "text-font": f, "text-size": size, "text-max-width": 8, "text-padding": 4}
        pt = {"text-color": c["contour2"] if k == "country" else c["text"], **halo}
        W("world-" + k, "symbol", "label", ["==", ["get", "kind"], k], lay, pt)
        L[-1]["maxzoom"] = 7
        if k != "country":
            W(f"world-{k}-near", "symbol", "label", ["all", ["==", ["get", "kind"], k], out], lay, pt, 7)
    for k, mz, s in (("hamlet", 13.5, 11), ("suburb", 13, 12), ("village", 11, 12.5), ("town", 8.5, 14), ("city", 7, 17)):
        add("place-" + k, "symbol", "poi", ["==", ["get", "kind"], k], {"text-field": ["get", "name"], "text-font": M, "text-size": s, "text-max-width": 8},
            {"text-color": c["text"], **halo}, mz)
    return {"version": 8, "name": "Bric", "glyphs": "asset://fonts/{fontstack}/{range}.pbf",
            "sources": {"world": {"type": "vector", "url": "{WORLD}", "attribution": "Natural Earth"},
                        "cover": {"type": "geojson", "data": {"type": "Feature", "properties": {}, "geometry": "{OUTLINE}"}},
                        "map": {"type": "vector", "url": "{MAP}", "attribution": "© OpenStreetMap contributors"},
                        "relief": {"type": "raster", "url": "{RELIEF}", "tileSize": 512, "attribution": "TINITALY/1.1 INGV"}}, "layers": L}


for n, c in (("light", LIGHT), ("dark", DARK)):
    (OUT / f"style-{n}.json").write_text(json.dumps(style(c), ensure_ascii=False, separators=(",", ":")))

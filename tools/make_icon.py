#!/usr/bin/env python3
"""Icona di Bric: all'alba un sentiero si inerpica e disegna il monte. Da qui nascono icone Android, SVG, favicon, PNG e testate.

Uso:  python tools/make_icon.py     (servono numpy, shapely, pillow e playwright con Chromium)
"""
import io
from pathlib import Path

import numpy as np
import shapely
import shapely.affinity
from PIL import Image
from playwright.sync_api import sync_playwright
from shapely.geometry import Point, Polygon

ROOT = Path(__file__).resolve().parent.parent
RES, DOCS = ROOT / "app/src/main/res/drawable", ROOT / "docs"
CIELO, ROCCIA = ("#F2683C", "#F9A03F", "#FFD27A"), ("#14696B", "#0A3F43")
SOLE, COLLINE, OMBRA, SENTIERO = "#FFF1C9", "#D9573A", "#062F33", "#FFF4DC"

# Riquadro 108 × 108 delle icone adattive: se ne vede il centro, da 18 a 90
CRESTA = [(57, 27), (62, 35), (66, 39), (73, 52), (78, 57), (98, 96)], [(8, 96), (27, 72), (33, 67), (43, 49), (48, 43)]
MONTE = Polygon([*CRESTA[0], (106, 112), (0, 112), *CRESTA[1]]).buffer(-1.2).buffer(1.2)
BUIO = Polygon([(57, 27), (62, 35), (66, 39), (73, 52), (78, 57), (98, 96), (106, 112), (70, 112), (62, 92), (68, 78), (58, 64), (63, 50), (56, 40)]).intersection(MONTE)
CURVE = [(30, 104), (52, 92), (79, 82), (70, 73.5), (42, 68), (44, 60.5), (64, 55.5), (61, 49.5), (52, 46), (54, 40), (57, 31)]
FONDO = Polygon([(-70, 74), (-44, 62), (-28, 69), (-8, 60), (8, 72), (22, 66), (30, 70), (42, 58), (60, 66), (76, 56), (88, 66), (100, 60), (118, 71), (136, 58), (152, 66), (178, 60), (178, 114), (-70, 114)])


def liscia(p, n=24):
    """Curva di Catmull-Rom per i punti dati."""
    p = np.array(p, float)
    q = np.vstack([2 * p[0] - p[1], p, 2 * p[-1] - p[-2]])
    t = np.linspace(0, 1, n, endpoint=False)[:, None]
    out = [.5 * (2 * b + (c - a) * t + (2 * a - 5 * b + 4 * c - d) * t**2 + (3 * b - a - 3 * c + d) * t**3) for a, b, c, d in zip(q, q[1:], q[2:], q[3:])]
    return np.vstack([*out, p[-1:]])


def nastro(p, largo=13, stretto=1.6, piede=100, cima=31):
    """Sentiero in prospettiva: si assottiglia salendo."""
    q = [Point(a).buffer((stretto + (largo - stretto) * np.clip((a[1] - cima) / (piede - cima), 0, 1) ** 1.15) / 2) for a in liscia(p)]
    return shapely.union_all([shapely.union(a, b).convex_hull for a, b in zip(q, q[1:])]).simplify(.05)


VIA = nastro(CURVE)


def d(g):
    parti = [g] if g.geom_type == "Polygon" else [x for x in g.geoms if x.geom_type == "Polygon"]
    return "".join("M" + "L".join(f"{x:.1f},{y:.1f}" for x, y in list(c.coords)[:-1]) + "Z" for p in parti for c in (p.exterior, *p.interiors))


# ── Android ──
def vector(w, h, vw, vh, body):
    return (f'<vector xmlns:android="http://schemas.android.com/apk/res/android" xmlns:aapt="http://schemas.android.com/aapt" android:width="{w}dp" android:height="{h}dp" '
            f'android:viewportWidth="{vw}" android:viewportHeight="{vh}">\n{body}</vector>\n')


def pieno(g, c, alfa=1):
    return f'    <path android:fillColor="{c}" android:fillAlpha="{alfa}" android:pathData="{g if isinstance(g, str) else d(g)}" />\n'


def sfumato(g, colori, y0, y1):
    n = len(colori) - 1
    v = "".join(f'<item android:offset="{i / n:g}" android:color="{c}" />' for i, c in enumerate(colori))
    return (f'    <path android:pathData="{g if isinstance(g, str) else d(g)}">\n        <aapt:attr name="android:fillColor"><gradient android:type="linear" android:startX="0" android:startY="{y0}" '
            f'android:endX="0" android:endY="{y1}">{v}</gradient></aapt:attr>\n    </path>\n')


DISCO = Point(57, 42).buffer(21, quad_segs=24)


def android():
    dietro = pieno(DISCO, SOLE) + pieno(FONDO, COLLINE, .55)
    davanti = sfumato(MONTE, ROCCIA, 27, 108) + pieno(BUIO, OMBRA, .45) + pieno(VIA, SENTIERO)
    sagoma = MONTE.difference(VIA)
    (RES / "ic_bg.xml").write_text(vector(108, 108, 108, 108, sfumato("M0,0h108v108h-108z", CIELO, 0, 108) + dietro))
    (RES / "ic_fg.xml").write_text(vector(108, 108, 108, 108, davanti))
    (RES / "ic_mono.xml").write_text(vector(108, 108, 108, 108, pieno(sagoma, "#FFFFFF")))
    nota = shapely.affinity.affine_transform(sagoma.intersection(shapely.box(12, 20, 100, 96)), [.262, 0, 0, .29, -2.6, -6.2])
    (RES / "ic_note.xml").write_text(vector(24, 24, 24, 24, pieno(nota, "#FFFFFF")))
    # panorama del benvenuto: 236 × 92, il monte al centro
    panorama = '    <group android:translateX="61" android:translateY="-14">\n' + sfumato("M-70,0h260v114h-260z", CIELO, 10, 108) + dietro + davanti + "    </group>\n"
    (RES / "panorama.xml").write_text(vector(236, 92, 236, 92, panorama))


# ── Web ──
def svg(vista, tondo=0):
    x, y, w, h = vista
    s = "".join(f'<stop offset="{o}" stop-color="{c}"/>' for o, c in zip((0, .5, 1), CIELO))
    m = "".join(f'<stop offset="{o}" stop-color="{c}"/>' for o, c in zip((0, 1), ROCCIA))
    return (f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="{x} {y} {w} {h}"><defs><linearGradient id="s" x2="0" y2="1">{s}</linearGradient><linearGradient id="m" x2="0" y2="1">{m}</linearGradient>'
            f'<clipPath id="c"><rect x="{x}" y="{y}" width="{w}" height="{h}" rx="{tondo}"/></clipPath></defs><g clip-path="url(#c)"><rect x="{x}" y="{y}" width="{w}" height="{h}" fill="url(#s)"/>'
            f'<circle cx="57" cy="42" r="21" fill="{SOLE}"/><path d="{d(FONDO)}" fill="{COLLINE}" opacity=".55"/><path d="{d(MONTE)}" fill="url(#m)"/>'
            f'<path d="{d(BUIO)}" fill="{OMBRA}" opacity=".45"/><path d="{d(VIA)}" fill="{SENTIERO}"/></g></svg>')


def web():
    quadro = (18, 18, 72, 72)
    (DOCS / "icona.svg").write_text(svg(quadro, 16))
    (DOCS / "panorama.svg").write_text(svg((-61, 14, 236, 92)))
    with sync_playwright() as p:
        b = p.chromium.launch()

        def png(s, px):
            g = b.new_page(viewport={"width": px, "height": px})
            g.set_content(f'<body style="margin:0">{s.replace("<svg ", f"<svg width={px} height={px} ", 1)}')
            im = Image.open(io.BytesIO(g.screenshot(omit_background=True)))
            g.close()
            return im
        png(svg(quadro), 180).convert("RGB").save(DOCS / "apple-touch-icon.png", optimize=True)
        png(svg(quadro, 16), 512).save(DOCS / "icona-512.png", optimize=True)
        misure = [png(svg(quadro, 16), n) for n in (16, 32, 48)]
        misure[-1].save(DOCS / "favicon.ico", sizes=[(n, n) for n in (16, 32, 48)], append_images=misure[:-1])
        b.close()


if __name__ == "__main__":
    android()
    web()

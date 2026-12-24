#!/usr/bin/env python3
"""Icona di Bric: un sentiero a tornanti che, salendo, disegna il monte. Da qui nascono icone Android, SVG, favicon e PNG.

Uso:  python tools/make_icon.py     (servono shapely, pillow e playwright con Chromium)
"""
import io
from pathlib import Path

import shapely
import shapely.affinity
from PIL import Image
from playwright.sync_api import sync_playwright

ROOT = Path(__file__).resolve().parent.parent
RES, DOCS = ROOT / "app/src/main/res/drawable", ROOT / "docs"
TEAL, STONE, BRICK = "#0F6466", "#F3F0E8", "#C4542F"
# monte: triangolo asimmetrico con gli angoli arrotondati; le fessure alternate lasciano solo il sentiero
MONTE = shapely.Polygon([(54.5, 28.5), (84, 80.5), (22, 80.5)]).buffer(4.5, quad_segs=10)
FESSURE = [[(10, 71.5), (69.5, 70)], [(96, 58), (42.5, 57)], [(28, 45), (57.5, 44)]]
CORPO = MONTE.difference(shapely.union_all([shapely.LineString(f).buffer(1.75, quad_segs=8) for f in FESSURE]))
LINEA = "M24,78.5 L71,77.5 C81,77 79.5,63.8 71.5,63.8 L42,64 C33.5,64 35,51 42,50.6 L57.5,50 C63.5,49.5 62.5,40.5 57.5,38.5 L54.5,31"


def corpo(sx=1.0, cx=0.0, cy=0.0, nd=1):
    g = shapely.affinity.scale(CORPO, sx, sx, origin=(54, 57))
    g = shapely.affinity.translate(g, cx, cy)
    r = [g] if g.geom_type == "Polygon" else list(g.geoms)
    return "".join("M" + "L".join(f"{x:.{nd}f},{y:.{nd}f}" for x, y in list(p.exterior.coords)[:-1]) + "Z" for p in r)


def vector(size, view, body):
    return (f'<vector xmlns:android="http://schemas.android.com/apk/res/android" android:width="{size}dp" android:height="{size}dp" '
            f'android:viewportWidth="{view}" android:viewportHeight="{view}">\n{body}</vector>\n')


def svg(tondo=17, lato=80):
    o = 54 - lato / 2
    return (f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="{o:g} {o + 1:g} {lato} {lato}"><rect x="{o:g}" y="{o + 1:g}" width="{lato}" height="{lato}" rx="{tondo}" fill="{TEAL}"/>'
            f'<path d="{corpo()}" fill="{STONE}"/><path d="{LINEA}" fill="none" stroke="{BRICK}" stroke-width="3.2" stroke-linecap="round" stroke-linejoin="round"/></svg>')


def main():
    # le icone adattive possono essere ritagliate fino a un cerchio di raggio 33: tutto sta lì dentro
    gruppo = '    <group android:pivotX="54" android:pivotY="57" android:scaleX="0.72" android:scaleY="0.72" android:translateY="-1">\n{}    </group>\n'
    riempi = '        <path android:fillColor="{}" android:pathData="{}" />\n'
    linea = f'        <path android:strokeColor="{BRICK}" android:strokeWidth="3.4" android:strokeLineCap="round" android:strokeLineJoin="round" android:pathData="{LINEA}" />\n'
    (RES / "ic_bg.xml").write_text(vector(108, 108, f'    <path android:fillColor="{TEAL}" android:pathData="M0,0h108v108h-108z" />\n'))
    (RES / "ic_fg.xml").write_text(vector(108, 108, gruppo.format(riempi.format(STONE, corpo()) + linea)))
    (RES / "ic_mono.xml").write_text(vector(108, 108, gruppo.format(riempi.format("#FFFFFF", corpo()))))
    # notifiche: solo la sagoma, 24 dp
    (RES / "ic_note.xml").write_text(vector(24, 24, '    <group android:scaleX="0.31" android:scaleY="0.31" android:translateX="-4.6" android:translateY="-5.1">\n' + riempi.format("#FFFFFF", corpo()) + "    </group>\n"))
    (DOCS / "icona.svg").write_text(svg())
    with sync_playwright() as p:
        b = p.chromium.launch()

        def png(s, px):
            g = b.new_page(viewport={"width": px, "height": px})
            g.set_content(f'<body style="margin:0">{s.replace("<svg ", f"<svg width={px} height={px} ", 1)}')
            im = Image.open(io.BytesIO(g.screenshot(omit_background=True)))
            g.close()
            return im
        png(svg(0), 180).convert("RGB").save(DOCS / "apple-touch-icon.png", optimize=True)
        png(svg(), 512).save(DOCS / "icona-512.png", optimize=True)
        misure = [png(svg(), n) for n in (16, 32, 48)]
        misure[-1].save(DOCS / "favicon.ico", sizes=[(n, n) for n in (16, 32, 48)], append_images=misure[:-1])
        b.close()


if __name__ == "__main__":
    main()

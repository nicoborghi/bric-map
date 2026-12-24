#!/usr/bin/env python3
"""Mappa del mondo a bassa risoluzione, inclusa nell'app (app/src/main/assets/mondo.pmtiles), da Natural Earth.

Serve $BRIC_DATA/ne con dentro natural_earth_vector.gpkg (https://www.naturalearthdata.com, pubblico dominio).
"""
import os, subprocess
from pathlib import Path

DATA = Path(os.environ["BRIC_DATA"])
SRC = next((DATA / "ne").rglob("natural_earth_vector.gpkg"))
WORK = DATA / "work" / "mondo"
HERE = Path(__file__).resolve().parent
WORK.mkdir(parents=True, exist_ok=True)

Z = "cast(cast(min(max({}, {}), 7) as integer) as text)"
LAYERS = {
    "land": "select geom from ne_10m_land",
    "lake": "select geom from ne_10m_lakes where scalerank <= 6",
    "river": "select geom from ne_10m_rivers_lake_centerlines where scalerank <= 7",
    "urban": "select geom from ne_10m_urban_areas",
    "road": "select geom, case when type in ('Major Highway','Beltway') then 'major' else 'medium' end as kind from ne_10m_roads where type in ('Major Highway','Beltway','Secondary Highway')",
    "border": "select geom from ne_10m_admin_0_boundary_lines_land",
    # confini regionali: solo Europa, per orientarsi fra le zone scaricabili
    "region": "select geom from ne_10m_admin_1_states_provinces_lines where adm0_a3 in ('FRA','CHE','AUT','DEU','ESP')",
    "label": f"select MakePoint(LABEL_X, LABEL_Y, 4326) as geom, coalesce(NAME_IT, NAME) as name, 'country' as kind, {Z.format('MIN_LABEL', 1)} as z from ne_10m_admin_0_countries "
             f"union all select geom, coalesce(NAME_IT, NAME), case when FEATURECLA = 'Admin-0 capital' then 'capital' else 'city' end, {Z.format('MIN_ZOOM', 3)} from ne_10m_populated_places",
}
for name, sql in LAYERS.items():
    dst = WORK / f"{name}.gpkg"
    dst.unlink(missing_ok=True)
    subprocess.run(["ogr2ogr", "-f", "GPKG", "-nln", name, "-a_srs", "EPSG:4326", "-dialect", "SQLite", "-sql", sql, dst, SRC], check=True)
# regioni italiane: in Natural Earth ci sono le province, i confini si ottengono dal poligono unito
it = WORK / "regioni.gpkg"
it.unlink(missing_ok=True)
subprocess.run(["ogr2ogr", "-f", "GPKG", "-nln", "region", "-dialect", "SQLite", "-sql",
                "select ST_Boundary(ST_Union(geom)) as geom from ne_10m_admin_1_states_provinces where adm0_a3='ITA' group by region", it, SRC], check=True)
subprocess.run(["ogr2ogr", "-append", "-nln", "region", WORK / "region.gpkg", it], check=True)
out = HERE.parent / "app/src/main/assets/mondo.pmtiles"
subprocess.run([os.environ.get("BRIC_JAVA25", "/usr/bin/java"), "-Xmx6g", "-jar", DATA / "tools" / "planetiler.jar", "generate-custom", f"--schema={HERE / 'world_schema.yml'}",
                f"--work={WORK}", "--bounds=-180,-85,180,85", f"--output={out}", "--force", "--maxzoom=7", f"--tmpdir={WORK / 'tmp'}"], check=True)
print(out, out.stat().st_size / 1e6, "MB")

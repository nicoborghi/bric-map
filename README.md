# Crêuza

App Android di escursionismo per la Liguria: mappa offline con segnavia, percorsi da GPX o disegnati a mano, orario di arrivo che impara dal passo di chi cammina. Nessun account, nessun server, nessun servizio Google.

- `core/`: motore in Kotlin puro (aggancio ai sentieri, avanzamento, tempi, simulatore nei test)
- `app/`: app Android (Compose, MapLibre Native)
- `tools/`: generazione di mappa, stile, QR, chiave di firma e dedica
- `docs/`: pagina di installazione

## Compilare
Servono JDK 21 e Android SDK (`platforms;android-37.2`, `build-tools;36.0.0`).

    ./gradlew :core:test :app:testDebugUnitTest :app:lintDebug
    ./gradlew :app:assembleRelease                                  # mappa da scaricare nell'app
    ./gradlew :app:assembleRelease -PbundleMap=$CREUZA_DATA/out/liguria   # mappa inclusa, per le prove

Senza `keystore.properties` l'APK è firmato con la chiave di debug.

## Rigenerare la mappa
Mette tutto in `$CREUZA_DATA`: estratti Geofabrik in `osm/`, ZIP TINITALY in `dem/`, `water-polygons-split-4326.zip` come `water/water.zip`, `planetiler.jar` in `tools/`. Servono osmium-tool, GDAL, Java 25 e i pacchetti Python `osmium rasterio numpy pillow pmtiles mercantile`.

    CREUZA_DATA=~/creuza-data python tools/build_map.py

Altre zone: imposta `CREUZA_REGION`, `CREUZA_REGION_NAME`, `CREUZA_BBOX`, poi aggiungi l'id a `catalogo.json` nella release `mappe`. L'app la mostra senza aggiornamenti.

Vedi anche [PUBBLICARE.md](PUBBLICARE.md), [CHECKLIST.md](CHECKLIST.md), [DECISIONS.md](DECISIONS.md), [PROGRESS.md](PROGRESS.md).

Dati: © OpenStreetMap contributors (ODbL); TINITALY/1.1, INGV (CC BY 4.0).

# <img src="docs/icona.svg" width="40" alt=""> Bric

[English](README.en.md)

App Android per escursionismo: mappe offline con i segnavia, percorsi da GPX, a tappe o disegnati a mano, e un orario di arrivo che impara dal tuo passo. Italiano e inglese. Nessun account e nessuna pubblicità.

![Tappe sulla mappa, scheda del percorso, in cammino](docs/schermate.webp)

**Installare**: [nicoborghi.github.io/bric-map](https://nicoborghi.github.io/bric-map/), Android 8 o successivo.

**Compilare**: JDK 21 e Android SDK, poi `./gradlew :core:test :app:testDebugUnitTest :app:assembleRelease`.

**Mappe**: la Liguria è nell'app; Emilia-Romagna e Villach si scaricano pronte; ogni altra area arriva da OpenStreetMap. Le mappe pronte si generano con `tools/build_map.py` e `tools/zona.py`; vedi [PUBBLICARE.md](PUBBLICARE.md), [DECISIONS.md](DECISIONS.md) e [PROGRESS.md](PROGRESS.md).

Dati: © OpenStreetMap contributors (ODbL) · TINITALY/1.1, INGV (CC BY 4.0) · Copernicus DEM · [Terrain Tiles](https://github.com/tilezen/joerd/blob/master/docs/attribution.md) · Natural Earth.

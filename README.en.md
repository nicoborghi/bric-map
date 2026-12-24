# <img src="docs/icona.svg" width="40" alt=""> Bric

[Italiano](README.md)

Android app for hiking: offline maps with waymarks, routes from GPX, by stops or drawn by hand, and an arrival time that learns from your pace. Italian and English. No account and no ads.

![Stops on the map, route details, walking](docs/schermate.webp)

**Install**: [nicoborghi.github.io/bric-map](https://nicoborghi.github.io/bric-map/en.html), Android 8 or later.

**Build**: JDK 21 and the Android SDK, then `./gradlew :core:test :app:testDebugUnitTest :app:assembleRelease`.

**Maps**: Liguria is in the app; Emilia-Romagna and Villach download ready-made; any other area comes from OpenStreetMap. Ready-made maps are built with `tools/build_map.py` and `tools/zona.py`. The other documents are in Italian: [PUBBLICARE.md](PUBBLICARE.md), [DECISIONS.md](DECISIONS.md), [PROGRESS.md](PROGRESS.md).

Data: © OpenStreetMap contributors (ODbL) · TINITALY/1.1, INGV (CC BY 4.0) · Copernicus DEM · [Terrain Tiles](https://github.com/tilezen/joerd/blob/master/docs/attribution.md) · Natural Earth.

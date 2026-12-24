# Bric

App Android per camminare: mappe offline con i segnavia, percorsi da GPX, a tappe o disegnati a mano, e un orario di arrivo che impara dal tuo passo. Italiano e inglese. Nessun account, nessuna pubblicità, nessun servizio Google.

![Tappe sulla mappa, scheda del percorso, in cammino](docs/schermate.webp)

**Installare**: [nicoborghi.github.io/bric-map](https://nicoborghi.github.io/bric-map/), Android 8 o successivo.

**Compilare**: JDK 21 e Android SDK, poi `./gradlew :core:test :app:testDebugUnitTest :app:assembleRelease`.

**Mappe**: `tools/build_map.py` (Liguria) e `tools/regioni.py` (le altre 19 regioni); vedi [PUBBLICARE.md](PUBBLICARE.md). Scelte e limiti in [DECISIONS.md](DECISIONS.md) e [PROGRESS.md](PROGRESS.md).

Dati: © OpenStreetMap contributors (ODbL) · TINITALY/1.1, INGV (CC BY 4.0) · Natural Earth.

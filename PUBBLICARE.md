# Pubblicare Bric

## Prima volta
1. **Chiave**: `tools/crea_chiave.sh`, poi due copie della cartella `~/bric-chiave`. Senza quella chiave non si aggiorna più l'app.
2. **Repository** (diventa pubblico):

       gh repo create nicoborghi/bric-map --public --source . --push

3. **Pagina del QR**: `gh api -X POST repos/nicoborghi/bric-map/pages -f 'source[branch]=main' -f 'source[path]=/docs'`
4. **Mappe pronte** (Emilia-Romagna e Villach; la Liguria è dentro l'APK). `--latest=false` è necessario: il QR scarica dalla release "latest", che deve restare quella dell'app.

       cd ~/bric-data/out
       gh release create mappe -R nicoborghi/bric-map --latest=false --title "Mappe offline" --notes "© OpenStreetMap contributors (ODbL) · TINITALY/1.1 INGV (CC BY 4.0) · Copernicus DEM"
       gh release upload mappe -R nicoborghi/bric-map --clobber emilia-romagna/* villach/*
       gh release upload mappe -R nicoborghi/bric-map --clobber catalogo.json

   Per un'altra zona: `tools/zona.py`, poi l'id in `PUBBLICATE` di `tools/regioni.py` e `python tools/regioni.py catalogo`.

5. **Versione**: `tools/pubblica.sh`. Compila qui, con la Liguria inclusa e la chiave definitiva, e crea la release.

## Aggiornamenti
1. In `app/build.gradle.kts` aumenta `versionCode` di 1 e cambia `versionName`.
2. Scrivi le novità in `CHANGELOG.md` sotto `## x.y.z`: compaiono nell'app.
3. Se cambia il database: nuova migrazione in `Db.kt`, mai modificare `V1`, e un test.
4. Commit, push, `tools/pubblica.sh`.

## Rigenerare le mappe
In `$BRIC_DATA`: estratti Geofabrik dello stesso giorno in `osm/`, ZIP TINITALY in `dem/` con l'elenco `dem/all.txt`, Natural Earth in `ne/`, `water-polygons-split-4326.zip` come `water/water.zip`, `planetiler.jar` in `tools/`. Servono osmium-tool, GDAL, Java 25 e i pacchetti Python `osmium rasterio numpy pillow pmtiles mercantile shapely`.

    export BRIC_DATA=~/bric-data
    python tools/build_map.py                          # Liguria
    systemd-run --user --scope -p MemoryMax=40G python tools/regioni.py    # le altre 19 e il catalogo

Il limite di memoria serve: senza, un errore può chiudere l'intera sessione.

## Verifica degli sviluppatori Android
Pagine lette il 23 dicembre 2026: https://developer.android.com/developer-verification
- Le protezioni partono dal 30 settembre 2026 in Brasile, Indonesia, Singapore e Thailandia; estensione globale "nel 2027", senza mese né data per l'Italia.
- Da allora un'app non registrata si installa e si aggiorna solo con la procedura avanzata (attesa di un giorno) o via ADB.
- **Da fare a gennaio**: account gratuito "limited distribution" (fino a 50 dispositivi). Servono account Google con verifica in due passaggi, profilo pagamenti ed email di contatto. Poi si registra `it.bric.app` con un APK firmato con la chiave definitiva e si autorizza il suo telefono con un link o un QR.

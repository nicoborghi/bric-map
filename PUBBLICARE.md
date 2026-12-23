# Pubblicare Crêuza

## Prima volta
1. **Chiave**: `tools/crea_chiave.sh`, poi due copie della cartella `~/creuza-chiave`. Senza quella chiave non si aggiorna più l'app.
2. **Repository** (diventa pubblico):

       gh repo create nicoborghi/creuza-map --public --source . --push

3. **Segreti per la firma**: i due comandi stampati da `crea_chiave.sh`.
4. **Pagina del QR**:

       gh api -X POST repos/nicoborghi/creuza-map/pages -f 'source[branch]=main' -f 'source[path]=/docs'

5. **Mappa**. `--latest=false` è necessario: il QR scarica dalla release "latest", che deve restare quella dell'app.

       cd ~/creuza-data/out/liguria && echo liguria > catalogo.json
       gh release create mappe -R nicoborghi/creuza-map --latest=false --title "Mappe offline" --notes "© OpenStreetMap contributors (ODbL) · TINITALY/1.1 INGV (CC BY 4.0)" \
         catalogo.json liguria.json liguria.pmtiles liguria-rilievo.pmtiles liguria.graph liguria.dem liguria.poi

6. **Prima versione**: `git tag v1.0.0 && git push origin v1.0.0`. Actions compila, firma e pubblica. Poi prova il QR (`docs/qr.pdf`).

## Aggiornamenti
1. In `app/build.gradle.kts` aumenta `versionCode` di 1 e cambia `versionName`.
2. Scrivi le novità in `CHANGELOG.md` sotto `## x.y.z`: compaiono nell'app.
3. Se cambia il database: nuova migrazione in `Db.kt`, mai modificare `V1`, e un test.
4. Commit, push, `git tag vx.y.z && git push origin vx.y.z`.

## Verifica degli sviluppatori Android
Pagine lette il 23 dicembre 2026: https://developer.android.com/developer-verification
- Le protezioni partono dal 30 settembre 2026 in Brasile, Indonesia, Singapore e Thailandia; estensione globale "nel 2027", senza mese né data per l'Italia.
- Da allora un'app non registrata si installa e si aggiorna solo con la procedura avanzata (attesa di un giorno) o via ADB.
- **Da fare a gennaio**: account gratuito "limited distribution" (fino a 50 dispositivi). Servono account Google con verifica in due passaggi, profilo pagamenti ed email di contatto. Poi si registra `it.creuza.app` con un APK firmato con la chiave definitiva e si autorizza il suo telefono con un link o un QR.

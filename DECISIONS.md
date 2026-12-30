# Decisioni

**Android.** Kotlin, Compose, `minSdk` 26: Android 8 copre anche i Huawei meno recenti e offre font variabili e canali di notifica senza ripieghi. `targetSdk` 36. Solo `LocationManager`, nessun Play Services.

**Mappa: MapLibre Native 13.8.1 (BSD-2).** Legge PMTiles da file locale, disegna su GPU, stile unico per chiaro e scuro. Mapsforge 0.25 (LGPL-3) ha formato offline compatto, ma l'ultima versione è di aprile 2025. Consumi delle due **non misurati**: la scelta si basa su formato, licenza e manutenzione. In cammino a schermo spento la mappa è ferma, quindi il suo peso conta solo a schermo acceso.

**Sentieri: grafo su misura.** GraphHopper e BRouter calcolano percorsi per profilo; qui servono aggancio di una traccia intera, matita, segnavia per arco e bivi precalcolati, con lo stesso dato. Il grafo (77 MB) è mappato in memoria, senza caricamento. Confronto su documentazione e licenze, non con prove di velocità.

**Aggancio.** HMM con Viterbi e stato "fuori mappa". Tratti senza sentiero sotto 70 m non vengono segnalati.

**Avanzamento.** Filtro bayesiano su celle da circa 10 m lungo il percorso, nei due versi. Il movimento si misura in tempo di cammino previsto, così pendenza e passo personale separano i giri. "Sono qui" azzera le altre ipotesi.

**Strada fatta.** La traccia registrata nasce solo dalle misure (`Recorder.kt`) e non dal filtro di avanzamento, che può credere al verso sbagliato: nella 1.0.1 un'uscita di circa 10 km ne segnava 59. Kalman avanti e indietro per rumore e salti, poi Viterbi sul percorso per disegnare le curve. "Sono qui" sposta l'avanzamento ma non inventa strada dove il GPS ha misurato. Limite: un salto lungo più misure lente e plausibili a piedi non si riconosce.

**Luce.** Il sole si confronta con il profilo dei monti calcolato sul telefono dalle quote già scaricate, fino a 40 km: nessun dato in più nell'app. Vicino al bordo di una zona i monti oltre il confine mancano e l'app lo dice. Il bosco non è considerato.

**Giri ripetuti.** Le ripetizioni si dichiarano nel percorso: diventano un'unica distanza progressiva.

**Velocità.** Tobler per un fattore di profilo (0,85 Normale); 9 fasce di pendenza in scala logaritmica, con ritorno alla media personale dove i dati sono pochi. Impara solo da coppie di posizioni misurate, precise, senza pause, ambiguità o correzioni.

**Quote.** TINITALY 10 m ricampionato a 1 secondo d'arco. Rispetto a 3661 cime OSM la differenza mediana è -6,5 m: la media sulle celle abbassa le punte. Ombreggiatura precalcolata, curve ogni 50 m.

**Dati.** SQLite senza Room: poche tabelle, migrazioni esplicite. Posizioni ed eventi si aggiungono soltanto; stato, recupero e correzioni si ottengono rileggendoli con lo stesso motore.

**Servizio.** Foreground di tipo location avviato a schermo acceso, senza permesso di posizione in background. Se il sistema lo chiude e vieta il riavvio, una notifica chiede di riaprire l'app.

**Mappe.** Liguria nell'APK (`-PbundleMap`), quindi ogni aggiornamento pesa circa 300 MB. Sul repository solo Emilia-Romagna e Villach. Il resto lo prepara il telefono, area per area.

**Aree da OpenStreetMap.** Quattro domande a Overpass, due alla volta, su due server pubblici alternati; quote dalle Terrain Tiles. `Osm.kt` e `Tiles.kt` scrivono gli stessi cinque file delle mappe pronte: percorsi, ricerca e stile non cambiano. A Overpass arrivano solo il riquadro scelto e l'indirizzo IP. Non si scaricano tile da openstreetmap.org, che ne vieta l'uso offline.

**Icona.** All'alba, un sentiero a tornanti che disegna il monte. Tutte le versioni nascono da `tools/make_icon.py`.

**Release.** Tag e pubblicazione li fa Nicola, con `tools/pubblica.sh`.

# Decisioni

**Android.** Kotlin, Compose, `minSdk` 26: Android 8 copre anche i Huawei meno recenti e offre font variabili e canali di notifica senza ripieghi. `targetSdk` 36. Solo `LocationManager`, nessun Play Services.

**Mappa: MapLibre Native 13.8.1 (BSD-2).** Legge PMTiles da file locale, disegna su GPU, stile unico per chiaro e scuro. Mapsforge 0.25 (LGPL-3) ha formato offline compatto, ma l'ultima versione è di aprile 2025. Consumi delle due **non misurati**: la scelta si basa su formato, licenza e manutenzione. In cammino a schermo spento la mappa è ferma, quindi il suo peso conta solo a schermo acceso.

**Sentieri: grafo su misura.** GraphHopper e BRouter calcolano percorsi per profilo; qui servono aggancio di una traccia intera, matita, segnavia per arco e bivi precalcolati, con lo stesso dato. Il grafo (77 MB) è mappato in memoria, senza caricamento. Confronto su documentazione e licenze, non con prove di velocità.

**Aggancio.** HMM con Viterbi e stato "fuori mappa". Tratti senza sentiero sotto 70 m non vengono segnalati.

**Avanzamento.** Filtro bayesiano su celle da circa 10 m lungo il percorso, nei due versi. Il movimento si misura in tempo di cammino previsto, così pendenza e passo personale separano i giri. "Sono qui" azzera le altre ipotesi.

**Giri ripetuti.** Le ripetizioni si dichiarano nel percorso: diventano un'unica distanza progressiva.

**Velocità.** Tobler per un fattore di profilo (0,85 Normale); 9 fasce di pendenza in scala logaritmica, con ritorno alla media personale dove i dati sono pochi. Impara solo da coppie di posizioni misurate, precise, senza pause, ambiguità o correzioni.

**Quote.** TINITALY 10 m ricampionato a 1 secondo d'arco. Rispetto a 3661 cime OSM la differenza mediana è -6,5 m: la media sulle celle abbassa le punte. Ombreggiatura precalcolata, curve ogni 50 m.

**Dati.** SQLite senza Room: poche tabelle, migrazioni esplicite. Posizioni ed eventi si aggiungono soltanto; stato, recupero e correzioni si ottengono rileggendoli con lo stesso motore.

**Servizio.** Foreground di tipo location avviato a schermo acceso, senza permesso di posizione in background. Se il sistema lo chiude e vieta il riavvio, una notifica chiede di riaprire l'app.

**Mappa nell'APK.** Solo per le prove (`-PbundleMap`). Nella versione pubblicata si scarica, così gli aggiornamenti restano leggeri.

**Commit.** Solo locali; push, tag e release li fa Nicola.

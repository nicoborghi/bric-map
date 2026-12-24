# Stato al 24 dicembre 2026

## Testato in automatico (sul server, senza telefono)
- Scenari del brief nel simulatore, 12 semi casuali ciascuno: percorso a 8, andata e ritorno, 8 ripetute con GPS spento per 2 giri, anello, partenza a metà e verso opposto, salti GPS, deviazione vera, pausa pranzo.
- GPX (anche rovinati), aggancio, tratto assente da OSM, variante, tramonto, segnavia.
- Database: migrazione da una versione precedente, recupero di un'uscita interrotta, esporta/importa su database vuoto.
- Download della mappa da un server locale: interruzione, ripresa, file danneggiato.
- Schermate in italiano, inglese, tema scuro e schermo piccolo; stile controllato in un browser. Le immagini del README uniscono l'interfaccia dei test alla mappa disegnata dal browser, non da un telefono.
- Regioni: scaricamento, ripresa ed eliminazione da un server locale. Tappe: aggiunta, spostamento, inserimento ed eliminazione.

- "Scarica quest'area": server finti (occupati, risposte tronche, interruzione) e server veri (Marmolada, 24 × 24 km: 6,6 MB, 84 e 117 s, quasi tutti di attesa dei server). A Dobratsch e Portofino i km di sentieri, totali e segnati, coincidono con le mappe pronte; quote: differenza mediana -7 e +3 m. Preparazione 3 s sul server con 192 MB di memoria; sul telefono non misurata.
- Mappe pronte scaricate da GitHub e verificate con SHA-256; pagina online; test su GitHub Actions.

## Solo in simulazione
- Rilevamenti GPS all'ora, percorso lungo sintetico: Precisa 120, Equilibrata 30, Risparmio 12. Sul percorso reale San Rocco-San Fruttuoso: 120, 33, 17.
- Non misurati: wakeup, CPU del telefono, batteria.

## Da provare su telefono reale
Tutto il resto: avvio, mappa MapLibre, permessi, GPS, contapassi, schermo spento, chiusura da parte del sistema, matita al tocco, condivisione, foto della cartolina. Vedi `CHECKLIST.md`.

## Non verificabile prima della release
Pulsante "Scarica" della pagina, aggiornamento dentro l'app e controllo della firma.

## Bloccato in attesa di Nicola
- Prova sul telefono, poi `tools/pubblica.sh`.
- Modello e versione Android del telefono di destinazione, per rifinire le istruzioni sulla batteria.
- Testo della dedica (`tools/make_dedica.py`), da tenere fuori dal repository.
- Licenza del codice: non scelta. Senza, il repository è leggibile ma non riutilizzabile.

## Limiti noti
- Dopo una chiusura da parte del sistema la registrazione può ripartire solo riaprendo l'app.
- Il giro esatto, con GPS spento a lungo, può essere sbagliato: si corregge con "Sono qui".
- Il tramonto non considera i monti attorno.
- Un percorso a tappe non passa da un'area scaricata a un'altra. Le aree non hanno gli edifici, la ricerca funziona solo nelle zone installate e nelle città i dati possono essere troppi per il telefono.
- I server pubblici di OpenStreetMap sono spesso occupati: vanno bene per pochi utenti, non per una diffusione ampia. Segnavia e acqua ci sono solo dove OSM li riporta.
- Percorso di menu e nomi delle impostazioni di Samsung, Huawei, Xiaomi e Oppo non provati sui telefoni.

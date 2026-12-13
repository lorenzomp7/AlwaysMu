# Registro e privacy

Dettagli spostati così come sono da `AGENTS.md` (sezione «Struttura», 13/12/2026): testo libero da altre app, registro «Ultimi comandi» e diagnostica delle tracce.
Percorsi relativi a `app/src/main/java/com/alwaysmu/app/` salvo indicazione diversa.

- `FreeTextPolicy.kt`, `LiveStatus.kt`: testo libero da un'altra app (messaggio d'errore N° 41,
  titolo Spotify N° 27) solo per lo stato live in memoria: sanificato (via controlli, zero-width,
  bidi, caratteri tag e selettori di variazione; spazi compattati; scansione dell'ingresso al
  massimo 4096 punti di codice) e troncato per punti di codice con «…», mai nel registro
  condivisibile. `StatusText(live, persisted)`: `setStatus` è l'unico punto che scrive lo stato e
  separa le versioni — live col testo libero solo in `LiveStatus` (mostrato in `MainActivity` a
  controllo attivo, listener registrato in onResume/onPause, annuncio TalkBack come da
  `KEY_STATUS` senza doppio annuncio solo con un live nuovo presente: a live azzerato
  (stato generico, «Ferma» da app/notifica, clear in onCreate/onDestroy) solo refresh
  silenzioso senza cancellare l'«Attivo/Fermo» in attesa, il generico fresco lo annuncia
  `KEY_STATUS` o resta l'heading ritardato N° 62), generico senza testo libero in
  `prefs.lastStatus` e nella notifica; stato generico, «Ferma» e distruzione azzerano il
  live; pure e testate, guardie in
  `scripts/test_free_text_status.py`.
- Aggiornamento del 13/12/2026 (Piano N° 13): righe della playlist senza mai l'URI: `CMD` con
  dettaglio `P` («apertura della playlist scelta»), `LNCH` `PI`/`DIRECT` a invio accettato,
  `P_FAILED` («Apertura della playlist non riuscita») e `P_BLOCKED` («Playlist non aperta:
  AlwaysMu non può aprire l'app da qui»). L'URI non va nemmeno nello stato (guardia
  `scripts/test_playlist.py`).
- `EventLog.kt`: registro «Ultimi comandi» (ultimi 100 eventi, anche le righe `BRW` della ripresa,
  formato a righe, chiave `event_log`
  nel file di preferenze a parte `alwaysmu_diag` con `method_stats` e `diag_generation`; azzeramento
  per generazione, `DiagGeneration`, non per orario;
  tipo di uscita e, dal Piano N° 7 alla lettera, nome del dispositivo per OUT+, OUT- e LRN,
  pacchetti, orari, durate e codici chiusi), buffer in memoria, prima nota dopo
  la connessione, righe `QUIET` START|END solo ai cambi delle fasce di silenzio osservati dal
  controllo (Piano N° 16: il primo controllo di un'istanza inizializza lo stato senza riga, niente
  START duplicato al riavvio in fascia né END spurio fuori), righe `VOL` del volume alla
  disconnessione (Piano N° 30) e della ri-sincronizzazione Bluetooth (Piano N° 43,
  `NUDGE`/`NUDGE_FAILED` col target, skip non registrati), codici chiusi e
  indice/percentuale, mai dispositivi in quelle righe, e testi italiani delle righe
  (`EventLogFormat`); pura e testata.
- Aggiornamento del 13/12/2026 (Piano N° 7 alla lettera, «connessione/scollegamento uscita
  (tipo e nome)»): le righe `OUT+` e `OUT-` hanno anche il nome del dispositivo, e per
  coerenza la riga `LRN` della 24.
  - **Nome**: quello del dispositivo come lo dà Android, ripulito come nei profili
    (`DeviceProfiles.sanitizeName`: niente caratteri di controllo, spazi compattati, al massimo
    40 caratteri). Senza nome resta solo il tipo, come prima. Mai l'indirizzo; nessun nome per
    gli altri tipi di riga (`EventLog.NAMED`).
  - **Formato**: il nome va in una riga a parte subito dopo quella dell'evento,
    `atMs|NAME|nome`, codificato con `EventLog.encodeName` (`%`, `|`, a capo e caratteri di
    controllo come `%XX`, U+2028 e U+2029 come `%uXXXX`). Intestazione `AMLOG1` e righe degli
    eventi invariate: le righe salvate prima si leggono senza nome; una versione vecchia scarta
    la sola riga NAME (3 campi, codice sconosciuto) e mostra l'evento col tipo, come prima. Una
    riga NAME fuori posto (orfana, dopo un altro tipo, con orario diverso, doppia o con una
    codifica non valida) si ignora. Il testo scritto resta sempre sotto `MAX_RAW_CHARS`
    togliendo gli eventi più vecchi.
  - **Testi**: «Collegato: Bluetooth WH-1000XM4», «Scollegato: Bluetooth WH-1000XM4»,
    «Imparato: apro prima l'app su WH-1000XM4, l'audio usciva come una chiamata».
  - **Privacy**: il nome sta solo nel registro, nel file `alwaysmu_diag`, che da questa voce
    è escluso da backup e trasferimento come `alwaysmu_devices` (`res/xml/backup_rules.xml`,
    `res/xml/data_extraction_rules.xml`): dopo un ripristino registro, metodi ricordati e
    risultati delle prove ripartono vuoti. Non va in stato salvato, notifiche o log Android.
  - Test: `EventLogNameTest` (andata e ritorno, caratteri strani, righe vecchie, versione
    vecchia, righe fuori posto, tetto) e guardie del backup in `scripts/test_manifest.py`.
- `TrackCheck.kt` (pura e testata, Piano N° 22, solo diagnostica; dal 13/12/2026 al posto di
  `TrackResumePolicy.kt`, senza hash): `TrackInfo(title, artist, positionMs, durationMs)` solo in
  memoria, mai su disco, nel log Android, nel registro, nello stato o in una notifica.
  `compare(before, after, toleranceMs = 10_000)` → SAME, DIFFERENT_TRACK, RESTARTED, UNKNOWN:
  titolo normalizzato (trim, minuscolo, spazi compattati) uguale = stesso brano (artista diverso,
  se noto da entrambe le parti, = altro brano); senza titolo = UNKNOWN; RESTARTED solo per
  contenuti lunghi (durata ≥ 10 min, o durata ignota con partenza ≥ 10 min) che erano oltre la
  tolleranza e dopo la ripresa sono entro 10 s dall'inizio. `positionAt` porta la posizione
  riportata all'istante della lettura. `evaluate` dà la riga `TRK` con i codici di prima (stessi
  testi di `EventLogFormat`): prefisso P (letto prima del tentativo) o L (ultimo brano visto,
  stesso pacchetto, ≤ 24 h, stessa generazione diagnostica) + `SAME_TX_POS`, `SAME_TX_RST`,
  `DIFF_TX`, `UNK_NOIDENT`, `OTHER_APP`, `UNK_NOAFTER`, oppure `NUNK_NOBASE`; valore = fascia
  dello scarto di posizione (0 ignoto, 1 ≤ 10 s … 6 oltre 60 min). Stadio 1 a +5 s conclusivo
  solo con SAME, il resto allo stadio finale a +15 s. Una riga per tentativo comandato riuscito,
  solo completa con accesso alle notifiche; standard e completa senza accesso non leggono nulla.
  Lettura in `MusicController` (`trackSnapshot`/`trackRead`, `trackBaseline`, `updateLastTrack`):
  metadata letti solo lì (titolo o display title, artista o album artist, durata), nessun
  mediaId, sale o hash. Nel servizio cambiano solo i punti di chiamata (stadi, `evaluate`).
- `TrackWarnings.kt` (Piano N° 22): contatore per app delle riprese diverse (DIFFERENT_TRACK o
  RESTARTED a fine osservazione), chiave `track_warnings` nel file `alwaysmu_diag`, codec
  `AMTRK1|generazione` + righe `pacchetto|conteggio` (solo pacchetti validi e numeri 1–9999, al
  massimo 32 app); vale solo per la generazione diagnostica corrente, quindi «Azzera metodi
  ricordati e registro» lo azzera senza toccare `Prefs`. Mostrato nella diagnostica sotto il
  metodo ricordato come «Ripresa diversa: %1$d volte» (l'Excel chiede «⚠», ma la regola della
  voce 61 vieta i simboli). Test JVM `TrackCheckTest`; guardie sul cablaggio in
  `scripts/test_track_resume.py`.

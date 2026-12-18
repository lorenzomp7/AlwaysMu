# Registro e privacy

Dettagli spostati così come sono da `AGENTS.md` (sezione «Struttura», 13/12/2026): testo libero da altre app, registro «Ultimi comandi» e diagnostica delle tracce.
Percorsi relativi a `app/src/main/java/com/alwaysmu/app/` salvo indicazione diversa.

- `FreeTextPolicy.kt`, `LiveStatus.kt`: testo libero da un'altra app (messaggio d'errore N° 41,
  titolo Spotify N° 27) solo per lo stato live in memoria: sanificato (via controlli, zero-width,
  bidi, caratteri tag e selettori di variazione; spazi compattati; scansione dell'ingresso al
  massimo 4096 punti di codice) e troncato per punti di codice con «…», mai nel registro
  condivisibile, salvo l'eccezione dichiarata qui sotto (titolo Spotify, voce 27). `StatusText(live, persisted)`: `setStatus` (in `ServiceNotifier`, Piano N° 69, passo 6.5; il servizio ha solo due deleghe di una riga) è l'unico punto che scrive lo stato e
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
  dettaglio `P` («apertura della playlist scelta»), `LNCH` `PI`/`DIRECT` a invio accettato (DIRECT anche come riserva da Android 14 dopo un
  PendingIntent fallito),
  `P_FAILED` («Apertura della playlist non riuscita») e `P_BLOCKED` («Playlist non aperta:
  AlwaysMu non può aprire l'app da qui»). L'URI non va nemmeno nello stato (guardia
  `scripts/test_playlist.py`).
- `EventLog.kt`: registro «Ultimi comandi» (ultimi 200 eventi, anche le righe `BRW` della ripresa,
  formato a righe, chiave `event_log`
  nel file di preferenze a parte `alwaysmu_diag` con `method_stats` e `diag_generation`; azzeramento
  per generazione, `DiagGeneration`, non per orario;
  tipo di uscita e, dal Piano N° 7 alla lettera, nome del dispositivo per OUT+, OUT- e LRN
  (e, voce 27, titolo del brano per SPOT: vedi sotto),
  pacchetti, orari, durate e codici chiusi), buffer in memoria, prima nota dopo
  la connessione, righe `QUIET` START|END solo ai cambi delle fasce di silenzio osservati dal
  controllo (Piano N° 16: il primo controllo di un'istanza inizializza lo stato senza riga, niente
  START duplicato al riavvio in fascia né END spurio fuori), righe `VOL` del volume alla
  disconnessione (Piano N° 30) e della ri-sincronizzazione (Piano N° 43,
  `NUDGE`/`NUDGE_FAILED` col target, skip non registrati), codici chiusi e
  indice/percentuale, mai dispositivi in quelle righe, e testi italiani delle righe
  (`EventLogFormat`); pura e testata.
- Aggiornamento del 14/12/2026 (Piano N° 7, revisione della PR #21):
  - **200 eventi** (`MAX_EVENTS`). Il tetto `MAX_RAW_CHARS` è calcolato come se ognuno dei 200 eventi
    avesse il nome (`MAX_EVENT_LINE_CHARS` 151 + `MAX_NAME_LINE_CHARS` 260 per evento, più l'intestazione:
    82 206 caratteri: sovrastima sicura, il massimo reale, con i nomi solo su OUT+, OUT- e LRN, è più basso); il taglio in `write()` resta solo come sicurezza. Le righe salvate prima (fino a
    100 eventi, ERR 180000, NAME) si leggono uguali.
  - **Riga `SES`**: cambio di stato della sessione dell'app seguita, solo versione completa con
    accesso alle notifiche (standard e completa senza accesso: nessuna riga). `pkg` = app seguita,
    `value` = `PlaybackState.STATE_*`, mai titolo, artista o messaggio. Una riga per ogni stato nuovo
    dello stesso pacchetto, anche i passaggi e anche durante un tentativo, la prima osservazione
    compresa; mai per `STATE_ERROR` (c'è `ERR`, Piano N° 41), che però diventa l'ultimo stato visto.
    Logica in `SessionStateLog.kt`; testo «Stato della sessione di Spotify: in riproduzione (PLAYING)».
    Una versione vecchia scarta la riga (codice sconosciuto).
  - **Prima nota in ms**: «Prima nota 13200 ms dopo la connessione (…)» (`EventLogFormat.millis`).
  - **Schermata «Registro»** (`EventLogActivity`, non esportata) al posto della finestra: una riga per
    vista, date come intestazioni per TalkBack, Copia e Condividi; vuota con l'azzeramento in
    attesa (Piano N° 60): aprire «Ultimi comandi» esce dalla schermata principale, quindi l'azzeramento in attesa si compie in quel momento, «Annulla» non c'è più e il «Registro» si apre vuoto (`EXTRA_RESET_PENDING`).
  - Test: `SessionStateLogTest`, `EventLogScreenTest`, `EventLogTest`, `EventLogNameTest`, `EventLogFormatTest`.
- Aggiornamento del 13/12/2026 (Piano N° 7 alla lettera, «connessione/scollegamento uscita
  (tipo e nome)»): le righe `OUT+` e `OUT-` hanno anche il nome del dispositivo, e per
  coerenza la riga `LRN` della 24.
  - **Nome**: quello del dispositivo come lo dà Android, ripulito come nei profili
    (`DeviceProfiles.sanitizeName`: niente caratteri di controllo, spazi compattati, al massimo
    40 caratteri). Senza nome resta solo il tipo, come prima. Mai l'indirizzo; nessun nome per
    gli altri tipi di riga (`EventLog.NAMED`).
- Aggiornamento del 14/12/2026 (Piano N° 27, scelta di Lorenzo, **eccezione dichiarata** alla regola
  «mai testo libero nel registro»): le righe `SPOT` hanno anche il titolo del brano di Spotify,
  come il nome del dispositivo della voce 7.
  - **Titolo**: dal broadcast `metadatachanged`, ripulito da `FreeTextPolicy` (controlli, zero-width,
  bidi, tag) e di al massimo 40 caratteri (`SpotifyBroadcastPolicy.logTitle`), in una riga `NAME`
  a parte subito dopo la `SPOT` (`EventLog.NAMED`, formato AMLOG1 invariato: una versione vecchia scarta la
  riga NAME e legge la SPOT). Mai in `detail` o `pkg`; una riga anche al cambio di brano, al massimo una
  ogni 30 s e solo a controllo attivo. Testo: «Spotify (broadcast): in riproduzione · <titolo>».
  - **Resta fuori**: stato salvato (`prefs.lastStatus`), notifica, log Android, artista e album. Il
  file `alwaysmu_diag` è già escluso da backup e trasferimento; il registro condiviso a mano porta
  però il titolo, come porta il nome del dispositivo.
  - **Formato**: il nome va in una riga a parte subito dopo quella dell'evento,
    `atMs|NAME|nome`, codificato con `EventLog.encodeName` (`%`, `|`, a capo e caratteri di
    controllo come `%XX`, U+2028 e U+2029 come `%uXXXX`). Intestazione `AMLOG1` e righe degli
    eventi invariate: le righe salvate prima si leggono senza nome; una versione vecchia scarta
    la sola riga NAME (3 campi, codice sconosciuto) e mostra l'evento col tipo, come prima. Una
    riga NAME fuori posto (orfana, dopo un altro tipo, con orario diverso, doppia o con una
    codifica non valida) si ignora. Il testo scritto resta sempre sotto `MAX_RAW_CHARS`
    (calcolato come se ogni evento avesse il nome, il taglio degli eventi più vecchi è solo una sicurezza).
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
  `compare(before, after, playedMinMs, playedMaxMs, toleranceMs = 10_000)` → SAME,
  DIFFERENT_TRACK, RESTARTED, BACK, FORWARD, UNKNOWN: titolo normalizzato (trim, minuscolo,
  spazi compattati) uguale = stesso brano (artista diverso, se noto da entrambe le parti, = altro
  brano); senza titolo = UNKNOWN. La posizione osservata si confronta con quella attesa (posizione
  alla pausa più la riproduzione dall'aggancio della musica, `playedMinMs`, e dall'inizio del
  tentativo, `playedMaxMs`): entro 10 s = SAME; RESTARTED per contenuti lunghi (durata ≥ 10 min,
  o ignota con pausa ≥ 10 min) pausati oltre 10 s e ripresi entro 10 s dall'inizio; altrimenti
  BACK o FORWARD. `chooseBaseline` sceglie il riferimento
  (pacchetto uguale, titolo noto, ≤ 24 h, stessa generazione diagnostica): il brano visto in
  PAUSED, che una ripresa non sovrascrive, salvo che l'ultimo visto sia più recente e di un altro
  brano (allora vale l'ultimo visto); altrimenti la lettura a inizio tentativo. Il riferimento cede
  alla lettura se è lo stesso brano più avanti; se non era più seguito (l'app seguita è cambiata)
  vale solo con lettura assente o lo stesso brano fermo a 0. `positionAt` porta la posizione riportata all'istante della lettura. `evaluate` dà
  la riga `TRK`: prefisso P (letto prima del tentativo) o L (riferimento salvato: pausa o ultimo in riproduzione) + `SAME_TX_POS`,
  `SAME_TX_RST`, `SAME_TX_BACK`, `SAME_TX_FWD`, `DIFF_TX`, `UNK_NOIDENT`, `OTHER_APP`,
  `UNK_NOAFTER`, oppure `NUNK_NOBASE`; valore = posizione di ripresa in ms (< 7 = nessuna posizione; le righe
  vecchie con fascia 0-6 si mostrano senza posizione). Nel registro «Ripresa diversa · »
  precede solo `DIFF_TX` e `SAME_TX_RST` (`WARNING_OUTCOMES`, anche nel contatore); indietro e
  avanti si registrano senza avviso; il testo aggiunge «ripreso a MM:SS» (anche oltre l'ora). Stadio 1 a +5 s
  conclusivo solo con SAME, il resto allo stadio finale a +15 s. Una riga per tentativo
  riuscito (comandato o ripartito da solo) e per la prima ripresa da sola dopo la connessione,
  solo se l'app scelta era ferma alla connessione e la ripresa è tempestiva (riferimento letto
  alla connessione per lo stesso pacchetto, `TrackReferenceStore`; `TrackCheck.observes`; un tentativo
  partito da solo solo se suona l'app scelta), solo completa con accesso alle notifiche; standard e completa senza
  accesso non leggono nulla.
  Lettura in `MusicController` (`trackSnapshot`/`trackRead`, `isSessionPlaying`, `trackBaseline`, `updateLastTrack`):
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

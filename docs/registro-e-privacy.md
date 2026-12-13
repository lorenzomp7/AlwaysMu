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
- `EventLog.kt`: registro «Ultimi comandi» (ultimi 100 eventi, anche le righe `BRW` della ripresa,
  formato a righe, chiave `event_log`
  nel file di preferenze a parte `alwaysmu_diag` con `method_stats` e `diag_generation`; azzeramento
  per generazione, `DiagGeneration`, non per orario;
  solo tipo di uscita, pacchetti, orari, durate e codici chiusi), buffer in memoria, prima nota dopo
  la connessione, righe `QUIET` START|END solo ai cambi delle ore di silenzio osservati dal
  controllo (Piano N° 16: il primo controllo di un'istanza inizializza lo stato senza riga, niente
  START duplicato al riavvio in fascia né END spurio fuori), righe `VOL` del volume alla
  disconnessione (Piano N° 30) e della ri-sincronizzazione Bluetooth (Piano N° 43,
  `NUDGE`/`NUDGE_FAILED` col target, skip non registrati), codici chiusi e
  indice/percentuale, mai dispositivi, e testi italiani delle righe
  (`EventLogFormat`); pura e testata.
- `TrackResumePolicy.kt` (pura e testata, Piano N° 22, solo diagnostica): una riga `TRK` per
  tentativo comandato riuscito, solo completa con accesso alle notifiche; standard bit-identica
  (nessuna lettura di sessione/metadata) e completa senza accesso identica (nessuna riga).
  Fuori perimetro: seek/skip/playFromMediaId, statistiche per app e `method_stats` invariati,
  verdetto di successo invariato, SELF/STILL_STARTING non osservati (solo `finishPlaying` con
  `budget.steps` non vuoto), nessuna preferenza/permesso/componente/manifest/stringa UI e nessun
  opt-in dedicato (trasparenza in README). mediaId opzionale e non affidabile, mai unico:
  incrociato col testo per misurarne la stabilità (ID_UNSTABLE/ID_REUSED), niente
  `activeQueueItemId`. Snapshot puro senza android (`TrackSnapshot`: pkg, stato, istante
  elapsed, epoca sale, hash mediaId/testo, hasArtist, durata/posizione effettive, ambiguous;
  textHash «titolo» o «titolo:artista»); `MusicController.trackSnapshot` con guardie
  `HAS_MEDIA_LISTENER && hasNotificationAccess` prima di qualunque lettura, filtro pacchetto
  esatto, preferenza sessione seguita poi PLAYING locale > PLAYING > PAUSED locale > PAUSED >
  altri, due pari grado con identità diverse = ambiguous; metadata solo lì (MEDIA_ID, TITLE
  fallback DISPLAY_TITLE, ARTIST fallback ALBUM_ARTIST mai DISPLAY_SUBTITLE, DURATION getLong,
  niente album), stato/posizione/ultimo aggiornamento/velocità, eccezioni = null/campi assenti
  senza mai rompere il tentativo. Posizione effettiva pura: negativa ignota, PAUSED/STOPPED/
  BUFFERING così com'è (STOPPED 0 ignota), PLAYING estrapolata velocità [0,25, 4] tetto durata,
  aggiornamento >10 min ignota, velocità 0/anomala solo aggiornata ≤3 s, durata ≤0 ignota e
  posizione oltre durata+30 s = durata inaffidabile ignota. Baseline PRE in `startPlayback`
  dopo risoluzione pacchetto, prima di comandi e riga TRY, usabile con identità e vincente
  anche se differisce da LAST; LAST = ultimo PLAYING/PAUSED della sessione seguita in
  `MusicController`, aggiornato da `onMetadataChanged` (sola istantanea, nessun trigger) e
  `onPlaybackStateChanged`/aggancio (semantica onState ed errore N° 41 intatti), mai
  STOPPED/NONE/ERROR, valido stesso pacchetto, età ≤24 h, stessa generazione diagnostica ed
  epoca sale, azzerato a «Ferma»/onDestroy/cambio app seguita/revoca accesso; nessuna baseline
  = `NUNK_NOBASE` comunque. PRE e LAST-pausa confronto pieno sulla finestra tentativo +
  osservazione, LAST-play grossolano (solo RST dopo ≤10 s/confronto ≥120 s, BACK delta <−120 s,
  altrimenti UNKPOS, mai SAME_POS). Osservazione armata in `finishPlaying` solo comandato +
  accesso, token dedicato con attemptSeq/pacchetto/baseline/istanti/generazione: stadio 1 +5 s
  conclusivo solo stesso coerente/indietro/avanti (e NOBASE), stadio 2 +15 s per DIFF/RST/
  sconosciuti/incompleti, solo esito finale in una riga; PAUSED dopo accettabile,
  STOPPED/ERROR/assente finale UNK_NOAFTER, altra app in riproduzione OTHER_APP; annullamento
  senza riga a nuovo tentativo/«Ferma»/onDestroy/chiamata/inizio quiet/perdita uscita/cambio
  app/revoca/azzeramento diagnostica, nessun wake lock (solo postDelayed), `log` + `flushLog`
  con generazione del buffer. Identità: id+testo uguali SAME_ID, id diverso/testo uguale
  ID_UNSTABLE stesso, id uguale/testo diverso ID_REUSED non provata, entrambi diversi DIFF_ID
  salvo fine naturale; solo id debole, solo testo titolo obbligatorio, artista entrambi deve
  coincidere, artista da una parte titolo+durata, durate entrambe con scarto >max(2 s, 1%) =
  UNK_DURDIFF, assente UNK_NOIDENT, ambigua UNK_AMBIG; normalizzazione NFKC, minuscolo
  locale-indipendente, spazi compattati, trim, tetto scansione 1024/campo, senza rimuovere
  feat/remaster/punteggiatura. Posizione stesso brano: SAME_POS delta in [−10 s, finestra+40 s],
  RST dopo ≤10 s/confronto ≥60 s/delta ≤−50 s, BACK delta <−10 s non RST, FWD oltre
  finestra+40 s; residuo confronto ≤finestra+15 s e altro brano = NEXT_ENDED, stesso brano con
  residuo piccolo e dopo piccolo = SAME_POS repeat-one; live con durate entrambe ignote e
  posizione ignota/>12 h = SAME_*_LIVE; testi «osservato», mai accusa. Privacy: titolo/artista/
  mediaId mai persistiti, in log Android, registro, stato o notifica, solo input transitorio in
  `MusicController`; in memoria solo SHA-256 con sale casuale di processo 16 byte SecureRandom
  mai persistito e hash mai scritti, epoca nuova a controller ricreato (baseline non
  confrontabili = UNK_NOIDENT), hash anche per mediaId; riga solo pacchetto, codice e fascia
  (detail prefisso P/L/N + esito ≤16, AMLOG1 invariato; value fascia |delta| 1 ≤10 s, 2 ≤30 s,
  3 ≤2 min, 4 ≤10 min, 5 ≤60 min, 6 oltre, altrimenti 0; RST fascia della posizione persa),
  niente posizione assoluta. Test JVM `TrackResumePolicyTest` (posizione effettiva, matrice
  identità/posizione, confini restart/repeat/fine naturale/LAST/live/baseline/codici/fasce) e
  `EventLogFormatTest`; guardie in `scripts/test_track_resume.py` (chiavi metadata solo in
  `MusicController`, nessun seek/skip/playFromMediaId, nessuna variabile titolo/artista/mediaId
  in log/registro/prefs/stato, guardie HAS+accesso prima dell'istantanea, detail policy =
  `EventLogFormat`, nessun manifest/prefs/stringhe). Resta prova su Pixel 9a e decisione di
  Lorenzo su un'eventuale azione correttiva futura: punto non spuntato.

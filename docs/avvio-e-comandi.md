# Avvio della musica e comandi

Dettagli spostati così come sono da `AGENTS.md` (sezione «Struttura», 13/12/2026): servizio, rilevamento della musica, tentativi di avvio, metodi di play, apertura dell'app e risvegli.
Percorsi relativi a `app/src/main/java/com/alwaysmu/app/` salvo indicazione diversa.

- `MusicWatchdogService.kt`: servizio in primo piano, controllo periodico, tentativi di avvio.
- `CallLikeLearnPolicy.kt` (Piano N° 24, pura e testata): se a musica partita l'audio esce come
  una chiamata (Bluetooth HFP/SCO, `MusicController.isCallLikeAudio`) senza chiamata vera, sul
  dispositivo attivo, di qualunque tipo e anche senza comandi (solo nel tentativo di AlwaysMu), il
  profilo impara «apri prima l'app» (`openAppFirst` = true), solo se l'utente non ha ancora
  scelto (null); restano la chiamata vera, i 30 s dopo una chiamata e la conferma a 500 ms; una scelta manuale sì/no non si sovrascrive mai. Riga
  di registro `LRN` (`LogType.LEARN`, dettaglio `OPEN_FIRST`, valore = codice del tipo d'uscita,
  «Imparato: apro prima l'app su questo dispositivo (audio come una chiamata)»), notifica una
  volta sola (canale `relaunch_failures`, id 5) col tipo d'uscita e mai il nome del dispositivo;
  sostituisce l'avviso «⚠ audio in modalità chiamata».
  Piano N° 53 (volume chiamata): con le stesse due letture (`voiceVolumeCandidate`,
  `confirmVoiceVolume`: audio come una chiamata, nessuna chiamata vera, non entro 30 s dalla fine di una,
  stesso dispositivo e musica che suona, anche con «apri prima l'app» già scelto o imparato) la stessa
  percentuale del volume scelto si applica anche a `STREAM_VOICE_CALL` (`MusicController.applyVoiceCallVolume`,
  indice tra minimo e massimo del flusso, `VolumeMath.indexInRange`) e riga `VOL` `CALL_STREAM` (o
  `CALL_STREAM_FAILED` se il sistema rifiuta, il volume è fisso o il massimo del flusso non è valido: `VolumeMath.voiceCallIndex`). Il volume della chiamata resta com'è quando l'audio
  torna normale o allo scollegamento: nessun ripristino (scelta di Lorenzo, 16/12/2026), e vale anche
  per le telefonate vere.
- `NoMusicStatus.kt` (Piano N° 61, pura e testata): testo di stato «Nessuna musica dopo il play
  su %1$s: controlla che ci sia qualcosa da riprendere» con l'azione da fare (`NoMusicHint`: concedi «Mostra sopra altre app», attiva
  l'accesso alle notifiche); testi del servizio in `strings.xml` senza simboli.
- `MusicController.kt`: rilevamento musica, volume, comandi play, apertura app (API Android).
- `PlaybackUsagePolicy.kt`: usage dei player attivi (solo standard, `getActivePlaybackConfigurations`,
  che riporta anche i player in pausa o fermi): servono solo ad attribuire a media o giochi l'audio che
  suona davvero (`isMediaOrGameAudio`, solo con `isMusicActive`); con la fase STOPPED non bloccano mai
  l'avvio, non annullano un tentativo e non fermano `probeStream`; pura e testata.
- `SpotifyBroadcastPolicy.kt`: broadcast `playbackstatechanged` di Spotify (solo standard, ricevitore
  esportato registrato dal servizio): vale «suona» solo entro 60 s dall'ultimo `playing=true`, col
  flusso musica attivo e con Spotify installato, altrimenti lo stato scade; serve solo ad attribuire
  l'audio locale a Spotify, mai a bloccare un avvio né ad anticipare il controllo; residuo Piano
  N° 27: anche `metadatachanged`, solo extra `track` sanificato e troncato a 80 caratteri
  (`FreeTextPolicy`), titolo solo in memoria nel controller e solo nello stato live
  «Spotify: <titolo>» (`LiveStatus`) finché il segnale di riproduzione è valido (mai artista/album,
  mai nel generico persistito `prefs.lastStatus`, nella notifica o in log Android, e nel registro
  solo come riga `NAME` di 40 caratteri (eccezione dichiarata in docs/registro-e-privacy.md);
  un nuovo titolo si mostra subito nello stato «in riproduzione» (`titleRefresh`, `playingStatusText`);
  in pausa il titolo resta in memoria per la ripresa, a «Ferma»/servizio distrutto si azzera);
  broadcast ignorati a controllo fermo, sticky alla registrazione interrogati per singola
  azione (`ContextCompat.registerReceiver(this, null, IntentFilter(azione),
  ContextCompat.RECEIVER_EXPORTED)` per `playbackstatechanged` e `metadatachanged`: la
  registrazione col filtro a due azioni restituisce un solo Intent sticky, o stato o
  titolo, mai entrambi; anche l'interrogazione sticky vuole il flag, la forma nuda senza
  flag con targetSdk 35 su azioni non di sistema rischia `SecurityException` su Android
  14+) che seminano stato/dedup e titolo senza riga; nel registro righe `SPOT` con codice chiuso PLAY|PAUSE ai cambi di stato o di brano, al massimo
  una ogni 30 s e solo a controllo attivo contro gli spam da broadcast falsi; suggerimento
  «Device Broadcast Status» in «App musicale» visibile solo nello standard; pura e testata,
  guardie in `scripts/test_spotify_broadcast.py` e `scripts/test_free_text_status.py`.
- `NotificationSessionRegistry.kt`: sessioni multimediali recuperate dalle notifiche (solo completa,
  `MediaListenerService`): token per chiave della notifica, aggiunti, tolti e sostituiti in blocco,
  aggiunti alle sessioni attive in `MusicController`; pura e testata.
- `NotificationPlayPolicy.kt`: Play dalla notifica (Piano N° 12, solo completa, senza
  opzione per app: la chiave `notification_play_pkgs` non è più letta né scritta e resta nel
  file per il downgrade; `notificationPlayEnabled()` vale `BuildConfig.HAS_MEDIA_LISTENER`):
  metodo separato N (`PlayMethod.NOTIFICATION`/`StartMethod.NOTIFICATION`), ordine completa SNRBKL e
  standard SRBKL invariato (preferito N salvato ignorato nella standard, statistiche N
  conservate nel codec AMMETH1 invariato, nessuna casella); classificazione
  pura fail-closed dei soli pulsanti delle notifiche dell'app scelta con MediaStyle o con
  pulsanti, su due livelli (scelta dichiarata: se l'app ha almeno una notifica multimediale
  valgono solo quelle; le notifiche con soli pulsanti valgono solo se di multimediali non ce ne
  sono, e lì un titolo non riconosciuto non basta: solo titolo Play esatto o titolo vuoto con
  icona Play; un Pause in una qualsiasi notifica con pulsanti dell'app blocca tutto, così un
  «Play radio» promozionale o il «Play» di un download non rendono N ambiguo) (filtro pacchetto esatto prima dei pulsanti in `MusicController`, mai titolo/testo
  della notifica né content/delete/fullScreenIntent): «titolo o icona», cioè titolo Play esatto
  da whitelist multilingue normalizzata, titolo vuoto con icona Play, oppure titolo non
  riconosciuto (altra lingua, al massimo 64 caratteri) con icona Play e nessuna parola vietata
  (`FORBIDDEN_TITLE_TOKENS`: quelle delle icone più all, tutto, tutti, playlist, google,
  successivo, precedente, casuale, casualmente, ripeti, radio, mix, inizio, episodio, ascolta;
  confronto a parole intere, quindi una parola non in elenco passa); esattamente un candidato con
  PendingIntent creato dalla stessa app e senza RemoteInput, un Pause riconosciuto in
  qualsiasi notifica dell'app blocca tutto; snapshot solo da
  `MediaListenerService.activeNotificationsSnapshot` (istanza WeakReference, guard
  `HAS_MEDIA_LISTENER`, nessun trigger da notifica né polling), ri-scansione subito
  prima di `PendingIntent.send()` senza fill-in; fail-closed sulle eccezioni
  (qualsiasi `Exception` nella mappatura = lista vuota, qualsiasi eccezione
  all'invio = false) e guardia finale dopo la ri-classificazione, immediatamente
  prima dell'invio (`!isInCall()` e fase STOPPED nel controller; nel servizio
  guardia fresca attivo/fuori silenzio/solo completa, budget e CMD N già
  registrati accettabili); tetto separato 1 che non consuma i
  2 PLAY normali (massimo 7 comandi solo con N usato nella completa, altrimenti 6;
  PLAY_PAUSE di riserva anche dopo il solo N, mai Play dalla notifica per il PLAY_PAUSE),
  passo dopo il primo PLAY fallito prima di ripresa/apertura se N precede L nel piano
  (verifica 4 s, nessuna scansione preliminare ridondante nel passo: disponibilità
  verificata da `sendPlay`), post-apertura N evitato se già usato, budget e CMD N prima dell'invio;
  mai titolo/icona in registro, stato, notifica o log Android (solo conteggio a fine
  tentativo); pura e testata, guardie in `scripts/test_notification_play.py`.
- `SessionCheckPolicy.kt`, `SessionErrorPolicy.kt` (completa, sessione dell'app scelta): solo ERROR e
  il cambio della sessione o dell'app seguita anticipano il controllo subito; PAUSED, STOPPED e sessione
  sparita (NONE) programmano un controllo dopo 5 s (Piano N° 15, `stopCheckDelayMs`: fuori da tentativi,
  con servizio attivo, mai con una pausa attiva, mai con una pausa dell'utente appena fatta se la
  pausa automatica è spenta, mai se un controllo è già previsto entro 5 s; il controllo passa dalle
  guardie di sempre, `SnoozePolicy` compresa); `MusicController` ri-aggancia la sessione dell'app
  seguita a ogni cambio delle sessioni attive (`OnActiveSessionsChangedListener`, tolto in `onDestroy`
  con `stopWatchingSessions`) e avvisa NONE se sparisce; `recheckDelayMs`: se torna PLAYING con il controllo a 5 s in coda si riprogramma a ×4, e dopo una pausa dell'utente con pausa automatica spenta un controllo più lontano di un intervallo torna all'intervallo; mentre suona l'intervallo si allunga ×4
  (`IdleCheckPolicy`, anche con «volume sempre» o tetto). Nella standard il controllo dopo lo stop
  resta quello del callback del flusso audio. ERROR annulla il tentativo in corso; finché l'app scelta è in errore nessuna apertura (L, U, «apri
  prima», avviso di ripartenza), senza limite di tempo (`errorSince`, solo in memoria): riprove senza
  aprire dopo 1, 2, 5, 15, 30 min (`SessionErrorPolicy.decide`, `RelaunchBackoff.sessionErrorRemainingMs`),
  notifica del punto 20 una sola volta dopo 5; Piano N° 41: `errorMessage` letto solo dalla sessione dell'app scelta (callback della sessione seguita e
  `MusicController.selectedSessionErrorMessage`), sanificato e troncato a 120 caratteri
  (`FreeTextPolicy`, via controlli/bidi/tag, spazi compattati) solo per lo stato live in memoria
  «<app>: <messaggio>» (`LiveStatus`; generico persistito e notifica «<app>: errore dell'app»,
  come senza messaggio), mai nel registro né in log Android: nel registro una sola riga `ERR` per
  episodio con codice chiuso MSG|NONE e value 0, unico punto `updateSessionError` (callback
  e controllo, dedup sulla transizione di `errorSince`); pure e testate, guardie in
  `scripts/test_session_error.py` e `scripts/test_free_text_status.py`.
- `PlaybackPhase.kt`, `StartupVerify.kt`: fase della riproduzione (suona, sta partendo con
  caricamento o connessione, ferma) e verifica a passi di 500 ms dopo ogni comando (fino a 8 s se
  sta partendo), attesa iniziale di 6 s per le app note auto-riprendenti e 3 s per le altre; pure
  e testate.
- `AttemptBudget.kt`: tetto ai comandi per tentativo (2 PLAY normali, 1 Play dalla
  notifica con tetto separato solo completa, 1 ripresa senza aprire l'app,
  1 apertura (L o pagina scelta U Piano N° 33, stesso tetto `launches + urls < 1`),
  1 PLAY_PAUSE di riserva solo con l'opzione dell'app, 1 ricerca vuota
  play-from-search oppure 1 apertura della playlist (Piano N° 13, stesso slot, secondo
  l'azione del dispositivo, senza scelta niente), dopo un'apertura L e mai dopo U:
  al massimo 7 comandi
  solo se N è usato nella completa, altrimenti 6), scelta del metodo di play
  (`PlayMethods.pick` null se esaurito, mai ripiego K fuori budget), esito del tentativo
  (l'attesa tra due aperture è in `RelaunchBackoff`),
  blocco della riserva dopo un PLAY_PAUSE inutile
  (`PlayPauseLock`, fino alla musica vista partire o a una connessione), passi del tentativo in
  ordine (`AttemptStep`); pura e testata.
- `RelaunchBackoff.kt`: attesa persistente tra due aperture dell'app (chiavi `relaunch_failures`,
  `last_relaunch_attempt_at`, `relaunch_failure_notice_sent`): mai prima di 5 min dalla precedente,
  anche con 0 fallimenti e dopo un'apertura finita in caricamento o annullata (come la 1.0.13); sopra,
  il backoff dopo le aperture senza musica (1, 2, 5, 15, 30 min, quindi 5, 5, 5, 15, 30 min effettivi).
  Azzerata solo da un tentativo riuscito, quando suona l'app scelta (`resetsOnMusicSeen`, non un
  video o un vocale) o da una connessione vera; dopo 5 fallimenti mostra un'azione consigliata e
  invia una sola notifica per serie di fallimenti; pura e testata.
  Attesa per la rete (Piano N° 26, f256441, ea8195b, 49cd309): campo `offlineUntilMs` dello
  stato, persistente nella chiave `relaunch_offline_until_ms` (ora reale di fine, 0 = nessuna,
  file delle preferenze principali come gli altri campi). `onOfflineFailure` mette solo
  `offlineUntilMs = now + OFFLINE_WAIT_MS` (30 min): contatore, `lastAttemptAtMs` e
  `noticeSent` non cambiano, quindi l'attesa per la rete non porta mai alla notifica dei
  fallimenti. `canLaunch` e `remainingMs` ne tengono conto (`offlineRemainingMs`; un orologio
  tornato indietro di oltre 30 min la annulla; con la rete ancora assente si rinnova, `renewedOfflineWait`). Si toglie a **ogni ONLINE** mentre è attiva,
  qualunque sia lo stato prima (anche OFFLINE → UNKNOWN → ONLINE:
  `NetworkPolicy.clearsOfflineWait`), dal callback di rete e dal cancello di `runCheck`, con un
  ricontrollo subito (`NetworkPolicy.recheckOnOnline`); il ritorno della rete
  (`RelaunchBackoff.onNetworkOnline`) toglie solo `offlineUntilMs`, il minimo di 5 min e il
  contatore restano. `clearRelaunchBackoff` (connessione vera, musica dell'app scelta) azzera
  tutto, attesa per la rete compresa. Test `RelaunchBackoffTest`, `NetworkPolicyTest`, guardia
  `scripts/test_offline_content.py`.
  Correzione fix/26: senza rete si fa **un tentativo** (al massimo un'apertura), e solo se fallisce
  con rete assente parte l'attesa per la rete. Il cancello di `runCheck` blocca con
  `NetworkPolicy.blocksStart(waits, stato, attesa)` solo se l'attesa è già messa
  (`RelaunchBackoff.offlineWaitSet`, `offlineUntilMs > 0`, letta dopo `onNetworkSeen`, anche con i
  30 min scaduti); a scadenza con la rete ancora OFFLINE `renewedOfflineWait` la rinnova, quindi
  nessun nuovo tentativo né apertura per tutta la modalità aereo (decisione di Lorenzo del
  14/12/2026). Il rinnovo vale solo con la rete certamente assente (`NetworkPolicy.keepsOfflineWait`,
  solo OFFLINE): con UNKNOWN (Wi-Fi mai validato) l'attesa scade al massimo 30 min dopo l'ultimo
  OFFLINE visto, poi al massimo un'apertura e, se fallisce, il backoff della voce 20 (non conta
  come fallimento senza rete). Limite raro dichiarato: un UNKNOWN di passaggio al primo controllo
  dopo la scadenza può far riaprire l'app una volta. Musica locale vista suonare con l'attesa già
  messa e fuori da una chiamata (`NetworkPolicy.musicClearsOfflineWait`): toglie solo
  `offlineUntilMs` (come `onNetworkOnline`: minimo di 5 min e contatore restano) se suona l'app
  scelta riconosciuta (`playingPackage` uguale, senza limite di tempo) oppure, nello standard dove
  `playingPackage` è null, solo se parte entro 30 s (`LATE_START_MS`, la stessa soglia di
  `finishStillStarting`) dalla fine del tentativo (`attemptEndedAtMs`): è la musica scaricata
  partita dopo gli 8 s di verifica. Un video, un gioco o un vocale più tardi non la tolgono, e
  con un'altra app riconosciuta che suona l'attesa resta. **Limiti residui**: se la musica
  scaricata parte oltre 30 s l'attesa resta; se un audio estraneo parte entro 30 s dal tentativo
  c'è al massimo un'apertura in più. Il tentativo senza musica che mette
  l'attesa è NO_MUSIC o STILL_STARTING (`NetworkPolicy.endsWithoutMusic`). **Limite dichiarato**:
  un tentativo CANCELLED (errore di sessione, voce 41, numero più alto: prevale) non mette
  l'attesa per la rete e segue il backoff normale. Si riprende con ONLINE, una connessione vera
  o la musica dell'app scelta. Test `NetworkSenzaReteTest`, `Qa26SenzaReteTest`.
- `BrowserResume.kt`: ripresa senza aprire l'app (Piano N° 8 e 50): scelta del servizio esportato
  classico o Media3 (`BrowserPicker`, al massimo 2), decisione al collegamento, secondo servizio dopo
  un rifiuto rapido, tetto di 4 s, codici `BRW` del registro; collegamento tenuto dopo «ancora in
  caricamento» (tetto 35 s), controllo della fermata alla chiusura dopo 3 s (`DROP`, verdetto «R ko»
  a posteriori con `MethodRanker.afterDrop`), due caricamenti di fila dopo la ripresa = R ko
  (`StillStartingStreak`), fermate entro 10 s dalla chiusura non sono pause dell'utente
  (`quietAfterClose`), snapshot della ripresa «suona» solo col flusso locale; pura e testata. Le chiamate Android
  (MediaBrowser con `EXTRA_RECENT`, `prepare()` + `play()`) stanno in `MusicController`.
- `MethodRanker.kt`: 6 metodi nella completa (S sessione, N Play dalla notifica, R ripresa,
  B tasto all'app, K tasto di sistema, L apertura; ordine SNRBKL), 5 nella standard
  (SRBKL, `includeNotification=false` in `order`/`isExploration`/`summary`, preferito N
  ignorato ma statistiche conservate);
  metodo di play ricordato per app (prima l'ultimo riuscito, dimenticato dopo 3
  fallimenti di fila, ordine standard ogni 10 tentativi; l'apertura dell'app per prima solo dopo 2
  successi di fila, `launchFirst`) e formato a righe delle statistiche (`MethodStatsCodec`, chiave
  `method_stats`, AMMETH1 invariato; i dati della 1.0.12 senza R restano validi, una
  versione vecchia senza N scarta le voci N e il preferito N diventa nullo); la pagina
  scelta U (Piano N° 33) non è un metodo ricordato: `judge` la tratta come Q non
  classificata ma segna l'apertura avvenuta (PLAY dopo non premiano S/B/K, successo U
  non premia L/preferito/apertura anticipata, fallimento non penalizza L); pura e testata.
- `ReceiverPicker.kt`: tasti multimediali (`MediaKeys`) e scelta del ricevitore MEDIA_BUTTON
  esportato a cui inviare il tasto all'app; pura e testata.
- `StartupHold.kt`: attesa all'avvio del servizio (Piano N° 37): motivo dell'avvio (`StartReason`
  nell'extra `EXTRA_REASON`: utente, boot, aggiornamento, riavvio di Android), due fini separate:
  nessun avvio per 12 s dopo il boot (solo in memoria) e per un intervallo dopo un aggiornamento (una
  connessione che toglie le pause toglie solo questa; salvata col numero di boot nelle chiavi
  `startup_update_until_elapsed` e `startup_update_boot`, `restoreUpdate`), cancello d'avvio dopo la
  finestra di tolleranza (`StartGate`, `StartBlock`) e ricontrollo alla fine dell'attesa (almeno 1 s);
  pura e testata.
- Aggiornamento del 13/12/2026 (Piano N° 26, ondate 2 di A e B, 7a4bf84 e 82ae123): il servizio
  aspetta la rete per **tutte le app tranne quelle segnate «Ha contenuti scaricati»**
  (`NetworkPolicy.waitsForNetwork(prefs.hasOfflineContent(app))`, nei tre punti che prima
  leggevano l'opzione globale: ricontrollo al ritorno della rete, cancello dell'avvio, apertura nel
  tentativo). Nell'interfaccia la casella globale «Aspetta la connessione» non c'è più; al suo
  posto la casella per app «Ha contenuti scaricati» in «App musicale» (`offline_content_pkgs`).
  **Cambio del comportamento di default**, voluto dalla voce dell'Excel e dichiarato come
  deviazione: il vecchio valore di `network_aware_retry` è ignorato (resta in `Prefs` solo come
  costante di versioni precedenti), quindi chi l'aveva spento (era il default) ora ha l'attesa
  della rete per ogni app senza la casella: con la rete certamente assente AlwaysMu fa un
  tentativo, poi aspetta e riprova quando la rete torna (correzione fix/26). UNKNOWN resta fail-open. Guardia
  `scripts/test_offline_content.py`, regola nei test JVM `NetworkPolicyTest`. Descrizione di
  partenza (l'opzione globale descritta qui sotto non esiste più):
- `NetworkPolicy.kt`: retry consapevole della rete (Piano N° 26), opt-in `network_aware_retry` spento
  di default: blocca l'avvio solo con la rete certamente assente (OFFLINE, nessuna rete attiva o senza
  capacità INTERNET), UNKNOWN fail-open (captive portal, INTERNET non validata, capacità non leggibili),
  ricontrollo immediato OFFLINE → ONLINE via `registerDefaultNetworkCallback` senza mai azzerare il
  backoff delle aperture; pura e testata, le chiamate Android stanno in `MusicController`.
- `EmptyResumePolicy.kt` (Piano N° 13, fb833b8, 8ca4bba, 8d8b874): `resolve(profile, uri)`
  → niente, ricerca vuota o playlist; decide solo la scelta del profilo (campo `empty` di
  AMDEV8), senza scelta (null) = niente: l'opzione per app `play_from_search_pkgs` non c'è più
  (chiave non letta né scritta); `forAttempt(eff)` è la scelta usata dal servizio (senza dispositivo o scelta, niente);
  `searchChosen(profili, chiave)` dice se il dispositivo attivo ha
  scelto «Riproduci qualcosa» (annotazioni e controlli); playlist con URI non valido = niente (fail-closed).
  `PlaylistUriPolicy.validate`: https tramite `UrlFallbackPolicy` o schema di un'app, vietati
  intent, file, content, javascript, data, http, android-app; al massimo 512 caratteri; l'URI non
  va mai nel registro. Nel servizio (`sendSearch`) l'azione viene da `EmptyResumePolicy.resolve`
  (senza scelta niente: chi aveva l'opzione per app accesa e nessuna scelta nel dispositivo la
  perde) e il
  comando da `EmptyCommandPolicy.decide`: mai in chiamata, tetto dei comandi (la playlist usa lo
  slot della ricerca), ricerca dietro «Mostra sopra altre app» come prima, playlist dietro il
  privilegio delle altre aperture (overlay, companion o finestra del tocco della 39) e
  un'attività che gestisca l'URI. `MusicController.openPlaylist(pkg, uri)`: `ACTION_VIEW` sempre
  con `setPackage(pkg)` e `FLAG_ACTIVITY_NEW_TASK`, URI ricontrollato, preflight sull'attività
  esportata del pacchetto esatto (`playlistTargetPresent`), stesso opt-in BAL delle altre
  aperture (`REQ_PLAYLIST` = 13), ogni eccezione = `FAILED`. Registro: `CMD P` (mai l'URI),
  `LNCH` PI/DIRECT a invio accettato, `P_FAILED`, `P_BLOCKED`; stato
  `status_opening_playlist`; la Home (40) si arma anche dopo la playlist. Scelta in
  «Dispositivi» in docs/profili-dispositivo.md. Test `EmptyResumePolicyTest`,
  `EventLogFormatTest`, guardia `scripts/test_playlist.py`.
- `PlayFromSearchPolicy.kt`: play-from-search con ricerca vuota (Piano N° 13), solo se il
  dispositivo ha scelto «Riproduci qualcosa»: ultima risorsa dopo PLAY, ripresa, apertura e
  PLAY_PAUSE di riserva, una per tentativo e solo dopo un'apertura (cadenza del backoff), non
  classificata in `MethodRanker` (codice `Q` nel registro). `intentSpec(pkg, pacchettoComponente, classe)` fissa i parametri dell'intent
  (azione, `setPackage`, componente, query vuota; null se il componente non è dell'app); `route(sessionSent,
  canLaunchFromBackground, searchTargetPresent)` sceglie la strada (`SearchRoute`: sessione se la
  prova `transportControls.playFromSearch("", null)` è partita, nella completa e se la
  sessione dichiara la ricerca; intent se overlay e attività ci sono; altrimenti nessuna, senza
  «Q»); pura e testata, le chiamate Android (`queryIntentActivities` e intent con
  `setPackage(pkg)` più componente esplicito e query vuota) stanno in `MusicController`.
- `CommandableAppsPolicy.kt` e `DefaultMusicAppPolicy.kt`: scoperta delle app comandabili e
  voce «App musicale predefinita del telefono» (Piano N° 42). Annotazione senza auto-scelta: `selected_app`
  non cambia mai da solo. `CommandableAppsPolicy` pura e testata: evidenze come insiemi di
  pacchetti (browser/mediaButton/playFromSearch/launcher) ricavate dai candidati con gli stessi
  criteri dei comandi veri (`BrowserPicker.pick`, `ReceiverPicker.pick`,
  `PlayFromSearchPolicy.pickTarget`: solo esportati senza permesso), capacità ordinate ripresa
  senza aprire l'app > tasto diretto > ricerca vuota (solo per pacchetti avviabili dal launcher:
  una nota non installata con evidenze residue non conta; eccezione la predefinita appena
  risolta senza icona, con sole ripresa e tasto diretto e mai ricerca vuota), punteggio 4/2/1 (ogni capacità vale
  più della somma delle successive), `annotate` con deduplica per chiave, AlwaysMu e chiavi vuote
  escluse, voce senza chiave («come le impostazioni generali») in testa seguita dalla voce
  predefinita (capacità del pacchetto risolto all'apertura, se comandabile), comandabili prima
  (il punteggio conta solo per chi è «comandabile senza aprirla», vedi sotto) e a
  pari punteggio spareggio della ricerca (etichetta normalizzata, originale, chiave; la ricerca
  resta sull'etichetta, il sottotitolo non è cercabile), `singleKnownCommandable` solo con
  esattamente una nota comandabile installata, `emptySearchNeedsOptInNote`: l'annotazione
  «ricerca vuota» segnala «(opzione spenta)» se «Riproduci qualcosa» non è scelto per il
  dispositivo attivo (Piano N° 13; nella finestra di un profilo, per quel profilo), nel suggerimento della prima configurazione (il pannello mostra solo «comandabile senza aprirla»).
  Query PackageManager in `MusicController` (`commandableEvidence`/`commandableEntries`
  all'apertura del dialogo e al passo app della prima configurazione, nessuna cache né in memoria
  né persistente, query fallita = nessuna evidenza di quel tipo); nella prima configurazione il
  suggerimento compare solo con esattamente una nota comandabile installata (etichetta diversa se
  è già l'app scelta) e non sceglie nulla. È un'annotazione dalle dichiarazioni dell'app, non una
  garanzia che il comando funzioni; guardie in `scripts/test_commandable_apps.py`.
  «Comandabile senza aprirla» (Piano N° 42, Excel alla lettera): `commandableWithoutOpening`
  è vero con la ripresa senza aprire l'app (servizio classico o Media3) o con la ricerca vuota
  (`MEDIA_PLAY_FROM_SEARCH`), le tre interfacce dell'Excel nel manifest (`<queries>`); il solo
  tasto `MEDIA_BUTTON` è fuori, perché lo dichiarano anche app che non sono player (resta una
  capacità annotata, usata dai comandi e dal suggerimento della prima configurazione). Chi lo è
  e non è del catalogo va nella sezione «Comandabili senza aprirla» del pannello di scelta,
  con il sottotitolo «comandabile senza aprirla» (testo fisso, senza elenco delle capacità);
  in `annotate` il punteggio ordina solo queste app, chi ha il solo tasto diretto vale 0 e sta
  tra le «Altre app» per etichetta. «In cima» si legge come «prima delle altre app fuori
  catalogo»: l'ordine del pannello è quello della voce 63 (voci di testa, catalogo,
  «Comandabili senza aprirla», «Altre app»), il vecchio menù «Altra app…» non esiste più. La
  voce di testa si chiama «App musicale predefinita del telefono» (scelta di Lorenzo del
  14/12/2026): `Intent.makeMainSelectorActivity(ACTION_MAIN, CATEGORY_APP_MUSIC)` risolto con
  `resolveActivity` a ogni tentativo e a ogni apertura del pannello, come prima. Due precisazioni:
  (1) il pannello non mostra più «ricerca vuota, non scelta nel dispositivo» (voce 13): il
  comportamento della ricerca vuota non cambia, quella nota resta nel suggerimento della prima
  configurazione; (2) `singleKnownCommandable` (voce 57) considera comandabile anche l'app con
  il solo tasto diretto, il pannello no (criterio dell'Excel: ripresa o ricerca vuota).
  Voce predefinita (residuo Excel): scelta dell'utente salvabile con la chiave speciale
  `@default_music_app` (`DefaultMusicAppPolicy.KEY`, non un pacchetto) in `selected_app`
  (`MusicApp.normalizeKey` la lascia passare, `custom_label` null) e nei profili dispositivo
  (`DeviceProfileCodec.isSavableAppKey`, `DeviceProfiles.resolve` la tiene anche se la risoluzione
  fallisce, mai sostituita con la globale). Risoluzione fresca a ogni tentativo (e a ogni
  apertura menù/dialogo) in `MusicController.defaultMusicAppResolution`:
  `Intent.makeMainSelectorActivity(ACTION_MAIN, CATEGORY_APP_MUSIC)` +
  `PackageManager.resolveActivity(MATCH_DEFAULT_ONLY)`, visibilità dalla `<queries>`
  MAIN+CATEGORY_APP_MUSIC nel manifest, nessun permesso nuovo e nessuna cache; decisione pura
  `DefaultMusicAppPolicy.decide` (scelta sempre invariata). Fallback onesto se nessuna app
  risolta, AlwaysMu stesso o selettore di sistema (`android`/ResolverActivity/ChooserActivity):
  stato chiaro dedicato (`status_default_music_app_*`), nessun avvio a vuoto, nessuna domanda
  «chiedi» presentata, scelta mai cambiata da sola. Risolta ma senza icona nel launcher
  (`getLaunchIntentForPackage` nullo, `canOpen` false nella decisione pura) non è «non
  installata»: etichetta «senza icona nel launcher», tentativo con soli comandi senza
  apertura (sessione/ripresa/tasto diretto/di sistema e PLAY_PAUSE di riserva; niente
  apertura, ricerca vuota, backoff delle aperture o consiglio overlay, stato finale
  dedicato `status_default_music_app_no_launcher`, sessione/pausa/attribuzione sul
  pacchetto risolto via `packageFor`/`effectivePackage`). Alla connessione `openConnectGrace`
  deriva `resolvedPackage` una sola volta: con la chiave speciale
  `packages = listOfNotNull(resolvedPackage)` e
  `connectedAppKey = resolvedPackage.orEmpty()` (vuoti se non risolta),
  con le altre chiavi `packages` da `installedOrAllPackages` e chiave
  invariata, così prima nota, confronto col pacchetto che suona e
  apprendimento dei tempi di connessione restano coerenti sull'app vera e
  mai sulla chiave speciale (che nel registro diventerebbe pkg vuoto).
  Voce in testa nel pannello di scelta dell'app musicale (campo «App da avviare» e prima configurazione) e nel picker
  «Dispositivi» (dopo «come le impostazioni generali», senza parentesi annidate se la
  globale è la predefinita: `device_app_global_default` con i due punti), con etichetta
  risolta se nota (`default_music_app_resolved`/`_no_launcher`, altrimenti nessuna
  impostata/AlwaysMu stesso) e capacità annotate se il pacchetto risolto è comandabile.
  Opzioni per-app (PLAY_PAUSE di riserva, ricerca
  vuota) e metodo ricordato valgono per il pacchetto risolto; non risolta = opzioni disattivate,
  mai annotate sulla chiave speciale. Guardie in `scripts/test_default_music_app.py`, logica nei
  test JVM `DefaultMusicAppPolicyTest`.
- `UrlFallbackPolicy.kt` (pura e testata): pagina scelta da aprire al posto dell'app
  (Piano N° 33, metodo U), opt-in per app con indirizzo http o https valido attivo e cancellazione
  che disattiva, solo per Brave e per un browser fuori catalogo (`BrowserPagePolicy`: sonda
  VIEW BROWSABLE su `PROBE_URL` con `MATCH_ALL`, esportati e senza permesso, AlwaysMu esclusa;
  le app musicali del catalogo mai; scelte di Lorenzo del 14/12/2026). Le pagine salvate per app
  non ammesse restano nel file ma servizio e schermata di compatibilità le ignorano e il campo
  è nascosto (`browserUrlGroup` in «Avanzate»); contano comunque nel tetto di 32 pagine e
  dall'interfaccia non si cancellano più. Validazione
  stretta a ogni lettura e prima dell'intent: solo http o https (altri schemi rifiutati), trim esterni,
  max 2048 ASCII, niente spazi/controlli interni, backslash o altri schemi, host
  DNS/localhost/IPv4/IPv6[] senza underscore/percentuali/Unicode/`xn--`, niente
  credenziali, porta 1–65535 con la predefinita dello schema tolta (`:80` per http, `:443` per https), percorso/query/frammento esatti senza
  decode/recode, schema/host minuscoli, errori chiusi
  EMPTY/TOO_LONG/SCHEME/HOST/CREDENTIALS/PORT/CHARACTERS senza eco. Persistenza file
  `alwaysmu_urls` chiave `browser_urls`, codec `AMURL1` righe `chiaveApp<TAB>url`
  ordinate max 32 (chiave nota/custom/pacchetto risolto predefinita, mai
  `@default_music_app`; intestazione/tipo corrotto = nessuna, riga corrotta/duplicata/
  invalida scartata da sola, salva/cancella conserva altre anche non installate, oltre
  32 rifiuta nuovo senza sfratto, lettura mai riscrive), escluso da `backup_rules` e da
  entrambe le sezioni `data_extraction_rules` (cloud/trasferimento); indirizzo/host mai in
  registro/log/stato/notifica/compatibilità/diagnostica/errori/eccezioni (registro CMD U
  «apertura della pagina scelta», TRY invariato, stato generico «Apro la pagina scelta in
  <app>»); `clearDiagnostics`/statistiche non cancellano le pagine,
  `hasAnySavedPreference` include il file. UI in «App musicale» dopo le checkbox e prima
  di compatibilità: TextInputLayout outlined «Pagina da aprire»,
  TextInputEditText textUri una riga/Fatto/autofill no, «Salva pagina»/«Cancella pagina»
  (cancella solo con salvata corrente), stato breve, nota http o https/radio web/playlist/
  senza pagina apre app; carica `appOptionKey`, predefinita non risolta disabilitato mai
  URL altra, cambio app ricarica altre restano, salvataggio esplicito (vuoto+Salva errore
  che rimanda a Cancella, nessuna implicita; invalida errore specifico vecchia resta;
  prima attivazione/cambio diversa conferma obbligatoria «Aprire questa pagina
  automaticamente?» col rischio sostituire/ricaricare scheda, perdere
  posizione/riproduzione/dati, musica potrebbe non partire, indirizzo solo telefono non
  registro, Annulla/Salva e attiva; stessa nessun dialogo; cancellazione immediata campo
  svuotato senza snackbar nuova; rotazione testo non salvato solo stessa chiave, bozza mai
  persistita; app cambia col dialogo aperto conferma abortisce; TalkBack label nome app,
  errori annunciabili, pulsanti ≥48dp, testo grande). Servizio: snapshot
  `attemptBrowserUrl` a inizio tentativo dopo risoluzione app efficace (profili: vale
  l'effettiva, UI modifica solo selezionata globale), mai log, azzerato fine/annulla/
  destroy; sequenza PLAY→N→R→U→PLAY→PP senza Q (successo PLAY/N/R nessuna navigazione;
  «apri prima»/`launchFirst` non anticipano U, primo PLAY/R; tocco #39 eccezione apertura
  U; backoff/privilegio assente nessuna cieca, budget/backoff/statistiche puliti e
  candidato #39 anche per U con bersaglio VIEW se pagina valida, altrimenti launcher L,
  finestra scaduta nessuna cieca/ri-notifica). `openAndPlay` rilegge fresca prima del
  consumo: U solo identica snapshot, cancellata/cambiata/aggiunta = L normale; decisione
  pura URL/LAUNCH/BLOCKED/SKIP_OFFLINE con guardie fresche (seq, servizio, fase STOPPED,
  fuori chiamata/quiet/snooze, nessuna ask, uscita ALLOW, app scelta non in errore,
  app/pkg invariati, backoff, privilegio, budget, bersaglio); rete #26 opt-in e OFFLINE
  certo = nessuna navigazione/consumo, ramo senza apertura, opt-in spento U come L; solo
  dopo guardie backoff `onLaunch`, budget URL, CMD U, dispatch; non fallito stato generico,
  attesa LAUNCH_DELAY, PLAY con N usato escluso; fallito dopo preflight conta, niente
  ripiego L immediato, PLAY non provati niente Q, PP regole esistenti; fine tentativo
  backoff `launches + urls`, reset successo/connessione/musica app come L.
  `MusicController`: intent ACTION_VIEW su dato validato, `setPackage` pacchetto reale,
  CATEGORY_BROWSABLE, solo NEW_TASK, nessun componente/extra/referrer e vietati
  RESET/CLEAR/SINGLE; preflight stessa intent `queryIntentActivities`, candidato
  pacchetto esatto esportato senza permesso (`ReceiverPicker`), nessun candidato/query
  fallita = fallback L stesso tentativo senza CMD U/consumo, dispatch eccezione dopo
  preflight = FAILED che conta; manifest `<queries>` VIEW+BROWSABLE+https, nessun
  permesso/componente, baseline invariata; privilegio stesso L (overlay/companion/tocco,
  non solo overlay Q), `startActivityWithBalOptIn` REQ_LAUNCH, LNCH PI/DIRECT;
  `attemptCanOpenApp` falso U non si tenta. «Poi Play sulla sessione» (scelta d, come prima):
  dopo l'apertura della pagina e l'attesa `LAUNCH_DELAY_MS`, `playThenVerify` preme un solo PLAY,
  solo se la musica è ancora ferma, con il metodo del piano (sessione per prima se è visibile,
  altrimenti tasto all'app o di sistema), dentro il tetto dei comandi. Con le righe `AMURL1`: le
  righe http si leggono da questa versione, una versione precedente le scarta in lettura e un
  suo salvataggio le cancella. Interazioni: #40 sorgente URL/SENT_U armata a
  dispatch non fallito; #21 riga U come sopra; #42 nessuna annotazione picker, cambio
  predefinita non sposta la pagina; #22/#67 U è un comando senza nuovi dati. Test JVM
  `UrlFallbackPolicyTest`, guardie in `scripts/test_browser_url.py`; #33 non spuntato,
  celle Brave «provato» vuote finché manca la prova Pixel.
- Apertura in background (Piano N° 23): verità dichiarata in README e backlog — il
  PendingIntent BAL conserva/trasferisce i privilegi esistenti, non li crea; senza
  overlay, app visibile, dispositivo companion associato o tocco su notifica non apre
  l'app, e senza un privilegio noto L non si tenta alla cieca (budget, backoff e
  statistiche restano puliti). `MusicController.launchApp` restituisce
  `LaunchDispatch` PI|DIRECT|FAILED (PI/DIRECT = invio accettato, non app aperta):
  intent `NEW_TASK|RESET_TASK_IF_NEEDED` invariato, da Android 14 PendingIntent
  request 23 `FLAG_IMMUTABLE|FLAG_ONE_SHOT` con opzioni creatore e mittente
  `MODE_BACKGROUND_ACTIVITY_START_ALLOWED` (nessuna costante di API successive),
  se la creazione o l'invio del PendingIntent lanciano un'eccezione parte la riserva
  `startActivity` diretto (DIRECT, nel registro DIRECT con API 34 o più = riserva); FAILED
  solo con intent assente o con entrambe le strade fallite. La decisione è pura in
  `LaunchDispatchPolicy` (`LaunchDispatch.kt`), test in `LaunchDispatchPolicyTest`. Un blocco
  BAL silenzioso di Android, senza eccezione, non attiva la riserva e non si vede; PI/DIRECT
  restano «invio accettato». Helper
  `startActivityWithBalOptIn` riusato dalla ricerca vuota Q (cancello overlay di
  `sendSearch` invariato). Privilegio L `hasBackgroundLaunchPrivilege` = overlay
  (`canLaunchFromBackground`, invariato per righe permessi, probe #21 e Q) oppure
  dispositivo companion associato (`CompanionWakeManager.associatedCount`
  generalizzato Activity→Context, da Android 12, eccezione = nessun privilegio
  fail-closed), usato in `sendFirstPlay` (disponibilità L) e `openAndPlay`. Nel
  servizio `launch()` registra CMD L, budget e backoff prima dell'invio (L conta
  anche a invio fallito, come prima) e riga registro `LNCH` PI|DIRECT con
  pacchetto e value = API Android solo a invio accettato; testi italiani in
  `EventLogFormat`, test JVM in `EventLogFormatTest`.
- `LaunchFallbackPolicy.kt` (pura e testata) e `LaunchFallbackTapActivity.kt`:
  avviso di ripartenza toccabile (Piano N° 39), **sempre attivo** (nessun opt-in, nessuna
  casella, nessun cooldown; le vecchie chiavi `launch_fallback_notification_enabled` e
  `launch_fallback_last_shown_at` restano su disco, ignorate). Standard = completa, nessun
  permesso nuovo, mai fullScreenIntent. Candidato armato solo nel ramo apertura
  (`openAndPlay`/`openChosenPageAndPlay`), legato a tentativo e pacchetto, solo con app
  apribile e backoff che consente, anche per la pagina scelta U Piano N° 33: nessun
  privilegio (NO_PRIVILEGE, apertura non tentata) oppure privilegio ma dispatch FAILED
  (DISPATCH_FAILED); intent di avvio assente escluso, invio non registrato nel budget escluso.
  Presentazione solo a fine dello stesso tentativo NO_MUSIC con guardie fresche (servizio
  attivo, fuori chiamata/fascia di silenzio/pausa, nessun «chiedi» in attesa o rifiutato,
  uscita ALLOW, app scelta non in errore, musica non in riproduzione né in partenza,
  nessun episodio già presentato); esce anche insieme alla notifica dei fallimenti ripetuti;
  notifiche/canale spenti = riga NONOTIF. Canale `avvio` «Avvio» IMPORTANCE_HIGH (il vecchio
  `launch_fallback` «Ripartenza musica» si cancella in `createChannel`), notifica id 4, solo
  etichetta dell'app, zero azioni. Corpo = PendingIntent immutabile verso
  `LaunchFallbackTapActivity` (non esportata, trasparente, request 11), mai un servizio
  (trampolino di notifica bloccato da Android 12); swipe = `ACTION_LAUNCH_FALLBACK_DISMISS`
  request 12 verso il servizio; scadenza 60 s (`setTimeoutAfter` + Handler, riga TIMEOUT).
  Al tocco l'attività rilegge le guardie (`LaunchFallbackPolicy.tapOpensApp`: servizio
  attivo, fuori chiamata, nessuna pausa, nessuna fascia di silenzio, pacchetto valido), apre
  l'app con `MusicController.launchApp` (invio BAL Piano N° 23) e avvisa sempre il servizio
  (`ACTION_LAUNCH_FALLBACK_TAP`, episodio, esito `EXTRA_DISPATCH`, motivo RESTART). Il
  servizio, con episodio valido e invio PI|DIRECT, scrive TAP e LNCH, arma la finestra di
  10 s legata al pacchetto; `sendFirstPlay`/`openAndPlay` con `tapOpened` non riaprono
  l'app, non guardano né consumano il backoff delle aperture (budget aperture a 0) e
  premono Play dopo l'attesa. Cancellazione (unico `clearLaunchFallback` +
  `syncLaunchFallback`, scelta pura `syncAction`, a ogni controllo e a ogni sonda del
  flusso audio, quindi appena suona la musica anche nella standard): musica in
  riproduzione, «Ferma», distruzione, ingresso in pausa/silenzio/chiamata; scadenza 60 s
  con riga TIMEOUT. Registro `LNCH` SHOWN|TAP|DISMISS|TIMEOUT|NONOTIF con pacchetto, value =
  ms di presentazione per TAP/TIMEOUT, mai etichette/dispositivi. Test JVM
  `LaunchFallbackPolicyTest`/`EventLogFormatTest`, guardie in
  `scripts/test_launch_fallback.py` (anche Piano N° 23). Dal Piano N° 69, passo 6: candidato,
  episodio, scadenza dei 60 s (token `LAUNCH_FALLBACK_TOKEN` nel `companion object`), finestra
  del tocco, `clearLaunchFallback`, `syncLaunchFallback`, tocco, chiusura e presentazione stanno
  in `LaunchFallbackNotifier.kt` (con `LaunchFallbackHost`, senza import Android); il servizio lo
  crea in `onCreate` e lo chiama con `launchFallbackNotifier.` agli stessi punti di prima. La parte
  Android resta nel servizio dietro l'host: `canPresentLaunchFallback` (notifiche e canale),
  `launchFallbackAction` e `notifyLaunchFallback` (costruzione e invio della notifica id 4),
  costanti e canale. Test JVM `LaunchFallbackNotifierTest` (con `FakeLaunchFallbackHost`).
- `HomeReturnPolicy.kt` (pura e testata): ritorno alla Home dopo l'avvio
  (Piano N° 40). Aggiornamento del 13/12/2026: anche per dispositivo, `optInEnabled` =
  `effectiveFor(attemptKey).homeReturn` (campo `home` di AMDEV8, riga a 3 stati «Dopo l'avvio
  torna alla Home: %1$s» in «Dispositivi»), riletto ad armamento, programmazione, invio e righe
  SKIP; la casella resta come «generale». Il rinvio della variante per dispositivo citato sotto
  non vale più. Nome dell'opzione dell'Excel: «Dopo l'avvio torna alla Home»; le due descrizioni (globale e
  per dispositivo) dicono che tornare all'app di prima non è possibile senza l'accesso ai dati
  di utilizzo. Descrizione di partenza: opt-in **globale** «Dopo l'avvio torna alla Home» nelle
  opzioni avanzate del servizio dopo il volume graduale (chiave
  `home_return_enabled`, spento di default e corrotto = spento,
  configurazione attiva che espande la sezione Piano N° 59; la variante
  per-dispositivo dell'Excel è rinviata e dichiarata in `tasks/todo.md`;
  nessun permesso/componente/manifest/dipendenza nuovi). Candidato
  (attemptSeq+pacchetto+sorgente+istante dispatch elapsedRealtime) armato
  solo a apertura riuscita nello stesso tentativo — L con dispatch diverso
  da FAILED, U pagina scelta Piano N° 33 con dispatch diverso da FAILED
  (sorgente URL, SENT_U), TAP solo finestra del tocco attiva e nessun altro privilegio
  altrimenti LAUNCH, Q solo con `playFromSearch` vero (ultima apertura
  decide: sostituisce o azzera) — e solo con opt-in acceso, schermo
  interattivo fail-closed (`isInteractiveFailClosed`, PowerManager
  assente/errore = spento, mai il default permissivo di `isScreenOn`) e
  keyguard sbloccato (`isKeyguardLocked`, assente/errore = bloccato) in quel
  momento; mai R/S/N/B/K/PP senza apertura, backoff non tentata, candidato
  #39 senza tocco, SELF, STILL_STARTING. Programmazione in `finishPlaying`
  dopo `finishAttempt(PLAYING)`: stesso tentativo/pacchetto e dispatch →
  PLAYING ≤20 s (`MAX_DISPATCH_TO_PLAYING_MS`, confine incluso), candidato
  consumato una volta, fuoco a +1,5 s (`HOME_DELAY_MS`) con token dedicato
  HOME e **nessun wake lock** (fuoco in anticipo o oltre 4 s di ritardo
  oltre la scadenza, `MAX_FIRE_LATE_MS`, = SKIP_STALE). Guardie fresche al
  fuoco (`decide`, Decision SEND/SKIP_*): opt-in/`prefs.enabled`/destroyed,
  candidato assente/altro tentativo/nuovo tentativo/consumato, schermo,
  keyguard, chiamata o audio da chiamata, quiet, snooze, app efficace
  diversa/uscita non ammessa/chiave dispositivo cambiata, fase diversa da
  PLAYING con attribuzione certa solo completa+accesso
  (`playingPackage == pkg`, altrimenti fail-closed; standard/senza accesso
  verifica esistente della fase, limite nella nota UI), AlwaysMu in primo
  piano (`isOwnAppForeground`, importance del proprio processo ≤
  IMPORTANCE_FOREGROUND, lettura fallita/non trovato = primo piano),
  stantietà, cooldown 60 s dall'ultimo invio riuscito in istanza.
  Azzeramento senza riga a nuovo tentativo, `cancelAttempt`,
  `finishAttempt` diverso da PLAYING, ACTION_STOP, `onDestroy`, ingresso in
  chiamata/quiet/snooze. Invio `MusicController.goHome`: Intent
  ACTION_MAIN+CATEGORY_HOME+ solo FLAG_ACTIVITY_NEW_TASK, helper BAL
  parametrizzato (apertura/ricerca request 23 storico, Home 40); invio
  accettato non vuol dire Home mostrata e nessun testo di stato lo
  dichiara. Registro `HOME` pacchetto+codice chiuso+ms apertura→invio o
  decisione, al massimo una riga per tentativo riuscito solo con opt-in e
  candidato: SENT_L|SENT_Q|SENT_TAP|SENT_U, SKIP_SCREEN|LOCKED|CALL|QUIET|SNOOZE|
  CHANGED|NOT_PLAYING|STALE|COOLDOWN, FAILED; testi `EventLogFormat`
  «Home richiesta/non richiesta» senza etichette. Test JVM
  `HomeReturnPolicyTest`/`EventLogFormatTest`, guardie in
  `scripts/test_home_return.py`. Dal Piano N° 69, passo 6: candidato, pending, cooldown,
  armamento, programmazione e fuoco stanno in `HomeReturnRunner.kt` (con `HomeReturnHost`,
  senza import Android, token `HOME_TOKEN` nel suo `companion object`); il servizio lo crea in
  `onCreate` e lo chiama con `homeReturnRunner.` agli stessi punti di prima; le letture di
  schermo, blocco, chiamata, riproduzione e `goHome` passano dall'host. Test JVM
  `HomeReturnRunnerTest` (con `FakeHomeReturnHost`).
- `LaunchBridgePolicy.kt` (pura e testata) e `LaunchBridgeActivity.kt` (Piano N° 38): apertura con il
  telefono bloccato. Opzione «Accendi lo schermo per aprire l'app» in «Avanzate» (chiave
  `launch_bridge_enabled`, spenta di default, corrotta = spenta, nessun campo AMDEV). Solo in
  `MusicController.launchApp` (D4: non per pagina scelta, playlist o ricerca con intent), se
  `isKeyguardLocked` e opzione accesa: PendingIntent BAL (request code 38, pacchetto nel data URI
  `package:`) verso l'attività-ponte, non esportata, trasparente, fuori dai recenti, senza
  animazioni, senza interfaccia. Accende lo schermo (`setTurnScreenOn`, `setShowWhenLocked`) e
  chiama `requestDismissKeyguard`: PIN, sequenza o impronta, il blocco non si salta (niente
  `DISABLE_KEYGUARD`). Dopo ogni esito (D2: anche annullato o errore) apre l'app, tranne a servizio
  fermo o in chiamata (`afterDismiss`, riletti freschi). Opzione spenta e telefono bloccato
  (`LOCKED_OFF`, D1 e D3): con «Apri l'app prima di play» prima la ripresa (R) e la ricerca vuota
  dalla sessione (Q, solo `sessionOnly`, `AttemptBudget` con `beforeOpening`), nessun PLAY prima di
  aprire, poi l'apertura dietro il blocco come prima; se nulla parte lo stato è «Telefono bloccato,
  nessuna musica…» (`NoMusicHint.LOCKED`, vince su OVERLAY e ACCESS). Limiti: serve «Mostra sopra
  altre app» o un dispositivo companion; durante la schermata del PIN il tentativo prosegue (PLAY
  dopo 6 s, può chiudersi «senza musica» prima dello sblocco e riprovare col backoff); il registro
  non distingue ponte e apertura diretta; niente ritorno alla Home (voce 40) dopo il ponte; lettura
  del blocco fallita = bloccato; senza PIN o con Smart Lock Android sblocca senza credenziali.
  Test JVM `LaunchBridgePolicyTest`, `AttemptBudgetTest`, `NoMusicStatusTest`,
  `StringheImposteTest`; guardie in `scripts/test_manifest.py`.
- `CompanionWakePolicy.kt` (pura e testata), `CompanionWakeManager.kt`, `CompanionWakeService.kt`:
  risveglio opzionale quando un dispositivo Bluetooth associato con Android (CompanionDeviceManager,
  da Android 12) è vicino (chiave `companion_wake_enabled` in `alwaysmu_devices`): solo con servizio e
  opzione attivi, `ACTION_CHECK_NOW` col motivo RESTART (non toglie l'attesa all'avvio). Permessi
  `REQUEST_OBSERVE_COMPANION_DEVICE_PRESENCE` e `REQUEST_COMPANION_START_FOREGROUND_SERVICES_FROM_BACKGROUND`.
  `CompanionWakeService` è esportato (in `scripts/componenti-esportati.json` per entrambi i flavor) ma
  protetto da `BIND_COMPANION_DEVICE_SERVICE`: solo il sistema può collegarsi.

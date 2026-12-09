---
name: watchdog-change
description: Procedura per modificare come AlwaysMu rileva la musica, sceglie e avvia l'app, imposta il volume o pianifica i controlli. Usala per ogni modifica a MusicWatchdogService, MusicController, Prefs, MusicApp o ai permessi nel manifest.
---

# Modificare il servizio che tiene la musica accesa

## 1. Dove sta cosa
- `MusicWatchdogService.kt`: servizio in primo piano; `scheduleNext` → `runCheck` →
  `startPlayback` → `sendFirstPlay` (ripresa o `firstKeyPlay`) → `resumeOrOpen` → `openAndPlay` →
  `verifyFinal`. Un solo tentativo alla volta
  (`attemptInProgress`), wake lock parziale solo quando serve.
- `MusicController.kt`: chiamate alle API Android (audio, sessioni media, avvio app).
- `PlaybackUsagePolicy.kt` (solo standard): gli usage di `getActivePlaybackConfigurations` includono i
  player in pausa o fermi, quindi servono solo ad attribuire a media o giochi l'audio che suona davvero
  (`isMediaOrGameAudio`, solo con `isMusicActive`). Con la fase STOPPED mai un blocco dell'avvio, mai
  l'annullo di un tentativo (`postAttempt`), mai uno stop di `probeStream`.
- `SpotifyBroadcastPolicy.kt` (solo standard): il broadcast di Spotify arriva a un ricevitore esportato
  (chiunque può mandarlo) e Spotify chiuso non manda `playing=false`. `MusicController` salva l'istante
  (`SpotifyBroadcast`); vale «suona» solo entro 60 s dall'ultimo `playing=true`, col flusso musica attivo
  e con Spotify installato (`isPlaying`/`retain`, altrimenti lo stato scade). Serve solo a
  `playingPackage`: `isAnyMusicPlaying` e `playbackPhase` dipendono solo dal flusso; nessun controllo
  anticipato al broadcast.
- `NotificationSessionRegistry.kt` (completa): token delle sessioni dalle notifiche di
  `MediaListenerService`, aggiunti alle sessioni attive.
- `SessionCheckPolicy.kt`, `SessionErrorPolicy.kt` (completa, sessione dell'app scelta in
  `onSessionState`): anticipano il controllo solo ERROR e il cambio della sessione o dell'app seguita
  (`watchSession` passa `attached = true`); STOPPED, NONE, pausa (anche scartata) e PLAYING seguono
  l'intervallo. ERROR annulla il tentativo e blocca gli avvii al massimo 3 min da quando è visto
  (`sessionErrorSince`, solo in memoria); poi tentativi normali, col backoff delle aperture.
- `VolumeMath.kt`, companion di `Prefs` e `MusicApp`: logica pura, testata sulla JVM.
- `OutputPolicy.kt`: logica pura dell'uscita audio (tipo di uscita, anche modalità auto/Android
  Auto, attesa dopo lo scollegamento, pausa alla perdita di cuffie o auto con sorveglianza di
  20 s), testata sulla JVM.
- `SnoozePolicy.kt`, `PauseDetector.kt`: logica pura della pausa temporanea (scadenza,
  «fino alla connessione», conferma della pausa dell'utente) e del riconoscimento della pausa
  dell'utente, testata sulla JVM. Nella completa con una sessione seguita decide solo la sessione
  (STOPPED, NONE ed ERROR azzerano, mai pausa); il flusso audio decide solo dopo un avvio di AlwaysMu
  (`PauseArming`: armato all'esito PLAYING con almeno un comando o quando la musica riparte da sola
  entro la finestra di tolleranza (almeno 10 s) più 5 s da una connessione, disarmato a perdita d'uscita, connessione e scadenza della pausa a
  tempo con la musica ferma) e la prima fermata entro 15 s dall'avvio con un comando conta anche
  sotto i 5 s di musica (non dopo una ripartenza da sola). Una fermata entro 5 s da un'azione di pausa della notifica è di
  AlwaysMu; una pausa dell'utente durante una pausa a tempo la allunga (`onUserPause`).
- `ConnectGrace.kt`: logica pura della finestra di tolleranza dopo la connessione (nessun avvio
  durante la finestra, un solo controllo alla fine, almeno 10 s con le app che riprendono da
  sole) e del filtro dei doppioni di connessione (`ConnectDedupe`, 3 s), testata sulla JVM.
  Uscita aggiunta (`AddedOutput`): solo una connessione vera toglie le pause; un ricollegamento entro
  5 s dalla rimozione apre solo la finestra; la stessa uscita che ricompare in modalità auto non è una
  connessione. L'ingresso in modalità auto vale come connessione (non un'uscita e rientro entro 5 s);
  all'avvio del servizio entro 5 min dal boot un'uscita esterna presente vale come connessione.
  Una connessione vera (o l'ingresso in modalità auto) azzera l'attesa tra due aperture dell'app
  (`RelaunchBackoff`), un lampo no. Nei primi 2 s dopo il noisy si aspetta anche con un'uscita esterna ancora visibile
  (`OutputPolicy.NOISY_SETTLE_MS`, l'instradamento cambia dopo).
  Connessioni e scollegamenti arrivano solo da `AudioDeviceCallback` (Piano N° 4): nessun receiver
  ACL né `BLUETOOTH_CONNECT`; copre Bluetooth, jack e USB e dà tipo e productName senza permessi;
  l'indirizzo (anonimizzato ma stabile) c'è da Android 9, sotto la chiave (`OutputDevice.key`) è tipo +
  nome, solo in memoria. Il nome del dispositivo non va mai in stato, notifica o registro.
  Dopo una rimozione con tipo invariato: ricontrolli a 0,5, 1,5 e 3 s dalla rimozione finché il tipo
  non cambia (`OutputPolicy.nextRoutingRetryDelay`, entro `LOSS_EVENT_MS`); un'uscita nuova li ferma.
- `DeviceProfiles.kt`: logica pura dei profili per dispositivo (Piano N° 10): chiave `DeviceKey`
  (tipo B/W/C/S, nome ripulito, ultimi 2 byte dell'indirizzo, uguali anonimizzato o no; cuffie a filo
  col nome del telefono senza nome), uscita attiva (`activeKey`: instradata da Android 13, poi
  `lastConnectedKey`, poi la prima; modalità auto e altoparlante chiavi fisse), rubrica (`touch` alla
  connessione vera o lampo, all'ingresso in modalità auto e all'avvio; mai l'altoparlante solo perché
  visto; al massimo 20, prima via quelli senza scelte), `resolve` («per dispositivo, altrimenti
  globale»; app non installata → globale; l'altoparlante è attivo solo con «Avvia la musica su» anche
  l'altoparlante) e `gate` (ALLOW + disattivato → `DEVICE_OFF`, effetti come WAIT_FOR_OUTPUT).
  Formato AMDEV1 (`DeviceProfileCodec`) nel file `alwaysmu_devices`, escluso dal backup
  (`res/xml/backup_rules.xml`, `data_extraction_rules.xml`). Un cambio del dispositivo attivo durante
  un tentativo lo annulla solo se cambiano app, volume o attivo sì/no (`cancelsAttempt`, nuovo controllo
  entro 2 s); «mantieni il volume» mai con `DEVICE_OFF` (`enforcesVolume`); un dispositivo disattivato
  non toglie le pause alla connessione (`connectEndsSnooze`, la finestra si apre comunque); la pausa dopo
  una perdita va all'app del dispositivo perso (`lossPausePackage`).
- `DeviceRows.kt` (puro, testato) e `DevicesActivity.kt` (non esportata): schermata «Dispositivi», l'unico
  posto dove compaiono i nomi dei dispositivi. Righe con l'altoparlante sempre primo (il suo interruttore
  è «Avvia la musica su»), poi dal più recente; nomi uguali distinti dal tipo o dagli ultimi 2 byte
  dell'indirizzo; campo dell'attesa (`parseGrace`) e attesa effettiva con le app che riprendono da sole
  (`graceFloorSec`). Ogni scrittura rilegge il file e anticipa il controllo (ACTION_CHECK_NOW); Toast
  senza nomi.
- `WakePolicy.kt`: logica pura del wake lock: tenuto con lavoro in corso (tentativo, sorveglianza
  dopo una perdita, conferma di pausa, chiamata) e con la pausa a tempo; rilasciato in attesa di
  cuffie o auto e con la pausa «fino alla connessione» (le risveglia l'evento di sistema).
  Con la pausa a tempo si controlla a ogni intervallo e l'ultima volta alla scadenza
  (`SnoozePolicy.nextCheckDelayMs` = `minOf(intervallo, maxOf(minimo, rimasto))`): mai un solo controllo
  lontano, il wake lock (timeout intervallo × 2 + 60 s) scadrebbe prima.
- `IdleCheckPolicy.kt`: prossimo controllo a riposo (nessuno con la pausa «fino alla connessione»,
  60 s in attesa d'uscita o con `DEVICE_OFF`, invariato in chiamata sotto Android 12 e con la pausa a tempo).
- `VolumeOverridePolicy.kt`: con «Mantieni questo volume» (`enforceVolume`) il volume si impone sempre;
  spento, un volume cambiato a mano resta fino al cambio di uscita, connessione o volume scelto.
- `PlaybackPhase.kt`, `StartupVerify.kt`: logica pura della fase di riproduzione (PLAYING,
  STARTING con caricamento/connessione aggiornati da ≤ 30 s, STOPPED) e della verifica a passi di
  500 ms dopo ogni comando (`awaitStart` nel servizio; fino a 8 s se sta partendo), testata sulla JVM.
- `AttemptBudget.kt`: logica pura del tetto ai comandi per tentativo (2 PLAY, 1 ripresa senza aprire
  l'app, 1 apertura, 1 PLAY_PAUSE di riserva solo con l'opzione dell'app e mai se la musica sta
  partendo; la ripresa non conta come PLAY per la riserva), della
  scelta del metodo di play (`PlayMethods`) e del blocco
  della riserva dopo un PLAY_PAUSE inutile (`PlayPauseLock`). Nel servizio
  ogni comando passa da `sendPlay` / `sendPlayPause` / `launch` / `resumeThenVerify`, che chiedono
  prima `allows`.
- `RelaunchBackoff.kt`: logica pura dell'attesa tra due aperture dell'app (persistente, orologio di
  sistema): mai prima di 5 min dalla precedente (`MIN_GAP_MS`), anche con 0 fallimenti e dopo un
  tentativo finito STILL_STARTING o CANCELLED; sopra, il backoff delle aperture senza musica (1, 2, 5,
  15, 30 min, cioè 5, 5, 5, 15, 30 effettivi). Si azzera solo con un esito PLAYING, quando suona l'app
  scelta (`resetsOnMusicSeen`: mai per un video, un vocale o audio senza pacchetto) o con una connessione
  vera. Il servizio chiede `canLaunch` sia nel piano dei metodi sia in `openAndPlay`; `launch` salva l'istante.
- `BrowserResume.kt`: logica pura della ripresa senza aprire l'app (Piano N° 8 e 50): servizio
  esportato e senza permesso del pacchetto (`BrowserPicker`: classico/CM, poi Media3 library, poi
  session, al massimo 2), decisione al collegamento (chiamata, tentativo, uscita → chiudi; musica in
  partenza → nessun comando), secondo servizio solo dopo rifiuto/errore con ≥ 1,5 s rimasti, tetto
  di 4 s, codici `BRW`. Solo quando l'app non ha una sessione. In `MusicController`
  (`resumeViaBrowser`) il risultato arriva sempre con un post, mai dentro un callback; il servizio
  ignora i risultati di un tentativo finito (`attemptSeq`). La ripresa chiude sempre il collegamento
  in `finishAttempt` (tranne «ancora in caricamento» con la ripresa come ultimo comando:
  `keepsOpenAtEnd`, chiuso al tetto di 35 s o al tentativo successivo), `cancelAttempt` e `onDestroy`
  (e a fine verifica). Ogni chiusura di un collegamento tenuto, anche dentro `MusicController` (tetto,
  sospensione, nuovo collegamento: `onKeptClosed`), passa da `onKeptBrowserClosed`: niente regola
  rapida (`pauseArming.onStopSeen()`) e 10 s di fermate silenziose (`BrowserResume.quietAfterClose`
  nella conferma della pausa). Dopo un esito PLAYING premiato a R e la chiusura, un solo controllo a
  3 s (`dropCheckRunnable`, tolto da `cancelAttempt`, nuovo tentativo, `onDestroy`, «Ferma»): musica
  ferma senza altri eventi → riga `DROP`, `MethodRanker.afterDrop` (rispetta `DiagGeneration`),
  rilevatore di pausa azzerato. Due «ancora in caricamento» di fila con R ultimo comando → R ko
  (`StillStartingStreak`, azzerata da una connessione). `decide()` è protetta e usa
  `OutputPolicy.decide(...) == ALLOW` come il servizio.
- `MethodRanker.kt`: logica pura del metodo di play ricordato per app (Piano N° 9): ordine dei 5
  metodi (sessione, ripresa R, tasto all'app, tasto di sistema, apertura) con prima l'ultimo riuscito,
  dimenticato dopo 3 fallimenti di fila, ordine standard ogni 10 tentativi; giudizio del
  tentativo dai passi (`AttemptStep`) e statistiche a righe (`MethodStatsCodec`); l'apertura per prima
  solo dopo 2 successi di fila o con «Apri l'app prima» (`launchFirst`); la ripresa prima
  dell'apertura solo se nel piano viene prima (`resumeBeforeLaunch`). Nel servizio: letto
  a inizio tentativo in `startPlayback`, aggiornato una volta in `onAttemptFinished`
  (`learnMethod`); con l'opzione spenta l'ordine resta quello standard.
- `EventLog.kt`: logica pura del registro «Ultimi comandi» (Piano N° 7): eventi (`LogEvent`, anche
  `BRW` della ripresa con codici `ESITO_TIPO`, mai la classe del servizio), formato
  a righe, fusione con l'azzeramento, buffer in memoria (`EventLogBuffer`), prima nota dopo la
  connessione (`FirstNote`) e testi (`EventLogFormat`). Nel servizio `log(...)` scrive solo in
  memoria, `flushLog()` sul disco. Registro e statistiche stanno nel file `alwaysmu_diag` (non in
  `alwaysmu`, riscritto dallo stato a ogni controllo); «Azzera» incrementa `diag_generation` e il
  servizio scarta gli eventi in memoria e non apprende dal tentativo in corso (`DiagGeneration`).
- `ReceiverPicker.kt`: tasti (`MediaKeys`, UP 50 ms dopo il DOWN) e ricevitore MEDIA_BUTTON
  esportato; senza ricevitore esportato il tasto all'app non si invia.
- `AfterCall.kt`: logica pura delle chiamate (modi audio, attesa di 4 s dopo la fine, controllo ogni
  5 s in chiamata sotto Android 12; da Android 12 listener del modo audio).
- `StartupHold.kt`: logica pura dell'attesa all'avvio (Piano N° 37), testata sulla JVM. Il motivo
  (`StartReason`) arriva nell'extra `EXTRA_REASON` di `MusicWatchdogService.start` (BootReceiver: BOOT
  o UPDATE; app e azioni della notifica senza extra = USER; intent nullo = RESTART). Due fini separate:
  dopo il boot 12 s senza avvii (solo in memoria), dopo un aggiornamento un intervallo; USER toglie
  tutte e due, RESTART nessuna; vale la fine più lontana e lo stato dice il suo motivo. La fine
  dell'aggiornamento si cambia solo con `updateStartupHold`, che la salva col numero di boot
  (`Prefs.setStartupUpdate`); `onCreate` la rilegge con `StartupHold.restoreUpdate` (stesso boot, non
  finita, al massimo un intervallo massimo) e scarta il resto. La toglie (`StartupHold.onConnect`) solo
  una connessione che toglie anche le pause: stesse condizioni `DeviceProfiles.connectEndsSnooze`
  (connessione vera o ingresso in modalità auto non lampo, profilo attivo); mai in `openConnectGrace`,
  dove passa anche `startupConnect`. In `runCheck` si blocca solo l'avvio, dopo la finestra di
  tolleranza (`StartGate.block`, stato «Telefono appena acceso…» / «AlwaysMu aggiornata…»); un
  controllo postato da `onCreate` prima di `onStartCommand` non gira (`startCommandSeen`). Riga `HOLD`
  nel registro: detail = motivo arrivato (BOOT|UPDATE), value = ms del solo motivo arrivato
  (`remainingFor`), testo in secondi interi.
- `BootReceiver.kt`: riavvio dopo il boot o un aggiornamento, col motivo (`StartReason.forBroadcast`);
  prima avvia il servizio, poi ripristina il risveglio companion in `try/catch (e: Exception)`
  (`startObservingDevicePresence` può lanciare `DeviceNotAssociatedException`). Manifest: permessi e tipo del servizio; nelle `<queries>`
  le tre azioni dei servizi multimediali (classica, Media3 library e session) per la ripresa.
- `CompanionWakePolicy.kt` (pura), `CompanionWakeManager.kt`, `CompanionWakeService.kt`: risveglio
  opzionale quando un dispositivo Bluetooth associato con Android è vicino (da Android 12; permessi
  `REQUEST_OBSERVE_COMPANION_DEVICE_PRESENCE` e `REQUEST_COMPANION_START_FOREGROUND_SERVICES_FROM_BACKGROUND`):
  `ACTION_CHECK_NOW` col motivo RESTART, solo con servizio e opzione attivi. Il servizio è esportato e
  protetto da `BIND_COMPANION_DEVICE_SERVICE`; ogni componente esportato va anche in
  `scripts/componenti-esportati.json`, altrimenti la release si ferma.

## 2. Come scrivere la modifica
- Ogni decisione nuova (soglie, intervalli, priorità tra app, conversioni) va in una
  funzione pura in Kotlin senza import `android.*`, con un test in `app/src/test/`.
  `MusicController` e il servizio restano un sottile strato che chiama Android.
- Mai avviare la musica durante chiamate o suoneria: il controllo `isInCall()` viene prima di tutto.
- Le decisioni d'avvio passano da `startDecision` (`OutputPolicy.decide` + `DeviceProfiles.gate`);
  app, volume e attesa da `effective()` / `effectiveFor()`, mai da `prefs.selectedApp`/`volumePercent`
  nel servizio (solo in `globalSettings()` e, per il nome dell'app generale, in `appFor`); ogni `when`
  su `OutputDecision` gestisce anche `DEVICE_OFF`. Nomi dei dispositivi solo nella schermata
  «Dispositivi» e in `alwaysmu_devices`, mai in registro, stato, notifica o log Android.
- Mai PLAY_PAUSE in chiamata, con la musica che suona o che sta partendo, né due volte nello
  stesso tentativo (`AttemptBudget`).
- Nessun ciclo stretto: ogni riprova passa da `handler.postDelayed`, con intervallo
  minimo `Prefs.MIN_INTERVAL_S`. Eccezioni volute: verifica a passi di 500 ms dopo un comando,
  4 s dopo la fine di una chiamata, 5 s in chiamata sotto Android 12, controllo alla fine
  dell'attesa dopo il noisy se arriva prima dell'intervallo (al massimo 2 s con un'uscita esterna,
  `OutputPolicy.checkDelayDuringHold`), ricontrolli dell'instradamento a 0,5, 1,5 e 3 s dopo una
  rimozione (`OutputPolicy.nextRoutingRetryDelay`), ricontrollo alla fine dell'attesa all'avvio se
  arriva prima dell'intervallo, mai prima di 1 s (`StartGate.recheckDelayMs`).
- Il wake lock va sempre rilasciato (anche in `onDestroy`, dopo «Ferma» e nei rami di errore) e anche
  in attesa di cuffie o auto o con la pausa «fino alla connessione» (`WakePolicy`).
- Dopo «Ferma» (`prefs.enabled` falso) nessun runnable agisce: controllo, passi del tentativo,
  sorveglianza, ricontrolli dell'instradamento, controllo del flusso e conferma della pausa
  controllano `destroyed || !prefs.enabled`.
- Registro e statistiche dei metodi si scrivono sul disco solo a fine tentativo o dopo un evento
  (connessione, scollegamento, chiamata, pausa, prima nota, inizio di `runCheck`, `onDestroy`),
  mai nella verifica a passi di 500 ms né in un ciclo. Nel registro mai nomi o indirizzi dei
  dispositivi né testo libero: solo tipo di uscita, pacchetti, orari, durate e codici chiusi.
  Anche nello stato e nella notifica mai il nome del dispositivo: solo il tipo d'uscita
  (`output_kind_*`).
- Preferenze salvate: non rinominare le chiavi in `Prefs`; per cambiare formato aggiungi
  una conversione come `MusicApp.normalizeKey` e un test con il valore vecchio.

## 3. Flavor
- `standard`: senza accesso alle notifiche (`HAS_MEDIA_LISTENER = false`), si installa
  senza blocchi di Play Protect. Non aggiungere a `app/src/main/AndroidManifest.xml`
  permessi o servizi che richiedono l'accesso alle notifiche.
- `completa`: aggiunte solo in `app/src/completa/`.
- Il codice che usa il listener controlla `BuildConfig.HAS_MEDIA_LISTENER`.

## 4. Verifica
1. `bash .claude/hooks/wait_setup.sh android` (SDK pronto?).
2. `./gradlew testStandardDebugUnitTest testCompletaDebugUnitTest` (lo standard parte
   anche dall'hook a fine turno).
3. Se tocchi manifest o risorse: `./gradlew assembleStandardDebug assembleCompletaDebug`.
4. Il comportamento reale (servizio, notifiche, avvio app) si verifica solo sul
   telefono: scrivi all'utente cosa controllare dopo l'installazione.

Testi dell'interfaccia in italiano in `res/values/strings.xml`.

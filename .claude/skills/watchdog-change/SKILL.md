---
name: watchdog-change
description: Procedura per modificare come AlwaysMu rileva la musica, sceglie e avvia l'app, imposta il volume o pianifica i controlli. Usala per ogni modifica a MusicWatchdogService, MusicController, Prefs, MusicApp o ai permessi nel manifest.
---

# Modificare il servizio che tiene la musica accesa

## 1. Dove sta cosa
- `MusicWatchdogService.kt`: servizio in primo piano; `scheduleNext` → `runCheck` →
  `startPlayback` → `openAndPlay` → `verifyFinal`. Un solo tentativo alla volta
  (`attemptInProgress`), wake lock parziale solo quando serve.
- `MusicController.kt`: chiamate alle API Android (audio, sessioni media, avvio app).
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
  Una connessione vera (o l'ingresso in modalità auto) azzera l'attesa tra due aperture dell'app, un
  lampo no. Nei primi 2 s dopo il noisy si aspetta anche con un'uscita esterna ancora visibile
  (`OutputPolicy.NOISY_SETTLE_MS`, l'instradamento cambia dopo).
- `WakePolicy.kt`: logica pura del wake lock: tenuto con lavoro in corso (tentativo, sorveglianza
  dopo una perdita, conferma di pausa, chiamata) e con la pausa a tempo; rilasciato in attesa di
  cuffie o auto e con la pausa «fino alla connessione» (le risveglia l'evento di sistema).
- `PlaybackPhase.kt`, `StartupVerify.kt`: logica pura della fase di riproduzione (PLAYING,
  STARTING con caricamento/connessione aggiornati da ≤ 30 s, STOPPED) e della verifica a passi di
  500 ms dopo ogni comando (`awaitStart` nel servizio; fino a 8 s se sta partendo), testata sulla JVM.
- `AttemptBudget.kt`: logica pura del tetto ai comandi per tentativo (2 PLAY, 1 apertura,
  1 PLAY_PAUSE di riserva solo con l'opzione dell'app e mai se la musica sta partendo), della
  scelta del metodo di play (`PlayMethods`), dell'attesa di 5 min tra due aperture e del blocco
  della riserva dopo un PLAY_PAUSE inutile (`PlayPauseLock`). Nel servizio
  ogni comando passa da `sendPlay` / `sendPlayPause` / `launch`, che chiedono prima `allows`.
- `MethodRanker.kt`: logica pura del metodo di play ricordato per app (Piano N° 9): ordine dei 4
  metodi (sessione, tasto all'app, tasto di sistema, apertura) con prima l'ultimo riuscito,
  dimenticato dopo 3 fallimenti di fila, ordine standard ogni 10 tentativi; giudizio del
  tentativo dai passi (`AttemptStep`) e statistiche a righe (`MethodStatsCodec`); l'apertura per prima
  solo dopo 2 successi di fila o con «Apri l'app prima» (`launchFirst`). Nel servizio: letto
  a inizio tentativo in `startPlayback`, aggiornato una volta in `onAttemptFinished`
  (`learnMethod`); con l'opzione spenta l'ordine resta quello standard.
- `EventLog.kt`: logica pura del registro «Ultimi comandi» (Piano N° 7): eventi (`LogEvent`), formato
  a righe, fusione con l'azzeramento, buffer in memoria (`EventLogBuffer`), prima nota dopo la
  connessione (`FirstNote`) e testi (`EventLogFormat`). Nel servizio `log(...)` scrive solo in
  memoria, `flushLog()` sul disco. Registro e statistiche stanno nel file `alwaysmu_diag` (non in
  `alwaysmu`, riscritto dallo stato a ogni controllo); «Azzera» incrementa `diag_generation` e il
  servizio scarta gli eventi in memoria e non apprende dal tentativo in corso (`DiagGeneration`).
- `ReceiverPicker.kt`: tasti (`MediaKeys`, UP 50 ms dopo il DOWN) e ricevitore MEDIA_BUTTON
  esportato; senza ricevitore esportato il tasto all'app non si invia.
- `AfterCall.kt`: logica pura delle chiamate (modi audio, attesa di 4 s dopo la fine, controllo ogni
  5 s in chiamata sotto Android 12; da Android 12 listener del modo audio).
- `BootReceiver.kt`: riavvio dopo il boot. Manifest: permessi e tipo del servizio.

## 2. Come scrivere la modifica
- Ogni decisione nuova (soglie, intervalli, priorità tra app, conversioni) va in una
  funzione pura in Kotlin senza import `android.*`, con un test in `app/src/test/`.
  `MusicController` e il servizio restano un sottile strato che chiama Android.
- Mai avviare la musica durante chiamate o suoneria: il controllo `isInCall()` viene prima di tutto.
- Mai PLAY_PAUSE in chiamata, con la musica che suona o che sta partendo, né due volte nello
  stesso tentativo (`AttemptBudget`).
- Nessun ciclo stretto: ogni riprova passa da `handler.postDelayed`, con intervallo
  minimo `Prefs.MIN_INTERVAL_S`. Eccezioni volute: verifica a passi di 500 ms dopo un comando,
  4 s dopo la fine di una chiamata, 5 s in chiamata sotto Android 12, controllo alla fine
  dell'attesa dopo il noisy se arriva prima dell'intervallo (al massimo 2 s con un'uscita esterna,
  `OutputPolicy.checkDelayDuringHold`).
- Il wake lock va sempre rilasciato (anche in `onDestroy`, dopo «Ferma» e nei rami di errore) e anche
  in attesa di cuffie o auto o con la pausa «fino alla connessione» (`WakePolicy`).
- Dopo «Ferma» (`prefs.enabled` falso) nessun runnable agisce: controllo, passi del tentativo,
  sorveglianza, secondo controllo dell'instradamento, controllo del flusso e conferma della pausa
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

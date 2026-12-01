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
  dell'utente, testata sulla JVM.
- `ConnectGrace.kt`: logica pura della finestra di tolleranza dopo la connessione (nessun avvio
  durante la finestra, un solo controllo alla fine, almeno 10 s con le app che riprendono da
  sole) e del filtro dei doppioni di connessione (`ConnectDedupe`, 3 s), testata sulla JVM.
- `PlaybackPhase.kt`, `StartupVerify.kt`: logica pura della fase di riproduzione (PLAYING,
  STARTING con caricamento/connessione aggiornati da ≤ 30 s, STOPPED) e della verifica a passi di
  500 ms dopo ogni comando (`awaitStart` nel servizio; fino a 8 s se sta partendo), testata sulla JVM.
- `AttemptBudget.kt`: logica pura del tetto ai comandi per tentativo (2 PLAY, 1 apertura,
  1 PLAY_PAUSE di riserva solo con l'opzione dell'app e mai se la musica sta partendo), della
  scelta del metodo di play (`PlayMethods`), dell'attesa di 5 min tra due aperture e del blocco
  della riserva dopo un PLAY_PAUSE inutile (`PlayPauseLock`). Nel servizio
  ogni comando passa da `sendPlay` / `sendPlayPause` / `launch`, che chiedono prima `allows`.
- `ReceiverPicker.kt`: tasti (`MediaKeys`, UP 50 ms dopo il DOWN) e ricevitore MEDIA_BUTTON
  esportato; senza ricevitore esportato il tasto all'app non si invia.
- `AfterCall.kt`: logica pura delle chiamate (modi audio, attesa di 4 s dopo la fine, controllo ogni
  10 s in chiamata sotto Android 12; da Android 12 listener del modo audio).
- `BootReceiver.kt`: riavvio dopo il boot. Manifest: permessi e tipo del servizio.

## 2. Come scrivere la modifica
- Ogni decisione nuova (soglie, intervalli, priorità tra app, conversioni) va in una
  funzione pura in Kotlin senza import `android.*`, con un test in `app/src/test/`.
  `MusicController` e il servizio restano un sottile strato che chiama Android.
- Mai avviare la musica durante chiamate o suoneria: il controllo `isInCall()` viene prima di tutto.
- Mai PLAY_PAUSE in chiamata, con la musica che suona o che sta partendo, né due volte nello
  stesso tentativo (`AttemptBudget`).
- Nessun ciclo stretto: ogni riprova passa da `handler.postDelayed`, con intervallo
  minimo `Prefs.MIN_INTERVAL_S`.
- Il wake lock va sempre rilasciato (anche in `onDestroy` e nei rami di errore).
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

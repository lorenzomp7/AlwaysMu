# AlwaysMu

App Android (Kotlin, minSdk 26, targetSdk 35) che a intervalli regolari controlla
se c'è musica e, se manca, avvia l'app scelta, preme play e imposta il volume.
Lavora su `main_claude` salvo indicazione diversa: ogni push su `main_claude` o
`main` compila gli APK e **pubblica una release GitHub**.

## Struttura (`app/src/main/java/com/alwaysmu/app/`)

- `MusicWatchdogService.kt`: servizio in primo piano, controllo periodico, tentativi di avvio.
- `MusicController.kt`: rilevamento musica, volume, comandi play, apertura app (API Android).
- `VolumeMath.kt`: conversione percentuale ↔ indice volume, pura e testata.
- `OutputPolicy.kt`: uscita audio (Bluetooth, cablata, modalità auto/Android Auto, altoparlante), quando avviare o mettere in pausa, sorveglianza di 20 s dopo la perdita di cuffie o auto; pura e testata.
- `SnoozePolicy.kt`, `PauseDetector.kt`: pausa temporanea dalla notifica (15 min, 1 h, fino alla connessione) e riconoscimento della pausa dell'utente con pausa automatica (nella completa dalla sessione seguita; il flusso audio solo dopo un avvio di AlwaysMu o una ripartenza da sola dopo la connessione, `PauseArming`, con la prima fermata entro 15 s dall'avvio con un comando; una pausa dell'utente durante una pausa a tempo la allunga); pure e testate.
- `ConnectGrace.kt`: finestra di tolleranza dopo la connessione di cuffie o auto (0–30 s, almeno 10 s con le app che riprendono da sole), filtro dei doppioni di connessione (3 s), ingresso in modalità auto come connessione, ricollegamento entro 5 s che non toglie la pausa (`AddedOutput`), avvio del servizio entro 5 min dal boot con un'uscita esterna come connessione; pura e testata.
- `WakePolicy.kt`: quando tenere il wake lock (rilasciato in attesa di cuffie o auto e con la pausa «fino alla connessione»); pura e testata.
- `PlaybackPhase.kt`, `StartupVerify.kt`: fase della riproduzione (suona, sta partendo con
  caricamento o connessione, ferma) e verifica a passi di 500 ms dopo ogni comando (fino a 8 s se
  sta partendo); pure e testate.
- `AttemptBudget.kt`: tetto ai comandi per tentativo (2 PLAY, 1 apertura, 1 PLAY_PAUSE di riserva
  solo con l'opzione dell'app), scelta del metodo di play (`PlayMethods`), esito del tentativo,
  attesa di 5 min tra due aperture, blocco della riserva dopo un PLAY_PAUSE inutile
  (`PlayPauseLock`, fino alla musica vista partire o a una connessione), passi del tentativo in
  ordine (`AttemptStep`); pura e testata.
- `MethodRanker.kt`: metodo di play ricordato per app (prima l'ultimo riuscito, dimenticato dopo 3
  fallimenti di fila, ordine standard ogni 10 tentativi; l'apertura dell'app per prima solo dopo 2
  successi di fila, `launchFirst`) e formato a righe delle statistiche (`MethodStatsCodec`, chiave
  `method_stats`); pura e testata.
- `EventLog.kt`: registro «Ultimi comandi» (ultimi 100 eventi, formato a righe, chiave `event_log`
  nel file di preferenze a parte `alwaysmu_diag` con `method_stats` e `diag_generation`; azzeramento
  per generazione, `DiagGeneration`, non per orario;
  solo tipo di uscita, pacchetti, orari, durate e codici chiusi), buffer in memoria, prima nota dopo
  la connessione e testi italiani delle righe (`EventLogFormat`); pura e testata.
- `ReceiverPicker.kt`: tasti multimediali (`MediaKeys`) e scelta del ricevitore MEDIA_BUTTON
  esportato a cui inviare il tasto all'app; pura e testata.
- `AfterCall.kt`: chiamate (modi audio, attesa di 4 s dopo la fine, controllo ogni 5 s in chiamata
  sotto Android 12); pura e testata.
- `Prefs.kt`, `MusicApp.kt`: impostazioni e catalogo app; la logica nel companion è testata.
- `MainActivity.kt`: interfaccia e permessi. `BootReceiver.kt`: riavvio dopo il boot.
- Due flavor: `standard` (senza accesso alle notifiche) e `completa`
  (`HAS_MEDIA_LISTENER`, manifest in `app/src/completa/`).

## Comandi (JDK 17 + Android SDK platform 35)

| Scopo | Comando |
|---|---|
| **Verifica standard** | `./gradlew testStandardDebugUnitTest` |
| Test di entrambi i flavor | `./gradlew testStandardDebugUnitTest testCompletaDebugUnitTest` |
| APK | `./gradlew assembleStandardDebug assembleCompletaDebug` |
| Test degli script (`scripts/`) | `python3 -m unittest discover -s scripts` |
| REA in Claude Code e Claude Desktop (Windows, una volta) | `powershell -ExecutionPolicy Bypass -File .claude\rea\installa-windows.ps1` |
| REA su Linux/macOS (nel cloud lo fa l'avvio della sessione) | `bash .claude/rea/installa.sh`; controllo: `node .claude/rea/check.mjs [file.apk]` |
| Audit delle app musicali dagli APK (senza telefono) | `python3 scripts/audit_app_musicali.py --apk <file o cartelle>` → `docs/compatibilita.md` |

I test JVM stanno in `app/src/test/`. Esegui la verifica standard prima di
dichiarare finito un cambio; se l'SDK Android non è disponibile dillo invece di
dichiarare i test passati.

## Regole del progetto

- Metti la logica decisionale nuova in funzioni pure (come `VolumeMath`) con un
  test JVM; lascia in `MusicController` solo le chiamate alle API Android.
- Non avviare mai la musica durante chiamate o suoneria (`isInCall`).
- Non rompere la compatibilità delle preferenze salvate: chiavi in `Prefs`,
  conversione delle vecchie chiavi in `MusicApp.normalizeKey`.
- Il flavor `standard` non deve dichiarare l'accesso alle notifiche (Play Protect).
- `debug.keystore` è voluto (firma stabile tra build): non cambiarlo.
- Testi dell'interfaccia in italiano (`res/values/strings.xml`).

## Autore dei commit

- I commit vanno a nome di Lorenzo, così risulta tra i contributor della repo:
  `git -c user.name="Lorenzo Mainetti" -c user.email="119352170+lorenzomp7@users.noreply.github.com" commit ...`
- L'agente si indica come co-autore con la riga `Co-Authored-By:` nel messaggio.
- Per i cambi solo di documentazione aggiungi `[skip ci]` al titolo, così non
  viene pubblicata una release APK inutile.

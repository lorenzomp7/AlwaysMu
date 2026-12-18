# AlwaysMu

App Android (Kotlin, minSdk 26, targetSdk 35) che a intervalli regolari controlla
se c'è musica e, se manca, avvia l'app scelta, preme play e imposta il volume.
Lavora su `main_claude` salvo indicazione diversa: ogni push su `main_claude` o
`main` compila gli APK e **pubblica una release GitHub**.

## Mappa del codice (`app/src/main/java/com/alwaysmu/app/`)

Una riga per gruppo di file; i dettagli (chiavi, soglie, casi limite, voci del Piano) sono nel
documento indicato. Prima di cambiare un gruppo leggi il suo documento.

Avvio della musica e comandi → [docs/avvio-e-comandi.md](docs/avvio-e-comandi.md)
- `MusicWatchdogService.kt`: servizio in primo piano, controllo periodico, tentativi di avvio.
- `CheckSchedule.kt`, `AttemptNotice.kt`: ultimo/prossimo controllo ed esiti dei tentativi, in memoria per l'interfaccia.
- `CallLikeLearnPolicy.kt`, `NoMusicStatus.kt`: impara «apri prima l'app» (audio come chiamata), testo «Nessuna musica».
- `MusicController.kt`: rilevamento musica, volume, comandi play, apertura app (API Android).
- `PlaybackUsagePolicy.kt`, `SpotifyBroadcastPolicy.kt`: attribuzione dell'audio (solo standard).
- `NotificationSessionRegistry.kt`, `NotificationPlayPolicy.kt`: sessioni e Play dalla notifica (completa).
- `SessionCheckPolicy.kt`, `SessionErrorPolicy.kt`: stato della sessione seguita (completa).
- `PlaybackPhase.kt`, `StartupVerify.kt`: fase della riproduzione e verifica dopo ogni comando.
- `AttemptBudget.kt`, `RelaunchBackoff.kt`: tetto ai comandi per tentativo e attesa tra due aperture.
- `BrowserResume.kt`, `MethodRanker.kt`, `ReceiverPicker.kt`: ripresa senza aprire l'app, metodi, tasti.
- `StartupHold.kt`: attesa all'avvio del servizio (motivo dell'avvio, boot, aggiornamento).
- `NetworkPolicy.kt`, `PlayFromSearchPolicy.kt`, `UrlFallbackPolicy.kt`, `BrowserPagePolicy.kt`: rete (attesa tranne «Ha contenuti scaricati»), play-from-search, pagina web.
- `EmptyResumePolicy.kt` (`EmptyResumePolicy`, `EmptyCommandPolicy`, `PlaylistUriPolicy`): cosa fare senza niente da riprendere, per dispositivo (ricerca vuota o playlist).
- `CommandableAppsPolicy.kt`, `DefaultMusicAppPolicy.kt`: app comandabili e app musicale predefinita.
- `LaunchDispatch.kt` (`LaunchDispatchPolicy`): apertura in background (Piano N° 23), `LaunchFallbackPolicy.kt`, `HomeReturnPolicy.kt`.
- `HomeReturnRunner.kt` (con `HomeReturnHost`), `LaunchFallbackNotifier.kt` (con `LaunchFallbackHost`): ritorno alla Home
  (Piano N° 40) e avviso di ripartenza (Piano N° 39) tolti dal servizio (Piano N° 69, passo 6); la notifica Android resta nel servizio.
- `QuietAndSnoozeAlarms.kt` (con `QuietAndSnoozeAlarmsHost`): stato delle fasce di silenzio e allarmi di transizione e di fine pausa
  (Piano N° 16 e N° 18) tolti dal servizio (Piano N° 69, passo 6.3); AlarmManager e PendingIntent restano nel servizio, dietro l'host.
- `LaunchBridgePolicy.kt`, `LaunchBridgeActivity.kt`: apertura con il telefono bloccato, opzione «Accendi lo schermo per aprire l'app» (Piano N° 38).
- `CompanionWakePolicy.kt`, `CompanionWakeManager.kt`, `CompanionWakeService.kt`: risveglio companion.

Volume → [docs/volume.md](docs/volume.md)
- `VolumeMath.kt`, `VolumeOverridePolicy.kt`: conversioni, tetto, volume solo all'avvio o sempre.
- `VolumeRampPolicy.kt`, `VolumeGuardPolicy.kt`, `VolumeSequencePolicy.kt`, `VolumeGuardWatcher.kt`: salita graduale, sorveglianza dopo la connessione, volume alla connessione e collegamenti Android della finestra (observer, broadcast).
- `VolumeDisconnectPolicy.kt`, `VolumeNudgePolicy.kt`: volume alla disconnessione e ri-sincronizzazione.
- `VolumeDisconnect.kt`: volume alla disconnessione tolto dal servizio (Piano N° 69, passi 1-2), con `VolumeHardware.kt`
  (implementata da `MusicController`), `Clock.kt`, `Scheduler.kt` (orologio e compiti rimandati sostituibili nei test) e
  `DeviceKeyMatch.kt` (stesso dispositivo, anche rinominato).
- `VolumeRampRunner.kt` (con `VolumeRampHost`): salita graduale tolta dal servizio (Piano N° 69, passo 3), sugli stessi
  `VolumeHardware` e `Scheduler`; la ripresa resta nel servizio (`applyVolumeWithOverride` è in `VolumeDirector` dal passo 5).
- `VolumeGuardRunner.kt` (con `VolumeGuardHost`), `VolumeObserver.kt`: sorveglianza del volume dopo la connessione tolta dal servizio
  (Piano N° 69, passo 4); observer e broadcast restano in `VolumeGuardWatcher.kt`.
- `VolumeNudgeRunner.kt` (con `VolumeNudgeHost`, `PendingVolumeNudge`): ritocco del volume (Piano N° 43) tolto dal servizio
  (Piano N° 69, passo 5), sulla guardia e sugli stessi `VolumeHardware` e `Scheduler`.
- `VolumeDirector.kt` (con `VolumeDirectorHost`): `applyVolumeWithOverride`, `applyVolumeCap`, `applyAttemptVolume` tolti dal
  servizio (Piano N° 69, passo 5); il servizio crea i runner e chiama ancora direttamente quelli dei passi 2-5 per
  accensione, spegnimento, «Ferma» e cambio uscita.

Regole e pause → [docs/regole-e-pause.md](docs/regole-e-pause.md)
- `OutputPolicy.kt`: uscita audio, quando avviare o mettere in pausa.
- `SnoozePolicy.kt`, `PauseDetector.kt`: pause dalla notifica e pausa dell'utente.
- `ConnectGrace.kt`, `ConnectionTimingPolicy.kt`: tolleranza dopo la connessione e suo apprendimento.
- `AskOnConnectPolicy.kt`, `AskOpenActivity.kt`: «chiedi alla connessione» e il suo pulsante «Apri app».
- `AskOnConnectFlow.kt` (con `AskOnConnectHost`): episodio, attese, lampo e cancello della domanda tolti dal servizio (Piano N° 69,
  passo 6.4); la notifica Android della domanda (costruzione e invio) resta nel servizio, dietro l'host.
- `ServiceNotifier.kt` (con `ServiceNotifierHost`): `setStatus` e `statusSeq` tolti dal servizio (Piano N° 69, passo 6.5); costruzione e invio della
  notifica di stato, azioni, canali e primo piano restano nel servizio, dietro l'host.
- `WakePolicy.kt`, `IdleCheckPolicy.kt`, `AfterCall.kt`: wake lock, controlli a riposo, chiamate.
- `QuietHoursPolicy.kt` (`QuietWindow`, `QuietSchedule`), `QuietScheduleCodec.kt`: fasce di silenzio (elenco, formato AMQH1), per dispositivo con `appliesTo`.

Interfaccia → [docs/interfaccia.md](docs/interfaccia.md) (le 5 regole dei testi: [docs/testi.md](docs/testi.md))
- `MainActivity.kt`, `Prefs.kt`, `MusicApp.kt`: interfaccia, permessi, impostazioni e catalogo app;
  `BootReceiver.kt` (riavvio dopo boot o aggiornamento) è descritto con `MainActivity`.
- `IntervalSteps.kt`, `IntervalSection.kt`, `SectionCollapsePolicy.kt`, `FirstRunPolicy.kt`, `FirstRunActivity.kt`: intervallo (salvato e applicato subito), sezione «Avanzate», prima configurazione a tre schermate.
- `StatusPanel.kt`, `StatusIconPolicy.kt`, `CheckTimesPolicy.kt`: icona di stato sempre presente, spunta quando lo stato passa a «in riproduzione» (nessuna con le animazioni spente), riga ultimo/prossimo controllo.
- `ConfirmHapticPolicy.kt`, `ContentColumnLayout.kt` (con `ContentColumnWidth`): vibrazione di Avvia/Ferma (CONFIRM da API 30, spenta con le animazioni spente), colonna del contenuto al massimo 600 dp in orizzontale.
- `UiNotices.kt`, `SnackbarPolicy.kt`, `PendingCommit.kt`: snackbar sopra la barra fissa al posto dei Toast; i tre casi dell'Excel (volume, «Ferma» con `SnoozePolicy.restoreAfterUndo`, «non risponde · Riprova») e niente finestre di conferma: ogni azione distruttiva ha «Annulla» (o si compie alla chiusura se non si può disfare).
- `VolumeSliderCommit.kt`: quando salvare il volume dello slider (tocco, tastiera, TalkBack): un salvataggio, un riavvio e una snackbar per gesto.
- `PermissionRows.kt`, `PermissionPanel.kt`, `StatusAnnounce.kt`: righe dei permessi (pagina principale e prima configurazione) e testo di stato, letto da TalkBack tramite la regione live (nessun annuncio manuale).
- `AppStatsText.kt`: statistiche dell'app in «Diagnostica» (metodo ricordato, «Ripresa diversa: N volte»).
- `AppSearchPolicy.kt`, `AppPickerDialog.kt`: scelta dell'app musicale con ricerca (pannello dal basso).
- `TilePolicy.kt`, `AlwaysMuTileService.kt`, `ShortcutPolicy.kt`, `LegacyShortcuts.kt`, `res/xml/shortcuts.xml`: riquadro e scorciatoie statiche.
- `CompatibilityPolicy.kt`, `CompatibilityActivity.kt`: controllo di compatibilità.
- `MethodTrialPolicy.kt` (`TrialResultCodec`, `TrialTable`, `TrialGate`), `AppTrialActivity.kt`: «Prova app», prova reale dei metodi (#21 fase B, dettagli in `docs/compatibilita.md`).
- `app/src/main/baseline-prof.txt`: Baseline Profile manuale, finché non c'è quello generato dal modulo
  `:baselineprofile` (generatore e Macrobenchmark dell'avvio, telefono o emulatore in CI (`baseline-profile.yml`): [baselineprofile/README.md](baselineprofile/README.md)).

Profili per dispositivo → [docs/profili-dispositivo.md](docs/profili-dispositivo.md)
- `DeviceProfiles.kt`, `DeviceRows.kt`, `DevicesActivity.kt`: formato AMDEV e schermata «Dispositivi».

Registro e privacy → [docs/registro-e-privacy.md](docs/registro-e-privacy.md)
- `FreeTextPolicy.kt`, `LiveStatus.kt`: testo libero da altre app, solo nello stato live.
- `EventLog.kt`, `SessionStateLog.kt`, `EventLogActivity.kt` (schermata «Registro»), `TrackCheck.kt`, `TrackReferenceStore.kt`, `TrackWarnings.kt`: registro «Ultimi comandi», cambi di stato della sessione `SES`, ripresa del brano `TRK` e contatore.

Due flavor: `standard` (senza accesso alle notifiche) e `completa`
(`HAS_MEDIA_LISTENER`, manifest in `app/src/completa/`).

## Comandi (JDK 17 + Android SDK platform 35)

| Scopo | Comando |
|---|---|
| **Verifica standard** | `./gradlew testStandardDebugUnitTest` |
| Test di entrambi i flavor | `./gradlew testStandardDebugUnitTest testCompletaDebugUnitTest` |
| APK | `./gradlew assembleStandardDebug assembleCompletaDebug` |
| APK come le release | `./gradlew assembleStandardRelease assembleCompletaRelease` |
| Test degli script (`scripts/`) | `python3 -m unittest discover -s scripts` |
| REA in Claude Code e Claude Desktop (Windows, una volta) | `powershell -ExecutionPolicy Bypass -File .claude\rea\installa-windows.ps1` |
| REA su Linux/macOS (nel cloud lo fa l'avvio della sessione) | `bash .claude/rea/installa.sh`; controllo: `node .claude/rea/check.mjs [file.apk]` |
| Audit delle app musicali dagli APK (senza telefono) | `python3 scripts/audit_app_musicali.py --apk <file o cartelle>` → `docs/compatibilita.md` |

I test JVM stanno in `app/src/test/`. Esegui la verifica standard prima di
dichiarare finito un cambio; se l'SDK Android non è disponibile dillo invece di
dichiarare i test passati.

## Verifica senza Gradle

Se l'SDK Android non si scarica (sessioni cloud senza `dl.google.com`), Gradle non gira:
dillo all'utente invece di dichiarare i test passati (come chiede CLAUDE.md).
- Una compilazione con `kotlinc` contro `android.jar` 35 e stub delle librerie, con i test JVM
  eseguiti sulle classi compilate, è solo un controllo approssimato: quegli strumenti (stub e
  script) non sono nella repo, vanno preparati a parte.
- `python3 -m unittest discover -s scripts` gira sempre: eseguilo comunque.
- Nel rapporto e nel commit scrivi «senza Gradle»: la verifica vera è la CI.

## Regole del progetto

- Metti la logica decisionale nuova in funzioni pure (come `VolumeMath`) con un
  test JVM; lascia in `MusicController` solo le chiamate alle API Android.
- Non avviare mai la musica durante chiamate o suoneria (`isInCall`).
- Non rompere la compatibilità delle preferenze salvate: chiavi in `Prefs`,
  conversione delle vecchie chiavi in `MusicApp.normalizeKey`.
- Il flavor `standard` non deve dichiarare l'accesso alle notifiche (Play Protect).
- `debug.keystore` è voluto (firma stabile tra build): non cambiarlo.
- Testi dell'interfaccia in italiano (`res/values/strings.xml`), con le 5 regole di `docs/testi.md`.
- Segui il «Cosa fare» della voce del Piano; se te ne scosti, dichiara la deviazione
  in «Realizzazione» (e nel messaggio del commit).
- Una voce resta «Fatta = No» finché Lorenzo non l'ha provata sul Pixel.
- Niente responsabilità nuove in `MusicWatchdogService`: mettile in classi nuove.
- Il comportamento si prova con test JVM; i test Python (`scripts/`) solo per
  manifest, risorse e release.

## Coder Muse

- Se lavori come Coder Muse su un'issue del Piano, segui anche `docs/regole-coder.md`:
  se c'è un contrasto, vale quel file.

## Autore dei commit

- I commit vanno a nome di Lorenzo, così risulta tra i contributor della repo:
  `git -c user.name="Lorenzo Mainetti" -c user.email="119352170+lorenzomp7@users.noreply.github.com" commit ...`
- L'agente si indica come co-autore con la riga `Co-Authored-By:` nel messaggio.
- Per i cambi solo di documentazione aggiungi `[skip ci]` al titolo, così non
  viene pubblicata una release APK inutile.

## Dove sono i dettagli

- `docs/`: un documento per gruppo di file (vedi «Mappa del codice»), più
  `docs/testi.md` (le 5 regole dei testi) e `docs/compatibilita.md` (audit delle app musicali).
- `docs/piano-divisione-servizio.md`: piano per dividere `MusicWatchdogService` (sessione dedicata).
- `README.md`: cosa fa l'app per chi la usa.
- `tasks/todo.md` e `tasks/plan.md`: lavoro in corso.
- Il Piano di Lorenzo (Excel «Piano di battaglia»): «Cosa fare» e «Realizzazione» di ogni voce.
- Storia delle scelte: messaggi dei commit (`git log -- <file>`).

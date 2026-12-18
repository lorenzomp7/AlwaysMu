# Piano di divisione di MusicWatchdogService (sessione dedicata)

Scritto il 13/12/2026 dopo aver rinunciato a E1 (VolumeDirector) nella sessione di Muse: il servizio
ha 5893 righe (main_muse 2331a3d) e la regia del volume, l'unica parte letta riga per riga, non
si può spostare «così com'è» con test su un host finto senza riscrivere un centinaio di punti di
chiamata. Questo piano dice in che ordine farlo, con quali test prima e cosa provare sul Pixel.
Stima: **2–3 sessioni** (sessione 1: passi 1–3; sessione 2: passi 4–5; sessione 3: passo 6).
Le righe sono quelle di 2331a3d: ricontrollarle all'inizio, B le cambia spesso.

## Regole per tutti i passi

- Refactor puro: nessuna logica nuova, nessun cambio di comportamento, un passo per commit
  («E1: …», «E2: …»), mai due passi nello stesso commit.
- Prima di spostare si scrivono i **test di caratterizzazione** sul codice com'è (host finto con
  orologio, scheduler e volume finti); i test devono passare prima e dopo lo spostamento.
- Il servizio resta l'unico proprietario del ciclo di vita: crea gli oggetti estratti in
  `onCreate`, li chiama dagli stessi punti di oggi e li spegne in `onDestroy`/«Ferma».
- Nessun altro Coder lavora nel servizio durante un passo (accordarsi con chi ha la zona B).
- Dopo ogni passo: verifica standard (Gradle o CI), prova sul Pixel della voce indicata, poi il
  passo successivo. Se la prova sul Pixel non è possibile, ci si ferma.

## Mappa del servizio (2331a3d)

| Righe | Sezione | Note e dipendenze |
|---|---|---|
| 1–977 | Stato, `onCreate`, `onStartCommand`, azioni | Tutte le variabili di stato (volume 163–340), ricevitori, `onDestroy`. |
| 978–1477 | Uscita audio (`refreshOutput`, connessioni, noisy) | Legge e scrive `activeKey`, `connectedAt`, `volumeConnectionId`, `lastDisconnectEvent*`; chiama `beginVolumeConnection`, `observeStableVolume`, `maybeScheduleVolumeDisconnect`, `cancelVolumeNudge`, `finishVolumeGuard`. |
| 1478–1670 | Pausa temporanea e pausa dell'utente | Snooze, `PauseDetector`; legge `askEpisode`. |
| 1671–1773 | Profili per dispositivo | `effective()`, `effectiveFor(key)`, `profileFor`, `rememberDevice`. Usati ovunque. |
| 1774–2095 | Volume alla disconnessione (N° 30) | `disconnectModeFor`, `beginVolumeConnection`, `observeStableVolume`, `updateConnectionObserved`, `noteAppliedVolume`, `maybeScheduleVolumeDisconnect`, `cancelVolumeDisconnect`, `fireVolumeDisconnect`. |
| 2096–2119 | Ciclo di controllo (`scheduleNext`, `postCheck`, `cancelCheck`) | Unico punto che programma il controllo (N° 55). |
| 2120–2251 | `applyVolumeWithOverride` (N° 11, 28, 30, 43) | Punto d'ingresso del volume scelto: nudge rimandato, blocchi della guardia, attesa di stabilizzazione, piano dell'override, rampa o applicazione. |
| 2253–2716 | Guardia e nudge (N° 11, 43) | `isFirstVolumeGuard`, `markVolumeGuarded`, `volumeGuardGuardsPass`, `armOrMarkVolumeGuard*`, `markVolumeNudgeInterventionBlock`, `maybeNudgeThenArmGuard`, `onVolumeNudgeRestore`, `cancelVolumeNudge`, `resolveCancelledVolumeNudgeOnReturn`, `schedulePendingVolumeApply`, `onPendingVolumeApply`, `cancelPendingVolumeApply`. |
| 2718–2926 | Finestra di sorveglianza (N° 11) | `startVolumeGuard` (ContentObserver su `volume_music` + rilettura ogni 0,5 s), `volumeGuardPoll`, `onVolumeGuardObserved`, `finishVolumeGuard`, `maybeSaveManualVolume`. |
| 2928–3090 | Rampa (N° 28) | `volumeRampGuardsPass`, `startVolumeRamp`, `applyVolumeRampStep`, `abortVolumeRamp`, `stopVolumeRampForRetry`, `cancelVolumeRamp`. |
| 3092–3124 | Tetto e volume del tentativo (N° 29) | `applyVolumeCap`, `applyAttemptVolume`. |
| 3125–3559 | «Chiedi alla connessione» (N° 25) | Episodio, attesa del lampo, notifica, risposte; contiene anche `matchesKey` (usato da tutto il volume: va spostato in un file comune). |
| 3560–3789 | Avviso di ripartenza (N° 39) | Notifica, episodio, tocco come privilegio. |
| 3790–3943 | Ritorno alla Home (N° 40) | Candidato, pending, righe HOME; `HomeReturnPolicy` è già pura. |
| 3944–4068 | Fasce di silenzio e allarmi (N° 16, 18) | `isQuietNow`, allarmi quiet e fine pausa, `notePlaying`. |
| 4069–4982 | Controllo e tentativo | `runCheck`, `startPlayback`, metodi di play, ripresa, apertura, pagina scelta. Il cuore: ultimo a essere toccato. |
| 4983–5465 | Comandi (agganci del registro) e fine tentativo | `finishAttempt`, `finishPlaying`, osservazione del brano (N° 22). |
| 5466–5558 | Registro «Ultimi comandi» | `log`, `flushLog`, prima nota. |
| 5559–5621 | Wake lock | `updateWakeLock` legge i pending del volume (disconnessione, nudge, applicazione rimandata, rampa, guardia). |
| 5622–5893 | Notifica, stato, backoff, canali, companion | `setStatus`, `buildNotification`, `RelaunchBackoff`. |

Legami della regia del volume (righe 1774–3124) misurati il 13/12/2026: `music.` 47 volte,
`matchesKey` 34, `volumeConnectionId` 34, `activeKey` 27, `handler` 18, `prefs.` 14,
`SystemClock` 12, `effectiveFor` 10, `updateWakeLock` 10, `log(` 7, `lastConnectedKey` 6,
`destroyed` 6, `HandlerCompat` 5, `ContentObserver` 4, `isQuietNow` 3, `refreshOutput` 3,
`postCheck` 3, `connectedAt` 3, `askEpisode` 2, `startDecision` 2. Lo stato del volume è letto
anche fuori dalla sezione circa 40 volte (uscita audio, wake lock, `onDestroy`, «Ferma»).

## Passi

### Passo 1 – VolumeHardware, Clock e Scheduler (sessione 1)
- Cosa: tre interfacce in file nuovi.
  - `VolumeHardware`: `currentVolumeIndex`, `applyVolumeIndex`, `applyVolume`, `volumeIndexFor`,
    `maxVolumeIndex`, `isVolumeFixed`, `isInCall`, `currentOutputKind`, `activeOutputKey`.
    `MusicController` le implementa senza cambiare corpo.
  - `Clock` (`elapsedRealtime`) e `Scheduler` (`postDelayed(token, delay, block)`,
    `cancel(token)`, sopra `Handler`/`HandlerCompat`).
  - `VolumeObserver` (registra e toglie l'osservatore di `volume_music`) per la guardia.
  - `matchesKey` spostata in un oggetto puro comune.
- Servizio: nessuna riga cambiata in questo passo, salvo la creazione degli adattatori.
- Test prima: `ScriptedScheduler` e `FakeVolumeHardware` (indici, massimo, volume fisso,
  applicazione rifiutata) con test propri; `matchesKey` con i casi di oggi.
- Pixel: nessuna prova (niente cambia).
- Rischio: basso. Da solo non porta beneficio: si fa solo insieme al passo 2.
- Stato: **fatto, da provare** (Piano N° 69, passi 1-2 insieme). `VolumeObserver` è arrivato col
  passo 4. `matchesKey` è `DeviceKeyMatch.same`; nel servizio resta come delega di una riga.

### Passo 2 – Disconnessione (N° 30) (sessione 1)
- Cosa: `VolumeDisconnect` con lo stato `lastObservedVolume`, `volumeConnectionState`,
  `pendingVolumeDisconnect`, `lastDisconnectEvent*` e le funzioni delle righe 1774–2095. Host
  minimo: `activeKey`, `volumeConnectionId`, `connectedAt`/`graceMs`, profili, `prefs.enabled`,
  `log`/`flushLog`, `updateWakeLock`, `destroyed`, `lastConnectedKey`.
- Intreccio da gestire: `observeStableVolume`, `updateConnectionObserved` e `noteAppliedVolume`
  leggono lo stato del nudge, della guardia e dell'override. Si passano come lettura (funzione
  `isNudgeStep(key, connId, index)` dell'host) finché il passo 5 non li porta nel direttore.
- Test di caratterizzazione prima:
  - connessione vera congela lo snapshot; lampo e avvio non lo sovrascrivono;
  - osservazione stabile solo fuori guardia, applicazione rimandata, nudge, chiamata, volume
    fisso e tolleranza; mai il passo abbassato del nudge;
  - pending armato solo con evento reale recente e modo diverso da «lascia»; uno alla volta;
    annullato dal ricollegamento;
  - fuoco a +3 s: RESTORE, LEARN (profilo esistente, idempotente), SKIP_*, FAILED; una riga VOL;
    wake lock tenuto solo col pending vivo.
- Pixel: cuffie Bluetooth con «ripristina» (staccate: volume del telefono tornato) e con
  «salva come mio» (staccate: percentuale imparata nel profilo); riga VOL nel registro.
- Rischio: medio-basso. È la parte con meno legami.
- Stato: **fatto, da provare** sul Pixel (Piano N° 69, passi 1-2): `VolumeDisconnect.kt` con
  `VolumeDisconnectHost` nel servizio e `VolumeDisconnectTest`. `noteAppliedVolume` resta nel servizio
  come delega di una riga; `noteValidatedVolume` (fine sorveglianza) è senza filtro del nudge. Prima
  del passo 3 prova sul Pixel obbligatoria; «Fatta» non si segna finché Lorenzo non l'ha provata.

### Passo 3 – Rampa (N° 28) (sessione 1)
- Cosa: `VolumeRampRunner` con `volumeRamp`, token `VOLUME_RAMP_TOKEN` e le righe 2928–3090.
  `applyVolumeWithOverride` resta nel servizio e chiama il runner.
- Dipendenze: guardie della rampa (servizio attivo, chiamata, silenzio, «chiedi», uscita
  e connessione, indice target; la pausa a tempo non è una guardia), `VolumeOverridePolicy.onRampStep`, `noteAppliedVolume`
  (dal passo 2), `maybeNudgeThenArmGuard` a rampa finita (callback all'host fino al passo 5),
  `attemptPlayingSeen`/`musicStarted` di B (637a66f).
- Test prima: passi ogni 500 ms da target − 2; primo passo 500 ms dopo PLAYING; tocco = abort
  (anche di un solo indice, eco dopo il salto in su o in giù); guardie = sospensione e ripresa; stop riprovabile se un
  passo è rifiutato o l'opzione si spegne; cancellazione a nuovo controllo o tentativo;
  nel tentativo nessuna salita prima della musica partita.
- Pixel: rampa per dispositivo in auto e in cuffia; tocco dei tasti volume durante la salita.
- Rischio: medio (correzioni recenti di B: aspettare che 637a66f e c82767a siano in main_muse).
- Stato: **fatto, da provare** sul Pixel (Piano N° 69, passo 3): `VolumeRampRunner.kt` con `VolumeRampHost`
  nel servizio e `VolumeRampRunnerTest` (con `FakeVolumeRampHost`). `Clock` e `log`
  non servono: la rampa non scrive righe di registro e non legge l'orologio. `applyVolumeWithOverride`,
  `resumeRampIfPlaying` e `maybeResumeVolumeRamp` restano nel servizio (`attemptPlayingSeen` e `musicStarted`
  si usano solo lì). «Ferma» e `onDestroy` non hanno chiamate nuove: la rampa si spegne con `cancelAttempt` e
  `handler.removeCallbacksAndMessages(null)` (stesso `Handler` di `HandlerScheduler`). Prova sul Pixel: rampa per
  dispositivo in auto e in cuffia; tocco dei tasti volume durante la salita.

### Passo 4 – Guardia (N° 11) e applicazione rimandata (sessione 2)
- Cosa: `VolumeGuardRunner` con `volumeGuard`, `volumeGuardWatcher` (observer e broadcast, `VolumeGuardWatcher.kt`), `guarded*`,
  `guardStopped*`, `pendingVolumeApply`, token `VOLUME_SETTLE_TOKEN` (le riletture hanno il token nel watcher),
  righe 2253–2296 e 2679–2926 (senza il nudge).
- Dipendenze: `VolumeObserver` (passo 1), `refreshOutput` e `postCheck` dell'host (per
  `onPendingVolumeApply`), `effective()`, `startDecision`, `askEpisode`, snooze, `isQuietNow`,
  salvataggio del volume a mano nel profilo.
- Test prima: attesa di 1,5 s dalla connessione; finestra di 4 s con osservatore e rilettura
  ogni 0,5 s; STOP_USER blocca le imposizioni per connessione, dispositivo e target anche con
  «sempre»; REAPPLY del salto del sistema; salvataggio del volume a mano solo con l'opzione;
  volume fisso segnato come sorvegliato; guardie cadute = segnata fatta senza finestra tardiva.
- Pixel: connessione cuffie e auto con volume che il sistema riporta indietro; passo a mano nei
  4 s; «salva il volume cambiato a mano».
- Rischio: alto. ContentObserver e tempi reali; il caso dell'auto si vede solo sul telefono.
- Stato: **fatto, da provare** sul Pixel (Piano N° 69, passo 4): `VolumeGuardRunner.kt` con `VolumeGuardHost`,
  `VolumeObserver.kt` (implementato da `VolumeGuardWatcher`) e `VolumeGuardRunnerTest` (con `FakeVolumeGuardHost` e
  `FakeVolumeObserver`). `armOrMarkVolumeGuardAfterNudgeIntervention` resta nel servizio (usa `PendingVolumeNudge`, del
  passo 5; dal passo 5 sta in `VolumeNudgeRunner`), come `applyVolumeWithOverride` (dal passo 5 in `VolumeDirector`), `maybeScheduleConnectVolume`, `firstApplyFromIndex`, `connectVolumeAppliedId` e
  `connectPreStartAtMs`. Il nudge scrive `guardStopped*` e chiama `armOrMarkVolumeGuard`, `markVolumeGuarded` e
  `startVolumeGuard` sul runner, che non chiama mai il nudge. La cadenza reale di 500 ms e il ContentObserver restano nel
  watcher, senza test JVM. Prova sul Pixel: connessione cuffie e auto con volume che il sistema riporta indietro; passo a
  mano nei 4 s; «salva il volume cambiato a mano».

### Passo 5 – Nudge (N° 43) e direttore (sessione 2)
- Cosa: `VolumeNudgeRunner` con `pendingVolumeNudge`, `cancelledVolumeNudgeAwaitingReturn`,
  token `VOLUME_NUDGE_TOKEN`, righe 2298–2677; poi `VolumeDirector` che riunisce passi 2–5 e
  `applyVolumeWithOverride`, `applyVolumeCap`, `applyAttemptVolume` (2120–2251, 3092–3124).
  Il servizio tiene solo le chiamate al direttore.
- Test prima (i casi delle revisioni del 43, uno per uno):
  - passo (target − 1, o 1 con target 0) solo se il volume letto è esattamente il target; NUDGE_FAILED senza ripiego;
  - ripristino a +100 ms con un solo retry; ABORT_INTERVENED con finestra a base sul passo;
  - cancellazione immediata (lampo, instradamento, «Ferma») con CLEAR/KEEP dell'atteso e blocco
    dell'intervento fuori tolleranza; DEFER_UNTIL_RETURN e risoluzione al ritorno;
  - al massimo un nudge per connessione; mai il passo abbassato come osservato o imposto.
- Pixel: autoradio con l'opzione accesa (il volume mostrato è il target ma suona diverso);
  lampo del Bluetooth durante il gap; «Ferma» durante il gap.
- Rischio: alto. È la parte più intrecciata, con molti casi corretti in revisione.
- Stato: **fatto, da provare** sul Pixel (Piano N° 69, passo 5): `VolumeNudgeRunner.kt` (con `VolumeNudgeHost` e
  `PendingVolumeNudge`, ora pubblica nel package; `cancelledVolumeNudgeAwaitingReturn` ha il setter pubblico perché
  `openConnectGrace` lo azzera) e `VolumeDirector.kt` (con `VolumeDirectorHost`: `applyVolumeWithOverride`,
  `applyVolumeCap`, `applyAttemptVolume`), con `VolumeNudgeRunnerTest` e `VolumeDirectorTest` (`FakeVolumeNudgeHost`,
  `FakeVolumeDirectorHost`). Corpi spostati parola per parola; cambiano solo `prefs.enabled` → `host.serviceEnabled`,
  `HandlerCompat.postDelayed`/`removeCallbacksAndMessages` → `scheduler.postDelayed`/`cancel`,
  `SystemClock.elapsedRealtime()` → `clock.elapsedRealtime()` e `music.isAnyMusicPlaying()` → `host.isAnyMusicPlaying()`
  (non è in `VolumeHardware`). Deviazioni: (1) il direttore applica il volume ma il servizio chiama ancora direttamente i
  runner dei passi 2–5 per accensione, spegnimento, «Ferma» e cambio uscita (scelta D1 = a di Lorenzo, 18/12/2026), non
  «solo il direttore»; (2) lo stato condiviso (`volumeOverride`, `firstApplyFromIndex`, `connectVolumeAppliedId`,
  `connectPreStartAtMs`, `attemptVolume`) resta nel servizio e passa dagli host; (3) `maybeScheduleConnectVolume`,
  `resumeRampIfPlaying` e `maybeResumeVolumeRamp` restano nel servizio; (4) la caratterizzazione è sulla copia parola per
  parola prima di collegare il servizio, perché il servizio non gira in JVM (come nei passi 2–4). Il commento di
  `updateWakeLock` dice «+500 ms» ma `STEP_GAP_MS` vale 100: lasciato com'è. Prova sul Pixel: autoradio con l'opzione
  accesa, lampo Bluetooth nel gap, «Ferma» nel gap, più connessioni, rampa e guardia.

### Passo 6 – Altre sezioni estraibili (sessione 3)
In ordine di rischio crescente, ognuna con i suoi test di caratterizzazione:
1. **Ritorno alla Home** (3790–3943) → `HomeReturnRunner`: la policy è già pura; host con
   attività visibile, schermo, blocco, chiamata, silenzio, snooze, `effectiveFor`. Pixel:
   apertura dell'app con Home sì/no per dispositivo. Rischio basso.
   Stato: **fatto, da provare** sul Pixel (Piano N° 69, passo 6.1, E6): `HomeReturnRunner.kt` (con `HomeReturnHost`),
   `HomeReturnRunnerTest` e `FakeHomeReturnHost`. Corpi spostati parola per parola; cambiano solo
   `SystemClock.elapsedRealtime()` → `clock.elapsedRealtime()`, `handler.removeCallbacksAndMessages`/`HandlerCompat.postDelayed`
   → `scheduler.cancel`/`postDelayed`, `prefs.enabled`/`snoozeUntil`/`snoozeUntilReconnect` → `host.*`,
   `BuildConfig.HAS_MEDIA_LISTENER` → `host.hasMediaListener` e `music.<metodo fuori da VolumeHardware>()` → `host.<metodo>()`.
   Il servizio crea il runner in `onCreate` prima dei callback e chiama `homeReturnRunner.` agli stessi 12 punti di
   azzeramento, 4 di armamento e 1 di programmazione. Non testata (non raggiungibile): la guardia
   `homeReturnPending !== pending` del fuoco. Prova sul Pixel: apertura dell'app con Home sì/no per dispositivo.
2. **Avviso di ripartenza** (3560–3789) → `LaunchFallbackNotifier`: notifica, episodio,
   tocco via attività. Pixel: overlay negato, tocco entro 10 s. Rischio basso.
   Stato: **fatto, da provare** sul Pixel (Piano N° 69, passo 6.2, E7): `LaunchFallbackNotifier.kt` (con
   `LaunchFallbackHost`), `LaunchFallbackNotifierTest` e `FakeLaunchFallbackHost`. Corpi spostati parola per parola con le
   stesse sostituzioni di 6.1, più `Build.VERSION.SDK_INT` → `host.sdkInt`, `getSystemService(...)?.cancel(...)` →
   `host.cancelLaunchFallbackNotification()` e `canPresentLaunchFallback()` → `host.canPresentLaunchFallback()`.
   Deviazione: `presentLaunchFallback` è divisa. Stato, riga, scadenza e ordine restano nel notifier; costruzione e invio
   della notifica (le righe da `val text` al `notify`) passano parola per parola in `notifyLaunchFallback` del servizio,
   che torna `false` al posto del ramo `catch` (clear, riga NONOTIF e flush restano nel notifier, stesso ordine).
   `canPresentLaunchFallback`, `launchFallbackAction`, canale e costanti restano nel servizio. Non testata (non
   raggiungibile): la guardia `episodeId != launchFallbackEpisodeId` in `onLaunchFallbackTimeout`, perché ogni
   clear o nuova presentazione cancella il token. Prova sul Pixel: overlay negato con avviso, tocco entro 10 s
   (apertura, Play, nessun nuovo avviso), chiusura con swipe, scadenza dopo 60 s e notifiche spente (riga NONOTIF).
3. **Fasce di silenzio e allarmi** (3944–4035) → `QuietAndSnoozeAlarms`. Pixel: fascia che inizia
   a schermo spento; pausa 1 h. Rischio medio (allarmi).
   Stato: **fatto, da provare** sul Pixel (Piano N° 69, passo 6.3, E8): `QuietAndSnoozeAlarms.kt` (con
   `QuietAndSnoozeAlarmsHost`), `QuietAndSnoozeAlarmsTest` e `FakeQuietAndSnoozeAlarmsHost`. Corpi spostati parola per
   parola (`quietStateNow`, `isQuietNow`, `isQuietFor`, `scheduleQuietAlarm`, `cancelQuietAlarm`, `syncSnoozeAlarm`,
   `cancelSnoozeAlarm` e i tre stati `quietAlarmAtMs`, `lastQuiet`, `snoozeAlarmAtMs`); cambiano solo `SystemClock` →
   `clock`, `prefs.*` e `activeKey` → `host.*`, `System.currentTimeMillis()` → `host.currentTimeMillis()` e
   `ZoneId.systemDefault()` → `host.zone`. Deviazioni: (1) le chiamate ad AlarmManager e i PendingIntent restano nel servizio
   dietro l'host (`programQuietAlarm`, `programSnoozeAlarm`, `cancelQuietAlarmIntent`, `cancelSnoozeAlarmIntent`), con la
   cancellazione con `?.` e la programmazione non-null come prima; (2) funzione nuova `observeQuietOnCheck()` con le righe di
   `runCheck` sulla fascia (unico tocco a `runCheck`); (3) `currentTimeMillis` e `zone` nuovi nell'host. Nel servizio restano
   `quietStatus`, `quietPendingIntent`, `snoozePendingIntent` e `isQuietNow` come delega di una riga (19 punti). Prova sul Pixel:
   fascia che inizia a schermo spento (riga QUIET START, nessun controllo periodico, uscita a fine fascia), «Pausa 1 h»
   (allarme alla scadenza, ripresa) e «Ferma» durante una pausa.
4. **«Chiedi alla connessione»** (3125–3559) → `AskOnConnectFlow`. Pixel: domanda alla
   connessione, «Non ora», «Apri app», lampo; nessuna scadenza: senza risposta la domanda resta e non parte nulla (voce 25, rev. G3). Rischio medio.
   Stato: **fatto, da provare** sul Pixel (Piano N° 69, passo 6.4, E9): `AskOnConnectFlow.kt` (con `AskOnConnectHost`),
   `AskOnConnectFlowTest` e `FakeAskOnConnectHost`. Corpi spostati parola per parola (`armAsk`, `activatePendingAsk`,
   `addAskPending`, `removeAskPending`, `clearAskEpisode`, `sameAskDevice`, `askBlipPending`, `onAskOutputChanged`, il lampo,
   `askGateThenStart`, `presentAsk`, `onAskAnswer` e gli stati `askEpisode`, `askKey`, `askPendingKeys`, `askSeq`,
   `askDeclinedNoNotif`, `askBlipUntilMs`); cambiano solo `SystemClock.elapsedRealtime()` → `clock.elapsedRealtime()`,
   `handler.removeCallbacks`/`postDelayed(askBlipRunnable)` → `scheduler.cancel`/`postDelayed(ASK_BLIP_TOKEN)`,
   `prefs.enabled` → `host.serviceEnabled`, `music.<metodo>()` e le letture di `activeKey`, `outputKind`, `lastOutputEventAt`,
   `attemptInProgress`, `destroyed` → `host.*`, `getString(R.string.…)` del cancello → `host.waitOutputStatus()`,
   `host.startingWaitStatus(label)`, `host.startingWaitOtherStatus()`. Deviazioni: (1) `presentAsk` divisa come in 6.2: stato,
   registro e ordine restano nel flusso, costruzione e invio della notifica (da `val open` al `notify`) passano parola per
   parola in `notifyAsk` del servizio, che torna `false` al posto del `catch`; ora `askEpisode = presented(...)` precede la
   costruzione (che non legge l'episodio): l'unica differenza teorica è che un'eccezione nella costruzione lascerebbe
   PRESENTED; (2) la cancellazione della notifica in `onAskAnswer` (senza `?.`) e quella di `clearAskEpisode` (con `?.`) sono
   due metodi host distinti (`cancelAskNotificationOnAnswer`, `cancelAskNotification`), così non cambia nemmeno il caso
   impossibile di NotificationManager nullo; (3) `onConnectGraceOpened(now, graceMs)` nuova, con le righe del lampo di
   `openConnectGrace`; (4) il Runnable del lampo diventa token `ASK_BLIP_TOKEN` (`HandlerScheduler` usa lo stesso `Handler`:
   `removeCallbacksAndMessages(null)` di «Ferma» e `onDestroy` lo svuota come prima); (5) `askPendingKeys` è un
   `LinkedHashSet` pubblico in lettura (l'host del servizio lo espone come `Set`), `askEpisode` e `askDeclinedNoNotif` hanno il
   setter privato; (6) `ASK_DEFER_MS` e `ASK_BLIP_ROUTING_MS` passano nel companion del flusso. Nel servizio restano
   `matchesKey`, `askWaitingStatus`, `askDeclinedStatus`, `canPresentAsk`, `askOpenAction`, `askAction`, le costanti delle
   notifiche e la cancellazione in `onCreate`. Non testato (non raggiungibile): solo il primo controllo `now < askBlipUntilMs`
   di `onAskBlipExpired`, perché ogni allungamento riprogramma la scadenza; il secondo, dopo `refreshOutput` (un nuovo evento
   di uscita nella rilettura allunga il lampo), è testato, come la rientranza con `activatePendingAsk`. Resta come deviazione
   dichiarata `askPendingKeys` come `LinkedHashSet` pubblico in lettura (deviazione 5 sopra). Prova sul Pixel: domanda alla connessione,
   «Avvia», «Non ora» e swipe, «Apri app», lampo del Bluetooth entro 5 s (episodio conservato, nessun secondo
   SHOWN) e notifiche dell'app spente (stato NONOTIF).
5. **Notifica e stato** (5622–5893) → `ServiceNotifier`. Rischio basso, ma tocca tutto.
   Stato: **fatto, da provare** sul Pixel (Piano N° 69, passo 6.5, E10, variante a di Lorenzo, 18/12/2026): `ServiceNotifier.kt`
   (con `ServiceNotifierHost`), `ServiceNotifierTest` e `FakeServiceNotifierHost`. Si sposta solo `statusSeq` e i due
   `setStatus` (testo e `StatusText`), corpi parola per parola; cambiano solo `prefs.enabled` → `host.serviceEnabled`,
   `prefs.lastStatus = …` → `host.lastStatus = …`, `::music.isInitialized && music.isVolumeFixed()` → `host.isVolumeFixed()`,
   `getString(R.string.status_volume_fixed)` → `host.volumeFixedText()` e `getSystemService(...).notify(NOTIF_ID,
   buildNotification(persistedLine))` → `host.notifyStatus(persistedLine)`. Deviazioni: (1) la parte Android della notifica
   (`buildNotification`, `serviceAction`, `createChannel`, `startInForeground`, `NOTIF_ID`, canali e `REQ_*`) resta nel servizio,
   perché una classe pura non può avere import Android (scelta di Lorenzo: variante a); (2) il controllo `::music.isInitialized`
   passa nell'host; (3) nel servizio restano due deleghe di una riga per `setStatus`; `statusSeq` si legge da
   `serviceNotifier.statusSeq` (6 punti), `playingStatusSeq` resta nel servizio. Il servizio crea l'oggetto in `onCreate`
   subito dopo `music`, prima di qualunque `setStatus`. Prova sul Pixel: notifica e stato come prima (testi, azioni, canale,
   icona, nota «volume fisso») e stato live con titolo Spotify nella versione standard.
   Test del QA su E8-E10: `QuietAndSnoozeAlarmsQaTest`, `AskOnConnectFlowQaTest`, `ServiceNotifierQaTest` (JVM) e
   `scripts/test_cablaggio_g15.py` (8 test Python di cablaggio sul servizio, aggiunti dal QA su richiesta delle mutazioni
   sopravvissute): deviazione dalla regola «niente nuovi test Python che cercano stringhe», perché il servizio non gira sulla JVM
   e quei collegamenti non hanno altra copertura.
Da non toccare in queste sessioni: `runCheck`/`startPlayback`/tentativo (4069–5465), il cuore
del servizio; si valuta solo dopo i passi 1–6, con l'obiettivo dell'Excel di scendere sotto le
2500 righe.

## Cosa non fare
- Niente «copia e poi aggiusta» in un solo commit: prima i test sul codice com'è, poi lo
  spostamento, poi la prova sul Pixel.
- Niente modifiche di comportamento «già che ci siamo» (vanno in voci del Piano a parte).
- Non partire con il passo 4 o 5 se i passi precedenti non sono stati provati sul telefono.

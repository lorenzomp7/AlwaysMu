# Volume

Dettagli spostati così come sono da `AGENTS.md` (sezione «Struttura», 13/12/2026): conversione, volume scelto e imposto, salita graduale, sorveglianza, disconnessione e ri-sincronizzazione.
Percorsi relativi a `app/src/main/java/com/alwaysmu/app/` salvo indicazione diversa.

- `VolumeMath.kt`: conversione percentuale ↔ indice volume, `indexInRange` (Piano N° 53: indice del
  flusso chiamata tra minimo e massimo, vedi docs/avvio-e-comandi.md), `cappedPercent` (min scelto/tetto,
  Piano N° 29), `capIndexIfOver` (Piano N° 29: a ogni controllo, indice a cui riportare il volume se
  supera il tetto, altrimenti null, mai alza, confronto per indice; usata da `applyVolumeCap`) e
  `nudgeSteps` (Piano N° 43: con volume già uguale al target, target−1 e poi target; con target 0,
  1 e poi 0; lista vuota se non uguale o dati non validi), pura e testata.
- `VolumeOverridePolicy.kt`: scelta «solo all'avvio / sempre» (`enforce_volume`, chiave
  invariata; del profilo, anche senza il suo volume: Piano N° 11): «sempre» impone il volume a ogni controllo,
  «solo all'avvio» lo imposta alla connessione e all'avvio della musica e un cambio a mano resta fino al
  cambio di uscita, connessione o volume scelto; `onCapped` sincronizza l'indice
  atteso col tetto (Piano N° 29) solo dopo un abbassamento riuscito, `onRampStep` a ogni passo
  riuscito della salita graduale (Piano N° 28) e `onRampRetryableStop` (atteso azzerato, nessun
  `userOverride`) quando un passo fallisce o l'opt-in si spegne a rampa in corso, così il
  prossimo controllo riprova come dopo un'applicazione immediata fallita; `onRampSuspended`
  (guardia caduta a salita in corso: atteso sull'ultimo passo, salita in attesa e sospesa, nessun
  `userOverride`) e `rampFrom` del piano (da dove la salita in attesa si tiene o riprende, anche
  con «sempre», o dopo un salto esatto a `systemIndex`, il volume che il sistema rimette); pura e testata.
- `VolumeRampPolicy.kt`: salita graduale del volume (Piano N° 28). Aggiornamento del 13/12/2026:
  scelta per dispositivo, altrimenti generale (`EffectiveSettings.gradualVolume`, campo `ramp` di
  AMDEV8, riga a 3 stati in «Dispositivi»; la casella resta come «generale»), riletta a ogni
  passo; `START_BELOW_STEPS` = 2 e `STEP_DELAY_MS` = 500: `plan(from, to, max)` = da
  max(from + 1, to − 2) a to, primo passo subito e poi uno ogni mezzo secondo (es.
  plan(0,10,15) = 8,9,10); discesa e passo singolo immediati; la rampa del tentativo parte dopo
  PLAYING. Correzione dopo le revisioni (voce 28): `rampStart` decide da dove parte la salita:
  sempre da target − 2 (`START_BELOW_STEPS`), da qualunque volume, anche già al target o a un solo
  passo; a musica ferma (`musicStarted` falso, `VolumeSequencePolicy.musicStarted`) il volume si
  tiene a target − 2 (`hold`) anche in pausa a tempo, a musica partita sale con il primo passo
  500 ms dopo PLAYING (`firstStepDelayMs`), poi uno ogni 500 ms; con la musica già in riproduzione
  alla connessione subito target − 2 e poi i passi. Ogni scarto dall'atteso è un tocco e ferma la salita
  (`shouldAbort` esatto, niente tolleranza ±1; il punto di partenza prima di PLAYING nel tentativo
  conserva la tolleranza del Bluetooth), tranne l'eco della lettura vecchia alla prima lettura
  dopo un salto in su o in giù (`echoAfterStep`) e un salto esatto a `systemIndex`
  (`shouldAbortStep`); `reachedTarget` chiude la salita. Le guardie (chiamata, silenzio, domanda,
  altra uscita, annullamento del tentativo) non sono un tocco: la salita si sospende
  (`suspendVolumeRamp` in `VolumeRampRunner.kt`), il volume resta all'ultimo passo e riprende, senza limite di tempo, al
  controllo che vede suonare la musica (`maybeResumeVolumeRamp` nel servizio, anche in pausa a tempo: la pausa a
  tempo non è una guardia); un tocco durante la guardia vale come cambio a mano.
  La ripresa avviene a ogni controllo che vede suonare, anche durante la finestra di tolleranza
  della connessione (`resumeRampIfPlaying`, prima del suo ritorno), così l'app che riprende da
  sola sale 500 ms dopo PLAYING. Se il sistema rimette esattamente il target dopo il punto di
  partenza vale il salto esatto a `systemIndex` (si riparte da target − 2), prima di «già al
  target», anche con «sempre»; con «sempre» e volume al target senza il sistema di mezzo nessuna
  risalita (`rampFrom` = target). Con una salita già in corso sullo stesso ambito un controllo
  «sempre» non la rifà (`rampGoverns`). Il wake lock copre
  i passi programmati (circa 1 s). Descrizione di partenza: opt-in «Alza il volume
  gradualmente» nelle opzioni avanzate del servizio (chiave `gradual_volume_enabled`, spento di
  default, corrotto = spento): `plan(from,to,max)` solo salita a passi di un indice (prima
  circa al secondo, ora ogni 500 ms), monotona, mai sopra il target (già min(scelto, tetto N° 29)) né sopra il massimo del
  flusso; con l'opt-in l'avvio parte sempre da target − 2 (`rampStart`), la discesa fuori dall'avvio e il salto di un indice sono immediati. Nel servizio solo da `applyVolumeWithOverride`
  (tentativo, connessione e «mantieni»; il tetto resta immediato, e tace mentre i passi girano),
  con guardie già valide all'avvio (altrimenti immediato come prima, es. «mantieni» in
  domanda/chiamata); passi Handler con token dedicato cancellati a nuovo controllo/tentativo che
  riapplica il volume; a ogni passo guardie fresche (opt-in ancora acceso, mai in chiamata, fuori
  silenzio, nessuna domanda, stessa uscita e connessione, indice target invariato — conta
  solo `volumeIndexFor(percentuale effettiva) == targetIndex`, un cambio di percentuale sullo
  stesso indice non ferma la rampa) e indice atteso sincronizzato; il tocco lascia il volume e
  vale come cambio a mano senza ripresa finché non cambiano connessione, uscita o indice target
  («mantieni» reimpone al controllo successivo); passo rifiutato da Android
  (`applyVolumeIndex` false) o opt-in spento a rampa in corso fermano la salita senza cambio a
  mano permanente (`onRampRetryableStop`: atteso azzerato, prossimo controllo riprova a passi o
  subito se l'opt-in è spento); pura e testata, guardie in `scripts/test_volume_ramp.py`.
- `VolumeGuardPolicy.kt`: sorveglianza del volume dopo la connessione (Piano N° 11), pura e
  testata, guardie in `scripts/test_volume_guard.py`. Prima applicazione del volume di una
  connessione su uscita esterna (tentativo o «sempre», anche se già al target): rimandata a
  1,5 s dalla connessione perché l'instradamento si stabilizzi (solo il volume, i comandi
  di play non aspettano; allo scadere ricontrollo completo con impostazioni fresche, nessun
  bypass di chiamata/silenzio/domanda), poi finestra di 4 s con `VolumeGuardWatcher`
  (acceso solo nella finestra, tolto a fine finestra, cambio dispositivo, nuova connessione,
  «Ferma» e `onDestroy`): ContentObserver su `Settings.System.CONTENT_URI` con discendenti
  filtrato su `volume_music*` (Android salva il volume per dispositivo, `volume_music_bt_a2dp`…:
  la sola chiave esatta non scatterebbe), broadcast `android.media.VOLUME_CHANGED_ACTION`
  (evento esatto prima/dopo, `RECEIVER_NOT_EXPORTED`) e riletture ogni 0,5 s come riserva.
  Android non dice chi cambia il volume: distinzione per forma del cambio, dichiarata in
  UI — entro ±1 dal target tollerato e mai reimposto; evento esatto di un indice = utente
  (anche tasti rapidi o tenuti premuti: si smette di imporre per la connessione e target,
  anche con «sempre», e si osserva fino a fine finestra), evento esatto di più indici =
  sistema che ripristina il suo volume (reimpostato, già col tetto N° 29); una lettura
  raggruppata non spiegata da un evento esatto aspetta 500 ms e vale sistema solo se arriva
  al volume letto prima della prima applicazione (`systemIndex`), altrimenti utente. Niente
  limite di ripristini (nessun STOP_LIMIT, né con «sempre» né con «solo all'avvio»): le
  reimpostazioni distano almeno 500 ms e a limitarle basta la finestra di 4 s. Limite noto:
  una manopola o un cursore trascinato veloce danno salti esatti e possono essere reimpostati
  (al massimo ogni 0,5 s nella finestra). Ogni salto del sistema azzera il passo visto, così
  il volume del sistema non si salva come cambio a mano.
  `VolumeSequencePolicy.kt` (pura e testata): volume del profilo alla connessione (anche con
  «solo all'avvio» e con la musica che riparte da sola), una volta per connessione, dopo 1,5 s
  dalla connessione (`connectApplyDelayMs`, valida fino a max(attesa, 1,5 s) + 2 s), anche con
  una pausa a tempo; non in chiamata, con il dispositivo disattivato, nella fascia di silenzio
  né con «chiedi alla connessione» in attesa. Con «Alza gradualmente» e musica ferma solo
  target−2 (`musicStarted`, ancora `rampAnchorAgeMs`, età 0 se la salita è sospesa), la salita
  parte con la musica (`rampResumeAllowed`: la pausa a tempo non conta); `capAllowed`: il tetto
  tace nella finestra, nel gap del nudge e mentre i passi girano (`rampActive`).
  Guardie fresche a apertura, osservazioni e
  applicazione rimandata: mai in chiamata, fuori silenzio, nessuna domanda/ask, stessa
  connessione/dispositivo con instradamento riletto ora (non la chiave in cache),
  decisione ALLOW, target invariato (cambio target nelle
  impostazioni chiude senza salvataggio); tetto N° 29 fermo nella finestra e ripreso a
  fine finestra, rampa N° 28 apre la finestra a rampa finita (abort = nessuna finestra); a musica ferma la
  finestra si apre sul punto di partenza target−2 (`rampTargetIndex`, `windowGoverns`: cede quando
  parte la musica; un salto del sistema rimette target−2, `afterGuardReapply`; mai salvata nel
  profilo, non consuma la finestra della connessione),
  override esistente intatto fuori finestra, blocco delle imposizioni anche per
  dispositivo rinominato (stessi ultimi 2 byte, `matchesKey`). «Salva come volume proprio» (prima «Salva il volume cambiato a mano») opt-in per
  dispositivo: a fine finestra il valore finale di un cambio a passi diventa il volume
  proprio del profilo (resto intatto, blocco spostato sul nuovo target col tetto);
  spento, il volume dell'utente resta solo per la connessione. Dopo un intervento nel
  gap del nudge N° 43 la finestra parte specifica da `lastObservedIndex = stepIndex`
  con cambio utente marcato fuori tolleranza (`startAfterNudgeIntervention`), così
  target−2/target+2 a mano non si riclassificano salto del sistema. Volume fisso
  (`AudioManager.isVolumeFixed`): nessuna imposizione, sorveglianza o tetto, mostrato
  nello stato del servizio e nel dialogo del dispositivo collegato. Una finestra per
  connessione e dispositivo; wake lock tenuto per attesa e finestra (pochi secondi).
- `VolumeDisconnectPolicy.kt`: volume alla disconnessione (Piano N° 30), pura e testata,
  guardie in `scripts/test_volume_disconnect.py`. Tri-stato per profilo LEAVE (default) /
  RESTORE / LEARN, solo uscite esterne. Nel servizio, solo in memoria: ultimo volume
  osservato su uscita attiva stabile ai controlli/refresh (mai nella finestra di
  sorveglianza N° 11, mai in chiamata o con volume fisso), congelato come snapshot di
  ripiego a una connessione vera in `openConnectGrace` (mai alla prima applicazione;
  assente o stessa uscita = nessun ripristino per quella connessione, senza limite
  d'età, LEARN resta possibile; Android tiene un indice per uscita; per non avere un
  precedente stantio, all'arrivo di una nuova uscita (`onOutputsAdded`, prima di
  `refreshOutput`) si osserva subito il volume del ripiego, solo se l'instradamento è
  ancora sul ripiego e con le esclusioni dell'osservazione stabile:
  `VolumeDisconnectPolicy.observeOnArrival`), indice imposto registrato solo da
  `noteAppliedVolume` dopo un'applicazione riuscita (immediata, riapplicazione della
  sorveglianza, ogni passo della rampa N° 28, tetto N° 29; già al target validato solo a
  scadenza della sorveglianza senza cambio dell'utente, guardie cadute = nessuna
  approvazione, fallimento = invariato) e ultimo osservato del dispositivo da controlli e
  osservazioni della sorveglianza (letto allo scollegamento reale, noisy, anche nella
  tolleranza, se AlwaysMu ha già impostato il volume: `observesInGrace`; altrimenti è il
  volume proprio del dispositivo e il suo profilo non si sovrascrive). Trigger in
  `refreshOutput`: attivo esterno con modo diverso da LEAVE che cambia solo per un evento
  reale di scollegamento di quel dispositivo (rimozione, noisy, uscita dalla modalità
  auto, evento recente con provenienza per dispositivo; cambio di instradamento manuale
  con Bluetooth ancora collegato = niente, ingresso in modalità auto = niente). Pending
  singolo con token dedicato, fuoco a +3 s, wake lock solo finché è vivo; ricollegamento
  dello stesso dispositivo prima del fuoco, «Ferma» e `onDestroy` lo annullano, un nuovo
  scollegamento lo sostituisce. Al fuoco modo riletto (deve essere lo stesso), servizio
  attivo e volume non fisso: RESTORE vale solo se in quella connessione AlwaysMu ha
  imposto un volume e il ripiego è ancora l'uscita attuale; se il ripiego ha ereditato il
  volume finale del dispositivo (corrente = ultimo osservato) lo riporta a
  min(precedente, tetto del ripiego N° 29), anche alzando, altrimenti non scrive e
  registra KEPT (caso del test Excel: Android ha già rimesso l'altoparlante al suo
  volume; anche un tocco nei 3 s). Silenzio, pausa temporanea e «chiedi» non bloccano,
  chiamata/squillo skip definitivo, ripiego DEVICE_OFF non blocca. LEARN salva
  `VolumeMath.percentFor(ultimo osservato)` come volume proprio, anche senza volume
  imposto da AlwaysMu, se diverso dall'imposto (SKIP_SAME: mai il tetto o il passo in sé),
  solo su profilo esistente con resto intatto, distinto dal salvataggio dei 4 s N° 11 e
  valido anche con quello spento, idempotente. Su un'uscita esterna il volume si osserva
  anche nella tolleranza allo scollegamento reale (`observesInGrace`). Registro `VOL` al massimo una riga per scollegamento con
  modo diverso da LEAVE (RESTORE|KEPT|LEARN|SKIP_SAME|SKIP_CALL|SKIP_OUTPUT|
  SKIP_STALE|FAILED; SKIP_USER e SKIP_RAISE solo righe vecchie; value indice ripristinato o percentuale imparata, mai nome o
  indirizzo del dispositivo).
- `VolumeDisconnect.kt` (Piano N° 69, passi 1-2, «fatti, da provare» sul Pixel): la logica del
  Piano N° 30 (stato in memoria, osservazione, snapshot, pending e fuoco a +3 s) spostata da
  `MusicWatchdogService` senza cambiare i corpi, senza import Android. Usa `VolumeHardware`
  (implementata da `MusicController`), `Clock`, `Scheduler` (`HandlerScheduler` sullo stesso
  `Handler` del servizio) e `VolumeDisconnectHost`, che il servizio implementa con le sole letture
  del suo stato (`volumeWorkBlocksObservation`, `isNudgeStep`, `isUnrestoredNudgeStep`, profili, log,
  wake lock). `DeviceKeyMatch.same` è il confronto dei dispositivi (anche rinominati). Il servizio
  resta proprietario del ciclo di vita («Ferma» e `onDestroy` annullano il pending prima di
  `destroyed = true`). `noteValidatedVolume` è la copia di `noteAppliedVolume` senza il filtro del
  passo del nudge, voluta (a fine sorveglianza naturale): non unirle. Test: `VolumeDisconnectTest`
  (caratterizzazione sul codice spostato, con `FakeClock`, `ScriptedScheduler`, `FakeVolumeHardware`
  e `FakeVolumeDisconnectHost`) e le guardie di `scripts/test_volume_disconnect.py` e
  `scripts/test_volume_nudge.py`, ora sui file nuovi.
- `VolumeRampRunner.kt` (Piano N° 69, passo 3, «fatto, da provare» sul Pixel): la salita graduale del
  Piano N° 28 (`volumeRamp`, `VOLUME_RAMP_TOKEN`, guardie, passi, tocco, sospensione, stop riprovabile,
  cancellazione) spostata da `MusicWatchdogService` senza cambiare i corpi, senza import Android. Usa
  `VolumeHardware`, `Scheduler` (`HandlerScheduler` sullo stesso `Handler` del servizio) e `VolumeRampHost`,
  che il servizio implementa con le sole letture del suo stato (`volumeOverride` letto e scritto sempre
  dall'host, `effectiveFor`, `isQuietNow`, `askEpisode`, `firstApplyFromIndex`) e le chiamate a rampa finita
  (`noteAppliedVolume`, `maybeNudgeThenArmGuard`, `markVolumeGuarded`, `updateWakeLock`). Non servono `Clock` né
  registro. `applyVolumeWithOverride` (dal passo 5 in `VolumeDirector`), `resumeRampIfPlaying` e `maybeResumeVolumeRamp` restano nel servizio, che
  spegne la rampa con `cancelAttempt` e `handler.removeCallbacksAndMessages(null)`. Test: `VolumeRampRunnerTest`
  (con `FakeVolumeRampHost`), `Qa28RampaTest`, `VolumeRampPolicyTest` e le guardie di `scripts/test_volume_ramp.py`,
  `scripts/test_volume_nudge.py` e `scripts/test_volume_disconnect.py`.
- `VolumeGuardRunner.kt` (Piano N° 69, passo 4, «fatto, da provare» sul Pixel): la sorveglianza del Piano N° 11
  (`volumeGuard`, `guarded*`, `guardStopped*`, `pendingVolumeApply`, `VOLUME_SETTLE_TOKEN`, guardie, attesa di 1,5 s, finestra
  di 4 s, reimpostazione, blocco dopo un cambio a mano, salvataggio nel profilo) spostata da `MusicWatchdogService`
  senza cambiare i corpi, senza import Android. Usa `VolumeHardware`, `Clock`, `Scheduler`, `VolumeObserver`
  (`VolumeGuardWatcher`: observer, broadcast e rilettura ogni mezzo secondo, restano lì) e `VolumeGuardHost`, che il
  servizio implementa con le letture del suo stato, `applyVolumeWithOverride`, `refreshOutput`, `postCheck` e le chiamate a
  `VolumeDisconnect`. Il nudge (Piano N° 43) parla col runner ed è in `VolumeNudgeRunner` (passo 5). Test: `VolumeGuardRunnerTest`
  (con `FakeVolumeGuardHost`, `FakeVolumeObserver`), `VolumeGuardPolicyTest` e le guardie di `scripts/test_volume_guard.py`,
  `scripts/test_volume_nudge.py` e `scripts/test_volume_disconnect.py`.
- `VolumeNudgeRunner.kt` e `VolumeDirector.kt` (Piano N° 69, passo 5, «fatto, da provare» sul Pixel): il ritocco del
  Piano N° 43 (`pendingVolumeNudge`, `cancelledVolumeNudgeAwaitingReturn`, `VOLUME_NUDGE_TOKEN`, passo, ripristino a
  +100 ms, cancellazione e risoluzione al ritorno) e l'unico punto che applica il volume scelto (`applyVolumeWithOverride`,
  `applyVolumeCap`, `applyAttemptVolume`) spostati da `MusicWatchdogService` senza cambiare i corpi, senza import Android.
  Il runner usa `VolumeHardware`, `Scheduler`, `VolumeGuardRunner` e `VolumeNudgeHost`; il direttore usa `VolumeHardware`,
  `Clock`, i runner di salita, sorveglianza e ritocco e `VolumeDirectorHost`. Il servizio implementa gli host con le sole
  letture e scritture del suo stato (`volumeOverride`, `firstApplyFromIndex`, `connectPreStartAtMs`, `attemptVolume`…) e
  tiene `maybeScheduleConnectVolume`, `resumeRampIfPlaying` e `maybeResumeVolumeRamp`; per accensione, spegnimento,
  «Ferma» e cambio uscita chiama ancora direttamente i runner (scelta D1 = a). `PendingVolumeNudge` è pubblica nel package
  e `cancelledVolumeNudgeAwaitingReturn` ha il setter pubblico (lo azzera `openConnectGrace`). Test: `VolumeNudgeRunnerTest`
  e `VolumeDirectorTest` (con `FakeVolumeNudgeHost`, `FakeVolumeDirectorHost`) e le guardie di `scripts/test_volume_nudge.py`,
  `scripts/test_volume_disconnect.py`, `scripts/test_volume_guard.py` e `scripts/test_volume_ramp.py`, ora sui file nuovi.
- `VolumeNudgePolicy.kt`: ri-sincronizzazione del volume (Piano N° 43), pura e
  testata, guardie in `scripts/test_volume_nudge.py`. Opt-in stretto per dispositivo
  (`volumeNudge` nel profilo, spento di default, per i tipi di `VolumeNudgePolicy.appliesTo`:
  Bluetooth, auto e cablato, mai l'altoparlante; nessuna rilevazione automatica): alla
  prima applicazione del volume della connessione (flusso first-guard del Piano N° 11), solo
  se il volume è già uguale al target — già al target, caso principale, o rampa N° 28 arrivata
  da sola al target; non dopo un valore diverso già inviato, `allowNudge = false` —, unico
  punto `maybeNudgeThenArmGuard`: sposta di un passo e ripristina subito, `VolumeMath.nudgeSteps`:
  target−1, attesa 100 ms (`STEP_GAP_MS`), target; con target 0, 1 e poi 0 (43 vince su 29:
  per 100 ms il volume sta sopra un eventuale tetto 0 %); il passo si chiama `stepIndex`.
  Skip senza riga per altoparlante o tipo ignoto, opt-in spento, volume fisso, volume non
  uguale al target o massimo sotto 1. Mai da riapplicazioni della
  sorveglianza, dal tetto (nel gap è no-op sullo stesso ambito), da applicazioni
  successive (nel gap `applyVolumeWithOverride` esce subito sullo stesso ambito), con
  override rispettato, dopo abort/fallimento della rampa o con applicazione rifiutata.
  Prima di ogni passo guardie fresche (`volumeGuardGuardsPass`), opt-in riletto dal
  profilo e target invariato (`volumeIndexFor` della percentuale effettiva); passo giù
  solo con volume letto esattamente al target, altrimenti abort e sorveglianza normale;
  passo giù rifiutato = riga `VOL NUDGE_FAILED`, sorveglianza normale, nessun secondo
  tentativo nella connessione. Pending singolo `PendingVolumeNudge(key, connectionId,
  target)` con token dedicato e wake lock solo finché è vivo; cancellato a «Ferma»,
  `onDestroy`, cambio uscita/connessione in `refreshOutput`, nuova finestra di
  connessione e nuovo tentativo/controllo che riapplica con ambito diverso, mai ripiego
  su chiave/connessione fresche e al massimo un nudge per connessione (la cancellazione
  consuma la prima sorveglianza e la decisione sull'atteso si prende solo sul volume
  del dispositivo del pending, `VolumeNudgePolicy.cancelDecision`/
  `VolumeOverridePolicy.afterCancelledNudgeReturn`: attivo e ancora al passo atteso
  azzerato senza `userOverride` permanente, così il target è riapplicabile sullo
  stesso ambito — lampo senza nuova connessione, routing che torna sullo stesso
  dispositivo, «Ferma» poi «Avvia» — senza secondo nudge e senza toccare
  stato/snapshot del Piano N° 30; lì diverso dal passo intervento e atteso resta
  il passo, il piano lo legge come cambio a mano; uscita attiva diversa dal pending
  la lettura corrente è quella del ripiego e non decide nulla, decisione rimandata
  al ritorno del dispositivo nella stessa connessione
  `cancelledVolumeNudgeAwaitingReturn` risolta in `refreshOutput` prima
  dell'osservazione stabile e prima di applicazione/tetto, marcatura rimessa,
  ambito del pending ripristinato anche se un controllo sul ripiego ha sovrascritto
  lo stato, nuova connessione vera la scarta, osservazione stabile/ultimo
  osservato/imposto mai al passo anche col rimando; in entrambi i casi —
  cancellazione immediata sul pending (lampo, routing, «Ferma») e risoluzione
  rimandata al ritorno — intervento fuori tolleranza ±1 (target−2/target+2)
  imposta subito dopo `afterCancelledNudgeReturn`, ad ambito già ripristinato,
  il blocco `guardStopped`/`userOverride` stesso ambito
  (`markVolumeNudgeInterventionBlock`, gated sulla tolleranza), così «sempre»,
  che nel piano ignora l'atteso, non reimpone il target sopra
  l'intervento; entro tolleranza nessun blocco e ancora al passo il target
  resta riapplicabile senza secondo nudge). Nel gap indice atteso
  dell'override sincronizzato al
  passo (riuso `onRampStep`), indice imposto del Piano N° 30 non registrato
  (null/stantio, fail-closed), ultimo osservato e snapshot mai al passo
  (osservazione stabile ferma come con la sorveglianza attiva, LEARN mai abbassato).
  Ripristino solo se il volume è ancora al passo: diverso = intervento, non si forza e
  si arma la finestra specifica `VolumeGuardPolicy.startAfterNudgeIntervention` con
  `lastObservedIndex = stepIndex` (base al passo, non al target) e, fuori
  tolleranza ±1, `userStopped` già marcato più blocco imposizioni stessa
  connessione/dispositivo/target come dopo STOP_USER (anche con «sempre»): un passo
  a mano a target−2 o i passi fino a target+2 nel gap non si riclassificano come
  salto del sistema (REAPPLY) e la scelta resta; entro tolleranza classifica la
  finestra dalla base `stepIndex`; `stepChangeSeen` non preimpostato (target−2 è un
  passo dalla base e si può salvare a mano, target+2 resta rispettato ma non si
  salva nel profilo); guardie/opt-in/target
  caduti = abort senza forzare e senza finestra sul passo, ma sul
  dispositivo del pending atteso deciso come alla cancellazione (azzerato se ancora
  al passo, resta se intervento) e fuori tolleranza blocco
  `guardStopped`/`userOverride` stesso ambito comunque impostato
  (`markVolumeNudgeInterventionBlock`, unico helper anche della finestra specifica),
  così «sempre» non reimpone sopra l'intervento quando le guardie tornano; uscita
  attiva diversa = lettura del ripiego, decisione rimandata al ritorno come alla
  cancellazione; ripristino rifiutato = un retry immediato, poi lascia il passo
  con `onRampRetryableStop` (atteso azzerato, nessun `userOverride` permanente), riga
  `VOL NUDGE_FAILED` e nessuna finestra. Ripristino riuscito: atteso e indice imposto
  al target solo allora (nei percorsi senza nudge come prima), riga `VOL NUDGE` col
  target, poi finestra di sorveglianza con passo visto pulito; al massimo una riga
  `VOL` del nudge per connessione, mai nome o indirizzo del dispositivo.

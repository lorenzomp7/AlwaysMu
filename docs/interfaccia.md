# Interfaccia

Dettagli spostati così come sono da `AGENTS.md` (sezione «Struttura», 13/12/2026): schermata principale, riquadro, scorciatoie, permessi, accessibilità, prima configurazione, sezioni, avvisi, scelta app, compatibilità e Baseline Profile.
Percorsi relativi a `app/src/main/java/com/alwaysmu/app/` salvo indicazione diversa.

- Casella per app «Ha contenuti scaricati» (Piano N° 26, ondata 2 del 13/12/2026): in «App
  musicale» subito dopo «Tasto di riserva», chiave per app (`appOptionKey`, disattivata con la
  predefinita non risolta), `prefs.setHasOfflineContent(key, …)` e riavvio del controllo se attivo;
  tolta la casella globale `networkAwareRetry` dalle opzioni avanzate e dalla regola delle sezioni
  attive. Logica nel servizio in docs/avvio-e-comandi.md.
- `IntervalSection.kt` (Piano N° 58, ondata 2 del 13/12/2026): la sezione «Intervallo» spostata
  da `MainActivity` (chip, «Personalizza», contatore). Dal 13/12/2026 (d493de5, alla lettera
  dell'Excel) salvataggio immediato e ricontrollo subito a servizio attivo, solo se il valore è
  cambiato: nessun riavvio ritardato.
- `StatusPanel.kt` (Piani N° 55 e 67, ondata 2 del 13/12/2026): icona di stato sempre presente
  accanto al testo (fermo, attivo, spunta), riga «Ultimo controllo … fa · prossimo tra …» e spunta
  animata al passaggio a «in riproduzione», spostate da `MainActivity`; testo di stato (regione
  live) e Avvia/Ferma restano in `MainActivity`, che chiama `refreshIcon()` a ogni aggiornamento.
- `StatusIconPolicy.kt` (Piani N° 55 e 67, 13/12/2026, 42ff092 e 987d4ba), pura e testata: icona
  `icon(enabled, playing, animationsOn)` = STOPPED a controllo spento, PLAYING (spunta) con la
  musica in riproduzione e le animazioni di sistema accese, altrimenti ACTIVE (con le animazioni
  spente nessuna spunta, nemmeno ferma: «Tutto spento se Android ha le animazioni disattivate»);
  `animationsOn(scala)` = scala delle animazioni > 0, usata da `StatusPanel.animationsOn()`;
  `animateCheck(prev, playing, anim)` anima solo il passaggio da «non in riproduzione» (il primo
  stato visto dopo l'apertura non anima). «In riproduzione» = stato persistito, senza orario e
  senza la nota dopo « · », che coincide con uno dei testi `status_playing`, `status_playing_app`
  («%1$s in riproduzione»), `status_playing_snoozed_*`, `status_started`, `status_started_learned`
  (`isPlayingStatus`, `matchesFormat`: ogni segnaposto `%N$s` vale un testo non vuoto e i pezzi fissi si cercano in ordine, anche con due segnaposto come in `status_started_learned`). Icona descritta (`status_icon_*_cd`: «Fermo», «Attivo»,
  «Musica in riproduzione», Piano N° 62) dentro la riga `statusRow`, che TalkBack legge come un
  elemento solo (`ViewCompat.setScreenReaderFocusable`; la descrizione della riga è il testo di
  stato, aggiornata in `refreshStatus` prima del testo): lo stato si sente una volta e la regione
  live resta su `statusText`.
- `AppStatsText.kt` (Piani N° 9 e 22, 9b64026), pura e testata: testo delle statistiche dell'app in
  «Diagnostica», riga del metodo ricordato e, se ce n'è almeno una, «Ripresa diversa: N volte»,
  anche con «Ricorda il metodo per app» spento.
- `IntervalSteps.kt` (Piano N° 58, dal 13/12/2026 al posto di `IntervalPolicy.kt`): 5 chip
  `PRESETS_SECONDS` = 30 s, 1 min, 5 min, 15 min, 1 h più il chip «Personalizza»; contatore −/+
  (`intervalMinus`, `intervalValue` in regione live polite, `intervalPlus`) visibile con
  «Personalizza» o con un valore non preset; passi `next`/`prev` entro 10 s–1 h: sotto il minuto
  a multipli di 10 s, da 1 min a multipli di 1 min, scendendo da sopra il minuto mai sotto 60 s in
  un passo. Niente più campo numerico né pulsante «Imposta»: salvataggio immediato e ricontrollo
  subito a servizio attivo (nessun ritardo, d493de5). Limiti da `Prefs` (`const val`); pura e testata
  (`IntervalStepsTest`).
- `CheckSchedule.kt` e `CheckTimesPolicy.kt` (Piano N° 55): il servizio scrive in memoria
  l'istante dell'ultimo controllo e del prossimo programmato (`elapsedRealtime`, ascoltatori sul
  thread di chi scrive); `CheckTimesPolicy.describe` (pura e testata) dà i secondi per la riga
  `checkTimesText` sotto lo stato: «Ultimo controllo … fa · prossimo tra …», senza «prossimo»
  quando il servizio è a riposo; aggiornata ogni secondo solo a schermata visibile e servizio
  attivo.
- `UiNotices.kt` (Piano N° 60): snackbar sulla radice della schermata, nella principale ancorate
  sopra la barra fissa (`UiNotices(root, R.id.bottomBar)`), in «Dispositivi» senza ancora (non ha
  la barra); una alla volta, chiuse in `onPause`, niente CoordinatorLayout e colori di default,
  nessun annuncio TalkBack in più. `showAction(plan, message, fromService, onDismissWithoutAction,
  onAction)` con «Annulla»/«Riprova» (un avviso dal servizio non sostituisce una snackbar con
  azione ancora visibile) e `showInfo` (4 s) al posto dei Toast. Azioni rinviate
  (`onDismissWithoutAction`; `MainActivity.showDestructive` rinvia solo se
  `SnackbarPolicy.commitsOnDismiss(plan.case)`): `PendingCommit.kt` (pura e testata) tiene
  l'azione col numero della sua snackbar e la compie una volta sola alla chiusura senza
  «Annulla» (tempo, scorrimento, avviso successivo) o subito in `onPause`, senza dipendere
  dall'animazione di chiusura; «Annulla» la toglie solo se è ancora quella della sua snackbar
  (una snackbar vecchia in uscita non tocca quella nuova). Nell'attesa la schermata mostra già
  lo stato finale (riepilogo dei metodi e registro vuoti; nessuna associazione e risveglio
  spento), «Annulla» la riporta com'era; un errore dell'azione compiuta in `onPause` si mostra
  alla riapertura (`reportError`, `deferredError`); un errore nato mentre l'azione si
  compie con la schermata aperta va in coda (`PendingCommit.deferNotice`) e si mostra subito
  dopo la snackbar nuova, invece di essere chiuso da lei; se si esce prima, `onPause()` di
  `UiNotices` lo restituisce e `MainActivity` lo mostra alla riapertura. `AttemptNotice.kt` (in memoria) porta all'interfaccia gli esiti dei
  tentativi del servizio («%1$s non risponde» con «Riprova»; istantanea atomica
  `AttemptNotice.failure` con numero e nome dell'app).
- `VolumeSliderCommit.kt` (Piano N° 62, guasto trovato nella revisione della PR #21), puro e testato:
  quando salvare il volume dello slider. Col tocco si salva a fine trascinamento. TalkBack, tastiera
  e D-pad mandano solo `onProgressChanged(fromUser = true)`: i passi sono un gesto solo, salvato
  `STEP_COMMIT_DELAY_MS` (2 s) dopo l'ultimo (`postDelayed` sullo slider) o subito in `onPause`,
  senza snackbar. Un gesto = un salvataggio, un `restartIfRunning()` e una snackbar «Volume al N% ·
  Annulla» (`MainActivity.commitVolume`), con «prima» = il volume salvato prima del primo passo.
  «Applica ora» (Piano N° 29) e «Annulla» scartano il gesto in sospeso (`discardPending`).
  Un trascinamento rimasto aperto (start senza stop) si chiude in `onPause`. Nel salvataggio
  ritardato la snackbar non sostituisce una snackbar con azione ancora visibile
  di un altro caso (`showAction(fromService = true)`, `SnackbarPolicy.replaces`): il volume si
  salva e il controllo riparte comunque; sostituisce invece una snackbar del volume di un gesto
  prima. Un dito rimasto sullo slider dopo `onPause` salva senza snackbar.
- `TilePolicy.kt` (pura e testata), `AlwaysMuTileService.kt`: riquadro delle impostazioni
  rapide (Piano N° 32), tile non attivo e `TOGGLEABLE_TILE`, esportato in
  `scripts/componenti-esportati.json` per entrambi i flavor ma protetto da
  `BIND_QUICK_SETTINGS_TILE` (solo il sistema si collega), icona `ic_notification`, etichetta
  `app_name`. Tocco come Avvia/Ferma di `MainActivity`, anche a telefono bloccato senza
  sblocco: da spento `clearSnooze` + avvio col motivo USER (se l'avvio in primo piano è
  negato, `IllegalStateException`, si apre `MainActivity` con `startActivityAndCollapse`:
  PendingIntent da Android 14, Intent prima; nessuno stato ottimistico, il tile si aggiorna
  quando il servizio scrive `enabled`), da acceso ferma e aggiorna — anche in pausa
  temporanea o in una fascia di silenzio, che il tocco non salta. Facce `TileFace`
  (spento/attivo/pausa a tempo/pausa fino alla connessione/silenzio, priorità pausa >
  silenzio, pausa a tempo scaduta o di un altro boot ignorata, pausa fino alla connessione
  anche di un altro boot — sopravvive al riavvio — e vince sul silenzio, tile «acceso»
  finché il servizio è abilitato) con sottotitolo da Android 10 e descrizione di stato da
  Android 11, ora di fine
  HH:mm; pressione lunga = `QS_TILE_PREFERENCES` su `MainActivity` (nessun ramo sull'azione).
  Ascolto delle preferenze solo tra `onStartListening` e `onStopListening` (riferimento
  forte, chiavi `enabled`/`snooze_*`/`quiet_hours_*`/`last_status`, aggiornamento sul thread
  principale), stato riletto fresco a ogni aggiornamento.
- `ShortcutPolicy.kt` (pura e testata), `res/xml/shortcuts.xml`, `LegacyShortcuts.kt`: scorciatoie
  del launcher (Piano N° 64, rifatte il 13/12/2026 come dice l'Excel). Tre scorciatoie
  **statiche** in `shortcuts.xml`, dichiarate con `<meta-data android.app.shortcuts>` su
  `MainActivity`: «Controlla ora» (`check_now`), «Pausa 1 ora» (`pause_1h`) e «Ferma» (`stop`),
  icona `ic_launcher`, testi `shortcut_*`. Ognuna apre `MainActivity` con l'azione
  `com.alwaysmu.app.shortcut.CHECK_NOW`, `PAUSE_1H` o `STOP`. `MainActivity.handleShortcut`
  (in `onCreate` solo alla prima creazione e in `onNewIntent`; ignorata un'apertura dai recenti)
  decide con `ShortcutPolicy.decide(azione, enabled, setupDone)` e consuma l'azione: con la prima
  configurazione non finita nessuna scorciatoia fa nulla (le statiche esistono subito dopo
  l'installazione); poi «Controlla ora» = `ACTION_CHECK_NOW` solo a servizio attivo (da fermo non
  lo accende, D-64a: `START_SERVICE` tolto), «Pausa 1 ora» = `ACTION_SNOOZE_60`, la pausa
  temporanea di 1 ora, solo a servizio attivo (da fermo non fa nulla), «Ferma» = `MusicWatchdogService.stop`;
  avvisi (D-64b, **aggiunta non prevista dall'Excel**): quando una scorciatoia non fa nulla
  `ShortcutPolicy.noticeOf` dà il motivo (`ShortcutNotice`: `SETUP_NOT_DONE`, `SERVICE_STOPPED`) e
  `messageRes` il testo («Prima finisci la configurazione», «AlwaysMu è fermo: tocca Avvia controllo»);
  `handleShortcut` lo restituisce e `MainActivity` lo mostra con `reportError` (snackbar). Con la
  configurazione non finita la guida copre `MainActivity`: l'avviso viaggia in `FirstRunActivity`
  (`EXTRA_SHORTCUT_NOTICE`, `UiNotices` sopra la barra fissa) e compare lì. «Ferma» da fermo non
  mostra avvisi;
  avvio/arresto in try/catch
  (`IllegalStateException`, anche `ForegroundServiceStartNotAllowedException`); poi
  `reportShortcutUsed`. `MainActivity` è
  esportata: anche un'altra app può mandarle queste azioni (scelta accettata da Lorenzo); le
  guardie del servizio restano quelle di sempre, nessun permesso nuovo. Tolti la pubblicazione
  dinamica (`ShortcutPublisher`), il trampolino non esportato (`ShortcutActivity`), i token e le
  stringhe che usavano. Passaggio: all'aggiornamento (`BootReceiver`, motivo UPDATE)
  `LegacyShortcuts.retire` (anche in `MainActivity.onCreate` alla prima creazione, non a una rotazione, idempotente, se il broadcast
  di aggiornamento si perde) toglie le dinamiche delle versioni precedenti e disattiva quelle
  fissate sulla Home con «Scorciatoia non più disponibile» (`ShortcutPolicy.RETIRED_IDS`:
  `avvia`, `pausa_15`, `controlla_ora`, `pausa_1h`, `ferma`, mai uguali agli id statici) e
  cancella il vecchio file dei token `alwaysmu_shortcuts`. Test JVM `ShortcutPolicyTest`;
  manifest, xml e testi in `scripts/test_manifest.py`; cablaggio in `scripts/test_shortcuts.py`.
- `PermissionRows.kt`: righe della sezione «Per funzionare bene» (stato, contatore, impostazioni con
  limitazioni dopo una richiesta, chiave `perm_asked`); pura e testata. `PermissionPanel.kt`
  (Piano N° 56, spostata da `MainActivity` per la voce 57): righe da `item_permission.xml`,
  contatore, «Concedi», launcher delle notifiche, `startControlFromUi()`; la usano la pagina
  principale e il passo 2 della prima configurazione; si costruisce in `onCreate`, prima di
  `onStart`.
- `StatusAnnounce.kt`: testo di stato per lo schermo e per TalkBack (Piano N° 62), senza ●/○
  iniziale e senza orari `[HH:mm:ss]` ovunque; pura e testata (`cleaned`, `heading`,
  `shouldAnnounce`, `shouldAnnounceLiveChange`, `ENABLED_ANNOUNCE_DELAY_MS`). Dal 13/12/2026
  (7582bc8, alla lettera dell'Excel) niente annunci manuali dello stato: `statusText` è una
  regione live «polite» e TalkBack legge il testo quando cambia. `refreshStatus()` mostra il
  testo pulito e lo riscrive solo se è cambiato (un controllo che riscrive lo stesso stato con
  un orario nuovo non viene riannunciato); `refreshControls()` aggiorna subito pulsante
  Avvia/Ferma, `stateDescription` («attivo»/«fermo»), «Controlla ora» e icona. A un cambio di
  `KEY_ENABLED` o a live azzerato il dettaglio è ancora vecchio: `scheduleStatusRefresh()`
  aspetta 700 ms (`ENABLED_ANNOUNCE_DELAY_MS`) prima di riscrivere il testo, annullato dallo
  stato nuovo se arriva in tempo e in `onPause`, così la regione live non legge prima il testo
  vecchio e poi il nuovo. Righe dei permessi con lo stato a parole («concesso», «da
  concedere»). La riga di ogni permesso (`permRow`) è un elemento solo per TalkBack con la
  descrizione «titolo, stato. perché»; l'icona dentro la riga è descritta con lo stato.
- Conferma di successo (Piano N° 67), dal 13/12/2026 (ondata 2): sempre attiva, senza opzione.
  Dal 13/12/2026 (987d4ba, alla lettera dell'Excel) la spunta segue lo stato, non il tentativo:
  quando il testo di stato passa a «in riproduzione» (`StatusIconPolicy.animateCheck`) l'icona di
  `StatusPanel` diventa la spunta animata `res/drawable/avd_check.xml` (trimPathEnd 0 → 1 in
  400 ms, `?attr/colorPrimary`) e resta finché la musica suona; con `ANIMATOR_DURATION_SCALE` 0
  nessuna spunta (icona «attivo»). Niente spostamenti: l'icona c'è sempre. Nessun annuncio
  TalkBack in più. Vibrazione al tocco di Avvia/Ferma con `performHapticFeedback`, decisa da
  `ConfirmHapticPolicy.decide(sdk, animationsOn)` (pura e testata): CONFIRM da API 30, VIRTUAL_KEY
  prima, nessuna con le animazioni di sistema spente («Tutto spento», voce 67); nessun permesso
  VIBRATE né flag che forzi la vibrazione. Tolti la casella «Feedback quando la musica
  parte», la sua nota e l'evidenziazione dello sfondo. Con l'ondata 2 di B (82ae123, eecf44a) sono
  tolti anche `FeedbackPolicy`, `Prefs.successFeedbackEnabled`, `successSeq` e
  `incrementSuccessSeq`: il servizio segnala il successo solo con `AttemptNotice.onSuccess`. Le
  chiavi `success_feedback_enabled` e `success_seq` restano in `Prefs` solo come costanti di
  versioni precedenti, salvate ma ignorate. Descrizione storica della versione con opzione (codice
  non più presente):
- (storico) `FeedbackPolicy.kt`: feedback di successo (Piano N° 67), opt-in
  `success_feedback_enabled` spento di default (casella «Feedback quando la musica parte» in
  «Come funziona il controllo», con nota «solo con l'app aperta»), solo in primo piano: emissione solo da
  `MusicWatchdogService.finishPlaying()` con esito PLAYING e passi del tentativo non vuoti
  (musica partita da sola = niente), guardie fresche opt-in/`!isInCall`/fuori dalle ore di
  silenzio, segnale = incremento di `success_seq` (Long) dopo `finishAttempt`/stato nuovo;
  presentazione in `MainActivity` con baseline `lastSeenSuccessSeq` in `onResume` prima del
  listener (niente rigioco dei successi in secondo piano), dedupe `seq > lastSeen`, ricontrollo
  chiamata/silenzio, vibrazione `performHapticFeedback` su `statusText` con flags 0 (CONFIRM da
  API 30, KEYBOARD_TAP 26–29; nessun permesso VIBRATE né Vibrator, impostazioni di sistema
  rispettate) con cooldown di 20 s solo per la vibrazione, evidenziazione animata dello sfondo
  di `statusText` (verde brand 0→14%→0 in 600 ms, sfondo originale ripristinato a
  fine/annullamento/`onPause`, niente spostamento del layout né annuncio TalkBack extra);
  animazioni di sistema spente (`ANIMATOR_DURATION_SCALE` 0) = niente animazione ma vibrazione
  sì, vibrazione di sistema spenta = solo animazione; pura e testata, guardie in
  `scripts/test_success_feedback.py`.
- `FirstRunPolicy.kt` e `FirstRunActivity.kt`: prima configurazione (Piano N° 57), tre schermate
  in `FirstRunActivity` (non esportata, un solo layout `activity_first_run.xml`, un contenitore
  di passo visibile alla volta), aperta da `MainActivity.onCreate` solo alla prima apertura
  (`FirstRunPolicy.shouldLaunch`: decisione SHOW e mai a una ricreazione). In alto titolo,
  «Più tardi», «Passo X di 3» e barra di avanzamento; in basso la barra fissa con «Torna indietro» e il
  pulsante principale. Passo 1: campo «App da avviare» che apre il pannello dal basso della voce 63
  (`showMainAppPicker`; la scelta non fa avanzare), avviso se l'app non è installata o la
  predefinita non si risolve e suggerimento dell'unica app comandabile (voce 42); passo 2: la lista
  dei permessi della voce 56 (`PermissionPanel`, contatore «x di y fatti»); passo 3: riepilogo,
  nota sull'uscita audio e «Avvia AlwaysMu» (`startControlFromUi()`, la stessa del pulsante
  Avvia: notifiche, pause tolte, servizio), oppure «Chiudi la guida» a servizio già attivo. «Più tardi»
  (a ogni passo) scrive `first_run_setup_done` = true e chiude senza toccare servizio, pause né
  impostazioni, e la guida non si ripresenta; «Torna indietro» (pulsante e gesto) torna al passo
  precedente e al passo 1 chiude senza segnare la guida (ricompare alla prossima apertura a
  freddo). Rotazione: il passo resta (`savedInstanceState`, nome dell'enum), un pannello aperto si
  chiude; `onResume` e il cambio di `enabled` aggiornano i testi. Funzioni pure `decide`, `next`,
  `back`, `showBack`, `shouldLaunch`, `primary`, `restore` (test JVM `FirstRunPolicyTest`).
  Decisione da snapshot in `MainActivity.onCreate` subito dopo `Prefs(this)`, prima di
  `setContentView` e dei setup (che scrivono preferenze): chiave `first_run_setup_done` in
  `Prefs` (assente = null, tipo corrotto = true, scrittura con commit sincrono, nessuna chiave
  nuova) e `hasAnySavedPreference()` su `sp`/`diag`/`devices` non vuoti, file `shortcuts`
  escluso perché i token li genera l'app da sola; true = nascosta, false = mostrata, null senza
  preferenze = mostrata e segnata false (prima installazione), null con preferenze = utente di
  una versione precedente, segnata true in silenzio e mai mostrata; chi aveva false vede le tre
  schermate alla prossima apertura a freddo. TalkBack (Piano N° 62): titolo della finestra,
  titoli come intestazioni, titolo di pannello «Passo X di 3: …» al cambio di passo (nessun
  annuncio manuale), barra a passi nascosta, campo app letto come pulsante. Guardie su layout,
  manifest e policy in `scripts/test_first_run.py`.
- `SectionCollapsePolicy.kt`: «Avanzate» ripiegabile (Piano N° 59), l'unica sezione
  ripiegabile (niente animazione, solo GONE/VISIBLE), subito sotto «Volume della musica»; contenitore
  `serviceAdvancedContent` `gone` di default, toggle `sectionServiceAdvanced` (stringa
  `section_service_advanced` = «Avanzate»), id interni invariati. In vista restano header,
  «App musicale» (campo che apre il pannello e avviso «app mancante»), «Volume» (etichetta e
  slider; il titolo è «Volume della musica») e la barra fissa (Avvia/Ferma, «Controlla ora»). Dentro «Avanzate», in ordine: testo
  introduttivo, «Come funziona il controllo» con l'intervallo, «Volume sempre a ogni controllo» con «Applica
  volume ora», schermo spento, le opzioni del servizio (apri prima, salita graduale, ritorno
  Home, «Accendi lo schermo per aprire l'app» (Piano N° 38, `launchBridge` e `launchBridgeNote`), fasce di silenzio, «Avvia la musica su», pausa automatica e attesa dopo la
  connessione, punto 3), «Dispositivi» (punto 10), «Per funzionare bene», le opzioni dell'app
  (tasto di riserva, contenuti scaricati, pagina di
  riserva, «Prova questa app», nota Spotify), «Risveglio con dispositivo associato»
  (`sectionCompanion`), «Diagnostica» (`sectionDiag`, «Diagnostica e registro»; «Ultimi comandi» apre la schermata
  «Registro», `EventLogActivity`, Piano N° 7: uscendo dalla principale un azzeramento in
  attesa, voce 60, si compie subito, «Annulla» non c'è più e il «Registro» si apre vuoto con
  `EXTRA_RESET_PENDING`) e le scorciatoie. «Risveglio» e «Diagnostica» sono ora sottotitoli
  normali (stile `SectionTitle`, intestazioni TalkBack), non più ripiegabili a sé. Toggle
  `Button` a tutta larghezza (minimo 48dp, TextButton, `colorOnSurface`, 18sp grassetto,
  chevron `ic_expand_more`/`ic_expand_less` con `drawableTint`), intestazione TalkBack in
  `setupHeadings`, descrizione «Avanzate, sezione espansa/compressa» e annuncio al tocco,
  focus spostato sul toggle prima del GONE se era dentro il contenuto (con la tastiera chiusa
  se era in un campo). Stato iniziale con precedenza ripristinato (`savedInstanceState`, id
  stabile espanso, sconosciuti e vecchi `companion`/`diagnostics` ignorati) > salvato >
  ripiegata: nessuna configurazione attiva la apre da sola (`hasActiveConfig` non esiste più).
  Chiave `section_expanded_service_advanced` in `Prefs` (la stessa di «Opzioni avanzate del
  servizio»: chi l'aveva aperta la ritrova aperta; getter null se assente o corrotta, setter
  con `apply`), scritta SOLO al tocco dell'utente, mai in setup/init, per non rompere lo
  snapshot della prima configurazione (Piano N° 57). Le chiavi `section_expanded_companion` e
  `section_expanded_diagnostics` non si leggono, non si scrivono e non si cancellano (restano
  orfane e innocue). La prima configurazione non apre più «Avanzate» (non c'è più la
  mappatura per passo): ha una schermata sua. La nota finale della guida dice che «Avvia la musica su» sta
  in «Avanzate». «La pagina sta in uno schermo senza scorrere» non si prova sulla
  JVM: `scripts/test_collapsible_sections.py` ha l'elenco chiuso delle viste in vista
  (`test_in_vista_solo_l_essenziale`) e una stima dell'altezza sotto 700 dp al 130 % di testo
  (`test_stima_altezza_in_vista`); la prova vera resta sul Pixel 9a. Pura e testata, guardie in
  `scripts/test_collapsible_sections.py`.
- `SnackbarPolicy.kt`: snackbar con «Annulla»/«Riprova» (Piano N° 60), pura e testata. Dal
  13/12/2026 alla lettera dell'Excel: i tre casi «Volume al 60% · Annulla» (`VOLUME_CHANGE`,
  rimette il valore di prima, solo se cambiato, anche da tastiera o TalkBack, una per gesto
  (`VolumeSliderCommit`); `replaces`: dal servizio o ritardata una snackbar con azione non
  sostituisce quella visibile di un altro caso, il volume sostituisce il volume), «Controllo fermato · Annulla» (`SERVICE_STOP`,
  riavvia rimettendo la pausa che c'era, `SnoozePolicy.restoreAfterUndo`) e «Spotify non
  risponde · Riprova» (`APP_NOT_RESPONDING`, controllo subito a servizio attivo, solo al primo
  fallimento di una serie: `onAttemptSeqs`, `FailureSeries`, `notDisplayed`, `onRetry`); poi
  «Niente finestre di conferma: c'è Annulla» (5cdbfd1): ogni azione distruttiva agisce subito,
  senza dialogo, con «Annulla»:
  - `DEVICE_FORGET`: «Dimentica dispositivo»/«Ripristina le scelte» in «Dispositivi», «Dispositivo dimenticato ·
    Annulla» o «Scelte dell'altoparlante ripristinate · Annulla», mai il nome del dispositivo;
    l'altoparlante perde solo le scelte del profilo, «Avvia la musica su» intatto. «Annulla»
    rilegge la rubrica e usa `restoreDevice(book, snapshot)`: assente → rimette lo snapshot
    (rifiuta a rubrica piena `MAX_DEVICES` senza sfrattare), ricreato di default → sostituisce
    conservando la chiave corrente, già uguale nelle scelte (`sameChoices`, campi AMDEV8
    compresi) → invariata, modificato → null; poi «Dispositivo ripristinato».
  - `QUIET_WINDOW_DELETE`: «Elimina fascia», «Fascia eliminata · Annulla»; rimette
    l'elenco di prima solo se il salvato è ancora quello (`canUndoQuietSchedule`), poi «Fascia
    ripristinata».
  - `BROWSER_URL_DELETE`: «Cancella pagina» (Piano N° 33), «Pagina cancellata per … · Annulla»;
    la rimette solo se per quell'app non ne è stata salvata un'altra
    (`canUndoBrowserUrlDelete`), poi «Pagina ripristinata».
  - `DIAG_RESET` e `COMPANION_REMOVE`: azzeramento di metodi, registro e controlli e rimozione
    delle associazioni del risveglio. Non si possono disfare, quindi si compiono alla chiusura
    senza «Annulla» (`commitsOnDismiss`, azione rinviata di `UiNotices`).

  Annullamento impossibile = «Impossibile annullare: le impostazioni sono cambiate,
  controllale e correggile a mano» senza scrivere nulla. Restano senza azione (non distruttivi) il salvataggio di una
  fascia («Fascia di silenzio salvata», solo se salvato e cambiato), il salto della prima
  configurazione e gli altri avvisi (`INFO_DURATION_MS` 4 s); con azione 12 s
  (`SnackbarPlan`), `decide(case, changed)` null se invariato. La conferma prima di attivare una
  pagina (Piano N° 33) resta: abilita, non cancella. Guardie in `scripts/test_snackbars.py`.
- `AppSearchPolicy.kt` e `AppPickerDialog.kt`: pannello dal basso di scelta app con ricerca e
  sezioni (Piano N° 63, rifatto il 13/12/2026), nel pannello condiviso `showAppPicker`. Dal
  14/12/2026 (voci 57 e 63) la scelta ordinaria dell'app musicale passa dal pannello: il campo
  «App da avviare» della pagina principale (`TextInputEditText` di sola lettura con freccia,
  letto da TalkBack come pulsante, `bindAppField`) e il passo 1 della prima configurazione aprono
  `showMainAppPicker` (stesso caricamento in background di prima, spostato da
  `MainActivity.pickOtherApp`; registrato in `openDialogs`); non c'è più il menù a tendina né la
  voce «Altra app…», e il controllo riparte solo se l'app cambia. Il pulsante app del profilo in
  `DevicesActivity` usa ancora `showAppPicker`, invariato. `AppSearchPolicy` pura e
  testata: `AppPickerEntry(key, label, capabilities)` (capacità Piano N° 42 annotate all'apertura,
  mai cercate), normalizzazione (spazi ridotti, minuscolo `Locale.ROOT`, NFD senza segni Mn),
  filtro a parole in AND come sottostringa dell'etichetta (ricerca vuota = tutte in ordine),
  `mergeKnownAndInstalled` con deduplica per pacchetto ed etichetta canonica delle note installate
  (pacchetto reale), AlwaysMu esclusa, ordine per etichetta normalizzata con spareggio etichetta
  originale e chiave; `isSelectedMain` (voce selezionata) e `musicAppFor` (voce → app da salvare);
  `sections(entries, query, catalogKeys)`: voci di testa (chiave null = come le
  generali, «App musicale predefinita del telefono») in cima senza intestazione, poi «App del catalogo»,
  «Comandabili senza aprirla» (`CommandableAppsPolicy.commandableWithoutOpening`: ripresa senza aprire l'app o ricerca vuota, non il solo tasto diretto) e «Altre app» (tre sezioni come l'Excel; la
  valutazione ne chiedeva due), ogni voce nella prima sezione utile e in una sola, ordine interno
  invariato, sezioni vuote nascoste. Pannello: `BottomSheetDialog` aperto del tutto
  (`STATE_EXPANDED`, `skipCollapsed`), titolo come intestazione con «Annulla», `TextInputLayout`
  OutlinedBox con `clear_text`, elenco a scelta singola (`CheckedTextView` 48dp/16sp con icona
  dell'app a 40dp, spunta del tema, nessun colore hardcoded), intestazioni di sezione non
  selezionabili e lette come intestazioni da TalkBack, testo vuoto come `emptyView` in regione live
  polite, spunta che segue la voce selezionata se resta visibile (altrimenti `clearChoices`),
  scelta che chiude, annullamento («Annulla», indietro, tocco fuori, trascinamento in basso) con
  `onCancel` una volta sola e mai dopo la scelta, tastiera chiusa all'apertura
  (`STATE_HIDDEN|ADJUST_RESIZE`) e «Cerca» che la chiude, altezza elenco 360dp (200dp in
  `values-land`). Caricamento: due firme di `showAppPicker`, entrambe con ritorno
  `android.app.Dialog`; la nuova (`loadEntries`, `isChecked`) esegue `loadEntries` su un executor
  a thread singolo e mostra il risultato sul thread principale solo se il pannello è ancora aperto
  (flag atomico impostato al distacco della vista, che vale anche con l'Activity distrutta; mai il
  listener di chiusura, che chi apre il pannello può sostituire) e annuncia «Elenco pronto: N app», poi
  carica le icone a gruppi; intestazioni di sezione con un delegato di accessibilità che
  le fa leggere come intestazioni e non come «disattivate»; «Carico le app…» impostato dopo
  `show()` perché la regione live lo annunci; nel frattempo 6 righe-sagoma statiche
  (`item_app_picker_skeleton.xml`, `?attr/colorSurfaceVariant`, nascoste a TalkBack) e «Carico le
  app…» in regione live polite. La vecchia (elenco pronto, `checkedIndex`) chiama la nuova con
  `{ entries }`. Catalogo = chiavi riconosciute da `MusicApp.findKnown`. In «Dispositivi» solo le
  scelte del profilo, nessuna «Altra app…» per dispositivo; sottotitolo condizionale
  «comandabile senza aprirla» (Piano N° 42, testo fisso `app_picker_commandable` senza elenco
  delle capacità, seconda riga più piccola nella stessa `CheckedTextView`, solo per le app
  comandabili senza aprirla; le etichette `app_capability_*` restano per il suggerimento della
  prima configurazione, che segnala ancora «ricerca vuota, non scelta nel dispositivo»: nel
  pannello quella nota non c'è più, il comportamento della voce 13 non cambia; il suggerimento
  della voce 57, `singleKnownCommandable`, conta comandabile anche il solo tasto diretto, il
  pannello no). La sezione segue il catalogo perché l'ordine lo fissa la voce 63 («in
  cima» vale come «prima delle altre app fuori catalogo»). Campo «Pagina da aprire» (Piano N°
  33): il gruppo `browserUrlGroup` in «Avanzate» è visibile solo se l'app scelta è Brave o un
  browser fuori catalogo (`MusicController.isChosenPageApp`), altrimenti nascosto e il dialogo
  di conferma aperto si chiude; le pagine già salvate per le altre app restano nel file, inattive.
  Baseline Profile: una sola regola `showAppPicker`, sulla firma nuova. Test JVM in
  `AppSearchPolicyTest`, layout e stringhe in `scripts/test_app_picker.py`.
- `CompatibilityPolicy.kt` (pura e testata) e `CompatibilityActivity.kt` (non esportata,
  parent `MainActivity`): controllo di compatibilità in sola lettura (Piano N° 21, Fase A),
  pulsante «Prova questa app» in «App musicale» sotto le checkbox per-app. Bersaglio congelato
  all'apertura (anche a rotazione via `savedInstanceState`): app selezionata, predefinita
  risolta fresca con etichetta+pacchetto; non risolta/AlwaysMu stesso/selettore = schermata
  esplicativa, controllo disabilitato, nessuna persistenza, mai `@default_music_app` in
  tabella. `MusicController.compatibilityProbe(pkg, optInRicercaVuota)` riusa
  `commandableEvidence` (Piano N° 42) in sola lettura: righe S N R B K L + Q + U (pagina scelta Piano N° 33) con enum chiusa
  DICHIARATO/NON_DICHIARATO/PRESENTE_ORA/ASSENTE_ORA/NON_VERIFICABILE/PERMESSO_MANCANTE/
  OPT_IN_SPENTO/SEMPRE_POSSIBILE/NON_APPLICABILE e dettagli a codici chiusi, poi permessi
  AlwaysMu (`canLaunchFromBackground`, accesso notifiche solo completa) e contesto «Situazione adesso»
  (chiamata/fase/quiet/snooze, solo informativo, mai salvato); sintesi pura senza punteggi,
  nota fissa Brave (sessione solo scheda audio e pagina scelta che sostituisce l'apertura,
  Piano N° 33, nessuna classificazione generica browser); riga U: nessuna pagina =
  OPT_IN_SPENTO/pagina non impostata, pagina con gestore VIEW dichiarato = DICHIARATO,
  pagina senza gestore = NON_DICHIARATO, query solo se pagina impostata, solo codici
  (mai indirizzo/host), sintesi invariata, codec AMCOMP1 invariato (vecchia senza U si
  legge, versione vecchia ignora U), installazione rilevata/non rilevata da `getPackageInfo` senza affermazioni
  assolute. S: completa+accesso sessioni filtrate sul pacchetto con solo codice di stato,
  completa senza accesso permesso mancante, standard non verificabile mai assente e nessun
  accesso notifiche. N: solo completa e accesso concesso (nessuna opzione per app, Piano N° 12),
  classificazione `NotificationPlayPolicy.pickActionIndex` presente/assente ora senza
  distinguere ambiguo/Pause; senza accesso permesso mancante, standard = non applicabile;
  Q: «Riproduci qualcosa» scelto o no per il dispositivo attivo (Piano N° 13). Mai PLAY/PLAY_PAUSE/tasti/PendingIntent/aperture/collegamento MediaBrowser/
  cambi di app, opt-in o metodo/righe di registro come tentativo/permessi chiesti in
  schermata; `method_stats` mai toccato, #21 non spuntato (Fase B = decisione Lorenzo +
  Pixel). Controllo fuori dal thread UI, pulsante disabilitato durante, risultato scartato
  se la schermata si chiude. Tabella «Ultimi controlli» sola lettura (tocco non cambia app
  selezionata, ordine etichetta/pacchetto, versione cambiata = «da ricontrollare»): chiave
  `compat_checks` in `alwaysmu_diag` accanto a `method_stats`/`event_log`, codec puro
  `AMCOMP1` solo pacchetti+codici (mai etichette/titoli/testi notifica/dispositivi/modello),
  ultimo per pacchetto, tetto 32 via le più vecchie, parsing fail-closed riga per riga con
  codice sconosciuto ignorato e resto conservato, intestazione sbagliata = tabella vuota,
  riscrittura solo dopo controllo esplicito riuscito; `clearDiagnostics` azzera anche la
  tabella (testo di conferma aggiornato), backup invariato. Accessibilità Piano N° 62:
  intestazioni TalkBack, riga unico focalizzabile titolo+esito+dettaglio, sintesi in regione
  live polite con focus sul pulsante, esito sempre a parole, niente maxLines/ellipsize, sp,
  bersagli ≥48dp, scroll col testo grande. Test JVM `CompatibilityPolicyTest`, guardie in
  `scripts/test_compatibility.py`; significato dichiarato/presente-ora/non verificabile in
  `docs/compatibilita.md` (celle «provato» restano –, trascrizione solo dopo prova reale).
- `AppTrialActivity.kt` (non esportata, da «Prova davvero i metodi» in «Prova questa app»),
  `MethodTrialPolicy.kt`: «Prova app» (#21 fase B), prova reale S N R B K L (N solo completa) con app chiusa poi
  in background, tetto 15 s, annullamento per chiamata, uscita cambiata o «Annulla»,
  `TrialGate` mette in pausa il servizio; verdetti in `method_stats`, risultati in
  `trial_results` (`AMTRY2`) in `alwaysmu_diag`, azzerati con la diagnostica; esportazione
  Markdown per `docs/compatibilita.md`. Test JVM `MethodTrialPolicyTest`.
- `Prefs.kt`, `MusicApp.kt`: impostazioni e catalogo app; la logica nel companion è testata.
- `MainActivity.kt`: interfaccia e permessi. Interfaccia (Piano N° 66): predictive back
  dichiarato nel manifest (`enableOnBackInvokedCallback`, nessuna gestione personalizzata
  dell'indietro, e nella guida «Torna indietro» resta quello della voce 57: l'anteprima della Home vale
  per `MainActivity`, non dentro la guida); tema `DayNight` col verde `brand` #0D7033 e testo
  bianco `on_brand` nel tema chiaro (contrasto 6,21:1 sul pieno, 5,07–5,90 sugli sfondi
  Material) e #1ED760 con testo nero nel tema scuro (`values-night/colors.xml`; 10,94:1 sul
  pieno, 7,48–9,69 sugli sfondi), guardati da `ContrastoColoriTest`;
  colonna del contenuto larga al massimo `content_max_width` (0dp = nessun limite, 600dp in
  `values-land`) con `ContentColumnLayout` e la funzione pura `ContentColumnWidth.capped`, che
  non esce mai dalla finestra (schermo diviso); stile `ContentColumn` per centrarla; «Collegato ora» in `colorOnSurface` grassetto (leggibile in chiaro e scuro,
  niente dynamic color né preferenza del tema); margini e titolo da `dimens.xml`
  (`page_padding` 20dp, 48dp da `values-w600dp`; intestazione 16/14dp e titolo 28sp,
  10/8dp e 22sp in `values-land`, stessi valori in `MainActivity` e «Dispositivi»,
  nessun `layout-land` né `configChanges`); insets con tastiera (`ime`) sul fondo
  scorrevole di entrambe le schermate. Header fisso (Piano N° 55, rifatto il 13/12/2026):
  titolo, stato (`statusText`) e sotto la riga dell'ultimo e del prossimo controllo
  (`checkTimesText`, `CheckTimesPolicy`); Avvia/Ferma (`toggleButton`) e «Controlla ora»
  (`checkNowButton`) non sono più nell'header né in «Come funziona il controllo» ma nella barra fissa in basso
  (`bottomBar`, fuori dallo ScrollView, almeno 48dp), sopra la quale si ancorano le snackbar. Accessibilità (Piano N° 62): titolo e sezioni intestazioni
  TalkBack (`setupHeadings`, anche «Giorni della fascia» nel dialogo della fascia di silenzio), `labelFor` su
  intervallo/pausa automatica/attesa, descrizione su slider volume e chip preset, figli
  delle righe permessi/dispositivi fuori dall'albero (descrizione sul genitore; nelle righe permessi
  l'icona è descritta con lo stato dentro `permRow`), icona e testo di stato un elemento solo
  (`statusRow`), slider del volume salvato anche da TalkBack e tastiera (`VolumeSliderCommit`), regioni
  live polite per fascia invalida e avviso «chiedi» senza notifiche, bersagli di almeno
  48dp (pulsanti, slider, interruttore dispositivo, chip via `chipMinHeight`, campi
  numerici anche larghi 64/56dp) (il pulsante «Imposta» dell'intervallo e il focus riportato su
  di lui non esistono più dalla #58);
  controlli sui layout in `scripts/test_accessibility.py`. `BootReceiver.kt`: riavvio dopo
  il boot o un aggiornamento, col motivo; avvia prima il servizio, poi ripristina il risveglio companion (ogni eccezione solo registrata); dopo un aggiornamento ritira le scorciatoie dinamiche delle versioni precedenti (Piano N° 64, `LegacyShortcuts`), così quelle fissate sulla Home si disattivano anche senza aprire l'app.
- `app/src/main/baseline-prof.txt`: Baseline Profile manuale (Piano N° 65), elenco curato
  a mano di 30–60 regole HRF (solo classi `com/alwaysmu/app`, niente wildcard, niente
  `MediaListenerService` o classi di flavor: vale per entrambi) sul percorso d'avvio
  (`MainActivity.onCreate`/`onResume`, `Prefs`, policy di prima configurazione/intervallo/
  fasce di silenzio/sezioni/permessi, `FirstRunActivity` e `PermissionPanel`, `MusicController`, `ShortcutPolicy` e `MainActivity.handleShortcut`, `R` e classi
  interne; `DevicesActivity` e dialogo scelta app solo post-avvio). Limiti onesti: è
  manuale e **non misurato sul Pixel**; dal 14/12/2026 le release pubblicate sono APK
  **release** (non debuggable, stessa firma `debug.keystore`, quindi si installano sopra le
  precedenti), che portano il profilo (`assets/dexopt/baseline.prof`/`.profm`): il beneficio
  arriva sui telefoni, ma va ancora misurato (la misura dell'emulatore in CI non è quella del
  Pixel). Cambia per chi usa l'app: l'APK non è più debuggable (niente `adb run-as` né
  debugger sull'APK pubblicato; logcat funziona), nessun altro cambio di comportamento
  (`isMinifyEnabled` resta false). `androidx.profileinstaller:profileinstaller:1.3.1` è
  dichiarato esplicito in `app/build.gradle.kts` alla stessa versione già transitiva via
  appcompat (il `ProfileInstallReceiver` è già in `scripts/componenti-esportati.json` per
  entrambi i flavor, protetto da `android.permission.DUMP`). Guardie in
  `scripts/test_baseline_profile.py` (sintassi HRF, flag H/S/P, duplicati, tetto righe,
  classi e metodi esistenti nei sorgenti). Il packaging è verificato in CI da
  `scripts/check_release_apk.py release` (profilo e `.profm` non vuoti, APK non debuggable,
  stesso pacchetto, `versionCode` maggiore dell'ultima release): in `build-apk.yml` prima di
  pubblicare e sulle PR nella job `apk-release` di `baseline-profile.yml`.
- Modulo `:baselineprofile` (Piano N° 65, 13/12/2026, come dice l'Excel): `com.android.test` +
  `androidx.baselineprofile` 1.3.4 con `benchmark-macro-junit4` 1.3.4, `uiautomator` 2.3.0 e
  `androidx.test.ext:junit` 1.2.1 (androidx, Apache-2.0), stessi flavor dell'app, minSdk 28,
  tipo debug spento (`beforeVariants`) così i job della CI non lo compilano. Dentro:
  `BaselineProfileGenerator` (avvio di MainActivity e `percorsoPrincipale`: scorrimento di
  `scroll`: apre prima «Avanzate» se `devicesButton` non compare, scorre fino a `devicesButton`, «Dispositivi», indietro) e `StartupBenchmark` (avvio a freddo,
  10 ripetizioni, `CompilationMode.None()` e `Partial(BaselineProfileMode.Require)`). L'app
  applica `androidx.baselineprofile` con `baselineProfile(project(":baselineprofile"))`,
  `automaticGenerationDuringBuild = false` e `saveInSrc = true` per standard e completa: il
  profilo generato va in `app/src/<flavor>Release/generated/baselineProfiles/` e si somma a
  `src/main/baseline-prof.txt`, che resta finché non c'è un profilo generato. Il tipo release
  è firmato con la chiave fissa `debug.keystore`, così `benchmarkRelease` e
  `nonMinifiedRelease` si installano, come app a parte `com.alwaysmu.app.benchmark`
  (`androidComponents.onVariants`, `TARGET_PACKAGE` nel modulo): niente
  INSTALL_FAILED_VERSION_DOWNGRADE sopra l'APK pubblicato e l'app vera non si tocca. Comandi sul telefono (prima, generazione, dopo) in
  `baselineprofile/README.md`; guardie in `scripts/test_baselineprofile_module.py`.
  Il benchmark chiude la guida di prima configurazione una volta per test
  (`chiudiGuidaSePresente`), perché i test connected disinstallano la copia e ogni esecuzione
  ripartirebbe con la guida.
- `.github/workflows/baseline-profile.yml` (Piano N° 65, D-65a, 14/12/2026): su `pull_request`
  (solo se cambiano `app/**`, `baselineprofile/**`, `scripts/**`, `.github/workflows/**`, `*.gradle.kts` o `gradle/**`) e `workflow_dispatch`, con permessi di sola
  lettura e **nessuna pubblicazione**. Job `apk-release`: compila gli APK release come
  `build-apk.yml` e lancia `check_release_apk.py release` e `componenti`. Job
  `profilo-e-misura`: su un emulatore (API 34, x86_64, KVM) misura l'avvio a freddo, genera il
  profilo di entrambi i flavor, misura di nuovo; `scripts/mediana_avvio.py` confronta le mediane
  di `timeToInitialDisplayMs` e scrive il riepilogo (dice che la misura è dell'emulatore, non
  del Pixel; se il tempo non scende emette un avviso e non fallisce). Artifact
  `baseline-profile` (il profilo generato) e `benchmark-json`. Il job non può fare commit: il
  profilo si mette nella repo a mano. Il permesso «workflows» della GitHub App (403 già visto per
  `test.yml`) serve per spingere questo file e le modifiche a `build-apk.yml`.

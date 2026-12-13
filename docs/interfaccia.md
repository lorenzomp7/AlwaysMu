# Interfaccia

Dettagli spostati così come sono da `AGENTS.md` (sezione «Struttura», 13/12/2026): schermata principale, riquadro, scorciatoie, permessi, accessibilità, prima configurazione, sezioni, avvisi, scelta app, compatibilità e Baseline Profile.
Percorsi relativi a `app/src/main/java/com/alwaysmu/app/` salvo indicazione diversa.

- Casella per app «Ha contenuti scaricati» (Piano N° 26, ondata 2 del 13/12/2026): in «App
  musicale» subito dopo «Play dalla notifica», chiave per app (`appOptionKey`, disattivata con la
  predefinita non risolta), `prefs.setHasOfflineContent(key, …)` e riavvio del controllo se attivo;
  tolta la casella globale `networkAwareRetry` dalle opzioni avanzate e dalla regola delle sezioni
  attive. Logica nel servizio in docs/avvio-e-comandi.md.
- `IntervalSection.kt` (Piano N° 58, ondata 2 del 13/12/2026): la sezione «Intervallo» spostata
  da `MainActivity` senza cambiare comportamento (chip, «Personalizza», contatore, salvataggio
  immediato e riavvio ritardato).
- `StatusPanel.kt` (Piani N° 55 e 67, ondata 2 del 13/12/2026): riga «Ultimo controllo … fa ·
  prossimo tra …» e spunta di successo accanto allo stato, spostate da `MainActivity`; testo di
  stato, annunci TalkBack e Avvia/Ferma restano in `MainActivity`.
- `IntervalSteps.kt` (Piano N° 58, dal 13/12/2026 al posto di `IntervalPolicy.kt`): 5 chip
  `PRESETS_SECONDS` = 30 s, 1 min, 5 min, 15 min, 1 h più il chip «Personalizza»; contatore −/+
  (`intervalMinus`, `intervalValue` in regione live polite, `intervalPlus`) visibile con
  «Personalizza» o con un valore non preset; passi `next`/`prev` entro 10 s–1 h: sotto il minuto
  a multipli di 10 s, da 1 min a multipli di 1 min, scendendo da sopra il minuto mai sotto 60 s in
  un passo. Niente più campo numerico né pulsante «Imposta»: salvataggio immediato, riavvio del
  servizio con un ritardo di 700 ms. Limiti da `Prefs` (`const val`); pura e testata
  (`IntervalStepsTest`).
- `CheckSchedule.kt` e `CheckTimesPolicy.kt` (Piano N° 55): il servizio scrive in memoria
  l'istante dell'ultimo controllo e del prossimo programmato (`elapsedRealtime`, ascoltatori sul
  thread di chi scrive); `CheckTimesPolicy.describe` (pura e testata) dà i secondi per la riga
  `checkTimesText` sotto lo stato: «Ultimo controllo … fa · prossimo tra …», senza «prossimo»
  quando il servizio è a riposo; aggiornata ogni secondo solo a schermata visibile e servizio
  attivo.
- `UiNotices.kt` (Piano N° 60): snackbar della schermata principale sulla radice, ancorate
  sopra la barra fissa (`setAnchorView(R.id.bottomBar)`), una alla volta, chiuse in `onPause`,
  niente CoordinatorLayout e colori di default; `showAction` con «Annulla»/«Riprova» e
  `showInfo` (4 s) al posto dei Toast. `AttemptNotice.kt` (in memoria) porta all'interfaccia
  gli esiti dei tentativi del servizio («%1$s non risponde» con «Riprova»).
- `TilePolicy.kt` (pura e testata), `AlwaysMuTileService.kt`: riquadro delle impostazioni
  rapide (Piano N° 32), tile non attivo e `TOGGLEABLE_TILE`, esportato in
  `scripts/componenti-esportati.json` per entrambi i flavor ma protetto da
  `BIND_QUICK_SETTINGS_TILE` (solo il sistema si collega), icona `ic_notification`, etichetta
  `app_name`. Tocco come Avvia/Ferma di `MainActivity`, anche a telefono bloccato senza
  sblocco: da spento `clearSnooze` + avvio col motivo USER (se l'avvio in primo piano è
  negato, `IllegalStateException`, si apre `MainActivity` con `startActivityAndCollapse`:
  PendingIntent da Android 14, Intent prima; nessuno stato ottimistico, il tile si aggiorna
  quando il servizio scrive `enabled`), da acceso ferma e aggiorna — anche in pausa
  temporanea o nelle ore di silenzio, che il tocco non salta. Facce `TileFace`
  (spento/attivo/pausa a tempo/pausa fino alla connessione/silenzio, priorità pausa >
  silenzio, pausa a tempo scaduta o di un altro boot ignorata, pausa fino alla connessione
  anche di un altro boot — sopravvive al riavvio — e vince sul silenzio, tile «acceso»
  finché il servizio è abilitato) con sottotitolo da Android 10 e descrizione di stato da
  Android 11, ora di fine
  HH:mm; pressione lunga = `QS_TILE_PREFERENCES` su `MainActivity` (nessun ramo sull'azione).
  Ascolto delle preferenze solo tra `onStartListening` e `onStopListening` (riferimento
  forte, chiavi `enabled`/`snooze_*`/`quiet_hours_*`/`last_status`, aggiornamento sul thread
  principale), stato riletto fresco a ogni aggiornamento.
- `ShortcutPolicy.kt` (pura e testata), `ShortcutPublisher.kt`, `ShortcutActivity.kt`:
  scorciatoie dinamiche del launcher (Piano N° 64, rifatte il 13/12/2026), solo dinamiche da
  `ShortcutManager` (niente statiche né meta-data nel manifest: deviazione dall'Excel, che le voleva
  statiche in `shortcuts.xml`): 3 azioni con id stabili `controlla_ora`/`pausa_1h`/`ferma` (rank 0–2,
  etichette «Controlla ora», «Pausa 1 ora», «Ferma» in `shortcut_*`, icona `ic_launcher`, attività
  associata `MainActivity`). Nessun token: il trampolino non è esportato, quindi lo avviano solo
  AlwaysMu e il launcher per le scorciatoie di AlwaysMu. Passaggio dalla versione con i token: il
  vecchio file `alwaysmu_shortcuts` si cancella con `deleteSharedPreferences` una volta per
  processo (le esclusioni da backup restano, innocue); le ritirate `avvia` e `pausa_15`
  (`ShortcutPolicy.RETIRED_IDS`) si tolgono con `removeDynamicShortcuts` e, se salvate sulla Home,
  si disattivano con `disableShortcuts` e «Scorciatoia non più disponibile»; le altre salvate sulla
  Home ricevono l'intent nuovo con `updateShortcuts`, poi `setDynamicShortcuts` (guardie manager
  assente/limite di frequenza/massimo del launcher, eccezioni silenziose); pubblicazione a ogni
  `MainActivity.onCreate` e dopo un aggiornamento dell'app (`BootReceiver`). Il pulsante «Rigenera
  le scorciatoie» non esiste più (tolto con la #60); `publish(context)` (il parametro `regenerate`,
  ignorato, è stato tolto nella pulizia dopo l'ondata 2). Trampolino `ShortcutActivity` non esportato, traslucido,
  fuori dai recenti, `noHistory`, chiuso subito, non `directBootAware`, dispatch solo con
  `savedInstanceState == null` (e `onNewIntent` stesso handler), extra rimossi subito (anche il
  vecchio token, mai letto). `ShortcutPolicy.decide(actionId, enabled)`: azione sconosciuta =
  nessuna azione, toast o log; «Controlla ora» = `ACTION_CHECK_NOW` (anche da fermo, come il
  pulsante dell'app), «Pausa 1 ora» = `ACTION_SNOOZE_60` solo a servizio attivo (da fermo no-op con
  toast «AlwaysMu è fermo», non lo accende per metterlo in pausa), «Ferma» = `stop()`; avvio in
  primo piano negato: «Controlla ora» apre `MainActivity` senza extra, la pausa avvisa con un toast.
  `reportShortcutUsed` solo dopo un dispatch; guardie chiamata/silenzio/«chiedi» intatte, nessun
  bypass, nessun permesso nuovo. Test JVM in `ShortcutPolicyTest`, manifest e testi in
  `scripts/test_shortcuts.py`.
- `PermissionRows.kt`: righe della sezione «Per funzionare bene» (stato, contatore, impostazioni con
  limitazioni dopo una richiesta, chiave `perm_asked`); pura e testata.
- `StatusAnnounce.kt`: testo di stato per TalkBack (Piano N° 62), senza ●/○ iniziale e senza
  orari `[HH:mm:ss]` ovunque; pura e testata (`cleaned`, `heading`, `shouldAnnounce`,
  `shouldAnnounceLiveChange`: il listener dello stato live annuncia e cancella
  l'«Attivo/Fermo» in attesa solo se `LiveStatus.current() != null`; a live azzerato
  solo refresh silenzioso, mai il generico stantio né doppio annuncio live→generico).
  In `MainActivity` l'annuncio pieno con `announceForAccessibility` parte da
  `KEY_STATUS` nel listener delle preferenze o dal listener live con un live nuovo
  presente (mai a live azzerato, vedi sopra), se il testo pulito cambia dall'ultimo
  mostrato o conferma una transizione in attesa: a `KEY_ENABLED` il dettaglio è ancora
  stantio e annunciarlo darebbe un doppio annuncio (prima stantio, poi nuovo). Siccome
  non ogni transizione scrive uno stato nuovo («Ferma» da app/tile no, «Ferma» da
  notifica e il controllo d'avvio di norma sì), a `KEY_ENABLED` si aggiorna la schermata
  e si programma il solo «Attivo/Fermo» dopo 700 ms (`ENABLED_ANNOUNCE_DELAY_MS`),
  cancellato dallo stato nuovo se arriva in tempo e in `onPause`. Apertura e tocco
  Avvia/Ferma non annunciano direttamente, ma l'annuncio dal listener può seguire il tocco.
- Conferma di successo (Piano N° 67), dal 13/12/2026 (ondata 2): sempre attiva, senza opzione.
  A un `AttemptNotice.successSeq` nuovo (base letta in `onResume` prima del listener, solo in
  primo piano) `StatusPanel` mostra accanto allo stato la spunta animata `res/drawable/avd_check.xml`
  (trimPathEnd 0 → 1 in 400 ms, `?attr/colorPrimary`, contentDescription «Musica ripartita»),
  animata solo se `ANIMATOR_DURATION_SCALE` > 0, nascosta dopo 4 s o in `onPause`, nessun annuncio
  TalkBack in più. Vibrazione al tocco di Avvia/Ferma con `performHapticFeedback` (CONFIRM da
  API 30, VIRTUAL_KEY prima, nessun permesso VIBRATE). Tolti la casella «Feedback quando la musica
  parte», la sua nota e l'evidenziazione dello sfondo. Con l'ondata 2 di B (82ae123, eecf44a) sono
  tolti anche `FeedbackPolicy`, `Prefs.successFeedbackEnabled`, `successSeq` e
  `incrementSuccessSeq`: il servizio segnala il successo solo con `AttemptNotice.onSuccess`. Le
  chiavi `success_feedback_enabled` e `success_seq` restano in `Prefs` solo come costanti di
  versioni precedenti, salvate ma ignorate. Descrizione storica della versione con opzione (codice
  non più presente):
- (storico) `FeedbackPolicy.kt`: feedback di successo (Piano N° 67), opt-in
  `success_feedback_enabled` spento di default (casella «Feedback quando la musica parte» in
  «Servizio», con nota «solo con l'app aperta»), solo in primo piano: emissione solo da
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
- `FirstRunPolicy.kt`: prima configurazione (Piano N° 57), carta inline non modale in cima allo
  scroll di `MainActivity` prima dell'introduzione (`gone` di default, header fisso sempre
  raggiungibile, resto della schermata usabile), tre passi app/permessi/avvio con avanzamento
  sempre consentito, «Salta» a ogni passo e «Indietro» dal secondo; dettaglio app scelta o non
  installata con «Scegli app» che scrolla e mette il focus sul menù esistente (la scelta aggiorna
  il dettaglio e torna alla carta senza avanzare), dettaglio permessi col contatore condiviso
  `permissionProgressText` (`PermissionRows.build(currentPermStates())`, testi `perm_progress*`)
  e «Vai a «Per funzionare bene»» che scrolla alla sezione, riepilogo finale con nota sull'uscita
  Bluetooth/cuffie o altoparlante secondo «Avvia la musica su». Decisione da snapshot in
  `onCreate` subito dopo `Prefs(this)`, prima di `setContentView`, dei setup e di
  `ShortcutPublisher.publish` (che scrivono preferenze): chiave `first_run_setup_done` in `Prefs`
  (assente = null, tipo corrotto = true, scrittura con commit sincrono) e
  `hasAnySavedPreference()` su `sp`/`diag`/`devices` non vuoti, file `shortcuts` escluso perché
  i token li genera l'app da sola; true = nascosta, false = mostrata sempre, null senza
  preferenze = mostrata e segnata false (prima installazione; anche un utente vecchio senza
  nessuna preferenza salvata la vede una volta sola), null con preferenze = utente di una
  versione precedente, segnata true in silenzio e mai mostrata. Salto e fine scrivono true e
  nascondono senza toccare altro, con focus sul titolo principale; la fine annuncia a TalkBack,
  il salto mostra invece la snackbar «Annulla» (Piano N° 60) senza annuncio duplicato; «Avvia
  controllo e finisci» usa `startServiceFromUi()` condivisa col toggle dell'header
  (`askNotificationPermission` + `clearSnooze` + avvio, annuncio dal listener di stato, Piano
  N° 62), «Finisci senza avviare» chiude soltanto e a servizio già attivo il primario è «Fatto»
  senza riavvio; passo in `savedInstanceState` col nome dell'enum, titolo intestazione TalkBack
  in `setupHeadings`, `onResume` e cambio di `enabled` aggiornano il dettaglio senza riscrollare;
  pura e testata, guardie in `scripts/test_first_run.py`.
- `SectionCollapsePolicy.kt`: sezioni collassabili (Piano N° 59), tre gruppi indipendenti
  (niente fisarmonica, niente animazione, solo GONE/VISIBLE) con contenitori `gone` di
  default e id interni invariati: «Opzioni avanzate del servizio» dentro «Servizio» dopo
  intervallo completo e «Controlla ora» (spostato dopo i preset; dentro: apri prima, attesa
  rete, feedback con nota, ore di silenzio, «Avvia la musica su», pausa automatica, attesa
  connessione con nota, nota e pulsante scorciatoie), «Risveglio con dispositivo associato»
  (descrizione, avviso non disponibile, controlli; toggle con id `sectionCompanion`) e
  «Diagnostica» (metodo ricordato, registro, azzera; toggle con id `sectionDiag`). Mai
  collassati: header, prima configurazione, introduzione, «App musicale», «Volume»,
  «Dispositivi», «Per funzionare bene», intervallo e «Controlla ora». Toggle `Button` a
  tutta larghezza (minimo 48dp, TextButton, `colorOnSurface`, 18sp grassetto, chevron
  `ic_expand_more`/`ic_expand_less` con `drawableTint`), intestazioni TalkBack in
  `setupHeadings`, descrizione «titolo, sezione espansa/compressa» e annuncio al tocco,
  focus spostato sul toggle prima del GONE se era dentro il contenuto. Stato iniziale con
  precedenza ripristinato (`savedInstanceState`, id stabili espansi, sconosciuti ignorati) >
  salvato > configurazione attiva > collassato; lo stato salvato vince sempre (chiave
  `section_expanded_service_advanced`/`companion`/`diagnostics` in `Prefs`, getter null se
  assente o corrotta, setter con `apply`), scritto SOLO al tocco dell'utente, mai in
  setup/init, per non rompere lo snapshot della prima configurazione (Piano N° 57);
  configurazione attiva: avanzate = apri prima o attesa rete o feedback o avviso di
  ripartenza (Piano N° 39) o ore di silenzio attive o uscita diversa da solo esterni, companion = risveglio attivo, diagnostica mai
  attiva. Espansione forzata di navigazione non persistita (`expandSection(persist = false)`
  prima di scroll/focus nella prima configurazione, mappatura pura app/permessi → nessuna
  sezione perché mai collassate; nota finale che «Avvia la musica su» sta nelle opzioni
  avanzate di «Servizio»), `scrollToChild` accumula `top` risalendo i genitori fino al
  contenuto dello ScrollView dentro `post`. Pura e testata, guardie in
  `scripts/test_collapsible_sections.py`.
- `SnackbarPolicy.kt`: snackbar con annullamento/riprova (Piano N° 60). Aggiornamento del
  13/12/2026: non più «solo quattro casi». Casi attuali: `DEVICE_FORGET`, `QUIET_HOURS_SAVE`,
  `FIRST_RUN_SKIP`, `VOLUME_CHANGE` («Volume al %1$d%%» con «Annulla», solo se il valore è
  cambiato), `SERVICE_STOP` («Controllo fermato» con «Annulla», che riavvia senza togliere le
  pause), `APP_NOT_RESPONDING` («%1$s non risponde» con «Riprova» → controllo subito), più gli
  avvisi senza azione (`INFO_DURATION_MS` 4 s); via `SHORTCUT_REGENERATE_FAILED` e il pulsante
  «Rigenera». Presentazione nella schermata principale con `UiNotices`. Descrizione storica dei
  casi di partenza: «Annulla» su Dimentica/Ripristina in «Dispositivi» (snapshot esatto del profilo
  prima della rimozione, conferma esistente intatta, mai il nome del dispositivo nel testo,
  altoparlante solo scelte del profilo con «Avvia la musica su» intatto, messaggi
  `device_forgotten`/`device_speaker_choices_reset`/`device_restored`), «Annulla» sul salvataggio
  delle ore di silenzio dal dialogo solo se cambiato (snapshot di `prefs.quietHours` subito prima
  di `setQuietHours`, annullamento solo se il corrente è ancora il salvato nuovo, poi
  `setQuietHours(snapshot)` + refresh + `restartIfRunning`, interruttore senza snackbar), «Annulla»
  sul salto della prima configurazione (testo `first_run_skipped_announce` nella snackbar senza
  `announceForAccessibility` duplicato, annullamento con `firstRunSetupDone=false` in commit,
  carta rimostrata allo stesso passo con scroll e focus sul titolo del passo) e «Riprova» sulla
  rigenerazione scorciatoie fallita (ripete `publish(regenerate = true)` solo al tocco, successo
  col Toast `shortcut_regenerated` invariato, `shortcut_regenerate_failed` senza «Riprova più
  tardi»). `SnackbarPolicy` pura e testata (`SnackbarCase`/`SnackbarActionKind`/`SnackbarPlan`
  12 s, `decide(case, changed)` null se invariato, `restoreDevice` assente → rimette ma rifiuta a
  rubrica piena `MAX_DEVICES` senza sfrattare, ricreato di default → sostituisce conservando la
  chiave corrente, già uguale → invariata, modificato → null; `canUndoQuietHours` corrente ==
  salvato nuovo); conflitto con Toast `snackbar_undo_conflict` senza scrivere nulla. Presentazione
  con helper `showActionSnackbar` per attività: `Snackbar.make` su `root`/`devicesRoot`, niente
  CoordinatorLayout, una alla volta, `activeSnackbar` chiusa in `onPause`, colori Material di
  default, nessun annuncio TalkBack aggiuntivo; guardie in `scripts/test_snackbars.py`.
- `AppSearchPolicy.kt` e `AppPickerDialog.kt`: pannello dal basso di scelta app con ricerca e
  sezioni (Piano N° 63, rifatto il 13/12/2026), solo nel pannello condiviso `showAppPicker`
  («Altra app…» in `MainActivity` e pulsante app del profilo in `DevicesActivity`, registrato in
  `openDialogs`); menù principale non modificabile (`inputType="none"`). `AppSearchPolicy` pura e
  testata: `AppPickerEntry(key, label, capabilities)` (capacità Piano N° 42 annotate all'apertura,
  mai cercate), normalizzazione (spazi ridotti, minuscolo `Locale.ROOT`, NFD senza segni Mn),
  filtro a parole in AND come sottostringa dell'etichetta (ricerca vuota = tutte in ordine),
  `mergeKnownAndInstalled` con deduplica per pacchetto ed etichetta canonica delle note installate
  (pacchetto reale), AlwaysMu esclusa, ordine per etichetta normalizzata con spareggio etichetta
  originale e chiave; `sections(entries, query, catalogKeys)`: voci di testa (chiave null = come le
  generali, «App musicale predefinita») in cima senza intestazione, poi «App del catalogo»,
  «Comandabili senza aprirla» (capacità non vuote) e «Altre app» (tre sezioni come l'Excel; la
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
  scelte del profilo, nessuna «Altra app…» per dispositivo; sottotitolo condizionale con le
  capacità dichiarate (Piano N° 42, seconda riga più piccola nella stessa `CheckedTextView`,
  etichette italiane `app_picker_commandable`/`app_capability_*` solo per le capacità presenti).
  Baseline Profile: una sola regola `showAppPicker`, sulla firma nuova. Test JVM in
  `AppSearchPolicyTest`, layout e stringhe in `scripts/test_app_picker.py`.
- `CompatibilityPolicy.kt` (pura e testata) e `CompatibilityActivity.kt` (non esportata,
  parent `MainActivity`): controllo di compatibilità in sola lettura (Piano N° 21, Fase A),
  pulsante «Prova questa app» in «App musicale» sotto le checkbox per-app. Bersaglio congelato
  all'apertura (anche a rotazione via `savedInstanceState`): app selezionata, predefinita
  risolta fresca con etichetta+pacchetto; non risolta/AlwaysMu stessa/selettore = schermata
  esplicativa, controllo disabilitato, nessuna persistenza, mai `@default_music_app` in
  tabella. `MusicController.compatibilityProbe(pkg, optInRicercaVuota, optInNotifica)` riusa
  `commandableEvidence` (Piano N° 42) in sola lettura: righe S N R B K L + Q + U (pagina scelta Piano N° 33) con enum chiusa
  DICHIARATO/NON_DICHIARATO/PRESENTE_ORA/ASSENTE_ORA/NON_VERIFICABILE/PERMESSO_MANCANTE/
  OPT_IN_SPENTO/SEMPRE_POSSIBILE/NON_APPLICABILE e dettagli a codici chiusi, poi permessi
  AlwaysMu (`canLaunchFromBackground`, accesso notifiche solo completa) e contesto «Adesso»
  (chiamata/fase/quiet/snooze, solo informativo, mai salvato); sintesi pura senza punteggi,
  nota fissa Brave (sessione solo scheda audio e pagina scelta che sostituisce l'apertura,
  Piano N° 33, nessuna classificazione generica browser); riga U: nessuna pagina =
  OPT_IN_SPENTO/pagina non impostata, pagina con gestore VIEW dichiarato = DICHIARATO,
  pagina senza gestore = NON_DICHIARATO, query solo se pagina impostata, solo codici
  (mai indirizzo/host), sintesi invariata, codec AMCOMP1 invariato (vecchia senza U si
  legge, versione vecchia ignora U), installazione rilevata/non rilevata da `getPackageInfo` senza affermazioni
  assolute. S: completa+accesso sessioni filtrate sul pacchetto con solo codice di stato,
  completa senza accesso permesso mancante, standard non verificabile mai assente e nessun
  accesso notifiche. N: solo completa, solo opt-in Piano N° 12 acceso e accesso concesso,
  classificazione `NotificationPlayPolicy.pickActionIndex` presente/assente ora senza
  distinguere ambiguo/Pause; opt-in spento = notifiche mai guardate, standard = non
  applicabile. Mai PLAY/PLAY_PAUSE/tasti/PendingIntent/aperture/collegamento MediaBrowser/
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
- `Prefs.kt`, `MusicApp.kt`: impostazioni e catalogo app; la logica nel companion è testata.
- `MainActivity.kt`: interfaccia e permessi. Interfaccia (Piano N° 66): predictive back
  dichiarato nel manifest (`enableOnBackInvokedCallback`, nessuna gestione personalizzata
  dell'indietro); tema `DayNight` col verde `brand` #1DB954 nel tema chiaro e #1ED760 nel
  tema scuro (`values-night/colors.xml`, 13/12/2026; nel chiaro il verde su bianco è ≈ 2,6:1,
  adatto ai pulsanti pieni, non al testo verde) e `colorOnPrimary` nero in entrambi
  (`on_brand`), «Collegato ora» in `colorOnSurface` grassetto (leggibile in chiaro e scuro,
  niente dynamic color né preferenza del tema); margini e titolo da `dimens.xml`
  (`page_padding` 20dp, 48dp da `values-w600dp`; intestazione 16/14dp e titolo 28sp,
  10/8dp e 22sp in `values-land`, stessi valori in `MainActivity` e «Dispositivi»,
  nessun `layout-land` né `configChanges`); insets con tastiera (`ime`) sul fondo
  scorrevole di entrambe le schermate. Header fisso (Piano N° 55, rifatto il 13/12/2026):
  titolo, stato (`statusText`) e sotto la riga dell'ultimo e del prossimo controllo
  (`checkTimesText`, `CheckTimesPolicy`); Avvia/Ferma (`toggleButton`) e «Controlla ora»
  (`checkNowButton`) non sono più nell'header né in «Servizio» ma nella barra fissa in basso
  (`bottomBar`, fuori dallo ScrollView, almeno 48dp), sopra la quale si ancorano le snackbar. Accessibilità (Piano N° 62): titolo e sezioni intestazioni
  TalkBack (`setupHeadings`, anche «Giorni» nel dialogo ore di silenzio), `labelFor` su
  intervallo/pausa automatica/attesa, descrizione su slider volume e chip preset, figli
  delle righe permessi/dispositivi fuori dall'albero (descrizione sul genitore), regioni
  live polite per fascia invalida e avviso «chiedi» senza notifiche, bersagli di almeno
  48dp (pulsanti, slider, interruttore dispositivo, chip via `chipMinHeight`, campi
  numerici anche larghi 64/56dp) (il pulsante «Imposta» dell'intervallo e il focus riportato su
  di lui non esistono più dalla #58);
  controlli sui layout in `scripts/test_accessibility.py`. `BootReceiver.kt`: riavvio dopo
  il boot o un aggiornamento, col motivo; avvia prima il servizio, poi ripristina il risveglio companion (ogni eccezione solo registrata); dopo un aggiornamento ripubblica le scorciatoie (Piano N° 64), così le ritirate fissate sulla Home si disattivano anche senza aprire l'app.
- `app/src/main/baseline-prof.txt`: Baseline Profile manuale (Piano N° 65), elenco curato
  a mano di 30–60 regole HRF (solo classi `com/alwaysmu/app`, niente wildcard, niente
  `MediaListenerService` o classi di flavor: vale per entrambi) sul percorso d'avvio
  (`MainActivity.onCreate`/`onResume`, `Prefs`, policy di prima configurazione/intervallo/
  ore di silenzio/sezioni/permessi, `MusicController`, `ShortcutPublisher`, `R` e classi
  interne; `DevicesActivity` e dialogo scelta app solo post-avvio). Limiti onesti: è
  manuale e **non misurato** (nessuna generazione da Macrobenchmark su telefono), quindi
  il beneficio è presunto, non dimostrato; è **inerte sugli APK debug distribuiti** finora
  (il profilo viene impacchettato in `assets/dexopt/baseline.prof`/`.profm` solo nelle
  build release) e diventerà efficace solo con una futura distribuzione release, che è
  una decisione di Lorenzo. `androidx.profileinstaller:profileinstaller:1.3.1` è dichiarato
  esplicito in `app/build.gradle.kts` alla stessa versione già transitiva via appcompat
  (nessun aggiornamento; il `ProfileInstallReceiver` è già in
  `scripts/componenti-esportati.json` per entrambi i flavor, protetto da
  `android.permission.DUMP`). Guardie in `scripts/test_baseline_profile.py` (sintassi HRF,
  flag H/S/P, duplicati, tetto righe, classi e metodi esistenti nei sorgenti; senza la
  guardia sullo step CI, rimossa per il fix CI). Lo step CI di packaging release
  (assembla le release di entrambi i flavor e verifica che gli APK contengano
  `assets/dexopt/baseline.prof` e `baseline.profm` non vuoti) è presente solo in locale,
  non nel `.github/workflows/test.yml` remoto, per il 403 sul permesso workflows del
  connettore: il packaging di `baseline.prof`/`baseline.profm` non è verificato in CI
  finché Lorenzo non applica lo step manualmente o non concede il permesso workflows
  alla GitHub App, poi step e guardia vanno reintrodotti insieme.

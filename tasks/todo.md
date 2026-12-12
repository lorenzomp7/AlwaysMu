# AlwaysMu backlog

## Phase 1 — Critical and release safety

- [ ] #2 Screen-off session pause recognition is committed as `147eb09`; implementation and regression tests cover session pauses with screen on/off and stream pauses with screen off. Calls, disallowed outputs, service-issued pauses, active/starting playback, and recent output events remain guarded. Gradle verification is blocked until Android SDK setup can reach `dl.google.com`.
- [ ] #68 Scanner and push/PR workflow are committed as `7e895aa`; focused scanner tests and all script tests pass. The security settings page/API is inaccessible, and `windows/usageai/sanifica.py` is absent locally and in accessible GitHub search, so settings and additional signatures remain unverified.
- [ ] #34 Updated and committed the three stale “30 seconds” descriptions as `9a2a5f7 [skip ci]`; PR #1 is open against `main` and unmerged. `git diff --check` passes; Android manifest build remains blocked by SDK setup.

## Phase 2 — Reliability and output timing

- [ ] #20 Persistent retry backoff is committed as `365e3b7` on `lmainetti002-literate-guide` (1/2/5/15/30 min, reset on success/connection, one notification after repeated failure); diff review and XML parsing pass. Gradle tests remain blocked by Android SDK setup.
- [ ] #18 Avoid holding wake lock and polling while no allowed output is connected or while snoozed.
- [ ] #11 Apply per-device volume after routing stabilizes; stop enforcement when the user changes it.
- [ ] #19 CompanionDeviceManager wake-up for associated devices when supported.
- [ ] #52 Per-app initial timing within the attempt command budget.
- [ ] #17 Adapt connection grace from measured connection-to-first-note data.

## Phase 3 — Playback state and command methods

- [ ] #14 Standard flavor AudioPlaybackCallback filtering for media/game usage.
- [ ] #15 Complete flavor event-driven media-session callbacks.
- [ ] #41 Handle session STATE_ERROR without repeated launches.
- [ ] #27 Optional Spotify playback broadcasts in standard flavor.
- [ ] #51 Recover notification MediaSession token.
- [ ] #12 Notification Play fallback.
- [ ] #22 Compare resumed track and position.

## Phase 4 — App compatibility and offline behavior

- [ ] #42 Discover commandable apps and default music app.
- [ ] #54 Fill manifest compatibility table from audited APK data.
- [ ] #21 App/method compatibility trial and results table.
- [ ] #33 Browser-specific URL fallback.
- [x] #26 Network-aware retry suppression and reconnect handling. Implementato (NetworkPolicy pura e testata, opt-in network_aware_retry default spento, blocco solo OFFLINE, ricontrollo OFFLINE->ONLINE); verificato in CI: workflow Test run 48896530799 SUCCESS su main_muse (a4803b7), unit test standard+completa e script test verdi; PR bozza #21 aperta per la CI, nessun merge, main invariato.
- [ ] #13 Opt-in play-from-search when no queue exists. Implementato (ricerca vuota, opt-in per app play_from_search_pkgs default spento, ultima risorsa dopo apertura e PLAY, una per tentativo); verificato in CI: workflow Test run 48898569677 SUCCESS su main_muse (1fc6c1d), unit test standard+completa e script test verdi; resta solo la prova sul telefono (colonna «Ricerca vuota» in docs/compatibilita.md): spuntare dopo quella.

## Phase 5 — Per-device behavior

- [ ] #24 Remember open-app-first for call-like audio per output. Implementato (scelta manuale tri-stato per dispositivo in «Dispositivi»: come le impostazioni generali, sì o no, anche per l'altoparlante; codec AMDEV2 scritto solo se almeno una scelta è impostata, altrimenti AMDEV1; nessun auto-apprendimento); verificato in CI: workflow Test run 48900666220 SUCCESS su main_muse (595252e), unit test standard+completa e script test verdi; resta solo la prova sul telefono (dialogo «Dispositivi»): spuntare dopo quella. PR bozza #21 aperta per la CI, nessun merge, main invariato.
- [ ] #25 Ask-on-connect notification mode per output. Implementato (opt-in per dispositivo in «Dispositivi», spento di default, solo uscite esterne; codec AMDEV3 scritto solo se almeno un ask non-altoparlante è acceso, altrimenti AMDEV2 se open, altrimenti AMDEV1; episodio armato solo a connessione vera, domanda al primo controllo che avvierebbe dopo tutti i guard, timeout 120 s = «Non ora» finché collegato, notifiche disattivate fail-closed); verifica Gradle in CI in attesa, prova sul telefono da fare.
- [ ] #29 Per-output maximum volume. Implementato in locale impilato su #25 (tetto opt-in per dispositivo in «Dispositivi», anche altoparlante, default nessun tetto; volume applicato min(scelto, tetto), a ogni controllo esistente abbassa il corrente sopra il tetto anche manuale e mai alza, solo ALLOW fuori chiamata/squillo, attivo in snooze come «mantieni», nessun polling nuovo; codec AMDEV4 scritto solo se un profilo scritto ha un tetto, altrimenti AMDEV3/AMDEV2/AMDEV1 byte-identici); verifica Gradle in CI in attesa, prova sul telefono da fare.
- [ ] #28 Optional gradual volume increase.
- [ ] #30 Restore/learn volume on disconnect.
- [ ] #43 Optional nudge for absolute-volume devices.
- [ ] #31 Per-device EQ, only if supported on target devices.
- [ ] #53 Call-stream volume for call-like playback; never alter real calls/ringing.

## Phase 6 — Launch behavior and platform UX

- [ ] #23 Authorized background-start PendingIntent for Android 14+.
- [ ] #38 Opt-in keyguard launch bridge; preserve authentication.
- [ ] #39 Notification fallback when background launch is blocked.
- [ ] #40 Optional Home return after playback succeeds.
- [ ] #16 Quiet hours by weekday/time. Implementato in locale impilato su ded8f7e (#29) (una fascia opt-in default spenta 23:00–07:00 tutti i giorni, [inizio,fine), notturna con giorni dell'inizio, dialogo non salvabile se inizio=fine o nessun giorno, prefs corrotte fail-open; nessun bypass Controlla ora/Riprendi/Avvia #25, domanda mai presentata nella fascia con ARMED/DECLINED conservati e consenso che parte a fine fascia, musica in riproduzione mai fermata, pausa dopo la perdita attiva, tetto #29 applicato solo ai controlli/eventi nella fascia (nessun polling lì: volume alzato a mano sopra il tetto fino al prossimo controllo o a fine fascia), «mantieni volume» sospeso, pausa automatica soppressa e pause manuali possibili, tentativo a cavallo annullato al primo passo; allarme inesatto RTC_WAKEUP alla prossima transizione senza permesso exact (alla consegna stato azzerato: orologio indietro + TIME_CHANGED riprogramma la stessa transizione), nessun controllo periodico né wake lock nella fascia salvo lavoro in corso, registro QUIET START|END solo ai flip osservati, primo controllo dell'istanza senza riga); verifica Gradle in CI in attesa, prova sul telefono da fare.
- [ ] #32 Quick Settings tile. Implementato in locale impilato su 7049fe5 (tile non attivo TOGGLEABLE_TILE, tocco come Avvia/Ferma anche a telefono bloccato: da spento clearSnooze + avvio USER con fallback apertura app se avvio in primo piano negato e nessuno stato ottimistico, da acceso ferma anche in pausa/silenzio; facce spento/attivo/pausa a tempo/pausa fino alla connessione/silenzio con priorità pausa > silenzio, pausa a tempo scaduta o di altro boot ignorata e pausa fino alla connessione anche di altro boot (sopravvive al riavvio) che vince sul silenzio, sottotitolo API 29 e descrizione di stato API 30 con ora di fine, pressione lunga QS_TILE_PREFERENCES su MainActivity; TilePolicy pura e testata, ascolto preferenze solo mentre il pannello è visibile); verifica Gradle in CI in attesa, prova sul telefono da fare.
- [ ] #64 Launcher shortcuts.
- [ ] #44 Evaluate accessibility fallback; no implementation until reviewed.

## Phase 7 — Interface, accessibility, and performance

- [ ] #61 Italian UI writing rules and string rewrite. Parziale in locale (subset scrittura UI: docs/scrittura-ui.md con regole descrittive dalle convenzioni maggioritarie e audit delle incongruenze classificato decisione di Lorenzo / debito hardcoded, nessuna riscrittura soggettiva; micro-correzioni in strings.xml: «chiuso» in open_app_first, «a ogni controllo» in enforce_volume e device_enforce, con le 3 citazioni allineate «a ogni controllo» in AGENTS.md, README.md (anche la prosa «viene reimpostato a ogni controllo») e commento in VolumeOverridePolicy.kt; scripts/test_strings.py con guardie non ambigue — niente ... né virgolette dritte nei valori, placeholder posizionali validi, niente spazi iniziali/finali/doppi, intervalli con lineetta, unità spaziate e percentuale attaccata, allowlist decrescente dei 4 setStatus hardcoded; nessun layout, Kotlin solo commento-citazione); verifica Gradle in CI in attesa, decisioni di Lorenzo e spostamento dei testi hardcoded restano aperti: spuntare dopo quelli.
- [ ] #55 Fixed top status and primary action.
- [ ] #57 First-run setup.
- [x] #58 Interval presets and stepper. Implementato (IntervalPolicy pura e testata, chip e stepper in MainActivity); verificato in CI: workflow Test run 48889908293 SUCCESS su main_muse (acfbdef, parent="" su ThemeOverlay.AlwaysMu.IntervalChip), unit test standard+completa e script test verdi; PR bozza #21 riaperta in bozza per la CI, nessun merge, main invariato.
- [ ] #59 Collapsible advanced options.
- [ ] #60 Undo/retry snackbars.
- [ ] #63 Searchable app picker.
- [ ] #62 TalkBack/accessibility and large-text checks. Implementato in locale impilato su f3d6deb (titolo e sezioni intestazioni TalkBack con setupHeadings che assorbe «Dispositivi»/«Per funzionare bene», «Giorni» intestazione nel dialogo ore di silenzio; labelFor intervallo/pausa automatica/attesa, descrizione slider volume senza labelFor e chip preset «Controllo ogni …», figli righe permessi/dispositivi fuori dall'albero accessibile, etichetta volume dispositivo disabilitata col suo slider; StatusAnnounce pura e testata che toglie ●/○ iniziale e [HH:mm:ss] ovunque (cleaned/heading/shouldAnnounce), annuncio pieno solo da KEY_STATUS nel listener preferenze se il testo pulito cambia o conferma la transizione, a KEY_ENABLED solo «Attivo/Fermo» dopo 700 ms se non arriva uno stato nuovo che lo cancelli («Ferma» da app/tile non scrive stato, «Ferma» da notifica e controllo d'avvio di norma sì; niente dettaglio stantio, e uno stato dopo i 700 ms fa seguire l'annuncio pieno col dettaglio nuovo), apertura e tocco Avvia/Ferma senza annuncio diretto ma annuncio dal listener anche dopo il tocco; regioni live polite fascia invalida e avviso «chiedi» senza notifiche; bersagli ≥48dp pulsanti main/permessi/dialogo dispositivo, 3 slider, interruttore dispositivo, chip via chipMinHeight, campi numerici 48dp e larghi 64/56dp; focus sul pulsante «Imposta» dopo la tastiera anche da editor; scripts/test_accessibility.py su bersagli/chip/labelFor/niente maxLines-ellipsize/textSize in dp/intestazioni/regioni live/annuncio stato senza dettaglio stantio); verifica Gradle in CI in attesa, prova TalkBack e testo grande sul telefono da fare: spuntare dopo quelle.
- [ ] #66 Predictive back, dark theme, and landscape layout. Implementato in locale nello stack (predictive back nel manifest senza gestione personalizzata dell'indietro; `colorOnPrimary` nero sul verde invariato e «Collegato ora» in `colorOnSurface` grassetto per il tema scuro; dimens landscape/`w600dp` per intestazione, margini e titolo di entrambe le schermate, insets tastiera); restano la CI e la prova sul telefono (gesto indietro, tema scuro, rotazione e tastiera): spuntare dopo quelle.
- [ ] #67 Subtle success animation/haptics.
- [ ] #65 Baseline Profile after UI stabilization.

## Checkpoints

- [ ] A: #2 regression test fails before the code fix, then both relevant flavor test suites pass.
- [ ] B: Reliability slices pass focused tests before the next dependent slice starts.
- [ ] C: Playback and compatibility contracts are reviewed before dependent implementations.
- [ ] D: Android launch and audio-routing behavior is verified on-device where JVM tests cannot prove it.
- [ ] E: Both flavors pass tests/build and device acceptance checks before any release branch is advanced.

# AlwaysMu

App Android (Kotlin, minSdk 26, targetSdk 35) che a intervalli regolari controlla
se c'è musica e, se manca, avvia l'app scelta, preme play e imposta il volume.
Lavora su `main_claude` salvo indicazione diversa: ogni push su `main_claude` o
`main` compila gli APK e **pubblica una release GitHub**.

## Struttura (`app/src/main/java/com/alwaysmu/app/`)

- `MusicWatchdogService.kt`: servizio in primo piano, controllo periodico, tentativi di avvio.
- `MusicController.kt`: rilevamento musica, volume, comandi play, apertura app (API Android).
- `PlaybackUsagePolicy.kt`: usage dei player attivi (solo standard, `getActivePlaybackConfigurations`,
  che riporta anche i player in pausa o fermi): servono solo ad attribuire a media o giochi l'audio che
  suona davvero (`isMediaOrGameAudio`, solo con `isMusicActive`); con la fase STOPPED non bloccano mai
  l'avvio, non annullano un tentativo e non fermano `probeStream`; pura e testata.
- `SpotifyBroadcastPolicy.kt`: broadcast `playbackstatechanged` di Spotify (solo standard, ricevitore
  esportato registrato dal servizio): vale «suona» solo entro 60 s dall'ultimo `playing=true`, col
  flusso musica attivo e con Spotify installato, altrimenti lo stato scade; serve solo ad attribuire
  l'audio locale a Spotify, mai a bloccare un avvio né ad anticipare il controllo; residuo Piano
  N° 27: anche `metadatachanged`, solo extra `track` sanificato e troncato a 80 caratteri
  (`FreeTextPolicy`), titolo solo in memoria nel controller e solo nello stato live
  «Spotify: <titolo>» (`LiveStatus`) finché il segnale di riproduzione è valido (mai artista/album,
  mai nel generico persistito `prefs.lastStatus`, nella notifica, nel registro o in log Android;
  in pausa il titolo resta in memoria per la ripresa, a «Ferma»/servizio distrutto si azzera);
  broadcast ignorati a controllo fermo, sticky alla registrazione interrogati per singola
  azione (`ContextCompat.registerReceiver(this, null, IntentFilter(azione),
  ContextCompat.RECEIVER_EXPORTED)` per `playbackstatechanged` e `metadatachanged`: la
  registrazione col filtro a due azioni restituisce un solo Intent sticky, o stato o
  titolo, mai entrambi; anche l'interrogazione sticky vuole il flag, la forma nuda senza
  flag con targetSdk 35 su azioni non di sistema rischia `SecurityException` su Android
  14+) che seminano stato/dedup e titolo senza riga; nel registro righe `SPOT` con codice chiuso PLAY|PAUSE ai cambi di stato, al massimo
  una ogni 30 s e solo a controllo attivo contro gli spam da broadcast falsi; suggerimento
  «Device Broadcast Status» in «App musicale» visibile solo nello standard; pura e testata,
  guardie in `scripts/test_spotify_broadcast.py` e `scripts/test_free_text_status.py`.
- `FreeTextPolicy.kt`, `LiveStatus.kt`: testo libero da un'altra app (messaggio d'errore N° 41,
  titolo Spotify N° 27) solo per lo stato live in memoria: sanificato (via controlli, zero-width,
  bidi, caratteri tag e selettori di variazione; spazi compattati; scansione dell'ingresso al
  massimo 4096 punti di codice) e troncato per punti di codice con «…», mai nel registro
  condivisibile. `StatusText(live, persisted)`: `setStatus` è l'unico punto che scrive lo stato e
  separa le versioni — live col testo libero solo in `LiveStatus` (mostrato in `MainActivity` a
  controllo attivo, listener registrato in onResume/onPause, annuncio TalkBack come da
  `KEY_STATUS` senza doppio annuncio solo con un live nuovo presente: a live azzerato
  (stato generico, «Ferma» da app/notifica, clear in onCreate/onDestroy) solo refresh
  silenzioso senza cancellare l'«Attivo/Fermo» in attesa, il generico fresco lo annuncia
  `KEY_STATUS` o resta l'heading ritardato N° 62), generico senza testo libero in
  `prefs.lastStatus` e nella notifica; stato generico, «Ferma» e distruzione azzerano il
  live; pure e testate, guardie in
  `scripts/test_free_text_status.py`.
- `NotificationSessionRegistry.kt`: sessioni multimediali recuperate dalle notifiche (solo completa,
  `MediaListenerService`): token per chiave della notifica, aggiunti, tolti e sostituiti in blocco,
  aggiunti alle sessioni attive in `MusicController`; pura e testata.
- `NotificationPlayPolicy.kt`: Play dalla notifica multimediale (Piano N° 12, solo completa
  con opt-in per app `notification_play_pkgs` spento di default, stessa chiave app di
  PLAY_PAUSE/ricerca vuota, mai `@default_music_app`, corrotto = spento): metodo separato
  N (`PlayMethod.NOTIFICATION`/`StartMethod.NOTIFICATION`), ordine completa SNRBKL e
  standard SRBKL invariato (preferito N salvato ignorato nella standard, statistiche N
  conservate nel codec AMMETH1 invariato, UI nascosta nella standard); classificazione
  pura fail-closed dei soli pulsanti delle notifiche multimediali dell'app scelta
  (filtro pacchetto esatto prima dei pulsanti in `MusicController`, mai titolo/testo
  della notifica né content/delete/fullScreenIntent): titolo Play esatto da whitelist
  multilingue normalizzata o titolo vuoto con icona Play, esattamente un candidato con
  PendingIntent creato dalla stessa app e senza RemoteInput, un Pause riconosciuto in
  qualsiasi notifica multimediale dell'app blocca tutto; snapshot solo da
  `MediaListenerService.activeNotificationsSnapshot` (istanza WeakReference, guard
  `HAS_MEDIA_LISTENER`, nessun trigger da notifica né polling), ri-scansione subito
  prima di `PendingIntent.send()` senza fill-in; fail-closed sulle eccezioni
  (qualsiasi `Exception` nella mappatura = lista vuota, qualsiasi eccezione
  all'invio = false) e guardia finale dopo la ri-classificazione, immediatamente
  prima dell'invio (`!isInCall()` e fase STOPPED nel controller; nel servizio
  guardia fresca attivo/fuori silenzio/opt-in ancora acceso, budget e CMD N già
  registrati accettabili); tetto separato 1 che non consuma i
  2 PLAY normali (massimo 7 comandi solo con N usato con opt-in completa, altrimenti 6;
  PLAY_PAUSE di riserva anche dopo il solo N, mai Play dalla notifica per il PLAY_PAUSE),
  passo dopo il primo PLAY fallito prima di ripresa/apertura se N precede L nel piano
  (verifica 4 s, nessuna scansione preliminare ridondante nel passo: disponibilità
  verificata da `sendPlay`), post-apertura N evitato se già usato, budget e CMD N prima dell'invio;
  mai titolo/icona in registro, stato, notifica o log Android (solo conteggio a fine
  tentativo); pura e testata, guardie in `scripts/test_notification_play.py`.
- `VolumeMath.kt`: conversione percentuale ↔ indice volume e `cappedPercent` (min scelto/tetto,
  Piano N° 29), pura e testata.
- `IntervalPolicy.kt`: preset dell'intervallo di controllo (chip) e stepper −/+ verso il preset più vicino, limiti da `Prefs` (`const val`); pura e testata.
- `OutputPolicy.kt`: uscita audio (Bluetooth, cablata, modalità auto/Android Auto, altoparlante), quando avviare o mettere in pausa, sorveglianza di 20 s dopo la perdita di cuffie o auto; pura e testata.
- `SnoozePolicy.kt`, `PauseDetector.kt`: pausa temporanea dalla notifica (15 min, 1 h, fino alla connessione) e riconoscimento della pausa dell'utente con pausa automatica (nella completa dalla sessione seguita; il flusso audio solo dopo un avvio di AlwaysMu o una ripartenza da sola dopo la connessione, `PauseArming`, con la prima fermata entro 15 s dall'avvio con un comando; una pausa dell'utente durante una pausa a tempo la allunga); allarme di fine pausa a tempo (Piano N° 18 residuo: `alarmAtMs` = scadenza elapsedRealtime, null se «fino alla connessione», scaduta o stantia oltre il massimo; `shouldRearm` con sentinella `ALARM_UNKNOWN_MS` come `QuietHoursPolicy`, `isAlarmArmed` solo alla scadenza attiva; nel servizio armamento idempotente unico punto `syncSnoozeAlarm` — pausa manuale, conferma automatica, «Riprendi», «fino alla connessione», fine pausa alla connessione (pausa manuale rimasta: allarme intatto), avvio del servizio con pausa valida dello stesso boot, ogni controllo con scarto stantia/altro boot — allarme inesatto `setAndAllowWhileIdle` ELAPSED_REALTIME_WAKEUP alla scadenza, PendingIntent al servizio `ACTION_SNOOZE_END` motivo RESTART request code 10 (quiet = 9), `FLAG_IMMUTABLE`, nessun permesso di allarme esatto, cancellato a «Ferma»/`onDestroy` e alla consegna a controllo fermo senza riaccenderlo; consegna = solo risveglio, controllo fresco con tutte le guardie e priorità invariata (chiamata > pausa dopo la perdita > pausa temporanea > silenzio > errore di sessione/conferma > uscita, attesa all'avvio, rete, domanda; nessun bypass quiet/chiamata/«chiedi»), se la pausa si è allungata il controllo riarma alla nuova scadenza e non avvia; formato preferenze invariato, nessuna chiave nuova; ritardo Doze possibile, mai anticipo sulla scadenza); pure e testate, guardie in `scripts/test_snooze_alarm.py`.
- `ConnectGrace.kt`: finestra di tolleranza dopo la connessione di cuffie o auto (0–30 s, almeno 10 s con le app che riprendono da sole), filtro dei doppioni di connessione (3 s), ingresso in modalità auto come connessione, ricollegamento entro 5 s che non toglie la pausa (`AddedOutput`), avvio del servizio entro 5 min dal boot con un'uscita esterna come connessione di avvio (non azzera il backoff); una connessione vera azzera il backoff delle aperture; pura e testata.
- `SessionCheckPolicy.kt`, `SessionErrorPolicy.kt` (completa, sessione dell'app scelta): solo ERROR e
  il cambio della sessione o dell'app seguita anticipano il controllo (STOPPED, NONE, pausa e PLAYING
  seguono l'intervallo); ERROR annulla il tentativo in corso e blocca i nuovi avvii al massimo 3 min da
  quando è visto (`errorSince`, solo in memoria), poi tentativi normali col backoff; residuo Piano
  N° 41: `errorMessage` letto solo dalla sessione dell'app scelta (callback della sessione seguita e
  `MusicController.selectedSessionErrorMessage`), sanificato e troncato a 120 caratteri
  (`FreeTextPolicy`, via controlli/bidi/tag, spazi compattati) solo per lo stato live in memoria
  «<app>: <messaggio>» (`LiveStatus`; generico persistito e notifica «<app>: errore dell'app»,
  come senza messaggio), mai nel registro né in log Android: nel registro una sola riga `ERR` per
  episodio con codice chiuso MSG|NONE e ms del blocco, unico punto `updateSessionError` (callback
  e controllo, dedup sulla transizione di `errorSince`); pure e testate, guardie in
  `scripts/test_session_error.py` e `scripts/test_free_text_status.py`.
- `ConnectionTimingPolicy.kt`: apprendimento della finestra di connessione per app dalle ultime 3–5 ripartenze autonome tempestive, percentile 80° con margine di 1 s e tetto di 30 s; misura esclusa se la sessione identifica un'altra app o il pacchetto non è noto, senza allargare la soglia di armamento della pausa; attesa scelta dall'utente come minimo, app non auto-riprendenti invariate; pura e testata.
- `DeviceProfiles.kt`: profili per dispositivo (Piano N° 10). Chiave tipo B/W/C/S + nome + ultimi
  2 byte dell'indirizzo; formato AMDEV1/AMDEV2/AMDEV3/AMDEV4/AMDEV5/AMDEV6/AMDEV7 nel file `alwaysmu_devices` (chiave
  `device_profiles`, escluso dal backup, al massimo 20 dispositivi e nomi di 40 caratteri); uscita attiva
  (instradata, poi ultima collegata); regola «per dispositivo, altrimenti globale»; `DEVICE_OFF`;
  l'altoparlante attivo = «Avvia la musica su»; «apri l'app prima» scelta manuale tri-stato per profilo
  (Piano N° 24: null = generali, sì, no; anche altoparlante; nessun auto-apprendimento), scritta in
  AMDEV2 solo se almeno un profilo la imposta; «chiedi alla connessione» opt-in per profilo (Piano N° 25:
  spento di default, solo uscite esterne, mai altoparlante), scritta in AMDEV3 (`ask` 0/1 dopo `open`)
  solo se almeno un profilo non altoparlante la accende (il solo altoparlante con ask acceso resta
  AMDEV2/AMDEV1 secondo `open`; in lettura un ask 1 sull'altoparlante si normalizza a spento),
  altrimenti AMDEV2/AMDEV1 come prima; tetto al volume opt-in per profilo (Piano N° 29:
  `maxVolumePercent` null = nessun tetto, indipendente dal volume proprio, anche altoparlante;
  `resolve` espone il volume già min(scelto, tetto) e `capsVolume` solo con `ALLOW` fuori
  chiamata/squillo, mai DEVICE_OFF/WAIT/HOLD, attivo anche in snooze come «mantieni»: in pausa
  a tempo è l'eccezione periodica al Piano N° 18 (`capPollNeeded`, cadenza pianificata attuale
  e wake lock tenuto, così un volume alzato a mano sopra il tetto si abbassa anche a schermo
  spento; nelle ore di silenzio solo ai controlli da eventi, come prima), scritto in AMDEV4 (`max` `-`/0–100 dopo `ask`) solo se almeno un profilo
  scritto ha un tetto, altrimenti AMDEV3/AMDEV2/AMDEV1 byte-identici; «salva il volume
  cambiato a mano» opt-in per profilo (Piano N° 11: `saveManualVolume` spento di default,
  solo uscite esterne, mai altoparlante, indipendente dal volume proprio), scritto in
  AMDEV5 (`save` 0/1 dopo `max`) solo se almeno un profilo scritto non altoparlante lo
  accende, altrimenti formati precedenti byte-identici; volume alla disconnessione
  tri-stato per profilo (Piano N° 30: `disconnectVolumeMode` LEAVE di default, RESTORE,
  LEARN, solo uscite esterne, mai altoparlante, indipendente dal volume proprio), scritto
  in AMDEV6 (`disc` 0/1/2 dopo `save`) solo se almeno un profilo scritto non altoparlante
  lo usa, altrimenti formati precedenti byte-identici (in lettura un disc 1/2
  sull'altoparlante si normalizza a LEAVE, fuori da 0–2 scarta la riga); «ri-sincronizza
  il volume alla connessione» opt-in stretto per profilo (Piano N° 43: `volumeNudge`
  spento di default, solo Bluetooth, nessuna rilevazione automatica, indipendente dal
  volume proprio), scritto in AMDEV7 (`nudge` 0/1 dopo `disc`) solo se almeno un profilo
  scritto Bluetooth lo accende, altrimenti formati precedenti byte-identici (in lettura
  un nudge 1 su non Bluetooth si normalizza a spento, fuori da 0/1 scarta la riga;
  downgrade: una versione vecchia non legge AMDEV2/AMDEV3/AMDEV4/AMDEV5/AMDEV6/AMDEV7,
  rubrica vuota e sovrascritta alla prima scrittura); pura e testata.
- `AskOnConnectPolicy.kt`: «chiedi alla connessione» (Piano N° 25): episodio solo in memoria armato
  solo a una connessione vera del dispositivo attivo (`AddedOutput.CONNECT`, ingresso in modalità auto solo se riapre la
  finestra, `startupConnect` al boot; mai blip, doppione, companion o dispositivo disattivato); un
  secondo dispositivo che si collega mentre un altro è attivo non tocca mai l'episodio corrente
  (ARMED/PRESENTED/DECLINED): con l'opt-in acceso la domanda resta in attesa in memoria e si arma
  quando diventa attivo, prima del primo avvio su di lui, anche se l'instradamento ci arriva senza
  una nuova connessione (durante un lampo del precedente l'attesa resta finché quello si chiude),
  senza opt-in si ignora e l'opt-in spento vince sempre (connessione, attivazione, episodio in corso:
  spegnerlo in «Dispositivi» risveglia con `ACTION_CHECK_NOW` e il controllo chiude subito
  l'episodio), domanda presentata al primo controllo che altrimenti avvierebbe (dopo
  finestra, chiamata, pausa, errore di sessione, attesa all'avvio e rete; STARTING rimanda, la musica
  partita da sola chiude); «Avvia» chiude e ricontrolla, «Non ora»/swipe/timeout 120 s sopprimono gli
  avvii finché il dispositivo resta collegato (uscite: «Riprendi», scollegamento vero, opzione spenta,
  musica a mano); uno scollegamento breve (rimozione/noisy, ricollegamento entro 5 s `RECONNECT_BLIP`)
  conserva episodio, notifica e scadenza originale senza avviare sull'uscita di ripiego, anche dopo un
  «Non ora» (oltre la finestra chiude e ricontrolla; CPU sveglia durante il lampo); audio spostato su
  altoparlante/altro già collegato senza evento recente (cambio instradamento visto in `refreshOutput`)
  chiude subito l'episodio e ricontrolla; notifiche o canale disattivati = fail-closed; mai il nome del dispositivo, solo
  tipo d'uscita e app; pura e testata. Notifica sul canale `ask_on_connect` (id 3), azioni
  `ACTION_ASK_PLAY`/`ACTION_ASK_SKIP` con id episodio, `deleteIntent` = «Non ora».
- `DeviceRows.kt` e `DevicesActivity.kt` (non esportata): schermata «Dispositivi», l'unico posto dove
  compaiono i nomi dei dispositivi (righe con l'altoparlante sempre primo, app, «apri l'app prima»,
  volume «solo all'avvio / sempre», nota di sorveglianza e «salva il volume cambiato a
  mano» (Piano N° 11, nascosti per l'altoparlante; avviso volume fisso se il dispositivo
  collegato ora lo è), volume alla disconnessione tri-stato «lascia com'è / ripristina /
  salva come mio» dopo «salva a mano» (Piano N° 30, nascosto per l'altoparlante, nota coi
  limiti: ripristino solo tornando all'uscita precedente, solo col volume ancora imposto
  da AlwaysMu e solo abbassandolo), interruttore «Ri-sincronizza il volume alla
  connessione» solo Bluetooth vicino a «salva a mano» e volume alla disconnessione
  (Piano N° 43, nascosto per altoparlante/cablato/auto, nota col breve calo udibile e
  «accendilo solo se suona a un volume diverso da quello mostrato», summary e undo
  Snackbar allineati), tetto al volume anche per l'altoparlante (Piano N° 29), attesa, «chiedi alla connessione» nascosta per l'altoparlante come l'attesa con avviso se le
  notifiche sono disattivate o il canale `ask_on_connect` ha importanza NONE, interruttore attivo
  sì/no; per l'altoparlante è «Avvia la musica su»);
  `DeviceRows` pura e testata.
- `WakePolicy.kt`: quando tenere il wake lock (rilasciato in attesa di cuffie o auto, con la pausa
  «fino alla connessione», in attesa di risposta a «chiedi alla connessione» o dopo un «Non ora»
  (`askHold`), nelle ore di silenzio (`quietHold`, Piano N° 16) e con la pausa a tempo il cui
  allarme di fine pausa è armato (`timedSnoozeHold`, Piano N° 18; il servizio lo passa solo
  senza tetto al volume attivo sul dispositivo), salvo lavoro in corso — tentativo, sorveglianza
  dopo una perdita, conferma di pausa, chiamata; senza allarme armato la pausa a tempo lo tiene
  come prima); pura e testata.
- `IdleCheckPolicy.kt`: prossimo controllo a riposo: nessuno nelle ore di silenzio (`quietHold`,
  Piano N° 16, priorità massima anche su tetto e chiamata: risveglia l'allarme di fine fascia),
  con la pausa «fino alla connessione» o con `askHold` (Piano N° 25; lo risveglia l'evento di
  sistema: connessione, risposta, scollegamento, scadenza) e con la pausa a tempo con allarme
  armato (`timedSnoozeAlarmArmed`, Piano N° 18: risveglia l'allarme alla scadenza); eccezioni
  periodiche in pausa a tempo alla cadenza pianificata attuale (ogni intervallo, l'ultimo alla
  scadenza: `SnoozePolicy.nextCheckDelayMs`): tetto al volume attivo sul dispositivo
  (`capPollNeeded`, Piano N° 29) e chiamata sotto Android 12 senza listener
  (`callRequiresPolling`); senza allarme armato la pausa a tempo segue la cadenza pianificata
  come prima, controllo lento (60 s) in attesa d'uscita o con `DEVICE_OFF`; pura e testata.
- `VolumeOverridePolicy.kt`: scelta «solo all'avvio / sempre» (`enforce_volume`, chiave
  invariata; del profilo solo col suo volume): «sempre» impone il volume a ogni controllo,
  «solo all'avvio» lo imposta all'avvio della musica e un cambio a mano resta fino al
  cambio di uscita, connessione o volume scelto; `onCapped` sincronizza l'indice
  atteso col tetto (Piano N° 29) solo dopo un abbassamento riuscito, `onRampStep` a ogni passo
  riuscito della salita graduale (Piano N° 28) e `onRampRetryableStop` (atteso azzerato, nessun
  `userOverride`) quando un passo fallisce o l'opt-in si spegne a rampa in corso, così il
  prossimo controllo riprova come dopo un'applicazione immediata fallita; pura e testata.
- `VolumeRampPolicy.kt`: salita graduale del volume (Piano N° 28), opt-in «Alza il volume
  gradualmente» nelle opzioni avanzate del servizio (chiave `gradual_volume_enabled`, spento di
  default, corrotto = spento): `plan(from,to,max)` solo salita a passi di un indice circa al
  secondo, monotona, mai sopra il target (già min(scelto, tetto N° 29)) né sopra il massimo del
  flusso; discesa e salto di un indice immediati; `shouldAbort` con tolleranza ±1 per il ritardo
  di riporto Bluetooth, oltre è un cambio a mano. Nel servizio solo da `applyVolumeWithOverride`
  (tentativo e «mantieni»; il tetto resta immediato) quando l'override applica e il target è
  sopra il corrente di più di un indice, con guardie già valide all'avvio (altrimenti immediato
  come prima, es. «mantieni» in pausa temporanea/domanda/chiamata); passi Handler con token
  dedicato cancellati a nuovo controllo/tentativo che riapplica il volume e ad annullamento del
  tentativo; a ogni passo guardie fresche (opt-in ancora acceso, mai in chiamata, fuori
  silenzio, nessuno snooze/ask, stessa uscita e connessione, indice target invariato — conta
  solo `volumeIndexFor(percentuale effettiva) == targetIndex`, un cambio di percentuale sullo
  stesso indice non ferma la rampa) e indice atteso sincronizzato; abort (cambio a mano o altre
  guardie cadute) lascia il volume, vale come cambio a mano senza ripresa finché non cambiano
  connessione, uscita o indice target («mantieni» reimpone al controllo successivo); passo
  rifiutato da Android (`applyVolumeIndex` false) o opt-in spento a rampa in corso fermano la
  salita senza cambio a mano permanente (`onRampRetryableStop`: atteso azzerato, prossimo
  controllo riprova a passi o subito se l'opt-in è spento); pura e testata, guardie in
  `scripts/test_volume_ramp.py`.
- `VolumeGuardPolicy.kt`: sorveglianza del volume dopo la connessione (Piano N° 11), pura e
  testata, guardie in `scripts/test_volume_guard.py`. Prima applicazione del volume di una
  connessione su uscita esterna (tentativo o «sempre», anche se già al target): rimandata a
  1,5 s dalla connessione perché l'instradamento si stabilizzi (solo il volume, i comandi
  di play non aspettano; allo scadere ricontrollo completo con impostazioni fresche, nessun
  bypass di chiamata/silenzio/pausa/domanda), poi finestra di 4 s con ContentObserver su
  Settings.System `volume_music` registrato solo nella finestra (tolto a fine finestra,
  cambio dispositivo, nuova connessione, «Ferma» e `onDestroy`) più riletture ogni 0,5 s
  nella sola finestra. Android non dice chi cambia il volume: distinzione per forma del
  cambio, dichiarata in UI — entro ±1 dal target tollerato e mai reimposto, a passi di un
  indice oltre la tolleranza è l'utente (si smette di imporre per la connessione e target,
  anche con «sempre», e si osserva fino a fine finestra), salto improvviso lontano dal
  target è il sistema che ripristina il suo volume (reimpostato subito, già col tetto
  N° 29, al massimo 3 volte; un cambio a mano a salto unico può essere reimpostato una
  volta: limite noto da verificare sul Pixel; ogni salto del sistema azzera il passo
  visto, così un tasto seguito dai salti del sistema fino al limite non fa salvare il
  volume del sistema, mentre un passo dopo il limite conta come cambio dell'utente).
  Guardie fresche a apertura, osservazioni e
  applicazione rimandata: mai in chiamata, fuori silenzio, nessuno snooze/ask, stessa
  connessione/dispositivo con instradamento riletto ora (non la chiave in cache),
  decisione ALLOW, target invariato (cambio target nelle
  impostazioni chiude senza salvataggio); tetto N° 29 fermo nella finestra e ripreso a
  fine finestra, rampa N° 28 apre la finestra a rampa finita (abort = nessuna finestra),
  override esistente intatto fuori finestra, blocco delle imposizioni anche per
  dispositivo rinominato (stessi ultimi 2 byte, `matchesKey`). «Salva il volume cambiato a mano» opt-in per
  dispositivo: a fine finestra il valore finale di un cambio a passi diventa il volume
  proprio del profilo (resto intatto, blocco spostato sul nuovo target col tetto);
  spento, il volume dell'utente resta solo per la connessione. Dopo un intervento nel
  gap del nudge N° 43 la finestra parte specifica da `lastObservedIndex = target−1`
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
  assente, stessa uscita o più vecchio di 15 min = nessun ripristino per quella
  connessione, LEARN resta possibile), indice imposto registrato solo da
  `noteAppliedVolume` dopo un'applicazione riuscita (immediata, riapplicazione della
  sorveglianza, ogni passo della rampa N° 28, tetto N° 29; già al target validato solo a
  scadenza della sorveglianza senza cambio dell'utente, guardie cadute = nessuna
  approvazione, fallimento = invariato) e ultimo osservato del dispositivo da controlli e
  osservazioni della sorveglianza (mai letto allo scollegamento). Trigger in
  `refreshOutput`: attivo esterno con modo diverso da LEAVE che cambia solo per un evento
  reale di scollegamento di quel dispositivo (rimozione, noisy, uscita dalla modalità
  auto, evento recente con provenienza per dispositivo; cambio di instradamento manuale
  con Bluetooth ancora collegato = niente, ingresso in modalità auto = niente). Pending
  singolo con token dedicato, fuoco a +3 s, wake lock solo finché è vivo; ricollegamento
  dello stesso dispositivo prima del fuoco, «Ferma» e `onDestroy` lo annullano, un nuovo
  scollegamento lo sostituisce. Al fuoco modo riletto (deve essere lo stesso), servizio
  attivo e volume non fisso: RESTORE abbassa l'uscita di ripiego a min(precedente, tetto
  del ripiego N° 29) solo se è ancora l'uscita attuale, ultimo osservato e corrente sono
  esattamente l'indice imposto e il precedente non era sopra l'imposto (mai alzare;
  silenzio, pausa temporanea e «chiedi» non bloccano l'abbassamento, chiamata/squillo
  skip definitivo, ripiego DEVICE_OFF non blocca); LEARN salva
  `VolumeMath.percentFor(ultimo osservato)` come volume proprio solo se diverso
  dall'imposto (mai il tetto in sé, sopra il tetto il valore grezzo), solo su profilo
  esistente con resto intatto, distinto dal salvataggio dei 4 s N° 11 e valido anche con
  quello spento, idempotente. Registro `VOL` al massimo una riga per scollegamento con
  modo diverso da LEAVE (RESTORE|LEARN|SKIP_USER|SKIP_CALL|SKIP_RAISE|SKIP_OUTPUT|
  SKIP_STALE|FAILED, value indice ripristinato o percentuale imparata, mai nome o
  indirizzo del dispositivo).
- `VolumeNudgePolicy.kt`: ri-sincronizzazione del volume Bluetooth (Piano N° 43), pura e
  testata, guardie in `scripts/test_volume_nudge.py`. Opt-in stretto per dispositivo
  (`volumeNudge` nel profilo, spento di default, solo Bluetooth, nessuna rilevazione
  automatica): alla prima applicazione del volume della connessione (flusso first-guard
  del Piano N° 11: immediata riuscita, già al target — caso principale — o rampa
  N° 28 completata; unico punto `maybeNudgeThenArmGuard` al posto di
  `armOrMarkVolumeGuard` nei tre punti) abbassa di un passo e ripristina subito:
  target → target−1, attesa 500 ms, target, direzione sempre giù poi su, mai su poi
  giù, mai sopra il target già col tetto N° 29; skip senza riga per tipo non Bluetooth,
  opt-in spento, volume fisso, target 0 o massimo sotto 1. Mai da riapplicazioni della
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
  `VolumeOverridePolicy.afterCancelledNudgeReturn`: attivo e ancora a target−1 atteso
  azzerato senza `userOverride` permanente, così il target è riapplicabile sullo
  stesso ambito — lampo senza nuova connessione, routing che torna sullo stesso
  dispositivo, «Ferma» poi «Avvia» — senza secondo nudge e senza toccare
  stato/snapshot del Piano N° 30; lì diverso da target−1 intervento e atteso resta
  target−1, il piano lo legge come cambio a mano; uscita attiva diversa dal pending
  la lettura corrente è quella del ripiego e non decide nulla, decisione rimandata
  al ritorno del dispositivo nella stessa connessione
  `cancelledVolumeNudgeAwaitingReturn` risolta in `refreshOutput` prima
  dell'osservazione stabile e prima di applicazione/tetto, marcatura rimessa,
  ambito del pending ripristinato anche se un controllo sul ripiego ha sovrascritto
  lo stato, nuova connessione vera la scarta, osservazione stabile/ultimo
  osservato/imposto mai a target−1 anche col rimando; in entrambi i casi —
  cancellazione immediata sul pending (lampo, routing, «Ferma») e risoluzione
  rimandata al ritorno — intervento fuori tolleranza ±1 (target−2/target+2)
  imposta subito dopo `afterCancelledNudgeReturn`, ad ambito già ripristinato,
  il blocco `guardStopped`/`userOverride` stesso ambito
  (`markVolumeNudgeInterventionBlock`, gated sulla tolleranza), così «sempre»,
  che nel piano ignora l'atteso target−1, non reimpone il target sopra
  l'intervento; entro tolleranza nessun blocco e ancora target−1 il target
  resta riapplicabile senza secondo nudge). Nel gap indice atteso
  dell'override sincronizzato a
  target−1 (riuso `onRampStep`), indice imposto del Piano N° 30 non registrato
  (null/stantio, fail-closed), ultimo osservato e snapshot mai a target−1
  (osservazione stabile ferma come con la sorveglianza attiva, LEARN mai abbassato).
  Ripristino solo se il volume è ancora target−1: diverso = intervento, non si forza e
  si arma la finestra specifica `VolumeGuardPolicy.startAfterNudgeIntervention` con
  `lastObservedIndex = target−1` (base al passo abbassato, non al target) e, fuori
  tolleranza ±1, `userStopped` già marcato più blocco imposizioni stessa
  connessione/dispositivo/target come dopo STOP_USER (anche con «sempre»): un passo
  a mano a target−2 o i passi fino a target+2 nel gap non si riclassificano come
  salto del sistema (REAPPLY) e la scelta resta; entro tolleranza classifica la
  finestra dalla base target−1; `stepChangeSeen` non preimpostato (target−2 è un
  passo dalla base e si può salvare a mano, target+2 resta rispettato ma non si
  salva nel profilo); guardie/opt-in/target
  caduti = abort senza forzare e senza finestra sul passo abbassato, ma sul
  dispositivo del pending atteso deciso come alla cancellazione (azzerato se ancora
  abbassato, resta se intervento) e fuori tolleranza blocco
  `guardStopped`/`userOverride` stesso ambito comunque impostato
  (`markVolumeNudgeInterventionBlock`, unico helper anche della finestra specifica),
  così «sempre» non reimpone sopra l'intervento quando le guardie tornano; uscita
  attiva diversa = lettura del ripiego, decisione rimandata al ritorno come alla
  cancellazione; ripristino rifiutato = un retry immediato, poi lascia target−1
  con `onRampRetryableStop` (atteso azzerato, nessun `userOverride` permanente), riga
  `VOL NUDGE_FAILED` e nessuna finestra. Ripristino riuscito: atteso e indice imposto
  al target solo allora (nei percorsi senza nudge come prima), riga `VOL NUDGE` col
  target, poi finestra di sorveglianza con passo visto pulito; al massimo una riga
  `VOL` del nudge per connessione, mai nome o indirizzo del dispositivo.
- `PlaybackPhase.kt`, `StartupVerify.kt`: fase della riproduzione (suona, sta partendo con
  caricamento o connessione, ferma) e verifica a passi di 500 ms dopo ogni comando (fino a 8 s se
  sta partendo), attesa iniziale di 6 s per le app note auto-riprendenti e 3 s per le altre; pure
  e testate.
- `AttemptBudget.kt`: tetto ai comandi per tentativo (2 PLAY normali, 1 Play dalla
  notifica con tetto separato solo completa con opt-in, 1 ripresa senza aprire l'app,
  1 apertura (L o pagina scelta U Piano N° 33, stesso tetto `launches + urls < 1`),
  1 PLAY_PAUSE di riserva solo con l'opzione dell'app, 1 ricerca vuota
  play-from-search solo con l'opt-in dell'app, dopo un'apertura L e mai dopo U:
  al massimo 7 comandi
  solo se N è usato con opt-in completa, altrimenti 6), scelta del metodo di play
  (`PlayMethods.pick` null se esaurito, mai ripiego K fuori budget), esito del tentativo
  (l'attesa tra due aperture è in `RelaunchBackoff`),
  blocco della riserva dopo un PLAY_PAUSE inutile
  (`PlayPauseLock`, fino alla musica vista partire o a una connessione), passi del tentativo in
  ordine (`AttemptStep`); pura e testata.
- `RelaunchBackoff.kt`: attesa persistente tra due aperture dell'app (chiavi `relaunch_failures`,
  `last_relaunch_attempt_at`, `relaunch_failure_notice_sent`): mai prima di 5 min dalla precedente,
  anche con 0 fallimenti e dopo un'apertura finita in caricamento o annullata (come la 1.0.13); sopra,
  il backoff dopo le aperture senza musica (1, 2, 5, 15, 30 min, quindi 5, 5, 5, 15, 30 min effettivi).
  Azzerata solo da un tentativo riuscito, quando suona l'app scelta (`resetsOnMusicSeen`, non un
  video o un vocale) o da una connessione vera; dopo 5 fallimenti mostra un'azione consigliata e
  invia una sola notifica per serie di fallimenti; pura e testata.
- `BrowserResume.kt`: ripresa senza aprire l'app (Piano N° 8 e 50): scelta del servizio esportato
  classico o Media3 (`BrowserPicker`, al massimo 2), decisione al collegamento, secondo servizio dopo
  un rifiuto rapido, tetto di 4 s, codici `BRW` del registro; collegamento tenuto dopo «ancora in
  caricamento» (tetto 35 s), controllo della fermata alla chiusura dopo 3 s (`DROP`, verdetto «R ko»
  a posteriori con `MethodRanker.afterDrop`), due caricamenti di fila dopo la ripresa = R ko
  (`StillStartingStreak`), fermate entro 10 s dalla chiusura non sono pause dell'utente
  (`quietAfterClose`), snapshot della ripresa «suona» solo col flusso locale; pura e testata. Le chiamate Android
  (MediaBrowser con `EXTRA_RECENT`, `prepare()` + `play()`) stanno in `MusicController`.
- `MethodRanker.kt`: 6 metodi nella completa (S sessione, N Play dalla notifica, R ripresa,
  B tasto all'app, K tasto di sistema, L apertura; ordine SNRBKL), 5 nella standard
  (SRBKL, `includeNotification=false` in `order`/`isExploration`/`summary`, preferito N
  ignorato ma statistiche conservate);
  metodo di play ricordato per app (prima l'ultimo riuscito, dimenticato dopo 3
  fallimenti di fila, ordine standard ogni 10 tentativi; l'apertura dell'app per prima solo dopo 2
  successi di fila, `launchFirst`) e formato a righe delle statistiche (`MethodStatsCodec`, chiave
  `method_stats`, AMMETH1 invariato; i dati della 1.0.12 senza R restano validi, una
  versione vecchia senza N scarta le voci N e il preferito N diventa nullo); la pagina
  scelta U (Piano N° 33) non è un metodo ricordato: `judge` la tratta come Q non
  classificata ma segna l'apertura avvenuta (PLAY dopo non premiano S/B/K, successo U
  non premia L/preferito/apertura anticipata, fallimento non penalizza L); pura e testata.
- `EventLog.kt`: registro «Ultimi comandi» (ultimi 100 eventi, anche le righe `BRW` della ripresa,
  formato a righe, chiave `event_log`
  nel file di preferenze a parte `alwaysmu_diag` con `method_stats` e `diag_generation`; azzeramento
  per generazione, `DiagGeneration`, non per orario;
  solo tipo di uscita, pacchetti, orari, durate e codici chiusi), buffer in memoria, prima nota dopo
  la connessione, righe `QUIET` START|END solo ai cambi delle ore di silenzio osservati dal
  controllo (Piano N° 16: il primo controllo di un'istanza inizializza lo stato senza riga, niente
  START duplicato al riavvio in fascia né END spurio fuori), righe `VOL` del volume alla
  disconnessione (Piano N° 30) e della ri-sincronizzazione Bluetooth (Piano N° 43,
  `NUDGE`/`NUDGE_FAILED` col target, skip non registrati), codici chiusi e
  indice/percentuale, mai dispositivi, e testi italiani delle righe
  (`EventLogFormat`); pura e testata.
- `ReceiverPicker.kt`: tasti multimediali (`MediaKeys`) e scelta del ricevitore MEDIA_BUTTON
  esportato a cui inviare il tasto all'app; pura e testata.
- `AfterCall.kt`: chiamate (modi audio, attesa di 4 s dopo la fine, controllo ogni 5 s in chiamata
  sotto Android 12); pura e testata.
- `StartupHold.kt`: attesa all'avvio del servizio (Piano N° 37): motivo dell'avvio (`StartReason`
  nell'extra `EXTRA_REASON`: utente, boot, aggiornamento, riavvio di Android), due fini separate:
  nessun avvio per 12 s dopo il boot (solo in memoria) e per un intervallo dopo un aggiornamento (una
  connessione che toglie le pause toglie solo questa; salvata col numero di boot nelle chiavi
  `startup_update_until_elapsed` e `startup_update_boot`, `restoreUpdate`), cancello d'avvio dopo la
  finestra di tolleranza (`StartGate`, `StartBlock`) e ricontrollo alla fine dell'attesa (almeno 1 s);
  pura e testata.
- `NetworkPolicy.kt`: retry consapevole della rete (Piano N° 26), opt-in `network_aware_retry` spento
  di default: blocca l'avvio solo con la rete certamente assente (OFFLINE, nessuna rete attiva o senza
  capacità INTERNET), UNKNOWN fail-open (captive portal, INTERNET non validata, capacità non leggibili),
  ricontrollo immediato OFFLINE → ONLINE via `registerDefaultNetworkCallback` senza mai azzerare il
  backoff delle aperture; pura e testata, le chiamate Android stanno in `MusicController`.
- `QuietHoursPolicy.kt`: ore di silenzio (Piano N° 16), una fascia opt-in spenta di default
  (23:00–07:00, tutti i giorni; chiavi `quiet_hours_enabled`/`_start`/`_end`/`_days` in `Prefs`,
  lettura validata e scrittura atomica, valori corrotti o fascia invalida fail-open): fascia
  [inizio, fine) in ora locale, notturna con giorni dell'inizio, inizio = fine o nessun giorno
  non salvabile dal dialogo (`dialog_quiet_hours`, TimePicker secondo le 24 ore di sistema, 7
  caselle lun–dom); `nextTransitionMs` dai confini delle date −2…+10 con offset validi del fuso
  (buco e ora ripetuta dell'ora legale) più le transizioni del fuso, prima variazione reale di
  `isQuiet`; pura e testata (DST Europe/Rome e altri fusi). Nel servizio stato fresco
  (`currentTimeMillis` + `ZoneId.systemDefault`, mai in cache), allarme inesatto
  `setAndAllowWhileIdle` RTC_WAKEUP alla prossima transizione (PendingIntent al servizio,
  `ACTION_QUIET_TRANSITION`, motivo RESTART, request code 9; a controllo fermo `stopSelf`,
  riprogrammato solo se l'istante cambia o lo stato è sconosciuto — alla consegna l'allarme è
  consumato e lo stato si azzera a `ALARM_UNKNOWN_MS`, così con l'orologio tornato indietro prima
  della stessa transizione il controllo da `TIME_CHANGED` la riprogramma — cancellato a
  «Ferma»/`onDestroy`, nessun permesso di allarme esatto), ricevitore
  `TIME_CHANGED`/`TIMEZONE_CHANGED`; nessun bypass («Controlla ora»,
  «Riprendi», «Avvia» di «chiedi alla connessione» non avviano nella fascia e la domanda non si
  presenta mai lì: ARMED/DECLINED restano, il consenso parte a fine fascia), musica in
  riproduzione mai fermata (contabilità e stato come sempre), pausa dopo la perdita attiva, tetto
  al volume (N° 29) applicato solo ai controlli innescati da eventi nella fascia (nessun controllo
  periodico lì: un volume alzato a mano sopra il tetto può restare così fino al prossimo controllo
  o alla fine della fascia), «mantieni volume» sospeso, pausa automatica dell'utente soppressa
  (`confirmAutoSnooze(quiet)`) e pause manuali possibili, tentativo a cavallo annullato al primo
  passo (guardie in `runCheck`, `postAttempt`, `decide`/`onBrowserResult` della ripresa e
  all'ingresso di `startPlayback`/`askGateThenStart`); priorità del controllo: chiamata > pausa
  dopo la perdita > pausa temporanea > silenzio > errore di sessione/conferma di pausa > uscita,
  attesa all'avvio, rete, domanda. Ogni salvataggio o interruttore in «Servizio» (dopo «Aspetta
  la connessione») ricontrolla subito a servizio attivo.
- `PlayFromSearchPolicy.kt`: play-from-search con ricerca vuota (Piano N° 13), opt-in per app
  `play_from_search_pkgs` spento di default: ultima risorsa dopo PLAY, ripresa, apertura e
  PLAY_PAUSE di riserva, una per tentativo e solo dopo un'apertura (cadenza del backoff), non
  classificata in `MethodRanker` (codice `Q` nel registro); pura e testata, le chiamate Android
  (`queryIntentActivities` e intent esplicito con query vuota) stanno in `MusicController`.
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
  scorciatoie dinamiche del launcher (Piano N° 64), solo dinamiche da `ShortcutManager`
  (niente statiche né meta-data nel manifest): 4 azioni con id stabili `avvia`/`controlla_ora`/
  `pausa_15`/`ferma` (rank 0–3, etichette italiane `shortcut_*`, icona `ic_launcher`, attività
  associata `MainActivity`). Ogni azione ha un token segreto proprio (16 byte da `SecureRandom`,
  32 esadecimali minuscoli) generato dall'app, mai mostrato né registrato, nel file
  `alwaysmu_shortcuts` (`Prefs.shortcuts`, escluso da backup e trasferimento); rotazione solo se
  un token manca o è corrotto o col pulsante «Rigenera le scorciatoie» in «Servizio», commit
  sincrono prima di pubblicare e pubblicazione solo a commit riuscito (`updateShortcuts` per le
  scorciatoie già sulla Home, poi `setDynamicShortcuts`, guardie manager assente/limite di
  frequenza/massimo del launcher, eccezioni silenziose); pubblicazione a ogni `MainActivity.onCreate`.
  Trampolino `ShortcutActivity` non esportato, traslucido, fuori dai recenti, `noHistory`, chiuso
  subito, non `directBootAware`, dispatch solo con `savedInstanceState == null` (e `onNewIntent`
  stesso handler): validazione prima di ogni effetto (formato rigido, token salvato per quell'azione,
  confronto a tempo costante sui byte decodificati, extra rimossi subito; invalido = nessuna
  azione, toast o log). «Avvia» = `clearSnooze` + avvio USER, «Controlla ora» = `ACTION_CHECK_NOW`,
  «Pausa 15 min» = `ACTION_SNOOZE_15` solo a servizio attivo (da fermo no-op con toast «AlwaysMu è
  fermo», non lo accende per metterlo in pausa), «Ferma» = `stop()`; avvio in primo piano negato:
  «Avvia»/«Controlla ora» aprono `MainActivity` senza extra, la pausa avvisa con un toast.
  `reportShortcutUsed` solo dopo un dispatch valido; guardie chiamata/silenzio/«chiedi» intatte,
  nessun bypass, nessun permesso nuovo. Guardie in `scripts/test_shortcuts.py`.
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
- `FeedbackPolicy.kt`: feedback di successo (Piano N° 67), opt-in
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
- `SnackbarPolicy.kt`: snackbar con annullamento/riprova (Piano N° 60), solo quattro casi e
  nessun altro: «Annulla» su Dimentica/Ripristina in «Dispositivi» (snapshot esatto del profilo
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
- `AppSearchPolicy.kt` e `AppPickerDialog.kt`: dialogo di scelta app con ricerca (Piano N° 63),
  solo nel dialogo condiviso `showAppPicker` («Altra app…» in `MainActivity` e pulsante app del
  profilo in `DevicesActivity`, registrato in `openDialogs`); menù principale non modificabile
  (`inputType="none"`). `AppSearchPolicy` pura e testata:
  `AppPickerEntry(key, label, capabilities)` (capacità Piano N° 42 annotate all'apertura, mai
  cercate), normalizzazione (spazi ridotti, minuscolo `Locale.ROOT`, NFD senza
  segni Mn), filtro a parole in AND come sottostringa dell'etichetta (ricerca vuota = tutte in
  ordine), `mergeKnownAndInstalled` con deduplica per pacchetto ed etichetta canonica delle note
  installate (pacchetto reale), AlwaysMu esclusa, ordine per etichetta normalizzata con spareggio
  etichetta originale e chiave. Dialogo: `TextInputLayout` OutlinedBox con `clear_text`, elenco a
  scelta singola (`CheckedTextView` 48dp/16sp, spunta del tema, nessun colore hardcoded), testo
  vuoto come `emptyView` in regione live polite, un solo adapter filtrato con clear/addAll/notify
  e spunta che segue la voce selezionata se resta visibile (altrimenti `clearChoices`), scelta che
  chiude, «Annulla» (`android.R.string.cancel`) con `onCancel` una volta sola e mai dopo la
  scelta, tastiera chiusa all'apertura (`STATE_HIDDEN|ADJUST_RESIZE`) e «Cerca» che la chiude,
  altezza elenco 360dp (200dp in `values-land`); in «Dispositivi» solo le scelte del profilo,
  nessuna «Altra app…» per dispositivo; sottotitolo condizionale con le capacità dichiarate
  (Piano N° 42, seconda riga più piccola nella stessa `CheckedTextView`, etichette italiane
  `app_picker_commandable`/`app_capability_*` solo per le capacità presenti); guardie in
  `scripts/test_app_picker.py`.
- `CommandableAppsPolicy.kt` e `DefaultMusicAppPolicy.kt`: scoperta delle app comandabili e
  voce «App musicale predefinita» (Piano N° 42). Annotazione senza auto-scelta: `selected_app`
  non cambia mai da solo. `CommandableAppsPolicy` pura e testata: evidenze come insiemi di
  pacchetti (browser/mediaButton/playFromSearch/launcher) ricavate dai candidati con gli stessi
  criteri dei comandi veri (`BrowserPicker.pick`, `ReceiverPicker.pick`,
  `PlayFromSearchPolicy.pickTarget`: solo esportati senza permesso), capacità ordinate ripresa
  senza aprire l'app > tasto diretto > ricerca vuota (solo per pacchetti avviabili dal launcher:
  una nota non installata con evidenze residue non conta; eccezione la predefinita appena
  risolta senza icona, con sole ripresa e tasto diretto e mai ricerca vuota), punteggio 4/2/1 (ogni capacità vale
  più della somma delle successive), `annotate` con deduplica per chiave, AlwaysMu e chiavi vuote
  escluse, voce senza chiave («come le impostazioni generali») in testa seguita dalla voce
  predefinita (capacità del pacchetto risolto all'apertura, se comandabile), comandabili prima e a
  pari punteggio spareggio della ricerca (etichetta normalizzata, originale, chiave; la ricerca
  resta sull'etichetta, il sottotitolo non è cercabile), `singleKnownCommandable` solo con
  esattamente una nota comandabile installata, `emptySearchNeedsOptInNote`: l'annotazione
  «ricerca vuota» segnala «(opzione spenta)» se l'opt-in Piano N° 13 per quell'app (o per il
  pacchetto risolto della predefinita) è spento, in dialogo e suggerimento prima configurazione.
  Query PackageManager in `MusicController` (`commandableEvidence`/`commandableEntries`
  all'apertura del dialogo e al passo app della prima configurazione, nessuna cache né in memoria
  né persistente, query fallita = nessuna evidenza di quel tipo); nella prima configurazione il
  suggerimento compare solo con esattamente una nota comandabile installata (etichetta diversa se
  è già l'app scelta) e non sceglie nulla. È un'annotazione dalle dichiarazioni dell'app, non una
  garanzia che il comando funzioni; guardie in `scripts/test_commandable_apps.py`.
  Voce predefinita (residuo Excel): scelta dell'utente salvabile con la chiave speciale
  `@default_music_app` (`DefaultMusicAppPolicy.KEY`, non un pacchetto) in `selected_app`
  (`MusicApp.normalizeKey` la lascia passare, `custom_label` null) e nei profili dispositivo
  (`DeviceProfileCodec.isSavableAppKey`, `DeviceProfiles.resolve` la tiene anche se la risoluzione
  fallisce, mai sostituita con la globale). Risoluzione fresca a ogni tentativo (e a ogni
  apertura menù/dialogo) in `MusicController.defaultMusicAppResolution`:
  `Intent.makeMainSelectorActivity(ACTION_MAIN, CATEGORY_APP_MUSIC)` +
  `PackageManager.resolveActivity(MATCH_DEFAULT_ONLY)`, visibilità dalla `<queries>`
  MAIN+CATEGORY_APP_MUSIC nel manifest, nessun permesso nuovo e nessuna cache; decisione pura
  `DefaultMusicAppPolicy.decide` (scelta sempre invariata). Fallback onesto se nessuna app
  risolta, AlwaysMu stessa o selettore di sistema (`android`/ResolverActivity/ChooserActivity):
  stato chiaro dedicato (`status_default_music_app_*`), nessun avvio a vuoto, nessuna domanda
  «chiedi» presentata, scelta mai cambiata da sola. Risolta ma senza icona nel launcher
  (`getLaunchIntentForPackage` nullo, `canOpen` false nella decisione pura) non è «non
  installata»: etichetta «senza icona nel launcher», tentativo con soli comandi senza
  apertura (sessione/ripresa/tasto diretto/di sistema e PLAY_PAUSE di riserva; niente
  apertura, ricerca vuota, backoff delle aperture o consiglio overlay, stato finale
  dedicato `status_default_music_app_no_launcher`, sessione/pausa/attribuzione sul
  pacchetto risolto via `packageFor`/`effectivePackage`, opzione ricerca vuota
  disattivata in «App musicale»). Alla connessione `openConnectGrace`
  deriva `resolvedPackage` una sola volta: con la chiave speciale
  `packages = listOfNotNull(resolvedPackage)` e
  `connectedAppKey = resolvedPackage.orEmpty()` (vuoti se non risolta),
  con le altre chiavi `packages` da `installedOrAllPackages` e chiave
  invariata, così prima nota, confronto col pacchetto che suona e
  apprendimento dei tempi di connessione restano coerenti sull'app vera e
  mai sulla chiave speciale (che nel registro diventerebbe pkg vuoto).
  Voce in testa nel menù principale (quindi
  anche in prima configurazione, che punta al menù), nel dialogo «Altra app…» e nel picker
  «Dispositivi» (dopo «come le impostazioni generali», senza parentesi annidate se la
  globale è la predefinita: `device_app_global_default` con i due punti), con etichetta
  risolta se nota (`default_music_app_resolved`/`_no_launcher`, altrimenti nessuna
  impostata/AlwaysMu stessa) e capacità annotate se il pacchetto risolto è comandabile.
  Opzioni per-app (PLAY_PAUSE di riserva, ricerca
  vuota) e metodo ricordato valgono per il pacchetto risolto; non risolta = opzioni disattivate,
  mai annotate sulla chiave speciale. Guardie in `scripts/test_default_music_app.py`, logica nei
  test JVM `DefaultMusicAppPolicyTest`.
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
- `UrlFallbackPolicy.kt` (pura e testata): pagina scelta da aprire al posto dell'app
  (Piano N° 33, metodo U), opt-in per app con indirizzo https valido attivo e cancellazione
  che disattiva, per qualsiasi app selezionata senza classificazione browser. Validazione
  stretta a ogni lettura e prima dell'intent: solo https (http rifiutato), trim esterni,
  max 2048 ASCII, niente spazi/controlli interni, backslash o altri schemi, host
  DNS/localhost/IPv4/IPv6[] senza underscore/percentuali/Unicode/`xn--`, niente
  credenziali, porta 1–65535 con `:443` tolta, percorso/query/frammento esatti senza
  decode/recode, schema/host minuscoli, errori chiusi
  EMPTY/TOO_LONG/SCHEME/HOST/CREDENTIALS/PORT/CHARACTERS senza eco. Persistenza file
  `alwaysmu_urls` chiave `browser_urls`, codec `AMURL1` righe `chiaveApp<TAB>url`
  ordinate max 32 (chiave nota/custom/pacchetto risolto predefinita, mai
  `@default_music_app`; intestazione/tipo corrotto = nessuna, riga corrotta/duplicata/
  invalida scartata da sola, salva/cancella conserva altre anche non installate, oltre
  32 rifiuta nuovo senza sfratto, lettura mai riscrive), escluso da `backup_rules` e da
  entrambe le sezioni `data_extraction_rules` (cloud/trasferimento); indirizzo/host mai in
  registro/log/stato/notifica/compatibilità/diagnostica/errori/eccezioni (registro CMD U
  «apertura della pagina scelta», TRY invariato, stato generico «Apro la pagina scelta in
  <app>»); `clearDiagnostics`/statistiche non cancellano le pagine,
  `hasAnySavedPreference` include il file. UI in «App musicale» dopo le checkbox e prima
  di compatibilità: TextInputLayout outlined «Pagina da aprire (facoltativa)»,
  TextInputEditText textUri una riga/Fatto/autofill no, «Salva pagina»/«Cancella pagina»
  (cancella solo con salvata corrente), stato breve, nota solo https/radio web/playlist/
  senza pagina apre app; carica `appOptionKey`, predefinita non risolta disabilitato mai
  URL altra, cambio app ricarica altre restano, salvataggio esplicito (vuoto+Salva errore
  che rimanda a Cancella, nessuna implicita; invalida errore specifico vecchia resta;
  prima attivazione/cambio diversa conferma obbligatoria «Aprire questa pagina
  automaticamente?» col rischio sostituire/ricaricare scheda, perdere
  posizione/riproduzione/dati, musica potrebbe non partire, indirizzo solo telefono non
  registro, Annulla/Salva e attiva; stessa nessun dialogo; cancellazione immediata campo
  svuotato senza snackbar nuova; rotazione testo non salvato solo stessa chiave, bozza mai
  persistita; app cambia col dialogo aperto conferma abortisce; TalkBack label nome app,
  errori annunciabili, pulsanti ≥48dp, testo grande). Servizio: snapshot
  `attemptBrowserUrl` a inizio tentativo dopo risoluzione app efficace (profili: vale
  l'effettiva, UI modifica solo selezionata globale), mai log, azzerato fine/annulla/
  destroy; sequenza PLAY→N→R→U→PLAY→PP senza Q (successo PLAY/N/R nessuna navigazione;
  «apri prima»/`launchFirst` non anticipano U, primo PLAY/R; tocco #39 eccezione apertura
  U; backoff/privilegio assente nessuna cieca, budget/backoff/statistiche puliti e
  candidato #39 anche per U con bersaglio VIEW se pagina valida, altrimenti launcher L,
  finestra scaduta nessuna cieca/ri-notifica). `openAndPlay` rilegge fresca prima del
  consumo: U solo identica snapshot, cancellata/cambiata/aggiunta = L normale; decisione
  pura URL/LAUNCH/BLOCKED/SKIP_OFFLINE con guardie fresche (seq, servizio, fase STOPPED,
  fuori chiamata/quiet/snooze, nessuna ask, uscita ALLOW, errore sessione non bloccante,
  app/pkg invariati, backoff, privilegio, budget, bersaglio); rete #26 opt-in e OFFLINE
  certo = nessuna navigazione/consumo, ramo senza apertura, opt-in spento U come L; solo
  dopo guardie backoff `onLaunch`, budget URL, CMD U, dispatch; non fallito stato generico,
  attesa LAUNCH_DELAY, PLAY con N usato escluso; fallito dopo preflight conta, niente
  ripiego L immediato, PLAY non provati niente Q, PP regole esistenti; fine tentativo
  backoff `launches + urls`, reset successo/connessione/musica app come L.
  `MusicController`: intent ACTION_VIEW su dato validato, `setPackage` pacchetto reale,
  CATEGORY_BROWSABLE, solo NEW_TASK, nessun componente/extra/referrer e vietati
  RESET/CLEAR/SINGLE; preflight stessa intent `queryIntentActivities`, candidato
  pacchetto esatto esportato senza permesso (`ReceiverPicker`), nessun candidato/query
  fallita = fallback L stesso tentativo senza CMD U/consumo, dispatch eccezione dopo
  preflight = FAILED che conta; manifest `<queries>` VIEW+BROWSABLE+https, nessun
  permesso/componente, baseline invariata; privilegio stesso L (overlay/companion/tocco,
  non solo overlay Q), `startActivityWithBalOptIn` REQ_LAUNCH, LNCH PI/DIRECT;
  `attemptCanOpenApp` falso U non si tenta. Interazioni: #40 sorgente URL/SENT_U armata a
  dispatch non fallito; #21 riga U come sopra; #42 nessuna annotazione picker, cambio
  predefinita non sposta la pagina; #22/#67 U è un comando senza nuovi dati. Test JVM
  `UrlFallbackPolicyTest`, guardie in `scripts/test_browser_url.py`; #33 non spuntato,
  celle Brave «provato» vuote finché manca la prova Pixel.
- `Prefs.kt`, `MusicApp.kt`: impostazioni e catalogo app; la logica nel companion è testata.
- `MainActivity.kt`: interfaccia e permessi. Interfaccia (Piano N° 66): predictive back
  dichiarato nel manifest (`enableOnBackInvokedCallback`, nessuna gestione personalizzata
  dell'indietro); tema `DayNight` col verde `brand` invariato e `colorOnPrimary` nero
  (`on_brand`), «Collegato ora» in `colorOnSurface` grassetto (leggibile in chiaro e scuro,
  niente dynamic color né preferenza del tema); margini e titolo da `dimens.xml`
  (`page_padding` 20dp, 48dp da `values-w600dp`; intestazione 16/14dp e titolo 28sp,
  10/8dp e 22sp in `values-land`, stessi valori in `MainActivity` e «Dispositivi»,
  nessun `layout-land` né `configChanges`); insets con tastiera (`ime`) sul fondo
  scorrevole di entrambe le schermate. Header fisso (Piano N° 55): titolo, stato
  (`statusText`) e pulsante Avvia/Ferma (`toggleButton`) sempre visibili sopra lo
  ScrollView, introduzione in cima allo scroll e «Controlla ora» nella sezione
  «Servizio». Accessibilità (Piano N° 62): titolo e sezioni intestazioni
  TalkBack (`setupHeadings`, anche «Giorni» nel dialogo ore di silenzio), `labelFor` su
  intervallo/pausa automatica/attesa, descrizione su slider volume e chip preset, figli
  delle righe permessi/dispositivi fuori dall'albero (descrizione sul genitore), regioni
  live polite per fascia invalida e avviso «chiedi» senza notifiche, bersagli di almeno
  48dp (pulsanti, slider, interruttore dispositivo, chip via `chipMinHeight`, campi
  numerici anche larghi 64/56dp), focus riportato sul pulsante «Imposta» dopo la tastiera;
  controlli sui layout in `scripts/test_accessibility.py`. `BootReceiver.kt`: riavvio dopo
  il boot o un aggiornamento, col motivo; avvia prima il servizio, poi ripristina il risveglio companion (ogni eccezione solo registrata).
- Apertura in background (Piano N° 23): verità dichiarata in README e backlog — il
  PendingIntent BAL conserva/trasferisce i privilegi esistenti, non li crea; senza
  overlay, app visibile, dispositivo companion associato o tocco su notifica non apre
  l'app, e senza un privilegio noto L non si tenta alla cieca (budget, backoff e
  statistiche restano puliti). `MusicController.launchApp` restituisce
  `LaunchDispatch` PI|DIRECT|FAILED (PI/DIRECT = invio accettato, non app aperta):
  intent `NEW_TASK|RESET_TASK_IF_NEEDED` invariato, da Android 14 PendingIntent
  request 23 `FLAG_IMMUTABLE|FLAG_ONE_SHOT` con opzioni creatore e mittente
  `MODE_BACKGROUND_ACTIVITY_START_ALLOWED` (nessuna costante di API successive),
  prima `startActivity` diretto, eccezione o intent assente = FAILED. Helper
  `startActivityWithBalOptIn` riusato dalla ricerca vuota Q (cancello overlay di
  `sendSearch` invariato). Privilegio L `hasBackgroundLaunchPrivilege` = overlay
  (`canLaunchFromBackground`, invariato per righe permessi, probe #21 e Q) oppure
  dispositivo companion associato (`CompanionWakeManager.associatedCount`
  generalizzato Activity→Context, da Android 12, eccezione = nessun privilegio
  fail-closed), usato in `sendFirstPlay` (disponibilità L) e `openAndPlay`. Nel
  servizio `launch()` registra CMD L, budget e backoff prima dell'invio (L conta
  anche a invio fallito, come prima) e riga registro `LNCH` PI|DIRECT con
  pacchetto e value = API Android solo a invio accettato; testi italiani in
  `EventLogFormat`, test JVM in `EventLogFormatTest`.
- `LaunchFallbackPolicy.kt` (pura e testata): avviso di ripartenza toccabile
  (Piano N° 39), opt-in «Avvisami se non posso aprire l'app musicale» nelle
  opzioni avanzate del servizio (chiave `launch_fallback_notification_enabled`,
  spento di default e corrotto = spento, configurazione attiva che espande la
  sezione Piano N° 59; standard = completa, nessun permesso/componente/manifest
  nuovo, mai fullScreenIntent). Candidato armato solo nel ramo apertura (`openAndPlay`/`openChosenPageAndPlay`), legato
  a tentativo e pacchetto, solo con app apribile e backoff che consente, anche per la
  pagina scelta U Piano N° 33 (bersaglio VIEW presente; al tocco pagina valida del nuovo
  tentativo o apertura L):
  nessun privilegio (NO_PRIVILEGE, apertura non tentata) oppure privilegio ma
  dispatch FAILED (DISPATCH_FAILED); intent di avvio assente nonostante l'app
  apribile escluso per entrambi i motivi, invio non registrato nel budget
  escluso.
  Presentazione solo a fine dello stesso tentativo NO_MUSIC con guardie fresche
  tutte (opt-in, servizio attivo, fuori chiamata/ore di silenzio/pausa, nessun
  «chiedi» in attesa o rifiutato, uscita ALLOW, errore di sessione non
  bloccante, musica non in riproduzione né in partenza, nessun episodio già
  presentato): notifica dei fallimenti ripetuti nella stessa fine tentativo =
  soppressione senza consumare il cooldown, notifiche/canale spenti = riga
  NONOTIF senza sopprimere avvii, cooldown attivo = nessuna riga. Canale
  `launch_fallback` «Ripartenza musica» IMPORTANCE_HIGH, notifica id 4, solo
  etichetta dell'app (mai pacchetto/dispositivo), zero azioni, corpo = tocco
  verso il servizio `ACTION_LAUNCH_FALLBACK_TAP` request 11 e swipe =
  `ACTION_LAUNCH_FALLBACK_DISMISS` request 12, entrambi PendingIntent
  `FLAG_IMMUTABLE|FLAG_UPDATE_CURRENT` con episodio monotono solo in memoria e
  motivo RESTART, mai contentIntent diretto all'app musicale, scadenza 60 s
  (`setTimeoutAfter` + Handler con token, riga TIMEOUT). Tocco e chiusura in
  testa a `onStartCommand` prima di `prefs.enabled = true`: a controllo fermo
  cancellano id 4 e `stopSelf` START_NOT_STICKY senza riaccendere; chiusura di
  episodio presentato consumata senza controlli; episodio sconosciuto/scaduto
  o opt-in spento = nessun privilegio e controllo normale. Tocco valido
  consuma one-shot (riga TAP), arma la finestra di 10 s (terza sorgente di
  privilegio) e posta il controllo completo con guardie fresche, nessun bypass
  di pausa/chiamata/silenzio/«chiedi»: in `sendFirstPlay` finestra + app
  apribile + backoff = `openAndPlay` subito come «apri l'app prima»,
  indipendente dal piano, dispatch Piano N° 23 con budget/backoff/CMD L
  normali e verifica normale; finestra scaduta prima dell'invio = flusso
  normale senza apertura alla cieca e senza ri-notifica dell'episodio; tocco
  durante un tentativo arma la finestra per quel tentativo senza annullarlo.
  Cancellazione immediata silenziosa (unico `clearLaunchFallback` +
  `syncLaunchFallback` a ogni controllo): musica in riproduzione, fine
  tentativo riuscito, «Ferma», distruzione, ingresso in pausa/silenzio/
  chiamata, opt-in spento; una sola notifica id 4, mai sostituzione attiva.
  Anti-spam: cooldown 30 min dall'ultima presentazione persistita in ora reale
  (`launch_fallback_last_shown_at`, default/corrotto 0; futuro entro il
  cooldown sopprime, oltre è corrotto e consente), indipendente da pacchetto e
  uscita, chiusura/tocco senza avvio non lo accorciano. Registro `LNCH`
  SHOWN|TAP|DISMISS|TIMEOUT|NONOTIF con pacchetto, value = ms di presentazione
  per TAP/TIMEOUT, mai etichette/dispositivi. Test JVM
  `LaunchFallbackPolicyTest`/`EventLogFormatTest`, guardie in
  `scripts/test_launch_fallback.py` (anche Piano N° 23).
- `HomeReturnPolicy.kt` (pura e testata): ritorno alla Home dopo l'avvio
  (Piano N° 40), opt-in **globale** «Torna alla Home dopo l'avvio» nelle
  opzioni avanzate del servizio dopo l'avviso di ripartenza (chiave
  `home_return_enabled`, spento di default e corrotto = spento,
  configurazione attiva che espande la sezione Piano N° 59; la variante
  per-dispositivo dell'Excel è rinviata e dichiarata in `tasks/todo.md`;
  nessun permesso/componente/manifest/dipendenza nuovi). Candidato
  (attemptSeq+pacchetto+sorgente+istante dispatch elapsedRealtime) armato
  solo a apertura riuscita nello stesso tentativo — L con dispatch diverso
  da FAILED, U pagina scelta Piano N° 33 con dispatch diverso da FAILED
  (sorgente URL, SENT_U), TAP solo finestra del tocco attiva e nessun altro privilegio
  altrimenti LAUNCH, Q solo con `playFromSearch` vero (ultima apertura
  decide: sostituisce o azzera) — e solo con opt-in acceso, schermo
  interattivo fail-closed (`isInteractiveFailClosed`, PowerManager
  assente/errore = spento, mai il default permissivo di `isScreenOn`) e
  keyguard sbloccato (`isKeyguardLocked`, assente/errore = bloccato) in quel
  momento; mai R/S/N/B/K/PP senza apertura, backoff non tentata, candidato
  #39 senza tocco, SELF, STILL_STARTING. Programmazione in `finishPlaying`
  dopo `finishAttempt(PLAYING)`: stesso tentativo/pacchetto e dispatch →
  PLAYING ≤20 s (`MAX_DISPATCH_TO_PLAYING_MS`, confine incluso), candidato
  consumato una volta, fuoco a +1,5 s (`HOME_DELAY_MS`) con token dedicato
  HOME e **nessun wake lock** (fuoco in anticipo o oltre 4 s di ritardo
  oltre la scadenza, `MAX_FIRE_LATE_MS`, = SKIP_STALE). Guardie fresche al
  fuoco (`decide`, Decision SEND/SKIP_*): opt-in/`prefs.enabled`/destroyed,
  candidato assente/altro tentativo/nuovo tentativo/consumato, schermo,
  keyguard, chiamata o audio da chiamata, quiet, snooze, app efficace
  diversa/uscita non ammessa/chiave dispositivo cambiata, fase diversa da
  PLAYING con attribuzione certa solo completa+accesso
  (`playingPackage == pkg`, altrimenti fail-closed; standard/senza accesso
  verifica esistente della fase, limite nella nota UI), AlwaysMu in primo
  piano (`isOwnAppForeground`, importance del proprio processo ≤
  IMPORTANCE_FOREGROUND, lettura fallita/non trovato = primo piano),
  stantietà, cooldown 60 s dall'ultimo invio riuscito in istanza.
  Azzeramento senza riga a nuovo tentativo, `cancelAttempt`,
  `finishAttempt` diverso da PLAYING, ACTION_STOP, `onDestroy`, ingresso in
  chiamata/quiet/snooze. Invio `MusicController.goHome`: Intent
  ACTION_MAIN+CATEGORY_HOME+ solo FLAG_ACTIVITY_NEW_TASK, helper BAL
  parametrizzato (apertura/ricerca request 23 storico, Home 40); invio
  accettato non vuol dire Home mostrata e nessun testo di stato lo
  dichiara. Registro `HOME` pacchetto+codice chiuso+ms apertura→invio o
  decisione, al massimo una riga per tentativo riuscito solo con opt-in e
  candidato: SENT_L|SENT_Q|SENT_TAP|SENT_U, SKIP_SCREEN|LOCKED|CALL|QUIET|SNOOZE|
  CHANGED|NOT_PLAYING|STALE|COOLDOWN, FAILED; testi `EventLogFormat`
  «Home richiesta/non richiesta» senza etichette. Test JVM
  `HomeReturnPolicyTest`/`EventLogFormatTest`, guardie in
  `scripts/test_home_return.py`.
- `TrackResumePolicy.kt` (pura e testata, Piano N° 22, solo diagnostica): una riga `TRK` per
  tentativo comandato riuscito, solo completa con accesso alle notifiche; standard bit-identica
  (nessuna lettura di sessione/metadata) e completa senza accesso identica (nessuna riga).
  Fuori perimetro: seek/skip/playFromMediaId, statistiche per app e `method_stats` invariati,
  verdetto di successo invariato, SELF/STILL_STARTING non osservati (solo `finishPlaying` con
  `budget.steps` non vuoto), nessuna preferenza/permesso/componente/manifest/stringa UI e nessun
  opt-in dedicato (trasparenza in README). mediaId opzionale e non affidabile, mai unico:
  incrociato col testo per misurarne la stabilità (ID_UNSTABLE/ID_REUSED), niente
  `activeQueueItemId`. Snapshot puro senza android (`TrackSnapshot`: pkg, stato, istante
  elapsed, epoca sale, hash mediaId/testo, hasArtist, durata/posizione effettive, ambiguous;
  textHash «titolo» o «titolo:artista»); `MusicController.trackSnapshot` con guardie
  `HAS_MEDIA_LISTENER && hasNotificationAccess` prima di qualunque lettura, filtro pacchetto
  esatto, preferenza sessione seguita poi PLAYING locale > PLAYING > PAUSED locale > PAUSED >
  altri, due pari grado con identità diverse = ambiguous; metadata solo lì (MEDIA_ID, TITLE
  fallback DISPLAY_TITLE, ARTIST fallback ALBUM_ARTIST mai DISPLAY_SUBTITLE, DURATION getLong,
  niente album), stato/posizione/ultimo aggiornamento/velocità, eccezioni = null/campi assenti
  senza mai rompere il tentativo. Posizione effettiva pura: negativa ignota, PAUSED/STOPPED/
  BUFFERING così com'è (STOPPED 0 ignota), PLAYING estrapolata velocità [0,25, 4] tetto durata,
  aggiornamento >10 min ignota, velocità 0/anomala solo aggiornata ≤3 s, durata ≤0 ignota e
  posizione oltre durata+30 s = durata inaffidabile ignota. Baseline PRE in `startPlayback`
  dopo risoluzione pacchetto, prima di comandi e riga TRY, usabile con identità e vincente
  anche se differisce da LAST; LAST = ultimo PLAYING/PAUSED della sessione seguita in
  `MusicController`, aggiornato da `onMetadataChanged` (sola istantanea, nessun trigger) e
  `onPlaybackStateChanged`/aggancio (semantica onState ed errore N° 41 intatti), mai
  STOPPED/NONE/ERROR, valido stesso pacchetto, età ≤24 h, stessa generazione diagnostica ed
  epoca sale, azzerato a «Ferma»/onDestroy/cambio app seguita/revoca accesso; nessuna baseline
  = `NUNK_NOBASE` comunque. PRE e LAST-pausa confronto pieno sulla finestra tentativo +
  osservazione, LAST-play grossolano (solo RST dopo ≤10 s/confronto ≥120 s, BACK delta <−120 s,
  altrimenti UNKPOS, mai SAME_POS). Osservazione armata in `finishPlaying` solo comandato +
  accesso, token dedicato con attemptSeq/pacchetto/baseline/istanti/generazione: stadio 1 +5 s
  conclusivo solo stesso coerente/indietro/avanti (e NOBASE), stadio 2 +15 s per DIFF/RST/
  sconosciuti/incompleti, solo esito finale in una riga; PAUSED dopo accettabile,
  STOPPED/ERROR/assente finale UNK_NOAFTER, altra app in riproduzione OTHER_APP; annullamento
  senza riga a nuovo tentativo/«Ferma»/onDestroy/chiamata/inizio quiet/perdita uscita/cambio
  app/revoca/azzeramento diagnostica, nessun wake lock (solo postDelayed), `log` + `flushLog`
  con generazione del buffer. Identità: id+testo uguali SAME_ID, id diverso/testo uguale
  ID_UNSTABLE stesso, id uguale/testo diverso ID_REUSED non provata, entrambi diversi DIFF_ID
  salvo fine naturale; solo id debole, solo testo titolo obbligatorio, artista entrambi deve
  coincidere, artista da una parte titolo+durata, durate entrambe con scarto >max(2 s, 1%) =
  UNK_DURDIFF, assente UNK_NOIDENT, ambigua UNK_AMBIG; normalizzazione NFKC, minuscolo
  locale-indipendente, spazi compattati, trim, tetto scansione 1024/campo, senza rimuovere
  feat/remaster/punteggiatura. Posizione stesso brano: SAME_POS delta in [−10 s, finestra+40 s],
  RST dopo ≤10 s/confronto ≥60 s/delta ≤−50 s, BACK delta <−10 s non RST, FWD oltre
  finestra+40 s; residuo confronto ≤finestra+15 s e altro brano = NEXT_ENDED, stesso brano con
  residuo piccolo e dopo piccolo = SAME_POS repeat-one; live con durate entrambe ignote e
  posizione ignota/>12 h = SAME_*_LIVE; testi «osservato», mai accusa. Privacy: titolo/artista/
  mediaId mai persistiti, in log Android, registro, stato o notifica, solo input transitorio in
  `MusicController`; in memoria solo SHA-256 con sale casuale di processo 16 byte SecureRandom
  mai persistito e hash mai scritti, epoca nuova a controller ricreato (baseline non
  confrontabili = UNK_NOIDENT), hash anche per mediaId; riga solo pacchetto, codice e fascia
  (detail prefisso P/L/N + esito ≤16, AMLOG1 invariato; value fascia |delta| 1 ≤10 s, 2 ≤30 s,
  3 ≤2 min, 4 ≤10 min, 5 ≤60 min, 6 oltre, altrimenti 0; RST fascia della posizione persa),
  niente posizione assoluta. Test JVM `TrackResumePolicyTest` (posizione effettiva, matrice
  identità/posizione, confini restart/repeat/fine naturale/LAST/live/baseline/codici/fasce) e
  `EventLogFormatTest`; guardie in `scripts/test_track_resume.py` (chiavi metadata solo in
  `MusicController`, nessun seek/skip/playFromMediaId, nessuna variabile titolo/artista/mediaId
  in log/registro/prefs/stato, guardie HAS+accesso prima dell'istantanea, detail policy =
  `EventLogFormat`, nessun manifest/prefs/stringhe). Resta prova su Pixel 9a e decisione di
  Lorenzo su un'eventuale azione correttiva futura: punto non spuntato.
- `CompanionWakePolicy.kt` (pura e testata), `CompanionWakeManager.kt`, `CompanionWakeService.kt`:
  risveglio opzionale quando un dispositivo Bluetooth associato con Android (CompanionDeviceManager,
  da Android 12) è vicino (chiave `companion_wake_enabled` in `alwaysmu_devices`): solo con servizio e
  opzione attivi, `ACTION_CHECK_NOW` col motivo RESTART (non toglie l'attesa all'avvio). Permessi
  `REQUEST_OBSERVE_COMPANION_DEVICE_PRESENCE` e `REQUEST_COMPANION_START_FOREGROUND_SERVICES_FROM_BACKGROUND`.
  `CompanionWakeService` è esportato (in `scripts/componenti-esportati.json` per entrambi i flavor) ma
  protetto da `BIND_COMPANION_DEVICE_SERVICE`: solo il sistema può collegarsi.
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

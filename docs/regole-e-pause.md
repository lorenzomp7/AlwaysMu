# Regole e pause

Dettagli spostati così come sono da `AGENTS.md` (sezione «Struttura», 13/12/2026): uscita audio, pause, tolleranza alla connessione, «chiedi alla connessione», wake lock, controlli a riposo, chiamate e fasce di silenzio.
Percorsi relativi a `app/src/main/java/com/alwaysmu/app/` salvo indicazione diversa.

- `OutputPolicy.kt`: uscita audio (Bluetooth, cablata, modalità auto/Android Auto, altoparlante), quando avviare o mettere in pausa, sorveglianza di 20 s dopo la perdita di cuffie o auto; pura e testata.
- `SnoozePolicy.kt`, `PauseDetector.kt`: pausa temporanea dalla notifica (15 min, 1 h, fino alla connessione) e riconoscimento della pausa dell'utente con pausa automatica (nella completa dalla sessione seguita; il flusso audio solo dopo un avvio di AlwaysMu o una ripartenza da sola dopo la connessione, `PauseArming`, con la prima fermata entro 15 s dall'avvio con un comando; una pausa dell'utente durante una pausa a tempo la allunga); allarme di fine pausa a tempo (Piano N° 18 residuo: `alarmAtMs` = scadenza elapsedRealtime, null se «fino alla connessione», scaduta o stantia oltre il massimo; `shouldRearm` con sentinella `ALARM_UNKNOWN_MS` come `QuietHoursPolicy`, `isAlarmArmed` solo alla scadenza attiva; in `QuietAndSnoozeAlarms` (Piano N° 69, passo 6.3; AlarmManager e PendingIntent restano nel servizio, dietro l'host) armamento idempotente unico punto `syncSnoozeAlarm` — pausa manuale, conferma automatica, «Riprendi ora», «fino alla connessione», fine pausa alla connessione (pausa manuale rimasta: allarme intatto), avvio del servizio con pausa valida dello stesso boot, ogni controllo con scarto stantia/altro boot — allarme inesatto `setAndAllowWhileIdle` ELAPSED_REALTIME_WAKEUP alla scadenza, PendingIntent al servizio `ACTION_SNOOZE_END` motivo RESTART request code 10 (quiet = 9), `FLAG_IMMUTABLE`, nessun permesso di allarme esatto, cancellato a «Ferma»/`onDestroy` e alla consegna a controllo fermo senza riaccenderlo; consegna = solo risveglio, controllo fresco con tutte le guardie e priorità invariata (chiamata > pausa dopo la perdita > pausa temporanea > silenzio > errore di sessione/conferma > uscita, attesa all'avvio, rete, domanda; nessun bypass quiet/chiamata/«chiedi»), se la pausa si è allungata il controllo riarma alla nuova scadenza e non avvia; formato preferenze invariato, nessuna chiave nuova; ritardo Doze possibile, mai anticipo sulla scadenza); pure e testate, guardie in `scripts/test_snooze_alarm.py`.
- `ConnectGrace.kt`: finestra di tolleranza dopo la connessione di cuffie o auto (0–30 s, almeno 10 s con le app che riprendono da sole), filtro dei doppioni di connessione (3 s), ingresso in modalità auto come connessione, ricollegamento entro 5 s che non toglie la pausa (`AddedOutput`), avvio del servizio entro 5 min dal boot con un'uscita esterna come connessione di avvio (non azzera il backoff); una connessione vera azzera il backoff delle aperture; pura e testata.
- `ConnectionTimingPolicy.kt`, `DeviceTimings.kt` (Piano N° 17): finestra di connessione per dispositivo, non per app: mediana delle ultime 10 partenze da sole (`FIRST_NOTE` SELF, dal minimo di 3) + 2 s, limitata tra 3 e 20 s alla lettera (niente minimo di 10 s per le app che riprendono da sole); l'attesa fissata a mano nel profilo (campo «Attesa dopo la connessione») vince, poi l'imparata, poi la generale; la soglia di armamento della pausa resta la generale. Le misure (SELF e CMD, `OTHER`, `UNKNOWN` e `LATE` escluse; le CMD sono salvate ma non entrano nel calcolo) stanno nel file `alwaysmu_devices` (escluso dal backup) alla chiave `device_timings`, formato `AMDT1` (una riga `tipo|ultimi 2 byte|self|cmd|nome`, valori in ms, al massimo 10 per tipo e 20 dispositivi); il formato AMDEV non cambia. Nella standard le SELF arrivano solo col pacchetto riconosciuto (broadcast di Spotify): senza, l'apprendimento resta fermo. «Dimentica» toglie anche le misure (non «Azzera diagnostica»). Nessuna misura (né SELF né CMD) se la musica suonava già alla connessione (`DeviceTimings.recordKey`: la prima nota arriverebbe a fine finestra); l'attesa a mano non vale per l'altoparlante. Pura e testata.
- `AskOnConnectPolicy.kt`: «chiedi alla connessione» (Piano N° 25; dal Piano N° 69, passo 6.4, episodio, attese, lampo e cancello `askGateThenStart` stanno in `AskOnConnectFlow`, che il servizio crea in `onCreate`; costruzione e invio della notifica restano nel servizio): episodio solo in memoria armato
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
  partita da sola chiude); «Avvia musica» chiude e ricontrolla, «Non ora»/swipe sopprimono gli
  avvii fino alla riconnessione, cioè finché il dispositivo resta collegato; la domanda non scade
  (nessun timeout: senza risposta resta in attesa e non parte nulla, voce 25 rev. G3) (uscite: «Riprendi ora», scollegamento vero, opzione spenta,
  musica a mano); uno scollegamento breve (rimozione/noisy, ricollegamento entro 5 s `RECONNECT_BLIP`)
  conserva episodio e notifica senza avviare sull'uscita di ripiego, anche dopo un
  «Non ora» (oltre la finestra chiude e ricontrolla; CPU sveglia durante il lampo); audio spostato su
  altoparlante/altro già collegato senza evento recente (cambio instradamento visto in `refreshOutput`)
  chiude subito l'episodio e ricontrolla; notifiche o canale disattivati = fail-closed; mai il nome del dispositivo, solo
  tipo d'uscita e app; pura e testata. Notifica sul canale `ask_on_connect` (id 3), azioni
  `ACTION_ASK_PLAY`/`ACTION_ASK_SKIP` con id episodio, `deleteIntent` = «Non ora»; tre pulsanti
  «Avvia musica», «Non ora», «Apri app» (solo se l'app ha un'attività di avvio).
- `WakePolicy.kt`: quando tenere il wake lock e `waitStatus` (Piano N° 18: in attesa di un'uscita lo stato è
  «Risparmio: in attesa di un dispositivo», `status_saving_wait`, in app e notifica; il lampo di
  «chiedi» tiene «In attesa di cuffie o auto»); wake lock rilasciato (in attesa di un'uscita, con la pausa
  «fino alla connessione», in attesa di risposta a «chiedi alla connessione» o dopo un «Non ora»
  (`askHold`), in una fascia di silenzio (`quietHold`, Piano N° 16) e con la pausa a tempo il cui
  allarme di fine pausa è armato (`timedSnoozeHold`, Piano N° 18; il servizio lo passa solo
  senza tetto al volume attivo sul dispositivo), salvo lavoro in corso — tentativo, sorveglianza
  dopo una perdita, conferma di pausa, chiamata; senza allarme armato la pausa a tempo lo tiene
  come prima); pura e testata.
- `IdleCheckPolicy.kt`: prossimo controllo a riposo: nessuno in una fascia di silenzio (`quietHold`,
  Piano N° 16, priorità massima anche su tetto e chiamata: risveglia l'allarme di fine fascia),
  con la pausa «fino alla connessione» o con `askHold` (Piano N° 25; lo risveglia l'evento di
  sistema: connessione, risposta, scollegamento) e con la pausa a tempo con allarme
  armato (`timedSnoozeAlarmArmed`, Piano N° 18: risveglia l'allarme alla scadenza); eccezioni
  periodiche in pausa a tempo alla cadenza pianificata attuale (ogni intervallo, l'ultimo alla
  scadenza: `SnoozePolicy.nextCheckDelayMs`): tetto al volume attivo sul dispositivo
  (`capPollNeeded`, Piano N° 29) e chiamata sotto Android 12 senza listener
  (`callRequiresPolling`); senza allarme armato la pausa a tempo segue la cadenza pianificata
  come prima, controllo lento (60 s) in attesa d'uscita o con `DEVICE_OFF`; con la sessione
  seguita che suona (`watchedSessionPlaying`, Piano N° 15) il controllo ordinario è ×4 l'intervallo,
  nessun effetto sugli altri rami; pura e testata.
- `AfterCall.kt`: chiamate (modi audio, attesa di 4 s dopo la fine, controllo ogni 5 s in chiamata
  sotto Android 12); pura e testata.
- Aggiornamento del 13/12/2026 (Piano N° 16, 1777b04): fasce di silenzio per dispositivo.
  `QuietHoursPolicy.appliesTo(quiet, ignoreQuietHours)` (pura e testata); in `QuietAndSnoozeAlarms` (Piano N° 69, passo 6.3)
  `isQuietFor(key)` = fascia attiva e dispositivo senza «Ignora le fasce di silenzio» (campo `quiet`
  di AMDEV8) e `isQuietNow()` (nel servizio una delega di una riga) chiama `isQuietFor(activeKey)`; riga QUIET e allarme restano della
  fascia. Interruttore «Ignora le fasce di silenzio» in «Dispositivi».
- Aggiornamento del 13/12/2026 (Piano N° 16, b80fd09): «Fasce di silenzio» come **elenco di fasce**
  (fino a 6), ognuna con orari e giorni. `QuietHoursPolicy` (pura): `QuietWindow` (inizio, fine,
  giorni del giorno d'inizio, regola della mezzanotte di sempre) e `QuietSchedule` (interruttore +
  fasce, `MAX_WINDOWS` = 6); `isQuiet` = almeno una fascia attiva; `nextTransitionMs` sui confini
  di tutte le fasce e sui salti del fuso, con fasce che si toccano o si sovrappongono unite;
  `quietUntilMs` per «fino alle HH:MM»; `isValid`; `fromLegacy`. `QuietScheduleCodec.kt`: chiave
  `quiet_hours_windows`, intestazione `AMQH1` e righe `inizio;fine;giorni`, righe invalide
  scartate, al massimo 6. Conversione: senza la chiave nuova la fascia singola salvata
  (`quiet_hours_*`) diventa la prima e unica, con i suoi giorni (deviazione dichiarata: i giorni
  scelti si conservano invece di forzarli tutti); `setQuietSchedule` scrive anche le chiavi
  vecchie. In `QuietAndSnoozeAlarms` solo `quietStateNow` e `isQuietFor` usano l'elenco; anche riquadro rapido
  e controllo di compatibilità lo leggono. Interfaccia nelle opzioni avanzate: interruttore
  «Fasce di silenzio» con il sottotitolo (Piano N° 61), «Fasce: N di 6», una riga per fascia
  (`item_quiet_window.xml`) con «Modifica fascia» ed «Elimina fascia», «Aggiungi fascia», dialogo «Fascia di
  silenzio» con i TimePicker e i giorni come chip Lu…Do (48dp). Nomi (Piano N° 16, f7ed889):
  «Fasce di silenzio» la sezione, «Fascia di silenzio» la singola fascia, stato e riquadro
  «Fascia di silenzio fino alle HH:MM», registro «Fascia di silenzio: inizio/fine…»; guardia
  `scripts/test_testi_piano.py` (mai «ore di silenzio» nei testi). Il salvataggio mostra
  «Fascia di silenzio salvata» senza azione; «Elimina fascia» agisce subito, senza conferma, con
  «Fascia eliminata · Annulla» (Piano N° 60, `SnackbarPolicy.canUndoQuietSchedule`). Test `QuietScheduleTest`. La
  descrizione qui sotto è quella della fascia singola, che resta come prima fascia convertita.
- `QuietHoursPolicy.kt`: fascia di silenzio (Piano N° 16), una fascia opt-in spenta di default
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
  «Riprendi ora», «Avvia» di «chiedi alla connessione» non avviano nella fascia e la domanda non si
  presenta mai lì: ARMED/DECLINED restano, il consenso parte a fine fascia), musica in
  riproduzione mai fermata (contabilità e stato come sempre), pausa dopo la perdita attiva, tetto
  al volume (N° 29) applicato solo ai controlli innescati da eventi nella fascia (nessun controllo
  periodico lì: un volume alzato a mano sopra il tetto può restare così fino al prossimo controllo
  o alla fine della fascia), «mantieni volume» sospeso, pausa automatica dell'utente soppressa
  (`confirmAutoSnooze(quiet)`) e pause manuali possibili, tentativo a cavallo annullato al primo
  passo (guardie in `runCheck`, `postAttempt`, `decide`/`onBrowserResult` della ripresa e
  all'ingresso di `startPlayback`/`askGateThenStart` di `AskOnConnectFlow`); priorità del controllo: chiamata > pausa
  dopo la perdita > pausa temporanea > silenzio > errore di sessione/conferma di pausa > uscita,
  attesa all'avvio, rete, domanda. Ogni salvataggio o interruttore in «Come funziona il controllo» (dopo «Aspetta
  la connessione») ricontrolla subito a servizio attivo.

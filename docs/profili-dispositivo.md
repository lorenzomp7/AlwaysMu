# Profili per dispositivo

Dettagli spostati così come sono da `AGENTS.md` (sezione «Struttura», 13/12/2026): formato dei profili e schermata «Dispositivi».
Percorsi relativi a `app/src/main/java/com/alwaysmu/app/` salvo indicazione diversa.

- `DeviceProfiles.kt`: profili per dispositivo (Piano N° 10). Chiave tipo B/W/C/S + nome + ultimi
  2 byte dell'indirizzo; formato AMDEV1/AMDEV2/AMDEV3/AMDEV4/AMDEV5/AMDEV6/AMDEV7/AMDEV8 nel file `alwaysmu_devices` (chiave
  `device_profiles`, escluso dal backup, al massimo 20 dispositivi e nomi di 40 caratteri; nello stesso
  file, chiave `device_timings`, le misure «connessione -> prima nota» di `DeviceTimings`, formato AMDT1, Piano N° 17); uscita attiva
  (instradata, poi ultima collegata); regola «per dispositivo, altrimenti globale»; `DEVICE_OFF`;
  l'altoparlante attivo = «Avvia la musica su»; «apri l'app prima» scelta manuale tri-stato per profilo
  (Piano N° 24: null = generali, sì, no; anche altoparlante; dal 13/12/2026 anche
  auto-apprendimento con `CallLikeLearnPolicy`, solo da null, vedi docs/avvio-e-comandi.md), scritta in
  AMDEV2 solo se almeno un profilo la imposta; «chiedi alla connessione» per profilo (Piano N° 25: scelta «Alla connessione: Automatico / Chiedi»
  in un pulsante con due voci, Automatico di default, solo uscite esterne, mai altoparlante), scritta in AMDEV3 (`ask` 0/1 dopo `open`)
  solo se almeno un profilo non altoparlante la accende (il solo altoparlante con ask acceso resta
  AMDEV2/AMDEV1 secondo `open`; in lettura un ask 1 sull'altoparlante si normalizza a spento),
  altrimenti AMDEV2/AMDEV1 come prima; tetto al volume opt-in per profilo (Piano N° 29:
  `maxVolumePercent` null = nessun tetto, indipendente dal volume proprio, anche altoparlante;
  `resolve` espone il volume già min(scelto, tetto) e `capsVolume` solo con `ALLOW` fuori
  chiamata/squillo, mai DEVICE_OFF/WAIT/HOLD, attivo anche in snooze come «mantieni»: in pausa
  a tempo è l'eccezione periodica al Piano N° 18 (`capPollNeeded`, cadenza pianificata attuale
  e wake lock tenuto, così un volume alzato a mano sopra il tetto si abbassa anche a schermo
  spento; in una fascia di silenzio solo ai controlli da eventi, come prima), scritto in AMDEV4 (`max` `-`/0–100 dopo `ask`) solo se almeno un profilo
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
  spento di default, per tutte le uscite esterne (Bluetooth, auto, cablato), mai l'altoparlante,
  nessuna rilevazione automatica, indipendente dal
  volume proprio), scritto in AMDEV7 (`nudge` 0/1 dopo `disc`) solo se almeno un profilo
  di un'uscita esterna lo accende, altrimenti formati precedenti byte-identici (in lettura
  un nudge 1 sull'altoparlante si normalizza a spento, fuori da 0/1 scarta la riga;
  downgrade: una versione vecchia non legge AMDEV2/AMDEV3/AMDEV4/AMDEV5/AMDEV6/AMDEV7,
  rubrica vuota e sovrascritta alla prima scrittura); pura e testata.
  Aggiornamento del 13/12/2026: `AMDEV8` aggiunge dopo `nudge` i campi `ramp` e `home`
  (`-`/`0`/`1`: salita graduale e ritorno alla Home, `-` = generali), `quiet` (`0`/`1`, «ignora
  le fasce di silenzio», spento di default), `empty` (`-`/`0`/`1`/`2` = niente/niente/riproduci
  qualcosa/playlist: senza scelta, `-`, vale Niente; `0` si legge ancora e al primo salvataggio da
  «Dispositivi» diventa `-`) ed `euri` (`-` o URI della playlist in base64url senza padding, al massimo
  512 caratteri): `kind|addr|en|app|vol|enf|grace|open|ask|max|save|disc|nudge|ramp|home|quiet|
  empty|euri|name`. Si scrive solo se un profilo usa questi campi, altrimenti i formati
  precedenti restano byte identici; un valore fuori intervallo scarta la riga, un `euri` non
  valido toglie solo l'azione. `DeviceProfile` ed `EffectiveSettings` hanno `gradualVolume`,
  `homeReturn`, `ignoreQuietHours`, `emptyAction`, `playlistUri` con la regola «per dispositivo,
  altrimenti generali». Il tetto del testo salvato (`DeviceProfileCodec.MAX_RAW_CHARS`) è
  16 000 caratteri.
- Aggiornamento del 13/12/2026 per «Dispositivi»: due righe nuove a 3 stati come «apri l'app
  prima» (come le generali, sì, no): «Alza il volume gradualmente: %1$s» (Piano N° 28) e «Dopo l'avvio
  torna alla Home: %1$s» (Piano N° 40, con nota sul limite: senza l'accesso ai dati di utilizzo non si torna all'app di prima); `DeviceRows.edited` conserva
  i campi AMDEV8. Poi (stesso giorno): interruttore «Ignora le fasce di silenzio» (Piano N° 16,
  campo `quiet`) e riga «Niente da riprendere: %1$s» (Piano N° 13, 8d8b874; prima «Se non c'è niente da riprendere», accorciata dalla voce 61) con tre
  scelte (Niente, Riproduci qualcosa, Apri una playlist: `DeviceRows.EMPTY_CHOICES`; senza
  scelta salvata si mostra «Niente», `emptyShown`; «Niente» si salva come `-`, così le righe
  AMDEV restano identiche; `0` e `-` si vedono uguali (il riassunto non mostra niente per tutti
  e due). Downgrade: una versione precedente legge `-` come «come le generali» (la vecchia
  casella per app) e `0` come niente; dopo un salvataggio da «Dispositivi» un `0` diventa `-`,
  quindi tornando a una versione vecchia un dispositivo con «Niente» torna a seguire la casella
  per app, che la versione nuova non legge più; Piano N° 13); con «Apri una
  playlist» si apre il campo dell'indirizzo e «Usa questa playlist» lo accetta solo se `PlaylistUriPolicy` lo
  valida (errore sul campo, finestra aperta). Al salvataggio `DeviceRows.emptyToSave` tiene la
  scelta dell'utente se cambiata, altrimenti quella del file (Niente sempre come nessuna scelta);
  l'URI solo con la playlist e solo se valido (campi `empty` ed `euri`). Il riassunto della riga mostra rampa, Home, fasce di silenzio e
  azione (3ea3821).
- `DeviceRows.kt` e `DevicesActivity.kt` (non esportata): schermata «Dispositivi», dove compaiono i
  nomi dei dispositivi (fuori di qui solo l'avviso privato «Per le cuffie X apro prima l'app» del
  Piano N° 24, con versione pubblica col tipo d'uscita sulla schermata di blocco, e lo stato live
  in memoria; lo stato salvato, la notifica fissa e il registro hanno il solo tipo) (righe con l'altoparlante sempre primo, app, «apri l'app prima»,
  volume «solo all'avvio / sempre» (scelta del profilo anche senza il volume proprio, Piano N° 11), nota di sorveglianza e «salva il volume cambiato a
  mano» (Piano N° 11, nascosti per l'altoparlante; avviso volume fisso se il dispositivo
  collegato ora lo è), volume alla disconnessione tri-stato «lascia com'è / ripristina /
  salva come mio» dopo «salva a mano» (Piano N° 30, nascosto per l'altoparlante, nota che
  spiega i due modi: ripristino del volume di prima tornando all'uscita precedente,
  volume finale come proprio), interruttore «Ri-sincronizza il volume alla
  connessione» per le uscite esterne vicino a «salva a mano» e volume alla disconnessione
  (Piano N° 43, nascosto solo per l'altoparlante, nota con la breve variazione udibile e
  «accendilo solo se suona a un volume diverso da quello mostrato», summary e undo
  Snackbar allineati), tetto al volume anche per l'altoparlante (Piano N° 29), attesa, «chiedi alla connessione» nascosta per l'altoparlante come l'attesa con avviso se le
  notifiche sono disattivate o il canale `ask_on_connect` ha importanza NONE, interruttore attivo
  sì/no; per l'altoparlante è «Avvia la musica su»);
  `DeviceRows` pura e testata.
- Aggiornamento del 13/12/2026 (Piano N° 60, 5cdbfd1): «Dimentica» e «Ripristina» (altoparlante)
  agiscono subito, senza finestra di conferma, con «Dispositivo dimenticato · Annulla» o «Scelte
  dell'altoparlante ripristinate · Annulla», mai il nome del dispositivo; dettagli di
  `restoreDevice` in docs/interfaccia.md (`SnackbarPolicy`). Testi del dialogo accorciati dalla
  voce 61 (docs/testi.md): «Volume sempre a ogni controllo», «Salva come volume proprio», «Tetto
  al volume proprio», «Alla connessione: Automatico / Chiedi», «Apri l'app prima di play: %1$s», con la
  spiegazione nei sottotitoli.

- Schermata di un dispositivo, «Attesa dopo la connessione» (Piano N° 17): il campo vuoto vale l'attesa
  imparata (nota «Imparata: N s, da M partenze da sole» o «Ancora da imparare: servono 3 partenze da
  sole»), altrimenti la generale; un numero scritto nel campo è il valore fissato a mano e la nota «Imparata» sparisce. «Dimentica»
  toglie anche le misure e «Annulla» le rimette.

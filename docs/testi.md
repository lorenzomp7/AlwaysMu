# Testi dell'interfaccia (Piano N° 61)

Cinque regole per ogni testo di `app/src/main/res/values/strings.xml`. Le regole
verificabili sono guardie in `scripts/test_strings.py` (§ Guardie). I testi imposti
alla lettera da altre voci del Piano restano come sono, anche se una regola
direbbe altro: li controlla `scripts/test_testi_piano.py` (per esempio «Nessuna
rete: riprendo quando torna», «Fascia di silenzio fino alle HH:MM», «Per le
cuffie X apro prima l'app: l'audio usciva come chiamata», «Attivo · Spotify in
riproduzione», i tre testi delle snackbar della voce 60 e il titolo «Avanzate» della
voce 59, controllato da `scripts/test_collapsible_sections.py`). Altri testi imposti
dall'Excel sono fissati altrove: «comandabile senza aprirla» e «App musicale predefinita del
telefono» (voce 42), «Dopo l'avvio torna alla Home» e il limite dei dati di utilizzo (voce 40),
«Pagina da aprire», il messaggio dello schema http o https e «e poi preme Play» (voce 33) dal
test JVM `StringheImposteTest`, in parte anche da `scripts/test_manifest.py` e
`scripts/test_home_return.py`. Le altre voci che impongono un testo sono la 1 («In attesa di
cuffie o auto»), la 7 («Copia», «Condividi», schermata «Registro»), la 10 («Dispositivi»), la 13
(«Niente»), la 39 (canale «Avvio»), la 41 («errore dell'app»), la 56 («Concedi»), la 58
(«Personalizza») e la 64 («Ferma» della scorciatoia).

## Le 5 regole

### 1. Etichetta di 2–5 parole

Pulsanti, caselle, interruttori, scelte, titoli di sezione e suggerimenti dei campi
hanno da 2 a 5 parole. Due sole eccezioni, entrambe in `scripts/test_strings.py`:

- (a) i testi di una parola imposti alla lettera dall'Excel di un'altra voce, con la voce e il
  testo fissati in `ETICHETTE_IMPOSTE_EXCEL`: «Annulla» e «Riprova» delle snackbar (60),
  «Concedi» (56), «Avanzate» (59), «Copia» e «Condividi» (7), «Ferma» della scorciatoia (64) e
  «Dispositivi» (10); più, in `ETICHETTE_LUNGHE_IMPOSTE`, «Accendi lo schermo per aprire
  l'app» (38, 6 parole, saltata solo dal massimo di parole). Gli altri testi imposti (voci 1, 13, 25, 39, 41, 57, 58, «%1$s non
  risponde» della 60) hanno già 2 o più parole o non sono etichette lette dalla guardia e li
  fissano altri test: `StringheImposteTest` («Avvia musica», «Non ora», «Apri app»,
  «Automatico», «Chiedi», «Personalizza», «Niente», «Dispositivi» del titolo, «In attesa di
  cuffie o auto» e «Avvio»), `test_first_run.py` («Più tardi», «Avvia AlwaysMu»),
  `test_snackbars.py` («%1$s non risponde») e `test_manifest.py` («errore dell'app»);
- (b) i simboli e le abbreviazioni con `contentDescription` completo: − e + dell'intervallo
  e i giorni Lu…Do delle fasce (`GLIFI_DESCRITTI`).

- Prima: «Salva il volume cambiato a mano come volume di questo dispositivo»
- Dopo: «Salva come volume proprio»

### 2. Spiegazione in un sottotitolo, mai tra parentesi

Quello che serve a capire un'opzione va nel sottotitolo sotto l'etichetta
(stringa `…_note`, TextView da 12sp), non tra parentesi nell'etichetta né
dentro una frase. Le parentesi restano solo nei formati tecnici composti in
codice (nome del dispositivo con tipo d'uscita e ultimi caratteri
dell'indirizzo), elencati con il motivo in `PARENTESI_AMMESSE`.

- Prima: «Controlla anche a schermo spento (consuma più batteria)»
- Dopo: etichetta «Controlla a schermo spento», sottotitolo «Consuma più batteria.»

### 3. Ogni errore dice cosa fare

Un errore o un esito non riuscito finisce con l'azione che lo risolve:
«riprova», «controlla …», «scegli …», «togli …».

- Prima: «L'indirizzo non deve contenere nome utente o password.»
- Dopo: «Togli nome utente e password dall'indirizzo.»

### 4. Le poche conferme rimaste sono domande

La voce 60 ha tolto le finestre di conferma: le azioni distruttive hanno
«Annulla» nella snackbar, o si compiono alla chiusura della snackbar se non
si possono disfare. Le poche conferme rimaste sono domande all'infinito.

- Esempio: l'attivazione di una pagina da aprire (voce 33), «Aprire questa
  pagina automaticamente?», con «Non attivare» e «Salva e attiva». Anche la
  domanda alla connessione: «Avviare %1$s?».

### 5. Niente simboli da leggere

Niente ●, ○, ✓, ⚠ o ⋮ nel testo: TalkBack li legge male o li salta. Lo stato
va a parole o con un'icona descritta (`contentDescription`).

- Prima: «● Attivo», «tocca ⋮ in alto a destra»
- Dopo: «Attivo · %1$s», «tocca il menu in alto a destra»

## Lista di controllo

Per ogni testo nuovo o riscritto, cinque domande sì/no (tutte «sì»):

1. L'etichetta ha da 2 a 5 parole, o è una delle eccezioni (a) e (b)?
2. La spiegazione sta in un sottotitolo e non tra parentesi?
3. Se è un errore, dice cosa fare?
4. Se è una conferma, è una domanda?
5. Niente simboli da leggere (●, ○, ✓, ⚠, ⋮), o c'è un'icona descritta?

Assorbe la voce 34: nessun «ogni 30 secondi» (guardia in `test_strings.py`).

## Guardie (`scripts/test_strings.py`)

Regole del Piano:

1. etichette da 2 a 5 parole: testo dei widget nei layout (Button, CheckBox,
   interruttori, RadioButton, Chip) e titoli di sezione (stile `SectionTitle`),
   pulsanti di dialoghi, snackbar e notifiche nel Kotlin, etichette delle
   scorciatoie (regola 1; le etichette composte in codice «Etichetta: %1$s»
   restano fuori). Il minimo di 2 parole ammette solo `ETICHETTE_IMPOSTE_EXCEL`
   (testo uguale a quello imposto, niente voci inerti) e `GLIFI_DESCRITTI`, che devono avere
   `contentDescription` nel layout;
2. niente parentesi nei valori, salvo `PARENTESI_AMMESSE` (regola 2);
3. niente ● ○ ⚠ ✓ ⋮ (regola 5);
4. nessun «ogni 30 secondi» in `strings.xml` e in `README.md` (voce 34).

Le regole 3 e 4 non si possono verificare con un test: si controllano in
revisione.

Regole tipografiche:

5. valori non vuoti, nomi unici;
6. niente `...` e niente virgolette dritte `"` nei valori;
7. niente spazi iniziali, finali, doppi o anomali (tab, NBSP), né spazio
   prima della punteggiatura; per … lo spazio è respinto solo dopo lettera,
   cifra o placeholder (eccezione: la forma «, …» dei `device_label_*`);
8. placeholder solo `%%` / `%N$s` / `%N$d`, indici contigui, tipo coerente;
9. intervalli con lineetta (spaziata tra numeri e placeholder, attaccata
   tra orari), mai `-` o `—`;
10. unità `s` / `min` / `h` / `ms` spaziate dal numero o dal placeholder,
   percentuale attaccata;
11. nessun `setStatus("…")` scritto nel Kotlin di `MusicWatchdogService.kt` né delle classi tolte
    dal servizio (`QuietAndSnoozeAlarms.kt`, `AskOnConnectFlow.kt`, `ServiceNotifier.kt`):
    l'allowlist è vuota, ogni testo di stato sta in `strings.xml`.

## Dove stanno i testi

- Testi in italiano in `res/values/strings.xml`; layout e manifest li
  richiamano con `@string/…`.
- Restano nel Kotlin i testi del registro «Ultimi comandi» (`EventLogFormat`
  in `EventLog.kt`, logica pura testata) e le formattazioni pure: unità di
  `Prefs.formatInterval`, giorni e riepilogo di `QuietHoursPolicy`, durate di
  `EventLogFormat.duration`, separatori « · » e « → » composti in codice.
- I nomi delle stringhe sono in inglese tecnico con prefisso di area
  (`status_`, `perm_`, `device_`, `tile_`, `quiet_`, `notif_`…); le
  descrizioni per TalkBack finiscono in `_cd`, i sottotitoli in `_note`.

## Tono e persona

- All'utente si dà del **tu**: imperativi per le azioni («Scegli», «Apri»,
  «Tocca», «Concedi») e possessivi («una tua pausa», «resta il tuo»).
- Lo stato parla in **prima persona** come AlwaysMu: «non avvio la musica»,
  «aspetto la tua risposta», «riprovo». Le descrizioni dei permessi parlano
  di AlwaysMu in terza persona: «Così AlwaysMu può aprire l'app musicale…».
- Niente punti esclamativi. Il punto interrogativo solo nelle domande.

## Terminologia

| Concetto | Forma in uso |
|---|---|
| Il servizio in primo piano | «controllo» ovunque: azioni, stati e titolo di sezione («Avvia controllo», «Controllo fermato», «Come funziona il controllo»); «servizio» non compare nei testi |
| Uscita audio generica | «cuffie o auto» negli stati; «dispositivo» nella schermata Dispositivi e nelle domande alla connessione; «Avvia la musica su» è l'etichetta dell'altoparlante |
| App da avviare | «app musicale» nelle etichette, «app scelta» nell'introduzione |
| Pausa temporanea | «pausa» con durata («Pausa 15 min», «In pausa fino alle…»); «Riprendi ora» per uscirne |
| Fasce orarie senza avvio | «Fasce di silenzio» la sezione, «Fascia di silenzio» la singola fascia (voce 16) |
| Attesa dopo la connessione | «attesa» («Attesa dopo la connessione», frammento «attesa %1$s») |
| Limite di volume per dispositivo | «tetto» («Tetto al volume proprio», «tetto volume %1$d%%») |
| Tasto di riproduzione | «play» minuscolo nel discorso; `PLAY` / `PLAY_PAUSE` maiuscoli solo come nome tecnico del tasto |
| Impostazioni non specifiche | «impostazioni generali» («Come le impostazioni generali, %1$s») |

Prestiti e nomi tecnici restano com'è d'uso Android: Bluetooth, USB, jack,
background, Info app, «Non disturbare». `AlwaysMu` sempre con questa grafia.

## Maiuscole, punteggiatura, numeri

- Maiuscola iniziale (stile frase) per etichette, pulsanti, titoli e stati;
  minuscola per i **frammenti** che si compongono in una frase più grande
  («app %1$s», «volume %1$d%% sempre», «sì» / «no»).
- **Punto finale** solo nelle descrizioni complete (sottotitoli, perché dei
  permessi, introduzione); etichette, pulsanti e stati non lo hanno.
- **Due punti** tra situazione e conseguenza o tra etichetta e valore:
  «Chiamata in corso: non avvio la musica», «Volume musica: %1$d%%».
- **Citazioni** con «…»; apostrofo dritto escapato in XML (`l\'app`).
- **Reticenza** con … (un carattere): «Altra app…», «Avvio controllo…».
- «·» separa i campi composti: «Attivo · %1$s», «App: %1$s · volume %2$d%%».
- Cifre per quantità e durate («3 fallimenti di fila»); unità abbreviate
  spaziate («15 min», «10 s»); percentuale attaccata («%1$d%%»); intervalli
  in parole nei campi e negli errori («da 0 a 30», «tra 0 e 120»), con la
  lineetta solo tra orari («23:00–07:00»).
- Orari in formato 24 ore `HH:mm`, con articolo: «fino alle %1$s».
- Placeholder sempre posizionali e tipizzati (`%1$s`, `%2$d`); il commento
  XML sopra la stringa dice cosa sono quando non è ovvio (tipo d'uscita, mai
  il nome del dispositivo: voci 10 e 25).

## Le 49 stringhe di partenza (strings.xml al 1/12/2026, 2831e53)

Colonne: numero, nome, testo di allora, testo di oggi, regole applicate. «invariata»: già a norma.

| # | nome | testo di allora | oggi | regole |
|---|---|---|---|---|
| 1 | `app_name` | AlwaysMu | invariato (nome proprio) | |
| 2 | `intro` | A intervalli regolari AlwaysMu controlla… | invariata | |
| 3 | `section_app` | App musicale | invariata | |
| 4 | `app_menu_hint` | App da avviare | invariata | |
| 5 | `app_menu_note` | Nel menù ci sono le app musicali installate. Non installate: %1$s. | App note non installate: %1$s. (sottotitolo) | 2 |
| 6 | `other_app` | Altra app… | tolta dalla voce 63 | |
| 7 | `other_app_selected` | Altra app: %1$s | invariata | |
| 8 | `other_app_title` | Scegli l'app da avviare | invariata | |
| 9 | `not_installed` | %1$s (non installata) | %1$s, non installata | 2 |
| 10 | `section_volume` | Volume | Volume della musica | 1 |
| 11 | `volume_label` | Volume musica: %1$d%% | invariata | |
| 12 | `enforce_volume` | Mantieni questo volume ad ogni controllo (altrimenti …) | Volume sempre a ogni controllo, con `enforce_volume_note` | 1, 2 |
| 13 | `apply_volume` | Applica volume ora | invariata | |
| 14 | `volume_applied` | Volume impostato al %1$d%% | invariata | |
| 15 | `volume_failed` | Impossibile cambiare il volume (modalità Non disturbare?) | Volume non cambiato: controlla la modalità Non disturbare e riprova | 2, 3 |
| 16 | `section_permissions` | Permessi | Per funzionare bene (voce 56) | |
| 17 | `restricted_hint` | … apri Info app → tocca ⋮ in alto a destra … | `perm_restricted_hint`: ⋮ diventa «il menu in alto a destra» | 5 |
| 18 | `open_app_info` | Apri Info app (per sbloccare i permessi) | `perm_restricted_open`: Apri Info app | 2 |
| 19 | `perm_notif_access` | Concedi accesso alle notifiche (consigliato: …) | `perm_notif_access_title` e `_why` | 1, 2 |
| 20 | `perm_notif_access_ok` | ✓ Accesso alle notifiche concesso | `perm_state_done` «concesso» con icona descritta | 5 |
| 21 | `perm_overlay` | Concedi "Mostra sopra altre app" (serve per …) | `perm_overlay_title` e `_why` | 1, 2 |
| 22 | `perm_overlay_ok` | ✓ "Mostra sopra altre app" concesso | `perm_state_done` | 5 |
| 23 | `perm_battery` | Disattiva ottimizzazione batteria (evita che …) | `perm_battery_title` e `_why` | 1, 2 |
| 24 | `perm_battery_ok` | ✓ Ottimizzazione batteria disattivata | `perm_state_done` | 5 |
| 25 | `keep_awake` | Controlla anche a schermo spento (consuma più batteria) | Controlla a schermo spento, nota «Consuma più batteria.» | 2 |
| 26 | `section_service` | Servizio | Come funziona il controllo | 1, D2-b |
| 27 | `interval_label` | Controllo ogni: %1$s | invariata | |
| 28-31 | `interval_hint`, `interval_set`, `interval_invalid`, `interval_saved` | Secondi (10 – 3600), Imposta, … | tolte dalla voce 58: chip, salvataggio immediato, `interval_value` «Ogni %1$s» | |
| 32 | `open_app_first` | Apri l'app musicale prima di premere play (porta l'app …) | Apri l'app prima di play, con `open_app_first_note` | 1, 2 |
| 33 | `start_output_label` | Avvia la musica su | invariata | |
| 34 | `start_output_external` | Solo Bluetooth e cuffie (auto, cuffie, jack, USB) | Solo Bluetooth, jack e USB | 2 |
| 35 | `start_output_any` | Anche l'altoparlante del telefono | invariata | |
| 36 | `status_wait_output` | In attesa di cuffie o auto | invariata (voce 1) | |
| 37 | `status_hold_after_noisy` | Cuffie o auto scollegate: non riavvio … | invariata | |
| 38 | `status_paused_on_loss` | Cuffie o auto scollegate: musica messa in pausa | invariata | |
| 39 | `status_in_call` | Chiamata in corso: non avvio la musica | invariata | |
| 40 | `start_service` | Avvia controllo | invariata | |
| 41 | `stop_service` | Ferma controllo | invariata | |
| 42 | `check_now` | Controlla ora | invariata | |
| 43 | `status_running` | ● Attivo\n%1$s | Attivo · %1$s (voce 55) | 5 |
| 44 | `status_stopped` | ○ Fermo\n%1$s | Fermo · %1$s | 5 |
| 45 | `no_status` | Nessun controllo ancora eseguito | invariata | |
| 46 | `channel_name` | Controllo musica | invariata | |
| 47 | `notif_starting` | Avvio controllo… | invariata | |
| 48 | `notif_title` | AlwaysMu · %1$s · volume %2$d%% · ogni %3$s | invariata (testo composto) | |
| 49 | `stop` | Ferma | Ferma controllo | 1 |

## Decisioni

Risposte di Lorenzo del 14/12/2026 alle cinque questioni rimaste aperte:

1. **Genere di AlwaysMu**: maschile ovunque («AlwaysMu aggiornato», nello stato e nel registro).
2. **Servizio, controllo, fermo, spento**: «controllo» ovunque: sezione «Come funziona il
   controllo», stato «Controllo fermato», riquadro rapido «Fermo» al posto di «Spento».
3. **«Cuffie o auto» negli stati**: tenuto com'è (voce 1), anche se esclude le casse che la
   schermata Dispositivi elenca. Nessuna modifica.
4. **Persona negli stati**: prima persona per le azioni («non avvio», «riprovo»), impersonale
   per le attese («In attesa di cuffie o auto»). Nessuna modifica.
5. **Audio «chiuso» da chiamata**: `open_app_first_note` e `device_open_first_note` usano la
   frase della voce 24: «evita che l'audio esca come una chiamata».

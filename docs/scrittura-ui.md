# Scrittura dell'interfaccia (Piano N° 61)

Regole descrittive ricavate dall'audit delle 254 stringhe di
`app/src/main/res/values/strings.xml` e dei testi visibili ancora hardcoded nel
codice Kotlin (HEAD `3a9d0fe`). Descrivono le convenzioni maggioritarie già in
uso: non sono una riscrittura. Le incongruenze trovate sono classificate in
fondo (§ Audit) e **non** sono state corrette, tranne le micro-correzioni
meccaniche elencate lì (tre stringhe e le citazioni allineate). Le sole
regole imposte da un test sono quelle non ambigue
(`scripts/test_strings.py`, § Guardie).

## Dove stanno i testi

- Testi dell'interfaccia in italiano in `res/values/strings.xml` (regola di
  progetto in `AGENTS.md`); layout e manifest li richiamano con `@string/…`,
  senza testi hardcoded.
- Eccezioni note: testi di stato e del registro ancora in Kotlin (§ Audit,
  debito hardcoded). Nomi propri delle app musicali (`MusicApp.kt`) e formati
  (`HH:mm`, `HH:mm:ss`) non sono testi da tradurre.
- I nomi delle stringhe sono in inglese tecnico con prefisso di area
  (`status_`, `perm_`, `device_`, `tile_`, `quiet_`, `notif_`…); le
  descrizioni per TalkBack finiscono in `_cd`.

## Tono e persona

- All'utente si dà del **tu**: imperativi per le azioni («Scegli», «Apri»,
  «Tocca», «Concedi», «Inserisci») e possessivi («una tua pausa», «le tue
  notifiche», «resta il tuo»).
- Lo stato parla in **prima persona** come AlwaysMu: «non avvio la musica»,
  «aspetto la tua risposta», «riprovo», «non la apro». Le descrizioni
  (permessi, note) parlano invece di AlwaysMu in terza persona: «Così
  AlwaysMu può aprire l'app musicale…».
- Le conferme distruttive o di scelta sono domande all'infinito: «Azzerare…?»,
  «Rimuovere tutte le associazioni…?», «Dimenticare %1$s?», «Avviare %1$s?».
- Niente punti esclamativi. Il punto interrogativo solo nelle conferme e nel
  dubbio tra parentesi di `volume_failed` («modalità Non disturbare?»).

## Terminologia maggioritaria

| Concetto | Forma in uso |
|---|---|
| Il servizio in primo piano | «controllo» nelle azioni e negli stati («Avvia controllo», «Controllo ogni…», «Avvio controllo…»); «Servizio» solo come titolo di sezione |
| Uscita audio generica | «cuffie o auto» negli stati e nelle attese; «dispositivo» nella schermata Dispositivi e nelle domande alla connessione; «uscita» solo in «Uscita cambiata» (`status_device_changed`) e
  «uscite audio» in `devices_intro`; «Avvia la musica su»
  (`start_output_label`) è l'etichetta dell'altoparlante, senza «uscita» |
| App da avviare | «app musicale» nelle etichette, «app scelta» nell'introduzione, solo «app» nei frammenti e negli stati con nome proprio |
| Pausa temporanea | «pausa» con durata («Pausa 15 min», «In pausa fino alle…»); «Riprendi» per uscirne |
| Attesa dopo la connessione | «attesa» («Attesa dopo la connessione…», frammento «attesa %1$s») |
| Limite di volume per dispositivo | «tetto» («Tetto al volume», «tetto volume %1$d%%») |
| Tasto di riproduzione | «play» minuscolo nel discorso («preme play», «tasto play»); `PLAY` / `PLAY_PAUSE` maiuscoli solo quando è il nome tecnico del tasto |
| Impostazioni non specifiche | «impostazioni generali» («Come le impostazioni generali») |

Prestiti e nomi tecnici restano com'è d'uso Android: Bluetooth, USB, jack,
background, standard, Info app, «Non disturbare», «Restricted setting» tra
parentesi dopo la forma italiana. «menù» è scritto minuscolo con l'accento
(`app_menu_note`, unica occorrenza).

## Maiuscole e frammenti

- Maiuscola iniziale (stile frase, non titolo) per etichette, pulsanti,
  titoli di sezione e stati: «App musicale», «Per funzionare bene»,
  «Controlla ora». I giorni della settimana sono maiuscoli (`quiet_day_*`),
  come li mostra il dialogo.
- Minuscola iniziale per i **frammenti** che si compongono in una frase più
  grande: riassunti dispositivo («app %1$s», «volume %1$d%% mantenuto»,
  «apri l'app prima»), valori alternativi («non aspetta (…)», «nessuna
  (controllo subito)», «senza attesa»), tipi d'uscita e metodi («cuffie a
  filo o USB», «tasto all'app»), «sì» / «no», azione TalkBack «modificare».
- `AlwaysMu` sempre con questa grafia, anche a inizio frase.

## Punteggiatura

- **Punto finale** solo nelle descrizioni complete (introduzione, perché dei
  permessi, note, descrizioni dei canali di notifica, testi companion): 29
  stringhe su 254. Etichette, pulsanti, stati e riassunti non lo hanno.
- **Due punti** per separare situazione e conseguenza o etichetta e valore:
  «Chiamata in corso: non avvio la musica», «Volume musica: %1$d%%»,
  «Altra app: %1$s». Dopo i due punti minuscola, salvo valore o nome proprio.
- **Parentesi** per la spiegazione di un'opzione, specie nelle caselle lunghe
  (`play_pause_fallback`, `enforce_volume`, `keep_awake`) e per il tipo
  d'uscita negli stati («Dispositivo collegato (%1$s): …»). Dentro le
  parentesi niente punto finale.
- **Punto e virgola** per separare clausole lunghe nelle descrizioni; virgola
  altrove. Niente spazio prima di `. , ; : ? ! )`, uno spazio dopo.
- **Citazioni con «…»** («Riprendi», «Avvia la musica su», «Impostazione con
  limitazioni», audio «chiuso»). L'apostrofo è quello dritto, escapato in XML
  (`l\'app`): nessuna occorrenza di ’.
- **Reticenza con …** (un carattere) per azione in corso o scelta da
  completare: «Altra app…», «Avvio controllo…», «senza aprirla…». Nei
  `device_label_*` i … dentro le parentesi, prima dell'indirizzo troncato
  («(…%2$s)», «(%2$s, …%3$s)»).
- «·» separa i campi del titolo di notifica e dei riassunti composti in
  codice; «●» / «○» aprono lo stato Attivo/Fermo (TalkBack li rimuove,
  Piano N° 62).

## Numeri, unità, orari

- Cifre per quantità e durate («3 fallimenti di fila», «ogni 10 tentativi»,
  «entro 2 minuti»); in lettere solo «una volta» e gli articoli («un
  contenuto», «una tua pausa»).
- Unità abbreviate **spaziate**: «15 min», «1 h», «10 s», «30 s» (anche da
  `Prefs.formatInterval`: «45 s», «2 min», «1 min 30 s», «1 h»). In lettere
  quando l'unità è il soggetto dell'etichetta («Secondi (10 – 3600)»,
  «Minuti (0 – 120, …)») o nella frase discorsiva («1 ora», «2 minuti»).
- Percentuale attaccata al numero: «%1$d%%», mai «%1$d %%».
- Intervalli con **lineetta** (–, U+2013): tra numeri con uno spazio per
  parte («10 – 3600», «0 – 30»), tra orari senza spazi («23:00–07:00»).
  Nei messaggi di errore l'intervallo è in parole: «tra 10 e 3600»,
  «tra 0 e 120».
- Orari in formato 24 ore `HH:mm`, con articolo: «fino alle %1$s»,
  «fino alle 07:00 del sabato». Date del registro `dd/MM/yyyy` (codice).

## Placeholder

- Sempre posizionali e tipizzati: `%1$s`, `%2$d`; `%%` per il percento
  letterale. Indici contigui da 1, stesso indice sempre con lo stesso tipo.
- Il commento XML sopra la stringa dice cosa sono i placeholder quando non è
  ovvio (tipo d'uscita, mai il nome del dispositivo: Piano N° 10 e 25).
- Il testo intorno al placeholder non presuppone genere o numero del valore,
  salvo dove il valore è noto (l'app è femminile: «senza aprirla» in
  `status_browser_resume` e il template hardcoded «${app.label} non è
  installata», § Audit, debito hardcoded).

## Guardie (`scripts/test_strings.py`)

Imposte perché non ambigue; tutto il resto di questo documento è descrittivo:

1. valori non vuoti, nomi unici;
2. niente `...` e niente virgolette dritte `"` nei valori;
3. niente spazi iniziali, finali, doppi o anomali (tab, NBSP), né spazio
   prima della punteggiatura; per … lo spazio è respinto solo dopo lettera,
   cifra o placeholder («Ciao …», «%1$s …» non passano): eccezioni note non
   respinte la forma «, …» dei `device_label_*` e lo spazio dopo `)` o `»`
   («(ciao) …», ««ciao» …» passano);
4. placeholder solo `%%` / `%N$s` / `%N$d`, indici contigui, tipo coerente;
5. intervalli con lineetta (spaziata tra numeri e placeholder, attaccata
   tra orari), mai `-` o `—`; ogni trattino tra estremi è controllato,
   anche negli intervalli concatenati («10 – 20–30» non passa);
6. unità `s` / `min` / `h` / `ms` spaziate dal numero o dal placeholder
   (`%1$smin` non passa), percentuale attaccata;
7. allowlist decrescente dei `setStatus("…")` hardcoded in
   `MusicWatchdogService.kt`, contati per occorrenza e con i commenti
   esclusi: un nuovo testo hardcoded fa fallire il test, uno spostato in
   `strings.xml` va tolto dall'allowlist. Raw string e concatenazioni
   restano fuori dalla guardia.

Non guardati, perché dipendono dalle decisioni in § Audit: punto finale,
genere di AlwaysMu, scelta dei termini, tono, lunghezza delle spiegazioni.

## Audit delle incongruenze

### Corrette in questo subset (meccaniche, convenzione già maggioritaria)

- `open_app_first`: audio `"chiuso"` → audio «chiuso», come
  `device_open_first_note` e le altre citazioni.
- `enforce_volume` e `device_enforce`: «ad ogni controllo» → «a ogni
  controllo», come `device_max_note`. Resta «ad» davanti a verbo in a-
  (`status_relaunch_wait` «Riprovo ad aprire», `notif_relaunch_title` «non
  riesce ad avviare»): è la forma eufonica già in uso, non un'incongruenza.
- Citazioni della stessa etichetta allineate a «Mantieni questo volume a
  ogni controllo» in `AGENTS.md` (ora in `docs/volume.md`), `README.md` (anche la prosa «viene
  reimpostato a ogni controllo») e nel commento in
  `VolumeOverridePolicy.kt`: in Kotlin è l'unico cambio, solo
  commento-citazione, nessuna logica.

### Da decidere (Lorenzo) — nessuna riscrittura soggettiva fatta

1. **Genere di AlwaysMu**: maschile in `tile_content_*` («AlwaysMu spento /
   attivo», «Tocca per fermarlo»), `perm_notifications_why` («metterlo in
   pausa») e `device_switch_cd` («AlwaysMu attivo su…»); femminile in
   `status_startup_update` («AlwaysMu aggiornata») e nel testo hardcoded del
   registro in `EventLog.kt` («AlwaysMu aggiornata: nessun avvio per …»). Una delle due forme va
   uniformata, ma è una scelta di voce.
2. **Servizio / controllo / fermo / spento**: sezione «Servizio», azioni
   «Avvia/Ferma controllo», stato «○ Fermo», riquadro «Spento» e testo
   hardcoded «Servizio fermato» dicono la stessa cosa con quattro parole.
3. **Punto finale a due frasi**: `tile_content_*` (6),
   `status_connect_grace` e le descrizioni TalkBack composte `perm_row_cd`
   («%1$s, %2$s. %3$s») e `device_row_cd` («%1$s. %2$s») hanno due frasi
   senza punto finale, mentre
   `notif_ask_text` e `device_ask_no_notif` lo hanno; i testi companion
   (`companion_added` ecc.) sono frasi brevi **con** punto, contro la
   convenzione degli stati e dei Toast (`log_copied`, `device_saved` senza).
4. **«cuffie o auto» esclude le casse**: stati e attese dicono «cuffie o
   auto», la schermata Dispositivi elenca «auto, cuffie, casse e
   altoparlante» e `start_output_external` «auto, cuffie, jack, USB». Da
   decidere se la forma breve resta un'abbreviazione accettata.
5. **play / PLAY**: discorso minuscolo, nome tecnico maiuscolo, ma
   `status_reserve_key` li mescola («Il tasto PLAY non basta») e il testo
   hardcoded di tentativo dice «invio play». Da decidere il confine.
6. **Unità in lettere o abbreviate**: «Pausa 1 h» e «15 min» contro «entro
   2 minuti» (`device_ask_note`) e «(1 ora)» (`interval_invalid`).
7. **Prima persona o impersonale negli stati**: «non avvio / aspetto /
   riprovo» contro «In attesa di cuffie o auto», «Disattivato per questo
   dispositivo», «Musica messa in pausa», «Collegato: …».
8. **Spiegazioni lunghe tra parentesi** nelle caselle (`play_pause_fallback`,
   `play_from_search`, `enforce_volume`, `method_memory`): complete ma
   pesanti; accorciarle è riscrittura, non correzione.
9. **Segni tecnici nelle etichette**: «0 = non aspettare»
   (`auto_pause_hint`), «Vuoto = come le impostazioni generali»
   (`device_grace_empty_note`), «es. venerdì 23:00–07:00»
   (`quiet_overnight_note`), «%1$d di %2$d fatti» (`perm_progress`).
10. **Metafora «chiuso»** per l'audio da chiamata (`open_app_first`,
    `device_open_first_note`): corretta solo la punteggiatura; se la metafora
    si capisce lo decide Lorenzo.
11. **«menù» con accento** (`app_menu_note`) contro l'uso Android senza;
    unica occorrenza, nessuna convenzione interna da seguire.

### Debito hardcoded — da spostare in `strings.xml`, non riscrivere

Nessun cambio di logica Kotlin in questo subset (solo il
commento-citazione in `VolumeOverridePolicy.kt`, § Corrette): lo
spostamento è lavoro successivo, testo invariato. L'allowlist del test
copre solo i `setStatus("…")` diretti; gli altri punti sono elencati qui
perché la guardia non li vede.

1. **`MusicWatchdogService.kt`, `setStatus("…")` diretti (4, in allowlist)**:
   «Servizio fermato», «${app.label} non è installata», «Nessuna musica
   rilevata: invio play a …», «Nessuna musica: apro …».
2. **`MusicWatchdogService.kt`, stati indiretti**: `notePlaying`
   («Musica in riproduzione ($who)»), `finishAttempt` («Nessuna musica
   rilevata dopo il play su …» con suggerimenti «(concedi "Mostra sopra
   altre app")» — virgolette dritte, contro la regola «…» — e «(attiva
   l'accesso alle notifiche)», «${app.label} avviata» con «⚠ audio in
   modalità chiamata (Bluetooth HFP)»).
3. **`EventLog.kt` (`EventLogFormat`)**: tutti i testi italiani del registro
   «Ultimi comandi» sono hardcoded in logica pura testata; spostarli richiede
   di passare le risorse o i testi già risolti, senza rompere la purezza.
4. **Formattazioni in logica pura**: unità di `Prefs.formatInterval`
   («h / min / s»), giorni e riepilogo di `QuietHoursPolicy.daysLabel` /
   `summary` («tutti i giorni», «lun–ven», «23:00–07:00 · …»), durate di
   `EventLogFormat.duration` («850 ms», «3,2 s» con virgola decimale).
5. **Composizioni in codice**: separatori « · » dei riassunti dispositivo
   (`DevicesActivity`) e « → » dell'ordine dei metodi nel registro; i
   frammenti composti sono già in `strings.xml`, i separatori no.

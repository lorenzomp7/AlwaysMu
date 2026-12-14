# Testi dell'interfaccia (Piano N° 61)

Cinque regole per ogni testo di `app/src/main/res/values/strings.xml`. Le regole
verificabili sono guardie in `scripts/test_strings.py` (§ Guardie). I testi imposti
alla lettera da altre voci del Piano restano come sono, anche se una regola
direbbe altro: li controlla `scripts/test_testi_piano.py` (per esempio «Nessuna
rete: riprendo quando torna», «Fascia di silenzio fino alle HH:MM», «Per le
cuffie X apro prima l'app: l'audio usciva come chiamata», «Attivo · Spotify in
riproduzione», i tre testi delle snackbar della voce 60 e il titolo «Avanzate» della
voce 59, di una parola come «Volume» e «Servizio», controllato da
`scripts/test_collapsible_sections.py`). Altri testi imposti dall'Excel sono fissati altrove:
«comandabile senza aprirla» e «App musicale predefinita del telefono» (voce 42), «Dopo l'avvio
torna alla Home» e il limite dei dati di utilizzo (voce 40), «Pagina da aprire», il messaggio
dello schema http o https e «e poi preme Play» (voce 33) dal test JVM `StringheImposteTest`,
in parte anche da `scripts/test_manifest.py` e `scripts/test_home_return.py`.

## Le 5 regole

### 1. Etichetta di 2–5 parole

Pulsanti, caselle, interruttori, scelte, titoli e suggerimenti dei campi hanno
da 2 a 5 parole. I pulsanti standard di un verbo solo restano come li usa
Android («Salva», «Annulla», «Copia»).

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
  pagina automaticamente?», con «Annulla» e «Salva e attiva». Anche la
  domanda alla connessione: «Avviare %1$s?».

### 5. Niente simboli da leggere

Niente ●, ○, ✓, ⚠ o ⋮ nel testo: TalkBack li legge male o li salta. Lo stato
va a parole o con un'icona descritta (`contentDescription`).

- Prima: «● Attivo», «tocca ⋮ in alto a destra»
- Dopo: «Attivo · %1$s», «tocca il menu in alto a destra»

## Guardie (`scripts/test_strings.py`)

Regole del Piano:

1. pulsanti di al massimo 5 parole: testo dei widget nei layout (Button,
   CheckBox, interruttori, RadioButton, Chip), pulsanti di dialoghi, snackbar
   e notifiche nel Kotlin, etichette delle scorciatoie (regola 1; le
   etichette composte in codice «Etichetta: %1$s» restano fuori);
2. niente parentesi nei valori, salvo `PARENTESI_AMMESSE` (regola 2);
3. niente ● ○ ⚠ ✓ ⋮ (regola 5).

Le regole 3 e 4 non si possono verificare con un test: si controllano in
revisione.

Regole tipografiche:

4. valori non vuoti, nomi unici;
5. niente `...` e niente virgolette dritte `"` nei valori;
6. niente spazi iniziali, finali, doppi o anomali (tab, NBSP), né spazio
   prima della punteggiatura; per … lo spazio è respinto solo dopo lettera,
   cifra o placeholder (eccezione: la forma «, …» dei `device_label_*`);
7. placeholder solo `%%` / `%N$s` / `%N$d`, indici contigui, tipo coerente;
8. intervalli con lineetta (spaziata tra numeri e placeholder, attaccata
   tra orari), mai `-` o `—`;
9. unità `s` / `min` / `h` / `ms` spaziate dal numero o dal placeholder,
   percentuale attaccata;
10. nessun `setStatus("…")` scritto nel Kotlin di `MusicWatchdogService.kt`:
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
| Il servizio in primo piano | «controllo» nelle azioni e negli stati («Avvia controllo», «Controllo ogni…»); «Servizio» solo come titolo di sezione |
| Uscita audio generica | «cuffie o auto» negli stati; «dispositivo» nella schermata Dispositivi e nelle domande alla connessione; «Avvia la musica su» è l'etichetta dell'altoparlante |
| App da avviare | «app musicale» nelle etichette, «app scelta» nell'introduzione |
| Pausa temporanea | «pausa» con durata («Pausa 15 min», «In pausa fino alle…»); «Riprendi» per uscirne |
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

## Questioni aperte (decide Lorenzo)

1. Genere di AlwaysMu: maschile in `tile_content_*` e `device_switch_cd`,
   femminile in `status_startup_update` («AlwaysMu aggiornata») e nel
   registro.
2. Servizio, controllo, fermo, spento: la stessa cosa detta con quattro
   parole (sezione «Servizio», «Ferma controllo», «Fermo · …», riquadro
   «Spento»).
3. «cuffie o auto» negli stati esclude le casse, che la schermata
   Dispositivi elenca.
4. Prima persona o impersonale negli stati: «non avvio / riprovo» contro «In
   attesa di cuffie o auto», «Musica messa in pausa».
5. Metafora dell'audio «chiuso» da chiamata (`open_app_first_note`,
   `device_open_first_note`).

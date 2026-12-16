# AlwaysMu

App Android che mantiene **sempre la musica accesa**.

A intervalli regolari (**da 10 secondi a 1 ora**, predefinito 30 s) controlla se c'è un'app di musica in riproduzione.
Se non c'è, apre l'app scelta, preme **play**
e imposta il **volume** scelto.

Richiede Android 8.0 o successivo (API 26). [English version](README.md) (README principale)

## Primi passi

Alla prima apertura una **configurazione guidata in tre schermate** ti accompagna: scegli l'app da
avviare, concedi i permessi (*Notifica*, *Mostra sopra altre app*, *Batteria senza limitazioni*,
*Accesso alle notifiche* solo nella versione completa) e premi *Avvia AlwaysMu*. Con *Più tardi*
puoi chiuderla in qualsiasi momento: non si ripresenta e non cambia nessuna impostazione.

## App supportate

Spotify, Amazon Music, Deezer, Tidal, Apple Music, YouTube Music, SoundCloud, Qobuz,
Idagio, Mixcloud, Audiomack, Bandcamp, Brave Browser. Dal campo **«App da avviare»**,
che apre un pannello dal basso con ricerca, si può scegliere qualsiasi app installata o
*App musicale predefinita del telefono*. Nel pannello le app sono divise in *App del catalogo*,
*Comandabili senza aprirla* e *Altre app*.

Il controllo "c'è musica?" vale per qualsiasi app che stia riproducendo audio.

## Funzioni

- Scelta dell'app musicale (le app non installate compaiono disattivate).
- Volume musica in percentuale (0–100%):
  - viene impostato ogni volta che AlwaysMu fa partire la musica; se lo cambi a mano, AlwaysMu
    rispetta il tuo volume fino alla prossima connessione (o al cambio di uscita o di volume scelto);
  - con l'opzione *Volume sempre a ogni controllo* viene reimpostato a ogni controllo,
    anche dopo un cambio a mano;
  - con l'opzione *Alza il volume gradualmente* (in *Avanzate*, spenta di default, anche per
    dispositivo) il volume parte due passi sotto il valore scelto e sale di un passo ogni mezzo
    secondo, a partire dalla musica; un tuo tocco sui tasti del volume ferma la salita.
- Controllo periodico con un servizio in primo piano (notifica fissa con stato e pulsante *Ferma controllo*).
  L'intervallo si sceglie con i chip *30 s*, *1 min*, *5 min*, *15 min*, *1 h* o con *Personalizza*
  (da 10 s a 1 ora, con − e +): il valore si salva subito e a servizio attivo il controllo riparte.
- Schermata principale: icona di stato sempre presente (fermo, attivo, musica in riproduzione con
  una spunta animata), riga *Ultimo controllo … fa · prossimo tra …*, vibrazione leggera su
  *Avvia*/*Ferma*, snackbar con *Annulla* al posto delle finestre di conferma, contenuto largo
  al massimo 600 dp in orizzontale. Con le animazioni di sistema spente non ci sono spunta né
  vibrazione. Le opzioni meno usate stanno nella sezione *Avanzate*, ripiegata di default.
  Le descrizioni per TalkBack sono curate (stato letto una volta, tasti del volume e slider
  compresi).
- Non avvia la musica durante chiamate o con il telefono che squilla.
- Riparte da solo dopo il riavvio del telefono, se era attivo.
- Pulsante *Controlla ora* per un controllo immediato.
- *Riquadro nelle impostazioni rapide*: puoi aggiungerlo al pannello delle impostazioni
  rapide; un tocco fa da *Avvia*/*Ferma* come nella schermata principale, anche a telefono
  bloccato senza sbloccarlo (in pausa o in una fascia di silenzio il tocco ferma il servizio,
  non riprende né salta la fascia). Il sottotitolo (da Android 10) mostra lo stato:
  *Fermo*, *Attivo*, la pausa in corso (fino a che ora o fino alla connessione) o il
  silenzio con l'ora di fine («Fascia di silenzio fino alle HH:MM»). Con una pressione lunga si
  apre l'app.
- *Scorciatoie del launcher*: con una pressione lunga sull'icona di AlwaysMu il launcher mostra
  *Controlla ora*, *Pausa 1 ora* e *Ferma*, che puoi anche salvare sulla schermata Home. Sono
  scorciatoie fisse dell'app, con queste protezioni:
  - prima di aver finito o saltato la prima configurazione non fanno nulla e compare l'avviso
    *Prima finisci la configurazione*;
  - *Controlla ora* a servizio fermo non lo avvia: compare l'avviso *AlwaysMu è fermo: tocca
    Avvia controllo*;
  - *Pausa 1 ora* agisce solo a servizio attivo: da fermo non fa nulla, non lo accende e mostra
    lo stesso avviso;
  - *Ferma* spegne il servizio;
  - chiamate, fasce di silenzio e «chiedi alla connessione» valgono come sempre.

  Le azioni arrivano a un'attività esportata, quindi anche un'altra app può mandarle: è una
  scelta voluta. Le scorciatoie delle versioni precedenti (*Avvia*, *Pausa 15 min* e quelle con
  il codice segreto) salvate sulla Home vengono disattivate e mostrano «Scorciatoia non più
  disponibile».
- *Dispositivi*: profili per dispositivo con app, «apri l'app prima», volume, tetto al volume,
  attesa e attivo sì/no per auto, cuffie, casse e altoparlante (dove non scegli nulla valgono le
  impostazioni generali; per *Niente da riprendere* non scegliere vuol dire *Niente*). Il *tetto al volume* (spento di default, anche per l'altoparlante) fa
  applicare il volume scelto al massimo al tetto e a ogni controllo abbassa un volume corrente
  sopra il tetto, anche alzato a mano, senza mai alzarlo; non agisce durante chiamate o squillo
  né su un dispositivo escluso. Per
  auto, cuffie e casse puoi anche scegliere *Alla connessione: Chiedi* (di default *Automatico*):
  alla connessione AlwaysMu chiede con una notifica (*Avvia musica* / *Non ora* / *Apri app*); senza
  risposta, o con *Non ora*, non avvia la musica fino alla riconnessione; se le notifiche
  sono disattivate non avvia. Per auto, cuffie e casse puoi anche scegliere cosa fare col
  *volume alla disconnessione* (di default non viene toccato): *Ripristina il precedente* riporta l'uscita
  precedente al volume che aveva prima della connessione, solo tornando a quell'uscita
  (se Android l'ha già rimesso, non lo tocca);
  *Salva come mio* salva il volume finale come volume di quel dispositivo. Per un
  dispositivo esterno (Bluetooth, auto, cablato) puoi anche accendere *Ri-sincronizza il volume alla connessione*
  (spento di default): per cuffie che ignorano il volume impostato e suonano a un livello
  diverso da quello mostrato, alla connessione, se il volume è già quello giusto, AlwaysMu lo sposta di un passo e lo
  rimette subito (si può sentire una breve variazione); accendilo solo se quel dispositivo si
  comporta così. Con *Ignora le fasce di silenzio* quel dispositivo avvia la musica anche in una
  fascia di silenzio. *Dimentica dispositivo* toglie un dispositivo e *Ripristina le scelte* riporta l'altoparlante
  alle impostazioni generali: nessuna finestra di conferma, la snackbar ha «Annulla». I nomi dei
  dispositivi restano sul telefono e non vanno nel backup.
- *Fasce di silenzio* (spente di default): un elenco di al massimo 6 fasce, ognuna con inizio,
  fine e giorni (una nuova parte da 23:00–07:00 tutti i giorni). *Aggiungi fascia* apre la
  *Fascia di silenzio* da compilare; ogni riga ha *Modifica fascia* ed *Elimina fascia*, che toglie la fascia
  subito con «Fascia eliminata · Annulla». In una fascia AlwaysMu non avvia la musica — neppure
  con *Controlla ora*, *Riprendi ora* o rispondendo *Avvia* alla domanda alla connessione, che nella
  fascia non viene presentata — ma non ferma mai quella già in riproduzione; lo stato e il
  riquadro mostrano «Fascia di silenzio fino alle HH:MM». Se la fine è prima dell'inizio la
  fascia finisce il giorno dopo e i giorni scelti sono quelli dell'inizio. Un dispositivo con
  *Ignora le fasce di silenzio* avvia la musica anche in fascia. La pausa dopo lo scollegamento di cuffie o auto resta
  attiva; il tetto al volume si applica solo ai controlli innescati da eventi durante la fascia
  (nella fascia non ci sono controlli periodici, quindi un volume alzato a mano sopra il tetto
  può restare così fino al prossimo controllo o alla fine della fascia); «mantieni questo volume»
  e la pausa automatica dopo una tua pausa sono sospesi, le pause manuali dalla notifica restano
  possibili. A fine fascia il controllo riprende da solo.
- *Avviso di ripartenza* (sempre attivo, canale *Avvio*): se Android nega l'apertura in
  background, una notifica *Tocca per far ripartire …* apre l'app e preme Play con un tocco,
  senza concedere *Mostra sopra altre app*. Sparisce appena suona la musica o dopo un minuto.
- *Ultimi comandi*: registro degli ultimi 200 eventi (connessioni e scollegamenti per tipo di
  uscita, attesa dopo la connessione, chiamate, pause, comandi con il metodo usato, esiti e
  millisecondi dalla connessione alla prima nota), in una schermata *Registro* con *Copia* e
  *Condividi*. Contiene il nome del dispositivo, mai l'indirizzo, e resta sul telefono (escluso
  dal backup). Nella versione completa con l'accesso alle notifiche concesso, il registro aggiunge
  i cambi di stato della sessione dell'app (in riproduzione, in pausa, in caricamento…) e una
  riga di diagnostica sul brano osservato dopo un tentativo riuscito e dopo
  la prima ripresa da sola dopo la connessione (stesso brano e posizione coerente, ripartito
  dall'inizio, indietro o avanti, brano diverso, altra app, o confronto non possibile): serve a
  capire se l'app riprende da dove era, senza correggere nulla e senza cambiare esito o metodo
  ricordato. Il riferimento è il brano e la posizione salvati alla pausa. Per confrontare,
  AlwaysMu legge titolo e artista della sola app scelta dalla sua sessione multimediale, solo in
  memoria e solo per il confronto: non finiscono mai nel registro, nello stato, nella notifica o
  nei log; nella riga ci sono solo pacchetto dell'app, codice dell'esito e posizione di ripresa
  («ripreso a 45:02»). Non c'è un'opzione
  dedicata per questa diagnostica: nella versione standard, e nella completa senza accesso alle
  notifiche, non si legge nessun titolo o artista e la riga non viene scritta.
- *Ricorda il metodo per app* (acceso di default): per ogni app prova per primo il metodo che ha
  funzionato l'ultima volta (sessione, Play dalla notifica — solo versione completa —,
  ripresa senza aprire l'app, tasto all'app,
  tasto di sistema o apertura dell'app);
  lo dimentica dopo 3 fallimenti di fila e ogni 10 tentativi riprova l'ordine standard.
  L'apertura dell'app va per prima solo dopo 2 successi di fila; prima resta il secondo passo.
  *Azzera metodi, registro e controlli* riparte da zero: senza finestra di conferma, l'azzeramento
  avviene quando si chiude la snackbar e fino ad allora «Annulla» lo evita.
- *Pagina da aprire* (in *Avanzate*, solo per Brave e per un browser scelto come «Altra app»):
  puoi salvare un indirizzo **http o https** (per esempio una radio web o una playlist) da
  aprire in quel browser quando gli altri comandi non bastano, invece di aprire l'app, e poi
  AlwaysMu preme Play, se la musica non è già partita. Salvataggio esplicito con
  conferma del rischio (la pagina può sostituire o ricaricare la scheda aperta e far perdere
  posizione, riproduzione o dati non salvati; la musica potrebbe comunque non partire);
  *Cancella pagina* la disattiva subito, senza conferma, con «Pagina cancellata per … · Annulla».
  La domanda prima di attivare una pagina resta, perché non toglie nulla. Solo indirizzi http o https, senza nome utente o password;
  l'indirizzo resta solo sul telefono, fuori dal backup, e non finisce nel registro. Senza
  pagina AlwaysMu apre l'app come sempre. Con i profili per dispositivo vale la pagina
  dell'app effettiva del dispositivo, ma dalla schermata principale modifichi solo quella
  dell'app selezionata.
- *Prova questa app* (in *App musicale*): schermata di controllo in sola lettura sull'app
  selezionata — *Controlla compatibilità* dice cosa dichiara l'app (sessione, Play dalla
  notifica, ripresa senza aprirla, tasto all'app, tasto di sistema, apertura, ricerca vuota,
  pagina scelta),
  senza avviare la musica e senza aprirla, e salva l'esito in una tabella *Ultimi controlli*
  di sola lettura. Nella versione standard, senza accesso alle notifiche, la sessione risulta
  non verificabile e il Play dalla notifica non è applicabile; nella completa la sessione si
  vede con l'accesso concesso e i pulsanti della notifica si guardano con l'accesso
  concesso. Dichiarato non vuol dire provato: l'esito vero si vede solo sul telefono.
- *Prova davvero i metodi* (dalla schermata *Prova questa app*, apre *Prova app*): prova sul
  serio, uno alla volta, i metodi per far partire la musica — prima con l'app chiusa, poi con
  l'app in background — e mostra una tabella app × metodo con il tempo fino alla prima nota
  (fino a 12 passi nella versione completa, 8–10 nella standard). Fino ad Android 13 chiude
  l'app da sola; da Android 14 ti chiede di toccare *Forza interruzione* e poi *Ho chiuso
  l'app*. Può essere annullata in qualsiasi momento; al termine indica il metodo più rapido.
- *Risveglio con dispositivo associato* (opzionale, da Android 12): se hai associato un
  dispositivo Bluetooth con Android, la sua vicinanza può risvegliare AlwaysMu e, in più,
  consente l'apertura dell'app in background senza *Mostra sopra altre app*.

## Come fa partire la musica

L'ordine iniziale dei metodi nella versione completa è **S → N → R → B → K → L**:
sessione multimediale, **Play dalla notifica**, ripresa senza aprire l'app, tasto
PLAY all'app, tasto PLAY di sistema, apertura dell'app. Nella versione standard il
Play dalla notifica non c'è e l'ordine resta **S → R → B → K → L**. Il *metodo
ricordato* può modificare quest'ordine: per ogni app prova per primo il metodo che
ha funzionato l'ultima volta (l'apertura per prima solo dopo 2 successi di fila),
lo dimentica dopo 3 fallimenti di fila e ogni 10 tentativi riprova l'ordine
iniziale. In pratica, a ogni tentativo:

1. Preme **play** senza aprire nulla, col primo metodo disponibile nell'ordine del
   tentativo: di norma la sessione multimediale dell'app (versione completa).
2. Se il primo PLAY non fa partire la musica e nel piano del tentativo N viene
   prima dell'apertura (L), il passo successivo è il **Play dalla notifica**,
   prima della ripresa e dell'apertura: solo nella versione completa, con l'accesso
   alle notifiche concesso, AlwaysMu preme Play sulla notifica dell'app (con i
   controlli multimediali o con pulsanti). Guarda solo i pulsanti delle notifiche di
   quell'app (mai il contenuto delle altre notifiche), una volta per tentativo e
   mai durante una chiamata; se il pulsante Play è ambiguo o c'è un pulsante
   Pause, non preme nulla.
3. Poi prova a **riprenderla senza aprirla** collegandosi al suo servizio
   multimediale (come il pulsante «riprendi» dei controlli multimediali di
   Android), se l'app lo permette e non ha una sessione attiva; quindi il tasto
   PLAY inviato all'app scelta e quello di sistema.
4. Se ancora non suona, **apre l'app** — o la **pagina scelta** per quell'app, se l'hai
   impostata: stessa cadenza e stesso privilegio dell'apertura, e in quel tentativo la
   ricerca vuota non si usa — e preme di nuovo play. Se l'app non dichiara un gestore per
   la pagina, apre l'app come sempre. «Apri l'app prima di premere play» e il metodo
   ricordato non anticipano la pagina: prima vengono play, Play dalla notifica e ripresa. Da Android 14 l'apertura
   usa un PendingIntent con l'opt-in per gli avvii in background: conserva e trasferisce
   i privilegi che AlwaysMu ha già, ma **non li crea**. Senza *Mostra sopra altre app*,
   senza un dispositivo companion associato e senza l'app già visibile, Android non la
   lascia aprire: in quel caso AlwaysMu non tenta l'apertura alla cieca e manda solo
   il tasto PLAY. Mostra invece sempre una notifica nel canale *Avvio*: toccandola si
   apre l'app e si preme Play, perché il tocco è il privilegio che mancava, senza
   consumare l'attesa tra due aperture. In pausa, in chiamata o in una fascia di silenzio
   il tocco non avvia la musica; l'avviso sparisce appena suona la musica o dopo un minuto.
5. Non riapre l'app prima di 5 minuti dall'apertura precedente, anche se quella è finita ancora
   in caricamento: nel frattempo manda solo il tasto PLAY. Dopo ogni apertura senza musica l'attesa
   cresce (5, 5, 5, 15 e poi 30 minuti); si azzera quando la musica parte con l'app scelta o
   quando colleghi cuffie o auto.
6. **Senza rete** fa un solo tentativo (al massimo un'apertura dell'app): così la musica scaricata
   riparte anche senza la casella. Se il tentativo non fa partire la musica, AlwaysMu aspetta il
   ritorno della rete con lo stato «Nessuna rete: riprendo quando torna», senza altri tentativi né
   aperture, anche oltre i 30 minuti (l'attesa si rinnova finché la rete è assente). L'attesa
   per la rete vale per tutte le app tranne quelle con *Ha contenuti scaricati* (in *App
   musicale*); è salvata (`relaunch_offline_until_ms`), quindi resta
   anche se Android chiude AlwaysMu. Si toglie a ogni ritorno della rete, anche dopo uno stato
   incerto, e AlwaysMu ricontrolla subito; il ritorno della rete toglie solo questa attesa, non i
   5 minuti tra due aperture né il conto dei fallimenti. L'attesa per la rete non conta come
   fallimento e non fa partire l'avviso «non riesce ad avviare la musica». Limite noto: se il tentativo
   viene annullato da un errore della sessione dell'app (voce 41), l'attesa per la rete non parte.
   Con una rete incerta (Wi-Fi mai validato) l'attesa non si rinnova: scade dopo 30 minuti e
   vale il backoff normale. Se la musica scaricata parte in ritardo (entro 30 secondi dal tentativo, o l'app
   scelta riconosciuta), l'attesa si toglie da sola; oltre i 30 secondi resta, e un audio estraneo
   entro i 30 secondi può costare al massimo un'apertura in più.

Con l'opzione *Apri l'app prima di play* l'app viene aperta subito: utile se il play «al buio»
fa partire l'audio come una chiamata, con il suono «chiuso». Se con un dispositivo Bluetooth
l'audio parte in modalità chiamata, AlwaysMu accende da solo «apri l'app prima» per quel
dispositivo e lo dice una volta con una notifica: «Per le cuffie X apro prima l'app: l'audio
usciva come chiamata». In *Dispositivi* puoi cambiarlo.

Con l'opzione *Dopo l'avvio torna alla Home* (in *Avanzate*, spenta di default) AlwaysMu chiede la schermata Home circa un secondo e mezzo
dopo che la musica è partita, ma solo se è stato AlwaysMu ad aprire l'app musicale con
schermo acceso e telefono sbloccato. Non torna all'app di prima (per esempio il
navigatore) senza l'accesso ai dati di utilizzo e non può accorgersi se nel frattempo hai
cambiato app o stai usando il telefono: in quel caso lasciala spenta. In chiamata, in pausa, in una fascia di silenzio o
con AlwaysMu in primo piano la Home non viene richiesta.

## Per funzionare bene (permessi dalla schermata principale)

La sezione *«Per funzionare bene»* ha una riga per permesso, con lo stato (*concesso*, *da concedere* o
*da concedere, facoltativo*) e il pulsante *«Concedi»* sulle righe non fatte. In alto il contatore
*«N di M fatti»* (*«Tutto fatto»* quando non manca nulla).

| Riga | A cosa serve |
|---|---|
| Notifica di AlwaysMu | Mostrare la notifica del servizio (Android 13+). Si chiede da *«Concedi»* o da *«Avvia»*, non più all'apertura dell'app |
| Mostra sopra altre app | Aprire l'app musicale mentre AlwaysMu è in background (senza, e senza un dispositivo companion associato, l'apertura in background non è possibile: il PendingIntent di Android 14+ non crea il privilegio) |
| Batteria senza limitazioni | Evitare che Android chiuda AlwaysMu a schermo spento |
| Accesso alle notifiche | Solo nella versione completa: vedere quali app stanno suonando e premere play. Per il Play dalla notifica AlwaysMu guarda solo i pulsanti delle notifiche dell'app scelta; non legge il contenuto delle altre notifiche. Con l'accesso concesso, per la diagnostica del brano in *Ultimi comandi* legge anche titolo e artista del brano della sola app scelta, solo in memoria per il confronto e mai salvati o mostrati (vedi *Ultimi comandi*). Facoltativo, ma contato nel totale |

L'opzione *Controlla a schermo spento* (attiva di default) tiene sveglia la CPU,
così il controllo resta regolare anche a schermo spento. Consuma più batteria, tranne quando
aspetta cuffie o auto o è in pausa fino alla connessione: si risveglia da solo al collegamento.

> Nota: l'app musicale riprende l'ultima coda o playlist. Se non c'è niente da riprendere
> (es. app appena installata o senza login), apre l'app ma potrebbe non suonare. In
> *Dispositivi*, per ogni dispositivo, *Niente da riprendere* ha tre scelte:
> *Niente* (la predefinita), *Riproduci qualcosa* (una ricerca vuota, come gli assistenti
> vocali, una volta per tentativo e dopo un'apertura) e *Apri una playlist*.

## Compilazione

Requisiti: JDK 17+ e Android SDK (platform 35).

```bash
./gradlew assembleStandardDebug assembleCompletaDebug
```

Gli APK si trovano in `app/build/outputs/apk/standard/debug/` e `app/build/outputs/apk/completa/debug/`.
Per gli APK come quelli delle release (non debuggable, con il profilo d'avvio):
`./gradlew assembleStandardRelease assembleCompletaRelease`, in `app/build/outputs/apk/<flavor>/release/`.

Il codice è in `app/src/main/java/com/alwaysmu/app/`. Le classi principali:

- `MainActivity.kt`: interfaccia (scelta app, volume, sezione «Per funzionare bene», avvio/stop)
- `MusicWatchdogService.kt`: servizio in primo piano con il controllo periodico
- `MusicController.kt`: rilevamento musica, volume, comandi play, apertura app
- `MusicApp.kt`: elenco app supportate con i nomi dei pacchetti
- `MediaListenerService.kt`: sessioni multimediali e, per il Play dalla notifica, pulsanti delle notifiche dell'app scelta
- `BootReceiver.kt`: riavvio automatico dopo il boot e dopo l'aggiornamento

La logica decisionale sta in funzioni pure con test JVM (`app/src/test/`): sono le classi
`*Policy.kt` e simili. La mappa completa dei file, gruppo per gruppo, e i dettagli di ogni
comportamento sono in [`AGENTS.md`](AGENTS.md) e nei documenti in [`docs/`](docs/)
(avvio e comandi, volume, regole e pause, interfaccia, profili per dispositivo, registro e
privacy, compatibilità delle app musicali). Per verificare:
`./gradlew testStandardDebugUnitTest`.

## Versione standard e versione completa

Ogni release contiene due APK:

- **`AlwaysMu-1.0.N.apk` (standard, consigliata)**: non usa l'accesso alle notifiche.
  Google Play Protect blocca le app scaricate dal browser che lo chiedono
  ("App blocked to protect your device"), quindi questa si installa normalmente.
  Rileva la musica di qualsiasi app; per far ripartire la musica prova prima a riprenderla
  senza aprire l'app, se l'app lo permette; poi manda il tasto PLAY; se ancora non suona apre
  l'app scelta e preme di nuovo PLAY. AlwaysMu riconosce la tua pausa solo sulla musica che ha fatto partire lui o che riparte da sola
  appena colleghi cuffie o auto.
- **`AlwaysMu-1.0.N-completa.apk`**: in più usa l'accesso alle notifiche per vedere
  le sessioni multimediali e premere play direttamente sull'app scelta, anche senza aprirla.
  Guarda anche i pulsanti delle notifiche dell'app scelta per premere Play. Con l'accesso concesso scrive anche la riga di diagnostica
  del brano osservato in *Ultimi comandi*, leggendo titolo e artista del
  brano della sola app scelta solo in memoria per il confronto, mai salvati o mostrati e
  senza un'opzione dedicata. Play Protect può bloccarne l'installazione.

## Download dell'APK

Ogni push su `main_claude` (o `main`) avvia GitHub Actions (`.github/workflows/build-apk.yml`):
l'APK viene compilato e pubblicato nella pagina **Releases** della repo
(`AlwaysMu-1.0.<numero>.apk`). Scarica l'ultima release e installala sul telefono
(serve consentire l'installazione da origini sconosciute).

Gli APK sono firmati sempre con la stessa chiave (`app/debug.keystore`, chiave di debug
non segreta), quindi una nuova versione si installa sopra la precedente. Gli APK delle release
sono APK *release* (non debuggable) e includono il profilo d'avvio (Baseline Profile), che
serve ad aprire l'app più in fretta; le impostazioni si conservano nell'aggiornamento.

## "App was denied access" / impostazioni con limitazioni

Android 13+ blocca *Accesso alle notifiche* e *Mostra sopra altre app* per le app
installate da APK. Per sbloccarle: **Impostazioni → App → AlwaysMu → ⋮ (in alto a destra)
→ "Consenti impostazioni con limitazioni"**, poi attiva i due permessi.
Se tocchi *«Concedi»* e il permesso resta negato, la riga stessa mostra questo suggerimento
con il pulsante *«Apri Info app»*: compare solo dopo un *«Concedi»*, e sparisce quando il
permesso è concesso.

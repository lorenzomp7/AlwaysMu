# Compatibilità delle app musicali

Che cosa offre ognuna delle 13 app di `MusicApp.KNOWN` e quale metodo di avvio
funziona davvero. Serve ai punti 8 (ripresa con `EXTRA_RECENT`), 9 (`MethodRanker`),
13 (riproduci qualcosa con ricerca vuota) e 21 (pulsante «Prova questa app») del Piano.

Stato (2026-11-24): **indizi da fonti pubbliche compilati** (sezione qui sotto) per tutte
le 13 app. La tabella «dichiarato nel manifest» si riempie dagli APK con lo script; la parte
«provato» va fatta sul telefono, app per app.

## Come si aggiorna, tutto dalla chat

Manda gli APK (`.apk`, `.apks`, `.xapk` o `.apkm`) in una chat di Claude Code o Claude,
oppure, in Claude Code sul PC, indica la cartella dove li hai scaricati, e scrivi:

> Fai l'audit delle app musicali con questi APK.

Claude segue la skill `audit-app-musicali`: analizza i manifest
(`scripts/audit_app_musicali.py --apk`), riempie la tabella qui sotto e fa il commit.
Il telefono non serve. REA è già collegato come strumento in ogni sessione Claude Code su
questa repo (`.mcp.json`); per leggere i manifest con REA serve JADX, che sul PC installa
`.claude\rea\installa-windows.ps1` (0 €); nel cloud e su Linux lo installa `.claude/rea/installa.sh`. Senza JADX si usa il lettore interno `scripts/axml.py`,
che legge il manifest binario senza programmi esterni.

Si leggono solo le dichiarazioni dei manifest e lo stato delle sessioni, per
interoperabilità: nessun codice delle app viene copiato.


## Indizi da fonti pubbliche (prima degli APK)

Un'app che funziona in **Android Auto** deve avere un media browser service esportato
(`MediaBrowserService` o `MediaLibraryService` di Media3): Android Auto lo usa per trovarla
e mostrarne i contenuti ([Android Developers](https://developer.android.com/training/cars/media),
[Media3 per auto](https://developer.android.com/media/implement/surfaces/cars?hl=en)). Le app che
si avviano con «Ehi Google, metti X su <app>» ricevono `onPlayFromSearch()` nella sessione, e
con query vuota devono suonare il contenuto «corrente»
([Google Assistant e app media](https://developer.android.com/media/implement/assistant)): è il
caso del punto 13. Questi sono **indizi**, non dati del manifest: vanno confermati con lo
script sugli APK e con la prova sul telefono (molte app accettano solo client noti).

| App | Android Auto | Fonte | Indizio per AlwaysMu |
|---|---|---|---|
| Spotify | sì | [Digital Trends](https://www.digitaltrends.com/phones/best-android-auto-apps/), [Google](https://support.google.com/androidauto/answer/6348327?hl=en) | MediaBrowserService probabile; comando vocale documentato da Google; utenti segnalano avvio a voce che apre l'app senza suonare ([Spotify Community](https://community.spotify.com/t5/Android/Google-Assistant-not-able-to-control-Spotify/m-p/5794597/highlight/true)) |
| Amazon Music | sì | [Android Central](https://androidcentral.com/these-apps-are-compatible-android-auto), [Google](https://support.google.com/androidauto/answer/6348327?hl=en) | MediaBrowserService probabile; comando vocale documentato |
| Deezer | sì | [SlashGear](https://www.slashgear.com/1276055/best-music-apps-android-auto/) | MediaBrowserService probabile |
| Tidal | sì | [supporto Tidal](https://support.tidal.com/hc/en-us/articles/18907040043921) | MediaBrowserService probabile; controllo anche a telefono bloccato |
| Apple Music | sì | [BGR](https://bgr.com/2114973/apps-you-might-not-realize-are-compatible-with-android-auto) | MediaBrowserService probabile |
| YouTube Music | sì | [Google](https://support.google.com/androidauto/answer/6348327?hl=en) | MediaBrowserService probabile; comando vocale documentato; in background di norma solo con Premium |
| SoundCloud | sì | [SoundCloud Help](https://help.soundcloud.com/hc/en-us/articles/1260804622950-Apple-CarPlay-Android-Auto) | MediaBrowserService probabile |
| Qobuz | sì (dalla 5.2.0, 2019), anche comandi vocali | [Qobuz](https://community.qobuz.com/news-en/2019/10/24/qobuz-is-now-compatible-with-android-auto), [Qobuz Help](https://help.qobuz.com/en/articles/602448-how-to-listen-to-qobuz) | MediaBrowserService probabile; voce dalla 6.2 |
| Idagio | sì | [supporto Idagio](https://support.idagio.com/en/articles/10232971-how-to-use-idagio-with-android-auto) | MediaBrowserService probabile |
| Mixcloud | sì (dalla 32.3.0, con voce) | [note di versione](https://www.apkmirror.com/apk/mixcloud/mixcloud-radio-dj-mixes/mixcloud-radio-dj-mixes-32-3-0-release/mixcloud-radio-dj-mixes-32-3-0-android-apk-download/) | MediaBrowserService probabile |
| Audiomack | non trovato nelle fonti consultate | — | da APK |
| Bandcamp | sì (solo la propria collezione) | [Bandcamp Help](https://get.bandcamp.help/en/articles/15263101-stream-your-bandcamp-collection-via-android-auto-apple-carplay) | MediaBrowserService probabile |
| Brave Browser | no (è un browser, non un'app media per Android Auto) | — | niente MediaBrowserService atteso: solo sessione della scheda e tasto media |

## Dichiarato nel manifest

Che cosa significa ogni colonna:

- **MediaBrowserService**: servizio con l'azione `android.media.browse.MediaBrowserService`.
  Se è esportato, AlwaysMu può provare a riprendere la musica senza aprire l'app (punto 8).
  Molte app accettano solo client conosciuti: lo dice solo la prova.
- **Media3 (library, session)**: servizio `androidx.media3.session.MediaLibraryService` o
  `androidx.media3.session.MediaSessionService` (app costruite con Media3). Anche questi
  rispondono al collegamento classico usato da AlwaysMu (punto 50): conta che siano esportati e
  senza permesso. Lo script scrive «sì (permesso X)» per un servizio esportato ma protetto.
- **MEDIA_BUTTON**: ricevitore di `android.intent.action.MEDIA_BUTTON`, cioè il tasto PLAY
  inviato direttamente all'app. AlwaysMu lo usa solo se è esportato e senza permesso
  (`ReceiverPicker`, punto 35); altrimenti passa al tasto di sistema. Fonte di Tidal, Apple Music
  e Amazon Music: APK analizzati il 24/11/2026 (rev. 24).
- **PLAY_FROM_SEARCH**: attività con `android.media.action.MEDIA_PLAY_FROM_SEARCH`,
  da usare quando non c'è niente da riprendere (punto 13).
- **Sessione (azioni)**: `dumpsys media_session` durante la riproduzione: stato e azioni
  che la sessione dichiara (`PLAY`, `PLAY_FROM_SEARCH`, …). Solo con un telefono
  collegato (`--sessione`); dagli APK resta «non provata».

Fonte delle colonne MediaBrowserService e Media3: APK analizzati il 24/11/2026 (rev. 24). Dove
c'è scritto «da completare con l'audit» il dato non è ancora stato letto dall'APK.

| App | Pacchetto | MediaBrowserService | Media3 (library, session) | MEDIA_BUTTON | PLAY_FROM_SEARCH | Sessione (azioni) |
|---|---|---|---|---|---|---|
| Spotify | com.spotify.music | esportato | library, esportato (`SpotifyMediaLibraryService`) | | | |
| Amazon Music | com.amazon.mp3 | esportato | solo interno, non esportato | esportato (`MediaButtonReceiver`) | | |
| Deezer | deezer.android.app | esportato | da completare con l'audit | | | |
| Tidal | com.aspiro.tidal | esportato | da completare con l'audit | non esportato (`ExtendedMediaButtonReceiver`) | | |
| Apple Music | com.apple.android.music | esportato | dichiarato (`MediaPlaybackService`); esportazione da completare con l'audit | solo sul servizio (`MediaPlaybackService`) | | |
| YouTube Music | com.google.android.apps.youtube.music | esportato | da completare con l'audit | | | |
| SoundCloud | com.soundcloud.android | esportato | da completare con l'audit | | | |
| Qobuz | com.qobuz.music | esportato | library (`MusicService`); esportazione da completare con l'audit | | | |
| Idagio | com.idagio.app | esportato | da completare con l'audit | | | |
| Mixcloud | com.mixcloud.player | esportato | da completare con l'audit | | | |
| Audiomack | com.audiomack | esportato | da completare con l'audit | | | |
| Bandcamp | com.bandcamp.android | esportato | da completare con l'audit | | | |
| Brave Browser | com.brave.browser | no | da completare con l'audit | | | |

## Provato sul telefono

Per ogni metodo: ✓ parte, ✗ non parte, – non provato. «Play dalla notifica» vale solo per la
versione completa. Prova con l'app chiusa
(rimossa dalle recenti) e schermo bloccato, poi con l'app in background.

| App | Sessione | Play dalla notifica | Browser `EXTRA_RECENT` | Tasto all'app | Tasto di sistema | Apertura + play | Ricerca vuota | Telefono / versione app | Note |
|---|---|---|---|---|---|---|---|---|---|
| Spotify | – | – | – | – | – | – | – | | |
| Amazon Music | – | – | – | – | – | – | – | | |
| Deezer | – | – | – | – | – | – | – | | |
| Tidal | – | – | – | – | – | – | – | | |
| Apple Music | – | – | – | – | – | – | – | | |
| YouTube Music | – | – | – | – | – | – | – | | In background di norma suona solo con Premium (Piano, punto 21) |
| SoundCloud | – | – | – | – | – | – | – | | |
| Qobuz | – | – | – | – | – | – | – | | |
| Idagio | – | – | – | – | – | – | – | | |
| Mixcloud | – | – | – | – | – | – | – | | |
| Audiomack | – | – | – | – | – | – | – | | |
| Bandcamp | – | – | – | – | – | – | – | | |
| Brave Browser | – | – | – | – | – | – | – | | Senza la scheda con l'audio non riparte; con una pagina da aprire AlwaysMu la riapre e poi preme Play, punto 33 |

Le differenze tra «dichiarato» e «provato» vanno spiegate nelle note (per esempio un
MediaBrowserService esportato che rifiuta i client sconosciuti).

## Controllo in app (#21)

Fase A, in sola lettura: in *App musicale* il pulsante «Prova questa app» apre una schermata
sull'app selezionata (per «App musicale predefinita del telefono», il pacchetto risolto fresco all'apertura,
con etichetta e pacchetto; se non si risolve, è AlwaysMu stesso o il selettore di sistema, la
schermata lo spiega e il controllo resta disabilitato). «Controlla compatibilità» controlla cosa
dichiara l'app, senza avviare la musica e senza aprirla: nessun comando, nessun tasto, nessuna
apertura, nessun collegamento al suo servizio, nessun permesso chiesto da lì.

Significato degli esiti, righe S N R B K L più Q (ricerca vuota) e U (pagina scelta, punto 33), poi permessi di AlwaysMu e
contesto «Situazione adesso» (chiamata, fase, fascia di silenzio, pausa: solo informativo):

- **dichiarato / non dichiarato**: l'app dichiara o no quel modo (servizio multimediale per la
  ripresa, ricevitore MEDIA_BUTTON per il tasto diretto, icona nel launcher per l'apertura —
  «senza icona nel launcher» non vuol dire «non installata» —, attività play-from-search per la
  ricerca vuota, con «Riproduci qualcosa» scelto o no per il dispositivo attivo nel dettaglio). Il tasto di sistema è
  sempre possibile da inviare, con esito non garantito. Per la pagina scelta U: nessuna pagina
  impostata = opzione spenta; pagina impostata e gestore https dichiarato nell'app = dichiarato;
  pagina impostata senza gestore = non dichiarato (al tentativo AlwaysMu apre l'app come sempre).
  Il gestore si interroga solo se una pagina è impostata e nella tabella finiscono solo codici:
  mai l'indirizzo o il sito. La sintesi non cambia per U.
- **presente ora / assente ora**: sessione multimediale dell'app (solo versione completa con
  accesso alle notifiche, con il solo codice di stato, mai il titolo) o unico pulsante Play
  sicuro sulle sue notifiche, con controlli multimediali o con pulsanti (solo completa con
  l'accesso alle notifiche, senza opzioni per app; non si distingue tra pulsante ambiguo, Pause presente o nessun pulsante).
- **non verificabile / permesso mancante / non applicabile**: nella standard la sessione è non
  verificabile (mai «assente»: senza accesso alle notifiche AlwaysMu non la vede) e il Play
  dalla notifica non è applicabile; nella completa senza accesso è permesso mancante. Un
  controllo salvato da una versione con l'opzione per app può mostrare ancora «opzione spenta».

Dichiarato non vuol dire provato, e presente ora non vuol dire che il comando faccia partire
la musica: l'esito vero si vede solo sul telefono. La tabella «Ultimi controlli» in schermata
salva solo pacchetto, data, flavor, versione dell'app e codici degli esiti (ultimo controllo
per app, sola lettura; se l'app si aggiorna dopo il controllo, «da ricontrollare») e si azzera
con la diagnostica. Non riempie le celle «Provato sul telefono» qui sopra — restano – — né la
tabella «Dichiarato nel manifest» del punto 54: la trascrizione manuale in «provato» si fa
solo dopo una prova reale sul telefono, app per app. Per Brave vale la nota fissa in
schermata: è un browser, un'eventuale sessione riguarda solo la scheda con l'audio; con una
pagina da aprire impostata per Brave (punto 33) AlwaysMu la apre al posto dell'app quando gli
altri comandi non bastano e poi preme Play (un solo PLAY, solo se la musica è ancora ferma),
senza pagina apre Brave come sempre. La nota Brave della tabella del punto 21 descrive il
servizio: la «Prova app» non apre la pagina. La pagina vale solo per Brave e per un browser fuori
catalogo (`BrowserPagePolicy`). Le celle «provato» di Brave
restano – finché non c'è una prova reale sul Pixel.
La prova attiva è la Fase B qui sotto.

## Prova reale in app (#21, fase B)

Dalla schermata «Prova questa app», il pulsante «Prova davvero i metodi» apre la schermata
«Prova app» (non esportata). «Avvia la prova» prova uno alla volta i metodi del punto 9 —
S sessione (nella standard solo se la sessione dell'app è visibile), N Play dalla notifica
(solo versione completa), R ripresa senza aprire l'app, B tasto all'app, K tasto di sistema, L
apertura dell'app — prima tutti con l'**app chiusa**, poi tutti con l'**app in background**: 12
passi nella completa (fino a 5 minuti), 8 o 10 nella standard, senza N. Con l'app chiusa il Play
dalla notifica è di norma «non disponibile» (la notifica non c'è) e non dà verdetto.

Per ogni passo: pausa e attesa che la musica si fermi (al massimo 5 s); con l'app chiusa la
chiusura dell'app, poi 1,5 s di attesa; volume al valore scelto per
l'uscita attiva; comando; lettura ogni 250 ms fino alla prima nota, con un tetto di 15 s.
L'apertura dell'app è solo apertura, senza Play dopo: misura le app che ripartono da sole.
Dopo L la prova riporta davanti la sua schermata (stesso invio dell'apertura) e prosegue solo
quando la schermata è di nuovo davanti; se non torna entro 5 s la prova si ferma con un
messaggio (scelta più sicura: nessun comando con l'app provata davanti e nessun passo «in
background» che in realtà non lo è). Di solito serve il permesso «Mostra sopra altre app».
A fine prova il controllo subito parte solo con la schermata visibile; altrimenti si toglie
solo la pausa del servizio.

Chiusura dell'app prima dei passi «app chiusa»:

- **fino ad Android 13** in automatico con `ActivityManager.killBackgroundProcesses` (permesso
  normale `KILL_BACKGROUND_PROCESSES`); un'app in primo piano o con un servizio in primo piano
  resta viva, quindi «chiusa» vuol dire «chiusa se Android la lascia chiudere»;
- **da Android 14** quella chiamata non chiude più le altre app: la prova si ferma prima di ogni
  passo «app chiusa» e chiede «Chiudi l'app: tocca Forza interruzione, poi torna qui», con un
  pulsante che apre le impostazioni dell'app e «Ho chiuso l'app» per proseguire. Nella completa con
  accesso alle notifiche, se la sessione dell'app c'è ancora, «Ho chiuso l'app» non basta: il pannello
  resta con «L'app è ancora aperta: tocca Forza interruzione». Altrimenti AlwaysMu non può
  verificare la chiusura: vale quello che fa l'utente. Durante l'attesa chiamata, cambio
  d'uscita e «Annulla la prova» fermano la prova come sempre; l'attesa ha un tetto di 3 minuti in tutto,
  o di 60 s se la schermata della prova esce da davanti senza tornare, poi la prova si ferma e
  il servizio riprende. Mentre aspetta, lo schermo può spegnersi.

La colonna «Chiusura» dice come è stata chiusa l'app: «in automatico», «a mano con Forza
interruzione» o «non chiusa» (passo fermato prima della chiusura).

Esiti: «musica partita in N ms», «nessuna musica in 15 secondi» (anche subito se la ripresa
è rifiutata o scade o se Android respinge l'apertura), «non disponibile» (nessuna sessione,
nessun servizio di ripresa, nessun ricevitore, nessuna icona), «annullata», «non attribuibile»
(la musica suonava ancora dopo la pausa o è partita durante l'attesa della chiusura, anche
dopo «Ho chiuso l'app», e allora il comando non parte, oppure nella completa
con accesso alle notifiche suona la sessione di un'altra app o nessuna sessione si vede entro
il tetto: nella completa conta solo la sessione dell'app provata, anche con più sessioni in
riproduzione insieme). Nella completa con accesso alle notifiche un'app che suona senza una
sessione visibile risulta quindi sempre «non attribuibile». I non attribuibili non
entrano nelle statistiche. Nella standard il tasto di sistema va all'ultima sessione di
qualunque app: il suo esito si mostra con una nota ma non entra nei metodi ricordati. La prova non
parte in chiamata e si ferma subito con chiamata o suoneria (musica in pausa), al cambio
d'uscita audio e con «Annulla la prova». Durante la prova il controllo automatico resta in pausa
(massimo 10 minuti) e alla fine riparte con un controllo subito.

I verdetti (solo partita o nessuna musica) entrano nelle statistiche del punto 9
(`method_stats`, formato invariato); i risultati in `trial_results` (`AMTRY2`, solo pacchetti,
orari, codici, ms e chiusura, al massimo 30 app, sempre sotto i 16 000 caratteri togliendo le
app più vecchie; i risultati `AMTRY1` della prima versione si leggono ancora) e si azzerano con la diagnostica. «Esporta i risultati»
condivide la tabella Markdown con le stesse colonne di quella qui sotto: si incolla al posto
delle righe corrispondenti.

| App | Metodo | App chiusa | Chiusura | App in background | Note |
|---|---|---|---|---|---|
| Spotify | sessione | da provare | da provare | da provare |  |
| Spotify | Play dalla notifica | da provare | da provare | da provare | Solo versione completa |
| Spotify | ripresa senza aprire l'app | da provare | da provare | da provare |  |
| Spotify | tasto all'app | da provare | da provare | da provare |  |
| Spotify | tasto di sistema | da provare | da provare | da provare |  |
| Spotify | apertura dell'app | da provare | da provare | da provare |  |
| Amazon Music | sessione | da provare | da provare | da provare |  |
| Amazon Music | Play dalla notifica | da provare | da provare | da provare | Solo versione completa |
| Amazon Music | ripresa senza aprire l'app | da provare | da provare | da provare |  |
| Amazon Music | tasto all'app | da provare | da provare | da provare |  |
| Amazon Music | tasto di sistema | da provare | da provare | da provare |  |
| Amazon Music | apertura dell'app | da provare | da provare | da provare |  |
| Deezer | sessione | da provare | da provare | da provare |  |
| Deezer | Play dalla notifica | da provare | da provare | da provare | Solo versione completa |
| Deezer | ripresa senza aprire l'app | da provare | da provare | da provare |  |
| Deezer | tasto all'app | da provare | da provare | da provare |  |
| Deezer | tasto di sistema | da provare | da provare | da provare |  |
| Deezer | apertura dell'app | da provare | da provare | da provare |  |
| Tidal | sessione | da provare | da provare | da provare |  |
| Tidal | Play dalla notifica | da provare | da provare | da provare | Solo versione completa |
| Tidal | ripresa senza aprire l'app | da provare | da provare | da provare |  |
| Tidal | tasto all'app | da provare | da provare | da provare |  |
| Tidal | tasto di sistema | da provare | da provare | da provare |  |
| Tidal | apertura dell'app | da provare | da provare | da provare |  |
| Apple Music | sessione | da provare | da provare | da provare |  |
| Apple Music | Play dalla notifica | da provare | da provare | da provare | Solo versione completa |
| Apple Music | ripresa senza aprire l'app | da provare | da provare | da provare |  |
| Apple Music | tasto all'app | da provare | da provare | da provare |  |
| Apple Music | tasto di sistema | da provare | da provare | da provare |  |
| Apple Music | apertura dell'app | da provare | da provare | da provare |  |
| YouTube Music | sessione | da provare | da provare | da provare | Senza Premium di norma non suona in background |
| YouTube Music | Play dalla notifica | da provare | da provare | da provare | Solo versione completa; Senza Premium di norma non suona in background |
| YouTube Music | ripresa senza aprire l'app | da provare | da provare | da provare | Senza Premium di norma non suona in background |
| YouTube Music | tasto all'app | da provare | da provare | da provare | Senza Premium di norma non suona in background |
| YouTube Music | tasto di sistema | da provare | da provare | da provare | Senza Premium di norma non suona in background |
| YouTube Music | apertura dell'app | da provare | da provare | da provare | Senza Premium di norma non suona in background |
| SoundCloud | sessione | da provare | da provare | da provare |  |
| SoundCloud | Play dalla notifica | da provare | da provare | da provare | Solo versione completa |
| SoundCloud | ripresa senza aprire l'app | da provare | da provare | da provare |  |
| SoundCloud | tasto all'app | da provare | da provare | da provare |  |
| SoundCloud | tasto di sistema | da provare | da provare | da provare |  |
| SoundCloud | apertura dell'app | da provare | da provare | da provare |  |
| Qobuz | sessione | da provare | da provare | da provare |  |
| Qobuz | Play dalla notifica | da provare | da provare | da provare | Solo versione completa |
| Qobuz | ripresa senza aprire l'app | da provare | da provare | da provare |  |
| Qobuz | tasto all'app | da provare | da provare | da provare |  |
| Qobuz | tasto di sistema | da provare | da provare | da provare |  |
| Qobuz | apertura dell'app | da provare | da provare | da provare |  |
| Idagio | sessione | da provare | da provare | da provare |  |
| Idagio | Play dalla notifica | da provare | da provare | da provare | Solo versione completa |
| Idagio | ripresa senza aprire l'app | da provare | da provare | da provare |  |
| Idagio | tasto all'app | da provare | da provare | da provare |  |
| Idagio | tasto di sistema | da provare | da provare | da provare |  |
| Idagio | apertura dell'app | da provare | da provare | da provare |  |
| Mixcloud | sessione | da provare | da provare | da provare |  |
| Mixcloud | Play dalla notifica | da provare | da provare | da provare | Solo versione completa |
| Mixcloud | ripresa senza aprire l'app | da provare | da provare | da provare |  |
| Mixcloud | tasto all'app | da provare | da provare | da provare |  |
| Mixcloud | tasto di sistema | da provare | da provare | da provare |  |
| Mixcloud | apertura dell'app | da provare | da provare | da provare |  |
| Audiomack | sessione | da provare | da provare | da provare |  |
| Audiomack | Play dalla notifica | da provare | da provare | da provare | Solo versione completa |
| Audiomack | ripresa senza aprire l'app | da provare | da provare | da provare |  |
| Audiomack | tasto all'app | da provare | da provare | da provare |  |
| Audiomack | tasto di sistema | da provare | da provare | da provare |  |
| Audiomack | apertura dell'app | da provare | da provare | da provare |  |
| Bandcamp | sessione | da provare | da provare | da provare |  |
| Bandcamp | Play dalla notifica | da provare | da provare | da provare | Solo versione completa |
| Bandcamp | ripresa senza aprire l'app | da provare | da provare | da provare |  |
| Bandcamp | tasto all'app | da provare | da provare | da provare |  |
| Bandcamp | tasto di sistema | da provare | da provare | da provare |  |
| Bandcamp | apertura dell'app | da provare | da provare | da provare |  |
| Brave Browser | sessione | da provare | da provare | da provare | Senza la scheda con l'audio non riparte; con una pagina da aprire AlwaysMu la riapre e poi preme Play, punto 33 |
| Brave Browser | Play dalla notifica | da provare | da provare | da provare | Solo versione completa; Senza la scheda con l'audio non riparte; con una pagina da aprire AlwaysMu la riapre e poi preme Play, punto 33 |
| Brave Browser | ripresa senza aprire l'app | da provare | da provare | da provare | Senza la scheda con l'audio non riparte; con una pagina da aprire AlwaysMu la riapre e poi preme Play, punto 33 |
| Brave Browser | tasto all'app | da provare | da provare | da provare | Senza la scheda con l'audio non riparte; con una pagina da aprire AlwaysMu la riapre e poi preme Play, punto 33 |
| Brave Browser | tasto di sistema | da provare | da provare | da provare | Senza la scheda con l'audio non riparte; con una pagina da aprire AlwaysMu la riapre e poi preme Play, punto 33 |
| Brave Browser | apertura dell'app | da provare | da provare | da provare | Senza la scheda con l'audio non riparte; con una pagina da aprire AlwaysMu la riapre e poi preme Play, punto 33 |

## Ripresa automatica alla connessione (punto 47)

App che alla connessione di cuffie o auto possono far ripartire la musica da sole. AlwaysMu usa
per queste app una finestra di almeno 10 s (`ConnectGrace.SELF_RESUMING_PACKAGES`) e allo
scadere un solo controllo: se la musica è già partita non invia nulla.

| App | Riceve la connessione (manifest) | Riprende da sola (provato) | Note |
|---|---|---|---|
| Spotify | `BluetoothConnectionStateReceiver` (A2DP e LE Audio) | – | |
| YouTube Music | `BluetoothA2dpReceiver` | – | |
| Amazon Music | `BluetoothHeadsetReceiver` | – | |
| Poweramp | impostazione `ignore_bt_sec` | – | Non nel catalogo: si sceglie dal pannello del campo «App da avviare» |

Fonte: APK analizzati il 24/11/2026 (rev. 24).

## Ripresa senza aprire l'app (punti 8 e 50)

Implementato (`BrowserResume.kt`): quando l'app scelta non ha una sessione attiva (sempre nella
versione standard, nella completa se l'app è chiusa) AlwaysMu si collega al suo servizio
multimediale esportato con `EXTRA_RECENT`, come fa System UI da Android 11 per il pulsante
«riprendi» dei controlli multimediali, e invia `prepare()` + `play()` senza aprire l'app.
Una ripresa per tentativo: al massimo 4 s per il collegamento (anche con due servizi), poi la
verifica della musica (fino a 8 s se sta caricando), quindi circa 12 s nel caso peggiore; se non
suona si passa al tasto PLAY e poi all'apertura. Il collegamento resta aperto durante la verifica e
si chiude a fine tentativo; se la musica sta ancora caricando dopo la ripresa resta aperto fino al
controllo successivo (al massimo 35 s), per non interrompere la partenza.

- **Quale servizio**: solo del pacchetto dell'app, esportato e senza permesso. Prima chi dichiara
  il servizio classico (`MediaBrowserService`, anche insieme a Media3: tipo CM), poi Media3 library
  (ML), poi Media3 session (MS); al massimo due. Il secondo si prova solo dopo un rifiuto, un
  errore o un collegamento perso (il processo dell'app muore prima di rispondere), se restano
  almeno 1,5 s dei 4 s.
- **Perché non serve la libreria Media3**: `MediaSessionService` e `MediaLibraryService` di Media3
  rispondono anche al collegamento classico del framework (`android.media.browse.MediaBrowser`),
  la stessa strada di System UI. AlwaysMu non aggiunge librerie, permessi né componenti esportati:
  dichiara solo le tre azioni nelle `<queries>` del manifest per vedere i servizi delle altre app.
- **Righe del registro** (*Ultimi comandi*): «Comando a <app>: ripresa senza aprire l'app», poi
  una riga per ogni servizio provato, «Ripresa senza aprire <app>: <esito> (<tipo>, <durata>)».
  Esiti: *comando inviato* (collegato, play inviato), *musica già in partenza* (collegato, nessun
  comando), *rifiutata dall'app* (l'app accetta solo client noti), *nessuna risposta* (4 s),
  *collegamento perso*, *errore*, *annullata* (chiamata, uscita audio scollegata o tentativo
  finito), *musica fermata alla chiusura del collegamento* (`DROP`: riga scritta 3 s dopo la fine
  del tentativo, quando l'app ferma la musica appena AlwaysMu si scollega; il successo della
  ripresa diventa un fallimento e la fermata non conta come tua pausa). Tipi: servizio classico, classico e Media3, Media3 library, Media3 session. Sul disco
  la riga è `BRW` con il codice `ESITO_TIPO` (es. `PLAY_CM`, `REFUSED_ML`): mai nomi di classe.
- **Come riempire la colonna «Browser `EXTRA_RECENT`»** di «Provato sul telefono»: ✓ se dopo
  «comando inviato» o «musica già in partenza» la riga «Esito» del tentativo è «musica partita»
  senza altri comandi nel mezzo; ✗ con «rifiutata dall'app», «nessuna risposta», «errore», o con
  «comando inviato» seguito da altri comandi o da «nessuna musica». Annota il tipo di servizio
  nelle note; ✗ anche con «musica fermata alla chiusura del collegamento» dopo «musica partita».
  Un «comando inviato» senza musica su Android 12 e successivi può voler dire che l'app non può
  partire in primo piano dallo sfondo: `MethodRanker` impara e dopo 3 fallimenti di fila prova
  prima gli altri metodi. Due tentativi di fila finiti «ancora in caricamento» con la ripresa
  come ultimo comando contano anch'essi come un fallimento della ripresa.
- **Pause dopo la chiusura**: una fermata vista entro 10 s dalla chiusura di un collegamento tenuto
  aperto non è una tua pausa; una pausa più tardi conta. Una fermata dovuta alla chiusura ma vista
  solo più tardi la copre il controllo a 3 s (riga `DROP`), che azzera il riconoscimento della pausa.

## Ordine iniziale dei metodi (`MethodRanker`, punto 9)

Implementato (Piano N° 9, 8 e 12): nella versione completa l'ordine iniziale per tutte le
app è `MethodRanker.DEFAULT_ORDER`, sessione → Play dalla notifica → ripresa senza aprire
l'app → tasto all'app → tasto di sistema → apertura (codici `S N R B K L`); nella standard
il Play dalla notifica non c'è e l'ordine resta `S R B K L` (i dati salvati dalla 1.0.12,
senza `R`, restano validi; le statistiche `N` si conservano anche nella standard, ma un
preferito `N` lì si ignora). Il Play dalla notifica (punto 12) è solo completa, senza opzioni per app: con
l'accesso alle notifiche guarda solo i pulsanti delle notifiche di quell'app (con controlli
multimediali o con pulsanti), una volta per tentativo, e la colonna «Play dalla notifica» di
«Provato sul telefono» resta – finché non è provato sul telefono. Sul telefono ogni app
impara da sola: prima l'ultimo metodo riuscito, dimenticato dopo 3 fallimenti di fila, ordine
standard ogni 10 tentativi (opzione «Ricorda il metodo…», acceso di default). Un ordine iniziale
diverso per app resta da decidere con i dati delle due tabelle.

Come riempire «Provato sul telefono» dal registro (*Ultimi comandi* → *Copia*): per ogni
tentativo la riga «Comando a … : <metodo>» dice il metodo provato e la riga «Esito» subito dopo
se la musica è partita. ✓ al metodo dell'ultimo comando prima di «Esito: musica partita», ✗ ai
comandi precedenti dello stesso tentativo e a tutti quelli prima di «Esito: nessuna musica»;
dopo «apertura dell'app» il risultato vale per la colonna «Apertura + play». Annota telefono e
versione dell'app; righe «Tentativo annullato» o «ancora in caricamento» non contano.

La ripresa con `EXTRA_RECENT` dopo sessione e Play dalla notifica (solo completa) è ora l'ordine standard per tutte le app che hanno un servizio esportato
(punto 8); per Brave, senza servizio, non si prova. Con nulla da riprendere vale la scelta del dispositivo (punto 13, senza scelta
niente): ricerca vuota con `setPackage` e componente dell'app, prima dalla sessione nella
completa, oppure playlist.

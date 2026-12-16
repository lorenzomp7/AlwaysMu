package com.alwaysmu.app

/**
 * Comandi che un tentativo di avvio può dare. RESUME è la ripresa senza aprire l'app con
 * MediaBrowser ed EXTRA_RECENT (Piano N° 8, [BrowserResume]): asincrona, con un tetto proprio.
 * SEARCH è il play-from-search con ricerca vuota (Piano N° 13, [PlayFromSearchPolicy]): ultima
 * risorsa, solo se il dispositivo ha scelto «Riproduci qualcosa» e dopo un'apertura. URL è la pagina
 * scelta da aprire al posto dell'app (Piano N° 33, [UrlFallbackPolicy]):
 * sostituisce LAUNCH nello stesso tetto di apertura ed esclude SEARCH.
 */
enum class StartCommand { PLAY, PLAY_PAUSE, LAUNCH, RESUME, SEARCH, URL }

/** Come arriva il play: sessione dell'app, pulsante Play della sua notifica multimediale (Piano N° 12, solo completa), ricevitore MEDIA_BUTTON dell'app, tasto di sistema. */
enum class PlayMethod { SESSION, NOTIFICATION, APP_BUTTON, SYSTEM_KEY }

enum class AttemptResult { PLAYING, STILL_STARTING, NO_MUSIC, CANCELLED }

/** Un comando dato durante un tentativo: per LAUNCH, RESUME, SEARCH e URL nessun metodo. */
data class AttemptStep(val cmd: StartCommand, val method: PlayMethod?)

/**
 * Riepilogo di un tentativo: nel registro «Ultimi comandi» (Piano N° 7) e, con i passi in ordine
 * e il pacchetto, per ricordare il metodo che funziona (Piano N° 9, [MethodRanker.judge]).
 */
data class AttemptOutcome(
    val result: AttemptResult,
    val plays: Int,
    val playPauses: Int,
    val launches: Int,
    val methods: List<PlayMethod>,
    val startedAtMs: Long,
    val endedAtMs: Long,
    val steps: List<AttemptStep> = emptyList(),
    val pkg: String = "",
    /** Riprese senza aprire l'app (0 o 1). */
    val resumes: Int = 0,
    /** Ricerche vuote play-from-search (0 o 1, Piano N° 13). */
    val searches: Int = 0,
    /** Play dalla notifica multimediale (0 o 1, Piano N° 12, solo completa). */
    val notificationPlays: Int = 0,
    /** Pagine scelte aperte al posto dell'app (0 o 1, Piano N° 33); mai l'indirizzo. */
    val urls: Int = 0,
)

/** Scelta del metodo di play da una lista ordinata (con il Piano N° 9 l'ordine di [MethodRanker.playOrder]). */
object PlayMethods {
    val DEFAULT_ORDER = listOf(
        PlayMethod.SESSION, PlayMethod.NOTIFICATION, PlayMethod.APP_BUTTON, PlayMethod.SYSTEM_KEY,
    )

    /**
     * Primo disponibile e non da evitare; null se non ce n'è nessuno (Piano N° 12:
     * nessun ripiego sul tasto di sistema fuori ordine, disponibilità o budget).
     * Nella standard [PlayMethod.NOTIFICATION] non è mai tra i disponibili.
     */
    fun pick(
        available: Set<PlayMethod>,
        avoid: Set<PlayMethod> = emptySet(),
        order: List<PlayMethod> = DEFAULT_ORDER,
    ): PlayMethod? = order.firstOrNull { it in available && it !in avoid }
}

/**
 * Tetto ai comandi di un tentativo di avvio (Piano N° 6, 49, 8, 13 e 12, logica pura): al massimo
 * [maxPlays] PLAY normali (sessione, tasto all'app, tasto di sistema), [maxNotificationPlays]
 * Play dalla notifica multimediale con un tetto separato che non consuma i PLAY normali,
 * [maxResumes] riprese senza aprire l'app, [maxLaunches] aperture dell'app,
 * [maxPlayPauses] PLAY_PAUSE di riserva e [maxSearches] ricerche vuote play-from-search: al massimo
 * 7 comandi, e solo se il Play dalla notifica è usato nella versione completa
 * (altrimenti 6). La pagina scelta U (Piano N° 33) condivide il tetto di apertura con
 * LAUNCH (`launches + urls < 1`) ed esclude la ricerca vuota: totale invariato.
 * Nessun comando durante una chiamata o se la musica suona o sta già partendo.
 */
class AttemptBudget(
    val maxPlays: Int = 2,
    val maxLaunches: Int = 1,
    val maxPlayPauses: Int = 1,
    val startedAtMs: Long = 0L,
    val pkg: String = "",
    val maxResumes: Int = 1,
    val maxSearches: Int = 1,
    val maxNotificationPlays: Int = 1,
) {
    var plays = 0
        private set
    var resumes = 0
        private set
    var playPauses = 0
        private set
    /** Comandi di apertura tentati, anche se Android rifiuta l'intent. */
    var launches = 0
        private set
    /** Ricerche vuote play-from-search tentate, anche se Android rifiuta l'intent. */
    var searches = 0
        private set
    /** Play dalla notifica tentati (Piano N° 12), anche se l'invio del PendingIntent fallisce. */
    var notificationPlays = 0
        private set
    /** Pagine scelte tentate (Piano N° 33), anche se l'invio fallisce dopo il preflight. */
    var urls = 0
        private set
    private val usedMethods = mutableListOf<PlayMethod>()
    val methods: List<PlayMethod> get() = usedMethods.toList()
    private val usedSteps = mutableListOf<AttemptStep>()
    /** Comandi dati, nell'ordine. */
    val steps: List<AttemptStep> get() = usedSteps.toList()

    /**
     * PLAY_PAUSE solo con l'opzione dell'app accesa, dopo almeno un PLAY normale o dalla
     * notifica (la ripresa non conta; anche il solo Play dalla notifica lo abilita, Piano N° 12), una
     * volta e mai se è comparso un nuovo player (un secondo PLAY_PAUSE o uno su musica che parte la fermerebbe).
     * SEARCH (ricerca vuota, Piano N° 13) solo con la scelta del dispositivo ([searchEnabled]), dopo
     * almeno un'apertura dell'app (così la cadenza resta quella del backoff), mai dopo una
     * pagina scelta U (Piano N° 33) e una volta per tentativo; con [beforeOpening] (Piano N° 38,
     * telefono bloccato e opzione spenta) anche prima dell'apertura. URL solo con pagina
     * configurata ([urlConfigured]) e apertura disponibile ([openingAvailable]: app
     * apribile e gestore presente), nello stesso tetto di LAUNCH.
     */
    fun allows(
        cmd: StartCommand,
        phase: PlaybackPhase,
        inCall: Boolean,
        playPauseEnabled: Boolean = false,
        newMediaPlayer: Boolean = false,
        searchEnabled: Boolean = false,
        urlConfigured: Boolean = false,
        openingAvailable: Boolean = false,
        beforeOpening: Boolean = false,
    ): Boolean {
        if (inCall || phase != PlaybackPhase.STOPPED) return false
        return when (cmd) {
            StartCommand.PLAY -> plays < maxPlays
            StartCommand.LAUNCH -> launches + urls < maxLaunches
            StartCommand.URL -> urlConfigured && openingAvailable && launches + urls < maxLaunches
            StartCommand.RESUME -> resumes < maxResumes
            StartCommand.PLAY_PAUSE -> playPauseEnabled && plays + notificationPlays >= 1 &&
                playPauses < maxPlayPauses && !newMediaPlayer
            StartCommand.SEARCH -> searchEnabled && (launches >= 1 || beforeOpening) && urls == 0 && searches < maxSearches
        }
    }

    /**
     * Un PLAY con questo [method] è ancora nel tetto? Solo a musica ferma e fuori
     * chiamata. Il Play dalla notifica (Piano N° 12) ha il tetto separato
     * [maxNotificationPlays] e richiede [notificationEnabled] (riletto fresco dal
     * servizio: vero solo nella completa); gli altri metodi condividono [maxPlays].
     */
    fun allowsPlay(
        method: PlayMethod,
        phase: PlaybackPhase,
        inCall: Boolean,
        notificationEnabled: Boolean = false,
    ): Boolean {
        if (inCall || phase != PlaybackPhase.STOPPED) return false
        return if (method == PlayMethod.NOTIFICATION) {
            notificationEnabled && notificationPlays < maxNotificationPlays
        } else {
            plays < maxPlays
        }
    }

    /**
     * Metodi da evitare ora per il solo budget (logica pura): PLAY normali esauriti
     * evitano sessione, tasto all'app e tasto di sistema ma non la notifica; Play
     * dalla notifica esaurito o non abilitato evita la notifica ma non gli altri.
     */
    fun avoidMethods(notificationEnabled: Boolean = false): Set<PlayMethod> = buildSet {
        if (plays >= maxPlays) {
            add(PlayMethod.SESSION)
            add(PlayMethod.APP_BUTTON)
            add(PlayMethod.SYSTEM_KEY)
        }
        if (!notificationEnabled || notificationPlays >= maxNotificationPlays) {
            add(PlayMethod.NOTIFICATION)
        }
    }

    fun record(cmd: StartCommand, method: PlayMethod? = null) {
        when (cmd) {
            // Il Play dalla notifica conta solo nel suo tetto, mai nei PLAY normali.
            StartCommand.PLAY -> if (method == PlayMethod.NOTIFICATION) notificationPlays++ else plays++
            StartCommand.PLAY_PAUSE -> playPauses++
            StartCommand.LAUNCH -> launches++
            StartCommand.RESUME -> resumes++
            StartCommand.SEARCH -> searches++
            StartCommand.URL -> urls++
        }
        // Ripresa, ricerca vuota e pagina scelta non sono metodi di play: mai tra i metodi usati.
        val playMethod = if (cmd == StartCommand.PLAY || cmd == StartCommand.PLAY_PAUSE) method else null
        if (cmd == StartCommand.PLAY || cmd == StartCommand.PLAY_PAUSE) method?.let { usedMethods += it }
        usedSteps += AttemptStep(cmd, playMethod)
    }

    fun outcome(result: AttemptResult, endedAtMs: Long): AttemptOutcome =
        AttemptOutcome(
            result, plays, playPauses, launches, methods, startedAtMs, endedAtMs, steps, pkg,
            resumes, searches, notificationPlays, urls,
        )

}

/**
 * Blocco del PLAY_PAUSE di riserva (logica pura): dopo un tentativo che l'ha usato e non è finito
 * con la musica partita (senza musica, annullato o ancora in caricamento), niente riserva nei tentativi successivi finché la musica non è stata vista partire
 * (esito PLAYING o musica locale vista dal controllo periodico) o fino a una nuova connessione. Nella versione standard Spotify Connect o Cast
 * non si vedono: senza blocco verrebbero messi in pausa ad ogni tentativo.
 */
class PlayPauseLock {
    var locked = false
        private set

    fun onAttemptFinished(o: AttemptOutcome) {
        when {
            o.result == AttemptResult.PLAYING -> locked = false
            // Anche annullato o ancora in caricamento: il PLAY_PAUSE potrebbe aver fermato musica non vista.
            o.playPauses > 0 -> locked = true
        }
    }

    fun onConnect() {
        locked = false
    }

    /**
     * Il controllo periodico vede musica: sblocca solo se suona il telefono stesso
     * (flusso locale), non per sessioni remote come Spotify Connect o Cast.
     */
    fun onMusicSeen(localActive: Boolean) {
        if (localActive) locked = false
    }

    /** Opzione dell'app accesa e riserva non bloccata. */
    fun allows(optionEnabled: Boolean): Boolean = optionEnabled && !locked
}

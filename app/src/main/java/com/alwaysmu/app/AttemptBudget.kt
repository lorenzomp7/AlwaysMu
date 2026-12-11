package com.alwaysmu.app

/**
 * Comandi che un tentativo di avvio può dare. RESUME è la ripresa senza aprire l'app con
 * MediaBrowser ed EXTRA_RECENT (Piano N° 8, [BrowserResume]): asincrona, con un tetto proprio.
 * SEARCH è il play-from-search con ricerca vuota (Piano N° 13, [PlayFromSearchPolicy]): ultima
 * risorsa, solo con l'opt-in per app e dopo un'apertura.
 */
enum class StartCommand { PLAY, PLAY_PAUSE, LAUNCH, RESUME, SEARCH }

/** Come arriva il tasto: sessione dell'app, ricevitore MEDIA_BUTTON dell'app, tasto di sistema. */
enum class PlayMethod { SESSION, APP_BUTTON, SYSTEM_KEY }

enum class AttemptResult { PLAYING, STILL_STARTING, NO_MUSIC, CANCELLED }

/** Un comando dato durante un tentativo: per LAUNCH, RESUME e SEARCH nessun metodo. */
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
)

/** Scelta del metodo di play da una lista ordinata (con il Piano N° 9 l'ordine di [MethodRanker.playOrder]). */
object PlayMethods {
    val DEFAULT_ORDER = listOf(PlayMethod.SESSION, PlayMethod.APP_BUTTON, PlayMethod.SYSTEM_KEY)

    /** Primo disponibile e non da evitare; altrimenti SYSTEM_KEY (sempre possibile). */
    fun pick(
        available: Set<PlayMethod>,
        avoid: Set<PlayMethod> = emptySet(),
        order: List<PlayMethod> = DEFAULT_ORDER,
    ): PlayMethod = order.firstOrNull { it in available && it !in avoid } ?: PlayMethod.SYSTEM_KEY
}

/**
 * Tetto ai comandi di un tentativo di avvio (Piano N° 6, 49, 8 e 13, logica pura): al massimo
 * [maxPlays] PLAY, [maxResumes] riprese senza aprire l'app, [maxLaunches] aperture dell'app,
 * [maxPlayPauses] PLAY_PAUSE di riserva e [maxSearches] ricerche vuote play-from-search: al massimo
 * 6 comandi. Nessun comando durante una chiamata o se la musica suona o sta già partendo.
 */
class AttemptBudget(
    val maxPlays: Int = 2,
    val maxLaunches: Int = 1,
    val maxPlayPauses: Int = 1,
    val startedAtMs: Long = 0L,
    val pkg: String = "",
    val maxResumes: Int = 1,
    val maxSearches: Int = 1,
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
    private val usedMethods = mutableListOf<PlayMethod>()
    val methods: List<PlayMethod> get() = usedMethods.toList()
    private val usedSteps = mutableListOf<AttemptStep>()
    /** Comandi dati, nell'ordine. */
    val steps: List<AttemptStep> get() = usedSteps.toList()

    /**
     * PLAY_PAUSE solo con l'opzione dell'app accesa, dopo almeno un PLAY (la ripresa non conta), una
     * volta e mai se è comparso un nuovo player (un secondo PLAY_PAUSE o uno su musica che parte la fermerebbe).
     * SEARCH (ricerca vuota, Piano N° 13) solo con l'opt-in dell'app acceso ([searchEnabled]), dopo
     * almeno un'apertura (così la cadenza resta quella del backoff) e una volta per tentativo.
     */
    fun allows(
        cmd: StartCommand,
        phase: PlaybackPhase,
        inCall: Boolean,
        playPauseEnabled: Boolean = false,
        newMediaPlayer: Boolean = false,
        searchEnabled: Boolean = false,
    ): Boolean {
        if (inCall || phase != PlaybackPhase.STOPPED) return false
        return when (cmd) {
            StartCommand.PLAY -> plays < maxPlays
            StartCommand.LAUNCH -> launches < maxLaunches
            StartCommand.RESUME -> resumes < maxResumes
            StartCommand.PLAY_PAUSE -> playPauseEnabled && plays >= 1 && playPauses < maxPlayPauses && !newMediaPlayer
            StartCommand.SEARCH -> searchEnabled && launches >= 1 && searches < maxSearches
        }
    }

    fun record(cmd: StartCommand, method: PlayMethod? = null) {
        when (cmd) {
            StartCommand.PLAY -> plays++
            StartCommand.PLAY_PAUSE -> playPauses++
            StartCommand.LAUNCH -> launches++
            StartCommand.RESUME -> resumes++
            StartCommand.SEARCH -> searches++
        }
        // Ripresa e ricerca vuota non sono metodi di play: mai tra i metodi usati.
        val playMethod = if (cmd == StartCommand.PLAY || cmd == StartCommand.PLAY_PAUSE) method else null
        if (cmd != StartCommand.RESUME && cmd != StartCommand.SEARCH) method?.let { usedMethods += it }
        usedSteps += AttemptStep(cmd, playMethod)
    }

    fun outcome(result: AttemptResult, endedAtMs: Long): AttemptOutcome =
        AttemptOutcome(result, plays, playPauses, launches, methods, startedAtMs, endedAtMs, steps, pkg, resumes, searches)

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

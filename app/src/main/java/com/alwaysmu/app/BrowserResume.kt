package com.alwaysmu.app

/**
 * Tipo del servizio multimediale esportato dall'app: C classico (MediaBrowserService); CM classico che
 * dichiara anche Media3; ML solo Media3 library; MS solo Media3 session. I servizi Media3 rispondono
 * anche al protocollo classico (MediaBrowser del framework): nessuna libreria in più.
 */
enum class BrowserKind(val code: String) {
    CLASSIC("C"), CLASSIC_MEDIA3("CM"), MEDIA3_LIBRARY("ML"), MEDIA3_SESSION("MS");

    companion object {
        fun fromCode(c: String): BrowserKind? = entries.firstOrNull { it.code == c }
    }
}

/** Servizio dichiarato da un'app per una delle azioni di [BrowserPicker.ACTIONS], senza API Android. */
data class BrowserCandidate(
    val pkg: String,
    val className: String,
    val exported: Boolean,
    val permission: String?,
    val action: String,
)

/** Servizio a cui collegarsi per la ripresa. Nel registro va solo [kind], mai il nome della classe. */
data class BrowserTarget(val pkg: String, val className: String, val kind: BrowserKind)

/** Esito di un collegamento, con il codice del registro. */
enum class BrowserOutcome(val code: String) {
    /** Collegato, `prepare()` + `play()` inviati. */
    PLAY_SENT("PLAY"),
    /** Collegato, ma la musica sta già partendo o suona: nessun comando. */
    NO_PLAY_NEEDED("SKIP"),
    /** L'app ha rifiutato il collegamento (onConnectionFailed). */
    REFUSED("REFUSED"),
    /** Nessuna risposta entro il tetto. */
    TIMEOUT("TIMEOUT"),
    /**
     * Collegamento perso prima di inviare il comando: il processo dell'app muore tra il bind e la
     * risposta (Android chiama onConnectionSuspended anche mentre il collegamento è in corso).
     */
    LOST("LOST"),
    /** Eccezione di Android (servizio sparito, token nullo…). */
    ERROR("ERROR"),
    /** Al collegamento: chiamata, uscita non ammessa o tentativo finito. */
    CANCELLED("CANCEL"),
    /**
     * Musica partita con la ripresa e ferma [BrowserResume.DROP_CHECK_MS] dopo la chiusura del
     * collegamento: l'app la ferma quando AlwaysMu si scollega. Solo nel registro, dopo il tentativo.
     */
    DROPPED("DROP");

    companion object {
        fun fromCode(c: String): BrowserOutcome? = entries.firstOrNull { it.code == c }
    }
}

/** Cosa fare quando il servizio risponde. */
enum class ConnectDecision { PLAY, SKIP_PLAY, CLOSE }

/** Dopo la ripresa: verifica della musica o passo successivo del tentativo. */
enum class AfterBrowser { VERIFY, NEXT }

/** Scelta del servizio dell'app a cui collegarsi (Piano N° 8 e 50, logica pura). */
object BrowserPicker {
    const val ACTION_CLASSIC = "android.media.browse.MediaBrowserService"
    const val ACTION_MEDIA3_LIBRARY = "androidx.media3.session.MediaLibraryService"
    const val ACTION_MEDIA3_SESSION = "androidx.media3.session.MediaSessionService"
    val ACTIONS = listOf(ACTION_CLASSIC, ACTION_MEDIA3_LIBRARY, ACTION_MEDIA3_SESSION)
    const val MAX_TARGETS = 2

    /**
     * Servizi del pacchetto [pkg] esportati e senza permesso, una volta per classe (classica + Media3
     * → CM; Media3 library + session → ML). Ordine: chi dichiara la classica (C/CM), poi ML, poi MS;
     * a parità l'ordine di Android (prima comparsa in [candidates]). Al massimo [MAX_TARGETS].
     */
    fun pick(candidates: List<BrowserCandidate>, pkg: String): List<BrowserTarget> {
        val actionsByClass = LinkedHashMap<String, MutableSet<String>>()
        for (c in candidates) {
            if (c.pkg != pkg || !c.exported || !c.permission.isNullOrEmpty() || c.action !in ACTIONS) continue
            actionsByClass.getOrPut(c.className) { mutableSetOf() } += c.action
        }
        val targets = actionsByClass.map { (className, actions) ->
            val media3 = ACTION_MEDIA3_LIBRARY in actions || ACTION_MEDIA3_SESSION in actions
            val kind = when {
                ACTION_CLASSIC in actions && media3 -> BrowserKind.CLASSIC_MEDIA3
                ACTION_CLASSIC in actions -> BrowserKind.CLASSIC
                ACTION_MEDIA3_LIBRARY in actions -> BrowserKind.MEDIA3_LIBRARY
                else -> BrowserKind.MEDIA3_SESSION
            }
            BrowserTarget(pkg, className, kind)
        }
        // sortedBy è stabile: a parità resta l'ordine di Android.
        return targets.sortedBy { rank(it.kind) }.take(MAX_TARGETS)
    }

    private fun rank(k: BrowserKind): Int = when (k) {
        BrowserKind.CLASSIC, BrowserKind.CLASSIC_MEDIA3 -> 0
        BrowserKind.MEDIA3_LIBRARY -> 1
        BrowserKind.MEDIA3_SESSION -> 2
    }
}

/**
 * Ripresa senza aprire l'app (Piano N° 8), logica pura: collegamento al servizio dell'app con
 * EXTRA_RECENT come System UI, poi `prepare()` + `play()` sul controller. Un solo tetto di
 * [CONNECT_TIMEOUT_MS] per tutta la ripresa (anche il secondo servizio); collegamento tenuto aperto
 * al massimo [HOLD_MAX_MS] (chiuso prima a fine verifica o a fine tentativo).
 */
object BrowserResume {
    const val CONNECT_TIMEOUT_MS = 4_000L
    const val MIN_LEFT_FOR_NEXT_MS = 1_500L
    /**
     * Tetto del collegamento tenuto aperto, dall'inizio del collegamento: copre la verifica più lunga
     * ([StartupVerify.MAX_MS]) e, dopo «ancora in caricamento», il controllo successivo
     * ([StartupVerify.RECHECK_AFTER_STARTING_MS]).
     */
    const val HOLD_MAX_MS = 35_000L
    /** Dopo la chiusura di un collegamento tenuto con la musica partita: un solo controllo. */
    const val DROP_CHECK_MS = 3_000L
    /** Una fermata entro 10 s dalla chiusura di un collegamento tenuto non è una pausa dell'utente. */
    const val CLOSE_QUIET_MS = 10_000L

    /**
     * Al collegamento: chiamata, tentativo finito o sostituito, uscita non più ammessa → chiudi;
     * musica che sta partendo o suona → nessun comando (merito alla ripresa); altrimenti PLAY.
     */
    fun onConnected(
        inCall: Boolean,
        attemptActive: Boolean,
        sameAttempt: Boolean,
        outputAllowed: Boolean,
        phase: PlaybackPhase,
    ): ConnectDecision = when {
        inCall || !attemptActive || !sameAttempt || !outputAllowed -> ConnectDecision.CLOSE
        phase != PlaybackPhase.STOPPED -> ConnectDecision.SKIP_PLAY
        else -> ConnectDecision.PLAY
    }

    fun after(o: BrowserOutcome): AfterBrowser =
        if (keepsConnection(o)) AfterBrowser.VERIFY else AfterBrowser.NEXT

    /** Il collegamento resta aperto (fino a fine verifica) solo dopo il comando o con la musica in partenza. */
    fun keepsConnection(o: BrowserOutcome): Boolean =
        o == BrowserOutcome.PLAY_SENT || o == BrowserOutcome.NO_PLAY_NEEDED

    /**
     * Indice del prossimo servizio nella stessa ripresa: solo dopo un rifiuto, un errore o un
     * collegamento perso, se ce n'è un altro e restano almeno [MIN_LEFT_FOR_NEXT_MS]; null altrimenti.
     */
    fun nextTarget(count: Int, index: Int, o: BrowserOutcome, elapsedMs: Long): Int? {
        val retryable = o == BrowserOutcome.REFUSED || o == BrowserOutcome.ERROR || o == BrowserOutcome.LOST
        if (!retryable || index + 1 >= count) return null
        return if (remainingMs(elapsedMs) >= MIN_LEFT_FOR_NEXT_MS) index + 1 else null
    }

    /** Tempo rimasto del tetto unico, sempre tra 0 e [CONNECT_TIMEOUT_MS] (anche con tempi negativi, senza overflow). */
    fun remainingMs(elapsedMs: Long): Long =
        (CONNECT_TIMEOUT_MS - elapsedMs.coerceAtLeast(0L)).coerceIn(0L, CONNECT_TIMEOUT_MS)

    /**
     * Fermata alla chiusura confermata ([DROP_CHECK_MS] dopo): musica ferma e nel frattempo nessun
     * tentativo nuovo o in corso, nessuna chiamata, uscita ancora ammessa, nessuna pausa temporanea, servizio attivo.
     */
    fun dropConfirmed(
        phase: PlaybackPhase,
        sameAttempt: Boolean,
        attemptActive: Boolean,
        inCall: Boolean,
        outputAllowed: Boolean,
        snoozed: Boolean,
        enabled: Boolean,
    ): Boolean = phase == PlaybackPhase.STOPPED && sameAttempt && !attemptActive && !inCall &&
        outputAllowed && !snoozed && enabled

    /**
     * A fine tentativo il collegamento resta aperto solo se la musica sta ancora caricando e l'ultimo
     * comando è stato la ripresa (chiuderlo potrebbe interrompere la partenza); si chiude al tetto.
     */
    fun keepsOpenAtEnd(result: AttemptResult, lastCmd: StartCommand?): Boolean =
        result == AttemptResult.STILL_STARTING && lastCmd == StartCommand.RESUME

    /**
     * La fermata vista a [stopSeenAt] è silenziosa (non una pausa dell'utente) solo se è vicina alla
     * chiusura di un collegamento tenuto ([closedAt], 0 = mai): entro [CLOSE_QUIET_MS] dopo. Una pausa
     * vera più tardi conta; una fermata alla chiusura vista tardi la copre il controllo DROP a
     * [DROP_CHECK_MS], che azzera il rilevatore.
     */
    fun quietAfterClose(closedAt: Long, stopSeenAt: Long): Boolean =
        closedAt > 0L && stopSeenAt >= closedAt && stopSeenAt - closedAt <= CLOSE_QUIET_MS

    /**
     * Snapshot del controller della ripresa per la fase della riproduzione: in partenza o fermo vale
     * sempre; «suona» solo con il flusso locale attivo ([localActive]), perché la sessione può suonare
     * altrove (Spotify Connect, Cast) e darebbe un falso successo nella versione standard.
     */
    fun resumeSnapshot(s: SessionSnapshot, localActive: Boolean): SessionSnapshot? =
        if (PlaybackPhases.fromState(s.state) == PlaybackPhase.PLAYING && !localActive) null else s

    /** «PLAY_CM»: codice chiuso per il registro (≤ 16 caratteri, [A-Z0-9_]). */
    fun logDetail(o: BrowserOutcome, k: BrowserKind): String = "${o.code}_${k.code}"

    fun parseDetail(d: String): Pair<BrowserOutcome, BrowserKind>? {
        val parts = d.split('_')
        if (parts.size != 2) return null
        val o = BrowserOutcome.fromCode(parts[0]) ?: return null
        val k = BrowserKind.fromCode(parts[1]) ?: return null
        return o to k
    }
}

/**
 * Due tentativi di fila finiti «ancora in caricamento» con la ripresa come ultimo comando, per la
 * stessa app, valgono come un fallimento di R (correzione 2, logica pura): l'app resta a caricare.
 * Neutri i tentativi annullati o senza comandi; azzerata da un verdetto vero, da un altro comando,
 * da un'altra app o da una connessione ([reset]). Solo in memoria.
 */
class StillStartingStreak {
    private var pkg = ""
    var count = 0
        private set

    /** true se ora R va giudicata fallita (e la serie riparte da zero). */
    fun onAttemptFinished(o: AttemptOutcome): Boolean {
        if (o.result == AttemptResult.CANCELLED || o.steps.isEmpty()) return false
        if (!BrowserResume.keepsOpenAtEnd(o.result, o.steps.last().cmd)) {
            reset()
            return false
        }
        if (o.pkg != pkg) {
            pkg = o.pkg
            count = 0
        }
        count++
        if (count < 2) return false
        reset()
        return true
    }

    fun reset() {
        pkg = ""
        count = 0
    }
}

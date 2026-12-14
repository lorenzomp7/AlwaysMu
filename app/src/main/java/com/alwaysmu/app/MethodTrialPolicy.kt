package com.alwaysmu.app

/** Fase della prova reale (Piano N° 21): app chiusa, poi app in background. */
enum class TrialPhase(val code: Char) {
    CLOSED('C'), BACKGROUND('G');

    companion object {
        fun fromCode(c: Char): TrialPhase? = entries.firstOrNull { it.code == c }
    }
}

/** Esito di un passo della prova. */
enum class TrialOutcome(val code: Char) {
    /** Musica partita: [TrialResult.firstNoteMs] è il tempo dal comando alla prima nota. */
    PLAYING('P'),
    /** Nessuna musica entro [MethodTrialPolicy.MAX_WAIT_MS]. */
    NO_MUSIC('N'),
    /** Il metodo non c'è per questa app (nessuna sessione, nessun servizio, nessun ricevitore…). */
    UNAVAILABLE('U'),
    /** Prova annullata durante questo passo. */
    CANCELLED('X'),
    /**
     * Musica che non si può attribuire all'app provata: suonava ancora dopo la pausa o suona la
     * sessione di un'altra app. Mostrata, mai nelle statistiche.
     */
    NOT_ATTRIBUTABLE('A');

    companion object {
        fun fromCode(c: Char): TrialOutcome? = entries.firstOrNull { it.code == c }
    }
}

data class TrialStep(val phase: TrialPhase, val method: StartMethod)

/**
 * Come è stata chiusa l'app prima di un passo «app chiusa»: in automatico
 * (`killBackgroundProcesses`, fino ad Android 13), a mano dall'utente con «Forza interruzione»
 * (da Android 14), oppure non chiusa (passi in background, o passo fermato prima della chiusura).
 */
enum class TrialClose(val code: Char) {
    AUTO('K'), MANUAL('F'), NONE('-');

    companion object {
        fun fromCode(c: Char): TrialClose? = entries.firstOrNull { it.code == c }
    }
}

data class TrialResult(
    val step: TrialStep,
    val outcome: TrialOutcome,
    val firstNoteMs: Long? = null,
    val close: TrialClose = TrialClose.NONE,
)

/** Perché la prova si ferma prima della fine. */
enum class TrialCancel {
    CALL, OUTPUT_CHANGED, USER,
    /** Dopo l'apertura dell'app la schermata della prova non è tornata davanti entro 5 s. */
    NOT_RETURNED,
    /** Nessun «Fatto» per la chiusura a mano entro il tetto ([MethodTrialPolicy.closeWait]). */
    CLOSE_TIMEOUT,
}

/** Attesa di «Fatto» per la chiusura a mano: si continua ad aspettare o la prova si ferma. */
enum class CloseWait { WAIT, STOP }

/** Dopo l'apertura dell'app (L): cosa fa la prova mentre aspetta di tornare davanti. */
enum class AfterLaunch { CONTINUE, WAIT, STOP, FINISH }

/**
 * Prova reale dei metodi (Piano N° 21, fase B), logica pura: per l'app scelta esegue in sequenza
 * ogni metodo del punto 9 (S, N, R, B, K, L; N solo nella versione completa) prima
 * con l'app chiusa e poi con l'app in background, misura i ms dal comando alla prima nota con un
 * tetto per metodo e trasforma gli esiti nei verdetti delle statistiche del punto 9. Le chiamate
 * Android (comandi, chiusura dell'app, lettura della riproduzione) stanno in `MusicController`, la
 * regia nell'attività «Prova app».
 */
object MethodTrialPolicy {
    /** Tetto per metodo: senza musica entro questo tempo il metodo non ha funzionato. */
    const val MAX_WAIT_MS = 15_000L

    /** Lettura della riproduzione durante l'attesa. */
    const val POLL_MS = 250L

    /** Dopo la pausa: attesa massima che la musica si fermi. */
    const val STOP_WAIT_MS = 5_000L

    /** Dopo la chiusura dell'app o il ritorno in primo piano, prima del comando. */
    const val SETTLE_MS = 1_500L

    /**
     * Da Android 14 `killBackgroundProcesses` non chiude più le altre app: la prova chiede di
     * chiuderla a mano con «Forza interruzione».
     */
    const val MANUAL_CLOSE_FROM_SDK = 34

    /** Dopo L, attesa massima perché la schermata della prova torni davanti. */
    const val RETURN_WAIT_MS = 5_000L

    /**
     * Dopo l'apertura dell'app la sequenza aspetta che la schermata della prova torni davanti
     * ([resumed]): senza passi rimasti finisce subito; tornata, prosegue; oltre
     * [RETURN_WAIT_MS] si ferma (scelta più sicura: nessun comando con l'app provata davanti e
     * nessun passo «in background» che in realtà non lo è); altrimenti aspetta.
     */
    fun afterLaunch(resumed: Boolean, waitedMs: Long, stepsLeft: Int): AfterLaunch = when {
        stepsLeft <= 0 -> AfterLaunch.FINISH
        resumed -> AfterLaunch.CONTINUE
        waitedMs >= RETURN_WAIT_MS -> AfterLaunch.STOP
        else -> AfterLaunch.WAIT
    }

    /**
     * A fine prova un controllo subito (`ACTION_CHECK_NOW`) solo col servizio acceso e la
     * schermata visibile: un servizio in primo piano avviato da un'app in background può essere
     * rifiutato da Android. Altrimenti basta togliere la pausa ([TrialGate.stop]).
     */
    fun checkNowAtEnd(serviceEnabled: Boolean, visible: Boolean): Boolean = serviceEnabled && visible

    /** Attesa di «Fatto»: tetto in tutto. */
    const val CLOSE_WAIT_MAX_MS = 3 * 60_000L

    /** Attesa di «Fatto»: tetto dopo che la schermata è uscita da davanti senza tornare. */
    const val CLOSE_WAIT_AWAY_MS = 60_000L

    /** Durante l'attesa di «Fatto» annullamento e tetto si controllano ogni secondo. */
    const val CLOSE_WATCH_MS = 1_000L

    /**
     * Attesa di «Fatto» dopo la richiesta di chiudere l'app a mano: STOP oltre
     * [CLOSE_WAIT_MAX_MS] in tutto ([waitedMs]) oppure, con la schermata non davanti
     * ([resumed] false), oltre [CLOSE_WAIT_AWAY_MS] dall'ultimo onPause ([pausedForMs]);
     * altrimenti WAIT. Così il servizio non resta in pausa per ore se l'utente va altrove.
     */
    fun closeWait(waitedMs: Long, resumed: Boolean, pausedForMs: Long): CloseWait = when {
        waitedMs >= CLOSE_WAIT_MAX_MS -> CloseWait.STOP
        !resumed && pausedForMs >= CLOSE_WAIT_AWAY_MS -> CloseWait.STOP
        else -> CloseWait.WAIT
    }

    /**
     * «Fatto» vale solo se l'app non risulta ancora aperta: con le sessioni visibili (completa
     * con accesso alle notifiche) una sessione dell'app ancora presente ([sessionPresent]) vuol
     * dire che «Forza interruzione» non c'è stato, e la prova non prosegue. Senza sessioni
     * visibili AlwaysMu non può verificarlo: vale quello che dice l'utente.
     */
    fun doneAccepted(sessionsVisible: Boolean, sessionPresent: Boolean): Boolean =
        !(sessionsVisible && sessionPresent)

    /** Come chiudere l'app prima di un passo «app chiusa» su [sdkInt]. */
    fun closeMode(sdkInt: Int): TrialClose =
        if (sdkInt >= MANUAL_CLOSE_FROM_SDK) TrialClose.MANUAL else TrialClose.AUTO

    /** Metodi del punto 9 nell'ordine della prova. */
    val METHODS = listOf(
        StartMethod.SESSION, StartMethod.NOTIFICATION, StartMethod.BROWSER,
        StartMethod.APP_BUTTON, StartMethod.SYSTEM_KEY, StartMethod.LAUNCH,
    )

    /** Metodo di play che esegue [m] (S, N, B, K); R e L non sono PLAY: null. */
    fun playMethodFor(m: StartMethod): PlayMethod? = when (m) {
        StartMethod.SESSION -> PlayMethod.SESSION
        StartMethod.NOTIFICATION -> PlayMethod.NOTIFICATION
        StartMethod.APP_BUTTON -> PlayMethod.APP_BUTTON
        StartMethod.SYSTEM_KEY -> PlayMethod.SYSTEM_KEY
        StartMethod.BROWSER, StartMethod.LAUNCH -> null
    }

    /**
     * Il metodo [m] c'è ora per l'app provata: sessione ([sessionPresent]), ripresa
     * ([browserTargetPresent]) e apertura ([launchIntentPresent]) dai loro dati; N e B dai metodi
     * di play disponibili ora ([playMethods], per N serve accesso alle notifiche e candidato); K sempre.
     */
    fun available(
        m: StartMethod, sessionPresent: Boolean, playMethods: Set<PlayMethod>,
        browserTargetPresent: Boolean, launchIntentPresent: Boolean,
    ): Boolean = when (m) {
        StartMethod.SESSION -> sessionPresent
        StartMethod.BROWSER -> browserTargetPresent
        StartMethod.LAUNCH -> launchIntentPresent
        StartMethod.SYSTEM_KEY -> true
        StartMethod.NOTIFICATION, StartMethod.APP_BUTTON -> playMethodFor(m) in playMethods
    }

    /**
     * Passi della prova: tutti i metodi con l'app chiusa, poi tutti con l'app in background.
     * Nella standard ([hasMediaListener] false) S c'è solo se una sessione dell'app è
     * disponibile ora ([sessionAvailable]) e N non c'è mai; nella completa sempre (la sessione
     * può comparire quando l'app si avvia; N con l'app chiusa è di norma non disponibile).
     */
    fun steps(hasMediaListener: Boolean, sessionAvailable: Boolean): List<TrialStep> {
        val methods = METHODS.filter {
            when (it) {
                StartMethod.SESSION -> hasMediaListener || sessionAvailable
                StartMethod.NOTIFICATION -> hasMediaListener
                else -> true
            }
        }
        return TrialPhase.entries.flatMap { phase -> methods.map { TrialStep(phase, it) } }
    }

    /**
     * Esito dell'attesa dopo il comando: [TrialOutcome.PLAYING] alla prima nota,
     * [TrialOutcome.NO_MUSIC] al tetto o subito se il comando è già fallito ([failed]: ripresa
     * rifiutata o scaduta, apertura respinta da Android), null se si continua ad aspettare.
     */
    fun outcomeAt(elapsedMs: Long, playing: Boolean, failed: Boolean = false): TrialOutcome? = when {
        playing -> TrialOutcome.PLAYING
        failed || elapsedMs >= MAX_WAIT_MS -> TrialOutcome.NO_MUSIC
        else -> null
    }

    /**
     * Dopo la pausa e l'attesa di [STOP_WAIT_MS]: se la musica suona ancora il passo non è
     * attribuibile ([TrialOutcome.NOT_ATTRIBUTABLE], nessun comando); null = si prosegue.
     */
    fun afterStopWait(musicActive: Boolean): TrialOutcome? =
        if (musicActive) TrialOutcome.NOT_ATTRIBUTABLE else null

    /**
     * Subito prima del comando, dopo la chiusura (a mano con «Fatto» o in automatico) e l'attesa:
     * se nel frattempo è partita della musica il passo non è attribuibile e il comando non parte,
     * come dopo la pausa ([afterStopWait]).
     */
    fun beforeCommand(musicActive: Boolean): TrialOutcome? = afterStopWait(musicActive)

    /**
     * Esito dell'attesa dopo il comando con l'attribuzione: se le sessioni si vedono
     * ([sessionsVisible], completa con accesso alle notifiche) la musica conta solo se tra le
     * sessioni in riproduzione ([playingPkgs], anche più di una) c'è quella dell'app provata;
     * solo altre app che suonano rendono il passo non attribuibile, nessuna sessione in
     * riproduzione si aspetta fino al tetto (poi non attribuibile: un'app con sessione
     * invisibile risulta sempre così). Senza sessioni visibili decide il flusso audio, come
     * [outcomeAt].
     */
    fun observe(
        elapsedMs: Long,
        musicActive: Boolean,
        sessionsVisible: Boolean,
        playingPkgs: Set<String>,
        target: String,
        failed: Boolean = false,
    ): TrialOutcome? {
        if (!musicActive || !sessionsVisible) return outcomeAt(elapsedMs, musicActive, failed)
        return when {
            target in playingPkgs -> TrialOutcome.PLAYING
            playingPkgs.isNotEmpty() -> TrialOutcome.NOT_ATTRIBUTABLE
            elapsedMs >= MAX_WAIT_MS -> TrialOutcome.NOT_ATTRIBUTABLE
            else -> null
        }
    }

    /**
     * true se l'esito entra nelle statistiche del punto 9: solo musica partita o nessuna musica,
     * e nella standard ([sessionsVisible] false) mai il tasto di sistema, che va all'ultima
     * sessione di qualunque app: lì l'esito si mostra soltanto.
     */
    fun countsInStats(r: TrialResult, sessionsVisible: Boolean): Boolean =
        (r.outcome == TrialOutcome.PLAYING || r.outcome == TrialOutcome.NO_MUSIC) &&
            (sessionsVisible || r.step.method != StartMethod.SYSTEM_KEY)

    /**
     * Annullamento, con priorità: chiamata o suoneria (si ferma subito, mai musica in chiamata),
     * uscita cambiata, poi «Annulla» dell'utente. null = si continua.
     */
    fun cancelReason(inCall: Boolean, outputChanged: Boolean, userCancelled: Boolean): TrialCancel? = when {
        inCall -> TrialCancel.CALL
        outputChanged -> TrialCancel.OUTPUT_CHANGED
        userCancelled -> TrialCancel.USER
        else -> null
    }

    /**
     * Decisione al collegamento della ripresa senza aprire l'app (R) durante la prova: arriva
     * dopo il comando, quindi chiamata e uscita si ricontrollano qui. Prova finita, chiamata o
     * suoneria, uscita cambiata → [ConnectDecision.CLOSE], mai un play; altrimenti PLAY.
     */
    fun connectDecision(running: Boolean, inCall: Boolean, outputChanged: Boolean): ConnectDecision =
        if (!running || inCall || outputChanged) ConnectDecision.CLOSE else ConnectDecision.PLAY

    /**
     * Verdetti per le statistiche del punto 9 ([MethodRanker.update]): solo i passi con esito
     * chiaro (musica partita o no, [countsInStats]); metodi non disponibili, passi annullati o
     * non attribuibili e, nella standard, il tasto di sistema non contano.
     */
    fun verdicts(results: List<TrialResult>, sessionsVisible: Boolean = true): List<Pair<StartMethod, Boolean>> =
        results.filter { countsInStats(it, sessionsVisible) }
            .map { it.step.method to (it.outcome == TrialOutcome.PLAYING) }

    /** I passi rimasti dopo un annullamento valgono [TrialOutcome.CANCELLED], senza verdetto. */
    fun cancelledRest(steps: List<TrialStep>, done: Int): List<TrialResult> =
        steps.drop(done).map { TrialResult(it, TrialOutcome.CANCELLED) }

    /**
     * Preferito dopo la prova: il metodo riuscito più rapido, con l'apertura dell'app per ultima
     * (portare l'app davanti è invadente: vale solo se nient'altro ha funzionato); a parità di
     * tipo prima l'app chiusa, poi meno ms. null se nessun metodo ha fatto partire la musica.
     */
    fun bestMethod(results: List<TrialResult>, sessionsVisible: Boolean = true): StartMethod? =
        results.filter { it.outcome == TrialOutcome.PLAYING && countsInStats(it, sessionsVisible) }
            .minWithOrNull(
                compareBy<TrialResult>(
                    { it.step.method == StartMethod.LAUNCH },
                    { it.step.phase.ordinal },
                    { it.firstNoteMs ?: Long.MAX_VALUE },
                ),
            )
            ?.step?.method

    /**
     * Statistiche del punto 9 dopo la prova: contatori con [MethodRanker.update], ma il preferito
     * è [bestMethod] (non l'ultimo riuscito dell'elenco, che sarebbe quasi sempre L) se non è da
     * dimenticare, altrimenti quello di prima. La serie di successi di L non cresce con la prova
     * (resta quella di prima, o 0 se L è fallito): [MethodRanker.launchFirst] la usa per aprire
     * l'app subito, e una prova con l'app chiusa a mano non dice che l'apertura serva davvero.
     */
    fun applyToStats(before: AppMethodStats?, results: List<TrialResult>, sessionsVisible: Boolean = true): AppMethodStats {
        val verdicts = verdicts(results, sessionsVisible)
        val updated = MethodRanker.update(before, verdicts)
        if (verdicts.isEmpty()) return updated
        val counts = updated.counts.toMutableMap()
        if (verdicts.any { it.first == StartMethod.LAUNCH }) {
            val launchFailed = verdicts.any { it.first == StartMethod.LAUNCH && !it.second }
            val streakBefore = before?.counts?.get(StartMethod.LAUNCH)?.streakOk ?: 0
            counts[StartMethod.LAUNCH]?.let {
                counts[StartMethod.LAUNCH] = it.copy(streakOk = if (launchFailed) 0 else streakBefore)
            }
        }
        val keep = { m: StartMethod -> (counts[m]?.streakKo ?: 0) < MethodRanker.FORGET_AFTER_FAILS }
        val preferred = bestMethod(results, sessionsVisible)?.takeIf(keep)
            ?: before?.preferred?.takeIf(keep)
        return updated.copy(preferred = preferred, counts = counts)
    }
}

/**
 * Ultimi risultati della prova reale per app (Piano N° 21), a righe nel file diag:
 * `AMTRY2`, poi `pacchetto|oraReale|fase|metodo|esito|ms|chiusura` (ms `-` senza musica, chiusura
 * [TrialClose], sempre `-` in background); `AMTRY1` senza chiusura si legge ancora. Una prova
 * nuova sostituisce le righe della stessa app; al massimo [MAX_APPS] app (le ultime provate).
 * Righe non valide si scartano. Mai titoli, nomi di dispositivi o altro testo libero.
 */
object TrialResultCodec {
    const val HEADER = "AMTRY2"
    /** Formato della prima versione, senza chiusura: si legge ancora (chiusura automatica). */
    const val HEADER_V1 = "AMTRY1"
    const val MAX_APPS = 30
    const val MAX_RAW_CHARS = 16_000

    data class Entry(val pkg: String, val atMs: Long, val result: TrialResult)

    fun parse(raw: String?): List<Entry> {
        if (raw.isNullOrEmpty() || raw.length > MAX_RAW_CHARS) return emptyList()
        val lines = raw.split('\n')
        val v1 = when (lines.first()) {
            HEADER -> false
            HEADER_V1 -> true
            else -> return emptyList()
        }
        return lines.drop(1).mapNotNull { parseLine(it, v1) }
    }

    private fun parseLine(line: String, v1: Boolean): Entry? {
        val f = line.split('|')
        if (f.size != if (v1) 6 else 7) return null
        val pkg = f[0].takeIf(MethodStatsCodec::isValidPackage) ?: return null
        val at = f[1].toLongOrNull()?.takeIf { it >= 0L } ?: return null
        val phase = f[2].singleOrNull()?.let(TrialPhase::fromCode) ?: return null
        val method = f[3].singleOrNull()?.let(StartMethod::fromCode)?.takeIf { it in MethodTrialPolicy.METHODS }
            ?: return null
        val outcome = f[4].singleOrNull()?.let(TrialOutcome::fromCode) ?: return null
        val ms = if (f[5] == "-") null else f[5].toLongOrNull()?.takeIf { it in 0L..MethodTrialPolicy.MAX_WAIT_MS }
            ?: return null
        if ((outcome == TrialOutcome.PLAYING) != (ms != null)) return null
        val close = if (v1) {
            if (phase == TrialPhase.CLOSED && outcome != TrialOutcome.CANCELLED) TrialClose.AUTO else TrialClose.NONE
        } else {
            f[6].singleOrNull()?.let(TrialClose::fromCode) ?: return null
        }
        // In background l'app non si chiude.
        if (phase == TrialPhase.BACKGROUND && close != TrialClose.NONE) return null
        return Entry(pkg, at, TrialResult(TrialStep(phase, method), outcome, ms, close))
    }

    /**
     * Testo da salvare, sempre entro [MAX_RAW_CHARS] (altrimenti [parse] lo scarterebbe tutto):
     * se serve si tolgono le app più vecchie, cioè le prime nell'elenco ([put] mette in coda
     * l'ultima provata).
     */
    fun write(entries: List<Entry>): String {
        var kept = entries
        var text = writeAll(kept)
        while (text.length > MAX_RAW_CHARS && kept.isNotEmpty()) {
            val oldest = kept.first().pkg
            kept = kept.filter { it.pkg != oldest }
            text = writeAll(kept)
        }
        return text
    }

    private fun writeAll(entries: List<Entry>): String {
        val sb = StringBuilder(HEADER)
        for (e in entries) {
            if (!MethodStatsCodec.isValidPackage(e.pkg)) continue
            val ms = e.result.firstNoteMs?.takeIf { e.result.outcome == TrialOutcome.PLAYING }
            if ((e.result.outcome == TrialOutcome.PLAYING) != (ms != null)) continue
            if (e.result.step.phase == TrialPhase.BACKGROUND && e.result.close != TrialClose.NONE) continue
            sb.append('\n').append(e.pkg)
                .append('|').append(e.atMs.coerceAtLeast(0L))
                .append('|').append(e.result.step.phase.code)
                .append('|').append(e.result.step.method.code)
                .append('|').append(e.result.outcome.code)
                .append('|').append(ms?.coerceIn(0L, MethodTrialPolicy.MAX_WAIT_MS)?.toString() ?: "-")
                .append('|').append(e.result.close.code)
        }
        return sb.toString()
    }

    /** Sostituisce i risultati di [pkg] con [results] (in coda), tenendo al massimo [MAX_APPS] app. */
    fun put(entries: List<Entry>, pkg: String, atMs: Long, results: List<TrialResult>): List<Entry> {
        val others = entries.filter { it.pkg != pkg }
        val merged = others + results.map { Entry(pkg, atMs, it) }
        val apps = merged.map { it.pkg }.distinct()
        val keep = apps.takeLast(MAX_APPS).toSet()
        return merged.filter { it.pkg in keep }
    }
}

/**
 * Tabella da esportare per docs/compatibilita.md (Piano N° 21): una riga per app e metodo, con
 * l'esito con l'app chiusa e con l'app in background. Testi senza parentesi né simboli.
 */
object TrialTable {
    fun outcomeText(r: TrialResult?): String = when (r?.outcome) {
        null -> "non provato"
        TrialOutcome.PLAYING -> "partita in ${r.firstNoteMs} ms"
        TrialOutcome.NO_MUSIC -> "nessuna musica in 15 s"
        TrialOutcome.UNAVAILABLE -> "non disponibile"
        TrialOutcome.CANCELLED -> "annullata"
        TrialOutcome.NOT_ATTRIBUTABLE -> "non attribuibile"
    }

    /** Come è stata chiusa l'app per il passo «app chiusa». */
    fun closeText(r: TrialResult?): String = when (r?.close) {
        TrialClose.AUTO -> "in automatico"
        TrialClose.MANUAL -> "a mano con Forza interruzione"
        TrialClose.NONE, null -> "non chiusa"
    }

    const val YOUTUBE_MUSIC_PACKAGE = "com.google.android.apps.youtube.music"

    /**
     * Nota della riga (testi senza parentesi, più note separate da «; »): «Solo versione
     * completa» per il Play dalla notifica, note fisse per app
     * (YouTube Music: Premium; Brave: la scheda aperta, punto 33) e, nella standard, quella del
     * tasto di sistema, che si mostra ma non conta.
     */
    fun note(pkg: String, m: StartMethod, sessionsVisible: Boolean): String = listOfNotNull(
        "Solo versione completa".takeIf { m == StartMethod.NOTIFICATION },
        when (pkg) {
            YOUTUBE_MUSIC_PACKAGE -> "Senza Premium di norma non suona in background"
            CompatibilityPolicy.BRAVE_PACKAGE -> "Senza la scheda con l'audio non riparte; con una pagina da aprire AlwaysMu la riapre e poi preme Play, punto 33"
            else -> null
        },
        "va all'ultima app che ha suonato: non entra nei metodi ricordati"
            .takeIf { m == StartMethod.SYSTEM_KEY && !sessionsVisible },
    ).joinToString("; ")

    fun methodName(m: StartMethod): String = when (m) {
        StartMethod.SESSION -> "sessione"
        StartMethod.NOTIFICATION -> "Play dalla notifica"
        StartMethod.BROWSER -> "ripresa senza aprire l'app"
        StartMethod.APP_BUTTON -> "tasto all'app"
        StartMethod.SYSTEM_KEY -> "tasto di sistema"
        StartMethod.LAUNCH -> "apertura dell'app"
    }

    /**
     * Righe Markdown `| app | metodo | app chiusa | chiusura | app in background | note |`, app nell'ordine
     * dato; [sessionsVisible] = attribuzione per sessione sul telefono che esporta.
     */
    fun markdown(
        entries: List<TrialResultCodec.Entry>,
        sessionsVisible: Boolean = true,
        labelFor: (String) -> String,
    ): String {
        val sb = StringBuilder(
            "| App | Metodo | App chiusa | Chiusura | App in background | Note |\n|---|---|---|---|---|---|",
        )
        for (pkg in entries.map { it.pkg }.distinct()) {
            val mine = entries.filter { it.pkg == pkg }.map { it.result }
            for (m in MethodTrialPolicy.METHODS) {
                val closed = mine.lastOrNull { it.step.method == m && it.step.phase == TrialPhase.CLOSED }
                val bg = mine.lastOrNull { it.step.method == m && it.step.phase == TrialPhase.BACKGROUND }
                if (closed == null && bg == null) continue
                sb.append("\n| ").append(labelFor(pkg)).append(" | ").append(methodName(m))
                    .append(" | ").append(outcomeText(closed)).append(" | ").append(closeText(closed))
                    .append(" | ").append(outcomeText(bg))
                    .append(" | ").append(note(pkg, m, sessionsVisible)).append(" |")
            }
        }
        return sb.toString()
    }
}

/**
 * Pausa del servizio di controllo durante la prova (Piano N° 21): la prova la apre e la chiude;
 * se l'attività muore senza chiuderla, scade da sola dopo [MAX_HOLD_MS]. Solo in memoria (stesso
 * processo del servizio), tempi in `SystemClock.elapsedRealtime()`.
 */
object TrialGate {
    const val MAX_HOLD_MS = 10 * 60_000L

    @Volatile
    private var untilMs = 0L

    fun start(nowMs: Long) {
        untilMs = nowMs + MAX_HOLD_MS
    }

    fun stop() {
        untilMs = 0L
    }

    fun holds(nowMs: Long): Boolean = holds(untilMs, nowMs)

    /** Regola pura: la pausa vale finché non scade. */
    fun holds(untilMs: Long, nowMs: Long): Boolean = untilMs > 0L && nowMs < untilMs
}

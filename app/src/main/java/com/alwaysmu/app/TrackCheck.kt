package com.alwaysmu.app

/**
 * Brano visto in una sessione (Piano N° 22): solo in memoria, mai su disco, nel registro, nello
 * stato o in una notifica. Posizioni e durata in ms; null = sconosciute.
 */
data class TrackInfo(val title: String?, val artist: String?, val positionMs: Long?, val durationMs: Long?)

/** Ultimo brano visto dalla sessione seguita: istante (elapsedRealtime), generazione, se in pausa. */
data class SavedTrack(val info: TrackInfo, val pkg: String, val atMs: Long, val generation: Int, val paused: Boolean)

/** Brano di confronto del tentativo: [source] 'P' = prima del tentativo, 'L' = ultimo visto. */
data class TrackBaseline(val source: Char, val info: TrackInfo)

/**
 * Esito per la riga TRK: codice chiuso, posizione di ripresa in ms (0 = ignota), se basta allo
 * stadio 1, se è una ripresa diversa (altro brano o ripartito da zero).
 */
data class TrackVerdict(val detail: String, val resumeAtMs: Long, val conclusive: Boolean, val warning: Boolean)

/** Confronto semplice prima/dopo la ripresa (Piano N° 22), senza hash. Pura e testata. */
object TrackCheck {
    enum class Result { SAME, DIFFERENT_TRACK, RESTARTED, BACK, FORWARD, UNKNOWN }

    const val STAGE1_MS = 5_000L
    const val STAGE2_MS = 15_000L
    const val LONG_CONTENT_MS = 10 * 60_000L
    /** Valore minimo della posizione di ripresa nota (sotto, le righe vecchie con fascia 0-6). */
    const val MIN_RESUME_MS = 7L
    const val LAST_MAX_AGE_MS = 24L * 60 * 60 * 1_000

    /** Codici del registro (stessi testi di EventLogFormat di prima). */
    private val CODES = mapOf(
        Result.SAME to "SAME_TX_POS", Result.RESTARTED to "SAME_TX_RST",
        Result.DIFFERENT_TRACK to "DIFF_TX", Result.UNKNOWN to "UNK_NOIDENT",
        Result.BACK to "SAME_TX_BACK", Result.FORWARD to "SAME_TX_FWD",
    )

    /** Esiti che contano come «Ripresa diversa» nel registro e nel contatore dell'app. */
    val WARNING_OUTCOMES: Set<String> =
        setOf(CODES.getValue(Result.DIFFERENT_TRACK), CODES.getValue(Result.RESTARTED))
    val DETAILS: List<String> = listOf("P", "L").flatMap { p ->
        (CODES.values + listOf("OTHER_APP", "UNK_NOAFTER")).map { p + it }
    } + "NUNK_NOBASE"

    /** Trim, minuscolo, spazi compattati; vuoto = null. */
    fun normalize(text: String?): String? =
        text?.trim()?.lowercase()?.replace(Regex("\\s+"), " ")?.takeIf { it.isNotEmpty() }

    /**
     * Si osserva un tentativo riuscito ([fromAttempt]; se partito da solo, senza comandi, solo se
     * suona l'app scelta, [selectedMatches]) e la prima ripresa da sola dopo la connessione solo se:
     * nessuna osservazione già armata ([alreadyObserved]), l'app scelta era ferma alla connessione
     * ([pausedAtConnect]), suona l'app scelta ([selectedMatches]), la ripresa è tempestiva
     * ([timely]) e il riferimento è stato letto per lo stesso pacchetto ([samePackage]).
     */
    fun observes(
        eligible: Boolean,
        pkg: String,
        fromAttempt: Boolean,
        commanded: Boolean = true,
        selfAfterConnect: Boolean = false,
        alreadyObserved: Boolean = false,
        pausedAtConnect: Boolean = false,
        selectedMatches: Boolean = false,
        timely: Boolean = false,
        samePackage: Boolean = false,
    ): Boolean = eligible && pkg.isNotEmpty() && (
        (fromAttempt && (commanded || selectedMatches)) ||
            (
                selfAfterConnect && !alreadyObserved && pausedAtConnect && selectedMatches && timely &&
                    samePackage
                )
        )

    /**
     * Brano di confronto. Riferimento salvato valido (titolo, stesso pacchetto, età ≤ 24 h, stessa
     * generazione): quello in pausa [paused], che una ripresa non sovrascrive; se però l'ultimo visto
     * [last] è più recente e di un altro brano vale [last]. Altrimenti la lettura [pre] a inizio
     * tentativo. Il riferimento cede a [pre] se è lo stesso brano più avanti. Se non era più seguito
     * ([followed] falso) vale solo con [pre] assente o lo stesso brano fermo a 0 (sessione ferma).
     */
    fun chooseBaseline(
        pre: TrackInfo?,
        paused: SavedTrack?,
        last: SavedTrack?,
        followed: Boolean,
        pkg: String,
        nowMs: Long,
        generation: Int,
    ): TrackBaseline? {
        fun ok(t: SavedTrack?) = t != null && normalize(t.info.title) != null && t.pkg == pkg &&
            nowMs - t.atMs in 0..LAST_MAX_AGE_MS && t.generation == generation
        val p = paused?.takeIf { ok(it) }
        val l = last?.takeIf { ok(it) }
        val ref = if (p != null && l != null && l.atMs > p.atMs &&
            normalize(l.info.title) != normalize(p.info.title)
        ) {
            l
        } else {
            p ?: l
        }
        var valid = ref != null
        if (ref != null && normalize(pre?.title) != null) {
            val same = normalize(pre!!.title) == normalize(ref.info.title)
            val preAt = pre.positionMs
            val refAt = ref.info.positionMs
            valid = if (!followed) {
                same && preAt == 0L
            } else {
                !(same && preAt != null && refAt != null && preAt > refAt)
            }
        }
        return when {
            valid -> TrackBaseline('L', ref!!.info)
            normalize(pre?.title) != null -> TrackBaseline('P', pre!!)
            else -> null
        }
    }

    /**
     * Confronto con la posizione attesa. [playedMinMs] = riproduzione dall'aggancio della musica,
     * [playedMaxMs] = dall'inizio del tentativo: la posizione di ripresa sta tra
     * `after - playedMaxMs` e `after - playedMinMs`. Titolo o artista diversi = altro brano;
     * ripresa entro [toleranceMs] dal punto di pausa = SAME; contenuto lungo (durata ≥ 10 min,
     * o ignota con pausa ≥ 10 min) pausato oltre [toleranceMs] e ripreso entro [toleranceMs]
     * dall'inizio = RESTARTED; altrimenti BACK o FORWARD.
     */
    fun compare(
        before: TrackInfo,
        after: TrackInfo,
        playedMinMs: Long,
        playedMaxMs: Long,
        toleranceMs: Long = 10_000L,
    ): Result {
        val t1 = normalize(before.title) ?: return Result.UNKNOWN
        val t2 = normalize(after.title) ?: return Result.UNKNOWN
        val a1 = normalize(before.artist)
        val a2 = normalize(after.artist)
        if (t1 != t2 || (a1 != null && a2 != null && a1 != a2)) return Result.DIFFERENT_TRACK
        val base = before.positionMs ?: return Result.SAME
        val observed = after.positionMs ?: return Result.SAME
        val pMin = maxOf(0L, playedMinMs)
        val pMax = maxOf(pMin, playedMaxMs)
        val lo = observed - pMax
        val hi = observed - pMin
        if (hi >= base - toleranceMs && lo <= base + toleranceMs) return Result.SAME
        val duration = before.durationMs ?: after.durationMs
        val long = if (duration != null) duration >= LONG_CONTENT_MS else base >= LONG_CONTENT_MS
        if (long && base > toleranceMs && lo <= toleranceMs) return Result.RESTARTED
        return if (hi < base - toleranceMs) Result.BACK else Result.FORWARD
    }

    /** Posizione all'istante [nowMs] da quella riportata all'istante [updatedAtMs] (elapsedRealtime). */
    fun positionAt(rawMs: Long?, updatedAtMs: Long, nowMs: Long, speed: Float, playing: Boolean): Long? {
        if (rawMs == null || rawMs < 0) return null
        if (!playing || updatedAtMs <= 0L || nowMs <= updatedAtMs) return rawMs
        return rawMs + ((nowMs - updatedAtMs) * speed.coerceIn(0f, 4f)).toLong()
    }

    /**
     * Esito della riga TRK: allo stadio 1 basta solo SAME (o nessun confronto); il resto aspetta lo
     * stadio finale. [TrackVerdict.warning] = ripresa diversa (altro brano o ripartito da zero);
     * indietro e avanti si registrano senza avviso. [TrackVerdict.resumeAtMs] = posizione di ripresa
     * (osservata meno la riproduzione dall'aggancio), solo per lo stesso brano; 0 = ignota.
     */
    fun evaluate(
        baseline: TrackBaseline?,
        after: TrackInfo?,
        otherAppPlaying: Boolean,
        finalStage: Boolean,
        playedMinMs: Long,
        playedMaxMs: Long,
    ): TrackVerdict {
        if (baseline == null) return TrackVerdict("NUNK_NOBASE", 0, conclusive = true, warning = false)
        val p = baseline.source
        if (otherAppPlaying) return TrackVerdict("${p}OTHER_APP", 0, finalStage, false)
        if (after == null) return TrackVerdict("${p}UNK_NOAFTER", 0, finalStage, false)
        val result = compare(baseline.info, after, playedMinMs, playedMaxMs)
        val sameTrack = result == Result.SAME || result == Result.RESTARTED ||
            result == Result.BACK || result == Result.FORWARD
        val resumeAt = if (sameTrack) after.positionMs?.let { maxOf(MIN_RESUME_MS, it - maxOf(0L, playedMinMs)) } ?: 0L else 0L
        val code = CODES.getValue(result)
        return TrackVerdict("$p$code", resumeAt, finalStage || result == Result.SAME, code in WARNING_OUTCOMES)
    }
}

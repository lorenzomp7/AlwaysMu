package com.alwaysmu.app

/**
 * Brano visto in una sessione (Piano N° 22): solo in memoria, mai su disco, nel registro, nello
 * stato o in una notifica. Posizioni e durata in ms; null = sconosciute.
 */
data class TrackInfo(val title: String?, val artist: String?, val positionMs: Long?, val durationMs: Long?)

/** Brano di confronto del tentativo: [source] 'P' = prima del tentativo, 'L' = ultimo visto. */
data class TrackBaseline(val source: Char, val info: TrackInfo)

/** Esito per la riga TRK: codice chiuso, fascia dello scarto, se basta allo stadio 1. */
data class TrackVerdict(val detail: String, val bucket: Long, val conclusive: Boolean, val warning: Boolean)

/** Confronto semplice prima/dopo la ripresa (Piano N° 22), senza hash. Pura e testata. */
object TrackCheck {
    enum class Result { SAME, DIFFERENT_TRACK, RESTARTED, UNKNOWN }

    const val STAGE1_MS = 5_000L
    const val STAGE2_MS = 15_000L
    const val LONG_CONTENT_MS = 10 * 60_000L
    const val LAST_MAX_AGE_MS = 24L * 60 * 60 * 1_000

    /** Codici del registro (stessi testi di EventLogFormat di prima). */
    private val CODES = mapOf(
        Result.SAME to "SAME_TX_POS", Result.RESTARTED to "SAME_TX_RST",
        Result.DIFFERENT_TRACK to "DIFF_TX", Result.UNKNOWN to "UNK_NOIDENT",
    )
    val DETAILS: List<String> = listOf("P", "L").flatMap { p ->
        (CODES.values + listOf("OTHER_APP", "UNK_NOAFTER")).map { p + it }
    } + "NUNK_NOBASE"

    /** Trim, minuscolo, spazi compattati; vuoto = null. */
    fun normalize(text: String?): String? =
        text?.trim()?.lowercase()?.replace(Regex("\\s+"), " ")?.takeIf { it.isNotEmpty() }

    /**
     * Stesso brano se il titolo normalizzato coincide (e l'artista, se noto da entrambe le parti).
     * RESTARTED solo per contenuti lunghi (durata ≥ 10 min, o ignota con partenza ≥ 10 min) che
     * erano oltre [toleranceMs] e dopo la ripresa sono entro [toleranceMs] dall'inizio.
     */
    fun compare(before: TrackInfo, after: TrackInfo, toleranceMs: Long = 10_000L): Result {
        val t1 = normalize(before.title) ?: return Result.UNKNOWN
        val t2 = normalize(after.title) ?: return Result.UNKNOWN
        val a1 = normalize(before.artist)
        val a2 = normalize(after.artist)
        if (t1 != t2 || (a1 != null && a2 != null && a1 != a2)) return Result.DIFFERENT_TRACK
        val start = before.positionMs ?: return Result.SAME
        val now = after.positionMs ?: return Result.SAME
        val duration = before.durationMs ?: after.durationMs
        val long = if (duration != null) duration >= LONG_CONTENT_MS else start >= LONG_CONTENT_MS
        return if (long && start > toleranceMs && now <= toleranceMs) Result.RESTARTED else Result.SAME
    }

    /** Posizione all'istante [nowMs] da quella riportata all'istante [updatedAtMs] (elapsedRealtime). */
    fun positionAt(rawMs: Long?, updatedAtMs: Long, nowMs: Long, speed: Float, playing: Boolean): Long? {
        if (rawMs == null || rawMs < 0) return null
        if (!playing || updatedAtMs <= 0L || nowMs <= updatedAtMs) return rawMs
        return rawMs + ((nowMs - updatedAtMs) * speed.coerceIn(0f, 4f)).toLong()
    }

    /** Fascia dello scarto: 0 ignoto, 1 ≤ 10 s, 2 ≤ 30 s, 3 ≤ 2 min, 4 ≤ 10 min, 5 ≤ 60 min, 6 oltre. */
    fun bucket(deltaMs: Long?): Long = when {
        deltaMs == null -> 0
        deltaMs <= 10_000 -> 1
        deltaMs <= 30_000 -> 2
        deltaMs <= 120_000 -> 3
        deltaMs <= 600_000 -> 4
        deltaMs <= 3_600_000 -> 5
        else -> 6
    }

    /**
     * Esito della riga TRK: allo stadio 1 basta solo SAME (o nessun confronto); il resto aspetta lo
     * stadio finale. [TrackVerdict.warning] = ripresa diversa (altro brano o ripartito dall'inizio).
     */
    fun evaluate(baseline: TrackBaseline?, after: TrackInfo?, otherAppPlaying: Boolean, finalStage: Boolean): TrackVerdict {
        if (baseline == null) return TrackVerdict("NUNK_NOBASE", 0, conclusive = true, warning = false)
        val p = baseline.source
        if (otherAppPlaying) return TrackVerdict("${p}OTHER_APP", 0, finalStage, false)
        if (after == null) return TrackVerdict("${p}UNK_NOAFTER", 0, finalStage, false)
        val result = compare(baseline.info, after)
        val delta = if (result == Result.SAME || result == Result.RESTARTED) {
            baseline.info.positionMs?.let { b -> after.positionMs?.let { kotlin.math.abs(it - b) } }
        } else null
        val conclusive = finalStage || result == Result.SAME
        val warning = result == Result.DIFFERENT_TRACK || result == Result.RESTARTED
        return TrackVerdict("$p${CODES.getValue(result)}", bucket(delta), conclusive, warning)
    }
}

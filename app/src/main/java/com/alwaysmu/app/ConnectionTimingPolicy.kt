package com.alwaysmu.app

/** Adatta la finestra di connessione alle ripartenze autonome osservate per l'app selezionata. */
object ConnectionTimingPolicy {
    const val MIN_SAMPLES = 3
    const val MAX_SAMPLES = 5
    const val SAFETY_MARGIN_MS = 1_000L

    fun noteDetail(
        commanded: Boolean,
        timelySelfResume: Boolean,
        selectedPackageMatches: Boolean,
    ): String = when {
        commanded -> "CMD"
        timelySelfResume && selectedPackageMatches -> "SELF"
        timelySelfResume -> "OTHER"
        else -> "LATE"
    }

    fun effectiveGraceMs(
        userSeconds: Int,
        packages: Collection<String>,
        appKey: String,
        events: List<LogEvent>,
    ): Long {
        val baseline = ConnectGrace.effectiveGraceMs(userSeconds, packages)
        if (appKey.isEmpty() || !ConnectGrace.isSelfResuming(packages)) return baseline

        val samples = events.asSequence()
            .filter { it.type == LogType.FIRST_NOTE && it.pkg == appKey && it.detail == "SELF" }
            .map { it.value }
            .filter { it in 0..FirstNote.MAX_MS }
            .toList()
            .takeLast(MAX_SAMPLES)
        if (samples.size < MIN_SAMPLES) return baseline

        val percentileIndex = ((samples.size * 4 + 4) / 5 - 1).coerceAtLeast(0)
        val measuredDelay = samples.sorted()[percentileIndex] + SAFETY_MARGIN_MS
        val cappedDelay = measuredDelay.coerceAtMost(ConnectGrace.MAX_GRACE_S * 1_000L)
        return maxOf(baseline, cappedDelay)
    }
}

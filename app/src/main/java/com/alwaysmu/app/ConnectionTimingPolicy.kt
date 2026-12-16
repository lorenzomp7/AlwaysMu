package com.alwaysmu.app

/** Finestra di connessione per dispositivo: fissata a mano, imparata dalle partenze da sole (Piano N° 17) o generale. */
object ConnectionTimingPolicy {
    data class Timings(val connectionGraceMs: Long, val pauseArmingGraceMs: Long)

    const val MIN_SAMPLES = 3
    const val MAX_SAMPLES = 10
    const val MARGIN_MS = 2_000L
    const val MIN_WINDOW_MS = 3_000L
    const val MAX_WINDOW_MS = 20_000L

    fun noteDetail(
        commanded: Boolean,
        timelySelfResume: Boolean,
        selectedPackageMatches: Boolean?,
    ): String = when {
        commanded -> "CMD"
        timelySelfResume && selectedPackageMatches == true -> "SELF"
        timelySelfResume && selectedPackageMatches == false -> "OTHER"
        timelySelfResume -> "UNKNOWN"
        else -> "LATE"
    }

    /** Mediana; con un numero pari di misure, la media intera dei due valori centrali. [values] non vuoto. */
    fun median(values: List<Long>): Long {
        val sorted = values.sorted()
        val mid = sorted.size / 2
        return if (sorted.size % 2 == 1) sorted[mid] else (sorted[mid - 1] + sorted[mid]) / 2
    }

    /**
     * Attesa imparata (Piano N° 17): mediana delle ultime [MAX_SAMPLES] partenze da sole del
     * dispositivo + [MARGIN_MS], tra [MIN_WINDOW_MS] e [MAX_WINDOW_MS]; null sotto [MIN_SAMPLES] misure valide.
     */
    fun learnedWindowMs(selfSamples: List<Long>): Long? {
        val valid = selfSamples.filter { it in 0..FirstNote.MAX_MS }.takeLast(MAX_SAMPLES)
        if (valid.size < MIN_SAMPLES) return null
        return (median(valid) + MARGIN_MS).coerceIn(MIN_WINDOW_MS, MAX_WINDOW_MS)
    }

    /**
     * Finestra dopo la connessione: l'attesa fissata a mano per il dispositivo ([manualSeconds]) vince
     * (con il minimo di [ConnectGrace] per le app che riprendono da sole); poi quella imparata dalle
     * [selfSamples] del dispositivo; poi la generale ([generalSeconds]). La finestra per armare la
     * pausa resta quella generale.
     */
    fun timings(
        manualSeconds: Int?,
        generalSeconds: Int,
        packages: Collection<String>,
        selfSamples: List<Long>,
    ): Timings {
        val baseline = ConnectGrace.effectiveGraceMs(generalSeconds, packages)
        val grace = when {
            manualSeconds != null -> ConnectGrace.effectiveGraceMs(manualSeconds, packages)
            else -> learnedWindowMs(selfSamples) ?: baseline
        }
        return Timings(grace, baseline)
    }
}

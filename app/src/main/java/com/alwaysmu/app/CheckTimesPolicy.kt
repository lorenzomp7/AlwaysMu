package com.alwaysmu.app

/** Secondi dall'ultimo controllo e al prossimo (Piano N° 55); null = da non mostrare. */
data class CheckTimes(val lastAgoS: Long?, val nextInS: Long?)

/**
 * «Ultimo controllo … fa · prossimo tra …» sotto lo stato (Piano N° 55), dagli istanti
 * di [CheckSchedule] in `elapsedRealtime`. Pura e testata sulla JVM: MainActivity
 * sceglie solo i testi.
 */
object CheckTimesPolicy {

    /** Fino a questa età l'ultimo controllo si mostra come «adesso». */
    const val JUST_NOW_S = 2L

    /**
     * [lastMs] assente o nel futuro (orologio di un altro boot) → null; [nextMs] assente →
     * null, già passato → 0 («a momenti»). Secondi interi arrotondati per difetto.
     */
    fun describe(nowMs: Long, lastMs: Long?, nextMs: Long?): CheckTimes = CheckTimes(
        lastAgoS = lastMs?.takeIf { it <= nowMs }?.let { (nowMs - it) / 1000L },
        nextInS = nextMs?.let { if (it <= nowMs) 0L else (it - nowMs) / 1000L },
    )

    /** Nulla da mostrare: la riga si nasconde (servizio fermo o mai controllato). */
    fun isEmpty(times: CheckTimes): Boolean = times.lastAgoS == null && times.nextInS == null

    /**
     * Valore da scrivere: sotto il minuto i secondi, poi i minuti interi per difetto
     * («2 min», non «2 min 7 s» che cambierebbe a ogni secondo).
     */
    fun rounded(seconds: Long): Int {
        val s = seconds.coerceIn(0L, Int.MAX_VALUE.toLong())
        return (if (s < 60L) s else s / 60L * 60L).toInt()
    }
}

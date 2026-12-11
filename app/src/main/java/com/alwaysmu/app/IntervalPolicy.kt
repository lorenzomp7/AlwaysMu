package com.alwaysmu.app

/**
 * Preset e stepper dell'intervallo di controllo (Piano N° 58).
 * Senza dipendenze Android, così si può testare sulla JVM: i limiti sono i `const val` di
 * [Prefs], sostituiti a tempo di compilazione, quindi nessun riferimento a classi Android.
 */
object IntervalPolicy {

    /** Intervalli proposti come chip, in secondi, in ordine crescente. */
    val PRESETS_SECONDS = listOf(10, 15, 30, 60, 120, 300, 600, 1800, 3600)

    /** True se [seconds] è uno dei [PRESETS_SECONDS] (un valore personalizzato non lo è). */
    fun isPreset(seconds: Int): Boolean = seconds in PRESETS_SECONDS

    /**
     * Valore successivo ([up]) o precedente del preset più vicino a [currentSeconds],
     * limitato a [Prefs.MIN_INTERVAL_S]..[Prefs.MAX_INTERVAL_S]: da un valore personalizzato
     * si va al primo preset sopra o all'ultimo sotto; ai limiti si resta fermi.
     */
    fun stepped(currentSeconds: Int, up: Boolean): Int {
        val current = currentSeconds.coerceIn(Prefs.MIN_INTERVAL_S, Prefs.MAX_INTERVAL_S)
        return if (up) {
            PRESETS_SECONDS.firstOrNull { it > current } ?: Prefs.MAX_INTERVAL_S
        } else {
            PRESETS_SECONDS.lastOrNull { it < current } ?: Prefs.MIN_INTERVAL_S
        }
    }
}

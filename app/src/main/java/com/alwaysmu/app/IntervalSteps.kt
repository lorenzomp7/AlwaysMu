package com.alwaysmu.app

/**
 * Scelte pronte e contatore «Personalizza» dell'intervallo di controllo (Piano N° 58).
 * Senza dipendenze Android, così si può testare sulla JVM: i limiti sono i `const val` di
 * [Prefs], sostituiti a tempo di compilazione, quindi nessun riferimento a classi Android.
 *
 * Contatore a passi: sotto il minuto a multipli di 10 s, da 1 min in su a multipli di
 * 1 min, sempre entro [Prefs.MIN_INTERVAL_S]..[Prefs.MAX_INTERVAL_S]. Un valore fuori
 * passo (es. 45 s salvato da una versione vecchia, 65 s) va al primo multiplo sopra o
 * sotto; scendendo da sopra il minuto non si va mai sotto 60 s in un passo solo.
 */
object IntervalSteps {

    /** Chip proposte, in secondi, in ordine crescente: 30 s · 1 min · 5 min · 15 min · 1 h. */
    val PRESETS_SECONDS = listOf(30, 60, 300, 900, 3600)

    /** Sotto questa soglia il passo è [SMALL_STEP_S], da qui in su [LARGE_STEP_S]. */
    const val MINUTE_S = 60
    const val SMALL_STEP_S = 10
    const val LARGE_STEP_S = 60

    /** True se [seconds] è una delle chip (un altro valore si mostra come «Personalizza»). */
    fun isPreset(seconds: Int): Boolean = seconds in PRESETS_SECONDS

    /** Passo successivo di [seconds], limitato: next(45) = 50, next(50) = 60, next(65) = 120. */
    fun next(seconds: Int): Int {
        val s = seconds.coerceIn(Prefs.MIN_INTERVAL_S, Prefs.MAX_INTERVAL_S)
        val up = if (s < MINUTE_S) {
            (s / SMALL_STEP_S + 1) * SMALL_STEP_S
        } else {
            (s / LARGE_STEP_S + 1) * LARGE_STEP_S
        }
        return up.coerceIn(Prefs.MIN_INTERVAL_S, Prefs.MAX_INTERVAL_S)
    }

    /** Passo precedente di [seconds], limitato: prev(60) = 50, prev(65) = 60, prev(120) = 60. */
    fun prev(seconds: Int): Int {
        val s = seconds.coerceIn(Prefs.MIN_INTERVAL_S, Prefs.MAX_INTERVAL_S)
        val down = if (s <= MINUTE_S) {
            ((s - 1) / SMALL_STEP_S) * SMALL_STEP_S
        } else {
            maxOf(MINUTE_S, ((s - 1) / LARGE_STEP_S) * LARGE_STEP_S)
        }
        return down.coerceIn(Prefs.MIN_INTERVAL_S, Prefs.MAX_INTERVAL_S)
    }
}

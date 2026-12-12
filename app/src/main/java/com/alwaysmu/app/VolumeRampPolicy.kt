package com.alwaysmu.app

import kotlin.math.abs

/**
 * Salita graduale del volume (Piano N° 28), opt-in spento di default
 * ([Prefs.gradualVolumeEnabled]): quando AlwaysMu imposta un volume più alto
 * di quello corrente, invece di saltare subito al target lo alza di un indice
 * alla volta, circa un passo al secondo. Pura e testata; i passi li programma
 * il servizio (`MusicWatchdogService`), che a ogni passo ricontrolla le
 * guardie fresche (chiamata, ore di silenzio, pausa temporanea, domanda alla
 * connessione, stessa uscita e target invariato).
 *
 * Il target che arriva qui è già min(scelto, tetto del dispositivo) (Piano
 * N° 29, [EffectiveSettings.volumePercent]): la rampa non sale mai sopra il
 * target né sopra il massimo del flusso, ed è monotona crescente. La discesa
 * resta immediata, come un salto di un solo indice.
 */
object VolumeRampPolicy {

    /** Attesa tra un passo e il successivo: circa un secondo. */
    const val STEP_DELAY_MS = 1_000L

    /**
     * Tolleranza sul volume letto a un passo rispetto all'indice atteso:
     * ±1 assorbe il ritardo con cui alcuni dispositivi Bluetooth riportano il
     * volume assoluto dopo un'impostazione, senza scambiarlo per un cambio a
     * mano. Oltre, è l'utente che ha toccato il volume: la rampa si ferma.
     */
    const val TOLERANCE = 1

    /**
     * Indici da applicare in sequenza per andare da [fromIndex] a [toIndex]
     * su un flusso con massimo [maxIndex] (entrambi limitati a 0..[maxIndex];
     * massimo non valido = nessun passo):
     * - già al target: nessun passo;
     * - discesa o salto di un solo indice: un passo solo, immediato;
     * - salita più ampia: un indice alla volta, monotona, ultimo passo
     *   esattamente [toIndex] (mai sopra il target, quindi mai sopra
     *   min(scelto, tetto)).
     */
    fun plan(fromIndex: Int, toIndex: Int, maxIndex: Int): List<Int> {
        if (maxIndex <= 0) return emptyList()
        val from = fromIndex.coerceIn(0, maxIndex)
        val to = toIndex.coerceIn(0, maxIndex)
        return when {
            from == to -> emptyList()
            to < from || to - from == 1 -> listOf(to)
            else -> (from + 1..to).toList()
        }
    }

    /** true se la salita da [fromIndex] a [toIndex] va fatta a passi (più di un indice). */
    fun isGradual(fromIndex: Int, toIndex: Int, maxIndex: Int): Boolean =
        plan(fromIndex, toIndex, maxIndex).size > 1

    /**
     * true se il volume letto ([currentIndex]) si è allontanato dall'indice
     * atteso ([expectedIndex], l'ultimo passo riuscito o il punto di partenza)
     * più della tolleranza [TOLERANCE]: cambio a mano durante la salita, la
     * rampa si interrompe e lascia il volume com'è.
     */
    fun shouldAbort(expectedIndex: Int, currentIndex: Int): Boolean =
        abs(currentIndex - expectedIndex) > TOLERANCE
}

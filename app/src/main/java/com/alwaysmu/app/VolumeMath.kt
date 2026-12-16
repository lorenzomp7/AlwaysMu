package com.alwaysmu.app

import kotlin.math.roundToInt

/**
 * Conversioni tra percentuale scelta dall'utente e indice di volume Android.
 * Senza dipendenze Android, così si può testare sulla JVM.
 */
object VolumeMath {

    /** Indice di volume (0..max) corrispondente a [percent] (limitato a 0-100). */
    fun indexFor(percent: Int, max: Int): Int {
        if (max <= 0) return 0
        return (max * percent.coerceIn(0, 100) / 100.0).roundToInt().coerceIn(0, max)
    }

    /**
     * Indice del flusso per [percent] (Piano N° 53, volume chiamata): come [indexFor] ma mai sotto
     * [min] (il flusso chiamata non scende a 0). null se [max] non è valido o sotto [min].
     */
    fun indexInRange(percent: Int, min: Int, max: Int): Int? {
        if (max <= 0 || max < min) return null
        return indexFor(percent, max).coerceIn(min, max)
    }

    /** Indice per il volume chiamata (Piano N° 53); null se il volume è fisso o il massimo non è valido. */
    fun voiceCallIndex(volumeFixed: Boolean, percent: Int, min: Int, max: Int): Int? =
        if (volumeFixed) null else indexInRange(percent, min, max)

    /**
     * Percentuale scelta col tetto (Piano N° 29): min(scelta, tetto), entrambe limitate a
     * 0-100; [capPercent] null = nessun tetto. Mai sopra la scelta: il tetto abbassa soltanto.
     */
    fun cappedPercent(percent: Int, capPercent: Int?): Int =
        minOf(percent.coerceIn(0, 100), capPercent?.coerceIn(0, 100) ?: 100)

    /** Percentuale (0-100) corrispondente all'indice [volume] su [max]; 0 se max non è valido. */
    fun percentFor(volume: Int, max: Int): Int {
        if (max <= 0) return 0
        return (volume.coerceIn(0, max) * 100.0 / max).roundToInt()
    }

    /** Tetto (Piano N° 29): indice a cui riportare il volume se lo supera, altrimenti null. Mai alza. */
    fun capIndexIfOver(currentIndex: Int, capPercent: Int?, max: Int): Int? {
        if (capPercent == null || max <= 0) return null
        val capIndex = indexFor(capPercent, max)
        return if (currentIndex > capIndex) capIndex else null
    }

    /**
     * Passi del ritocco (Piano N° 43): con il volume già uguale al target, target − 1 e poi
     * target; con target 0, 1 e poi 0. Lista vuota = nessun ritocco.
     */
    fun nudgeSteps(current: Int, target: Int, max: Int): List<Int> = when {
        max < 1 || target < 0 || target > max || current != target -> emptyList()
        target == 0 -> listOf(1, 0)
        else -> listOf(target - 1, target)
    }
}

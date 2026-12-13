package com.alwaysmu.app

import kotlin.math.abs

/**
 * Salita graduale del volume (Piano N° 28), opt-in spento di default, per
 * dispositivo e altrimenti generale ([EffectiveSettings.gradualVolume],
 * [Prefs.gradualVolumeEnabled]): quando AlwaysMu imposta un volume più alto
 * di quello corrente, parte [START_BELOW_STEPS] passi sotto il target (mai
 * sotto il volume attuale) e sale di un indice ogni [STEP_DELAY_MS]. Pura e testata; i passi li programma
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

    /** Attesa tra un passo e il successivo: mezzo secondo. */
    const val STEP_DELAY_MS = 500L

    /** Il primo passo (subito) è questo numero di indici sotto il target. */
    const val START_BELOW_STEPS = 2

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
     * - già al target o discesa: nessun passo (la discesa il servizio la
     *   applica subito, senza rampa);
     * - salita di un solo indice: un passo solo, immediato;
     * - salita più ampia: [max(from + 1, to − START_BELOW_STEPS) .. to], primo
     *   passo subito e poi uno ogni [STEP_DELAY_MS]; monotona, ultimo passo
     *   esattamente [toIndex] (mai sopra il target, quindi mai sopra
     *   min(scelto, tetto)).
     */
    fun plan(fromIndex: Int, toIndex: Int, maxIndex: Int): List<Int> {
        if (maxIndex <= 0) return emptyList()
        val from = fromIndex.coerceIn(0, maxIndex)
        val to = toIndex.coerceIn(0, maxIndex)
        return when {
            to <= from -> emptyList()
            to - from == 1 -> listOf(to)
            else -> (maxOf(from + 1, to - START_BELOW_STEPS)..to).toList()
        }
    }

    /**
     * Indice da impostare subito all'inizio di un tentativo con la rampa attiva, prima del play:
     * max(corrente, target − [START_BELOW_STEPS]), limitato a 0..[maxIndex]; la salita vera
     * parte solo dopo PLAYING ([holdsRamp]). Mai sotto il volume attuale né sopra il target.
     */
    fun preStartIndex(fromIndex: Int, toIndex: Int, maxIndex: Int): Int {
        if (maxIndex <= 0) return fromIndex
        val from = fromIndex.coerceIn(0, maxIndex)
        val to = toIndex.coerceIn(0, maxIndex)
        return if (to <= from) from else maxOf(from, to - START_BELOW_STEPS)
    }

    /**
     * La rampa resta ferma finché il tentativo in corso non ha visto la musica partire: prima
     * del play solo [preStartIndex], la salita parte da `finishPlaying`.
     */
    fun holdsRamp(attemptInProgress: Boolean, playingSeen: Boolean): Boolean =
        attemptInProgress && !playingSeen

    /** Dopo la fine del tentativo, la salita in attesa si riprende se la musica parte entro questo tempo. */
    const val PENDING_RAMP_WINDOW_MS = 30_000L

    /**
     * La musica è partita dopo la fine del tentativo (STILL_STARTING col Bluetooth lento, o
     * NO_MUSIC seguito da un avvio tardivo): finishPlaying non c'è stato e il volume è ancora al
     * punto di partenza ([rampPending]). Il controllo che la vede suonare riprende la salita se
     * nessun tentativo è in corso, nello stesso ambito di uscita e connessione ([sameScope]) ed
     * entro [PENDING_RAMP_WINDOW_MS] dalla fine del tentativo ([msSinceAttemptEnd] null = mai).
     * Non riprende se suona un'altra app ([otherAppPlaying], per esempio un vocale o un video).
     */
    fun resumesPendingRamp(
        rampPending: Boolean,
        playing: Boolean,
        attemptInProgress: Boolean,
        sameScope: Boolean,
        msSinceAttemptEnd: Long?,
        otherAppPlaying: Boolean = false,
    ): Boolean = rampPending && playing && !attemptInProgress && sameScope && !otherAppPlaying &&
        msSinceAttemptEnd != null && msSinceAttemptEnd in 0L..PENDING_RAMP_WINDOW_MS

    /**
     * Stesso ambito della salita in attesa: stessa uscita, stessa connessione e target invariato
     * ([pendingTargetIndex] dello stato del volume uguale all'indice del volume scelto ora, col
     * tetto attuale). Se il volume scelto è cambiato non si riprende.
     */
    fun samePendingScope(
        sameOutput: Boolean, sameConnection: Boolean, pendingTargetIndex: Int?, currentTargetIndex: Int,
    ): Boolean = sameOutput && sameConnection && pendingTargetIndex == currentTargetIndex

    /**
     * Suona di sicuro un'app diversa da quella scelta: solo con un pacchetto noto e diverso.
     * Versione permissiva (al contrario di [RelaunchBackoff.resetsOnMusicSeen]): nella standard,
     * senza pacchetto noto, vale false e la salita riprende come prima.
     */
    fun otherAppPlaying(playingPackage: String?, selectedPackage: String?): Boolean =
        !playingPackage.isNullOrBlank() && playingPackage != selectedPackage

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

    /**
     * Come [shouldAbort], ma nel passo subito dopo un salto da [jumpFromIndex] a [expectedIndex]
     * (il primo passo parte fino a 2 sotto il target, anche da molto più in basso): un
     * dispositivo Bluetooth lento può riportare ancora un valore tra il volume di prima e il
     * salto. Solo lì la tolleranza si allarga: un valore sotto [jumpFromIndex] (abbassato a mano
     * sotto il volume di partenza) o sopra l'atteso oltre [TOLERANCE] ferma la rampa. Senza
     * salto ([jumpFromIndex] null o passo di uno) vale [shouldAbort].
     */
    fun shouldAbortAfterJump(expectedIndex: Int, currentIndex: Int, jumpFromIndex: Int?): Boolean {
        if (jumpFromIndex == null || expectedIndex - jumpFromIndex <= 1) {
            return shouldAbort(expectedIndex, currentIndex)
        }
        return currentIndex > expectedIndex + TOLERANCE || currentIndex < jumpFromIndex
    }
}

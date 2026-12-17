package com.alwaysmu.app

import kotlin.math.abs

/**
 * Salita graduale del volume (Piano N° 28), opt-in spento di default, per
 * dispositivo e altrimenti generale ([EffectiveSettings.gradualVolume],
 * [Prefs.gradualVolumeEnabled]): all'avvio della musica il volume parte
 * [START_BELOW_STEPS] passi sotto il target ([rampStart]) e sale di un indice ogni
 * [STEP_DELAY_MS], il primo passo [STEP_DELAY_MS] dopo PLAYING ([firstStepDelayMs]).
 * Pura e testata; i passi li programma il servizio (`MusicWatchdogService`), che a
 * ogni passo ricontrolla le guardie fresche (chiamata, ore di silenzio, domanda alla
 * connessione, stessa uscita e target invariato): se cadono la salita si sospende e
 * riprende quando tornano, non è un tocco dell'utente.
 *
 * Il target che arriva qui è già min(scelto, tetto del dispositivo) (Piano
 * N° 29, [EffectiveSettings.volumePercent]): la rampa non sale mai sopra il
 * target né sopra il massimo del flusso, ed è monotona crescente. La discesa
 * resta immediata, come un salto di un solo indice.
 */
object VolumeRampPolicy {

    /** Attesa tra un passo e il successivo: mezzo secondo. */
    const val STEP_DELAY_MS = 500L

    /** Il punto di partenza è questo numero di indici sotto il target. */
    const val START_BELOW_STEPS = 2

    /**
     * Tolleranza del Bluetooth che riporta il volume impostato prima del play ± 1
     * ([VolumeOverridePolicy.plan], solo sul punto di partenza prima di PLAYING): durante la
     * salita non vale, ogni scarto dall'atteso è un tocco dell'utente ([shouldAbort]).
     */
    const val TOLERANCE = 1

    /** Punto di partenza della salita: indice da impostare e se la salita resta ferma lì ([hold]). */
    data class RampStart(val index: Int, val hold: Boolean)

    /**
     * Da dove parte la salita graduale, o null se non c'è un avvio da fare qui (opt-in spento,
     * massimo non valido, target 0, cambio a mano già registrato [userOverride], oppure né
     * [atStart] né [rampFrom]: percorso di prima, immediato o salita «mantieni»). Con s =
     * max(0, target − [START_BELOW_STEPS]):
     * - musica non ancora partita ([musicStarted] falso): all'avvio ([atStart]: tentativo o
     *   connessione) con il volume da applicare ([planApplies]), già al target o con una salita
     *   in attesa ([rampFrom]) si tiene s ([RampStart.hold]); con «sempre» durante l'attesa si
     *   tiene [rampFrom] se è sotto il target;
     * - musica partita: [rampFrom] se è sotto il target (salita ripresa), altrimenti
     *   all'avvio si parte da s, da qualunque volume (anche già al target o a un indice
     *   sotto: «partire da 2 passi sotto il valore»).
     */
    fun rampStart(
        gradual: Boolean,
        atStart: Boolean,
        musicStarted: Boolean,
        planApplies: Boolean,
        rampFrom: Int?,
        userOverride: Boolean,
        currentIndex: Int,
        targetIndex: Int,
        maxIndex: Int,
    ): RampStart? {
        if (!gradual || maxIndex <= 0 || userOverride) return null
        val t = targetIndex.coerceIn(0, maxIndex)
        if (t == 0) return null
        val s = maxOf(0, t - START_BELOW_STEPS)
        val current = currentIndex.coerceIn(0, maxIndex)
        if (!musicStarted) {
            if (atStart && (planApplies || current == t || rampFrom != null)) return RampStart(s, true)
            return if (rampFrom != null && rampFrom < t) RampStart(rampFrom, true) else null
        }
        if (rampFrom != null) return if (rampFrom < t) RampStart(rampFrom, false) else null
        return if (atStart && (planApplies || current == t)) RampStart(s, false) else null
    }

    /** Attesa del primo passo: [STEP_DELAY_MS] dal punto di partenza ([fromStartPoint]), subito altrimenti. */
    fun firstStepDelayMs(fromStartPoint: Boolean): Long = if (fromStartPoint) STEP_DELAY_MS else 0L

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
     * true se il volume letto ([currentIndex]) è diverso dall'indice atteso ([expectedIndex],
     * l'ultimo passo riuscito o il punto di partenza): tocco dell'utente durante la salita,
     * anche di un solo indice (Piano N° 28, «interrompere se l'utente tocca il volume»); la
     * rampa si interrompe e lascia il volume com'è.
     */
    fun shouldAbort(expectedIndex: Int, currentIndex: Int): Boolean = currentIndex != expectedIndex

    /**
     * Controllo di ogni passo (Piano N° 28): come [shouldAbort], ma non è un tocco la lettura
     * uguale a [echoIndex] (volume di prima di un salto di più indici, null negli altri casi:
     * eco di un Bluetooth che rimanda ancora il vecchio valore, alla sola prima lettura) né un
     * salto esatto a [systemIndex] (il volume che il sistema ripristina) di più di un indice.
     */
    fun shouldAbortStep(expectedIndex: Int, currentIndex: Int, echoIndex: Int?, systemIndex: Int? = null): Boolean =
        when {
            currentIndex == expectedIndex -> false
            echoIndex != null && currentIndex == echoIndex -> false
            systemIndex != null && systemIndex != expectedIndex && currentIndex == systemIndex &&
                abs(currentIndex - expectedIndex) > TOLERANCE -> false
            else -> true
        }

    /** Eco da tollerare alla lettura dopo il passo [stepIndex] partito da [fromIndex]: solo dopo un salto, in su o in giù. */
    fun echoAfterStep(fromIndex: Int, stepIndex: Int): Int? = fromIndex.takeIf { abs(stepIndex - it) > 1 }

    /** Salita finita: il volume letto è il target e non è l'eco del volume di prima. */
    fun reachedTarget(currentIndex: Int, targetIndex: Int, echoIndex: Int?): Boolean =
        currentIndex == targetIndex && currentIndex != echoIndex
}

/**
 * Salita graduale in corso (Piano N° 28, [VolumeRampPolicy]), solo in memoria: passi restanti,
 * indice atteso (ultimo passo riuscito), target, uscita e connessione a cui appartiene. Un nuovo
 * controllo o tentativo che riapplica il volume la cancella e ridecide da capo; i passi
 * programmati portano `VOLUME_RAMP_TOKEN` in `VolumeRampRunner`.
 */
class VolumeRamp(
    val steps: List<Int>,
    var nextStep: Int,
    var expectedIndex: Int,
    val targetIndex: Int,
    val outputKey: DeviceKey?,
    val connectionId: Long,
    /** Sorveglianza N° 11 da aprire a rampa finita (prima applicazione della connessione). */
    val armGuardOnComplete: Boolean = false,
    /** Eco da tollerare alla sola prossima lettura, dopo un salto (Piano N° 28). */
    var echoIndex: Int? = null,
    /** Volume che il sistema rimette alla connessione: un salto esatto lì non è un tocco. */
    val systemIndex: Int? = null,
)

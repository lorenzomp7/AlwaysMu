package com.alwaysmu.app

import kotlin.math.abs

/** Perché la ri-sincronizzazione del volume (Piano N° 43) non si fa. */
enum class VolumeNudgeSkipReason {
    /** Altoparlante o tipo ignoto: il ritocco vale per le uscite esterne ([VolumeNudgePolicy.appliesTo]). */
    KIND_EXCLUDED,

    /** Opt-in del profilo spento (default): nessuna rilevazione automatica. */
    OPT_IN_OFF,

    /** Volume fisso: Android non lascia cambiarlo. */
    FIXED_VOLUME,

    /** Massimo del flusso sotto 1: nessun passo possibile. */
    INVALID_MAX,

    /** Target fuori da 0..massimo del flusso: dato incoerente, non si tocca nulla. */
    TARGET_OUT_OF_RANGE,

    /** Il volume non è già quello del target: il ritocco è solo per il volume già uguale. */
    NOT_EQUAL,
}

/** Decisione pura del Piano N° 43: saltare, oppure spostare di un passo ([Nudge.stepIndex]). */
sealed interface VolumeNudgeDecision {
    data class Skip(val reason: VolumeNudgeSkipReason) : VolumeNudgeDecision

    /** Porta il volume a [stepIndex] (target − 1, o 1 con target 0); il ritorno al target lo decide [VolumeNudgePolicy.restoreDecision]. */
    data class Nudge(val stepIndex: Int) : VolumeNudgeDecision
}

/** Decisione pura al ripristino dopo l'attesa del Piano N° 43. */
enum class VolumeNudgeRestoreDecision {
    /** Il volume è ancora al passo: riportalo al target. */
    RESTORE,

    /** Qualcuno o qualcosa lo ha cambiato nel frattempo: non forzare nulla. */
    ABORT_INTERVENED,
}

/** Decisione pura alla cancellazione della ri-sincronizzazione (Piano N° 43). */
enum class VolumeNudgeCancelDecision {
    /** Dispositivo del pending attivo e volume ancora al passo: atteso azzerato. */
    CLEAR_EXPECTED,

    /** Dispositivo del pending attivo ma volume diverso: intervento, atteso resta. */
    KEEP_EXPECTED,

    /**
     * Uscita attiva diversa dal dispositivo del pending: il volume letto è
     * quello dell'uscita di ripiego e non decide nulla; la decisione si
     * rimanda al ritorno del dispositivo del pending.
     */
    DEFER_UNTIL_RETURN,
}

/**
 * Ri-sincronizzazione del volume (Piano N° 43), pura e testata.
 *
 * Alcune cuffie o autoradio con volume assoluto non ricevono il volume impostato quando
 * il telefono è già al valore giusto: spostarlo di un passo e rimetterlo le costringe a
 * riceverlo. È un opt-in stretto per dispositivo ([DeviceProfile.volumeNudge], spento di
 * default, nessuna rilevazione automatica, per le uscite di [appliesTo]) e vale solo con
 * il volume già uguale al target: target − 1, attesa [STEP_GAP_MS], target; con target 0,
 * 1 e poi 0 ([VolumeMath.nudgeSteps]). Massimo sotto 1 o volume fisso: si salta e il
 * flusso normale resta quello di prima.
 *
 * I passi li esegue il servizio (`MusicWatchdogService`), che prima di
 * ognuno ricontrolla le guardie fresche della sorveglianza del Piano
 * N° 11, l'opt-in riletto dal profilo e il target invariato; la finestra
 * di sorveglianza si apre solo dopo il ripristino riuscito.
 */
object VolumeNudgePolicy {

    /** Attesa tra il passo e il ripristino: cento millisecondi. */
    const val STEP_GAP_MS = 100L

    /** Uscite per cui il ritocco vale: tutte quelle esterne (Bluetooth, auto, cablato), mai l'altoparlante. */
    fun appliesTo(kind: DeviceKind?): Boolean = kind != null && kind != DeviceKind.SPEAKER

    /**
     * Decide se ritoccare il [targetIndex] (già min(scelto, tetto)) su un flusso con massimo
     * [maxIndex]: solo se il volume [currentIndex] è già uguale. [kind] è il tipo del
     * dispositivo attivo, [optIn] l'opzione del suo profilo, [fixedVolume] il volume fisso
     * del flusso. Nel caso [VolumeNudgeDecision.Nudge] il passo è quello di [VolumeMath.nudgeSteps].
     */
    fun decide(
        kind: DeviceKind?,
        optIn: Boolean,
        fixedVolume: Boolean,
        currentIndex: Int,
        targetIndex: Int,
        maxIndex: Int,
    ): VolumeNudgeDecision = when {
        !appliesTo(kind) -> VolumeNudgeDecision.Skip(VolumeNudgeSkipReason.KIND_EXCLUDED)
        !optIn -> VolumeNudgeDecision.Skip(VolumeNudgeSkipReason.OPT_IN_OFF)
        fixedVolume -> VolumeNudgeDecision.Skip(VolumeNudgeSkipReason.FIXED_VOLUME)
        maxIndex < 1 -> VolumeNudgeDecision.Skip(VolumeNudgeSkipReason.INVALID_MAX)
        targetIndex !in 0..maxIndex -> VolumeNudgeDecision.Skip(VolumeNudgeSkipReason.TARGET_OUT_OF_RANGE)
        currentIndex != targetIndex -> VolumeNudgeDecision.Skip(VolumeNudgeSkipReason.NOT_EQUAL)
        else -> VolumeNudgeDecision.Nudge(VolumeMath.nudgeSteps(currentIndex, targetIndex, maxIndex).first())
    }

    /** Passo del ritocco con il volume già al [targetIndex]; null se il ritocco non è possibile. */
    fun stepIndexFor(targetIndex: Int, maxIndex: Int): Int? =
        VolumeMath.nudgeSteps(targetIndex, targetIndex, maxIndex).firstOrNull()

    /**
     * Al ripristino si risale al target solo se il volume letto è ancora esattamente il
     * passo applicato ([stepIndex]): qualunque altro valore è un intervento dell'utente o
     * del sistema e non si forza.
     */
    fun restoreDecision(currentIndex: Int, stepIndex: Int): VolumeNudgeRestoreDecision =
        if (currentIndex == stepIndex) {
            VolumeNudgeRestoreDecision.RESTORE
        } else {
            VolumeNudgeRestoreDecision.ABORT_INTERVENED
        }

    /**
     * Alla cancellazione (lampo, cambio di instradamento, «Ferma», nuova
     * finestra, ambito diverso) l'atteso si azzera solo se il dispositivo
     * del pending è quello attivo ([activeIsPendingDevice]) e il volume
     * letto lì è ancora il passo ([stepIndex]): così il target torna
     * riapplicabile sullo stesso ambito senza un secondo nudge. Se lì il
     * volume è diverso qualcuno è intervenuto prima della cancellazione e
     * l'atteso resta, così il piano lo legge come cambio a mano. Se
     * l'uscita attiva non è il dispositivo del pending la lettura corrente
     * appartiene all'uscita di ripiego (altoparlante o altro dispositivo)
     * e non deve decidere né in un senso né nell'altro: decisione
     * rimandata al ritorno del dispositivo, dove si rilegge il suo volume.
     */
    fun cancelDecision(
        activeIsPendingDevice: Boolean,
        currentIndex: Int?,
        stepIndex: Int,
    ): VolumeNudgeCancelDecision = when {
        !activeIsPendingDevice -> VolumeNudgeCancelDecision.DEFER_UNTIL_RETURN
        currentIndex == stepIndex -> VolumeNudgeCancelDecision.CLEAR_EXPECTED
        else -> VolumeNudgeCancelDecision.KEEP_EXPECTED
    }

    /**
     * Intervento nel gap fuori dalla tolleranza della sorveglianza
     * ([VolumeGuardPolicy.TOLERANCE], es. target − 2 o target + 2): blocca
     * le imposizioni successive per la stessa connessione, dispositivo e
     * target come dopo uno STOP_USER, anche con «sempre» e anche se al
     * ripristino le guardie sono cadute o l'opt-in si è spento e la
     * finestra non si apre. Entro la tolleranza (passo, target,
     * target + 1) nessun blocco: classifica la finestra o il piano.
     */
    fun interventionBlocksApply(currentIndex: Int, targetIndex: Int): Boolean =
        abs(currentIndex - targetIndex) > VolumeGuardPolicy.TOLERANCE
}

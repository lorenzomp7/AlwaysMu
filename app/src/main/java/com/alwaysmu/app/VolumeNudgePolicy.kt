package com.alwaysmu.app

import kotlin.math.abs

/** Perché la ri-sincronizzazione del volume (Piano N° 43) non si fa. */
enum class VolumeNudgeSkipReason {
    /** Solo dispositivi Bluetooth: cablato, auto, altoparlante o tipo ignoto mai. */
    NOT_BLUETOOTH,

    /** Opt-in del profilo spento (default): nessuna rilevazione automatica. */
    OPT_IN_OFF,

    /** Volume fisso: Android non lascia cambiarlo. */
    FIXED_VOLUME,

    /** Target 0: sotto non c'è un passo, e mai si sale per poi scendere. */
    TARGET_ZERO,

    /** Massimo del flusso sotto 1: nessun passo possibile. */
    INVALID_MAX,

    /** Target sopra il massimo del flusso: dato incoerente, non si tocca nulla. */
    TARGET_ABOVE_MAX,
}

/** Decisione pura del Piano N° 43: saltare, oppure abbassare di un passo ([Nudge.downIndex]). */
sealed interface VolumeNudgeDecision {
    data class Skip(val reason: VolumeNudgeSkipReason) : VolumeNudgeDecision

    /** Abbassa a [downIndex] (= target − 1); il ripristino al target lo decide [VolumeNudgePolicy.restoreDecision]. */
    data class Nudge(val downIndex: Int) : VolumeNudgeDecision
}

/** Decisione pura al ripristino dopo l'attesa del Piano N° 43. */
enum class VolumeNudgeRestoreDecision {
    /** Il volume è ancora al passo abbassato: riportalo al target. */
    RESTORE,

    /** Qualcuno o qualcosa lo ha cambiato nel frattempo: non forzare nulla. */
    ABORT_INTERVENED,
}

/** Decisione pura alla cancellazione della ri-sincronizzazione (Piano N° 43). */
enum class VolumeNudgeCancelDecision {
    /** Dispositivo del pending attivo e volume ancora target − 1: atteso azzerato. */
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
 * Ri-sincronizzazione del volume Bluetooth (Piano N° 43), pura e testata.
 *
 * Alcune cuffie Bluetooth con volume assoluto ignorano il volume impostato
 * alla connessione e suonano a un livello diverso da quello mostrato: un
 * passo giù e subito di nuovo su le costringe a riapplicarlo. È un opt-in
 * stretto per dispositivo ([DeviceProfile.volumeNudge], spento di default,
 * solo Bluetooth, nessuna rilevazione automatica): la direzione è sempre
 * giù poi su (target → target − 1, attesa [STEP_GAP_MS], target), mai su
 * poi giù, così il volume non supera mai il target già col tetto del
 * Piano N° 29. Target 0, massimo sotto 1, volume fisso o tipo diverso da
 * Bluetooth: si salta e il flusso normale resta quello di prima.
 *
 * I passi li esegue il servizio (`MusicWatchdogService`), che prima di
 * ognuno ricontrolla le guardie fresche della sorveglianza del Piano
 * N° 11, l'opt-in riletto dal profilo e il target invariato; la finestra
 * di sorveglianza si apre solo dopo il ripristino riuscito.
 */
object VolumeNudgePolicy {

    /** Attesa tra il passo giù e il ripristino: mezzo secondo. */
    const val STEP_GAP_MS = 500L

    /**
     * Decide se abbassare di un passo dal [targetIndex] (già min(scelto,
     * tetto) e già applicato o già presente) su un flusso con massimo
     * [maxIndex]. [kind] è il tipo del dispositivo attivo, [optIn]
     * l'opzione del suo profilo, [fixedVolume] il volume fisso del flusso.
     * Nel caso [VolumeNudgeDecision.Nudge] vale sempre
     * `downIndex < targetIndex <= maxIndex`: mai sopra il target, quindi
     * mai sopra il tetto.
     */
    fun decide(
        kind: DeviceKind?,
        optIn: Boolean,
        fixedVolume: Boolean,
        targetIndex: Int,
        maxIndex: Int,
    ): VolumeNudgeDecision = when {
        kind != DeviceKind.BLUETOOTH -> VolumeNudgeDecision.Skip(VolumeNudgeSkipReason.NOT_BLUETOOTH)
        !optIn -> VolumeNudgeDecision.Skip(VolumeNudgeSkipReason.OPT_IN_OFF)
        fixedVolume -> VolumeNudgeDecision.Skip(VolumeNudgeSkipReason.FIXED_VOLUME)
        maxIndex < 1 -> VolumeNudgeDecision.Skip(VolumeNudgeSkipReason.INVALID_MAX)
        targetIndex <= 0 -> VolumeNudgeDecision.Skip(VolumeNudgeSkipReason.TARGET_ZERO)
        targetIndex > maxIndex -> VolumeNudgeDecision.Skip(VolumeNudgeSkipReason.TARGET_ABOVE_MAX)
        else -> VolumeNudgeDecision.Nudge(downIndex = targetIndex - 1)
    }

    /**
     * Al ripristino si risale al [targetIndex] solo se il volume letto è
     * ancora esattamente il passo abbassato (target − 1): qualunque altro
     * valore è un intervento dell'utente o del sistema e non si forza.
     */
    fun restoreDecision(currentIndex: Int, targetIndex: Int): VolumeNudgeRestoreDecision =
        if (currentIndex == targetIndex - 1) {
            VolumeNudgeRestoreDecision.RESTORE
        } else {
            VolumeNudgeRestoreDecision.ABORT_INTERVENED
        }

    /**
     * Alla cancellazione (lampo, cambio di instradamento, «Ferma», nuova
     * finestra, ambito diverso) l'atteso si azzera solo se il dispositivo
     * del pending è quello attivo ([activeIsPendingDevice]) e il volume
     * letto lì è ancora il passo abbassato: così il target torna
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
        targetIndex: Int,
    ): VolumeNudgeCancelDecision = when {
        !activeIsPendingDevice -> VolumeNudgeCancelDecision.DEFER_UNTIL_RETURN
        currentIndex == targetIndex - 1 -> VolumeNudgeCancelDecision.CLEAR_EXPECTED
        else -> VolumeNudgeCancelDecision.KEEP_EXPECTED
    }

    /**
     * Intervento nel gap fuori dalla tolleranza della sorveglianza
     * ([VolumeGuardPolicy.TOLERANCE], es. target − 2 o target + 2): blocca
     * le imposizioni successive per la stessa connessione, dispositivo e
     * target come dopo uno STOP_USER, anche con «sempre» e anche se al
     * ripristino le guardie sono cadute o l'opt-in si è spento e la
     * finestra non si apre. Entro la tolleranza (target − 1, target,
     * target + 1) nessun blocco: classifica la finestra o il piano.
     */
    fun interventionBlocksApply(currentIndex: Int, targetIndex: Int): Boolean =
        abs(currentIndex - targetIndex) > VolumeGuardPolicy.TOLERANCE
}

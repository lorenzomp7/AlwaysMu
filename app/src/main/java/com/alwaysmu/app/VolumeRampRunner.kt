package com.alwaysmu.app

/**
 * Cosa il servizio mette a disposizione di [VolumeRampRunner] (Piano N° 69, passo 3): stato
 * del servizio, impostazioni per dispositivo, volume della sovrascrittura e le chiamate che a
 * rampa finita toccano sorveglianza, ritocco e wake lock. Nei test è un finto.
 */
interface VolumeRampHost {
    val activeKey: DeviceKey?
    val volumeConnectionId: Long
    val lastConnectedKey: DeviceKey?
    val destroyed: Boolean

    /** `prefs.enabled`. */
    val serviceEnabled: Boolean
    val askEpisode: AskEpisode

    /** Volume letto prima della prima applicazione della connessione: diventa `systemIndex` della rampa. */
    val firstApplyFromIndex: Int?
    var volumeOverride: VolumeOverrideState

    fun effectiveFor(key: DeviceKey?): EffectiveSettings
    fun isQuietNow(): Boolean
    fun noteAppliedVolume(index: Int, key: DeviceKey?, connectionId: Long)
    fun maybeNudgeThenArmGuard(targetIndex: Int, noteAppliedOnSkip: Boolean, allowNudge: Boolean = true)
    fun markVolumeGuarded(key: DeviceKey?)
    fun updateWakeLock()
}

/**
 * Salita graduale del volume (Piano N° 28), tolta da `MusicWatchdogService` (Piano N° 69,
 * passo 3): codice spostato senza cambiare i corpi, senza dipendenze Android.
 */
class VolumeRampRunner(
    private val music: VolumeHardware,
    private val scheduler: Scheduler,
    private val host: VolumeRampHost,
) {

    /** Salita graduale con i passi programmati (Piano N° 28, [VolumeRamp]). */
    var volumeRamp: VolumeRamp? = null
        private set

    private val activeKey: DeviceKey? get() = host.activeKey
    private val volumeConnectionId: Long get() = host.volumeConnectionId
    private val lastConnectedKey: DeviceKey? get() = host.lastConnectedKey
    private val destroyed: Boolean get() = host.destroyed
    private val askEpisode: AskEpisode get() = host.askEpisode
    private val firstApplyFromIndex: Int? get() = host.firstApplyFromIndex
    private var volumeOverride: VolumeOverrideState
        get() = host.volumeOverride
        set(value) {
            host.volumeOverride = value
        }

    private fun matchesKey(a: DeviceKey?, b: DeviceKey?): Boolean = DeviceKeyMatch.same(a, b)
    private fun effectiveFor(key: DeviceKey?): EffectiveSettings = host.effectiveFor(key)
    private fun isQuietNow(): Boolean = host.isQuietNow()
    private fun noteAppliedVolume(index: Int, key: DeviceKey?, connectionId: Long) =
        host.noteAppliedVolume(index, key, connectionId)
    private fun maybeNudgeThenArmGuard(targetIndex: Int, noteAppliedOnSkip: Boolean, allowNudge: Boolean = true) =
        host.maybeNudgeThenArmGuard(targetIndex, noteAppliedOnSkip, allowNudge)
    private fun markVolumeGuarded(key: DeviceKey?) = host.markVolumeGuarded(key)
    private fun updateWakeLock() = host.updateWakeLock()

    /**
     * Guardie fresche della salita graduale (Piano N° 28), rilette a inizio rampa e a ogni passo:
     * opt-in acceso, servizio attivo, mai in chiamata, fuori dal silenzio, nessuna domanda alla
     * connessione, stessa uscita e connessione, stesso indice target (già col tetto). La pausa a
     * tempo non conta. Se cadono a salita in corso la salita si sospende ([suspendVolumeRamp]).
     */
    fun volumeRampGuardsPass(
        outputKey: DeviceKey?,
        connectionId: Long,
        targetIndex: Int,
    ): Boolean {
        // Per dispositivo, altrimenti generale (Piano N° 28), riletto a ogni passo.
        if (!effectiveFor(outputKey).gradualVolume) return false
        if (destroyed || !host.serviceEnabled) return false
        if (music.isInCall() || isQuietNow()) return false
        if (askEpisode.phase != AskPhase.NONE) return false
        if (connectionId != volumeConnectionId) return false
        val kind = music.currentOutputKind()
        val freshKey = music.activeOutputKey(kind, lastConnectedKey)
        if (freshKey != outputKey && !matchesKey(freshKey, outputKey)) return false
        val effectivePercent = effectiveFor(freshKey).volumePercent
        return music.volumeIndexFor(effectivePercent) == targetIndex
    }

    /**
     * Avvia la salita graduale (Piano N° 28) da [fromIndex]: primo passo subito o, dal punto di
     * partenza ([fromStartPoint]), dopo [VolumeRampPolicy.STEP_DELAY_MS]; poi uno ogni mezzo
     * secondo con [VOLUME_RAMP_TOKEN] e il wake lock. Un passo rifiutato ferma la salita e si
     * riprova al prossimo controllo ([stopVolumeRampForRetry], mai un cambio a mano).
     */
    fun startVolumeRamp(
        fromIndex: Int, targetIndex: Int, maxIndex: Int, armGuardOnComplete: Boolean = false,
        fromStartPoint: Boolean = false, echoIndex: Int? = null,
    ) {
        val steps = VolumeRampPolicy.plan(fromIndex, targetIndex, maxIndex)
        if (steps.isEmpty()) return
        val ramp = VolumeRamp(
            steps = steps, nextStep = 0, expectedIndex = fromIndex, targetIndex = targetIndex,
            outputKey = activeKey, connectionId = volumeConnectionId, armGuardOnComplete = armGuardOnComplete,
            echoIndex = echoIndex, systemIndex = firstApplyFromIndex,
        )
        volumeRamp = ramp
        updateWakeLock()
        val delayMs = VolumeRampPolicy.firstStepDelayMs(fromStartPoint)
        if (delayMs == 0L) applyVolumeRampStep(ramp)
        else scheduler.postDelayed(VOLUME_RAMP_TOKEN, delayMs) { applyVolumeRampStep(ramp) }
    }

    /** Un passo della salita graduale: guardie fresche, poi un indice in su. */
    private fun applyVolumeRampStep(ramp: VolumeRamp) {
        if (volumeRamp !== ramp) return
        if (!effectiveFor(ramp.outputKey).gradualVolume) {
            // Opt-in spento a rampa in corso: la salita si ferma qui, senza
            // cambio a mano permanente; al prossimo controllo il target si
            // applica subito, come prevede l'override senza opt-in.
            stopVolumeRampForRetry(ramp)
            return
        }
        if (!volumeRampGuardsPass(ramp.outputKey, ramp.connectionId, ramp.targetIndex)) {
            // Una guardia (chiamata, silenzio, domanda, altra uscita) non è un tocco: si sospende.
            suspendVolumeRamp(ramp)
            return
        }
        val currentIndex = music.currentVolumeIndex()
        // «Interrompere se l'utente tocca il volume»: ogni scarto dall'atteso, anche di un solo
        // indice, ferma la salita (salvo l'eco di un salto e il volume che il sistema rimette).
        val echo = ramp.echoIndex
        ramp.echoIndex = null
        if (VolumeRampPolicy.shouldAbortStep(ramp.expectedIndex, currentIndex, echo, ramp.systemIndex)) {
            // Cambio a mano durante la salita: si lascia il volume com'è.
            abortVolumeRamp(ramp)
            return
        }
        if (VolumeRampPolicy.reachedTarget(currentIndex, ramp.targetIndex, echo)) {
            // Già al target (il sistema o il Bluetooth ci sono arrivati): rampa
            // finita, atteso = target; un volume sopra si legge poi come
            // cambio a mano, o lo riabbassa «mantieni»/il tetto.
            volumeOverride = VolumeOverridePolicy.onApplied(volumeOverride)
            val armGuard = ramp.armGuardOnComplete
            cancelVolumeRamp()
            // Sorveglianza N° 11 a rampa finita, sul target raggiunto, con
            // eventuale nudge (Piano N° 43) prima della finestra; il
            // target non è stato applicato da questo passo, quindi senza
            // nudge lo valida la scadenza della finestra come già al target.
            if (armGuard) maybeNudgeThenArmGuard(ramp.targetIndex, noteAppliedOnSkip = false)
            return
        }
        val step = ramp.steps[ramp.nextStep]
        if (!music.applyVolumeIndex(step)) {
            // Passo rifiutato da Android: non è un cambio a mano, si riprova
            // al prossimo controllo o tentativo come un immediato fallito.
            stopVolumeRampForRetry(ramp)
            return
        }
        ramp.echoIndex = VolumeRampPolicy.echoAfterStep(ramp.expectedIndex, step)
        ramp.expectedIndex = step
        ramp.nextStep++
        volumeOverride = VolumeOverridePolicy.onRampStep(volumeOverride, step)
        if (ramp.nextStep >= ramp.steps.size) {
            val armGuard = ramp.armGuardOnComplete
            cancelVolumeRamp()
            if (armGuard) {
                // Ultimo passo diverso già inviato: niente ritocco, l'imposto N° 30 si registra subito.
                maybeNudgeThenArmGuard(ramp.targetIndex, noteAppliedOnSkip = true, allowNudge = false)
            } else {
                noteAppliedVolume(step, ramp.outputKey, ramp.connectionId)
            }
        } else {
            noteAppliedVolume(step, ramp.outputKey, ramp.connectionId)
            scheduler.postDelayed(VOLUME_RAMP_TOKEN, VolumeRampPolicy.STEP_DELAY_MS) { applyVolumeRampStep(ramp) }
        }
    }

    /**
     * Tocco dell'utente durante la salita: la ferma lasciando il volume dov'è, come un
     * cambio a mano ([VolumeOverrideState.userOverride]), senza ripresa
     * finché non cambiano connessione, uscita o target. Con «Mantieni» il
     * prossimo controllo reimpone comunque il volume, come per ogni cambio a
     * mano sotto «mantieni».
     */
    private fun abortVolumeRamp(ramp: VolumeRamp) {
        if (volumeRamp !== ramp) return
        cancelVolumeRamp()
        volumeOverride = volumeOverride.copy(userOverride = true)
        // Niente finestra di sorveglianza né nudge (Piano N° 43) dopo una
        // rampa interrotta (Piano N° 11): il volume è già stato conteso o
        // le guardie sono cadute.
        if (ramp.armGuardOnComplete) markVolumeGuarded(ramp.outputKey)
    }

    /**
     * Una guardia è caduta a salita in corso (chiamata, silenzio, domanda, altra uscita,
     * annullamento del tentativo): niente cambio a mano, il volume resta all'ultimo passo e la
     * salita aspetta ([VolumeOverridePolicy.onRampSuspended]) fino a `maybeResumeVolumeRamp` (nel servizio).
     */
    fun suspendVolumeRamp(ramp: VolumeRamp) {
        if (volumeRamp !== ramp) return
        cancelVolumeRamp()
        volumeOverride = VolumeOverridePolicy.onRampSuspended(volumeOverride, ramp.outputKey, ramp.connectionId, ramp.targetIndex, ramp.expectedIndex)
    }

    /**
     * Ferma la salita graduale senza segnarla come cambio a mano: passo
     * fallito o opt-in spento a rampa in corso
     * ([VolumeOverridePolicy.onRampRetryableStop]). L'indice atteso si
     * azzera, così il prossimo controllo o tentativo riapplica il target
     * (a passi con l'opt-in acceso, subito con l'opt-in spento) se
     * l'override lo prevede.
     */
    private fun stopVolumeRampForRetry(ramp: VolumeRamp) {
        if (volumeRamp !== ramp) return
        cancelVolumeRamp()
        volumeOverride = VolumeOverridePolicy.onRampRetryableStop(volumeOverride)
    }

    /** Cancella i passi programmati della salita graduale, senza toccare il volume. */
    fun cancelVolumeRamp(updateWake: Boolean = true) {
        volumeRamp = null
        scheduler.cancel(VOLUME_RAMP_TOKEN)
        if (updateWake && !destroyed) updateWakeLock()
    }

    companion object {
        /** Segna i passi della salita graduale del volume (Piano N° 28). */
        internal val VOLUME_RAMP_TOKEN = Any()
    }
}

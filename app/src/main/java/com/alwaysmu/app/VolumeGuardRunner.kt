package com.alwaysmu.app

/**
 * Cosa il servizio mette a disposizione di [VolumeGuardRunner] (Piano N° 69, passo 4): stato
 * del servizio, impostazioni per dispositivo, volume della sovrascrittura, l'applicazione del
 * volume (con le sue regole, che restano nel servizio) e le chiamate alla disconnessione e al
 * wake lock. Nei test è un finto.
 */
interface VolumeGuardHost {
    val activeKey: DeviceKey?
    val volumeConnectionId: Long
    val lastConnectedKey: DeviceKey?
    val destroyed: Boolean

    /** `prefs.enabled`. */
    val serviceEnabled: Boolean
    val askEpisode: AskEpisode
    val attemptInProgress: Boolean

    /** Volume letto prima della prima applicazione della connessione: diventa `systemIndex` della finestra. */
    val firstApplyFromIndex: Int?
    var connectVolumeAppliedId: Long?
    var volumeOverride: VolumeOverrideState

    /** `prefs.deviceProfilesRaw`. */
    var deviceProfilesRaw: String?

    fun effective(): EffectiveSettings
    fun effectiveFor(key: DeviceKey?): EffectiveSettings
    fun isQuietNow(): Boolean
    fun startDecision(now: Long, kind: OutputKind, key: DeviceKey?): OutputDecision
    fun refreshOutput()
    fun postCheck()
    fun applyVolumeWithOverride(percent: Int, enforce: Boolean, bypassSettle: Boolean, atConnect: Boolean, atStart: Boolean)
    fun noteAppliedVolume(index: Int, key: DeviceKey?, connectionId: Long)
    fun updateConnectionObserved(key: DeviceKey?, connectionId: Long, index: Int, now: Long)
    fun noteValidatedVolume(index: Int, key: DeviceKey?, connectionId: Long)
    fun updateWakeLock()
}

/** Applicazione del volume in attesa che l'uscita si stabilizzi (Piano N° 11). */
class PendingVolumeApply(val key: DeviceKey?, val connectionId: Long, val atConnect: Boolean = false, val atStart: Boolean = atConnect)

/**
 * Sorveglianza del volume dopo la connessione (Piano N° 11, [VolumeGuardPolicy]), tolta da
 * `MusicWatchdogService` (Piano N° 69, passo 4): codice spostato senza cambiare i corpi, senza
 * dipendenze Android (observer e broadcast sono in [VolumeGuardWatcher], dietro [VolumeObserver]).
 * Solo in memoria: finestra in corso con il suo [VolumeObserver] (acceso solo nella finestra),
 * applicazione in attesa che l'uscita si stabilizzi, connessione e dispositivo già sorvegliati
 * (una finestra per connessione) e cambio a mano che blocca le imposizioni successive per la
 * stessa connessione e target. Le chiavi (col nome) mai in registro, stato o log.
 */
class VolumeGuardRunner(
    private val music: VolumeHardware,
    private val clock: Clock,
    private val scheduler: Scheduler,
    private val volumeGuardWatcher: VolumeObserver,
    private val host: VolumeGuardHost,
) {

    var volumeGuard: VolumeGuardState? = null
        private set
    var guardedConnectionId: Long? = null
        private set
    var guardedKey: DeviceKey? = null
        private set
    var guardStoppedConnectionId: Long? = null
    var guardStoppedKey: DeviceKey? = null
    var guardStoppedTargetIndex: Int? = null
    var pendingVolumeApply: PendingVolumeApply? = null
        private set

    private val activeKey: DeviceKey? get() = host.activeKey
    private val volumeConnectionId: Long get() = host.volumeConnectionId
    private val lastConnectedKey: DeviceKey? get() = host.lastConnectedKey
    private val destroyed: Boolean get() = host.destroyed
    private val askEpisode: AskEpisode get() = host.askEpisode
    private val attemptInProgress: Boolean get() = host.attemptInProgress
    private val firstApplyFromIndex: Int? get() = host.firstApplyFromIndex
    private var connectVolumeAppliedId: Long?
        get() = host.connectVolumeAppliedId
        set(value) {
            host.connectVolumeAppliedId = value
        }
    private var volumeOverride: VolumeOverrideState
        get() = host.volumeOverride
        set(value) {
            host.volumeOverride = value
        }

    private fun matchesKey(a: DeviceKey?, b: DeviceKey?): Boolean = DeviceKeyMatch.same(a, b)
    private fun effective(): EffectiveSettings = host.effective()
    private fun effectiveFor(key: DeviceKey?): EffectiveSettings = host.effectiveFor(key)
    private fun isQuietNow(): Boolean = host.isQuietNow()
    private fun startDecision(now: Long, kind: OutputKind, key: DeviceKey?): OutputDecision =
        host.startDecision(now, kind, key)
    private fun refreshOutput() = host.refreshOutput()
    private fun postCheck() = host.postCheck()
    private fun noteAppliedVolume(index: Int, key: DeviceKey?, connectionId: Long) =
        host.noteAppliedVolume(index, key, connectionId)
    private fun updateWakeLock() = host.updateWakeLock()

    /** Prima applicazione da sorvegliare per [key] in questa connessione (solo uscite esterne). */
    fun isFirstVolumeGuard(key: DeviceKey?): Boolean =
        key != null && key.kind != DeviceKind.SPEAKER &&
            !(guardedConnectionId == volumeConnectionId && matchesKey(guardedKey, key))

    fun markVolumeGuarded(key: DeviceKey?) {
        guardedConnectionId = volumeConnectionId
        guardedKey = key
    }

    /**
     * Guardie della sorveglianza del volume (Piano N° 11), rilette all'apertura, a ogni
     * osservazione e all'applicazione rimandata: servizio attivo, mai in chiamata o
     * squillo, fuori dalle ore di silenzio (la pausa a tempo non conta: impostare il volume
     * non avvia musica) e nessuna domanda «chiedi alla connessione» in corso, stessa connessione e dispositivo, con
     * l'instradamento riletto ora (come le guardie della rampa N° 28: un cambio di
     * uscita senza evento non deve far reimporre il volume sull'uscita sbagliata),
     * uscita ammessa e dispositivo attivo ([OutputDecision.ALLOW]: mai DEVICE_OFF,
     * WAIT_FOR_OUTPUT o HOLD_AFTER_NOISY) e volume non fisso.
     */
    fun volumeGuardGuardsPass(key: DeviceKey?, connectionId: Long): Boolean {
        if (destroyed || !host.serviceEnabled) return false
        if (connectionId != volumeConnectionId) return false
        val kind = music.currentOutputKind()
        val freshKey = music.activeOutputKey(kind, lastConnectedKey)
        if (!matchesKey(key, freshKey)) return false
        if (music.isInCall() || music.isVolumeFixed() || isQuietNow()) return false
        val now = clock.elapsedRealtime()
        if (askEpisode.phase != AskPhase.NONE) return false
        return startDecision(now, kind, freshKey) == OutputDecision.ALLOW
    }

    /** Apre la finestra di sorveglianza se le guardie valgono, altrimenti la segna come fatta. */
    fun armOrMarkVolumeGuard(targetIndex: Int) {
        if (volumeGuardGuardsPass(activeKey, volumeConnectionId)) {
            startVolumeGuard(targetIndex)
        } else {
            // Es. «sempre» in chiamata o in silenzio: il volume si è applicato come
            // prima, ma nessuna finestra tardiva quando le guardie tornano.
            markVolumeGuarded(activeKey)
        }
    }

    /**
     * Applicazione rimandata a uscita stabilizzata (Piano N° 11): allo scadere
     * ricontrolla tutto da capo con le impostazioni fresche del dispositivo attivo;
     * se le guardie non valgono (chiamata, silenzio, pausa, domanda) nessun bypass:
     * un controllo normale decide come sempre.
     */
    fun schedulePendingVolumeApply(delayMs: Long, atConnect: Boolean = false) {
        val pending = PendingVolumeApply(activeKey, volumeConnectionId, atConnect, atConnect || attemptInProgress)
        pendingVolumeApply = pending
        scheduler.cancel(VOLUME_SETTLE_TOKEN)
        scheduler.postDelayed(VOLUME_SETTLE_TOKEN, delayMs) { onPendingVolumeApply(pending) }
        updateWakeLock()
    }

    /** Scadenza dell'attesa di stabilizzazione: ricontrollo completo, poi applicazione. */
    private fun onPendingVolumeApply(pending: PendingVolumeApply) {
        if (pendingVolumeApply !== pending) return
        pendingVolumeApply = null
        updateWakeLock()
        if (destroyed || !host.serviceEnabled) return
        refreshOutput()
        if (pending.connectionId != volumeConnectionId || !matchesKey(pending.key, activeKey)) return
        if (!volumeGuardGuardsPass(pending.key, pending.connectionId)) {
            postCheck()
            return
        }
        if (pending.atConnect) connectVolumeAppliedId = pending.connectionId
        val eff = effective()
        host.applyVolumeWithOverride(
            eff.volumePercent, eff.enforceVolume, bypassSettle = true, atConnect = pending.atConnect, atStart = pending.atStart,
        )
    }

    fun cancelPendingVolumeApply() {
        pendingVolumeApply = null
        scheduler.cancel(VOLUME_SETTLE_TOKEN)
    }

    /**
     * Apre la finestra di sorveglianza di 4 s (Piano N° 11): [VolumeGuardWatcher] (observer su
     * Settings.System, broadcast del volume e riletture) acceso solo ora e tolto a fine finestra.
     */
    fun startVolumeGuard(
        targetIndex: Int, intervenedIndex: Int? = null, rampTargetIndex: Int? = null, nudgeStepIndex: Int? = null,
    ) {
        finishVolumeGuard()
        // Sul punto di partenza della salita (Piano N° 28) la finestra della connessione non si consuma.
        if (rampTargetIndex == null) markVolumeGuarded(activeKey)
        val now = clock.elapsedRealtime()
        volumeGuard = if (intervenedIndex == null) {
            VolumeGuardPolicy.start(
                volumeConnectionId, activeKey, targetIndex, now, systemIndex = firstApplyFromIndex,
                rampTargetIndex = rampTargetIndex,
            )
        } else {
            // Intervento nel gap del ritocco (Piano N° 43): base sul passo,
            // fuori tolleranza cambio dell'utente già marcato.
            VolumeGuardPolicy.startAfterNudgeIntervention(
                volumeConnectionId, activeKey, targetIndex, requireNotNull(nudgeStepIndex), intervenedIndex, now,
                systemIndex = firstApplyFromIndex,
            )
        }
        volumeGuardWatcher.start(
            now + VolumeGuardPolicy.WINDOW_MS,
            onExact = { prev, new -> onVolumeGuardObserved(exact = prev to new) },
            onReading = { final -> onVolumeGuardReading(final) },
        )
        updateWakeLock()
    }

    /** Rilettura nella finestra; alla scadenza ultima lettura e chiusura. */
    private fun onVolumeGuardReading(final: Boolean) {
        if (volumeGuard == null) return
        onVolumeGuardObserved(final = final)
        if (final) finishVolumeGuard(expired = true)
    }

    /**
     * Un cambio di volume osservato nella finestra: guardie fresche e target
     * invariato, poi la classificazione pura ([VolumeGuardPolicy.onObserved]):
     * salto del sistema → reimposta il target (già col tetto N° 29, immediato,
     * mai a rampa); cambi dell'utente → si smette di imporre per questa
     * connessione e si osserva fino a fine finestra per l'eventuale salvataggio.
     * [exact] è un evento esatto del broadcast (prima, dopo), altrimenti si rilegge
     * il volume. Con [final] l'ultima lettura vale come a fine finestra.
     */
    private fun onVolumeGuardObserved(final: Boolean = false, exact: Pair<Int, Int>? = null) {
        val state = volumeGuard ?: return
        if (destroyed || !host.serviceEnabled) {
            finishVolumeGuard()
            return
        }
        if (!volumeGuardGuardsPass(state.outputKey, state.connectionId)) {
            // Chiamata, silenzio, pausa o domanda iniziati nella finestra: si
            // chiude senza contendere; l'eventuale cambio a mano già visto si
            // salva comunque se il profilo lo chiede.
            finishVolumeGuard()
            return
        }
        if (music.volumeIndexFor(effectiveFor(state.outputKey).volumePercent) != VolumeGuardPolicy.profileTargetIndex(state)) {
            // Target cambiato dall'utente nelle impostazioni: finestra chiusa
            // senza salvataggio, il nuovo volume lo applica il prossimo controllo.
            finishVolumeGuard(save = false)
            return
        }
        val now = if (final) state.endsAtMs else clock.elapsedRealtime()
        val decision = if (exact != null) {
            VolumeGuardPolicy.onExactChange(state, exact.first, exact.second, now)
        } else {
            VolumeGuardPolicy.onObserved(state, music.currentVolumeIndex(), now, final)
        }
        volumeGuard = decision.state
        // Ultimo osservato della connessione (Piano N° 30) dalle sole
        // osservazioni della sorveglianza: un salto del sistema resta il
        // target in attesa di riapplicazione, un passo dell'utente è suo.
        host.updateConnectionObserved(
            state.outputKey, state.connectionId, decision.state.lastObservedIndex, now,
        )
        when (decision.action) {
            VolumeGuardAction.IGNORE -> Unit
            VolumeGuardAction.REAPPLY -> {
                if (music.applyVolumeIndex(state.targetIndex)) {
                    volumeOverride = VolumeSequencePolicy.afterGuardReapply(volumeOverride, state)
                    noteAppliedVolume(state.targetIndex, state.outputKey, state.connectionId)
                } else {
                    // Reimpostazione rifiutata: finestra chiusa senza cambio a
                    // mano permanente, riprova il prossimo controllo.
                    volumeOverride = VolumeOverridePolicy.onRampRetryableStop(volumeOverride)
                    finishVolumeGuard(save = false)
                }
            }
            VolumeGuardAction.STOP_USER -> {
                guardStoppedConnectionId = state.connectionId
                guardStoppedKey = state.outputKey
                guardStoppedTargetIndex = VolumeGuardPolicy.profileTargetIndex(state)
                volumeOverride = volumeOverride.copy(userOverride = true)
            }
            VolumeGuardAction.EXPIRED -> finishVolumeGuard(expired = true)
        }
    }

    /**
     * Chiude la finestra di sorveglianza: observer tolto, riletture cancellate e,
     * con [save], eventuale salvataggio del volume cambiato a mano nel profilo.
     * Solo a scadenza naturale ([expired]) e senza cambio dell'utente il
     * target già presente viene validato come indice imposto per il Piano
     * N° 30; una chiusura anticipata (guardie cadute, cambio uscita,
     * «Ferma») non lo approva mai.
     */
    fun finishVolumeGuard(save: Boolean = true, expired: Boolean = false) {
        val state = volumeGuard
        volumeGuard = null
        volumeGuardWatcher.stop()
        updateWakeLock()
        if (expired && state != null && !state.userStopped && !state.stepChangeSeen &&
            state.lastObservedIndex == state.targetIndex
        ) {
            host.noteValidatedVolume(state.targetIndex, state.outputKey, state.connectionId)
        }
        if (state != null && save) maybeSaveManualVolume(state)
    }

    /**
     * «Salva il volume cambiato a mano» (Piano N° 11): solo se il profilo del
     * dispositivo ha l'opzione accesa ora e il cambio era a passi
     * ([VolumeGuardPolicy.shouldSave]); diventa il volume proprio del profilo,
     * il resto delle scelte intatto. Il blocco delle imposizioni si sposta sul
     * nuovo target (già col tetto), così l'arrotondamento percentuale non fa
     * riaggiustare il volume appena scelto dall'utente.
     */
    private fun maybeSaveManualVolume(state: VolumeGuardState) {
        val key = state.outputKey ?: return
        if (key.kind == DeviceKind.SPEAKER) return
        val book = DeviceProfileCodec.parse(host.deviceProfilesRaw)
        val profile = DeviceProfiles.find(book, key) ?: return
        if (!VolumeGuardPolicy.shouldSave(state, profile.saveManualVolume)) return
        val percent = VolumeMath.percentFor(state.lastObservedIndex, music.maxVolumeIndex())
        if (profile.volumePercent != percent) {
            host.deviceProfilesRaw = DeviceProfileCodec.write(
                DeviceProfiles.put(book, profile.copy(volumePercent = percent)),
            )
        }
        val newTarget = music.volumeIndexFor(effectiveFor(key).volumePercent)
        guardStoppedConnectionId = state.connectionId
        guardStoppedKey = key
        guardStoppedTargetIndex = newTarget
        volumeOverride = volumeOverride.copy(
            targetIndex = newTarget,
            expectedIndex = state.lastObservedIndex,
            userOverride = true,
        )
    }

    companion object {
        /** Segna l'applicazione del volume rimandata a uscita stabilizzata (Piano N° 11). */
        internal val VOLUME_SETTLE_TOKEN = Any()
    }
}

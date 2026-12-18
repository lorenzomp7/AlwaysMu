package com.alwaysmu.app

/**
 * Cosa il servizio mette a disposizione di [VolumeNudgeRunner] (Piano N° 69, passo 5): stato
 * del servizio, impostazioni per dispositivo, volume della sovrascrittura, registro e wake
 * lock. Nei test è un finto.
 */
interface VolumeNudgeHost {
    val activeKey: DeviceKey?
    val volumeConnectionId: Long
    val lastConnectedKey: DeviceKey?
    val destroyed: Boolean

    /** `prefs.enabled`. */
    val serviceEnabled: Boolean
    var volumeOverride: VolumeOverrideState

    fun effectiveFor(key: DeviceKey?): EffectiveSettings
    fun noteAppliedVolume(index: Int, key: DeviceKey?, connectionId: Long)
    fun log(type: LogType, detail: String, value: Long)
    fun flushLog()
    fun updateWakeLock()
}

/**
 * Ri-sincronizzazione del volume in corso (Piano N° 43,
 * [VolumeNudgePolicy]), solo in memoria: passo già applicato
 * ([stepIndex]), ripristino al target programmato dopo
 * [VolumeNudgePolicy.STEP_GAP_MS] con [VolumeNudgeRunner.VOLUME_NUDGE_TOKEN]. Chiave,
 * connessione e target sono quelli della prima applicazione: mai un
 * ripiego su chiave o connessione fresche. La chiave (col nome) mai
 * in registro, stato o log. Pubblica nel package (non più privata del servizio) perché
 * la leggono [VolumeNudgeRunner] e [VolumeDirector].
 */
class PendingVolumeNudge(
    val key: DeviceKey,
    val connectionId: Long,
    val targetIndex: Int,
    val stepIndex: Int,
)

/**
 * Ri-sincronizzazione del volume (Piano N° 43), tolta da `MusicWatchdogService` (Piano N° 69,
 * passo 5): codice spostato senza cambiare i corpi, senza dipendenze Android. Il passo, il
 * ripristino a +[VolumeNudgePolicy.STEP_GAP_MS], la cancellazione e la sua risoluzione al ritorno
 * del dispositivo; la sorveglianza (finestra, blocco) è di [VolumeGuardRunner].
 */
class VolumeNudgeRunner(
    private val music: VolumeHardware,
    private val scheduler: Scheduler,
    private val volumeGuardRunner: VolumeGuardRunner,
    private val host: VolumeNudgeHost,
) {

    var pendingVolumeNudge: PendingVolumeNudge? = null
        private set

    /**
     * Cancellazione della ri-sincronizzazione rimandata (Piano N° 43):
     * il pending è stato annullato mentre l'uscita attiva non era il suo
     * dispositivo (lampo, instradamento sull'uscita di ripiego), quindi
     * il volume letto allora era quello del ripiego e non ha deciso
     * nulla sull'atteso. Al ritorno del dispositivo
     * ([resolveCancelledVolumeNudgeOnReturn]) si rilegge il suo volume:
     * ancora al passo atteso azzerato e target riapplicabile, diverso
     * intervento e atteso resta. Nessun timer e nessun wake lock: lo
     * risolve il refresh del ritorno o la prima applicazione/tetto su
     * quel dispositivo; una nuova connessione lo scarta. Il setter è pubblico:
     * `openConnectGrace` del servizio lo azzera.
     */
    var cancelledVolumeNudgeAwaitingReturn: PendingVolumeNudge? = null

    private val activeKey: DeviceKey? get() = host.activeKey
    private val volumeConnectionId: Long get() = host.volumeConnectionId
    private val lastConnectedKey: DeviceKey? get() = host.lastConnectedKey
    private val destroyed: Boolean get() = host.destroyed
    private var volumeOverride: VolumeOverrideState
        get() = host.volumeOverride
        set(value) {
            host.volumeOverride = value
        }

    private fun matchesKey(a: DeviceKey?, b: DeviceKey?): Boolean = DeviceKeyMatch.same(a, b)
    private fun effectiveFor(key: DeviceKey?): EffectiveSettings = host.effectiveFor(key)
    private fun noteAppliedVolume(index: Int, key: DeviceKey?, connectionId: Long) =
        host.noteAppliedVolume(index, key, connectionId)
    private fun log(type: LogType, detail: String, value: Long) = host.log(type, detail, value)
    private fun flushLog() = host.flushLog()
    private fun updateWakeLock() = host.updateWakeLock()

    /**
     * Finestra dopo un intervento nel gap della ri-sincronizzazione
     * (Piano N° 43): base sul passo e, fuori tolleranza, cambio
     * dell'utente già marcato ([VolumeGuardPolicy.startAfterNudgeIntervention]),
     * così un passo a mano a target − 2 o i passi fino a target + 2 nel
     * gap non si riclassificano come salto del sistema da reimporre
     * (REAPPLY). Fuori tolleranza si bloccano anche le imposizioni
     * successive per la stessa connessione, dispositivo e target, come
     * dopo uno STOP_USER nella finestra (anche con «sempre»); il blocco
     * vale pure se le guardie cadono proprio ora e la finestra non si
     * apre. Entro la tolleranza nessun blocco: classifica la finestra
     * dalla base sul passo.
     */
    private fun armOrMarkVolumeGuardAfterNudgeIntervention(
        pending: PendingVolumeNudge,
        intervenedIndex: Int,
    ) {
        markVolumeNudgeInterventionBlock(pending, intervenedIndex)
        if (volumeGuardRunner.volumeGuardGuardsPass(pending.key, pending.connectionId)) {
            volumeGuardRunner.startVolumeGuard(pending.targetIndex, intervenedIndex, nudgeStepIndex = pending.stepIndex)
        } else {
            volumeGuardRunner.markVolumeGuarded(pending.key)
        }
    }

    /**
     * Blocco dopo un intervento nel gap fuori tolleranza (Piano N° 43,
     * [VolumeNudgePolicy.interventionBlocksApply]): imposizioni bloccate
     * per la stessa connessione, dispositivo e target come dopo uno
     * STOP_USER nella finestra, anche con «sempre», e `userOverride`
     * marcato sullo stesso ambito. Vale in ogni percorso in cui
     * l'intervento si legge sul dispositivo del pending: finestra
     * specifica ([armOrMarkVolumeGuardAfterNudgeIntervention]), uscita
     * anticipata del ripristino con guardie cadute o opt-in spento
     * ([onVolumeNudgeRestore]), cancellazione immediata sul dispositivo
     * del pending ([cancelVolumeNudge]: lampo, routing, «Ferma») e
     * risoluzione della cancellazione rimandata al suo ritorno
     * ([resolveCancelledVolumeNudgeOnReturn]), dove la finestra non si
     * apre ma il blocco dichiarato deve valere lo stesso: senza,
     * l'atteso da solo non ferma «sempre», che nel piano
     * ignora l'atteso e reimporrebbe il target sopra l'intervento.
     * Chiamata subito dopo
     * [VolumeOverridePolicy.afterCancelledNudgeReturn], così l'ambito
     * del pending è già ripristinato e `userOverride` si marca su
     * quello. Entro tolleranza nessun blocco.
     */
    private fun markVolumeNudgeInterventionBlock(
        pending: PendingVolumeNudge,
        intervenedIndex: Int,
    ) {
        if (!VolumeNudgePolicy.interventionBlocksApply(intervenedIndex, pending.targetIndex)) {
            return
        }
        volumeGuardRunner.guardStoppedConnectionId = pending.connectionId
        volumeGuardRunner.guardStoppedKey = pending.key
        volumeGuardRunner.guardStoppedTargetIndex = pending.targetIndex
        if (matchesKey(volumeOverride.outputKey, pending.key) &&
            volumeOverride.connectionId == pending.connectionId &&
            volumeOverride.targetIndex == pending.targetIndex
        ) {
            volumeOverride = volumeOverride.copy(userOverride = true)
        }
    }

    /**
     * Prima applicazione della connessione (Piano N° 11) con eventuale ri-sincronizzazione
     * (Piano N° 43): unico punto da cui il ritocco può partire, solo con il volume già uguale
     * al target (applicazione già al target o rampa arrivata da sola, [allowNudge] true);
     * mai dopo un valore diverso già inviato, da riapplicazioni, dal tetto, con override
     * rispettato o con applicazione rifiutata.
     *
     * Senza ritocco ([VolumeNudgePolicy.decide]) il flusso è quello di prima: con
     * [noteAppliedOnSkip] l'indice imposto si registra ora e la finestra si apre o si segna
     * fatta. Col ritocco: guardie fresche, opt-in riletto dal profilo e target invariato,
     * poi il passo di [VolumeMath.nudgeSteps] (target − 1, o 1 con target 0) solo se il
     * volume è ancora il target. Passo rifiutato: riga `VOL NUDGE_FAILED`, sorveglianza
     * normale, nessun secondo tentativo. Nel gap l'atteso dell'override è il passo, l'imposto
     * N° 30 non si registra e ultimo osservato e snapshot non lo vedono mai; la finestra si
     * apre solo dopo il ripristino ([onVolumeNudgeRestore]).
     */
    fun maybeNudgeThenArmGuard(
        targetIndex: Int,
        noteAppliedOnSkip: Boolean,
        allowNudge: Boolean = true,
    ) {
        val key = activeKey
        val connectionId = volumeConnectionId
        val decision = if (allowNudge && key != null) {
            VolumeNudgePolicy.decide(
                kind = key.kind,
                optIn = effectiveFor(key).volumeNudge,
                fixedVolume = music.isVolumeFixed(), currentIndex = music.currentVolumeIndex(),
                targetIndex = targetIndex,
                maxIndex = music.maxVolumeIndex(),
            )
        } else {
            null
        }
        if (key == null || decision !is VolumeNudgeDecision.Nudge) {
            // Percorso senza nudge (skip non registrato): come prima.
            if (noteAppliedOnSkip) noteAppliedVolume(targetIndex, key, connectionId)
            volumeGuardRunner.armOrMarkVolumeGuard(targetIndex)
            return
        }
        // Guardie fresche prima del passo: le stesse della
        // sorveglianza, opt-in riletto dal profilo e target invariato
        // (indice della percentuale effettiva, già col tetto).
        if (!volumeGuardRunner.volumeGuardGuardsPass(key, connectionId)) {
            if (noteAppliedOnSkip) noteAppliedVolume(targetIndex, key, connectionId)
            volumeGuardRunner.markVolumeGuarded(key)
            return
        }
        val eff = effectiveFor(key)
        if (!eff.volumeNudge || music.volumeIndexFor(eff.volumePercent) != targetIndex) {
            if (noteAppliedOnSkip) noteAppliedVolume(targetIndex, key, connectionId)
            volumeGuardRunner.armOrMarkVolumeGuard(targetIndex)
            return
        }
        if (music.currentVolumeIndex() != targetIndex) {
            // Non siamo al target: niente passo alla cieca, si arma la
            // sorveglianza normale che classifica il valore com'è.
            volumeGuardRunner.armOrMarkVolumeGuard(targetIndex)
            return
        }
        if (!music.applyVolumeIndex(decision.stepIndex)) {
            // Passo rifiutato: al massimo una riga per connessione,
            // nessun ripiego, sorveglianza normale sul target.
            log(LogType.VOLUME, detail = "NUDGE_FAILED", value = targetIndex.toLong())
            flushLog()
            volumeGuardRunner.armOrMarkVolumeGuard(targetIndex)
            return
        }
        val pending = PendingVolumeNudge(key, connectionId, targetIndex, decision.stepIndex)
        pendingVolumeNudge = pending
        // Un nuovo nudge sostituisce un'eventuale cancellazione rimandata
        // precedente: l'atteso lo governa questo pending.
        cancelledVolumeNudgeAwaitingReturn = null
        // Indice atteso sincronizzato col passo, come un passo
        // riuscito della rampa: il gap non è un cambio a mano.
        volumeOverride = VolumeOverridePolicy.onRampStep(volumeOverride, decision.stepIndex)
        scheduler.postDelayed(VOLUME_NUDGE_TOKEN, VolumeNudgePolicy.STEP_GAP_MS) { onVolumeNudgeRestore(pending) }
        // Wake lock tenuto finché il pending è vivo: il ripristino a
        // +100 ms deve scattare anche a schermo spento.
        updateWakeLock()
    }

    /**
     * Ripristino dopo il passo (Piano N° 43), a +[VolumeNudgePolicy.STEP_GAP_MS]:
     * guardie fresche ([VolumeGuardRunner.volumeGuardGuardsPass]), opt-in riletto dal
     * profilo e target invariato prima del passo su, come prima del passo
     * giù. Se una guardia è caduta, l'opt-in si è spento o il target è
     * cambiato non si forza nulla e la finestra non si apre: sul
     * dispositivo del pending, se il volume è ancora al passo
     * l'atteso si azzera senza cambio a mano permanente, così il prossimo
     * controllo riapplica il target; se invece è intervenuto fuori
     * tolleranza (target − 2, target + 2) si imposta comunque il blocco
     * dell'intervento ([markVolumeNudgeInterventionBlock]:
     * `guardStopped` e `userOverride` sullo stesso ambito), così
     * «sempre» non reimpone il target sopra la scelta a mano quando le
     * guardie tornano. Se l'uscita attiva non è il dispositivo del
     * pending la lettura è quella del ripiego e non decide: decisione
     * rimandata al ritorno ([cancelledVolumeNudgeAwaitingReturn]). La
     * prima sorveglianza della connessione si segna fatta (niente
     * finestra sul passo, che si leggerebbe come passo
     * dell'utente). Se il volume
     * non è più il passo, qualcuno o qualcosa è intervenuto
     * ([VolumeNudgeRestoreDecision.ABORT_INTERVENED]): non si forza e si
     * arma la finestra specifica con base sul passo
     * ([armOrMarkVolumeGuardAfterNudgeIntervention]), così un passo a
     * mano a target − 2 o i passi fino a target + 2 nel gap non si
     * riclassificano come salto del sistema da reimporre. Ripristino
     * rifiutato: un solo retry immediato, poi si
     * lascia il passo con atteso azzerato e nessun `userOverride`
     * permanente ([VolumeOverridePolicy.onRampRetryableStop]), riga
     * `VOL NUDGE_FAILED` e nessuna finestra. Ripristino riuscito: atteso
     * e indice imposto al target solo ora, riga `VOL NUDGE`, poi la
     * finestra di sorveglianza con passo visto pulito.
     */
    private fun onVolumeNudgeRestore(pending: PendingVolumeNudge) {
        if (pendingVolumeNudge !== pending) return
        pendingVolumeNudge = null
        scheduler.cancel(VOLUME_NUDGE_TOKEN)
        if (destroyed) return
        val eff = effectiveFor(pending.key)
        if (!host.serviceEnabled ||
            !volumeGuardRunner.volumeGuardGuardsPass(pending.key, pending.connectionId) ||
            !eff.volumeNudge ||
            music.volumeIndexFor(eff.volumePercent) != pending.targetIndex
        ) {
            // Uscita anticipata: niente forzatura e niente finestra, ma
            // la decisione sull'atteso e il blocco dell'intervento fuori
            // tolleranza valgono come nel percorso normale, letti sul
            // dispositivo del pending; se l'attivo è un'altra uscita la
            // lettura è del ripiego e la decisione si rimanda al ritorno.
            val freshKey = music.activeOutputKey(music.currentOutputKind(), lastConnectedKey)
            if (pending.connectionId == volumeConnectionId &&
                matchesKey(pending.key, freshKey)
            ) {
                val currentIndex = music.currentVolumeIndex()
                volumeOverride = VolumeOverridePolicy.afterCancelledNudgeReturn(
                    pending.key, pending.connectionId, pending.targetIndex, pending.stepIndex, currentIndex,
                )
                markVolumeNudgeInterventionBlock(pending, currentIndex)
            } else if (pending.connectionId == volumeConnectionId) {
                cancelledVolumeNudgeAwaitingReturn = pending
            }
            if (pending.connectionId == volumeConnectionId) volumeGuardRunner.markVolumeGuarded(pending.key)
            updateWakeLock()
            return
        }
        val currentIndex = music.currentVolumeIndex()
        when (VolumeNudgePolicy.restoreDecision(currentIndex, pending.stepIndex)) {
            VolumeNudgeRestoreDecision.ABORT_INTERVENED -> {
                armOrMarkVolumeGuardAfterNudgeIntervention(pending, currentIndex)
            }
            VolumeNudgeRestoreDecision.RESTORE -> {
                if (music.applyVolumeIndex(pending.targetIndex) ||
                    music.applyVolumeIndex(pending.targetIndex)
                ) {
                    volumeOverride = VolumeOverridePolicy.onRampStep(
                        volumeOverride, pending.targetIndex,
                    )
                    noteAppliedVolume(pending.targetIndex, pending.key, pending.connectionId)
                    log(LogType.VOLUME, detail = "NUDGE", value = pending.targetIndex.toLong())
                    flushLog()
                    volumeGuardRunner.armOrMarkVolumeGuard(pending.targetIndex)
                } else {
                    volumeOverride = VolumeOverridePolicy.onRampRetryableStop(volumeOverride)
                    log(
                        LogType.VOLUME,
                        detail = "NUDGE_FAILED",
                        value = pending.targetIndex.toLong(),
                    )
                    flushLog()
                    volumeGuardRunner.markVolumeGuarded(pending.key)
                }
            }
        }
        updateWakeLock()
    }

    /**
     * Annulla la ri-sincronizzazione in corso (Piano N° 43): «Ferma»,
     * distruzione, cambio di uscita o connessione in [refreshOutput],
     * nuova finestra di connessione e nuovo tentativo o controllo che
     * riapplica con ambito diverso. Mai un ripiego su chiave o
     * connessione fresche: il pending porta le sue e muore con loro. La
     * prima sorveglianza di quella connessione si segna fatta, così un
     * ritorno sullo stesso dispositivo senza nuova connessione non fa un
     * secondo nudge (al massimo uno per connessione).
     *
     * La decisione sull'atteso ([VolumeNudgePolicy.cancelDecision]) si
     * prende solo sul volume del dispositivo del pending: se è quello
     * attivo e il volume è ancora al passo, l'atteso
     * si azzera senza cambio a mano permanente
     * ([VolumeOverridePolicy.afterCancelledNudgeReturn]): altrimenti, con
     * «solo all'avvio», atteso e corrente al passo si confermerebbero
     * a vicenda e il target non si riapplicherebbe mai più sullo stesso
     * ambito (lampo senza nuova connessione, instradamento che torna
     * sullo stesso dispositivo, «Ferma» poi «Avvia»). Se lì il volume non
     * è più il passo qualcuno è intervenuto nel gap e l'atteso resta,
     * così il piano lo legge come cambio a mano; fuori tolleranza
     * (target − 2, target + 2) si imposta subito dopo anche il blocco
     * dell'intervento ([markVolumeNudgeInterventionBlock], ambito già
     * ripristinato), così «sempre» non reimpone il target sopra la
     * scelta a mano. Entro tolleranza nessun blocco: ancora al passo
     * il target resta riapplicabile. Se invece l'uscita
     * attiva non è il dispositivo del pending (lampo o instradamento sul
     * ripiego) il volume letto è quello del ripiego e non decide nulla:
     * la decisione si rimanda al ritorno del dispositivo
     * ([cancelledVolumeNudgeAwaitingReturn],
     * [resolveCancelledVolumeNudgeOnReturn]), senza condizionare
     * l'azzeramento alla lettura corrente. La marcatura resta in ogni
     * caso, quindi niente secondo nudge: il prossimo controllo riapplica
     * solo il target. Stato e snapshot del Piano N° 30 non si toccano:
     * il passo non diventa ultimo osservato né imposto.
     */
    fun cancelVolumeNudge(updateWake: Boolean = true) {
        val pending = pendingVolumeNudge ?: return
        pendingVolumeNudge = null
        scheduler.cancel(VOLUME_NUDGE_TOKEN)
        val freshKey = music.activeOutputKey(music.currentOutputKind(), lastConnectedKey)
        val activeIsPending = matchesKey(pending.key, freshKey)
        val currentIndex = if (activeIsPending) music.currentVolumeIndex() else null
        when (
            VolumeNudgePolicy.cancelDecision(
                activeIsPendingDevice = activeIsPending,
                currentIndex = currentIndex,
                stepIndex = pending.stepIndex,
            )
        ) {
            VolumeNudgeCancelDecision.CLEAR_EXPECTED,
            VolumeNudgeCancelDecision.KEEP_EXPECTED,
            -> {
                val cancelledIndex = checkNotNull(currentIndex)
                volumeOverride = VolumeOverridePolicy.afterCancelledNudgeReturn(
                    pending.key, pending.connectionId, pending.targetIndex, pending.stepIndex,
                    cancelledIndex,
                )
                // Intervento fuori tolleranza nel gap: blocco anche
                // alla cancellazione immediata (lampo, routing,
                // «Ferma»), ambito già ripristinato qui sopra, così
                // «sempre» non reimpone sopra la scelta a mano.
                markVolumeNudgeInterventionBlock(pending, cancelledIndex)
            }
            VolumeNudgeCancelDecision.DEFER_UNTIL_RETURN -> {
                if (pending.connectionId == volumeConnectionId) {
                    cancelledVolumeNudgeAwaitingReturn = pending
                }
            }
        }
        if (pending.connectionId == volumeConnectionId) volumeGuardRunner.markVolumeGuarded(pending.key)
        if (updateWake) updateWakeLock()
    }

    /**
     * Risolve una cancellazione rimandata (Piano N° 43) quando il suo
     * dispositivo è di nuovo quello attivo nella stessa connessione:
     * rilegge il suo volume e decide l'atteso come alla cancellazione
     * ([VolumeOverridePolicy.afterCancelledNudgeReturn]) — ancora
     * al passo atteso azzerato e target riapplicabile dal prossimo
     * controllo o tentativo sullo stesso ambito, diverso intervento
     * precedente allo scollegamento e atteso resta il passo, così il
     * piano lo legge come cambio a mano anche se un controllo sul ripiego
     * ha sovrascritto lo stato nel frattempo; fuori tolleranza
     * (target − 2, target + 2) si imposta subito dopo anche il blocco
     * dell'intervento ([markVolumeNudgeInterventionBlock], ambito già
     * ripristinato), così «sempre» non reimpone il target sopra la
     * scelta a mano. Entro tolleranza nessun blocco: ancora al passo
     * il target resta riapplicabile, senza secondo nudge. La prima
     * sorveglianza si segna di nuovo fatta per questo dispositivo: niente secondo nudge
     * nella stessa connessione anche se la marcatura è stata sovrascritta
     * da un altro dispositivo nel frattempo. Chiamata dal refresh del
     * ritorno e, come rete di sicurezza, prima di applicazione e tetto;
     * con un'altra uscita attiva o una connessione diversa non decide
     * nulla (connessione diversa: rimando scartato). Stato e snapshot
     * del Piano N° 30 non si toccano.
     */
    fun resolveCancelledVolumeNudgeOnReturn() {
        val deferred = cancelledVolumeNudgeAwaitingReturn ?: return
        if (deferred.connectionId != volumeConnectionId) {
            cancelledVolumeNudgeAwaitingReturn = null
            return
        }
        if (!matchesKey(deferred.key, activeKey)) return
        // Anche l'instradamento riletto ora deve essere il suo: con
        // l'attivo in cache stantio la lettura sarebbe del ripiego.
        val freshKey = music.activeOutputKey(music.currentOutputKind(), lastConnectedKey)
        if (!matchesKey(deferred.key, freshKey)) return
        cancelledVolumeNudgeAwaitingReturn = null
        volumeGuardRunner.markVolumeGuarded(deferred.key)
        val currentIndex = music.currentVolumeIndex()
        volumeOverride = VolumeOverridePolicy.afterCancelledNudgeReturn(
            deferred.key, deferred.connectionId, deferred.targetIndex, deferred.stepIndex,
            currentIndex,
        )
        // Intervento fuori tolleranza prima dello scollegamento:
        // blocco anche alla risoluzione rimandata, ambito già
        // ripristinato qui sopra, così «sempre» non reimpone sopra
        // la scelta a mano.
        markVolumeNudgeInterventionBlock(deferred, currentIndex)
    }

    companion object {
        /** Segna il ripristino della ri-sincronizzazione del volume (Piano N° 43). */
        internal val VOLUME_NUDGE_TOKEN = Any()
    }
}

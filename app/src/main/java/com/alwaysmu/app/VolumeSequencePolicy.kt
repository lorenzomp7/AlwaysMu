package com.alwaysmu.app

/**
 * Sequenza del volume alla connessione (Piano N° 11), funzioni pure e testate: quando
 * impostare il volume del profilo dopo che l'uscita si è stabilizzata, e come si combina con
 * la salita graduale (Piano N° 28), il tetto (Piano N° 29) e la sorveglianza
 * ([VolumeGuardPolicy]). Le chiamate Android stanno nel servizio.
 */
object VolumeSequencePolicy {

    /** Margine oltre la finestra di tolleranza entro cui l'applicazione alla connessione vale ancora. */
    const val CONNECT_LATE_MARGIN_MS = 2_000L

    /**
     * Dopo quanto impostare il volume alla connessione, o null se non va fatto: solo alla prima
     * applicazione della connessione ([firstGuard]), senza un'applicazione, una finestra o un
     * ritocco già in corso ([busy]), con le guardie che valgono ([guardsPass]: mai in chiamata,
     * con il dispositivo disattivato, nella fascia di silenzio o con «chiedi alla connessione» in
     * attesa) ed entro max([graceMs], [VolumeGuardPolicy.SETTLE_MS]) + [CONNECT_LATE_MARGIN_MS]
     * dalla connessione ([connectedAtMs], 0 = nessuna nota). Il ritardo è l'attesa di
     * stabilizzazione dell'uscita ([VolumeGuardPolicy.SETTLE_MS]) meno quanto è già passato.
     */
    fun connectApplyDelayMs(
        firstGuard: Boolean,
        busy: Boolean,
        guardsPass: Boolean,
        connectedAtMs: Long,
        nowMs: Long,
        graceMs: Long,
    ): Long? {
        if (!firstGuard || busy || !guardsPass || connectedAtMs <= 0L) return null
        val elapsed = nowMs - connectedAtMs
        if (elapsed < 0L) return null
        val limit = maxOf(graceMs, VolumeGuardPolicy.SETTLE_MS) + CONNECT_LATE_MARGIN_MS
        if (elapsed > limit) return null
        return maxOf(0L, VolumeGuardPolicy.SETTLE_MS - elapsed)
    }

    /**
     * La musica è partita ([attemptInProgress]: l'ha vista suonare il tentativo, [playingSeen];
     * altrimenti suona ora, [playingNow]): da qui la salita graduale può salire; prima si tiene al
     * punto di partenza (target − 2, [VolumeRampPolicy.rampStart]).
     */
    fun musicStarted(attemptInProgress: Boolean, playingSeen: Boolean, playingNow: Boolean): Boolean =
        if (attemptInProgress) playingSeen else playingNow

    /**
     * Tempo dall'ancora della salita in attesa, per [VolumeRampPolicy.resumesPendingRamp]: la più
     * recente tra la fine del tentativo ([attemptEndedAtMs]) e il punto di partenza messo alla
     * connessione ([connectPreStartAtMs], età 0: nessun limite); 0 = mai. Salita sospesa da una
     * guardia ([suspended]): età 0, riprende quando le guardie tornano, senza limite di tempo.
     * Null se nessuna delle due c'è.
     */
    fun rampAnchorAgeMs(
        attemptEndedAtMs: Long, connectPreStartAtMs: Long, nowMs: Long, suspended: Boolean = false,
    ): Long? = when {
        suspended -> 0L
        // Ancora della connessione: la salita riprende quando parte la musica, senza limite
        // di tempo (resta lo stesso ambito di uscita e connessione, controllato dal servizio).
        connectPreStartAtMs > 0L && connectPreStartAtMs >= attemptEndedAtMs -> 0L
        attemptEndedAtMs > 0L -> nowMs - attemptEndedAtMs
        else -> null
    }

    /** L'applicazione alla connessione va (ri)pianificata finché non è partita davvero per questa connessione. */
    fun connectApplyPending(appliedConnectionId: Long?, connectionId: Long): Boolean =
        appliedConnectionId != connectionId

    /**
     * Il tetto al volume (Piano N° 29) può abbassare ora: solo se il dispositivo lo prevede
     * ([capsVolume]), mai nella finestra di sorveglianza ([guardActive]), nel gap del ritocco
     * dello stesso ambito ([nudgeSameScope]) né mentre i passi della salita graduale girano
     * ([rampActive]); durante l'attesa della salita agisce come prima.
     */
    fun capAllowed(guardActive: Boolean, nudgeSameScope: Boolean, capsVolume: Boolean, rampActive: Boolean = false): Boolean =
        capsVolume && !guardActive && !nudgeSameScope && !rampActive

    /**
     * La finestra di sorveglianza aperta governa questa applicazione ([windowTargetIndex] la sua
     * base): la normale se il target è lo stesso; quella sul punto di partenza ([rampTargetIndex]
     * non null) solo per il suo target e a musica ferma, quando parte la musica cede alla salita.
     */
    fun windowGoverns(windowTargetIndex: Int, rampTargetIndex: Int?, targetIndex: Int, musicStarted: Boolean): Boolean =
        if (rampTargetIndex == null) windowTargetIndex == targetIndex else rampTargetIndex == targetIndex && !musicStarted

    /**
     * Stato dopo una reimpostazione della finestra: sul punto di partenza la salita resta in
     * attesa su quel volume, altrimenti è un'applicazione del target ([VolumeOverridePolicy.onApplied]).
     */
    fun afterGuardReapply(override: VolumeOverrideState, guard: VolumeGuardState): VolumeOverrideState =
        if (guard.rampTargetIndex != null) {
            VolumeOverridePolicy.onRampPreStart(override, guard.targetIndex)
        } else {
            VolumeOverridePolicy.onApplied(override)
        }

    /** La salita in attesa può riprendere: musica che suona, mai in chiamata né nelle ore di silenzio; la pausa a tempo non conta. */
    fun rampResumeAllowed(playing: Boolean, inCall: Boolean, quiet: Boolean): Boolean = playing && !inCall && !quiet

    /** I passi della salita in corso governano già questa applicazione: stessa uscita (anche rinominata), connessione e target. */
    fun rampGoverns(
        rampKey: DeviceKey?, rampConnectionId: Long, rampTargetIndex: Int,
        key: DeviceKey?, connectionId: Long, targetIndex: Int,
    ): Boolean = rampConnectionId == connectionId && rampTargetIndex == targetIndex && rampKey != null && key != null &&
        (rampKey == key || (rampKey.kind == key.kind && rampKey.addr.isNotEmpty() && rampKey.addr == key.addr))
}

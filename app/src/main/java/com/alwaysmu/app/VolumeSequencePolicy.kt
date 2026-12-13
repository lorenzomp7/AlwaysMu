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
     * La salita graduale si tiene al punto di partenza (target − 2) invece di partire: durante
     * un tentativo che non ha ancora visto suonare la musica ([VolumeRampPolicy.holdsRamp]) e
     * alla connessione ([atConnect]) con la musica ancora ferma ([playingNow] falso) e nessun
     * tentativo: la salita parte quando la musica parte.
     */
    fun holdsRamp(
        attemptInProgress: Boolean,
        playingSeen: Boolean,
        atConnect: Boolean,
        playingNow: Boolean,
    ): Boolean =
        if (attemptInProgress) VolumeRampPolicy.holdsRamp(true, playingSeen) else atConnect && !playingNow

    /**
     * Tempo dall'ancora della salita in attesa, per [VolumeRampPolicy.resumesPendingRamp]: la più
     * recente tra la fine del tentativo ([attemptEndedAtMs]) e il punto di partenza messo alla
     * connessione ([connectPreStartAtMs], età 0: nessun limite); 0 = mai. Null se nessuna delle due c'è.
     */
    fun rampAnchorAgeMs(attemptEndedAtMs: Long, connectPreStartAtMs: Long, nowMs: Long): Long? = when {
        // Ancora della connessione: la salita riprende quando parte la musica, senza limite
        // di tempo (resta lo stesso ambito di uscita e connessione, controllato dal servizio).
        connectPreStartAtMs > 0L && connectPreStartAtMs >= attemptEndedAtMs -> 0L
        attemptEndedAtMs > 0L -> nowMs - attemptEndedAtMs
        else -> null
    }

    /** Alla connessione con la musica ferma il punto di partenza vale anche in pausa a tempo (il volume non avvia musica). */
    fun rampIgnoresSnooze(atConnect: Boolean, playingNow: Boolean): Boolean = atConnect && !playingNow

    /** L'applicazione alla connessione va (ri)pianificata finché non è partita davvero per questa connessione. */
    fun connectApplyPending(appliedConnectionId: Long?, connectionId: Long): Boolean =
        appliedConnectionId != connectionId

    /**
     * Il tetto al volume (Piano N° 29) può abbassare ora: solo se il dispositivo lo prevede
     * ([capsVolume]), mai nella finestra di sorveglianza ([guardActive]) né nel gap del ritocco
     * dello stesso ambito ([nudgeSameScope]).
     */
    fun capAllowed(guardActive: Boolean, nudgeSameScope: Boolean, capsVolume: Boolean): Boolean =
        capsVolume && !guardActive && !nudgeSameScope
}

package com.alwaysmu.app

/**
 * Ultimo volume osservato su un'uscita attiva stabile (Piano N° 30), solo in
 * memoria: chiave dell'uscita, indice del flusso musica e istante
 * (elapsedRealtime). È il candidato «volume prima della connessione»: viene
 * aggiornato ai controlli e ai refresh con uscita attiva invariata e
 * all'arrivo di una nuova uscita ancora non instradata, mai durante la
 * finestra di sorveglianza del Piano N° 11. La chiave (col nome) non va mai in
 * registro, stato o log.
 */
data class ObservedVolume(val key: DeviceKey, val index: Int, val atMs: Long)

/**
 * Volume dell'uscita di ripiego congelato a una connessione vera (Piano
 * N° 30), solo in memoria: dispositivo che si è collegato e sua connessione,
 * uscita di ripiego, indice che aveva prima e istanti dell'osservazione e
 * del congelamento. Nasce da un'[ObservedVolume] di un'uscita diversa da
 * quella che si collega, senza limite d'età: assente o della stessa
 * uscita, nessun ripristino per quella connessione; «salva come mio»
 * resta possibile. Mai persistito.
 */
data class VolumeDisconnectSnapshot(
    val deviceKey: DeviceKey,
    val connectionId: Long,
    val fallbackKey: DeviceKey,
    val preIndex: Int,
    val observedAtMs: Long,
    val frozenAtMs: Long,
)

/**
 * Stato del volume di una connessione (Piano N° 30), solo in memoria:
 * dispositivo e connessione, snapshot di ripiego (null se non valido),
 * indice imposto o validato da AlwaysMu ([appliedIndex], null finché non
 * viene imposto con successo o validato a fine sorveglianza senza cambio
 * dell'utente) e ultimo indice osservato sul dispositivo ai controlli o
 * nelle osservazioni della sorveglianza; letto allo scollegamento reale
 * (noisy) anche nella tolleranza, se AlwaysMu ha già impostato il volume.
 */
data class VolumeConnectionState(
    val key: DeviceKey,
    val connectionId: Long,
    val snapshot: VolumeDisconnectSnapshot? = null,
    val appliedIndex: Int? = null,
    val lastObservedIndex: Int? = null,
    val appliedAtMs: Long? = null,
    val lastObservedAtMs: Long? = null,
)

/**
 * Scollegamento in attesa di decisione (Piano N° 30), solo in memoria: uno
 * solo alla volta, fuoco a [deadlineMs] (3 s dopo il rilevamento). Porta
 * modo letto allo scollegamento, snapshot di ripiego e indici catturati
 * prima della disconnessione; al fuoco il modo si rilegge dal profilo e
 * deve essere ancora lo stesso. Un ricollegamento dello stesso dispositivo
 * prima del fuoco lo annulla, un nuovo scollegamento lo sostituisce.
 */
data class VolumeDisconnectPending(
    val key: DeviceKey,
    val connectionId: Long,
    val mode: DisconnectVolumeMode,
    val fallbackKey: DeviceKey?,
    val preIndex: Int?,
    val appliedIndex: Int?,
    val lastObservedIndex: Int?,
    val deadlineMs: Long,
    val disconnectedAtMs: Long,
    val appliedAtMs: Long? = null,
    val lastObservedAtMs: Long? = null,
)

/** Motivo per cui alla disconnessione non si fa nulla (Piano N° 30); codice chiuso per il registro. */
enum class VolumeDisconnectSkip(val logDetail: String) {
    /** Chiamata o squillo al fuoco: niente ripristino, definitivo. */
    CALL("SKIP_CALL"),

    /** L'uscita attuale non è quella di ripiego congelata. */
    OUTPUT("SKIP_OUTPUT"),

    /** Il volume finale è ancora quello imposto da AlwaysMu: niente da salvare. */
    SAME("SKIP_SAME"),

    /** Snapshot assente/stantio, modo cambiato, volume fisso o dati insufficienti. */
    STALE("SKIP_STALE"),
}

/** Decisione pura al fuoco di un [VolumeDisconnectPending] (Piano N° 30). */
sealed interface VolumeDisconnectDecision {
    /** Riporta l'uscita di ripiego a [targetIndex], anche alzando. */
    data class Restore(val targetIndex: Int) : VolumeDisconnectDecision

    /** Il ripiego ha già il suo volume [index]: nessuna scrittura. */
    data class Kept(val index: Int) : VolumeDisconnectDecision

    /** Salva [percent] come volume proprio del dispositivo scollegato. */
    data class Learn(val percent: Int) : VolumeDisconnectDecision

    /** Non fare nulla, per [reason]. */
    data class Skip(val reason: VolumeDisconnectSkip) : VolumeDisconnectDecision
}

/**
 * Volume alla disconnessione (Piano N° 30), logica pura testata sulla JVM.
 *
 * Android tiene un indice per uscita: alla disconnessione il ripiego ha già
 * il suo volume o ha ereditato quello del dispositivo scollegato. Lo
 * snapshot («volume prima della connessione») è l'ultima osservazione del
 * ripiego congelata alla connessione vera, valido solo se in quella
 * connessione AlwaysMu ha imposto un volume. Se il ripiego ha ereditato il
 * volume finale del dispositivo si riporta al precedente (anche alzando,
 * col tetto del ripiego); altrimenti non si scrive ([Kept]). Silenzio,
 * pausa e «chiedi» non bloccano; chiamata o squillo sì, definitivamente.
 * «Salva come mio» impara il volume finale del dispositivo, se diverso da
 * quello imposto, anche senza imposizione di AlwaysMu.
 */
object VolumeDisconnectPolicy {

    /** Attesa tra scollegamento rilevato e fuoco della decisione. */
    const val FIRE_DELAY_MS = 3_000L

    /** Stesso dispositivo, anche rinominato: chiave uguale o stessi tipo e indirizzo noto. */
    fun sameKey(a: DeviceKey?, b: DeviceKey?): Boolean {
        if (a == null || b == null) return false
        return a == b || (a.kind == b.kind && a.addr.isNotEmpty() && a.addr == b.addr)
    }

    /**
     * Congela lo snapshot per la connessione vera di [deviceKey]: solo se
     * [observed] è di un'uscita diversa, con indice valido e non nel
     * futuro, senza limite d'età. Altrimenti null: nessun ripristino.
     */
    fun freeze(
        observed: ObservedVolume?,
        deviceKey: DeviceKey?,
        connectionId: Long,
        nowMs: Long,
    ): VolumeDisconnectSnapshot? {
        if (observed == null || deviceKey == null) return null
        if (deviceKey.kind == DeviceKind.SPEAKER) return null
        if (sameKey(observed.key, deviceKey)) return null
        if (observed.index < 0 || observed.atMs <= 0L || nowMs < observed.atMs) return null
        return VolumeDisconnectSnapshot(
            deviceKey = deviceKey,
            connectionId = connectionId,
            fallbackKey = observed.key,
            preIndex = observed.index,
            observedAtMs = observed.atMs,
            frozenAtMs = nowMs,
        )
    }

    /**
     * Nella tolleranza il volume si osserva solo allo scollegamento reale
     * del dispositivo e solo se in questa connessione AlwaysMu ne ha già
     * imposto uno (altrimenti è il volume proprio del dispositivo, non il
     * finale da imparare).
     */
    fun observesInGrace(
        graceLeftMs: Long,
        ownDisconnectEvent: Boolean,
        appliedInConnection: Boolean,
    ): Boolean = graceLeftMs <= 0L || (ownDisconnectEvent && appliedInConnection)

    /**
     * Osservare ora il volume del ripiego, all'arrivo di una nuova uscita
     * [newKey]? Solo se l'instradamento [routedKey] è ancora sul ripiego
     * [fallbackKey] (altrimenti il volume letto è del nuovo dispositivo) e
     * senza le esclusioni dell'osservazione stabile ([blocked], tolleranza
     * del ripiego esterno). Rende fresco il «volume precedente».
     */
    fun observeOnArrival(
        fallbackKey: DeviceKey?,
        routedKey: DeviceKey?,
        newKey: DeviceKey?,
        blocked: Boolean,
        fallbackInGrace: Boolean,
    ): Boolean = !blocked && !fallbackInGrace && newKey != null && !sameKey(fallbackKey, newKey) &&
        fallbackKey != null && sameKey(routedKey, fallbackKey)

    /** Pending da uno scollegamento rilevato a [nowMs], con lo stato catturato prima. */
    fun pending(
        key: DeviceKey,
        connectionId: Long,
        mode: DisconnectVolumeMode,
        state: VolumeConnectionState?,
        nowMs: Long,
        disconnectedAtMs: Long,
    ): VolumeDisconnectPending {
        val matching = state?.takeIf { sameKey(it.key, key) && it.connectionId == connectionId }
        val snapshot = matching?.snapshot?.takeIf {
            sameKey(it.deviceKey, key) && it.connectionId == connectionId
        }
        return VolumeDisconnectPending(
            key = key,
            connectionId = connectionId,
            mode = mode,
            fallbackKey = snapshot?.fallbackKey,
            preIndex = snapshot?.preIndex,
            appliedIndex = matching?.appliedIndex,
            lastObservedIndex = matching?.lastObservedIndex,
            deadlineMs = nowMs + FIRE_DELAY_MS,
            disconnectedAtMs = disconnectedAtMs,
            appliedAtMs = matching?.appliedAtMs,
            lastObservedAtMs = matching?.lastObservedAtMs,
        )
    }

    /**
     * Decisione al fuoco. [modeNow] è il modo riletto dal profilo (deve
     * essere ancora quello dello scollegamento), [currentKey] e
     * [currentIndex] l'uscita e il volume riletti ora, [fallbackCapIndex]
     * il tetto dell'uscita di ripiego (Piano N° 29) come indice o null,
     * [maxIndex] il massimo del flusso per la percentuale da imparare.
     * Servizio fermo o volume fisso: [VolumeDisconnectSkip.STALE].
     */
    fun decide(
        pending: VolumeDisconnectPending,
        modeNow: DisconnectVolumeMode,
        serviceActive: Boolean,
        volumeFixed: Boolean,
        inCall: Boolean,
        currentKey: DeviceKey?,
        currentIndex: Int,
        fallbackCapIndex: Int?,
        maxIndex: Int,
    ): VolumeDisconnectDecision {
        if (!serviceActive || volumeFixed) return skip(VolumeDisconnectSkip.STALE)
        if (modeNow != pending.mode || modeNow == DisconnectVolumeMode.LEAVE) {
            return skip(VolumeDisconnectSkip.STALE)
        }
        val applied = pending.appliedIndex
        val lastObserved = pending.lastObservedIndex ?: return skip(VolumeDisconnectSkip.STALE)
        // Osservazione precedente all'ultima imposizione e diversa da lei:
        // il volume finale non è noto.
        val appliedAt = pending.appliedAtMs
        val observedAt = pending.lastObservedAtMs
        if (applied != null && lastObserved != applied && appliedAt != null && (observedAt == null || observedAt < appliedAt)) {
            return skip(VolumeDisconnectSkip.STALE)
        }
        return when (pending.mode) {
            DisconnectVolumeMode.LEAVE -> skip(VolumeDisconnectSkip.STALE)
            DisconnectVolumeMode.RESTORE -> decideRestore(
                pending, lastObserved, inCall, currentKey, currentIndex, fallbackCapIndex,
            )
            DisconnectVolumeMode.LEARN -> decideLearn(applied, lastObserved, maxIndex)
        }
    }

    private fun decideRestore(
        pending: VolumeDisconnectPending,
        lastObserved: Int,
        inCall: Boolean,
        currentKey: DeviceKey?,
        currentIndex: Int,
        fallbackCapIndex: Int?,
    ): VolumeDisconnectDecision {
        if (inCall) return skip(VolumeDisconnectSkip.CALL)
        val fallback = pending.fallbackKey ?: return skip(VolumeDisconnectSkip.STALE)
        val pre = pending.preIndex ?: return skip(VolumeDisconnectSkip.STALE)
        // Volume precedente salvato al primo volume imposto della connessione.
        if (pending.appliedIndex == null) return skip(VolumeDisconnectSkip.STALE)
        if (!sameKey(fallback, currentKey)) return skip(VolumeDisconnectSkip.OUTPUT)
        val target = minOf(pre, fallbackCapIndex ?: pre)
        // Il ripiego ha già il suo volume (Android lo tiene per uscita) o
        // l'utente l'ha toccato: solo se ha ereditato il finale del
        // dispositivo scollegato lo si riporta al precedente.
        if (currentIndex == target || currentIndex != lastObserved) {
            return VolumeDisconnectDecision.Kept(currentIndex)
        }
        return VolumeDisconnectDecision.Restore(target)
    }

    private fun decideLearn(
        applied: Int?,
        lastObserved: Int,
        maxIndex: Int,
    ): VolumeDisconnectDecision {
        if (maxIndex <= 0) return skip(VolumeDisconnectSkip.STALE)
        // Il volume imposto da AlwaysMu (target, tetto, passo) non è dell'utente.
        if (lastObserved == applied) return skip(VolumeDisconnectSkip.SAME)
        return VolumeDisconnectDecision.Learn(VolumeMath.percentFor(lastObserved, maxIndex))
    }

    private fun skip(reason: VolumeDisconnectSkip): VolumeDisconnectDecision =
        VolumeDisconnectDecision.Skip(reason)
}

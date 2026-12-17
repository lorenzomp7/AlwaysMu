package com.alwaysmu.app

/**
 * Cosa il servizio mette a disposizione di [VolumeDisconnect] (Piano N° 69, passo 2): stato
 * del servizio, profili, registro e wake lock, più le tre letture che toccano lo stato
 * della sorveglianza e della ri-sincronizzazione. Nei test è un finto.
 */
interface VolumeDisconnectHost {
    val activeKey: DeviceKey?
    val volumeConnectionId: Long
    val lastConnectedKey: DeviceKey?
    val connectedAt: Long
    val graceMs: Long
    val destroyed: Boolean

    /** `prefs.enabled`. */
    val serviceEnabled: Boolean

    /** `prefs.deviceProfilesRaw`. */
    var deviceProfilesRaw: String?

    /** Guardia, applicazione rimandata, nudge e nudge rimandato in corso su [key]. */
    fun volumeWorkBlocksObservation(key: DeviceKey): Boolean

    /** [index] è il passo di un nudge (in corso o annullato in attesa del ritorno) di [key]. */
    fun isNudgeStep(key: DeviceKey, connectionId: Long, index: Int): Boolean

    /** [index] è il passo abbassato di un nudge annullato, in attesa di riapplicare il target. */
    fun isUnrestoredNudgeStep(key: DeviceKey, index: Int): Boolean

    fun log(type: LogType, detail: String = "", value: Long = 0L)
    fun flushLog()
    fun updateWakeLock()
}

/**
 * Volume alla disconnessione (Piano N° 30), tolto da `MusicWatchdogService` (Piano N° 69,
 * passo 2): codice spostato senza cambiare i corpi, senza dipendenze Android.
 */
class VolumeDisconnect(
    private val music: VolumeHardware,
    private val clock: Clock,
    private val scheduler: Scheduler,
    private val host: VolumeDisconnectHost,
) {

    /**
     * Volume alla disconnessione (Piano N° 30), solo in memoria: ultimo
     * volume osservato su un'uscita attiva stabile (candidato «prima della
     * connessione», mai durante la finestra di sorveglianza), stato del
     * volume della connessione corrente (snapshot di ripiego congelato alla
     * connessione vera, indice imposto/validato e ultimo osservato) e
     * scollegamento in attesa di decisione (uno solo, fuoco a +3 s con
     * [VOLUME_DISCONNECT_TOKEN]). Snapshot e pending non si persistono mai;
     * le chiavi (col nome) mai in registro, stato o log.
     */
    var lastObservedVolume: ObservedVolume? = null
        private set
    var volumeConnectionState: VolumeConnectionState? = null
        private set
    var pendingVolumeDisconnect: VolumeDisconnectPending? = null
        private set

    /**
     * Ultimo evento reale di scollegamento (rimozione, noisy, uscita dalla
     * modalità auto) e dispositivi a cui appartiene: distingue uno
     * scollegamento vero da un cambio di instradamento manuale con il
     * dispositivo ancora collegato (Piano N° 30). Solo in memoria.
     */
    var lastDisconnectEventAtMs = 0L
        private set
    var lastDisconnectEventKeys: Set<DeviceKey> = emptySet()
        private set

    val hasPending: Boolean get() = pendingVolumeDisconnect != null

    private val activeKey: DeviceKey? get() = host.activeKey
    private val volumeConnectionId: Long get() = host.volumeConnectionId
    private val lastConnectedKey: DeviceKey? get() = host.lastConnectedKey
    private val connectedAt: Long get() = host.connectedAt
    private val graceMs: Long get() = host.graceMs
    private val destroyed: Boolean get() = host.destroyed

    private fun matchesKey(a: DeviceKey?, b: DeviceKey?): Boolean = DeviceKeyMatch.same(a, b)

    /** Evento reale di scollegamento (rimozione, noisy, uscita dalla modalità auto). */
    fun noteDisconnectEvent(nowMs: Long, keys: Set<DeviceKey>) {
        lastDisconnectEventAtMs = nowMs
        lastDisconnectEventKeys = keys
    }

    /** Profilo di [key] riletto dal file, null se assente. */
    private fun profileFor(key: DeviceKey?): DeviceProfile? =
        DeviceProfiles.find(DeviceProfileCodec.parse(host.deviceProfilesRaw), key)

    /** Modo «volume alla disconnessione» di [key] riletto ora; altoparlante e assenza = lascia. */
    private fun disconnectModeFor(key: DeviceKey?): DisconnectVolumeMode =
        if (key == null || key.kind == DeviceKind.SPEAKER) {
            DisconnectVolumeMode.LEAVE
        } else {
            profileFor(key)?.disconnectVolumeMode ?: DisconnectVolumeMode.LEAVE
        }

    /**
     * Inizio di una finestra di connessione (Piano N° 30): annulla il pending dello
     * stesso dispositivo. Una connessione vera ([freezeSnapshot]) congela lo snapshot
     * di ripiego e azzera imposto e osservato; lampo e avvio conservano lo stato o,
     * se è l'attivo, partono senza snapshot.
     */
    fun beginVolumeConnection(key: DeviceKey?, now: Long, freezeSnapshot: Boolean) {
        pendingVolumeDisconnect?.let { if (matchesKey(it.key, key)) cancelVolumeDisconnect() }
        if (key == null || key.kind == DeviceKind.SPEAKER) {
            if (freezeSnapshot) volumeConnectionState = null
            return
        }
        if (freezeSnapshot) {
            volumeConnectionState = VolumeConnectionState(
                key = key,
                connectionId = volumeConnectionId,
                snapshot = VolumeDisconnectPolicy.freeze(
                    lastObservedVolume, key, volumeConnectionId, now,
                ),
            )
            return
        }
        val current = volumeConnectionState
        if (current != null && matchesKey(current.key, key)) return
        if (matchesKey(key, activeKey)) {
            volumeConnectionState = VolumeConnectionState(key, volumeConnectionId)
        }
    }

    /** Volume di [key] non osservabile: gap del nudge (Piano N° 43), chiamata, volume fisso. */
    private fun volumeObservationBlocked(key: DeviceKey): Boolean =
        host.volumeWorkBlocksObservation(key) || music.isInCall() || music.isVolumeFixed()

    /** Volume fresco del ripiego all'arrivo di [newKey], solo se è ancora instradato (Piano N° 30). */
    fun observeFallbackOnArrival(newKey: DeviceKey?, now: Long) {
        val fb = activeKey ?: return
        val grace = fb.kind != DeviceKind.SPEAKER && ConnectGrace.remainingMs(connectedAt, now, graceMs) > 0L
        val routed = music.activeOutputKey(music.currentOutputKind(), newKey ?: lastConnectedKey)
        if (VolumeDisconnectPolicy.observeOnArrival(fb, routed, newKey, volumeObservationBlocked(fb), grace)) {
            lastObservedVolume = ObservedVolume(fb, music.currentVolumeIndex(), now)
        }
    }

    /**
     * Osservazione del volume su uscita attiva stabile (Piano N° 30); su un'uscita
     * esterna fuori dalla tolleranza o allo scollegamento reale ([VolumeDisconnectPolicy.observesInGrace]).
     */
    fun observeStableVolume(
        beforeKey: DeviceKey?,
        now: Long,
        guardWasActive: Boolean,
        pendingApplyWasActive: Boolean,
    ) {
        val key = activeKey ?: return
        if (!matchesKey(beforeKey, key)) return
        if (guardWasActive || pendingApplyWasActive) return
        if (volumeObservationBlocked(key)) return
        val applied = volumeConnectionState?.takeIf { matchesKey(it.key, key) && it.connectionId == volumeConnectionId }?.appliedIndex != null
        if (key.kind != DeviceKind.SPEAKER && !VolumeDisconnectPolicy.observesInGrace(
                ConnectGrace.remainingMs(connectedAt, now, graceMs),
                OutputPolicy.lossFromEvent(lastDisconnectEventAtMs, now) && lastDisconnectEventKeys.any { matchesKey(it, key) },
                applied,
            )
        ) return
        val index = music.currentVolumeIndex()
        // Passo abbassato di un nudge annullato (Piano N° 43), in attesa di
        // riapplicare il target: mai osservarlo come stabile.
        if (host.isUnrestoredNudgeStep(key, index)) return
        lastObservedVolume = ObservedVolume(key, index, now)
        // Se un dispositivo appena collegato non è ancora instradato e
        // l'attivo è la sua uscita di ripiego, lo snapshot congelato resta:
        // l'osservazione del ripiego non sostituisce lo stato di connessione.
        val pendingConnection = volumeConnectionState?.takeIf {
            !matchesKey(it.key, key) && matchesKey(it.snapshot?.fallbackKey, key)
        }
        if (key.kind != DeviceKind.SPEAKER && pendingConnection == null) {
            updateConnectionObserved(key, volumeConnectionId, index, now)
        }
    }

    /** Ultimo indice osservato sul dispositivo della connessione (controlli e sorveglianza). */
    fun updateConnectionObserved(key: DeviceKey?, connectionId: Long, index: Int, now: Long) {
        if (key == null || key.kind == DeviceKind.SPEAKER) return
        // Mai il passo della ri-sincronizzazione (Piano N° 43)
        // come ultimo osservato della connessione (Piano N° 30), anche
        // con cancellazione rimandata in attesa del ritorno.
        if (host.isNudgeStep(key, connectionId, index)) return
        val current = volumeConnectionState
        volumeConnectionState = if (current != null &&
            matchesKey(current.key, key) && current.connectionId == connectionId
        ) {
            current.copy(lastObservedIndex = index, lastObservedAtMs = now)
        } else {
            VolumeConnectionState(
                key = key,
                connectionId = connectionId,
                lastObservedIndex = index,
                lastObservedAtMs = now,
            )
        }
    }

    /**
     * Unico helper che registra un volume imposto con successo (Piano
     * N° 30): chiamato solo dopo un'applicazione riuscita — immediata,
     * riapplicazione della sorveglianza, ogni passo della rampa, tetto e
     * ripristino della ri-sincronizzazione (Piano N° 43; il target della
     * prima applicazione con nudge si registra solo a ripristino
     * riuscito, nei percorsi senza nudge come prima) —
     * mai dopo un fallimento. L'indice imposto diventa anche l'ultimo
     * osservato noto; un cambio successivo dell'utente lo aggiorna ai
     * controlli o nella sorveglianza. L'altoparlante non ha connessione.
     */
    fun noteAppliedVolume(index: Int, key: DeviceKey?, connectionId: Long) {
        if (key == null || key.kind == DeviceKind.SPEAKER) return
        // Mai il passo della ri-sincronizzazione (Piano N° 43)
        // come indice imposto: nel gap l'imposto resta null o stantio e il
        // Piano N° 30 resta fail-closed; idem con cancellazione rimandata.
        if (host.isNudgeStep(key, connectionId, index)) return
        val now = clock.elapsedRealtime()
        val current = volumeConnectionState
        volumeConnectionState = if (current != null &&
            matchesKey(current.key, key) && current.connectionId == connectionId
        ) {
            current.copy(
                appliedIndex = index,
                lastObservedIndex = index,
                appliedAtMs = now,
                lastObservedAtMs = now,
            )
        } else {
            VolumeConnectionState(
                key = key,
                connectionId = connectionId,
                appliedIndex = index,
                lastObservedIndex = index,
                appliedAtMs = now,
                lastObservedAtMs = now,
            )
        }
    }

    /**
     * Volume validato a scadenza naturale della sorveglianza (Piano N° 30): copia di
     * [noteAppliedVolume] SENZA il filtro del passo del nudge, come `finishVolumeGuard`
     * prima della divisione (non unire le due funzioni).
     */
    fun noteValidatedVolume(index: Int, key: DeviceKey?, connectionId: Long) {
        if (key != null && key.kind != DeviceKind.SPEAKER) {
            val now = clock.elapsedRealtime()
            val current = volumeConnectionState
            volumeConnectionState = if (current != null &&
                matchesKey(current.key, key) && current.connectionId == connectionId
            ) {
                current.copy(
                    appliedIndex = index,
                    lastObservedIndex = index,
                    appliedAtMs = now,
                    lastObservedAtMs = now,
                )
            } else {
                VolumeConnectionState(
                    key = key,
                    connectionId = connectionId,
                    appliedIndex = index,
                    lastObservedIndex = index,
                    appliedAtMs = now,
                    lastObservedAtMs = now,
                )
            }
        }
    }

    /**
     * Cambio di dispositivo attivo visto da [refreshOutput]: arma il pending
     * del Piano N° 30 solo se [beforeKey] è un'uscita esterna con modo
     * diverso da «lascia», l'attivo è cambiato e un evento reale di
     * scollegamento di quel dispositivo (rimozione, noisy, uscita dalla
     * modalità auto) è recente. Un cambio di instradamento manuale con il
     * Bluetooth ancora collegato non arma nulla e chiude lo stato del
     * volume di quella connessione, come un modo «lascia» o un evento
     * troppo vecchio. Un nuovo scollegamento sostituisce il pending
     * precedente: al massimo uno.
     */
    fun maybeScheduleVolumeDisconnect(beforeKey: DeviceKey?, now: Long, enteredCar: Boolean) {
        val before = beforeKey ?: return
        if (before.kind == DeviceKind.SPEAKER || enteredCar) return
        if (matchesKey(before, activeKey)) return
        val mode = disconnectModeFor(before)
        val realEvent = OutputPolicy.lossFromEvent(lastDisconnectEventAtMs, now) &&
            lastDisconnectEventKeys.any { matchesKey(it, before) }
        if (mode == DisconnectVolumeMode.LEAVE || !realEvent) {
            volumeConnectionState?.let { if (matchesKey(it.key, before)) volumeConnectionState = null }
            return
        }
        val state = volumeConnectionState?.takeIf { matchesKey(it.key, before) }
        val pending = VolumeDisconnectPolicy.pending(
            key = before,
            connectionId = state?.connectionId ?: volumeConnectionId,
            mode = mode,
            state = state,
            nowMs = now,
            disconnectedAtMs = lastDisconnectEventAtMs,
        )
        scheduler.cancel(VOLUME_DISCONNECT_TOKEN)
        pendingVolumeDisconnect = pending
        scheduler.postDelayed(VOLUME_DISCONNECT_TOKEN, VolumeDisconnectPolicy.FIRE_DELAY_MS) { fireVolumeDisconnect(pending) }
        // Wake lock solo finché il pending è vivo: il fuoco a +3 s deve
        // scattare anche a schermo spento, in pausa o in ore di silenzio.
        host.updateWakeLock()
    }

    /** Annulla il pending del Piano N° 30 (ricollegamento, «Ferma», distruzione). */
    fun cancelVolumeDisconnect(updateWake: Boolean = true) {
        if (pendingVolumeDisconnect == null) return
        pendingVolumeDisconnect = null
        scheduler.cancel(VOLUME_DISCONNECT_TOKEN)
        if (updateWake) host.updateWakeLock()
    }

    /**
     * Fuoco del pending a +3 s (Piano N° 30): tutto riletto ora, decisione
     * pura [VolumeDisconnectPolicy.decide]. Silenzio, pausa, «chiedi» e
     * ripiego disattivato non bloccano. Una riga VOL, mai nome o indirizzo.
     */
    private fun fireVolumeDisconnect(pending: VolumeDisconnectPending) {
        if (pendingVolumeDisconnect !== pending) return
        pendingVolumeDisconnect = null
        scheduler.cancel(VOLUME_DISCONNECT_TOKEN)
        if (destroyed) return
        val now = clock.elapsedRealtime()
        val kindNow = music.currentOutputKind()
        val currentKey = music.activeOutputKey(kindNow, lastConnectedKey)
        if (matchesKey(pending.key, currentKey)) {
            // Ricollegato senza che un refresh lo vedesse: nessun effetto.
            host.updateWakeLock()
            return
        }
        val book = DeviceProfileCodec.parse(host.deviceProfilesRaw)
        val profile = DeviceProfiles.find(book, pending.key)
        val modeNow = if (pending.key.kind == DeviceKind.SPEAKER) {
            DisconnectVolumeMode.LEAVE
        } else {
            profile?.disconnectVolumeMode ?: DisconnectVolumeMode.LEAVE
        }
        val fallbackCapIndex = pending.fallbackKey
            ?.let { DeviceProfiles.find(book, it)?.maxVolumePercent }
            ?.let { music.volumeIndexFor(it) }
        val decision = VolumeDisconnectPolicy.decide(
            pending = pending,
            modeNow = modeNow,
            serviceActive = host.serviceEnabled,
            volumeFixed = music.isVolumeFixed(),
            inCall = music.isInCall(),
            currentKey = currentKey,
            currentIndex = music.currentVolumeIndex(),
            fallbackCapIndex = fallbackCapIndex,
            maxIndex = music.maxVolumeIndex(),
        )
        when (decision) {
            is VolumeDisconnectDecision.Restore -> {
                val fallback = pending.fallbackKey
                if (fallback != null && music.applyVolumeIndex(decision.targetIndex)) {
                    lastObservedVolume = ObservedVolume(fallback, decision.targetIndex, now)
                    host.log(LogType.VOLUME, detail = "RESTORE", value = decision.targetIndex.toLong())
                } else {
                    host.log(LogType.VOLUME, detail = "FAILED", value = decision.targetIndex.toLong())
                }
            }
            is VolumeDisconnectDecision.Kept -> {
                pending.fallbackKey?.let { lastObservedVolume = ObservedVolume(it, decision.index, now) }
                host.log(LogType.VOLUME, detail = "KEPT", value = decision.index.toLong())
            }
            is VolumeDisconnectDecision.Learn -> {
                // Solo un profilo esistente, resto delle scelte intatto;
                // idempotente se la percentuale è già quella salvata.
                val saved = profile != null && try {
                    if (profile.volumePercent != decision.percent) {
                        host.deviceProfilesRaw = DeviceProfileCodec.write(
                            DeviceProfiles.put(book, profile.copy(volumePercent = decision.percent)),
                        )
                    }
                    true
                } catch (_: Exception) {
                    false
                }
                host.log(
                    LogType.VOLUME,
                    detail = if (saved) "LEARN" else "FAILED",
                    value = decision.percent.toLong(),
                )
            }
            is VolumeDisconnectDecision.Skip ->
                host.log(LogType.VOLUME, detail = decision.reason.logDetail)
        }
        host.flushLog()
        volumeConnectionState?.let {
            if (matchesKey(it.key, pending.key) && it.connectionId == pending.connectionId) {
                volumeConnectionState = null
            }
        }
        host.updateWakeLock()
    }

    companion object {
        /** Segna il fuoco della decisione sul volume alla disconnessione (Piano N° 30). */
        val VOLUME_DISCONNECT_TOKEN = Any()
    }
}

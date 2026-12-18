package com.alwaysmu.app

/**
 * Cosa il servizio mette a disposizione di [VolumeDirector] (Piano N° 69, passo 5): stato del
 * tentativo e della connessione, volume della sovrascrittura e i valori condivisi con la salita
 * e la sorveglianza (`firstApplyFromIndex`, `connectPreStartAtMs`), che restano nel servizio.
 * Nei test è un finto.
 */
interface VolumeDirectorHost {
    val activeKey: DeviceKey?
    val volumeConnectionId: Long
    val connectedAt: Long
    val attemptInProgress: Boolean
    val attemptPlayingSeen: Boolean
    val attemptVolume: Int
    val attemptEff: EffectiveSettings?
    var volumeOverride: VolumeOverrideState

    /** Volume letto prima della prima applicazione della connessione. */
    var firstApplyFromIndex: Int?
    var connectPreStartAtMs: Long

    /** `music.isAnyMusicPlaying()` (non è in [VolumeHardware]). */
    fun isAnyMusicPlaying(): Boolean
    fun isQuietNow(): Boolean
    fun startDecision(now: Long): OutputDecision
    fun noteAppliedVolume(index: Int, key: DeviceKey?, connectionId: Long)
}

/**
 * Unico punto in cui si applica il volume scelto (Piano N° 69, passo 5), tolto da
 * `MusicWatchdogService`: applicazione con la sovrascrittura, tetto e volume del tentativo.
 * Codice spostato senza cambiare i corpi; usa i runner dei passi 3-5 (salita, sorveglianza,
 * ritocco). Il servizio continua a chiamare direttamente i runner per accensione, spegnimento,
 * «Ferma» e cambio uscita.
 */
class VolumeDirector(
    private val music: VolumeHardware,
    private val clock: Clock,
    private val volumeRampRunner: VolumeRampRunner,
    private val volumeGuardRunner: VolumeGuardRunner,
    private val volumeNudgeRunner: VolumeNudgeRunner,
    private val host: VolumeDirectorHost,
) {

    private val activeKey: DeviceKey? get() = host.activeKey
    private val volumeConnectionId: Long get() = host.volumeConnectionId
    private val connectedAt: Long get() = host.connectedAt
    private val attemptInProgress: Boolean get() = host.attemptInProgress
    private val attemptPlayingSeen: Boolean get() = host.attemptPlayingSeen
    private val attemptVolume: Int get() = host.attemptVolume
    private val attemptEff: EffectiveSettings? get() = host.attemptEff
    private var volumeOverride: VolumeOverrideState
        get() = host.volumeOverride
        set(value) {
            host.volumeOverride = value
        }
    private var firstApplyFromIndex: Int?
        get() = host.firstApplyFromIndex
        set(value) {
            host.firstApplyFromIndex = value
        }
    private var connectPreStartAtMs: Long
        get() = host.connectPreStartAtMs
        set(value) {
            host.connectPreStartAtMs = value
        }
    private val pendingVolumeNudge: PendingVolumeNudge? get() = volumeNudgeRunner.pendingVolumeNudge

    private fun matchesKey(a: DeviceKey?, b: DeviceKey?): Boolean = DeviceKeyMatch.same(a, b)
    private fun isQuietNow(): Boolean = host.isQuietNow()
    private fun startDecision(now: Long): OutputDecision = host.startDecision(now)
    private fun noteAppliedVolume(index: Int, key: DeviceKey?, connectionId: Long) =
        host.noteAppliedVolume(index, key, connectionId)
    private fun cancelVolumeNudge() = volumeNudgeRunner.cancelVolumeNudge()
    private fun resolveCancelledVolumeNudgeOnReturn() = volumeNudgeRunner.resolveCancelledVolumeNudgeOnReturn()
    private fun maybeNudgeThenArmGuard(targetIndex: Int, noteAppliedOnSkip: Boolean, allowNudge: Boolean = true) =
        volumeNudgeRunner.maybeNudgeThenArmGuard(targetIndex, noteAppliedOnSkip, allowNudge)

    /**
     * Con [enforce] («sempre») il volume si impone a ogni controllo; senza («solo all'avvio») un
     * cambio a mano resta ([VolumeOverridePolicy]). Unico punto che imposta il volume scelto
     * ([percent] già min(scelto, tetto); il tetto N° 29 abbassa a parte). Con «Alza gradualmente»
     * (N° 28) l'avvio ([atStart]) parte da target − 2 e sale a musica partita ([VolumeRampPolicy.rampStart]).
     * Prima applicazione della connessione (N° 11): a uscita stabilizzata ([bypassSettle]), poi
     * finestra di 4 s, sul punto di partenza a musica ferma; solo qui può partire il ritocco,
     * solo con volume già uguale (N° 43, [maybeNudgeThenArmGuard]); volume fisso: nessuna imposizione.
     */
    fun applyVolumeWithOverride(
        percent: Int, enforce: Boolean, bypassSettle: Boolean = false, tolerantPending: Boolean = true,
        atConnect: Boolean = false, atStart: Boolean = atConnect || attemptInProgress,
    ) {
        val targetIndex = music.volumeIndexFor(percent)
        val musicStarted = VolumeSequencePolicy.musicStarted(attemptInProgress, attemptPlayingSeen, host.isAnyMusicPlaying())
        // Ritorno del dispositivo di una cancellazione rimandata (Piano
        // N° 43) visto qui prima del refresh: decisione sull'atteso sul
        // suo volume, prima di blocco, piano e prima sorveglianza (niente
        // secondo nudge, target riapplicabile se ancora il passo).
        resolveCancelledVolumeNudgeOnReturn()
        // Ri-sincronizzazione in corso (Piano N° 43) sullo stesso ambito
        // (dispositivo, connessione, target): la governa lei, un controllo
        // «sempre» o un tentativo non deve reimporre il target nel gap né
        // far partire un secondo nudge. Ambito diverso (nuovo tentativo o
        // controllo che riapplica con altro target/uscita): il pending non
        // vale più e si annulla, consumando la prima sorveglianza di
        // quella connessione (al massimo un nudge per connessione).
        pendingVolumeNudge?.let {
            if (matchesKey(it.key, activeKey) && it.connectionId == volumeConnectionId &&
                it.targetIndex == targetIndex
            ) return
            cancelVolumeNudge()
        }
        // Cambio a mano nella finestra di sorveglianza (Piano N° 11): si smette di
        // imporre il volume per questa connessione e target, anche con «sempre».
        if (VolumeGuardPolicy.blocksApply(
                volumeGuardRunner.guardStoppedConnectionId, volumeGuardRunner.guardStoppedKey, volumeGuardRunner.guardStoppedTargetIndex,
                volumeConnectionId, activeKey, targetIndex,
            )
        ) return
        // Finestra in corso sullo stesso ambito: la governa lei (un controllo «sempre» non
        // reimpone sopra un passo dell'utente); sul punto di partenza cede quando parte la musica.
        volumeGuardRunner.volumeGuard?.let {
            if (it.connectionId == volumeConnectionId && matchesKey(it.outputKey, activeKey)) {
                if (VolumeSequencePolicy.windowGoverns(it.targetIndex, it.rampTargetIndex, targetIndex, musicStarted)) return
                if (it.rampTargetIndex != null) volumeGuardRunner.finishVolumeGuard(save = false)
            }
        }
        // Salita già in corso sullo stesso ambito: la governano i suoi passi (un controllo «sempre» non la rifà).
        if (volumeRampRunner.volumeRamp?.let { VolumeSequencePolicy.rampGoverns(it.outputKey, it.connectionId, it.targetIndex, activeKey, volumeConnectionId, targetIndex) } == true) return
        val firstGuard = volumeGuardRunner.isFirstVolumeGuard(activeKey)
        if (music.isVolumeFixed()) {
            // Volume fisso (Piano N° 11): niente imposizioni né sorveglianza; lo
            // stato lo mostra (setStatus). Segnata come già sorvegliata, così un
            // cambio di uscita che lo sblocca non apre una finestra tardiva.
            if (firstGuard) volumeGuardRunner.markVolumeGuarded(activeKey)
            return
        }
        if (firstGuard && !bypassSettle) {
            // Prima applicazione della connessione: aspetta che l'uscita si
            // stabilizzi (Piano N° 11), poi applica e sorveglia. I comandi di
            // play del tentativo non aspettano: solo il volume è rimandato.
            val delayMs = VolumeGuardPolicy.settleDelayMs(
                connectedAt, clock.elapsedRealtime(),
            )
            if (delayMs > 0L && volumeGuardRunner.volumeGuardGuardsPass(activeKey, volumeConnectionId)) {
                volumeGuardRunner.schedulePendingVolumeApply(delayMs)
                return
            }
            // Guardie già cadute (chiamata, pausa, domanda): applicazione
            // immediata come prima e nessuna finestra, via
            // maybeNudgeThenArmGuard (che senza guardie non fa il nudge).
        }
        val currentIndex = music.currentVolumeIndex()
        // Volume del sistema da riconoscere nella finestra (Piano N° 11): letto prima della prima applicazione.
        if (firstGuard && firstApplyFromIndex == null) firstApplyFromIndex = currentIndex
        val plan = VolumeOverridePolicy.plan(
            state = volumeOverride,
            outputKey = activeKey,
            connectionId = volumeConnectionId,
            targetIndex = targetIndex,
            currentIndex = currentIndex,
            enforceVolume = enforce,
            tolerantPending = tolerantPending,
            systemIndex = firstApplyFromIndex,
        )
        volumeOverride = plan.state
        val maxIndex = music.maxVolumeIndex()
        val rampGuards = volumeRampRunner.volumeRampGuardsPass(activeKey, volumeConnectionId, targetIndex)
        val start = VolumeRampPolicy.rampStart(
            rampGuards, atStart, musicStarted, plan.shouldApply, plan.rampFrom,
            plan.state.userOverride, currentIndex, targetIndex, maxIndex,
        )
        if (start == null && !plan.shouldApply) {
            if (firstGuard) {
                // Già al target: sorveglia comunque, il sistema può ripristinare
                // il suo volume subito dopo; è anche il caso principale del
                // nudge (Piano N° 43: il volume mostrato è già il target ma
                // la cuffia suona a un altro livello). Cambio a mano già
                // rispettato dall'override: nessun nudge, il volume è
                // dell'utente (la finestra resta quella di prima).
                if (currentIndex == targetIndex) {
                    maybeNudgeThenArmGuard(
                        targetIndex,
                        noteAppliedOnSkip = false,
                        allowNudge = !plan.state.userOverride,
                    )
                } else volumeGuardRunner.markVolumeGuarded(activeKey)
            }
            return
        }
        // Nuovo controllo o tentativo che riapplica il volume: i passi della
        // rampa precedente non valgono più, si ridecide dal volume corrente.
        volumeRampRunner.cancelVolumeRamp()
        // Senza avvio: riapplicazione «mantieni» a passi dal volume corrente, come prima.
        val legacy = start == null && rampGuards && VolumeRampPolicy.isGradual(currentIndex, targetIndex, maxIndex)
        if (start != null || legacy) {
            val pre = start?.index ?: currentIndex
            if (pre != currentIndex) {
                if (!music.applyVolumeIndex(pre)) {
                    volumeOverride = VolumeOverridePolicy.onRampRetryableStop(volumeOverride)
                    return
                }
                noteAppliedVolume(pre, activeKey, volumeConnectionId)
            }
            if (start?.hold == true) {
                // Punto di partenza (Piano N° 28): la salita parte con la musica; alla connessione
                // la finestra N° 11 si apre ora su di esso, senza consumare quella della connessione.
                volumeOverride = VolumeOverridePolicy.onRampPreStart(volumeOverride, pre)
                if (atConnect) connectPreStartAtMs = clock.elapsedRealtime()
                if (firstGuard && plan.rampFrom == null && volumeGuardRunner.volumeGuardGuardsPass(activeKey, volumeConnectionId)) {
                    volumeGuardRunner.startVolumeGuard(pre, rampTargetIndex = targetIndex)
                }
                return
            }
            // Rampa N° 28: la finestra di sorveglianza si apre a rampa finita.
            if (start != null) volumeOverride = VolumeOverridePolicy.onRampStep(volumeOverride, pre)
            volumeRampRunner.startVolumeRamp(
                pre, targetIndex, maxIndex, armGuardOnComplete = firstGuard, fromStartPoint = start != null,
                echoIndex = VolumeRampPolicy.echoAfterStep(currentIndex, pre),
            )
        } else if (music.applyVolume(percent)) {
            volumeOverride = VolumeOverridePolicy.onApplied(volumeOverride)
            if (firstGuard) {
                // Valore diverso già inviato: niente ritocco, l'imposto N° 30 si registra subito.
                maybeNudgeThenArmGuard(targetIndex, noteAppliedOnSkip = true, allowNudge = false)
            } else {
                noteAppliedVolume(targetIndex, activeKey, volumeConnectionId)
            }
        }
        // Applicazione rifiutata: niente nudge, non segnata come
        // sorvegliata, il prossimo controllo o tentativo riprova e apre la
        // finestra allora.
    }

    /**
     * Tetto al volume (Piano N° 29): a ogni controllo esistente, dopo «mantieni», abbassa il
     * volume corrente sopra il tetto del dispositivo attivo, anche alzato a mano; mai lo alza
     * (confronto per indice, non per percentuale). Solo [DeviceProfiles.capsVolume]: uscita
     * ammessa e dispositivo attivo, mai in chiamata o con squillo; in pausa temporanea resta
     * attivo come «mantieni» (questo punto del controllo precede il ramo snooze). Se
     * l'applicazione fallisce lo stato override non si sincronizza e si riprova al prossimo
     * controllo. Nessun controllo nuovo: nelle ore di silenzio (Piano N° 16), dove non ci
     * sono controlli periodici, si applica solo ai controlli innescati da eventi (uscita,
     * riproduzione, «Controlla ora», transizione di fascia…); un volume alzato a mano sopra
     * il tetto può restare così fino al prossimo controllo o alla fine della fascia.
     */
    fun applyVolumeCap(eff: EffectiveSettings, decision: OutputDecision, inCall: Boolean) {
        // Ritorno del dispositivo di una cancellazione rimandata (Piano
        // N° 43): decisione sull'atteso prima che il tetto lo sincronizzi.
        resolveCancelledVolumeNudgeOnReturn()
        if (music.isVolumeFixed()) return
        // Nella finestra di sorveglianza (Piano N° 11) governa lei: il tetto
        // riprende a fine finestra (al massimo 4 s dopo), così un cambio a
        // passi sopra il tetto non viene letto come salto del sistema. Nel gap
        // della ri-sincronizzazione (Piano N° 43) il tetto è un no-op sullo
        // stesso ambito: governa il ripristino, e il target è già min(scelto, tetto).
        if (!VolumeSequencePolicy.capAllowed(
                guardActive = volumeGuardRunner.volumeGuard != null,
                nudgeSameScope = pendingVolumeNudge?.let {
                    matchesKey(it.key, activeKey) && it.connectionId == volumeConnectionId
                } == true,
                capsVolume = DeviceProfiles.capsVolume(decision, eff, inCall),
                rampActive = volumeRampRunner.volumeRamp != null,
            )
        ) return
        val cap = eff.maxVolumePercent ?: return
        val capIndex = VolumeMath.capIndexIfOver(music.currentVolumeIndex(), cap, music.maxVolumeIndex()) ?: return
        if (music.applyVolume(cap)) {
            volumeOverride = VolumeOverridePolicy.onCapped(volumeOverride, capIndex)
            noteAppliedVolume(capIndex, activeKey, volumeConnectionId)
        }
    }

    fun applyAttemptVolume() {
        // «Mantieni volume» sospeso nelle ore di silenzio (Piano N° 16); il tetto si applica
        // solo ai controlli/eventi che avvengono nella fascia, senza polling dedicato.
        if (isQuietNow()) return
        val eff = checkNotNull(attemptEff)
        if (eff.enforceVolume && startDecision(clock.elapsedRealtime()) == OutputDecision.DEVICE_OFF) return
        applyVolumeWithOverride(attemptVolume, enforce = eff.enforceVolume)
    }
}

package com.alwaysmu.app

import kotlin.math.abs

/** Esito di un'osservazione del volume durante la finestra di sorveglianza (Piano N° 11). */
enum class VolumeGuardAction {
    /** Nessun cambio rilevante (o cambio a passi entro la tolleranza): si continua a sorvegliare. */
    IGNORE,

    /** Salto del sistema lontano dal target: si reimposta (le reimpostazioni distano almeno 500 ms). */
    REAPPLY,

    /** Cambio dell'utente oltre la tolleranza: si smette di imporre il volume. */
    STOP_USER,

    /** Finestra scaduta: sorveglianza finita. */
    EXPIRED,
}

/**
 * Stato della sorveglianza del volume (Piano N° 11), solo in memoria: connessione e
 * dispositivo a cui appartiene, indice target (già min(scelto, tetto N° 29)), ultimo indice
 * osservato, scadenza (elapsedRealtime), ripristini già fatti e se l'utente ha cambiato il
 * volume a passi ([userStopped]: non si reimpone più, si osserva solo fino a fine finestra
 * per l'eventuale salvataggio) o con un solo passo entro la tolleranza ([stepChangeSeen]).
 * [systemIndex] è il volume letto prima della prima applicazione della connessione (quello
 * che Android ripristina da solo); [exactChannel] dice che è arrivato almeno un evento esatto
 * del volume; [unexplainedSinceMs] è dall'ora in cui una lettura raggruppata non spiegata da
 * un evento esatto aspetta di essere classificata; [lastReapplyAtMs] e [reapplyDue] regolano
 * la distanza minima tra due reimpostazioni.
 */
data class VolumeGuardState(
    val connectionId: Long,
    val outputKey: DeviceKey?,
    val targetIndex: Int,
    val lastObservedIndex: Int,
    val endsAtMs: Long,
    val reapplies: Int = 0,
    val userStopped: Boolean = false,
    val stepChangeSeen: Boolean = false,
    val systemIndex: Int? = null,
    val exactChannel: Boolean = false,
    val unexplainedSinceMs: Long? = null,
    val lastReapplyAtMs: Long? = null,
    val reapplyDue: Boolean = false,
    /**
     * Finestra sul punto di partenza della salita graduale (Piano N° 28, musica ferma alla
     * connessione): [targetIndex] è target − 2 e questo è il target vero, che resta quello del
     * profilo ([VolumeGuardPolicy.profileTargetIndex]); mai salvato nel profilo.
     */
    val rampTargetIndex: Int? = null,
)

data class VolumeGuardDecision(val state: VolumeGuardState, val action: VolumeGuardAction)

/**
 * Sorveglianza del volume dopo la connessione (Piano N° 11), pura e testata.
 *
 * Alla connessione l'uscita si deve stabilizzare: la prima applicazione del volume di quella
 * connessione aspetta [SETTLE_MS] dalla connessione ([settleDelayMs]), poi per [WINDOW_MS]
 * il servizio osserva il volume e classifica ogni cambio. Android non dice chi ha cambiato il
 * volume, quindi la distinzione è per forma del cambio, dichiarata onestamente:
 * - entro ±[TOLERANCE] dal target: tollerato (ritardo di riporto Bluetooth o un solo tocco
 *   dei tasti), non si reimpone nulla;
 * - evento esatto ([onExactChange], dal broadcast del volume, un evento per ogni cambio): di
 *   un solo indice è l'utente coi tasti anche se rapidi o tenuti premuti, di più è il sistema
 *   che ripristina il suo volume (es. autoradio a 100% contro profilo 60%): si reimposta;
 * - lettura raggruppata ([onObserved], observer o rilettura, che unisce più pressioni): con il
 *   canale esatto attivo aspetta [READING_GRACE_MS] perché gli eventi esatti la spieghino;
 *   poi è del sistema solo se arriva esattamente a [VolumeGuardState.systemIndex] (il volume che
 *   Android ripristina), altrimenti è dell'utente.
 * Le reimpostazioni distano almeno [REAPPLY_MIN_GAP_MS] e non c'è un numero massimo: a
 * limitarle basta la finestra di [WINDOW_MS].
 *
 * Un cambio a mano con un salto unico (cursore trascinato, manopola dell'auto) può essere
 * reimpostato: è il limite noto di questa distinzione. Il target arriva già col tetto (Piano
 * N° 29) e la salita graduale (Piano N° 28) resta fuori: la finestra si apre a rampa finita.
 */
object VolumeGuardPolicy {

    /** Attesa dopo la connessione prima di applicare il volume: l'instradamento si stabilizza. */
    const val SETTLE_MS = 1_500L

    /** Durata della sorveglianza dopo l'applicazione. */
    const val WINDOW_MS = 4_000L

    /** Tolleranza attorno al target, come la rampa N° 28: ±1 indice non si reimpone. */
    const val TOLERANCE = 1

    /** Attesa di una lettura raggruppata non spiegata, perché gli eventi esatti la spieghino. */
    const val READING_GRACE_MS = 500L

    /** Distanza minima tra due reimpostazioni del target. */
    const val REAPPLY_MIN_GAP_MS = 500L

    /** Flusso musica di Android (AudioManager.STREAM_MUSIC). */
    private const val STREAM_MUSIC = 3

    /** Impostazione di sistema del volume musica, anche per dispositivo («volume_music_bt_a2dp»…). */
    private const val MUSIC_SETTING_PREFIX = "volume_music"

    /**
     * Evento esatto (prima, dopo) dagli extra del broadcast del volume: solo il flusso musica e
     * valori validi, altrimenti null.
     */
    fun exactFromExtras(streamType: Int, prev: Int, new: Int): Pair<Int, Int>? =
        if (streamType == STREAM_MUSIC && prev >= 0 && new >= 0) prev to new else null

    /** true se l'ultimo segmento dell'URI di Settings.System è un volume musica (anche per dispositivo). */
    fun isMusicVolumeSetting(lastPathSegment: String?): Boolean =
        lastPathSegment?.startsWith(MUSIC_SETTING_PREFIX) == true

    /**
     * Quanto manca perché il volume si possa applicare: [SETTLE_MS] dalla connessione
     * ([connectedAtMs] elapsedRealtime, 0 = nessuna connessione nota: nessuna attesa).
     * Connessione già vecchia o orologio indietro: 0.
     */
    fun settleDelayMs(connectedAtMs: Long, nowMs: Long): Long {
        if (connectedAtMs <= 0L) return 0L
        val elapsed = nowMs - connectedAtMs
        return if (elapsed < 0L || elapsed >= SETTLE_MS) 0L else SETTLE_MS - elapsed
    }

    /** Nuova finestra su [targetIndex] appena applicato (o già presente), da [nowMs]. */
    fun start(
        connectionId: Long,
        outputKey: DeviceKey?,
        targetIndex: Int,
        nowMs: Long,
        systemIndex: Int? = null,
        rampTargetIndex: Int? = null,
    ): VolumeGuardState = VolumeGuardState(
        connectionId = connectionId,
        outputKey = outputKey,
        targetIndex = targetIndex,
        lastObservedIndex = targetIndex,
        endsAtMs = nowMs + WINDOW_MS,
        systemIndex = systemIndex,
        rampTargetIndex = rampTargetIndex,
    )

    /** Target del profilo della finestra: quello vero anche sul punto di partenza della salita. */
    fun profileTargetIndex(state: VolumeGuardState): Int = state.rampTargetIndex ?: state.targetIndex

    /**
     * Finestra dopo un intervento nel gap della ri-sincronizzazione del
     * Piano N° 43: al ripristino il volume letto ([intervenedIndex]) non
     * era più il passo [stepIndex] (target − 1, o 1 con target 0), quindi non si è forzato
     * nulla. La finestra parte da quel passo come ultimo
     * osservato, non dal target: con la base al target un passo a mano
     * in giù (target − 2) o i passi in su fino a target + 2 fatti nel
     * gap si leggerebbero come un salto del sistema e [onObserved]
     * li annullerebbe con [VolumeGuardAction.REAPPLY]. Fuori dalla
     * tolleranza l'intervento si marca subito come cambio dell'utente
     * ([VolumeGuardState.userStopped]): la finestra osserva soltanto,
     * mai reimpone, e il servizio blocca le imposizioni successive per
     * la stessa connessione e target come dopo uno STOP_USER. Entro la
     * tolleranza resta la classificazione normale, ma dalla base
     * [stepIndex]. [VolumeGuardState.stepChangeSeen] non si preimposta:
     * target − 2 è un passo dalla base e lo accende in [onObserved]
     * (salvabile a mano), target + 2 è indistinguibile da un salto e
     * non si salva nel profilo, pur restando rispettato.
     */
    fun startAfterNudgeIntervention(
        connectionId: Long,
        outputKey: DeviceKey?,
        targetIndex: Int,
        stepIndex: Int,
        intervenedIndex: Int,
        nowMs: Long,
        systemIndex: Int? = null,
    ): VolumeGuardState = VolumeGuardState(
        connectionId = connectionId,
        outputKey = outputKey,
        targetIndex = targetIndex,
        lastObservedIndex = stepIndex,
        endsAtMs = nowMs + WINDOW_MS,
        userStopped = abs(intervenedIndex - targetIndex) > TOLERANCE,
        systemIndex = systemIndex,
    )

    /**
     * Classifica la lettura raggruppata [observedIndex] a [nowMs] (observer o rilettura). A
     * finestra scaduta [VolumeGuardAction.EXPIRED] senza toccare lo stato (l'ultimo osservato
     * resta quello per l'eventuale salvataggio). Dopo [VolumeGuardState.userStopped] si registra
     * solo l'ultimo valore, senza mai reimporre. Con [final] (ultima lettura) si classifica
     * senza aspettare gli eventi esatti.
     */
    fun onObserved(
        state: VolumeGuardState,
        observedIndex: Int,
        nowMs: Long,
        final: Boolean = false,
    ): VolumeGuardDecision {
        if (nowMs > state.endsAtMs) return VolumeGuardDecision(state, VolumeGuardAction.EXPIRED)
        if (observedIndex == state.lastObservedIndex) {
            val calm = if (state.unexplainedSinceMs != null) state.copy(unexplainedSinceMs = null) else state
            return dueReapply(calm, nowMs, final) ?: VolumeGuardDecision(calm, VolumeGuardAction.IGNORE)
        }
        val step = abs(observedIndex - state.lastObservedIndex) == 1
        if (state.userStopped) {
            // Solo registrato. Un passo singolo conta come cambio dell'utente
            // (un salto no).
            return VolumeGuardDecision(
                state.copy(
                    lastObservedIndex = observedIndex,
                    stepChangeSeen = state.stepChangeSeen || step,
                ),
                VolumeGuardAction.IGNORE,
            )
        }
        if (abs(observedIndex - state.targetIndex) <= TOLERANCE) {
            // Entro la tolleranza: mai reimposto. Un passo singolo si ricorda
            // per l'eventuale salvataggio a fine finestra.
            return VolumeGuardDecision(
                state.copy(
                    lastObservedIndex = observedIndex,
                    stepChangeSeen = state.stepChangeSeen || step,
                    unexplainedSinceMs = null,
                    reapplyDue = false,
                ),
                VolumeGuardAction.IGNORE,
            )
        }
        if (state.exactChannel && !final) {
            // Gli eventi esatti ci sono: la lettura non spiegata aspetta che arrivino.
            val since = state.unexplainedSinceMs
            if (since == null) {
                return VolumeGuardDecision(state.copy(unexplainedSinceMs = nowMs), VolumeGuardAction.IGNORE)
            }
            if (nowMs - since < READING_GRACE_MS) return VolumeGuardDecision(state, VolumeGuardAction.IGNORE)
        }
        // Con gli eventi esatti attivi una lettura che nessun evento spiega è del sistema.
        // Senza, del sistema solo se arriva al suo volume (senza volume noto, o uguale al
        // target, un salto di più di un indice); altrimenti sono tasti raggruppati: dell'utente.
        val system = state.systemIndex?.takeIf { it != state.targetIndex }
        val isSystem = state.exactChannel || (if (system == null) !step else observedIndex == system)
        return if (isSystem) reapply(state, observedIndex, nowMs, force = final) else userStop(state, observedIndex, step)
    }

    /**
     * Classifica un evento esatto del volume ([prev] → [new], dal broadcast, uno per ogni
     * cambio, anche coi tasti tenuti o premuti in fretta): di un indice è l'utente, di più è il
     * sistema. L'evento con [new] uguale all'ultimo osservato è l'eco della nostra applicazione:
     * ignorato senza passo.
     */
    fun onExactChange(state: VolumeGuardState, prev: Int, new: Int, nowMs: Long): VolumeGuardDecision {
        if (nowMs > state.endsAtMs) return VolumeGuardDecision(state, VolumeGuardAction.EXPIRED)
        val s = state.copy(exactChannel = true, unexplainedSinceMs = null)
        if (new == s.lastObservedIndex) return VolumeGuardDecision(s, VolumeGuardAction.IGNORE)
        val step = abs(new - prev) == 1
        if (s.userStopped) {
            return VolumeGuardDecision(
                s.copy(lastObservedIndex = new, stepChangeSeen = s.stepChangeSeen || step),
                VolumeGuardAction.IGNORE,
            )
        }
        if (abs(new - s.targetIndex) <= TOLERANCE) {
            return VolumeGuardDecision(
                s.copy(lastObservedIndex = new, stepChangeSeen = s.stepChangeSeen || step, reapplyDue = false),
                VolumeGuardAction.IGNORE,
            )
        }
        return if (step) userStop(s, new) else reapply(s, new, nowMs)
    }

    /** Un salto di più indici ([step] falso) da una lettura raggruppata non è un passo: mai salvato. */
    private fun userStop(state: VolumeGuardState, to: Int, step: Boolean = true): VolumeGuardDecision = VolumeGuardDecision(
        state.copy(
            lastObservedIndex = to,
            userStopped = true,
            stepChangeSeen = step,
            unexplainedSinceMs = null,
            reapplyDue = false,
        ),
        VolumeGuardAction.STOP_USER,
    )

    /**
     * Salto del sistema a [to]: reimposta il target, ma non prima di [REAPPLY_MIN_GAP_MS]
     * dall'ultima reimpostazione; troppo presto si ricorda ([VolumeGuardState.reapplyDue]) e
     * si reimposta alla prima lettura utile. Il passo precedente dell'utente non spiega più il
     * valore finale, quindi non lo si salva come volume cambiato a mano.
     */
    private fun reapply(state: VolumeGuardState, to: Int, nowMs: Long, force: Boolean = false): VolumeGuardDecision {
        val last = state.lastReapplyAtMs
        if (!force && last != null && nowMs - last < REAPPLY_MIN_GAP_MS) {
            return VolumeGuardDecision(
                state.copy(
                    lastObservedIndex = to,
                    reapplyDue = true,
                    stepChangeSeen = false,
                    unexplainedSinceMs = null,
                ),
                VolumeGuardAction.IGNORE,
            )
        }
        return VolumeGuardDecision(
            state.copy(
                lastObservedIndex = state.targetIndex,
                reapplies = state.reapplies + 1,
                lastReapplyAtMs = nowMs,
                reapplyDue = false,
                stepChangeSeen = false,
                unexplainedSinceMs = null,
            ),
            VolumeGuardAction.REAPPLY,
        )
    }

    /** Reimpostazione rimandata che ora può partire (o che non serve più; con [final] sempre), altrimenti null. */
    private fun dueReapply(state: VolumeGuardState, nowMs: Long, final: Boolean): VolumeGuardDecision? {
        if (!state.reapplyDue) return null
        if (state.userStopped || abs(state.lastObservedIndex - state.targetIndex) <= TOLERANCE) {
            return VolumeGuardDecision(state.copy(reapplyDue = false), VolumeGuardAction.IGNORE)
        }
        val last = state.lastReapplyAtMs
        if (!final && last != null && nowMs - last < REAPPLY_MIN_GAP_MS) return null
        return reapply(state, state.lastObservedIndex, nowMs, force = final)
    }

    /**
     * true se a fine finestra (o a chiusura anticipata) il volume dell'utente va salvato
     * come nuovo volume del dispositivo: solo con l'opzione del profilo accesa
     * ([saveEnabled]), solo se il cambio era a passi (utente, non un salto del sistema:
     * ogni salto classificato del sistema azzera [VolumeGuardState.stepChangeSeen], così
     * un tasto seguito dai salti del sistema non salva il volume del sistema) e solo se il valore finale è diverso dal target;
     * mai dalla finestra sul punto di partenza della salita ([VolumeGuardState.rampTargetIndex]).
     */
    fun shouldSave(state: VolumeGuardState, saveEnabled: Boolean): Boolean =
        saveEnabled && state.stepChangeSeen && state.lastObservedIndex != state.targetIndex &&
            state.rampTargetIndex == null

    /**
     * true se un cambio a mano in finestra blocca le applicazioni successive per la stessa
     * connessione, dispositivo e target («smettere» del Piano N° 11, anche con volume
     * «sempre»): nuova connessione o target cambiato dall'utente riprendono come prima.
     * Il dispositivo è lo stesso anche se rinominato (stessi ultimi 2 byte
     * dell'indirizzo, come `matchesKey` nel servizio).
     */
    fun blocksApply(
        stoppedConnectionId: Long?,
        stoppedKey: DeviceKey?,
        stoppedTargetIndex: Int?,
        connectionId: Long,
        outputKey: DeviceKey?,
        targetIndex: Int,
    ): Boolean =
        stoppedConnectionId != null && stoppedConnectionId == connectionId &&
            sameKey(stoppedKey, outputKey) && stoppedTargetIndex == targetIndex

    /** Stesso dispositivo, anche rinominato: chiave uguale o stessi tipo e indirizzo noto. */
    private fun sameKey(a: DeviceKey?, b: DeviceKey?): Boolean {
        if (a == null || b == null) return false
        return a == b || (a.kind == b.kind && a.addr.isNotEmpty() && a.addr == b.addr)
    }
}

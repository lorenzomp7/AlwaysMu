package com.alwaysmu.app

import kotlin.math.abs

/** Esito di un'osservazione del volume durante la finestra di sorveglianza (Piano N° 11). */
enum class VolumeGuardAction {
    /** Nessun cambio rilevante (o cambio a passi entro la tolleranza): si continua a sorvegliare. */
    IGNORE,

    /** Salto improvviso lontano dal target: è il sistema che ripristina il suo volume, si reimposta. */
    REAPPLY,

    /** Cambio a passi oltre la tolleranza: è l'utente, si smette di imporre il volume. */
    STOP_USER,

    /** Troppi ripristini di fila: si smette di contendere il volume al sistema. */
    STOP_LIMIT,

    /** Finestra scaduta: sorveglianza finita. */
    EXPIRED,
}

/**
 * Stato della sorveglianza del volume (Piano N° 11), solo in memoria: connessione e
 * dispositivo a cui appartiene, indice target (già min(scelto, tetto N° 29)), ultimo indice
 * osservato, scadenza (elapsedRealtime), ripristini già fatti e se l'utente ha cambiato il
 * volume a passi ([userStopped]: non si reimpone più, si osserva solo fino a fine finestra
 * per l'eventuale salvataggio) o con un solo passo entro la tolleranza ([stepChangeSeen]).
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
)

data class VolumeGuardDecision(val state: VolumeGuardState, val action: VolumeGuardAction)

/**
 * Sorveglianza del volume dopo la connessione (Piano N° 11), pura e testata.
 *
 * Alla connessione l'uscita si deve stabilizzare: la prima applicazione del volume di quella
 * connessione aspetta [SETTLE_MS] dalla connessione ([settleDelayMs]), poi per [WINDOW_MS]
 * il servizio osserva il volume (ContentObserver su Settings.System più riletture nella sola
 * finestra) e classifica ogni cambio con [onObserved]. Android non dice chi ha cambiato il
 * volume, quindi la distinzione è per forma del cambio, dichiarata onestamente:
 * - entro ±[TOLERANCE] dal target: tollerato (ritardo di riporto Bluetooth o un solo tocco
 *   dei tasti), non si reimpone nulla;
 * - a passi di un indice alla volta oltre la tolleranza: è l'utente coi tasti, si smette
 *   ([VolumeGuardAction.STOP_USER]) e il volume resta il suo per questa connessione;
 * - un salto improvviso di più di un indice lontano dal target: è il sistema che ripristina
 *   il volume salvato del dispositivo (es. autoradio a 100% contro profilo 60%), si reimposta
 *   il target, al massimo [MAX_REAPPLIES] volte per non contendere all'infinito.
 *
 * Un cambio a mano con un salto unico (cursore trascinato, manopola dell'auto) può quindi
 * essere reimpostato una volta: è il limite noto di questa distinzione, da verificare sul
 * Pixel. Il target arriva già col tetto (Piano N° 29) e la salita graduale (Piano N° 28)
 * resta fuori: la finestra si apre a rampa finita.
 */
object VolumeGuardPolicy {

    /** Attesa dopo la connessione prima di applicare il volume: l'instradamento si stabilizza. */
    const val SETTLE_MS = 1_500L

    /** Durata della sorveglianza dopo l'applicazione. */
    const val WINDOW_MS = 4_000L

    /** Tolleranza attorno al target, come la rampa N° 28: ±1 indice non si reimpone. */
    const val TOLERANCE = 1

    /** Ripristini massimi nella finestra: oltre, il sistema vince e si smette. */
    const val MAX_REAPPLIES = 3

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
    ): VolumeGuardState = VolumeGuardState(
        connectionId = connectionId,
        outputKey = outputKey,
        targetIndex = targetIndex,
        lastObservedIndex = targetIndex,
        endsAtMs = nowMs + WINDOW_MS,
    )

    /**
     * Finestra dopo un intervento nel gap della ri-sincronizzazione del
     * Piano N° 43: al ripristino il volume letto ([intervenedIndex]) non
     * era più il passo abbassato target − 1, quindi non si è forzato
     * nulla. La finestra parte da quel passo abbassato come ultimo
     * osservato, non dal target: con la base al target un passo a mano
     * in giù (target − 2) o i passi in su fino a target + 2 fatti nel
     * gap si leggerebbero come un salto del sistema e [onObserved]
     * li annullerebbe con [VolumeGuardAction.REAPPLY]. Fuori dalla
     * tolleranza l'intervento si marca subito come cambio dell'utente
     * ([VolumeGuardState.userStopped]): la finestra osserva soltanto,
     * mai reimpone, e il servizio blocca le imposizioni successive per
     * la stessa connessione e target come dopo uno STOP_USER. Entro la
     * tolleranza resta la classificazione normale, ma dalla base
     * target − 1. [VolumeGuardState.stepChangeSeen] non si preimposta:
     * target − 2 è un passo dalla base e lo accende in [onObserved]
     * (salvabile a mano), target + 2 è indistinguibile da un salto e
     * non si salva nel profilo, pur restando rispettato.
     */
    fun startAfterNudgeIntervention(
        connectionId: Long,
        outputKey: DeviceKey?,
        targetIndex: Int,
        intervenedIndex: Int,
        nowMs: Long,
    ): VolumeGuardState = VolumeGuardState(
        connectionId = connectionId,
        outputKey = outputKey,
        targetIndex = targetIndex,
        lastObservedIndex = targetIndex - 1,
        endsAtMs = nowMs + WINDOW_MS,
        userStopped = abs(intervenedIndex - targetIndex) > TOLERANCE,
    )

    /**
     * Classifica l'indice osservato [observedIndex] a [nowMs]. A finestra scaduta
     * [VolumeGuardAction.EXPIRED] senza toccare lo stato (l'ultimo osservato resta quello
     * per l'eventuale salvataggio). Dopo [VolumeGuardState.userStopped] si registra solo
     * l'ultimo valore, senza mai reimporre.
     */
    fun onObserved(state: VolumeGuardState, observedIndex: Int, nowMs: Long): VolumeGuardDecision {
        if (nowMs > state.endsAtMs) return VolumeGuardDecision(state, VolumeGuardAction.EXPIRED)
        if (observedIndex == state.lastObservedIndex) {
            return VolumeGuardDecision(state, VolumeGuardAction.IGNORE)
        }
        val step = abs(observedIndex - state.lastObservedIndex) == 1
        if (state.userStopped) {
            // Solo registrato. Un passo singolo conta come cambio dell'utente
            // anche dopo STOP_LIMIT (dove il salto del sistema ha azzerato
            // [VolumeGuardState.stepChangeSeen]); un salto no.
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
                ),
                VolumeGuardAction.IGNORE,
            )
        }
        if (step) {
            return VolumeGuardDecision(
                state.copy(lastObservedIndex = observedIndex, userStopped = true, stepChangeSeen = true),
                VolumeGuardAction.STOP_USER,
            )
        }
        // Salto del sistema: un eventuale passo precedente dell'utente non
        // spiega più il valore finale, quindi non deve farlo salvare come
        // volume cambiato a mano (tasto entro la tolleranza, poi salti del
        // sistema fino a STOP_LIMIT: il valore rimasto è del sistema).
        if (state.reapplies >= MAX_REAPPLIES) {
            return VolumeGuardDecision(
                state.copy(
                    lastObservedIndex = observedIndex,
                    userStopped = true,
                    stepChangeSeen = false,
                ),
                VolumeGuardAction.STOP_LIMIT,
            )
        }
        return VolumeGuardDecision(
            state.copy(
                lastObservedIndex = state.targetIndex,
                reapplies = state.reapplies + 1,
                stepChangeSeen = false,
            ),
            VolumeGuardAction.REAPPLY,
        )
    }


    /**
     * true se a fine finestra (o a chiusura anticipata) il volume dell'utente va salvato
     * come nuovo volume del dispositivo: solo con l'opzione del profilo accesa
     * ([saveEnabled]), solo se il cambio era a passi (utente, non un salto del sistema:
     * ogni salto classificato del sistema azzera [VolumeGuardState.stepChangeSeen], così
     * un tasto seguito dai salti del sistema fino a STOP_LIMIT non salva il volume del
     * sistema) e solo se il valore finale è diverso dal target.
     */
    fun shouldSave(state: VolumeGuardState, saveEnabled: Boolean): Boolean =
        saveEnabled && state.stepChangeSeen && state.lastObservedIndex != state.targetIndex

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

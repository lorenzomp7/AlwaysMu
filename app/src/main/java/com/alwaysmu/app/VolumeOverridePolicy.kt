package com.alwaysmu.app

data class VolumeOverrideState(
    val outputKey: DeviceKey? = null,
    val connectionId: Long = 0L,
    val targetIndex: Int? = null,
    val expectedIndex: Int? = null,
    val userOverride: Boolean = false,
    /**
     * Punto di partenza della rampa impostato prima del play (Piano N° 28,
     * [VolumeOverridePolicy.onRampPreStart]): la salita al target è ancora da fare.
     */
    val rampPending: Boolean = false,
)

data class VolumeOverridePlan(
    val state: VolumeOverrideState,
    val shouldApply: Boolean,
)

/**
 * Rileva le modifiche manuali al volume e le rispetta fino al cambio di uscita, connessione o
 * target, ma solo con la scelta «solo all'avvio» ([enforceVolume] false). Con «sempre»
 * ([enforceVolume] true) il volume si impone a ogni controllo, come prima, salvo il
 * cambio a mano a passi nella finestra di sorveglianza del Piano N° 11, che il
 * servizio blocca a parte ([VolumeGuardPolicy.blocksApply]).
 */
object VolumeOverridePolicy {
    fun plan(
        state: VolumeOverrideState,
        outputKey: DeviceKey?,
        connectionId: Long,
        targetIndex: Int,
        currentIndex: Int,
        enforceVolume: Boolean = false,
        /**
         * Tolleranza ±1 sul punto di partenza della rampa (Bluetooth che riporta pre ± 1): solo
         * vicino all'impostazione, da finishPlaying nel tentativo. Nella ripresa dopo la fine del
         * tentativo false: uno scarto di 1 è più probabilmente un tasto premuto.
         */
        tolerantPending: Boolean = true,
    ): VolumeOverridePlan {
        if (enforceVolume) {
            // «Sempre»: nessun cambio a mano rispettato qui, il volume torna al target a ogni controllo.
            val kept = VolumeOverrideState(
                outputKey = outputKey,
                connectionId = connectionId,
                targetIndex = targetIndex,
                expectedIndex = targetIndex.takeIf { currentIndex == it },
            )
            return VolumeOverridePlan(kept, shouldApply = currentIndex != targetIndex)
        }
        val scopeChanged = state.outputKey != outputKey ||
            state.connectionId != connectionId ||
            state.targetIndex != targetIndex
        if (scopeChanged) {
            val fresh = VolumeOverrideState(
                outputKey = outputKey,
                connectionId = connectionId,
                targetIndex = targetIndex,
                expectedIndex = targetIndex.takeIf { currentIndex == it },
            )
            return VolumeOverridePlan(fresh, shouldApply = currentIndex != targetIndex)
        }
        if (state.userOverride) return VolumeOverridePlan(state, shouldApply = false)
        val expected = state.expectedIndex
        if (state.rampPending) {
            // Dopo il punto di partenza della rampa (Piano N° 28): se il volume è ancora lì la
            // salita va fatta; se è cambiato è un cambio a mano e si rispetta.
            val cleared = state.copy(rampPending = false)
            // «Ancora lì» anche entro la tolleranza del Bluetooth che riporta pre ± 1, purché
            // sotto il target: non è un cambio a mano.
            val stillThere = expected == currentIndex || (
                tolerantPending && expected != null &&
                    kotlin.math.abs(currentIndex - expected) <= VolumeRampPolicy.TOLERANCE &&
                    currentIndex < targetIndex
                )
            // Già al target (il Bluetooth ci è arrivato da solo): salita fatta, nessun cambio a mano.
            if (currentIndex == targetIndex) {
                return VolumeOverridePlan(cleared.copy(expectedIndex = targetIndex), shouldApply = false)
            }
            return if (stillThere) {
                VolumeOverridePlan(cleared, shouldApply = currentIndex != targetIndex)
            } else {
                VolumeOverridePlan(cleared.copy(userOverride = true), shouldApply = false)
            }
        }
        if (expected != null && currentIndex != expected) {
            val overridden = state.copy(userOverride = true)
            return VolumeOverridePlan(overridden, shouldApply = false)
        }
        if (expected == null && currentIndex == targetIndex) {
            return VolumeOverridePlan(state.copy(expectedIndex = targetIndex), shouldApply = false)
        }
        return VolumeOverridePlan(state, shouldApply = expected == null)
    }

    fun onApplied(state: VolumeOverrideState): VolumeOverrideState =
        state.copy(expectedIndex = state.targetIndex, rampPending = false)

    /**
     * Volume corrente abbassato al tetto (Piano N° 29), da chiamare solo se l'applicazione è
     * riuscita: l'indice atteso diventa quello del tetto, così l'abbassamento non si legge come
     * un cambio a mano e un volume sotto il tetto alzato o abbassato a mano resta rispettato
     * (sopra il tetto lo riabbassa il tetto a ogni controllo). Il resto dello stato non cambia.
     */
    fun onCapped(state: VolumeOverrideState, capIndex: Int): VolumeOverrideState =
        state.copy(expectedIndex = capIndex, rampPending = false)

    /**
     * Passo della salita graduale riuscito (Piano N° 28, [VolumeRampPolicy]):
     * l'indice atteso diventa quello del passo, così la salita stessa non si
     * legge come un cambio a mano e un cambio vero durante la rampa resta
     * riconoscibile ([VolumeRampPolicy.shouldAbort]). All'ultimo passo
     * l'atteso è il target, come [onApplied]. Il resto dello stato non cambia.
     */
    fun onRampStep(state: VolumeOverrideState, stepIndex: Int): VolumeOverrideState =
        state.copy(expectedIndex = stepIndex, rampPending = false)

    /**
     * Punto di partenza della rampa impostato (o già raggiunto) prima del play (Piano N° 28,
     * [VolumeRampPolicy.preStartIndex]): l'atteso è [preIndex] e la salita resta da fare, così
     * il [plan] dopo PLAYING la fa partire anche con «solo all'avvio» se il volume è ancora lì.
     */
    fun onRampPreStart(state: VolumeOverrideState, preIndex: Int): VolumeOverrideState =
        state.copy(expectedIndex = preIndex, rampPending = true)

    /**
     * Salita graduale fermata senza un cambio a mano (Piano N° 28): un passo
     * rifiutato da Android ([MusicController.applyVolumeIndex] false) oppure
     * l'opt-in spento a rampa in corso. L'indice atteso si azzera e
     * [VolumeOverrideState.userOverride] non si segna, così al prossimo
     * controllo o tentativo il piano torna ad applicare il target (a passi se
     * l'opt-in è acceso, subito se è spento), come dopo un'applicazione
     * immediata fallita; se nel frattempo il volume è già al target il piano
     * lo osserva senza applicare. Il resto dello stato non cambia.
     */
    fun onRampRetryableStop(state: VolumeOverrideState): VolumeOverrideState =
        state.copy(expectedIndex = null, rampPending = false)

    /**
     * Stato dopo la cancellazione della ri-sincronizzazione Bluetooth
     * (Piano N° 43) decisa sul dispositivo del pending, subito se era
     * attivo o al suo ritorno dopo un lampo o un cambio di instradamento
     * (la lettura dell'uscita di ripiego non decide mai): se lì il volume
     * è ancora il passo abbassato target − 1 l'atteso si azzera senza
     * cambio a mano permanente, così il prossimo controllo sullo stesso
     * ambito riapplica il target (senza un secondo nudge: la marcatura
     * della prima sorveglianza resta nel servizio); se è diverso
     * qualcuno è intervenuto e l'atteso resta target − 1, così [plan] lo
     * legge come cambio a mano e lo rispetta. L'ambito è sempre quello
     * del pending, anche se nel frattempo un controllo sull'uscita di
     * ripiego ha sovrascritto lo stato: la protezione dell'intervento
     * precedente allo scollegamento non si perde.
     */
    fun afterCancelledNudgeReturn(
        outputKey: DeviceKey?,
        connectionId: Long,
        targetIndex: Int,
        currentIndex: Int,
    ): VolumeOverrideState = VolumeOverrideState(
        outputKey = outputKey,
        connectionId = connectionId,
        targetIndex = targetIndex,
        expectedIndex = if (currentIndex == targetIndex - 1) null else targetIndex - 1,
        userOverride = false,
    )
}

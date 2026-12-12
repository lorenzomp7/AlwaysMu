package com.alwaysmu.app

data class VolumeOverrideState(
    val outputKey: DeviceKey? = null,
    val connectionId: Long = 0L,
    val targetIndex: Int? = null,
    val expectedIndex: Int? = null,
    val userOverride: Boolean = false,
)

data class VolumeOverridePlan(
    val state: VolumeOverrideState,
    val shouldApply: Boolean,
)

/**
 * Rileva le modifiche manuali al volume e le rispetta fino al cambio di uscita, connessione o
 * target, ma solo con «Mantieni questo volume ad ogni controllo» spento (il volume si imposta
 * all'avvio della musica). Con [enforceVolume] il volume si impone sempre, come prima.
 */
object VolumeOverridePolicy {
    fun plan(
        state: VolumeOverrideState,
        outputKey: DeviceKey?,
        connectionId: Long,
        targetIndex: Int,
        currentIndex: Int,
        enforceVolume: Boolean = false,
    ): VolumeOverridePlan {
        if (enforceVolume) {
            // «Mantieni»: nessun cambio a mano rispettato, il volume torna al target a ogni controllo.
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
        state.copy(expectedIndex = state.targetIndex)

    /**
     * Volume corrente abbassato al tetto (Piano N° 29), da chiamare solo se l'applicazione è
     * riuscita: l'indice atteso diventa quello del tetto, così l'abbassamento non si legge come
     * un cambio a mano e un volume sotto il tetto alzato o abbassato a mano resta rispettato
     * (sopra il tetto lo riabbassa il tetto a ogni controllo). Il resto dello stato non cambia.
     */
    fun onCapped(state: VolumeOverrideState, capIndex: Int): VolumeOverrideState =
        state.copy(expectedIndex = capIndex)
}

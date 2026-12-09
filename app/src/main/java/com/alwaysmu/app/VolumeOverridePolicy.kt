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

/** Rileva le modifiche manuali al volume e le rispetta fino al cambio di uscita o di target. */
object VolumeOverridePolicy {
    fun plan(
        state: VolumeOverrideState,
        outputKey: DeviceKey?,
        connectionId: Long,
        targetIndex: Int,
        currentIndex: Int,
    ): VolumeOverridePlan {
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
}

package com.alwaysmu.app

/** Volume e uscita finti per i test JVM. */
class FakeVolumeHardware(
    var index: Int = 0,
    var max: Int = 25,
    var fixed: Boolean = false,
    var inCall: Boolean = false,
    var kind: OutputKind = OutputKind.SPEAKER,
    var routedKey: DeviceKey? = null,
    var refuseApply: Boolean = false,
) : VolumeHardware {

    val applied = mutableListOf<Int>()

    override fun currentVolumeIndex(): Int = index

    override fun applyVolumeIndex(index: Int): Boolean {
        applied.add(index.coerceIn(0, max))
        if (refuseApply) return false
        this.index = index.coerceIn(0, max)
        return true
    }

    override fun applyVolume(percent: Int): Boolean = applyVolumeIndex(VolumeMath.indexFor(percent, max))

    override fun volumeIndexFor(percent: Int): Int = VolumeMath.indexFor(percent, max)

    override fun maxVolumeIndex(): Int = max

    override fun isVolumeFixed(): Boolean = fixed

    override fun isInCall(): Boolean = inCall

    override fun currentOutputKind(): OutputKind = kind

    override fun activeOutputKey(kind: OutputKind, lastConnected: DeviceKey?): DeviceKey? =
        routedKey ?: lastConnected
}

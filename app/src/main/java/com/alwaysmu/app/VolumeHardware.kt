package com.alwaysmu.app

/**
 * Volume e uscita audio come li vede la logica del volume (Piano N° 69, passo 1): lo implementa
 * [MusicController], nei test un finto. Senza dipendenze Android.
 */
interface VolumeHardware {
    fun currentVolumeIndex(): Int
    fun applyVolumeIndex(index: Int): Boolean
    fun applyVolume(percent: Int): Boolean
    fun volumeIndexFor(percent: Int): Int
    fun maxVolumeIndex(): Int
    fun isVolumeFixed(): Boolean
    fun isInCall(): Boolean
    fun currentOutputKind(): OutputKind
    fun activeOutputKey(kind: OutputKind, lastConnected: DeviceKey?): DeviceKey?
}

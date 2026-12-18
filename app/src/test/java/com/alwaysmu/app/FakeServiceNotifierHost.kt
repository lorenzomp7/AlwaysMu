package com.alwaysmu.app

/**
 * Host finto di [ServiceNotifier]: valori modificabili e registro ordinato di ciò che il notifier
 * chiede ([notified] le righe inviate alla notifica, [events] anche le scritture di `lastStatus`
 * e le letture del testo del volume fisso).
 */
class FakeServiceNotifierHost : ServiceNotifierHost {
    override var serviceEnabled: Boolean = true
    var volumeFixed = false
    var volumeFixedNote = "Volume fisso"

    val events = mutableListOf<String>()
    val notified = mutableListOf<String>()
    var volumeFixedTextReads = 0

    override var lastStatus: String = ""
        set(value) {
            field = value
            events.add("lastStatus")
        }

    override fun isVolumeFixed(): Boolean = volumeFixed

    override fun volumeFixedText(): String {
        volumeFixedTextReads++
        return volumeFixedNote
    }

    override fun notifyStatus(line: String) {
        notified.add(line)
        events.add("notifyStatus")
    }
}

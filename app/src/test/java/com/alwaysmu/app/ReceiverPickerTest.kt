package com.alwaysmu.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Ricevitore MEDIA_BUTTON a cui inviare il tasto all'app: solo esportati (Piano N° 35). */
class ReceiverPickerTest {

    private val tidal = "com.aspiro.tidal"
    private val amazon = "com.amazon.mp3"

    @Test
    fun `ricevitore esportato scelto`() {
        val r = ReceiverCandidate(amazon, "com.amazon.mp3.MediaButtonReceiver", exported = true, permission = null)
        assertEquals(r, ReceiverPicker.pick(listOf(r), amazon))
    }

    @Test
    fun `solo ricevitore non esportato come Tidal nessuno`() {
        val r = ReceiverCandidate(tidal, "ExtendedMediaButtonReceiver", exported = false, permission = null)
        assertNull(ReceiverPicker.pick(listOf(r), tidal))
    }

    @Test
    fun `nessun ricevitore come Apple Music nessuno`() {
        assertNull(ReceiverPicker.pick(emptyList(), "com.apple.android.music"))
    }

    @Test
    fun `primo non esportato secondo esportato scelto il secondo`() {
        val hidden = ReceiverCandidate(amazon, "A", exported = false, permission = null)
        val open = ReceiverCandidate(amazon, "B", exported = true, permission = null)
        assertEquals(open, ReceiverPicker.pick(listOf(hidden, open), amazon))
    }

    @Test
    fun `ricevitore di un altro pacchetto ignorato`() {
        val other = ReceiverCandidate("org.altro", "R", exported = true, permission = null)
        assertNull(ReceiverPicker.pick(listOf(other), amazon))
    }

    @Test
    fun `ricevitore esportato con permesso richiesto saltato`() {
        val guarded = ReceiverCandidate(amazon, "A", exported = true, permission = "org.esempio.PERMESSO")
        val open = ReceiverCandidate(amazon, "B", exported = true, permission = null)
        assertNull(ReceiverPicker.pick(listOf(guarded), amazon))
        assertEquals(open, ReceiverPicker.pick(listOf(guarded, open), amazon))
    }
}

package com.alwaysmu.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** «Annulla» di «Ferma» (Piano N° 60): [SnoozePolicy.restoreAfterUndo]. */
class SnoozeUndoTest {

    private val now = 10_000_000L

    private fun timed(until: Long, auto: Boolean = false, boot: Int = 7) =
        SnoozeSnapshot(until, untilReconnect = false, isAuto = auto, boot = boot)

    @Test
    fun `pausa a tempo ancora valida torna com'era, anche automatica`() {
        val snap = timed(now + 5 * 60_000L, auto = true)
        assertEquals(snap, SnoozePolicy.restoreAfterUndo(snap, now, currentBoot = 7))
    }

    @Test
    fun `pausa a tempo scaduta o al limite non torna`() {
        assertNull(SnoozePolicy.restoreAfterUndo(timed(now - 1L), now, 7))
        assertNull(SnoozePolicy.restoreAfterUndo(timed(now), now, 7))
    }

    @Test
    fun `nessuna pausa prima di Ferma, niente da rimettere`() {
        assertNull(SnoozePolicy.restoreAfterUndo(timed(0L, boot = -1), now, 7))
    }

    @Test
    fun `pausa stantia o di un altro boot non torna`() {
        assertNull(SnoozePolicy.restoreAfterUndo(timed(now + 3 * 60 * 60_000L), now, 7))
        assertNull(SnoozePolicy.restoreAfterUndo(timed(now + 60_000L, boot = 6), now, 7))
        val reconnect = SnoozeSnapshot(0L, untilReconnect = true, isAuto = false, boot = 6)
        assertNull(SnoozePolicy.restoreAfterUndo(reconnect, now, 7))
    }

    @Test
    fun `fino alla connessione torna se dello stesso boot o boot sconosciuto`() {
        val same = SnoozeSnapshot(0L, untilReconnect = true, isAuto = false, boot = 7)
        assertEquals(same, SnoozePolicy.restoreAfterUndo(same, now, 7))
        val unknown = same.copy(boot = -1)
        assertEquals(unknown, SnoozePolicy.restoreAfterUndo(unknown, now, 7))
        assertEquals(same, SnoozePolicy.restoreAfterUndo(same, now, -1))
    }
}

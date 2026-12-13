package com.alwaysmu.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PendingCommitTest {

    @Test
    fun `chiusura senza annulla compie l'azione una volta sola`() {
        val p = PendingCommit()
        var n = 0
        p.arm(1) { n++ }
        assertTrue(p.isArmed)
        p.onDismissed(1, byAction = false)
        p.onDismissed(1, byAction = false)
        assertFalse(p.flush())
        assertEquals(1, n)
        assertFalse(p.isArmed)
    }

    @Test
    fun `flush compie subito e la chiusura dopo non ripete`() {
        val p = PendingCommit()
        var n = 0
        p.arm(1) { n++ }
        assertTrue(p.flush())
        p.onDismissed(1, byAction = false)
        assertEquals(1, n)
    }

    @Test
    fun `annulla della propria snackbar toglie l'azione`() {
        val p = PendingCommit()
        var n = 0
        p.arm(1) { n++ }
        assertTrue(p.cancel(1))
        p.onDismissed(1, byAction = true)
        assertFalse(p.flush())
        assertEquals(0, n)
    }

    @Test
    fun `annulla di una snackbar vecchia non tocca l'azione della nuova`() {
        val p = PendingCommit()
        var vecchia = 0
        var nuova = 0
        p.arm(1) { vecchia++ }
        // La nuova snackbar arma la sua: quella vecchia si compie prima.
        p.arm(2) { nuova++ }
        assertEquals(1, vecchia)
        // «Annulla» e chiusura della vecchia, ancora in uscita: nessun effetto.
        assertFalse(p.cancel(1))
        p.onDismissed(1, byAction = true)
        p.onDismissed(1, byAction = false)
        assertTrue(p.isArmed)
        assertEquals(0, nuova)
        p.onDismissed(2, byAction = false)
        assertEquals(1, nuova)
    }

    @Test
    fun `chiusura per annulla non compie l'azione`() {
        val p = PendingCommit()
        var n = 0
        p.arm(7) { n++ }
        p.onDismissed(7, byAction = true)
        assertFalse(p.isArmed)
        assertEquals(0, n)
    }

    @Test
    fun `azione che arma un'altra azione durante il flush`() {
        val p = PendingCommit()
        var seconda = 0
        p.arm(1) { p.arm(2) { seconda++ } }
        assertTrue(p.flush())
        assertTrue(p.isArmed)
        assertTrue(p.flush())
        assertEquals(1, seconda)
    }

    @Test
    fun `niente armato niente da fare`() {
        val p = PendingCommit()
        assertFalse(p.flush())
        assertFalse(p.cancel(1))
        p.onDismissed(1, byAction = false)
        assertFalse(p.isArmed)
    }
}

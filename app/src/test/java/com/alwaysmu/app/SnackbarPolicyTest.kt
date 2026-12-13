package com.alwaysmu.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SnackbarPolicyTest {

    // ---------- decide: matrice caso × cambiato ----------

    @Test
    fun `solo i tre casi dell'Excel hanno un'azione`() {
        assertEquals(
            listOf(
                SnackbarCase.VOLUME_CHANGE,
                SnackbarCase.SERVICE_STOP,
                SnackbarCase.APP_NOT_RESPONDING,
            ),
            SnackbarCase.entries,
        )
        assertEquals(
            listOf(SnackbarActionKind.UNDO, SnackbarActionKind.RETRY),
            SnackbarActionKind.entries,
        )
    }

    @Test
    fun `invariato nessuna snackbar per nessun caso`() {
        for (case in SnackbarCase.entries) {
            assertNull("$case", SnackbarPolicy.decide(case, changed = false))
        }
    }

    @Test
    fun `volume rilasciato sullo stesso valore nessuna snackbar`() {
        assertNull(SnackbarPolicy.decide(SnackbarCase.VOLUME_CHANGE, changed = false))
    }

    @Test
    fun `cambiato annulla ovunque tranne riprova per l'app che non risponde`() {
        val attese = mapOf(
            SnackbarCase.VOLUME_CHANGE to SnackbarActionKind.UNDO,
            SnackbarCase.SERVICE_STOP to SnackbarActionKind.UNDO,
            SnackbarCase.APP_NOT_RESPONDING to SnackbarActionKind.RETRY,
        )
        assertEquals(SnackbarCase.entries.toSet(), attese.keys)
        for ((case, action) in attese) {
            assertEquals("$case", SnackbarPlan(case, action, 12_000), SnackbarPolicy.decide(case, true))
        }
    }

    @Test
    fun `avvisi informativi quattro secondi, piu brevi di quelli con azione`() {
        assertEquals(4_000, SnackbarPolicy.INFO_DURATION_MS)
        assertTrue(SnackbarPolicy.INFO_DURATION_MS < SnackbarPlan(SnackbarCase.VOLUME_CHANGE, SnackbarActionKind.UNDO).durationMs)
    }

    @Test
    fun `non risponde solo al primo fallimento di una serie`() {
        var series = FailureSeries(failureSeq = 0L, successSeq = 0L)
        val shows = mutableListOf<Boolean>()
        for (f in 1L..3L) {
            val n = SnackbarPolicy.onAttemptSeqs(series, failureSeq = f, successSeq = 0L)
            shows += n.show
            series = n.series
        }
        assertEquals(listOf(true, false, false), shows)
        // Stessi contatori: niente di nuovo.
        assertFalse(SnackbarPolicy.onAttemptSeqs(series, 3L, 0L).show)
    }

    @Test
    fun `successo chiude la serie, il fallimento dopo si mostra`() {
        var series = SnackbarPolicy.onAttemptSeqs(FailureSeries(0L, 0L), 1L, 0L).series
        series = SnackbarPolicy.onAttemptSeqs(series, 1L, 1L).series
        assertFalse(series.shown)
        assertTrue(SnackbarPolicy.onAttemptSeqs(series, 2L, 1L).show)
        // Successo e fallimento nuovi insieme: serie nuova, si mostra.
        val shown = SnackbarPolicy.onAttemptSeqs(FailureSeries(1L, 0L, shown = true), 2L, 1L)
        assertTrue(shown.show)
    }

    @Test
    fun `riprova chiude la serie e un avviso non comparso resta da mostrare`() {
        val shown = SnackbarPolicy.onAttemptSeqs(FailureSeries(0L, 0L), 1L, 0L).series
        assertTrue(shown.shown)
        assertTrue(SnackbarPolicy.onAttemptSeqs(SnackbarPolicy.onRetry(shown), 2L, 0L).show)
        assertTrue(SnackbarPolicy.onAttemptSeqs(SnackbarPolicy.notDisplayed(shown), 2L, 0L).show)
    }

    @Test
    fun `fallimento visto in secondo piano non consuma la serie`() {
        // Primo fallimento arrivato dopo onPause: contatori aggiornati, avviso non mostrato.
        val background = SnackbarPolicy.onAttemptSeqs(FailureSeries(0L, 0L), 1L, 0L)
        assertTrue(background.show)
        val series = SnackbarPolicy.notDisplayed(background.series)
        assertEquals(1L, series.failureSeq)
        // Stessi contatori al ritorno: niente avviso vecchio; il fallimento dopo si mostra.
        assertFalse(SnackbarPolicy.onAttemptSeqs(series, 1L, 0L).show)
        assertTrue(SnackbarPolicy.onAttemptSeqs(series, 2L, 0L).show)
    }

    @Test
    fun `solo successi non mostrano nulla`() {
        val n = SnackbarPolicy.onAttemptSeqs(FailureSeries(0L, 0L), 0L, 5L)
        assertFalse(n.show)
        assertEquals(FailureSeries(0L, 5L, shown = false), n.series)
    }

    @Test
    fun `fallimento nuovo solo se successivo all'ultimo visto`() {
        assertTrue(AttemptNotice.isNew(seq = 3L, lastSeen = 2L))
        assertFalse(AttemptNotice.isNew(seq = 2L, lastSeen = 2L))
        assertFalse(AttemptNotice.isNew(seq = 0L, lastSeen = 0L))
    }

    @Test
    fun `durata predefinita dodici secondi`() {
        assertEquals(12_000, SnackbarPlan(SnackbarCase.VOLUME_CHANGE, SnackbarActionKind.UNDO).durationMs)
        for (case in SnackbarCase.entries) {
            assertEquals("$case", 12_000, SnackbarPolicy.decide(case, true)?.durationMs)
        }
    }
}

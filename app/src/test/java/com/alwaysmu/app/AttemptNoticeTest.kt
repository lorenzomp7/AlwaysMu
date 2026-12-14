package com.alwaysmu.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Piano N° 60 e 67: esiti dei tentativi per l'interfaccia. */
class AttemptNoticeTest {

    @Test
    fun `fallimento aumenta il contatore e ricorda l app`() {
        val before = AttemptNotice.failureSeq
        AttemptNotice.onFailure("Spotify")
        assertEquals(before + 1, AttemptNotice.failureSeq)
        assertEquals("Spotify", AttemptNotice.failureAppLabel)
        assertTrue(AttemptNotice.isNew(AttemptNotice.failureSeq, before))
        assertFalse(AttemptNotice.isNew(AttemptNotice.failureSeq, AttemptNotice.failureSeq))
    }

    @Test
    fun `successo aumenta solo il suo contatore e avvisa gli ascoltatori`() {
        var calls = 0
        val l: () -> Unit = { calls++ }
        AttemptNotice.addListener(l)
        val failures = AttemptNotice.failureSeq
        val before = AttemptNotice.successSeq
        AttemptNotice.onSuccess()
        AttemptNotice.removeListener(l)
        AttemptNotice.onSuccess()
        assertEquals(before + 2, AttemptNotice.successSeq)
        assertEquals(failures, AttemptNotice.failureSeq)
        assertEquals(1, calls)
    }

    @Test
    fun `isNew confronta col valore visto`() {
        assertFalse(AttemptNotice.isNew(0L, 0L))
        assertTrue(AttemptNotice.isNew(3L, 2L))
        assertFalse(AttemptNotice.isNew(2L, 3L))
    }

    @Test
    fun `si segnala solo un esito chiaro dopo almeno un comando`() {
        assertTrue(AttemptNotice.reports(AttemptResult.NO_MUSIC, commanded = true))
        assertTrue(AttemptNotice.reports(AttemptResult.PLAYING, commanded = true))
        assertFalse(AttemptNotice.reports(AttemptResult.NO_MUSIC, commanded = false))
        assertFalse(AttemptNotice.reports(AttemptResult.PLAYING, commanded = false))
        assertFalse(AttemptNotice.reports(AttemptResult.STILL_STARTING, commanded = true))
        assertFalse(AttemptNotice.reports(AttemptResult.CANCELLED, commanded = true))
    }

    @Test
    fun `non risponde - mai dopo un fallimento senza rete`() {
        assertTrue(AttemptNotice.reportsFailure(AttemptResult.NO_MUSIC, commanded = true, offline = false))
        // Stato «Nessuna rete: riprendo quando torna»: nessun «non risponde · Riprova».
        assertFalse(AttemptNotice.reportsFailure(AttemptResult.NO_MUSIC, commanded = true, offline = true))
        assertFalse(AttemptNotice.reportsFailure(AttemptResult.NO_MUSIC, commanded = false, offline = false))
        assertFalse(AttemptNotice.reportsFailure(AttemptResult.PLAYING, commanded = true, offline = false))
        assertFalse(AttemptNotice.reportsFailure(AttemptResult.STILL_STARTING, commanded = true, offline = false))
        assertFalse(AttemptNotice.reportsFailure(AttemptResult.CANCELLED, commanded = true, offline = false))
        // Coerente con isOfflineFailure: nessuna musica, app che aspetta la rete, rete assente.
        val offline = NetworkPolicy.isOfflineFailure(noMusic = true, waitsForNetwork = true, state = NetworkState.OFFLINE)
        assertFalse(AttemptNotice.reportsFailure(AttemptResult.NO_MUSIC, commanded = true, offline = offline))
        val withContent = NetworkPolicy.isOfflineFailure(noMusic = true, waitsForNetwork = false, state = NetworkState.OFFLINE)
        assertTrue(AttemptNotice.reportsFailure(AttemptResult.NO_MUSIC, commanded = true, offline = withContent))
    }

    @Test
    fun `nome del fallimento mai vuoto ne segnaposto della predefinita`() {
        assertEquals("Spotify", AttemptNotice.failureLabel("Spotify"))
        assertEquals(null, AttemptNotice.failureLabel(""))
        assertEquals(null, AttemptNotice.failureLabel("  "))
        assertEquals(null, AttemptNotice.failureLabel(DefaultMusicAppPolicy.KEY))
    }

    @Test
    fun `istantanea atomica e ascoltatore che lancia non ferma gli altri`() {
        var calls = 0
        val bad: () -> Unit = { throw IllegalStateException("x") }
        val good: () -> Unit = { calls++ }
        AttemptNotice.addListener(bad)
        AttemptNotice.addListener(good)
        try {
            AttemptNotice.onFailure("Tidal")
        } finally {
            AttemptNotice.removeListener(bad)
            AttemptNotice.removeListener(good)
        }
        assertEquals(1, calls)
        val f = AttemptNotice.failure
        assertEquals(AttemptNotice.failureSeq, f.seq)
        assertEquals("Tidal", f.appLabel)
        assertEquals(1, notifyEach(listOf(bad, good)))
        assertEquals(2, calls)
    }
}

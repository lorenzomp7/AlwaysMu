package com.alwaysmu.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class SessionErrorPolicyTest {

    @Test
    fun `l errore blocca solo la sessione selezionata`() {
        val sessions = listOf(SessionSnapshot("com.example.selected", PauseDetector.STATE_ERROR, 1L))

        assertTrue(SessionErrorPolicy.isSelectedSessionInError("com.example.selected", sessions))
        assertFalse(SessionErrorPolicy.isSelectedSessionInError("com.example.other", sessions))
        assertFalse(SessionErrorPolicy.isSelectedSessionInError("com.example.playing", sessions))
        assertFalse(SessionErrorPolicy.isSelectedSessionInError(null, sessions))
        assertFalse(
            SessionErrorPolicy.isSelectedSessionInError(
                "com.example.selected",
                listOf(SessionSnapshot("com.example.selected", PauseDetector.STATE_PLAYING, 1L)),
            ),
        )
    }

    @Test
    fun `lerrore annulla solo il tentativo dell app selezionata`() {
        assertTrue(
            SessionErrorPolicy.shouldCancelAttempt(
                sessionPackage = "com.example.selected",
                selectedPackage = "com.example.selected",
                state = PauseDetector.STATE_ERROR,
                attemptInProgress = true,
            ),
        )
        assertFalse(
            SessionErrorPolicy.shouldCancelAttempt(
                sessionPackage = "com.example.selected",
                selectedPackage = "com.example.selected",
                state = PauseDetector.STATE_ERROR,
                attemptInProgress = false,
            ),
        )
        assertFalse(
            SessionErrorPolicy.shouldCancelAttempt(
                sessionPackage = "com.example.other",
                selectedPackage = "com.example.selected",
                state = PauseDetector.STATE_ERROR,
                attemptInProgress = true,
            ),
        )
        assertFalse(
            SessionErrorPolicy.shouldCancelAttempt(
                sessionPackage = "com.example.selected",
                selectedPackage = "com.example.selected",
                state = PauseDetector.STATE_PAUSED,
                attemptInProgress = true,
            ),
        )
        assertFalse(
            SessionErrorPolicy.shouldCancelAttempt(
                sessionPackage = null,
                selectedPackage = null,
                state = PauseDetector.STATE_ERROR,
                attemptInProgress = true,
            ),
        )
    }

    @Test
    fun `un errore finito e poi ripetuto riparte da capo`() {
        val t0 = 1_000_000L
        var since = SessionErrorPolicy.errorSince(true, null, t0)
        since = SessionErrorPolicy.errorSince(false, since, t0 + 10_000L)
        assertNull(since)
        since = SessionErrorPolicy.errorSince(true, since, t0 + 5 * 60_000L)
        assertEquals(t0 + 5 * 60_000L, since)
        // Istante salvato nel futuro (non dovrebbe succedere con elapsedRealtime): riparte da adesso.
        assertEquals(t0, SessionErrorPolicy.errorSince(true, t0 + 60_000L, t0))
    }

    @Test
    fun `messaggio solo dalla sessione scelta in errore sanificato e troncato`() {
        val err = PauseDetector.STATE_ERROR
        assertEquals(
            "Premium richiesto",
            SessionErrorPolicy.messageFor("com.example.selected", "com.example.selected", err, " Premium\nrichiesto "),
        )
        // Altra app, altro stato, app scelta assente: mai il messaggio.
        assertNull(SessionErrorPolicy.messageFor("com.example.selected", "com.example.other", err, "segreto"))
        assertNull(SessionErrorPolicy.messageFor("com.example.selected", "com.example.selected", PauseDetector.STATE_PAUSED, "segreto"))
        assertNull(SessionErrorPolicy.messageFor(null, null, err, "segreto"))
        assertNull(SessionErrorPolicy.messageFor("", "", err, "segreto"))
        assertNull(SessionErrorPolicy.messageFor("com.example.selected", "com.example.selected", err, null))
        assertNull(SessionErrorPolicy.messageFor("com.example.selected", "com.example.selected", err, "  "))
        val long = SessionErrorPolicy.messageFor(
            "com.example.selected", "com.example.selected", err, "y".repeat(500),
        )!!
        assertEquals(FreeTextPolicy.MAX_ERROR_MESSAGE_CHARS, long.codePointCount(0, long.length))
    }

    @Test
    fun `registro codice chiuso e una riga per episodio`() {
        assertEquals("MSG", SessionErrorPolicy.logDetail("Premium richiesto"))
        assertEquals("NONE", SessionErrorPolicy.logDetail(null))
        assertEquals("NONE", SessionErrorPolicy.logDetail(" "))
        assertTrue(SessionErrorPolicy.shouldLogEpisode(null, 1_000L))
        assertFalse(SessionErrorPolicy.shouldLogEpisode(1_000L, 1_000L))
        assertFalse(SessionErrorPolicy.shouldLogEpisode(1_000L, null))
        assertFalse(SessionErrorPolicy.shouldLogEpisode(null, null))
        // La riga ERR si salva e si rilegge senza testo libero; testo formattato senza messaggio.
        val event = LogEvent(1_700_000_000_000L, LogType.SESSION_ERROR, "com.spotify.music", "MSG", 180_000L)
        assertEquals(listOf(event), EventLog.parse(EventLog.write(listOf(event))))
        val text = EventLogFormat.text(event)
        assertTrue(text.contains("Errore segnalato da Spotify"))
        assertTrue(text.contains("messaggio nello stato"))
        val none = EventLogFormat.text(event.copy(detail = "NONE"))
        assertTrue(none.contains("Errore segnalato da Spotify"))
        assertFalse(none.contains("riprovo"))
        assertFalse(none.contains("non riavvio"))
        assertFalse(text.contains("riprovo"))
        assertFalse(text.contains("non riavvio"))
        // Riga nuova (value 0) e riga vecchia (value 180000) si leggono entrambe.
        val fresh = event.copy(value = 0L)
        assertEquals(listOf(event, fresh), EventLog.parse(EventLog.write(listOf(event, fresh))))
        assertEquals(EventLogFormat.text(fresh), text)
    }

    // ---- Piano N° 41: decide(), riprova senza aprire, attese crescenti, segnala ----

    private val min = 60_000L
    private val t0 = 10_000_000L

    private fun st(failures: Int, last: Long = t0, noticeSent: Boolean = false) =
        RelaunchBackoff.State(consecutiveFailures = failures, lastAttemptAtMs = last, noticeSent = noticeSent)

    @Test
    fun `decide senza errore restituisce null`() {
        for (f in 0..6) for (sent in listOf(false, true)) for (dt in listOf(-min, 0L, min, 40 * min)) {
            assertNull(SessionErrorPolicy.decide(false, st(f, noticeSent = sent), t0 + dt))
        }
        assertNull(SessionErrorPolicy.decide(false, RelaunchBackoff.State(), t0))
    }

    @Test
    fun `l errore non scade mai`() {
        for (f in 1..6) {
            val state = st(f, noticeSent = true)
            for (m in 0..(24 * 60)) {
                assertNotNull("f=$f minuto $m", SessionErrorPolicy.decide(true, state, t0 + m * min))
            }
        }
        // Dopo ore di errore l'azione resta una delle tre, mai null e mai un'apertura.
        assertEquals(SessionErrorAction.RETRY, SessionErrorPolicy.decide(true, st(5, noticeSent = true), t0 + 24 * 60 * min))
    }

    @Test
    fun `riprova subito senza tentativi precedenti`() {
        assertEquals(SessionErrorAction.RETRY, SessionErrorPolicy.decide(true, RelaunchBackoff.State(), t0))
        // Orologio tornato indietro: si riprova invece di aspettare per sempre.
        assertEquals(SessionErrorAction.RETRY, SessionErrorPolicy.decide(true, st(3, last = t0), t0 - 1))
        assertEquals(SessionErrorAction.RETRY, SessionErrorPolicy.decide(true, st(2, last = t0), t0 - 10 * min))
    }

    @Test
    fun `attese 1 2 5 15 30 minuti`() {
        val expected = listOf(1, 2, 5, 15, 30, 30)
        for ((i, d) in expected.withIndex()) {
            val f = i + 1
            val state = st(f, noticeSent = true)
            assertEquals("f=$f dentro", SessionErrorAction.WAIT, SessionErrorPolicy.decide(true, state, t0 + d * min - 1))
            assertEquals("f=$f a scadenza", SessionErrorAction.RETRY, SessionErrorPolicy.decide(true, state, t0 + d * min))
            assertEquals("f=$f dopo", SessionErrorAction.RETRY, SessionErrorPolicy.decide(true, state, t0 + d * min + 1))
        }
    }

    @Test
    fun `segnala dopo 5 fallimenti solo durante l attesa e una volta`() {
        val limit = RelaunchBackoff.MAX_FAILURES
        assertEquals(5, limit)
        val inside = t0 + 10 * min
        assertEquals(SessionErrorAction.REPORT, SessionErrorPolicy.decide(true, st(5), inside))
        assertEquals(SessionErrorAction.REPORT, SessionErrorPolicy.decide(true, st(6), inside))
        // Notifica gia mandata: solo attesa.
        assertEquals(SessionErrorAction.WAIT, SessionErrorPolicy.decide(true, st(5, noticeSent = true), inside))
        // A fine attesa si riprova anche se la notifica non e mai stata segnata (notifiche spente).
        assertEquals(SessionErrorAction.RETRY, SessionErrorPolicy.decide(true, st(5), t0 + 30 * min))
        // Con 4 fallimenti dentro l attesa non si segnala ancora.
        assertEquals(SessionErrorAction.WAIT, SessionErrorPolicy.decide(true, st(4), t0 + 10 * min))
    }

    @Test
    fun `sequenza di due ore senza aperture`() {
        // Controlli ogni 30 s; errore visto in un tentativo normale al tempo t0 (f=1).
        var state = RelaunchBackoff.onSessionErrorTry(RelaunchBackoff.State(), t0)
        val offline = state.offlineUntilMs
        val retries = mutableListOf<Long>()
        var reports = 0
        var now = t0
        val end = t0 + 120 * min
        while (now <= end) {
            when (SessionErrorPolicy.decide(true, state, now)) {
                SessionErrorAction.RETRY -> {
                    retries += (now - t0) / min
                    state = RelaunchBackoff.onSessionErrorTry(state, now)
                }
                SessionErrorAction.REPORT -> {
                    reports++
                    state = RelaunchBackoff.onNoticeSent(state)
                }
                SessionErrorAction.WAIT -> Unit
                null -> fail("durante l errore decide non e mai null")
            }
            now += 30_000L
        }
        assertEquals(listOf(1L, 3L, 8L, 23L, 53L, 83L, 113L), retries)
        assertEquals(1, reports)
        assertEquals(offline, state.offlineUntilMs)
        assertEquals(RelaunchBackoff.MAX_FAILURES, state.consecutiveFailures)
    }

    @Test
    fun `cablaggio apertura conteggio stato e notifica`() {
        for (d in listOf(true, false)) {
            assertEquals(d, SessionErrorPolicy.attemptCanOpen(d, inError = false))
            assertFalse(SessionErrorPolicy.attemptCanOpen(d, inError = true))
            // Lo stato della 42 dipende solo dalla risoluzione, anche in errore.
            assertEquals(!d, SessionErrorPolicy.noLauncherStatus(d))
        }
        assertTrue(SessionErrorPolicy.blocksOpenings(1L))
        assertTrue(SessionErrorPolicy.blocksOpenings(0L))
        assertFalse(SessionErrorPolicy.blocksOpenings(null))
        // Una riprova conta all'avvio e non al cancel; un tentativo normale al contrario.
        assertTrue(SessionErrorPolicy.countsTry(atCancel = false, retryAttempt = true))
        assertFalse(SessionErrorPolicy.countsTry(atCancel = false, retryAttempt = false))
        assertFalse(SessionErrorPolicy.countsTry(atCancel = true, retryAttempt = true))
        assertTrue(SessionErrorPolicy.countsTry(atCancel = true, retryAttempt = false))
        assertTrue(SessionErrorPolicy.showsStatus(SessionErrorAction.WAIT))
        assertTrue(SessionErrorPolicy.showsStatus(SessionErrorAction.REPORT))
        assertFalse(SessionErrorPolicy.showsStatus(SessionErrorAction.RETRY))
        assertFalse(SessionErrorPolicy.showsStatus(null))
        assertTrue(SessionErrorPolicy.reports(SessionErrorAction.REPORT))
        assertFalse(SessionErrorPolicy.reports(SessionErrorAction.WAIT))
        assertFalse(SessionErrorPolicy.reports(SessionErrorAction.RETRY))
        assertFalse(SessionErrorPolicy.reports(null))
    }
}

package com.alwaysmu.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Ritorno alla Home dopo l'avvio (Piano N° 40): policy pura. */
class HomeReturnPolicyTest {

    private val pkg = "com.spotify.music"
    private val dispatchedAt = 100_000L
    private val playingAt = dispatchedAt + 5_000L
    private val fireAt = playingAt + HomeReturnPolicy.HOME_DELAY_MS

    private fun candidate(
        seq: Int = 7,
        source: HomeReturnPolicy.Source = HomeReturnPolicy.Source.LAUNCH,
        at: Long = dispatchedAt,
        candidatePkg: String = pkg,
    ) = HomeReturnPolicy.Candidate(seq, candidatePkg, source, at)

    private fun pending(
        seq: Int = 7,
        source: HomeReturnPolicy.Source = HomeReturnPolicy.Source.LAUNCH,
        scheduledAt: Long = playingAt,
    ) = HomeReturnPolicy.Pending(candidate(seq, source), scheduledAt)

    /** Decisione al fuoco «tutto a posto»: si cambia una guardia alla volta. */
    private fun decide(
        pending: HomeReturnPolicy.Pending? = pending(),
        currentAttemptSeq: Int = 7,
        attemptInProgress: Boolean = false,
        optInEnabled: Boolean = true,
        serviceEnabled: Boolean = true,
        destroyed: Boolean = false,
        interactive: Boolean = true,
        keyguardLocked: Boolean = false,
        inCall: Boolean = false,
        callLikeAudio: Boolean = false,
        quiet: Boolean = false,
        snoozed: Boolean = false,
        effectivePackage: String? = pkg,
        outputAllowed: Boolean = true,
        deviceKeyChanged: Boolean = false,
        playbackPhase: PlaybackPhase = PlaybackPhase.PLAYING,
        completeWithAccess: Boolean = true,
        playingPackage: String? = pkg,
        ownAppForeground: Boolean = false,
        nowElapsedMs: Long = fireAt,
        lastSentAtElapsedMs: Long? = null,
    ) = HomeReturnPolicy.decide(
        pending, currentAttemptSeq, attemptInProgress, optInEnabled, serviceEnabled,
        destroyed, interactive, keyguardLocked, inCall, callLikeAudio, quiet, snoozed,
        effectivePackage, outputAllowed, deviceKeyChanged, playbackPhase,
        completeWithAccess, playingPackage, ownAppForeground, nowElapsedMs,
        lastSentAtElapsedMs,
    )

    // ---------- costanti ----------

    @Test
    fun `costanti del piano`() {
        assertEquals(1_500L, HomeReturnPolicy.HOME_DELAY_MS)
        assertEquals(20_000L, HomeReturnPolicy.MAX_DISPATCH_TO_PLAYING_MS)
        assertEquals(4_000L, HomeReturnPolicy.MAX_FIRE_LATE_MS)
        assertEquals(60_000L, HomeReturnPolicy.COOLDOWN_MS)
    }

    // ---------- sorgenti ----------

    @Test
    fun `sorgente TAP solo finestra attiva e nessun altro privilegio`() {
        assertEquals(
            HomeReturnPolicy.Source.TAP,
            HomeReturnPolicy.launchSource(tapWindowActive = true, otherPrivilege = false),
        )
        assertEquals(
            HomeReturnPolicy.Source.LAUNCH,
            HomeReturnPolicy.launchSource(tapWindowActive = true, otherPrivilege = true),
        )
        assertEquals(
            HomeReturnPolicy.Source.LAUNCH,
            HomeReturnPolicy.launchSource(tapWindowActive = false, otherPrivilege = false),
        )
        assertEquals(
            HomeReturnPolicy.Source.LAUNCH,
            HomeReturnPolicy.launchSource(tapWindowActive = false, otherPrivilege = true),
        )
    }

    @Test
    fun `codici chiusi di invio per sorgente`() {
        assertEquals("SENT_L", HomeReturnPolicy.Source.LAUNCH.sentDetail)
        assertEquals("SENT_Q", HomeReturnPolicy.Source.SEARCH.sentDetail)
        assertEquals("SENT_TAP", HomeReturnPolicy.Source.TAP.sentDetail)
        for (source in HomeReturnPolicy.Source.entries) {
            assertTrue(EventLog.isValidDetail(source.sentDetail))
        }
        for (decision in HomeReturnPolicy.Decision.entries) {
            decision.logDetail?.let { assertTrue(it, EventLog.isValidDetail(it)) }
        }
        assertNull(HomeReturnPolicy.Decision.SEND.logDetail)
        assertEquals("SKIP_NOT_PLAYING", HomeReturnPolicy.Decision.SKIP_NOT_PLAYING.logDetail)
    }

    // ---------- armamento ----------

    @Test
    fun `armamento solo opt-in schermo interattivo e sbloccato`() {
        for (source in HomeReturnPolicy.Source.entries) {
            val armed = HomeReturnPolicy.arm(
                7, pkg, source, dispatchedAt,
                optInEnabled = true, interactive = true, keyguardLocked = false,
            )
            assertEquals(candidate(source = source), armed)
        }
        assertNull(
            HomeReturnPolicy.arm(
                7, pkg, HomeReturnPolicy.Source.LAUNCH, dispatchedAt,
                optInEnabled = false, interactive = true, keyguardLocked = false,
            ),
        )
        assertNull(
            HomeReturnPolicy.arm(
                7, pkg, HomeReturnPolicy.Source.SEARCH, dispatchedAt,
                optInEnabled = true, interactive = false, keyguardLocked = false,
            ),
        )
        assertNull(
            HomeReturnPolicy.arm(
                7, pkg, HomeReturnPolicy.Source.TAP, dispatchedAt,
                optInEnabled = true, interactive = true, keyguardLocked = true,
            ),
        )
        assertNull(
            HomeReturnPolicy.arm(
                7, "", HomeReturnPolicy.Source.LAUNCH, dispatchedAt,
                optInEnabled = true, interactive = true, keyguardLocked = false,
            ),
        )
    }

    // ---------- programmazione a PLAYING ----------

    @Test
    fun `programmazione stesso tentativo e pacchetto entro 20 secondi`() {
        val scheduled = HomeReturnPolicy.schedule(candidate(), 7, pkg, playingAt)
        assertEquals(pending(), scheduled)
        // Confine incluso: 20_000 programma, 20_001 è scaduto.
        assertNotNull(
            HomeReturnPolicy.schedule(
                candidate(), 7, pkg, dispatchedAt + 20_000L,
            ),
        )
        assertNull(
            HomeReturnPolicy.schedule(
                candidate(), 7, pkg, dispatchedAt + 20_001L,
            ),
        )
        assertTrue(
            HomeReturnPolicy.isStaleAtPlaying(candidate(), 7, pkg, dispatchedAt + 20_001L),
        )
        assertFalse(
            HomeReturnPolicy.isStaleAtPlaying(candidate(), 7, pkg, dispatchedAt + 20_000L),
        )
        // Istante prima dell'apertura: mai programmare.
        assertNull(HomeReturnPolicy.schedule(candidate(), 7, pkg, dispatchedAt - 1L))
        assertTrue(HomeReturnPolicy.isStaleAtPlaying(candidate(), 7, pkg, dispatchedAt - 1L))
    }

    @Test
    fun `programmazione altro tentativo altro pacchetto o nessun candidato`() {
        assertNull(HomeReturnPolicy.schedule(candidate(), 8, pkg, playingAt))
        assertNull(HomeReturnPolicy.schedule(candidate(), 7, "altra.app", playingAt))
        assertNull(HomeReturnPolicy.schedule(null, 7, pkg, playingAt))
        // Altro tentativo/pacchetto non è «scaduto»: nessuna riga SKIP_STALE.
        assertFalse(HomeReturnPolicy.isStaleAtPlaying(candidate(), 8, pkg, playingAt + 60_000L))
        assertFalse(
            HomeReturnPolicy.isStaleAtPlaying(candidate(), 7, "altra.app", playingAt + 60_000L),
        )
        assertFalse(HomeReturnPolicy.isStaleAtPlaying(null, 7, pkg, playingAt))
    }

    @Test
    fun `consumo singolo il candidato consumato non riprogramma`() {
        // Il servizio azzera il candidato a schedule: la seconda chiamata
        // senza candidato non programma nulla, e un pending già consumato
        // (null al fuoco) non invia.
        assertNotNull(HomeReturnPolicy.schedule(candidate(), 7, pkg, playingAt))
        assertNull(HomeReturnPolicy.schedule(null, 7, pkg, playingAt))
        assertEquals(
            HomeReturnPolicy.Decision.SKIP_CHANGED,
            decide(pending = null),
        )
    }

    // ---------- decisione al fuoco: caso buono e contesto ----------

    @Test
    fun `fuoco tutto a posto invia per ogni sorgente`() {
        for (source in HomeReturnPolicy.Source.entries) {
            assertEquals(
                HomeReturnPolicy.Decision.SEND,
                decide(pending = pending(source = source)),
            )
        }
    }

    @Test
    fun `fuoco opt-in spento servizio fermo distrutto o nuovo tentativo`() {
        assertEquals(HomeReturnPolicy.Decision.SKIP_CHANGED, decide(optInEnabled = false))
        assertEquals(HomeReturnPolicy.Decision.SKIP_CHANGED, decide(serviceEnabled = false))
        assertEquals(HomeReturnPolicy.Decision.SKIP_CHANGED, decide(destroyed = true))
        assertEquals(HomeReturnPolicy.Decision.SKIP_CHANGED, decide(currentAttemptSeq = 8))
        assertEquals(HomeReturnPolicy.Decision.SKIP_CHANGED, decide(attemptInProgress = true))
    }

    @Test
    fun `fuoco schermo spento o bloccato`() {
        assertEquals(HomeReturnPolicy.Decision.SKIP_SCREEN, decide(interactive = false))
        assertEquals(HomeReturnPolicy.Decision.SKIP_LOCKED, decide(keyguardLocked = true))
    }

    @Test
    fun `fuoco chiamata o audio da chiamata`() {
        assertEquals(HomeReturnPolicy.Decision.SKIP_CALL, decide(inCall = true))
        assertEquals(HomeReturnPolicy.Decision.SKIP_CALL, decide(callLikeAudio = true))
    }

    @Test
    fun `fuoco ore di silenzio o pausa`() {
        assertEquals(HomeReturnPolicy.Decision.SKIP_QUIET, decide(quiet = true))
        assertEquals(HomeReturnPolicy.Decision.SKIP_SNOOZE, decide(snoozed = true))
    }

    @Test
    fun `fuoco contesto cambiato app uscita dispositivo o AlwaysMu davanti`() {
        assertEquals(
            HomeReturnPolicy.Decision.SKIP_CHANGED,
            decide(effectivePackage = "altra.app"),
        )
        assertEquals(
            HomeReturnPolicy.Decision.SKIP_CHANGED,
            decide(effectivePackage = null),
        )
        assertEquals(HomeReturnPolicy.Decision.SKIP_CHANGED, decide(outputAllowed = false))
        assertEquals(HomeReturnPolicy.Decision.SKIP_CHANGED, decide(deviceKeyChanged = true))
        assertEquals(HomeReturnPolicy.Decision.SKIP_CHANGED, decide(ownAppForeground = true))
    }

    // ---------- attribuzione completa vs standard ----------

    @Test
    fun `fuoco musica non piu in riproduzione`() {
        assertEquals(
            HomeReturnPolicy.Decision.SKIP_NOT_PLAYING,
            decide(playbackPhase = PlaybackPhase.STOPPED),
        )
        assertEquals(
            HomeReturnPolicy.Decision.SKIP_NOT_PLAYING,
            decide(playbackPhase = PlaybackPhase.STARTING),
        )
    }

    @Test
    fun `completa con accesso attribuzione certa fail-closed`() {
        assertEquals(HomeReturnPolicy.Decision.SEND, decide(playingPackage = pkg))
        assertEquals(
            HomeReturnPolicy.Decision.SKIP_NOT_PLAYING,
            decide(playingPackage = "altra.app"),
        )
        assertEquals(
            HomeReturnPolicy.Decision.SKIP_NOT_PLAYING,
            decide(playingPackage = null),
        )
    }

    @Test
    fun `standard o senza accesso vale la fase senza attribuzione`() {
        // playingPackage non si guarda: altra app o ignota non bloccano, ma
        // la fase deve restare PLAYING (limite dichiarato in interfaccia).
        assertEquals(
            HomeReturnPolicy.Decision.SEND,
            decide(completeWithAccess = false, playingPackage = "altra.app"),
        )
        assertEquals(
            HomeReturnPolicy.Decision.SEND,
            decide(completeWithAccess = false, playingPackage = null),
        )
        assertEquals(
            HomeReturnPolicy.Decision.SKIP_NOT_PLAYING,
            decide(
                completeWithAccess = false, playingPackage = pkg,
                playbackPhase = PlaybackPhase.STOPPED,
            ),
        )
    }

    // ---------- tempi e cooldown ----------

    @Test
    fun `fuoco anticipo e ritardo oltre scadenza confini 4000 4001`() {
        // In anticipo rispetto ai 1_500 ms: mai inviare prima.
        assertEquals(
            HomeReturnPolicy.Decision.SKIP_STALE,
            decide(nowElapsedMs = fireAt - 1L),
        )
        assertEquals(HomeReturnPolicy.Decision.SEND, decide(nowElapsedMs = fireAt))
        // Ritardo oltre la scadenza programmata: 4_000 incluso, 4_001 stantio.
        assertEquals(
            HomeReturnPolicy.Decision.SEND,
            decide(nowElapsedMs = fireAt + 4_000L),
        )
        assertEquals(
            HomeReturnPolicy.Decision.SKIP_STALE,
            decide(nowElapsedMs = fireAt + 4_001L),
        )
    }

    @Test
    fun `cooldown 60 secondi confini 59999 60000`() {
        assertEquals(
            HomeReturnPolicy.Decision.SKIP_COOLDOWN,
            decide(lastSentAtElapsedMs = fireAt - 59_999L),
        )
        assertEquals(
            HomeReturnPolicy.Decision.SEND,
            decide(lastSentAtElapsedMs = fireAt - 60_000L),
        )
        assertEquals(
            HomeReturnPolicy.Decision.SEND,
            decide(lastSentAtElapsedMs = fireAt - 60_001L),
        )
        // Ultimo invio «nel futuro» (orologio monotono incoerente): fail-closed.
        assertEquals(
            HomeReturnPolicy.Decision.SKIP_COOLDOWN,
            decide(lastSentAtElapsedMs = fireAt + 1L),
        )
        assertEquals(HomeReturnPolicy.Decision.SEND, decide(lastSentAtElapsedMs = null))
    }

    @Test
    fun `matrice ogni guardia da sola blocca`() {
        // Ogni guardia caduta da sola impedisce SEND con il suo codice.
        val cases = listOf(
            HomeReturnPolicy.Decision.SKIP_CHANGED to decide(optInEnabled = false),
            HomeReturnPolicy.Decision.SKIP_CHANGED to decide(serviceEnabled = false),
            HomeReturnPolicy.Decision.SKIP_CHANGED to decide(destroyed = true),
            HomeReturnPolicy.Decision.SKIP_SCREEN to decide(interactive = false),
            HomeReturnPolicy.Decision.SKIP_LOCKED to decide(keyguardLocked = true),
            HomeReturnPolicy.Decision.SKIP_CALL to decide(inCall = true),
            HomeReturnPolicy.Decision.SKIP_CALL to decide(callLikeAudio = true),
            HomeReturnPolicy.Decision.SKIP_QUIET to decide(quiet = true),
            HomeReturnPolicy.Decision.SKIP_SNOOZE to decide(snoozed = true),
            HomeReturnPolicy.Decision.SKIP_CHANGED to decide(effectivePackage = null),
            HomeReturnPolicy.Decision.SKIP_CHANGED to decide(outputAllowed = false),
            HomeReturnPolicy.Decision.SKIP_CHANGED to decide(deviceKeyChanged = true),
            HomeReturnPolicy.Decision.SKIP_CHANGED to decide(ownAppForeground = true),
            HomeReturnPolicy.Decision.SKIP_NOT_PLAYING to
                decide(playbackPhase = PlaybackPhase.STOPPED),
            HomeReturnPolicy.Decision.SKIP_NOT_PLAYING to decide(playingPackage = null),
            HomeReturnPolicy.Decision.SKIP_STALE to decide(nowElapsedMs = fireAt + 4_001L),
            HomeReturnPolicy.Decision.SKIP_COOLDOWN to
                decide(lastSentAtElapsedMs = fireAt - 1L),
        )
        for ((expected, actual) in cases) assertEquals(expected, actual)
    }
}

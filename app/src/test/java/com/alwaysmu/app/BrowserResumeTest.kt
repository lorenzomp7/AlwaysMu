package com.alwaysmu.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Ripresa senza aprire l'app con MediaBrowser ed EXTRA_RECENT (Piano N° 8 e 50): logica pura. */
class BrowserResumeTest {

    private val pkg = "com.spotify.music"
    private val classic = BrowserPicker.ACTION_CLASSIC
    private val library = BrowserPicker.ACTION_MEDIA3_LIBRARY
    private val session = BrowserPicker.ACTION_MEDIA3_SESSION

    private fun c(className: String, action: String, p: String = pkg, exported: Boolean = true, permission: String? = null) =
        BrowserCandidate(p, className, exported, permission, action)

    // ---------- Scelta del servizio ----------

    @Test
    fun `nessun candidato nessun servizio`() {
        assertTrue(BrowserPicker.pick(emptyList(), pkg).isEmpty())
    }

    @Test
    fun `altro pacchetto non esportato o con permesso esclusi`() {
        val list = listOf(
            c("a.Other", classic, p = "com.other.app"),
            c("a.Hidden", classic, exported = false),
            c("a.Protected", classic, permission = "com.x.PERM"),
        )
        assertTrue(BrowserPicker.pick(list, pkg).isEmpty())
        // Permesso vuoto vale come nessun permesso.
        assertEquals(
            listOf(BrowserTarget(pkg, "a.Open", BrowserKind.CLASSIC)),
            BrowserPicker.pick(listOf(c("a.Open", classic, permission = "")), pkg),
        )
    }

    @Test
    fun `stessa classe con classica e Media3 un solo servizio CM`() {
        val list = listOf(c("a.Svc", library), c("a.Svc", classic), c("a.Svc", session))
        assertEquals(listOf(BrowserTarget(pkg, "a.Svc", BrowserKind.CLASSIC_MEDIA3)), BrowserPicker.pick(list, pkg))
    }

    @Test
    fun `ordine classica poi Media3 library poi Media3 session e al massimo due`() {
        val list = listOf(c("a.Sess", session), c("a.Lib", library), c("a.Classic", classic))
        assertEquals(
            listOf(BrowserTarget(pkg, "a.Classic", BrowserKind.CLASSIC), BrowserTarget(pkg, "a.Lib", BrowserKind.MEDIA3_LIBRARY)),
            BrowserPicker.pick(list, pkg),
        )
        assertEquals(2, BrowserPicker.MAX_TARGETS)
        // Solo Media3: prima library, poi session.
        assertEquals(
            listOf(BrowserTarget(pkg, "a.Lib", BrowserKind.MEDIA3_LIBRARY), BrowserTarget(pkg, "a.Sess", BrowserKind.MEDIA3_SESSION)),
            BrowserPicker.pick(listOf(c("a.Sess", session), c("a.Lib", library)), pkg),
        )
    }

    @Test
    fun `a parità l'ordine di Android e la stessa classe Media3 session e library resta ML`() {
        val list = listOf(c("a.Two", classic), c("a.One", classic))
        assertEquals(listOf("a.Two", "a.One"), BrowserPicker.pick(list, pkg).map { it.className })
        val both = listOf(c("a.M3", session), c("a.M3", library))
        assertEquals(listOf(BrowserTarget(pkg, "a.M3", BrowserKind.MEDIA3_LIBRARY)), BrowserPicker.pick(both, pkg))
    }

    @Test
    fun `azione sconosciuta ignorata`() {
        assertTrue(BrowserPicker.pick(listOf(c("a.X", "android.media.action.OTHER")), pkg).isEmpty())
        assertEquals(listOf(classic, library, session), BrowserPicker.ACTIONS)
    }

    // ---------- Collegamento riuscito ----------

    @Test
    fun `al collegamento chiamata uscita e tentativo decidono prima della fase`() {
        val stopped = PlaybackPhase.STOPPED
        assertEquals(ConnectDecision.PLAY, BrowserResume.onConnected(false, true, true, true, stopped))
        for (phase in PlaybackPhase.entries) {
            // La chiamata vince su tutto.
            assertEquals(ConnectDecision.CLOSE, BrowserResume.onConnected(true, true, true, true, phase))
            assertEquals(ConnectDecision.CLOSE, BrowserResume.onConnected(false, false, true, true, phase))
            assertEquals(ConnectDecision.CLOSE, BrowserResume.onConnected(false, true, false, true, phase))
            assertEquals(ConnectDecision.CLOSE, BrowserResume.onConnected(false, true, true, false, phase))
        }
        assertEquals(ConnectDecision.SKIP_PLAY, BrowserResume.onConnected(false, true, true, true, PlaybackPhase.STARTING))
        assertEquals(ConnectDecision.SKIP_PLAY, BrowserResume.onConnected(false, true, true, true, PlaybackPhase.PLAYING))
    }

    @Test
    fun `dopo la ripresa verifica solo con il comando inviato o la musica in partenza`() {
        for (o in BrowserOutcome.entries) {
            val ok = o == BrowserOutcome.PLAY_SENT || o == BrowserOutcome.NO_PLAY_NEEDED
            assertEquals(if (ok) AfterBrowser.VERIFY else AfterBrowser.NEXT, BrowserResume.after(o))
            assertEquals(ok, BrowserResume.keepsConnection(o))
        }
    }

    // ---------- Secondo servizio ----------

    @Test
    fun `secondo servizio solo dopo rifiuto o errore con tempo sufficiente`() {
        assertEquals(1, BrowserResume.nextTarget(2, 0, BrowserOutcome.REFUSED, 300))
        assertEquals(1, BrowserResume.nextTarget(2, 0, BrowserOutcome.ERROR, 0))
        assertEquals(1, BrowserResume.nextTarget(2, 0, BrowserOutcome.LOST, 2_500))
        // Esattamente 1,5 s rimasti: si prova; meno no.
        assertEquals(1, BrowserResume.nextTarget(2, 0, BrowserOutcome.REFUSED, 2_500))
        assertNull(BrowserResume.nextTarget(2, 0, BrowserOutcome.REFUSED, 2_501))
        for (o in listOf(BrowserOutcome.TIMEOUT, BrowserOutcome.CANCELLED, BrowserOutcome.PLAY_SENT, BrowserOutcome.NO_PLAY_NEEDED)) {
            assertNull(BrowserResume.nextTarget(2, 0, o, 100))
        }
        // Ultimo servizio o uno solo: nessun altro.
        assertNull(BrowserResume.nextTarget(2, 1, BrowserOutcome.REFUSED, 100))
        assertNull(BrowserResume.nextTarget(1, 0, BrowserOutcome.REFUSED, 100))
    }

    @Test
    fun `tempo rimasto non negativo`() {
        assertEquals(4_000L, BrowserResume.remainingMs(0))
        assertEquals(1_500L, BrowserResume.remainingMs(2_500))
        assertEquals(0L, BrowserResume.remainingMs(9_000))
        assertEquals(4_000L, BrowserResume.remainingMs(-1))
        assertEquals(4_000L, BrowserResume.remainingMs(Long.MIN_VALUE))
    }

    @Test
    fun `tetto del collegamento aperto copre verifica e collegamento`() {
        assertTrue(BrowserResume.HOLD_MAX_MS >= StartupVerify.MAX_MS + BrowserResume.CONNECT_TIMEOUT_MS)
        // Tenuto aperto dopo «ancora in caricamento» fino al controllo successivo (al massimo 30 s dall'invio).
        assertTrue(BrowserResume.HOLD_MAX_MS >= BrowserResume.CONNECT_TIMEOUT_MS + StartupVerify.RECHECK_AFTER_STARTING_MS)
        assertEquals(35_000L, BrowserResume.HOLD_MAX_MS)
        assertTrue(BrowserResume.MIN_LEFT_FOR_NEXT_MS < BrowserResume.CONNECT_TIMEOUT_MS)
    }

    // ---------- Registro ----------

    @Test
    fun `dettaglio del registro valido per ogni combinazione e andata e ritorno`() {
        for (o in BrowserOutcome.entries) for (k in BrowserKind.entries) {
            val d = BrowserResume.logDetail(o, k)
            assertTrue(d, EventLog.isValidDetail(d))
            assertTrue(d, d.length <= 16)
            assertEquals(o to k, BrowserResume.parseDetail(d))
        }
        assertEquals("PLAY_CM", BrowserResume.logDetail(BrowserOutcome.PLAY_SENT, BrowserKind.CLASSIC_MEDIA3))
        assertEquals("REFUSED_ML", BrowserResume.logDetail(BrowserOutcome.REFUSED, BrowserKind.MEDIA3_LIBRARY))
    }

    @Test
    fun `dettaglio sconosciuto nullo`() {
        for (d in listOf("", "PLAY", "PLAY_", "_C", "PLAY_X", "NOPE_C", "PLAY_C_C", "play_c")) {
            assertNull(d, BrowserResume.parseDetail(d))
        }
    }

    // ---------- Pausa dell'utente dopo la chiusura del collegamento ----------

    @Test
    fun `chiusura del collegamento dopo la ripresa toglie la regola rapida dei 15 s`() {
        val arming = PauseArming()
        val detector = PauseDetector()
        val t = 1_000_000L
        // Musica partita dalla ripresa: tentativo con un comando (RESUME) → armato con la regola rapida.
        arming.onStartedByCommand(t)
        detector.onPoll(true, true, false, t)
        assertTrue(PauseArming.quickPause(arming.commandStartAtMs, t + 1_000))
        // Fine tentativo: il collegamento si chiude e la regola rapida non vale più.
        arming.onStopSeen()
        assertFalse(PauseArming.quickPause(arming.commandStartAtMs, t + 1_500))
        // L'app ferma la musica per la disconnessione dopo 1,5 s: non è una pausa dell'utente.
        val quick = PauseArming.quickPause(arming.commandStartAtMs, t + 1_500)
        assertFalse(detector.onPoll(false, true, false, t + 1_500, quick))
        // Resta armato: una pausa vera dopo almeno 5 s di musica si riconosce ancora.
        assertTrue(arming.armed)
        assertFalse(detector.onPoll(true, true, false, t + 2_000))
        assertTrue(detector.onPoll(false, true, false, t + 8_000))
    }

    // ---------- Fermata alla chiusura (DROP, correzione 1) ----------

    @Test
    fun `fermata confermata solo con musica ferma e niente di nuovo nel frattempo`() {
        assertEquals(3_000L, BrowserResume.DROP_CHECK_MS)
        val ok = BrowserResume.dropConfirmed(PlaybackPhase.STOPPED, sameAttempt = true, attemptActive = false,
            inCall = false, outputAllowed = true, snoozed = false, enabled = true)
        assertTrue(ok)
        fun d(phase: PlaybackPhase = PlaybackPhase.STOPPED, same: Boolean = true, active: Boolean = false,
              call: Boolean = false, out: Boolean = true, snz: Boolean = false, en: Boolean = true) =
            BrowserResume.dropConfirmed(phase, same, active, call, out, snz, en)
        assertFalse(d(phase = PlaybackPhase.PLAYING))
        assertFalse(d(phase = PlaybackPhase.STARTING))
        assertFalse(d(same = false))
        assertFalse(d(active = true))
        assertFalse(d(call = true))
        assertFalse(d(out = false))
        assertFalse(d(snz = true))
        assertFalse(d(en = false))
    }

    @Test
    fun `esito DROP nel registro e mai un nuovo collegamento`() {
        assertEquals("DROP_CM", BrowserResume.logDetail(BrowserOutcome.DROPPED, BrowserKind.CLASSIC_MEDIA3))
        assertEquals(BrowserOutcome.DROPPED to BrowserKind.CLASSIC, BrowserResume.parseDetail("DROP_C"))
        assertNull(BrowserResume.nextTarget(2, 0, BrowserOutcome.DROPPED, 0))
        assertFalse(BrowserResume.keepsConnection(BrowserOutcome.DROPPED))
    }

    // ---------- Collegamento tenuto dopo «ancora in caricamento» (correzione 2) ----------

    @Test
    fun `collegamento tenuto a fine tentativo solo se ancora in caricamento dopo la ripresa`() {
        assertTrue(BrowserResume.keepsOpenAtEnd(AttemptResult.STILL_STARTING, StartCommand.RESUME))
        for (r in AttemptResult.entries) for (c in StartCommand.entries.map { it as StartCommand? } + null) {
            val expected = r == AttemptResult.STILL_STARTING && c == StartCommand.RESUME
            assertEquals("$r $c", expected, BrowserResume.keepsOpenAtEnd(r, c))
        }
    }

    private fun o(result: AttemptResult, pkg: String, vararg cmds: StartCommand) = AttemptOutcome(
        result, 0, 0, 0, emptyList(), 0L, 1L, cmds.map { AttemptStep(it, null) }, pkg,
    )

    @Test
    fun `due caricamenti di fila dopo la ripresa per la stessa app valgono R ko`() {
        val st = StillStartingStreak()
        val rs = o(AttemptResult.STILL_STARTING, pkg, StartCommand.RESUME)
        assertFalse(st.onAttemptFinished(rs))
        // Annullato o senza comandi: neutro.
        assertFalse(st.onAttemptFinished(o(AttemptResult.CANCELLED, pkg, StartCommand.RESUME)))
        assertFalse(st.onAttemptFinished(o(AttemptResult.STILL_STARTING, pkg)))
        assertTrue(st.onAttemptFinished(rs))
        // Dopo il verdetto si riparte da zero.
        assertFalse(st.onAttemptFinished(rs))
        assertTrue(st.onAttemptFinished(rs))
    }

    @Test
    fun `serie azzerata da un verdetto vero da un'altra app da un altro comando o da una connessione`() {
        val st = StillStartingStreak()
        val rs = o(AttemptResult.STILL_STARTING, pkg, StartCommand.RESUME)
        st.onAttemptFinished(rs)
        assertFalse(st.onAttemptFinished(o(AttemptResult.PLAYING, pkg, StartCommand.PLAY)))
        assertFalse(st.onAttemptFinished(rs))
        assertFalse(st.onAttemptFinished(o(AttemptResult.NO_MUSIC, pkg, StartCommand.RESUME, StartCommand.PLAY)))
        assertFalse(st.onAttemptFinished(rs))
        // Ultimo comando non la ripresa.
        assertFalse(st.onAttemptFinished(o(AttemptResult.STILL_STARTING, pkg, StartCommand.RESUME, StartCommand.PLAY)))
        assertFalse(st.onAttemptFinished(rs))
        // Altra app.
        assertFalse(st.onAttemptFinished(o(AttemptResult.STILL_STARTING, "com.aspiro.tidal", StartCommand.RESUME)))
        assertFalse(st.onAttemptFinished(rs))
        st.reset()
        assertFalse(st.onAttemptFinished(rs))
        assertTrue(st.onAttemptFinished(rs))
    }

    // ---------- Fermate dopo la chiusura (correzione 4) ----------

    @Test
    fun `fermata silenziosa solo se vicina alla chiusura ai confini`() {
        val c = 1_000_000L
        val q = BrowserResume.CLOSE_QUIET_MS
        assertEquals(10_000L, q)
        // Mai una chiusura: nessun effetto.
        assertFalse(BrowserResume.quietAfterClose(0L, c))
        assertTrue(BrowserResume.quietAfterClose(c, c))
        assertTrue(BrowserResume.quietAfterClose(c, c + 1_000))
        assertTrue(BrowserResume.quietAfterClose(c, c + q))
        assertFalse(BrowserResume.quietAfterClose(c, c + q + 1))
        // Pausa vera dell'utente 25 s dopo la chiusura, senza osservazioni nel mezzo: non silenziosa.
        assertFalse(BrowserResume.quietAfterClose(c, c + 25_000))
        // Fermata vista prima della chiusura: non c'entra.
        assertFalse(BrowserResume.quietAfterClose(c, c - 1))
    }

    // ---------- Snapshot del controller della ripresa (correzione 6) ----------

    @Test
    fun `snapshot della ripresa conta se in partenza o ferma e suona solo con il flusso locale`() {
        val now = 50_000L
        fun snap(state: Int) = SessionSnapshot(pkg, state, now - 100)
        val playing = snap(PlaybackPhases.STATE_PLAYING)
        assertNull(BrowserResume.resumeSnapshot(playing, localActive = false))
        assertEquals(playing, BrowserResume.resumeSnapshot(playing, localActive = true))
        for (st in listOf(PlaybackPhases.STATE_BUFFERING, PlaybackPhases.STATE_CONNECTING, PlaybackPhases.STATE_PAUSED)) {
            assertEquals(snap(st), BrowserResume.resumeSnapshot(snap(st), localActive = false))
        }
        val starting = listOfNotNull(BrowserResume.resumeSnapshot(snap(PlaybackPhases.STATE_BUFFERING), false))
        assertEquals(PlaybackPhase.STARTING, PlaybackPhases.of(false, starting, now))
    }
}

package com.alwaysmu.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Tetto ai comandi per tentativo (Piano N° 6) e PLAY_PAUSE di riserva (N° 49). */
class AttemptBudgetTest {

    private val stopped = PlaybackPhase.STOPPED

    // ---------- PLAY ----------

    @Test
    fun `due PLAY con musica ferma il terzo negato`() {
        val b = AttemptBudget()
        assertTrue(b.allows(StartCommand.PLAY, stopped, inCall = false))
        b.record(StartCommand.PLAY, PlayMethod.SESSION)
        assertTrue(b.allows(StartCommand.PLAY, stopped, inCall = false))
        b.record(StartCommand.PLAY, PlayMethod.SYSTEM_KEY)
        assertFalse(b.allows(StartCommand.PLAY, stopped, inCall = false))
        assertEquals(2, b.plays)
    }

    @Test
    fun `PLAY negato se sta partendo se suona o in chiamata`() {
        val b = AttemptBudget()
        assertFalse(b.allows(StartCommand.PLAY, PlaybackPhase.STARTING, inCall = false))
        assertFalse(b.allows(StartCommand.PLAY, PlaybackPhase.PLAYING, inCall = false))
        assertFalse(b.allows(StartCommand.PLAY, stopped, inCall = true))
    }

    // ---------- LAUNCH ----------

    @Test
    fun `una sola apertura per tentativo`() {
        val b = AttemptBudget()
        assertTrue(b.allows(StartCommand.LAUNCH, stopped, inCall = false))
        b.record(StartCommand.LAUNCH)
        assertFalse(b.allows(StartCommand.LAUNCH, stopped, inCall = false))
        assertEquals(1, b.launches)
    }

    @Test
    fun `apertura negata se sta partendo o in chiamata`() {
        val b = AttemptBudget()
        assertFalse(b.allows(StartCommand.LAUNCH, PlaybackPhase.STARTING, inCall = false))
        assertFalse(b.allows(StartCommand.LAUNCH, stopped, inCall = true))
    }

    // ---------- PLAY_PAUSE ----------

    private fun afterOnePlay(): AttemptBudget = AttemptBudget().apply { record(StartCommand.PLAY, PlayMethod.SESSION) }

    @Test
    fun `PLAY_PAUSE negato con opzione spenta`() {
        assertFalse(afterOnePlay().allows(StartCommand.PLAY_PAUSE, stopped, inCall = false, playPauseEnabled = false))
        assertFalse(afterOnePlay().allows(StartCommand.PLAY_PAUSE, stopped, inCall = false))
    }

    @Test
    fun `PLAY_PAUSE negato prima di un PLAY`() {
        assertFalse(AttemptBudget().allows(StartCommand.PLAY_PAUSE, stopped, inCall = false, playPauseEnabled = true))
    }

    @Test
    fun `PLAY_PAUSE negato se sta partendo suona in chiamata o con un player nuovo`() {
        val b = afterOnePlay()
        assertFalse(b.allows(StartCommand.PLAY_PAUSE, PlaybackPhase.STARTING, inCall = false, playPauseEnabled = true))
        assertFalse(b.allows(StartCommand.PLAY_PAUSE, PlaybackPhase.PLAYING, inCall = false, playPauseEnabled = true))
        assertFalse(b.allows(StartCommand.PLAY_PAUSE, stopped, inCall = true, playPauseEnabled = true))
        assertFalse(
            b.allows(StartCommand.PLAY_PAUSE, stopped, inCall = false, playPauseEnabled = true, newMediaPlayer = true)
        )
    }

    @Test
    fun `PLAY_PAUSE permesso una volta mai due`() {
        val b = afterOnePlay()
        assertTrue(b.allows(StartCommand.PLAY_PAUSE, stopped, inCall = false, playPauseEnabled = true))
        b.record(StartCommand.PLAY_PAUSE, PlayMethod.APP_BUTTON)
        assertFalse(b.allows(StartCommand.PLAY_PAUSE, stopped, inCall = false, playPauseEnabled = true))
        b.record(StartCommand.PLAY, PlayMethod.SYSTEM_KEY)
        assertFalse(b.allows(StartCommand.PLAY_PAUSE, stopped, inCall = false, playPauseEnabled = true))
        assertEquals(1, b.playPauses)
    }

    // ---------- Tasti ----------

    @Test
    fun `il comando PLAY usa sempre il tasto 126 mai 85`() {
        assertEquals(126, MediaKeys.keyFor(StartCommand.PLAY))
        assertTrue(MediaKeys.keyFor(StartCommand.PLAY) != MediaKeys.PLAY_PAUSE)
        assertEquals(85, MediaKeys.keyFor(StartCommand.PLAY_PAUSE))
        assertNull(MediaKeys.keyFor(StartCommand.LAUNCH))
        assertNull(MediaKeys.keyFor(StartCommand.RESUME))
        assertEquals(50L, MediaKeys.UP_DELAY_MS)
        assertEquals(127, MediaKeys.PAUSE)
    }

    // ---------- Esito ----------

    @Test
    fun `esito con contatori e metodi in ordine`() {
        val b = AttemptBudget(startedAtMs = 1_000L)
        b.record(StartCommand.PLAY, PlayMethod.APP_BUTTON)
        b.record(StartCommand.LAUNCH)
        b.record(StartCommand.PLAY, PlayMethod.SESSION)
        b.record(StartCommand.PLAY_PAUSE, PlayMethod.SYSTEM_KEY)
        val o = b.outcome(AttemptResult.NO_MUSIC, 20_000L)
        assertEquals(AttemptResult.NO_MUSIC, o.result)
        assertEquals(2, o.plays)
        assertEquals(1, o.playPauses)
        assertEquals(1, o.launches)
        assertEquals(listOf(PlayMethod.APP_BUTTON, PlayMethod.SESSION, PlayMethod.SYSTEM_KEY), o.methods)
        assertEquals(1_000L, o.startedAtMs)
        assertEquals(20_000L, o.endedAtMs)
    }

    // ---------- Attesa tra due aperture ----------

    @Test
    fun `attesa tra aperture cresce dopo ogni apertura fallita`() {
        val t = 1_000_000L
        var state = RelaunchBackoff.State()
        assertTrue(RelaunchBackoff.canLaunch(state, t))
        state = RelaunchBackoff.onLaunch(state, t)
        state = RelaunchBackoff.onAttemptFinished(state, AttemptResult.NO_MUSIC, launches = 1).state
        // Primo fallimento: il backoff (1 min) resta sotto il minimo di 5 min tra due aperture.
        assertFalse(RelaunchBackoff.canLaunch(state, t + 5 * 60_000L - 1))
        assertTrue(RelaunchBackoff.canLaunch(state, t + 5 * 60_000L))
    }

    // ---------- Scenario ----------

    @Test
    fun `aperture per tentativo rispettano attese crescenti`() {
        var state = RelaunchBackoff.State()
        var now = 10_000_000L
        val launchTimes = mutableListOf<Long>()
        while (launchTimes.size < 10) {
            val b = AttemptBudget(startedAtMs = now)
            // Il servizio tenta l'apertura più volte: il budget e l'attesa la limitano.
            repeat(3) {
                if (RelaunchBackoff.canLaunch(state, now) &&
                    b.allows(StartCommand.LAUNCH, stopped, inCall = false)
                ) {
                    b.record(StartCommand.LAUNCH)
                    launchTimes += now
                    state = RelaunchBackoff.onLaunch(state, now)
                    state = RelaunchBackoff.onAttemptFinished(state, AttemptResult.NO_MUSIC, launches = 1).state
                }
            }
            assertTrue(b.outcome(AttemptResult.NO_MUSIC, now).launches <= 1)
            now += 60_000L
        }
        for (i in 1 until launchTimes.size) {
            assertTrue(launchTimes[i] - launchTimes[i - 1] >= RelaunchBackoff.delayMs(i))
        }
    }

    // ---------- Blocco del PLAY_PAUSE dopo un tentativo inutile (Spotify Connect, Cast) ----------

    private fun outcome(result: AttemptResult, playPauses: Int) =
        AttemptOutcome(result, plays = 1, playPauses = playPauses, launches = 0, methods = emptyList(), startedAtMs = 0L, endedAtMs = 1L)

    @Test
    fun `PLAY_PAUSE senza musica blocca la riserva nei tentativi successivi`() {
        val lock = PlayPauseLock()
        assertFalse(lock.locked)
        lock.onAttemptFinished(outcome(AttemptResult.NO_MUSIC, 1))
        assertTrue(lock.locked)
        lock.onAttemptFinished(outcome(AttemptResult.NO_MUSIC, 0))
        assertTrue(lock.locked)
        lock.onAttemptFinished(outcome(AttemptResult.CANCELLED, 0))
        lock.onAttemptFinished(outcome(AttemptResult.STILL_STARTING, 0))
        assertTrue(lock.locked)
    }

    @Test
    fun `musica vista suonare o nuova connessione sbloccano la riserva`() {
        val lock = PlayPauseLock()
        lock.onAttemptFinished(outcome(AttemptResult.NO_MUSIC, 1))
        lock.onAttemptFinished(outcome(AttemptResult.PLAYING, 0))
        assertFalse(lock.locked)
        lock.onAttemptFinished(outcome(AttemptResult.NO_MUSIC, 1))
        lock.onConnect()
        assertFalse(lock.locked)
    }

    @Test
    fun `senza PLAY_PAUSE nessun blocco`() {
        val lock = PlayPauseLock()
        lock.onAttemptFinished(outcome(AttemptResult.NO_MUSIC, 0))
        lock.onAttemptFinished(outcome(AttemptResult.CANCELLED, 0))
        lock.onAttemptFinished(outcome(AttemptResult.STILL_STARTING, 0))
        assertFalse(lock.locked)
    }

    @Test
    fun `PLAY_PAUSE con tentativo annullato o ancora in caricamento blocca`() {
        for (result in listOf(AttemptResult.CANCELLED, AttemptResult.STILL_STARTING, AttemptResult.NO_MUSIC)) {
            val lock = PlayPauseLock()
            lock.onAttemptFinished(outcome(result, 1))
            assertTrue("$result", lock.locked)
        }
        val lock = PlayPauseLock()
        lock.onAttemptFinished(outcome(AttemptResult.PLAYING, 1))
        assertFalse(lock.locked)
    }

    @Test
    fun `riserva bloccata non permessa anche con opzione accesa`() {
        val lock = PlayPauseLock()
        lock.onAttemptFinished(outcome(AttemptResult.NO_MUSIC, 1))
        val b = AttemptBudget().apply { record(StartCommand.PLAY, PlayMethod.SYSTEM_KEY) }
        assertFalse(b.allows(StartCommand.PLAY_PAUSE, stopped, inCall = false, playPauseEnabled = lock.allows(true)))
        assertFalse(lock.allows(false))
        lock.onConnect()
        assertTrue(b.allows(StartCommand.PLAY_PAUSE, stopped, inCall = false, playPauseEnabled = lock.allows(true)))
    }

    @Test
    fun `musica locale vista dal controllo periodico sblocca la riserva`() {
        val lock = PlayPauseLock()
        lock.onAttemptFinished(outcome(AttemptResult.NO_MUSIC, 1))
        lock.onMusicSeen(localActive = false)
        assertTrue(lock.locked)
        lock.onMusicSeen(localActive = true)
        assertFalse(lock.locked)
    }

    // ---------- Passi del tentativo (Piano N° 9) ----------

    @Test
    fun `i passi restano in ordine e l'apertura non ha metodo`() {
        val b = AttemptBudget(startedAtMs = 100L, pkg = "com.spotify.music")
        b.record(StartCommand.PLAY, PlayMethod.SESSION)
        b.record(StartCommand.LAUNCH)
        b.record(StartCommand.PLAY, PlayMethod.APP_BUTTON)
        b.record(StartCommand.PLAY_PAUSE, PlayMethod.SYSTEM_KEY)
        val expected = listOf(
            AttemptStep(StartCommand.PLAY, PlayMethod.SESSION),
            AttemptStep(StartCommand.LAUNCH, null),
            AttemptStep(StartCommand.PLAY, PlayMethod.APP_BUTTON),
            AttemptStep(StartCommand.PLAY_PAUSE, PlayMethod.SYSTEM_KEY),
        )
        assertEquals(expected, b.steps)
        val o = b.outcome(AttemptResult.NO_MUSIC, 900L)
        assertEquals(expected, o.steps)
        assertEquals("com.spotify.music", o.pkg)
        assertEquals(100L, o.startedAtMs)
        assertEquals(900L, o.endedAtMs)
        assertEquals(2, o.plays)
        assertEquals(1, o.launches)
        assertEquals(1, o.playPauses)
    }

    @Test
    fun `senza comandi nessun passo e pacchetto vuoto di default`() {
        val o = AttemptBudget().outcome(AttemptResult.PLAYING, 0L)
        assertTrue(o.steps.isEmpty())
        assertEquals("", o.pkg)
    }

    // ---------- RESUME (ripresa senza aprire l'app, Piano N° 8) ----------

    @Test
    fun `una sola ripresa per tentativo`() {
        val b = AttemptBudget()
        assertEquals(1, b.maxResumes)
        assertTrue(b.allows(StartCommand.RESUME, stopped, inCall = false))
        b.record(StartCommand.RESUME)
        assertFalse(b.allows(StartCommand.RESUME, stopped, inCall = false))
        assertEquals(1, b.resumes)
    }

    @Test
    fun `ripresa negata in chiamata se sta partendo o se suona`() {
        val b = AttemptBudget()
        assertFalse(b.allows(StartCommand.RESUME, stopped, inCall = true))
        assertFalse(b.allows(StartCommand.RESUME, PlaybackPhase.STARTING, inCall = false))
        assertFalse(b.allows(StartCommand.RESUME, PlaybackPhase.PLAYING, inCall = false))
    }

    @Test
    fun `la ripresa non consuma i PLAY ne l'apertura`() {
        val b = AttemptBudget()
        b.record(StartCommand.RESUME)
        assertTrue(b.allows(StartCommand.PLAY, stopped, inCall = false))
        b.record(StartCommand.PLAY, PlayMethod.SYSTEM_KEY)
        assertTrue(b.allows(StartCommand.PLAY, stopped, inCall = false))
        b.record(StartCommand.PLAY, PlayMethod.SYSTEM_KEY)
        assertFalse(b.allows(StartCommand.PLAY, stopped, inCall = false))
        assertTrue(b.allows(StartCommand.LAUNCH, stopped, inCall = false))
        assertEquals(2, b.plays)
    }

    @Test
    fun `la ripresa da sola non abilita il PLAY_PAUSE di riserva`() {
        val b = AttemptBudget()
        b.record(StartCommand.RESUME)
        assertFalse(b.allows(StartCommand.PLAY_PAUSE, stopped, inCall = false, playPauseEnabled = true))
        b.record(StartCommand.PLAY, PlayMethod.SYSTEM_KEY)
        assertTrue(b.allows(StartCommand.PLAY_PAUSE, stopped, inCall = false, playPauseEnabled = true))
    }

    @Test
    fun `passo della ripresa senza metodo e conteggio nell'esito`() {
        val b = AttemptBudget(startedAtMs = 10L, pkg = "com.spotify.music")
        b.record(StartCommand.RESUME, PlayMethod.SESSION)
        b.record(StartCommand.PLAY, PlayMethod.APP_BUTTON)
        assertEquals(
            listOf(AttemptStep(StartCommand.RESUME, null), AttemptStep(StartCommand.PLAY, PlayMethod.APP_BUTTON)),
            b.steps,
        )
        // Il metodo passato per errore con RESUME non finisce tra i metodi di play.
        assertEquals(listOf(PlayMethod.APP_BUTTON), b.methods)
        val o = b.outcome(AttemptResult.PLAYING, 500L)
        assertEquals(1, o.resumes)
        assertEquals(1, o.plays)
        assertEquals(0, AttemptBudget().outcome(AttemptResult.NO_MUSIC, 0L).resumes)
    }

    // ---------- SEARCH (ricerca vuota play-from-search, Piano N° 13) ----------

    private fun afterLaunch(): AttemptBudget = AttemptBudget().apply { record(StartCommand.LAUNCH) }

    @Test
    fun `ricerca vuota negata con opt-in spento anche dopo un'apertura`() {
        val b = afterLaunch()
        assertFalse(b.allows(StartCommand.SEARCH, stopped, inCall = false, searchEnabled = false))
        // Spento di default: senza il parametro non si invia mai.
        assertFalse(b.allows(StartCommand.SEARCH, stopped, inCall = false))
    }

    @Test
    fun `ricerca vuota negata senza un'apertura nel tentativo`() {
        assertFalse(AttemptBudget().allows(StartCommand.SEARCH, stopped, inCall = false, searchEnabled = true))
        // PLAY e ripresa non bastano: serve un'apertura (cadenza del backoff).
        val b = AttemptBudget()
        b.record(StartCommand.RESUME)
        b.record(StartCommand.PLAY, PlayMethod.SESSION)
        b.record(StartCommand.PLAY_PAUSE, PlayMethod.SYSTEM_KEY)
        assertFalse(b.allows(StartCommand.SEARCH, stopped, inCall = false, searchEnabled = true))
    }

    @Test
    fun `ricerca vuota permessa una volta dopo un'apertura mai due`() {
        val b = afterLaunch()
        assertEquals(1, b.maxSearches)
        assertTrue(b.allows(StartCommand.SEARCH, stopped, inCall = false, searchEnabled = true))
        b.record(StartCommand.SEARCH)
        assertFalse(b.allows(StartCommand.SEARCH, stopped, inCall = false, searchEnabled = true))
        assertEquals(1, b.searches)
    }

    @Test
    fun `ricerca vuota negata se sta partendo suona o in chiamata`() {
        val b = afterLaunch()
        assertFalse(b.allows(StartCommand.SEARCH, PlaybackPhase.STARTING, inCall = false, searchEnabled = true))
        assertFalse(b.allows(StartCommand.SEARCH, PlaybackPhase.PLAYING, inCall = false, searchEnabled = true))
        assertFalse(b.allows(StartCommand.SEARCH, stopped, inCall = true, searchEnabled = true))
    }

    @Test
    fun `ricerca vuota negata con tetto zero`() {
        val b = AttemptBudget(maxSearches = 0).apply { record(StartCommand.LAUNCH) }
        assertFalse(b.allows(StartCommand.SEARCH, stopped, inCall = false, searchEnabled = true))
    }

    @Test
    fun `passo della ricerca vuota senza metodo e conteggio nell'esito`() {
        val b = AttemptBudget(startedAtMs = 10L, pkg = "com.spotify.music")
        b.record(StartCommand.PLAY, PlayMethod.SESSION)
        b.record(StartCommand.LAUNCH)
        // Il metodo passato per errore con SEARCH non finisce tra i metodi di play.
        b.record(StartCommand.SEARCH, PlayMethod.SYSTEM_KEY)
        assertEquals(
            listOf(
                AttemptStep(StartCommand.PLAY, PlayMethod.SESSION),
                AttemptStep(StartCommand.LAUNCH, null),
                AttemptStep(StartCommand.SEARCH, null),
            ),
            b.steps,
        )
        assertEquals(listOf(PlayMethod.SESSION), b.methods)
        val o = b.outcome(AttemptResult.PLAYING, 500L)
        assertEquals(1, o.searches)
        assertEquals(1, o.launches)
        assertEquals(0, AttemptBudget().outcome(AttemptResult.NO_MUSIC, 0L).searches)
        assertNull(MediaKeys.keyFor(StartCommand.SEARCH))
    }

    // ---------- NOTIFICATION (Play dalla notifica, Piano N° 12) ----------

    @Test
    fun `play dalla notifica tetto separato non consuma i PLAY normali`() {
        val b = AttemptBudget()
        assertEquals(1, b.maxNotificationPlays)
        assertFalse(b.allowsPlay(PlayMethod.NOTIFICATION, stopped, inCall = false))
        assertTrue(
            b.allowsPlay(PlayMethod.NOTIFICATION, stopped, inCall = false, notificationEnabled = true),
        )
        b.record(StartCommand.PLAY, PlayMethod.NOTIFICATION)
        assertEquals(1, b.notificationPlays)
        assertEquals(0, b.plays)
        assertFalse(
            b.allowsPlay(PlayMethod.NOTIFICATION, stopped, inCall = false, notificationEnabled = true),
        )
        // I due PLAY normali restano interi.
        assertTrue(b.allowsPlay(PlayMethod.SESSION, stopped, inCall = false))
        b.record(StartCommand.PLAY, PlayMethod.SESSION)
        b.record(StartCommand.PLAY, PlayMethod.SYSTEM_KEY)
        assertEquals(2, b.plays)
        assertFalse(b.allowsPlay(PlayMethod.SYSTEM_KEY, stopped, inCall = false))
        val o = b.outcome(AttemptResult.NO_MUSIC, 1_000L)
        assertEquals(1, o.notificationPlays)
        assertEquals(2, o.plays)
        assertEquals(
            listOf(PlayMethod.NOTIFICATION, PlayMethod.SESSION, PlayMethod.SYSTEM_KEY),
            o.methods,
        )
    }

    @Test
    fun `play dalla notifica negato in chiamata o se non e ferma`() {
        val b = AttemptBudget()
        assertFalse(
            b.allowsPlay(PlayMethod.NOTIFICATION, stopped, inCall = true, notificationEnabled = true),
        )
        assertFalse(
            b.allowsPlay(PlayMethod.NOTIFICATION, PlaybackPhase.STARTING, inCall = false, notificationEnabled = true),
        )
        assertFalse(
            b.allowsPlay(PlayMethod.NOTIFICATION, PlaybackPhase.PLAYING, inCall = false, notificationEnabled = true),
        )
        assertFalse(b.allowsPlay(PlayMethod.SESSION, stopped, inCall = true))
        assertFalse(b.allowsPlay(PlayMethod.SESSION, PlaybackPhase.PLAYING, inCall = false))
    }

    @Test
    fun `PLAY_PAUSE di riserva anche dopo il solo play dalla notifica`() {
        val b = AttemptBudget()
        assertFalse(b.allows(StartCommand.PLAY_PAUSE, stopped, inCall = false, playPauseEnabled = true))
        b.record(StartCommand.PLAY, PlayMethod.NOTIFICATION)
        assertTrue(b.allows(StartCommand.PLAY_PAUSE, stopped, inCall = false, playPauseEnabled = true))
    }

    @Test
    fun `avoid del budget separa PLAY normali e notifica`() {
        val b = AttemptBudget()
        // Opt-in spento: N da evitare, gli altri no.
        assertEquals(setOf(PlayMethod.NOTIFICATION), b.avoidMethods(notificationEnabled = false))
        assertEquals(emptySet<PlayMethod>(), b.avoidMethods(notificationEnabled = true))
        b.record(StartCommand.PLAY, PlayMethod.SESSION)
        b.record(StartCommand.PLAY, PlayMethod.SYSTEM_KEY)
        // PLAY normali esauriti: S B K da evitare, N ancora possibile con opt-in.
        assertEquals(
            setOf(PlayMethod.SESSION, PlayMethod.APP_BUTTON, PlayMethod.SYSTEM_KEY),
            b.avoidMethods(notificationEnabled = true),
        )
        b.record(StartCommand.PLAY, PlayMethod.NOTIFICATION)
        assertEquals(PlayMethod.entries.toSet(), b.avoidMethods(notificationEnabled = true))
    }

    @Test
    fun `tetto totale sei comandi con ricerca vuota`() {
        val b = AttemptBudget()
        b.record(StartCommand.RESUME)
        b.record(StartCommand.PLAY, PlayMethod.APP_BUTTON)
        b.record(StartCommand.LAUNCH)
        b.record(StartCommand.PLAY, PlayMethod.SYSTEM_KEY)
        b.record(StartCommand.PLAY_PAUSE, PlayMethod.SYSTEM_KEY)
        assertTrue(b.allows(StartCommand.SEARCH, stopped, inCall = false, searchEnabled = true))
        b.record(StartCommand.SEARCH)
        assertEquals(6, b.steps.size)
        // Senza opt-in completa il Play dalla notifica non si aggiunge: massimo 6.
        assertEquals(0, b.notificationPlays)
        assertFalse(b.allowsPlay(PlayMethod.NOTIFICATION, stopped, inCall = false))
        for (cmd in StartCommand.entries) {
            assertFalse(
                cmd.name,
                b.allows(cmd, stopped, inCall = false, playPauseEnabled = true, searchEnabled = true),
            )
        }
    }

    // ---------- SEARCH prima dell'apertura (Piano N° 38) ----------

    @Test
    fun `SEARCH prima dell'apertura solo se richiesto`() {
        val b = AttemptBudget()
        assertTrue(b.allows(StartCommand.SEARCH, stopped, inCall = false, searchEnabled = true, beforeOpening = true))
        assertFalse(b.allows(StartCommand.SEARCH, stopped, inCall = false, searchEnabled = true, beforeOpening = false))
        assertFalse(b.allows(StartCommand.SEARCH, stopped, inCall = false, searchEnabled = true))
    }

    @Test
    fun `SEARCH prima dell'apertura una volta sola e mai senza scelta del dispositivo`() {
        val b = AttemptBudget()
        assertFalse(b.allows(StartCommand.SEARCH, stopped, inCall = false, searchEnabled = false, beforeOpening = true))
        b.record(StartCommand.SEARCH)
        assertFalse(b.allows(StartCommand.SEARCH, stopped, inCall = false, searchEnabled = true, beforeOpening = true))
    }

    @Test
    fun `SEARCH prima dell'apertura negata con pagina scelta, in chiamata o musica non ferma`() {
        val u = AttemptBudget().apply { record(StartCommand.URL) }
        assertFalse(u.allows(StartCommand.SEARCH, stopped, inCall = false, searchEnabled = true, beforeOpening = true))
        val b = AttemptBudget()
        assertFalse(b.allows(StartCommand.SEARCH, stopped, inCall = true, searchEnabled = true, beforeOpening = true))
        assertFalse(b.allows(StartCommand.SEARCH, PlaybackPhase.STARTING, inCall = false, searchEnabled = true, beforeOpening = true))
        assertFalse(b.allows(StartCommand.SEARCH, PlaybackPhase.PLAYING, inCall = false, searchEnabled = true, beforeOpening = true))
    }
}

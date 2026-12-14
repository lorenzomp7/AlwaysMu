package com.alwaysmu.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

/**
 * QA dei 10 branch del fork lmainetti002 (integrati in d6b145c...9200a4b).
 * I due test che dimostravano un difetto («GUASTO») ora verificano la correzione (B2 e I3); quelli
 * con «documenta» descrivono un rischio noto o un comportamento voluto.
 */
class QaForkTest {

    private val spotify = "com.spotify.music"
    private val deezer = "deezer.android.app"
    private val t0 = 5_000_000L

    private fun note(pkg: String, detail: String, value: Long, at: Long = 1_700_000_000_000L) =
        LogEvent(at, LogType.FIRST_NOTE, pkg, detail, value)

    // =====================================================================
    // RelaunchBackoff (N° 20)
    // =====================================================================

    @Test
    fun `backoff orologio all'indietro non blocca e non dà attese negative`() {
        val s = RelaunchBackoff.State(consecutiveFailures = 3, lastAttemptAtMs = t0)
        // L'utente o la rete riportano l'ora indietro di un'ora: si può riaprire (fail-open).
        assertTrue(RelaunchBackoff.canLaunch(s, t0 - 3_600_000L))
        assertEquals(0L, RelaunchBackoff.remainingMs(s, t0 - 3_600_000L))
        // Dopo l'apertura l'attesa riparte dall'ora nuova (più vecchia) e vale di nuovo per intero.
        val after = RelaunchBackoff.onLaunch(s, t0 - 3_600_000L)
        assertFalse(RelaunchBackoff.canLaunch(after, t0 - 3_600_000L + 1))
        assertEquals(RelaunchBackoff.delayMs(3), RelaunchBackoff.remainingMs(after, t0 - 3_600_000L))
    }

    @Test
    fun `backoff orologio in avanti libera subito l'apertura`() {
        val s = RelaunchBackoff.State(consecutiveFailures = 5, lastAttemptAtMs = t0)
        assertTrue(RelaunchBackoff.canLaunch(s, t0 + 365L * 24 * 3_600_000L))
        assertEquals(0L, RelaunchBackoff.remainingMs(s, t0 + 365L * 24 * 3_600_000L))
    }

    @Test
    fun `backoff stato rovinato o di versioni vecchie`() {
        // Nessuna chiave salvata (versione precedente): stato vuoto, apertura libera.
        assertTrue(RelaunchBackoff.canLaunch(RelaunchBackoff.State(), t0))
        // Valori fuori misura che Prefs dovrebbe già limitare: la policy resta coerente lo stesso.
        assertEquals(RelaunchBackoff.MIN_GAP_MS, RelaunchBackoff.delayMs(-7)) // mai sotto i 5 min (I2)
        assertEquals(30 * 60_000L, RelaunchBackoff.delayMs(999))
        assertTrue(RelaunchBackoff.canLaunch(RelaunchBackoff.State(consecutiveFailures = 999, lastAttemptAtMs = -5L), t0))
        assertTrue(RelaunchBackoff.canLaunch(RelaunchBackoff.State(consecutiveFailures = 4, lastAttemptAtMs = Long.MIN_VALUE), t0))
        // Ultimo tentativo nel futuro remoto (ora sbagliata quando fu salvato): non blocca per anni.
        val future = RelaunchBackoff.State(consecutiveFailures = 5, lastAttemptAtMs = Long.MAX_VALUE)
        assertTrue(RelaunchBackoff.canLaunch(future, t0))
        assertEquals(0L, RelaunchBackoff.remainingMs(future, t0))
    }

    @Test
    fun `backoff solo NO_MUSIC con un'apertura conta come fallimento`() {
        val s = RelaunchBackoff.State(consecutiveFailures = 2, lastAttemptAtMs = t0)
        for (r in listOf(AttemptResult.CANCELLED, AttemptResult.STILL_STARTING)) {
            assertEquals(s, RelaunchBackoff.onAttemptFinished(s, r, launches = 1).state)
        }
        assertEquals(s, RelaunchBackoff.onAttemptFinished(s, AttemptResult.NO_MUSIC, launches = 0).state)
        assertEquals(3, RelaunchBackoff.onAttemptFinished(s, AttemptResult.NO_MUSIC, launches = 1).state.consecutiveFailures)
        assertEquals(RelaunchBackoff.State(), RelaunchBackoff.onAttemptFinished(s, AttemptResult.PLAYING, launches = 0).state)
    }

    @Test
    fun `backoff con AttemptBudget anche un intent rifiutato conta come apertura`() {
        val budget = AttemptBudget(startedAtMs = 0L, pkg = spotify)
        assertTrue(budget.allows(StartCommand.LAUNCH, PlaybackPhase.STOPPED, inCall = false))
        budget.record(StartCommand.LAUNCH)
        // Seconda apertura nello stesso tentativo vietata; in chiamata nessuna apertura.
        assertFalse(budget.allows(StartCommand.LAUNCH, PlaybackPhase.STOPPED, inCall = false))
        assertFalse(AttemptBudget().allows(StartCommand.LAUNCH, PlaybackPhase.STOPPED, inCall = true))
        val o = budget.outcome(AttemptResult.NO_MUSIC, 10_000L)
        val u = RelaunchBackoff.onAttemptFinished(RelaunchBackoff.State(), o.result, o.launches)
        assertEquals(1, u.state.consecutiveFailures)
    }

    @Test
    fun `backoff sequenze casuali invarianti e una sola notifica per serie`() {
        val rnd = Random(20)
        repeat(300) {
            var s = RelaunchBackoff.State()
            var now = 1_000_000L
            var notices = 0
            repeat(60) {
                now += rnd.nextLong(-120_000L, 40 * 60_000L) // anche orologio all'indietro
                when (rnd.nextInt(6)) {
                    0 -> s = RelaunchBackoff.onConnection().also { notices = 0 }
                    1 -> if (RelaunchBackoff.canLaunch(s, now)) s = RelaunchBackoff.onLaunch(s, now)
                    else -> {
                        val result = AttemptResult.entries[rnd.nextInt(AttemptResult.entries.size)]
                        val before = s
                        val u = RelaunchBackoff.onAttemptFinished(s, result, rnd.nextInt(0, 2))
                        s = u.state
                        if (result == AttemptResult.PLAYING) notices = 0
                        if (u.shouldNotify) {
                            assertEquals(RelaunchBackoff.MAX_FAILURES, s.consecutiveFailures)
                            assertFalse(before.noticeSent)
                            notices++
                            s = RelaunchBackoff.onNoticeSent(s)
                        }
                    }
                }
                assertTrue(s.consecutiveFailures in 0..RelaunchBackoff.MAX_FAILURES)
                assertTrue(notices <= 1)
                val rem = RelaunchBackoff.remainingMs(s, now)
                assertTrue(rem in 0..RelaunchBackoff.delayMs(s.consecutiveFailures))
                assertEquals(rem == 0L, RelaunchBackoff.canLaunch(s, now))
            }
        }
    }

    @Test
    fun `backoff notifica non segnata come inviata viene riproposta`() {
        // Canale disattivato: il servizio non chiama onNoticeSent, la policy chiede di nuovo.
        val s = RelaunchBackoff.State(consecutiveFailures = 5, lastAttemptAtMs = t0)
        assertTrue(RelaunchBackoff.onAttemptFinished(s, AttemptResult.NO_MUSIC, 1).shouldNotify)
        assertFalse(RelaunchBackoff.onAttemptFinished(RelaunchBackoff.onNoticeSent(s), AttemptResult.NO_MUSIC, 1).shouldNotify)
    }

    @Test
    fun `backoff solo una connessione vera lo azzera`() {
        assertTrue(ConnectGrace.resetsRelaunchBackoff(AddedOutput.CONNECT))
        assertFalse(ConnectGrace.resetsRelaunchBackoff(AddedOutput.RECONNECT_BLIP))
        assertFalse(ConnectGrace.resetsRelaunchBackoff(AddedOutput.DUPLICATE))
        assertFalse(ConnectGrace.resetsRelaunchBackoff(AddedOutput.IN_CAR_MODE))
    }

    // =====================================================================
    // PlaybackUsagePolicy
    // =====================================================================

    @Test
    fun `lettore musicale in pausa non blocca l'avvio nella versione standard`() {
        // Spotify (o qualunque app) in pausa: il suo AudioTrack resta registrato e
        // AudioManager.getActivePlaybackConfigurations() lo riporta con USAGE_MEDIA anche da fermo
        // (lo stato del lettore è un'API di sistema, l'app non lo vede). Il flusso musica è inattivo.
        val usagesWhilePaused = setOf(PlaybackUsagePolicy.USAGE_MEDIA)
        val usage = PlaybackUsagePolicy.hasMediaOrGameUsage(usagesWhilePaused, standardFlavor = true)
        assertTrue(usage)
        val phase = PlaybackPhases.of(streamActive = false, sessions = emptyList(), nowMs = t0)
        assertEquals(PlaybackPhase.STOPPED, phase)
        // Con la fase STOPPED (flusso inattivo) gli usage non sono audio: runCheck avvia, probeStream
        // vede la pausa e postAttempt non annulla il tentativo.
        assertFalse(
            "un lettore in pausa non deve bloccare l'avvio",
            PlaybackUsagePolicy.isMediaOrGameAudio(usage, musicActive = false),
        )
    }

    @Test
    fun `usage solo media e giochi nella standard mai nella completa`() {
        val all = listOf(
            PlaybackUsagePolicy.USAGE_MEDIA, PlaybackUsagePolicy.USAGE_VOICE_COMMUNICATION,
            PlaybackUsagePolicy.USAGE_ALARM, PlaybackUsagePolicy.USAGE_GAME, 0, -1, 999,
        )
        for (u in all) assertFalse(PlaybackUsagePolicy.hasMediaOrGameUsage(setOf(u), standardFlavor = false))
        assertFalse(PlaybackUsagePolicy.hasMediaOrGameUsage(emptySet(), standardFlavor = true))
        assertFalse(PlaybackUsagePolicy.hasMediaOrGameUsage(listOf(2, 4, 0, 999), standardFlavor = true))
        assertTrue(PlaybackUsagePolicy.hasMediaOrGameUsage(listOf(2, 14), standardFlavor = true))
        // Audio attribuito solo col flusso musica attivo.
        assertTrue(PlaybackUsagePolicy.isMediaOrGameAudio(true, musicActive = true))
        assertFalse(PlaybackUsagePolicy.isMediaOrGameAudio(false, musicActive = true))
    }

    // =====================================================================
    // SpotifyBroadcastPolicy
    // =====================================================================

    @Test
    fun `broadcast spotify playing rimasto vero dopo la chiusura di Spotify non blocca l'avvio`() {
        // Spotify manda playing=true e poi viene chiuso (scorri via, crash, «Arresto forzato»,
        // disinstallazione): nessun playing=false arriva più. Lo stato ora scade: vale solo entro
        // 60 s e solo col flusso audio locale attivo.
        val lastBroadcast = SpotifyBroadcastPolicy.playingState(
            SpotifyBroadcastPolicy.ACTION_PLAYBACK_STATE_CHANGED, hasPlayingExtra = true, playing = true,
        )
        val last = SpotifyBroadcast(lastBroadcast!!, t0)
        val anHourLater = t0 + 3_600_000L
        assertFalse(SpotifyBroadcastPolicy.isPlaying(last, anHourLater, audioActive = false, spotifyInstalled = true))
        assertFalse(SpotifyBroadcastPolicy.isPlaying(last, anHourLater, audioActive = true, spotifyInstalled = true))
        assertFalse(SpotifyBroadcastPolicy.isPlaying(last, t0 + 1_000L, audioActive = false, spotifyInstalled = true))
        // Nello standard la fase dipende solo dal flusso audio: isAnyMusicPlaying() e playbackPhase()
        // dicono «ferma» e runCheck avvia.
        val phase = PlaybackPhases.of(false, emptyList(), anHourLater)
        assertEquals(
            "un segnale vecchio senza audio non deve contare come musica",
            PlaybackPhase.STOPPED, phase,
        )
    }

    @Test
    fun `broadcast spotify azione o extra mancanti ignorati`() {
        val a = SpotifyBroadcastPolicy.ACTION_PLAYBACK_STATE_CHANGED
        assertNull(SpotifyBroadcastPolicy.playingState(null, true, true))
        assertNull(SpotifyBroadcastPolicy.playingState("com.spotify.music.metadatachanged", true, true))
        assertNull(SpotifyBroadcastPolicy.playingState(a.uppercase(), true, true))
        assertNull(SpotifyBroadcastPolicy.playingState(a, hasPlayingExtra = false, playing = true))
        assertEquals(false, SpotifyBroadcastPolicy.playingState(a, true, false))
        assertFalse(SpotifyBroadcastPolicy.isPlaying(null, t0, audioActive = true, spotifyInstalled = true))
        assertFalse(SpotifyBroadcastPolicy.isPlaying(SpotifyBroadcast(false, t0), t0, true, true))
        assertTrue(SpotifyBroadcastPolicy.isPlaying(SpotifyBroadcast(true, t0), t0, true, true))
        assertFalse(SpotifyBroadcastPolicy.isPlaying(SpotifyBroadcast(true, t0), t0, true, spotifyInstalled = false))
    }

    // =====================================================================
    // SessionErrorPolicy e SessionCheckPolicy
    // =====================================================================

    @Test
    fun `errore della sessione solo per l'app scelta e solo STATE_ERROR`() {
        val err = PauseDetector.STATE_ERROR
        assertFalse(SessionErrorPolicy.isSelectedSessionInError(null, listOf(SessionSnapshot(spotify, err, 0))))
        assertFalse(SessionErrorPolicy.isSelectedSessionInError("", listOf(SessionSnapshot("", err, 0))))
        assertFalse(SessionErrorPolicy.isSelectedSessionInError(" ", listOf(SessionSnapshot(" ", err, 0))))
        assertFalse(SessionErrorPolicy.isSelectedSessionInError(spotify, listOf(SessionSnapshot(deezer, err, 0))))
        for (st in 0..11) {
            assertEquals(st == err, SessionErrorPolicy.isSelectedSessionInError(spotify, listOf(SessionSnapshot(spotify, st, 0))))
        }
        // Due sessioni della stessa app (attiva + recuperata dalla notifica): basta una in errore.
        assertTrue(
            SessionErrorPolicy.isSelectedSessionInError(
                spotify, listOf(SessionSnapshot(spotify, PlaybackPhases.STATE_PAUSED, 1), SessionSnapshot(spotify, err, 1)),
            ),
        )
    }

    @Test
    fun `errore della sessione non scade`() {
        // Un errore vecchio resta un errore: nessun limite di tempo (Piano N° 41), la decisione è
        // sempre riprova, aspetta o segnala, mai null, anche dopo un'ora.
        val old = SessionSnapshot(spotify, PauseDetector.STATE_ERROR, updatedAtMs = 1L)
        assertTrue(SessionErrorPolicy.isSelectedSessionInError(spotify, listOf(old)))
        val since = SessionErrorPolicy.errorSince(true, null, t0)
        assertEquals(t0, SessionErrorPolicy.errorSince(true, since, t0 + 3_600_000L))
        val backoff = RelaunchBackoff.onSessionErrorTry(RelaunchBackoff.State(), t0)
        assertNotNull(SessionErrorPolicy.decide(true, backoff, t0 + 60_000L))
        assertNotNull(SessionErrorPolicy.decide(true, backoff, t0 + 3_600_000L))
        // ERROR resta comunque un RESET del rilevatore della pausa (mai una pausa dell'utente).
        assertEquals(SessionPauseEvent.RESET, PauseDetector.sessionEvent(PauseDetector.STATE_ERROR))
    }

    @Test
    fun `annullo del tentativo solo in tentativo con l'app scelta in errore`() {
        val err = PauseDetector.STATE_ERROR
        assertTrue(SessionErrorPolicy.shouldCancelAttempt(spotify, spotify, err, true))
        assertFalse(SessionErrorPolicy.shouldCancelAttempt(spotify, spotify, err, false))
        assertFalse(SessionErrorPolicy.shouldCancelAttempt(spotify, deezer, err, true))
        assertFalse(SessionErrorPolicy.shouldCancelAttempt(null, null, err, true))
        assertFalse(SessionErrorPolicy.shouldCancelAttempt("", "", err, true))
        assertFalse(SessionErrorPolicy.shouldCancelAttempt(spotify, spotify, PlaybackPhases.STATE_PAUSED, true))
    }

    @Test
    fun `controllo immediato tabella di verità`() {
        // M2: solo ERROR o il cambio della sessione o dell'app seguita, mai STOPPED/NONE/pausa.
        for (en in listOf(true, false)) for (d in listOf(true, false)) for (a in listOf(true, false))
            for (st in 0..11) for (changed in listOf(true, false)) {
                val expected = en && !d && !a && (st == PauseDetector.STATE_ERROR || changed)
                assertEquals(expected, SessionCheckPolicy.shouldCheckImmediately(en, d, a, st, changed))
            }
    }

    // =====================================================================
    // NotificationSessionRegistry
    // =====================================================================

    @Test
    fun `registro sessioni chiavi vuote ignorate e sostituzione completa`() {
        val r = NotificationSessionRegistry<String>()
        r.upsert("", "t0")
        r.upsert("   ", "t0")
        assertEquals(emptyList<String>(), r.tokens())
        r.upsert("k1", "a")
        r.upsert("k2", "b")
        r.replace(listOf(NotificationSessionRegistry.Entry("k3", "c"), NotificationSessionRegistry.Entry("", "z")))
        assertEquals(listOf("c"), r.tokens())
        // Stessa chiave due volte nella sostituzione: vince l'ultima.
        r.replace(listOf(NotificationSessionRegistry.Entry("k", "x"), NotificationSessionRegistry.Entry("k", "y")))
        assertEquals(listOf("y"), r.tokens())
        r.upsert("k", null)
        assertEquals(emptyList<String>(), r.tokens())
        r.remove("mai-vista")
        r.clear()
        assertEquals(emptyList<String>(), r.tokens())
    }

    @Test
    fun `registro sessioni stesso token sotto due notifiche resta finché ne esiste una`() {
        val r = NotificationSessionRegistry<String>()
        r.upsert("n1", "tok")
        r.upsert("n2", "tok")
        assertEquals(listOf("tok"), r.tokens())
        r.remove("n1")
        assertEquals(listOf("tok"), r.tokens())
        r.remove("n2")
        assertEquals(emptyList<String>(), r.tokens())
    }

    @Test
    fun `registro sessioni sequenze casuali uguali a un modello`() {
        val rnd = Random(7)
        val r = NotificationSessionRegistry<Int>()
        val model = linkedMapOf<String, Int>()
        repeat(5_000) {
            val key = listOf("", "a", "b", "c", "d").random(rnd)
            val tok = rnd.nextInt(4)
            when (rnd.nextInt(5)) {
                0 -> { r.upsert(key, tok); if (key.isNotBlank()) model[key] = tok }
                1 -> { r.upsert(key, null); model.remove(key) }
                2 -> { r.remove(key); model.remove(key) }
                3 -> if (rnd.nextInt(20) == 0) { r.clear(); model.clear() }
                else -> {
                    val entries = (0 until rnd.nextInt(4)).map {
                        NotificationSessionRegistry.Entry(listOf("", "a", "b", "e").random(rnd), rnd.nextInt(4))
                    }
                    r.replace(entries)
                    model.clear()
                    entries.filter { it.notificationKey.isNotBlank() }.forEach { model[it.notificationKey] = it.token }
                }
            }
            assertEquals(model.values.distinct(), r.tokens())
        }
    }

    @Test
    fun `registro sessioni accessi concorrenti senza eccezioni`() {
        val r = NotificationSessionRegistry<Int>()
        val errors = java.util.concurrent.atomic.AtomicInteger()
        val threads = (0 until 4).map { id ->
            Thread {
                try {
                    repeat(20_000) { i ->
                        r.upsert("k${i % 7}", if (i % 3 == 0) null else id)
                        if (i % 11 == 0) r.replace(listOf(NotificationSessionRegistry.Entry("k$id", i)))
                        r.tokens()
                    }
                } catch (e: Throwable) {
                    errors.incrementAndGet()
                }
            }
        }
        threads.forEach { it.start() }
        threads.forEach { it.join() }
        assertEquals(0, errors.get())
    }

    // =====================================================================
    // ConnectionTimingPolicy + StartupVerify.initialDelayMs
    // =====================================================================

    @Test
    fun `tempi connessione righe di versioni vecchie senza pacchetto ignorate`() {
        // Prima del fork NOTE aveva pkg vuoto e detail CMD|SELF.
        val old = List(5) { note("", "SELF", 20_000L) }
        assertEquals(
            ConnectionTimingPolicy.Timings(10_000L, 10_000L),
            ConnectionTimingPolicy.timings(0, listOf(spotify), spotify, old),
        )
    }

    @Test
    fun `tempi connessione valori ai bordi`() {
        // Negativi e oltre FirstNote.MAX_MS scartati: restano 2 misure valide, troppo poche.
        val ev = listOf(note(spotify, "SELF", -1L), note(spotify, "SELF", FirstNote.MAX_MS + 1), note(spotify, "SELF", 12_000L), note(spotify, "SELF", 12_000L))
        assertEquals(10_000L, ConnectionTimingPolicy.timings(0, listOf(spotify), spotify, ev).connectionGraceMs)
        // Valore massimo ammesso: tetto di 30 s.
        val big = List(3) { note(spotify, "SELF", FirstNote.MAX_MS) }
        assertEquals(30_000L, ConnectionTimingPolicy.timings(0, listOf(spotify), spotify, big).connectionGraceMs)
        // Zero: misura valida, ma vince la finestra di base.
        val zero = List(3) { note(spotify, "SELF", 0L) }
        assertEquals(10_000L, ConnectionTimingPolicy.timings(0, listOf(spotify), spotify, zero).connectionGraceMs)
        // Secondi dell'utente fuori misura: limitati a 0..30.
        assertEquals(30_000L, ConnectionTimingPolicy.timings(999, listOf(spotify), spotify, emptyList()).connectionGraceMs)
        assertEquals(10_000L, ConnectionTimingPolicy.timings(-5, listOf(spotify), spotify, emptyList()).connectionGraceMs)
        // Attesa dell'utente maggiore della misura: resta il minimo scelto dall'utente.
        assertEquals(25_000L, ConnectionTimingPolicy.timings(25, listOf(spotify), spotify, List(5) { note(spotify, "SELF", 12_000L) }).connectionGraceMs)
    }

    @Test
    fun `tempi connessione app non auto-riprendenti o chiave vuota invariate`() {
        val ev = List(5) { note(deezer, "SELF", 20_000L) }
        assertEquals(ConnectionTimingPolicy.Timings(3_000L, 3_000L), ConnectionTimingPolicy.timings(3, listOf(deezer), deezer, ev))
        assertEquals(ConnectionTimingPolicy.Timings(10_000L, 10_000L), ConnectionTimingPolicy.timings(0, listOf(spotify), "", List(5) { note("", "SELF", 20_000L) }))
    }

    @Test
    fun `tempi connessione proprietà su registri casuali`() {
        val rnd = Random(11)
        val details = listOf("SELF", "CMD", "LATE", "OTHER", "UNKNOWN", "", "self")
        repeat(2_000) {
            val events = (0 until rnd.nextInt(0, 30)).map {
                note(listOf(spotify, deezer, "").random(rnd), details.random(rnd), rnd.nextLong(-5_000L, 700_000L))
            }
            val user = rnd.nextInt(-3, 40)
            val t = ConnectionTimingPolicy.timings(user, listOf(spotify), spotify, events)
            val base = ConnectGrace.effectiveGraceMs(user, listOf(spotify))
            assertEquals(base, t.pauseArmingGraceMs)
            assertTrue(t.connectionGraceMs in base..ConnectGrace.MAX_GRACE_S * 1_000L)
        }
    }

    @Test
    fun `tempi connessione i nuovi codici NOTE sopravvivono al registro su disco`() {
        val events = listOf("CMD", "SELF", "LATE", "OTHER", "UNKNOWN").map { note(spotify, it, 12_345L) }
        val back = EventLog.parse(EventLog.write(events))
        assertEquals(events.map { it.detail }, back.map { it.detail })
        assertEquals(List(5) { spotify }, back.map { it.pkg })
        for (e in back) assertTrue(EventLogFormat.text(e).isNotEmpty())
    }

    @Test
    fun `tempi connessione documenta misure perse quando il registro supera MAX_EVENTS eventi`() {
        // Rischio: l'apprendimento vive solo nel registro diagnostico (MAX_EVENTS eventi, azzerabile).
        val learned = List(3) { note(spotify, "SELF", 13_000L) }
        assertEquals(14_000L, ConnectionTimingPolicy.timings(0, listOf(spotify), spotify, EventLog.parse(EventLog.write(learned))).connectionGraceMs)
        val noise = List(EventLog.MAX_EVENTS) { LogEvent(1_700_000_000_000L, LogType.COMMAND, spotify, "S", 0L) }
        val onDisk = EventLog.parse(EventLog.write(EventLog.merge(learned, noise)))
        assertEquals(10_000L, ConnectionTimingPolicy.timings(0, listOf(spotify), spotify, onDisk).connectionGraceMs)
    }

    @Test
    fun `tempi connessione documenta tetto dell'apprendimento alla finestra di armamento`() {
        // Una ripartenza a 18 s dalla connessione con base 10 s esce dalla finestra (10 + 5 s):
        // diventa LATE e non viene mai imparata. Il massimo imparabile è base + 5 s + 1 s.
        val arming = PauseArming()
        assertFalse(arming.onSelfResumeAfterConnect(t0, t0 + 18_000L, 10_000L))
        assertEquals("LATE", ConnectionTimingPolicy.noteDetail(false, false, true))
        val window = PauseArming.selfResumeWindowMs(10_000L)
        val best = List(5) { note(spotify, "SELF", window) }
        assertEquals(16_000L, ConnectionTimingPolicy.timings(0, listOf(spotify), spotify, best).connectionGraceMs)
    }

    @Test
    fun `tempi connessione dettaglio della prima nota`() {
        assertEquals("CMD", ConnectionTimingPolicy.noteDetail(true, true, true))
        assertEquals("CMD", ConnectionTimingPolicy.noteDetail(true, false, null))
        assertEquals("SELF", ConnectionTimingPolicy.noteDetail(false, true, true))
        assertEquals("OTHER", ConnectionTimingPolicy.noteDetail(false, true, false))
        // Standard senza sessioni: playingPackage() è null → mai SELF, l'apprendimento non parte.
        assertEquals("UNKNOWN", ConnectionTimingPolicy.noteDetail(false, true, null))
        assertEquals("LATE", ConnectionTimingPolicy.noteDetail(false, false, null))
    }

    @Test
    fun `attesa iniziale della verifica ai bordi`() {
        assertEquals(StartupVerify.DEFAULT_INITIAL_DELAY_MS, StartupVerify.initialDelayMs(""))
        assertEquals(StartupVerify.DEFAULT_INITIAL_DELAY_MS, StartupVerify.initialDelayMs(emptyList()))
        assertEquals(StartupVerify.DEFAULT_INITIAL_DELAY_MS, StartupVerify.initialDelayMs(deezer))
        assertEquals(StartupVerify.DEFAULT_INITIAL_DELAY_MS, StartupVerify.initialDelayMs("COM.SPOTIFY.MUSIC"))
        assertEquals(StartupVerify.SELF_RESUMING_INITIAL_DELAY_MS, StartupVerify.initialDelayMs(spotify))
        assertEquals(StartupVerify.SELF_RESUMING_INITIAL_DELAY_MS, StartupVerify.initialDelayMs(listOf(deezer, spotify)))
        // Resta sotto la regola rapida dei 15 s: una pausa dopo il primo controllo è ancora «rapida».
        assertTrue(StartupVerify.SELF_RESUMING_INITIAL_DELAY_MS < PauseArming.QUICK_PAUSE_MS)
        assertTrue(PauseArming.quickPause(t0, t0 + StartupVerify.SELF_RESUMING_INITIAL_DELAY_MS))
    }

    // =====================================================================
    // IdleCheckPolicy
    // =====================================================================

    @Test
    fun `controllo a riposo tabella e proprietà`() {
        val rnd = Random(3)
        repeat(3_000) {
            val d = OutputDecision.entries.random(rnd)
            val recon = rnd.nextBoolean()
            val timed = rnd.nextBoolean()
            val call = rnd.nextBoolean()
            val planned = rnd.nextLong(1_000L, 4_000_000L)
            val r = IdleCheckPolicy.nextCheckDelayMs(d, recon, timed, call, planned)
            if (recon) assertNull(r) else {
                r!!
                assertTrue(r >= planned)
                val slow = !call && !timed && (d == OutputDecision.WAIT_FOR_OUTPUT || d == OutputDecision.DEVICE_OFF)
                assertEquals(if (slow) maxOf(planned, IdleCheckPolicy.WAIT_POLL_INTERVAL_MS) else planned, r)
            }
        }
    }

    @Test
    fun `controllo a riposo interazioni con chiamate e DEVICE_OFF`() {
        // Pausa fino alla connessione vince anche sul controllo ogni 5 s in chiamata sotto Android 12.
        assertNull(IdleCheckPolicy.nextCheckDelayMs(OutputDecision.ALLOW, true, false, true, AfterCall.IN_CALL_POLL_MS))
        // DEVICE_OFF da DeviceProfiles.gate: controllo lento (60 s) invece dell'intervallo di 10 s.
        val off = DeviceProfiles.gate(OutputDecision.ALLOW, enabled = false)
        assertEquals(OutputDecision.DEVICE_OFF, off)
        assertEquals(60_000L, IdleCheckPolicy.nextCheckDelayMs(off, false, false, false, 10_000L))
        // In chiamata il ritmo stretto resta anche con l'uscita in attesa.
        assertEquals(5_000L, IdleCheckPolicy.nextCheckDelayMs(OutputDecision.WAIT_FOR_OUTPUT, false, false, true, 5_000L))
        // L'attesa dopo il noisy non viene rallentata.
        assertEquals(2_000L, IdleCheckPolicy.nextCheckDelayMs(OutputDecision.HOLD_AFTER_NOISY, false, false, false, 2_000L))
        assertFalse(DeviceProfiles.enforcesVolume(off, EffectiveSettings(enabled = true, appKey = spotify, volumePercent = 50, enforceVolume = true, graceSeconds = 0, openAppFirst = false)))
    }

    // =====================================================================
    // VolumeOverridePolicy
    // =====================================================================

    private val bt = DeviceKey(DeviceKind.BLUETOOTH, "Cuffie", "AB12")

    @Test
    fun `volume sequenze casuali invarianti`() {
        val rnd = Random(5)
        repeat(500) {
            var st = VolumeOverrideState()
            var current = rnd.nextInt(0, 16)
            var key: DeviceKey? = bt
            var conn = 0L
            var target = 8
            repeat(80) {
                when (rnd.nextInt(7)) {
                    0 -> current = rnd.nextInt(0, 16) // l'utente o il sistema cambiano il volume
                    1 -> key = listOf(bt, DeviceKey.SPEAKER, DeviceKey.CAR, null).random(rnd)
                    2 -> conn++
                    3 -> target = rnd.nextInt(0, 16)
                    else -> Unit
                }
                val before = st
                val p = VolumeOverridePolicy.plan(st, key, conn, target, current)
                val scope = before.outputKey != key || before.connectionId != conn || before.targetIndex != target
                if (!scope && before.userOverride) assertFalse(p.shouldApply)
                if (scope) {
                    assertFalse(p.state.userOverride)
                    assertEquals(current != target, p.shouldApply)
                }
                if (p.shouldApply) assertTrue(current != target)
                st = p.state
                if (p.shouldApply && rnd.nextInt(4) != 0) { // a volte applyVolume fallisce
                    st = VolumeOverridePolicy.onApplied(st)
                    current = target
                }
                assertEquals(key, st.outputKey)
                assertEquals(target, st.targetIndex)
            }
        }
    }

    @Test
    fun `volume applicazione fallita viene ritentata e non scambiata per un cambio manuale`() {
        var st = VolumeOverrideState()
        repeat(3) {
            val p = VolumeOverridePolicy.plan(st, bt, 1L, 10, 4)
            assertTrue(p.shouldApply)
            assertFalse(p.state.userOverride)
            st = p.state // applyVolume ha restituito false: niente onApplied
        }
    }

    @Test
    fun `volume documenta cambio di volume del sistema preso per manuale`() {
        // Rischio: il volume assoluto Bluetooth o il «volume sicuro» cambiano l'indice dopo che
        // AlwaysMu l'ha impostato; senza «Mantieni» la policy non distingue e rispetta il nuovo indice.
        var st = VolumeOverridePolicy.plan(VolumeOverrideState(), bt, 1L, 12, 5).state
        st = VolumeOverridePolicy.onApplied(st)
        val p = VolumeOverridePolicy.plan(st, bt, 1L, 12, 9) // il sistema riporta a 9
        assertTrue(p.state.userOverride)
        assertFalse(p.shouldApply)
        // Con «Mantieni» acceso (I5) il volume si impone sempre: il 9 torna a 12.
        val kept = VolumeOverridePolicy.plan(st, bt, 1L, 12, 9, enforceVolume = true)
        assertTrue(kept.shouldApply)
        assertFalse(kept.state.userOverride)
    }

    @Test
    fun `volume documenta scelta dell'utente persa dopo un breve cambio di uscita`() {
        var st = VolumeOverridePolicy.onApplied(VolumeOverridePolicy.plan(VolumeOverrideState(), bt, 1L, 12, 5).state)
        st = VolumeOverridePolicy.plan(st, bt, 1L, 12, 6).state // l'utente abbassa a 6
        assertTrue(st.userOverride)
        st = VolumeOverridePolicy.plan(st, DeviceKey.SPEAKER, 1L, 12, 6).state // instradamento passa all'altoparlante
        val back = VolumeOverridePolicy.plan(st, bt, 1L, 12, 6) // torna alle cuffie, stessa connessione
        assertTrue(back.shouldApply) // il 6 dell'utente viene sovrascritto con 12
    }

    // =====================================================================
    // SnoozePolicy: pausa della sessione a schermo spento e controllo unico alla scadenza
    // =====================================================================

    private fun confirm(
        source: PauseSource, screenOn: Boolean, auto: Int = 10, already: Boolean = false, busy: Boolean = false,
        music: Boolean = false, allowed: Boolean = true, call: Boolean = false, event: Long = 0L,
    ) = SnoozePolicy.confirmAutoSnooze(source, auto, already, busy, music, allowed, call, screenOn, event, t0, t0 + SnoozePolicy.CONFIRM_MS)

    @Test
    fun `pausa della sessione a schermo spento ora confermata`() {
        assertTrue(confirm(PauseSource.SESSION, screenOn = false))
    }

    @Test
    fun `schermo e provenienza non cambiano mai l'esito della conferma`() {
        val rnd = Random(9)
        repeat(3_000) {
            val auto = rnd.nextInt(-1, 3)
            val already = rnd.nextBoolean(); val busy = rnd.nextBoolean(); val music = rnd.nextBoolean()
            val allowed = rnd.nextBoolean(); val call = rnd.nextBoolean()
            val ev = listOf(0L, t0 - 1_000L, t0 + 1_000L, t0 + 10_000L).random(rnd)
            val results = PauseSource.entries.flatMap { s ->
                listOf(true, false).map { scr -> confirm(s, scr, auto, already, busy, music, allowed, call, ev) }
            }
            assertEquals(1, results.distinct().size)
            if (call || busy || already || !allowed || music || auto <= 0) assertFalse(results.first())
        }
    }

    @Test
    fun `pausa a tempo controllo a ogni intervallo e alla scadenza ai bordi`() {
        val min = Prefs.MIN_INTERVAL_S * 1000L
        // Mai un solo controllo lontano (I1): al massimo un intervallo, così il wake lock non scade prima.
        assertEquals(30_000L, SnoozePolicy.nextCheckDelayMs(t0 + SnoozePolicy.LONG_MS, false, t0, 30_000L, min))
        assertEquals(SnoozePolicy.LONG_MS, SnoozePolicy.nextCheckDelayMs(t0 + SnoozePolicy.LONG_MS, false, t0, 2 * SnoozePolicy.LONG_MS, min))
        assertEquals(30_000L, SnoozePolicy.nextCheckDelayMs(t0, false, t0, 30_000L, min)) // scaduta adesso
        assertEquals(min, SnoozePolicy.nextCheckDelayMs(t0 + 1, false, t0, 30_000L, min))
        assertEquals(30_000L, SnoozePolicy.nextCheckDelayMs(t0 + SnoozePolicy.LONG_MS, true, t0, 30_000L, min))
        // Valore rovinato: dropStaleSnooze lo toglie prima, perché isStale lo riconosce.
        assertTrue(SnoozePolicy.isStale(Long.MAX_VALUE, t0))
        assertFalse(SnoozePolicy.isStale(t0 + SnoozePolicy.MAX_SNOOZE_MS, t0))
        // Anche con la pausa massima il ritardo resta l'intervallo.
        assertEquals(10_000L, SnoozePolicy.nextCheckDelayMs(t0 + SnoozePolicy.MAX_SNOOZE_MS, false, t0, 10_000L, min))
    }

    @Test
    fun `pausa dell'utente con fermata entro 15 s da un comando anche dalla sessione`() {
        val d = PauseDetector()
        d.onPoll(true, true, false, t0)
        assertTrue(d.onPoll(false, true, false, t0 + 2_000L, quick = PauseArming.quickPause(t0, t0 + 2_000L)))
        assertTrue(confirm(PauseSource.SESSION, screenOn = false))
        assertFalse(confirm(PauseSource.SESSION, screenOn = false, call = true))
    }

    // =====================================================================
    // CompanionWake e StartupHold
    // =====================================================================

    @Test
    fun `risveglio companion solo con servizio e opzione attivi e senza togliere l'attesa all'avvio`() {
        for (s in listOf(true, false)) for (w in listOf(true, false)) {
            assertEquals(s && w, CompanionWakePolicy.shouldWake(s, w))
        }
        // Il servizio parte col motivo RESTART: l'attesa dopo boot o aggiornamento resta com'era.
        assertEquals(StartReason.RESTART, StartReason.parse(StartReason.RESTART.code, true))
        val hold = StartupHold.onStart(StartupHold(), StartReason.BOOT, t0, 30_000L)
        assertEquals(hold, StartupHold.onStart(hold, StartReason.RESTART, t0 + 1_000L, 30_000L))
        assertTrue(StartupHold.remainingMs(hold, t0 + 1_000L) > 0L)
        // Fuori dai 5 minuti dal boot l'uscita già presente non apre la finestra di connessione.
        assertFalse(ConnectGrace.startupConnect(true, ConnectGrace.STARTUP_CONNECT_MS + 1))
    }
}

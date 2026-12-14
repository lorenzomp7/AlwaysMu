package com.alwaysmu.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Piano N° 21, fase B: sequenza, tetti, annullamento, esiti e formato dei risultati. */
class MethodTrialPolicyTest {

    private val spotify = "com.spotify.music"

    @Test
    fun `sequenza completa con N dopo S`() {
        val all = MethodTrialPolicy.steps(hasMediaListener = true, sessionAvailable = false)
        assertEquals(12, all.size)
        assertEquals(List(6) { TrialPhase.CLOSED } + List(6) { TrialPhase.BACKGROUND }, all.map { it.phase })
        assertEquals(listOf('S', 'N', 'R', 'B', 'K', 'L'), all.take(6).map { it.method.code })
        assertEquals(listOf('S', 'N', 'R', 'B', 'K', 'L'), all.drop(6).map { it.method.code })
        // Standard: niente N; S solo se una sessione è disponibile.
        val std = MethodTrialPolicy.steps(hasMediaListener = false, sessionAvailable = false)
        assertEquals(8, std.size)
        assertTrue(std.none { it.method == StartMethod.SESSION })
        assertTrue(std.none { it.method == StartMethod.NOTIFICATION })
        val stdSession = MethodTrialPolicy.steps(hasMediaListener = false, sessionAvailable = true)
        assertEquals(10, stdSession.size)
        assertTrue(stdSession.none { it.method == StartMethod.NOTIFICATION })
        // Stesso ordine del punto 9 (completa).
        assertEquals(MethodRanker.DEFAULT_ORDER, MethodTrialPolicy.METHODS)
    }

    @Test
    fun `N nelle statistiche del punto 9`() {
        fun step(phase: TrialPhase, m: StartMethod) = TrialStep(phase, m)
        val r = MethodTrialPolicy.steps(hasMediaListener = true, sessionAvailable = true).map {
            when {
                it.method == StartMethod.NOTIFICATION && it.phase == TrialPhase.CLOSED ->
                    TrialResult(it, TrialOutcome.UNAVAILABLE)
                it.method == StartMethod.NOTIFICATION -> TrialResult(it, TrialOutcome.PLAYING, 800L)
                else -> TrialResult(it, TrialOutcome.NO_MUSIC)
            }
        }
        val stats = MethodTrialPolicy.applyToStats(null, r)
        assertEquals(StartMethod.NOTIFICATION, stats.preferred)
        assertEquals(1, stats.counts[StartMethod.NOTIFICATION]?.ok)
        assertEquals(0, stats.counts[StartMethod.NOTIFICATION]?.ko ?: 0)
        // Non disponibile con l'app chiusa: nessun verdetto N da quel passo.
        val onlyClosed = r.filter { it.step.phase == TrialPhase.CLOSED && it.step.method == StartMethod.NOTIFICATION }
        assertTrue(MethodTrialPolicy.verdicts(onlyClosed).isEmpty())
        // K con l'app chiusa vince su N in background (ordine per fase invariato).
        val k = listOf(
            TrialResult(step(TrialPhase.CLOSED, StartMethod.SYSTEM_KEY), TrialOutcome.PLAYING, 3_000L),
            TrialResult(step(TrialPhase.BACKGROUND, StartMethod.NOTIFICATION), TrialOutcome.PLAYING, 800L),
        )
        assertEquals(StartMethod.SYSTEM_KEY, MethodTrialPolicy.bestMethod(k))
        // N più rapido di S nella stessa fase.
        val n = listOf(
            TrialResult(step(TrialPhase.BACKGROUND, StartMethod.SESSION), TrialOutcome.PLAYING, 2_000L),
            TrialResult(step(TrialPhase.BACKGROUND, StartMethod.NOTIFICATION), TrialOutcome.PLAYING, 800L),
        )
        assertEquals(StartMethod.NOTIFICATION, MethodTrialPolicy.bestMethod(n))
    }

    @Test
    fun `disponibilita e invio per metodo - N come gli altri`() {
        assertEquals(PlayMethod.SESSION, MethodTrialPolicy.playMethodFor(StartMethod.SESSION))
        assertEquals(PlayMethod.NOTIFICATION, MethodTrialPolicy.playMethodFor(StartMethod.NOTIFICATION))
        assertEquals(PlayMethod.APP_BUTTON, MethodTrialPolicy.playMethodFor(StartMethod.APP_BUTTON))
        assertEquals(PlayMethod.SYSTEM_KEY, MethodTrialPolicy.playMethodFor(StartMethod.SYSTEM_KEY))
        assertNull(MethodTrialPolicy.playMethodFor(StartMethod.BROWSER))
        assertNull(MethodTrialPolicy.playMethodFor(StartMethod.LAUNCH))
        fun avail(m: StartMethod, play: Set<PlayMethod> = emptySet(), session: Boolean = false, browser: Boolean = false, launch: Boolean = false) =
            MethodTrialPolicy.available(m, session, play, browser, launch)
        // N c'è solo se tra i metodi disponibili ora (accesso e candidato), non per la sola sessione.
        assertFalse(avail(StartMethod.NOTIFICATION))
        assertFalse(avail(StartMethod.NOTIFICATION, session = true, play = setOf(PlayMethod.SESSION, PlayMethod.APP_BUTTON)))
        assertTrue(avail(StartMethod.NOTIFICATION, play = setOf(PlayMethod.NOTIFICATION)))
        assertTrue(avail(StartMethod.SYSTEM_KEY))
        assertFalse(avail(StartMethod.SESSION))
        assertTrue(avail(StartMethod.SESSION, session = true))
        assertTrue(avail(StartMethod.APP_BUTTON, play = setOf(PlayMethod.APP_BUTTON)))
        assertFalse(avail(StartMethod.APP_BUTTON, play = setOf(PlayMethod.NOTIFICATION)))
        assertTrue(avail(StartMethod.BROWSER, browser = true))
        assertFalse(avail(StartMethod.BROWSER))
        assertTrue(avail(StartMethod.LAUNCH, launch = true))
        assertFalse(avail(StartMethod.LAUNCH))
    }

    @Test
    fun `codec - righe N si leggono e si riscrivono`() {
        val results = listOf(
            TrialResult(TrialStep(TrialPhase.CLOSED, StartMethod.NOTIFICATION), TrialOutcome.UNAVAILABLE),
            TrialResult(TrialStep(TrialPhase.BACKGROUND, StartMethod.NOTIFICATION), TrialOutcome.PLAYING, 800L),
        )
        val entries = TrialResultCodec.put(emptyList(), spotify, 1_000L, results)
        val raw = TrialResultCodec.write(entries)
        assertEquals("com.spotify.music|1000|G|N|P|800|-", raw.split('\n')[2])
        assertEquals(entries, TrialResultCodec.parse(raw))
        // Un metodo che non è del punto 9 (la ricerca vuota Q) resta scartato.
        assertTrue(TrialResultCodec.parse("AMTRY2\ncom.a.b|1|C|Q|P|1|K").isEmpty())
    }

    @Test
    fun `nota Brave descrive la pagina da aprire`() {
        assertEquals(
            "Senza la scheda con l'audio non riparte; con una pagina da aprire AlwaysMu la riapre e poi preme Play, punto 33",
            TrialTable.note(CompatibilityPolicy.BRAVE_PACKAGE, StartMethod.SESSION, true),
        )
    }

    @Test
    fun `tabella - righe N e note fisse YouTube Music e Brave`() {
        val ytm = TrialTable.YOUTUBE_MUSIC_PACKAGE
        val brave = CompatibilityPolicy.BRAVE_PACKAGE
        fun entriesFor(pkg: String) = TrialResultCodec.put(
            emptyList(), pkg, 1L,
            listOf(
                TrialResult(TrialStep(TrialPhase.BACKGROUND, StartMethod.NOTIFICATION), TrialOutcome.PLAYING, 700L),
                TrialResult(TrialStep(TrialPhase.CLOSED, StartMethod.SYSTEM_KEY), TrialOutcome.NO_MUSIC),
            ),
        )
        val ytmMd = TrialTable.markdown(entriesFor(ytm)) { "YouTube Music" }
        assertTrue(ytmMd, ytmMd.contains("| YouTube Music | Play dalla notifica | non provato | non chiusa | partita in 700 ms | Solo versione completa; Senza Premium di norma non suona in background |"))
        val braveMd = TrialTable.markdown(entriesFor(brave)) { "Brave" }
        assertTrue(braveMd, braveMd.contains("| Brave | Play dalla notifica | non provato | non chiusa | partita in 700 ms | Solo versione completa; Senza la scheda con l'audio non riparte; con una pagina da aprire AlwaysMu la riapre e poi preme Play, punto 33 |"))
        // Altra app: nessuna nota fissa.
        val other = TrialTable.markdown(entriesFor(spotify)) { "Spotify" }
        assertTrue(other, other.contains("| Spotify | Play dalla notifica | non provato | non chiusa | partita in 700 ms | Solo versione completa |"))
        // Nella standard il tasto di sistema unisce le due note con «; ».
        assertEquals(
            "Senza Premium di norma non suona in background; va all'ultima app che ha suonato: non entra nei metodi ricordati",
            TrialTable.note(ytm, StartMethod.SYSTEM_KEY, sessionsVisible = false),
        )
        assertEquals("Senza Premium di norma non suona in background", TrialTable.note(ytm, StartMethod.SESSION, true))
        assertEquals("", TrialTable.note(spotify, StartMethod.SESSION, true))
        assertEquals("Solo versione completa", TrialTable.note(spotify, StartMethod.NOTIFICATION, true))
        assertFalse(ytmMd.contains("(") || braveMd.contains("("))
    }

    @Test
    fun `tetto di 15 s per metodo e prima nota`() {
        assertEquals(15_000L, MethodTrialPolicy.MAX_WAIT_MS)
        assertEquals(TrialOutcome.PLAYING, MethodTrialPolicy.outcomeAt(300L, playing = true))
        assertEquals(TrialOutcome.PLAYING, MethodTrialPolicy.outcomeAt(20_000L, playing = true))
        assertNull(MethodTrialPolicy.outcomeAt(14_999L, playing = false))
        assertEquals(TrialOutcome.NO_MUSIC, MethodTrialPolicy.outcomeAt(15_000L, playing = false))
    }

    @Test
    fun `comando gia fallito - nessuna musica subito, ma la prima nota vince`() {
        assertEquals(TrialOutcome.NO_MUSIC, MethodTrialPolicy.outcomeAt(250L, playing = false, failed = true))
        assertEquals(TrialOutcome.PLAYING, MethodTrialPolicy.outcomeAt(250L, playing = true, failed = true))
        assertNull(MethodTrialPolicy.outcomeAt(250L, playing = false, failed = false))
    }

    @Test
    fun `annullamento - chiamata prima di tutto, poi uscita, poi utente`() {
        assertEquals(TrialCancel.CALL, MethodTrialPolicy.cancelReason(true, true, true))
        assertEquals(TrialCancel.OUTPUT_CHANGED, MethodTrialPolicy.cancelReason(false, true, true))
        assertEquals(TrialCancel.USER, MethodTrialPolicy.cancelReason(false, false, true))
        assertNull(MethodTrialPolicy.cancelReason(false, false, false))
        val steps = MethodTrialPolicy.steps(true, true)
        val rest = MethodTrialPolicy.cancelledRest(steps, 3)
        assertEquals(9, rest.size)
        assertTrue(rest.all { it.outcome == TrialOutcome.CANCELLED })
    }

    @Test
    fun `ripresa - al collegamento chiamata, uscita cambiata o prova finita chiudono`() {
        assertEquals(ConnectDecision.PLAY, MethodTrialPolicy.connectDecision(running = true, inCall = false, outputChanged = false))
        assertEquals(ConnectDecision.CLOSE, MethodTrialPolicy.connectDecision(running = true, inCall = true, outputChanged = false))
        assertEquals(ConnectDecision.CLOSE, MethodTrialPolicy.connectDecision(running = true, inCall = false, outputChanged = true))
        assertEquals(ConnectDecision.CLOSE, MethodTrialPolicy.connectDecision(running = false, inCall = false, outputChanged = false))
    }

    @Test
    fun `verdetti solo per esiti chiari e miglior metodo`() {
        val r = listOf(
            TrialResult(TrialStep(TrialPhase.CLOSED, StartMethod.SESSION), TrialOutcome.UNAVAILABLE),
            TrialResult(TrialStep(TrialPhase.CLOSED, StartMethod.BROWSER), TrialOutcome.NO_MUSIC),
            TrialResult(TrialStep(TrialPhase.CLOSED, StartMethod.LAUNCH), TrialOutcome.PLAYING, 4_200L),
            TrialResult(TrialStep(TrialPhase.BACKGROUND, StartMethod.APP_BUTTON), TrialOutcome.PLAYING, 900L),
            TrialResult(TrialStep(TrialPhase.BACKGROUND, StartMethod.SYSTEM_KEY), TrialOutcome.CANCELLED),
        )
        assertEquals(
            listOf(StartMethod.BROWSER to false, StartMethod.LAUNCH to true, StartMethod.APP_BUTTON to true),
            MethodTrialPolicy.verdicts(r),
        )
        // L per ultimo: B, anche se L con l'app chiusa è arrivato prima nell'elenco.
        assertEquals(StartMethod.APP_BUTTON, MethodTrialPolicy.bestMethod(r))
        assertNull(MethodTrialPolicy.bestMethod(r.filter { it.outcome != TrialOutcome.PLAYING }))
        // Solo L riuscito: L.
        assertEquals(StartMethod.LAUNCH, MethodTrialPolicy.bestMethod(r.take(3)))
        // Statistiche del punto 9: contatori come MethodRanker.update, preferito = bestMethod.
        val stats = MethodTrialPolicy.applyToStats(null, r)
        assertEquals(1, stats.counts[StartMethod.LAUNCH]?.ok)
        assertEquals(1, stats.counts[StartMethod.BROWSER]?.ko)
        assertEquals(StartMethod.APP_BUTTON, stats.preferred)
        val book = MethodStatsCodec.put(MethodStatsCodec.parse(null), spotify, stats)
        assertEquals(stats, MethodStatsCodec.parse(MethodStatsCodec.write(book))[spotify])
    }

    @Test
    fun `attribuzione - musica rimasta dopo la pausa, altra app, tasto di sistema nella standard`() {
        // Musica ancora accesa dopo l'attesa dello stop: non attribuibile, nessun comando.
        assertEquals(TrialOutcome.NOT_ATTRIBUTABLE, MethodTrialPolicy.afterStopWait(musicActive = true))
        assertNull(MethodTrialPolicy.afterStopWait(musicActive = false))
        // Completa con sessioni visibili: conta solo la sessione dell'app provata.
        val target = spotify
        assertEquals(TrialOutcome.PLAYING, MethodTrialPolicy.observe(800L, true, true, setOf(target), target))
        assertEquals(TrialOutcome.NOT_ATTRIBUTABLE, MethodTrialPolicy.observe(800L, true, true, setOf("com.other.app"), target))
        assertNull(MethodTrialPolicy.observe(800L, true, true, emptySet(), target))
        assertEquals(TrialOutcome.NOT_ATTRIBUTABLE, MethodTrialPolicy.observe(15_000L, true, true, emptySet(), target))
        assertEquals(TrialOutcome.NO_MUSIC, MethodTrialPolicy.observe(15_000L, false, true, emptySet(), target))
        // Senza sessioni visibili decide il flusso audio.
        assertEquals(TrialOutcome.PLAYING, MethodTrialPolicy.observe(800L, true, false, emptySet(), target))
        // Verdetti: mai i non attribuibili; nella standard mai il tasto di sistema.
        val r = listOf(
            TrialResult(TrialStep(TrialPhase.CLOSED, StartMethod.SYSTEM_KEY), TrialOutcome.PLAYING, 700L),
            TrialResult(TrialStep(TrialPhase.CLOSED, StartMethod.APP_BUTTON), TrialOutcome.NOT_ATTRIBUTABLE),
            TrialResult(TrialStep(TrialPhase.BACKGROUND, StartMethod.BROWSER), TrialOutcome.PLAYING, 1_500L),
        )
        assertEquals(
            listOf(StartMethod.SYSTEM_KEY to true, StartMethod.BROWSER to true),
            MethodTrialPolicy.verdicts(r, sessionsVisible = true),
        )
        assertEquals(listOf(StartMethod.BROWSER to true), MethodTrialPolicy.verdicts(r, sessionsVisible = false))
        val std = MethodTrialPolicy.applyToStats(null, r, sessionsVisible = false)
        assertNull(std.counts[StartMethod.SYSTEM_KEY])
        assertNull(std.counts[StartMethod.APP_BUTTON])
        assertEquals(StartMethod.BROWSER, std.preferred)
        assertEquals(StartMethod.SYSTEM_KEY, MethodTrialPolicy.applyToStats(null, r, sessionsVisible = true).preferred)
        // Tabella: esito mostrato, con la nota nella standard; codec andata e ritorno.
        val entries = TrialResultCodec.put(emptyList(), spotify, 5L, r)
        assertEquals(entries, TrialResultCodec.parse(TrialResultCodec.write(entries)))
        val md = TrialTable.markdown(entries, sessionsVisible = false) { "Spotify" }
        assertTrue(md.contains("| Spotify | tasto di sistema | partita in 700 ms | non chiusa | non provato | va all'ultima app"))
        assertTrue(md.contains("| Spotify | tasto all'app | non attribuibile | non chiusa | non provato |  |"))
    }

    @Test
    fun `attribuzione con più sessioni in riproduzione - conta se c'è anche l'app provata`() {
        val target = spotify
        // Un'altra app elencata prima non nasconde l'app provata.
        assertEquals(
            TrialOutcome.PLAYING,
            MethodTrialPolicy.observe(800L, true, true, linkedSetOf("com.other.app", target), target),
        )
        assertEquals(
            TrialOutcome.NOT_ATTRIBUTABLE,
            MethodTrialPolicy.observe(800L, true, true, setOf("com.other.app", "com.third.app"), target),
        )
    }

    @Test
    fun `S e L riusciti in tutte e due le fasi - preferito S, launchFirst falso`() {
        val r = MethodTrialPolicy.steps(hasMediaListener = true, sessionAvailable = true).map { step ->
            when (step.method) {
                StartMethod.SESSION -> TrialResult(step, TrialOutcome.PLAYING, 2_000L)
                StartMethod.LAUNCH -> TrialResult(step, TrialOutcome.PLAYING, 900L)
                else -> TrialResult(step, TrialOutcome.NO_MUSIC)
            }
        }
        val stats = MethodTrialPolicy.applyToStats(null, r)
        assertEquals(StartMethod.SESSION, stats.preferred)
        assertEquals(2, stats.counts[StartMethod.LAUNCH]?.ok)
        assertEquals(0, stats.counts[StartMethod.LAUNCH]?.streakOk)
        val plan = MethodRanker.order(stats)
        assertEquals(StartMethod.SESSION, plan.first())
        // Senza sessione L è il primo possibile, ma la prova non ha fatto la serie di successi.
        assertFalse(
            MethodRanker.launchFirst(plan, setOf(StartMethod.LAUNCH), noSession = true, openAppFirst = false, stats = stats),
        )
        // La serie di prima resta, una L fallita la azzera.
        val before = AppMethodStats(counts = mapOf(StartMethod.LAUNCH to MethodCount(ok = 3, streakOk = 1)))
        assertEquals(1, MethodTrialPolicy.applyToStats(before, r).counts[StartMethod.LAUNCH]?.streakOk)
        val lKo = r.map { if (it.step.method == StartMethod.LAUNCH && it.step.phase == TrialPhase.BACKGROUND) it.copy(outcome = TrialOutcome.NO_MUSIC, firstNoteMs = null) else it }
        assertEquals(0, MethodTrialPolicy.applyToStats(before, lKo).counts[StartMethod.LAUNCH]?.streakOk)
        // Nessun successo: resta il preferito di prima.
        val none = r.map { TrialResult(it.step, TrialOutcome.NO_MUSIC) }
        assertEquals(StartMethod.APP_BUTTON, MethodTrialPolicy.applyToStats(AppMethodStats(StartMethod.APP_BUTTON), none.take(1)).preferred)
    }

    @Test
    fun `codec dei risultati - andata e ritorno, sostituzione per app, righe non valide`() {
        val results = listOf(
            TrialResult(TrialStep(TrialPhase.CLOSED, StartMethod.SESSION), TrialOutcome.PLAYING, 1_234L, TrialClose.MANUAL),
            TrialResult(TrialStep(TrialPhase.BACKGROUND, StartMethod.LAUNCH), TrialOutcome.NO_MUSIC),
            TrialResult(TrialStep(TrialPhase.BACKGROUND, StartMethod.SYSTEM_KEY), TrialOutcome.UNAVAILABLE),
        )
        val entries = TrialResultCodec.put(emptyList(), spotify, 1_000L, results)
        val raw = TrialResultCodec.write(entries)
        assertTrue(raw.startsWith("AMTRY2\n"))
        assertEquals("com.spotify.music|1000|C|S|P|1234|F", raw.split('\n')[1])
        assertEquals(entries, TrialResultCodec.parse(raw))
        // Una prova nuova sostituisce quella vecchia della stessa app.
        val again = TrialResultCodec.put(entries, spotify, 2_000L, results.take(1))
        assertEquals(1, again.size)
        // Righe non valide scartate.
        for (bad in listOf(
            "x|1|C|S|P|1|K", "com.a.b|1|Z|S|P|1|K", "com.a.b|1|C|Q|P|1|K", "com.a.b|1|C|S|P|-|K",
            "com.a.b|1|C|S|N|5|K", "com.a.b|1|C|S|P|99999|K", "com.a.b|-1|C|S|P|1|K", "com.a.b|1|C|S|P|1",
            "com.a.b|1|C|S|P|1|Z", "com.a.b|1|G|S|P|1|K",
        )) {
            assertTrue(bad, TrialResultCodec.parse("AMTRY2\n$bad").isEmpty())
        }
        assertTrue(TrialResultCodec.parse("ALTRO\ncom.a.b|1|C|S|P|1").isEmpty())
        // Al massimo 30 app.
        var many = emptyList<TrialResultCodec.Entry>()
        for (i in 0 until 35) many = TrialResultCodec.put(many, "com.app.n$i", i.toLong(), results.take(1))
        assertEquals(30, many.map { it.pkg }.distinct().size)
        assertEquals("com.app.n34", many.last().pkg)
    }

    @Test
    fun `codec dei risultati - 30 pacchetti lunghi restano sotto il tetto e si rileggono`() {
        val all = MethodTrialPolicy.steps(hasMediaListener = true, sessionAvailable = true)
            .map { TrialResult(it, TrialOutcome.PLAYING, 14_999L) }
        var entries = emptyList<TrialResultCodec.Entry>()
        for (i in 0 until 30) {
            val pkg = "com.example." + "a".repeat(80) + ".n" + i.toString().padStart(2, '0')
            assertTrue(MethodStatsCodec.isValidPackage(pkg))
            entries = TrialResultCodec.put(entries, pkg, 1_700_000_000_000L + i, all)
        }
        val raw = TrialResultCodec.write(entries)
        assertTrue(raw.length <= TrialResultCodec.MAX_RAW_CHARS)
        val back = TrialResultCodec.parse(raw)
        assertTrue(back.isNotEmpty())
        // Restano le app più recenti, tutte intere; le più vecchie escono.
        assertEquals(entries.last().pkg, back.last().pkg)
        assertFalse(back.any { it.pkg == entries.first().pkg })
        for (pkg in back.map { it.pkg }.distinct()) assertEquals(all.size, back.count { it.pkg == pkg })
        assertEquals(TrialResultCodec.write(back), raw)
    }

    @Test
    fun `da Android 14 l app si chiude a mano e la tabella lo dice`() {
        assertEquals(TrialClose.AUTO, MethodTrialPolicy.closeMode(33))
        assertEquals(TrialClose.MANUAL, MethodTrialPolicy.closeMode(34))
        assertEquals(TrialClose.MANUAL, MethodTrialPolicy.closeMode(35))
        val r = listOf(
            TrialResult(TrialStep(TrialPhase.CLOSED, StartMethod.SESSION), TrialOutcome.PLAYING, 900L, TrialClose.MANUAL),
            TrialResult(TrialStep(TrialPhase.CLOSED, StartMethod.BROWSER), TrialOutcome.NO_MUSIC, null, TrialClose.AUTO),
            TrialResult(TrialStep(TrialPhase.BACKGROUND, StartMethod.SESSION), TrialOutcome.PLAYING, 300L),
        )
        val entries = TrialResultCodec.put(emptyList(), spotify, 1L, r)
        assertEquals(entries, TrialResultCodec.parse(TrialResultCodec.write(entries)))
        val md = TrialTable.markdown(entries) { "Spotify" }
        assertTrue(md.contains("| Spotify | sessione | partita in 900 ms | a mano con Forza interruzione | partita in 300 ms |  |"))
        assertTrue(md.contains("| Spotify | ripresa senza aprire l'app | nessuna musica in 15 s | in automatico | non provato |  |"))
        // I risultati della prima versione si leggono ancora: app chiusa in automatico.
        val v1 = TrialResultCodec.parse("AMTRY1\ncom.spotify.music|1|C|S|P|900\ncom.spotify.music|1|G|L|N|-")
        assertEquals(listOf(TrialClose.AUTO, TrialClose.NONE), v1.map { it.result.close })
    }

    @Test
    fun `dopo L si prosegue solo col ritorno davanti, entro 5 s, e il controllo finale solo se visibile`() {
        assertEquals(5_000L, MethodTrialPolicy.RETURN_WAIT_MS)
        assertEquals(AfterLaunch.WAIT, MethodTrialPolicy.afterLaunch(resumed = false, waitedMs = 0L, stepsLeft = 5))
        assertEquals(AfterLaunch.WAIT, MethodTrialPolicy.afterLaunch(resumed = false, waitedMs = 4_999L, stepsLeft = 5))
        assertEquals(AfterLaunch.CONTINUE, MethodTrialPolicy.afterLaunch(resumed = true, waitedMs = 300L, stepsLeft = 5))
        assertEquals(AfterLaunch.STOP, MethodTrialPolicy.afterLaunch(resumed = false, waitedMs = 5_000L, stepsLeft = 5))
        // Ultima L: niente da aspettare, la prova finisce.
        assertEquals(AfterLaunch.FINISH, MethodTrialPolicy.afterLaunch(resumed = false, waitedMs = 0L, stepsLeft = 0))
        assertTrue(MethodTrialPolicy.checkNowAtEnd(serviceEnabled = true, visible = true))
        assertFalse(MethodTrialPolicy.checkNowAtEnd(serviceEnabled = true, visible = false))
        assertFalse(MethodTrialPolicy.checkNowAtEnd(serviceEnabled = false, visible = true))
    }

    @Test
    fun `attesa di Fatto con tetto - 3 minuti in tutto, 60 s fuori dalla schermata`() {
        assertEquals(180_000L, MethodTrialPolicy.CLOSE_WAIT_MAX_MS)
        assertEquals(60_000L, MethodTrialPolicy.CLOSE_WAIT_AWAY_MS)
        assertEquals(1_000L, MethodTrialPolicy.CLOSE_WATCH_MS)
        assertEquals(CloseWait.WAIT, MethodTrialPolicy.closeWait(waitedMs = 0L, resumed = true, pausedForMs = 0L))
        assertEquals(CloseWait.WAIT, MethodTrialPolicy.closeWait(179_999L, resumed = true, pausedForMs = 0L))
        assertEquals(CloseWait.STOP, MethodTrialPolicy.closeWait(180_000L, resumed = true, pausedForMs = 0L))
        // Nelle impostazioni dell'app per Forza interruzione: fino a 60 s si aspetta.
        assertEquals(CloseWait.WAIT, MethodTrialPolicy.closeWait(30_000L, resumed = false, pausedForMs = 59_999L))
        // Alla Home senza tornare: dopo 60 s la prova si ferma, il servizio non resta in pausa per ore.
        assertEquals(CloseWait.STOP, MethodTrialPolicy.closeWait(70_000L, resumed = false, pausedForMs = 60_000L))
        assertEquals(CloseWait.STOP, MethodTrialPolicy.closeWait(4 * 3_600_000L, resumed = false, pausedForMs = 4 * 3_600_000L))
    }

    @Test
    fun `dopo Fatto - musica partita durante l'attesa, passo non attribuibile e senza verdetto`() {
        // L'utente torna e tocca «Fatto» dentro il tetto.
        assertEquals(CloseWait.WAIT, MethodTrialPolicy.closeWait(40_000L, resumed = true, pausedForMs = 0L))
        // Subito prima del comando la musica suona: nessun comando, non attribuibile.
        assertEquals(TrialOutcome.NOT_ATTRIBUTABLE, MethodTrialPolicy.beforeCommand(musicActive = true))
        assertNull(MethodTrialPolicy.beforeCommand(musicActive = false))
        val step = TrialStep(TrialPhase.CLOSED, StartMethod.SESSION)
        val r = TrialResult(step, MethodTrialPolicy.beforeCommand(true)!!, close = TrialClose.MANUAL)
        assertTrue(MethodTrialPolicy.verdicts(listOf(r)).isEmpty())
        assertNull(MethodTrialPolicy.bestMethod(listOf(r)))
        val entries = TrialResultCodec.put(emptyList(), spotify, 1L, listOf(r))
        assertEquals(entries, TrialResultCodec.parse(TrialResultCodec.write(entries)))
        assertTrue(
            TrialTable.markdown(entries) { "Spotify" }
                .contains("| Spotify | sessione | non attribuibile | a mano con Forza interruzione | non provato |  |"),
        )
    }

    @Test
    fun `Fatto senza aver chiuso l'app - nella completa con la sessione ancora presente non si prosegue`() {
        assertFalse(MethodTrialPolicy.doneAccepted(sessionsVisible = true, sessionPresent = true))
        assertTrue(MethodTrialPolicy.doneAccepted(sessionsVisible = true, sessionPresent = false))
        // Senza sessioni visibili non si può verificare: vale «Fatto».
        assertTrue(MethodTrialPolicy.doneAccepted(sessionsVisible = false, sessionPresent = true))
        assertTrue(MethodTrialPolicy.doneAccepted(sessionsVisible = false, sessionPresent = false))
    }

    @Test
    fun `tabella per la documentazione senza parentesi`() {
        val entries = TrialResultCodec.put(
            emptyList(), spotify, 1L,
            listOf(
                TrialResult(TrialStep(TrialPhase.CLOSED, StartMethod.LAUNCH), TrialOutcome.PLAYING, 4_200L),
                TrialResult(TrialStep(TrialPhase.BACKGROUND, StartMethod.LAUNCH), TrialOutcome.NO_MUSIC),
                TrialResult(TrialStep(TrialPhase.CLOSED, StartMethod.SESSION), TrialOutcome.UNAVAILABLE),
            ),
        )
        val md = TrialTable.markdown(entries) { "Spotify" }
        val lines = md.split('\n')
        assertEquals("| App | Metodo | App chiusa | Chiusura | App in background | Note |", lines[0])
        assertEquals("| Spotify | sessione | non disponibile | non chiusa | non provato |  |", lines[2])
        assertEquals("| Spotify | apertura dell'app | partita in 4200 ms | non chiusa | nessuna musica in 15 s |  |", lines[3])
        assertFalse(md.contains("("))
    }

    @Test
    fun `pausa del servizio durante la prova con scadenza`() {
        assertFalse(TrialGate.holds(0L, 1_000L))
        assertTrue(TrialGate.holds(5_000L, 1_000L))
        assertFalse(TrialGate.holds(5_000L, 5_000L))
        TrialGate.start(1_000L)
        assertTrue(TrialGate.holds(1_000L + TrialGate.MAX_HOLD_MS - 1))
        assertFalse(TrialGate.holds(1_000L + TrialGate.MAX_HOLD_MS))
        TrialGate.stop()
        assertFalse(TrialGate.holds(2_000L))
    }
}

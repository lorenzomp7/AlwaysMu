package com.alwaysmu.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId

/**
 * QA indipendente: scenari di una giornata che attraversano più gruppi del Piano (uscita audio,
 * pausa dell'utente, connessione, avvio, diagnostica). Le funzioni pure sono chiamate nello stesso
 * ordine in cui le collega MusicWatchdogService. Tutti questi test confermano un comportamento
 * corretto (devono passare); i guasti stanno in QaGuastiTest.
 */
class QaInterazioniTest {

    private val sdk = 34
    private val t0 = 50_000_000L
    private val min = 60_000L
    private val A2DP = OutputPolicy.TYPE_BLUETOOTH_A2DP
    private val SPK = OutputPolicy.TYPE_BUILTIN_SPEAKER
    private val SCO = OutputPolicy.TYPE_BLUETOOTH_SCO
    private val ext = OutputSetting.EXTERNAL_ONLY

    /**
     * Come pauseConfirmRunnable, con tutti i parametri espliciti. [snoozeActionAt] = ultima azione di
     * pausa dalla notifica (0 = nessuna).
     */
    private fun confirm(
        pendingAt: Long, now: Long, eventAt: Long = 0L, allowedOutput: Boolean = true, inCall: Boolean = false,
        busy: Boolean = false, playing: Boolean = false, reconnect: Boolean = false, snoozeActionAt: Long = 0L,
        source: PauseSource = PauseSource.STREAM, screenOn: Boolean = true,
    ) = SnoozePolicy.confirmAutoSnooze(
        source = source,
        autoMinutes = SnoozePolicy.AUTO_DEFAULT_MIN,
        alreadySnoozed = SnoozePolicy.blocksUserPause(reconnect, snoozeActionAt, pendingAt),
        busy = busy, anyMusicPlaying = playing, allowedOutputPresent = allowedOutput, inCall = inCall,
        screenOn = screenOn,
        eventAtMs = eventAt, pendingAtMs = pendingAt, nowMs = now,
    )

    // ------------------------------------------------------------------
    // 1. Cuffie che si scollegano durante una pausa dell'utente in attesa di conferma
    // ------------------------------------------------------------------

    @Test
    fun `cuffie spente durante la conferma della pausa - nessuna pausa automatica`() {
        val pd = PauseDetector()
        // Musica in cuffie per 2 minuti, poi l'utente preme pausa: fermata rilevata.
        assertFalse(pd.onPoll(true, true, false, t0))
        assertTrue(pd.onPoll(false, true, false, t0 + 2 * min))
        val pendingAt = t0 + 2 * min
        // 1,5 s dopo spegne le cuffie: evento di uscita durante l'attesa della conferma.
        val removedAt = pendingAt + 1_500
        val kindAfter = OutputPolicy.currentKind(listOf(SPK), sdk)
        assertTrue(OutputPolicy.isLoss(OutputKind.BLUETOOTH, kindAfter))
        // Il servizio (refreshOutput) azzera il rilevatore; la conferma, anche se partisse, è bloccata due volte.
        pd.reset()
        assertFalse(pd.hasPlayed)
        assertFalse(confirm(pendingAt, pendingAt + 3_000, eventAt = removedAt, allowedOutput = false))
        assertFalse(confirm(pendingAt, pendingAt + 3_000, eventAt = removedAt, allowedOutput = true))
        // E dopo la perdita: attesa di 5 minuti e sorveglianza dell'altoparlante.
        assertEquals(OutputDecision.WAIT_FOR_OUTPUT, OutputPolicy.decide(kindAfter, ext, removedAt, removedAt + 1))
        assertTrue(OutputPolicy.lossFromEvent(removedAt, removedAt))
        assertEquals(listOf(1_000L, 5_000L, 12_000L, 19_000L), OutputPolicy.lossCheckDelays(removedAt, removedAt))
    }

    @Test
    fun `pausa confermata poi cuffie ricollegate - la pausa automatica finisce alla connessione`() {
        val untilAuto = SnoozePolicy.autoSnoozeUntil(0L, t0, 10)
        assertTrue(SnoozePolicy.isActive(untilAuto, false, t0 + 2 * min))
        // Il rilevatore non blocca una nuova pausa dell'utente durante quella automatica.
        assertFalse(SnoozePolicy.blocksUserPause(false, 0L, t0 + 2 * min))
        // Ricollegamento: pausa automatica tolta, quella a tempo dell'utente no.
        assertTrue(SnoozePolicy.clearOnConnect(untilReconnect = false, isAuto = true))
        assertFalse(SnoozePolicy.clearOnConnect(untilReconnect = false, isAuto = false))
    }

    // ------------------------------------------------------------------
    // 2. Auto che si collega durante una chiamata
    // ------------------------------------------------------------------

    @Test
    fun `auto collegata durante una chiamata - nessun comando fino a fine chiamata piu 4 s`() {
        val grace = ConnectGrace.effectiveGraceMs(10, "com.spotify.music")
        val connectedAt = t0
        // Finestra: nessun avvio per 10 s.
        assertEquals(10_000L, ConnectGrace.remainingMs(connectedAt, t0 + 0, grace))
        // Finestra finita ma chiamata in corso: il budget non permette nessun comando.
        val now = t0 + 11_000
        assertEquals(0L, ConnectGrace.remainingMs(connectedAt, now, grace))
        val budget = AttemptBudget(startedAtMs = now, pkg = "com.spotify.music")
        assertTrue(AfterCall.isCallMode(AfterCall.MODE_IN_CALL))
        for (cmd in StartCommand.values()) assertFalse(budget.allows(cmd, PlaybackPhase.STOPPED, inCall = true, playPauseEnabled = true))
        // Senza listener del modo audio (Android 11) si ricontrolla ogni 5 s al massimo.
        assertEquals(5_000L, AfterCall.nextCheckDelayMs(true, true, 30_000L, hasModeListener = false))
        // Fine chiamata dopo 3 minuti: 4 s di attesa, poi si può agire.
        val callEnd = t0 + 3 * min
        assertTrue(AfterCall.isCallEnd(true, false))
        assertEquals(4_000L, AfterCall.settleRemainingMs(callEnd, callEnd))
        assertEquals(0L, AfterCall.settleRemainingMs(callEnd, callEnd + 4_000))
        assertTrue(ConnectGrace.shouldAct(connectedAt, callEnd + 4_000, grace, musicPlaying = false))
        assertTrue(budget.allows(StartCommand.PLAY, PlaybackPhase.STOPPED, inCall = false))
        // La prima nota resta annotabile (entro 10 min dalla connessione).
        assertEquals(3 * min + 5_000, FirstNote.elapsedIfDue(connectedAt, callEnd + 5_000, true))
    }

    @Test
    fun `chiamata VoIP e screening contano come chiamata, MODE_NORMAL no`() {
        for (m in listOf(AfterCall.MODE_RINGTONE, AfterCall.MODE_IN_COMMUNICATION, AfterCall.MODE_CALL_SCREENING,
            AfterCall.MODE_CALL_REDIRECT, AfterCall.MODE_COMMUNICATION_REDIRECT)) assertTrue(AfterCall.isCallMode(m))
        assertFalse(AfterCall.isCallMode(AfterCall.MODE_NORMAL))
        // La pausa del player per la chiamata non è una pausa dell'utente.
        val pd = PauseDetector()
        pd.onPoll(true, true, false, t0)
        assertFalse(pd.onPoll(false, true, inCall = true, nowMs = t0 + min))
        // E dopo la chiamata, musica non ripresa dal player: nessuna transizione (non era più in riproduzione).
        assertFalse(pd.onPoll(false, true, false, t0 + 2 * min))
    }

    // ------------------------------------------------------------------
    // 3. Doppio evento di connessione durante la sorveglianza dei 20 s
    // ------------------------------------------------------------------

    @Test
    fun `doppione di connessione durante la sorveglianza - una sola finestra e sorveglianza chiusa`() {
        val dedupe = ConnectDedupe()
        val car = OutputDevice(10, A2DP, "Auto", "AA:BB")
        // Collegata alle 8:00.
        assertTrue(dedupe.accept(car.key, t0))
        // Scollegata: perdita sorvegliata 20 s, la chiave viene dimenticata.
        val lossAt = t0 + 5 * min
        dedupe.forget(car.key)
        assertTrue(OutputPolicy.lossPauseDue(lossAt, lossAt + 1_000, alreadyPaused = false))
        // Ricollegata dopo 4 s con un nuovo id: connessione vera.
        val car2 = car.copy(id = 11)
        val fresh = OutputPolicy.newExternal(listOf(car2), setOf(1), sdk)
        assertEquals(listOf(car2), fresh)
        assertTrue(dedupe.accept(car2.key, lossAt + 4_000))
        // Secondo callback dello stesso dispositivo 1 s dopo: doppione.
        assertFalse(dedupe.accept(car2.key, lossAt + 5_000))
        // Con l'uscita di nuovo ammessa la sorveglianza viene azzerata (resetLossWatch): niente pausa.
        assertTrue(OutputPolicy.isAllowedOutput(OutputPolicy.currentKind(listOf(A2DP, SPK), sdk), ext))
        assertFalse(OutputPolicy.lossPauseDue(0L, lossAt + 12_000, false))
        // Oltre i 20 s la sorveglianza non è comunque più dovuta.
        assertFalse(OutputPolicy.lossPauseDue(lossAt, lossAt + 20_001, false))
    }

    @Test
    fun `SCO della chiamata non e una nuova connessione esterna`() {
        val sco = OutputDevice(20, SCO, "Auto", "AA:BB")
        assertTrue(OutputPolicy.newExternal(listOf(sco), emptySet(), sdk).isEmpty())
        // Solo SCO visibile e niente modalità auto: altoparlante (la musica non passa da lì).
        assertEquals(OutputKind.SPEAKER, OutputPolicy.currentKind(listOf(SCO, SPK), sdk))
        // Con Android Auto e solo SCO: auto (esterna).
        assertEquals(OutputKind.CAR, OutputPolicy.currentKind(listOf(SCO, SPK), sdk, carMode = true))
    }

    // ------------------------------------------------------------------
    // 4. Android Auto + pausa «fino alla connessione»
    // ------------------------------------------------------------------

    @Test
    fun `Android Auto - ingresso in modalita auto termina la pausa fino alla connessione, l'uscita no`() {
        // In casa, altoparlante; pausa «fino alla connessione».
        var reconnect = true
        assertTrue(SnoozePolicy.isActive(0L, reconnect, t0))
        // Salgo in auto con Android Auto via cavo: SPEAKER → CAR.
        val inCar = OutputPolicy.currentKind(listOf(SPK), sdk, carMode = true)
        assertEquals(OutputKind.CAR, inCar)
        assertTrue(SnoozePolicy.isCarModeEntry(wasCarMode = false, carMode = true))
        if (SnoozePolicy.clearOnConnect(reconnect, false)) reconnect = false
        assertFalse(SnoozePolicy.isActive(0L, reconnect, t0))
        // Riaccendo la pausa in auto, poi scendo: CAR → SPEAKER non la toglie e attiva l'attesa di 5 min.
        reconnect = true
        assertFalse(SnoozePolicy.isCarModeEntry(wasCarMode = true, carMode = false))
        assertTrue(OutputPolicy.carExitHolds(OutputKind.CAR, OutputKind.SPEAKER))
        assertTrue(SnoozePolicy.isActive(0L, reconnect, t0 + min))
        // In auto l'attesa dopo uno scollegamento non vale (decide), ma resta salvata per dopo.
        // (Solo nei primi 2 s dopo il noisy si aspetta il cambio d'instradamento.)
        assertEquals(OutputDecision.ALLOW, OutputPolicy.decide(OutputKind.CAR, ext, t0, t0 + 2_000))
        assertFalse(OutputPolicy.clearsNoisyHold(OutputKind.BLUETOOTH, OutputKind.CAR))
    }

    @Test
    fun `Android Auto con Bluetooth dell'auto appena collegato - la finestra non si riapre`() {
        val grace = ConnectGrace.effectiveGraceMs(10, "deezer.android.app")
        val btAt = t0
        // Modalità auto 3 s dopo il Bluetooth: finestra ancora aperta, resta quella.
        assertFalse(ConnectGrace.reopensOnCarMode(btAt, btAt + 3_000, grace))
        // Modalità auto 15 s dopo: finestra chiusa, si riapre.
        assertTrue(ConnectGrace.reopensOnCarMode(btAt, btAt + 15_000, grace))
    }

    // ------------------------------------------------------------------
    // 5. Riavvio del telefono con attesa e pausa salvate
    // ------------------------------------------------------------------

    @Test
    fun `riavvio - attesa dopo lo scollegamento e pausa a tempo del boot precedente non valgono`() {
        // Prima del riavvio: boot 41, scollegamento a elapsed 9.000.000, pausa 1 h fino a 12.600.000.
        val savedNoisy = 9_000_000L
        val savedUntil = savedNoisy + SnoozePolicy.LONG_MS
        // Dopo il riavvio elapsed riparte (es. 40 s) ma il valore salvato è «nel futuro».
        val nowAfterBoot = 40_000L
        assertFalse(OutputPolicy.keepsSavedNoisy(savedNoisy, nowAfterBoot, 41, 42))
        assertTrue(SnoozePolicy.isStale(savedUntil, nowAfterBoot))
        assertTrue(SnoozePolicy.fromOtherBoot(41, 42))
        // Riavvio molto più tardi (elapsed oltre il valore salvato): decide il numero di boot.
        assertFalse(OutputPolicy.keepsSavedNoisy(savedNoisy, savedNoisy + 1_000, 41, 42))
        assertTrue(SnoozePolicy.fromOtherBoot(41, 42))
        // Stesso boot (servizio riavviato da Android): l'attesa resta.
        assertTrue(OutputPolicy.keepsSavedNoisy(savedNoisy, savedNoisy + 60_000, 41, 41))
        assertEquals(OutputDecision.HOLD_AFTER_NOISY, OutputPolicy.decide(OutputKind.SPEAKER, OutputSetting.ALSO_SPEAKER, savedNoisy, savedNoisy + 60_000))
        // Numero di boot sconosciuto e pausa salvata poco dopo il boot precedente: non è «stale».
        assertFalse(SnoozePolicy.isStale(100_000L + SnoozePolicy.LONG_MS, 30_000L))
        assertFalse(SnoozePolicy.fromOtherBoot(-1, 42))
    }

    @Test
    fun `riavvio - dispositivi gia presenti all'avvio del servizio contano come connessione entro 5 min dal boot`() {
        // onCreate: knownOutputIds = uscite presenti, che non passano da newExternal.
        val car = OutputDevice(3, A2DP, "Auto", "AA:BB")
        assertTrue(OutputPolicy.newExternal(listOf(car), setOf(3), sdk).isEmpty())
        // Ma con l'auto già collegata a 40 s dal boot vale come connessione (finestra aperta); a 6 min no.
        assertTrue(ConnectGrace.startupConnect(externalPresent = true, elapsedSinceBootMs = 40_000L))
        assertFalse(ConnectGrace.startupConnect(externalPresent = true, elapsedSinceBootMs = 6 * min))
        // La pausa «fino alla connessione» di un altro boot si toglie, dello stesso boot resta;
        // boot sconosciuto: si toglie solo se il telefono si è appena acceso.
        assertTrue(SnoozePolicy.clearReconnectAtStartup(true, true, 40_000L, savedBoot = 41, currentBoot = 42))
        assertFalse(SnoozePolicy.clearReconnectAtStartup(true, true, 40_000L, savedBoot = 42, currentBoot = 42))
        assertTrue(SnoozePolicy.clearReconnectAtStartup(true, true, 40_000L, savedBoot = -1, currentBoot = 42))
        assertFalse(SnoozePolicy.clearReconnectAtStartup(true, true, 6 * min, savedBoot = -1, currentBoot = 42))
    }

    // ------------------------------------------------------------------
    // 6. MethodRanker e un tentativo interrotto da una chiamata
    // ------------------------------------------------------------------

    @Test
    fun `tentativo interrotto da una chiamata non insegna nulla, la riserva usata blocca le successive`() {
        val pkg = "com.spotify.music"
        val before = AppMethodStats(StartMethod.APP_BUTTON, 4, mapOf(StartMethod.APP_BUTTON to MethodCount(3, 1, 0, 2)))
        val b = AttemptBudget(startedAtMs = t0, pkg = pkg)
        b.record(StartCommand.PLAY, PlayMethod.APP_BUTTON)
        b.record(StartCommand.PLAY, PlayMethod.SYSTEM_KEY)
        b.record(StartCommand.PLAY_PAUSE, PlayMethod.SYSTEM_KEY)
        // Arriva la chiamata: cancelAttempt → CANCELLED.
        val o = b.outcome(AttemptResult.CANCELLED, t0 + 9_000)
        assertTrue(MethodRanker.judge(o, null).isEmpty())
        assertEquals(before, MethodRanker.update(before, MethodRanker.judge(o, null)))
        val lock = PlayPauseLock()
        lock.onAttemptFinished(o)
        assertFalse(lock.allows(true))
        // Musica di Spotify Connect vista (non locale): resta bloccato; musica locale: sbloccato.
        lock.onMusicSeen(localActive = false)
        assertFalse(lock.allows(true))
        lock.onMusicSeen(localActive = true)
        assertTrue(lock.allows(true))
    }

    @Test
    fun `tentativo senza musica poi successo - il metodo ricordato cambia e l'apertura va prima solo dopo 2 successi`() {
        val pkg = "com.aspiro.tidal"
        var s: AppMethodStats? = null
        // Tidal: ricevitore non esportato, quindi nessun APP_BUTTON.
        val receivers = listOf(ReceiverCandidate(pkg, "x.MediaButtonReceiver", exported = false, permission = null))
        assertNull(ReceiverPicker.pick(receivers, pkg))
        repeat(2) { i ->
            val b = AttemptBudget(startedAtMs = t0 + i * min, pkg = pkg)
            b.record(StartCommand.PLAY, PlayMethod.SYSTEM_KEY)
            b.record(StartCommand.LAUNCH)
            b.record(StartCommand.PLAY, PlayMethod.SESSION)
            s = MethodRanker.update(s, MethodRanker.judge(b.outcome(AttemptResult.PLAYING, t0 + i * min + 8_000), null))
        }
        assertEquals(StartMethod.LAUNCH, s!!.preferred)
        val plan = MethodRanker.order(s)
        assertEquals(StartMethod.LAUNCH, plan.first())
        val avail = setOf(StartMethod.SYSTEM_KEY, StartMethod.LAUNCH)
        assertTrue(MethodRanker.launchFirst(plan, avail, noSession = true, openAppFirst = false, stats = s))
        // Con la sessione già presente non si apre l'app.
        assertFalse(MethodRanker.launchFirst(plan, avail, noSession = false, openAppFirst = false, stats = s))
        // Senza «Mostra sopra altre app» o in attesa dei 5 min LAUNCH non è disponibile: primo PLAY.
        assertFalse(MethodRanker.launchFirst(plan, setOf(StartMethod.SYSTEM_KEY), true, false, s))
        assertEquals(PlayMethod.SYSTEM_KEY, PlayMethods.pick(setOf(PlayMethod.SYSTEM_KEY), emptySet(), MethodRanker.playOrder(plan)))
    }

    // ------------------------------------------------------------------
    // 7. Registro e statistiche con dati corrotti
    // ------------------------------------------------------------------

    @Test
    fun `registro corrotto - restano solo le righe valide e il nuovo salvataggio e pulito`() {
        val raw = listOf(
            EventLog.HEADER,
            "1764000000000|OUT+||BLUETOOTH|0",
            "garbage",
            "1764000000001|TRY|com.spotify.music|SBKL|0",
            "1764000000002|CMD|com.spotify.music|S|0|extra",
            "-5|RES|com.spotify.music|PLAYING|100",
            "1764000000003|RES|com.spotify.music|playing|100",
            "1764000000004|RES|com.spotify..music|PLAYING|100",
            "1764000000005|XYZ|||0",
            "99999999999999999|ON|||0",
            "1764000000006|RES|com.spotify.music|PLAYING|1200",
        ).joinToString("\n")
        val parsed = EventLog.parse(raw)
        assertEquals(listOf(LogType.OUTPUT_ON, LogType.ATTEMPT, LogType.RESULT), parsed.map { it.type })
        val pending = listOf(LogEvent(1764000001000, LogType.NOISY), LogEvent(1764000002000, LogType.CALL, "", "a|b", -3))
        val merged = EventLog.write(EventLog.merge(parsed, pending))
        val again = EventLog.parse(merged)
        assertEquals(5, again.size)
        // Il dettaglio con '|' non rompe il formato: viene svuotato.
        assertEquals(LogEvent(1764000002000, LogType.CALL, "", "", 0L), again.last())
        // Intestazione sbagliata o file troppo lungo: registro vuoto (si riparte puliti).
        assertTrue(EventLog.parse("AMLOG0\n1|ON|||0").isEmpty())
        assertTrue(EventLog.parse(EventLog.HEADER + "\n" + "x".repeat(EventLog.MAX_RAW_CHARS)).isEmpty())
    }

    @Test
    fun `registro pieno nel caso peggiore resta sotto il limite di lettura`() {
        val longPkg = "a." + "b".repeat(97)
        assertTrue(MethodStatsCodec.isValidPackage(longPkg))
        val events = (0 until 150).map {
            LogEvent(EventLog.MAX_AT_MS, LogType.SERVICE_OFF, longPkg, "ABCDEFGHIJKLMNOP", EventLog.MAX_VALUE)
        }
        val raw = EventLog.write(events)
        assertTrue("lunghezza ${raw.length}", raw.length <= EventLog.MAX_RAW_CHARS)
        assertEquals(EventLog.MAX_EVENTS, EventLog.parse(raw).size)
        // Statistiche: 30 app con nome massimo e 5 metodi (anche R) con contatori massimi.
        val c = MethodCount(999, 999, 999, 999)
        val book = (0 until 40).associate { i ->
            ("a.p$i" + "x".repeat(95 - "$i".length)) to
                AppMethodStats(StartMethod.LAUNCH, 999, StartMethod.values().associateWith { c })
        }
        val stats = MethodStatsCodec.write(book)
        assertTrue(stats.contains(";R=999,999,999,999;"))
        assertTrue("lunghezza ${stats.length}", stats.length <= MethodStatsCodec.MAX_RAW_CHARS)
        assertEquals(MethodStatsCodec.MAX_APPS, MethodStatsCodec.parse(stats).size)
    }

    @Test
    fun `statistiche corrotte - righe scartate, l'apprendimento riparte senza perdere le app valide`() {
        val raw = listOf(
            MethodStatsCodec.HEADER,
            "com.spotify.music;B;7;B=5,1,0;S=0,3,3,0",
            "not a line",
            "com.amazon.mp3;Z;1000;K=1,1,1,1",
            "deezer.android.app;-;2;S=1,x,0,0;K=2,0,0,2",
        ).joinToString("\n")
        val book = MethodStatsCodec.parse(raw)
        assertEquals(setOf("com.spotify.music", "deezer.android.app"), book.keys)
        assertEquals(MethodCount(5, 1, 0, 0), book["com.spotify.music"]!!.counts[StartMethod.APP_BUTTON])
        // S con 3 fallimenti di fila va in fondo; R mai provato resta tra i buoni.
        assertEquals(listOf(StartMethod.APP_BUTTON, StartMethod.BROWSER, StartMethod.SYSTEM_KEY, StartMethod.LAUNCH, StartMethod.SESSION),
            MethodRanker.order(book["com.spotify.music"]))
        assertNull(book["deezer.android.app"]!!.counts[StartMethod.SESSION])
        val updated = MethodRanker.update(book["deezer.android.app"], listOf(StartMethod.SYSTEM_KEY to true))
        val written = MethodStatsCodec.write(MethodStatsCodec.put(book, "deezer.android.app", updated))
        assertEquals(StartMethod.SYSTEM_KEY, MethodStatsCodec.parse(written)["deezer.android.app"]!!.preferred)
        assertEquals("deezer.android.app", MethodStatsCodec.parse(written).keys.last())
    }

    @Test
    fun `azzeramento durante un tentativo - eventi in memoria scartati e nessun apprendimento`() {
        val buf = EventLogBuffer()
        buf.add(LogEvent(1, LogType.ATTEMPT, "com.spotify.music", "SBKL"), gen = 3)
        buf.add(LogEvent(2, LogType.COMMAND, "com.spotify.music", "S"), gen = 3)
        // L'utente azzera (generazione 4) mentre il tentativo è in corso.
        assertFalse(DiagGeneration.mayLearn(3, 4))
        buf.add(LogEvent(3, LogType.RESULT, "com.spotify.music", "PLAYING", 900), gen = 4)
        val out = buf.drain(4)
        assertEquals(listOf(LogType.RESULT), out.map { it.type })
        // Salvato dopo la riga dell'azzeramento.
        val saved = EventLog.parse(EventLog.write(listOf(LogEvent(2, LogType.CLEARED))))
        assertEquals(listOf(LogType.CLEARED, LogType.RESULT), EventLog.merge(saved, out).map { it.type })
        // Azzeramento tra add e drain: nulla da scrivere.
        buf.add(LogEvent(4, LogType.NOISY), gen = 4)
        assertTrue(buf.drain(5).isEmpty())
        assertFalse(buf.dirty)
    }

    // ------------------------------------------------------------------
    // 8. Budget esaurito e poi nuova connessione
    // ------------------------------------------------------------------

    @Test
    fun `budget esaurito poi nuova connessione - nuovo tetto, riserva sbloccata, attesa delle aperture invariata`() {
        val pkg = "com.spotify.music"
        val b = AttemptBudget(startedAtMs = t0, pkg = pkg)
        b.record(StartCommand.PLAY, PlayMethod.SESSION)
        b.record(StartCommand.LAUNCH)
        b.record(StartCommand.PLAY, PlayMethod.SESSION)
        b.record(StartCommand.PLAY_PAUSE, PlayMethod.SESSION)
        b.record(StartCommand.RESUME)
        for (cmd in StartCommand.values()) assertFalse(b.allows(cmd, PlaybackPhase.STOPPED, false, playPauseEnabled = true))
        val o = b.outcome(AttemptResult.NO_MUSIC, t0 + 20_000)
        val lock = PlayPauseLock()
        lock.onAttemptFinished(o)
        assertFalse(lock.allows(true))
        var lastLaunchAt = t0 + 4_000
        // Nuova connessione 2 minuti dopo: openConnectGrace → onConnect sblocca, il tentativo nuovo ha un tetto nuovo.
        val reconnect = t0 + 2 * min
        lock.onConnect()
        assertTrue(lock.allows(true))
        val b2 = AttemptBudget(startedAtMs = reconnect, pkg = pkg)
        assertTrue(b2.allows(StartCommand.PLAY, PlaybackPhase.STOPPED, false))
        assertTrue(b2.allows(StartCommand.LAUNCH, PlaybackPhase.STOPPED, false))
        // Senza connessione l'app non si riapre prima di 5 min dall'ultima apertura.
        assertFalse(AttemptBudget.launchCooldownOver(lastLaunchAt, reconnect))
        assertTrue(AttemptBudget.launchCooldownOver(lastLaunchAt, lastLaunchAt + AttemptBudget.RELAUNCH_COOLDOWN_MS))
        // K: openConnectGrace azzera lastLaunchAt, quindi alla nuova connessione l'app si può riaprire subito.
        lastLaunchAt = 0L
        assertTrue(AttemptBudget.launchCooldownOver(lastLaunchAt, reconnect))
        // Tutti i metodi falliti: nessuno resta ricordato dopo 3 tentativi così.
        var s: AppMethodStats? = null
        repeat(3) { s = MethodRanker.update(s, MethodRanker.judge(o, null)) }
        assertNull(s!!.preferred)
        assertEquals(3, s!!.counts[StartMethod.SESSION]!!.streakKo)
    }

    // ------------------------------------------------------------------
    // 9. Avvio: un'altra app sta caricando, riserva PLAY_PAUSE e player nuovo
    // ------------------------------------------------------------------

    @Test
    fun `un'altra app che carica blocca i comandi e la verifica finisce in caricamento senza verdetti`() {
        val now = t0
        val sessions = listOf(
            SessionSnapshot("com.spotify.music", PlaybackPhases.STATE_PAUSED, now - min),
            SessionSnapshot("com.soundcloud.android", PlaybackPhases.STATE_BUFFERING, now - 2_000),
        )
        val phase = PlaybackPhases.of(false, sessions, now)
        assertEquals(PlaybackPhase.STARTING, phase)
        assertFalse(PlaybackPhases.isStartingFor("com.spotify.music", sessions, now))
        val b = AttemptBudget(startedAtMs = now, pkg = "com.spotify.music")
        assertFalse(b.allows(StartCommand.PLAY, phase, false))
        // Verifica: STARTING fino a 8 s, poi STILL_STARTING; nessun comando → nessun verdetto.
        assertNull(StartupVerify.next(phase, 7_500, 3_000).result)
        assertEquals(VerifyResult.STILL_STARTING, StartupVerify.next(phase, 8_000, 3_000).result)
        assertTrue(MethodRanker.judge(b.outcome(AttemptResult.STILL_STARTING, now + 8_000), null).isEmpty())
        assertEquals(30_000L, StartupVerify.recheckDelayMs(60_000L))
        // Il caricamento non è un segnale per il rilevatore di pausa.
        assertNull(PauseDetector.phaseSignal(phase))
        // Dopo 30 s senza aggiornamenti la sessione bloccata conta come ferma.
        assertEquals(PlaybackPhase.STOPPED, PlaybackPhases.of(false, sessions, now - 2_000 + 30_001))
    }

    @Test
    fun `riserva PLAY_PAUSE solo dopo un PLAY e mai con un player nuovo`() {
        val b = AttemptBudget()
        assertFalse(b.allows(StartCommand.PLAY_PAUSE, PlaybackPhase.STOPPED, false, playPauseEnabled = true))
        b.record(StartCommand.PLAY, PlayMethod.APP_BUTTON)
        assertFalse(b.allows(StartCommand.PLAY_PAUSE, PlaybackPhase.STOPPED, false, playPauseEnabled = true, newMediaPlayer = true))
        assertFalse(b.allows(StartCommand.PLAY_PAUSE, PlaybackPhase.STARTING, false, playPauseEnabled = true))
        assertTrue(b.allows(StartCommand.PLAY_PAUSE, PlaybackPhase.STOPPED, false, playPauseEnabled = true))
        b.record(StartCommand.PLAY_PAUSE, PlayMethod.APP_BUTTON)
        // Musica partita con la riserva: nessun metodo PLAY premiato.
        val v = MethodRanker.judge(b.outcome(AttemptResult.PLAYING, 9_000), true)
        assertEquals(listOf(StartMethod.APP_BUTTON to false), v)
        assertEquals(MediaKeys.PLAY_PAUSE, MediaKeys.keyFor(StartCommand.PLAY_PAUSE))
        assertEquals(MediaKeys.PLAY, MediaKeys.keyFor(StartCommand.PLAY))
    }

    @Test
    fun `completa - successo di un'altra app non premia l'ultimo metodo`() {
        val b = AttemptBudget(pkg = "com.spotify.music")
        b.record(StartCommand.PLAY, PlayMethod.SESSION)
        b.record(StartCommand.PLAY, PlayMethod.SYSTEM_KEY)
        // Il tasto di sistema ha fatto ripartire YouTube Music invece di Spotify.
        val v = MethodRanker.judge(b.outcome(AttemptResult.PLAYING, 5_000), appMatches = false)
        assertEquals(listOf(StartMethod.SESSION to false), v)
        val s = MethodRanker.update(null, v)
        assertNull(s.preferred)
    }

    // ------------------------------------------------------------------
    // 10. Finestra dopo la connessione e pausa dell'utente
    // ------------------------------------------------------------------

    @Test
    fun `contesa autoradio nella finestra non e pausa dell'utente, una pausa vera dopo la finestra si`() {
        val grace = ConnectGrace.effectiveGraceMs(0, "com.spotify.music")
        assertEquals(10_000L, grace)
        val connectedAt = t0
        // L'autoradio fa partire la musica a +2 s, poi la contesa la ferma a +9,5 s (rilevata a +10,5 s).
        val pd = PauseDetector()
        pd.onPoll(true, true, false, connectedAt + 2_000)
        assertTrue(pd.onPoll(false, true, false, connectedAt + 10_500))
        assertTrue(ConnectGrace.coversPause(connectedAt, grace, connectedAt + 10_500, connectedAt + 13_500, 1_000))
        assertFalse(confirm(connectedAt + 10_500, connectedAt + 13_500, busy = true))
        // Pausa vera dopo 2 minuti di musica: confermata.
        pd.onPoll(true, true, false, connectedAt + 20_000)
        assertTrue(pd.onPoll(false, true, false, connectedAt + 2 * min + 20_000))
        assertFalse(ConnectGrace.coversPause(connectedAt, grace, connectedAt + 2 * min + 20_000, connectedAt + 2 * min + 23_000, 1_000))
        assertTrue(confirm(connectedAt + 2 * min + 20_000, connectedAt + 2 * min + 23_000))
    }

    @Test
    fun `pausa dalla notifica non viene scambiata per pausa dell'utente`() {
        // «Pausa 15 min» a t0: la pausa data da AlwaysMu (pauseIfPlaying) viene rilevata come fermata
        // 1 s dopo ma la conferma è bloccata.
        val until = t0 + SnoozePolicy.SHORT_MS
        assertFalse(confirm(t0 + 1_000, t0 + 4_000, snoozeActionAt = t0))
        assertFalse(confirm(t0 + 1_000, t0 + 4_000, reconnect = true))
        // Una pausa vera dell'utente al minuto 14 non è bloccata (la pausa a tempo si allunga).
        assertTrue(confirm(t0 + 14 * min, t0 + 14 * min + 3_000, snoozeActionAt = t0))
        // Il prossimo controllo cade alla scadenza della pausa (non dopo un intervallo intero).
        assertEquals(SnoozePolicy.SHORT_MS - 4_000, SnoozePolicy.nextCheckDelayMs(until, false, t0 + 4_000, 60 * min, 10_000))
        assertEquals(10_000L, SnoozePolicy.nextCheckDelayMs(until, false, until - 2_000, 30_000, 10_000))
    }

    @Test
    fun `perdita vista dal controllo periodico e confermata dal noisy arrivato dopo`() {
        val lossSeen = t0
        // Nessun evento recente: perdita in sospeso.
        assertFalse(OutputPolicy.lossFromEvent(0L, lossSeen))
        // Il noisy arriva 3 s dopo: conferma, controlli ancorati alla perdita (1 s già passato → subito +1 s).
        assertTrue(OutputPolicy.confirmsLoss(lossSeen, lossSeen + 3_000))
        assertEquals(listOf(1_000L, 2_000L, 9_000L, 16_000L), OutputPolicy.lossCheckDelays(lossSeen, lossSeen + 3_000))
        // Pausa solo se suona ancora dal telefono e non in chiamata.
        assertTrue(OutputPolicy.shouldPauseAfterLoss(OutputKind.SPEAKER, ext, musicPlaying = true, inCall = false))
        assertFalse(OutputPolicy.shouldPauseAfterLoss(OutputKind.SPEAKER, ext, musicPlaying = true, inCall = true))
        assertFalse(OutputPolicy.shouldPauseAfterLoss(OutputKind.SPEAKER, OutputSetting.ALSO_SPEAKER, true, false))
        // Evento troppo tardi (11 s): nessuna conferma.
        assertFalse(OutputPolicy.confirmsLoss(lossSeen, lossSeen + 11_000))
    }

    // ------------------------------------------------------------------
    // 11. Registro di una giornata intera
    // ------------------------------------------------------------------

    @Test
    fun `registro di una giornata - righe in ordine, cambio di giorno e niente nomi di dispositivi`() {
        val rome = ZoneId.of("Europe/Rome")
        val day = 1_764_540_000_000L // 30/11/2025 23:00 circa ora di Roma
        val events = listOf(
            LogEvent(day, LogType.OUTPUT_ON, detail = OutputKind.BLUETOOTH.name),
            LogEvent(day + 10, LogType.GRACE, value = 10_000),
            LogEvent(day + 10_010, LogType.ATTEMPT, "com.spotify.music", "BSKL", 1),
            LogEvent(day + 10_020, LogType.COMMAND, "com.spotify.music", "B"),
            LogEvent(day + 11_300, LogType.RESULT, "com.spotify.music", AttemptResult.PLAYING.name, 1_290),
            LogEvent(day + 11_400, LogType.FIRST_NOTE, detail = "CMD", value = 11_390),
            LogEvent(day + 2 * 3_600_000, LogType.SNOOZE, detail = "AUTO", value = 10),
        )
        val lines = EventLogFormat.lines(EventLog.parse(EventLog.write(events)), rome)
        assertEquals(2, lines.count { it.startsWith("—") })
        assertTrue(lines.any { it.endsWith("Collegato: Bluetooth") })
        assertTrue(lines.any { it.contains("ordine: tasto all'app → sessione → tasto di sistema → apertura dell'app") && it.contains("prova dell'ordine standard") })
        assertTrue(lines.any { it.endsWith("Esito: musica partita (1,3 s)") })
        assertTrue(lines.any { it.endsWith("Pausa tua riconosciuta: non riavvio per 10 min") })
        // Un nome di dispositivo non passa nel dettaglio (solo codici chiusi).
        assertEquals("", LogEvent(0, LogType.OUTPUT_ON, detail = "Auto di Lorenzo").sanitized().detail)
        assertNotNull(EventLogFormat.text(LogEvent(0, LogType.OUTPUT_DUP, detail = OutputKind.CAR.name)))
    }
}

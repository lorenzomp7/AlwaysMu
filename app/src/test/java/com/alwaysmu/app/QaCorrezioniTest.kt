package com.alwaysmu.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * QA indipendente delle correzioni A–L (piano_correzioni.md, variante: alla conferma di una pausa
 * dell'utente non si disarma PauseArming). Le funzioni pure sono combinate come in
 * MusicWatchdogService (righe indicate nei commenti). I test «Regressione» coprono i guasti trovati
 * dal QA e corretti; tutti confermano il comportamento previsto e devono passare.
 */
class QaCorrezioniTest {

    private val t0 = 80_000_000L
    private val s = 1_000L
    private val min = 60_000L

    // ------------------------------------------------------------------
    // Simulazione del servizio (solo le righe che usano le funzioni pure)
    // ------------------------------------------------------------------

    /** Campi e passaggi di MusicWatchdogService per la pausa dell'utente dal flusso audio (standard). */
    private class Sim(val autoMin: Int = SnoozePolicy.AUTO_DEFAULT_MIN) {
        val detector = PauseDetector()
        val arming = PauseArming()
        var snoozeUntil = 0L
        var snoozeIsAuto = false
        var reconnect = false
        var lastSnoozeActionAt = 0L
        var pendingAt = 0L
        var pending = false
        var connectedAt = 0L
        var graceMs = 0L
        /** Musica che suona all'ultimo segnale (music.isAnyMusicPlaying nel servizio). */
        var playingNow = false

        /** finishPlaying (r. 1070–1083). */
        fun finishPlaying(now: Long, commandSent: Boolean) {
            playingNow = true
            detector.onPoll(true, true, false, now)
            if (commandSent) arming.onStartedByCommand(now)
        }

        /** probeStream (r. 699–712), sessione non seguita. */
        fun probe(playing: Boolean, now: Long, inCall: Boolean = false, watched: Boolean = false): Boolean {
            playingNow = playing
            if (!PauseArming.streamAllowed(watched, arming.armed)) return false
            val quick = PauseArming.quickPause(arming.commandStartAtMs, now)
            val paused = detector.onPoll(playing, true, inCall, now, quick)
            if (!playing) arming.onStopSeen()
            if (paused) {
                pendingAt = now
                pending = true
            }
            return paused
        }

        /** pauseConfirmRunnable (r. 184–228), musica ancora ferma e nessun evento d'uscita. */
        fun confirm(now: Long, inCall: Boolean = false): Boolean {
            if (!pending) return false
            pending = false
            val inGrace = ConnectGrace.coversPause(connectedAt, graceMs, pendingAt, now, 1_000L)
            val ok = SnoozePolicy.confirmAutoSnooze(
                source = PauseSource.STREAM,
                autoMinutes = autoMin,
                alreadySnoozed = SnoozePolicy.blocksUserPause(reconnect, lastSnoozeActionAt, pendingAt),
                busy = inGrace, anyMusicPlaying = false, allowedOutputPresent = true, inCall = inCall,
                screenOn = true,
                eventAtMs = 0L, pendingAtMs = pendingAt, nowMs = now,
            )
            if (ok) {
                val sn = SnoozePolicy.onUserPause(snoozeUntil, snoozeIsAuto, now, autoMin)
                snoozeUntil = sn.untilMs
                snoozeIsAuto = sn.isAuto
            }
            return ok
        }

        /** runCheck: pausa a tempo scaduta → tolta; disarmo solo con la musica ferma. */
        fun runCheckExpiry(now: Long) {
            if (!SnoozePolicy.isActive(snoozeUntil, reconnect, now) && snoozeUntil != 0L) {
                snoozeUntil = 0L
                snoozeIsAuto = false
                if (PauseArming.disarmsAtSnoozeEnd(playingNow)) arming.disarm()
            }
        }

        /** refreshOutput ramo isLoss (r. 397–402). */
        fun loss() {
            detector.reset()
            pending = false
            arming.disarm()
        }

        /** openConnectGrace (r. 521–538) dopo resetPauseWatch. */
        fun connect(now: Long, grace: Long = 10_000L) {
            detector.reset()
            pending = false
            arming.disarm()
            connectedAt = now
            graceMs = grace
        }

        fun snoozed(now: Long) = SnoozePolicy.isActive(snoozeUntil, reconnect, now)
    }

    // ------------------------------------------------------------------
    // B – pausa rapida entro 15 s
    // ------------------------------------------------------------------

    @Test
    fun `quickPause - confini 0 e 15 s e orologio indietro`() {
        assertFalse(PauseArming.quickPause(0L, t0))
        assertFalse(PauseArming.quickPause(-5L, t0))
        assertTrue(PauseArming.quickPause(t0, t0))
        assertTrue(PauseArming.quickPause(t0, t0 + 14_999))
        assertTrue(PauseArming.quickPause(t0, t0 + 15_000))
        assertFalse(PauseArming.quickPause(t0, t0 + 15_001))
        assertFalse(PauseArming.quickPause(t0, t0 - 1))
    }

    @Test
    fun `isUserPause con quick - servono comunque musica vista suonare uscita e niente chiamata`() {
        assertTrue(PauseDetector.isUserPause(true, false, true, 0L, true, false, quick = true))
        assertFalse(PauseDetector.isUserPause(true, false, false, 0L, true, false, quick = true))
        assertFalse(PauseDetector.isUserPause(false, false, true, 0L, true, false, quick = true))
        assertFalse(PauseDetector.isUserPause(true, true, true, 0L, true, false, quick = true))
        assertFalse(PauseDetector.isUserPause(true, false, true, 0L, false, false, quick = true))
        assertFalse(PauseDetector.isUserPause(true, false, true, 0L, true, true, quick = true))
        // Senza quick vale ancora la soglia di 5 s.
        assertFalse(PauseDetector.isUserPause(true, false, true, 4_999L, true, false))
        assertTrue(PauseDetector.isUserPause(true, false, true, 5_000L, true, false))
    }

    @Test
    fun `pausa rapida - fermata a 1 s da un avvio con comando e pausa automatica`() {
        val sim = Sim()
        sim.finishPlaying(t0, commandSent = true)
        assertTrue(sim.probe(false, t0 + 1 * s))
        assertTrue(sim.confirm(t0 + 4 * s))
        assertTrue(sim.snoozed(t0 + 5 * s))
        assertTrue(sim.snoozeIsAuto)
    }

    @Test
    fun `pausa rapida - senza comando (musica gia in riproduzione) non arma e non decide`() {
        val sim = Sim()
        sim.finishPlaying(t0, commandSent = false)
        assertFalse(sim.arming.armed)
        assertFalse(sim.probe(false, t0 + 3 * s))
    }

    @Test
    fun `pausa rapida - usata una volta sola`() {
        val sim = Sim()
        sim.finishPlaying(t0, commandSent = true)
        assertTrue(sim.probe(false, t0 + 3 * s))
        assertEquals(0L, sim.arming.commandStartAtMs)
        // L'utente riprende subito: 4 s di musica, poi ferma (ancora entro 15 s dall'avvio).
        assertFalse(sim.probe(true, t0 + 5 * s))
        assertFalse("seconda fermata sotto i 5 s non è più rapida", sim.probe(false, t0 + 9 * s))
        // Ma dopo 5 s pieni torna la regola normale.
        assertFalse(sim.probe(true, t0 + 10 * s))
        assertTrue(sim.probe(false, t0 + 15 * s))
    }

    @Test
    fun `pausa rapida - fermata per una chiamata non conta e consuma la regola`() {
        val sim = Sim()
        sim.finishPlaying(t0, commandSent = true)
        assertFalse(sim.probe(false, t0 + 2 * s, inCall = true))
        assertEquals(0L, sim.arming.commandStartAtMs)
        // Dopo la chiamata il player riparte da solo e l'utente ferma dopo 3 s: niente pausa.
        assertFalse(sim.probe(true, t0 + 20 * s))
        assertFalse(sim.probe(false, t0 + 23 * s))
        // L'armamento resta (non è una perdita né una connessione).
        assertTrue(sim.arming.armed)
    }

    @Test
    fun `pausa rapida - musica partita entro 30 s da STILL_STARTING - regola rapida dall istante in cui suona`() {
        val sim = Sim()
        sim.arming.onStillStartingAfterCommand(t0)
        // La musica parte a +20 s (entro 30 s): armata, regola rapida da +20 s.
        assertTrue(sim.arming.onPlayingSeen(t0 + 20 * s))
        assertFalse(sim.probe(true, t0 + 20 * s))
        assertTrue(sim.probe(false, t0 + 24 * s))
    }

    @Test
    fun `pausa rapida - nella finestra di tolleranza la conferma e bloccata`() {
        val sim = Sim()
        sim.connect(t0, grace = 10_000L)
        // Comando di AlwaysMu dentro la finestra (es. connessione con finestra ancora aperta per l'auto).
        sim.finishPlaying(t0 + 2 * s, commandSent = true)
        assertTrue(sim.probe(false, t0 + 4 * s))
        assertFalse("contesa autoradio/app, non pausa dell'utente", sim.confirm(t0 + 7 * s))
        assertFalse(sim.snoozed(t0 + 8 * s))
    }

    @Test
    fun `pausa rapida - fermata nell'ultimo secondo della finestra rilevata dopo e ancora coperta`() {
        // probeDelay 1 s: fermata a +9,5 s rilevata a +10,5 s con finestra di 10 s.
        assertTrue(ConnectGrace.coversPause(t0, 10_000L, t0 + 10_500L, t0 + 13_500L, 1_000L))
        assertFalse(ConnectGrace.coversPause(t0, 10_000L, t0 + 11_001L, t0 + 14_001L, 1_000L))
        assertFalse(ConnectGrace.coversPause(t0, 0L, t0 + 1L, t0 + 3_001L, 1_000L))
    }

    // ------------------------------------------------------------------
    // A – PauseArming
    // ------------------------------------------------------------------

    @Test
    fun `PauseArming - STILL_STARTING poi PLAYING al confine di 30 s`() {
        val a = PauseArming()
        a.onStillStartingAfterCommand(t0)
        assertTrue(a.onPlayingSeen(t0 + 30_000))
        assertTrue(a.armed)
        assertEquals(t0 + 30_000, a.commandStartAtMs)
        val b = PauseArming()
        b.onStillStartingAfterCommand(t0)
        assertFalse(b.onPlayingSeen(t0 + 30_001))
        assertFalse(b.armed)
        assertEquals("in sospeso consumato anche se scaduto", 0L, b.pendingSinceMs)
    }

    @Test
    fun `PauseArming - in sospeso consumato una volta e orologio indietro`() {
        val a = PauseArming()
        a.onStillStartingAfterCommand(t0)
        assertTrue(a.onPlayingSeen(t0 + 5 * s))
        assertFalse(a.onPlayingSeen(t0 + 6 * s))
        val b = PauseArming()
        b.onStillStartingAfterCommand(t0)
        assertFalse(b.onPlayingSeen(t0 - 1))
        assertFalse(b.armed)
        assertFalse(b.onPlayingSeen(t0 + 1))
    }

    @Test
    fun `PauseArming - onStartedByCommand cancella un in sospeso precedente`() {
        val a = PauseArming()
        a.onStillStartingAfterCommand(t0)
        a.onStartedByCommand(t0 + 3 * s)
        assertEquals(0L, a.pendingSinceMs)
        assertTrue(a.armed)
        assertFalse(a.onPlayingSeen(t0 + 4 * s))
        assertEquals(t0 + 3 * s, a.commandStartAtMs)
    }

    @Test
    fun `PauseArming - disarmo a perdita d'uscita`() {
        val sim = Sim()
        sim.finishPlaying(t0, commandSent = true)
        sim.loss()
        assertFalse(sim.arming.armed)
        assertFalse(sim.probe(true, t0 + 30 * s))
        assertFalse(sim.probe(false, t0 + 60 * s))
    }

    @Test
    fun `PauseArming - disarmo a connessione anche con un in sospeso`() {
        val sim = Sim()
        sim.arming.onStillStartingAfterCommand(t0)
        sim.connect(t0 + 2 * s)
        assertFalse("musica partita da sola dopo la connessione: non è un avvio di AlwaysMu",
            sim.arming.onPlayingSeen(t0 + 10 * s))
        assertFalse(sim.arming.armed)
    }

    @Test
    fun `PauseArming - variante - conferma non disarma e la seconda pausa rinnova la pausa automatica`() {
        val sim = Sim()
        sim.finishPlaying(t0, commandSent = true)
        assertTrue(sim.probe(false, t0 + 2 * min))
        assertTrue(sim.confirm(t0 + 2 * min + 3 * s))
        val firstEnd = sim.snoozeUntil
        assertEquals(t0 + 12 * min + 3 * s, firstEnd)
        assertTrue("variante: armato durante la pausa automatica", sim.arming.armed)
        // L'utente riprende a +5 min e rimette in pausa a +8 min.
        assertFalse(sim.probe(true, t0 + 5 * min))
        assertTrue(sim.probe(false, t0 + 8 * min))
        assertTrue(sim.confirm(t0 + 8 * min + 3 * s))
        assertEquals(t0 + 18 * min + 3 * s, sim.snoozeUntil)
        assertTrue(sim.snoozeIsAuto)
    }

    @Test
    fun `PauseArming - disarmo alla scadenza della pausa automatica con musica ferma`() {
        val sim = Sim()
        sim.finishPlaying(t0, commandSent = true)
        sim.probe(false, t0 + 1 * min)
        sim.confirm(t0 + 1 * min + 3 * s)
        sim.runCheckExpiry(t0 + 11 * min + 3 * s - 1)
        assertTrue("prima della fine resta armato", sim.arming.armed)
        sim.runCheckExpiry(t0 + 11 * min + 3 * s)
        assertFalse(sim.arming.armed)
        assertEquals(0L, sim.snoozeUntil)
    }

    /**
     * Regressione (Importante) – standard: AlwaysMu avvia la musica, l'utente la mette in pausa (pausa
     * automatica 10 min), dopo 2 min la riprende a mano e continua ad ascoltare. Alla scadenza della
     * pausa la musica SUONA: non si disarma ([PauseArming.disarmsAtSnoozeEnd]), così la pausa
     * successiva dell'utente è ancora riconosciuta e AlwaysMu non rimanda PLAY.
     */
    @Test
    fun `Regressione - scadenza della pausa mentre l'utente ascolta - pausa successiva riconosciuta`() {
        val sim = Sim()
        sim.finishPlaying(t0, commandSent = true)
        assertTrue(sim.probe(false, t0 + 1 * min))
        assertTrue(sim.confirm(t0 + 1 * min + 3 * s))
        // Ripresa a mano durante la pausa automatica.
        sim.probe(true, t0 + 3 * min)
        // Scadenza: la musica suona ancora.
        sim.runCheckExpiry(t0 + 11 * min + 3 * s)
        // Pausa dell'utente a +30 min.
        val recognized = sim.probe(false, t0 + 30 * min)
        assertTrue(
            "pausa dell'utente su musica avviata da AlwaysMu e ripresa a mano ignorata dopo la scadenza: " +
                "AlwaysMu la fa ripartire al controllo successivo",
            recognized,
        )
    }

    @Test
    fun `PauseArming - streamAllowed tutte le combinazioni`() {
        assertTrue(PauseArming.streamAllowed(hasWatchedSession = false, armed = true))
        assertFalse(PauseArming.streamAllowed(hasWatchedSession = true, armed = true))
        assertFalse(PauseArming.streamAllowed(hasWatchedSession = false, armed = false))
        assertFalse(PauseArming.streamAllowed(hasWatchedSession = true, armed = false))
    }

    @Test
    fun `PauseArming - con sessione seguita il flusso non aggiorna nemmeno il rilevatore`() {
        val sim = Sim()
        sim.finishPlaying(t0, commandSent = true)
        assertFalse(sim.probe(false, t0 + 1 * min, watched = true))
        assertTrue("regola rapida non consumata dal flusso: la decide la sessione",
            sim.arming.commandStartAtMs > 0L)
    }

    // ------------------------------------------------------------------
    // sessionEvent
    // ------------------------------------------------------------------

    @Test
    fun `sessionEvent - tutti gli stati 0-11`() {
        val expected = mapOf(
            0 to SessionPauseEvent.RESET, // NONE
            1 to SessionPauseEvent.RESET, // STOPPED
            2 to SessionPauseEvent.PAUSED,
            3 to SessionPauseEvent.PLAYING,
            4 to SessionPauseEvent.IGNORE, // FAST_FORWARDING
            5 to SessionPauseEvent.IGNORE, // REWINDING
            6 to SessionPauseEvent.IGNORE, // BUFFERING
            7 to SessionPauseEvent.RESET, // ERROR
            8 to SessionPauseEvent.IGNORE, // CONNECTING
            9 to SessionPauseEvent.IGNORE, // SKIPPING_TO_PREVIOUS
            10 to SessionPauseEvent.IGNORE, // SKIPPING_TO_NEXT
            11 to SessionPauseEvent.IGNORE, // SKIPPING_TO_QUEUE_ITEM
        )
        for ((state, ev) in expected) assertEquals("stato $state", ev, PauseDetector.sessionEvent(state))
    }

    @Test
    fun `sessionEvent - valori fuori intervallo ignorati`() {
        for (state in listOf(-1, 12, 13, 100, Int.MAX_VALUE, Int.MIN_VALUE)) {
            assertEquals("stato $state", SessionPauseEvent.IGNORE, PauseDetector.sessionEvent(state))
        }
    }

    @Test
    fun `sessione - errore di rete dopo PLAYING azzera e non diventa pausa`() {
        val d = PauseDetector()
        val a = PauseArming()
        a.onStartedByCommand(t0)
        d.onPoll(true, true, false, t0)
        // onSessionState: RESET → reset, cancel, onStopSeen.
        assertEquals(SessionPauseEvent.RESET, PauseDetector.sessionEvent(PauseDetector.STATE_ERROR))
        d.reset()
        a.onStopSeen()
        // Poi PAUSED (es. l'app passa a PAUSED dopo l'errore): nessuna pausa, rilevatore azzerato.
        assertFalse(d.onPoll(false, true, false, t0 + 2 * s, PauseArming.quickPause(a.commandStartAtMs, t0 + 2 * s)))
    }

    // ------------------------------------------------------------------
    // F – blocksUserPause / onUserPause
    // ------------------------------------------------------------------

    @Test
    fun `blocksUserPause - confini di 5 s dall'azione della notifica`() {
        assertTrue(SnoozePolicy.blocksUserPause(false, t0, t0))
        assertTrue(SnoozePolicy.blocksUserPause(false, t0, t0 + 5_000))
        assertFalse(SnoozePolicy.blocksUserPause(false, t0, t0 + 5_001))
        assertFalse("fermata prima dell'azione", SnoozePolicy.blocksUserPause(false, t0, t0 - 1))
        assertFalse(SnoozePolicy.blocksUserPause(false, 0L, t0))
        assertFalse(SnoozePolicy.blocksUserPause(false, -1L, 0L))
    }

    @Test
    fun `blocksUserPause - fino alla connessione blocca sempre`() {
        for (action in listOf(0L, t0, t0 - 10 * min)) {
            for (p in listOf(0L, t0, t0 + 1 * min)) assertTrue(SnoozePolicy.blocksUserPause(true, action, p))
        }
    }

    @Test
    fun `notifica Pausa 15 min - la fermata data da AlwaysMu rilevata dal flusso dopo 1 s non diventa automatica`() {
        val sim = Sim()
        sim.finishPlaying(t0, commandSent = true)
        // snooze() r. 639–645.
        val action = t0 + 1 * min
        sim.snoozeUntil = action + SnoozePolicy.SHORT_MS
        sim.snoozeIsAuto = false
        sim.lastSnoozeActionAt = action
        assertTrue(sim.probe(false, action + 1_500))
        assertFalse(sim.confirm(action + 4_500))
        assertFalse("resta manuale", sim.snoozeIsAuto)
        assertEquals(action + SnoozePolicy.SHORT_MS, sim.snoozeUntil)
    }

    @Test
    fun `onUserPause - pausa manuale lunga non accorciata e resta manuale`() {
        val r = SnoozePolicy.onUserPause(t0 + 60 * min, currentIsAuto = false, nowMs = t0 + 5 * min, minutes = 10)
        assertEquals(t0 + 60 * min, r.untilMs)
        assertFalse(r.isAuto)
    }

    @Test
    fun `onUserPause - manuale quasi finita allungata e resta manuale`() {
        val r = SnoozePolicy.onUserPause(t0 + 15 * min, false, t0 + 14 * min, 10)
        assertEquals(t0 + 24 * min, r.untilMs)
        assertFalse(r.isAuto)
    }

    @Test
    fun `onUserPause - pausa scaduta o al suo confine diventa automatica da adesso`() {
        val atEnd = SnoozePolicy.onUserPause(t0, false, t0, 10)
        assertEquals(t0 + 10 * min, atEnd.untilMs)
        assertTrue(atEnd.isAuto)
        val expired = SnoozePolicy.onUserPause(t0 - 1, false, t0, 10)
        assertEquals(t0 + 10 * min, expired.untilMs)
        assertTrue(expired.isAuto)
        val none = SnoozePolicy.onUserPause(0L, false, t0, 10)
        assertEquals(t0 + 10 * min, none.untilMs)
        assertTrue(none.isAuto)
    }

    @Test
    fun `onUserPause - automatica attiva rinnovata senza accorciare`() {
        val longer = SnoozePolicy.onUserPause(t0 + 100 * min, true, t0, 10)
        assertEquals(t0 + 100 * min, longer.untilMs)
        assertTrue(longer.isAuto)
        val renewed = SnoozePolicy.onUserPause(t0 + 3 * min, true, t0, 10)
        assertEquals(t0 + 10 * min, renewed.untilMs)
        assertTrue(renewed.isAuto)
    }

    @Test
    fun `onUserPause - pausa manuale allungata non si toglie piu alla connessione`() {
        // Conseguenza della scelta «resta manuale»: documentata, non un guasto.
        val r = SnoozePolicy.onUserPause(t0 + 15 * min, false, t0 + 14 * min, 10)
        assertFalse(SnoozePolicy.clearOnConnect(false, r.isAuto))
    }

    // ------------------------------------------------------------------
    // C – WakePolicy
    // ------------------------------------------------------------------

    @Test
    fun `WakePolicy - tutte le combinazioni`() {
        for (keep in listOf(false, true)) for (busy in listOf(false, true)) for (rec in listOf(false, true))
            for (d in OutputDecision.values()) {
                val expected = keep && (busy || (!rec && d != OutputDecision.WAIT_FOR_OUTPUT && d != OutputDecision.DEVICE_OFF))
                assertEquals("keep=$keep busy=$busy rec=$rec $d", expected, WakePolicy.shouldHold(keep, busy, rec, d))
            }
    }

    @Test
    fun `WakePolicy - in attesa d'uscita mai tenuto quando nulla e in corso`() {
        // I motivi di «busy» hanno tutti una fine: tentativo, 20 s dopo la perdita, conferma, chiamata.
        assertFalse(WakePolicy.shouldHold(true, false, false, OutputDecision.WAIT_FOR_OUTPUT))
        assertFalse(WakePolicy.shouldHold(true, false, true, OutputDecision.ALLOW))
        val lossAt = t0
        assertTrue(OutputPolicy.lossPauseDue(lossAt, lossAt + 20_000, false))
        assertFalse(OutputPolicy.lossPauseDue(lossAt, lossAt + 20_001, false))
        assertFalse(OutputPolicy.lossPauseDue(lossAt, lossAt + 1_000, true))
        val busyAfter = OutputPolicy.lossPauseDue(lossAt, lossAt + 21_000, false)
        assertFalse(WakePolicy.shouldHold(true, busyAfter, false, OutputDecision.WAIT_FOR_OUTPUT))
    }

    @Test
    fun `WakePolicy - servizio fermato (enabled falso) mai`() {
        for (busy in listOf(false, true)) for (d in OutputDecision.values())
            assertFalse(WakePolicy.shouldHold(keepAwake = true && false, busy = busy, reconnectSnooze = false, decision = d))
    }

    // ------------------------------------------------------------------
    // E + J + K – classifyAdded, withinBlip, ConnectDedupe (ordine come in onOutputConnected)
    // ------------------------------------------------------------------

    /** onOutputConnected r. 493–512: removedSince e isBlip letti PRIMA di accept. */
    private fun added(d: ConnectDedupe, key: String, now: Long, lastCarMode: Boolean = false, carEnteredAt: Long = 0L): AddedOutput {
        val reappear = lastCarMode && d.removedSince(key, ConnectGrace.carReappearSince(carEnteredAt))
        val blip = d.isBlip(key, now)
        return ConnectGrace.classifyAdded(reappear, d.accept(key, now), blip)
    }

    @Test
    fun `classifyAdded - tutte le 8 combinazioni e conseguenze`() {
        for (r in listOf(false, true)) for (acc in listOf(false, true)) for (b in listOf(false, true)) {
            val exp = when {
                r -> AddedOutput.IN_CAR_MODE
                !acc -> AddedOutput.DUPLICATE
                b -> AddedOutput.RECONNECT_BLIP
                else -> AddedOutput.CONNECT
            }
            assertEquals("r=$r acc=$acc b=$b", exp, ConnectGrace.classifyAdded(r, acc, b))
        }
        assertTrue(ConnectGrace.endsSnooze(AddedOutput.CONNECT))
        for (a in listOf(AddedOutput.RECONNECT_BLIP, AddedOutput.DUPLICATE, AddedOutput.IN_CAR_MODE))
            assertFalse(ConnectGrace.endsSnooze(a))
        assertTrue(ConnectGrace.opensGrace(AddedOutput.CONNECT))
        assertTrue(ConnectGrace.opensGrace(AddedOutput.RECONNECT_BLIP))
        assertFalse(ConnectGrace.opensGrace(AddedOutput.DUPLICATE))
        assertFalse(ConnectGrace.opensGrace(AddedOutput.IN_CAR_MODE))
    }

    @Test
    fun `withinBlip - confini`() {
        assertFalse(ConnectGrace.withinBlip(0L, t0))
        assertTrue(ConnectGrace.withinBlip(t0, t0))
        assertTrue(ConnectGrace.withinBlip(t0, t0 + 4_999))
        assertFalse(ConnectGrace.withinBlip(t0, t0 + 5_000))
        assertFalse(ConnectGrace.withinBlip(t0, t0 - 1))
    }

    @Test
    fun `dedupe - prima connessione e doppione entro 3 s`() {
        val d = ConnectDedupe()
        assertEquals(AddedOutput.CONNECT, added(d, "A", t0))
        assertEquals(AddedOutput.DUPLICATE, added(d, "A", t0 + 2_999))
        assertEquals(AddedOutput.CONNECT, added(d, "A", t0 + 3_000))
    }

    @Test
    fun `dedupe - rimozione e ricollegamento entro 5 s e lampo poi connessione vera oltre`() {
        val d = ConnectDedupe()
        assertEquals(AddedOutput.CONNECT, added(d, "A", t0))
        d.onRemoved("A", t0 + 60 * s)
        assertEquals(AddedOutput.RECONNECT_BLIP, added(d, "A", t0 + 64_999))
        d.onRemoved("A", t0 + 100 * s)
        assertEquals(AddedOutput.CONNECT, added(d, "A", t0 + 105 * s))
    }

    @Test
    fun `dedupe - rimozione e ricollegamento ripetuti ogni 4 s restano lampi`() {
        val d = ConnectDedupe()
        assertEquals(AddedOutput.CONNECT, added(d, "A", t0))
        var now = t0
        repeat(10) {
            now += 4 * s
            d.onRemoved("A", now)
            now += 4 * s
            assertEquals(AddedOutput.RECONNECT_BLIP, added(d, "A", now))
        }
    }

    @Test
    fun `dedupe - doppione subito dopo un lampo`() {
        val d = ConnectDedupe()
        added(d, "A", t0)
        d.onRemoved("A", t0 + 10 * s)
        assertEquals(AddedOutput.RECONNECT_BLIP, added(d, "A", t0 + 11 * s))
        assertEquals(AddedOutput.DUPLICATE, added(d, "A", t0 + 12 * s))
    }

    @Test
    fun `dedupe - piu dispositivi indipendenti`() {
        val d = ConnectDedupe()
        assertEquals(AddedOutput.CONNECT, added(d, "A", t0))
        d.onRemoved("A", t0 + 10 * s)
        // Un altro dispositivo entro 5 s dalla rimozione di A è una connessione vera.
        assertEquals(AddedOutput.CONNECT, added(d, "B", t0 + 12 * s))
        assertEquals(AddedOutput.RECONNECT_BLIP, added(d, "A", t0 + 13 * s))
        assertFalse(d.isBlip("B", t0 + 13 * s))
    }

    @Test
    fun `dedupe - SCO e A2DP dello stesso apparecchio condividono la chiave`() {
        // OutputDevice.key = indirizzo: la rimozione dello SCO a fine chiamata segna anche l'A2DP.
        val sco = OutputDevice(1, OutputPolicy.TYPE_BLUETOOTH_SCO, "Cuffie", "AA:BB")
        val a2dp = OutputDevice(2, OutputPolicy.TYPE_BLUETOOTH_A2DP, "Cuffie", "AA:BB")
        assertEquals(sco.key, a2dp.key)
        val d = ConnectDedupe()
        d.onRemoved(sco.key, t0)
        assertEquals("A2DP che torna 2 s dopo la fine della chiamata: lampo (la pausa resta)",
            AddedOutput.RECONNECT_BLIP, added(d, a2dp.key, t0 + 2 * s))
    }

    @Test
    fun `removedSince - confini e inizio sconosciuto`() {
        val d = ConnectDedupe()
        assertFalse(d.removedSince("A", t0))
        d.onRemoved("A", t0)
        assertTrue(d.removedSince("A", t0))
        assertTrue(d.removedSince("A", t0 - 1))
        assertFalse(d.removedSince("A", t0 + 1))
        assertFalse(d.removedSince("A", 0L))
        assertFalse(d.removedSince("B", 1L))
    }

    @Test
    fun `modalita auto - A2DP sparito dopo l'ingresso e ricomparso e IN_CAR_MODE`() {
        val d = ConnectDedupe()
        added(d, "CAR", t0)
        val entered = t0 + 10 * s
        d.onRemoved("CAR", t0 + 20 * s)
        assertEquals(AddedOutput.IN_CAR_MODE, added(d, "CAR", t0 + 10 * min, lastCarMode = true, carEnteredAt = entered))
        // Anche come lampo entro 5 s: prevale IN_CAR_MODE.
        d.onRemoved("CAR", t0 + 11 * min)
        assertEquals(AddedOutput.IN_CAR_MODE, added(d, "CAR", t0 + 11 * min + 1 * s, true, entered))
        // Fuori dalla modalità auto la stessa sequenza è una connessione.
        d.onRemoved("CAR", t0 + 20 * min)
        assertEquals(AddedOutput.CONNECT, added(d, "CAR", t0 + 30 * min, lastCarMode = false, carEnteredAt = entered))
    }

    @Test
    fun `modalita auto - dispositivo rimosso prima di una sessione precedente non conta`() {
        val d = ConnectDedupe()
        d.onRemoved("CAR", t0)
        assertEquals(AddedOutput.CONNECT, added(d, "CAR", t0 + 1 * min, lastCarMode = true, carEnteredAt = t0 + 30 * s))
    }

    /**
     * Regressione (Minore) – l'A2DP dell'auto cade nello stesso evento dell'ingresso in modalità auto
     * (o pochi istanti prima, come quando Android Auto prende l'audio): carModeEnteredAt ≥ ora della
     * rimozione. Le rimozioni fino a 5 s prima dell'ingresso contano ([ConnectGrace.carReappearSince]),
     * quindi la ricomparsa in modalità auto è IN_CAR_MODE e non una connessione che toglierebbe le pause.
     */
    @Test
    fun `Regressione - A2DP rimosso nello stesso evento dell'ingresso in modalita auto - ricomparsa non e una connessione`() {
        val d = ConnectDedupe()
        added(d, "CAR", t0)
        val removedAt = t0 + 10 * min
        d.onRemoved("CAR", removedAt)           // onOutputsRemoved: now
        val carModeEnteredAt = removedAt + 1     // refreshOutput: nuovo elapsedRealtime
        val a = added(d, "CAR", t0 + 40 * min, lastCarMode = true, carEnteredAt = carModeEnteredAt)
        assertEquals("ricomparsa in auto dell'A2DP caduto all'ingresso", AddedOutput.IN_CAR_MODE, a)
    }

    // ------------------------------------------------------------------
    // isCarModeEntry, uscita e rientro entro 5 s (refreshOutput r. 406–417)
    // ------------------------------------------------------------------

    private class CarSim {
        var lastCarMode = false
        var exitedAt = 0L
        var enteredAt = 0L
        var reconnect = true
        var graceOpened = 0

        fun refresh(car: Boolean, now: Long) {
            if (lastCarMode && !car) exitedAt = now
            val entered = SnoozePolicy.isCarModeEntry(lastCarMode, car)
            lastCarMode = car
            if (entered) {
                enteredAt = now
                if (!ConnectGrace.withinBlip(exitedAt, now) && SnoozePolicy.clearOnConnect(reconnect, false)) reconnect = false
                graceOpened++
            }
        }
    }

    @Test
    fun `isCarModeEntry - solo da falso a vero`() {
        assertTrue(SnoozePolicy.isCarModeEntry(false, true))
        assertFalse(SnoozePolicy.isCarModeEntry(true, true))
        assertFalse(SnoozePolicy.isCarModeEntry(true, false))
        assertFalse(SnoozePolicy.isCarModeEntry(false, false))
    }

    @Test
    fun `modalita auto - uscita e rientro entro 5 s non tolgono la pausa ma riaprono la finestra`() {
        val c = CarSim()
        c.lastCarMode = true
        c.refresh(false, t0)
        c.refresh(true, t0 + 4_999)
        assertTrue(c.reconnect)
        assertEquals(1, c.graceOpened)
    }

    @Test
    fun `modalita auto - rientro dopo 5 s toglie la pausa`() {
        val c = CarSim()
        c.lastCarMode = true
        c.refresh(false, t0)
        c.refresh(true, t0 + 5_000)
        assertFalse(c.reconnect)
    }

    @Test
    fun `modalita auto - controlli ripetuti in auto non sono ingressi`() {
        val c = CarSim()
        c.refresh(true, t0)
        assertFalse(c.reconnect)
        c.reconnect = true
        repeat(5) { c.refresh(true, t0 + (it + 1) * min) }
        assertTrue(c.reconnect)
        assertEquals(1, c.graceOpened)
    }

    @Test
    fun `modalita auto - primo ingresso senza uscita precedente toglie la pausa`() {
        val c = CarSim()
        c.refresh(true, t0)
        assertFalse(c.reconnect)
    }

    // ------------------------------------------------------------------
    // J – clearReconnectAtStartup / startupConnect
    // ------------------------------------------------------------------

    @Test
    fun `startupConnect - confini 5 min dal boot`() {
        assertTrue(ConnectGrace.startupConnect(true, 0L))
        assertTrue(ConnectGrace.startupConnect(true, 40_000L))
        assertTrue(ConnectGrace.startupConnect(true, 300_000L))
        assertFalse(ConnectGrace.startupConnect(true, 300_001L))
        assertFalse(ConnectGrace.startupConnect(true, -1L))
        assertFalse(ConnectGrace.startupConnect(false, 40_000L))
    }

    @Test
    fun `clearReconnectAtStartup - boot noto diverso e uguale`() {
        assertTrue(SnoozePolicy.clearReconnectAtStartup(true, true, 3 * 3_600_000L, 5, 6))
        assertFalse(SnoozePolicy.clearReconnectAtStartup(true, true, 60_000L, 6, 6))
        assertFalse(SnoozePolicy.clearReconnectAtStartup(false, true, 60_000L, 5, 6))
        assertFalse(SnoozePolicy.clearReconnectAtStartup(true, false, 60_000L, 5, 6))
    }

    @Test
    fun `clearReconnectAtStartup - boot sconosciuto decide l'orologio con confini`() {
        assertTrue(SnoozePolicy.clearReconnectAtStartup(true, true, 0L, -1, 7))
        assertTrue(SnoozePolicy.clearReconnectAtStartup(true, true, 300_000L, -1, 7))
        assertFalse(SnoozePolicy.clearReconnectAtStartup(true, true, 300_001L, -1, 7))
        assertFalse(SnoozePolicy.clearReconnectAtStartup(true, true, -1L, -1, 7))
        assertTrue("entrambi sconosciuti", SnoozePolicy.clearReconnectAtStartup(true, true, 1_000L, -1, -1))
        assertFalse("boot attuale sconosciuto, salvato noto", SnoozePolicy.clearReconnectAtStartup(true, true, 1_000L, 7, -1))
    }

    /**
     * Documenta (Minore) – compatibilità delle preferenze: prima delle correzioni setReconnectSnooze
     * non scriveva snooze_boot, che restava quello dell'ultima pausa a tempo. Chi aggiorna con una
     * pausa «fino alla connessione» data nello stesso boot e riavvia il servizio (aggiornamento
     * dell'app) con le cuffie collegate se la vede togliere.
     */
    @Test
    fun `clearReconnectAtStartup - snooze_boot vecchio di una pausa a tempo toglie una pausa dello stesso boot`() {
        val savedFromOldTimedSnooze = 5
        val currentBoot = 7
        assertTrue(SnoozePolicy.clearReconnectAtStartup(true, true, 3 * 3_600_000L, savedFromOldTimedSnooze, currentBoot))
    }

    // ------------------------------------------------------------------
    // K – il backoff si azzera solo da una connessione vera (o dall'ingresso in modalità auto)
    // ------------------------------------------------------------------

    /**
     * Un'autoradio che si ricollega ogni pochi secondi (RECONNECT_BLIP) riapre la finestra ma non
     * annulla il backoff; una connessione vera sì.
     */
    @Test
    fun `K - un lampo riapre la finestra ma non azzera il backoff`() {
        var retry = RelaunchBackoff.onLaunch(RelaunchBackoff.State(), t0)
        retry = RelaunchBackoff.onAttemptFinished(retry, AttemptResult.NO_MUSIC, launches = 1).state
        val now = t0 + 30 * s
        assertFalse(RelaunchBackoff.canLaunch(retry, now))
        val a = ConnectGrace.classifyAdded(false, true, true)
        assertTrue(ConnectGrace.opensGrace(a))
        val afterGrace = if (ConnectGrace.resetsRelaunchBackoff(a)) RelaunchBackoff.onConnection() else retry
        assertFalse(RelaunchBackoff.canLaunch(afterGrace, now + 10 * s))
        val c = ConnectGrace.classifyAdded(false, true, false)
        val afterConnect = if (ConnectGrace.resetsRelaunchBackoff(c)) RelaunchBackoff.onConnection() else retry
        assertTrue(RelaunchBackoff.canLaunch(afterConnect, now + 10 * s))
    }

    // ------------------------------------------------------------------
    // G – OutputPolicy.decide con noisy
    // ------------------------------------------------------------------

    @Test
    fun `decide - noisy recente con altoparlante ammesso tiene ferma 5 min con confini`() {
        val any = OutputSetting.ALSO_SPEAKER
        assertEquals(OutputDecision.HOLD_AFTER_NOISY, OutputPolicy.decide(OutputKind.SPEAKER, any, t0, t0))
        assertEquals(OutputDecision.HOLD_AFTER_NOISY, OutputPolicy.decide(OutputKind.SPEAKER, any, t0, t0 + 5 * min - 1))
        assertEquals(OutputDecision.ALLOW, OutputPolicy.decide(OutputKind.SPEAKER, any, t0, t0 + 5 * min))
        assertEquals(OutputDecision.ALLOW, OutputPolicy.decide(OutputKind.SPEAKER, any, t0, t0 - 1))
        assertEquals(OutputDecision.ALLOW, OutputPolicy.decide(OutputKind.SPEAKER, any, 0L, t0))
    }

    @Test
    fun `decide - uscita esterna presente ignora il noisy dopo i primi 2 s`() {
        for (kind in listOf(OutputKind.BLUETOOTH, OutputKind.WIRED, OutputKind.CAR))
            for (set in OutputSetting.values()) {
                // Nei primi 2 s l'instradamento può non essere ancora passato all'altoparlante.
                assertEquals("$kind $set", OutputDecision.HOLD_AFTER_NOISY, OutputPolicy.decide(kind, set, t0, t0 + 1 * s))
                assertEquals("$kind $set", OutputDecision.ALLOW, OutputPolicy.decide(kind, set, t0, t0 + 2 * s))
            }
    }

    @Test
    fun `decide - solo esterne senza uscita aspetta sempre`() {
        val ex = OutputSetting.EXTERNAL_ONLY
        assertEquals(OutputDecision.WAIT_FOR_OUTPUT, OutputPolicy.decide(OutputKind.SPEAKER, ex, t0, t0 + 1 * s))
        assertEquals(OutputDecision.WAIT_FOR_OUTPUT, OutputPolicy.decide(OutputKind.SPEAKER, ex, 0L, t0))
        assertEquals(OutputDecision.WAIT_FOR_OUTPUT, OutputPolicy.decide(OutputKind.OTHER, ex, 0L, t0))
    }

    @Test
    fun `decide - Bluetooth scollegato noisy prima del cambio d'instradamento poi altoparlante in attesa`() {
        val any = OutputSetting.ALSO_SPEAKER
        // Noisy a t0 con l'instradamento ancora su Bluetooth: si aspetta (nessun PLAY sull'altoparlante).
        assertEquals(OutputDecision.HOLD_AFTER_NOISY, OutputPolicy.decide(OutputKind.BLUETOOTH, any, t0, t0))
        // Poco dopo l'uscita è l'altoparlante: clearsNoisyHold non toglie l'attesa.
        assertFalse(OutputPolicy.clearsNoisyHold(OutputKind.BLUETOOTH, OutputKind.SPEAKER))
        assertEquals(OutputDecision.HOLD_AFTER_NOISY, OutputPolicy.decide(OutputKind.SPEAKER, any, t0, t0 + 2 * s))
    }

    @Test
    fun `decide - uscita dalla modalita auto verso altoparlante tiene ferma`() {
        assertTrue(OutputPolicy.carExitHolds(OutputKind.CAR, OutputKind.SPEAKER))
        assertEquals(OutputDecision.HOLD_AFTER_NOISY,
            OutputPolicy.decide(OutputKind.SPEAKER, OutputSetting.ALSO_SPEAKER, t0, t0 + 1 * s))
    }

    // ------------------------------------------------------------------
    // H – AfterCall 5 s
    // ------------------------------------------------------------------

    @Test
    fun `AfterCall - controllo ogni 5 s in chiamata senza listener`() {
        assertEquals(5_000L, AfterCall.IN_CALL_POLL_MS)
        assertEquals(5_000L, AfterCall.pollDuringCallMs(Prefs.MIN_INTERVAL_S * 1000L))
        assertEquals(5_000L, AfterCall.pollDuringCallMs(5_001L))
        assertEquals(5_000L, AfterCall.pollDuringCallMs(5_000L))
        assertEquals(4_999L, AfterCall.pollDuringCallMs(4_999L))
        assertEquals(5_000L, AfterCall.nextCheckDelayMs(true, true, 30_000L, false))
        assertEquals(30_000L, AfterCall.nextCheckDelayMs(true, true, 30_000L, true))
        assertEquals(4_000L, AfterCall.nextCheckDelayMs(false, true, 30_000L, false))
        assertEquals(30_000L, AfterCall.nextCheckDelayMs(false, false, 30_000L, false))
    }

    @Test
    fun `AfterCall - nel servizio min tra pausa a tempo e chiamata`() {
        // runCheck r. 802–807: con pausa a tempo che scade tra 2 min e chiamata senza listener → 5 s.
        val now = t0
        val snoozeDelay = SnoozePolicy.nextCheckDelayMs(now + 2 * min, false, now, 30_000L, Prefs.MIN_INTERVAL_S * 1000L)
        assertEquals(5_000L, minOf(snoozeDelay, AfterCall.nextCheckDelayMs(true, false, 30_000L, false)))
    }

    // ------------------------------------------------------------------
    // L – FirstNote.who
    // ------------------------------------------------------------------

    @Test
    fun `FirstNote who - 4 combinazioni`() {
        assertEquals("SELF", FirstNote.who(false, false))
        assertEquals("CMD", FirstNote.who(true, false))
        assertEquals("CMD", FirstNote.who(false, true))
        assertEquals("CMD", FirstNote.who(true, true))
    }

    @Test
    fun `FirstNote - musica partita entro 30 s da STILL_STARTING vista dal controllo e CMD una volta sola`() {
        val a = PauseArming()
        a.onStillStartingAfterCommand(t0)
        val connectedAt = t0 - 5 * s
        // Il callback la vede per primo; il controllo successivo non la conta più come CMD.
        assertEquals("CMD", FirstNote.who(false, a.onPlayingSeen(t0 + 12 * s)))
        assertEquals("SELF", FirstNote.who(false, a.onPlayingSeen(t0 + 25 * s)))
        assertEquals(17_000L, FirstNote.elapsedIfDue(connectedAt, t0 + 12 * s, true))
        assertNull(FirstNote.elapsedIfDue(connectedAt, t0 + 12 * s, false))
    }
}

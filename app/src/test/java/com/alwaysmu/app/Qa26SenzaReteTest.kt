package com.alwaysmu.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * QA voce 26 (modalità aereo): casi non coperti da NetworkSenzaReteTest, solo funzioni pure.
 * Il simulatore riproduce il cancello di runCheck e finishAttempt come nel servizio: lettura della
 * rete ad ogni controllo (anche senza callback), blocco, rinnovo, tentativo con apertura se
 * canLaunch, esito scelto dal test.
 */
class Qa26SenzaReteTest {

    private val t0 = 1_000_000L
    private val min = 60_000L

    private class Sim(
        val waits: Boolean = true,
        var backoff: RelaunchBackoff.State = RelaunchBackoff.State(),
    ) {
        var seen = false
        var previous: NetworkState? = null
        var attempts = 0
        var openings = 0
        val openAt = mutableListOf<Long>()
        var attemptEndAt = 0L
        var blockedChecks = 0
        var statusNoNetwork = false

        fun see(net: NetworkState): NetworkTransition {
            val t = NetworkPolicy.onNetworkState(seen, previous, net, RelaunchBackoff.offlineWaitSet(backoff))
            previous = net
            seen = t.seen
            if (t.clear) backoff = RelaunchBackoff.onNetworkOnline(backoff)
            return t
        }

        /** Un controllo periodico; [result] = esito del tentativo se parte (mai PLAYING con OFFLINE). */
        fun check(now: Long, net: NetworkState, result: AttemptResult = AttemptResult.NO_MUSIC) {
            see(net)
            val wait = RelaunchBackoff.offlineWaitSet(backoff)
            if (NetworkPolicy.keepsOfflineWait(waits, net, wait)) backoff = RelaunchBackoff.renewedOfflineWait(backoff, now)
            if (NetworkPolicy.blocksStart(waits, net, wait)) {
                blockedChecks++
                statusNoNetwork = true
                return
            }
            attempts++
            attemptEndAt = now
            var launches = 0
            if (RelaunchBackoff.canLaunch(backoff, now)) {
                backoff = RelaunchBackoff.onLaunch(backoff, now)
                openings++
                openAt += now
                launches++
            }
            val offlineFailure = NetworkPolicy.isOfflineFailure(NetworkPolicy.endsWithoutMusic(result), waits, net)
            if (offlineFailure) {
                backoff = RelaunchBackoff.onOfflineFailure(backoff, now)
                statusNoNetwork = true
            } else {
                backoff = RelaunchBackoff.onAttemptFinished(backoff, result, launches).state
                statusNoNetwork = false
            }
        }
    }

    @Test
    fun `tre ore di modalita aereo un solo tentativo e una sola apertura`() {
        val s = Sim()
        var t = t0
        while (t <= t0 + 180 * min) { s.check(t, NetworkState.OFFLINE); t += 30_000L }
        assertEquals(1, s.attempts)
        assertEquals(1, s.openings)
        assertTrue(s.statusNoNetwork)
        assertEquals(0, s.backoff.consecutiveFailures)
        assertFalse(s.backoff.noticeSent)
        // Attesa sempre viva (rinnovata) all'ultimo controllo.
        assertTrue(RelaunchBackoff.offlineRemainingMs(s.backoff, t0 + 180 * min) > 0L)
    }

    @Test
    fun `controlli ogni 5 minuti con scadenza tra due controlli la rete assente non riapre`() {
        val s = Sim()
        var t = t0
        // Cadenza lunga: la scadenza dei 30 min cade sempre tra due controlli.
        while (t <= t0 + 120 * min) { s.check(t, NetworkState.OFFLINE); t += 7 * min }
        assertEquals(1, s.openings)
        assertEquals(1, s.attempts)
    }

    @Test
    fun `il ritorno della rete senza callback viene letto dal controllo e toglie l attesa`() {
        val s = Sim()
        s.check(t0, NetworkState.OFFLINE)
        s.check(t0 + 10 * min, NetworkState.OFFLINE)
        assertTrue(RelaunchBackoff.offlineWaitSet(s.backoff))
        // Nessun callback ONLINE: basta il controllo successivo.
        s.check(t0 + 11 * min, NetworkState.ONLINE, AttemptResult.PLAYING)
        assertEquals(RelaunchBackoff.State(), s.backoff)
        assertEquals(2, s.attempts)
    }

    @Test
    fun `rete che va e viene entro 5 minuti non riapre l app a ogni ritorno`() {
        val s = Sim()
        s.check(t0, NetworkState.OFFLINE)
        // ONLINE ma l'app non parte, poi di nuovo offline: tutto entro 5 min dall'apertura.
        s.check(t0 + 30_000L, NetworkState.ONLINE, AttemptResult.NO_MUSIC)
        s.check(t0 + 60_000L, NetworkState.OFFLINE)
        s.check(t0 + 90_000L, NetworkState.ONLINE, AttemptResult.NO_MUSIC)
        assertEquals(1, s.openings)
    }

    @Test
    fun `rete tornata ma app che non parte segue il backoff della voce 20 e non l attesa per la rete`() {
        val s = Sim()
        s.check(t0, NetworkState.OFFLINE)
        s.check(t0 + 6 * min, NetworkState.ONLINE, AttemptResult.NO_MUSIC)
        assertEquals(0L, s.backoff.offlineUntilMs)
        assertEquals(1, s.backoff.consecutiveFailures)
        assertEquals(2, s.openings)
        assertFalse(s.statusNoNetwork)
    }

    @Test
    fun `due serie di modalita aereo dopo musica ripartita fanno un tentativo ciascuna`() {
        val s = Sim()
        s.check(t0, NetworkState.OFFLINE)
        s.check(t0 + 10 * min, NetworkState.ONLINE, AttemptResult.PLAYING)
        assertEquals(RelaunchBackoff.State(), s.backoff)
        // Seconda serie: dopo la musica ripartita il backoff e' azzerato, quindi di nuovo un
        // tentativo con apertura, poi attesa.
        var t = t0 + 20 * min
        while (t <= t0 + 80 * min) { s.check(t, NetworkState.OFFLINE); t += 30_000L }
        assertEquals(3, s.attempts)
        assertEquals(3, s.openings)
    }

    @Test
    fun `fallimenti precedenti restano intatti con il fallimento senza rete`() {
        val before = RelaunchBackoff.State(consecutiveFailures = 3, lastAttemptAtMs = t0 - 40 * min, noticeSent = false)
        val s = Sim(backoff = before)
        s.check(t0, NetworkState.OFFLINE)
        assertEquals(3, s.backoff.consecutiveFailures)
        assertFalse(s.backoff.noticeSent)
        assertEquals(1, s.openings)
        assertTrue(s.statusNoNetwork)
    }

    @Test
    fun `con quattro fallimenti il fallimento senza rete non arriva mai alla notifica`() {
        val s = Sim(backoff = RelaunchBackoff.State(consecutiveFailures = 4, lastAttemptAtMs = t0 - 60 * min))
        var t = t0
        while (t <= t0 + 90 * min) { s.check(t, NetworkState.OFFLINE); t += 30_000L }
        assertEquals(4, s.backoff.consecutiveFailures)
        assertFalse(s.backoff.noticeSent)
    }

    @Test
    fun `cuffie ricollegate in aereo azzerano e permettono un nuovo tentativo con apertura poi attesa`() {
        val s = Sim()
        var t = t0
        while (t <= t0 + 10 * min) { s.check(t, NetworkState.OFFLINE); t += 30_000L }
        s.backoff = RelaunchBackoff.onConnection()
        t = t0 + 11 * min
        while (t <= t0 + 70 * min) { s.check(t, NetworkState.OFFLINE); t += 30_000L }
        assertEquals(2, s.attempts)
        assertEquals(2, s.openings)
        assertEquals(0, s.backoff.consecutiveFailures)
    }

    @Test
    fun `orologio tornato indietro con rete assente non sblocca nessuna apertura`() {
        val s = Sim()
        // Ora reale (epoch): con valori piccoli la fine tornerebbe negativa.
        val base = 1_760_000_000_000L
        s.check(base, NetworkState.OFFLINE)
        // Orologio indietro di 2 ore: la scadenza e' oltre i 30 min da adesso.
        val back = base - 120 * min
        s.check(back, NetworkState.OFFLINE)
        assertEquals(1, s.attempts)
        assertEquals(1, s.openings)
        assertFalse(RelaunchBackoff.canLaunch(s.backoff, back))
        // E anche un UNKNOWN subito dopo non riapre.
        s.check(back + 30_000L, NetworkState.UNKNOWN)
        assertFalse(RelaunchBackoff.canLaunch(s.backoff, back + 30_000L))
        assertEquals(1, s.openings)
    }

    @Test
    fun `orologio avanzato oltre la scadenza con rete assente rinnova e non riapre`() {
        val s = Sim()
        s.check(t0, NetworkState.OFFLINE)
        s.check(t0 + 5 * 60 * min, NetworkState.OFFLINE)
        assertEquals(1, s.openings)
        assertEquals(1, s.attempts)
        assertEquals(t0 + 5 * 60 * min + RelaunchBackoff.OFFLINE_WAIT_MS, s.backoff.offlineUntilMs)
    }

    @Test
    fun `con l attesa messa un UNKNOWN subito dopo l assenza solo PLAY mai apertura`() {
        val s = Sim()
        s.check(t0, NetworkState.OFFLINE)
        var t = t0 + 30_000L
        while (t <= t0 + 20 * min) { s.check(t, NetworkState.UNKNOWN); t += 30_000L }
        assertEquals(1, s.openings)
        // UNKNOWN non e' un fallimento senza rete: l'attesa non viene toccata.
        assertEquals(t0 + RelaunchBackoff.OFFLINE_WAIT_MS, s.backoff.offlineUntilMs)
    }

    @Test
    fun `STILL_STARTING offline mette l attesa e non riapre ogni 5 minuti`() {
        assertTrue(NetworkPolicy.endsWithoutMusic(AttemptResult.NO_MUSIC))
        assertTrue(NetworkPolicy.endsWithoutMusic(AttemptResult.STILL_STARTING))
        assertFalse(NetworkPolicy.endsWithoutMusic(AttemptResult.PLAYING))
        assertFalse(NetworkPolicy.endsWithoutMusic(AttemptResult.CANCELLED))
        val s = Sim()
        var t = t0
        while (t <= t0 + 29 * min) { s.check(t, NetworkState.OFFLINE, AttemptResult.STILL_STARTING); t += 30_000L }
        assertEquals(1, s.attempts)
        assertEquals(1, s.openings)
        assertEquals(t0 + RelaunchBackoff.OFFLINE_WAIT_MS, s.backoff.offlineUntilMs)
        assertEquals(0, s.backoff.consecutiveFailures)
    }

    @Test
    fun `limite dichiarato CANCELLED offline non mette l attesa voce 41 prevale`() {
        assertFalse(NetworkPolicy.isOfflineFailure(NetworkPolicy.endsWithoutMusic(AttemptResult.CANCELLED), true, NetworkState.OFFLINE))
        val s = Sim()
        var t = t0
        while (t <= t0 + 16 * min) { s.check(t, NetworkState.OFFLINE, AttemptResult.CANCELLED); t += 30_000L }
        assertEquals(0L, s.backoff.offlineUntilMs)
        assertTrue(s.openings > 1)
    }

    @Test
    fun `UNKNOWN dopo la scadenza non rinnova l attesa un apertura poi backoff della voce 20`() {
        val s = Sim()
        var t = t0
        while (t < t0 + 30 * min) { s.check(t, NetworkState.OFFLINE); t += 30_000L }
        assertEquals(1, s.openings)
        // Limite raro dichiarato: UNKNOWN al primo controllo dopo la scadenza fa un tentativo con apertura.
        s.check(t0 + 30 * min, NetworkState.UNKNOWN)
        assertEquals(2, s.openings)
        assertEquals(t0 + 30 * min, s.backoff.offlineUntilMs)
        assertEquals(1, s.backoff.consecutiveFailures)
        // Poi solo PLAY per 4 minuti: nessuna nuova apertura.
        t = t0 + 31 * min
        while (t <= t0 + 34 * min) { s.check(t, NetworkState.UNKNOWN); t += 30_000L }
        assertEquals(2, s.openings)
    }

    @Test
    fun `app con contenuti scaricati offline mai bloccata e mai attesa per la rete`() {
        val s = Sim(waits = false)
        var t = t0
        while (t <= t0 + 20 * min) { s.check(t, NetworkState.OFFLINE); t += 30_000L }
        assertEquals(0, s.blockedChecks)
        assertEquals(0L, s.backoff.offlineUntilMs)
        assertFalse(s.statusNoNetwork)
        // Backoff della voce 20: aperture distanziate di almeno 5 minuti.
        assertTrue(s.openings in 2..4)
    }

    @Test
    fun `captive portal e rete non validata non sono assenza e non mettono l attesa`() {
        assertEquals(NetworkState.UNKNOWN, NetworkPolicy.classify(true, true, false, true))
        assertEquals(NetworkState.UNKNOWN, NetworkPolicy.classify(true, true, false, false))
        val s = Sim()
        var t = t0
        while (t <= t0 + 10 * min) { s.check(t, NetworkState.UNKNOWN); t += 30_000L }
        assertEquals(0L, s.backoff.offlineUntilMs)
        assertEquals(0, s.blockedChecks)
    }

    @Test
    fun `modalita aereo senza rete attiva e' OFFLINE anche con capacita non leggibili`() {
        assertEquals(NetworkState.OFFLINE, NetworkPolicy.classify(false, null, null, null))
    }

    @Test
    fun `offlineUntilMs negativo o zero non conta come attesa`() {
        assertFalse(RelaunchBackoff.offlineWaitSet(RelaunchBackoff.State(offlineUntilMs = 0L)))
        assertFalse(RelaunchBackoff.offlineWaitSet(RelaunchBackoff.State(offlineUntilMs = -5L)))
        assertEquals(RelaunchBackoff.State(), RelaunchBackoff.renewedOfflineWait(RelaunchBackoff.State(), t0))
    }

    @Test
    fun `il rinnovo non tocca contatore ultima apertura e notifica`() {
        val st = RelaunchBackoff.State(2, t0 - min, true, t0 - 1L)
        val r = RelaunchBackoff.renewedOfflineWait(st, t0)
        assertEquals(st.copy(offlineUntilMs = t0 + RelaunchBackoff.OFFLINE_WAIT_MS), r)
    }

    @Test
    fun `UNKNOWN per ore dopo l attesa la lascia scadere e segue il backoff della voce 20`() {
        // Wi-Fi mai validato: l'attesa per la rete scade al massimo 30 min dopo l'ultimo OFFLINE visto.
        val base = 1_760_000_000_000L
        val s = Sim()
        s.check(base, NetworkState.OFFLINE)
        var t = base + 30_000L
        while (t <= base + 6 * 60 * min) { s.check(t, NetworkState.UNKNOWN); t += 30_000L }
        assertEquals(base + RelaunchBackoff.OFFLINE_WAIT_MS, s.backoff.offlineUntilMs)
        assertEquals(0L, RelaunchBackoff.offlineRemainingMs(s.backoff, base + 6 * 60 * min))
        assertTrue("aperture ${s.openAt}", s.openings >= 2)
        assertTrue("prima riapertura dopo la scadenza", s.openAt[1] >= base + RelaunchBackoff.OFFLINE_WAIT_MS)
        for (i in 1 until s.openAt.size) assertTrue(s.openAt[i] - s.openAt[i - 1] >= RelaunchBackoff.MIN_GAP_MS)
        // Non conta come fallimento senza rete: contatore del backoff che cresce.
        assertTrue(s.backoff.consecutiveFailures >= 1)
        // Una connessione vera toglie comunque tutto.
        val u = Sim()
        u.check(base, NetworkState.OFFLINE)
        u.backoff = RelaunchBackoff.onConnection()
        u.check(base + min, NetworkState.OFFLINE)
        assertEquals(2, u.openings)
    }

    @Test
    fun `senza attesa messa UNKNOWN non rinnova niente`() {
        val s = Sim()
        var t = t0
        while (t <= t0 + 60 * min) { s.check(t, NetworkState.UNKNOWN); t += 30_000L }
        assertEquals(0L, s.backoff.offlineUntilMs)
    }

    @Test
    fun `keepsOfflineWait matrice`() {
        for (w in listOf(false, true)) for (st in NetworkState.entries + listOf<NetworkState?>(null)) for (a in listOf(false, true)) {
            val exp = w && a && st == NetworkState.OFFLINE
            assertEquals("$w $st $a", exp, NetworkPolicy.keepsOfflineWait(w, st, a))
        }
    }

    @Test
    fun `endsWithoutMusic solo NO_MUSIC e STILL_STARTING`() {
        for (r in AttemptResult.entries) {
            assertEquals(r.name, r == AttemptResult.NO_MUSIC || r == AttemptResult.STILL_STARTING, NetworkPolicy.endsWithoutMusic(r))
        }
    }

    @Test
    fun `musica scaricata senza casella in caricamento offline poi suona azzera l attesa e il blocco`() {
        val s = Sim()
        s.check(t0, NetworkState.OFFLINE, AttemptResult.STILL_STARTING)
        assertTrue(RelaunchBackoff.offlineWaitSet(s.backoff))
        // La musica scaricata parte da sola: l'app scelta suona, azzeramento totale.
        if (RelaunchBackoff.resetsOnMusicSeen("a", "a")) s.backoff = RelaunchBackoff.onConnection()
        assertEquals(RelaunchBackoff.State(), s.backoff)
        assertEquals(1, s.openings)
    }

    @Test
    fun `app con contenuti scaricati e STILL_STARTING offline non mette mai l attesa`() {
        val s = Sim(waits = false)
        var t = t0
        while (t <= t0 + 20 * min) { s.check(t, NetworkState.OFFLINE, AttemptResult.STILL_STARTING); t += 30_000L }
        assertEquals(0L, s.backoff.offlineUntilMs)
        assertEquals(0, s.blockedChecks)
        assertEquals(5, s.openings) // una ogni 5 minuti (MIN_GAP), nessun blocco
    }

    @Test
    fun `STILL_STARTING con rete UNKNOWN non e un fallimento senza rete`() {
        val s = Sim()
        s.check(t0, NetworkState.UNKNOWN, AttemptResult.STILL_STARTING)
        assertEquals(0L, s.backoff.offlineUntilMs)
        assertEquals(0, s.backoff.consecutiveFailures)
    }

    @Test
    fun `musicClearsOfflineWait matrice`() {
        val dopo = listOf(null, -1L, 0L, 15_000L, NetworkPolicy.LATE_START_MS, NetworkPolicy.LATE_START_MS + 1, 10 * min, 3 * 60 * min)
        for (wait in listOf(false, true)) for (music in listOf(false, true)) for (call in listOf(false, true))
            for (pkg in listOf(null, "", "sel", "altra")) for (ms in dopo) {
                val late = ms != null && ms in 0..NetworkPolicy.LATE_START_MS
                val exp = wait && music && !call && (pkg == "sel" || (pkg.isNullOrBlank() && late))
                assertEquals("$wait $music $call $pkg $ms", exp, NetworkPolicy.musicClearsOfflineWait(wait, music, call, pkg, "sel", ms))
            }
        assertTrue(NetworkPolicy.musicClearsOfflineWait(true, true, false, null, null, 15_000L))
        assertFalse(NetworkPolicy.musicClearsOfflineWait(true, true, false, "altra", null, 15_000L))
    }

    @Test
    fun `un video senza pacchetto 10 minuti dopo il tentativo non toglie l attesa`() {
        assertFalse(NetworkPolicy.musicClearsOfflineWait(true, true, false, null, "sel", 10 * min))
        assertFalse(NetworkPolicy.musicClearsOfflineWait(true, true, false, "", "sel", NetworkPolicy.LATE_START_MS + 1))
    }

    @Test
    fun `musica scaricata che parte 15 secondi dopo STILL_STARTING toglie l attesa e l app scelta la toglie anche dopo ore`() {
        assertTrue(NetworkPolicy.musicClearsOfflineWait(true, true, false, null, "sel", 15_000L))
        assertTrue(NetworkPolicy.musicClearsOfflineWait(true, true, false, "sel", "sel", 3 * 60 * min))
        assertTrue(NetworkPolicy.musicClearsOfflineWait(true, true, false, "sel", "sel", null))
    }

    @Test
    fun `musica scaricata partita in ritardo toglie solo l attesa e il blocco non resta`() {
        val s = Sim()
        s.check(t0, NetworkState.OFFLINE, AttemptResult.STILL_STARTING)
        val before = s.backoff
        assertTrue(RelaunchBackoff.offlineWaitSet(before))
        if (NetworkPolicy.musicClearsOfflineWait(RelaunchBackoff.offlineWaitSet(s.backoff), true, false, null, "sel", 15_000L)) {
            s.backoff = RelaunchBackoff.onNetworkOnline(s.backoff)
        }
        assertEquals(before.copy(offlineUntilMs = 0L), s.backoff)
        // La musica si ferma con la rete ancora assente: nessun blocco, nessuna apertura prima dei 5 minuti.
        s.check(t0 + 2 * min, NetworkState.OFFLINE)
        assertEquals(2, s.attempts)
        assertEquals(1, s.openings)
        assertEquals(0, s.blockedChecks)
    }

    /** Aereo con episodi di audio locale (a minuto di inizio, durata 1 min): ognuno vede [pkg] che suona. */
    private fun airplaneWithLocalAudio(pkg: String?, episodes: List<Long>, inCall: Boolean = false, lengthMin: Long = 50): Sim {
        val s = Sim()
        var t = t0
        while (t <= t0 + lengthMin * min) {
            val inEpisode = episodes.any { t >= t0 + it * min && t < t0 + (it + 1) * min }
            if (inEpisode) {
                // Come clearRelaunchBackoffIfSelectedPlays: musica vista suonare, il controllo non avvia.
                val since = if (s.attemptEndAt > 0L) t - s.attemptEndAt else null
                if (NetworkPolicy.musicClearsOfflineWait(RelaunchBackoff.offlineWaitSet(s.backoff), true, inCall, pkg, "sel", since)) {
                    s.backoff = RelaunchBackoff.onNetworkOnline(s.backoff)
                }
            } else {
                s.check(t, NetworkState.OFFLINE)
            }
            t += 30_000L
        }
        return s
    }

    @Test
    fun `standard audio locale non musicale pkg null in aereo oltre 30 secondi non da aperture in piu`() {
        val s = airplaneWithLocalAudio(null, listOf(10L, 25L, 40L))
        assertEquals(1, s.openings)
        assertTrue(RelaunchBackoff.offlineWaitSet(s.backoff))
    }

    @Test
    fun `limite residuo audio estraneo entro 30 secondi dal tentativo al massimo un apertura in piu`() {
        val s = Sim()
        s.check(t0, NetworkState.OFFLINE)
        val since = 10_000L
        if (NetworkPolicy.musicClearsOfflineWait(RelaunchBackoff.offlineWaitSet(s.backoff), true, false, null, "sel", since)) {
            s.backoff = RelaunchBackoff.onNetworkOnline(s.backoff)
        }
        var t = t0 + 30_000L
        while (t <= t0 + 50 * min) { s.check(t, NetworkState.OFFLINE); t += 30_000L }
        assertTrue("aperture ${s.openings}", s.openings in 1..2)
    }

    @Test
    fun `audio locale entro 5 minuti dall apertura non porta a una seconda apertura`() {
        val s = airplaneWithLocalAudio(null, listOf(2L), lengthMin = 4)
        assertEquals(1, s.openings)
    }

    @Test
    fun `completa con un altra app che suona o in chiamata l attesa non si toglie`() {
        assertEquals(1, airplaneWithLocalAudio("altra", listOf(10L, 25L, 40L)).openings)
        assertEquals(1, airplaneWithLocalAudio(null, listOf(10L, 25L, 40L), inCall = true).openings)
    }

    @Test
    fun `audio locale in aereo con app che aspetta la rete e con contenuti scaricati non cambia l ultima apertura`() {
        val s = Sim()
        s.check(t0, NetworkState.OFFLINE)
        val last = s.backoff.lastAttemptAtMs
        s.backoff = RelaunchBackoff.onNetworkOnline(s.backoff)
        assertEquals(last, s.backoff.lastAttemptAtMs)
        assertFalse(RelaunchBackoff.canLaunch(s.backoff, t0 + 4 * min))
        assertTrue(RelaunchBackoff.canLaunch(s.backoff, t0 + 5 * min))
    }

    @Test
    fun `confini di LATE_START_MS senza pacchetto e con app scelta`() {
        fun clears(pkg: String?, since: Long?) = NetworkPolicy.musicClearsOfflineWait(true, true, false, pkg, "sel", since)
        assertTrue(clears(null, 0L))
        assertTrue(clears(null, NetworkPolicy.LATE_START_MS))
        assertFalse(clears(null, NetworkPolicy.LATE_START_MS + 1))
        assertFalse(clears(null, -1L))
        assertFalse(clears(null, null))
        assertFalse(clears("", null))
        // App scelta riconosciuta: nessun limite di tempo, anche senza tentativo.
        assertTrue(clears("sel", null))
        assertTrue(clears("sel", 3 * 60 * 60_000L))
        assertFalse(clears("altra", 5_000L))
        // Senza attesa o senza musica o in chiamata mai.
        assertFalse(NetworkPolicy.musicClearsOfflineWait(false, true, false, null, "sel", 1_000L))
        assertFalse(NetworkPolicy.musicClearsOfflineWait(true, false, false, null, "sel", 1_000L))
        assertFalse(NetworkPolicy.musicClearsOfflineWait(true, true, true, null, "sel", 1_000L))
    }
}

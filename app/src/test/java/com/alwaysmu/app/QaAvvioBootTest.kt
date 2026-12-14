package com.alwaysmu.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.time.ZoneId
import kotlin.random.Random

/**
 * QA indipendente del Piano N° 37 (passo 1 del gruppo E): attesa di 12 s dopo il boot e nessun avvio
 * per un intervallo dopo un aggiornamento. Funzioni pure ai bordi, proprietà su sequenze casuali,
 * combinazione con [ConnectGrace] attraverso un modello del ciclo di controllo di MusicWatchdogService
 * (onCreate → onStartCommand → runCheck) e formati della riga HOLD del registro.
 *
 * QA08, QA12, QA13 e QA24 erano guasti trovati dal QA, ora corretti: restano come test di regressione.
 * Il modello segue le due fini separate (boot / aggiornamento), la connessione che toglie l'attesa
 * dell'aggiornamento solo alle condizioni delle pause (G5) e l'attesa dell'aggiornamento riletta da un
 * servizio ricreato (G6).
 */
class QaAvvioBootTest {

    private val t0 = 40_000L
    private val s = 1_000L
    private val min = 60_000L
    private val hour = 3_600_000L
    private val boot = 12_000L
    private val reasons = StartReason.entries

    // ------------------------------------------------------------------
    // Modello del servizio (stesso ordine di MusicWatchdogService)
    // ------------------------------------------------------------------

    private data class Run(val startAt: Long?, val checks: Int, val dropped: Int)

    /**
     * onCreate a [t0]: con [startupGraceMs] non nullo c'è un'uscita esterna entro 5 min dal boot
     * (startupConnect → openConnectGrace, che posta un controllo). onStartCommand a t0+[delta] con
     * [reason] (le connessioni vere in [connects]: ora → finestra). I post girano dopo [latency] ms.
     * [restored]: attesa riletta in onCreate (fine dell'aggiornamento salvata da un servizio precedente).
     * [deviceEnabled]: profilo del dispositivo che si collega; disattivato, la connessione apre la
     * finestra ma non toglie né le pause né l'attesa dell'aggiornamento (DeviceProfiles.connectEndsSnooze).
     * Musica sempre ferma, uscita ammessa, nessuna pausa né chiamata. Ritorna il primo startPlayback.
     */
    private fun simulate(
        reason: StartReason,
        intervalMs: Long,
        startupGraceMs: Long? = null,
        delta: Long = 5L,
        latency: Long = 2L,
        connects: List<Pair<Long, Long>> = emptyList(),
        extraStarts: List<Pair<Long, StartReason>> = emptyList(),
        horizon: Long = 3 * hour,
        restored: StartupHold = StartupHold(),
        deviceEnabled: Boolean = true,
    ): Run {
        var hold = restored
        var seen = false
        var connectedAt = 0L
        var graceMs = 0L
        var next: Long? = null
        var checks = 0
        var dropped = 0
        // Eventi esterni: 0 = onCreate, 1 = onStartCommand, 2 = connessione vera, 3 = altri avvii.
        data class Ev(val at: Long, val kind: Int, val grace: Long = 0L, val r: StartReason = reason)
        val events = (
            listOf(Ev(t0, 0), Ev(t0 + delta, 1)) +
                connects.map { Ev(it.first, 2, it.second) } +
                extraStarts.map { Ev(it.first, 3, r = it.second) }
            ).sortedWith(compareBy({ it.at }, { it.kind })).toMutableList()
        while (true) {
            val ev = events.firstOrNull()
            val n = next
            if (ev == null && n == null) return Run(null, checks, dropped)
            // A pari ora prima l'evento (rimuove e riposta il controllo).
            if (ev != null && (n == null || ev.at <= n)) {
                events.removeAt(0)
                val now = ev.at
                when (ev.kind) {
                    0 -> if (startupGraceMs != null && ConnectGrace.startupConnect(true, now)) {
                        connectedAt = now
                        graceMs = startupGraceMs
                        next = now + latency
                    }
                    1, 3 -> {
                        hold = StartupHold.onStart(hold, ev.r, now, intervalMs)
                        seen = true
                        next = now + latency
                    }
                    2 -> {
                        // Come onOutputConnected: solo se la connessione toglie anche le pause.
                        if (DeviceProfiles.connectEndsSnooze(ConnectGrace.endsSnooze(AddedOutput.CONNECT), deviceEnabled)) {
                            hold = StartupHold.onConnect(hold)
                        }
                        connectedAt = now
                        graceMs = ev.grace
                        next = now + latency
                    }
                }
                continue
            }
            val now = n!!
            if (now > t0 + horizon) return Run(null, checks, dropped)
            next = null
            checks++
            if (!seen) {
                dropped++
                continue
            }
            val graceLeft = ConnectGrace.remainingMs(connectedAt, now, graceMs)
            if (graceLeft > 0L) {
                next = now + graceLeft
                continue
            }
            val planned = intervalMs
            next = now + planned
            if (ConnectGrace.shouldAct(connectedAt, now, graceMs, musicPlaying = false)) {
                val left = StartupHold.remainingMs(hold, now)
                when (StartGate.block(left, 0L, false)) {
                    StartBlock.STARTUP -> next = now + StartGate.recheckDelayMs(planned, left)
                    else -> return Run(now, checks, dropped)
                }
            }
        }
    }

    private fun assertWithin(msg: String, lo: Long, hi: Long, v: Long?) {
        assertNotNull("$msg: nessun avvio", v)
        assertTrue("$msg: avvio a ${v!! - t0} ms, atteso tra ${lo - t0} e ${hi - t0}", v in lo..hi)
    }

    private fun text(detail: String, value: Long) = EventLogFormat.text(LogEvent(0L, LogType.HOLD, "", detail, value))

    // ------------------------------------------------------------------
    // StartReason
    // ------------------------------------------------------------------

    @Test
    fun `QA01 intent nullo e sempre RESTART qualunque extra`() {
        val raws = listOf(null, "", "boot", "update", "user", "restart", "BOOT", " boot", "x".repeat(10_000), "boot\u0000")
        for (raw in raws) assertEquals("raw=$raw", StartReason.RESTART, StartReason.parse(raw, intentPresent = false))
    }

    @Test
    fun `QA02 codici quasi uguali non diventano BOOT o UPDATE`() {
        val near = listOf("BOOT", "Boot", " boot", "boot ", "boot\n", "\tupdate", "UPDATE", "upd", "bootupdate", "boot|", "0", "null")
        for (raw in near) assertEquals("raw=<$raw>", StartReason.USER, StartReason.parse(raw, intentPresent = true))
        // Solo un intent dell'app può portare "restart": lascia l'attesa com'è (nessun guasto, comportamento annotato).
        assertEquals(StartReason.RESTART, StartReason.parse("restart", intentPresent = true))
    }

    @Test
    fun `QA03 broadcast solo con i due letterali esatti e mai USER o RESTART`() {
        val others = listOf(
            "android.intent.action.QUICKBOOT_POWERON", "com.htc.intent.action.QUICKBOOT_POWERON",
            "android.intent.action.LOCKED_BOOT_COMPLETED", "android.intent.action.REBOOT",
            "android.intent.action.PACKAGE_REPLACED", "android.intent.action.MY_PACKAGE_UNSUSPENDED",
            "android.intent.action.boot_completed", " android.intent.action.BOOT_COMPLETED",
            "android.intent.action.BOOT_COMPLETED ", "BOOT_COMPLETED", "MY_PACKAGE_REPLACED",
            "com.alwaysmu.app.CHECK_NOW", "boot", "update",
        )
        for (a in others) assertNull("azione $a", StartReason.forBroadcast(a))
        val r = Random(37)
        repeat(2_000) {
            val a = buildString { repeat(r.nextInt(60)) { append("abcdefghijklmnopqrstuvwxyz._ABCDEFGHIJKLMNOPQRSTUVWXYZ"[r.nextInt(54)]) } }
            val got = StartReason.forBroadcast(a)
            assertTrue("azione $a → $got", got == null || got == StartReason.BOOT || got == StartReason.UPDATE)
        }
    }

    // ------------------------------------------------------------------
    // StartupHold: valori ai bordi e orologi strani
    // ------------------------------------------------------------------

    private fun randomHold(r: Random): StartupHold = when (r.nextInt(5)) {
        0 -> StartupHold()
        1 -> StartupHold(bootUntilMs = r.nextLong(1, 10 * hour))
        2 -> StartupHold(updateUntilMs = r.nextLong(1, 10 * hour))
        3 -> StartupHold(r.nextLong(1, 10 * hour), r.nextLong(1, 10 * hour))
        else -> StartupHold(r.nextLong(-hour, 10 * hour), r.nextLong(-hour, 10 * hour))
    }

    @Test
    fun `QA04 USER azzera e RESTART non cambia da qualsiasi stato e ora`() {
        val r = Random(4)
        repeat(5_000) {
            val h = randomHold(r)
            val now = r.nextLong(0, 10 * hour)
            val interval = r.nextLong(-hour, 2 * hour)
            assertEquals(StartupHold(), StartupHold.onStart(h, StartReason.USER, now, interval))
            assertEquals(h, StartupHold.onStart(h, StartReason.RESTART, now, interval))
        }
    }

    @Test
    fun `QA05 BOOT e UPDATE non accorciano mai e coprono ora piu durata`() {
        val r = Random(5)
        repeat(5_000) {
            val h = randomHold(r)
            val now = r.nextLong(0, 10 * hour)
            val intervalS = r.nextInt(Prefs.MIN_INTERVAL_S, Prefs.MAX_INTERVAL_S + 1)
            for (reason in listOf(StartReason.BOOT, StartReason.UPDATE)) {
                val dur = if (reason == StartReason.BOOT) boot else intervalS * 1000L
                val out = StartupHold.onStart(h, reason, now, intervalS * 1000L)
                assertTrue("non accorcia", out.untilMs >= h.untilMs)
                assertTrue("copre ora+durata", out.untilMs >= now + dur)
                assertEquals("fine = max", maxOf(h.untilMs, now + dur), out.untilMs)
                // Cambia solo la fine del motivo arrivato, al massimo tra la vecchia e ora+durata.
                if (reason == StartReason.BOOT) {
                    assertEquals(StartupHold(maxOf(h.bootUntilMs, now + dur), h.updateUntilMs), out)
                } else {
                    assertEquals(StartupHold(h.bootUntilMs, maxOf(h.updateUntilMs, now + dur)), out)
                }
                assertTrue(StartupHold.remainingFor(out, reason, now) >= dur)
                // Il motivo è quello della fine più lontana (a pari fine l'aggiornamento).
                val expected = if (out.updateUntilMs >= out.bootUntilMs) StartReason.UPDATE else StartReason.BOOT
                assertEquals(expected, out.reason)
                assertTrue(StartupHold.remainingMs(out, now) >= dur)
            }
        }
    }

    @Test
    fun `QA06 intervallo 0 o negativo nessuna attesa e il boot resta di 12 s`() {
        for (interval in listOf(0L, -1L, -30_000L, Long.MIN_VALUE)) {
            val u = StartupHold.onStart(StartupHold(), StartReason.UPDATE, t0, interval)
            assertEquals("interval=$interval", 0L, StartupHold.remainingMs(u, t0))
            assertEquals(0L, StartupHold.remainingMs(u, t0 + 1))
            // Un BOOT subito dopo dà comunque 12 s.
            val b = StartupHold.onStart(u, StartReason.BOOT, t0, interval)
            assertEquals(StartReason.BOOT, b.reason)
            assertEquals(boot, StartupHold.remainingMs(b, t0))
        }
        // Ora zero (servizio avviato nel primo millisecondo dopo il boot): attesa piena.
        val z = StartupHold.onStart(StartupHold(), StartReason.BOOT, 0L, 30_000L)
        assertEquals(boot, StartupHold.remainingMs(z, 0L))
        val zu = StartupHold.onStart(StartupHold(), StartReason.UPDATE, 0L, 30_000L)
        assertEquals(30_000L, StartupHold.remainingMs(zu, 0L))
    }

    @Test
    fun `QA07 intervalli massimi del Prefs senza traboccamenti`() {
        val maxMs = Prefs.MAX_INTERVAL_S * 1000L
        val u = StartupHold.onStart(StartupHold(), StartReason.UPDATE, 30L * 24 * hour, maxMs)
        assertEquals(maxMs, StartupHold.remainingMs(u, 30L * 24 * hour))
        // Anche con Int.MAX secondi (preferenza fuori dai limiti letta grezza) il conto è giusto.
        val big = Int.MAX_VALUE * 1000L
        val ub = StartupHold.onStart(StartupHold(), StartReason.UPDATE, t0, big)
        assertEquals(big, StartupHold.remainingMs(ub, t0))
    }

    /**
     * Regressione (G3, oggi non raggiungibile: intervallo ≤ 3600 s) – onStart sommava ora + durata senza
     * protezione: con un intervallo enorme o un orologio al limite la somma traboccava e l'attesa spariva.
     * Ora le somme si fermano a Long.MAX_VALUE.
     */
    @Test
    fun `QA08 intervallo enorme o orologio al limite non annullano l'attesa`() {
        val u = StartupHold.onStart(StartupHold(), StartReason.UPDATE, t0, Long.MAX_VALUE)
        assertTrue("UPDATE con intervallo Long.MAX: resta ${StartupHold.remainingMs(u, t0)} ms", StartupHold.remainingMs(u, t0) > 0L)
        val late = Long.MAX_VALUE - 5_000L
        val b = StartupHold.onStart(StartupHold(), StartReason.BOOT, late, 30_000L)
        assertTrue("BOOT con orologio al limite: resta ${StartupHold.remainingMs(b, late)} ms", StartupHold.remainingMs(b, late) > 0L)
    }

    @Test
    fun `QA09 remainingMs mai negativa, non cresce col tempo, zero esattamente alla fine`() {
        val r = Random(9)
        repeat(3_000) {
            val h = randomHold(r)
            var now = r.nextLong(0, 10 * hour)
            var prev = StartupHold.remainingMs(h, now)
            assertTrue(prev >= 0L)
            repeat(20) {
                now += r.nextLong(0, 5 * min)
                val left = StartupHold.remainingMs(h, now)
                assertTrue("mai negativa", left >= 0L)
                assertTrue("non cresce: $prev → $left", left <= prev)
                prev = left
            }
            if (h.untilMs > 0L) {
                assertEquals(0L, StartupHold.remainingMs(h, h.untilMs))
                if (h.untilMs > 1L) assertEquals(1L, StartupHold.remainingMs(h, h.untilMs - 1))
            }
        }
    }

    @Test
    fun `QA10 orologio indietro l'attesa non si accorcia ne sparisce`() {
        // elapsedRealtime è monotono, ma se un'ora più vecchia arrivasse l'attesa non deve finire prima.
        val h = StartupHold.onStart(StartupHold(), StartReason.BOOT, t0, 30_000L)
        for (back in listOf(1L, 1_000L, 39_999L)) {
            val left = StartupHold.remainingMs(h, t0 - back)
            assertTrue("indietro di $back: $left", left >= boot)
        }
        // Ora 0 o negativa con attesa in corso: mai 0.
        assertTrue(StartupHold.remainingMs(h, 0L) > 0L)
        assertTrue(StartupHold.remainingMs(h, -5L) > 0L)
    }

    @Test
    fun `QA11 onConnect toglie solo UPDATE ed e idempotente`() {
        val r = Random(11)
        repeat(5_000) {
            val h = randomHold(r)
            val c = StartupHold.onConnect(h)
            assertEquals(StartupHold(bootUntilMs = h.bootUntilMs), c)
            assertEquals(c, StartupHold.onConnect(c))
            val now = r.nextLong(0, 10 * hour)
            assertTrue(StartupHold.remainingMs(c, now) <= StartupHold.remainingMs(h, now))
        }
    }

    /**
     * Regressione (G1) – Boot e aggiornamento nello stesso servizio (BOOT_COMPLETED consegnato dopo che il
     * Play Store ha aggiornato AlwaysMu appena acceso il telefono, o il contrario entro 12 s): con un solo
     * motivo una connessione vera toglieva anche i 12 s del boot. Ora le fini sono due e onConnect toglie
     * solo quella dell'aggiornamento.
     */
    @Test
    fun `QA12 boot e aggiornamento insieme la connessione lascia i 12 s del boot`() {
        val b = StartupHold.onStart(StartupHold(), StartReason.BOOT, t0, 30_000L)
        val both = StartupHold.onStart(b, StartReason.UPDATE, t0 + 1_000, 30_000L)
        val afterConnect = StartupHold.onConnect(both)
        assertEquals("a 2 s dal boot restano 10 s del boot", 10_000L, StartupHold.remainingMs(afterConnect, t0 + 2_000))
    }

    /**
     * Regressione (G2) – Con un'attesa più lunga già in corso (UPDATE di 1 h) un BOOT scriveva HOLD con
     * detail = BOOT e value = attesa complessiva (1 h): «Telefono acceso: nessun avvio per 59 min», falso.
     * Ora detail resta il motivo arrivato e value è la rimanenza del solo motivo arrivato (remainingFor).
     */
    @Test
    fun `QA13 riga HOLD con l'attesa del solo motivo arrivato`() {
        val upd = StartupHold.onStart(StartupHold(), StartReason.UPDATE, t0, hour)
        val now = t0 + 2_000
        val reason = StartReason.BOOT
        val h = StartupHold.onStart(upd, reason, now, hour)
        // Come onStartCommand.
        val row = text(reason.name, StartupHold.remainingFor(h, reason, now))
        assertEquals("Telefono acceso: nessun avvio per 12 s", row)
        // L'attesa che vale resta quella dell'aggiornamento (stato «AlwaysMu aggiornata…»).
        assertEquals(hour - 2_000, StartupHold.remainingMs(h, now))
        assertEquals(StartReason.UPDATE, h.reason)
        // Il contrario: aggiornamento dentro i 12 s del boot, la riga dice l'intervallo intero.
        val b = StartupHold.onStart(StartupHold(), StartReason.BOOT, t0, 30_000L)
        val hu = StartupHold.onStart(b, StartReason.UPDATE, t0 + 1_000, 5_000L)
        assertEquals("AlwaysMu aggiornata: nessun avvio per 5 s", text("UPDATE", StartupHold.remainingFor(hu, StartReason.UPDATE, t0 + 1_000)))
        assertEquals(StartReason.BOOT, hu.reason)
    }

    // ------------------------------------------------------------------
    // Sequenze casuali di motivi e connessioni
    // ------------------------------------------------------------------

    @Test
    fun `QA14 sequenze casuali di avvii e connessioni rispettano gli invarianti`() {
        val r = Random(1437)
        repeat(1_500) { run ->
            var h = StartupHold()
            var now = r.nextLong(0, 10 * min)
            val intervalMs = r.nextInt(Prefs.MIN_INTERVAL_S, Prefs.MAX_INTERVAL_S + 1) * 1000L
            // Riferimento: avvii BOOT/UPDATE dopo l'ultimo USER, connessioni dopo l'ultimo USER.
            val boots = mutableListOf<Long>()
            val updates = mutableListOf<Long>()
            var lastConnect = -1L
            repeat(40) { step ->
                val before = h
                val leftBefore = StartupHold.remainingMs(h, now)
                when (r.nextInt(6)) {
                    0 -> { h = StartupHold.onStart(h, StartReason.BOOT, now, intervalMs); boots += now }
                    1 -> { h = StartupHold.onStart(h, StartReason.UPDATE, now, intervalMs); updates += now }
                    2 -> {
                        h = StartupHold.onStart(h, StartReason.USER, now, intervalMs)
                        boots.clear(); updates.clear(); lastConnect = -1L
                    }
                    3 -> {
                        h = StartupHold.onStart(h, StartReason.RESTART, now, intervalMs)
                        assertEquals("run $run passo $step: RESTART cambia l'attesa", before, h)
                    }
                    4 -> { h = StartupHold.onConnect(h); lastConnect = now }
                    else -> {
                        // Solo il tempo che passa: l'attesa non cresce.
                        val dt = r.nextLong(0, 2 * intervalMs)
                        now += dt
                        assertTrue(StartupHold.remainingMs(h, now) <= leftBefore)
                    }
                }
                val left = StartupHold.remainingMs(h, now)
                assertTrue(left >= 0L)
                if (left > 0L) assertTrue("motivo nullo con attesa", h.reason == StartReason.BOOT || h.reason == StartReason.UPDATE)
                // Limite superiore: mai oltre la fine più tarda degli avvii che contano.
                val maxEnd = (boots.map { it + boot } + updates.map { it + intervalMs }).maxOrNull() ?: 0L
                assertTrue("run $run passo $step: fine ${h.untilMs} oltre $maxEnd", h.untilMs <= maxOf(maxEnd, 0L) || left == 0L)
                // Ogni UPDATE dopo l'ultima connessione vale per intero.
                for (u in updates) if (u > lastConnect) assertTrue("UPDATE accorciato", left >= u + intervalMs - now)
                // Ogni BOOT vale per intero anche con UPDATE e connessioni di mezzo (fini separate: QA12).
                for (b in boots) assertTrue("BOOT accorciato (run $run passo $step)", left >= b + boot - now)
                // Dopo USER senza nuovi avvii: nessuna attesa.
                if (boots.isEmpty() && updates.isEmpty()) assertEquals(0L, left)
            }
        }
    }

    // ------------------------------------------------------------------
    // StartGate
    // ------------------------------------------------------------------

    @Test
    fun `QA15 cancello su valori casuali, negativi ed estremi`() {
        val r = Random(15)
        val edge = listOf(Long.MIN_VALUE, -1L, 0L, 1L, Long.MAX_VALUE)
        val pick = { if (r.nextInt(3) == 0) edge[r.nextInt(edge.size)] else r.nextLong(-hour, hour) }
        repeat(10_000) {
            val st = pick()
            val rt = pick()
            val bypass = r.nextBoolean()
            val expected = when {
                st > 0L -> StartBlock.STARTUP
                !bypass && rt > 0L -> StartBlock.BACKOFF
                else -> StartBlock.NONE
            }
            assertEquals("startup=$st retry=$rt bypass=$bypass", expected, StartGate.block(st, rt, bypass))
        }
    }

    @Test
    fun `QA16 ricontrollo mai oltre il previsto e mai prima della fine se la fine arriva prima`() {
        val r = Random(16)
        repeat(10_000) {
            val planned = r.nextLong(1_000, 2 * hour)
            val left = r.nextLong(1, 3 * hour)
            val d = StartGate.recheckDelayMs(planned, left)
            assertTrue("≤ previsto", d <= planned)
            assertTrue("≥ 1 s (previsto ≥ 1 s)", d >= 1_000L)
            // O il controllo previsto, o non prima della fine dell'attesa: niente giri a vuoto.
            assertTrue("planned=$planned left=$left → $d", d == planned || d >= left)
        }
        // Bordi.
        assertEquals(1_000L, StartGate.recheckDelayMs(30_000L, 1L))
        assertEquals(1_000L, StartGate.recheckDelayMs(30_000L, 999L))
        assertEquals(1_000L, StartGate.recheckDelayMs(30_000L, 1_000L))
        assertEquals(1_001L, StartGate.recheckDelayMs(30_000L, 1_001L))
        assertEquals(30_000L, StartGate.recheckDelayMs(30_000L, 30_000L))
        assertEquals(30_000L, StartGate.recheckDelayMs(30_000L, Long.MAX_VALUE))
        // Previsto sotto 1 s (oggi non raggiungibile: intervallo ≥ 10 s): vince il previsto.
        assertEquals(500L, StartGate.recheckDelayMs(500L, 12_000L))
    }

    // ------------------------------------------------------------------
    // Ciclo di controllo insieme a ConnectGrace
    // ------------------------------------------------------------------

    @Test
    fun `QA17 boot con uscita gia collegata finestre 0-30 s e app che riprendono da sole`() {
        val normal = listOf("org.altra.app")
        val selfResuming = listOf("com.spotify.music")
        for (pkgs in listOf(normal, selfResuming)) for (g in -3..33) for (delta in listOf(0L, 7L, 40L, 300L)) {
            val graceMs = ConnectGrace.effectiveGraceMs(g, pkgs)
            val run = simulate(StartReason.BOOT, 30_000L, startupGraceMs = graceMs, delta = delta)
            val earliest = maxOf(t0 + graceMs, t0 + delta + boot)
            val what = "pkgs=$pkgs g=$g delta=$delta"
            // Mai prima della fine di entrambe; al più 1 s dopo (ricontrollo minimo di 1 s).
            assertWithin(what, earliest, earliest + 1_000 + 2, run.startAt)
            assertTrue("$what: ${run.checks} controlli", run.checks <= 5)
            if (ConnectGrace.isSelfResuming(pkgs)) assertTrue(what, run.startAt!! >= t0 + 10_000)
        }
    }

    @Test
    fun `QA18 aggiornamento nessun avvio per un intervallo intero poi un solo avvio`() {
        for (intervalS in listOf(Prefs.MIN_INTERVAL_S, 30, 45, 600, Prefs.MAX_INTERVAL_S)) for (delta in listOf(0L, 15L)) {
            val run = simulate(StartReason.UPDATE, intervalS * 1000L, delta = delta)
            val end = t0 + delta + intervalS * 1000L
            assertEquals("interval=$intervalS delta=$delta", end, run.startAt)
            assertTrue("${run.checks} controlli", run.checks <= 3)
        }
    }

    @Test
    fun `QA19 aggiornamento e connessione vera si parte dopo la finestra della connessione`() {
        for (g in listOf(0L, 10_000L, 30_000L)) {
            val c = t0 + 60_000L
            val run = simulate(StartReason.UPDATE, hour, connects = listOf(c to g))
            assertWithin("finestra $g", c + g, c + g + 5, run.startAt)
        }
    }

    @Test
    fun `QA20 aggiornamento con cuffie gia collegate dopo il boot la finestra iniziale non toglie l'attesa`() {
        for (intervalS in listOf(10, 30, 600)) for (g in listOf(0L, 10_000L, 30_000L)) {
            val run = simulate(StartReason.UPDATE, intervalS * 1000L, startupGraceMs = g, delta = 5L)
            val earliest = maxOf(t0 + g, t0 + 5L + intervalS * 1000L)
            assertWithin("interval=$intervalS g=$g", earliest, earliest + 1_000 + 2, run.startAt)
        }
    }

    @Test
    fun `QA19b connessione di un dispositivo disattivato non toglie l'attesa dell'aggiornamento`() {
        // G5: come per le pause, il profilo disattivato apre la finestra ma l'attesa resta.
        val c = t0 + 60_000L
        val off = simulate(StartReason.UPDATE, hour, connects = listOf(c to 0L), deviceEnabled = false)
        assertEquals(t0 + 5L + hour, off.startAt)
        val on = simulate(StartReason.UPDATE, hour, connects = listOf(c to 0L), deviceEnabled = true)
        assertWithin("attivo", c, c + 5, on.startAt)
        // Rientro lampo in modalità auto (entro 5 s dall'uscita): non è una connessione per pause e attesa.
        assertFalse(DeviceProfiles.connectEndsSnooze(!ConnectGrace.withinBlip(c - 4_999L, c), true))
        assertTrue(DeviceProfiles.connectEndsSnooze(!ConnectGrace.withinBlip(c - 5_000L, c), true))
    }

    @Test
    fun `QA23b servizio ricreato durante l'attesa dell'aggiornamento continua ad aspettare`() {
        // G6: fine salvata col numero di boot e riletta in onCreate, poi RESTART la lascia com'è.
        val savedUntil = t0 - 100_000L + hour
        val restoredEnd = StartupHold.restoreUpdate(savedUntil, 9, 9, t0, Prefs.MAX_INTERVAL_S * 1000L)
        assertEquals(savedUntil, restoredEnd)
        val rs = simulate(StartReason.RESTART, hour, restored = StartupHold(updateUntilMs = restoredEnd))
        assertEquals(savedUntil, rs.startAt)
        // Un altro boot o un'attesa già finita: si parte subito.
        assertEquals(0L, StartupHold.restoreUpdate(savedUntil, 9, 10, t0, Prefs.MAX_INTERVAL_S * 1000L))
        assertEquals(0L, StartupHold.restoreUpdate(t0, 9, 9, t0, Prefs.MAX_INTERVAL_S * 1000L))
        // L'utente o una connessione vera tolgono anche l'attesa riletta.
        val u = simulate(StartReason.RESTART, hour, restored = StartupHold(updateUntilMs = restoredEnd), extraStarts = listOf((t0 + 60_000L) to StartReason.USER))
        assertWithin("utente", t0 + 60_000L, t0 + 60_005L, u.startAt)
        val c = simulate(StartReason.RESTART, hour, restored = StartupHold(updateUntilMs = restoredEnd), connects = listOf((t0 + 60_000L) to 10_000L))
        assertWithin("connessione", t0 + 70_000L, t0 + 70_005L, c.startAt)
    }

    @Test
    fun `QA21 boot e connessione vera durante i 12 s l'attesa del boot resta`() {
        val holdEnd = t0 + 5L + boot
        val r1 = simulate(StartReason.BOOT, 30_000L, connects = listOf((t0 + 3_000L) to 0L))
        assertWithin("connessione a 3 s, finestra 0", holdEnd, holdEnd + 1_002, r1.startAt)
        val r2 = simulate(StartReason.BOOT, 30_000L, connects = listOf((t0 + 5_000L) to 10_000L))
        assertWithin("connessione a 5 s, finestra 10 s", t0 + 15_000L, t0 + 15_005L, r2.startAt)
    }

    @Test
    fun `QA22 controllo postato da onCreate prima di onStartCommand non ferma il servizio`() {
        // onCreate posta (startupConnect), il controllo gira prima di onStartCommand ed è scartato:
        // onStartCommand ne posta un altro e il servizio arriva all'avvio.
        val run = simulate(StartReason.BOOT, 30_000L, startupGraceMs = 0L, delta = 200L)
        assertEquals(1, run.dropped)
        assertWithin("boot", t0 + 200L + boot, t0 + 200L + boot + 1_002, run.startAt)
        // Lo stesso per tutti i motivi: nessuno resta senza controlli.
        for (reason in reasons) {
            val r = simulate(reason, 30_000L, startupGraceMs = 0L, delta = 200L)
            assertNotNull("$reason non avvia mai", r.startAt)
        }
    }

    @Test
    fun `QA23 l'utente durante l'attesa avvia subito, RESTART in un servizio nuovo non aspetta`() {
        val u = simulate(StartReason.UPDATE, hour, extraStarts = listOf((t0 + 60_000L) to StartReason.USER))
        assertWithin("Controlla ora dopo l'aggiornamento", t0 + 60_000L, t0 + 60_005L, u.startAt)
        val b = simulate(StartReason.BOOT, 30_000L, extraStarts = listOf((t0 + 2_000L) to StartReason.USER))
        assertWithin("Controlla ora dopo il boot", t0 + 2_000L, t0 + 2_005L, b.startAt)
        // Servizio ricreato da Android (START_STICKY) senza nulla di salvato: nessuna attesa.
        val rs = simulate(StartReason.RESTART, hour)
        assertWithin("riavvio", t0, t0 + 10L, rs.startAt)
        // RESTART dentro lo stesso servizio non toglie l'attesa.
        val same = simulate(StartReason.UPDATE, hour, extraStarts = listOf((t0 + 60_000L) to StartReason.RESTART))
        assertEquals(t0 + 5L + hour, same.startAt)
    }

    // ------------------------------------------------------------------
    // Registro: riga HOLD
    // ------------------------------------------------------------------

    /**
     * Regressione (G4) – Piano §1.3: «Telefono acceso: nessun avvio per 12 s» e «AlwaysMu aggiornata:
     * nessun avvio per 30 s». Prima duration() scriveva «12,0 s»; ora secondi interi come nello stato.
     */
    @Test
    fun `QA24 testo HOLD come nella specifica`() {
        assertEquals("Telefono acceso: nessun avvio per 12 s", text("BOOT", 12_000))
        assertEquals("AlwaysMu aggiornata: nessun avvio per 30 s", text("UPDATE", 30_000))
    }

    @Test
    fun `QA25 HOLD scritto e riletto con tutti i valori ai bordi`() {
        val at = 1_764_590_400_000L
        for (detail in listOf("BOOT", "UPDATE")) for (v in listOf(0L, 1L, 999L, 1_000L, 12_000L, 59_999L, 60_000L, hour, EventLog.MAX_VALUE)) {
            val e = LogEvent(at, LogType.HOLD, "", detail, v)
            assertEquals("$detail $v", listOf(e), EventLog.parse(EventLog.write(listOf(e))))
        }
        // Fuori misura: ripuliti a 0 in scrittura, mai riga persa.
        for (v in listOf(-1L, Long.MIN_VALUE, EventLog.MAX_VALUE + 1, Long.MAX_VALUE)) {
            val back = EventLog.parse(EventLog.write(listOf(LogEvent(at, LogType.HOLD, "", "BOOT", v))))
            assertEquals(listOf(LogEvent(at, LogType.HOLD, "", "BOOT", 0L)), back)
        }
        // Valori che il servizio scrive davvero: tutti dentro il limite.
        for (intervalS in Prefs.MIN_INTERVAL_S..Prefs.MAX_INTERVAL_S step 7) {
            val h = StartupHold.onStart(StartupHold(), StartReason.UPDATE, t0, intervalS * 1000L)
            val v = StartupHold.remainingMs(h, t0)
            assertTrue(v in 0..EventLog.MAX_VALUE)
            assertEquals(LogEvent(at, LogType.HOLD, "", "UPDATE", v), LogEvent(at, LogType.HOLD, "", "UPDATE", v).sanitized())
        }
        // Il codice e il nome del motivo stanno nel formato (≤ 16, maiuscole).
        for (r in reasons) assertTrue(r.name, EventLog.isValidDetail(r.name))
        assertEquals(LogType.HOLD, LogType.fromCode("HOLD"))
        assertNull(LogType.fromCode("hold"))
        assertEquals(LogType.entries.size, LogType.entries.map { it.code }.toSet().size)
    }

    @Test
    fun `QA26 righe HOLD malformate scartate e le altre restano`() {
        val ok1 = "1764590400000|HOLD||BOOT|12000"
        val ok2 = "1764590400001|HOLD|com.spotify.music|UPDATE|30000"
        val ok3 = "1764590400002|HOLD|||0"
        val bad = listOf(
            "1764590400000|HOLD||BOOT", "1764590400000|HOLD||BOOT|12000|7", "1764590400000|hold||BOOT|12000",
            "1764590400000|HOLD ||BOOT|12000", "1764590400000|HOLD||boot|12000", "1764590400000|HOLD||BOOT|-1",
            "1764590400000|HOLD||BOOT|10000000001", "1764590400000|HOLD||BOOT|12e3", "1764590400000|HOLD||BOOT| 12000",
            "1764590400000|HOLD||BOOT|12000\r", "-1|HOLD||BOOT|12000", "4102444800001|HOLD||BOOT|12000",
            "1764590400000|HOLD|non un pacchetto|BOOT|12000", "1764590400000|HOLD||BOOT_UPDATE_RESTART|1",
            "1764590400000|HOLD||BOOT;UPDATE|1", "", "|||||", "HOLD",
        )
        val raw = (listOf(EventLog.HEADER, ok1) + bad + listOf(ok2) + bad.reversed() + listOf(ok3)).joinToString("\n")
        val got = EventLog.parse(raw)
        assertEquals(
            listOf(
                LogEvent(1_764_590_400_000L, LogType.HOLD, "", "BOOT", 12_000),
                LogEvent(1_764_590_400_001L, LogType.HOLD, "com.spotify.music", "UPDATE", 30_000),
                LogEvent(1_764_590_400_002L, LogType.HOLD, "", "", 0),
            ),
            got,
        )
        assertEquals("Attesa all'avvio", EventLogFormat.text(got[2]))
        // Una versione precedente senza HOLD vede «HOLD» come tipo sconosciuto: qui il caso speculare.
        assertEquals(emptyList<LogEvent>(), EventLog.parse(EventLog.HEADER + "\n1764590400000|HOLD2||BOOT|1"))
    }

    @Test
    fun `QA27 testo HOLD mai un'eccezione e coerente col dettaglio`() {
        val r = Random(27)
        val alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789_abc|;\n é"
        repeat(5_000) {
            val detail = when (r.nextInt(4)) {
                0 -> "BOOT"
                1 -> "UPDATE"
                2 -> reasons[r.nextInt(reasons.size)].name
                else -> buildString { repeat(r.nextInt(20)) { append(alphabet[r.nextInt(alphabet.length)]) } }
            }
            val v = when (r.nextInt(3)) { 0 -> r.nextLong(); 1 -> r.nextLong(0, EventLog.MAX_VALUE + 1); else -> r.nextLong(-5, 5) }
            val t = try {
                text(detail, v)
            } catch (e: Throwable) {
                fail("detail=$detail value=$v: ${e.javaClass.simpleName}")
                ""
            }
            when (detail) {
                "BOOT" -> assertTrue(t, t.startsWith("Telefono acceso: nessun avvio per "))
                "UPDATE" -> assertTrue(t, t.startsWith("AlwaysMu aggiornata: nessun avvio per "))
                else -> assertEquals("Attesa all'avvio", t)
            }
            assertFalse("testo vuoto dopo «per»: $t", t.endsWith("per "))
        }
        // lines() con righe HOLD e cambio di giorno.
        val ls = EventLogFormat.lines(
            listOf(LogEvent(1_764_590_400_000L, LogType.HOLD, "", "BOOT", 12_000), LogEvent(1_764_676_800_000L, LogType.HOLD, "", "UPDATE", hour)),
            ZoneId.of("UTC"),
        )
        assertEquals(4, ls.size)
        assertTrue(ls[1].endsWith("Telefono acceso: nessun avvio per 12,0 s") || ls[1].endsWith("Telefono acceso: nessun avvio per 12 s"))
        assertTrue(ls[3].endsWith("AlwaysMu aggiornata: nessun avvio per 1 h"))
    }

    @Test
    fun `QA28 registro misto con HOLD resta in ordine e tagliato agli ultimi MAX_EVENTS`() {
        val r = Random(28)
        val evs = (0 until 170).map { i ->
            if (i % 9 == 0) LogEvent(1_764_590_400_000L + i, LogType.HOLD, "", if (r.nextBoolean()) "BOOT" else "UPDATE", r.nextLong(0, hour))
            else LogEvent(1_764_590_400_000L + i, LogType.entries[r.nextInt(LogType.entries.size)], "com.spotify.music", "PLAYING", r.nextLong(0, 100_000))
        }
        val back = EventLog.parse(EventLog.write(evs))
        assertEquals(evs.takeLast(EventLog.MAX_EVENTS), back)
        // Unione con quelli già salvati: stessi ultimi MAX_EVENTS.
        assertEquals(evs.takeLast(EventLog.MAX_EVENTS), EventLog.merge(back.take(40), back.drop(40)))
        // Buffer del servizio: la riga HOLD sopravvive a un azzeramento solo se è dopo.
        val buf = EventLogBuffer()
        buf.add(LogEvent(1L, LogType.HOLD, "", "BOOT", 12_000), gen = 0)
        buf.add(LogEvent(2L, LogType.HOLD, "", "UPDATE", 30_000), gen = 1)
        assertEquals(listOf(LogEvent(2L, LogType.HOLD, "", "UPDATE", 30_000)), buf.drain(gen = 1))
    }

    // ------------------------------------------------------------------
    // Stato: testi con i secondi che restano (come startupStatus)
    // ------------------------------------------------------------------

    @Test
    fun `QA29 secondi dello stato mai zero ne vuoti durante l'attesa`() {
        // Come startupStatus: ceil(left/1000), poi %d (boot) o Prefs.formatInterval (aggiornamento).
        val r = Random(29)
        repeat(5_000) {
            val left = r.nextLong(1, Prefs.MAX_INTERVAL_S * 1000L + 1)
            val leftS = ((left + 999) / 1000).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
            assertTrue(leftS >= 1)
            assertTrue("formatInterval($leftS) vuoto", Prefs.formatInterval(leftS).isNotEmpty())
        }
        // Boot: al massimo 12 s mostrati, mai 13.
        val h = StartupHold.onStart(StartupHold(), StartReason.BOOT, t0, 30_000L)
        val leftS = ((StartupHold.remainingMs(h, t0) + 999) / 1000).toInt()
        assertEquals(12, leftS)
    }
}

package com.alwaysmu.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Attesa dopo il boot e nessun avvio subito dopo un aggiornamento (Piano N° 37). */
class StartupHoldTest {

    private val t = 25_000L
    private val interval30 = 30_000L

    // ---------- Motivo dell'avvio ----------

    @Test
    fun `motivo dall'extra dell'intent`() {
        assertEquals(StartReason.RESTART, StartReason.parse(null, intentPresent = false))
        assertEquals(StartReason.USER, StartReason.parse(null, intentPresent = true))
        assertEquals(StartReason.BOOT, StartReason.parse("boot", intentPresent = true))
        assertEquals(StartReason.UPDATE, StartReason.parse("update", intentPresent = true))
        assertEquals(StartReason.USER, StartReason.parse("user", intentPresent = true))
        assertEquals(StartReason.USER, StartReason.parse("xyz", intentPresent = true))
        assertEquals(StartReason.USER, StartReason.parse("", intentPresent = true))
        // Intent nullo: riavvio di Android anche se per assurdo ci fosse un extra.
        assertEquals(StartReason.RESTART, StartReason.parse("boot", intentPresent = false))
    }

    @Test
    fun `codici distinti e riletti`() {
        for (r in StartReason.entries) assertEquals(r, StartReason.parse(r.code, intentPresent = true))
        assertEquals(StartReason.entries.size, StartReason.entries.map { it.code }.toSet().size)
    }

    @Test
    fun `motivo dal broadcast`() {
        assertEquals(StartReason.BOOT, StartReason.forBroadcast("android.intent.action.BOOT_COMPLETED"))
        assertEquals(StartReason.UPDATE, StartReason.forBroadcast("android.intent.action.MY_PACKAGE_REPLACED"))
        assertNull(StartReason.forBroadcast("android.intent.action.LOCKED_BOOT_COMPLETED"))
        assertNull(StartReason.forBroadcast("android.intent.action.PACKAGE_REPLACED"))
        assertNull(StartReason.forBroadcast(""))
        assertNull(StartReason.forBroadcast(null))
    }

    // ---------- Attesa ----------

    @Test
    fun `dopo il boot 12 s senza avvii`() {
        val h = StartupHold.onStart(StartupHold(), StartReason.BOOT, t, interval30)
        assertEquals(StartReason.BOOT, h.reason)
        assertEquals(12_000L, StartupHold.remainingMs(h, t))
        assertEquals(1L, StartupHold.remainingMs(h, t + 11_999))
        assertEquals(0L, StartupHold.remainingMs(h, t + 12_000))
        assertEquals(0L, StartupHold.remainingMs(h, t + 60_000))
    }

    @Test
    fun `dopo un aggiornamento un intervallo intero`() {
        val h30 = StartupHold.onStart(StartupHold(), StartReason.UPDATE, t, interval30)
        assertEquals(StartReason.UPDATE, h30.reason)
        assertEquals(30_000L, StartupHold.remainingMs(h30, t))
        assertEquals(1L, StartupHold.remainingMs(h30, t + 29_999))
        assertEquals(0L, StartupHold.remainingMs(h30, t + 30_000))

        val h1h = StartupHold.onStart(StartupHold(), StartReason.UPDATE, t, 3_600_000L)
        assertEquals(3_600_000L, StartupHold.remainingMs(h1h, t))
        assertEquals(0L, StartupHold.remainingMs(h1h, t + 3_600_000))

        // Intervallo non valido: nessuna attesa, mai negativa.
        assertEquals(0L, StartupHold.remainingMs(StartupHold.onStart(StartupHold(), StartReason.UPDATE, t, -5L), t))
        assertEquals(StartupHold(), StartupHold.onStart(StartupHold(), StartReason.UPDATE, t, 0L))
    }

    @Test
    fun `somme ferme a Long MAX senza traboccare`() {
        val u = StartupHold.onStart(StartupHold(), StartReason.UPDATE, t, Long.MAX_VALUE)
        assertEquals(Long.MAX_VALUE, u.updateUntilMs)
        assertEquals(Long.MAX_VALUE - t, StartupHold.remainingMs(u, t))
        val late = Long.MAX_VALUE - 5_000L
        val b = StartupHold.onStart(StartupHold(), StartReason.BOOT, late, interval30)
        assertEquals(Long.MAX_VALUE, b.bootUntilMs)
        assertEquals(5_000L, StartupHold.remainingMs(b, late))
        // Ora molto negativa (mai con elapsedRealtime): l'attesa resta piena, non negativa.
        assertEquals(Long.MAX_VALUE, StartupHold.remainingMs(u, -10L))
    }

    @Test
    fun `l'utente toglie l'attesa, un riavvio di Android la lascia`() {
        val boot = StartupHold.onStart(StartupHold(), StartReason.BOOT, t, interval30)
        assertEquals(StartupHold(), StartupHold.onStart(boot, StartReason.USER, t + 1_000, interval30))
        assertEquals(0L, StartupHold.remainingMs(StartupHold.onStart(boot, StartReason.USER, t + 1_000, interval30), t + 1_000))
        assertEquals(boot, StartupHold.onStart(boot, StartReason.RESTART, t + 1_000, interval30))
        assertEquals(StartupHold(), StartupHold.onStart(StartupHold(), StartReason.RESTART, t, interval30))
    }

    @Test
    fun `boot poi aggiornamento vale la fine piu tarda`() {
        val boot = StartupHold.onStart(StartupHold(), StartReason.BOOT, t, interval30)
        assertEquals(StartupHold(bootUntilMs = t + 12_000), boot)
        val both = StartupHold.onStart(boot, StartReason.UPDATE, t + 1_000, interval30)
        assertEquals(StartupHold(t + 12_000, t + 31_000), both)
        assertEquals(StartReason.UPDATE, both.reason)
        assertEquals(t + 31_000, both.untilMs)

        // Aggiornamento con un intervallo più corto della fine del boot: vale il boot (motivo BOOT).
        val shortUpdate = StartupHold.onStart(boot, StartReason.UPDATE, t + 1_000, 5_000L)
        assertEquals(StartupHold(t + 12_000, t + 6_000), shortUpdate)
        assertEquals(StartReason.BOOT, shortUpdate.reason)
        assertEquals(11_000L, StartupHold.remainingMs(shortUpdate, t + 1_000))

        // Un secondo BOOT non accorcia un'attesa più lunga; a pari fine il motivo è l'aggiornamento.
        val update1h = StartupHold.onStart(StartupHold(), StartReason.UPDATE, t, 3_600_000L)
        val again = StartupHold.onStart(update1h, StartReason.BOOT, t + 1_000, interval30)
        assertEquals(StartReason.UPDATE, again.reason)
        assertEquals(3_600_000L, StartupHold.remainingMs(again, t))
        assertEquals(StartReason.UPDATE, StartupHold(5L, 5L).reason)
        assertNull(StartupHold().reason)
    }

    @Test
    fun `riga HOLD con l'attesa del solo motivo arrivato`() {
        val update1h = StartupHold.onStart(StartupHold(), StartReason.UPDATE, t, 3_600_000L)
        val now = t + 2_000
        val h = StartupHold.onStart(update1h, StartReason.BOOT, now, 3_600_000L)
        assertEquals(12_000L, StartupHold.remainingFor(h, StartReason.BOOT, now))
        assertEquals(3_598_000L, StartupHold.remainingFor(h, StartReason.UPDATE, now))
        assertEquals(3_598_000L, StartupHold.remainingMs(h, now))
        assertEquals(StartupHold.remainingMs(h, now), StartupHold.remainingFor(h, StartReason.USER, now))
        assertEquals(StartupHold.remainingMs(h, now), StartupHold.remainingFor(h, StartReason.RESTART, now))
        assertEquals(0L, StartupHold.remainingFor(h, StartReason.BOOT, now + 12_000))
    }

    @Test
    fun `la connessione toglie solo l'attesa dell'aggiornamento`() {
        val update = StartupHold.onStart(StartupHold(), StartReason.UPDATE, t, 3_600_000L)
        val afterConnect = StartupHold.onConnect(update)
        assertEquals(StartupHold(), afterConnect)
        assertNull(afterConnect.reason)
        assertEquals(0L, StartupHold.remainingMs(afterConnect, t + 1))

        val boot = StartupHold.onStart(StartupHold(), StartReason.BOOT, t, interval30)
        assertEquals(boot, StartupHold.onConnect(boot))
        assertEquals(11_000L, StartupHold.remainingMs(StartupHold.onConnect(boot), t + 1_000))

        assertEquals(StartupHold(), StartupHold.onConnect(StartupHold()))
    }

    @Test
    fun `boot e aggiornamento insieme la connessione lascia i 12 s del boot`() {
        val boot = StartupHold.onStart(StartupHold(), StartReason.BOOT, t, interval30)
        val both = StartupHold.onStart(boot, StartReason.UPDATE, t + 1_000, 3_600_000L)
        assertEquals(StartReason.UPDATE, both.reason)
        val afterConnect = StartupHold.onConnect(both)
        assertEquals(StartReason.BOOT, afterConnect.reason)
        assertEquals(10_000L, StartupHold.remainingMs(afterConnect, t + 2_000))
        assertEquals(0L, StartupHold.remainingMs(afterConnect, t + 12_000))
        // L'utente toglie tutte e due.
        assertEquals(StartupHold(), StartupHold.onStart(both, StartReason.USER, t + 2_000, interval30))
    }

    // ---------- Attesa dopo l'aggiornamento salvata ----------

    private val maxHold = Prefs.MAX_INTERVAL_S * 1000L

    @Test
    fun `attesa dell'aggiornamento riletta solo nello stesso boot e se non finita`() {
        val until = t + 30_000
        assertEquals(until, StartupHold.restoreUpdate(until, 7, 7, t + 5_000, maxHold))
        // Altro boot o boot sconosciuto: scartata.
        assertEquals(0L, StartupHold.restoreUpdate(until, 6, 7, t + 5_000, maxHold))
        assertEquals(0L, StartupHold.restoreUpdate(until, -1, 7, t + 5_000, maxHold))
        assertEquals(0L, StartupHold.restoreUpdate(until, 7, -1, t + 5_000, maxHold))
        // Finita o mai salvata.
        assertEquals(0L, StartupHold.restoreUpdate(until, 7, 7, until, maxHold))
        assertEquals(0L, StartupHold.restoreUpdate(until, 7, 7, until + 1, maxHold))
        assertEquals(0L, StartupHold.restoreUpdate(0L, 7, 7, t, maxHold))
        assertEquals(0L, StartupHold.restoreUpdate(-5L, 7, 7, t, maxHold))
        // Più lontana di un intervallo massimo (dato rovinato): scartata; esattamente il massimo: tenuta.
        assertEquals(t + maxHold, StartupHold.restoreUpdate(t + maxHold, 7, 7, t, maxHold))
        assertEquals(0L, StartupHold.restoreUpdate(t + maxHold + 1, 7, 7, t, maxHold))
        assertEquals(0L, StartupHold.restoreUpdate(Long.MAX_VALUE, 7, 7, t, maxHold))
    }

    @Test
    fun `servizio ricreato durante l'attesa dell'aggiornamento continua ad aspettare`() {
        val upd = StartupHold.onStart(StartupHold(), StartReason.UPDATE, t, 600_000L)
        // Salvata come fa il servizio, riletta in onCreate di un servizio nuovo, poi RESTART.
        val now = t + 100_000
        val restored = StartupHold(updateUntilMs = StartupHold.restoreUpdate(upd.updateUntilMs, 3, 3, now, maxHold))
        val h = StartupHold.onStart(restored, StartReason.RESTART, now, 600_000L)
        assertEquals(500_000L, StartupHold.remainingMs(h, now))
        assertEquals(StartReason.UPDATE, h.reason)
        // Dopo un riavvio del telefono no.
        assertEquals(0L, StartupHold.restoreUpdate(upd.updateUntilMs, 3, 4, 5_000L, maxHold))
    }

    @Test
    fun `nessuna attesa senza fine o con fine passata`() {
        assertEquals(0L, StartupHold.remainingMs(StartupHold(), t))
        assertEquals(0L, StartupHold.remainingMs(StartupHold(0L, 0L), t))
        assertEquals(0L, StartupHold.remainingMs(StartupHold(-5L, -5L), t))
        assertEquals(0L, StartupHold.remainingMs(StartupHold(t, 0L), t))
        assertEquals(0L, StartupHold.remainingMs(StartupHold(0L, t), t))
    }

    // ---------- Insieme alla finestra di tolleranza ----------

    /** Primo istante (ms dopo l'avvio) in cui finestra e attesa all'avvio sono entrambe finite. */
    private fun firstStartAfter(graceS: Int): Long {
        assertTrue(ConnectGrace.startupConnect(externalPresent = true, elapsedSinceBootMs = t))
        val graceMs = ConnectGrace.effectiveGraceMs(graceS, "org.altra.app")
        val hold = StartupHold.onStart(StartupHold(), StartReason.BOOT, t, interval30)
        var dt = 0L
        while (dt <= 120_000L) {
            val now = t + dt
            val ready = ConnectGrace.remainingMs(t, now, graceMs) == 0L && StartupHold.remainingMs(hold, now) == 0L
            if (ready) return dt
            dt += 1L
        }
        return -1L
    }

    @Test
    fun `boot con cuffie gia collegate vale la piu lunga tra finestra e attesa`() {
        assertEquals(12_000L, firstStartAfter(0))
        assertEquals(12_000L, firstStartAfter(10))
        assertEquals(30_000L, firstStartAfter(30))
    }

    @Test
    fun `stato prima della finestra, poi l'attesa all'avvio`() {
        // Finestra di 10 s e attesa del boot di 12 s: alla fine della finestra restano 2 s.
        val graceMs = 10_000L
        val hold = StartupHold.onStart(StartupHold(), StartReason.BOOT, t, interval30)
        val now = t + graceMs
        assertTrue(ConnectGrace.shouldAct(t, now, graceMs, musicPlaying = false))
        val left = StartupHold.remainingMs(hold, now)
        assertEquals(2_000L, left)
        assertEquals(StartBlock.STARTUP, StartGate.block(left, 0L, false))
        assertEquals(2_000L, StartGate.recheckDelayMs(30_000L, left))
        assertEquals(StartBlock.NONE, StartGate.block(StartupHold.remainingMs(hold, now + left), 0L, false))
    }

    // ---------- Cancello e ricontrollo ----------

    @Test
    fun `ricontrollo alla fine dell'attesa, almeno 1 s`() {
        assertEquals(1_000L, StartGate.recheckDelayMs(30_000L, 500L))
        assertEquals(1_000L, StartGate.recheckDelayMs(30_000L, 0L))
        assertEquals(12_000L, StartGate.recheckDelayMs(30_000L, 12_000L))
        assertEquals(30_000L, StartGate.recheckDelayMs(30_000L, 60_000L))
    }

    @Test
    fun `cancello d'avvio`() {
        assertEquals(StartBlock.NONE, StartGate.block(0L, 0L, false))
        assertEquals(StartBlock.NONE, StartGate.block(0L, 0L, true))
        assertEquals(StartBlock.STARTUP, StartGate.block(1L, 0L, false))
        // L'attesa all'avvio ha la precedenza sull'attesa tra i tentativi.
        assertEquals(StartBlock.STARTUP, StartGate.block(5_000L, 60_000L, false))
        // Il permesso dell'utente ignora solo l'attesa tra i tentativi.
        assertEquals(StartBlock.STARTUP, StartGate.block(5_000L, 60_000L, true))
        assertEquals(StartBlock.BACKOFF, StartGate.block(0L, 60_000L, false))
        assertEquals(StartBlock.NONE, StartGate.block(0L, 60_000L, true))
        assertEquals(StartBlock.NONE, StartGate.block(-1L, -1L, false))
    }

    @Test
    fun `il servizio nel passo 1 non blocca mai per i tentativi`() {
        for (left in listOf(0L, 1L, 12_000L)) {
            val b = StartGate.block(left, 0L, false)
            assertFalse(b == StartBlock.BACKOFF)
            assertEquals(if (left > 0L) StartBlock.STARTUP else StartBlock.NONE, b)
        }
    }
}

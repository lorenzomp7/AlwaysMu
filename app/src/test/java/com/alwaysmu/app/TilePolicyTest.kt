package com.alwaysmu.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TilePolicyTest {

    private val nowElapsed = 1_000_000L
    private val nowWall = 1_700_000_000_000L

    private fun view(
        enabled: Boolean = true,
        snoozeUntilElapsed: Long = 0L,
        snoozeReconnect: Boolean = false,
        snoozeBoot: Int = 7,
        currentBoot: Int = 7,
        quiet: Boolean = false,
        quietNextMs: Long? = null,
    ): TileView = TilePolicy.view(
        enabled = enabled,
        snoozeUntilElapsed = snoozeUntilElapsed,
        snoozeReconnect = snoozeReconnect,
        snoozeBoot = snoozeBoot,
        currentBoot = currentBoot,
        nowElapsed = nowElapsed,
        nowWall = nowWall,
        quiet = quiet,
        quietNextMs = quietNextMs,
    )

    @Test
    fun `spento anche con pausa e silenzio salvati`() {
        val v = view(
            enabled = false,
            snoozeUntilElapsed = nowElapsed + 60_000L,
            snoozeReconnect = true,
            quiet = true,
            quietNextMs = nowWall + 3_600_000L,
        )
        assertEquals(TileFace.SPENTO, v.face)
        assertFalse(v.active)
        assertNull(v.untilWallMs)
        assertEquals(TileClickAction.START, TilePolicy.clickAction(v))
    }

    @Test
    fun `attivo senza pause ne silenzio e il tocco ferma`() {
        val v = view()
        assertEquals(TileFace.ATTIVO, v.face)
        assertTrue(v.active)
        assertNull(v.untilWallMs)
        assertEquals(TileClickAction.STOP, TilePolicy.clickAction(v))
    }

    @Test
    fun `prossima transizione del silenzio ignorata fuori fascia`() {
        val v = view(quiet = false, quietNextMs = nowWall + 3_600_000L)
        assertEquals(TileFace.ATTIVO, v.face)
        assertNull(v.untilWallMs)
    }

    @Test
    fun `pausa a tempo con fine riportata in ora reale e il tocco ferma`() {
        val v = view(snoozeUntilElapsed = nowElapsed + 15 * 60_000L)
        assertEquals(TileFace.PAUSA_A_TEMPO, v.face)
        assertTrue(v.active)
        assertEquals(nowWall + 15 * 60_000L, v.untilWallMs)
        assertEquals(TileClickAction.STOP, TilePolicy.clickAction(v))
    }

    @Test
    fun `pausa a tempo di un millisecondo ancora valida`() {
        val v = view(snoozeUntilElapsed = nowElapsed + 1L)
        assertEquals(TileFace.PAUSA_A_TEMPO, v.face)
        assertEquals(nowWall + 1L, v.untilWallMs)
    }

    @Test
    fun `pausa a tempo scaduta o azzerata non conta`() {
        for (until in listOf(0L, nowElapsed - 1L, nowElapsed)) {
            val v = view(snoozeUntilElapsed = until)
            assertEquals("until=$until", TileFace.ATTIVO, v.face)
            assertNull(v.untilWallMs)
        }
    }

    @Test
    fun `pausa a tempo al massimo possibile valida oltre scartata`() {
        val max = maxOf(SnoozePolicy.LONG_MS, SnoozePolicy.MAX_SNOOZE_MS)
        assertEquals(
            TileFace.PAUSA_A_TEMPO,
            view(snoozeUntilElapsed = nowElapsed + max).face,
        )
        val stale = view(snoozeUntilElapsed = nowElapsed + max + 1L)
        assertEquals(TileFace.ATTIVO, stale.face)
        assertNull(stale.untilWallMs)
    }

    @Test
    fun `pausa fino alla connessione senza ora di fine e il tocco ferma`() {
        val v = view(snoozeReconnect = true)
        assertEquals(TileFace.PAUSA_CONNESSIONE, v.face)
        assertTrue(v.active)
        assertNull(v.untilWallMs)
        assertEquals(TileClickAction.STOP, TilePolicy.clickAction(v))
    }

    @Test
    fun `pausa fino alla connessione vince su quella a tempo salvata insieme`() {
        val v = view(
            snoozeUntilElapsed = nowElapsed + 60_000L,
            snoozeReconnect = true,
        )
        assertEquals(TileFace.PAUSA_CONNESSIONE, v.face)
        assertNull(v.untilWallMs)
    }

    @Test
    fun `pausa a tempo di un altro boot ignorata`() {
        assertEquals(
            TileFace.ATTIVO,
            view(snoozeUntilElapsed = nowElapsed + 60_000L, snoozeBoot = 6).face,
        )
        assertEquals(
            TileFace.ATTIVO,
            view(snoozeUntilElapsed = nowElapsed + 60_000L, snoozeBoot = 8).face,
        )
    }

    @Test
    fun `pausa fino alla connessione di un altro boot resta`() {
        // Sopravvive al riavvio: il servizio la toglie all'avvio solo con
        // un'uscita esterna già presente, il tile la mostra finché è salvata.
        for (boot in listOf(6, 8)) {
            val v = view(snoozeReconnect = true, snoozeBoot = boot)
            assertEquals("boot=$boot", TileFace.PAUSA_CONNESSIONE, v.face)
            assertTrue(v.active)
            assertNull(v.untilWallMs)
            assertEquals(TileClickAction.STOP, TilePolicy.clickAction(v))
        }
    }

    @Test
    fun `boot sconosciuto non scarta la pausa`() {
        assertEquals(
            TileFace.PAUSA_A_TEMPO,
            view(snoozeUntilElapsed = nowElapsed + 60_000L, snoozeBoot = -1).face,
        )
        assertEquals(
            TileFace.PAUSA_CONNESSIONE,
            view(snoozeReconnect = true, currentBoot = -1).face,
        )
        assertEquals(
            TileFace.PAUSA_CONNESSIONE,
            view(snoozeReconnect = true, snoozeBoot = -1, currentBoot = -1).face,
        )
    }

    @Test
    fun `silenzio con ora di fine e il tocco ferma`() {
        val v = view(quiet = true, quietNextMs = nowWall + 2 * 3_600_000L)
        assertEquals(TileFace.SILENZIO, v.face)
        assertTrue(v.active)
        assertEquals(nowWall + 2 * 3_600_000L, v.untilWallMs)
        assertEquals(TileClickAction.STOP, TilePolicy.clickAction(v))
    }

    @Test
    fun `silenzio senza fine nota o con fine gia passata resta senza ora`() {
        for (next in listOf(null, nowWall, nowWall - 1L)) {
            val v = view(quiet = true, quietNextMs = next)
            assertEquals("next=$next", TileFace.SILENZIO, v.face)
            assertTrue(v.active)
            assertNull(v.untilWallMs)
        }
    }

    @Test
    fun `la pausa vince sul silenzio`() {
        val timed = view(
            snoozeUntilElapsed = nowElapsed + 60_000L,
            quiet = true,
            quietNextMs = nowWall + 3_600_000L,
        )
        assertEquals(TileFace.PAUSA_A_TEMPO, timed.face)
        assertEquals(nowWall + 60_000L, timed.untilWallMs)

        val reconnect = view(
            snoozeReconnect = true,
            quiet = true,
            quietNextMs = nowWall + 3_600_000L,
        )
        assertEquals(TileFace.PAUSA_CONNESSIONE, reconnect.face)
        assertNull(reconnect.untilWallMs)
    }

    @Test
    fun `pausa non piu valida lascia il silenzio`() {
        val max = maxOf(SnoozePolicy.LONG_MS, SnoozePolicy.MAX_SNOOZE_MS)
        val stale = view(
            snoozeUntilElapsed = nowElapsed + max + 1L,
            quiet = true,
            quietNextMs = nowWall + 3_600_000L,
        )
        assertEquals(TileFace.SILENZIO, stale.face)
        assertEquals(nowWall + 3_600_000L, stale.untilWallMs)

        val otherBoot = view(
            snoozeUntilElapsed = nowElapsed + 60_000L,
            snoozeBoot = 6,
            quiet = true,
            quietNextMs = nowWall + 3_600_000L,
        )
        assertEquals(TileFace.SILENZIO, otherBoot.face)
        assertEquals(nowWall + 3_600_000L, otherBoot.untilWallMs)
    }

    @Test
    fun `pausa fino alla connessione di un altro boot vince sul silenzio`() {
        val v = view(
            snoozeReconnect = true,
            snoozeBoot = 6,
            quiet = true,
            quietNextMs = nowWall + 3_600_000L,
        )
        assertEquals(TileFace.PAUSA_CONNESSIONE, v.face)
        assertTrue(v.active)
        assertNull(v.untilWallMs)
    }

    @Test
    fun `tocco per ogni faccia solo da spento avvia`() {
        val expected = mapOf(
            TileFace.SPENTO to TileClickAction.START,
            TileFace.ATTIVO to TileClickAction.STOP,
            TileFace.PAUSA_A_TEMPO to TileClickAction.STOP,
            TileFace.PAUSA_CONNESSIONE to TileClickAction.STOP,
            TileFace.SILENZIO to TileClickAction.STOP,
        )
        for ((face, action) in expected) {
            val v = TileView(face, active = face != TileFace.SPENTO, untilWallMs = null)
            assertEquals("$face", action, TilePolicy.clickAction(v))
        }
    }

    @Test
    fun `chiavi rilevanti acceso pausa silenzio e ultimo stato`() {
        for (key in listOf(
            Prefs.KEY_ENABLED,
            Prefs.KEY_SNOOZE_UNTIL,
            Prefs.KEY_SNOOZE_RECONNECT,
            Prefs.KEY_SNOOZE_AUTO,
            Prefs.KEY_SNOOZE_BOOT,
            Prefs.KEY_QUIET_HOURS_ENABLED,
            Prefs.KEY_QUIET_HOURS_START,
            Prefs.KEY_QUIET_HOURS_END,
            Prefs.KEY_QUIET_HOURS_DAYS,
            Prefs.KEY_STATUS,
        )) {
            assertTrue(key, TilePolicy.isRelevantKey(key))
        }
        // Le famiglie snooze_* e quiet_hours_* contano per intero.
        assertTrue(TilePolicy.isRelevantKey("snooze_qualsiasi"))
        assertTrue(TilePolicy.isRelevantKey("quiet_hours_qualsiasi"))
        // Null = file ripulito: si rilegge tutto.
        assertTrue(TilePolicy.isRelevantKey(null))
    }

    @Test
    fun `chiavi irrilevanti non aggiornano il tile`() {
        for (key in listOf(
            Prefs.KEY_APP,
            Prefs.KEY_VOLUME,
            Prefs.KEY_INTERVAL,
            Prefs.KEY_AUTO_PAUSE_MIN,
            "enabled_x",
            "snooze",
            "quiet_hours",
            "last_status_x",
            "",
        )) {
            assertFalse(key, TilePolicy.isRelevantKey(key))
        }
    }
}

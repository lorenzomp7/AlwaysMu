package com.alwaysmu.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ShortcutPolicyTest {

    private val check = "com.alwaysmu.app.shortcut.CHECK_NOW"
    private val pause = "com.alwaysmu.app.shortcut.PAUSE_1H"
    private val stop = "com.alwaysmu.app.shortcut.STOP"

    @Test
    fun `tre azioni con id, azioni e rank stabili`() {
        assertEquals(
            listOf(Triple("check_now", check, 0), Triple("pause_1h", pause, 1), Triple("stop", stop, 2)),
            ShortcutAction.entries.map { Triple(it.id, it.action, it.rank) },
        )
    }

    @Test
    fun `parse riconosce solo le azioni esatte`() {
        for (action in ShortcutAction.entries) assertEquals(action, ShortcutPolicy.parse(action.action))
        for (bad in listOf(null, "", "CHECK_NOW", "check_now", "android.intent.action.MAIN",
            "com.alwaysmu.app.CHECK_NOW", "com.alwaysmu.app.shortcut.check_now", " $stop")) {
            assertNull("azione=$bad", ShortcutPolicy.parse(bad))
        }
    }

    @Test
    fun `mapping effetti completo`() {
        assertEquals(ShortcutEffect.CHECK_NOW, ShortcutPolicy.effectOf(ShortcutAction.CHECK_NOW))
        assertEquals(ShortcutEffect.SNOOZE_60, ShortcutPolicy.effectOf(ShortcutAction.PAUSE_1H))
        assertEquals(ShortcutEffect.STOP_SERVICE, ShortcutPolicy.effectOf(ShortcutAction.STOP))
    }

    @Test
    fun `a servizio attivo tutte e tre agiscono`() {
        for (action in ShortcutAction.entries) {
            assertEquals(
                ShortcutDecision.Execute(action, ShortcutPolicy.effectOf(action)),
                ShortcutPolicy.decide(action.action, enabled = true),
            )
        }
    }

    @Test
    fun `a servizio fermo la pausa non fa nulla, controlla ora avvia come il pulsante, ferma vale`() {
        assertEquals(ShortcutDecision.NoOp(ShortcutAction.PAUSE_1H), ShortcutPolicy.decide(pause, enabled = false))
        assertEquals(
            ShortcutDecision.Execute(ShortcutAction.CHECK_NOW, ShortcutEffect.START_SERVICE),
            ShortcutPolicy.decide(check, enabled = false),
        )
        assertEquals(
            ShortcutDecision.Execute(ShortcutAction.STOP, ShortcutEffect.STOP_SERVICE),
            ShortcutPolicy.decide(stop, enabled = false),
        )
    }

    @Test
    fun `apertura normale o azione sconosciuta nessun effetto`() {
        for (bad in listOf(null, "", "android.intent.action.MAIN",
            "android.service.quicksettings.action.QS_TILE_PREFERENCES", "boh")) {
            assertEquals(ShortcutDecision.Reject, ShortcutPolicy.decide(bad, enabled = true))
            assertEquals(ShortcutDecision.Reject, ShortcutPolicy.decide(bad, enabled = false))
        }
    }

    @Test
    fun `vecchie scorciatoie dinamiche ritirate, mai uguali alle statiche`() {
        assertEquals(listOf("avvia", "pausa_15", "controlla_ora", "pausa_1h", "ferma"), ShortcutPolicy.RETIRED_IDS)
        assertTrue(ShortcutAction.entries.none { it.id in ShortcutPolicy.RETIRED_IDS })
        // Gli id vecchi come azione non fanno nulla.
        for (id in ShortcutPolicy.RETIRED_IDS) assertEquals(ShortcutDecision.Reject, ShortcutPolicy.decide(id, true))
    }

    @Test
    fun `prima configurazione non finita nessuna scorciatoia fa nulla`() {
        for (action in ShortcutAction.entries) for (enabled in listOf(false, true)) {
            assertEquals(
                ShortcutDecision.NoOp(action),
                ShortcutPolicy.decide(action.action, enabled, setupDone = false),
            )
        }
        // Azioni sconosciute restano «nessuna scorciatoia», anche prima della configurazione.
        assertEquals(ShortcutDecision.Reject, ShortcutPolicy.decide(null, enabled = false, setupDone = false))
        assertEquals(
            ShortcutDecision.Reject,
            ShortcutPolicy.decide("android.intent.action.MAIN", enabled = true, setupDone = false),
        )
    }

    @Test
    fun `configurazione finita tabella completa`() {
        assertEquals(
            ShortcutDecision.Execute(ShortcutAction.CHECK_NOW, ShortcutEffect.CHECK_NOW),
            ShortcutPolicy.decide(check, enabled = true, setupDone = true),
        )
        assertEquals(
            ShortcutDecision.Execute(ShortcutAction.CHECK_NOW, ShortcutEffect.START_SERVICE),
            ShortcutPolicy.decide(check, enabled = false, setupDone = true),
        )
        assertEquals(
            ShortcutDecision.Execute(ShortcutAction.PAUSE_1H, ShortcutEffect.SNOOZE_60),
            ShortcutPolicy.decide(pause, enabled = true, setupDone = true),
        )
        assertEquals(ShortcutDecision.NoOp(ShortcutAction.PAUSE_1H), ShortcutPolicy.decide(pause, false, true))
        for (enabled in listOf(false, true)) {
            assertEquals(
                ShortcutDecision.Execute(ShortcutAction.STOP, ShortcutEffect.STOP_SERVICE),
                ShortcutPolicy.decide(stop, enabled, setupDone = true),
            )
        }
    }
}

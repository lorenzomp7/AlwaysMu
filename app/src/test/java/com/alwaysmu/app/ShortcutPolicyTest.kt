package com.alwaysmu.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ShortcutPolicyTest {

    private val all = ShortcutAction.entries

    @Test
    fun `tre azioni con id stabili e rank in ordine di pubblicazione`() {
        assertEquals(
            listOf("controlla_ora" to 0, "pausa_1h" to 1, "ferma" to 2),
            ShortcutAction.entries.map { it.id to it.rank },
        )
        assertEquals(3, ShortcutAction.entries.map { it.id }.toSet().size)
        assertEquals(3, ShortcutAction.entries.map { it.rank }.toSet().size)
    }

    @Test
    fun `parse riconosce solo gli id esatti`() {
        for (action in ShortcutAction.entries) {
            assertEquals(action, ShortcutPolicy.parse(action.id))
        }
        for (bad in listOf(null, "", "PAUSA_1H", "Pausa_1h", "pausa_1h ", " ferma", "pausa", "controlla", "stop")) {
            assertNull("id=$bad", ShortcutPolicy.parse(bad))
        }
    }

    @Test
    fun `le scorciatoie ritirate non sono piu azioni`() {
        assertEquals(listOf("avvia", "pausa_15"), ShortcutPolicy.RETIRED_IDS)
        for (id in ShortcutPolicy.RETIRED_IDS) {
            assertNull(ShortcutPolicy.parse(id))
            assertEquals(ShortcutDecision.Reject, ShortcutPolicy.decide(id, enabled = true))
            assertEquals(ShortcutDecision.Reject, ShortcutPolicy.decide(id, enabled = false))
        }
        // Nessun id attuale coincide con uno ritirato.
        assertTrue(ShortcutAction.entries.none { it.id in ShortcutPolicy.RETIRED_IDS })
    }

    @Test
    fun `mapping effetti completo`() {
        assertEquals(ShortcutEffect.CHECK_NOW, ShortcutPolicy.effectOf(ShortcutAction.CONTROLLA_ORA))
        assertEquals(ShortcutEffect.SNOOZE_60, ShortcutPolicy.effectOf(ShortcutAction.PAUSA_1H))
        assertEquals(ShortcutEffect.STOP_SERVICE, ShortcutPolicy.effectOf(ShortcutAction.FERMA))
        assertEquals(ShortcutEffect.entries.toSet(), ShortcutAction.entries.map { ShortcutPolicy.effectOf(it) }.toSet())
    }

    @Test
    fun `decide a servizio attivo esegue tutte e tre`() {
        for (action in ShortcutAction.entries) {
            assertEquals(
                ShortcutDecision.Execute(action, ShortcutPolicy.effectOf(action)),
                ShortcutPolicy.decide(action.id, enabled = true),
            )
        }
    }

    @Test
    fun `decide a servizio fermo la pausa e un no-op le altre valgono`() {
        assertEquals(
            ShortcutDecision.NoOp(ShortcutAction.PAUSA_1H),
            ShortcutPolicy.decide("pausa_1h", enabled = false),
        )
        assertEquals(
            ShortcutDecision.Execute(ShortcutAction.CONTROLLA_ORA, ShortcutEffect.CHECK_NOW),
            ShortcutPolicy.decide("controlla_ora", enabled = false),
        )
        assertEquals(
            ShortcutDecision.Execute(ShortcutAction.FERMA, ShortcutEffect.STOP_SERVICE),
            ShortcutPolicy.decide("ferma", enabled = false),
        )
    }

    @Test
    fun `decide rifiuta azione sconosciuta o mancante`() {
        for (bad in listOf(null, "", "avvia", "pausa_15", "pausa_60", "FERMA", "boh")) {
            assertEquals("id=$bad", ShortcutDecision.Reject, ShortcutPolicy.decide(bad, enabled = true))
            assertEquals("id=$bad", ShortcutDecision.Reject, ShortcutPolicy.decide(bad, enabled = false))
        }
    }

    @Test
    fun `troncamento al massimo del launcher in ordine di rank`() {
        assertEquals(all, ShortcutPolicy.truncate(all, 3))
        assertEquals(all, ShortcutPolicy.truncate(all, 10))
        assertEquals(
            listOf(ShortcutAction.CONTROLLA_ORA, ShortcutAction.PAUSA_1H),
            ShortcutPolicy.truncate(all, 2),
        )
        assertEquals(listOf(ShortcutAction.CONTROLLA_ORA), ShortcutPolicy.truncate(all, 1))
        assertEquals(emptyList<ShortcutAction>(), ShortcutPolicy.truncate(all, 0))
        assertEquals(emptyList<ShortcutAction>(), ShortcutPolicy.truncate(all, -2))
        // L'ordine di ingresso non conta: vince il rank.
        assertEquals(
            listOf(ShortcutAction.CONTROLLA_ORA, ShortcutAction.PAUSA_1H),
            ShortcutPolicy.truncate(all.reversed(), 2),
        )
        assertEquals(emptyList<ShortcutAction>(), ShortcutPolicy.truncate(emptyList(), 3))
    }
}

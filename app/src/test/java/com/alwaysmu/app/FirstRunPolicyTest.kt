package com.alwaysmu.app

import org.junit.Assert.assertEquals
import org.junit.Test

class FirstRunPolicyTest {

    // ---------- decide: matrice completa setupDone × preferenze salvate ----------

    @Test
    fun `completata o saltata resta nascosta con o senza altre preferenze`() {
        assertEquals(
            FirstRunDecision.HIDE_DONE,
            FirstRunPolicy.decide(setupDone = true, hasAnySavedPreference = false),
        )
        assertEquals(
            FirstRunDecision.HIDE_DONE,
            FirstRunPolicy.decide(setupDone = true, hasAnySavedPreference = true),
        )
    }

    @Test
    fun `in corso si mostra sempre anche con altre preferenze`() {
        // Il false iniziale è scritto alla prima apertura: da lì in poi le
        // preferenze salvate dai setup non devono farla sparire a metà.
        assertEquals(
            FirstRunDecision.SHOW,
            FirstRunPolicy.decide(setupDone = false, hasAnySavedPreference = false),
        )
        assertEquals(
            FirstRunDecision.SHOW,
            FirstRunPolicy.decide(setupDone = false, hasAnySavedPreference = true),
        )
    }

    @Test
    fun `mai vista senza preferenze si mostra, prima installazione`() {
        assertEquals(
            FirstRunDecision.SHOW,
            FirstRunPolicy.decide(setupDone = null, hasAnySavedPreference = false),
        )
    }

    @Test
    fun `mai vista con preferenze e utente precedente, nascosta da segnare completata`() {
        assertEquals(
            FirstRunDecision.HIDE_LEGACY_MARK_DONE,
            FirstRunPolicy.decide(setupDone = null, hasAnySavedPreference = true),
        )
    }

    // ---------- passi: posizioni, avanti, indietro, ripristino ----------

    @Test
    fun `tre passi in ordine con posizioni da uno a tre`() {
        assertEquals(
            listOf(FirstRunStep.APP, FirstRunStep.PERMISSIONS, FirstRunStep.START),
            FirstRunStep.entries,
        )
        assertEquals(listOf(1, 2, 3), FirstRunStep.entries.map { it.position })
    }

    @Test
    fun `avanti app permessi avvio e all ultimo resta l ultimo`() {
        assertEquals(FirstRunStep.PERMISSIONS, FirstRunPolicy.next(FirstRunStep.APP))
        assertEquals(FirstRunStep.START, FirstRunPolicy.next(FirstRunStep.PERMISSIONS))
        assertEquals(FirstRunStep.START, FirstRunPolicy.next(FirstRunStep.START))
    }

    @Test
    fun `indietro avvio permessi app e al primo resta il primo`() {
        assertEquals(FirstRunStep.PERMISSIONS, FirstRunPolicy.previous(FirstRunStep.START))
        assertEquals(FirstRunStep.APP, FirstRunPolicy.previous(FirstRunStep.PERMISSIONS))
        assertEquals(FirstRunStep.APP, FirstRunPolicy.previous(FirstRunStep.APP))
    }

    @Test
    fun `avanti e indietro sono inversi sui passi interni`() {
        for (step in FirstRunStep.entries) {
            if (step != FirstRunStep.START) {
                assertEquals(step, FirstRunPolicy.previous(FirstRunPolicy.next(step)))
            }
            if (step != FirstRunStep.APP) {
                assertEquals(step, FirstRunPolicy.next(FirstRunPolicy.previous(step)))
            }
        }
    }

    @Test
    fun `ripristino dai nomi esatti dell enum`() {
        for (step in FirstRunStep.entries) {
            assertEquals(step, FirstRunPolicy.restore(step.name))
        }
        assertEquals(FirstRunStep.APP, FirstRunPolicy.restore("APP"))
        assertEquals(FirstRunStep.PERMISSIONS, FirstRunPolicy.restore("PERMISSIONS"))
        assertEquals(FirstRunStep.START, FirstRunPolicy.restore("START"))
    }

    @Test
    fun `ripristino nullo o sconosciuto riparte dal primo passo`() {
        for (bad in listOf(null, "", "app", "App", " APP", "APP ", "DONE", "1", "PERMISSION")) {
            assertEquals("name=$bad", FirstRunStep.APP, FirstRunPolicy.restore(bad))
        }
    }
}

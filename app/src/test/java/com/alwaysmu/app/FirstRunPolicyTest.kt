package com.alwaysmu.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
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
    fun `indietro avvio permessi app e dal primo si chiude`() {
        assertEquals(FirstRunStep.PERMISSIONS, FirstRunPolicy.back(FirstRunStep.START))
        assertEquals(FirstRunStep.APP, FirstRunPolicy.back(FirstRunStep.PERMISSIONS))
        // D3: «Indietro» al primo passo non dà un passo, la guida si chiude senza segnarla.
        assertNull(FirstRunPolicy.back(FirstRunStep.APP))
    }

    @Test
    fun `due volte indietro dall avvio arriva al primo passo`() {
        val once = FirstRunPolicy.back(FirstRunStep.START)!!
        assertEquals(FirstRunStep.APP, FirstRunPolicy.back(once))
    }

    @Test
    fun `avanti e indietro sono inversi sui passi interni`() {
        for (step in FirstRunStep.entries) {
            if (step != FirstRunStep.START) {
                assertEquals(step, FirstRunPolicy.back(FirstRunPolicy.next(step)))
            }
            if (step != FirstRunStep.APP) {
                assertEquals(step, FirstRunPolicy.next(FirstRunPolicy.back(step)!!))
            }
        }
    }

    @Test
    fun `il pulsante indietro non c e al primo passo`() {
        assertFalse(FirstRunPolicy.showBack(FirstRunStep.APP))
        assertTrue(FirstRunPolicy.showBack(FirstRunStep.PERMISSIONS))
        assertTrue(FirstRunPolicy.showBack(FirstRunStep.START))
    }

    // ---------- apertura e pulsante principale ----------

    @Test
    fun `la guida si apre solo se mostrare e non in ripristino`() {
        assertTrue(FirstRunPolicy.shouldLaunch(FirstRunDecision.SHOW, restoring = false))
        assertFalse(FirstRunPolicy.shouldLaunch(FirstRunDecision.SHOW, restoring = true))
        assertFalse(FirstRunPolicy.shouldLaunch(FirstRunDecision.HIDE_DONE, restoring = false))
        assertFalse(FirstRunPolicy.shouldLaunch(FirstRunDecision.HIDE_LEGACY_MARK_DONE, restoring = false))
        assertFalse(FirstRunPolicy.shouldLaunch(FirstRunDecision.HIDE_DONE, restoring = true))
    }

    @Test
    fun `ai primi due passi il principale e avanti con servizio fermo o attivo`() {
        for (enabled in listOf(false, true)) {
            assertEquals(FirstRunPrimary.NEXT, FirstRunPolicy.primary(FirstRunStep.APP, enabled))
            assertEquals(FirstRunPrimary.NEXT, FirstRunPolicy.primary(FirstRunStep.PERMISSIONS, enabled))
        }
    }

    @Test
    fun `all ultimo passo il principale avvia se fermo e finisce se attivo`() {
        assertEquals(FirstRunPrimary.START, FirstRunPolicy.primary(FirstRunStep.START, serviceEnabled = false))
        assertEquals(FirstRunPrimary.DONE, FirstRunPolicy.primary(FirstRunStep.START, serviceEnabled = true))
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

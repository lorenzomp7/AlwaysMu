package com.alwaysmu.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SectionCollapsePolicyTest {

    // ---------- sezioni: id e chiavi stabili ----------

    @Test
    fun `tre sezioni in ordine con id stabili`() {
        assertEquals(
            listOf(
                CollapsibleSection.SERVICE_ADVANCED,
                CollapsibleSection.COMPANION,
                CollapsibleSection.DIAGNOSTICS,
            ),
            CollapsibleSection.entries,
        )
        assertEquals(
            listOf("service_advanced", "companion", "diagnostics"),
            CollapsibleSection.entries.map { it.id },
        )
    }

    @Test
    fun `chiavi preferenze stabili per sezione`() {
        assertEquals(
            "section_expanded_service_advanced",
            SectionCollapsePolicy.prefKey(CollapsibleSection.SERVICE_ADVANCED),
        )
        assertEquals(
            "section_expanded_companion",
            SectionCollapsePolicy.prefKey(CollapsibleSection.COMPANION),
        )
        assertEquals(
            "section_expanded_diagnostics",
            SectionCollapsePolicy.prefKey(CollapsibleSection.DIAGNOSTICS),
        )
        // Chiavi tutte diverse: lo stato di una sezione non tocca le altre.
        assertEquals(
            CollapsibleSection.entries.size,
            CollapsibleSection.entries.map { SectionCollapsePolicy.prefKey(it) }.toSet().size,
        )
    }

    // ---------- resolve: precedenza ripristinato > salvato > attiva > default ----------

    @Test
    fun `default collassato senza stato ne configurazione attiva`() {
        for (section in CollapsibleSection.entries) {
            assertFalse(
                "$section",
                SectionCollapsePolicy.resolve(section, restored = null, saved = null, hasActiveConfig = false),
            )
        }
    }

    @Test
    fun `configurazione attiva espande solo senza stato salvato`() {
        for (section in listOf(CollapsibleSection.SERVICE_ADVANCED, CollapsibleSection.COMPANION)) {
            assertTrue(
                "$section",
                SectionCollapsePolicy.resolve(section, restored = null, saved = null, hasActiveConfig = true),
            )
        }
    }

    @Test
    fun `diagnostica mai attiva parte sempre collassata senza stato`() {
        assertFalse(
            SectionCollapsePolicy.resolve(
                CollapsibleSection.DIAGNOSTICS, restored = null, saved = null, hasActiveConfig = true,
            ),
        )
    }

    @Test
    fun `stato salvato vince sulla configurazione attiva`() {
        for (section in CollapsibleSection.entries) {
            // Collassata a mano con opzioni attive: resta collassata.
            assertFalse(
                "$section salvato=false attiva=true",
                SectionCollapsePolicy.resolve(section, restored = null, saved = false, hasActiveConfig = true),
            )
            // Espansa a mano senza opzioni attive: resta espansa.
            assertTrue(
                "$section salvato=true attiva=false",
                SectionCollapsePolicy.resolve(section, restored = null, saved = true, hasActiveConfig = false),
            )
        }
    }

    @Test
    fun `stato ripristinato vince su salvato e configurazione attiva`() {
        for (section in CollapsibleSection.entries) {
            assertTrue(
                "$section ripristinato=true",
                SectionCollapsePolicy.resolve(section, restored = true, saved = false, hasActiveConfig = false),
            )
            assertFalse(
                "$section ripristinato=false",
                SectionCollapsePolicy.resolve(section, restored = false, saved = true, hasActiveConfig = true),
            )
        }
    }

    @Test
    fun `matrice completa della precedenza`() {
        // restored ?: saved ?: (attiva e non diagnostica), per ogni combinazione.
        for (section in CollapsibleSection.entries) {
            for (restored in listOf(null, true, false)) {
                for (saved in listOf(null, true, false)) {
                    for (active in listOf(true, false)) {
                        val expected = restored ?: saved
                            ?: (section != CollapsibleSection.DIAGNOSTICS && active)
                        assertEquals(
                            "$section restored=$restored saved=$saved active=$active",
                            expected,
                            SectionCollapsePolicy.resolve(section, restored, saved, active),
                        )
                    }
                }
            }
        }
    }

    // ---------- toggle ----------

    @Test
    fun `toggle inverte lo stato ed e il proprio inverso`() {
        assertTrue(SectionCollapsePolicy.toggle(false))
        assertFalse(SectionCollapsePolicy.toggle(true))
        for (expanded in listOf(true, false)) {
            assertEquals(expanded, SectionCollapsePolicy.toggle(SectionCollapsePolicy.toggle(expanded)))
        }
    }

    // ---------- parsing degli id ripristinati ----------

    @Test
    fun `fromId riconosce solo gli id esatti`() {
        for (section in CollapsibleSection.entries) {
            assertEquals(section, SectionCollapsePolicy.fromId(section.id))
        }
        for (bad in listOf(null, "", "service", "SERVICE_ADVANCED", " companion", "companion ", "diag")) {
            assertNull("id=$bad", SectionCollapsePolicy.fromId(bad))
        }
    }

    @Test
    fun `parseExpandedIds ignora sconosciuti duplicati e null`() {
        assertEquals(emptySet<CollapsibleSection>(), SectionCollapsePolicy.parseExpandedIds(null))
        assertEquals(emptySet<CollapsibleSection>(), SectionCollapsePolicy.parseExpandedIds(emptyList()))
        assertEquals(
            setOf(CollapsibleSection.SERVICE_ADVANCED, CollapsibleSection.DIAGNOSTICS),
            SectionCollapsePolicy.parseExpandedIds(
                listOf("service_advanced", "sconosciuta", null, "diagnostics", "service_advanced", ""),
            ),
        )
        assertEquals(
            CollapsibleSection.entries.toSet(),
            SectionCollapsePolicy.parseExpandedIds(CollapsibleSection.entries.map { it.id }),
        )
    }

    // ---------- mappatura prima configurazione ----------

    @Test
    fun `prima configurazione non espande nessuna sezione`() {
        // App e permessi puntano a sezioni mai collassate, l'avvio non naviga.
        assertNull(SectionCollapsePolicy.sectionForFirstRunStep(FirstRunStep.APP))
        assertNull(SectionCollapsePolicy.sectionForFirstRunStep(FirstRunStep.PERMISSIONS))
        assertNull(SectionCollapsePolicy.sectionForFirstRunStep(FirstRunStep.START))
        for (step in FirstRunStep.entries) {
            assertNull("$step", SectionCollapsePolicy.sectionForFirstRunStep(step))
        }
    }
}

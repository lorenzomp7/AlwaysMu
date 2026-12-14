package com.alwaysmu.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SectionCollapsePolicyTest {

    // ---------- sezione: id e chiave stabili ----------

    @Test
    fun `una sola sezione con id e chiave stabili`() {
        assertEquals(listOf(CollapsibleSection.ADVANCED), CollapsibleSection.entries)
        assertEquals("service_advanced", CollapsibleSection.ADVANCED.id)
        assertEquals(
            "section_expanded_service_advanced",
            SectionCollapsePolicy.prefKey(CollapsibleSection.ADVANCED),
        )
    }

    // ---------- resolve: precedenza ripristinato > salvato > ripiegata ----------

    @Test
    fun `ripiegata di default senza stato`() {
        assertFalse(SectionCollapsePolicy.resolve(restored = null, saved = null))
    }

    @Test
    fun `stato salvato vince senza stato ripristinato`() {
        assertTrue(SectionCollapsePolicy.resolve(restored = null, saved = true))
        assertFalse(SectionCollapsePolicy.resolve(restored = null, saved = false))
    }

    @Test
    fun `stato ripristinato vince sul salvato`() {
        assertTrue(SectionCollapsePolicy.resolve(restored = true, saved = false))
        assertFalse(SectionCollapsePolicy.resolve(restored = false, saved = true))
        assertTrue(SectionCollapsePolicy.resolve(restored = true, saved = true))
        assertFalse(SectionCollapsePolicy.resolve(restored = false, saved = false))
        assertTrue(SectionCollapsePolicy.resolve(restored = true, saved = null))
        assertFalse(SectionCollapsePolicy.resolve(restored = false, saved = null))
    }

    @Test
    fun `matrice completa della precedenza`() {
        // restored ?: saved ?: false, per ogni combinazione di null, true, false.
        for (restored in listOf(null, true, false)) {
            for (saved in listOf(null, true, false)) {
                assertEquals(
                    "restored=$restored saved=$saved",
                    restored ?: saved ?: false,
                    SectionCollapsePolicy.resolve(restored, saved),
                )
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
    fun `fromId riconosce solo l'id esatto`() {
        assertEquals(CollapsibleSection.ADVANCED, SectionCollapsePolicy.fromId("service_advanced"))
        // Id delle vecchie sezioni Risveglio e Diagnostica: non esistono più.
        for (bad in listOf(
            null, "", "companion", "diagnostics", "service", "SERVICE_ADVANCED",
            " service_advanced", "service_advanced ", "advanced", "xservice_advanced",
        )) {
            assertNull("id=$bad", SectionCollapsePolicy.fromId(bad))
        }
    }

    @Test
    fun `parseExpandedIds ignora vecchi sconosciuti duplicati e null`() {
        assertEquals(emptySet<CollapsibleSection>(), SectionCollapsePolicy.parseExpandedIds(null))
        assertEquals(emptySet<CollapsibleSection>(), SectionCollapsePolicy.parseExpandedIds(emptyList()))
        // Un salvataggio vecchio con Risveglio e Diagnostica aperte non apre nulla.
        assertEquals(
            emptySet<CollapsibleSection>(),
            SectionCollapsePolicy.parseExpandedIds(listOf("companion", "diagnostics", "sconosciuta", null, "")),
        )
        assertEquals(
            setOf(CollapsibleSection.ADVANCED),
            SectionCollapsePolicy.parseExpandedIds(
                listOf("service_advanced", "companion", null, "diagnostics", "service_advanced", ""),
            ),
        )
    }

    // ---------- mappatura prima configurazione ----------

    @Test
    fun `prima configurazione apre Avanzate solo al passo permessi`() {
        // App sta in vista, i permessi stanno dentro «Avanzate», l'avvio non naviga.
        assertNull(SectionCollapsePolicy.sectionForFirstRunStep(FirstRunStep.APP))
        assertEquals(
            CollapsibleSection.ADVANCED,
            SectionCollapsePolicy.sectionForFirstRunStep(FirstRunStep.PERMISSIONS),
        )
        assertNull(SectionCollapsePolicy.sectionForFirstRunStep(FirstRunStep.START))
    }
}

package com.alwaysmu.app

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Prove del QA sul gruppo 6 (voci 61, 66, 67): decisioni di Lorenzo del 14/12/2026 sui testi
 * (D2-a, D2-b, D2-e), tabella delle 49 stringhe di docs/testi.md coerente con strings.xml,
 * casi limite della colonna, della vibrazione e dell'icona di stato.
 */
class QaG6TestiEAspettoTest {

    private val xml = File("src/main/res/values/strings.xml").readText()
    private val testiMd = File("../docs/testi.md").readText()

    private fun value(name: String): String {
        val m = Regex("<string name=\"$name\">(.*?)</string>", RegexOption.DOT_MATCHES_ALL).find(xml)
        return requireNotNull(m) { name }.groupValues[1].replace("\\'", "'")
    }

    private fun allValues(): Map<String, String> =
        Regex("<string name=\"([a-z0-9_]+)\"[^>]*>(.*?)</string>", RegexOption.DOT_MATCHES_ALL)
            .findAll(xml).associate { it.groupValues[1] to it.groupValues[2].replace("\\'", "'") }

    // --- Decisioni di Lorenzo (voce 61) ---

    @Test
    fun `D2-b controllo al posto di servizio e spento`() {
        assertEquals("Come funziona il controllo", value("section_service"))
        assertEquals("Controllo fermato", value("status_service_stopped"))
        assertEquals("Fermo", value("tile_subtitle_off"))
        assertEquals("AlwaysMu fermo. Tocca per avviarlo", value("tile_content_off"))
        // «servizio» resta solo dove descrive il servizio multimediale di un'altra app (compatibilità).
        for ((name, text) in allValues()) {
            if (name.startsWith("compat_detail_")) continue
            assertFalse("$name: $text", Regex("\\b[Ss]ervizio\\b").containsMatchIn(text))
        }
    }

    @Test
    fun `D2-e la frase della voce 24 nelle due note sull'audio come chiamata`() {
        assertEquals(
            "Porta l'app in primo piano: evita che l'audio esca come una chiamata.",
            value("open_app_first_note"),
        )
        assertTrue(value("device_open_first_note").startsWith("Utile se su questo dispositivo l'audio esce come una chiamata."))
        for ((name, text) in allValues()) {
            assertFalse("$name: $text", text.contains("audio \"chiuso\"") || text.contains("audio «chiuso»"))
        }
    }

    @Test
    fun `D2-a maschile ovunque nelle stringhe`() {
        for ((name, text) in allValues()) {
            assertFalse("$name: $text", Regex("AlwaysMu (aggiornata|fermata|avviata|spenta|attivata)").containsMatchIn(text))
        }
    }

    @Test
    fun `nessun ogni 30 secondi nelle stringhe e nel README`() {
        for ((name, text) in allValues()) assertFalse(name, text.lowercase().contains("ogni 30 secondi"))
        assertFalse(File("../README.md").readText().lowercase().contains("ogni 30 secondi"))
    }

    @Test
    fun `nessun simbolo da leggere nelle stringhe`() {
        for ((name, text) in allValues()) {
            for (c in "●○✓⚠⋮") assertFalse("$name contiene $c", text.contains(c))
        }
    }

    @Test
    fun `nessuna parentesi nelle stringhe tranne i formati tecnici del dispositivo`() {
        for ((name, text) in allValues()) {
            if (name.startsWith("device_label_")) continue
            assertFalse("$name: $text", text.contains("(") || text.contains(")"))
        }
    }

    // --- Tabella delle 49 stringhe in docs/testi.md ---

    private fun righeTabella(): List<List<String>> {
        val dopo = testiMd.substringAfter("## Le 49 stringhe di partenza")
        val tabella = dopo.substringBefore("\n## ")
        return tabella.lines()
            .filter { it.startsWith("| ") && !it.startsWith("| #") && !it.startsWith("|---") }
            .map { r -> r.trim().trim('|').split("|").map { it.trim() } }
    }

    @Test
    fun `la tabella copre i numeri da 1 a 49 una sola volta`() {
        val numeri = mutableListOf<Int>()
        for (r in righeTabella()) {
            val n = r[0]
            if (n.contains("-")) {
                val (a, b) = n.split("-").map { it.toInt() }
                numeri += (a..b)
            } else numeri += n.toInt()
        }
        assertEquals((1..49).toList(), numeri)
    }

    @Test
    fun `ogni riga della tabella con una stringa ancora presente cita testi veri`() {
        val tutte = allValues()
        for (r in righeTabella()) {
            val nome = Regex("`([a-z0-9_]+)`").find(r[1])?.groupValues?.get(1) ?: continue
            val oggi = r[3]
            if (oggi.startsWith("tolta") || oggi.startsWith("tolte")) {
                assertFalse("$nome tolta ma presente", tutte.containsKey(nome))
            } else if (!oggi.startsWith("invariat") && !oggi.contains("`")) {
                // Riga con un nuovo testo scritto: sta in strings.xml alla lettera.
                val atteso = oggi.substringBefore(" (").substringBefore(", con ").substringBefore(", nota ")
                val reale = tutte[nome]
                assertTrue("$nome non esiste più", reale != null)
                assertTrue("$nome: «$atteso» non è in strings.xml («$reale»)", reale!!.contains(atteso))
            } else if (oggi.startsWith("invariat")) {
                assertTrue("$nome invariata ma assente", tutte.containsKey(nome))
            }
        }
    }

    @Test
    fun `i nomi nuovi citati nella tabella esistono`() {
        val tutte = allValues()
        for (r in righeTabella()) {
            if (r[3].startsWith("tolt")) continue
            for (m in Regex("`([a-z0-9][a-z0-9_]+)`").findAll(r[3])) {
                assertTrue("${m.groupValues[1]} (riga ${r[0]})", tutte.containsKey(m.groupValues[1]))
            }
        }
    }

    // --- Colonna, vibrazione, icona: casi limite ---

    @Test
    fun `colonna un pixel oltre il massimo viene limitata`() {
        assertEquals(1575, ContentColumnWidth.capped(availablePx = 1576, maxPx = 1575, bounded = true))
        assertNull(ContentColumnWidth.capped(availablePx = 0, maxPx = 1575, bounded = true))
        assertNull(ContentColumnWidth.capped(availablePx = 2000, maxPx = -1, bounded = true))
    }

    @Test
    fun `colonna mai piu larga dello spazio disponibile`() {
        for (avail in listOf(1, 360, 1000, 1575, 1576, 2400, 5000)) {
            val c = ContentColumnWidth.capped(avail, 1575, true)
            assertTrue("avail $avail → $c", c == null || c <= avail)
        }
    }

    @Test
    fun `vibrazione per ogni sdk da 26 a 36`() {
        for (sdk in 26..36) {
            assertEquals(ConfirmHaptic.NONE, ConfirmHapticPolicy.decide(sdk, false))
            val on = ConfirmHapticPolicy.decide(sdk, true)
            assertEquals("sdk $sdk", if (sdk >= 30) ConfirmHaptic.CONFIRM else ConfirmHaptic.LIGHT, on)
        }
    }

    @Test
    fun `segnaposto vuoto da solo non e uno stato di riproduzione`() {
        assertFalse(StatusIconPolicy.matchesFormat(" avviata", "%1\$s avviata"))
        assertFalse(StatusIconPolicy.matchesFormat(" in riproduzione", "%1\$s in riproduzione"))
        assertFalse(StatusIconPolicy.isPlayingStatus("", listOf("%1\$s avviata")))
    }

    @Test
    fun `con le animazioni spente l'icona non e mai la spunta`() {
        for (playing in listOf(true, false)) {
            assertEquals(StatusIcon.ACTIVE, StatusIconPolicy.icon(true, playing, animationsOn = false))
        }
        assertEquals(StatusIcon.STOPPED, StatusIconPolicy.icon(false, true, animationsOn = true))
        assertEquals(StatusIcon.PLAYING, StatusIconPolicy.icon(true, true, animationsOn = true))
    }

    @Test
    fun `animazioni di sistema con scala negativa o minuscola`() {
        assertFalse(StatusIconPolicy.animationsOn(-1f))
        assertTrue(StatusIconPolicy.animationsOn(0.1f))
        assertTrue(StatusIconPolicy.animationsOn(10f))
    }

    @Test
    fun `spunta mai se lo stato di partenza e sconosciuto`() {
        assertFalse(StatusIconPolicy.animateCheck(null, true, true))
        assertFalse(StatusIconPolicy.animateCheck(true, true, true))
        assertFalse(StatusIconPolicy.animateCheck(false, false, true))
        assertTrue(StatusIconPolicy.animateCheck(false, true, true))
    }

    @Test
    fun `pezzi fissi dopo un segnaposto in ordine e senza sovrapporsi`() {
        val f = "%1\$s-X-%2\$s"
        assertTrue(StatusIconPolicy.matchesFormat("a-X-b", f))
        assertFalse(StatusIconPolicy.matchesFormat("-X-a", f))
        assertFalse(StatusIconPolicy.matchesFormat("a-X-", f))
    }
}

package com.alwaysmu.app

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Test

/** Testi imposti dall'Excel (voci 25 e 18), fissati sul file delle risorse. */
class StringheImposteTest {

    private val xml = File("src/main/res/values/strings.xml").readText()

    private fun value(name: String): String {
        val m = Regex("<string name=\"$name\">(.*?)</string>", RegexOption.DOT_MATCHES_ALL).find(xml)
        return requireNotNull(m) { name }.groupValues[1]
    }

    @Test
    fun `pulsanti della domanda alla connessione`() {
        assertEquals("Avvia musica", value("ask_play"))
        assertEquals("Non ora", value("ask_skip"))
        assertEquals("Apri app", value("ask_open"))
    }

    @Test
    fun `scelta per profilo e stato di risparmio`() {
        assertEquals("Automatico", value("device_ask_auto"))
        assertEquals("Chiedi", value("device_ask_ask"))
        assertEquals("Risparmio: in attesa di un dispositivo", value("status_saving_wait"))
    }
}

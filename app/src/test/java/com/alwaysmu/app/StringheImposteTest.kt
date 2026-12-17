package com.alwaysmu.app

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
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

    @Test
    fun `voce 42 etichette dell'Excel`() {
        assertEquals("comandabile senza aprirla", value("app_picker_commandable"))
        assertEquals("App musicale predefinita del telefono", value("default_music_app"))
        assertTrue(value("default_music_app_resolved").startsWith("App musicale predefinita del telefono"))
    }

    @Test
    fun `voce 33 testi della pagina da aprire`() {
        assertEquals("Pagina da aprire", value("browser_url_hint"))
        assertEquals(
            "Usa un indirizzo http o https: gli altri schemi non sono accettati.",
            value("browser_url_error_scheme"),
        )
        assertTrue(value("compat_brave_note").contains("e poi preme Play"))
    }

    @Test
    fun `voce 42 etichetta della voce predefinita nel catalogo interno`() {
        assertEquals("App musicale predefinita del telefono", MusicApp.DEFAULT.label)
    }

    @Test
    fun `voce 40 nome dell'opzione e limite dei dati di utilizzo`() {
        assertEquals("Dopo l\\'avvio torna alla Home", value("home_return"))
        assertEquals("Dopo l\\'avvio torna alla Home: %1\$s", value("device_home"))
        val limite = "senza l\\'accesso ai dati di utilizzo"
        assertTrue(value("home_return_note").contains(limite))
        assertTrue(value("device_home_note").contains(limite))
    }

    @Test
    fun `voce 61 etichette di altre voci tenute com'e`() {
        assertEquals("Personalizza", value("interval_custom"))
        assertEquals("Niente", value("device_empty_nothing"))
        assertEquals("Dispositivi", value("devices_title"))
        assertEquals("In attesa di cuffie o auto", value("status_wait_output"))
        assertEquals("Avvio", value("channel_launch_fallback_name"))
    }

    @Test
    fun `voce 38 etichetta dell'opzione e stato con telefono bloccato`() {
        assertEquals("Accendi lo schermo per aprire l\\'app", value("launch_bridge"))
        assertTrue(value("status_no_music_locked").startsWith("Telefono bloccato"))
    }
}

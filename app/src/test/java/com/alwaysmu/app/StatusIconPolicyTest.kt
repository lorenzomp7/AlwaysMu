package com.alwaysmu.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StatusIconPolicyTest {

    /** Gli stessi testi di strings.xml usati da StatusPanel. */
    private val formats = listOf(
        "Musica in riproduzione",
        "%1\$s in riproduzione",
        "Musica in riproduzione. Pausa di AlwaysMu fino alle %1\$s",
        "Musica in riproduzione. Pausa di AlwaysMu fino alla connessione",
        "%1\$s avviata",
        "%1\$s avviata. L'audio usciva come una chiamata: la prossima volta apro prima l'app",
    )

    @Test
    fun `icona sempre presente, attivo o fermo`() {
        assertEquals(StatusIcon.ACTIVE, StatusIconPolicy.icon(enabled = true, playing = false, animationsOn = true))
        assertEquals(StatusIcon.STOPPED, StatusIconPolicy.icon(enabled = false, playing = false, animationsOn = true))
        assertEquals(StatusIcon.STOPPED, StatusIconPolicy.icon(enabled = false, playing = true, animationsOn = true))
    }

    @Test
    fun `spunta in riproduzione, nessuna spunta con le animazioni spente`() {
        assertEquals(StatusIcon.PLAYING, StatusIconPolicy.icon(enabled = true, playing = true, animationsOn = true))
        assertEquals(StatusIcon.ACTIVE, StatusIconPolicy.icon(enabled = true, playing = true, animationsOn = false))
    }

    @Test
    fun `animazione solo al passaggio a in riproduzione`() {
        assertTrue(StatusIconPolicy.animateCheck(previousPlaying = false, playing = true, animationsOn = true))
        // Già in riproduzione, primo stato visto dopo l'apertura, animazioni spente: no.
        assertFalse(StatusIconPolicy.animateCheck(previousPlaying = true, playing = true, animationsOn = true))
        assertFalse(StatusIconPolicy.animateCheck(previousPlaying = null, playing = true, animationsOn = true))
        assertFalse(StatusIconPolicy.animateCheck(previousPlaying = false, playing = true, animationsOn = false))
        assertFalse(StatusIconPolicy.animateCheck(previousPlaying = false, playing = false, animationsOn = true))
    }

    @Test
    fun `stati in riproduzione riconosciuti dai testi`() {
        for (playing in listOf(
            "Musica in riproduzione",
            "Spotify in riproduzione",
            "YouTube Music in riproduzione · Volume fisso su questo dispositivo: AlwaysMu non può cambiarlo",
            "Musica in riproduzione. Pausa di AlwaysMu fino alle 18:30",
            "Spotify avviata",
        )) {
            assertTrue(playing, StatusIconPolicy.isPlayingStatus(playing, formats))
        }
        for (other in listOf(
            "Nessuna musica dopo il play su Spotify",
            "In attesa di cuffie o auto",
            "Risparmio: in attesa di un dispositivo",
            "Nessuna musica: apro Spotify…",
            " in riproduzione",
            "",
        )) {
            assertFalse(other, StatusIconPolicy.isPlayingStatus(other, formats))
        }
    }

    @Test
    fun `formato con e senza segnaposto`() {
        assertTrue(StatusIconPolicy.matchesFormat("Musica in riproduzione", "Musica in riproduzione"))
        assertFalse(StatusIconPolicy.matchesFormat("Musica in riproduzione!", "Musica in riproduzione"))
        assertTrue(StatusIconPolicy.matchesFormat("Tidal avviata", "%1\$s avviata"))
        assertFalse(StatusIconPolicy.matchesFormat("avviata", "%1\$s avviata"))
    }
}

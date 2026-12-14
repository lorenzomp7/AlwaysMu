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
        "%1\$s avviata. Per le cuffie %2\$s apro prima l'app: l'audio usciva come chiamata",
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
            "YouTube Music in riproduzione · Volume fisso su questo dispositivo: regolalo dal dispositivo stesso",
            "Musica in riproduzione. Pausa di AlwaysMu fino alle 18:30",
            "Spotify avviata",
            // Due segnaposto (status_started_learned): app e tipo d'uscita.
            "Spotify avviata. Per le cuffie Bluetooth apro prima l'app: l'audio usciva come chiamata",
        )) {
            assertTrue(playing, StatusIconPolicy.isPlayingStatus(playing, formats))
        }
        for (other in listOf(
            "Nessuna musica dopo il play su Spotify",
            "In attesa di cuffie o auto",
            "Risparmio: in attesa di un dispositivo",
            "Nessuna musica: apro Spotify…",
            " in riproduzione",
            // Fisso diverso o tipo d'uscita mancante: non è lo stesso testo.
            "Spotify avviata. Per le auto Bluetooth apro prima l'app: l'audio usciva come chiamata",
            "Spotify avviata. Per le cuffie apro prima l'app: l'audio usciva come chiamata",
            "Spotify avviata. Per le cuffie Bluetooth apro prima l'app",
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
        val two = "%1\$s avviata. Per le cuffie %2\$s apro prima l'app"
        assertTrue(StatusIconPolicy.matchesFormat("Tidal avviata. Per le cuffie jack apro prima l'app", two))
        assertFalse(StatusIconPolicy.matchesFormat("Tidal avviata. Per le cuffie  apro prima l'app", two))
        assertFalse(StatusIconPolicy.matchesFormat("Tidal avviata. Per le auto jack apro prima l'app", two))
        assertFalse(StatusIconPolicy.matchesFormat("Tidal avviata. Per le cuffie jack apro prima", two))
    }

    @Test
    fun `animazioni accese solo con scala maggiore di zero`() {
        assertFalse(StatusIconPolicy.animationsOn(0f))
        assertTrue(StatusIconPolicy.animationsOn(0.5f))
        assertTrue(StatusIconPolicy.animationsOn(1f))
    }

    /** Come StatusPanel.refreshIcon: lastPlaying riparte da null, la spunta si anima a ogni ripartenza. */
    private fun animazioni(sequenza: List<Boolean?>, animationsOn: Boolean): List<Int> {
        var last: Boolean? = null
        val animate = mutableListOf<Int>()
        sequenza.forEachIndexed { i, playing ->
            if (playing == null) {
                last = null
            } else {
                if (StatusIconPolicy.animateCheck(last, playing, animationsOn)) animate += i
                last = playing
            }
        }
        return animate
    }

    @Test
    fun `spunta una volta per ogni ripartenza`() {
        // null = riquadro riaperto o controllo fermo: lo stato di prima non si conosce.
        val seq = listOf<Boolean?>(null, true, true, false, true, true)
        assertEquals(listOf(4), animazioni(seq, animationsOn = true))
        assertEquals(listOf(2), animazioni(listOf(false, false, true, true, null, true), animationsOn = true))
        assertEquals(listOf(1, 4), animazioni(listOf<Boolean?>(false, true, true, false, true), animationsOn = true))
    }

    @Test
    fun `con le animazioni spente la spunta non parte mai`() {
        assertEquals(emptyList<Int>(), animazioni(listOf<Boolean?>(false, true, false, true), animationsOn = false))
    }
}

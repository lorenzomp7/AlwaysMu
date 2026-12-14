package com.alwaysmu.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Play dalla notifica multimediale (Piano N° 12): classificazione fail-closed. */
class NotificationPlayPolicyTest {

    private val pkg = "com.spotify.music"

    private fun action(
        title: String? = "Play",
        iconName: String? = null,
        hasIntent: Boolean = true,
        creatorMatches: Boolean = true,
        hasRemoteInput: Boolean = false,
    ) = NotificationActionCandidate(title, iconName, hasIntent, creatorMatches, hasRemoteInput)

    private fun media(vararg actions: NotificationActionCandidate, forPkg: String = pkg) =
        NotificationCandidate(forPkg, isMedia = true, actions = actions.toList())

    private fun pick(vararg notifications: NotificationCandidate) =
        NotificationPlayPolicy.pickActionIndex(notifications.toList(), pkg)

    // ---------- Titoli Play esatti ----------

    @Test
    fun `tutti i titoli Play della whitelist`() {
        val titles = listOf(
            "play", "resume", "riproduci", "riprendi", "avvia riproduzione",
            "reproducir", "reanudar", "lecture", "reprendre",
            "wiedergabe", "abspielen", "fortsetzen",
            "reproduzir", "retomar", "afspelen", "hervatten", "▶",
        )
        for (title in titles) {
            assertEquals(title, 0 to 0, pick(media(action(title = title))))
        }
    }

    @Test
    fun `normalizzazione maiuscole spazi accenti e selettore di variazione`() {
        assertEquals(0 to 0, pick(media(action(title = "  PLAY  "))))
        assertEquals(0 to 0, pick(media(action(title = "Avvia   Riproduzione"))))
        assertEquals(0 to 0, pick(media(action(title = "Ríproduci"))))
        assertEquals(0 to 0, pick(media(action(title = "▶️"))))
        assertEquals(0 to 0, pick(media(action(title = "\tResume\n"))))
    }

    @Test
    fun `sottostringhe e titoli composti respinti`() {
        val titles = listOf(
            "Play next", "Replay", "Google Play", "Play playlist", "Play/Pause",
            "Play-Pause", "Next", "Previous", "Stop", "Shuffle", "Play all",
            "Riproduci tutto", "Resume playback", "▶ Play", "Play ▶",
        )
        // Con l'icona Play candidati solo i titoli senza parole vietate.
        val withIcon = setOf("Resume playback", "▶ Play", "Play ▶")
        for (title in titles) {
            assertNull(title, pick(media(action(title = title))))
            val expected = if (title in withIcon) 0 to 0 else null
            assertEquals(title, expected, pick(media(action(title = title, iconName = "ic_play_arrow"))))
        }
    }

    @Test
    fun `titolo non riconosciuto con icona Play - candidato`() {
        for (title in listOf("Odtwórz", "再生", "Resume playback", "▶ Play")) {
            assertEquals(title, 0 to 0, pick(media(action(title = title, iconName = "ic_play_arrow"))))
            // Senza icona Play il titolo ignoto non basta mai.
            assertNull(title, pick(media(action(title = title))))
            assertNull(title, pick(media(action(title = title, iconName = "ic_something"))))
        }
    }

    @Test
    fun `titolo con parola vietata e icona Play respinto`() {
        val titles = listOf(
            "Play next", "Replay", "Google Play", "Play playlist", "Play all", "Riproduci tutto",
            "Shuffle play", "Play/Pause", "Riproduci tutti", "Successivo", "Precedente", "Casuale", "Ripeti",
        )
        for (title in titles) {
            assertNull(title, pick(media(action(title = title, iconName = "ic_play_arrow"))))
        }
    }

    @Test
    fun `limiti di titolo e icona con icona Play`() {
        val title64 = "Reproducir ya" + "x".repeat(51)
        assertEquals(64, title64.length)
        assertEquals(0 to 0, pick(media(action(title = title64, iconName = "ic_play_arrow"))))
        assertNull(pick(media(action(title = title64 + "x", iconName = "ic_play_arrow"))))
        val icon128 = "play_" + "x".repeat(123)
        assertEquals(128, icon128.length)
        assertEquals(0 to 0, pick(media(action(title = "Odtwórz", iconName = icon128))))
        assertNull(pick(media(action(title = "Odtwórz", iconName = icon128 + "x"))))
    }

    @Test
    fun `titolo oltre 64 caratteri altro anche con icona Play`() {
        val long = "Play" + " ".repeat(61)
        assertEquals(65, long.length)
        assertNull(pick(media(action(title = long))))
        assertNull(pick(media(action(title = long, iconName = "ic_play_arrow"))))
        assertNull(pick(media(action(title = "x".repeat(65), iconName = "ic_play_arrow"))))
    }

    // ---------- Pause blocca tutto ----------

    @Test
    fun `tutti i titoli Pause bloccano un Play valido`() {
        val titles = listOf("pause", "pausa", "pausar", "mettre en pause", "pauzeren", "⏸")
        for (title in titles) {
            assertNull(title, pick(media(action(title = "Play"), action(title = title))))
            assertNull(title, pick(media(action(title = title)), media(action(title = "Play"))))
        }
        assertNull(pick(media(action(title = "  PAUSA ")), media(action(title = "Play"))))
        assertNull(pick(media(action(title = "⏸️")), media(action(title = "Play"))))
    }

    @Test
    fun `Pause riconosciuta anche senza intent o con creatore diverso`() {
        assertNull(
            pick(
                media(action(title = "Pause", hasIntent = false, creatorMatches = false)),
                media(action(title = "Play")),
            ),
        )
        assertNull(
            pick(
                media(action(title = "", iconName = "ic_notification_pause")),
                media(action(title = "Play")),
            ),
        )
    }

    @Test
    fun `Pause di un'altra app non blocca, quella di una notifica non multimediale della stessa app si`() {
        assertEquals(
            1 to 0,
            pick(
                media(action(title = "Pause"), forPkg = "com.altra.app"),
                media(action(title = "Play")),
            ),
        )
        assertNull(
            pick(
                NotificationCandidate(pkg, isMedia = false, actions = listOf(action(title = "Pause"))),
                media(action(title = "Play")),
            ),
        )
    }

    // ---------- Unicità e filtri ----------

    @Test
    fun `due Play candidati nessuno`() {
        assertNull(pick(media(action(), action())))
        assertNull(pick(media(action()), media(action(title = "Resume"))))
    }

    @Test
    fun `un solo candidato tra pulsanti non candidati`() {
        assertEquals(
            0 to 2,
            pick(media(action(title = "Next"), action(title = "Previous"), action())),
        )
    }

    @Test
    fun `notifica non multimediale con azioni dell'app - Play candidato`() {
        assertEquals(0 to 0, pick(NotificationCandidate(pkg, isMedia = false, actions = listOf(action()))))
    }

    @Test
    fun `notifica senza azioni o di altro pacchetto ignorata`() {
        assertNull(pick(NotificationCandidate(pkg, isMedia = false, actions = emptyList())))
        assertNull(pick(NotificationCandidate(pkg, isMedia = true, actions = emptyList())))
        assertNull(pick(media(action(), forPkg = "com.altra.app")))
        assertNull(pick(NotificationCandidate("com.altra.app", isMedia = false, actions = listOf(action()))))
        assertNull(pick())
        assertNull(pick(media()))
    }

    @Test
    fun `Play multimediale e Play non multimediale - vale il multimediale`() {
        // Due livelli: con almeno una notifica multimediale valgono solo quelle.
        assertEquals(
            0 to 0,
            pick(
                media(action()),
                NotificationCandidate(pkg, isMedia = false, actions = listOf(action())),
            ),
        )
        assertEquals(
            1 to 0,
            pick(
                NotificationCandidate(pkg, isMedia = false, actions = listOf(action(title = "Play"))),
                media(action(title = "Resume")),
            ),
        )
        // Senza multimediali valgono le notifiche con soli pulsanti, ma due Play sono ambigui.
        assertNull(
            pick(
                NotificationCandidate(pkg, isMedia = false, actions = listOf(action())),
                NotificationCandidate(pkg, isMedia = false, actions = listOf(action())),
            ),
        )
        // Un Pause in una qualsiasi notifica dell'app blocca comunque tutto.
        assertNull(
            pick(
                media(action()),
                NotificationCandidate(pkg, isMedia = false, actions = listOf(action(title = "Pause"))),
            ),
        )
    }

    @Test
    fun `titolo non riconosciuto su notifica non multimediale - nessun candidato`() {
        val promo = NotificationCandidate(
            pkg, isMedia = false, actions = listOf(action(title = "Odtwórz", iconName = "ic_play_arrow")),
        )
        assertNull(pick(promo))
        // Lo stesso pulsante in una notifica multimediale è candidato.
        assertEquals(0 to 0, pick(media(action(title = "Odtwórz", iconName = "ic_play_arrow"))))
        // Titolo Play esatto in una notifica con soli pulsanti resta candidato.
        assertEquals(0 to 0, pick(NotificationCandidate(pkg, isMedia = false, actions = listOf(action()))))
    }

    @Test
    fun `parole vietate in piu - radio mix inizio episodio ascolta casualmente`() {
        for (title in listOf("Play radio", "Riproduci mix", "Dall'inizio", "Play episodio", "Ascolta ora", "Play casualmente")) {
            assertNull(title, pick(media(action(title = title, iconName = "ic_play_arrow"))))
        }
    }

    @Test
    fun `creatore diverso PendingIntent assente e RemoteInput respinti`() {
        assertNull(pick(media(action(creatorMatches = false))))
        assertNull(pick(media(action(hasIntent = false))))
        assertNull(pick(media(action(hasRemoteInput = true))))
        // Un Play non eleggibile non rende ambiguo l'unico eleggibile.
        assertEquals(0 to 1, pick(media(action(creatorMatches = false), action())))
        assertEquals(0 to 1, pick(media(action(hasRemoteInput = true), action())))
    }

    // ---------- Icone ----------

    @Test
    fun `titolo vuoto con icona Play candidato`() {
        for (icon in listOf("exo_icon_play", "ic_play_arrow", "ic_media_play", "play", "ic-play-24")) {
            assertEquals(icon, 0 to 0, pick(media(action(title = "", iconName = icon))))
            assertEquals(icon, 0 to 0, pick(media(action(title = null, iconName = icon))))
            assertEquals(icon, 0 to 0, pick(media(action(title = "   ", iconName = icon))))
        }
    }

    @Test
    fun `titolo vuoto senza icona Play nessun candidato`() {
        for (icon in listOf(null, "", "ic_notification", "playback", "playnext", "ic_pause")) {
            assertNull("$icon", pick(media(action(title = "", iconName = icon))))
        }
    }

    @Test
    fun `icone con parole vietate non sono Play`() {
        val icons = listOf(
            "play_next", "ic_notification_pause", "ic_play_pause", "exo_icon_next",
            "ic_skip_next", "ic_stop", "ic_replay", "ic_shuffle", "ic_repeat",
            "ic_like", "ic_dislike", "ic_add", "ic_close", "ic_cancel",
            "ic_download", "ic_share", "ic_favorite", "ic_heart",
            "ic_previous", "ic_prev",
        )
        for (icon in icons) {
            assertNull(icon, pick(media(action(title = "", iconName = icon))))
            // Mismatch: titolo Play ma icona non Play = respinto.
            assertNull(icon, pick(media(action(title = "Play", iconName = icon))))
        }
    }

    @Test
    fun `titolo Play con icona Play o ignota candidato`() {
        assertEquals(0 to 0, pick(media(action(title = "Play", iconName = "exo_icon_play"))))
        assertEquals(0 to 0, pick(media(action(title = "Play", iconName = "ic_play_arrow"))))
        assertEquals(0 to 0, pick(media(action(title = "Play", iconName = "ic_notification"))))
        assertEquals(0 to 0, pick(media(action(title = "Play", iconName = null))))
        assertEquals(0 to 0, pick(media(action(title = "Play", iconName = ""))))
    }

    @Test
    fun `icona oltre 128 caratteri ignota`() {
        val longPlay = "play_" + "x".repeat(124)
        assertEquals(129, longPlay.length)
        // Da sola non basta (ignota), ma non blocca un titolo Play.
        assertNull(pick(media(action(title = "", iconName = longPlay))))
        assertEquals(0 to 0, pick(media(action(title = "Play", iconName = longPlay))))
        val longPause = "pause_" + "x".repeat(123)
        assertEquals(129, longPause.length)
        assertEquals(
            1 to 0,
            pick(media(action(title = "", iconName = longPause)), media(action(title = "Play"))),
        )
    }

    @Test
    fun `parole icona separate da non alfanumerici e maiuscole`() {
        assertEquals(0 to 0, pick(media(action(title = "", iconName = "IC-PLAY.ARROW"))))
        assertNull(pick(media(action(title = "", iconName = "ic/play/next"))))
    }
}

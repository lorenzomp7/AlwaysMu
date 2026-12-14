package com.alwaysmu.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Piano N° 13: azione senza niente da riprendere, per dispositivo, e URI della playlist. */
class EmptyResumePolicyTest {

    @Test
    fun `matrice di resolve`() {
        val ok = "spotify:playlist:37i9dQZF1DXcBWIGoYBM5M"
        for (uri in listOf(null, ok, "intent:#Intent;end")) {
            assertEquals(EmptyResume.None, EmptyResumePolicy.resolve(EmptyAction.NOTHING, uri))
            assertEquals(EmptyResume.Search, EmptyResumePolicy.resolve(EmptyAction.PLAY_SOMETHING, uri))
            assertEquals(
                if (uri == ok) EmptyResume.Playlist(ok) else EmptyResume.None,
                EmptyResumePolicy.resolve(EmptyAction.PLAYLIST, uri),
            )
        }
    }

    @Test
    fun `resolve - senza scelta niente`() {
        val ok = "spotify:playlist:37i9dQZF1DXcBWIGoYBM5M"
        for (uri in listOf(null, ok, "intent:#Intent;end")) {
            assertEquals(EmptyResume.None, EmptyResumePolicy.resolve(null, uri))
        }
    }

    @Test
    fun `forAttempt - senza dispositivo o senza scelta niente ricerca`() {
        val key = DeviceKey(DeviceKind.BLUETOOTH, "Auto", "12:34")
        val g = GlobalSettings("com.spotify.music", 50, false, 0, speakerEnabled = true, openAppFirst = false)
        assertEquals(EmptyResume.None, EmptyResumePolicy.forAttempt(null))
        assertEquals(EmptyResume.None, EmptyResumePolicy.forAttempt(DeviceProfiles.resolve(null, key, g)))
        assertEquals(EmptyResume.None, EmptyResumePolicy.forAttempt(DeviceProfiles.resolve(DeviceProfile(key), key, g)))
        assertEquals(
            EmptyResume.Search,
            EmptyResumePolicy.forAttempt(DeviceProfiles.resolve(DeviceProfile(key, emptyAction = EmptyAction.PLAY_SOMETHING), key, g)),
        )
        val ok = "spotify:playlist:x"
        assertEquals(
            EmptyResume.Playlist(ok),
            EmptyResumePolicy.forAttempt(
                DeviceProfiles.resolve(DeviceProfile(key, emptyAction = EmptyAction.PLAYLIST, playlistUri = ok), key, g),
            ),
        )
    }

    @Test
    fun `intentSpec - pacchetto e componente della stessa app, query vuota`() {
        val spec = PlayFromSearchPolicy.intentSpec("com.spotify.music", "com.spotify.music", "com.spotify.Search")
        assertEquals(PlayFromSearchPolicy.ACTION, spec?.action)
        assertEquals("com.spotify.music", spec?.pkg)
        assertEquals("com.spotify.Search", spec?.className)
        assertEquals("", spec?.query)
        // Un componente di un'altra app non si usa.
        assertNull(PlayFromSearchPolicy.intentSpec("com.spotify.music", "com.altra.app", "x.Y"))
    }

    @Test
    fun `searchChosen - solo la scelta riproduci qualcosa del dispositivo attivo`() {
        val a = DeviceKey(DeviceKind.BLUETOOTH, "Auto", "12:34")
        val b = DeviceKey(DeviceKind.BLUETOOTH, "Cuffie", "56:78")
        val profiles = listOf(
            DeviceProfile(a, emptyAction = EmptyAction.PLAY_SOMETHING),
            DeviceProfile(b, emptyAction = EmptyAction.PLAYLIST, playlistUri = "spotify:playlist:x"),
        )
        assertEquals(true, EmptyResumePolicy.searchChosen(profiles, a))
        assertEquals(false, EmptyResumePolicy.searchChosen(profiles, b))
        assertEquals(false, EmptyResumePolicy.searchChosen(profiles, null))
        assertEquals(false, EmptyResumePolicy.searchChosen(emptyList(), a))
        assertEquals(false, EmptyResumePolicy.searchChosen(listOf(DeviceProfile(a)), a))
        assertEquals(false, EmptyResumePolicy.searchChosen(listOf(DeviceProfile(a, emptyAction = EmptyAction.NOTHING)), a))
        assertEquals(false, EmptyResumePolicy.searchChosen(listOf(profiles[0]), b))
    }

    @Test
    fun `validate - schemi di app e https accettati`() {
        assertEquals("spotify:playlist:x", PlaylistUriPolicy.validate("  spotify:playlist:x "))
        assertEquals("deezer://www.deezer.com/playlist/1", PlaylistUriPolicy.validate("deezer://www.deezer.com/playlist/1"))
        assertEquals("https://open.spotify.com/playlist/x", PlaylistUriPolicy.validate("HTTPS://Open.Spotify.com/playlist/x"))
    }

    @Test
    fun `validate - schemi vietati, spazi, controlli e lunghezza`() {
        for (bad in listOf(
            null, "", "   ", "intent://x#Intent;end", "file:///sdcard/a.mp3", "content://media/x",
            "javascript:alert(1)", "data:text/html,x", "http://example.com/p", "android-app://com.x/y",
            "spotify:play list", "spotify:x\u0007", "Spotify:x", "1abc:x", "s:x", "spotify:",
            "https://exa mple.com", "https://user@example.com/x", "x".repeat(10) + ":" + "y".repeat(600),
        )) {
            assertNull(bad.toString(), PlaylistUriPolicy.validate(bad))
        }
        assertEquals(384, PlaylistUriPolicy.MAX_CHARS)
        assertEquals(DeviceProfileCodec.MAX_URI_BYTES, PlaylistUriPolicy.MAX_CHARS)
        val max = "spotify:" + "y".repeat(376)
        assertEquals(max, PlaylistUriPolicy.validate(max))
        assertNull(PlaylistUriPolicy.validate(max + "y"))
    }

    @Test
    fun `validate - solo schemi di app musicali in elenco`() {
        for (bad in listOf("tel:123", "sms:123", "market://details?id=x", "mailto:a@b.c", "geo:0,0", "foo:bar")) {
            assertNull(bad, PlaylistUriPolicy.validate(bad))
        }
        for (ok in listOf("spotify:playlist:x", "deezer://playlist/1", "tidal://playlist/x", "ytmusic://playlist?list=x",
            "vnd.youtube:x", "soundcloud://playlists/1", "qobuz://playlist/1")) {
            assertEquals(ok, PlaylistUriPolicy.validate(ok))
        }
    }

    @Test
    fun `validate - solo ASCII stampabile, niente surrogati o caratteri invisibili`() {
        for (bad in listOf("spotify:a\uD800b", "spotify:a\u200Bb", "spotify:a\u202Eb", "spotify:é", "spotify:a\u00A0b")) {
            assertNull(bad, PlaylistUriPolicy.validate(bad))
        }
    }

    @Test
    fun `comando senza niente da riprendere - tetto, chiamata e privilegi`() {
        val pl = EmptyResume.Playlist("spotify:x")
        fun d(
            action: EmptyResume, inCall: Boolean = false, budget: Boolean = true, overlay: Boolean = true,
            searchTarget: Boolean = true, privilege: Boolean = true, playlistTarget: Boolean = true,
        ) = EmptyCommandPolicy.decide(action, inCall, budget, overlay, searchTarget, privilege, playlistTarget)
        assertEquals(EmptyCommand.NONE, d(EmptyResume.None))
        assertEquals(EmptyCommand.SEARCH, d(EmptyResume.Search))
        assertEquals(EmptyCommand.PLAYLIST, d(pl))
        // Mai in chiamata, mai oltre il tetto (la playlist usa lo slot della ricerca).
        for (a in listOf(EmptyResume.Search, pl)) {
            assertEquals(EmptyCommand.NONE, d(a, inCall = true))
            assertEquals(EmptyCommand.NONE, d(a, budget = false))
        }
        assertEquals(EmptyCommand.NONE, d(EmptyResume.Search, overlay = false))
        assertEquals(EmptyCommand.NONE, d(EmptyResume.Search, searchTarget = false))
        // La playlist bloccata si registra come fallimento.
        assertEquals(EmptyCommand.PLAYLIST_BLOCKED, d(pl, privilege = false))
        // L'app scelta non apre l'indirizzo: esito separato, anche senza privilegio.
        assertEquals(EmptyCommand.PLAYLIST_NO_TARGET, d(pl, playlistTarget = false))
        assertEquals(EmptyCommand.PLAYLIST_NO_TARGET, d(pl, privilege = false, playlistTarget = false))
        // I privilegi della ricerca non contano per la playlist e viceversa.
        assertEquals(EmptyCommand.PLAYLIST, d(pl, overlay = false, searchTarget = false))
        assertEquals(EmptyCommand.SEARCH, d(EmptyResume.Search, privilege = false, playlistTarget = false))
    }

    @Test
    fun `completa con sessione - la ricerca vuota passa dalla sessione senza overlay`() {
        assertEquals(true, PlayFromSearchPolicy.useSession(true, true, true))
        assertEquals(false, PlayFromSearchPolicy.useSession(false, true, true))
        assertEquals(false, PlayFromSearchPolicy.useSession(true, false, true))
        // La sessione deve dichiarare ACTION_PLAY_FROM_SEARCH.
        assertEquals(false, PlayFromSearchPolicy.useSession(true, true, false))
        assertEquals(true, PlayFromSearchPolicy.actionsSupportSearch(2048L or 4L))
        assertEquals(false, PlayFromSearchPolicy.actionsSupportSearch(4L))
        assertEquals(false, PlayFromSearchPolicy.actionsSupportSearch(null))
        assertEquals(2048L, PlayFromSearchPolicy.ACTION_PLAY_FROM_SEARCH)
        // Sessione fallita e intent impossibile: nessun comando, nessuna «Q».
        assertEquals(SearchRoute.SESSION, PlayFromSearchPolicy.route(true, false, false))
        assertEquals(SearchRoute.SESSION, PlayFromSearchPolicy.route(true, true, true))
        assertEquals(SearchRoute.INTENT, PlayFromSearchPolicy.route(false, true, true))
        assertEquals(SearchRoute.NONE, PlayFromSearchPolicy.route(false, false, true))
        assertEquals(SearchRoute.NONE, PlayFromSearchPolicy.route(false, true, false))
        assertEquals(
            EmptyCommand.SEARCH,
            EmptyCommandPolicy.decide(EmptyResume.Search, false, true, false, false, false, false, sessionSearch = true),
        )
        assertEquals(
            EmptyCommand.NONE,
            EmptyCommandPolicy.decide(EmptyResume.Search, true, true, false, false, false, false, sessionSearch = true),
        )
        assertEquals(
            EmptyCommand.NONE,
            EmptyCommandPolicy.decide(EmptyResume.Search, false, false, true, true, false, false, sessionSearch = true),
        )
    }
}

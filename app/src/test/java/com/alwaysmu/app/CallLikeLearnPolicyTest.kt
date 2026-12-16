package com.alwaysmu.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Piano N° 24: quando AlwaysMu impara da solo «apri prima l'app» per un dispositivo. */
class CallLikeLearnPolicyTest {

    private val now = 1_000_000L

    private fun candidate(
        callLike: Boolean = true,
        inCall: Boolean = false,
        open: Boolean? = null,
        callEndedAt: Long = 0L,
    ) = CallLikeLearnPolicy.candidate(callLike, inCall, open, now, callEndedAt)

    @Test
    fun `audio come una chiamata, senza chiamata vera e senza scelta e candidato`() {
        assertTrue(candidate())
    }

    @Test
    fun `audio normale o chiamata vera no`() {
        assertFalse(candidate(callLike = false))
        assertFalse(candidate(inCall = true))
    }

    @Test
    fun `scelta manuale si o no non si sovrascrive`() {
        assertFalse(candidate(open = true))
        assertFalse(candidate(open = false))
    }

    @Test
    fun `impara su qualunque dispositivo e anche senza comandi`() {
        val book0 = emptyList<DeviceProfile>()
        val keys = listOf(
            DeviceKey(DeviceKind.BLUETOOTH, "Cuffie", "AB:CD"),
            DeviceKey.CAR,
            DeviceKey(DeviceKind.WIRED, "USB", ""),
            DeviceKey.SPEAKER,
        )
        for (key in keys) {
            var book = DeviceProfiles.touch(book0, key).first
            val existing = DeviceProfiles.find(book, key)
            assertTrue("$key", candidate(open = existing?.openAppFirst))
            book = DeviceProfileCodec.parse(
                DeviceProfileCodec.write(DeviceProfiles.put(book, (existing ?: DeviceProfile(key)).copy(openAppFirst = true))),
            )
            val g = GlobalSettings("spotify", 50, false, 10, false, openAppFirst = false)
            val learned = DeviceProfiles.find(book, key)!!
            assertTrue("$key", DeviceProfiles.resolve(learned, key, g).openAppFirst)
            // Seconda connessione: niente da imparare, quindi niente secondo avviso.
            assertFalse("$key", candidate(open = learned.openAppFirst))
        }
    }

    @Test
    fun `musica ripartita da sola senza comandi impara`() {
        assertTrue(CallLikeLearnPolicy.candidate(true, false, null, now, 0L))
    }

    @Test
    fun `caso b - nei 30 s dopo la fine di una chiamata no`() {
        assertFalse(candidate(callEndedAt = now - 1L))
        assertFalse(candidate(callEndedAt = now - CallLikeLearnPolicy.AFTER_CALL_EXCLUDE_MS + 1))
        assertTrue(candidate(callEndedAt = now - CallLikeLearnPolicy.AFTER_CALL_EXCLUDE_MS))
        assertEquals(30_000L, CallLikeLearnPolicy.AFTER_CALL_EXCLUDE_MS)
    }

    @Test
    fun `caso d - la seconda lettura dopo 500 ms deve confermare tutto`() {
        assertEquals(500L, CallLikeLearnPolicy.CONFIRM_DELAY_MS)
        assertTrue(CallLikeLearnPolicy.confirm(true, false, sameKey = true, musicPlaying = true, profileOpenFirst = null))
        assertFalse(CallLikeLearnPolicy.confirm(false, false, sameKey = true, musicPlaying = true, profileOpenFirst = null))
        assertFalse(CallLikeLearnPolicy.confirm(true, true, sameKey = true, musicPlaying = true, profileOpenFirst = null))
        assertFalse(CallLikeLearnPolicy.confirm(true, false, sameKey = false, musicPlaying = true, profileOpenFirst = null))
        assertFalse(CallLikeLearnPolicy.confirm(true, false, sameKey = true, musicPlaying = false, profileOpenFirst = null))
        assertFalse(CallLikeLearnPolicy.confirm(true, false, sameKey = true, musicPlaying = true, profileOpenFirst = false))
    }

    @Test
    fun `stato imparato solo se nessun tentativo o stato piu recente`() {
        assertTrue(CallLikeLearnPolicy.showsLearnedStatus(3L, 3L, 10L, 10L))
        assertFalse(CallLikeLearnPolicy.showsLearnedStatus(3L, 4L, 10L, 10L))
        assertFalse(CallLikeLearnPolicy.showsLearnedStatus(3L, 3L, 10L, 11L))
    }

    @Test
    fun `seconda lettura - chiamata finita nel frattempo esclude ancora 30 s`() {
        assertFalse(CallLikeLearnPolicy.confirm(true, false, true, true, null, nowMs = now, callEndedAtMs = now - 100L))
        assertTrue(CallLikeLearnPolicy.confirm(true, false, true, true, null, nowMs = now, callEndedAtMs = now - 30_000L))
        assertTrue(CallLikeLearnPolicy.confirm(true, false, true, true, null))
    }

    @Test
    fun `nome del dispositivo nell avviso, tipo d uscita se manca`() {
        assertEquals("WH-1000XM4", CallLikeLearnPolicy.deviceLabel("WH-1000XM4", "Bluetooth"))
        assertEquals("Bluetooth", CallLikeLearnPolicy.deviceLabel("", "Bluetooth"))
        assertEquals("Bluetooth", CallLikeLearnPolicy.deviceLabel("   ", "Bluetooth"))
    }

    @Test
    fun `nome solo nell avviso privato e nello stato live, tipo nel salvato`() {
        assertEquals("WH-1000XM4" to "Bluetooth", CallLikeLearnPolicy.learnedLabels("WH-1000XM4", "Bluetooth"))
        assertEquals("Bluetooth" to "Bluetooth", CallLikeLearnPolicy.learnedLabels("", "Bluetooth"))
    }

    // Piano N° 53: volume della chiamata quando l'audio esce come una chiamata.

    private fun voiceCandidate(
        callLike: Boolean = true, inCall: Boolean = false, callEndedAt: Long = 0L,
    ) = CallLikeLearnPolicy.voiceVolumeCandidate(callLike, inCall, now, callEndedAt)

    private fun voiceConfirm(
        callLike: Boolean = true,
        inCall: Boolean = false,
        sameKey: Boolean = true,
        playing: Boolean = true,
        callEndedAt: Long = 0L,
    ) = CallLikeLearnPolicy.confirmVoiceVolume(callLike, inCall, sameKey, playing, now, callEndedAt)

    @Test
    fun `volume chiamata - candidato anche con il profilo gia impostato`() {
        // Nessun parametro sul profilo: «apri prima l'app» scelto o imparato non lo esclude.
        assertTrue(voiceCandidate())
        assertTrue(voiceConfirm())
    }

    @Test
    fun `volume chiamata - mai con audio normale o in chiamata`() {
        assertFalse(voiceCandidate(callLike = false))
        assertFalse(voiceCandidate(inCall = true))
        assertFalse(voiceConfirm(callLike = false))
        assertFalse(voiceConfirm(inCall = true))
    }

    @Test
    fun `volume chiamata - non entro 30 s dalla fine di una chiamata`() {
        assertFalse(voiceCandidate(callEndedAt = now - 1L))
        assertFalse(voiceCandidate(callEndedAt = now - 29_999L))
        assertTrue(voiceCandidate(callEndedAt = now - 30_000L))
        assertFalse(voiceConfirm(callEndedAt = now - 100L))
        assertTrue(voiceConfirm(callEndedAt = now - 30_000L))
    }

    @Test
    fun `volume chiamata - la conferma vuole stesso dispositivo e musica che suona`() {
        assertFalse(voiceConfirm(sameKey = false))
        assertFalse(voiceConfirm(playing = false))
    }
}

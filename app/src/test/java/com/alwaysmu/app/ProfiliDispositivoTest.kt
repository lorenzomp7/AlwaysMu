package com.alwaysmu.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Piano N° 10 (passo 1): scenari dei profili per dispositivo. Le funzioni pure sono combinate come in
 * MusicWatchdogService: `activeKey = activeOutputKey(outputKind, lastConnectedKey)`,
 * `effectiveFor(key) = resolve(find(parse(raw), key), key, globalSettings())`,
 * `startDecision = gate(OutputPolicy.decide(...), effective().enabled)` e
 * `pauseOutputAllowed = isAllowedOutput(...) && effective().enabled`.
 */
class ProfiliDispositivoTest {

    private val t0 = 50_000_000L
    private val A2DP = OutputPolicy.TYPE_BLUETOOTH_A2DP
    private val SPK = OutputPolicy.TYPE_BUILTIN_SPEAKER
    private val WIRED = OutputPolicy.TYPE_WIRED_HEADPHONES
    private val ext = OutputSetting.EXTERNAL_ONLY
    private val any = OutputSetting.ALSO_SPEAKER
    private val ytm = "com.google.android.apps.youtube.music"
    private val spotify = "com.spotify.music"
    private val tidal = "com.aspiro.tidal"

    private val speaker = OutputDevice(1, SPK, "Pixel 7", "")
    private val car = OutputDevice(10, A2DP, "Autoradio VW", "XX:XX:XX:XX:AB:CD")
    private val phones = OutputDevice(11, A2DP, "WH-1000XM4", "XX:XX:XX:XX:12:34")
    private val carKey = DeviceKey(DeviceKind.BLUETOOTH, "Autoradio VW", "AB:CD")
    private val phonesKey = DeviceKey(DeviceKind.BLUETOOTH, "WH-1000XM4", "12:34")

    private fun global(setting: OutputSetting = ext) =
        GlobalSettings(spotify, 50, false, 10, speakerEnabled = setting == OutputSetting.ALSO_SPEAKER, openAppFirst = false)

    /** Come il servizio: rubrica letta dal file a ogni risoluzione. */
    private fun effectiveFor(raw: String?, key: DeviceKey?, g: GlobalSettings, installed: (String) -> Boolean = { true }) =
        DeviceProfiles.resolve(DeviceProfiles.find(DeviceProfileCodec.parse(raw), key), key, g, installed)

    private fun startDecision(kind: OutputKind, setting: OutputSetting, noisy: Long, now: Long, enabled: Boolean) =
        DeviceProfiles.gate(OutputPolicy.decide(kind, setting, noisy, now), enabled)

    private val book = DeviceProfileCodec.write(
        listOf(
            DeviceProfile(carKey, appKey = spotify, volumePercent = 80),
            DeviceProfile(phonesKey, appKey = ytm, volumePercent = 30),
        )
    )

    @Test
    fun `1 - auto e cuffie su Android 14, app e volume dell'uscita instradata`() {
        val present = listOf(speaker, car, phones)
        val onCar = DeviceProfiles.activeKey(OutputKind.BLUETOOTH, listOf(RoutedOutput(A2DP, "00:11:22:33:AB:CD")), present, 34, phonesKey)
        val effCar = effectiveFor(book, onCar, global())
        assertEquals(spotify, effCar.appKey)
        assertEquals(80, effCar.volumePercent)
        val onPhones = DeviceProfiles.activeKey(OutputKind.BLUETOOTH, listOf(RoutedOutput(A2DP, "00:11:22:33:12:34")), present, 34, carKey)
        val effPhones = effectiveFor(book, onPhones, global())
        assertEquals(ytm, effPhones.appKey)
        assertEquals(30, effPhones.volumePercent)
    }

    @Test
    fun `2 - Android 11 con entrambe, vince l'ultima collegata, poi le cuffie si scollegano`() {
        val active = DeviceProfiles.activeKey(OutputKind.BLUETOOTH, emptyList(), listOf(speaker, car, phones), 30, phonesKey)
        assertEquals(phonesKey, active)
        val eff = effectiveFor(book, active, global())
        assertEquals(ytm, eff.appKey)
        assertEquals(30, eff.volumePercent)
        // Cuffie scollegate: lastConnectedKey azzerato (era la loro chiave), resta l'auto.
        val after = DeviceProfiles.activeKey(OutputKind.BLUETOOTH, emptyList(), listOf(speaker, car), 30, null)
        assertEquals(carKey, after)
        // Tentativo partito sulle cuffie (YT Music 30), ora attiva l'auto (Spotify 80): refreshOutput annulla.
        val attemptEff = eff
        val nowEff = effectiveFor(book, after, global())
        assertEquals(spotify, nowEff.appKey)
        assertTrue(DeviceProfiles.cancelsAttempt(true, attemptEff, nowEff))
        // Senza profili la stessa sequenza non annulla nulla: impostazioni identiche.
        assertFalse(DeviceProfiles.cancelsAttempt(true, effectiveFor(null, active, global()), effectiveFor(null, after, global())))
        // Due dispositivi con le stesse scelte: nessun annullamento.
        val same = DeviceProfileCodec.write(
            listOf(DeviceProfile(carKey, appKey = ytm, volumePercent = 30), DeviceProfile(phonesKey, appKey = ytm, volumePercent = 30))
        )
        assertFalse(DeviceProfiles.cancelsAttempt(true, effectiveFor(same, active, global()), effectiveFor(same, after, global())))
    }

    @Test
    fun `3 - auto disattivata - niente avvio, wake lock rilasciato, ripresa chiusa, nessuna pausa`() {
        val raw = DeviceProfileCodec.write(listOf(DeviceProfile(carKey, enabled = false)))
        val eff = effectiveFor(raw, carKey, global())
        assertFalse(eff.enabled)
        val d = startDecision(OutputKind.BLUETOOTH, ext, 0L, t0, eff.enabled)
        assertEquals(OutputDecision.DEVICE_OFF, d)
        assertFalse(WakePolicy.shouldHold(true, false, false, d))
        assertEquals(
            ConnectDecision.CLOSE,
            BrowserResume.onConnected(
                inCall = false, attemptActive = true, sameAttempt = true,
                outputAllowed = d == OutputDecision.ALLOW, phase = PlaybackPhase.STOPPED,
            ),
        )
        // Rilevatore della pausa: uscita non ammessa (pauseOutputAllowed falso).
        val pauseAllowed = OutputPolicy.isAllowedOutput(OutputKind.BLUETOOTH, ext) && eff.enabled
        val det = PauseDetector()
        assertFalse(det.onPoll(true, pauseAllowed, false, t0))
        assertFalse(det.onPoll(false, outputConnected = pauseAllowed, inCall = false, nowMs = t0 + 60_000))
        // Un'altra uscita attiva (le cuffie, senza profilo) torna ad avviare.
        assertEquals(OutputDecision.ALLOW, startDecision(OutputKind.BLUETOOTH, ext, 0L, t0, effectiveFor(raw, phonesKey, global()).enabled))
    }

    @Test
    fun `4 - altoparlante - in attesa senza Avvia la musica su, mai DEVICE_OFF, con anche l'altoparlante il suo profilo`() {
        val active = DeviceProfiles.activeKey(OutputKind.SPEAKER, emptyList(), listOf(speaker), 34, null)
        assertEquals(DeviceKey.SPEAKER, active)
        val raw = DeviceProfileCodec.write(listOf(DeviceProfile(DeviceKey.SPEAKER, appKey = ytm, volumePercent = 20)))
        val off = effectiveFor(raw, active, global(ext))
        assertEquals(OutputDecision.WAIT_FOR_OUTPUT, startDecision(OutputKind.SPEAKER, ext, 0L, t0, off.enabled))
        for (noisy in listOf(0L, t0 - 1_000)) for (set in OutputSetting.values()) {
            val e = effectiveFor(raw, active, global(set))
            assertTrue(startDecision(OutputKind.SPEAKER, set, noisy, t0, e.enabled) != OutputDecision.DEVICE_OFF)
        }
        val on = effectiveFor(raw, active, global(any))
        assertEquals(OutputDecision.ALLOW, startDecision(OutputKind.SPEAKER, any, 0L, t0, on.enabled))
        assertEquals(ytm, on.appKey)
        assertEquals(20, on.volumePercent)
    }

    @Test
    fun `5 - attesa 0 - cuffie con Tidal subito, auto con Spotify almeno 10 s`() {
        val raw = DeviceProfileCodec.write(
            listOf(
                DeviceProfile(phonesKey, appKey = tidal, graceSec = 0),
                DeviceProfile(carKey, appKey = spotify, graceSec = 0),
            )
        )
        val ph = effectiveFor(raw, phonesKey, global())
        assertEquals(0L, ConnectGrace.effectiveGraceMs(ph.graceSeconds, listOf(ph.appKey)))
        val cr = effectiveFor(raw, carKey, global())
        assertEquals(10_000L, ConnectGrace.effectiveGraceMs(cr.graceSeconds, listOf(cr.appKey)))
    }

    @Test
    fun `6 - senza profili il comportamento non cambia`() {
        val present = listOf(speaker, car, OutputDevice(12, WIRED, "Pixel 7", ""))
        for (raw in listOf<String?>(null, "", "AMDEV1")) for (set in OutputSetting.values())
            for (kind in OutputKind.values()) for (noisy in listOf(0L, t0 - 1_000, t0 - 10 * 60_000)) {
                val key = DeviceProfiles.activeKey(kind, emptyList(), present, 34, null)
                val g = global(set)
                val eff = effectiveFor(raw, key, g)
                val base = OutputPolicy.decide(kind, set, noisy, t0)
                assertEquals("$kind $set $noisy", base, DeviceProfiles.gate(base, eff.enabled))
                assertEquals(
                    OutputPolicy.isAllowedOutput(kind, set),
                    OutputPolicy.isAllowedOutput(kind, set) && eff.enabled,
                )
                assertEquals(EffectiveSettings(eff.enabled, g.appKey, g.volumePercent, g.enforceVolume, g.graceSeconds, g.openAppFirst), eff)
            }
    }

    @Test
    fun `app del profilo disinstallata - valgono app e attesa minima della globale`() {
        val raw = DeviceProfileCodec.write(listOf(DeviceProfile(carKey, appKey = tidal, graceSec = 0)))
        val eff = effectiveFor(raw, carKey, global()) { it != tidal }
        assertEquals(spotify, eff.appKey)
        assertEquals(10_000L, ConnectGrace.effectiveGraceMs(eff.graceSeconds, listOf(eff.appKey)))
    }

    @Test
    fun `apparecchio rinominato - stesso profilo e nome aggiornato al primo passaggio`() {
        val renamed = DeviceKey(DeviceKind.BLUETOOTH, "Golf", "AB:CD")
        assertEquals(spotify, effectiveFor(book, renamed, global()).appKey)
        val (after, changed) = DeviceProfiles.touch(DeviceProfileCodec.parse(book), renamed)
        assertTrue(changed)
        assertEquals(1, after.count { it.key == renamed })
        assertEquals(80, DeviceProfiles.find(after, renamed)?.volumePercent)
    }
}

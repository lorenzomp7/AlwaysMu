package com.alwaysmu.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Casi aggiunti dal QA al passo 4 della voce 69 (mutazioni sopravvissute a [VolumeGuardRunnerTest]):
 * ultima lettura con orologio oltre la fine finestra, altoparlante con profilo davvero presente,
 * target cambiato che non salva un passo dell'utente di valore diverso, ritorno al target (con un salto, non un passo) dopo un
 * intervento nel gap del ritocco (nessuna validazione).
 */
class VolumeGuardRunnerQaTest {

    private val key = DeviceKey(DeviceKind.BLUETOOTH, "Cuffie", "12:34")
    private val clock = FakeClock(1000L)
    private val scheduler = ScriptedScheduler(clock)
    private val hw = FakeVolumeHardware(index = 10, max = 15, kind = OutputKind.BLUETOOTH, routedKey = key)
    private val host = FakeVolumeGuardHost().also {
        it.activeKey = key
        it.lastConnectedKey = key
    }
    private val observer = FakeVolumeObserver(scheduler, clock, host.events)
    private val r = VolumeGuardRunner(hw, clock, scheduler, observer, host).also { host.runner = it }

    private fun profile(percent: Int = 67) =
        DeviceProfile(key = key, volumePercent = percent, enforceVolume = true, graceSec = 7, saveManualVolume = true)

    private fun exact(prev: Int, new: Int) = observer.onExact!!.invoke(prev, new)
    private fun reading(final: Boolean) = observer.onReading!!.invoke(final)

    @Test
    fun laUltimaLetturaVaOsservataAllaFineDellaFinestraAncheConOrologioPiuAvanti() {
        r.startVolumeGuard(10)
        val ends = r.volumeGuard!!.endsAtMs
        clock.now = ends + 37
        reading(true)
        assertEquals(ends, host.observed.last().now)
        assertNull(r.volumeGuard)
    }

    @Test
    fun altoparlanteConProfiloPresenteENonSiSalvaIlVolumeAMano() {
        host.seedProfiles(DeviceProfile(key = DeviceKey.SPEAKER, volumePercent = 67, saveManualVolume = true))
        // Il codec scarta saveManualVolume dell'altoparlante: lo scarto SPEAKER del runner
        // (maybeSaveManualVolume) è una seconda difesa, non raggiungibile con un profilo reale.
        val p = DeviceProfiles.find(DeviceProfileCodec.parse(host.deviceProfilesRaw), DeviceKey.SPEAKER)
        assertNotNull(p)
        assertEquals(false, p!!.saveManualVolume)
        assertEquals(67, host.effectiveFor(DeviceKey.SPEAKER).volumePercent)
        host.activeKey = DeviceKey.SPEAKER
        host.lastConnectedKey = DeviceKey.SPEAKER
        hw.kind = OutputKind.SPEAKER
        hw.routedKey = DeviceKey.SPEAKER
        r.startVolumeGuard(10)
        exact(10, 11)
        exact(11, 12)
        val state = r.volumeGuard!!
        val writes = host.profileWrites
        hw.index = 12
        clock.now = state.endsAtMs
        reading(true)
        assertNull(r.volumeGuard)
        assertEquals(writes, host.profileWrites)
    }

    @Test
    fun targetCambiatoNelleImpostazioniNonSalvaIlPassoDellUtenteDiValoreDiverso() {
        host.seedProfiles(profile())
        r.startVolumeGuard(10)
        exact(10, 11)
        exact(11, 12)
        assertTrue(VolumeGuardPolicy.shouldSave(r.volumeGuard!!, true))
        // Nuovo target 100 % (indice 15): il passo a 12 (80 %) sarebbe una scrittura diversa.
        host.seedProfiles(profile(percent = 100))
        val writes = host.profileWrites
        reading(false)
        assertNull(r.volumeGuard)
        assertEquals(writes, host.profileWrites)
        assertEquals(100, host.profile(key)!!.volumePercent)
    }

    @Test
    fun dopoUnInterventoNelGapIlRitornoAlTargetATempoScadutoNonValida() {
        r.startVolumeGuard(10, intervenedIndex = 14, nudgeStepIndex = 7)
        assertTrue(r.volumeGuard!!.userStopped)
        hw.index = 10
        reading(false)
        assertEquals(10, r.volumeGuard!!.lastObservedIndex)
        hw.index = 10
        clock.now = r.volumeGuard!!.endsAtMs
        reading(true)
        assertNull(r.volumeGuard)
        assertTrue(host.validated.isEmpty())
    }

    @Test
    fun reimpostazioneRifiutataDopoUnPassoDelleTolleranzaNonSalvaIlSaltoDelSistema() {
        host.seedProfiles(profile())
        r.startVolumeGuard(10)
        exact(10, 11)
        assertTrue(r.volumeGuard!!.stepChangeSeen)
        hw.refuseApply = true
        val writes = host.profileWrites
        exact(11, 15)
        assertNull(r.volumeGuard)
        assertEquals(writes, host.profileWrites)
        assertEquals(67, host.profile(key)!!.volumePercent)
    }
}

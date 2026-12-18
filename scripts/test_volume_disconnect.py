"""Guardie sul volume alla disconnessione (Piano N° 30): python3 -m unittest discover -s scripts

Verifica senza telefono: policy pura (snapshot congelato alla
connessione vera senza limite d'età, mai alla prima applicazione; Kept se
il ripiego ha già il suo volume; «salva come mio» sul volume finale, mai
il tetto in sé), codec AMDEV6 solo se il tri-stato è usato
(formati precedenti byte identici, altoparlante normalizzato), quattro
punti di applicazione riuscita che registrano l'indice imposto, trigger
solo da evento reale di scollegamento (mai cambio instradamento manuale),
pending singolo a +3 s con token dedicato e wake lock solo finché è vivo,
registro VOL senza nome o indirizzo del dispositivo, UI italiana con la
nota dei limiti. La matrice è nei test JVM VolumeDisconnectPolicyTest,
DeviceProfileCodecTest, DeviceRowsTest ed EventLogFormatTest.
"""

import unittest
import xml.etree.ElementTree as ET
from pathlib import Path

ROOT = Path(__file__).parent.parent
MAIN = ROOT / "app" / "src" / "main"
KT = MAIN / "java" / "com" / "alwaysmu" / "app"
AND = "{http://schemas.android.com/apk/res/android}"


def sorgente(name: str) -> str:
    return (KT / name).read_text(encoding="utf-8")


def corpo(source: str, firma: str) -> str:
    """Corpo della funzione con quella firma, con conteggio delle graffe."""
    inizio = source.index(firma)
    apertura = source.index("{", inizio)
    profondita = 0
    for i in range(apertura, len(source)):
        if source[i] == "{":
            profondita += 1
        elif source[i] == "}":
            profondita -= 1
            if profondita == 0:
                return source[apertura + 1 : i]
    raise AssertionError(f"corpo non chiuso per {firma!r}")


class PolicyTest(unittest.TestCase):
    def test_policy_pura_senza_android(self):
        policy = sorgente("VolumeDisconnectPolicy.kt")
        self.assertNotIn("import android", policy)
        self.assertIn("FIRE_DELAY_MS = 3_000L", policy)
        self.assertIn("fun freeze(", policy)
        self.assertIn("fun pending(", policy)
        self.assertIn("fun decide(", policy)
        self.assertNotIn("SNAPSHOT_MAX_AGE_MS", policy)
        self.assertNotIn("VolumeDisconnectSkip.RAISE", policy)
        # Tetto del ripiego solo come minimo.
        self.assertIn("minOf(pre, fallbackCapIndex ?: pre)", policy)
        # «Salva come mio»: solo diverso dall'imposto, percentuale grezza.
        self.assertIn("if (lastObserved == applied) return skip(VolumeDisconnectSkip.SAME)", policy)
        self.assertIn("VolumeMath.percentFor(lastObserved, maxIndex)", policy)


class CodecTest(unittest.TestCase):
    def test_amdev6_solo_se_disc_usato(self):
        profili = sorgente("DeviceProfiles.kt")
        self.assertIn('HEADER_V6 = "AMDEV6"', profili)
        self.assertIn("enum class DisconnectVolumeMode { LEAVE, RESTORE, LEARN }", profili)
        self.assertIn(
            "it.disconnectVolumeMode != DisconnectVolumeMode.LEAVE && "
            "it.key.kind != DeviceKind.SPEAKER",
            profili,
        )
        # Senza disc i formati precedenti restano quelli di prima.
        self.assertIn("val v5 = !v7 && !v6 && written.any { it.saveManualVolume", profili)
        # Altoparlante normalizzato a lascia in lettura e scrittura.
        self.assertIn(
            "val disc = if (kind == DeviceKind.SPEAKER) "
            "DisconnectVolumeMode.LEAVE else discRaw",
            profili,
        )
        self.assertIn("disconnectVolumeMode = if (speaker)", profili)


class ServizioTest(unittest.TestCase):
    def setUp(self):
        self.servizio = sorgente("MusicWatchdogService.kt")
        self.runner = sorgente("VolumeGuardRunner.kt")
        # Piano N° 69 passo 2: la logica del Piano N° 30 vive in VolumeDisconnect.kt.
        self.vd = sorgente("VolumeDisconnect.kt")

    def test_snapshot_congelato_alla_connessione_vera_non_all_apply(self):
        grace = corpo(self.servizio, "private fun openConnectGrace(")
        self.assertIn(
            "volumeDisconnect.beginVolumeConnection(graceKey ?: activeKey, now, "
            "freezeSnapshot = resetRelaunchBackoff)",
            grace,
        )
        begin = corpo(self.vd, "fun beginVolumeConnection(")
        self.assertIn("VolumeDisconnectPolicy.freeze(", begin)
        self.assertIn("lastObservedVolume", begin)
        # La prima applicazione non congela nulla.
        # Piano N° 69, passo 5: applyVolumeWithOverride sta in VolumeDirector.
        apply_body = corpo(sorgente("VolumeDirector.kt"), "fun applyVolumeWithOverride(")
        self.assertNotIn("freeze", apply_body)
        self.assertNotIn("lastObservedVolume =", apply_body)

    def test_osservazione_solo_uscita_stabile_mai_finestra_guardia(self):
        observe = corpo(self.vd, "fun observeStableVolume(")
        self.assertIn("matchesKey(beforeKey, key)", observe)
        self.assertIn("guardWasActive || pendingApplyWasActive", observe)
        self.assertIn("volumeObservationBlocked(key)", observe)
        # Funzione a espressione: guardia dell'host, chiamata e volume fisso.
        self.assertIn(
            "host.volumeWorkBlocksObservation(key) || music.isInCall() || music.isVolumeFixed()",
            self.vd,
        )
        # La guardia della sorveglianza è letta dal servizio, nell'host.
        host_blocked = corpo(self.servizio, "override fun volumeWorkBlocksObservation(")
        self.assertIn("volumeGuard != null", host_blocked)
        # Mai leggere il volume finale allo scollegamento.
        removed = corpo(self.servizio, "private fun onOutputsRemoved(")
        self.assertNotIn("currentVolumeIndex", removed)
        self.assertIn("volumeDisconnect.noteDisconnectEvent(", removed)

    def test_note_applied_quattro_punti_solo_successo(self):
        # Definizione + chiamate solo dopo un successo: immediata non
        # first-guard, percorsi senza nudge e ripristino del nudge
        # (Piano N° 43, mai nel gap), riapplicazione della sorveglianza,
        # passi della rampa, tetto.
        # 10 nel servizio (passo 5: le 7 chiamate del servizio sono passate a VolumeDirector e
        # VolumeNudgeRunner, ricalcolato): il delegato a [VolumeDisconnect] (firma e corpo) e gli
        # host della rampa, della sorveglianza, del ritocco e del direttore (firma e corpo ciascuno);
        # i passi della rampa stanno in VolumeRampRunner (passo 3), la reimpostazione della
        # sorveglianza in VolumeGuardRunner (passo 4). VolumeDirector (6): dichiarazione dell'host,
        # scorciatoia (firma e corpo) e le tre chiamate (punto di partenza della rampa prima del
        # play, Piano N° 28, applicazione immediata non first-guard, tetto). VolumeNudgeRunner (7):
        # dichiarazione dell'host, scorciatoia (firma e corpo), i tre percorsi senza nudge e il
        # ripristino riuscito.
        self.assertEqual(self.servizio.count("noteAppliedVolume("), 10)
        self.assertEqual(sorgente("VolumeDirector.kt").count("noteAppliedVolume("), 6)
        self.assertEqual(sorgente("VolumeNudgeRunner.kt").count("noteAppliedVolume("), 7)
        immediata = corpo(sorgente("VolumeDirector.kt"), "fun applyVolumeWithOverride(")
        self.assertIn("noteAppliedVolume(targetIndex, activeKey, volumeConnectionId)", immediata)
        self.assertIn("noteAppliedVolume(pre, activeKey, volumeConnectionId)", immediata)
        guardia = corpo(self.runner, "private fun onVolumeGuardObserved(")
        self.assertIn(
            "noteAppliedVolume(state.targetIndex, state.outputKey, state.connectionId)",
            guardia,
        )
        rampa = corpo(sorgente("VolumeRampRunner.kt"), "private fun applyVolumeRampStep(")
        self.assertIn("noteAppliedVolume(step, ramp.outputKey, ramp.connectionId)", rampa)
        tetto = corpo(sorgente("VolumeDirector.kt"), "fun applyVolumeCap(")
        self.assertIn("noteAppliedVolume(capIndex, activeKey, volumeConnectionId)", tetto)
        # Già al target: validazione solo a scadenza senza cambio utente.
        finish = corpo(self.runner, "fun finishVolumeGuard(")
        self.assertIn("expired && state != null && !state.userStopped", finish)
        self.assertIn("!state.stepChangeSeen", finish)
        self.assertIn("state.lastObservedIndex == state.targetIndex", finish)
        self.assertIn(
            "host.noteValidatedVolume(state.targetIndex, state.outputKey, state.connectionId)",
            finish,
        )

    def test_trigger_solo_evento_reale_mai_instradamento_manuale(self):
        trigger = corpo(self.vd, "fun maybeScheduleVolumeDisconnect(")
        self.assertIn("DisconnectVolumeMode.LEAVE", trigger)
        self.assertIn("OutputPolicy.lossFromEvent(lastDisconnectEventAtMs, now)", trigger)
        self.assertIn("lastDisconnectEventKeys.any { matchesKey(it, before) }", trigger)
        self.assertIn("enteredCar", trigger)
        # Provenienza dell'evento: rimozione, noisy, uscita dalla modalità auto.
        self.assertGreaterEqual(self.servizio.count("volumeDisconnect.noteDisconnectEvent(now"), 3)
        refresh = corpo(self.servizio, "private fun refreshOutput(")
        self.assertIn("volumeDisconnect.maybeScheduleVolumeDisconnect(beforeKey, now, enteredCar = entered)", refresh)
        self.assertIn("matchesKey(it.key, activeKey)) volumeDisconnect.cancelVolumeDisconnect()", refresh)

    def test_pending_singolo_token_wake_lock_e_cancellazioni(self):
        trigger = corpo(self.vd, "fun maybeScheduleVolumeDisconnect(")
        self.assertIn("scheduler.cancel(VOLUME_DISCONNECT_TOKEN)", trigger)
        self.assertIn("scheduler.postDelayed(VOLUME_DISCONNECT_TOKEN", trigger)
        self.assertIn("VolumeDisconnectPolicy.FIRE_DELAY_MS", trigger)
        self.assertIn("host.updateWakeLock()", trigger)
        wake = corpo(self.servizio, "private fun updateWakeLock()")
        self.assertIn("volumeDisconnect.hasPending", wake)
        # «Ferma» e distruzione cancellano; il ricollegamento dello stesso
        # dispositivo annulla in refresh e in openConnectGrace.
        self.assertIn(
            "volumeDisconnect.cancelVolumeDisconnect(updateWake = false)",
            corpo(self.servizio, "override fun onDestroy()"),
        )
        self.assertGreaterEqual(self.servizio.count("cancelVolumeDisconnect"), 3)
        begin = corpo(self.vd, "fun beginVolumeConnection(")
        self.assertIn("matchesKey(it.key, key)) cancelVolumeDisconnect()", begin)

    def test_fuoco_guardie_fresche_e_log_senza_dispositivo(self):
        fire = corpo(self.vd, "private fun fireVolumeDisconnect(")
        for atteso in (
            "music.currentOutputKind()",
            "music.activeOutputKey(kindNow, lastConnectedKey)",
            "profile?.disconnectVolumeMode",
            "maxVolumePercent",
            "music.isVolumeFixed()",
            "music.isInCall()",
            "VolumeDisconnectPolicy.decide(",
            "music.applyVolumeIndex(decision.targetIndex)",
            "profile.copy(volumePercent = decision.percent)",
            "LogType.VOLUME",
            '"RESTORE"',
            '"LEARN"',
            '"FAILED"',
            "decision.reason.logDetail",
        ):
            self.assertIn(atteso, fire)
        # Silenzio, pausa e domanda non bloccano un abbassamento; il
        # dispositivo di ripiego disattivato non blocca.
        self.assertNotIn("isQuietNow", fire)
        self.assertNotIn("SnoozePolicy", fire)
        self.assertNotIn("askEpisode", fire)
        self.assertNotIn("DEVICE_OFF", fire)
        # Mai nome o indirizzo del dispositivo nel registro o nello stato.
        self.assertNotIn("setStatus", fire)
        self.assertNotIn(".name", fire)
        self.assertNotIn("addr", fire)


class RegistroTest(unittest.TestCase):
    def test_vol_codici_chiusi_e_testi_italiani(self):
        registro = sorgente("EventLog.kt")
        self.assertIn('VOLUME("VOL")', registro)
        for detail in (
            "RESTORE", "KEPT", "LEARN", "SKIP_USER", "SKIP_CALL", "SKIP_SAME",
            "SKIP_RAISE", "SKIP_OUTPUT", "SKIP_STALE", "FAILED",
        ):
            self.assertIn(detail, registro)
        self.assertIn("Volume alla disconnessione", registro)


class UiTest(unittest.TestCase):
    def test_dialogo_tri_stato_dopo_salva_a_mano_nascosto_altoparlante(self):
        layout = ET.parse(MAIN / "res" / "layout" / "dialog_device_profile.xml").getroot()
        ids = [el.get(f"{AND}id") or "" for el in layout.iter()]
        self.assertIn("@+id/profDisconnectVolume", ids)
        self.assertIn("@+id/profDisconnectVolumeNote", ids)
        self.assertLess(ids.index("@+id/profSaveManualNote"), ids.index("@+id/profDisconnectVolume"))
        self.assertLess(ids.index("@+id/profDisconnectVolume"), ids.index("@+id/profMaxOwn"))
        strings = (MAIN / "res" / "values" / "strings.xml").read_text(encoding="utf-8")
        for name in (
            "device_disconnect_volume", "device_disconnect_leave",
            "device_disconnect_restore", "device_disconnect_learn",
            "device_disconnect_note", "device_summary_disconnect_restore",
            "device_summary_disconnect_learn",
        ):
            self.assertIn(f'name="{name}"', strings)
        self.assertIn(
            "Ripristina il precedente: tornando all\\'uscita di prima, le rimette il volume "
            "che aveva prima della connessione. "
            "Salva come mio: il volume finale diventa il volume di questo dispositivo.",
            strings,
        )
        activity = sorgente("DevicesActivity.kt")
        self.assertIn("R.id.profDisconnectVolume, R.id.profDisconnectVolumeNote", activity)
        self.assertIn("disconnectVolumeMode = chosenDisconnect", activity)
        self.assertIn("DisconnectVolumeMode.LEAVE", activity)


if __name__ == "__main__":
    unittest.main()

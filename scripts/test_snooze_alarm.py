"""Guardie sull'allarme di fine pausa a tempo (Piano N° 18).

Verifica senza telefono: allarme inesatto con risveglio sulla stessa base
elapsedRealtime della scadenza salvata, PendingIntent al servizio con motivo
RESTART e request code suo, nessun permesso di allarme esatto, armamento
idempotente da un unico punto e cancellazione a «Ferma»/distruzione. La logica
(alarmAtMs/shouldRearm/isAlarmArmed, wake lock, eccezioni tetto/chiamata) è nei
test JVM SnoozePolicyTest/WakePolicyTest/IdleCheckPolicyTest; nessun permesso
di allarme esatto in test_manifest.py. Qui resta solo il cablaggio nel
servizio (AlarmManager, PendingIntent, punti di armamento e cancellazione),
che non è una policy pura.
"""

import re
import unittest
from pathlib import Path

ROOT = Path(__file__).parent.parent
MAIN = ROOT / "app" / "src" / "main"
KT = MAIN / "java" / "com" / "alwaysmu" / "app"


def sorgente(name: str) -> str:
    return (KT / name).read_text(encoding="utf-8")


def corpo(testo: str, inizio: str, fine: str) -> str:
    return testo[testo.index(inizio):testo.index(fine, testo.index(inizio))]


class AllarmeTest(unittest.TestCase):
    def setUp(self):
        self.servizio = sorgente("MusicWatchdogService.kt")

    def test_allarme_elapsed_inesatto_con_risveglio(self):
        # Stessa base della scadenza salvata (elapsedRealtime): mai RTC, che
        # l'orologio di sistema sposterebbe; inesatto, nessun permesso exact.
        self.assertIn(
            "alarm.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, "
            "next, snoozePendingIntent())",
            self.servizio,
        )
        self.assertEqual(
            self.servizio.count("AlarmManager.ELAPSED_REALTIME_WAKEUP"), 1)
        # L'allarme delle ore di silenzio resta RTC (ora reale della fascia).
        self.assertIn(
            "alarm.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next, "
            "quietPendingIntent())",
            self.servizio,
        )
        for vietato in ("setExact", "setAlarmClock", "setWindow"):
            self.assertNotIn(vietato, self.servizio)

    def test_pending_intent_servizio_restart_request_code_suo(self):
        pi = corpo(self.servizio, "private fun snoozePendingIntent()",
                   "/** Contabilità della musica che suona")
        self.assertIn("PendingIntent.getService(", pi)
        self.assertIn("REQ_SNOOZE_END", pi)
        self.assertIn("setAction(ACTION_SNOOZE_END)", pi)
        # Motivo RESTART: la consegna non toglie l'attesa all'avvio (N° 37).
        self.assertIn("putExtra(EXTRA_REASON, StartReason.RESTART.code)", pi)
        self.assertIn("PendingIntent.FLAG_IMMUTABLE", pi)
        self.assertIn(
            'const val ACTION_SNOOZE_END = "com.alwaysmu.app.SNOOZE_END"',
            self.servizio)
        # Request code libero e distinto da quello delle ore di silenzio (9) e
        # da tutti gli altri del servizio.
        codici = re.findall(r"private const val (REQ_\w+) = (\d+)",
                            self.servizio)
        valori = [int(v) for _, v in codici]
        self.assertEqual(len(valori), len(set(valori)), codici)
        self.assertIn(("REQ_QUIET_TRANSITION", "9"), codici)
        self.assertIn(("REQ_SNOOZE_END", "10"), codici)


class ArmamentoTest(unittest.TestCase):
    def setUp(self):
        self.servizio = sorgente("MusicWatchdogService.kt")

    def test_unico_punto_di_armamento_idempotente(self):
        # Dal passo 6.3 (Piano N° 69) la logica sta in QuietAndSnoozeAlarms.kt e le
        # chiamate ad AlarmManager nell'host del servizio (programSnoozeAlarm).
        nuovo = sorgente("QuietAndSnoozeAlarms.kt")
        sync = corpo(nuovo, "fun syncSnoozeAlarm",
                     "fun cancelSnoozeAlarm")
        # Scarta prima la pausa stantia/di altro boot, poi allinea solo se cambia.
        self.assertLess(sync.index("dropStaleSnooze(now)"),
                        sync.index("SnoozePolicy.alarmAtMs("))
        self.assertIn(
            "SnoozePolicy.shouldRearm(snoozeAlarmAtMs, next)", sync)
        self.assertIn("host.programSnoozeAlarm(next)", sync)
        host = corpo(self.servizio, "override fun programSnoozeAlarm",
                     "override fun cancelSnoozeAlarmIntent")
        self.assertIn("alarm.cancel(snoozePendingIntent())", host)
        # Un solo setAndAllowWhileIdle per la pausa, dentro l'host.
        self.assertEqual(host.count("setAndAllowWhileIdle"), 1)
        self.assertEqual(sync.count("setAndAllowWhileIdle"), 0)
        # Stato iniziale sconosciuto, come l'allarme delle ore di silenzio.
        self.assertIn(
            "var snoozeAlarmAtMs: Long? = "
            "SnoozePolicy.ALARM_UNKNOWN_MS",
            nuovo)

    def test_punti_di_armamento_e_cancellazione(self):
        s = self.servizio
        # Pausa manuale, conferma pausa automatica, «fino alla connessione»,
        # «Riprendi», fine pausa alla connessione, avvio e ogni controllo.
        self.assertGreaterEqual(
            s.count("syncSnoozeAlarm(")
            + sorgente("QuietAndSnoozeAlarms.kt").count("syncSnoozeAlarm("), 8)
        snooze = corpo(s, "private fun snooze(durationMs: Long)",
                       "private fun cancelPending()")
        self.assertIn("syncSnoozeAlarm(now)", snooze)
        fine_connessione = corpo(s, "private fun endSnoozeOnConnect()",
                                 "private fun resetPauseWatch()")
        self.assertIn("syncSnoozeAlarm()", fine_connessione)
        controllo = corpo(s, "private fun runCheck()",
                          "private fun startPlayback()")
        self.assertIn("syncSnoozeAlarm()", controllo)
        # «Ferma», distruzione e consegna a controllo fermo cancellano.
        self.assertGreaterEqual(s.count("cancelSnoozeAlarm()"), 4)
        stop = corpo(s, "if (intent?.action == ACTION_STOP)",
                     "if (intent?.action == ACTION_QUIET_TRANSITION)")
        self.assertIn("cancelSnoozeAlarm()", stop)
        distruggi = corpo(s, "override fun onDestroy()",
                          "override fun onBind")
        self.assertIn("cancelSnoozeAlarm()", distruggi)

    def test_consegna_solo_risveglio_con_guardie_fresche(self):
        consegna = corpo(self.servizio,
                         "if (intent?.action == ACTION_SNOOZE_END)",
                         "when (intent?.action)")
        # A controllo fermo non riaccende nulla; da attivo azzera lo stato
        # (allarme consumato) e lascia decidere il controllo postato sotto:
        # nessun avvio diretto da qui, nessun bypass di chiamata/silenzio/«chiedi».
        self.assertIn("if (!prefs.enabled)", consegna)
        self.assertIn("cancelSnoozeAlarm()", consegna)
        self.assertIn(
            "snoozeAlarmAtMs = SnoozePolicy.ALARM_UNKNOWN_MS", consegna)
        self.assertNotIn("startPlayback", consegna)
        self.assertNotIn("clearSnooze", consegna)

    def test_wake_e_idle_usano_allarme_e_tetto(self):
        wake = corpo(self.servizio, "private fun updateWakeLock()",
                     "private fun releaseWakeLock()")
        self.assertIn("timedSnoozeHold = snoozeAlarmArmed &&", wake)
        self.assertIn("DeviceProfiles.capsVolume(decision, effective(), "
                      "music.isInCall())", wake)
        controllo = corpo(self.servizio, "private fun runCheck()",
                          "private fun startPlayback()")
        self.assertIn("timedSnoozeAlarmArmed = SnoozePolicy.isAlarmArmed(",
                      controllo)
        self.assertIn(
            "capPollNeeded = DeviceProfiles.capsVolume("
            "startDecision(now), eff, inCall)",
            controllo)
        self.assertIn(
            "callRequiresPolling = inCall && modeListener == null", controllo)

    def test_nessuna_chiave_preferenze_nuova_per_la_pausa(self):
        # Formato invariato: l'allarme si ricava dalla scadenza già salvata.
        prefs = sorgente("Prefs.kt")
        chiavi = re.findall(r'KEY_SNOOZE\w* = "([^"]+)"', prefs)
        self.assertEqual(
            sorted(chiavi),
            ["snooze_boot", "snooze_is_auto", "snooze_until_elapsed",
             "snooze_until_reconnect"])


if __name__ == "__main__":
    unittest.main()

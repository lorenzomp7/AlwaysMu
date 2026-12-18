"""Cablaggio nel servizio dei passi 6.3-6.5 del Piano N° 69 (aggiunto dal QA, G15).

Il servizio non gira sulla JVM: le classi nuove sono provate dai test JVM, qui restano le
righe di collegamento in `MusicWatchdogService.kt` che nessun test eseguiva (host, punti di
chiamata, stato fermo). Controlli su righe esatte e conteggi: se cambiano di proposito si
aggiornano.
"""

import re
import unittest
from pathlib import Path

KT = Path(__file__).parent.parent / "app" / "src" / "main" / "java" / "com" / "alwaysmu" / "app"


def blocco_host(testo: str, nome: str) -> str:
    """Corpo di `private val <nome> = object : ... { ... }` (graffe bilanciate)."""
    inizio = testo.index(f"private val {nome} = object")
    apertura = testo.index("{", inizio)
    livello = 0
    for i in range(apertura, len(testo)):
        livello += testo[i] == "{"
        livello -= testo[i] == "}"
        if livello == 0:
            return testo[apertura:i]
    raise AssertionError(nome)


class CablaggioG15Test(unittest.TestCase):
    def setUp(self):
        self.s = (KT / "MusicWatchdogService.kt").read_text(encoding="utf-8")

    def assertRiga(self, riga: str, volte: int = 1):
        self.assertEqual(self.s.count(riga), volte, riga)

    # 6.3 fasce di silenzio e allarmi

    def test_consegna_degli_allarmi_riporta_lo_stato_a_sconosciuto(self):
        self.assertRiga("quietAndSnoozeAlarms.quietAlarmAtMs = QuietHoursPolicy.ALARM_UNKNOWN_MS")
        self.assertRiga("quietAndSnoozeAlarms.snoozeAlarmAtMs = SnoozePolicy.ALARM_UNKNOWN_MS")

    def test_host_degli_allarmi(self):
        h = blocco_host(self.s, "quietAndSnoozeAlarmsHost")
        self.assertIn("override val zone: ZoneId get() = ZoneId.systemDefault()", h)
        self.assertIn("override val serviceEnabled: Boolean get() = prefs.enabled", h)
        self.assertIn("override val snoozeUntil: Long get() = prefs.snoozeUntil", h)
        self.assertIn("override val snoozeUntilReconnect: Boolean get() = prefs.snoozeUntilReconnect", h)
        self.assertRegex(
            h, r"fun cancelQuietAlarmIntent\(\) \{\s*getSystemService\(AlarmManager::class\.java\)\?\.cancel\(quietPendingIntent\(\)\)")
        self.assertRegex(
            h, r"fun cancelSnoozeAlarmIntent\(\) \{\s*getSystemService\(AlarmManager::class\.java\)\?\.cancel\(snoozePendingIntent\(\)\)")
        self.assertIn("if (next == null) alarm.cancel(quietPendingIntent())", h)
        self.assertIn("if (next == null) alarm.cancel(snoozePendingIntent())", h)

    def test_punti_di_chiamata_degli_allarmi(self):
        self.assertRiga("quietAndSnoozeAlarms.cancelQuietAlarm()", 3)
        self.assertRiga("quietAndSnoozeAlarms.cancelSnoozeAlarm()", 4)
        self.assertRiga("quietAndSnoozeAlarms.syncSnoozeAlarm(now)", 3)
        self.assertRiga("quietAndSnoozeAlarms.syncSnoozeAlarm()", 4)
        self.assertRiga(
            "if (prefs.enabled) quietAndSnoozeAlarms.syncSnoozeAlarm(now) else quietAndSnoozeAlarms.cancelSnoozeAlarm()")
        self.assertRiga("private fun isQuietNow(): Boolean = quietAndSnoozeAlarms.isQuietNow()")
        self.assertRiga("val quietState = quietAndSnoozeAlarms.observeQuietOnCheck()")
        # Il ramo «Ferma» disattivato della consegna cancella l'allarme prima di fermare il servizio.
        self.assertRegex(
            self.s, r"ACTION_QUIET_TRANSITION\) \{\s*if \(!prefs\.enabled\) \{\s*quietAndSnoozeAlarms\.cancelQuietAlarm\(\)\s*stopSelf\(\)")
        self.assertRegex(
            self.s, r"ACTION_SNOOZE_END\) \{\s*if \(!prefs\.enabled\) \{\s*quietAndSnoozeAlarms\.cancelSnoozeAlarm\(\)\s*stopSelf\(\)")

    # 6.4 «Chiedi alla connessione»

    def test_host_della_domanda(self):
        h = blocco_host(self.s, "askOnConnectHost")
        self.assertIn("override val destroyed: Boolean get() = this@MusicWatchdogService.destroyed", h)
        self.assertIn("override val serviceEnabled: Boolean get() = prefs.enabled", h)
        self.assertIn("override fun waitOutputStatus(): String = getString(R.string.status_wait_output)", h)
        self.assertRegex(
            h, r"fun cancelAskNotification\(\) \{\s*getSystemService\(NotificationManager::class\.java\)\?\.cancel\(ASK_NOTIFICATION_ID\)")
        self.assertRegex(
            h, r"fun cancelAskNotificationOnAnswer\(\) \{\s*getSystemService\(NotificationManager::class\.java\)\.cancel\(ASK_NOTIFICATION_ID\)")

    def test_risposte_alla_domanda(self):
        self.assertRiga("ACTION_ASK_PLAY -> askOnConnectFlow.onAskAnswer(intent.getLongExtra(EXTRA_ASK_EPISODE, -1L), play = true)")
        self.assertRiga("ACTION_ASK_SKIP -> askOnConnectFlow.onAskAnswer(intent.getLongExtra(EXTRA_ASK_EPISODE, -1L), play = false)")
        self.assertRiga(
            "ACTION_ASK_OPEN -> askOnConnectFlow.onAskAnswer(intent.getLongExtra(EXTRA_ASK_EPISODE, -1L), play = false, opened = true)")

    def test_punti_di_chiamata_della_domanda(self):
        self.assertRiga("if (added == AddedOutput.CONNECT) askOnConnectFlow.armAsk(key)")
        self.assertRiga("askOnConnectFlow.armAsk(activeKey)", 2)
        self.assertRiga("askDeferred = askOnConnectFlow.askGateThenStart(eff, selectedApp)")
        self.assertRiga("if (playing) askOnConnectFlow.clearAskEpisode()")
        self.assertRiga("AskOnConnectPolicy.optInOffClears(askOnConnectFlow.askEpisode, askOnConnectFlow.sameAskDevice(), eff.askOnConnect)")
        self.assertRiga("askOnConnectFlow.askEpisode.phase == AskPhase.NONE && askOnConnectFlow.askPendingKeys.isEmpty()")
        self.assertRiga("get() = askOnConnectFlow.askEpisode", 3)
        self.assertRiga("override val askPendingKeys: Set<DeviceKey> get() = askOnConnectFlow.askPendingKeys")
        self.assertRiga("AskOnConnectPolicy.askHold(askOnConnectFlow.askEpisode, askOnConnectFlow.askBlipPending())", 3)
        self.assertRiga("AskOnConnectPolicy.askHold(askOnConnectFlow.askEpisode) && !askOnConnectFlow.askBlipPending()")
        # Prima l'episodio si chiude se serve, poi l'attesa del nuovo attivo si arma.
        self.assertRegex(
            self.s, r"askOnConnectFlow\.onAskOutputChanged\(beforeKey, now\)\s*askOnConnectFlow\.activatePendingAsk\(\)")
        # Il lampo si allunga prima del ricontrollo del servizio.
        self.assertRegex(
            self.s, r"askOnConnectFlow\.onConnectGraceOpened\(now, graceMs\)\s*postCheck\(\)\s*updateWakeLock\(\)")

    def test_testi_e_notifica_della_domanda(self):
        self.assertIn(
            "getString(if (askOnConnectFlow.askDeclinedNoNotif) R.string.status_ask_no_notif else R.string.status_ask_declined)",
            self.s)
        self.assertIn("askAction(ACTION_ASK_PLAY, REQ_ASK_PLAY, episodeId)", self.s)
        self.assertIn("askAction(ACTION_ASK_SKIP, REQ_ASK_SKIP, episodeId)", self.s)
        self.assertIn("askAction(ACTION_ASK_SKIP, REQ_ASK_DELETE, episodeId)", self.s)

    # 6.5 notifica e stato

    def test_host_dello_stato_e_letture_del_contatore(self):
        h = blocco_host(self.s, "serviceNotifierHost")
        self.assertIn("this@MusicWatchdogService::music.isInitialized && music.isVolumeFixed()", h)
        self.assertIn("prefs.lastStatus = value", h)
        self.assertIn("override val serviceEnabled: Boolean get() = prefs.enabled", h)
        self.assertIn("override fun volumeFixedText(): String = getString(R.string.status_volume_fixed)", h)
        self.assertRiga("private fun setStatus(text: String) = serviceNotifier.setStatus(text)")
        self.assertRiga("private fun setStatus(status: StatusText) = serviceNotifier.setStatus(status)")
        self.assertRiga("serviceNotifier.statusSeq", 6)
        self.assertRiga("playingStatusSeq == serviceNotifier.statusSeq")
        self.assertRiga("playingStatusSeq = serviceNotifier.statusSeq", 3)
        self.assertRiga("val statusSeqAtSchedule = serviceNotifier.statusSeq")
        self.assertRiga("attemptSeq.toLong(), statusSeqThen, serviceNotifier.statusSeq)")
        self.assertEqual(len(re.findall(r"\bstatusSeq\+\+", self.s)), 0)


if __name__ == "__main__":
    unittest.main()

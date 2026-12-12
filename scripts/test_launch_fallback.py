"""Guardie su apertura BAL (Piano N° 23) e avviso di ripartenza (Piano N° 39).

Verifica senza telefono: PendingIntent con opt-in BAL da Android 14 (creatore
e mittente), privilegio noto overlay/companion senza aperture alla cieca,
notifica toccabile opt-in con episodio in memoria, tocco come terza sorgente
di privilegio con guardie fresche, cooldown, cancellazioni e registro LNCH.
La logica pura (armamento, matrice, cooldown, finestra) è nei test JVM
LaunchFallbackPolicyTest/EventLogFormatTest.
"""

import re
import unittest
import xml.etree.ElementTree as ET
from pathlib import Path

ROOT = Path(__file__).parent.parent
MAIN = ROOT / "app" / "src" / "main"
KT = MAIN / "java" / "com" / "alwaysmu" / "app"
AND = "{http://schemas.android.com/apk/res/android}"


def sorgente(name: str) -> str:
    return (KT / name).read_text(encoding="utf-8")


def corpo(testo: str, inizio: str, fine: str) -> str:
    return testo[testo.index(inizio):testo.index(fine, testo.index(inizio))]


class BalTest(unittest.TestCase):
    def setUp(self):
        self.controller = sorgente("MusicController.kt")
        self.servizio = sorgente("MusicWatchdogService.kt")

    def test_pending_intent_bal_api34_creatore_e_mittente(self):
        helper = corpo(self.controller, "private fun startActivityWithBalOptIn",
                       "private companion object")
        self.assertIn("Build.VERSION_CODES.UPSIDE_DOWN_CAKE", helper)
        self.assertIn("context.startActivity(intent)", helper)
        self.assertIn("LaunchDispatch.DIRECT", helper)
        self.assertIn(
            "setPendingIntentCreatorBackgroundActivityStartMode(", helper)
        self.assertIn(
            "setPendingIntentBackgroundActivityStartMode(", helper)
        self.assertEqual(
            helper.count("ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED"),
            2)
        self.assertIn("PendingIntent.getActivity(", helper)
        # Helper parametrizzato (Piano N° 40): apertura/ricerca sul 23
        # storico (REQ_LAUNCH), richiesta Home sul suo 40 (REQ_HOME).
        self.assertIn("context, requestCode, intent,", helper)
        self.assertIn("const val REQ_LAUNCH = 23", self.controller)
        self.assertIn("const val REQ_HOME = 40", self.controller)
        self.assertIn(
            "PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_ONE_SHOT",
            helper)
        self.assertIn("creatorOptions.toBundle()", helper)
        self.assertIn(
            "pendingIntent.send(context, 0, null, null, null, null, "
            "senderOptions.toBundle())",
            helper)
        self.assertIn("LaunchDispatch.PI", helper)
        self.assertIn("LaunchDispatch.FAILED", helper)

    def test_nessuna_costante_api_successiva(self):
        for path in KT.glob("*.kt"):
            testo = path.read_text(encoding="utf-8")
            for vietata in (
                "MODE_BACKGROUND_ACTIVITY_START_ALLOW_IF_VISIBLE",
                "MODE_BACKGROUND_ACTIVITY_START_ALLOW_ALWAYS",
                "setPendingIntentCreatorBackgroundActivityLaunchAllowed",
            ):
                self.assertNotIn(vietata, testo, path.name)

    def test_intent_apertura_invariato_e_helper_riusato_da_q(self):
        launch = corpo(self.controller, "fun launchApp(pkg: String)",
                       "private fun startActivityWithBalOptIn")
        self.assertIn("getLaunchIntentForPackage(pkg)", launch)
        self.assertIn(
            "Intent.FLAG_ACTIVITY_NEW_TASK or "
            "Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED",
            launch)
        self.assertIn("startActivityWithBalOptIn(intent, REQ_LAUNCH)", launch)
        ricerca = corpo(self.controller, "fun playFromSearch(pkg: String)",
                        "// ---------- App comandabili")
        self.assertIn("startActivityWithBalOptIn(intent, REQ_LAUNCH)", ricerca)
        # Cancello overlay della ricerca vuota invariato nel servizio.
        send_search = corpo(self.servizio, "private fun sendSearch",
                            "/**\n     * Apre l'app se il tetto")
        self.assertIn("if (!music.canLaunchFromBackground()) return false",
                      send_search)

    def test_privilegio_overlay_o_companion_fail_closed(self):
        privilegio = corpo(
            self.controller, "fun hasBackgroundLaunchPrivilege()",
            "/** true se [pkg] ha un intent")
        self.assertIn("if (canLaunchFromBackground()) return true", privilegio)
        self.assertIn("Build.VERSION_CODES.S", privilegio)
        self.assertIn("CompanionWakeManager.associatedCount(context) > 0",
                      privilegio)
        self.assertIn("catch (_: Exception)", privilegio)
        companion = sorgente("CompanionWakeManager.kt")
        self.assertIn("fun associatedCount(context: Context): Int", companion)
        # Disponibilità L e openAndPlay usano il privilegio; righe permessi e
        # probe di compatibilità restano sull'overlay.
        self.assertIn(
            "attemptCanOpenApp && noSession && "
            "music.hasBackgroundLaunchPrivilege()",
            self.servizio)
        # Piano N° 40: privilegio noto e finestra del tocco separati, per la
        # sorgente TAP solo quando il tocco è l'unico privilegio.
        self.assertIn("val otherPrivilege = music.hasBackgroundLaunchPrivilege()",
                      self.servizio)
        self.assertIn("val hasPrivilege = otherPrivilege || tapWindowActive",
                      self.servizio)
        self.assertIn("canLaunchFromBackground = canLaunchFromBackground(),",
                      self.controller)
        self.assertIn("overlayGranted = music.canLaunchFromBackground(),",
                      sorgente("MainActivity.kt"))

    def test_registro_lnch_invio_e_contabilita_invariata(self):
        launch = corpo(self.servizio, "private fun launch(pkg: String)",
                        "private fun methodLabel")
        self.assertLess(launch.index("budget.record(StartCommand.LAUNCH)"),
                        launch.index("music.launchApp(pkg)"))
        self.assertIn(
            "log(LogType.LAUNCH, pkg, dispatch.name, "
            "Build.VERSION.SDK_INT.toLong())",
            launch)
        self.assertIn('LAUNCH("LNCH")', sorgente("EventLog.kt"))


class AvvisoTest(unittest.TestCase):
    def setUp(self):
        self.servizio = sorgente("MusicWatchdogService.kt")
        self.policy = sorgente("LaunchFallbackPolicy.kt")
        self.prefs = sorgente("Prefs.kt")

    def test_opt_in_spento_di_default_e_cooldown_persistito(self):
        self.assertIn(
            'KEY_LAUNCH_FALLBACK_NOTIFICATION_ENABLED = '
            '"launch_fallback_notification_enabled"',
            self.prefs)
        self.assertIn(
            "sp.getBoolean(KEY_LAUNCH_FALLBACK_NOTIFICATION_ENABLED, false)",
            self.prefs)
        self.assertIn(
            'KEY_LAUNCH_FALLBACK_LAST_SHOWN_AT = '
            '"launch_fallback_last_shown_at"',
            self.prefs)
        self.assertIn("sp.getLong(KEY_LAUNCH_FALLBACK_LAST_SHOWN_AT, 0L)",
                      self.prefs)
        # Corrotto = spento / zero.
        blocco = corpo(self.prefs, "var launchFallbackNotificationEnabled",
                       "var launchFallbackLastShownAt")
        self.assertIn("catch (_: ClassCastException)", blocco)
        self.assertIn("const val NOTIFICATION_TIMEOUT_MS = 60_000L",
                      self.policy)
        self.assertIn("const val TAP_WINDOW_MS = 10_000L", self.policy)
        self.assertIn("const val COOLDOWN_MS = 30 * 60_000L", self.policy)

    def test_checkbox_avanzate_e_configurazione_attiva(self):
        layout = (MAIN / "res" / "layout" / "activity_main.xml").read_text(
            encoding="utf-8")
        avanzate = corpo(layout, 'android:id="@+id/serviceAdvancedContent"',
                         'android:id="@+id/quietHours"')
        self.assertIn('android:id="@+id/launchFallbackNotification"', avanzate)
        self.assertIn("@string/launch_fallback_notification", avanzate)
        self.assertIn("@string/launch_fallback_notification_note", avanzate)
        strings = (MAIN / "res" / "values" / "strings.xml").read_text(
            encoding="utf-8")
        self.assertIn(
            "Avvisami se non posso aprire l\\'app musicale", strings)
        self.assertIn(
            "Se l\\'apertura in background è bloccata, mostro una notifica: "
            "toccandola riprovo subito. In pausa, in chiamata o nelle ore di "
            "silenzio il tocco non avvia la musica.",
            strings)
        main = sorgente("MainActivity.kt")
        self.assertIn("R.id.launchFallbackNotification", main)
        self.assertIn("prefs.launchFallbackNotificationEnabled = checked",
                      main)
        self.assertIn("prefs.launchFallbackNotificationEnabled ||", main)

    def test_canale_notifica_id4_contenuto_solo_etichetta(self):
        s = self.servizio
        self.assertIn(
            'private const val LAUNCH_FALLBACK_CHANNEL_ID = "launch_fallback"',
            s)
        self.assertIn("private const val LAUNCH_FALLBACK_NOTIFICATION_ID = 4", s)
        canale = corpo(s, "val launchFallbackChannel",
                       "getSystemService(NotificationManager::class.java)\n"
                       "            .createNotificationChannels(")
        self.assertIn("NotificationManager.IMPORTANCE_HIGH", canale)
        self.assertIn("R.string.channel_launch_fallback_name", canale)
        self.assertIn("R.string.channel_launch_fallback_description", canale)
        strings = (MAIN / "res" / "values" / "strings.xml").read_text(
            encoding="utf-8")
        self.assertIn(">Ripartenza musica<", strings)
        self.assertIn("Tocca per far ripartire %1$s", strings)
        self.assertIn(
            "AlwaysMu non può aprire %1$s in background senza «Mostra sopra "
            "altre app». Tocca per riprovare adesso.",
            strings)
        presenta = corpo(s, "private fun presentLaunchFallback",
                         "// ------------------------------------------------------------------\n"
                         "    // Ore di silenzio")
        self.assertIn("R.drawable.ic_notification", presenta)
        self.assertIn("candidate.label", presenta)
        self.assertNotIn("candidate.pkg)", presenta.split("log(LogType.LAUNCH")[0]
                         .replace("launchFallbackPkg = candidate.pkg", ""))
        self.assertIn("NotificationCompat.CATEGORY_REMINDER", presenta)
        self.assertIn("NotificationCompat.PRIORITY_HIGH", presenta)
        self.assertIn("NotificationCompat.VISIBILITY_PRIVATE", presenta)
        self.assertIn(".setOnlyAlertOnce(true)", presenta)
        self.assertIn(".setAutoCancel(true)", presenta)
        self.assertIn(
            ".setTimeoutAfter(LaunchFallbackPolicy.NOTIFICATION_TIMEOUT_MS)",
            presenta)
        self.assertIn("NotificationCompat.BigTextStyle().bigText(text)",
                      presenta)
        # Zero azioni: il corpo è il tocco, swipe è la chiusura.
        self.assertNotIn(".addAction(", presenta)
        self.assertIn(".setContentIntent(", presenta)
        self.assertIn(".setDeleteIntent(", presenta)
        self.assertIn("ACTION_LAUNCH_FALLBACK_TAP", presenta)
        self.assertIn("ACTION_LAUNCH_FALLBACK_DISMISS", presenta)

    def test_pending_intent_tocco_chiusura_immutabili_request_unici(self):
        s = self.servizio
        azione = corpo(s, "private fun launchFallbackAction",
                       "private fun maybePresentLaunchFallback")
        self.assertIn("PendingIntent.getService(", azione)
        self.assertIn("MusicWatchdogService::class.java", azione)
        self.assertIn("putExtra(EXTRA_LAUNCH_FALLBACK_EPISODE, episodeId)",
                      azione)
        self.assertIn("putExtra(EXTRA_REASON, StartReason.RESTART.code)",
                      azione)
        self.assertIn(
            "PendingIntent.FLAG_IMMUTABLE or "
            "PendingIntent.FLAG_UPDATE_CURRENT",
            azione)
        codici = re.findall(r"private const val (REQ_\w+) = (\d+)", s)
        valori = [int(v) for _, v in codici]
        self.assertEqual(len(valori), len(set(valori)), codici)
        self.assertIn(("REQ_LAUNCH_FALLBACK_TAP", "11"), codici)
        self.assertIn(("REQ_LAUNCH_FALLBACK_DISMISS", "12"), codici)
        id_notifiche = re.findall(
            r"private const val (\w*NOTIFICATION_ID|NOTIF_ID) = (\d+)", s)
        valori_id = [int(v) for _, v in id_notifiche]
        self.assertEqual(len(valori_id), len(set(valori_id)), id_notifiche)
        self.assertIn(("LAUNCH_FALLBACK_NOTIFICATION_ID", "4"), id_notifiche)

    def test_nessun_full_screen_permesso_o_componente_nuovo(self):
        for path in list(KT.glob("*.kt")) + [
                MAIN / "AndroidManifest.xml",
                ROOT / "app" / "src" / "completa" / "AndroidManifest.xml"]:
            testo = path.read_text(encoding="utf-8")
            self.assertNotIn("fullScreenIntent", testo, path.name)
            self.assertNotIn("USE_FULL_SCREEN_INTENT", testo, path.name)
            self.assertNotIn("launch_fallback", testo, path.name) \
                if path.suffix == ".xml" else None
        permessi = []
        for path in (MAIN / "AndroidManifest.xml",
                     ROOT / "app" / "src" / "completa" / "AndroidManifest.xml"):
            permessi += [el.get(f"{AND}name") or "" for el in
                         ET.parse(path).getroot().iter("uses-permission")]
        self.assertEqual(sorted(set(permessi)), sorted([
            "android.permission.FOREGROUND_SERVICE",
            "android.permission.FOREGROUND_SERVICE_SPECIAL_USE",
            "android.permission.POST_NOTIFICATIONS",
            "android.permission.RECEIVE_BOOT_COMPLETED",
            "android.permission.WAKE_LOCK",
            "android.permission.SYSTEM_ALERT_WINDOW",
            "android.permission.REQUEST_IGNORE_BATTERY_OPTIMIZATIONS",
            "android.permission.MODIFY_AUDIO_SETTINGS",
            "android.permission.ACCESS_NETWORK_STATE",
            "android.permission.REQUEST_OBSERVE_COMPANION_DEVICE_PRESENCE",
            "android.permission."
            "REQUEST_COMPANION_START_FOREGROUND_SERVICES_FROM_BACKGROUND",
        ]))

    def test_azioni_servizio_esistenti_invariate(self):
        for azione in (
            'ACTION_STOP = "com.alwaysmu.app.STOP"',
            'ACTION_CHECK_NOW = "com.alwaysmu.app.CHECK_NOW"',
            'ACTION_SNOOZE_15 = "com.alwaysmu.app.SNOOZE_15"',
            'ACTION_SNOOZE_60 = "com.alwaysmu.app.SNOOZE_60"',
            'ACTION_SNOOZE_RECONNECT = "com.alwaysmu.app.SNOOZE_RECONNECT"',
            'ACTION_RESUME = "com.alwaysmu.app.RESUME"',
            'ACTION_ASK_PLAY = "com.alwaysmu.app.ASK_PLAY"',
            'ACTION_ASK_SKIP = "com.alwaysmu.app.ASK_SKIP"',
            'ACTION_QUIET_TRANSITION = "com.alwaysmu.app.QUIET_TRANSITION"',
            'ACTION_SNOOZE_END = "com.alwaysmu.app.SNOOZE_END"',
            'ACTION_LAUNCH_FALLBACK_TAP = '
            '"com.alwaysmu.app.LAUNCH_FALLBACK_TAP"',
            'ACTION_LAUNCH_FALLBACK_DISMISS = '
            '"com.alwaysmu.app.LAUNCH_FALLBACK_DISMISS"',
        ):
            self.assertIn(azione, self.servizio)

    def test_tocco_chiusura_in_testa_prima_di_enabled_true(self):
        s = self.servizio
        testa = corpo(s, "override fun onStartCommand",
                      "if (intent?.action == ACTION_STOP)")
        self.assertIn("ACTION_LAUNCH_FALLBACK_TAP", testa)
        self.assertIn("ACTION_LAUNCH_FALLBACK_DISMISS", testa)
        self.assertEqual(testa.count("if (!prefs.enabled)"), 2)
        self.assertEqual(testa.count("stopSelf()"), 2)
        self.assertEqual(testa.count("return START_NOT_STICKY"), 2)
        self.assertIn("return START_STICKY", testa)
        self.assertLess(s.index("ACTION_LAUNCH_FALLBACK_TAP"),
                        s.index("prefs.enabled = true"))
        # La chiusura consumata non posta controlli.
        chiusura = corpo(s, "private fun onLaunchFallbackDismiss",
                         "private fun onLaunchFallbackTimeout")
        self.assertIn('clearLaunchFallback("DISMISS")', chiusura)
        self.assertNotIn("checkRunnable", chiusura)
        self.assertNotIn("startPlayback", chiusura)

    def test_presentazione_solo_fine_tentativo_senza_musica(self):
        s = self.servizio
        self.assertEqual(s.count("maybePresentLaunchFallback(result, failureNoticeShown)"), 1)
        fine = corpo(s, "private fun finishAttempt",
                     "private fun onAttemptFinished")
        self.assertIn("maybePresentLaunchFallback(result, failureNoticeShown)",
                      fine)
        self.assertIn("val failureNoticeShown = if (retry.shouldNotify)",
                      fine)
        presenta = corpo(s, "private fun maybePresentLaunchFallback",
                         "private fun presentLaunchFallback")
        self.assertIn("resultNoMusic = result == AttemptResult.NO_MUSIC",
                      presenta)
        self.assertIn("failureNoticeShownThisFinish = failureNoticeShown",
                      presenta)
        self.assertIn("LaunchFallbackDecision.NOTIFICATIONS_OFF", presenta)
        self.assertIn('"NONOTIF"', presenta)
        # Armamento solo nel ramo apertura: L privilegio/nessun privilegio
        # più U nessun privilegio e U dispatch fallito (Piano N° 33).
        self.assertEqual(s.count("LaunchFallbackPolicy.arm("), 4)
        apri = corpo(s, "private fun openAndPlay",
                     "private fun playThenVerify")
        self.assertEqual(apri.count("LaunchFallbackPolicy.arm("), 4)
        self.assertIn("attemptCanOpenApp = attemptCanOpenApp", apri)
        self.assertIn("backoffCanLaunch = true", apri)
        self.assertIn("suppressRearm = launchFallbackTapAttemptSeq == attemptSeq",
                      apri)
        # Intent di avvio assente: nessun candidato per entrambi i motivi
        # (NO_PRIVILEGE e DISPATCH_FAILED), guardia unica in testa ad arm().
        self.assertIn("!launchIntentPresent", self.policy)

    def test_tocco_finestra_terza_sorgente_privilegio(self):
        s = self.servizio
        tocco = corpo(s, "private fun onLaunchFallbackTap",
                      "private fun onLaunchFallbackDismiss")
        self.assertIn('clearLaunchFallback("TAP")', tocco)
        self.assertIn(
            "launchFallbackTapUntilMs = now + "
            "LaunchFallbackPolicy.TAP_WINDOW_MS",
            tocco)
        primo = corpo(s, "private fun sendFirstPlay",
                      "private fun firstKeyPlay")
        self.assertIn("LaunchFallbackPolicy.tapWindowActive(", primo)
        self.assertIn("attemptCanOpenApp", primo)
        self.assertIn("RelaunchBackoff.canLaunch(", primo)
        self.assertLess(primo.index("openAndPlay(app, pkg)"),
                        primo.index("val noSession"))
        apri = corpo(s, "private fun openAndPlay",
                     "private fun playThenVerify")
        self.assertIn("LaunchFallbackPolicy.tapWindowActive(", apri)

    def test_cancellazioni_e_sync_nel_controllo(self):
        s = self.servizio
        controllo = corpo(s, "private fun runCheck",
                          "private fun startPlayback")
        self.assertIn("syncLaunchFallback()", controllo)
        sync = corpo(s, "private fun syncLaunchFallback",
                     "private fun onLaunchFallbackTap")
        self.assertIn('clearLaunchFallback("TIMEOUT")', sync)
        self.assertIn("prefs.launchFallbackNotificationEnabled", sync)
        self.assertIn("music.isAnyMusicPlaying()", sync)
        # Unico punto che cancella la notifica id 4, più la pulizia in onCreate.
        self.assertEqual(s.count("cancel(LAUNCH_FALLBACK_NOTIFICATION_ID)"), 2)
        for inizio, fine in (
            ("if (intent?.action == ACTION_STOP)",
             "if (intent?.action == ACTION_QUIET_TRANSITION)"),
            ("override fun onDestroy()", "override fun onBind"),
            ("private fun finishPlaying", "private fun finishAttempt"),
            ("private fun snooze(durationMs: Long)",
             "private fun cancelPending()"),
            ("private fun onCallSeen()", "private fun endSnoozeOnConnect"),
        ):
            self.assertIn("clearLaunchFallback()", corpo(s, inizio, fine),
                          inizio)

    def test_registro_lnch_avviso_senza_etichette(self):
        eventi = sorgente("EventLog.kt")
        for dettaglio in ("SHOWN", "TAP", "DISMISS", "TIMEOUT", "NONOTIF"):
            self.assertIn(f'"{dettaglio}"', eventi)
            self.assertIn(f'"{dettaglio}"', self.servizio)
        blocco = corpo(eventi, "LogType.LAUNCH ->",
                       "LogType.HOLD ->")
        self.assertNotIn("app(e.pkg)", blocco)
        # Cooldown scritto solo a presentazione riuscita.
        self.assertEqual(
            self.servizio.count("prefs.launchFallbackLastShownAt ="), 1)

    def test_standard_e_completa_stesso_codice(self):
        # Policy e presentazione in main, nessun ramo sul flavor.
        self.assertNotIn("HAS_MEDIA_LISTENER", self.policy)
        presenta = corpo(self.servizio, "private fun presentLaunchFallback",
                         "// ------------------------------------------------------------------\n"
                         "    // Ritorno alla Home")
        self.assertNotIn("HAS_MEDIA_LISTENER", presenta)


if __name__ == "__main__":
    unittest.main()

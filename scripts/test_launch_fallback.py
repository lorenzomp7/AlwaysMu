"""Guardie su apertura BAL (Piano N° 23) e avviso di ripartenza (Piano N° 39).

Verifica senza telefono: PendingIntent con opt-in BAL da Android 14 (creatore
e mittente), privilegio noto overlay/companion senza aperture alla cieca,
notifica toccabile sempre attiva con episodio in memoria, tocco che apre l'app
da un'attività con guardie fresche, cancellazioni e registro LNCH.
La logica pura (armamento, matrice, tocco, sincronizzazione, costanti) è nei
test JVM LaunchFallbackPolicyTest/EventLogFormatTest; episodio, scadenza,
tocco e righe LNCH nel notifier in LaunchFallbackNotifierTest (Piano N° 69,
passo 6); codice LNCH e righe dell'avviso senza etichette in
GuardieComportamentoTest; permessi, manifest, layout e testi in
test_manifest.py. Qui resta il cablaggio in servizio, notifier, controller,
Prefs e MainActivity, che non è una policy pura.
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


class BalTest(unittest.TestCase):
    def setUp(self):
        self.controller = sorgente("MusicController.kt")
        self.servizio = sorgente("MusicWatchdogService.kt")

    def test_pending_intent_bal_api34_creatore_e_mittente(self):
        helper = corpo(self.controller, "private fun startActivityWithBalOptIn",
                       "private companion object")
        self.assertIn("Build.VERSION_CODES.UPSIDE_DOWN_CAKE", helper)
        self.assertIn("context.startActivity(intent)", helper)
        self.assertIn("LaunchDispatchPolicy.dispatch(", helper)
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
        # Ora tramite EmptyCommandPolicy (Piano N° 13): la ricerca vuota resta dietro
        # l'overlay, la playlist dietro il privilegio delle altre aperture.
        self.assertIn("canLaunchFromBackground = action is EmptyResume.Search && music.canLaunchFromBackground()",
                      send_search)
        self.assertIn("music.hasBackgroundLaunchPrivilege()", send_search)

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
        # La finestra del tocco non è un privilegio di apertura (voce 39).
        self.assertIn("val otherPrivilege = music.hasBackgroundLaunchPrivilege()",
                      self.servizio)
        self.assertIn("val hasPrivilege = otherPrivilege",
                      self.servizio)
        self.assertIn("canLaunchFromBackground = canLaunchFromBackground(),",
                      self.controller)
        # La lista dei permessi (voce 56) sta in PermissionPanel (voce 57).
        self.assertIn("overlayGranted = music.canLaunchFromBackground(),",
                      sorgente("PermissionPanel.kt"))

    def test_registro_lnch_invio_e_contabilita_invariata(self):
        launch = corpo(self.servizio, "private fun launch(pkg: String)",
                        "private fun methodLabel")
        self.assertLess(launch.index("budget.record(StartCommand.LAUNCH)"),
                        launch.index("music.launchApp(pkg)"))
        self.assertIn(
            "log(LogType.LAUNCH, pkg, dispatch.name, "
            "Build.VERSION.SDK_INT.toLong())",
            launch)


class AvvisoTest(unittest.TestCase):
    def setUp(self):
        self.servizio = sorgente("MusicWatchdogService.kt")
        # Episodio, scadenza, finestra del tocco e registro stanno nel notifier
        # (Piano N° 69, passo 6); la notifica Android resta nel servizio.
        self.notifier = sorgente("LaunchFallbackNotifier.kt")
        self.policy = sorgente("LaunchFallbackPolicy.kt")
        self.prefs = sorgente("Prefs.kt")

    def test_canale_notifica_id4_contenuto_solo_etichetta(self):
        s = self.servizio
        self.assertIn("private const val LAUNCH_FALLBACK_NOTIFICATION_ID = 4", s)
        canale = corpo(s, "val launchFallbackChannel",
                       "manager.deleteNotificationChannel(")
        self.assertIn("NotificationManager.IMPORTANCE_HIGH", canale)
        self.assertIn("R.string.channel_launch_fallback_name", canale)
        self.assertIn("R.string.channel_launch_fallback_description", canale)
        presenta = corpo(s, "private fun notifyLaunchFallback",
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
        self.assertIn("ACTION_LAUNCH_FALLBACK_DISMISS", presenta)

    def test_pending_intent_tocco_chiusura_immutabili_request_unici(self):
        s = self.servizio
        azione = corpo(s, "private fun launchFallbackAction",
                       "private fun notifyLaunchFallback")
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

    def test_nessun_full_screen_nel_codice(self):
        # Manifest e permessi in test_manifest.py.
        for path in KT.glob("*.kt"):
            testo = path.read_text(encoding="utf-8")
            self.assertNotIn("fullScreenIntent", testo, path.name)
            self.assertNotIn("USE_FULL_SCREEN_INTENT", testo, path.name)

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
        chiusura = corpo(self.notifier, "fun onLaunchFallbackDismiss",
                         "private fun onLaunchFallbackTimeout")
        self.assertIn('clearLaunchFallback("DISMISS")', chiusura)
        self.assertNotIn("checkRunnable", chiusura)
        self.assertNotIn("startPlayback", chiusura)

    def test_presentazione_solo_fine_tentativo_senza_musica(self):
        s = self.servizio
        self.assertEqual(s.count("maybePresentLaunchFallback(result)"), 1)
        fine = corpo(s, "private fun finishAttempt",
                     "private fun onAttemptFinished")
        self.assertIn("launchFallbackNotifier.maybePresentLaunchFallback(result)", fine)
        presenta = corpo(self.notifier, "fun maybePresentLaunchFallback",
                         "private fun presentLaunchFallback")
        self.assertIn("resultNoMusic = result == AttemptResult.NO_MUSIC",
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
        self.assertIn(
            "suppressRearm = launchFallbackNotifier.launchFallbackTapAttemptSeq == attemptSeq",
            apri)
        # Intent di avvio assente: nessun candidato per entrambi i motivi
        # (NO_PRIVILEGE e DISPATCH_FAILED), guardia unica in testa ad arm().
        self.assertIn("!launchIntentPresent", self.policy)

    def test_tocco_finestra_terza_sorgente_privilegio(self):
        s = self.servizio
        tocco = corpo(self.notifier, "fun onLaunchFallbackTap",
                      "fun onLaunchFallbackDismiss")
        self.assertIn('clearLaunchFallback("TAP")', tocco)
        self.assertIn(
            "launchFallbackTapUntilMs = now + "
            "LaunchFallbackPolicy.TAP_WINDOW_MS",
            tocco)
        primo = corpo(s, "private fun sendFirstPlay",
                      "private fun firstKeyPlay")
        self.assertIn("LaunchFallbackPolicy.tapOpened(", primo)
        self.assertIn("attemptCanOpenApp", primo)
        self.assertLess(primo.index("openAndPlay(app, pkg)"),
                        primo.index("val noSession"))
        apri = corpo(s, "private fun openAndPlay",
                     "private fun playThenVerify")
        self.assertIn("LaunchFallbackPolicy.openStep(", apri)

    def test_cancellazioni_e_sync_nel_controllo(self):
        s = self.servizio
        controllo = corpo(s, "private fun runCheck",
                          "private fun startPlayback")
        self.assertIn("syncLaunchFallback()", controllo)
        sync = corpo(self.notifier, "fun syncLaunchFallback",
                     "fun onLaunchFallbackTap")
        self.assertIn('clearLaunchFallback("TIMEOUT")', sync)
        self.assertIn("host.isAnyMusicPlaying()", sync)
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

    def test_registro_lnch_avviso_dal_servizio(self):
        # Testi senza etichette: GuardieComportamentoTest/EventLogFormatTest.
        for dettaglio in ("SHOWN", "TAP", "DISMISS", "TIMEOUT", "NONOTIF"):
            self.assertIn(f'"{dettaglio}"', self.notifier)

    def test_standard_e_completa_stesso_codice(self):
        # Policy e presentazione in main, nessun ramo sul flavor.
        self.assertNotIn("HAS_MEDIA_LISTENER", self.policy)
        self.assertNotIn("HAS_MEDIA_LISTENER", self.notifier)
        presenta = corpo(self.servizio, "private fun notifyLaunchFallback",
                         "// ------------------------------------------------------------------\n"
                         "    // Ore di silenzio")
        self.assertNotIn("HAS_MEDIA_LISTENER", presenta)
        # Il notifier non ha import Android: orologio, pianificatore e host sono sostituibili.
        self.assertNotIn("import android", self.notifier)
        self.assertNotIn("import androidx", self.notifier)
        self.assertIn(
            "launchFallbackNotifier = LaunchFallbackNotifier(music, SystemClockClock, "
            "HandlerScheduler(handler), launchFallbackHost)", self.servizio)


class CablaggioServizioTest(unittest.TestCase):
    """Punti di chiamata del servizio verso LaunchFallbackNotifier (Piano N° 69, passo 6): stessa
    funzione del servizio di prima, nessuna chiamata persa o spostata. QA G14."""

    ATTESI = sorted([
        ("syncLaunchFallback", "pauseProbeRunnable"), ("syncLaunchFallback", "runCheck"),
        ("clearLaunchFallback", "pauseConfirmRunnable"), ("clearLaunchFallback", "onCreate"),
        ("clearLaunchFallback", "onStartCommand"), ("clearLaunchFallback", "onStartCommand"),
        ("clearLaunchFallback", "onStartCommand"), ("clearLaunchFallback", "onStartCommand"),
        ("clearLaunchFallback", "onDestroy"), ("clearLaunchFallback", "onCallSeen"),
        ("clearLaunchFallback", "snooze"), ("clearLaunchFallback", "onSessionState"),
        ("clearLaunchFallback", "finishPlaying"), ("clearLaunchFallback", "postAttempt"),
        ("onLaunchFallbackTap", "onStartCommand"), ("onLaunchFallbackDismiss", "onStartCommand"),
        ("maybePresentLaunchFallback", "finishAttempt"),
    ])

    HOST_ATTESO = [
        "override val attemptSeq: Int get() = this@MusicWatchdogService.attemptSeq",
        "override val attemptInProgress: Boolean get() = this@MusicWatchdogService.attemptInProgress",
        "override val destroyed: Boolean get() = this@MusicWatchdogService.destroyed",
        "override val serviceEnabled: Boolean get() = prefs.enabled",
        "override val snoozeUntil: Long get() = prefs.snoozeUntil",
        "override val snoozeUntilReconnect: Boolean get() = prefs.snoozeUntilReconnect",
        "override val askEpisode: AskEpisode get() = this@MusicWatchdogService.askEpisode",
        "override val askPendingKeys: Set<DeviceKey> get() = this@MusicWatchdogService.askPendingKeys",
        "override val sessionErrorSince: Long? get() = this@MusicWatchdogService.sessionErrorSince",
        "override val sdkInt: Int get() = Build.VERSION.SDK_INT",
        "override fun isQuietNow(): Boolean = this@MusicWatchdogService.isQuietNow()",
        "override fun dropStaleSnooze(now: Long) = this@MusicWatchdogService.dropStaleSnooze(now)",
        "override fun startDecisionNow(now: Long): OutputDecision = this@MusicWatchdogService.startDecisionNow(now)",
        "override fun isAnyMusicPlaying(): Boolean = music.isAnyMusicPlaying()",
        "override fun playbackPhase(): PlaybackPhase = music.playbackPhase()",
        "override fun canPresentLaunchFallback(): Boolean = this@MusicWatchdogService.canPresentLaunchFallback()",
        "override fun notifyLaunchFallback(episodeId: Long, candidate: LaunchFallbackPolicy.Candidate): Boolean = this@MusicWatchdogService.notifyLaunchFallback(episodeId, candidate)",
        "override fun cancelLaunchFallbackNotification() { getSystemService(NotificationManager::class.java)?.cancel(LAUNCH_FALLBACK_NOTIFICATION_ID) }",
        "override fun log(type: LogType, pkg: String, detail: String, value: Long) = this@MusicWatchdogService.log(type, pkg, detail, value)",
        "override fun flushLog() = this@MusicWatchdogService.flushLog()",
    ]

    @staticmethod
    def _sostegni(servizio, nome, interfaccia):
        inizio = servizio.index("private val " + nome + " = object : " + interfaccia + " {")
        blocco = servizio[inizio:servizio.index("\n    }\n", inizio)]
        testo = " ".join(blocco.split("{", 1)[1].split())
        return [p.strip() for p in re.split(r" (?=override )", " " + testo.strip()) if p.strip()]

    def test_host_delega_al_servizio_come_prima(self):
        servizio = (KT / "MusicWatchdogService.kt").read_text(encoding="utf-8")
        self.assertEqual(self._sostegni(servizio, "launchFallbackHost", "LaunchFallbackHost"), self.HOST_ATTESO)

    def test_notifica_android_resta_nel_servizio_con_catch_che_restituisce_false(self):
        servizio = (KT / "MusicWatchdogService.kt").read_text(encoding="utf-8")
        nota = servizio[servizio.index("private fun notifyLaunchFallback"):]
        nota = nota[:nota.index("// ------------------------------------------------------------------")]
        self.assertIn("effectiveFor(activeKey).ignoreQuietHours", nota)
        catch = nota[nota.index("catch (_: Exception)"):]
        self.assertIn("return false", catch)
        self.assertNotIn("return true", catch[:catch.index("}")])
        self.assertTrue(nota.rstrip().endswith("return true\n    }"))

    def test_punti_di_chiamata_per_funzione(self):
        intestazione = re.compile(
            r"^    (?:(?:private|override|internal|protected) )*(?:fun|val|var) (?:<[^>]*> )?(\w+)")
        chiamata = re.compile(
            r"launchFallbackNotifier\.(clearLaunchFallback|syncLaunchFallback|onLaunchFallbackTap"
            r"|onLaunchFallbackDismiss|maybePresentLaunchFallback)\(")
        servizio = (KT / "MusicWatchdogService.kt").read_text(encoding="utf-8")
        trovate, corrente = [], None
        for riga in servizio.split("\n"):
            m = intestazione.match(riga)
            if m:
                corrente = m.group(1)
            for c in chiamata.finditer(riga):
                trovate.append((c.group(1), corrente))
        self.assertEqual(sorted(trovate), self.ATTESI)

    def test_creazione_in_on_create_prima_dei_callback(self):
        servizio = (KT / "MusicWatchdogService.kt").read_text(encoding="utf-8")
        creazione = servizio.index("launchFallbackNotifier = LaunchFallbackNotifier(")
        self.assertGreater(creazione, servizio.index("override fun onCreate()"))
        self.assertLess(creazione, servizio.index("music.registerOutputCallback("))
        self.assertLess(creazione, servizio.index("music.registerPlaybackCallback("))
        self.assertEqual(servizio.count("launchFallbackNotifier = LaunchFallbackNotifier("), 1)
        self.assertIn("private lateinit var launchFallbackNotifier: LaunchFallbackNotifier", servizio)


if __name__ == "__main__":
    unittest.main()

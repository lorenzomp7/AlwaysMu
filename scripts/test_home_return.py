"""Guardie sul ritorno alla Home (Piano N° 40): python3 -m unittest discover -s scripts

Verifica senza telefono: opt-in globale e per dispositivo (AMDEV8, «come le
generali» di default), globale spento di default, nessun permesso
o componente nuovo, intent Home con solo FLAG_ACTIVITY_NEW_TASK e request
code 40 nell'helper BAL parametrizzato, guardie fail-closed nel controller
(schermo, keyguard, primo piano), armamento solo da apertura riuscita
L/TAP/Q, scheduling dopo finishAttempt PLAYING senza wake lock, token
dedicato, testi italiani con il limite dichiarato. La matrice delle
guardie e i confini sono nei test JVM HomeReturnPolicyTest.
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


class PrefsTest(unittest.TestCase):
    def test_opt_in_globale_e_per_dispositivo_spento_di_default(self):
        prefs = sorgente("Prefs.kt")
        self.assertIn('KEY_HOME_RETURN_ENABLED = "home_return_enabled"', prefs)
        blocco = corpo(prefs, "var homeReturnEnabled", "var firstRunSetupDone")
        self.assertIn("getBoolean(KEY_HOME_RETURN_ENABLED, false)", blocco)
        self.assertIn("ClassCastException", blocco)
        # Globale e per dispositivo (Piano N° 40): campo home di AMDEV8, null = generali.
        profili = sorgente("DeviceProfiles.kt")
        self.assertIn("val homeReturn: Boolean? = null", profili)
        self.assertIn("homeReturn = p?.homeReturn ?: g.homeReturn", profili)
        servizio = sorgente("MusicWatchdogService.kt")
        # L'opt-in per il tentativo si legge nel runner (Piano N° 69, passo 6); le
        # generali restano nel servizio.
        self.assertIn(
            "private fun homeReturnEnabledForAttempt(): Boolean = "
            "effectiveFor(attemptKey).homeReturn", sorgente("HomeReturnRunner.kt"))
        self.assertIn("homeReturn = prefs.homeReturnEnabled", servizio)
        devices = sorgente("DevicesActivity.kt")
        self.assertIn("R.id.profHome", devices)
        self.assertIn("homeReturn = DeviceRows.keptChoice(start.homeReturn, chosenHome, base.homeReturn)", devices)


class NessunPermessoTest(unittest.TestCase):
    def test_nessun_permesso_o_componente_nuovo_nei_manifest(self):
        for path in (MAIN / "AndroidManifest.xml",
                     ROOT / "app" / "src" / "completa" / "AndroidManifest.xml"):
            with self.subTest(manifest=str(path)):
                testo = path.read_text(encoding="utf-8")
                self.assertNotIn("home_return", testo.lower())
                self.assertNotIn("CATEGORY_HOME", testo)


class ControllerTest(unittest.TestCase):
    def test_go_home_intent_minimo_e_request_code_40(self):
        controller = sorgente("MusicController.kt")
        go_home = corpo(controller, "fun goHome()", "private fun startActivityWithBalOptIn")
        self.assertIn("Intent(Intent.ACTION_MAIN)", go_home)
        self.assertIn(".addCategory(Intent.CATEGORY_HOME)", go_home)
        self.assertIn(".addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)", go_home)
        # Solo quel flag: niente reset task, niente clear top.
        self.assertNotIn("FLAG_ACTIVITY_RESET_TASK_IF_NEEDED", go_home)
        self.assertNotIn("FLAG_ACTIVITY_CLEAR_TOP", go_home)
        self.assertIn("startActivityWithBalOptIn(intent, REQ_HOME)", go_home)
        self.assertIn("const val REQ_HOME = 40", controller)
        self.assertIn("const val REQ_LAUNCH = 23", controller)

    def test_helper_bal_parametrizzato(self):
        controller = sorgente("MusicController.kt")
        self.assertIn(
            "private fun startActivityWithBalOptIn(intent: Intent, requestCode: Int)",
            controller,
        )
        self.assertIn("context, requestCode, intent,", controller)
        # Apertura, ricerca vuota e pagina scelta (Piano N° 33) restano sul
        # request code storico 23.
        self.assertEqual(
            controller.count("startActivityWithBalOptIn(intent, REQ_LAUNCH)"), 3)

    def test_guardie_fail_closed(self):
        controller = sorgente("MusicController.kt")
        interattivo = corpo(
            controller, "fun isInteractiveFailClosed()", "fun isKeyguardLocked()")
        self.assertIn("?.isInteractive ?: false", interattivo)
        self.assertIn("catch (_: Exception)", interattivo)
        # Il default permissivo di isScreenOn resta solo lì.
        self.assertEqual(controller.count("?.isInteractive ?: true"), 1)
        keyguard = corpo(
            controller, "fun isKeyguardLocked()", "fun isOwnAppForeground()")
        self.assertIn("KeyguardManager", keyguard)
        self.assertIn("?.isKeyguardLocked ?: true", keyguard)
        primo_piano = corpo(
            controller, "fun isOwnAppForeground()", "// ---------- Volume ----------")
        self.assertIn("runningAppProcesses", primo_piano)
        self.assertIn("Process.myPid()", primo_piano)
        self.assertIn("IMPORTANCE_FOREGROUND", primo_piano)
        self.assertIn("own == null", primo_piano)


class ServizioTest(unittest.TestCase):
    def test_armamento_solo_apertura_riuscita(self):
        servizio = sorgente("MusicWatchdogService.kt")
        # Un solo punto di armamento, chiamato da openAndPlay (dispatch L
        # riuscito), openChosenPageAndPlay (dispatch U riuscito, Piano
        # N° 33) e sendSearch (invio riuscito): mai da altri comandi.
        # 4 chiamate nel servizio (anche la playlist, N° 13), la definizione sta nel runner.
        self.assertEqual(servizio.count("homeReturnRunner.armHomeReturn("), 4)
        self.assertEqual(servizio.count("armHomeReturn("), 4)
        self.assertIn("fun armHomeReturn(", sorgente("HomeReturnRunner.kt"))
        open_and_play = corpo(
            servizio, "private fun openAndPlay", "private fun playThenVerify")
        self.assertIn("if (dispatch != LaunchDispatch.FAILED)", open_and_play)
        self.assertIn("HomeReturnPolicy.Source.LAUNCH",
                      open_and_play)
        send_search = corpo(
            servizio, "private fun sendSearch", "private fun launch(")
        self.assertIn("if (music.playFromSearch(pkg))", send_search)
        self.assertIn("HomeReturnPolicy.Source.SEARCH", send_search)

    def test_scheduling_dopo_finish_attempt_playing_senza_wake_lock(self):
        servizio = sorgente("MusicWatchdogService.kt")
        finish = corpo(
            servizio, "private fun finishPlaying", "private fun clearAttemptTrack")
        self.assertLess(finish.index("finishAttempt("),
                        finish.index("homeReturnRunner.scheduleHomeReturn(budget.pkg)"))
        runner = sorgente("HomeReturnRunner.kt")
        schedule = corpo(
            runner, "fun scheduleHomeReturn", "private fun fireHomeReturn")
        self.assertIn("scheduler.postDelayed(HOME_TOKEN, HomeReturnPolicy.HOME_DELAY_MS)", schedule)
        self.assertNotIn("wakeLock", schedule)
        self.assertNotIn("acquire", schedule)
        # Il pending non tiene sveglia la CPU.
        wake = corpo(servizio, "private fun updateWakeLock()", "private fun releaseWakeLock()")
        self.assertNotIn("homeReturn", wake)

    def test_fuoco_guardie_fresche_e_log(self):
        servizio = sorgente("MusicWatchdogService.kt")
        fire = corpo(
            sorgente("HomeReturnRunner.kt"), "private fun fireHomeReturn", "companion object")
        for guardia in (
            "homeReturnEnabledForAttempt()", "host.serviceEnabled", "destroyed",
            "host.isInteractiveFailClosed()", "host.isKeyguardLocked()",
            "music.isInCall()", "host.isCallLikeAudio()", "isQuietNow()",
            "SnoozePolicy.isActive", "effectivePackage()", "OutputDecision.ALLOW",
            "deviceKeyChanged", "host.playbackPhase()",
            "host.hasMediaListener && host.hasNotificationAccess()",
            "host.playingPackage()", "host.isOwnAppForeground()",
            "homeReturnLastSentAtMs",
        ):
            self.assertIn(guardia, fire)
        self.assertIn("host.goHome()", fire)
        # Il servizio collega l'host alle letture di sempre.
        host = corpo(servizio, "private val homeReturnHost", "Ore di silenzio (Piano N° 16)")
        self.assertIn("get() = BuildConfig.HAS_MEDIA_LISTENER", host)
        self.assertIn("= music.goHome()", host)
        self.assertIn("music.isInteractiveFailClosed()", host)
        self.assertIn("music.isKeyguardLocked()", host)
        self.assertIn("candidate.source.sentDetail", fire)
        self.assertIn('"FAILED"', fire)
        # Nessun testo di stato dichiara la Home richiesta o mostrata.
        self.assertNotIn("setStatus", fire)

    def test_cancellazioni_e_token(self):
        servizio = sorgente("MusicWatchdogService.kt")
        runner = sorgente("HomeReturnRunner.kt")
        self.assertIn("internal val HOME_TOKEN = Any()", runner)
        self.assertNotIn("HOME_TOKEN", servizio)
        clear = corpo(
            runner, "fun clearHomeReturn()", "private fun homeReturnEnabledForAttempt")
        self.assertIn("homeReturnCandidate = null", clear)
        self.assertIn("homeReturnPending = null", clear)
        self.assertIn("scheduler.cancel(HOME_TOKEN)", clear)
        # Nuovo tentativo, annullamento, fine senza musica, Ferma, distruzione,
        # chiamata, silenzio, pause: cancellazioni presenti in più punti.
        self.assertGreaterEqual(servizio.count("homeReturnRunner.clearHomeReturn()"), 10)
        finish_attempt = corpo(
            servizio, "private fun finishAttempt", "private fun onAttemptFinished")
        self.assertIn(
            "if (result != AttemptResult.PLAYING) homeReturnRunner.clearHomeReturn()", finish_attempt)
        cancel = corpo(
            servizio, "private fun cancelAttempt", "// Wakelock")
        self.assertIn("homeReturnRunner.clearHomeReturn()", cancel)


class InterfacciaTest(unittest.TestCase):
    def test_checkbox_dopo_avviso_ripartenza_in_avanzate(self):
        layout = ET.parse(MAIN / "res" / "layout" / "activity_main.xml").getroot()
        ids = [el.get(f"{AND}id") or "" for el in layout.iter()]
        self.assertIn("@+id/homeReturn", ids)
        self.assertIn("@+id/homeReturnNote", ids)
        self.assertLess(ids.index("@+id/gradualVolumeNote"),
                        ids.index("@+id/homeReturn"))
        self.assertLess(ids.index("@+id/homeReturn"),
                        ids.index("@+id/quietHours"))
        self.assertLess(ids.index("@+id/serviceAdvancedContent"),
                        ids.index("@+id/homeReturn"))

    def test_stringhe_italiane_con_limite_dichiarato(self):
        strings = ET.parse(MAIN / "res" / "values" / "strings.xml").getroot()
        valori = {el.get("name"): (el.text or "").replace("\\'", "'")
                  for el in strings.iter("string")}
        self.assertEqual(valori["home_return"], "Dopo l'avvio torna alla Home")
        nota = valori["home_return_note"]
        self.assertIn("schermo acceso e telefono sbloccato", nota)
        self.assertIn("circa un secondo e mezzo", nota)
        self.assertIn("Non posso tornare all'app di prima", nota)
        self.assertIn("senza l'accesso ai dati di utilizzo", nota)
        self.assertIn("cambiato app o stai usando il telefono", nota)
        self.assertIn("lascia spenta questa opzione", nota)

    def test_main_activity_e_configurazione_attiva(self):
        main = sorgente("MainActivity.kt")
        self.assertIn("R.id.homeReturn", main)
        self.assertIn("prefs.homeReturnEnabled", main)
        # Piano N° 59: «Avanzate» non si apre più da sola, niente configurazione attiva.
        self.assertNotIn("hasActiveSectionConfig", main)


class RegistroTest(unittest.TestCase):
    def test_tipo_home_e_codici_chiusi(self):
        event_log = sorgente("EventLog.kt")
        self.assertIn('HOME("HOME")', event_log)
        for detail in ("SENT_L", "SENT_Q", "SENT_TAP", "SKIP_SCREEN",
                       "SKIP_LOCKED", "SKIP_CALL", "SKIP_QUIET", "SKIP_SNOOZE",
                       "SKIP_CHANGED", "SKIP_NOT_PLAYING", "SKIP_STALE",
                       "SKIP_COOLDOWN", "FAILED"):
            self.assertIn(detail, event_log)
        self.assertIn("Home richiesta dopo l'avvio", event_log)
        self.assertIn("Home non richiesta", event_log)


class CablaggioServizioTest(unittest.TestCase):
    """Punti di chiamata del servizio verso HomeReturnRunner (Piano N° 69, passo 6): stessa funzione
    del servizio di prima, nessuna chiamata persa o spostata. QA G14: un test sui conteggi non basta."""

    ATTESI = sorted([
        ("clearHomeReturn", "pauseConfirmRunnable"), ("clearHomeReturn", "onStartCommand"),
        ("clearHomeReturn", "onStartCommand"),
        ("clearHomeReturn", "onDestroy"), ("clearHomeReturn", "onModeChanged"),
        ("clearHomeReturn", "onCallSeen"), ("clearHomeReturn", "snooze"),
        ("clearHomeReturn", "runCheck"), ("clearHomeReturn", "runCheck"),
        ("clearHomeReturn", "startPlayback"), ("clearHomeReturn", "finishAttempt"),
        ("clearHomeReturn", "cancelAttempt"),
        ("armHomeReturn", "awaitAfterOpen"), ("armHomeReturn", "openChosenPageAndPlay"),
        ("armHomeReturn", "sendSearch"), ("armHomeReturn", "sendSearch"),
        ("scheduleHomeReturn", "finishPlaying"),
    ])

    HOST_ATTESO = [
        "override val attemptSeq: Int get() = this@MusicWatchdogService.attemptSeq",
        "override val attemptInProgress: Boolean get() = this@MusicWatchdogService.attemptInProgress",
        "override val attemptKey: DeviceKey? get() = this@MusicWatchdogService.attemptKey",
        "override val lastConnectedKey: DeviceKey? get() = this@MusicWatchdogService.lastConnectedKey",
        "override val destroyed: Boolean get() = this@MusicWatchdogService.destroyed",
        "override val serviceEnabled: Boolean get() = prefs.enabled",
        "override val snoozeUntil: Long get() = prefs.snoozeUntil",
        "override val snoozeUntilReconnect: Boolean get() = prefs.snoozeUntilReconnect",
        "override val hasMediaListener: Boolean get() = BuildConfig.HAS_MEDIA_LISTENER",
        "override fun effectiveFor(key: DeviceKey?): EffectiveSettings = this@MusicWatchdogService.effectiveFor(key)",
        "override fun effectivePackage(): String? = this@MusicWatchdogService.effectivePackage()",
        "override fun isQuietNow(): Boolean = this@MusicWatchdogService.isQuietNow()",
        "override fun dropStaleSnooze(now: Long) = this@MusicWatchdogService.dropStaleSnooze(now)",
        "override fun startDecision(now: Long, kind: OutputKind, key: DeviceKey?): OutputDecision = this@MusicWatchdogService.startDecision(now, kind, key)",
        "override fun isInteractiveFailClosed(): Boolean = music.isInteractiveFailClosed()",
        "override fun isKeyguardLocked(): Boolean = music.isKeyguardLocked()",
        "override fun isCallLikeAudio(): Boolean = music.isCallLikeAudio()",
        "override fun hasNotificationAccess(): Boolean = music.hasNotificationAccess()",
        "override fun playbackPhase(): PlaybackPhase = music.playbackPhase()",
        "override fun playingPackage(): String? = music.playingPackage()",
        "override fun isOwnAppForeground(): Boolean = music.isOwnAppForeground()",
        "override fun goHome(): LaunchDispatch = music.goHome()",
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
        self.assertEqual(self._sostegni(servizio, "homeReturnHost", "HomeReturnHost"), self.HOST_ATTESO)

    def test_punti_di_chiamata_per_funzione(self):
        import re
        intestazione = re.compile(
            r"^    (?:(?:private|override|internal|protected) )*(?:fun|val|var) (?:<[^>]*> )?(\w+)")
        chiamata = re.compile(r"homeReturnRunner\.(clearHomeReturn|armHomeReturn|scheduleHomeReturn)\(")
        trovate, corrente = [], None
        for riga in sorgente("MusicWatchdogService.kt").split("\n"):
            m = intestazione.match(riga)
            if m:
                corrente = m.group(1)
            for c in chiamata.finditer(riga):
                trovate.append((c.group(1), corrente))
        # clearHomeReturn: i 12 punti del piano; armHomeReturn 4; scheduleHomeReturn 1.
        self.assertEqual(sorted(trovate), self.ATTESI)

    def test_creazione_in_on_create_prima_dei_callback(self):
        servizio = sorgente("MusicWatchdogService.kt")
        creazione = servizio.index("homeReturnRunner = HomeReturnRunner(")
        self.assertGreater(creazione, servizio.index("override fun onCreate()"))
        self.assertLess(creazione, servizio.index("music.registerOutputCallback("))
        self.assertLess(creazione, servizio.index("music.registerPlaybackCallback("))
        self.assertEqual(servizio.count("homeReturnRunner = HomeReturnRunner("), 1)
        self.assertIn("private lateinit var homeReturnRunner: HomeReturnRunner", servizio)
        self.assertIn(
            "homeReturnRunner = HomeReturnRunner(music, SystemClockClock, "
            "HandlerScheduler(handler), homeReturnHost)", servizio)


if __name__ == "__main__":
    unittest.main()

"""Guardie sul Piano N° 12: python3 -m unittest discover -s scripts

Play dalla notifica multimediale solo nella versione completa e solo con
l'opt-in per app (spento di default): si guardano solo i pulsanti della
notifica multimediale di quell'app, mai titolo o testo della notifica né
delle altre app, una volta per tentativo e mai in chiamata. Fail-closed sulle
eccezioni (mappatura vuota, invio falso) e guardia finale chiamata/fase
immediatamente prima dell'invio. Logica pura in NotificationPlayPolicyTest;
qui le guardie sui sorgenti Android.
"""

import json
import re
import unittest
from pathlib import Path

ROOT = Path(__file__).parent.parent
KT = ROOT / "app" / "src" / "main" / "java" / "com" / "alwaysmu" / "app"


def sorgente(name: str) -> str:
    return (KT / name).read_text(encoding="utf-8")


def corpo(testo: str, inizio: str, fine: str) -> str:
    start = testo.index(inizio)
    return testo[start:testo.index(fine, start)]


class SnapshotTest(unittest.TestCase):
    def test_notifiche_attive_solo_nel_listener(self):
        # getActiveNotifications (proprietà activeNotifications) solo in
        # MediaListenerService: nessun altro file la legge.
        for path in KT.glob("*.kt"):
            testo = path.read_text(encoding="utf-8")
            occorrenze = re.findall(r"\bactiveNotifications\b", testo)
            if path.name == "MediaListenerService.kt":
                self.assertGreaterEqual(len(occorrenze), 2, path.name)
            else:
                self.assertEqual(occorrenze, [], path.name)

    def test_snapshot_guardato_e_istanza_debole(self):
        listener = sorgente("MediaListenerService.kt")
        snap = corpo(listener, "fun activeNotificationsSnapshot", "\n        }\n    }\n}")
        self.assertIn("if (!BuildConfig.HAS_MEDIA_LISTENER) return emptyList()", snap)
        self.assertIn("instance?.get() ?: return emptyList()", snap)
        self.assertIn("catch (_: Exception)", snap)
        self.assertIn("WeakReference(this)", listener)
        self.assertIn("if (instance?.get() === this) instance = null", listener)
        # Nessun innesco da notifica: posted/removed aggiornano solo le sessioni.
        posted = corpo(listener, "override fun onNotificationPosted", "override fun onNotificationRemoved")
        self.assertIn("sessionRegistry.upsert", posted)
        self.assertNotIn("playViaNotification", listener)
        self.assertNotIn("activeNotificationsSnapshot()", posted)


class MappaturaTest(unittest.TestCase):
    def test_filtro_pacchetto_prima_dei_pulsanti(self):
        controller = sorgente("MusicController.kt")
        mapped = corpo(controller, "private fun mappedNotifications", "private fun isMediaNotification")
        self.assertLess(
            mapped.index(".filter { it.packageName == pkg }"),
            mapped.index("action.title"),
        )
        self.assertLess(
            mapped.index("activeNotificationsSnapshot()"),
            mapped.index(".filter { it.packageName == pkg }"),
        )
        self.assertIn("action.actionIntent?.creatorPackage == pkg", mapped)
        self.assertIn("hasRemoteInput = !action.remoteInputs.isNullOrEmpty()", mapped)
        self.assertIn("getResourcesForApplication(pkg)", mapped)
        self.assertIn("notificationActionIconName(action, resources)", mapped)
        self.assertIn("resources.getResourceEntryName(action.icon)", controller)
        self.assertIn('@Suppress("DEPRECATION")', controller)
        # B1 fail-closed: qualsiasi eccezione nella mappatura (risorse, snapshot,
        # pulsanti) restituisce la lista vuota; nessun catch interno che la
        # aggiri degradando a icona ignota o risorse assenti.
        self.assertEqual(mapped.count("catch (_: Exception)"), 1)
        self.assertIn("} catch (_: Exception) {\n        emptyList()\n    }", mapped)
        icona = corpo(controller, "private fun notificationActionIconName", "fun sendPlayPause")
        self.assertNotIn("catch", icona)

    def test_nessun_contenuto_notifica(self):
        for name in ("MusicController.kt", "MediaListenerService.kt", "NotificationPlayPolicy.kt"):
            testo = sorgente(name)
            for vietato in (
                "EXTRA_TITLE", "EXTRA_TEXT", "EXTRA_BIG_TEXT", "EXTRA_SUB_TEXT",
                "contentIntent", "deleteIntent", "fullScreenIntent",
            ):
                self.assertNotIn(vietato, testo, f"{name}: {vietato}")

    def test_pending_intent_solo_in_play_via_notification_senza_argomenti(self):
        # Unico send con argomenti ammesso: l'invio BAL dell'apertura
        # (Piano N° 23) in startActivityWithBalOptIn, con opzioni del
        # mittente e nessun fill-in; il Play dalla notifica resta send().
        bal = (".send(context, 0, null, null, null, null, "
               "senderOptions.toBundle())")
        for path in KT.glob("*.kt"):
            testo = path.read_text(encoding="utf-8")
            for match in re.finditer(r"\.send\(", testo):
                self.assertEqual(path.name, "MusicController.kt", match.group(0))
                resto = testo[match.start():]
                self.assertTrue(
                    resto.startswith(".send()") or resto.startswith(bal),
                    resto[:80],
                )
        controller_bal = sorgente("MusicController.kt")
        self.assertEqual(controller_bal.count(bal), 1)
        helper = corpo(controller_bal, "private fun startActivityWithBalOptIn",
                       "private companion object")
        self.assertIn(bal, helper)
        controller = sorgente("MusicController.kt")
        play = corpo(controller, "fun playViaNotification", "private fun mappedNotifications")
        self.assertIn("intent.send()", play)
        self.assertIn("NotificationPlayPolicy.pickActionIndex", play)
        # B1 fail-closed: qualsiasi eccezione all'invio restituisce false, non
        # solo annullamento o rifiuto di sicurezza.
        self.assertIn("catch (_: Exception)", play)
        self.assertNotIn("CanceledException", play)
        self.assertNotIn("SecurityException", play)
        self.assertIn("if (!BuildConfig.HAS_MEDIA_LISTENER || !hasNotificationAccess()) return false", play)
        # B2 guardia finale: dopo la ri-classificazione e immediatamente prima
        # dell'invio, ricontrollo chiamata e fase ferma.
        guardia = "if (isInCall() || playbackPhase() != PlaybackPhase.STOPPED) return false"
        self.assertIn(guardia, play)
        self.assertLess(play.index("NotificationPlayPolicy.pickActionIndex"), play.index(guardia))
        self.assertLess(play.index(guardia), play.index("intent.send()"))
        # Il PLAY_PAUSE di riserva non passa mai dalla notifica.
        reserve = corpo(controller, "fun sendPlayPause", "fun appButtonReceiver")
        self.assertNotIn("NOTIFICATION", reserve)
        self.assertNotIn("playViaNotification", reserve)

    def test_disponibilita_solo_completa_opt_in_e_candidato(self):
        controller = sorgente("MusicController.kt")
        avail = corpo(controller, "fun availablePlayMethods", "fun sendPlay(")
        self.assertIn("BuildConfig.HAS_MEDIA_LISTENER && notificationPlayEnabled", avail)
        self.assertIn("hasNotificationAccess()", avail)
        self.assertIn("hasNotificationPlayCandidate(pkg)", avail)
        self.assertIn("notificationPlayEnabled: Boolean = false", avail)


class ServizioTest(unittest.TestCase):
    def test_piano_opt_in_e_passo_n(self):
        servizio = sorgente("MusicWatchdogService.kt")
        self.assertIn("MethodRanker.order(stats, BuildConfig.HAS_MEDIA_LISTENER)", servizio)
        self.assertIn(
            "MethodRanker.isExploration(stats, BuildConfig.HAS_MEDIA_LISTENER)", servizio
        )
        self.assertIn("attemptAppKey = app.key", servizio)
        enabled = corpo(servizio, "private fun notificationPlayEnabled", "private fun sendFirstPlay")
        self.assertIn("BuildConfig.HAS_MEDIA_LISTENER", enabled)
        self.assertIn("prefs.notificationPlay(attemptAppKey)", enabled)
        step = corpo(
            servizio,
            "private fun notificationThenResumeOrOpen",
            "private fun resumeOrOpen",
        )
        self.assertIn("budget.notificationPlays > 0", step)
        self.assertIn("notificationPlayEnabled()", step)
        self.assertIn("awaitStart(VERIFY_DELAY_MS)", step)
        self.assertIn("resumeOrOpen(app, pkg)", step)
        # B2: nessuna scansione preliminare ridondante nel passo N; la
        # disponibilità la verifica sendPlay (invio solo-N), che senza
        # candidato restituisce null e si prosegue con ripresa/apertura.
        self.assertNotIn("availablePlayMethods", step)
        self.assertIn(
            "sendPlay(pkg, avoid = PlayMethod.entries.toSet() - PlayMethod.NOTIFICATION)", step
        )
        # Primo PLAY fallito -> passo N -> ripresa/apertura.
        first = corpo(servizio, "private fun firstKeyPlay", "private fun notificationThenResumeOrOpen")
        self.assertIn("notificationThenResumeOrOpen(app, pkg)", first)
        # Post-apertura: N evitato se già usato.
        self.assertIn("if (budget.notificationPlays > 0) setOf(PlayMethod.NOTIFICATION)", servizio)
        self.assertIn("PlayMethod.NOTIFICATION -> R.string.method_notification", servizio)
        self.assertIn("notifiche=${o.notificationPlays}", servizio)

    def test_send_play_budget_effettivo_e_registro_prima_dell_invio(self):
        servizio = sorgente("MusicWatchdogService.kt")
        send = corpo(servizio, "private fun sendPlay(", "private fun sendPlayPause")
        self.assertIn("budget.avoidMethods(notificationEnabled)", send)
        self.assertIn("budget.allowsPlay(method,", send)
        self.assertIn("?: return null", send)
        # Per N: budget e CMD N prima dell'invio, ritorno N anche se fallisce.
        self.assertLess(
            send.index("budget.record(StartCommand.PLAY, method)"),
            send.index("music.sendPlay(pkg, method)"),
        )
        self.assertIn("StartMethod.NOTIFICATION.code.toString()", send)
        # B2 guardia fresca del servizio immediatamente prima dell'invio N:
        # servizio attivo, fuori dalle ore di silenzio, opt-in ancora acceso.
        guardia = (
            "if (!destroyed && prefs.enabled && !isQuietNow() && notificationPlayEnabled())"
        )
        self.assertIn(guardia, send)
        self.assertLess(send.index(guardia), send.index("music.sendPlay(pkg, method)"))
        # Ripiego sul tasto di sistema solo da sessione/tasto all'app.
        self.assertIn("method == PlayMethod.SESSION || method == PlayMethod.APP_BUTTON", send)

    def test_nessuna_riga_di_log_con_titolo_o_icona(self):
        for name in ("MusicController.kt", "MusicWatchdogService.kt", "MediaListenerService.kt"):
            for riga in sorgente(name).splitlines():
                stripped = riga.strip()
                if stripped.startswith(("*", "//")):
                    continue
                if "Log." in riga or "log(LogType" in riga:
                    self.assertNotIn("title", riga.lower(), f"{name}: {riga}")
                    self.assertNotIn("icon", riga.lower(), f"{name}: {riga}")


class UiPrefsTest(unittest.TestCase):
    def test_checkbox_solo_completa_dopo_ricerca_vuota(self):
        layout = (ROOT / "app/src/main/res/layout/activity_main.xml").read_text(encoding="utf-8")
        self.assertLess(layout.index("@+id/playFromSearch"), layout.index("@+id/notificationPlay"))
        blocco = layout[layout.index("@+id/notificationPlay"):]
        blocco = blocco[:blocco.index("/>")]
        self.assertIn('android:visibility="gone"', blocco)
        self.assertIn("@string/notification_play", blocco)
        main = sorgente("MainActivity.kt")
        self.assertIn(
            "notificationPlay.visibility = if (BuildConfig.HAS_MEDIA_LISTENER) View.VISIBLE else View.GONE",
            main,
        )
        refresh = corpo(main, "private fun refreshAppOptions", "private fun pickOtherApp")
        self.assertIn("notificationPlay.setOnCheckedChangeListener(null)", refresh)
        self.assertIn("notificationPlay.isEnabled = key != null", refresh)
        self.assertIn("prefs.notificationPlay(key)", refresh)
        self.assertIn("prefs.setNotificationPlay(key, checked)", refresh)
        self.assertIn("BuildConfig.HAS_MEDIA_LISTENER,\n            )\n        }", main)
        self.assertIn("StartMethod.NOTIFICATION -> R.string.method_notification", main)

    def test_opt_in_per_app_spento_e_fail_closed(self):
        prefs = sorgente("Prefs.kt")
        self.assertIn('KEY_NOTIFICATION_PLAY = "notification_play_pkgs"', prefs)
        getter = corpo(prefs, "fun notificationPlay(", "fun setNotificationPlay")
        self.assertIn("getStringSet(KEY_NOTIFICATION_PLAY, null)", getter)
        self.assertIn("catch (_: ClassCastException)", getter)
        self.assertIn("false", getter)


class TestiManifestTest(unittest.TestCase):
    def test_testi_permessi_e_metodo(self):
        strings = (ROOT / "app/src/main/res/values/strings.xml").read_text(encoding="utf-8")
        self.assertIn(
            "Se la sessione non basta, premi Play sulla notifica multimediale di questa app "
            "(solo versione completa: AlwaysMu guarda solo i pulsanti della notifica di questa "
            "app, una volta per tentativo e mai durante una chiamata)",
            strings,
        )
        self.assertIn('<string name="method_notification">Play dalla notifica</string>', strings)
        self.assertIn(
            "Così AlwaysMu vede le app musicali attive e preme play su quella giusta. "
            "Solo se accendi l\\'opzione per un\\'app, guarda i pulsanti della sua notifica "
            "multimediale; non legge il contenuto delle altre notifiche.",
            strings,
        )
        self.assertNotIn("non legge le tue notifiche", strings)

    def test_readme_senza_affermazione_assoluta(self):
        readme = re.sub(r"\s+", " ", (ROOT / "README.md").read_text(encoding="utf-8"))
        self.assertNotIn("Le notifiche non vengono lette", readme)
        self.assertIn("Play dalla notifica", readme)
        self.assertIn("solo i pulsanti della notifica multimediale di quell'app", readme)
        compat = (ROOT / "docs/compatibilita.md").read_text(encoding="utf-8")
        self.assertIn("S N R B K L", compat)
        self.assertIn("S R B K L", compat)

    def test_readme_ordine_snrbkl_completa(self):
        # B3: sequenza completa SNRBKL (standard SRBKL), N dopo il primo PLAY
        # fallito prima di ripresa/apertura quando N precede L, metodo
        # ricordato che può modificare l'ordine; coerente con compatibilita.md.
        readme = re.sub(r"\s+", " ", (ROOT / "README.md").read_text(encoding="utf-8"))
        self.assertIn("S → N → R → B → K → L", readme)
        self.assertIn("S → R → B → K → L", readme)
        self.assertIn(
            "sessione multimediale, **Play dalla notifica**, ripresa senza aprire "
            "l'app, tasto PLAY all'app, tasto PLAY di sistema, apertura dell'app",
            readme,
        )
        self.assertIn("metodo ricordato* può modificare quest'ordine", readme)
        self.assertIn(
            "Se il primo PLAY non fa partire la musica e nel piano del tentativo "
            "N viene prima dell'apertura (L), il passo successivo è il **Play "
            "dalla notifica**, prima della ripresa e dell'apertura",
            readme,
        )

    def test_nessun_permesso_o_componente_nuovo(self):
        completa = (ROOT / "app/src/completa/AndroidManifest.xml").read_text(encoding="utf-8")
        self.assertNotIn("<uses-permission", completa)
        self.assertEqual(completa.count("<service"), 1)
        self.assertIn('android:name=".MediaListenerService"', completa)
        self.assertIn("pulsanti della notifica", completa)
        componenti = json.loads(
            (ROOT / "scripts/componenti-esportati.json").read_text(encoding="utf-8")
        )
        self.assertEqual(
            componenti["completa"],
            [
                "com.alwaysmu.app.MainActivity",
                "com.alwaysmu.app.BootReceiver",
                "com.alwaysmu.app.CompanionWakeService",
                "com.alwaysmu.app.AlwaysMuTileService",
                "com.alwaysmu.app.MediaListenerService",
                "androidx.profileinstaller.ProfileInstallReceiver",
            ],
        )
        self.assertNotIn("com.alwaysmu.app.MediaListenerService", componenti["standard"])
        main_manifest = (ROOT / "app/src/main/AndroidManifest.xml").read_text(encoding="utf-8")
        self.assertNotIn("MediaListenerService", main_manifest)
        self.assertNotIn("BIND_NOTIFICATION_LISTENER_SERVICE", main_manifest)


if __name__ == "__main__":
    unittest.main()

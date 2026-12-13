"""Guardie sul fix QA Piano N° 41 e N° 27: python3 -m unittest discover -s scripts

Il testo libero sanificato (messaggio d'errore della sessione, titolo Spotify) va
solo nello stato live in memoria (LiveStatus, mostrato nell'app a controllo attivo);
in prefs.lastStatus e nella notifica va solo il generico senza testo libero
(StatusText.persisted). setStatus è l'unico punto che scrive lo stato e separa le
due versioni. Minori: broadcast Spotify ignorati a controllo fermo (sticky
interrogati per singola azione che seminano stato/dedup e titolo senza riga
SPOT: la registrazione a due azioni restituisce un solo Intent sticky),
listener live che a live azzerato fa solo refresh silenzioso senza cancellare
l'«Attivo/Fermo» in attesa (niente dettaglio stantio né doppio annuncio),
FreeTextPolicy senza caratteri tag e con tetto di scansione dell'ingresso.
Logica pura nei test JVM LiveStatusTest, FreeTextPolicyTest,
SpotifyBroadcastPolicyTest, StatusAnnounceTest.
"""

import unittest
from pathlib import Path

ROOT = Path(__file__).parent.parent
KT = ROOT / "app" / "src" / "main" / "java" / "com" / "alwaysmu" / "app"


def sorgente(name: str) -> str:
    return (KT / name).read_text(encoding="utf-8")


def corpo(codice: str, inizio: str, fine: str) -> str:
    start = codice.index(inizio)
    return codice[start:codice.index(fine, start)]


class SeparazioneTest(unittest.TestCase):
    def test_set_status_scrive_solo_il_generico(self):
        servizio = sorgente("MusicWatchdogService.kt")
        set_status = corpo(
            servizio,
            "private fun setStatus(status: StatusText)",
            "private fun relaunchBackoffState",
        )
        # Persistito e notifica: solo la riga generica, mai la live.
        self.assertIn("prefs.lastStatus = persistedLine", set_status)
        self.assertIn("buildNotification(persistedLine)", set_status)
        self.assertNotIn("lastStatus = liveLine", set_status)
        self.assertNotIn("buildNotification(liveLine", set_status)
        # Live solo in memoria, solo a controllo attivo, pubblicato prima delle prefs.
        self.assertIn("LiveStatus.publish(liveLine.takeIf { prefs.enabled })", set_status)
        self.assertLess(
            set_status.index("LiveStatus.publish"),
            set_status.index("prefs.lastStatus"),
        )
        # Nessun altro punto scrive lastStatus o costruisce la notifica di stato.
        self.assertEqual(servizio.count("prefs.lastStatus ="), 1)
        for riga in servizio.splitlines():
            if "buildNotification(" in riga and "fun buildNotification" not in riga:
                self.assertNotIn("live", riga.lower())

    def test_titolo_solo_live_generico_persistito(self):
        servizio = sorgente("MusicWatchdogService.kt")
        note = corpo(servizio, "private fun notePlaying", "private fun runCheck")
        self.assertIn("live = getString(\n                    R.string.status_playing_track", note)
        self.assertIn("persisted = generic", note)
        self.assertIn("getString(R.string.status_playing_app, who)", note)

    def test_messaggio_errore_solo_live_generico_persistito(self):
        servizio = sorgente("MusicWatchdogService.kt")
        self.assertIn(
            "live = getString(\n                        R.string.status_session_error_message",
            servizio,
        )
        self.assertIn(
            "val generic = getString(R.string.status_session_error, selectedApp.label, leftText)",
            servizio,
        )
        self.assertIn("persisted = generic", servizio)

    def test_live_solo_in_memoria_e_mostrato_da_main(self):
        live = sorgente("LiveStatus.kt")
        for vietato in ("SharedPreferences", "Notification", "Prefs", "Log."):
            self.assertNotIn(vietato, live)
        self.assertIn("data class StatusText(val live: String, val persisted: String = live)", live)
        main = sorgente("MainActivity.kt")
        self.assertIn("LiveStatus.display(prefs.enabled, prefs.lastStatus)", main)
        self.assertIn("LiveStatus.addListener(liveStatusListener)", main)
        self.assertIn("LiveStatus.removeListener(liveStatusListener)", main)
        # Azzerato a fermo e a distruzione: nell'app resta il generico.
        servizio = sorgente("MusicWatchdogService.kt")
        self.assertGreaterEqual(servizio.count("LiveStatus.clear()"), 3)


class MinoriTest(unittest.TestCase):
    def test_spot_solo_a_controllo_attivo_sticky_per_azione_semina(self):
        servizio = sorgente("MusicWatchdogService.kt")
        handle = corpo(
            servizio,
            "private fun handleSpotifyBroadcast",
            "private fun logSpotifyBroadcast",
        )
        self.assertIn("if (!sticky && !prefs.enabled) return", handle)
        self.assertIn("logSpotifyBroadcast(playing, seedOnly = sticky)", handle)
        # Sticky per singola azione: la registrazione col filtro a due azioni
        # restituisce un solo Intent (o stato o titolo, mai entrambi), quindi
        # il suo ritorno non si usa e si interrogano i due sticky separatamente.
        registrazione = corpo(
            servizio,
            "if (!BuildConfig.HAS_MEDIA_LISTENER)",
            "playbackCallback =",
        )
        self.assertNotIn("val sticky", registrazione)
        # Forma obbligata ContextCompat + RECEIVER_EXPORTED anche per le
        # interrogazioni sticky: con targetSdk 35 la forma nuda senza flag su
        # azioni non di sistema rischia SecurityException su Android 14+.
        self.assertNotIn("registerReceiver(null,", registrazione)
        self.assertIn(
            "ContextCompat.registerReceiver(\n"
            "                this, null, "
            "IntentFilter(SpotifyBroadcastPolicy.ACTION_PLAYBACK_STATE_CHANGED),\n"
            "                ContextCompat.RECEIVER_EXPORTED,",
            registrazione,
        )
        self.assertIn(
            "ContextCompat.registerReceiver(\n"
            "                this, null, "
            "IntentFilter(SpotifyBroadcastPolicy.ACTION_METADATA_CHANGED),\n"
            "                ContextCompat.RECEIVER_EXPORTED,",
            registrazione,
        )
        # Registrazione combinata + due interrogazioni sticky, tutte esportate.
        self.assertEqual(registrazione.count("ContextCompat.RECEIVER_EXPORTED"), 3)
        self.assertEqual(
            registrazione.count("handleSpotifyBroadcast(it, sticky = true)"), 2
        )
        log = corpo(
            servizio,
            "private fun logSpotifyBroadcast",
            "private val pauseConfirmRunnable",
        )
        self.assertIn("enabled = prefs.enabled", log)
        self.assertIn("if (seedOnly)", log)
        policy = sorgente("SpotifyBroadcastPolicy.kt")
        self.assertIn("if (!enabled) return false", policy)

    def test_listener_live_azzerato_solo_refresh_silenzioso(self):
        # Transizione live→generico, «Ferma» da app/notifica, clear in
        # onCreate/onDestroy: a live azzerato niente annuncio (il generico a
        # video è stantio) e pending «Attivo/Fermo» intatto; annuncia e
        # cancella il pending solo con un live nuovo presente. Il generico
        # fresco lo annuncia KEY_STATUS, altrimenti l'heading ritardato.
        main = sorgente("MainActivity.kt")
        listener = corpo(
            main,
            "private val liveStatusListener",
            "override fun onCreate",
        )
        self.assertIn(
            "if (StatusAnnounce.shouldAnnounceLiveChange(LiveStatus.current())) {",
            listener,
        )
        ramo_live, ramo_azzerato = listener.split("} else {", 1)
        self.assertIn("cancelPendingEnabledAnnounce()", ramo_live)
        self.assertIn("refreshStatus(announceChange = true", ramo_live)
        self.assertIn("refreshStatus(announceChange = false)", ramo_azzerato)
        self.assertNotIn("cancelPendingEnabledAnnounce()", ramo_azzerato)
        self.assertNotIn("announceChange = true", ramo_azzerato)
        announce = sorgente("StatusAnnounce.kt")
        self.assertIn(
            "fun shouldAnnounceLiveChange(live: String?): Boolean = live != null",
            announce,
        )

    def test_freetext_tag_e_tetto_ingresso(self):
        policy = sorgente("FreeTextPolicy.kt")
        self.assertIn("0xE0000..0xE007F", policy)
        self.assertIn("MAX_INPUT_CODE_POINTS", policy)
        self.assertIn("scanned < MAX_INPUT_CODE_POINTS", policy)


if __name__ == "__main__":
    unittest.main()

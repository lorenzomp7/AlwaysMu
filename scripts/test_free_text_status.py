"""Guardie sul fix QA Piano N° 41 e N° 27: python3 -m unittest discover -s scripts

Il testo libero sanificato (messaggio d'errore della sessione, titolo Spotify) va
solo nello stato live in memoria (unica eccezione, scelta di Lorenzo: il titolo Spotify a
40 caratteri nella riga NAME del registro, come il nome del dispositivo) (LiveStatus, mostrato nell'app a controllo attivo);
in prefs.lastStatus e nella notifica va solo il generico senza testo libero
(StatusText.persisted). setStatus è l'unico punto che scrive lo stato e separa le
due versioni. Minori: broadcast Spotify ignorati a controllo fermo (sticky
interrogati per singola azione che seminano stato/dedup e titolo senza riga
SPOT (col titolo solo in NAME): la registrazione a due azioni restituisce un solo Intent sticky),
listener live che a live azzerato fa solo refresh silenzioso senza cancellare
l'aggiornamento ritardato dello stato (niente dettaglio stantio né doppio annuncio),
FreeTextPolicy senza caratteri tag e con tetto di scansione dell'ingresso.
Logica pura nei test JVM LiveStatusTest, FreeTextPolicyTest,
SpotifyBroadcastPolicyTest, StatusAnnounceTest (dove stanno ora anche tag,
tetto d'ingresso, StatusText, annuncio del live e registro a controllo
fermo). Qui resta solo il cablaggio in servizio e MainActivity (unico
scrittore dello stato, punti che azzerano il live), che non è una policy pura.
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
        # Dal passo 6.5 (Piano N° 69) la scrittura dello stato sta in ServiceNotifier.kt;
        # costruzione e invio della notifica restano nell'host del servizio.
        notifier = sorgente("ServiceNotifier.kt")
        set_status = notifier[notifier.index("fun setStatus(status: StatusText)"):]
        # Persistito e notifica: solo la riga generica, mai la live.
        self.assertIn("host.lastStatus = persistedLine", set_status)
        self.assertIn("host.notifyStatus(persistedLine)", set_status)
        self.assertNotIn("lastStatus = liveLine", set_status)
        self.assertNotIn("notifyStatus(liveLine", set_status)
        # Live solo in memoria, solo a controllo attivo, pubblicato prima delle prefs.
        self.assertIn("LiveStatus.publish(liveLine.takeIf { host.serviceEnabled })", set_status)
        self.assertLess(
            set_status.index("LiveStatus.publish"),
            set_status.index("host.lastStatus"),
        )
        # L'host del servizio: una sola scrittura di prefs.lastStatus e la notifica con la riga generica.
        self.assertEqual(servizio.count("prefs.lastStatus ="), 1)
        self.assertIn(".notify(NOTIF_ID, buildNotification(line))", servizio)
        # Nessun altro punto scrive lastStatus o costruisce la notifica di stato.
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
            "live = getString(R.string.status_session_error_message, label, message)",
            servizio,
        )
        self.assertIn(
            "val generic = getString(R.string.status_session_error, label)",
            servizio,
        )
        self.assertIn("persisted = generic", servizio)

    def test_live_solo_in_memoria_e_mostrato_da_main(self):
        live = sorgente("LiveStatus.kt")
        for vietato in ("SharedPreferences", "Notification", "Prefs", "Log."):
            self.assertNotIn(vietato, live)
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

    def test_listener_live_azzerato_solo_refresh_ritardato(self):
        # Transizione live→generico, «Ferma» da app/notifica, clear in
        # onCreate/onDestroy: a live azzerato il generico a video è stantio, quindi
        # niente aggiornamento immediato (la regione live di statusText lo
        # annuncerebbe, Piano N° 62) ma quello ritardato, annullato dal generico
        # fresco di KEY_STATUS; con un live nuovo presente si mostra subito.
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
        self.assertIn("refreshStatus()", ramo_live)
        self.assertIn("scheduleStatusRefresh()", ramo_azzerato)
        self.assertNotIn("refreshStatus()", ramo_azzerato)
        self.assertNotIn("announceForAccessibility", listener)


if __name__ == "__main__":
    unittest.main()

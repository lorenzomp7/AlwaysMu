"""Guardie sul residuo Piano N° 27: python3 -m unittest discover -s scripts

Broadcast Spotify solo nella versione standard: metadatachanged letto solo
per il titolo sanificato/troncato tenuto in memoria e mostrato nello stato
live «Spotify: <titolo>» (generico persistito/notifica senza titolo, guardie
in test_free_text_status.py); sticky interrogati per singola azione via
ContextCompat con RECEIVER_EXPORTED (la registrazione a due azioni
restituisce un solo Intent sticky, o stato o titolo; la forma nuda senza
flag con targetSdk 35 rischia SecurityException su Android 14+); nel registro solo righe SPOT con codice chiuso
PLAY|PAUSE ai cambi di stato o di brano, al massimo una ogni 30 s, col titolo (40 caratteri)
solo nella riga NAME, come il nome del dispositivo (scelta di Lorenzo). Suggerimento
«Device Broadcast Status» visibile solo nello standard. Logica pura nei
test JVM SpotifyBroadcastPolicyTest/FreeTextPolicyTest; codice SPOT e
registro col titolo solo in NAME in GuardieComportamentoTest; testi e layout in
test_manifest.py. Qui resta il cablaggio nel servizio, nel controller e in
MainActivity (registrazione dei ricevitori, punti di log), che non è una
policy pura.
"""

import unittest
from pathlib import Path

ROOT = Path(__file__).parent.parent
KT = ROOT / "app" / "src" / "main" / "java" / "com" / "alwaysmu" / "app"


def sorgente(name: str) -> str:
    return (KT / name).read_text(encoding="utf-8")


class BroadcastTest(unittest.TestCase):
    def test_due_azioni_registrate_solo_standard(self):
        servizio = sorgente("MusicWatchdogService.kt")
        inizio = servizio.index("if (!BuildConfig.HAS_MEDIA_LISTENER)")
        corpo = servizio[inizio:servizio.index("playbackCallback =", inizio)]
        self.assertIn("ACTION_PLAYBACK_STATE_CHANGED", corpo)
        self.assertIn("addAction(SpotifyBroadcastPolicy.ACTION_METADATA_CHANGED)", corpo)
        self.assertIn("RECEIVER_EXPORTED", corpo)
        # Sticky per singola azione con ricevitore nullo, entrambi seminati:
        # dal ritorno della registrazione combinata arriverebbe un solo Intent.
        self.assertNotIn("val sticky", corpo)
        # Forma obbligata ContextCompat + RECEIVER_EXPORTED anche per le
        # interrogazioni sticky: con targetSdk 35 la forma nuda senza flag su
        # azioni non di sistema rischia SecurityException su Android 14+.
        self.assertNotIn("registerReceiver(null,", corpo)
        self.assertIn(
            "ContextCompat.registerReceiver(\n"
            "                this, null, "
            "IntentFilter(SpotifyBroadcastPolicy.ACTION_PLAYBACK_STATE_CHANGED),\n"
            "                ContextCompat.RECEIVER_EXPORTED,",
            corpo,
        )
        self.assertIn(
            "ContextCompat.registerReceiver(\n"
            "                this, null, "
            "IntentFilter(SpotifyBroadcastPolicy.ACTION_METADATA_CHANGED),\n"
            "                ContextCompat.RECEIVER_EXPORTED,",
            corpo,
        )
        # Registrazione combinata + due interrogazioni sticky, tutte esportate.
        self.assertEqual(corpo.count("ContextCompat.RECEIVER_EXPORTED"), 3)
        self.assertEqual(corpo.count("handleSpotifyBroadcast(it, sticky = true)"), 2)

    def test_titolo_solo_stato_locale_mai_registro(self):
        servizio = sorgente("MusicWatchdogService.kt")
        self.assertIn("R.string.status_playing_track", servizio)
        self.assertIn("music.spotifyTrackTitleForStatus()", servizio)
        # Unica eccezione: la riga NAME della SPOT, titolo ripulito a 40 caratteri (sotto).
        eccezione = "name = SpotifyBroadcastPolicy.logTitle("
        for riga in servizio.splitlines():
            if "log(" in riga:
                self.assertNotIn("title", riga.lower())
                self.assertNotIn("spotifytracktitle", riga.lower())
                # L'unica riga con «track» è la TRK a codici chiusi (N° 22):
                # pacchetto, codice e posizione, mai titolo o artista.
                if "track" in riga.lower():
                    self.assertIn(
                        "log(LogType.TRACK, observation.pkg, verdict.detail, verdict.resumeAtMs)",
                        riga,
                    )
        inizio = servizio.index("private fun logSpotifyBroadcast")
        corpo = servizio[inizio:servizio.index("private val pauseConfirmRunnable", inizio)]
        self.assertIn("LogType.SPOTIFY", corpo)
        self.assertIn("SpotifyBroadcastPolicy.shouldLog", corpo)
        # Il titolo entra nel registro solo come name ripulito, mai in detail o pkg.
        self.assertEqual(servizio.count(eccezione), 1)
        self.assertIn("detail = SpotifyBroadcastPolicy.logDetail(playing), " + eccezione, corpo)
        # Nessuna persistenza del titolo: solo campo in memoria del controller.
        controller = sorgente("MusicController.kt")
        self.assertIn("private var spotifyTrackTitle: String? = null", controller)
        self.assertNotIn("spotifyTrackTitle", sorgente("Prefs.kt"))


class SuggerimentoTest(unittest.TestCase):
    def test_nota_device_broadcast_solo_standard(self):
        main = sorgente("MainActivity.kt")
        self.assertIn("R.id.spotifyBroadcastNote", main)
        self.assertIn("if (BuildConfig.HAS_MEDIA_LISTENER) View.GONE else View.VISIBLE", main)


if __name__ == "__main__":
    unittest.main()

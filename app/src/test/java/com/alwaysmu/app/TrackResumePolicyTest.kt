package com.alwaysmu.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Diagnostica di ripresa del brano (Piano N° 22): posizione effettiva,
 * matrice identità id/testo, posizione (congelata, grossolana, repeat-one,
 * fine naturale, live), scelta del confronto, codici e fasce.
 */
class TrackResumePolicyTest {

    private val pkg = "com.example.music"

    private fun snap(
        state: Int = TrackResumePolicy.STATE_PAUSED,
        pos: Long? = 90_000L,
        dur: Long? = 240_000L,
        id: String? = "id1",
        text: String? = "t1:a1",
        captured: Long = 0L,
        epoch: Long = 1L,
        ambiguous: Boolean = false,
        snapshotPkg: String = pkg,
    ) = TrackSnapshot(
        pkg = snapshotPkg,
        state = state,
        capturedAtElapsedMs = captured,
        saltEpoch = epoch,
        mediaIdHash = id,
        textHash = text,
        hasArtist = text?.contains(':') == true,
        durationMs = dur,
        positionMs = pos,
        ambiguous = ambiguous,
    )

    private fun pre(s: TrackSnapshot) = TrackBaseline(TrackBaselineSource.PRE, s, coarse = false)

    private fun last(s: TrackSnapshot) =
        TrackBaseline(TrackBaselineSource.LAST, s, coarse = s.state == TrackResumePolicy.STATE_PLAYING)

    private fun eval(
        baseline: TrackBaseline?,
        after: TrackSnapshot?,
        windowMs: Long = 20_000L,
        finalStage: Boolean = true,
        otherAppPlaying: Boolean = false,
    ) = TrackResumePolicy.evaluate(baseline, after, otherAppPlaying, windowMs, finalStage)

    private fun playing(s: TrackSnapshot) = s.copy(state = TrackResumePolicy.STATE_PLAYING)

    // ---------- Normalizzazione e hash ----------

    @Test
    fun `normalizzazione NFKC minuscolo spazi compattati`() {
        assertEquals("hello world", TrackResumePolicy.normalize("  ＨＥＬＬＯ \t\n  World  "))
        assertEquals("città", TrackResumePolicy.normalize("CITTÀ"))
        // feat/remaster/punteggiatura non si rimuovono: versioni diverse restano diverse.
        assertEquals(
            "song (feat. x) - remaster!",
            TrackResumePolicy.normalize("Song (feat. X) - Remaster!"),
        )
        assertNull(TrackResumePolicy.normalize(null))
        assertNull(TrackResumePolicy.normalize("   "))
        // Tetto di scansione 1024 caratteri per campo.
        assertEquals(1_024, TrackResumePolicy.normalize("a".repeat(5_000))!!.length)
    }

    @Test
    fun `hash salati con dominio, mediaId sensibile alle maiuscole`() {
        val salt = ByteArray(16) { it.toByte() }
        val otherSalt = ByteArray(16) { (it + 1).toByte() }
        assertEquals(
            TrackResumePolicy.hash(salt, "title", "song"),
            TrackResumePolicy.hash(salt, "title", "song"),
        )
        assertNotEquals(
            TrackResumePolicy.hash(salt, "title", "song"),
            TrackResumePolicy.hash(otherSalt, "title", "song"),
        )
        assertNotEquals(
            TrackResumePolicy.hash(salt, "title", "song"),
            TrackResumePolicy.hash(salt, "artist", "song"),
        )
        assertEquals(
            TrackResumePolicy.mediaIdHash(salt, " AbC "),
            TrackResumePolicy.mediaIdHash(salt, "AbC"),
        )
        assertNotEquals(
            TrackResumePolicy.mediaIdHash(salt, "AbC"),
            TrackResumePolicy.mediaIdHash(salt, "abc"),
        )
        assertNull(TrackResumePolicy.mediaIdHash(salt, "  "))
        assertNull(TrackResumePolicy.mediaIdHash(salt, null))
        // Titolo obbligatorio: l'artista da solo non identifica.
        assertNull(TrackResumePolicy.textHash(salt, null, "Artist"))
        assertNull(TrackResumePolicy.textHash(salt, " ", "Artist"))
        val soloTitolo = TrackResumePolicy.textHash(salt, "Song", null)!!
        val conArtista = TrackResumePolicy.textHash(salt, " song ", "ARTIST")!!
        assertTrue(conArtista.startsWith("$soloTitolo:"))
        assertFalse(TrackResumePolicy.hasArtist(null))
        assertTrue(TrackResumePolicy.hasArtist(" Artist "))
    }

    // ---------- Posizione effettiva ----------

    @Test
    fun `posizione effettiva tabella`() {
        fun pos(
            state: Int,
            position: Long?,
            lastUpdate: Long = 10_000L,
            speed: Float = 1f,
            duration: Long? = 240_000L,
            now: Long = 15_000L,
        ) = TrackResumePolicy.effectivePositionMs(state, position, lastUpdate, speed, duration, now)

        // Congelata così com'è; STOPPED a 0 sconosciuta; negativa sconosciuta.
        assertEquals(90_000L, pos(TrackResumePolicy.STATE_PAUSED, 90_000L))
        assertEquals(90_000L, pos(TrackResumePolicy.STATE_BUFFERING, 90_000L))
        assertEquals(90_000L, pos(TrackResumePolicy.STATE_STOPPED, 90_000L))
        assertNull(pos(TrackResumePolicy.STATE_STOPPED, 0L))
        assertNull(pos(TrackResumePolicy.STATE_PAUSED, -1L))
        assertNull(pos(TrackResumePolicy.STATE_PAUSED, null))
        assertNull(pos(TrackResumePolicy.STATE_NONE, 90_000L))
        assertNull(pos(TrackResumePolicy.STATE_ERROR, 90_000L))
        // PLAYING estrapolata, con tetto alla durata.
        assertEquals(95_000L, pos(TrackResumePolicy.STATE_PLAYING, 90_000L))
        assertEquals(240_000L, pos(TrackResumePolicy.STATE_PLAYING, 238_000L))
        assertEquals(92_500L, pos(TrackResumePolicy.STATE_PLAYING, 90_000L, speed = 0.5f))
        assertEquals(110_000L, pos(TrackResumePolicy.STATE_PLAYING, 90_000L, speed = 4f))
        assertEquals(91_250L, pos(TrackResumePolicy.STATE_PLAYING, 90_000L, speed = 0.25f))
        // Aggiornamento oltre 10 min: sconosciuta; a 10 min esatti vale.
        assertNull(
            pos(TrackResumePolicy.STATE_PLAYING, 90_000L, lastUpdate = 1_000L, now = 601_001L),
        )
        assertEquals(
            240_000L,
            pos(TrackResumePolicy.STATE_PLAYING, 90_000L, lastUpdate = 1_000L, now = 601_000L),
        )
        // Velocità 0 o anomala: solo aggiornata da ≤ 3 s.
        assertEquals(90_000L, pos(TrackResumePolicy.STATE_PLAYING, 90_000L, speed = 0f, now = 13_000L))
        assertNull(pos(TrackResumePolicy.STATE_PLAYING, 90_000L, speed = 0f, now = 13_001L))
        assertEquals(90_000L, pos(TrackResumePolicy.STATE_PLAYING, 90_000L, speed = 8f, now = 12_000L))
        assertNull(pos(TrackResumePolicy.STATE_PLAYING, 90_000L, speed = Float.NaN, now = 20_000L))
        // Aggiornamento assente o nel futuro: sconosciuta.
        assertNull(pos(TrackResumePolicy.STATE_PLAYING, 90_000L, lastUpdate = 0L))
        assertNull(pos(TrackResumePolicy.STATE_PLAYING, 90_000L, lastUpdate = 16_000L))
        // Durata inaffidabile (posizione oltre durata + 30 s): niente tetto.
        assertEquals(
            305_000L,
            pos(TrackResumePolicy.STATE_PLAYING, 300_000L, duration = 240_000L),
        )
    }

    @Test
    fun `durata affidabile e istantanea da valori grezzi`() {
        assertNull(TrackResumePolicy.reliableDurationMs(null, 0L))
        assertNull(TrackResumePolicy.reliableDurationMs(0L, 0L))
        assertNull(TrackResumePolicy.reliableDurationMs(-5L, 0L))
        assertEquals(240_000L, TrackResumePolicy.reliableDurationMs(240_000L, 270_000L))
        assertNull(TrackResumePolicy.reliableDurationMs(240_000L, 270_001L))
        val s = TrackResumePolicy.snapshot(
            pkg = pkg,
            state = TrackResumePolicy.STATE_PLAYING,
            capturedAtElapsedMs = 15_000L,
            saltEpoch = 7L,
            mediaIdHash = "id",
            textHash = "t:a",
            hasArtist = true,
            rawDurationMs = 240_000L,
            rawPositionMs = 90_000L,
            lastPositionUpdateMs = 10_000L,
            speed = 1f,
        )
        assertEquals(95_000L, s.positionMs)
        assertEquals(240_000L, s.durationMs)
        assertEquals(7L, s.saltEpoch)
        assertTrue(s.hasIdentity)
        assertFalse(snap(id = null, text = null).hasIdentity)
    }

    // ---------- Scelta del confronto ----------

    @Test
    fun `PRE con identita vince anche se differisce da LAST`() {
        val chosen = TrackResumePolicy.selectBaseline(
            pre = snap(id = "idPre", text = "tPre:a"),
            last = snap(state = TrackResumePolicy.STATE_PLAYING, id = "idLast", text = "tLast:a"),
            pkg = pkg,
            nowElapsedMs = 1_000L,
            diagGeneration = 3,
            lastDiagGeneration = 3,
            saltEpoch = 1L,
        )!!
        assertEquals(TrackBaselineSource.PRE, chosen.source)
        assertEquals("idPre", chosen.snapshot.mediaIdHash)
        assertFalse(chosen.coarse)
    }

    @Test
    fun `LAST valido solo stesso pkg eta generazione epoca stato`() {
        fun select(
            lastSnap: TrackSnapshot?,
            now: Long = 1_000L,
            gen: Int = 3,
            lastGen: Int? = 3,
            epoch: Long = 1L,
            preSnap: TrackSnapshot? = snap(id = null, text = null),
        ) = TrackResumePolicy.selectBaseline(preSnap, lastSnap, pkg, now, gen, lastGen, epoch)

        val paused = snap(captured = 0L)
        assertEquals(TrackBaselineSource.LAST, select(paused)!!.source)
        assertFalse(select(paused)!!.coarse)
        val playingSnap = snap(state = TrackResumePolicy.STATE_PLAYING, captured = 0L)
        assertTrue(select(playingSnap)!!.coarse)
        // Età ≤ 24 h, confini compresi; oltre o nel futuro no.
        assertTrue(select(paused, now = TrackResumePolicy.LAST_MAX_AGE_MS) != null)
        assertNull(select(paused, now = TrackResumePolicy.LAST_MAX_AGE_MS + 1))
        assertNull(select(snap(captured = 2_000L), now = 1_000L))
        // Pacchetto, generazione, epoca, stato.
        assertNull(select(snap(snapshotPkg = "com.altra.app")))
        assertNull(select(paused, gen = 4))
        assertNull(select(paused, lastGen = null))
        assertNull(select(paused, epoch = 2L))
        assertNull(select(snap(state = TrackResumePolicy.STATE_STOPPED)))
        assertNull(select(snap(state = TrackResumePolicy.STATE_NONE)))
        assertNull(select(snap(state = TrackResumePolicy.STATE_ERROR)))
        // LAST senza identità non è un confronto; nessuno = null (NUNK_NOBASE).
        assertNull(select(snap(id = null, text = null)))
        assertNull(select(null, preSnap = null))
        // PRE ambigua senza LAST valido resta il confronto; con LAST valido vince LAST.
        val ambigPre = snap(ambiguous = true)
        assertEquals(TrackBaselineSource.PRE, select(null, preSnap = ambigPre)!!.source)
        assertEquals(TrackBaselineSource.LAST, select(paused, preSnap = ambigPre)!!.source)
    }

    // ---------- Matrice identità ----------

    @Test
    fun `matrice identita id e testo`() {
        val base = pre(snap())
        // Id e testo uguali: stesso brano da id.
        assertEquals("PSAME_ID_POS", eval(base, playing(snap(pos = 100_000L))).detail)
        // Id diverso, testo uguale: stesso brano, id instabile.
        assertEquals(
            "PID_UNSTABLE",
            eval(base, playing(snap(pos = 100_000L, id = "id2"))).detail,
        )
        // Id uguale, testo diverso: id riusato, brano non provato.
        assertEquals(
            "PID_REUSED",
            eval(base, playing(snap(pos = 100_000L, text = "t2:a1"))).detail,
        )
        // Entrambi diversi: brano diverso da id.
        assertEquals(
            "PDIFF_ID",
            eval(base, playing(snap(pos = 5_000L, id = "id2", text = "t2:a2"))).detail,
        )
        // Solo id (debole): uguale stesso, diverso altro.
        val soloId = pre(snap(text = null))
        assertEquals(
            "PSAME_ID_POS",
            eval(soloId, playing(snap(pos = 100_000L, text = null))).detail,
        )
        assertEquals(
            "PDIFF_ID",
            eval(soloId, playing(snap(pos = 5_000L, id = "id2", text = null))).detail,
        )
        // Id da una parte e testo dall'altra: nessun confronto possibile.
        assertEquals(
            "PUNK_NOIDENT",
            eval(soloId, playing(snap(pos = 100_000L, id = null))).detail,
        )
        // Nessuna identità dopo: sconosciuta.
        assertEquals(
            "PUNK_NOIDENT",
            eval(base, playing(snap(pos = 100_000L, id = null, text = null))).detail,
        )
    }

    @Test
    fun `solo testo titolo artista durata`() {
        val base = pre(snap(id = null))
        // Titolo e artista uguali: stesso brano da testo.
        assertEquals(
            "PSAME_TX_POS",
            eval(base, playing(snap(pos = 100_000L, id = null))).detail,
        )
        // Titolo diverso o artista diverso: brano diverso da testo.
        assertEquals(
            "PDIFF_TX",
            eval(base, playing(snap(pos = 5_000L, id = null, text = "t2:a1"))).detail,
        )
        assertEquals(
            "PDIFF_TX",
            eval(base, playing(snap(pos = 5_000L, id = null, text = "t1:a2"))).detail,
        )
        // Artista da una parte sola: titolo + durata coerente basta.
        assertEquals(
            "PSAME_TX_POS",
            eval(base, playing(snap(pos = 100_000L, id = null, text = "t1"))).detail,
        )
        // Artista da una parte sola senza durata: identità incompleta.
        assertEquals(
            "PUNK_NOIDENT",
            eval(pre(snap(id = null, dur = null)), playing(snap(pos = 100_000L, id = null, text = "t1"))).detail,
        )
        // Durate troppo diverse: versioni non provate uguali.
        assertEquals(
            "PUNK_DURDIFF",
            eval(base, playing(snap(pos = 100_000L, id = null, dur = 300_000L))).detail,
        )
        // Tolleranza durata max(2 s, 1%): confini.
        val base100 = pre(snap(id = null, dur = 100_000L, pos = 10_000L))
        assertEquals(
            "PSAME_TX_POS",
            eval(base100, playing(snap(pos = 15_000L, id = null, dur = 102_000L))).detail,
        )
        assertEquals(
            "PUNK_DURDIFF",
            eval(base100, playing(snap(pos = 15_000L, id = null, dur = 102_001L))).detail,
        )
        val baseLong = pre(snap(id = null, dur = 1_000_000L, pos = 10_000L))
        assertEquals(
            "PSAME_TX_POS",
            eval(baseLong, playing(snap(pos = 15_000L, id = null, dur = 1_010_000L))).detail,
        )
        assertEquals(
            "PUNK_DURDIFF",
            eval(baseLong, playing(snap(pos = 15_000L, id = null, dur = 1_011_000L))).detail,
        )
    }

    // ---------- Posizione: confronto pieno ----------

    @Test
    fun `posizione congelata confini same back fwd restart`() {
        val base = pre(snap(pos = 90_000L))
        // Finestra 20 s: delta in [-10 s, finestra + 40 s] coerente.
        assertEquals("PSAME_ID_POS", eval(base, playing(snap(pos = 80_000L))).detail)
        assertEquals("PSAME_ID_BACK", eval(base, playing(snap(pos = 79_999L))).detail)
        assertEquals("PSAME_ID_POS", eval(base, playing(snap(pos = 150_000L))).detail)
        assertEquals("PSAME_ID_FWD", eval(base, playing(snap(pos = 150_001L))).detail)
        // Ripartenza: dopo ≤ 10 s, confronto ≥ 60 s, delta ≤ -50 s.
        val restart = eval(base, playing(snap(pos = 10_000L)))
        assertEquals("PSAME_ID_RST", restart.detail)
        assertEquals(TrackResumePolicy.bucket(80_000L), restart.bucket)
        assertEquals("PSAME_ID_RST", eval(pre(snap(pos = 60_000L)), playing(snap(pos = 10_000L))).detail)
        // Dopo appena oltre 10 s o confronto sotto 60 s: indietro, non ripartenza.
        assertEquals("PSAME_ID_BACK", eval(base, playing(snap(pos = 10_001L))).detail)
        assertEquals(
            "PSAME_ID_BACK",
            eval(pre(snap(pos = 59_999L)), playing(snap(pos = 0L))).detail,
        )
        // Posizione ignota da una parte: stesso brano, posizione non confrontabile.
        assertEquals("PSAME_ID_UNKPOS", eval(base, playing(snap(pos = null))).detail)
        assertEquals(
            "PSAME_ID_UNKPOS",
            eval(pre(snap(pos = null)), playing(snap(pos = 100_000L))).detail,
        )
        // PAUSED dopo è accettabile.
        assertEquals("PSAME_ID_POS", eval(base, snap(pos = 95_000L)).detail)
    }

    @Test
    fun `repeat one e fine naturale`() {
        // Confronto quasi finito (residuo 5 s), stesso brano di nuovo vicino
        // all'inizio: repeat-one, posizione coerente e non ripartenza.
        val quasiFinito = pre(snap(pos = 235_000L, dur = 240_000L))
        assertEquals("PSAME_ID_POS", eval(quasiFinito, playing(snap(pos = 15_000L))).detail)
        // Altro brano con residuo entro finestra + 15 s: fine naturale.
        assertEquals(
            "PNEXT_ENDED",
            eval(quasiFinito, playing(snap(pos = 5_000L, id = "id2", text = "t2:a2"))).detail,
        )
        // Residuo oltre finestra + 15 s: brano diverso.
        val residuoLungo = pre(snap(pos = 200_000L, dur = 240_000L))
        assertEquals(
            "PDIFF_ID",
            eval(residuoLungo, playing(snap(pos = 5_000L, id = "id2", text = "t2:a2"))).detail,
        )
        // Confine residuo = finestra + 15 s.
        val confine = pre(snap(pos = 205_000L, dur = 240_000L))
        assertEquals(
            "PNEXT_ENDED",
            eval(confine, playing(snap(pos = 5_000L, id = "id2", text = "t2:a2"))).detail,
        )
    }

    // ---------- Posizione: LAST-play grossolano e live ----------

    @Test
    fun `LAST play solo restart e back grossolani mai same pos`() {
        val base = last(snap(state = TrackResumePolicy.STATE_PLAYING, pos = 180_000L))
        assertEquals("LSAME_ID_RST", eval(base, playing(snap(pos = 10_000L))).detail)
        assertEquals(
            "LSAME_ID_BACK",
            eval(base, playing(snap(pos = 59_999L))).detail,
        )
        // Coerente o avanti: posizione non confrontabile, mai SAME_POS/FWD.
        assertEquals("LSAME_ID_UNKPOS", eval(base, playing(snap(pos = 190_000L))).detail)
        assertEquals("LSAME_ID_UNKPOS", eval(base, playing(snap(pos = 239_000L))).detail)
        // Confini: confronto 120 s e delta -120 s.
        val confine = last(snap(state = TrackResumePolicy.STATE_PLAYING, pos = 120_000L))
        assertEquals("LSAME_ID_RST", eval(confine, playing(snap(pos = 10_000L))).detail)
        val sotto = last(snap(state = TrackResumePolicy.STATE_PLAYING, pos = 119_999L))
        assertEquals("LSAME_ID_UNKPOS", eval(sotto, playing(snap(pos = 0L))).detail)
        assertEquals("LSAME_ID_UNKPOS", eval(base, playing(snap(pos = 60_000L))).detail)
        assertEquals("LSAME_ID_UNKPOS", eval(base, playing(snap(pos = null))).detail)
        // LAST in pausa: confronto pieno come PRE.
        val paused = last(snap(pos = 90_000L))
        assertEquals("LSAME_ID_POS", eval(paused, playing(snap(pos = 100_000L))).detail)
    }

    @Test
    fun `live durata sconosciuta entrambi`() {
        val base = pre(snap(pos = null, dur = null))
        assertEquals(
            "PSAME_ID_LIVE",
            eval(base, playing(snap(pos = null, dur = null))).detail,
        )
        assertEquals(
            "PSAME_TX_LIVE",
            eval(
                pre(snap(id = null, pos = 13L * 60 * 60 * 1_000, dur = null)),
                playing(snap(id = null, pos = 14L * 60 * 60 * 1_000, dur = null)),
            ).detail,
        )
        // Durata nota da una parte: niente live, posizione ignota.
        assertEquals(
            "PSAME_ID_UNKPOS",
            eval(base, playing(snap(pos = null, dur = 240_000L))).detail,
        )
        // Durate sconosciute ma posizioni piccole note: confronto normale.
        assertEquals(
            "PSAME_ID_POS",
            eval(
                pre(snap(pos = 90_000L, dur = null)),
                playing(snap(pos = 100_000L, dur = null)),
            ).detail,
        )
    }

    // ---------- Dopo assente, altra app, ambiguità, stadi ----------

    @Test
    fun `dopo assente altra app ambiguita epoca nessun confronto`() {
        val base = pre(snap())
        assertEquals("PUNK_NOAFTER", eval(base, null).detail)
        assertEquals(
            "PUNK_NOAFTER",
            eval(base, snap(state = TrackResumePolicy.STATE_STOPPED, pos = 0L)).detail,
        )
        assertEquals(
            "PUNK_NOAFTER",
            eval(base, snap(state = TrackResumePolicy.STATE_ERROR)).detail,
        )
        assertEquals(
            "PUNK_NOAFTER",
            eval(base, snap(state = TrackResumePolicy.STATE_NONE)).detail,
        )
        // Altra app in riproduzione e app scelta non in riproduzione.
        assertEquals(
            "POTHER_APP",
            eval(base, snap(pos = 95_000L), otherAppPlaying = true).detail,
        )
        assertEquals(
            "POTHER_APP",
            eval(base, null, otherAppPlaying = true).detail,
        )
        // App scelta in riproduzione: si valuta lei anche se un'altra suona.
        assertEquals(
            "PSAME_ID_POS",
            eval(base, playing(snap(pos = 100_000L)), otherAppPlaying = true).detail,
        )
        // Ambiguità del confronto o del dopo.
        assertEquals(
            "PUNK_AMBIG",
            eval(pre(snap(ambiguous = true)), playing(snap(pos = 100_000L))).detail,
        )
        assertEquals(
            "PUNK_AMBIG",
            eval(base, playing(snap(pos = 100_000L, ambiguous = true))).detail,
        )
        // Epoca del sale diversa: hash non confrontabili.
        assertEquals(
            "PUNK_NOIDENT",
            eval(base, playing(snap(pos = 100_000L, epoch = 2L))).detail,
        )
        // Nessun confronto: riga comunque, conclusiva già allo stadio 1.
        val nobase = eval(null, playing(snap(pos = 100_000L)), finalStage = false)
        assertEquals("NUNK_NOBASE", nobase.detail)
        assertTrue(nobase.conclusive)
        assertEquals(0L, nobase.bucket)
    }

    @Test
    fun `stadio uno conclusivo solo coerente indietro avanti`() {
        val base = pre(snap(pos = 90_000L))
        fun stage1(after: TrackSnapshot?) = eval(base, after, finalStage = false)
        assertTrue(stage1(playing(snap(pos = 100_000L))).conclusive)
        assertTrue(stage1(playing(snap(pos = 70_000L))).conclusive)
        assertTrue(stage1(playing(snap(pos = 200_000L))).conclusive)
        // Ripartenza, diverso, sconosciuti e incompleti aspettano lo stadio 2.
        assertFalse(stage1(playing(snap(pos = 5_000L))).conclusive)
        assertFalse(stage1(playing(snap(pos = 5_000L, id = "id2", text = "t2:a2"))).conclusive)
        assertFalse(stage1(playing(snap(pos = 100_000L, text = "t2:a1"))).conclusive)
        assertFalse(stage1(playing(snap(pos = null))).conclusive)
        assertFalse(stage1(null).conclusive)
        assertFalse(
            eval(base, snap(pos = 95_000L), finalStage = false, otherAppPlaying = true).conclusive,
        )
        // Id instabile con posizione coerente è conclusivo, ripartito no.
        assertTrue(stage1(playing(snap(pos = 100_000L, id = "id2"))).conclusive)
        assertFalse(stage1(playing(snap(pos = 5_000L, id = "id2"))).conclusive)
        // Allo stadio finale tutto è conclusivo: una sola riga.
        assertTrue(eval(base, playing(snap(pos = 5_000L))).conclusive)
        assertTrue(eval(base, null).conclusive)
    }

    // ---------- Codici e fasce ----------

    @Test
    fun `fasce dello scarto e codici entro sedici caratteri`() {
        assertEquals(0L, TrackResumePolicy.bucket(null))
        assertEquals(1L, TrackResumePolicy.bucket(0L))
        assertEquals(1L, TrackResumePolicy.bucket(10_000L))
        assertEquals(1L, TrackResumePolicy.bucket(-10_000L))
        assertEquals(2L, TrackResumePolicy.bucket(10_001L))
        assertEquals(2L, TrackResumePolicy.bucket(30_000L))
        assertEquals(3L, TrackResumePolicy.bucket(30_001L))
        assertEquals(3L, TrackResumePolicy.bucket(120_000L))
        assertEquals(4L, TrackResumePolicy.bucket(120_001L))
        assertEquals(4L, TrackResumePolicy.bucket(600_000L))
        assertEquals(5L, TrackResumePolicy.bucket(600_001L))
        assertEquals(5L, TrackResumePolicy.bucket(3_600_000L))
        assertEquals(6L, TrackResumePolicy.bucket(3_600_001L))
        for (detail in TrackResumePolicy.DETAILS) {
            assertTrue(detail, detail.length <= 16)
            assertTrue(detail, EventLog.isValidDetail(detail))
        }
        for (example in listOf(
            "PSAME_ID_POS", "PSAME_TX_RST", "PSAME_ID_BACK", "PSAME_ID_FWD",
            "LSAME_ID_UNKPOS", "PSAME_TX_LIVE", "PID_UNSTABLE", "PID_REUSED",
            "PDIFF_ID", "PDIFF_TX", "PNEXT_ENDED", "POTHER_APP", "NUNK_NOBASE",
            "PUNK_NOAFTER", "PUNK_NOIDENT", "PUNK_DURDIFF", "PUNK_AMBIG",
            "LUNK_NOAFTER", "LUNK_AMBIG",
        )) {
            assertTrue(example, example in TrackResumePolicy.DETAILS)
        }
        assertEquals(5_000L, TrackResumePolicy.STAGE1_MS)
        assertEquals(15_000L, TrackResumePolicy.STAGE2_MS)
    }
}

package com.alwaysmu.app

import java.security.MessageDigest
import java.text.Normalizer
import java.util.Locale
import kotlin.math.abs

/**
 * Istantanea diagnostica del brano di una sessione (Piano N° 22, solo
 * osservazione): mai titolo, artista o mediaId in chiaro, solo hash salati
 * ([TrackResumePolicy.mediaIdHash]/[TrackResumePolicy.textHash]) che vivono
 * in memoria e non vengono mai scritti. [textHash] è «hashTitolo» oppure
 * «hashTitolo:hashArtista» ([hasArtist] dice se l'artista c'era), così il
 * confronto può usare il solo titolo quando l'artista manca da una parte.
 * [positionMs] è la posizione effettiva all'istante [capturedAtElapsedMs]
 * ([TrackResumePolicy.effectivePositionMs]), [durationMs] la durata affidabile;
 * null = sconosciuti. [saltEpoch] identifica il sale del processo/controller:
 * istantanee di epoche diverse non sono confrontabili. [ambiguous] = due
 * sessioni dello stesso pacchetto pari grado con identità diverse.
 * [state] è un `PlaybackState.STATE_*` copiato come Int (nessun import android).
 */
data class TrackSnapshot(
    val pkg: String,
    val state: Int,
    val capturedAtElapsedMs: Long,
    val saltEpoch: Long,
    val mediaIdHash: String? = null,
    val textHash: String? = null,
    val hasArtist: Boolean = false,
    val durationMs: Long? = null,
    val positionMs: Long? = null,
    val ambiguous: Boolean = false,
) {
    /** Identità utilizzabile: mediaId oppure titolo (l'artista da solo non basta). */
    val hasIdentity: Boolean get() = mediaIdHash != null || textHash != null
}

/** Da dove viene il brano di confronto: prima del tentativo o ultimo visto. */
enum class TrackBaselineSource { PRE, LAST }

/**
 * Brano di confronto di un tentativo comandato. [coarse] = ultimo brano visto
 * in riproduzione (LAST-play): la posizione si confronta solo in grossolano,
 * perché tra l'osservazione e il tentativo il brano può aver continuato a
 * suonare o essersi fermato. PRE e LAST in pausa sono «congelati»: confronto
 * pieno sulla finestra del tentativo.
 */
data class TrackBaseline(
    val source: TrackBaselineSource,
    val snapshot: TrackSnapshot,
    val coarse: Boolean,
)

/**
 * Esito dell'osservazione: [detail] codice chiuso per la riga TRK del registro
 * (prefisso P/L/N + esito, al massimo 16 caratteri), [bucket] fascia dello
 * scarto di posizione osservato (0 = nessuno scarto noto), [conclusive] =
 * allo stadio 1 (+5 s) si può già scrivere la riga; altrimenti si aspetta lo
 * stadio 2 (+15 s) e si scrive solo l'esito finale.
 */
data class TrackVerdict(val detail: String, val bucket: Long, val conclusive: Boolean)

/**
 * Diagnostica di ripresa del brano (Piano N° 22): logica pura, testata sulla
 * JVM. Solo osservazione: nessun comando correttivo (niente seek, skip o
 * playFromMediaId), verdetto di successo e statistiche invariati. Il mediaId
 * è opzionale e non affidabile (può mancare, cambiare o essere riusato), mai
 * l'unica prova: si incrocia col testo (titolo/artista) per misurarne la
 * stabilità. `activeQueueItemId` non si usa.
 */
object TrackResumePolicy {

    // Copie di PlaybackState.STATE_* (nessun import android.*).
    const val STATE_NONE = 0
    const val STATE_STOPPED = 1
    const val STATE_PAUSED = 2
    const val STATE_PLAYING = 3
    const val STATE_BUFFERING = 6
    const val STATE_ERROR = 7

    /** Stadio 1 dell'osservazione dopo la fine del tentativo riuscito. */
    const val STAGE1_MS = 5_000L

    /** Stadio 2 (finale) dell'osservazione, dalla fine del tentativo. */
    const val STAGE2_MS = 15_000L

    /** L'ultimo brano visto vale come confronto al massimo per 24 h. */
    const val LAST_MAX_AGE_MS = 24L * 60 * 60 * 1_000

    /** Tetto di scansione di ogni campo di testo (caratteri). */
    const val MAX_SCAN_CHARS = 1_024

    /** Oltre 12 h di posizione senza durata: flusso live. */
    const val LIVE_POSITION_MS = 12L * 60 * 60 * 1_000

    /** Tutti gli esiti (senza prefisso P/L/N): i testi stanno in [EventLogFormat]. */
    val OUTCOMES = listOf(
        "SAME_ID_POS", "SAME_TX_POS", "SAME_ID_RST", "SAME_TX_RST",
        "SAME_ID_BACK", "SAME_TX_BACK", "SAME_ID_FWD", "SAME_TX_FWD",
        "SAME_ID_UNKPOS", "SAME_TX_UNKPOS", "SAME_ID_LIVE", "SAME_TX_LIVE",
        "ID_UNSTABLE", "ID_REUSED", "DIFF_ID", "DIFF_TX", "NEXT_ENDED",
        "OTHER_APP", "UNK_NOBASE", "UNK_NOAFTER", "UNK_NOIDENT",
        "UNK_DURDIFF", "UNK_AMBIG",
    )

    /** Tutti i detail possibili della riga TRK (prefisso + esito, ≤ 16 caratteri). */
    val DETAILS: List<String> =
        listOf("P", "L").flatMap { prefix -> OUTCOMES.filter { it != "UNK_NOBASE" }.map { prefix + it } } +
            "NUNK_NOBASE"

    // ---------- Normalizzazione e hash (testo solo transitorio) ----------

    /**
     * Normalizzazione per il confronto: scansione al massimo
     * [MAX_SCAN_CHARS] caratteri, NFKC, minuscolo indipendente dalla locale,
     * spazi compattati e trim. Non rimuove «feat.», «remaster» o punteggiatura:
     * versioni diverse restano diverse. null se vuoto.
     */
    fun normalize(raw: String?): String? {
        if (raw.isNullOrEmpty()) return null
        val scanned = if (raw.length > MAX_SCAN_CHARS) raw.substring(0, MAX_SCAN_CHARS) else raw
        val nfkc = Normalizer.normalize(scanned, Normalizer.Form.NFKC).lowercase(Locale.ROOT)
        val sb = StringBuilder(nfkc.length)
        var pendingSpace = false
        for (c in nfkc) {
            if (c.isWhitespace()) {
                pendingSpace = sb.isNotEmpty()
            } else {
                if (pendingSpace) sb.append(' ')
                pendingSpace = false
                sb.append(c)
            }
        }
        return sb.toString().ifEmpty { null }
    }

    /** Hash SHA-256 salato con separazione di dominio, in esadecimale. Mai scritto. */
    fun hash(salt: ByteArray, domain: String, value: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
        digest.update(salt)
        digest.update(domain.toByteArray(Charsets.UTF_8))
        digest.update(0)
        digest.update(value.toByteArray(Charsets.UTF_8))
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    /**
     * Hash del mediaId (anche lui solo hash in memoria): scansione al massimo
     * [MAX_SCAN_CHARS] caratteri e trim, senza normalizzazione del testo (gli
     * id sono sensibili alle maiuscole). null se assente o vuoto.
     */
    fun mediaIdHash(salt: ByteArray, rawMediaId: String?): String? {
        val scanned = rawMediaId?.take(MAX_SCAN_CHARS)?.trim()?.ifEmpty { null } ?: return null
        return hash(salt, "id", scanned)
    }

    /**
     * Hash del testo: titolo obbligatorio (senza titolo null, l'artista da solo
     * non identifica), artista aggiunto se presente. Forma «titolo» oppure
     * «titolo:artista» (vedi [TrackSnapshot.textHash]).
     */
    fun textHash(salt: ByteArray, rawTitle: String?, rawArtist: String?): String? {
        val title = normalize(rawTitle) ?: return null
        val titleHash = hash(salt, "title", title)
        val artist = normalize(rawArtist) ?: return titleHash
        return titleHash + ":" + hash(salt, "artist", artist)
    }

    /** true se l'artista normalizzato è presente (per [TrackSnapshot.hasArtist]). */
    fun hasArtist(rawArtist: String?): Boolean = normalize(rawArtist) != null

    // ---------- Posizione effettiva e durata affidabile ----------

    /**
     * Durata affidabile: null se assente o ≤ 0; se la posizione grezza è oltre
     * la durata + 30 s la durata è inaffidabile e vale come sconosciuta.
     */
    fun reliableDurationMs(durationMs: Long?, rawPositionMs: Long?): Long? {
        val duration = durationMs?.takeIf { it > 0L } ?: return null
        if (rawPositionMs != null && rawPositionMs > duration + 30_000L) return null
        return duration
    }

    /**
     * Posizione effettiva all'istante [nowElapsedMs] (elapsedRealtime):
     * posizione negativa = sconosciuta; PAUSED/STOPPED/BUFFERING così com'è
     * (STOPPED a 0 = sconosciuta); PLAYING estrapolata con velocità in
     * [0,25, 4] dall'ultimo aggiornamento, tetto alla durata affidabile,
     * aggiornamento più vecchio di 10 min = sconosciuta; PLAYING con velocità
     * 0 o anomala valida solo se aggiornata da ≤ 3 s (posizione così com'è).
     * Altri stati: sconosciuta.
     */
    fun effectivePositionMs(
        state: Int,
        positionMs: Long?,
        lastPositionUpdateMs: Long,
        speed: Float,
        durationMs: Long?,
        nowElapsedMs: Long,
    ): Long? {
        val pos = positionMs?.takeIf { it >= 0L } ?: return null
        return when (state) {
            STATE_PAUSED, STATE_BUFFERING -> pos
            STATE_STOPPED -> pos.takeIf { it > 0L }
            STATE_PLAYING -> {
                if (lastPositionUpdateMs <= 0L || lastPositionUpdateMs > nowElapsedMs) return null
                val ageMs = nowElapsedMs - lastPositionUpdateMs
                if (speed in 0.25f..4.0f) {
                    if (ageMs > 10 * 60_000L) return null
                    val extrapolated = pos + (ageMs * speed).toLong()
                    val duration = reliableDurationMs(durationMs, pos)
                    if (duration != null) minOf(extrapolated, duration) else extrapolated
                } else {
                    // Velocità 0 o anomala: vale solo un aggiornamento freschissimo.
                    if (ageMs <= 3_000L) pos else null
                }
            }
            else -> null
        }
    }

    /**
     * Istantanea da valori grezzi della sessione: applica durata affidabile e
     * posizione effettiva. Chi chiama (solo `MusicController`) ha già ridotto
     * titolo/artista/mediaId a hash.
     */
    fun snapshot(
        pkg: String,
        state: Int,
        capturedAtElapsedMs: Long,
        saltEpoch: Long,
        mediaIdHash: String?,
        textHash: String?,
        hasArtist: Boolean,
        rawDurationMs: Long?,
        rawPositionMs: Long?,
        lastPositionUpdateMs: Long,
        speed: Float,
        ambiguous: Boolean = false,
    ): TrackSnapshot = TrackSnapshot(
        pkg = pkg,
        state = state,
        capturedAtElapsedMs = capturedAtElapsedMs,
        saltEpoch = saltEpoch,
        mediaIdHash = mediaIdHash,
        textHash = textHash,
        hasArtist = hasArtist,
        durationMs = reliableDurationMs(rawDurationMs, rawPositionMs),
        positionMs = effectivePositionMs(
            state, rawPositionMs, lastPositionUpdateMs, speed, rawDurationMs, capturedAtElapsedMs,
        ),
        ambiguous = ambiguous,
    )

    // ---------- Scelta del brano di confronto ----------

    /**
     * Brano di confronto del tentativo: l'istantanea PRE (prima dei comandi)
     * con identità utilizzabile vince sempre, anche se differisce dall'ultimo
     * visto; altrimenti l'ultimo brano visto (LAST) se valido: stesso
     * pacchetto, età ≤ 24 h, stessa generazione diagnostica, stessa epoca del
     * sale, stato PLAYING/PAUSED. PRE ambigua senza LAST valido resta il
     * confronto (esito UNK_AMBIG); nessuna identità utilizzabile = null
     * (riga NUNK_NOBASE comunque).
     */
    fun selectBaseline(
        pre: TrackSnapshot?,
        last: TrackSnapshot?,
        pkg: String,
        nowElapsedMs: Long,
        diagGeneration: Int,
        lastDiagGeneration: Int?,
        saltEpoch: Long,
    ): TrackBaseline? {
        if (pre != null && pre.pkg == pkg && !pre.ambiguous && pre.hasIdentity) {
            return TrackBaseline(TrackBaselineSource.PRE, pre, coarse = false)
        }
        if (last != null && last.pkg == pkg && last.saltEpoch == saltEpoch &&
            lastDiagGeneration == diagGeneration &&
            (last.state == STATE_PLAYING || last.state == STATE_PAUSED) &&
            nowElapsedMs - last.capturedAtElapsedMs in 0..LAST_MAX_AGE_MS &&
            (last.hasIdentity || last.ambiguous)
        ) {
            return TrackBaseline(
                TrackBaselineSource.LAST, last, coarse = last.state == STATE_PLAYING,
            )
        }
        if (pre != null && pre.pkg == pkg && pre.ambiguous) {
            return TrackBaseline(TrackBaselineSource.PRE, pre, coarse = false)
        }
        return null
    }

    // ---------- Confronto ----------

    private enum class Relation { EQUAL, DIFFERENT, INCOMPLETE, DURDIFF, ABSENT }

    private fun idRelation(base: TrackSnapshot, after: TrackSnapshot): Relation = when {
        base.mediaIdHash == null || after.mediaIdHash == null -> Relation.ABSENT
        base.mediaIdHash == after.mediaIdHash -> Relation.EQUAL
        else -> Relation.DIFFERENT
    }

    private fun titleHashOf(snapshot: TrackSnapshot): String? =
        snapshot.textHash?.substringBefore(':')

    private fun artistHashOf(snapshot: TrackSnapshot): String? =
        snapshot.textHash?.substringAfter(':', "")?.ifEmpty { null }

    /**
     * Relazione del testo: titolo obbligatorio; artista presente da entrambe
     * le parti deve coincidere; artista da una parte sola richiede titolo e
     * durata coerenti; durate entrambe note con scarto oltre max(2 s, 1%) =
     * DURDIFF (versioni diverse non provate uguali).
     */
    private fun textRelation(base: TrackSnapshot, after: TrackSnapshot): Relation {
        val baseTitle = titleHashOf(base) ?: return Relation.ABSENT
        val afterTitle = titleHashOf(after) ?: return Relation.ABSENT
        if (baseTitle != afterTitle) return Relation.DIFFERENT
        val baseArtist = artistHashOf(base)
        val afterArtist = artistHashOf(after)
        if (baseArtist != null && afterArtist != null && baseArtist != afterArtist) {
            return Relation.DIFFERENT
        }
        val baseDuration = base.durationMs
        val afterDuration = after.durationMs
        if (baseDuration != null && afterDuration != null) {
            val tolerance = maxOf(2_000L, maxOf(baseDuration, afterDuration) / 100)
            if (abs(baseDuration - afterDuration) > tolerance) return Relation.DURDIFF
            return Relation.EQUAL
        }
        // Titolo uguale e artista coerente o assente da una parte: senza
        // entrambe le durate, con l'artista da una parte sola non basta.
        return if (baseArtist != null && afterArtist != null) Relation.EQUAL else Relation.INCOMPLETE
    }

    /** Fascia dello scarto: 1 ≤10 s, 2 ≤30 s, 3 ≤2 min, 4 ≤10 min, 5 ≤60 min, 6 oltre; 0 = ignoto. */
    fun bucket(deltaMs: Long?): Long {
        val delta = deltaMs?.let { abs(it) } ?: return 0L
        return when {
            delta <= 10_000L -> 1L
            delta <= 30_000L -> 2L
            delta <= 120_000L -> 3L
            delta <= 600_000L -> 4L
            delta <= 3_600_000L -> 5L
            else -> 6L
        }
    }

    /**
     * Valuta l'osservazione dopo un tentativo comandato riuscito.
     * [baseline] null = nessun confronto (NUNK_NOBASE, conclusivo).
     * [after] null o STOPPED/ERROR/NONE = nessun brano dopo (UNK_NOAFTER);
     * PAUSED dopo è accettabile. [otherAppPlaying] = suona un'altra app
     * (OTHER_APP, se l'app scelta non sta suonando). [windowMs] = finestra
     * tentativo + osservazione (dall'inizio del tentativo all'istantanea
     * dopo). [finalStage] false = stadio 1: conclusivi solo stesso brano
     * coerente/indietro/avanti (e NUNK_NOBASE); DIFF, RESTART, sconosciuti e
     * incompleti aspettano lo stadio 2. I testi sono «osservato», mai un'accusa.
     */
    fun evaluate(
        baseline: TrackBaseline?,
        after: TrackSnapshot?,
        otherAppPlaying: Boolean,
        windowMs: Long,
        finalStage: Boolean,
    ): TrackVerdict {
        if (baseline == null) return TrackVerdict("NUNK_NOBASE", 0L, conclusive = true)
        val prefix = if (baseline.source == TrackBaselineSource.PRE) "P" else "L"
        fun verdict(outcome: String, bucketMs: Long? = null, conclusive: Boolean = finalStage) =
            TrackVerdict(prefix + outcome, bucket(bucketMs), conclusive)

        val base = baseline.snapshot
        if (base.ambiguous || after?.ambiguous == true) return verdict("UNK_AMBIG")
        if (otherAppPlaying && after?.state != STATE_PLAYING) return verdict("OTHER_APP")
        if (after == null || after.pkg != base.pkg ||
            (after.state != STATE_PLAYING && after.state != STATE_PAUSED)
        ) {
            return verdict("UNK_NOAFTER")
        }
        // Sale cambiato (controller ricreato): hash non confrontabili.
        if (after.saltEpoch != base.saltEpoch) return verdict("UNK_NOIDENT")

        val id = idRelation(base, after)
        val text = textRelation(base, after)
        val deltaMs = if (base.positionMs != null && after.positionMs != null) {
            after.positionMs - base.positionMs
        } else {
            null
        }

        // Identità incrociata id/testo.
        val sameKind: String? = when {
            id == Relation.EQUAL && text == Relation.DIFFERENT -> return verdict("ID_REUSED")
            id == Relation.DIFFERENT && text == Relation.EQUAL ->
                // Stesso brano dal testo, id cambiato: conclusivo allo stadio 1
                // solo con posizione coerente/indietro/avanti, non ripartito.
                return verdict(
                    "ID_UNSTABLE", deltaMs,
                    conclusive = finalStage || positionConclusive(baseline, base, after, windowMs),
                )
            id == Relation.DIFFERENT && text == Relation.DURDIFF -> return verdict("UNK_DURDIFF")
            id == Relation.DIFFERENT && text == Relation.INCOMPLETE -> return verdict("UNK_NOIDENT")
            id == Relation.ABSENT && text == Relation.DURDIFF -> return verdict("UNK_DURDIFF")
            id == Relation.ABSENT &&
                (text == Relation.INCOMPLETE || text == Relation.ABSENT) -> return verdict("UNK_NOIDENT")
            id == Relation.DIFFERENT && text == Relation.DIFFERENT -> null // DIFF_ID sotto
            id == Relation.DIFFERENT && text == Relation.ABSENT -> null // solo id: DIFF_ID sotto
            id == Relation.ABSENT && text == Relation.DIFFERENT -> null // DIFF_TX sotto
            id == Relation.EQUAL -> "ID"
            text == Relation.EQUAL -> "TX"
            else -> return verdict("UNK_NOIDENT")
        }
        if (sameKind == null) {
            // Altro brano: se il confronto era quasi finito, fine naturale.
            val residualMs = if (base.durationMs != null && base.positionMs != null) {
                base.durationMs - base.positionMs
            } else {
                null
            }
            if (residualMs != null && residualMs <= windowMs + 15_000L) {
                return verdict("NEXT_ENDED")
            }
            return verdict(if (id == Relation.DIFFERENT) "DIFF_ID" else "DIFF_TX")
        }

        // Stesso brano: posizione.
        val live = base.durationMs == null && after.durationMs == null &&
            (base.positionMs == null || after.positionMs == null ||
                base.positionMs > LIVE_POSITION_MS || after.positionMs > LIVE_POSITION_MS)
        if (live) return verdict("SAME_${sameKind}_LIVE", conclusive = true)
        if (deltaMs == null || base.positionMs == null || after.positionMs == null) {
            return verdict("SAME_${sameKind}_UNKPOS")
        }
        if (baseline.coarse) {
            // LAST-play: solo ripartenza o indietro grossolani, mai SAME_POS.
            return when {
                after.positionMs <= 10_000L && base.positionMs >= 120_000L ->
                    verdict("SAME_${sameKind}_RST", base.positionMs - after.positionMs)
                deltaMs < -120_000L -> verdict("SAME_${sameKind}_BACK", deltaMs, conclusive = true)
                else -> verdict("SAME_${sameKind}_UNKPOS")
            }
        }
        // Confronto pieno (PRE o LAST in pausa).
        val residualMs = if (base.durationMs != null) base.durationMs - base.positionMs else null
        return when {
            // Repeat-one: confronto quasi finito e dopo di nuovo vicino
            // all'inizio entro la finestra: posizione coerente, non ripartenza.
            residualMs != null && residualMs <= windowMs + 15_000L &&
                after.positionMs <= windowMs + 15_000L && deltaMs < -10_000L ->
                verdict("SAME_${sameKind}_POS", deltaMs, conclusive = true)
            after.positionMs <= 10_000L && base.positionMs >= 60_000L && deltaMs <= -50_000L ->
                verdict("SAME_${sameKind}_RST", base.positionMs - after.positionMs)
            deltaMs < -10_000L -> verdict("SAME_${sameKind}_BACK", deltaMs, conclusive = true)
            deltaMs > windowMs + 40_000L -> verdict("SAME_${sameKind}_FWD", deltaMs, conclusive = true)
            else -> verdict("SAME_${sameKind}_POS", deltaMs, conclusive = true)
        }
    }

    /**
     * Allo stadio 1 la posizione dello stesso brano è conclusiva se coerente,
     * indietro o avanti; ripartenza (RST) e posizione ignota aspettano lo
     * stadio 2 (l'app può ancora cercare il punto di ripresa).
     */
    private fun positionConclusive(
        baseline: TrackBaseline,
        base: TrackSnapshot,
        after: TrackSnapshot,
        windowMs: Long,
    ): Boolean {
        val basePos = base.positionMs ?: return false
        val afterPos = after.positionMs ?: return false
        val deltaMs = afterPos - basePos
        if (baseline.coarse) return deltaMs < -120_000L
        val residualMs = base.durationMs?.let { it - basePos }
        val repeatOne = residualMs != null && residualMs <= windowMs + 15_000L &&
            afterPos <= windowMs + 15_000L && deltaMs < -10_000L
        val restart = afterPos <= 10_000L && basePos >= 60_000L && deltaMs <= -50_000L
        return repeatOne || !restart
    }
}

package com.alwaysmu.app

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** Tipi di evento del registro «Ultimi comandi» (Piano N° 7), con il codice salvato. */
enum class LogType(val code: String) {
    SERVICE_ON("ON"), SERVICE_OFF("OFF"), OUTPUT_ON("OUT+"), OUTPUT_DUP("DUP"), OUTPUT_OFF("OUT-"), NOISY("NOISY"),
    GRACE("GRACE"), CALL("CALL"), CALL_END("CALL-"), SNOOZE("SNOOZE"), RESUME("RESUME"),
    ATTEMPT("TRY"), COMMAND("CMD"), RESULT("RES"), FIRST_NOTE("NOTE"), CLEARED("CLR"), BROWSER("BRW"),
    HOLD("HOLD"), ASK("ASK"), QUIET("QUIET"), SESSION_ERROR("ERR"), SPOTIFY("SPOT"), LAUNCH("LNCH"),
    TRACK("TRK"), HOME("HOME"), VOLUME("VOL"), LEARN("LRN"), SESSION_STATE("SES");

    companion object {
        fun fromCode(c: String): LogType? = entries.firstOrNull { it.code == c }
    }
}

/**
 * Un evento del registro. [pkg] è un nome di pacchetto, [detail] un codice chiuso (OutputKind,
 * metodo, esito…), [value] ms o minuti; mai indirizzi dei dispositivi. L'unico testo libero è
 * [name], il nome del dispositivo (Piano N° 7 alla lettera: «connessione/scollegamento uscita,
 * tipo e nome») o, per SPOT, il titolo del brano di Spotify (Piano N° 27, scelta di Lorenzo:
 * stessa eccezione del nome del dispositivo), solo per OUT+, OUT-, LRN e SPOT ([EventLog.NAMED]):
 * ripulito come nei profili ([DeviceProfiles.sanitizeName], al massimo 40 caratteri), vuoto se non c'è. Il registro sta nel
 * file diag, escluso da backup e trasferimento.
 * - OUT+/DUP/OUT-: detail = OutputKind, name per OUT+ e OUT-; GRACE: value = ms; SNOOZE: detail M15|M60|RECONNECT|AUTO, value = minuti;
 * - TRY: pkg, detail = ordine ([MethodRanker.codes], SNRBKL nella completa e SRBKL nella standard), value 1 se esplorazione; CMD: pkg, detail S|N|R|B|K|L|PP|Q|U|P (P = playlist scelta, Piano N° 13, mai l'URI; N = Play dalla notifica, Piano N° 12, solo completa con opt-in; Q = ricerca vuota play-from-search, Piano N° 13; U = apertura della pagina scelta, Piano N° 33, mai indirizzo o host); mai titolo o icona della notifica;
 * - NOTE: pkg = app selezionata, detail CMD|SELF|LATE|OTHER|UNKNOWN, value = ms dalla connessione, mostrati in ms;
 * - BRW: pkg, detail = [BrowserResume.logDetail] (esito e tipo di servizio, mai la classe), value = ms;
 * - RES: pkg, detail = [AttemptResult], value = durata ms.
 * - HOLD: detail = [StartReason] arrivato BOOT|UPDATE, value = ms dell'attesa del solo motivo arrivato (Piano N° 37).
 * - ASK: detail = SHOWN|YES|NO|TIMEOUT|NONOTIF («chiedi alla connessione», Piano N° 25); TIMEOUT solo
 *   nelle righe vecchie, non più scritto (voce 25, scadenza tolta); mai il nome del dispositivo.
 * - QUIET: detail = START|END (fasce di silenzio, Piano N° 16), solo ai cambi di stato osservati
 *   dal controllo: il primo controllo di un'istanza inizializza lo stato senza riga.
 * - ERR: pkg = app scelta in STATE_ERROR, detail = MSG|NONE (c'era un messaggio o no, Piano
 *   N° 41), value = 0 (le righe salvate prima hanno 180000: si leggono e il valore si ignora); mai il messaggio, che sta solo nello stato live in memoria.
 * - SPOT: pkg = Spotify, detail = PLAY|PAUSE dal suo broadcast (solo standard, Piano N° 27),
 *   ai cambi di stato o di brano e al massimo una riga ogni 30 s; name = titolo (al massimo 40
 *   caratteri, riga NAME), mai in detail o pkg, mai artista o album.
 * - LNCH: P_FAILED|P_BLOCKED|P_NOAPP = playlist non aperta (Piano N° 13: invio fallito, nessun
 *   privilegio di apertura, l'app scelta non gestisce l'indirizzo), mai l'URI;
 * - LNCH: pkg = app da aprire, detail = PI|DIRECT (invio accettato, Piano N° 23: PendingIntent
 *   con opt-in BAL o avvio diretto, anche come riserva da Android 14 dopo un PendingIntent
 *   fallito; non vuol dire app aperta) con value = API Android, oppure
 *   SHOWN|TAP|DISMISS|TIMEOUT|NONOTIF (avviso di ripartenza, Piano N° 39) con value = ms di
 *   presentazione per TAP e TIMEOUT; mai etichette dell'app né dispositivi.
 * - TRK: pkg = app seguita, detail = prefisso P (confronto col brano prima del tentativo),
 *   L (ultimo brano visto) o N (nessun confronto) + esito di [TrackCheck.DETAILS]
 *   (diagnostica di ripresa, Piano N° 22, solo completa con accesso alle notifiche, una riga
 *   per tentativo riuscito o per la prima ripresa da sola dopo la connessione), value = posizione di ripresa in ms (< 7 = nessuna;
 *   le vecchie righe avevano una fascia 0-6). Mai titolo, artista, mediaId o hash:
 *   solo pacchetto, codice e posizione.
 * - VOL: volume alla disconnessione (Piano N° 30), detail = RESTORE|LEARN|
 *   KEPT|SKIP_SAME|SKIP_CALL|SKIP_OUTPUT|SKIP_STALE|FAILED (SKIP_USER e
 *   SKIP_RAISE solo righe vecchie), value =
 *   indice ripristinato o percentuale imparata (0 per gli skip); al massimo
 *   una riga per scollegamento con modo diverso da «lascia», mai nome o
 *   indirizzo del dispositivo. Oppure ri-sincronizzazione del volume
 *   alla connessione (Piano N° 43), detail = NUDGE (completata)
 *   o NUDGE_FAILED (passo o ripristino rifiutati), value = indice
 *   target; al massimo una riga per connessione, gli skip non si
 *   registrano, mai nome o indirizzo del dispositivo.
 * - HOME: pkg = app aperta, detail = SENT_L|SENT_Q|SENT_TAP|SENT_U (richiesta Home accettata,
 *   Piano N° 40: non vuol dire Home mostrata) oppure SKIP_SCREEN|SKIP_LOCKED|SKIP_CALL|
 *   SKIP_QUIET|SKIP_SNOOZE|SKIP_CHANGED|SKIP_NOT_PLAYING|SKIP_STALE|SKIP_COOLDOWN|FAILED,
 *   value = ms dall'apertura all'invio o alla decisione di non inviare. Al massimo una riga
 *   per tentativo riuscito, solo con opt-in acceso e candidato armato; mai etichette o
 *   dispositivi, e il testo formattato non mostra nemmeno l'etichetta dell'app.
 * - LRN: apprendimento automatico (Piano N° 24), detail = OPEN_FIRST («apri prima l'app» segnato
 *   nel profilo del dispositivo attivo perché l'audio usciva come una chiamata), pkg = app
 *   avviata, value = codice del tipo di dispositivo ([DeviceKind.code]), name = nome del
 *   dispositivo se c'è; mai l'indirizzo.
 * - SES: pkg = app seguita (versione completa con accesso alle notifiche), value = PlaybackState.STATE_* osservato, detail vuoto;
 *   una riga per cambio di stato, anche durante un tentativo, mai per ERROR (c'è ERR, Piano N° 41) ([SessionStateLog]); mai titolo, artista o messaggio.
 * [atMs] è l'ora reale (solo per mostrarla); le durate vengono da elapsedRealtime.
 */
data class LogEvent(
    val atMs: Long,
    val type: LogType,
    val pkg: String = "",
    val detail: String = "",
    val value: Long = 0L,
    /** Nome del dispositivo (OUT+, OUT-, LRN) o titolo del brano (SPOT), vuoto se non c'è. */
    val name: String = "",
) {
    /**
     * Pacchetto non valido, dettaglio fuori dai codici ammessi o valore fuori misura → vuoti / 0;
     * nome ripulito come nei profili, e tolto per i tipi che non lo prevedono.
     */
    fun sanitized(): LogEvent = copy(
        pkg = if (pkg.isEmpty() || MethodStatsCodec.isValidPackage(pkg)) pkg else "",
        detail = if (EventLog.isValidDetail(detail)) detail else "",
        value = if (value in 0..EventLog.MAX_VALUE) value else 0L,
        name = if (type in EventLog.NAMED) DeviceProfiles.sanitizeName(name) else "",
    )
}

/**
 * Registro nelle preferenze, a righe (niente org.json): `AMLOG1`, poi `atMs|codice|pkg|detail|value`.
 * Righe non valide si scartano da sole; al massimo [MAX_EVENTS] (gli ultimi).
 *
 * Nome del dispositivo (Piano N° 7): in una riga a parte subito dopo quella dell'evento,
 * `atMs|NAME|nome`, con il nome codificato da [encodeName] (`%`, `|` e caratteri di controllo
 * come `%XX`, così nessun separatore né a capo). Intestazione e righe degli eventi restano
 * quelle di prima: una versione vecchia scarta la riga NAME (3 campi, codice sconosciuto) e
 * mostra l'evento col solo tipo, come prima; le righe salvate prima si leggono senza nome.
 * Una riga NAME vale solo subito dopo un evento con nome ([NAMED]) con lo stesso orario.
 */
object EventLog {
    const val HEADER = "AMLOG1"
    const val MAX_EVENTS = 200
    /** Riga evento più lunga: «\n», orario (13), «|», codice (6), «|», pacchetto (100), «|», dettaglio (16), «|», valore (11). */
    const val MAX_EVENT_LINE_CHARS = 151
    /** Riga NAME più lunga: «\n», orario (13), «|NAME|» (6), nome di 40 caratteri codificati in 6 ciascuno. */
    const val MAX_NAME_LINE_CHARS = 260
    /** Intestazione (6) e 200 eventi, ciascuno calcolato come se avesse il nome: 82 206, sovrastima sicura (il massimo reale, con i nomi solo su OUT+, OUT- e LRN, è più basso). */
    const val MAX_RAW_CHARS = 6 + MAX_EVENTS * (MAX_EVENT_LINE_CHARS + MAX_NAME_LINE_CHARS)
    const val MAX_VALUE = 10_000_000_000L
    /** 01/01/2100: oltre è un orologio sbagliato o un dato corrotto. */
    const val MAX_AT_MS = 4_102_444_800_000L
    private val DETAIL = Regex("^[A-Z0-9_]{0,16}$")
    const val NAME_CODE = "NAME"

    /** Tipi con la riga NAME: nome del dispositivo, o titolo del brano per SPOT (Piano N° 27). */
    val NAMED = setOf(LogType.OUTPUT_ON, LogType.OUTPUT_OFF, LogType.LEARN, LogType.SPOTIFY)

    fun isValidDetail(d: String): Boolean = DETAIL.matches(d)

    /** `%`, `|` e caratteri di controllo (a capo compresi) come `%XX` o `%uXXXX`; il resto com'è. */
    fun encodeName(name: String): String {
        val sb = StringBuilder(name.length)
        for (c in name) {
            when {
                c == '%' || c == '|' || c.isISOControl() || c == '\u2028' || c == '\u2029' ->
                    if (c.code < 0x100) sb.append('%').append("%02X".format(c.code))
                    else sb.append("%u").append("%04X".format(c.code))
                else -> sb.append(c)
            }
        }
        return sb.toString()
    }

    /** Inverso di [encodeName]; sequenza non valida → null. Il risultato si ripulisce dopo. */
    fun decodeName(raw: String): String? {
        val sb = StringBuilder(raw.length)
        var i = 0
        while (i < raw.length) {
            val c = raw[i]
            if (c == '|') return null
            if (c != '%') {
                sb.append(c)
                i++
                continue
            }
            val wide = i + 1 < raw.length && raw[i + 1] == 'u'
            val len = if (wide) 4 else 2
            val start = i + if (wide) 2 else 1
            if (start + len > raw.length) return null
            val code = raw.substring(start, start + len).toIntOrNull(16) ?: return null
            sb.append(code.toChar())
            i = start + len
        }
        return sb.toString()
    }

    fun parse(raw: String?): List<LogEvent> {
        if (raw.isNullOrEmpty() || raw.length > MAX_RAW_CHARS) return emptyList()
        val lines = raw.split('\n')
        if (lines.first() != HEADER) return emptyList()
        val out = ArrayList<LogEvent>()
        // Riga NAME valida solo subito dopo l'evento con nome a cui appartiene.
        var lastWasNamed = false
        for (line in lines.drop(1)) {
            val nameLine = parseNameLine(line)
            if (nameLine != null) {
                val prev = out.lastOrNull()
                if (lastWasNamed && prev != null && prev.atMs == nameLine.first && prev.name.isEmpty()) {
                    out[out.size - 1] = prev.copy(name = nameLine.second)
                }
                lastWasNamed = false
                continue
            }
            val e = parseLine(line)
            if (e != null) out += e
            lastWasNamed = e != null && e.type in NAMED
        }
        return out.takeLast(MAX_EVENTS)
    }

    /** `atMs|NAME|nome` → orario e nome ripulito; null se non è una riga NAME valida o il nome è vuoto. */
    private fun parseNameLine(line: String): Pair<Long, String>? {
        val f = line.split('|')
        if (f.size != 3 || f[1] != NAME_CODE) return null
        val at = f[0].toLongOrNull()?.takeIf { it in 0..MAX_AT_MS } ?: return null
        val name = decodeName(f[2])?.let(DeviceProfiles::sanitizeName)?.takeIf { it.isNotEmpty() } ?: return null
        return at to name
    }

    private fun parseLine(line: String): LogEvent? {
        val f = line.split('|')
        if (f.size != 5) return null
        val at = f[0].toLongOrNull()?.takeIf { it in 0..MAX_AT_MS } ?: return null
        val type = LogType.fromCode(f[1]) ?: return null
        val pkg = f[2].takeIf { it.isEmpty() || MethodStatsCodec.isValidPackage(it) } ?: return null
        val detail = f[3].takeIf(::isValidDetail) ?: return null
        val value = f[4].toLongOrNull()?.takeIf { it in 0..MAX_VALUE } ?: return null
        return LogEvent(at, type, pkg, detail, value)
    }

    /**
     * Intestazione e ultimi [MAX_EVENTS] eventi ripuliti, sempre entro [MAX_RAW_CHARS]
     * (altrimenti [parse] scarterebbe tutto): se i nomi lo fanno superare si tolgono i più vecchi.
     */
    fun write(events: List<LogEvent>): String {
        var kept = events.takeLast(MAX_EVENTS)
        var text = writeAll(kept)
        while (text.length > MAX_RAW_CHARS && kept.isNotEmpty()) {
            kept = kept.drop(1)
            text = writeAll(kept)
        }
        return text
    }

    private fun writeAll(events: List<LogEvent>): String {
        val sb = StringBuilder(HEADER)
        for (e in events) {
            val s = e.sanitized()
            val at = s.atMs.coerceIn(0L, MAX_AT_MS)
            sb.append('\n').append(at).append('|').append(s.type.code).append('|')
                .append(s.pkg).append('|').append(s.detail).append('|').append(s.value)
            if (s.name.isNotEmpty()) sb.append('\n').append(at).append('|').append(NAME_CODE).append('|').append(encodeName(s.name))
        }
        return sb.toString()
    }

    /**
     * Salvati + nuovi, ultimi [MAX_EVENTS]. Nessun filtro per orario: gli eventi di prima di un
     * azzeramento li scarta [EventLogBuffer] con la generazione ([DiagGeneration]).
     */
    fun merge(saved: List<LogEvent>, pending: List<LogEvent>): List<LogEvent> = (saved + pending).takeLast(MAX_EVENTS)
}

/**
 * Generazione della diagnostica: «Azzera metodi ricordati e registro» la incrementa. Così
 * l'azzeramento non dipende dall'orologio (che può tornare indietro).
 */
object DiagGeneration {
    /** Gli eventi in memoria accumulati con [startGen] vanno scritti solo se non c'è stato un azzeramento. */
    fun keepPending(startGen: Int, nowGen: Int): Boolean = startGen == nowGen

    /** Un tentativo iniziato con [attemptGen] aggiorna i metodi solo se non c'è stato un azzeramento. */
    fun mayLearn(attemptGen: Int, nowGen: Int): Boolean = attemptGen == nowGen
}

/**
 * Eventi in memoria nel servizio, scritti sul disco solo a fine tentativo o dopo un evento.
 * Ricorda la generazione con cui ha iniziato ad accumulare: dopo un azzeramento i vecchi si scartano.
 */
class EventLogBuffer {
    private val pending = ArrayDeque<LogEvent>()
    private var startGen = 0

    /** true se ci sono eventi da scrivere. */
    val dirty: Boolean get() = pending.isNotEmpty()

    fun add(e: LogEvent, gen: Int = 0) {
        if (dirty && !DiagGeneration.keepPending(startGen, gen)) pending.clear()
        if (!dirty) startGen = gen
        pending.addLast(e.sanitized())
        while (pending.size > EventLog.MAX_EVENTS) pending.removeFirst()
    }

    /** Eventi da scrivere (vuoto se nel frattempo c'è stato un azzeramento); il buffer si svuota. */
    fun drain(gen: Int = 0): List<LogEvent> {
        val out = if (DiagGeneration.keepPending(startGen, gen)) pending.toList() else emptyList()
        pending.clear()
        return out
    }
}

/** Millisecondi dalla connessione alla prima nota (una volta per connessione, entro 10 min). */
object FirstNote {
    const val MAX_MS = 10 * 60_000L

    fun elapsedIfDue(connectedAtMs: Long, nowMs: Long, awaiting: Boolean): Long? {
        if (!awaiting || connectedAtMs <= 0L || nowMs < connectedAtMs) return null
        val elapsed = nowMs - connectedAtMs
        return if (elapsed > MAX_MS) null else elapsed
    }

    /**
     * Chi ha fatto partire la prima nota: AlwaysMu (CMD) se nel tentativo c'è stato un comando o se
     * segue un tentativo con un comando finito in caricamento; altrimenti è partita da sola (SELF).
     */
    fun who(commandInAttempt: Boolean, afterStillStarting: Boolean): String =
        if (commandInAttempt || afterStillStarting) "CMD" else "SELF"
}

/** Testi italiani delle righe del registro (logica pura, testata). */
object EventLogFormat {
    private val TIME = DateTimeFormatter.ofPattern("HH:mm:ss.SSS")
    private val DATE = DateTimeFormatter.ofPattern("dd/MM/yyyy")

    /** «850 ms», «3,2 s», oltre il minuto come [Prefs.formatInterval]. */
    fun duration(ms: Long): String {
        val v = ms.coerceAtLeast(0L)
        if (v < 1_000L) return "$v ms"
        if (v < 60_000L) {
            val tenths = (v + 50) / 100
            return "${tenths / 10},${tenths % 10} s"
        }
        return Prefs.formatInterval((v / 1000).coerceAtMost(Int.MAX_VALUE.toLong()).toInt())
    }

    /** Millisecondi esatti (Piano N° 7: ms dalla connessione alla prima nota). */
    fun millis(ms: Long): String = "${ms.coerceAtLeast(0L)} ms"

    /** Secondi interi arrotondati per eccesso, come nello stato: «12 s», «30 s», «1 h»; mai vuoto. */
    fun wholeSeconds(ms: Long): String {
        val v = ms.coerceAtLeast(0L)
        val sec = (v / 1000 + if (v % 1000 > 0) 1 else 0).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        return if (sec == 0) "0 s" else Prefs.formatInterval(sec)
    }

    /** «HH:mm:ss.SSS  testo», con «— dd/MM/yyyy —» prima del primo evento e a ogni cambio di giorno. */
    fun lines(events: List<LogEvent>, zone: ZoneId): List<String> {
        val out = mutableListOf<String>()
        var day: LocalDate? = null
        for (e in events) {
            val t = Instant.ofEpochMilli(e.atMs).atZone(zone)
            if (t.toLocalDate() != day) {
                day = t.toLocalDate()
                out += "— ${t.format(DATE)} —"
            }
            out += "${t.format(TIME)}  ${text(e)}"
        }
        return out
    }

    fun text(e: LogEvent): String = when (e.type) {
        LogType.SERVICE_ON -> "Controllo avviato"
        LogType.SERVICE_OFF -> "Controllo fermato"
        LogType.OUTPUT_ON -> "Collegato: ${output(e.detail)}${named(e)}"
        LogType.OUTPUT_DUP -> "Collegamento doppio ignorato: ${output(e.detail)}"
        LogType.OUTPUT_OFF -> "Scollegato: ${output(e.detail)}${named(e)}"
        LogType.NOISY -> "Android: l'audio passa all'altoparlante"
        LogType.GRACE ->
            if (e.value == 0L) "Nessuna attesa dopo la connessione"
            else "Attesa dopo la connessione: ${duration(e.value)}"
        LogType.CALL -> "Chiamata: niente avvii"
        LogType.CALL_END -> "Chiamata terminata"
        LogType.SNOOZE -> when (e.detail) {
            "M15", "M60" -> "Pausa dalla notifica: ${minutes(e.value)}"
            "RECONNECT" -> "Pausa fino alla connessione"
            "AUTO" -> "Pausa tua riconosciuta: non riavvio per ${minutes(e.value)}"
            else -> "Pausa"
        }
        LogType.RESUME -> "Pausa tolta"
        LogType.ATTEMPT -> {
            val order = e.detail.mapNotNull { StartMethod.fromCode(it)?.let(::method) }
            val ordine = if (order.isEmpty()) "" else " (ordine: ${order.joinToString(" → ")})"
            val explore = if (e.value == 1L) " – prova dell'ordine standard" else ""
            "Musica ferma: tentativo con ${app(e.pkg)}$ordine$explore"
        }
        LogType.COMMAND -> {
            val how = when (e.detail) {
                "PP" -> "PLAY_PAUSE di riserva"
                "Q" -> "ricerca vuota (play-from-search)"
                "U" -> "apertura della pagina scelta"
                "P" -> "apertura della playlist scelta"
                else -> e.detail.singleOrNull()?.let(StartMethod::fromCode)?.let(::method) ?: "comando"
            }
            "Comando a ${app(e.pkg)}: $how"
        }
        LogType.RESULT -> {
            val d = duration(e.value)
            when (e.detail) {
                AttemptResult.PLAYING.name -> "Esito: musica partita ($d)"
                AttemptResult.NO_MUSIC.name -> "Esito: nessuna musica ($d)"
                AttemptResult.STILL_STARTING.name -> "Esito: ancora in caricamento ($d)"
                AttemptResult.CANCELLED.name -> "Tentativo annullato ($d)"
                else -> "Esito: ${e.detail} ($d)"
            }
        }
        LogType.FIRST_NOTE -> {
            val who = when (e.detail) {
                "CMD" -> "dopo un comando di AlwaysMu"
                "LATE" -> "rilevata oltre la finestra iniziale"
                "OTHER" -> "rilevata da un'altra app"
                "UNKNOWN" -> "app non identificata"
                else -> "partita da sola: autoradio o app"
            }
            "Prima nota ${millis(e.value)} dopo la connessione ($who)"
        }
        LogType.CLEARED -> "Registro e metodi azzerati"
        LogType.BROWSER -> {
            val parsed = BrowserResume.parseDetail(e.detail)
            if (parsed == null) "Ripresa senza aprire l'app"
            else "Ripresa senza aprire ${app(e.pkg)}: ${browserOutcome(parsed.first)} " +
                "(${browserKind(parsed.second)}, ${duration(e.value)})"
        }
        LogType.ASK -> when (e.detail) {
            "SHOWN" -> "Chiesto se avviare la musica alla connessione"
            "YES" -> "Risposta alla domanda: avvia la musica"
            "NO" -> "Risposta alla domanda: non ora"
            "OPEN" -> "Risposta alla domanda: apri l'app, AlwaysMu non avvia la musica"
            // Solo righe vecchie: la scadenza della domanda non esiste più (voce 25), non si scrive.
            "TIMEOUT" -> "Nessuna risposta alla domanda: musica non avviata"
            "NONOTIF" -> "Notifiche disattivate: domanda non mostrata, musica non avviata"
            else -> "Domanda alla connessione"
        }
        LogType.QUIET -> when (e.detail) {
            "START" -> "Fascia di silenzio: inizio, non avvio la musica"
            "END" -> "Fascia di silenzio: fine, riprendo i controlli"
            else -> "Fascia di silenzio"
        }
        LogType.SESSION_ERROR -> {
            val msg = if (e.detail == "MSG") " (messaggio nello stato)" else ""
            "Errore segnalato da ${app(e.pkg)}$msg"
        }
        LogType.SPOTIFY -> when (e.detail) {
            "PLAY" -> "Spotify (broadcast): in riproduzione${spotifyTitle(e)}"
            "PAUSE" -> "Spotify (broadcast): in pausa${spotifyTitle(e)}"
            else -> "Spotify (broadcast)"
        }
        LogType.LAUNCH -> when (e.detail) {
            "PI" -> "Apertura dell'app: invio con PendingIntent (Android API ${e.value})"
            "DIRECT" -> "Apertura dell'app: avvio diretto (Android API ${e.value})"
            "SHOWN" -> "Avviso di ripartenza mostrato: tocco per riprovare l'apertura"
            "TAP" -> "Avviso di ripartenza toccato dopo ${duration(e.value)}: riprovo"
            "DISMISS" -> "Avviso di ripartenza chiuso senza tocco"
            "TIMEOUT" -> "Avviso di ripartenza scaduto dopo ${duration(e.value)}"
            "NONOTIF" -> "Notifiche disattivate: avviso di ripartenza non mostrato"
            "P_FAILED" -> "Apertura della playlist non riuscita"
            "P_BLOCKED" -> "Playlist non aperta: AlwaysMu non può aprire l'app da qui"
            "P_NOAPP" -> "Playlist non aperta: l'app scelta non apre questo indirizzo"
            else -> "Apertura dell'app"
        }
        LogType.TRACK -> trackText(e)
        LogType.HOME -> homeText(e)
        LogType.VOLUME -> volumeText(e)
        LogType.LEARN -> when (e.detail) {
            "OPEN_FIRST" ->
                if (e.name.isEmpty()) "Imparato: apro prima l'app su questo dispositivo (audio come una chiamata)"
                else "Imparato: apro prima l'app su ${e.name}, l'audio usciva come una chiamata"
            else -> "Imparato"
        }
        LogType.HOLD -> when (e.detail) {
            StartReason.BOOT.name -> "Telefono acceso: nessun avvio per ${wholeSeconds(e.value)}"
            StartReason.UPDATE.name -> "AlwaysMu aggiornato: nessun avvio per ${wholeSeconds(e.value)}"
            else -> "Attesa all'avvio"
        }
        LogType.SESSION_STATE -> "Stato della sessione di ${app(e.pkg)}: ${sessionState(e.value)}"
    }

    /**
     * Riga TRK (Piano N° 22): testo «osservato», mai un'accusa all'app.
     * Prefisso P = confronto col brano prima del tentativo, L = ultimo brano
     * visto, N = nessun confronto; esiti di [TrackCheck.DETAILS].
     */
    private fun trackText(e: LogEvent): String {
        val prefix = e.detail.firstOrNull()
        val outcome = e.detail.drop(1)
        val confronto = when (prefix) {
            'P' -> "rispetto a prima del tentativo"
            'L' -> "rispetto all'ultimo brano visto"
            else -> "senza brano di confronto"
        }
        val osservato = when (outcome) {
            "SAME_TX_POS" -> "stesso brano osservato, posizione coerente"
            "SAME_TX_RST" -> "stesso brano osservato, posizione vicino all'inizio"
            "SAME_TX_BACK" -> "stesso brano osservato, posizione indietro"
            "SAME_TX_FWD" -> "stesso brano osservato, posizione avanti"
            "SAME_TX_UNKPOS" -> "stesso brano osservato, posizione non confrontabile"
            "SAME_TX_LIVE" -> "stesso brano o flusso osservato, durata non nota"
            "DIFF_TX" -> "brano diverso osservato"
            "NEXT_ENDED" -> "altro brano osservato, fine naturale possibile"
            "OTHER_APP" -> "in riproduzione un'altra app osservata"
            "UNK_NOBASE" -> "nessun brano di confronto osservato"
            "UNK_NOAFTER" -> "nessun brano osservato dopo il tentativo"
            "UNK_NOIDENT" -> "identità del brano non confrontabile"
            "UNK_DURDIFF" -> "durate troppo diverse per confrontare il brano"
            "UNK_AMBIG" -> "più sessioni ambigue osservate"
            else -> return "Brano osservato (${app(e.pkg)})"
        }
        val ripreso = if (e.value >= TrackCheck.MIN_RESUME_MS && outcome.startsWith("SAME_TX_")) ", ripreso a ${clock(e.value)}" else ""
        val avviso = if (outcome in TrackCheck.WARNING_OUTCOMES) "Ripresa diversa · " else ""
        return "${avviso}Brano osservato (${app(e.pkg)}, $confronto): $osservato$ripreso"
    }

    /** Stato `PlaybackState.STATE_*` della riga SES (Piano N° 7): a parole, col nome Android tra parentesi come nella verifica dell'Excel. */
    private fun sessionState(v: Long): String = when (v) {
        0L -> "nessuno stato (NONE)"
        1L -> "ferma (STOPPED)"
        2L -> "in pausa (PAUSED)"
        3L -> "in riproduzione (PLAYING)"
        4L -> "avanti veloce (FAST_FORWARDING)"
        5L -> "indietro veloce (REWINDING)"
        6L -> "in caricamento (BUFFERING)"
        7L -> "errore (ERROR)"
        8L -> "in connessione (CONNECTING)"
        9L -> "verso il brano precedente (SKIPPING_TO_PREVIOUS)"
        10L -> "verso il brano successivo (SKIPPING_TO_NEXT)"
        11L -> "verso un brano della coda (SKIPPING_TO_QUEUE_ITEM)"
        else -> "stato $v"
    }

    /** Minuti totali e secondi (MM:SS, anche oltre l'ora) di [ms]. */
    private fun clock(ms: Long): String {
        val total = ms / 1_000
        return "${(total / 60).toString().padStart(2, '0')}:${(total % 60).toString().padStart(2, '0')}"
    }

    /**
     * Riga HOME (Piano N° 40): «Home richiesta» dice solo che l'invio è stato
     * accettato, non che la Home si sia mostrata; mai etichette o pacchetti
     * nel testo, solo il motivo chiuso.
     */
    private fun homeText(e: LogEvent): String {
        val d = duration(e.value)
        return when (e.detail) {
            "SENT_L", "SENT_Q", "SENT_TAP", "SENT_U" -> "Home richiesta dopo l'avvio ($d dall'apertura)"
            "SKIP_SCREEN" -> "Home non richiesta: schermo spento ($d dall'apertura)"
            "SKIP_LOCKED" -> "Home non richiesta: telefono bloccato ($d dall'apertura)"
            "SKIP_CALL" -> "Home non richiesta: chiamata o audio da chiamata ($d dall'apertura)"
            "SKIP_QUIET" -> "Home non richiesta: fascia di silenzio ($d dall'apertura)"
            "SKIP_SNOOZE" -> "Home non richiesta: pausa temporanea ($d dall'apertura)"
            "SKIP_CHANGED" -> "Home non richiesta: contesto cambiato ($d dall'apertura)"
            "SKIP_NOT_PLAYING" -> "Home non richiesta: musica non più in riproduzione ($d dall'apertura)"
            "SKIP_STALE" -> "Home non richiesta: troppo tardi ($d dall'apertura)"
            "SKIP_COOLDOWN" -> "Home non richiesta: richiesta recente ($d dall'apertura)"
            "FAILED" -> "Home non richiesta: invio rifiutato ($d dall'apertura)"
            else -> "Home non richiesta"
        }
    }

    /**
     * Riga VOL (Piani N° 30 e 43): solo esito chiuso e indice/percentuale,
     * mai nome o indirizzo del dispositivo.
     */
    private fun volumeText(e: LogEvent): String = when (e.detail) {
        "RESTORE" -> "Volume alla disconnessione: uscita precedente riportata al volume di prima (indice ${e.value})"
        "KEPT" -> "Volume alla disconnessione: l'uscita precedente ha già il suo volume, non toccato (indice ${e.value})"
        "SKIP_SAME" -> "Volume alla disconnessione: non salvato, è ancora il volume impostato da AlwaysMu"
        "LEARN" -> "Volume alla disconnessione: volume finale salvato come volume del dispositivo (${e.value}%)"
        "SKIP_USER" -> "Volume alla disconnessione: non toccato, volume cambiato da te"
        "SKIP_CALL" -> "Volume alla disconnessione: non toccato, chiamata o squillo"
        "SKIP_RAISE" -> "Volume alla disconnessione: non toccato, lo avrebbe alzato"
        "SKIP_OUTPUT" -> "Volume alla disconnessione: non toccato, uscita diversa da quella di ripiego"
        "SKIP_STALE" -> "Volume alla disconnessione: non toccato, dati non sufficienti"
        "FAILED" -> "Volume alla disconnessione: operazione rifiutata"
        "NUDGE" -> "Volume ri-sincronizzato alla connessione (indice ${e.value})"
        "CALL_STREAM" -> "Audio come una chiamata: volume della chiamata al ${e.value}%"
        "CALL_STREAM_FAILED" -> "Audio come una chiamata: volume della chiamata non impostato (${e.value}%)"
        "NUDGE_FAILED" -> "Ri-sincronizzazione del volume non riuscita (indice ${e.value})"
        else -> "Volume alla disconnessione"
    }

    private fun browserOutcome(o: BrowserOutcome): String = when (o) {
        BrowserOutcome.PLAY_SENT -> "comando inviato"
        BrowserOutcome.NO_PLAY_NEEDED -> "musica già in partenza"
        BrowserOutcome.REFUSED -> "rifiutata dall'app"
        BrowserOutcome.TIMEOUT -> "nessuna risposta"
        BrowserOutcome.LOST -> "collegamento perso"
        BrowserOutcome.ERROR -> "errore"
        BrowserOutcome.CANCELLED -> "annullata"
        BrowserOutcome.DROPPED -> "musica fermata alla chiusura del collegamento"
    }

    private fun browserKind(k: BrowserKind): String = when (k) {
        BrowserKind.CLASSIC -> "servizio classico"
        BrowserKind.CLASSIC_MEDIA3 -> "classico e Media3"
        BrowserKind.MEDIA3_LIBRARY -> "Media3 library"
        BrowserKind.MEDIA3_SESSION -> "Media3 session"
    }

    /** «AlwaysMu 1.0.5 (completa) · Android API 34 · ultimi 37 eventi». */
    fun header(versionName: String, flavor: String, sdkInt: Int, count: Int): String {
        val events = if (count == 1) "ultimo evento" else "ultimi $count eventi"
        return "AlwaysMu $versionName ($flavor) · Android API $sdkInt · $events"
    }

    private fun method(m: StartMethod): String = when (m) {
        StartMethod.SESSION -> "sessione"
        StartMethod.NOTIFICATION -> "Play dalla notifica"
        StartMethod.BROWSER -> "ripresa senza aprire l'app"
        StartMethod.APP_BUTTON -> "tasto all'app"
        StartMethod.SYSTEM_KEY -> "tasto di sistema"
        StartMethod.LAUNCH -> "apertura dell'app"
    }

    private fun output(kind: String): String = when (kind) {
        OutputKind.BLUETOOTH.name -> "Bluetooth"
        OutputKind.WIRED.name -> "cuffie a filo o USB"
        OutputKind.CAR.name -> "modalità auto"
        else -> "altra uscita"
    }

    /** « nome» dopo il tipo d'uscita, se il nome c'è (Piano N° 7). */
    private fun named(e: LogEvent): String = if (e.name.isEmpty()) "" else " ${e.name}"

    private fun spotifyTitle(e: LogEvent): String = if (e.name.isEmpty()) "" else " · ${e.name}"

    private fun minutes(m: Long): String = Prefs.formatInterval((m.coerceIn(0L, 24 * 60L) * 60).toInt())

    private fun app(pkg: String): String = MusicApp.labelFor(pkg) ?: pkg.ifEmpty { "app sconosciuta" }
}

/** Contenuto della schermata «Registro» (Piano N° 7), puro e testato. */
object EventLogScreen {
    /** Eventi da mostrare: nessuno con l'azzeramento in attesa (Piano N° 60), come la finestra di prima. */
    fun events(raw: String?, resetPending: Boolean): List<LogEvent> =
        if (resetPending) emptyList() else EventLog.parse(raw)

    /** Testo di Copia e Condividi (intestazione e righe); null a registro vuoto: niente pulsanti. */
    fun shareText(header: String, lines: List<String>): String? =
        if (lines.isEmpty()) null else header + "\n" + lines.joinToString("\n")

    /** Riga della data («— dd/MM/yyyy —» di [EventLogFormat.lines]): intestazione per TalkBack. */
    fun isDayLine(line: String): Boolean = line.startsWith("— ")
}

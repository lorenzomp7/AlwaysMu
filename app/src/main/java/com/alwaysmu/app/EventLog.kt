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
    TRACK("TRK"), HOME("HOME"), VOLUME("VOL"), LEARN("LRN");

    companion object {
        fun fromCode(c: String): LogType? = entries.firstOrNull { it.code == c }
    }
}

/**
 * Un evento del registro. Mai nomi o indirizzi dei dispositivi né testo libero: [pkg] è un nome di
 * pacchetto, [detail] un codice chiuso (OutputKind, metodo, esito…), [value] ms o minuti.
 * - OUT+/DUP/OUT-: detail = OutputKind; GRACE: value = ms; SNOOZE: detail M15|M60|RECONNECT|AUTO, value = minuti;
 * - TRY: pkg, detail = ordine ([MethodRanker.codes], SNRBKL nella completa e SRBKL nella standard), value 1 se esplorazione; CMD: pkg, detail S|N|R|B|K|L|PP|Q|U|P (P = playlist scelta, Piano N° 13, mai l'URI; N = Play dalla notifica, Piano N° 12, solo completa con opt-in; Q = ricerca vuota play-from-search, Piano N° 13; U = apertura della pagina scelta, Piano N° 33, mai indirizzo o host); mai titolo o icona della notifica;
 * - NOTE: pkg = app selezionata, detail CMD|SELF|LATE|OTHER|UNKNOWN, value = ms dalla connessione;
 * - BRW: pkg, detail = [BrowserResume.logDetail] (esito e tipo di servizio, mai la classe), value = ms;
 * - RES: pkg, detail = [AttemptResult], value = durata ms.
 * - HOLD: detail = [StartReason] arrivato BOOT|UPDATE, value = ms dell'attesa del solo motivo arrivato (Piano N° 37).
 * - ASK: detail = SHOWN|YES|NO|TIMEOUT|NONOTIF («chiedi alla connessione», Piano N° 25); mai il nome del dispositivo.
 * - QUIET: detail = START|END (fasce di silenzio, Piano N° 16), solo ai cambi di stato osservati
 *   dal controllo: il primo controllo di un'istanza inizializza lo stato senza riga.
 * - ERR: pkg = app scelta in STATE_ERROR, detail = MSG|NONE (c'era un messaggio o no, Piano
 *   N° 41), value = ms del blocco degli avvii; mai il messaggio, che sta solo nello stato live in memoria.
 * - SPOT: pkg = Spotify, detail = PLAY|PAUSE dal suo broadcast (solo standard, Piano N° 27),
 *   ai cambi di stato e al massimo una riga ogni 30 s; mai il titolo, solo nello stato live in memoria.
 * - LNCH: P_FAILED|P_BLOCKED|P_NOAPP = playlist non aperta (Piano N° 13: invio fallito, nessun
 *   privilegio di apertura, l'app scelta non gestisce l'indirizzo), mai l'URI;
 * - LNCH: pkg = app da aprire, detail = PI|DIRECT (invio accettato, Piano N° 23: PendingIntent
 *   con opt-in BAL o avvio diretto; non vuol dire app aperta) con value = API Android, oppure
 *   SHOWN|TAP|DISMISS|TIMEOUT|NONOTIF (avviso di ripartenza, Piano N° 39) con value = ms di
 *   presentazione per TAP e TIMEOUT; mai etichette dell'app né dispositivi.
 * - TRK: pkg = app comandata, detail = prefisso P (confronto col brano prima del tentativo),
 *   L (ultimo brano visto) o N (nessun confronto) + esito di [TrackCheck.DETAILS]
 *   (diagnostica di ripresa, Piano N° 22, solo completa con accesso alle notifiche, una riga
 *   per tentativo comandato riuscito), value = fascia dello scarto di posizione osservato
 *   (0 = ignoto, 1 ≤10 s … 6 oltre 60 min; per RST la posizione persa osservata). Mai titolo,
 *   artista, mediaId, hash o posizione assoluta: solo pacchetto, codice e fascia.
 * - VOL: volume alla disconnessione (Piano N° 30), detail = RESTORE|LEARN|
 *   SKIP_USER|SKIP_CALL|SKIP_RAISE|SKIP_OUTPUT|SKIP_STALE|FAILED, value =
 *   indice ripristinato o percentuale imparata (0 per gli skip); al massimo
 *   una riga per scollegamento con modo diverso da «lascia», mai nome o
 *   indirizzo del dispositivo. Oppure ri-sincronizzazione del volume
 *   Bluetooth alla connessione (Piano N° 43), detail = NUDGE (completata)
 *   o NUDGE_FAILED (passo giù o ripristino rifiutati), value = indice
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
 *   avviata, value = codice del tipo di dispositivo ([DeviceKind.code]); mai nome o indirizzo.
 * [atMs] è l'ora reale (solo per mostrarla); le durate vengono da elapsedRealtime.
 */
data class LogEvent(
    val atMs: Long,
    val type: LogType,
    val pkg: String = "",
    val detail: String = "",
    val value: Long = 0L,
) {
    /** Pacchetto non valido, dettaglio fuori dai codici ammessi o valore fuori misura → vuoti / 0. */
    fun sanitized(): LogEvent = copy(
        pkg = if (pkg.isEmpty() || MethodStatsCodec.isValidPackage(pkg)) pkg else "",
        detail = if (EventLog.isValidDetail(detail)) detail else "",
        value = if (value in 0..EventLog.MAX_VALUE) value else 0L,
    )
}

/**
 * Registro nelle preferenze, a righe (niente org.json): `AMLOG1`, poi `atMs|codice|pkg|detail|value`.
 * Righe non valide si scartano da sole; al massimo [MAX_EVENTS] (gli ultimi).
 */
object EventLog {
    const val HEADER = "AMLOG1"
    const val MAX_EVENTS = 100
    const val MAX_RAW_CHARS = 32_000
    const val MAX_VALUE = 10_000_000_000L
    /** 01/01/2100: oltre è un orologio sbagliato o un dato corrotto. */
    const val MAX_AT_MS = 4_102_444_800_000L
    private val DETAIL = Regex("^[A-Z0-9_]{0,16}$")

    fun isValidDetail(d: String): Boolean = DETAIL.matches(d)

    fun parse(raw: String?): List<LogEvent> {
        if (raw.isNullOrEmpty() || raw.length > MAX_RAW_CHARS) return emptyList()
        val lines = raw.split('\n')
        if (lines.first() != HEADER) return emptyList()
        return lines.drop(1).mapNotNull(::parseLine).takeLast(MAX_EVENTS)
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

    /** Intestazione e ultimi [MAX_EVENTS] eventi ripuliti. */
    fun write(events: List<LogEvent>): String {
        val sb = StringBuilder(HEADER)
        for (e in events.takeLast(MAX_EVENTS)) {
            val s = e.sanitized()
            sb.append('\n').append(s.atMs.coerceIn(0L, MAX_AT_MS)).append('|').append(s.type.code).append('|')
                .append(s.pkg).append('|').append(s.detail).append('|').append(s.value)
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
        LogType.OUTPUT_ON -> "Collegato: ${output(e.detail)}"
        LogType.OUTPUT_DUP -> "Collegamento doppio ignorato: ${output(e.detail)}"
        LogType.OUTPUT_OFF -> "Scollegato: ${output(e.detail)}"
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
            "Prima nota ${duration(e.value)} dopo la connessione ($who)"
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
            val block = if (e.value > 0L) ": non riavvio per ${duration(e.value)}, poi riprovo" else ""
            val msg = if (e.detail == "MSG") " (messaggio nello stato)" else ""
            "Errore segnalato da ${app(e.pkg)}$msg$block"
        }
        LogType.SPOTIFY -> when (e.detail) {
            "PLAY" -> "Spotify (broadcast): in riproduzione"
            "PAUSE" -> "Spotify (broadcast): in pausa"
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
            "OPEN_FIRST" -> "Imparato: apro prima l'app su questo dispositivo (audio come una chiamata)"
            else -> "Imparato"
        }
        LogType.HOLD -> when (e.detail) {
            StartReason.BOOT.name -> "Telefono acceso: nessun avvio per ${wholeSeconds(e.value)}"
            StartReason.UPDATE.name -> "AlwaysMu aggiornata: nessun avvio per ${wholeSeconds(e.value)}"
            else -> "Attesa all'avvio"
        }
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
            "SAME_ID_POS", "SAME_TX_POS" -> "stesso brano osservato, posizione coerente"
            "SAME_ID_RST", "SAME_TX_RST" -> "stesso brano osservato, posizione vicino all'inizio"
            "SAME_ID_BACK", "SAME_TX_BACK" -> "stesso brano osservato, posizione indietro"
            "SAME_ID_FWD", "SAME_TX_FWD" -> "stesso brano osservato, posizione avanti"
            "SAME_ID_UNKPOS", "SAME_TX_UNKPOS" -> "stesso brano osservato, posizione non confrontabile"
            "SAME_ID_LIVE", "SAME_TX_LIVE" -> "stesso brano o flusso osservato, durata non nota"
            "ID_UNSTABLE" -> "stesso brano osservato dal testo, identificativo cambiato"
            "ID_REUSED" -> "identificativo uguale ma testo diverso osservato, brano non provato"
            "DIFF_ID", "DIFF_TX" -> "brano diverso osservato"
            "NEXT_ENDED" -> "altro brano osservato, fine naturale possibile"
            "OTHER_APP" -> "in riproduzione un'altra app osservata"
            "UNK_NOBASE" -> "nessun brano di confronto osservato"
            "UNK_NOAFTER" -> "nessun brano osservato dopo il tentativo"
            "UNK_NOIDENT" -> "identità del brano non confrontabile"
            "UNK_DURDIFF" -> "durate troppo diverse per confrontare il brano"
            "UNK_AMBIG" -> "più sessioni ambigue osservate"
            else -> return "Brano osservato (${app(e.pkg)})"
        }
        val fascia = when (e.value) {
            1L -> "fino a 10 s"
            2L -> "fino a 30 s"
            3L -> "fino a 2 min"
            4L -> "fino a 10 min"
            5L -> "fino a 60 min"
            6L -> "oltre 60 min"
            else -> null
        }
        val scarto = when {
            fascia == null -> ""
            outcome.endsWith("_RST") -> " (posizione persa osservata: $fascia)"
            outcome.endsWith("_POS") || outcome.endsWith("_BACK") ||
                outcome.endsWith("_FWD") || outcome == "ID_UNSTABLE" ->
                " (scarto osservato: $fascia)"
            else -> ""
        }
        return "Brano osservato (${app(e.pkg)}, $confronto): $osservato$scarto"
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
        "RESTORE" -> "Volume alla disconnessione: uscita di ripiego abbassata (indice ${e.value})"
        "LEARN" -> "Volume alla disconnessione: volume finale salvato come volume del dispositivo (${e.value}%)"
        "SKIP_USER" -> "Volume alla disconnessione: non toccato, volume cambiato da te"
        "SKIP_CALL" -> "Volume alla disconnessione: non toccato, chiamata o squillo"
        "SKIP_RAISE" -> "Volume alla disconnessione: non toccato, lo avrebbe alzato"
        "SKIP_OUTPUT" -> "Volume alla disconnessione: non toccato, uscita diversa da quella di ripiego"
        "SKIP_STALE" -> "Volume alla disconnessione: non toccato, dati non sufficienti"
        "FAILED" -> "Volume alla disconnessione: operazione rifiutata"
        "NUDGE" -> "Volume Bluetooth ri-sincronizzato alla connessione (indice ${e.value})"
        "NUDGE_FAILED" -> "Ri-sincronizzazione del volume Bluetooth non riuscita (indice ${e.value})"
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

    private fun minutes(m: Long): String = Prefs.formatInterval((m.coerceIn(0L, 24 * 60L) * 60).toInt())

    private fun app(pkg: String): String = MusicApp.labelFor(pkg) ?: pkg.ifEmpty { "app sconosciuta" }
}

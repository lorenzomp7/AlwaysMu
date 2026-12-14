// Copia LETTERALE di MethodRanker.kt ed EventLog.kt del tag v1.0.12 (git show v1.0.12:...), spostata nel
// pacchetto com.alwaysmu.app.v1012 per simulare la 1.0.12 che legge dati scritti dalla nuova versione.
// Modifiche oltre al pacchetto: un ramo 'else -> Unit' nel when di judge (StartCommand dell'app ha ora RESUME,
// la 1.0.12 non lo vedrà mai perché non esiste nel suo enum) e un ramo NOTIFICATION in StartMethod.of
// (PlayMethod dell'app ha ora NOTIFICATION, Piano N° 12, che la 1.0.12 non vedrà mai). Solo per i test di QaRipresaTest.
@file:Suppress("unused")
package com.alwaysmu.app.v1012

import com.alwaysmu.app.*
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * Metodi con cui un tentativo può far partire la musica, con il codice di una lettera usato nelle
 * preferenze e nel registro. LAUNCH è l'apertura dell'app (nessun metodo di play).
 */
enum class StartMethod(val code: Char, val playMethod: PlayMethod?) {
    SESSION('S', PlayMethod.SESSION),
    APP_BUTTON('B', PlayMethod.APP_BUTTON),
    SYSTEM_KEY('K', PlayMethod.SYSTEM_KEY),
    LAUNCH('L', null);

    companion object {
        fun of(p: PlayMethod): StartMethod = when (p) {
            PlayMethod.SESSION -> SESSION
            // Mai visto dalla 1.0.12: NOTIFICATION non esiste nel suo enum.
            PlayMethod.NOTIFICATION -> SYSTEM_KEY
            PlayMethod.APP_BUTTON -> APP_BUTTON
            PlayMethod.SYSTEM_KEY -> SYSTEM_KEY
        }

        fun fromCode(c: Char): StartMethod? = entries.firstOrNull { it.code == c }
    }
}

/** Successi, fallimenti, fallimenti di fila e successi di fila di un metodo per un'app. */
data class MethodCount(val ok: Int = 0, val ko: Int = 0, val streakKo: Int = 0, val streakOk: Int = 0)

/** Statistiche di un'app: metodo ricordato, tentativi giudicati (modulo 1000) e contatori. */
data class AppMethodStats(
    val preferred: StartMethod? = null,
    val attempts: Int = 0,
    val counts: Map<StartMethod, MethodCount> = emptyMap(),
)

/** Per l'interfaccia: metodo ricordato e quante volte ha funzionato su quante prove. */
data class MethodSummary(val method: StartMethod, val ok: Int, val total: Int)

/**
 * Metodo di play ricordato per ogni app (Piano N° 9), logica pura. Si prova per primo l'ultimo
 * metodo riuscito; lo si dimentica dopo [FORGET_AFTER_FAILS] fallimenti di fila; i metodi con
 * altrettanti fallimenti di fila vanno in fondo; ogni [EXPLORE_EVERY] tentativi l'ordine standard.
 * Deterministico: nessun numero casuale.
 */
object MethodRanker {
    val DEFAULT_ORDER = listOf(StartMethod.SESSION, StartMethod.APP_BUTTON, StartMethod.SYSTEM_KEY, StartMethod.LAUNCH)
    const val FORGET_AFTER_FAILS = 3
    const val EXPLORE_EVERY = 10
    const val HALVE_AT = 50
    const val ATTEMPTS_MOD = 1000
    /** L'apertura va per prima solo dopo 2 successi di fila: altrimenti resta il secondo passo. */
    const val LAUNCH_FIRST_AFTER_OKS = 2
    private const val MAX_STREAK = 999

    /** Con un metodo ricordato, un tentativo ogni 10 riprova l'ordine standard. */
    fun isExploration(s: AppMethodStats?): Boolean =
        s?.preferred != null && s.attempts % EXPLORE_EVERY == EXPLORE_EVERY - 1

    /** Ordine dei 4 metodi per il prossimo tentativo (la disponibilità si applica dopo). */
    fun order(s: AppMethodStats?): List<StartMethod> {
        if (s == null || isExploration(s)) return DEFAULT_ORDER
        val first = listOfNotNull(s.preferred)
        val rest = DEFAULT_ORDER - first.toSet()
        val (good, failing) = rest.partition { (s.counts[it]?.streakKo ?: 0) < FORGET_AFTER_FAILS }
        return first + good + failing
    }

    /** Solo i metodi di play, nello stesso ordine (sempre 3). */
    fun playOrder(order: List<StartMethod>): List<PlayMethod> = order.mapNotNull { it.playMethod }

    /** Primo metodo del piano disponibile ora; nessuno → tasto di sistema (sempre possibile). */
    fun first(order: List<StartMethod>, available: Set<StartMethod>): StartMethod =
        order.firstOrNull { it in available } ?: StartMethod.SYSTEM_KEY

    /**
     * Aprire subito l'app (senza un PLAY prima)? Solo senza sessione dell'app: sempre con «Apri
     * l'app prima di premere play», altrimenti se l'apertura è il primo metodo possibile del piano
     * ed è riuscita le ultime [LAUNCH_FIRST_AFTER_OKS] volte di fila (portare l'app in primo piano
     * è invadente: un solo successo non basta).
     */
    fun launchFirst(
        plan: List<StartMethod>,
        available: Set<StartMethod>,
        noSession: Boolean,
        openAppFirst: Boolean,
        stats: AppMethodStats?,
    ): Boolean {
        if (!noSession) return false
        if (openAppFirst) return true
        val launchOks = stats?.counts?.get(StartMethod.LAUNCH)?.streakOk ?: 0
        return first(plan, available) == StartMethod.LAUNCH && launchOks >= LAUNCH_FIRST_AFTER_OKS
    }

    /** «SBKL»: l'ordine per il registro. */
    fun codes(order: List<StartMethod>): String = order.joinToString("") { it.code.toString() }

    /**
     * Verdetti di un tentativo, distinti, nell'ordine in cui i metodi sono stati provati.
     * Un PLAY prima dell'apertura conta per il suo metodo; l'apertura e tutti i PLAY dopo contano
     * come una sola apertura; il PLAY_PAUSE di riserva non è classificato. Annullato, ancora in
     * caricamento o senza comandi: nessun verdetto. Senza musica: tutti falliti. Musica partita:
     * successo all'ultimo comando (se classificato e se non suona un'altra app, [appMatches]
     * false), falliti gli altri.
     */
    fun judge(o: AttemptOutcome, appMatches: Boolean?): List<Pair<StartMethod, Boolean>> {
        if (o.result != AttemptResult.PLAYING && o.result != AttemptResult.NO_MUSIC) return emptyList()
        if (o.steps.isEmpty()) return emptyList()
        // Voci nell'ordine di prova; null = PLAY_PAUSE (non classificato).
        val entries = mutableListOf<StartMethod?>()
        var launched = false
        for (step in o.steps) {
            when (step.cmd) {
                StartCommand.LAUNCH -> if (!launched) {
                    launched = true
                    entries += StartMethod.LAUNCH
                }
                StartCommand.PLAY -> if (!launched) step.method?.let { entries += StartMethod.of(it) }
                StartCommand.PLAY_PAUSE -> entries += null
                else -> Unit
            }
        }
        val classified = entries.filterNotNull().distinct()
        if (o.result == AttemptResult.NO_MUSIC) return classified.map { it to false }
        val last = entries.lastOrNull()
        return when {
            last == null -> classified.map { it to false }
            appMatches == false -> classified.filter { it != last }.map { it to false }
            else -> classified.map { it to (it == last) }
        }
    }

    /** Statistiche dopo i verdetti di un tentativo; verdetti vuoti → invariate. */
    fun update(s: AppMethodStats?, verdicts: List<Pair<StartMethod, Boolean>>): AppMethodStats {
        val base = s ?: AppMethodStats()
        if (verdicts.isEmpty()) return base
        val counts = base.counts.toMutableMap()
        for ((method, ok) in verdicts) {
            val c = counts[method] ?: MethodCount()
            var next = if (ok) c.copy(ok = c.ok + 1, streakKo = 0, streakOk = minOf(c.streakOk + 1, MAX_STREAK))
            else c.copy(ko = c.ko + 1, streakKo = minOf(c.streakKo + 1, MAX_STREAK), streakOk = 0)
            if (next.ok + next.ko >= HALVE_AT) next = next.copy(ok = next.ok / 2, ko = next.ko / 2)
            counts[method] = next
        }
        val candidate = verdicts.lastOrNull { it.second }?.first ?: base.preferred
        val preferred = candidate?.takeIf { (counts[it]?.streakKo ?: 0) < FORGET_AFTER_FAILS }
        return AppMethodStats(preferred, (base.attempts + 1) % ATTEMPTS_MOD, counts)
    }

    /** Metodo ricordato con successi e prove; null se non c'è. */
    fun summary(s: AppMethodStats?): MethodSummary? {
        val m = s?.preferred ?: return null
        val c = s.counts[m] ?: MethodCount()
        return MethodSummary(m, c.ok, c.ok + c.ko)
    }
}

/**
 * Statistiche dei metodi nelle preferenze, a righe (niente org.json):
 * `AMMETH1`, poi `pacchetto;preferito o -;tentativi;S=ok,ko,serieKo,serieOk;…`. Le voci vecchie
 * con 3 numeri (senza serieOk) valgono serieOk 0. Righe o voci non valide si scartano da sole;
 * al massimo [MAX_APPS] app (le ultime aggiornate).
 */
object MethodStatsCodec {
    const val HEADER = "AMMETH1"
    const val MAX_APPS = 30
    const val MAX_RAW_CHARS = 8_000
    private const val MAX_COUNT = 999
    private val PACKAGE = Regex("^[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z0-9_]+)+$")

    fun isValidPackage(pkg: String): Boolean = pkg.length <= 100 && PACKAGE.matches(pkg)

    fun parse(raw: String?): LinkedHashMap<String, AppMethodStats> {
        val book = LinkedHashMap<String, AppMethodStats>()
        if (raw.isNullOrEmpty() || raw.length > MAX_RAW_CHARS) return book
        val lines = raw.split('\n')
        if (lines.first() != HEADER) return book
        for (line in lines.drop(1)) {
            if (line.isBlank()) continue
            val f = line.split(';')
            if (f.size < 3 || !isValidPackage(f[0])) continue
            val attempts = f[2].toIntOrNull()?.takeIf { it in 0 until MethodRanker.ATTEMPTS_MOD } ?: continue
            val preferred = f[1].singleOrNull()?.let(StartMethod::fromCode)
            val counts = LinkedHashMap<StartMethod, MethodCount>()
            for (entry in f.drop(3)) parseCount(entry)?.let { (m, c) -> counts[m] = c }
            book.remove(f[0])
            book[f[0]] = AppMethodStats(preferred, attempts, counts)
        }
        while (book.size > MAX_APPS) book.remove(book.keys.first())
        return book
    }

    private fun parseCount(entry: String): Pair<StartMethod, MethodCount>? {
        if (entry.length < 3 || entry[1] != '=') return null
        val method = StartMethod.fromCode(entry[0]) ?: return null
        val n = entry.substring(2).split(',')
        if (n.size != 3 && n.size != 4) return null
        val v = n.map { it.toIntOrNull()?.takeIf { x -> x in 0..MAX_COUNT } ?: return null }
        return method to MethodCount(v[0], v[1], v[2], v.getOrElse(3) { 0 })
    }

    fun write(book: Map<String, AppMethodStats>): String {
        val sb = StringBuilder(HEADER)
        for ((pkg, s) in book.entries.filter { isValidPackage(it.key) }.takeLast(MAX_APPS)) {
            sb.append('\n').append(pkg).append(';').append(s.preferred?.code ?: '-')
                .append(';').append(s.attempts.coerceIn(0, MethodRanker.ATTEMPTS_MOD - 1))
            for (m in MethodRanker.DEFAULT_ORDER) {
                val c = s.counts[m] ?: continue
                sb.append(';').append(m.code).append('=')
                    .append(c.ok.coerceIn(0, MAX_COUNT)).append(',')
                    .append(c.ko.coerceIn(0, MAX_COUNT)).append(',')
                    .append(c.streakKo.coerceIn(0, MAX_COUNT)).append(',')
                    .append(c.streakOk.coerceIn(0, MAX_COUNT))
            }
        }
        return sb.toString()
    }

    /** Copia con [pkg] in fondo (aggiornata per ultima); oltre [MAX_APPS] via le più vecchie. */
    fun put(book: Map<String, AppMethodStats>, pkg: String, s: AppMethodStats): LinkedHashMap<String, AppMethodStats> {
        val copy = LinkedHashMap(book)
        copy.remove(pkg)
        copy[pkg] = s
        while (copy.size > MAX_APPS) copy.remove(copy.keys.first())
        return copy
    }
}

/** Tipi di evento del registro «Ultimi comandi» (Piano N° 7), con il codice salvato. */
enum class LogType(val code: String) {
    SERVICE_ON("ON"), SERVICE_OFF("OFF"), OUTPUT_ON("OUT+"), OUTPUT_DUP("DUP"), OUTPUT_OFF("OUT-"), NOISY("NOISY"),
    GRACE("GRACE"), CALL("CALL"), CALL_END("CALL-"), SNOOZE("SNOOZE"), RESUME("RESUME"),
    ATTEMPT("TRY"), COMMAND("CMD"), RESULT("RES"), FIRST_NOTE("NOTE"), CLEARED("CLR");

    companion object {
        fun fromCode(c: String): LogType? = entries.firstOrNull { it.code == c }
    }
}

/**
 * Un evento del registro. Mai nomi o indirizzi dei dispositivi né testo libero: [pkg] è un nome di
 * pacchetto, [detail] un codice chiuso (OutputKind, metodo, esito…), [value] ms o minuti.
 * - OUT+/DUP/OUT-: detail = OutputKind; GRACE: value = ms; SNOOZE: detail M15|M60|RECONNECT|AUTO, value = minuti;
 * - TRY: pkg, detail = ordine ([MethodRanker.codes]), value 1 se esplorazione; CMD: pkg, detail S|B|K|L|PP;
 * - RES: pkg, detail = [AttemptResult], value = durata ms; NOTE: detail CMD|SELF, value = ms dalla connessione.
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
            val how = if (e.detail == "PP") "PLAY_PAUSE di riserva"
            else e.detail.singleOrNull()?.let(StartMethod::fromCode)?.let(::method) ?: "comando"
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
            val who = if (e.detail == "CMD") "dopo un comando di AlwaysMu" else "partita da sola: autoradio o app"
            "Prima nota ${duration(e.value)} dopo la connessione ($who)"
        }
        LogType.CLEARED -> "Registro e metodi azzerati"
    }

    /** «AlwaysMu 1.0.5 (completa) · Android API 34 · ultimi 37 eventi». */
    fun header(versionName: String, flavor: String, sdkInt: Int, count: Int): String {
        val events = if (count == 1) "ultimo evento" else "ultimi $count eventi"
        return "AlwaysMu $versionName ($flavor) · Android API $sdkInt · $events"
    }

    private fun method(m: StartMethod): String = when (m) {
        StartMethod.SESSION -> "sessione"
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

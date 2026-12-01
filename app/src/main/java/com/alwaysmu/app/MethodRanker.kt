package com.alwaysmu.app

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

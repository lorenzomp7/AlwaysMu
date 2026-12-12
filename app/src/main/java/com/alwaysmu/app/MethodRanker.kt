package com.alwaysmu.app

/**
 * Metodi con cui un tentativo può far partire la musica, con il codice di una lettera usato nelle
 * preferenze e nel registro. LAUNCH è l'apertura dell'app e BROWSER la ripresa senza aprirla
 * (Piano N° 8, [BrowserResume]): nessun metodo di play. NOTIFICATION è il Play dalla
 * notifica multimediale (Piano N° 12, solo versione completa con opt-in per app): nella
 * standard non è mai disponibile e un preferito N salvato si ignora, ma le sue statistiche
 * si conservano nel codec. R non c'è nei dati della 1.0.12, che scarta da sola una voce
 * R=… o un preferito R; allo stesso modo una versione vecchia senza N scarta una voce
 * N=… e un preferito N diventa nullo.
 */
enum class StartMethod(val code: Char, val playMethod: PlayMethod?) {
    SESSION('S', PlayMethod.SESSION),
    NOTIFICATION('N', PlayMethod.NOTIFICATION),
    BROWSER('R', null),
    APP_BUTTON('B', PlayMethod.APP_BUTTON),
    SYSTEM_KEY('K', PlayMethod.SYSTEM_KEY),
    LAUNCH('L', null);

    companion object {
        fun of(p: PlayMethod): StartMethod = when (p) {
            PlayMethod.SESSION -> SESSION
            PlayMethod.NOTIFICATION -> NOTIFICATION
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
    /**
     * Ordine standard della versione completa (anche quello di scrittura del codec):
     * sessione, Play dalla notifica, ripresa, tasto all'app, tasto di sistema, apertura
     * (SNRBKL). Nella standard N si toglie e resta SRBKL, come prima.
     */
    val DEFAULT_ORDER = listOf(
        StartMethod.SESSION, StartMethod.NOTIFICATION, StartMethod.BROWSER,
        StartMethod.APP_BUTTON, StartMethod.SYSTEM_KEY, StartMethod.LAUNCH,
    )
    const val FORGET_AFTER_FAILS = 3
    const val EXPLORE_EVERY = 10
    const val HALVE_AT = 50
    const val ATTEMPTS_MOD = 1000
    /** L'apertura va per prima solo dopo 2 successi di fila: altrimenti resta il secondo passo. */
    const val LAUNCH_FIRST_AFTER_OKS = 2
    private const val MAX_STREAK = 999

    /**
     * Con un metodo ricordato, un tentativo ogni 10 riprova l'ordine standard.
     * Nella standard ([includeNotification] false) un preferito N salvato si ignora:
     * non fa scattare l'esplorazione e non entra nell'ordine.
     */
    fun isExploration(s: AppMethodStats?, includeNotification: Boolean = true): Boolean {
        val preferred = s?.preferred ?: return false
        if (!includeNotification && preferred == StartMethod.NOTIFICATION) return false
        return s.attempts % EXPLORE_EVERY == EXPLORE_EVERY - 1
    }

    /**
     * Ordine dei metodi per il prossimo tentativo (la disponibilità si applica dopo):
     * 6 nella completa, 5 nella standard ([includeNotification] false, ordine SRBKL e
     * preferito N salvato ignorato; le statistiche N restano nel codec).
     */
    fun order(s: AppMethodStats?, includeNotification: Boolean = true): List<StartMethod> {
        val standard = if (includeNotification) DEFAULT_ORDER
            else DEFAULT_ORDER - StartMethod.NOTIFICATION
        if (s == null || isExploration(s, includeNotification)) return standard
        val preferred = s.preferred?.takeIf { includeNotification || it != StartMethod.NOTIFICATION }
        val first = listOfNotNull(preferred)
        val rest = standard - first.toSet()
        val (good, failing) = rest.partition { (s.counts[it]?.streakKo ?: 0) < FORGET_AFTER_FAILS }
        return first + good + failing
    }

    /** Solo i metodi di play, nello stesso ordine (ripresa e apertura escluse). */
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

    /**
     * Provare la ripresa senza aprire l'app prima dell'apertura? Solo se è possibile ora ([available]:
     * nessuna sessione dell'app e un servizio esportato) e se nel piano viene prima dell'apertura
     * (dopo 3 rifiuti di fila va in fondo; un piano senza apertura la tiene).
     */
    fun resumeBeforeLaunch(plan: List<StartMethod>, available: Set<StartMethod>): Boolean {
        if (StartMethod.BROWSER !in available) return false
        val r = plan.indexOf(StartMethod.BROWSER)
        val l = plan.indexOf(StartMethod.LAUNCH)
        return r >= 0 && (l < 0 || r < l)
    }

    /** «SNRBKL» nella completa, «SRBKL» nella standard: l'ordine per il registro. */
    fun codes(order: List<StartMethod>): String = order.joinToString("") { it.code.toString() }

    /**
     * Verdetti di un tentativo, distinti, nell'ordine in cui i metodi sono stati provati.
     * Un PLAY o una ripresa (R) prima dell'apertura conta per il suo metodo (il Play
     * dalla notifica N prima dell'apertura conta come N, via [StartMethod.of]); l'apertura e tutti i
     * comandi dopo contano come una sola apertura (anche un N dopo l'apertura conta
     * come apertura, non come N); il PLAY_PAUSE di riserva, la ricerca vuota
     * play-from-search (Piano N° 13) e la pagina scelta U (Piano N° 33) non
     * sono classificati: U segna solo che un'apertura è avvenuta, così i PLAY
     * successivi non premiano S/B/K e un suo successo non premia L, il
     * preferito o l'apertura anticipata, né un fallimento penalizza L.
     * Annullato, ancora in
     * caricamento o senza comandi: nessun verdetto. Senza musica: tutti falliti. Musica partita:
     * successo all'ultimo comando (se classificato e se non suona un'altra app, [appMatches]
     * false), falliti gli altri.
     */
    fun judge(o: AttemptOutcome, appMatches: Boolean?): List<Pair<StartMethod, Boolean>> {
        if (o.result != AttemptResult.PLAYING && o.result != AttemptResult.NO_MUSIC) return emptyList()
        if (o.steps.isEmpty()) return emptyList()
        // Voci nell'ordine di prova; null = PLAY_PAUSE, ricerca vuota o pagina U (non classificati).
        val entries = mutableListOf<StartMethod?>()
        var launched = false
        for (step in o.steps) {
            when (step.cmd) {
                StartCommand.LAUNCH -> if (!launched) {
                    launched = true
                    entries += StartMethod.LAUNCH
                }
                StartCommand.PLAY -> if (!launched) step.method?.let { entries += StartMethod.of(it) }
                StartCommand.RESUME -> if (!launched) entries += StartMethod.BROWSER
                StartCommand.PLAY_PAUSE -> entries += null
                // Ricerca vuota (Piano N° 13): non classificata, un suo successo non premia nessuno.
                StartCommand.SEARCH -> entries += null
                // Pagina scelta (Piano N° 33): non classificata come Q, ma da qui in
                // poi è «dopo un'apertura»: i PLAY successivi non sono classificati.
                StartCommand.URL -> {
                    launched = true
                    entries += null
                }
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

    /** true se il verdetto del tentativo dà il successo alla ripresa senza aprire l'app. */
    fun rewardsResume(o: AttemptOutcome, appMatches: Boolean?): Boolean =
        judge(o, appMatches).contains(StartMethod.BROWSER to true)

    /**
     * Verdetto a posteriori «R ko» (Piano N° 8, correzioni 1 e 2): la musica partita con la ripresa si
     * è fermata alla chiusura del collegamento (o l'app è rimasta a caricare). Il contatore di R torna a
     * [rBefore] (prima del tentativo) più un fallimento, come se il tentativo l'avesse giudicata fallita.
     * Se il preferito ora è R torna [preferredBefore] (il preferito di prima del tentativo), salvo che
     * fosse R o sia stato dimenticato nello stesso tentativo (3 fallimenti di fila). Il numero di
     * tentativi e gli altri metodi non cambiano.
     */
    fun afterDrop(s: AppMethodStats?, rBefore: MethodCount?, preferredBefore: StartMethod? = null): AppMethodStats {
        val base = s ?: AppMethodStats()
        val c = rBefore ?: MethodCount()
        var next = c.copy(ko = c.ko + 1, streakKo = minOf(c.streakKo + 1, MAX_STREAK), streakOk = 0)
        if (next.ok + next.ko >= HALVE_AT) next = next.copy(ok = next.ok / 2, ko = next.ko / 2)
        val counts = base.counts.toMutableMap()
        counts[StartMethod.BROWSER] = next
        val restored = preferredBefore?.takeIf {
            it != StartMethod.BROWSER && (counts[it]?.streakKo ?: 0) < FORGET_AFTER_FAILS
        }
        val preferred = if (base.preferred == StartMethod.BROWSER) restored else base.preferred
        return base.copy(preferred = preferred, counts = counts)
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

    /**
     * Metodo ricordato con successi e prove; null se non c'è. Nella standard
     * ([includeNotification] false) un preferito N salvato si ignora (null), ma le
     * sue statistiche restano nel codec per la completa.
     */
    fun summary(s: AppMethodStats?, includeNotification: Boolean = true): MethodSummary? {
        val m = s?.preferred ?: return null
        if (!includeNotification && m == StartMethod.NOTIFICATION) return null
        val c = s.counts[m] ?: MethodCount()
        return MethodSummary(m, c.ok, c.ok + c.ko)
    }
}

/**
 * Statistiche dei metodi nelle preferenze, a righe (niente org.json):
 * `AMMETH1`, poi `pacchetto;preferito o -;tentativi;S=ok,ko,serieKo,serieOk;…`. Le voci vecchie
 * con 3 numeri (senza serieOk) valgono serieOk 0. Righe o voci non valide si scartano da sole;
 * al massimo [MAX_APPS] app (le ultime aggiornate). Formato invariato con N (Piano N° 12):
 * le voci N si leggono e si riscrivono anche nella standard; una versione vecchia senza
 * N le scarta e un preferito N le diventa nullo.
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

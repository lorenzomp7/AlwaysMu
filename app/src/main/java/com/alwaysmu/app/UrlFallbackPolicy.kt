package com.alwaysmu.app

/**
 * Pagina scelta da aprire al posto dell'app (Piano N° 33, metodo U), logica
 * pura: validazione dell'indirizzo, codec di persistenza e decisione
 * dell'apertura. Nessuna dipendenza Android: intent, guardie fresche e
 * consumo di budget/backoff stanno nel servizio e in `MusicController`.
 *
 * La pagina è un opt-in per app: un indirizzo http o https valido salvato per
 * quell'app è attivo, cancellarlo lo disattiva. Quando serve un'apertura,
 * U sostituisce L (apertura dell'app) con la stessa cadenza (backoff),
 * lo stesso privilegio di background e lo stesso tetto di aperture: il
 * totale dei comandi del tentativo non cresce e la ricerca vuota Q non si
 * usa in un tentativo con U. U non è un metodo ricordato: non entra in
 * [MethodRanker] (ordine SNRBKL/SRBKL invariato), non si promuove in
 * anticipo («apri l'app prima» e apertura ricordata non la anticipano:
 * prima PLAY, Play dalla notifica e ripresa) e non premia né penalizza L.
 * Quali app possono averla lo decide [BrowserPagePolicy] (non qui): se
 * l'app non dichiara un gestore per l'indirizzo si ripiega su L nello
 * stesso tentativo, senza consumare nulla.
 *
 * Privacy: l'indirizzo resta solo sul telefono (file `alwaysmu_urls`,
 * fuori da backup e trasferimento) e non finisce mai in registro, stato,
 * notifica, tabella di compatibilità, diagnostica, errori o eccezioni:
 * qui gli errori sono codici chiusi senza eco dell'ingresso.
 */

/** Errori chiusi di validazione: mai l'indirizzo o l'host nel messaggio. */
enum class UrlValidationError {
    /** Vuoto dopo il taglio degli spazi esterni. */
    EMPTY,

    /** Oltre [UrlFallbackPolicy.MAX_URL_CHARS] caratteri. */
    TOO_LONG,

    /** Schema diverso da http o https. */
    SCHEME,

    /** Host non valido (DNS, localhost, IPv4 o IPv6 tra parentesi quadre). */
    HOST,

    /** Credenziali nell'indirizzo (`utente@host`): mai accettate. */
    CREDENTIALS,

    /** Porta fuori da 1–65535 o non numerica. */
    PORT,

    /** Spazi o controlli interni, backslash, caratteri non ASCII o vietati. */
    CHARACTERS,
}

/** Esito della validazione: [url] normalizzato oppure [error], mai entrambi. */
data class UrlValidation(val url: String?, val error: UrlValidationError?) {
    val isValid: Boolean get() = url != null
}

/** Decisione dell'apertura in un tentativo con o senza pagina scelta. */
enum class UrlOpenDecision {
    /** Apri la pagina scelta (U): consuma apertura, backoff e CMD U. */
    URL,

    /** Apertura normale dell'app (L): nessuna pagina, o nessun gestore. */
    LAUNCH,

    /**
     * Nessuna apertura alla cieca: guardie cadute, backoff, privilegio
     * assente o budget esaurito. Niente consumo, si prosegue senza aprire.
     */
    BLOCKED,

    /**
     * Rete certamente assente con l'opt-in Piano N° 26 acceso: non si
     * naviga, non si consuma nulla, si prosegue nel ramo senza apertura.
     */
    SKIP_OFFLINE,
}

object UrlFallbackPolicy {

    /** Lunghezza massima dell'indirizzo dopo il taglio degli spazi esterni. */
    const val MAX_URL_CHARS = 2_048

    /** Pagine salvate al massimo: oltre, una nuova si rifiuta senza sfratti. */
    const val MAX_PAGES = 32

    private const val HTTP_PREFIX = "http://"
    private const val HTTPS_PREFIX = "https://"
    private const val MAX_HOST_CHARS = 253
    private const val MAX_LABEL_CHARS = 63

    /** Caratteri ammessi dopo l'autorità (percorso, query, frammento). */
    private const val TAIL_CHARS =
        "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789" +
            "-._~!\$&'()*+,;=:@/%?#"

    /**
     * Valida e normalizza un indirizzo digitato o riletto: solo http o
     * https (altri schemi rifiutati con [UrlValidationError.SCHEME]), spazi esterni
     * tagliati, al massimo [MAX_URL_CHARS] caratteri ASCII. Niente spazi o
     * controlli interni, backslash o altri schemi; host DNS, `localhost`,
     * IPv4 o IPv6 tra parentesi quadre, senza underscore, percentuali,
     * host Unicode o etichette `xn--`; niente credenziali; porta 1–65535
     * con la porta predefinita dello schema tolta (`:80` per http, `:443` per
     * https, l'altra resta). Schema e host diventano minuscoli; percorso, query
     * e frammento restano esatti, senza decodifica né ricodifica (le
     * percentuali devono essere triplette `%HH` valide).
     */
    fun validate(raw: String?): UrlValidation {
        val trimmed = raw?.trim().orEmpty()
        if (trimmed.isEmpty()) return UrlValidation(null, UrlValidationError.EMPTY)
        if (trimmed.length > MAX_URL_CHARS) {
            return UrlValidation(null, UrlValidationError.TOO_LONG)
        }
        // Spazi/controlli interni, backslash e non ASCII: caratteri vietati
        // ovunque, anche prima dello schema (un host Unicode cade qui).
        if (trimmed.any { it.code < 0x21 || it.code > 0x7E || it == '\\' }) {
            return UrlValidation(null, UrlValidationError.CHARACTERS)
        }
        val scheme = when {
            trimmed.startsWith(HTTPS_PREFIX, ignoreCase = true) -> HTTPS_PREFIX
            trimmed.startsWith(HTTP_PREFIX, ignoreCase = true) -> HTTP_PREFIX
            else -> return UrlValidation(null, UrlValidationError.SCHEME)
        }
        val rest = trimmed.substring(scheme.length)
        val authorityEnd = rest.indexOfFirst { it == '/' || it == '?' || it == '#' }
            .let { if (it < 0) rest.length else it }
        val authority = rest.substring(0, authorityEnd)
        val tail = rest.substring(authorityEnd)
        if (authority.isEmpty()) return UrlValidation(null, UrlValidationError.HOST)
        if ('@' in authority) return UrlValidation(null, UrlValidationError.CREDENTIALS)
        if (!isValidTail(tail)) return UrlValidation(null, UrlValidationError.CHARACTERS)

        val hostPort = splitHostPort(authority)
            ?: return UrlValidation(null, UrlValidationError.HOST)
        val (host, portText) = hostPort
        val normalizedHost = normalizeHost(host)
            ?: return UrlValidation(null, UrlValidationError.HOST)
        val port = when {
            portText == null -> null
            else -> parsePort(portText)
                ?: return UrlValidation(null, UrlValidationError.PORT)
        }
        val normalized = buildString {
            append(scheme)
            append(normalizedHost)
            val defaultPort = if (scheme == HTTPS_PREFIX) 443 else 80
            if (port != null && port != defaultPort) append(':').append(port)
            append(tail)
        }
        return UrlValidation(normalized, null)
    }

    /** Indirizzo normalizzato o null: validazione a ogni lettura e prima dell'intent. */
    fun normalizedOrNull(raw: String?): String? = validate(raw).url

    /** true se [raw] è un indirizzo accettabile (vedi [validate]). */
    fun isValid(raw: String?): Boolean = validate(raw).isValid

    /**
     * Percorso/query/frammento esatti: solo caratteri ammessi, un solo
     * `#`, percentuali solo come triplette `%HH`. Nessuna decodifica.
     */
    private fun isValidTail(tail: String): Boolean {
        var fragmentSeen = false
        var i = 0
        while (i < tail.length) {
            val c = tail[i]
            if (c !in TAIL_CHARS) return false
            when (c) {
                '#' -> {
                    if (fragmentSeen) return false
                    fragmentSeen = true
                }
                '%' -> {
                    if (i + 2 >= tail.length ||
                        !tail[i + 1].isHexDigit() || !tail[i + 2].isHexDigit()
                    ) {
                        return false
                    }
                    i += 2
                }
            }
            i++
        }
        return true
    }

    private fun Char.isHexDigit(): Boolean =
        this in '0'..'9' || this in 'a'..'f' || this in 'A'..'F'

    /**
     * Host e testo della porta dall'autorità: IPv6 solo tra parentesi
     * quadre (`[::1]`, `[::1]:8443`); fuori dalle quadre al massimo un
     * `:` (la porta). Null = autorità malformata (errore host).
     */
    private fun splitHostPort(authority: String): Pair<String, String?>? {
        if (authority.startsWith("[")) {
            val close = authority.indexOf(']')
            if (close < 0) return null
            val host = authority.substring(0, close + 1)
            val rest = authority.substring(close + 1)
            return when {
                rest.isEmpty() -> host to null
                rest.startsWith(":") -> host to rest.substring(1)
                else -> null
            }
        }
        if (']' in authority) return null
        val colon = authority.indexOf(':')
        if (colon < 0) return authority to null
        if (authority.indexOf(':', colon + 1) >= 0) return null
        return authority.substring(0, colon) to authority.substring(colon + 1)
    }

    /** Porta 1–65535, solo cifre e senza zeri iniziali; null = rifiutata. */
    private fun parsePort(text: String): Int? {
        if (text.isEmpty() || text.length > 5 || !text.all { it in '0'..'9' }) return null
        if (text.length > 1 && text[0] == '0') return null
        return text.toInt().takeIf { it in 1..65_535 }
    }

    /**
     * Host normalizzato (minuscolo) o null: IPv6 tra quadre, IPv4, DNS o
     * `localhost`. Niente underscore, percentuali, punto finale, etichette
     * vuote/lunghe, trattini ai bordi o etichette `xn--` (niente IDN:
     * l'host Unicode è già caduto sui caratteri non ASCII).
     */
    private fun normalizeHost(host: String): String? {
        if (host.startsWith("[")) {
            val inside = host.substring(1, host.length - 1)
            return if (isValidIpv6(inside)) "[${inside.lowercase()}]" else null
        }
        val lower = host.lowercase()
        if (lower.length > MAX_HOST_CHARS || lower.endsWith(".")) return null
        if (lower.any { it !in 'a'..'z' && it !in '0'..'9' && it != '-' && it != '.' }) {
            return null
        }
        val labels = lower.split('.')
        if (labels.any {
                it.isEmpty() || it.length > MAX_LABEL_CHARS ||
                    it.startsWith("-") || it.endsWith("-") || it.startsWith("xn--")
            }
        ) {
            return null
        }
        // Forme numeriche ambigue (1.2.3, 123.456, ottetti fuori misura o
        // con zeri iniziali): solo IPv4 pieno e pulito, altrimenti host
        // rifiutato invece di lasciare decidere al browser.
        if (labels.all { label -> label.all { it in '0'..'9' } }) {
            val ipv4 = labels.size == 4 && labels.all { label ->
                (label.length == 1 || label[0] != '0') && label.toInt() in 0..255
            }
            return if (ipv4) lower else null
        }
        if (labels.last().all { it in '0'..'9' }) return null
        return lower
    }

    /**
     * IPv6 senza zona (`%` rifiutato): gruppi esadecimali di 1–4 cifre,
     * al massimo un `::`, coda IPv4 ammessa solo in fondo. Senza `::`
     * servono 8 gruppi (6 con coda IPv4); con `::` al massimo 7 (5 con
     * coda), perché la compressione sostituisce almeno un gruppo.
     */
    private fun isValidIpv6(text: String): Boolean {
        if (text.isEmpty() || '%' in text || '.' in text && ':' !in text) return false
        var body = text
        var ipv4Tail = false
        if ('.' in text) {
            val lastColon = text.lastIndexOf(':')
            if (lastColon < 0) return false
            val tail = text.substring(lastColon + 1)
            val octets = tail.split('.')
            if (octets.size != 4 || octets.any {
                    it.isEmpty() || it.length > 3 || !it.all { c -> c in '0'..'9' } ||
                        (it.length > 1 && it[0] == '0') || it.toInt() !in 0..255
                }
            ) {
                return false
            }
            ipv4Tail = true
            body = text.substring(0, lastColon + 1) + "0"
        }
        val halves = body.split("::")
        if (halves.size > 2) return false
        fun groups(part: String): List<String>? = when {
            part.isEmpty() -> emptyList()
            part.startsWith(":") || part.endsWith(":") -> null
            else -> part.split(':').takeIf { list ->
                list.all { g -> g.length in 1..4 && g.all { it.isHexDigit() } }
            }
        }
        val left = groups(halves[0]) ?: return false
        val maxGroups = if (ipv4Tail) 7 else 8
        if (halves.size == 1) return left.size == maxGroups
        val right = groups(halves[1]) ?: return false
        return left.size + right.size < maxGroups
    }

    /**
     * «Apri l'app prima» e apertura ricordata non anticipano U: con una
     * pagina attiva il primo passo resta PLAY (o la ripresa R del piano),
     * mai la navigazione. Eccezione: il tocco sull'avviso di ripartenza
     * (Piano N° 39) è un privilegio esplicito e apre subito, U compresa.
     * Senza app apribile U non si tenta affatto, quindi niente rinvio.
     */
    fun deferLaunchFirst(hasPage: Boolean, tapWindowActive: Boolean, canOpenApp: Boolean): Boolean =
        hasPage && canOpenApp && !tapWindowActive

    /**
     * Decisione dell'apertura, matrice pura. [snapshotPresent]: pagina
     * letta a inizio tentativo; [freshMatchesSnapshot]: rilettura fresca
     * identica allo snapshot (cancellata, cambiata o aggiunta durante il
     * tentativo = L normale, mai la pagina nuova). [guardsPass]: guardie
     * del tentativo tutte fresche (sequenza, servizio attivo, fase ferma,
     * fuori chiamata/silenzio/pausa, nessuna domanda «chiedi», uscita
     * ammessa, nessun errore di sessione bloccante, app e pacchetto
     * invariati). [targetPresent]: preflight del gestore VIEW nell'app
     * (null = query fallita: come nessun gestore, ripiego su L).
     * [networkOfflineCertain]: rete certamente assente, letta solo con
     * l'opt-in Piano N° 26 acceso ([networkOptIn]); a opt-in spento U si
     * comporta come L.
     *
     * Ordine: senza pagina identica allo snapshot o senza gestore = L
     * (il ramo L ricontrolla backoff e privilegio come sempre); guardie
     * cadute = [UrlOpenDecision.BLOCKED] senza consumo; offline certo =
     * [UrlOpenDecision.SKIP_OFFLINE] senza consumo e senza ripiego su L;
     * backoff, privilegio o budget che negano = BLOCKED, mai alla cieca.
     */
    fun decide(
        snapshotPresent: Boolean,
        freshMatchesSnapshot: Boolean,
        canOpenApp: Boolean,
        guardsPass: Boolean,
        backoffCanLaunch: Boolean,
        hasPrivilege: Boolean,
        budgetAllowsOpening: Boolean,
        targetPresent: Boolean?,
        networkOptIn: Boolean,
        networkOfflineCertain: Boolean,
    ): UrlOpenDecision {
        if (!snapshotPresent || !freshMatchesSnapshot) return UrlOpenDecision.LAUNCH
        if (!canOpenApp || !guardsPass) return UrlOpenDecision.BLOCKED
        if (networkOptIn && networkOfflineCertain) return UrlOpenDecision.SKIP_OFFLINE
        if (targetPresent != true) return UrlOpenDecision.LAUNCH
        if (!backoffCanLaunch || !hasPrivilege || !budgetAllowsOpening) {
            return UrlOpenDecision.BLOCKED
        }
        return UrlOpenDecision.URL
    }
}

/**
 * Codec delle pagine scelte (chiave `browser_urls` nel file
 * `alwaysmu_urls`, escluso da backup e trasferimento): a righe, niente
 * JSON. `AMURL1`, poi `chiaveApp<TAB>url` ordinate per chiave, al massimo
 * [UrlFallbackPolicy.MAX_PAGES]. La chiave è quella delle opzioni per app
 * (app nota, pacchetto di «Altra app…» o pacchetto risolto della
 * predefinita, mai `@default_music_app`): cambiare predefinita non sposta
 * la pagina. Intestazione sbagliata o tipo corrotto = nessuna pagina;
 * riga corrotta, chiave duplicata o indirizzo invalido si scartano da
 * soli conservando le altre (anche di app non installate); leggere non
 * riscrive mai. Le righe http si leggono da questa versione: una versione
 * precedente le scarta in lettura. Salvare oltre il tetto rifiuta la pagina nuova senza
 * sfrattare le altre; sostituire una chiave esistente è sempre ammesso.
 */
object BrowserUrlCodec {
    const val HEADER = "AMURL1"

    /** Tetto del grezzo: intestazione più [UrlFallbackPolicy.MAX_PAGES] righe piene. */
    const val MAX_RAW_CHARS = 70_000

    /**
     * Chiave app valida da persistere: nome di pacchetto (app nota,
     * personalizzata o predefinita risolta), mai la chiave speciale.
     */
    fun isValidAppKey(key: String): Boolean = MethodStatsCodec.isValidPackage(key)

    /** Pagine valide dal grezzo, per chiave in ordine; mai eccezioni, mai riscritture. */
    fun parse(raw: String?): Map<String, String> {
        if (raw.isNullOrEmpty() || raw.length > MAX_RAW_CHARS) return emptyMap()
        val lines = raw.split('\n')
        if (lines.first() != HEADER) return emptyMap()
        val book = LinkedHashMap<String, String>()
        for (line in lines.drop(1)) {
            if (book.size >= UrlFallbackPolicy.MAX_PAGES) break
            val fields = line.split('\t')
            if (fields.size != 2) continue
            val key = fields[0]
            if (!isValidAppKey(key) || key in book) continue
            val url = UrlFallbackPolicy.normalizedOrNull(fields[1]) ?: continue
            book[key] = url
        }
        return book.toSortedMap()
    }

    /** Grezzo da salvare: solo voci valide, indirizzi normalizzati, chiavi ordinate. */
    fun write(book: Map<String, String>): String {
        val sb = StringBuilder(HEADER)
        val valid = book.entries
            .filter { (key, _) -> isValidAppKey(key) }
            .mapNotNull { (key, url) -> UrlFallbackPolicy.normalizedOrNull(url)?.let { key to it } }
            .sortedBy { it.first }
            .take(UrlFallbackPolicy.MAX_PAGES)
        for ((key, url) in valid) {
            sb.append('\n').append(key).append('\t').append(url)
        }
        return sb.toString()
    }

    /**
     * Copia con la pagina di [key] salvata o sostituita, altre voci
     * conservate; null se chiave o indirizzo sono invalidi o se è una
     * chiave nuova oltre [UrlFallbackPolicy.MAX_PAGES] (nessuno sfratto).
     */
    fun put(book: Map<String, String>, key: String, url: String): Map<String, String>? {
        if (!isValidAppKey(key)) return null
        val normalized = UrlFallbackPolicy.normalizedOrNull(url) ?: return null
        if (key !in book && book.size >= UrlFallbackPolicy.MAX_PAGES) return null
        return (book + (key to normalized)).toSortedMap()
    }

    /** Copia senza la pagina di [key] (disattivata), altre voci conservate. */
    fun remove(book: Map<String, String>, key: String): Map<String, String> =
        (book - key).toSortedMap()
}

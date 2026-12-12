package com.alwaysmu.app

/**
 * Controllo di compatibilità in sola lettura (Piano N° 21, Fase A): che cosa
 * un'app dichiara e che cosa risulta presente ora, senza avviare la musica,
 * senza aprirla e senza inviarle comandi. «Dichiarato» e «presente ora» non
 * sono «provato»: l'esito vero di un comando si vede solo sul telefono, con
 * una prova reale (Fase B, decisione di Lorenzo). Qui solo logica pura:
 * righe, sintesi e codec della tabella degli ultimi controlli; le letture
 * Android stanno in `MusicController.compatibilityProbe`.
 */

/** Metodi controllati, nell'ordine mostrato: S N R B K L più Q (ricerca vuota) e U (pagina scelta). */
enum class CompatibilityMethod(val code: Char) {
    SESSION('S'),
    NOTIFICATION('N'),
    BROWSER('R'),
    APP_BUTTON('B'),
    SYSTEM_KEY('K'),
    LAUNCH('L'),
    EMPTY_SEARCH('Q'),
    URL_PAGE('U');

    companion object {
        fun fromCode(code: Char): CompatibilityMethod? = entries.firstOrNull { it.code == code }
    }
}

/**
 * Esito chiuso di una riga, con codice breve per la tabella persistita
 * (corrispondenza uno a uno con l'enum). Mai un punteggio e mai «provato»:
 * un comando dichiarato o presente ora può comunque non far partire la musica.
 */
enum class CompatibilityOutcome(val code: String) {
    DICHIARATO("DIC"),
    NON_DICHIARATO("NDI"),
    PRESENTE_ORA("PRE"),
    ASSENTE_ORA("ASS"),
    NON_VERIFICABILE("NVE"),
    PERMESSO_MANCANTE("PER"),
    OPT_IN_SPENTO("OPT"),
    SEMPRE_POSSIBILE("SEM"),
    NON_APPLICABILE("NAP");

    companion object {
        fun fromCode(code: String): CompatibilityOutcome? = entries.firstOrNull { it.code == code }
    }
}

/**
 * Dettaglio chiuso di una riga, con codice breve per la tabella persistita.
 * Solo codici: mai etichette, titoli, testi di notifica o nomi di dispositivo.
 * Per la sessione il dettaglio è lo stato dichiarato dalla sessione (mai il
 * titolo del brano); per il Play dalla notifica non si distingue tra pulsante
 * ambiguo, Pause presente o nessun pulsante: conta solo se ora c'è un unico
 * Play sicuro secondo [NotificationPlayPolicy].
 */
enum class CompatibilityDetail(val code: String) {
    NESSUNO("NON"),
    SESSIONE_NESSUNA("SNO"),
    SESSIONE_FERMA("SST"),
    SESSIONE_PAUSA("SPA"),
    SESSIONE_RIPRODUZIONE("SPL"),
    SESSIONE_AVANZAMENTO("SFF"),
    SESSIONE_RIAVVOLGIMENTO("SRW"),
    SESSIONE_CARICAMENTO("SBU"),
    SESSIONE_ERRORE("SER"),
    SESSIONE_COLLEGAMENTO("SCO"),
    SESSIONE_BRANO_PRECEDENTE("SPP"),
    SESSIONE_BRANO_SUCCESSIVO("SPN"),
    SESSIONE_CODA("SPQ"),
    SESSIONE_ALTRO("SAL"),
    NESSUNA_SESSIONE("NSE"),
    ACCESSO_NOTIFICHE_MANCANTE("ANM"),
    STANDARD_SENZA_ACCESSO("SSA"),
    PLAY_UNICO_PRESENTE("PUP"),
    NESSUN_PLAY_UNICO("NPU"),
    NOTIFICHE_NON_GUARDATE("NNG"),
    SOLO_COMPLETA("SCL"),
    SERVIZIO_DICHIARATO("SDI"),
    NESSUN_SERVIZIO("NSV"),
    RICEVITORE_DICHIARATO("RDI"),
    NESSUN_RICEVITORE("NRV"),
    INVIABILE_NON_GARANTITO("ING"),
    ICONA_LAUNCHER("ILA"),
    SENZA_ICONA_LAUNCHER("SIL"),
    OPT_IN_ACCESO("OAC"),
    OPT_IN_SPENTO("OSP"),
    OPT_IN_ACCESO_SENZA_LAUNCHER("OAS"),
    OPT_IN_SPENTO_SENZA_LAUNCHER("OSS"),
    PAGINA_NON_IMPOSTATA("PNO"),
    PAGINA_IMPOSTATA_GESTORE_DICHIARATO("PGD"),
    PAGINA_IMPOSTATA_NESSUN_GESTORE("PNG");

    companion object {
        fun fromCode(code: String): CompatibilityDetail? = entries.firstOrNull { it.code == code }
    }
}

/** Una riga del controllo: metodo, esito a parole (nell'interfaccia) e dettaglio. */
data class CompatibilityRow(
    val method: CompatibilityMethod,
    val outcome: CompatibilityOutcome,
    val detail: CompatibilityDetail,
)

/**
 * Sintesi pura del controllo, senza punteggi: dice solo se risulta un modo
 * dichiarato o presente senza aprire l'app, se non ne risulta nessuno tra
 * quelli verificabili, o se l'app non risulta installata o avviabile.
 */
enum class CompatibilitySynthesis {
    NON_RILEVATA,
    DICHIARA_SENZA_APERTURA,
    DICHIARA_SENZA_APERTURA_SENZA_LAUNCHER,
    NESSUN_DICHIARATO_SENZA_APERTURA,
    NESSUN_DICHIARATO_SENZA_APERTURA_CON_RICERCA_VUOTA,
    NESSUN_DICHIARATO_SENZA_APERTURA_SENZA_LAUNCHER,
    NON_VERIFICABILE_SENZA_APERTURA,
    NON_VERIFICABILE_SENZA_APERTURA_CON_RICERCA_VUOTA,
    NON_VERIFICABILE_SENZA_APERTURA_SENZA_LAUNCHER,
}

/**
 * Dati grezzi già letti da `MusicController` per costruire le righe.
 * [sessionStates] e [notificationPlayPresent] sono null quando non sono
 * stati guardati (standard, accesso mancante o opt-in spento): la policy li
 * ignora comunque fuori dalle condizioni in cui possono essere letti, così
 * nella standard la sessione non risulta mai «assente» e le notifiche non
 * risultano mai guardate.
 */
data class CompatibilityProbeInput(
    val completa: Boolean,
    val notificationAccess: Boolean,
    val sessionStates: List<Int>?,
    val notificationPlayPresent: Boolean?,
    val browserDeclared: Boolean,
    val mediaButtonDeclared: Boolean,
    val launcherDeclared: Boolean,
    val emptySearchDeclared: Boolean,
    val emptySearchOptIn: Boolean,
    val notificationOptIn: Boolean,
    val installedDetected: Boolean,
    /** Pagina scelta impostata per l'app (Piano N° 33); mai l'indirizzo qui. */
    val urlPageSet: Boolean = false,
    /** Gestore VIEW dichiarato nell'app per la pagina; interrogato solo se impostata. */
    val urlHandlerDeclared: Boolean = false,
)

/** Permessi di AlwaysMu rilevanti per il controllo (sola lettura, mai chiesti qui). */
data class CompatibilityPermissions(
    val canLaunchFromBackground: Boolean,
    /** Solo nella completa; nella standard null (l'accesso non esiste). */
    val notificationAccess: Boolean?,
)

/** Risultato del controllo statico di un pacchetto, senza contesto «adesso». */
data class CompatibilityProbe(
    val pkg: String,
    val installedDetected: Boolean,
    /** `versionCode` dell'app controllata, -1 se ignoto. */
    val versionCode: Long,
    val completa: Boolean,
    val rows: List<CompatibilityRow>,
    val synthesis: CompatibilitySynthesis,
    val permissions: CompatibilityPermissions,
)

/** Pausa di AlwaysMu in corso, per il solo contesto informativo «Adesso». */
enum class CompatibilitySnooze {
    NESSUNA,
    A_TEMPO,
    FINO_ALLA_CONNESSIONE,
}

/**
 * Contesto «Adesso» (chiamata, fase, ore di silenzio, pausa): solo
 * informativo, non blocca il controllo e non viene mai persistito.
 */
data class CompatibilityContextNow(
    val inCall: Boolean,
    val phase: PlaybackPhase,
    val quiet: Boolean,
    val snooze: CompatibilitySnooze,
)

/**
 * Un controllo salvato nella tabella: solo pacchetto, data, flavor,
 * versione dell'app e codici delle righe. Mai etichette, titoli, testi di
 * notifica, dispositivi o modello del telefono.
 */
data class CompatibilityCheck(
    val pkg: String,
    val epochMs: Long,
    val completa: Boolean,
    val versionCode: Long,
    val rows: List<CompatibilityRow>,
)

/** Logica pura del controllo di compatibilità (Piano N° 21, Fase A). */
object CompatibilityPolicy {

    /** Brave: nota fissa in schermata, nessuna classificazione generica dei browser. */
    const val BRAVE_PACKAGE = "com.brave.browser"

    /**
     * Righe S N R B K L Q U dai dati grezzi. Pagina scelta U (Piano N° 33):
     * nessuna pagina = opzione spenta con dettaglio «pagina non impostata»;
     * pagina impostata e gestore VIEW dichiarato = dichiarato; pagina
     * impostata senza gestore = non dichiarato (al tentativo si ripiega
     * sull'apertura L). Solo codici chiusi: indirizzo e host mai in riga
     * o in tabella, e la sintesi non cambia per U. Sessione: nella completa con
     * accesso, presente ora (con lo stato) o assente ora; completa senza
     * accesso, permesso mancante; standard, non verificabile (mai assente:
     * senza accesso alle notifiche AlwaysMu non può vederla). Play dalla
     * notifica: solo completa e solo con l'opt-in per app acceso; spento =
     * notifiche non guardate, standard = non applicabile. Ripresa e tasto
     * all'app dalle evidenze dichiarate ([CommandableEvidence], Piano N° 42),
     * apertura dall'icona nel launcher («senza icona» non vuol dire «non
     * installata»), tasto di sistema sempre inviabile con esito non
     * garantito, ricerca vuota dichiarata o no con l'opt-in nel dettaglio.
     */
    fun rows(input: CompatibilityProbeInput): List<CompatibilityRow> = listOf(
        sessionRow(input),
        notificationRow(input),
        CompatibilityRow(
            CompatibilityMethod.BROWSER,
            if (input.browserDeclared) CompatibilityOutcome.DICHIARATO
            else CompatibilityOutcome.NON_DICHIARATO,
            if (input.browserDeclared) CompatibilityDetail.SERVIZIO_DICHIARATO
            else CompatibilityDetail.NESSUN_SERVIZIO,
        ),
        CompatibilityRow(
            CompatibilityMethod.APP_BUTTON,
            if (input.mediaButtonDeclared) CompatibilityOutcome.DICHIARATO
            else CompatibilityOutcome.NON_DICHIARATO,
            if (input.mediaButtonDeclared) CompatibilityDetail.RICEVITORE_DICHIARATO
            else CompatibilityDetail.NESSUN_RICEVITORE,
        ),
        CompatibilityRow(
            CompatibilityMethod.SYSTEM_KEY,
            CompatibilityOutcome.SEMPRE_POSSIBILE,
            CompatibilityDetail.INVIABILE_NON_GARANTITO,
        ),
        CompatibilityRow(
            CompatibilityMethod.LAUNCH,
            if (input.launcherDeclared) CompatibilityOutcome.DICHIARATO
            else CompatibilityOutcome.NON_DICHIARATO,
            if (input.launcherDeclared) CompatibilityDetail.ICONA_LAUNCHER
            else CompatibilityDetail.SENZA_ICONA_LAUNCHER,
        ),
        CompatibilityRow(
            CompatibilityMethod.EMPTY_SEARCH,
            if (input.emptySearchDeclared) CompatibilityOutcome.DICHIARATO
            else CompatibilityOutcome.NON_DICHIARATO,
            when {
                input.emptySearchOptIn && input.launcherDeclared ->
                    CompatibilityDetail.OPT_IN_ACCESO
                input.emptySearchOptIn -> CompatibilityDetail.OPT_IN_ACCESO_SENZA_LAUNCHER
                input.launcherDeclared -> CompatibilityDetail.OPT_IN_SPENTO
                else -> CompatibilityDetail.OPT_IN_SPENTO_SENZA_LAUNCHER
            },
        ),
        CompatibilityRow(
            CompatibilityMethod.URL_PAGE,
            when {
                !input.urlPageSet -> CompatibilityOutcome.OPT_IN_SPENTO
                input.urlHandlerDeclared -> CompatibilityOutcome.DICHIARATO
                else -> CompatibilityOutcome.NON_DICHIARATO
            },
            when {
                !input.urlPageSet -> CompatibilityDetail.PAGINA_NON_IMPOSTATA
                input.urlHandlerDeclared ->
                    CompatibilityDetail.PAGINA_IMPOSTATA_GESTORE_DICHIARATO
                else -> CompatibilityDetail.PAGINA_IMPOSTATA_NESSUN_GESTORE
            },
        ),
    )

    private fun sessionRow(input: CompatibilityProbeInput): CompatibilityRow = when {
        !input.completa -> CompatibilityRow(
            CompatibilityMethod.SESSION,
            CompatibilityOutcome.NON_VERIFICABILE,
            CompatibilityDetail.STANDARD_SENZA_ACCESSO,
        )
        !input.notificationAccess -> CompatibilityRow(
            CompatibilityMethod.SESSION,
            CompatibilityOutcome.PERMESSO_MANCANTE,
            CompatibilityDetail.ACCESSO_NOTIFICHE_MANCANTE,
        )
        input.sessionStates.isNullOrEmpty() -> CompatibilityRow(
            CompatibilityMethod.SESSION,
            CompatibilityOutcome.ASSENTE_ORA,
            CompatibilityDetail.NESSUNA_SESSIONE,
        )
        else -> CompatibilityRow(
            CompatibilityMethod.SESSION,
            CompatibilityOutcome.PRESENTE_ORA,
            sessionDetail(pickSessionState(input.sessionStates)),
        )
    }

    private fun notificationRow(input: CompatibilityProbeInput): CompatibilityRow = when {
        !input.completa -> CompatibilityRow(
            CompatibilityMethod.NOTIFICATION,
            CompatibilityOutcome.NON_APPLICABILE,
            CompatibilityDetail.SOLO_COMPLETA,
        )
        !input.notificationOptIn -> CompatibilityRow(
            CompatibilityMethod.NOTIFICATION,
            CompatibilityOutcome.OPT_IN_SPENTO,
            CompatibilityDetail.NOTIFICHE_NON_GUARDATE,
        )
        !input.notificationAccess -> CompatibilityRow(
            CompatibilityMethod.NOTIFICATION,
            CompatibilityOutcome.PERMESSO_MANCANTE,
            CompatibilityDetail.ACCESSO_NOTIFICHE_MANCANTE,
        )
        input.notificationPlayPresent == true -> CompatibilityRow(
            CompatibilityMethod.NOTIFICATION,
            CompatibilityOutcome.PRESENTE_ORA,
            CompatibilityDetail.PLAY_UNICO_PRESENTE,
        )
        else -> CompatibilityRow(
            CompatibilityMethod.NOTIFICATION,
            CompatibilityOutcome.ASSENTE_ORA,
            CompatibilityDetail.NESSUN_PLAY_UNICO,
        )
    }

    /**
     * Stato da mostrare se l'app ha più sessioni: riproduzione prima, poi
     * caricamento e salti, pausa, errore, ferma. Solo il codice di stato,
     * mai il titolo.
     */
    fun pickSessionState(states: List<Int>): Int {
        val priority = listOf(
            PlaybackPhases.STATE_PLAYING,
            PlaybackPhases.STATE_BUFFERING,
            PlaybackPhases.STATE_CONNECTING,
            PlaybackPhases.STATE_FAST_FORWARDING,
            PlaybackPhases.STATE_REWINDING,
            PlaybackPhases.STATE_SKIPPING_TO_NEXT,
            PlaybackPhases.STATE_SKIPPING_TO_PREVIOUS,
            PlaybackPhases.STATE_SKIPPING_TO_QUEUE_ITEM,
            PlaybackPhases.STATE_PAUSED,
            PlaybackPhases.STATE_ERROR,
            PlaybackPhases.STATE_STOPPED,
            PlaybackPhases.STATE_NONE,
        )
        return priority.firstOrNull { it in states } ?: states.first()
    }

    private fun sessionDetail(state: Int): CompatibilityDetail = when (state) {
        PlaybackPhases.STATE_NONE -> CompatibilityDetail.SESSIONE_NESSUNA
        PlaybackPhases.STATE_STOPPED -> CompatibilityDetail.SESSIONE_FERMA
        PlaybackPhases.STATE_PAUSED -> CompatibilityDetail.SESSIONE_PAUSA
        PlaybackPhases.STATE_PLAYING -> CompatibilityDetail.SESSIONE_RIPRODUZIONE
        PlaybackPhases.STATE_FAST_FORWARDING -> CompatibilityDetail.SESSIONE_AVANZAMENTO
        PlaybackPhases.STATE_REWINDING -> CompatibilityDetail.SESSIONE_RIAVVOLGIMENTO
        PlaybackPhases.STATE_BUFFERING -> CompatibilityDetail.SESSIONE_CARICAMENTO
        PlaybackPhases.STATE_ERROR -> CompatibilityDetail.SESSIONE_ERRORE
        PlaybackPhases.STATE_CONNECTING -> CompatibilityDetail.SESSIONE_COLLEGAMENTO
        PlaybackPhases.STATE_SKIPPING_TO_PREVIOUS -> CompatibilityDetail.SESSIONE_BRANO_PRECEDENTE
        PlaybackPhases.STATE_SKIPPING_TO_NEXT -> CompatibilityDetail.SESSIONE_BRANO_SUCCESSIVO
        PlaybackPhases.STATE_SKIPPING_TO_QUEUE_ITEM -> CompatibilityDetail.SESSIONE_CODA
        else -> CompatibilityDetail.SESSIONE_ALTRO
    }

    /**
     * Sintesi dalle righe: un modo senza apertura conta solo se dichiarato
     * (ripresa, tasto all'app) o presente ora (sessione, Play dalla
     * notifica); il tasto di sistema è sempre inviabile ma non è una
     * dichiarazione dell'app, e la ricerca vuota può aprire l'app, quindi
     * nessuno dei due basta per «dichiara modi senza aprirla». Se sessione o
     * notifica non sono verificabili (standard, permesso o opt-in spento)
     * la sintesi lo dice invece di affermare che non c'è nessun comando.
     */
    fun synthesis(rows: List<CompatibilityRow>, installedDetected: Boolean): CompatibilitySynthesis {
        if (!installedDetected) return CompatibilitySynthesis.NON_RILEVATA
        fun row(method: CompatibilityMethod): CompatibilityRow? = rows.firstOrNull { it.method == method }
        val withoutOpening = listOf(
            CompatibilityMethod.SESSION,
            CompatibilityMethod.NOTIFICATION,
            CompatibilityMethod.BROWSER,
            CompatibilityMethod.APP_BUTTON,
        ).any { method ->
            val outcome = row(method)?.outcome
            outcome == CompatibilityOutcome.DICHIARATO || outcome == CompatibilityOutcome.PRESENTE_ORA
        }
        val launcher = row(CompatibilityMethod.LAUNCH)?.outcome == CompatibilityOutcome.DICHIARATO
        if (withoutOpening) {
            return if (launcher) CompatibilitySynthesis.DICHIARA_SENZA_APERTURA
            else CompatibilitySynthesis.DICHIARA_SENZA_APERTURA_SENZA_LAUNCHER
        }
        val unverifiable = listOf(CompatibilityMethod.SESSION, CompatibilityMethod.NOTIFICATION)
            .any { method ->
                when (row(method)?.outcome) {
                    CompatibilityOutcome.NON_VERIFICABILE,
                    CompatibilityOutcome.PERMESSO_MANCANTE,
                    CompatibilityOutcome.OPT_IN_SPENTO -> true
                    else -> false
                }
            }
        val emptySearchUsable = launcher &&
            row(CompatibilityMethod.EMPTY_SEARCH)?.outcome == CompatibilityOutcome.DICHIARATO &&
            row(CompatibilityMethod.EMPTY_SEARCH)?.detail == CompatibilityDetail.OPT_IN_ACCESO
        return when {
            !launcher && unverifiable ->
                CompatibilitySynthesis.NON_VERIFICABILE_SENZA_APERTURA_SENZA_LAUNCHER
            !launcher -> CompatibilitySynthesis.NESSUN_DICHIARATO_SENZA_APERTURA_SENZA_LAUNCHER
            unverifiable && emptySearchUsable ->
                CompatibilitySynthesis.NON_VERIFICABILE_SENZA_APERTURA_CON_RICERCA_VUOTA
            unverifiable -> CompatibilitySynthesis.NON_VERIFICABILE_SENZA_APERTURA
            emptySearchUsable ->
                CompatibilitySynthesis.NESSUN_DICHIARATO_SENZA_APERTURA_CON_RICERCA_VUOTA
            else -> CompatibilitySynthesis.NESSUN_DICHIARATO_SENZA_APERTURA
        }
    }

    /** true se l'app è cambiata dopo il controllo: versioni note e diverse. */
    fun isVersionChanged(storedVersionCode: Long, currentVersionCode: Long): Boolean =
        storedVersionCode != UNKNOWN_VERSION_CODE &&
            currentVersionCode != UNKNOWN_VERSION_CODE &&
            storedVersionCode != currentVersionCode

    const val UNKNOWN_VERSION_CODE = -1L

    /**
     * Ordine della tabella «Ultimi controlli»: etichetta nota o pacchetto,
     * senza distinzione di maiuscole, spareggio sul pacchetto. Il tocco su
     * una riga non cambia mai l'app selezionata: è sola lettura.
     */
    fun sortedForTable(
        checks: List<CompatibilityCheck>,
        labels: Map<String, String?>,
    ): List<CompatibilityCheck> = checks.sortedWith(
        compareBy<CompatibilityCheck> { (labels[it.pkg]?.takeIf { label -> label.isNotBlank() } ?: it.pkg).lowercase() }
            .thenBy { it.pkg },
    )
}

/**
 * Codec della tabella degli ultimi controlli (chiave `compat_checks` nel
 * file `alwaysmu_diag`, accanto a `method_stats` ed `event_log`; nessun file
 * nuovo, backup invariato). Formato a righe, niente JSON:
 * `AMCOMP1`, poi
 * `pacchetto;epochMs;flavor(S/C);versionCodeApp;S=codice.dettaglio,N=…,R=…,B=…,K=…,L=…,Q=…,U=…`
 * con codici brevi chiusi in corrispondenza uno a uno con gli enum. Solo
 * pacchetti e codici: mai etichette, titoli, testi di notifica, dispositivi
 * o modello. Ultimo controllo per pacchetto, tetto di [MAX_CHECKS] con via
 * le più vecchie, parsing fail-closed riga per riga: intestazione sbagliata
 * = tabella vuota, riga corrotta scartata da sola, codice sconosciuto
 * ignorato con il resto della riga conservato, mai crash. La riscrittura
 * avviene solo dopo un controllo esplicito riuscito (o l'azzeramento della
 * diagnostica): leggere una tabella corrotta non la riscrive.
 */
object CompatibilityChecksCodec {
    const val HEADER = "AMCOMP1"
    const val MAX_CHECKS = 32
    const val MAX_RAW_CHARS = 16_384
    const val MAX_PACKAGE_CHARS = 100

    /** Istante sensato: dal 2000 al 2100; fuori intervallo la riga si scarta. */
    const val MIN_EPOCH_MS = 946_684_800_000L
    const val MAX_EPOCH_MS = 4_102_444_800_000L
    private const val MAX_VERSION_CODE = 1_000_000_000_000_000L
    private val PACKAGE = Regex("^[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z0-9_]+)+$")

    /**
     * Pacchetto valido da persistere: lunghezza e caratteri da nome di
     * pacchetto Android. Vuoto e chiave speciale `@default_music_app`
     * rifiutati: in tabella va solo il pacchetto risolto.
     */
    fun isValidPackage(pkg: String): Boolean =
        pkg.length in 3..MAX_PACKAGE_CHARS && PACKAGE.matches(pkg)

    fun isSensibleEpochMs(epochMs: Long): Boolean = epochMs in MIN_EPOCH_MS..MAX_EPOCH_MS

    fun isValidVersionCode(versionCode: Long): Boolean =
        versionCode == CompatibilityPolicy.UNKNOWN_VERSION_CODE ||
            versionCode in 0..MAX_VERSION_CODE

    fun parse(raw: String?): List<CompatibilityCheck> {
        if (raw.isNullOrEmpty() || raw.length > MAX_RAW_CHARS) return emptyList()
        val lines = raw.split('\n')
        if (lines.first() != HEADER) return emptyList()
        val checks = mutableListOf<CompatibilityCheck>()
        for (line in lines.drop(1)) {
            if (line.isBlank()) continue
            val check = parseLine(line) ?: continue
            checks.removeAll { it.pkg == check.pkg }
            checks += check
        }
        return trimOldest(checks)
    }

    private fun parseLine(line: String): CompatibilityCheck? {
        val fields = line.split(';')
        if (fields.size != 5) return null
        val pkg = fields[0]
        if (!isValidPackage(pkg)) return null
        val epochMs = fields[1].toLongOrNull()?.takeIf { isSensibleEpochMs(it) } ?: return null
        val completa = when (fields[2]) {
            "C" -> true
            "S" -> false
            else -> return null
        }
        val versionCode = fields[3].toLongOrNull()?.takeIf { isValidVersionCode(it) } ?: return null
        val rows = LinkedHashMap<CompatibilityMethod, CompatibilityRow>()
        for (entry in fields[4].split(',')) {
            parseEntry(entry)?.let { row -> rows[row.method] = row }
        }
        return CompatibilityCheck(
            pkg = pkg,
            epochMs = epochMs,
            completa = completa,
            versionCode = versionCode,
            rows = CompatibilityMethod.entries.mapNotNull { rows[it] },
        )
    }

    /** Voce `S=DIC.xxx`: metodo, esito o dettaglio sconosciuti = voce ignorata. */
    private fun parseEntry(entry: String): CompatibilityRow? {
        if (entry.length < 7 || entry[1] != '=') return null
        val method = CompatibilityMethod.fromCode(entry[0]) ?: return null
        val codes = entry.substring(2).split('.')
        if (codes.size != 2) return null
        val outcome = CompatibilityOutcome.fromCode(codes[0]) ?: return null
        val detail = CompatibilityDetail.fromCode(codes[1]) ?: return null
        return CompatibilityRow(method, outcome, detail)
    }

    fun write(checks: List<CompatibilityCheck>): String {
        val valid = mutableListOf<CompatibilityCheck>()
        for (check in checks) {
            if (!isValidPackage(check.pkg) || !isSensibleEpochMs(check.epochMs) ||
                !isValidVersionCode(check.versionCode)
            ) {
                continue
            }
            valid.removeAll { it.pkg == check.pkg }
            valid += check
        }
        val sb = StringBuilder(HEADER)
        for (check in trimOldest(valid)) {
            sb.append('\n').append(check.pkg)
                .append(';').append(check.epochMs)
                .append(';').append(if (check.completa) 'C' else 'S')
                .append(';').append(check.versionCode)
                .append(';')
            val byMethod = check.rows.associateBy { it.method }
            sb.append(
                CompatibilityMethod.entries.mapNotNull { byMethod[it] }
                    .joinToString(",") { row ->
                        "${row.method.code}=${row.outcome.code}.${row.detail.code}"
                    },
            )
        }
        return sb.toString()
    }

    /**
     * Copia con [check] come ultimo controllo del suo pacchetto; oltre
     * [MAX_CHECKS] via le più vecchie. Un controllo non valido (pacchetto
     * vuoto o speciale, data o versione fuori intervallo) non cambia nulla.
     */
    fun put(checks: List<CompatibilityCheck>, check: CompatibilityCheck): List<CompatibilityCheck> {
        if (!isValidPackage(check.pkg) || !isSensibleEpochMs(check.epochMs) ||
            !isValidVersionCode(check.versionCode)
        ) {
            return checks
        }
        val copy = checks.filterNot { it.pkg == check.pkg }.toMutableList()
        copy += check
        return trimOldest(copy)
    }

    private fun trimOldest(checks: List<CompatibilityCheck>): List<CompatibilityCheck> {
        val copy = checks.toMutableList()
        while (copy.size > MAX_CHECKS) {
            val oldest = copy.minByOrNull { it.epochMs } ?: break
            copy.remove(oldest)
        }
        return copy
    }
}

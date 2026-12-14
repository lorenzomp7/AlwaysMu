package com.alwaysmu.app

/**
 * Capacità dichiarata da un'app installata che AlwaysMu può usare per
 * comandarla (Piano N° 42), in ordine di preferenza: ripresa senza aprire
 * l'app, tasto diretto all'app, ricerca vuota. È solo un'annotazione
 * ricavata dalle dichiarazioni dell'app: non garantisce che il comando
 * funzioni e non sceglie mai l'app da sola.
 */
enum class CommandCapability {
    /** Servizio multimediale esportato (classico o Media3): ripresa senza aprire l'app. */
    RESUME_WITHOUT_OPENING,

    /** Ricevitore MEDIA_BUTTON esportato: tasto PLAY diretto all'app. */
    DIRECT_BUTTON,

    /** Attività MEDIA_PLAY_FROM_SEARCH esportata: ricerca vuota (opt-in per app, Piano N° 13). */
    EMPTY_SEARCH,
}

/**
 * Evidenze di comandabilità (Piano N° 42): insiemi di pacchetti che
 * dichiarano un servizio multimediale ([browser]), un ricevitore
 * MEDIA_BUTTON ([mediaButton]) o un'attività play-from-search
 * ([playFromSearch]) utilizzabili, più i pacchetti avviabili dal
 * launcher ([launcher]). Le query Android stanno in `MusicController`;
 * qui arrivano solo insiemi di pacchetti, senza API Android.
 */
data class CommandableEvidence(
    val browser: Set<String>,
    val mediaButton: Set<String>,
    val playFromSearch: Set<String>,
    val launcher: Set<String>,
)

/**
 * Scoperta delle app comandabili (Piano N° 42), pura e testata: dalle
 * evidenze ricava le capacità ordinate di ogni pacchetto, un punteggio
 * per l'ordinamento del dialogo di scelta app (Piano N° 63) e
 * l'eventuale suggerimento per la prima configurazione. Sola
 * annotazione e nessuna scelta automatica: `selected_app` non viene
 * mai toccato qui. La voce «App musicale predefinita del telefono» è una scelta
 * esplicita dell'utente risolta a ogni apertura da
 * [DefaultMusicAppPolicy] (selettore `CATEGORY_APP_MUSIC`, non un
 * ruolo Android da leggere): qui si annotano solo le capacità del
 * pacchetto risolto, anche senza icona nel launcher per i soli
 * comandi senza apertura.
 */
object CommandableAppsPolicy {

    /**
     * Evidenze dai candidati dichiarati dalle app, con gli stessi criteri
     * dei comandi veri: per la ripresa [BrowserPicker.pick] (servizio
     * esportato, senza permesso, azione classica o Media3), per il tasto
     * diretto [ReceiverPicker.pick] e per la ricerca vuota
     * [PlayFromSearchPolicy.pickTarget] (esportato e senza permesso).
     * Pacchetti vuoti e [ownPackage] (AlwaysMu) esclusi da ogni insieme.
     */
    fun evidenceFromCandidates(
        browserCandidates: List<BrowserCandidate>,
        mediaButtonCandidates: List<ReceiverCandidate>,
        playFromSearchCandidates: List<ReceiverCandidate>,
        launcherPackages: Collection<String>,
        ownPackage: String,
    ): CommandableEvidence {
        fun usable(pkg: String): Boolean = pkg.isNotBlank() && pkg != ownPackage
        return CommandableEvidence(
            browser = browserCandidates.map { it.pkg }.filter(::usable).distinct()
                .filter { BrowserPicker.pick(browserCandidates, it).isNotEmpty() }
                .toSet(),
            mediaButton = mediaButtonCandidates.map { it.pkg }.filter(::usable).distinct()
                .filter { ReceiverPicker.pick(mediaButtonCandidates, it) != null }
                .toSet(),
            playFromSearch = playFromSearchCandidates.map { it.pkg }.filter(::usable).distinct()
                .filter { PlayFromSearchPolicy.pickTarget(playFromSearchCandidates, it) != null }
                .toSet(),
            launcher = launcherPackages.filter(::usable).toSet(),
        )
    }

    /**
     * Capacità di [pkg] in ordine di preferenza. Vuote se il pacchetto è
     * assente, vuoto, AlwaysMu stessa o non avviabile dal launcher
     * (non installata o senza icona: un'evidenza residua non basta a
     * dichiararla comandabile). Eccezione [allowWithoutLauncher], solo
     * per l'app musicale predefinita appena risolta da Android (la
     * risoluzione stessa prova che è installata): ripresa e tasto
     * diretto si annotano anche senza icona, la ricerca vuota no
     * perché richiede un'apertura che lì è impossibile.
     */
    fun capabilities(
        pkg: String?,
        evidence: CommandableEvidence,
        ownPackage: String,
        allowWithoutLauncher: Boolean = false,
    ): List<CommandCapability> {
        if (pkg.isNullOrBlank() || pkg == ownPackage) return emptyList()
        if (!allowWithoutLauncher && pkg !in evidence.launcher) return emptyList()
        return buildList {
            if (pkg in evidence.browser) add(CommandCapability.RESUME_WITHOUT_OPENING)
            if (pkg in evidence.mediaButton) add(CommandCapability.DIRECT_BUTTON)
            if (pkg in evidence.playFromSearch && pkg in evidence.launcher) {
                add(CommandCapability.EMPTY_SEARCH)
            }
        }
    }

    /**
     * Punteggio di ordinamento: ripresa 4, tasto diretto 2, ricerca vuota
     * 1, così ogni capacità vale più della somma delle successive (la sola
     * ripresa precede tasto + ricerca, il solo tasto precede la sola
     * ricerca) e a pari capacità decide l'etichetta.
     */
    fun score(capabilities: List<CommandCapability>): Int =
        capabilities.distinct().sumOf { capability: CommandCapability ->
            val weight: Int = when (capability) {
                CommandCapability.RESUME_WITHOUT_OPENING -> 4
                CommandCapability.DIRECT_BUTTON -> 2
                CommandCapability.EMPTY_SEARCH -> 1
            }
            weight
        }

    /**
     * «Comandabile senza aprirla» (Piano N° 42): vale per le interfacce
     * dell'Excel, cioè servizio multimediale classico o Media3 (ripresa) e
     * MEDIA_PLAY_FROM_SEARCH (ricerca vuota). Il solo tasto MEDIA_BUTTON
     * resta fuori: lo dichiarano anche app che non sono player.
     */
    fun commandableWithoutOpening(capabilities: List<CommandCapability>): Boolean =
        CommandCapability.RESUME_WITHOUT_OPENING in capabilities ||
            CommandCapability.EMPTY_SEARCH in capabilities

    /**
     * Voci del dialogo con le capacità annotate e le comandabili prima:
     * deduplica per chiave (prima occorrenza, anche per la voce senza
     * chiave «come le impostazioni generali» di «Dispositivi», che resta
     * in testa perché non è un'app, seguita dalla voce «App musicale
     * predefinita» con le capacità del pacchetto risolto, se noto),
     * AlwaysMu e chiavi vuote escluse, poi punteggio decrescente (0 per chi ha
     * solo il tasto diretto) e a pari punteggio lo stesso spareggio della ricerca (Piano N° 63: etichetta
     * normalizzata, etichetta originale, chiave). La ricerca resta
     * sull'etichetta: il sottotitolo con le capacità non è cercabile.
     */
    fun annotate(
        entries: List<AppPickerEntry>,
        evidence: CommandableEvidence,
        ownPackage: String,
    ): List<AppPickerEntry> {
        val seen = HashSet<String?>()
        val annotated = entries.mapNotNull { entry ->
            val key = entry.key
            if (key != null && (key.isBlank() || key == ownPackage)) return@mapNotNull null
            if (!seen.add(key)) return@mapNotNull null
            // Predefinita: capacità del pacchetto risolto all'apertura, se
            // noto e comandabile; la chiave resta quella speciale.
            val isDefault = DefaultMusicAppPolicy.isDefaultKey(key)
            val capabilityPackage = if (isDefault) entry.resolvedPackage else key
            entry.copy(
                capabilities = capabilities(
                    capabilityPackage,
                    evidence,
                    ownPackage,
                    allowWithoutLauncher = isDefault && entry.resolvedWithoutLauncher,
                ),
            )
        }
        return annotated.sortedWith(
            compareByDescending<AppPickerEntry> {
                when {
                    it.key == null -> 2
                    DefaultMusicAppPolicy.isDefaultKey(it.key) -> 1
                    else -> 0
                }
            }
                .thenByDescending {
                    if (commandableWithoutOpening(it.capabilities)) score(it.capabilities) else 0
                }
                .thenBy { AppSearchPolicy.normalize(it.label) }
                .thenBy { it.label }
                .thenBy { it.key.orEmpty() },
        )
    }

    /**
     * L'annotazione «ricerca vuota» deve segnalare che non è scelta nel
     * dispositivo (Piano N° 13): true solo se la capacità è presente e
     * «Riproduci qualcosa» non è scelto (parametro [emptySearchOptIn]), così il sottotitolo non promette un comando
     * che AlwaysMu non invierà.
     */
    fun emptySearchNeedsOptInNote(
        capabilities: List<CommandCapability>,
        emptySearchOptIn: Boolean,
    ): Boolean = CommandCapability.EMPTY_SEARCH in capabilities && !emptySearchOptIn

    /**
     * Suggerimento per la prima configurazione: l'unica app nota
     * installata e comandabile, con le capacità annotate; null se le app
     * note comandabili installate sono zero o più di una (nessuna
     * scelta da suggerire o nessuna preferenza da inventare). [known]
     * arriva già filtrata sulle installate dal chiamante, ma una nota
     * senza icona nel launcher non conta comunque; i duplicati dello
     * stesso pacchetto contano una volta sola. Solo annotazione: chi la
     * mostra non cambia l'app scelta.
     */
    fun singleKnownCommandable(
        known: List<AppPickerEntry>,
        evidence: CommandableEvidence,
        ownPackage: String,
    ): AppPickerEntry? {
        val commandable = annotate(known, evidence, ownPackage)
            .filter { it.key != null && it.capabilities.isNotEmpty() }
        return commandable.singleOrNull()
    }
}

package com.alwaysmu.app

/** Come si chiama una riga della schermata «Dispositivi»: il nome salvato o un testo di riserva. */
enum class DeviceLabel { NAME, UNNAMED_BT, UNNAMED_WIRED, CAR, SPEAKER }

/**
 * Una riga della schermata «Dispositivi» (Piano N° 10, passo 2). [profile] null solo per l'altoparlante
 * senza scelte; [showAddr] quando un'altra riga dello stesso tipo si chiamerebbe uguale (suffisso
 * «…AB:CD»); [showKind] quando si chiamerebbe uguale una riga di tipo diverso (es. «JBL (Bluetooth)» e
 * «JBL (a filo)»); [enabled] per l'altoparlante è «Avvia la musica su» anche l'altoparlante.
 */
data class DeviceRow(
    val key: DeviceKey,
    val profile: DeviceProfile?,
    val label: DeviceLabel,
    val name: String,
    val showAddr: Boolean,
    val connected: Boolean,
    val enabled: Boolean,
    val showKind: Boolean = false,
)

/**
 * Riassunto di una riga: spento, oppure le scelte proprie (null = come le impostazioni generali).
 * L'altoparlante non ha un'attesa propria.
 */
data class RowSummary(
    val off: Boolean,
    val appKey: String?,
    val volumePercent: Int?,
    val keepVolume: Boolean,
    val graceSec: Int?,
    val openAppFirst: Boolean?,
    /** «Solo all'avvio / sempre» del profilo (Piano N° 11), anche senza volume proprio; null = generale. */
    val enforceVolume: Boolean? = null,
    /** «Chiedi alla connessione» (Piano N° 25); per l'altoparlante sempre false. */
    val askOnConnect: Boolean = false,
    /** Tetto al volume (Piano N° 29); null = nessun tetto, anche per l'altoparlante. */
    val maxVolumePercent: Int? = null,
    /** «Salva il volume cambiato a mano» (Piano N° 11); per l'altoparlante sempre false. */
    val saveManualVolume: Boolean = false,
    /** Volume alla disconnessione (Piano N° 30); per l'altoparlante sempre LEAVE. */
    val disconnectVolumeMode: DisconnectVolumeMode = DisconnectVolumeMode.LEAVE,
    /** «Ri-sincronizza il volume alla connessione» (Piano N° 43); mai altoparlante, altrimenti sempre false. */
    val volumeNudge: Boolean = false,
    /** «Alza il volume gradualmente» (Piano N° 28); null = come le generali. */
    val gradualVolume: Boolean? = null,
    /** «Dopo l'avvio torna alla Home» (Piano N° 40); null = come le generali. */
    val homeReturn: Boolean? = null,
    /** «Ignora le ore di silenzio» (Piano N° 16). */
    val ignoreQuietHours: Boolean = false,
    /** Azione senza niente da riprendere (Piano N° 13); null = Niente (nessuna scelta). */
    val emptyAction: EmptyAction? = null,
) {
    val isGlobal: Boolean
        get() = !off && appKey == null && volumePercent == null && graceSec == null &&
            openAppFirst == null && enforceVolume == null && !askOnConnect && maxVolumePercent == null && !saveManualVolume &&
            disconnectVolumeMode == DisconnectVolumeMode.LEAVE && !volumeNudge &&
            gradualVolume == null && homeReturn == null && !ignoreQuietHours && emptyAction == null
}

/**
 * Logica pura della schermata «Dispositivi» (Piano N° 10, passo 2): righe in ordine, scelte dell'app,
 * campo dell'attesa, profilo modificato dal dialogo e riassunto. I testi li mette la schermata.
 */
object DeviceRows {

    /**
     * Altoparlante sempre primo (anche senza profilo), poi i dispositivi dal più recente. Collegato
     * solo il dispositivo attivo (anche rinominato: [DeviceProfiles.find]).
     */
    fun build(book: List<DeviceProfile>, activeKey: DeviceKey?, speakerEnabled: Boolean): List<DeviceRow> {
        val activeProfile = activeKey?.takeIf { it.kind != DeviceKind.SPEAKER }?.let { DeviceProfiles.find(book, it) }
        val speaker = DeviceRow(
            key = DeviceKey.SPEAKER,
            profile = DeviceProfiles.find(book, DeviceKey.SPEAKER),
            label = DeviceLabel.SPEAKER,
            name = "",
            showAddr = false,
            connected = activeKey == DeviceKey.SPEAKER,
            enabled = speakerEnabled,
        )
        val others = book.filter { it.key.kind != DeviceKind.SPEAKER }.asReversed().map { p ->
            DeviceRow(
                key = p.key,
                profile = p,
                label = labelOf(p.key),
                name = p.key.name,
                showAddr = false,
                connected = activeProfile != null && p === activeProfile,
                enabled = p.enabled,
            )
        }
        // Stesso testo visibile (etichetta e nome): tipo diverso → tipo; stesso tipo → indirizzo.
        val rows = others.map { r ->
            val same = others.filter { it !== r && it.label == r.label && it.name == r.name }
            r.copy(
                showAddr = r.key.addr.isNotEmpty() && same.any { it.key.kind == r.key.kind },
                showKind = same.any { it.key.kind != r.key.kind },
            )
        }
        return listOf(speaker) + rows
    }

    private fun labelOf(key: DeviceKey): DeviceLabel = when {
        key.kind == DeviceKind.SPEAKER -> DeviceLabel.SPEAKER
        key.kind == DeviceKind.CAR -> DeviceLabel.CAR
        key.name.isNotEmpty() -> DeviceLabel.NAME
        key.kind == DeviceKind.BLUETOOTH -> DeviceLabel.UNNAMED_BT
        else -> DeviceLabel.UNNAMED_WIRED
    }

    /**
     * Voci del pulsante «App»: null (come le impostazioni generali), la voce
     * «App musicale predefinita del telefono» (Piano N° 42, chiave speciale in testa
     * subito dopo la generale), le app note installate, l'app generale se
     * fuori elenco («Altra app…») e quella del profilo se fuori elenco (es.
     * disinstallata). Nessun «Altra app…» per dispositivo.
     */
    fun appChoices(installedKnown: List<String>, globalKey: String, profileKey: String?): List<String?> {
        val keys = LinkedHashSet<String>()
        keys += DefaultMusicAppPolicy.KEY
        keys += installedKnown
        keys += globalKey
        if (profileKey != null) keys += profileKey
        return listOf<String?>(null) + keys
    }

    /**
     * Campo dell'attesa: vuoto o non valido (qualsiasi carattere che non sia una cifra, segni compresi)
     * → null, come le impostazioni generali. Solo cifre (anche di altre scritture, come la tastiera
     * numerica del telefono) → al massimo 30 s, con second = true solo se il valore superava 30
     * (anche oltre Int).
     */
    fun parseGrace(text: String): Pair<Int?, Boolean> {
        val t = text.trim()
        if (t.isEmpty() || !t.all { it.isDigit() }) return null to false
        val n = t.toIntOrNull() ?: return ConnectGrace.MAX_GRACE_S to true
        return if (n > ConnectGrace.MAX_GRACE_S) ConnectGrace.MAX_GRACE_S to true else n to false
    }

    /** La nota dell'attesa imparata (Piano N° 17) si vede solo a campo vuoto: scritta a mano, vince il campo. */
    fun showsLearnedNote(graceText: String): Boolean = graceText.isBlank()

    /**
     * Attesa effettiva quando supera quella scelta: con le app che riprendono da sole il servizio aspetta
     * almeno 10 s ([ConnectGrace.effectiveGraceMs]). null se coincide con [graceSec].
     */
    fun graceFloorSec(graceSec: Int, appPackages: Collection<String>): Int? {
        val effective = (ConnectGrace.effectiveGraceMs(ConnectGrace.clampSeconds(graceSec), appPackages) / 1000).toInt()
        return effective.takeIf { it > graceSec }
    }

    /** Le tre scelte di «Se non c'è niente da riprendere» (Piano N° 13). */
    val EMPTY_CHOICES = listOf(EmptyAction.NOTHING, EmptyAction.PLAY_SOMETHING, EmptyAction.PLAYLIST)

    /** Scelta mostrata: senza scelta salvata vale «Niente». */
    fun emptyShown(action: EmptyAction?): EmptyAction = action ?: EmptyAction.NOTHING

    /**
     * Azione senza niente da riprendere e URI da salvare (Piano N° 13), come [keptChoice] ma
     * sulla coppia: se l'utente ha cambiato azione o URI vale la sua scelta, altrimenti quella
     * riletta dal file. L'URI resta solo con la playlist e solo se [PlaylistUriPolicy] lo
     * accetta: una playlist senza URI valido non si salva (torna «Niente»). «Niente» si salva
     * sempre come nessuna scelta (null), così le righe AMDEV restano identiche.
     */
    fun emptyToSave(
        startAction: EmptyAction?, startUri: String?,
        chosenAction: EmptyAction?, chosenUri: String?,
        baseAction: EmptyAction?, baseUri: String?,
    ): Pair<EmptyAction?, String?> {
        val changed = chosenAction != startAction || chosenUri != startUri
        val (action, uri) = if (changed) chosenAction to chosenUri else baseAction to baseUri
        if (action != EmptyAction.PLAYLIST) return action.takeIf { it != EmptyAction.NOTHING } to null
        val valid = PlaylistUriPolicy.validate(uri) ?: return null to null
        return action to valid
    }

    /**
     * Valore da salvare per una scelta della finestra: quella dell'utente solo se l'ha cambiata
     * rispetto a [start] (valore all'apertura), altrimenti quella di [base] riletta dal file al
     * salvataggio, così non si annulla un cambio fatto nel frattempo dal servizio (per esempio
     * «apri prima l'app» imparato, Piano N° 24).
     */
    fun <T> keptChoice(start: T, chosen: T, base: T): T = if (chosen != start) chosen else base

    /**
     * Profilo dopo «Salva»: [enabled] e chiave invariati; «mantieni» è una scelta a sé, anche senza il volume proprio ([enforce] null = come le generali);
     * l'altoparlante non ha attesa propria, ma ha «apri l'app prima» come gli altri; «chiedi alla
     * connessione» (Piano N° 25) per l'altoparlante è forzato spento. Il tetto al volume
     * (Piano N° 29, [maxVolumePercent] null = nessun tetto) è indipendente dal volume proprio
     * e vale anche per l'altoparlante. «Salva il volume cambiato a mano» (Piano N° 11,
     * [saveManualVolume]) è indipendente dal volume proprio e per l'altoparlante è
     * forzato spento. «Ri-sincronizza il volume alla connessione» (Piano
     * N° 43, [volumeNudge]) è indipendente dal volume proprio e vale solo
     * Bluetooth: per gli altri tipi è forzato spento. [enforce] è la scelta «solo all'avvio / sempre» (false/true).
     */
    fun edited(
        p: DeviceProfile, appKey: String?, volumeOwn: Boolean, volume: Int, enforce: Boolean?, grace: Int?,
        openAppFirst: Boolean?, askOnConnect: Boolean = false, maxVolumePercent: Int? = null,
        saveManualVolume: Boolean = false,
        disconnectVolumeMode: DisconnectVolumeMode = DisconnectVolumeMode.LEAVE,
        volumeNudge: Boolean = false,
        gradualVolume: Boolean? = p.gradualVolume,
        homeReturn: Boolean? = p.homeReturn,
        ignoreQuietHours: Boolean = p.ignoreQuietHours,
        emptyAction: EmptyAction? = p.emptyAction,
        playlistUri: String? = p.playlistUri,
    ): DeviceProfile =
        p.copy(
            appKey = appKey,
            volumePercent = if (volumeOwn) volume.coerceIn(0, 100) else null,
            enforceVolume = enforce,
            graceSec = if (p.key.kind == DeviceKind.SPEAKER) null else grace?.let(ConnectGrace::clampSeconds),
            openAppFirst = openAppFirst,
            askOnConnect = askOnConnect && p.key.kind != DeviceKind.SPEAKER,
            maxVolumePercent = maxVolumePercent?.coerceIn(0, 100),
            saveManualVolume = saveManualVolume && p.key.kind != DeviceKind.SPEAKER,
            disconnectVolumeMode = if (p.key.kind == DeviceKind.SPEAKER) {
                DisconnectVolumeMode.LEAVE
            } else {
                disconnectVolumeMode
            },
            volumeNudge = volumeNudge && VolumeNudgePolicy.appliesTo(p.key.kind),
            gradualVolume = gradualVolume,
            homeReturn = homeReturn,
            ignoreQuietHours = ignoreQuietHours,
            emptyAction = emptyAction,
            playlistUri = playlistUri.takeIf { emptyAction == EmptyAction.PLAYLIST },
        )

    /** Indice della scelta «Alla connessione» (Piano N° 25): 0 Automatico, 1 Chiedi; l'altoparlante sempre Automatico. */
    fun askChoiceIndex(ask: Boolean, speaker: Boolean): Int = if (ask && !speaker) 1 else 0

    /** Riassunto della riga: spento prima di tutto, poi le scelte proprie. */
    fun summary(row: DeviceRow): RowSummary {
        val p = row.profile
        return RowSummary(
            off = !row.enabled,
            appKey = p?.appKey,
            volumePercent = p?.volumePercent,
            keepVolume = p?.enforceVolume == true,
            enforceVolume = p?.enforceVolume,
            graceSec = if (row.key.kind == DeviceKind.SPEAKER) null else p?.graceSec,
            openAppFirst = p?.openAppFirst,
            askOnConnect = row.key.kind != DeviceKind.SPEAKER && p?.askOnConnect == true,
            maxVolumePercent = p?.maxVolumePercent?.coerceIn(0, 100),
            saveManualVolume = row.key.kind != DeviceKind.SPEAKER && p?.saveManualVolume == true,
            disconnectVolumeMode = if (row.key.kind == DeviceKind.SPEAKER) {
                DisconnectVolumeMode.LEAVE
            } else {
                p?.disconnectVolumeMode ?: DisconnectVolumeMode.LEAVE
            },
            volumeNudge = VolumeNudgePolicy.appliesTo(row.key.kind) && p?.volumeNudge == true,
            gradualVolume = p?.gradualVolume,
            homeReturn = p?.homeReturn,
            ignoreQuietHours = p?.ignoreQuietHours == true,
            // Una playlist senza URI valido non apre nulla (EmptyResumePolicy): non si mostra.
            // Niente («0» di un file vecchio) e nessuna scelta («-») si vedono uguali: non si mostra.
            emptyAction = p?.emptyAction?.takeIf {
                it != EmptyAction.NOTHING &&
                    (it != EmptyAction.PLAYLIST || PlaylistUriPolicy.validate(p.playlistUri) != null)
            },
        )
    }
}

package com.alwaysmu.app

/**
 * Tipo di dispositivo di un profilo (Piano N° 10), con il codice di una lettera del formato
 * AMDEV1/AMDEV2/AMDEV3/AMDEV4/AMDEV5/AMDEV6/AMDEV7:
 * B tutto ciò che [OutputPolicy.classify] mette in BLUETOOTH (A2DP, apparecchio acustico, BLE),
 * W cablato o USB, C modalità auto senza Bluetooth visibile, S altoparlante del telefono.
 */
enum class DeviceKind(val code: Char) {
    BLUETOOTH('B'), WIRED('W'), CAR('C'), SPEAKER('S');

    companion object {
        fun fromCode(c: Char): DeviceKind? = entries.firstOrNull { it.code == c }
    }
}

/**
 * Identifica un dispositivo tra una connessione e l'altra: tipo, nome ripulito e ultimi 2 byte
 * dell'indirizzo ("AB:CD", solo Bluetooth; uguali nella forma anonimizzata e in quella completa).
 * Solo in memoria e nel file `alwaysmu_devices`; il solo nome anche nel registro «Ultimi
 * comandi» (Piano N° 7, file diag escluso dal backup). Mai l'indirizzo in registro, stato,
 * notifica o log Android.
 */
data class DeviceKey(val kind: DeviceKind, val name: String, val addr: String) {
    companion object {
        val SPEAKER = DeviceKey(DeviceKind.SPEAKER, "", "")
        val CAR = DeviceKey(DeviceKind.CAR, "", "")
    }
}

/**
 * Cosa fare col volume alla disconnessione di un'uscita esterna (Piano N° 30):
 * [LEAVE] non toccare nulla (default), [RESTORE] riportare l'uscita di ripiego
 * al volume che aveva prima della connessione (anche alzandolo), [LEARN] salvare
 * il volume finale come volume proprio del dispositivo. Solo uscite esterne:
 * per l'altoparlante vale sempre [LEAVE].
 */
enum class DisconnectVolumeMode { LEAVE, RESTORE, LEARN }

/** Scelte per un dispositivo; null = come le impostazioni generali. */
data class DeviceProfile(
    val key: DeviceKey,
    val enabled: Boolean = true,
    val appKey: String? = null,
    val volumePercent: Int? = null,
    val enforceVolume: Boolean? = null,
    val graceSec: Int? = null,
    /**
     * «Apri l'app prima di premere play» su questo dispositivo (Piano N° 24), null = generali.
     * Scelta manuale, oppure true imparato dal servizio ([CallLikeLearnPolicy]) se l'audio è
     * uscito come una chiamata su un dispositivo Bluetooth senza scelta.
     */
    val openAppFirst: Boolean? = null,
    /**
     * «Chiedi alla connessione» (Piano N° 25): opt-in per dispositivo, spento di default, solo
     * uscite esterne; per l'altoparlante non vale mai (vedi [DeviceProfiles.resolve]).
     */
    val askOnConnect: Boolean = false,
    /**
     * Tetto al volume su questo dispositivo (Piano N° 29): opt-in, null = nessun tetto (default).
     * Indipendente dal volume proprio e consentito anche per l'altoparlante: il volume applicato
     * è min(scelto, tetto) e a ogni controllo il volume corrente sopra il tetto si abbassa.
     */
    val maxVolumePercent: Int? = null,
    /**
     * «Salva il volume cambiato a mano» (Piano N° 11): opt-in per dispositivo, spento di
     * default, solo uscite esterne; acceso, un cambio a passi nella finestra di
     * sorveglianza dopo la connessione diventa il nuovo [volumePercent] del profilo.
     */
    val saveManualVolume: Boolean = false,
    /**
     * Volume alla disconnessione (Piano N° 30): tri-stato opt-in per dispositivo,
     * [DisconnectVolumeMode.LEAVE] di default, solo uscite esterne; per
     * l'altoparlante non vale mai (vedi [DeviceProfiles.resolve]).
     */
    val disconnectVolumeMode: DisconnectVolumeMode = DisconnectVolumeMode.LEAVE,
    /**
     * «Ri-sincronizza il volume alla connessione» (Piano N° 43): opt-in
     * stretto per dispositivo, spento di default, per le uscite esterne; acceso,
     * alla prima applicazione del volume della connessione AlwaysMu, se il
     * volume è già il target, lo sposta di un passo e lo rimette subito, per
     * cuffie e autoradio con volume assoluto che ignorano il volume impostato. Nessuna
     * rilevazione automatica: vale solo se l'utente lo accende qui.
     */
    val volumeNudge: Boolean = false,
    /** «Alza il volume gradualmente» su questo dispositivo (Piano N° 28), null = generali. */
    val gradualVolume: Boolean? = null,
    /** «Dopo l'avvio torna alla Home» su questo dispositivo (Piano N° 40), null = generali. */
    val homeReturn: Boolean? = null,
    /** «Ignora le ore di silenzio» su questo dispositivo (Piano N° 16), spento di default. */
    val ignoreQuietHours: Boolean = false,
    /** Cosa fare se non c'è niente da riprendere (Piano N° 13), null = Niente. */
    val emptyAction: EmptyAction? = null,
    /** Playlist da aprire con [EmptyAction.PLAYLIST] (Piano N° 13); mai nel registro. */
    val playlistUri: String? = null,
) {
    /** Nessuna scelta propria: il primo a essere tolto quando la rubrica è piena. */
    val isDefault: Boolean
        get() = enabled && appKey == null && volumePercent == null && enforceVolume == null &&
            graceSec == null && openAppFirst == null && !askOnConnect && maxVolumePercent == null &&
            !saveManualVolume && disconnectVolumeMode == DisconnectVolumeMode.LEAVE && !volumeNudge &&
            !hasAmdev8Choices

    /** Nessuna scelta salvabile, senza contare [enabled] (per l'altoparlante, che non lo usa). */
    internal val hasNoChoices: Boolean
        get() = appKey == null && volumePercent == null && enforceVolume == null &&
            graceSec == null && openAppFirst == null && !askOnConnect && maxVolumePercent == null &&
            !saveManualVolume && disconnectVolumeMode == DisconnectVolumeMode.LEAVE && !volumeNudge &&
            !hasAmdev8Choices

    /**
     * Usa almeno un campo del formato AMDEV8 (Piano N° 13, 16, 28, 40). Un [playlistUri] senza
     * [EmptyAction.PLAYLIST] non è una scelta e non si scrive.
     */
    internal val hasAmdev8Choices: Boolean
        get() = gradualVolume != null || homeReturn != null || ignoreQuietHours || emptyAction != null
}

/**
 * Cosa fare quando non c'è niente da riprendere (Piano N° 13), per dispositivo: niente,
 * «riproduci qualcosa» (ricerca vuota) o apri una playlist ([DeviceProfile.playlistUri]).
 */
enum class EmptyAction(val code: Char) {
    NOTHING('0'), PLAY_SOMETHING('1'), PLAYLIST('2');

    companion object {
        fun fromCode(c: Char): EmptyAction? = entries.firstOrNull { it.code == c }
    }
}

/** Impostazioni generali (schermata principale); [speakerEnabled] = «Avvia la musica su» anche l'altoparlante. */
data class GlobalSettings(
    val appKey: String,
    val volumePercent: Int,
    val enforceVolume: Boolean,
    val graceSeconds: Int,
    val speakerEnabled: Boolean,
    val openAppFirst: Boolean,
    /** «Alza il volume gradualmente» generale (Piano N° 28). */
    val gradualVolume: Boolean = false,
    /** «Dopo l'avvio torna alla Home» generale (Piano N° 40). */
    val homeReturn: Boolean = false,
)

/** Impostazioni che valgono per il dispositivo attivo: per dispositivo, altrimenti globali. */
data class EffectiveSettings(
    val enabled: Boolean,
    val appKey: String,
    /** Volume scelto già col tetto applicato (Piano N° 29): min(scelto, [maxVolumePercent]). */
    val volumePercent: Int,
    val enforceVolume: Boolean,
    val graceSeconds: Int,
    val openAppFirst: Boolean,
    /** «Chiedi alla connessione» per il dispositivo attivo (Piano N° 25): mai per l'altoparlante. */
    val askOnConnect: Boolean = false,
    /** Tetto al volume del dispositivo attivo (Piano N° 29); null = nessun tetto. */
    val maxVolumePercent: Int? = null,
    /** «Salva il volume cambiato a mano» del dispositivo attivo (Piano N° 11); mai altoparlante. */
    val saveManualVolume: Boolean = false,
    /** Volume alla disconnessione del dispositivo attivo (Piano N° 30); mai altoparlante. */
    val disconnectVolumeMode: DisconnectVolumeMode = DisconnectVolumeMode.LEAVE,
    /** «Ri-sincronizza il volume alla connessione» del dispositivo attivo (Piano N° 43); mai altoparlante. */
    val volumeNudge: Boolean = false,
    /** Salita graduale del volume (Piano N° 28): per dispositivo, altrimenti generale. */
    val gradualVolume: Boolean = false,
    /** Ritorno alla Home dopo l'avvio (Piano N° 40): per dispositivo, altrimenti generale. */
    val homeReturn: Boolean = false,
    /** Ore di silenzio ignorate su questo dispositivo (Piano N° 16). */
    val ignoreQuietHours: Boolean = false,
    /** Azione senza niente da riprendere (Piano N° 13); null = Niente. */
    val emptyAction: EmptyAction? = null,
    /** Playlist della [EmptyAction.PLAYLIST]; null con le altre azioni. */
    val playlistUri: String? = null,
)

/** Uscita a cui Android instrada l'audio multimediale (da Android 13), senza API Android. */
data class RoutedOutput(val type: Int, val address: String)

/**
 * Profili per dispositivo (Piano N° 10, logica pura testata sulla JVM): chiave del dispositivo,
 * uscita attiva (instradata, poi ultima collegata, poi la prima), rubrica dei dispositivi visti
 * (al massimo [MAX_DEVICES]), regola «per dispositivo, altrimenti globale» e [gate] per DEVICE_OFF.
 */
object DeviceProfiles {
    const val MAX_NAME = 40
    const val MAX_DEVICES = 20

    private val SPACES = Regex("\\s+")
    private val ADDRESS = Regex("^([0-9A-Fa-fXx]{2}:){4}[0-9A-Fa-f]{2}:[0-9A-Fa-f]{2}$")

    /**
     * Nome sicuro per il file XML delle preferenze e per la schermata: caratteri di controllo,
     * U+FFFE e U+FFFF diventano spazi, i surrogati isolati si tolgono, spazi multipli → uno,
     * senza spazi ai bordi, al massimo [MAX_NAME] caratteri (mai un surrogato alto in fondo).
     */
    fun sanitizeName(raw: String?): String {
        if (raw.isNullOrEmpty()) return ""
        val sb = StringBuilder(raw.length)
        var i = 0
        while (i < raw.length) {
            val c = raw[i]
            when {
                c.isHighSurrogate() && i + 1 < raw.length && raw[i + 1].isLowSurrogate() -> {
                    sb.append(c).append(raw[i + 1])
                    i++
                }
                c.isSurrogate() -> Unit
                c.isISOControl() || c == '\uFFFE' || c == '\uFFFF' -> sb.append(' ')
                else -> sb.append(c)
            }
            i++
        }
        var s = sb.toString().replace(SPACES, " ").trim()
        if (s.length > MAX_NAME) {
            s = s.substring(0, MAX_NAME)
            if (s.last().isHighSurrogate()) s = s.dropLast(1)
            s = s.trimEnd()
        }
        return s
    }

    /** Ultimi 2 byte dell'indirizzo Bluetooth ("AB:CD"), anche anonimizzato; "" se non è un indirizzo o è 00:00. */
    fun addrSuffix(raw: String?): String {
        if (raw == null || !ADDRESS.matches(raw)) return ""
        val s = raw.takeLast(5).uppercase()
        return if (s == "00:00") "" else s
    }

    /** B per le uscite Bluetooth, W per le cablate, null per le altre (altoparlante, SCO…). */
    fun kindOf(type: Int, sdkInt: Int): DeviceKind? = when (OutputPolicy.classify(type, sdkInt)) {
        OutputKind.BLUETOOTH -> DeviceKind.BLUETOOTH
        OutputKind.WIRED -> DeviceKind.WIRED
        else -> null
    }

    /**
     * Chiave di un'uscita Bluetooth o cablata (null per le altre). Le cuffie a filo senza nome o col
     * nome dell'altoparlante interno (spesso il modello del telefono) hanno nome vuoto.
     */
    fun keyOf(d: OutputDevice, sdkInt: Int, builtinName: String): DeviceKey? {
        val kind = kindOf(d.type, sdkInt) ?: return null
        var name = sanitizeName(d.name)
        if (kind == DeviceKind.WIRED && name.equals(sanitizeName(builtinName), ignoreCase = true)) name = ""
        val addr = if (kind == DeviceKind.BLUETOOTH) addrSuffix(d.address) else ""
        return DeviceKey(kind, name, addr)
    }

    /** Nome dell'altoparlante interno, "" se manca. */
    fun builtinName(present: List<OutputDevice>): String =
        present.firstOrNull { it.type == OutputPolicy.TYPE_BUILTIN_SPEAKER }?.name.orEmpty()

    /**
     * Dispositivo attivo per il tipo d'uscita [kind] ([OutputPolicy.currentKind]): modalità auto e
     * altoparlante hanno chiavi fisse; tra le uscite del tipo vince quella instradata (stesso tipo e
     * ultimi 2 byte), poi [lastConnected] se presente, poi la prima. null se nessuna è del tipo.
     */
    fun activeKey(
        kind: OutputKind, routed: List<RoutedOutput>, present: List<OutputDevice>, sdkInt: Int, lastConnected: DeviceKey?,
    ): DeviceKey? {
        when (kind) {
            OutputKind.CAR -> return DeviceKey.CAR
            OutputKind.SPEAKER, OutputKind.OTHER -> return DeviceKey.SPEAKER
            OutputKind.BLUETOOTH, OutputKind.WIRED -> Unit
        }
        val builtin = builtinName(present)
        val candidates = present.filter { OutputPolicy.classify(it.type, sdkInt) == kind }
            .mapNotNull { d -> keyOf(d, sdkInt, builtin)?.let { d to it } }
        if (candidates.isEmpty()) return null
        val routedOnes = candidates.filter { (d, _) ->
            routed.any { it.type == d.type && addrSuffix(it.address) == addrSuffix(d.address) }
        }
        val pool = routedOnes.ifEmpty { candidates }.map { it.second }
        return lastConnected?.takeIf { it in pool } ?: pool.first()
    }

    /**
     * Profilo di [key]: chiave esatta; se manca e l'indirizzo è noto, l'UNICO profilo con stesso tipo
     * e stessi ultimi 2 byte (lo stesso apparecchio rinominato); se nessuno ha quell'indirizzo, l'UNICO
     * con stesso tipo e nome ma senza indirizzo (salvato sotto Android 9, prima dell'aggiornamento).
     */
    fun find(book: List<DeviceProfile>, key: DeviceKey?): DeviceProfile? {
        if (key == null) return null
        book.firstOrNull { it.key == key }?.let { return it }
        if (key.addr.isEmpty()) return null
        val byAddr = book.filter { it.key.kind == key.kind && it.key.addr == key.addr }
        if (byAddr.isNotEmpty()) return byAddr.singleOrNull()
        return book.filter { it.key.kind == key.kind && it.key.addr.isEmpty() && it.key.name == key.name }.singleOrNull()
    }

    /**
     * Ultima collegata dopo una rimozione: azzerata solo se nessuna uscita rimasta ha la stessa chiave
     * (A2DP e LE dello stesso apparecchio cadono spesso uno alla volta). I rimossi ancora elencati non contano.
     */
    fun lastConnectedAfterRemoval(
        last: DeviceKey?, removed: List<OutputDevice>, present: List<OutputDevice>, sdkInt: Int,
    ): DeviceKey? {
        if (last == null) return null
        val removedIds = removed.map { it.id }.toSet()
        val left = present.filter { it.id !in removedIds }
        val builtin = builtinName(left)
        return if (left.any { keyOf(it, sdkInt, builtin) == last }) last else null
    }

    /**
     * Dispositivo visto: aggiunto in fondo se nuovo, spostato in fondo se no, nome aggiornato se
     * rinominato. L'altoparlante non si salva solo perché visto. true se la rubrica è cambiata.
     */
    fun touch(book: List<DeviceProfile>, key: DeviceKey): Pair<List<DeviceProfile>, Boolean> {
        if (key.kind == DeviceKind.SPEAKER) return book to false
        val found = find(book, key)
        if (found == null) return prune(book + DeviceProfile(key), key) to true
        if (found.key == key && book.last() === found) return book to false
        return (book.filter { it !== found } + found.copy(key = key)) to true
    }

    /**
     * Scelte salvate dalla schermata: sostituite sul posto o aggiunte in fondo. Per l'altoparlante
     * senza scelte (ignorando [DeviceProfile.enabled], che per lui è «Avvia la musica su») la riga si toglie.
     */
    fun put(book: List<DeviceProfile>, p: DeviceProfile): List<DeviceProfile> {
        if (p.key.kind == DeviceKind.SPEAKER && p.hasNoChoices) return remove(book, p.key)
        val found = find(book, p.key) ?: return prune(book + p, p.key)
        return book.map { if (it === found) p else it }
    }

    fun remove(book: List<DeviceProfile>, key: DeviceKey): List<DeviceProfile> = book.filter { it.key != key }

    /**
     * Oltre [MAX_DEVICES]: via il più vecchio senza scelte, altrimenti il più vecchio; mai [keep] né
     * l'altoparlante (mai «visto», resterebbe sempre il più vecchio).
     */
    private fun prune(book: List<DeviceProfile>, keep: DeviceKey): List<DeviceProfile> {
        val list = book.toMutableList()
        while (list.size > MAX_DEVICES) {
            val removable = list.filter { it.key != keep && it.key.kind != DeviceKind.SPEAKER }
            val victim = removable.firstOrNull { it.isDefault } ?: removable.firstOrNull() ?: break
            list.remove(victim)
        }
        return list
    }

    /**
     * Regola «per dispositivo, altrimenti globale», campo per campo. Attivo: per l'altoparlante
     * «Avvia la musica su» ([GlobalSettings.speakerEnabled]), per gli altri il profilo (predefinito sì).
     * App del profilo non installata → quella globale; attesa 0–30 s (l'altoparlante non ne ha una
     * propria); volume 0–100. «Mantieni» del profilo (Piano N° 11) è una scelta a sé, anche senza il
     * suo volume: «solo all'avvio / sempre» per quel dispositivo, altrimenti quella generale. «Apri l'app prima»
     * del profilo vale per tutti i tipi, altoparlante compreso. «Chiedi alla connessione»
     * (Piano N° 25) è solo del profilo e mai dell'altoparlante: senza profilo è spento. Il tetto
     * al volume (Piano N° 29) è solo del profilo (null = nessun tetto), indipendente dal volume
     * proprio e consentito anche per l'altoparlante: [EffectiveSettings.volumePercent] è già
     * min(scelto, tetto), così tentativo e «sempre» applicano il volume già limitato.
     * «Salva il volume cambiato a mano» (Piano N° 11) è solo del profilo e mai
     * dell'altoparlante: senza profilo è spento. Il volume alla disconnessione
     * (Piano N° 30) è solo del profilo e mai dell'altoparlante: senza profilo
     * è [DisconnectVolumeMode.LEAVE]. «Ri-sincronizza il volume alla
     * connessione» (Piano N° 43) è solo del profilo e vale per i tipi di VolumeNudgePolicy.appliesTo:
     * senza profilo o con tipo diverso è spento. [EffectiveSettings.enforceVolume] è la
     * scelta «solo all'avvio / sempre» (false/true), del profilo anche senza il suo volume.
     */
    fun resolve(
        p: DeviceProfile?, key: DeviceKey?, g: GlobalSettings, appInstalled: (String) -> Boolean = { true },
    ): EffectiveSettings {
        val speaker = key?.kind == DeviceKind.SPEAKER
        val cap = p?.maxVolumePercent?.coerceIn(0, 100)
        return EffectiveSettings(
            enabled = if (speaker) g.speakerEnabled else p?.enabled ?: true,
            // La chiave speciale «App musicale predefinita del telefono» (Piano N° 42) è
            // una scelta valida anche se la risoluzione fallisce: resta lei
            // (stato chiaro al tentativo), mai sostituita da sola con la globale.
            appKey = p?.appKey?.takeIf { DefaultMusicAppPolicy.isDefaultKey(it) || appInstalled(it) }
                ?: g.appKey,
            volumePercent = VolumeMath.cappedPercent(p?.volumePercent ?: g.volumePercent, cap),
            enforceVolume = p?.enforceVolume ?: g.enforceVolume,
            graceSeconds = ConnectGrace.clampSeconds((if (speaker) null else p?.graceSec) ?: g.graceSeconds),
            openAppFirst = p?.openAppFirst ?: g.openAppFirst,
            askOnConnect = p?.askOnConnect == true && !speaker,
            maxVolumePercent = cap,
            saveManualVolume = p?.saveManualVolume == true && !speaker,
            disconnectVolumeMode = if (speaker) {
                DisconnectVolumeMode.LEAVE
            } else {
                p?.disconnectVolumeMode ?: DisconnectVolumeMode.LEAVE
            },
            volumeNudge = p?.volumeNudge == true && VolumeNudgePolicy.appliesTo(key?.kind),
            // AMDEV8 (Piano N° 13, 16, 28, 40): per dispositivo, altrimenti generali.
            gradualVolume = p?.gradualVolume ?: g.gradualVolume,
            homeReturn = p?.homeReturn ?: g.homeReturn,
            ignoreQuietHours = p?.ignoreQuietHours == true,
            emptyAction = p?.emptyAction,
            playlistUri = p?.playlistUri?.takeIf { p.emptyAction == EmptyAction.PLAYLIST },
        )
    }

    /** Ritardo massimo del controllo dopo un tentativo annullato per cambio di dispositivo. */
    const val DEVICE_CHANGE_RETRY_MS = 2_000L

    /**
     * «Mantieni il volume»: mai sul dispositivo disattivato (DEVICE_OFF). Non si guarda solo
     * [EffectiveSettings.enabled]: l'altoparlante con «solo esterne» (WAIT_FOR_OUTPUT) lo mantiene come prima.
     */
    fun enforcesVolume(decision: OutputDecision, eff: EffectiveSettings): Boolean =
        eff.enforceVolume && decision != OutputDecision.DEVICE_OFF

    /**
     * Tetto al volume (Piano N° 29): a ogni controllo esistente si abbassa il volume corrente
     * sopra il tetto (anche alzato a mano), mai si alza. Solo con uscita ammessa e dispositivo
     * attivo ([OutputDecision.ALLOW]: mai DEVICE_OFF, WAIT_FOR_OUTPUT o HOLD_AFTER_NOISY) e mai
     * durante chiamata o squillo ([inCall], `MusicController.isInCall`); la pausa temporanea
     * (snooze) non lo ferma, come «mantieni». Nessun controllo nuovo: vale la cadenza esistente.
     */
    fun capsVolume(decision: OutputDecision, eff: EffectiveSettings, inCall: Boolean): Boolean =
        decision == OutputDecision.ALLOW && eff.maxVolumePercent != null && !inCall

    /**
     * Il dispositivo attivo è cambiato durante il tentativo: si annulla solo se cambiano app, volume o
     * attivo sì/no (senza profili, o con le stesse scelte, il tentativo continua come prima). «Apri
     * l'app prima» e «chiedi alla connessione» diversi non annullano: il primo comando è già stato
     * deciso a inizio tentativo e la domanda riguarda solo le connessioni. Nemmeno il solo tetto
     * (Piano N° 29) annulla: annulla solo se cambia il volume effettivo, già col tetto.
     */
    fun cancelsAttempt(attemptInProgress: Boolean, attemptEff: EffectiveSettings?, nowEff: EffectiveSettings): Boolean =
        attemptInProgress && attemptEff != null && (
            attemptEff.appKey != nowEff.appKey || attemptEff.volumePercent != nowEff.volumePercent ||
                attemptEff.enabled != nowEff.enabled
            )

    /** Prossimo controllo dopo l'annullamento per cambio di dispositivo: entro 2 s, mai prima dell'intervallo se è più breve. */
    fun retryAfterChangeMs(intervalMs: Long): Long = minOf(intervalMs, DEVICE_CHANGE_RETRY_MS)

    /**
     * Una connessione vera ([ConnectGrace.endsSnooze]) o l'ingresso in modalità auto toglie le pause
     * «fino alla connessione» e automatica solo se il dispositivo è attivo; la finestra si apre comunque.
     */
    fun connectEndsSnooze(realConnect: Boolean, deviceEnabled: Boolean): Boolean = realConnect && deviceEnabled

    /**
     * Pacchetto da mettere in pausa dopo la perdita di [lossKey]: quello del tentativo solo se il tentativo
     * era su quel dispositivo; altrimenti null (il chiamante usa l'app del dispositivo perso).
     */
    fun lossPausePackage(budgetPkg: String, attemptKey: DeviceKey?, lossKey: DeviceKey?): String? =
        budgetPkg.takeIf { it.isNotEmpty() && lossKey != null && attemptKey == lossKey }

    /** Uscita ammessa ma dispositivo disattivato → DEVICE_OFF; le altre decisioni restano. */
    fun gate(base: OutputDecision, enabled: Boolean): OutputDecision =
        if (base == OutputDecision.ALLOW && !enabled) OutputDecision.DEVICE_OFF else base
}

/**
 * Profili nelle preferenze, a righe (niente org.json): dal meno al più recente, nome ultimo (può
 * contenere `|`; `-` = come le generali). `AMDEV1`: `kind|addr|en|app|vol|enf|grace|name`.
 * `AMDEV2` (Piano N° 24) aggiunge `open` (`-`/`0`/`1`, «apri l'app prima») prima del nome:
 * `kind|addr|en|app|vol|enf|grace|open|name`. `AMDEV3` (Piano N° 25) aggiunge `ask` (`0`/`1`
 * soltanto, «chiedi alla connessione») dopo `open`:
 * `kind|addr|en|app|vol|enf|grace|open|ask|name`; in AMDEV1/AMDEV2 `ask` è spento. `AMDEV4`
 * (Piano N° 29) aggiunge `max` (`-` = nessun tetto, oppure 0–100, tetto al volume) dopo `ask`:
 * `kind|addr|en|app|vol|enf|grace|open|ask|max|name`; in AMDEV1/AMDEV2/AMDEV3 il tetto è null.
 * `AMDEV5` (Piano N° 11) aggiunge `save` (`0`/`1` soltanto, «salva il volume cambiato a
 * mano») dopo `max`: `kind|addr|en|app|vol|enf|grace|open|ask|max|save|name`; nei formati
 * precedenti è spento. `AMDEV6` (Piano N° 30) aggiunge `disc` (`0` = lascia,
 * `1` = ripristina, `2` = salva come mio, volume alla disconnessione) dopo
 * `save`: `kind|addr|en|app|vol|enf|grace|open|ask|max|save|disc|name`; nei
 * formati precedenti è `0` (lascia). `AMDEV7` (Piano N° 43) aggiunge
 * `nudge` (`0`/`1` soltanto, «ri-sincronizza il volume alla connessione»)
 * dopo `disc`: `kind|addr|en|app|vol|enf|grace|open|ask|max|save|disc|nudge|name`;
 * nei formati precedenti è spento. Si scrive AMDEV7 solo se almeno un
 * profilo scritto Bluetooth ha `nudge` acceso, altrimenti AMDEV6 solo se almeno un
 * profilo scritto non altoparlante ha `disc` diverso da `0`, altrimenti
 * AMDEV5 solo se almeno un profilo scritto non altoparlante
 * ha `save` acceso, altrimenti AMDEV4 solo se almeno un profilo scritto ha un tetto
 * (altoparlante compreso),
 * altrimenti AMDEV3 solo se almeno un profilo scritto non altoparlante ha `ask` acceso,
 * altrimenti AMDEV2 se almeno uno ha `open` impostato, altrimenti AMDEV1 come prima, byte
 * identici (una versione vecchia non legge AMDEV2/AMDEV3/AMDEV4/AMDEV5/AMDEV6/AMDEV7: al downgrade la rubrica
 * risulta vuota e la prima scrittura la
 * sovrascrive). Per l'altoparlante `ask`, `save` e `disc` non valgono mai: si scrive sempre `0` e in lettura un
 * valore acceso sull'altoparlante si normalizza a spento/lascia (la riga resta valida; un `disc`
 * fuori da 0–2 scarta invece la riga). `nudge` vale per i tipi di
 * [VolumeNudgePolicy.appliesTo] (Bluetooth, auto, cablato): per l'altoparlante si scrive sempre `0` e in
 * lettura un `1` si normalizza a spento senza scartare la riga; un valore fuori da 0/1 la scarta. Righe non valide si scartano da sole; chiavi doppie: vince
 * l'ultima nella sua posizione; al massimo [DeviceProfiles.MAX_DEVICES] righe (le ultime).
 * `AMDEV8` (Piano N° 13, 16, 28, 40) aggiunge dopo `nudge`: `ramp` e `home` (`-`/`0`/`1`,
 * salita graduale e ritorno alla Home, `-` = generali), `quiet` (`0`/`1`, «ignora le ore di
 * silenzio»), `empty` (`-`/`0`/`1`/`2` = niente/niente/riproduci qualcosa/playlist; `-` è nessuna scelta) ed
 * `euri` (`-` o URI della playlist in base64url senza padding, al massimo
 * [MAX_EURI_CHARS] caratteri): `kind|addr|en|app|vol|enf|grace|open|ask|max|save|disc|nudge|
 * ramp|home|quiet|empty|euri|name`. Si scrive solo se un profilo usa questi campi, altrimenti
 * i formati precedenti restano byte identici. Un valore fuori intervallo scarta la riga; un
 * `euri` non valido (o assente con `empty` = 2) toglie solo l'azione (empty null).
 */
object DeviceProfileCodec {
    const val HEADER = "AMDEV1"
    const val HEADER_V2 = "AMDEV2"
    const val HEADER_V3 = "AMDEV3"
    const val HEADER_V4 = "AMDEV4"
    const val HEADER_V5 = "AMDEV5"
    const val HEADER_V6 = "AMDEV6"
    const val HEADER_V7 = "AMDEV7"
    const val HEADER_V8 = "AMDEV8"
    /** Da AMDEV8 una riga può portare un URI di playlist: 20 profili restano sotto. */
    const val MAX_RAW_CHARS = 16_000
    /** Campo euri di AMDEV8 (URI in base64url senza padding): al massimo questi caratteri. */
    const val MAX_EURI_CHARS = 512
    /** Byte di URI che entrano in [MAX_EURI_CHARS] caratteri base64: limite unico con [PlaylistUriPolicy]. */
    const val MAX_URI_BYTES = MAX_EURI_CHARS / 4 * 3

    private val ADDR = Regex("^[0-9A-F]{2}:[0-9A-F]{2}$")
    private val DIGITS = Regex("^[0-9]{1,3}$")

    /** Chiave app salvabile in un profilo: pacchetto valido o chiave speciale della predefinita. */
    fun isSavableAppKey(key: String): Boolean =
        MethodStatsCodec.isValidPackage(key) || DefaultMusicAppPolicy.isDefaultKey(key)

    fun parse(raw: String?): List<DeviceProfile> {
        if (raw.isNullOrEmpty() || raw.length > MAX_RAW_CHARS) return emptyList()
        val lines = raw.split('\n')
        val version = when (lines.first()) {
            HEADER -> 1
            HEADER_V2 -> 2
            HEADER_V3 -> 3
            HEADER_V4 -> 4
            HEADER_V5 -> 5
            HEADER_V6 -> 6
            HEADER_V7 -> 7
            HEADER_V8 -> 8
            else -> return emptyList()
        }
        val book = LinkedHashMap<DeviceKey, DeviceProfile>()
        for (line in lines.drop(1)) {
            if (line.isBlank()) continue
            val p = parseLine(line, version) ?: continue
            book.remove(p.key)
            book[p.key] = p
        }
        return book.values.toList().takeLast(DeviceProfiles.MAX_DEVICES)
    }

    private fun parseLine(line: String, version: Int): DeviceProfile? {
        val fields = when (version) {
            8 -> 19
            7 -> 14
            6 -> 13
            5 -> 12
            4 -> 11
            3 -> 10
            2 -> 9
            else -> 8
        }
        val f = line.split('|', limit = fields)
        if (f.size < fields) return null
        val kind = f[0].singleOrNull()?.let(DeviceKind::fromCode) ?: return null
        val addr = f[1]
        if (kind == DeviceKind.BLUETOOTH) {
            if (addr.isNotEmpty() && !ADDR.matches(addr)) return null
        } else if (addr.isNotEmpty()) return null
        val enabled = when (f[2]) {
            "1" -> true
            "0" -> false
            else -> return null
        }
        // App del profilo: pacchetto oppure chiave speciale «App musicale
        // predefinita» (Piano N° 42), salvabile come scelta dell'utente.
        val app = if (f[3] == "-") null else f[3].takeIf(::isSavableAppKey) ?: return null
        val vol = optInt(f[4], 100) ?: return null
        val enforce = optBool(f[5]) ?: return null
        val grace = optInt(f[6], ConnectGrace.MAX_GRACE_S) ?: return null
        val open = if (version >= 2) optBool(f[7]) ?: return null else Opt(null)
        // ask (Piano N° 25): solo 0/1, niente `-`; in AMDEV1/AMDEV2 è spento. Sull'altoparlante
        // non vale mai: un 1 letto si normalizza a spento senza scartare la riga.
        val askRaw = if (version >= 3) when (f[8]) {
            "1" -> true
            "0" -> false
            else -> return null
        } else false
        val ask = askRaw && kind != DeviceKind.SPEAKER
        // max (Piano N° 29): `-` = nessun tetto, oppure 0–100; altro scarta la riga.
        // In AMDEV1/AMDEV2/AMDEV3 non c'è: null. Vale anche per l'altoparlante.
        val max = if (version >= 4) optInt(f[9], 100) ?: return null else Opt(null)
        // save (Piano N° 11): solo 0/1, niente `-`; prima di AMDEV5 è spento.
        // Sull'altoparlante non vale mai: un 1 letto si normalizza a spento.
        val saveRaw = if (version >= 5) when (f[10]) {
            "1" -> true
            "0" -> false
            else -> return null
        } else false
        val save = saveRaw && kind != DeviceKind.SPEAKER
        // disc (Piano N° 30): solo 0/1/2, niente `-`; prima di AMDEV6 è
        // LEAVE. Fuori intervallo scarta la riga; sull'altoparlante non
        // vale mai: un 1/2 letto si normalizza a LEAVE senza scartarla.
        val discRaw = if (version >= 6) when (f[11]) {
            "0" -> DisconnectVolumeMode.LEAVE
            "1" -> DisconnectVolumeMode.RESTORE
            "2" -> DisconnectVolumeMode.LEARN
            else -> return null
        } else DisconnectVolumeMode.LEAVE
        val disc = if (kind == DeviceKind.SPEAKER) DisconnectVolumeMode.LEAVE else discRaw
        // nudge (Piano N° 43): solo 0/1, niente `-`; prima di AMDEV7 è
        // spento. Solo Bluetooth: un 1 letto su un altro tipo si
        // normalizza a spento senza scartare la riga.
        val nudgeRaw = if (version >= 7) when (f[12]) {
            "1" -> true
            "0" -> false
            else -> return null
        } else false
        val nudge = nudgeRaw && VolumeNudgePolicy.appliesTo(kind)
        // AMDEV8 (Piano N° 13, 16, 28, 40): ramp e home -/0/1, quiet 0/1, empty -/0/1/2, euri
        // - o base64url. Fuori intervallo scarta la riga; euri non valido (o assente con la
        // playlist) toglie solo l'azione: empty = null, nessun URI.
        val ramp = if (version >= 8) optBool(f[13]) ?: return null else Opt(null)
        val home = if (version >= 8) optBool(f[14]) ?: return null else Opt(null)
        val quiet = if (version >= 8) when (f[15]) {
            "1" -> true
            "0" -> false
            else -> return null
        } else false
        val emptyRaw = if (version >= 8 && f[16] != "-") {
            f[16].singleOrNull()?.let(EmptyAction::fromCode) ?: return null
        } else null
        val euri = if (version >= 8) decodeUri(f[17]) else null
        val euriValid = version < 8 || f[17] == "-" || euri != null
        val empty = when {
            !euriValid -> null
            emptyRaw == EmptyAction.PLAYLIST && euri == null -> null
            else -> emptyRaw
        }
        val playlist = euri?.takeIf { empty == EmptyAction.PLAYLIST }
        val rawName = f[fields - 1]
        val name = if (kind == DeviceKind.CAR || kind == DeviceKind.SPEAKER) {
            if (rawName.isNotEmpty()) return null
            ""
        } else DeviceProfiles.sanitizeName(rawName)
        return DeviceProfile(
            DeviceKey(kind, name, addr), enabled, app, vol.v, enforce.v, grace.v, open.v, ask, max.v, save, disc, nudge,
            ramp.v, home.v, quiet, empty, playlist,
        )
    }

    /** Campo euri come si scrive: URI codificato solo con la playlist, null se scartato. */
    private fun writtenEuri(p: DeviceProfile): String? =
        encodeUri(p.playlistUri.takeIf { p.emptyAction == EmptyAction.PLAYLIST })

    /** Campo empty come si scrive: la playlist senza URI scrivibile diventa «-» (nessuna scelta = Niente). */
    private fun writtenEmpty(p: DeviceProfile): EmptyAction? =
        if (p.emptyAction == EmptyAction.PLAYLIST && writtenEuri(p) == null) null else p.emptyAction

    /**
     * Il profilo scrive almeno un campo AMDEV8 non vuoto, sui valori normalizzati che finiscono
     * davvero nel file: una playlist con URI scartato (troppo lungo) non fa salire il formato,
     * così parse(write(x)) riscrive gli stessi byte.
     */
    fun writesAmdev8(p: DeviceProfile): Boolean =
        p.gradualVolume != null || p.homeReturn != null || p.ignoreQuietHours || writtenEmpty(p) != null

    /** URI della playlist → base64url senza padding; null se vuoto o troppo lungo. */
    fun encodeUri(uri: String?): String? {
        if (uri.isNullOrEmpty()) return null
        val enc = java.util.Base64.getUrlEncoder().withoutPadding()
            .encodeToString(uri.toByteArray(Charsets.UTF_8))
        return enc.takeIf { it.length <= MAX_EURI_CHARS }
    }

    /** Campo euri → URI; null se `-`, troppo lungo o non base64url valido. */
    fun decodeUri(s: String): String? {
        if (s == "-" || s.isEmpty() || s.length > MAX_EURI_CHARS) return null
        if (!s.all { it.isLetterOrDigit() && it.code < 128 || it == '-' || it == '_' }) return null
        return try {
            String(java.util.Base64.getUrlDecoder().decode(s), Charsets.UTF_8).takeIf { it.isNotEmpty() }
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    /** Valore facoltativo letto: [v] null = `-`. */
    private class Opt<T>(val v: T?)

    /** `-` → Opt(null); `1`/`0` → Opt(true/false); altro → null (riga non valida). */
    private fun optBool(s: String): Opt<Boolean>? = when (s) {
        "-" -> Opt(null)
        "1" -> Opt(true)
        "0" -> Opt(false)
        else -> null
    }

    /** `-` → Opt(null); numero 0..[max] → Opt(n); altro → null (riga non valida). */
    private fun optInt(s: String, max: Int): Opt<Int>? {
        if (s == "-") return Opt(null)
        if (!DIGITS.matches(s)) return null
        val n = s.toInt()
        return if (n in 0..max) Opt(n) else null
    }

    /**
     * Sempre righe valide: nomi ripuliti, addr solo per B, nome vuoto per C e S, valori nei limiti.
     * AMDEV7 solo se un profilo scritto Bluetooth ha «ri-sincronizza il
     * volume alla connessione» acceso (un profilo non Bluetooth con nudge
     * acceso non fa salire il formato e scrive 0); senza, AMDEV6 solo se un profilo scritto non altoparlante ha il volume alla
     * disconnessione diverso da «lascia» (il solo altoparlante non fa salire
     * il formato); senza, AMDEV5 solo se un profilo scritto non altoparlante ha «salva il volume cambiato a
     * mano» acceso (il solo altoparlante con save acceso non fa salire il formato); senza,
     * AMDEV4 solo se un profilo scritto ha un tetto al volume (altoparlante compreso: per lui
     * il tetto vale); senza tetti, AMDEV3 solo se un profilo scritto non altoparlante ha
     * «chiedi alla connessione» acceso (il solo altoparlante con ask acceso non fa salire il
     * formato); senza, AMDEV2 se un profilo ha «apri l'app prima» impostato; senza nemmeno
     * quello, AMDEV1 identico a prima. L'altoparlante scrive sempre ask 0, save 0 e disc 0;
     * i non Bluetooth scrivono sempre nudge 0.
     */
    fun write(book: List<DeviceProfile>): String {
        val written = book.takeLast(DeviceProfiles.MAX_DEVICES)
        // AMDEV8 solo se un profilo usa i campi nuovi; v7 qui sotto vale allora «almeno AMDEV7».
        val v8 = written.any(::writesAmdev8)
        val v7 = v8 || written.any { it.volumeNudge && VolumeNudgePolicy.appliesTo(it.key.kind) }
        val v6 = !v7 && written.any {
            it.disconnectVolumeMode != DisconnectVolumeMode.LEAVE && it.key.kind != DeviceKind.SPEAKER
        }
        val v5 = !v7 && !v6 && written.any { it.saveManualVolume && it.key.kind != DeviceKind.SPEAKER }
        val v4 = !v7 && !v6 && !v5 && written.any { it.maxVolumePercent != null }
        val v3 = !v7 && !v6 && !v5 && !v4 && written.any { it.askOnConnect && it.key.kind != DeviceKind.SPEAKER }
        val v2 = !v7 && !v6 && !v5 && !v4 && !v3 && written.any { it.openAppFirst != null }
        val sb = StringBuilder(
            if (v8) HEADER_V8 else if (v7) HEADER_V7 else if (v6) HEADER_V6 else if (v5) HEADER_V5 else if (v4) HEADER_V4
            else if (v3) HEADER_V3 else if (v2) HEADER_V2 else HEADER
        )
        for (p in written) {
            val k = p.key
            val bt = k.kind == DeviceKind.BLUETOOTH
            val addr = if (bt && ADDR.matches(k.addr)) k.addr else ""
            val name = if (k.kind == DeviceKind.CAR || k.kind == DeviceKind.SPEAKER) "" else DeviceProfiles.sanitizeName(k.name)
            sb.append('\n').append(k.kind.code)
                .append('|').append(addr)
                .append('|').append(if (p.enabled) '1' else '0')
                .append('|').append(p.appKey?.takeIf(::isSavableAppKey) ?: "-")
                .append('|').append(p.volumePercent?.coerceIn(0, 100)?.toString() ?: "-")
                .append('|').append(p.enforceVolume?.let { if (it) "1" else "0" } ?: "-")
                .append('|').append(p.graceSec?.let(ConnectGrace::clampSeconds)?.toString() ?: "-")
            if (v2 || v3 || v4 || v5 || v6 || v7) sb.append('|').append(p.openAppFirst?.let { if (it) "1" else "0" } ?: "-")
            if (v3 || v4 || v5 || v6 || v7) {
                sb.append('|').append(
                    if (p.askOnConnect && k.kind != DeviceKind.SPEAKER) '1' else '0'
                )
            }
            if (v4 || v5 || v6 || v7) sb.append('|').append(p.maxVolumePercent?.coerceIn(0, 100)?.toString() ?: "-")
            if (v5 || v6 || v7) {
                sb.append('|').append(
                    if (p.saveManualVolume && k.kind != DeviceKind.SPEAKER) '1' else '0'
                )
            }
            if (v6 || v7) {
                sb.append('|').append(
                    if (k.kind == DeviceKind.SPEAKER) {
                        '0'
                    } else when (p.disconnectVolumeMode) {
                        DisconnectVolumeMode.LEAVE -> '0'
                        DisconnectVolumeMode.RESTORE -> '1'
                        DisconnectVolumeMode.LEARN -> '2'
                    }
                )
            }
            if (v7) {
                sb.append('|').append(
                    if (p.volumeNudge && VolumeNudgePolicy.appliesTo(k.kind)) '1' else '0'
                )
            }
            if (v8) {
                val euri = writtenEuri(p)
                val empty = writtenEmpty(p)
                sb.append('|').append(p.gradualVolume?.let { if (it) "1" else "0" } ?: "-")
                    .append('|').append(p.homeReturn?.let { if (it) "1" else "0" } ?: "-")
                    .append('|').append(if (p.ignoreQuietHours) '1' else '0')
                    .append('|').append(empty?.code?.toString() ?: "-")
                    .append('|').append(euri ?: "-")
            }
            sb.append('|').append(name)
        }
        return sb.toString()
    }
}

package com.alwaysmu.app

/**
 * Tipo dell'uscita audio attuale, ricavato dai dispositivi di uscita presenti.
 * CAR: modalità auto (Android Auto) senza Bluetooth né cuffie visibili; conta come esterna.
 */
enum class OutputKind { BLUETOOTH, WIRED, CAR, SPEAKER, OTHER }

/** Impostazione «Avvia la musica su»; [key] è il valore salvato nelle preferenze. */
enum class OutputSetting(val key: String) { EXTERNAL_ONLY("external"), ALSO_SPEAKER("any") }

/**
 * Cosa fare quando manca la musica, in base all'uscita audio.
 * DEVICE_OFF: uscita ammessa ma profilo del dispositivo disattivato (solo da [DeviceProfiles.gate],
 * mai da [OutputPolicy.decide]; Piano N° 10).
 */
enum class OutputDecision { ALLOW, WAIT_FOR_OUTPUT, HOLD_AFTER_NOISY, DEVICE_OFF }

/** Copia senza Android di un `AudioDeviceInfo` di uscita. */
data class OutputDevice(val id: Int, val type: Int, val name: String, val address: String) {
    /** Identifica lo stesso apparecchio tra una connessione e l'altra. */
    val key: String get() = address.ifEmpty { "$type:$name" }
}

/**
 * Regole sull'uscita audio (logica pura, testata sulla JVM): dove la musica può partire,
 * quanto aspettare dopo che cuffie o auto si scollegano, quando metterla in pausa.
 * I tipi sono le costanti `AudioDeviceInfo.TYPE_*` copiate come Int.
 */
object OutputPolicy {
    const val TYPE_BUILTIN_EARPIECE = 1
    const val TYPE_BUILTIN_SPEAKER = 2
    const val TYPE_WIRED_HEADSET = 3
    const val TYPE_WIRED_HEADPHONES = 4
    const val TYPE_LINE_ANALOG = 5
    const val TYPE_BLUETOOTH_SCO = 7
    const val TYPE_BLUETOOTH_A2DP = 8
    const val TYPE_USB_DEVICE = 11
    const val TYPE_USB_ACCESSORY = 12
    const val TYPE_AUX_LINE = 19
    const val TYPE_USB_HEADSET = 22
    const val TYPE_HEARING_AID = 23
    const val TYPE_BUILTIN_SPEAKER_SAFE = 24
    const val TYPE_BLE_HEADSET = 26
    const val TYPE_BLE_SPEAKER = 27
    const val TYPE_BLE_BROADCAST = 30

    /** Dopo che cuffie o auto si scollegano non si riavvia la musica per 5 minuti. */
    const val NOISY_HOLD_MS = 5 * 60_000L

    /**
     * Nei primi 2 s dopo il noisy l'uscita può risultare ancora esterna (l'instradamento cambia dopo):
     * si aspetta anche con un'uscita esterna, così nessun PLAY finisce sull'altoparlante.
     */
    const val NOISY_SETTLE_MS = 2_000L

    /** Dopo la perdita di cuffie o auto si sorveglia per 20 s se la musica suona dall'altoparlante. */
    const val LOSS_WATCH_MS = 20_000L

    /**
     * Istanti dei controlli dopo la perdita (nessun ciclo stretto). L'ultimo è a 19 s:
     * il Handler arriva sempre qualche ms dopo, e a 20 s si sarebbe già fuori dalla sorveglianza.
     */
    val LOSS_CHECKS_MS: List<Long> = listOf(1_000L, 5_000L, 12_000L, 19_000L)

    /** Una perdita si sorveglia solo se segue di al massimo 10 s un evento reale di uscita. */
    const val LOSS_EVENT_MS = 10_000L

    private val WIRED_TYPES = setOf(
        TYPE_WIRED_HEADSET, TYPE_WIRED_HEADPHONES, TYPE_LINE_ANALOG, TYPE_USB_DEVICE,
        TYPE_USB_ACCESSORY, TYPE_AUX_LINE, TYPE_USB_HEADSET,
    )
    private val SPEAKER_TYPES = setOf(TYPE_BUILTIN_EARPIECE, TYPE_BUILTIN_SPEAKER, TYPE_BUILTIN_SPEAKER_SAFE)

    /** SCO (chiamate) non conta come Bluetooth: la musica non passa da lì. */
    fun classify(type: Int, sdkInt: Int): OutputKind = when {
        type == TYPE_BLUETOOTH_A2DP || type == TYPE_HEARING_AID -> OutputKind.BLUETOOTH
        (type == TYPE_BLE_HEADSET || type == TYPE_BLE_SPEAKER) && sdkInt >= 31 -> OutputKind.BLUETOOTH
        type == TYPE_BLE_BROADCAST && sdkInt >= 33 -> OutputKind.BLUETOOTH
        type in WIRED_TYPES -> OutputKind.WIRED
        type in SPEAKER_TYPES -> OutputKind.SPEAKER
        else -> OutputKind.OTHER
    }

    /**
     * Bluetooth se ce n'è uno, altrimenti cablato, altrimenti auto se il telefono è in modalità auto
     * (con Android Auto l'A2DP può sparire e restare solo SCO), altrimenti altoparlante (mai OTHER).
     */
    fun currentKind(types: Collection<Int>, sdkInt: Int, carMode: Boolean = false): OutputKind {
        val kinds = types.map { classify(it, sdkInt) }
        return when {
            OutputKind.BLUETOOTH in kinds -> OutputKind.BLUETOOTH
            OutputKind.WIRED in kinds -> OutputKind.WIRED
            carMode -> OutputKind.CAR
            else -> OutputKind.SPEAKER
        }
    }

    fun isExternal(kind: OutputKind): Boolean =
        kind == OutputKind.BLUETOOTH || kind == OutputKind.WIRED || kind == OutputKind.CAR

    fun isAllowedOutput(kind: OutputKind, setting: OutputSetting): Boolean =
        isExternal(kind) || setting == OutputSetting.ALSO_SPEAKER

    private fun inHold(lastNoisyAtMs: Long, nowMs: Long): Boolean =
        lastNoisyAtMs > 0 && nowMs >= lastNoisyAtMs && nowMs - lastNoisyAtMs < NOISY_HOLD_MS

    private fun inSettle(lastNoisyAtMs: Long, nowMs: Long): Boolean =
        lastNoisyAtMs > 0 && nowMs >= lastNoisyAtMs && nowMs - lastNoisyAtMs < NOISY_SETTLE_MS

    /**
     * L'attesa dopo lo scollegamento vale solo con la musica sull'altoparlante: se resta un'uscita
     * esterna (altro Bluetooth, cuffie a filo, modalità auto) non fa attendere, tranne nei primi
     * [NOISY_SETTLE_MS]. Il noisy arriva prima del cambio d'instradamento: si decide a ogni controllo
     * con l'uscita del momento (anche dopo un riavvio).
     */
    fun decide(kind: OutputKind, setting: OutputSetting, lastNoisyAtMs: Long, nowMs: Long): OutputDecision = when {
        !isAllowedOutput(kind, setting) -> OutputDecision.WAIT_FOR_OUTPUT
        !isExternal(kind) && inHold(lastNoisyAtMs, nowMs) -> OutputDecision.HOLD_AFTER_NOISY
        isExternal(kind) && inSettle(lastNoisyAtMs, nowMs) -> OutputDecision.HOLD_AFTER_NOISY
        else -> OutputDecision.ALLOW
    }

    fun mayStart(kind: OutputKind, setting: OutputSetting, lastNoisyAtMs: Long, nowMs: Long): Boolean =
        decide(kind, setting, lastNoisyAtMs, nowMs) == OutputDecision.ALLOW

    /**
     * Attesa residua per lo stato, secondo l'uscita del momento: con un'uscita esterna ancora vista
     * resta solo il tratto di [NOISY_SETTLE_MS] dopo il noisy; con altoparlante o altro i 5 minuti.
     */
    fun holdRemainingMs(kind: OutputKind, lastNoisyAtMs: Long, nowMs: Long): Long = when {
        !isExternal(kind) -> holdRemainingMs(lastNoisyAtMs, nowMs)
        inSettle(lastNoisyAtMs, nowMs) -> NOISY_SETTLE_MS - (nowMs - lastNoisyAtMs)
        else -> 0L
    }

    fun holdRemainingMs(lastNoisyAtMs: Long, nowMs: Long): Long =
        if (inHold(lastNoisyAtMs, nowMs)) NOISY_HOLD_MS - (nowMs - lastNoisyAtMs) else 0L

    /**
     * Ritardo del prossimo controllo durante l'attesa dopo il noisy: alla sua fine se arriva prima
     * dell'intervallo (al massimo ~2 s con un'uscita esterna), così la musica riparte appena si può.
     */
    fun checkDelayDuringHold(normalDelayMs: Long, holdRemainingMs: Long): Long =
        if (holdRemainingMs > 0) minOf(normalDelayMs, holdRemainingMs) else normalDelayMs

    /** Uscite esterne appena collegate: non ancora note e Bluetooth o cablate. */
    fun newExternal(added: List<OutputDevice>, knownIds: Set<Int>, sdkInt: Int): List<OutputDevice> =
        added.filter { it.id !in knownIds && isExternal(classify(it.type, sdkInt)) }

    fun isLoss(before: OutputKind, after: OutputKind): Boolean = isExternal(before) && after == OutputKind.SPEAKER

    fun lostAllowedOutput(before: OutputKind, after: OutputKind, setting: OutputSetting): Boolean =
        isLoss(before, after) && setting == OutputSetting.EXTERNAL_ONLY

    fun shouldPauseAfterLoss(kindNow: OutputKind, setting: OutputSetting, musicPlaying: Boolean, inCall: Boolean): Boolean =
        kindNow == OutputKind.SPEAKER && setting == OutputSetting.EXTERNAL_ONLY && musicPlaying && !inCall

    /**
     * Da un'uscita esterna a un'altra esterna diversa (es. Bluetooth → cuffie a filo): l'attesa non serve.
     * Non verso l'auto: lì [decide] ignora già l'attesa, e tenerla serve quando poi si esce dall'auto.
     */
    fun clearsNoisyHold(before: OutputKind, after: OutputKind): Boolean =
        isExternal(before) && isExternal(after) && after != OutputKind.CAR && before != after

    /** Uscita dalla modalità auto con la musica che finirebbe sull'altoparlante: attesa come uno scollegamento. */
    fun carExitHolds(before: OutputKind, after: OutputKind): Boolean =
        before == OutputKind.CAR && isLoss(before, after)

    /**
     * Rimossa un'uscita esterna ma il tipo non è cambiato (da Android 13 l'instradamento può
     * aggiornarsi poco dopo): va ricontrollato ([nextRoutingRetryDelay]).
     */
    fun needsRoutingRetry(removed: List<OutputDevice>, before: OutputKind, after: OutputKind, sdkInt: Int): Boolean =
        before == after && removed.any { isExternal(classify(it.type, sdkInt)) }

    /**
     * Ricontrolli dell'instradamento dopo una rimozione, misurati dalla rimozione: tutti entro
     * [LOSS_EVENT_MS], così una perdita vista lì è ancora legata all'evento e viene sorvegliata.
     */
    val ROUTING_RETRY_DELAYS_MS: List<Long> = listOf(500L, 1_500L, 3_000L)

    /**
     * Ritardo da adesso del prossimo ricontrollo dopo la rimozione a [removedAtMs], o null: tipo
     * cambiato rispetto a [kindAtRemoval], ricontrolli finiti o rimozione sconosciuta/nel futuro.
     */
    fun nextRoutingRetryDelay(removedAtMs: Long, nowMs: Long, kindAtRemoval: OutputKind, kindNow: OutputKind): Long? {
        if (removedAtMs <= 0L || nowMs < removedAtMs || kindNow != kindAtRemoval) return null
        val elapsed = nowMs - removedAtMs
        val next = ROUTING_RETRY_DELAYS_MS.firstOrNull { it > elapsed && it <= LOSS_EVENT_MS } ?: return null
        return next - elapsed
    }

    /** true se l'ultimo evento di uscita (scollegamento, noisy, fine modalità auto) è recente. */
    fun lossFromEvent(lastOutputEventAtMs: Long, nowMs: Long): Boolean =
        lastOutputEventAtMs > 0 && nowMs >= lastOutputEventAtMs && nowMs - lastOutputEventAtMs <= LOSS_EVENT_MS

    /**
     * Una perdita vista prima del suo evento (es. dal controllo periodico) è confermata da un evento
     * arrivato non prima della perdita e al massimo [LOSS_EVENT_MS] dopo.
     */
    fun confirmsLoss(unconfirmedLossAtMs: Long, eventAtMs: Long): Boolean =
        unconfirmedLossAtMs > 0 && eventAtMs >= unconfirmedLossAtMs &&
            eventAtMs - unconfirmedLossAtMs <= LOSS_EVENT_MS

    /**
     * Ritardi dei controlli da adesso, ancorati alla perdita (quelli già passati si saltano).
     * Se il primo controllo è già passato (conferma arrivata tardi) se ne aggiunge uno a 1 s da adesso.
     */
    fun lossCheckDelays(lossAtMs: Long, nowMs: Long): List<Long> {
        val elapsed = nowMs - lossAtMs
        val pending = LOSS_CHECKS_MS.map { it - elapsed }.filter { it >= 0 }
        val first = LOSS_CHECKS_MS.first()
        return if (elapsed > first) (listOf(first) + pending).distinct().sorted() else pending
    }

    /**
     * true se lo scollegamento salvato vale ancora: non nel futuro e dello stesso boot
     * (un numero di boot negativo vuol dire sconosciuto: decide solo l'orologio).
     */
    fun keepsSavedNoisy(savedAtMs: Long, nowMs: Long, savedBoot: Int, currentBoot: Int): Boolean =
        savedAtMs > 0 && savedAtMs <= nowMs &&
            (savedBoot < 0 || currentBoot < 0 || savedBoot == currentBoot)

    /** true se, dopo una perdita a [lossAtMs], va ancora controllata la pausa (una sola per perdita). */
    fun lossPauseDue(lossAtMs: Long, nowMs: Long, alreadyPaused: Boolean): Boolean =
        !alreadyPaused && lossAtMs > 0 && nowMs >= lossAtMs && nowMs - lossAtMs <= LOSS_WATCH_MS

    /** Valore salvato → impostazione; null o sconosciuto → solo uscite esterne. */
    fun parseSetting(raw: String?): OutputSetting =
        OutputSetting.values().firstOrNull { it.key == raw } ?: OutputSetting.EXTERNAL_ONLY
}

package com.alwaysmu.app

/**
 * Auto-apprendimento «apri prima l'app» (Piano N° 24): se a musica partita l'audio esce come
 * una chiamata (Bluetooth HFP/SCO, [MusicController.isCallLikeAudio]) e non c'è una chiamata
 * vera, sul dispositivo attivo la prossima volta AlwaysMu apre prima l'app.
 * Si impara solo se l'utente non ha ancora scelto nulla per quel dispositivo
 * ([profileOpenFirst] null): una scelta manuale («sì» o «no») non si sovrascrive mai, e dopo
 * l'apprendimento il valore è true, quindi l'avviso esce una volta sola.
 *
 * Contro i falsi positivi di SCO servono tutte e due le letture:
 * - [candidate] a musica partita, con o senza comandi: non entro [AFTER_CALL_EXCLUDE_MS] dalla
 *   fine di una chiamata (SCO che si chiude tardi);
 * - [confirm] dopo [CONFIRM_DELAY_MS]: audio ancora come una chiamata, stesso dispositivo
 *   attivo e musica ancora in riproduzione.
 * Limite noto: se SCO è aperto su un altro dispositivo Bluetooth (non quello attivo per la
 * musica), le API usate non lo distinguono e il profilo attivo può imparare a torto; la
 * scelta manuale in «Dispositivi» lo corregge.
 */
object CallLikeLearnPolicy {

    /**
     * Nome con cui l'avviso e lo stato indicano il dispositivo (Piano N° 24, «Per le cuffie X
     * apro prima l'app»): il nome del profilo, o [fallback] (il tipo d'uscita) se è vuoto. Solo
     * avviso e stato: nel registro resta il solo tipo d'uscita.
     */
    fun deviceLabel(name: String, fallback: String): String = name.trim().ifEmpty { fallback }

    /**
     * Le due versioni di «X» (Piano N° 24): col nome ([deviceLabel]) per l'avviso privato e per lo
     * stato live in memoria; col solo tipo d'uscita ([kindLabel]) per lo stato salvato
     * (`last_status`, incluso nel backup), la notifica fissa e la versione pubblica dell'avviso
     * sulla schermata di blocco.
     */
    fun learnedLabels(name: String, kindLabel: String): Pair<String, String> =
        deviceLabel(name, kindLabel) to kindLabel

    /** Dopo la fine di una chiamata SCO può restare aperto: per questo tempo non si impara. */
    const val AFTER_CALL_EXCLUDE_MS = 30_000L

    /** Attesa prima della seconda lettura di SCO. */
    const val CONFIRM_DELAY_MS = 500L

    /** Prima lettura, a musica partita; [callEndedAtMs] 0 = nessuna chiamata finita vista. */
    fun candidate(
        callLikeAudio: Boolean,
        inCall: Boolean,
        profileOpenFirst: Boolean?,
        nowMs: Long,
        callEndedAtMs: Long,
    ): Boolean = callLikeAudio && !inCall && profileOpenFirst == null &&
        !(callEndedAtMs > 0L && nowMs - callEndedAtMs < AFTER_CALL_EXCLUDE_MS)

    /**
     * Lo stato «…la prossima volta apro prima l'app» si mostra alla seconda lettura solo se nel
     * frattempo non è partito un altro tentativo e lo stato non è cambiato: non copre mai uno
     * stato più recente (il profilo si impara comunque).
     */
    fun showsLearnedStatus(attemptSeqThen: Long, attemptSeqNow: Long, statusSeqThen: Long, statusSeqNow: Long): Boolean =
        attemptSeqThen == attemptSeqNow && statusSeqThen == statusSeqNow

    /**
     * Seconda lettura dopo [CONFIRM_DELAY_MS]: si impara solo se vale ancora tutto, compresa la
     * finestra di [AFTER_CALL_EXCLUDE_MS] dopo una chiamata finita nel frattempo
     * ([callEndedAtMs] 0 = nessuna chiamata finita vista).
     */
    fun confirm(
        callLikeAudio: Boolean,
        inCall: Boolean,
        sameKey: Boolean,
        musicPlaying: Boolean,
        profileOpenFirst: Boolean?,
        nowMs: Long = 0L,
        callEndedAtMs: Long = 0L,
    ): Boolean = callLikeAudio && !inCall && sameKey && musicPlaying && profileOpenFirst == null &&
        !(callEndedAtMs > 0L && nowMs - callEndedAtMs < AFTER_CALL_EXCLUDE_MS)

    /**
     * Volume chiamata (Piano N° 53), prima lettura: audio come una chiamata senza chiamata vera e
     * non entro [AFTER_CALL_EXCLUDE_MS] dalla fine di una. Vale anche con «apri prima l'app» già
     * scelto o imparato: il volume della chiamata serve finché l'audio esce così.
     */
    fun voiceVolumeCandidate(callLikeAudio: Boolean, inCall: Boolean, nowMs: Long, callEndedAtMs: Long): Boolean =
        callLikeAudio && !inCall && !(callEndedAtMs > 0L && nowMs - callEndedAtMs < AFTER_CALL_EXCLUDE_MS)

    /** Seconda lettura dopo [CONFIRM_DELAY_MS]: come [voiceVolumeCandidate], stesso dispositivo e musica che suona. */
    fun confirmVoiceVolume(
        callLikeAudio: Boolean,
        inCall: Boolean,
        sameKey: Boolean,
        musicPlaying: Boolean,
        nowMs: Long,
        callEndedAtMs: Long,
    ): Boolean = voiceVolumeCandidate(callLikeAudio, inCall, nowMs, callEndedAtMs) && sameKey && musicPlaying
}

package com.alwaysmu.app

/**
 * Finestra di tolleranza dopo la connessione di cuffie o auto (logica pura, testata sulla JVM).
 * Appena collegata l'uscita, l'autoradio manda spesso un proprio Play e alcune app riprendono
 * da sole: per [effectiveGraceMs] AlwaysMu non avvia nulla, poi fa un solo controllo e parte solo
 * se la musica è ancora ferma. Gli istanti sono `SystemClock.elapsedRealtime()`.
 */
object ConnectGrace {
    const val DEFAULT_GRACE_S = 10
    const val MAX_GRACE_S = 30
    /** Attesa minima con le app che riprendono da sole alla connessione. */
    const val SELF_RESUME_MIN_GRACE_S = 10
    /** Connessioni dello stesso dispositivo più ravvicinate di così sono doppioni. */
    const val DEDUPE_MS = 3_000L

    /**
     * App che ricevono la connessione Bluetooth per conto loro (manifest degli APK analizzati
     * il 24/11/2026) o, come Poweramp, scartano i tasti arrivati subito dopo un cambio di uscita.
     */
    val SELF_RESUMING_PACKAGES: Set<String> = setOf(
        "com.spotify.music",
        "com.google.android.apps.youtube.music",
        "com.amazon.mp3",
        "com.maxmpz.audioplayer",
    )

    fun clampSeconds(v: Int): Int = v.coerceIn(0, MAX_GRACE_S)

    fun isSelfResuming(pkg: String): Boolean = pkg in SELF_RESUMING_PACKAGES

    /** true se uno dei pacchetti dell'app scelta riprende da solo. */
    fun isSelfResuming(packages: Collection<String>): Boolean = packages.any(::isSelfResuming)

    fun effectiveGraceMs(userSeconds: Int, selectedPkg: String): Long =
        effectiveGraceMs(userSeconds, listOf(selectedPkg))

    /** Attesa scelta dall'utente (0–30 s); almeno 10 s se l'app scelta riprende da sola. */
    fun effectiveGraceMs(userSeconds: Int, packages: Collection<String>): Long {
        val s = clampSeconds(userSeconds)
        val seconds = if (isSelfResuming(packages)) maxOf(s, SELF_RESUME_MIN_GRACE_S) else s
        return seconds * 1000L
    }

    /** Millisecondi che restano della finestra (0 = nessuna connessione, finestra finita o orologio indietro). */
    fun remainingMs(connectedAtMs: Long, nowMs: Long, graceMs: Long): Long {
        if (connectedAtMs <= 0 || nowMs < connectedAtMs) return 0L
        return maxOf(0L, graceMs - (nowMs - connectedAtMs))
    }

    /** true se si può avviare la musica: finestra finita e musica non partita da sola. */
    fun shouldAct(connectedAtMs: Long, nowMs: Long, graceMs: Long, musicPlaying: Boolean): Boolean =
        remainingMs(connectedAtMs, nowMs, graceMs) == 0L && !musicPlaying

    /**
     * true se l'ingresso in modalità auto apre la finestra: non se è ancora aperta (es. Bluetooth
     * dell'auto collegato pochi secondi prima), che resta con il suo inizio e il suo nome.
     */
    fun reopensOnCarMode(connectedAtMs: Long, nowMs: Long, graceMs: Long): Boolean =
        remainingMs(connectedAtMs, nowMs, graceMs) == 0L

    /**
     * true se una fermata rilevata a [pendingAtMs] e confermata a [nowMs] cade nella finestra:
     * è la contesa tra autoradio e app, non una pausa dell'utente. [probeDelayMs] è il ritardo
     * con cui la fermata viene rilevata (flusso audio guardato dopo 1 s): una fermata nell'ultimo
     * tratto della finestra rilevata poco dopo la fine conta ancora (solo se c'è una finestra).
     */
    fun coversPause(
        connectedAtMs: Long, graceMs: Long, pendingAtMs: Long, nowMs: Long, probeDelayMs: Long = 0L,
    ): Boolean {
        if (graceMs <= 0L) return false
        return remainingMs(connectedAtMs, pendingAtMs, graceMs + maxOf(0L, probeDelayMs)) > 0 ||
            remainingMs(connectedAtMs, nowMs, graceMs) > 0
    }
}

/** Scarta le connessioni doppie dello stesso dispositivo entro [windowMs] dall'ultima accettata. */
class ConnectDedupe(private val windowMs: Long = ConnectGrace.DEDUPE_MS) {
    private val acceptedAt = mutableMapOf<String, Long>()

    /** true se la connessione di [key] è nuova; l'ora si aggiorna solo quando è accettata. */
    fun accept(key: String, nowMs: Long): Boolean {
        val last = acceptedAt[key]
        if (last != null && nowMs >= last && nowMs - last < windowMs) return false
        acceptedAt[key] = nowMs
        return true
    }

    /** Dispositivo rimosso: il prossimo ricollegamento è una connessione vera, non un doppione. */
    fun forget(key: String) {
        acceptedAt.remove(key)
    }
}

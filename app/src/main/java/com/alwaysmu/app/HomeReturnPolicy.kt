package com.alwaysmu.app

/**
 * Ritorno alla Home dopo l'avvio (Piano N° 40), logica pura.
 *
 * Opt-in per dispositivo, altrimenti globale (campo home di AMDEV8,
 * [EffectiveSettings.homeReturn]); il globale `home_return_enabled` in [Prefs] è spento
 * di default (valore corrotto = spento). Il servizio passa qui il valore risolto per il
 * dispositivo del tentativo come `optInEnabled`. Il candidato si arma solo quando AlwaysMu ha
 * davvero aperto l'app musicale in questo tentativo — apertura L con invio
 * non fallito, pagina scelta U con invio non fallito (Piano N° 33), tocco
 * sull'avviso di ripartenza (Piano N° 39) come unico privilegio, oppure
 * ricerca vuota Q con invio riuscito — e solo con opt-in
 * acceso, schermo interattivo e telefono sbloccato in quel momento. Mai per
 * comandi senza apertura (R/S/N/B/K/PP), apertura non tentata per backoff,
 * candidato dell'avviso senza tocco, musica partita da sola (SELF) o
 * tentativo finito in caricamento (STILL_STARTING).
 *
 * A musica partita verificata (PLAYING) entro [MAX_DISPATCH_TO_PLAYING_MS]
 * dall'apertura, il candidato dello stesso tentativo e pacchetto si consuma
 * una volta sola e programma l'invio della Home dopo [HOME_DELAY_MS], senza
 * wake lock: se il telefono dorme e il fuoco arriva con più di
 * [MAX_FIRE_LATE_MS] di ritardo oltre la scadenza programmata, si abortisce
 * come stantio invece di svegliare o sorprendere l'utente. Al fuoco tutte le
 * guardie si rileggono fresche ([decide]); tra due invii riusciti valgono
 * [COOLDOWN_MS]. Tutti gli istanti sono `elapsedRealtime`.
 *
 * Attribuzione: nella completa con accesso alle notifiche la musica deve
 * risultare proprio del pacchetto aperto, altrimenti fail-closed; nella
 * standard e nella completa senza accesso vale la verifica esistente della
 * fase, che non distingue l'app (limite dichiarato nella nota in interfaccia).
 * Se AlwaysMu è in primo piano si abortisce: l'utente sta usando AlwaysMu.
 * Non si torna mai all'app di prima: si chiede solo la schermata Home, e
 * «richiesta» non vuol dire mostrata.
 */
object HomeReturnPolicy {

    /** Attesa tra musica partita verificata e richiesta della Home. */
    const val HOME_DELAY_MS = 1_500L

    /** Apertura → PLAYING verificato: oltre, il candidato è scaduto. */
    const val MAX_DISPATCH_TO_PLAYING_MS = 20_000L

    /** Ritardo massimo del fuoco oltre la scadenza programmata (niente wake lock). */
    const val MAX_FIRE_LATE_MS = 4_000L

    /** Attesa minima tra due richieste Home riuscite. */
    const val COOLDOWN_MS = 60_000L

    /** Come AlwaysMu ha aperto l'app musicale in questo tentativo. */
    enum class Source {
        /** Apertura L con privilegio noto (overlay o companion). */
        LAUNCH,

        /** Ricerca vuota Q (play-from-search) con invio riuscito. */
        SEARCH,

        /** Apertura dopo il tocco sull'avviso di ripartenza, unico privilegio. */
        TAP,

        /** Pagina scelta aperta al posto dell'app (Piano N° 33), invio non fallito. */
        URL;

        /** Codice chiuso della riga HOME a invio accettato. */
        val sentDetail: String
            get() = when (this) {
                LAUNCH -> "SENT_L"
                SEARCH -> "SENT_Q"
                TAP -> "SENT_TAP"
                URL -> "SENT_U"
            }
    }

    /**
     * Candidato armato all'apertura: [attemptSeq] e [pkg] lo legano a quel
     * tentativo, [dispatchedAtElapsedMs] è l'istante dell'invio riuscito.
     */
    data class Candidate(
        val attemptSeq: Int,
        val pkg: String,
        val source: Source,
        val dispatchedAtElapsedMs: Long,
    )

    /** Candidato consumato a PLAYING verificato, in attesa del fuoco. */
    data class Pending(
        val candidate: Candidate,
        val scheduledAtElapsedMs: Long,
    )

    /**
     * Decisione al fuoco. Ogni SKIP ha il suo codice chiuso per la riga HOME
     * ([logDetail]); l'invio rifiutato dal sistema è `FAILED`, deciso dal
     * servizio dopo un [SEND]. Opt-in spento, servizio fermo/distrutto,
     * candidato assente, di un altro tentativo o già consumato e nuovo
     * tentativo in corso valgono [SKIP_CHANGED] (contesto cambiato): il
     * servizio non scrive la riga se l'opt-in è spento o il servizio è fermo.
     */
    enum class Decision {
        SEND,
        SKIP_SCREEN,
        SKIP_LOCKED,
        SKIP_CALL,
        SKIP_QUIET,
        SKIP_SNOOZE,
        SKIP_CHANGED,
        SKIP_NOT_PLAYING,
        SKIP_STALE,
        SKIP_COOLDOWN;

        /** Codice chiuso della riga HOME; null per [SEND] (vale [Source.sentDetail]). */
        val logDetail: String?
            get() = if (this == SEND) null else name
    }

    /**
     * Sorgente di un'apertura L: [Source.TAP] solo con la finestra del tocco
     * attiva e nessun altro privilegio; con overlay o companion vale
     * [Source.LAUNCH] anche se la finestra è aperta.
     */
    fun launchSource(tapWindowActive: Boolean, otherPrivilege: Boolean): Source =
        if (tapWindowActive && !otherPrivilege) Source.TAP else Source.LAUNCH

    /**
     * Armamento a un invio di apertura riuscito (L/TAP/U con dispatch diverso
     * da FAILED, Q con `playFromSearch` vero; lo decide il servizio): il
     * candidato nuovo vale solo con opt-in acceso, schermo interattivo e
     * telefono sbloccato in quel momento. L'ultima apertura decide: una Q
     * dopo una L sostituisce il candidato (sorgente e istante nuovi), e
     * un'apertura con guardie cadute lo azzera invece di lasciare quello
     * precedente. Un solo candidato, consumato una volta a [schedule].
     */
    fun arm(
        attemptSeq: Int,
        pkg: String,
        source: Source,
        dispatchedAtElapsedMs: Long,
        optInEnabled: Boolean,
        interactive: Boolean,
        keyguardLocked: Boolean,
    ): Candidate? =
        if (optInEnabled && interactive && !keyguardLocked && pkg.isNotEmpty()) {
            Candidate(attemptSeq, pkg, source, dispatchedAtElapsedMs)
        } else {
            null
        }

    /** true se il candidato è di questo tentativo e pacchetto ma scaduto a PLAYING. */
    fun isStaleAtPlaying(
        candidate: Candidate?,
        currentAttemptSeq: Int,
        pkg: String,
        nowElapsedMs: Long,
    ): Boolean {
        if (candidate == null || candidate.attemptSeq != currentAttemptSeq ||
            candidate.pkg != pkg
        ) {
            return false
        }
        val elapsed = nowElapsedMs - candidate.dispatchedAtElapsedMs
        return elapsed < 0L || elapsed > MAX_DISPATCH_TO_PLAYING_MS
    }

    /**
     * Programmazione a PLAYING verificato: solo candidato dello stesso
     * tentativo e pacchetto, con apertura → PLAYING entro
     * [MAX_DISPATCH_TO_PLAYING_MS] (confine incluso). Il candidato si consuma
     * qui: una seconda chiamata senza candidato non programma nulla.
     */
    fun schedule(
        candidate: Candidate?,
        currentAttemptSeq: Int,
        pkg: String,
        nowElapsedMs: Long,
    ): Pending? {
        if (candidate == null || candidate.attemptSeq != currentAttemptSeq ||
            candidate.pkg != pkg || isStaleAtPlaying(candidate, currentAttemptSeq, pkg, nowElapsedMs)
        ) {
            return null
        }
        return Pending(candidate, nowElapsedMs)
    }

    /**
     * Matrice delle guardie al fuoco, tutte fresche. [interactive] è
     * fail-closed nel controller (PowerManager assente o errore = spento,
     * mai il default permissivo di `isScreenOn`), [keyguardLocked] pure
     * (assente o errore = bloccato), [ownAppForeground] pure (importance
     * non leggibile = in primo piano). [completeWithAccess] distingue
     * l'attribuzione certa ([playingPackage] deve essere il pacchetto
     * aperto) dalla verifica esistente della standard/senza accesso, dove
     * [playingPackage] non si guarda. [lastSentAtElapsedMs] è l'ultimo invio
     * riuscito in questa istanza (null = nessuno) per il cooldown.
     */
    fun decide(
        pending: Pending?,
        currentAttemptSeq: Int,
        attemptInProgress: Boolean,
        optInEnabled: Boolean,
        serviceEnabled: Boolean,
        destroyed: Boolean,
        interactive: Boolean,
        keyguardLocked: Boolean,
        inCall: Boolean,
        callLikeAudio: Boolean,
        quiet: Boolean,
        snoozed: Boolean,
        effectivePackage: String?,
        outputAllowed: Boolean,
        deviceKeyChanged: Boolean,
        playbackPhase: PlaybackPhase,
        completeWithAccess: Boolean,
        playingPackage: String?,
        ownAppForeground: Boolean,
        nowElapsedMs: Long,
        lastSentAtElapsedMs: Long?,
    ): Decision {
        val candidate = pending?.candidate ?: return Decision.SKIP_CHANGED
        if (candidate.attemptSeq != currentAttemptSeq || attemptInProgress ||
            !optInEnabled || !serviceEnabled || destroyed
        ) {
            return Decision.SKIP_CHANGED
        }
        if (!interactive) return Decision.SKIP_SCREEN
        if (keyguardLocked) return Decision.SKIP_LOCKED
        if (inCall || callLikeAudio) return Decision.SKIP_CALL
        if (quiet) return Decision.SKIP_QUIET
        if (snoozed) return Decision.SKIP_SNOOZE
        if (effectivePackage != candidate.pkg || !outputAllowed || deviceKeyChanged ||
            ownAppForeground
        ) {
            return Decision.SKIP_CHANGED
        }
        if (playbackPhase != PlaybackPhase.PLAYING ||
            (completeWithAccess && playingPackage != candidate.pkg)
        ) {
            return Decision.SKIP_NOT_PLAYING
        }
        // Fuoco in anticipo o troppo in ritardo oltre la scadenza
        // programmata: stantio, niente invio (nessun wake lock lo tiene vivo).
        val dueAt = pending.scheduledAtElapsedMs + HOME_DELAY_MS
        if (nowElapsedMs < dueAt || nowElapsedMs - dueAt > MAX_FIRE_LATE_MS) {
            return Decision.SKIP_STALE
        }
        if (lastSentAtElapsedMs != null &&
            nowElapsedMs - lastSentAtElapsedMs < COOLDOWN_MS
        ) {
            return Decision.SKIP_COOLDOWN
        }
        return Decision.SEND
    }
}

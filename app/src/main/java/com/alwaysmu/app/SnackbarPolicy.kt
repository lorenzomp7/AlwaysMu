package com.alwaysmu.app

/**
 * Caso di snackbar con azione (Piano N° 60). I tre dell'Excel: volume cambiato («Annulla»
 * rimette il valore di prima), controllo fermato («Annulla» lo riavvia) e app musicale che
 * non risponde («Riprova» esegue «Controlla ora»). Poi ogni azione distruttiva, che agisce
 * senza finestra di conferma perché c'è «Annulla» (Excel: «Niente finestre di conferma: c'è
 * Annulla»): «Dimentica»/«Ripristina» in «Dispositivi», eliminazione di una fascia di
 * silenzio, cancellazione della pagina scelta, azzeramento della diagnostica e rimozione
 * dei dispositivi associati. Gli altri avvisi sono snackbar senza azione
 * ([SnackbarPolicy.INFO_DURATION_MS]).
 */
enum class SnackbarCase {
    VOLUME_CHANGE,
    SERVICE_STOP,
    APP_NOT_RESPONDING,
    DEVICE_FORGET,
    QUIET_WINDOW_DELETE,
    BROWSER_URL_DELETE,
    DIAG_RESET,
    COMPANION_REMOVE,
}

/** Azione offerta dalla snackbar: «Annulla» o «Riprova». */
enum class SnackbarActionKind { UNDO, RETRY }

/**
 * Piano di presentazione di una snackbar (Piano N° 60): caso, azione e
 * durata. Dodici secondi, più dei valori Material brevi/lunghi, perché
 * l'azione deve restare raggiungibile anche con TalkBack o con calma;
 * la snackbar si chiude comunque uscendo dalla schermata (`onPause`).
 */
data class SnackbarPlan(
    val case: SnackbarCase,
    val action: SnackbarActionKind,
    val durationMs: Int = 12_000,
)

/**
 * Serie di tentativi falliti vista dall'interfaccia (Piano N° 60): ultimi contatori di
 * [AttemptNotice] visti e se la serie ha già mostrato il suo «non risponde · Riprova».
 */
data class FailureSeries(val failureSeq: Long, val successSeq: Long, val shown: Boolean = false)

/** Esito di [SnackbarPolicy.onAttemptSeqs]: mostrare l'avviso e la serie aggiornata. */
data class FailureNotice(val show: Boolean, val series: FailureSeries)

/**
 * Logica pura delle snackbar con annullamento/riprova (Piano N° 60),
 * senza dipendenze Android (così si testa sulla JVM): quale azione offrire
 * per ogni caso, quando mostrare «non risponde», ripristino del profilo
 * dimenticato e guardia sull'annullamento dell'eliminazione di una fascia.
 * Testi e presentazione stanno nelle attività ([UiNotices]).
 */
object SnackbarPolicy {

    /** Durata degli avvisi informativi senza azione (al posto dei Toast). */
    const val INFO_DURATION_MS = 4_000

    /**
     * «%1$s non risponde · Riprova» solo al primo fallimento di una serie: un tentativo
     * fallito dopo l'altro non ripete l'avviso. La serie si chiude con un successo nuovo
     * ([successSeq] cresciuto) o con un tocco su «Riprova» ([onRetry]); il fallimento
     * successivo ne apre una nuova e si mostra di nuovo.
     */
    fun onAttemptSeqs(series: FailureSeries, failureSeq: Long, successSeq: Long): FailureNotice {
        val closedBySuccess = successSeq > series.successSeq
        val shownBefore = series.shown && !closedBySuccess
        val newFailure = failureSeq > series.failureSeq
        val show = newFailure && !shownBefore
        return FailureNotice(
            show = show,
            series = FailureSeries(
                failureSeq = maxOf(failureSeq, series.failureSeq),
                successSeq = maxOf(successSeq, series.successSeq),
                shown = shownBefore || show,
            ),
        )
    }

    /** Tocco su «Riprova»: la serie si chiude, il prossimo fallimento si mostra. */
    fun onRetry(series: FailureSeries): FailureSeries = series.copy(shown = false)

    /** L'avviso non è comparso (snackbar con azione ancora visibile): resta da mostrare. */
    fun notDisplayed(series: FailureSeries): FailureSeries = series.copy(shown = false)

    /**
     * Piano per [case], oppure null se [changed] è false: senza un cambio
     * vero non c'è niente da annullare e nessuna snackbar compare (es. volume
     * rilasciato sullo stesso valore). L'app che non risponde offre «Riprova», gli altri casi
     * «Annulla».
     */
    fun decide(case: SnackbarCase, changed: Boolean): SnackbarPlan? {
        if (!changed) return null
        val action = when (case) {
            SnackbarCase.VOLUME_CHANGE,
            SnackbarCase.SERVICE_STOP,
            SnackbarCase.DEVICE_FORGET,
            SnackbarCase.QUIET_WINDOW_DELETE,
            SnackbarCase.BROWSER_URL_DELETE,
            SnackbarCase.DIAG_RESET,
            SnackbarCase.COMPANION_REMOVE -> SnackbarActionKind.UNDO
            SnackbarCase.APP_NOT_RESPONDING -> SnackbarActionKind.RETRY
        }
        return SnackbarPlan(case, action)
    }

    /**
     * true se l'azione si compie solo alla chiusura della snackbar senza «Annulla»: azioni che
     * non si possono rifare da sole (diagnostica azzerata, dispositivi associati rimossi da
     * Android). Le altre agiscono subito e «Annulla» rimette lo snapshot.
     */
    fun commitsOnDismiss(case: SnackbarCase): Boolean =
        case == SnackbarCase.DIAG_RESET || case == SnackbarCase.COMPANION_REMOVE

    /**
     * Rubrica dopo l'annullamento di «Dimentica»/«Ripristina», con
     * [snapshot] il profilo esatto salvato prima della rimozione; null se
     * il ripristino è in conflitto con lo stato attuale e non va fatto
     * (l'attività mostra il messaggio di conflitto, senza scrivere nulla):
     *
     * - profilo assente: si rimette com'era ([DeviceProfiles.put]), ma con
     *   la rubrica già a [DeviceProfiles.MAX_DEVICES] si rifiuta invece di
     *   sfrattare un altro dispositivo per fare posto;
     * - profilo ricreato di default (il servizio lo ha rivisto alla
     *   connessione, nessuna scelta propria): si sostituisce con lo
     *   snapshot conservando la chiave corrente, così un nome cambiato nel
     *   frattempo resta quello nuovo;
     * - profilo già uguale allo snapshot nelle scelte: niente da fare, la
     *   rubrica resta com'è;
     * - profilo modificato nel frattempo (scelte proprie o disattivato):
     *   null, le scelte nuove non si sovrascrivono.
     *
     * Per l'altoparlante [DeviceProfile.enabled] non conta (è «Avvia la
     * musica su», che «Ripristina» non tocca) e attesa e «chiedi alla
     * connessione» non valgono: un suo profilo esistente ha sempre scelte
     * proprie, quindi o è già uguale allo snapshot o è in conflitto.
     */
    fun restoreDevice(book: List<DeviceProfile>, snapshot: DeviceProfile): List<DeviceProfile>? {
        val current = DeviceProfiles.find(book, snapshot.key)
            ?: return if (book.size >= DeviceProfiles.MAX_DEVICES) {
                null
            } else {
                DeviceProfiles.put(book, snapshot)
            }
        if (sameChoices(current, snapshot)) return book
        if (!isRecreatedDefault(current)) return null
        val restored = snapshot.copy(key = current.key)
        return book.map { if (it === current) restored else it }
    }

    /** Profilo ricreato senza scelte: di default, o altoparlante senza scelte (enabled non conta). */
    private fun isRecreatedDefault(p: DeviceProfile): Boolean =
        if (p.key.kind == DeviceKind.SPEAKER) p.hasNoChoices else p.isDefault

    /** Stesse scelte di [b], ignorando la chiave e i campi che per quel tipo non valgono. */
    private fun sameChoices(a: DeviceProfile, b: DeviceProfile): Boolean {
        val speaker = a.key.kind == DeviceKind.SPEAKER
        return (speaker || a.enabled == b.enabled) &&
            a.appKey == b.appKey &&
            a.volumePercent == b.volumePercent &&
            a.enforceVolume == b.enforceVolume &&
            (speaker || a.graceSec == b.graceSec) &&
            a.openAppFirst == b.openAppFirst &&
            (speaker || a.askOnConnect == b.askOnConnect) &&
            a.maxVolumePercent == b.maxVolumePercent &&
            (speaker || a.saveManualVolume == b.saveManualVolume) &&
            (speaker || a.disconnectVolumeMode == b.disconnectVolumeMode) &&
            // «Ri-sincronizza il volume» (Piano N° 43) conta per le uscite esterne.
            (!VolumeNudgePolicy.appliesTo(a.key.kind) || a.volumeNudge == b.volumeNudge) &&
            // Campi AMDEV8 (Piano N° 13, 16, 28, 40); l'URI conta solo con la playlist.
            a.gradualVolume == b.gradualVolume &&
            a.homeReturn == b.homeReturn &&
            a.ignoreQuietHours == b.ignoreQuietHours &&
            a.emptyAction == b.emptyAction &&
            (a.emptyAction != EmptyAction.PLAYLIST || a.playlistUri == b.playlistUri)
    }

    /**
     * «Annulla» dell'eliminazione di una fascia di silenzio (Piano N° 16 e 60): solo se
     * l'elenco corrente è ancora quello salvato dall'eliminazione, così un cambio fatto nel
     * frattempo non si sovrascrive.
     */
    fun canUndoQuietSchedule(current: QuietSchedule, savedNew: QuietSchedule): Boolean =
        current == savedNew

    /**
     * «Annulla» della cancellazione della pagina scelta (Piano N° 33 e 60): solo se per
     * quell'app non è stata salvata un'altra pagina nel frattempo ([current] = pagina salvata
     * ora, null = nessuna), così una scelta più recente non si sovrascrive.
     */
    fun canUndoBrowserUrlDelete(current: String?): Boolean = current == null

    /**
     * Se una snackbar con azione nuova può sostituire quella visibile (Piani N° 60 e 62). Dal
     * servizio o ritardata ([fromService]) non sostituisce una snackbar con azione ancora
     * visibile ([activeHasAction]) di un altro caso: l'utente potrebbe star per toccare la
     * sua azione. Fa eccezione il volume su un'altra snackbar del volume (un gesto più
     * recente dello slider: quella vecchia avrebbe la percentuale e l'«Annulla» sbagliati).
     * «Non risponde» dal servizio non sostituisce mai un'azione visibile, come prima.
     */
    fun replaces(
        activeCase: SnackbarCase?,
        newCase: SnackbarCase,
        fromService: Boolean,
        activeHasAction: Boolean,
    ): Boolean =
        !fromService || !activeHasAction ||
            (newCase == SnackbarCase.VOLUME_CHANGE && activeCase == SnackbarCase.VOLUME_CHANGE)
}

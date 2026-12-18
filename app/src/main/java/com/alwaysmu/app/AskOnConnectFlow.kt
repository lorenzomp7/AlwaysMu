package com.alwaysmu.app

/**
 * Cosa il servizio mette a disposizione di [AskOnConnectFlow] (Piano N° 69, passo 6.4): stato
 * dell'uscita e del tentativo, impostazioni, silenzio, app predefinita e fase della riproduzione,
 * ricontrolli e avvio, stato e wake lock, testi, costruzione e invio della notifica della domanda
 * e registro. Nei test è un finto.
 */
interface AskOnConnectHost {
    val activeKey: DeviceKey?
    val outputKind: OutputKind
    val lastOutputEventAt: Long
    val attemptInProgress: Boolean
    val destroyed: Boolean

    /** `prefs.enabled`. */
    val serviceEnabled: Boolean

    fun effective(): EffectiveSettings
    fun effectiveFor(key: DeviceKey?): EffectiveSettings
    fun packageFor(appKey: String): String?
    fun isQuietNow(): Boolean
    fun quietStatus(): String

    /** `music.defaultMusicAppResolution()`. */
    fun defaultMusicAppResolution(): DefaultMusicAppResolution
    fun defaultMusicAppFallbackStatus(fallback: DefaultMusicAppFallback): String

    /** `music.playbackPhase()` e `music.isStartingFor(pkg)`. */
    fun playbackPhase(): PlaybackPhase
    fun isStartingFor(pkg: String): Boolean

    fun startPlayback()
    fun postCheck()
    fun scheduleNext(delayMs: Long)
    fun refreshOutput(now: Long)
    fun updateWakeLock()
    fun setStatus(text: String)

    /** `getString(R.string.status_wait_output)`. */
    fun waitOutputStatus(): String

    /** `getString(R.string.status_starting_wait, label)`. */
    fun startingWaitStatus(label: String): String

    /** `getString(R.string.status_starting_wait_other)`. */
    fun startingWaitOtherStatus(): String
    fun askWaitingStatus(selectedApp: MusicApp): String
    fun askDeclinedStatus(): String
    fun canPresentAsk(): Boolean

    /**
     * Costruisce e invia la notifica della domanda (le righe di `presentAsk` da `val open` a
     * `build()` e il `notify`); false dove prima c'era il `catch` (permesso revocato).
     */
    fun notifyAsk(episodeId: Long, selectedApp: MusicApp): Boolean

    /** `getSystemService(NotificationManager::class.java)?.cancel(ASK_NOTIFICATION_ID)`. */
    fun cancelAskNotification()

    /** `getSystemService(NotificationManager::class.java).cancel(ASK_NOTIFICATION_ID)` (senza `?.`, come in `onAskAnswer`). */
    fun cancelAskNotificationOnAnswer()

    fun log(type: LogType, pkg: String, detail: String, value: Long)
    fun flushLog()
}

/**
 * «Chiedi alla connessione» (Piano N° 25), tolto da `MusicWatchdogService` (Piano N° 69, passo
 * 6.4): codice spostato senza cambiare i corpi, senza dipendenze Android. Episodio, dispositivo
 * a cui appartiene, attese, lampo e cancello prima dell'avvio; la decisione pura resta in
 * [AskOnConnectPolicy]. Costruzione e invio della notifica restano nel servizio, dietro l'host.
 */
class AskOnConnectFlow(
    private val clock: Clock,
    private val scheduler: Scheduler,
    private val host: AskOnConnectHost,
) {

    private val activeKey: DeviceKey? get() = host.activeKey
    private val outputKind: OutputKind get() = host.outputKind
    private val lastOutputEventAt: Long get() = host.lastOutputEventAt
    private val attemptInProgress: Boolean get() = host.attemptInProgress
    private val destroyed: Boolean get() = host.destroyed

    private fun matchesKey(a: DeviceKey?, b: DeviceKey?): Boolean = DeviceKeyMatch.same(a, b)
    private fun effective(): EffectiveSettings = host.effective()
    private fun effectiveFor(key: DeviceKey?): EffectiveSettings = host.effectiveFor(key)
    private fun packageFor(appKey: String): String? = host.packageFor(appKey)
    private fun isQuietNow(): Boolean = host.isQuietNow()
    private fun quietStatus(): String = host.quietStatus()
    private fun defaultMusicAppFallbackStatus(fallback: DefaultMusicAppFallback): String =
        host.defaultMusicAppFallbackStatus(fallback)
    private fun startPlayback() = host.startPlayback()
    private fun postCheck() = host.postCheck()
    private fun scheduleNext(delayMs: Long) = host.scheduleNext(delayMs)
    private fun refreshOutput(now: Long) = host.refreshOutput(now)
    private fun updateWakeLock() = host.updateWakeLock()
    private fun setStatus(text: String) = host.setStatus(text)
    private fun askWaitingStatus(selectedApp: MusicApp): String = host.askWaitingStatus(selectedApp)
    private fun askDeclinedStatus(): String = host.askDeclinedStatus()
    private fun canPresentAsk(): Boolean = host.canPresentAsk()
    private fun log(type: LogType, pkg: String = "", detail: String = "", value: Long = 0L) =
        host.log(type, pkg, detail, value)
    private fun flushLog() = host.flushLog()

    /**
     * «Chiedi alla connessione» (Piano N° 25), solo in memoria: episodio corrente, dispositivo a
     * cui appartiene (mai in stato, notifica o registro), contatore degli episodi per scartare
     * le risposte vecchie e se il rifiuto è per notifiche disattivate (testo di stato diverso).
     */
    var askEpisode = AskEpisode()
        private set
    private var askKey: DeviceKey? = null

    /**
     * Dispositivi collegati con l'opt-in acceso mentre un altro era attivo (Piano N° 25): la
     * domanda è in attesa e si arma quando diventano attivi, prima del primo avvio su di loro
     * ([AskOnConnectPolicy.onActive]), anche se l'instradamento ci arriva senza una nuova
     * connessione. Solo in memoria (mai in stato, notifica o registro), consumata alla prima
     * attivazione o a una nuova connessione vera dello stesso dispositivo; uno scollegamento non
     * la toglie, così un ricollegamento lampo la conserva come l'episodio. Da fuori si legge
     * soltanto (l'host del servizio la espone come [Set]).
     */
    val askPendingKeys = LinkedHashSet<DeviceKey>()
    private var askSeq = 0L
    var askDeclinedNoNotif = false
        private set

    /**
     * Lampo in corso (Piano N° 25): fine della finestra entro cui il dispositivo della domanda
     * può ricollegarsi conservando l'episodio (0 = nessun lampo). Fase, notifica presentata e
     * scadenza originale restano; oltre la finestra lo scollegamento è vero e l'episodio si
     * chiude con ricontrollo. Un ricollegamento lampo allunga la fine fino a fine finestra di
     * tolleranza, così l'instradamento ha tempo di tornare su di lui.
     */
    private var askBlipUntilMs = 0L

    /**
     * Lampo del dispositivo della domanda (Piano N° 25), righe di `openConnectGrace` spostate
     * qui: la finestra del lampo si allunga fino a fine tolleranza (+1 s), così se
     * l'instradamento torna su di lui solo a fine finestra l'episodio è ancora conservato; se
     * resta altrove, alla scadenza si chiude.
     */
    fun onConnectGraceOpened(now: Long, graceMs: Long) {
        if (askBlipUntilMs > 0L && askEpisode.phase != AskPhase.NONE) {
            val until = now + graceMs + ASK_BLIP_ROUTING_MS
            if (until > askBlipUntilMs) {
                askBlipUntilMs = until
                scheduleAskBlipExpiry(now)
            }
        }
    }

    /**
     * Connessione vera di [key] ([AskOnConnectPolicy.onConnect]): sostituisce l'episodio
     * precedente solo se [key] è il dispositivo attivo, armandone uno nuovo con l'opt-in acceso
     * o chiudendo il precedente senza domanda. Se si collega mentre un altro dispositivo è
     * attivo l'episodio corrente resta intatto in ogni fase (ARMED, PRESENTED, DECLINED): con
     * l'opt-in acceso la domanda va in attesa ([askPendingKeys]) e si arma alla sua attivazione,
     * senza opt-in o disattivato si ignora. Lo stesso dispositivo che torna entro la finestra
     * del lampo ripristina l'episodio conservato com'era (fase, «Non ora», notifica e scadenza
     * originale): niente nuova domanda e niente log SHOWN duplicato. La domanda si presenta più
     * tardi, al primo controllo che avvierebbe la musica.
     */
    fun armAsk(key: DeviceKey?) {
        val eff = effectiveFor(key)
        when (
            AskOnConnectPolicy.onConnect(
                sameDevice = matchesAskDevice(key),
                newIsActive = key != null && matchesKey(key, activeKey),
                // Finestra del lampo già scaduta ma scadenza non ancora girata (telefono
                // addormentato): è una connessione nuova, non un ritorno lampo.
                blipPending = askBlipPending() && clock.elapsedRealtime() <= askBlipUntilMs,
                askEnabled = eff.askOnConnect,
                deviceEnabled = eff.enabled,
            )
        ) {
            AskConnect.KEEP -> if (sameAskDevice()) cancelAskBlipWait()
            AskConnect.DEFER -> key?.let(::addAskPending)
            AskConnect.IGNORE -> key?.let(::removeAskPending)
            AskConnect.ARM -> {
                key?.let(::removeAskPending)
                clearAskEpisode()
                askEpisode = AskOnConnectPolicy.arm(eff.askOnConnect, eff.enabled, ++askSeq)
                askKey = key
            }
            AskConnect.CLEAR -> {
                key?.let(::removeAskPending)
                clearAskEpisode()
            }
        }
    }

    /**
     * Il dispositivo attivo era in attesa di domanda (collegato mentre un altro era attivo):
     * episodio armato ora ([AskOnConnectPolicy.onActive]), con ricontrollo immediato così la
     * domanda si presenta al cancello invece di un avvio senza chiedere; dentro un controllo il
     * ricontrollo postato lo toglie il calcolo dell'inattività se la domanda è già presentata o
     * rifiutata. Con un altro episodio in corso (lampo del precedente) l'attesa resta e si
     * rivaluta a ogni [refreshOutput], anche alla chiusura di quello senza cambio di attivo.
     */
    fun activatePendingAsk() {
        val key = activeKey ?: return
        if (askPendingKeys.none { matchesKey(it, key) }) return
        val eff = effectiveFor(key)
        when (
            AskOnConnectPolicy.onActive(
                pending = true, askEpisode, sameAskDevice(), eff.askOnConnect, eff.enabled,
            )
        ) {
            AskActivation.ARM -> {
                removeAskPending(key)
                askEpisode = AskOnConnectPolicy.arm(eff.askOnConnect, eff.enabled, ++askSeq)
                askKey = key
                askDeclinedNoNotif = false
                if (host.serviceEnabled && !attemptInProgress) {
                    postCheck()
                }
            }
            AskActivation.DISCARD -> removeAskPending(key)
            AskActivation.WAIT, AskActivation.NONE -> Unit
        }
    }

    /** Attesa di domanda per [key]: una sola per dispositivo, le più vecchie escono oltre 20. */
    private fun addAskPending(key: DeviceKey) {
        removeAskPending(key)
        askPendingKeys.add(key)
        while (askPendingKeys.size > 20) askPendingKeys.remove(askPendingKeys.first())
    }

    private fun removeAskPending(key: DeviceKey) {
        askPendingKeys.removeAll { matchesKey(it, key) }
    }

    /** Episodio chiuso: domanda cancellata e attesa del lampo rimossa. Lo stato lo scrive chi chiama. */
    fun clearAskEpisode() {
        askEpisode = AskEpisode()
        askKey = null
        askDeclinedNoNotif = false
        askBlipUntilMs = 0L
        scheduler.cancel(ASK_BLIP_TOKEN)
        host.cancelAskNotification()
    }

    /** true se [key] è il dispositivo dell'episodio. */
    private fun matchesAskDevice(key: DeviceKey?): Boolean = matchesKey(askKey, key)

    /** true se il dispositivo dell'episodio è ancora quello attivo. */
    fun sameAskDevice(): Boolean = matchesAskDevice(activeKey)

    /** true se un lampo è in corso: episodio conservato in attesa del ricollegamento. */
    fun askBlipPending(): Boolean = askBlipUntilMs > 0L && askEpisode.phase != AskPhase.NONE

    /**
     * Dispositivo attivo cambiato, visto da [refreshOutput] ([beforeKey] prima del cambio):
     * sparito a un evento di uscita recente → episodio conservato in attesa del lampo
     * ([AskDetach.WAIT_BLIP], notifica e scadenza originale intatte, niente avvii altrove);
     * audio spostato su altoparlante o altro dispositivo già collegato senza evento recente →
     * episodio chiuso e ricontrollo immediato, così il cancello avvia come sempre
     * ([AskDetach.CLOSE], in attesa di risposta non ci sono controlli periodici). Se è tornato
     * lui l'attesa del lampo finisce e l'episodio riprende com'era.
     */
    fun onAskOutputChanged(beforeKey: DeviceKey?, now: Long) {
        if (askEpisode.phase == AskPhase.NONE) return
        when (
            AskOnConnectPolicy.detach(
                askEpisode, matchesAskDevice(beforeKey), sameAskDevice(), askBlipPending(),
                lastOutputEventAt, now,
            )
        ) {
            AskDetach.KEEP -> if (sameAskDevice()) cancelAskBlipWait()
            AskDetach.WAIT_BLIP -> beginAskBlipWait(now)
            AskDetach.CLOSE -> {
                clearAskEpisode()
                // Con un tentativo in corso decide lui (annullato o finito, poi controllo);
                // postare qui farebbe solo un controllo in più a vuoto.
                if (host.serviceEnabled && !attemptInProgress) {
                    postCheck()
                }
            }
        }
    }

    /**
     * Inizia (o conferma) l'attesa del lampo: fine finestra dall'evento di uscita, mai
     * accorciata né allungata dai ricontrolli successivi (la allunga solo la finestra di
     * tolleranza di un ricollegamento, in [onConnectGraceOpened]).
     */
    private fun beginAskBlipWait(now: Long) {
        val until = lastOutputEventAt + ConnectGrace.RECONNECT_BLIP_MS
        if (until > askBlipUntilMs) askBlipUntilMs = until
        scheduleAskBlipExpiry(now)
        updateWakeLock()
    }

    /** Scadenza del lampo programmata una volta sola; già scaduta la gestisce chi la chiama. */
    private fun scheduleAskBlipExpiry(now: Long) {
        scheduler.cancel(ASK_BLIP_TOKEN)
        val delay = askBlipUntilMs - now
        if (delay > 0L) scheduler.postDelayed(ASK_BLIP_TOKEN, delay) { onAskBlipExpired() }
    }

    /** Il dispositivo della domanda è tornato attivo: attesa del lampo finita, episodio com'era. */
    private fun cancelAskBlipWait() {
        if (askBlipUntilMs == 0L) return
        askBlipUntilMs = 0L
        scheduler.cancel(ASK_BLIP_TOKEN)
    }

    /**
     * Fine della finestra del lampo: se il dispositivo è tornato attivo l'episodio resta,
     * altrimenti lo scollegamento è vero: episodio chiuso (uscita da un «Non ora») e
     * ricontrollo immediato sull'uscita attuale. Il ritorno può essere silenzioso (nessun
     * evento): la rilettura qui sotto cancella l'attesa del lampo ([cancelAskBlipWait] in
     * [onAskOutputChanged]), ma durante il lampo i controlli periodici erano fermi, quindi
     * anche col dispositivo tornato serve un ricontrollo immediato come nel ramo di chiusura
     * ([AskOnConnectPolicy.recheckOnBlipReturn]): un ARMED altrimenti non verrebbe mai
     * presentato e PRESENTED/DECLINED resterebbero con stato e wake lock del lampo. Un solo
     * controllo e attesa già cancellata: niente loop.
     */
    private fun onAskBlipExpired() {
        if (destroyed || !askBlipPending()) return
        var now = clock.elapsedRealtime()
        if (now < askBlipUntilMs) {
            scheduleAskBlipExpiry(now)
            return
        }
        // L'instradamento può essere tornato su di lui senza eventi: si rilegge prima di chiudere.
        refreshOutput(now)
        now = clock.elapsedRealtime()
        if (!askBlipPending()) {
            // Episodio rimasto sul suo dispositivo: ritorno silenzioso, ricontrollo immediato
            // (presenta, stato d'attesa o «Non ora» secondo la fase) e wake lock coerente
            // (rilasciato in attesa di risposta o dopo un «Non ora», tenuto da armato).
            // Episodio chiuso o sostituito nella rilettura: ha già deciso lei, niente doppione.
            if (askEpisode.phase != AskPhase.NONE && sameAskDevice()) {
                if (AskOnConnectPolicy.recheckOnBlipReturn(
                        askEpisode, sameAskDevice(), host.serviceEnabled, attemptInProgress,
                    )
                ) {
                    postCheck()
                }
                updateWakeLock()
            }
            return
        }
        if (now < askBlipUntilMs) {
            scheduleAskBlipExpiry(now)
            return
        }
        clearAskEpisode()
        if (host.serviceEnabled && !attemptInProgress) {
            postCheck()
        }
        updateWakeLock()
    }

    /**
     * Ultimo cancello prima di [startPlayback], dopo tutti gli altri guard del controllo.
     * true se ha rimandato di poco perché la musica sta partendo da sola (STARTING): il
     * ricontrollo breve non va cancellato dal calcolo dell'inattività.
     */
    fun askGateThenStart(eff: EffectiveSettings, selectedApp: MusicApp): Boolean {
        // Ore di silenzio (Piano N° 16): la domanda non si presenta mai nella fascia;
        // l'episodio ARMED o DECLINED resta com'è e si rivaluta a fine fascia.
        if (isQuietNow()) {
            setStatus(quietStatus())
            return false
        }
        // Predefinita non risolvibile (Piano N° 42): niente domanda e
        // niente avvio a vuoto, stato chiaro e scelta invariata.
        if (DefaultMusicAppPolicy.isDefaultKey(eff.appKey)) {
            host.defaultMusicAppResolution().decision.fallback?.let { fallback ->
                setStatus(defaultMusicAppFallbackStatus(fallback))
                return false
            }
        }
        val phaseStopped = host.playbackPhase() == PlaybackPhase.STOPPED
        when (
            AskOnConnectPolicy.gate(
                askEpisode, sameAskDevice(), eff.askOnConnect, phaseStopped,
                blipPending = askBlipPending(),
            )
        ) {
            AskGate.START -> startPlayback()
            AskGate.CLEAR_START -> {
                // Dispositivo attivo diverso o opzione spenta nel frattempo: episodio chiuso,
                // si avvia come sempre.
                clearAskEpisode()
                startPlayback()
            }
            AskGate.PRESENT -> presentAsk(selectedApp)
            AskGate.WAIT -> setStatus(
                // Durante un lampo l'uscita attiva è quella di ripiego: stato d'attesa (o il
                // «Non ora» già dato), non «aspetto la tua risposta» sull'uscita sbagliata.
                if (askBlipPending() && !sameAskDevice()) {
                    if (askEpisode.phase == AskPhase.DECLINED) askDeclinedStatus()
                    else host.waitOutputStatus()
                } else {
                    askWaitingStatus(selectedApp)
                }
            )
            AskGate.SUPPRESSED -> {
                setStatus(askDeclinedStatus())
                updateWakeLock()
            }
            AskGate.DEFER -> {
                val pkg = packageFor(eff.appKey)
                setStatus(
                    if (pkg != null && host.isStartingFor(pkg)) {
                        host.startingWaitStatus(selectedApp.label)
                    } else {
                        host.startingWaitOtherStatus()
                    }
                )
                scheduleNext(ASK_DEFER_MS)
                return true
            }
        }
        return false
    }

    /**
     * Presenta la domanda, una volta sola per episodio. Presentazione impossibile (notifiche o
     * canale disattivati): fail-closed, episodio DECLINED come un «Non ora», stato e registro.
     * Costruzione e invio della notifica sono nell'host ([AskOnConnectHost.notifyAsk]).
     */
    private fun presentAsk(selectedApp: MusicApp) {
        if (!canPresentAsk()) {
            askEpisode = AskOnConnectPolicy.declined(askEpisode)
            askDeclinedNoNotif = true
            log(LogType.ASK, detail = "NONOTIF")
            flushLog()
            setStatus(askDeclinedStatus())
            updateWakeLock()
            return
        }
        val episodeId = askEpisode.episodeId
        askEpisode = AskOnConnectPolicy.presented(askEpisode)
        if (!host.notifyAsk(episodeId, selectedApp)) {
            // Permesso revocato tra il controllo e la presentazione: come notifiche disattivate.
            askEpisode = AskOnConnectPolicy.declined(askEpisode)
            askDeclinedNoNotif = true
            log(LogType.ASK, detail = "NONOTIF")
            flushLog()
            setStatus(askDeclinedStatus())
            updateWakeLock()
            return
        }
        log(LogType.ASK, detail = "SHOWN")
        flushLog()
        setStatus(askWaitingStatus(selectedApp))
        updateWakeLock()
    }

    /**
     * Risposta alla domanda: vecchia o non presentata si ignora (il controllo postato da
     * onStartCommand passa dal cancello e non avvia). «Avvia» chiude l'episodio: avvia il controllo postato, rivalutando i guard.
     */
    fun onAskAnswer(episodeId: Long, play: Boolean, opened: Boolean = false) {
        val answered = AskOnConnectPolicy.answer(askEpisode, episodeId, play)
        if (answered == null) {
            // «Non ora» (o swipe) arrivato senza episodio, es. processo morto mentre la domanda
            // era presentata: fail-closed, il rifiuto vale per il dispositivo attivo che chiede
            // conferma, altrimenti il controllo postato sotto avvierebbe la musica.
            val eff = effective()
            if (!play && askEpisode.phase == AskPhase.NONE && eff.askOnConnect && eff.enabled &&
                OutputPolicy.isExternal(outputKind)
            ) {
                askEpisode = AskEpisode(AskPhase.DECLINED, episodeId)
                askKey = activeKey
                askDeclinedNoNotif = false
                log(LogType.ASK, detail = "NO")
                flushLog()
                setStatus(askDeclinedStatus())
                updateWakeLock()
            }
            return
        }
        log(LogType.ASK, detail = if (play) "YES" else if (opened) "OPEN" else "NO")
        flushLog()
        if (play) {
            clearAskEpisode()
        } else {
            askEpisode = answered
            askDeclinedNoNotif = false
            host.cancelAskNotificationOnAnswer()
            setStatus(askDeclinedStatus())
            updateWakeLock()
        }
    }

    companion object {
        /** Segna la scadenza del lampo della domanda (Piano N° 25). */
        internal val ASK_BLIP_TOKEN = Any()

        /** Ricontrollo breve mentre la musica sta partendo da sola e la domanda aspetta (DEFER). */
        internal const val ASK_DEFER_MS = 2_000L

        /** Margine dopo la finestra di tolleranza perché l'instradamento torni sul dispositivo del lampo. */
        internal const val ASK_BLIP_ROUTING_MS = 1_000L
    }
}

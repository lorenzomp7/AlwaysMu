package com.alwaysmu.app

/** Fase dell'episodio «chiedi alla connessione» (Piano N° 25). */
enum class AskPhase { NONE, ARMED, PRESENTED, DECLINED }

/**
 * Episodio «chiedi alla connessione» (Piano N° 25), solo in memoria: [episodeId] distingue le
 * risposte vecchie da quella corrente, [presentedAtMs] è quando la notifica è stata presentata
 * (elapsedRealtime, 0 = mai). Quale dispositivo riguarda lo sa il servizio, non questa classe:
 * qui arriva solo se è ancora quello attivo.
 */
data class AskEpisode(
    val phase: AskPhase = AskPhase.NONE,
    val episodeId: Long = 0L,
    val presentedAtMs: Long = 0L,
)

/** Esito del cancello al momento in cui il controllo avvierebbe la musica. */
enum class AskGate { START, PRESENT, DEFER, WAIT, SUPPRESSED, CLEAR_START }

/**
 * Cosa fare a una connessione vera (Piano N° 25): [ARM] nuovo episodio che sostituisce il
 * precedente, [CLEAR] precedente chiuso senza armarne uno, [KEEP] episodio dello stesso
 * dispositivo conservato com'era (ritorno da un lampo), [DEFER] dispositivo collegato ma non
 * attivo con l'opt-in acceso: episodio corrente intatto e domanda in attesa che diventi attivo,
 * [IGNORE] dispositivo collegato ma non attivo senza opt-in (o disattivato): episodio corrente
 * intatto, nessuna attesa.
 */
enum class AskConnect { ARM, CLEAR, KEEP, DEFER, IGNORE }

/**
 * Cosa fare dell'attesa di un dispositivo collegato non attivo quando diventa attivo
 * ([AskConnect.DEFER]): [ARM] episodio armato ora, prima del primo avvio su di lui; [DISCARD]
 * attesa consumata senza domanda (opt-in spento o dispositivo disattivato nel frattempo, oppure
 * episodio già suo); [WAIT] un altro episodio è in corso (lampo del precedente): attesa
 * conservata finché quello si chiude; [NONE] nessuna attesa per il dispositivo attivo.
 */
enum class AskActivation { ARM, DISCARD, WAIT, NONE }

/**
 * Cosa fare dell'episodio quando il dispositivo attivo cambia (Piano N° 25): [KEEP] resta com'è
 * (è ancora lui, o non era lui nemmeno prima), [WAIT_BLIP] il dispositivo della domanda è sparito
 * a un evento di uscita (rimozione, noisy, uscita dalla modalità auto) e potrebbe ricollegarsi
 * entro [ConnectGrace.RECONNECT_BLIP_MS]: episodio conservato in attesa, [CLOSE] l'audio è stato
 * spostato su un'altra uscita già collegata senza un evento recente (cambio di instradamento):
 * episodio chiuso e ricontrollo immediato.
 */
enum class AskDetach { KEEP, WAIT_BLIP, CLOSE }

/**
 * «Chiedi alla connessione» per dispositivo (Piano N° 25, logica pura testata sulla JVM):
 * opt-in per dispositivo, spento di default, solo uscite esterne. Un episodio si arma solo a una
 * connessione vera del dispositivo attivo e sostituisce il precedente; un secondo dispositivo
 * che si collega mentre un altro è attivo non tocca mai l'episodio corrente (ARMED, PRESENTED o
 * DECLINED che sia): con l'opt-in acceso la sua domanda resta in attesa ([AskConnect.DEFER]) e
 * si arma quando diventa attivo, prima del primo avvio su di lui, anche se l'instradamento ci
 * arriva senza una nuova connessione; senza opt-in si ignora. La domanda si presenta al primo
 * controllo che altrimenti avvierebbe la musica. Senza risposta entro [TIMEOUT_MS] vale «Non
 * ora»: niente avvii finché il dispositivo resta collegato. Uno scollegamento breve (lampo,
 * entro [ConnectGrace.RECONNECT_BLIP_MS]) non chiude l'episodio: fase, scadenza originale e
 * notifica restano, e al ricollegamento dello stesso dispositivo tutto riprende com'era (anche
 * dopo un «Non ora»); oltre la finestra lo scollegamento è vero e l'episodio si chiude.
 * L'opt-in spento vince sempre: a connessione, all'attivazione dell'attesa e a episodio in corso.
 */
object AskOnConnectPolicy {
    const val TIMEOUT_MS = 120_000L

    /**
     * Pacchetto da aprire con «Apri app» (Piano N° 25): solo un nome di pacchetto valido,
     * altrimenti null (si chiude l'episodio come «Non ora» senza aprire nulla).
     */
    fun openPackage(raw: String?): String? = raw?.takeIf(MethodStatsCodec::isValidPackage)

    /** Episodio armato: solo con l'opt-in acceso e il dispositivo attivo (non disattivato). */
    fun arm(askEnabled: Boolean, deviceEnabled: Boolean, episodeId: Long): AskEpisode =
        if (askEnabled && deviceEnabled) AskEpisode(AskPhase.ARMED, episodeId) else AskEpisode()

    /**
     * Connessione vera di un dispositivo ([sameDevice]: è quello dell'episodio corrente;
     * [newIsActive]: è lui l'uscita attiva ora; [blipPending]: l'episodio corrente è conservato
     * in attesa di un ricollegamento lampo). Solo il dispositivo attivo sostituisce l'episodio
     * precedente: si arma con l'opt-in acceso, altrimenti il precedente si chiude e si avvia
     * come sempre sul nuovo attivo. Un dispositivo non attivo non tocca mai l'episodio corrente,
     * in qualunque fase e anche durante un lampo: con l'opt-in acceso la domanda si rimanda alla
     * sua attivazione ([AskConnect.DEFER]), senza si ignora. Lo stesso dispositivo che torna
     * entro il lampo ripristina l'episodio com'era (anche «Non ora»), salvo opt-in spento o
     * dispositivo disattivato nel frattempo: allora si chiude e si avvia come sempre.
     */
    fun onConnect(
        sameDevice: Boolean, newIsActive: Boolean, blipPending: Boolean,
        askEnabled: Boolean, deviceEnabled: Boolean,
    ): AskConnect = when {
        sameDevice && blipPending ->
            if (askEnabled && deviceEnabled) AskConnect.KEEP else AskConnect.CLEAR
        newIsActive -> if (askEnabled && deviceEnabled) AskConnect.ARM else AskConnect.CLEAR
        sameDevice -> AskConnect.KEEP
        askEnabled && deviceEnabled -> AskConnect.DEFER
        else -> AskConnect.IGNORE
    }

    /**
     * Il dispositivo attivo è in attesa di domanda ([pending], collegato mentre un altro era
     * attivo): si arma ora, prima del primo avvio su di lui, se l'opt-in è ancora acceso e il
     * dispositivo attivo; spento o disattivato nel frattempo l'attesa si consuma senza domanda.
     * Se un altro episodio è in corso (il precedente in attesa di lampo, o non ancora chiuso dal
     * cambio di instradamento) l'attesa resta: si rivaluta quando quello si chiude, anche senza
     * un nuovo cambio di dispositivo attivo. Episodio già suo: attesa consumata, decide lui.
     */
    fun onActive(
        pending: Boolean, episode: AskEpisode, sameDevice: Boolean,
        askEnabled: Boolean, deviceEnabled: Boolean,
    ): AskActivation = when {
        !pending -> AskActivation.NONE
        sameDevice -> AskActivation.DISCARD
        episode.phase != AskPhase.NONE -> AskActivation.WAIT
        askEnabled && deviceEnabled -> AskActivation.ARM
        else -> AskActivation.DISCARD
    }

    /**
     * Opt-in spento a episodio in corso sul dispositivo attivo: l'episodio si chiude subito
     * (notifica compresa), senza aspettare che il controllo arrivi al cancello; gli altri guard
     * (pausa, chiamata, rete) decidono poi l'avvio come sempre e i controlli periodici riprendono.
     * Durante un lampo il dispositivo non è attivo: non si tocca, decide il ritorno o la scadenza.
     */
    fun optInOffClears(episode: AskEpisode, sameDevice: Boolean, askEnabledNow: Boolean): Boolean =
        episode.phase != AskPhase.NONE && sameDevice && !askEnabledNow

    /**
     * Cancello nel ramo che avvierebbe la musica, dopo tutti gli altri guard. [sameDevice]: il
     * dispositivo dell'episodio è ancora quello attivo; [askEnabledNow]: l'opt-in è ancora acceso
     * per lui; [phaseStopped]: la riproduzione è ferma (STARTING rimanda, la musica che parte da
     * sola chiude l'episodio fuori da qui); [blipPending]: il dispositivo è sparito da poco e
     * potrebbe ricollegarsi entro la finestra del lampo, si aspetta senza avviare altrove.
     * Dispositivo diverso (fuori dal lampo) o opzione spenta chiudono l'episodio e si avvia come
     * sempre; una domanda presentata e scaduta sopprime l'avvio.
     */
    fun gate(
        episode: AskEpisode, sameDevice: Boolean, askEnabledNow: Boolean, phaseStopped: Boolean, nowMs: Long,
        blipPending: Boolean = false,
    ): AskGate = when {
        episode.phase == AskPhase.NONE -> AskGate.START
        // Lampo in corso: il dispositivo potrebbe tornare entro la finestra, non si avvia
        // sull'uscita di ripiego e non si chiude l'episodio (anche dopo un «Non ora»).
        blipPending && !sameDevice -> AskGate.WAIT
        !sameDevice || !askEnabledNow -> AskGate.CLEAR_START
        !phaseStopped -> AskGate.DEFER
        episode.phase == AskPhase.ARMED -> AskGate.PRESENT
        episode.phase == AskPhase.PRESENTED ->
            if (isExpired(episode, nowMs)) AskGate.SUPPRESSED else AskGate.WAIT
        else -> AskGate.SUPPRESSED
    }

    /** Notifica presentata: da ARMED a PRESENTED, con l'ora per la scadenza. Altre fasi invariate. */
    fun presented(episode: AskEpisode, nowMs: Long): AskEpisode =
        if (episode.phase == AskPhase.ARMED) episode.copy(phase = AskPhase.PRESENTED, presentedAtMs = nowMs)
        else episode

    /**
     * Risposta alla notifica: null se è di un episodio vecchio o non presentato (si ignora).
     * «Avvia» chiude l'episodio (il servizio ricontrolla e rivaluta i guard), «Non ora» lo
     * lascia DECLINED finché il dispositivo resta collegato.
     */
    fun answer(episode: AskEpisode, episodeId: Long, play: Boolean): AskEpisode? {
        if (episode.phase != AskPhase.PRESENTED || episode.episodeId != episodeId) return null
        return if (play) AskEpisode() else episode.copy(phase = AskPhase.DECLINED)
    }

    /** Presentazione impossibile (notifiche o canale disattivati): fail-closed, come «Non ora». */
    fun declined(episode: AskEpisode): AskEpisode =
        if (episode.phase == AskPhase.ARMED || episode.phase == AskPhase.PRESENTED) {
            episode.copy(phase = AskPhase.DECLINED)
        } else {
            episode
        }

    /** true se la domanda presentata è scaduta (timeout = «Non ora»). */
    fun isExpired(episode: AskEpisode, nowMs: Long): Boolean =
        episode.phase == AskPhase.PRESENTED && nowMs >= episode.presentedAtMs &&
            nowMs - episode.presentedAtMs >= TIMEOUT_MS

    /** Scadenza: PRESENTED → DECLINED; prima della scadenza o in altre fasi invariato. */
    fun expire(episode: AskEpisode, nowMs: Long): AskEpisode =
        if (isExpired(episode, nowMs)) episode.copy(phase = AskPhase.DECLINED) else episode

    /**
     * Il dispositivo attivo è cambiato ([wasAskDevice] prima, [isAskDevice] ora): se quello della
     * domanda è sparito a un evento di uscita recente ([lastOutputEventAtMs] entro la finestra
     * del lampo) l'episodio si conserva in attesa del ricollegamento ([AskDetach.WAIT_BLIP], la
     * scadenza della finestra la tiene il servizio e non si allunga a ogni ricontrollo); se
     * l'audio è stato spostato altrove senza un evento recente è un cambio di instradamento e
     * l'episodio si chiude subito ([AskDetach.CLOSE], e un'eventuale attesa del nuovo attivo si
     * arma subito dopo). Se è ancora lui, o non era lui nemmeno prima, resta com'è.
     */
    fun detach(
        episode: AskEpisode, wasAskDevice: Boolean, isAskDevice: Boolean, blipPending: Boolean,
        lastOutputEventAtMs: Long, nowMs: Long,
    ): AskDetach = when {
        episode.phase == AskPhase.NONE || isAskDevice -> AskDetach.KEEP
        blipPending -> AskDetach.WAIT_BLIP
        !wasAskDevice -> AskDetach.KEEP
        ConnectGrace.withinBlip(lastOutputEventAtMs, nowMs) -> AskDetach.WAIT_BLIP
        else -> AskDetach.CLOSE
    }

    /**
     * Scadenza del lampo con l'episodio rimasto sul suo dispositivo: il ritorno può essere stato
     * silenzioso (nessun evento, scoperto solo rileggendo l'uscita alla scadenza, che cancella
     * l'attesa del lampo). Durante il lampo i controlli periodici erano fermi ([askHold]), quindi
     * serve un ricontrollo immediato, in ogni fase: ARMED presenta la domanda, PRESENTED rimette
     * lo stato d'attesa, DECLINED quello del «Non ora» (e il controllo toglie di nuovo i periodici
     * se [askHold]). Nessun episodio o dispositivo diverso: ha già deciso la rilettura (chiusura
     * con ricontrollo suo) e un secondo controllo sarebbe a vuoto. Servizio fermo o tentativo in
     * corso: niente ricontrollo, decide chi ferma o il tentativo; il wake lock lo aggiorna comunque
     * il servizio. Un solo controllo postato e attesa del lampo già cancellata: niente loop.
     */
    fun recheckOnBlipReturn(
        episode: AskEpisode, sameDevice: Boolean, enabled: Boolean, attemptInProgress: Boolean,
    ): Boolean =
        episode.phase != AskPhase.NONE && sameDevice && enabled && !attemptInProgress

    /**
     * In attesa di risposta, dopo un «Non ora» o durante un lampo: niente controlli periodici, lo
     * risvegliano la risposta, il ricollegamento, la fine della finestra del lampo o la scadenza
     * della domanda. ARMED senza lampo segue la cadenza normale. Il wake lock durante il lampo
     * lo decide il servizio (finestra breve: CPU sveglia perché la scadenza scatti puntuale).
     */
    fun askHold(episode: AskEpisode, blipPending: Boolean = false): Boolean =
        episode.phase == AskPhase.PRESENTED || episode.phase == AskPhase.DECLINED ||
            (blipPending && episode.phase != AskPhase.NONE)
}

package com.alwaysmu.app

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.DialogInterface
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.content.pm.ShortcutManager
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import android.text.Editable
import android.text.TextWatcher
import android.text.format.DateFormat
import android.util.TypedValue
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.TimePicker
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import androidx.appcompat.app.AlertDialog
import androidx.core.app.NotificationManagerCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.google.android.material.textfield.MaterialAutoCompleteTextView
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import java.time.ZoneId

class MainActivity : AppCompatActivity() {

    private lateinit var prefs: Prefs
    private lateinit var music: MusicController

    private lateinit var appMenu: MaterialAutoCompleteTextView
    private lateinit var appMenuNote: TextView
    private lateinit var playPauseFallback: CheckBox
    private lateinit var playFromSearch: CheckBox
    private lateinit var notificationPlay: CheckBox
    private lateinit var offlineContent: CheckBox
    private lateinit var browserUrlLayout: TextInputLayout
    private lateinit var browserUrlInput: TextInputEditText
    private lateinit var browserUrlSave: Button
    private lateinit var browserUrlDelete: Button
    private lateinit var browserUrlStatus: TextView

    /**
     * Pagina scelta (Piano N° 33) mostrata in «App musicale»: chiave app
     * caricata, pagina salvata per quella chiave ed etichetta per testi e
     * TalkBack. Il testo non salvato resta solo nel campo (e a rotazione
     * nel bundle, solo per la stessa chiave): mai una bozza nelle
     * preferenze. Dialogo di conferma aperto: se l'app cambia, abortisce.
     */
    private var browserUrlKey: String? = null
    private var browserUrlSaved: String? = null
    private var browserUrlLabel: String = ""
    private var browserUrlLoaded = false
    private var browserUrlDialog: AlertDialog? = null
    private var pendingBrowserUrlDraftKey: String? = null
    private var pendingBrowserUrlDraftText: String? = null
    private lateinit var volumeLabel: TextView
    private lateinit var volumeBar: SeekBar
    private lateinit var enforceVolume: CheckBox
    private lateinit var keepAwake: CheckBox
    private lateinit var toggleButton: Button
    private lateinit var statusText: TextView
    private lateinit var statusRow: View
    /** Riga ultimo/prossimo controllo e spunta di successo (Piano N° 55 e 67, [StatusPanel]). */
    private lateinit var statusPanel: StatusPanel
    private lateinit var methodSummary: TextView
    private lateinit var permProgress: TextView
    private lateinit var startOutputGroup: RadioGroup
    private lateinit var companionUnavailable: TextView
    private lateinit var companionControls: View
    private lateinit var companionStatus: TextView
    private lateinit var companionWake: CheckBox
    private lateinit var companionAssociate: Button
    private lateinit var companionRemove: Button
    private lateinit var quietHoursCheck: CheckBox
    private lateinit var quietHoursSummary: TextView
    private var updatingCompanionControls = false

    /**
     * Azioni rinviate in attesa (Piano N° 60): la schermata mostra già lo stato finale
     * (riepilogo dei metodi e registro vuoti, nessuna associazione) finché la snackbar non si
     * chiude; con «Annulla» torna tutto come prima.
     */
    private var diagResetPending = false
    private var companionRemovePending = false
    private var restoredCompanionObservation = false

    /**
     * Aggiornamento ritardato del testo di stato (Piano N° 62) dopo un cambio che porta con
     * sé un dettaglio ancora vecchio (cambio di `enabled`, stato live azzerato): annullato se
     * entro [StatusAnnounce.ENABLED_ANNOUNCE_DELAY_MS] arriva lo stato nuovo. Così la regione
     * live di statusText annuncia una volta sola, col dettaglio nuovo.
     */
    private var pendingStatusRefresh: Runnable? = null

    /** true tra [onResume] e [onPause]: la spunta e il ticker solo in primo piano. */
    private var foreground = false

    /**
     * Prima configurazione (Piano N° 57, [FirstRunPolicy]): visibilità decisa
     * dallo snapshot in [onCreate] prima di qualsiasi scrittura delle
     * preferenze; passo corrente ripristinato da `savedInstanceState`.
     */
    private var firstRunVisible = false
    private var firstRunStep = FirstRunStep.APP
    private lateinit var firstRunCard: View
    private lateinit var firstRunProgress: TextView
    private lateinit var firstRunStepTitle: TextView
    private lateinit var firstRunBody: TextView
    private lateinit var firstRunDetail: TextView
    private lateinit var firstRunNote: TextView
    private lateinit var firstRunPrimary: Button
    private lateinit var firstRunSecondary: Button
    private lateinit var firstRunBack: Button
    private lateinit var firstRunSkip: Button

    /**
     * Sezioni collassabili (Piano N° 59, [SectionCollapsePolicy]): viste di
     * toggle e contenuto per sezione e insieme delle sezioni ora espanse
     * (salvato in `savedInstanceState` con gli id stabili). Lo stato nelle
     * preferenze si scrive solo al tocco dell'utente sul toggle.
     */
    private class SectionViews(val toggle: Button, val content: View, val titleRes: Int)

    /** Sezione «Intervallo» (Piano N° 58, [IntervalSection]). */
    private lateinit var interval: IntervalSection

    /**
     * Avvisi brevi (Piano N° 60): snackbar ancorate sopra la barra fissa, una alla volta,
     * chiuse in [onPause]; al posto dei Toast.
     */
    private lateinit var notices: UiNotices

    /** Pannelli aperti (scelta app, Piano N° 63): chiusi in [onDestroy]. */
    private val openDialogs = mutableListOf<DialogInterface>()

    /** Serie di fallimenti d'avvio vista dall'interfaccia (base letta in onResume, Piano N° 60). */
    private var failureSeries = FailureSeries(0L, 0L)

    /** Quando salvare il volume dello slider: tocco, tastiera e TalkBack (Piano N° 62). */
    private val volumeCommit = VolumeSliderCommit()

    /** Salvataggio del gesto da tastiera o TalkBack, [VolumeSliderCommit.STEP_COMMIT_DELAY_MS] dopo l'ultimo passo. */
    private val volumeFlush = Runnable { volumeCommit.flush()?.let { commitVolume(it, delayed = true) } }

    /** Fallimento d'avvio dal servizio (chiamato sul suo thread): «%1$s non risponde · Riprova». */
    private val attemptNoticeListener: () -> Unit = {
        // In coda, come l'ascoltatore di CheckSchedule in StatusPanel: niente eccezioni dell'interfaccia nel servizio.
        statusText.post { onAttemptNotice() }
    }

    private var sectionViews: Map<CollapsibleSection, SectionViews> = emptyMap()
    private val expandedSections = mutableSetOf<CollapsibleSection>()

    /** Viste di una riga di «Per funzionare bene» (item_permission.xml). */
    private class PermRowViews(
        val icon: ImageView,
        val group: View,
        val grant: Button,
        val restricted: View,
        val restrictedButton: View,
    )

    private var permViews: Map<PermKind, PermRowViews> = emptyMap()

    /** Live region del contatore attivata dopo il primo aggiornamento: niente annuncio a ogni apertura. */
    private var permLiveRegionOn = false

    /** Ora (elapsedRealtime) della richiesta delle notifiche partita da «Concedi»; 0 = da «Avvia» o nessuna. */
    private var notifRequestFromGrantAt = 0L

    private val requestNotifications =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            val launchedAt = notifRequestFromGrantAt
            notifRequestFromGrantAt = 0L
            val rationale = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS)
            // Rifiutate per sempre: Android chiude la richiesta senza mostrarla → impostazioni delle notifiche.
            val next = PermissionRows.afterNotificationResult(
                granted, rationale, SystemClock.elapsedRealtime() - launchedAt, fromGrant = launchedAt > 0L
            )
            if (next == NotifGrant.OPEN_SETTINGS) openNotificationSettings()
            refreshPermissions()
        }

    private val companionPicker =
        registerForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU && result.resultCode == Activity.RESULT_OK) {
                val count = companionAssociationCount() ?: return@registerForActivityResult
                if (count > 0) onCompanionAssociationAdded() else showCompanionError()
            } else {
                refreshCompanionWake()
            }
        }

    private val prefListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        // Stato per TalkBack (Piano N° 62): lo annuncia la regione live «polite» di
        // statusText, una volta sola per cambio. Lo stato nuovo (KEY_STATUS) si mostra
        // subito; a un cambio di KEY_ENABLED il dettaglio è ancora quello vecchio e di norma
        // lo stato nuovo arriva subito dopo, quindi il testo si aggiorna dopo una breve attesa
        // (annullata dallo stato nuovo). Pulsante Avvia/Ferma e stateDescription subito.
        when (key) {
            Prefs.KEY_STATUS -> runOnUiThread { refreshStatus() }
            Prefs.KEY_ENABLED -> runOnUiThread {
                refreshControls()
                scheduleStatusRefresh()
                // Ultimo/prossimo controllo (Piano N° 55): riga e ticker seguono Avvia/Ferma.
                statusPanel.updateCheckTimesTicker()
                // Carta della prima configurazione (Piano N° 57): all'ultimo passo
                // il primario diventa «Fatto» se il controllo è già attivo (es.
                // avviato dalla barra in basso mentre la carta è visibile), senza riscrollare.
                renderFirstRun()
            }
            Prefs.KEY_METHOD_STATS -> runOnUiThread { refreshMethodSummary() }
        }
    }

    /**
     * Stato live in memoria (fix QA Piano N° 41 e N° 27): il servizio lo pubblica prima di
     * scrivere il generico in `KEY_STATUS`. Con un live nuovo presente si mostra subito (la
     * regione live lo annuncia e il refresh da `KEY_STATUS` dopo trova lo stesso testo, che
     * non cambia e non si riannuncia). A live azzerato (transizione live→generico, «Ferma»,
     * clear del servizio) il generico a video è ancora quello vecchio: aggiornamento ritardato
     * ([scheduleStatusRefresh]), annullato dal generico fresco di `KEY_STATUS`.
     */
    private val liveStatusListener: () -> Unit = {
        runOnUiThread {
            if (StatusAnnounce.shouldAnnounceLiveChange(LiveStatus.current())) {
                refreshStatus()
            } else {
                scheduleStatusRefresh()
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
        // Prima configurazione (Piano N° 57): snapshot della decisione subito,
        // prima di setContentView e dei setup,
        // che scrivono preferenze (perm_asked, companion) e farebbero
        // sembrare «vecchia» anche una prima installazione. Chi la vede per la
        // prima volta la segna in corso (false); l'utente di una versione
        // precedente con preferenze salvate la segna completata in silenzio.
        val setupDone = prefs.firstRunSetupDone
        val firstRunDecision = FirstRunPolicy.decide(setupDone, prefs.hasAnySavedPreference())
        firstRunVisible = firstRunDecision == FirstRunDecision.SHOW
        when (firstRunDecision) {
            FirstRunDecision.SHOW -> if (setupDone == null) prefs.firstRunSetupDone = false
            FirstRunDecision.HIDE_LEGACY_MARK_DONE -> prefs.firstRunSetupDone = true
            FirstRunDecision.HIDE_DONE -> Unit
        }
        firstRunStep = FirstRunPolicy.restore(savedInstanceState?.getString(KEY_FIRST_RUN_STEP))
        setContentView(R.layout.activity_main)
        notices = UiNotices(findViewById(R.id.root), R.id.bottomBar)
        music = MusicController(this)

        appMenu = findViewById(R.id.appMenu)
        appMenuNote = findViewById(R.id.appMenuNote)
        // Suggerimento «Device Broadcast Status» (Piano N° 27): solo standard, la completa
        // legge già le sessioni e non registra il ricevitore del broadcast Spotify.
        findViewById<TextView>(R.id.spotifyBroadcastNote).visibility =
            if (BuildConfig.HAS_MEDIA_LISTENER) View.GONE else View.VISIBLE
        playPauseFallback = findViewById(R.id.playPauseFallback)
        playFromSearch = findViewById(R.id.playFromSearch)
        notificationPlay = findViewById(R.id.notificationPlay)
        offlineContent = findViewById(R.id.offlineContent)
        // Play dalla notifica (Piano N° 12): solo versione completa, nascosto nella standard.
        notificationPlay.visibility = if (BuildConfig.HAS_MEDIA_LISTENER) View.VISIBLE else View.GONE
        findViewById<View>(R.id.notificationPlayNote).visibility = notificationPlay.visibility
        // Pagina scelta da aprire al posto dell'app (Piano N° 33): campo,
        // salvataggio esplicito con conferma e cancellazione immediata.
        browserUrlLayout = findViewById(R.id.browserUrlLayout)
        browserUrlInput = findViewById(R.id.browserUrlInput)
        browserUrlSave = findViewById(R.id.browserUrlSave)
        browserUrlDelete = findViewById(R.id.browserUrlDelete)
        browserUrlStatus = findViewById(R.id.browserUrlStatus)
        pendingBrowserUrlDraftKey = savedInstanceState?.getString(KEY_BROWSER_URL_DRAFT_KEY)
        pendingBrowserUrlDraftText = savedInstanceState?.getString(KEY_BROWSER_URL_DRAFT_TEXT)
        setupBrowserUrl()
        // «Prova questa app» (Piano N° 21, Fase A): apre il controllo di
        // compatibilità in sola lettura sull'app selezionata (bersaglio
        // congelato all'apertura, predefinita risolta fresca lì).
        findViewById<Button>(R.id.compatTryButton).setOnClickListener {
            startActivity(Intent(this, CompatibilityActivity::class.java))
        }
        applyInsets()
        volumeLabel = findViewById(R.id.volumeLabel)
        volumeBar = findViewById(R.id.volumeBar)
        enforceVolume = findViewById(R.id.enforceVolume)
        keepAwake = findViewById(R.id.keepAwake)
        toggleButton = findViewById(R.id.toggleButton)
        statusText = findViewById(R.id.statusText)
        statusRow = findViewById(R.id.statusRow)
        // Icona e testo di stato: per TalkBack un elemento solo, descritto col testo (Piano N° 62).
        ViewCompat.setScreenReaderFocusable(statusRow, true)
        statusPanel = StatusPanel(this, prefs) { foreground }
        methodSummary = findViewById(R.id.methodSummary)

        setupHeadings()
        setupCollapsibleSections(savedInstanceState)
        setupFirstRun()
        setupAppChoice()
        setupVolume()

        interval = IntervalSection(this, prefs) { restartIfRunning() }
        interval.setup(savedInstanceState)
        setupStartOutput()
        setupAutoPause()
        setupGrace()

        findViewById<CheckBox>(R.id.openAppFirst).apply {
            isChecked = prefs.openAppFirst
            setOnCheckedChangeListener { _, checked -> prefs.openAppFirst = checked }
        }

        findViewById<CheckBox>(R.id.gradualVolume).apply {
            isChecked = prefs.gradualVolumeEnabled
            setOnCheckedChangeListener { _, checked -> prefs.gradualVolumeEnabled = checked }
        }

        // Ritorno alla Home (Piano N° 40): opt-in globale, letto fresco dal
        // servizio a ogni armamento e fuoco; nessun riavvio serve.
        findViewById<CheckBox>(R.id.homeReturn).apply {
            isChecked = prefs.homeReturnEnabled
            setOnCheckedChangeListener { _, checked -> prefs.homeReturnEnabled = checked }
        }

        setupQuietHours()

        keepAwake.isChecked = prefs.keepAwake
        keepAwake.setOnCheckedChangeListener { _, checked -> prefs.keepAwake = checked }

        toggleButton.setOnClickListener {
            // Conferma al tocco (Piano N° 67): impostazioni aptiche di sistema rispettate.
            toggleButton.performHapticFeedback(
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    HapticFeedbackConstants.CONFIRM
                } else {
                    HapticFeedbackConstants.VIRTUAL_KEY
                },
            )
            if (prefs.enabled) {
                // «Ferma» toglie la pausa: la si fotografa prima, per «Annulla».
                val snooze = SnoozeSnapshot(
                    prefs.snoozeUntil, prefs.snoozeUntilReconnect, prefs.snoozeIsAuto, prefs.snoozeBoot,
                )
                MusicWatchdogService.stop(this)
                // «Controllo fermato · Annulla» (Piano N° 60): rimette la pausa di prima se
                // vale ancora (SnoozePolicy.restoreAfterUndo) e riavvia, senza chiedere permessi.
                SnackbarPolicy.decide(SnackbarCase.SERVICE_STOP, changed = true)?.let { plan ->
                    showActionSnackbar(plan, R.string.snackbar_service_stopped) {
                        if (!prefs.enabled) {
                            SnoozePolicy.restoreAfterUndo(
                                snooze, SystemClock.elapsedRealtime(), bootCount(),
                            )?.let { restored ->
                                if (restored.untilReconnect) {
                                    prefs.setReconnectSnooze(restored.boot)
                                } else {
                                    prefs.setTimedSnooze(restored.untilElapsedMs, restored.isAuto, restored.boot)
                                }
                            }
                            MusicWatchdogService.start(this)
                        }
                    }
                }
            } else {
                startServiceFromUi()
            }
            // Il tocco non annuncia nulla da sé (Piano N° 62): il pulsante si aggiorna qui e il
            // cambio di stato lo annuncia la regione live di statusText, una volta sola.
            refreshControls()
        }
        // «Controlla ora» non riaccende un servizio fermo: disattivato a controllo fermo
        // (refreshStatus) e, per sicurezza, controllo immediato solo se attivo.
        findViewById<Button>(R.id.checkNowButton).setOnClickListener { restartIfRunning() }

        setupDevices()
        setupCompanionWake()
        setupPermissionRows()
        setupDiagnostics()
        // Le notifiche non si chiedono più all'apertura (Piano N° 56): da «Concedi» o da «Avvia».

        // Solo alla prima creazione, non a una ricreazione (rotazione).
        if (savedInstanceState == null) {
            // Rete di sicurezza se il broadcast di aggiornamento si è perso (Piano N° 64):
            // ritiro idempotente delle vecchie scorciatoie dinamiche, come in BootReceiver.
            LegacyShortcuts.retire(this)
            // Scorciatoie statiche del launcher (Piano N° 64): né da un'apertura dai recenti.
            handleShortcut(intent)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleShortcut(intent)
    }

    /**
     * Azione di una scorciatoia statica (Piano N° 64, `res/xml/shortcuts.xml`), decisa da
     * [ShortcutPolicy]: con la prima configurazione non finita nessuna fa nulla; poi «Controlla
     * ora» controlla subito (a servizio fermo avvia come il pulsante Avvia, con la richiesta del
     * permesso delle notifiche), «Pausa 1 ora» la pausa temporanea di 1 ora solo a servizio
     * attivo (da fermo non fa nulla), «Ferma» ferma il controllo. Gli effetti sono quelli dei
     * comandi esistenti, guardie del servizio comprese; un avvio negato non fa cadere l'app.
     * L'azione si consuma subito, così non si ripete; un'apertura dai recenti la ignora.
     */
    private fun handleShortcut(intent: Intent?) {
        if (intent == null || intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) return
        val decision = ShortcutPolicy.decide(
            intent.action, prefs.enabled, setupDone = prefs.firstRunSetupDone == true,
        )
        if (decision == ShortcutDecision.Reject) return
        intent.action = Intent.ACTION_MAIN
        if (decision !is ShortcutDecision.Execute) return
        try {
            when (decision.effect) {
                ShortcutEffect.CHECK_NOW ->
                    MusicWatchdogService.start(this, MusicWatchdogService.ACTION_CHECK_NOW)
                // A servizio fermo come il pulsante Avvia: chiede il permesso delle notifiche.
                ShortcutEffect.START_SERVICE -> startServiceFromUi()
                ShortcutEffect.SNOOZE_60 ->
                    MusicWatchdogService.start(this, MusicWatchdogService.ACTION_SNOOZE_60)
                ShortcutEffect.STOP_SERVICE -> MusicWatchdogService.stop(this)
            }
        } catch (_: IllegalStateException) {
            // Avvio in primo piano negato (anche ForegroundServiceStartNotAllowedException, che
            // ne è una sottoclasse): l'app è aperta e lo stato a video resta quello vero.
        }
        try {
            getSystemService(ShortcutManager::class.java)?.reportShortcutUsed(decision.action.id)
        } catch (_: Exception) {
            // Solo per l'ordine delle scorciatoie nel launcher: niente da fare.
        }
        refreshStatus()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        // Passo della prima configurazione (Piano N° 57): nome dell'enum, così
        // rotazione e ricreazione riprendono dallo stesso passo.
        if (firstRunVisible) outState.putString(KEY_FIRST_RUN_STEP, firstRunStep.name)
        // «Personalizza» scelta (Piano N° 58): a rotazione il contatore resta aperto.
        interval.onSaveInstanceState(outState)
        // Sezioni espanse (Piano N° 59): id stabili, ripristino con
        // precedenza su stato salvato e configurazione attiva.
        outState.putStringArray(
            KEY_EXPANDED_SECTIONS,
            expandedSections.map { it.id }.toTypedArray(),
        )
        // Testo pagina non salvato (Piano N° 33): solo nel bundle e solo
        // per la stessa chiave app, mai una bozza nelle preferenze.
        if (browserUrlLoaded && browserUrlKey != null) {
            outState.putString(KEY_BROWSER_URL_DRAFT_KEY, browserUrlKey)
            outState.putString(
                KEY_BROWSER_URL_DRAFT_TEXT, browserUrlInput.text?.toString().orEmpty(),
            )
        }
    }

    override fun onResume() {
        super.onResume()
        foreground = true
        // Baseline del feedback di successo (Piano N° 67) prima del listener:
        // i successi arrivati in secondo piano non si rigiocano alla riapertura.
        prefs.sp.registerOnSharedPreferenceChangeListener(prefListener)
        prefs.diag.registerOnSharedPreferenceChangeListener(prefListener)
        LiveStatus.addListener(liveStatusListener)
        statusPanel.onResume()
        // Fallimenti d'avvio (Piano N° 60): base prima del listener, così quelli avvenuti in
        // secondo piano non compaiono alla riapertura.
        failureSeries = FailureSeries(AttemptNotice.failure.seq, AttemptNotice.successSeq)
        AttemptNotice.addListener(attemptNoticeListener)
        refreshAppList()
        // «Avvia la musica su» cambia anche dall'interruttore dell'altoparlante in «Dispositivi».
        refreshStartOutput()
        refreshQuietHours()
        refreshCompanionWake()
        restoreCompanionObservation()
        refreshPermissions()
        // Carta della prima configurazione (Piano N° 57): dettaglio aggiornato
        // al ritorno dalle impostazioni dei permessi o da «Dispositivi», senza
        // riscrollare (renderFirstRun non sposta mai lo scroll).
        renderFirstRun()
        // All'apertura niente annuncio: lo stato si legge navigando (Piano N° 62).
        refreshStatus()
        // Errore di un'azione rinviata compiuta uscendo dalla schermata: si mostra ora.
        deferredError?.let {
            deferredError = null
            notices.showInfo(it)
        }
        refreshMethodSummary()
    }

    override fun onDestroy() {
        // Pannello di scelta app (Piano N° 63): niente finestra appesa all'attività chiusa;
        // un caricamento ancora in corso non lo riapre (controlla isShowing).
        openDialogs.toList().forEach { it.dismiss() }
        openDialogs.clear()
        super.onDestroy()
    }

    override fun onPause() {
        // Prima delle snackbar: un errore dell'azione rinviata compiuta qui va tenuto per la
        // riapertura ([reportError]), non mostrato su una schermata che se ne va.
        foreground = false
        // Volume da tastiera o TalkBack ancora in attesa (Piano N° 62): si salva ora, col riavvio
        // del controllo, senza snackbar (la schermata se ne va). Non si perde.
        volumeBar.removeCallbacks(volumeFlush)
        volumeCommit.flush()?.let { commitVolume(it, showUndo = false) }
        // Trascinamento rimasto aperto (start senza stop): si chiude qui, o la tastiera non salverebbe più.
        if (volumeCommit.touchInProgress) {
            commitVolume(volumeCommit.onStopTouch(volumeBar.progress, prefs.volumePercent), showUndo = false)
        }
        // Snackbar (Piano N° 60): fuori dalla schermata non resta appesa; l'azione rinviata
        // si compie ora. Un errore ancora in attesa di mostrarsi passa alla riapertura.
        notices.onPause()?.let { deferredError = it }
        AttemptNotice.removeListener(attemptNoticeListener)
        prefs.sp.unregisterOnSharedPreferenceChangeListener(prefListener)
        prefs.diag.unregisterOnSharedPreferenceChangeListener(prefListener)
        LiveStatus.removeListener(liveStatusListener)
        statusPanel.onPause()
        // Schermata non più in primo piano: niente aggiornamento ritardato (Piano N° 62).
        cancelPendingStatusRefresh()
        super.onPause()
    }

    /**
     * Titolo e titoli di sezione come intestazioni TalkBack (Piano N° 62): si navigano
     * con il controllo «Intestazioni». Assorbe «Dispositivi» e «Per funzionare bene».
     */
    private fun setupHeadings() {
        for (id in listOf(
            R.id.mainTitle, R.id.firstRunTitle, R.id.sectionApp, R.id.sectionVolume,
            R.id.devicesSectionTitle, R.id.sectionCompanion, R.id.permSectionTitle,
            R.id.sectionService, R.id.sectionServiceAdvanced, R.id.sectionDiag,
        )) {
            ViewCompat.setAccessibilityHeading(findViewById(id), true)
        }
    }

    // ---------- Sezioni collassabili (Piano N° 59) ----------

    /**
     * Tre gruppi collassabili indipendenti (niente fisarmonica, niente
     * animazione: solo GONE/VISIBLE): opzioni avanzate dentro «Servizio»,
     * risveglio con dispositivo associato e diagnostica. Header, prima
     * configurazione, introduzione, «App musicale», «Volume»,
     * «Dispositivi», «Per funzionare bene», intervallo completo e
     * «Controlla ora» restano sempre visibili.
     *
     * Stato iniziale da [SectionCollapsePolicy.resolve]: ripristinato da
     * [savedInstanceState] (id espansi, sconosciuti ignorati) > salvato
     * nelle preferenze > configurazione attiva > collassato. Qui non si
     * scrive nessuna preferenza: lo stato salvato si scrive solo al tocco
     * dell'utente sul toggle, altrimenti una prima installazione
     * sembrerebbe «vecchia» allo snapshot della prima configurazione
     * (Piano N° 57).
     */
    private fun setupCollapsibleSections(savedInstanceState: Bundle?) {
        sectionViews = mapOf(
            CollapsibleSection.SERVICE_ADVANCED to SectionViews(
                findViewById(R.id.sectionServiceAdvanced),
                findViewById(R.id.serviceAdvancedContent),
                R.string.section_service_advanced,
            ),
            CollapsibleSection.COMPANION to SectionViews(
                findViewById(R.id.sectionCompanion),
                findViewById(R.id.companionContent),
                R.string.section_companion_wake,
            ),
            CollapsibleSection.DIAGNOSTICS to SectionViews(
                findViewById(R.id.sectionDiag),
                findViewById(R.id.diagContent),
                R.string.section_diag,
            ),
        )
        // Chiave assente nel bundle = nessuno stato ripristinato (null);
        // chiave presente, anche vuota = stato ripristinato che vince.
        val restoredIds = if (savedInstanceState?.containsKey(KEY_EXPANDED_SECTIONS) == true) {
            SectionCollapsePolicy.parseExpandedIds(
                savedInstanceState.getStringArray(KEY_EXPANDED_SECTIONS)?.toList()
            )
        } else {
            null
        }
        for (section in CollapsibleSection.entries) {
            val expanded = SectionCollapsePolicy.resolve(
                section = section,
                restored = restoredIds?.let { section in it },
                saved = prefs.sectionExpanded(section),
                hasActiveConfig = hasActiveSectionConfig(section),
            )
            applySectionExpanded(section, expanded)
            sectionViews.getValue(section).toggle.setOnClickListener { toggle ->
                val nowExpanded = SectionCollapsePolicy.toggle(section in expandedSections)
                setSectionExpanded(section, nowExpanded, persist = true)
                // TalkBack: lo stato nuovo si annuncia al tocco, la
                // descrizione del toggle lo porta già per la navigazione.
                toggle.announceForAccessibility(toggle.contentDescription)
            }
        }
    }

    /**
     * Configurazione attiva dentro una sezione: espande di default solo
     * senza stato salvato. Avanzate del servizio: apri prima,
     * ritorno alla Home, ore di silenzio o uscita diversa da
     * solo esterni.
     * Companion: risveglio attivo. Diagnostica: mai attiva.
     */
    private fun hasActiveSectionConfig(section: CollapsibleSection): Boolean = when (section) {
        CollapsibleSection.SERVICE_ADVANCED ->
            prefs.openAppFirst ||
                prefs.homeReturnEnabled ||
                prefs.quietSchedule.enabled || prefs.startOutput != OutputSetting.EXTERNAL_ONLY
        CollapsibleSection.COMPANION -> prefs.companionWakeEnabled
        CollapsibleSection.DIAGNOSTICS -> false
    }

    /**
     * Espansione forzata di navigazione (es. dalla prima configurazione):
     * con `persist = false` non scrive nelle preferenze, così alla prossima
     * apertura vale di nuovo lo stato salvato o la configurazione attiva.
     */
    private fun expandSection(section: CollapsibleSection, persist: Boolean) {
        setSectionExpanded(section, expanded = true, persist = persist)
    }

    /**
     * Applica lo stato espanso e, solo con [persist] (tocco dell'utente
     * sul toggle), lo salva nelle preferenze. Setup, init ed espansione di
     * navigazione passano `persist = false` e non scrivono mai.
     */
    private fun setSectionExpanded(section: CollapsibleSection, expanded: Boolean, persist: Boolean) {
        applySectionExpanded(section, expanded)
        if (persist) prefs.setSectionExpanded(section, expanded)
    }

    /**
     * GONE/VISIBLE senza animazione, chevron e descrizione TalkBack
     * «titolo, sezione espansa/compressa» aggiornati. Al collasso, se il
     * focus è dentro il contenuto, si sposta sul toggle prima del GONE,
     * così non si perde.
     */
    private fun applySectionExpanded(section: CollapsibleSection, expanded: Boolean) {
        val views = sectionViews.getValue(section)
        if (expanded) expandedSections.add(section) else expandedSections.remove(section)
        if (!expanded) {
            var focused: View? = currentFocus
            while (focused != null) {
                if (focused == views.content) {
                    views.toggle.requestFocus()
                    break
                }
                focused = focused.parent as? View
            }
        }
        views.content.visibility = if (expanded) View.VISIBLE else View.GONE
        views.toggle.setCompoundDrawablesRelativeWithIntrinsicBounds(
            0, 0,
            if (expanded) R.drawable.ic_expand_less else R.drawable.ic_expand_more,
            0,
        )
        // Tinta del chevron come nel layout (?attr/colorOnSurface),
        // riapplicata dopo il cambio di drawable.
        val tint = TypedValue()
        if (theme.resolveAttribute(com.google.android.material.R.attr.colorOnSurface, tint, true)) {
            views.toggle.compoundDrawableTintList = ColorStateList.valueOf(tint.data)
        }
        views.toggle.contentDescription = getString(
            if (expanded) R.string.section_expanded_cd else R.string.section_collapsed_cd,
            getString(views.titleRes),
        )
    }

    // ---------- Prima configurazione (Piano N° 57) ----------

    /**
     * Carta inline non modale in cima allo scroll: la visibilità l'ha decisa
     * lo snapshot in [onCreate] ([FirstRunPolicy.decide]); qui si collegano
     * le viste e i pulsanti. Avanzamento sempre consentito (anche con app non
     * installata o permessi mancanti), «Salta» a ogni passo, «Indietro» dal
     * secondo. L'header fisso e il resto della schermata restano usabili.
     */
    private fun setupFirstRun() {
        firstRunCard = findViewById(R.id.firstRunCard)
        firstRunProgress = findViewById(R.id.firstRunProgress)
        firstRunStepTitle = findViewById(R.id.firstRunStepTitle)
        firstRunBody = findViewById(R.id.firstRunBody)
        firstRunDetail = findViewById(R.id.firstRunDetail)
        firstRunNote = findViewById(R.id.firstRunNote)
        firstRunPrimary = findViewById(R.id.firstRunPrimaryButton)
        firstRunSecondary = findViewById(R.id.firstRunSecondaryButton)
        firstRunBack = findViewById(R.id.firstRunBackButton)
        firstRunSkip = findViewById(R.id.firstRunSkipButton)

        firstRunPrimary.setOnClickListener {
            when (firstRunStep) {
                FirstRunStep.APP, FirstRunStep.PERMISSIONS -> {
                    firstRunStep = FirstRunPolicy.next(firstRunStep)
                    renderFirstRun()
                    announceFirstRunStep()
                }
                FirstRunStep.START -> if (prefs.enabled) {
                    // Già attivo: «Fatto» chiude soltanto, niente riavvio.
                    finishFirstRun(R.string.first_run_finished_announce)
                } else {
                    // Percorso avvio: niente annuncio qui, lo stato nuovo lo
                    // annuncia il listener delle preferenze (Piano N° 62).
                    finishFirstRun(null)
                    startServiceFromUi()
                    refreshStatus()
                }
            }
        }
        firstRunSecondary.setOnClickListener {
            // Espansione forzata di navigazione (Piano N° 59), mai persistita,
            // prima di scroll e focus: oggi nessun passo punta a una sezione
            // collassabile (app e permessi sono sempre visibili), la mappatura
            // pura lo dichiara e qui resta il punto unico di espansione.
            SectionCollapsePolicy.sectionForFirstRunStep(firstRunStep)
                ?.let { expandSection(it, persist = false) }
            when (firstRunStep) {
                // Al menù esistente: scroll alla sezione e focus sul menù.
                FirstRunStep.APP -> {
                    scrollToChild(findViewById(R.id.sectionApp))
                    appMenu.post { appMenu.requestFocus() }
                }
                FirstRunStep.PERMISSIONS -> scrollToChild(findViewById(R.id.permSectionTitle))
                FirstRunStep.START -> finishFirstRun(R.string.first_run_finished_announce)
            }
        }
        firstRunBack.setOnClickListener {
            firstRunStep = FirstRunPolicy.previous(firstRunStep)
            renderFirstRun()
            announceFirstRunStep()
        }
        // Salta: segna completata e nasconde, senza toccare nient'altro
        // (né servizio, né pause, né impostazioni), con una snackbar senza
        // azione (Piano N° 60, vedi skipFirstRun).
        firstRunSkip.setOnClickListener { skipFirstRun() }
        renderFirstRun()
    }

    /**
     * Testi e pulsanti del passo corrente dai valori freschi (app scelta,
     * permessi, uscita, servizio attivo). Non sposta mai lo scroll: la
     * richiamano anche [onResume] e il listener di `enabled`.
     */
    private fun renderFirstRun() {
        if (!firstRunVisible) {
            firstRunCard.visibility = View.GONE
            return
        }
        firstRunCard.visibility = View.VISIBLE
        firstRunProgress.text = getString(
            R.string.first_run_progress, firstRunStep.position, FirstRunStep.entries.size
        )
        firstRunSkip.visibility = View.VISIBLE
        firstRunBack.visibility =
            if (firstRunStep == FirstRunStep.APP) View.GONE else View.VISIBLE
        when (firstRunStep) {
            FirstRunStep.APP -> {
                val app = prefs.selectedApp
                firstRunStepTitle.setText(R.string.first_run_step_app_title)
                firstRunBody.setText(R.string.first_run_step_app_body)
                // Predefinita (Piano N° 42): etichetta risolta se nota,
                // altrimenti dettaglio onesto senza «non installata».
                val defaultResolution =
                    if (app.isDefaultChoice) music.defaultMusicAppResolution() else null
                firstRunDetail.text = getString(
                    when {
                        defaultResolution?.decision?.fallback != null ->
                            R.string.first_run_app_detail_default_unresolved
                        app.isInstalled(packageManager) || defaultResolution != null ->
                            R.string.first_run_app_detail
                        else -> R.string.first_run_app_detail_not_installed
                    },
                    if (defaultResolution != null) {
                        defaultMusicAppLabel(this, defaultResolution)
                    } else {
                        app.label
                    },
                )
                // Suggerimento (Piano N° 42): solo se esattamente un'app
                // nota installata è comandabile, con le sue capacità
                // (ricerca vuota con opt-in spento segnalato). Sola
                // annotazione: l'app scelta non cambia da sola.
                val knownInstalled = MusicApp.KNOWN.mapNotNull { known ->
                    known.installedPackage(packageManager)?.let { pkg ->
                        AppPickerEntry(pkg, known.label, emptySearchOptIn = prefs.playFromSearch(known.key))
                    }
                }
                val suggestion = CommandableAppsPolicy.singleKnownCommandable(
                    knownInstalled, music.commandableEvidence(), packageName,
                )
                val suggestionText = suggestion?.let { entry ->
                    commandCapabilityText(this, entry.capabilities, entry.emptySearchOptIn)?.let { capabilities ->
                        getString(
                            if (MusicApp.findKnown(entry.key.orEmpty())?.key ==
                                (defaultResolution?.decision?.packageName ?: app.key)
                            ) {
                                R.string.first_run_commandable_selected
                            } else {
                                R.string.first_run_commandable_suggestion
                            },
                            entry.label,
                            capabilities,
                        )
                    }
                }
                firstRunNote.text = suggestionText.orEmpty()
                firstRunNote.visibility =
                    if (suggestionText == null) View.GONE else View.VISIBLE
                firstRunPrimary.setText(R.string.first_run_continue)
                firstRunSecondary.setText(R.string.first_run_choose_app)
                firstRunSecondary.visibility = View.VISIBLE
            }
            FirstRunStep.PERMISSIONS -> {
                firstRunStepTitle.setText(R.string.first_run_step_permissions_title)
                firstRunBody.setText(R.string.first_run_step_permissions_body)
                // Stesso contatore della sezione «Per funzionare bene».
                firstRunDetail.text =
                    permissionProgressText(PermissionRows.build(currentPermStates()))
                firstRunNote.visibility = View.GONE
                firstRunPrimary.setText(R.string.first_run_continue)
                firstRunSecondary.setText(R.string.first_run_go_permissions)
                firstRunSecondary.visibility = View.VISIBLE
            }
            FirstRunStep.START -> {
                val app = prefs.selectedApp
                firstRunStepTitle.setText(R.string.first_run_step_start_title)
                firstRunBody.setText(R.string.first_run_step_start_body)
                val defaultResolution =
                    if (app.isDefaultChoice) music.defaultMusicAppResolution() else null
                firstRunDetail.text = getString(
                    when {
                        defaultResolution?.decision?.fallback != null ->
                            R.string.first_run_summary_default_unresolved
                        app.isInstalled(packageManager) || defaultResolution != null ->
                            R.string.first_run_summary
                        else -> R.string.first_run_summary_not_installed
                    },
                    if (defaultResolution != null) {
                        defaultMusicAppLabel(this, defaultResolution)
                    } else {
                        app.label
                    },
                    prefs.volumePercent,
                    Prefs.formatInterval(prefs.intervalSeconds),
                )
                firstRunNote.setText(
                    if (prefs.startOutput == OutputSetting.ALSO_SPEAKER) {
                        R.string.first_run_output_note_speaker
                    } else {
                        R.string.first_run_output_note_external
                    }
                )
                firstRunNote.visibility = View.VISIBLE
                if (prefs.enabled) {
                    firstRunPrimary.setText(R.string.first_run_done)
                    firstRunSecondary.visibility = View.GONE
                } else {
                    firstRunPrimary.setText(R.string.first_run_start_and_finish)
                    firstRunSecondary.setText(R.string.first_run_finish_without_starting)
                    firstRunSecondary.visibility = View.VISIBLE
                }
            }
        }
    }

    /** Passo nuovo annunciato a TalkBack: il contenuto cambia sotto il focus. */
    private fun announceFirstRunStep() {
        val progress = getString(
            R.string.first_run_progress, firstRunStep.position, FirstRunStep.entries.size
        )
        firstRunCard.announceForAccessibility("$progress: ${firstRunStepTitle.text}")
    }

    /**
     * Fine o salto: segna completata (commit sincrono in [Prefs]) e nasconde
     * la carta. Con [announceRes] il focus torna sul titolo principale e
     * TalkBack annuncia la chiusura; il percorso avvio passa null perché
     * l'annuncio è quello dello stato nuovo (Piano N° 62).
     */
    private fun finishFirstRun(announceRes: Int?) {
        prefs.firstRunSetupDone = true
        firstRunVisible = false
        firstRunCard.visibility = View.GONE
        if (announceRes != null) {
            val title = findViewById<TextView>(R.id.mainTitle)
            title.isFocusable = true
            title.requestFocus()
            title.announceForAccessibility(getString(announceRes))
        }
    }

    /**
     * Salto della prima configurazione (Piano N° 60): come la fine segna
     * completata (commit sincrono in [Prefs]) e nasconde la carta senza
     * toccare altro, col focus sul titolo principale, ma il testo di salto
     * lo mostra una snackbar senza azione invece dell'annuncio TalkBack di
     * [finishFirstRun], così non viene annunciato due volte.
     */
    private fun skipFirstRun() {
        prefs.firstRunSetupDone = true
        firstRunVisible = false
        firstRunCard.visibility = View.GONE
        val title = findViewById<TextView>(R.id.mainTitle)
        title.isFocusable = true
        title.requestFocus()
        // Avviso senza azione (Piano N° 60: «Annulla» solo nei tre casi dell'Excel); il
        // testo del salto sta nella snackbar, senza annuncio duplicato.
        showInfo(R.string.first_run_skipped_announce)
    }

    /**
     * App scelta dal menù o da «Altra app…» durante la prima configurazione:
     * dettaglio aggiornato e ritorno alla carta, senza avanzare di passo.
     * Fuori dal primo passo si aggiorna solo il riepilogo, senza riscrollare.
     */
    private fun onFirstRunAppChosen() {
        if (!firstRunVisible) return
        renderFirstRun()
        if (firstRunStep == FirstRunStep.APP) scrollToChild(firstRunCard)
    }

    /**
     * Scroll morbido a una vista dentro lo ScrollView, anche annidata in un
     * contenitore collassabile (Piano N° 59): si accumula `top` risalendo i
     * genitori fino al contenuto dello ScrollView, dentro `post` così il
     * layout dopo un'eventuale espansione è già misurato.
     */
    private fun scrollToChild(child: View) {
        val scroll = findViewById<ScrollView>(R.id.scroll)
        scroll.post {
            val content = scroll.getChildAt(0)
            var y = 0
            var view: View? = child
            while (view != null && view != content) {
                y += view.top
                view = view.parent as? View
            }
            scroll.smoothScrollTo(0, y)
        }
    }

    // ---------- Scelta app ----------

    /** Voci del menù: app installate (+ eventuale app scelta con "Altra app…"); null = "Altra app…". */
    private var menuEntries: List<MusicApp?> = emptyList()

    private fun setupAppChoice() {
        appMenu.setOnItemClickListener { _, _, position, _ ->
            val app = menuEntries.getOrNull(position)
            if (app == null) {
                pickOtherApp()
                return@setOnItemClickListener
            }
            if (app.key != prefs.selectedApp.key) {
                prefs.selectedApp = app
                restartIfRunning()
            }
            refreshAppList()
            onFirstRunAppChosen()
        }
    }

    /**
     * Chiave per le opzioni per-app dell'app scelta: per la predefinita
     * (Piano N° 42) il pacchetto risolto ora, null se non si risolve
     * (opzioni disattivate: non si annota un'app ignota).
     */
    private fun appOptionKey(app: MusicApp): String? =
        if (app.isDefaultChoice) {
            music.defaultMusicAppResolution().decision.packageName
                ?.let { pkg -> MusicApp.findKnown(pkg)?.key ?: pkg }
        } else {
            app.key
        }

    /**
     * Ricostruisce il menù a tendina: voce «App musicale predefinita» in
     * testa (Piano N° 42, etichetta risolta se nota; anche in prima
     * configurazione, che punta a questo menù), app installate e scelta
     * attuale.
     */
    private fun refreshAppList() {
        val selected = prefs.selectedApp
        val (installed, missing) = MusicApp.KNOWN.partition { it.isInstalled(packageManager) }
        val entries = mutableListOf<MusicApp?>(MusicApp.DEFAULT)
        entries += installed
        if (entries.none { it?.key == selected.key }) entries += selected
        entries += null
        menuEntries = entries

        val defaultLabel = defaultMusicAppLabel(this, music.defaultMusicAppResolution())
        val labels = entries.map { app ->
            when {
                app == null -> getString(R.string.other_app)
                app.isDefaultChoice -> defaultLabel
                MusicApp.findKnown(app.key) == null -> getString(R.string.other_app_selected, app.label)
                !app.isInstalled(packageManager) -> getString(R.string.not_installed, app.label)
                else -> app.label
            }
        }
        appMenu.setSimpleItems(labels.toTypedArray())
        val idx = entries.indexOfFirst { it?.key == selected.key }
        appMenu.setText(labels.getOrNull(idx) ?: selected.label, false)

        appMenuNote.text = if (missing.isEmpty()) "" else
            getString(R.string.app_menu_note, missing.joinToString(", ") { it.label })
        appMenuNote.visibility = if (missing.isEmpty()) View.GONE else View.VISIBLE
        refreshAppOptions()
        // L'attesa dopo la connessione dipende dall'app scelta.
        refreshGraceLabel()
        refreshMethodSummary()
    }

    /**
     * Opzioni dell'app scelta («Tasto di riserva PLAY_PAUSE», «Ricerca vuota» play-from-search
     * Piano N° 13 e «Play dalla notifica» Piano N° 12 solo completa), aggiornate quando
     * cambia l'app.
     */
    private fun refreshAppOptions() {
        // Predefinita: opzioni del pacchetto risolto; non risolta =
        // disattivate, mai annotate sulla chiave speciale. Risolta
        // senza launcher: la ricerca vuota richiede un'apertura e
        // resta disattivata (PLAY_PAUSE di riserva e Play dalla notifica no).
        val selected = prefs.selectedApp
        val key = appOptionKey(selected)
        val canOpen = !selected.isDefaultChoice ||
            music.defaultMusicAppResolution().decision.canOpen
        playPauseFallback.setOnCheckedChangeListener(null)
        playFromSearch.setOnCheckedChangeListener(null)
        notificationPlay.setOnCheckedChangeListener(null)
        offlineContent.setOnCheckedChangeListener(null)
        playPauseFallback.isEnabled = key != null
        playFromSearch.isEnabled = key != null && canOpen
        notificationPlay.isEnabled = key != null
        offlineContent.isEnabled = key != null
        playPauseFallback.isChecked = key != null && prefs.playPauseFallback(key)
        playFromSearch.isChecked = key != null && prefs.playFromSearch(key)
        notificationPlay.isChecked = key != null && prefs.notificationPlay(key)
        offlineContent.isChecked = key != null && prefs.hasOfflineContent(key)
        if (key != null) {
            playPauseFallback.setOnCheckedChangeListener { _, checked ->
                prefs.setPlayPauseFallback(key, checked)
            }
            playFromSearch.setOnCheckedChangeListener { _, checked ->
                prefs.setPlayFromSearch(key, checked)
            }
            notificationPlay.setOnCheckedChangeListener { _, checked ->
                prefs.setNotificationPlay(key, checked)
            }
            // «Ha contenuti scaricati» (Piano N° 26): il servizio lo rilegge a ogni tentativo.
            offlineContent.setOnCheckedChangeListener { _, checked ->
                prefs.setHasOfflineContent(key, checked)
                restartIfRunning()
            }
        }
        // Pagina scelta (Piano N° 33) della stessa chiave: predefinita non
        // risolta = campo disabilitato e mai la pagina di un'altra app;
        // cambio app ricarica la sua pagina, le altre restano salvate.
        val urlLabel = if (selected.isDefaultChoice && key != null) {
            MusicApp.findKnown(key)?.label ?: key
        } else {
            selected.label
        }
        refreshBrowserUrl(key, urlLabel)
    }

    /** Ascoltatori del campo pagina scelta (Piano N° 33), una volta in onCreate. */
    private fun setupBrowserUrl() {
        browserUrlSave.setOnClickListener { saveBrowserUrl() }
        browserUrlDelete.setOnClickListener { deleteBrowserUrl() }
        browserUrlInput.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_DONE) {
                saveBrowserUrl()
                true
            } else {
                false
            }
        }
        browserUrlInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                browserUrlLayout.error = null
            }
            override fun afterTextChanged(s: Editable?) = Unit
        })
    }

    /**
     * Mostra la pagina salvata per [key] (null = predefinita non risolta:
     * tutto disabilitato, campo vuoto, mai la pagina di un'altra app).
     * Stessa chiave con testo non salvato: il testo resta (ritorno in primo
     * piano); chiave diversa: dialogo di conferma abortito e campo
     * ricaricato. A rotazione il testo non salvato torna solo per la
     * stessa chiave.
     */
    private fun refreshBrowserUrl(key: String?, label: String) {
        if (browserUrlLoaded && key != browserUrlKey) browserUrlDialog?.dismiss()
        val saved = key?.let { prefs.browserUrl(it) }
        val unsaved = browserUrlLoaded && key == browserUrlKey &&
            browserUrlInput.text?.toString() != (browserUrlSaved ?: "")
        browserUrlKey = key
        browserUrlSaved = saved
        browserUrlLabel = label
        browserUrlLoaded = true
        val enabled = key != null
        browserUrlLayout.isEnabled = enabled
        browserUrlInput.isEnabled = enabled
        browserUrlSave.isEnabled = enabled
        browserUrlDelete.isEnabled = enabled && saved != null
        browserUrlInput.contentDescription = getString(R.string.browser_url_cd, label)
        browserUrlSave.contentDescription = getString(R.string.browser_url_save_cd, label)
        browserUrlDelete.contentDescription = getString(R.string.browser_url_delete_cd, label)
        if (!unsaved) {
            val draft = if (pendingBrowserUrlDraftKey == key) pendingBrowserUrlDraftText else null
            pendingBrowserUrlDraftKey = null
            pendingBrowserUrlDraftText = null
            browserUrlLayout.error = null
            browserUrlInput.setText(draft ?: saved ?: "")
        }
        browserUrlStatus.text = when {
            key == null -> getString(R.string.browser_url_status_unresolved)
            saved != null -> getString(R.string.browser_url_status_saved, label)
            else -> getString(R.string.browser_url_status_none, label)
        }
    }

    /** Errore specifico sul campo, annunciato a TalkBack; la pagina salvata resta. */
    private fun showBrowserUrlError(messageRes: Int) {
        val message = getString(messageRes)
        browserUrlLayout.error = message
        browserUrlInput.announceForAccessibility(message)
    }

    private fun browserUrlErrorRes(error: UrlValidationError?): Int = when (error) {
        UrlValidationError.EMPTY -> R.string.browser_url_error_empty
        UrlValidationError.TOO_LONG -> R.string.browser_url_error_too_long
        UrlValidationError.SCHEME -> R.string.browser_url_error_scheme
        UrlValidationError.HOST -> R.string.browser_url_error_host
        UrlValidationError.CREDENTIALS -> R.string.browser_url_error_credentials
        UrlValidationError.PORT -> R.string.browser_url_error_port
        UrlValidationError.CHARACTERS, null -> R.string.browser_url_error_characters
    }

    /**
     * Salvataggio esplicito della pagina (Piano N° 33): campo vuoto =
     * errore che rimanda a «Cancella pagina», mai cancellazione implicita;
     * indirizzo invalido = errore specifico e pagina precedente intatta;
     * stessa pagina già attiva = nessun dialogo; prima attivazione o
     * pagina diversa = conferma obbligatoria col rischio in chiaro. Se
     * l'app cambia col dialogo aperto, la conferma abortisce.
     */
    private fun saveBrowserUrl() {
        val key = browserUrlKey ?: return
        val label = browserUrlLabel
        val validation = UrlFallbackPolicy.validate(browserUrlInput.text?.toString())
        val normalized = validation.url
        if (normalized == null) {
            showBrowserUrlError(browserUrlErrorRes(validation.error))
            return
        }
        if (normalized == browserUrlSaved) {
            browserUrlLayout.error = null
            browserUrlInput.setText(normalized)
            refreshBrowserUrl(key, label)
            browserUrlStatus.announceForAccessibility(browserUrlStatus.text)
            return
        }
        val book = prefs.browserUrls()
        if (key !in book && book.size >= UrlFallbackPolicy.MAX_PAGES) {
            showBrowserUrlError(R.string.browser_url_error_full)
            return
        }
        lateinit var dialog: AlertDialog
        dialog = AlertDialog.Builder(this)
            .setTitle(R.string.browser_url_confirm_title)
            .setMessage(getString(R.string.browser_url_confirm_message, label))
            .setNegativeButton(R.string.browser_url_confirm_cancel, null)
            .setPositiveButton(R.string.browser_url_confirm_save) { _, _ ->
                val stillSame = browserUrlKey == key &&
                    appOptionKey(prefs.selectedApp) == key &&
                    UrlFallbackPolicy.normalizedOrNull(
                        browserUrlInput.text?.toString(),
                    ) == normalized
                if (!stillSame) {
                    refreshAppOptions()
                    return@setPositiveButton
                }
                if (prefs.setBrowserUrl(key, normalized)) {
                    browserUrlSaved = normalized
                    browserUrlLayout.error = null
                    browserUrlInput.setText(normalized)
                    refreshBrowserUrl(key, label)
                    browserUrlStatus.announceForAccessibility(
                        getString(R.string.browser_url_saved_announce, label),
                    )
                } else {
                    showBrowserUrlError(R.string.browser_url_error_save_failed)
                }
            }
            .setOnDismissListener {
                if (browserUrlDialog === dialog) browserUrlDialog = null
            }
            .show()
        browserUrlDialog = dialog
    }

    /**
     * Cancellazione immediata della pagina (Piano N° 33): disattiva l'opt-in e svuota il
     * campo, senza finestra di conferma: c'è «Annulla» (Piano N° 60), che rimette la pagina
     * salvata solo se nel frattempo non ne è stata salvata un'altra
     * ([SnackbarPolicy.canUndoBrowserUrlDelete]).
     */
    private fun deleteBrowserUrl() {
        val key = browserUrlKey ?: return
        val saved = browserUrlSaved ?: return
        val label = browserUrlLabel
        if (prefs.clearBrowserUrl(key)) {
            browserUrlSaved = null
            browserUrlLayout.error = null
            browserUrlInput.setText("")
            refreshBrowserUrl(key, label)
            val plan = SnackbarPolicy.decide(SnackbarCase.BROWSER_URL_DELETE, changed = true) ?: return
            // La snackbar dice cosa è successo (TalkBack la legge): nessun annuncio in più.
            notices.showAction(plan, getString(R.string.browser_url_deleted_announce, label)) {
                if (!SnackbarPolicy.canUndoBrowserUrlDelete(prefs.browserUrl(key)) ||
                    !prefs.setBrowserUrl(key, saved)
                ) {
                    showInfo(R.string.snackbar_undo_conflict)
                    return@showAction
                }
                // Campo e stato aggiornati solo se il pannello mostra ancora quell'app.
                if (browserUrlKey == key) {
                    browserUrlSaved = saved
                    browserUrlLayout.error = null
                    browserUrlInput.setText(saved)
                    refreshBrowserUrl(key, label)
                }
                showInfo(R.string.browser_url_restored)
            }
        } else {
            showBrowserUrlError(R.string.browser_url_error_save_failed)
        }
    }

    /**
     * Elenco cercabile di tutte le app installate (Piano N° 63), per scegliere
     * un'app non presente nella lista: app note installate (pacchetto reale,
     * etichetta canonica) unite a quelle del launcher, senza AlwaysMu, con le
     * capacità dichiarate annotate e le comandabili prima (Piano N° 42,
     * evidenze fresche all'apertura, nessuna cache; ricerca vuota con
     * opt-in spento segnalato), voce «App musicale predefinita» in testa
     * con etichetta risolta se nota e capacità del pacchetto risolto.
     * Sola annotazione: l'app scelta cambia solo al tocco dell'utente.
     */
    /**
     * «Altra app…» (Piano N° 63): pannello dal basso aperto subito con le sagome; tutte
     * le query (PackageManager, etichette, capacità comandabili, app predefinita) e le
     * letture delle preferenze girano in [loadEntries] sull'executor del pannello, mai
     * sul thread principale. Pannello registrato e chiuso in [onDestroy].
     */
    private fun pickOtherApp() {
        // Scritta dentro loadEntries; letta in isChecked dopo che il risultato è tornato
        // sul thread principale (passaggio per la coda dei messaggi).
        var selected: MusicApp? = null
        val dialog = showAppPicker(
            context = this,
            titleRes = R.string.other_app_title,
            loadEntries = {
                selected = prefs.selectedApp
                val known = MusicApp.KNOWN.mapNotNull { app ->
                    app.installedPackage(packageManager)?.let { pkg ->
                        AppPickerEntry(pkg, app.label, emptySearchOptIn = prefs.playFromSearch(app.key))
                    }
                }
                val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
                val installed = packageManager.queryIntentActivities(launcher, 0)
                    .map {
                        val pkg = it.activityInfo.packageName
                        AppPickerEntry(
                            pkg,
                            it.loadLabel(packageManager).toString(),
                            emptySearchOptIn = prefs.playFromSearch(pkg),
                        )
                    }
                val resolution = music.defaultMusicAppResolution()
                val defaultEntry = defaultMusicAppEntry(
                    this,
                    resolution,
                    emptySearchOptIn = resolution.decision.packageName
                        ?.let { prefs.playFromSearch(MusicApp.findKnown(it)?.key ?: it) } ?: false,
                )
                music.commandableEntries(
                    listOf(defaultEntry) +
                        AppSearchPolicy.mergeKnownAndInstalled(known, installed, packageName),
                )
            },
            isChecked = { entry ->
                val key = entry.key
                val sel = selected
                key != null && sel != null &&
                    (key == sel.key || MusicApp.findKnown(key)?.key == sel.key)
            },
            onPick = { entry ->
                val pkg = entry.key ?: return@showAppPicker
                prefs.selectedApp = if (DefaultMusicAppPolicy.isDefaultKey(pkg)) {
                    MusicApp.DEFAULT
                } else {
                    MusicApp.findKnown(pkg) ?: MusicApp(entry.label, listOf(pkg))
                }
                restartIfRunning()
                refreshAppList()
                onFirstRunAppChosen()
            },
            onCancel = { refreshAppList() },
        )
        openDialogs += dialog
        dialog.setOnDismissListener { openDialogs.remove(it) }
    }

    /** Android 15 disegna l'app sotto barra di stato e di navigazione: lasciamo lo spazio giusto. */
    private fun applyInsets() {
        val root = findViewById<View>(R.id.root)
        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            // Tastiera aperta (Piano N° 66): il fondo scorrevole sale sopra la tastiera,
            // non solo sopra la barra di navigazione.
            val ime = insets.getInsets(WindowInsetsCompat.Type.ime())
            // Barra fissa in basso (Piano N° 55): il fondo della radice, così la barra sta
            // sopra la barra di navigazione (o la tastiera) e lo scroll finisce sopra la barra.
            v.setPadding(bars.left, bars.top, bars.right, maxOf(bars.bottom, ime.bottom))
            findViewById<View>(R.id.scroll).setPadding(0, 0, 0, 0)
            insets
        }
    }

    // ---------- Uscita audio ----------

    private val startOutputListener = RadioGroup.OnCheckedChangeListener { _, checkedId ->
        prefs.startOutput =
            if (checkedId == R.id.startOutputAny) OutputSetting.ALSO_SPEAKER else OutputSetting.EXTERNAL_ONLY
        restartIfRunning()
    }

    /**
     * Il listener si attacca solo in [refreshStartOutput] (onResume), dopo il ripristino dello stato:
     * i RadioButton hanno anche saveEnabled=false, così una MainActivity ricreata non riscrive la
     * scelta vecchia sopra quella cambiata da «Dispositivi».
     */
    private fun setupStartOutput() {
        startOutputGroup = findViewById(R.id.startOutputGroup)
    }

    /** Scelta salvata senza listener, così non riavvia il servizio all'apertura né al ritorno da «Dispositivi». */
    private fun refreshStartOutput() {
        startOutputGroup.setOnCheckedChangeListener(null)
        startOutputGroup.check(
            if (prefs.startOutput == OutputSetting.ALSO_SPEAKER) R.id.startOutputAny else R.id.startOutputExternal
        )
        startOutputGroup.setOnCheckedChangeListener(startOutputListener)
    }

    // ---------- Ore di silenzio (Piano N° 16) ----------

    private fun setupQuietHours() {
        quietHoursCheck = findViewById(R.id.quietHours)
        quietHoursSummary = findViewById(R.id.quietHoursSummary)
        findViewById<Button>(R.id.quietHoursButton).setOnClickListener { showQuietHoursDialog(null) }
        refreshQuietHours()
    }

    /**
     * Interruttore, conteggio ed elenco delle fasce dai valori salvati (Piano N° 16), senza
     * far scattare il listener. Una riga per fascia con «Modifica» ed «Elimina» (descrizioni
     * con orari e giorni per TalkBack); «Aggiungi fascia» fino a [QuietHoursPolicy.MAX_WINDOWS].
     */
    private fun refreshQuietHours() {
        val schedule = prefs.quietSchedule
        quietHoursCheck.setOnCheckedChangeListener(null)
        quietHoursCheck.isChecked = schedule.enabled
        quietHoursCheck.setOnCheckedChangeListener { _, checked ->
            prefs.setQuietSchedule(prefs.quietSchedule.copy(enabled = checked))
            refreshQuietHours()
            // Accesa o spenta, il servizio rivaluta subito fascia, allarme e stato.
            restartIfRunning()
        }
        quietHoursSummary.text = if (schedule.windows.isEmpty()) {
            getString(R.string.quiet_windows_none)
        } else {
            getString(R.string.quiet_windows_count, schedule.windows.size, QuietHoursPolicy.MAX_WINDOWS)
        }
        val container = findViewById<LinearLayout>(R.id.quietWindows)
        container.removeAllViews()
        schedule.windows.forEachIndexed { index, window ->
            val row = layoutInflater.inflate(R.layout.item_quiet_window, container, false)
            val summary = QuietHoursPolicy.summary(window)
            row.findViewById<TextView>(R.id.quietWindowText).text = summary
            row.findViewById<Button>(R.id.quietWindowEdit).apply {
                contentDescription = getString(R.string.quiet_window_edit_cd, summary)
                setOnClickListener { showQuietHoursDialog(index) }
            }
            row.findViewById<Button>(R.id.quietWindowDelete).apply {
                contentDescription = getString(R.string.quiet_window_delete_cd, summary)
                setOnClickListener {
                    val current = prefs.quietSchedule
                    if (index < current.windows.size) {
                        deleteQuietWindow(
                            current,
                            current.copy(windows = current.windows.filterIndexed { i, _ -> i != index }),
                        )
                    }
                }
            }
            container.addView(row)
        }
        findViewById<Button>(R.id.quietHoursButton).isEnabled =
            schedule.windows.size < QuietHoursPolicy.MAX_WINDOWS
    }

    /**
     * Salvataggio dell'elenco (aggiunta, modifica; l'eliminazione è [deleteQuietWindow]): interruttore com'è,
     * ricontrollo immediato a servizio attivo e conferma in una snackbar senza azione
     * (Piano N° 60) solo se il salvataggio è avvenuto e l'elenco è cambiato davvero.
     */
    private fun saveQuietSchedule(
        newValue: QuietSchedule,
        messageRes: Int = R.string.quiet_hours_saved,
    ) {
        val before = prefs.quietSchedule
        // Elenco non salvato (invalido): nessuna conferma.
        if (!prefs.setQuietSchedule(newValue)) {
            refreshQuietHours()
            return
        }
        refreshQuietHours()
        restartIfRunning()
        // Conferma senza azione (Piano N° 60: «Annulla» solo nei tre casi dell'Excel), solo
        // se l'elenco è cambiato davvero.
        if (before != newValue) showInfo(messageRes)
    }

    /**
     * «Elimina» di una fascia (Piano N° 60): subito, senza finestra di conferma, con
     * «Fascia eliminata · Annulla». L'annullamento rimette l'elenco di prima ([snapshot]) solo
     * se il salvato è ancora quello scritto qui ([SnackbarPolicy.canUndoQuietSchedule]).
     */
    private fun deleteQuietWindow(snapshot: QuietSchedule, newValue: QuietSchedule) {
        if (!prefs.setQuietSchedule(newValue)) {
            refreshQuietHours()
            return
        }
        refreshQuietHours()
        restartIfRunning()
        val plan = SnackbarPolicy.decide(
            SnackbarCase.QUIET_WINDOW_DELETE, changed = snapshot != newValue,
        ) ?: return
        showActionSnackbar(plan, R.string.quiet_window_deleted) {
            if (!SnackbarPolicy.canUndoQuietSchedule(prefs.quietSchedule, newValue) ||
                !prefs.setQuietSchedule(snapshot)
            ) {
                showInfo(R.string.snackbar_undo_conflict)
            } else {
                refreshQuietHours()
                restartIfRunning()
                showInfo(R.string.quiet_window_restored)
            }
        }
    }

    /**
     * Una fascia ([index] null = nuova): due TimePicker (24 ore secondo il sistema) e i
     * giorni come chip Lu…Do. «Salva» è disabilitato con inizio uguale alla fine o nessun
     * giorno scelto.
     */
    private fun showQuietHoursDialog(index: Int?) {
        val schedule = prefs.quietSchedule
        if (index == null && schedule.windows.size >= QuietHoursPolicy.MAX_WINDOWS) return
        val saved = index?.let { schedule.windows.getOrNull(it) } ?: QuietWindow()
        val view = layoutInflater.inflate(R.layout.dialog_quiet_hours, null)
        val startPicker = view.findViewById<TimePicker>(R.id.quietStartPicker)
        val endPicker = view.findViewById<TimePicker>(R.id.quietEndPicker)
        val dayIds = listOf(
            R.id.quietDay0, R.id.quietDay1, R.id.quietDay2, R.id.quietDay3,
            R.id.quietDay4, R.id.quietDay5, R.id.quietDay6,
        )
        val dayChecks = dayIds.map { view.findViewById<CheckBox>(it) }
        val invalidNote = view.findViewById<TextView>(R.id.quietInvalidNote)
        ViewCompat.setAccessibilityHeading(view.findViewById(R.id.quietDaysLabel), true)
        for (picker in listOf(startPicker, endPicker)) {
            picker.setIs24HourView(DateFormat.is24HourFormat(this))
        }
        startPicker.hour = saved.startMinute / 60
        startPicker.minute = saved.startMinute % 60
        endPicker.hour = saved.endMinute / 60
        endPicker.minute = saved.endMinute % 60
        dayChecks.forEachIndexed { day, check -> check.isChecked = saved.daysMask and (1 shl day) != 0 }

        fun current(): QuietWindow = QuietWindow(
            startMinute = startPicker.hour * 60 + startPicker.minute,
            endMinute = endPicker.hour * 60 + endPicker.minute,
            daysMask = dayChecks.foldIndexed(0) { day, mask, check ->
                if (check.isChecked) mask or (1 shl day) else mask
            },
        )

        val dialog = AlertDialog.Builder(this)
            .setTitle(R.string.quiet_window_title)
            .setView(view)
            .setPositiveButton(R.string.quiet_save) { _, _ ->
                val window = current()
                val now = prefs.quietSchedule
                val windows = if (index != null && index < now.windows.size) {
                    now.windows.mapIndexed { i, w -> if (i == index) window else w }
                } else {
                    now.windows + window
                }
                saveQuietSchedule(now.copy(windows = windows))
            }
            .setNegativeButton(R.string.device_cancel, null)
            .create()

        fun validate() {
            val valid = QuietHoursPolicy.isValid(current())
            dialog.getButton(DialogInterface.BUTTON_POSITIVE)?.isEnabled = valid
            invalidNote.visibility = if (valid) View.GONE else View.VISIBLE
        }
        startPicker.setOnTimeChangedListener { _, _, _ -> validate() }
        endPicker.setOnTimeChangedListener { _, _, _ -> validate() }
        dayChecks.forEach { it.setOnCheckedChangeListener { _, _ -> validate() } }
        // Registrato come il pannello di scelta app: chiuso in onDestroy, così ruotando lo
        // schermo la finestra non resta appesa all'attività distrutta.
        openDialogs += dialog
        dialog.setOnDismissListener { openDialogs.remove(it) }
        dialog.show()
        validate()
    }

    // ---------- Dispositivi (Piano N° 10) ----------

    private fun setupDevices() {
        findViewById<Button>(R.id.devicesButton).setOnClickListener {
            startActivity(Intent(this, DevicesActivity::class.java))
        }
    }

    private fun setupCompanionWake() {
        companionUnavailable = findViewById(R.id.companionUnavailable)
        companionControls = findViewById(R.id.companionControls)
        companionStatus = findViewById(R.id.companionStatus)
        companionWake = findViewById(R.id.companionWake)
        companionAssociate = findViewById(R.id.companionAssociate)
        companionRemove = findViewById(R.id.companionRemove)

        companionWake.setOnCheckedChangeListener { _, checked ->
            if (!updatingCompanionControls) setCompanionWake(checked)
        }
        companionAssociate.setOnClickListener { requestCompanionAssociation() }
        // Niente finestra di conferma: c'è «Annulla» (Piano N° 60). Le associazioni del
        // sistema non si possono ricreare senza l'utente, quindi la rimozione si compie alla
        // chiusura della snackbar senza «Annulla» (SnackbarPolicy.commitsOnDismiss).
        companionRemove.setOnClickListener {
            val plan = SnackbarPolicy.decide(SnackbarCase.COMPANION_REMOVE, changed = true)
                ?: return@setOnClickListener
            showDestructive(
                plan,
                R.string.companion_removed,
                preview = {
                    companionRemovePending = true
                    refreshCompanionWake()
                },
                commit = {
                    companionRemovePending = false
                    removeCompanionAssociations()
                },
                restore = {
                    companionRemovePending = false
                    refreshCompanionWake()
                },
            )
        }
        refreshCompanionWake()
    }

    private fun requestCompanionAssociation() {
        if (!CompanionWakeManager.isSupported(this)) {
            showCompanionError()
            return
        }
        val count = companionAssociationCount() ?: return
        if (count > 0) {
            refreshCompanionWake()
            return
        }
        CompanionWakeManager.associate(
            activity = this,
            launcher = companionPicker,
            onAssociationAdded = ::onCompanionAssociationAdded,
            onFailure = ::showCompanionError,
        )
    }

    private fun onCompanionAssociationAdded() {
        showInfo(R.string.companion_added)
        refreshCompanionWake()
        if (prefs.companionWakeEnabled) restoreCompanionObservation(force = true)
    }

    private fun setCompanionWake(enabled: Boolean) {
        if (enabled) {
            try {
                CompanionWakeManager.setObserving(this, true)
                prefs.companionWakeEnabled = true
                restoredCompanionObservation = true
            } catch (_: SecurityException) {
                prefs.companionWakeEnabled = false
                showCompanionError()
            } catch (_: IllegalArgumentException) {
                prefs.companionWakeEnabled = false
                showCompanionError()
            } catch (_: IllegalStateException) {
                prefs.companionWakeEnabled = false
                showCompanionError()
            }
        } else {
            prefs.companionWakeEnabled = false
            try {
                CompanionWakeManager.setObserving(this, false)
            } catch (_: SecurityException) {
                showCompanionError()
            } catch (_: IllegalArgumentException) {
                showCompanionError()
            } catch (_: IllegalStateException) {
                showCompanionError()
            }
        }
        refreshCompanionWake()
    }

    private fun removeCompanionAssociations() {
        prefs.companionWakeEnabled = false
        try {
            CompanionWakeManager.removeAll(this)
            restoredCompanionObservation = false
            // Il «fatto» l'ha già detto la snackbar con «Annulla» (Piano N° 60).
        } catch (_: SecurityException) {
            showCompanionError()
        } catch (_: IllegalArgumentException) {
            showCompanionError()
        } catch (_: IllegalStateException) {
            showCompanionError()
        }
        refreshCompanionWake()
    }

    private fun restoreCompanionObservation(force: Boolean = false) {
        if (!prefs.companionWakeEnabled || (!force && restoredCompanionObservation)) return
        try {
            CompanionWakeManager.setObserving(this, true)
            restoredCompanionObservation = true
        } catch (_: SecurityException) {
            prefs.companionWakeEnabled = false
            showCompanionError()
            refreshCompanionWake()
        } catch (_: IllegalArgumentException) {
            prefs.companionWakeEnabled = false
            showCompanionError()
            refreshCompanionWake()
        } catch (_: IllegalStateException) {
            prefs.companionWakeEnabled = false
            showCompanionError()
            refreshCompanionWake()
        }
    }

    private fun refreshCompanionWake() {
        val supported = CompanionWakeManager.isSupported(this)
        companionControls.visibility = if (supported) View.VISIBLE else View.GONE
        companionUnavailable.visibility = if (supported) View.GONE else View.VISIBLE
        if (!supported) return

        // Rimozione in attesa (Piano N° 60): già come senza associazioni, senza scrivere nulla.
        val count = if (companionRemovePending) 0 else companionAssociationCount() ?: return
        if (!companionRemovePending && count == 0 && prefs.companionWakeEnabled) {
            prefs.companionWakeEnabled = false
        }
        updatingCompanionControls = true
        companionStatus.text = getString(R.string.companion_status, count)
        companionWake.isChecked = count > 0 && prefs.companionWakeEnabled
        companionWake.isEnabled = count > 0
        companionAssociate.visibility = if (count == 0) View.VISIBLE else View.GONE
        companionRemove.visibility = if (count == 0) View.GONE else View.VISIBLE
        updatingCompanionControls = false
    }

    private fun companionAssociationCount(): Int? = try {
        CompanionWakeManager.associatedCount(this)
    } catch (_: SecurityException) {
        showCompanionError()
        null
    }

    private fun showCompanionError() {
        reportError(R.string.companion_error)
    }

    /**
     * Errore da mostrare: subito con la schermata in primo piano, altrimenti alla riapertura
     * (onResume). Serve alle azioni rinviate compiute in onPause (Piano N° 60): l'errore non
     * sparisce con la schermata.
     */
    private fun reportError(messageRes: Int) {
        if (foreground) showInfo(messageRes) else deferredError = getString(messageRes)
    }

    /**
     * Azione distruttiva con «Annulla» (Piano N° 60). Se non si può disfare
     * ([SnackbarPolicy.commitsOnDismiss]) si compie alla chiusura della snackbar senza
     * «Annulla»: intanto [preview] mostra già lo stato finale e «Annulla» lo riporta com'era
     * ([restore]). Altrimenti si compie subito.
     */
    private fun showDestructive(
        plan: SnackbarPlan,
        messageRes: Int,
        preview: () -> Unit,
        commit: () -> Unit,
        restore: () -> Unit,
    ) {
        if (!SnackbarPolicy.commitsOnDismiss(plan.case)) {
            commit()
            showInfo(messageRes)
            return
        }
        preview()
        notices.showAction(plan, getString(messageRes), onDismissWithoutAction = commit) { restore() }
    }

    // ---------- Pausa dell'utente ----------

    private fun setupAutoPause() {
        val label = findViewById<TextView>(R.id.autoPauseLabel)
        val input = findViewById<EditText>(R.id.autoPauseInput)
        val button = findViewById<Button>(R.id.autoPauseButton)
        fun describe(minutes: Int): String =
            if (minutes == 0) getString(R.string.auto_pause_off) else Prefs.formatInterval(minutes * 60)
        fun show() {
            label.text = getString(R.string.auto_pause_label, describe(prefs.autoPauseMinutes))
            input.setText(prefs.autoPauseMinutes.toString())
        }
        show()
        input.setOnEditorActionListener { _, _, _ ->
            button.performClick()
            true
        }
        button.setOnClickListener {
            val v = input.text.toString().trim().toIntOrNull()
            if (v == null || v < 0 || v > SnoozePolicy.AUTO_MAX_MIN) {
                showInfo(R.string.auto_pause_invalid)
                show()
                return@setOnClickListener
            }
            prefs.autoPauseMinutes = v
            show()
            hideKeyboard(input, button)
            notices.showInfo(getString(R.string.auto_pause_saved, describe(v)))
        }
    }

    // ---------- Attesa dopo la connessione ----------

    private fun setupGrace() {
        val input = findViewById<EditText>(R.id.graceInput)
        val button = findViewById<Button>(R.id.graceButton)
        fun show() {
            refreshGraceLabel()
            input.setText(prefs.connectGraceSeconds.toString())
        }
        show()
        input.setOnEditorActionListener { _, _, _ ->
            button.performClick()
            true
        }
        button.setOnClickListener {
            val v = input.text.toString().trim().toIntOrNull()
            if (v == null || v < 0 || v > ConnectGrace.MAX_GRACE_S) {
                showInfo(R.string.grace_invalid)
                show()
                return@setOnClickListener
            }
            prefs.connectGraceSeconds = v
            show()
            hideKeyboard(input, button)
            notices.showInfo(getString(R.string.grace_saved, describeGrace()))
        }
    }

    /** Attesa effettiva per l'app scelta (con Spotify e 0 s: 10 s). */
    private fun describeGrace(): String {
        val app = prefs.selectedApp
        val packages = if (app.isDefaultChoice) {
            listOfNotNull(appOptionKey(app))
        } else {
            app.installedOrAllPackages(packageManager)
        }
        val ms = ConnectGrace.effectiveGraceMs(prefs.connectGraceSeconds, packages)
        val seconds = (ms / 1000).toInt()
        return if (seconds == 0) getString(R.string.grace_off) else Prefs.formatInterval(seconds)
    }

    /** Anche quando cambia l'app scelta. */
    private fun refreshGraceLabel() {
        findViewById<TextView>(R.id.graceLabel).text = getString(R.string.grace_label, describeGrace())
    }

    /**
     * Chiude la tastiera e riporta il focus sul pulsante «Imposta» (Piano N° 62), anche
     * quando si conferma con l'azione dell'editor: TalkBack resta lì, non torna in cima.
     */
    private fun hideKeyboard(field: View, returnFocus: View) {
        getSystemService(InputMethodManager::class.java)?.hideSoftInputFromWindow(field.windowToken, 0)
        field.clearFocus()
        returnFocus.requestFocus()
    }

    // ---------- Diagnostica: metodo ricordato (Piano N° 9) e «Ultimi comandi» (N° 7) ----------

    private fun setupDiagnostics() {
        findViewById<CheckBox>(R.id.methodMemory).apply {
            isChecked = prefs.methodMemory
            setOnCheckedChangeListener { _, checked ->
                prefs.methodMemory = checked
                refreshMethodSummary()
            }
        }
        findViewById<Button>(R.id.logButton).setOnClickListener { showLog() }
        // Niente finestra di conferma: c'è «Annulla» (Piano N° 60). L'azzeramento cambia la
        // generazione letta dal servizio e non si può disfare, quindi si compie alla chiusura
        // della snackbar senza «Annulla» (SnackbarPolicy.commitsOnDismiss).
        findViewById<Button>(R.id.diagResetButton).setOnClickListener {
            val plan = SnackbarPolicy.decide(SnackbarCase.DIAG_RESET, changed = true)
                ?: return@setOnClickListener
            showDestructive(
                plan,
                R.string.diag_reset_done,
                preview = {
                    diagResetPending = true
                    refreshMethodSummary()
                },
                commit = {
                    diagResetPending = false
                    prefs.clearDiagnostics(System.currentTimeMillis())
                    refreshMethodSummary()
                },
                restore = {
                    diagResetPending = false
                    refreshMethodSummary()
                },
            )
        }
    }

    /** Metodo ricordato per l'app scelta, se installata. */
    private fun refreshMethodSummary() {
        val app = prefs.selectedApp
        val pkg = if (app.isDefaultChoice) appOptionKey(app) else app.installedPackage(packageManager)
        // Riprese diverse osservate (Piano N° 22, solo completa con accesso): riga in più se ce
        // ne sono, anche con «Ricorda il metodo» spento ([AppStatsText]).
        val warnings = AppStatsText.warningsLine(pkg?.let { TrackWarningsStore.count(this, it) } ?: 0) {
            getString(R.string.track_warnings_summary, it)
        }
        if (!prefs.methodMemory) {
            methodSummary.text = AppStatsText.compose(getString(R.string.method_summary_off), warnings)
            return
        }
        val summary = pkg?.let {
            MethodRanker.summary(
                // Azzeramento in attesa (Piano N° 60): già senza metodi ricordati.
                MethodStatsCodec.parse(if (diagResetPending) null else prefs.methodStatsRaw)[it],
                BuildConfig.HAS_MEDIA_LISTENER,
            )
        }
        val label = if (app.isDefaultChoice) {
            defaultMusicAppLabel(this, music.defaultMusicAppResolution())
        } else {
            app.label
        }
        val text = if (summary == null) getString(R.string.method_summary_none, label)
        else getString(R.string.method_summary, label, methodName(summary.method), summary.ok, summary.total)
        methodSummary.text = AppStatsText.compose(text, warnings)
    }

    private fun methodName(m: StartMethod): String = getString(
        when (m) {
            StartMethod.SESSION -> R.string.method_session
            StartMethod.NOTIFICATION -> R.string.method_notification
            StartMethod.BROWSER -> R.string.method_browser
            StartMethod.APP_BUTTON -> R.string.method_app_button
            StartMethod.SYSTEM_KEY -> R.string.method_system_key
            StartMethod.LAUNCH -> R.string.method_launch
        }
    )

    /** Registro in una finestra scorrevole, con Copia e Condividi (nessun permesso); vuoto: solo Chiudi. */
    private fun showLog() {
        // Azzeramento in attesa (Piano N° 60): registro già vuoto.
        val events = if (diagResetPending) emptyList() else EventLog.parse(prefs.eventLogRaw)
        val lines = EventLogFormat.lines(events, ZoneId.systemDefault())
        val header = EventLogFormat.header(BuildConfig.VERSION_NAME, BuildConfig.FLAVOR, Build.VERSION.SDK_INT, events.size)
        val full = header + "\n" + lines.joinToString("\n")
        val pad = (16 * resources.displayMetrics.density).toInt()
        val text = TextView(this).apply {
            text = if (events.isEmpty()) getString(R.string.log_empty) else lines.joinToString("\n")
            typeface = Typeface.MONOSPACE
            textSize = 12f
            setTextIsSelectable(true)
            setPadding(pad, pad, pad, pad)
        }
        val scroll = ScrollView(this).apply { addView(text) }
        val dialog = AlertDialog.Builder(this)
            .setTitle(R.string.log_title)
            .setView(scroll)
            .setNegativeButton(R.string.log_close, null)
        if (events.isNotEmpty()) {
            dialog.setPositiveButton(R.string.log_copy) { _, _ ->
                getSystemService(ClipboardManager::class.java)
                    ?.setPrimaryClip(ClipData.newPlainText(getString(R.string.log_title), full))
                // Da Android 13 la conferma della copia la mostra già il sistema.
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
                    showInfo(R.string.log_copied)
                }
            }
            dialog.setNeutralButton(getString(R.string.log_share)) { _, _ ->
                val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, full)
                startActivity(Intent.createChooser(send, getString(R.string.log_share)))
            }
        }
        dialog.show()
        scroll.post { scroll.fullScroll(View.FOCUS_DOWN) }
    }

    // ---------- Volume ----------

    private fun setupVolume() {
        volumeBar.max = 100
        volumeBar.progress = prefs.volumePercent
        updateVolumeLabel(prefs.volumePercent)
        volumeBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar, progress: Int, fromUser: Boolean) {
                updateVolumeLabel(progress)
                // TalkBack («aumenta»/«diminuisci»), tastiera e D-pad chiamano solo questo, senza
                // onStart/onStopTrackingTouch (Piano N° 62): salvataggio dopo l'ultimo passo.
                if (volumeCommit.onProgressChanged(progress, fromUser, prefs.volumePercent)) {
                    volumeBar.removeCallbacks(volumeFlush)
                    volumeBar.postDelayed(volumeFlush, VolumeSliderCommit.STEP_COMMIT_DELAY_MS)
                }
            }
            override fun onStartTrackingTouch(sb: SeekBar) {
                volumeBar.removeCallbacks(volumeFlush)
                volumeCommit.onStartTouch(prefs.volumePercent)
            }
            override fun onStopTrackingTouch(sb: SeekBar) {
                // Dito rimasto sullo slider dopo onPause: si salva, senza snackbar se la schermata non c'è.
                volumeBar.removeCallbacks(volumeFlush)
                commitVolume(volumeCommit.onStopTouch(sb.progress, prefs.volumePercent), showUndo = foreground)
            }
        })

        enforceVolume.isChecked = prefs.enforceVolume
        enforceVolume.setOnCheckedChangeListener { _, checked -> prefs.enforceVolume = checked }

        // «Applica ora» imposta il volume generale scelto così com'è, senza il tetto per
        // dispositivo (Piano N° 29): è un'azione manuale esplicita; il tetto lo riabbassa
        // al prossimo controllo del servizio se l'uscita attiva ne ha uno.
        findViewById<Button>(R.id.applyVolumeButton).setOnClickListener {
            // Un gesto da tastiera o TalkBack in sospeso non si salva a parte: «Applica ora» salva da
            // sé il valore dello slider, senza riavvio del controllo (il tetto torna al controllo
            // successivo, Piano N° 29).
            volumeBar.removeCallbacks(volumeFlush)
            volumeCommit.discardPending()
            prefs.volumePercent = volumeBar.progress
            val ok = music.applyVolume(volumeBar.progress)
            val msg = if (ok) getString(R.string.volume_applied, music.currentVolumePercent())
            else getString(R.string.volume_failed)
            notices.showInfo(msg)
        }
    }

    /**
     * Salva il volume di un gesto sullo slider (Piani N° 60 e 62): un salvataggio, un riavvio
     * del controllo e, con [showUndo], la snackbar «Volume al N% · Annulla» che rimette il
     * valore di prima. In onPause niente snackbar: la schermata se ne va. Col salvataggio
     * ritardato ([delayed]) la snackbar non sostituisce una snackbar con azione ancora visibile
     * (il volume si salva comunque e il controllo riparte).
     */
    private fun commitVolume(commit: VolumeCommit, showUndo: Boolean = true, delayed: Boolean = false) {
        val before = commit.before
        val chosen = commit.chosen
        prefs.volumePercent = chosen
        restartIfRunning()
        if (!showUndo) return
        // «Volume al 60% · Annulla» (Piano N° 60): rimette il valore di prima.
        val plan = SnackbarPolicy.decide(SnackbarCase.VOLUME_CHANGE, changed = chosen != before)
            ?: return
        notices.showAction(plan, getString(R.string.snackbar_volume_changed, chosen), fromService = delayed) {
            // Un gesto da tastiera iniziato dopo questa snackbar non salva sopra «Annulla».
            volumeBar.removeCallbacks(volumeFlush)
            volumeCommit.discardPending()
            prefs.volumePercent = before
            volumeBar.progress = before
            updateVolumeLabel(before)
            restartIfRunning()
        }
    }

    private fun updateVolumeLabel(p: Int) {
        volumeLabel.text = getString(R.string.volume_label, p)
    }

    // ---------- Per funzionare bene (Piano N° 56) ----------

    private fun titleRes(kind: PermKind): Int = when (kind) {
        PermKind.NOTIFICATIONS -> R.string.perm_notifications_title
        PermKind.OVERLAY -> R.string.perm_overlay_title
        PermKind.BATTERY -> R.string.perm_battery_title
        PermKind.NOTIF_ACCESS -> R.string.perm_notif_access_title
    }

    private fun whyRes(kind: PermKind): Int = when (kind) {
        PermKind.NOTIFICATIONS -> R.string.perm_notifications_why
        PermKind.OVERLAY -> R.string.perm_overlay_why
        PermKind.BATTERY -> R.string.perm_battery_why
        PermKind.NOTIF_ACCESS -> R.string.perm_notif_access_why
    }

    private fun stateRes(state: PermState): Int = when (state) {
        PermState.DONE -> R.string.perm_state_done
        PermState.TODO -> R.string.perm_state_todo
        PermState.OPTIONAL -> R.string.perm_state_optional
    }

    private fun iconRes(state: PermState): Int = when (state) {
        PermState.DONE -> R.drawable.ic_perm_done
        PermState.TODO -> R.drawable.ic_perm_todo
        PermState.OPTIONAL -> R.drawable.ic_perm_optional
    }

    /** Righe create una volta sola, in ordine fisso; stato e visibilità li aggiorna [refreshPermissions]. */
    private fun setupPermissionRows() {
        permProgress = findViewById(R.id.permProgress)
        val container = findViewById<LinearLayout>(R.id.permRows)
        val views = LinkedHashMap<PermKind, PermRowViews>()
        for (kind in PermissionRows.kinds(BuildConfig.HAS_MEDIA_LISTENER)) {
            val row = layoutInflater.inflate(R.layout.item_permission, container, false)
            row.findViewById<TextView>(R.id.permTitle).setText(titleRes(kind))
            row.findViewById<TextView>(R.id.permReason).setText(whyRes(kind))
            val v = PermRowViews(
                icon = row.findViewById(R.id.permIcon),
                group = row.findViewById(R.id.permRow),
                grant = row.findViewById(R.id.permGrant),
                restricted = row.findViewById(R.id.permRestricted),
                restrictedButton = row.findViewById(R.id.permRestrictedButton),
            )
            v.grant.setOnClickListener { onGrant(kind) }
            v.restrictedButton.contentDescription = getString(R.string.perm_restricted_open_cd, getString(titleRes(kind)))
            v.restrictedButton.setOnClickListener {
                openSettings(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName"))
            }
            container.addView(row)
            views[kind] = v
        }
        permViews = views
    }

    private fun currentPermStates(): PermStates = PermStates(
        sdkInt = Build.VERSION.SDK_INT,
        hasMediaListener = BuildConfig.HAS_MEDIA_LISTENER,
        notificationsEnabled = NotificationManagerCompat.from(this).areNotificationsEnabled(),
        overlayGranted = music.canLaunchFromBackground(),
        batteryUnrestricted = getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(packageName),
        notifAccessGranted = music.hasNotificationAccess(),
        asked = PermissionRows.parseAsked(prefs.permAskedRaw),
    )

    /**
     * Contatore «x di y fatti» di «Per funzionare bene», riusato dal passo
     * permessi della prima configurazione (Piano N° 57): stesso testo ovunque.
     */
    private fun permissionProgressText(summary: PermissionSummary): String = getString(
        when {
            summary.allDone -> R.string.perm_progress_all
            summary.requiredDone -> R.string.perm_progress_required
            else -> R.string.perm_progress
        },
        summary.done, summary.total,
    )

    private fun refreshPermissions() {
        val read = currentPermStates()
        val asked = PermissionRows.prune(read.asked, read)
        if (asked != read.asked) prefs.permAskedRaw = PermissionRows.writeAsked(asked)
        val summary = PermissionRows.build(read.copy(asked = asked))
        for (row in summary.rows) {
            val v = permViews[row.kind] ?: continue
            val title = getString(titleRes(row.kind))
            val stateLabel = getString(stateRes(row.state))
            v.icon.setImageResource(iconRes(row.state))
            // Icona descritta con lo stato (Piano N° 62) dentro la riga permRow, letta come un elemento
            // solo: titolo, stato e perché nella descrizione della riga, così lo stato si sente una
            // volta. Qui niente stateDescription (TalkBack lo leggerebbe due volte): lo usa solo il
            // pulsante principale Avvia/Ferma (refreshControls, Piano N° 62).
            v.icon.contentDescription = stateLabel
            v.group.contentDescription = getString(R.string.perm_row_cd, title, stateLabel, getString(whyRes(row.kind)))
            v.grant.visibility = if (row.showGrant) View.VISIBLE else View.GONE
            v.grant.contentDescription = getString(R.string.perm_grant_cd, title)
            val hint = if (row.restrictedHint) View.VISIBLE else View.GONE
            v.restricted.visibility = hint
            v.restrictedButton.visibility = hint
        }
        val progress = permissionProgressText(summary)
        // Solo se cambia: la regione live lo annuncia a TalkBack (attivata dopo il primo testo).
        if (permProgress.text.toString() != progress) permProgress.text = progress
        if (!permLiveRegionOn) {
            ViewCompat.setAccessibilityLiveRegion(permProgress, View.ACCESSIBILITY_LIVE_REGION_POLITE)
            permLiveRegionOn = true
        }
    }

    /** «Concedi»: la riga è segnata come chiesta prima di aprire la richiesta o le impostazioni. */
    private fun onGrant(kind: PermKind) {
        val asked = PermissionRows.parseAsked(prefs.permAskedRaw)
        prefs.permAskedRaw = PermissionRows.writeAsked(asked + kind)
        when (kind) {
            PermKind.NOTIFICATIONS -> {
                val runtimeGranted = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
                    ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) ==
                    PackageManager.PERMISSION_GRANTED
                val rationale = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                    shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS)
                val how = PermissionRows.notificationGrant(
                    Build.VERSION.SDK_INT, runtimeGranted, PermKind.NOTIFICATIONS in asked, rationale
                )
                if (how == NotifGrant.RUNTIME_REQUEST) {
                    notifRequestFromGrantAt = SystemClock.elapsedRealtime()
                    requestNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
                } else {
                    openNotificationSettings()
                }
            }
            PermKind.OVERLAY ->
                openSettings(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName"))
            PermKind.BATTERY -> requestIgnoreBatteryOptimizations()
            PermKind.NOTIF_ACCESS -> openSettings(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
        }
    }

    /** Da «Avvia»: richiesta del sistema se manca il permesso (la riga risulta chiesta). */
    private fun askNotificationPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
            != PackageManager.PERMISSION_GRANTED
        ) {
            val asked = PermissionRows.parseAsked(prefs.permAskedRaw)
            if (PermKind.NOTIFICATIONS !in asked) {
                prefs.permAskedRaw = PermissionRows.writeAsked(asked + PermKind.NOTIFICATIONS)
            }
            notifRequestFromGrantAt = 0L
            requestNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    @SuppressLint("BatteryLife")
    private fun requestIgnoreBatteryOptimizations() {
        val pm = getSystemService(PowerManager::class.java)
        if (pm.isIgnoringBatteryOptimizations(packageName)) {
            openSettings(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
        } else {
            openSettings(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName"))
        }
    }

    private fun openSettings(action: String, data: Uri? = null) =
        openIntent(Intent(action).apply { if (data != null) this.data = data })

    private fun openNotificationSettings() = openIntent(
        Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
    )

    /** Se la schermata non esiste sul telefono, le Impostazioni generali. */
    private fun openIntent(intent: Intent) {
        try {
            startActivity(intent)
        } catch (e: ActivityNotFoundException) {
            startActivity(Intent(Settings.ACTION_SETTINGS))
        }
    }

    // ---------- Stato servizio ----------

    /**
     * Snackbar con azione (Piano N° 60) ancorata sopra la barra fissa ([UiNotices]):
     * una alla volta, chiusa in [onPause], nessun annuncio TalkBack aggiuntivo.
     */
    private fun showActionSnackbar(plan: SnackbarPlan, messageRes: Int, onAction: () -> Unit) {
        notices.showAction(plan, getString(messageRes), onAction = onAction)
    }

    /** Avviso informativo (Piano N° 60) al posto di un Toast. */
    private fun showInfo(messageRes: Int) = notices.showInfo(getString(messageRes))

    /**
     * Fallimento d'avvio con la schermata in primo piano: «Spotify non risponde · Riprova»,
     * solo al primo fallimento di una serie ([SnackbarPolicy.onAttemptSeqs]: la chiude un
     * successo o «Riprova») e senza togliere una snackbar con azione ancora visibile.
     */
    private fun onAttemptNotice() {
        // Istantanea atomica: numero e nome sono sempre dello stesso fallimento.
        val failure = AttemptNotice.failure
        val notice = SnackbarPolicy.onAttemptSeqs(
            failureSeries, failure.seq, AttemptNotice.successSeq,
        )
        failureSeries = notice.series
        // Contatori aggiornati sempre; fuori dal primo piano (il post può arrivare dopo
        // onPause) l'avviso non compare e resta da mostrare al prossimo fallimento.
        if (!foreground) {
            if (notice.show) failureSeries = SnackbarPolicy.notDisplayed(failureSeries)
            return
        }
        if (!notice.show) return
        val label = failure.appLabel
        val plan = SnackbarPolicy.decide(SnackbarCase.APP_NOT_RESPONDING, changed = true)
        if (label == null || plan == null || !prefs.enabled) {
            failureSeries = SnackbarPolicy.notDisplayed(failureSeries)
            return
        }
        val shown = notices.showAction(
            plan, getString(R.string.snackbar_app_not_responding, label), fromService = true,
        ) {
            failureSeries = SnackbarPolicy.onRetry(failureSeries)
            // Mai riaccendere un servizio fermato nel frattempo.
            restartIfRunning()
        }
        if (!shown) failureSeries = SnackbarPolicy.notDisplayed(failureSeries)
    }

    /** Numero di boot del telefono (-1 = sconosciuto), come nel servizio. */
    private fun bootCount(): Int =
        Settings.Global.getInt(contentResolver, Settings.Global.BOOT_COUNT, -1)

    private fun restartIfRunning() {
        if (prefs.enabled) MusicWatchdogService.start(this, MusicWatchdogService.ACTION_CHECK_NOW)
    }

    /**
     * Avvio del controllo dall'interfaccia, condiviso tra il pulsante
     * Avvia/Ferma della barra in basso e «Avvia controllo e finisci» della prima
     * configurazione (Piano N° 57): richiesta delle notifiche se manca,
     * pause temporanee tolte (si riparte senza pause) e avvio del servizio.
     */
    private fun startServiceFromUi() {
        askNotificationPermission()
        prefs.clearSnooze()
        MusicWatchdogService.start(this)
    }

    /** Pulsante Avvia/Ferma, suo stato per TalkBack e «Controlla ora», subito. */
    private fun refreshControls() {
        toggleButton.text = getString(if (prefs.enabled) R.string.stop_service else R.string.start_service)
        findViewById<Button>(R.id.checkNowButton).isEnabled = prefs.enabled
        // Icona di stato sempre presente nel riquadro in alto (Piano N° 55).
        statusPanel.refreshIcon()
        // Stato del pulsante principale per TalkBack (Piano N° 62): «Ferma controllo, attivo».
        ViewCompat.setStateDescription(
            toggleButton,
            getString(if (prefs.enabled) R.string.state_active else R.string.state_stopped),
        )
    }

    /**
     * Stato a video, subito: a controllo attivo il live in memoria se c'è (può contenere il
     * testo libero sanificato, Piano N° 41 e N° 27), altrimenti il generico persistito in
     * `prefs.lastStatus` ([LiveStatus.display]), senza l'orario [HH:mm:ss] (c'è già la riga
     * dell'ultimo controllo, Piano N° 55). statusText ha la regione live «polite» (Piano
     * N° 62): il testo si riscrive solo se cambia, così un controllo che ripete lo stesso
     * stato con un orario nuovo non viene riannunciato. Annulla l'aggiornamento ritardato.
     */
    private fun refreshStatus() {
        cancelPendingStatusRefresh()
        refreshControls()
        val status = LiveStatus.display(prefs.enabled, prefs.lastStatus)
            .ifBlank { getString(R.string.no_status) }
        val shown = StatusAnnounce.cleaned(
            getString(if (prefs.enabled) R.string.status_running else R.string.status_stopped, status),
        )
        // Descrizione della riga = testo di stato, aggiornata prima del testo (regione live).
        if (statusRow.contentDescription?.toString() != shown) statusRow.contentDescription = shown
        if (statusText.text.toString() != shown) statusText.text = shown
    }

    /**
     * Aggiornamento del testo di stato dopo [StatusAnnounce.ENABLED_ANNOUNCE_DELAY_MS], per i
     * cambi col dettaglio ancora vecchio; uno stato nuovo prima lo annulla ([refreshStatus]).
     * Se nessuno stato nuovo arriva («Ferma» da app o riquadro) si mostra comunque.
     */
    private fun scheduleStatusRefresh() {
        cancelPendingStatusRefresh()
        val refresh = Runnable {
            pendingStatusRefresh = null
            refreshStatus()
        }
        pendingStatusRefresh = refresh
        statusText.postDelayed(refresh, StatusAnnounce.ENABLED_ANNOUNCE_DELAY_MS)
    }

    private fun cancelPendingStatusRefresh() {
        val pending = pendingStatusRefresh ?: return
        statusText.removeCallbacks(pending)
        pendingStatusRefresh = null
    }

    private companion object {
        /**
         * Errore di un'azione rinviata compiuta senza schermata in primo piano ([reportError]),
         * mostrato alla riapertura: vive con il processo, anche se l'attività viene distrutta.
         */
        var deferredError: CharSequence? = null

        /** Passo della prima configurazione in savedInstanceState (Piano N° 57): nome dell'enum. */
        const val KEY_FIRST_RUN_STEP = "first_run_step"

        /** Id stabili delle sezioni espanse in savedInstanceState (Piano N° 59). */
        const val KEY_EXPANDED_SECTIONS = "expanded_sections"

        /** Bozza pagina non salvata a rotazione (Piano N° 33): chiave app e testo, solo bundle. */
        const val KEY_BROWSER_URL_DRAFT_KEY = "browser_url_draft_key"
        const val KEY_BROWSER_URL_DRAFT_TEXT = "browser_url_draft_text"

    }
}

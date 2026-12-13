package com.alwaysmu.app

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat

/**
 * Schermata «Prova app» (Piano N° 21, fase B), non esportata: prova reale dei metodi del
 * punto 9 per l'app ricevuta da «Prova questa app» ([EXTRA_PACKAGE]). Passi, tetti, esiti e
 * annullamento sono in [MethodTrialPolicy]; qui solo la regia sul thread principale.
 *
 * Per ogni passo: pausa e attesa che la musica si fermi, chiusura dell'app nella fase «app
 * chiusa» ([MusicController.killBackgroundProcesses]), volume al valore scelto per l'uscita
 * attiva, comando, lettura ogni [MethodTrialPolicy.POLL_MS] fino alla prima nota o al tetto.
 * Mai in chiamata o suoneria: la prova non parte e, se la chiamata arriva, si ferma subito con
 * la musica in pausa. Si ferma anche al cambio d'uscita e con «Annulla». Il servizio di
 * controllo resta in pausa ([TrialGate]) e alla fine riparte con un controllo subito. I verdetti
 * vanno nelle statistiche del punto 9 (`method_stats`), i risultati in `trial_results`.
 */
class AppTrialActivity : AppCompatActivity() {

    private lateinit var prefs: Prefs
    private lateinit var music: MusicController
    private lateinit var startButton: Button
    private lateinit var cancelButton: Button
    private lateinit var exportButton: Button
    private lateinit var status: TextView
    private lateinit var rows: LinearLayout
    private lateinit var closePanel: View

    private val handler = Handler(Looper.getMainLooper())

    private var pkg: String? = null
    private var label: String = ""

    private var running = false
    private var userCancelled = false
    private var steps: List<TrialStep> = emptyList()
    private val results = mutableListOf<TrialResult>()
    private var startOutput: Pair<OutputKind, DeviceKey?>? = null

    /** Sessioni visibili (completa con accesso alle notifiche): la musica si attribuisce all'app. */
    private var sessionsVisible = false

    /** Ripresa rifiutata o apertura respinta in questo passo: nessuna musica, senza aspettare il tetto. */
    private var stepFailed = false

    /** Schermata davanti (tra onResume e onPause). */
    private var resumed = false

    /** Passo successivo in attesa del ritorno davanti dopo L, -1 = nessuno. */
    private var awaitingReturnIndex = -1

    /** Passo «app chiusa» in attesa che l'utente chiuda l'app a mano (da Android 14), -1 = nessuno. */
    private var waitingCloseIndex = -1

    /** Inizio della richiesta di chiusura a mano e ultimo onPause (elapsedRealtime, 0 = davanti). */
    private var closeAskedAt = 0L
    private var pausedAt = 0L

    /**
     * Durante l'attesa della chiusura a mano, ogni secondo: annullamento e tetto
     * ([MethodTrialPolicy.closeWait]); la pausa del servizio si rinnova solo dentro il tetto.
     */
    private val closeWatch = object : Runnable {
        override fun run() {
            if (!running || checkCancel()) return
            val now = SystemClock.elapsedRealtime()
            val away = if (resumed || pausedAt == 0L) 0L else now - pausedAt
            if (MethodTrialPolicy.closeWait(now - closeAskedAt, resumed, away) == CloseWait.STOP) {
                finishTrial(TrialCancel.CLOSE_TIMEOUT)
                return
            }
            TrialGate.start(now)
            handler.postDelayed(this, MethodTrialPolicy.CLOSE_WATCH_MS)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_app_trial)
        setTitle(R.string.trial_title)
        prefs = Prefs(this)
        music = MusicController(this)
        startButton = findViewById(R.id.trialStartButton)
        cancelButton = findViewById(R.id.trialCancelButton)
        exportButton = findViewById(R.id.trialExportButton)
        status = findViewById(R.id.trialStatus)
        rows = findViewById(R.id.trialResultRows)
        closePanel = findViewById(R.id.trialClosePanel)
        findViewById<Button>(R.id.trialCloseSettingsButton).setOnClickListener { openAppSettings() }
        findViewById<Button>(R.id.trialCloseDoneButton).setOnClickListener { closeDone() }
        applyInsets()
        ViewCompat.setAccessibilityHeading(findViewById(R.id.trialTitle), true)
        ViewCompat.setAccessibilityHeading(findViewById(R.id.trialResultsHeading), true)
        // Solo un pacchetto valido e diverso da AlwaysMu: l'attività non è esportata, ma si controlla lo stesso.
        pkg = intent.getStringExtra(EXTRA_PACKAGE)
            ?.takeIf { MethodStatsCodec.isValidPackage(it) && it != packageName }
        label = intent.getStringExtra(EXTRA_LABEL)?.takeIf { it.isNotBlank() } ?: pkg.orEmpty()
        renderTarget()
        startButton.setOnClickListener { startTrial() }
        cancelButton.setOnClickListener {
            userCancelled = true
            checkCancel()
        }
        exportButton.setOnClickListener { export() }
        renderSaved()
    }

    override fun onResume() {
        super.onResume()
        resumed = true
        pausedAt = 0L
        // Tornata davanti dopo l'apertura dell'app: la sequenza prosegue subito.
        if (running && awaitingReturnIndex >= 0) handler.post { awaitReturn() }
    }

    override fun onPause() {
        resumed = false
        pausedAt = SystemClock.elapsedRealtime()
        super.onPause()
    }

    override fun onDestroy() {
        // Schermata chiusa durante la prova: si ferma come con «Annulla», risultati parziali salvati.
        if (running) {
            userCancelled = true
            finishTrial(TrialCancel.USER)
        }
        handler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    private fun applyInsets() {
        val root = findViewById<View>(R.id.trialRoot)
        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout(),
            )
            v.setPadding(bars.left, bars.top, bars.right, 0)
            findViewById<View>(R.id.trialScroll).setPadding(0, 0, 0, bars.bottom)
            insets
        }
    }

    private fun renderTarget() {
        val target = findViewById<TextView>(R.id.trialTarget)
        val note = findViewById<TextView>(R.id.trialAppNote)
        val p = pkg
        if (p == null) {
            target.text = getString(R.string.trial_no_app)
            note.visibility = View.GONE
            startButton.isEnabled = false
            return
        }
        target.text = if (label != p) getString(R.string.compat_target, label, p) else p
        val noteRes = when (p) {
            YOUTUBE_MUSIC_PACKAGE -> R.string.trial_note_youtube_music
            CompatibilityPolicy.BRAVE_PACKAGE -> R.string.trial_note_brave
            else -> 0
        }
        if (noteRes != 0) {
            note.text = getString(noteRes)
            note.visibility = View.VISIBLE
        } else {
            note.visibility = View.GONE
        }
        startButton.isEnabled = true
    }

    // ---------- Sequenza ----------

    private fun startTrial() {
        val p = pkg ?: return
        if (running) return
        if (music.isInCall()) {
            status.text = getString(R.string.trial_refused_call)
            return
        }
        running = true
        userCancelled = false
        results.clear()
        steps = MethodTrialPolicy.steps(BuildConfig.HAS_MEDIA_LISTENER, music.hasSessionFor(p))
        sessionsVisible = sessionsVisibleNow()
        startOutput = outputNow()
        TrialGate.start(SystemClock.elapsedRealtime())
        // Un controllo subito: il servizio vede la pausa e annulla un tentativo in corso.
        if (prefs.enabled) MusicWatchdogService.start(this, MusicWatchdogService.ACTION_CHECK_NOW)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        startButton.isEnabled = false
        exportButton.isEnabled = false
        cancelButton.isEnabled = true
        rows.removeAllViews()
        runStep(0)
    }

    private fun runStep(index: Int) {
        if (!running || checkCancel()) return
        if (index >= steps.size) {
            finishTrial(null)
            return
        }
        val step = steps[index]
        // Una prova con chiusure a mano può durare più di 10 minuti: la pausa del servizio si rinnova.
        TrialGate.start(SystemClock.elapsedRealtime())
        status.text = getString(
            R.string.trial_step, index + 1, steps.size, getString(methodRes(step.method)), getString(phaseRes(step.phase)),
        )
        music.pausePlayback(pkg)
        awaitStopped(SystemClock.elapsedRealtime()) {
            // Musica ancora accesa dopo la pausa: il passo non si può attribuire, nessun comando.
            val notAttributable = MethodTrialPolicy.afterStopWait(music.isLocalMusicActive())
            if (notAttributable != null) record(index, TrialResult(step, notAttributable)) else prepare(index)
        }
    }

    /** Dopo la pausa aspetta che la musica si fermi, al massimo [MethodTrialPolicy.STOP_WAIT_MS]. */
    private fun awaitStopped(since: Long, then: () -> Unit) {
        if (!running || checkCancel()) return
        val waited = SystemClock.elapsedRealtime() - since
        if (!music.isLocalMusicActive() || waited >= MethodTrialPolicy.STOP_WAIT_MS) {
            then()
        } else {
            handler.postDelayed({ awaitStopped(since, then) }, MethodTrialPolicy.POLL_MS)
        }
    }

    /**
     * Chiusura prima di un passo «app chiusa»: fino ad Android 13 in automatico, da Android 14
     * ([MethodTrialPolicy.closeMode]) la prova si ferma e chiede di chiuderla a mano.
     */
    private fun prepare(index: Int) {
        val p = pkg ?: return
        if (steps[index].phase != TrialPhase.CLOSED) {
            handler.postDelayed({ send(index, TrialClose.NONE) }, MethodTrialPolicy.SETTLE_MS)
            return
        }
        when (MethodTrialPolicy.closeMode(Build.VERSION.SDK_INT)) {
            TrialClose.MANUAL -> askClose(index)
            else -> {
                music.killBackgroundProcesses(p)
                handler.postDelayed({ send(index, TrialClose.AUTO) }, MethodTrialPolicy.SETTLE_MS)
            }
        }
    }

    private fun askClose(index: Int) {
        waitingCloseIndex = index
        closeAskedAt = SystemClock.elapsedRealtime()
        status.text = getString(R.string.trial_close_prompt)
        closePanel.visibility = View.VISIBLE
        // In attesa dell'utente lo schermo può spegnersi.
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        handler.post(closeWatch)
    }

    private fun openAppSettings() {
        val p = pkg ?: return
        try {
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", p, null)))
        } catch (_: Exception) {
            // Impostazioni non disponibili: l'utente può chiudere l'app da sé e toccare «Fatto».
        }
    }

    /** «Fatto»: l'utente dice di aver chiuso l'app; la prova prosegue col passo in attesa. */
    private fun closeDone() {
        val index = waitingCloseIndex
        val p = pkg ?: return
        if (index < 0 || !running || checkCancel()) return
        // Nella completa una sessione ancora presente vuol dire app non chiusa: il pannello resta.
        if (!MethodTrialPolicy.doneAccepted(sessionsVisible, sessionsVisible && music.hasSessionFor(p))) {
            status.text = getString(R.string.trial_close_still_open)
            return
        }
        hideClosePanel()
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        handler.postDelayed({ send(index, TrialClose.MANUAL) }, MethodTrialPolicy.SETTLE_MS)
    }

    private fun hideClosePanel() {
        waitingCloseIndex = -1
        handler.removeCallbacks(closeWatch)
        closePanel.visibility = View.GONE
    }

    private fun send(index: Int, close: TrialClose) {
        val p = pkg ?: return
        // Chiamata o suoneria controllate qui, nello stesso giro del comando: mai musica in chiamata.
        if (!running || checkCancel()) return
        val step = steps[index]
        stepFailed = false
        // Musica partita durante l'attesa di «Fatto» o della chiusura: non attribuibile, nessun comando.
        val notAttributable = MethodTrialPolicy.beforeCommand(music.isLocalMusicActive())
        if (notAttributable != null) {
            record(index, TrialResult(step, notAttributable, close = close))
            return
        }
        val sent = dispatch(p, step.method)
        if (!sent) {
            record(index, TrialResult(step, TrialOutcome.UNAVAILABLE, close = close))
            return
        }
        poll(index, SystemClock.elapsedRealtime(), close)
    }

    /** Volume scelto e comando del metodo; false se il metodo non c'è per questa app ora. */
    private fun dispatch(p: String, method: StartMethod): Boolean {
        val browserTarget = if (method == StartMethod.BROWSER) music.browserTargets(p).firstOrNull() else null
        val available = when (method) {
            StartMethod.SESSION -> music.hasSessionFor(p)
            StartMethod.BROWSER -> browserTarget != null
            StartMethod.APP_BUTTON -> PlayMethod.APP_BUTTON in music.availablePlayMethods(p)
            StartMethod.SYSTEM_KEY -> true
            StartMethod.LAUNCH -> music.hasLaunchIntent(p)
            StartMethod.NOTIFICATION -> false
        }
        if (!available) return false
        music.applyVolume(chosenVolume())
        return when (method) {
            StartMethod.SESSION -> music.sendPlay(p, PlayMethod.SESSION)
            StartMethod.BROWSER -> {
                music.resumeViaBrowser(
                    browserTarget ?: return false,
                    BrowserResume.CONNECT_TIMEOUT_MS,
                    // Il collegamento arriva dopo: mai play se nel frattempo è arrivata una
                    // chiamata, è cambiata l'uscita o la prova è finita.
                    decide = {
                        MethodTrialPolicy.connectDecision(running, music.isInCall(), outputNow() != startOutput)
                    },
                    onResult = { outcome, _ ->
                        if (outcome != BrowserOutcome.PLAY_SENT && outcome != BrowserOutcome.NO_PLAY_NEEDED) {
                            stepFailed = true
                        }
                    },
                )
                true
            }
            StartMethod.APP_BUTTON -> music.sendPlay(p, PlayMethod.APP_BUTTON)
            StartMethod.SYSTEM_KEY -> music.sendPlay(p, PlayMethod.SYSTEM_KEY)
            // Apertura rifiutata da Android: il metodo è stato provato e non ha funzionato.
            StartMethod.LAUNCH -> {
                if (music.launchApp(p) == LaunchDispatch.FAILED) stepFailed = true
                true
            }
            StartMethod.NOTIFICATION -> false
        }
    }

    private fun poll(index: Int, sentAt: Long, close: TrialClose) {
        if (!running || checkCancel()) return
        val elapsed = SystemClock.elapsedRealtime() - sentAt
        val outcome = MethodTrialPolicy.observe(
            elapsedMs = elapsed,
            musicActive = music.isLocalMusicActive(),
            sessionsVisible = sessionsVisible,
            playingPkgs = if (sessionsVisible) music.playingPackages() else emptySet(),
            target = pkg ?: return,
            failed = stepFailed,
        )
        if (outcome == null) {
            handler.postDelayed({ poll(index, sentAt, close) }, MethodTrialPolicy.POLL_MS)
            return
        }
        val ms = if (outcome == TrialOutcome.PLAYING) elapsed.coerceIn(0L, MethodTrialPolicy.MAX_WAIT_MS) else null
        record(index, TrialResult(steps[index], outcome, ms, close))
    }

    private fun record(index: Int, result: TrialResult) {
        results.add(result)
        if (result.step.method == StartMethod.BROWSER) music.closeBrowser()
        renderRows(results)
        if (result.step.method == StartMethod.LAUNCH) {
            // L'app aperta è davanti: pausa e ritorno qui prima del passo successivo.
            music.pausePlayback(pkg)
            music.bringOwnActivityToFront(
                Intent(this, AppTrialActivity::class.java).addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT,
                ),
            )
            awaitingReturnIndex = index + 1
            returnSince = SystemClock.elapsedRealtime()
            awaitReturn()
            return
        }
        runStep(index + 1)
    }

    /** Dopo L: prosegue solo con la schermata di nuovo davanti, al massimo dopo 5 s si ferma. */
    private fun awaitReturn() {
        handler.removeCallbacks(returnWatch)
        val next = awaitingReturnIndex
        if (next < 0 || !running || checkCancel()) return
        val waited = SystemClock.elapsedRealtime() - returnSince
        when (MethodTrialPolicy.afterLaunch(resumed, waited, steps.size - next)) {
            AfterLaunch.FINISH -> {
                awaitingReturnIndex = -1
                finishTrial(null)
            }
            AfterLaunch.CONTINUE -> {
                awaitingReturnIndex = -1
                runStep(next)
            }
            AfterLaunch.STOP -> {
                awaitingReturnIndex = -1
                finishTrial(TrialCancel.NOT_RETURNED)
            }
            AfterLaunch.WAIT -> handler.postDelayed(returnWatch, MethodTrialPolicy.POLL_MS)
        }
    }

    /** Inizio dell'attesa del ritorno davanti (elapsedRealtime). */
    private var returnSince = 0L

    private val returnWatch = Runnable { awaitReturn() }

    /** true se la prova si è appena fermata (chiamata, uscita cambiata, «Annulla»). */
    private fun checkCancel(): Boolean {
        if (!running) return true
        val reason = MethodTrialPolicy.cancelReason(
            inCall = music.isInCall(),
            outputChanged = outputNow() != startOutput,
            userCancelled = userCancelled,
        ) ?: return false
        finishTrial(reason)
        return true
    }

    private fun finishTrial(reason: TrialCancel?) {
        if (!running) return
        running = false
        hideClosePanel()
        handler.removeCallbacksAndMessages(null)
        music.closeBrowser()
        music.pausePlayback(pkg)
        TrialGate.stop()
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val all = results + if (reason != null) MethodTrialPolicy.cancelledRest(steps, results.size) else emptyList()
        save(all)
        awaitingReturnIndex = -1
        if (MethodTrialPolicy.checkNowAtEnd(prefs.enabled, resumed)) {
            try {
                MusicWatchdogService.start(this, MusicWatchdogService.ACTION_CHECK_NOW)
            } catch (_: Exception) {
                // Avvio rifiutato da Android: la pausa è già tolta, controlla al prossimo giro.
            }
        }
        status.text = getString(
            when (reason) {
                TrialCancel.CALL -> R.string.trial_cancelled_call
                TrialCancel.OUTPUT_CHANGED -> R.string.trial_cancelled_output
                TrialCancel.USER -> R.string.trial_cancelled_user
                TrialCancel.NOT_RETURNED -> R.string.trial_cancelled_not_returned
                TrialCancel.CLOSE_TIMEOUT -> R.string.trial_cancelled_close_timeout
                null -> if (all.any { it.outcome == TrialOutcome.PLAYING }) R.string.trial_done else R.string.trial_done_none
            },
        )
        startButton.isEnabled = pkg != null
        cancelButton.isEnabled = false
        exportButton.isEnabled = true
        renderRows(all)
        startButton.requestFocus()
    }

    /** Verdetti nelle statistiche del punto 9 e risultati nella tabella, solo se c'è un esito vero. */
    private fun save(all: List<TrialResult>) {
        val p = pkg ?: return
        if (MethodTrialPolicy.verdicts(all, sessionsVisible).isNotEmpty()) {
            val book = MethodStatsCodec.parse(prefs.methodStatsRaw)
            prefs.methodStatsRaw = MethodStatsCodec.write(
                MethodStatsCodec.put(book, p, MethodTrialPolicy.applyToStats(book[p], all, sessionsVisible)),
            )
        }
        if (all.any { it.outcome != TrialOutcome.CANCELLED }) {
            val entries = TrialResultCodec.put(
                TrialResultCodec.parse(prefs.trialResultsRaw), p, System.currentTimeMillis(), all,
            )
            prefs.trialResultsRaw = TrialResultCodec.write(entries)
        }
    }

    // ---------- Volume e uscita ----------

    private fun outputNow(): Pair<OutputKind, DeviceKey?> {
        val kind = music.currentOutputKind()
        return kind to music.activeOutputKey(kind, null)
    }

    /** Volume scelto per l'uscita attiva: regola «per dispositivo, altrimenti globale», tetto compreso. */
    private fun chosenVolume(): Int {
        val key = startOutput?.second
        val global = GlobalSettings(
            appKey = prefs.selectedApp.key,
            volumePercent = prefs.volumePercent,
            enforceVolume = prefs.enforceVolume,
            graceSeconds = prefs.connectGraceSeconds,
            speakerEnabled = prefs.startOutput == OutputSetting.ALSO_SPEAKER,
            openAppFirst = prefs.openAppFirst,
        )
        return DeviceProfiles.resolve(
            DeviceProfiles.find(DeviceProfileCodec.parse(prefs.deviceProfilesRaw), key), key, global,
        ).volumePercent
    }

    // ---------- Risultati ----------

    private fun renderSaved() {
        val p = pkg ?: run {
            renderRows(emptyList())
            return
        }
        renderRows(TrialResultCodec.parse(prefs.trialResultsRaw).filter { it.pkg == p }.map { it.result })
    }

    private fun renderRows(list: List<TrialResult>) {
        rows.removeAllViews()
        if (list.isEmpty()) {
            rows.addView(rowView(getString(R.string.trial_results_empty)))
            exportButton.isEnabled = false
            return
        }
        if (!running) exportButton.isEnabled = true
        val visible = if (running) sessionsVisible else sessionsVisibleNow()
        for (m in MethodTrialPolicy.METHODS) {
            val closed = list.lastOrNull { it.step.method == m && it.step.phase == TrialPhase.CLOSED }
            val bg = list.lastOrNull { it.step.method == m && it.step.phase == TrialPhase.BACKGROUND }
            if (closed == null && bg == null) continue
            rows.addView(
                rowView(
                    getString(
                        R.string.trial_row, getString(methodRes(m)), closeText(closed), outcomeText(closed), outcomeText(bg),
                    ),
                ),
            )
            // Nella standard il tasto di sistema va all'ultima app che ha suonato: si mostra, non conta.
            if (m == StartMethod.SYSTEM_KEY && !visible) rows.addView(rowView(getString(R.string.trial_note_system_key)))
        }
    }

    private fun rowView(text: String): TextView = TextView(this).apply {
        this.text = text
        textSize = 14f
        setPadding(0, dp(6), 0, dp(6))
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun closeText(r: TrialResult?): String = getString(
        when (r?.close) {
            TrialClose.AUTO -> R.string.trial_close_auto
            TrialClose.MANUAL -> R.string.trial_close_manual
            TrialClose.NONE, null -> R.string.trial_close_none
        },
    )

    private fun outcomeText(r: TrialResult?): String = when (r?.outcome) {
        null -> getString(R.string.trial_outcome_not_tried)
        TrialOutcome.PLAYING -> getString(R.string.trial_outcome_playing, r.firstNoteMs ?: 0L)
        TrialOutcome.NO_MUSIC -> getString(R.string.trial_outcome_no_music)
        TrialOutcome.UNAVAILABLE -> getString(R.string.trial_outcome_unavailable)
        TrialOutcome.CANCELLED -> getString(R.string.trial_outcome_cancelled)
        TrialOutcome.NOT_ATTRIBUTABLE -> getString(R.string.trial_outcome_not_attributable)
    }

    /** Condivide la tabella Markdown di tutte le app provate, per docs/compatibilita.md. */
    private fun export() {
        val entries = TrialResultCodec.parse(prefs.trialResultsRaw)
        if (entries.isEmpty()) return
        val text = TrialTable.markdown(entries, sessionsVisibleNow()) { p -> labelFor(p) }
        val send = Intent(Intent.ACTION_SEND)
            .setType("text/plain")
            .putExtra(Intent.EXTRA_SUBJECT, getString(R.string.trial_export_subject))
            .putExtra(Intent.EXTRA_TEXT, text)
        try {
            startActivity(Intent.createChooser(send, getString(R.string.trial_export)))
        } catch (_: Exception) {
            // Nessuna app per condividere: niente da fare.
        }
    }

    /** Completa con accesso alle notifiche: AlwaysMu vede quale app suona. */
    private fun sessionsVisibleNow(): Boolean = BuildConfig.HAS_MEDIA_LISTENER && music.hasNotificationAccess()

    private fun labelFor(p: String): String = MusicApp.findKnown(p)?.label ?: try {
        packageManager.getApplicationLabel(packageManager.getApplicationInfo(p, 0)).toString()
    } catch (_: Exception) {
        p
    }

    private fun methodRes(m: StartMethod): Int = when (m) {
        StartMethod.SESSION -> R.string.method_session
        StartMethod.NOTIFICATION -> R.string.method_notification
        StartMethod.BROWSER -> R.string.method_browser
        StartMethod.APP_BUTTON -> R.string.method_app_button
        StartMethod.SYSTEM_KEY -> R.string.method_system_key
        StartMethod.LAUNCH -> R.string.method_launch
    }

    private fun phaseRes(phase: TrialPhase): Int = when (phase) {
        TrialPhase.CLOSED -> R.string.trial_phase_closed
        TrialPhase.BACKGROUND -> R.string.trial_phase_background
    }

    companion object {
        const val EXTRA_PACKAGE = "com.alwaysmu.app.extra.TRIAL_PACKAGE"
        const val EXTRA_LABEL = "com.alwaysmu.app.extra.TRIAL_LABEL"
        private const val YOUTUBE_MUSIC_PACKAGE = "com.google.android.apps.youtube.music"

        fun intent(context: Context, pkg: String, label: String?): Intent =
            Intent(context, AppTrialActivity::class.java)
                .putExtra(EXTRA_PACKAGE, pkg)
                .putExtra(EXTRA_LABEL, label)
    }
}

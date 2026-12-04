package com.alwaysmu.app

import android.Manifest
import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import android.view.View
import android.view.inputmethod.InputMethodManager
import androidx.appcompat.app.AlertDialog
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.google.android.material.textfield.MaterialAutoCompleteTextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import java.time.ZoneId

class MainActivity : AppCompatActivity() {

    private lateinit var prefs: Prefs
    private lateinit var music: MusicController

    private lateinit var appMenu: MaterialAutoCompleteTextView
    private lateinit var appMenuNote: TextView
    private lateinit var playPauseFallback: CheckBox
    private lateinit var volumeLabel: TextView
    private lateinit var volumeBar: SeekBar
    private lateinit var enforceVolume: CheckBox
    private lateinit var keepAwake: CheckBox
    private lateinit var toggleButton: Button
    private lateinit var statusText: TextView
    private lateinit var notifAccessButton: Button
    private lateinit var overlayButton: Button
    private lateinit var batteryButton: Button
    private lateinit var methodSummary: TextView

    private val requestNotifications =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    private val prefListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == Prefs.KEY_STATUS || key == Prefs.KEY_ENABLED) runOnUiThread { refreshStatus() }
        if (key == Prefs.KEY_METHOD_STATS) runOnUiThread { refreshMethodSummary() }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        prefs = Prefs(this)
        music = MusicController(this)

        appMenu = findViewById(R.id.appMenu)
        appMenuNote = findViewById(R.id.appMenuNote)
        playPauseFallback = findViewById(R.id.playPauseFallback)
        applyInsets()
        volumeLabel = findViewById(R.id.volumeLabel)
        volumeBar = findViewById(R.id.volumeBar)
        enforceVolume = findViewById(R.id.enforceVolume)
        keepAwake = findViewById(R.id.keepAwake)
        toggleButton = findViewById(R.id.toggleButton)
        statusText = findViewById(R.id.statusText)
        notifAccessButton = findViewById(R.id.notifAccessButton)
        overlayButton = findViewById(R.id.overlayButton)
        batteryButton = findViewById(R.id.batteryButton)
        methodSummary = findViewById(R.id.methodSummary)

        setupAppChoice()
        setupVolume()

        setupInterval()
        setupStartOutput()
        setupAutoPause()
        setupGrace()

        findViewById<CheckBox>(R.id.openAppFirst).apply {
            isChecked = prefs.openAppFirst
            setOnCheckedChangeListener { _, checked -> prefs.openAppFirst = checked }
        }

        keepAwake.isChecked = prefs.keepAwake
        keepAwake.setOnCheckedChangeListener { _, checked -> prefs.keepAwake = checked }

        toggleButton.setOnClickListener {
            if (prefs.enabled) {
                MusicWatchdogService.stop(this)
            } else {
                askNotificationPermission()
                // Avvio dall'app: si riparte senza pause temporanee.
                prefs.clearSnooze()
                MusicWatchdogService.start(this)
            }
            refreshStatus()
        }
        findViewById<Button>(R.id.checkNowButton).setOnClickListener {
            MusicWatchdogService.start(this, MusicWatchdogService.ACTION_CHECK_NOW)
        }

        if (!BuildConfig.HAS_MEDIA_LISTENER) notifAccessButton.visibility = View.GONE
        notifAccessButton.setOnClickListener { openSettings(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS) }
        overlayButton.setOnClickListener {
            openSettings(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName"))
        }
        batteryButton.setOnClickListener { requestIgnoreBatteryOptimizations() }
        findViewById<Button>(R.id.appInfoButton).setOnClickListener {
            openSettings(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName"))
        }

        setupDiagnostics()

        askNotificationPermission()
    }

    override fun onResume() {
        super.onResume()
        prefs.sp.registerOnSharedPreferenceChangeListener(prefListener)
        prefs.diag.registerOnSharedPreferenceChangeListener(prefListener)
        refreshAppList()
        refreshPermissions()
        refreshStatus()
        refreshMethodSummary()
    }

    override fun onPause() {
        prefs.sp.unregisterOnSharedPreferenceChangeListener(prefListener)
        prefs.diag.unregisterOnSharedPreferenceChangeListener(prefListener)
        super.onPause()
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
        }
    }

    /** Ricostruisce il menù a tendina con le app installate e mostra la scelta attuale. */
    private fun refreshAppList() {
        val selected = prefs.selectedApp
        val (installed, missing) = MusicApp.KNOWN.partition { it.isInstalled(packageManager) }
        val entries = mutableListOf<MusicApp?>()
        entries += installed
        if (installed.none { it.key == selected.key }) entries += selected
        entries += null
        menuEntries = entries

        val labels = entries.map { app ->
            when {
                app == null -> getString(R.string.other_app)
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
        refreshPlayPauseFallback()
        // L'attesa dopo la connessione dipende dall'app scelta.
        refreshGraceLabel()
        refreshMethodSummary()
    }

    /** «Tasto di riserva PLAY_PAUSE»: opzione dell'app scelta, aggiornata quando cambia l'app. */
    private fun refreshPlayPauseFallback() {
        val key = prefs.selectedApp.key
        playPauseFallback.setOnCheckedChangeListener(null)
        playPauseFallback.isChecked = prefs.playPauseFallback(key)
        playPauseFallback.setOnCheckedChangeListener { _, checked -> prefs.setPlayPauseFallback(key, checked) }
    }

    /** Elenco di tutte le app installate, per scegliere un'app non presente nella lista. */
    private fun pickOtherApp() {
        val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val apps = packageManager.queryIntentActivities(launcher, 0)
            .map { it.activityInfo.packageName to it.loadLabel(packageManager).toString() }
            .filter { it.first != packageName }
            .distinctBy { it.first }
            .sortedBy { it.second.lowercase() }
        AlertDialog.Builder(this)
            .setTitle(R.string.other_app_title)
            .setItems(apps.map { it.second }.toTypedArray()) { _, which ->
                val (pkg, label) = apps[which]
                prefs.selectedApp = MusicApp.findKnown(pkg) ?: MusicApp(label, listOf(pkg))
                restartIfRunning()
                refreshAppList()
            }
            .setOnCancelListener { refreshAppList() }
            .show()
    }

    /** Android 15 disegna l'app sotto barra di stato e di navigazione: lasciamo lo spazio giusto. */
    private fun applyInsets() {
        val root = findViewById<View>(R.id.root)
        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            v.setPadding(bars.left, bars.top, bars.right, 0)
            findViewById<View>(R.id.scroll).setPadding(0, 0, 0, bars.bottom)
            insets
        }
    }

    // ---------- Intervallo ----------

    private fun setupInterval() {
        val label = findViewById<TextView>(R.id.intervalLabel)
        val input = findViewById<EditText>(R.id.intervalInput)
        fun show() {
            label.text = getString(R.string.interval_label, Prefs.formatInterval(prefs.intervalSeconds))
            input.setText(prefs.intervalSeconds.toString())
        }
        show()
        input.setOnEditorActionListener { _, _, _ ->
            findViewById<Button>(R.id.intervalButton).performClick()
            true
        }
        findViewById<Button>(R.id.intervalButton).setOnClickListener {
            val v = input.text.toString().trim().toIntOrNull()
            if (v == null || v < Prefs.MIN_INTERVAL_S || v > Prefs.MAX_INTERVAL_S) {
                Toast.makeText(this, R.string.interval_invalid, Toast.LENGTH_LONG).show()
                show()
                return@setOnClickListener
            }
            prefs.intervalSeconds = v
            show()
            hideKeyboard(input)
            Toast.makeText(this, getString(R.string.interval_saved, Prefs.formatInterval(v)), Toast.LENGTH_SHORT).show()
            restartIfRunning()
        }
    }

    // ---------- Uscita audio ----------

    private fun setupStartOutput() {
        val group = findViewById<RadioGroup>(R.id.startOutputGroup)
        // Stato iniziale prima del listener, così non riavvia il servizio all'apertura.
        group.check(
            if (prefs.startOutput == OutputSetting.ALSO_SPEAKER) R.id.startOutputAny else R.id.startOutputExternal
        )
        group.setOnCheckedChangeListener { _, checkedId ->
            prefs.startOutput =
                if (checkedId == R.id.startOutputAny) OutputSetting.ALSO_SPEAKER else OutputSetting.EXTERNAL_ONLY
            restartIfRunning()
        }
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
                Toast.makeText(this, R.string.auto_pause_invalid, Toast.LENGTH_LONG).show()
                show()
                return@setOnClickListener
            }
            prefs.autoPauseMinutes = v
            show()
            hideKeyboard(input)
            Toast.makeText(this, getString(R.string.auto_pause_saved, describe(v)), Toast.LENGTH_SHORT).show()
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
                Toast.makeText(this, R.string.grace_invalid, Toast.LENGTH_LONG).show()
                show()
                return@setOnClickListener
            }
            prefs.connectGraceSeconds = v
            show()
            hideKeyboard(input)
            Toast.makeText(this, getString(R.string.grace_saved, describeGrace()), Toast.LENGTH_SHORT).show()
        }
    }

    /** Attesa effettiva per l'app scelta (con Spotify e 0 s: 10 s). */
    private fun describeGrace(): String {
        val ms = ConnectGrace.effectiveGraceMs(
            prefs.connectGraceSeconds, prefs.selectedApp.installedOrAllPackages(packageManager)
        )
        val seconds = (ms / 1000).toInt()
        return if (seconds == 0) getString(R.string.grace_off) else Prefs.formatInterval(seconds)
    }

    /** Anche quando cambia l'app scelta. */
    private fun refreshGraceLabel() {
        findViewById<TextView>(R.id.graceLabel).text = getString(R.string.grace_label, describeGrace())
    }

    /** Chiude la tastiera e toglie il cursore dal campo dei secondi. */
    private fun hideKeyboard(field: View) {
        getSystemService(InputMethodManager::class.java)?.hideSoftInputFromWindow(field.windowToken, 0)
        field.clearFocus()
        findViewById<View>(R.id.root).requestFocus()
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
        findViewById<Button>(R.id.diagResetButton).setOnClickListener {
            AlertDialog.Builder(this)
                .setMessage(R.string.diag_reset_confirm)
                .setPositiveButton(R.string.diag_reset_ok) { _, _ ->
                    prefs.clearDiagnostics(System.currentTimeMillis())
                    Toast.makeText(this, R.string.diag_reset_done, Toast.LENGTH_SHORT).show()
                    refreshMethodSummary()
                }
                .setNegativeButton(R.string.diag_reset_cancel, null)
                .show()
        }
    }

    /** Metodo ricordato per l'app scelta, se installata. */
    private fun refreshMethodSummary() {
        if (!prefs.methodMemory) {
            methodSummary.text = getString(R.string.method_summary_off)
            return
        }
        val app = prefs.selectedApp
        val summary = app.installedPackage(packageManager)?.let {
            MethodRanker.summary(MethodStatsCodec.parse(prefs.methodStatsRaw)[it])
        }
        methodSummary.text = if (summary == null) getString(R.string.method_summary_none, app.label)
        else getString(R.string.method_summary, app.label, methodName(summary.method), summary.ok, summary.total)
    }

    private fun methodName(m: StartMethod): String = getString(
        when (m) {
            StartMethod.SESSION -> R.string.method_session
            StartMethod.BROWSER -> R.string.method_browser
            StartMethod.APP_BUTTON -> R.string.method_app_button
            StartMethod.SYSTEM_KEY -> R.string.method_system_key
            StartMethod.LAUNCH -> R.string.method_launch
        }
    )

    /** Registro in una finestra scorrevole, con Copia e Condividi (nessun permesso); vuoto: solo Chiudi. */
    private fun showLog() {
        val events = EventLog.parse(prefs.eventLogRaw)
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
                    Toast.makeText(this, R.string.log_copied, Toast.LENGTH_SHORT).show()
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
            }
            override fun onStartTrackingTouch(sb: SeekBar) {}
            override fun onStopTrackingTouch(sb: SeekBar) {
                prefs.volumePercent = sb.progress
                restartIfRunning()
            }
        })

        enforceVolume.isChecked = prefs.enforceVolume
        enforceVolume.setOnCheckedChangeListener { _, checked -> prefs.enforceVolume = checked }

        findViewById<Button>(R.id.applyVolumeButton).setOnClickListener {
            prefs.volumePercent = volumeBar.progress
            val ok = music.applyVolume(volumeBar.progress)
            val msg = if (ok) getString(R.string.volume_applied, music.currentVolumePercent())
            else getString(R.string.volume_failed)
            Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
        }
    }

    private fun updateVolumeLabel(p: Int) {
        volumeLabel.text = getString(R.string.volume_label, p)
    }

    // ---------- Permessi ----------

    private fun refreshPermissions() {
        notifAccessButton.text = getString(
            if (music.hasNotificationAccess()) R.string.perm_notif_access_ok else R.string.perm_notif_access
        )
        overlayButton.text = getString(
            if (music.canLaunchFromBackground()) R.string.perm_overlay_ok else R.string.perm_overlay
        )
        val pm = getSystemService(PowerManager::class.java)
        batteryButton.text = getString(
            if (pm.isIgnoringBatteryOptimizations(packageName)) R.string.perm_battery_ok else R.string.perm_battery
        )
    }

    private fun askNotificationPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
            != PackageManager.PERMISSION_GRANTED
        ) {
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

    private fun openSettings(action: String, data: Uri? = null) {
        try {
            startActivity(Intent(action).apply { if (data != null) this.data = data })
        } catch (e: ActivityNotFoundException) {
            startActivity(Intent(Settings.ACTION_SETTINGS))
        }
    }

    // ---------- Stato servizio ----------

    private fun restartIfRunning() {
        if (prefs.enabled) MusicWatchdogService.start(this, MusicWatchdogService.ACTION_CHECK_NOW)
    }

    private fun refreshStatus() {
        toggleButton.text = getString(if (prefs.enabled) R.string.stop_service else R.string.start_service)
        val status = prefs.lastStatus.ifBlank { getString(R.string.no_status) }
        statusText.text = getString(
            if (prefs.enabled) R.string.status_running else R.string.status_stopped, status
        )
    }
}

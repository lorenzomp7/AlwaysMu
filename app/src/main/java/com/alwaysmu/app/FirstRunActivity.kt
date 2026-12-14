package com.alwaysmu.app

import android.app.Dialog
import android.content.DialogInterface
import android.content.SharedPreferences
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.google.android.material.progressindicator.LinearProgressIndicator
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout

/**
 * Prima configurazione (Piano N° 57): tre schermate (app musicale, permessi, avvio) in un solo
 * layout, con barra di avanzamento a passi e pulsante principale fisso in basso. Aperta da
 * `MainActivity` alla prima apertura ([FirstRunPolicy.shouldLaunch]); non esportata.
 *
 * Passo 1: campo che apre il pannello di scelta app della voce 63 ([showMainAppPicker]); passo 2:
 * la lista dei permessi della voce 56 ([PermissionPanel]); passo 3: «Avvia AlwaysMu».
 * «Più tardi» (a ogni passo) segna la guida come fatta e chiude senza toccare servizio, pause né
 * impostazioni, e non si ripresenta; «Indietro» al passo 1 chiude senza segnarla. Il passo resta
 * a rotazione (`savedInstanceState`).
 */
class FirstRunActivity : AppCompatActivity() {

    private lateinit var prefs: Prefs
    private lateinit var music: MusicController
    private lateinit var permissions: PermissionPanel

    private var step = FirstRunStep.APP

    /** Avviso breve della scorciatoia (Piano N° 64): snackbar sopra la barra fissa. */
    private var notices: UiNotices? = null

    private lateinit var progressText: TextView
    private lateinit var progressBar: LinearProgressIndicator
    private lateinit var stepTitle: TextView
    private lateinit var body: TextView
    private lateinit var stepApp: View
    private lateinit var stepPermissions: View
    private lateinit var stepStart: View
    private lateinit var appLayout: TextInputLayout
    private lateinit var appField: TextInputEditText
    private lateinit var appNote: TextView
    private lateinit var suggestion: TextView
    private lateinit var summary: TextView
    private lateinit var outputNote: TextView
    private lateinit var primary: Button
    private lateinit var back: Button
    private lateinit var scroll: ScrollView

    /** Pannello di scelta app (Piano N° 63): chiuso in [onDestroy]. */
    private val openDialogs = mutableListOf<DialogInterface>()
    private var appPicker: Dialog? = null

    private val prefListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        // All'ultimo passo il principale diventa «Fatto» se il controllo si avvia dalla pagina principale.
        if (key == Prefs.KEY_ENABLED) runOnUiThread { render() }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
        // Guida già fatta o rimandata (per esempio aperta di nuovo dai recenti): niente da mostrare.
        if (prefs.firstRunSetupDone == true) {
            finish()
            return
        }
        setTitle(R.string.first_run_title)
        setContentView(R.layout.activity_first_run)
        music = MusicController(this)
        // Prima di onStart (vincolo di registerForActivityResult).
        permissions = PermissionPanel(this, prefs, music)
        step = FirstRunPolicy.restore(savedInstanceState?.getString(KEY_STEP))
        applyInsets()

        progressText = findViewById(R.id.firstRunProgress)
        progressBar = findViewById(R.id.firstRunProgressBar)
        stepTitle = findViewById(R.id.firstRunStepTitle)
        body = findViewById(R.id.firstRunBody)
        stepApp = findViewById(R.id.firstRunStepApp)
        stepPermissions = findViewById(R.id.firstRunStepPermissions)
        stepStart = findViewById(R.id.firstRunStepStart)
        appLayout = findViewById(R.id.firstRunAppLayout)
        appField = findViewById(R.id.firstRunApp)
        appNote = findViewById(R.id.firstRunAppNote)
        suggestion = findViewById(R.id.firstRunSuggestion)
        summary = findViewById(R.id.firstRunSummary)
        outputNote = findViewById(R.id.firstRunOutputNote)
        primary = findViewById(R.id.firstRunPrimary)
        back = findViewById(R.id.firstRunBack)
        scroll = findViewById(R.id.firstRunScroll)
        ViewCompat.setAccessibilityHeading(findViewById(R.id.firstRunTitle), true)
        ViewCompat.setAccessibilityHeading(stepTitle, true)

        permissions.bind(findViewById<LinearLayout>(R.id.firstRunPermRows), findViewById(R.id.firstRunPermProgress))
        bindAppField(appLayout, appField) { pickApp() }

        primary.setOnClickListener { onPrimary() }
        back.setOnClickListener { goBack() }
        findViewById<Button>(R.id.firstRunLater).setOnClickListener { later() }
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() = goBack()
        })
        progressBar.max = FirstRunStep.entries.size
        setPaneTitles()
        render()
        if (savedInstanceState == null) {
            ShortcutPolicy.parseNotice(intent.getStringExtra(EXTRA_SHORTCUT_NOTICE))?.let { n ->
                val root = findViewById<View>(R.id.firstRunRoot)
                notices = UiNotices(root, R.id.firstRunBottomBar)
                root.post { notices?.showInfo(getString(n.messageRes)) }
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        // Nome dell'enum: rotazione e ricreazione riprendono dallo stesso passo.
        outState.putString(KEY_STEP, step.name)
    }

    override fun onResume() {
        super.onResume()
        if (!::permissions.isInitialized) return
        prefs.sp.registerOnSharedPreferenceChangeListener(prefListener)
        // Ritorno dalle impostazioni dei permessi: stato e testi dai valori freschi.
        permissions.refresh()
        render()
    }

    override fun onPause() {
        notices?.onPause()
        if (::permissions.isInitialized) prefs.sp.unregisterOnSharedPreferenceChangeListener(prefListener)
        super.onPause()
    }

    override fun onDestroy() {
        // Niente finestra appesa all'attività chiusa; un caricamento ancora in corso non la riapre.
        openDialogs.toList().forEach { it.dismiss() }
        openDialogs.clear()
        super.onDestroy()
    }

    /** Come in `MainActivity`: lo spazio per barre di sistema e tastiera, con il pulsante fisso sopra. */
    private fun applyInsets() {
        val root = findViewById<View>(R.id.firstRunRoot)
        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout(),
            )
            val ime = insets.getInsets(WindowInsetsCompat.Type.ime())
            v.setPadding(bars.left, bars.top, bars.right, maxOf(bars.bottom, ime.bottom))
            insets
        }
    }

    private fun onPrimary() {
        when (FirstRunPolicy.primary(step, prefs.enabled)) {
            FirstRunPrimary.NEXT -> {
                step = FirstRunPolicy.next(step)
                scroll.scrollTo(0, 0)
                render()
            }
            FirstRunPrimary.START -> {
                // Come il pulsante Avvia della pagina principale; lo stato nuovo lo mostra lei.
                prefs.firstRunSetupDone = true
                permissions.startControlFromUi()
                finish()
            }
            FirstRunPrimary.DONE -> {
                prefs.firstRunSetupDone = true
                finish()
            }
        }
    }

    /** «Indietro» (pulsante e gesto): passo precedente; dal primo chiude la guida senza segnarla. */
    private fun goBack() {
        val previous = FirstRunPolicy.back(step)
        if (previous == null) {
            finish()
            return
        }
        step = previous
        scroll.scrollTo(0, 0)
        render()
    }

    /** «Più tardi»: segna la guida come fatta e chiude, senza toccare nient'altro. */
    private fun later() {
        prefs.firstRunSetupDone = true
        finish()
    }

    /** Pannello di scelta app (Piano N° 63): la scelta non fa avanzare di passo. */
    private fun pickApp() {
        if (appPicker?.isShowing == true) return
        val dialog = showMainAppPicker(
            context = this,
            prefs = prefs,
            music = music,
            onPicked = { changed ->
                if (changed && prefs.enabled) {
                    MusicWatchdogService.start(this, MusicWatchdogService.ACTION_CHECK_NOW)
                }
                render()
            },
            onCancel = { render() },
        )
        appPicker = dialog
        openDialogs += dialog
        dialog.setOnDismissListener {
            openDialogs.remove(it)
            if (appPicker === dialog) appPicker = null
        }
    }

    /**
     * Testi e pulsanti del passo corrente dai valori freschi (app scelta, permessi, uscita,
     * servizio attivo). Un solo contenitore di passo visibile; il cambio di passo lo legge
     * TalkBack dal titolo del pannello.
     */
    private fun render() {
        val total = FirstRunStep.entries.size
        progressText.text = getString(R.string.first_run_progress, step.position, total)
        progressBar.progress = step.position
        back.visibility = if (FirstRunPolicy.showBack(step)) View.VISIBLE else View.GONE
        stepApp.visibility = if (step == FirstRunStep.APP) View.VISIBLE else View.GONE
        stepPermissions.visibility = if (step == FirstRunStep.PERMISSIONS) View.VISIBLE else View.GONE
        stepStart.visibility = if (step == FirstRunStep.START) View.VISIBLE else View.GONE
        when (step) {
            FirstRunStep.APP -> {
                stepTitle.setText(R.string.first_run_step_app_title)
                body.setText(R.string.first_run_step_app_body)
                renderApp()
            }
            FirstRunStep.PERMISSIONS -> {
                stepTitle.setText(R.string.first_run_step_permissions_title)
                body.setText(R.string.first_run_step_permissions_body)
                permissions.refresh()
            }
            FirstRunStep.START -> {
                stepTitle.setText(R.string.first_run_step_start_title)
                body.setText(R.string.first_run_step_start_body)
                renderStart()
            }
        }
        primary.setText(
            when (FirstRunPolicy.primary(step, prefs.enabled)) {
                FirstRunPrimary.NEXT -> R.string.first_run_continue
                FirstRunPrimary.START -> R.string.first_run_start
                FirstRunPrimary.DONE -> R.string.first_run_done
            },
        )
    }

    /**
     * Titolo di pannello fisso per ogni contenitore di passo, assegnato una volta sola in
     * [onCreate] e mai tolto: così quando un contenitore diventa visibile TalkBack annuncia
     * «Passo X di 3: …» (nessun annuncio manuale).
     */
    private fun setPaneTitles() {
        val total = FirstRunStep.entries.size
        for ((view, titleRes) in listOf(
            stepApp to R.string.first_run_step_app_title,
            stepPermissions to R.string.first_run_step_permissions_title,
            stepStart to R.string.first_run_step_start_title,
        )) {
            val position = when (view) {
                stepApp -> FirstRunStep.APP.position
                stepPermissions -> FirstRunStep.PERMISSIONS.position
                else -> FirstRunStep.START.position
            }
            ViewCompat.setAccessibilityPaneTitle(
                view, getString(R.string.first_run_step_pane, position, total, getString(titleRes)),
            )
        }
    }

    /** Passo 1: app scelta nel campo, avviso se manca o non si risolve, suggerimento della voce 42. */
    private fun renderApp() {
        val app = prefs.selectedApp
        appField.setText(selectedMainAppLabel(this, music, app))
        // Predefinita (Piano N° 42): etichetta risolta se nota, altrimenti avviso onesto
        // senza «non installata».
        val defaultResolution = if (app.isDefaultChoice) music.defaultMusicAppResolution() else null
        val noteText = when {
            defaultResolution?.decision?.fallback != null ->
                getString(
                    R.string.first_run_app_detail_default_unresolved,
                    defaultMusicAppLabel(this, defaultResolution),
                )
            app.isInstalled(packageManager) || defaultResolution != null -> null
            else -> getString(R.string.first_run_app_detail_not_installed, app.label)
        }
        appNote.text = noteText.orEmpty()
        appNote.visibility = if (noteText == null) View.GONE else View.VISIBLE
        // Suggerimento (Piano N° 42): solo se esattamente un'app nota installata è comandabile,
        // con le sue capacità (ricerca vuota non scelta nel dispositivo, segnalata). Sola annotazione:
        // l'app scelta non cambia da sola.
        val searchChosen = EmptyResumePolicy.searchChosen(
            DeviceProfileCodec.parse(prefs.deviceProfilesRaw), music.activeOutputKey(music.currentOutputKind(), null),
        )
        val knownInstalled = MusicApp.KNOWN.mapNotNull { known ->
            known.installedPackage(packageManager)?.let { pkg ->
                AppPickerEntry(pkg, known.label, emptySearchOptIn = searchChosen)
            }
        }
        val single = CommandableAppsPolicy.singleKnownCommandable(
            knownInstalled, music.commandableEvidence(), packageName,
        )
        val suggestionText = single?.let { entry ->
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
        suggestion.text = suggestionText.orEmpty()
        suggestion.visibility = if (suggestionText == null) View.GONE else View.VISIBLE
    }

    /** Passo 3: riepilogo (app, volume, intervallo) e nota sull'uscita audio. */
    private fun renderStart() {
        val app = prefs.selectedApp
        val defaultResolution = if (app.isDefaultChoice) music.defaultMusicAppResolution() else null
        summary.text = getString(
            when {
                defaultResolution?.decision?.fallback != null -> R.string.first_run_summary_default_unresolved
                app.isInstalled(packageManager) || defaultResolution != null -> R.string.first_run_summary
                else -> R.string.first_run_summary_not_installed
            },
            if (defaultResolution != null) defaultMusicAppLabel(this, defaultResolution) else app.label,
            prefs.volumePercent,
            Prefs.formatInterval(prefs.intervalSeconds),
        )
        outputNote.setText(
            if (prefs.startOutput == OutputSetting.ALSO_SPEAKER) {
                R.string.first_run_output_note_speaker
            } else {
                R.string.first_run_output_note_external
            },
        )
    }

    companion object {
        /** Passo della guida in savedInstanceState (Piano N° 57): nome dell'enum. */
        private const val KEY_STEP = "first_run_step"

        /**
         * Avviso di una scorciatoia che non ha fatto nulla (Piano N° 64, D-64b): nome di un
         * [ShortcutNotice], mostrato qui perché la guida copre `MainActivity`. L'attività non è
         * esportata: l'extra arriva solo dall'app.
         */
        const val EXTRA_SHORTCUT_NOTICE = "com.alwaysmu.app.extra.SHORTCUT_NOTICE"
    }
}

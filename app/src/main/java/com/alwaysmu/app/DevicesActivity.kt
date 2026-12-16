package com.alwaysmu.app

import android.app.NotificationManager
import android.content.DialogInterface
import android.content.SharedPreferences
import android.media.AudioDeviceCallback
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.NotificationManagerCompat
import androidx.core.view.ViewCompat
import androidx.core.view.isVisible
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat.AccessibilityActionCompat
import androidx.core.widget.addTextChangedListener
import com.google.android.material.materialswitch.MaterialSwitch

/**
 * Schermata «Dispositivi» (Piano N° 10, passo 2), non esportata: per ogni uscita vista app, «apri
 * l'app prima» (Piano N° 24), volume, volume alla disconnessione (Piano N° 30, solo
 * uscite esterne), ri-sincronizzazione del volume (Piano N° 43, solo
 * Bluetooth), tetto al volume (Piano N° 29, anche altoparlante),
 * attesa, «chiedi alla connessione» (Piano N° 25, solo uscite esterne) e attivo sì/no. È l'unico posto, con il file
 * `alwaysmu_devices`, dove compaiono i nomi dei dispositivi: mai in avvisi, log, stato o notifica. La logica sta in [DeviceRows] e [DeviceProfiles];
 * ogni scrittura rilegge il file prima (il servizio lo aggiorna alle connessioni).
 */
class DevicesActivity : AppCompatActivity() {

    private lateinit var prefs: Prefs
    private lateinit var music: MusicController
    private lateinit var rowsContainer: LinearLayout
    private lateinit var emptyText: TextView

    private val handler = Handler(Looper.getMainLooper())
    private var outputCallback: AudioDeviceCallback? = null
    private val refreshRunnable = Runnable { refreshRows() }

    /** Dialoghi aperti: chiusi in onDestroy (rotazione), le modifiche non salvate si perdono come in MainActivity. */
    private val openDialogs = mutableListOf<DialogInterface>()

    /**
     * Avvisi brevi (Piano N° 60): snackbar al posto dei Toast, con «Annulla» per Dimentica e
     * Ripristina, una alla volta, chiuse in [onPause] ([UiNotices], senza ancora: qui non c'è
     * la barra in basso).
     */
    private lateinit var notices: UiNotices

    /** Righe mostrate (chiave e vista): se le chiavi non cambiano si aggiornano sul posto e il focus resta. */
    private var shown: List<Pair<DeviceKey, View>> = emptyList()

    // Campi: SharedPreferences tiene i listener con riferimenti deboli.
    private val devicesListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == null || key == Prefs.KEY_DEVICE_PROFILES) runOnUiThread { refreshRows() }
    }

    private val settingsListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == null || key in SETTINGS_KEYS) runOnUiThread { refreshRows() }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_devices)
        notices = UiNotices(findViewById(R.id.devicesRoot))
        // Titolo della finestra (recenti, TalkBack): il manifest non ha label, eredita AlwaysMu.
        setTitle(R.string.devices_title)
        prefs = Prefs(this)
        music = MusicController(this)
        rowsContainer = findViewById(R.id.deviceRows)
        emptyText = findViewById(R.id.devicesEmpty)
        applyInsets()
        ViewCompat.setAccessibilityHeading(findViewById(R.id.devicesTitle), true)
    }

    override fun onResume() {
        super.onResume()
        prefs.devices.registerOnSharedPreferenceChangeListener(devicesListener)
        prefs.sp.registerOnSharedPreferenceChangeListener(settingsListener)
        // «Collegato ora» segue connessioni e scollegamenti con la schermata aperta (stesso callback del
        // servizio); un secondo aggiornamento dopo 1,5 s perché l'instradamento cambia poco dopo.
        outputCallback = music.registerOutputCallback(handler, { onOutputsChanged() }, { onOutputsChanged() })
        refreshRows()
    }

    override fun onPause() {
        // Snackbar (Piano N° 60): fuori dalla schermata non resta appesa.
        notices.onPause()
        prefs.devices.unregisterOnSharedPreferenceChangeListener(devicesListener)
        prefs.sp.unregisterOnSharedPreferenceChangeListener(settingsListener)
        outputCallback?.let { music.unregisterOutputCallback(it) }
        outputCallback = null
        handler.removeCallbacks(refreshRunnable)
        super.onPause()
    }

    override fun onDestroy() {
        openDialogs.toList().forEach { it.dismiss() }
        openDialogs.clear()
        super.onDestroy()
    }

    private fun onOutputsChanged() {
        refreshRows()
        handler.removeCallbacks(refreshRunnable)
        handler.postDelayed(refreshRunnable, ROUTING_SETTLE_MS)
    }

    /** Android 15 disegna l'app sotto barra di stato e di navigazione: come MainActivity. */
    private fun applyInsets() {
        val root = findViewById<View>(R.id.devicesRoot)
        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            // Tastiera aperta (Piano N° 66): il fondo scorrevole sale sopra la tastiera,
            // non solo sopra la barra di navigazione.
            val ime = insets.getInsets(WindowInsetsCompat.Type.ime())
            v.setPadding(bars.left, bars.top, bars.right, 0)
            findViewById<View>(R.id.devicesScroll).setPadding(0, 0, 0, maxOf(bars.bottom, ime.bottom))
            insets
        }
    }

    /** Registra un dialogo aperto (show() può restituire null solo negli stub della verifica). */
    private fun track(builder: AlertDialog.Builder) {
        builder.setOnDismissListener { openDialogs.remove(it) }
        val dialog: DialogInterface? = builder.show()
        if (dialog != null) openDialogs += dialog
    }

    // ---------- Righe ----------

    private fun readBook(): List<DeviceProfile> = DeviceProfileCodec.parse(prefs.deviceProfilesRaw)

    private fun globalSettings(): GlobalSettings = GlobalSettings(
        appKey = prefs.selectedApp.key,
        volumePercent = prefs.volumePercent,
        enforceVolume = prefs.enforceVolume,
        graceSeconds = prefs.connectGraceSeconds,
        speakerEnabled = prefs.startOutput == OutputSetting.ALSO_SPEAKER,
        openAppFirst = prefs.openAppFirst,
        gradualVolume = prefs.gradualVolumeEnabled,
        homeReturn = prefs.homeReturnEnabled,
    )

    private fun isInstalled(key: String): Boolean =
        // La predefinita (Piano N° 42) è una scelta valida anche se la
        // risoluzione fallisce: non va sostituita con la globale.
        DefaultMusicAppPolicy.isDefaultKey(key) ||
            (MusicApp.findKnown(key) ?: MusicApp(key, listOf(key))).isInstalled(packageManager)

    private fun refreshRows() {
        // lastConnected = null: il servizio ricorda l'ultima uscita collegata solo in memoria. Da Android 13
        // vince l'uscita instradata e il risultato coincide; sotto, con due uscite dello stesso tipo
        // collegate insieme, «Collegato ora» può indicare la prima invece dell'ultima (caso raro).
        val active = music.activeOutputKey(music.currentOutputKind(), null)
        val rows = DeviceRows.build(readBook(), active, prefs.startOutput == OutputSetting.ALSO_SPEAKER)
        if (shown.map { it.first } != rows.map { it.key }) {
            rowsContainer.removeAllViews()
            shown = rows.map { r ->
                val v = layoutInflater.inflate(R.layout.item_device, rowsContainer, false)
                rowsContainer.addView(v)
                r.key to v
            }
        }
        rows.forEachIndexed { i, r -> bind(shown[i].second, r) }
        // Solo l'altoparlante: nessun dispositivo visto finora.
        emptyText.visibility = if (rows.size <= 1) View.VISIBLE else View.GONE
    }

    private fun bind(view: View, row: DeviceRow) {
        val name = labelText(row)
        val summary = summaryText(row)
        view.findViewById<TextView>(R.id.deviceName).text = name
        view.findViewById<View>(R.id.deviceConnected).visibility = if (row.connected) View.VISIBLE else View.GONE
        view.findViewById<TextView>(R.id.deviceSummary).text = summary
        view.findViewById<View>(R.id.deviceText).apply {
            val connected = if (row.connected) getString(R.string.device_connected) + ". " else ""
            contentDescription = getString(R.string.device_row_cd, name, connected + summary)
            setOnClickListener { editProfile(row) }
            // TalkBack: «Tocca due volte per modificare».
            ViewCompat.replaceAccessibilityAction(
                this, AccessibilityActionCompat.ACTION_CLICK, getString(R.string.device_edit_action), null
            )
        }
        view.findViewById<MaterialSwitch>(R.id.deviceSwitch).apply {
            setOnCheckedChangeListener(null)
            isChecked = row.enabled
            contentDescription = getString(R.string.device_switch_cd, name)
            setOnCheckedChangeListener { _, on -> setDeviceEnabled(row.key, on) }
        }
    }

    /**
     * Nome della riga: «(Bluetooth)» o «(a filo)» se un dispositivo di altro tipo si chiama uguale,
     * «(…AB:CD)» se uno dello stesso tipo si chiama uguale.
     */
    private fun labelText(row: DeviceRow): String {
        val base = when (row.label) {
            DeviceLabel.NAME -> row.name
            DeviceLabel.UNNAMED_BT -> getString(R.string.device_unnamed_bt)
            DeviceLabel.UNNAMED_WIRED -> getString(R.string.device_unnamed_wired)
            DeviceLabel.CAR -> getString(R.string.device_car_mode)
            DeviceLabel.SPEAKER -> getString(R.string.device_speaker)
        }
        val kind = getString(
            when (row.key.kind) {
                DeviceKind.BLUETOOTH -> R.string.device_kind_bt
                DeviceKind.WIRED -> R.string.device_kind_wired
                DeviceKind.CAR -> R.string.device_kind_car
                DeviceKind.SPEAKER -> R.string.device_speaker
            }
        )
        return when {
            row.showKind && row.showAddr -> getString(R.string.device_label_kind_addr, base, kind, row.key.addr)
            row.showKind -> getString(R.string.device_label_kind, base, kind)
            row.showAddr -> getString(R.string.device_label_addr, base, row.key.addr)
            else -> base
        }
    }

    private fun summaryText(row: DeviceRow): String {
        val s = DeviceRows.summary(row)
        if (s.off) {
            return getString(
                if (row.key.kind == DeviceKind.SPEAKER) R.string.device_summary_speaker_off else R.string.device_summary_off
            )
        }
        if (s.isGlobal) return getString(R.string.device_summary_global)
        return listOfNotNull(
            s.appKey?.let { getString(R.string.device_summary_app, appLabel(it)) },
            s.volumePercent?.let {
                getString(if (s.keepVolume) R.string.device_summary_volume_keep else R.string.device_summary_volume, it)
            },
            // Senza volume proprio la scelta «mantieni» del profilo si dice da sola (Piano N° 11).
            s.enforceVolume?.takeIf { s.volumePercent == null }?.let {
                getString(if (it) R.string.device_summary_enforce_always else R.string.device_summary_enforce_start)
            },
            s.maxVolumePercent?.let { getString(R.string.device_summary_max, it) },
            s.graceSec?.let { graceSummary(row, it) },
            s.openAppFirst?.let {
                getString(if (it) R.string.device_summary_open_first else R.string.device_summary_no_open_first)
            },
            if (s.askOnConnect) getString(R.string.device_summary_ask) else null,
            if (s.saveManualVolume) getString(R.string.device_summary_save_manual) else null,
            when (s.disconnectVolumeMode) {
                DisconnectVolumeMode.LEAVE -> null
                DisconnectVolumeMode.RESTORE -> getString(R.string.device_summary_disconnect_restore)
                DisconnectVolumeMode.LEARN -> getString(R.string.device_summary_disconnect_learn)
            },
            if (s.volumeNudge) getString(R.string.device_summary_volume_nudge) else null,
            s.gradualVolume?.let {
                getString(if (it) R.string.device_summary_gradual else R.string.device_summary_no_gradual)
            },
            s.homeReturn?.let {
                getString(if (it) R.string.device_summary_home else R.string.device_summary_no_home)
            },
            if (s.ignoreQuietHours) getString(R.string.device_summary_ignore_quiet) else null,
            when (s.emptyAction) {
                null -> null
                EmptyAction.NOTHING -> getString(R.string.device_summary_empty_nothing)
                EmptyAction.PLAY_SOMETHING -> getString(R.string.device_summary_empty_search)
                EmptyAction.PLAYLIST -> getString(R.string.device_summary_empty_playlist)
            },
        ).joinToString(" · ")
    }

    /** «senza attesa» o «attesa 5 s», più l'attesa effettiva se l'app del dispositivo riprende da sola. */
    private fun graceSummary(row: DeviceRow, graceSec: Int): String {
        val base = if (graceSec == 0) getString(R.string.device_grace_none)
        else getString(R.string.device_summary_grace, Prefs.formatInterval(graceSec))
        // App che userà il servizio: quella del profilo se installata, altrimenti la generale.
        val app = appFor(DeviceProfiles.resolve(row.profile, row.key, globalSettings(), ::isInstalled).appKey)
        val floor = DeviceRows.graceFloorSec(graceSec, app.installedOrAllPackages(packageManager)) ?: return base
        return getString(R.string.device_summary_grace_min, base, Prefs.formatInterval(floor), app.label)
    }

    /**
     * App di una chiave, come il servizio: l'app generale (anche «Altra
     * app…») col suo nome se coincide; la predefinita (Piano N° 42) si
     * risolve fresca, altrimenti resta la voce senza pacchetto.
     */
    private fun appFor(key: String): MusicApp {
        if (DefaultMusicAppPolicy.isDefaultKey(key)) {
            val resolution = music.defaultMusicAppResolution()
            val pkg = resolution.decision.packageName
                ?: return MusicApp(getString(R.string.default_music_app), listOf(key))
            return MusicApp.findKnown(pkg) ?: MusicApp(resolution.label ?: pkg, listOf(pkg))
        }
        val global = prefs.selectedApp
        if (global.key == key) return global
        return MusicApp.findKnown(key) ?: MusicApp(packageLabel(key), listOf(key))
    }

    /**
     * Nome dell'app di una chiave, con «(non installata)» se manca. La
     * predefinita mostra l'etichetta risolta se nota, altrimenti il
     * fallback onesto (mai «non installata»).
     */
    private fun appLabel(key: String): String {
        if (DefaultMusicAppPolicy.isDefaultKey(key)) {
            return defaultMusicAppLabel(this, music.defaultMusicAppResolution())
        }
        val app = appFor(key)
        return if (app.isInstalled(packageManager)) app.label else getString(R.string.not_installed, app.label)
    }

    private fun packageLabel(pkg: String): String = try {
        packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString()
    } catch (e: Exception) {
        pkg
    }

    private fun graceText(seconds: Int): String =
        if (seconds == 0) getString(R.string.device_grace_none) else Prefs.formatInterval(seconds)

    // ---------- Modifiche ----------

    /** Interruttore: per l'altoparlante è «Avvia la musica su», per gli altri il profilo (riletto prima). */
    private fun setDeviceEnabled(key: DeviceKey, on: Boolean) {
        if (key.kind == DeviceKind.SPEAKER) {
            prefs.startOutput = if (on) OutputSetting.ALSO_SPEAKER else OutputSetting.EXTERNAL_ONLY
        } else {
            val book = readBook()
            val base = DeviceProfiles.find(book, key) ?: DeviceProfile(key)
            prefs.deviceProfilesRaw = DeviceProfileCodec.write(DeviceProfiles.put(book, base.copy(enabled = on)))
        }
        checkNowIfRunning()
    }

    private fun editProfile(row: DeviceRow) {
        val name = labelText(row)
        val speaker = row.key.kind == DeviceKind.SPEAKER
        val start = row.profile ?: DeviceProfile(row.key)
        val view = layoutInflater.inflate(R.layout.dialog_device_profile, null)
        val appButton = view.findViewById<Button>(R.id.profApp)
        val openFirstButton = view.findViewById<Button>(R.id.profOpenFirst)
        val gradualButton = view.findViewById<Button>(R.id.profGradual)
        val homeButton = view.findViewById<Button>(R.id.profHome)
        val volumeOwn = view.findViewById<CheckBox>(R.id.profVolumeOwn)
        val volumeLabel = view.findViewById<TextView>(R.id.profVolumeLabel)
        val volumeBar = view.findViewById<SeekBar>(R.id.profVolume)
        val enforce = view.findViewById<Button>(R.id.profEnforce)
        val saveManual = view.findViewById<CheckBox>(R.id.profSaveManual)
        val disconnectButton = view.findViewById<Button>(R.id.profDisconnectVolume)
        val volumeNudge = view.findViewById<MaterialSwitch>(R.id.profVolumeNudge)
        // «Ignora le ore di silenzio» (Piano N° 16): per tutti i tipi, spento di default.
        val ignoreQuiet = view.findViewById<MaterialSwitch>(R.id.profIgnoreQuiet)
        ignoreQuiet.isChecked = start.ignoreQuietHours
        val maxOwn = view.findViewById<CheckBox>(R.id.profMaxOwn)
        val maxLabel = view.findViewById<TextView>(R.id.profMaxLabel)
        val maxBar = view.findViewById<SeekBar>(R.id.profMax)
        val graceInput = view.findViewById<EditText>(R.id.profGrace)
        val ask = view.findViewById<Button>(R.id.profAsk)
        val askNoNotif = view.findViewById<TextView>(R.id.profAskNoNotif)

        // App: null = come le impostazioni generali.
        var chosenApp: String? = start.appKey
        // «Niente da riprendere» (Piano N° 13): dichiarata qui perché l'annotazione dell'app la legge.
        var chosenEmpty: EmptyAction? = start.emptyAction
        var chosenPlaylist: String? = start.playlistUri
        fun appText(key: String?): String =
            key?.let(::appLabel) ?: if (DefaultMusicAppPolicy.isDefaultKey(prefs.selectedApp.key)) {
                // Niente parentesi annidate: «Come le impostazioni
                // generali: App musicale predefinita del telefono (Spotify)».
                getString(R.string.device_app_global_default, appLabel(prefs.selectedApp.key))
            } else {
                getString(R.string.device_app_global, appLabel(prefs.selectedApp.key))
            }
        fun showApp() {
            appButton.text = getString(R.string.device_edit_app, appText(chosenApp))
        }
        showApp()
        appButton.setOnClickListener {
            // Dialogo condiviso con ricerca (Piano N° 63): solo le scelte del
            // profilo, nessuna «Altra app…» per dispositivo, con le capacità
            // dichiarate annotate e le comandabili prima (Piano N° 42,
            // evidenze fresche all'apertura; «come le impostazioni generali»
            // in testa, poi la voce «App musicale predefinita del telefono» con etichetta
            // risolta se nota e capacità del pacchetto risolto; ricerca
            // vuota con opt-in spento segnalato). Sola annotazione, la
            // scelta è dell'utente. Tutte le query (PackageManager, capacità,
            // predefinita) girano in background in loadEntries: il pannello
            // si apre subito con le righe-sagoma.
            val checkedKey = chosenApp
            // Scelta corrente del profilo che si sta modificando (Piano N° 13), letta sul thread principale.
            val searchChosen = chosenEmpty == EmptyAction.PLAY_SOMETHING
            val dialog = showAppPicker(
                context = this,
                titleRes = R.string.section_app,
                loadEntries = {
                    val installed = MusicApp.KNOWN.filter { it.isInstalled(packageManager) }.map { it.key }
                    val choices = DeviceRows.appChoices(installed, prefs.selectedApp.key, start.appKey)
                    val resolution = music.defaultMusicAppResolution()
                    music.commandableEntries(
                        choices.map { choice ->
                            when {
                                DefaultMusicAppPolicy.isDefaultKey(choice) -> defaultMusicAppEntry(
                                    this,
                                    resolution,
                                    emptySearchOptIn = searchChosen && resolution.decision.packageName != null,
                                )
                                choice == null -> AppPickerEntry(null, appText(null))
                                else -> AppPickerEntry(
                                    choice,
                                    appText(choice),
                                    emptySearchOptIn = searchChosen,
                                )
                            }
                        },
                    )
                },
                isChecked = { it.key == checkedKey },
                onPick = { entry ->
                    chosenApp = entry.key
                    showApp()
                },
                onCancel = {},
            )
            openDialogs += dialog
            dialog.setOnDismissListener { openDialogs.remove(it) }
        }

        // «Apri l'app prima» (Piano N° 24): null = come le impostazioni generali (col valore corrente),
        // sì o no per questo dispositivo; visibile anche per l'altoparlante.
        var chosenOpenFirst: Boolean? = start.openAppFirst
        fun openFirstText(value: Boolean?): String = when (value) {
            null -> getString(
                R.string.device_open_first_global,
                getString(if (prefs.openAppFirst) R.string.device_yes else R.string.device_no),
            )
            true -> getString(R.string.device_open_first_yes)
            false -> getString(R.string.device_open_first_no)
        }
        fun showOpenFirst() {
            openFirstButton.text = getString(R.string.device_open_first, openFirstText(chosenOpenFirst))
        }
        showOpenFirst()
        openFirstButton.setOnClickListener {
            val choices = listOf<Boolean?>(null, true, false)
            track(
                AlertDialog.Builder(this)
                    .setTitle(name)
                    .setSingleChoiceItems(
                        choices.map(::openFirstText).toTypedArray(), choices.indexOf(chosenOpenFirst).coerceAtLeast(0)
                    ) { d, which ->
                        chosenOpenFirst = choices[which]
                        showOpenFirst()
                        d.dismiss()
                    }
                    .setNegativeButton(R.string.device_cancel, null)
            )
        }
        // «Alza il volume gradualmente» (Piano N° 28): null = come le generali (col valore
        // corrente), sì o no per questo dispositivo; vale per tutti i tipi.
        var chosenGradual: Boolean? = start.gradualVolume
        fun gradualText(value: Boolean?): String = when (value) {
            null -> getString(
                R.string.device_gradual_global,
                getString(if (prefs.gradualVolumeEnabled) R.string.device_yes else R.string.device_no),
            )
            true -> getString(R.string.device_gradual_yes)
            false -> getString(R.string.device_gradual_no)
        }
        fun showGradual() {
            gradualButton.text = getString(R.string.device_gradual, gradualText(chosenGradual))
        }
        showGradual()
        gradualButton.setOnClickListener {
            val choices = listOf<Boolean?>(null, true, false)
            track(
                AlertDialog.Builder(this)
                    .setTitle(name)
                    .setSingleChoiceItems(
                        choices.map(::gradualText).toTypedArray(), choices.indexOf(chosenGradual).coerceAtLeast(0)
                    ) { d, which ->
                        chosenGradual = choices[which]
                        showGradual()
                        d.dismiss()
                    }
                    .setNegativeButton(R.string.device_cancel, null)
            )
        }
        // «Dopo l'avvio torna alla Home» (Piano N° 40): null = come le generali, sì o no.
        var chosenHome: Boolean? = start.homeReturn
        fun homeText(value: Boolean?): String = when (value) {
            null -> getString(
                R.string.device_home_global,
                getString(if (prefs.homeReturnEnabled) R.string.device_yes else R.string.device_no),
            )
            true -> getString(R.string.device_home_yes)
            false -> getString(R.string.device_home_no)
        }
        fun showHome() {
            homeButton.text = getString(R.string.device_home, homeText(chosenHome))
        }
        showHome()
        homeButton.setOnClickListener {
            val choices = listOf<Boolean?>(null, true, false)
            track(
                AlertDialog.Builder(this)
                    .setTitle(name)
                    .setSingleChoiceItems(
                        choices.map(::homeText).toTypedArray(), choices.indexOf(chosenHome).coerceAtLeast(0)
                    ) { d, which ->
                        chosenHome = choices[which]
                        showHome()
                        d.dismiss()
                    }
                    .setNegativeButton(R.string.device_cancel, null)
            )
        }
        // «Se non c'è niente da riprendere» (Piano N° 13): niente, riproduci qualcosa o apri una
        // playlist (senza scelta vale Niente); l'URI si chiede e si valida subito.
        val emptyButton = view.findViewById<Button>(R.id.profEmpty)
        fun emptyText(value: EmptyAction?): String = getString(
            when (value) {
                null, EmptyAction.NOTHING -> R.string.device_empty_nothing
                EmptyAction.PLAY_SOMETHING -> R.string.device_empty_search
                EmptyAction.PLAYLIST -> R.string.device_empty_playlist
            }
        )
        fun showEmpty() {
            emptyButton.text = getString(R.string.device_empty, emptyText(chosenEmpty))
        }
        showEmpty()
        emptyButton.setOnClickListener {
            val choices = DeviceRows.EMPTY_CHOICES
            track(
                AlertDialog.Builder(this)
                    .setTitle(name)
                    .setSingleChoiceItems(
                        choices.map(::emptyText).toTypedArray(), choices.indexOf(DeviceRows.emptyShown(chosenEmpty))
                    ) { d, which ->
                        d.dismiss()
                        val pick = choices[which]
                        if (pick == EmptyAction.PLAYLIST) {
                            askPlaylistUri(chosenPlaylist) { uri ->
                                chosenEmpty = EmptyAction.PLAYLIST
                                chosenPlaylist = uri
                                showEmpty()
                            }
                        } else {
                            chosenEmpty = pick
                            showEmpty()
                        }
                    }
                    .setNegativeButton(R.string.device_cancel, null)
            )
        }

        // Volume: proprio sì/no; «mantieni» è una scelta a parte (null = generale, come resolve).
        val ownVolume = start.volumePercent != null
        volumeOwn.isChecked = ownVolume
        volumeBar.max = 100
        volumeBar.progress = start.volumePercent ?: prefs.volumePercent
        volumeBar.contentDescription = getString(R.string.device_volume_cd, name)
        // «Solo all'avvio / sempre» (Piano N° 11): null = come le generali, sì o no.
        var chosenEnforce: Boolean? = start.enforceVolume
        fun enforceText(value: Boolean?): String = when (value) {
            null -> getString(
                R.string.device_gradual_global,
                getString(if (prefs.enforceVolume) R.string.device_yes else R.string.device_no),
            )
            true -> getString(R.string.device_enforce_yes)
            false -> getString(R.string.device_enforce_no)
        }
        fun showEnforce() {
            enforce.text = getString(R.string.device_enforce, enforceText(chosenEnforce))
        }
        showEnforce()
        enforce.setOnClickListener {
            val choices = listOf<Boolean?>(null, true, false)
            track(
                AlertDialog.Builder(this)
                    .setTitle(name)
                    .setSingleChoiceItems(
                        choices.map(::enforceText).toTypedArray(), choices.indexOf(chosenEnforce).coerceAtLeast(0)
                    ) { d, which ->
                        chosenEnforce = choices[which]
                        showEnforce()
                        d.dismiss()
                    }
                    .setNegativeButton(R.string.device_cancel, null)
            )
        }
        fun showVolume() {
            volumeLabel.text = getString(R.string.device_volume_label, volumeBar.progress)
            volumeLabel.isEnabled = volumeOwn.isChecked
            volumeBar.isEnabled = volumeOwn.isChecked
        }
        showVolume()
        volumeOwn.setOnCheckedChangeListener { _, _ -> showVolume() }
        volumeBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar, progress: Int, fromUser: Boolean) = showVolume()
            override fun onStartTrackingTouch(sb: SeekBar) {}
            override fun onStopTrackingTouch(sb: SeekBar) {}
        })

        // «Salva il volume cambiato a mano» (Piano N° 11): opt-in per dispositivo,
        // indipendente dal volume proprio, solo uscite esterne (nascosto per
        // l'altoparlante sotto). Volume fisso: avviso solo se questo è il
        // dispositivo collegato ora, perché isVolumeFixed parla dell'uscita attuale.
        saveManual.isChecked = start.saveManualVolume && !speaker
        view.findViewById<View>(R.id.profVolumeFixed).visibility =
            if (row.connected && music.isVolumeFixed()) View.VISIBLE else View.GONE

        // Volume alla disconnessione (Piano N° 30): tri-stato come «apri
        // l'app prima», solo uscite esterne (nascosto per l'altoparlante
        // sotto), «lascia com'è» di default. La nota spiega i due modi
        // (ripristino del volume di prima, volume finale come proprio).
        var chosenDisconnect: DisconnectVolumeMode =
            if (speaker) DisconnectVolumeMode.LEAVE else start.disconnectVolumeMode
        fun disconnectText(value: DisconnectVolumeMode): String = getString(
            when (value) {
                DisconnectVolumeMode.LEAVE -> R.string.device_disconnect_leave
                DisconnectVolumeMode.RESTORE -> R.string.device_disconnect_restore
                DisconnectVolumeMode.LEARN -> R.string.device_disconnect_learn
            },
        )
        fun showDisconnect() {
            disconnectButton.text =
                getString(R.string.device_disconnect_volume, disconnectText(chosenDisconnect))
        }
        showDisconnect()
        // «Ri-sincronizza il volume alla connessione» (Piano N° 43): opt-in
        // stretto per le uscite esterne, spento di default, vicino a «salva a
        // mano» e volume alla disconnessione; nascosto per l'altoparlante
        // (sotto). La nota dichiara il breve calo udibile.
        volumeNudge.isChecked = start.volumeNudge && VolumeNudgePolicy.appliesTo(row.key.kind)
        disconnectButton.setOnClickListener {
            val choices = listOf(
                DisconnectVolumeMode.LEAVE,
                DisconnectVolumeMode.RESTORE,
                DisconnectVolumeMode.LEARN,
            )
            track(
                AlertDialog.Builder(this)
                    .setTitle(name)
                    .setSingleChoiceItems(
                        choices.map(::disconnectText).toTypedArray(),
                        choices.indexOf(chosenDisconnect).coerceAtLeast(0),
                    ) { d, which ->
                        chosenDisconnect = choices[which]
                        showDisconnect()
                        d.dismiss()
                    }
                    .setNegativeButton(R.string.device_cancel, null)
            )
        }

        // Tetto al volume (Piano N° 29): opt-in indipendente dal volume proprio, anche per
        // l'altoparlante; slider indipendenti (muovere il volume non muove il tetto e viceversa).
        // Valore iniziale: tetto salvato, altrimenti volume proprio, altrimenti generale.
        maxOwn.isChecked = start.maxVolumePercent != null
        maxBar.max = 100
        maxBar.progress = start.maxVolumePercent ?: start.volumePercent ?: prefs.volumePercent
        maxBar.contentDescription = getString(R.string.device_max_cd, name)
        fun showMax() {
            maxLabel.text = getString(R.string.device_max_label, maxBar.progress)
            maxLabel.isEnabled = maxOwn.isChecked
            maxBar.isEnabled = maxOwn.isChecked
        }
        showMax()
        maxOwn.setOnCheckedChangeListener { _, _ -> showMax() }
        maxBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar, progress: Int, fromUser: Boolean) = showMax()
            override fun onStartTrackingTouch(sb: SeekBar) {}
            override fun onStopTrackingTouch(sb: SeekBar) {}
        })

        // Attesa: vuoto = come le impostazioni generali (nota sempre visibile); l'altoparlante non ne ha una propria.
        // «Chiedi alla connessione» (Piano N° 25) è solo per le uscite esterne: nascosto per
        // l'altoparlante come l'attesa. Con le notifiche disattivate, o col canale della
        // domanda disattivato (importanza NONE, se il canale esiste già), la domanda non si
        // può presentare e AlwaysMu non avvia (fail-closed): avviso quando l'opzione è accesa.
        var chosenAsk: Boolean = start.askOnConnect && !speaker
        fun showAsk() {
            ask.text = getString(
                R.string.device_ask_mode,
                getString(if (chosenAsk) R.string.device_ask_ask else R.string.device_ask_auto),
            )
        }
        fun showAskWarning() {
            val channelOff = getSystemService(NotificationManager::class.java)
                ?.getNotificationChannel(MusicWatchdogService.ASK_CHANNEL_ID)
                ?.importance == NotificationManager.IMPORTANCE_NONE
            askNoNotif.visibility = if (!speaker && chosenAsk &&
                (!NotificationManagerCompat.from(this).areNotificationsEnabled() || channelOff)
            ) View.VISIBLE else View.GONE
        }
        showAsk()
        showAskWarning()
        ask.setOnClickListener {
            track(
                AlertDialog.Builder(this)
                    .setTitle(name)
                    .setSingleChoiceItems(
                        arrayOf(getString(R.string.device_ask_auto), getString(R.string.device_ask_ask)),
                        DeviceRows.askChoiceIndex(chosenAsk, speaker),
                    ) { d, which ->
                        chosenAsk = which == 1
                        showAsk()
                        showAskWarning()
                        d.dismiss()
                    }
                    .setNegativeButton(R.string.device_cancel, null)
            )
        }
        if (speaker) {
            for (id in listOf(
                R.id.profGraceLabel, R.id.profGrace, R.id.profGraceEmptyNote, R.id.profGraceLearned, R.id.profGraceNote,
                R.id.profAsk, R.id.profAskNote, R.id.profAskNoNotif,
                R.id.profVolumeGuardNote, R.id.profSaveManual, R.id.profSaveManualNote,
                R.id.profDisconnectVolume, R.id.profDisconnectVolumeNote,
                R.id.profVolumeNudge, R.id.profVolumeNudgeNote,
            )) {
                view.findViewById<View>(id).visibility = View.GONE
            }
        } else {
            // Ri-sincronizzazione (Piano N° 43): nascosta solo per i tipi esclusi
            // (l'altoparlante è nascosto sopra).
            if (!VolumeNudgePolicy.appliesTo(row.key.kind)) {
                view.findViewById<View>(R.id.profVolumeNudge).visibility = View.GONE
                view.findViewById<View>(R.id.profVolumeNudgeNote).visibility = View.GONE
            }
            graceInput.setText(start.graceSec?.toString().orEmpty())
            view.findViewById<TextView>(R.id.profGraceEmptyNote).text =
                getString(R.string.device_grace_empty_note, graceText(prefs.connectGraceSeconds))
            // Attesa imparata (Piano N° 17): dalle partenze da sole di questo dispositivo.
            val learnedSamples = DeviceTimings.samplesFor(prefs.deviceTimingsRaw, row.key)
            val learnedNote = view.findViewById<TextView>(R.id.profGraceLearned)
            learnedNote.text = ConnectionTimingPolicy.learnedWindowMs(learnedSamples)?.let {
                getString(R.string.device_grace_learned, EventLogFormat.wholeSeconds(it), learnedSamples.size)
            } ?: getString(R.string.device_grace_learning, ConnectionTimingPolicy.MIN_SAMPLES)
            // Campo compilato = attesa fissata a mano: vince lei, la nota imparata non si mostra.
            graceInput.addTextChangedListener { learnedNote.isVisible = DeviceRows.showsLearnedNote(it?.toString().orEmpty()) }
            learnedNote.isVisible = DeviceRows.showsLearnedNote(graceInput.text.toString())
        }

        track(
            AlertDialog.Builder(this)
                .setTitle(name)
                .setView(view)
                .setPositiveButton(R.string.device_save) { _, _ ->
                    val (grace, clamped) = if (speaker) null to false else DeviceRows.parseGrace(graceInput.text.toString())
                    val book = readBook()
                    val base = DeviceProfiles.find(book, row.key) ?: start
                    val emptySave = DeviceRows.emptyToSave(
                        start.emptyAction, start.playlistUri, chosenEmpty, chosenPlaylist,
                        base.emptyAction, base.playlistUri,
                    )
                    val edited = DeviceRows.edited(
                        base, chosenApp, volumeOwn.isChecked, volumeBar.progress,
                        DeviceRows.keptChoice(start.enforceVolume, chosenEnforce, base.enforceVolume),
                        grace,
                        DeviceRows.keptChoice(start.openAppFirst, chosenOpenFirst, base.openAppFirst), chosenAsk,
                        maxVolumePercent = if (maxOwn.isChecked) maxBar.progress else null,
                        saveManualVolume = saveManual.isChecked,
                        disconnectVolumeMode = chosenDisconnect,
                        volumeNudge = volumeNudge.isChecked,
                        gradualVolume = DeviceRows.keptChoice(start.gradualVolume, chosenGradual, base.gradualVolume),
                        homeReturn = DeviceRows.keptChoice(start.homeReturn, chosenHome, base.homeReturn),
                        ignoreQuietHours = DeviceRows.keptChoice(start.ignoreQuietHours, ignoreQuiet.isChecked, base.ignoreQuietHours),
                        emptyAction = emptySave.first,
                        playlistUri = emptySave.second,
                    )
                    prefs.deviceProfilesRaw = DeviceProfileCodec.write(DeviceProfiles.put(book, edited))
                    // Un solo avviso, senza nome del dispositivo (può finire nelle registrazioni
                    // dello schermo); il dialogo è già chiuso, la snackbar si vede.
                    showInfo(if (clamped) R.string.device_grace_clamped else R.string.device_saved)
                    checkNowIfRunning()
                }
                .setNegativeButton(R.string.device_cancel, null)
                .setNeutralButton(getString(if (speaker) R.string.device_reset else R.string.device_forget)) { _, _ ->
                    // Niente finestra di conferma: c'è «Annulla» (Piano N° 60).
                    forget(row.key)
                }
        )
    }

    /**
     * Indirizzo della playlist (Piano N° 13): campo con l'URI attuale; «Usa» lo accetta solo se
     * [PlaylistUriPolicy] lo valida, altrimenti l'errore resta sul campo e la finestra aperta.
     */
    private fun askPlaylistUri(current: String?, onOk: (String) -> Unit) {
        val input = EditText(this).apply {
            setText(current.orEmpty())
            hint = getString(R.string.device_playlist_hint)
            isSingleLine = true
        }
        val dialog = AlertDialog.Builder(this)
            .setTitle(R.string.device_playlist_title)
            .setView(input)
            .setPositiveButton(R.string.device_playlist_ok, null)
            .setNegativeButton(R.string.device_cancel, null)
            .create()
        dialog.setOnDismissListener { openDialogs.remove(it) }
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val valid = PlaylistUriPolicy.validate(input.text?.toString())
                if (valid == null) {
                    input.error = getString(R.string.device_playlist_invalid)
                } else {
                    onOk(valid)
                    dialog.dismiss()
                }
            }
        }
        dialog.show()
        openDialogs += dialog
    }

    /**
     * «Dimentica» (o «Ripristina» per l'altoparlante): la riga esce dal file, scelte come le
     * generali. Per l'altoparlante si tolgono solo le scelte del profilo: «Avvia la musica su»
     * ([Prefs.startOutput]) resta intatto. Nessuna finestra di conferma: se un profilo c'era
     * davvero, una snackbar offre «Annulla» (Piano N° 60) con lo snapshot esatto preso prima
     * della rimozione; il testo non contiene mai il nome del dispositivo.
     */
    private fun forget(key: DeviceKey) {
        val book = readBook()
        val snapshot = DeviceProfiles.find(book, key)
        val stored = snapshot?.key ?: key
        prefs.deviceProfilesRaw = DeviceProfileCodec.write(DeviceProfiles.remove(book, stored))
        // «Dimentica» toglie anche le misure dell'attesa (Piano N° 17); «Annulla» le rimette.
        val timingsSnapshot = DeviceTimings.entryFor(prefs.deviceTimingsRaw, stored)
        DeviceTimings.remove(prefs.deviceTimingsRaw, stored)?.let { prefs.deviceTimingsRaw = it }
        checkNowIfRunning()
        // Subito, senza finestra di conferma: c'è «Annulla» (Piano N° 60), con lo snapshot
        // esatto preso prima della rimozione. Mai il nome del dispositivo nel testo.
        val plan = SnackbarPolicy.decide(SnackbarCase.DEVICE_FORGET, changed = snapshot != null)
        if (plan != null && snapshot != null) {
            notices.showAction(
                plan,
                getString(
                    if (key.kind == DeviceKind.SPEAKER) {
                        R.string.device_speaker_choices_reset
                    } else {
                        R.string.device_forgotten
                    },
                ),
            ) {
                // Rubrica riletta al tocco: il servizio può aver ricreato il
                // profilo di default o l'utente può averlo modificato.
                val restored = SnackbarPolicy.restoreDevice(readBook(), snapshot)
                if (restored == null) {
                    showInfo(R.string.snackbar_undo_conflict)
                } else {
                    prefs.deviceProfilesRaw = DeviceProfileCodec.write(restored)
                    DeviceTimings.restore(prefs.deviceTimingsRaw, timingsSnapshot)?.let { prefs.deviceTimingsRaw = it }
                    checkNowIfRunning()
                    showInfo(R.string.device_restored)
                }
            }
        }
    }

    /** Avviso informativo (Piano N° 60) al posto di un Toast, senza azione. */
    private fun showInfo(messageRes: Int) = notices.showInfo(getString(messageRes))

    /**
     * Le scelte valgono dal prossimo controllo: lo anticipa se il servizio è attivo. È anche
     * il risveglio che chiude un episodio «chiedi alla connessione» quando l'opt-in si spegne
     * dopo un «Non ora» (niente controlli periodici in quel caso): il controllo chiude
     * l'episodio e avvia come sempre, senza aspettare scollegamento o «Riprendi» (Piano N° 25).
     */
    private fun checkNowIfRunning() {
        if (prefs.enabled) MusicWatchdogService.start(this, MusicWatchdogService.ACTION_CHECK_NOW)
    }

    companion object {
        /** Impostazioni generali che cambiano righe o dialogo (altoparlante, app, volume, attesa, «apri l'app prima»). */
        private val SETTINGS_KEYS = setOf(
            Prefs.KEY_START_OUTPUT, Prefs.KEY_APP, Prefs.KEY_CUSTOM_LABEL, Prefs.KEY_VOLUME,
            Prefs.KEY_ENFORCE_VOLUME, Prefs.KEY_CONNECT_GRACE_S, Prefs.KEY_OPEN_FIRST,
        )

        /** Secondo aggiornamento dopo una connessione o uno scollegamento: l'instradamento cambia poco dopo. */
        private const val ROUTING_SETTLE_MS = 1_500L
    }
}

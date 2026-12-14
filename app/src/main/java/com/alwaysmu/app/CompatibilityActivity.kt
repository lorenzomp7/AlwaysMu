package com.alwaysmu.app

import android.os.Bundle
import android.os.SystemClock
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import java.text.DateFormat
import java.time.ZoneId
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

/**
 * Schermata «Prova questa app» (Piano N° 21, Fase A), non esportata:
 * controllo di compatibilità in sola lettura dell'app selezionata e tabella
 * degli ultimi controlli. Il bersaglio è congelato all'apertura (per la voce
 * «App musicale predefinita del telefono» risoluzione fresca in quel momento, con
 * etichetta e pacchetto mostrati; non risolta, AlwaysMu stessa o selettore
 * di sistema = schermata esplicativa, controllo disabilitato, nessuna
 * persistenza e mai la chiave speciale in tabella). Il controllo
 * ([MusicController.compatibilityProbe]) gira fuori dal thread
 * dell'interfaccia, col pulsante disabilitato durante, e il risultato si
 * scarta se la schermata è stata chiusa nel frattempo. Mai prova attiva da qui (la prova reale è in [AppTrialActivity], dal pulsante «Prova davvero i metodi»):
 * nessun comando, nessuna apertura, nessun permesso chiesto da qui, app
 * selezionata e opt-in mai cambiati, `method_stats` mai toccato.
 */
class CompatibilityActivity : AppCompatActivity() {

    private lateinit var prefs: Prefs
    private lateinit var music: MusicController
    private lateinit var checkButton: Button
    private lateinit var trialButton: Button
    private lateinit var synthesisHeading: TextView
    private lateinit var synthesisText: TextView
    private lateinit var methodsHeading: TextView
    private lateinit var methodRows: LinearLayout
    private lateinit var permissionsHeading: TextView
    private lateinit var permissionRows: LinearLayout
    private lateinit var nowHeading: TextView
    private lateinit var nowRows: LinearLayout
    private lateinit var tableRows: LinearLayout
    private lateinit var tableEmpty: TextView

    /** Bersaglio congelato all'apertura: pacchetto risolto o null con [fallback]. */
    private var targetPackage: String? = null
    private var targetLabel: String? = null
    private var targetIsDefault = false
    private var fallback: DefaultMusicAppFallback? = null

    private var checking = false

    @Volatile
    private var destroyed = false

    private val executor = Executors.newSingleThreadExecutor()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_compatibility)
        setTitle(R.string.compat_title)
        prefs = Prefs(this)
        music = MusicController(this)
        checkButton = findViewById(R.id.compatCheckButton)
        synthesisHeading = findViewById(R.id.compatSynthesisHeading)
        synthesisText = findViewById(R.id.compatSynthesis)
        methodsHeading = findViewById(R.id.compatMethodsHeading)
        methodRows = findViewById(R.id.compatMethodRows)
        permissionsHeading = findViewById(R.id.compatPermissionsHeading)
        permissionRows = findViewById(R.id.compatPermissionRows)
        nowHeading = findViewById(R.id.compatNowHeading)
        nowRows = findViewById(R.id.compatNowRows)
        tableRows = findViewById(R.id.compatTableRows)
        tableEmpty = findViewById(R.id.compatTableEmpty)
        applyInsets()
        setupHeadings()
        freezeTarget(savedInstanceState)
        renderTarget()
        checkButton.setOnClickListener { runCheck() }
        // Prova reale dei metodi (Piano N° 21, fase B): schermata a parte, stesso bersaglio congelato.
        trialButton = findViewById(R.id.compatTrialButton)
        trialButton.setOnClickListener {
            val pkg = targetPackage ?: return@setOnClickListener
            startActivity(AppTrialActivity.intent(this, pkg, targetLabel))
        }
        trialButton.isEnabled = targetPackage != null
        loadTable()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        // Bersaglio congelato anche a rotazione: non si risolve di nuovo.
        outState.putString(KEY_TARGET_PACKAGE, targetPackage)
        outState.putString(KEY_TARGET_LABEL, targetLabel)
        outState.putBoolean(KEY_TARGET_DEFAULT, targetIsDefault)
        outState.putString(KEY_TARGET_FALLBACK, fallback?.name)
    }

    override fun onDestroy() {
        destroyed = true
        executor.shutdown()
        super.onDestroy()
    }

    /** Android 15 disegna l'app sotto barra di stato e di navigazione: come MainActivity. */
    private fun applyInsets() {
        val root = findViewById<View>(R.id.compatRoot)
        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout(),
            )
            val ime = insets.getInsets(WindowInsetsCompat.Type.ime())
            v.setPadding(bars.left, bars.top, bars.right, 0)
            findViewById<View>(R.id.compatScroll)
                .setPadding(0, 0, 0, maxOf(bars.bottom, ime.bottom))
            insets
        }
    }

    private fun setupHeadings() {
        listOf(
            R.id.compatTitle,
            R.id.compatSynthesisHeading,
            R.id.compatMethodsHeading,
            R.id.compatPermissionsHeading,
            R.id.compatNowHeading,
            R.id.compatTableHeading,
        ).forEach { id -> ViewCompat.setAccessibilityHeading(findViewById(id), true) }
    }

    /**
     * Congela il bersaglio: app selezionata, oppure pacchetto della
     * predefinita risolto fresco ora. Non risolta, AlwaysMu stessa o
     * selettore di sistema restano senza pacchetto, con il motivo.
     */
    private fun freezeTarget(savedInstanceState: Bundle?) {
        if (savedInstanceState != null && savedInstanceState.containsKey(KEY_TARGET_DEFAULT)) {
            targetPackage = savedInstanceState.getString(KEY_TARGET_PACKAGE)
            targetLabel = savedInstanceState.getString(KEY_TARGET_LABEL)
            targetIsDefault = savedInstanceState.getBoolean(KEY_TARGET_DEFAULT)
            fallback = savedInstanceState.getString(KEY_TARGET_FALLBACK)
                ?.let { name -> DefaultMusicAppFallback.entries.firstOrNull { it.name == name } }
            return
        }
        val selected = prefs.selectedApp
        if (selected.isDefaultChoice) {
            targetIsDefault = true
            val resolution = music.defaultMusicAppResolution()
            targetPackage = resolution.decision.packageName
            fallback = resolution.decision.fallback
            targetLabel = resolution.label ?: targetPackage
        } else if (selected.key == packageName) {
            targetPackage = null
            fallback = DefaultMusicAppFallback.SELF
            targetLabel = selected.label
        } else {
            targetPackage = selected.key
            targetLabel = selected.label
        }
        if (targetPackage.isNullOrBlank() || DefaultMusicAppPolicy.isDefaultKey(targetPackage)) {
            targetPackage = null
            if (fallback == null) fallback = DefaultMusicAppFallback.NONE_SET
        }
    }

    private fun renderTarget() {
        val target = findViewById<TextView>(R.id.compatTarget)
        val unresolved = findViewById<TextView>(R.id.compatUnresolved)
        val braveNote = findViewById<TextView>(R.id.compatBraveNote)
        val pkg = targetPackage
        if (pkg == null) {
            target.text = getString(R.string.default_music_app)
            unresolved.text = getString(
                when (fallback) {
                    DefaultMusicAppFallback.SELF -> R.string.compat_unresolved_self
                    DefaultMusicAppFallback.CHOOSER -> R.string.compat_unresolved_chooser
                    else -> R.string.compat_unresolved_none
                },
            )
            unresolved.visibility = View.VISIBLE
            braveNote.visibility = View.GONE
            checkButton.isEnabled = false
            return
        }
        val label = targetLabel?.takeIf { it.isNotBlank() } ?: pkg
        target.text = when {
            targetIsDefault -> getString(R.string.compat_target_default, label, pkg)
            label != pkg -> getString(R.string.compat_target, label, pkg)
            else -> pkg
        }
        unresolved.visibility = View.GONE
        // Nota fissa per Brave (Piano N° 33): nessuna classificazione
        // generica dei browser, sessione della scheda con audio e pagina
        // scelta che sostituisce l'apertura quando impostata.
        braveNote.visibility =
            if (pkg == CompatibilityPolicy.BRAVE_PACKAGE) View.VISIBLE else View.GONE
        checkButton.isEnabled = true
    }

    /**
     * Controllo esplicito, fuori dal thread dell'interfaccia e senza
     * conferma: pulsante disabilitato durante, risultato scartato (e nulla
     * salvato) se la schermata si chiude nel frattempo. La tabella si
     * riscrive solo qui, dopo un controllo riuscito, col solo pacchetto
     * risolto e i codici delle righe.
     */
    private fun runCheck() {
        val pkg = targetPackage ?: return
        if (checking) return
        checking = true
        checkButton.isEnabled = false
        checkButton.text = getString(R.string.compat_checking)
        val optInKey = MusicApp.findKnown(pkg)?.key ?: pkg
        val optInRicercaVuota = EmptyResumePolicy.searchChosen(
            DeviceProfileCodec.parse(prefs.deviceProfilesRaw), music.activeOutputKey(music.currentOutputKind(), null),
        )
        // Pagina scelta (Piano N° 33): letta per la chiave dell'app, mai
        // mostrata o salvata qui; il probe ne ricava solo la riga U a codici.
        val urlSalvata = prefs.browserUrl(optInKey)
        executor.execute {
            val result = try {
                // Solo Brave o un browser fuori catalogo (query sul thread del controllo).
                val urlPaginaScelta = BrowserPagePolicy.savedPageIfAllowed(urlSalvata) { music.isChosenPageApp(optInKey) }
                val probe = music.compatibilityProbe(pkg, optInRicercaVuota, urlPaginaScelta)
                val contextNow = contextNow()
                if (!destroyed) {
                    val check = CompatibilityCheck(
                        pkg = pkg,
                        epochMs = System.currentTimeMillis(),
                        completa = probe.completa,
                        versionCode = probe.versionCode,
                        rows = probe.rows,
                    )
                    val existing = CompatibilityChecksCodec.parse(prefs.compatChecksRaw)
                    val updated = CompatibilityChecksCodec.put(existing, check)
                    if (updated != existing) {
                        prefs.compatChecksRaw = CompatibilityChecksCodec.write(updated)
                    }
                }
                probe to contextNow
            } catch (_: Exception) {
                null
            }
            val table = tableData()
            runOnUiThread {
                if (destroyed || isFinishing) return@runOnUiThread
                checking = false
                checkButton.isEnabled = targetPackage != null
                checkButton.text = getString(R.string.compat_check_button)
                // Focus di nuovo sul pulsante (disabilitato durante il
                // controllo): la sintesi si annuncia dalla regione live.
                checkButton.requestFocus()
                if (result == null) {
                    synthesisHeading.visibility = View.VISIBLE
                    synthesisText.text = getString(R.string.compat_check_failed)
                    synthesisText.visibility = View.VISIBLE
                } else {
                    renderProbe(result.first, result.second)
                }
                renderTable(table)
            }
        }
    }

    /** Contesto «Adesso»: solo informativo, non blocca e non si salva. */
    private fun contextNow(): CompatibilityContextNow {
        val nowElapsed = SystemClock.elapsedRealtime()
        val snooze = when {
            prefs.snoozeUntilReconnect -> CompatibilitySnooze.FINO_ALLA_CONNESSIONE
            SnoozePolicy.isActive(prefs.snoozeUntil, false, nowElapsed) &&
                !SnoozePolicy.isStale(prefs.snoozeUntil, nowElapsed) ->
                CompatibilitySnooze.A_TEMPO
            else -> CompatibilitySnooze.NESSUNA
        }
        return CompatibilityContextNow(
            inCall = music.isInCall(),
            phase = music.playbackPhase(),
            quiet = QuietHoursPolicy.isQuiet(
                prefs.quietSchedule, System.currentTimeMillis(), ZoneId.systemDefault(),
            ),
            snooze = snooze,
        )
    }

    private fun renderProbe(probe: CompatibilityProbe, contextNow: CompatibilityContextNow) {
        findViewById<TextView>(R.id.compatInstalled).apply {
            text = getString(
                if (probe.installedDetected) R.string.compat_installed_detected
                else R.string.compat_installed_not_detected,
            )
            visibility = View.VISIBLE
        }
        // Sintesi in regione live polite: annuncio una volta, focus sul
        // pulsante. Se il testo è identico al precedente la regione live non
        // lo riannuncerebbe: in quel caso annuncio esplicito, una volta sola.
        synthesisHeading.visibility = View.VISIBLE
        val synthesis = getString(synthesisRes(probe.synthesis))
        if (synthesisText.visibility == View.VISIBLE && synthesisText.text == synthesis) {
            synthesisText.announceForAccessibility(synthesis)
        } else {
            synthesisText.text = synthesis
            synthesisText.visibility = View.VISIBLE
        }

        methodsHeading.visibility = View.VISIBLE
        methodRows.removeAllViews()
        probe.rows.forEach { row ->
            addRow(
                methodRows,
                title = getString(methodRes(row.method)),
                outcome = getString(outcomeRes(row.outcome)),
                detail = getString(detailRes(row.detail)),
            )
        }

        permissionsHeading.visibility = View.VISIBLE
        permissionRows.removeAllViews()
        addRow(
            permissionRows,
            title = getString(R.string.compat_perm_overlay_title),
            outcome = getString(
                if (probe.permissions.canLaunchFromBackground) R.string.compat_perm_granted
                else R.string.compat_perm_not_granted,
            ),
            detail = getString(
                if (probe.permissions.canLaunchFromBackground) R.string.compat_perm_overlay_on
                else R.string.compat_perm_overlay_off,
            ),
        )
        // Accesso alle notifiche: solo nella completa, nella standard non esiste.
        probe.permissions.notificationAccess?.let { granted ->
            addRow(
                permissionRows,
                title = getString(R.string.compat_perm_notification_title),
                outcome = getString(
                    if (granted) R.string.compat_perm_granted else R.string.compat_perm_not_granted,
                ),
                detail = getString(
                    if (granted) R.string.compat_perm_notification_on
                    else R.string.compat_perm_notification_off,
                ),
            )
        }

        nowHeading.visibility = View.VISIBLE
        nowRows.removeAllViews()
        addRow(
            nowRows,
            title = getString(R.string.compat_now_title),
            outcome = getString(R.string.compat_now_outcome),
            detail = getString(
                R.string.compat_now_detail,
                getString(if (contextNow.inCall) R.string.compat_yes else R.string.compat_no),
                getString(
                    when (contextNow.phase) {
                        PlaybackPhase.PLAYING -> R.string.compat_phase_playing
                        PlaybackPhase.STARTING -> R.string.compat_phase_starting
                        PlaybackPhase.STOPPED -> R.string.compat_phase_stopped
                    },
                ),
                getString(
                    if (contextNow.quiet) R.string.compat_quiet_on else R.string.compat_quiet_off,
                ),
                getString(
                    when (contextNow.snooze) {
                        CompatibilitySnooze.NESSUNA -> R.string.compat_snooze_none
                        CompatibilitySnooze.A_TEMPO -> R.string.compat_snooze_timed
                        CompatibilitySnooze.FINO_ALLA_CONNESSIONE ->
                            R.string.compat_snooze_reconnect
                    },
                ),
            ),
        )
    }

    /**
     * Riga unico elemento focalizzabile: titolo, esito a parole e dettaglio
     * nella descrizione completa, figli fuori dall'albero accessibile.
     */
    private fun addRow(container: LinearLayout, title: String, outcome: String, detail: String) {
        val row = layoutInflater.inflate(R.layout.item_compatibility_row, container, false)
        row.findViewById<TextView>(R.id.compatRowTitle).text =
            getString(R.string.compat_row_title, title, outcome)
        row.findViewById<TextView>(R.id.compatRowDetail).text = detail
        row.contentDescription = getString(R.string.compat_row_cd, title, outcome, detail)
        container.addView(row)
    }

    // ---------- Tabella «Ultimi controlli», sola lettura ----------

    private data class TableData(
        val checks: List<CompatibilityCheck>,
        val labels: Map<String, String?>,
        val currentVersions: Map<String, Long>,
    )

    private fun loadTable() {
        executor.execute {
            val table = tableData()
            runOnUiThread {
                if (!destroyed && !isFinishing) renderTable(table)
            }
        }
    }

    /** Letture per la tabella fuori dal thread dell'interfaccia; mai riscritture qui. */
    private fun tableData(): TableData {
        val checks = CompatibilityChecksCodec.parse(prefs.compatChecksRaw)
        val labels = checks.associate { it.pkg to labelForPackage(it.pkg) }
        val versions = checks.associate { it.pkg to music.packageVersionCode(it.pkg) }
        return TableData(checks, labels, versions)
    }

    private fun labelForPackage(pkg: String): String? =
        MusicApp.labelFor(pkg) ?: try {
            packageManager.getApplicationInfo(pkg, 0).loadLabel(packageManager).toString()
                .takeIf { it.isNotBlank() }
        } catch (_: Exception) {
            null
        }

    private fun renderTable(table: TableData) {
        tableRows.removeAllViews()
        val ordered = CompatibilityPolicy.sortedForTable(table.checks, table.labels)
        tableEmpty.visibility = if (ordered.isEmpty()) View.VISIBLE else View.GONE
        val dateFormat = DateFormat.getDateTimeInstance(
            DateFormat.MEDIUM, DateFormat.SHORT, Locale.getDefault(),
        )
        ordered.forEach { check ->
            val title = table.labels[check.pkg]?.takeIf { it.isNotBlank() } ?: check.pkg
            val codes = if (check.rows.isEmpty()) {
                getString(R.string.compat_table_no_codes)
            } else {
                check.rows.joinToString(" · ") { row ->
                    getString(
                        R.string.compat_table_code,
                        row.method.code.toString(),
                        getString(outcomeRes(row.outcome)),
                    )
                }
            }
            val stale = CompatibilityPolicy.isVersionChanged(
                check.versionCode,
                table.currentVersions[check.pkg] ?: CompatibilityPolicy.UNKNOWN_VERSION_CODE,
            )
            val detail = buildString {
                append(dateFormat.format(Date(check.epochMs)))
                append(" · ")
                append(codes)
                if (stale) {
                    append("\n")
                    append(getString(R.string.compat_table_stale))
                }
            }
            // Sola lettura: nessun tocco, l'app selezionata non cambia.
            val row = layoutInflater.inflate(R.layout.item_compatibility_row, tableRows, false)
            row.findViewById<TextView>(R.id.compatRowTitle).text = title
            row.findViewById<TextView>(R.id.compatRowDetail).text = detail
            row.contentDescription = getString(R.string.compat_table_row_cd, title, detail)
            tableRows.addView(row)
        }
    }

    private fun methodRes(method: CompatibilityMethod): Int = when (method) {
        CompatibilityMethod.SESSION -> R.string.method_session
        CompatibilityMethod.NOTIFICATION -> R.string.method_notification
        CompatibilityMethod.BROWSER -> R.string.method_browser
        CompatibilityMethod.APP_BUTTON -> R.string.method_app_button
        CompatibilityMethod.SYSTEM_KEY -> R.string.method_system_key
        CompatibilityMethod.LAUNCH -> R.string.method_launch
        CompatibilityMethod.EMPTY_SEARCH -> R.string.compat_method_empty_search
        CompatibilityMethod.URL_PAGE -> R.string.compat_method_url_page
    }

    private fun outcomeRes(outcome: CompatibilityOutcome): Int = when (outcome) {
        CompatibilityOutcome.DICHIARATO -> R.string.compat_outcome_declared
        CompatibilityOutcome.NON_DICHIARATO -> R.string.compat_outcome_not_declared
        CompatibilityOutcome.PRESENTE_ORA -> R.string.compat_outcome_present
        CompatibilityOutcome.ASSENTE_ORA -> R.string.compat_outcome_absent
        CompatibilityOutcome.NON_VERIFICABILE -> R.string.compat_outcome_unverifiable
        CompatibilityOutcome.PERMESSO_MANCANTE -> R.string.compat_outcome_permission_missing
        CompatibilityOutcome.OPT_IN_SPENTO -> R.string.compat_outcome_opt_in_off
        CompatibilityOutcome.SEMPRE_POSSIBILE -> R.string.compat_outcome_always_possible
        CompatibilityOutcome.NON_APPLICABILE -> R.string.compat_outcome_not_applicable
    }

    private fun detailRes(detail: CompatibilityDetail): Int = when (detail) {
        CompatibilityDetail.NESSUNO -> R.string.compat_detail_none
        CompatibilityDetail.SESSIONE_RIPRODUZIONE -> R.string.compat_detail_session_playing
        CompatibilityDetail.SESSIONE_PAUSA -> R.string.compat_detail_session_paused
        CompatibilityDetail.SESSIONE_FERMA,
        CompatibilityDetail.SESSIONE_NESSUNA -> R.string.compat_detail_session_stopped
        CompatibilityDetail.SESSIONE_CARICAMENTO,
        CompatibilityDetail.SESSIONE_COLLEGAMENTO,
        CompatibilityDetail.SESSIONE_AVANZAMENTO,
        CompatibilityDetail.SESSIONE_RIAVVOLGIMENTO,
        CompatibilityDetail.SESSIONE_BRANO_PRECEDENTE,
        CompatibilityDetail.SESSIONE_BRANO_SUCCESSIVO,
        CompatibilityDetail.SESSIONE_CODA -> R.string.compat_detail_session_loading
        CompatibilityDetail.SESSIONE_ERRORE -> R.string.compat_detail_session_error
        CompatibilityDetail.SESSIONE_ALTRO -> R.string.compat_detail_session_other
        CompatibilityDetail.NESSUNA_SESSIONE -> R.string.compat_detail_no_session
        CompatibilityDetail.ACCESSO_NOTIFICHE_MANCANTE ->
            R.string.compat_detail_notification_access_missing
        CompatibilityDetail.STANDARD_SENZA_ACCESSO -> R.string.compat_detail_standard_no_access
        CompatibilityDetail.PLAY_UNICO_PRESENTE -> R.string.compat_detail_play_unique
        CompatibilityDetail.NESSUN_PLAY_UNICO -> R.string.compat_detail_no_play_unique
        CompatibilityDetail.NOTIFICHE_NON_GUARDATE ->
            R.string.compat_detail_notifications_not_checked
        CompatibilityDetail.SOLO_COMPLETA -> R.string.compat_detail_only_complete
        CompatibilityDetail.SERVIZIO_DICHIARATO -> R.string.compat_detail_service_declared
        CompatibilityDetail.NESSUN_SERVIZIO -> R.string.compat_detail_no_service
        CompatibilityDetail.RICEVITORE_DICHIARATO -> R.string.compat_detail_receiver_declared
        CompatibilityDetail.NESSUN_RICEVITORE -> R.string.compat_detail_no_receiver
        CompatibilityDetail.INVIABILE_NON_GARANTITO -> R.string.compat_detail_system_key
        CompatibilityDetail.ICONA_LAUNCHER -> R.string.compat_detail_launcher
        CompatibilityDetail.SENZA_ICONA_LAUNCHER -> R.string.compat_detail_no_launcher
        CompatibilityDetail.OPT_IN_ACCESO -> R.string.compat_detail_search_opt_in_on
        CompatibilityDetail.OPT_IN_SPENTO -> R.string.compat_detail_search_opt_in_off
        CompatibilityDetail.OPT_IN_ACCESO_SENZA_LAUNCHER ->
            R.string.compat_detail_search_opt_in_on_no_launcher
        CompatibilityDetail.OPT_IN_SPENTO_SENZA_LAUNCHER ->
            R.string.compat_detail_search_opt_in_off_no_launcher
        CompatibilityDetail.PAGINA_NON_IMPOSTATA ->
            R.string.compat_detail_url_page_not_set
        CompatibilityDetail.PAGINA_IMPOSTATA_GESTORE_DICHIARATO ->
            R.string.compat_detail_url_page_handler
        CompatibilityDetail.PAGINA_IMPOSTATA_NESSUN_GESTORE ->
            R.string.compat_detail_url_page_no_handler
    }

    private fun synthesisRes(synthesis: CompatibilitySynthesis): Int = when (synthesis) {
        CompatibilitySynthesis.NON_RILEVATA -> R.string.compat_synthesis_not_detected
        CompatibilitySynthesis.DICHIARA_SENZA_APERTURA -> R.string.compat_synthesis_declares
        CompatibilitySynthesis.DICHIARA_SENZA_APERTURA_SENZA_LAUNCHER ->
            R.string.compat_synthesis_declares_no_launcher
        CompatibilitySynthesis.NESSUN_DICHIARATO_SENZA_APERTURA -> R.string.compat_synthesis_none
        CompatibilitySynthesis.NESSUN_DICHIARATO_SENZA_APERTURA_CON_RICERCA_VUOTA ->
            R.string.compat_synthesis_none_search
        CompatibilitySynthesis.NESSUN_DICHIARATO_SENZA_APERTURA_SENZA_LAUNCHER ->
            R.string.compat_synthesis_none_no_launcher
        CompatibilitySynthesis.NON_VERIFICABILE_SENZA_APERTURA ->
            R.string.compat_synthesis_unknown
        CompatibilitySynthesis.NON_VERIFICABILE_SENZA_APERTURA_CON_RICERCA_VUOTA ->
            R.string.compat_synthesis_unknown_search
        CompatibilitySynthesis.NON_VERIFICABILE_SENZA_APERTURA_SENZA_LAUNCHER ->
            R.string.compat_synthesis_unknown_no_launcher
    }

    private companion object {
        const val KEY_TARGET_PACKAGE = "compat_target_package"
        const val KEY_TARGET_LABEL = "compat_target_label"
        const val KEY_TARGET_DEFAULT = "compat_target_default"
        const val KEY_TARGET_FALLBACK = "compat_target_fallback"
    }
}

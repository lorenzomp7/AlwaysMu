package com.alwaysmu.app

import android.app.Activity
import android.os.Bundle
import android.view.ContextThemeWrapper
import android.view.View
import android.widget.Button
import android.widget.TextView
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup

/**
 * Sezione «Intervallo» della schermata principale (Piano N° 58), spostata da MainActivity
 * senza cambiare comportamento: 5 chip di [IntervalSteps] più «Personalizza», contatore
 * −/+ a passi, salvataggio immediato e riavvio del controllo ritardato di
 * [INTERVAL_RESTART_DELAY_MS] ([restartIfRunning] dell'attività).
 */
class IntervalSection(
    private val activity: Activity,
    private val prefs: Prefs,
    private val restartIfRunning: () -> Unit,
) {

    /** «Personalizza» scelta, anche su un valore che è una chip. */
    private var customMode = false

    /** Riavvio del controllo in attesa dopo un cambio d'intervallo. */
    private var pendingRestart: Runnable? = null

    fun setup(savedInstanceState: Bundle?) {
        val label = activity.findViewById<TextView>(R.id.intervalLabel)
        val minus = activity.findViewById<Button>(R.id.intervalMinus)
        val plus = activity.findViewById<Button>(R.id.intervalPlus)
        val value = activity.findViewById<TextView>(R.id.intervalValue)
        val stepper = activity.findViewById<View>(R.id.intervalStepper)
        val presets = activity.findViewById<ChipGroup>(R.id.intervalPresets)
        // Chip dalle scelte pronte di IntervalSteps (valore nel tag) più «Personalizza»
        // (tag nullo). Overlay con chipStyle Filter: lo stato selezionato si vede.
        val chipContext = ContextThemeWrapper(activity, R.style.ThemeOverlay_AlwaysMu_IntervalChip)
        for (preset in IntervalSteps.PRESETS_SECONDS) {
            presets.addView(Chip(chipContext).apply {
                id = View.generateViewId()
                text = Prefs.formatInterval(preset)
                contentDescription =
                    activity.getString(R.string.interval_preset_cd, Prefs.formatInterval(preset))
                tag = preset
                isCheckable = true
            })
        }
        val customChip = Chip(chipContext).apply {
            id = View.generateViewId()
            text = activity.getString(R.string.interval_custom)
            isCheckable = true
        }
        presets.addView(customChip)
        // «Personalizza» resta scelta mentre si usano −/+, anche se il valore passa
        // per una chip (es. 60 s): il contatore non sparisce sotto il dito.
        customMode = savedInstanceState?.getBoolean(KEY_CUSTOM)
            ?: !IntervalSteps.isPreset(prefs.intervalSeconds)
        // Assegnato sotto: show() lo stacca e riattacca a ogni sincronizzazione.
        var chipListener: ChipGroup.OnCheckedStateChangeListener? = null
        fun show() {
            val current = prefs.intervalSeconds
            label.text = activity.getString(R.string.interval_label, Prefs.formatInterval(current))
            val custom = customMode || !IntervalSteps.isPreset(current)
            presets.setOnCheckedStateChangeListener(null)
            val selected = if (custom) customChip else (0 until presets.childCount)
                .map { presets.getChildAt(it) as Chip }
                .first { it.tag == current }
            presets.check(selected.id)
            presets.setOnCheckedStateChangeListener(chipListener)
            stepper.visibility = if (custom) View.VISIBLE else View.GONE
            val text = activity.getString(R.string.interval_value, Prefs.formatInterval(current))
            if (value.text.toString() != text) value.text = text
            minus.isEnabled = current > Prefs.MIN_INTERVAL_S
            plus.isEnabled = current < Prefs.MAX_INTERVAL_S
        }
        /** Unico percorso di salvataggio per chip e contatore: subito, senza messaggi. */
        fun save(v: Int) {
            val changed = v != prefs.intervalSeconds
            prefs.intervalSeconds = v
            show()
            if (changed) scheduleRestart()
        }
        chipListener = ChipGroup.OnCheckedStateChangeListener { group, checkedIds ->
            val chip = checkedIds.firstOrNull()?.let { group.findViewById<Chip>(it) }
            when {
                // Deselezione della chip già scelta: si risincronizza e basta.
                chip == null -> show()
                chip === customChip -> {
                    customMode = true
                    show()
                }
                else -> {
                    customMode = false
                    val v = chip.tag as Int
                    if (v == prefs.intervalSeconds) show() else save(v)
                }
            }
        }
        show()
        minus.setOnClickListener { save(IntervalSteps.prev(prefs.intervalSeconds)) }
        plus.setOnClickListener { save(IntervalSteps.next(prefs.intervalSeconds)) }
    }

    /** «Personalizza» scelta: a rotazione il contatore resta aperto. */
    fun onSaveInstanceState(outState: Bundle) {
        outState.putBoolean(KEY_CUSTOM, customMode)
    }

    /**
     * Riavvio del controllo dopo un cambio d'intervallo, ritardato di
     * [INTERVAL_RESTART_DELAY_MS]: una raffica di −/+ dà un solo controllo, col valore
     * finale. Chi lascia la schermata prima lo fa partire subito ([flushRestart]).
     */
    private fun scheduleRestart() {
        val root = activity.findViewById<View>(R.id.root)
        pendingRestart?.let { root.removeCallbacks(it) }
        val restart = Runnable {
            pendingRestart = null
            restartIfRunning()
        }
        pendingRestart = restart
        root.postDelayed(restart, INTERVAL_RESTART_DELAY_MS)
    }

    /** Intervallo cambiato da poco: il servizio lo usa comunque (da onPause). */
    fun flushRestart() {
        val pending = pendingRestart ?: return
        activity.findViewById<View>(R.id.root).removeCallbacks(pending)
        pending.run()
    }

    companion object {
        /** «Personalizza» dell'intervallo in savedInstanceState (stessa chiave di prima). */
        const val KEY_CUSTOM = "interval_custom"

        /** Attesa tra l'ultimo cambio d'intervallo e il controllo che lo applica. */
        const val INTERVAL_RESTART_DELAY_MS = 700L
    }
}

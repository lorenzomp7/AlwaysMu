package com.alwaysmu.app

import android.content.Context
import android.text.Editable
import android.text.SpannableString
import android.text.Spanned
import android.text.TextWatcher
import android.text.style.RelativeSizeSpan
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.ArrayAdapter
import android.widget.CheckedTextView
import android.widget.EditText
import android.widget.ListView
import android.widget.TextView
import androidx.annotation.StringRes
import androidx.appcompat.app.AlertDialog

/**
 * Testo delle capacità dichiarate da un'app (Piano N° 42), nell'ordine
 * della policy e solo per quelle presenti («ripresa senza aprire l'app,
 * tasto diretto, ricerca vuota»); null se nessuna, così il sottotitolo
 * compare solo per le app comandabili. La ricerca vuota segnala l'opt-in
 * spento (Piano N° 13, [emptySearchOptIn]) quando lo è: l'annotazione
 * non promette un comando che AlwaysMu non invierà. Usato dal dialogo di
 * scelta app e dal suggerimento della prima configurazione.
 */
fun commandCapabilityText(
    context: Context,
    capabilities: List<CommandCapability>,
    emptySearchOptIn: Boolean,
): String? {
    if (capabilities.isEmpty()) return null
    val noteOptInOff = CommandableAppsPolicy.emptySearchNeedsOptInNote(capabilities, emptySearchOptIn)
    return capabilities.distinct().joinToString(", ") { capability ->
        context.getString(
            when (capability) {
                CommandCapability.RESUME_WITHOUT_OPENING -> R.string.app_capability_resume
                CommandCapability.DIRECT_BUTTON -> R.string.app_capability_direct_button
                CommandCapability.EMPTY_SEARCH ->
                    if (noteOptInOff) R.string.app_capability_empty_search_off
                    else R.string.app_capability_empty_search
            },
        )
    }
}

/**
 * Etichetta della voce «App musicale predefinita» (Piano N° 42) dalla
 * risoluzione fresca: con l'app risolta quando è nota (segnalando se
 * non ha un'icona nel launcher: comandabile solo senza apertura),
 * altrimenti il fallback onesto (nessuna impostata, o AlwaysMu stessa).
 */
fun defaultMusicAppLabel(context: Context, resolution: DefaultMusicAppResolution): String =
    when {
        resolution.decision.packageName != null && !resolution.decision.canOpen &&
            resolution.label != null ->
            context.getString(R.string.default_music_app_resolved_no_launcher, resolution.label)
        resolution.decision.packageName != null && !resolution.decision.canOpen ->
            context.getString(R.string.default_music_app_no_launcher)
        resolution.decision.packageName != null && resolution.label != null ->
            context.getString(R.string.default_music_app_resolved, resolution.label)
        resolution.decision.fallback == DefaultMusicAppFallback.SELF ->
            context.getString(R.string.default_music_app_self)
        resolution.decision.packageName != null ->
            context.getString(R.string.default_music_app)
        else -> context.getString(R.string.default_music_app_none)
    }

/**
 * Voce «App musicale predefinita» in testa al dialogo (Piano N° 42):
 * chiave speciale salvabile come scelta, etichetta risolta se nota e
 * pacchetto risolto per annotarne le capacità se comandabile (senza
 * launcher solo ripresa e tasto diretto, mai ricerca vuota).
 * [emptySearchOptIn] è l'opt-in ricerca vuota del pacchetto risolto.
 */
fun defaultMusicAppEntry(
    context: Context,
    resolution: DefaultMusicAppResolution,
    emptySearchOptIn: Boolean,
): AppPickerEntry = AppPickerEntry(
    key = DefaultMusicAppPolicy.KEY,
    label = defaultMusicAppLabel(context, resolution),
    resolvedPackage = resolution.decision.packageName,
    resolvedWithoutLauncher =
        resolution.decision.packageName != null && !resolution.decision.canOpen,
    emptySearchOptIn = emptySearchOptIn,
)

/**
 * Dialogo condiviso di scelta app con ricerca (Piano N° 63), usato da
 * «Altra app…» in [MainActivity] e dal pulsante app del profilo in
 * [DevicesActivity]. Il menù principale resta non modificabile
 * (`inputType="none"`): la ricerca vive solo in questo dialogo, che si
 * apre senza tastiera e la mostra solo toccando il campo.
 *
 * [checkedIndex] è la voce selezionata in [entries] (fuori intervallo =
 * nessuna); filtrando, la spunta segue la voce se resta visibile e si
 * toglie se esce dai risultati, per tornare quando la ricerca si allarga.
 * [onPick] è chiamato una volta sola alla scelta, [onCancel] una volta
 * sola se si annulla (pulsante, indietro o tocco fuori) e mai dopo una
 * scelta. Restituisce il dialogo mostrato, così chi lo apre può
 * registrarlo e chiuderlo con la schermata.
 */
fun showAppPicker(
    context: Context,
    @StringRes titleRes: Int,
    entries: List<AppPickerEntry>,
    checkedIndex: Int,
    onPick: (AppPickerEntry) -> Unit,
    onCancel: () -> Unit,
): AlertDialog {
    val view = LayoutInflater.from(context).inflate(R.layout.dialog_app_picker, null)
    val search = view.findViewById<EditText>(R.id.appPickerSearch)
    val list = view.findViewById<ListView>(R.id.appPickerList)
    val empty = view.findViewById<TextView>(R.id.appPickerEmpty)

    val visible = entries.toMutableList()
    val adapter = object : ArrayAdapter<AppPickerEntry>(context, R.layout.item_app_picker, visible) {
        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val row = super.getView(position, convertView, parent) as CheckedTextView
            val entry = getItem(position)
            // Sottotitolo condizionale (Piano N° 42): solo per le app
            // comandabili, seconda riga più piccola nella stessa
            // CheckedTextView (la spunta di scelta singola resta quella
            // del tema e TalkBack legge etichetta e capacità insieme).
            val subtitle = entry?.let {
                commandCapabilityText(context, it.capabilities, it.emptySearchOptIn)
            }
                ?.let { context.getString(R.string.app_picker_commandable, it) }
            row.text = if (entry == null || subtitle == null) {
                entry?.label
            } else {
                val text = "${entry.label}\n$subtitle"
                SpannableString(text).apply {
                    setSpan(
                        RelativeSizeSpan(0.85f),
                        entry.label.length + 1,
                        text.length,
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
                    )
                }
            }
            return row
        }
    }
    list.adapter = adapter
    list.choiceMode = ListView.CHOICE_MODE_SINGLE
    list.emptyView = empty
    val checkedEntry = entries.getOrNull(checkedIndex)
    if (checkedEntry != null) list.setItemChecked(checkedIndex, true)

    search.addTextChangedListener(object : TextWatcher {
        override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
        override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
        override fun afterTextChanged(s: Editable?) {
            val filtered = AppSearchPolicy.filter(entries, s?.toString().orEmpty())
            visible.clear()
            visible.addAll(filtered)
            val checkedVisible = checkedEntry?.let { entry ->
                filtered.indexOfFirst { it === entry }
            } ?: -1
            if (checkedVisible >= 0) list.setItemChecked(checkedVisible, true) else list.clearChoices()
            adapter.notifyDataSetChanged()
        }
    })
    // «Cerca» sulla tastiera chiude solo la tastiera: il filtro è già applicato.
    search.setOnEditorActionListener { _, actionId, _ ->
        if (actionId != EditorInfo.IME_ACTION_SEARCH) return@setOnEditorActionListener false
        val imm = context.getSystemService(InputMethodManager::class.java)
        imm?.hideSoftInputFromWindow(search.windowToken, 0)
        true
    }

    var picked = false
    var cancelled = false
    fun cancelOnce() {
        if (picked || cancelled) return
        cancelled = true
        onCancel()
    }

    val dialog = AlertDialog.Builder(context)
        .setTitle(titleRes)
        .setView(view)
        .setNegativeButton(android.R.string.cancel) { _, _ -> cancelOnce() }
        .setOnCancelListener { cancelOnce() }
        .create()

    list.setOnItemClickListener { _, _, position, _ ->
        val entry = visible.getOrNull(position) ?: return@setOnItemClickListener
        picked = true
        onPick(entry)
        dialog.dismiss()
    }

    // Tastiera chiusa all'apertura; se l'utente la apre, il dialogo si ridimensiona.
    dialog.window?.setSoftInputMode(
        WindowManager.LayoutParams.SOFT_INPUT_STATE_HIDDEN or
            WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE,
    )
    dialog.show()
    return dialog
}

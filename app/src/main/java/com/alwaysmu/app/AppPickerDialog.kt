package com.alwaysmu.app

import android.content.Context
import android.text.Editable
import android.text.TextWatcher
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
            row.text = getItem(position)?.label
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

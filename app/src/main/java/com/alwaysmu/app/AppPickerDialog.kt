package com.alwaysmu.app

import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.SpannableString
import android.text.Spanned
import android.text.TextWatcher
import android.text.style.RelativeSizeSpan
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.accessibility.AccessibilityNodeInfo
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.BaseAdapter
import android.widget.CheckedTextView
import android.widget.EditText
import android.widget.ListView
import android.widget.TextView
import androidx.annotation.StringRes
import androidx.core.view.ViewCompat
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.textfield.TextInputLayout
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Testo delle capacità dichiarate da un'app (Piano N° 42), nell'ordine
 * della policy e solo per quelle presenti («ripresa senza aprire l'app,
 * tasto diretto, ricerca vuota»); null se nessuna, così il sottotitolo
 * compare solo per le app comandabili. La ricerca vuota segnala l'opt-in
 * spento (Piano N° 13, [emptySearchOptIn]) quando lo è: l'annotazione
 * non promette un comando che AlwaysMu non invierà. Usato dal
 * suggerimento della prima configurazione (il pannello di scelta mostra
 * solo «comandabile senza aprirla»).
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
 * Etichetta della voce «App musicale predefinita del telefono» (Piano N° 42) dalla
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
 * Voce «App musicale predefinita del telefono» in testa al dialogo (Piano N° 42):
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
 * Pannello condiviso di scelta app (Piano N° 63) con l'elenco già pronto:
 * vecchia firma, tenuta per i punti d'uso attuali, che chiama
 * [showAppPicker] con caricamento con `{ entries }`. [checkedIndex] è la
 * voce selezionata in [entries] (fuori intervallo = nessuna).
 */
fun showAppPicker(
    context: Context,
    @StringRes titleRes: Int,
    entries: List<AppPickerEntry>,
    checkedIndex: Int,
    onPick: (AppPickerEntry) -> Unit,
    onCancel: () -> Unit,
): Dialog {
    val checkedEntry = entries.getOrNull(checkedIndex)
    return showAppPicker(
        context = context,
        titleRes = titleRes,
        loadEntries = { entries },
        isChecked = { it === checkedEntry },
        onPick = onPick,
        onCancel = onCancel,
    )
}

/** Un solo thread per elenco e icone del pannello: mai sul thread principale. */
private val appPickerExecutor: ExecutorService by lazy { Executors.newSingleThreadExecutor() }

/** Elemento dell'elenco: intestazione di sezione o voce sceglibile. */
private sealed class AppPickerRow {
    data class Header(val kind: AppPickerSectionKind) : AppPickerRow()
    data class Item(val entry: AppPickerEntry) : AppPickerRow()
}

/** Titolo di una sezione con intestazione; null per le voci di testa. */
@StringRes
private fun sectionTitle(kind: AppPickerSectionKind): Int? = when (kind) {
    AppPickerSectionKind.HEAD -> null
    AppPickerSectionKind.CATALOG -> R.string.app_picker_section_catalog
    AppPickerSectionKind.COMMANDABLE -> R.string.app_picker_section_commandable
    AppPickerSectionKind.OTHER -> R.string.app_picker_section_other
}

/**
 * Intestazioni di sezione per TalkBack: la riga non è selezionabile
 * (`isEnabled` false nell'adapter), ma va letta come intestazione e non
 * come «disattivata». Il delegato proprio impedisce anche che l'elenco
 * metta il suo, che la segnerebbe disattivata.
 */
private object SectionHeaderAccessibility : View.AccessibilityDelegate() {
    override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
        super.onInitializeAccessibilityNodeInfo(host, info)
        info.isEnabled = true
        info.isClickable = false
        info.isFocusable = true
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) info.isHeading = true
    }
}

/** Righe da mostrare: intestazione (se la sezione ne ha una) seguita dalle sue voci. */
private fun pickerRows(sections: List<AppPickerSection>): List<AppPickerRow> =
    sections.flatMap { section ->
        val header = if (sectionTitle(section.kind) != null) listOf(AppPickerRow.Header(section.kind)) else emptyList()
        header + section.items.map { AppPickerRow.Item(it) }
    }

/**
 * Pacchetto di cui mostrare l'icona: quello risolto per la predefinita,
 * il pacchetto installato di un'app del catalogo, altrimenti la chiave.
 */
private fun iconPackage(pm: PackageManager, entry: AppPickerEntry): String? {
    entry.resolvedPackage?.let { return it }
    val key = entry.key ?: return null
    if (DefaultMusicAppPolicy.isDefaultKey(key)) return null
    return MusicApp.findKnown(key)?.installedPackage(pm) ?: key
}

/** Icona dell'app o null (pacchetto assente o illeggibile): solo dal thread del pannello. */
private fun loadAppIcon(pm: PackageManager, entry: AppPickerEntry): Drawable? {
    val pkg = iconPackage(pm, entry) ?: return null
    return try {
        pm.getApplicationIcon(pkg)
    } catch (e: PackageManager.NameNotFoundException) {
        null
    } catch (e: RuntimeException) {
        null
    }
}

/**
 * Pannello dal basso condiviso di scelta app con ricerca e sezioni (Piano
 * N° 63), usato da [showMainAppPicker] (campo «App da avviare» e prima
 * configurazione) e dal pulsante app del profilo in [DevicesActivity].
 * La ricerca vive solo qui; il pannello si apre
 * aperto del tutto (niente stato intermedio) e senza tastiera, che compare
 * solo toccando il campo.
 *
 * [loadEntries] gira sul thread del pannello (mai sul principale): nel
 * frattempo restano 6 righe-sagoma statiche e «Carico le app…» in regione
 * live; il risultato si mostra sul thread principale solo se il pannello è
 * ancora aperto. Poi si caricano le icone (40dp), sempre in background.
 * Le voci sono divise da [AppSearchPolicy.sections]: voci di testa in cima,
 * poi «App del catalogo» (app note di [MusicApp.KNOWN]), «Comandabili
 * senza aprirla» e «Altre app», con intestazioni per TalkBack.
 *
 * [isChecked] dice quale voce è selezionata; filtrando, la spunta segue la
 * voce se resta visibile e si toglie se esce dai risultati. [onPick] è
 * chiamato una volta sola alla scelta, [onCancel] una volta sola se si
 * annulla («Annulla», indietro, tocco fuori o trascinamento in basso) e
 * mai dopo una scelta. Restituisce il pannello mostrato, così chi lo apre
 * può registrarlo e chiuderlo con la schermata.
 */
fun showAppPicker(
    context: Context,
    @StringRes titleRes: Int,
    loadEntries: () -> List<AppPickerEntry>,
    isChecked: (AppPickerEntry) -> Boolean,
    onPick: (AppPickerEntry) -> Unit,
    onCancel: () -> Unit,
): Dialog {
    val dialog = BottomSheetDialog(context)
    val view = LayoutInflater.from(context).inflate(R.layout.dialog_app_picker, null)
    val title = view.findViewById<TextView>(R.id.appPickerTitle)
    val cancelButton = view.findViewById<View>(R.id.appPickerCancel)
    val search = view.findViewById<EditText>(R.id.appPickerSearch)
    val list = view.findViewById<ListView>(R.id.appPickerList)
    val empty = view.findViewById<TextView>(R.id.appPickerEmpty)
    val skeleton = view.findViewById<View>(R.id.appPickerSkeleton)
    val loading = view.findViewById<TextView>(R.id.appPickerLoading)
    title.setText(titleRes)
    ViewCompat.setAccessibilityHeading(title, true)

    val inflater = LayoutInflater.from(context)
    val iconSize = (40 * context.resources.displayMetrics.density).toInt()
    val icons = HashMap<AppPickerEntry, Drawable>()
    var entries: List<AppPickerEntry> = emptyList()
    var catalogKeys: Set<String> = emptySet()
    val rows = mutableListOf<AppPickerRow>()

    val adapter = object : BaseAdapter() {
        override fun getCount(): Int = rows.size
        override fun getItem(position: Int): AppPickerRow = rows[position]
        override fun getItemId(position: Int): Long = position.toLong()
        override fun getViewTypeCount(): Int = 2
        override fun getItemViewType(position: Int): Int = if (rows[position] is AppPickerRow.Header) 0 else 1
        override fun areAllItemsEnabled(): Boolean = false
        override fun isEnabled(position: Int): Boolean = rows.getOrNull(position) is AppPickerRow.Item

        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View =
            when (val row = rows[position]) {
                is AppPickerRow.Header -> {
                    val header = (convertView as? TextView)
                        ?: inflater.inflate(R.layout.item_app_picker_header, parent, false) as TextView
                    sectionTitle(row.kind)?.let { header.setText(it) }
                    ViewCompat.setAccessibilityHeading(header, true)
                    header.accessibilityDelegate = SectionHeaderAccessibility
                    header
                }
                is AppPickerRow.Item -> itemView(row.entry, convertView, parent)
            }

        private fun itemView(entry: AppPickerEntry, convertView: View?, parent: ViewGroup): View {
            val item = (convertView as? CheckedTextView)
                ?: inflater.inflate(R.layout.item_app_picker, parent, false) as CheckedTextView
            // Sottotitolo condizionale (Piano N° 42): solo per le app
            // comandabili, seconda riga più piccola nella stessa
            // CheckedTextView (la spunta di scelta singola resta quella
            // del tema e TalkBack legge etichetta e capacità insieme).
            val subtitle = if (AppSearchPolicy.showsCommandableSubtitle(entry.capabilities)) {
                context.getString(R.string.app_picker_commandable)
            } else {
                null
            }
            item.text = if (subtitle == null) {
                entry.label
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
            // Icona a 40dp; finché non è caricata, uno spazio vuoto della
            // stessa misura tiene allineate le etichette.
            val icon = icons[entry] ?: ColorDrawable(0)
            icon.setBounds(0, 0, iconSize, iconSize)
            item.setCompoundDrawablesRelative(icon, null, null, null)
            return item
        }
    }
    list.adapter = adapter
    list.choiceMode = ListView.CHOICE_MODE_SINGLE

    fun refresh(query: String) {
        rows.clear()
        rows.addAll(pickerRows(AppSearchPolicy.sections(entries, query, catalogKeys)))
        val checkedVisible = rows.indexOfFirst { it is AppPickerRow.Item && isChecked(it.entry) }
        if (checkedVisible >= 0) list.setItemChecked(checkedVisible, true) else list.clearChoices()
        adapter.notifyDataSetChanged()
    }

    var loaded = false
    search.addTextChangedListener(object : TextWatcher {
        override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
        override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
        override fun afterTextChanged(s: Editable?) {
            if (loaded) refresh(s?.toString().orEmpty())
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
    cancelButton.setOnClickListener { dialog.cancel() }
    dialog.setOnCancelListener { cancelOnce() }

    list.setOnItemClickListener { _, _, position, _ ->
        val entry = (rows.getOrNull(position) as? AppPickerRow.Item)?.entry
            ?: return@setOnItemClickListener
        picked = true
        onPick(entry)
        dialog.dismiss()
    }

    dialog.setContentView(view)
    dialog.behavior.state = BottomSheetBehavior.STATE_EXPANDED
    dialog.behavior.skipCollapsed = true
    // Tastiera chiusa all'apertura; se l'utente la apre, il pannello si ridimensiona.
    dialog.window?.setSoftInputMode(
        WindowManager.LayoutParams.SOFT_INPUT_STATE_HIDDEN or
            WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE,
    )
    // Chiusura vista da un ascoltatore interno, non dal listener di chiusura
    // del pannello (chi lo apre può sostituirlo): la vista si stacca alla
    // chiusura e quando l'Activity viene distrutta (anche alla rotazione).
    // Il thread del pannello legge solo questo flag, mai lo stato del pannello.
    val closed = AtomicBoolean(false)
    view.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
        override fun onViewAttachedToWindow(v: View) {}
        override fun onViewDetachedFromWindow(v: View) {
            closed.set(true)
        }
    })
    fun gone(): Boolean = closed.get() || (context as? Activity)?.isDestroyed == true

    dialog.show()
    // Testo impostato dopo show(): la regione live lo annuncia.
    loading.setText(R.string.app_picker_loading)

    val main = Handler(Looper.getMainLooper())
    val pm = context.packageManager
    appPickerExecutor.execute {
        if (closed.get()) return@execute
        val result = try {
            loadEntries()
        } catch (e: RuntimeException) {
            emptyList()
        }
        val catalog = result.mapNotNull { it.key }
            .filter { MusicApp.findKnown(it) != null }
            .toSet()
        main.post {
            if (gone()) return@post
            entries = result
            catalogKeys = catalog
            loaded = true
            skeleton.visibility = View.GONE
            loading.visibility = View.GONE
            list.visibility = View.VISIBLE
            list.emptyView = empty
            refresh(search.text?.toString().orEmpty())
            // Annuncio della comparsa dell'elenco (le sagome erano nascoste a TalkBack).
            view.announceForAccessibility(
                context.getString(R.string.app_picker_loaded, result.size),
            )
        }
        // Icone dopo l'elenco, a gruppi, finché il pannello resta aperto.
        val batch = HashMap<AppPickerEntry, Drawable>()
        for ((index, entry) in result.withIndex()) {
            if (closed.get()) return@execute
            loadAppIcon(pm, entry)?.let { batch[entry] = it }
            if (batch.isNotEmpty() && (batch.size >= 8 || index == result.lastIndex)) {
                val ready = HashMap(batch)
                batch.clear()
                main.post {
                    if (gone()) return@post
                    icons.putAll(ready)
                    adapter.notifyDataSetChanged()
                }
            }
        }
    }
    return dialog
}

/**
 * Pannello di scelta dell'app musicale (Piano N° 63), usato dal campo «App da avviare» della
 * pagina principale e dal passo 1 della prima configurazione (Piano N° 57): app note installate
 * (pacchetto reale, etichetta canonica) unite a quelle del launcher, senza AlwaysMu, con le
 * capacità dichiarate annotate e le comandabili prima (Piano N° 42, evidenze fresche
 * all'apertura, nessuna cache; ricerca vuota con opt-in spento segnalato), voce «App musicale
 * predefinita» in testa con etichetta risolta se nota e capacità del pacchetto risolto.
 * Tutte le query (PackageManager, etichette, capacità, app predefinita) e le letture delle
 * preferenze girano in `loadEntries` sull'executor del pannello, mai sul thread principale.
 * Sola annotazione: l'app scelta cambia solo al tocco dell'utente; [onPicked] riceve se l'app
 * è cambiata. Chi lo apre lo registra e lo chiude con la schermata.
 */
fun showMainAppPicker(
    context: Context,
    prefs: Prefs,
    music: MusicController,
    onPicked: (changed: Boolean) -> Unit,
    onCancel: () -> Unit,
): Dialog {
    // Scritta dentro loadEntries; letta in isChecked dopo che il risultato è tornato
    // sul thread principale (passaggio per la coda dei messaggi).
    var selectedKey = ""
    val packageManager = context.packageManager
    return showAppPicker(
        context = context,
        titleRes = R.string.other_app_title,
        loadEntries = {
            selectedKey = prefs.selectedApp.key
            // Opzione del dispositivo attivo (Piano N° 13): la stessa per ogni app.
            val searchChosen = EmptyResumePolicy.searchChosen(
                DeviceProfileCodec.parse(prefs.deviceProfilesRaw), music.activeOutputKey(music.currentOutputKind(), null),
            )
            val known = MusicApp.KNOWN.mapNotNull { app ->
                app.installedPackage(packageManager)?.let { pkg ->
                    AppPickerEntry(pkg, app.label, emptySearchOptIn = searchChosen)
                }
            }
            val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            val installed = packageManager.queryIntentActivities(launcher, 0)
                .map {
                    val pkg = it.activityInfo.packageName
                    AppPickerEntry(
                        pkg,
                        it.loadLabel(packageManager).toString(),
                        emptySearchOptIn = searchChosen,
                    )
                }
            val resolution = music.defaultMusicAppResolution()
            val defaultEntry = defaultMusicAppEntry(
                context,
                resolution,
                emptySearchOptIn = searchChosen && resolution.decision.packageName != null,
            )
            music.commandableEntries(
                listOf(defaultEntry) +
                    AppSearchPolicy.mergeKnownAndInstalled(known, installed, context.packageName),
            )
        },
        isChecked = { entry -> AppSearchPolicy.isSelectedMain(entry.key, selectedKey) },
        onPick = { entry ->
            val app = AppSearchPolicy.musicAppFor(entry) ?: return@showAppPicker
            val changed = app.key != prefs.selectedApp.key
            prefs.selectedApp = app
            onPicked(changed)
        },
        onCancel = onCancel,
    )
}

/**
 * Testo del campo «App da avviare» (Piano N° 63): la predefinita (Piano N° 42) con l'etichetta
 * risolta se nota, «Altra app: …» per un'app fuori catalogo, «…, non installata» se manca.
 */
fun selectedMainAppLabel(context: Context, music: MusicController, selected: MusicApp): String =
    when {
        selected.isDefaultChoice -> defaultMusicAppLabel(context, music.defaultMusicAppResolution())
        MusicApp.findKnown(selected.key) == null ->
            context.getString(R.string.other_app_selected, selected.label)
        !selected.isInstalled(context.packageManager) ->
            context.getString(R.string.not_installed, selected.label)
        else -> selected.label
    }

/**
 * Collega un campo di sola lettura e la sua freccia al pannello di scelta app: tocco sul campo o
 * sulla freccia chiama [onOpen]. Per TalkBack il campo si legge come pulsante e l'azione di tocco
 * dice «Scegli l'app musicale» (Piano N° 62).
 */
fun bindAppField(layout: TextInputLayout, field: View, onOpen: () -> Unit) {
    field.setOnClickListener { onOpen() }
    layout.setEndIconOnClickListener { onOpen() }
    // Si estende il delegato di Material (non lo si sostituisce): l'etichetta «App da avviare» resta letta.
    layout.setTextInputAccessibilityDelegate(object : TextInputLayout.AccessibilityDelegate(layout) {
        override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfoCompat) {
            super.onInitializeAccessibilityNodeInfo(host, info)
            info.className = android.widget.Button::class.java.name
            info.addAction(
                AccessibilityNodeInfoCompat.AccessibilityActionCompat(
                    AccessibilityNodeInfoCompat.ACTION_CLICK,
                    host.context.getString(R.string.app_menu_choose),
                ),
            )
        }
    })
}

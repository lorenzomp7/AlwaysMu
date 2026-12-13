package com.alwaysmu.app

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.graphics.drawable.Icon

/**
 * Pubblicazione delle scorciatoie dinamiche del launcher (Piano N° 64):
 * «Controlla ora · Pausa 1 ora · Ferma» ([ShortcutAction]) con etichette
 * italiane e icona dell'app, associate a [MainActivity] (pressione lunga
 * sull'icona) e con intent esplicito verso [ShortcutActivity], attività non
 * esportata. Niente token e niente scorciatoie statiche nel manifest.
 *
 * Passaggio dalla versione con i token: le scorciatoie ritirate («avvia»,
 * «pausa_15», [ShortcutPolicy.RETIRED_IDS]) si tolgono dalle dinamiche e,
 * se salvate sulla schermata Home, si disattivano con «Scorciatoia non più
 * disponibile»; quelle ancora valide salvate sulla Home ricevono l'intent
 * nuovo senza token con [ShortcutManager.updateShortcuts]. Il vecchio file
 * dei token (`alwaysmu_shortcuts`) si cancella una volta per processo.
 */
object ShortcutPublisher {

    /** Nome del vecchio file dei token (Piano N° 64, versione precedente). */
    private const val LEGACY_TOKENS_FILE = "alwaysmu_shortcuts"

    @Volatile
    private var legacyCleaned = false

    /**
     * Pubblica le scorciatoie; true se Android ha accettato la
     * pubblicazione. Manager assente, limite di frequenza attivo, massimo di
     * scorciatoie nullo o eccezioni di Android valgono false, in silenzio:
     * alla prossima apertura si riprova. [regenerate] è ignorato (non ci
     * sono più token da rigenerare): la firma resta per i chiamanti attuali.
     */
    @Suppress("UNUSED_PARAMETER")
    fun publish(context: Context, regenerate: Boolean = false): Boolean {
        cleanLegacyTokens(context)
        return try {
            val manager = context.getSystemService(ShortcutManager::class.java) ?: return false
            if (manager.isRateLimitingActive) return false
            val actions = ShortcutPolicy.truncate(
                ShortcutAction.entries, manager.maxShortcutCountPerActivity,
            )
            if (actions.isEmpty()) return false

            // Via le scorciatoie ritirate: dalle dinamiche e, se salvate sulla
            // Home, disattivate con un messaggio invece di non fare niente.
            manager.removeDynamicShortcuts(ShortcutPolicy.RETIRED_IDS)
            manager.disableShortcuts(
                ShortcutPolicy.RETIRED_IDS,
                context.getString(R.string.shortcut_disabled),
            )

            val shortcuts = actions.map { shortcutInfo(context, it) }
            // Prima l'aggiornamento (raggiunge anche le scorciatoie già
            // salvate sulla schermata Home, che così perdono il vecchio
            // token), poi l'insieme dinamico completo.
            val updated = manager.updateShortcuts(shortcuts)
            val published = manager.setDynamicShortcuts(shortcuts)
            updated && published
        } catch (_: Exception) {
            false
        }
    }

    /**
     * Segnala ad Android l'uso di una scorciatoia, così il launcher può
     * ordinarle per uso. Solo dopo un dispatch ([ShortcutActivity]); gli
     * errori si ignorano in silenzio.
     */
    fun reportUsed(context: Context, action: ShortcutAction) {
        try {
            context.getSystemService(ShortcutManager::class.java)
                ?.reportShortcutUsed(action.id)
        } catch (_: Exception) {
            // Nessun effetto da segnalare: la scorciatoia ha già agito.
        }
    }

    /** Cancella il vecchio file dei token, una volta per processo, in silenzio. */
    private fun cleanLegacyTokens(context: Context) {
        if (legacyCleaned) return
        legacyCleaned = true
        try {
            context.deleteSharedPreferences(LEGACY_TOKENS_FILE)
        } catch (_: Exception) {
            // Alla prossima apertura dell'app si riprova.
            legacyCleaned = false
        }
    }

    private fun shortcutInfo(context: Context, action: ShortcutAction): ShortcutInfo {
        val intent = Intent(context, ShortcutActivity::class.java)
            .setAction(Intent.ACTION_VIEW)
            .putExtra(ShortcutActivity.EXTRA_ACTION, action.id)
        val (shortLabel, longLabel) = when (action) {
            ShortcutAction.CONTROLLA_ORA ->
                R.string.shortcut_controlla_ora to R.string.shortcut_controlla_ora_long
            ShortcutAction.PAUSA_1H -> R.string.shortcut_pausa_1h to R.string.shortcut_pausa_1h_long
            ShortcutAction.FERMA -> R.string.shortcut_ferma to R.string.shortcut_ferma_long
        }
        return ShortcutInfo.Builder(context, action.id)
            .setShortLabel(context.getString(shortLabel))
            .setLongLabel(context.getString(longLabel))
            .setIcon(Icon.createWithResource(context, R.mipmap.ic_launcher))
            .setRank(action.rank)
            .setActivity(ComponentName(context, MainActivity::class.java))
            .setIntent(intent)
            .build()
    }
}

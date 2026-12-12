package com.alwaysmu.app

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.graphics.drawable.Icon
import java.security.SecureRandom

/**
 * Pubblicazione delle scorciatoie dinamiche del launcher (Piano N° 64):
 * quattro azioni ([ShortcutAction]) con etichette italiane e icona
 * dell'app, associate a [MainActivity] (pressione lunga sull'icona) e con
 * intent esplicito verso [ShortcutActivity], che valida il token segreto
 * dell'azione prima di ogni effetto. Niente scorciatoie statiche nel
 * manifest: solo queste dinamiche, così i token restano nascosti.
 *
 * I token (16 byte da [SecureRandom] per azione, esadecimale minuscolo) li
 * genera l'app: non li conosce nessuno, non si mostrano e non si registrano
 * mai. Si salvano nel file di preferenze dedicato escluso dal backup
 * ([Prefs.shortcuts]) con commit sincrono *prima* di pubblicare, e si
 * pubblica solo se il commit riesce: una scorciatoia pubblicata deve sempre
 * portare il token già salvato. La rotazione avviene solo se un token manca
 * o è corrotto ([ShortcutPolicy.needsGeneration]) o su richiesta manuale
 * («Rigenera le scorciatoie» in «Servizio»); a ogni apertura di
 * [MainActivity] si ripubblica con i token salvati, senza ruotarli.
 */
object ShortcutPublisher {

    private val secureRandom = SecureRandom()

    /**
     * Pubblica le scorciatoie, rigenerando prima i token se [regenerate]
     * (richiesta manuale) o se quelli salvati mancano o sono corrotti.
     * true se Android ha accettato la pubblicazione. Manager assente,
     * limite di frequenza attivo, massimo di scorciatoie nullo, commit dei
     * token fallito o eccezioni di Android valgono false, in silenzio e
     * senza mai esporre un token: alla prossima apertura si riprova.
     * Il limite di frequenza si guarda prima di ruotare i token, così una
     * pubblicazione rifiutata non invalida le scorciatoie già in giro.
     */
    fun publish(context: Context, regenerate: Boolean): Boolean {
        return try {
            val manager = context.getSystemService(ShortcutManager::class.java) ?: return false
            if (manager.isRateLimitingActive) return false
            val actions = ShortcutPolicy.truncate(
                ShortcutAction.entries, manager.maxShortcutCountPerActivity,
            )
            if (actions.isEmpty()) return false

            val prefs = Prefs(context)
            var tokens = prefs.shortcutTokens()
            if (regenerate || ShortcutPolicy.needsGeneration(tokens)) {
                tokens = generateTokens()
                // Commit sincrono prima di pubblicare: se non riesce, le
                // scorciatoie in giro restano quelle vecchie e valide.
                if (!prefs.storeShortcutTokens(tokens)) return false
            }

            // Qui ogni token c'è ed è valido: o era salvato così, o è appena
            // stato generato e committato. Se manca, non si pubblica niente.
            val shortcuts = actions.map { action ->
                val token = tokens[action] ?: return false
                shortcutInfo(context, action, token)
            }
            // Prima l'aggiornamento (raggiunge anche le scorciatoie già
            // salvate sulla schermata Home, che così ricevono i token
            // nuovi), poi l'insieme dinamico completo.
            val updated = manager.updateShortcuts(shortcuts)
            val published = manager.setDynamicShortcuts(shortcuts)
            updated && published
        } catch (_: Exception) {
            false
        }
    }

    /**
     * Segnala ad Android l'uso di una scorciatoia valida, così il launcher
     * può ordinarle per uso. Solo dopo un dispatch valido
     * ([ShortcutActivity]); gli errori si ignorano in silenzio.
     */
    fun reportUsed(context: Context, action: ShortcutAction) {
        try {
            context.getSystemService(ShortcutManager::class.java)
                ?.reportShortcutUsed(action.id)
        } catch (_: Exception) {
            // Nessun effetto da segnalare: la scorciatoia ha già agito.
        }
    }

    /** Quattro token nuovi, distinti tra loro, uno per azione. */
    private fun generateTokens(): Map<ShortcutAction, String> {
        val tokens = mutableMapOf<ShortcutAction, String>()
        for (action in ShortcutAction.entries) {
            var token: String
            do {
                val bytes = ByteArray(ShortcutPolicy.TOKEN_BYTES)
                secureRandom.nextBytes(bytes)
                token = ShortcutPolicy.encodeHex(bytes)
            } while (token in tokens.values)
            tokens[action] = token
        }
        return tokens
    }

    private fun shortcutInfo(
        context: Context,
        action: ShortcutAction,
        token: String,
    ): ShortcutInfo {
        val intent = Intent(context, ShortcutActivity::class.java)
            .setAction(Intent.ACTION_VIEW)
            .putExtra(ShortcutActivity.EXTRA_ACTION, action.id)
            .putExtra(ShortcutActivity.EXTRA_TOKEN, token)
        val (shortLabel, longLabel) = when (action) {
            ShortcutAction.AVVIA -> R.string.shortcut_avvia to R.string.shortcut_avvia_long
            ShortcutAction.CONTROLLA_ORA ->
                R.string.shortcut_controlla_ora to R.string.shortcut_controlla_ora_long
            ShortcutAction.PAUSA_15 -> R.string.shortcut_pausa_15 to R.string.shortcut_pausa_15_long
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

package com.alwaysmu.app

import android.content.Context
import android.content.pm.ShortcutManager
import android.util.Log

/**
 * Passaggio alle scorciatoie statiche (Piano N° 64): all'aggiornamento dell'app ([BootReceiver])
 * si tolgono le scorciatoie dinamiche delle versioni precedenti e quelle salvate sulla Home si
 * disattivano con «Scorciatoia non più disponibile» ([ShortcutPolicy.RETIRED_IDS]); si cancella
 * anche il vecchio file dei token (`alwaysmu_shortcuts`). Ogni errore è solo registrato.
 */
object LegacyShortcuts {

    private const val TAG = "AlwaysMuShortcuts"

    /** Nome del vecchio file dei token delle scorciatoie dinamiche. */
    private const val LEGACY_TOKENS_FILE = "alwaysmu_shortcuts"

    fun retire(context: Context) {
        try {
            context.getSystemService(ShortcutManager::class.java)?.let { manager ->
                manager.removeDynamicShortcuts(ShortcutPolicy.RETIRED_IDS)
                manager.disableShortcuts(
                    ShortcutPolicy.RETIRED_IDS,
                    context.getString(R.string.shortcut_disabled),
                )
            }
        } catch (e: Exception) {
            Log.w(TAG, "RETIRE_FAILED ${e.javaClass.simpleName}")
        }
        try {
            context.deleteSharedPreferences(LEGACY_TOKENS_FILE)
        } catch (e: Exception) {
            Log.w(TAG, "TOKENS_DELETE_FAILED ${e.javaClass.simpleName}")
        }
    }
}

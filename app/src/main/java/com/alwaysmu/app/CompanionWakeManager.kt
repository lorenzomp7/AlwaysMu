package com.alwaysmu.app

import android.annotation.SuppressLint
import android.app.Activity
import android.companion.AssociationRequest
import android.companion.BluetoothDeviceFilter
import android.companion.CompanionDeviceManager
import android.content.Context
import android.content.IntentSender
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.IntentSenderRequest

object CompanionWakeManager {

    fun isSupported(context: Context): Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            context.packageManager.hasSystemFeature(PackageManager.FEATURE_COMPANION_DEVICE_SETUP) &&
            context.getSystemService(CompanionDeviceManager::class.java) != null

    @SuppressLint("MissingPermission")
    fun associatedCount(context: Activity): Int {
        val manager = context.getSystemService(CompanionDeviceManager::class.java) ?: return 0
        return addresses(manager).size
    }

    fun associate(
        activity: Activity,
        launcher: ActivityResultLauncher<IntentSenderRequest>,
        onAssociationAdded: () -> Unit,
        onFailure: () -> Unit,
    ) {
        if (!isSupported(activity)) {
            onFailure()
            return
        }
        val manager = activity.getSystemService(CompanionDeviceManager::class.java) ?: run {
            onFailure()
            return
        }
        val request = AssociationRequest.Builder()
            .addDeviceFilter(BluetoothDeviceFilter.Builder().build())
            .setSingleDevice(true)
            .build()
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                manager.associate(request, activity.mainExecutor, object : CompanionDeviceManager.Callback() {
                    override fun onAssociationPending(intentSender: IntentSender) {
                        launcher.launch(IntentSenderRequest.Builder(intentSender).build())
                    }

                    override fun onAssociationCreated(associationInfo: android.companion.AssociationInfo) =
                        activity.runOnUiThread { onAssociationAdded() }

                    override fun onFailure(error: CharSequence?) {
                        activity.runOnUiThread { onFailure() }
                    }
                })
            } else {
                @Suppress("DEPRECATION")
                manager.associate(request, object : CompanionDeviceManager.Callback() {
                    override fun onDeviceFound(intentSender: IntentSender) {
                        launcher.launch(IntentSenderRequest.Builder(intentSender).build())
                    }

                    override fun onFailure(error: CharSequence?) {
                        activity.runOnUiThread { onFailure() }
                    }
                }, Handler(Looper.getMainLooper()))
            }
        } catch (_: IllegalArgumentException) {
            activity.runOnUiThread(onFailure)
        } catch (_: SecurityException) {
            activity.runOnUiThread(onFailure)
        } catch (_: IllegalStateException) {
            activity.runOnUiThread(onFailure)
        }
    }

    @SuppressLint("MissingPermission")
    @Suppress("DEPRECATION")
    fun setObserving(context: Context, enabled: Boolean) {
        if (!isSupported(context)) throw IllegalStateException("Companion presence is unavailable")
        val manager = context.getSystemService(CompanionDeviceManager::class.java)
            ?: throw IllegalStateException("Companion manager is unavailable")
        val addresses = addresses(manager)
        if (enabled && addresses.isEmpty()) throw IllegalStateException("No associated Bluetooth device")
        for (address in addresses) {
            if (enabled) manager.startObservingDevicePresence(address)
            else manager.stopObservingDevicePresence(address)
        }
    }

    @SuppressLint("MissingPermission")
    @Suppress("DEPRECATION")
    fun removeAll(context: Activity) {
        val manager = context.getSystemService(CompanionDeviceManager::class.java) ?: return
        addresses(manager).forEach { manager.disassociate(it) }
    }

    @SuppressLint("MissingPermission")
    @Suppress("DEPRECATION")
    private fun addresses(manager: CompanionDeviceManager): List<String> {
        @Suppress("DEPRECATION")
        return manager.associations.toList()
    }
}

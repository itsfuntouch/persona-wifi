package com.example.receiver

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.example.service.AccessibilityHealthHelper
import com.example.service.AccessibilityWatchdogWorker
import com.example.service.NotificationAccessHelper
import com.example.service.PersonaAccessibilityService
import com.example.service.ServiceGuardService
import com.example.sync.SyncScheduler

/**
 * Direct-boot-aware receiver that restores background persistence, watchdog scheduling,
 * notification listener rebind, and the keep-alive guard service after device restarts,
 * unlocks, and app updates.
 */
class ServicePersistenceReceiver : BroadcastReceiver() {

    companion object {
        private const val TAG = "ServicePersistence"
        private const val ACTION_QUICKBOOT_POWERON = "android.intent.action.QUICKBOOT_POWERON"
        private const val ACTION_HTC_QUICKBOOT_POWERON = "com.htc.intent.action.QUICKBOOT_POWERON"
    }

    override fun onReceive(context: Context?, intent: Intent?) {
        val ctx = context ?: return
        val action = intent?.action ?: return

        Log.i(TAG, "Received persistence event: $action")

        when (action) {
            Intent.ACTION_LOCKED_BOOT_COMPLETED -> {
                // Only touch device-protected storage before user unlock
                AccessibilityHealthHelper.recordDisconnected(ctx, "boot_recovery")
            }
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_USER_UNLOCKED,
            Intent.ACTION_MY_PACKAGE_REPLACED,
            ACTION_QUICKBOOT_POWERON,
            ACTION_HTC_QUICKBOOT_POWERON -> {
                if (!AccessibilityHealthHelper.isUserUnlocked(ctx)) {
                    Log.d(TAG, "User still locked on $action; deferring until USER_UNLOCKED.")
                    return
                }

                try {
                    SyncScheduler.schedulePeriodicSync(ctx)
                    AccessibilityWatchdogWorker.schedule(ctx)
                    NotificationAccessHelper.requestRebindIfGranted(ctx)

                    if (AccessibilityHealthHelper.isGuardServiceEnabled(ctx)) {
                        ServiceGuardService.startIfAllowed(ctx)
                    }

                    // Run a short health check after unlock/update (skip noisy alert right at locked boot)
                    val enabled = AccessibilityHealthHelper.isAccessibilityEnabledInSettings(ctx)
                    val bound = PersonaAccessibilityService.isServiceConnected.value
                    val state = AccessibilityHealthHelper.resolveServiceState(enabled, bound)
                    if (!enabled && action == Intent.ACTION_MY_PACKAGE_REPLACED) {
                        AccessibilityHealthHelper.postHealthAlertIfNeeded(ctx, state)
                    } else if (bound) {
                        AccessibilityHealthHelper.recordConnected(ctx)
                    }
                } catch (e: Exception) {
                    Log.w(TAG, "Persistence recovery error on $action: ${e.message}")
                }
            }
        }
    }
}

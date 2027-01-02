package com.example.service

import android.content.Context
import android.util.Log
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import java.util.concurrent.TimeUnit

/**
 * Periodic WorkManager watchdog (survives reboots, Doze, and process termination).
 * Checks Accessibility service binding, rebinds NotificationListener if needed, keeps the
 * optional guard service running, and posts a single recovery alert if Accessibility was
 * disabled or killed/unbound by the OS.
 */
class AccessibilityWatchdogWorker(
    appContext: Context,
    workerParams: WorkerParameters
) : CoroutineWorker(appContext, workerParams) {

    companion object {
        const val WORK_NAME = "AccessibilityWatchdog"
        private const val IMMEDIATE_WORK_NAME = "AccessibilityWatchdogImmediate"
        private const val TAG = "AccessibilityWatchdog"

        fun schedule(context: Context) {
            if (!AccessibilityHealthHelper.isUserUnlocked(context)) return
            try {
                val periodicRequest = PeriodicWorkRequestBuilder<AccessibilityWatchdogWorker>(
                    15, TimeUnit.MINUTES
                ).build()

                WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                    WORK_NAME,
                    ExistingPeriodicWorkPolicy.KEEP,
                    periodicRequest
                )
            } catch (e: Exception) {
                Log.w(TAG, "Failed to schedule watchdog: ${e.message}")
            }
        }

        fun runNow(context: Context) {
            if (!AccessibilityHealthHelper.isUserUnlocked(context)) return
            try {
                val request = OneTimeWorkRequestBuilder<AccessibilityWatchdogWorker>().build()
                WorkManager.getInstance(context).enqueueUniqueWork(
                    IMMEDIATE_WORK_NAME,
                    ExistingWorkPolicy.REPLACE,
                    request
                )
            } catch (e: Exception) {
                Log.w(TAG, "Failed to run immediate watchdog check: ${e.message}")
            }
        }
    }

    override suspend fun doWork(): Result {
        val ctx = applicationContext
        return try {
            val enabledInSettings = AccessibilityHealthHelper.isAccessibilityEnabledInSettings(ctx)
            val isBound = PersonaAccessibilityService.isServiceConnected.value
            val state = AccessibilityHealthHelper.resolveServiceState(enabledInSettings, isBound)

            Log.d(TAG, "Watchdog check: state=$state enabled=$enabledInSettings bound=$isBound")

            // Rebind NotificationListenerService if granted and dropped
            NotificationAccessHelper.requestRebindIfGranted(ctx)

            // Ensure keep-alive guard service is running when opted in
            if (AccessibilityHealthHelper.isGuardServiceEnabled(ctx) &&
                !ServiceGuardService.isRunning.value
            ) {
                ServiceGuardService.startIfAllowed(ctx)
            } else {
                ServiceGuardService.refreshNotification(ctx)
            }

            when (state) {
                AccessibilityServiceState.ACTIVE -> {
                    AccessibilityHealthHelper.recordHeartbeat(ctx)
                    AccessibilityHealthHelper.cancelHealthAlertNotification(ctx)
                }
                AccessibilityServiceState.ENABLED_UNBOUND -> {
                    AccessibilityHealthHelper.recordDisconnected(ctx, "watchdog_unbound")
                    AccessibilityHealthHelper.postHealthAlertIfNeeded(ctx, state)
                }
                AccessibilityServiceState.DISABLED -> {
                    AccessibilityHealthHelper.recordDisconnected(ctx, "watchdog_disabled")
                    AccessibilityHealthHelper.postHealthAlertIfNeeded(ctx, state)
                }
            }

            Result.success()
        } catch (e: Exception) {
            Log.w(TAG, "Watchdog check encountered error: ${e.message}")
            Result.success()
        }
    }
}

package com.example.sync

import android.content.Context
import androidx.lifecycle.LiveData
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import com.example.data.local.UserSettingsManager
import java.util.UUID
import java.util.concurrent.TimeUnit

object SyncScheduler {

    /**
     * Schedules periodic fallback background sync (every 15 minutes when network is connected,
     * or Wi-Fi / unmetered only when configured in settings).
     */
    fun schedulePeriodicSync(
        context: Context,
        forceUpdate: Boolean = false
    ) {
        try {
            val wifiOnly = UserSettingsManager.getInstance(context).wifiOnlySync.value
            val networkType = if (wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(networkType)
                .build()

            val periodicRequest = PeriodicWorkRequestBuilder<SyncWorker>(
                15, TimeUnit.MINUTES
            )
                .setConstraints(constraints)
                .build()

            val policy = if (forceUpdate) {
                ExistingPeriodicWorkPolicy.UPDATE
            } else {
                ExistingPeriodicWorkPolicy.KEEP
            }

            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                SyncWorker.WORK_NAME,
                policy,
                periodicRequest
            )
        } catch (_: Exception) {
        }
    }

    /**
     * Triggers an immediate one-time sync task respecting the Wi-Fi-only preference.
     */
    fun triggerImmediateSync(context: Context): UUID? {
        return try {
            val wifiOnly = UserSettingsManager.getInstance(context).wifiOnlySync.value
            val networkType = if (wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(networkType)
                .build()

            val oneTimeRequest = OneTimeWorkRequestBuilder<SyncWorker>()
                .setConstraints(constraints)
                .build()

            WorkManager.getInstance(context).enqueueUniqueWork(
                "${SyncWorker.WORK_NAME}_Immediate",
                ExistingWorkPolicy.REPLACE,
                oneTimeRequest
            )

            oneTimeRequest.id
        } catch (_: Exception) {
            null
        }
    }

    fun getWorkInfosForPeriodicSync(context: Context): LiveData<List<WorkInfo>> {
        return WorkManager.getInstance(context).getWorkInfosForUniqueWorkLiveData(SyncWorker.WORK_NAME)
    }
}

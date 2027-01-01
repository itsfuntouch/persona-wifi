package com.example.sync

import android.content.Context
import android.util.Log
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.example.data.local.PersonaDatabase

class PersonaSyncWorker(
    appContext: Context,
    workerParams: WorkerParameters
) : CoroutineWorker(appContext, workerParams) {

    companion object {
        const val WORK_NAME_PERIODIC = "PersonaPeriodicSync"
        const val WORK_NAME_IMMEDIATE = "PersonaImmediateSync"
        private const val TAG = "PersonaSyncWorker"
    }

    override suspend fun doWork(): Result {
        Log.i(TAG, "Starting Persona WorkManager sync...")
        val database = PersonaDatabase.getInstance(applicationContext)
        val syncManager = FirestoreSyncManager(applicationContext, database)

        return when (val result = syncManager.syncUnsentRecords()) {
            is SyncResult.Success -> {
                Log.i(TAG, "Sync complete: ${result.visitsSynced} visits, ${result.sessionsSynced} sessions, ${result.notificationsSynced} notifications synced.")
                Result.success()
            }
            is SyncResult.NoDataToSync -> {
                Log.d(TAG, "All records already synced.")
                Result.success()
            }
            is SyncResult.Unauthenticated -> {
                Log.d(TAG, "User not signed in. Skipping cloud sync.")
                Result.success()
            }
            is SyncResult.Error -> {
                Log.e(TAG, "Sync failed: ${result.message}", result.throwable)
                if (runAttemptCount < 3) {
                    Result.retry()
                } else {
                    Result.failure()
                }
            }
        }
    }
}

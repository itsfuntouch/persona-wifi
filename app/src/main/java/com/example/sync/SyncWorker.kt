package com.example.sync

import android.content.Context
import android.util.Log
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.example.R
import com.example.data.local.PersonaDatabase
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.tasks.await

/**
 * Fallback SyncWorker (CoroutineWorker) acting as a safety net.
 * Queries Room DAOs for all records where isSynced == false,
 * batch-uploads them to Cloud Firestore, and marks them as isSynced = true.
 */
class SyncWorker(
    appContext: Context,
    workerParams: WorkerParameters
) : CoroutineWorker(appContext, workerParams) {

    companion object {
        const val WORK_NAME = "SyncWorker"
        private const val TAG = "SyncWorker"
        private const val BATCH_CHUNK_SIZE = 250
    }

    override suspend fun doWork(): Result {
        Log.i(TAG, "Starting fallback WorkManager batch sync...")

        val user = Firebase.auth.currentUser
        if (user == null) {
            Log.w(TAG, "No authenticated Firebase user. Skipping sync.")
            return Result.success()
        }

        val database = PersonaDatabase.getInstance(applicationContext)
        val webVisitDao = database.webVisitDao()
        val appSessionDao = database.appSessionDao()

        val unsyncedVisits = webVisitDao.getUnsyncedWebVisits()
        val unsyncedSessions = appSessionDao.getUnsyncedAppSessions()

        if (unsyncedVisits.isEmpty() && unsyncedSessions.isEmpty()) {
            Log.d(TAG, "All records already synced. Nothing to upload.")
            return Result.success()
        }

        Log.i(TAG, "Found ${unsyncedVisits.size} unsynced web visits and ${unsyncedSessions.size} unsynced app sessions.")

        val dbId = try {
            applicationContext.getString(R.string.firestore_database_id)
        } catch (_: Exception) {
            ""
        }

        val firestore = if (dbId.isNotBlank() && dbId != "(default)") {
            FirebaseFirestore.getInstance(dbId)
        } else {
            FirebaseFirestore.getInstance()
        }

        return try {
            val userDoc = firestore.collection("users").document(user.uid)

            // 1. Batch upload unsynced web visits
            if (unsyncedVisits.isNotEmpty()) {
                val visitChunks = unsyncedVisits.chunked(BATCH_CHUNK_SIZE)
                for (chunk in visitChunks) {
                    val batch = firestore.batch()
                    for (visit in chunk) {
                        val visitRef = userDoc.collection("web_visits")
                            .document("visit_${visit.id}")
                        val payload = hashMapOf<String, Any>(
                            "localId" to visit.id,
                            "url" to visit.url,
                            "baseDomain" to visit.baseDomain,
                            "browserPackage" to visit.browserPackage,
                            "timestamp" to visit.timestamp,
                            "syncedAt" to FieldValue.serverTimestamp()
                        )
                        batch.set(visitRef, payload)
                    }
                    batch.commit().await()
                    webVisitDao.markAsSynced(chunk.map { it.id })
                    Log.d(TAG, "Successfully batch-uploaded ${chunk.size} web visits")
                }
            }

            // 2. Batch upload unsynced app sessions
            if (unsyncedSessions.isNotEmpty()) {
                val sessionChunks = unsyncedSessions.chunked(BATCH_CHUNK_SIZE)
                for (chunk in sessionChunks) {
                    val batch = firestore.batch()
                    for (session in chunk) {
                        val sessionRef = userDoc.collection("app_sessions")
                            .document("session_${session.id}")
                        val payload = hashMapOf<String, Any>(
                            "localId" to session.id,
                            "packageName" to session.packageName,
                            "appName" to session.appName,
                            "startTimestamp" to session.startTimestamp,
                            "endTimestamp" to session.endTimestamp,
                            "durationMillis" to session.durationMillis,
                            "syncedAt" to FieldValue.serverTimestamp()
                        )
                        batch.set(sessionRef, payload)
                    }
                    batch.commit().await()
                    appSessionDao.markAsSynced(chunk.map { it.id })
                    Log.d(TAG, "Successfully batch-uploaded ${chunk.size} app sessions")
                }
            }

            Log.i(TAG, "Fallback batch sync completed successfully.")
            Result.success()
        } catch (e: Exception) {
            Log.e(TAG, "Fallback batch sync failed: ${e.message}", e)
            if (runAttemptCount < 3) {
                Result.retry()
            } else {
                Result.failure()
            }
        }
    }
}

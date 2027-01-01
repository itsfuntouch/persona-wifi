package com.example.sync

import android.content.Context
import android.util.Log
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.example.R
import com.example.data.local.PersonaDatabase
import com.example.service.NotificationAnalytics
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.SetOptions
import java.util.Date
import kotlinx.coroutines.tasks.await

/**
 * Fallback SyncWorker (CoroutineWorker) acting as a safety net.
 * Queries Room DAOs for all records where isSynced == false,
 * batch-uploads them (web visits, app sessions, app notifications, and per-app notification stats)
 * to Cloud Firestore, and marks them as isSynced = true.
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
        val appNotificationDao = database.appNotificationDao()

        val unsyncedVisits = webVisitDao.getUnsyncedWebVisits()
        val unsyncedSessions = appSessionDao.getUnsyncedAppSessions()
        val unsyncedNotifications = appNotificationDao.getUnsyncedNotifications()

        if (unsyncedVisits.isEmpty() && unsyncedSessions.isEmpty() && unsyncedNotifications.isEmpty()) {
            Log.d(TAG, "All records already synced. Nothing to upload.")
            return Result.success()
        }

        Log.i(
            TAG,
            "Found ${unsyncedVisits.size} unsynced visits, ${unsyncedSessions.size} sessions, ${unsyncedNotifications.size} notifications."
        )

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
                for (chunk in unsyncedVisits.chunked(BATCH_CHUNK_SIZE)) {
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
                }
            }

            // 2. Batch upload unsynced app sessions
            if (unsyncedSessions.isNotEmpty()) {
                for (chunk in unsyncedSessions.chunked(BATCH_CHUNK_SIZE)) {
                    val batch = firestore.batch()
                    for (session in chunk) {
                        val sessionRef = userDoc.collection("app_sessions")
                            .document("session_${session.startTimestamp}_${session.packageName.replace('.', '_')}")
                        val payload = hashMapOf<String, Any>(
                            "localId" to session.id,
                            "packageName" to session.packageName,
                            "appName" to session.appName,
                            "startTimestamp" to session.startTimestamp,
                            "startDate" to Date(session.startTimestamp),
                            "endTimestamp" to session.endTimestamp,
                            "endDate" to Date(session.endTimestamp),
                            "durationMillis" to session.durationMillis,
                            "syncedAt" to FieldValue.serverTimestamp()
                        )
                        batch.set(sessionRef, payload, SetOptions.merge())
                    }
                    batch.commit().await()
                    appSessionDao.markAsSynced(chunk.map { it.id })
                }
            }

            // 3. Batch upload unsynced app notifications and per-app frequency stats
            if (unsyncedNotifications.isNotEmpty()) {
                for (chunk in unsyncedNotifications.chunked(BATCH_CHUNK_SIZE)) {
                    val batch = firestore.batch()
                    for (notif in chunk) {
                        val docId = NotificationAnalytics.buildFirestoreDocId(notif)
                        val targetUrl = com.example.service.WebNotificationDispatcher.extractFirstHttpUrl(
                            notif.content,
                            notif.title,
                            notif.subText
                        )
                        val notifRef = userDoc.collection("app_notifications").document(docId)
                        val payload = hashMapOf<String, Any>(
                            "localId" to notif.id,
                            "notificationKey" to notif.notificationKey,
                            "packageName" to notif.packageName,
                            "appName" to notif.appName,
                            "title" to notif.title,
                            "content" to notif.content,
                            "subText" to notif.subText,
                            "channelId" to notif.channelId,
                            "category" to notif.category,
                            "postedTimestamp" to notif.postedTimestamp,
                            "postedDate" to Date(notif.postedTimestamp),
                            "capturedTimestamp" to notif.capturedTimestamp,
                            "isGroupSummary" to notif.isGroupSummary,
                            "isOngoing" to notif.isOngoing,
                            "dedupeKey" to notif.dedupeKey,
                            "syncedAt" to FieldValue.serverTimestamp()
                        )
                        if (!targetUrl.isNullOrBlank()) {
                            payload["targetUrl"] = targetUrl
                        }
                        batch.set(notifRef, payload, SetOptions.merge())
                    }
                    batch.commit().await()
                    appNotificationDao.markAsSynced(chunk.map { it.id })
                }

                val allNotifications = appNotificationDao.getAllNotificationsSnapshot()
                val perAppStats = NotificationAnalytics.computePerAppStats(allNotifications)
                for (chunk in perAppStats.chunked(BATCH_CHUNK_SIZE)) {
                    val batch = firestore.batch()
                    for (stat in chunk) {
                        val statRef = userDoc.collection("notification_stats")
                            .document(NotificationAnalytics.sanitizePackageDocId(stat.packageName))
                        val payload = hashMapOf<String, Any>(
                            "packageName" to stat.packageName,
                            "appName" to stat.appName,
                            "totalCount" to stat.totalCount,
                            "last24hCount" to stat.last24hCount,
                            "last7dCount" to stat.last7dCount,
                            "avgPerDay7d" to stat.avgPerDay,
                            "lastNotificationTimestamp" to stat.lastTimestamp,
                            "lastNotificationAt" to Date(stat.lastTimestamp),
                            "lastTitle" to stat.latestTitle,
                            "lastContent" to stat.latestContent,
                            "updatedAt" to FieldValue.serverTimestamp()
                        )
                        batch.set(statRef, payload, SetOptions.merge())
                    }
                    batch.commit().await()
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

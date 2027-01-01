package com.example.data.repository

import android.content.Context
import android.util.Log
import com.example.R
import com.example.data.local.AppNotificationDao
import com.example.data.local.AppNotificationEntity
import com.example.data.local.AppSessionDao
import com.example.data.local.AppSessionEntity
import com.example.data.local.PersonaDatabase
import com.example.data.local.WebVisitDao
import com.example.data.local.WebVisitEntity
import com.example.service.NotificationAnalytics
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.SetOptions
import java.util.Date
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await

/**
 * Repository coordinating local Room persistence and optimistic real-time sync to Cloud Firestore.
 */
class PersonaRepository(
    private val webVisitDao: WebVisitDao,
    private val appSessionDao: AppSessionDao,
    private val appNotificationDao: AppNotificationDao? = null,
    private val firestore: FirebaseFirestore? = null,
    private val auth: FirebaseAuth? = null,
    private val databaseId: String = "",
    private val externalScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
) {
    companion object {
        private const val TAG = "PersonaRepository"

        @Volatile
        private var INSTANCE: PersonaRepository? = null

        fun getInstance(context: Context): PersonaRepository {
            return INSTANCE ?: synchronized(this) {
                val database = PersonaDatabase.getInstance(context)
                val dbId = try {
                    context.getString(R.string.firestore_database_id)
                } catch (_: Exception) {
                    ""
                }
                val firestoreInstance = try {
                    if (dbId.isNotBlank() && dbId != "(default)") {
                        FirebaseFirestore.getInstance(dbId)
                    } else {
                        FirebaseFirestore.getInstance()
                    }
                } catch (_: Exception) {
                    null
                }

                val authInstance = try {
                    Firebase.auth
                } catch (_: Exception) {
                    null
                }

                val instance = PersonaRepository(
                    webVisitDao = database.webVisitDao(),
                    appSessionDao = database.appSessionDao(),
                    appNotificationDao = database.appNotificationDao(),
                    firestore = firestoreInstance,
                    auth = authInstance,
                    databaseId = dbId
                )
                INSTANCE = instance
                instance
            }
        }
    }

    private fun resolveFirestore(): FirebaseFirestore? {
        return firestore ?: try {
            if (databaseId.isNotBlank() && databaseId != "(default)") {
                FirebaseFirestore.getInstance(databaseId)
            } else {
                null
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun resolveAuth(): FirebaseAuth? {
        return auth ?: try {
            Firebase.auth
        } catch (_: Exception) {
            null
        }
    }

    val allWebVisits: Flow<List<WebVisitEntity>> = webVisitDao.getAllWebVisits()
    val allAppSessions: Flow<List<AppSessionEntity>> = appSessionDao.getAllAppSessions()
    val allAppNotifications: Flow<List<AppNotificationEntity>> =
        appNotificationDao?.getAllNotifications() ?: kotlinx.coroutines.flow.flowOf(emptyList())

    fun getWebVisitsSince(sinceTimestamp: Long): Flow<List<WebVisitEntity>> =
        webVisitDao.getWebVisitsSince(sinceTimestamp)

    fun getAppSessionsSince(sinceTimestamp: Long): Flow<List<AppSessionEntity>> =
        appSessionDao.getAppSessionsSince(sinceTimestamp)

    fun getNotificationsSince(sinceTimestamp: Long): Flow<List<AppNotificationEntity>> =
        appNotificationDao?.getNotificationsSince(sinceTimestamp)
            ?: kotlinx.coroutines.flow.flowOf(emptyList())

    /**
     * Saves a web visit record to Room with isSynced = false, then immediately launches
     * a coroutine to attempt optimistic real-time upload to Firebase Cloud Firestore.
     */
    suspend fun recordWebVisit(
        url: String,
        baseDomain: String,
        browserPackage: String,
        timestamp: Long
    ): Long {
        val entity = WebVisitEntity(
            url = url,
            baseDomain = baseDomain,
            browserPackage = browserPackage,
            timestamp = timestamp,
            isSynced = false
        )
        return saveWebVisitWithOptimisticSync(entity)
    }

    /**
     * Inserts a WebVisitEntity into Room with isSynced = false and attempts real-time sync.
     */
    suspend fun insertWebVisit(visit: WebVisitEntity): Long {
        val entity = if (visit.isSynced) visit.copy(isSynced = false) else visit
        return saveWebVisitWithOptimisticSync(entity)
    }

    private suspend fun saveWebVisitWithOptimisticSync(entity: WebVisitEntity): Long {
        // 1. First save the record to the local Room database with isSynced = false
        val localId = webVisitDao.insert(entity.copy(isSynced = false))

        // 2. Immediately after local insert, launch Coroutine for direct real-time write to Firestore
        externalScope.launch {
            try {
                val currentAuth = resolveAuth()
                val user = currentAuth?.currentUser
                if (user == null) {
                    Log.d(TAG, "No authenticated user. Visit $localId saved locally for later sync.")
                    return@launch
                }

                val fs = resolveFirestore() ?: return@launch
                val visitPayload = hashMapOf<String, Any>(
                    "localId" to localId,
                    "url" to entity.url,
                    "baseDomain" to entity.baseDomain,
                    "browserPackage" to entity.browserPackage,
                    "timestamp" to entity.timestamp,
                    "syncedAt" to FieldValue.serverTimestamp()
                )

                // Write to users/{userId}/web_visits/visit_${localId}
                fs.collection("users")
                    .document(user.uid)
                    .collection("web_visits")
                    .document("visit_$localId")
                    .set(visitPayload)
                    .await()

                // If Firestore write succeeds, update the local Room record to isSynced = true
                webVisitDao.markAsSynced(localId)
                Log.d(TAG, "Optimistic sync succeeded for web visit visit_$localId")
            } catch (e: Exception) {
                // If Firestore write fails (e.g. offline, network error), catch and do nothing.
                // The record remains isSynced = false in Room.
                Log.w(TAG, "Optimistic sync failed for visit_$localId (retained for WorkManager fallback): ${e.message}")
            }
        }

        return localId
    }

    /**
     * Saves an app session record to Room with isSynced = false, then immediately launches
     * a coroutine to attempt optimistic real-time upload to Firebase Cloud Firestore.
     */
    suspend fun recordAppSession(
        packageName: String,
        appName: String,
        startTimestamp: Long,
        endTimestamp: Long,
        durationMillis: Long
    ): Long {
        val entity = AppSessionEntity(
            packageName = packageName,
            appName = appName,
            startTimestamp = startTimestamp,
            endTimestamp = endTimestamp,
            durationMillis = durationMillis,
            isSynced = false
        )
        return saveAppSessionWithOptimisticSync(entity)
    }

    /**
     * Inserts an AppSessionEntity into Room with isSynced = false and attempts real-time sync.
     */
    suspend fun insertAppSession(session: AppSessionEntity): Long {
        val entity = if (session.isSynced) session.copy(isSynced = false) else session
        return saveAppSessionWithOptimisticSync(entity)
    }

    private suspend fun saveAppSessionWithOptimisticSync(entity: AppSessionEntity): Long {
        // 1. First save the record to the local Room database with isSynced = false
        val localId = appSessionDao.insert(entity.copy(isSynced = false))

        // 2. Immediately after local insert, launch Coroutine for direct real-time write to Firestore
        externalScope.launch {
            try {
                val currentAuth = resolveAuth()
                val user = currentAuth?.currentUser
                if (user == null) {
                    Log.d(TAG, "No authenticated user. Session $localId saved locally for later sync.")
                    return@launch
                }

                val fs = resolveFirestore() ?: return@launch
                val docId = "session_${entity.startTimestamp}_${entity.packageName.replace('.', '_')}"
                val sessionPayload = hashMapOf<String, Any>(
                    "sessionId" to docId,
                    "localId" to localId,
                    "packageName" to entity.packageName,
                    "appName" to entity.appName,
                    "startTimestamp" to entity.startTimestamp,
                    "startDate" to Date(entity.startTimestamp),
                    "endTimestamp" to entity.endTimestamp,
                    "endDate" to Date(entity.endTimestamp),
                    "durationMillis" to entity.durationMillis,
                    "isActive" to false,
                    "syncedAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                )

                // Write to users/{userId}/app_sessions/{docId}
                fs.collection("users")
                    .document(user.uid)
                    .collection("app_sessions")
                    .document(docId)
                    .set(sessionPayload, SetOptions.merge())
                    .await()

                // If Firestore write succeeds, update the local Room record to isSynced = true
                appSessionDao.markAsSynced(localId)
                Log.d(TAG, "Optimistic sync succeeded for app session $docId")
            } catch (e: Exception) {
                // If Firestore write fails (e.g. offline, network error), catch and do nothing.
                // The record remains isSynced = false in Room.
                Log.w(TAG, "Optimistic sync failed for session_${entity.startTimestamp} (retained for WorkManager fallback): ${e.message}")
            }
        }

        return localId
    }

    /**
     * Saves a captured app notification to Room (deduplicated via unique dedupeKey) and
     * immediately attempts optimistic real-time sync of both the full notification document
     * and the aggregated per-app frequency summary to Cloud Firestore.
     *
     * @return The inserted Room row ID, or -1L if the notification was a duplicate / DAO absent.
     */
    suspend fun recordAppNotification(notification: AppNotificationEntity): Long {
        val dao = appNotificationDao ?: return -1L
        val localId = dao.insertIgnore(notification.copy(isSynced = false))
        if (localId <= 0L) {
            return -1L
        }

        externalScope.launch {
            try {
                val user = resolveAuth()?.currentUser
                if (user == null) {
                    Log.d(TAG, "No authenticated user. Notification $localId saved locally for later sync.")
                    return@launch
                }

                val fs = resolveFirestore() ?: return@launch
                val userDoc = fs.collection("users").document(user.uid)
                val notifDocId = NotificationAnalytics.buildFirestoreDocId(notification)
                val targetUrl = com.example.service.WebNotificationDispatcher.extractFirstHttpUrl(
                    notification.content,
                    notification.title,
                    notification.subText
                )
                val payload = hashMapOf<String, Any>(
                    "localId" to localId,
                    "notificationKey" to notification.notificationKey,
                    "packageName" to notification.packageName,
                    "appName" to notification.appName,
                    "title" to notification.title,
                    "content" to notification.content,
                    "subText" to notification.subText,
                    "channelId" to notification.channelId,
                    "category" to notification.category,
                    "postedTimestamp" to notification.postedTimestamp,
                    "postedDate" to Date(notification.postedTimestamp),
                    "capturedTimestamp" to notification.capturedTimestamp,
                    "isGroupSummary" to notification.isGroupSummary,
                    "isOngoing" to notification.isOngoing,
                    "dedupeKey" to notification.dedupeKey,
                    "syncedAt" to FieldValue.serverTimestamp()
                )
                if (!targetUrl.isNullOrBlank()) {
                    payload["targetUrl"] = targetUrl
                }

                userDoc.collection("app_notifications")
                    .document(notifDocId)
                    .set(payload, SetOptions.merge())
                    .await()

                dao.markAsSynced(localId)

                // Update per-app frequency stat doc for fast cloud querying
                val snapshot = dao.getAllNotificationsSnapshot()
                val pkgStats = NotificationAnalytics
                    .computePerAppStats(snapshot)
                    .firstOrNull { it.packageName == notification.packageName }
                if (pkgStats != null) {
                    val statDocId = NotificationAnalytics.sanitizePackageDocId(pkgStats.packageName)
                    val statPayload = hashMapOf<String, Any>(
                        "packageName" to pkgStats.packageName,
                        "appName" to pkgStats.appName,
                        "totalCount" to pkgStats.totalCount,
                        "last24hCount" to pkgStats.last24hCount,
                        "last7dCount" to pkgStats.last7dCount,
                        "avgPerDay7d" to pkgStats.avgPerDay,
                        "lastNotificationTimestamp" to pkgStats.lastTimestamp,
                        "lastNotificationAt" to Date(pkgStats.lastTimestamp),
                        "lastTitle" to pkgStats.latestTitle,
                        "lastContent" to pkgStats.latestContent,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                    userDoc.collection("notification_stats")
                        .document(statDocId)
                        .set(statPayload, SetOptions.merge())
                        .await()
                }
                Log.d(TAG, "Optimistic sync succeeded for notification $notifDocId")
            } catch (e: Exception) {
                Log.w(TAG, "Optimistic sync failed for notification $localId (retained for WorkManager): ${e.message}")
            }
        }

        return localId
    }

    suspend fun getUnsyncedWebVisits(): List<WebVisitEntity> =
        webVisitDao.getUnsyncedWebVisits()

    suspend fun getUnsyncedAppSessions(): List<AppSessionEntity> =
        appSessionDao.getUnsyncedAppSessions()

    suspend fun getUnsyncedNotifications(): List<AppNotificationEntity> =
        appNotificationDao?.getUnsyncedNotifications().orEmpty()

    suspend fun markWebVisitsSynced(ids: List<Long>) =
        webVisitDao.markAsSynced(ids)

    suspend fun markAppSessionsSynced(ids: List<Long>) =
        appSessionDao.markAsSynced(ids)

    suspend fun markNotificationsSynced(ids: List<Long>) {
        appNotificationDao?.markAsSynced(ids)
    }

    suspend fun deleteNotification(id: Long) {
        appNotificationDao?.deleteById(id)
    }

    suspend fun deleteNotificationsForPackage(packageName: String) {
        appNotificationDao?.deleteForPackage(packageName)
    }

    suspend fun clearAllWebVisits() =
        webVisitDao.clearAllWebVisits()

    suspend fun clearAllAppSessions() =
        appSessionDao.clearAllAppSessions()

    suspend fun clearAllNotifications() {
        appNotificationDao?.clearAllNotifications()
    }
}

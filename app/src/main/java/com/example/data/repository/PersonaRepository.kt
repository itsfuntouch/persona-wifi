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
     * Saves a captured app notification to Room (deduplicated via timestamp-independent dedupeKey)
     * and immediately attempts optimistic real-time sync to:
     * - users/{uid}/app_notifications/{stableDocId}
     * - users/{uid}/notification_stats/{appGroupId}/notifications/{stableDocId}
     * - users/{uid}/notification_stats/{appGroupId} (grouped per-app summary)
     *
     * @return The inserted Room row ID, or -1L if the notification was a duplicate / DAO absent.
     */
    suspend fun recordAppNotification(notification: AppNotificationEntity): Long {
        val dao = appNotificationDao ?: return -1L
        val localId = dao.insertIgnore(notification.copy(isSynced = false))
        if (localId <= 0L) {
            return -1L
        }

        val savedEntity = notification.copy(id = localId, isSynced = false)
        externalScope.launch {
            syncNotificationsAndStatsNow(dao, listOf(savedEntity))
        }

        return localId
    }

    /**
     * Records a live notification lifecycle event (clicked/opened, dismissed, cleared_all,
     * app_canceled, timeout, snoozed, removed) for all active Room rows sharing the given
     * Android notificationKey, marks them unsynced, and optimistically pushes the updated
     * timestamps and per-app counters to Cloud Firestore.
     */
    suspend fun recordNotificationInteraction(
        notificationKey: String,
        status: String,
        isClicked: Boolean,
        isDismissed: Boolean,
        eventTimestamp: Long = System.currentTimeMillis()
    ): Int {
        val dao = appNotificationDao ?: return 0
        val activeRows = dao.getActiveByNotificationKey(notificationKey)
        if (activeRows.isEmpty()) return 0

        val ids = activeRows.map { it.id }
        val clickedTs = if (isClicked) eventTimestamp else null
        val dismissedTs = if (isDismissed) eventTimestamp else null

        dao.updateInteraction(
            ids = ids,
            status = status,
            clickedTs = clickedTs,
            dismissedTs = dismissedTs,
            updatedTs = eventTimestamp
        )

        val updatedRows = ids.mapNotNull { dao.getById(it) }
        if (updatedRows.isNotEmpty()) {
            externalScope.launch {
                syncNotificationsAndStatsNow(dao, updatedRows)
            }
        }
        return updatedRows.size
    }

    private suspend fun syncNotificationsAndStatsNow(
        dao: AppNotificationDao,
        entities: List<AppNotificationEntity>
    ) {
        if (entities.isEmpty()) return
        try {
            val user = resolveAuth()?.currentUser
            if (user == null) {
                Log.d(TAG, "No authenticated user. ${entities.size} notification(s) retained for later sync.")
                return
            }

            val fs = resolveFirestore() ?: return
            val userDoc = fs.collection("users").document(user.uid)
            val affectedPackages = entities.map { it.packageName }.toSet()

            for (entity in entities) {
                val notifDocId = NotificationAnalytics.buildFirestoreDocId(entity)
                val appGroupId = NotificationAnalytics.sanitizePackageDocId(entity.packageName)
                val payload = NotificationAnalytics.buildNotificationPayload(entity, entity.id)

                val batch = fs.batch()
                val flatRef = userDoc.collection("app_notifications").document(notifDocId)
                val groupedRef = userDoc.collection("notification_stats")
                    .document(appGroupId)
                    .collection("notifications")
                    .document(notifDocId)

                batch.set(flatRef, payload, SetOptions.merge())
                batch.set(groupedRef, payload, SetOptions.merge())
                batch.commit().await()

                dao.markAsSynced(entity.id)
                Log.d(
                    TAG,
                    "Synced notification $notifDocId ($appGroupId) status=${entity.interactionStatus}"
                )
            }

            // Update grouped per-app summary docs for affected packages
            val snapshot = dao.getAllNotificationsSnapshot()
            val stats = NotificationAnalytics.computePerAppStats(snapshot)
                .filter { it.packageName in affectedPackages }
            for (stat in stats) {
                val statDocId = NotificationAnalytics.sanitizePackageDocId(stat.packageName)
                userDoc.collection("notification_stats")
                    .document(statDocId)
                    .set(NotificationAnalytics.buildAppStatPayload(stat), SetOptions.merge())
                    .await()
            }
        } catch (e: Exception) {
            Log.w(
                TAG,
                "Optimistic sync failed for ${entities.size} notification(s) (retained for WorkManager): ${e.message}"
            )
        }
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

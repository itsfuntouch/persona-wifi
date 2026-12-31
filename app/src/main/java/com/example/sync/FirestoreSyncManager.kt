package com.example.sync

import android.content.Context
import android.os.Build
import android.util.Log
import com.example.R
import com.example.data.local.PersonaDatabase
import com.example.data.local.UserSettingsManager
import com.example.service.AppResourceMonitor
import com.example.service.DeviceStatusMonitor
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.SetOptions
import java.util.Date
import kotlinx.coroutines.tasks.await

sealed class SyncResult {
    data class Success(val visitsSynced: Int, val sessionsSynced: Int) : SyncResult()
    data class Error(val message: String, val throwable: Throwable? = null) : SyncResult()
    object Unauthenticated : SyncResult()
    object NoDataToSync : SyncResult()
}

class FirestoreSyncManager(
    private val context: Context,
    private val database: PersonaDatabase
) {
    companion object {
        private const val TAG = "FirestoreSyncManager"
    }

    private val dbId: String by lazy {
        context.getString(R.string.firestore_database_id)
    }

    private val firestore: FirebaseFirestore by lazy {
        FirebaseFirestore.getInstance(dbId)
    }

    suspend fun startActiveAppSession(
        sessionId: String,
        packageName: String,
        appName: String,
        startTimestamp: Long
    ): Boolean {
        val user = Firebase.auth.currentUser ?: return false
        return try {
            val sessionPayload = hashMapOf<String, Any?>(
                "sessionId" to sessionId,
                "packageName" to packageName,
                "appName" to appName,
                "startTimestamp" to startTimestamp,
                "startDate" to Date(startTimestamp),
                "endTimestamp" to null,
                "endDate" to null,
                "durationMillis" to 0L,
                "isActive" to true,
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            )

            firestore.collection("users")
                .document(user.uid)
                .collection("app_sessions")
                .document(sessionId)
                .set(sessionPayload, SetOptions.merge())
                .await()
            Log.d(TAG, "Started active app session in Firestore: $sessionId ($appName)")
            true
        } catch (e: Exception) {
            Log.e(TAG, "Failed to start active app session in Firestore for $sessionId", e)
            false
        }
    }

    suspend fun completeAppSession(
        sessionId: String,
        endTimestamp: Long,
        durationMillis: Long
    ): Boolean {
        val user = Firebase.auth.currentUser ?: return false
        return try {
            val updatePayload = hashMapOf<String, Any>(
                "endTimestamp" to endTimestamp,
                "endDate" to Date(endTimestamp),
                "durationMillis" to durationMillis,
                "isActive" to false,
                "updatedAt" to FieldValue.serverTimestamp()
            )

            firestore.collection("users")
                .document(user.uid)
                .collection("app_sessions")
                .document(sessionId)
                .set(updatePayload, SetOptions.merge())
                .await()
            Log.d(TAG, "Completed app session in Firestore: $sessionId (${durationMillis}ms)")
            true
        } catch (e: Exception) {
            Log.e(TAG, "Failed to complete app session in Firestore for $sessionId", e)
            false
        }
    }

    suspend fun syncUserProfileAndDeviceTelemetry(): Boolean {
        val user = Firebase.auth.currentUser ?: return false
        return try {
            val userSettings = UserSettingsManager.getInstance(context)
            val deviceMonitor = DeviceStatusMonitor.getInstance(context)
            val resourceMonitor = AppResourceMonitor.getInstance(context)
            val battery = deviceMonitor.queryCurrentBatteryStatus()
            val network = deviceMonitor.queryCurrentNetworkStatus()
            val resourceStats = resourceMonitor.queryCurrentResourceStats()
            val username = userSettings.userName.value
            val lastAppOpened = userSettings.lastAppOpenTimestamp.value

            val profilePayload = hashMapOf<String, Any>(
                "uid" to user.uid,
                "email" to (user.email ?: ""),
                "username" to username,
                "lastActiveAt" to FieldValue.serverTimestamp(),
                "lastAppOpenedAt" to if (lastAppOpened > 0L) Date(lastAppOpened) else FieldValue.serverTimestamp(),
                "lastAppOpenTimestamp" to if (lastAppOpened > 0L) lastAppOpened else System.currentTimeMillis(),
                "deviceInfo" to hashMapOf(
                    "model" to Build.MODEL,
                    "manufacturer" to Build.MANUFACTURER,
                    "androidVersion" to Build.VERSION.RELEASE,
                    "batteryPercent" to battery.percent,
                    "isCharging" to battery.isCharging,
                    "plugType" to battery.plugType,
                    "lastChargeTimestamp" to battery.lastChargeTimestamp,
                    "networkSource" to network.source.name,
                    "networkLabel" to network.label,
                    "wifiSsid" to (network.wifiSsid ?: ""),
                    "isConnected" to network.isConnected,
                    "lastAppOpenedAt" to if (lastAppOpened > 0L) Date(lastAppOpened) else FieldValue.serverTimestamp(),
                    "lastAppOpenTimestamp" to if (lastAppOpened > 0L) lastAppOpened else System.currentTimeMillis()
                ),
                "resourceConsumption" to hashMapOf(
                    "cpuTimeMillis" to resourceStats.cpuTimeMillis,
                    "appUptimeMillis" to resourceStats.appUptimeMillis,
                    "cpuUsageRatio" to resourceStats.cpuUsageRatio,
                    "burnRatePerHourPercent" to resourceStats.burnRatePerHourPercent,
                    "estimatedDrainMahPerHour" to resourceStats.estimatedDrainMahPerHour,
                    "batteryTemperatureCelsius" to resourceStats.temperatureCelsius,
                    "batteryHealth" to resourceStats.batteryHealth,
                    "efficiencyRating" to resourceStats.efficiencyRating.name,
                    "efficiencyLabel" to resourceStats.efficiencyRating.label,
                    "isBatteryOptimizationIgnored" to resourceStats.isBatteryOptimizationIgnored,
                    "currentMicroAmps" to (resourceStats.currentMicroAmps ?: 0L),
                    "lastUpdatedTimestamp" to resourceStats.lastUpdatedTimestamp
                )
            )

            firestore.collection("users").document(user.uid)
                .set(profilePayload, SetOptions.merge())
                .await()
            Log.d(TAG, "Successfully synced user settings, device telemetry & resource consumption to Firestore")
            true
        } catch (e: Exception) {
            Log.e(TAG, "Failed to sync user profile and telemetry to Firestore", e)
            false
        }
    }

    suspend fun syncUnsentRecords(): SyncResult {
        val user = Firebase.auth.currentUser
        if (user == null) {
            Log.w(TAG, "Sync aborted: user is not authenticated with Firebase")
            return SyncResult.Unauthenticated
        }

        val uid = user.uid
        val webVisitDao = database.webVisitDao()
        val appSessionDao = database.appSessionDao()

        // Always sync user settings / device telemetry to user doc
        syncUserProfileAndDeviceTelemetry()

        val unsyncedVisits = webVisitDao.getUnsyncedWebVisits()
        val unsyncedSessions = appSessionDao.getUnsyncedAppSessions()

        if (unsyncedVisits.isEmpty() && unsyncedSessions.isEmpty()) {
            Log.d(TAG, "No records to sync (all records are synced)")
            return SyncResult.NoDataToSync
        }

        try {
            val userDoc = firestore.collection("users").document(uid)

            // 1. Sync Web Visits in batches
            val syncedVisitIds = mutableListOf<Long>()
            if (unsyncedVisits.isNotEmpty()) {
                for (chunk in unsyncedVisits.chunked(250)) {
                    val batch = firestore.batch()
                    for (visit in chunk) {
                        val visitPayload = hashMapOf<String, Any>(
                            "localId" to visit.id,
                            "url" to visit.url,
                            "baseDomain" to visit.baseDomain,
                            "browserPackage" to visit.browserPackage,
                            "timestamp" to visit.timestamp,
                            "syncedAt" to FieldValue.serverTimestamp()
                        )
                        val docRef = userDoc.collection("web_visits").document("visit_${visit.id}")
                        batch.set(docRef, visitPayload)
                    }
                    batch.commit().await()
                    val ids = chunk.map { it.id }
                    webVisitDao.markAsSynced(ids)
                    syncedVisitIds.addAll(ids)
                }
                Log.d(TAG, "Successfully synced ${syncedVisitIds.size} web visits to Firestore via batch")
            }

            // 2. Sync App Sessions in batches
            val syncedSessionIds = mutableListOf<Long>()
            if (unsyncedSessions.isNotEmpty()) {
                for (chunk in unsyncedSessions.chunked(250)) {
                    val batch = firestore.batch()
                    for (session in chunk) {
                        val docId = "session_${session.startTimestamp}_${session.packageName.replace('.', '_')}"
                        val sessionPayload = hashMapOf<String, Any>(
                            "sessionId" to docId,
                            "localId" to session.id,
                            "packageName" to session.packageName,
                            "appName" to session.appName,
                            "startTimestamp" to session.startTimestamp,
                            "startDate" to Date(session.startTimestamp),
                            "endTimestamp" to session.endTimestamp,
                            "endDate" to Date(session.endTimestamp),
                            "durationMillis" to session.durationMillis,
                            "isActive" to false,
                            "syncedAt" to FieldValue.serverTimestamp(),
                            "updatedAt" to FieldValue.serverTimestamp()
                        )
                        val docRef = userDoc.collection("app_sessions").document(docId)
                        batch.set(docRef, sessionPayload, SetOptions.merge())
                    }
                    batch.commit().await()
                    val ids = chunk.map { it.id }
                    appSessionDao.markAsSynced(ids)
                    syncedSessionIds.addAll(ids)
                }
                Log.d(TAG, "Successfully synced ${syncedSessionIds.size} app sessions to Firestore via batch")
            }

            return SyncResult.Success(syncedVisitIds.size, syncedSessionIds.size)
        } catch (e: Exception) {
            Log.e(TAG, "Error syncing records to Firestore", e)
            return SyncResult.Error(e.localizedMessage ?: "Unknown Firestore sync error", e)
        }
    }
}

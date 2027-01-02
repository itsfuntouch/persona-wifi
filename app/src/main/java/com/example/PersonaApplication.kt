package com.example

import android.app.Application
import android.util.Log
import com.example.data.local.PersonaDatabase
import com.example.service.AccessibilityHealthHelper
import com.example.service.AccessibilityWatchdogWorker
import com.example.service.DeviceStatusMonitor
import com.example.service.ServiceGuardService
import com.example.service.WebNotificationDispatcher
import com.example.sync.FirestoreSyncManager
import com.example.sync.SyncScheduler
import com.example.util.FirebaseBootstrap
import com.google.firebase.auth.FirebaseAuth
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Application class initializing Firebase defensively, global background WorkManager schedules,
 * web-sent direct-URL notification dispatching, and real-time device status sync to Firestore.
 */
class PersonaApplication : Application() {

    companion object {
        private const val TAG = "PersonaApplication"
    }

    private val appScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private var telemetrySyncJob: Job? = null

    override fun onCreate() {
        super.onCreate()
        val firebaseApp = FirebaseBootstrap.ensureInitialized(this).app

        // Enqueue fallback periodic batch sync (safety net) and accessibility watchdog every 15 minutes
        if (AccessibilityHealthHelper.isUserUnlocked(this)) {
            SyncScheduler.schedulePeriodicSync(this)
            AccessibilityWatchdogWorker.schedule(this)
            if (AccessibilityHealthHelper.isGuardServiceEnabled(this) &&
                AccessibilityHealthHelper.isAccessibilityEnabledInSettings(this)
            ) {
                ServiceGuardService.startIfAllowed(this)
            }
        }

        val syncManager = FirestoreSyncManager(this, PersonaDatabase.getInstance(this))
        val deviceMonitor = DeviceStatusMonitor.getInstance(this)
        val webDispatcher = WebNotificationDispatcher.getInstance(this)

        if (firebaseApp != null) {
            try {
                val auth = FirebaseAuth.getInstance(firebaseApp)
                auth.addAuthStateListener { firebaseAuth ->
                    val user = firebaseAuth.currentUser
                    if (user != null) {
                        webDispatcher.startListening(user.uid)
                    } else {
                        webDispatcher.stopListening()
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, "Unable to attach AuthStateListener for WebNotificationDispatcher: ${e.message}")
            }
        }

        // Real-time telemetry change listener: automatically updates Firestore
        // whenever charging state, battery percentage, or internet source changes.
        deviceMonitor.onStatusChangedListener = {
            telemetrySyncJob?.cancel()
            telemetrySyncJob = appScope.launch {
                // Debounce 1.5s to batch rapid intermediate changes smoothly without friction
                delay(1500)
                val app = FirebaseBootstrap.ensureInitialized(this@PersonaApplication).app ?: return@launch
                val user = try {
                    FirebaseAuth.getInstance(app).currentUser
                } catch (_: Exception) {
                    null
                }
                if (user != null) {
                    syncManager.syncUserProfileAndDeviceTelemetry()
                }
            }
        }
    }
}

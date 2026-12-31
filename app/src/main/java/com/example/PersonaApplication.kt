package com.example

import android.app.Application
import com.example.data.local.PersonaDatabase
import com.example.service.DeviceStatusMonitor
import com.example.sync.FirestoreSyncManager
import com.example.sync.SyncScheduler
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Application class initializing global background WorkManager schedules
 * and friction-free real-time device status synchronization to Cloud Firestore.
 */
class PersonaApplication : Application() {

    private val appScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private var telemetrySyncJob: Job? = null

    override fun onCreate() {
        super.onCreate()
        // Enqueue fallback periodic batch sync (safety net) every 15 minutes
        SyncScheduler.schedulePeriodicSync(this)

        val syncManager = FirestoreSyncManager(this, PersonaDatabase.getInstance(this))
        val deviceMonitor = DeviceStatusMonitor.getInstance(this)

        // Real-time telemetry change listener: automatically updates Firestore
        // whenever charging state, battery percentage, or internet source changes.
        deviceMonitor.onStatusChangedListener = {
            telemetrySyncJob?.cancel()
            telemetrySyncJob = appScope.launch {
                // Debounce 1.5s to batch rapid intermediate changes smoothly without friction
                delay(1500)
                if (Firebase.auth.currentUser != null) {
                    syncManager.syncUserProfileAndDeviceTelemetry()
                }
            }
        }
    }
}

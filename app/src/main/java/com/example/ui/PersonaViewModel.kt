package com.example.ui

import android.app.Application
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.os.PowerManager
import android.provider.Settings
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.auth.AuthManager
import com.example.data.local.AppNotificationEntity
import com.example.data.local.AppSessionEntity
import com.example.data.local.PersonaDatabase
import com.example.data.local.WebVisitEntity
import com.example.data.repository.PersonaRepository
import com.example.data.local.UserSettingsManager
import com.example.service.AccessibilityHealthHelper
import com.example.service.AccessibilityHealthSnapshot
import com.example.service.AccessibilityWatchdogWorker
import com.example.service.AppResourceMonitor
import com.example.service.AppResourceStats
import com.example.service.BandwidthWindow
import com.example.service.BatteryStatus
import com.example.service.DeviceStatusMonitor
import com.example.service.NetworkStatus
import com.example.service.NotificationAccessHelper
import com.example.service.NotificationAnalytics
import com.example.service.NotificationSummary
import com.example.service.NotificationTimeWindow
import com.example.service.PersonaAccessibilityService
import com.example.service.PersonaNotificationListenerService
import com.example.service.PowerOptimizationTip
import com.example.service.ServiceGuardService
import com.example.service.UrlExtractor
import com.example.service.UsageStatsHelper
import com.example.service.WifiBandwidthMonitor
import com.example.service.WifiManagementState
import com.example.sync.FirestoreSyncManager
import com.example.sync.SyncResult
import com.example.sync.SyncScheduler
import com.google.firebase.auth.FirebaseUser
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class PersonaViewModel(application: Application) : AndroidViewModel(application) {

    private val database = PersonaDatabase.getInstance(application)
    private val repository = PersonaRepository.getInstance(application)
    val authManager = AuthManager(application)
    private val syncManager = FirestoreSyncManager(application, database)
    private val userSettings = UserSettingsManager.getInstance(application)
    private val deviceMonitor = DeviceStatusMonitor.getInstance(application)
    private val resourceMonitor = AppResourceMonitor.getInstance(application)
    private val wifiMonitor = WifiBandwidthMonitor.getInstance(application)

    val currentUser: StateFlow<FirebaseUser?> = authManager.currentUser
    val userName: StateFlow<String> = userSettings.userName
    val batteryStatus: StateFlow<BatteryStatus> = deviceMonitor.batteryStatus
    val networkStatus: StateFlow<NetworkStatus> = deviceMonitor.networkStatus
    val appResourceStats: StateFlow<AppResourceStats> = resourceMonitor.resourceStats
    val wifiState: StateFlow<WifiManagementState> = wifiMonitor.state
    val selectedBandwidthWindow: StateFlow<BandwidthWindow> = wifiMonitor.selectedWindow
    val wifiOnlySync: StateFlow<Boolean> = userSettings.wifiOnlySync
    val wifiDataCapGb: StateFlow<Int> = userSettings.wifiDataCapGb
    val lastAppOpenTimestamp: StateFlow<Long> = userSettings.lastAppOpenTimestamp

    fun recordAppOpened() {
        userSettings.recordAppOpened()
        viewModelScope.launch {
            if (currentUser.value != null) {
                syncManager.syncUserProfileAndDeviceTelemetry()
            }
        }
    }

    fun updateUserName(name: String) {
        userSettings.setUserName(name)
        viewModelScope.launch {
            syncManager.syncUserProfileAndDeviceTelemetry()
        }
    }

    fun refreshDeviceStatus() {
        deviceMonitor.refresh()
        resourceMonitor.refreshResourceStats()
        viewModelScope.launch {
            wifiMonitor.refresh()
        }
    }

    fun refreshWifiState(window: BandwidthWindow = selectedBandwidthWindow.value) {
        viewModelScope.launch {
            wifiMonitor.refresh(window)
        }
    }

    fun selectBandwidthWindow(window: BandwidthWindow) {
        wifiMonitor.setWindow(window)
        viewModelScope.launch {
            wifiMonitor.refresh(window)
        }
    }

    fun sampleWifiThroughput() {
        wifiMonitor.sampleThroughputTick()
    }

    fun resetWifiSessionCounters() {
        wifiMonitor.resetSessionCounters()
    }

    fun setWifiOnlySync(enabled: Boolean) {
        userSettings.setWifiOnlySync(enabled)
        SyncScheduler.schedulePeriodicSync(getApplication(), forceUpdate = true)
    }

    fun setWifiDataCapGb(capGb: Int) {
        userSettings.setWifiDataCapGb(capGb)
    }

    fun refreshResourceStats() {
        resourceMonitor.refreshResourceStats()
    }

    fun getOptimizationTips(stats: AppResourceStats): List<PowerOptimizationTip> {
        return resourceMonitor.getOptimizationTips(stats)
    }

    // Live Service Telemetry & Health
    val isServiceConnected: StateFlow<Boolean> = PersonaAccessibilityService.isServiceConnected
    val lastCapturedUrl: StateFlow<String?> = PersonaAccessibilityService.lastCapturedUrl
    val lastCapturedDomain: StateFlow<String?> = PersonaAccessibilityService.lastCapturedDomain
    val currentForegroundApp: StateFlow<String?> = PersonaAccessibilityService.currentForegroundApp
    val currentForegroundPackage: StateFlow<String?> = PersonaAccessibilityService.currentForegroundPackage
    val currentSessionStartTime: StateFlow<Long> = PersonaAccessibilityService.currentSessionStartTime

    private val _accessibilityHealth = MutableStateFlow(
        AccessibilityHealthHelper.getHealthSnapshot(application)
    )
    val accessibilityHealth: StateFlow<AccessibilityHealthSnapshot> =
        _accessibilityHealth.asStateFlow()

    private var accessibilitySettingsObserver: ContentObserver? = null

    // Room SQLite Reactive Streams for Firestore Sync Pipeline
    val recentWebVisits: StateFlow<List<WebVisitEntity>> = repository.allWebVisits
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = emptyList()
        )

    val recentAppSessions: StateFlow<List<AppSessionEntity>> = repository.allAppSessions
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = emptyList()
        )

    // Notification Tracking State
    val isNotificationListenerConnected: StateFlow<Boolean> =
        PersonaNotificationListenerService.isListenerConnected

    private val _isNotificationAccessGranted = MutableStateFlow(
        NotificationAccessHelper.isNotificationAccessGranted(application)
    )
    val isNotificationAccessGranted: StateFlow<Boolean> =
        _isNotificationAccessGranted.asStateFlow()

    private val _selectedNotificationWindow = MutableStateFlow(NotificationTimeWindow.TODAY)
    val selectedNotificationWindow: StateFlow<NotificationTimeWindow> =
        _selectedNotificationWindow.asStateFlow()

    private val _selectedNotificationPackageFilter = MutableStateFlow<String?>(null)
    val selectedNotificationPackageFilter: StateFlow<String?> =
        _selectedNotificationPackageFilter.asStateFlow()

    private val _notificationSearchQuery = MutableStateFlow("")
    val notificationSearchQuery: StateFlow<String> = _notificationSearchQuery.asStateFlow()

    val recentNotifications: StateFlow<List<AppNotificationEntity>> = repository.allAppNotifications
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = emptyList()
        )

    val notificationSummary: StateFlow<NotificationSummary> = combine(
        recentNotifications,
        _selectedNotificationWindow
    ) { notifications, window ->
        NotificationAnalytics.computeSummary(
            allNotifications = notifications,
            window = window
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = NotificationAnalytics.computeSummary(emptyList(), NotificationTimeWindow.TODAY)
    )

    val filteredNotifications: StateFlow<List<AppNotificationEntity>> = combine(
        recentNotifications,
        _selectedNotificationWindow,
        _selectedNotificationPackageFilter,
        _notificationSearchQuery
    ) { notifications, window, pkgFilter, query ->
        NotificationAnalytics.filterNotifications(
            notifications = notifications,
            window = window,
            selectedPackage = pkgFilter,
            searchQuery = query
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = emptyList()
    )

    // Sync Queue Counts
    val unsyncedCount: StateFlow<Int> = combine(
        recentWebVisits,
        recentAppSessions,
        recentNotifications
    ) { visits, sessions, notifications ->
        visits.count { !it.isSynced } +
            sessions.count { !it.isSynced } +
            notifications.count { !it.isSynced }
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = 0
    )

    val totalSyncedCount: StateFlow<Int> = combine(
        recentWebVisits,
        recentAppSessions,
        recentNotifications
    ) { visits, sessions, notifications ->
        visits.count { it.isSynced } +
            sessions.count { it.isSynced } +
            notifications.count { it.isSynced }
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = 0
    )

    val syncedWebVisitsCount: StateFlow<Int> = recentWebVisits
        .map { visits -> visits.count { it.isSynced } }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = 0
        )

    val pendingWebVisitsCount: StateFlow<Int> = recentWebVisits
        .map { visits -> visits.count { !it.isSynced } }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = 0
        )

    val syncedAppSessionsCount: StateFlow<Int> = recentAppSessions
        .map { sessions -> sessions.count { it.isSynced } }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = 0
        )

    val pendingAppSessionsCount: StateFlow<Int> = recentAppSessions
        .map { sessions -> sessions.count { !it.isSynced } }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = 0
        )

    private val _isSyncing = MutableStateFlow(false)
    val isSyncing: StateFlow<Boolean> = _isSyncing.asStateFlow()

    private val _lastSyncMessage = MutableStateFlow<String?>("Ready to sync to Firestore")
    val lastSyncMessage: StateFlow<String?> = _lastSyncMessage.asStateFlow()

    private val _lastSyncTimestamp = MutableStateFlow<Long>(0L)
    val lastSyncTimestamp: StateFlow<Long> = _lastSyncTimestamp.asStateFlow()

    init {
        SyncScheduler.schedulePeriodicSync(application)
        AccessibilityWatchdogWorker.schedule(application)
        accessibilitySettingsObserver = AccessibilityHealthHelper.registerSettingsObserver(application) {
            refreshAccessibilityHealth()
        }
        viewModelScope.launch {
            PersonaAccessibilityService.isServiceConnected.collect {
                refreshAccessibilityHealth()
            }
        }
        viewModelScope.launch {
            ServiceGuardService.isRunning.collect {
                refreshAccessibilityHealth()
            }
        }
        viewModelScope.launch {
            wifiMonitor.refresh()
        }
    }

    override fun onCleared() {
        AccessibilityHealthHelper.unregisterSettingsObserver(getApplication(), accessibilitySettingsObserver)
        accessibilitySettingsObserver = null
        super.onCleared()
    }

    fun isAccessibilityServiceEnabled(context: Context): Boolean {
        return AccessibilityHealthHelper.isAccessibilityEnabledInSettings(context)
    }

    fun refreshAccessibilityHealth() {
        val ctx = getApplication<Application>()
        _accessibilityHealth.value = AccessibilityHealthHelper.getHealthSnapshot(ctx)
        ServiceGuardService.refreshNotification(ctx)
    }

    fun setKeepAliveGuardEnabled(enabled: Boolean) {
        val ctx = getApplication<Application>()
        AccessibilityHealthHelper.setGuardServiceEnabled(ctx, enabled)
        if (enabled) {
            ServiceGuardService.startIfAllowed(ctx)
        } else {
            ServiceGuardService.stop(ctx)
        }
        refreshAccessibilityHealth()
    }

    fun setHealthAlertsEnabled(enabled: Boolean) {
        val ctx = getApplication<Application>()
        AccessibilityHealthHelper.setHealthAlertsEnabled(ctx, enabled)
        refreshAccessibilityHealth()
    }

    fun runAccessibilityHealthCheckNow() {
        val ctx = getApplication<Application>()
        AccessibilityWatchdogWorker.runNow(ctx)
        refreshAccessibilityHealth()
    }

    fun isUsageAccessGranted(context: Context): Boolean {
        return UsageStatsHelper.hasUsageStatsPermission(context)
    }

    fun isBatteryOptimizationIgnored(context: Context): Boolean {
        val powerManager = context.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return false
        return powerManager.isIgnoringBatteryOptimizations(context.packageName)
    }

    fun isLocationPermissionGranted(context: Context): Boolean {
        return androidx.core.content.ContextCompat.checkSelfPermission(
            context,
            android.Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED ||
        androidx.core.content.ContextCompat.checkSelfPermission(
            context,
            android.Manifest.permission.ACCESS_COARSE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
    }

    fun isNotificationAccessGranted(context: Context): Boolean {
        return NotificationAccessHelper.isNotificationAccessGranted(context)
    }

    fun selectNotificationWindow(window: NotificationTimeWindow) {
        _selectedNotificationWindow.value = window
    }

    fun selectNotificationPackageFilter(packageName: String?) {
        _selectedNotificationPackageFilter.value = packageName
    }

    fun setNotificationSearchQuery(query: String) {
        _notificationSearchQuery.value = query
    }

    fun requestNotificationListenerRebind(context: Context) {
        NotificationAccessHelper.requestRebindIfGranted(context)
    }

    fun refreshNotificationAccessState(context: Context = getApplication()) {
        _isNotificationAccessGranted.value = NotificationAccessHelper.isNotificationAccessGranted(context)
        if (_isNotificationAccessGranted.value) {
            NotificationAccessHelper.requestRebindIfGranted(context)
        }
    }

    fun refreshUsageStats() {
        deviceMonitor.refresh()
        refreshNotificationAccessState(getApplication())
        refreshAccessibilityHealth()
        if (AccessibilityHealthHelper.isGuardServiceEnabled(getApplication()) &&
            AccessibilityHealthHelper.isAccessibilityEnabledInSettings(getApplication()) &&
            !ServiceGuardService.isRunning.value
        ) {
            ServiceGuardService.startIfAllowed(getApplication())
        }
        viewModelScope.launch {
            wifiMonitor.refresh()
        }
    }

    fun triggerSyncNow() {
        if (_isSyncing.value) return
        _isSyncing.value = true
        _lastSyncMessage.value = "Connecting to Firestore..."

        viewModelScope.launch {
            try {
                SyncScheduler.triggerImmediateSync(getApplication())

                when (val result = syncManager.syncUnsentRecords()) {
                    is SyncResult.Success -> {
                        _lastSyncTimestamp.value = System.currentTimeMillis()
                        _lastSyncMessage.value = "Synced ${result.visitsSynced} visits, ${result.sessionsSynced} sessions, and ${result.notificationsSynced} notifications to Firestore"
                    }
                    is SyncResult.NoDataToSync -> {
                        _lastSyncTimestamp.value = System.currentTimeMillis()
                        _lastSyncMessage.value = "All records in Firestore are up to date"
                    }
                    is SyncResult.Unauthenticated -> {
                        _lastSyncMessage.value = "Sign in to sync data to Cloud Firestore"
                    }
                    is SyncResult.Error -> {
                        _lastSyncMessage.value = "Sync error: ${result.message}"
                    }
                }
            } catch (e: Exception) {
                _lastSyncMessage.value = "Sync failed: ${e.localizedMessage}"
            } finally {
                _isSyncing.value = false
            }
        }
    }

    fun registerWithEmailPassword(
        email: String,
        password: String,
        onSuccess: () -> Unit = {},
        onError: (String) -> Unit
    ) {
        authManager.registerWithEmailPassword(
            email = email,
            password = password,
            scope = viewModelScope,
            onSuccess = {
                triggerSyncNow()
                onSuccess()
            },
            onError = onError
        )
    }

    fun loginWithEmailPassword(
        email: String,
        password: String,
        onSuccess: () -> Unit = {},
        onError: (String) -> Unit
    ) {
        authManager.loginWithEmailPassword(
            email = email,
            password = password,
            scope = viewModelScope,
            onSuccess = {
                triggerSyncNow()
                onSuccess()
            },
            onError = onError
        )
    }

    fun signOut() {
        authManager.signOut()
        _lastSyncMessage.value = "Signed out"
    }

    fun reconcileFromUsageStats() {
        viewModelScope.launch {
            val now = System.currentTimeMillis()
            val startWindow = now - (24 * 60 * 60 * 1000L) // Past 24 hours

            val sessions = UsageStatsHelper.querySessionsFromUsageEvents(getApplication(), startWindow, now)
            for (session in sessions) {
                repository.insertAppSession(session)
            }
            _lastSyncMessage.value = "Queued ${sessions.size} app sessions from system usage stats"
        }
    }

    fun recordSimulatedAppSession(appName: String, packageName: String, durationSeconds: Long) {
        viewModelScope.launch {
            val now = System.currentTimeMillis()
            val durationMillis = durationSeconds * 1000L
            val session = AppSessionEntity(
                packageName = packageName,
                appName = appName,
                startTimestamp = now - durationMillis,
                endTimestamp = now,
                durationMillis = durationMillis,
                isSynced = false
            )
            repository.insertAppSession(session)
            _lastSyncMessage.value = "Queued simulated app session for Firestore sync"
        }
    }

    fun recordSimulatedWebVisit(url: String, browserPackage: String = "com.android.chrome") {
        if (!UrlExtractor.isValidWebUrl(url)) return
        val domain = UrlExtractor.extractBaseDomain(url)

        viewModelScope.launch {
            val visit = WebVisitEntity(
                url = url,
                baseDomain = domain,
                browserPackage = browserPackage,
                timestamp = System.currentTimeMillis(),
                isSynced = false
            )
            repository.insertWebVisit(visit)
            _lastSyncMessage.value = "Queued simulated web visit for Firestore sync"
        }
    }

    fun deleteWebVisit(id: Long) {
        viewModelScope.launch {
            database.webVisitDao().deleteById(id)
        }
    }

    fun deleteAppSession(id: Long) {
        viewModelScope.launch {
            database.appSessionDao().deleteById(id)
        }
    }

    fun clearAllWebVisits() {
        viewModelScope.launch {
            repository.clearAllWebVisits()
            _lastSyncMessage.value = "Cleared all web visits"
        }
    }

    fun clearAllAppSessions() {
        viewModelScope.launch {
            repository.clearAllAppSessions()
            _lastSyncMessage.value = "Cleared all app sessions"
        }
    }

    fun deleteNotification(id: Long) {
        viewModelScope.launch {
            repository.deleteNotification(id)
        }
    }

    fun clearAllNotifications() {
        viewModelScope.launch {
            repository.clearAllNotifications()
            _lastSyncMessage.value = "Cleared local notification log"
        }
    }
}


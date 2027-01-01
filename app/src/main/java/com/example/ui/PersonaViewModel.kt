package com.example.ui

import android.app.Application
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.os.PowerManager
import android.provider.Settings
import android.text.TextUtils
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.auth.AuthManager
import com.example.data.local.AppSessionEntity
import com.example.data.local.PersonaDatabase
import com.example.data.local.WebVisitEntity
import com.example.data.repository.PersonaRepository
import com.example.data.local.UserSettingsManager
import com.example.service.AppResourceMonitor
import com.example.service.AppResourceStats
import com.example.service.BandwidthWindow
import com.example.service.BatteryStatus
import com.example.service.DeviceStatusMonitor
import com.example.service.NetworkStatus
import com.example.service.PersonaAccessibilityService
import com.example.service.PowerOptimizationTip
import com.example.service.UrlExtractor
import com.example.service.UsageStatsHelper
import com.example.service.WifiBandwidthMonitor
import com.example.service.WifiManagementState
import com.example.sync.FirestoreSyncManager
import com.example.sync.SyncResult
import com.example.sync.SyncScheduler
import com.example.util.DeviceBrand
import com.example.util.OemAppHideHelper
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

    // Live Service Telemetry
    val isServiceConnected: StateFlow<Boolean> = PersonaAccessibilityService.isServiceConnected
    val lastCapturedUrl: StateFlow<String?> = PersonaAccessibilityService.lastCapturedUrl
    val lastCapturedDomain: StateFlow<String?> = PersonaAccessibilityService.lastCapturedDomain
    val currentForegroundApp: StateFlow<String?> = PersonaAccessibilityService.currentForegroundApp
    val currentForegroundPackage: StateFlow<String?> = PersonaAccessibilityService.currentForegroundPackage
    val currentSessionStartTime: StateFlow<Long> = PersonaAccessibilityService.currentSessionStartTime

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

    // Sync Queue Counts
    val unsyncedCount: StateFlow<Int> = combine(recentWebVisits, recentAppSessions) { visits, sessions ->
        visits.count { !it.isSynced } + sessions.count { !it.isSynced }
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = 0
    )

    val totalSyncedCount: StateFlow<Int> = combine(recentWebVisits, recentAppSessions) { visits, sessions ->
        visits.count { it.isSynced } + sessions.count { it.isSynced }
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

    private val _isAppIconHidden = MutableStateFlow(false)
    val isAppIconHidden: StateFlow<Boolean> = _isAppIconHidden.asStateFlow()

    init {
        SyncScheduler.schedulePeriodicSync(application)
        _isAppIconHidden.value = isAppHidden(application)
        viewModelScope.launch {
            wifiMonitor.refresh()
        }
    }

    companion object {
        const val LAUNCHER_ALIAS_COMPONENT = "com.example.MainActivityAlias"
    }

    val detectedBrand: DeviceBrand = OemAppHideHelper.detectDeviceBrand()

    fun refreshAppHiddenState(context: Context) {
        _isAppIconHidden.value = isAppHidden(context)
    }

    fun isAppHidden(context: Context): Boolean {
        return try {
            val alias = ComponentName(context, LAUNCHER_ALIAS_COMPONENT)
            val state = context.packageManager.getComponentEnabledSetting(alias)
            state == PackageManager.COMPONENT_ENABLED_STATE_DISABLED ||
                    state == PackageManager.COMPONENT_ENABLED_STATE_DISABLED_USER ||
                    state == PackageManager.COMPONENT_ENABLED_STATE_DISABLED_UNTIL_USED
        } catch (e: Exception) {
            Log.e("PersonaViewModel", "Failed to check if app is hidden", e)
            false
        }
    }

    fun setAppHidden(context: Context, hide: Boolean): Boolean {
        return try {
            val alias = ComponentName(context, LAUNCHER_ALIAS_COMPONENT)
            val newState = if (hide) {
                PackageManager.COMPONENT_ENABLED_STATE_DISABLED
            } else {
                PackageManager.COMPONENT_ENABLED_STATE_ENABLED
            }
            // Passing flag 0 sends an immediate package changed broadcast so OEM launchers
            // (Samsung One UI Home, ColorOS, FuntouchOS, HiOS) immediately drop or restore the icon.
            try {
                context.packageManager.setComponentEnabledSetting(
                    alias,
                    newState,
                    0
                )
            } catch (e: Exception) {
                Log.w("PersonaViewModel", "Flag 0 threw exception, falling back to DONT_KILL_APP: ${e.message}")
                context.packageManager.setComponentEnabledSetting(
                    alias,
                    newState,
                    PackageManager.DONT_KILL_APP
                )
            }
            val verified = isAppHidden(context)
            _isAppIconHidden.value = verified
            Log.i("PersonaViewModel", "Launcher alias set: hide=$hide, newState=$newState, verified=$verified")
            true
        } catch (e: Exception) {
            Log.e("PersonaViewModel", "Failed to update app launcher component state", e)
            false
        }
    }

    fun openOemHideSettings(context: Context, brand: DeviceBrand = detectedBrand): Boolean {
        return OemAppHideHelper.openHideSettings(context, brand)
    }

    fun getOemBrandGuide(brand: DeviceBrand = detectedBrand) = OemAppHideHelper.getGuideForBrand(brand)

    fun isAccessibilityServiceEnabled(context: Context): Boolean {
        val expectedServiceName = "${context.packageName}/${PersonaAccessibilityService::class.java.canonicalName}"
        val enabledServices = Settings.Secure.getString(
            context.contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        ) ?: return false

        val colonSplitter = TextUtils.SimpleStringSplitter(':')
        colonSplitter.setString(enabledServices)
        while (colonSplitter.hasNext()) {
            val componentName = colonSplitter.next()
            if (componentName.equals(expectedServiceName, ignoreCase = true)) {
                return true
            }
        }
        return false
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

    fun refreshUsageStats() {
        deviceMonitor.refresh()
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
                        _lastSyncMessage.value = "Successfully synced ${result.visitsSynced} visits and ${result.sessionsSynced} sessions to Firestore"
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
}


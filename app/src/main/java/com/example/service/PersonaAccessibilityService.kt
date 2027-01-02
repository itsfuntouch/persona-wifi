package com.example.service

import android.accessibilityservice.AccessibilityService
import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Build
import android.os.PowerManager
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.inputmethod.InputMethodManager
import androidx.core.content.ContextCompat
import com.example.data.local.PersonaDatabase
import com.example.data.repository.PersonaRepository
import com.example.sync.FirestoreSyncManager
import com.example.sync.SyncScheduler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

class PersonaAccessibilityService : AccessibilityService() {

    private val serviceJob = SupervisorJob()
    private val serviceScope = CoroutineScope(Dispatchers.IO + serviceJob)

    // Lazily initialized only after credential-encrypted storage is unlocked (Direct Boot safe)
    private var database: PersonaDatabase? = null
    private var repository: PersonaRepository? = null
    private var syncManager: FirestoreSyncManager? = null
    private var activeAppSyncJob: Job? = null

    private var isReceiverRegistered = false
    private var lastHeartbeatTimestamp: Long = 0L

    // Cached keyboard and launcher lookups to avoid synchronous IPC on every accessibility event
    private var cachedKeyboardPackages: Set<String> = emptySet()
    private var cachedDefaultLauncherPackage: String? = null
    private var lastPackageCacheRefreshMs: Long = 0L

    // Web Tracking State (deduplicated by normalized URL to prevent re-recording during scroll/interaction)
    private var lastRecordedNormalizedUrl: String? = null
    private var lastRecordedRawUrl: String? = null
    private var lastUrlCheckTimestamp: Long = 0L

    // App Session Tracking State (open and close time of each app session)
    private var activePackageName: String? = null
    private var activeSessionStartTime: Long = 0L
    private var activeAppName: String? = null
    private var activeSessionDocId: String? = null

    private val systemStateReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val action = intent?.action ?: return
            try {
                when (action) {
                    Intent.ACTION_SCREEN_OFF -> {
                        Log.d(TAG, "Screen turned off. Flushing active session safely.")
                        closeActiveAppSession(
                            endTime = System.currentTimeMillis(),
                            acquireFlushWakeLock = true
                        )
                        _currentForegroundApp.value = "Screen Off"
                        _currentForegroundPackage.value = null
                        _currentSessionStartTime.value = 0L
                        recordHeartbeatIfDue(force = true)
                    }
                    Intent.ACTION_SCREEN_ON,
                    Intent.ACTION_USER_PRESENT -> {
                        Log.d(TAG, "Screen active ($action). Verifying persistence state.")
                        ensureUnlockedDependencies()
                        _currentForegroundApp.value = activeAppName ?: "Home Screen"
                        recordHeartbeatIfDue(force = true)
                        if (AccessibilityHealthHelper.isUserUnlocked(applicationContext)) {
                            NotificationAccessHelper.requestRebindIfGranted(applicationContext)
                            if (AccessibilityHealthHelper.isGuardServiceEnabled(applicationContext) &&
                                !ServiceGuardService.isRunning.value
                            ) {
                                ServiceGuardService.startIfAllowed(applicationContext)
                            }
                        }
                    }
                    Intent.ACTION_USER_UNLOCKED -> {
                        Log.i(TAG, "User unlocked device after reboot. Initializing storage and sync.")
                        ensureUnlockedDependencies()
                        SyncScheduler.schedulePeriodicSync(applicationContext)
                        AccessibilityWatchdogWorker.schedule(applicationContext)
                        NotificationAccessHelper.requestRebindIfGranted(applicationContext)
                        if (AccessibilityHealthHelper.isGuardServiceEnabled(applicationContext)) {
                            ServiceGuardService.startIfAllowed(applicationContext)
                        }
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, "Error handling broadcast $action: ${e.message}")
            }
        }
    }

    companion object {
        private const val TAG = "PersonaAccessibility"
        private const val MIN_SESSION_DURATION_MILLIS = 1000L
        private const val CONTENT_CHANGE_URL_THROTTLE_MILLIS = 1500L
        private const val PACKAGE_CACHE_TTL_MILLIS = 5 * 60 * 1000L
        private const val HEARTBEAT_INTERVAL_MILLIS = 5 * 60 * 1000L
        private const val SCREEN_OFF_WAKELOCK_TIMEOUT_MS = 5_000L
        private const val MAX_TRAVERSAL_DEPTH = 14
        private const val MAX_TRAVERSED_NODES = 180

        private val _isServiceConnected = MutableStateFlow(false)
        val isServiceConnected: StateFlow<Boolean> = _isServiceConnected.asStateFlow()

        private val _lastCapturedUrl = MutableStateFlow<String?>(null)
        val lastCapturedUrl: StateFlow<String?> = _lastCapturedUrl.asStateFlow()

        private val _lastCapturedDomain = MutableStateFlow<String?>(null)
        val lastCapturedDomain: StateFlow<String?> = _lastCapturedDomain.asStateFlow()

        private val _currentForegroundApp = MutableStateFlow<String?>("Home Screen")
        val currentForegroundApp: StateFlow<String?> = _currentForegroundApp.asStateFlow()

        private val _currentForegroundPackage = MutableStateFlow<String?>("android")
        val currentForegroundPackage: StateFlow<String?> = _currentForegroundPackage.asStateFlow()

        private val _currentSessionStartTime = MutableStateFlow<Long>(0L)
        val currentSessionStartTime: StateFlow<Long> = _currentSessionStartTime.asStateFlow()

        // Known browser package names
        val SUPPORTED_BROWSER_PACKAGES = setOf(
            "com.android.chrome",
            "com.chrome.beta",
            "com.chrome.dev",
            "com.chrome.canary",
            "org.mozilla.firefox",
            "org.mozilla.firefox_beta",
            "org.mozilla.fenix",
            "com.microsoft.emmx",
            "com.brave.browser",
            "com.sec.android.app.sbrowser",
            "com.sec.android.app.sbrowser.beta",
            "com.opera.browser",
            "com.opera.mini.native",
            "com.opera.touch",
            "com.duckduckgo.mobile.android",
            "com.vivaldi.browser",
            "com.android.browser"
        )

        // Known view IDs per browser family
        private val COMMON_URL_VIEW_IDS = listOf(
            "url_bar",
            "search_box_text",
            "toolbar_url",
            "location_bar_edit_text",
            "omnibarTextInput",
            "url_field",
            "search_box",
            "address_bar"
        )

        // System packages to exclude from starting or interrupting app session auditing
        private val SYSTEM_IGNORED_PACKAGES = setOf(
            "com.android.systemui",
            "android",
            "com.google.android.gms",
            "com.google.android.permissioncontroller",
            "com.android.permissioncontroller",
            "com.google.android.packageinstaller",
            "com.android.packageinstaller",
            "com.google.android.as",
            "com.google.android.feedback",
            "com.google.android.ext.services"
        )

        private val KNOWN_LAUNCHERS = setOf(
            "com.google.android.apps.nexuslauncher",
            "com.android.launcher3",
            "com.android.launcher",
            "com.sec.android.app.launcher",
            "com.miui.home",
            "com.huawei.android.launcher",
            "com.oppo.launcher",
            "com.oneplus.launcher"
        )
    }

    private fun ensureUnlockedDependencies(): Boolean {
        if (!AccessibilityHealthHelper.isUserUnlocked(applicationContext)) {
            Log.d(TAG, "Storage still locked (Direct Boot). Deferring DB/Firebase initialization.")
            return false
        }
        return try {
            if (database == null) {
                database = PersonaDatabase.getInstance(applicationContext)
            }
            if (repository == null) {
                repository = PersonaRepository.getInstance(applicationContext)
            }
            val db = database
            if (syncManager == null && db != null) {
                syncManager = FirestoreSyncManager(applicationContext, db)
            }
            true
        } catch (e: Exception) {
            Log.w(TAG, "Deferred dependency initialization failed: ${e.message}")
            false
        }
    }

    private fun registerSystemStateReceiver() {
        if (isReceiverRegistered) return
        try {
            val filter = IntentFilter().apply {
                addAction(Intent.ACTION_SCREEN_OFF)
                addAction(Intent.ACTION_SCREEN_ON)
                addAction(Intent.ACTION_USER_PRESENT)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                    addAction(Intent.ACTION_USER_UNLOCKED)
                }
            }
            ContextCompat.registerReceiver(
                this,
                systemStateReceiver,
                filter,
                ContextCompat.RECEIVER_NOT_EXPORTED
            )
            isReceiverRegistered = true
        } catch (e: Exception) {
            Log.w(TAG, "Failed to register system state receiver: ${e.message}")
        }
    }

    private fun unregisterSystemStateReceiver() {
        if (!isReceiverRegistered) return
        try {
            unregisterReceiver(systemStateReceiver)
        } catch (_: Exception) {
        } finally {
            isReceiverRegistered = false
        }
    }

    private fun recordHeartbeatIfDue(force: Boolean = false) {
        val now = System.currentTimeMillis()
        if (force || now - lastHeartbeatTimestamp >= HEARTBEAT_INTERVAL_MILLIS) {
            lastHeartbeatTimestamp = now
            AccessibilityHealthHelper.recordHeartbeat(applicationContext, now)
        }
    }

    private fun refreshPackageCachesIfNeeded() {
        val now = System.currentTimeMillis()
        if (now - lastPackageCacheRefreshMs < PACKAGE_CACHE_TTL_MILLIS && lastPackageCacheRefreshMs > 0L) {
            return
        }
        lastPackageCacheRefreshMs = now
        serviceScope.launch {
            try {
                val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
                cachedKeyboardPackages = imm?.enabledInputMethodList
                    ?.map { it.packageName }
                    ?.toSet()
                    .orEmpty()
            } catch (_: Exception) {
            }
            try {
                val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
                val resolveInfo = packageManager.resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY)
                cachedDefaultLauncherPackage = resolveInfo?.activityInfo?.packageName
            } catch (_: Exception) {
            }
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        try {
            _isServiceConnected.value = true
            lastHeartbeatTimestamp = System.currentTimeMillis()
            AccessibilityHealthHelper.recordConnected(applicationContext, lastHeartbeatTimestamp)

            registerSystemStateReceiver()
            refreshPackageCachesIfNeeded()

            if (ensureUnlockedDependencies()) {
                SyncScheduler.schedulePeriodicSync(applicationContext)
                AccessibilityWatchdogWorker.schedule(applicationContext)
                NotificationAccessHelper.requestRebindIfGranted(applicationContext)
                if (AccessibilityHealthHelper.isGuardServiceEnabled(applicationContext)) {
                    ServiceGuardService.startIfAllowed(applicationContext)
                }
            }

            Log.i(TAG, "PersonaAccessibilityService connected successfully")
        } catch (e: Exception) {
            // Never let an unexpected error in onServiceConnected crash the service and cause OS auto-disable
            Log.e(TAG, "Error during onServiceConnected", e)
        }
    }

    private fun startActiveSessionInFirestore(
        sessionId: String,
        packageName: String,
        appName: String,
        startTime: Long
    ) {
        if (!ensureUnlockedDependencies()) return
        activeAppSyncJob?.cancel()
        activeAppSyncJob = serviceScope.launch {
            try {
                // Short debounce (400ms) for newly opened active apps so transient activity switches settle
                delay(400)
                syncManager?.startActiveAppSession(
                    sessionId = sessionId,
                    packageName = packageName,
                    appName = appName,
                    startTimestamp = startTime
                )
            } catch (e: Exception) {
                Log.e(TAG, "Failed to start active app session in Firestore for $sessionId", e)
            }
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        try {
            if (!_isServiceConnected.value) {
                _isServiceConnected.value = true
                AccessibilityHealthHelper.recordConnected(applicationContext)
            }
            recordHeartbeatIfDue()
            refreshPackageCachesIfNeeded()

            val packageName = event.packageName?.toString() ?: return

            when (event.eventType) {
                AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED -> {
                    handleWindowStateChanged(packageName, event)
                }
                AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED -> {
                    val currentTime = System.currentTimeMillis()
                    if (currentTime - lastUrlCheckTimestamp >= CONTENT_CHANGE_URL_THROTTLE_MILLIS &&
                        isSupportedBrowser(packageName)
                    ) {
                        lastUrlCheckTimestamp = currentTime
                        handleBrowserUrlEvent(packageName)
                    }
                }
            }
        } catch (e: Exception) {
            // Catch all unexpected accessibility IPC exceptions so Android never disables the service
            Log.w(TAG, "Safely absorbed exception in onAccessibilityEvent: ${e.message}")
        }
    }

    private fun isKeyboardPackage(packageName: String): Boolean {
        val lower = packageName.lowercase()
        if (lower.contains("inputmethod") || lower.contains("keyboard") || lower.contains(".ime") ||
            lower.contains("honeyboard") || lower.contains("swiftkey") || lower.contains("sogou")
        ) {
            return true
        }
        return cachedKeyboardPackages.contains(packageName)
    }

    private fun isLauncherPackage(packageName: String): Boolean {
        if (KNOWN_LAUNCHERS.contains(packageName)) return true
        return cachedDefaultLauncherPackage != null && cachedDefaultLauncherPackage == packageName
    }

    private fun isTransientPopup(className: String?): Boolean {
        if (className == null) return false
        return className == "android.widget.Toast" ||
            className == "android.widget.PopupWindow" ||
            className == "android.widget.ListPopupWindow" ||
            className.contains("AutoCompleteTextView")
    }

    private fun handleWindowStateChanged(packageName: String, event: AccessibilityEvent) {
        val className = event.className?.toString()

        // 1. Ignore transient popups, toasts, and auto-complete dropdowns
        if (isTransientPopup(className)) {
            return
        }

        // 2. Ignore keyboards, system UI, and system overlay packages so they never disrupt active sessions
        if (SYSTEM_IGNORED_PACKAGES.contains(packageName) || isKeyboardPackage(packageName)) {
            return
        }

        val currentTime = System.currentTimeMillis()

        // 3. User pressed Home or went to Launcher: close active session and mark home
        if (isLauncherPackage(packageName)) {
            if (activePackageName != null) {
                Log.d(TAG, "Exited to Home screen. Closing active session for $activePackageName")
                closeActiveAppSession(currentTime)
            }
            _currentForegroundApp.value = "Home Screen"
            _currentForegroundPackage.value = packageName
            _currentSessionStartTime.value = 0L
            return
        }

        // 4. Same app session is already open:
        if (packageName == activePackageName) {
            if (isSupportedBrowser(packageName)) {
                handleBrowserUrlEvent(packageName)
            }
            return
        }

        // 5. Switching to a DIFFERENT application:
        closeActiveAppSession(currentTime)

        // Reset browser URL cache when switching away from previous browser
        lastRecordedNormalizedUrl = null
        lastRecordedRawUrl = null

        val appName = UsageStatsHelper.getAppName(applicationContext, packageName)
        val sessionId = "session_${currentTime}_${packageName.replace('.', '_')}"

        // Start tracking the new app session
        activeSessionDocId = sessionId
        activePackageName = packageName
        activeSessionStartTime = currentTime
        activeAppName = appName

        _currentForegroundApp.value = appName
        _currentForegroundPackage.value = packageName
        _currentSessionStartTime.value = currentTime

        Log.d(TAG, "Started tracking app session for $appName ($packageName, id=$sessionId) at $currentTime")

        // Sync in-progress active app session to Firestore app_sessions subcollection
        startActiveSessionInFirestore(
            sessionId = sessionId,
            packageName = packageName,
            appName = appName,
            startTime = currentTime
        )

        if (isSupportedBrowser(packageName)) {
            handleBrowserUrlEvent(packageName)
        }
    }

    @SuppressLint("WakelockTimeout")
    private fun closeActiveAppSession(
        endTime: Long,
        acquireFlushWakeLock: Boolean = false
    ) {
        activeAppSyncJob?.cancel()
        val prevPackage = activePackageName ?: return
        val startTime = activeSessionStartTime
        val appName = activeAppName ?: UsageStatsHelper.getAppName(applicationContext, prevPackage)
        val sessionDocId = activeSessionDocId ?: "session_${startTime}_${prevPackage.replace('.', '_')}"

        activePackageName = null
        activeSessionStartTime = 0L
        activeAppName = null
        activeSessionDocId = null

        if (startTime <= 0L) return
        if (!ensureUnlockedDependencies()) return

        val duration = endTime - startTime
        val wakeLock = if (acquireFlushWakeLock) {
            try {
                val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager
                pm?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "$TAG:SessionFlush")?.apply {
                    setReferenceCounted(false)
                    acquire(SCREEN_OFF_WAKELOCK_TIMEOUT_MS)
                }
            } catch (_: Exception) {
                null
            }
        } else {
            null
        }

        serviceScope.launch {
            try {
                if (duration >= MIN_SESSION_DURATION_MILLIS) {
                    syncManager?.completeAppSession(
                        sessionId = sessionDocId,
                        endTimestamp = endTime,
                        durationMillis = duration
                    )
                    repository?.recordAppSession(
                        packageName = prevPackage,
                        appName = appName,
                        startTimestamp = startTime,
                        endTimestamp = endTime,
                        durationMillis = duration
                    )
                    Log.d(TAG, "Completed app session for $appName ($sessionDocId): duration=${duration}ms")
                } else {
                    syncManager?.completeAppSession(
                        sessionId = sessionDocId,
                        endTimestamp = endTime,
                        durationMillis = duration
                    )
                    Log.d(TAG, "Ignored sub-second transient app switch for $prevPackage (${duration}ms)")
                }
            } catch (e: Exception) {
                Log.e(TAG, "Failed to complete app session in Firestore or database", e)
            } finally {
                try {
                    if (wakeLock?.isHeld == true) {
                        wakeLock.release()
                    }
                } catch (_: Exception) {
                }
            }
        }
    }

    private fun handleBrowserUrlEvent(packageName: String) {
        val rootNode = try {
            rootInActiveWindow
        } catch (_: Exception) {
            null
        } ?: return

        try {
            val extractedUrl = locateUrlFromNode(rootNode, packageName)
            if (extractedUrl != null && UrlExtractor.isValidWebUrl(extractedUrl)) {
                handleCapturedUrl(extractedUrl, packageName)
            }
        } catch (e: Exception) {
            Log.w(TAG, "Error extracting URL from node hierarchy: ${e.message}")
        } finally {
            safeRecycle(rootNode)
        }
    }

    private fun isSupportedBrowser(packageName: String): Boolean {
        if (SUPPORTED_BROWSER_PACKAGES.contains(packageName)) return true
        val lower = packageName.lowercase()
        return lower.endsWith(".browser") || lower.contains("browser") || lower.contains("chrome")
    }

    private fun locateUrlFromNode(rootNode: AccessibilityNodeInfo, packageName: String): String? {
        for (viewId in COMMON_URL_VIEW_IDS) {
            val fullId = "$packageName:id/$viewId"
            val nodes = try {
                rootNode.findAccessibilityNodeInfosByViewId(fullId)
            } catch (_: Exception) {
                null
            }
            if (!nodes.isNullOrEmpty()) {
                var matched: String? = null
                for (node in nodes) {
                    val text = try {
                        node.text?.toString()?.trim()
                    } catch (_: Exception) {
                        null
                    }
                    safeRecycle(node)
                    if (matched == null && !text.isNullOrBlank() && UrlExtractor.isValidWebUrl(text)) {
                        matched = text
                    }
                }
                if (matched != null) return matched
            }
        }
        val visitedCount = intArrayOf(0)
        return traverseForUrl(rootNode, depth = 0, visitedCount = visitedCount)
    }

    private fun traverseForUrl(
        node: AccessibilityNodeInfo,
        depth: Int,
        visitedCount: IntArray
    ): String? {
        if (depth > MAX_TRAVERSAL_DEPTH || visitedCount[0] >= MAX_TRAVERSED_NODES) {
            return null
        }
        visitedCount[0]++

        val viewId = try {
            node.viewIdResourceName?.lowercase() ?: ""
        } catch (_: Exception) {
            ""
        }
        val text = try {
            node.text?.toString()?.trim()
        } catch (_: Exception) {
            null
        }

        val isAddressBarId = COMMON_URL_VIEW_IDS.any { viewId.contains(it) }
        if (isAddressBarId && !text.isNullOrBlank() && UrlExtractor.isValidWebUrl(text)) {
            return text
        }

        val childCount = try {
            node.childCount
        } catch (_: Exception) {
            0
        }
        for (i in 0 until childCount) {
            if (visitedCount[0] >= MAX_TRAVERSED_NODES) break
            val child = try {
                node.getChild(i)
            } catch (_: Exception) {
                null
            } ?: continue
            val foundUrl = traverseForUrl(child, depth + 1, visitedCount)
            safeRecycle(child)
            if (foundUrl != null) {
                return foundUrl
            }
        }
        return null
    }

    @Suppress("DEPRECATION")
    private fun safeRecycle(node: AccessibilityNodeInfo?) {
        if (node == null) return
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            try {
                node.recycle()
            } catch (_: Exception) {
            }
        }
    }

    private fun handleCapturedUrl(url: String, packageName: String) {
        val normalized = UrlExtractor.normalizeUrl(url)
        if (normalized.isBlank()) return

        val baseDomain = UrlExtractor.extractBaseDomain(url)
        if (baseDomain.isBlank()) return

        if (normalized == lastRecordedNormalizedUrl) {
            _lastCapturedUrl.value = url
            _lastCapturedDomain.value = baseDomain
            return
        }

        lastRecordedNormalizedUrl = normalized
        lastRecordedRawUrl = url

        _lastCapturedUrl.value = url
        _lastCapturedDomain.value = baseDomain

        if (!ensureUnlockedDependencies()) return

        val currentTime = System.currentTimeMillis()
        serviceScope.launch {
            try {
                repository?.recordWebVisit(
                    url = url,
                    baseDomain = baseDomain,
                    browserPackage = packageName,
                    timestamp = currentTime
                )
                Log.d(TAG, "Recorded web visit: $baseDomain ($url)")
            } catch (e: Exception) {
                Log.e(TAG, "Failed to insert web visit to database", e)
            }
        }
    }

    override fun onInterrupt() {
        Log.w(TAG, "PersonaAccessibilityService interrupted")
        AccessibilityHealthHelper.recordDisconnected(applicationContext, "interrupted")
    }

    override fun onUnbind(intent: Intent?): Boolean {
        _isServiceConnected.value = false
        AccessibilityHealthHelper.recordDisconnected(applicationContext, "unbound")
        closeActiveAppSession(System.currentTimeMillis(), acquireFlushWakeLock = true)
        unregisterSystemStateReceiver()
        _currentForegroundApp.value = "Service Disconnected"
        _currentForegroundPackage.value = null
        _currentSessionStartTime.value = 0L

        val enabledInSettings = AccessibilityHealthHelper.isAccessibilityEnabledInSettings(applicationContext)
        val state = AccessibilityHealthHelper.resolveServiceState(enabledInSettings, false)
        AccessibilityHealthHelper.postHealthAlertIfNeeded(applicationContext, state)
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        super.onDestroy()
        if (_isServiceConnected.value) {
            AccessibilityHealthHelper.recordDisconnected(applicationContext, "destroyed")
        }
        _isServiceConnected.value = false
        closeActiveAppSession(System.currentTimeMillis(), acquireFlushWakeLock = true)
        unregisterSystemStateReceiver()
        serviceJob.cancel()
        Log.i(TAG, "PersonaAccessibilityService destroyed")
    }
}

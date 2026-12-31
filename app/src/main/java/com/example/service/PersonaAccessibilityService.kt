package com.example.service

import android.accessibilityservice.AccessibilityService
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.inputmethod.InputMethodManager
import com.example.data.local.AppSessionEntity
import com.example.data.local.PersonaDatabase
import com.example.data.local.WebVisitEntity
import com.example.data.repository.PersonaRepository
import com.example.sync.FirestoreSyncManager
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
    private lateinit var database: PersonaDatabase
    private lateinit var repository: PersonaRepository
    private lateinit var syncManager: FirestoreSyncManager
    private var activeAppSyncJob: Job? = null

    // Web Tracking State (deduplicated by normalized URL to prevent re-recording during scroll/interaction)
    private var lastRecordedNormalizedUrl: String? = null
    private var lastRecordedRawUrl: String? = null
    private var lastUrlCheckTimestamp: Long = 0L

    // App Session Tracking State (open and close time of each app session)
    private var activePackageName: String? = null
    private var activeSessionStartTime: Long = 0L
    private var activeAppName: String? = null
    private var activeSessionDocId: String? = null

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                Intent.ACTION_SCREEN_OFF -> {
                    Log.d(TAG, "Screen turned off. Finalizing active app session.")
                    closeActiveAppSession(System.currentTimeMillis())
                    _currentForegroundApp.value = "Screen Off"
                    _currentForegroundPackage.value = null
                    _currentSessionStartTime.value = 0L
                }
            }
        }
    }

    companion object {
        private const val TAG = "PersonaAccessibility"
        private const val MIN_SESSION_DURATION_MILLIS = 1000L
        private const val CONTENT_CHANGE_URL_THROTTLE_MILLIS = 1500L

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

    override fun onServiceConnected() {
        super.onServiceConnected()
        database = PersonaDatabase.getInstance(applicationContext)
        repository = PersonaRepository.getInstance(applicationContext)
        syncManager = FirestoreSyncManager(applicationContext, database)
        _isServiceConnected.value = true

        val filter = IntentFilter(Intent.ACTION_SCREEN_OFF)
        registerReceiver(screenReceiver, filter)

        Log.i(TAG, "PersonaAccessibilityService connected successfully")
    }

    private fun startActiveSessionInFirestore(
        sessionId: String,
        packageName: String,
        appName: String,
        startTime: Long
    ) {
        activeAppSyncJob?.cancel()
        activeAppSyncJob = serviceScope.launch {
            try {
                // Short debounce (400ms) for newly opened active apps so transient activity switches settle
                delay(400)
                if (::syncManager.isInitialized) {
                    syncManager.startActiveAppSession(
                        sessionId = sessionId,
                        packageName = packageName,
                        appName = appName,
                        startTimestamp = startTime
                    )
                }
            } catch (e: Exception) {
                Log.e(TAG, "Failed to start active app session in Firestore for $sessionId", e)
            }
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return

        val packageName = event.packageName?.toString() ?: return

        when (event.eventType) {
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED -> {
                handleWindowStateChanged(packageName, event)
            }
            AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED -> {
                // Rate limit reading accessibility node hierarchy during page scrolling or layout changes
                val currentTime = System.currentTimeMillis()
                if (currentTime - lastUrlCheckTimestamp >= CONTENT_CHANGE_URL_THROTTLE_MILLIS && isSupportedBrowser(packageName)) {
                    lastUrlCheckTimestamp = currentTime
                    handleBrowserUrlEvent(packageName)
                }
            }
        }
    }

    private fun isKeyboardPackage(packageName: String): Boolean {
        val lower = packageName.lowercase()
        if (lower.contains("inputmethod") || lower.contains("keyboard") || lower.contains(".ime") ||
            lower.contains("honeyboard") || lower.contains("swiftkey") || lower.contains("sogou")
        ) {
            return true
        }
        return try {
            val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
            imm?.enabledInputMethodList?.any { it.packageName == packageName } == true
        } catch (_: Exception) {
            false
        }
    }

    private fun isLauncherPackage(packageName: String): Boolean {
        if (KNOWN_LAUNCHERS.contains(packageName)) return true
        return try {
            val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
            val resolveInfo = packageManager.resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY)
            resolveInfo?.activityInfo?.packageName == packageName
        } catch (_: Exception) {
            false
        }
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
            val closedApp = activeAppName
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
        // Do NOT close or add duplicate sessions! User is simply scrolling or interacting inside the app.
        if (packageName == activePackageName) {
            if (isSupportedBrowser(packageName)) {
                handleBrowserUrlEvent(packageName)
            }
            return
        }

        // 5. Switching to a DIFFERENT application:
        // Finalize the previous app session and calculate exact usage time based on open and closed timestamps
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

    private fun closeActiveAppSession(endTime: Long) {
        activeAppSyncJob?.cancel()
        val prevPackage = activePackageName ?: return
        val startTime = activeSessionStartTime
        val appName = activeAppName ?: UsageStatsHelper.getAppName(applicationContext, prevPackage)
        val sessionDocId = activeSessionDocId ?: "session_${startTime}_${prevPackage.replace('.', '_')}"

        if (startTime > 0L) {
            val duration = endTime - startTime
            // Calculate usage time strictly from open and closed times.
            // Exclude microsecond/sub-second noise (under 1000ms).
            if (duration >= MIN_SESSION_DURATION_MILLIS) {
                serviceScope.launch {
                    try {
                        // 1. Finalize the active session document in Firestore app_sessions subcollection
                        if (::syncManager.isInitialized) {
                            syncManager.completeAppSession(
                                sessionId = sessionDocId,
                                endTimestamp = endTime,
                                durationMillis = duration
                            )
                        }
                        // 2. Persist locally to Room database
                        repository.recordAppSession(
                            packageName = prevPackage,
                            appName = appName,
                            startTimestamp = startTime,
                            endTimestamp = endTime,
                            durationMillis = duration
                        )
                        Log.d(TAG, "Completed app session for $appName ($sessionDocId): open=$startTime, close=$endTime, duration=${duration}ms")
                    } catch (e: Exception) {
                        Log.e(TAG, "Failed to complete app session in Firestore or database", e)
                    }
                }
            } else {
                // If duration < 1000ms, complete the active doc so it doesn't linger as isActive = true
                serviceScope.launch {
                    try {
                        if (::syncManager.isInitialized) {
                            syncManager.completeAppSession(
                                sessionId = sessionDocId,
                                endTimestamp = endTime,
                                durationMillis = duration
                            )
                        }
                    } catch (_: Exception) {}
                }
                Log.d(TAG, "Ignored sub-second transient app switch for $prevPackage (${duration}ms)")
            }
        }

        activePackageName = null
        activeSessionStartTime = 0L
        activeAppName = null
        activeSessionDocId = null
    }

    private fun handleBrowserUrlEvent(packageName: String) {
        val rootNode = rootInActiveWindow ?: return
        try {
            val extractedUrl = locateUrlFromNode(rootNode, packageName)
            if (extractedUrl != null && UrlExtractor.isValidWebUrl(extractedUrl)) {
                handleCapturedUrl(extractedUrl, packageName)
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error extracting URL from node hierarchy", e)
        } finally {
            rootNode.recycle()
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
            val nodes = rootNode.findAccessibilityNodeInfosByViewId(fullId)
            if (!nodes.isNullOrEmpty()) {
                for (node in nodes) {
                    val text = node.text?.toString()?.trim()
                    node.recycle()
                    if (!text.isNullOrBlank() && UrlExtractor.isValidWebUrl(text)) {
                        return text
                    }
                }
            }
        }
        return traverseForUrl(rootNode)
    }

    private fun traverseForUrl(node: AccessibilityNodeInfo): String? {
        val viewId = node.viewIdResourceName?.lowercase() ?: ""
        val text = node.text?.toString()?.trim()

        val isAddressBarId = COMMON_URL_VIEW_IDS.any { viewId.contains(it) }
        if (isAddressBarId && !text.isNullOrBlank() && UrlExtractor.isValidWebUrl(text)) {
            return text
        }

        val childCount = node.childCount
        for (i in 0 until childCount) {
            val child = node.getChild(i) ?: continue
            val foundUrl = traverseForUrl(child)
            child.recycle()
            if (foundUrl != null) {
                return foundUrl
            }
        }
        return null
    }

    private fun handleCapturedUrl(url: String, packageName: String) {
        val normalized = UrlExtractor.normalizeUrl(url)
        if (normalized.isBlank()) return

        val baseDomain = UrlExtractor.extractBaseDomain(url)
        if (baseDomain.isBlank()) return

        // If normalized URL matches the last recorded URL, the user is scrolling or reading the same page.
        // Update live status for UI telemetry, but NEVER create a duplicate entry in database!
        if (normalized == lastRecordedNormalizedUrl) {
            _lastCapturedUrl.value = url
            _lastCapturedDomain.value = baseDomain
            return
        }

        // Distinct new URL navigation detected
        lastRecordedNormalizedUrl = normalized
        lastRecordedRawUrl = url

        _lastCapturedUrl.value = url
        _lastCapturedDomain.value = baseDomain

        val currentTime = System.currentTimeMillis()
        serviceScope.launch {
            try {
                repository.recordWebVisit(
                    url = url,
                    baseDomain = baseDomain,
                    browserPackage = packageName,
                    timestamp = currentTime
                )
                Log.d(TAG, "Recorded web visit to new page via repository: $baseDomain ($url)")
            } catch (e: Exception) {
                Log.e(TAG, "Failed to insert web visit to database", e)
            }
        }
    }

    override fun onInterrupt() {
        Log.w(TAG, "PersonaAccessibilityService interrupted")
    }

    override fun onUnbind(intent: Intent?): Boolean {
        _isServiceConnected.value = false
        closeActiveAppSession(System.currentTimeMillis())
        _currentForegroundApp.value = "Service Disconnected"
        _currentForegroundPackage.value = null
        _currentSessionStartTime.value = 0L
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        super.onDestroy()
        _isServiceConnected.value = false
        closeActiveAppSession(System.currentTimeMillis())
        try {
            unregisterReceiver(screenReceiver)
        } catch (_: Exception) {}
        serviceJob.cancel()
        Log.i(TAG, "PersonaAccessibilityService destroyed")
    }
}

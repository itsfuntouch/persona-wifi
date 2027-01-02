package com.example.service

import android.Manifest
import android.accessibilityservice.AccessibilityServiceInfo
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.text.TextUtils
import android.util.Log
import android.view.accessibility.AccessibilityManager
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.os.UserManagerCompat
import com.example.MainActivity
import com.example.R

enum class AccessibilityServiceState(val label: String) {
    ACTIVE("Active"),
    ENABLED_UNBOUND("Stuck / Unbound"),
    DISABLED("Off")
}

data class AccessibilityHealthSnapshot(
    val state: AccessibilityServiceState = AccessibilityServiceState.DISABLED,
    val isEnabledInSettings: Boolean = false,
    val isBoundToSystem: Boolean = false,
    val isBatteryUnrestricted: Boolean = false,
    val isGuardServiceEnabled: Boolean = true,
    val isGuardServiceRunning: Boolean = false,
    val isHealthAlertsEnabled: Boolean = true,
    val lastConnectedTimestamp: Long = 0L,
    val lastDisconnectedTimestamp: Long = 0L,
    val lastDisconnectReason: String? = null,
    val lastHeartbeatTimestamp: Long = 0L,
    val disconnectCount: Int = 0
)

/**
 * Device-protected-storage-safe health monitor and recovery helper for PersonaAccessibilityService.
 * Uses direct-boot safe prefs so boot/screen-off receivers can read and record state without
 * touching credential-encrypted storage before user unlock.
 */
object AccessibilityHealthHelper {
    private const val TAG = "AccessibilityHealth"
    private const val PREFS_NAME = "accessibility_health_prefs"

    private const val KEY_GUARD_ENABLED = "guard_service_enabled"
    private const val KEY_ALERTS_ENABLED = "health_alerts_enabled"
    private const val KEY_LAST_CONNECTED = "last_connected_ts"
    private const val KEY_LAST_DISCONNECTED = "last_disconnected_ts"
    private const val KEY_LAST_DISCONNECT_REASON = "last_disconnect_reason"
    private const val KEY_LAST_HEARTBEAT = "last_heartbeat_ts"
    private const val KEY_DISCONNECT_COUNT = "disconnect_count"
    private const val KEY_LAST_ALERT_TS = "last_alert_ts"

    const val HEALTH_CHANNEL_ID = "service_health_alerts"
    const val HEALTH_NOTIFICATION_ID = 4102
    private const val ALERT_COOLDOWN_MS = 30 * 60 * 1000L // 30 minutes

    // Android Settings fragment highlight keys (supported on AOSP, Pixel, Samsung, etc.)
    private const val EXTRA_FRAGMENT_ARG_KEY = ":settings:fragment_args_key"
    private const val EXTRA_SHOW_FRAGMENT_ARGUMENTS = ":settings:show_fragment_args"

    private fun getDeviceSafePrefs(context: Context): SharedPreferences {
        val storageContext = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N && !context.isDeviceProtectedStorage) {
            context.createDeviceProtectedStorageContext()
        } else {
            context
        }
        return storageContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    }

    fun isUserUnlocked(context: Context): Boolean {
        return try {
            UserManagerCompat.isUserUnlocked(context)
        } catch (_: Exception) {
            true
        }
    }

    fun getServiceComponentName(context: Context): ComponentName {
        return ComponentName(context.packageName, PersonaAccessibilityService::class.java.name)
    }

    /**
     * Checks whether PersonaAccessibilityService is enabled in system settings.
     * Uses ComponentName parsing so both short form (pkg/.service.Cls) and full form match reliably,
     * and also cross-checks AccessibilityManager.
     */
    fun isAccessibilityEnabledInSettings(context: Context): Boolean {
        val expected = getServiceComponentName(context)

        // 1. Authoritative check via Settings.Secure with proper ComponentName normalization
        val enabledBySecureSettings = try {
            val enabledServices = Settings.Secure.getString(
                context.contentResolver,
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
            )
            matchesEnabledServicesString(enabledServices, expected)
        } catch (e: Exception) {
            Log.w(TAG, "Failed to read ENABLED_ACCESSIBILITY_SERVICES: ${e.message}")
            false
        }
        if (enabledBySecureSettings) return true

        // 2. Fallback check via AccessibilityManager enabled list
        return try {
            val am = context.getSystemService(Context.ACCESSIBILITY_SERVICE) as? AccessibilityManager
                ?: return false
            val enabledList = am.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK)
            enabledList.any { info ->
                val svcInfo = info.resolveInfo?.serviceInfo ?: return@any false
                svcInfo.packageName == expected.packageName && svcInfo.name == expected.className
            }
        } catch (e: Exception) {
            Log.w(TAG, "Failed to query AccessibilityManager: ${e.message}")
            false
        }
    }

    /**
     * Pure helper for parsing ENABLED_ACCESSIBILITY_SERVICES colon-delimited strings.
     */
    internal fun matchesEnabledServicesString(
        enabledServices: String?,
        expected: ComponentName
    ): Boolean {
        if (enabledServices.isNullOrBlank()) return false
        val splitter = TextUtils.SimpleStringSplitter(':')
        splitter.setString(enabledServices)
        while (splitter.hasNext()) {
            val entry = splitter.next().trim()
            if (entry.isEmpty()) continue
            val parsed = ComponentName.unflattenFromString(entry)
            if (parsed != null &&
                parsed.packageName == expected.packageName &&
                parsed.className == expected.className
            ) {
                return true
            }
            if (entry.equals(expected.flattenToString(), ignoreCase = true) ||
                entry.equals(expected.flattenToShortString(), ignoreCase = true)
            ) {
                return true
            }
        }
        return false
    }

    fun isBatteryOptimizationIgnored(context: Context): Boolean {
        return try {
            val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return false
            pm.isIgnoringBatteryOptimizations(context.packageName)
        } catch (_: Exception) {
            false
        }
    }

    fun resolveServiceState(
        isEnabledInSettings: Boolean,
        isBoundToSystem: Boolean
    ): AccessibilityServiceState {
        return when {
            isBoundToSystem -> AccessibilityServiceState.ACTIVE
            isEnabledInSettings -> AccessibilityServiceState.ENABLED_UNBOUND
            else -> AccessibilityServiceState.DISABLED
        }
    }

    fun getHealthSnapshot(context: Context): AccessibilityHealthSnapshot {
        val prefs = getDeviceSafePrefs(context)
        val enabledInSettings = isAccessibilityEnabledInSettings(context)
        val bound = PersonaAccessibilityService.isServiceConnected.value
        val state = resolveServiceState(enabledInSettings, bound)
        return AccessibilityHealthSnapshot(
            state = state,
            isEnabledInSettings = enabledInSettings,
            isBoundToSystem = bound,
            isBatteryUnrestricted = isBatteryOptimizationIgnored(context),
            isGuardServiceEnabled = prefs.getBoolean(KEY_GUARD_ENABLED, true),
            isGuardServiceRunning = ServiceGuardService.isRunning.value,
            isHealthAlertsEnabled = prefs.getBoolean(KEY_ALERTS_ENABLED, true),
            lastConnectedTimestamp = prefs.getLong(KEY_LAST_CONNECTED, 0L),
            lastDisconnectedTimestamp = prefs.getLong(KEY_LAST_DISCONNECTED, 0L),
            lastDisconnectReason = prefs.getString(KEY_LAST_DISCONNECT_REASON, null),
            lastHeartbeatTimestamp = prefs.getLong(KEY_LAST_HEARTBEAT, 0L),
            disconnectCount = prefs.getInt(KEY_DISCONNECT_COUNT, 0)
        )
    }

    fun isGuardServiceEnabled(context: Context): Boolean {
        return getDeviceSafePrefs(context).getBoolean(KEY_GUARD_ENABLED, true)
    }

    fun setGuardServiceEnabled(context: Context, enabled: Boolean) {
        getDeviceSafePrefs(context).edit().putBoolean(KEY_GUARD_ENABLED, enabled).apply()
    }

    fun isHealthAlertsEnabled(context: Context): Boolean {
        return getDeviceSafePrefs(context).getBoolean(KEY_ALERTS_ENABLED, true)
    }

    fun setHealthAlertsEnabled(context: Context, enabled: Boolean) {
        getDeviceSafePrefs(context).edit().putBoolean(KEY_ALERTS_ENABLED, enabled).apply()
        if (!enabled) {
            cancelHealthAlertNotification(context)
        }
    }

    fun recordConnected(context: Context, timestamp: Long = System.currentTimeMillis()) {
        getDeviceSafePrefs(context).edit()
            .putLong(KEY_LAST_CONNECTED, timestamp)
            .putLong(KEY_LAST_HEARTBEAT, timestamp)
            .apply()
        cancelHealthAlertNotification(context)
    }

    fun recordHeartbeat(context: Context, timestamp: Long = System.currentTimeMillis()) {
        getDeviceSafePrefs(context).edit()
            .putLong(KEY_LAST_HEARTBEAT, timestamp)
            .apply()
    }

    fun recordDisconnected(
        context: Context,
        reason: String,
        timestamp: Long = System.currentTimeMillis()
    ) {
        val prefs = getDeviceSafePrefs(context)
        val count = prefs.getInt(KEY_DISCONNECT_COUNT, 0) + 1
        prefs.edit()
            .putLong(KEY_LAST_DISCONNECTED, timestamp)
            .putString(KEY_LAST_DISCONNECT_REASON, reason)
            .putInt(KEY_DISCONNECT_COUNT, count)
            .apply()
    }

    fun clearDisconnectHistory(context: Context) {
        getDeviceSafePrefs(context).edit()
            .remove(KEY_LAST_DISCONNECT_REASON)
            .putInt(KEY_DISCONNECT_COUNT, 0)
            .apply()
    }

    fun formatDisconnectReason(reason: String?): String {
        return when (reason) {
            "unbound" -> "System unbound the service"
            "destroyed" -> "Process stopped by system"
            "interrupted" -> "Interrupted by system"
            "watchdog_disabled" -> "Disabled in Accessibility settings"
            "watchdog_unbound" -> "Enabled but killed/unbound by OS"
            "boot_recovery" -> "Waiting to reconnect after restart"
            null, "" -> "None recorded"
            else -> reason
        }
    }

    /**
     * Registers a ContentObserver that fires whenever ENABLED_ACCESSIBILITY_SERVICES changes.
     */
    fun registerSettingsObserver(
        context: Context,
        onChanged: () -> Unit
    ): ContentObserver? {
        return try {
            val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
                override fun onChange(selfChange: Boolean) {
                    onChanged()
                }
            }
            val uri = Settings.Secure.getUriFor(Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
            context.contentResolver.registerContentObserver(uri, false, observer)
            observer
        } catch (e: Exception) {
            Log.w(TAG, "Unable to register accessibility settings observer: ${e.message}")
            null
        }
    }

    fun unregisterSettingsObserver(context: Context, observer: ContentObserver?) {
        if (observer == null) return
        try {
            context.contentResolver.unregisterContentObserver(observer)
        } catch (_: Exception) {
        }
    }

    /**
     * Opens Accessibility Settings and highlights PersonaAccessibilityService when the OS supports it.
     */
    fun buildAccessibilitySettingsIntent(context: Context): Intent {
        val component = getServiceComponentName(context).flattenToString()
        val args = Bundle().apply {
            putString(EXTRA_FRAGMENT_ARG_KEY, component)
        }
        return Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            putExtra(EXTRA_FRAGMENT_ARG_KEY, component)
            putExtra(EXTRA_SHOW_FRAGMENT_ARGUMENTS, args)
        }
    }

    fun openAccessibilitySettings(context: Context) {
        val candidates = listOf(
            buildAccessibilitySettingsIntent(context),
            Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            },
            Intent(Settings.ACTION_SETTINGS).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        )
        for (intent in candidates) {
            try {
                context.startActivity(intent)
                return
            } catch (_: Exception) {
                // Try next fallback
            }
        }
    }

    /**
     * Opens the app's "Pause app activity if unused" / permissions auto-revoke settings screen.
     */
    fun openUnusedAppSettings(context: Context) {
        val candidates = buildList {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                add(
                    Intent(Intent.ACTION_AUTO_REVOKE_PERMISSIONS).apply {
                        data = Uri.fromParts("package", context.packageName, null)
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                )
            }
            add(
                Intent(
                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.fromParts("package", context.packageName, null)
                ).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
            )
        }
        for (intent in candidates) {
            try {
                context.startActivity(intent)
                return
            } catch (_: Exception) {
            }
        }
    }

    fun ensureHealthNotificationChannel(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
                ?: return
            if (nm.getNotificationChannel(HEALTH_CHANNEL_ID) == null) {
                val channel = NotificationChannel(
                    HEALTH_CHANNEL_ID,
                    context.getString(R.string.health_alert_channel_name),
                    NotificationManager.IMPORTANCE_HIGH
                ).apply {
                    description = context.getString(R.string.health_alert_channel_desc)
                    enableVibration(false)
                }
                nm.createNotificationChannel(channel)
            }
        }
    }

    /**
     * Posts a single recovery notification if Accessibility became disabled or stuck/unbound.
     * Respects user alert preference, runtime notification permission, and cooldown throttling.
     */
    fun postHealthAlertIfNeeded(
        context: Context,
        state: AccessibilityServiceState,
        force: Boolean = false
    ) {
        if (state == AccessibilityServiceState.ACTIVE) {
            cancelHealthAlertNotification(context)
            return
        }
        if (!isHealthAlertsEnabled(context)) return

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            return
        }

        val prefs = getDeviceSafePrefs(context)
        val now = System.currentTimeMillis()
        val lastAlertTs = prefs.getLong(KEY_LAST_ALERT_TS, 0L)
        if (!force && now - lastAlertTs < ALERT_COOLDOWN_MS) {
            return
        }

        try {
            ensureHealthNotificationChannel(context)

            val settingsIntent = buildAccessibilitySettingsIntent(context)
            val settingsPendingIntent = PendingIntent.getActivity(
                context,
                HEALTH_NOTIFICATION_ID,
                settingsIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            val openAppIntent = Intent(context, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            }
            val openAppPendingIntent = PendingIntent.getActivity(
                context,
                HEALTH_NOTIFICATION_ID + 1,
                openAppIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            val (title, body) = if (state == AccessibilityServiceState.ENABLED_UNBOUND) {
                context.getString(R.string.health_alert_unbound_title) to
                    context.getString(R.string.health_alert_unbound_body)
            } else {
                context.getString(R.string.health_alert_disabled_title) to
                    context.getString(R.string.health_alert_disabled_body)
            }

            val notification = NotificationCompat.Builder(context, HEALTH_CHANNEL_ID)
                .setSmallIcon(R.mipmap.ic_launcher)
                .setContentTitle(title)
                .setContentText(body)
                .setStyle(NotificationCompat.BigTextStyle().bigText(body))
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setAutoCancel(true)
                .setOnlyAlertOnce(true)
                .setContentIntent(settingsPendingIntent)
                .addAction(
                    0,
                    context.getString(R.string.health_alert_action_fix),
                    settingsPendingIntent
                )
                .addAction(
                    0,
                    context.getString(R.string.health_alert_action_open_app),
                    openAppPendingIntent
                )
                .build()

            NotificationManagerCompat.from(context).notify(HEALTH_NOTIFICATION_ID, notification)
            prefs.edit().putLong(KEY_LAST_ALERT_TS, now).apply()
        } catch (e: Exception) {
            Log.w(TAG, "Failed to post accessibility health alert: ${e.message}")
        }
    }

    fun cancelHealthAlertNotification(context: Context) {
        try {
            NotificationManagerCompat.from(context).cancel(HEALTH_NOTIFICATION_ID)
        } catch (_: Exception) {
        }
    }
}

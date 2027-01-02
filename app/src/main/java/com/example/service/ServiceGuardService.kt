package com.example.service

import android.app.ForegroundServiceStartNotAllowedException
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.database.ContentObserver
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.R
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Lightweight persistent foreground service that keeps the process alive across screen-off
 * Doze transitions and Recents swipes so PersonaAccessibilityService is less likely to be
 * killed by Android's Low Memory Killer or OEM battery managers.
 */
class ServiceGuardService : Service() {

    private var settingsObserver: ContentObserver? = null

    companion object {
        private const val TAG = "ServiceGuardService"
        const val CHANNEL_ID = "service_guard_channel"
        const val NOTIFICATION_ID = 4101

        private const val ACTION_START = "com.example.action.GUARD_START"
        private const val ACTION_STOP = "com.example.action.GUARD_STOP"
        private const val ACTION_REFRESH = "com.example.action.GUARD_REFRESH"

        private val _isRunning = MutableStateFlow(false)
        val isRunning: StateFlow<Boolean> = _isRunning.asStateFlow()

        fun startIfAllowed(context: Context): Boolean {
            if (!AccessibilityHealthHelper.isGuardServiceEnabled(context)) return false
            if (!AccessibilityHealthHelper.isUserUnlocked(context)) return false

            val intent = Intent(context, ServiceGuardService::class.java).apply {
                action = ACTION_START
            }
            return try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    ContextCompat.startForegroundService(context, intent)
                } else {
                    context.startService(intent)
                }
                true
            } catch (e: Exception) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                    e is ForegroundServiceStartNotAllowedException
                ) {
                    Log.w(TAG, "Foreground start deferred by OS background restriction: ${e.message}")
                } else {
                    Log.w(TAG, "Unable to start ServiceGuardService: ${e.message}")
                }
                false
            }
        }

        fun refreshNotification(context: Context) {
            if (!_isRunning.value) return
            try {
                val intent = Intent(context, ServiceGuardService::class.java).apply {
                    action = ACTION_REFRESH
                }
                context.startService(intent)
            } catch (_: Exception) {
            }
        }

        fun stop(context: Context) {
            try {
                val intent = Intent(context, ServiceGuardService::class.java).apply {
                    action = ACTION_STOP
                }
                context.stopService(intent)
            } catch (_: Exception) {
            }
            _isRunning.value = false
        }
    }

    override fun onCreate() {
        super.onCreate()
        ensureChannel()
        settingsObserver = AccessibilityHealthHelper.registerSettingsObserver(this) {
            updateForegroundNotification()
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP || !AccessibilityHealthHelper.isGuardServiceEnabled(this)) {
            stopForegroundSafely()
            stopSelf()
            return START_NOT_STICKY
        }

        try {
            val notification = buildGuardNotification()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                startForeground(
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
                )
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
            _isRunning.value = true
            AccessibilityWatchdogWorker.schedule(applicationContext)
        } catch (e: Exception) {
            Log.w(TAG, "startForeground failed cleanly: ${e.message}")
            _isRunning.value = false
            stopSelf()
            return START_NOT_STICKY
        }

        if (intent?.action == ACTION_REFRESH) {
            updateForegroundNotification()
        }

        return START_STICKY
    }

    private fun updateForegroundNotification() {
        try {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            nm.notify(NOTIFICATION_ID, buildGuardNotification())
        } catch (_: Exception) {
        }
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            if (nm.getNotificationChannel(CHANNEL_ID) == null) {
                val channel = NotificationChannel(
                    CHANNEL_ID,
                    getString(R.string.guard_channel_name),
                    NotificationManager.IMPORTANCE_MIN
                ).apply {
                    description = getString(R.string.guard_channel_desc)
                    setShowBadge(false)
                    enableVibration(false)
                    enableLights(false)
                }
                nm.createNotificationChannel(channel)
            }
        }
    }

    private fun buildGuardNotification(): Notification {
        val enabled = AccessibilityHealthHelper.isAccessibilityEnabledInSettings(this)
        val bound = PersonaAccessibilityService.isServiceConnected.value
        val state = AccessibilityHealthHelper.resolveServiceState(enabled, bound)

        val openAppIntent = Intent(this, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        val openAppPendingIntent = PendingIntent.getActivity(
            this,
            NOTIFICATION_ID,
            openAppIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val fixIntent = AccessibilityHealthHelper.buildAccessibilitySettingsIntent(this)
        val fixPendingIntent = PendingIntent.getActivity(
            this,
            NOTIFICATION_ID + 1,
            fixIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val title = when (state) {
            AccessibilityServiceState.ACTIVE -> getString(R.string.guard_notif_title_active)
            AccessibilityServiceState.ENABLED_UNBOUND -> getString(R.string.guard_notif_title_unbound)
            AccessibilityServiceState.DISABLED -> getString(R.string.guard_notif_title_disabled)
        }

        val text = when (state) {
            AccessibilityServiceState.ACTIVE -> getString(R.string.guard_notif_body_active)
            AccessibilityServiceState.ENABLED_UNBOUND -> getString(R.string.guard_notif_body_unbound)
            AccessibilityServiceState.DISABLED -> getString(R.string.guard_notif_body_disabled)
        }

        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(title)
            .setContentText(text)
            .setOngoing(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setContentIntent(
                if (state == AccessibilityServiceState.ACTIVE) openAppPendingIntent else fixPendingIntent
            )

        if (state != AccessibilityServiceState.ACTIVE) {
            builder.addAction(
                0,
                getString(R.string.health_alert_action_fix),
                fixPendingIntent
            )
        }

        return builder.build()
    }

    private fun stopForegroundSafely() {
        try {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } catch (_: Exception) {
        }
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        super.onTaskRemoved(rootIntent)
        // Re-schedule watchdog so background persistence recovers even after user swipes from Recents
        if (AccessibilityHealthHelper.isUserUnlocked(applicationContext)) {
            AccessibilityWatchdogWorker.schedule(applicationContext)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        AccessibilityHealthHelper.unregisterSettingsObserver(this, settingsObserver)
        settingsObserver = null
        _isRunning.value = false
        super.onDestroy()
    }
}

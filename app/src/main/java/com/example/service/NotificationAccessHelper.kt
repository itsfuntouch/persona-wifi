package com.example.service

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.util.Log
import androidx.core.app.NotificationManagerCompat
import java.util.concurrent.ConcurrentHashMap

object NotificationAccessHelper {
    private const val TAG = "NotificationAccess"
    private val appNameCache = ConcurrentHashMap<String, String>()

    fun isNotificationAccessGranted(context: Context): Boolean {
        return try {
            val enabledPackages = NotificationManagerCompat.getEnabledListenerPackages(context)
            if (enabledPackages.contains(context.packageName)) return true

            val flat = Settings.Secure.getString(
                context.contentResolver,
                "enabled_notification_listeners"
            ).orEmpty()
            flat.contains(context.packageName)
        } catch (e: Exception) {
            Log.w(TAG, "Unable to query notification listener access: ${e.message}")
            false
        }
    }

    fun openNotificationAccessSettings(context: Context) {
        val component = ComponentName(context, PersonaNotificationListenerService::class.java)
        val candidates = listOf(
            Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    putExtra(
                        Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME,
                        component.flattenToString()
                    )
                }
            },
            Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).apply {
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

    fun requestRebindIfGranted(context: Context) {
        if (!isNotificationAccessGranted(context)) return
        try {
            val component = ComponentName(context, PersonaNotificationListenerService::class.java)
            NotificationListenerService.requestRebind(component)
        } catch (e: Exception) {
            Log.w(TAG, "requestRebind failed: ${e.message}")
        }
    }

    fun resolveAppName(context: Context, packageName: String): String {
        appNameCache[packageName]?.let { return it }
        val resolved = try {
            val pm = context.packageManager
            val appInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getApplicationInfo(packageName, PackageManager.ApplicationInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                pm.getApplicationInfo(packageName, 0)
            }
            pm.getApplicationLabel(appInfo).toString().trim().ifEmpty {
                NotificationAnalytics.fallbackAppName(packageName)
            }
        } catch (_: Exception) {
            NotificationAnalytics.fallbackAppName(packageName)
        }
        appNameCache[packageName] = resolved
        return resolved
    }
}

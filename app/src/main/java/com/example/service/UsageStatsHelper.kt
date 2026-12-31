package com.example.service

import android.app.AppOpsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.os.Process
import com.example.data.local.AppSessionEntity
import java.util.Calendar
import java.util.Locale

data class AppUsageSummary(
    val packageName: String,
    val appName: String,
    val totalTimeMillis: Long,
    val lastTimeUsed: Long
)

object UsageStatsHelper {

    fun hasUsageStatsPermission(context: Context): Boolean {
        val appOps = context.getSystemService(Context.APP_OPS_SERVICE) as? AppOpsManager ?: return false
        val mode = appOps.unsafeCheckOpNoThrow(
            AppOpsManager.OPSTR_GET_USAGE_STATS,
            Process.myUid(),
            context.packageName
        )
        return mode == AppOpsManager.MODE_ALLOWED
    }

    fun getAppName(context: Context, packageName: String): String {
        return try {
            val pm = context.packageManager
            val appInfo = pm.getApplicationInfo(packageName, 0)
            pm.getApplicationLabel(appInfo).toString()
        } catch (_: Exception) {
            packageName.substringAfterLast('.')
                .replaceFirstChar { if (it.isLowerCase()) it.titlecase(Locale.getDefault()) else it.toString() }
        }
    }

    private val IGNORED_USAGE_PACKAGES = setOf(
        "android",
        "com.android.systemui",
        "com.google.android.gms",
        "com.google.android.permissioncontroller",
        "com.android.permissioncontroller",
        "com.google.android.inputmethod.latin",
        "com.google.android.apps.nexuslauncher",
        "com.android.launcher3",
        "com.android.launcher"
    )

    /**
     * Extracts discrete app foreground sessions using UsageStatsManager UsageEvents.
     * Accurately calculates session usage time based on open and closed timestamps.
     * Prevents duplicate entries when interacting inside the same app.
     */
    fun querySessionsFromUsageEvents(
        context: Context,
        startTime: Long,
        endTime: Long
    ): List<AppSessionEntity> {
        if (!hasUsageStatsPermission(context)) return emptyList()

        val usageStatsManager = context.getSystemService(Context.USAGE_STATS_SERVICE) as? UsageStatsManager
            ?: return emptyList()

        val events = usageStatsManager.queryEvents(startTime, endTime)
        val event = UsageEvents.Event()

        val sessions = mutableListOf<AppSessionEntity>()
        var currentForegroundPackage: String? = null
        var currentSessionStart = 0L

        while (events.hasNextEvent()) {
            events.getNextEvent(event)
            val pkg = event.packageName ?: continue
            val eventTime = event.timeStamp

            // Skip transient system overlays, keyboards, and launcher
            if (IGNORED_USAGE_PACKAGES.contains(pkg) || pkg.contains("inputmethod") || pkg.contains("keyboard")) {
                continue
            }

            when (event.eventType) {
                UsageEvents.Event.ACTIVITY_RESUMED -> {
                    // Only finalize previous session if switching to a DIFFERENT app
                    if (currentForegroundPackage != null && currentForegroundPackage != pkg && currentSessionStart > 0L) {
                        val duration = eventTime - currentSessionStart
                        if (duration >= 1000L) {
                            sessions.add(
                                AppSessionEntity(
                                    packageName = currentForegroundPackage!!,
                                    appName = getAppName(context, currentForegroundPackage!!),
                                    startTimestamp = currentSessionStart,
                                    endTimestamp = eventTime,
                                    durationMillis = duration,
                                    isSynced = false
                                )
                            )
                        }
                        currentForegroundPackage = pkg
                        currentSessionStart = eventTime
                    } else if (currentForegroundPackage == null) {
                        currentForegroundPackage = pkg
                        currentSessionStart = eventTime
                    }
                    // If currentForegroundPackage == pkg: same app session, continue tracking seamlessly
                }
                UsageEvents.Event.ACTIVITY_STOPPED,
                UsageEvents.Event.SCREEN_NON_INTERACTIVE -> {
                    if (currentForegroundPackage == pkg && currentSessionStart > 0L) {
                        val duration = eventTime - currentSessionStart
                        if (duration >= 1000L) {
                            sessions.add(
                                AppSessionEntity(
                                    packageName = pkg,
                                    appName = getAppName(context, pkg),
                                    startTimestamp = currentSessionStart,
                                    endTimestamp = eventTime,
                                    durationMillis = duration,
                                    isSynced = false
                                )
                            )
                        }
                        currentForegroundPackage = null
                        currentSessionStart = 0L
                    }
                }
            }
        }

        // Close dangling session at endTime if still active
        if (currentForegroundPackage != null && currentSessionStart > 0L && endTime > currentSessionStart) {
            val duration = endTime - currentSessionStart
            if (duration >= 1000L) {
                sessions.add(
                    AppSessionEntity(
                        packageName = currentForegroundPackage!!,
                        appName = getAppName(context, currentForegroundPackage!!),
                        startTimestamp = currentSessionStart,
                        endTimestamp = endTime,
                        durationMillis = duration,
                        isSynced = false
                    )
                )
            }
        }

        return sessions
    }

    /**
     * Aggregates total foreground time per app for the current calendar day.
     */
    fun getTodayUsageSummary(context: Context): List<AppUsageSummary> {
        if (!hasUsageStatsPermission(context)) return emptyList()

        val usageStatsManager = context.getSystemService(Context.USAGE_STATS_SERVICE) as? UsageStatsManager
            ?: return emptyList()

        val calendar = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        val startOfDay = calendar.timeInMillis
        val now = System.currentTimeMillis()

        val stats = usageStatsManager.queryUsageStats(
            UsageStatsManager.INTERVAL_DAILY,
            startOfDay,
            now
        ) ?: return emptyList()

        val systemPackages = setOf("android", "com.android.systemui")

        return stats
            .filter { it.totalTimeInForeground > 1000L && !systemPackages.contains(it.packageName) }
            .map {
                AppUsageSummary(
                    packageName = it.packageName,
                    appName = getAppName(context, it.packageName),
                    totalTimeMillis = it.totalTimeInForeground,
                    lastTimeUsed = it.lastTimeUsed
                )
            }
            .sortedByDescending { it.totalTimeMillis }
    }
}

package com.example.service

import com.example.data.local.AppNotificationEntity
import java.security.MessageDigest
import java.util.Calendar
import java.util.Locale
import kotlin.math.max

enum class NotificationTimeWindow(val label: String) {
    TODAY("Today"),
    SEVEN_DAYS("7 Days"),
    ALL("All")
}

data class AppNotificationFrequency(
    val packageName: String,
    val appName: String,
    val countInWindow: Int,
    val totalCount: Int,
    val last24hCount: Int,
    val last7dCount: Int,
    val avgPerDay: Double,
    val shareOfTotal: Float,
    val lastTimestamp: Long,
    val latestTitle: String,
    val latestContent: String,
    val unsyncedCount: Int
)

data class NotificationSummary(
    val totalInWindow: Int,
    val totalAllTime: Int,
    val uniqueAppsInWindow: Int,
    val last24hCount: Int,
    val last7dCount: Int,
    val syncedCount: Int,
    val unsyncedCount: Int,
    val mostActiveApp: AppNotificationFrequency?,
    val hourlyCountsLast24h: List<Int>,
    val appFrequencies: List<AppNotificationFrequency>
)

object NotificationAnalytics {
    const val MILLIS_PER_HOUR = 60L * 60L * 1000L
    const val MILLIS_PER_DAY = 24L * MILLIS_PER_HOUR
    private const val DEDUPE_BUCKET_MILLIS = 5_000L

    fun startOfWindowMillis(window: NotificationTimeWindow, nowMillis: Long): Long {
        return when (window) {
            NotificationTimeWindow.TODAY -> {
                val cal = Calendar.getInstance().apply {
                    timeInMillis = nowMillis
                    set(Calendar.HOUR_OF_DAY, 0)
                    set(Calendar.MINUTE, 0)
                    set(Calendar.SECOND, 0)
                    set(Calendar.MILLISECOND, 0)
                }
                cal.timeInMillis
            }
            NotificationTimeWindow.SEVEN_DAYS -> nowMillis - (7L * MILLIS_PER_DAY)
            NotificationTimeWindow.ALL -> 0L
        }
    }

    fun buildDedupeKey(
        packageName: String,
        notificationKey: String,
        title: String,
        content: String,
        postedTimestamp: Long
    ): String {
        val bucket = postedTimestamp / DEDUPE_BUCKET_MILLIS
        val raw = "$packageName|$notificationKey|${title.trim()}|${content.trim()}|$bucket"
        return sha256Short(raw)
    }

    fun sanitizePackageDocId(packageName: String): String {
        val cleaned = packageName
            .trim()
            .lowercase(Locale.US)
            .replace(Regex("[^a-z0-9_.-]"), "_")
            .replace('.', '_')
            .trim('_')
        return cleaned.ifEmpty { "unknown_app" }
    }

    fun buildFirestoreDocId(entity: AppNotificationEntity): String {
        return "notif_${entity.postedTimestamp}_${entity.dedupeKey.take(12)}"
    }

    fun computeSummary(
        allNotifications: List<AppNotificationEntity>,
        window: NotificationTimeWindow,
        nowMillis: Long = System.currentTimeMillis()
    ): NotificationSummary {
        val windowStart = startOfWindowMillis(window, nowMillis)
        val cutoff24h = nowMillis - MILLIS_PER_DAY
        val cutoff7d = nowMillis - (7L * MILLIS_PER_DAY)

        val windowItems = if (windowStart == 0L) {
            allNotifications
        } else {
            allNotifications.filter { it.postedTimestamp >= windowStart }
        }

        val last24hTotal = allNotifications.count { it.postedTimestamp >= cutoff24h }
        val last7dTotal = allNotifications.count { it.postedTimestamp >= cutoff7d }
        val syncedCount = allNotifications.count { it.isSynced }
        val unsyncedCount = allNotifications.size - syncedCount

        // 24-hour distribution buckets (index 0 = oldest hour, index 23 = current hour)
        val hourly = IntArray(24)
        for (item in allNotifications) {
            val ageMillis = nowMillis - item.postedTimestamp
            if (ageMillis in 0 until MILLIS_PER_DAY) {
                val hoursAgo = (ageMillis / MILLIS_PER_HOUR).toInt().coerceIn(0, 23)
                val bucketIndex = 23 - hoursAgo
                hourly[bucketIndex]++
            }
        }

        val allByPkg = allNotifications.groupBy { it.packageName }
        val windowByPkg = windowItems.groupBy { it.packageName }
        val windowTotal = max(1, windowItems.size)

        val frequencies = windowByPkg.entries
            .map { (pkg, pkgWindowItems) ->
                val pkgAllItems = allByPkg[pkg].orEmpty()
                val latest = pkgWindowItems.maxByOrNull { it.postedTimestamp }
                    ?: pkgAllItems.maxByOrNull { it.postedTimestamp }
                val count24h = pkgAllItems.count { it.postedTimestamp >= cutoff24h }
                val count7d = pkgAllItems.count { it.postedTimestamp >= cutoff7d }
                val oldestTimestamp = pkgAllItems.minOfOrNull { it.postedTimestamp } ?: nowMillis
                val spanDays = when (window) {
                    NotificationTimeWindow.TODAY -> 1.0
                    NotificationTimeWindow.SEVEN_DAYS -> 7.0
                    NotificationTimeWindow.ALL -> {
                        val elapsedDays = (nowMillis - oldestTimestamp).toDouble() / MILLIS_PER_DAY.toDouble()
                        max(1.0, elapsedDays)
                    }
                }
                val avgPerDay = if (window == NotificationTimeWindow.SEVEN_DAYS) {
                    count7d / 7.0
                } else {
                    pkgWindowItems.size / spanDays
                }

                AppNotificationFrequency(
                    packageName = pkg,
                    appName = latest?.appName?.ifBlank { fallbackAppName(pkg) } ?: fallbackAppName(pkg),
                    countInWindow = pkgWindowItems.size,
                    totalCount = pkgAllItems.size,
                    last24hCount = count24h,
                    last7dCount = count7d,
                    avgPerDay = avgPerDay,
                    shareOfTotal = pkgWindowItems.size.toFloat() / windowTotal.toFloat(),
                    lastTimestamp = latest?.postedTimestamp ?: 0L,
                    latestTitle = latest?.title.orEmpty(),
                    latestContent = latest?.content.orEmpty(),
                    unsyncedCount = pkgAllItems.count { !it.isSynced }
                )
            }
            .sortedWith(
                compareByDescending<AppNotificationFrequency> { it.countInWindow }
                    .thenByDescending { it.lastTimestamp }
            )

        return NotificationSummary(
            totalInWindow = windowItems.size,
            totalAllTime = allNotifications.size,
            uniqueAppsInWindow = frequencies.size,
            last24hCount = last24hTotal,
            last7dCount = last7dTotal,
            syncedCount = syncedCount,
            unsyncedCount = unsyncedCount,
            mostActiveApp = frequencies.firstOrNull(),
            hourlyCountsLast24h = hourly.toList(),
            appFrequencies = frequencies
        )
    }

    fun computePerAppStats(
        allNotifications: List<AppNotificationEntity>,
        nowMillis: Long = System.currentTimeMillis()
    ): List<AppNotificationFrequency> {
        return computeSummary(
            allNotifications = allNotifications,
            window = NotificationTimeWindow.ALL,
            nowMillis = nowMillis
        ).appFrequencies
    }

    fun filterNotifications(
        notifications: List<AppNotificationEntity>,
        window: NotificationTimeWindow,
        selectedPackage: String?,
        searchQuery: String,
        nowMillis: Long = System.currentTimeMillis()
    ): List<AppNotificationEntity> {
        val windowStart = startOfWindowMillis(window, nowMillis)
        val trimmedQuery = searchQuery.trim().lowercase(Locale.getDefault())

        return notifications.filter { entity ->
            if (windowStart > 0L && entity.postedTimestamp < windowStart) return@filter false
            if (!selectedPackage.isNullOrBlank() && entity.packageName != selectedPackage) return@filter false
            if (trimmedQuery.isNotEmpty()) {
                val matches = entity.title.lowercase(Locale.getDefault()).contains(trimmedQuery) ||
                    entity.content.lowercase(Locale.getDefault()).contains(trimmedQuery) ||
                    entity.appName.lowercase(Locale.getDefault()).contains(trimmedQuery) ||
                    entity.subText.lowercase(Locale.getDefault()).contains(trimmedQuery) ||
                    entity.packageName.lowercase(Locale.getDefault()).contains(trimmedQuery)
                if (!matches) return@filter false
            }
            true
        }
    }

    fun formatFrequencyPerDay(avgPerDay: Double): String {
        return when {
            avgPerDay >= 10.0 -> "${avgPerDay.toInt()}/day"
            avgPerDay >= 1.0 -> "${String.format(Locale.US, "%.1f", avgPerDay)}/day"
            avgPerDay > 0.0 -> "${String.format(Locale.US, "%.1f", avgPerDay)}/day"
            else -> "0/day"
        }
    }

    fun formatRelativeTime(timestamp: Long, nowMillis: Long = System.currentTimeMillis()): String {
        if (timestamp <= 0L) return "—"
        val diff = (nowMillis - timestamp).coerceAtLeast(0L)
        val minutes = diff / 60_000L
        val hours = diff / MILLIS_PER_HOUR
        val days = diff / MILLIS_PER_DAY
        return when {
            minutes < 1L -> "Just now"
            minutes < 60L -> "${minutes}m ago"
            hours < 24L -> "${hours}h ago"
            days < 7L -> "${days}d ago"
            else -> "${days / 7L}w ago"
        }
    }

    fun fallbackAppName(packageName: String): String {
        val last = packageName.substringAfterLast('.').trim()
        if (last.isEmpty()) return packageName
        return last.replaceFirstChar { if (it.isLowerCase()) it.titlecase(Locale.getDefault()) else it.toString() }
    }

    private fun sha256Short(input: String): String {
        val bytes = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.UTF_8))
        return bytes.joinToString("") { "%02x".format(it) }.take(32)
    }
}

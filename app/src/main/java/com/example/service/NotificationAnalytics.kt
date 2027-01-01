package com.example.service

import com.example.data.local.AppNotificationEntity
import com.google.firebase.firestore.FieldValue
import java.security.MessageDigest
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.max

enum class NotificationTimeWindow(val label: String) {
    TODAY("Today"),
    SEVEN_DAYS("7 Days"),
    ALL("All")
}

data class RemovalOutcome(
    val status: String,
    val isClicked: Boolean,
    val isDismissed: Boolean
)

data class AppNotificationFrequency(
    val packageName: String,
    val appName: String,
    val countInWindow: Int,
    val totalCount: Int,
    val activeCount: Int = 0,
    val clickedCount: Int = 0,
    val dismissedCount: Int = 0,
    val last24hCount: Int,
    val last7dCount: Int,
    val avgPerDay: Double,
    val shareOfTotal: Float,
    val lastTimestamp: Long,
    val latestTitle: String,
    val latestContent: String,
    val lastTargetUrl: String = "",
    val hasPreviewImage: Boolean = false,
    val lastInteractionStatus: String = NotificationAnalytics.STATUS_ACTIVE,
    val unsyncedCount: Int
)

data class NotificationSummary(
    val totalInWindow: Int,
    val totalAllTime: Int,
    val uniqueAppsInWindow: Int,
    val activeCount: Int = 0,
    val clickedCount: Int = 0,
    val dismissedCount: Int = 0,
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

    const val STATUS_ACTIVE = "active"
    const val STATUS_CLICKED = "clicked"
    const val STATUS_DISMISSED = "dismissed"
    const val STATUS_CLEARED_ALL = "cleared_all"
    const val STATUS_APP_CANCELED = "app_canceled"
    const val STATUS_TIMEOUT = "timeout"
    const val STATUS_SNOOZED = "snoozed"
    const val STATUS_REMOVED = "removed"

    // Stable Android NotificationListenerService.REASON_* integer constants (API 26+)
    // Kept here so JVM unit tests run without Android runtime dependencies.
    const val REASON_CLICK = 1
    const val REASON_CANCEL = 2
    const val REASON_CANCEL_ALL = 3
    const val REASON_APP_CANCEL = 8
    const val REASON_APP_CANCEL_ALL = 9
    const val REASON_GROUP_SUMMARY_CANCELED = 12
    const val REASON_GROUP_OPTIMIZATION = 13
    const val REASON_UNAUTOBUNDLED = 16
    const val REASON_SNOOZED = 18
    const val REASON_TIMEOUT = 19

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

    /**
     * Timestamp-independent deduplication key so re-posted/refreshed notifications and
     * listener reconnect backfills never create duplicate records in Room or Firestore.
     */
    fun buildDedupeKey(
        packageName: String,
        notificationKey: String,
        title: String,
        content: String
    ): String {
        val raw = "${packageName.trim()}|${notificationKey.trim()}|${title.trim()}|${content.trim()}"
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

    /**
     * Stable Firestore document ID derived only from the deduplication key so lifecycle
     * updates (click/dismiss/timeout) merge in place instead of creating duplicate docs.
     */
    fun buildFirestoreDocId(entity: AppNotificationEntity): String {
        return "notif_${entity.dedupeKey.take(24)}"
    }

    /**
     * Maps Android NotificationListenerService removal reason codes to persisted lifecycle
     * outcomes. Returns null for noisy internal group collapses that should not mark a
     * notification as dismissed.
     */
    fun mapRemovalReason(reason: Int): RemovalOutcome? {
        return when (reason) {
            REASON_CLICK -> RemovalOutcome(
                status = STATUS_CLICKED,
                isClicked = true,
                isDismissed = false
            )
            REASON_CANCEL -> RemovalOutcome(
                status = STATUS_DISMISSED,
                isClicked = false,
                isDismissed = true
            )
            REASON_CANCEL_ALL -> RemovalOutcome(
                status = STATUS_CLEARED_ALL,
                isClicked = false,
                isDismissed = true
            )
            REASON_APP_CANCEL, REASON_APP_CANCEL_ALL -> RemovalOutcome(
                status = STATUS_APP_CANCELED,
                isClicked = false,
                isDismissed = true
            )
            REASON_TIMEOUT -> RemovalOutcome(
                status = STATUS_TIMEOUT,
                isClicked = false,
                isDismissed = true
            )
            REASON_SNOOZED -> RemovalOutcome(
                status = STATUS_SNOOZED,
                isClicked = false,
                isDismissed = true
            )
            REASON_GROUP_SUMMARY_CANCELED,
            REASON_GROUP_OPTIMIZATION,
            REASON_UNAUTOBUNDLED -> null
            else -> RemovalOutcome(
                status = STATUS_REMOVED,
                isClicked = false,
                isDismissed = true
            )
        }
    }

    fun isDismissedStatus(status: String): Boolean {
        return status != STATUS_ACTIVE && status != STATUS_CLICKED
    }

    fun parsePreviewLinks(entity: AppNotificationEntity): List<String> {
        val rawLines = entity.previewLinksRaw
            .split('\n')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
        if (rawLines.isNotEmpty()) return rawLines.distinct()
        return NotificationPreviewExtractor.extractAllHttpUrls(
            entity.targetUrl,
            entity.content,
            entity.title,
            entity.subText
        )
    }

    /**
     * Unified Firestore payload shared across optimistic sync, manual sync, and WorkManager
     * fallback so every write path keeps identical fields and passes firestore.rules.
     */
    fun buildNotificationPayload(entity: AppNotificationEntity, localId: Long = entity.id): HashMap<String, Any> {
        val appGroupId = sanitizePackageDocId(entity.packageName)
        val previewLinks = parsePreviewLinks(entity)
        val primaryUrl = entity.targetUrl.ifBlank { previewLinks.firstOrNull().orEmpty() }
        val payload = hashMapOf<String, Any>(
            "localId" to localId,
            "notificationKey" to entity.notificationKey,
            "packageName" to entity.packageName,
            "appGroupId" to appGroupId,
            "appName" to entity.appName,
            "title" to entity.title,
            "content" to entity.content,
            "subText" to entity.subText,
            "channelId" to entity.channelId,
            "category" to entity.category,
            "postedTimestamp" to entity.postedTimestamp,
            "postedDate" to Date(entity.postedTimestamp),
            "receivedTimestamp" to entity.postedTimestamp,
            "receivedDate" to Date(entity.postedTimestamp),
            "capturedTimestamp" to entity.capturedTimestamp,
            "lastUpdatedTimestamp" to entity.lastUpdatedTimestamp,
            "interactionStatus" to entity.interactionStatus.ifBlank { STATUS_ACTIVE },
            "previewLinks" to previewLinks,
            "previewImageType" to entity.previewImageType.ifBlank { NotificationPreview.IMAGE_TYPE_NONE },
            "isGroupSummary" to entity.isGroupSummary,
            "isOngoing" to entity.isOngoing,
            "dedupeKey" to entity.dedupeKey,
            "syncedAt" to FieldValue.serverTimestamp()
        )
        if (primaryUrl.isNotBlank()) {
            payload["targetUrl"] = primaryUrl
        }
        val clickedTs = entity.clickedTimestamp
        if (clickedTs != null && clickedTs > 0L) {
            payload["clickedTimestamp"] = clickedTs
            payload["clickedDate"] = Date(clickedTs)
        }
        val dismissedTs = entity.dismissedTimestamp
        if (dismissedTs != null && dismissedTs > 0L) {
            payload["dismissedTimestamp"] = dismissedTs
            payload["dismissedDate"] = Date(dismissedTs)
        }
        if (entity.previewImageDataUrl.isNotBlank()) {
            payload["previewImageDataUrl"] = entity.previewImageDataUrl
        }
        if (entity.previewImageUri.isNotBlank()) {
            payload["previewImageUri"] = entity.previewImageUri
        }
        return payload
    }

    /**
     * Unified Firestore payload for the parent per-app grouped summary document at
     * users/{uid}/notification_stats/{appGroupId}.
     */
    fun buildAppStatPayload(stat: AppNotificationFrequency): HashMap<String, Any> {
        val appGroupId = sanitizePackageDocId(stat.packageName)
        val payload = hashMapOf<String, Any>(
            "packageName" to stat.packageName,
            "appGroupId" to appGroupId,
            "appName" to stat.appName,
            "totalCount" to stat.totalCount,
            "activeCount" to stat.activeCount,
            "clickedCount" to stat.clickedCount,
            "dismissedCount" to stat.dismissedCount,
            "last24hCount" to stat.last24hCount,
            "last7dCount" to stat.last7dCount,
            "avgPerDay7d" to stat.avgPerDay,
            "lastNotificationTimestamp" to stat.lastTimestamp,
            "lastReceivedTimestamp" to stat.lastTimestamp,
            "lastNotificationAt" to Date(stat.lastTimestamp),
            "lastTitle" to stat.latestTitle,
            "lastContent" to stat.latestContent,
            "hasPreviewImage" to stat.hasPreviewImage,
            "lastInteractionStatus" to stat.lastInteractionStatus,
            "updatedAt" to FieldValue.serverTimestamp()
        )
        if (stat.lastTargetUrl.isNotBlank()) {
            payload["lastTargetUrl"] = stat.lastTargetUrl
        }
        return payload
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
        val activeTotal = allNotifications.count { it.interactionStatus == STATUS_ACTIVE }
        val clickedTotal = allNotifications.count { it.interactionStatus == STATUS_CLICKED || it.clickedTimestamp != null }
        val dismissedTotal = allNotifications.count {
            isDismissedStatus(it.interactionStatus) || (it.dismissedTimestamp != null && it.clickedTimestamp == null)
        }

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
                val activeCount = pkgAllItems.count { it.interactionStatus == STATUS_ACTIVE }
                val clickedCount = pkgAllItems.count {
                    it.interactionStatus == STATUS_CLICKED || it.clickedTimestamp != null
                }
                val dismissedCount = pkgAllItems.count {
                    isDismissedStatus(it.interactionStatus) || (it.dismissedTimestamp != null && it.clickedTimestamp == null)
                }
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
                val latestPreviewLinks = latest?.let { parsePreviewLinks(it) }.orEmpty()
                val latestHasImage = latest != null && (
                    latest.previewImageDataUrl.isNotBlank() ||
                        latest.previewImageUri.isNotBlank() ||
                        (latest.previewImageType.isNotBlank() && latest.previewImageType != NotificationPreview.IMAGE_TYPE_NONE)
                    )

                AppNotificationFrequency(
                    packageName = pkg,
                    appName = latest?.appName?.ifBlank { fallbackAppName(pkg) } ?: fallbackAppName(pkg),
                    countInWindow = pkgWindowItems.size,
                    totalCount = pkgAllItems.size,
                    activeCount = activeCount,
                    clickedCount = clickedCount,
                    dismissedCount = dismissedCount,
                    last24hCount = count24h,
                    last7dCount = count7d,
                    avgPerDay = avgPerDay,
                    shareOfTotal = pkgWindowItems.size.toFloat() / windowTotal.toFloat(),
                    lastTimestamp = latest?.postedTimestamp ?: 0L,
                    latestTitle = latest?.title.orEmpty(),
                    latestContent = latest?.content.orEmpty(),
                    lastTargetUrl = latest?.targetUrl?.ifBlank { latestPreviewLinks.firstOrNull().orEmpty() }.orEmpty(),
                    hasPreviewImage = latestHasImage,
                    lastInteractionStatus = latest?.interactionStatus?.ifBlank { STATUS_ACTIVE } ?: STATUS_ACTIVE,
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
            activeCount = activeTotal,
            clickedCount = clickedTotal,
            dismissedCount = dismissedTotal,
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

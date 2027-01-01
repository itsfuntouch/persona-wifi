package com.example

import com.example.data.local.AppNotificationEntity
import com.example.service.NotificationAnalytics
import com.example.service.NotificationTimeWindow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NotificationAnalyticsTest {

    private fun sample(
        id: Long,
        pkg: String,
        appName: String,
        title: String,
        content: String,
        postedTimestamp: Long,
        isSynced: Boolean = false
    ): AppNotificationEntity = AppNotificationEntity(
        id = id,
        notificationKey = "${pkg}_$id",
        packageName = pkg,
        appName = appName,
        title = title,
        content = content,
        postedTimestamp = postedTimestamp,
        dedupeKey = NotificationAnalytics.buildDedupeKey(pkg, "${pkg}_$id", title, content, postedTimestamp),
        isSynced = isSynced
    )

    @Test
    fun buildDedupeKey_deduplicatesSameNotificationWithinBucket() {
        val t = 1_700_000_000_000L
        val k1 = NotificationAnalytics.buildDedupeKey("com.whatsapp", "key1", "Alice", "Hey", t)
        val k2 = NotificationAnalytics.buildDedupeKey("com.whatsapp", "key1", "Alice", "Hey", t + 2_000L)
        val k3 = NotificationAnalytics.buildDedupeKey("com.whatsapp", "key1", "Alice", "Different message", t)

        assertEquals(k1, k2)
        assertNotEquals(k1, k3)
    }

    @Test
    fun sanitizePackageDocId_replacesDotsAndSymbols() {
        assertEquals(
            "com_google_android_gm",
            NotificationAnalytics.sanitizePackageDocId("com.google.android.gm")
        )
        assertEquals(
            "unknown_app",
            NotificationAnalytics.sanitizePackageDocId("   ")
        )
    }

    @Test
    fun computeSummary_ranksAppsByFrequencyAndCountsSynced() {
        val now = 1_700_000_000_000L
        val hour = NotificationAnalytics.MILLIS_PER_HOUR
        val items = listOf(
            sample(1, "com.whatsapp", "WhatsApp", "Alice", "Dinner at 7?", now - 1 * hour, isSynced = true),
            sample(2, "com.whatsapp", "WhatsApp", "Bob", "On my way", now - 2 * hour, isSynced = false),
            sample(3, "com.whatsapp", "WhatsApp", "Group", "Photos shared", now - 3 * hour, isSynced = true),
            sample(4, "com.google.android.gm", "Gmail", "Invoice", "Receipt attached", now - 4 * hour, isSynced = true),
            sample(5, "com.slack", "Slack", "Deploy", "Build green", now - 10 * NotificationAnalytics.MILLIS_PER_DAY, isSynced = false)
        )

        val summary7d = NotificationAnalytics.computeSummary(items, NotificationTimeWindow.SEVEN_DAYS, now)
        assertEquals(4, summary7d.totalInWindow)
        assertEquals(5, summary7d.totalAllTime)
        assertEquals(2, summary7d.uniqueAppsInWindow)
        assertEquals(3, summary7d.syncedCount)
        assertEquals(2, summary7d.unsyncedCount)
        assertEquals("com.whatsapp", summary7d.mostActiveApp?.packageName)
        assertEquals(3, summary7d.mostActiveApp?.countInWindow)
        assertEquals(1, summary7d.mostActiveApp?.unsyncedCount)
        assertEquals(24, summary7d.hourlyCountsLast24h.size)
        assertEquals(4, summary7d.hourlyCountsLast24h.sum())
    }

    @Test
    fun filterNotifications_filtersByPackageAndSearchQueryAcrossTitleAndContent() {
        val now = 1_700_000_000_000L
        val items = listOf(
            sample(1, "com.whatsapp", "WhatsApp", "Alice", "See you at the coffee shop", now - 10_000L),
            sample(2, "com.whatsapp", "WhatsApp", "Bank Alert", "OTP code 449120", now - 20_000L),
            sample(3, "com.google.android.gm", "Gmail", "Coffee Subscription", "Order shipped", now - 30_000L)
        )

        val byApp = NotificationAnalytics.filterNotifications(items, NotificationTimeWindow.ALL, "com.whatsapp", "", now)
        assertEquals(2, byApp.size)

        val byContent = NotificationAnalytics.filterNotifications(items, NotificationTimeWindow.ALL, null, "449120", now)
        assertEquals(1, byContent.size)
        assertEquals(2L, byContent.first().id)

        val byTitleAndApp = NotificationAnalytics.filterNotifications(items, NotificationTimeWindow.ALL, "com.whatsapp", "coffee", now)
        assertEquals(1, byTitleAndApp.size)
        assertTrue(byTitleAndApp.first().content.contains("coffee", ignoreCase = true))
    }
}

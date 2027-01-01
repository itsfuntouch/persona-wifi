package com.example

import com.example.data.local.AppNotificationEntity
import com.example.service.NotificationAnalytics
import com.example.service.NotificationPreview
import com.example.service.NotificationPreviewExtractor
import com.example.service.NotificationTimeWindow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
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
        isSynced: Boolean = false,
        interactionStatus: String = NotificationAnalytics.STATUS_ACTIVE,
        clickedTimestamp: Long? = null,
        dismissedTimestamp: Long? = null,
        targetUrl: String = "",
        previewLinksRaw: String = "",
        previewImageType: String = NotificationPreview.IMAGE_TYPE_NONE,
        previewImageDataUrl: String = ""
    ): AppNotificationEntity = AppNotificationEntity(
        id = id,
        notificationKey = "${pkg}_$id",
        packageName = pkg,
        appName = appName,
        title = title,
        content = content,
        postedTimestamp = postedTimestamp,
        interactionStatus = interactionStatus,
        clickedTimestamp = clickedTimestamp,
        dismissedTimestamp = dismissedTimestamp,
        targetUrl = targetUrl,
        previewLinksRaw = previewLinksRaw,
        previewImageType = previewImageType,
        previewImageDataUrl = previewImageDataUrl,
        dedupeKey = NotificationAnalytics.buildDedupeKey(pkg, "${pkg}_$id", title, content),
        isSynced = isSynced
    )

    @Test
    fun buildDedupeKey_isIndependentOfTimestampAndProducesStableDocId() {
        val t1 = 1_700_000_000_000L
        val t2 = t1 + 3_600_000L // 1 hour later

        val k1 = NotificationAnalytics.buildDedupeKey("com.whatsapp", "key1", "Alice", "Hey")
        val k2 = NotificationAnalytics.buildDedupeKey("com.whatsapp", "key1", " Alice ", "Hey ")
        val k3 = NotificationAnalytics.buildDedupeKey("com.whatsapp", "key1", "Alice", "Different message")

        assertEquals(k1, k2)
        assertNotEquals(k1, k3)

        val e1 = sample(1, "com.whatsapp", "WhatsApp", "Alice", "Hey", t1).copy(dedupeKey = k1)
        val e2 = sample(2, "com.whatsapp", "WhatsApp", "Alice", "Hey", t2).copy(dedupeKey = k2)
        assertEquals(
            NotificationAnalytics.buildFirestoreDocId(e1),
            NotificationAnalytics.buildFirestoreDocId(e2)
        )
        assertTrue(NotificationAnalytics.buildFirestoreDocId(e1).startsWith("notif_"))
    }

    @Test
    fun mapRemovalReason_tracksClickAndDismissAndIgnoresInternalGroupCollapses() {
        val clicked = NotificationAnalytics.mapRemovalReason(NotificationAnalytics.REASON_CLICK)
        assertNotNull(clicked)
        assertEquals(NotificationAnalytics.STATUS_CLICKED, clicked?.status)
        assertTrue(clicked?.isClicked == true)
        assertFalse(clicked?.isDismissed == true)

        val dismissed = NotificationAnalytics.mapRemovalReason(NotificationAnalytics.REASON_CANCEL)
        assertNotNull(dismissed)
        assertEquals(NotificationAnalytics.STATUS_DISMISSED, dismissed?.status)
        assertFalse(dismissed?.isClicked == true)
        assertTrue(dismissed?.isDismissed == true)

        val clearedAll = NotificationAnalytics.mapRemovalReason(NotificationAnalytics.REASON_CANCEL_ALL)
        assertEquals(NotificationAnalytics.STATUS_CLEARED_ALL, clearedAll?.status)
        assertTrue(clearedAll?.isDismissed == true)

        val appCanceled = NotificationAnalytics.mapRemovalReason(NotificationAnalytics.REASON_APP_CANCEL)
        assertEquals(NotificationAnalytics.STATUS_APP_CANCELED, appCanceled?.status)

        val timeout = NotificationAnalytics.mapRemovalReason(NotificationAnalytics.REASON_TIMEOUT)
        assertEquals(NotificationAnalytics.STATUS_TIMEOUT, timeout?.status)

        val snoozed = NotificationAnalytics.mapRemovalReason(NotificationAnalytics.REASON_SNOOZED)
        assertEquals(NotificationAnalytics.STATUS_SNOOZED, snoozed?.status)

        assertNull(NotificationAnalytics.mapRemovalReason(NotificationAnalytics.REASON_GROUP_SUMMARY_CANCELED))
        assertNull(NotificationAnalytics.mapRemovalReason(NotificationAnalytics.REASON_GROUP_OPTIMIZATION))
        assertNull(NotificationAnalytics.mapRemovalReason(NotificationAnalytics.REASON_UNAUTOBUNDLED))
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
    fun computeSummary_ranksAppsAndCountsActiveClickedDismissedAndPreviewFlags() {
        val now = 1_700_000_000_000L
        val hour = NotificationAnalytics.MILLIS_PER_HOUR
        val items = listOf(
            sample(
                1, "com.whatsapp", "WhatsApp", "Alice", "See https://example.com/photo",
                now - 1 * hour, isSynced = true,
                interactionStatus = NotificationAnalytics.STATUS_CLICKED,
                clickedTimestamp = now - 30 * 60_000L,
                targetUrl = "https://example.com/photo",
                previewImageType = NotificationPreview.IMAGE_TYPE_PICTURE,
                previewImageDataUrl = "data:image/jpeg;base64,abc123"
            ),
            sample(
                2, "com.whatsapp", "WhatsApp", "Bob", "On my way",
                now - 2 * hour, isSynced = false,
                interactionStatus = NotificationAnalytics.STATUS_DISMISSED,
                dismissedTimestamp = now - 90 * 60_000L
            ),
            sample(
                3, "com.whatsapp", "WhatsApp", "Group", "Photos shared",
                now - 3 * hour, isSynced = true,
                interactionStatus = NotificationAnalytics.STATUS_ACTIVE
            ),
            sample(
                4, "com.google.android.gm", "Gmail", "Invoice", "Receipt attached",
                now - 4 * hour, isSynced = true,
                interactionStatus = NotificationAnalytics.STATUS_DISMISSED,
                dismissedTimestamp = now - 2 * hour
            ),
            sample(
                5, "com.slack", "Slack", "Deploy", "Build green",
                now - 10 * NotificationAnalytics.MILLIS_PER_DAY, isSynced = false,
                interactionStatus = NotificationAnalytics.STATUS_ACTIVE
            )
        )

        val summary7d = NotificationAnalytics.computeSummary(items, NotificationTimeWindow.SEVEN_DAYS, now)
        assertEquals(4, summary7d.totalInWindow)
        assertEquals(5, summary7d.totalAllTime)
        assertEquals(2, summary7d.uniqueAppsInWindow)
        assertEquals(2, summary7d.activeCount)
        assertEquals(1, summary7d.clickedCount)
        assertEquals(2, summary7d.dismissedCount)
        assertEquals(3, summary7d.syncedCount)
        assertEquals(2, summary7d.unsyncedCount)

        val wa = summary7d.mostActiveApp
        assertNotNull(wa)
        assertEquals("com.whatsapp", wa?.packageName)
        assertEquals(3, wa?.countInWindow)
        assertEquals(1, wa?.activeCount)
        assertEquals(1, wa?.clickedCount)
        assertEquals(1, wa?.dismissedCount)
        assertEquals(1, wa?.unsyncedCount)
        assertEquals("https://example.com/photo", wa?.lastTargetUrl)
        assertTrue(wa?.hasPreviewImage == true)
        assertEquals(NotificationAnalytics.STATUS_CLICKED, wa?.lastInteractionStatus)
        assertEquals(24, summary7d.hourlyCountsLast24h.size)
        assertEquals(4, summary7d.hourlyCountsLast24h.sum())
    }

    @Test
    fun extractAllHttpUrls_capturesMultipleUniquePublicLinksAndTrimsPunctuation() {
        val urls = NotificationPreviewExtractor.extractAllHttpUrls(
            "Check https://example.com/post?id=1, and also http://news.example.org/today!",
            "Duplicate https://example.com/post?id=1; ignore ftp://files.example.com/a"
        )
        assertEquals(
            listOf(
                "https://example.com/post?id=1",
                "http://news.example.org/today"
            ),
            urls
        )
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

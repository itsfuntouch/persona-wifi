package com.example

import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.os.Bundle
import androidx.test.core.app.ApplicationProvider
import com.example.service.NotificationImageLoader
import com.example.service.PersonaNotificationListenerService
import com.example.service.WebNotificationAction
import com.example.service.WebNotificationDispatcher
import com.google.firebase.Timestamp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class WebNotificationDispatcherTest {

    @Test
    fun validateExternalHttpUrl_acceptsPublicHttpAndHttps() {
        val httpsUri = WebNotificationDispatcher.validateExternalHttpUrl("https://example.com/report?id=42")
        assertNotNull(httpsUri)
        assertEquals("https", httpsUri?.scheme)
        assertEquals("example.com", httpsUri?.host)

        val httpUri = WebNotificationDispatcher.validateExternalHttpUrl("http://docs.example.org/info")
        assertNotNull(httpUri)
        assertEquals("http", httpUri?.scheme)
    }

    @Test
    fun validateExternalHttpUrl_rejectsUnsafeSchemes() {
        assertNull(WebNotificationDispatcher.validateExternalHttpUrl("javascript:alert(1)"))
        assertNull(WebNotificationDispatcher.validateExternalHttpUrl("file:///etc/passwd"))
        assertNull(WebNotificationDispatcher.validateExternalHttpUrl("content://com.example/secret"))
        assertNull(WebNotificationDispatcher.validateExternalHttpUrl("intent://open#Intent;end"))
        assertNull(WebNotificationDispatcher.validateExternalHttpUrl("   "))
    }

    @Test
    fun extractFirstHttpUrl_extractsCleanUrlFromText() {
        val extracted = WebNotificationDispatcher.extractFirstHttpUrl(
            "Check the latest status at https://example.com/status/123."
        )
        assertEquals("https://example.com/status/123", extracted)
    }

    @Test
    fun buildDirectExternalUrlIntent_targetsActionViewDirectlyWithoutAppComponent() {
        val uri = WebNotificationDispatcher.validateExternalHttpUrl("https://example.com/article")!!
        val intent = WebNotificationDispatcher.buildDirectExternalUrlIntent(uri)

        assertEquals(Intent.ACTION_VIEW, intent.action)
        assertEquals(uri, intent.data)
        assertNull(intent.component)
        assertTrue(intent.hasCategory(Intent.CATEGORY_BROWSABLE))
        assertTrue((intent.flags and Intent.FLAG_ACTIVITY_NEW_TASK) != 0)
    }

    @Test
    fun classifyNotification_handlesImmediateFutureOverdueAndTerminalStatuses() {
        val now = 1_700_000_000_000L

        // Legacy immediate notification (backward compatible)
        assertEquals(
            WebNotificationAction.DELIVER_NOW,
            WebNotificationDispatcher.classifyNotification("pending", null, now)
        )
        // Pending with past timestamp
        assertEquals(
            WebNotificationAction.DELIVER_NOW,
            WebNotificationDispatcher.classifyNotification("pending", now - 5_000L, now)
        )
        // Pending with future timestamp still waits until due time
        assertEquals(
            WebNotificationAction.SCHEDULE,
            WebNotificationDispatcher.classifyNotification("pending", now + 60_000L, now)
        )
        // Scheduled future notification
        assertEquals(
            WebNotificationAction.SCHEDULE,
            WebNotificationDispatcher.classifyNotification("scheduled", now + 300_000L, now)
        )
        // Overdue scheduled notification (offline reconnect catch-up)
        assertEquals(
            WebNotificationAction.DELIVER_NOW,
            WebNotificationDispatcher.classifyNotification("scheduled", now - 120_000L, now)
        )
        assertEquals(
            WebNotificationAction.DELIVER_NOW,
            WebNotificationDispatcher.classifyNotification("scheduled", now, now)
        )
        // Terminal / canceled statuses cancel queued WorkManager jobs
        assertEquals(
            WebNotificationAction.CANCEL,
            WebNotificationDispatcher.classifyNotification("canceled", now + 60_000L, now)
        )
        assertEquals(
            WebNotificationAction.CANCEL,
            WebNotificationDispatcher.classifyNotification("delivered", now - 10_000L, now)
        )
        assertEquals(
            WebNotificationAction.CANCEL,
            WebNotificationDispatcher.classifyNotification("skipped_no_permission", now, now)
        )
        assertEquals(
            WebNotificationAction.CANCEL,
            WebNotificationDispatcher.classifyNotification("failed", now, now)
        )
        // Unknown status ignored
        assertEquals(
            WebNotificationAction.IGNORE,
            WebNotificationDispatcher.classifyNotification("draft", now + 60_000L, now)
        )
    }

    @Test
    fun computeInitialDelayMillis_neverReturnsNegative() {
        val now = 1_700_000_000_000L
        assertEquals(45_000L, WebNotificationDispatcher.computeInitialDelayMillis(now + 45_000L, now))
        assertEquals(0L, WebNotificationDispatcher.computeInitialDelayMillis(now - 30_000L, now))
    }

    @Test
    fun notificationImageLoader_validatesAllowedMimeTypesAndDownsampling() {
        assertTrue(NotificationImageLoader.isAllowedImageMimeType("image/jpeg"))
        assertTrue(NotificationImageLoader.isAllowedImageMimeType("image/png"))
        assertTrue(NotificationImageLoader.isAllowedImageMimeType("image/webp; charset=utf-8"))
        assertFalse(NotificationImageLoader.isAllowedImageMimeType("image/gif"))
        assertFalse(NotificationImageLoader.isAllowedImageMimeType("image/svg+xml"))
        assertFalse(NotificationImageLoader.isAllowedImageMimeType("video/mp4"))
        assertFalse(NotificationImageLoader.isAllowedImageMimeType("text/html"))
        assertFalse(NotificationImageLoader.isAllowedImageMimeType(null))

        assertEquals(1, NotificationImageLoader.calculateInSampleSize(800, 600, 1024))
        assertEquals(4, NotificationImageLoader.calculateInSampleSize(4096, 3072, 1024))
        assertEquals(8, NotificationImageLoader.calculateInSampleSize(8192, 4096, 1024))
    }

    @Test
    fun showDirectUrlNotification_postsBigPictureWhenBitmapPresentAndTextFallbackWhenNull() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val app = shadowOf(context as android.app.Application)
        app.grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)

        val dispatcher = WebNotificationDispatcher.getInstance(context)
        val manager = context.getSystemService(NotificationManager::class.java)
        val shadowManager = shadowOf(manager)

        val bitmap = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888)
        val postedWithImage = dispatcher.showDirectUrlNotification(
            notificationKey = "notif_with_img",
            title = "Photo Alert",
            body = "Tap to view details",
            rawUrl = "https://example.com/photo",
            imageBitmap = bitmap
        )
        assertTrue(postedWithImage)
        val imgNotification = shadowManager.getNotification(
            WebNotificationDispatcher.buildNotificationTag("notif_with_img"),
            "notif_with_img".hashCode()
        )
        assertNotNull(imgNotification)
        assertEquals(
            "notif_with_img",
            imgNotification.extras.getString(WebNotificationDispatcher.EXTRA_WEB_NOTIFICATION_ID)
        )
        assertEquals(
            Notification.BigPictureStyle::class.java.name,
            imgNotification.extras.getString(Notification.EXTRA_TEMPLATE)
        )
        assertNotNull(imgNotification.contentIntent)

        val postedTextFallback = dispatcher.showDirectUrlNotification(
            notificationKey = "notif_text_fallback",
            title = "Text Alert",
            body = "Fallback body text",
            rawUrl = "https://example.com/fallback",
            imageBitmap = null
        )
        assertTrue(postedTextFallback)
        val textNotification = shadowManager.getNotification(
            WebNotificationDispatcher.buildNotificationTag("notif_text_fallback"),
            "notif_text_fallback".hashCode()
        )
        assertNotNull(textNotification)
        assertEquals(
            "notif_text_fallback",
            textNotification.extras.getString(WebNotificationDispatcher.EXTRA_WEB_NOTIFICATION_ID)
        )
        assertEquals(
            Notification.BigTextStyle::class.java.name,
            textNotification.extras.getString(Notification.EXTRA_TEMPLATE)
        )
        assertNotNull(textNotification.contentIntent)
    }

    @Test
    fun engagementTrackingHelpers_detectOwnAlertsAndExtractDocId() {
        assertTrue(
            PersonaNotificationListenerService.isOwnDirectAlert(
                packageName = "com.example",
                ownPackageName = "com.example",
                channelId = WebNotificationDispatcher.CHANNEL_ID
            )
        )
        assertFalse(
            PersonaNotificationListenerService.isOwnDirectAlert(
                packageName = "com.example",
                ownPackageName = "com.example",
                channelId = "other_channel"
            )
        )
        assertFalse(
            PersonaNotificationListenerService.isOwnDirectAlert(
                packageName = "com.other",
                ownPackageName = "com.example",
                channelId = WebNotificationDispatcher.CHANNEL_ID
            )
        )

        val extrasWithId = Bundle().apply {
            putString(WebNotificationDispatcher.EXTRA_WEB_NOTIFICATION_ID, "doc_abc123")
        }
        assertEquals(
            "doc_abc123",
            PersonaNotificationListenerService.extractWebNotificationDocId(extrasWithId, "web_notif_fallback")
        )
        assertEquals(
            "doc_from_tag",
            PersonaNotificationListenerService.extractWebNotificationDocId(Bundle(), "web_notif_doc_from_tag")
        )
        assertNull(
            PersonaNotificationListenerService.extractWebNotificationDocId(Bundle(), "other_tag")
        )
    }

    @Test
    fun engagementTrackingHelpers_buildExpectedPatchesAndCheckTerminalStatuses() {
        assertFalse(WebNotificationDispatcher.isTerminalInteractionStatus(null))
        assertFalse(WebNotificationDispatcher.isTerminalInteractionStatus("active"))
        assertTrue(WebNotificationDispatcher.isTerminalInteractionStatus("clicked"))
        assertTrue(WebNotificationDispatcher.isTerminalInteractionStatus("dismissed"))
        assertTrue(WebNotificationDispatcher.isTerminalInteractionStatus("cleared_all"))
        assertTrue(WebNotificationDispatcher.isTerminalInteractionStatus("app_canceled"))
        assertTrue(WebNotificationDispatcher.isTerminalInteractionStatus("timeout"))
        assertTrue(WebNotificationDispatcher.isTerminalInteractionStatus("snoozed"))
        assertTrue(WebNotificationDispatcher.isTerminalInteractionStatus("removed"))

        val nowMs = 1_700_000_123_000L
        val clickedPatch = PersonaNotificationListenerService.buildWebNotificationInteractionPatch("clicked", nowMs)
        assertEquals("clicked", clickedPatch["interactionStatus"])
        assertEquals(nowMs, clickedPatch["lastUpdatedTimestamp"])
        assertEquals(nowMs, clickedPatch["clickedTimestamp"])
        assertTrue(clickedPatch["clickedDate"] is Timestamp)
        assertFalse(clickedPatch.containsKey("dismissedTimestamp"))
        assertFalse(clickedPatch.containsKey("dismissedDate"))
        assertTrue(clickedPatch.containsKey("updatedAt"))

        val dismissedPatch = PersonaNotificationListenerService.buildWebNotificationInteractionPatch("dismissed", nowMs)
        assertEquals("dismissed", dismissedPatch["interactionStatus"])
        assertEquals(nowMs, dismissedPatch["lastUpdatedTimestamp"])
        assertEquals(nowMs, dismissedPatch["dismissedTimestamp"])
        assertTrue(dismissedPatch["dismissedDate"] is Timestamp)
        assertFalse(dismissedPatch.containsKey("clickedTimestamp"))
        assertFalse(dismissedPatch.containsKey("clickedDate"))
        assertTrue(dismissedPatch.containsKey("updatedAt"))
    }
}

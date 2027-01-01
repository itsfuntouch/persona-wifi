package com.example

import android.content.Intent
import com.example.service.WebNotificationDispatcher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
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
}

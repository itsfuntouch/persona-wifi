package com.example

import android.content.ComponentName
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.service.AccessibilityHealthHelper
import com.example.service.AccessibilityServiceState
import com.example.service.PersonaAccessibilityService
import com.example.util.DeviceBrand
import com.example.util.OemBackgroundHelper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AccessibilityHealthHelperTest {

    @Test
    fun `matchesEnabledServicesString accepts full and short component names`() {
        val expected = ComponentName(
            "com.aistudio.persona.bgpb",
            PersonaAccessibilityService::class.java.name
        )

        assertTrue(
            AccessibilityHealthHelper.matchesEnabledServicesString(
                "com.other/com.other.Svc:com.aistudio.persona.bgpb/com.example.service.PersonaAccessibilityService",
                expected
            )
        )
        assertFalse(
            AccessibilityHealthHelper.matchesEnabledServicesString(
                "com.other/com.other.Svc:com.example/com.example.service.OtherService",
                expected
            )
        )
        assertFalse(AccessibilityHealthHelper.matchesEnabledServicesString("", expected))
        assertFalse(AccessibilityHealthHelper.matchesEnabledServicesString(null, expected))
    }

    @Test
    fun `matchesEnabledServicesString accepts dot-relative class names`() {
        val expected = ComponentName("com.example", "com.example.service.PersonaAccessibilityService")
        assertTrue(
            AccessibilityHealthHelper.matchesEnabledServicesString(
                "com.example/.service.PersonaAccessibilityService",
                expected
            )
        )
    }

    @Test
    fun `resolveServiceState distinguishes active, unbound, and disabled`() {
        assertEquals(
            AccessibilityServiceState.ACTIVE,
            AccessibilityHealthHelper.resolveServiceState(isEnabledInSettings = true, isBoundToSystem = true)
        )
        assertEquals(
            AccessibilityServiceState.ACTIVE,
            AccessibilityHealthHelper.resolveServiceState(isEnabledInSettings = false, isBoundToSystem = true)
        )
        assertEquals(
            AccessibilityServiceState.ENABLED_UNBOUND,
            AccessibilityHealthHelper.resolveServiceState(isEnabledInSettings = true, isBoundToSystem = false)
        )
        assertEquals(
            AccessibilityServiceState.DISABLED,
            AccessibilityHealthHelper.resolveServiceState(isEnabledInSettings = false, isBoundToSystem = false)
        )
    }

    @Test
    fun `health preferences persist guard toggle, alerts toggle, and disconnect reason`() {
        val context = ApplicationProvider.getApplicationContext<Context>()

        AccessibilityHealthHelper.setGuardServiceEnabled(context, false)
        assertFalse(AccessibilityHealthHelper.isGuardServiceEnabled(context))
        AccessibilityHealthHelper.setGuardServiceEnabled(context, true)
        assertTrue(AccessibilityHealthHelper.isGuardServiceEnabled(context))

        AccessibilityHealthHelper.setHealthAlertsEnabled(context, false)
        assertFalse(AccessibilityHealthHelper.isHealthAlertsEnabled(context))
        AccessibilityHealthHelper.setHealthAlertsEnabled(context, true)
        assertTrue(AccessibilityHealthHelper.isHealthAlertsEnabled(context))

        AccessibilityHealthHelper.clearDisconnectHistory(context)
        AccessibilityHealthHelper.recordDisconnected(context, "watchdog_unbound", 123456L)
        val snapshot = AccessibilityHealthHelper.getHealthSnapshot(context)
        assertEquals("watchdog_unbound", snapshot.lastDisconnectReason)
        assertEquals(123456L, snapshot.lastDisconnectedTimestamp)
        assertEquals(1, snapshot.disconnectCount)
    }

    @Test
    fun `oem persistence guides exist and have steps for all brands`() {
        for (brand in DeviceBrand.entries) {
            val guide = OemBackgroundHelper.getPersistenceGuide(brand)
            assertEquals(brand, guide.brand)
            assertTrue(guide.steps.isNotEmpty())
            assertTrue(guide.recentsLockTip.isNotBlank())
        }
    }
}

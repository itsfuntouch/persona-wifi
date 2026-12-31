package com.example

import com.example.service.AppResourceMonitor
import com.example.service.EfficiencyRating
import com.example.service.PowerOptimizationTip
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppResourceStatsTest {

    @Test
    fun formatCpuTime_handlesShortAndLongDurations() {
        assertEquals("0 ms", AppResourceMonitor.formatCpuTime(0L))
        assertEquals("124 ms", AppResourceMonitor.formatCpuTime(124L))
        assertEquals("999 ms", AppResourceMonitor.formatCpuTime(999L))

        val oneSecond = AppResourceMonitor.formatCpuTime(1000L)
        assertEquals("1.00 s", oneSecond)

        val twoAndHalf = AppResourceMonitor.formatCpuTime(2500L)
        assertEquals("2.50 s", twoAndHalf)
    }

    @Test
    fun formatUptime_formatsSecondsMinutesAndHours() {
        assertEquals("5s", AppResourceMonitor.formatUptime(5000L))
        assertEquals("1m 15s", AppResourceMonitor.formatUptime(75000L))
        assertEquals("1h 10m", AppResourceMonitor.formatUptime(4200000L))
    }

    @Test
    fun efficiencyRating_containsExpectedProperties() {
        assertEquals("Ultra Efficient", EfficiencyRating.ULTRA_EFFICIENT.label)
        assertTrue(EfficiencyRating.ULTRA_EFFICIENT.shortDescription.contains("< 0.2%"))

        assertEquals("Balanced", EfficiencyRating.BALANCED.label)
        assertEquals("Active", EfficiencyRating.ACTIVE.label)
    }

    @Test
    fun powerOptimizationTip_dataClassWorks() {
        val tip = PowerOptimizationTip(
            title = "Test Throttle",
            description = "Active test description",
            isOptimal = true,
            actionType = null
        )
        assertTrue(tip.isOptimal)
        assertEquals("Test Throttle", tip.title)
    }
}

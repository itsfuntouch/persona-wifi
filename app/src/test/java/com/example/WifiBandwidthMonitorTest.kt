package com.example

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.UserSettingsManager
import com.example.service.BandwidthWindow
import com.example.service.WifiBandwidthMonitor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class WifiBandwidthMonitorTest {

    @Test
    fun formattingHelpers_formatBytesAndSpeedAccurately() {
        assertEquals("0 B", WifiBandwidthMonitor.formatBytes(0L))
        assertEquals("512 B", WifiBandwidthMonitor.formatBytes(512L))
        assertEquals("1.0 KB", WifiBandwidthMonitor.formatBytes(1024L))
        assertEquals("2.5 MB", WifiBandwidthMonitor.formatBytes((2.5 * 1024 * 1024).toLong()))
        assertEquals("1.50 GB", WifiBandwidthMonitor.formatBytes((1.5 * 1024 * 1024 * 1024).toLong()))

        assertEquals("250 B/s", WifiBandwidthMonitor.formatSpeed(250L))
        assertEquals("4.0 KB/s", WifiBandwidthMonitor.formatSpeed(4096L))
        assertEquals("2.00 MB/s", WifiBandwidthMonitor.formatSpeed(2L * 1024L * 1024L))
    }

    @Test
    fun signalAndFrequencyHelpers_mapExpectedRanges() {
        assertEquals(4, WifiBandwidthMonitor.calculateSignalLevel(-50))
        assertEquals(3, WifiBandwidthMonitor.calculateSignalLevel(-62))
        assertEquals(2, WifiBandwidthMonitor.calculateSignalLevel(-72))
        assertEquals(1, WifiBandwidthMonitor.calculateSignalLevel(-85))
        assertEquals(0, WifiBandwidthMonitor.calculateSignalLevel(-110))

        assertEquals("2.4 GHz", WifiBandwidthMonitor.formatFrequencyBand(2437))
        assertEquals("5 GHz", WifiBandwidthMonitor.formatFrequencyBand(5180))
        assertEquals("6 GHz", WifiBandwidthMonitor.formatFrequencyBand(6115))
        assertEquals("—", WifiBandwidthMonitor.formatFrequencyBand(0))

        assertEquals(6, WifiBandwidthMonitor.frequencyToChannel(2437))
        assertEquals(36, WifiBandwidthMonitor.frequencyToChannel(5180))
        assertEquals(14, WifiBandwidthMonitor.frequencyToChannel(2484))
    }

    @Test
    fun computeWindowStartMillis_returnsOrderedStartTimes() {
        val now = 1_767_200_000_000L
        val todayStart = WifiBandwidthMonitor.computeWindowStartMillis(BandwidthWindow.TODAY, now)
        val sevenDaysStart = WifiBandwidthMonitor.computeWindowStartMillis(BandwidthWindow.SEVEN_DAYS, now)
        val thirtyDaysStart = WifiBandwidthMonitor.computeWindowStartMillis(BandwidthWindow.THIRTY_DAYS, now)

        assertTrue(todayStart <= now)
        assertTrue(sevenDaysStart < now)
        assertTrue(thirtyDaysStart < sevenDaysStart)
    }

    @Test
    fun userSettings_persistsWifiPreferences() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val manager = UserSettingsManager(context)

        manager.setWifiOnlySync(true)
        manager.setWifiDataCapGb(50)

        val reloaded = UserSettingsManager(context)
        assertTrue(reloaded.wifiOnlySync.value)
        assertEquals(50, reloaded.wifiDataCapGb.value)

        reloaded.setWifiOnlySync(false)
        reloaded.setWifiDataCapGb(0)
        assertFalse(UserSettingsManager(context).wifiOnlySync.value)
        assertEquals(0, UserSettingsManager(context).wifiDataCapGb.value)
    }

    @Test
    fun wifiMonitor_queriesWithoutCrashing() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val monitor = WifiBandwidthMonitor(context)

        val details = monitor.queryWifiDetails()
        assertNotNull(details)
        val usage = monitor.queryBandwidthUsage(BandwidthWindow.TODAY)
        assertNotNull(usage)
        assertTrue(usage.totalBytes >= 0L)
    }
}

package com.example

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.UserSettingsManager
import com.example.service.DeviceStatusMonitor
import com.example.service.NetworkSource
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
class UserSettingsAndDeviceStatusTest {

    @Test
    fun userSettings_defaultUserNameIsGeneratedAndPersisted() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val manager = UserSettingsManager(context)

        val initialName = manager.userName.value
        assertNotNull(initialName)
        assertTrue(initialName.startsWith("User-"))

        val customName = "AgentSmith42"
        manager.setUserName(customName)
        assertEquals(customName, manager.userName.value)

        // Verify persistence with a new instance
        val newManagerInstance = UserSettingsManager(context)
        assertEquals(customName, newManagerInstance.userName.value)
    }

    @Test
    fun userSettings_lastChargeTimestampCanBeUpdated() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val manager = UserSettingsManager(context)

        val testTime = 1730462000000L
        manager.updateLastChargeTimestamp(testTime)
        assertEquals(testTime, manager.lastChargeTimestamp.value)

        val reloadInstance = UserSettingsManager(context)
        assertEquals(testTime, reloadInstance.lastChargeTimestamp.value)
    }

    @Test
    fun deviceStatusMonitor_queriesBatteryAndNetworkWithoutExceptions() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val monitor = DeviceStatusMonitor(context)

        val battery = monitor.queryCurrentBatteryStatus()
        assertNotNull(battery)
        assertTrue(battery.percent >= 0)
        assertNotNull(battery.plugType)

        val network = monitor.queryCurrentNetworkStatus()
        assertNotNull(network)
        assertNotNull(network.source)
        assertNotNull(network.label)
        // wifiSsid is null when offline or mocked in unit test, but data class field is accessible
        assertTrue(network.wifiSsid == null || network.wifiSsid.isNotEmpty())
    }

    @Test
    fun deviceStatusMonitor_onStatusChangedListenerCanBeSet() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val monitor = DeviceStatusMonitor(context)

        var listenerInvoked = false
        monitor.onStatusChangedListener = {
            listenerInvoked = true
        }
        assertNotNull(monitor.onStatusChangedListener)
    }

    @Test
    fun personaViewModel_exposesUserNameAndDeviceStatus() {
        val application = ApplicationProvider.getApplicationContext<Application>()
        val vm = com.example.ui.PersonaViewModel(application)

        assertNotNull(vm.userName.value)
        assertNotNull(vm.batteryStatus.value)
        assertNotNull(vm.networkStatus.value)

        vm.updateUserName("TestHero99")
        assertEquals("TestHero99", vm.userName.value)

        val beforeTime = System.currentTimeMillis() - 1000L
        vm.recordAppOpened()
        assertTrue(vm.lastAppOpenTimestamp.value >= beforeTime)
    }

    @Test
    fun userSettings_lastAppOpenTimestampCanBeUpdated() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val manager = UserSettingsManager(context)

        val testTime = 1730465000000L
        manager.recordAppOpened(testTime)
        assertEquals(testTime, manager.lastAppOpenTimestamp.value)

        val reloadInstance = UserSettingsManager(context)
        assertEquals(testTime, reloadInstance.lastAppOpenTimestamp.value)
    }

    @Test
    fun testActiveAppSession_inProgressSessionExposedByViewModel() {
        val application = ApplicationProvider.getApplicationContext<Application>()
        val vm = com.example.ui.PersonaViewModel(application)

        assertNotNull(vm.currentForegroundApp)
        assertNotNull(vm.currentForegroundPackage)
        assertNotNull(vm.currentSessionStartTime)

        // Verify initial state is available without crashing
        val initialApp = vm.currentForegroundApp.value
        assertNotNull(initialApp)
    }

    @Test
    fun appResourceMonitor_queriesStatsWithoutExceptions() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val monitor = com.example.service.AppResourceMonitor.getInstance(context)

        val stats = monitor.queryCurrentResourceStats()
        assertNotNull(stats)
        assertTrue(stats.cpuTimeMillis >= 0L)
        assertTrue(stats.appUptimeMillis > 0L)
        assertTrue(stats.burnRatePerHourPercent >= 0.0f)
        assertTrue(stats.temperatureCelsius >= 0.0f)
        assertNotNull(stats.efficiencyRating)
        assertNotNull(stats.batteryHealth)
        assertNotNull(stats.plugType)

        // Test formatting helpers
        val formattedCpuShort = com.example.service.AppResourceMonitor.formatCpuTime(450L)
        assertEquals("450 ms", formattedCpuShort)

        val formattedCpuLong = com.example.service.AppResourceMonitor.formatCpuTime(1500L)
        assertTrue(formattedCpuLong.contains("s"))

        val formattedUptime = com.example.service.AppResourceMonitor.formatUptime(65000L)
        assertTrue(formattedUptime.contains("m"))

        val tips = monitor.getOptimizationTips(stats)
        assertTrue(tips.isNotEmpty())
        assertTrue(tips.any { it.title.contains("Accessibility") })
    }

    @Test
    fun personaViewModel_exposesAppResourceStatsAndTips() {
        val application = ApplicationProvider.getApplicationContext<Application>()
        val vm = com.example.ui.PersonaViewModel(application)

        assertNotNull(vm.appResourceStats.value)
        assertTrue(vm.appResourceStats.value.appUptimeMillis > 0L)

        vm.refreshResourceStats()
        assertNotNull(vm.appResourceStats.value)

        val tips = vm.getOptimizationTips(vm.appResourceStats.value)
        assertTrue(tips.isNotEmpty())
    }
}


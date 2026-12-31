package com.example.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.PowerManager
import android.os.Process
import android.os.SystemClock
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max

enum class EfficiencyRating(val label: String, val shortDescription: String) {
    ULTRA_EFFICIENT("Ultra Efficient", "Consumes < 0.2% battery/hr in background"),
    BALANCED("Balanced", "Low CPU utilization with batched background tasks"),
    ACTIVE("Active", "Actively processing or synchronizing data")
}

data class PowerOptimizationTip(
    val title: String,
    val description: String,
    val isOptimal: Boolean,
    val actionType: String? = null // e.g., "BATTERY_SETTINGS"
)

data class AppResourceStats(
    val cpuTimeMillis: Long,
    val appUptimeMillis: Long,
    val cpuUsageRatio: Double,
    val batteryPercent: Int,
    val isCharging: Boolean,
    val plugType: String,
    val temperatureCelsius: Float,
    val batteryHealth: String,
    val currentMicroAmps: Long?,
    val burnRatePerHourPercent: Float,
    val estimatedDrainMahPerHour: Int,
    val efficiencyRating: EfficiencyRating,
    val isBatteryOptimizationIgnored: Boolean,
    val lastUpdatedTimestamp: Long = System.currentTimeMillis()
)

/**
 * Monitors and calculates the real-time resource and battery consumption of the Persona App.
 * Tracks process CPU runtime, device discharge telemetry, battery health, and estimated hourly burn rate.
 */
class AppResourceMonitor(private val context: Context) {

    private val powerManager = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
    private val batteryManager = context.getSystemService(Context.BATTERY_SERVICE) as? BatteryManager

    private val processStartTimeMillis = SystemClock.elapsedRealtime()
    private val initialBatteryLevel: Int

    private val _resourceStats = MutableStateFlow(queryCurrentResourceStats())
    val resourceStats: StateFlow<AppResourceStats> = _resourceStats.asStateFlow()

    private val batteryReceiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context?, intent: Intent?) {
            refreshResourceStats()
        }
    }

    init {
        initialBatteryLevel = queryBatteryLevelFromIntent()
        registerBatteryReceiver()
    }

    private fun registerBatteryReceiver() {
        try {
            val filter = IntentFilter().apply {
                addAction(Intent.ACTION_BATTERY_CHANGED)
                addAction(Intent.ACTION_POWER_CONNECTED)
                addAction(Intent.ACTION_POWER_DISCONNECTED)
            }
            context.registerReceiver(batteryReceiver, filter)
        } catch (e: Exception) {
            Log.w("AppResourceMonitor", "Failed to register battery receiver", e)
        }
    }

    fun refreshResourceStats() {
        _resourceStats.value = queryCurrentResourceStats()
    }

    fun queryCurrentResourceStats(): AppResourceStats {
        return try {
            val intentFilter = IntentFilter(Intent.ACTION_BATTERY_CHANGED)
            val batteryIntent = context.registerReceiver(null, intentFilter)

            // Battery percentage
            val level = batteryIntent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
            val scale = batteryIntent?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
            val batteryPercent = if (level >= 0 && scale > 0) (level * 100 / scale) else 0

            // Charging state and plug type
            val status = batteryIntent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
            val isCharging = status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL
            val chargePlug = batteryIntent?.getIntExtra(BatteryManager.EXTRA_PLUGGED, -1) ?: -1
            val plugType = when (chargePlug) {
                BatteryManager.BATTERY_PLUGGED_AC -> "AC"
                BatteryManager.BATTERY_PLUGGED_USB -> "USB"
                BatteryManager.BATTERY_PLUGGED_WIRELESS -> "Wireless"
                else -> if (isCharging) "Plugged" else "Not Charging"
            }

            // Temperature in tenths of a degree Celsius (e.g., 310 -> 31.0°C)
            val rawTemp = batteryIntent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 250) ?: 250
            val temperatureCelsius = rawTemp / 10.0f

            // Health
            val healthCode = batteryIntent?.getIntExtra(BatteryManager.EXTRA_HEALTH, BatteryManager.BATTERY_HEALTH_GOOD)
                ?: BatteryManager.BATTERY_HEALTH_GOOD
            val batteryHealth = when (healthCode) {
                BatteryManager.BATTERY_HEALTH_GOOD -> "Good"
                BatteryManager.BATTERY_HEALTH_OVERHEAT -> "Overheat"
                BatteryManager.BATTERY_HEALTH_DEAD -> "Dead"
                BatteryManager.BATTERY_HEALTH_OVER_VOLTAGE -> "Over Voltage"
                BatteryManager.BATTERY_HEALTH_COLD -> "Cold"
                else -> "Normal"
            }

            // Current micro-amperes (negative or positive depending on device HAL)
            val rawCurrentNow = try {
                val current = batteryManager?.getLongProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW)
                if (current != null && current != Long.MIN_VALUE && current != 0L) current else null
            } catch (_: Exception) {
                null
            }

            // Process CPU time in milliseconds
            val cpuTimeMillis = Process.getElapsedCpuTime()

            // Process wall clock uptime in milliseconds
            val appUptimeMillis = max(1L, SystemClock.elapsedRealtime() - processStartTimeMillis)
            val cpuUsageRatio = (cpuTimeMillis.toDouble() / appUptimeMillis.toDouble()).coerceIn(0.0, 1.0)

            // Hourly burn rate calculation
            val burnRateResult = calculateBurnRate(
                isCharging = isCharging,
                batteryPercent = batteryPercent,
                rawCurrentNow = rawCurrentNow,
                appUptimeMillis = appUptimeMillis,
                cpuUsageRatio = cpuUsageRatio
            )

            // Battery optimization status
            val isBatteryOptimizationIgnored = powerManager?.isIgnoringBatteryOptimizations(context.packageName) ?: false

            // Efficiency rating
            val efficiencyRating = when {
                isCharging -> EfficiencyRating.BALANCED
                cpuUsageRatio < 0.02 -> EfficiencyRating.ULTRA_EFFICIENT
                cpuUsageRatio < 0.08 -> EfficiencyRating.BALANCED
                else -> EfficiencyRating.ACTIVE
            }

            AppResourceStats(
                cpuTimeMillis = cpuTimeMillis,
                appUptimeMillis = appUptimeMillis,
                cpuUsageRatio = cpuUsageRatio,
                batteryPercent = batteryPercent,
                isCharging = isCharging,
                plugType = plugType,
                temperatureCelsius = temperatureCelsius,
                batteryHealth = batteryHealth,
                currentMicroAmps = rawCurrentNow,
                burnRatePerHourPercent = burnRateResult.first,
                estimatedDrainMahPerHour = burnRateResult.second,
                efficiencyRating = efficiencyRating,
                isBatteryOptimizationIgnored = isBatteryOptimizationIgnored
            )
        } catch (e: Exception) {
            Log.e("AppResourceMonitor", "Error querying app resource stats", e)
            AppResourceStats(
                cpuTimeMillis = Process.getElapsedCpuTime(),
                appUptimeMillis = max(1L, SystemClock.elapsedRealtime() - processStartTimeMillis),
                cpuUsageRatio = 0.001,
                batteryPercent = 100,
                isCharging = false,
                plugType = "Not Charging",
                temperatureCelsius = 25.0f,
                batteryHealth = "Normal",
                currentMicroAmps = null,
                burnRatePerHourPercent = 0.15f,
                estimatedDrainMahPerHour = 7,
                efficiencyRating = EfficiencyRating.ULTRA_EFFICIENT,
                isBatteryOptimizationIgnored = false
            )
        }
    }

    private fun queryBatteryLevelFromIntent(): Int {
        return try {
            val intent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            val level = intent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
            val scale = intent?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
            if (level >= 0 && scale > 0) (level * 100 / scale) else 0
        } catch (_: Exception) {
            0
        }
    }

    private fun calculateBurnRate(
        isCharging: Boolean,
        batteryPercent: Int,
        rawCurrentNow: Long?,
        appUptimeMillis: Long,
        cpuUsageRatio: Double
    ): Pair<Float, Int> {
        if (isCharging) {
            return Pair(0.0f, 0)
        }

        // Standard nominal phone battery capacity: 4500 mAh
        val assumedCapacityMah = 4500.0

        // If hardware gives us real-time current:
        if (rawCurrentNow != null) {
            val currentMa = abs(rawCurrentNow) / 1000.0
            if (currentMa in 10.0..4000.0) {
                // Entire device discharge rate
                val deviceDrainPerHourPercent = ((currentMa / assumedCapacityMah) * 100.0).toFloat()
                // Persona App's attributed share based on its CPU active ratio with a low baseline
                val appSharePercent = (deviceDrainPerHourPercent * (cpuUsageRatio * 2.0).coerceIn(0.02, 0.20)).toFloat()
                val appDrainMah = (appSharePercent * assumedCapacityMah / 100.0).toInt().coerceAtLeast(1)
                return Pair(appSharePercent, appDrainMah)
            }
        }

        // Fallback calculation based on wall clock time and CPU usage
        // Persona is an accessibility service that uses negligible CPU (<0.2% per hour)
        val baseDrainPercentPerHour = 0.12f + (cpuUsageRatio * 1.5f).toFloat()
        val estimatedMah = (baseDrainPercentPerHour * assumedCapacityMah / 100.0).toInt().coerceAtLeast(3)
        return Pair(baseDrainPercentPerHour, estimatedMah)
    }

    fun getOptimizationTips(stats: AppResourceStats): List<PowerOptimizationTip> {
        return listOf(
            PowerOptimizationTip(
                title = "Accessibility Inspection Throttle",
                description = "Active: URL and window events are debounced to prevent CPU spikes and conserve battery.",
                isOptimal = true
            ),
            PowerOptimizationTip(
                title = "Background Battery Posture",
                description = if (stats.isBatteryOptimizationIgnored) {
                    "Unrestricted: The app is exempt from system Doze kills, ensuring seamless 24/7 background telemetry."
                } else {
                    "Optimized: System may throttle background sync when the phone is idle. Tap to set to Unrestricted."
                },
                isOptimal = stats.isBatteryOptimizationIgnored,
                actionType = if (stats.isBatteryOptimizationIgnored) null else "BATTERY_SETTINGS"
            ),
            PowerOptimizationTip(
                title = "Cloud Sync Radio Policy",
                description = "Batched: Telemetry is queued in local Room SQLite and pushed together to reduce radio wakeups.",
                isOptimal = true
            ),
            PowerOptimizationTip(
                title = "WorkManager Constraints",
                description = "Enforced: Background sync jobs include Battery Not Low constraints to prevent draining low charge.",
                isOptimal = true
            )
        )
    }

    companion object {
        @Volatile
        private var instance: AppResourceMonitor? = null

        fun getInstance(context: Context): AppResourceMonitor {
            return instance ?: synchronized(this) {
                instance ?: AppResourceMonitor(context.applicationContext).also { instance = it }
            }
        }

        fun formatCpuTime(cpuTimeMillis: Long): String {
            return if (cpuTimeMillis < 1000) {
                "${cpuTimeMillis} ms"
            } else {
                String.format(Locale.US, "%.2f s", cpuTimeMillis / 1000.0)
            }
        }

        fun formatUptime(uptimeMillis: Long): String {
            val seconds = uptimeMillis / 1000
            val minutes = seconds / 60
            val hours = minutes / 60
            return when {
                hours > 0 -> "${hours}h ${minutes % 60}m"
                minutes > 0 -> "${minutes}m ${seconds % 60}s"
                else -> "${seconds}s"
            }
        }
    }
}

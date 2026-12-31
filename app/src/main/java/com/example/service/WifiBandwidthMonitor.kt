package com.example.service

import android.app.usage.NetworkStatsManager
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.TrafficStats
import android.net.wifi.WifiInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.net.Inet4Address
import java.util.Calendar
import java.util.Locale

enum class BandwidthWindow(val label: String, val shortLabel: String) {
    TODAY("Today", "Today"),
    SEVEN_DAYS("Last 7 Days", "7D"),
    THIRTY_DAYS("Last 30 Days", "30D")
}

data class ThroughputSample(
    val rxBytesPerSec: Long,
    val txBytesPerSec: Long,
    val timestampMs: Long = System.currentTimeMillis()
)

data class WifiConnectionDetails(
    val isConnectedToWifi: Boolean = false,
    val isWifiEnabled: Boolean = false,
    val ssid: String? = null,
    val bssid: String? = null,
    val rssiDbm: Int = -127,
    val signalLevel: Int = 0, // 0..4
    val signalQualityLabel: String = "Offline",
    val linkSpeedMbps: Int = 0,
    val rxLinkSpeedMbps: Int? = null,
    val txLinkSpeedMbps: Int? = null,
    val frequencyMhz: Int = 0,
    val bandLabel: String = "—",
    val channel: Int? = null,
    val ipAddress: String? = null,
    val gateway: String? = null,
    val dnsServers: List<String> = emptyList(),
    val securityTypeLabel: String = "—",
    val downstreamCapacityKbps: Int = 0,
    val upstreamCapacityKbps: Int = 0,
    val isMetered: Boolean = false
)

data class WifiBandwidthUsage(
    val window: BandwidthWindow = BandwidthWindow.TODAY,
    val rxBytes: Long = 0L,
    val txBytes: Long = 0L,
    val hasUsagePermission: Boolean = false,
    val isDeviceSinceBootFallback: Boolean = false,
    val windowStartMs: Long = 0L,
    val windowEndMs: Long = 0L
) {
    val totalBytes: Long get() = (rxBytes + txBytes).coerceAtLeast(0L)
}

data class WifiManagementState(
    val connection: WifiConnectionDetails = WifiConnectionDetails(),
    val usage: WifiBandwidthUsage = WifiBandwidthUsage(),
    val currentRxBytesPerSec: Long = 0L,
    val currentTxBytesPerSec: Long = 0L,
    val sessionRxBytes: Long = 0L,
    val sessionTxBytes: Long = 0L,
    val samples: List<ThroughputSample> = emptyList(),
    val lastUpdatedMs: Long = System.currentTimeMillis()
) {
    val sessionTotalBytes: Long get() = (sessionRxBytes + sessionTxBytes).coerceAtLeast(0L)
}

/**
 * Monitors real connected Wi-Fi metadata, link properties, historical Wi-Fi bandwidth
 * via NetworkStatsManager (when Usage Access is granted), and live Rx/Tx throughput
 * via TrafficStats.
 */
class WifiBandwidthMonitor(private val context: Context) {

    private val connectivityManager =
        context.applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
    private val wifiManager =
        context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
    private val networkStatsManager =
        context.applicationContext.getSystemService(Context.NETWORK_STATS_SERVICE) as? NetworkStatsManager

    private val _selectedWindow = MutableStateFlow(BandwidthWindow.TODAY)
    val selectedWindow: StateFlow<BandwidthWindow> = _selectedWindow.asStateFlow()

    private val _state = MutableStateFlow(WifiManagementState())
    val state: StateFlow<WifiManagementState> = _state.asStateFlow()

    private var lastSampleRxBytes: Long = -1L
    private var lastSampleTxBytes: Long = -1L
    private var lastSampleTimeMs: Long = 0L
    private var baselineSessionRxBytes: Long = -1L
    private var baselineSessionTxBytes: Long = -1L
    private val sampleHistory = ArrayDeque<ThroughputSample>()

    fun setWindow(window: BandwidthWindow) {
        if (_selectedWindow.value != window) {
            _selectedWindow.value = window
        }
    }

    suspend fun refresh(window: BandwidthWindow = _selectedWindow.value) = withContext(Dispatchers.IO) {
        _selectedWindow.value = window
        val connection = queryWifiDetails()
        val usage = queryBandwidthUsage(window)
        val now = System.currentTimeMillis()
        val current = _state.value
        _state.value = current.copy(
            connection = connection,
            usage = usage,
            lastUpdatedMs = now
        )
    }

    fun sampleThroughputTick() {
        val rawRx = TrafficStats.getTotalRxBytes()
        val rawTx = TrafficStats.getTotalTxBytes()
        val now = System.currentTimeMillis()

        if (rawRx < 0L || rawTx < 0L) {
            // TrafficStats unsupported on this kernel/device
            return
        }

        if (baselineSessionRxBytes < 0L || baselineSessionTxBytes < 0L) {
            baselineSessionRxBytes = rawRx
            baselineSessionTxBytes = rawTx
        }

        val sessionRx = (rawRx - baselineSessionRxBytes).coerceAtLeast(0L)
        val sessionTx = (rawTx - baselineSessionTxBytes).coerceAtLeast(0L)

        var rxRate = 0L
        var txRate = 0L
        if (lastSampleRxBytes >= 0L && lastSampleTxBytes >= 0L && lastSampleTimeMs > 0L) {
            val elapsedMs = (now - lastSampleTimeMs).coerceAtLeast(250L)
            val deltaRx = (rawRx - lastSampleRxBytes).coerceAtLeast(0L)
            val deltaTx = (rawTx - lastSampleTxBytes).coerceAtLeast(0L)
            rxRate = (deltaRx * 1000L) / elapsedMs
            txRate = (deltaTx * 1000L) / elapsedMs

            synchronized(sampleHistory) {
                sampleHistory.addLast(ThroughputSample(rxRate, txRate, now))
                while (sampleHistory.size > MAX_SAMPLES) {
                    sampleHistory.removeFirst()
                }
            }
        }

        lastSampleRxBytes = rawRx
        lastSampleTxBytes = rawTx
        lastSampleTimeMs = now

        val historyCopy = synchronized(sampleHistory) { sampleHistory.toList() }
        val current = _state.value
        _state.value = current.copy(
            currentRxBytesPerSec = rxRate,
            currentTxBytesPerSec = txRate,
            sessionRxBytes = sessionRx,
            sessionTxBytes = sessionTx,
            samples = historyCopy
        )
    }

    fun resetSessionCounters() {
        val rawRx = TrafficStats.getTotalRxBytes()
        val rawTx = TrafficStats.getTotalTxBytes()
        if (rawRx >= 0L && rawTx >= 0L) {
            baselineSessionRxBytes = rawRx
            baselineSessionTxBytes = rawTx
        }
        synchronized(sampleHistory) {
            sampleHistory.clear()
        }
        val current = _state.value
        _state.value = current.copy(
            currentRxBytesPerSec = 0L,
            currentTxBytesPerSec = 0L,
            sessionRxBytes = 0L,
            sessionTxBytes = 0L,
            samples = emptyList()
        )
    }

    fun queryWifiDetails(): WifiConnectionDetails {
        return try {
            val isWifiEnabled = wifiManager?.isWifiEnabled == true
            val cm = connectivityManager
                ?: return WifiConnectionDetails(isWifiEnabled = isWifiEnabled)
            val activeNetwork = cm.activeNetwork
                ?: return WifiConnectionDetails(isWifiEnabled = isWifiEnabled)
            val caps = cm.getNetworkCapabilities(activeNetwork)
                ?: return WifiConnectionDetails(isWifiEnabled = isWifiEnabled)

            val isWifiTransport = caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
            if (!isWifiTransport) {
                return WifiConnectionDetails(
                    isConnectedToWifi = false,
                    isWifiEnabled = isWifiEnabled
                )
            }

            val wifiInfo = extractWifiInfo(caps)
            val rawSsid = wifiInfo?.ssid
            val ssid = if (!rawSsid.isNullOrBlank() && rawSsid != "<unknown ssid>") {
                rawSsid.removeSurrounding("\"")
            } else {
                null
            }

            val rawBssid = wifiInfo?.bssid
            val bssid = if (!rawBssid.isNullOrBlank() && rawBssid != "02:00:00:00:00:00") {
                rawBssid.uppercase(Locale.US)
            } else {
                null
            }

            val rssi = wifiInfo?.rssi ?: -127
            val signalLevel = calculateSignalLevel(rssi)
            val linkSpeed = wifiInfo?.linkSpeed ?: 0
            val frequency = wifiInfo?.frequency ?: 0

            val rxLinkSpeed = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                wifiInfo?.rxLinkSpeedMbps?.takeIf { it > 0 }
            } else {
                null
            }
            val txLinkSpeed = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                wifiInfo?.txLinkSpeedMbps?.takeIf { it > 0 }
            } else {
                null
            }

            val securityLabel = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                formatSecurityType(wifiInfo?.currentSecurityType)
            } else {
                "—"
            }

            val linkProps = cm.getLinkProperties(activeNetwork)
            val ipv4 = linkProps?.linkAddresses
                ?.mapNotNull { it.address as? Inet4Address }
                ?.firstOrNull()
                ?.hostAddress
                ?: formatLegacyIpAddress(wifiInfo)

            val gateway = linkProps?.routes
                ?.firstOrNull { it.isDefaultRoute && it.gateway is Inet4Address }
                ?.gateway
                ?.hostAddress

            val dnsServers = linkProps?.dnsServers
                ?.mapNotNull { it.hostAddress }
                ?.take(2)
                ?: emptyList()

            val isMetered = !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)

            WifiConnectionDetails(
                isConnectedToWifi = true,
                isWifiEnabled = isWifiEnabled,
                ssid = ssid,
                bssid = bssid,
                rssiDbm = rssi,
                signalLevel = signalLevel,
                signalQualityLabel = signalQualityLabel(rssi),
                linkSpeedMbps = linkSpeed,
                rxLinkSpeedMbps = rxLinkSpeed,
                txLinkSpeedMbps = txLinkSpeed,
                frequencyMhz = frequency,
                bandLabel = formatFrequencyBand(frequency),
                channel = frequencyToChannel(frequency),
                ipAddress = ipv4,
                gateway = gateway,
                dnsServers = dnsServers,
                securityTypeLabel = securityLabel,
                downstreamCapacityKbps = caps.linkDownstreamBandwidthKbps.coerceAtLeast(0),
                upstreamCapacityKbps = caps.linkUpstreamBandwidthKbps.coerceAtLeast(0),
                isMetered = isMetered
            )
        } catch (e: Exception) {
            Log.e("WifiBandwidthMonitor", "Error querying Wi-Fi details", e)
            WifiConnectionDetails()
        }
    }

    @Suppress("DEPRECATION")
    private fun extractWifiInfo(caps: NetworkCapabilities): WifiInfo? {
        val fromCaps = caps.transportInfo as? WifiInfo
        if (fromCaps != null && !fromCaps.ssid.isNullOrBlank() && fromCaps.ssid != "<unknown ssid>") {
            return fromCaps
        }
        return try {
            wifiManager?.connectionInfo ?: fromCaps
        } catch (_: Exception) {
            fromCaps
        }
    }

    @Suppress("DEPRECATION")
    private fun formatLegacyIpAddress(wifiInfo: WifiInfo?): String? {
        val ip = wifiInfo?.ipAddress ?: return null
        if (ip == 0) return null
        return String.format(
            Locale.US,
            "%d.%d.%d.%d",
            ip and 0xff,
            ip shr 8 and 0xff,
            ip shr 16 and 0xff,
            ip shr 24 and 0xff
        )
    }

    @Suppress("DEPRECATION")
    fun queryBandwidthUsage(window: BandwidthWindow): WifiBandwidthUsage {
        val endMs = System.currentTimeMillis()
        val startMs = computeWindowStartMillis(window, endMs)
        val hasPermission = UsageStatsHelper.hasUsageStatsPermission(context)

        if (hasPermission && networkStatsManager != null) {
            return try {
                val bucket = networkStatsManager.querySummaryForDevice(
                    ConnectivityManager.TYPE_WIFI,
                    null,
                    startMs,
                    endMs
                )
                WifiBandwidthUsage(
                    window = window,
                    rxBytes = bucket.rxBytes.coerceAtLeast(0L),
                    txBytes = bucket.txBytes.coerceAtLeast(0L),
                    hasUsagePermission = true,
                    isDeviceSinceBootFallback = false,
                    windowStartMs = startMs,
                    windowEndMs = endMs
                )
            } catch (e: SecurityException) {
                Log.w("WifiBandwidthMonitor", "Usage stats permission missing for NetworkStatsManager", e)
                trafficStatsFallback(window, hasPermission = false, startMs = startMs, endMs = endMs)
            } catch (e: Exception) {
                Log.e("WifiBandwidthMonitor", "Failed querying NetworkStatsManager", e)
                trafficStatsFallback(window, hasPermission = hasPermission, startMs = startMs, endMs = endMs)
            }
        }

        return trafficStatsFallback(window, hasPermission = hasPermission, startMs = startMs, endMs = endMs)
    }

    private fun trafficStatsFallback(
        window: BandwidthWindow,
        hasPermission: Boolean,
        startMs: Long,
        endMs: Long
    ): WifiBandwidthUsage {
        val totalRx = TrafficStats.getTotalRxBytes().takeIf { it >= 0L } ?: 0L
        val totalTx = TrafficStats.getTotalTxBytes().takeIf { it >= 0L } ?: 0L
        val mobileRx = TrafficStats.getMobileRxBytes().takeIf { it >= 0L } ?: 0L
        val mobileTx = TrafficStats.getMobileTxBytes().takeIf { it >= 0L } ?: 0L
        val wifiApproxRx = (totalRx - mobileRx).coerceAtLeast(0L)
        val wifiApproxTx = (totalTx - mobileTx).coerceAtLeast(0L)

        return WifiBandwidthUsage(
            window = window,
            rxBytes = wifiApproxRx,
            txBytes = wifiApproxTx,
            hasUsagePermission = hasPermission,
            isDeviceSinceBootFallback = true,
            windowStartMs = startMs,
            windowEndMs = endMs
        )
    }

    companion object {
        private const val MAX_SAMPLES = 32
        private const val ONE_DAY_MS = 24L * 60L * 60L * 1000L

        @Volatile
        private var instance: WifiBandwidthMonitor? = null

        fun getInstance(context: Context): WifiBandwidthMonitor {
            return instance ?: synchronized(this) {
                instance ?: WifiBandwidthMonitor(context.applicationContext).also { instance = it }
            }
        }

        fun computeWindowStartMillis(window: BandwidthWindow, nowMs: Long = System.currentTimeMillis()): Long {
            return when (window) {
                BandwidthWindow.TODAY -> {
                    Calendar.getInstance().apply {
                        timeInMillis = nowMs
                        set(Calendar.HOUR_OF_DAY, 0)
                        set(Calendar.MINUTE, 0)
                        set(Calendar.SECOND, 0)
                        set(Calendar.MILLISECOND, 0)
                    }.timeInMillis
                }
                BandwidthWindow.SEVEN_DAYS -> nowMs - (7L * ONE_DAY_MS)
                BandwidthWindow.THIRTY_DAYS -> nowMs - (30L * ONE_DAY_MS)
            }
        }

        fun calculateSignalLevel(rssiDbm: Int): Int {
            return when {
                rssiDbm <= -100 -> 0
                rssiDbm >= -55 -> 4
                rssiDbm >= -67 -> 3
                rssiDbm >= -76 -> 2
                else -> 1
            }
        }

        fun signalQualityLabel(rssiDbm: Int): String {
            return when {
                rssiDbm <= -100 -> "No signal"
                rssiDbm >= -55 -> "Excellent"
                rssiDbm >= -67 -> "Good"
                rssiDbm >= -76 -> "Fair"
                else -> "Weak"
            }
        }

        fun formatFrequencyBand(frequencyMhz: Int): String {
            return when (frequencyMhz) {
                in 2400..2500 -> "2.4 GHz"
                in 4900..5900 -> "5 GHz"
                in 5925..7125 -> "6 GHz"
                else -> "—"
            }
        }

        fun frequencyToChannel(frequencyMhz: Int): Int? {
            return when {
                frequencyMhz == 2484 -> 14
                frequencyMhz in 2412..2472 -> (frequencyMhz - 2407) / 5
                frequencyMhz in 5170..5825 -> (frequencyMhz - 5000) / 5
                frequencyMhz in 5955..7115 -> (frequencyMhz - 5950) / 5
                else -> null
            }
        }

        fun formatSecurityType(type: Int?): String {
            return when (type) {
                WifiInfo.SECURITY_TYPE_OPEN -> "Open"
                WifiInfo.SECURITY_TYPE_WEP -> "WEP"
                WifiInfo.SECURITY_TYPE_PSK -> "WPA2-PSK"
                WifiInfo.SECURITY_TYPE_EAP -> "WPA2-Enterprise"
                WifiInfo.SECURITY_TYPE_SAE -> "WPA3-SAE"
                WifiInfo.SECURITY_TYPE_OWE -> "Enhanced Open"
                WifiInfo.SECURITY_TYPE_EAP_WPA3_ENTERPRISE,
                WifiInfo.SECURITY_TYPE_EAP_WPA3_ENTERPRISE_192_BIT -> "WPA3-Enterprise"
                else -> "—"
            }
        }

        fun formatBytes(bytes: Long): String {
            val safe = bytes.coerceAtLeast(0L)
            return when {
                safe < 1024L -> "$safe B"
                safe < 1024L * 1024L -> String.format(Locale.US, "%.1f KB", safe / 1024.0)
                safe < 1024L * 1024L * 1024L -> String.format(Locale.US, "%.1f MB", safe / (1024.0 * 1024.0))
                else -> String.format(Locale.US, "%.2f GB", safe / (1024.0 * 1024.0 * 1024.0))
            }
        }

        fun formatSpeed(bytesPerSec: Long): String {
            val safe = bytesPerSec.coerceAtLeast(0L)
            return when {
                safe < 1024L -> "$safe B/s"
                safe < 1024L * 1024L -> String.format(Locale.US, "%.1f KB/s", safe / 1024.0)
                else -> String.format(Locale.US, "%.2f MB/s", safe / (1024.0 * 1024.0))
            }
        }
    }
}

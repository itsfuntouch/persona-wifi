package com.example.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.WifiInfo
import android.net.wifi.WifiManager
import android.os.BatteryManager
import android.os.Build
import android.util.Log
import com.example.data.local.UserSettingsManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class NetworkSource(val label: String) {
    WIFI("Wi-Fi"),
    CELLULAR("Mobile Data"),
    ETHERNET("Ethernet"),
    OFFLINE("Offline")
}

data class NetworkStatus(
    val source: NetworkSource,
    val label: String,
    val isConnected: Boolean,
    val wifiSsid: String? = null
)

data class BatteryStatus(
    val percent: Int,
    val isCharging: Boolean,
    val plugType: String,
    val lastChargeTimestamp: Long
)

/**
 * Monitors hardware battery/charging state, Wi-Fi SSID, and network source in real time.
 */
class DeviceStatusMonitor(private val context: Context) {

    private val userSettings = UserSettingsManager.getInstance(context)
    private val connectivityManager = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager

    private val _batteryStatus = MutableStateFlow(queryCurrentBatteryStatus())
    val batteryStatus: StateFlow<BatteryStatus> = _batteryStatus.asStateFlow()

    private val _networkStatus = MutableStateFlow(queryCurrentNetworkStatus())
    val networkStatus: StateFlow<NetworkStatus> = _networkStatus.asStateFlow()

    /**
     * Callback invoked whenever battery/charging state or network connectivity changes,
     * enabling friction-free real-time sync directly to Cloud Firestore.
     */
    var onStatusChangedListener: (() -> Unit)? = null

    private val batteryReceiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context?, intent: Intent?) {
            refreshBatteryStatus()
        }
    }

    private val networkCallback = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        object : ConnectivityManager.NetworkCallback(FLAG_INCLUDE_LOCATION_INFO) {
            override fun onAvailable(network: Network) {
                refreshNetworkStatus()
            }

            override fun onLost(network: Network) {
                refreshNetworkStatus()
            }

            override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
                refreshNetworkStatus()
            }
        }
    } else {
        object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                refreshNetworkStatus()
            }

            override fun onLost(network: Network) {
                refreshNetworkStatus()
            }

            override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
                refreshNetworkStatus()
            }
        }
    }

    init {
        registerBatteryReceiver()
        registerNetworkCallback()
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
            Log.w("DeviceStatusMonitor", "Failed to register battery receiver", e)
        }
    }

    private fun registerNetworkCallback() {
        try {
            val request = NetworkRequest.Builder()
                .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .build()
            connectivityManager?.registerNetworkCallback(request, networkCallback)
        } catch (e: Exception) {
            Log.w("DeviceStatusMonitor", "Failed to register network callback", e)
        }
    }

    fun refresh() {
        refreshBatteryStatus()
        refreshNetworkStatus()
    }

    private fun refreshBatteryStatus() {
        val updated = queryCurrentBatteryStatus()
        val old = _batteryStatus.value
        if (old.percent != updated.percent || old.isCharging != updated.isCharging || old.plugType != updated.plugType) {
            _batteryStatus.value = updated
            onStatusChangedListener?.invoke()
        }
    }

    private fun refreshNetworkStatus() {
        val updated = queryCurrentNetworkStatus()
        val old = _networkStatus.value
        if (old.source != updated.source || old.isConnected != updated.isConnected || old.wifiSsid != updated.wifiSsid) {
            _networkStatus.value = updated
            onStatusChangedListener?.invoke()
        }
    }

    fun queryCurrentBatteryStatus(): BatteryStatus {
        return try {
            val intentFilter = IntentFilter(Intent.ACTION_BATTERY_CHANGED)
            val batteryIntent = context.registerReceiver(null, intentFilter)

            val level = batteryIntent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
            val scale = batteryIntent?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
            val percent = if (level >= 0 && scale > 0) (level * 100 / scale) else 0

            val status = batteryIntent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
            val isCharging = status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL

            val chargePlug = batteryIntent?.getIntExtra(BatteryManager.EXTRA_PLUGGED, -1) ?: -1
            val plugType = when (chargePlug) {
                BatteryManager.BATTERY_PLUGGED_AC -> "AC"
                BatteryManager.BATTERY_PLUGGED_USB -> "USB"
                BatteryManager.BATTERY_PLUGGED_WIRELESS -> "Wireless"
                else -> if (isCharging) "Plugged" else "Not Charging"
            }

            if (isCharging) {
                userSettings.updateLastChargeTimestamp(System.currentTimeMillis())
            }

            val lastCharge = userSettings.lastChargeTimestamp.value

            BatteryStatus(
                percent = percent,
                isCharging = isCharging,
                plugType = plugType,
                lastChargeTimestamp = lastCharge
            )
        } catch (e: Exception) {
            Log.e("DeviceStatusMonitor", "Error querying battery status", e)
            BatteryStatus(
                percent = 0,
                isCharging = false,
                plugType = "Unknown",
                lastChargeTimestamp = userSettings.lastChargeTimestamp.value
            )
        }
    }

    fun queryCurrentNetworkStatus(): NetworkStatus {
        return try {
            val cm = connectivityManager ?: return NetworkStatus(NetworkSource.OFFLINE, "Offline", false, null)
            val activeNetwork = cm.activeNetwork ?: return NetworkStatus(NetworkSource.OFFLINE, "Offline", false, null)
            val caps = cm.getNetworkCapabilities(activeNetwork) ?: return NetworkStatus(NetworkSource.OFFLINE, "Offline", false, null)

            val hasInternet = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            if (!hasInternet) {
                return NetworkStatus(NetworkSource.OFFLINE, "Offline", false, null)
            }

            when {
                caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> {
                    val ssid = extractConnectedWifiSsid(caps)
                    val label = if (!ssid.isNullOrBlank()) "Wi-Fi • $ssid" else "Wi-Fi"
                    NetworkStatus(NetworkSource.WIFI, label, isConnected = true, wifiSsid = ssid)
                }
                caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> {
                    NetworkStatus(NetworkSource.CELLULAR, "Mobile Data", isConnected = true, wifiSsid = null)
                }
                caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> {
                    NetworkStatus(NetworkSource.ETHERNET, "Ethernet", isConnected = true, wifiSsid = null)
                }
                else -> {
                    NetworkStatus(NetworkSource.WIFI, "Connected", isConnected = true, wifiSsid = null)
                }
            }
        } catch (e: Exception) {
            Log.e("DeviceStatusMonitor", "Error querying network status", e)
            NetworkStatus(NetworkSource.OFFLINE, "Offline", false, null)
        }
    }

    private fun extractConnectedWifiSsid(caps: NetworkCapabilities): String? {
        return try {
            var ssid: String? = null

            // Method 1: TransportInfo (Android 10+)
            val wifiInfo = caps.transportInfo as? WifiInfo
            val rawSsid = wifiInfo?.ssid
            if (!rawSsid.isNullOrBlank() && rawSsid != "<unknown ssid>") {
                ssid = rawSsid.removeSurrounding("\"")
            }

            // Method 2: WifiManager fallback
            if (ssid.isNullOrBlank() || ssid == "<unknown ssid>") {
                val wifiManager = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
                val fallbackInfo = wifiManager?.connectionInfo
                val fallbackRaw = fallbackInfo?.ssid
                if (!fallbackRaw.isNullOrBlank() && fallbackRaw != "<unknown ssid>") {
                    ssid = fallbackRaw.removeSurrounding("\"")
                }
            }

            if (ssid.isNullOrBlank() || ssid == "<unknown ssid>") null else ssid
        } catch (e: Exception) {
            Log.d("DeviceStatusMonitor", "Could not extract wifi ssid: ${e.message}")
            null
        }
    }

    companion object {
        @Volatile
        private var instance: DeviceStatusMonitor? = null

        fun getInstance(context: Context): DeviceStatusMonitor {
            return instance ?: synchronized(this) {
                instance ?: DeviceStatusMonitor(context.applicationContext).also { instance = it }
            }
        }
    }
}

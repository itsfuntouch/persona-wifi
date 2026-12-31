package com.example.data.local

import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Manages persisted user settings such as username / ID and device timestamps.
 */
class UserSettingsManager(context: Context) {

    private val prefs: SharedPreferences = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val _userName = MutableStateFlow(loadUserName())
    val userName: StateFlow<String> = _userName.asStateFlow()

    private val _lastChargeTimestamp = MutableStateFlow(loadLastChargeTimestamp())
    val lastChargeTimestamp: StateFlow<Long> = _lastChargeTimestamp.asStateFlow()

    private val _lastAppOpenTimestamp = MutableStateFlow(loadLastAppOpenTimestamp())
    val lastAppOpenTimestamp: StateFlow<Long> = _lastAppOpenTimestamp.asStateFlow()

    private val _wifiOnlySync = MutableStateFlow(prefs.getBoolean(KEY_WIFI_ONLY_SYNC, false))
    val wifiOnlySync: StateFlow<Boolean> = _wifiOnlySync.asStateFlow()

    private val _wifiDataCapGb = MutableStateFlow(prefs.getInt(KEY_WIFI_DATA_CAP_GB, 0))
    val wifiDataCapGb: StateFlow<Int> = _wifiDataCapGb.asStateFlow()

    private fun loadUserName(): String {
        val saved = prefs.getString(KEY_USER_NAME, null)
        if (!saved.isNullOrBlank()) return saved
        // Default username derived from device model or fallback
        val defaultName = "User-${Build.MODEL.replace(" ", "").take(6).uppercase()}"
        prefs.edit().putString(KEY_USER_NAME, defaultName).apply()
        return defaultName
    }

    fun setUserName(name: String) {
        val trimmed = name.trim()
        if (trimmed.isNotEmpty()) {
            prefs.edit().putString(KEY_USER_NAME, trimmed).apply()
            _userName.value = trimmed
        }
    }

    private fun loadLastChargeTimestamp(): Long {
        return prefs.getLong(KEY_LAST_CHARGE_TIME, System.currentTimeMillis())
    }

    fun updateLastChargeTimestamp(timestamp: Long) {
        prefs.edit().putLong(KEY_LAST_CHARGE_TIME, timestamp).apply()
        _lastChargeTimestamp.value = timestamp
    }

    private fun loadLastAppOpenTimestamp(): Long {
        val saved = prefs.getLong(KEY_LAST_APP_OPEN_TIME, 0L)
        return if (saved > 0L) {
            saved
        } else {
            val now = System.currentTimeMillis()
            prefs.edit().putLong(KEY_LAST_APP_OPEN_TIME, now).apply()
            now
        }
    }

    fun recordAppOpened(timestamp: Long = System.currentTimeMillis()) {
        prefs.edit().putLong(KEY_LAST_APP_OPEN_TIME, timestamp).apply()
        _lastAppOpenTimestamp.value = timestamp
    }

    fun setWifiOnlySync(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_WIFI_ONLY_SYNC, enabled).apply()
        _wifiOnlySync.value = enabled
    }

    fun setWifiDataCapGb(capGb: Int) {
        val safe = capGb.coerceAtLeast(0)
        prefs.edit().putInt(KEY_WIFI_DATA_CAP_GB, safe).apply()
        _wifiDataCapGb.value = safe
    }

    companion object {
        private const val PREFS_NAME = "persona_user_settings"
        private const val KEY_USER_NAME = "pref_user_name"
        private const val KEY_LAST_CHARGE_TIME = "pref_last_charge_time"
        private const val KEY_LAST_APP_OPEN_TIME = "pref_last_app_open_time"
        private const val KEY_WIFI_ONLY_SYNC = "pref_wifi_only_sync"
        private const val KEY_WIFI_DATA_CAP_GB = "pref_wifi_data_cap_gb"

        @Volatile
        private var instance: UserSettingsManager? = null

        fun getInstance(context: Context): UserSettingsManager {
            return instance ?: synchronized(this) {
                instance ?: UserSettingsManager(context.applicationContext).also { instance = it }
            }
        }
    }
}

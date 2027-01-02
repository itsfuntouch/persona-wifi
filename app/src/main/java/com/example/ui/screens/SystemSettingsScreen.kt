package com.example.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.AccountCircle
import androidx.compose.material.icons.outlined.Badge
import androidx.compose.material.icons.outlined.BatterySaver
import androidx.compose.material.icons.outlined.BatteryStd
import androidx.compose.material.icons.outlined.CloudDone
import androidx.compose.material.icons.outlined.NotificationsActive
import androidx.compose.material.icons.outlined.PauseCircleOutline
import androidx.compose.material.icons.outlined.PhoneAndroid
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Security
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.outlined.Speed
import androidx.compose.material.icons.outlined.Sync
import androidx.compose.material.icons.outlined.Thermostat
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.Wifi
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.service.AccessibilityHealthHelper
import com.example.service.AccessibilityHealthSnapshot
import com.example.service.AccessibilityServiceState
import com.example.service.AppResourceMonitor
import com.example.service.AppResourceStats
import com.example.ui.components.MinimalCard
import com.example.ui.components.MinimalHairline
import com.example.ui.components.MinimalSectionHeader
import com.example.ui.components.MinimalSettingsRow
import com.example.ui.components.MinimalStatusDot
import com.example.ui.theme.MonoFontFamily
import java.util.Locale

@Composable
fun SystemSettingsScreen(
    userName: String,
    userEmail: String?,
    isSignedIn: Boolean,
    isSyncing: Boolean,
    lastSyncLabel: String?,
    isAccessibilityOk: Boolean,
    isUsageAccessOk: Boolean,
    isBatteryOptimizationsIgnored: Boolean,
    isLocationOk: Boolean,
    isNotificationAccessOk: Boolean = false,
    accessibilityHealth: AccessibilityHealthSnapshot = AccessibilityHealthSnapshot(),
    deviceBrandLabel: String = "Android",
    resourceStats: AppResourceStats,
    onSignIn: () -> Unit,
    onSignOut: () -> Unit,
    onEditName: () -> Unit,
    onSyncNow: () -> Unit,
    onOpenAccessibilitySettings: () -> Unit,
    onOpenUsageAccessSettings: () -> Unit,
    onOpenNotificationAccessSettings: () -> Unit = {},
    onOpenBatteryOptimizationSettings: () -> Unit,
    onRequestLocationPermission: () -> Unit,
    onToggleKeepAliveGuard: (Boolean) -> Unit = {},
    onToggleHealthAlerts: (Boolean) -> Unit = {},
    onOpenOemPersistenceGuide: () -> Unit = {},
    onOpenUnusedAppSettings: () -> Unit = {},
    onRunHealthCheck: () -> Unit = {},
    onOpenPowerTips: () -> Unit,
    onOpenOsBatteryStats: () -> Unit,
    onRefreshResourceStats: () -> Unit,
    onOpenDeviceAppSettings: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp)
    ) {
        // 1. Account & Sync
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            MinimalSectionHeader(title = "Account & Sync")
            MinimalCard(modifier = Modifier.testTag("account_box_card")) {
                MinimalSettingsRow(
                    title = userName,
                    subtitle = userEmail ?: "Not connected",
                    leadingIcon = if (isSignedIn) Icons.Outlined.CloudDone else Icons.Outlined.AccountCircle,
                    leadingTint = if (isSignedIn) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.onSurfaceVariant,
                    trailing = {
                        if (isSignedIn) {
                            OutlinedButton(
                                onClick = onSignOut,
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.testTag("account_sign_out_btn")
                            ) {
                                Text("Sign Out")
                            }
                        } else {
                            TextButton(
                                onClick = onSignIn,
                                modifier = Modifier.testTag("account_sign_in_btn")
                            ) {
                                Text("Sign In")
                            }
                        }
                    }
                )
                MinimalHairline(startIndent = true)
                MinimalSettingsRow(
                    title = "Username / Device ID",
                    subtitle = userName,
                    leadingIcon = Icons.Outlined.Badge,
                    onClick = onEditName,
                    modifier = Modifier.testTag("telemetry_name_row"),
                    trailing = {
                        Icon(
                            imageVector = Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                            contentDescription = "Edit username",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                )
                if (isSignedIn) {
                    MinimalHairline(startIndent = true)
                    MinimalSettingsRow(
                        title = "Cloud Sync",
                        subtitle = if (isSyncing) "Syncing records..."
                        else lastSyncLabel?.let { "Last synced at $it" } ?: "Ready to sync",
                        leadingIcon = Icons.Outlined.Sync,
                        onClick = if (isSyncing) null else onSyncNow,
                        trailing = {
                            if (isSyncing) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(18.dp),
                                    strokeWidth = 2.dp
                                )
                            } else {
                                TextButton(onClick = onSyncNow) {
                                    Text("Sync")
                                }
                            }
                        }
                    )
                }
            }
        }

        // 2. Permissions
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            MinimalSectionHeader(title = "Permissions")
            MinimalCard(modifier = Modifier.testTag("permissions_group_card")) {
                PermissionRow(
                    title = "Accessibility",
                    subtitle = when (accessibilityHealth.state) {
                        AccessibilityServiceState.ACTIVE -> "Connected and active"
                        AccessibilityServiceState.ENABLED_UNBOUND -> "Enabled, but unbound by system — tap to reset"
                        AccessibilityServiceState.DISABLED -> "Turned off — tap to enable"
                    },
                    icon = Icons.Outlined.Visibility,
                    isGranted = accessibilityHealth.state == AccessibilityServiceState.ACTIVE,
                    grantedText = "Active",
                    actionText = if (accessibilityHealth.state == AccessibilityServiceState.ENABLED_UNBOUND) "Repair" else "Enable",
                    rowTag = "perm_accessibility_card",
                    btnTag = "perm_accessibility_btn",
                    onClick = onOpenAccessibilitySettings
                )
                MinimalHairline(startIndent = true)
                PermissionRow(
                    title = "Usage Access",
                    subtitle = "App sessions & Wi-Fi bandwidth history",
                    icon = Icons.Outlined.Security,
                    isGranted = isUsageAccessOk,
                    grantedText = "Active",
                    rowTag = "perm_usage_card",
                    btnTag = "perm_usage_btn",
                    onClick = onOpenUsageAccessSettings
                )
                MinimalHairline(startIndent = true)
                PermissionRow(
                    title = "Notification Access",
                    subtitle = "Capture app alerts, contents & frequency",
                    icon = Icons.Outlined.NotificationsActive,
                    isGranted = isNotificationAccessOk,
                    grantedText = "Active",
                    rowTag = "perm_notification_card",
                    btnTag = "perm_notification_btn",
                    onClick = onOpenNotificationAccessSettings
                )
                MinimalHairline(startIndent = true)
                PermissionRow(
                    title = "Battery Optimization",
                    icon = Icons.Outlined.BatterySaver,
                    isGranted = isBatteryOptimizationsIgnored,
                    grantedText = "Unrestricted",
                    rowTag = "perm_battery_card",
                    btnTag = "perm_battery_btn",
                    onClick = onOpenBatteryOptimizationSettings
                )
                MinimalHairline(startIndent = true)
                PermissionRow(
                    title = "Wi-Fi Network Name",
                    subtitle = "Location permission for SSID readout",
                    icon = Icons.Outlined.Wifi,
                    isGranted = isLocationOk,
                    grantedText = "Granted",
                    rowTag = "perm_location_card",
                    btnTag = "perm_location_btn",
                    onClick = onRequestLocationPermission
                )
            }
        }

        // 2b. Service Persistence & Hardening
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                MinimalSectionHeader(
                    title = "Service Persistence",
                    modifier = Modifier.weight(1f)
                )
                IconButton(
                    onClick = onRunHealthCheck,
                    modifier = Modifier.testTag("run_health_check_btn")
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Refresh,
                        contentDescription = "Run persistence check",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
            MinimalCard(modifier = Modifier.testTag("service_persistence_card")) {
                val statusSubtitle = buildString {
                    append(
                        when (accessibilityHealth.state) {
                            AccessibilityServiceState.ACTIVE -> "Bound & monitored across screen-off"
                            AccessibilityServiceState.ENABLED_UNBOUND -> "OS killed binding — toggle off and on"
                            AccessibilityServiceState.DISABLED -> "Disabled in Accessibility settings"
                        }
                    )
                    if (!accessibilityHealth.lastDisconnectReason.isNullOrBlank() &&
                        accessibilityHealth.state != AccessibilityServiceState.ACTIVE
                    ) {
                        append(" · ")
                        append(AccessibilityHealthHelper.formatDisconnectReason(accessibilityHealth.lastDisconnectReason))
                    }
                }
                MinimalSettingsRow(
                    title = "Accessibility Health",
                    subtitle = statusSubtitle,
                    leadingIcon = Icons.Outlined.Shield,
                    leadingTint = when (accessibilityHealth.state) {
                        AccessibilityServiceState.ACTIVE -> MaterialTheme.colorScheme.primary
                        AccessibilityServiceState.ENABLED_UNBOUND -> MaterialTheme.colorScheme.error
                        AccessibilityServiceState.DISABLED -> MaterialTheme.colorScheme.tertiary
                    },
                    onClick = onOpenAccessibilitySettings,
                    modifier = Modifier.testTag("persistence_health_row"),
                    trailing = {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            MinimalStatusDot(
                                color = when (accessibilityHealth.state) {
                                    AccessibilityServiceState.ACTIVE -> MaterialTheme.colorScheme.primary
                                    AccessibilityServiceState.ENABLED_UNBOUND -> MaterialTheme.colorScheme.error
                                    AccessibilityServiceState.DISABLED -> MaterialTheme.colorScheme.tertiary
                                }
                            )
                            Text(
                                text = accessibilityHealth.state.label,
                                style = MaterialTheme.typography.labelMedium,
                                color = when (accessibilityHealth.state) {
                                    AccessibilityServiceState.ACTIVE -> MaterialTheme.colorScheme.primary
                                    AccessibilityServiceState.ENABLED_UNBOUND -> MaterialTheme.colorScheme.error
                                    AccessibilityServiceState.DISABLED -> MaterialTheme.colorScheme.tertiary
                                }
                            )
                        }
                    }
                )
                MinimalHairline(startIndent = true)
                MinimalSettingsRow(
                    title = "Keep-Alive Guard",
                    subtitle = if (accessibilityHealth.isGuardServiceEnabled) {
                        if (accessibilityHealth.isGuardServiceRunning) {
                            "Silent foreground service active"
                        } else {
                            "Enabled — starts when service runs"
                        }
                    } else {
                        "Off — OS may freeze service when screen locks"
                    },
                    leadingIcon = Icons.Outlined.BatterySaver,
                    leadingTint = if (accessibilityHealth.isGuardServiceEnabled) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    onClick = { onToggleKeepAliveGuard(!accessibilityHealth.isGuardServiceEnabled) },
                    modifier = Modifier.testTag("keep_alive_guard_row"),
                    trailing = {
                        Switch(
                            checked = accessibilityHealth.isGuardServiceEnabled,
                            onCheckedChange = onToggleKeepAliveGuard,
                            modifier = Modifier.testTag("keep_alive_guard_switch")
                        )
                    }
                )
                MinimalHairline(startIndent = true)
                MinimalSettingsRow(
                    title = "Disconnect Alerts",
                    subtitle = "Notify if Android disables or unbinds Accessibility",
                    leadingIcon = Icons.Outlined.NotificationsActive,
                    leadingTint = if (accessibilityHealth.isHealthAlertsEnabled) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    onClick = { onToggleHealthAlerts(!accessibilityHealth.isHealthAlertsEnabled) },
                    modifier = Modifier.testTag("health_alerts_row"),
                    trailing = {
                        Switch(
                            checked = accessibilityHealth.isHealthAlertsEnabled,
                            onCheckedChange = onToggleHealthAlerts,
                            modifier = Modifier.testTag("health_alerts_switch")
                        )
                    }
                )
                MinimalHairline(startIndent = true)
                MinimalSettingsRow(
                    title = "$deviceBrandLabel Background Rules",
                    subtitle = "Autostart, never sleeping & lock in Recents",
                    leadingIcon = Icons.Outlined.PhoneAndroid,
                    onClick = onOpenOemPersistenceGuide,
                    modifier = Modifier.testTag("oem_persistence_guide_row"),
                    trailing = {
                        Icon(
                            imageVector = Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                            contentDescription = "Open brand background guide",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                )
                MinimalHairline(startIndent = true)
                MinimalSettingsRow(
                    title = "Unused-App Hibernation",
                    subtitle = "Turn off 'Pause app activity if unused'",
                    leadingIcon = Icons.Outlined.PauseCircleOutline,
                    onClick = onOpenUnusedAppSettings,
                    modifier = Modifier.testTag("unused_app_hibernation_row"),
                    trailing = {
                        Icon(
                            imageVector = Icons.AutoMirrored.Outlined.OpenInNew,
                            contentDescription = "Open unused app settings",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                )
            }
        }

        // 3. Power & Diagnostics
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                MinimalSectionHeader(
                    title = "Power & Diagnostics",
                    modifier = Modifier.weight(1f)
                )
                IconButton(
                    onClick = onRefreshResourceStats,
                    modifier = Modifier.testTag("refresh_resource_stats_btn")
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Refresh,
                        contentDescription = "Refresh power stats",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }

            MinimalCard(modifier = Modifier.testTag("resource_battery_card")) {
                MinimalSettingsRow(
                    title = "CPU Runtime",
                    subtitle = "Uptime ${AppResourceMonitor.formatUptime(resourceStats.appUptimeMillis)}",
                    leadingIcon = Icons.Outlined.Speed,
                    monoSubtitle = true,
                    modifier = Modifier.testTag("metric_cpu_row"),
                    trailing = {
                        Text(
                            text = AppResourceMonitor.formatCpuTime(resourceStats.cpuTimeMillis),
                            style = MaterialTheme.typography.bodySmall.copy(
                                fontFamily = MonoFontFamily,
                                fontWeight = FontWeight.SemiBold
                            ),
                            modifier = Modifier.testTag("metric_cpu_value")
                        )
                    }
                )
                MinimalHairline(startIndent = true)
                MinimalSettingsRow(
                    title = "Hourly Burn Rate",
                    subtitle = if (resourceStats.isCharging) "Plugged in" else "Background energy draw",
                    leadingIcon = Icons.Outlined.BatteryStd,
                    modifier = Modifier.testTag("metric_burn_rate_row"),
                    trailing = {
                        Text(
                            text = if (resourceStats.isCharging) "0.0%/hr"
                            else "${String.format(Locale.US, "%.2f", resourceStats.burnRatePerHourPercent)}%/hr",
                            style = MaterialTheme.typography.bodySmall.copy(
                                fontFamily = MonoFontFamily,
                                fontWeight = FontWeight.SemiBold
                            ),
                            color = if (resourceStats.isCharging) MaterialTheme.colorScheme.tertiary
                            else MaterialTheme.colorScheme.primary,
                            modifier = Modifier.testTag("metric_burn_rate_value")
                        )
                    }
                )
                MinimalHairline(startIndent = true)
                MinimalSettingsRow(
                    title = "Battery Health",
                    subtitle = resourceStats.batteryHealth,
                    leadingIcon = Icons.Outlined.Thermostat,
                    modifier = Modifier.testTag("metric_health_row"),
                    trailing = {
                        Text(
                            text = "${String.format(Locale.US, "%.1f", resourceStats.temperatureCelsius)}°C",
                            style = MaterialTheme.typography.bodySmall.copy(
                                fontFamily = MonoFontFamily,
                                fontWeight = FontWeight.SemiBold
                            ),
                            modifier = Modifier.testTag("metric_health_value")
                        )
                    }
                )
                MinimalHairline()
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    TextButton(
                        onClick = onOpenPowerTips,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("resource_tips_btn")
                    ) {
                        Text("Power Tips")
                    }
                    TextButton(
                        onClick = onOpenOsBatteryStats,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("system_battery_stats_btn")
                    ) {
                        Text("OS Stats")
                        Spacer(modifier = Modifier.width(4.dp))
                        Icon(
                            imageVector = Icons.AutoMirrored.Outlined.OpenInNew,
                            contentDescription = null,
                            modifier = Modifier.size(14.dp)
                        )
                    }
                }
            }
        }

        // 4. General App Info
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            MinimalSectionHeader(title = "App")
            MinimalCard(modifier = Modifier.testTag("app_general_card")) {
                MinimalSettingsRow(
                    title = "Device App Settings",
                    subtitle = "Storage, notifications, and app info",
                    leadingIcon = Icons.Outlined.Settings,
                    onClick = onOpenDeviceAppSettings,
                    modifier = Modifier.testTag("open_system_settings_btn"),
                    trailing = {
                        Icon(
                            imageVector = Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                            contentDescription = "Open device app settings",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                )
            }
        }

        Text(
            text = "Settings Services · Syncs to Cloud Firestore",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
            modifier = Modifier
                .align(Alignment.CenterHorizontally)
                .padding(vertical = 8.dp)
        )

        Spacer(modifier = Modifier.height(8.dp))
    }
}

@Composable
private fun PermissionRow(
    title: String,
    icon: ImageVector,
    isGranted: Boolean,
    grantedText: String,
    rowTag: String,
    btnTag: String,
    onClick: () -> Unit,
    subtitle: String? = null,
    actionText: String = "Enable"
) {
    MinimalSettingsRow(
        title = title,
        subtitle = subtitle,
        leadingIcon = icon,
        leadingTint = if (isGranted) MaterialTheme.colorScheme.primary
        else MaterialTheme.colorScheme.onSurfaceVariant,
        onClick = if (isGranted) null else onClick,
        modifier = Modifier.testTag(rowTag),
        trailing = {
            if (isGranted) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    MinimalStatusDot(color = MaterialTheme.colorScheme.primary)
                    Text(
                        text = grantedText,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            } else {
                TextButton(
                    onClick = onClick,
                    modifier = Modifier.testTag(btnTag)
                ) {
                    Text(actionText)
                }
            }
        }
    )
}

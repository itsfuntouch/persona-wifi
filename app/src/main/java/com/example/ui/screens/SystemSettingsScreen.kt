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
import androidx.compose.material.icons.outlined.HelpOutline
import androidx.compose.material.icons.outlined.PhoneAndroid
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Security
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Speed
import androidx.compose.material.icons.outlined.Sync
import androidx.compose.material.icons.outlined.Thermostat
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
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
import com.example.service.AppResourceMonitor
import com.example.service.AppResourceStats
import com.example.ui.components.MinimalCard
import com.example.ui.components.MinimalHairline
import com.example.ui.components.MinimalSectionHeader
import com.example.ui.components.MinimalSettingsRow
import com.example.ui.components.MinimalStatusDot
import com.example.ui.theme.MonoFontFamily
import com.example.util.DeviceBrand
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
    resourceStats: AppResourceStats,
    isAppHidden: Boolean,
    detectedBrand: DeviceBrand,
    onSignIn: () -> Unit,
    onSignOut: () -> Unit,
    onEditName: () -> Unit,
    onSyncNow: () -> Unit,
    onOpenAccessibilitySettings: () -> Unit,
    onOpenUsageAccessSettings: () -> Unit,
    onOpenBatteryOptimizationSettings: () -> Unit,
    onRequestLocationPermission: () -> Unit,
    onOpenPowerTips: () -> Unit,
    onOpenOsBatteryStats: () -> Unit,
    onRefreshResourceStats: () -> Unit,
    onToggleAppHidden: (Boolean) -> Unit,
    onOpenOemSettings: () -> Unit,
    onOpenBrandGuide: () -> Unit,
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
                    icon = Icons.Outlined.Visibility,
                    isGranted = isAccessibilityOk,
                    grantedText = "Active",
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

        // 4. Visibility & General
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            MinimalSectionHeader(title = "Visibility & App")
            MinimalCard(modifier = Modifier.testTag("app_hide_status_card")) {
                MinimalSettingsRow(
                    title = "Hide App Icon",
                    subtitle = if (isAppHidden) "Hidden · Dial *#*#7377#*#* to open" else "Visible in launcher",
                    leadingIcon = if (isAppHidden) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                    onClick = { onToggleAppHidden(!isAppHidden) },
                    trailing = {
                        Switch(
                            checked = isAppHidden,
                            onCheckedChange = onToggleAppHidden,
                            modifier = Modifier.testTag("toggle_app_hide_btn")
                        )
                    }
                )
                MinimalHairline(startIndent = true)
                MinimalSettingsRow(
                    title = "${detectedBrand.displayName} Hiding",
                    subtitle = "${detectedBrand.skinName} · ${detectedBrand.featureLabel}",
                    leadingIcon = Icons.Outlined.PhoneAndroid,
                    onClick = onOpenOemSettings,
                    modifier = Modifier.testTag("oem_app_hide_card"),
                    trailing = {
                        IconButton(
                            onClick = onOpenBrandGuide,
                            modifier = Modifier.testTag("open_oem_guide_info_btn")
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.HelpOutline,
                                contentDescription = "Setup guide",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                )
                MinimalHairline(startIndent = true)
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
    subtitle: String? = null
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
                    Text("Enable")
                }
            }
        }
    )
}

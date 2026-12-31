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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.AccountCircle
import androidx.compose.material.icons.outlined.BatteryChargingFull
import androidx.compose.material.icons.outlined.BatteryStd
import androidx.compose.material.icons.outlined.CloudDone
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.outlined.Speed
import androidx.compose.material.icons.outlined.Sync
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material.icons.outlined.Wifi
import androidx.compose.material.icons.outlined.WifiOff
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.service.AppResourceMonitor
import com.example.service.AppResourceStats
import com.example.service.BatteryStatus
import com.example.service.NetworkSource
import com.example.service.NetworkStatus
import com.example.service.WifiBandwidthMonitor
import com.example.service.WifiManagementState
import com.example.ui.components.MinimalCard
import com.example.ui.components.MinimalHairline
import com.example.ui.components.MinimalSectionHeader
import com.example.ui.components.MinimalSettingsRow
import com.example.ui.components.MinimalStatusDot
import com.example.ui.components.SignalBarsIndicator
import com.example.ui.theme.MonoFontFamily

@Composable
fun OverviewScreen(
    userName: String,
    userEmail: String?,
    isSignedIn: Boolean,
    networkStatus: NetworkStatus,
    wifiState: WifiManagementState,
    batteryStatus: BatteryStatus,
    resourceStats: AppResourceStats,
    grantedPermissionsCount: Int,
    totalPermissionsCount: Int,
    isAppHidden: Boolean,
    wifiOnlySync: Boolean,
    lastSyncLabel: String?,
    onOpenWifiTab: () -> Unit,
    onOpenSystemTab: () -> Unit,
    onOpenAuth: () -> Unit,
    onEditName: () -> Unit,
    modifier: Modifier = Modifier
) {
    val connection = wifiState.connection
    val usage = wifiState.usage

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp)
    ) {
        // Minimal Profile Header Card
        MinimalCard(
            modifier = Modifier.testTag("overview_account_card"),
            onClick = { if (isSignedIn) onEditName() else onOpenAuth() }
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = if (isSignedIn) Icons.Outlined.CloudDone else Icons.Outlined.AccountCircle,
                    contentDescription = null,
                    tint = if (isSignedIn) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(22.dp)
                )
                Spacer(modifier = Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = userName,
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = userEmail ?: "Not signed in · Local only",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                TextButton(
                    onClick = { if (isSignedIn) onEditName() else onOpenAuth() },
                    modifier = Modifier.testTag(if (isSignedIn) "overview_edit_name_btn" else "overview_sign_in_btn")
                ) {
                    Text(
                        text = if (isSignedIn) "Edit" else "Sign in",
                        style = MaterialTheme.typography.labelLarge
                    )
                }
            }
        }

        // Primary Hero Card: Connected Wi-Fi & Bandwidth Used
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            MinimalSectionHeader(
                title = "Network",
                actionLabel = "Manage",
                onAction = onOpenWifiTab
            )
            MinimalCard(
                modifier = Modifier.testTag("overview_wifi_hero_card"),
                onClick = onOpenWifiTab
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = if (networkStatus.isConnected) Icons.Outlined.Wifi else Icons.Outlined.WifiOff,
                            contentDescription = null,
                            tint = if (connection.isConnectedToWifi) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(22.dp)
                        )
                        Spacer(modifier = Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = when {
                                    connection.isConnectedToWifi && !connection.ssid.isNullOrBlank() -> connection.ssid
                                    connection.isConnectedToWifi -> "Wi-Fi Connected"
                                    networkStatus.source == NetworkSource.CELLULAR -> "Mobile Data"
                                    networkStatus.source == NetworkSource.ETHERNET -> "Ethernet"
                                    else -> "Offline"
                                },
                                style = MaterialTheme.typography.titleMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                MinimalStatusDot(
                                    color = if (networkStatus.isConnected) MaterialTheme.colorScheme.primary
                                    else MaterialTheme.colorScheme.outline
                                )
                                Text(
                                    text = if (connection.isConnectedToWifi) {
                                        val parts = buildList {
                                            add(connection.signalQualityLabel)
                                            if (connection.bandLabel != "—") add(connection.bandLabel)
                                            if (connection.linkSpeedMbps > 0) add("${connection.linkSpeedMbps} Mbps")
                                        }
                                        parts.joinToString(" · ")
                                    } else if (networkStatus.isConnected) {
                                        "Connected · ${networkStatus.label}"
                                    } else {
                                        "No active internet connection"
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                        if (connection.isConnectedToWifi) {
                            Spacer(modifier = Modifier.width(8.dp))
                            SignalBarsIndicator(
                                level = connection.signalLevel,
                                isActive = true
                            )
                        }
                    }

                    MinimalHairline(modifier = Modifier.padding(horizontal = 0.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.Bottom,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = if (usage.isDeviceSinceBootFallback) {
                                    "Wi-Fi used since boot"
                                } else {
                                    "Wi-Fi used · ${usage.window.label}"
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                text = WifiBandwidthMonitor.formatBytes(usage.totalBytes),
                                style = MaterialTheme.typography.displaySmall.copy(
                                    fontFamily = MonoFontFamily,
                                    fontWeight = FontWeight.SemiBold
                                ),
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }

                        Column(
                            horizontalAlignment = Alignment.End,
                            verticalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            Text(
                                text = "↓ ${WifiBandwidthMonitor.formatBytes(usage.rxBytes)}",
                                style = MaterialTheme.typography.labelSmall.copy(fontFamily = MonoFontFamily),
                                color = MaterialTheme.colorScheme.primary
                            )
                            Text(
                                text = "↑ ${WifiBandwidthMonitor.formatBytes(usage.txBytes)}",
                                style = MaterialTheme.typography.labelSmall.copy(fontFamily = MonoFontFamily),
                                color = MaterialTheme.colorScheme.secondary
                            )
                        }
                    }
                }
            }
        }

        // Compact 2-column Telemetry Strip: Battery & Power
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            MinimalSectionHeader(title = "Device")
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                MinimalCard(
                    modifier = Modifier
                        .weight(1f)
                        .testTag("overview_battery_card"),
                    onClick = onOpenSystemTab
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                imageVector = if (batteryStatus.isCharging) {
                                    Icons.Outlined.BatteryChargingFull
                                } else {
                                    Icons.Outlined.BatteryStd
                                },
                                contentDescription = null,
                                tint = if (batteryStatus.isCharging) {
                                    MaterialTheme.colorScheme.tertiary
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = "Battery",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Text(
                            text = "${batteryStatus.percent}%",
                            style = MaterialTheme.typography.headlineSmall.copy(fontFamily = MonoFontFamily),
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = if (batteryStatus.isCharging) {
                                "Charging · ${batteryStatus.plugType}"
                            } else {
                                "Last charge ${formatLastChargeTime(batteryStatus.lastChargeTimestamp)}"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                MinimalCard(
                    modifier = Modifier
                        .weight(1f)
                        .testTag("overview_power_card"),
                    onClick = onOpenSystemTab
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Speed,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = "Efficiency",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Text(
                            text = if (resourceStats.isCharging) "Idle"
                            else resourceStats.efficiencyRating.label.split(" ").first(),
                            style = MaterialTheme.typography.headlineSmall,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "CPU ${AppResourceMonitor.formatCpuTime(resourceStats.cpuTimeMillis)}",
                            style = MaterialTheme.typography.bodySmall.copy(fontFamily = MonoFontFamily),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }

        // System Summary Checklist Card
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            MinimalSectionHeader(
                title = "Setup",
                actionLabel = "Settings",
                onAction = onOpenSystemTab
            )
            MinimalCard(modifier = Modifier.testTag("overview_setup_card")) {
                MinimalSettingsRow(
                    title = "Permissions",
                    subtitle = "$grantedPermissionsCount of $totalPermissionsCount active",
                    leadingIcon = Icons.Outlined.Shield,
                    leadingTint = if (grantedPermissionsCount == totalPermissionsCount) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.tertiary
                    },
                    onClick = onOpenSystemTab,
                    trailing = {
                        Icon(
                            imageVector = Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                            contentDescription = "Open settings",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                )
                MinimalHairline(startIndent = true)
                MinimalSettingsRow(
                    title = "Launcher Visibility",
                    subtitle = if (isAppHidden) "Hidden from drawer" else "Visible in launcher",
                    leadingIcon = if (isAppHidden) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                    onClick = onOpenSystemTab,
                    trailing = {
                        Icon(
                            imageVector = Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                            contentDescription = "Open visibility settings",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                )
                MinimalHairline(startIndent = true)
                MinimalSettingsRow(
                    title = "Sync Policy",
                    subtitle = buildString {
                        append(if (wifiOnlySync) "Wi-Fi only" else "Any network")
                        if (!lastSyncLabel.isNullOrBlank()) {
                            append(" · Last $lastSyncLabel")
                        }
                    },
                    leadingIcon = Icons.Outlined.Sync,
                    onClick = onOpenWifiTab,
                    trailing = {
                        Icon(
                            imageVector = Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                            contentDescription = "Open Wi-Fi preferences",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                )
            }
        }

        Spacer(modifier = Modifier.height(12.dp))
    }
}

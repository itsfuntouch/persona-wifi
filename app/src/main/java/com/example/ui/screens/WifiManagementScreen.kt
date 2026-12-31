package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.DataUsage
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.RestartAlt
import androidx.compose.material.icons.outlined.Speed
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.Wifi
import androidx.compose.material.icons.outlined.WifiOff
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.service.BandwidthWindow
import com.example.service.WifiBandwidthMonitor
import com.example.service.WifiConnectionDetails
import com.example.service.WifiManagementState
import com.example.ui.components.MinimalCard
import com.example.ui.components.MinimalHairline
import com.example.ui.components.MinimalSectionHeader
import com.example.ui.components.MinimalSegmentedControl
import com.example.ui.components.MinimalSettingsRow
import com.example.ui.components.MinimalStatusDot
import com.example.ui.components.SignalBarsIndicator
import com.example.ui.components.ThroughputSparkline
import com.example.ui.theme.MonoFontFamily
import kotlinx.coroutines.delay
import java.util.Locale

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun WifiManagementScreen(
    wifiState: WifiManagementState,
    selectedWindow: BandwidthWindow,
    isLocationGranted: Boolean,
    isUsageAccessGranted: Boolean,
    wifiOnlySync: Boolean,
    wifiDataCapGb: Int,
    onSelectWindow: (BandwidthWindow) -> Unit,
    onSampleThroughput: () -> Unit,
    onResetSession: () -> Unit,
    onRefresh: () -> Unit,
    onRequestLocationPermission: () -> Unit,
    onOpenUsageAccessSettings: () -> Unit,
    onOpenWifiPanel: () -> Unit,
    onOpenDataUsageSettings: () -> Unit,
    onToggleWifiOnlySync: (Boolean) -> Unit,
    onEditDataCap: () -> Unit,
    onCopyDetails: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    // Live throughput sampling loop active only while this screen is displayed
    LaunchedEffect(Unit) {
        onSampleThroughput()
        while (true) {
            delay(1000L)
            onSampleThroughput()
        }
    }

    val conn = wifiState.connection
    val usage = wifiState.usage

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp)
    ) {
        // 1. Connected Wi-Fi Network Hero
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                MinimalSectionHeader(
                    title = "Connected Wi-Fi",
                    modifier = Modifier.weight(1f)
                )
                IconButton(
                    onClick = onRefresh,
                    modifier = Modifier.testTag("wifi_refresh_btn")
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Refresh,
                        contentDescription = "Refresh Wi-Fi status",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }

            MinimalCard(modifier = Modifier.testTag("wifi_hero_card")) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .size(44.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(
                                    if (conn.isConnectedToWifi) MaterialTheme.colorScheme.primaryContainer
                                    else MaterialTheme.colorScheme.surfaceVariant
                                ),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = if (conn.isConnectedToWifi) Icons.Outlined.Wifi else Icons.Outlined.WifiOff,
                                contentDescription = null,
                                tint = if (conn.isConnectedToWifi) MaterialTheme.colorScheme.primary
                                else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(22.dp)
                            )
                        }

                        Spacer(modifier = Modifier.width(14.dp))

                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = when {
                                    conn.isConnectedToWifi && !conn.ssid.isNullOrBlank() -> conn.ssid
                                    conn.isConnectedToWifi -> "Wi-Fi Network"
                                    conn.isWifiEnabled -> "Not Connected"
                                    else -> "Wi-Fi Off"
                                },
                                style = MaterialTheme.typography.titleMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Spacer(modifier = Modifier.height(2.dp))
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                MinimalStatusDot(
                                    color = if (conn.isConnectedToWifi) MaterialTheme.colorScheme.primary
                                    else MaterialTheme.colorScheme.outline
                                )
                                Text(
                                    text = if (conn.isConnectedToWifi) {
                                        "${conn.signalQualityLabel} · ${conn.rssiDbm} dBm"
                                    } else if (conn.isWifiEnabled) {
                                        "Ready to connect"
                                    } else {
                                        "Turn on Wi-Fi in system settings"
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }

                        if (conn.isConnectedToWifi) {
                            SignalBarsIndicator(level = conn.signalLevel, isActive = true)
                        }
                    }

                    if (conn.isConnectedToWifi) {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            if (conn.bandLabel != "—") {
                                InfoPill(text = conn.bandLabel)
                            }
                            if (conn.linkSpeedMbps > 0) {
                                InfoPill(text = "${conn.linkSpeedMbps} Mbps", mono = true)
                            }
                            if (!conn.ipAddress.isNullOrBlank()) {
                                InfoPill(text = conn.ipAddress, mono = true)
                            }
                            InfoPill(text = if (conn.isMetered) "Metered" else "Unmetered")
                        }

                        if (conn.ssid.isNullOrBlank() && !isLocationGranted) {
                            MinimalHairline(modifier = Modifier.padding(horizontal = 0.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = "Grant location access to display the Wi-Fi network name.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.weight(1f)
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                TextButton(
                                    onClick = onRequestLocationPermission,
                                    modifier = Modifier.testTag("wifi_grant_ssid_btn")
                                ) {
                                    Text("Allow")
                                }
                            }
                        }
                    } else {
                        Button(
                            onClick = onOpenWifiPanel,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .testTag("wifi_empty_open_panel_btn")
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Outlined.OpenInNew,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Open Wi-Fi Settings")
                        }
                    }
                }
            }
        }

        // 2. Bandwidth Usage Card
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            MinimalSectionHeader(title = "Used Bandwidth")

            MinimalSegmentedControl(
                options = BandwidthWindow.entries,
                selected = selectedWindow,
                labelProvider = { it.shortLabel },
                testTagProvider = { "wifi_window_${it.name.lowercase(Locale.US)}" },
                onSelect = onSelectWindow
            )

            MinimalCard(modifier = Modifier.testTag("wifi_bandwidth_card")) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.Bottom,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = if (usage.isDeviceSinceBootFallback) {
                                    "Total Wi-Fi · Since Boot"
                                } else {
                                    "Total Wi-Fi · ${usage.window.label}"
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
                                color = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.testTag("wifi_total_bandwidth_value")
                            )
                        }

                        if (wifiDataCapGb > 0) {
                            val capBytes = wifiDataCapGb.toLong() * 1024L * 1024L * 1024L
                            val pct = ((usage.totalBytes.toDouble() / capBytes.toDouble()) * 100.0).toInt()
                            Text(
                                text = "$pct% of ${wifiDataCapGb} GB",
                                style = MaterialTheme.typography.labelSmall.copy(fontFamily = MonoFontFamily),
                                color = when {
                                    pct >= 100 -> MaterialTheme.colorScheme.error
                                    pct >= 80 -> MaterialTheme.colorScheme.tertiary
                                    else -> MaterialTheme.colorScheme.onSurfaceVariant
                                }
                            )
                        }
                    }

                    // Download / Upload Proportional Split Bar
                    val totalSafe = usage.totalBytes.coerceAtLeast(1L).toFloat()
                    val rxFraction = if (usage.totalBytes > 0L) (usage.rxBytes.toFloat() / totalSafe).coerceIn(0f, 1f) else 0.5f
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(6.dp)
                            .clip(RoundedCornerShape(3.dp))
                            .background(MaterialTheme.colorScheme.surfaceVariant)
                    ) {
                        if (usage.totalBytes > 0L) {
                            if (rxFraction > 0f) {
                                Box(
                                    modifier = Modifier
                                        .weight(rxFraction.coerceAtLeast(0.01f))
                                        .height(6.dp)
                                        .background(MaterialTheme.colorScheme.primary)
                                )
                            }
                            val txFraction = (1f - rxFraction)
                            if (txFraction > 0f) {
                                Box(
                                    modifier = Modifier
                                        .weight(txFraction.coerceAtLeast(0.01f))
                                        .height(6.dp)
                                        .background(MaterialTheme.colorScheme.secondary)
                                )
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        BandwidthMetricPair(
                            label = "Download",
                            value = WifiBandwidthMonitor.formatBytes(usage.rxBytes),
                            dotColor = MaterialTheme.colorScheme.primary
                        )
                        BandwidthMetricPair(
                            label = "Upload",
                            value = WifiBandwidthMonitor.formatBytes(usage.txBytes),
                            dotColor = MaterialTheme.colorScheme.secondary,
                            alignEnd = true
                        )
                    }

                    if (wifiDataCapGb > 0) {
                        val capBytes = wifiDataCapGb.toLong() * 1024L * 1024L * 1024L
                        val progress = (usage.totalBytes.toFloat() / capBytes.toFloat()).coerceIn(0f, 1f)
                        val barColor = when {
                            progress >= 1f -> MaterialTheme.colorScheme.error
                            progress >= 0.8f -> MaterialTheme.colorScheme.tertiary
                            else -> MaterialTheme.colorScheme.primary
                        }
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            MinimalHairline(modifier = Modifier.padding(horizontal = 0.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "Alert Limit",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Text(
                                    text = "${WifiBandwidthMonitor.formatBytes(usage.totalBytes)} / $wifiDataCapGb GB",
                                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = MonoFontFamily),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            LinearProgressIndicator(
                                progress = { progress },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(5.dp)
                                    .clip(RoundedCornerShape(3.dp)),
                                color = barColor,
                                trackColor = MaterialTheme.colorScheme.surfaceVariant
                            )
                        }
                    }

                    if (!isUsageAccessGranted || usage.isDeviceSinceBootFallback) {
                        MinimalHairline(modifier = Modifier.padding(horizontal = 0.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = "Enable Usage Access for exact Today / 7D / 30D Wi-Fi history.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.weight(1f)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            TextButton(
                                onClick = onOpenUsageAccessSettings,
                                modifier = Modifier.testTag("wifi_grant_usage_access_btn")
                            ) {
                                Text("Enable")
                            }
                        }
                    }
                }
            }
        }

        // 3. Live Throughput Card
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            MinimalSectionHeader(
                title = "Live Throughput",
                actionLabel = "Reset",
                onAction = onResetSession
            )
            MinimalCard(modifier = Modifier.testTag("wifi_throughput_card")) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        BandwidthMetricPair(
                            label = "Down speed",
                            value = WifiBandwidthMonitor.formatSpeed(wifiState.currentRxBytesPerSec),
                            dotColor = MaterialTheme.colorScheme.primary
                        )
                        BandwidthMetricPair(
                            label = "Up speed",
                            value = WifiBandwidthMonitor.formatSpeed(wifiState.currentTxBytesPerSec),
                            dotColor = MaterialTheme.colorScheme.secondary,
                            alignEnd = true
                        )
                    }

                    ThroughputSparkline(
                        samples = wifiState.samples,
                        downloadColor = MaterialTheme.colorScheme.primary,
                        uploadColor = MaterialTheme.colorScheme.secondary
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "Session ${WifiBandwidthMonitor.formatBytes(wifiState.sessionTotalBytes)}",
                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = MonoFontFamily),
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        val capDownMbps = conn.downstreamCapacityKbps / 1000
                        val capUpMbps = conn.upstreamCapacityKbps / 1000
                        if (capDownMbps > 0 || capUpMbps > 0) {
                            Text(
                                text = "Cap ↓${capDownMbps} ↑${capUpMbps} Mbps",
                                style = MaterialTheme.typography.labelSmall.copy(fontFamily = MonoFontFamily),
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }

        // 4. Connection Details
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            MinimalSectionHeader(title = "Connection Details")
            MinimalCard(modifier = Modifier.testTag("wifi_details_card")) {
                val freqValue = if (conn.frequencyMhz > 0) {
                    val chPart = conn.channel?.let { " · Ch $it" } ?: ""
                    "${conn.frequencyMhz} MHz$chPart"
                } else "—"

                val speedValue = when {
                    conn.rxLinkSpeedMbps != null && conn.txLinkSpeedMbps != null ->
                        "↓${conn.rxLinkSpeedMbps} / ↑${conn.txLinkSpeedMbps} Mbps"
                    conn.linkSpeedMbps > 0 -> "${conn.linkSpeedMbps} Mbps"
                    else -> "—"
                }

                DetailRow(label = "Status", value = if (conn.isConnectedToWifi) "Connected" else "Disconnected")
                MinimalHairline()
                DetailRow(label = "Signal", value = if (conn.isConnectedToWifi) "${conn.rssiDbm} dBm (${conn.signalQualityLabel})" else "—", mono = true)
                MinimalHairline()
                DetailRow(label = "Frequency", value = freqValue, mono = true)
                MinimalHairline()
                DetailRow(label = "Link Speed", value = speedValue, mono = true)
                MinimalHairline()
                DetailRow(label = "IP Address", value = conn.ipAddress ?: "—", mono = true)
                MinimalHairline()
                DetailRow(label = "Gateway", value = conn.gateway ?: "—", mono = true)
                if (conn.dnsServers.isNotEmpty()) {
                    MinimalHairline()
                    DetailRow(label = "DNS", value = conn.dnsServers.joinToString(", "), mono = true)
                }
                if (conn.securityTypeLabel != "—") {
                    MinimalHairline()
                    DetailRow(label = "Security", value = conn.securityTypeLabel)
                }
                if (!conn.bssid.isNullOrBlank()) {
                    MinimalHairline()
                    DetailRow(label = "BSSID", value = conn.bssid, mono = true)
                }
            }
        }

        // 5. Controls & Preferences
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            MinimalSectionHeader(title = "Wi-Fi Settings")
            MinimalCard(modifier = Modifier.testTag("wifi_controls_card")) {
                MinimalSettingsRow(
                    title = "Wi-Fi Only Sync",
                    subtitle = if (wifiOnlySync) "Uploads pause on mobile data" else "Syncs on Wi-Fi or mobile data",
                    leadingIcon = Icons.Outlined.Speed,
                    trailing = {
                        Switch(
                            checked = wifiOnlySync,
                            onCheckedChange = onToggleWifiOnlySync,
                            modifier = Modifier.testTag("wifi_only_sync_switch")
                        )
                    }
                )
                MinimalHairline(startIndent = true)
                MinimalSettingsRow(
                    title = "Bandwidth Alert Limit",
                    subtitle = if (wifiDataCapGb > 0) "Notify threshold at $wifiDataCapGb GB" else "Off · No cap set",
                    leadingIcon = Icons.Outlined.Tune,
                    onClick = onEditDataCap,
                    modifier = Modifier.testTag("wifi_data_cap_row"),
                    trailing = {
                        Text(
                            text = if (wifiDataCapGb > 0) "${wifiDataCapGb} GB" else "Off",
                            style = MaterialTheme.typography.labelMedium.copy(fontFamily = MonoFontFamily),
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                )
                MinimalHairline(startIndent = true)
                MinimalSettingsRow(
                    title = "System Wi-Fi Panel",
                    subtitle = "Switch networks or manage saved Wi-Fi",
                    leadingIcon = Icons.Outlined.Wifi,
                    onClick = onOpenWifiPanel,
                    modifier = Modifier.testTag("wifi_system_panel_row"),
                    trailing = {
                        Icon(
                            imageVector = Icons.AutoMirrored.Outlined.OpenInNew,
                            contentDescription = "Open Wi-Fi panel",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                )
                MinimalHairline(startIndent = true)
                MinimalSettingsRow(
                    title = "System Data Usage",
                    subtitle = "Per-app Wi-Fi and mobile statistics",
                    leadingIcon = Icons.Outlined.DataUsage,
                    onClick = onOpenDataUsageSettings,
                    modifier = Modifier.testTag("wifi_data_usage_settings_row"),
                    trailing = {
                        Icon(
                            imageVector = Icons.AutoMirrored.Outlined.OpenInNew,
                            contentDescription = "Open data usage settings",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                )
                MinimalHairline(startIndent = true)
                MinimalSettingsRow(
                    title = "Copy Network Summary",
                    subtitle = "SSID, IP, speed, and bandwidth usage",
                    leadingIcon = Icons.Outlined.ContentCopy,
                    onClick = { onCopyDetails(buildNetworkSummary(conn, wifiState)) },
                    modifier = Modifier.testTag("wifi_copy_summary_row")
                )
            }
        }

        // Quick Bottom Action Row
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            OutlinedButton(
                onClick = onResetSession,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .weight(1f)
                    .height(48.dp)
                    .testTag("wifi_reset_session_btn")
            ) {
                Icon(
                    imageVector = Icons.Outlined.RestartAlt,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text("Reset Session", maxLines = 1)
            }
            Button(
                onClick = onOpenWifiPanel,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .weight(1f)
                    .height(48.dp)
                    .testTag("wifi_manage_networks_btn")
            ) {
                Icon(
                    imageVector = Icons.Outlined.Wifi,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text("Networks", maxLines = 1)
            }
        }

        Spacer(modifier = Modifier.height(12.dp))
    }
}

@Composable
private fun InfoPill(
    text: String,
    mono: Boolean = false
) {
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Text(
            text = text,
            style = if (mono) {
                MaterialTheme.typography.labelSmall.copy(fontFamily = MonoFontFamily)
            } else {
                MaterialTheme.typography.labelSmall
            },
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
            maxLines = 1
        )
    }
}

@Composable
private fun BandwidthMetricPair(
    label: String,
    value: String,
    dotColor: androidx.compose.ui.graphics.Color,
    alignEnd: Boolean = false
) {
    Column(
        horizontalAlignment = if (alignEnd) Alignment.End else Alignment.Start,
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            MinimalStatusDot(color = dotColor)
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Text(
            text = value,
            style = MaterialTheme.typography.titleMedium.copy(
                fontFamily = MonoFontFamily,
                fontWeight = FontWeight.SemiBold
            ),
            color = MaterialTheme.colorScheme.onSurface
        )
    }
}

@Composable
private fun DetailRow(
    label: String,
    value: String,
    mono: Boolean = false
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(modifier = Modifier.width(16.dp))
        Text(
            text = value,
            style = if (mono) {
                MaterialTheme.typography.bodySmall.copy(
                    fontFamily = MonoFontFamily,
                    fontWeight = FontWeight.Medium
                )
            } else {
                MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium)
            },
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

private fun buildNetworkSummary(
    conn: WifiConnectionDetails,
    state: WifiManagementState
): String {
    return buildString {
        appendLine("Network: ${if (conn.isConnectedToWifi) conn.ssid ?: "Wi-Fi" else "Offline"}")
        if (conn.isConnectedToWifi) {
            appendLine("Signal: ${conn.rssiDbm} dBm (${conn.signalQualityLabel})")
            if (conn.bandLabel != "—") appendLine("Band: ${conn.bandLabel}")
            if (conn.linkSpeedMbps > 0) appendLine("Link Speed: ${conn.linkSpeedMbps} Mbps")
            conn.ipAddress?.let { appendLine("IP: $it") }
            conn.gateway?.let { appendLine("Gateway: $it") }
        }
        appendLine("Used (${state.usage.window.label}): ${WifiBandwidthMonitor.formatBytes(state.usage.totalBytes)}")
        append("Down: ${WifiBandwidthMonitor.formatBytes(state.usage.rxBytes)} / Up: ${WifiBandwidthMonitor.formatBytes(state.usage.txBytes)}")
    }
}

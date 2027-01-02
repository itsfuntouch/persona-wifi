package com.example

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Sync
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.Wifi
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.service.AccessibilityHealthHelper
import com.example.service.NotificationAccessHelper
import com.example.sync.SyncScheduler
import com.example.ui.PersonaViewModel
import com.example.ui.components.MinimalStatusDot
import com.example.ui.screens.EditNameDialog
import com.example.ui.screens.EmailPasswordAuthScreen
import com.example.ui.screens.OemPersistenceGuideDialog
import com.example.ui.screens.OverviewScreen
import com.example.ui.screens.ResourceOptimizationTipsDialog
import com.example.ui.screens.SystemSettingsScreen
import com.example.ui.screens.WifiDataCapDialog
import com.example.ui.screens.WifiManagementScreen
import com.example.ui.screens.openBatteryOptimizationRequest
import com.example.ui.screens.openBatteryUsageSettings
import com.example.ui.screens.openDataUsageSettings
import com.example.ui.screens.openWifiPanel
import com.example.ui.theme.MonoFontFamily
import com.example.ui.theme.MyApplicationTheme
import com.example.util.OemAppHideHelper
import com.example.util.OemBackgroundHelper
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private enum class AppDestination(
    val label: String,
    val title: String,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
    val testTag: String
) {
    OVERVIEW(
        label = "Overview",
        title = "Overview",
        selectedIcon = Icons.Filled.Home,
        unselectedIcon = Icons.Outlined.Home,
        testTag = "nav_overview"
    ),
    WIFI(
        label = "Wi-Fi",
        title = "Wi-Fi",
        selectedIcon = Icons.Filled.Wifi,
        unselectedIcon = Icons.Outlined.Wifi,
        testTag = "nav_wifi"
    ),
    SYSTEM(
        label = "Settings",
        title = "Settings",
        selectedIcon = Icons.Filled.Tune,
        unselectedIcon = Icons.Outlined.Tune,
        testTag = "nav_settings"
    )
}

class MainActivity : ComponentActivity() {

    private val viewModel: PersonaViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        SyncScheduler.schedulePeriodicSync(applicationContext)
        setContent {
            MyApplicationTheme {
                val snackbarHostState = remember { SnackbarHostState() }
                PersonaApp(
                    viewModel = viewModel,
                    snackbarHostState = snackbarHostState
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        viewModel.recordAppOpened()
        viewModel.refreshUsageStats()
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PersonaApp(
    viewModel: PersonaViewModel,
    snackbarHostState: SnackbarHostState
) {
    val context = LocalContext.current
    val clipboardManager = LocalClipboardManager.current
    val coroutineScope = rememberCoroutineScope()

    val currentUser by viewModel.currentUser.collectAsStateWithLifecycle()
    val userName by viewModel.userName.collectAsStateWithLifecycle()
    val isSyncing by viewModel.isSyncing.collectAsStateWithLifecycle()
    val lastSyncTimestamp by viewModel.lastSyncTimestamp.collectAsStateWithLifecycle()
    val batteryStatus by viewModel.batteryStatus.collectAsStateWithLifecycle()
    val networkStatus by viewModel.networkStatus.collectAsStateWithLifecycle()
    val resourceStats by viewModel.appResourceStats.collectAsStateWithLifecycle()
    val wifiState by viewModel.wifiState.collectAsStateWithLifecycle()
    val selectedBandwidthWindow by viewModel.selectedBandwidthWindow.collectAsStateWithLifecycle()
    val wifiOnlySync by viewModel.wifiOnlySync.collectAsStateWithLifecycle()
    val wifiDataCapGb by viewModel.wifiDataCapGb.collectAsStateWithLifecycle()
    val isNotificationListenerConnected by viewModel.isNotificationListenerConnected.collectAsStateWithLifecycle()
    val isNotificationAccessGranted by viewModel.isNotificationAccessGranted.collectAsStateWithLifecycle()

    val accessibilityHealth by viewModel.accessibilityHealth.collectAsStateWithLifecycle()
    val isAccessibilityConnected by viewModel.isServiceConnected.collectAsStateWithLifecycle()
    val isAccessibilityOk = isAccessibilityConnected || accessibilityHealth.isEnabledInSettings
    val isUsageAccessOk = viewModel.isUsageAccessGranted(context)
    val isNotificationAccessOk = isNotificationListenerConnected || isNotificationAccessGranted
    val isBatteryOptimizationsIgnored = viewModel.isBatteryOptimizationIgnored(context)
    val isLocationOk = viewModel.isLocationPermissionGranted(context)
    val grantedPermissionsCount = listOf(
        isAccessibilityOk,
        isUsageAccessOk,
        isNotificationAccessOk,
        isBatteryOptimizationsIgnored,
        isLocationOk
    ).count { it }

    val deviceBrand = remember { OemAppHideHelper.detectDeviceBrand() }
    val oemPersistenceGuide = remember(deviceBrand) { OemBackgroundHelper.getPersistenceGuide(deviceBrand) }

    var currentTab by rememberSaveable { mutableStateOf(AppDestination.OVERVIEW) }
    var showAuthDialog by remember { mutableStateOf(false) }
    var showEditNameDialog by remember { mutableStateOf(false) }
    var showResourceTipsDialog by remember { mutableStateOf(false) }
    var showDataCapDialog by remember { mutableStateOf(false) }
    var showOemGuideDialog by remember { mutableStateOf(false) }
    var nameInput by remember { mutableStateOf("") }

    val postNotificationsLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) {
        NotificationAccessHelper.openNotificationAccessSettings(context)
    }

    val openNotificationAccessWithDisplayPermission = {
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU &&
            androidx.core.content.ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) != android.content.pm.PackageManager.PERMISSION_GRANTED
        ) {
            postNotificationsLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            NotificationAccessHelper.openNotificationAccessSettings(context)
        }
    }

    val locationLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) {
        viewModel.refreshDeviceStatus()
    }

    val requestLocationPermission = {
        locationLauncher.launch(
            arrayOf(
                Manifest.permission.ACCESS_FINE_LOCATION,
                Manifest.permission.ACCESS_COARSE_LOCATION
            )
        )
    }

    val timeFormatter = remember { SimpleDateFormat("HH:mm", Locale.getDefault()) }
    val lastSyncLabel = remember(lastSyncTimestamp) {
        if (lastSyncTimestamp > 0L) timeFormatter.format(Date(lastSyncTimestamp)) else null
    }

    BackHandler(enabled = currentTab != AppDestination.OVERVIEW) {
        currentTab = AppDestination.OVERVIEW
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useRail = maxWidth >= 600.dp

        Scaffold(
            modifier = Modifier
                .fillMaxSize()
                .testTag("main_screen"),
            contentWindowInsets = WindowInsets.safeDrawing,
            containerColor = MaterialTheme.colorScheme.background,
            snackbarHost = { SnackbarHost(snackbarHostState) },
            topBar = {
                TopAppBar(
                    title = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            MinimalStatusDot(
                                color = if (networkStatus.isConnected) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.outline
                                }
                            )
                            Spacer(modifier = Modifier.width(10.dp))
                            Text(
                                text = if (currentTab == AppDestination.OVERVIEW) {
                                    stringResource(R.string.app_name)
                                } else {
                                    currentTab.title
                                },
                                style = MaterialTheme.typography.titleLarge
                            )
                        }
                    },
                    actions = {
                        if (currentUser != null) {
                            Surface(
                                onClick = { viewModel.triggerSyncNow() },
                                enabled = !isSyncing,
                                shape = RoundedCornerShape(10.dp),
                                color = MaterialTheme.colorScheme.surface,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                                modifier = Modifier
                                    .padding(end = 16.dp)
                                    .testTag("topbar_sync_btn")
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    if (isSyncing) {
                                        CircularProgressIndicator(
                                            modifier = Modifier.size(13.dp),
                                            strokeWidth = 1.8.dp,
                                            color = MaterialTheme.colorScheme.primary
                                        )
                                    } else {
                                        Icon(
                                            imageVector = Icons.Outlined.Sync,
                                            contentDescription = "Sync now",
                                            tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(15.dp)
                                        )
                                    }
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(
                                        text = if (isSyncing) "Sync" else lastSyncLabel ?: "Sync",
                                        style = MaterialTheme.typography.labelSmall.copy(
                                            fontFamily = MonoFontFamily
                                        ),
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                }
                            }
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = MaterialTheme.colorScheme.background
                    )
                )
            },
            bottomBar = {
                if (!useRail) {
                    ColumnWrapperWithDivider {
                        NavigationBar(
                            containerColor = MaterialTheme.colorScheme.surface,
                            tonalElevation = 0.dp
                        ) {
                            AppDestination.entries.forEach { destination ->
                                val selected = currentTab == destination
                                NavigationBarItem(
                                    selected = selected,
                                    onClick = { currentTab = destination },
                                    modifier = Modifier.testTag(destination.testTag),
                                    icon = {
                                        Icon(
                                            imageVector = if (selected) destination.selectedIcon
                                            else destination.unselectedIcon,
                                            contentDescription = destination.label,
                                            modifier = Modifier.size(22.dp)
                                        )
                                    },
                                    label = {
                                        Text(
                                            text = destination.label,
                                            style = MaterialTheme.typography.labelSmall
                                        )
                                    },
                                    colors = NavigationBarItemDefaults.colors(
                                        selectedIconColor = MaterialTheme.colorScheme.primary,
                                        selectedTextColor = MaterialTheme.colorScheme.primary,
                                        indicatorColor = MaterialTheme.colorScheme.primaryContainer,
                                        unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                        unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                )
                            }
                        }
                    }
                }
            }
        ) { innerPadding ->
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                if (useRail) {
                    NavigationRail(
                        containerColor = MaterialTheme.colorScheme.surface,
                        modifier = Modifier.fillMaxHeight()
                    ) {
                        Spacer(modifier = Modifier.weight(1f))
                        AppDestination.entries.forEach { destination ->
                            val selected = currentTab == destination
                            NavigationRailItem(
                                selected = selected,
                                onClick = { currentTab = destination },
                                modifier = Modifier.testTag(destination.testTag),
                                icon = {
                                    Icon(
                                        imageVector = if (selected) destination.selectedIcon
                                        else destination.unselectedIcon,
                                        contentDescription = destination.label
                                    )
                                },
                                label = {
                                    Text(
                                        text = destination.label,
                                        style = MaterialTheme.typography.labelSmall
                                    )
                                },
                                colors = NavigationRailItemDefaults.colors(
                                    selectedIconColor = MaterialTheme.colorScheme.primary,
                                    selectedTextColor = MaterialTheme.colorScheme.primary,
                                    indicatorColor = MaterialTheme.colorScheme.primaryContainer,
                                    unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                    unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            )
                        }
                        Spacer(modifier = Modifier.weight(1f))
                    }
                }

                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.TopCenter
                ) {
                    AnimatedContent(
                        targetState = currentTab,
                        transitionSpec = {
                            fadeIn(animationSpec = tween(180)) togetherWith
                                fadeOut(animationSpec = tween(120))
                        },
                        modifier = Modifier
                            .fillMaxSize()
                            .widthIn(max = 640.dp),
                        label = "tab_transition"
                    ) { destination ->
                        when (destination) {
                            AppDestination.OVERVIEW -> OverviewScreen(
                                userName = userName,
                                userEmail = currentUser?.email,
                                isSignedIn = currentUser != null,
                                networkStatus = networkStatus,
                                wifiState = wifiState,
                                batteryStatus = batteryStatus,
                                resourceStats = resourceStats,
                                grantedPermissionsCount = grantedPermissionsCount,
                                totalPermissionsCount = 5,
                                wifiOnlySync = wifiOnlySync,
                                lastSyncLabel = lastSyncLabel,
                                onOpenWifiTab = { currentTab = AppDestination.WIFI },
                                onOpenSystemTab = { currentTab = AppDestination.SYSTEM },
                                onOpenAuth = { showAuthDialog = true },
                                onEditName = {
                                    nameInput = userName
                                    showEditNameDialog = true
                                }
                            )

                            AppDestination.WIFI -> WifiManagementScreen(
                                wifiState = wifiState,
                                selectedWindow = selectedBandwidthWindow,
                                isLocationGranted = isLocationOk,
                                isUsageAccessGranted = isUsageAccessOk,
                                wifiOnlySync = wifiOnlySync,
                                wifiDataCapGb = wifiDataCapGb,
                                onSelectWindow = { window -> viewModel.selectBandwidthWindow(window) },
                                onSampleThroughput = { viewModel.sampleWifiThroughput() },
                                onResetSession = {
                                    viewModel.resetWifiSessionCounters()
                                    coroutineScope.launch {
                                        snackbarHostState.showSnackbar("Session throughput counters reset.")
                                    }
                                },
                                onRefresh = {
                                    viewModel.refreshWifiState()
                                    coroutineScope.launch {
                                        snackbarHostState.showSnackbar("Wi-Fi status updated.")
                                    }
                                },
                                onRequestLocationPermission = requestLocationPermission,
                                onOpenUsageAccessSettings = {
                                    context.startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
                                },
                                onOpenWifiPanel = { openWifiPanel(context) },
                                onOpenDataUsageSettings = { openDataUsageSettings(context) },
                                onToggleWifiOnlySync = { enabled ->
                                    viewModel.setWifiOnlySync(enabled)
                                    coroutineScope.launch {
                                        snackbarHostState.showSnackbar(
                                            if (enabled) "Background sync restricted to Wi-Fi."
                                            else "Background sync allowed on any network."
                                        )
                                    }
                                },
                                onEditDataCap = { showDataCapDialog = true },
                                onCopyDetails = { summary ->
                                    clipboardManager.setText(AnnotatedString(summary))
                                    coroutineScope.launch {
                                        snackbarHostState.showSnackbar("Network summary copied.")
                                    }
                                }
                            )

                            AppDestination.SYSTEM -> SystemSettingsScreen(
                                userName = userName,
                                userEmail = currentUser?.email,
                                isSignedIn = currentUser != null,
                                isSyncing = isSyncing,
                                lastSyncLabel = lastSyncLabel,
                                isAccessibilityOk = isAccessibilityOk,
                                isUsageAccessOk = isUsageAccessOk,
                                isBatteryOptimizationsIgnored = isBatteryOptimizationsIgnored,
                                isLocationOk = isLocationOk,
                                isNotificationAccessOk = isNotificationAccessOk,
                                accessibilityHealth = accessibilityHealth,
                                deviceBrandLabel = deviceBrand.displayName,
                                resourceStats = resourceStats,
                                onSignIn = { showAuthDialog = true },
                                onSignOut = { viewModel.signOut() },
                                onEditName = {
                                    nameInput = userName
                                    showEditNameDialog = true
                                },
                                onSyncNow = { viewModel.triggerSyncNow() },
                                onOpenAccessibilitySettings = {
                                    AccessibilityHealthHelper.openAccessibilitySettings(context)
                                },
                                onOpenUsageAccessSettings = {
                                    context.startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
                                },
                                onOpenNotificationAccessSettings = openNotificationAccessWithDisplayPermission,
                                onOpenBatteryOptimizationSettings = {
                                    openBatteryOptimizationRequest(context)
                                },
                                onRequestLocationPermission = requestLocationPermission,
                                onToggleKeepAliveGuard = { enabled ->
                                    viewModel.setKeepAliveGuardEnabled(enabled)
                                    coroutineScope.launch {
                                        snackbarHostState.showSnackbar(
                                            if (enabled) "Keep-Alive Guard enabled."
                                            else "Keep-Alive Guard turned off."
                                        )
                                    }
                                },
                                onToggleHealthAlerts = { enabled ->
                                    viewModel.setHealthAlertsEnabled(enabled)
                                    coroutineScope.launch {
                                        snackbarHostState.showSnackbar(
                                            if (enabled) "Disconnect alerts enabled."
                                            else "Disconnect alerts turned off."
                                        )
                                    }
                                },
                                onOpenOemPersistenceGuide = { showOemGuideDialog = true },
                                onOpenUnusedAppSettings = {
                                    AccessibilityHealthHelper.openUnusedAppSettings(context)
                                },
                                onRunHealthCheck = {
                                    viewModel.runAccessibilityHealthCheckNow()
                                    coroutineScope.launch {
                                        snackbarHostState.showSnackbar("Accessibility health check started.")
                                    }
                                },
                                onOpenPowerTips = { showResourceTipsDialog = true },
                                onOpenOsBatteryStats = { openBatteryUsageSettings(context) },
                                onRefreshResourceStats = {
                                    viewModel.refreshResourceStats()
                                    coroutineScope.launch {
                                        snackbarHostState.showSnackbar("Diagnostics refreshed.")
                                    }
                                },
                                onOpenDeviceAppSettings = {
                                    val intent = Intent(
                                        Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                        Uri.fromParts("package", context.packageName, null)
                                    )
                                    context.startActivity(intent)
                                }
                            )
                        }
                    }
                }
            }
        }
    }

    if (showAuthDialog) {
        Dialog(onDismissRequest = { showAuthDialog = false }) {
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier.fillMaxWidth()
            ) {
                EmailPasswordAuthScreen(
                    viewModel = viewModel,
                    onAuthSuccess = { showAuthDialog = false },
                    onDismiss = { showAuthDialog = false }
                )
            }
        }
    }

    if (showEditNameDialog) {
        EditNameDialog(
            nameInput = nameInput,
            onNameChange = { nameInput = it },
            onSave = {
                val trimmed = nameInput.trim()
                if (trimmed.isNotEmpty()) {
                    viewModel.updateUserName(trimmed)
                    showEditNameDialog = false
                    coroutineScope.launch {
                        snackbarHostState.showSnackbar("Updated to '$trimmed'.")
                    }
                }
            },
            onDismiss = { showEditNameDialog = false }
        )
    }

    if (showResourceTipsDialog) {
        ResourceOptimizationTipsDialog(
            tips = viewModel.getOptimizationTips(resourceStats),
            onDismiss = { showResourceTipsDialog = false },
            onAction = { actionType ->
                if (actionType == "BATTERY_SETTINGS") {
                    openBatteryOptimizationRequest(context)
                }
            }
        )
    }

    if (showDataCapDialog) {
        WifiDataCapDialog(
            currentCapGb = wifiDataCapGb,
            onSelectCap = { capGb ->
                viewModel.setWifiDataCapGb(capGb)
                coroutineScope.launch {
                    snackbarHostState.showSnackbar(
                        if (capGb == 0) "Bandwidth alert limit turned off."
                        else "Bandwidth alert limit set to $capGb GB."
                    )
                }
            },
            onDismiss = { showDataCapDialog = false }
        )
    }

    if (showOemGuideDialog) {
        OemPersistenceGuideDialog(
            guide = oemPersistenceGuide,
            onOpenBrandSettings = {
                OemBackgroundHelper.openOemBackgroundSettings(context, deviceBrand)
            },
            onOpenUnusedApps = {
                AccessibilityHealthHelper.openUnusedAppSettings(context)
            },
            onDismiss = { showOemGuideDialog = false }
        )
    }
}

@Composable
private fun ColumnWrapperWithDivider(content: @Composable () -> Unit) {
    androidx.compose.foundation.layout.Column(modifier = Modifier.fillMaxWidth()) {
        HorizontalDivider(
            thickness = 0.75.dp,
            color = MaterialTheme.colorScheme.outlineVariant
        )
        content()
    }
}

fun formatDuration(durationMillis: Long): String {
    val totalSeconds = durationMillis / 1000
    val hours = totalSeconds / 3600
    val minutes = (totalSeconds % 3600) / 60
    val seconds = totalSeconds % 60

    return when {
        hours > 0 -> "${hours}h ${minutes}m"
        minutes > 0 -> "${minutes}m ${seconds}s"
        else -> "${seconds}s"
    }
}

fun formatSeconds(totalSeconds: Long): String {
    val minutes = totalSeconds / 60
    val seconds = totalSeconds % 60
    return String.format(Locale.getDefault(), "%02d:%02d", minutes, seconds)
}

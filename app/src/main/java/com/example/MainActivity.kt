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
import com.example.sync.SyncScheduler
import com.example.ui.PersonaViewModel
import com.example.ui.components.MinimalStatusDot
import com.example.ui.screens.BrandGuideDialog
import com.example.ui.screens.EditNameDialog
import com.example.ui.screens.EmailPasswordAuthScreen
import com.example.ui.screens.HideAppConfirmDialog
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
        viewModel.refreshAppHiddenState(this)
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
    val isAppHidden by viewModel.isAppIconHidden.collectAsStateWithLifecycle()
    val batteryStatus by viewModel.batteryStatus.collectAsStateWithLifecycle()
    val networkStatus by viewModel.networkStatus.collectAsStateWithLifecycle()
    val resourceStats by viewModel.appResourceStats.collectAsStateWithLifecycle()
    val wifiState by viewModel.wifiState.collectAsStateWithLifecycle()
    val selectedBandwidthWindow by viewModel.selectedBandwidthWindow.collectAsStateWithLifecycle()
    val wifiOnlySync by viewModel.wifiOnlySync.collectAsStateWithLifecycle()
    val wifiDataCapGb by viewModel.wifiDataCapGb.collectAsStateWithLifecycle()

    val isAccessibilityConnected by viewModel.isServiceConnected.collectAsStateWithLifecycle()
    val isAccessibilityOk = isAccessibilityConnected || viewModel.isAccessibilityServiceEnabled(context)
    val isUsageAccessOk = viewModel.isUsageAccessGranted(context)
    val isBatteryOptimizationsIgnored = viewModel.isBatteryOptimizationIgnored(context)
    val isLocationOk = viewModel.isLocationPermissionGranted(context)
    val grantedPermissionsCount = listOf(
        isAccessibilityOk,
        isUsageAccessOk,
        isBatteryOptimizationsIgnored,
        isLocationOk
    ).count { it }

    var currentTab by rememberSaveable { mutableStateOf(AppDestination.OVERVIEW) }
    var showAuthDialog by remember { mutableStateOf(false) }
    var showHideConfirmDialog by remember { mutableStateOf(false) }
    var showBrandGuideDialog by remember { mutableStateOf(false) }
    var showEditNameDialog by remember { mutableStateOf(false) }
    var showResourceTipsDialog by remember { mutableStateOf(false) }
    var showDataCapDialog by remember { mutableStateOf(false) }
    var nameInput by remember { mutableStateOf("") }

    val detectedBrand = remember { viewModel.detectedBrand }
    var selectedGuideBrand by remember { mutableStateOf(detectedBrand) }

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
                                totalPermissionsCount = 4,
                                isAppHidden = isAppHidden,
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
                                resourceStats = resourceStats,
                                isAppHidden = isAppHidden,
                                detectedBrand = detectedBrand,
                                onSignIn = { showAuthDialog = true },
                                onSignOut = { viewModel.signOut() },
                                onEditName = {
                                    nameInput = userName
                                    showEditNameDialog = true
                                },
                                onSyncNow = { viewModel.triggerSyncNow() },
                                onOpenAccessibilitySettings = {
                                    context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                                },
                                onOpenUsageAccessSettings = {
                                    context.startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
                                },
                                onOpenBatteryOptimizationSettings = {
                                    openBatteryOptimizationRequest(context)
                                },
                                onRequestLocationPermission = requestLocationPermission,
                                onOpenPowerTips = { showResourceTipsDialog = true },
                                onOpenOsBatteryStats = { openBatteryUsageSettings(context) },
                                onRefreshResourceStats = {
                                    viewModel.refreshResourceStats()
                                    coroutineScope.launch {
                                        snackbarHostState.showSnackbar("Diagnostics refreshed.")
                                    }
                                },
                                onToggleAppHidden = { shouldHide ->
                                    if (shouldHide) {
                                        showHideConfirmDialog = true
                                    } else {
                                        viewModel.setAppHidden(context, hide = false)
                                        coroutineScope.launch {
                                            snackbarHostState.showSnackbar("App icon restored to launcher.")
                                        }
                                    }
                                },
                                onOpenOemSettings = {
                                    val opened = viewModel.openOemHideSettings(context, detectedBrand)
                                    if (!opened) {
                                        selectedGuideBrand = detectedBrand
                                        showBrandGuideDialog = true
                                    }
                                },
                                onOpenBrandGuide = {
                                    selectedGuideBrand = detectedBrand
                                    showBrandGuideDialog = true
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

    if (showHideConfirmDialog) {
        HideAppConfirmDialog(
            onDismiss = { showHideConfirmDialog = false },
            onConfirmHide = {
                val success = viewModel.setAppHidden(context, hide = true)
                showHideConfirmDialog = false
                if (success) {
                    coroutineScope.launch {
                        snackbarHostState.showSnackbar("App icon hidden. Dial *#*#7377#*#* to reopen.")
                    }
                }
            }
        )
    }

    if (showBrandGuideDialog) {
        BrandGuideDialog(
            selectedBrand = selectedGuideBrand,
            onSelectBrand = { selectedGuideBrand = it },
            onOpenBrandSettings = { brand ->
                val opened = viewModel.openOemHideSettings(context, brand)
                showBrandGuideDialog = false
                coroutineScope.launch {
                    snackbarHostState.showSnackbar(
                        if (opened) "Opening ${brand.displayName} settings..."
                        else "Follow the guide steps to finish setup."
                    )
                }
            },
            onCopySecretCode = {
                clipboardManager.setText(AnnotatedString("*#*#7377#*#*"))
                coroutineScope.launch {
                    snackbarHostState.showSnackbar("Dial code copied.")
                }
            },
            onDismiss = { showBrandGuideDialog = false }
        )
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

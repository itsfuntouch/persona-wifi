package com.example.util

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.util.Log

data class OemPersistenceGuide(
    val brand: DeviceBrand,
    val title: String,
    val summary: String,
    val steps: List<String>,
    val recentsLockTip: String
)

/**
 * Provides device-specific background persistence & autostart guidance and deep-links
 * to prevent OEM task killers from shutting down the AccessibilityService when the screen turns off.
 */
object OemBackgroundHelper {

    private const val TAG = "OemBackgroundHelper"

    fun getPersistenceGuide(
        brand: DeviceBrand = OemAppHideHelper.detectDeviceBrand()
    ): OemPersistenceGuide {
        return when (brand) {
            DeviceBrand.SAMSUNG -> OemPersistenceGuide(
                brand = brand,
                title = "Samsung One UI Persistence",
                summary = "Add this app to Never sleeping apps so One UI does not kill Accessibility overnight.",
                steps = listOf(
                    "Open Battery > Background usage limits.",
                    "Open 'Never sleeping apps' and add this app.",
                    "Open App info > Battery and select 'Unrestricted'.",
                    "Disable 'Pause app activity if unused' in App info."
                ),
                recentsLockTip = "Open Recents, tap the app icon at the top, and select 'Keep open'."
            )
            DeviceBrand.XIAOMI -> OemPersistenceGuide(
                brand = brand,
                title = "Xiaomi HyperOS / MIUI Persistence",
                summary = "Enable Autostart and set Battery saver to No restrictions to stop aggressive kills.",
                steps = listOf(
                    "Open App info > enable 'Autostart' (or Background autostart).",
                    "Open Battery saver > choose 'No restrictions'.",
                    "Turn off 'Pause app activity if unused'.",
                    "In Security > Boost speed > Lock apps, lock this app."
                ),
                recentsLockTip = "In Recents, press and hold this app card and tap the padlock icon."
            )
            DeviceBrand.OPPO -> OemPersistenceGuide(
                brand = brand,
                title = "Oppo ColorOS Persistence",
                summary = "Allow auto-launch and background activity so ColorOS retains Accessibility when locked.",
                steps = listOf(
                    "Open App info > Battery usage.",
                    "Enable 'Allow background activity' and 'Allow auto-launch'.",
                    "Turn off 'Allow foreground activity' optimization if shown.",
                    "Disable 'Pause app activity if unused'."
                ),
                recentsLockTip = "In Recents, tap the 3-dot menu on this app card and choose 'Lock'."
            )
            DeviceBrand.REALME -> OemPersistenceGuide(
                brand = brand,
                title = "Realme UI Persistence",
                summary = "Allow auto-launch and unrestricted background running to keep Accessibility connected.",
                steps = listOf(
                    "Open App info > Battery usage.",
                    "Enable 'Allow background activity' and 'Allow auto-launch'.",
                    "In Battery > More settings > Optimize battery use, choose 'Don't optimize'.",
                    "Disable 'Pause app activity if unused'."
                ),
                recentsLockTip = "In Recents, tap the 3-dot menu on this app card and choose 'Lock'."
            )
            DeviceBrand.VIVO -> OemPersistenceGuide(
                brand = brand,
                title = "Vivo Funtouch / OriginOS Persistence",
                summary = "Allow autostart and high background power usage so Vivo keeps Accessibility bound.",
                steps = listOf(
                    "Open App info > Battery > choose 'Unrestricted'.",
                    "In iManager > App Manager > Autostart manager, enable this app.",
                    "Enable 'Allow high background power consumption' if present.",
                    "Disable 'Pause app activity if unused'."
                ),
                recentsLockTip = "In Recents, pull down on this app card (or tap the dropdown) and tap 'Lock'."
            )
            DeviceBrand.TECNO -> OemPersistenceGuide(
                brand = brand,
                title = "Tecno / Infinix HiOS Persistence",
                summary = "Allow Auto-start and exempt this app in Phone Master to avoid automatic freeze.",
                steps = listOf(
                    "Open Phone Master > App Management > Auto-start management and enable this app.",
                    "Open App info > Battery > choose 'Unrestricted'.",
                    "Disable App Freeze / Power Marathon restriction for this app.",
                    "Turn off 'Pause app activity if unused'."
                ),
                recentsLockTip = "In Recents, pull down or tap the padlock icon on this app card to lock it."
            )
            DeviceBrand.GENERIC -> OemPersistenceGuide(
                brand = brand,
                title = "Android Background Persistence",
                summary = "Set battery usage to Unrestricted and disable app hibernation for 24/7 operation.",
                steps = listOf(
                    "Set Battery usage to 'Unrestricted'.",
                    "Disable 'Pause app activity if unused' in App info.",
                    "Keep the Keep-Alive Guard notification enabled to prevent memory kills.",
                    "Check Accessibility settings if the service restarts after an OS update."
                ),
                recentsLockTip = "If your launcher supports it, pin or lock this app in the Recents switcher."
            )
        }
    }

    /**
     * Attempts to launch the OEM's Autostart / Background Usage settings with safe fallbacks.
     */
    fun openOemBackgroundSettings(
        context: Context,
        brand: DeviceBrand = OemAppHideHelper.detectDeviceBrand()
    ): Boolean {
        val candidates = getCandidateIntents(context, brand)
        for (intent in candidates) {
            try {
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(intent)
                Log.i(TAG, "Opened OEM background settings: $intent")
                return true
            } catch (e: Exception) {
                Log.d(TAG, "OEM intent unavailable: ${e.message}")
            }
        }
        return false
    }

    private fun getCandidateIntents(context: Context, brand: DeviceBrand): List<Intent> {
        val list = mutableListOf<Intent>()
        when (brand) {
            DeviceBrand.SAMSUNG -> {
                list.add(Intent().apply {
                    setClassName(
                        "com.samsung.android.lool",
                        "com.samsung.android.sm.battery.ui.BatteryActivity"
                    )
                })
                list.add(Intent().apply {
                    setClassName(
                        "com.samsung.android.sm",
                        "com.samsung.android.sm.ui.battery.BatteryActivity"
                    )
                })
                list.add(Intent("com.samsung.android.sm.ACTION_BATTERY"))
            }
            DeviceBrand.XIAOMI -> {
                list.add(Intent().apply {
                    setClassName(
                        "com.miui.securitycenter",
                        "com.miui.permcenter.autostart.AutoStartManagementActivity"
                    )
                })
                list.add(Intent().apply {
                    setClassName(
                        "com.miui.powerkeeper",
                        "com.miui.powerkeeper.ui.HiddenAppsConfigActivity"
                    )
                    putExtra("package_name", context.packageName)
                    putExtra("package_label", context.applicationInfo.loadLabel(context.packageManager))
                })
            }
            DeviceBrand.OPPO, DeviceBrand.REALME -> {
                list.add(Intent().apply {
                    setClassName(
                        "com.coloros.safecenter",
                        "com.coloros.safecenter.permission.startup.StartupAppListActivity"
                    )
                })
                list.add(Intent().apply {
                    setClassName(
                        "com.oplus.safecenter",
                        "com.oplus.safecenter.startupapp.StartupAppListActivity"
                    )
                })
                list.add(Intent().apply {
                    setClassName(
                        "com.coloros.safecenter",
                        "com.coloros.safecenter.startupapp.StartupAppListActivity"
                    )
                })
                list.add(Intent().apply {
                    setClassName(
                        "com.oppo.safe",
                        "com.oppo.safe.permission.startup.StartupAppListActivity"
                    )
                })
            }
            DeviceBrand.VIVO -> {
                list.add(Intent().apply {
                    setClassName(
                        "com.iqoo.secure",
                        "com.iqoo.secure.ui.phoneoptimize.AddWhiteListActivity"
                    )
                })
                list.add(Intent().apply {
                    setClassName(
                        "com.iqoo.secure",
                        "com.iqoo.secure.ui.phoneoptimize.BgStartUpManager"
                    )
                })
                list.add(Intent().apply {
                    setClassName(
                        "com.vivo.permissionmanager",
                        "com.vivo.permissionmanager.activity.BgStartUpManagerActivity"
                    )
                })
            }
            DeviceBrand.TECNO -> {
                list.add(Intent().apply {
                    setClassName(
                        "com.transsion.phonemaster",
                        "com.cyin.himgr.autostart.AutoStartActivity"
                    )
                })
                list.add(Intent().apply {
                    setClassName(
                        "com.transsion.phonemaster",
                        "com.transsion.phonemaster.module.autostart.AutoStartActivity"
                    )
                })
                list.add(Intent().apply {
                    setClassName(
                        "com.transsion.phonemaster",
                        "com.transsion.phonemaster.HomeActivity"
                    )
                })
            }
            DeviceBrand.GENERIC -> Unit
        }

        // Standard Android fallbacks
        list.add(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
        list.add(
            Intent(
                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.fromParts("package", context.packageName, null)
            )
        )
        return list
    }
}

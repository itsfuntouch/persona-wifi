package com.example.util

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.util.Log

enum class DeviceBrand(
    val displayName: String,
    val skinName: String,
    val featureLabel: String
) {
    SAMSUNG("Samsung", "One UI", "Hide apps on Home & Apps screens"),
    OPPO("Oppo", "ColorOS", "Hide apps (Privacy Protection)"),
    REALME("Realme", "Realme UI", "Hide apps (Privacy Protection)"),
    VIVO("Vivo", "Funtouch OS / OriginOS", "Privacy & App Encryption"),
    TECNO("Tecno", "HiOS", "Hide Apps / Freeze (Phone Master)"),
    XIAOMI("Xiaomi", "MIUI / HyperOS", "Hidden apps (Security)"),
    GENERIC("Android", "System", "Private Space / App Hiding")
}

data class BrandHideGuide(
    val brand: DeviceBrand,
    val steps: List<String>,
    val reopenTip: String,
    val recommendedMethod: String
)

object OemAppHideHelper {

    private const val TAG = "OemAppHideHelper"

    /**
     * Detects the device manufacturer / brand dynamically.
     */
    fun detectDeviceBrand(): DeviceBrand {
        val manufacturer = Build.MANUFACTURER.lowercase()
        val brand = Build.BRAND.lowercase()

        return when {
            manufacturer.contains("samsung") || brand.contains("samsung") -> DeviceBrand.SAMSUNG
            manufacturer.contains("oppo") || brand.contains("oppo") -> DeviceBrand.OPPO
            manufacturer.contains("realme") || brand.contains("realme") -> DeviceBrand.REALME
            manufacturer.contains("vivo") || brand.contains("vivo") || manufacturer.contains("iqoo") || brand.contains("iqoo") -> DeviceBrand.VIVO
            manufacturer.contains("tecno") || brand.contains("tecno") || manufacturer.contains("transsion") || brand.contains("infinix") || manufacturer.contains("infinix") -> DeviceBrand.TECNO
            manufacturer.contains("xiaomi") || brand.contains("xiaomi") || brand.contains("redmi") || brand.contains("poco") -> DeviceBrand.XIAOMI
            else -> DeviceBrand.GENERIC
        }
    }

    /**
     * Returns structured step-by-step guidance tailored for each device manufacturer.
     */
    fun getGuideForBrand(brand: DeviceBrand): BrandHideGuide {
        return when (brand) {
            DeviceBrand.SAMSUNG -> BrandHideGuide(
                brand = DeviceBrand.SAMSUNG,
                steps = listOf(
                    "Tap 'Open Samsung Settings' below (or open phone Settings > Home screen).",
                    "Tap 'Hide apps on Home and Apps screens'.",
                    "Scroll or search for 'Settings Services' and select it.",
                    "Tap 'Done' at the bottom to apply.",
                    "The app icon is now completely removed from both Home screen and App drawer."
                ),
                reopenTip = "Reopen anytime via: Settings > Apps > Settings Services > Open, or dial *#*#7377#*#* in Phone dialer.",
                recommendedMethod = "Samsung One UI Native Hiding"
            )
            DeviceBrand.OPPO -> BrandHideGuide(
                brand = DeviceBrand.OPPO,
                steps = listOf(
                    "Tap 'Open Oppo Settings' below (or open Settings > Security & Privacy).",
                    "Select 'Hide apps'.",
                    "Toggle ON the switch next to 'Settings Services'.",
                    "Set an access code starting and ending with '#' (for example: #1234#)."
                ),
                reopenTip = "Reopen anytime by typing your access code (e.g. #1234#) into the Phone dialer keypad.",
                recommendedMethod = "ColorOS Privacy Vault"
            )
            DeviceBrand.REALME -> BrandHideGuide(
                brand = DeviceBrand.REALME,
                steps = listOf(
                    "Tap 'Open Realme Settings' below (or Settings > Privacy / Security).",
                    "Tap 'Hide apps' under Privacy protection.",
                    "Turn ON the toggle for 'Settings Services'.",
                    "Set your dialer access passcode (e.g., #1234#)."
                ),
                reopenTip = "Reopen anytime by typing your passcode in the Phone dialer app, or dial *#*#7377#*#*.",
                recommendedMethod = "Realme UI Privacy Protection"
            )
            DeviceBrand.VIVO -> BrandHideGuide(
                brand = DeviceBrand.VIVO,
                steps = listOf(
                    "Tap 'Open Vivo Settings' below (or open Settings > Security / iManager).",
                    "Tap 'Privacy and app encryption'.",
                    "Select 'Hide App' and turn ON the switch for 'Settings Services'.",
                    "Enable 'View hidden apps' (allows viewing by swiping up with two fingers on Home screen)."
                ),
                reopenTip = "Reopen by swiping up with two fingers on Home screen, or dial *#*#7377#*#*.",
                recommendedMethod = "Funtouch OS App Encryption"
            )
            DeviceBrand.TECNO -> BrandHideGuide(
                brand = DeviceBrand.TECNO,
                steps = listOf(
                    "Tap 'Open Tecno Settings' below, or open 'Phone Master' app.",
                    "Go to 'Toolbox' or 'Privacy' and tap 'Hide Apps' (or 'Freeze').",
                    "Tap the '+' icon and add 'Settings Services' to the hidden list.",
                    "Alternatively, pinch out with two fingers on the home screen."
                ),
                reopenTip = "Access via Phone Master app > Hide Apps, or dial *#*#7377#*#* in Phone dialer.",
                recommendedMethod = "HiOS Phone Master Hide Apps"
            )
            DeviceBrand.XIAOMI -> BrandHideGuide(
                brand = DeviceBrand.XIAOMI,
                steps = listOf(
                    "Open 'Security' app > 'Hidden apps'.",
                    "Turn ON the toggle for 'Settings Services'.",
                    "Spread two fingers outwards on Home screen to reveal the hidden apps folder."
                ),
                reopenTip = "Spread two fingers outwards on Home screen, or dial *#*#7377#*#* in Phone dialer.",
                recommendedMethod = "MIUI / HyperOS Hidden Apps"
            )
            DeviceBrand.GENERIC -> BrandHideGuide(
                brand = DeviceBrand.GENERIC,
                steps = listOf(
                    "For Android 15+: Open Settings > Security & Privacy > Private space > add Settings Services.",
                    "For other Android versions: Use the 'Hide App Icon' switch above.",
                    "Or open your launcher settings (press and hold on home screen > Home settings) to hide apps."
                ),
                reopenTip = "Reopen anytime via: Settings > Apps > Settings Services > Open, or dial *#*#7377#*#*.",
                recommendedMethod = "Launcher Stealth Toggle / Private Space"
            )
        }
    }

    /**
     * Attempts to open the manufacturer-specific App Hiding settings page.
     * Uses an extensive fallback cascade so it never crashes.
     */
    fun openHideSettings(context: Context, brand: DeviceBrand = detectDeviceBrand()): Boolean {
        val intents = getCandidateIntentsForBrand(context, brand)

        for (intent in intents) {
            try {
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(intent)
                Log.i(TAG, "Successfully launched settings intent: $intent")
                return true
            } catch (e: Exception) {
                Log.d(TAG, "Candidate intent failed: ${e.message}, trying next...")
            }
        }

        // Final safe fallback: General device application details
        return try {
            val appDetailsIntent = Intent(
                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.fromParts("package", context.packageName, null)
            ).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
            context.startActivity(appDetailsIntent)
            true
        } catch (e: Exception) {
            Log.e(TAG, "All fallback intents failed", e)
            false
        }
    }

    private fun getCandidateIntentsForBrand(context: Context, brand: DeviceBrand): List<Intent> {
        val list = mutableListOf<Intent>()

        when (brand) {
            DeviceBrand.SAMSUNG -> {
                // Samsung One UI Home App Hiding intents
                list.add(Intent().apply {
                    setClassName("com.sec.android.app.launcher", "com.sec.android.app.launcher.settings.HomeSettingsActivity")
                })
                list.add(Intent("com.sec.android.app.launcher.action.SETTINGS"))
                list.add(Intent().apply {
                    setClassName("com.sec.android.app.launcher", "com.sec.android.app.launcher.settings.SettingsActivity")
                })
                list.add(Intent("com.samsung.android.settings.home.REMOVABLE_APPS"))
                list.add(Intent(Settings.ACTION_HOME_SETTINGS))
            }
            DeviceBrand.OPPO, DeviceBrand.REALME -> {
                // ColorOS & Realme UI App Hiding & Privacy Center
                list.add(Intent().apply {
                    setClassName("com.coloros.safecenter", "com.coloros.safecenter.permission.hiddenapps.HiddenAppsActivity")
                })
                list.add(Intent().apply {
                    setClassName("com.oplus.safecenter", "com.oplus.safecenter.privacy.PrivacySettingsActivity")
                })
                list.add(Intent("com.coloros.safecenter.action.PRIVACY_PERMSSION"))
                list.add(Intent().apply {
                    setClassName("com.coloros.safecenter", "com.coloros.safecenter.security.SecuritySettingsActivity")
                })
                list.add(Intent(Settings.ACTION_SECURITY_SETTINGS))
            }
            DeviceBrand.VIVO -> {
                // Vivo Funtouch OS & OriginOS iManager / Privacy Guard
                list.add(Intent().apply {
                    setClassName("com.vivo.permissionmanager", "com.vivo.permissionmanager.activity.PrivacyAndAppEncryptionActivity")
                })
                list.add(Intent().apply {
                    setClassName("com.vivo.permissionmanager", "com.vivo.permissionmanager.activity.PrivacyguardTabActivity")
                })
                list.add(Intent().apply {
                    setClassName("com.iqoo.secure", "com.iqoo.secure.safeguard.PurviewTabActivity")
                })
                list.add(Intent().apply {
                    setClassName("com.vivo.safecenter", "com.vivo.safecenter.permission.PermissionActivity")
                })
                list.add(Intent(Settings.ACTION_SECURITY_SETTINGS))
            }
            DeviceBrand.TECNO -> {
                // Tecno / Transsion HiOS Phone Master & Launcher
                list.add(Intent().apply {
                    setClassName("com.transsion.phonemaster", "com.transsion.phonemaster.module.privacy.ui.PrivacyActivity")
                })
                list.add(Intent().apply {
                    setClassName("com.transsion.phonemaster", "com.transsion.phonemaster.HomeActivity")
                })
                list.add(Intent().apply {
                    setClassName("com.transsion.phonemaster", "com.transsion.phonemaster.activity.AppLockActivity")
                })
                list.add(Intent().apply {
                    setClassName("com.transsion.hilauncher", "com.transsion.hilauncher.settings.SettingsActivity")
                })
                list.add(Intent(Settings.ACTION_SECURITY_SETTINGS))
            }
            DeviceBrand.XIAOMI -> {
                list.add(Intent().apply {
                    setClassName("com.miui.securitycenter", "com.miui.applicationlock.ConfirmAccessControl")
                })
                list.add(Intent(Settings.ACTION_SECURITY_SETTINGS))
            }
            DeviceBrand.GENERIC -> {
                list.add(Intent(Settings.ACTION_SECURITY_SETTINGS))
                list.add(Intent(Settings.ACTION_HOME_SETTINGS))
            }
        }

        // Common system security settings as standard fallback
        list.add(Intent(Settings.ACTION_SECURITY_SETTINGS))
        return list
    }
}

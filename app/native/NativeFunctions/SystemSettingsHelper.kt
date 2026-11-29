package com.package.name.nativefunctions

import android.app.Activity
import android.app.NotificationManager
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import com.package.name.common.Logger as Log
import java.util.Locale

class SystemSettingsHelper {
    fun requestIgnoreBatteryOptimizations(context: Context, currentActivity: Activity?) {
        val packageUri = Uri.parse("package:${context.packageName}")
        val intents = listOf(
            Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                data = packageUri
            },
            Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS),
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                data = packageUri
            },
        )
        startFirstAvailableIntent(context, currentActivity, intents)
    }

    fun isIgnoringBatteryOptimizations(context: Context): Boolean {
        val powerManager = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
        return powerManager?.isIgnoringBatteryOptimizations(context.packageName) ?: false
    }

    fun checkOverlayPermission(context: Context): Boolean = Settings.canDrawOverlays(context)

    fun requestOverlayPermission(context: Context, currentActivity: Activity?): String {
        if (Settings.canDrawOverlays(context)) {
            return "ALREADY_GRANTED"
        }

        val packageUri = Uri.parse("package:${context.packageName}")
        val intents = listOf(
            Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, packageUri),
            Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION),
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                data = packageUri
            },
        )

        if (startFirstAvailableIntent(context, currentActivity, intents)) {
            return "SETTINGS_OPENED"
        }
        throw IllegalStateException("No compatible settings screen found for overlay permission.")
    }

    fun checkDoNotDisturbPermission(context: Context): Boolean {
        val nm = requireNotificationManager(context)
        return nm.isNotificationPolicyAccessGranted
    }

    fun requestDoNotDisturbPermission(context: Context, currentActivity: Activity?): String {
        val nm = requireNotificationManager(context)
        if (nm.isNotificationPolicyAccessGranted) {
            return "ALREADY_GRANTED"
        }

        val opened = openDndSettings(context, currentActivity)
        if (opened) {
            return "SETTINGS_OPENED"
        }
        throw IllegalStateException("Could not open DND settings")
    }

    fun setDoNotDisturbEnabled(
        context: Context,
        currentActivity: Activity?,
        enabled: Boolean,
    ): String {
        val nm = requireNotificationManager(context)
        if (!nm.isNotificationPolicyAccessGranted) {
            val opened = openDndSettings(context, currentActivity)
            if (opened) {
                return "PERMISSION_REQUIRED"
            }
            throw IllegalStateException("Permission required and settings could not be opened")
        }

        val filter = if (enabled) {
            NotificationManager.INTERRUPTION_FILTER_NONE
        } else {
            NotificationManager.INTERRUPTION_FILTER_ALL
        }
        nm.setInterruptionFilter(filter)
        return if (enabled) "ENABLED" else "DISABLED"
    }

    fun isDoNotDisturbEnabled(context: Context): Boolean {
        val nm = requireNotificationManager(context)
        return nm.currentInterruptionFilter != NotificationManager.INTERRUPTION_FILTER_ALL
    }

    fun openApp(context: Context): Boolean {
        val packageName = context.packageName
        val launchIntentCandidates = listOfNotNull(
            context.packageManager.getLaunchIntentForPackage(packageName),
            context.packageManager.getLeanbackLaunchIntentForPackage(packageName),
            Intent(Intent.ACTION_MAIN).apply {
                addCategory(Intent.CATEGORY_LAUNCHER)
                `package` = packageName
            },
        )

        val launchIntent = launchIntentCandidates.firstOrNull { canHandleIntent(context, it) }?.apply {
            addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP or
                    Intent.FLAG_ACTIVITY_REORDER_TO_FRONT,
            )
        } ?: return false

        Log.d(TAG, "Starting MainActivity from openApp")
        context.startActivity(launchIntent)
        return true
    }

    fun minimizeApp(context: Context, currentActivity: Activity?) {
        if (currentActivity != null) {
            currentActivity.moveTaskToBack(true)
            return
        }

        val homeIntent = Intent(Intent.ACTION_MAIN).apply {
            addCategory(Intent.CATEGORY_HOME)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }

        if (!safeStartActivity(context, null, homeIntent)) {
            Log.w(TAG, "Could not minimize app on this device")
        }
    }

    fun wasLaunchedFromService(currentActivity: Activity?): Boolean {
        return runCatching {
            currentActivity?.intent?.getBooleanExtra("launchedFromService", false) ?: false
        }.getOrDefault(false)
    }

    fun requestAutoStartPermission(context: Context, currentActivity: Activity?): Boolean {
        val manufacturer = Build.MANUFACTURER.lowercase(Locale.ROOT)
        val manufacturerIntents = MANUFACTURER_AUTOSTART_COMPONENTS[manufacturer]
            .orEmpty()
            .map { (pkg, cls) -> componentIntent(pkg, cls) }

        val genericFallbacks = buildList {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                add(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
            }
            add(
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                    data = Uri.parse("package:${context.packageName}")
                },
            )
        }

        return startFirstAvailableIntent(context, currentActivity, manufacturerIntents + genericFallbacks)
    }

    fun checkPackageInstallPermission(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            context.packageManager.canRequestPackageInstalls()
        } else {
            true
        }
    }

    fun requestPackageInstallPermission(context: Context, currentActivity: Activity?): String {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            return "ALREADY_GRANTED"
        }

        if (context.packageManager.canRequestPackageInstalls()) {
            return "ALREADY_GRANTED"
        }

        val packageUri = Uri.parse("package:${context.packageName}")
        val intents = listOf(
            Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES).apply {
                data = packageUri
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            },
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                data = packageUri
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            },
        )

        if (startFirstAvailableIntent(context, currentActivity, intents)) {
            return "SETTINGS_OPENED"
        }
        throw IllegalStateException("Could not open unknown sources settings screen.")
    }

    fun safeStartActivity(
        context: Context,
        currentActivity: Activity?,
        intent: Intent,
    ): Boolean {
        val targetContext = currentActivity ?: context
        return try {
            val normalizedIntent = Intent(intent).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            targetContext.startActivity(normalizedIntent)
            true
        } catch (e: ActivityNotFoundException) {
            Log.w(TAG, "Activity not found for intent: ${intent.action}", e)
            false
        } catch (e: SecurityException) {
            Log.w(TAG, "Security exception starting intent: ${intent.action}", e)
            false
        } catch (e: Exception) {
            Log.w(TAG, "Unexpected error starting intent: ${intent.action}", e)
            false
        }
    }

    fun startFirstAvailableIntent(
        context: Context,
        currentActivity: Activity?,
        intents: List<Intent>,
    ): Boolean {
        for (intent in intents) {
            if (safeStartActivity(context, currentActivity, intent)) {
                return true
            }
        }
        return false
    }

    private fun openDndSettings(context: Context, currentActivity: Activity?): Boolean {
        val intents = listOf(
            Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS),
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                data = Uri.parse("package:${context.packageName}")
            },
        )
        return startFirstAvailableIntent(context, currentActivity, intents)
    }

    private fun requireNotificationManager(context: Context): NotificationManager {
        return context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            ?: throw IllegalStateException("NotificationManager not available")
    }

    private fun componentIntent(packageName: String, className: String): Intent {
        return Intent().apply {
            component = ComponentName(packageName, className)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }

    private fun canHandleIntent(context: Context, intent: Intent): Boolean {
        if (intent.action == Intent.ACTION_CHOOSER) {
            return true
        }
        return intent.resolveActivity(context.packageManager) != null
    }

    private companion object {
        private const val TAG = "SystemSettingsHelper"

        private val MANUFACTURER_AUTOSTART_COMPONENTS: Map<String, List<Pair<String, String>>> = mapOf(
            "xiaomi" to listOf(
                "com.miui.securitycenter" to "com.miui.permcenter.autostart.AutoStartManagementActivity",
                "com.miui.securitycenter" to "com.miui.permcenter.permissions.PermissionsEditorActivity",
                "com.miui.securitycenter" to "com.miui.appmanager.ApplicationsDetailsActivity",
            ),
            "redmi" to listOf(
                "com.miui.securitycenter" to "com.miui.permcenter.autostart.AutoStartManagementActivity",
                "com.miui.securitycenter" to "com.miui.permcenter.permissions.PermissionsEditorActivity",
                "com.miui.securitycenter" to "com.miui.appmanager.ApplicationsDetailsActivity",
            ),
            "poco" to listOf(
                "com.miui.securitycenter" to "com.miui.permcenter.autostart.AutoStartManagementActivity",
                "com.miui.securitycenter" to "com.miui.permcenter.permissions.PermissionsEditorActivity",
                "com.miui.securitycenter" to "com.miui.appmanager.ApplicationsDetailsActivity",
            ),
            "oppo" to listOf(
                "com.coloros.safecenter" to "com.coloros.safecenter.permission.startup.StartupAppListActivity",
                "com.oplus.safecenter" to "com.oplus.safecenter.startupapp.StartupAppListActivity",
                "com.coloros.oppoguardelf" to "com.coloros.powermanager.fuelgaue.PowerUsageModelActivity",
            ),
            "oneplus" to listOf(
                "com.coloros.safecenter" to "com.coloros.safecenter.permission.startup.StartupAppListActivity",
                "com.oplus.safecenter" to "com.oplus.safecenter.startupapp.StartupAppListActivity",
                "com.coloros.oppoguardelf" to "com.coloros.powermanager.fuelgaue.PowerUsageModelActivity",
            ),
            "realme" to listOf(
                "com.coloros.safecenter" to "com.coloros.safecenter.permission.startup.StartupAppListActivity",
                "com.oplus.safecenter" to "com.oplus.safecenter.startupapp.StartupAppListActivity",
                "com.coloros.oppoguardelf" to "com.coloros.powermanager.fuelgaue.PowerUsageModelActivity",
            ),
            "vivo" to listOf(
                "com.vivo.permissionmanager" to "com.vivo.permissionmanager.activity.BgStartUpManagerActivity",
                "com.iqoo.secure" to "com.iqoo.secure.ui.phoneoptimize.AddWhiteListActivity",
                "com.vivo.permissionmanager" to "com.vivo.permissionmanager.activity.PurviewTabActivity",
            ),
            "iqoo" to listOf(
                "com.vivo.permissionmanager" to "com.vivo.permissionmanager.activity.BgStartUpManagerActivity",
                "com.iqoo.secure" to "com.iqoo.secure.ui.phoneoptimize.AddWhiteListActivity",
                "com.vivo.permissionmanager" to "com.vivo.permissionmanager.activity.PurviewTabActivity",
            ),
            "letv" to listOf(
                "com.letv.android.letvsafe" to "com.letv.android.letvsafe.AutobootManageActivity",
            ),
            "honor" to listOf(
                "com.huawei.systemmanager" to "com.huawei.systemmanager.optimize.process.ProtectActivity",
                "com.huawei.systemmanager" to "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity",
                "com.huawei.systemmanager" to "com.huawei.systemmanager.appcontrol.activity.StartupAppControlActivity",
            ),
            "huawei" to listOf(
                "com.huawei.systemmanager" to "com.huawei.systemmanager.optimize.process.ProtectActivity",
                "com.huawei.systemmanager" to "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity",
                "com.huawei.systemmanager" to "com.huawei.systemmanager.appcontrol.activity.StartupAppControlActivity",
            ),
            "asus" to listOf(
                "com.asus.mobilemanager" to "com.asus.mobilemanager.MainActivity",
            ),
            "samsung" to listOf(
                "com.samsung.android.lool" to "com.samsung.android.sm.ui.battery.BatteryActivity",
                "com.samsung.android.sm" to "com.samsung.android.sm.app.dashboard.SmartManagerDashBoardActivity",
                "com.samsung.android.lool" to "com.samsung.android.sm.ui.ram.AutoRunActivity",
            ),
            "nokia" to listOf(
                "com.evenwell.powersaving.g3" to "com.evenwell.powersaving.g3.exception.PowerSaverExceptionActivity",
            ),
            "motorola" to listOf(
                "com.motorola.ccc.ota" to "com.motorola.ccc.ota.ui.MainActivity",
            ),
            "lenovo" to listOf(
                "com.motorola.ccc.ota" to "com.motorola.ccc.ota.ui.MainActivity",
            ),
        )
    }
}

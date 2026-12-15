package com.mohnish.island

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings

/**
 * ColorOS whitelist deep links (PERSISTENCE-AUDIT §2.1). OPPO component
 * names vary by ColorOS build, so every attempt is resolve-guarded with
 * an app-details fallback, and rows without a detection API are labelled
 * user-confirmed in the UI — never shown as measured "Granted".
 */
object KeepAliveGuide {
    private val OPPO_AUTOSTART = listOf(
        "com.coloros.safecenter" to
            "com.coloros.safecenter.permission.startup.StartupAppListActivity",
        "com.coloros.safecenter" to
            "com.coloros.safecenter.startupapp.StartupAppListActivity",
        "com.oppo.safe" to
            "com.oppo.safe.permission.startup.StartupAppListActivity",
        "com.coloros.oppoguardelf" to
            "com.coloros.powermanager.fuelgaue.PowerConsumptionActivity"
    )

    private fun tryStart(context: Context, intent: Intent): Boolean = try {
        context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        true
    } catch (e: Exception) {
        false
    }

    fun openAppDetails(context: Context): Boolean = tryStart(
        context,
        Intent(
            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.parse("package:${context.packageName}")
        )
    )

    /** Auto-launch + background-activity toggles (same screen on ColorOS 15/16). */
    fun openAutoLaunch(context: Context): Boolean {
        for ((pkg, cls) in OPPO_AUTOSTART) {
            val intent = Intent().setComponent(ComponentName(pkg, cls))
            if (context.packageManager.resolveActivity(intent, 0) != null &&
                tryStart(context, intent)
            ) {
                return true
            }
        }
        return openAppDetails(context)
    }

    fun openExactAlarm(context: Context): Boolean {
        if (Build.VERSION.SDK_INT >= 31) {
            val ok = tryStart(
                context,
                Intent(
                    Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,
                    Uri.parse("package:${context.packageName}")
                )
            )
            if (ok) return true
        }
        return openAppDetails(context)
    }

    fun openBattery(context: Context): Boolean {
        val pkgUri = Uri.parse("package:${context.packageName}")
        val attempts = listOf(
            Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, pkgUri),
            Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS),
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, pkgUri)
        )
        return attempts.any { tryStart(context, it) }
    }

    fun openNotifications(context: Context): Boolean {
        val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
            .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
        return tryStart(context, intent) || openAppDetails(context)
    }
}

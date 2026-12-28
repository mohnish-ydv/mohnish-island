package com.mohnish.island

import android.app.ActivityOptions
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle

/**
 * Background-activity-start (BAL) opt-in, shared (v4.2.41).
 * Android 14+ silently drops activity PendingIntents sent from a
 * background overlay without MODE_BACKGROUND_ACTIVITY_START_ALLOWED
 * — send() returns normally, nothing opens, no exception. Owner
 * diag confirmed: music_open content-intent result=ok repeatedly,
 * app never opened. Notification cards already opted in; media
 * open did not. Every activity launch from the island goes here.
 */
/** Pure SDK gate, unit-testable (BalLaunchGateTest). */
object BalLaunchLogic {
    /** setPendingIntentBackgroundActivityStartMode: API 34+. */
    const val BAL_MODE_MIN_SDK = 34
    fun useBalMode(sdkInt: Int): Boolean =
        sdkInt >= BAL_MODE_MIN_SDK
}

object BalLaunch {
    fun options(): Bundle? = try {
        if (BalLaunchLogic.useBalMode(Build.VERSION.SDK_INT)) {
            ActivityOptions.makeBasic()
                .setPendingIntentBackgroundActivityStartMode(
                    ActivityOptions
                        .MODE_BACKGROUND_ACTIVITY_START_ALLOWED
                ).toBundle()
        } else null
    } catch (e: Exception) { null }

    /** True iff send() was accepted (not proof it foregrounded). */
    fun send(context: Context, pending: PendingIntent): Boolean =
        try {
            pending.send(context, 0, null, null, null, null, options())
            true
        } catch (e: Exception) { false }

    fun startActivity(context: Context, intent: Intent): Boolean =
        try {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent, options())
            true
        } catch (e: Exception) { false }

    fun launchPackage(context: Context, pkg: String): Boolean {
        if (pkg.isBlank()) return false
        val intent = try {
            context.packageManager.getLaunchIntentForPackage(pkg)
        } catch (e: Exception) { null } ?: return false
        return startActivity(context, intent)
    }
}

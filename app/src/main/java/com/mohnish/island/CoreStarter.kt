package com.mohnish.island

import android.content.Context
import android.content.Intent
import android.os.Build

/**
 * v4.2.16 direct core revival from the foreground UI.
 *
 * Root chain it breaks: core dead, no snapshot, "Connecting"
 * stuck, island absent — and nothing ever re-attempted a direct
 * foreground-service start. The master gate in :ui could latch
 * false (stale prefs override), so MainActivity skipped its FGS
 * start; the settings poll loop only sent broadcasts, whose
 * background FGS start Android/ColorOS blocks; and :ui failures
 * were invisible because DiagLog was core-only.
 *
 * Owner-foreground is the one unambiguous FGS-start exemption,
 * so [start] is called UNCONDITIONALLY from MainActivity
 * create/resume and on master-toggle ON, and throttled from the
 * settings poll loop while the snapshot is missing/stale. It
 * never gates on the caller's master read: IslandService reloads
 * prefs from disk and self-stops (after writing a snapshot) if
 * master is really off. Every attempt, the master value seen,
 * and the result/exception class are logged to DiagLog — the
 * :ui file when called from :ui, so a failed revival is visible
 * in shared diagnostics even while core stays dead.
 */
object CoreStarter {
    const val POLL_THROTTLE_MS = 5_000L
    const val STALE_AFTER_MS = 5_000L

    @Volatile private var lastAttemptMs: Long = 0L

    /** Pure throttle decision (unit-tested). */
    fun shouldAttempt(
        lastAttemptMs: Long,
        nowMs: Long,
        throttleMs: Long
    ): Boolean =
        lastAttemptMs <= 0L || nowMs - lastAttemptMs >= throttleMs

    /** Pure staleness decision for the poll loop (unit-tested):
     *  missing snapshot, or older than [STALE_AFTER_MS]. A future
     *  timestamp (clock change) also counts as stale. */
    fun snapshotStale(timestampMs: Long?, nowMs: Long): Boolean =
        timestampMs == null || timestampMs <= 0L ||
            nowMs - timestampMs > STALE_AFTER_MS ||
            timestampMs > nowMs

    /** Direct startForegroundService(IslandService), logged.
     *  Returns true when the start call itself did not throw
     *  (core may still self-stop if master is off on disk). */
    fun start(context: Context, reason: String): Boolean {
        val app = context.applicationContext
        lastAttemptMs = System.currentTimeMillis()
        try { DiagLog.init(app) } catch (t: Throwable) { /* armour */ }
        val master: Boolean? = try {
            Prefs.init(app)
            Prefs.reloadFromDisk()
            Prefs.masterEnabled
        } catch (t: Throwable) {
            null
        }
        DiagLog.log(
            DiagLog.STATE,
            "coreStarter attempt reason=$reason master=$master " +
                "kind=${ProcessGuard.kind()} " +
                "pid=${android.os.Process.myPid()}"
        )
        return try {
            // Start from the caller's context (the foreground
            // activity) to keep the FGS-start exemption unambiguous.
            val intent = Intent(context, IslandService::class.java)
            if (Build.VERSION.SDK_INT >= 26) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
            DiagLog.log(
                DiagLog.STATE,
                "coreStarter result reason=$reason started=true"
            )
            true
        } catch (t: Throwable) {
            DiagLog.log(
                DiagLog.STATE,
                "coreStarter result reason=$reason started=false " +
                    "FAILED ${t.javaClass.simpleName}"
            )
            false
        }
    }

    /** Throttled variant for the settings poll loop. */
    fun startThrottled(
        context: Context,
        reason: String,
        throttleMs: Long = POLL_THROTTLE_MS
    ): Boolean {
        val now = System.currentTimeMillis()
        if (!shouldAttempt(lastAttemptMs, now, throttleMs)) {
            return false
        }
        return start(context, reason)
    }
}

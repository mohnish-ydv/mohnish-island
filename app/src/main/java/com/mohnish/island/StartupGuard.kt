package com.mohnish.island

import androidx.compose.runtime.Composable

/**
 * Startup surface gate (v4.2.45, hardened v446). Compose
 * forbids try/catch around composable invocations, so the
 * crash boundary is the uncaught-exception handler in
 * IslandApplication. In safe mode heavy surfaces render
 * their fallback only. The safe read fails CLOSED: an
 * unreadable prefs store means safe, never "carry on"
 * (v445 returned false on Throwable — protection off
 * exactly when it was needed).
 */
@Composable
fun SafeCompose(
    name: String,
    fallback: @Composable () -> Unit = {},
    content: @Composable () -> Unit
) {
    val safe = try { Prefs.safeMode } catch (t: Throwable) { true }
    if (safe) fallback() else content()
}

/**
 * Launch-marker loop breaker (v446), pure so it is unit
 * testable: a launch whose previous marker is inside the
 * window is a rapid relaunch — the previous process died
 * young (crash/ANR/native kill the handler may never have
 * seen). The 2nd rapid launch enters safe mode. A healthy
 * process clears the marker after 10s, so ordinary restarts
 * (update, swipe-kill + reopen minutes later, system kill)
 * never accumulate. Clock moving backwards resets rather
 * than safe-locking the user.
 */
object LaunchLoopLogic {
    const val WINDOW_MS = 60_000L
    const val HEALTHY_CLEAR_MS = 10_000L

    data class Decision(val count: Int, val enterSafe: Boolean)

    fun evaluate(
        prevAtMs: Long,
        prevCount: Int,
        nowMs: Long,
        windowMs: Long = WINDOW_MS
    ): Decision {
        val delta = nowMs - prevAtMs
        val rapid = prevAtMs > 0L && delta in 0..windowMs
        val count = if (rapid) prevCount.coerceAtLeast(1) + 1 else 1
        return Decision(count = count, enterSafe = count >= 2)
    }
}

/**
 * What the uncaught handler may do (v446), pure for tests.
 * Relaunch is only for a first, main-thread crash: that is
 * the user staring at a dead app, who should land on the
 * safe screen once. A background-thread crash, or any crash
 * while already safe, just commits the flag, cancels the
 * revival nets and delegates to the system handler — no
 * surprise activity launch over whatever the user is doing,
 * and never a relaunch+kill loop.
 */
object CrashGuardLogic {
    enum class Action { RELAUNCH_SAFE_SCREEN, DELEGATE }

    fun decide(wasSafe: Boolean, isMainThread: Boolean): Action =
        if (!wasSafe && isMainThread) {
            Action.RELAUNCH_SAFE_SCREEN
        } else {
            Action.DELEGATE
        }
}

/**
 * Structure-only crash record (v447): exception class,
 * thread, time and stack frames (class.method:line).
 * The exception MESSAGE is never included — it can embed
 * notification/user content. Pure for tests.
 */
object CrashRecordLogic {
    fun format(
        error: Throwable,
        threadName: String,
        nowMs: Long
    ): String {
        val sb = StringBuilder()
        sb.append("crashGuard FAILED ")
            .append(error.javaClass.name)
            .append(" thread=").append(threadName)
            .append(" atMs=").append(nowMs)
        var cause: Throwable? = error
        var depth = 0
        while (cause != null && depth < 3) {
            if (depth > 0) {
                sb.append("\ncausedBy ")
                    .append(cause.javaClass.name)
            }
            cause.stackTrace.take(12).forEach { f ->
                sb.append("\n  at ")
                    .append(f.className).append('.')
                    .append(f.methodName).append(':')
                    .append(f.lineNumber)
            }
            cause = cause.cause
            depth++
        }
        return sb.toString().take(4000)
    }
}

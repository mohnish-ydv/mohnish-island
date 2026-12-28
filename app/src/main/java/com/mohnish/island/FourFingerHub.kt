package com.mohnish.island

import android.content.Context

/**
 * Four-finger hold: REMOVED in v4.2.43, code dormant.
 *
 * It needed the Shizuku shell process reading the
 * touchscreen evdev node continuously — Shizuku running
 * always, restarted after every reboot. That breaks the
 * locked rule: Shizuku is one-time permission only, the
 * app must then work by itself. On the owner's phone it
 * also simply never fired (Shizuku not running, watcher
 * never bound, app silent) while the toggle sat default
 * ON claiming a feature that did not exist.
 *
 * Honest replacement summon routes: long-press the empty
 * notch (unchanged), Hold Power button (default-
 * assistant role, AssistantEntry), and the Toolbox
 * Quick Settings tile. No double-tap, no edge bar.
 *
 * The evdev bind/start path is deleted. ShellService
 * stays (other one-time shell work uses it) but its
 * touch watch is never started. FourFingerLogic and the
 * glow renderer stay dormant for their tests; nothing
 * sets a glow summon any more. The old
 * four_finger_summon pref is ignored — existing ON
 * values migrate to off in effect, and the Tap & press
 * toggle is gone so nothing can turn it back on.
 */
object FourFingerHub {

    /** Dormant: never binds Shizuku, never watches touch. */
    fun start(context: Context) {
        DiagLog.log(
            DiagLog.SOURCE,
            "fourfinger removed dormant (shizuku one-time rule)"
        )
    }

    /** Dormant: kept so old callers compile unchanged. */
    fun refresh(context: Context) { }

    /** Dormant: nothing is watching, nothing to stop. */
    fun stop() { }
}

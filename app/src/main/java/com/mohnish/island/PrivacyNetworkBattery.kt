package com.mohnish.island

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import java.util.Locale
import kotlin.math.abs

// Privacy Pause + Network speed + Battery Saver policy
// (new file, coordinator integrates). Pure decision logic
// only: no receivers, no TrafficStats reads, no prefs writes
// happen here — the coordinator feeds snapshots in and acts
// on the returned decision. No INTERNET involved anywhere.

// ------------------------------------------------------------------
// 5) Privacy Pause — BT audio disconnects while media plays
// ------------------------------------------------------------------

object PrivacyPauseLogic {

    /** Default ON with NO user toggle (owner rule): this is a
     *  safety behaviour, not a setting. Do not add a pref. */
    const val ENABLED: Boolean = true

    /** Ignore repeat disconnect events inside this window
     *  (BT stacks often fire ACL + A2DP + HFP together). */
    const val DEBOUNCE_MS: Long = 2_000L

    enum class Event {
        BT_AUDIO_DISCONNECTED,
        BT_AUDIO_CONNECTED,
        OTHER
    }

    enum class Route { BLUETOOTH, SPEAKER, WIRED, UNKNOWN }

    /** Everything the coordinator must snapshot at event time,
     *  BEFORE Android re-routes audio to the speaker. */
    data class Snapshot(
        val event: Event,
        val mediaPlaying: Boolean,
        /** Route media was actually using just before the event. */
        val routeBefore: Route,
        val callActive: Boolean = false,
        val dndActive: Boolean = false
    )

    enum class Reason {
        PAUSE_NOW,
        NOT_A_DISCONNECT,
        NOTHING_PLAYING,
        ALREADY_ON_SPEAKER,
        NOT_ON_BLUETOOTH,
        CALL_ACTIVE,
        DND_ACTIVE,
        DEBOUNCED
    }

    data class Decision(
        val shouldPause: Boolean,
        val reason: Reason
    )

    /**
     * Pause media when Bluetooth audio disconnects mid-playback
     * so it does not blast out of the phone speaker.
     *
     * Guards (do nothing):
     * - call active: call audio routing is the dialer's job;
     *   pausing here fights it.
     * - DND active: user has silenced the phone deliberately;
     *   do not fight their audio state.
     * - speaker already: media was already audible on speaker
     *   before the disconnect (BT was connected but unused),
     *   so nothing private is about to leak.
     * - wired/unknown route: disconnect did not affect output.
     *
     * [lastPauseAtMs] = when we last issued a pause (0 = never);
     * repeat events within [DEBOUNCE_MS] are ignored.
     */
    fun decide(
        snapshot: Snapshot,
        nowMs: Long,
        lastPauseAtMs: Long = 0L
    ): Decision {
        fun no(reason: Reason) = Decision(false, reason)
        if (snapshot.event != Event.BT_AUDIO_DISCONNECTED)
            return no(Reason.NOT_A_DISCONNECT)
        if (!snapshot.mediaPlaying)
            return no(Reason.NOTHING_PLAYING)
        if (snapshot.callActive)
            return no(Reason.CALL_ACTIVE)
        if (snapshot.dndActive)
            return no(Reason.DND_ACTIVE)
        when (snapshot.routeBefore) {
            Route.SPEAKER -> return no(Reason.ALREADY_ON_SPEAKER)
            Route.WIRED, Route.UNKNOWN ->
                return no(Reason.NOT_ON_BLUETOOTH)
            Route.BLUETOOTH -> Unit
        }
        if (lastPauseAtMs > 0L &&
            nowMs - lastPauseAtMs in 0 until DEBOUNCE_MS
        ) return no(Reason.DEBOUNCED)
        return Decision(true, Reason.PAUSE_NOW)
    }
}

// ------------------------------------------------------------------
// 6) Network speed from TrafficStats deltas (opt-in)
// ------------------------------------------------------------------

object NetworkSpeedLogic {

    /** Opt-in only: coordinator stores this pref (default
     *  false) and only polls TrafficStats while enabled. */
    const val PREF_KEY: String = "network_speed_enabled"
    const val DEFAULT_ENABLED: Boolean = false

    /** TrafficStats returns -1 (UNSUPPORTED) on some devices. */
    const val UNSUPPORTED: Long = -1L

    /** One TrafficStats read: getTotalRxBytes/TxBytes + time. */
    data class Sample(
        val rxBytes: Long,
        val txBytes: Long,
        val atMs: Long
    )

    data class Speed(
        val downBytesPerSec: Double,
        val upBytesPerSec: Double
    ) {
        val totalBytesPerSec: Double
            get() = downBytesPerSec + upBytesPerSec
    }

    /**
     * Speed between two samples, or null when it cannot be
     * known honestly:
     * - either counter UNSUPPORTED (-1) or negative,
     * - non-positive time delta,
     * - counter went backwards (reboot / stats reset) —
     *   coordinator should drop the sample and re-baseline
     *   instead of showing a fake spike.
     */
    fun speedBetween(prev: Sample, cur: Sample): Speed? {
        if (prev.rxBytes < 0 || prev.txBytes < 0 ||
            cur.rxBytes < 0 || cur.txBytes < 0
        ) return null
        val dtMs = cur.atMs - prev.atMs
        if (dtMs <= 0L) return null
        val dRx = cur.rxBytes - prev.rxBytes
        val dTx = cur.txBytes - prev.txBytes
        if (dRx < 0 || dTx < 0) return null
        val secs = dtMs / 1000.0
        return Speed(dRx / secs, dTx / secs)
    }

    /** Exponential smoothing so the pill does not jitter.
     *  [alpha] 0..1, higher = snappier. */
    fun smooth(
        previous: Speed?, current: Speed, alpha: Double = 0.4
    ): Speed {
        if (previous == null) return current
        val a = alpha.coerceIn(0.0, 1.0)
        return Speed(
            previous.downBytesPerSec * (1 - a) +
                current.downBytesPerSec * a,
            previous.upBytesPerSec * (1 - a) +
                current.upBytesPerSec * a
        )
    }

    /** "0 B/s", "512 B/s", "1.5 KB/s", "12 MB/s", "1.2 GB/s".
     *  One decimal, trailing ".0" trimmed; >=100 no decimal. */
    fun format(bytesPerSec: Double): String {
        if (bytesPerSec.isNaN() || bytesPerSec <= 0.0)
            return "0 B/s"
        val units = arrayOf("B/s", "KB/s", "MB/s", "GB/s")
        var value = bytesPerSec
        var unit = 0
        while (value >= 1000.0 && unit < units.lastIndex) {
            value /= 1000.0
            unit++
        }
        val text = when {
            unit == 0 -> value.toLong().toString()
            value >= 100.0 ->
                String.format(Locale.US, "%.0f", value)
            else -> String.format(Locale.US, "%.1f", value)
                .removeSuffix(".0")
        }
        return "$text ${units[unit]}"
    }

    /** Pill text, e.g. "↓ 1.5 MB/s  ↑ 320 KB/s". */
    fun formatPair(speed: Speed): String =
        "↓ ${format(speed.downBytesPerSec)}" +
            "  ↑ ${format(speed.upBytesPerSec)}"

    /** Compact wing text (v4.2.78): "↓1.5M" / "↑320K".
     *  The idle pill wings are ~52dp; the full pair at
     *  readable size cannot share them with time+battery,
     *  so wings carry down-left / up-right while traffic
     *  flows and the expanded idle card shows the pair. */
    fun formatWing(bytesPerSec: Double): String {
        if (bytesPerSec.isNaN() || bytesPerSec <= 0.0)
            return "0"
        val units = arrayOf("", "K", "M", "G")
        var value = bytesPerSec
        var unit = 0
        while (value >= 1000.0 && unit < units.lastIndex) {
            value /= 1000.0
            unit++
        }
        val text = when {
            unit == 0 -> value.toLong().toString()
            value >= 100.0 ->
                String.format(Locale.US, "%.0f", value)
            else -> String.format(Locale.US, "%.1f", value)
                .removeSuffix(".0")
        }
        return text + units[unit]
    }

    fun formatDownWing(speed: Speed): String =
        "↓" + formatWing(speed.downBytesPerSec)

    fun formatUpWing(speed: Speed): String =
        "↑" + formatWing(speed.upBytesPerSec)

    /** Show only when opted in and there is real traffic
     *  (idle pill stays clean). [idleThresholdBps] total. */
    fun shouldShow(
        enabled: Boolean,
        speed: Speed?,
        idleThresholdBps: Double = 1024.0
    ): Boolean =
        enabled && speed != null &&
            speed.totalBytesPerSec >= idleThresholdBps
}

@Composable
fun NetworkSpeedText(
    speed: NetworkSpeedLogic.Speed?,
    modifier: Modifier = Modifier
) {
    if (speed != null) {
        Text(
            NetworkSpeedLogic.formatPair(speed),
            modifier = modifier
        )
    }
}

// ------------------------------------------------------------------
// 7) Battery Saver mode policy
// ------------------------------------------------------------------

object BatterySaverPolicy {

    /** Coordinator pref keys (user toggle + suggestion state). */
    const val PREF_KEY: String = "island_battery_saver"
    const val PREF_SUGGEST_DISMISSED_AT: String =
        "island_battery_saver_suggest_dismissed_at"
    const val DEFAULT_ENABLED: Boolean = false

    /** Motion cap while saving. 30fps keeps springs readable
     *  without paying 60/90/120Hz frame costs. */
    const val SAVER_FPS_CAP: Int = 30
    /** 0 = uncapped (normal mode). */
    const val NORMAL_FPS_CAP: Int = 0

    const val LOW_BATTERY_PERCENT: Int = 15
    /** Do not re-suggest within a day of a dismissal. */
    const val SUGGEST_COOLDOWN_MS: Long = 24L * 60 * 60 * 1000

    data class Input(
        val userEnabled: Boolean,
        val systemPowerSaveMode: Boolean,
        val batteryPercent: Int,
        val isCharging: Boolean,
        val suggestionDismissedAtMs: Long = 0L,
        val nowMs: Long = 0L
    )

    data class Policy(
        val active: Boolean,
        /** Frame cap for island motion; 0 = uncapped. */
        val motionFpsCap: Int,
        val blurEnabled: Boolean,
        /** Opaque island surface (no translucency sampling). */
        val opaqueSurface: Boolean,
        /** Glow/pet decorative animation allowed. */
        val decorativeAnimationEnabled: Boolean,
        /** INVARIANT: saver never hides the island. */
        val islandVisible: Boolean = true,
        /** Show a one-tap "turn on Island Battery Saver?"
         *  suggestion (auto-suggest, never auto-enable). */
        val suggestEnable: Boolean,
        val suggestReason: String?
    )

    fun policy(input: Input): Policy {
        val active = input.userEnabled
        val lowBattery = !input.isCharging &&
            input.batteryPercent in 0..LOW_BATTERY_PERCENT
        val wantsSuggest = !active &&
            (input.systemPowerSaveMode || lowBattery)
        val cooledDown = input.suggestionDismissedAtMs <= 0L ||
            input.nowMs - input.suggestionDismissedAtMs >=
            SUGGEST_COOLDOWN_MS
        val suggest = wantsSuggest && cooledDown
        return Policy(
            active = active,
            motionFpsCap =
                if (active) SAVER_FPS_CAP else NORMAL_FPS_CAP,
            blurEnabled = !active,
            opaqueSurface = active,
            decorativeAnimationEnabled = !active,
            islandVisible = true,
            suggestEnable = suggest,
            suggestReason = when {
                !suggest -> null
                input.systemPowerSaveMode ->
                    "System Battery Saver is on"
                else ->
                    "Battery is at ${input.batteryPercent}%"
            }
        )
    }

    /** Frame interval for a cap; 0 cap = no throttling. */
    fun frameIntervalMs(fpsCap: Int): Long =
        if (fpsCap <= 0) 0L else 1000L / fpsCap

    /** Should a frame at [nowMs] be drawn given the last
     *  drawn frame and the policy cap? 1ms tolerance so a
     *  30fps cap does not drift to ~28fps on 60Hz panels. */
    fun shouldDrawFrame(
        policy: Policy, lastFrameAtMs: Long, nowMs: Long
    ): Boolean {
        val interval = frameIntervalMs(policy.motionFpsCap)
        if (interval <= 0L || lastFrameAtMs <= 0L) return true
        return abs(nowMs - lastFrameAtMs) >= interval - 1
    }
}

/** Auto-suggest card; coordinator shows it only when
 *  policy.suggestEnable and records dismissal time. */
@Composable
fun BatterySaverSuggestion(
    reason: String,
    onEnable: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier.padding(16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(
            "$reason. Turn on Island Battery Saver?",
            modifier = Modifier.weight(1f)
        )
        Button(onClick = onEnable) { Text("Turn on") }
        OutlinedButton(onClick = onDismiss) { Text("No") }
    }
}

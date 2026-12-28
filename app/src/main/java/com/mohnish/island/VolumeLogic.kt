package com.mohnish.island

import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Pure decisions for the volume sheet.
 *
 * No-Shizuku rework (owner order 2026-12-21: Shizuku is a
 * one-time permission only, never an always-on dependency):
 * the adjust-step loop and the shell-identity fallback are
 * deleted. Root hang they caused: at a 160-step stream the
 * adjust loop ping-ponged up to 162 main-thread
 * adjustStreamVolume+getStreamVolume IPC pairs per slider
 * release, on top of per-frame writes.
 *
 * Replacement contract:
 * - Slider writes are percent-quantised (<=101 distinct
 *   values however fine the stream is), coalesced
 *   latest-wins over [COALESCE_MS], and applied off-main.
 * - A forced (release/tap) write is settle-verified by
 *   readback polls at [SETTLE_POLL_MS], classified
 *   verified/snapped/clamped/failed; the UI displays the
 *   settled value, never the requested one.
 * - The device step quantum is learned from settled
 *   readbacks, persisted, and requests are quantised to
 *   that grid so snapped writes stop looking like failures.
 * - Silent uses DND policy access, never Shizuku; without
 *   it the route is an explanatory popup.
 *
 * Everything here is Android-free so it is unit-testable;
 * the Handler/AudioManager wiring lives in VolumeSource
 * (Sources.kt) and the UI in VolumeCard (IslandCards.kt).
 */
object VolumeLogic {

    /** Auto-hide delay after the last interaction (owner: ~2-3s). */
    const val AUTO_HIDE_MS = 2_600L

    /** Swipe-up distance (dp) that dismisses the sheet. */
    const val SWIPE_UP_DISMISS_DP = 52f

    /** Card height the slider-zone geometry is computed against. */
    const val CARD_HEIGHT_DP = 104f

    /**
     * Bottom band of the card owned by the slider (touch row +
     * padding). A swipe starting here is a slider drag and must
     * never dismiss, however vertical it gets.
     */
    const val SLIDER_ZONE_DP = 44f

    /** Latest-wins write coalescing window. */
    const val COALESCE_MS = 50L

    /** Settle-verification readback polls after a forced write. */
    val SETTLE_POLL_MS = listOf(80L, 200L, 450L)

    /** Window in which a volume broadcast is our own write. */
    const val SELF_SUPPRESS_MS = 700L

    /** External-observer coalescing window (CapsuleHub). */
    const val OBSERVER_COALESCE_MS = 150L

    // Ringer modes mirror AudioManager constants (kept as plain
    // ints so this file stays Android-free):
    // SILENT = 0, VIBRATE = 1, NORMAL = 2.
    const val MODE_SILENT = 0
    const val MODE_VIBRATE = 1
    const val MODE_NORMAL = 2

    /** Segmented control order: Ring | Vibrate | Mute. */
    val SEGMENT_MODES = listOf(MODE_NORMAL, MODE_VIBRATE, MODE_SILENT)

    fun segmentIndexForMode(mode: Int): Int =
        SEGMENT_MODES.indexOf(mode).coerceAtLeast(0)

    fun modeForSegment(index: Int): Int =
        SEGMENT_MODES[index.coerceIn(0, SEGMENT_MODES.lastIndex)]

    // ---------------- Auto-hide ----------------

    /** Deadline for a fresh interaction at [nowMs]. */
    fun deadlineAfter(nowMs: Long): Long = nowMs + AUTO_HIDE_MS

    /**
     * May the timer fire now? Only while the volume sheet is the
     * open sheet, the finger is off the controls, and the deadline
     * (last interaction + [AUTO_HIDE_MS]) has passed. A stale timer
     * from an earlier open/interaction carries an old generation
     * and never fires.
     */
    fun isAutoHideDue(
        nowMs: Long,
        deadlineMs: Long,
        interacting: Boolean,
        sheetIsVolume: Boolean,
        timerGeneration: Long,
        currentGeneration: Long
    ): Boolean =
        sheetIsVolume &&
            !interacting &&
            timerGeneration == currentGeneration &&
            nowMs >= deadlineMs

    /** Ms left before auto-hide; 0 when due, never negative. */
    fun remainingMs(nowMs: Long, deadlineMs: Long): Long =
        (deadlineMs - nowMs).coerceAtLeast(0L)

    // ---------------- Swipe-up dismiss guard ----------------

    /** True when the touch started in the slider's bottom band. */
    fun downInSliderZone(
        downYDp: Float,
        cardHeightDp: Float = CARD_HEIGHT_DP
    ): Boolean = downYDp >= cardHeightDp - SLIDER_ZONE_DP

    /**
     * Swipe-up dismiss decision. Requires a clearly vertical
     * upward drag past [SWIPE_UP_DISMISS_DP] that did NOT start on
     * the slider. Horizontal/diagonal drags and slider drags
     * never dismiss.
     */
    fun swipeUpDismiss(
        dxDp: Float,
        dyDp: Float,
        downOnSlider: Boolean
    ): Boolean {
        if (downOnSlider) return false
        if (dyDp > -SWIPE_UP_DISMISS_DP) return false
        return abs(dyDp) > abs(dxDp) * 1.4f
    }

    /**
     * Content follow while swiping up: damped, capped, up only.
     * Returns translationY in dp (<= 0).
     */
    fun swipeFollowDp(dyDp: Float): Float =
        (dyDp * 0.35f).coerceIn(-28f, 0f)

    // ---------------- Slider maths ----------------

    /** Fraction for a touch x inside a track of [widthPx]. */
    fun fractionForX(xPx: Float, widthPx: Float): Float {
        if (widthPx <= 0f) return 0f
        return (xPx / widthPx).coerceIn(0f, 1f)
    }

    /** Discrete stream step for [fraction] of [maxStep]. */
    fun stepForFraction(fraction: Float, maxStep: Int): Int {
        val max = maxStep.coerceAtLeast(1)
        return (fraction.coerceIn(0f, 1f) * max).roundToInt()
            .coerceIn(0, max)
    }

    /** Display percent for a discrete [step] of [maxStep]. */
    fun percentForStep(step: Int, maxStep: Int): Int {
        val max = maxStep.coerceAtLeast(1)
        return (step.coerceIn(0, max) * 100f / max).roundToInt()
            .coerceIn(0, 100)
    }

    /**
     * Percent quantisation: the slider only ever requests
     * whole percents. At a 160-step stream that caps distinct
     * writes at 101 (and the coalescer caps the rate), where
     * raw step mapping emitted a write per step crossed.
     */
    fun percentForFraction(fraction: Float): Int =
        (fraction.coerceIn(0f, 1f) * 100f).roundToInt()
            .coerceIn(0, 100)

    /** Stream step for a whole [percent], on the learned grid. */
    fun stepForPercent(
        percent: Int, maxStep: Int, quantum: Int = 1
    ): Int {
        val max = maxStep.coerceAtLeast(1)
        val raw = (percent.coerceIn(0, 100) * max / 100f)
            .roundToInt().coerceIn(0, max)
        return quantiseStep(raw, quantum, max)
    }

    /** Nearest step on a [quantum] grid; 0 and [maxStep] exact. */
    fun quantiseStep(step: Int, quantum: Int, maxStep: Int): Int {
        val max = maxStep.coerceAtLeast(1)
        val clamped = step.coerceIn(0, max)
        if (quantum <= 1 || clamped == 0 || clamped == max) {
            return clamped
        }
        val snapped = (clamped.toFloat() / quantum).roundToInt() *
            quantum
        return snapped.coerceIn(0, max)
    }

    /**
     * Write dedupe against the last emitted percent. [force]
     * (finger release / tap) always settles, even at the same
     * percent, so the final value is verified against hardware.
     */
    /** AudioManager.FLAG_PLAY_SOUND (kept as a plain int so
     *  this file stays Android-free). */
    const val FLAG_PLAY_SOUND = 4

    /**
     * Write flags: the confirmation sound plays ONLY on the
     * forced release/tap write (and only above mute) — never
     * per drag frame (v4.2.60).
     */
    fun writeFlags(force: Boolean, step: Int): Int =
        if (force && step > 0) FLAG_PLAY_SOUND else 0

    /** Direction to step from [current] toward [target]. */
    fun adjustDirection(current: Int, target: Int): Int =
        when {
            current < target -> 1
            current > target -> -1
            else -> 0
        }

    /** Coarse-grid snap tolerance: one hardware step on a
     *  160-index/16-step device is 10 index points. */
    fun snapToleranceFor(maxStep: Int): Int =
        (maxStep.coerceAtLeast(1) / 16).coerceAtLeast(1)

    fun shouldApplyPercent(
        percent: Int, lastEmittedPercent: Int, force: Boolean
    ): Boolean = force || percent != lastEmittedPercent

    /** Step-level dedupe (kept for geometry callers/tests). */
    fun shouldApplyStep(
        step: Int,
        lastAppliedStep: Int,
        force: Boolean
    ): Boolean = force || step != lastAppliedStep

    // ---------------- Geometry / verification ----------------

    /**
     * Stream geometry: a fresh positive read always wins over
     * the cache (a bogus early read — e.g. 0 before the audio
     * policy is up, coerced to 1 — must never pin the slider).
     * A failed read keeps the cache, floored at 1.
     */
    fun freshMaxStep(cachedMaxStep: Int, readMaxStep: Int): Int =
        if (readMaxStep > 0) readMaxStep
        else cachedMaxStep.coerceAtLeast(1)

    /** True only when the stream really sits at [requestedStep]. */
    fun writeVerified(requestedStep: Int, readbackStep: Int): Boolean =
        requestedStep == readbackStep

    /** Percent the UI must show after a write: the readback's. */
    fun reconciledPercent(readbackStep: Int, maxStep: Int): Int =
        percentForStep(readbackStep, maxStep)

    // ---------------- Settle classification ----------------

    enum class Settle {
        /** Readback is exactly the requested step. */
        VERIFIED,

        /** Device snapped the request to its own step grid. */
        SNAPPED,

        /** Moved, then held short of the request (policy /
         *  safe-volume clamp): settled, but not where asked. */
        CLAMPED,

        /** Never moved, unreadable, or still moving at the
         *  last poll: the write did not land. */
        FAILED
    }

    /**
     * Classify settle [polls] (readbacks at [SETTLE_POLL_MS],
     * -1 = unreadable) for a write of [requested] from
     * [before]. [snapTolerance] is the learned quantum: a
     * stable readback within it of the request is a grid
     * snap, not a failure.
     */
    fun classifySettle(
        requested: Int,
        before: Int,
        polls: List<Int>,
        snapTolerance: Int,
        maxStep: Int
    ): Settle {
        val reads = polls.filter { it >= 0 }
        if (reads.isEmpty()) return Settle.FAILED
        val last = reads.last()
        if (last == requested) return Settle.VERIFIED
        val stable = reads.size == 1 ||
            reads[reads.lastIndex] == reads[reads.lastIndex - 1]
        if (abs(last - requested) <= snapTolerance.coerceAtLeast(1)) {
            return Settle.SNAPPED
        }
        if (!stable) return Settle.FAILED
        // Stable but far: clamped only if it actually moved
        // toward the request and stopped (or sits on a rail).
        // Unmoved from [before] means the write was ignored.
        val movedToward = before >= 0 && last != before &&
            abs(last - requested) < abs(before - requested)
        val onRail = last == 0 || last == maxStep
        return if (movedToward || onRail) Settle.CLAMPED
        else Settle.FAILED
    }

    // ---------------- Learned step quantum ----------------

    /**
     * Learned device grid. [quantum] is only trusted for
     * quantising after >=2 distinct settled observations: one
     * settled value (e.g. 96 of 160) gcds with the max to a
     * far too coarse grid (32); two (96, 104) pin it (8).
     */
    data class QuantumState(
        val quantum: Int = 1,
        val observations: Int = 0,
        val lastSettled: Int = -1
    ) {
        /** Grid to quantise requests to right now. */
        val trustedQuantum: Int
            get() = if (observations >= 2) quantum.coerceAtLeast(1)
            else 1
    }

    /**
     * Fold one settled readback into the grid estimate:
     * quantum = gcd(maxStep, every distinct settled step).
     * A fine device settles on requested percent steps whose
     * gcd with the max collapses to 1; a coarse device
     * settles only on grid points and the gcd is its quantum.
     * Rails (0/max) carry no grid information.
     */
    fun learnQuantum(
        state: QuantumState, settledStep: Int, maxStep: Int
    ): QuantumState {
        if (maxStep <= 1 || settledStep <= 0 ||
            settledStep >= maxStep ||
            settledStep == state.lastSettled
        ) return state
        val base = if (state.observations == 0) maxStep
        else state.quantum
        val learned = gcd(base, settledStep).coerceAtLeast(1)
        return QuantumState(
            quantum = learned,
            observations = state.observations + 1,
            lastSettled = settledStep
        )
    }

    private fun gcd(a: Int, b: Int): Int {
        var x = abs(a); var y = abs(b)
        while (y != 0) { val t = x % y; x = y; y = t }
        return x
    }

    // ---------------- Silent route (no Shizuku) ----------------

    enum class SilentRoute {
        /** Pre-Android-15: setRingerMode(SILENT) directly. */
        DIRECT,

        /** Android 15+: DND policy access unblocks silent. */
        POLICY,

        /** No policy access: explain via popup, offer the
         *  DND-access settings screen. Never Shizuku. */
        POPUP
    }

    fun silentRoute(sdkInt: Int, policyAccess: Boolean): SilentRoute =
        when {
            sdkInt < 35 -> SilentRoute.DIRECT
            policyAccess -> SilentRoute.POLICY
            else -> SilentRoute.POPUP
        }

    fun silentCapable(sdkInt: Int, policyAccess: Boolean): Boolean =
        silentRoute(sdkInt, policyAccess) != SilentRoute.POPUP

    // ---------------- Observer decisions ----------------

    enum class ObserverDecision {
        /** Our own write echoing back: ignore entirely. */
        SUPPRESS_SELF,

        /** External, but inside the coalesce window: one
         *  trailing apply for the whole burst. */
        COALESCE,

        /** External and quiet: apply now. */
        APPLY
    }

    fun observerDecision(
        isSelf: Boolean,
        nowMs: Long,
        lastApplyMs: Long,
        coalesceMs: Long = OBSERVER_COALESCE_MS
    ): ObserverDecision = when {
        isSelf -> ObserverDecision.SUPPRESS_SELF
        nowMs - lastApplyMs < coalesceMs ->
            ObserverDecision.COALESCE
        else -> ObserverDecision.APPLY
    }
}

/**
 * Latest-wins write coalescer: first offer emits at once
 * (tap responsiveness), offers inside the window replace the
 * pending value and flush once at window end. A forced offer
 * (release) emits immediately and drops any pending value.
 * Pure + clock-injected so the timing is unit-testable; the
 * caller owns the actual timer for [Decision.flushAtMs].
 */
class LatestWinsCoalescer<T>(private val windowMs: Long) {

    /** emit != null: write it now. flushAtMs != null: schedule
     *  one flush then. Both null: already scheduled. */
    data class Decision<T>(val emit: T?, val flushAtMs: Long?)

    private var lastEmitMs = Long.MIN_VALUE / 2
    private var pending: T? = null
    private var flushAtMs: Long? = null

    @Synchronized
    fun offer(value: T, nowMs: Long, force: Boolean): Decision<T> {
        if (force || nowMs - lastEmitMs >= windowMs) {
            pending = null
            flushAtMs = null
            lastEmitMs = nowMs
            return Decision(value, null)
        }
        pending = value
        if (flushAtMs != null) return Decision(null, null)
        val at = lastEmitMs + windowMs
        flushAtMs = at
        return Decision(null, at)
    }

    @Synchronized
    fun flush(nowMs: Long): Decision<T> {
        val value = pending ?: return Decision(null, null)
        val at = flushAtMs
        if (at != null && nowMs < at) return Decision(null, at)
        pending = null
        flushAtMs = null
        lastEmitMs = nowMs
        return Decision(value, null)
    }

    @Synchronized
    fun cancelPending() {
        pending = null
        flushAtMs = null
    }
}

/**
 * Self-broadcast suppression: a write notes its value before
 * applying, so the resulting system broadcast (which would
 * otherwise re-read hardware and re-upsert the card on the
 * main thread, per write, mid-drag) is recognised as ours.
 * An unknown broadcast value inside the window is also ours;
 * a known value must match within [tolerance] (the quantum,
 * since the device may snap our request).
 */
class SelfBroadcastSuppressor(
    private val windowMs: Long = VolumeLogic.SELF_SUPPRESS_MS
) {
    @Volatile private var lastValue = Int.MIN_VALUE
    @Volatile private var lastAtMs = Long.MIN_VALUE / 2

    fun noteSelf(value: Int, nowMs: Long) {
        lastValue = value
        lastAtMs = nowMs
    }

    fun isSelf(value: Int?, nowMs: Long, tolerance: Int = 0): Boolean {
        if (nowMs - lastAtMs !in 0..windowMs) return false
        if (value == null) return true
        return abs(value - lastValue) <= tolerance.coerceAtLeast(0)
    }
}

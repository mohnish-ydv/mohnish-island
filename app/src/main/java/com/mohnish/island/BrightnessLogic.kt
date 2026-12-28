package com.mohnish.island

import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Pure decisions for the brightness sheet.
 *
 * No-Shizuku rework (owner order 2026-12-21): every shell
 * route is deleted. The only write route is the app's own
 * Settings identity under WRITE_SETTINGS; without it the
 * route is [Route.NONE] and the UI explains via popup with
 * a route to the grant screen.
 *
 * - Manual: write int (1..255) AND float (0..1) so the
 *   panel, QS and other readers agree, then settle-verify
 *   by readback polls (VolumeLogic.SETTLE_POLL_MS).
 * - Adaptive: write float only — it nudges the adaptive
 *   baseline without fighting the engine with an int the
 *   engine will overwrite. Verification tolerance is wider
 *   and the diag is honest: drift is reported as drift,
 *   never dressed up as verified.
 * - Writes are percent-quantised and coalesced latest-wins
 *   (LatestWinsCoalescer, shared with volume), off-main.
 *
 * Android-free so it is unit-testable; Settings wiring
 * lives in BrightnessSource (Sources.kt), UI in
 * BrightnessCard (IslandCards.kt).
 */
object BrightnessLogic {

    /** Compact sheet height: header row + thick slider. */
    const val CARD_HEIGHT_DP = 88f

    /** Bottom band owned by the slider (never swipe-dismiss). */
    const val SLIDER_ZONE_DP = 48f

    /** Auto-hide after last interaction (same as volume). */
    const val AUTO_HIDE_MS = VolumeLogic.AUTO_HIDE_MS

    /** Settings.System.SCREEN_BRIGHTNESS range we write. */
    const val MIN_VALUE = 1
    const val MAX_VALUE = 255

    /** Settings.System float brightness key (0..1). Written
     *  by literal: the public constant is not on every OEM
     *  build, the key itself is. */
    const val FLOAT_KEY = "screen_brightness_float"

    /** Manual readback tolerance: OEMs may quantise a step. */
    const val VERIFY_TOLERANCE = 2

    /** Manual snap tolerance: stable within this = grid snap. */
    const val SNAP_TOLERANCE = 10

    /** Adaptive float readback tolerance for "verified". */
    const val ADAPTIVE_VERIFY_TOLERANCE = 0.03f

    /** Adaptive float drift still displayed as settled. */
    const val ADAPTIVE_DRIFT_TOLERANCE = 0.12f

    // ---------------- Value maths ----------------

    /** Raw 1..255 value for a slider [fraction] (never 0:
     *  a black screen the user cannot undo from the pill). */
    fun valueForFraction(fraction: Float): Int =
        (fraction.coerceIn(0f, 1f) * MAX_VALUE).roundToInt()
            .coerceIn(MIN_VALUE, MAX_VALUE)

    /** Raw value for a whole [percent] (write quantisation). */
    fun valueForPercent(percent: Int): Int =
        valueForFraction(percent.coerceIn(0, 100) / 100f)

    fun fractionForValue(value: Int): Float =
        value.coerceIn(0, MAX_VALUE) / MAX_VALUE.toFloat()

    fun percentForValue(value: Int): Int =
        (fractionForValue(value) * 100f).roundToInt()
            .coerceIn(0, 100)

    fun percentForFraction(fraction: Float): Int =
        percentForValue(valueForFraction(fraction))

    /** Float setting value for a whole [percent]. */
    fun floatForPercent(percent: Int): Float =
        percent.coerceIn(0, 100) / 100f

    fun percentForFloat(value: Float): Int =
        (value.coerceIn(0f, 1f) * 100f).roundToInt()
            .coerceIn(0, 100)

    /**
     * Write dedupe against the last emitted percent; [force]
     * (release/tap) always settle-verifies the final value.
     */
    fun shouldApply(
        percent: Int, lastEmittedPercent: Int, force: Boolean
    ): Boolean = force || percent != lastEmittedPercent

    /** True only when the setting really sits at [requested]. */
    fun writeVerified(requested: Int, readback: Int): Boolean =
        readback in MIN_VALUE..MAX_VALUE &&
            abs(requested - readback) <= VERIFY_TOLERANCE

    /** Percent the UI must show after a write: readback's. */
    fun reconciledPercent(readback: Int): Int =
        percentForValue(readback)

    // ---------------- Settle classification ----------------

    /**
     * Manual settle: same verified/snapped/clamped/failed
     * contract as volume, with brightness tolerances. A
     * readback inside [VERIFY_TOLERANCE] counts verified
     * even if not exact (OEM quantisation).
     */
    fun classifyManualSettle(
        requested: Int, before: Int, polls: List<Int>
    ): VolumeLogic.Settle {
        val reads = polls.filter { it in MIN_VALUE..MAX_VALUE }
        if (reads.isNotEmpty() &&
            writeVerified(requested, reads.last())
        ) return VolumeLogic.Settle.VERIFIED
        return VolumeLogic.classifySettle(
            requested, before, polls,
            snapTolerance = SNAP_TOLERANCE, maxStep = MAX_VALUE
        )
    }

    enum class AdaptiveSettle {
        /** Float readback within verify tolerance. */
        VERIFIED,

        /** Adaptive engine moved the baseline: settled
         *  elsewhere, displayed honestly, not "verified". */
        DRIFTED,

        /** No readable float, or drift beyond tolerance. */
        FAILED
    }

    fun classifyAdaptiveSettle(
        requested: Float, polls: List<Float>
    ): AdaptiveSettle {
        val reads = polls.filter { it in 0f..1f }
        if (reads.isEmpty()) return AdaptiveSettle.FAILED
        val diff = abs(reads.last() - requested.coerceIn(0f, 1f))
        return when {
            diff <= ADAPTIVE_VERIFY_TOLERANCE ->
                AdaptiveSettle.VERIFIED
            diff <= ADAPTIVE_DRIFT_TOLERANCE ->
                AdaptiveSettle.DRIFTED
            else -> AdaptiveSettle.FAILED
        }
    }

    // ---------------- Write routes (no Shizuku) ----------------

    enum class Route {
        /** App identity Settings write (WRITE_SETTINGS). */
        SETTINGS,

        /** No WRITE_SETTINGS: inert, popup explains and
         *  routes to the grant screen. */
        NONE
    }

    fun route(canWrite: Boolean): Route =
        if (canWrite) Route.SETTINGS else Route.NONE

    /** Can the adaptive toggle itself be written? */
    fun canToggleAdaptive(canWrite: Boolean): Boolean = canWrite

    // ---------------- Sun fill ----------------

    /** Sun disc fill 0..1: how full the sun reads. */
    fun sunFill(fraction: Float): Float =
        fraction.coerceIn(0f, 1f)

    /** Sun core radius as a fraction of icon size: the disc
     *  visibly grows with level, rays lengthen/brighten. */
    fun sunCoreRadius(fraction: Float): Float =
        0.09f + 0.13f * sunFill(fraction)

    fun sunRayOuter(fraction: Float): Float =
        0.34f + 0.12f * sunFill(fraction)

    fun sunRayAlpha(fraction: Float): Float =
        0.25f + 0.75f * sunFill(fraction)
}

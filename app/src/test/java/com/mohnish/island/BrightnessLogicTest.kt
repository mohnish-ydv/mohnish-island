package com.mohnish.island

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Compact brightness sheet: value maths, verified-write
 *  decisions, route choice, sun fill. Pure logic. */
class BrightnessLogicTest {

    @Test fun valueNeverZeroNeverOverMax() {
        assertEquals(1, BrightnessLogic.valueForFraction(0f))
        assertEquals(1, BrightnessLogic.valueForFraction(-1f))
        assertEquals(255, BrightnessLogic.valueForFraction(1f))
        assertEquals(255, BrightnessLogic.valueForFraction(2f))
        assertEquals(128, BrightnessLogic.valueForFraction(0.5f))
    }

    @Test fun percentRoundTrip() {
        assertEquals(0, BrightnessLogic.percentForValue(1))
        assertEquals(50, BrightnessLogic.percentForValue(128))
        assertEquals(100, BrightnessLogic.percentForValue(255))
        assertEquals(100, BrightnessLogic.percentForFraction(1f))
        assertEquals(
            BrightnessLogic.percentForValue(200),
            BrightnessLogic.reconciledPercent(200))
    }

    @Test fun dedupeAgainstEmittedPercent() {
        assertFalse(BrightnessLogic.shouldApply(128, 128, false))
        assertTrue(BrightnessLogic.shouldApply(129, 128, false))
        // Release/tap always writes, even at the same value.
        assertTrue(BrightnessLogic.shouldApply(128, 128, true))
        // Unknown cache (-1) always writes.
        assertTrue(BrightnessLogic.shouldApply(128, -1, false))
    }

    @Test fun verifiedOnlyOnRealReadback() {
        assertTrue(BrightnessLogic.writeVerified(128, 128))
        assertTrue(BrightnessLogic.writeVerified(128, 130))
        assertFalse(BrightnessLogic.writeVerified(128, 140))
        assertFalse(BrightnessLogic.writeVerified(128, -1))
        assertFalse(BrightnessLogic.writeVerified(128, 0))
    }

    @Test fun routeIsSettingsOrNoneOnly() {
        // WRITE_SETTINGS held: app-identity Settings write,
        // adaptive or not. No shell route exists anymore.
        assertEquals(
            BrightnessLogic.Route.SETTINGS,
            BrightnessLogic.route(canWrite = true))
        assertEquals(
            BrightnessLogic.Route.NONE,
            BrightnessLogic.route(canWrite = false))
        assertTrue(BrightnessLogic.canToggleAdaptive(true))
        assertFalse(BrightnessLogic.canToggleAdaptive(false))
    }

    @Test fun manualSettleClassification() {
        // Verified within OEM tolerance, not only exact.
        assertEquals(
            VolumeLogic.Settle.VERIFIED,
            BrightnessLogic.classifyManualSettle(
                128, 60, listOf(130)))
        // Snapped: stable inside snap tolerance.
        assertEquals(
            VolumeLogic.Settle.SNAPPED,
            BrightnessLogic.classifyManualSettle(
                128, 60, listOf(120, 120, 120)))
        // Clamped: moved, held short.
        assertEquals(
            VolumeLogic.Settle.CLAMPED,
            BrightnessLogic.classifyManualSettle(
                230, 60, listOf(180, 180, 180)))
        // Failed: never moved / unreadable.
        assertEquals(
            VolumeLogic.Settle.FAILED,
            BrightnessLogic.classifyManualSettle(
                230, 60, listOf(60, 60, 60)))
        assertEquals(
            VolumeLogic.Settle.FAILED,
            BrightnessLogic.classifyManualSettle(
                230, 60, listOf(-1, -1, -1)))
    }

    @Test fun adaptiveSettleHonestDrift() {
        assertEquals(
            BrightnessLogic.AdaptiveSettle.VERIFIED,
            BrightnessLogic.classifyAdaptiveSettle(
                0.50f, listOf(0.52f)))
        // Engine drifted the baseline: reported as drift,
        // never verified; settled percent is the drifted one.
        assertEquals(
            BrightnessLogic.AdaptiveSettle.DRIFTED,
            BrightnessLogic.classifyAdaptiveSettle(
                0.50f, listOf(0.55f, 0.58f, 0.58f)))
        assertEquals(58, BrightnessLogic.percentForFloat(0.58f))
        assertEquals(
            BrightnessLogic.AdaptiveSettle.FAILED,
            BrightnessLogic.classifyAdaptiveSettle(
                0.50f, listOf(0.90f, 0.90f, 0.90f)))
        assertEquals(
            BrightnessLogic.AdaptiveSettle.FAILED,
            BrightnessLogic.classifyAdaptiveSettle(
                0.50f, listOf(-1f, -1f, -1f)))
        // Adaptive tolerance is wider than manual verify.
        assertTrue(
            BrightnessLogic.ADAPTIVE_DRIFT_TOLERANCE >
                BrightnessLogic.ADAPTIVE_VERIFY_TOLERANCE)
    }

    @Test fun percentQuantisedWritesAndFloat() {
        assertEquals(1, BrightnessLogic.valueForPercent(0))
        assertEquals(128, BrightnessLogic.valueForPercent(50))
        assertEquals(255, BrightnessLogic.valueForPercent(100))
        assertEquals(0.5f, BrightnessLogic.floatForPercent(50), 0.001f)
        assertEquals(
            "screen_brightness_float", BrightnessLogic.FLOAT_KEY)
        assertFalse(BrightnessLogic.shouldApply(50, 50, false))
        assertTrue(BrightnessLogic.shouldApply(51, 50, false))
        assertTrue(BrightnessLogic.shouldApply(50, 50, true))
    }

    @Test fun sunFillsWithLevel() {
        assertEquals(0f, BrightnessLogic.sunFill(0f), 0.001f)
        assertEquals(1f, BrightnessLogic.sunFill(1f), 0.001f)
        assertTrue(
            BrightnessLogic.sunCoreRadius(1f) >
                BrightnessLogic.sunCoreRadius(0f))
        assertTrue(
            BrightnessLogic.sunRayOuter(1f) >
                BrightnessLogic.sunRayOuter(0f))
        assertTrue(
            BrightnessLogic.sunRayAlpha(1f) >
                BrightnessLogic.sunRayAlpha(0f))
        assertEquals(
            1f, BrightnessLogic.sunRayAlpha(1f), 0.001f)
    }

    @Test fun compactSheetGeometry() {
        // Header 30 + gap 8 + slider 30 + padding 20 = 88,
        // no empty band; slider downs never swipe-dismiss.
        assertEquals(88f, BrightnessLogic.CARD_HEIGHT_DP, 0.01f)
        assertTrue(VolumeLogic.downInSliderZone(
            80f, BrightnessLogic.CARD_HEIGHT_DP))
        assertFalse(VolumeLogic.downInSliderZone(
            20f, BrightnessLogic.CARD_HEIGHT_DP))
        assertEquals(
            VolumeLogic.AUTO_HIDE_MS,
            BrightnessLogic.AUTO_HIDE_MS)
    }
}

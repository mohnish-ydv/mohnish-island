package com.mohnish.island

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/** v4.2.43 torch: 4 segments, hardware scaling, honest degrade. */
class TorchLogicTest {

    @Test fun fractionMapsToRealSegmentsOnly() {
        assertEquals(1, TorchLogic.levelForFraction(0f))
        assertEquals(1, TorchLogic.levelForFraction(0.01f))
        assertEquals(1, TorchLogic.levelForFraction(0.25f))
        // Nearest segment: label never reads ahead of beam.
        assertEquals(1, TorchLogic.levelForFraction(0.26f))
        assertEquals(1, TorchLogic.levelForFraction(0.37f))
        assertEquals(2, TorchLogic.levelForFraction(0.38f))
        assertEquals(2, TorchLogic.levelForFraction(0.5f))
        assertEquals(2, TorchLogic.levelForFraction(0.62f))
        assertEquals(3, TorchLogic.levelForFraction(0.75f))
        assertEquals(3, TorchLogic.levelForFraction(0.87f))
        assertEquals(4, TorchLogic.levelForFraction(0.88f))
        assertEquals(4, TorchLogic.levelForFraction(1f))
        assertEquals(4, TorchLogic.levelForFraction(2f))
    }

    @Test fun percentIsAlwaysASegment() {
        assertEquals(25, TorchLogic.percentForLevel(1))
        assertEquals(50, TorchLogic.percentForLevel(2))
        assertEquals(75, TorchLogic.percentForLevel(3))
        assertEquals(100, TorchLogic.percentForLevel(4))
        assertEquals(0.25f, TorchLogic.fractionForLevel(1), 0.001f)
        assertEquals(1f, TorchLogic.fractionForLevel(4), 0.001f)
    }

    @Test fun percentNeverExceeds100() {
        // v4.2.43 verdict: % up to 160. Every entry point clamps.
        assertEquals(100, TorchLogic.clampPercent(160))
        assertEquals(0, TorchLogic.clampPercent(-5))
        assertEquals(100, TorchLogic.percentForLevel(7))
        assertEquals(4, TorchLogic.levelForPercent(160))
        assertEquals(1, TorchLogic.levelForPercent(0))
        assertEquals(100, TorchLogic.displayPercentForCard(160))
        assertEquals(75, TorchLogic.displayPercentForCard(75))
        assertEquals(25, TorchLogic.displayPercentForCard(30))
    }

    @Test fun beamGeometryStaysInsideCard() {
        for (width in listOf(280f, 320f, 374f, 420f)) {
            // Includes spring-overshoot fractions past both ends.
            for (f in listOf(-0.4f, 0f, 0.25f, 0.5f, 0.75f, 1f, 1.6f)) {
                val g = TorchLogic.beamGeometry(f, width)
                assertTrue(g.fraction in 0.25f..1f)
                assertTrue("arc right ${g.arcRightDp} > $width",
                    g.arcRightDp <= width - 4f)
                assertTrue(g.endXDp <= width)
                assertTrue("glow ${g.glowHalfDp} overflows box",
                    g.glowHalfDp <= TorchLogic.BEAM_BOX_HEIGHT_DP / 2f)
            }
        }
    }

    @Test fun arcEndpointsAreBeamCorners() {
        for (f in listOf(0.25f, 0.5f, 0.75f, 1f)) {
            val g = TorchLogic.beamGeometry(f, 374f)
            for (deg in listOf(g.arcStartDeg,
                g.arcStartDeg + g.arcSweepDeg)) {
                val rad = Math.toRadians(deg.toDouble())
                val x = g.arcCenterXDp + g.arcRadiusDp * cos(rad)
                val y = g.arcRadiusDp * sin(rad)
                assertEquals(g.endXDp.toDouble(), x, 0.01)
                assertEquals(g.arcHalfHeightDp.toDouble(), abs(y), 0.01)
            }
        }
    }

    @Test fun fingerMappingMatchesBeamEnd() {
        for (width in listOf(320f, 374f)) {
            for (level in 1..4) {
                val f = TorchLogic.fractionForLevel(level)
                val g = TorchLogic.beamGeometry(f, width)
                assertEquals(f,
                    TorchLogic.fractionForBeamX(g.endXDp, width),
                    0.001f)
            }
            // Hard floor: beam never vanishes below 25%.
            assertEquals(0.25f,
                TorchLogic.fractionForBeamX(0f, width), 0f)
            assertEquals(0.25f,
                TorchLogic.fractionForBeamX(-500f, width), 0f)
            assertEquals(1f,
                TorchLogic.fractionForBeamX(width + 500f, width), 0f)
        }
    }

    @Test fun continuousPercentFollowsBeamClamped() {
        assertEquals(25, TorchLogic.continuousPercent(0f))
        assertEquals(25, TorchLogic.continuousPercent(0.1f))
        assertEquals(63, TorchLogic.continuousPercent(0.625f))
        assertEquals(100, TorchLogic.continuousPercent(1f))
        assertEquals(100, TorchLogic.continuousPercent(1.6f))
        assertEquals(0.25f, TorchLogic.clampFraction(-1f), 0f)
        assertEquals(1f, TorchLogic.clampFraction(2f), 0f)
    }

    @Test fun hysteresisPreventsBoundaryFlicker() {
        // Boundary 1<->2 at 0.375, dead band +/-0.02.
        assertEquals(1, TorchLogic.levelWithHysteresis(0.39f, 1))
        assertEquals(2, TorchLogic.levelWithHysteresis(0.40f, 1))
        assertEquals(2, TorchLogic.levelWithHysteresis(0.36f, 2))
        assertEquals(1, TorchLogic.levelWithHysteresis(0.35f, 2))
        // Multi-segment jump in one move still lands.
        assertEquals(4, TorchLogic.levelWithHysteresis(1f, 1))
        assertEquals(1, TorchLogic.levelWithHysteresis(0.25f, 4))
        assertEquals(3, TorchLogic.levelWithHysteresis(0.75f, 3))
    }

    @Test fun honestyGateBinaryOnly() {
        assertTrue(TorchLogic.binaryOnly(1, true))
        assertTrue(!TorchLogic.binaryOnly(1, false))
        assertTrue(!TorchLogic.binaryOnly(4, true))
    }

    @Test fun hardwareScalingAcrossAdvertisedMax() {
        // max=4: identity.
        assertEquals(1, TorchLogic.hardwareLevel(1, 4))
        assertEquals(2, TorchLogic.hardwareLevel(2, 4))
        assertEquals(3, TorchLogic.hardwareLevel(3, 4))
        assertEquals(4, TorchLogic.hardwareLevel(4, 4))
        // max=10: spread across the range, ends exact.
        assertEquals(1, TorchLogic.hardwareLevel(1, 10))
        assertEquals(4, TorchLogic.hardwareLevel(2, 10))
        assertEquals(7, TorchLogic.hardwareLevel(3, 10))
        assertEquals(10, TorchLogic.hardwareLevel(4, 10))
        // max=2: only two physical steps exist.
        assertEquals(1, TorchLogic.hardwareLevel(1, 2))
        assertEquals(2, TorchLogic.hardwareLevel(4, 2))
    }

    @Test fun maxOneIsPlainOnlyDegrade() {
        // K12x advertised max=1: no strength call, beam/% show
        // the desired level (owner order), physical steps
        // unproven pending phone verdict.
        assertNull(TorchLogic.hardwareLevel(1, 1))
        assertNull(TorchLogic.hardwareLevel(4, 1))
        assertNull(TorchLogic.hardwareLevel(4, 0))
    }

    @Test fun hardwareReadbackSyncsSegment() {
        assertEquals(1, TorchLogic.levelForHardware(1, 10))
        assertEquals(2, TorchLogic.levelForHardware(4, 10))
        assertEquals(3, TorchLogic.levelForHardware(7, 10))
        assertEquals(4, TorchLogic.levelForHardware(10, 10))
        assertEquals(4, TorchLogic.levelForHardware(1, 1))
    }
}

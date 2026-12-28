package com.mohnish.island

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** J2 pill/quick-alert motion pure logic (v4.2.43). */
class PillMotionLogicTest {

    @Test fun entranceStagingIconLeadsText() {
        assertEquals(0f, PillMotionLogic.iconAlpha(0f), 0.001f)
        assertEquals(1f, PillMotionLogic.iconAlpha(1f), 0.001f)
        assertEquals(0f, PillMotionLogic.textAlpha(0f), 0.001f)
        assertEquals(1f, PillMotionLogic.textAlpha(1f), 0.001f)
        // Icon is ahead of text mid-entrance.
        assertTrue(
            PillMotionLogic.iconAlpha(0.4f) >
                PillMotionLogic.textAlpha(0.4f)
        )
        // Settled transforms are identity.
        assertEquals(1f, PillMotionLogic.iconScale(1f), 0.001f)
        assertEquals(1f, PillMotionLogic.textScale(1f), 0.001f)
        assertEquals(0f, PillMotionLogic.textShiftXDp(1f), 0.001f)
        assertEquals(0f, PillMotionLogic.iconShiftYDp(1f), 0.001f)
    }

    @Test fun easingsExactEndpointsMonotonic() {
        for (f in listOf(
            PillMotionLogic::easeOutQuint,
            PillMotionLogic::easeOutExpo,
            PillMotionLogic::iconProgress
        )) {
            assertEquals(0f, f(0f), 0.001f)
            assertEquals(1f, f(1f), 0.001f)
            var prev = 0f
            for (i in 0..20) {
                val v = f(i / 20f)
                assertTrue(v >= prev - 0.0001f); prev = v
            }
        }
        // Front-loaded: past halfway by 40% of the window.
        assertTrue(PillMotionLogic.iconProgress(0.4f) > 0.6f)
        // Mild back-out overshoots slightly, settles exact.
        assertTrue(PillMotionLogic.easeOutBackMild(0.8f) > 1f)
        assertEquals(
            1f, PillMotionLogic.easeOutBackMild(1f), 0.001f
        )
    }

    @Test fun markDelayedThenPops() {
        val dur = 1_100L
        assertEquals(
            0f, PillMotionLogic.markProgress(0L, dur), 0.001f
        )
        assertEquals(
            0f, PillMotionLogic.markProgress(400L, dur), 0.001f
        )
        assertEquals(
            1f, PillMotionLogic.markProgress(2_000L, dur), 0.001f
        )
        assertEquals(1f, PillMotionLogic.markScale(1f), 0.001f)
        assertEquals(0f, PillMotionLogic.markRotationDeg(1f), 0.001f)
        assertEquals(1f, PillMotionLogic.markAlpha(1f), 0.001f)
    }

    @Test fun growTiedContent() {
        assertEquals(0f, PillMotionLogic.growAlpha(0f), 0.001f)
        assertEquals(1f, PillMotionLogic.growAlpha(1f), 0.001f)
        assertEquals(1f, PillMotionLogic.growScale(1f), 0.001f)
        assertTrue(PillMotionLogic.growScale(0f) < 1f)
    }

    @Test fun presetAdjustment() {
        val base = PillMotionLogic.adjusted(0.82f, 380f, "Smooth")
        assertEquals(0.82f, base.first, 0.001f)
        assertEquals(380f, base.second, 0.001f)
        val snappy = PillMotionLogic.adjusted(0.82f, 380f, "Snappy")
        assertTrue(snappy.second > base.second)
        assertTrue(snappy.first > base.first)
        val bouncy = PillMotionLogic.adjusted(0.82f, 380f, "Bouncy")
        assertTrue(bouncy.first < base.first)
        // Damping never leaves the sane spring range.
        assertTrue(
            PillMotionLogic.adjusted(0.4f, 380f, "Bouncy")
                .first >= 0.68f
        )
        assertTrue(
            PillMotionLogic.adjusted(1f, 380f, "Snappy")
                .first <= 1f
        )
    }

    @Test fun callPulseAndValuePop() {
        val (s0, a0) = PillMotionLogic.callPulse(0f)
        val (s1, a1) = PillMotionLogic.callPulse(1f)
        assertTrue(s1 > s0); assertTrue(a0 > a1)
        assertEquals(0f, a1, 0.001f)
        assertEquals(
            1f, PillMotionLogic.callGlyphScale(0f), 0.001f
        )
        assertTrue(PillMotionLogic.valuePopScale(0f) > 1f)
        assertEquals(
            1f, PillMotionLogic.valuePopScale(1f), 0.001f
        )
    }
}

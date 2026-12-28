package com.mohnish.island

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

// v4.2.43 spec gaps + clutter: design tokens are the single
// source, card motion stays inside the researched ranges,
// and the morph perf budget is pure logic. Device p95 is
// NOT claimed here: Macrobenchmark/gfxinfo on the phone
// decide; these tests only pin the budget maths and hook.
class DesignTokensPerfTest {

    @Test
    fun cardRadiusIsCanonical36() {
        assertEquals(36, DesignTokens.CardRadiusDp)
        assertEquals(
            Tokens.CARD_RADIUS_DP, DesignTokens.CardRadiusDp
        )
    }

    @Test
    fun rowHeightsAre52And64() {
        assertEquals(52, DesignTokens.rowHeightDp(false))
        assertEquals(64, DesignTokens.rowHeightDp(true))
        assertTrue(DesignTokens.RowHeightDp >= 48)
    }

    @Test
    fun homePowerCardShrunkFrom190() {
        assertEquals(136, DesignTokens.HomePowerCardDp)
        // Circle 80 + glow 2x20 must fit inside.
        assertTrue(DesignTokens.HomePowerCardDp >= 120)
    }

    @Test
    fun contentDelayAndBlurInSpecRange() {
        assertTrue(DesignTokens.ContentDelayMs in 70..150)
        assertTrue(DesignTokens.ContentBlurDp <= 8f)
        assertTrue(DesignTokens.ContentBlurDp > 0f)
    }

    @Test
    fun chargingDurationInSpecRange() {
        assertTrue(DesignTokens.ChargingMs in 450..600)
    }

    @Test
    fun percentileNearestRank() {
        val samples = (1..100).map { it.toDouble() }
        assertEquals(95.0, MorphPerfLogic.p95(samples), 0.0)
        assertEquals(99.0, MorphPerfLogic.p99(samples), 0.0)
        assertEquals(0.0, MorphPerfLogic.p95(emptyList()), 0.0)
    }

    @Test
    fun budgetNeedsSamplesAndBothPercentiles() {
        assertFalse(MorphPerfLogic.withinBudget(emptyList()))
        assertTrue(
            MorphPerfLogic.withinBudget(
                List(100) { 4.0 }
            )
        )
        // p95 over 6ms fails even if most frames are fast.
        val spiky = List(94) { 4.0 } + List(6) { 9.0 }
        assertFalse(MorphPerfLogic.withinBudget(spiky))
        assertEquals(6.0, MorphPerfLogic.P95_BUDGET_MS, 0.0)
        assertEquals(
            8.3, MorphPerfLogic.FRAME_BUDGET_120HZ_MS, 0.0
        )
    }

    @Test
    fun morphRecompositionBudgetIsZero() {
        assertTrue(MorphPerfLogic.recompositionsWithinBudget(0))
        assertFalse(MorphPerfLogic.recompositionsWithinBudget(1))
    }

    @Test
    fun samplerRingWrapsAndRejectsBadSamples() {
        val sampler = MorphFrameSampler(capacity = 3)
        sampler.record(1.0)
        sampler.record(-1.0)
        sampler.record(Double.NaN)
        sampler.record(2.0)
        sampler.record(3.0)
        sampler.record(4.0)
        assertEquals(3, sampler.count)
        assertEquals(
            listOf(4.0, 2.0, 3.0), sampler.snapshot()
        )
        sampler.reset()
        assertEquals(0, sampler.count)
        assertTrue(sampler.snapshot().isEmpty())
    }
}

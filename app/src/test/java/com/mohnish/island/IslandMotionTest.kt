package com.mohnish.island

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

// v4.2.43 animation headline: IslandMotion token invariants.
// These pin the feel rules, not just numbers: exits faster
// than entrances and never bouncing, overshoot only on liquid
// entrances inside the +/-3% geometry clamp, presets transform
// the whole table above safety floors, reduced motion removes
// overshoot/stagger/holds, content timing derives from the
// geometry spring, spring-back carries release velocity.
class IslandMotionTest {

    private val smooth = IslandMotion.tokens(
        AnimPresetLogic.Preset.SMOOTH
    )
    private val snappy = IslandMotion.tokens(
        AnimPresetLogic.Preset.SNAPPY
    )
    private val bouncy = IslandMotion.tokens(
        AnimPresetLogic.Preset.BOUNCY
    )
    private val reduced = IslandMotion.tokens(
        AnimPresetLogic.Preset.SMOOTH, reducedMotion = true
    )

    private fun springs(t: IslandMotion.Tokens) = listOf(
        t.expand, t.collapse, t.arrival, t.pillExit,
        t.swapShrink, t.swapGrow, t.supersedeShrink,
        t.supersedeGrow, t.pillWidth, t.stackHeight,
        t.cardEnter, t.cardExit, t.reorder, t.swipeSettle,
        t.swipeDismiss, t.reveal, t.replyGlide, t.centreShift
    )

    @Test
    fun exitsAreFasterThanEntrances() {
        assertTrue(
            IslandMotion.settleMs(smooth.collapse) <
                IslandMotion.settleMs(smooth.expand)
        )
        assertTrue(
            IslandMotion.settleMs(smooth.pillExit) <
                IslandMotion.settleMs(smooth.arrival)
        )
        assertTrue(
            IslandMotion.settleMs(smooth.cardExit) <
                IslandMotion.settleMs(smooth.cardEnter)
        )
        assertTrue(
            IslandMotion.settleMs(smooth.supersedeShrink) <
                IslandMotion.settleMs(smooth.swapShrink)
        )
        assertTrue(
            IslandMotion.settleMs(smooth.supersedeGrow) <
                IslandMotion.settleMs(smooth.swapGrow)
        )
    }

    @Test
    fun overshootOnlyOnLiquidEntrances() {
        // Liquid entrances: visible 0.8-2.5% settle overshoot.
        listOf(
            smooth.expand, smooth.arrival, smooth.swapGrow,
            smooth.supersedeGrow
        ).forEach {
            val o = IslandMotion.overshootFraction(it)
            assertTrue("overshoot $o", o in 0.008f..0.025f)
        }
        // Exits/dismissals never bounce back into view.
        listOf(
            smooth.collapse, smooth.pillExit, smooth.cardExit,
            smooth.swipeDismiss
        ).forEach {
            assertTrue(
                IslandMotion.overshootFraction(it) < 0.001f
            )
        }
        // Pill calibration width is critically damped: the
        // 136x41 token never jiggles at rest.
        assertEquals(
            0f, IslandMotion.overshootFraction(smooth.pillWidth),
            0f
        )
        // Even Bouncy stays near the +/-3% geometry clamp.
        springs(bouncy).forEach {
            assertTrue(
                IslandMotion.overshootFraction(it) < 0.06f
            )
        }
    }

    @Test
    fun settleTimesInHeadlineRange() {
        // Spec Apple-calm stiffness band for shell springs.
        listOf(
            smooth.expand, smooth.collapse, smooth.arrival,
            smooth.pillExit, smooth.swapShrink, smooth.swapGrow
        ).forEach {
            assertTrue(it.stiffness in 128f..264f)
            assertTrue(it.damping in 0.62f..0.97f)
        }
        assertTrue(IslandMotion.settleMs(smooth.expand) in 400..520)
        assertTrue(
            IslandMotion.settleMs(smooth.collapse) in 300..410
        )
        assertTrue(IslandMotion.settleMs(smooth.arrival) in 430..560)
        // Swap overlaps at the waist with no hold; supersede
        // crosses sooner than swap.
        assertEquals(0L, smooth.swapHoldMs)
        assertTrue(smooth.supersedeCrossMs < smooth.swapCrossMs)
        assertTrue(smooth.swapCrossMs in 100L..200L)
    }

    @Test
    fun presetsTransformWholeTable() {
        // Snappy: every spring stiffer, settles sooner.
        springs(smooth).zip(springs(snappy)).forEach { (a, b) ->
            assertTrue(b.stiffness > a.stiffness)
            assertTrue(
                IslandMotion.settleMs(b) <=
                    IslandMotion.settleMs(a)
            )
        }
        assertTrue(snappy.contentIn.durationMs <
            smooth.contentIn.durationMs)
        // Spec Snappy competitor values.
        assertEquals(380f, snappy.expand.stiffness, 0f)
        assertEquals(0.74f, snappy.expand.damping, 0f)
        assertEquals(280f, snappy.arrival.stiffness, 0f)
        assertEquals(0.60f, snappy.arrival.damping, 0f)
        assertTrue(snappy.swapCrossMs < smooth.swapCrossMs)
        assertTrue(snappy.dragOmega > smooth.dragOmega)
        // Bouncy: damping down but exit floors hold.
        assertTrue(bouncy.expand.damping < smooth.expand.damping)
        listOf(
            bouncy.pillExit, bouncy.swapShrink,
            bouncy.supersedeShrink, bouncy.cardExit,
            bouncy.swipeDismiss
        ).forEach { assertTrue(it.damping >= 0.90f) }
        assertTrue(bouncy.pillWidth.damping >= 0.82f)
        assertTrue(bouncy.dragOmega < smooth.dragOmega)
        // No preset ever exceeds critical damping.
        listOf(smooth, snappy, bouncy).forEach { t ->
            springs(t).forEach {
                assertTrue(it.damping in 0.6f..1.0f)
                assertTrue(it.stiffness > 0f)
            }
        }
    }

    @Test
    fun reducedMotionRemovesOvershootStaggerAndHolds() {
        assertTrue(reduced.reducedMotion)
        springs(reduced).forEach {
            assertEquals(1f, it.damping, 0f)
            assertEquals(
                0f, IslandMotion.overshootFraction(it), 0f
            )
        }
        assertEquals(0L, reduced.swapHoldMs)
        assertEquals(0L, reduced.enterDelayMs(3, isNewCard = false))
        assertEquals(0, reduced.contentInDelayMs(reduced.arrival))
        listOf(
            reduced.contentIn, reduced.contentOut,
            reduced.crossfade, reduced.scrollGlide
        ).forEach {
            assertTrue(it.durationMs in 120..200)
        }
        assertEquals(0L, reduced.swapCrossMs)
        assertTrue(IslandMotion.isReducedMotion(0f))
        assertTrue(!IslandMotion.isReducedMotion(1f))
        assertTrue(!IslandMotion.isReducedMotion(0.5f))
    }

    @Test
    fun contentTimingDerivesFromGeometry() {
        // Slower geometry -> later content; delay is a fixed
        // fraction of settle, so presets stay matched.
        val arrivalDelay = smooth.contentInDelayMs(smooth.arrival)
        // Spec content delay 70-150ms.
        assertTrue(arrivalDelay in 70..150)
        assertTrue(
            snappy.contentInDelayMs(snappy.arrival) < arrivalDelay
        )
        // Content lands as the shell settles, not after it.
        assertTrue(
            arrivalDelay + smooth.contentIn.durationMs <=
                IslandMotion.settleMs(smooth.arrival) + 20
        )
    }

    @Test
    fun stackEnterDelaysStaggerAndCap() {
        assertEquals(0L, smooth.enterDelayMs(0, isNewCard = false))
        assertEquals(
            smooth.addDelayMs,
            smooth.enterDelayMs(2, isNewCard = true)
        )
        val d1 = smooth.enterDelayMs(1, isNewCard = false)
        val d2 = smooth.enterDelayMs(2, isNewCard = false)
        val d9 = smooth.enterDelayMs(9, isNewCard = false)
        assertTrue(d2 > d1)
        assertEquals(smooth.enterDelayCapMs, d9)
        // Spec stack stagger 24ms.
        assertEquals(24L, smooth.staggerMs)
    }

    @Test
    fun springBackCarriesReleaseVelocity() {
        val omega = smooth.dragOmega
        // Zero velocity matches the old analytic spring-back.
        assertEquals(
            PillTransitionLogic.springBackOffset(80f, 120L, omega),
            IslandMotion.springBackOffset(80f, 0f, 120L, omega),
            0.01f
        )
        // Flick toward centre lands sooner (smaller offset).
        val toward = IslandMotion.springBackOffset(
            80f, -900f, 120L, omega
        )
        val still = IslandMotion.springBackOffset(
            80f, 0f, 120L, omega
        )
        assertTrue(abs(toward) < abs(still))
        // Flick away first travels out past the release point.
        val away = IslandMotion.springBackOffset(
            80f, 2000f, 40L, omega
        )
        assertTrue(away > 80f)
        // Always settles to centre, never oscillates forever.
        assertEquals(
            0f,
            IslandMotion.springBackOffset(80f, 900f, 2_000L, omega),
            0.01f
        )
        assertEquals(
            80f,
            IslandMotion.springBackOffset(80f, 900f, 0L, omega),
            0f
        )
    }

    @Test
    fun pillWidthPassesOvershootBand() {
        // Resting token exact: 136dp at progress 1, 28dp dot
        // at 0, liquid overshoot visible past the token and
        // clamped at +3% of travel.
        assertEquals(
            136f, IslandMotion.pillWidthDp(1f, 136f), 0.001f
        )
        assertEquals(
            AnimTokens.PILL_MIN_WIDTH_DP,
            IslandMotion.pillWidthDp(0f, 136f), 0.001f
        )
        assertTrue(IslandMotion.pillWidthDp(1.02f, 136f) > 136f)
        assertEquals(
            IslandMotion.pillWidthDp(1.03f, 136f),
            IslandMotion.pillWidthDp(1.20f, 136f), 0.001f
        )
        assertTrue(IslandMotion.pillWidthDp(-0.02f, 136f) <
            AnimTokens.PILL_MIN_WIDTH_DP)
    }

    @Test
    fun waistAndUnifiedAlpha() {
        // Swap waist ~108dp on the 136 token.
        val waist = IslandMotion.waistProgress(136f)
        assertEquals(
            108f, IslandMotion.pillWidthDp(waist, 136f), 0.5f
        )
        // Waist-jelly: exact at rest/expanded, squeezed
        // mid-landing, height bump + top lift present.
        assertEquals(
            Triple(1f, 0f, 0f), IslandMotion.waistJelly(0f)
        )
        assertEquals(
            Triple(1f, 0f, 0f), IslandMotion.waistJelly(0.5f)
        )
        val (factor, bump, lift) = IslandMotion.waistJelly(0.09f)
        assertTrue(factor in 0.68f..0.74f)
        assertTrue(bump in 1.5f..2.1f)
        assertTrue(lift in -2.6f..-1.9f)
        // Single alpha window: continuous, no reversal pop.
        assertEquals(0f, IslandMotion.contentAlpha(0.35f), 0f)
        assertEquals(0.3f, IslandMotion.contentAlpha(0.5f), 0.001f)
        assertEquals(1f, IslandMotion.contentAlpha(0.85f), 0f)
        var prev = 0f
        for (i in 0..100) {
            val a = IslandMotion.contentAlpha(i / 100f)
            assertTrue(a >= prev && a - prev <= 0.021f)
            prev = a
        }
        assertEquals(8f, IslandMotion.contentBlurDp(0f), 0f)
        assertEquals(0f, IslandMotion.contentBlurDp(1f), 0f)
    }
}

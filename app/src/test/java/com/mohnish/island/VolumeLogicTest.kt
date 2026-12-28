package com.mohnish.island

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** v4.2.32 part C: volume sheet auto-hide, dismiss guard, slider. */
class VolumeLogicTest {

    // ---- Auto-hide ----

    @Test fun autoHideWindowIsTwoToThreeSeconds() {
        assertTrue(VolumeLogic.AUTO_HIDE_MS in 2_000L..3_000L)
        assertEquals(
            10_000L + VolumeLogic.AUTO_HIDE_MS,
            VolumeLogic.deadlineAfter(10_000L)
        )
    }

    @Test fun autoHideFiresOnlyAfterDeadline() {
        val deadline = VolumeLogic.deadlineAfter(10_000L)
        assertFalse(
            VolumeLogic.isAutoHideDue(
                nowMs = deadline - 1, deadlineMs = deadline,
                interacting = false, sheetIsVolume = true,
                timerGeneration = 3, currentGeneration = 3
            )
        )
        assertTrue(
            VolumeLogic.isAutoHideDue(
                nowMs = deadline, deadlineMs = deadline,
                interacting = false, sheetIsVolume = true,
                timerGeneration = 3, currentGeneration = 3
            )
        )
    }

    @Test fun autoHideHeldWhileFingerDown() {
        val deadline = VolumeLogic.deadlineAfter(0L)
        assertFalse(
            VolumeLogic.isAutoHideDue(
                nowMs = deadline + 5_000, deadlineMs = deadline,
                interacting = true, sheetIsVolume = true,
                timerGeneration = 1, currentGeneration = 1
            )
        )
    }

    @Test fun staleTimerAndClosedSheetNeverFire() {
        val deadline = VolumeLogic.deadlineAfter(0L)
        // Timer armed before a later interaction/reopen.
        assertFalse(
            VolumeLogic.isAutoHideDue(
                nowMs = deadline + 1, deadlineMs = deadline,
                interacting = false, sheetIsVolume = true,
                timerGeneration = 1, currentGeneration = 2
            )
        )
        // Sheet already closed / replaced by another sheet.
        assertFalse(
            VolumeLogic.isAutoHideDue(
                nowMs = deadline + 1, deadlineMs = deadline,
                interacting = false, sheetIsVolume = false,
                timerGeneration = 2, currentGeneration = 2
            )
        )
    }

    @Test fun remainingNeverNegative() {
        assertEquals(2_600L, VolumeLogic.remainingMs(0L, 2_600L))
        assertEquals(0L, VolumeLogic.remainingMs(9_999L, 2_600L))
    }

    // ---- Swipe-up dismiss guard ----

    @Test fun swipeUpPastThresholdDismisses() {
        assertTrue(
            VolumeLogic.swipeUpDismiss(
                dxDp = 4f, dyDp = -60f, downOnSlider = false
            )
        )
        assertTrue(
            VolumeLogic.swipeUpDismiss(
                dxDp = -10f, dyDp = -52f, downOnSlider = false
            )
        )
    }

    @Test fun shortOrDownwardSwipeNeverDismisses() {
        assertFalse(
            VolumeLogic.swipeUpDismiss(0f, -51f, downOnSlider = false)
        )
        assertFalse(
            VolumeLogic.swipeUpDismiss(0f, 80f, downOnSlider = false)
        )
        assertFalse(
            VolumeLogic.swipeUpDismiss(0f, 0f, downOnSlider = false)
        )
    }

    @Test fun diagonalDragNeverDismisses() {
        // Mostly horizontal: a slider-style drag, not a dismiss.
        assertFalse(
            VolumeLogic.swipeUpDismiss(-90f, -60f, downOnSlider = false)
        )
        assertFalse(
            VolumeLogic.swipeUpDismiss(50f, -60f, downOnSlider = false)
        )
    }

    @Test fun sliderDragNeverDismisses() {
        assertFalse(
            VolumeLogic.swipeUpDismiss(0f, -200f, downOnSlider = true)
        )
    }

    @Test fun sliderZoneIsBottomBand() {
        // Card 104dp, slider band bottom 44dp -> zone starts 60dp
        // (12 top pad + 38 segmented + 10 gap = slider row top).
        assertFalse(VolumeLogic.downInSliderZone(59f))
        assertTrue(VolumeLogic.downInSliderZone(60f))
        assertTrue(VolumeLogic.downInSliderZone(103f))
        assertFalse(VolumeLogic.downInSliderZone(20f))
    }

    @Test fun swipeFollowIsDampedCappedUpOnly() {
        assertEquals(0f, VolumeLogic.swipeFollowDp(30f), 0.001f)
        assertEquals(-17.5f, VolumeLogic.swipeFollowDp(-50f), 0.001f)
        assertEquals(-28f, VolumeLogic.swipeFollowDp(-400f), 0.001f)
    }

    // ---- Slider maths / write dedupe ----

    @Test fun fractionForXClamps() {
        assertEquals(0f, VolumeLogic.fractionForX(-5f, 200f), 0.001f)
        assertEquals(0.5f, VolumeLogic.fractionForX(100f, 200f), 0.001f)
        assertEquals(1f, VolumeLogic.fractionForX(250f, 200f), 0.001f)
        assertEquals(0f, VolumeLogic.fractionForX(100f, 0f), 0.001f)
    }

    @Test fun stepAndPercentRoundTrip() {
        assertEquals(0, VolumeLogic.stepForFraction(0f, 15))
        assertEquals(15, VolumeLogic.stepForFraction(1f, 15))
        assertEquals(8, VolumeLogic.stepForFraction(0.5f, 15))
        assertEquals(0, VolumeLogic.percentForStep(0, 15))
        assertEquals(53, VolumeLogic.percentForStep(8, 15))
        assertEquals(100, VolumeLogic.percentForStep(15, 15))
    }

    @Test fun writesDedupedToDiscreteSteps() {
        // Same step as last write: no AudioManager call per frame.
        assertFalse(
            VolumeLogic.shouldApplyStep(
                step = 8, lastAppliedStep = 8, force = false
            )
        )
        assertTrue(
            VolumeLogic.shouldApplyStep(
                step = 9, lastAppliedStep = 8, force = false
            )
        )
        // Release/tap always writes the final value.
        assertTrue(
            VolumeLogic.shouldApplyStep(
                step = 8, lastAppliedStep = 8, force = true
            )
        )
        // Nothing applied yet.
        assertTrue(
            VolumeLogic.shouldApplyStep(
                step = 0, lastAppliedStep = -1, force = false
            )
        )
    }

    // ---- Write verification (v4.2.33) ----

    @Test fun freshGeometryReadWinsOverCache() {
        // Bogus early cache (0 coerced to 1) must not pin the
        // slider to steps 0/1 once the real max reads back.
        assertEquals(15, VolumeLogic.freshMaxStep(1, 15))
        assertEquals(30, VolumeLogic.freshMaxStep(15, 30))
        // Failed read keeps the cache, floored at 1.
        assertEquals(15, VolumeLogic.freshMaxStep(15, 0))
        assertEquals(15, VolumeLogic.freshMaxStep(15, -1))
        assertEquals(1, VolumeLogic.freshMaxStep(-1, 0))
    }

    @Test fun writeVerifiedOnlyOnExactReadback() {
        assertTrue(VolumeLogic.writeVerified(11, 11))
        assertFalse(VolumeLogic.writeVerified(11, 7))
        assertFalse(VolumeLogic.writeVerified(11, -1))
        // UI percent after a clamped write is the readback's.
        assertEquals(47, VolumeLogic.reconciledPercent(7, 15))
        assertEquals(73, VolumeLogic.reconciledPercent(11, 15))
    }

    // ---- Percent quantisation (160-step stream) ----

    @Test fun percentQuantisationCaps160StepWrites() {
        // Every slider fraction maps to a whole percent:
        // at most 101 distinct requests on a 160-step
        // stream (raw step mapping emitted up to 161).
        val percents = (0..1000).map {
            VolumeLogic.percentForFraction(it / 1000f)
        }
        assertEquals(101, percents.toSet().size)
        assertEquals(0, VolumeLogic.percentForFraction(0f))
        assertEquals(100, VolumeLogic.percentForFraction(1f))
        assertEquals(50, VolumeLogic.percentForFraction(0.5f))
        // Percent -> step at max 160: endpoints exact,
        // monotonic, never more than 101 distinct steps.
        val steps = (0..100).map {
            VolumeLogic.stepForPercent(it, 160)
        }
        assertEquals(0, steps.first())
        assertEquals(160, steps.last())
        assertEquals(80, VolumeLogic.stepForPercent(50, 160))
        assertTrue(steps.zipWithNext().all { (a, b) -> b >= a })
        assertTrue(steps.toSet().size <= 101)
        // A full 0->100 drag crosses each percent once:
        // writes are bounded by percents, not stream steps.
        assertTrue(
            VolumeLogic.shouldApplyPercent(51, 50, force = false))
        assertFalse(
            VolumeLogic.shouldApplyPercent(50, 50, force = false))
        assertTrue(
            VolumeLogic.shouldApplyPercent(50, 50, force = true))
    }

    // ---- Latest-wins coalescer (50ms) ----

    @Test fun coalescerLatestWinsWithinWindow() {
        val c = LatestWinsCoalescer<Int>(VolumeLogic.COALESCE_MS)
        // First offer emits at once (tap responsiveness).
        assertEquals(10, c.offer(10, 0L, force = false).emit)
        // Inside the window: pending, one flush scheduled.
        val scheduled = c.offer(20, 10L, force = false)
        assertEquals(null, scheduled.emit)
        assertEquals(50L, scheduled.flushAtMs)
        // Newer value replaces pending, no second timer.
        val replaced = c.offer(30, 20L, force = false)
        assertEquals(null, replaced.emit)
        assertEquals(null, replaced.flushAtMs)
        // Early flush reschedules; due flush emits latest.
        assertEquals(50L, c.flush(40L).flushAtMs)
        assertEquals(30, c.flush(50L).emit)
        assertEquals(null, c.flush(60L).emit)
        // After the window, offers emit immediately again.
        assertEquals(40, c.offer(40, 120L, force = false).emit)
    }

    @Test fun coalescerForceEmitsAndDropsPending() {
        val c = LatestWinsCoalescer<Int>(VolumeLogic.COALESCE_MS)
        assertEquals(10, c.offer(10, 0L, force = false).emit)
        c.offer(20, 10L, force = false)
        // Release: final value now, pending dropped.
        assertEquals(25, c.offer(25, 15L, force = true).emit)
        assertEquals(null, c.flush(100L).emit)
    }

    @Test fun coalescerBoundsDragWriteRate() {
        // 60fps drag for 1s across the whole range: emits
        // are bounded by the 50ms window, not by frames.
        val c = LatestWinsCoalescer<Int>(VolumeLogic.COALESCE_MS)
        var emits = 0
        var flushAt: Long? = null
        for (frame in 0..60) {
            val now = frame * 16L
            if (flushAt != null && now >= flushAt) {
                if (c.flush(now).emit != null) emits++
                flushAt = null
            }
            val d = c.offer(frame, now, force = false)
            if (d.emit != null) emits++
            if (d.flushAtMs != null) flushAt = d.flushAtMs
        }
        assertTrue("emits=$emits", emits in 15..25)
    }

    // ---- Self-broadcast suppression / observer ----

    @Test fun selfBroadcastSuppressedExternalApplied() {
        val sup = SelfBroadcastSuppressor()
        sup.noteSelf(80, 1_000L)
        // Our echo, exact and snapped within quantum.
        assertTrue(sup.isSelf(80, 1_100L))
        assertTrue(sup.isSelf(84, 1_100L, tolerance = 8))
        assertFalse(sup.isSelf(84, 1_100L, tolerance = 0))
        // Unknown value inside the window is ours; after
        // the window it is external (hardware keys).
        assertTrue(sup.isSelf(null, 1_600L))
        assertFalse(sup.isSelf(80, 2_000L))
        assertFalse(sup.isSelf(null, 2_000L))
        // A far value inside the window is external.
        assertFalse(sup.isSelf(20, 1_100L, tolerance = 8))
    }

    @Test fun observerDecisionSuppressCoalesceApply() {
        assertEquals(
            VolumeLogic.ObserverDecision.SUPPRESS_SELF,
            VolumeLogic.observerDecision(
                isSelf = true, nowMs = 10_000L, lastApplyMs = 0L))
        assertEquals(
            VolumeLogic.ObserverDecision.COALESCE,
            VolumeLogic.observerDecision(
                isSelf = false, nowMs = 1_100L,
                lastApplyMs = 1_000L))
        assertEquals(
            VolumeLogic.ObserverDecision.APPLY,
            VolumeLogic.observerDecision(
                isSelf = false, nowMs = 2_000L,
                lastApplyMs = 1_000L))
    }

    // ---- Settle classification ----

    @Test fun settlePollSchedule() {
        assertEquals(listOf(80L, 200L, 450L),
            VolumeLogic.SETTLE_POLL_MS)
        assertEquals(50L, VolumeLogic.COALESCE_MS)
    }

    @Test fun settleVerifiedSnappedClampedFailed() {
        // Verified: exact readback, early poll enough.
        assertEquals(
            VolumeLogic.Settle.VERIFIED,
            VolumeLogic.classifySettle(
                80, 40, listOf(80), snapTolerance = 1,
                maxStep = 160))
        // Snapped: stable within the learned quantum.
        assertEquals(
            VolumeLogic.Settle.SNAPPED,
            VolumeLogic.classifySettle(
                100, 40, listOf(96, 96, 96), snapTolerance = 8,
                maxStep = 160))
        // Clamped: moved toward request, held short
        // (safe-volume / policy clamp).
        assertEquals(
            VolumeLogic.Settle.CLAMPED,
            VolumeLogic.classifySettle(
                128, 40, listOf(96, 96, 96), snapTolerance = 1,
                maxStep = 160))
        // Failed: never moved from before (write ignored).
        assertEquals(
            VolumeLogic.Settle.FAILED,
            VolumeLogic.classifySettle(
                128, 40, listOf(40, 40, 40), snapTolerance = 1,
                maxStep = 160))
        // Failed: unreadable, and still moving at last poll.
        assertEquals(
            VolumeLogic.Settle.FAILED,
            VolumeLogic.classifySettle(
                128, 40, listOf(-1, -1, -1), snapTolerance = 1,
                maxStep = 160))
        assertEquals(
            VolumeLogic.Settle.FAILED,
            VolumeLogic.classifySettle(
                128, 40, listOf(60, 80, 100), snapTolerance = 1,
                maxStep = 160))
    }

    // ---- Learned quantum ----

    @Test fun quantumLearnedFromSettledGrid() {
        var state = VolumeLogic.QuantumState()
        assertEquals(1, state.trustedQuantum)
        // One settled value is not trusted (96 gcd 160 = 32
        // would be far too coarse to quantise to).
        state = VolumeLogic.learnQuantum(state, 96, 160)
        assertEquals(1, state.observations)
        assertEquals(1, state.trustedQuantum)
        // Second distinct grid point pins the quantum: 8.
        state = VolumeLogic.learnQuantum(state, 104, 160)
        assertEquals(8, state.quantum)
        assertEquals(8, state.trustedQuantum)
        // Requests now land on the device grid.
        assertEquals(96, VolumeLogic.quantiseStep(99, 8, 160))
        assertEquals(104, VolumeLogic.quantiseStep(101, 8, 160))
        assertEquals(0, VolumeLogic.quantiseStep(0, 8, 160))
        assertEquals(160, VolumeLogic.quantiseStep(160, 8, 160))
        assertEquals(
            104, VolumeLogic.stepForPercent(63, 160, quantum = 8))
        // Rails and repeats teach nothing.
        assertEquals(
            state, VolumeLogic.learnQuantum(state, 104, 160))
        assertEquals(
            state, VolumeLogic.learnQuantum(state, 0, 160))
        assertEquals(
            state, VolumeLogic.learnQuantum(state, 160, 160))
    }

    @Test fun quantumCollapsesToOneOnFineDevice() {
        var state = VolumeLogic.QuantumState()
        state = VolumeLogic.learnQuantum(state, 101, 160)
        state = VolumeLogic.learnQuantum(state, 53, 160)
        assertEquals(1, state.quantum)
        assertEquals(1, state.trustedQuantum)
    }

    // ---- Silent route (DND policy, never Shizuku) ----

    @Test fun silentRouteBySdkAndPolicyAccess() {
        assertEquals(
            VolumeLogic.SilentRoute.DIRECT,
            VolumeLogic.silentRoute(34, policyAccess = false))
        assertEquals(
            VolumeLogic.SilentRoute.POLICY,
            VolumeLogic.silentRoute(35, policyAccess = true))
        assertEquals(
            VolumeLogic.SilentRoute.POPUP,
            VolumeLogic.silentRoute(35, policyAccess = false))
        assertTrue(VolumeLogic.silentCapable(34, false))
        assertTrue(VolumeLogic.silentCapable(36, true))
        assertFalse(VolumeLogic.silentCapable(36, false))
    }

    // ---- Segmented order ----

    @Test fun segmentOrderRingVibrateMute() {
        assertEquals(
            listOf(
                VolumeLogic.MODE_NORMAL,
                VolumeLogic.MODE_VIBRATE,
                VolumeLogic.MODE_SILENT
            ),
            VolumeLogic.SEGMENT_MODES
        )
        assertEquals(
            0, VolumeLogic.segmentIndexForMode(VolumeLogic.MODE_NORMAL)
        )
        assertEquals(
            1, VolumeLogic.segmentIndexForMode(VolumeLogic.MODE_VIBRATE)
        )
        assertEquals(
            2, VolumeLogic.segmentIndexForMode(VolumeLogic.MODE_SILENT)
        )
        // Unknown mode falls back to Ring, never crashes.
        assertEquals(0, VolumeLogic.segmentIndexForMode(99))
        assertEquals(
            VolumeLogic.MODE_SILENT, VolumeLogic.modeForSegment(2)
        )
        assertEquals(
            VolumeLogic.MODE_NORMAL, VolumeLogic.modeForSegment(-1)
        )
    }

    // ---- v4.2.61 closed-loop fix ----

    @Test fun adjustDirectionTowardTarget() {
        // Owner diagnostics: requested 0, readback 120/90.
        assertEquals(-1, VolumeLogic.adjustDirection(120, 0))
        assertEquals(-1, VolumeLogic.adjustDirection(90, 0))
        assertEquals(1, VolumeLogic.adjustDirection(90, 160))
        assertEquals(0, VolumeLogic.adjustDirection(90, 90))
    }

    @Test fun exactStepNoQuantumJump() {
        // 56% of 160 is 90, never snapped to a coarse grid.
        assertEquals(90, VolumeLogic.stepForPercent(56, 160, 1))
        assertEquals(0, VolumeLogic.stepForPercent(0, 160, 1))
        assertEquals(160, VolumeLogic.stepForPercent(100, 160, 1))
        assertEquals(10, VolumeLogic.snapToleranceFor(160))
        assertEquals(1, VolumeLogic.snapToleranceFor(15))
    }
}

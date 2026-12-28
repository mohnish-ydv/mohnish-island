package com.mohnish.island

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Audit 2026-12-23 pill tap-not-opening regression tests.
 * Primary: quantised-progress dead-zone killed pill touch.
 * Secondary: stale expanded/sheet, watchdog guard, stackScroll
 * sentinel, auto-hide-off steal guard, gesture dead zones.
 */
class PillTapFixTest {

    // -- Item 1: boolean touch flow, separate from quantised dim --

    @Test fun collapseThroughDeadZoneEndsTouchEnabled() {
        // Exact audit sequence. The old quantised flow emitted
        // bucket 0.05 then 0 (0.024/0.01/0 all bucket to 0), and
        // the collect at raw 0.024 disabled touch with every
        // later 0 suppressed by distinctUntilChanged.
        val progressSeq = listOf(0.03f, 0.024f, 0.01f, 0f)
        assertEquals(
            listOf(0.05f, 0f, 0f, 0f),
            progressSeq.map { PillTapLogic.progressBucket(it) }
        )
        // Boolean flow emissions (distinct consecutive), as the
        // snapshotFlow in IslandRoot now produces them.
        val emissions = progressSeq
            .map { PillTapLogic.touchEnabled(false, it) }
            .fold(mutableListOf<Boolean>()) { acc, v ->
                if (acc.lastOrNull() != v) acc.add(v)
                acc
            }
        assertEquals(listOf(false, true), emissions)
        assertTrue(emissions.last())
    }

    @Test fun touchThresholdBoundary() {
        assertTrue(PillTapLogic.touchEnabled(false, 0f))
        assertTrue(PillTapLogic.touchEnabled(false, 0.02f))
        assertFalse(PillTapLogic.touchEnabled(false, 0.021f))
        assertFalse(PillTapLogic.touchEnabled(false, 1f))
        // Expanded target always yields to the visual window.
        assertFalse(PillTapLogic.touchEnabled(true, 0f))
        assertFalse(PillTapLogic.touchEnabled(true, 0.01f))
    }

    // -- Item 2: poller heal --

    @Test fun pollerHealOnlyWhenCollapsedAndTouchOff() {
        assertTrue(PillTapLogic.healTouchNeeded(
            expanded = false, sheetNull = true, replyNull = true,
            textInputActive = false, touchWanted = false))
        // Already wanted: nothing to heal.
        assertFalse(PillTapLogic.healTouchNeeded(
            false, true, true, false, touchWanted = true))
        // Expanded / sheet / reply / keyboard: touch-off is intent.
        assertFalse(PillTapLogic.healTouchNeeded(
            true, true, true, false, touchWanted = false))
        assertFalse(PillTapLogic.healTouchNeeded(
            false, false, true, false, touchWanted = false))
        assertFalse(PillTapLogic.healTouchNeeded(
            false, true, false, false, touchWanted = false))
        assertFalse(PillTapLogic.healTouchNeeded(
            false, true, true, true, touchWanted = false))
    }

    // -- Item 4: invariant repair --

    @Test fun invariantRepairDecisions() {
        val none = PillTapLogic.InvariantRepair.NONE
        // Healthy collapsed and healthy expanded.
        assertEquals(none, PillTapLogic.invariantRepair(
            expanded = false, cardCount = 1, sheetPresent = false,
            sheetCardPresent = false, textInputActive = false,
            sheetAbsentForMs = 0))
        assertEquals(none, PillTapLogic.invariantRepair(
            expanded = true, cardCount = 2, sheetPresent = true,
            sheetCardPresent = true, textInputActive = false,
            sheetAbsentForMs = 0))
        // Expanded with nothing to expand collapses.
        assertEquals(
            PillTapLogic.InvariantRepair.COLLAPSE_EXPANDED,
            PillTapLogic.invariantRepair(
                expanded = true, cardCount = 0, sheetPresent = false,
                sheetCardPresent = false, textInputActive = false,
                sheetAbsentForMs = 0))
        // Stale sheet: grace first, then clear.
        assertEquals(none, PillTapLogic.invariantRepair(
            expanded = true, cardCount = 1, sheetPresent = true,
            sheetCardPresent = false, textInputActive = false,
            sheetAbsentForMs = PillTapLogic.STALE_SHEET_GRACE_MS - 1))
        assertEquals(
            PillTapLogic.InvariantRepair.CLEAR_STALE_SHEET,
            PillTapLogic.invariantRepair(
                expanded = true, cardCount = 1, sheetPresent = true,
                sheetCardPresent = false, textInputActive = false,
                sheetAbsentForMs = PillTapLogic.STALE_SHEET_GRACE_MS))
        // Never repair under the keyboard.
        assertEquals(none, PillTapLogic.invariantRepair(
            expanded = true, cardCount = 0, sheetPresent = false,
            sheetCardPresent = false, textInputActive = true,
            sheetAbsentForMs = 0))
        assertEquals(none, PillTapLogic.invariantRepair(
            expanded = true, cardCount = 0, sheetPresent = true,
            sheetCardPresent = false, textInputActive = true,
            sheetAbsentForMs = 60_000))
    }

    // -- Item 5: watchdog guard --

    @Test fun watchdogNeverForcesVisualWhileToolboxGuardPending() {
        assertFalse(PillTapLogic.watchdogForceVisualAllowed(true))
        assertTrue(PillTapLogic.watchdogForceVisualAllowed(false))
    }

    // -- Item 7: stackScroll sentinel --

    @Test fun stackScrollSentinelGuards() {
        // Pre-layout sentinel: no spurious bottom fade, no diag,
        // no indicator thumb.
        assertTrue(PillTapLogic.stackAtBottom(0, Int.MAX_VALUE))
        assertFalse(PillTapLogic.stackScrollEndLoggable(Int.MAX_VALUE))
        assertEquals(-1, PillTapLogic.stackMaxForDiag(Int.MAX_VALUE))
        assertNull(StackScrollLogic.indicator(
            contentDp = 600f, viewportDp = 400f,
            valuePx = 0, maxValuePx = Int.MAX_VALUE))
        // Real values keep v4.2.48 behaviour.
        assertFalse(PillTapLogic.stackAtBottom(0, 500))
        assertTrue(PillTapLogic.stackAtBottom(498, 500))
        assertTrue(PillTapLogic.stackAtBottom(500, 500))
        assertTrue(PillTapLogic.stackScrollEndLoggable(500))
        assertFalse(PillTapLogic.stackScrollEndLoggable(0))
        assertEquals(500, PillTapLogic.stackMaxForDiag(500))
    }

    // -- Item 8: auto-hide-off steal guard cap --

    @Test fun stealGuardCapsAtTenSecondsWhenAutoHideOff() {
        fun steal(ageMs: Long, displayMs: Long) =
            LivePriorityLogic.shouldSteal(
                isNewCard = true, isStatusStore = true,
                isPreview = false, expanded = false,
                currentIsCall = false, newIsCall = false,
                currentIsTransientNotif = true,
                currentAgeMs = ageMs, notifDisplayMs = displayMs
            )
        // Until-dismissed (Long.MAX_VALUE): fresh pill still
        // protected inside 10s, steal allowed after it. Before
        // the fix the stale pill blocked steals forever.
        assertFalse(steal(1_000L, Long.MAX_VALUE))
        assertFalse(steal(9_999L, Long.MAX_VALUE))
        assertTrue(steal(10_000L, Long.MAX_VALUE))
        assertTrue(steal(60_000L, Long.MAX_VALUE))
        // Finite display times are unchanged.
        assertFalse(steal(1_000L, 5_000L))
        assertTrue(steal(6_000L, 5_000L))
    }

    // -- Item 9: gesture tolerance --

    @Test fun verticalDriftWithinToleranceStillTaps() {
        // 18dp tap tolerance at density 3 = 54px; 17dp drift.
        val r = PillGestureReducer(
            pillWidthPx = { 408f }, touchSlopPx = 24f,
            tapMovePx = 54f
        )
        r.onDown(200f, 60f, 0)
        assertEquals(GestureEffect.Tap, r.onUp(204f, 111f, 150, 1, false))
    }

    @Test fun driftedSlowPressSettlingBackStillTaps() {
        val r = PillGestureReducer(
            pillWidthPx = { 224f }, touchSlopPx = 16f,
            tapMovePx = 36f
        )
        r.onDown(100f, 40f, 0)
        // Drifted out: long-press timer does not fire.
        assertEquals(GestureEffect.None, r.onLongPressTimeout(100f, 95f))
        // Settled back and released past 400ms: tap, not silence.
        assertEquals(GestureEffect.Tap, r.onUp(102f, 42f, 500, 1, false))
    }

    @Test fun firedLongPressAndLongHoldAreNotTaps() {
        val r = PillGestureReducer(
            pillWidthPx = { 224f }, touchSlopPx = 16f,
            tapMovePx = 36f
        )
        r.onDown(100f, 40f, 0)
        assertEquals(
            GestureEffect.LongPress, r.onLongPressTimeout(102f, 41f))
        assertEquals(GestureEffect.None, r.onUp(102f, 41f, 500, 1, false))

        val r2 = PillGestureReducer(
            pillWidthPx = { 224f }, touchSlopPx = 16f,
            tapMovePx = 36f
        )
        r2.onDown(100f, 40f, 0)
        assertEquals(GestureEffect.None, r2.onLongPressTimeout(100f, 95f))
        // Past the slow-tap ceiling: still None.
        assertEquals(
            GestureEffect.None,
            r2.onUp(102f, 42f, PillGestureReducer.SLOW_TAP_MAX_MS, 1, false))
    }

    // -- 2026-12-27: ACTION_CANCEL / ACTION_OUTSIDE conflation --
    // Diag: dozens of effect=None source=cancel, cards=2,
    // expanded=false, tap never expanded. OUTSIDE (every
    // touch elsewhere, FLAG_WATCH_OUTSIDE_TOUCH) was routed
    // into reducer.onCancel(), and a genuine system cancel
    // of a short stationary press dropped the tap entirely.

    @Test fun shortStationaryCancelSalvagesAsTap() {
        // 18dp tolerance at density 3 = 54px.
        fun salvage(
            wasDown: Boolean = true,
            dragging: Boolean = false,
            longPressed: Boolean = false,
            heldMs: Long = 120L,
            maxDistPx: Float = 9f
        ) = PillTapLogic.cancelSalvagesTap(
            wasDown, dragging, longPressed, heldMs,
            maxDistPx, tapMovePx = 54f
        )
        assertTrue(salvage())
        // Drift inside tap tolerance still salvages.
        assertTrue(salvage(maxDistPx = 54f))
        assertTrue(salvage(heldMs = 649L))
    }

    @Test fun swipeLongPressAndTravelNeverSalvage() {
        fun salvage(
            wasDown: Boolean = true,
            dragging: Boolean = false,
            longPressed: Boolean = false,
            heldMs: Long = 120L,
            maxDistPx: Float = 9f
        ) = PillTapLogic.cancelSalvagesTap(
            wasDown, dragging, longPressed, heldMs,
            maxDistPx, tapMovePx = 54f
        )
        // Swipe-swap/dismiss intent: spring back, no expand.
        assertFalse(salvage(dragging = true))
        // Long-press already fired its action.
        assertFalse(salvage(longPressed = true, heldMs = 450L))
        // Shade pull-down takeover travelled past tolerance.
        assertFalse(salvage(maxDistPx = 55f))
        assertFalse(salvage(maxDistPx = 300f))
        // Long hold and no-press cancels are not taps.
        assertFalse(salvage(heldMs = 650L))
        assertFalse(salvage(heldMs = 5_000L))
        assertFalse(salvage(wasDown = false))
        assertFalse(salvage(heldMs = -1L))
    }

    @Test fun cancelWhileDraggingStillSpringsBackNotTap() {
        // Reducer contract the salvage relies on: dragging
        // cancel = SpringBack(tapAfter=false), and the
        // salvage predicate above excludes dragging, so a
        // cancelled swipe can never expand.
        val r = PillGestureReducer(
            pillWidthPx = { 408f }, touchSlopPx = 24f,
            tapMovePx = 54f
        )
        r.onDown(200f, 60f, 0)
        r.onMove(120f, 62f)
        assertTrue(r.isDragging)
        assertEquals(
            GestureEffect.SpringBack(tapAfter = false),
            r.onCancel()
        )
        // Stationary cancel: reducer None, salvage decides.
        val r2 = PillGestureReducer(
            pillWidthPx = { 408f }, touchSlopPx = 24f,
            tapMovePx = 54f
        )
        r2.onDown(200f, 60f, 0)
        assertEquals(GestureEffect.None, r2.onCancel())
        assertTrue(PillTapLogic.cancelSalvagesTap(
            wasDown = true, dragging = false,
            longPressed = false, heldMs = 100L,
            maxDistPx = 0f, tapMovePx = 54f))
    }

    @Test fun touchRectRelayoutDefersMidGestureOnly() {
        // Mid-gesture updateViewLayout cancels the stream.
        assertTrue(PillTapLogic.deferTouchRect(
            gestureActive = true, force = false))
        // No gesture: geometry follows immediately.
        assertFalse(PillTapLogic.deferTouchRect(
            gestureActive = false, force = false))
        // Attach-forced apply always goes through.
        assertFalse(PillTapLogic.deferTouchRect(
            gestureActive = true, force = true))
    }
}

package com.mohnish.island

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v4.2.46 black-screen failsafes (audit-v446): dim cap,
 * expanded watchdog, visual GONE rule, popup safe gate +
 * auto-dismiss, assistant safe-mode routing.
 */
class V446FailsafeTest {

    @Test fun dimCappedAndNanSafe() {
        assertEquals(0f, WindowSpec.dimAmount(false, 1f), 0f)
        assertEquals(
            WindowSpec.MAX_DIM_AMOUNT,
            WindowSpec.dimAmount(true, 1f), 0.0001f)
        // Progress beyond 1 can never push dim past cap.
        assertEquals(
            WindowSpec.MAX_DIM_AMOUNT,
            WindowSpec.dimAmount(true, 5f), 0.0001f)
        assertEquals(0f, WindowSpec.dimAmount(true, Float.NaN), 0f)
        assertTrue(WindowSpec.MAX_DIM_AMOUNT <= 0.18f)
    }

    @Test fun expandedWatchdogTiming() {
        val t0 = 100_000L
        assertFalse(WindowSpec.expandedWatchdogDue(
            expandedOrSheet = true, textInputActive = false,
            lastInteractionMs = t0, nowMs = t0 + 29_999L))
        assertTrue(WindowSpec.expandedWatchdogDue(
            expandedOrSheet = true, textInputActive = false,
            lastInteractionMs = t0, nowMs = t0 + 30_000L))
        // Collapsed never due.
        assertFalse(WindowSpec.expandedWatchdogDue(
            expandedOrSheet = false, textInputActive = false,
            lastInteractionMs = t0, nowMs = t0 + 999_999L))
        // Text input: exempt to 120s, capped after.
        assertFalse(WindowSpec.expandedWatchdogDue(
            expandedOrSheet = true, textInputActive = true,
            lastInteractionMs = t0, nowMs = t0 + 119_999L))
        assertTrue(WindowSpec.expandedWatchdogDue(
            expandedOrSheet = true, textInputActive = true,
            lastInteractionMs = t0, nowMs = t0 + 120_000L))
    }

    @Test fun visualGoneWhenOffSafeOrIdle() {
        fun show(
            master: Boolean = true, safe: Boolean = false,
            gate: Boolean = false, activity: Boolean = false,
            shortcuts: Boolean = false, glow: Boolean = false
        ) = WindowSpec.visualShouldShow(
            master, safe, gate, activity, shortcuts, glow)
        assertFalse(show()) // idle, nothing armed
        assertFalse(show(activity = true, master = false))
        assertFalse(show(activity = true, safe = true))
        assertFalse(show(shortcuts = true, safe = true))
        assertFalse(show(activity = true, gate = true))
        assertTrue(show(activity = true))
        // Idle pill behaviour preserved.
        assertTrue(show(shortcuts = true))
        assertTrue(show(glow = true))
    }

    @Test fun popupSafeGateAndAutoDismiss() {
        assertFalse(ImportantPopupLogic.overlayMayShow(
            activityForeground = false,
            canDrawOverlays = true,
            hasCurrent = true,
            urgent = false,
            safeMode = true))
        assertTrue(ImportantPopupLogic.overlayMayShow(
            activityForeground = false,
            canDrawOverlays = true,
            hasCurrent = true,
            urgent = false,
            safeMode = false))
        assertFalse(ImportantPopupLogic.autoDismissDue(
            shownAtMs = 1_000L, nowMs = 60_999L))
        assertTrue(ImportantPopupLogic.autoDismissDue(
            shownAtMs = 1_000L, nowMs = 61_000L))
        assertFalse(ImportantPopupLogic.autoDismissDue(
            shownAtMs = 0L, nowMs = 999_999L))
    }

    @Test fun assistantSafeModeRoutesToSafeScreen() {
        fun decide(
            open: Boolean = false, safe: Boolean = true,
            sinceMs: Long = Long.MAX_VALUE
        ) = AssistantEntryLogic.decide(
            masterEnabled = true,
            gateHidden = false,
            callActive = false,
            toolboxOpen = open,
            msSinceLastTrigger = sinceMs,
            safeMode = safe)
        assertEquals(
            AssistantEntryLogic.Decision.OPEN_SAFE_SCREEN,
            decide())
        // Even with Toolbox open: no HUD path in safe mode.
        assertEquals(
            AssistantEntryLogic.Decision.OPEN_SAFE_SCREEN,
            decide(open = true))
        // Duplicate guard still first.
        assertEquals(
            AssistantEntryLogic.Decision.IGNORE_DUPLICATE,
            decide(sinceMs = 0L))
        // Normal path unchanged.
        assertEquals(
            AssistantEntryLogic.Decision.OPEN,
            decide(safe = false))
    }
}

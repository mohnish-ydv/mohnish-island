package com.mohnish.island

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Keyboard focus fix: flag values are the unchanged spec set
 * (262 focusable-expanded / 270 expanded / 280 collapsed);
 * only WHEN they flip changed (deterministic, on tap/focus).
 */
class KeyboardFocusLogicTest {

    @Test fun textInputFlagsUnchangedSpecValues() {
        // Active text input: 262 at any morph progress, so a
        // tap landing on progress 0 still flips focusable.
        assertEquals(262, WindowSpec.textInputFlags(
            active = true, expandedOrSheet = true,
            progress = 0f, sdk = 35))
        assertEquals(262, WindowSpec.textInputFlags(
            active = true, expandedOrSheet = true,
            progress = 0.5f, sdk = 35))
        assertEquals(262, WindowSpec.textInputFlags(
            active = true, expandedOrSheet = true,
            progress = 1f, sdk = 35))
        // Dismiss restore while still expanded: 270.
        assertEquals(270, WindowSpec.textInputFlags(
            active = false, expandedOrSheet = true,
            progress = 1f, sdk = 35))
        // Dismiss restore collapsed: 280.
        assertEquals(280, WindowSpec.textInputFlags(
            active = false, expandedOrSheet = false,
            progress = 0f, sdk = 35))
        // Pre-blur SDKs keep their existing values.
        assertEquals(256, WindowSpec.textInputFlags(
            active = true, expandedOrSheet = true,
            progress = 1f, sdk = 29))
        assertEquals(264, WindowSpec.textInputFlags(
            active = false, expandedOrSheet = true,
            progress = 1f, sdk = 29))
    }

    @Test fun keyboardShowRetryOffsets() {
        assertEquals(
            listOf(0L, 50L, 150L, 300L, 800L),
            WindowSpec.KEYBOARD_SHOW_RETRY_OFFSETS_MS)
    }

    @Test fun imeHiddenDismissOnlyAfterKeyboardSeen() {
        // During show retries (never seen): no dismiss.
        assertFalse(WindowSpec.imeHiddenDismiss(
            active = true, imeSeen = false, imeBottomPx = 0))
        // Back/swipe-down after keyboard was up: dismiss.
        assertTrue(WindowSpec.imeHiddenDismiss(
            active = true, imeSeen = true, imeBottomPx = 0))
        // Keyboard still up: no dismiss.
        assertFalse(WindowSpec.imeHiddenDismiss(
            active = true, imeSeen = true, imeBottomPx = 800))
        // Already dismissed (Done/close): no double dismiss.
        assertFalse(WindowSpec.imeHiddenDismiss(
            active = false, imeSeen = true, imeBottomPx = 0))
    }
}

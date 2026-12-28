package com.mohnish.island

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** GitHub #6 ANR: own-overlay windows skipped before getRoot,
 *  background scans coalesced by ScanGate. */
class A11yWindowLogicTest {

    @Test fun ownAccessibilityOverlayNeverQueried() {
        // Our island overlay: getRoot() on it from the main
        // thread self-deadlocks (IPC answered by main thread).
        assertFalse(
            A11yWindowLogic.mayQueryRoot(
                A11yWindowLogic.TYPE_ACCESSIBILITY_OVERLAY))
        assertTrue(
            A11yWindowLogic.isOwnOverlayType(
                A11yWindowLogic.TYPE_ACCESSIBILITY_OVERLAY))
    }

    @Test fun magnificationOverlayNeverQueried() {
        assertFalse(
            A11yWindowLogic.mayQueryRoot(
                A11yWindowLogic.TYPE_MAGNIFICATION_OVERLAY))
    }

    @Test fun realAppAndSystemWindowsStillQueried() {
        // Payment/Maps/call/recorder windows are APPLICATION
        // (PiP included); status bar + recorder toolbar can be
        // SYSTEM; keyboard is INPUT_METHOD. All must stay
        // readable (on the background executor).
        assertTrue(A11yWindowLogic.mayQueryRoot(
            A11yWindowLogic.TYPE_APPLICATION))
        assertTrue(A11yWindowLogic.mayQueryRoot(
            A11yWindowLogic.TYPE_SYSTEM))
        assertTrue(A11yWindowLogic.mayQueryRoot(
            A11yWindowLogic.TYPE_INPUT_METHOD))
        assertTrue(A11yWindowLogic.mayQueryRoot(
            A11yWindowLogic.TYPE_SPLIT_SCREEN_DIVIDER))
        assertFalse(A11yWindowLogic.isOwnOverlayType(
            A11yWindowLogic.TYPE_APPLICATION))
    }

    @Test fun typeConstantsMatchAosp() {
        // AccessibilityWindowInfo.TYPE_* values.
        assertEquals(1, A11yWindowLogic.TYPE_APPLICATION)
        assertEquals(2, A11yWindowLogic.TYPE_INPUT_METHOD)
        assertEquals(3, A11yWindowLogic.TYPE_SYSTEM)
        assertEquals(4, A11yWindowLogic.TYPE_ACCESSIBILITY_OVERLAY)
        assertEquals(5, A11yWindowLogic.TYPE_SPLIT_SCREEN_DIVIDER)
        assertEquals(6, A11yWindowLogic.TYPE_MAGNIFICATION_OVERLAY)
    }

    @Test fun scanGateRunsOnceThenIdle() {
        val gate = A11yWindowLogic.ScanGate()
        assertTrue(gate.request())
        assertFalse(gate.finish()) // nothing arrived during run
        assertTrue(gate.request()) // idle again
        assertFalse(gate.finish())
    }

    @Test fun scanGateCoalescesBurstIntoOneRerun() {
        val gate = A11yWindowLogic.ScanGate()
        assertTrue(gate.request())
        // Burst during the run: no new runs started...
        assertFalse(gate.request())
        assertFalse(gate.request())
        assertFalse(gate.request())
        // ...exactly one trailing rerun, then idle.
        assertTrue(gate.finish())
        assertFalse(gate.finish())
        assertTrue(gate.request())
    }

    @Test fun scanGateResetRecoversFromRejection() {
        val gate = A11yWindowLogic.ScanGate()
        assertTrue(gate.request())
        assertFalse(gate.request())
        gate.reset() // executor rejected / service unbound
        assertTrue(gate.request())
        assertFalse(gate.finish())
    }
}

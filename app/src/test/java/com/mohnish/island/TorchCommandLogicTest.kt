package com.mohnish.island

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v4.2.43 torch state machine (replaces the v4.2.33 shell/ladder
 * command logic): ON only after a mode-on callback, toggle
 * flips the pending command, external changes adopt.
 */
class TorchCommandLogicTest {

    private val off = TorchLogic.State.OFF
    private val turningOn = TorchLogic.State.TURNING_ON
    private val on = TorchLogic.State.ON
    private val turningOff = TorchLogic.State.TURNING_OFF

    @Test fun toggleFlipsPendingCommand() {
        assertTrue(TorchLogic.toggleTarget(off))
        assertFalse(TorchLogic.toggleTarget(turningOn))
        assertFalse(TorchLogic.toggleTarget(on))
        assertTrue(TorchLogic.toggleTarget(turningOff))
    }

    @Test fun onOnlyAfterModeOnCallback() {
        assertEquals(on, TorchLogic.onModeChanged(turningOn, true))
        // External adopt (QS tile / panel).
        assertEquals(on, TorchLogic.onModeChanged(off, true))
        assertEquals(on, TorchLogic.onModeChanged(on, true))
    }

    @Test fun staleOffDuringTurningOnIgnored() {
        // Registration seed races the command; the 900ms
        // timeout, not this callback, is the failure path.
        assertEquals(turningOn, TorchLogic.onModeChanged(turningOn, false))
    }

    @Test fun offConfirmsAndAdoptsExternalOff() {
        assertEquals(off, TorchLogic.onModeChanged(turningOff, false))
        assertEquals(off, TorchLogic.onModeChanged(on, false))
        assertEquals(off, TorchLogic.onModeChanged(off, false))
    }

    @Test fun timeoutIs900ms() {
        assertEquals(900L, TorchLogic.TURN_ON_TIMEOUT_MS)
    }

    @Test fun cardSuppressedUnderToolboxOnlyWhenFresh() {
        assertTrue(
            TorchLogic.suppressCardWhileToolbox(
                sheetIsToolbox = true, cardExists = false,
                displayOn = true
            )
        )
        assertFalse(
            TorchLogic.suppressCardWhileToolbox(
                sheetIsToolbox = true, cardExists = true,
                displayOn = true
            )
        )
        assertFalse(
            TorchLogic.suppressCardWhileToolbox(
                sheetIsToolbox = false, cardExists = false,
                displayOn = true
            )
        )
        assertFalse(
            TorchLogic.suppressCardWhileToolbox(
                sheetIsToolbox = true, cardExists = false,
                displayOn = false
            )
        )
    }
}

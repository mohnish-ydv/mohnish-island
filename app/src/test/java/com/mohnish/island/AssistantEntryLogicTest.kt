package com.mohnish.island

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Hold Power button -> Toolbox (v4.2.43): trigger
 * decision matrix + honest row state. Working is never
 * claimed until a real trigger lands.
 */
class AssistantEntryLogicTest {

    private fun decide(
        master: Boolean = true,
        gate: Boolean = false,
        call: Boolean = false,
        open: Boolean = false,
        sinceMs: Long = Long.MAX_VALUE
    ) = AssistantEntryLogic.decide(
        masterEnabled = master,
        gateHidden = gate,
        callActive = call,
        toolboxOpen = open,
        msSinceLastTrigger = sinceMs
    )

    @Test fun idleTriggerOpens() {
        assertEquals(
            AssistantEntryLogic.Decision.OPEN, decide())
    }

    @Test fun secondTriggerCloses() {
        assertEquals(
            AssistantEntryLogic.Decision.CLOSE,
            decide(open = true))
    }

    @Test fun closeWinsOverGateAndCall() {
        // Closing is safe anywhere and goes through the
        // Draw Save guard; gates only block opening.
        assertEquals(
            AssistantEntryLogic.Decision.CLOSE,
            decide(gate = true, call = true, open = true))
    }

    @Test fun rapidDuplicateIsOnePress() {
        assertEquals(
            AssistantEntryLogic.Decision.IGNORE_DUPLICATE,
            decide(sinceMs = 0L))
        assertEquals(
            AssistantEntryLogic.Decision.IGNORE_DUPLICATE,
            decide(
                open = true,
                sinceMs =
                    AssistantEntryLogic.DOUBLE_TRIGGER_MS - 1))
        // Just past the window is a real second press.
        assertEquals(
            AssistantEntryLogic.Decision.CLOSE,
            decide(
                open = true,
                sinceMs =
                    AssistantEntryLogic.DOUBLE_TRIGGER_MS))
    }

    @Test fun gatesBlockOpening() {
        assertEquals(
            AssistantEntryLogic.Decision.IGNORE_MASTER_OFF,
            decide(master = false))
        assertEquals(
            AssistantEntryLogic.Decision.IGNORE_GATE_HIDDEN,
            decide(gate = true))
        assertEquals(
            AssistantEntryLogic.Decision.IGNORE_CALL,
            decide(call = true))
    }

    @Test fun masterOffBeatsOpenToolbox() {
        assertEquals(
            AssistantEntryLogic.Decision.IGNORE_MASTER_OFF,
            decide(master = false, open = true))
    }

    @Test fun rowStateNeverClaimsWorkingEarly() {
        // Not holder: trigger history is irrelevant.
        assertEquals(
            AssistantEntryLogic.RowState.NOT_HOLDER,
            AssistantEntryLogic.rowState(
                held = false, masterEnabled = true,
                lastTriggerMs = 123L))
        // Holder but no trigger yet: untested, not working.
        assertEquals(
            AssistantEntryLogic.RowState.HOLDER_UNTESTED,
            AssistantEntryLogic.rowState(
                held = true, masterEnabled = true,
                lastTriggerMs = 0L))
        assertEquals(
            AssistantEntryLogic.RowState.WORKING,
            AssistantEntryLogic.rowState(
                held = true, masterEnabled = true,
                lastTriggerMs = 123L))
        assertEquals(
            AssistantEntryLogic.RowState.HOLDER_ISLAND_OFF,
            AssistantEntryLogic.rowState(
                held = true, masterEnabled = false,
                lastTriggerMs = 123L))
    }

    @Test fun subtitlesNameTheHolder() {
        assertEquals(
            "Opens Toolbox · replaces Gemini",
            AssistantEntryLogic.subtitle(
                AssistantEntryLogic.RowState.NOT_HOLDER,
                "Gemini"))
        assertEquals(
            "Opens Toolbox · replaces Bixby",
            AssistantEntryLogic.subtitle(
                AssistantEntryLogic.RowState.NOT_HOLDER,
                "Bixby"))
        assertEquals(
            "Opens Toolbox · no assistant now",
            AssistantEntryLogic.subtitle(
                AssistantEntryLogic.RowState.NOT_HOLDER, null))
        assertEquals(
            "Set · hold Power to test",
            AssistantEntryLogic.subtitle(
                AssistantEntryLogic.RowState.HOLDER_UNTESTED,
                null))
        assertEquals(
            "Working · hold Power for Toolbox",
            AssistantEntryLogic.subtitle(
                AssistantEntryLogic.RowState.WORKING, null))
        assertEquals(
            "Set · turn Island on first",
            AssistantEntryLogic.subtitle(
                AssistantEntryLogic.RowState.HOLDER_ISLAND_OFF,
                null))
    }

    @Test fun disclosureCoversTheWholeTradeOff() {
        val text = AssistantEntryLogic.DISCLOSURE
            .joinToString(" ")
        // Gemini loses all triggers, Hey Google survives,
        // power menu moves, voice typing, SMS granted,
        // power-menu hint, undo path, QS fallback.
        assertTrue(text.contains("Gemini stops"))
        assertTrue(text.contains("Hey Google"))
        assertTrue(text.contains("Power + Volume Up"))
        assertTrue(text.contains("Voice typing"))
        assertTrue(text.contains("SMS permission"))
        assertTrue(text.contains("power menu"))
        assertTrue(text.contains("Undo"))
        assertTrue(text.contains("Quick Settings"))
    }
}

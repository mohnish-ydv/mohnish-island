package com.mohnish.island

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Hold Power for Toolbox setup popup: two numbered
 * steps, OEM wording, one trade-off line, one undo line.
 */
private typealias Oem = PowerToolboxSetupLogic.Oem

class PowerToolboxSetupLogicTest {

    private val logic = PowerToolboxSetupLogic

    @Test fun oemDetection() {
        assertEquals(
            Oem.COLOR_OS, logic.oem("OPPO", "OPPO"))
        assertEquals(
            Oem.COLOR_OS, logic.oem("OnePlus", "OnePlus"))
        assertEquals(
            Oem.COLOR_OS, logic.oem("realme", "realme"))
        assertEquals(
            Oem.SAMSUNG, logic.oem("samsung", "samsung"))
        assertEquals(
            Oem.PIXEL, logic.oem("Google", "google"))
        assertEquals(
            Oem.OTHER, logic.oem("Xiaomi", "Redmi"))
        assertEquals(Oem.OTHER, logic.oem(null, null))
    }

    @Test fun titleAndSteps() {
        assertEquals("Hold Power for Toolbox", logic.TITLE)
        assertEquals("Default assistant", logic.STEP2_TITLE)
        assertEquals("→ Mohnish Island", logic.STEP2_ACTION)
        // Step 1 names the button the OEM names.
        assertEquals(
            "Power button", logic.step1Title(Oem.COLOR_OS))
        assertEquals(
            "Side button", logic.step1Title(Oem.SAMSUNG))
        assertEquals(
            "Power button", logic.step1Title(Oem.PIXEL))
        assertEquals(
            "Press and hold → Assistant",
            logic.step1Action(Oem.COLOR_OS))
        assertEquals(
            "Long press → Digital assistant",
            logic.step1Action(Oem.SAMSUNG))
        assertEquals(
            "Press & hold → Digital assistant",
            logic.step1Action(Oem.PIXEL))
    }

    @Test fun oemPaths() {
        assertEquals(
            "in Accessibility & convenience",
            logic.step1Path(Oem.COLOR_OS))
        assertEquals(
            "in Advanced features",
            logic.step1Path(Oem.SAMSUNG))
        assertEquals(
            "in System → Gestures",
            logic.step1Path(Oem.PIXEL))
        assertTrue(
            logic.step2Path(Oem.SAMSUNG)
                .contains("Choose default apps"))
        assertTrue(
            logic.step2Path(Oem.COLOR_OS)
                .contains("Default apps"))
        assertEquals(
            "in Apps → Default apps",
            logic.step2Path(Oem.PIXEL))
    }

    @Test fun oneTradeOffOneUndo() {
        assertTrue(logic.TRADE_OFF.contains("Gemini"))
        assertTrue(logic.TRADE_OFF.contains("Hey Google"))
        assertTrue(logic.UNDO.startsWith("Undo anytime"))
        // Crisp: each fits one short line of copy.
        assertTrue(logic.TRADE_OFF.length < 90)
        assertTrue(logic.UNDO.length < 60)
    }
}

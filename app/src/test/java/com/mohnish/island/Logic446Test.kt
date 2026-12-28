package com.mohnish.island

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class Logic446Test {
    @Test fun scannerStableNoDismissGesture() {
        // Crop page must not shake: scanner/toolbox never
        // get a dismiss/reveal gesture (X closes scanner).
        assertEquals(
            CardGestureLogic.Gesture.NONE,
            CardGestureLogic.gestureFor(
                "scanner", false, false, false, false,
                false, false, true, false))
        assertEquals(
            CardGestureLogic.Gesture.NONE,
            CardGestureLogic.gestureFor(
                "toolbox", false, false, false, false,
                false, false, false, false))
        assertEquals(
            SwipeDismissLogic.DismissMode.SPRING_BACK,
            SwipeDismissLogic.dismissMode(
                false, false, "scanner", false, false,
                false, false))
    }

    @Test fun scansTileRemovedAndMigrated() {
        assertFalse(ToolboxLogic.CATALOG.any { it.key == "scans" })
        assertFalse("scans" in ToolboxLogic.DEFAULT)
        assertEquals(
            listOf("qr", "storage"),
            ToolboxLogic.parse("qr,scans,storage"))
        assertTrue("storage" in ToolboxLogic.DEFAULT)
    }

    @Test fun compactScannerHeights() {
        assertEquals(206, ScannerLogic.heightForPhase(
            ScannerPhase.SAVED.name))
        assertEquals(178, ScannerLogic.heightForPhase(
            ScannerPhase.RESULT.name))
        assertEquals(178, ScannerLogic.heightForPhase(
            ScannerPhase.DENIED.name))
        assertEquals(226, ScannerLogic.heightForPhase(
            ScannerPhase.SAVING.name))
    }

    @Test fun weatherNeverSports() {
        // Google weather: temperature/city/forecast, date
        // fraction and "period" must not become Live Score.
        assertFalse(SportsClassifyLogic.isSports(
            "Weather", "18\u00B0C in Patna",
            "Sunny period, forecast 18/12, humidity 60%"))
        assertFalse(SportsClassifyLogic.isSports(
            "Patna", "12\u00B0 - 24\u00B0",
            "Feels like 11\u00B0, chance of rain"))
        assertFalse(SportsClassifyLogic.isSports(
            "News", "Goal period quarter sports", "18/12"))
    }

    @Test fun realSportsStillMatch() {
        assertTrue(SportsClassifyLogic.isSports(
            "IND vs AUS", "287/4", "42 overs, innings"))
        assertTrue(SportsClassifyLogic.isSports(
            "Premier League", "Arsenal 2-1 Chelsea",
            "Full-time"))
        assertTrue(SportsClassifyLogic.isSports(
            "IPL live score", "MI 180/6", "20 overs"))
    }
}

package com.mohnish.island

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** v4.2.38 timer: wheel total, frequently used,
 *  old-tile migration, HUD heights, backup. */
class TimerLogicTest {

    @Test fun wheelTotalClamps() {
        assertEquals(900, TimerLogic.totalSeconds(0, 15, 0))
        assertEquals(3723, TimerLogic.totalSeconds(1, 2, 3))
        assertEquals(1, TimerLogic.totalSeconds(0, 0, 0))
        assertEquals(
            TimerLogic.MAX_SECONDS,
            TimerLogic.totalSeconds(99, 99, 99))
    }

    @Test fun formatMatchesReference() {
        assertEquals("00:02:00", TimerLogic.formatHms(120))
        assertEquals("00:30:00", TimerLogic.formatHms(1800))
        assertEquals("01:02:03", TimerLogic.formatHms(3723))
    }

    @Test fun frequentDefaultsAndEmptyStaysEmpty() {
        assertEquals(
            TimerLogic.DEFAULT_FREQUENT,
            TimerLogic.decode(null))
        assertTrue(TimerLogic.decode("").isEmpty())
        assertEquals(4, TimerLogic.DEFAULT_FREQUENT.size)
    }

    @Test fun frequentAddRemoveRoundTrip() {
        val added = TimerLogic.added(
            TimerLogic.DEFAULT_FREQUENT, "Chai", 180)
        assertEquals("Chai", added.first().name)
        assertEquals(180, added.first().seconds)
        val decoded = TimerLogic.decode(
            TimerLogic.encode(added))
        assertEquals(added, decoded)
        assertEquals(
            TimerLogic.DEFAULT_FREQUENT,
            TimerLogic.removed(added, added.first()))
        // Blank name never saves blank.
        assertEquals(
            "Timer",
            TimerLogic.added(emptyList(), " ", 60)
                .first().name)
    }

    @Test fun oldTimerTilesMigrateToOne() {
        val parsed = ToolboxLogic.parse(
            "qr,timer1,torch,timer5,volume,sound")
        assertEquals(
            listOf("qr", "timer", "torch", "volume"),
            parsed)
        assertTrue(
            ToolboxLogic.CATALOG.any { it.key == "timer" })
        assertFalse(
            ToolboxLogic.CATALOG.any { it.key == "sound" })
        assertTrue("sound" in ToolboxLogic.REMOVED)
        assertTrue(
            ToolboxLogic.DEFAULT.contains("timer"))
    }

    @Test fun hudHeightsHugContent() {
        assertTrue(HudLogic.isHudMode("timer"))
        assertEquals(
            HudLogic.POMODORO_DP,
            HudLogic.heightForMode("pomodoro", 900f))
        assertTrue(
            HudLogic.POMODORO_EDIT_DP >
                HudLogic.POMODORO_DP)
        assertEquals(
            HudLogic.TIMER_DP,
            HudLogic.heightForMode("timer", 900f))
        // List HUDs keep the tall sheet.
        assertEquals(
            HudLogic.heightDp(900f),
            HudLogic.heightForMode("storage", 900f))
    }

    @Test fun frequentSurvivesBackup() {
        assertTrue(
            BackupLogic.exportable("frequent_timers"))
        val encoded = BackupLogic.encode(mapOf(
            "frequent_timers" to "Chai|180"))
        val decoded = BackupLogic.decode(encoded)!!
        assertEquals("Chai|180", decoded["frequent_timers"])
    }
}

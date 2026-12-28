package com.mohnish.island

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * StandBy schedule + collapsed Features card (owner
 * screenshot: setup card was a wall of text/space).
 * Pure logic only.
 */
class StandByScheduleTest {

    private fun min(h: Int, m: Int = 0) =
        StandByScheduleLogic.minuteOfDay(h, m)

    // ---------------- schedule window ----------------

    @Test fun schedule_defaultOff_anyTime() {
        assertFalse(StandByScheduleLogic.DEFAULT_ENABLED)
        for (now in listOf(0, min(3), min(12), min(19),
            min(23, 59))) {
            assertTrue(StandByScheduleLogic.isActive(
                false, min(19), min(22), now))
        }
        assertEquals("Any time", StandByScheduleLogic
            .summary(false, min(19), min(22), false))
    }

    @Test fun schedule_sameDayWindow_boundaries() {
        // 19:00-22:00: start inclusive, end exclusive.
        fun at(now: Int) = StandByScheduleLogic.isActive(
            true, min(19), min(22), now)
        assertFalse(at(min(18, 59)))
        assertTrue(at(min(19)))
        assertTrue(at(min(21, 59)))
        assertFalse(at(min(22)))
        assertFalse(at(min(0)))
        assertFalse(at(min(12)))
    }

    @Test fun schedule_overnightWrap() {
        // 22:00-06:00 wraps past midnight.
        fun at(now: Int) = StandByScheduleLogic.isActive(
            true, min(22), min(6), now)
        assertFalse(at(min(21, 59)))
        assertTrue(at(min(22)))
        assertTrue(at(min(23, 59)))
        assertTrue(at(min(0)))
        assertTrue(at(min(5, 59)))
        assertFalse(at(min(6)))
        assertFalse(at(min(12)))
    }

    @Test fun schedule_startEqualsEnd_allDayNeverNever() {
        for (now in listOf(0, min(6), min(12), min(23))) {
            assertTrue(StandByScheduleLogic.isActive(
                true, min(22), min(22), now))
        }
    }

    @Test fun schedule_normalizesCraftedValues() {
        assertEquals(0, StandByScheduleLogic.normalize(1440))
        assertEquals(1439,
            StandByScheduleLogic.normalize(-1))
        assertEquals(min(1),
            StandByScheduleLogic.normalize(1500))
        // Out-of-range stored window still decides sanely.
        assertTrue(StandByScheduleLogic.isActive(
            true, 22 * 60 + 1440, 6 * 60 - 1440, min(23)))
        assertFalse(StandByScheduleLogic.isActive(
            true, 22 * 60 + 1440, 6 * 60 - 1440, min(12)))
    }

    @Test fun schedule_formatAndSummary() {
        assertEquals("7:00 PM",
            StandByScheduleLogic.format(min(19), false))
        assertEquals("12:00 AM",
            StandByScheduleLogic.format(0, false))
        assertEquals("12:30 PM",
            StandByScheduleLogic.format(min(12, 30), false))
        assertEquals("6:05 AM",
            StandByScheduleLogic.format(min(6, 5), false))
        assertEquals("19:00",
            StandByScheduleLogic.format(min(19), true))
        assertEquals("7:00 PM – 10:00 PM",
            StandByScheduleLogic.summary(
                true, min(19), min(22), false))
        assertEquals("22:00 – 6:00",
            StandByScheduleLogic.summary(
                true, min(22), min(6), true))
    }

    // ---------------- activation gating ----------------

    @Test fun gate_dreamAndFallbackObeySchedule() {
        // Dream path blocked outside the window.
        assertFalse(StandByLogic.shouldShow(
            StandByLogic.Input(
                enabled = true, fromDreamService = true,
                scheduleActive = false)))
        assertTrue(StandByLogic.shouldShow(
            StandByLogic.Input(
                enabled = true, fromDreamService = true,
                scheduleActive = true)))
        // Fallback auto-open blocked outside the window.
        assertFalse(StandByActivationLogic
            .shouldFallbackLaunch(
                standbyEnabled = true,
                fallbackEnabled = true,
                dreamReady = false, charging = true,
                screenInteractive = false,
                keyguardLocked = true,
                alreadyShowing = false,
                scheduleActive = false))
        assertTrue(StandByActivationLogic
            .shouldFallbackLaunch(
                standbyEnabled = true,
                fallbackEnabled = true,
                dreamReady = false, charging = true,
                screenInteractive = false,
                keyguardLocked = true,
                alreadyShowing = false,
                scheduleActive = true))
    }

    @Test fun gate_manualPreviewNeverGated() {
        assertTrue(StandByLogic.shouldShow(
            StandByLogic.Input(
                preview = true, scheduleActive = false)))
        assertEquals(StandByLogic.ExitReason.NONE,
            StandByLogic.exitReason(
                StandByLogic.Input(
                    preview = true, scheduleActive = false)))
    }

    @Test fun gate_windowEndExitsRunningStandBy() {
        assertEquals(StandByLogic.ExitReason.SCHEDULE_ENDED,
            StandByLogic.exitReason(
                StandByLogic.Input(
                    enabled = true, plugged = true,
                    locked = true, scheduleActive = false)))
        assertEquals(StandByLogic.ExitReason.SCHEDULE_ENDED,
            StandByLogic.exitReason(
                StandByLogic.Input(
                    enabled = true, fromDreamService = true,
                    scheduleActive = false)))
        assertEquals(StandByLogic.ExitReason.NONE,
            StandByLogic.exitReason(
                StandByLogic.Input(
                    enabled = true, plugged = true,
                    locked = true, scheduleActive = true)))
    }

    // ---------------- collapsed card ----------------

    @Test fun card_oneRowWhenOffOrReadyAndCollapsed() {
        // Off: nothing under the row, expanded or not.
        assertFalse(StandByCardLogic.stepsVisible(
            standbyOn = false, dreamReady = false,
            expanded = true))
        assertFalse(StandByCardLogic.detailsVisible(
            standbyOn = false, expanded = true))
        // On + setup complete + collapsed: just the row.
        assertFalse(StandByCardLogic.stepsVisible(
            standbyOn = true, dreamReady = true,
            expanded = false))
        assertFalse(StandByCardLogic.detailsVisible(
            standbyOn = true, expanded = false))
    }

    @Test fun card_stepsOnlyIncompleteOrExpanded() {
        // Incomplete: steps show without a tap, details
        // still wait for expand.
        assertTrue(StandByCardLogic.stepsVisible(
            standbyOn = true, dreamReady = false,
            expanded = false))
        assertFalse(StandByCardLogic.detailsVisible(
            standbyOn = true, expanded = false))
        // Tap expand: both show, complete or not.
        assertTrue(StandByCardLogic.stepsVisible(
            standbyOn = true, dreamReady = true,
            expanded = true))
        assertTrue(StandByCardLogic.detailsVisible(
            standbyOn = true, expanded = true))
        assertTrue(StandByCardLogic.stepsVisible(
            standbyOn = true, dreamReady = false,
            expanded = true))
    }

    @Test fun card_subtitleOneShortLine() {
        fun sub(
            on: Boolean, ready: Boolean, sched: Boolean
        ) = StandByCardLogic.subtitle(
            on, ready, sched, min(22), min(6), false)
        assertEquals("Clock while charging",
            sub(on = false, ready = false, sched = false))
        assertEquals("Setup incomplete",
            sub(on = true, ready = false, sched = true))
        assertEquals("10:00 PM – 6:00 AM",
            sub(on = true, ready = true, sched = true))
        assertEquals("On",
            sub(on = true, ready = true, sched = false))
    }

    // ---------------- backup ----------------

    @Test fun backup_scheduleKeysRoundTrip() {
        val keys = listOf(
            StandByScheduleLogic.KEY_ENABLED,
            StandByScheduleLogic.KEY_START_MIN,
            StandByScheduleLogic.KEY_END_MIN)
        keys.forEach {
            assertTrue(it, BackupLogic.exportable(it))
        }
        val encoded = BackupLogic.encode(mapOf(
            StandByScheduleLogic.KEY_ENABLED to true,
            StandByScheduleLogic.KEY_START_MIN to min(22),
            StandByScheduleLogic.KEY_END_MIN to min(6)))
        val decoded = BackupLogic.decode(encoded)
        assertEquals(true,
            decoded?.get(StandByScheduleLogic.KEY_ENABLED))
        assertEquals(min(22),
            decoded?.get(StandByScheduleLogic.KEY_START_MIN))
        assertEquals(min(6),
            decoded?.get(StandByScheduleLogic.KEY_END_MIN))
        // Wrong types are rejected, never poison the pref.
        assertEquals(null, BackupLogic.validated(
            StandByScheduleLogic.KEY_ENABLED, "yes"))
        assertEquals(null, BackupLogic.validated(
            StandByScheduleLogic.KEY_START_MIN, "22:00"))
    }
}

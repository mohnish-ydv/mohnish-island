package com.mohnish.island

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v4.2.77 candidate: StandBy clock, calendar next-event pill,
 * clean status bar policy. Pure logic only — no Android, no
 * permission assumption (calendar events are passed in).
 */
class StandbyCalendarCleanTest {

    // ---------------- StandBy ----------------

    @Test fun standby_defaultOff_neverShowsUnplugged() {
        assertFalse(StandByLogic.DEFAULT_ENABLED)
        assertFalse(StandByLogic.shouldShow(StandByLogic.Input()))
        assertFalse(StandByLogic.shouldShow(
            StandByLogic.Input(enabled = true, plugged = false)))
        assertFalse(StandByLogic.shouldShow(
            StandByLogic.Input(enabled = true, plugged = true,
                locked = false)))
    }

    @Test fun standby_showsPluggedLockedAndDream() {
        assertTrue(StandByLogic.shouldShow(
            StandByLogic.Input(enabled = true, plugged = true,
                locked = true)))
        // Dream: system owns idle policy; toggle still gates.
        assertTrue(StandByLogic.shouldShow(
            StandByLogic.Input(enabled = true,
                fromDreamService = true)))
        assertFalse(StandByLogic.shouldShow(
            StandByLogic.Input(enabled = false,
                fromDreamService = true)))
        // Call always wins.
        assertFalse(StandByLogic.shouldShow(
            StandByLogic.Input(enabled = true, plugged = true,
                callActive = true)))
        // Preview works unplugged, still not during a call.
        assertTrue(StandByLogic.shouldShow(
            StandByLogic.Input(preview = true)))
        assertFalse(StandByLogic.shouldShow(
            StandByLogic.Input(preview = true, callActive = true)))
    }

    @Test fun standby_exitReasons() {
        val on = StandByLogic.Input(enabled = true, plugged = true)
        assertEquals(StandByLogic.ExitReason.NONE,
            StandByLogic.exitReason(on))
        assertEquals(StandByLogic.ExitReason.UNPLUGGED,
            StandByLogic.exitReason(on.copy(plugged = false)))
        assertEquals(StandByLogic.ExitReason.UNLOCKED,
            StandByLogic.exitReason(on.copy(locked = false)))
        assertEquals(StandByLogic.ExitReason.CALL,
            StandByLogic.exitReason(on.copy(callActive = true)))
        assertEquals(StandByLogic.ExitReason.USER_TAP,
            StandByLogic.exitReason(on, userTapped = true))
        // Dream ignores unplug/unlock exits (system ends it).
        assertEquals(StandByLogic.ExitReason.NONE,
            StandByLogic.exitReason(on.copy(
                plugged = false, locked = false,
                fromDreamService = true)))
    }

    @Test fun standby_pixelShift_boundedDeterministicCycles() {
        val seen = mutableSetOf<Pair<Int, Int>>()
        for (minute in 0L until 24L * 60L) {
            val (x, y) = StandByLogic.pixelShift(minute)
            assertTrue(kotlin.math.abs(x) <= StandByLogic.SHIFT_MAX_DP)
            assertTrue(kotlin.math.abs(y) <= StandByLogic.SHIFT_MAX_DP)
            seen += x to y
        }
        // Real movement: many distinct offsets in a day.
        assertTrue("distinct offsets ${seen.size}", seen.size >= 10)
        // Deterministic + negative-safe.
        assertEquals(StandByLogic.pixelShift(12345L),
            StandByLogic.pixelShift(12345L))
        StandByLogic.pixelShift(-999L) // must not crash
    }

    @Test fun standby_batteryBands_lockedColours() {
        assertEquals(0xFFFF2D55.toInt(), StandByLogic.bandArgb(0))
        assertEquals(0xFFFF2D55.toInt(), StandByLogic.bandArgb(19))
        assertEquals(0xFFFFC107.toInt(), StandByLogic.bandArgb(20))
        assertEquals(0xFFFFC107.toInt(), StandByLogic.bandArgb(50))
        assertEquals(0xFF22E570.toInt(), StandByLogic.bandArgb(51))
        assertEquals(0xFF22E570.toInt(), StandByLogic.bandArgb(100))
        assertEquals(0xFFFFFFFF.toInt(), StandByLogic.bandArgb(null))
    }

    @Test fun standby_dimming_nightAndFull() {
        assertEquals(1.0f, StandByLogic.contentAlpha(14, 60), 0.001f)
        assertTrue(StandByLogic.contentAlpha(2, 60) < 1.0f)
        assertTrue(StandByLogic.contentAlpha(14, 100) < 1.0f)
        assertEquals(StandByLogic.DIM_ALPHA,
            StandByLogic.contentAlpha(2, 100), 0.001f)
    }

    @Test fun standby_tickAlignment_minuteNotPoll() {
        // 10:00:20.000 -> next tick just past 10:01:00.
        val now = 20_000L
        val delay = StandByLogic.nextTickDelayMs(now, false)
        assertTrue(delay in 40_000L..40_100L)
        val secDelay = StandByLogic.nextTickDelayMs(now, true)
        assertTrue(secDelay in 1_000L..1_100L)
        // On-boundary never returns 0 (busy loop guard).
        assertTrue(StandByLogic.nextTickDelayMs(60_000L, false) > 0)
    }

    @Test fun standby_timeAndDateText() {
        val f = StandByLogic.ClockFields(
            hour24 = 21, minute = 41, second = 7,
            dayOfWeek = 3, dayOfMonth = 30, month = 12)
        assertEquals("9:41", StandByLogic.timeText(f, false))
        assertEquals("21:41", StandByLogic.timeText(f, true))
        assertEquals("9:41:07",
            StandByLogic.timeText(f, false, showSeconds = true))
        assertEquals("Tuesday, 30 Dec", StandByLogic.dateText(f))
        // Midnight / noon 12h edges.
        assertEquals("12:05", StandByLogic.timeText(
            f.copy(hour24 = 0, minute = 5), false))
        assertEquals("12:05", StandByLogic.timeText(
            f.copy(hour24 = 12, minute = 5), false))
    }

    @Test fun standby_batteryAndEtaText_honestNulls() {
        assertEquals("82% · Charging",
            StandByLogic.batteryText(82, true, true))
        assertEquals("100% · Full",
            StandByLogic.batteryText(100, true, true))
        assertEquals("82%", StandByLogic.batteryText(82, false, false))
        assertNull(StandByLogic.batteryText(null, true, true))
        assertEquals("~45 min to full",
            StandByLogic.etaText(45L * 60_000L, 60))
        assertEquals("~1 h 20 min to full",
            StandByLogic.etaText(80L * 60_000L, 60))
        assertNull(StandByLogic.etaText(null, 60))
        assertNull(StandByLogic.etaText(45L * 60_000L, 100))
        assertNull(StandByLogic.etaText(-5L, 60))
    }

    // ---------------- StandBy brightness ----------------

    @Test fun standbyBrightness_defaultsLow_neverFullMax() {
        // First run, never adjusted: night very low, day
        // low — neither inherits a full-max system value.
        assertEquals(StandByBrightnessLogic.NIGHT_DEFAULT,
            StandByBrightnessLogic.resolve(2, null, null),
            0.001f)
        assertEquals(StandByBrightnessLogic.DAY_DEFAULT,
            StandByBrightnessLogic.resolve(14, null, null),
            0.001f)
        assertTrue(StandByBrightnessLogic.NIGHT_DEFAULT <
            StandByBrightnessLogic.DAY_DEFAULT)
        assertTrue(StandByBrightnessLogic.DAY_DEFAULT <= 0.25f)
        // Night window boundaries match the palette/alpha.
        assertTrue(StandByBrightnessLogic.isNight(23))
        assertTrue(StandByBrightnessLogic.isNight(5))
        assertFalse(StandByBrightnessLogic.isNight(6))
        assertFalse(StandByBrightnessLogic.isNight(22))
        // Floor is never a black trap.
        assertTrue(StandByBrightnessLogic.MIN > 0f)
    }

    @Test fun standbyBrightness_rememberedPerPeriod() {
        // A bright daytime choice does not blast the night,
        // and a dim night choice does not dim the day.
        assertEquals(0.6f, StandByBrightnessLogic.resolve(
            14, storedDay = 0.6f, storedNight = null), 0.001f)
        assertEquals(StandByBrightnessLogic.NIGHT_DEFAULT,
            StandByBrightnessLogic.resolve(
                2, storedDay = 0.6f, storedNight = null),
            0.001f)
        assertEquals(0.1f, StandByBrightnessLogic.resolve(
            2, storedDay = null, storedNight = 0.1f), 0.001f)
        assertEquals(StandByBrightnessLogic.DAY_DEFAULT,
            StandByBrightnessLogic.resolve(
                14, storedDay = null, storedNight = 0.1f),
            0.001f)
    }

    @Test fun standbyBrightness_storedJunkMeansUnset() {
        assertNull(StandByBrightnessLogic.sanitizeStored(null))
        assertNull(StandByBrightnessLogic.sanitizeStored(-1f))
        assertNull(StandByBrightnessLogic.sanitizeStored(0f))
        assertNull(
            StandByBrightnessLogic.sanitizeStored(Float.NaN))
        // Out-of-range stored values clamp, never exceed.
        assertEquals(1f,
            StandByBrightnessLogic.sanitizeStored(4f)!!, 0.001f)
        assertEquals(StandByBrightnessLogic.MIN,
            StandByBrightnessLogic.sanitizeStored(0.001f)!!,
            0.001f)
        assertEquals(StandByBrightnessLogic.MIN,
            StandByBrightnessLogic.clamp(Float.NaN), 0.001f)
    }

    @Test fun standbyBrightness_railMapping_geometric() {
        val top = StandByBrightnessLogic
            .valueForFractionFromTop(0f)
        val bottom = StandByBrightnessLogic
            .valueForFractionFromTop(1f)
        val middle = StandByBrightnessLogic
            .valueForFractionFromTop(0.5f)
        assertEquals(1f, top, 0.001f)
        assertEquals(StandByBrightnessLogic.MIN, bottom,
            0.001f)
        // Halfway down is ~0.10, not 0.50: fine control
        // where night use lives.
        assertTrue("middle=$middle", middle in 0.08f..0.13f)
        // Monotonic and clamped outside the rail.
        var prev = Float.MAX_VALUE
        for (i in 0..20) {
            val v = StandByBrightnessLogic
                .valueForFractionFromTop(i / 20f)
            assertTrue(v <= prev)
            prev = v
        }
        assertEquals(1f, StandByBrightnessLogic
            .valueForFractionFromTop(-1f), 0.001f)
        assertEquals(StandByBrightnessLogic.MIN,
            StandByBrightnessLogic
                .valueForFractionFromTop(2f), 0.001f)
        // Fill fraction is the exact inverse.
        for (v in listOf(0.01f, 0.04f, 0.1f, 0.25f, 0.6f, 1f)) {
            val roundTrip = StandByBrightnessLogic
                .valueForFractionFromTop(
                    1f - StandByBrightnessLogic
                        .fractionForValue(v))
            assertEquals(v, roundTrip, 0.002f)
        }
        assertEquals("4%",
            StandByBrightnessLogic.percentText(0.04f))
        assertEquals("100%",
            StandByBrightnessLogic.percentText(1f))
    }

    // ---------------- Calendar ----------------

    private val now = 1_000_000_000L
    private fun ev(
        id: Long, title: String, startInMin: Long,
        durMin: Long = 30, allDay: Boolean = false,
        declined: Boolean = false, cancelled: Boolean = false
    ) = CalendarPillLogic.EventInput(
        id = id, title = title,
        startMs = now + startInMin * 60_000L,
        endMs = now + (startInMin + durMin) * 60_000L,
        allDay = allDay, declined = declined, cancelled = cancelled)

    @Test fun calendar_permissionFlaggedNotAssumed() {
        assertFalse(CalendarPillLogic.DEFAULT_ENABLED)
        assertEquals("android.permission.READ_CALENDAR",
            CalendarPillLogic.REQUIRED_PERMISSION_IF_APPROVED)
    }

    @Test fun calendar_nextEvent_picksEarliestUpcoming() {
        val next = CalendarPillLogic.nextEvent(
            listOf(ev(1, "Later", 180), ev(2, "Soon", 25)), now)
        assertEquals("Soon", next?.event?.title)
        assertEquals(CalendarPillLogic.Phase.STARTING_SOON,
            next?.phase)
        assertTrue(CalendarPillLogic.pillVisible(next))
    }

    @Test fun calendar_ongoingBeatsUpcoming() {
        val next = CalendarPillLogic.nextEvent(
            listOf(ev(1, "Next", 10), ev(2, "Now meeting", -10)), now)
        assertEquals("Now meeting", next?.event?.title)
        assertEquals(CalendarPillLogic.Phase.ONGOING, next?.phase)
        assertEquals("ends in 20 min",
            CalendarPillLogic.countdownText(next!!))
    }

    @Test fun calendar_beyondLead_notPillButStandby() {
        val next = CalendarPillLogic.nextEvent(
            listOf(ev(1, "Dentist", 180)), now)
        assertEquals(CalendarPillLogic.Phase.UPCOMING, next?.phase)
        assertFalse(CalendarPillLogic.pillVisible(next))
        assertEquals("3:00 · Dentist · in 3 h",
            CalendarPillLogic.standbyLine(next!!, "3:00"))
    }

    @Test fun calendar_filters_declinedCancelledAllDayBlankPast() {
        val events = listOf(
            ev(1, "Declined", 10, declined = true),
            ev(2, "Cancelled", 12, cancelled = true),
            ev(3, "Holiday", 15, allDay = true),
            ev(4, "  ", 18),
            ev(5, "Past", -120),
            ev(6, "Real", 40)
        )
        assertEquals("Real",
            CalendarPillLogic.nextEvent(events, now)?.event?.title)
        // All-day allowed only for StandBy slot caller.
        assertEquals("Holiday", CalendarPillLogic.nextEvent(
            listOf(ev(3, "Holiday", 15, allDay = true)), now,
            includeAllDay = true)?.event?.title)
        assertNull(CalendarPillLogic.nextEvent(emptyList(), now))
        // Beyond horizon: not "next".
        assertNull(CalendarPillLogic.nextEvent(
            listOf(ev(7, "Far", 60 * 30)), now))
    }

    @Test fun calendar_dedupesMirroredCalendars() {
        val next = CalendarPillLogic.nextEvent(
            listOf(ev(1, "Standup", 20), ev(2, " standup ", 20)),
            now)
        assertEquals(1L, next?.event?.id)
    }

    @Test fun calendar_zeroLengthEvent_assumedDuration() {
        val e = CalendarPillLogic.EventInput(
            1, "Ping", now - 5 * 60_000L, now - 5 * 60_000L)
        val next = CalendarPillLogic.nextEvent(listOf(e), now)
        assertEquals(CalendarPillLogic.Phase.ONGOING, next?.phase)
    }

    @Test fun calendar_countdownAndTitle() {
        val soon = CalendarPillLogic.nextEvent(
            listOf(ev(1, "A very long meeting title here", 5)), now)!!
        assertEquals("in 5 min",
            CalendarPillLogic.countdownText(soon))
        val title = CalendarPillLogic.pillTitle(soon.event.title)
        assertTrue(title.length <= 18)
        assertTrue(title.endsWith("…"))
        assertEquals("Short", CalendarPillLogic.pillTitle(" Short "))
    }

    @Test fun calendar_refreshDelay_boundaryNotPoll() {
        // Event in 90 min, lead 60 -> wake in 30 min, capped 15.
        assertEquals(15L * 60_000L, CalendarPillLogic.refreshDelayMs(
            listOf(ev(1, "X", 90)), now))
        // Event in 65 min -> lead boundary in 5 min.
        assertEquals(5L * 60_000L, CalendarPillLogic.refreshDelayMs(
            listOf(ev(1, "X", 65)), now))
        assertNull(CalendarPillLogic.refreshDelayMs(emptyList(), now))
    }

    // ---------------- Clean status bar ----------------

    @Test fun clean_defaultOff() {
        assertFalse(CleanStatusBarLogic.DEFAULT_ENABLED)
        assertEquals("icon_blacklist", CleanStatusBarLogic.KEY)
        assertEquals(CleanStatusBarLogic.Action.NOOP,
            CleanStatusBarLogic.decide(
                enabled = false, masterEnabled = true,
                appliedByUs = false, mechanismAvailable = true,
                readbackMatched = null, applyAttempts = 0))
    }

    @Test fun clean_mergePreservesExistingEntries() {
        val merged = CleanStatusBarLogic.mergedValue(
            "tty, custom_slot",
            setOf(CleanStatusBarLogic.Slot.ALARM,
                CleanStatusBarLogic.Slot.BLUETOOTH))
        assertEquals("tty,custom_slot,alarm_clock,bluetooth", merged)
        // Already-present slot not duplicated.
        assertEquals("alarm_clock", CleanStatusBarLogic.mergedValue(
            "alarm_clock",
            setOf(CleanStatusBarLogic.Slot.ALARM)))
        assertEquals("alarm_clock,bluetooth,volume",
            CleanStatusBarLogic.mergedValue(
                null, CleanStatusBarLogic.DEFAULT_SLOTS))
    }

    @Test fun clean_exactRestore_absentAndPresent() {
        val hide = CleanStatusBarLogic.DEFAULT_SLOTS
        // Was absent -> delete key exactly.
        assertEquals(CleanStatusBarLogic.Write.DeleteKey,
            CleanStatusBarLogic.restoreWrite(
                original = null,
                writtenByUs = "alarm_clock,bluetooth,volume",
                current = "alarm_clock,bluetooth,volume",
                hide = hide))
        // Was present -> restore verbatim (even odd spacing
        // is normalised by serialise comparison, value kept).
        assertEquals(
            CleanStatusBarLogic.Write.Put("tty"),
            CleanStatusBarLogic.restoreWrite(
                original = "tty",
                writtenByUs = "tty,alarm_clock,bluetooth,volume",
                current = "tty,alarm_clock,bluetooth,volume",
                hide = hide))
        // Never applied -> touch nothing.
        assertEquals(CleanStatusBarLogic.Write.NoOp,
            CleanStatusBarLogic.restoreWrite(
                original = null, writtenByUs = null,
                current = "tty", hide = hide))
    }

    @Test fun clean_mergeRestore_keepsLaterUserEdits() {
        val hide = CleanStatusBarLogic.DEFAULT_SLOTS
        // User added "cast" while we were applied: keep cast,
        // remove only ours.
        assertEquals(
            CleanStatusBarLogic.Write.Put("cast"),
            CleanStatusBarLogic.restoreWrite(
                original = null,
                writtenByUs = "alarm_clock,bluetooth,volume",
                current = "alarm_clock,bluetooth,volume,cast",
                hide = hide))
        // User removed one of ours + added theirs.
        assertEquals(
            CleanStatusBarLogic.Write.Put("tty,cast"),
            CleanStatusBarLogic.restoreWrite(
                original = "tty",
                writtenByUs = "tty,alarm_clock,bluetooth,volume",
                current = "tty,alarm_clock,cast",
                hide = hide))
    }

    @Test fun clean_decide_neverStuckPaths() {
        fun decide(
            enabled: Boolean = true, master: Boolean = true,
            applied: Boolean = false, mech: Boolean = true,
            readback: Boolean? = null, attempts: Int = 0
        ) = CleanStatusBarLogic.decide(
            enabled, master, applied, mech, readback, attempts)

        assertEquals(CleanStatusBarLogic.Action.APPLY, decide())
        assertEquals(CleanStatusBarLogic.Action.NEEDS_MECHANISM,
            decide(mech = false))
        // Toggle off / master off while applied -> restore.
        assertEquals(CleanStatusBarLogic.Action.RESTORE,
            decide(enabled = false, applied = true))
        assertEquals(CleanStatusBarLogic.Action.RESTORE,
            decide(master = false, applied = true))
        // Applied + verified -> steady state, no rewrite.
        assertEquals(CleanStatusBarLogic.Action.NOOP,
            decide(applied = true, readback = true))
        // ColorOS readback mismatch -> unsupported, stop.
        assertEquals(CleanStatusBarLogic.Action.UNSUPPORTED_OEM,
            decide(applied = true, readback = false))
        // Attempt cap: never fight the OEM forever.
        assertEquals(CleanStatusBarLogic.Action.UNSUPPORTED_OEM,
            decide(attempts = 3))
    }

    @Test fun clean_oemWarning_colorOsFamily() {
        assertTrue(CleanStatusBarLogic.oemMayIgnore("OPPO", "OPPO"))
        assertTrue(CleanStatusBarLogic.oemMayIgnore("realme", null))
        assertTrue(CleanStatusBarLogic.oemMayIgnore(null, "OnePlus"))
        assertFalse(CleanStatusBarLogic.oemMayIgnore("Google", "google"))
        assertFalse(CleanStatusBarLogic.oemMayIgnore(null, null))
    }

    @Test fun clean_neverHideable_informationSlots() {
        val keys = CleanStatusBarLogic.Slot.entries.map { it.key }
        for (forbidden in listOf(
            "battery", "clock", "wifi", "mobile", "signal")) {
            assertFalse("$forbidden must not be hideable",
                forbidden in keys)
        }
    }
}

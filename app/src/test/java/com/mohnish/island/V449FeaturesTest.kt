package com.mohnish.island

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * v4.2.49 workstream D: Swipe Carousel, Moment Celebrations,
 * Share Shelf 2.0 / Scheduled Pins, What's New once-logic.
 * All pure — no phone, no prefs, no IslandState.
 */
class V449FeaturesTest {

    private val kolkata: ZoneId = ZoneId.of("Asia/Kolkata")
    private val newYork: ZoneId = ZoneId.of("America/New_York")

    private fun src(name: String): String {
        val roots = listOf(
            "app/src/main/java/com/mohnish/island",
            "src/main/java/com/mohnish/island",
            "../app/src/main/java/com/mohnish/island"
        )
        for (r in roots) {
            val f = File(r, name)
            if (f.exists()) return f.readText()
        }
        error("source not found: $name")
    }

    private fun ms(
        y: Int, mo: Int, d: Int, h: Int, mi: Int,
        zone: ZoneId = kolkata
    ): Long = LocalDateTime.of(y, mo, d, h, mi)
        .atZone(zone).toInstant().toEpochMilli()

    // -- Carousel ------------------------------------------------------

    private fun entry(
        id: String, at: Long,
        kind: CarouselLogic.EntryKind =
            CarouselLogic.EntryKind.LIVE_ALERT,
        dismissible: Boolean = true
    ) = CarouselLogic.Entry(id, at, kind, dismissible)

    @Test fun carouselNewestFirstStableOnTies() {
        val entries = listOf(
            entry("old", 100), entry("new", 300),
            entry("mid", 200), entry("tie", 300)
        )
        assertEquals(
            listOf("new", "tie", "mid", "old"),
            CarouselLogic.orderedIds(entries)
        )
    }

    @Test fun carouselSwipeLeftCyclesOlderAndWraps() {
        val entries = listOf(
            entry("a", 300), entry("b", 200), entry("c", 100)
        )
        var cur: String? = "a"
        val seen = mutableListOf<String?>()
        repeat(4) {
            cur = CarouselLogic.nextId(
                entries, cur, CarouselLogic.SwipeDirection.LEFT
            )
            seen += cur
        }
        // a -> b -> c -> wrap to a -> b. Every alert reachable.
        assertEquals(listOf("b", "c", "a", "b"), seen)
    }

    @Test fun carouselSwipeRightCyclesNewerAndWraps() {
        val entries = listOf(
            entry("a", 300), entry("b", 200), entry("c", 100)
        )
        assertEquals(
            "c",
            CarouselLogic.nextId(
                entries, "a", CarouselLogic.SwipeDirection.RIGHT
            )
        )
        assertEquals(
            "a",
            CarouselLogic.nextId(
                entries, "b", CarouselLogic.SwipeDirection.RIGHT
            )
        )
    }

    @Test fun carouselEmptySingleAndStaleId() {
        assertNull(
            CarouselLogic.nextId(
                emptyList(), null,
                CarouselLogic.SwipeDirection.LEFT
            )
        )
        val one = listOf(entry("only", 1))
        assertEquals(
            "only",
            CarouselLogic.nextId(
                one, "only", CarouselLogic.SwipeDirection.LEFT
            )
        )
        assertFalse(CarouselLogic.canCycle(1))
        assertTrue(CarouselLogic.canCycle(2))
        val two = listOf(entry("new", 2), entry("old", 1))
        // Stale current (removed mid-gesture) re-enters safely.
        assertEquals(
            "new",
            CarouselLogic.nextId(
                two, "gone", CarouselLogic.SwipeDirection.LEFT
            )
        )
        assertEquals(
            "old",
            CarouselLogic.nextId(
                two, "gone", CarouselLogic.SwipeDirection.RIGHT
            )
        )
        assertEquals(-1, CarouselLogic.nextIndex(0, 0,
            CarouselLogic.SwipeDirection.LEFT))
    }

    @Test fun carouselSwipeThresholds() {
        val left = CarouselLogic.SwipeDirection.LEFT
        val right = CarouselLogic.SwipeDirection.RIGHT
        val none = CarouselLogic.SwipeDirection.NONE
        // Deliberate drag past threshold.
        assertEquals(left, CarouselLogic.decideSwipe(-40f, 0f))
        assertEquals(right, CarouselLogic.decideSwipe(40f, 0f))
        // Tap wobble: nothing.
        assertEquals(none, CarouselLogic.decideSwipe(-8f, 0f))
        assertEquals(none, CarouselLogic.decideSwipe(20f, 100f))
        // Short fast fling with matching drag.
        assertEquals(left, CarouselLogic.decideSwipe(-14f, -600f))
        assertEquals(right, CarouselLogic.decideSwipe(14f, 600f))
        // Fling with almost no travel: jitter, ignored.
        assertEquals(none, CarouselLogic.decideSwipe(-4f, -900f))
        // Drag left, flick back right: cancelled.
        assertEquals(none, CarouselLogic.decideSwipe(-40f, 700f))
        // Huge drag wins over a contrary release flick.
        assertEquals(left, CarouselLogic.decideSwipe(-90f, 700f))
    }

    @Test fun carouselVerticalGestureIsNotASwipe() {
        // Expand/dismiss drags must never cycle the pill.
        assertEquals(
            CarouselLogic.SwipeDirection.NONE,
            CarouselLogic.decideSwipe(-40f, 60f, -800f, 900f)
        )
        assertEquals(
            CarouselLogic.SwipeDirection.LEFT,
            CarouselLogic.decideSwipe(-60f, 20f, -800f, 100f)
        )
    }

    @Test fun carouselNewestTakesPillUnlessBrowsing() {
        val entries = listOf(entry("new", 300), entry("old", 100))
        assertEquals(
            "new",
            CarouselLogic.idOnNewArrival(entries, "old", "new")
        )
        assertEquals(
            "old",
            CarouselLogic.idOnNewArrival(
                entries, "old", "new", carouselActive = true
            )
        )
    }

    @Test fun carouselRemovalLandsOnNeighbourNoWrap() {
        val before = listOf("a", "b", "c")
        assertEquals(
            "c",
            CarouselLogic.idAfterRemoval(
                before, "b", listOf("a", "c")
            )
        )
        // Dismissing the oldest goes to its newer neighbour,
        // never teleports/wraps.
        assertEquals(
            "b",
            CarouselLogic.idAfterRemoval(
                before, "c", listOf("a", "b")
            )
        )
        assertNull(
            CarouselLogic.idAfterRemoval(before, "a", emptyList())
        )
    }

    @Test fun carouselDismissRulesPreserved() {
        val live = entry("live", 1)
        val notif = entry(
            "n", 1, CarouselLogic.EntryKind.NOTIFICATION
        )
        val ongoing = entry("call", 1, dismissible = false)
        // Carousel swipe itself never dismisses anything.
        assertEquals(
            CarouselLogic.DismissAction.NONE,
            CarouselLogic.dismissAction(
                live, dismissRevealed = true,
                viaCarouselSwipe = true
            )
        )
        // Live alert: two-step reveal then dismiss.
        assertEquals(
            CarouselLogic.DismissAction.REVEAL_DISMISS,
            CarouselLogic.dismissAction(live, false)
        )
        assertEquals(
            CarouselLogic.DismissAction.DISMISS,
            CarouselLogic.dismissAction(live, true)
        )
        // Notification: direct dismiss.
        assertEquals(
            CarouselLogic.DismissAction.DISMISS,
            CarouselLogic.dismissAction(notif, false)
        )
        // Non-dismissible: session-hide only, revealed or not.
        assertEquals(
            CarouselLogic.DismissAction.SESSION_HIDE,
            CarouselLogic.dismissAction(ongoing, true)
        )
    }

    @Test fun carouselDotWindow() {
        assertTrue(CarouselLogic.dotWindow(1, 0).isEmpty())
        assertEquals(0..2, CarouselLogic.dotWindow(3, 1))
        assertEquals(0..4, CarouselLogic.dotWindow(9, 0))
        assertEquals(2..6, CarouselLogic.dotWindow(9, 4))
        assertEquals(4..8, CarouselLogic.dotWindow(9, 8))
    }

    // -- Moments: true positives ---------------------------------------

    private fun kind(title: String, body: String) =
        MomentLogic.classify(title, body)?.kind

    @Test fun momentWicket() {
        assertEquals(
            MomentLogic.Kind.WICKET,
            kind("WICKET!", "IND 142/3, Sharma out")
        )
        assertEquals(
            MomentLogic.Kind.WICKET,
            kind("IND vs AUS", "Wicket! AUS 88/2 in 12 overs")
        )
        assertEquals(
            MomentLogic.Kind.WICKET,
            kind(
                "IND 142/3",
                "Sharma c Rahul b Bumrah, dismissed"
            )
        )
        val m = MomentLogic.classify(
            "WICKET!", "IND 142/3, Sharma out"
        )!!
        assertEquals("142/3", m.detail)
    }

    @Test fun momentGoal() {
        assertEquals(
            MomentLogic.Kind.GOAL,
            kind("GOAL!", "Arsenal 2-1 Chelsea")
        )
        assertEquals(
            MomentLogic.Kind.GOAL,
            kind("Premier League", "Goal for Arsenal, 2-1")
        )
        assertEquals(
            MomentLogic.Kind.GOAL,
            kind("GOAL: Saka scores", "45' Arsenal lead")
        )
    }

    @Test fun momentDownloadComplete() {
        assertEquals(
            MomentLogic.Kind.DOWNLOAD_COMPLETE,
            kind("Download complete", "movie.mp4")
        )
        assertEquals(
            MomentLogic.Kind.DOWNLOAD_COMPLETE,
            kind("Chrome", "File downloaded successfully")
        )
        assertEquals(
            MomentLogic.Kind.DOWNLOAD_COMPLETE,
            kind("Drive", "Finished downloading report.pdf")
        )
    }

    @Test fun momentPaymentSuccess() {
        assertEquals(
            MomentLogic.Kind.PAYMENT_SUCCESS,
            kind("Payment successful", "₹500 to Sharma")
        )
        assertEquals(
            MomentLogic.Kind.PAYMENT_SUCCESS,
            kind("GPay", "Paid ₹500 to Sharma")
        )
        assertEquals(
            MomentLogic.Kind.PAYMENT_SUCCESS,
            kind("PhonePe", "₹1,000 received via UPI")
        )
        val m = MomentLogic.classify(
            "GPay", "Paid ₹500 to Sharma"
        )!!
        assertEquals("₹500", m.detail)
    }

    // -- Moments: false positives must stay silent ---------------------

    @Test fun momentChatAndCasualTextNeverCelebrates() {
        assertNull(kind("Rahul", "nice wicket bro"))
        assertNull(kind("Rahul", "what a goal that was"))
        assertNull(kind("Notes", "my goal is to study daily"))
        assertNull(kind("Fitness", "Daily goal achieved! 10000 steps"))
        assertNull(kind("Cricket", "Wicket-keeper announced for the tour"))
        assertNull(kind("Football", "Goalkeeper signs new contract"))
        assertNull(kind("Football", "Goal kick to Arsenal"))
        assertNull(kind("Football", "Own goal, Arsenal 1-1 Chelsea"))
        assertNull(kind("Football", "Goal disallowed, offside"))
    }

    @Test fun momentPaymentTrapsNeverCelebrate() {
        assertNull(kind("GPay", "Payment failed, ₹500 to Sharma"))
        assertNull(kind("GPay", "Payment pending, ₹500"))
        assertNull(kind("Sharma", "Payment request of ₹500"))
        assertNull(kind("Bank", "₹500 will be debited tomorrow"))
        assertNull(kind("Bank", "EMI due: ₹2,000, pay now"))
        assertNull(kind("Shop", "You received a cashback offer"))
        assertNull(kind("Bank", "Refund initiated for ₹500"))
        // No amount + no recipient = not enough structure.
        assertNull(kind("Rahul", "I paid him yesterday"))
    }

    @Test fun momentDownloadTrapsNeverCelebrate() {
        assertNull(kind("Chrome", "Downloading movie.mp4, 40%"))
        assertNull(kind("Play Store", "Tap to download the update"))
        assertNull(kind("Chrome", "Download failed"))
        assertNull(kind("Chrome", "Download paused"))
        assertNull(kind("App", "Download now and get rewards"))
    }

    @Test fun momentOtpNeverCelebrates() {
        assertNull(
            kind(
                "Bank",
                "Your OTP is 123456. Payment successful " +
                    "for ₹500. Do not share."
            )
        )
        assertNull(kind("App", "Verification code: 998877"))
    }

    @Test fun momentDedupeAndGap() {
        val m = MomentLogic.classify(
            "GOAL!", "Arsenal 2-1 Chelsea"
        )!!
        assertTrue(
            MomentLogic.celebrationDue(m, null, 0L, 10_000L)
        )
        // Same notification reposted a minute later: no replay.
        assertFalse(
            MomentLogic.celebrationDue(
                m, m.key, 10_000L, 70_000L
            )
        )
        // A different moment 1s later: too close, no stacking.
        val other = m.copy(key = "other")
        assertFalse(
            MomentLogic.celebrationDue(
                other, m.key, 10_000L, 11_000L
            )
        )
        assertTrue(
            MomentLogic.celebrationDue(
                other, m.key, 10_000L, 20_000L
            )
        )
        // Same moment again after the dedupe window: allowed.
        assertTrue(
            MomentLogic.celebrationDue(
                m, m.key, 10_000L,
                10_000L + MomentLogic.DEDUPE_WINDOW_MS
            )
        )
    }

    @Test fun momentConfettiDeterministicAndBounded() {
        val a = MomentLogic.confettiParticles(seed = 42)
        val b = MomentLogic.confettiParticles(seed = 42)
        assertEquals(a, b)
        assertEquals(MomentLogic.PARTICLE_COUNT, a.size)
        for (p in a) {
            assertTrue(p.xFraction in 0f..1f)
            assertTrue(p.delayFraction in 0f..0.35f)
            assertTrue(p.fallSpeed in 0.75f..1.3f)
            assertTrue(p.colorIndex in 0..5)
        }
        assertTrue(
            MomentLogic.durationMs(MomentLogic.Kind.GOAL)
                in 2_000L..4_000L
        )
    }

    // -- Scheduled Pins -------------------------------------------------

    private fun pin(
        id: String = "p1",
        title: String = "Maths exam",
        trigger: Long,
        repeat: ScheduledPinLogic.Repeat =
            ScheduledPinLogic.Repeat.NONE,
        category: ScheduledPinLogic.Category =
            ScheduledPinLogic.Category.EXAM,
        lead: Int = 0,
        enabled: Boolean = true,
        lastFired: Long = 0L,
        snooze: Long = 0L,
        created: Long = 0L
    ) = ScheduledPinLogic.ScheduledPin(
        id = id, title = title, triggerAtMs = trigger,
        repeat = repeat, category = category,
        leadMinutes = lead, enabled = enabled,
        createdAtMs = created, lastFiredAtMs = lastFired,
        snoozeUntilMs = snooze
    )

    @Test fun pinOneTimeNextAndDue() {
        val now = ms(2026, 12, 23, 9, 0)
        val exam = pin(trigger = ms(2026, 12, 24, 10, 0), lead = 60)
        // Fires one hour before the exam.
        assertEquals(
            ms(2026, 12, 24, 9, 0),
            ScheduledPinLogic.nextTriggerMs(exam, now, kolkata)
        )
        assertFalse(ScheduledPinLogic.isDue(exam, now, kolkata))
        val atFire = ms(2026, 12, 24, 9, 5)
        assertTrue(ScheduledPinLogic.isDue(exam, atFire, kolkata))
        assertEquals(
            "Due now",
            ScheduledPinLogic.countdownLabel(exam, atFire, kolkata)
        )
        // After firing: spent, never refires, nothing scheduled.
        val fired = ScheduledPinLogic.markFired(
            exam, ms(2026, 12, 24, 9, 0)
        )
        assertFalse(fired.enabled)
        assertFalse(ScheduledPinLogic.isDue(fired, atFire, kolkata))
        assertNull(
            ScheduledPinLogic.nextTriggerMs(fired, atFire, kolkata)
        )
        assertTrue(ScheduledPinLogic.isExhausted(fired, atFire))
    }

    @Test fun pinMissedBeyondGraceDoesNotFireStale() {
        val dose = pin(
            title = "Medicine",
            trigger = ms(2026, 12, 23, 8, 0),
            repeat = ScheduledPinLogic.Repeat.DAILY,
            category = ScheduledPinLogic.Category.MEDICINE
        )
        // 30 min late: still due. 5 hours late: skipped,
        // tomorrow's dose is next.
        assertTrue(
            ScheduledPinLogic.isDue(
                dose, ms(2026, 12, 23, 8, 30), kolkata
            )
        )
        val late = ms(2026, 12, 23, 13, 0)
        assertFalse(ScheduledPinLogic.isDue(dose, late, kolkata))
        assertEquals(
            ms(2026, 12, 24, 8, 0),
            ScheduledPinLogic.nextTriggerMs(dose, late, kolkata)
        )
    }

    @Test fun pinDailyAndWeeklyNextTrigger() {
        val daily = pin(
            trigger = ms(2026, 12, 20, 8, 0),
            repeat = ScheduledPinLogic.Repeat.DAILY
        )
        assertEquals(
            ms(2026, 12, 24, 8, 0),
            ScheduledPinLogic.nextOccurrenceAfter(
                daily, ms(2026, 12, 23, 9, 0), kolkata
            )
        )
        // Exactly at an occurrence: next is tomorrow (strictly
        // after), latest is today.
        assertEquals(
            ms(2026, 12, 23, 8, 0),
            ScheduledPinLogic.latestOccurrenceAtOrBefore(
                daily, ms(2026, 12, 23, 8, 0), kolkata
            )
        )
        val weekly = pin(
            trigger = ms(2026, 12, 21, 18, 0), // Monday
            repeat = ScheduledPinLogic.Repeat.WEEKLY
        )
        assertEquals(
            ms(2026, 12, 28, 18, 0),
            ScheduledPinLogic.nextOccurrenceAfter(
                weekly, ms(2026, 12, 23, 9, 0), kolkata
            )
        )
        // Future-anchored series: first occurrence is the anchor.
        val future = pin(
            trigger = ms(2027, 1, 10, 8, 0),
            repeat = ScheduledPinLogic.Repeat.DAILY
        )
        assertEquals(
            ms(2027, 1, 10, 8, 0),
            ScheduledPinLogic.nextOccurrenceAfter(
                future, ms(2026, 12, 23, 9, 0), kolkata
            )
        )
        assertNull(
            ScheduledPinLogic.latestOccurrenceAtOrBefore(
                future, ms(2026, 12, 23, 9, 0), kolkata
            )
        )
    }

    @Test fun pinDailyKeepsWallTimeAcrossDst() {
        // US DST starts 2026-03-08: 9:00 must stay 9:00 local,
        // not drift to 10:00 via a fixed 24h step.
        val dose = pin(
            trigger = ms(2026, 3, 6, 9, 0, newYork),
            repeat = ScheduledPinLogic.Repeat.DAILY
        )
        val next = ScheduledPinLogic.nextOccurrenceAfter(
            dose, ms(2026, 3, 8, 10, 0, newYork), newYork
        )!!
        assertEquals(ms(2026, 3, 9, 9, 0, newYork), next)
    }

    @Test fun pinFiredTodayDailyWaitsForTomorrow() {
        val dose = pin(
            trigger = ms(2026, 12, 20, 8, 0),
            repeat = ScheduledPinLogic.Repeat.DAILY,
            lastFired = ms(2026, 12, 23, 8, 0)
        )
        val now = ms(2026, 12, 23, 8, 10)
        assertFalse(ScheduledPinLogic.isDue(dose, now, kolkata))
        assertEquals(
            ms(2026, 12, 24, 8, 0),
            ScheduledPinLogic.nextTriggerMs(dose, now, kolkata)
        )
    }

    @Test fun pinSnoozeDefersWithoutShiftingSeries() {
        val dose = pin(
            trigger = ms(2026, 12, 20, 8, 0),
            repeat = ScheduledPinLogic.Repeat.DAILY
        )
        val snoozed = ScheduledPinLogic.snooze(
            dose, ms(2026, 12, 23, 8, 30)
        )
        assertFalse(
            ScheduledPinLogic.isDue(
                snoozed, ms(2026, 12, 23, 8, 10), kolkata
            )
        )
        assertEquals(
            ms(2026, 12, 23, 8, 30),
            ScheduledPinLogic.nextTriggerMs(
                snoozed, ms(2026, 12, 23, 8, 10), kolkata
            )
        )
        assertTrue(
            ScheduledPinLogic.isDue(
                snoozed, ms(2026, 12, 23, 8, 31), kolkata
            )
        )
    }

    @Test fun pinDisabledNeverDueOrScheduled() {
        val off = pin(
            trigger = ms(2026, 12, 23, 8, 0), enabled = false
        )
        val now = ms(2026, 12, 23, 8, 5)
        assertFalse(ScheduledPinLogic.isDue(off, now, kolkata))
        assertNull(
            ScheduledPinLogic.nextTriggerMs(off, now, kolkata)
        )
        assertNull(
            ScheduledPinLogic.countdownLabel(off, now, kolkata)
        )
    }

    @Test fun pinValidation() {
        val now = ms(2026, 12, 23, 9, 0)
        assertTrue(
            ScheduledPinLogic.validate(
                pin(trigger = ms(2026, 12, 24, 9, 0)), now
            ).isEmpty()
        )
        assertTrue(
            ScheduledPinLogic.PinError.BLANK_TITLE in
                ScheduledPinLogic.validate(
                    pin(title = "  ",
                        trigger = ms(2026, 12, 24, 9, 0)), now
                )
        )
        assertTrue(
            ScheduledPinLogic.PinError.PAST_ONE_TIME in
                ScheduledPinLogic.validate(
                    pin(trigger = ms(2026, 12, 22, 9, 0)), now
                )
        )
        // Repeating anchor in the past is fine.
        assertTrue(
            ScheduledPinLogic.validate(
                pin(
                    trigger = ms(2026, 12, 1, 8, 0),
                    repeat = ScheduledPinLogic.Repeat.DAILY
                ), now
            ).isEmpty()
        )
        // Lead that pulls the fire time into the past: invalid.
        assertTrue(
            ScheduledPinLogic.PinError.PAST_ONE_TIME in
                ScheduledPinLogic.validate(
                    pin(
                        trigger = ms(2026, 12, 23, 9, 30),
                        lead = 60
                    ), now
                )
        )
    }

    @Test fun pinShelfOrderDueFirstThenSoonest() {
        val now = ms(2026, 12, 23, 9, 0)
        val due = pin(
            id = "due", trigger = ms(2026, 12, 23, 8, 45)
        )
        val soon = pin(
            id = "soon", trigger = ms(2026, 12, 23, 11, 0)
        )
        val later = pin(
            id = "later", trigger = ms(2026, 12, 25, 11, 0)
        )
        val off = pin(
            id = "off", trigger = ms(2026, 12, 23, 10, 0),
            enabled = false
        )
        val sorted = ScheduledPinLogic.sortForShelf(
            listOf(later, off, soon, due), now, kolkata
        )
        assertEquals(
            listOf("due", "soon", "later", "off"),
            sorted.map { it.id }
        )
        assertEquals(
            listOf("due"),
            ScheduledPinLogic.duePins(
                listOf(later, soon, due), now, kolkata
            ).map { it.id }
        )
    }

    @Test fun pinCountdownLabels() {
        val now = ms(2026, 12, 23, 9, 0)
        assertEquals(
            "in 45m",
            ScheduledPinLogic.countdownLabel(
                pin(trigger = ms(2026, 12, 23, 9, 45)),
                now, kolkata
            )
        )
        assertEquals(
            "in 3h 5m",
            ScheduledPinLogic.countdownLabel(
                pin(trigger = ms(2026, 12, 23, 12, 5)),
                now, kolkata
            )
        )
        assertEquals(
            "in 2d",
            ScheduledPinLogic.countdownLabel(
                pin(trigger = ms(2026, 12, 25, 9, 0)),
                now, kolkata
            )
        )
    }

    @Test fun pinCodecRoundTripAndCorruption() {
        val tricky = ScheduledPinLogic.ScheduledPin(
            id = "id|1",
            title = "Train | Delhi\nPlatform 5",
            triggerAtMs = 123456789L,
            repeat = ScheduledPinLogic.Repeat.WEEKLY,
            category = ScheduledPinLogic.Category.TRAIN,
            note = "PNR note 100% | sure",
            leadMinutes = 45,
            enabled = true,
            createdAtMs = 111L,
            lastFiredAtMs = 222L,
            snoozeUntilMs = 333L
        )
        assertEquals(
            tricky,
            ScheduledPinLogic.decodePin(
                ScheduledPinLogic.encodePin(tricky)
            )
        )
        val many = listOf(
            tricky, pin(trigger = ms(2026, 12, 24, 9, 0))
        )
        assertEquals(
            many,
            ScheduledPinLogic.decodePins(
                ScheduledPinLogic.encodePins(many)
            )
        )
        assertNull(ScheduledPinLogic.decodePin("garbage"))
        assertNull(ScheduledPinLogic.decodePin("v1|only|three"))
        assertEquals(
            emptyList<ScheduledPinLogic.ScheduledPin>(),
            ScheduledPinLogic.decodePins("\n\n")
        )
        // One corrupt line never loses the good pins.
        val mixed = ScheduledPinLogic.encodePin(tricky) +
            "\nbroken|line\n" +
            ScheduledPinLogic.encodePin(many[1])
        assertEquals(2, ScheduledPinLogic.decodePins(mixed).size)
    }

    @Test fun pinCreateAndDefaultLeads() {
        val p = ScheduledPinLogic.create(
            id = "exam1", title = "  Physics exam ",
            dateTime = LocalDateTime.of(2027, 2, 17, 10, 0),
            zone = kolkata,
            category = ScheduledPinLogic.Category.EXAM,
            nowMs = 42L
        )
        assertEquals("Physics exam", p.title)
        assertEquals(60, p.leadMinutes)
        assertEquals(ms(2027, 2, 17, 10, 0), p.triggerAtMs)
        assertEquals(
            0,
            ScheduledPinLogic.defaultLeadMinutes(
                ScheduledPinLogic.Category.MEDICINE
            )
        )
        assertEquals(
            45,
            ScheduledPinLogic.defaultLeadMinutes(
                ScheduledPinLogic.Category.TRAIN
            )
        )
    }

    // -- What's New -----------------------------------------------------

    @Test fun whatsNewVersionCompare() {
        assertTrue(
            WhatsNewLogic.compareVersions("4.2.49", "4.2.40") > 0
        )
        assertTrue(
            WhatsNewLogic.compareVersions("4.2.40", "4.2.49") < 0
        )
        assertEquals(
            0, WhatsNewLogic.compareVersions("4.2.49", "4.2.49")
        )
        assertEquals(
            0, WhatsNewLogic.compareVersions("4.2", "4.2.0")
        )
        assertTrue(
            WhatsNewLogic.compareVersions("4.10.0", "4.2.49") > 0
        )
        assertEquals(
            0,
            WhatsNewLogic.compareVersions("4.2.49-beta", "4.2.49")
        )
    }

    @Test fun whatsNewShowsOnceAfterUpdateNeverOnFreshInstall() {
        // Updating from GitHub v4.2.40 (no last-seen key yet).
        assertTrue(
            WhatsNewLogic.shouldShow(null, "4.2.49", false)
        )
        assertTrue(
            WhatsNewLogic.shouldShow("4.2.40", "4.2.49", false)
        )
        assertTrue(
            WhatsNewLogic.shouldShow("", "4.2.49", false)
        )
        // Already seen this version: never again.
        assertFalse(
            WhatsNewLogic.shouldShow("4.2.49", "4.2.49", false)
        )
        assertFalse(
            WhatsNewLogic.shouldShow("4.2.50", "4.2.49", false)
        )
        // Fresh install: no popup, coordinator just marks seen.
        assertFalse(
            WhatsNewLogic.shouldShow(null, "4.2.49", true)
        )
        assertTrue(
            WhatsNewLogic.featuresFor(null, "4.2.49", true)
                .isEmpty()
        )
        assertEquals(
            WhatsNewLogic.FEATURES,
            WhatsNewLogic.featuresFor("4.2.40", "4.2.49", false)
        )
    }

    @Test fun whatsNewFeatureListCoversRelease() {
        val ids = WhatsNewLogic.FEATURES.map { it.id }
        assertEquals(
            // v4.2.53: max 3 rows, pet first, no games copy.
            listOf("bugfix", "charging_details", "alert_colours"),
            ids
        )
        // Minimal text: every row is one short line.
        for (f in WhatsNewLogic.FEATURES) {
            assertTrue(f.title.length <= 24)
            assertTrue(f.body.length <= 64)
        }
        // v4.2.62: auto-preview removed, no toggles left.
        assertTrue(WhatsNewLogic.toggleFeatures().isEmpty())
    }

    // -- Source gates ----------------------------------------------------

    @Test fun sourcePopupHasCrossAndNoToast() {
        val text = src("V449Features.kt")
        assertTrue(text.contains("Glyph.CLOSE"))
        assertTrue(text.contains("contentDescription = \"Close\""))
        assertFalse(text.contains("Toast"))
        // Self-contained: coordinator owns prefs/state wiring.
        assertFalse(text.contains("Prefs."))
        assertFalse(text.contains("IslandState."))
    }
}

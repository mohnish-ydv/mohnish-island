package com.mohnish.island

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar

class Logic453Test {
    // ---- Seek: single trackKey (AUTHOR equality) ----
    @Test fun trackKeyAuthorEqualsDisplayArtist() {
        // YouTube: only AUTHOR set. Display artist and seek key
        // must be identical (old seek key omitted AUTHOR).
        val artist = SeekScrubLogic.artistOf(
            null, null, "Channel", null, null)
        assertEquals("Channel", artist)
        val key = SeekScrubLogic.trackKey(
            "Video", null, null, null, "Channel", null, null, 1000L)
        assertEquals("Video|Channel|1000", key)
        // Album-only also survives.
        assertEquals("Song|Album|5", SeekScrubLogic.trackKey(
            "Song", null, null, null, null, null, "Album", 5L))
        // Blank ARTIST falls through to AUTHOR.
        assertEquals("Channel", SeekScrubLogic.artistOf(
            "", null, "Channel", null, null))
    }

    @Test fun scrubToPendingAtomicMonotonic() {
        val (pending, target) = SeekScrubLogic.onRelease(
            SeekScrubLogic.onDrag(0.8f), 100_000L, 1000L,
            generation = 3, trackKey = "t|a|100000")
        assertEquals(80_000L, target)
        assertTrue(pending is SeekScrubLogic.PendingSeek)
        // Poll with stale position must not overwrite / snap back.
        assertFalse(SeekScrubLogic.pollMayOverwrite(pending))
        assertEquals(80_500L, SeekScrubLogic.displayedPositionMs(
            pending, 10_000L, 100_000L, 1500L, playing = true))
        // Confirmed slightly behind target: still monotonic.
        assertEquals(80_500L, SeekScrubLogic.displayedPositionMs(
            pending, 80_200L, 100_000L, 1500L, playing = true))
        assertTrue(SeekScrubLogic.onSessionPosition(
            pending, 80_200L, 1500L) is SeekScrubLogic.Idle)
        // Backward seek: stale far-ahead position not confirmed.
        val back = SeekScrubLogic.PendingSeek(10_000L, 1000L)
        assertFalse(SeekScrubLogic.isConfirmed(back, 80_000L, 1500L))
        assertEquals(10_500L, SeekScrubLogic.displayedPositionMs(
            back, 80_000L, 100_000L, 1500L, playing = true))
    }

    @Test fun bufferingExtendsHoldCapped() {
        val p = SeekScrubLogic.PendingSeek(50_000L, 0L)
        // Buffering at 4s: still held (base timeout 2.5s passed).
        assertTrue(SeekScrubLogic.onSessionPosition(
            p, 10_000L, 4000L, playing = true, buffering = true)
            is SeekScrubLogic.PendingSeek)
        // Cap 9s wall even while buffering.
        assertTrue(SeekScrubLogic.onSessionPosition(
            p, 10_000L, 9000L, playing = true, buffering = true)
            is SeekScrubLogic.Idle)
    }

    @Test fun generationStaleIgnored() {
        assertTrue(SeekScrubLogic.isCurrent(5, 5))
        assertFalse(SeekScrubLogic.isCurrent(4, 5))
    }

    @Test fun extrapolationFollowsSessionContract() {
        // v4.2.45: sparse-updating players (YT Music/Poweramp)
        // rely on position + elapsed x speed; the old 2s cap
        // froze then jumped. 60s-old sample at 10s in a 100s
        // track is at 70s. (Stamp must be > 0: 0 is bogus.)
        assertEquals(70_000L, SeekScrubLogic.extrapolatedPositionMs(
            10_000L, 1L, 60_001L, 1f, 100_000L, playing = true))
        // Speed coerced to 4, result clamped to duration.
        assertEquals(100_000L, SeekScrubLogic.extrapolatedPositionMs(
            10_000L, 1L, 60_001L, 9f, 100_000L, playing = true))
        assertEquals(10_000L, SeekScrubLogic.extrapolatedPositionMs(
            10_000L, 1L, 60_001L, 1f, 100_000L, playing = false))
    }

    @Test fun dedupeVisibleNotCurrent() {
        // Expanded stack contains media (not current): bucket moves.
        assertEquals("12", SeekScrubLogic.positionBucket(
            12_500L, expanded = true, stackContainsMedia = true,
            scrubbingOrPending = false))
        assertEquals("0", SeekScrubLogic.positionBucket(
            12_500L, expanded = false, stackContainsMedia = true,
            scrubbingOrPending = false))
        assertFalse(SeekScrubLogic.dedupeMaySkip(
            scrubbingOrPending = true, keyUnchanged = true))
        assertTrue(SeekScrubLogic.dedupeMaySkip(
            scrubbingOrPending = false, keyUnchanged = true))
    }

    @Test fun absoluteDragVsNearThumbRelative() {
        // Finger far from thumb: absolute x fraction.
        val far = SeekScrubLogic.dragFraction(
            downFraction = 0.1f, downXPx = 300f, currentXPx = 300f,
            widthPx = 340f, thumbRadiusPx = 5f, absolute = true,
            nearThumbPx = 100f)
        assertTrue(far > 0.85f)
        // Grab near thumb: relative, no teleport.
        val near = SeekScrubLogic.dragFraction(
            downFraction = 0.5f, downXPx = 170f, currentXPx = 180f,
            widthPx = 340f, thumbRadiusPx = 5f, absolute = true,
            nearThumbPx = 100f)
        assertTrue(near in 0.52f..0.54f)
    }

    @Test fun monotonicFractionHolds() {
        assertEquals(null, SeekScrubLogic.monotonicFraction(
            0.8f, 0.1f, null, trackChanged = false))
        assertEquals(0.1f, SeekScrubLogic.monotonicFraction(
            0.8f, 0.1f, null, trackChanged = true))
        val held = SeekScrubLogic.monotonicFraction(
            0.8f, 0.1f, 0.8f, trackChanged = false)
        assertTrue(held != null && held >= 0.8f)
    }

    // ---- A11y circuit breaker ----
    @Test fun a11yBreakerTripsOnSecondFastUnbind() {
        var h = A11yBindLogic.record(emptyList(), 2200L, 1000L)
        assertFalse(A11yBindLogic.tripped(h, 1000L))
        assertTrue(A11yBindLogic.mayRestart(h, 1000L))
        h = A11yBindLogic.record(h, 2100L, 5000L)
        assertTrue(A11yBindLogic.tripped(h, 5000L))
        assertFalse(A11yBindLogic.mayRestart(h, 5000L))
        // Guidance throttled.
        assertTrue(A11yBindLogic.guidanceDue(h, 5000L, 0L))
        assertFalse(A11yBindLogic.guidanceDue(h, 6000L, 5000L))
        // Healthy bind clears.
        assertEquals(emptyList<Long>(),
            A11yBindLogic.record(h, 60_000L, 9000L))
        // Old fast unbinds expire from window.
        assertFalse(A11yBindLogic.tripped(
            listOf(0L, 1000L), 700_000L))
        assertEquals(h, A11yBindLogic.decode(
            A11yBindLogic.encode(h)))
        assertEquals(7, A11yBindLogic.repairSteps.size)
        assertTrue(A11yBindLogic.repairSteps.last()
            .contains("30s"))
    }

    // ---- Countdown ----
    private fun ms(year: Int, month: Int, day: Int): Long {
        val c = Calendar.getInstance()
        c.set(year, month - 1, day, 12, 0, 0)
        c.set(Calendar.MILLISECOND, 0)
        return c.timeInMillis
    }

    @Test fun countdownUnnamedShowsDate() {
        val now = ms(2026, 12, 19)
        val target = ms(2026, 12, 25)
        assertEquals("Countdown · 25 Dec",
            CountdownLogic.displayTitle("", target, now))
        assertEquals("Countdown · 25 Dec",
            CountdownLogic.displayTitle("Countdown", target, now))
        assertEquals("25 Dec",
            CountdownLogic.pillLabel("", target, now))
        assertEquals("Exam",
            CountdownLogic.displayTitle("Exam", target, now))
        assertEquals("6 days",
            CountdownLogic.pillLabel("Exam", target, now))
    }

    @Test fun otpFalsePositivesRejected() {
        // Terabox / file-share codes are not OTPs.
        assertNull(OtpLogic.parse("",
            "Terabox: your code is 482913 to open the shared file"))
        assertNull(OtpLogic.parse("",
            "Share code: 482913 for the file download"))
        assertNull(OtpLogic.parse("",
            "Your extraction code is 4829, valid for the file"))
        assertNull(OtpLogic.parse("",
            "Tracking code is 482913 for your order"))
        assertNull(OtpLogic.parse("",
            "Use code 482913 for 20% off, coupon inside"))
        assertNull(OtpLogic.parse("",
            "Your code is 482913")) // weak, no auth context
        assertNull(OtpLogic.parse("",
            "OTP ID: 482913. Reference no 991122"))
        assertNull(OtpLogic.parse("",
            "Your OTP amount Rs 482913 debited"))
        // Real OTPs still pass.
        assertEquals("482913", OtpLogic.parse("",
            "Your OTP is 482913. Do not share it.")?.code)
        assertEquals("482913", OtpLogic.parse("",
            "482913 is your verification code, valid for 10 mins")
            ?.code)
        assertEquals("4829", OtpLogic.parse("",
            "Use code 4829 to log in")?.code)
        assertEquals("482913", OtpLogic.parse("",
            "OTP ID: 111111. Your OTP is 482913")?.code)
    }

    @Test fun otpFallbackHoldLogic() {
        assertEquals(2000L, OtpHoldLogic.holdMs(
            smsRouteOn = true, shizukuReady = false))
        assertEquals(2000L, OtpHoldLogic.holdMs(
            smsRouteOn = false, shizukuReady = true))
        assertEquals(1500L, OtpHoldLogic.holdMs(
            smsRouteOn = false, shizukuReady = false))
        assertEquals(OtpHoldLogic.Decision.HOLD,
            OtpHoldLogic.decision(false, 1000L, 2000L))
        assertEquals(OtpHoldLogic.Decision.PUBLISH_FALLBACK,
            OtpHoldLogic.decision(false, 2000L, 2000L))
        assertEquals(OtpHoldLogic.Decision.REAL_FIRST,
            OtpHoldLogic.decision(true, 100L, 2000L))
    }

    @Test fun toolboxCloseConfirmLogic() {
        assertEquals(ToolboxCloseLogic.Kind.CLOSE_DIRECT,
            ToolboxCloseLogic.decide(false, unsaved = false))
        assertEquals(ToolboxCloseLogic.Kind.SAVE_DISCARD,
            ToolboxCloseLogic.decide(false, unsaved = true))
        // Popup outside tap = stay, never closes.
        assertEquals(ToolboxCloseLogic.Kind.STAY,
            ToolboxCloseLogic.decide(true, unsaved = false))
        assertEquals(ToolboxCloseLogic.Kind.STAY,
            ToolboxCloseLogic.decide(true, unsaved = true))
        assertEquals("Save drawing?",
            ToolboxCloseLogic.title(false, "Save drawing?"))
        assertEquals("Save drawing?",
            ToolboxCloseLogic.title(true, "Save drawing?"))
    }

    @Test fun drawUnsavedCloseNeedsConfirm() {
        assertTrue(DrawCloseLogic.needsConfirm(1, saved = false))
        assertFalse(DrawCloseLogic.needsConfirm(0, saved = false))
        assertFalse(DrawCloseLogic.needsConfirm(3, saved = true))
    }

    @Test fun countdownPickSelectedAndDismiss() {
        val now = ms(2026, 12, 19)
        val a = "A" to ms(2026, 12, 25)
        val b = "B" to ms(2027, 1, 10)
        assertEquals(a, CountdownLogic.pick(listOf(b, a), 0L, now))
        assertEquals(b, CountdownLogic.pick(
            listOf(a, b), b.second, now))
        // Selected deleted/past falls back to next.
        assertEquals(a, CountdownLogic.pick(
            listOf(a), b.second, now))
        assertFalse(CountdownLogic.shouldShow(
            enabled = true, dismissed = true, item = a))
        assertTrue(CountdownLogic.shouldShow(
            enabled = true, dismissed = false, item = a))
        assertFalse(CountdownLogic.shouldShow(
            enabled = false, dismissed = false, item = a))
    }
}

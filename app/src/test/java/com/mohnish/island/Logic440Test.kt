package com.mohnish.island

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** v4.2.28: OTP dedupe upgrade/re-show, cross-app redacted
 *  suppression, dumpsys MessagingStyle fields. Synthetic only. */
class Logic440Test {

    @Test fun duplicateSwallowedOnlyWhileRealCardShowing() {
        // Real card up: twin swallowed.
        assertTrue(
            OtpDedupeLogic.shouldSwallowDuplicate(
                duplicate = true, realCardShowing = true
            )
        )
        // Fallback showing (no real card): must upgrade.
        assertFalse(
            OtpDedupeLogic.shouldSwallowDuplicate(
                duplicate = true, realCardShowing = false
            )
        )
        // Card copied/dismissed: new arrival re-shows.
        assertFalse(
            OtpDedupeLogic.shouldSwallowDuplicate(
                duplicate = false, realCardShowing = false
            )
        )
    }

    @Test fun redactedTwinSuppressedAfterRealHandled() {
        val now = 1_000_000L
        // Truecaller twin 30s after real handled: suppressed
        // even though the real card is already gone.
        assertTrue(
            OtpDedupeLogic.shouldSuppressRedacted(
                "com.truecaller", smsRouteOn = true,
                lastRealAtMs = now - 30_000L, nowMs = now
            )
        )
        // Primary SMS app, SMS route ON: fallback suppressed,
        // SMS real card is the presentation.
        assertTrue(
            OtpDedupeLogic.shouldSuppressRedacted(
                "com.android.mms", smsRouteOn = true,
                lastRealAtMs = now - 30_000L, nowMs = now
            )
        )
        // Primary SMS app, SMS route OFF: fallback is the only
        // signal — never suppress it.
        assertFalse(
            OtpDedupeLogic.shouldSuppressRedacted(
                "com.android.mms", smsRouteOn = false,
                lastRealAtMs = now - 30_000L, nowMs = now
            )
        )
        // Outside window / no real handled: show fallback.
        assertFalse(
            OtpDedupeLogic.shouldSuppressRedacted(
                "com.truecaller", smsRouteOn = true,
                lastRealAtMs = now - 400_000L, nowMs = now
            )
        )
        assertFalse(
            OtpDedupeLogic.shouldSuppressRedacted(
                "com.truecaller", smsRouteOn = true,
                lastRealAtMs = 0L, nowMs = now
            )
        )
    }

    @Test fun dumpsysMessagingStyleBodyParsed() {
        val dump = """
            NotificationRecord(0x1: pkg=com.example.sms user=UserHandle{0} id=7)
              android.title=String (Example)
              android.messages=String (Your OTP is 482913. Do not share.)
        """.trimIndent()
        val otp = DumpsysOtpLogic.findOtp(dump, "com.example.sms")
        assertEquals("482913", otp?.code)
    }

    @Test fun mapsPipShapesAreCandidates() {
        // Segments-only progress, RAW, non-ongoing, no exit.
        assertEquals(
            NavParseLogic.Candidate.STRONG,
            NavParseLogic.candidate(
                "com.google.android.apps.maps", "", false,
                NavParseLogic.Quality.RAW, hasExitAction = false,
                hasLargeIcon = false, hasSegments = true
            )
        )
        // Promoted, blank everything else.
        assertEquals(
            NavParseLogic.Candidate.STRONG,
            NavParseLogic.candidate(
                "com.google.android.apps.maps", "", false,
                NavParseLogic.Quality.RAW, hasExitAction = false,
                hasLargeIcon = false, promoted = true
            )
        )
        // Promo: no signals at all stays NONE.
        assertEquals(
            NavParseLogic.Candidate.NONE,
            NavParseLogic.candidate(
                "com.google.android.apps.maps", "", false,
                NavParseLogic.Quality.RAW, hasExitAction = false,
                hasLargeIcon = false
            )
        )
        // Distance with prefix / long unit.
        assertTrue(NavParseLogic.hasDistance("in 140 metres"))
        assertTrue(NavParseLogic.hasDistance("140 m"))
    }
}

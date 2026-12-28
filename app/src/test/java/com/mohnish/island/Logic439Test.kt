package com.mohnish.island

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** v4.2.27: redacted OTP, dumpsys parser, dedupe, nav PiP,
 *  bind-death limiter. Synthetic fixtures only. */
class Logic439Test {

    // ---- OtpLogic robustness ----

    @Test fun otpIdConfusionBothOrders() {
        assertEquals(
            "482913",
            OtpLogic.parse(
                "",
                "OTP ID: 123456. Your OTP is 482913. Do not share."
            )?.code
        )
        assertEquals(
            "482913",
            OtpLogic.parse(
                "",
                "Your OTP is 482913. OTP ID: 123456"
            )?.code
        )
        assertEquals(
            "482913",
            OtpLogic.parse(
                "",
                "Reference number is 998877. Verification code: 482913"
            )?.code
        )
        assertEquals(
            "482913",
            OtpLogic.parse(
                "",
                "Request ID 112233, use code 482913 to log in"
            )?.code
        )
        // Only an ID, no real code: nothing.
        assertNull(OtpLogic.parse("", "OTP ID: 123456 generated"))
    }

    @Test fun emailStyleOtp() {
        // Gmail/mail packages run the same parser (no pkg filter).
        assertEquals(
            "731905",
            OtpLogic.parse(
                "Example Accounts",
                "Your verification code is 731905",
                "731905 is your verification code. It expires soon."
            )?.code
        )
        assertEquals(
            "482913",
            OtpLogic.parse(
                "Security alert",
                "G-482913 is your Google verification code"
            )?.code
        )
    }

    @Test fun hindiOtp() {
        assertEquals(
            "482913",
            OtpLogic.parse("", "आपका OTP 482913 है। किसी से साझा न करें।")
                ?.code
        )
        assertEquals(
            "482913",
            OtpLogic.parse("", "आपका कोड 482913 है")?.code
        )
        assertEquals(
            "482913",
            OtpLogic.parse("", "सत्यापन कोड: 482913")?.code
        )
    }

    @Test fun digitCountStructureOnly() {
        assertEquals(6, OtpLogic.digitCount("OTP 482913"))
        assertEquals(0, OtpLogic.digitCount("no digits"))
        assertEquals(10, OtpLogic.digitCount("call 1800123456"))
    }

    // ---- Redaction ----

    @Test fun redactionPlaceholderDetection() {
        assertTrue(
            RedactionLogic.isRedacted(
                "Sender", "Sensitive notification content hidden"
            )
        )
        assertTrue(
            RedactionLogic.isRedacted(
                "", "sensitive content hidden"
            )
        )
        assertTrue(
            RedactionLogic.isRedacted(
                "SENSITIVE NOTIFICATION CONTENT HIDDEN", ""
            )
        )
        assertFalse(
            RedactionLogic.isRedacted("Sender", "482913 is your OTP")
        )
        assertFalse(RedactionLogic.isRedacted("Chat", "see you at 5"))
    }

    @Test fun redactionSanitizeNeverShowsPlaceholder() {
        assertEquals(
            "",
            RedactionLogic.sanitize(
                "Sensitive notification content hidden"
            )
        )
        assertEquals(
            "Sender",
            RedactionLogic.sanitize(
                "Sender · Sensitive notification content hidden"
            )
        )
    }

    // ---- Dumpsys parser (synthetic) ----

    private val syntheticDump = """
        Notification List:
          NotificationRecord(0x1: pkg=com.example.other user=UserHandle{0} id=7 tag=null importance=3)
            extras={
              android.title=String (Other)
              android.text=String (Your OTP is 111111)
            }
          NotificationRecord(0x2: pkg=com.android.mms user=UserHandle{0} id=9 tag=null importance=3)
            postTime=1734500000000
            extras={
              android.title=String (VM-EXAMPLE)
              android.text=String (482913 is your OTP. Do not share.)
              android.bigText=String (482913 is your OTP. Do not share.)
            }
    """.trimIndent()

    @Test fun dumpsysParserOnlyMatchingPackage() {
        assertEquals(
            "482913",
            DumpsysOtpLogic.findOtp(syntheticDump, "com.android.mms")
                ?.code
        )
        assertEquals(
            "111111",
            DumpsysOtpLogic.findOtp(syntheticDump, "com.example.other")
                ?.code
        )
        assertNull(
            DumpsysOtpLogic.findOtp(syntheticDump, "com.absent.app")
        )
        // Prefix package must not match a longer package name.
        assertNull(DumpsysOtpLogic.findOtp(syntheticDump, "com.android"))
    }

    @Test fun dumpsysParserBareFormAndRedactedSkip() {
        val dump = """
            NotificationRecord(0x3: pkg=com.truecaller id=1)
              extras={android.title=Example, android.text=Your verification code is 731905, android.bigText=}
            NotificationRecord(0x4: pkg=com.truecaller id=2)
              extras={
                android.title=String (Example)
                android.text=String (Sensitive notification content hidden)
              }
        """.trimIndent()
        assertEquals(
            "731905",
            DumpsysOtpLogic.findOtp(dump, "com.truecaller")?.code
        )
    }

    // ---- Dedupe ----

    @Test fun otpDedupeSameCodeWindow() {
        val hash = OtpDedupeLogic.hashOf("482913")
        assertTrue(
            OtpDedupeLogic.isDuplicate(hash, 1_000L, "482913", 61_000L)
        )
        assertFalse(
            OtpDedupeLogic.isDuplicate(hash, 1_000L, "731905", 61_000L)
        )
        assertFalse(
            OtpDedupeLogic.isDuplicate(
                hash, 1_000L, "482913",
                1_000L + OtpDedupeLogic.WINDOW_MS + 1
            )
        )
        assertFalse(
            OtpDedupeLogic.isDuplicate(null, 0L, "482913", 1_000L)
        )
    }

    // ---- Nav PiP / ProgressStyle ----

    @Test fun navCandidateNonOngoingMapsLiveSignals() {
        // PiP form: not ongoing, category empty, sct distance +
        // progress + exit action => STRONG.
        assertEquals(
            NavParseLogic.Candidate.STRONG,
            NavParseLogic.candidate(
                "com.google.android.apps.maps", "", false,
                NavParseLogic.Quality.WEAK,
                hasExitAction = true, hasLargeIcon = true,
                channelId = "1_foreground_1",
                hasSctDistance = true, hasProgress = true,
                progressStyle = true
            )
        )
        // Maps promo: no live signals => NONE.
        assertEquals(
            NavParseLogic.Candidate.NONE,
            NavParseLogic.candidate(
                "com.google.android.apps.maps", "", false,
                NavParseLogic.Quality.WEAK,
                hasExitAction = false, hasLargeIcon = false
            )
        )
        // Classic ongoing nav unchanged.
        assertEquals(
            NavParseLogic.Candidate.STRONG,
            NavParseLogic.candidate(
                "com.google.android.apps.maps", "navigation", true,
                NavParseLogic.Quality.STRONG,
                hasExitAction = true, hasLargeIcon = true
            )
        )
    }

    @Test fun navParseSctOnlyProgressStyle() {
        val state = NavParseLogic.parse(
            "", "", "", "", "",
            shortCriticalText = "140 m",
            progress = 900, progressMax = 1000, isMaps = true
        )
        assertEquals("140 m", state.distanceToTurnText)
        assertEquals(140.0, state.distanceToTurnM!!, 0.001)
        assertEquals(NavParseLogic.Quality.WEAK, state.quality)
        assertEquals("sct", state.distanceField)
        assertTrue(NavParseLogic.hasDistance("140 m"))
        assertFalse(NavParseLogic.hasDistance("Turn left"))
    }

    @Test fun navParseTitleManeuverSctDistance() {
        val state = NavParseLogic.parse(
            "Turn left", "", "", "", "",
            shortCriticalText = "140 m",
            progress = 900, progressMax = 1000, isMaps = true
        )
        assertEquals(NavParseLogic.Maneuver.LEFT, state.maneuver)
        assertEquals("140 m", state.distanceToTurnText)
        assertEquals(NavParseLogic.Quality.STRONG, state.quality)
    }

    // ---- Bind-death limiter ----

    @Test fun bindDeathLimiterOpensDespiteRetrySuccess() {
        val limiter = BindDeathLimiter()
        assertFalse(limiter.recordDeath(0L))
        assertFalse(limiter.recordDeath(5_000L))
        assertTrue(limiter.recordDeath(10_000L))
        assertTrue(limiter.isOpen(11_000L))
        assertTrue(limiter.remainingMs(11_000L) > 0L)
        assertFalse(limiter.isOpen(41_000L))
        assertEquals(3, limiter.totalDeaths)
    }

    @Test fun bindDeathLimiterWindowExpiry() {
        val limiter = BindDeathLimiter()
        limiter.recordDeath(0L)
        limiter.recordDeath(40_000L)
        assertFalse(limiter.recordDeath(45_000L))
        assertFalse(limiter.isOpen(46_000L))
    }

    // ---- Integrations / previews wiring (pure data) ----

    @Test fun otpPaymentIntegrationsPresent() {
        // v4.2.52 P0: OTP/payment live ONLY in Notifications
        // (single disclaimer gate). No Features switch may
        // bypass the payment disclaimer / default-OFF.
        val keys = Prefs.INTEGRATIONS.map { it.first }
        assertTrue("otp" !in keys)
        assertTrue("payment" !in keys)
        assertTrue("message_alerts" !in keys)
        // Canonical defaults: payment OFF, OTP on.
        assertEquals(false, Prefs.paymentEnabled)
        assertEquals(true, Prefs.otpEnabled)
    }
}

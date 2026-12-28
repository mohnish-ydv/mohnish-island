package com.mohnish.island

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** v4.2.52: pet companion, Aurora Comet, Screen Sense, UI. */
class V452Test {

    @Test fun petEvents_moodAndExpression() {
        assertEquals(PetMood.CHARGING,
            PetEventLogic.moodFor(PetEvent.CHARGING))
        assertEquals(PetMood.MUSIC,
            PetEventLogic.moodFor(PetEvent.MUSIC))
        assertEquals(PetMood.LOW_BATTERY,
            PetEventLogic.moodFor(PetEvent.LOW_BATTERY))
        assertEquals(PetMood.SLEEPING,
            PetEventLogic.moodFor(PetEvent.NIGHT))
        assertEquals(PetExpression.SURPRISED,
            PetEventLogic.expressionFor(PetEvent.NOTIFICATION))
        assertEquals(PetExpression.HEART,
            PetEventLogic.expressionFor(PetEvent.DOWNLOAD_DONE))
        assertEquals(PetExpression.WINK,
            PetEventLogic.expressionFor(PetEvent.CALL_END))
        assertEquals(PetEvent.MORNING, PetEventLogic.dayEvent(6))
        assertEquals(PetEvent.NIGHT, PetEventLogic.dayEvent(23))
        assertEquals(PetEvent.IDLE, PetEventLogic.dayEvent(14))
    }

    @Test fun pet_lowestPriorityAndDefaults() {
        assertTrue(PetEventLogic.shouldYield(true))
        assertFalse(PetEventLogic.shouldYield(false))
        assertFalse(PetEventLogic.SOUND_DEFAULT)
        assertFalse(PetEventLogic.HAPTICS_DEFAULT) // v4.2.53 default OFF
        assertEquals(6, PetEventLogic.particleCap(false))
        assertEquals(12, PetEventLogic.particleCap(true))
        assertFalse(PetEventLogic.lowBatterySoundAllowed(0, 1000))
        assertTrue(PetEventLogic.lowBatterySoundAllowed(
            0, 3_600_000L))
        // Guest corner never on payment/OTP/call cards.
        assertNull(PetEventLogic.eventForCard(CardType.PAYMENT, 100))
        assertNull(PetEventLogic.eventForCard(CardType.OTP, 100))
        assertEquals(PetEvent.FULL,
            PetEventLogic.eventForCard(CardType.CHARGING, 100))
        assertEquals(PetEvent.DOWNLOAD_DONE,
            PetEventLogic.eventForCard(CardType.PROGRESS, 100))
    }

    @Test fun cinema_debounceBoltSweepSparks() {
        assertFalse(ChargingCinemaLogic.plugAccepted(1000, 1200))
        assertTrue(ChargingCinemaLogic.plugAccepted(1000, 1500))
        assertEquals(0f, ChargingCinemaLogic.boltProgress(0f), 0.001f)
        assertEquals(1f, ChargingCinemaLogic.boltProgress(0.35f), 0.001f)
        // Sweep lands on the real percent, never beyond.
        assertEquals(0.61f,
            ChargingCinemaLogic.sweepFraction(1f, 61), 0.001f)
        assertEquals(0f,
            ChargingCinemaLogic.sweepFraction(0f, 61), 0.001f)
        assertTrue(ChargingCinemaLogic.sweepFraction(0.6f, 61) < 0.61f)
        assertEquals(6, ChargingCinemaLogic.sparkCount(false, 0.5f))
        assertEquals(12, ChargingCinemaLogic.sparkCount(true, 0.5f))
        assertEquals(0, ChargingCinemaLogic.sparkCount(true, 1f))
    }

    @Test fun cinema_etaNoWattsNoDecimal() {
        assertEquals("Fully charged",
            ChargingCinemaLogic.etaText(60_000, 100))
        assertEquals("~25 min to full",
            ChargingCinemaLogic.etaText(25 * 60_000L, 61))
        assertEquals("~1 h 5 min to full",
            ChargingCinemaLogic.etaText(65 * 60_000L, 40))
        // Unstable ETA falls back to a tier word.
        assertEquals("Fast charging",
            ChargingCinemaLogic.etaText(null, 40))
        assertEquals("Charging",
            ChargingCinemaLogic.etaText(-1, 10))
        assertFalse(ChargingCinemaLogic.etaText(25 * 60_000L, 61)
            .contains("W"))
        // Smoothing never jumps straight to the new value.
        val smoothed = ChargingCinemaLogic.smoothEta(
            60 * 60_000L, 30 * 60_000L)!!
        assertTrue(smoothed in 30 * 60_000L..60 * 60_000L)
        assertEquals(60 * 60_000L,
            ChargingCinemaLogic.smoothEta(60 * 60_000L, null))
    }

    @Test fun cinema_bandCrossfade() {
        assertEquals(IdleLogic.COLOR_LOW_ARGB,
            ChargingCinemaLogic.bandColorArgb(10))
        assertEquals(IdleLogic.COLOR_MID_ARGB,
            ChargingCinemaLogic.bandColorArgb(35))
        assertEquals(IdleLogic.COLOR_HIGH_ARGB,
            ChargingCinemaLogic.bandColorArgb(80))
        val (from, to) = ChargingCinemaLogic.crossfadeBand(20)
        assertEquals(IdleLogic.COLOR_LOW_ARGB, from)
        assertEquals(IdleLogic.COLOR_MID_ARGB, to)
        assertEquals(0.5f, ChargingCinemaLogic.crossfadeT(20), 0.001f)
    }

    @Test fun cinema_lockWakePolicy() {
        assertFalse(ChargingCinemaLogic.lockWakeAllowed(
            enabled = false, locked = true, charging = true,
            callActive = false, screenOn = true))
        assertTrue(ChargingCinemaLogic.lockWakeAllowed(
            enabled = true, locked = true, charging = true,
            callActive = false, screenOn = true))
        assertFalse(ChargingCinemaLogic.lockWakeAllowed(
            enabled = true, locked = true, charging = true,
            callActive = true, screenOn = true))
        assertTrue(ChargingCinemaLogic.lockShouldFinish(
            unlocked = true, callActive = false,
            screenOff = false, elapsedMs = 0))
        assertTrue(ChargingCinemaLogic.lockShouldFinish(
            unlocked = false, callActive = false,
            screenOff = false, elapsedMs = 2_500))
        assertFalse(ChargingCinemaLogic.lockShouldFinish(
            unlocked = false, callActive = false,
            screenOff = false, elapsedMs = 1_000))
        assertEquals(0 to 0, ChargingCinemaLogic.pixelShift(0))
        assertEquals(2 to 2, ChargingCinemaLogic.pixelShift(1600))
    }

    @Test fun sense_segmentMatchNoSubstringFalsePositives() {
        assertTrue(ScreenSenseLogic.isSensitivePkg(
            "com.paytm.paytm"))
        assertTrue(ScreenSenseLogic.isSensitivePkg(
            "com.example.bank"))
        assertFalse(ScreenSenseLogic.isSensitivePkg(
            "com.example.credentials"))
        assertFalse(ScreenSenseLogic.isSensitivePkg(
            "com.groupin.app"))
        assertTrue(ScreenSenseLogic.isSensitivePkg("in.fi.money"))
        assertTrue(ScreenSenseLogic.isVideoPkg(
            "com.google.android.youtube"))
        assertFalse(ScreenSenseLogic.isVideoPkg(
            "com.example.notyoutubeclone"))
        assertTrue(ScreenSenseLogic.isCalculator(
            "com.example.calculator"))
        assertFalse(ScreenSenseLogic.isCalculator(
            "com.example.mycalculatornotes"))
    }

    @Test fun sense_hierarchyOtpInBankDoesNotAbstain() {
        val r = ScreenSenseLogic.classify(SenseSnapshot(
            packageName = "com.example.bank",
            nodeCount = 60,
            otpFieldAnchor = true, imeVisible = true
        ))
        assertEquals(SenseContext.OTP_ENTRY, r.context)
        // Password in a bank app: sensitive, not abstain.
        val p = ScreenSenseLogic.classify(SenseSnapshot(
            packageName = "com.example.bank",
            nodeCount = 60, passwordField = true
        ))
        assertEquals(SenseContext.SENSITIVE, p.context)
        // Blank bank screen: S3 veto even in PiP.
        val blank = ScreenSenseLogic.classify(SenseSnapshot(
            packageName = "com.example.bank",
            nodeCount = 1, pipActive = true
        ))
        assertEquals(SenseTrust.S3, blank.trust)
        // Calculator veto: no dim, no peek.
        val calc = ScreenSenseLogic.classify(SenseSnapshot(
            packageName = "com.google.android.calculator",
            nodeCount = 60, otpFieldAnchor = true,
            imeVisible = true
        ))
        assertEquals(SenseContext.CALCULATOR, calc.context)
        assertFalse(ScreenSenseLogic.effects(calc).peekOtp)
    }

    @Test fun sense_decayToGenericAndFirstPeekLabelled() {
        val state = ScreenSenseState()
        val video = SenseResult(
            SenseContext.VIDEO, SenseTrust.S1, 98, 98)
        state.onResult(video, 0)
        val applied = state.onResult(video, 1000)
        assertEquals(SenseContext.VIDEO, applied.result.context)
        val generic = SenseResult(
            SenseContext.GENERIC, SenseTrust.S2, 0, 0)
        // Brief generic: hysteresis keeps video.
        assertEquals(SenseContext.VIDEO,
            state.onResult(generic, 1500).result.context)
        // Sustained generic: decays to normal.
        assertEquals(SenseContext.GENERIC,
            state.onResult(generic, 6000).result.context)

        val otpState = ScreenSenseState()
        val otp = SenseResult(
            SenseContext.OTP_ENTRY, SenseTrust.S1, 92, 92)
        otpState.onResult(otp, 0)
        val first = otpState.onResult(otp, 1000)
        assertTrue(first.effects.peekOtp)
        assertEquals("Code screen", first.effects.peekLabel)
    }

    @Test fun sense_copySimpleEnglish() {
        assertEquals("Normal screen. Nothing happens. That is fine.",
            SenseCopy.status(SenseContext.GENERIC))
        assertTrue(SenseCopy.explain(SenseContext.OTP_ENTRY)
            .contains("Nothing is read"))
    }

    @Test fun ui_homeStatusTruth() {
        assertEquals("Island is off",
            HomeStatusLogic.status(false, 0, false).title)
        assertEquals("Needs attention",
            HomeStatusLogic.status(true, 1, false).title)
        assertEquals("1 permission missing",
            HomeStatusLogic.status(true, 1, false).subtitle)
        assertEquals("Island is on",
            HomeStatusLogic.status(true, 0, false).title)
        assertEquals("Needs attention",
            HomeStatusLogic.status(true, 0, true).title)
    }

    @Test fun ui_cardOrderDistinct() {
        assertEquals(
            listOf("media", "charging", "clock"),
            CardOrderLogic.merged(
                listOf("media", "media", "charging", "junk"),
                listOf("media", "charging", "clock")
            )
        )
    }

    @Test fun ui_onboardingThreeSteps() {
        assertEquals(3, OnboardingLogic.STEPS)
        assertEquals("1 of 3", OnboardingLogic.progressLabel(0))
        assertEquals("3 of 3", OnboardingLogic.progressLabel(2))
        assertTrue(OnboardingLogic.BODIES.all {
            it.split(" ").size <= 25
        })
    }

    @Test fun ui_paymentNotInFeaturesRows() {
        assertTrue(Prefs.INTEGRATIONS.none { it.first == "payment" })
        assertTrue(Prefs.INTEGRATIONS.none { it.first == "otp" })
        assertTrue(Prefs.INTEGRATIONS.none {
            it.first == "message_alerts"
        })
    }

    @Test fun toolbox_screenSenseTileRemoved() {
        assertTrue(ToolboxLogic.CATALOG.none {
            it.key == "screen_sense"
        })
        assertEquals(listOf("qr", "torch"),
            ToolboxLogic.parse("qr,screen_sense,torch"))
    }
}

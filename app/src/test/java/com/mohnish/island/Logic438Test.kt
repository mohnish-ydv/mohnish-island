package com.mohnish.island

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** v4.2.26 packed: OTP, payment, Live Updates, nav fix, presets. */
class OtpLogic438Test {
    @Test fun basicOtp() {
        assertEquals(
            "482913",
            OtpLogic.parse(
                "VM-HDFCBK",
                "482913 is your OTP for HDFC Bank. Do not share."
            )?.code
        )
    }

    @Test fun groupedAndKeywordAfter() {
        assertEquals(
            "482913",
            OtpLogic.parse("", "Your verification code is 482 913")
                ?.code
        )
        assertEquals(
            "482913",
            OtpLogic.parse("OTP", "482913")?.code
        )
        assertEquals(
            "48291357",
            OtpLogic.parse("", "OTP: 4829-1357 valid for 5 minutes")
                ?.code
        )
        assertEquals(
            "4829",
            OtpLogic.parse("", "Use code 4829 to log in")?.code
        )
    }

    @Test fun amountIsNotOtp() {
        // Amount near debit verb, real OTP later in the message.
        assertEquals(
            "771204",
            OtpLogic.parse(
                "VM-HDFCBK",
                "Rs 4999 debited. OTP for next txn is 771204"
            )?.code
        )
        // No keyword -> no glimpse, however code-like.
        assertNull(OtpLogic.parse("Bank", "Rs 4999 debited from a/c"))
        assertNull(OtpLogic.parse("Chat", "call me at 482913"))
    }

    @Test fun dateAndPhoneGuards() {
        assertNull(
            OtpLogic.parse("", "OTP valid till 12/2026, use the app")
        )
        assertNull(
            OtpLogic.parse("", "Your OTP helpline: call 1800123456")
        )
        // Year far from keyword loses to the real code.
        assertEquals(
            "552310",
            OtpLogic.parse(
                "", "OTP 552310. Offer valid through December 2026"
            )?.code
        )
    }

    @Test fun grouping() {
        assertEquals("48 29", OtpLogic.grouped("4829"))
        assertEquals("48 291", OtpLogic.grouped("48291"))
        assertEquals("482 913", OtpLogic.grouped("482913"))
        assertEquals("4829 1357", OtpLogic.grouped("48291357"))
    }

    @Test fun senderLabelNeverBody() {
        assertEquals(
            "HDFC Bank",
            OtpLogic.senderLabel("HDFC Bank", "Messages")
        )
        assertEquals(
            "Messages",
            OtpLogic.senderLabel("482913 is your OTP", "Messages")
        )
        assertEquals(
            "Messages", OtpLogic.senderLabel("OTP", "Messages")
        )
    }
}

class PaymentLogic438Test {
    private val gpay = "com.google.android.apps.nbu.paisa.user"

    @Test fun gpaySuccess() {
        val r = PaymentLogic.parse(
            gpay, "Payment successful",
            "₹499 paid to Chai Point"
        )
        assertNotNull(r)
        assertEquals("₹499", r!!.amountText)
        assertEquals("Chai Point", r.payee)
    }

    @Test fun exclusionsNeverCelebrate() {
        assertNull(PaymentLogic.parse(
            gpay, "Payment failed", "₹499 paid to Chai Point"
        ))
        assertNull(PaymentLogic.parse(
            gpay, "Money request", "₹499 request from Ravi"
        ))
        assertNull(PaymentLogic.parse(
            gpay, "Received", "₹499 received from Ravi"
        ))
        assertNull(PaymentLogic.parse(
            gpay, "OTP", "482913 is your OTP for ₹499 payment"
        ))
        assertNull(PaymentLogic.parse(
            gpay, "Cashback earned", "₹50 cashback earned"
        ))
    }

    @Test fun bothSignalsRequired() {
        // Verb alone, no amount/payee.
        assertNull(PaymentLogic.parse(gpay, "Paid", ""))
        // Amount alone.
        assertNull(PaymentLogic.parse(gpay, "₹499", "Chai Point"))
        // Verb + payee, amount unknown -> Paid pill.
        val r = PaymentLogic.parse(
            gpay, "Paid to Chai Point", "Payment successful"
        )
        assertNotNull(r)
        assertEquals("", r!!.amountText)
        // Bare "sent" needs amount AND payee.
        assertNull(PaymentLogic.parse(
            "com.whatsapp", "WhatsApp", "Sent ₹499"
        ))
    }

    @Test fun allowlistAndMessageStyle() {
        assertNull(PaymentLogic.parse(
            "com.example.chat", "Paid", "₹499 paid to Chai Point"
        ))
        // Chat message masquerading as WhatsApp Pay.
        assertNull(PaymentLogic.parse(
            "com.whatsapp", "Ravi", "I paid ₹499 to Chai Point",
            isMessageStyle = true
        ))
    }

    @Test fun bankSmsTier() {
        val r = PaymentLogic.parse(
            "com.google.android.apps.messaging", "VM-HDFCBK",
            "Rs.1,250.50 debited from a/c XX1234 to Chai Point"
        )
        assertNotNull(r)
        assertEquals("₹1,250.50", r!!.amountText)
        // v4.2.30 two-tier: strong debit pattern from any pkg
        // celebrates (chat masquerade still rejected via
        // isMessageStyle; raw-SMS sender rules in Logic442).
        assertNotNull(PaymentLogic.parse(
            "com.google.android.apps.messaging", "Ravi",
            "Rs 499 debited, paid to Chai Point"
        ))
        assertNull(PaymentLogic.parse(
            "com.google.android.apps.messaging", "Ravi",
            "Rs 499 debited, paid to Chai Point",
            isMessageStyle = true
        ))
    }

    @Test fun indianGroupingAndCountUp() {
        assertEquals("499", PaymentLogic.formatIndian(499.0))
        assertEquals("1,250.50", PaymentLogic.formatIndian(1250.5))
        assertEquals("1,00,000", PaymentLogic.formatIndian(100000.0))
        assertEquals(
            "12,34,567", PaymentLogic.formatIndian(1234567.0)
        )
        assertTrue(PaymentLogic.shouldCountUp(499.0))
        assertFalse(PaymentLogic.shouldCountUp(499.5))
        assertFalse(PaymentLogic.shouldCountUp(5000.0))
    }

    @Test fun amountSanity() {
        assertNull(PaymentLogic.parse(
            gpay, "Paid", "₹99999999 paid to Chai Point"
        ))
        assertNull(PaymentLogic.parse(
            gpay, "Paid", "₹0 paid to Chai Point"
        ))
    }
}

class LiveUpdate438Test {
    private fun input(
        pkg: String = "in.swiggy.android",
        category: String = "",
        ongoing: Boolean = true,
        template: String = "",
        promoted: Boolean = false,
        requestPromoted: Boolean = false,
        sct: String = "",
        title: String = "Order",
        text: String = "On the way",
        progress: Int = 0,
        progressMax: Int = 0,
        indeterminate: Boolean = false,
        segments: List<LiveUpdateLogic.Segment> = emptyList(),
        points: List<LiveUpdateLogic.Point> = emptyList()
    ) = LiveUpdateLogic.Input(
        pkg, category, ongoing, false, template, promoted,
        requestPromoted, sct, title, text, progress, progressMax,
        indeterminate, segments, points, true
    )

    @Test fun tierAProgressStyle() {
        val r = LiveUpdateLogic.classify(input(
            template = "android.app.Notification\$ProgressStyle",
            progress = 40, progressMax = 100,
            segments = listOf(
                LiveUpdateLogic.Segment(50, 0xFF00FF00.toInt()),
                LiveUpdateLogic.Segment(50, 0)
            ),
            sct = "12 min"
        ))
        assertNotNull(r)
        assertEquals(LiveUpdateLogic.Tier.PROGRESS_STYLE, r!!.tier)
        assertEquals(0.4f, r.fraction, 0.001f)
        assertEquals(0, r.stageIndex)
        assertEquals("12 min", r.shortCritical)
    }

    @Test fun tierBPromoted() {
        val r = LiveUpdateLogic.classify(input(
            promoted = true, sct = "3-2", text = "Live score"
        ))
        assertEquals(LiveUpdateLogic.Tier.PROMOTED, r!!.tier)
        assertEquals(-1f, r.fraction, 0.001f)
    }

    @Test fun tierCClassicJourney() {
        val r = LiveUpdateLogic.classify(input(
            progress = 3, progressMax = 5
        ))
        assertEquals(
            LiveUpdateLogic.Tier.CLASSIC_PROGRESS, r!!.tier
        )
        assertEquals(0.6f, r.fraction, 0.001f)
    }

    @Test fun tierDHeuristicNeedsMoreThanKeyword() {
        val r = LiveUpdateLogic.classify(input(
            text = "Out for delivery · arriving 7:30 pm"
        ))
        assertEquals(LiveUpdateLogic.Tier.HEURISTIC, r!!.tier)
        // Keyword alone from an unknown app: never.
        assertNull(LiveUpdateLogic.classify(input(
            pkg = "com.example.app", text = "On the way"
        )))
    }

    @Test fun guards() {
        // Download never becomes a stepper.
        assertNull(LiveUpdateLogic.classify(input(
            pkg = "com.android.chrome",
            title = "Downloading file.apk",
            text = "12 MB/s", progress = 40, progressMax = 100,
            template = "android.app.Notification\$ProgressStyle",
            segments = listOf(LiveUpdateLogic.Segment(100, 0))
        )))
        // VPN housekeeping.
        assertNull(LiveUpdateLogic.classify(input(
            pkg = "com.example.vpn", title = "VPN connected",
            text = "Running in the background",
            indeterminate = true
        )))
        // Not ongoing / nav / media never.
        assertNull(LiveUpdateLogic.classify(input(
            ongoing = false, promoted = true, sct = "x"
        )))
        assertNull(LiveUpdateLogic.classify(input(
            category = "navigation", promoted = true, sct = "100 m"
        )))
        assertNull(LiveUpdateLogic.classify(input(
            category = "transport", promoted = true, sct = "x"
        )))
    }

    @Test fun segmentSanityAndCodec() {
        assertTrue(LiveUpdateLogic.sanitizeSegments(
            List(13) { LiveUpdateLogic.Segment(1, 0) }
        ).isEmpty())
        assertTrue(LiveUpdateLogic.sanitizeSegments(
            listOf(LiveUpdateLogic.Segment(0, 0))
        ).isEmpty())
        val segs = listOf(
            LiveUpdateLogic.Segment(50, -16711936),
            LiveUpdateLogic.Segment(50, 0)
        )
        assertEquals(
            segs,
            LiveUpdateLogic.decodeSegments(
                LiveUpdateLogic.encodeSegments(segs)
            )
        )
    }
}

class Nav438Test {
    // Report §1.4 cases.
    @Test fun case1MapsLiveUpdate() {
        val s = NavParseLogic.parse(
            "100 m · Turn left toward MG Road", "",
            "Arrive 7:53 pm", shortCriticalText = "100 m",
            progress = 4200, progressMax = 12500, isMaps = true
        )
        assertEquals("100 m", s.distanceToTurnText)
        assertEquals(NavParseLogic.Maneuver.LEFT, s.maneuver)
        assertEquals("7:53 pm", s.etaText)
        assertEquals("8.3 km", s.remainingDistanceText)
        assertEquals(NavParseLogic.Quality.STRONG, s.quality)
    }

    @Test fun case2BareTitle() {
        val s = NavParseLogic.parse(
            "Head north", "", "Arrive 19:59",
            progress = 0, progressMax = 12500, isMaps = true
        )
        assertEquals(NavParseLogic.Maneuver.STRAIGHT, s.maneuver)
        assertEquals("", s.distanceToTurnText)
        assertEquals("19:59", s.etaText)
    }

    @Test fun case3SctImperial() {
        val s = NavParseLogic.parse(
            "Turn right onto Station Road", "", "Arrive 6:42 pm",
            shortCriticalText = "350 ft",
            progress = 900, progressMax = 3000, isMaps = true
        )
        assertEquals("350 ft", s.distanceToTurnText)
        assertEquals(NavParseLogic.Maneuver.RIGHT, s.maneuver)
        assertEquals("1.3 mi", s.remainingDistanceText)
    }

    @Test fun case4Starting() {
        val s = NavParseLogic.parse(
            "Starting navigation…", "", "",
            progress = 0, progressMax = 0, isMaps = true
        )
        assertEquals(NavParseLogic.Phase.GUIDING, s.phase)
        assertNotNull(s.title)
    }

    @Test fun case5Roundabout() {
        val s = NavParseLogic.parse(
            "50 m · At the roundabout, take the 2nd exit", "",
            "Arrive 7:53 pm", shortCriticalText = "50 m"
        )
        assertEquals(NavParseLogic.Maneuver.ROUNDABOUT, s.maneuver)
        assertEquals(2, s.roundaboutExit)
    }

    @Test fun case6ReroutingCase7Arrived() {
        assertEquals(
            NavParseLogic.Phase.REROUTING,
            NavParseLogic.parse("Rerouting…", "", "Arrive 8:01 pm")
                .phase
        )
        val arrived = NavParseLogic.parse(
            "You have arrived", "", "",
            progress = 12500, progressMax = 12500, isMaps = true
        )
        assertEquals(NavParseLogic.Phase.ARRIVED, arrived.phase)
        assertEquals(
            NavParseLogic.Maneuver.DESTINATION, arrived.maneuver
        )
    }

    @Test fun case8OldFormUnchanged() {
        val s = NavParseLogic.parse(
            "350 m", "Head west", "2 min · 350 m · 15:53"
        )
        assertEquals("350 m", s.distanceToTurnText)
        assertEquals("2 min · 350 m · Arrive 15:53", s.subtitle)
    }

    @Test fun case9Waze() {
        val s = NavParseLogic.parse(
            "Turn left", "MG Road", "12 min · 4.9 km"
        )
        assertEquals(NavParseLogic.Maneuver.LEFT, s.maneuver)
    }

    @Test fun case10PromoNoneChannelStrong() {
        assertEquals(
            NavParseLogic.Candidate.NONE,
            NavParseLogic.candidate(
                "com.google.android.apps.maps", "promo", false,
                NavParseLogic.Quality.RAW, false, false,
                channelId = "promo_channel"
            )
        )
        // Maps foreground nav channel: STRONG even when RAW.
        assertEquals(
            NavParseLogic.Candidate.STRONG,
            NavParseLogic.candidate(
                "com.google.android.apps.maps", "", true,
                NavParseLogic.Quality.RAW, false, false,
                channelId = "1_foreground_1"
            )
        )
    }

    @Test fun case11KeepRight() {
        val s = NavParseLogic.parse(
            "1.2 km · Keep right toward NH-48", "",
            "Arrive 9:15 pm", shortCriticalText = "1.2 km",
            progress = 30000, progressMax = 84000, isMaps = true
        )
        assertEquals(NavParseLogic.Maneuver.KEEP_RIGHT, s.maneuver)
        assertEquals("54.0 km", s.remainingDistanceText)
    }

    @Test fun nearTurnResurrects() {
        val record = SuppressionRecord(
            key = "k", pkg = "com.google.android.apps.maps",
            typeKey = "navigation", fingerprint = "fp",
            mode = SwipeDismissLogic.DismissMode.HIDE,
            dismissedAtWallMs = 0, postTimeMs = 0,
            transient = false, kind = SuppressionKind.SESSION_HIDE,
            stateSig = "UNKNOWN|GUIDING|far"
        )
        assertEquals(
            "navNearTurn",
            SessionHideLogic.resurrectReason(
                record, "navigation", "UNKNOWN|GUIDING|near"
            )
        )
        assertNull(
            SessionHideLogic.resurrectReason(
                record, "navigation", "UNKNOWN|GUIDING|far"
            )
        )
        // Live update stage change resurrects.
        val liveRecord = record.copy(
            typeKey = "live_update", stateSig = "stage1|preparing"
        )
        assertEquals(
            "liveStage",
            SessionHideLogic.resurrectReason(
                liveRecord, "live_update", "stage3|on the way"
            )
        )
    }
}

class AnimPreset438Test {
    @Test fun smoothIsVerbatim() {
        val s = AnimPresetLogic.specs(AnimPresetLogic.Preset.SMOOTH)
        assertEquals(0.88f, s.expand.damping, 0.001f)
        assertEquals(300f, s.expand.stiffness, 0.001f)
        assertEquals(0.92f, s.collapse.damping, 0.001f)
        assertEquals(420f, s.collapse.stiffness, 0.001f)
        assertEquals(1.00f, s.pillWidth.damping, 0.001f)
        assertEquals(380f, s.pillWidth.stiffness, 0.001f)
        assertEquals(0.90f, s.stackHeight.damping, 0.001f)
        assertEquals(0.86f, s.cardEnter.damping, 0.001f)
        assertEquals(0.92f, s.cardExit.damping, 0.001f)
        assertEquals(0.92f, s.cardSwipe.damping, 0.001f)
        assertEquals(0.55f, s.longPressPop.damping, 0.001f)
        assertEquals(0.80f, s.chevron.damping, 0.001f)
        assertEquals(20f, s.dragOmega, 0.001f)
        assertEquals(1.0f, s.tweenScale, 0.001f)
    }

    @Test fun safetyRails() {
        AnimPresetLogic.Preset.entries.forEach { preset ->
            val s = AnimPresetLogic.specs(preset)
            assertTrue(s.cardExit.damping >= 0.90f)
        }
        val bouncy = AnimPresetLogic.specs(
            AnimPresetLogic.Preset.BOUNCY
        )
        assertTrue(bouncy.expand.damping >= 0.75f)
        assertEquals(
            AnimPresetLogic.Preset.SMOOTH,
            AnimPresetLogic.fromName("nonsense")
        )
        assertEquals(
            AnimPresetLogic.Preset.SMOOTH,
            AnimPresetLogic.fromName(null)
        )
    }

    @Test fun planScalingSmoothIdentical() {
        val smooth = PillTransitionLogic.plan(
            "a", "b", expanded = false, swipeDirection = 1
        )
        val snappy = PillTransitionLogic.plan(
            "a", "b", expanded = false, swipeDirection = 1,
            preset = AnimPresetLogic.Preset.SNAPPY
        )
        assertTrue(snappy.totalMs < smooth.totalMs)
        assertEquals(
            smooth,
            PillTransitionLogic.plan(
                "a", "b", expanded = false, swipeDirection = 1,
                preset = AnimPresetLogic.Preset.SMOOTH
            )
        )
        // Drag never overshoots centre in any preset.
        AnimPresetLogic.Preset.entries.forEach { preset ->
            val omega = AnimPresetLogic.specs(preset).dragOmega
            var prev = Float.MAX_VALUE
            for (t in 0..420 step 20) {
                val v = PillTransitionLogic.springBackOffset(
                    100f, t.toLong(), omega
                )
                assertTrue(v in 0f..prev)
                prev = v
            }
        }
    }

    @Test fun newTypesInOrderAndStatus() {
        assertTrue("otp" in Prefs.DEFAULT_ORDER)
        assertTrue("payment" in Prefs.DEFAULT_ORDER)
        assertTrue("live_update" in Prefs.DEFAULT_ORDER)
        assertTrue(PillPersistence.isStatusType("live_update"))
        assertFalse(PillPersistence.isStatusType("otp"))
        assertEquals(
            CardType.LIVE_UPDATE,
            CardType.fromKey("live_update")
        )
    }
}

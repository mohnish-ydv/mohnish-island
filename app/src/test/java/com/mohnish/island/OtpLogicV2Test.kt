package com.mohnish.island

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** OTP v2 (v4.2.43): trust tiers, anchors, vetoes, abstention. */
class OtpLogicV2Test {

    private val smsApp = "com.google.android.apps.messaging"

    private fun parse(
        source: OtpLogicV2.Source,
        title: String, text: String, bigText: String = ""
    ): String? = OtpLogicV2.parseV2(source, title, text, bigText)
        .result?.code

    @Test fun trustTierMatrix() {
        fun trust(source: OtpLogicV2.Source) =
            OtpLogicV2.classify(source).trust
        // T0: DLT transactional/service/govt/unknown headers.
        assertEquals(OtpLogicV2.Trust.T0, trust(
            OtpLogicV2.Source(pkg = smsApp, sender = "VM-HDFCBK-T")))
        assertEquals(OtpLogicV2.Trust.T0, trust(
            OtpLogicV2.Source(pkg = smsApp, sender = "AD-SBIBNK-S")))
        assertEquals(OtpLogicV2.Trust.T0, trust(
            OtpLogicV2.Source(pkg = smsApp, sender = "AD-EXMBNK-G")))
        assertEquals(OtpLogicV2.Trust.T0, trust(
            OtpLogicV2.Source(pkg = smsApp, sender = "JM-AXISBK")))
        // -P promo and personal senders are prose tier.
        assertEquals(OtpLogicV2.Trust.T3, trust(
            OtpLogicV2.Source(pkg = smsApp, sender = "VM-SALE99-P")))
        assertEquals(OtpLogicV2.Trust.T3, trust(
            OtpLogicV2.Source(
                pkg = "sms", isSms = true,
                sender = "+919876543210")))
        // T1: email and bank/UPI apps.
        assertEquals(OtpLogicV2.Trust.T1, trust(
            OtpLogicV2.Source(pkg = "com.google.android.gm")))
        assertEquals(OtpLogicV2.Trust.T1, trust(
            OtpLogicV2.Source(pkg = "com.phonepe.app")))
        // WhatsApp is chat for OTP even though it is a UPI app
        // for payments.
        assertEquals(OtpLogicV2.Trust.T3, trust(
            OtpLogicV2.Source(pkg = "com.whatsapp")))
        // T3: AI/chat/news/shop/file, prose categories, style,
        // reply action.
        assertEquals(OtpLogicV2.Trust.T3, trust(
            OtpLogicV2.Source(pkg = "com.anthropic.claude")))
        assertEquals(OtpLogicV2.Trust.T3, trust(
            OtpLogicV2.Source(
                pkg = "com.example.x", category = "social")))
        assertEquals(OtpLogicV2.Trust.T3, trust(
            OtpLogicV2.Source(
                pkg = "com.example.x",
                template = "MessagingStyle")))
        assertEquals(OtpLogicV2.Trust.T3, trust(
            OtpLogicV2.Source(
                pkg = "com.example.x", hasReplyAction = true)))
        // T2: unknown app, no prose signals.
        assertEquals(OtpLogicV2.Trust.T2, trust(
            OtpLogicV2.Source(pkg = "com.example.x")))
    }

    @Test fun promoSenderNeverOtp() {
        val source = OtpLogicV2.Source(
            pkg = smsApp, sender = "VM-SALE99-P")
        assertNull(parse(
            source, "VM-SALE99-P",
            "Your OTP is 482913. Valid for 10 minutes. " +
                "Do not share."))
    }

    @Test fun wordBoundaryKeywords() {
        // "hotpot" contains "otp" as a substring only.
        assertNull(OtpLogic.parse(
            "", "Your hotpot order 482913 is ready"))
        assertEquals("482913", OtpLogic.parse(
            "", "Your OTP is 482913. Do not share.")?.code)
    }

    @Test fun sentenceScoping() {
        assertNull(OtpLogic.parse(
            "", "OTP sent. Parcel 482913 arriving today."))
        assertEquals("482913", OtpLogic.parse(
            "", "Your OTP is 482913. Parcel arriving today.")
            ?.code)
    }

    @Test fun candidateLabelVetoRegardlessOfKeyword() {
        assertNull(OtpLogic.parse(
            "", "Order ID 482913. OTP will arrive shortly."))
        assertNull(OtpLogic.parse(
            "", "OTP ID: 482913 generated for your request."))
        assertNull(OtpLogic.parse(
            "", "Your OTP amount Rs 482913 debited."))
        // Real code beside a labelled rival still wins.
        assertEquals("482913", OtpLogic.parse(
            "", "Your OTP is 482913. Order ID 771204 shipped.")
            ?.code)
    }

    @Test fun discussionVetoProseTiers() {
        val ai = OtpLogicV2.Source(pkg = "com.anthropic.claude")
        assertNull(parse(
            ai, "Muse",
            "Use code 482913 in your test to log in."))
        assertNull(parse(
            ai, "Muse",
            "The verification code flow uses 123456 as an " +
                "example value."))
        assertNull(parse(
            ai, "OTP", "642642 tests passed in the build."))
    }

    @Test fun t3StrictGate() {
        val chat = OtpLogicV2.Source(
            pkg = "com.whatsapp", hasReplyAction = true)
        // Person-forwarded OTP without validity/Copy: abstain
        // (locked strict T3).
        assertNull(parse(chat, "Person", "Your OTP is 482913"))
        assertEquals("482913", parse(
            chat, "Person",
            "Your OTP is 482913. Valid for 5 minutes."))
        assertEquals("482913", parse(
            chat.copy(hasCopyAction = true),
            "Business", "Your OTP is 482913"))
    }

    @Test fun anchorsAndShapes() {
        // A1 code-first, A2 keyword-first, A3 title anchor.
        assertEquals("482913", OtpLogic.parse(
            "", "482913 is your OTP. Do not share.")?.code)
        assertEquals("482913", OtpLogic.parse(
            "", "Your OTP for Metro Bank login is 482913.")
            ?.code)
        assertEquals("482913", OtpLogic.parse(
            "Your OTP", "482913")?.code)
        // Grouped shapes 3+3 / 4+4 / 2+2 / 3+4 and G- prefix.
        assertEquals("482913", OtpLogic.parse(
            "", "Your OTP is 482 913")?.code)
        assertEquals("48291357", OtpLogic.parse(
            "", "Your OTP is 4829 1357")?.code)
        assertEquals("4829", OtpLogic.parse(
            "", "Your OTP is 48 29")?.code)
        assertEquals("4829135", OtpLogic.parse(
            "", "Your OTP is 482 9135")?.code)
        assertEquals("482913", OtpLogic.parse(
            "", "G-482913 is your verification code")?.code)
        // Devanagari digits normalise to ASCII.
        assertEquals("482913", OtpLogic.parse(
            "", "Your OTP is ४८२९१३. Do not share.")?.code)
        // Hindi templates keep working.
        assertEquals("482913", OtpLogic.parse(
            "", "आपका OTP 482913 है। किसी से साझा न करें।")?.code)
    }

    @Test fun proximityOnlyForTrustedTiers() {
        val text = "OTP to login to netbanking 482913"
        val t0 = OtpLogicV2.Source(
            pkg = smsApp, sender = "VM-HDFCBK-T")
        assertEquals("482913", parse(t0, "VM-HDFCBK-T", text))
        // Same text from an unknown app has no anchor: abstain.
        assertNull(parse(OtpLogicV2.Source(), "", text))
    }

    @Test fun marginAbstention() {
        // Two rival anchored codes, no clear winner: abstain.
        assertNull(OtpLogic.parse(
            "", "Your OTP is 482913. Your OTP is 771204."))
    }

    @Test fun redactedFallbackGate() {
        assertTrue(OtpLogicV2.redactedFallbackAllowed(
            OtpLogicV2.Source(pkg = smsApp, sender = "VM-HDFCBK-T")))
        assertTrue(OtpLogicV2.redactedFallbackAllowed(
            OtpLogicV2.Source(pkg = "com.google.android.gm")))
        assertFalse(OtpLogicV2.redactedFallbackAllowed(
            OtpLogicV2.Source(pkg = "com.anthropic.claude")))
        assertFalse(OtpLogicV2.redactedFallbackAllowed(
            OtpLogicV2.Source(pkg = "com.whatsapp")))
        // v4.2.60: generic Copy proves nothing; Copy OTP does.
        assertFalse(OtpLogicV2.redactedFallbackAllowed(
            OtpLogicV2.Source(
                pkg = "com.whatsapp", hasCopyAction = true,
                copyActionLabel = "Copy")))
        assertTrue(OtpLogicV2.redactedFallbackAllowed(
            OtpLogicV2.Source(
                pkg = "com.whatsapp", hasCopyAction = true,
                copyActionLabel = "Copy OTP")))
        assertFalse(OtpLogicV2.redactedFallbackAllowed(
            OtpLogicV2.Source(pkg = smsApp, sender = "VM-SALE99-P")))
    }

    @Test fun dumpsysStampWindow() {
        val anchor = 1_734_500_000_000L
        fun dump(stamp: Long) = """
            NotificationRecord(0x1: pkg=com.android.mms id=9)
              postTime=$stamp
              extras={
                android.title=String (VM-EXAMPLE)
                android.text=String (482913 is your OTP. Do not share.)
              }
        """.trimIndent()
        // Inside -15s..+10s: upgrade allowed.
        assertEquals("482913", DumpsysOtpLogic.findOtp(
            dump(anchor - 10_000), "com.android.mms", anchor)?.code)
        assertEquals("482913", DumpsysOtpLogic.findOtp(
            dump(anchor + 5_000), "com.android.mms", anchor)?.code)
        // Stale or future records never upgrade the fallback.
        assertNull(DumpsysOtpLogic.findOtp(
            dump(anchor - 60_000), "com.android.mms", anchor))
        assertNull(DumpsysOtpLogic.findOtp(
            dump(anchor + 60_000), "com.android.mms", anchor))
        // No anchor (legacy callers/tests): unchanged behaviour.
        assertEquals("482913", DumpsysOtpLogic.findOtp(
            dump(anchor - 60_000), "com.android.mms")?.code)
    }

    @Test fun diagIsStructureOnly() {
        val outcome = OtpLogicV2.parseV2(
            OtpLogicV2.Source(
                pkg = smsApp, sender = "VM-HDFCBK-T",
                category = "msg", template = "MessagingStyle"),
            "VM-HDFCBK-T",
            "482913 is your OTP for Metro Bank. Do not share."
        )
        val line = outcome.diag.line("notification")
        assertTrue(line.startsWith("otpDiag v=4 "))
        // Never the code, content, sender or package.
        assertFalse(line.contains("482913"))
        assertFalse(line.contains("Metro"))
        assertFalse(line.contains("HDFCBK"))
        assertFalse(line.contains(smsApp))
    }

    @Test fun boundedFields() {
        // Huge bigText: parse stays bounded; a code at the start
        // still wins, one past the cap is never scanned.
        val filler = "lorem ipsum dolor sit amet ".repeat(400)
        assertEquals("482913", OtpLogic.parse(
            "Your OTP", "482913", filler)?.code)
        assertNull(OtpLogic.parse(
            "", "Hello", filler + " Your OTP is 482913."))
    }

    @Test fun emailSubjectAnchor() {
        val gmail = OtpLogicV2.Source(pkg = "com.google.android.gm")
        assertEquals("482913", parse(
            gmail, "Your verification code", "482913",
            "482913 is your verification code. It expires soon."))
        assertEquals("482913", parse(
            gmail, "Metro Bank security code",
            "482913 is your Metro Bank verification code. " +
                "Do not share it."))
    }
}

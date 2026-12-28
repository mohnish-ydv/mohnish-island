package com.mohnish.island

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

// v4.2.30: instant payment (a11y primary + relaxed fallbacks,
// default OFF) and Maps PiP presence.

class PaymentLogic442Test {
    private val gpay = "com.google.android.apps.nbu.paisa.user"
    private val sms = "com.google.android.apps.messaging"

    @Test fun balanceLineNoLongerVetoesDebit() {
        val r = PaymentLogic.parse(
            sms, "AD-SBIBNK-S",
            "Rs.499 debited from a/c XX1234 to Chai Point. " +
                "Avbl Bal Rs.12,340"
        )
        assertNotNull(r)
        assertEquals("₹499", r!!.amountText)
        assertEquals("Chai Point", r.payee)
    }

    @Test fun cashbackLineSkippedForPaidAmount() {
        val r = PaymentLogic.parse(
            gpay, "Payment successful",
            "₹499 paid to Chai Point · ₹50 cashback earned"
        )
        assertNotNull(r)
        assertEquals("₹499", r!!.amountText)
    }

    @Test fun softWordsWithoutSignalStillVeto() {
        assertNull(PaymentLogic.parse(
            gpay, "Cashback offer", "₹50 cashback, recharge now"
        ))
        assertNull(PaymentLogic.parse(
            sms, "VM-HDFCBK",
            "Rs.499 credited to a/c XX1234. Balance Rs.900"
        ))
    }

    @Test fun hardVetoAlwaysWins() {
        assertNull(PaymentLogic.parse(
            gpay, "Payment successful",
            "₹499 will be debited to Chai Point"
        ))
        assertNull(PaymentLogic.parse(
            gpay, "Payment declined", "₹499 paid to Chai Point"
        ))
        assertNull(PaymentLogic.parse(
            gpay, "Payment pending", "₹499 paid to Chai Point"
        ))
    }

    @Test fun subTextAndMessageFieldsFed() {
        val r = PaymentLogic.parse(
            "com.phonepe.app", "PhonePe", "",
            extraFields = listOf(
                "Payment successful", "₹250 paid to Metro Card"
            )
        )
        assertNotNull(r)
        assertEquals("₹250", r!!.amountText)
    }

    @Test fun bareAmountAndPayeeWithoutTo() {
        val r = PaymentLogic.parse(
            gpay, "You paid Chai Point 499", ""
        )
        assertNotNull(r)
        assertEquals("₹499", r!!.amountText)
        assertEquals("Chai Point", r.payee)
        val r2 = PaymentLogic.parse(
            gpay, "Paid 1,250 to Landlord", "Payment done"
        )
        assertNotNull(r2)
        assertEquals("₹1,250", r2!!.amountText)
    }

    @Test fun amountFirstPayee() {
        val r = PaymentLogic.parse(
            "net.one97.paytm", "₹499 to Chai Point",
            "Payment successful"
        )
        assertNotNull(r)
        assertEquals("Chai Point", r!!.payee)
    }

    @Test fun traiSenderSuffixes() {
        assertTrue(PaymentLogic.isBankSender("AD-SBIBNK-S"))
        assertTrue(PaymentLogic.isBankSender("BP-ICICIB-T"))
        assertTrue(PaymentLogic.isBankSender("VM-HDFCBK"))
        assertTrue(PaymentLogic.isBankSender("HDFCBK"))
        assertTrue(PaymentLogic.isBankSender("SBIBNK"))
        assertFalse(PaymentLogic.isBankSender("Ravi"))
        assertFalse(PaymentLogic.isBankSender("+919999999999"))
    }

    @Test fun twoTierAnyPkgStrongPattern() {
        // Unlisted bank app, strong debit pattern: accepted.
        val r = PaymentLogic.parse(
            "com.example.bankapp", "Alert",
            "Rs.499 debited via UPI to Chai Point"
        )
        assertNotNull(r)
        // Weak pattern from unlisted pkg: rejected.
        assertNull(PaymentLogic.parse(
            "com.example.chat", "Paid", "₹499 paid to Chai Point"
        ))
        // Chat masquerade rejected even when strong.
        assertNull(PaymentLogic.parse(
            "org.telegram.messenger", "Ravi",
            "Rs.499 debited via UPI paid to Chai Point",
            isMessageStyle = true
        ))
        assertNull(PaymentLogic.parse(
            "com.whatsapp", "Ravi",
            "Payment successful ₹499 paid to Chai Point",
            isMessageStyle = true
        ))
    }

    @Test fun smsRouteSenderRules() {
        assertNotNull(PaymentLogic.parseSms(
            "AD-SBIBNK-S",
            "Rs.499 debited from a/c XX1234 to Chai Point"
        ))
        // Person texting a claim: rejected.
        assertNull(PaymentLogic.parseSms(
            "Ravi", "Rs 499 debited, paid to Chai Point"
        ))
        // Strong debit + UPI context from unknown sender: ok.
        assertNotNull(PaymentLogic.parseSms(
            "VM-ALERTS",
            "Rs.499 debited via UPI to Chai Point"
        ))
    }

    @Test fun vpaNeverShownAsPayee() {
        val r = PaymentLogic.parse(
            gpay, "Payment successful",
            "₹499 paid to chai@okhdfc"
        )
        assertNotNull(r)
        assertEquals("", r!!.payee)
    }

    @Test fun patternClassStructureOnly() {
        assertEquals(
            "success_phrase",
            PaymentLogic.patternClass("Payment successful ₹499")
        )
        assertEquals(
            "debited",
            PaymentLogic.patternClass("Rs.499 debited")
        )
        assertEquals(
            "none", PaymentLogic.patternClass("Hello there")
        )
    }
}

class PaymentScreen442Test {
    private val phonepe = "com.phonepe.app"

    @Test fun successScreenFires() {
        val eval = PaymentScreenLogic.evaluate(
            phonepe,
            listOf(
                "Payment successful", "₹499", "Paid to",
                "Chai Point", "Done"
            )
        )
        assertEquals(
            PaymentScreenLogic.Decision.FIRE, eval.decision
        )
        assertEquals("₹499", eval.result!!.amountText)
        assertEquals("Chai Point", eval.result.payee)
    }

    @Test fun bareStandaloneAmountNode() {
        val eval = PaymentScreenLogic.evaluate(
            "com.google.android.apps.nbu.paisa.user",
            listOf("You paid", "499", "Chai Point")
        )
        assertEquals(
            PaymentScreenLogic.Decision.FIRE, eval.decision
        )
        assertEquals("₹499", eval.result!!.amountText)
    }

    @Test fun hindiSuccess() {
        val eval = PaymentScreenLogic.evaluate(
            "in.org.npci.upiapp",
            listOf("भुगतान सफल", "₹250", "Metro")
        )
        assertEquals(
            PaymentScreenLogic.Decision.FIRE, eval.decision
        )
    }

    @Test fun historyListExcluded() {
        assertEquals(
            PaymentScreenLogic.Decision.EXCLUDED_HISTORY,
            PaymentScreenLogic.evaluate(
                phonepe,
                listOf(
                    "Transaction history", "Payment successful",
                    "₹499", "12 Jan", "₹250", "11 Jan",
                    "₹100", "10 Jan"
                )
            ).decision
        )
        // List shape without the word history.
        assertEquals(
            PaymentScreenLogic.Decision.EXCLUDED_HISTORY,
            PaymentScreenLogic.evaluate(
                phonepe,
                listOf(
                    "Payment successful", "₹499", "12 Jan",
                    "₹250", "11 Jan", "₹100", "10 Jan"
                )
            ).decision
        )
    }

    @Test fun failedPendingPinExcluded() {
        assertEquals(
            PaymentScreenLogic.Decision.EXCLUDED_FAILED,
            PaymentScreenLogic.evaluate(
                phonepe,
                listOf("Payment failed", "₹499")
            ).decision
        )
        assertEquals(
            PaymentScreenLogic.Decision.EXCLUDED_PENDING,
            PaymentScreenLogic.evaluate(
                phonepe,
                listOf("Payment pending", "₹499", "Processing")
            ).decision
        )
        assertEquals(
            PaymentScreenLogic.Decision.EXCLUDED_PIN,
            PaymentScreenLogic.evaluate(
                phonepe,
                listOf(
                    "Enter UPI PIN", "Payment successful", "₹499"
                )
            ).decision
        )
    }

    @Test fun noAmountPayeeAndAbsent() {
        assertEquals(
            PaymentScreenLogic.Decision.NO_AMOUNT_PAYEE,
            PaymentScreenLogic.evaluate(
                phonepe, listOf("Payment successful", "Done")
            ).decision
        )
        assertEquals(
            PaymentScreenLogic.Decision.ABSENT,
            PaymentScreenLogic.evaluate(
                phonepe, listOf("Home", "Scan QR", "Balance")
            ).decision
        )
    }

    @Test fun whatsappOnlyStrong() {
        assertEquals(
            PaymentScreenLogic.Decision.WEAK_WHATSAPP,
            PaymentScreenLogic.evaluate(
                "com.whatsapp",
                listOf("Payment successful", "₹499")
            ).decision
        )
        assertEquals(
            PaymentScreenLogic.Decision.FIRE,
            PaymentScreenLogic.evaluate(
                "com.whatsapp",
                listOf(
                    "Payment successful", "₹499",
                    "Paid to", "Chai Point"
                )
            ).decision
        )
    }

    @Test fun sessionDebounceAndRearm() {
        val session = PaymentScreenLogic.Session()
        val fire = PaymentScreenLogic.evaluate(
            phonepe, listOf("Payment successful", "₹499")
        )
        assertTrue(session.onEval(phonepe, fire))
        // Same screen, content-change bursts: no refire.
        assertFalse(session.onEval(phonepe, fire))
        assertFalse(session.onEval(phonepe, fire))
        // History browse does not re-arm.
        val history = PaymentScreenLogic.evaluate(
            phonepe,
            listOf("Transaction history", "Payment successful")
        )
        assertFalse(session.onEval(phonepe, history))
        assertFalse(session.onEval(phonepe, fire))
        // Pattern absent: re-arm, genuine repeat fires.
        val absent = PaymentScreenLogic.evaluate(
            phonepe, listOf("Home")
        )
        assertFalse(session.onEval(phonepe, absent))
        assertTrue(session.onEval(phonepe, fire))
        // Pkg leaves foreground: re-arm.
        assertFalse(session.onEval(phonepe, fire))
        session.onPkgLeftForeground()
        assertTrue(session.onEval(phonepe, fire))
    }

    @Test fun cheapFirstPass() {
        assertTrue(PaymentScreenLogic.hasSuccessPhrase(
            listOf("Home", "Payment successful")
        ))
        assertFalse(PaymentScreenLogic.hasSuccessPhrase(
            listOf("Home", "Paid ₹499 to Chai")
        ))
    }
}

class PaymentPref442Test {
    @Test fun defaultOffMigration() {
        // New install / only old default: off.
        assertFalse(PaymentPrefLogic.migratedValue(
            hasStored = false, stored = false,
            explicitSet = false
        ))
        // Legacy explicit toggle on: kept.
        assertTrue(PaymentPrefLogic.migratedValue(
            hasStored = true, stored = true,
            explicitSet = false
        ))
        // Legacy explicit toggle off: kept off.
        assertFalse(PaymentPrefLogic.migratedValue(
            hasStored = true, stored = false,
            explicitSet = false
        ))
        // New explicit flag wins.
        assertTrue(PaymentPrefLogic.migratedValue(
            hasStored = true, stored = true,
            explicitSet = true
        ))
    }
}

class NavCandidate442Test {
    private val maps = "com.google.android.apps.maps"

    @Test fun groupSummaryNeverNav() {
        assertEquals(
            NavParseLogic.Candidate.NONE,
            NavParseLogic.candidate(
                maps, "navigation", true,
                NavParseLogic.Quality.STRONG,
                hasExitAction = true, hasLargeIcon = true,
                groupSummary = true
            )
        )
    }

    @Test fun progressStyleAloneIsWeak() {
        assertEquals(
            NavParseLogic.Candidate.WEAK,
            NavParseLogic.candidate(
                maps, "", false, NavParseLogic.Quality.RAW,
                hasExitAction = false, hasLargeIcon = false,
                progressStyle = true
            )
        )
        assertEquals(
            NavParseLogic.Candidate.WEAK,
            NavParseLogic.candidate(
                maps, "", false, NavParseLogic.Quality.RAW,
                hasExitAction = false, hasLargeIcon = false,
                indeterminate = true
            )
        )
    }

    @Test fun promoStillNone() {
        assertEquals(
            NavParseLogic.Candidate.NONE,
            NavParseLogic.candidate(
                maps, "promo", false, NavParseLogic.Quality.RAW,
                hasExitAction = false, hasLargeIcon = false
            )
        )
    }
}

package com.mohnish.island

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Screen Sense corpus (v4.2.51). */
class ScreenSenseTest {

    private fun snap(
        pkg: String = "com.example.app",
        category: Int = -1,
        nodes: Int = 60,
        otp: Boolean = false,
        password: Boolean = false,
        ime: Boolean = false,
        media: Boolean = false,
        pip: Boolean = false,
        fullscreen: Boolean = false,
        video: Boolean = false,
        focused: Boolean = false,
        locked: Boolean = false
    ) = SenseSnapshot(
        packageName = pkg, appCategory = category,
        nodeCount = nodes, otpFieldAnchor = otp,
        passwordField = password, imeVisible = ime,
        mediaPlaying = media, pipActive = pip,
        fullscreen = fullscreen, videoSurface = video,
        focusedEditable = focused, lockScreen = locked
    )

    // ---- Positives ----
    @Test fun otpEntry_anchoredWithIme() {
        val r = ScreenSenseLogic.classify(
            snap(otp = true, ime = true, focused = true))
        assertEquals(SenseContext.OTP_ENTRY, r.context)
        assertEquals(SenseTrust.S1, r.trust)
        assertTrue(ScreenSenseLogic.effects(r).peekOtp)
    }

    @Test fun sensitive_passwordAndBank() {
        assertEquals(SenseContext.SENSITIVE,
            ScreenSenseLogic.classify(snap(password = true)).context)
        assertEquals(SenseContext.SENSITIVE,
            ScreenSenseLogic.classify(
                snap(pkg = "com.sbi.bankapp")).context)
    }

    @Test fun videoGameTypingMediaPip() {
        assertEquals(SenseContext.VIDEO, ScreenSenseLogic.classify(
            snap(pkg = "com.google.android.youtube",
                video = true, fullscreen = true)).context)
        assertEquals(SenseContext.GAME, ScreenSenseLogic.classify(
            snap(category = 0, fullscreen = true)).context)
        assertEquals(SenseContext.TYPING, ScreenSenseLogic.classify(
            snap(ime = true, focused = true)).context)
        assertEquals(SenseContext.MEDIA, ScreenSenseLogic.classify(
            snap(media = true)).context)
        assertEquals(SenseContext.PIP, ScreenSenseLogic.classify(
            snap(pip = true, media = true)).context)
    }

    // ---- Vetoes / S3 ----
    @Test fun vetoes_calculatorDialerLockscreenBlankBank() {
        val calc = ScreenSenseLogic.classify(
            snap(pkg = "com.google.android.calculator",
                otp = true, ime = true))
        assertEquals(SenseContext.CALCULATOR, calc.context)
        assertFalse(ScreenSenseLogic.effects(calc).peekOtp)
        assertEquals(SenseContext.DIALER, ScreenSenseLogic.classify(
            snap(pkg = "com.google.android.dialer",
                otp = true, ime = true)).context)
        val lock = ScreenSenseLogic.classify(
            snap(locked = true, otp = true, ime = true))
        assertEquals(SenseTrust.S3, lock.trust)
        assertFalse(ScreenSenseLogic.effects(lock).peekOtp)
        val blankBank = ScreenSenseLogic.classify(
            snap(pkg = "com.hdfc.bank", nodes = 1))
        assertEquals(SenseTrust.S3, blankBank.trust)
        assertTrue(ScreenSenseLogic.effects(blankBank).dim)
    }

    // ---- Near-miss abstention (precision gate) ----
    @Test fun nearMiss_abstains() {
        // Generic screen: nothing anchored.
        assertTrue(ScreenSenseLogic.classify(snap()).abstained)
        // Video surface in unknown app + media: ambiguous.
        val amb = ScreenSenseLogic.classify(
            snap(video = true, media = true))
        assertTrue(amb.abstained || amb.margin >= 20)
        // Typing in bank app: sensitive wins or abstains,
        // never typing peek.
        val bankTyping = ScreenSenseLogic.classify(
            snap(pkg = "com.icici.bank", ime = true, focused = true))
        assertTrue(bankTyping.context != SenseContext.TYPING ||
            bankTyping.abstained)
        // OTP anchor without IME in calculator: vetoed above.
        // Numeric field alone (no anchor) never OTP.
        assertTrue(ScreenSenseLogic.classify(
            snap(ime = true, focused = false)).abstained)
    }

    @Test fun marginGate() {
        // Media 84 vs fullscreen 76: margin 8 < 20 abstain.
        assertTrue(ScreenSenseLogic.classify(
            snap(media = true, fullscreen = true)).abstained)
    }

    @Test fun dwellCooldownSuppression() {
        val state = ScreenSenseState()
        val otp = ScreenSenseLogic.classify(
            snap(otp = true, ime = true, focused = true))
        // First sighting: dwell not met, no peek yet.
        val first = state.onResult(otp, 1_000)
        assertFalse(first.effects.peekOtp)
        // After dwell: peek once.
        val second = state.onResult(otp, 1_000 +
            ScreenSenseLogic.DWELL_MS)
        assertTrue(second.effects.peekOtp)
        // Same entry again: no second peek.
        assertFalse(state.onResult(otp, 5_000).effects.peekOtp)
        // Leave and return inside cooldown: still no peek.
        state.onResult(ScreenSenseLogic.classify(snap()), 6_000)
        state.onResult(otp, 7_000)
        assertFalse(state.onResult(otp, 7_000 +
            ScreenSenseLogic.DWELL_MS).effects.peekOtp)
        // Suppression blocks even after cooldown.
        val state2 = ScreenSenseState()
        state2.suppress(0)
        state2.onResult(otp, 100)
        assertFalse(state2.onResult(otp, 100 +
            ScreenSenseLogic.DWELL_MS).effects.peekOtp)
    }

    @Test fun reorder_promotesOnly() {
        val tools = listOf("qr", "torch", "volume", "dnd")
        assertEquals(listOf("volume", "dnd", "qr", "torch"),
            ScreenSenseLogic.reorder(tools, SenseContext.VIDEO))
        assertEquals(tools,
            ScreenSenseLogic.reorder(tools, SenseContext.GENERIC))
    }

    @Test fun structureOnly_staticScan() {
        val src = File(
            "src/main/java/com/mohnish/island/ScreenSense.kt"
        ).let { if (it.exists()) it else File(
            "app/src/main/java/com/mohnish/island/ScreenSense.kt") }
        assertTrue("ScreenSense.kt found", src.exists())
        val text = src.readText()
        // Collector must never read node content.
        assertFalse(text.contains("node.text"))
        assertFalse(text.contains(".text?.toString"))
        assertFalse(text.contains("contentDescription"))
        assertFalse(text.contains("getText"))
        assertFalse(text.contains("hintText"))
        assertTrue(text.contains("MAX_NODES"))
    }


    @Test fun plainStatus_normalScreenSaysNothingHappens() {
        // Default hub state is GENERIC (owner diag: margin=0):
        // words must say nothing happens, never fake a result.
        assertTrue(ScreenSenseHub.plainStatus()
            .contains("Nothing happens"))
    }
}

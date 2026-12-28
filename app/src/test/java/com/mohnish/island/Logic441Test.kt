package com.mohnish.island

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** v4.2.29: OTP digits fully visible (group underline must not
 *  swallow the row) and Copy pastes real digits, not dots.
 *  Synthetic codes only. */
class Logic441Test {

    @Test fun allGroupsPresentForEveryLength() {
        for (len in 4..8) {
            val code = "12345678".take(len)
            assertEquals(code, OtpLogic.groups(code).joinToString(""))
            assertEquals(len, OtpLogic.grouped(code).count { it.isDigit() })
        }
    }

    @Test fun cardDigitsFitBesideCopyButton() {
        // ~200dp available beside the 96dp Copy button.
        for (len in 4..8) {
            assertTrue(
                "len=$len width=${OtpLogic.estimatedCardDigitsWidthDp(len)}",
                OtpLogic.estimatedCardDigitsWidthDp(len) <= 200f
            )
        }
        // Font shrinks as code grows; short codes stay big.
        assertEquals(32f, OtpLogic.cardDigitFontSp(4), 0.01f)
        assertEquals(32f, OtpLogic.cardDigitFontSp(6), 0.01f)
        assertTrue(OtpLogic.cardDigitFontSp(8) < OtpLogic.cardDigitFontSp(6))
    }

    @Test fun pillDigitsFitSlot() {
        // 64dp slot; tabular digit ~0.62em + group space.
        for (len in 4..8) {
            val font = OtpLogic.pillDigitFontSp(len)
            val width = len * font * 0.62f + font * 0.35f
            assertTrue("len=$len width=$width", width <= 64f)
        }
    }

    @Test fun clipTextIsBareDigitsNotDots() {
        assertEquals("482913", OtpLogic.clipText("482913"))
        assertEquals("482913", OtpLogic.clipText("482 913"))
        assertEquals("4352", OtpLogic.clipText("43-52"))
        assertFalse(OtpLogic.clipText("482913").contains("•"))
    }

    @Test fun clipNotMarkedSensitiveSoPasteShows() {
        // IS_SENSITIVE masked the clip and hid keyboard paste.
        assertFalse(OtpLogic.CLIP_IS_SENSITIVE)
    }
}

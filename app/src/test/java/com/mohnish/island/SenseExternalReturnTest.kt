package com.mohnish.island

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Screen Sense persist-until-X (2026-12-27): a button
 * action (share/edit/search/entity) hides the overlay
 * and re-shows the same scan on return; it never
 * dismisses. Highlight constants are the Breeno
 * pixel measurements, neither more nor less.
 */
class SenseExternalReturnTest {

    private val own = "com.mohnish.island"
    private val scanned = "com.example.chat"
    private fun decide(
        externalSeen: Boolean, fg: String, scannedPkg: String = scanned
    ) = SenseScanLogic.ExternalReturn.decide(
        scannedPkg, externalSeen, fg, own
    )

    @Test fun chooserUp_marksExternal() {
        assertEquals(
            SenseScanLogic.ExternalReturn.Decision.MARK_EXTERNAL,
            decide(false, "android")
        )
        assertEquals(
            SenseScanLogic.ExternalReturn.Decision.MARK_EXTERNAL,
            decide(false, "com.android.intentresolver")
        )
        assertEquals(
            SenseScanLogic.ExternalReturn.Decision.MARK_EXTERNAL,
            decide(false, "com.whatsapp")
        )
    }

    @Test fun returnToScannedApp_reshows() {
        assertEquals(
            SenseScanLogic.ExternalReturn.Decision.RESHOW,
            decide(true, scanned)
        )
    }

    @Test fun scannedAppBeforeExternal_waits() {
        // Launch in flight: scanned app still foreground.
        assertEquals(
            SenseScanLogic.ExternalReturn.Decision.WAIT,
            decide(false, scanned)
        )
    }

    @Test fun systemAndOwnAndBlank_wait() {
        for (fg in listOf("", " ", own, "com.android.systemui")) {
            assertEquals(
                SenseScanLogic.ExternalReturn.Decision.WAIT,
                decide(true, fg)
            )
        }
    }

    @Test fun targetAppAfterChooser_staysHidden() {
        // Share -> WhatsApp opens: still external, no
        // re-show over WhatsApp; only returning to the
        // scanned app brings the scan back.
        assertEquals(
            SenseScanLogic.ExternalReturn.Decision.MARK_EXTERNAL,
            decide(true, "com.whatsapp")
        )
        assertEquals(
            SenseScanLogic.ExternalReturn.Decision.RESHOW,
            decide(true, scanned)
        )
    }

    @Test fun unknownScannedPkg_neverReshowsOverExternal() {
        assertEquals(
            SenseScanLogic.ExternalReturn.Decision.MARK_EXTERNAL,
            decide(true, "com.whatsapp", scannedPkg = "")
        )
    }

    @Test fun launchNeverAppeared_reshowsAfterGrace() {
        assertFalse(
            SenseScanLogic.ExternalReturn
                .launchNeverAppeared(false, 3_999L)
        )
        assertTrue(
            SenseScanLogic.ExternalReturn
                .launchNeverAppeared(false, 4_000L)
        )
        assertFalse(
            SenseScanLogic.ExternalReturn
                .launchNeverAppeared(true, 60_000L)
        )
    }

    @Test fun highlight_matchesBreenoMeasurement() {
        val hl = SenseScanLogic.Highlight
        // Muted rose 205,120,124 at 0.30 (chip 34,35,42
        // -> 84,61,64); old vivid FF5CA8 at 0.50 is gone.
        assertEquals(0xFFCD787CL, hl.SELECT_COLOR)
        assertEquals(0.30f, hl.SELECT_ALPHA, 0.001f)
        assertEquals(0xFF22232AL, hl.SLAB_FILL)
        assertEquals(3.5f, hl.CHIP_PAD_X_DP, 0.001f)
        assertEquals(2.5f, hl.CHIP_PAD_Y_DP, 0.001f)
        assertEquals(3f, hl.CHIP_RADIUS_DP, 0.001f)
        assertEquals(0.10f, hl.SURROUND_WASH_ALPHA, 0.001f)
        assertEquals(28, hl.BLUR_DOWNSCALE)
        // Selection sits inside the chip: dark rim remains.
        assertTrue(hl.SELECT_PAD_DP < hl.CHIP_PAD_X_DP)
        assertTrue(hl.SELECT_PAD_DP < hl.CHIP_PAD_Y_DP)
    }
}

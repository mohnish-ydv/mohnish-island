package com.mohnish.island

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v4.2.71 icons + overlay same-page feel gates.
 *
 * Icons: Toolbox QR scan and Screen Sense were the same
 * Glyph.SCAN brackets. QR scan is now a viewfinder with a
 * real QR inside (QR_SCAN), Screen Sense a phone screen
 * with text lines + sparkle (SCREEN_SENSE), circle-to-
 * select its own dashed lasso (LASSO). No Sense surface
 * may fall back to the generic SCAN brackets.
 *
 * Overlay: no black backdrop behind scanning/result, one
 * shared dim hoisted above both phases, dim excludes the
 * system bars, screenshot drawn without resampling, and
 * the window is exact display bounds with no inset
 * fitting or window animation — the page stays, only a
 * frame arrives around it.
 */
class SenseIconOverlayTest {

    private fun mainDir(): File {
        var dir: File? = File(System.getProperty("user.dir"))
        repeat(6) {
            val d = dir ?: return@repeat
            for (rel in listOf(
                "src/main/java/com/mohnish/island",
                "app/src/main/java/com/mohnish/island"
            )) {
                val f = File(d, rel)
                if (File(f, "IslandIcons.kt").isFile) return f
            }
            dir = d.parentFile
        }
        error("main source dir not found from user.dir")
    }

    private fun src(name: String): String =
        File(mainDir(), name).readText()

    @Test fun qrScanAndScreenSenseGlyphsDistinct() {
        for (f in listOf("IslandCards.kt", "ToolboxSettings.kt")) {
            val s = src(f)
            assertTrue(f, "\"qr\" -> Glyph.QR_SCAN" in s)
            assertTrue(
                f, "\"sense_scan\" -> Glyph.SCREEN_SENSE" in s
            )
            assertFalse(f, "\"qr\" -> Glyph.SCAN" in s)
            assertFalse(f, "\"sense_scan\" -> Glyph.SCAN" in s)
        }
        val icons = src("IslandIcons.kt")
        assertTrue("Glyph.QR_SCAN ->" in icons)
        assertTrue("Glyph.SCREEN_SENSE ->" in icons)
        assertTrue("Glyph.LASSO ->" in icons)
    }

    @Test fun noSenseSurfaceUsesGenericScanBrackets() {
        for (f in listOf(
            "SenseOverlayUi.kt", "SenseScanUi.kt",
            "SenseScanPage.kt", "SenseScanEngine.kt"
        )) {
            assertFalse(f, "Glyph.SCAN" in src(f))
        }
        assertTrue(
            "Glyph.LASSO" in src("SenseOverlayUi.kt")
        )
    }

    @Test fun overlaySamePageFeel() {
        val ui = src("SenseOverlayUi.kt")
        // No black page-change backdrop, no per-phase dim.
        // Exactly one black backdrop may remain: the
        // no-screenshot (protected screen) sheet, where
        // there is no page to stay on.
        assertTrue(
            ui.split(
                "Box(Modifier.fillMaxSize()" +
                    ".background(Color.Black))"
            ).size - 1 == 1
        )
        assertFalse("alpha = 0.15f" in ui)
        assertFalse("alpha = 0.14f" in ui)
        // Shared dim, bars excluded, pixel-exact image.
        assertTrue("SenseDim(dimAlpha)" in ui)
        assertTrue("WindowInsets.statusBars" in ui)
        assertTrue("WindowInsets.navigationBars" in ui)
        assertTrue("FilterQuality.None" in ui)
        // Measured Breeno result: glow gone, page clean.
        assertFalse("GlowSweep(strength = 0.35f" in ui)

        val screen = src("SenseScanUi.kt")
        assertTrue("SENSE_DIM_ALPHA" in screen)
        assertTrue("Color.Transparent" in screen)

        val win = src("SenseOverlayWindow.kt")
        assertTrue("currentWindowMetrics.bounds" in win)
        assertTrue("fitInsetsTypes = 0" in win)
        assertTrue("windowAnimations = 0" in win)
        assertTrue(
            "LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS" in win
        )
    }
}

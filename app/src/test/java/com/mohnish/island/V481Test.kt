package com.mohnish.island

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** v4.2.81: idle width model, StandBy custom automation,
 *  backup allowlist for custom photo settings. */
class V481Test {

    @Test fun percentWidthUsesRealGlyphAdvance() {
        // Plus Jakarta % = 1.022em; model must cover it.
        val w = IdlePillGeometry.textWidthDp("54%", 14f)
        val realGlyphs = (0.600f * 2 + 1.022f) * 14f
        assertTrue("model $w < real $realGlyphs", w >= realGlyphs)
        val w100 = IdlePillGeometry.textWidthDp("100%", 15f)
        assertTrue(w100 >= (0.600f * 3 + 1.022f) * 15f)
    }

    @Test fun idleWingsKeepRightPad() {
        // Centre notch dead x48..88, owner values 9:36/54%.
        val zones = idleZonesSafe(
            pillWidthDp = 136f, pillHeightDp = 41f,
            forbidden = listOf(
                PillCutoutLogic.RectDp(48f, 0f, 88f, 41f)),
            showPet = true, timeText = "9:36",
            batteryText = "54%", fontScale = 1f)
        assertTrue(
            "contentRight ${zones.contentRightDp}",
            zones.contentRightDp <= 136f - 8f + 0.01f)
        assertTrue(zones.timeWidthDp > 0f)
        assertTrue(zones.batteryWidthDp > 0f)
    }

    @Test fun idleClusterKeepsBothPads() {
        val zones = IdlePillGeometry.zones(
            pillWidthDp = 136f, pillHeightDp = 41f,
            forbidden = emptyList(), showPet = true,
            timeText = "12:59", batteryText = "100%",
            fontScale = 1.3f)
        assertTrue(zones.contentLeftDp >= 7.9f)
        assertTrue(zones.contentRightDp <= 128.1f)
    }

    @Test fun customAutoPlacementPicksDarkestZone() {
        assertEquals(
            StandByTimePosition.BOTTOM,
            StandByCustomLogic.autoPosition(
                listOf(0.9f, 0.6f, 0.1f)))
        assertEquals(
            StandByTimePosition.TOP,
            StandByCustomLogic.autoPosition(
                listOf(0.1f, 0.6f, 0.9f)))
        // Bright zone -> stronger dim; dark -> light veil.
        assertTrue(
            StandByCustomLogic.autoDim(0.9f) >
                StandByCustomLogic.autoDim(0.1f))
        assertTrue(StandByCustomLogic.autoDim(0f) >= 0.08f)
        assertTrue(StandByCustomLogic.autoDim(1f) <= 0.70f)
    }

    @Test fun customSettingsSanitized() {
        val c = StandByCustomSettings(
            dim = Float.NaN, zoom = 99f,
            offsetX = -9f, offsetY = 9f).sanitized()
        assertEquals(0.35f, c.dim, 0.001f)
        assertEquals(2.5f, c.zoom, 0.001f)
        assertEquals(-0.5f, c.offsetX, 0.001f)
        assertEquals(0.5f, c.offsetY, 0.001f)
    }

    @Test fun zoneLuminancesReadBands() {
        val w = 40; val h = 100
        val pixels = IntArray(w * h) { i ->
            val y = i / w
            when {
                y < 33 -> 0xFFFFFFFF.toInt() // bright top
                y < 66 -> 0xFF808080.toInt()
                else -> 0xFF000000.toInt()   // dark bottom
            }
        }
        val zones = StandByCustomLogic.zoneLuminances(
            pixels, w, h)
        assertTrue(zones[0] > 0.9f)
        assertTrue(zones[2] < 0.1f)
        assertEquals(
            StandByTimePosition.BOTTOM,
            StandByCustomLogic.autoSettings(zones).position)
    }

    @Test fun backupIncludesStandByCustom() {
        assertTrue(BackupLogic.exportable("standby_custom_dim"))
        assertTrue(
            BackupLogic.exportable("standby_custom_position"))
        assertTrue(
            BackupLogic.validFilePath("standby/custom.webp"))
        assertTrue(
            !BackupLogic.validFilePath("standby/../secret"))
    }

    @Test fun templateFacesAreTheFourPlusCustom() {
        assertEquals(
            listOf(
                "Mist GT", "RISE", "Discipline",
                "Eclipse", "My photo"),
            StandByClockStyle.entries.map { it.label })
    }
}

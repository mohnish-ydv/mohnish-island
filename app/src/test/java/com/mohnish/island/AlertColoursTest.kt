package com.mohnish.island

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Alert colours (v4.2.62): precedence, mapping
 *  completeness, luminance cap, API<31, pure-black mapping. */
class AlertColoursTest {

    // ---- Precedence: group > All > pure toggle > Default ----

    @Test fun defaultWhenNothingSet() {
        assertEquals(
            AlertColourChoice.DEFAULT,
            AlertColours.effectiveChoice(
                AlertGroup.MUSIC, null, null, false
            )
        )
    }

    @Test fun pureToggleBeatsDefault() {
        assertEquals(
            AlertColourChoice.PURE_BLACK,
            AlertColours.effectiveChoice(
                AlertGroup.MUSIC, null, null, true
            )
        )
    }

    @Test fun allBeatsPureToggle() {
        assertEquals(
            AlertColourChoice.MATERIAL_YOU,
            AlertColours.effectiveChoice(
                AlertGroup.MUSIC, null,
                AlertColourChoice.MATERIAL_YOU, true
            )
        )
        // Explicit All=Default also beats the toggle.
        assertEquals(
            AlertColourChoice.DEFAULT,
            AlertColours.effectiveChoice(
                AlertGroup.MUSIC, null,
                AlertColourChoice.DEFAULT, true
            )
        )
    }

    @Test fun groupBeatsAllAndToggle() {
        assertEquals(
            AlertColourChoice.BLUE,
            AlertColours.effectiveChoice(
                AlertGroup.MUSIC, AlertColourChoice.BLUE,
                AlertColourChoice.PURE_BLACK, true
            )
        )
        assertEquals(
            AlertColourChoice.DEFAULT,
            AlertColours.effectiveChoice(
                AlertGroup.MUSIC, AlertColourChoice.DEFAULT,
                AlertColourChoice.PURE_BLACK, true
            )
        )
    }

    @Test fun excludedSurfacesOnlyFollowPureToggle() {
        assertEquals(
            AlertColourChoice.PURE_BLACK,
            AlertColours.effectiveChoice(
                null, AlertColourChoice.BLUE,
                AlertColourChoice.MATERIAL_YOU, true
            )
        )
        assertEquals(
            AlertColourChoice.DEFAULT,
            AlertColours.effectiveChoice(
                null, AlertColourChoice.BLUE,
                AlertColourChoice.MATERIAL_YOU, false
            )
        )
    }

    // ---- Mapping completeness ----

    @Test fun everyCardTypeMapsOrIsExcluded() {
        val excluded = setOf(
            CardType.IDLE, CardType.TOOLBOX, CardType.SCANNER,
            CardType.MYQR, CardType.WIDGET
        )
        for (type in CardType.entries) {
            val group = AlertColours.groupForCard(type, null)
            if (type in excluded) {
                assertNull("$type must be excluded", group)
            } else {
                assertNotNull("$type must map to a group", group)
            }
        }
    }

    @Test fun gravlSubKindSplits() {
        assertEquals(
            AlertGroup.TIMER_RECORDING,
            AlertColours.groupForCard(
                CardType.GRAVL, RestTimerLogic.KIND
            )
        )
        assertEquals(
            AlertGroup.CALLS_MESSAGES,
            AlertColours.groupForCard(CardType.GRAVL, null)
        )
        assertEquals(
            AlertGroup.CALLS_MESSAGES,
            AlertColours.groupForCard(
                CardType.GRAVL, "message"
            )
        )
    }

    @Test fun everyCapsuleEventMaps() {
        for (event in CapsuleEvent.entries) {
            assertNotNull(AlertColours.groupForCapsule(event))
        }
        assertEquals(
            AlertGroup.CHARGING_BATTERY,
            AlertColours.groupForCapsule(
                CapsuleEvent.LOW_BATTERY_20
            )
        )
        assertEquals(
            AlertGroup.QUICK_ALERTS,
            AlertColours.groupForCapsule(
                CapsuleEvent.WIFI_CONNECTED
            )
        )
        assertEquals(
            AlertGroup.QUICK_ALERTS,
            AlertColours.groupForCapsule(
                CapsuleEvent.DEVICE_UNLOCKED
            )
        )
    }

    @Test fun tenGroupsWithUniqueKeys() {
        assertEquals(10, AlertGroup.entries.size)
        assertEquals(
            10, AlertGroup.entries.map { it.key }.toSet().size
        )
        assertEquals(
            "alert_colour_music",
            AlertColours.groupKey(AlertGroup.MUSIC)
        )
        assertEquals("alert_colour_all", AlertColours.ALL_KEY)
    }

    // ---- Resolver ----

    @Test fun defaultResolvesToTodayExactly() {
        val r = AlertColours.resolve(
            AlertColourChoice.DEFAULT, sdkInt = 35
        )
        assertNull(r.bgArgb)
        assertNull(r.arcArgb)
        assertNull(r.accentArgb)
        assertFalse(r.pureBlack)
        assertFalse(r.suppressOutlineGlow)
    }

    @Test fun pureBlackResolvesBlackNoOutline() {
        val r = AlertColours.resolve(
            AlertColourChoice.PURE_BLACK, sdkInt = 35
        )
        assertEquals(AlertColours.BLACK_ARGB, r.bgArgb)
        assertEquals(AlertColours.TRANSPARENT_ARGB, r.arcArgb)
        assertTrue(r.pureBlack)
        assertTrue(r.suppressOutlineGlow)
        // Glyph/text dimmed but readable (~85-90% neutral).
        assertTrue(
            AlertColours.luminance(r.glyphArgb) in 0.55..0.85
        )
        assertTrue(
            AlertColours.luminance(r.textArgb) >
                AlertColours.luminance(r.glyphArgb)
        )
    }

    @Test fun accentBackgroundLuminanceCapped() {
        for (choice in AlertColourChoice.ACCENTS) {
            val r = AlertColours.resolve(choice, sdkInt = 35)
            assertNotNull(r.bgArgb)
            assertTrue(
                "$choice bg luminance " +
                    AlertColours.luminance(r.bgArgb!!),
                AlertColours.luminance(r.bgArgb) <=
                    AlertColours.BG_LUMINANCE_CAP + 0.001
            )
            assertEquals(
                AlertColours.accentArgb(choice), r.arcArgb
            )
            assertEquals(0xFFFFFFFF.toInt(), r.textArgb)
        }
        assertEquals(8, AlertColourChoice.ACCENTS.size)
    }

    @Test fun materialYouBackgroundCappedAccentVivid() {
        // Bright dynamic primary + light surface: bg must
        // still cap, accent stays vivid.
        val r = AlertColours.resolve(
            AlertColourChoice.MATERIAL_YOU, sdkInt = 35,
            dynamicPrimaryArgb = 0xFFFFD54F.toInt(),
            dynamicSurfaceArgb = 0xFFECEFF1.toInt()
        )
        assertEquals(
            AlertColourChoice.MATERIAL_YOU, r.choice
        )
        assertTrue(
            AlertColours.luminance(r.bgArgb!!) <=
                AlertColours.BG_LUMINANCE_CAP + 0.001
        )
        assertTrue(
            AlertColours.luminance(r.accentArgb!!) > 0.2
        )
    }

    @Test fun materialYouUnavailableBelow31() {
        assertFalse(AlertColours.materialYouAvailable(30))
        assertFalse(AlertColours.materialYouAvailable(28))
        assertTrue(AlertColours.materialYouAvailable(31))
        val r = AlertColours.resolve(
            AlertColourChoice.MATERIAL_YOU, sdkInt = 30,
            dynamicPrimaryArgb = 0xFF0A84FF.toInt(),
            dynamicSurfaceArgb = 0xFF101418.toInt()
        )
        assertEquals(AlertColours.Resolved.DEFAULT, r)
        // Missing scheme on 31+ also falls back, never crashes.
        val r2 = AlertColours.resolve(
            AlertColourChoice.MATERIAL_YOU, sdkInt = 35
        )
        assertEquals(AlertColours.Resolved.DEFAULT, r2)
    }

    @Test fun capBackgroundDarkensWhite() {
        val capped = AlertColours.capBackground(
            0xFFFFFFFF.toInt()
        )
        assertTrue(
            AlertColours.luminance(capped) <=
                AlertColours.BG_LUMINANCE_CAP + 0.001
        )
        assertEquals(
            AlertColours.BLACK_ARGB,
            AlertColours.capBackground(AlertColours.BLACK_ARGB)
        )
    }

    // ---- Pure-black colour mapping ----

    @Test fun pureBlackDimsWhiteAndNearWhite() {
        val pure = AlertColours.resolve(
            AlertColourChoice.PURE_BLACK, sdkInt = 35
        )
        assertEquals(
            AlertColours.DIM_GLYPH_ARGB,
            AlertColours.dimForPureBlack(
                0xFFFFFFFF.toInt(), pure
            )
        )
        // Off-event near-white -> grey, never bright.
        assertEquals(
            AlertColours.OFF_GREY_ARGB,
            AlertColours.dimForPureBlack(
                0xFFEBEBF5.toInt(), pure, offEvent = true
            )
        )
        // Alpha preserved.
        val dimmed = AlertColours.dimForPureBlack(
            0x80FFFFFF.toInt(), pure
        )
        assertEquals(0x80, (dimmed ushr 24) and 0xFF)
    }

    @Test fun pureBlackKeepsAccentsAndSemantics() {
        val pure = AlertColours.resolve(
            AlertColourChoice.PURE_BLACK, sdkInt = 35
        )
        // Event accents stay.
        assertEquals(
            0xFF32ADE6.toInt(),
            AlertColours.dimForPureBlack(
                0xFF32ADE6.toInt(), pure
            )
        )
        // Semantic colours stay even if near-white-ish.
        assertEquals(
            0xFFFF2D55.toInt(),
            AlertColours.dimForPureBlack(
                0xFFFF2D55.toInt(), pure, semantic = true
            )
        )
        // Non-pure choices never dim.
        val accent = AlertColours.resolve(
            AlertColourChoice.BLUE, sdkInt = 35
        )
        assertEquals(
            0xFFFFFFFF.toInt(),
            AlertColours.dimForPureBlack(
                0xFFFFFFFF.toInt(), accent
            )
        )
        val def = AlertColours.Resolved.DEFAULT
        assertEquals(
            0xFFEBEBF5.toInt(),
            AlertColours.dimForPureBlack(
                0xFFEBEBF5.toInt(), def, offEvent = true
            )
        )
    }

    @Test fun storedChoiceParsing() {
        assertEquals(
            AlertColourChoice.MATERIAL_YOU,
            AlertColourChoice.parse("material_you")
        )
        assertEquals(
            AlertColourChoice.TEAL,
            AlertColourChoice.parse("accent:teal")
        )
        assertNull(AlertColourChoice.parse(null))
        assertNull(AlertColourChoice.parse("bogus"))
    }

    @Test fun backupAllowlistCoversAlertColours() {
        assertTrue(BackupLogic.exportable("alert_colour_all"))
        for (group in AlertGroup.entries) {
            assertTrue(
                BackupLogic.exportable(
                    AlertColours.groupKey(group)
                )
            )
        }
    }
}

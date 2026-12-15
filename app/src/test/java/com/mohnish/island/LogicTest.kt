package com.mohnish.island

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WindowSpecTest {
    @Test fun accessibilityOverlayPreferredEvenWithOverlayPermission() {
        assertEquals(2032, WindowSpec.preferredType(true, true))
        assertEquals(2032, WindowSpec.preferredType(true, false))
        assertEquals(2038, WindowSpec.preferredType(false, true))
        assertNull(WindowSpec.preferredType(false, false))
    }

    @Test fun flagsMatchSpec() {
        assertEquals(280, WindowSpec.VISUAL_COLLAPSED_FLAGS)
        assertEquals(262440, WindowSpec.TOUCH_FLAGS)
        // expanded non-reply: layout + not-focusable + blur + dim
        assertEquals(270, WindowSpec.visualExpandedFlags(0.5f, 35, replying = false))
        // replying drops NOT_FOCUSABLE so the keyboard can open
        assertEquals(262, WindowSpec.visualExpandedFlags(0.5f, 35, replying = true))
        assertEquals(3, WindowSpec.cutoutMode(35))
        assertEquals(1, WindowSpec.cutoutMode(29))
    }
}

class PillGestureTest {
    private fun reducer() = PillGestureReducer(
        pillWidthPx = { 224f }, touchSlopPx = 16f, tapMovePx = 24f
    )

    @Test fun quickTap() {
        val r = reducer()
        r.onDown(100f, 40f, 0)
        assertEquals(GestureEffect.Tap, r.onUp(105f, 42f, 120, 1, false))
    }

    @Test fun slowPressIsNotTapAndLongPressFires() {
        val r = reducer()
        r.onDown(100f, 40f, 0)
        assertEquals(GestureEffect.LongPress, r.onLongPressTimeout(102f, 41f))
        assertEquals(GestureEffect.None, r.onUp(102f, 41f, 500, 2, false))
    }

    @Test fun movedPressCancelsLongPress() {
        val r = reducer()
        r.onDown(100f, 40f, 0)
        assertEquals(GestureEffect.None, r.onLongPressTimeout(140f, 40f))
    }

    @Test fun swipeLeftSwapsNextRightSwapsPrevious() {
        val r = reducer()
        r.onDown(150f, 40f, 0)
        r.onMove(90f, 42f) // dx=-60, threshold=max(49.28,28)
        assertEquals(GestureEffect.Swap(1), r.onUp(90f, 42f, 200, 3, false))

        val r2 = reducer()
        r2.onDown(60f, 40f, 0)
        r2.onMove(130f, 40f)
        assertEquals(GestureEffect.Swap(-1), r2.onUp(130f, 40f, 200, 3, false))
    }

    @Test fun subThresholdSwipeCountsAsTap() {
        val r = reducer()
        r.onDown(100f, 40f, 0)
        r.onMove(125f, 40f) // past slop, below threshold
        assertEquals(
            GestureEffect.SpringBack(tapAfter = true),
            r.onUp(125f, 40f, 180, 1, false)
        )
    }

    @Test fun bigSwipeSingleCardOrCapsuleSpringsBackOnly() {
        val r = reducer()
        r.onDown(150f, 40f, 0); r.onMove(80f, 40f)
        assertEquals(
            GestureEffect.SpringBack(tapAfter = false),
            r.onUp(80f, 40f, 200, 1, false)
        )
        val r2 = reducer()
        r2.onDown(150f, 40f, 0); r2.onMove(80f, 40f)
        assertEquals(
            GestureEffect.SpringBack(tapAfter = false),
            r2.onUp(80f, 40f, 200, 3, true)
        )
    }

    @Test fun resistanceIsBounded() {
        val max = PillGestureReducer.resistedOffset(10_000f, 224f)
        assertTrue(max < 0.26f * 224f)
        assertTrue(PillGestureReducer.resistedOffset(-50f, 224f) < 0f)
    }

    @Test fun cancelSpringsBack() {
        val r = reducer()
        r.onDown(100f, 40f, 0); r.onMove(60f, 40f)
        assertEquals(GestureEffect.SpringBack(false), r.onCancel())
    }
}

class BatteryGateTest {
    @Test fun powerConnectedWithStaleStickyShowsImmediately() {
        // Bug 3 regression: sticky still says plugged=0 at plug instant.
        val d = BatteryGate.decide(
            wasCharging = false, chargeCount = -1,
            plugged = false, statusChargingOrFull = false,
            forcePlug = true, forceUnplug = false, integrationEnabled = true
        )
        assertTrue(d.isCharging)
        assertTrue(d.showCard)
    }

    @Test fun processStartAlreadyChargingShows() {
        val d = BatteryGate.decide(
            wasCharging = null, chargeCount = -1,
            plugged = true, statusChargingOrFull = true,
            forcePlug = false, forceUnplug = false, integrationEnabled = true
        )
        assertTrue(d.showCard)
        assertEquals(0, d.chargeCount)
    }

    @Test fun disconnectWithStaleStickyHides() {
        val d = BatteryGate.decide(
            wasCharging = true, chargeCount = 0,
            plugged = true, statusChargingOrFull = true,
            forcePlug = false, forceUnplug = true, integrationEnabled = true
        )
        assertFalse(d.isCharging)
        assertFalse(d.showCard)
    }

    @Test fun replugIncrementsAndShows() {
        val d = BatteryGate.decide(
            wasCharging = false, chargeCount = 0,
            plugged = true, statusChargingOrFull = true,
            forcePlug = true, forceUnplug = false, integrationEnabled = true
        )
        assertEquals(1, d.chargeCount)
        assertTrue(d.showCard)
    }

    @Test fun disabledIntegrationNeverShows() {
        val d = BatteryGate.decide(
            wasCharging = false, chargeCount = -1,
            plugged = true, statusChargingOrFull = true,
            forcePlug = true, forceUnplug = false, integrationEnabled = false
        )
        assertFalse(d.showCard)
    }
}

class PreviewTokensTest {
    @Test fun retapInvalidatesOldTimer() {
        val tokens = PreviewTokens()
        val first = tokens.next("preview_media")
        val second = tokens.next("preview_media")
        assertFalse(tokens.isCurrent("preview_media", first))
        assertTrue(tokens.isCurrent("preview_media", second))
    }
}

class GeometryTest {
    @Test fun uniformPillSizeSingleConstant() {
        // Owner rule: every collapsed pill 136x41, all types/capsules.
        assertEquals(136f, IslandGeometry.PILL_WIDTH_DP, 0.01f)
        assertEquals(41f, IslandGeometry.PILL_HEIGHT_DP, 0.01f)
        assertEquals(136f, IslandGeometry.pillWidthDp(0f, 360f), 0.01f)
        assertEquals(41f, IslandGeometry.pillHeightDp(0f), 0.01f)
        // Calibration delta applies uniformly.
        assertEquals(124f, IslandGeometry.pillWidthDp(-12f, 360f), 0.01f)
        assertEquals(37f, IslandGeometry.pillHeightDp(-4f), 0.01f)
        // Capsule label shrink.
        assertEquals(13f, IslandGeometry.capsuleLabelSp("WiFi on"), 0.01f)
        assertEquals(11f, IslandGeometry.capsuleLabelSp("Headphones Disconnected"), 0.01f)
    }

    @Test fun centreClampedOnScreen() {
        val c = IslandGeometry.pillCentreXD("centre", 360f, 112f, 180f, 500f)
        assertTrue(c + 56f <= 360f - 4f + 0.01f)
        // v4.2.0: centre alignment = screen centre (reference frame);
        // cutout centre shifted our pill +3-8px right of reference.
        val cutout = IslandGeometry.pillCentreXD("centre", 360f, 112f, 160f, 0f)
        assertEquals(180f, cutout, 0.01f)
    }

    @Test fun expandedTopBelowStatusAndCutout() {
        assertEquals(
            52f,
            IslandGeometry.expandedTopDp(true, 36f, 44f, 0f, 8f),
            0.01f
        )
        assertEquals(
            8f,
            IslandGeometry.expandedTopDp(false, 36f, 44f, 0f, 8f),
            0.01f
        )
    }

    @Test fun pillTopCentresOnCutout() {
        assertEquals(0f + 2f, IslandGeometry.pillTopDp(20.5f, 41f, 0f, 36f), 0.01f)
    }
}

class MorphMathTest {
    @Test fun overshootPassesThrough() {
        assertEquals(1.02f, MorphMath.geometryT(1.02f), 0.001f)
        assertEquals(1.03f, MorphMath.geometryT(1.2f), 0.001f)
        assertEquals(-0.03f, MorphMath.geometryT(-0.2f), 0.001f)
    }

    @Test fun contentAlphaWindows() {
        // v4.2.2 D3: content starts almost immediately (no empty
        // black blob); collapse content gone by s=0.15.
        assertEquals(0f, MorphMath.contentAlpha(0.05f, expanding = true), 0.001f)
        assertTrue(MorphMath.contentAlpha(0.2f, expanding = true) > 0f)
        assertEquals(1f, MorphMath.contentAlpha(0.45f, expanding = true), 0.001f)
        assertEquals(0f, MorphMath.contentAlpha(0.15f, expanding = false), 0.001f)
        assertEquals(1f, MorphMath.contentAlpha(0.55f, expanding = false), 0.001f)
        assertEquals(1f, MorphMath.pillAlpha(0f), 0.001f)
        assertEquals(0f, MorphMath.pillAlpha(0.12f), 0.001f)
    }

    @Test fun liquidSurfaceMapping() {
        assertEquals(0.172f, MorphMath.liquidSurfaceFraction(0.90f), 0.001f)
        assertEquals(0.2728f, MorphMath.liquidSurfaceFraction(0.76f), 0.001f)
        assertEquals(0.676f, MorphMath.liquidSurfaceFraction(0.20f), 0.001f)
        assertEquals(0.82f, MorphMath.liquidSurfaceFraction(0f), 0.001f)
    }

    @Test fun curlyRingScallops() {
        val r1 = MorphMath.curlyRadius(40f, 4f, 8, 0f, 0f)
        val r2 = MorphMath.curlyRadius(40f, 4f, 8, (Math.PI / 16).toFloat(), 0f)
        assertTrue(kotlin.math.abs(r2 - r1) > 1f)
    }
}

class AccessibilityParseTest {
    private val pkg = "com.mohnish.island"
    private val cls = "com.mohnish.island.ExpressiveIslandAccessibilityService"

    @Test fun relativeAndQualifiedForms() {
        assertTrue(AccessibilityParse.isEnabled(
            "com.mohnish.island/.ExpressiveIslandAccessibilityService", pkg, cls))
        assertTrue(AccessibilityParse.isEnabled(
            "com.other/.Svc:com.mohnish.island/com.mohnish.island.ExpressiveIslandAccessibilityService",
            pkg, cls))
    }

    @Test fun noSubstringFalsePositives() {
        // Another package merely containing our name/class must not match.
        assertFalse(AccessibilityParse.isEnabled(
            "com.mohnish.island.fake/.ExpressiveIslandAccessibilityService", pkg, cls))
        assertFalse(AccessibilityParse.isEnabled(
            "com.other/com.mohnish.island.ExpressiveIslandAccessibilityService", pkg, cls))
        assertFalse(AccessibilityParse.isEnabled(null, pkg, cls))
        assertFalse(AccessibilityParse.isEnabled("", pkg, cls))
    }
}

class OverlayStatusTest {
    @Test fun grantedNotBoundIsItsOwnState() {
        assertEquals(
            OverlayStatus.GRANTED_NOT_BOUND,
            OverlayStatusLogic.status(2038, true, false, null)
        )
        val text = OverlayStatusLogic.diagnostic(2038, true, false, null, null)
        assertTrue(text.contains("granted but the service is not connected"))
        assertFalse(text.contains("enable Accessibility for"))
    }

    @Test fun boundAndFailedStates() {
        assertEquals(
            OverlayStatus.ACCESSIBILITY_OVERLAY,
            OverlayStatusLogic.status(2032, true, true, null)
        )
        assertEquals(
            OverlayStatus.BOUND_UPGRADE_FAILED,
            OverlayStatusLogic.status(2038, true, true, "BadToken")
        )
        assertEquals(
            OverlayStatus.NOT_GRANTED,
            OverlayStatusLogic.status(2038, false, false, null)
        )
        assertEquals(
            OverlayStatus.NOT_ATTACHED,
            OverlayStatusLogic.status(null, true, false, null)
        )
    }
}

class PillPersistenceTest {
    @Test fun statusPillsNeverAutoHide() {
        for (key in listOf("media", "navigation", "clock", "charging",
            "sports_score", "voice_recorder", "progress_indication", "flashlight")) {
            assertFalse(PillPersistence.autoHideAllowed(key, false, false))
        }
    }

    @Test fun ongoingGenericPersistsTransientHides() {
        // Zomato tracking / WhatsApp upload: ongoing generic notification
        assertFalse(PillPersistence.autoHideAllowed("gravl", true, false))
        // Transient message notification: display-time applies
        assertTrue(PillPersistence.autoHideAllowed("gravl", false, false))
        assertFalse(PillPersistence.autoHideAllowed("gravl", false, true))
    }
}

class ActivityStoresTest {
    @Test fun chargingPlusWhatsAppPostExpireChargingResurfaces() {
        // The every-build bug sequence, at store level.
        var status = mapOf("charging" to "charging")
        var notif = emptyMap<String, String>()
        val (s1, n1) = ActivityStores.upsert(
            status, notif, "notif_wa", "whatsapp",
            ActivityStores.storeFor("gravl", isOngoing = false)
        )
        status = s1; notif = n1
        assertEquals(setOf("charging"), status.keys)
        assertEquals(setOf("notif_wa"), notif.keys)
        // Display-time expiry touches only the notification store.
        notif = ActivityStores.expireNotification(notif, "notif_wa")
        assertTrue(notif.isEmpty())
        assertEquals(setOf("charging"), status.keys)
        // Current falls back to the status activity.
        assertEquals(
            "charging",
            ActivityStores.fallbackId(status.keys.toList(), notif.keys.toList())
        )
    }

    @Test fun ongoingGenericLandsInStatusStoreNoTimer() {
        // WhatsApp upload / Zomato order: ongoing -> status store.
        assertEquals(
            ActivityStores.Store.STATUS,
            ActivityStores.storeFor("gravl", isOngoing = true)
        )
        assertFalse(PillPersistence.autoHideAllowed("gravl", true, false))
    }

    @Test fun statusTypesAndSheetsAreStatusStore() {
        for (key in listOf("charging", "clock", "voice_recorder", "media",
            "navigation", "progress_indication", "sports_score",
            "flashlight", "volume", "brightness", "widget")) {
            assertEquals(
                key, ActivityStores.Store.STATUS,
                ActivityStores.storeFor(key, isOngoing = false)
            )
        }
        assertEquals(
            ActivityStores.Store.NOTIFICATION,
            ActivityStores.storeFor("gravl", isOngoing = false)
        )
    }

    @Test fun reclassificationMovesBetweenStores() {
        // Same notification becomes ongoing (upload starts): moves to
        // status store, leaving no stale copy behind.
        var (status, notif) = ActivityStores.upsert(
            emptyMap(), emptyMap(), "notif_wa", "wa",
            ActivityStores.storeFor("gravl", isOngoing = false)
        )
        val moved = ActivityStores.upsert(
            status, notif, "notif_wa", "wa",
            ActivityStores.storeFor("gravl", isOngoing = true)
        )
        status = moved.first; notif = moved.second
        assertEquals(setOf("notif_wa"), status.keys)
        assertTrue(notif.isEmpty())
    }

    @Test fun groupSummaryCreatesAndRemovesNothing() {
        // Summary handling is a filter in the listener (skip creation);
        // at store level nothing is upserted or removed for it.
        val status = mapOf("charging" to "charging")
        val notif = emptyMap<String, String>()
        assertEquals("charging", ActivityStores.fallbackId(
            status.keys.toList(), notif.keys.toList()))
    }
}

class PanelGateTest {
    @Test fun keywordsMatchClassNamesAndText() {
        assertTrue(PanelGate.isPanelWindow("android.widget.VolumePanel"))
        assertTrue(PanelGate.isPanelWindow("com.android.systemui.ScreenRecordingControls"))
        assertTrue(PanelGate.isPanelWindow("SomeWindow", listOf("Screen recording")))
        assertFalse(PanelGate.isPanelWindow("com.whatsapp.Conversation"))
        assertFalse(PanelGate.isPanelWindow(null))
    }

    @Test fun gateAutoClearsOnTimeout() {
        assertTrue(PanelGate.isActive(setAtMs = 1000, nowMs = 3999))
        assertFalse(PanelGate.isActive(setAtMs = 1000, nowMs = 4000))
        assertFalse(PanelGate.isActive(setAtMs = 0, nowMs = 1000))
    }
}

class AttachLogicTest {
    @Test fun staleDetachedViewRecreates() {
        assertEquals(
            AttachLogic.Decision.RECREATE,
            AttachLogic.decide(
                hasView = true, viewAttached = false,
                preferredType = 2032, windowTypeUsed = 2032,
                forceRecreate = false
            )
        )
    }

    @Test fun preferredNullClearsStaleRefs() {
        assertEquals(
            AttachLogic.Decision.CLEAR_AND_WAIT,
            AttachLogic.decide(
                hasView = true, viewAttached = false,
                preferredType = null, windowTypeUsed = 2032,
                forceRecreate = true
            )
        )
    }

    @Test fun healthyAttachedViewReusesUnlessForced() {
        assertEquals(
            AttachLogic.Decision.REUSE,
            AttachLogic.decide(true, true, 2032, 2032, forceRecreate = false)
        )
        assertEquals(
            AttachLogic.Decision.RECREATE,
            AttachLogic.decide(true, true, 2032, 2032, forceRecreate = true)
        )
        assertEquals(
            AttachLogic.Decision.RECREATE,
            AttachLogic.decide(true, true, 2032, 2038, forceRecreate = false)
        )
        assertEquals(
            AttachLogic.Decision.RECREATE,
            AttachLogic.decide(false, false, 2038, null, forceRecreate = false)
        )
    }
}

class StackLayoutTest {
    @Test fun chargingTopRecordingBelowBothFull() {
        // reference stack: charging 155 full + recording 135 full.
        val flags = StackLayout.condensedFlags(
            fullHeightsDp = listOf(155, 135),
            condensedHeightsDp = listOf(118, 104),
            capDp = 650f, gapDp = 11f
        )
        assertEquals(listOf(false, false), flags)
    }

    @Test fun beyondThreeCondensedAndCapCondensesBottomUp() {
        val flags = StackLayout.condensedFlags(
            fullHeightsDp = listOf(155, 155, 135, 196, 235),
            condensedHeightsDp = listOf(118, 155, 104, 104, 168),
            capDp = 500f, gapDp = 11f
        )
        assertFalse(flags[0]) // top always full
        assertTrue(flags[3])
        assertTrue(flags[4])
        // Total fits the cap after bottom-up condensing.
        val full = listOf(155, 155, 135, 196, 235)
        val cond = listOf(118, 155, 104, 104, 168)
        var total = 11f * 4
        for (i in flags.indices) total += if (flags[i]) cond[i] else full[i]
        assertTrue(total <= 500f || flags.drop(1).all { it })
    }
}

class ClockFormatTest {
    @Test fun stopwatchAlwaysHms() {
        assertEquals("00:00:08", ClockFormat.hms(8))
        assertEquals("00:04:05", ClockFormat.normaliseHms("04:05"))
        assertEquals("01:02:03", ClockFormat.normaliseHms("1:02:03"))
        assertEquals("00:00:08", ClockFormat.normaliseHms("00:00:08"))
        assertEquals("00:00:00", ClockFormat.normaliseHms("junk"))
        assertEquals("00:00:00", ClockFormat.normaliseHms(""))
    }
}

class PerimeterArcTest {
    @Test fun sweepEqualsBatteryPercent() {
        assertEquals(0.77f, PerimeterArc.fraction(77), 0.001f)
        assertEquals(0f, PerimeterArc.fraction(-5), 0.001f)
        assertEquals(1f, PerimeterArc.fraction(140), 0.001f)
    }
}

class ChargingColoursTest {
    @Test fun pillBandsExactThresholds() {
        assertEquals(0xFFFF2D55.toInt(), ChargingColours.pillTintArgb(0))
        assertEquals(0xFFFF2D55.toInt(), ChargingColours.pillTintArgb(19))
        assertEquals(0xFFFFC107.toInt(), ChargingColours.pillTintArgb(20))
        assertEquals(0xFFFFC107.toInt(), ChargingColours.pillTintArgb(50))
        assertEquals(0xFF22E570.toInt(), ChargingColours.pillTintArgb(51))
        assertEquals(0xFF22E570.toInt(), ChargingColours.pillTintArgb(100))
    }

    @Test fun bandPalettesExact() {
        for (p in listOf(0, 15, 19)) {
            val pal = ChargingColours.liquidPalette(p)
            assertEquals(0xFFFF2D55.toInt(), pal.main)
            assertEquals(0xFFFF5252.toInt(), pal.topGlow)
            assertEquals(0xFF8E0000.toInt(), pal.deep)
        }
        for (p in listOf(20, 30, 50)) {
            val pal = ChargingColours.liquidPalette(p)
            assertEquals(0xFFFFC107.toInt(), pal.main)
            assertEquals(0xFFFFD54F.toInt(), pal.topGlow)
            assertEquals(0xFFE65100.toInt(), pal.deep)
        }
        // Regression: 54/55% was yellow-olive in card.
        for (p in listOf(51, 54, 55, 77, 100)) {
            val pal = ChargingColours.liquidPalette(p)
            assertEquals(0xFF22E570.toInt(), pal.main)
            assertEquals(0xFFB9F6CA.toInt(), pal.topGlow)
            assertEquals(0xFF004D40.toInt(), pal.deep)
        }
    }

    @Test fun pillAndCardAlwaysSameColourGroup() {
        for (p in 0..100) {
            assertEquals(
                ChargingColours.pillTintArgb(p),
                ChargingColours.liquidPalette(p).main
            )
        }
        assertEquals(ChargingColours.liquidPalette(0), ChargingColours.liquidPalette(19))
        assertEquals(ChargingColours.liquidPalette(20), ChargingColours.liquidPalette(50))
        assertEquals(ChargingColours.liquidPalette(51), ChargingColours.liquidPalette(100))
        assertTrue(
            ChargingColours.liquidPalette(19).main !=
                ChargingColours.liquidPalette(20).main
        )
        assertTrue(
            ChargingColours.liquidPalette(50).main !=
                ChargingColours.liquidPalette(51).main
        )
        assertEquals(ChargingColours.liquidPalette(0), ChargingColours.liquidPalette(-5))
        assertEquals(ChargingColours.liquidPalette(100), ChargingColours.liquidPalette(140))
    }

}

class DiagLogHashTest {
    // QA defect 2026-12-14: raw card ids embed sbn.key, whose tag can
    // identify a chat. Log formatting must only ever emit the hash.
    private val rawId = "notif_0|com.whatsapp|123|chat-identifier-98765|10123"

    @Test fun idHashIsShortSha256HexAndHidesRawId() {
        val hash = DiagLog.idHash(rawId)
        assertEquals(12, hash.length)
        assertTrue(hash.all { it in '0'..'9' || it in 'a'..'f' })
        assertFalse(hash.contains("whatsapp"))
        assertFalse(hash.contains("chat-identifier"))
        // Deterministic (same card correlates across log lines)...
        assertEquals(hash, DiagLog.idHash(rawId))
        // ...but distinct ids hash distinctly.
        assertTrue(hash != DiagLog.idHash(rawId + "x"))
        assertEquals("null", DiagLog.idHash(null))
    }

    @Test fun logFormattingNeverContainsRawId() {
        val line = "auto-hide fire ${DiagLog.idField(rawId)} " +
            "status=${DiagLog.idsHash(listOf(rawId, "charging"))} " +
            "current=${DiagLog.idHash(rawId)}"
        assertFalse(line.contains(rawId))
        assertFalse(line.contains("chat-identifier"))
        assertFalse(line.contains("com.whatsapp"))
        assertTrue(line.contains("id=${DiagLog.idHash(rawId)}"))
        assertEquals("[]", DiagLog.idsHash(emptyList()))
    }
}


class PillRotationTest {
    // Regression 2026-12-14: music+torch+charging, swipe-left
    // cycled music<->torch and charging was unreachable.
    @Test fun threeStatusPillsRotateThroughChargingForward() {
        val ids = listOf("media", "flashlight", "charging")
        var cur: String? = "media"
        val seen = mutableListOf<String?>()
        repeat(3) { cur = PillRotation.nextId(ids, cur, +1); seen += cur }
        assertEquals(listOf("flashlight", "charging", "media"), seen)
    }

    @Test fun backwardRotationWrapsAndReversesForward() {
        val ids = listOf("media", "flashlight", "charging")
        var cur: String? = "media"
        val seen = mutableListOf<String?>()
        repeat(3) { cur = PillRotation.nextId(ids, cur, -1); seen += cur }
        assertEquals(listOf("charging", "flashlight", "media"), seen)
        // Forward then back returns to start, including across the wrap.
        assertEquals("media", PillRotation.nextId(ids,
            PillRotation.nextId(ids, "media", +1), -1))
        assertEquals("charging", PillRotation.nextId(ids,
            PillRotation.nextId(ids, "charging", +1), -1))
    }

    @Test fun fourPillsIncludingNotificationAllReachableBothWays() {
        val ids = listOf("media", "notif_wa", "flashlight", "charging")
        var cur: String? = "media"
        val fwd = mutableListOf<String?>()
        repeat(4) { cur = PillRotation.nextId(ids, cur, +1); fwd += cur }
        assertEquals(listOf("notif_wa", "flashlight", "charging", "media"), fwd)
        val back = mutableListOf<String?>()
        repeat(4) { cur = PillRotation.nextId(ids, cur, -1); back += cur }
        assertEquals(listOf("charging", "flashlight", "notif_wa", "media"), back)
    }

    @Test fun removalOfNonCurrentAndCurrentFallbackThenSwipe() {
        // Torch (non-current) removed: media<->charging both ways.
        val two = listOf("media", "charging")
        assertEquals("charging", PillRotation.nextId(two, "media", +1))
        assertEquals("media", PillRotation.nextId(two, "charging", +1))
        assertEquals("charging", PillRotation.nextId(two, "media", -1))
        // Current removed -> caller fallback re-points to highest-priority
        // status (media); next swipe must still reach charging.
        assertEquals("charging", PillRotation.nextId(two, "media", +1))
        // Notification shown then expired -> sole status pill remains.
        assertEquals("charging",
            PillRotation.nextId(listOf("charging"), "charging", +1))
    }

    @Test fun staleCurrentAndDegenerateLists() {
        val ids = listOf("media", "flashlight", "charging")
        assertEquals("media", PillRotation.nextId(ids, "gone", +1))
        assertEquals("charging", PillRotation.nextId(ids, "gone", -1))
        assertEquals("media", PillRotation.nextId(ids, null, +1))
        assertNull(PillRotation.nextId(emptyList(), null, +1))
        assertEquals("charging",
            PillRotation.nextId(listOf("charging"), "charging", -1))
        assertEquals("flashlight", PillRotation.nextId(ids, "flashlight", 0))
    }
}

class TorchLevelsTest {
    // v4.2.1 torch report §3.2/§6.8: ceil thresholds, level->percent
    // always a real level (max=4 -> 25/50/75/100), never level 0.
    @Test fun ceilMappingAndRealLevelPercents() {
        assertEquals(1, TorchLevels.levelForFraction(0f, 4))
        assertEquals(1, TorchLevels.levelForFraction(0.01f, 4))
        assertEquals(1, TorchLevels.levelForFraction(0.25f, 4))
        assertEquals(2, TorchLevels.levelForFraction(0.26f, 4))
        assertEquals(3, TorchLevels.levelForFraction(0.62f, 4))
        assertEquals(4, TorchLevels.levelForFraction(1f, 4))
        assertEquals(4, TorchLevels.levelForFraction(2f, 4))
        assertEquals(25, TorchLevels.percentForLevel(1, 4))
        assertEquals(50, TorchLevels.percentForLevel(2, 4))
        assertEquals(75, TorchLevels.percentForLevel(3, 4))
        assertEquals(100, TorchLevels.percentForLevel(4, 4))
        assertEquals(0.25f, TorchLevels.fractionForLevel(1, 4), 0.001f)
        assertEquals(1, TorchLevels.levelForFraction(0.5f, 1))
        assertEquals(100, TorchLevels.percentForLevel(1, 1))
        // N=5 (user panel count): 20/40/60/80/100.
        assertEquals(20, TorchLevels.percentForLevel(1, 5))
        assertEquals(40, TorchLevels.percentForLevel(2, 5))
        assertEquals(60, TorchLevels.percentForLevel(3, 5))
        assertEquals(80, TorchLevels.percentForLevel(4, 5))
        assertEquals(100, TorchLevels.percentForLevel(5, 5))
        assertEquals(1, TorchLevels.levelForFraction(0.01f, 5))
        assertEquals(5, TorchLevels.levelForFraction(1f, 5))
    }
}

class NotificationGateTest {
    // v4.2.1 second pass: never-set = ON/all apps; explicit respected.
    @Test fun neverSetAllowsEveryApp() {
        assertTrue(NotificationGate.appAllowed(false, emptySet(), "com.whatsapp"))
        assertTrue(NotificationGate.appAllowed(false, emptySet(), "com.new.app"))
    }

    @Test fun configuredEmptyAllowsNone() {
        assertFalse(NotificationGate.appAllowed(true, emptySet(), "com.whatsapp"))
    }

    @Test fun configuredSetAllowsMembersOnly() {
        val set = setOf("com.whatsapp")
        assertTrue(NotificationGate.appAllowed(true, set, "com.whatsapp"))
        assertFalse(NotificationGate.appAllowed(true, set, "com.telegram"))
    }

    @Test fun materialiseFirstToggleOffIsAllButOne() {
        val all = listOf("a", "b", "c")
        assertEquals(
            setOf("a", "c"),
            NotificationGate.materialiseToggle(false, emptySet(), all, "b")
        )
        // Configured toggle flips membership only.
        assertEquals(
            setOf("a", "b", "c"),
            NotificationGate.materialiseToggle(true, setOf("a", "c"), all, "b")
        )
    }

    @Test fun disableAllFromUnconfiguredEndsEmptyConfigured() {
        val all = listOf("a", "b", "c")
        val off = NotificationGate.setAll(false, emptySet(), all, enable = false)
        assertEquals(emptySet<String>(), off)
        // …and that empty set, once stored (configured), allows none.
        assertFalse(NotificationGate.appAllowed(true, off, "a"))
        assertEquals(
            setOf("a", "b", "c"),
            NotificationGate.setAll(true, emptySet(), all, enable = true)
        )
    }

    @Test fun importanceFallbacks() {
        // Missing ranking (-1000) must not read as silent: DEFAULT passes.
        val missing = NotificationGate.importance(false, -1000, null)
        assertEquals(3, missing.value)
        assertEquals("default", missing.source)
        // Channel LOW filters.
        val low = NotificationGate.importance(false, -1000, 2)
        assertEquals(2, low.value)
        assertEquals("channel", low.source)
        // Real ranking wins.
        val high = NotificationGate.importance(true, 4, 2)
        assertEquals(4, high.value)
        assertEquals("ranking", high.source)
        // Found but UNSPECIFIED still falls back.
        assertEquals(3, NotificationGate.importance(true, -1000, null).value)
        // Out-of-range channel ignored.
        assertEquals(3, NotificationGate.importance(false, -1000, 9).value)
    }

    @Test fun replayStaleSkippedOngoingShown() {
        val now = 1_000_000L
        // Old transient replay: stale.
        assertFalse(NotificationGate.replayAllowed(false, false, now - 60_000, now, 5))
        // Fresh transient replay inside the window: shown.
        assertTrue(NotificationGate.replayAllowed(false, false, now - 2_000, now, 5))
        // Ongoing replay always shown (order tracking survives rebind).
        assertTrue(NotificationGate.replayAllowed(false, true, now - 3_600_000, now, 5))
        // New posts always shown.
        assertTrue(NotificationGate.replayAllowed(true, false, now - 3_600_000, now, 5))
    }

    @Test fun decisionReasonsInGateOrder() {
        fun decide(
            enabled: Boolean = true, gravl: Boolean = true,
            configured: Boolean = false, apps: Set<String> = emptySet(),
            summary: Boolean = false, ambient: Boolean = false,
            importance: Int = 4, ongoingService: Boolean = false,
            replayOk: Boolean = true
        ) = NotificationGate.decision(
            enabled, gravl, configured, apps, "com.whatsapp",
            summary, ambient, importance, ongoingService, replayOk
        )
        assertEquals("shown", decide())
        assertEquals("notifications_off", decide(enabled = false))
        assertEquals("gravl_off", decide(gravl = false))
        assertEquals("app_not_allowed", decide(configured = true))
        assertEquals("group_summary", decide(summary = true))
        assertEquals("ambient", decide(ambient = true))
        assertEquals("importance_2", decide(importance = 2))
        assertEquals("ongoing_service", decide(ongoingService = true))
        assertEquals("replay_stale", decide(replayOk = false))
    }
}

class HeadsUpLogicTest {
    @Test fun desiredNeedsAllThree() {
        assertTrue(HeadsUpLogic.desired(true, true, true))
        assertFalse(HeadsUpLogic.desired(false, true, true))
        assertFalse(HeadsUpLogic.desired(true, false, true))
        assertFalse(HeadsUpLogic.desired(true, true, false))
    }

    @Test fun applyAndRestoreDecisions() {
        assertEquals(
            HeadsUpLogic.Apply.WRITE_ZERO,
            HeadsUpLogic.applyDecision(null, appliedByUs = false)
        )
        assertEquals(
            HeadsUpLogic.Apply.WRITE_ZERO,
            HeadsUpLogic.applyDecision(1, appliedByUs = false)
        )
        assertEquals(
            HeadsUpLogic.Apply.ALREADY_OURS,
            HeadsUpLogic.applyDecision(0, appliedByUs = true)
        )
        // Externally blocked: never claim it, never restore it to 1.
        assertEquals(
            HeadsUpLogic.Apply.EXTERNALLY_BLOCKED,
            HeadsUpLogic.applyDecision(0, appliedByUs = false)
        )
        assertEquals(
            HeadsUpLogic.Restore.RESTORE_ORIGINAL,
            HeadsUpLogic.restoreDecision(0, appliedByUs = true)
        )
        assertEquals(
            HeadsUpLogic.Restore.NOT_OURS,
            HeadsUpLogic.restoreDecision(0, appliedByUs = false)
        )
        assertEquals(
            HeadsUpLogic.Restore.CHANGED_UNDER_US,
            HeadsUpLogic.restoreDecision(1, appliedByUs = true)
        )
    }
}


class SwipeDismissLogicTest {
    private fun decide(
        offset: Float, velocity: Float = 0f, width: Float = 360f,
        dismissible: Boolean = true
    ) = SwipeDismissLogic.decide(offset, velocity, width, dismissible)

    @Test fun distanceThresholdBothSigns() {
        // Threshold = 0.35*360 = 126dp.
        for (o in listOf(0f, 40f, 125f, -40f, -125f)) {
            assertEquals(SwipeDismissLogic.Release.SPRING_BACK, decide(o))
        }
        assertEquals(SwipeDismissLogic.Release.DISMISS_RIGHT, decide(126f))
        assertEquals(SwipeDismissLogic.Release.DISMISS_RIGHT, decide(360f))
        assertEquals(SwipeDismissLogic.Release.DISMISS_LEFT, decide(-126f))
        assertEquals(SwipeDismissLogic.Release.DISMISS_LEFT, decide(-200f))
        // Scales with width.
        assertEquals(SwipeDismissLogic.Release.SPRING_BACK, decide(111f, width = 320f))
        assertEquals(SwipeDismissLogic.Release.DISMISS_RIGHT, decide(112f, width = 320f))
        assertEquals(
            SwipeDismissLogic.Release.DISMISS_RIGHT, decide(134.4f, width = 384f)
        )
    }

    @Test fun flingAndCounterFling() {
        assertEquals(
            SwipeDismissLogic.Release.DISMISS_RIGHT, decide(45f, 900f)
        )
        assertEquals(SwipeDismissLogic.Release.SPRING_BACK, decide(45f, 700f))
        assertEquals(SwipeDismissLogic.Release.SPRING_BACK, decide(30f, 2000f))
        assertEquals(
            SwipeDismissLogic.Release.DISMISS_LEFT, decide(-45f, -900f)
        )
        // Counter-fling cancels even past distance threshold.
        assertEquals(SwipeDismissLogic.Release.SPRING_BACK, decide(200f, -900f))
        assertEquals(
            SwipeDismissLogic.Release.DISMISS_RIGHT, decide(200f, -300f)
        )
    }

    @Test fun nonDismissibleAndDegenerate() {
        assertEquals(
            SwipeDismissLogic.Release.SPRING_BACK,
            decide(360f, 2000f, dismissible = false)
        )
        assertEquals(SwipeDismissLogic.Release.SPRING_BACK, decide(200f, width = 0f))
        assertEquals(SwipeDismissLogic.Release.SPRING_BACK, decide(200f, width = -5f))
    }

    @Test fun dragAlphaCurve() {
        assertEquals(1f, SwipeDismissLogic.dragAlpha(0f, 360f), 0.001f)
        assertEquals(0.8425f, SwipeDismissLogic.dragAlpha(126f, 360f), 0.001f)
        assertEquals(0.55f, SwipeDismissLogic.dragAlpha(360f, 360f), 0.001f)
        assertEquals(0.55f, SwipeDismissLogic.dragAlpha(720f, 360f), 0.001f)
        assertEquals(
            SwipeDismissLogic.dragAlpha(100f, 360f),
            SwipeDismissLogic.dragAlpha(-100f, 360f), 0.001f
        )
    }

    @Test fun dismissibleMatrix() {
        fun d(
            inNotif: Boolean = true, type: String = "gravl",
            ongoing: Boolean = false, preview: Boolean = false,
            call: Boolean = false, sbn: Boolean = true,
            clearable: Boolean = true, sheet: Boolean = false,
            replying: Boolean = false
        ) = SwipeDismissLogic.isDismissible(
            inNotif, type, ongoing, preview, call, sbn, clearable, sheet, replying
        )
        assertTrue(d())
        assertFalse(d(inNotif = false))
        assertFalse(d(ongoing = true))
        assertFalse(d(preview = true))
        assertFalse(d(call = true))
        assertFalse(d(sbn = false))
        assertFalse(d(clearable = false))
        assertFalse(d(sheet = true))
        assertFalse(d(replying = true))
        for (type in listOf(
            "media", "charging", "flashlight", "clock", "voice_recorder",
            "navigation", "progress_indication", "sports_score",
            "volume", "brightness", "widget"
        )) assertFalse(d(type = type))
        // Slider cards: no drag modifier.
        assertTrue(SwipeDismissLogic.hasSlider("media", false))
        assertTrue(SwipeDismissLogic.hasSlider("flashlight", true))
        assertFalse(SwipeDismissLogic.hasSlider("flashlight", false))
        assertFalse(SwipeDismissLogic.hasSlider("charging", false))
    }

    @Test fun nextCurrentIdRules() {
        val ids = listOf("a", "b", "charging")
        assertEquals("b", SwipeDismissLogic.nextCurrentId(ids, "a", "a"))
        assertEquals("a", SwipeDismissLogic.nextCurrentId(ids, "b", "a"))
        assertEquals(
            "b", SwipeDismissLogic.nextCurrentId(ids, "charging", "charging")
        )
        assertNull(SwipeDismissLogic.nextCurrentId(listOf("a"), "a", "a"))
        assertEquals("a", SwipeDismissLogic.nextCurrentId(ids, "gone", "a"))
    }

    @Test fun resistedOffsetAsymptote() {
        // Rubber-band cap ~0.26*112 = 29dp.
        val cap = PillGestureReducer.resistedOffset(10000f, 112f)
        assertTrue(cap in 28f..29.2f)
        assertTrue(PillGestureReducer.resistedOffset(-10000f, 112f) in -29.2f..-28f)
    }
}

class ActionMatchTest {
    @Test fun semanticFirstThenLabel() {
        assertEquals(
            ActionMatch.Kind.REPLY, ActionMatch.classify("Whatever", 1)
        )
        assertEquals(
            ActionMatch.Kind.DELETE, ActionMatch.classify("Whatever", 4)
        )
        assertEquals(
            ActionMatch.Kind.ANSWER, ActionMatch.classify("Whatever", 10)
        )
        assertEquals(ActionMatch.Kind.PAUSE, ActionMatch.classify("Pause"))
        assertEquals(ActionMatch.Kind.RESUME, ActionMatch.classify("Resume"))
        assertEquals(ActionMatch.Kind.RESET, ActionMatch.classify("Reset"))
        assertEquals(ActionMatch.Kind.LAP, ActionMatch.classify("Lap"))
        assertEquals(ActionMatch.Kind.DISMISS, ActionMatch.classify("Dismiss"))
        assertEquals(ActionMatch.Kind.ADD_MINUTE, ActionMatch.classify("+1 min"))
        assertEquals(
            ActionMatch.Kind.EXIT, ActionMatch.classify("Exit navigation")
        )
        assertEquals(ActionMatch.Kind.DECLINE, ActionMatch.classify("Decline"))
        assertEquals(ActionMatch.Kind.OTHER, ActionMatch.classify("Mark as read"))
    }
}

class ClockTimeLogicTest {
    @Test fun chronometerWhenBaseElapsed() {
        val now = 1_000_000L
        // Stopwatch started 65s ago: when = start wall time.
        assertEquals(
            "00:01:05",
            ClockTimeLogic.display(
                isTimer = false, showChronometer = true, countDown = false,
                whenMs = now - 65_000, pausedElapsedMs = 0,
                fallbackText = "", nowWallMs = now
            )
        )
        // Timer ending in 90s.
        assertEquals(
            "01:30",
            ClockTimeLogic.display(
                isTimer = true, showChronometer = true, countDown = true,
                whenMs = now + 90_000, pausedElapsedMs = 0,
                fallbackText = "", nowWallMs = now
            )
        )
    }

    @Test fun pausedFreezesAndBlankNeverRenders() {
        assertEquals(
            "00:00:18",
            ClockTimeLogic.display(
                isTimer = false, showChronometer = false, countDown = false,
                whenMs = 0, pausedElapsedMs = 18_000,
                fallbackText = "", nowWallMs = 999_999
            )
        )
        assertEquals(
            "00:00:00",
            ClockTimeLogic.display(
                isTimer = false, showChronometer = false, countDown = false,
                whenMs = 0, pausedElapsedMs = 0,
                fallbackText = "", nowWallMs = 999_999
            )
        )
        assertEquals(
            "00:00",
            ClockTimeLogic.display(
                isTimer = true, showChronometer = false, countDown = true,
                whenMs = 0, pausedElapsedMs = 0,
                fallbackText = "junk", nowWallMs = 999_999
)
        )
        assertTrue(
            ClockTimeLogic.isPaused(
                listOf(ActionMatch.Kind.RESUME, ActionMatch.Kind.RESET)
            )
        )
        assertFalse(
            ClockTimeLogic.isPaused(
                listOf(ActionMatch.Kind.PAUSE, ActionMatch.Kind.RESET)
            )
        )
    }
}

class TorchRouteLogicTest {
    @Test fun ladderDecisions() {
        assertEquals(
            TorchRouteLogic.Route.PUBLIC,
            TorchRouteLogic.initialRoute(
                4, TorchRouteLogic.Route.UNPROBED, false
            )
        )
        assertEquals(
            TorchRouteLogic.Route.SHELL_API,
            TorchRouteLogic.initialRoute(
                1, TorchRouteLogic.Route.SHELL_API, true
            )
        )
        // Stale version cache re-probes.
        assertEquals(
            TorchRouteLogic.Route.UNPROBED,
            TorchRouteLogic.initialRoute(
                1, TorchRouteLogic.Route.SHELL_API, false
            )
        )
        assertEquals(
            TorchRouteLogic.Route.APP_UNADVERTISED,
            TorchRouteLogic.afterAttempt(true, false, true)
        )
        assertEquals(
            TorchRouteLogic.Route.SHELL_API,
            TorchRouteLogic.afterAttempt(false, true, true)
        )
        assertEquals(
            TorchRouteLogic.Route.NONE,
            TorchRouteLogic.afterAttempt(false, false, true)
        )
        // Shizuku off: never cache NONE.
        assertEquals(
            TorchRouteLogic.Route.UNPROBED,
            TorchRouteLogic.afterAttempt(false, false, false)
        )
        assertTrue(TorchRouteLogic.sliderInteractive(TorchRouteLogic.Route.UNPROBED))
        assertFalse(TorchRouteLogic.sliderInteractive(TorchRouteLogic.Route.NONE))
        assertFalse(TorchRouteLogic.percentHonest(TorchRouteLogic.Route.UNPROBED))
        assertEquals(
            5, TorchRouteLogic.effectiveN(
                TorchRouteLogic.Route.APP_UNADVERTISED, 1, 0
            )
        )
        assertEquals(
            4, TorchRouteLogic.effectiveN(TorchRouteLogic.Route.PUBLIC, 4, 0)
        )
    }
}

class HeadsUpReconcileTest {
    @Test fun desiredUnappliedSelfHeals() {
        // Reboot reset value to 1, appliedByUs still true: repair.
        assertEquals(
            HeadsUpLogic.Reconcile.DRIFT_REPAIR,
            HeadsUpLogic.reconcileDecision(
                desired = true, appliedByUs = true, current = 1,
                mechanismAvailable = true, msSinceLastAttempt = 999_999,
                throttleMs = 60_000, force = false
            )
        )
        // Never applied, explicit toggle set: still applies (no dead state).
        assertEquals(
            HeadsUpLogic.Reconcile.APPLY,
            HeadsUpLogic.reconcileDecision(
                desired = true, appliedByUs = false, current = null,
                mechanismAvailable = true, msSinceLastAttempt = 999_999,
                throttleMs = 60_000, force = false
            )
        )
        // No mechanism: wait, don't fake.
        assertEquals(
            HeadsUpLogic.Reconcile.WAIT,
            HeadsUpLogic.reconcileDecision(
                desired = true, appliedByUs = false, current = 1,
                mechanismAvailable = false, msSinceLastAttempt = 999_999,
                throttleMs = 60_000, force = false
            )
        )
        // Settled: nothing.
        assertEquals(
            HeadsUpLogic.Reconcile.NONE,
            HeadsUpLogic.reconcileDecision(
                desired = true, appliedByUs = true, current = 0,
                mechanismAvailable = true, msSinceLastAttempt = 0,
                throttleMs = 60_000, force = false
            )
        )
        // Explicit OFF restores.
        assertEquals(
            HeadsUpLogic.Reconcile.RESTORE,
            HeadsUpLogic.reconcileDecision(
                desired = false, appliedByUs = true, current = 0,
                mechanismAvailable = true, msSinceLastAttempt = 999_999,
                throttleMs = 60_000, force = false
            )
        )
    }
}

class MediaArtLogicTest {
    @Test
    fun placeholderDiscDetected() {
        // Grey rings on near-black: monochrome, dark uniform corners.
        val px = IntArray(16 * 16) { i ->
            val x = i % 16; val y = i / 16
            val d = kotlin.math.abs(x - 8) + kotlin.math.abs(y - 8)
            if (d % 3 == 0) 0xFF9D9D9D.toInt() else 0xFF0A0F13.toInt()
        }
        // corners are dark ring colour in this synthetic; force corners
        px[0] = 0xFF0A0F13.toInt(); px[15] = 0xFF0A0F13.toInt()
        px[15 * 16] = 0xFF0A0F13.toInt(); px[16 * 16 - 1] = 0xFF0A0F13.toInt()
        assertTrue(MediaArtLogic.isPlaceholder(px))
    }

    @Test
    fun colourfulArtNotPlaceholder() {
        val px = IntArray(16 * 16) { 0xFFB03030.toInt() }
        assertFalse(MediaArtLogic.isPlaceholder(px))
    }

    @Test
    fun bandColoursThreeBandsLegible() {
        val px = IntArray(12 * 12) { i ->
            when {
                i < 4 * 12 -> 0xFF5B3010.toInt()
                i < 8 * 12 -> 0xFF6B6B40.toInt()
                else -> 0xFF7A8160.toInt()
            }
        }
        val bands = MediaArtLogic.bandColours(px, playing = true)
        assertEquals(3, bands.size)
        // Top band stays brownish (r > g > b), never pure black/white.
        val top = bands[0]
        val r = (top shr 16) and 0xFF
        val g = (top shr 8) and 0xFF
        val b = top and 0xFF
        assertTrue(r > g && g > b)
        assertTrue(r in 40..220)
    }

    @Test
    fun nearWhiteArtDarkenedForWhiteText() {
        val px = IntArray(12 * 12) { 0xFFF5F5F5.toInt() }
        val bands = MediaArtLogic.bandColours(px, playing = true)
        val lum = ((bands[0] shr 16) and 0xFF) / 255.0
        assertTrue(lum < 0.92)
    }
}

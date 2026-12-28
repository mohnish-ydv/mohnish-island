package com.mohnish.island

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Static-object composition (pakdam-pakdai fix):
 * object pinned right at a constant position in both
 * the 312x55 big pill and the 136x41 collapsed pill,
 * pet left/travelling, no whole-scene pan.
 */
class PetCompositionTest {

    private fun enabledSpecs() =
        PetStoryRegistry.allSpecs.filter {
            it.alertId in PetStoryRegistry.ENABLED_ALERTS
        }

    private fun assetOf(spec: PetStorySpec): String =
        when (val s = spec.source) {
            is PetStorySource.Frames -> s.assetDir
            is PetStorySource.Procedural -> s.assetDir
            null -> ""
        }

    private fun frameSize(spec: PetStorySpec) =
        (spec.source as? PetStorySource.Frames)?.let {
            it.frameWidthPx to it.frameHeightPx
        } ?: (680 to 168)

    @Test fun enabledAlerts_allHaveMeasuredAnchor() {
        assertTrue(enabledSpecs().isNotEmpty())
        for (spec in enabledSpecs()) {
            assertTrue(
                "${spec.alertId} anchor",
                PetComposition.hasAnchor(assetOf(spec)))
        }
        // OTP/payment/call never enter composition.
        for (id in listOf("otp", "payment", "call")) {
            assertTrue(id !in
                PetStoryRegistry.ENABLED_ALERTS)
        }
    }

    @Test fun objectPinnedRight_constantAcrossProgress() {
        for (spec in enabledSpecs()) {
            val (fw, fh) = frameSize(spec)
            val anchor = PetComposition.anchorFor(
                assetOf(spec), fw)
            for ((stageW, stageH) in listOf(
                312f to 55f, 136f to 41f)) {
                val layouts = listOf(0f, 0.25f, 0.5f,
                    0.75f, 1f).map { p ->
                    PetComposition.layout(
                        anchor, fw, fh, stageW, stageH, p)
                }
                val first = layouts.first()
                for (l in layouts) {
                    assertEquals(
                        "${spec.alertId} objectLeft " +
                            "$stageW",
                        first.objectLeftDp,
                        l.objectLeftDp, 0.001f)
                    assertEquals(
                        "${spec.alertId} objectRight",
                        first.objectRightDp,
                        l.objectRightDp, 0.001f)
                    assertEquals(first.scale, l.scale,
                        0.001f)
                    assertEquals(first.topDp, l.topDp,
                        0.001f)
                }
                // Object right edge at the pad, inside
                // the pill, object zone non-empty.
                val pad = if (stageW >= 200f) 16f else 10f
                assertEquals(stageW - pad,
                    first.objectRightDp, 0.001f)
                assertTrue(first.objectLeftDp <
                    first.objectRightDp)
                assertTrue(first.objectLeftDp > 0f)
            }
        }
    }

    @Test fun travel_petBringsItem_gapClosesToAdjacency() {
        for (dir in listOf(
            "piku_charging", "piku_app_uninstalled",
            "piku_usb_mounted")) {
            val fw = if (dir == "piku_usb_mounted")
                340 else 680
            val fh = if (fw == 340) 84 else 168
            val anchor = PetComposition.anchorFor(dir, fw)
            assertEquals(PetComposeMode.TRAVEL_SPLIT,
                anchor.mode)
            for ((stageW, stageH) in listOf(
                312f to 55f, 136f to 41f)) {
                val start = PetComposition.layout(
                    anchor, fw, fh, stageW, stageH, 0f)
                val mid = PetComposition.layout(
                    anchor, fw, fh, stageW, stageH, 0.5f)
                val end = PetComposition.layout(
                    anchor, fw, fh, stageW, stageH, 1f)
                // Pet starts at the left pad, travels
                // right, object never moves.
                val pad = if (stageW >= 200f) 16f else 10f
                assertEquals(pad, start.sceneLeftDp,
                    0.001f)
                assertTrue(mid.petCropLeftDp >
                    start.petCropLeftDp)
                assertTrue(end.petCropLeftDp >
                    mid.petCropLeftDp)
                assertTrue(start.gapDp > mid.gapDp)
                assertEquals(0f, end.gapDp, 0.001f)
                // Feather only while a real gap is open
                // (collapsed charging gap is ~1dp).
                assertEquals(start.gapDp > 10f,
                    start.featherSeam)
                assertTrue(!end.featherSeam)
                // Big pill: pet-layer travel is real
                // pill width. Collapsed: scene nearly
                // fills the pill, source stride carries
                // most travel; crop still only moves
                // right, object never moves.
                if (stageW >= 200f) assertTrue(
                    end.petCropLeftDp -
                        start.petCropLeftDp >
                        stageW * 0.25f)
                else assertTrue(end.petCropLeftDp >=
                    start.petCropLeftDp)
            }
        }
    }

    @Test fun anchored_sceneFixed_labelWingFree() {
        for (dir in listOf(
            "piku_media", "piku_clock_timer",
            "piku_clock_pomodoro",
            "piku_progress_indication",
            "piku_low_battery_20")) {
            val anchor = PetComposition.anchorFor(dir, 680)
            assertEquals(PetComposeMode.ANCHORED_SCENE,
                anchor.mode)
            val big = PetComposition.layout(
                anchor, 680, 168, 312f, 55f, 0.5f)
            // Pet left of object, scene right-anchored,
            // left wing wide enough for the label.
            assertTrue(big.sceneLeftDp <
                big.objectLeftDp)
            assertTrue(big.labelMaxWidthDp > 48f)
            val small = PetComposition.layout(
                anchor, 680, 168, 136f, 41f, 0.5f)
            assertTrue(small.sceneLeftDp >= 0f)
            assertTrue(small.objectRightDp <= 136f)
        }
    }

    @Test fun deliveryRide_pinRightmost_vehicleStatic() {
        for (dir in listOf(
            "piku_live_update_delivery",
            "piku_live_update_ride")) {
            val anchor = PetComposition.anchorFor(dir, 680)
            assertTrue(anchor.pinRightmost)
            // Source rightmost column shifts per frame;
            // pinned layout keeps the vehicle edge at
            // the same dp and moves the frame instead.
            val a = PetComposition.layout(
                anchor, 680, 168, 312f, 55f, 0f,
                rightmostPx = 611)
            val b = PetComposition.layout(
                anchor, 680, 168, 312f, 55f, 1f,
                rightmostPx = 649)
            assertEquals(a.objectRightDp,
                b.objectRightDp, 0.001f)
            assertTrue(b.frameLeftDp < a.frameLeftDp)
        }
        // Sports ball must move when kicked: no pin.
        assertTrue(!PetComposition.anchorFor(
            "piku_sports_score", 680).pinRightmost)
    }

    @Test fun posterSplit_objectStatic_petLayerOnly() {
        for (dir in listOf(
            "piku_clock_stopwatch", "piku_countdown",
            "piku_clock_pomodoro_break")) {
            val anchor = PetComposition.anchorFor(dir, 680)
            assertEquals(PetComposeMode.POSTER_SPLIT,
                anchor.mode)
            val l = PetComposition.layout(
                anchor, 680, 168, 312f, 55f, 1f)
            assertEquals(0f, l.gapDp, 0.001f)
            assertTrue(l.sceneLeftDp < l.objectLeftDp)
            assertTrue(l.labelMaxWidthDp > 48f)
        }
    }

    @Test fun wholeSceneFits_bothSizes_everyEnabledAlert() {
        // Owner 2026-12-27: full animation properly
        // shown in BOTH Max 312x55 and Mini 136x41 —
        // whole scene (pet travel + static object
        // right) inside the pill, readable pet height,
        // object pinned right, nothing cropped.
        for (spec in enabledSpecs()) {
            val (fw, fh) = frameSize(spec)
            val anchor = PetComposition.anchorFor(
                assetOf(spec), fw)
            for ((stageW, stageH) in listOf(
                312f to 55f, 136f to 41f)) {
                val pad = if (stageW >= 200f) 16f else 10f
                for (p in listOf(0f, 0.5f, 1f)) {
                    val l = PetComposition.layout(
                        anchor, fw, fh, stageW, stageH, p)
                    val tag = "${spec.alertId} " +
                        "${stageW}x$stageH p=$p"
                    // Scene left inside left pad,
                    // object right at right pad.
                    assertTrue("$tag sceneLeft " +
                        l.sceneLeftDp,
                        l.sceneLeftDp >= pad - 0.01f)
                    assertEquals("$tag objectRight",
                        stageW - pad, l.objectRightDp,
                        0.01f)
                    assertTrue("$tag object zone",
                        l.objectLeftDp in
                            pad..l.objectRightDp)
                    // Vertical: full frame height fits.
                    assertTrue("$tag top", l.topDp >= 0f)
                    assertTrue("$tag bottom",
                        l.topDp + fh * l.scale <=
                            stageH + 0.01f)
                    // Readable: scene height 47dp Max /
                    // 35dp Mini (pet ~41 / ~31dp tall).
                    assertEquals("$tag sceneH",
                        if (stageW >= 200f) 47f else 35f,
                        fh * l.scale, 0.01f)
                }
                // Travel: pet crop only moves right,
                // gap closes to exact adjacency.
                if (anchor.mode ==
                    PetComposeMode.TRAVEL_SPLIT) {
                    val a = PetComposition.layout(
                        anchor, fw, fh, stageW, stageH, 0f)
                    val b = PetComposition.layout(
                        anchor, fw, fh, stageW, stageH, 1f)
                    assertTrue("${spec.alertId} travel",
                        b.petCropLeftDp >=
                            a.petCropLeftDp)
                    assertEquals(0f, b.gapDp, 0.01f)
                    assertTrue(a.gapDp >= 0f)
                }
            }
        }
        // Charging Mini measured: scale 35/168, scene
        // 10.0..126.0, phone 95.4..126.0, pet ~30.8dp;
        // in-frame run carries travel (crop +1.0dp).
        val ch = PetComposition.anchorFor(
            "piku_charging", 680)
        val mini0 = PetComposition.layout(
            ch, 680, 168, 136f, 41f, 0f)
        val mini1 = PetComposition.layout(
            ch, 680, 168, 136f, 41f, 1f)
        assertEquals(35f / 168f, mini0.scale, 0.0001f)
        assertEquals(10f, mini0.sceneLeftDp, 0.01f)
        assertEquals(95.4f, mini0.objectLeftDp, 0.1f)
        assertEquals(126f, mini0.objectRightDp, 0.01f)
        assertEquals(1.0f,
            mini1.petCropLeftDp - mini0.petCropLeftDp,
            0.1f)
        assertTrue(148f * mini0.scale >= 30f)
        val max0 = PetComposition.layout(
            ch, 680, 168, 312f, 55f, 0f)
        assertEquals(16f, max0.sceneLeftDp, 0.01f)
        assertEquals(296f, max0.objectRightDp, 0.01f)
        assertTrue(148f * max0.scale >= 41f)
    }

    @Test fun narrowerStage_sceneShrinksToFit_notCropped() {
        // Width-fit cap: a calibrated stage narrower
        // than nominal shrinks the whole scene inside
        // the pads instead of clipping pet/object.
        val ch = PetComposition.anchorFor(
            "piku_charging", 680)
        val l = PetComposition.layout(
            ch, 680, 168, 110f, 41f, 0f)
        // Span 552px in 90dp usable -> scale 0.163.
        assertEquals(90f / 552f, l.scale, 0.0001f)
        assertEquals(10f, l.sceneLeftDp, 0.01f)
        assertEquals(100f, l.objectRightDp, 0.01f)
        assertTrue(l.topDp > 3f) // centred, not inset
        assertTrue(l.topDp + 168f * l.scale <= 41.01f)
        assertTrue(148f * l.scale >= 24f) // readable
        val end = PetComposition.layout(
            ch, 680, 168, 110f, 41f, 1f)
        // Run is in-frame at this width; crop window
        // need not move right. Object stays pinned.
        assertEquals(100f, end.objectRightDp, 0.01f)
        assertEquals(0f, end.gapDp, 0.01f)
    }

    @Test fun centreHole_miniAnchoredSceneWingFit_labelCapped() {
        // Centre dead x48..88 in the 136x41 Mini pill:
        // anchored/poster scenes (download, timer,
        // media, delivery, ride, sports, countdown...)
        // fit the right wing whole, label capped to
        // the left wing; travel object stays right.
        for (dir in listOf(
            "piku_media", "piku_clock_timer",
            "piku_progress_indication",
            "piku_live_update_delivery",
            "piku_live_update_ride",
            "piku_sports_score", "piku_countdown",
            "piku_clock_stopwatch",
            "piku_low_battery_20",
            "piku_headphones_connected")) {
            val fw = if (dir == "piku_headphones_connected")
                340 else 680
            val fh = if (fw == 340) 84 else 168
            val anchor = PetComposition.anchorFor(dir, fw)
            val l = PetComposition.layout(
                anchor, fw, fh, 136f, 41f, 0.5f,
                deadLeftDp = 48f, deadRightDp = 88f)
            assertTrue("$dir sceneLeft " + l.sceneLeftDp,
                l.sceneLeftDp >= 92f - 0.01f)
            assertTrue("$dir objectLeft",
                l.objectLeftDp >= 92f)
            assertEquals("$dir objectRight", 126f,
                l.objectRightDp, 0.01f)
            // Label box x12..48 max, still usable.
            assertTrue("$dir label " + l.labelMaxWidthDp,
                l.labelMaxWidthDp in 30f..36f)
            // Whole scene height fits the pill.
            assertTrue(l.topDp >= 0f)
            assertTrue(l.topDp + fh * l.scale <= 41.01f)
        }
        // Travel (charging): object in right wing,
        // height-fit kept (wing-fit pet unreadable).
        val ch = PetComposition.anchorFor(
            "piku_charging", 680)
        val t = PetComposition.layout(
            ch, 680, 168, 136f, 41f, 1f,
            deadLeftDp = 48f, deadRightDp = 88f)
        assertTrue(t.objectLeftDp >= 92f)
        assertEquals(35f / 168f, t.scale, 0.0001f)
        // Max pill: scene already right of the hole,
        // label capped at dead left x128 (box 16..128).
        val media = PetComposition.anchorFor(
            "piku_media", 680)
        val big = PetComposition.layout(
            media, 680, 168, 312f, 55f, 0.5f,
            deadLeftDp = 128f, deadRightDp = 168f)
        assertTrue(big.sceneLeftDp >= 168f)
        assertEquals(112f, big.labelMaxWidthDp, 0.01f)
        // No cutout: geometry exactly as before.
        val plain = PetComposition.layout(
            media, 680, 168, 136f, 41f, 0.5f)
        assertEquals(35f / 168f, plain.scale, 0.0001f)
        assertTrue(plain.labelMaxWidthDp > 36f)
    }
}

package com.mohnish.island

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Placement variants (ChatGPT verdict 2026-12-26):
 * Proposal 1 collapsed zones, FULL animation in Mini
 * (2026-12-27, no tail-only micro-action),
 * Proposal 2 conditional thin top-flush notch strip,
 * Story A unchanged. Selector switchable, default
 * Story A.
 */
class PetPlacementTest {

    @Test fun selector_defaultPureBlack_unknownFallsBack() {
        assertEquals(PetPlacement.PURE_BLACK,
            PetPlacement.fromKey(null))
        assertEquals(PetPlacement.PURE_BLACK,
            PetPlacement.fromKey("bogus"))
        assertEquals(PetPlacement.COLLAPSED,
            PetPlacement.fromKey("collapsed"))
        assertEquals(PetPlacement.NOTCH_STRIP,
            PetPlacement.fromKey("notch_strip"))
        assertEquals(4, PetPlacement.entries.size)
    }

    @Test fun collapsed_zonesSum136_visibleBand() {
        val g = PetPlacementGeometry
        // Cutout-safe wings (2026-12-27 screenshot:
        // centre hole hid bolt x41..65 + "36%" x70..):
        // 6 pad + 38 wing + 4 snug + 40 dead (x48..88)
        // + 4 snug + 38 wing + 6 pad = 136.
        assertEquals(136f,
            g.PAD_DP + g.WING_W_DP + g.GAP_DP +
                (g.DEAD_RIGHT_DP - g.DEAD_LEFT_DP) +
                g.GAP_DP + g.WING_W_DP + g.PAD_DP, 0.001f)
        assertEquals(6f, g.STAGE_LEFT_DP, 0f)
        // Bolt/album badge wholly in the left wing.
        assertEquals(26f, g.ALBUM_LEFT_DP, 0f)
        assertTrue(g.ALBUM_LEFT_DP + g.ALBUM_DP <=
            g.LEFT_WING_RIGHT_DP)
        assertTrue(g.ALBUM_LEFT_DP + g.ALBUM_DP <
            g.DEAD_LEFT_DP)
        // Value text wholly in the right wing.
        assertEquals(92f, g.TEXT_LEFT_DP, 0f)
        assertTrue(g.TEXT_LEFT_DP > g.DEAD_RIGHT_DP)
        assertEquals(130f,
            g.TEXT_LEFT_DP + g.TEXT_W_DP, 0.001f)
        assertTrue(g.TEXT_W_DP >= g.TEXT_MIN_W_DP)
        assertEquals(32f, g.STAGE_H_DP, 0f)
        // Visible Piku 28.2dp inside 25..29 band.
        assertTrue(g.collapsedVisiblePikuDp in 25f..29f)
        assertEquals(28.2f, g.collapsedVisiblePikuDp, 0.1f)
    }

    @Test fun cutoutSafe_centreHole_wingsNothingUnder() {
        // Nominal centre hole: dead x48..88.
        val dead = listOf(
            PillCutoutLogic.RectDp(48f, 0f, 88f, 28f))
        val z = PetCutoutSafe.collapsedZones(
            136f, dead)
        assertEquals(PetCutoutSafe.Mode.WINGS, z.mode)
        // Face x7..35, bolt badge x26..44, % x92..130:
        // identical to the constants IslandPill uses.
        assertEquals(7f, z.faceLeftDp, 0f)
        assertEquals(28f, z.faceSizeDp, 0f)
        assertEquals(26f, z.albumLeftDp, 0f)
        assertEquals(18f, z.albumSizeDp, 0f)
        assertEquals(92f, z.textLeftDp, 0f)
        assertEquals(38f, z.textWidthDp, 0f)
        assertTrue(z.albumLeftDp + z.albumSizeDp <= 44f)
        assertTrue(z.textLeftDp >= 92f)
        // Wide notch x40..96: sizes step down, still
        // nothing crosses the dead span.
        val w = PetCutoutSafe.collapsedZones(136f,
            listOf(PillCutoutLogic.RectDp(
                40f, 0f, 96f, 28f)))
        assertTrue(w.faceLeftDp + w.faceSizeDp <= 40f)
        assertTrue(w.albumLeftDp + w.albumSizeDp <= 36f)
        assertTrue(w.textLeftDp >= 100f)
        assertTrue(w.textWidthDp >= 30f)
        // No cutout: centred cluster, no phantom gap,
        // dead width 0.
        val n = PetCutoutSafe.collapsedZones(136f)
        assertEquals(PetCutoutSafe.Mode.CLUSTER, n.mode)
        assertEquals(0f, n.deadRightDp - n.deadLeftDp, 0f)
        assertTrue(n.faceLeftDp > 6f)
        assertTrue(n.textLeftDp + n.textWidthDp < 130f)
        // Edge (left) hole: cluster in clear segment.
        val e = PetCutoutSafe.collapsedZones(136f,
            listOf(PillCutoutLogic.RectDp(
                0f, 0f, 40f, 28f)))
        assertTrue(e.faceLeftDp >= 40f)
    }

    @Test fun cutoutSafe_labelCap_rightMark_arcGap() {
        // Mini label x12 capped at dead left x48.
        assertEquals(36f, PetCutoutSafe.labelWidthCapDp(
            12f, 53.4f, 48f, 24f), 0.001f)
        // Max label x16 capped at dead left x128.
        assertEquals(112f, PetCutoutSafe.labelWidthCapDp(
            16f, 200f, 128f, 24f), 0.001f)
        // No cutout: uncapped.
        assertEquals(53.4f, PetCutoutSafe.labelWidthCapDp(
            12f, 53.4f, null, 0f), 0.001f)
        val dead = listOf(
            PillCutoutLogic.RectDp(48f, 0f, 88f, 28f))
        // Download ring 26 centred x77 -> wing x92.
        assertEquals(92f, PetCutoutSafe.rightMarkLeftDp(
            26f, 136f, dead, 77f), 0f)
        // Media EQ 20 centred x80 -> x92; check 16 -> 92.
        assertEquals(92f, PetCutoutSafe.rightMarkLeftDp(
            20f, 136f, dead, 80f), 0f)
        assertEquals(92f, PetCutoutSafe.rightMarkLeftDp(
            16f, 136f, dead, 82f), 0f)
        // Arc: top gap x48..88 skipped, rest visible.
        val arc = PetCutoutSafe.arcGap(136f, 41f, dead)!!
        assertEquals(48f, arc.gapLeftDp, 0f)
        assertEquals(88f, arc.gapRightDp, 0f)
        assertTrue(arc.visibleFraction in 0.85f..0.90f)
        assertTrue(arc.gapStartFraction > 0.9f)
        assertTrue(arc.gapEndFraction in 0.05f..0.08f)
        // No cutout: arc unchanged.
        assertEquals(null,
            PetCutoutSafe.arcGap(136f, 41f))
    }

    @Test fun idle_wideCentreNotch_neverCrossesHole() {
        // Wide notch dead x40..96 overflowed the old
        // shrink-to-fit cluster across the hole.
        val dead = listOf(
            PillCutoutLogic.RectDp(40f, 0f, 96f, 28f))
        val z = idleZonesSafe(
            136f, 41f, dead, showPet = true,
            timeText = "12:59", batteryText = "100%")
        assertTrue(z.petLeftDp + z.petSizeDp <= 40f)
        assertTrue(z.timeLeftDp >= 100f)
        assertTrue(z.batteryLeftDp >= 100f)
        assertTrue(z.timeLeftDp + z.timeWidthDp <= 130f)
        assertTrue(z.batteryLeftDp +
            z.batteryWidthDp <= 130f)
        // Nominal centre hole + no hole unchanged
        // geometry still places content in wings /
        // cluster respectively.
        val c = idleZonesSafe(
            136f, 41f,
            listOf(PillCutoutLogic.RectDp(
                48f, 0f, 88f, 28f)),
            showPet = true,
            timeText = "12:59", batteryText = "66%")
        assertTrue(c.petLeftDp + c.petSizeDp <= 48f)
        assertTrue(c.timeLeftDp >= 88f)
        val n = idleZonesSafe(
            136f, 41f, emptyList(), showPet = true,
            timeText = "12:59", batteryText = "66%")
        assertEquals(IdlePillGeometry.Mode.CLUSTER,
            n.mode)
    }

    @Test fun mini_fullAnimationClock_sameAsMax_allReady() {
        // Owner 2026-12-27: Mini (136x41) shows the
        // ENTIRE animation like Max (312x55) — pet
        // runs left->right, inserts plug, whole
        // sequence. The old 450..850ms tail clock cut
        // charging to the plug beat only.
        val ready = PetStoryRegistry.allSpecs
            .filter { it.isReady }
        assertTrue(ready.size >= 58)
        for (spec in ready) {
            for (placement in PetPlacement.entries) {
                assertEquals(
                    "${spec.alertId} $placement",
                    spec.totalMs,
                    PetPlacementGeometry.storyDurationMs(
                        placement, spec))
            }
        }
        // Charging: morph-in share + all 96 frames.
        val charging = PetStoryRegistry.spec("charging")!!
        assertEquals(280L + 3168L, PetPlacementGeometry
            .storyDurationMs(PetPlacement.COLLAPSED, charging))
        assertEquals(
            PetPlacementGeometry.storyDurationMs(
                PetPlacement.PURE_BLACK, charging),
            PetPlacementGeometry.storyDurationMs(
                PetPlacement.COLLAPSED, charging))
    }

    @Test fun notch_widthBand_clearance8_runtimeCutout() {
        val g = PetPlacementGeometry
        assertEquals(112f, g.notchWidthDp(0f), 0f)
        assertEquals(132f, g.notchWidthDp(24f), 0f)
        assertEquals(120f, g.notchWidthDp(12f), 0f)
        assertEquals(168f, g.notchWidthDp(60f), 0f) // wide rect widens, never squeezes stage
        // Zones clear a centred 24dp cutout by 8dp:
        // dead = 24+16=40 centred in 132 -> 46..86.
        val z = g.notchZones(132f, 24f)
        assertEquals(40f, z.deadWidthDp, 0f)
        assertEquals(46f, z.deadLeftDp, 0f)
        assertTrue(z.stageLeftDp + z.stageWidthDp <=
            z.deadLeftDp)
        assertTrue(z.textLeftDp >=
            z.deadLeftDp + z.deadWidthDp)
        // Stage right edge to cutout left edge >= 8:
        // cutout spans 54..78 in strip coords.
        assertTrue(54f - (z.stageLeftDp +
            z.stageWidthDp) >= 8f)
        assertTrue(z.textLeftDp - 78f >= 8f)
    }

    @Test fun notch_recordingFallback_neverDuplicateChip() {
        val g = PetPlacementGeometry
        assertEquals(PetPlacement.COLLAPSED, g.effective(
            PetPlacement.NOTCH_STRIP, "screen_recording"))
        assertEquals(PetPlacement.COLLAPSED, g.effective(
            PetPlacement.NOTCH_STRIP,
            "screen_recording_paused"))
        assertEquals(PetPlacement.COLLAPSED, g.effective(
            PetPlacement.NOTCH_STRIP, "voice_recorder"))
        assertEquals(PetPlacement.NOTCH_STRIP, g.effective(
            PetPlacement.NOTCH_STRIP, "charging"))
        assertEquals(PetPlacement.STORY_A, g.effective(
            PetPlacement.STORY_A, "screen_recording"))
        // Fallback (Mini) also gets the full clock.
        val rec = PetStoryRegistry
            .spec("screen_recording")!!
        assertEquals(rec.totalMs, g.storyDurationMs(
            PetPlacement.NOTCH_STRIP, rec))
    }

    @Test fun targets_collapsedPill_notchFlush_storyStrip() {
        val g = PetPlacementGeometry
        val collapsed = g.target(
            PetPlacement.COLLAPSED, 360f, 136f, 41f,
            2f, 180f, 180f, 40f, 24f)
        assertEquals(136f, collapsed.widthDp, 0f)
        assertEquals(41f, collapsed.heightDp, 0f)
        assertEquals(2f, collapsed.topDp, 0f)
        assertEquals(180f, collapsed.centreXD, 0f)
        assertEquals(0L, collapsed.startDelayMs)

        val notch = g.target(
            PetPlacement.NOTCH_STRIP, 360f, 136f, 41f,
            2f, 180f, 180f, 40f, 24f)
        assertEquals(132f, notch.widthDp, 0f)
        assertEquals(28f, notch.heightDp, 0f)
        assertEquals(14f, notch.radiusDp, 0f)
        assertEquals(0f, notch.topDp, 0f)
        assertEquals(180f, notch.centreXD, 0f)

        val story = g.target(
            PetPlacement.STORY_A, 360f, 136f, 41f,
            2f, 180f, 180f, 40f, 24f)
        assertEquals(344f, story.widthDp, 0f)
        assertEquals(85f, story.heightDp, 0.1f)
        assertEquals(40f, story.topDp, 0f)
        assertEquals(180f, story.centreXD, 0f)
        assertEquals(280L, story.startDelayMs)
    }

    @Test fun cropBias_windowContainsFocal() {
        val g = PetPlacementGeometry
        val frameAspect = 680f / 168f
        for (placement in listOf(
            PetPlacement.COLLAPSED,
            PetPlacement.NOTCH_STRIP)) {
            val aspect = g.stageAspect(placement)
            for (focal in listOf(0.15f, 0.35f, 0.55f, 0.75f)) {
                val bias = g.cropBias(focal, aspect, frameAspect)
                val (left, right) =
                    g.cropWindow(bias, aspect, frameAspect)
                assertTrue(
                    "$placement focal $focal window " +
                        "$left..$right",
                    focal in left..right)
                assertTrue(bias in -1f..1f)
            }
        }
        // Collapsed stage aspect is exactly 30/32.
        assertEquals(30f / 32f,
            g.stageAspect(PetPlacement.COLLAPSED), 0.001f)
    }

    @Test fun pureBlack_wrapsCutout_centreLeftTeardropNone() {
        val g = PetPlacementGeometry
        // Centre punch-hole 24 at x180, pillTop 8 (41h):
        // pill centred on cutout, same centreline, top
        // 2.5 — wraps camera, NOT below it (storyTop 40).
        val c = g.target(
            PetPlacement.PURE_BLACK, 360f, 136f, 41f,
            8f, 180f, 180f, 40f, 24f)
        assertEquals(328f, c.widthDp, 0f)
        assertEquals(55f, c.heightDp, 0f)
        assertEquals(180f, c.centreXD, 0f)
        assertEquals(10f, c.topDp, 0f)
        assertTrue(c.topDp < 40f)
        // Pill left 16; camera 168..192 screen,
        // dead rel 144..184 (clearance incl).
        val cz = g.pureBlackZones(c.widthDp, 144f, 24f)
        // Full-width travel stage (cutout-hide dropped).
        assertEquals(c.widthDp - 12f, cz.stageWidthDp, 0f)
        assertEquals(6f, cz.stageLeftDp, 0f)
        // Left punch-hole K12x: centre 28, width 12.
        val l = g.target(
            PetPlacement.PURE_BLACK, 344f, 136f, 41f,
            8f, 172f, 28f, 40f, 12f)
        assertEquals(312f, l.widthDp, 0f)
        assertEquals(16f, l.centreXD - l.widthDp / 2f, 0f)
        assertTrue(l.topDp < 40f)
        // Dead rel: camera 22..34 screen, -8 clear,
        // pill left 16 -> -2..26 rel.
        val lz = g.pureBlackZones(l.widthDp, -2f, 12f)
        assertEquals(6f, lz.stageLeftDp, 0f)
        assertEquals(300f, lz.stageWidthDp, 0f)
        // Teardrop wide rect 72 centre: pill widens,
        // stage target preserved.
        val t = g.target(
            PetPlacement.PURE_BLACK, 360f, 136f, 41f,
            8f, 180f, 180f, 40f, 72f)
        assertEquals(328f, t.widthDp, 0f)
        val tz = g.pureBlackZones(t.widthDp, 120f, 72f)
        assertEquals(t.widthDp - 12f, tz.stageWidthDp, 0f)
        // No cutout: centred pill, centred stage.
        val n = g.target(
            PetPlacement.PURE_BLACK, 360f, 136f, 41f,
            8f, 180f, null, 40f, 0f)
        assertEquals(180f, n.centreXD, 0f)
        val nz = g.pureBlackZones(n.widthDp, null, 0f)
        assertEquals(0f, nz.deadWidthDp, 0f)
        assertEquals(n.widthDp / 2f,
            nz.stageLeftDp + nz.stageWidthDp / 2f, 0.1f)
        // Full story clock, never truncated.
        val charging = PetStoryRegistry.spec("charging")!!
        assertEquals(charging.totalMs,
            g.storyDurationMs(
                PetPlacement.PURE_BLACK, charging))
    }

    @Test fun neverPet_specsStayNever_allPlacements() {
        for (id in listOf("otp", "payment", "call")) {
            val spec = PetStoryRegistry.spec(id)!!
            assertEquals(
                PetStoryStatus.NEVER_PREEMPT, spec.status)
        }
        assertTrue(PikuPetLogic.isPreemptType(
            CardType.OTP, isCall = false))
        assertTrue(PikuPetLogic.isPreemptType(
            CardType.PAYMENT, isCall = false))
        assertTrue(PikuPetLogic.isPreemptType(
            CardType.GRAVL, isCall = true))
    }
}

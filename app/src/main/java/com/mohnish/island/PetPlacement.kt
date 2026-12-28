package com.mohnish.island

import kotlin.math.max
import kotlin.math.min

/**
 * PIKU PLACEMENT — switchable variants for comparison
 * (Pet page selector; default Story A = vc485 exact).
 * Final measurements: ChatGPT verdict 2026-12-26,
 * superseding the earlier 188x44 centreline / pocket
 * zone draft.
 *
 * COLLAPSED (Proposal 1, wins): shell never leaves the
 * uniform 136x41 pill. CUTOUT-SAFE WINGS (owner
 * screenshot 2026-12-27: centre punch-hole hid/cut the
 * bolt disc x41..65, the "36%" text from x70 and the
 * top-centre arc): the centre is a camera dead zone,
 * important content lives only in the wings.
 *   6 pad + 38 left wing + 4 snug + 40 dead zone
 *   (24 hole + 8 clearance/side, x48..88) + 4 snug +
 *   38 right wing + 6 pad = 136
 * Left wing: settle face 28 (x7..35) + bolt/album
 * badge disc 18 (x26..44, overlaps the face edge,
 * glyph x28..42). Right wing: value text x92..130.
 * Nothing important crosses x44..92. Runtime geometry
 * for other cutouts: [PetCutoutSafe.collapsedZones].
 * Arrival plays the FULL animation, same sequence
 * and clock as the Max pill (owner 2026-12-27: the
 * old 450..850ms tail-only micro-action cut the
 * charging run-in, leaving only the plug beat in
 * Mini), then settle. Settle charging/
 * idle keep the zones (pet face in stage, album disc,
 * value text); other live alerts settle to identity
 * glyph + pocket badge. Tap = original expanded card.
 *
 * NOTCH_STRIP (Proposal 2, conditional hybrid): thin
 * top-flush strip 112..132 x 28 r14 at the cutout,
 * width from runtime cutout insets so stage/text keep
 * 8dp clearance from the cutout rect (dead zone =
 * cutout width + 16, centred). Arrival only, then
 * shrink to the 136 settle pill (quick: gone).
 * CONDITIONAL: screen/voice recording hosts fall back
 * to Collapsed (full animation) — the strip must never
 * duplicate the system recording/privacy chip.
 *
 * PURE_BLACK (owner correction 2026-12-26): the pill
 * WRAPS the cutout like Dynamic Island — pure black
 * shell centred/anchored on the cutout zone at pill
 * top, punch-hole embedded in the black, NEVER a strip
 * below the cutout. Only the pet animation inside;
 * its focal stage sits in a clear wing beside the
 * punch-hole dead zone (leading/trailing layout), so
 * nothing important is ever under the camera and the
 * pet is never visually cut. Then idle pet-integrated
 * pill, tap = original expanded card.
 *
 * STORY_A: full-width story strip below the status
 * bar/cutout, then collapsed pill. Unchanged.
 *
 * All modes: same registry/state clock, OTP/payment/
 * call never get a pet and preempt instantly, expanded
 * card pet-free (wave untouched), pet OFF identical.
 */
enum class PetPlacement(val key: String, val label: String) {
    PURE_BLACK("pure_black", "Pure black"),
    COLLAPSED("collapsed", "Collapsed"),
    NOTCH_STRIP("notch_strip", "Notch strip"),
    STORY_A("story_a", "Story A");

    companion object {
        fun fromKey(key: String?): PetPlacement =
            entries.firstOrNull { it.key == key } ?: PURE_BLACK
    }
}

object PetPlacementGeometry {
    // ---- Proposal 1 zones (nominal 136x41) ----
    // Cutout-safe wings (2026-12-27): centre dead zone
    // x48..88 (24dp centre hole + 8 clearance/side).
    // Left wing x6..44, right wing x92..130. The old
    // album x41..65 / text x70..130 sat under the hole.
    const val PAD_DP = 6f
    const val STAGE_W_DP = 30f
    const val STAGE_H_DP = 32f
    const val STAGE_LEFT_DP = 6f
    /** Wing-to-dead-zone snug gap. */
    const val GAP_DP = 4f
    const val WING_W_DP = 38f
    const val LEFT_WING_RIGHT_DP = 44f
    const val DEAD_LEFT_DP = 48f
    const val DEAD_RIGHT_DP = 88f
    const val RIGHT_WING_LEFT_DP = 92f
    /** Bolt/album badge disc on the settle face edge,
     *  wholly inside the left wing (x26..44). */
    const val ALBUM_DP = 18f
    const val ALBUM_LEFT_DP = 26f
    /** Value text wholly inside the right wing. */
    const val TEXT_LEFT_DP = 92f
    const val TEXT_W_DP = 38f
    const val TEXT_MIN_W_DP = 30f
    /** Settle face inside the stage (visible band). */
    const val SETTLE_FACE_DP = 28f

    // ---- Proposal 2 thin top-flush strip ----
    const val NOTCH_MIN_W_DP = 112f
    const val NOTCH_MAX_W_DP = 132f
    const val NOTCH_H_DP = 28f
    const val NOTCH_RADIUS_DP = 14f
    const val NOTCH_CLEARANCE_DP = 8f
    const val NOTCH_STAGE_H_DP = 24f

    // ---- Pure-black cutout-wrapping pill ----
    // Owner screenshot 2026-12-26 (720x1604): ColorOS
    // screen-recording EXPANDED pill measured black
    // bbox 653x115px, margins ~34px each side. At
    // K12x 344dp/720px = 312x55dp, 16dp margins.
    // Near that length/breadth, never squeezed/cut.
    const val PURE_H_DP = 55f
    const val PURE_MARGIN_DP = 16f
    const val PURE_STAGE_H_DP = 47f
    // 180/47=3.83 <= frame aspect 680/168=4.05: focal
    // crop shows ~95% frame width, zero vertical cut.
    const val PURE_STAGE_TARGET_W_DP = 180f
    const val PURE_STAGE_MAX_W_DP = 180f
    const val PURE_CLEARANCE_DP = 8f

    /** Screen-recording expanded-pill width: full
     *  width minus 16dp margins (312dp on K12x). */
    fun pureBlackWidthDp(
        screenWidthDp: Float, cutoutWidthDp: Float
    ): Float = max(216f, screenWidthDp - 2f * PURE_MARGIN_DP)

    data class PureZones(
        val stageLeftDp: Float,
        val stageWidthDp: Float,
        val stageTopDp: Float,
        val stageHeightDp: Float,
        val deadLeftDp: Float,
        val deadWidthDp: Float
    ) {
        val stageAspect: Float
            get() = stageWidthDp / stageHeightDp
    }

    /**
     * Focal stage in the larger clear wing beside the
     * punch-hole dead zone ([deadLeftRelDp] already
     * includes clearance; null = no cutout, stage
     * centred). Tie -> trailing wing (travel reads
     * left-to-right into the action). Stage never
     * intersects the dead zone.
     */
    fun pureBlackZones(
        pillWidthDp: Float,
        deadLeftRelDp: Float?,
        cutoutWidthDp: Float
    ): PureZones {
        // Owner 2026-12-26: forget cutout-hide. Full
        // left->right travel across the whole pill;
        // slight hide behind punch-hole acceptable.
        // Stage = full pill width inset 6dp; renderer
        // travel-pans the frame so pet runs left edge
        // to right edge, no empty side space.
        val top = (PURE_H_DP - PURE_STAGE_H_DP) / 2f
        return PureZones(
            stageLeftDp = 6f,
            stageWidthDp = max(24f, pillWidthDp - 12f),
            stageTopDp = top,
            stageHeightDp = PURE_STAGE_H_DP,
            deadLeftDp = deadLeftRelDp ?: pillWidthDp / 2f,
            deadWidthDp = cutoutWidthDp)
    }

    const val PIKU_FRAME_FRACTION = 148f / 168f

    /** Visible Piku height in the collapsed stage:
     *  32 x 148/168 = 28.2dp (25..29 band). */
    val collapsedVisiblePikuDp: Float
        get() = STAGE_H_DP * PIKU_FRAME_FRACTION

    /** Notch strip width from runtime cutout width:
     *  side zones + dead (cutout + 2x clearance),
     *  clamped to the 112..132 band. */
    fun notchWidthDp(cutoutWidthDp: Float): Float =
        // No upper clamp: a wide runtime cutout rect
        // must widen the strip, never squeeze the stage
        // under the camera (K12x punch-hole cut, vc486).
        max(NOTCH_MIN_W_DP,
            92f + cutoutWidthDp + 2f * NOTCH_CLEARANCE_DP)

    data class NotchZones(
        val stageLeftDp: Float,
        val stageWidthDp: Float,
        val deadLeftDp: Float,
        val deadWidthDp: Float,
        val textLeftDp: Float,
        val textWidthDp: Float
    )

    /** Stage/text zones clear the centred cutout by
     *  [NOTCH_CLEARANCE_DP] on both sides. */
    fun notchZones(
        stripWidthDp: Float, cutoutWidthDp: Float
    ): NotchZones {
        val deadW = cutoutWidthDp + 2f * NOTCH_CLEARANCE_DP
        val side = max(0f, (stripWidthDp - deadW) / 2f)
        return NotchZones(
            stageLeftDp = 6f,
            stageWidthDp = max(0f, side - 12f),
            deadLeftDp = side,
            deadWidthDp = deadW,
            textLeftDp = stripWidthDp - side + 4f,
            textWidthDp = max(0f, side - 10f)
        )
    }

    /**
     * Cutout-aware zones from the ACTUAL dead-zone
     * position relative to the strip's left edge
     * (runtime DisplayCutout rect + clearance, minus
     * strip left). The K12x punch-hole is not centred:
     * assuming a centred dead zone put the stage under
     * the camera. Stage+text go in the segment(s)
     * clear of the dead zone, stage first.
     */
    fun notchZonesRelative(
        stripWidthDp: Float,
        deadLeftRelDp: Float,
        cutoutWidthDp: Float
    ): NotchZones {
        val deadW = cutoutWidthDp + 2f * NOTCH_CLEARANCE_DP
        val deadL = deadLeftRelDp
        val deadR = deadL + deadW
        val leftSeg = 6f to max(6f, deadL)
        val rightSeg = min(stripWidthDp - 6f, deadR) to
            stripWidthDp - 6f
        val stageW = 30f
        val textW = 44f
        fun segW(seg: Pair<Float, Float>) =
            max(0f, seg.second - seg.first)
        // Prefer one segment holding stage+gap+text.
        val combined = listOf(rightSeg, leftSeg)
            .firstOrNull { segW(it) >= stageW + 6f + textW }
        if (combined != null) {
            return NotchZones(
                stageLeftDp = combined.first,
                stageWidthDp = stageW,
                deadLeftDp = deadL, deadWidthDp = deadW,
                textLeftDp = combined.first + stageW + 6f,
                textWidthDp = textW)
        }
        // Split: stage in larger segment, text in other.
        val stageSeg =
            if (segW(rightSeg) >= segW(leftSeg)) rightSeg
            else leftSeg
        val textSeg =
            if (stageSeg == rightSeg) leftSeg else rightSeg
        return NotchZones(
            stageLeftDp = stageSeg.first,
            stageWidthDp = min(stageW, segW(stageSeg)),
            deadLeftDp = deadL, deadWidthDp = deadW,
            textLeftDp = textSeg.first,
            textWidthDp = min(textW, segW(textSeg)))
    }

    /** Conditional hybrid: recording hosts never get
     *  the top strip (system recording/privacy chip
     *  must not be duplicated) — micro pocket instead. */
    fun effective(
        placement: PetPlacement, alertId: String?
    ): PetPlacement =
        if (placement == PetPlacement.NOTCH_STRIP &&
            alertId != null &&
            (alertId.startsWith("screen_recording") ||
                alertId.startsWith("voice_recorder"))
        ) PetPlacement.COLLAPSED else placement

    /** Arrival clock: the FULL spec duration at every
     *  placement. Mini (COLLAPSED 136x41) and Max
     *  (PURE_BLACK 312x55) show the entire animation —
     *  pet runs left->right, inserts the plug, whole
     *  sequence — never a tail-only micro-action
     *  (owner 2026-12-27). Mini's shell never morphs,
     *  so its frames start at once (startDelayMs 0)
     *  and the morph-in share of totalMs becomes a
     *  settle hold; wall time matches Max exactly. */
    fun storyDurationMs(
        placement: PetPlacement, spec: PetStorySpec
    ): Long = spec.totalMs

    /** Collapsed shell never moves: frames start now.
     *  Notch/story shell morphs first (morph-in hold). */
    fun startDelayMs(placement: PetPlacement): Long =
        if (placement == PetPlacement.COLLAPSED) 0L
        else PikuPetLogic.STORY_MORPH_IN_MS

    /** Nominal stage aspect (w/h) for the crop modes. */
    fun stageAspect(placement: PetPlacement): Float =
        when (placement) {
            PetPlacement.COLLAPSED -> STAGE_W_DP / STAGE_H_DP
            PetPlacement.NOTCH_STRIP -> 34f / NOTCH_STAGE_H_DP
            PetPlacement.PURE_BLACK ->
                PURE_STAGE_TARGET_W_DP / PURE_STAGE_H_DP
            PetPlacement.STORY_A -> 680f / 168f
        }

    data class Target(
        val widthDp: Float,
        val heightDp: Float,
        val topDp: Float,
        val centreXD: Float,
        val radiusDp: Float,
        val startDelayMs: Long
    )

    /**
     * Arrival shell target for [placement]. Pure: the
     * overlay lerps the live pill base to this with the
     * spring-C grow; grow 0 = exact collapsed pill.
     * [cutoutWidthDp] is the runtime-inset cutout width
     * (0 when none confirmed).
     */
    fun target(
        placement: PetPlacement,
        screenWidthDp: Float,
        pillWidthDp: Float,
        pillHeightDp: Float,
        pillTopDp: Float,
        pillCentreXD: Float,
        cutoutCentreXD: Float?,
        storyTopDp: Float,
        cutoutWidthDp: Float = 0f
    ): Target = when (placement) {
        PetPlacement.COLLAPSED -> Target(
            widthDp = pillWidthDp,
            heightDp = pillHeightDp,
            topDp = pillTopDp,
            centreXD = pillCentreXD,
            radiusDp = pillHeightDp / 2f,
            startDelayMs = startDelayMs(placement)
        )
        PetPlacement.NOTCH_STRIP -> {
            val w = min(
                notchWidthDp(cutoutWidthDp),
                max(96f, screenWidthDp - 16f))
            // Anchor by cutout side: left punch-hole ->
            // strip extends right from the camera (dead
            // zone at strip left, stage+text clear to its
            // right); right punch-hole mirrors; centred
            // cutout centres the strip. Clamping a
            // cutout-centred strip on-screen shifted the
            // dead zone off the camera (vc486 cut).
            val cutCentre = cutoutCentreXD ?: pillCentreXD
            val left = when {
                cutCentre < screenWidthDp / 2f - 24f ->
                    max(4f, cutCentre - cutoutWidthDp / 2f -
                        NOTCH_CLEARANCE_DP - 6f)
                cutCentre > screenWidthDp / 2f + 24f ->
                    min(screenWidthDp - w - 4f,
                        cutCentre + cutoutWidthDp / 2f +
                            NOTCH_CLEARANCE_DP + 6f - w)
                else -> cutCentre - w / 2f
            }.coerceIn(4f, max(4f, screenWidthDp - w - 4f))
            val centre = left + w / 2f
            Target(
                widthDp = w,
                heightDp = NOTCH_H_DP,
                // Thin top-flush hybrid: strip hangs from
                // the top edge around the cutout.
                topDp = 0f,
                centreXD = centre,
                radiusDp = NOTCH_RADIUS_DP,
                startDelayMs = startDelayMs(placement)
            )
        }
        // PURE_BLACK (owner correction 2026-12-26):
        // pill WRAPS the cutout at pill top, punch-hole
        // embedded in pure black, animation stage in a
        // clear wing. Below-cutout strip REJECTED.
        PetPlacement.PURE_BLACK -> {
            val w = pureBlackWidthDp(
                screenWidthDp, cutoutWidthDp)
            Target(
                widthDp = w,
                heightDp = PURE_H_DP,
                // Notch area, no space above/below
                // offset: same centreline as collapsed
                // pill (= cutout centreline), shell
                // grows around camera, never below it.
                // Optimised 2026-12-26: was riding too
                // high above camera area; sit at pill
                // top + 2 (screenshot-like), not above.
                topDp = pillTopDp + 2f,
                // Centred like screenshot pill (16dp
                // margins); cutout dead zone handled
                // inside by wing stage, any position.
                centreXD = screenWidthDp / 2f,
                radiusDp = PURE_H_DP / 2f,
                startDelayMs = startDelayMs(placement)
            )
        }
        PetPlacement.STORY_A -> {
            val w = IslandGeometry.expandedWidthDp(screenWidthDp)
            Target(
                widthDp = w,
                heightDp = PikuPetLogic.storyHeightDp(w),
                topDp = storyTopDp,
                centreXD = screenWidthDp / 2f,
                radiusDp = PikuPetLogic.STORY_RADIUS_DP,
                startDelayMs = startDelayMs(placement)
            )
        }
    }

    /**
     * Crop alignment bias (-1 left .. +1 right) that
     * centres the visible source window on
     * [focalCentreFraction] of the frame width, for a
     * stage of [stageAspect] (w/h) showing a frame of
     * [frameAspect]. Fill-height crop: visible source
     * width fraction = stageAspect / frameAspect.
     */
    fun cropBias(
        focalCentreFraction: Float,
        stageAspect: Float,
        frameAspect: Float
    ): Float {
        val visible = (stageAspect / frameAspect)
            .coerceIn(0.05f, 1f)
        if (visible >= 0.999f) return 0f
        val left = (focalCentreFraction - visible / 2f)
            .coerceIn(0f, 1f - visible)
        return (2f * left / (1f - visible) - 1f)
            .coerceIn(-1f, 1f)
    }

    /** Visible source-window left/right fractions for a
     *  bias (test/report geometry). */
    fun cropWindow(
        bias: Float, stageAspect: Float, frameAspect: Float
    ): Pair<Float, Float> {
        val visible = (stageAspect / frameAspect)
            .coerceIn(0.05f, 1f)
        val left = (bias + 1f) / 2f * (1f - visible)
        return left to left + visible
    }
}

/**
 * CUTOUT-SAFE COLLAPSED PILL GEOMETRY (2026-12-27).
 *
 * One solver for every pet-integrated 136x41 settle
 * pill (charging, download, timer, media, delivery,
 * ride, sports, countdown, uninstall, idle): given
 * the runtime forbidden rects ([PillCutoutLogic]
 * layout, already inflated by its 4dp clearance; the
 * story-surface dead-left already carries 8dp), place
 * face/badge/value only in the clear wings. The
 * centre of the pill is camera territory — nothing
 * important is ever centred, and the charging arc
 * skips the top segment the hole covers ([arcGap])
 * instead of running under it. Battery WAVE (expanded
 * charging card) is a different surface, untouched.
 *
 * Nominal centre hole (24dp, dead x48..88 with 8dp
 * clearance): face x7..35, bolt badge x26..44,
 * value x92..130 — exactly the
 * [PetPlacementGeometry] constants the current
 * IslandPill charging settle consumes, so that pill
 * is safe even before it adopts this solver.
 */
object PetCutoutSafe {
    const val PAD_DP = 6f
    const val SNUG_DP = 4f

    enum class Mode { WINGS, CLUSTER }

    data class Zones(
        val mode: Mode,
        val faceLeftDp: Float,
        val faceSizeDp: Float,
        val albumLeftDp: Float,
        val albumSizeDp: Float,
        val textLeftDp: Float,
        val textWidthDp: Float,
        /** Real dead span inside the pill; width 0 =
         *  no cutout inside (cluster, no phantom gap). */
        val deadLeftDp: Float,
        val deadRightDp: Float
    )

    /** Merged dead span clipped to the pill, or null. */
    fun deadSpan(
        pillWidthDp: Float,
        forbidden: List<PillCutoutLogic.RectDp>
    ): Pair<Float, Float>? {
        val spans = forbidden.map {
            it.left.coerceIn(0f, pillWidthDp) to
                it.right.coerceIn(0f, pillWidthDp)
        }.filter { it.second - it.first > 0.5f }
        if (spans.isEmpty()) return null
        return spans.minOf { it.first } to
            spans.maxOf { it.second }
    }

    /**
     * Settle zones: face + album/bolt badge + value.
     * Splitting dead zone -> wings (face/badge left,
     * value right, sizes step down for a wide notch
     * before anything is dropped). No/edge cutout ->
     * one centred cluster in the largest clear
     * segment (never a phantom centre gap).
     */
    fun collapsedZones(
        pillWidthDp: Float = 136f,
        forbidden: List<PillCutoutLogic.RectDp> =
            emptyList()
    ): Zones {
        val dead = deadSpan(pillWidthDp, forbidden)
        val face0 = 28f; val album0 = 18f
        // "100%" at 15sp is ~42dp of real glyphs
        // (% = 1.022em in Plus Jakarta, v4.2.81).
        val text0 = 44f
        if (dead == null) {
            val total = face0 + SNUG_DP + album0 + 6f + text0
            val x = (pillWidthDp - total) / 2f
            return Zones(
                Mode.CLUSTER, x, face0,
                x + face0 + SNUG_DP, album0,
                x + face0 + SNUG_DP + album0 + 6f, text0,
                0f, 0f)
        }
        val (dl, dr) = dead
        val leftSeg = dl
        val rightSeg = pillWidthDp - dr
        if (leftSeg >= 28f && rightSeg >= 28f) {
            // Wings. Face steps down only when the
            // left wing cannot hold face + badge.
            val face = min(face0,
                max(18f, leftSeg - 20f))
            val faceLeft = min(PAD_DP + 1f,
                max(PAD_DP, dl - SNUG_DP - face - 9f))
            val album = min(album0,
                max(12f, dl - SNUG_DP -
                    (faceLeft + face - 9f)))
            val albumLeft = min(faceLeft + face - 9f,
                dl - SNUG_DP - album)
            val textLeft = dr + SNUG_DP
            return Zones(
                Mode.WINGS, faceLeft, face,
                albumLeft, album,
                textLeft,
                max(0f, pillWidthDp - PAD_DP - textLeft),
                dl, dr)
        }
        // Edge cutout: cluster in the largest segment.
        val segLeft = if (leftSeg >= rightSeg) 0f else dr
        val segRight =
            if (leftSeg >= rightSeg) dl else pillWidthDp
        val total = face0 + SNUG_DP + album0 + 6f + text0
        val x = max(segLeft + PAD_DP,
            segLeft + (segRight - segLeft - total) / 2f)
        val textLeft = x + face0 + SNUG_DP + album0 + 6f
        return Zones(
            Mode.CLUSTER, x, face0,
            x + face0 + SNUG_DP, album0,
            textLeft,
            max(0f, min(text0,
                segRight - PAD_DP - textLeft)),
            dl, dr)
    }

    /**
     * Cap a left-wing label so its box never reaches
     * the dead zone. [deadLeftRelDp] already includes
     * 8dp lens clearance (story-surface contract);
     * [cutoutWidthDp] <= 0 / null dead = no cap.
     * A label starting inside/right of the dead zone
     * is not capped here (scene-wing labels).
     */
    fun labelWidthCapDp(
        labelLeftDp: Float,
        labelMaxWidthDp: Float,
        deadLeftRelDp: Float?,
        cutoutWidthDp: Float
    ): Float {
        if (deadLeftRelDp == null ||
            cutoutWidthDp <= 0f) return labelMaxWidthDp
        val deadRight = deadLeftRelDp +
            cutoutWidthDp + 2f *
            PetPlacementGeometry.NOTCH_CLEARANCE_DP
        if (labelLeftDp >= deadRight) {
            return labelMaxWidthDp
        }
        return min(labelMaxWidthDp,
            deadLeftRelDp - labelLeftDp)
            .coerceAtLeast(0f)
    }

    /**
     * Left edge for a right-wing mark (download ring,
     * media EQ, uninstall check): never left of the
     * dead zone + snug, never past the right pad.
     * Nominal centre dead x48..88: ring 26 -> x92
     * (was centred x77..103, 7dp under the hole);
     * EQ 20 -> x92; check 16 -> x92.
     */
    fun rightMarkLeftDp(
        markWidthDp: Float,
        pillWidthDp: Float = 136f,
        forbidden: List<PillCutoutLogic.RectDp> =
            emptyList(),
        centredLeftDp: Float
    ): Float {
        val dead = deadSpan(pillWidthDp, forbidden)
            ?: return centredLeftDp
        return max(centredLeftDp, dead.second + SNUG_DP)
            .coerceAtMost(
                max(0f, pillWidthDp - PAD_DP -
                    markWidthDp))
    }

    data class ArcGap(
        /** Top-edge segment the hole covers, dp. */
        val gapLeftDp: Float,
        val gapRightDp: Float,
        /** Perimeter fractions (path starts top-centre,
         *  clockwise): the covered arc is
         *  [gapStartFraction..1] + [0..gapEndFraction]. */
        val gapStartFraction: Float,
        val gapEndFraction: Float,
        /** Share of the perimeter still visible; the
         *  percent arc renormalises over this so 100%
         *  fills every visible dp and no segment hides
         *  under the camera. */
        val visibleFraction: Float
    )

    /**
     * Charging perimeter-arc gap for a top cutout.
     * The shell arc starts at top-centre — exactly
     * where a centre punch-hole sits — so the covered
     * top segment must be skipped, not drawn under
     * the lens. Integration (shell owner): draw the
     * arc trim renormalised by [ArcGap.visibleFraction]
     * in the two visible ranges, or use the wing ring
     * arc in PikuChargingSettlePill — never both.
     * Null = no top dead zone, arc unchanged.
     */
    fun arcGap(
        pillWidthDp: Float = 136f,
        pillHeightDp: Float = 41f,
        forbidden: List<PillCutoutLogic.RectDp> =
            emptyList()
    ): ArcGap? {
        val dead = deadSpan(pillWidthDp, forbidden)
            ?: return null
        val r = pillHeightDp / 2f
        val straight = max(0f, pillWidthDp -
            pillHeightDp)
        // Covered segment on the straight top edge.
        val gapL = dead.first.coerceIn(r, r + straight)
        val gapR = dead.second.coerceIn(r, r + straight)
        if (gapR - gapL <= 0.5f) return null
        val perimeter = 2f * straight +
            2f * Math.PI.toFloat() * r
        val centre = pillWidthDp / 2f
        return ArcGap(
            gapLeftDp = gapL,
            gapRightDp = gapR,
            gapStartFraction =
                1f - max(0f, centre - gapL) / perimeter,
            gapEndFraction =
                max(0f, gapR - centre) / perimeter,
            visibleFraction =
                1f - (gapR - gapL) / perimeter)
    }
}

/**
 * STATIC-OBJECT COMPOSITION (owner correction
 * 2026-12-26, pakdam-pakdai rejection): the travel-pan
 * moved the WHOLE scene, so the phone/player ran
 * left-right with Piku. Never again. In both the big
 * screen-recording pill (312x55) and the collapsed
 * pill (136x41) the object is pinned to the right
 * edge at a constant pixel position for every frame;
 * only Piku moves.
 *
 * Frames are transparent-background strips whose
 * grammar is already pet-left / object-right, so the
 * composition is engineered per alert from measured
 * frame geometry (alpha runs, 2026-12-26):
 *
 *  - TRAVEL_SPLIT (charging, uninstall, USB): Piku
 *    brings the item. Split at the transparent valley
 *    before the object: object crop [split..W] of the
 *    CURRENT frame pinned right (bolt/lid state stays
 *    truthful), pet crop [0..split] starts at the left
 *    pad and travels right until source adjacency is
 *    restored exactly (plug inserted, icon in bin).
 *    The seam is feathered while a gap remains so an
 *    item crossing the split never duplicates.
 *  - ANCHORED_SCENE (work-in-place: media, timer,
 *    pomodoro, download, delivery, ride, low battery,
 *    sports, headphones): pet hand/rope/spout overlaps
 *    the object, any split would cut the arm. The
 *    intact scene is anchored by the object's right
 *    edge, fixed offset, no pan, no crop; Piku works
 *    left of the object. Big pill: the freed left wing
 *    carries the safe label. Delivery/ride pin the
 *    measured rightmost content column per frame (the
 *    cart/wheel shifts inside the source strip), so
 *    the vehicle stays put and Piku pushes relative
 *    to it. Sports deliberately does NOT pin: the
 *    kicked ball must move.
 *  - POSTER_SPLIT (stopwatch, countdown, pomodoro
 *    break): clean valley exists; spring micro-motion
 *    transforms the pet layer only, object static.
 */
enum class PetComposeMode {
    TRAVEL_SPLIT, ANCHORED_SCENE, POSTER_SPLIT
}

data class PetComposeAnchor(
    val assetDir: String,
    val mode: PetComposeMode,
    /** Valley between pet zone and object zone, px. */
    val splitXPx: Int,
    /** Object content right edge, px (settle frame). */
    val objectRightPx: Int,
    /** Pet-zone content left edge, px (first frame). */
    val contentLeftPx: Int,
    /** Pin measured rightmost content column/frame. */
    val pinRightmost: Boolean = false,
    /** Travel completes at this story fraction, then
     *  adjacency holds (uninstall lid closes after). */
    val travelCompleteAt: Float = 1f
)

object PetComposition {
    // Measured anchors (alpha column runs per clip).
    private val anchors = listOf(
        // Phone 469..615 in every one of 96 frames.
        PetComposeAnchor("piku_charging",
            PetComposeMode.TRAVEL_SPLIT, 469, 616, 64),
        // Bin 505..611; icon crosses split ~75% in.
        PetComposeAnchor("piku_app_uninstalled",
            PetComposeMode.TRAVEL_SPLIT, 505, 611, 204,
            travelCompleteAt = 0.8f),
        // Drive 252..295 of 340x84.
        PetComposeAnchor("piku_usb_mounted",
            PetComposeMode.TRAVEL_SPLIT, 252, 296, 111),
        PetComposeAnchor("piku_media",
            PetComposeMode.ANCHORED_SCENE, 512, 652, 354),
        PetComposeAnchor("piku_clock_timer",
            PetComposeMode.ANCHORED_SCENE, 462, 545, 254),
        PetComposeAnchor("piku_clock_pomodoro",
            PetComposeMode.ANCHORED_SCENE, 470, 566, 244),
        PetComposeAnchor("piku_progress_indication",
            PetComposeMode.ANCHORED_SCENE, 555, 679, 392),
        PetComposeAnchor("piku_live_update_delivery",
            PetComposeMode.ANCHORED_SCENE, 505, 649, 385,
            pinRightmost = true),
        PetComposeAnchor("piku_live_update_ride",
            PetComposeMode.ANCHORED_SCENE, 560, 650, 407,
            pinRightmost = true),
        PetComposeAnchor("piku_low_battery_20",
            PetComposeMode.ANCHORED_SCENE, 520, 651, 383),
        // Ball right edge is the kick; never pinned.
        PetComposeAnchor("piku_sports_score",
            PetComposeMode.ANCHORED_SCENE, 535, 672, 378),
        PetComposeAnchor("piku_headphones_connected",
            PetComposeMode.ANCHORED_SCENE, 235, 282, 125),
        PetComposeAnchor("piku_clock_stopwatch",
            PetComposeMode.POSTER_SPLIT, 384, 492, 184),
        PetComposeAnchor("piku_countdown",
            PetComposeMode.POSTER_SPLIT, 400, 493, 166),
        PetComposeAnchor("piku_clock_pomodoro_break",
            PetComposeMode.POSTER_SPLIT, 396, 500, 194)
    ).associateBy { it.assetDir }

    fun anchorFor(
        assetDir: String, frameWidthPx: Int
    ): PetComposeAnchor = anchors[assetDir] ?: PetComposeAnchor(
        assetDir, PetComposeMode.ANCHORED_SCENE,
        splitXPx = (frameWidthPx * 0.70f).toInt(),
        objectRightPx = (frameWidthPx * 0.96f).toInt(),
        contentLeftPx = (frameWidthPx * 0.30f).toInt())

    fun hasAnchor(assetDir: String): Boolean =
        assetDir in anchors

    data class Layout(
        /** dp per source px. */
        val scale: Float,
        val topDp: Float,
        /** Object zone left/right edges, dp. Constant
         *  across frames/progress by construction. */
        val objectLeftDp: Float,
        val objectRightDp: Float,
        /** Pet crop [0..split] left edge, dp. */
        val petCropLeftDp: Float,
        /** Full-frame left edge, dp (anchored/poster). */
        val frameLeftDp: Float,
        /** Visible scene content left edge, dp. */
        val sceneLeftDp: Float,
        /** Gap between pet crop end and object, dp. */
        val gapDp: Float,
        /** Feather the object seam (travel, gap open). */
        val featherSeam: Boolean,
        /** Left-wing label width available, dp. */
        val labelMaxWidthDp: Float
    )

    fun layout(
        anchor: PetComposeAnchor,
        frameWidthPx: Int,
        frameHeightPx: Int,
        stageWidthDp: Float,
        stageHeightDp: Float,
        progress: Float,
        rightmostPx: Int? = null,
        // Camera dead span inside the stage (already
        // includes lens clearance), null = no cutout
        // inside / preview. See wing-fit below.
        deadLeftDp: Float? = null,
        deadRightDp: Float? = null
    ): Layout {
        val insetY = if (stageHeightDp >= 50f) 4f else 3f
        val pad = if (stageWidthDp >= 200f) 16f else 10f
        // Whole-scene fit, both pill sizes: scale is
        // the smaller of height-fit and width-fit, so
        // the full content span (pet travel start ..
        // static object right edge) always fits inside
        // the pads — nothing cropped, pet never cut.
        // At nominal 312x55 / 136x41 height-fit already
        // satisfies width-fit for every enabled alert
        // (tightest: charging Mini, span 552px x 0.208
        // = 115.0dp in 116dp usable; its travel is the
        // in-frame run, crop travel ~1dp by design),
        // so nominal geometry is unchanged; a narrower
        // calibrated stage shrinks the scene to fit
        // instead of clipping the pet/object.
        val spanPx = max(1,
            anchor.objectRightPx - anchor.contentLeftPx)
        val heightScale = (stageHeightDp - 2f * insetY) /
            frameHeightPx
        val widthScale = max(0f,
            stageWidthDp - 2f * pad) / spanPx
        // CUTOUT WING-FIT (2026-12-27): a dead zone
        // splitting the Mini pill put every anchored
        // scene's pet body under the centre hole
        // (sceneLeft x58..75, dead x48..88) and its
        // label box across it. Anchored/poster scenes
        // now scale to fit the right wing whole
        // (sceneLeft = deadRight+4, object still
        // pinned right, label capped to the left
        // wing) — smaller pet, never a cut pet.
        // TRAVEL_SPLIT keeps height-fit: its span is
        // the run itself (charging wing-fit = 10dp
        // pet, unreadable); the object stays in the
        // right wing and the pet passes behind the
        // camera transiently, Dynamic-Island style,
        // settling to the wing-safe settle pill.
        // Max pill anchored scenes already sit right
        // of the hole; only their label is capped.
        val deadSplits = deadLeftDp != null &&
            deadRightDp != null &&
            deadLeftDp > pad &&
            deadRightDp < stageWidthDp - pad
        val wingScale = if (deadSplits &&
            stageWidthDp < 200f &&
            anchor.mode != PetComposeMode.TRAVEL_SPLIT
        ) max(0f, stageWidthDp - pad -
            (deadRightDp!! + PetCutoutSafe.SNUG_DP)) /
            spanPx else Float.MAX_VALUE
        val s = min(min(heightScale, widthScale),
            wingScale)
        // Centre vertically when width-fit shrank the
        // scene; at height-fit this is exactly insetY.
        val topDp = max(0f,
            (stageHeightDp - frameHeightPx * s) / 2f)
        val objectRight = stageWidthDp - pad
        return when (anchor.mode) {
            PetComposeMode.TRAVEL_SPLIT -> {
                val objectLeft = objectRight -
                    (anchor.objectRightPx -
                        anchor.splitXPx) * s
                val endPet = objectLeft -
                    anchor.splitXPx * s
                val startPet = pad -
                    anchor.contentLeftPx * s
                val raw = (progress /
                    anchor.travelCompleteAt)
                    .coerceIn(0f, 1f)
                // Smoothstep: gentle leave + arrival,
                // source stride carries the middle.
                val t = raw * raw * (3f - 2f * raw)
                val petLeft = startPet +
                    (endPet - startPet) * t
                val gap = objectLeft -
                    (petLeft + anchor.splitXPx * s)
                Layout(
                    scale = s, topDp = topDp,
                    objectLeftDp = objectLeft,
                    objectRightDp = objectRight,
                    petCropLeftDp = petLeft,
                    frameLeftDp = petLeft,
                    sceneLeftDp = petLeft +
                        anchor.contentLeftPx * s,
                    gapDp = gap,
                    featherSeam = gap > 10f,
                    labelMaxWidthDp = 0f)
            }
            else -> {
                val pinPx = if (anchor.pinRightmost &&
                    rightmostPx != null)
                    rightmostPx else anchor.objectRightPx
                val frameLeft = objectRight - pinPx * s
                val sceneLeft = frameLeft +
                    anchor.contentLeftPx * s
                Layout(
                    scale = s, topDp = topDp,
                    objectLeftDp = frameLeft +
                        anchor.splitXPx * s,
                    objectRightDp = objectRight,
                    petCropLeftDp = frameLeft,
                    frameLeftDp = frameLeft,
                    sceneLeftDp = sceneLeft,
                    gapDp = 0f,
                    featherSeam = false,
                    // Label box ends before the dead
                    // zone (label offset x12 Mini /
                    // x16 Max in PikuStorySurface).
                    labelMaxWidthDp = run {
                        var cap = sceneLeft - pad - 12f
                        if (deadSplits) {
                            val labelLeft =
                                if (stageWidthDp >= 200f)
                                    16f else 12f
                            cap = min(cap,
                                deadLeftDp!! - labelLeft)
                        }
                        cap.coerceAtLeast(0f)
                    })
            }
        }
    }
}

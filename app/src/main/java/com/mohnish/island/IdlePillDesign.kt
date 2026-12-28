package com.mohnish.island

import kotlin.math.max
import kotlin.math.min

/**
 * IDLE PILL REDESIGN (2026-12-27) — "one cluster, real
 * dead zone only".
 *
 * Root cause of the rejected screenshot (pet + 15:54
 * left, 66% right, wide empty middle): the old zones
 * hard-coded a phantom centre-notch dead zone
 * (x67..89) on EVERY phone. On the K12x the punch-hole
 * is top-LEFT and the centred 136x41 pill never contains
 * it, so ~35dp (26% of the pill) was reserved for a
 * camera that is not there. Idle also never received
 * the runtime [PillCutoutLogic.Layout] every other pill
 * gets — that plumbing is fixed in IslandPill.
 *
 * Design (Apple compact grammar, adapted): leading +
 * trailing read as ONE visual unit, snug against the
 * camera only when a camera actually splits the pill,
 * concentric margins, efficient use of space.
 *  - No cutout inside the pill (K12x left punch-hole,
 *    no-notch, synthetic-free previews): ONE centred
 *    cluster — [Piku in battery ring] time battery%.
 *    The ring arc IS the battery level (band colour,
 *    perimeter-arc grammar already locked for
 *    charging), so pet + battery are a single element,
 *    never a sticker beside a number. Interior gaps
 *    <= 8dp by construction; slack becomes symmetric
 *    outer padding, never a hole in the middle.
 *  - Centre notch really inside the pill: WINGS —
 *    pet ring hero centred in the leading wing,
 *    time over battery% snug to the camera in the
 *    trailing wing. (Measured: ring+% in one ~52dp
 *    wing forces pet 20dp + 10.5sp type — unreadable
 *    sticker territory. Stacked trailing text keeps
 *    pet 32dp and 15/14sp type at full size; it is
 *    the only stacked surface, wings mode only.)
 *  - Edge cutout inside the pill: cluster centred in
 *    the largest clear segment.
 *  - Wide notch / narrow calibrated pill: pet and
 *    type step down together, floors pet 20dp /
 *    type 11sp, before anything is dropped. Time and
 *    battery% are never dropped or truncated.
 *  - Pet OFF: time + battery icon + % (icon replaces
 *    the ring as the level visual), same geometry.
 *  - Charging bolt is a badge on the ring (no extra
 *    width); low battery keeps the red % alarm.
 *
 * Uniform shell rule untouched: this only places
 * content inside the caller's 136x41 (calibration
 * deltas apply uniformly, as before). Battery WAVE
 * (charging card) untouched — the ring is the locked
 * perimeter-arc grammar, not the wave.
 */
object IdlePillGeometry {

    enum class Mode { CLUSTER, WINGS }

    data class Zones(
        val mode: Mode,
        /** Ring outer diameter; 0 = no pet. */
        val petLeftDp: Float,
        val petSizeDp: Float,
        val timeLeftDp: Float,
        val timeWidthDp: Float,
        val timeFontSp: Float,
        /** Battery icon (pet OFF only); width 0 = none. */
        val batteryIconLeftDp: Float,
        val batteryIconWidthDp: Float,
        val batteryLeftDp: Float,
        val batteryWidthDp: Float,
        val batteryFontSp: Float,
        /** Real dead zone inside the pill; width 0 = none. */
        val deadLeftDp: Float,
        val deadRightDp: Float,
        /** Largest gap between neighbouring elements
         *  (dead zone excluded). The anti-empty-middle
         *  number: <= 8dp in every shipped geometry. */
        val maxInteriorGapDp: Float,
        val contentLeftDp: Float,
        val contentRightDp: Float,
        /** Wings only: time over battery% (Y offsets
         *  from pill centre; 0 = single line). */
        val stacked: Boolean = false,
        val timeYOffsetDp: Float = 0f,
        val batteryYOffsetDp: Float = 0f
    )

    private const val GAP_DP = 6f
    // Dead zone already includes 4dp camera clearance
    // (PillCutoutLogic), so snug = 3dp more = 7dp
    // from the lens.
    private const val WING_SNUG_DP = 3f
    // v4.2.81: 8dp edge pad (was 6). Owner screenshot:
    // stacked time/% kissed the pill's right edge — the
    // width model also under-measured '%' (below), so
    // glyphs overflowed their zone into the shell clip.
    private const val MIN_PAD_DP = 8f
    private const val BATTERY_ICON_W_DP = 20f
    private const val ICON_GAP_DP = 4f

    /** Tabular text width model (dp at 1x font scale),
     *  measured from the bundled Plus Jakarta SemiBold:
     *  tnum digit .600em, colon .347em, % 1.022em (!).
     *  The old model used % = .66em, under-measuring
     *  "54%" by ~5dp at 14sp — glyphs overflowed their
     *  zone and the shell clipped them at the right edge
     *  (owner 2026-12-28). Model is now wider than the
     *  real advances on every glyph, +3dp safety. */
    fun textWidthDp(text: String, fontSp: Float): Float {
        var em = 0f
        for (c in text) em += when {
            c.isDigit() -> 0.62f
            c == ':' -> 0.38f
            c == '%' -> 1.06f
            c == ' ' -> 0.32f
            else -> 0.60f
        }
        return em * fontSp + 3f
    }

    private data class Seg(val left: Float, val right: Float) {
        val width get() = right - left
    }

    /** Merged forbidden intervals clipped to the pill. */
    private fun deadIntervals(
        pillWidthDp: Float,
        forbidden: List<PillCutoutLogic.RectDp>
    ): List<Seg> {
        val raw = forbidden
            .map {
                Seg(
                    it.left.coerceIn(0f, pillWidthDp),
                    it.right.coerceIn(0f, pillWidthDp)
                )
            }
            .filter { it.width > 0.5f }
            .sortedBy { it.left }
        val merged = mutableListOf<Seg>()
        for (s in raw) {
            val last = merged.lastOrNull()
            if (last != null && s.left <= last.right) {
                merged[merged.lastIndex] =
                    Seg(last.left, max(last.right, s.right))
            } else merged += s
        }
        return merged
    }

    private fun segments(
        pillWidthDp: Float, dead: List<Seg>
    ): List<Seg> {
        val out = mutableListOf<Seg>()
        var cursor = 0f
        for (d in dead) {
            if (d.left > cursor) out += Seg(cursor, d.left)
            cursor = max(cursor, d.right)
        }
        if (cursor < pillWidthDp) out += Seg(cursor, pillWidthDp)
        return out.filter { it.width > 1f }
    }

    /**
     * Place idle content. [timeText]/[batteryText] null =
     * element hidden. [showPet] false = battery icon
     * carries the level instead of the ring.
     */
    fun zones(
        pillWidthDp: Float = 136f,
        pillHeightDp: Float = 41f,
        forbidden: List<PillCutoutLogic.RectDp> = emptyList(),
        showPet: Boolean,
        timeText: String?,
        batteryText: String?,
        fontScale: Float = 1f
    ): Zones {
        val fs = fontScale.coerceIn(0.85f, 1.6f)
        val dead = deadIntervals(pillWidthDp, forbidden)
        val segs = segments(pillWidthDp, dead)
            .ifEmpty { listOf(Seg(0f, pillWidthDp)) }
        val mainDead = dead.maxByOrNull { it.width }
        val largest = segs.maxByOrNull { it.width }!!

        val hasTime = !timeText.isNullOrBlank()
        val hasBatt = !batteryText.isNullOrBlank()
        val iconW = if (!showPet && hasBatt) BATTERY_ICON_W_DP
            else 0f

        // Element natural widths at a type/pet step.
        fun widths(pet: Float, timeSp: Float, battSp: Float):
            Triple<Float, Float, Float> {
            val t = if (hasTime)
                textWidthDp(timeText!!, timeSp) * fs else 0f
            var b = if (hasBatt)
                textWidthDp(batteryText!!, battSp) * fs else 0f
            if (iconW > 0f) b += iconW + ICON_GAP_DP
            return Triple(if (showPet) pet else 0f, t, b)
        }
        fun clusterWidth(pet: Float, timeSp: Float, battSp: Float): Float {
            val (p, t, b) = widths(pet, timeSp, battSp)
            val parts = listOf(p, t, b).filter { it > 0f }
            return parts.sum() + GAP_DP * max(0, parts.size - 1)
        }

        val petCap = min(34f, pillHeightDp - 7f).coerceAtLeast(20f)
        val petSteps = listOf(34f, 32f, 30f, 28f, 26f, 24f, 22f, 20f)
            .filter { it <= petCap + 0.01f }
            .ifEmpty { listOf(petCap) }
        val timeSteps =
            listOf(15f, 14.5f, 14f, 13.5f, 13f, 12.5f, 12f)

        // ---- CLUSTER in the largest clear segment ----
        // Prefer readable type, then pet presence.
        val combos = petSteps.flatMap { pet ->
            timeSteps.map { sp -> pet to sp }
        }.sortedWith(
            compareByDescending<Pair<Float, Float>> {
                it.second >= 14f
            }.thenByDescending { it.first >= 28f }
                .thenByDescending { it.second }
                .thenByDescending { it.first })
        for ((pet, sp) in combos) {
            val battSp = sp - 1f
            val w = clusterWidth(pet, sp, battSp)
            if (w + 2 * MIN_PAD_DP <= largest.width) {
                return build(
                    Mode.CLUSTER, largest, mainDead,
                    pet, sp, battSp, widths(pet, sp, battSp),
                    iconW, centreInSegment = true
                )
            }
        }

        // ---- WINGS around a real splitting dead zone ----
        if (mainDead != null) {
            val leftSeg = segs.filter { it.right <= mainDead.left + 0.01f }
                .maxByOrNull { it.width }
            val rightSeg = segs.filter { it.left >= mainDead.right - 0.01f }
                .maxByOrNull { it.width }
            if (leftSeg != null && rightSeg != null &&
                leftSeg.width >= 30f && rightSeg.width >= 30f
            ) {
                wings(
                    leftSeg, rightSeg, mainDead, showPet,
                    hasTime, hasBatt, timeText, batteryText,
                    iconW, petSteps, fs
                )?.let { return it }
            }
        }

        // ---- Shrink-to-fit cluster (never drop/truncate) ----
        // v4.2.81: shrink far enough that BOTH 10dp edge
        // pads survive (large font scale + "100%").
        var pet = if (showPet) 20f else 0f
        var sp = 12f
        while (sp > 10f &&
            clusterWidth(pet, sp, sp - 0.5f) +
                2 * MIN_PAD_DP > largest.width
        ) sp -= 0.5f
        while (pet > 18f &&
            clusterWidth(pet, sp, sp - 0.5f) +
                2 * MIN_PAD_DP > largest.width
        ) pet -= 1f
        return build(
            Mode.CLUSTER, largest, mainDead,
            pet, sp, sp - 0.5f, widths(pet, sp, sp - 0.5f),
            iconW, centreInSegment = true
        )
    }

    /** Wings: time snug left of camera, ring+% (or
     *  icon+%) snug right. Variants with a missing
     *  element put pet/time on the side that fits. */
    private fun wings(
        leftSeg: Seg, rightSeg: Seg, dead: Seg,
        showPet: Boolean, hasTime: Boolean, hasBatt: Boolean,
        timeText: String?, batteryText: String?,
        iconW: Float, petSteps: List<Float>, fs: Float
    ): Zones? {
        // Full house: pet hero leading wing, stacked
        // time/battery trailing wing (see header).
        if (showPet && hasTime && hasBatt) {
            val pet = petSteps.firstOrNull {
                it + 10f <= leftSeg.width
            } ?: 20f
            for (sp in listOf(15f, 14.5f, 14f, 13.5f, 13f, 12.5f, 12f, 11.5f, 11f, 10.5f, 10f)) {
                val timeW = textWidthDp(timeText!!, sp) * fs
                val battSp = sp - 1f
                val battW = textWidthDp(batteryText!!, battSp) * fs
                val blockW = max(timeW, battW)
                if (blockW + WING_SNUG_DP +
                    MIN_PAD_DP > rightSeg.width) continue
                val petLeft = leftSeg.left +
                    (leftSeg.width - pet) / 2f
                val blockLeft = dead.right + WING_SNUG_DP
                return finish(
                    Mode.WINGS, petLeft, pet,
                    blockLeft, timeW, sp,
                    0f, 0f, blockLeft, battW, battSp,
                    dead, stacked = true)
            }
            return null
        }
        // Left element: time (else pet). Right: pet+% /
        // icon+% / time / % alone.
        val leftIsTime = hasTime
        val rightHasPet = showPet && hasTime
        // Type steps, largest first.
        for (sp in listOf(15f, 14.5f, 14f, 13.5f, 13f, 12.5f, 12f, 11.5f)) {
            val battSp = sp - 1f
            val timeW = if (hasTime)
                textWidthDp(timeText!!, sp) * fs else 0f
            val battW = if (hasBatt)
                textWidthDp(batteryText!!, battSp) * fs else 0f
            val iconSteps = if (iconW > 0f)
                listOf(20f, 18f, 16f, 14f, 12f, 0f) else listOf(0f)
            for (iconW2 in iconSteps) {
            val iconPart = if (iconW2 > 0f)
                iconW2 + ICON_GAP_DP else 0f
            for (pet in petSteps + 20f) {
                val leftW = when {
                    leftIsTime -> timeW
                    showPet -> pet
                    else -> 0f
                }
                val rightW = when {
                    rightHasPet && hasBatt -> pet + ICON_GAP_DP + battW
                    rightHasPet -> pet
                    hasBatt -> iconPart + battW
                    hasTime && !leftIsTime -> timeW
                    else -> 0f
                }
                if (leftW + WING_SNUG_DP + MIN_PAD_DP > leftSeg.width) continue
                if (rightW + WING_SNUG_DP + MIN_PAD_DP > rightSeg.width) continue
                // Anchor snug to the dead zone both sides.
                val leftLeft = (dead.left - WING_SNUG_DP - leftW)
                    .coerceAtLeast(MIN_PAD_DP)
                val rightLeft = dead.right + WING_SNUG_DP
                var petLeft = 0f; var petSize = 0f
                var timeLeft = 0f; var timeWidth = 0f
                var iconLeft = 0f; var battLeft = 0f; var battWidth = 0f
                if (leftIsTime) {
                    timeLeft = leftLeft; timeWidth = timeW
                } else if (showPet) {
                    petLeft = leftLeft; petSize = pet
                }
                var x = rightLeft
                if (rightHasPet) {
                    petLeft = x; petSize = pet
                    x += pet + ICON_GAP_DP
                }
                if (hasBatt) {
                    if (iconW2 > 0f) { iconLeft = x; x += iconPart }
                    battLeft = x; battWidth = battW
                } else if (hasTime && !leftIsTime) {
                    timeLeft = x; timeWidth = timeW
                }
                return finish(
                    Mode.WINGS, petLeft, petSize,
                    timeLeft, timeWidth, sp,
                    iconLeft, iconW2, battLeft, battWidth, battSp,
                    dead
                )
            }
            }
        }
        return null
    }

    private fun build(
        mode: Mode, seg: Seg, dead: Seg?,
        pet: Float, timeSp: Float, battSp: Float,
        widths: Triple<Float, Float, Float>,
        iconW: Float, centreInSegment: Boolean
    ): Zones {
        val (petW, timeW, battBlockW) = widths
        val parts = listOf(petW, timeW, battBlockW)
            .filter { it > 0f }
        val total = parts.sum() +
            GAP_DP * max(0, parts.size - 1)
        var x = if (centreInSegment)
            seg.left + (seg.width - total) / 2f else seg.left
        // Never start left of the pad (left cut) and never
        // end past the right pad (right cut, v4.2.81): if
        // the cluster is wider than the segment allows,
        // the right edge wins — the shell clip is there.
        x = x.coerceAtMost(
            seg.right - MIN_PAD_DP - total)
        x = x.coerceAtLeast(max(seg.left, MIN_PAD_DP))
        var petLeft = 0f; var timeLeft = 0f
        var iconLeft = 0f; var battLeft = 0f; var battW = 0f
        if (petW > 0f) { petLeft = x; x += petW + GAP_DP }
        if (timeW > 0f) { timeLeft = x; x += timeW + GAP_DP }
        if (battBlockW > 0f) {
            if (iconW > 0f) {
                iconLeft = x; x += iconW + ICON_GAP_DP
            }
            battLeft = x; battW = battBlockW -
                if (iconW > 0f) iconW + ICON_GAP_DP else 0f
        }
        return finish(
            mode, petLeft, petW, timeLeft, timeW, timeSp,
            iconLeft, iconW, battLeft, battW, battSp, dead
        )
    }

    private fun finish(
        mode: Mode,
        petLeft: Float, petSize: Float,
        timeLeft: Float, timeWidth: Float, timeSp: Float,
        iconLeft: Float, iconW: Float,
        battLeft: Float, battWidth: Float, battSp: Float,
        dead: Seg?, stacked: Boolean = false
    ): Zones {
        val rects = mutableListOf<Pair<Float, Float>>()
        if (petSize > 0f) rects += petLeft to petLeft + petSize
        if (timeWidth > 0f) rects += timeLeft to timeLeft + timeWidth
        if (iconW > 0f) rects += iconLeft to iconLeft + iconW
        if (battWidth > 0f) rects += battLeft to battLeft + battWidth
        rects.sortBy { it.first }
        var maxGap = 0f
        for (i in 1 until rects.size) {
            val gap = rects[i].first - rects[i - 1].second
            // A gap containing the dead zone is the
            // camera, not empty waste.
            val crossesDead = dead != null &&
                rects[i - 1].second <= dead.left + 0.01f &&
                rects[i].first >= dead.right - 0.01f
            if (!crossesDead) maxGap = max(maxGap, gap)
        }
        return Zones(
            mode = mode,
            petLeftDp = petLeft, petSizeDp = petSize,
            timeLeftDp = timeLeft, timeWidthDp = timeWidth,
            timeFontSp = timeSp,
            batteryIconLeftDp = iconLeft,
            batteryIconWidthDp = iconW,
            batteryLeftDp = battLeft,
            batteryWidthDp = battWidth,
            batteryFontSp = battSp,
            deadLeftDp = dead?.left ?: 0f,
            deadRightDp = dead?.right ?: 0f,
            maxInteriorGapDp = maxGap,
            contentLeftDp = rects.minOfOrNull { it.first } ?: 0f,
            contentRightDp = rects.maxOfOrNull { it.second } ?: 0f,
            stacked = stacked,
            timeYOffsetDp = if (stacked) -8.5f else 0f,
            batteryYOffsetDp = if (stacked) 8.5f else 0f
        )
    }
}

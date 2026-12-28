package com.mohnish.island

import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.spring
import kotlin.math.exp
import kotlin.math.sin
import kotlin.math.ln
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Unified island motion system (v4.2.43 animation headline).
 *
 * One token table drives every geometry/content animation in
 * OverlayController: arrival, expand, collapse, morph, stack
 * reorder, dismiss and swipe-swap. Pure values/decisions only;
 * Compose adapters (spring()/tween()) live in OverlayController,
 * so this file unit-tests without Android.
 *
 * Design rules (research-2026-12-21-animation-rebuild spec:
 * Apple calm springs stiffness 128-264 / damping 0.62-0.97 by
 * transition, ColorOS overlap, Droidtools asymmetric collapse;
 * competitor-snappy values live in the Snappy preset):
 *  - Geometry is always a spring, never a tween: springs are
 *    interruptible and retarget mid-flight keeping velocity, so
 *    expand->collapse, swap->supersede and fling->settle never
 *    jump or restart from zero velocity.
 *  - Overshoot only where the island is "liquid": arrival,
 *    expand and swap-grow settle with ~1-2% overshoot (inside
 *    the +/-3% geometry clamp). Exits never bounce: collapse,
 *    pill exit, card exit and dismiss are near-critically
 *    damped, and exits are always faster than entrances.
 *  - Content crossfade is timed off the geometry spring that
 *    carries it (delay/duration derived from its settle time),
 *    never an independent hardcoded delay: shell first, content
 *    lands as the shell settles.
 *  - Presets (Smooth/Snappy/Bouncy) transform the whole table,
 *    they do not fork it: Snappy stiffens, Bouncy loosens
 *    damping above per-interaction safety floors.
 *  - Reduced motion (system animator duration scale 0) removes
 *    overshoot, stagger and holds and collapses every spring
 *    to a fast critically-damped settle; fades cap at 90ms.
 */
object IslandMotion {

    /** Spring token: damping ratio (zeta) + stiffness (k). */
    data class Spring(val damping: Float, val stiffness: Float)

    /** Cubic-bezier easing token (control points only). */
    data class Easing(
        val x1: Float, val y1: Float, val x2: Float, val y2: Float
    )

    /** Fade token: duration + start delay + easing. */
    data class Fade(
        val durationMs: Int,
        val delayMs: Int = 0,
        val easing: Easing = EASE_OUT
    )

    /** Fast start, long soft tail: entrances and content-in. */
    val EASE_OUT = Easing(0f, 0f, 0.2f, 1f)

    /** Symmetric ease: content-out and crossfades. */
    val EASE_IN_OUT = Easing(0.4f, 0f, 0.2f, 1f)

    /** Exit ease: quick departure, no lingering tail. */
    val EASE_EXIT = Easing(0.4f, 0f, 1f, 1f)

    data class Tokens(
        // Geometry springs.
        val expand: Spring,
        val collapse: Spring,
        val arrival: Spring,
        val pillExit: Spring,
        val swapShrink: Spring,
        val swapGrow: Spring,
        val supersedeShrink: Spring,
        val supersedeGrow: Spring,
        val pillWidth: Spring,
        val stackHeight: Spring,
        val cardEnter: Spring,
        val cardExit: Spring,
        val reorder: Spring,
        val swipeSettle: Spring,
        val swipeDismiss: Spring,
        val reveal: Spring,
        val replyGlide: Spring,
        val centreShift: Spring,
        // Content fades (durations; delays derived below).
        val contentIn: Fade,
        val contentOut: Fade,
        val crossfade: Fade,
        val condensedFade: Fade,
        val trayFade: Fade,
        val dismissFade: Fade,
        val collapseHeightFade: Fade,
        val scrollGlide: Fade,
        val indicatorFade: Fade,
        val arcColourFade: Fade,
        // Scalars.
        val dragOmega: Float,
        val staggerMs: Long,
        val enterBaseDelayMs: Long,
        val enterDelayCapMs: Long,
        val addDelayMs: Long,
        val swapHoldMs: Long,
        val swapCrossMs: Long,
        val supersedeCrossMs: Long,
        val dismissCollapseDelayMs: Long,
        val dismissSettleDelayMs: Long,
        val reducedMotion: Boolean
    ) {
        /** Content-in delay matched to its geometry spring:
         *  content starts once the shell is ~55% grown (spec
         *  delay 70-150ms), capped at 150ms. */
        fun contentInDelayMs(geometry: Spring): Int =
            if (reducedMotion) 0
            else minOf(
                (settleMs(geometry) * 0.30f).roundToInt(), 150
            )

        /** Stack enter delay for [index] (0 = top card rides the
         *  shell, lower cards stagger in bottom-up order). */
        fun enterDelayMs(index: Int, isNewCard: Boolean): Long = when {
            reducedMotion || index <= 0 -> 0L
            isNewCard -> addDelayMs
            else -> minOf(
                enterBaseDelayMs + staggerMs * (index - 1),
                enterDelayCapMs
            )
        }
    }

    /**
     * Smooth base table = spec Apple-calm values. Settle
     * times (1% envelope): expand ~460ms, collapse ~355ms,
     * arrival ~490ms, pill exit ~335ms; perceived motion
     * lands well before the envelope tail. Swap overlaps
     * shrink/grow at the waist (~350ms total), supersede
     * crosses sooner. Overshoot: liquid entrances 1-2%,
     * every exit <0.1%.
     */
    private fun smooth() = Tokens(
        // EXPAND 0.81-0.82/141-160; COLLAPSE 0.93/192
        // (asymmetric: exit faster, waist-jelly in geometry).
        expand = Spring(0.82f, 150f),
        collapse = Spring(0.93f, 192f),
        // APPEAR routine 0.79/128-169.
        arrival = Spring(0.79f, 140f),
        // DISMISS pill->hidden 0.97/202 calm.
        pillExit = Spring(0.97f, 202f),
        // SWAP hand-over 0.82/155 through the waist (see
        // waistProgress), phases overlapped, no hold.
        swapShrink = Spring(0.82f, 155f),
        swapGrow = Spring(0.82f, 155f),
        // QUICK-ALERT preempt 0.70-0.80/190-520 snappy.
        supersedeShrink = Spring(0.80f, 300f),
        supersedeGrow = Spring(0.78f, 240f),
        pillWidth = Spring(1.00f, 260f),
        // Stack glide 0.88/300, stagger 24ms.
        stackHeight = Spring(0.88f, 300f),
        cardEnter = Spring(0.88f, 300f),
        cardExit = Spring(0.95f, 340f),
        reorder = Spring(0.88f, 300f),
        // Snap-back 0.85/500 with finger velocity; swipe exit
        // velocity-seeded, near-critical so it never returns.
        swipeSettle = Spring(0.85f, 500f),
        swipeDismiss = Spring(0.95f, 300f),
        reveal = Spring(0.88f, 340f),
        replyGlide = Spring(0.92f, 264f),
        centreShift = Spring(0.85f, 300f),
        contentIn = Fade(160, easing = EASE_OUT),
        contentOut = Fade(110, easing = EASE_EXIT),
        crossfade = Fade(150, easing = EASE_IN_OUT),
        condensedFade = Fade(170, easing = EASE_IN_OUT),
        trayFade = Fade(110, easing = EASE_EXIT),
        dismissFade = Fade(180, easing = EASE_EXIT),
        collapseHeightFade = Fade(200, easing = EASE_IN_OUT),
        scrollGlide = Fade(300, easing = EASE_IN_OUT),
        indicatorFade = Fade(260, easing = EASE_IN_OUT),
        arcColourFade = Fade(220, easing = EASE_IN_OUT),
        dragOmega = 21f,
        staggerMs = 24L,
        enterBaseDelayMs = 72L,
        enterDelayCapMs = 144L,
        addDelayMs = 36L,
        swapHoldMs = 0L,
        swapCrossMs = 150L,
        supersedeCrossMs = 110L,
        dismissCollapseDelayMs = 150L,
        dismissSettleDelayMs = 200L,
        reducedMotion = false
    )

    /**
     * Whole-table preset transform. Snappy: stiffness x1.5,
     * damping +0.05 (capped at critical), fades/delays x0.78.
     * Bouncy: stiffness x0.92, damping -0.13 above floors
     * (exits >= 0.90 so a dismissal never bounces back into
     * view, pill width >= 0.82, everything else >= 0.68),
     * fades x1.05, delays x1.15.
     */
    fun tokens(
        preset: AnimPresetLogic.Preset,
        reducedMotion: Boolean = false
    ): Tokens {
        val base = smooth()
        val presetTokens = when (preset) {
            AnimPresetLogic.Preset.SMOOTH -> base
            // Snappy = competitor field values (spec):
            // expand 380/0.74, appear 280/0.60, rest of the
            // table stiffened x2.2 (speed^2 scaling).
            AnimPresetLogic.Preset.SNAPPY -> transform(
                base,
                stiffnessScale = 2.2f,
                dampingDelta = -0.04f,
                fadeScale = 0.78f,
                delayScale = 0.72f,
                dragOmega = 27f
            ).copy(
                expand = Spring(0.74f, 380f),
                arrival = Spring(0.60f, 280f),
                swapGrow = Spring(0.74f, 340f)
            )
            AnimPresetLogic.Preset.BOUNCY -> transform(
                base,
                stiffnessScale = 0.92f,
                dampingDelta = -0.13f,
                fadeScale = 1.05f,
                delayScale = 1.15f,
                dragOmega = 17f
            )
        }
        return if (reducedMotion) {
            reduced(presetTokens)
        } else {
            presetTokens
        }
    }

    /** Reduced motion from the system animator duration scale:
     *  exactly 0 means the user turned animations off. */
    fun isReducedMotion(animatorDurationScale: Float): Boolean =
        animatorDurationScale == 0f

    private fun transform(
        t: Tokens,
        stiffnessScale: Float,
        dampingDelta: Float,
        fadeScale: Float,
        delayScale: Float,
        dragOmega: Float
    ): Tokens {
        fun spring(s: Spring, floor: Float) = Spring(
            damping = (s.damping + dampingDelta)
                .coerceIn(floor, 1.0f),
            stiffness = s.stiffness * stiffnessScale
        )
        fun fade(f: Fade) = f.copy(
            durationMs = (f.durationMs * fadeScale).roundToInt()
                .coerceAtLeast(1),
            delayMs = (f.delayMs * delayScale).roundToInt()
        )
        fun delay(ms: Long) = (ms * delayScale).roundToInt()
            .toLong().coerceAtLeast(0L)
        return t.copy(
            expand = spring(t.expand, 0.68f),
            collapse = spring(t.collapse, 0.80f),
            arrival = spring(t.arrival, 0.68f),
            pillExit = spring(t.pillExit, 0.90f),
            swapShrink = spring(t.swapShrink, 0.90f),
            swapGrow = spring(t.swapGrow, 0.68f),
            supersedeShrink = spring(t.supersedeShrink, 0.90f),
            supersedeGrow = spring(t.supersedeGrow, 0.68f),
            pillWidth = spring(t.pillWidth, 0.82f),
            stackHeight = spring(t.stackHeight, 0.72f),
            cardEnter = spring(t.cardEnter, 0.68f),
            cardExit = spring(t.cardExit, 0.90f),
            reorder = spring(t.reorder, 0.75f),
            swipeSettle = spring(t.swipeSettle, 0.75f),
            swipeDismiss = spring(t.swipeDismiss, 0.90f),
            reveal = spring(t.reveal, 0.75f),
            replyGlide = spring(t.replyGlide, 0.85f),
            centreShift = spring(t.centreShift, 0.80f),
            contentIn = fade(t.contentIn),
            contentOut = fade(t.contentOut),
            crossfade = fade(t.crossfade),
            condensedFade = fade(t.condensedFade),
            trayFade = fade(t.trayFade),
            dismissFade = fade(t.dismissFade),
            collapseHeightFade = fade(t.collapseHeightFade),
            scrollGlide = fade(t.scrollGlide),
            indicatorFade = fade(t.indicatorFade),
            arcColourFade = fade(t.arcColourFade),
            dragOmega = dragOmega,
            staggerMs = delay(t.staggerMs),
            enterBaseDelayMs = delay(t.enterBaseDelayMs),
            enterDelayCapMs = delay(t.enterDelayCapMs),
            addDelayMs = delay(t.addDelayMs),
            swapHoldMs = delay(t.swapHoldMs),
            swapCrossMs = delay(t.swapCrossMs),
            supersedeCrossMs = delay(t.supersedeCrossMs),
            dismissCollapseDelayMs = delay(
                t.dismissCollapseDelayMs
            ),
            dismissSettleDelayMs = delay(t.dismissSettleDelayMs)
        )
    }

    /** Reduced motion: no overshoot anywhere, fast critical
     *  settle, 120-200ms fades, no stagger/hold/delay. */
    private fun reduced(t: Tokens): Tokens {
        fun spring(s: Spring) = Spring(
            damping = 1.0f,
            stiffness = maxOf(s.stiffness, 600f)
        )
        // Spec reduced motion: 120-200ms fade, no overshoot/
        // waist/blur/stagger; drag stays 1:1.
        fun fade(f: Fade) = f.copy(
            durationMs = f.durationMs.coerceIn(120, 200),
            delayMs = 0
        )
        return t.copy(
            expand = spring(t.expand),
            collapse = spring(t.collapse),
            arrival = spring(t.arrival),
            pillExit = spring(t.pillExit),
            swapShrink = spring(t.swapShrink),
            swapGrow = spring(t.swapGrow),
            supersedeShrink = spring(t.supersedeShrink),
            supersedeGrow = spring(t.supersedeGrow),
            pillWidth = spring(t.pillWidth),
            stackHeight = spring(t.stackHeight),
            cardEnter = spring(t.cardEnter),
            cardExit = spring(t.cardExit),
            reorder = spring(t.reorder),
            swipeSettle = spring(t.swipeSettle),
            swipeDismiss = spring(t.swipeDismiss),
            reveal = spring(t.reveal),
            replyGlide = spring(t.replyGlide),
            centreShift = spring(t.centreShift),
            contentIn = fade(t.contentIn),
            contentOut = fade(t.contentOut),
            crossfade = fade(t.crossfade),
            condensedFade = fade(t.condensedFade),
            trayFade = fade(t.trayFade),
            dismissFade = fade(t.dismissFade),
            collapseHeightFade = fade(t.collapseHeightFade),
            scrollGlide = fade(t.scrollGlide),
            indicatorFade = fade(t.indicatorFade),
            arcColourFade = fade(t.arcColourFade),
            dragOmega = maxOf(t.dragOmega, 30f),
            staggerMs = 0L,
            enterBaseDelayMs = 0L,
            enterDelayCapMs = 0L,
            addDelayMs = 0L,
            swapHoldMs = 0L,
            swapCrossMs = 0L,
            supersedeCrossMs = 0L,
            dismissCollapseDelayMs = 0L,
            dismissSettleDelayMs = 0L,
            reducedMotion = true
        )
    }

    /** Angular frequency omega = sqrt(stiffness). */
    fun omega(spring: Spring): Float = sqrt(spring.stiffness)

    /**
     * Peak overshoot as a fraction of travel (0.01 = 1%).
     * Critically/over-damped springs never overshoot.
     */
    fun overshootFraction(spring: Spring): Float {
        val z = spring.damping
        if (z >= 1f) return 0f
        return exp(
            (-Math.PI * z / sqrt(1f - z * z)).toFloat()
        )
    }

    /**
     * Approximate settle time to a 1% envelope, ms. Under-
     * damped: ln(100) / (zeta * omega). Critical: the
     * (1 + omega t) e^(-omega t) envelope reaches 1% near
     * omega t = 6.6.
     */
    fun settleMs(spring: Spring): Int {
        val w = omega(spring)
        val seconds = if (spring.damping >= 1f) {
            6.6f / w
        } else {
            ln(100f) / (spring.damping * w)
        }
        return (seconds * 1000f).roundToInt()
    }

    /**
     * Velocity-aware critically-damped spring-back position:
     * x(t) = [x0 + (v0 + omega x0) t] e^(-omega t). Carrying
     * the release velocity [velocityPxPerSec] means a flick
     * toward centre lands faster and a flick away first
     * travels out, exactly like a physical spring; with zero
     * velocity this is PillTransitionLogic.springBackOffset.
     */
    fun springBackOffset(
        fromPx: Float,
        velocityPxPerSec: Float,
        elapsedMs: Long,
        omega: Float
    ): Float {
        if (elapsedMs <= 0L) return fromPx
        val t = elapsedMs / 1000f
        return (fromPx + (velocityPxPerSec + omega * fromPx) * t) *
            exp(-omega * t)
    }

    /** Pill width for a spring-driven width progress: the
     *  +/-3% overshoot band passes through (liquid settle
     *  past the 136dp token, then back), unlike the old
     *  0..1 clamp that flattened every arrival. */
    fun pillWidthDp(widthProgress: Float, fullWidthDp: Float): Float =
        AnimTokens.PILL_MIN_WIDTH_DP +
            (fullWidthDp - AnimTokens.PILL_MIN_WIDTH_DP) *
            widthProgress.coerceIn(-0.03f, 1.03f)

    /** Swap waist: hand-over passes through ~108dp on the
     *  136dp token (spec), never shrinking to the cutout dot.
     *  As width progress: (108-28)/(136-28) = 0.74. */
    fun waistProgress(fullWidthDp: Float): Float {
        val waistDp = fullWidthDp * (108f / 136f)
        return ((waistDp - AnimTokens.PILL_MIN_WIDTH_DP) /
            (fullWidthDp - AnimTokens.PILL_MIN_WIDTH_DP))
            .coerceIn(0.5f, 0.9f)
    }

    /**
     * Collapse waist-jelly (spec): as the shell lands, width
     * squeezes toward ~0.72x token then pops back to exactly
     * the token, height bumps +2dp, top lifts -2.5dp. One
     * bump function of morph progress s (1 expanded, 0 pill),
     * zero at both ends so resting geometry is exact and
     * reversing mid-collapse is continuous. Returns
     * (widthFactor, heightBumpDp, topLiftDp).
     */
    fun waistJelly(s: Float): Triple<Float, Float, Float> {
        val x = (1f - s / 0.18f).coerceIn(0f, 1f)
        if (x <= 0f || x >= 1f) return Triple(1f, 0f, 0f)
        val bump = sin((Math.PI * x).toFloat())
        return Triple(
            1f - 0.30f * bump, 2f * bump, -2.5f * bump
        )
    }

    /**
     * Single content-alpha window for both directions (spec:
     * outgoing gone by progress ~0.35, incoming full by
     * ~0.85). One function of s means reversing mid-morph
     * can never pop alpha the way the old expand/collapse
     * windows did (0.11 vs 0.57 at s=0.5).
     */
    fun contentAlpha(s: Float): Float =
        ((s - 0.35f) / 0.50f).coerceIn(0f, 1f)

    /** Content blur radius (dp) matched to the alpha window:
     *  8dp while content is invisible, 0 once landed. */
    fun contentBlurDp(s: Float): Float =
        8f * (1f - contentAlpha(s))

    // -- Settings/toolbox/popup springs (folded in from the
    // duplicate IslandMotion in LiquidGlass.kt, J3; single
    // motion source for the whole app). Values aligned to
    // spec press/pop ranges, calm page glide.
    /** Popup card pop (ImportantPopup, Save, Telegram). */
    fun popup(): SpringSpec<Float> =
        spring(dampingRatio = 0.76f, stiffness = 460f)

    /** Page push/pop slide. */
    fun page(): SpringSpec<androidx.compose.ui.unit.IntOffset> =
        spring(dampingRatio = 0.88f, stiffness = 300f)

    /** Segmented / tab bubble glide. */
    fun <T> glide(): SpringSpec<T> =
        spring(dampingRatio = 0.84f, stiffness = 420f)

    /** Expand/shrink (selection bars, Later row). */
    fun glideSize(): SpringSpec<androidx.compose.ui.unit.IntSize> =
        spring(dampingRatio = 0.88f, stiffness = 340f)

    /** Tile / chip entrance + press settle. */
    fun <T> pop(): SpringSpec<T> =
        spring(dampingRatio = 0.74f, stiffness = 560f)

    /** Press-down feedback (spec press squish range). */
    fun press(): SpringSpec<Float> =
        spring(dampingRatio = 0.85f, stiffness = 900f)
}

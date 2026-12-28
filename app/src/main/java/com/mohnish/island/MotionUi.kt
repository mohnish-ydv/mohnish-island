package com.mohnish.island

import android.provider.Settings
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

/**
 * App-wide motion helpers (Track B): one calm Apple-style
 * vocabulary for settings / toolbox-adjacent panels /
 * scanner / QR studio, built only on the existing
 * [IslandMotion] springs (press / pop / glide / page /
 * popup / glideSize) so every surface feels like the
 * island. No new tokens, no tweens for geometry.
 *
 * Rules: press = small squish + spring back (never a
 * ripple), entrances rise a few dp while fading (stagger
 * capped, first items only), exits are faster and never
 * overshoot, selection pops once. System animations-off
 * (animator scale 0) snaps entrances and kills overshoot.
 */
object MotionUi {

    // Spec builders are plain functions (AnimatedContent's
    // transitionSpec is not a composable scope): capture
    // rememberMotionReduced() before the AnimatedContent
    // and pass it in.
    /** Panel / card swap in: fade + gentle pop + rise. */
    fun panelEnter(reduced: Boolean = false): EnterTransition =
        if (reduced) fadeIn(tween(90))
        else fadeIn(tween(200, easing = FastOutSlowInEasing)) +
            scaleIn(IslandMotion.popup(), initialScale = 0.96f) +
            slideInVertically(IslandMotion.glide()) { it / 14 }

    /** Panel / card swap out: quick fade, no bounce back. */
    fun panelExit(reduced: Boolean = false): ExitTransition =
        if (reduced) fadeOut(tween(90))
        else fadeOut(tween(140, easing = FastOutSlowInEasing)) +
            scaleOut(tween(140), targetScale = 0.98f)

    /** Accordion / inline section open. */
    fun expandEnter(reduced: Boolean = false): EnterTransition =
        if (reduced) fadeIn(tween(90))
        else fadeIn(tween(180, easing = FastOutSlowInEasing)) +
            expandVertically(IslandMotion.glideSize())

    /** Accordion / inline section close (faster than open). */
    fun expandExit(reduced: Boolean = false): ExitTransition =
        if (reduced) fadeOut(tween(90))
        else fadeOut(tween(130, easing = FastOutSlowInEasing)) +
            shrinkVertically(IslandMotion.glideSize())

    /**
     * Page / step push-pop. [dir] +1 forward, -1 back;
     * travel is a fraction of width (shell first, content
     * fades in as it lands), matching SettingsRoot.
     */
    fun pageEnter(
        dir: Int, fraction: Int = 6, reduced: Boolean = false
    ): EnterTransition =
        if (reduced) fadeIn(tween(90))
        else fadeIn(tween(160, easing = FastOutSlowInEasing)) +
            scaleIn(
                spring(dampingRatio = 0.90f, stiffness = 420f),
                initialScale = 0.982f
            ) +
            slideInHorizontally(IslandMotion.page()) {
                dir * it / fraction
            }

    fun pageExit(
        dir: Int, fraction: Int = 12, reduced: Boolean = false
    ): ExitTransition =
        if (reduced) fadeOut(tween(90))
        else fadeOut(tween(140, easing = FastOutSlowInEasing)) +
            slideOutHorizontally(IslandMotion.page()) {
                -dir * it / fraction
            }
}

/** True when the user turned system animations off. */
@Composable
fun rememberMotionReduced(): Boolean {
    val context = LocalContext.current
    return remember(context) {
        val scale = try {
            Settings.Global.getFloat(
                context.contentResolver,
                Settings.Global.ANIMATOR_DURATION_SCALE, 1f
            )
        } catch (t: Throwable) { 1f }
        IslandMotion.isReducedMotion(scale)
    }
}

/**
 * Press squish driven by an existing [source] (for rows
 * that already own their interaction source). Release
 * springs back with a whisper of overshoot via
 * [IslandMotion.press].
 */
@Composable
fun Modifier.motionPress(
    source: MutableInteractionSource,
    pressedScale: Float = 0.97f
): Modifier {
    val pressed by source.collectIsPressedAsState()
    val reduced = rememberMotionReduced()
    val scale by animateFloatAsState(
        targetValue = if (pressed) pressedScale else 1f,
        animationSpec = if (reduced) {
            spring(dampingRatio = 1f, stiffness = 900f)
        } else IslandMotion.press(),
        label = "motionPress"
    )
    return this.graphicsLayer {
        scaleX = scale
        scaleY = scale
    }
}

/**
 * Clickable with press squish instead of a ripple — the
 * app-wide button/tile/chip feedback. Semantics stay the
 * caller's job (add them before this in the chain).
 */
@Composable
fun Modifier.motionClickable(
    pressedScale: Float = 0.97f,
    enabled: Boolean = true,
    onClick: () -> Unit
): Modifier {
    val source = remember { MutableInteractionSource() }
    return this
        .motionPress(source, pressedScale)
        .clickable(
            interactionSource = source,
            indication = null,
            enabled = enabled
        ) { onClick() }
}

/**
 * One-shot entrance: fade + small rise + settle, staggered
 * by [index] (28ms steps, capped at the 8th item so long
 * lists never queue). Replays only when [key] changes.
 * Alpha never starts at 0, so a page switch underneath
 * never flashes empty.
 */
@Composable
fun Modifier.motionEnter(
    index: Int = 0,
    key: Any? = Unit,
    riseDp: Float = 10f
): Modifier {
    val reduced = rememberMotionReduced()
    val progress = remember(key) { Animatable(0f) }
    LaunchedEffect(key, reduced) {
        if (reduced) {
            progress.snapTo(1f)
        } else {
            if (index > 0) {
                delay(minOf(index, 7) * 28L)
            }
            progress.animateTo(1f, IslandMotion.pop())
        }
    }
    val risePx = with(LocalDensity.current) { riseDp.dp.toPx() }
    val v = progress.value
    return this.graphicsLayer {
        alpha = (0.35f + 0.65f * v).coerceIn(0f, 1f)
        translationY = (1f - v) * risePx
        val s = 0.985f + 0.015f * v
        scaleX = s
        scaleY = s
    }
}

/** Selection pop: settles slightly larger while selected. */
@Composable
fun Modifier.motionSelected(
    selected: Boolean,
    selectedScale: Float = 1.05f
): Modifier {
    val reduced = rememberMotionReduced()
    val scale by animateFloatAsState(
        targetValue = if (selected) selectedScale else 1f,
        animationSpec = if (reduced) {
            spring(dampingRatio = 1f, stiffness = 700f)
        } else IslandMotion.pop(),
        label = "motionSelected"
    )
    return this.graphicsLayer {
        scaleX = scale
        scaleY = scale
    }
}

/**
 * Success pop for a check / saved mark: grows from small
 * with the popup spring, once per [key].
 */
@Composable
fun Modifier.motionSuccess(key: Any? = Unit): Modifier {
    val reduced = rememberMotionReduced()
    val progress = remember(key) { Animatable(0f) }
    LaunchedEffect(key, reduced) {
        if (reduced) progress.snapTo(1f)
        else progress.animateTo(1f, IslandMotion.popup())
    }
    val v = progress.value
    return this.graphicsLayer {
        alpha = v.coerceIn(0f, 1f)
        val s = 0.55f + 0.45f * v
        scaleX = s
        scaleY = s
    }
}

/**
 * Soft breathing pulse while [active] (checking / saving
 * states only — never idle decoration). Snaps off cleanly.
 */
@Composable
fun Modifier.motionPulse(active: Boolean): Modifier {
    val reduced = rememberMotionReduced()
    if (!active || reduced) return this
    val transition = rememberInfiniteTransition(label = "motionPulse")
    val scale by transition.animateFloat(
        initialValue = 0.94f,
        targetValue = 1.06f,
        animationSpec = infiniteRepeatable(
            tween(560, easing = FastOutSlowInEasing),
            RepeatMode.Reverse
        ),
        label = "motionPulseScale"
    )
    return this.graphicsLayer {
        scaleX = scale
        scaleY = scale
    }
}

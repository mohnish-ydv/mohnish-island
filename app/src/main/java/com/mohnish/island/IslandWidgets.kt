package com.mohnish.island

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.animation.animateColorAsState
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Material 3 Expressive wavy slider: wavy while active/playing, straight
 * when paused/off. Track 3.5dp, thumb r4.5, amp 2.2, wavelength 36
 * (STYLE-AUDIT P1-3).
 */
@Composable
fun WavySlider(
    fraction: Float,
    active: Boolean,
    modifier: Modifier = Modifier,
    color: Color = Color.White,
    trackColor: Color = Color.White.copy(alpha = 0.30f),
    wavePeriodMs: Int = 1350,
    amplitudeDp: Float = 2.2f,
    onSeek: ((Float) -> Unit)? = null,
    showThumb: Boolean = true,
    wavelengthDp: Float = 36f
) {
    val transition = rememberInfiniteTransition(label = "wave")
    val phase by transition.animateFloat(
        initialValue = 0f, targetValue = (2 * PI).toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween(wavePeriodMs, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "phase"
    )
    var dragFraction by remember { mutableFloatStateOf(-1f) }
    val shown = if (dragFraction >= 0f) dragFraction else fraction.coerceIn(0f, 1f)
    // v4.2.1: amplitude tweens 180ms instead of binary swap — wave
    // flattens while dragging / paused / off, returns on release
    // (reference video flashlight segment + M3 Expressive behaviour).
    val animatedAmpDp by animateFloatAsState(
        targetValue = if (active && dragFraction < 0f) amplitudeDp else 0f,
        animationSpec = tween(240, easing = FastOutSlowIn),
        label = "waveAmp"
    )

    Box(
        modifier.fillMaxWidth().height(24.dp).then(
            if (onSeek != null) Modifier.pointerInput(Unit) {
                detectTapGestures { offset ->
                    onSeek((offset.x / size.width).coerceIn(0f, 1f))
                }
            }.pointerInput(Unit) {
                detectHorizontalDragGestures(
                    onDragStart = { dragFraction = (it.x / size.width).coerceIn(0f, 1f) },
                    onDragEnd = {
                        if (dragFraction >= 0f) onSeek(dragFraction)
                        dragFraction = -1f
                    },
                    onDragCancel = { dragFraction = -1f },
                    onHorizontalDrag = { change, _ ->
                        dragFraction = (change.position.x / size.width).coerceIn(0f, 1f)
                        onSeek(dragFraction)
                    }
                )
            } else Modifier
        )
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val midY = size.height / 2
            val thumbX = shown * size.width
            drawLine(
                trackColor, Offset(thumbX, midY), Offset(size.width, midY),
                strokeWidth = 3.5.dp.toPx(), cap = StrokeCap.Round
            )
            if (animatedAmpDp > 0.01f && thumbX > 4f) {
                val path = Path()
                val wavelength = wavelengthDp.dp.toPx()
                val amp = animatedAmpDp.dp.toPx()
                var x = 0f
                path.moveTo(0f, midY + amp * sin(phase))
                while (x <= thumbX) {
                    val y = midY + amp * sin(phase + x / wavelength * 2f * PI.toFloat())
                    path.lineTo(x, y)
                    x += 3f
                }
                drawPath(path, color, style = Stroke(width = 3.5.dp.toPx(), cap = StrokeCap.Round))
            } else if (thumbX > 0f) {
                drawLine(
                    color, Offset(0f, midY), Offset(thumbX, midY),
                    strokeWidth = 3.5.dp.toPx(), cap = StrokeCap.Round
                )
            }
            if (showThumb) {
                drawCircle(color, radius = 4.5.dp.toPx(), center = Offset(thumbX, midY))
            }
        }
    }
}

/** Animated EQ bars for collapsed music pill (4 white bars). */
@Composable
fun EqBars(modifier: Modifier = Modifier, playing: Boolean = true, color: Color = Color.White) {
    val transition = rememberInfiniteTransition(label = "eq")
    val t by transition.animateFloat(
        initialValue = 0f, targetValue = (2 * PI).toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween(900, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "eqt"
    )
    Canvas(modifier.size(width = 20.dp, height = 16.dp)) {
        val barW = 2.5.dp.toPx()
        val gap = 2.5.dp.toPx()
        val phases = listOf(0f, 1.4f, 2.8f, 4.2f)
        phases.forEachIndexed { i, ph ->
            val scale = if (playing) 0.30f + 0.70f * (0.5f + 0.5f * sin(t + ph)) else 0.30f
            val hgt = size.height * scale
            val x = i * (barW + gap) + barW / 2
            drawLine(
                color, Offset(x, (size.height - hgt) / 2), Offset(x, (size.height + hgt) / 2),
                strokeWidth = barW, cap = StrokeCap.Round
            )
        }
    }
}

/**
 * Recording waveform (reference measurement): 31 bars, #FF4057 (paused #A69B91),
 * simulated centre-weighted levels, each bar tweening 100-225ms with
 * 25-75ms pauses. Bar width = width/(31*1.75), min 1.2dp.
 */
@Composable
fun RecordingWave(
    modifier: Modifier = Modifier,
    active: Boolean = true,
    heightDp: Float = 36f
) {
    val bars = 31
    val levels = remember { List(bars) { Animatable(0.4f) } }
    LaunchedEffect(active) {
        if (active) {
            levels.forEachIndexed { i, anim ->
                launch {
                    val centreWeight = (1f - kotlin.math.abs(i - 15) / 15f) * 0.75f + 0.25f
                    while (true) {
                        val target = ((kotlin.random.Random.nextFloat() * 0.88f + 0.12f) *
                            centreWeight).coerceIn(0.1f, 1f)
                        anim.animateTo(
                            target,
                            tween(kotlin.random.Random.nextInt(100, 226), easing = FastOutSlowIn)
                        )
                        delay(kotlin.random.Random.nextLong(25, 76))
                    }
                }
            }
        } else {
            levels.forEachIndexed { i, anim ->
                launch {
                    val centreWeight = (1f - kotlin.math.abs(i - 15) / 15f) * 0.75f + 0.25f
                    anim.animateTo(
                        (0.55f * centreWeight).coerceIn(0.1f, 1f),
                        tween(180, easing = FastOutSlowIn)
                    )
                }
            }
        }
    }
    Canvas(modifier.height(heightDp.dp).fillMaxWidth()) {
        val barW = maxOf(size.width / (bars * 1.75f), 1.2.dp.toPx())
        val gap = if (bars > 1) (size.width - bars * barW) / (bars - 1) else 0f
        val colour = if (active) Color(0xFFFF4057) else Color(0xFFA69B91)
        for (i in 0 until bars) {
            val half = maxOf(
                levels[i].value.coerceIn(0.12f, 1f) * 0.46f * size.height,
                barW / 2f
            )
            val x = i * (barW + gap) + barW / 2f
            drawLine(
                colour,
                Offset(x, size.height / 2f - half),
                Offset(x, size.height / 2f + half),
                strokeWidth = barW, cap = StrokeCap.Round
            )
        }
    }
}

/** Mini animated voice waveform for the recording pill (9 bars). */
@Composable
fun VoiceWaveMini(active: Boolean = true) {
    val transition = rememberInfiniteTransition(label = "voice")
    val t by transition.animateFloat(
        initialValue = 0f, targetValue = (2 * PI).toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween(1100, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "voicet"
    )
    Canvas(Modifier.size(width = 22.dp, height = 16.dp)) {
        val barW = 2.5.dp.toPx()
        val gap = 2.dp.toPx()
        for (i in 0 until 7) {
            val seed = ((i * 29) % 11) / 11f
            val anim = if (active) 0.35f + 0.65f * (0.5f + 0.5f * sin(t * 2 + i * 0.8f)) else 0.35f
            val hgt = size.height * (0.3f + 0.7f * seed) * anim
            val x = i * (barW + gap) + barW / 2
            drawLine(
                Color(0xFFFF4057),
                Offset(x, (size.height - hgt) / 2), Offset(x, (size.height + hgt) / 2),
                strokeWidth = barW, cap = StrokeCap.Round
            )
        }
    }
}

/**
 * Charging liquid (measured reference values, own implementation):
 * band palette by percent (ChargingColours, same group as pill),
 * 720ms Linear cross-fade on band change, fill height =
 * percent x card height (min 24dp, full at >=98%), wave amplitude 12dp
 * (6dp at >=98%), back sine 2 wavelengths, front sine 3 wavelengths
 * phase x0.9 reversed +1.2rad raised 4dp amplitude x0.7, 50s phase loop
 * (one wave cycle per 5s), surface stroke 2.5dp, 7 formula bubbles.
 */
@Composable
fun LiquidBackground(levelFraction: Float, modifier: Modifier = Modifier) {
    val percent = (levelFraction.coerceIn(0f, 1f) * 100).toInt()
    val palette = ChargingColours.bandPalette(percent)
    val main by animateColorAsState(
        Color(palette.main), tween(720, easing = LinearEasing), label = "liquidMain"
    )
    val topGlow by animateColorAsState(
        Color(palette.topGlow), tween(720, easing = LinearEasing), label = "liquidGlow"
    )
    val deep by animateColorAsState(
        Color(palette.deep), tween(720, easing = LinearEasing), label = "liquidDeep"
    )
    val animatedLevel by animateFloatAsState(
        targetValue = levelFraction.coerceIn(0f, 1f),
        animationSpec = tween(700, easing = FastOutSlowIn),
        label = "liquidLevel"
    )
    val transition = rememberInfiniteTransition(label = "liquid")
    val phase by transition.animateFloat(
        initialValue = 0f, targetValue = 62.832f,
        animationSpec = infiniteRepeatable(
            animation = tween(50_000, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "liqPhase"
    )
    Canvas(modifier.fillMaxSize()) {
        drawRect(Color(0xFF0C1017))
        val level = animatedLevel
        val fillDp = when {
            level >= 0.98f -> size.height / density
            else -> maxOf(level * size.height / density, 24f)
        }
        val fillPx = (fillDp * density).coerceAtMost(size.height)
        val surfaceBase = size.height - fillPx
        val ampDp = if (level >= 0.98f) 6f else 12f
        val amp = ampDp.dp.toPx()

        fun sineY(x: Float, wavelengths: Float, phaseRad: Float, amplitude: Float, base: Float): Float =
            base + amplitude * sin(phaseRad + x / size.width * wavelengths * 2f * PI.toFloat())

        fun wavePath(wavelengths: Float, phaseRad: Float, amplitude: Float, base: Float): Path {
            val path = Path()
            path.moveTo(0f, size.height)
            var x = 0f
            while (x <= size.width) {
                path.lineTo(x, sineY(x, wavelengths, phaseRad, amplitude, base))
                x += 4f
            }
            path.lineTo(size.width, size.height)
            path.close()
            return path
        }

        // Back layer: 2 wavelengths, topGlow -> main -> deep.
        drawPath(
            wavePath(2f, phase, amp, surfaceBase),
            Brush.verticalGradient(
                colors = listOf(
                    topGlow.copy(alpha = 0.85f),
                    main.copy(alpha = 0.72f),
                    deep.copy(alpha = 0.90f)
                ),
                startY = surfaceBase - amp,
                endY = size.height
            )
        )
        // Front layer: 3 wavelengths, phase x0.9 reversed +1.2, raised
        // 4dp, amplitude x0.7, main -> topGlow -> transparent.
        drawPath(
            wavePath(3f, -phase * 0.9f + 1.2f, amp * 0.7f, surfaceBase - 4.dp.toPx()),
            Brush.verticalGradient(
                colors = listOf(
                    main.copy(alpha = 0.50f),
                    topGlow.copy(alpha = 0.40f),
                    Color.Transparent
                ),
                startY = surfaceBase - amp,
                endY = size.height
            )
        )
        // Surface stroke along the back sine.
        val strokePath = Path()
        var sx = 0f
        while (sx <= size.width) {
            val y = sineY(sx, 2f, phase, amp, surfaceBase)
            if (sx == 0f) strokePath.moveTo(sx, y) else strokePath.lineTo(sx, y)
            sx += 4f
        }
        drawPath(strokePath, main, style = Stroke(width = 2.5.dp.toPx()))

        // 7 bubbles, formula-driven (only when fill > 20dp).
        if (fillDp > 20f) {
            for (i in 0 until 7) {
                val radiusDp = (i % 3) * 1.5f + 4.0f
                val rise = ((phase / (2f * PI.toFloat())) * 0.35f + i * 0.173f) % 1f
                val fadeIn = (rise / 0.18f).coerceIn(0f, 1f)
                val fadeOut = ((1f - rise) / 0.12f).coerceIn(0f, 1f)
                val alpha = 0.5f * fadeIn * fadeOut
                if (alpha <= 0.01f) continue
                val bx = (0.14f * i + 0.08f) * size.width +
                    8.dp.toPx() * sin(phase * 0.7f + i * 1.9f)
                val by = size.height - rise * fillPx
                if (by < surfaceBase + 6.dp.toPx()) continue
                // Bright rim, soft fill (reference bubbles r4-7dp).
                drawCircle(
                    Color.White.copy(alpha = alpha * 0.36f),
                    radiusDp.dp.toPx(), Offset(bx, by)
                )
                drawCircle(
                    Color.White.copy(alpha = alpha),
                    radiusDp.dp.toPx(), Offset(bx, by),
                    style = Stroke(width = 1.2.dp.toPx())
                )
            }
        }
    }
}

/**
 * The "curly" element (user bug 10): cyan scalloped/wavy progress ring
 * from the developer download frames (V2 0:42). 8 lobes, the completed
 * portion bright, remainder dark, slow rotation while active. Used on
 * the progress pill and as the progress-card badge — one ring, no
 * duplicated arc over it.
 */
@Composable
fun CurlyRing(
    progress: Float,
    modifier: Modifier = Modifier,
    size: Dp = 46.dp,
    color: Color = Tokens.ProgressCyan,
    active: Boolean = true,
    strokeDp: Float = 2.5f
) {
    val transition = rememberInfiniteTransition(label = "curly")
    val rotation by transition.animateFloat(
        initialValue = 0f, targetValue = (2 * PI).toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween(9000, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "curlyRot"
    )
    val shownProgress by animateFloatAsState(
        targetValue = if (progress >= 0f) progress.coerceIn(0f, 1f) else 0.25f,
        animationSpec = tween(600, easing = FastOutSlowIn),
        label = "curlyProgress"
    )
    Canvas(modifier.size(size)) {
        val centre = Offset(this.size.width / 2, this.size.height / 2)
        val baseR = this.size.minDimension * 0.36f
        val amp = this.size.minDimension * 0.045f
        val phase = if (active) rotation else 0f
        val steps = 144
        var prev: Offset? = null
        for (i in 0..steps) {
            val frac = i.toFloat() / steps
            val angle = -PI.toFloat() / 2 + frac * 2f * PI.toFloat()
            val r = MorphMath.curlyRadius(baseR, amp, 8, angle, phase)
            val point = Offset(centre.x + r * cos(angle), centre.y + r * sin(angle))
            val p = prev
            if (p != null) {
                val done = frac <= shownProgress
                drawLine(
                    if (done) color else color.copy(alpha = 0.18f),
                    p, point,
                    strokeWidth = strokeDp.dp.toPx(), cap = StrokeCap.Round
                )
            }
            prev = point
        }
    }
}

/**
 * Every island button: press scale + haptic + DiagLog line
 * (v4.2.2 — a dead tap and a live tap must never look identical).
 */
@Composable
private fun rememberButtonPress(id: String): Pair<MutableInteractionSource, Float> {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.90f else 1f,
        animationSpec = tween(90, easing = FastOutSlowIn),
        label = "buttonPress"
    )
    @Suppress("UNUSED_EXPRESSION") id
    return interaction to scale
}

private fun buttonTapped(context: android.content.Context, id: String) {
    Actions.haptic(context)
    DiagLog.log(DiagLog.STATE, "button tap id=$id")
}

@Composable
fun CircleButton(
    glyph: Glyph,
    modifier: Modifier = Modifier,
    size: Dp = 44.dp,
    bg: Color = Color.White.copy(alpha = 0.26f),
    tint: Color = Color.White,
    glyphSize: Dp = 21.dp,
    id: String = "",
    onClick: () -> Unit
) {
    val context = LocalContext.current
    val (interaction, scale) = rememberButtonPress(id)
    Box(
        modifier.size(size)
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .clip(CircleShape).background(bg)
            .clickable(
                interactionSource = interaction,
                indication = null
            ) {
                buttonTapped(context, id.ifBlank { "circle_${glyph.name}" })
                onClick()
            },
        contentAlignment = Alignment.Center
    ) {
        GlyphIcon(glyph, tint, glyphSize)
    }
}


/**
 * Scalloped/flower power button (v4.2.1, reference video flashlight card:
 * larger scalloped red circle, slate when off). Path from the same
 * curly-ring math (MorphMath.curlyRadius, 8 lobes).
 */
@Composable
fun ScallopedButton(
    glyph: Glyph,
    modifier: Modifier = Modifier,
    size: Dp = 48.dp,
    bg: Color = Tokens.FlashRed,
    tint: Color = Color.White,
    glyphSize: Dp = 22.dp,
    id: String = "",
    onClick: () -> Unit
) {
    val context = LocalContext.current
    val (interaction, scale) = rememberButtonPress(id)
    Box(
        modifier.size(size)
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .clickable(
                interactionSource = interaction,
                indication = null
            ) {
                buttonTapped(context, id.ifBlank { "scalloped_${glyph.name}" })
                onClick()
            },
        contentAlignment = Alignment.Center
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val centre = Offset(this.size.width / 2, this.size.height / 2)
            val baseR = this.size.minDimension * 0.44f
            val amp = this.size.minDimension * 0.055f
            val path = Path()
            val steps = 144
            for (i in 0..steps) {
                val angle = i.toFloat() / steps * 2f * PI.toFloat()
                val r = MorphMath.curlyRadius(baseR, amp, 8, angle, 0f)
                val x = centre.x + r * cos(angle)
                val y = centre.y + r * sin(angle)
                if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            path.close()
            drawPath(path, bg)
        }
        GlyphIcon(glyph, tint, glyphSize)
    }
}

@Composable
fun PillActionButton(
    text: String,
    modifier: Modifier = Modifier,
    glyph: Glyph? = null,
    bg: Color = Tokens.NavButton,
    fg: Color = Color.White,
    id: String = "",
    height: Dp = 44.dp,
    onClick: () -> Unit
) {
    val context = LocalContext.current
    val (interaction, scale) = rememberButtonPress(id)
    Box(
        modifier.height(height)
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .clip(RoundedCornerShape(50)).background(bg)
            .clickable(
                interactionSource = interaction,
                indication = null
            ) {
                buttonTapped(context, id.ifBlank { "pill_$text" })
                onClick()
            },
        contentAlignment = Alignment.Center
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (glyph != null) {
                GlyphIcon(glyph, fg, 16.dp)
                Spacer(Modifier.width(6.dp))
            }
            Text(
                text, color = fg, fontFamily = IslandFont,
                fontWeight = FontWeight.SemiBold, fontSize = 14.sp
            )
        }
    }
}

fun formatMs(ms: Long): String {
    val totalSec = (ms / 1000).coerceAtLeast(0)
    val m = totalSec / 60
    val s = totalSec % 60
    return if (m >= 60) {
        val h = m / 60
        "%d:%02d:%02d".format(h, m % 60, s)
    } else {
        "%d:%02d".format(m, s)
    }
}

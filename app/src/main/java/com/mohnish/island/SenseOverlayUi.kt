package com.mohnish.island

import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.RuntimeShader
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import java.io.File
import java.io.FileOutputStream
import kotlin.math.max
import kotlin.math.min
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.runtime.rememberCoroutineScope

/**
 * Screen Sense overlay (v4.2.68 rebuild).
 *
 * Studied frame-by-frame from Mohnish's Breeno Touch
 * recording (64s, 30fps): gradient glow sweep while
 * scanning, dimmed screen with text blocks highlighted,
 * bottom Extract text / Export bar, drag
 * text selection with handles + magnifier, selection
 * toolbar, Extract text sheet with word chips, and
 * circle-to-select lasso -> crop toolbar. Rebuilt in
 * original code; no copied assets.
 */

// Breeno activation glow, re-measured 2026-12-27 by
// subtracting the clean page (t=40.5s, same static page)
// from every frame of Mohnish's 64.1s/30fps recording.
// What the pixels actually say (the old rotating neon
// sweep was wrong on all three counts):
//  - Hues are FIXED in space, never rotate: blue
//    top-left, teal-blue left, violet-blue bottom-left,
//    magenta-purple bottom, pink-red bottom-right,
//    orange right, yellow-olive top-right. Only a slow
//    brightness wave travels (~4.6s period, zone peaks
//    asynchronous: TR 42.4s, BR 43.0s, BL 44.0s,
//    TL 45.2s, BOT 47.1s in the second activation).
//  - It is a wide diffuse WASH, not a border line:
//    colour reaches ~180/862px (21% of width) in from
//    the sides and ~350/1920px up from the bottom,
//    strongest along the bottom (diff +60..+85 at the
//    bottom corners vs +35 top), with a bright core
//    only in the outermost ~6px. Centre gets no colour,
//    only dim (page bg 37 -> 28, i.e. ~0.24 black).
//  - Timing: vignette dim lands in ONE frame (41.13s),
//    colour blooms in over ~200ms (41.23-41.43s), then
//    breathes; the strong processing plateau
//    (1.57-5.80s, edge energy ~3x the press glow) fades
//    out in ~240ms (5.83-6.07s). Result page itself is
//    pixel-identical to the clean page (7.47s).
// Palette below is back-solved from diff = a*(colour -
// dimmed page) at a~0.4: muted jewel tones, not neon.
private val GlowStops = listOf(
    // angle deg (screen coords, y down) to colour.
    // v4.2.75: saturation-normalised stops (blue/yellow
    // raw sat was 2x magenta, so sides out-shouted the
    // bottom flood), bottom green lifted, TR yellow hot.
    -180f to Color(0xFF338CAD), // left teal (0.20,0.55,0.68)*255 approx below
    -135f to Color(0xFF4773D9), // top-left blue
    -90f to Color(0xFF6185B3), // top muted blue-grey
    -45f to Color(0xFFE0B34D), // top-right yellow-olive
    0f to Color(0xFFDB7547), // right orange
    45f to Color(0xFFD9738C), // bottom-right pink-red
    90f to Color(0xFFAD57BD), // bottom magenta-purple
    135f to Color(0xFF666BE0), // bottom-left violet-blue
    180f to Color(0xFF338CAD)
)

// AGSL (API 33+): Breeno glow, motion-measured
// 2026-12-27 (GLOW-MOTION-ANALYSIS.md, frame-diff of
// both recordings). It is SATURATION breathing, not
// brightness and not travel:
//  - hues FIXED in place (perimeter cross-correlation
//    shift 0px); nothing orbits, no hue drift.
//  - saturation pulses ~2x on a 2.50s period at the
//    rim, luminance ~constant (peak/trough lum
//    59.5/60.1 while sat 25.1/13.0).
//  - bottom/left-heavy: side sat B25.7 L23.9 R13.9
//    T11.1 (bottom:top 2.3:1; ours was 6:1, lum 37
//    vs Breeno 58, motion std 4-6x too small).
//  - sides lead, bottom lags ~0.25s; pulse
//    propagates inward ~98dp/s into a wide wash
//    still visible 13-21% of width in, barely
//    breathing; tight rim dissolves at trough.
//  - entry 0.23-0.53s ease-out, no overshoot;
//    settle -> persistent static glow, never off
//    (result phase below; dimmer while selecting).
// fbm plume remains only as +-12% organic unevenness.
// Params mirror SenseScanLogic.Glow FLOW_* constants.
private const val GLOW_AGSL = """
uniform float2 size;
uniform float time;
uniform float intensity;
uniform float corner;
uniform float pass;    // 0 = SrcOver wash, 1 = Screen leak
uniform float neutral; // 1 = static/selection palette

float hash21(float2 p) {
    return fract(sin(dot(p,
        float2(127.1, 311.7))) * 43758.5453);
}
float vnoise(float2 p) {
    float2 i = floor(p);
    float2 f = fract(p);
    f = f * f * (3.0 - 2.0 * f);
    return mix(
        mix(hash21(i), hash21(i + float2(1.0, 0.0)), f.x),
        mix(hash21(i + float2(0.0, 1.0)),
            hash21(i + float2(1.0, 1.0)), f.x),
        f.y);
}
float fbm(float2 p) {
    float v = 0.0;
    float a = 0.5;
    for (int i = 0; i < 4; i++) {
        v += a * vnoise(p);
        p = p * 2.03 + float2(17.3, 9.1);
        a *= 0.5;
    }
    return v * 1.0667;
}
half3 seg(float a, float a0, float a1, half3 c0, half3 c1) {
    float t = smoothstep(a0, a1, a);
    return mix(c0, c1, half(t));
}
half3 palette(float deg) {
    half3 c;
    if (deg < -135.0) c = seg(deg, -180.0, -135.0,
        half3(0.20, 0.55, 0.68), half3(0.28, 0.45, 0.85));
    else if (deg < -90.0) c = seg(deg, -135.0, -90.0,
        half3(0.28, 0.45, 0.85), half3(0.38, 0.52, 0.70));
    else if (deg < -45.0) c = seg(deg, -90.0, -45.0,
        half3(0.38, 0.52, 0.70), half3(0.88, 0.70, 0.30));
    else if (deg < 0.0) c = seg(deg, -45.0, 0.0,
        half3(0.88, 0.70, 0.30), half3(0.86, 0.46, 0.28));
    else if (deg < 45.0) c = seg(deg, 0.0, 45.0,
        half3(0.86, 0.46, 0.28), half3(0.85, 0.45, 0.55));
    else if (deg < 90.0) c = seg(deg, 45.0, 90.0,
        half3(0.85, 0.45, 0.55), half3(0.68, 0.34, 0.74));
    else if (deg < 135.0) c = seg(deg, 90.0, 135.0,
        half3(0.68, 0.34, 0.74), half3(0.40, 0.42, 0.88));
    else c = seg(deg, 135.0, 180.0,
        half3(0.40, 0.42, 0.88), half3(0.20, 0.55, 0.68));
    return c;
}
half4 main(float2 coord) {
    float2 half_ = size * 0.5;
    float2 p = coord - half_;
    float2 q = abs(p) - (half_ - corner);
    float sd = length(max(q, 0.0)) +
        min(max(q.x, q.y), 0.0) - corner;
    float d = max(-sd, 0.0) / size.x;
    float ang = atan(p.y, p.x);
    float t = time;
    float sn = sin(ang);
    float cs = cos(ang);
    float fx = coord.x / size.x;
    float fy = coord.y / size.y;

    // Side weight: bottom 1.00, left 0.70, right 0.74,
    // top 0.44 (scan #1 side sat B42 L34 R26 T16 with
    // saturation-normalised palette).
    float w = 0.72 + 0.28 * sn + 0.02 * cs;

    // Living breathing: 2.5s period, phase offset so
    // first peak lands ~0.42s in, bottom lags sides,
    // pulse propagates inward, and a spatial phase warp
    // decorrelates the sides (v4.2.74 sides were 0.99
    // correlated = global blink; Breeno 0.51-0.94 flow).
    float warp = (0.85 * sin(2.0 * ang + t * 1.8) +
        0.55 * sin(3.0 * ang - t * 1.3)) *
        (1.0 - neutral);
    float phase = 2.5133 * t + 1.15 - 10.6 * d -
        0.63 * max(sn, 0.0) + warp;
    float pulse = 0.5 + 0.5 * sin(phase);
    float rim = exp(-d / 0.10);

    // Plume blobs drift around + advect inward: the
    // unevenness MOVES (frame-diff 0.14 -> 0.63 sim);
    // hues stay fixed in place.
    float rot = 0.055 * t;
    float2 e = float2(
        cs * cos(rot) - sn * sin(rot),
        cs * sin(rot) + sn * cos(rot));
    float plume = fbm(e * 2.2 + float2(
        d * 3.0 - t * 1.25, d * 2.0 + t * 0.85));
    float organic = 0.28 + 1.44 * plume;

    // Envelope swell: biggest peak builds over ~2.5s,
    // not at entry (measured scan #1 envelope).
    float envT = clamp(t / 2.5, 0.0, 1.0);
    float env = mix(0.80 + 0.20 * envT * envT *
        (3.0 - 2.0 * envT), 1.0, neutral);

    if (pass > 0.5) {
        // Screen light-leak flood: adds light over the
        // dim (bottom lum 97 measured; SrcOver alpha
        // over dim can never brighten). Bottom flood
        // reaches y70% at strength, TL floods blue,
        // left column, right warm, TR yellow corner,
        // desaturated top strip. Entry burst floods
        // first then recedes (lower sat 34 at 0.57s).
        float burst = 1.0 + 0.45 * exp(-t * 3.0);
        float pulseBot = 0.5 + 0.5 * sin(
            2.5133 * t + 1.15 - 0.63 +
            0.3 * sin(t * 0.9));
        float sb = clamp((fy - 0.40) / 0.58, 0.0, 1.0);
        float floodBot = 0.30 *
            pow(sb * sb * (3.0 - 2.0 * sb), 1.6) *
            (0.40 + 0.85 * pulseBot) *
            (0.35 + 1.30 * plume);
        float distTL = length(float2(fx, fy * 1.15));
        float floodTL = 0.14 * exp(-distTL / 0.38) *
            (0.70 + 0.45 * pulse);
        float floodL = 0.11 * exp(-fx / 0.28) *
            exp(-pow((fy - 0.45) / 0.55, 2.0)) *
            (0.70 + 0.45 * pulse);
        float floodR = 0.11 * exp(-(1.0 - fx) / 0.28) *
            exp(-pow((fy - 0.55) / 0.55, 2.0)) *
            (0.70 + 0.45 * pulse);
        float distTR = length(
            float2(1.0 - fx, fy * 1.15));
        float floodTR = 0.16 * exp(-distTR / 0.26) *
            (0.70 + 0.45 * pulse);
        float leak = (floodBot + floodTL + floodL +
            floodR + floodTR) * burst * env;
        leak = clamp(leak, 0.0, 0.85) * intensity *
            (1.0 - neutral);
        half3 lcol = palette(ang * 57.29578);
        half ll = (lcol.r + lcol.g + lcol.b) / 3.0;
        lcol = clamp((ll + (lcol - ll) * half(1.05)) *
            half(1.25), half3(0.0), half3(1.0));
        // Desaturated top strip light (upper lum lift
        // without top sat blowing past measured 16).
        float floodTop = 0.18 * exp(-fy / 0.16) *
            (1.0 - 0.55 * fx) * (0.70 + 0.45 * pulse) *
            burst * env * intensity * (1.0 - neutral);
        // Premultiplied for Screen: result adds
        // cs * (1 - page) — light leaking in.
        half3 csOut = lcol * half(leak) +
            half3(0.56, 0.61, 0.72) *
            half(clamp(floodTop, 0.0, 1.0));
        float aOut = clamp(leak + floodTop, 0.0, 1.0);
        return half4(csOut, half(aOut));
    }

    // Wash pass: saturation AND luminance breathe
    // together (lum-constant read as dead at the
    // periphery — GLOW-FIX-PROPOSAL diagnosis).
    half3 col = palette(ang * 57.29578);
    float satF = 0.50 + 0.45 * w * pulse * rim +
        0.10 * pulse * (1.0 - rim);
    half luma = (col.r + col.g + col.b) / 3.0;
    col = half3(luma) + (col - half3(luma)) * half(satF);
    col *= half(0.94 + 0.10 * w * pulse * rim);

    // Travelling inward wavefront (two per breath,
    // measured ~98dp/s) + one entry rush sweeping in.
    float fph = fract(t / 1.25);
    float fd = fph * 0.30;
    float wave = exp(-pow((d - fd) / 0.06, 2.0)) *
        pow(1.0 - fph, 1.5) * (0.45 + 0.55 * w);
    float entry = exp(-pow((d - t * 0.55) / 0.06, 2.0)) *
        exp(-t * 2.2);
    col *= half(1.0 + 0.65 * wave + 0.25 * entry);

    // Neutral static/selection palette: equal blue-grey
    // every side, no frozen scan colours, no right hole.
    col = mix(col, half3(0.188, 0.204, 0.227),
        half(neutral));

    float wash = 0.22 * organic *
        (0.15 + 1.35 * pow(w, 1.5) * pulse) *
        exp(-pow(d / (0.46 * (0.80 + 0.45 * plume)), 2.2));
    float wide = 0.30 * (0.58 + 0.60 * pulse) *
        exp(-pow(d / 0.48, 2.0));
    float core = 0.08 * (0.35 + 1.15 * w * pulse) *
        exp(-d / 0.011);
    float ribbon = 0.38 * pow(plume, 2.5) *
        exp(-d / 0.45) * (0.7 + 0.6 * pulse);
    float boost = 0.90 + 0.10 *
        pow((sn + 1.0) * 0.5, 1.2);
    float cornerDamp = 1.0 - 0.10 * abs(sin(2.0 * ang));
    float bell = pow(max(0.0, 1.0 -
        (2.0 * fx - 1.0) * (2.0 * fx - 1.0)), 0.8);
    float botT = max(0.0, (fy - 0.38) / 0.62);
    float bot = 0.24 * pow(botT, 1.7) * bell *
        (0.70 + 0.60 * pulse);
    float a = boost * cornerDamp *
        (wash + wide + core + ribbon +
            0.42 * wave + 0.22 * entry) + bot;
    a = clamp(a * 0.115, 0.0, 0.82) * intensity * env;
    return half4(col * half(a), half(a));
}
"""

/**
 * Breeno activation glow — the frame that says "same
 * page, now being read". [strength] scales the whole
 * wash; the result phase keeps a faint static frame
 * ([animated] = false) so it never vanishes in one
 * jump when scanning ends. Animated entry blooms in
 * over ~300ms, as measured (41.23-41.43s + settle).
 */
@Composable
private fun GlowSweep(
    modifier: Modifier = Modifier,
    strength: Float = 1f,
    animated: Boolean = true,
    // Static/selection: neutral blue-grey equal on all
    // sides (measured), no frozen scan palette.
    neutral: Boolean = false
) {
    val entrance = remember {
        Animatable(if (animated) 0f else 1f)
    }
    LaunchedEffect(animated) {
        if (animated) {
            // Bloom: rise ~260ms to a small overshoot,
            // settle ~240ms (Breeno act1 entry peaks then
            // relaxes; a flat 300ms fade read as a lamp
            // switching on, not magic arriving).
            entrance.animateTo(
                SenseScanLogic.Glow.BLOOM_OVERSHOOT,
                tween(
                    SenseScanLogic.Glow.BLOOM_RISE_MS,
                    easing = FastOutSlowInEasing
                )
            )
            entrance.animateTo(
                1f,
                tween(
                    SenseScanLogic.Glow.BLOOM_SETTLE_MS,
                    easing = FastOutSlowInEasing
                )
            )
        } else entrance.snapTo(1f)
    }
    // Continuous seconds clock: the living shader layers
    // run at incommensurate periods, so the old 0..4.6s
    // restart loop would visibly snap. Read only inside
    // the Canvas draw lambda -> redraw, not recompose.
    // Static mode freezes on a lively phase, not t=0
    // where every wave aligns.
    var time by remember { mutableFloatStateOf(1.37f) }
    LaunchedEffect(animated) {
        if (!animated) {
            time = 1.37f
            return@LaunchedEffect
        }
        var startMs = -1L
        while (true) {
            withFrameMillis { ms ->
                if (startMs < 0L) startMs = ms
                // Modulo an hour keeps float precision;
                // no layer period divides it visibly.
                time = ((ms - startMs) % 3600000L) / 1000f
            }
        }
    }
    val shader = remember {
        if (Build.VERSION.SDK_INT >=
            Build.VERSION_CODES.TIRAMISU
        ) RuntimeShader(GLOW_AGSL) else null
    }
    val density = LocalDensity.current
    Canvas(modifier.fillMaxSize()) {
        val level = strength * entrance.value
        if (level <= 0.001f) return@Canvas
        if (Build.VERSION.SDK_INT >=
            Build.VERSION_CODES.TIRAMISU && shader != null
        ) {
            shader.setFloatUniform(
                "size", size.width, size.height
            )
            shader.setFloatUniform("time", time)
            shader.setFloatUniform("intensity", level)
            shader.setFloatUniform(
                "corner", with(density) { 44.dp.toPx() }
            )
            shader.setFloatUniform(
                "neutral", if (neutral) 1f else 0f
            )
            // Pass 0: SrcOver wash. Pass 1: Screen
            // light-leak flood over it (adds light over
            // the dim, any page brightness).
            shader.setFloatUniform("pass", 0f)
            drawRect(brush = ShaderBrush(shader), size = size)
            if (!neutral) {
                shader.setFloatUniform("pass", 1f)
                drawRect(
                    brush = ShaderBrush(shader), size = size,
                    blendMode = BlendMode.Screen
                )
            }
        } else {
            // Pre-33 fallback, same measured motion:
            // fixed hues, in-phase 2.5s saturation
            // breathing (desaturate toward grey at
            // trough), bottom/left amplitude ~2.5x top,
            // bottom lags sides ~0.25s. No drift/orbit.
            val minDim = min(size.width, size.height)
            val blobs = GlowStops.dropLast(1)
            blobs.forEach { (deg, color) ->
                val rad = Math.toRadians(deg.toDouble())
                val cx = size.width / 2f +
                    (size.width / 2f) *
                    kotlin.math.cos(rad).toFloat()
                val cy = size.height / 2f +
                    (size.height / 2f) *
                    kotlin.math.sin(rad).toFloat()
                val sn = kotlin.math.sin(rad).toFloat()
                val cs = kotlin.math.cos(rad).toFloat()
                val w = 0.72f + 0.28f * sn + 0.02f * cs
                val boost = 0.90f + 0.10f * Math.pow(
                    ((sn + 1f) / 2f).toDouble(), 1.2
                ).toFloat()
                val pulse = 0.5f + 0.5f * kotlin.math.sin(
                    2.5133f * time + 1.15f -
                        0.63f * maxOf(sn, 0f)
                )
                val satF = if (neutral) 0.15f
                    else 0.50f + 0.45f * w * pulse
                val grey = (color.red + color.green +
                    color.blue) / 3f
                val base = if (neutral) {
                    Color(0xFF30343A) // 48,52,58
                } else color
                val bgrey = (base.red + base.green +
                    base.blue) / 3f
                val mixed = Color(
                    red = bgrey + (base.red - bgrey) * satF,
                    green = bgrey +
                        (base.green - bgrey) * satF,
                    blue = bgrey +
                        (base.blue - bgrey) * satF
                )
                val radius = minDim * 0.82f *
                    (0.92f + 0.14f * w * pulse)
                drawCircle(
                    brush = Brush.radialGradient(
                        listOf(
                            mixed.copy(
                                alpha = (0.26f * boost * level *
                                    (0.55f + 0.90f * w * pulse))
                                    .coerceIn(0f, 0.62f)
                            ),
                            Color.Transparent
                        ),
                        center = Offset(cx, cy),
                        radius = radius
                    ),
                    radius = radius,
                    center = Offset(cx, cy)
                )
            }
            // Bottom wash swell (sideways travel is in
            // the shader; here a slow global swell).
            val botAlive = 0.70f + 0.60f * (0.5f + 0.5f *
                kotlin.math.sin(
                    2.5133f * time + 1.15f - 0.63f))
            drawRect(
                brush = Brush.verticalGradient(
                    listOf(
                        Color.Transparent,
                        Color(0xFF9C3FA6).copy(
                            alpha = if (neutral) 0f else 0.20f * level * botAlive
                        )
                    ),
                    startY = size.height *
                        SenseScanLogic.Glow.BOT_START,
                    endY = size.height
                ),
                topLeft = Offset(
                    0f,
                    size.height * SenseScanLogic.Glow.BOT_START
                ),
                size = Size(
                    size.width,
                    size.height *
                        (1f - SenseScanLogic.Glow.BOT_START)
                )
            )
            // Core shimmer: alpha + width breathe.
            val stops = GlowStops.map { (deg, color) ->
                ((deg + 180f) / 360f) to color
            }.toTypedArray()
            drawRoundRect(
                brush = Brush.sweepGradient(
                    *stops,
                    center = Offset(
                        size.width / 2f, size.height / 2f
                    )
                ),
                topLeft = Offset(1f, 1f),
                size = Size(size.width - 2f, size.height - 2f),
                cornerRadius = CornerRadius(120f, 120f),
                alpha = (0.34f * level * (0.35f + 1.15f *
                    (0.5f + 0.5f * kotlin.math.sin(
                        2.5133f * time + 1.15f))))
                    .coerceIn(0f, 0.65f),
                style = Stroke(5f)
            )
        }
    }
}

@Composable
fun SenseScanningOverlay(
    bitmap: Bitmap?, stage: String, dimAlpha: Float,
    onClose: () -> Unit,
    // Settle drain: glow strength falls to static level
    // over SETTLE_DRAIN_MS instead of cutting.
    drain: Boolean = false
) {
    val glowStrength by animateFloatAsState(
        targetValue = if (drain) {
            SenseScanLogic.Glow.STATIC_STRENGTH
        } else SenseScanLogic.Glow.SCAN_STRENGTH,
        animationSpec = tween(
            SenseScanLogic.Glow.SETTLE_DRAIN_MS
        ),
        label = "senseDrain"
    )
    // No backdrop: until the screenshot lands the live
    // page itself is visible; then the screenshot covers
    // it pixel-for-pixel (FilterQuality.None, full-bounds
    // window). Only the frame + gentle dim arrive.
    Box(Modifier.fillMaxSize()) {
        if (bitmap != null && !bitmap.isRecycled) {
            Image(
                bitmap.asImageBitmap(), contentDescription = null,
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.FillBounds,
                filterQuality = FilterQuality.None
            )
        }
        SenseDim(dimAlpha)
        // Processing plateau runs hotter than the lasso
        // re-ignite (Breeno act1 BOT zone ~290-317 vs
        // act2 press glow ~200-248).
        GlowSweep(strength = glowStrength)
        CloseX(onClose, Modifier.align(Alignment.TopEnd))
    }
}

/**
 * Dim pause between drain and result (measured 1.37s
 * Breeno): dimmed page, faint neutral frame, X only.
 * No slabs, no bar yet — they step in together after.
 */
@Composable
fun SenseSettlePause(
    bitmap: Bitmap?, dimAlpha: Float, onClose: () -> Unit
) {
    Box(Modifier.fillMaxSize()) {
        if (bitmap != null && !bitmap.isRecycled) {
            Image(
                bitmap.asImageBitmap(),
                contentDescription = null,
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.FillBounds,
                filterQuality = FilterQuality.None
            )
        }
        SenseDim(dimAlpha)
        GlowSweep(
            strength = SenseScanLogic.Glow.STATIC_STRENGTH,
            animated = false, neutral = true
        )
        CloseX(onClose, Modifier.align(Alignment.TopEnd))
    }
}

/**
 * Dim between the system bars only. The real status/nav
 * bars stay live above the overlay (continuity: clock
 * and icons never freeze or double); dimming the
 * screenshot's copy of them underneath created a dark
 * band mismatch at both edges.
 */
@Composable
private fun SenseDim(alpha: Float) {
    val density = LocalDensity.current
    val top = with(density) {
        WindowInsets.statusBars.getTop(density).toDp()
    }
    val bottom = with(density) {
        WindowInsets.navigationBars.getBottom(density).toDp()
    }
    Box(
        Modifier.fillMaxSize()
            .padding(top = top, bottom = bottom)
            .background(Color.Black.copy(alpha = alpha))
    )
}

@Composable
private fun CloseX(onClose: () -> Unit, modifier: Modifier) {
    val density = LocalDensity.current
    val statusTop = with(density) {
        WindowInsets.statusBars.getTop(density).toDp()
    }
    Box(
        modifier.padding(top = statusTop + 6.dp, end = 12.dp)
            .size(32.dp).clip(CircleShape)
            .background(Color.Gray.copy(alpha = 0.35f))
            .sensePress(SenseScanLogic.Press.ICON_SCALE) {
                onClose()
            },
        contentAlignment = Alignment.Center
    ) { GlyphIcon(Glyph.CLOSE, Color.White, 15.dp) }
}

/**
 * Apple-style press: the control dips under the finger
 * on a spring and settles back with one soft overshoot.
 * Replaces bare clickable (whose ripple was invisible
 * on the dark pills, so working buttons felt dead —
 * recorded 2026-12-27). No ripple: scale is the signal.
 */
@Composable
private fun Modifier.sensePress(
    pressedScale: Float,
    onClick: () -> Unit
): Modifier {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) pressedScale else 1f,
        animationSpec = spring(
            dampingRatio = SenseScanLogic.Press.SPRING_DAMPING,
            stiffness = SenseScanLogic.Press.SPRING_STIFFNESS
        ),
        label = "sensePress"
    )
    return this
        .graphicsLayer { scaleX = scale; scaleY = scale }
        .clickable(
            interactionSource = interaction,
            indication = null
        ) { onClick() }
}

/** Entry pop for floating bars: scale + fade on a spring. */
@Composable
private fun Modifier.sensePopIn(): Modifier {
    val anim = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        anim.animateTo(
            1f,
            spring(
                dampingRatio = 0.62f, stiffness = 420f
            )
        )
    }
    return this.graphicsLayer {
        val s = 0.88f + 0.12f * anim.value
        scaleX = s; scaleY = s
        alpha = anim.value.coerceIn(0f, 1f)
        translationY = (1f - anim.value) * 18f
    }
}

/**
 * Cute confirmation pill: spring pop-in, checkmark
 * draws itself, holds, fades. Replaces the system
 * Toast for Save (invisible/suppressed over the
 * overlay — recorded defect) and the flat Copied text.
 */
@Composable
private fun FeedbackPill(
    kind: SenseScanLogic.FeedbackKind,
    // Repeat taps of the same kind must pop again.
    trigger: Int = 0,
    modifier: Modifier = Modifier,
    // Breeno copy feedback: floating preview card of the
    // copied text bottom-left + small Copied label.
    preview: String? = null
) {
    val pop = remember(kind, trigger) {
        Animatable(SenseScanLogic.Feedback.POP_FROM_SCALE)
    }
    val check = remember(kind, trigger) { Animatable(0f) }
    val fade = remember(kind, trigger) { Animatable(1f) }
    LaunchedEffect(kind, trigger) {
        launch {
            pop.animateTo(
                1f,
                spring(
                    dampingRatio =
                        SenseScanLogic.Feedback.SPRING_DAMPING,
                    stiffness =
                        SenseScanLogic.Feedback.SPRING_STIFFNESS
                )
            )
        }
        launch {
            check.animateTo(
                1f,
                tween(
                    SenseScanLogic.Feedback.CHECK_DRAW_MS,
                    easing = FastOutSlowInEasing
                )
            )
        }
        kotlinx.coroutines.delay(
            SenseScanLogic.Feedback.SHOW_MS - 260
        )
        fade.animateTo(0f, tween(260))
    }
    val failed = kind == SenseScanLogic.FeedbackKind.FAILED
    if (!failed && !preview.isNullOrBlank()) {
        Column(
            modifier.graphicsLayer {
                val sc = 0.92f + 0.08f * pop.value
                scaleX = sc; scaleY = sc
                alpha = fade.value
                translationY = (1f - pop.value) * 24f
            }
        ) {
            Box(
                Modifier.widthIn(max = 220.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(Color.White.copy(alpha = 0.92f))
                    .padding(horizontal = 12.dp, vertical = 9.dp)
            ) {
                Text(
                    preview.trim().take(90),
                    fontFamily = IslandFont, fontSize = 12.5.sp,
                    color = Color(0xFF1A1A1E), maxLines = 3
                )
            }
            Spacer(Modifier.height(6.dp))
            Text(
                SenseScanLogic.Feedback.label(kind),
                fontFamily = IslandFont, fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                color = Color.White,
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .background(
                        Color.Black.copy(alpha = 0.45f)
                    )
                    .padding(horizontal = 10.dp, vertical = 4.dp)
            )
        }
        return
    }
    Row(
        modifier
            .graphicsLayer {
                scaleX = pop.value; scaleY = pop.value
                alpha = fade.value
            }
            .clip(RoundedCornerShape(50))
            .background(
                if (failed) Color(0xFF3A222B).copy(alpha = 0.94f)
                else Color(0xFF232328).copy(alpha = 0.94f)
            )
            .border(
                1.dp, Color.White.copy(alpha = 0.18f),
                RoundedCornerShape(50)
            )
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Canvas(Modifier.size(20.dp)) {
            val w = size.width; val h = size.height
            if (failed) {
                val p = check.value
                drawLine(
                    Color(0xFFFF5CA8),
                    Offset(w * 0.28f, h * 0.28f),
                    Offset(
                        w * (0.28f + 0.44f * p),
                        h * (0.28f + 0.44f * p)
                    ),
                    strokeWidth = 3.2f, cap = StrokeCap.Round
                )
                drawLine(
                    Color(0xFFFF5CA8),
                    Offset(w * 0.72f, h * 0.28f),
                    Offset(
                        w * (0.72f - 0.44f * p),
                        h * (0.28f + 0.44f * p)
                    ),
                    strokeWidth = 3.2f, cap = StrokeCap.Round
                )
            } else {
                // Green disc springs in, white tick draws.
                drawCircle(
                    Color(0xFF30D158),
                    radius = w * 0.5f * check.value.coerceAtLeast(0.01f),
                    center = Offset(w / 2, h / 2)
                )
                val path = Path().apply {
                    moveTo(w * 0.30f, h * 0.52f)
                    lineTo(w * 0.45f, h * 0.67f)
                    lineTo(w * 0.72f, h * 0.36f)
                }
                val measure = PathMeasure()
                measure.setPath(path, false)
                val segment = Path()
                measure.getSegment(
                    0f, measure.length * check.value, segment, true
                )
                drawPath(
                    segment, Color.White,
                    style = Stroke(
                        3.4f, cap = StrokeCap.Round,
                        join = StrokeJoin.Round
                    )
                )
            }
        }
        Spacer(Modifier.width(9.dp))
        Text(
            SenseScanLogic.Feedback.label(kind),
            fontFamily = IslandFont, fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold, color = Color.White
        )
    }
}

private enum class SenseMode { SELECT, LASSO }

@Composable
fun SenseResultOverlay(
    result: SenseScanResult, dimAlpha: Float,
    onClose: () -> Unit
) {
    val context = LocalContext.current
    val bitmap = result.bitmap
    if (bitmap == null || bitmap.isRecycled) {
        // No screenshot (protected/tree-only): sheet only.
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            ExtractSheet(result, onClose, full = true)
        }
        return
    }
    var mode by remember { mutableStateOf(SenseMode.SELECT) }
    var showExtract by remember { mutableStateOf(false) }
    var entitySheet by remember { mutableStateOf<SenseEntity?>(null) }
    // One feedback pill for Saved / Copied / failure.
    // The counter retriggers the pop on repeat taps.
    var feedback by remember {
        mutableStateOf<
            Triple<SenseScanLogic.FeedbackKind, Int, String?>?>(null)
    }
    fun showFeedback(
        kind: SenseScanLogic.FeedbackKind,
        preview: String? = null
    ) {
        feedback = Triple(
            kind, (feedback?.second ?: 0) + 1, preview)
    }
    LaunchedEffect(feedback) {
        if (feedback != null) {
            kotlinx.coroutines.delay(
                SenseScanLogic.Feedback.SHOW_MS
            )
            feedback = null
        }
    }
    val scope = rememberCoroutineScope()
    // Selection positions are in GEOMETRIC reading order
    // (v4.2.70), never raw OCR index order — raw order made
    // the selection jump to the opposite side of the finger.
    val order = remember(result) {
        SenseScanLogic.geometricOrder(
            result.blocks.map { it.rect }
        )
    }
    // ONE selection holder (v4.2.71). The gesture handler
    // below is installed once per mode and reads
    // selState.value at touch time — always fresh. The old
    // six delegated vars were captured stale by
    // pointerInput, so a pin grab saw the initial EMPTY
    // selection, collapsed the range to the touched line,
    // and the far pin disappeared (recorded defect).
    val selState = remember {
        mutableStateOf(SenseScanLogic.SenseSelection())
    }
    val sel = selState.value
    val selRange = sel.range
    val anchorPos = sel.anchorPos
    val curPos = sel.curPos
    val anchorWord = sel.anchorWord
    val curWord = sel.curWord
    val activeEnd = sel.activeEnd
    val selected: List<Int> =
        if (selRange.isEmpty()) emptyList()
        else selRange.mapNotNull { order.getOrNull(it) }
    val dragState = remember {
        mutableStateOf<Pair<Offset?, Offset?>>(null to null)
    }
    val dragStart = dragState.value.first
    val dragNow = dragState.value.second
    val lasso = remember { mutableStateListOf<Offset>() }
    // Crop in a holder, read fresh at touch time like
    // selState: the gesture is installed once per mode,
    // so a captured var would freeze the first rect and
    // handles could never adjust it.
    val cropState = remember { mutableStateOf<Rect?>(null) }
    val crop = cropState.value
    val cropHandle = remember {
        mutableStateOf(SenseScanLogic.CropHandle.NONE)
    }
    var extractOverride by remember {
        mutableStateOf<SenseScanResult?>(null)
    }
    // Magic glow: tapping the circle-select icon
    // re-ignites the perimeter gradient (Breeno frame
    // study: glow + colour wash on entry, fading out
    // while you draw). Re-triggers on every entry.
    val magicGlow = remember { Animatable(0f) }
    LaunchedEffect(mode) {
        if (mode == SenseMode.LASSO) {
            // Bloom in (GlowSweep adds its own overshoot),
            // hold while the finger finds the page, then
            // a long soft fade so drawing is never fought.
            magicGlow.snapTo(0f)
            magicGlow.animateTo(
                SenseScanLogic.Glow.LASSO_STRENGTH,
                tween(280, easing = FastOutSlowInEasing)
            )
            kotlinx.coroutines.delay(750)
            magicGlow.animateTo(
                0f, tween(1400, easing = FastOutSlowInEasing)
            )
        } else {
            magicGlow.snapTo(0f)
        }
    }

    fun copyText(text: String) {
        // Clipboard directly: SenseActions.copy also fires
        // a system Toast, doubling the feedback pill.
        val cm = context.getSystemService(
            ClipboardManager::class.java
        )
        cm?.setPrimaryClip(
            ClipData.newPlainText("Screen Sense", text)
        )
        showFeedback(
            SenseScanLogic.FeedbackKind.COPIED, text)
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val boxMaxW = maxWidth
        val boxMaxH = maxHeight
        val density = LocalDensity.current
        val wPx = with(density) { maxWidth.toPx() }
        val hPx = with(density) { maxHeight.toPx() }
        val sx = wPx / bitmap.width
        val sy = hPx / bitmap.height
        fun mapRect(r: SenseRect) = Rect(
            r.left * sx, r.top * sy, r.right * sx, r.bottom * sy
        )
        val blockRects = remember(result) {
            result.blocks.map { it.rect?.let(::mapRect) }
        }

        // Breeno after-scan surround (pixel-measured
        // 2026-12-27, SenseScanLogic.Highlight): page
        // blurred + ~6% white wash, text lines sharp in
        // chips of the original pixels (canvas below).
        // Neither more nor less: no black dim here (the
        // scanning dim fades out), no clean page either —
        // our clean page + vivid pink blocks were the
        // recorded mismatch. Blur = downscale/upscale,
        // computed once per result.
        val blurred = remember(bitmap) {
            val d = SenseScanLogic.Highlight.BLUR_DOWNSCALE
            try {
                Bitmap.createScaledBitmap(
                    bitmap,
                    (bitmap.width / d).coerceAtLeast(1),
                    (bitmap.height / d).coerceAtLeast(1),
                    true
                )
            } catch (e: Exception) {
                bitmap
            }
        }
        // Base: original page full-bleed. The status/nav
        // bands stay sharp original under the live system
        // bars (blurred copies ghosted the clock/icons —
        // duplicated status bar defect). Blur + wash sit
        // only between the bars. Lasso mode: clean page,
        // no blur/slabs/dim at all (Breeno circle-select
        // returns to the original page).
        Image(
            bitmap.asImageBitmap(), contentDescription = null,
            modifier = Modifier.fillMaxSize(),
            contentScale = ContentScale.FillBounds,
            filterQuality = FilterQuality.None
        )
        val statusTopDp = with(density) {
            WindowInsets.statusBars.getTop(density).toDp()
        }
        val navBottomDp = with(density) {
            WindowInsets.navigationBars
                .getBottom(density).toDp()
        }
        if (mode == SenseMode.SELECT) {
            Box(
                Modifier.fillMaxSize()
                    .padding(
                        top = statusTopDp, bottom = navBottomDp
                    )
                    .clip(RoundedCornerShape(0.dp))
            ) {
                // Negative offset keeps the blurred page
                // pixel-aligned with the original beneath;
                // only the between-bars band is visible.
                Image(
                    blurred.asImageBitmap(),
                    contentDescription = null,
                    modifier = Modifier
                        .offset(y = -statusTopDp)
                        .width(boxMaxW)
                        .height(boxMaxH),
                    contentScale = ContentScale.FillBounds,
                    filterQuality = FilterQuality.High
                )
                Box(
                    Modifier.fillMaxSize().background(
                        Color.White.copy(
                            alpha = SenseScanLogic.Highlight
                                .SURROUND_WASH_ALPHA
                        )
                    )
                )
            }
        }
        SenseDim(dimAlpha)
        // Selection phase page is darker (measured
        // edge lum 52 -> 33, sat 10 -> 6.5): dim the
        // surround only; slabs/toolbar draw after and
        // stay crisp.
        val selectDim by animateFloatAsState(
            targetValue = if (selRange.isEmpty() ||
                mode == SenseMode.LASSO) 0f
            else SenseScanLogic.Glow.SELECT_DIM,
            animationSpec = tween(240),
            label = "senseSelectDim"
        )
        if (selectDim > 0.001f) {
            Box(
                Modifier.fillMaxSize().background(
                    Color.Black.copy(alpha = selectDim)
                )
            )
        }
        // Persistent static glow (measured: Breeno glow
        // NEVER turns off while open; sat ~10 highlight
        // phase, ~6 while selecting). Ours cut to black
        // for the whole highlight phase. Magic glow
        // re-ignites over it on circle-select entry.
        GlowSweep(
            strength = if (selRange.isEmpty())
                SenseScanLogic.Glow.STATIC_STRENGTH
            else SenseScanLogic.Glow.SELECT_STRENGTH,
            animated = false,
            neutral = true
        )
        val senseRects = remember(result, wPx, hPx) {
            result.blocks.map { b ->
                b.rect?.let {
                    SenseRect(
                        it.left * sx, it.top * sy,
                        it.right * sx, it.bottom * sy
                    )
                }
            }
        }

        // Text block chips + selection + lasso + magnifier.
        Canvas(
            Modifier.fillMaxSize()
                .pointerInput(mode, result) {
                    // Pin point for a selection end, matching
                    // the drawn pin exactly.
                    fun pinPoint(
                        pos: Int, word: Int, end: Boolean
                    ): Offset? {
                        val idx = order.getOrNull(pos)
                            ?: return null
                        val r = blockRects.getOrNull(idx)
                            ?: return null
                        val frac = SenseScanLogic.wordFraction(
                            result.blocks[idx].text, word, end
                        )
                        return Offset(
                            r.left + r.width * frac,
                            r.bottom + 4.dp.toPx()
                        )
                    }
                    fun wordAt(pos: Int, x: Float): Int {
                        val idx = order.getOrNull(pos)
                            ?: return 0
                        val r = senseRects.getOrNull(idx)
                            ?: return 0
                        return SenseScanLogic.wordIndexAt(
                            r, result.blocks[idx].text, x
                        )
                    }
                    detectDragGestures(
                        onDragStart = { start ->
                            if (mode == SenseMode.LASSO) {
                                val existing = cropState.value
                                val handle = existing?.let {
                                    SenseScanLogic.hitCropHandle(
                                        SenseRect(
                                            it.left, it.top,
                                            it.right, it.bottom
                                        ),
                                        start.x, start.y,
                                        grab = 30.dp.toPx()
                                    )
                                } ?: SenseScanLogic.CropHandle.NONE
                                cropHandle.value = handle
                                if (handle ==
                                    SenseScanLogic.CropHandle.NONE
                                ) {
                                    // Touch outside the crop:
                                    // draw a fresh circle.
                                    lasso.clear()
                                    cropState.value = null
                                    lasso.add(start)
                                }
                            } else {
                                dragState.value = start to start
                                // Fresh selection, read NOW.
                                // Grabbing a pin preserves the
                                // range and the far pin
                                // (SenseScanLogic.grabPin,
                                // unit-tested); only a touch
                                // away from both pins starts a
                                // new selection.
                                val cur = selState.value
                                val startPt = pinPoint(
                                    cur.startPos, cur.startWord,
                                    false
                                )
                                val endPt = pinPoint(
                                    cur.endPos, cur.endWord, true
                                )
                                val dStart = startPt?.let {
                                    (start - it).getDistance()
                                } ?: Float.MAX_VALUE
                                val dEnd = endPt?.let {
                                    (start - it).getDistance()
                                } ?: Float.MAX_VALUE
                                val grabbed = SenseScanLogic
                                    .grabPin(
                                        cur, dStart, dEnd,
                                        grabRadius = 64.dp.toPx()
                                    )
                                selState.value = grabbed ?: run {
                                    val pos = SenseScanLogic
                                        .hitPosition(
                                            senseRects, order,
                                            start.x, start.y
                                        )
                                    SenseScanLogic.startSelection(
                                        pos, wordAt(pos, start.x)
                                    )
                                }
                            }
                        },
                        onDrag = { change, dragAmount ->
                            change.consume()
                            if (mode == SenseMode.LASSO) {
                                val handle = cropHandle.value
                                val existing = cropState.value
                                if (handle !=
                                    SenseScanLogic.CropHandle.NONE &&
                                    existing != null
                                ) {
                                    // Enlarge / shrink / move
                                    // the selected crop live.
                                    val out = SenseScanLogic
                                        .adjustCrop(
                                            SenseRect(
                                                existing.left,
                                                existing.top,
                                                existing.right,
                                                existing.bottom
                                            ),
                                            handle,
                                            dragAmount.x,
                                            dragAmount.y,
                                            size.width.toFloat(),
                                            size.height.toFloat(),
                                            minSize = 56.dp.toPx()
                                        )
                                    cropState.value = Rect(
                                        out.left, out.top,
                                        out.right, out.bottom
                                    )
                                } else {
                                    lasso.add(change.position)
                                }
                            } else {
                                dragState.value =
                                    dragState.value.first to
                                        change.position
                                val cur = selState.value
                                val pos = SenseScanLogic
                                    .hitPosition(
                                        senseRects, order,
                                        change.position.x,
                                        change.position.y,
                                        prevPos = cur.curPos
                                    )
                                if (pos >= 0) {
                                    selState.value =
                                        SenseScanLogic
                                            .dragSelection(
                                                cur, pos,
                                                wordAt(
                                                    pos,
                                                    change.position.x
                                                )
                                            )
                                }
                            }
                        },
                        onDragEnd = {
                            if (mode == SenseMode.LASSO) {
                                if (cropHandle.value !=
                                    SenseScanLogic.CropHandle.NONE
                                ) {
                                    cropHandle.value =
                                        SenseScanLogic
                                            .CropHandle.NONE
                                } else if (lasso.size > 8) {
                                    // Snap the circle to a
                                    // crop rect the user can
                                    // then adjust by its
                                    // handles — not a fixed
                                    // auto-scan box.
                                    val pad = 8.dp.toPx()
                                    val l = (lasso.minOf { it.x }
                                        - pad).coerceAtLeast(0f)
                                    val t = (lasso.minOf { it.y }
                                        - pad).coerceAtLeast(0f)
                                    val r = (lasso.maxOf { it.x }
                                        + pad).coerceAtMost(size.width.toFloat())
                                    val b = (lasso.maxOf { it.y }
                                        + pad)
                                        .coerceAtMost(size.height.toFloat())
                                    if (r - l > 40f && b - t > 40f) {
                                        // Snap to circled content
                                        // (Breeno crop hugs the
                                        // text block): blocks
                                        // >=60% inside the lasso
                                        // box define the crop.
                                        val box = Rect(l, t, r, b)
                                        val inside = blockRects
                                            .filterNotNull()
                                            .filter { br ->
                                                val inter = br
                                                    .intersect(box)
                                                !inter.isEmpty &&
                                                    inter.width *
                                                    inter.height >=
                                                    0.6f * br.width *
                                                    br.height
                                            }
                                        cropState.value =
                                            if (inside.isEmpty()) {
                                                box
                                            } else {
                                                val pad6 =
                                                    6.dp.toPx()
                                                Rect(
                                                    (inside.minOf {
                                                        it.left
                                                    } - pad6)
                                                        .coerceAtLeast(0f),
                                                    (inside.minOf {
                                                        it.top
                                                    } - pad6)
                                                        .coerceAtLeast(0f),
                                                    (inside.maxOf {
                                                        it.right
                                                    } + pad6)
                                                        .coerceAtMost(
                                                            size.width
                                                                .toFloat()
                                                        ),
                                                    (inside.maxOf {
                                                        it.bottom
                                                    } + pad6)
                                                        .coerceAtMost(
                                                            size.height
                                                                .toFloat()
                                                        )
                                                )
                                            }
                                    }
                                }
                                lasso.clear()
                            } else {
                                dragState.value = null to null
                                selState.value =
                                    selState.value.copy(
                                        activeEnd = -1
                                    )
                            }
                        },
                        onDragCancel = {
                            dragState.value = null to null
                            selState.value = selState.value.copy(
                                activeEnd = -1
                            )
                            cropHandle.value =
                                SenseScanLogic.CropHandle.NONE
                            lasso.clear()
                        }
                    )
                }
        ) {
            // After-scan chips: every text line re-drawn
            // sharp from the original screenshot inside a
            // tight rounded rect over the blurred surround
            // — exactly Breeno's highlight (measured pad
            // ~3.5x4dp, radius ~3.5dp). Chip interior is
            // untouched page pixels, so text is fully
            // readable; only the surround recedes.
            val hl = SenseScanLogic.Highlight
            val chipPadX = hl.CHIP_PAD_X_DP.dp.toPx()
            val chipPadY = hl.CHIP_PAD_Y_DP.dp.toPx()
            val chipRadius = hl.CHIP_RADIUS_DP.dp.toPx()
            // Per-line slabs (v4.2.75): one slab per text
            // line with gaps, ragged right edge. The sharp
            // redraw covers the WHOLE chip rect (not rect
            // +1px) so no glyph ink outside the node rect
            // is painted over — the clipped-glyph P0.
            // Lasso mode draws no slabs (clean page).
            if (mode == SenseMode.SELECT) {
                result.blocks.forEachIndexed { bi, block ->
                    val r = blockRects.getOrNull(bi)
                        ?: return@forEachIndexed
                    val lines = if (block.lineRects.isNotEmpty()) {
                        block.lineRects.map { mapRect(it) }
                    } else listOf(r)
                    lines.forEach { lr ->
                        val chip = Rect(
                            (lr.left - chipPadX)
                                .coerceAtLeast(0f),
                            (lr.top - chipPadY)
                                .coerceAtLeast(0f),
                            (lr.right + chipPadX)
                                .coerceAtMost(size.width),
                            (lr.bottom + chipPadY)
                                .coerceAtMost(size.height)
                        )
                        if (chip.width <= 0f ||
                            chip.height <= 0f
                        ) return@forEach
                        drawRoundRect(
                            color = Color(hl.SLAB_FILL),
                            topLeft = chip.topLeft,
                            size = chip.size,
                            cornerRadius = CornerRadius(
                                chipRadius, chipRadius
                            )
                        )
                        clipPath(Path().apply {
                            addRoundRect(
                                androidx.compose.ui.geometry
                                    .RoundRect(
                                        chip,
                                        CornerRadius(
                                            chipRadius,
                                            chipRadius
                                        )
                                    )
                            )
                        }) {
                            drawImage(
                                bitmap.asImageBitmap(),
                                srcOffset = IntOffset(
                                    (chip.left / sx).toInt()
                                        .coerceIn(
                                            0, bitmap.width - 1),
                                    (chip.top / sy).toInt()
                                        .coerceIn(
                                            0, bitmap.height - 1)
                                ),
                                srcSize = IntSize(
                                    (chip.width / sx).toInt()
                                        .coerceIn(
                                            1, bitmap.width -
                                                (chip.left / sx)
                                                    .toInt()
                                        ),
                                    (chip.height / sy).toInt()
                                        .coerceIn(
                                            1, bitmap.height -
                                                (chip.top / sy)
                                                    .toInt()
                                        )
                                ),
                                dstOffset = IntOffset(
                                    chip.left.toInt(),
                                    chip.top.toInt()
                                ),
                                dstSize = IntSize(
                                    chip.width.toInt(),
                                    chip.height.toInt()
                                ),
                                filterQuality =
                                    FilterQuality.None
                            )
                        }
                    }
                }
            }
            // Selected lines: muted rose at 0.30 inside the
            // chip, tight to the glyph box so the dark chip
            // rim stays visible (measured Breeno). Text
            // remains readable through it.
            val startWord =
                if (anchorPos <= curPos) anchorWord else curWord
            val endWord =
                if (anchorPos <= curPos) curWord else anchorWord
            if (mode == SenseMode.SELECT) {
                selected.forEachIndexed { k, i ->
                    val r = blockRects.getOrNull(i)
                        ?: return@forEachIndexed
                    val lines =
                        if (result.blocks[i].lineRects
                                .isNotEmpty()
                        ) {
                            result.blocks[i].lineRects
                                .map { mapRect(it) }
                        } else listOf(r)
                    lines.forEachIndexed { li, lr ->
                        var l = lr.left; var rr = lr.right
                        if (k == 0 && li == 0) {
                            l = lr.left + lr.width *
                                SenseScanLogic.wordFraction(
                                    result.blocks[i].text,
                                    startWord, false
                                )
                        }
                        if (k == selected.lastIndex &&
                            li == lines.lastIndex
                        ) {
                            rr = lr.left + lr.width *
                                SenseScanLogic.wordFraction(
                                    result.blocks[i].text,
                                    endWord, true
                                )
                        }
                        if (rr < l) rr = l
                        val selPad =
                            hl.SELECT_PAD_DP.dp.toPx()
                        val selRadius =
                            hl.SELECT_RADIUS_DP.dp.toPx()
                        drawRoundRect(
                            color = Color(hl.SELECT_COLOR)
                                .copy(alpha = hl.SELECT_ALPHA),
                            topLeft = Offset(
                                l - selPad, lr.top - selPad),
                            size = Size(
                                rr - l + selPad * 2,
                                lr.height + selPad * 2
                            ),
                            cornerRadius = CornerRadius(
                                selRadius, selRadius)
                        )
                    }
                }
            }
            // Lasso path: thick glowing white stroke with
            // a rainbow head at the finger (frame study).
            if (lasso.size > 1) {
                val path = Path().apply {
                    moveTo(lasso[0].x, lasso[0].y)
                    lasso.drop(1).forEach { lineTo(it.x, it.y) }
                }
                drawPath(
                    path, Color.White.copy(alpha = 0.25f),
                    style = Stroke(
                        9.dp.toPx(), cap = StrokeCap.Round,
                        join = StrokeJoin.Round
                    )
                )
                drawPath(
                    path, Color.White,
                    style = Stroke(
                        4.dp.toPx(), cap = StrokeCap.Round,
                        join = StrokeJoin.Round
                    )
                )
                val head = lasso.last()
                drawCircle(
                    brush = Brush.radialGradient(
                        listOf(
                            Color.White,
                            Color(0xFF2FD4C4).copy(alpha = 0.85f),
                            Color(0xFFFF5CA8).copy(alpha = 0.55f),
                            Color.Transparent
                        ),
                        center = head, radius = 14.dp.toPx()
                    ),
                    radius = 14.dp.toPx(), center = head
                )
                drawCircle(Color.White, 4.dp.toPx(), head)
            }
            crop?.let { c ->
                // Inside the crop: sharp original page.
                clipPath(Path().apply { addRect(c) }) {
                    drawImage(
                        bitmap.asImageBitmap(),
                        srcOffset = IntOffset(
                            (c.left / sx).toInt()
                                .coerceIn(0, bitmap.width - 1),
                            (c.top / sy).toInt()
                                .coerceIn(0, bitmap.height - 1)
                        ),
                        srcSize = IntSize(
                            (c.width / sx).toInt().coerceIn(
                                1, bitmap.width - (c.left / sx).toInt()
                            ),
                            (c.height / sy).toInt().coerceIn(
                                1, bitmap.height - (c.top / sy).toInt()
                            )
                        ),
                        dstOffset = IntOffset(
                            c.left.toInt(), c.top.toInt()
                        ),
                        dstSize = IntSize(
                            c.width.toInt(), c.height.toInt()
                        ),
                        filterQuality = FilterQuality.None
                    )
                }
                // Dim only OUTSIDE the crop; selected
                // content stays at full brightness.
                val dim = Color.Black.copy(alpha = 0.08f)
                drawRect(dim, size = Size(size.width, c.top))
                drawRect(
                    dim, Offset(0f, c.bottom),
                    Size(size.width, size.height - c.bottom)
                )
                drawRect(
                    dim, Offset(0f, c.top),
                    Size(c.left, c.height)
                )
                drawRect(
                    dim, Offset(c.right, c.top),
                    Size(size.width - c.right, c.height)
                )
                // Thin border + thick white L corner
                // handles (draggable, frame study).
                drawRoundRect(
                    Color.White.copy(alpha = 0.9f),
                    c.topLeft, c.size,
                    CornerRadius(12.dp.toPx(), 12.dp.toPx()),
                    style = Stroke(1.5.dp.toPx())
                )
                val arm = 18.dp.toPx()
                val active = cropHandle.value
                val corners = listOf(
                    Triple(
                        Offset(c.left, c.top), 1f to 1f,
                        SenseScanLogic.CropHandle.TOP_LEFT
                    ),
                    Triple(
                        Offset(c.right, c.top), -1f to 1f,
                        SenseScanLogic.CropHandle.TOP_RIGHT
                    ),
                    Triple(
                        Offset(c.left, c.bottom), 1f to -1f,
                        SenseScanLogic.CropHandle.BOTTOM_LEFT
                    ),
                    Triple(
                        Offset(c.right, c.bottom), -1f to -1f,
                        SenseScanLogic.CropHandle.BOTTOM_RIGHT
                    )
                )
                corners.forEach { (pt, dir, handle) ->
                    val col = if (active == handle) {
                        Color.White
                    } else Color.White.copy(alpha = 0.85f)
                    listOf(
                        Offset(pt.x + dir.first * arm, pt.y),
                        Offset(pt.x, pt.y + dir.second * arm)
                    ).forEach { end ->
                        drawLine(
                            col, pt, end,
                            strokeWidth = 3.dp.toPx(),
                            cap = StrokeCap.Round
                        )
                    }
                }
            }
            // Magnifier: Breeno capsule ~118x58dp, 1.6x,
            // thin rim, above the finger (v4.2.74's 144dp
            // circle covered 3 lines + the toolbar).
            val finger = dragNow
            if (mode == SenseMode.SELECT && finger != null &&
                dragStart != null
            ) {
                val magW = 118.dp.toPx()
                val magH = 58.dp.toPx()
                val zoom = 1.6f
                val centre = Offset(
                    finger.x.coerceIn(
                        magW / 2 + 8f, size.width - magW / 2 - 8f),
                    (finger.y - 64.dp.toPx())
                        .coerceAtLeast(magH / 2 + 16f)
                )
                val srcWpx = magW / zoom
                val srcHpx = magH / zoom
                val srcX = ((finger.x - srcWpx / 2) / sx)
                    .toInt().coerceIn(0, bitmap.width - 1)
                val srcY = ((finger.y - srcHpx / 2) / sy)
                    .toInt().coerceIn(0, bitmap.height - 1)
                val srcW = (srcWpx / sx).toInt()
                    .coerceIn(1, bitmap.width - srcX)
                val srcH = (srcHpx / sy).toInt()
                    .coerceIn(1, bitmap.height - srcY)
                val magRect = Rect(
                    centre.x - magW / 2, centre.y - magH / 2,
                    centre.x + magW / 2, centre.y + magH / 2
                )
                val magRadius = CornerRadius(magH / 2, magH / 2)
                clipPath(Path().apply {
                    addRoundRect(
                        androidx.compose.ui.geometry.RoundRect(
                            magRect, magRadius))
                }) {
                    drawImage(
                        bitmap.asImageBitmap(),
                        srcOffset = IntOffset(srcX, srcY),
                        srcSize = IntSize(srcW, srcH),
                        dstOffset = IntOffset(
                            magRect.left.toInt(),
                            magRect.top.toInt()
                        ),
                        dstSize = IntSize(
                            magW.toInt(), magH.toInt()
                        )
                    )
                }
                drawRoundRect(
                    Color.White.copy(alpha = 0.35f),
                    magRect.topLeft, magRect.size, magRadius,
                    style = Stroke(1.dp.toPx())
                )
                // 2dp centre tick = exact touch point.
                val srcCentre = Offset(
                    (srcX + srcW / 2f) * sx,
                    (srcY + srcH / 2f) * sy
                )
                val cross = Offset(
                    centre.x + (finger.x - srcCentre.x) * zoom,
                    centre.y + (finger.y - srcCentre.y) * zoom
                )
                drawCircle(
                    Color(hl.SELECT_COLOR), 2.dp.toPx(), cross)
            }
            // BOTH pins, always, drawn LAST (on top of the
            // magnifier) whenever a selection exists. The
            // far pin never moves while the near pin drags:
            // it is anchored in SenseSelection and only the
            // active end follows the finger.
            if (selected.isNotEmpty()) {
                val firstIdx = selected.first()
                val lastIdx = selected.last()
                val firstR = blockRects.getOrNull(firstIdx)
                    ?: selected.firstNotNullOfOrNull {
                        blockRects.getOrNull(it)
                    }
                val lastR = blockRects.getOrNull(lastIdx)
                    ?: selected.asReversed()
                        .firstNotNullOfOrNull {
                            blockRects.getOrNull(it)
                        }
                if (firstR != null && lastR != null) {
                    val startPt = Offset(
                        firstR.left + firstR.width *
                            SenseScanLogic.wordFraction(
                                result.blocks[firstIdx].text,
                                sel.startWord, false
                            ), firstR.bottom + 4.dp.toPx()
                    )
                    val endPt = Offset(
                        lastR.left + lastR.width *
                            SenseScanLogic.wordFraction(
                                result.blocks[lastIdx].text,
                                sel.endWord, true
                            ), lastR.bottom + 4.dp.toPx()
                    )
                    listOf(startPt, endPt).forEach { pt ->
                        // Solid dot only (Breeno): no stem,
                        // no white core, no shadow lollipop
                        // covering glyphs.
                        drawCircle(
                            Color(hl.SELECT_COLOR),
                            5.dp.toPx(), pt
                        )
                    }
                }
            }
        }

        if (magicGlow.value > 0.01f) {
            GlowSweep(strength = magicGlow.value)
        }

        // QR / entity markers.
        if (mode == SenseMode.SELECT) result.entities
            .filter { it.rect != null }.forEach { e ->
            val r = mapRect(e.rect!!)
            val cx = with(density) { (r.center.x).toDp() }
            val cy = with(density) { (r.center.y).toDp() }
            Box(
                Modifier.offset(x = cx - 21.dp, y = cy - 21.dp)
                    .size(42.dp).clip(CircleShape)
                    .background(Color(0xFF30D158).copy(alpha = 0.25f))
                    .border(2.dp, Color(0xFF30D158), CircleShape)
                    .sensePress(SenseScanLogic.Press.ICON_SCALE) {
                        entitySheet = e
                    },
                contentAlignment = Alignment.Center
            ) {
                GlyphIcon(
                    if (e.source == SenseSource.QR) Glyph.QR
                    else Glyph.NORTH_EAST, Color.White, 20.dp
                )
            }
        }

        CloseX(onClose, Modifier.align(Alignment.TopEnd))

        if (result.secureBlocked) {
            Text(
                "Protected screen — text only",
                fontFamily = IslandFont, fontSize = 13.sp,
                color = Color.White,
                modifier = Modifier.align(Alignment.TopCenter)
                    .padding(
                        top = with(density) {
                            WindowInsets.statusBars
                                .getTop(density).toDp()
                        } + 16.dp
                    )
                    .clip(RoundedCornerShape(50))
                    .background(Color.Black.copy(alpha = 0.35f))
                    .padding(horizontal = 14.dp, vertical = 8.dp)
            )
        }

        val navBottom = with(density) {
            WindowInsets.navigationBars.getBottom(density).toDp()
        }
        // Translucent pill surface (frame study): page
        // content stays visible around and faintly
        // through every toolbar — no opaque bar ever
        // covers the bottom of the screen.

        // Selection toolbar: floats just above the
        // selected lines (below them near the top), so
        // it never hides the text being copied.
        if (selected.isNotEmpty() && mode == SenseMode.SELECT &&
            dragNow == null) {
            val sw = if (anchorPos <= curPos) anchorWord
                else curWord
            val ew = if (anchorPos <= curPos) curWord
                else anchorWord
            val text = selected.mapIndexed { k, i ->
                val words = SenseScanLogic.segmentWords(
                    result.blocks[i].text
                )
                when {
                    words.isEmpty() -> result.blocks[i].text
                    selected.size == 1 -> words.subList(
                        sw.coerceIn(0, words.lastIndex),
                        (ew + 1).coerceIn(
                            sw + 1, words.size
                        )
                    ).joinToString(" ")
                    k == 0 -> words.drop(
                        sw.coerceIn(0, words.lastIndex)
                    ).joinToString(" ")
                    k == selected.lastIndex -> words.take(
                        (ew + 1).coerceIn(1, words.size)
                    ).joinToString(" ")
                    else -> result.blocks[i].text
                }
            }.joinToString("\n")
            val firstR = selected.firstNotNullOfOrNull {
                blockRects.getOrNull(it)
            }
            val lastR = selected.asReversed()
                .firstNotNullOfOrNull { blockRects.getOrNull(it) }
            val barW = 150.dp
            val barX = if (firstR != null) {
                with(density) {
                    (firstR.center.x.toDp() - barW / 2)
                        .coerceIn(8.dp, maxWidth - barW - 8.dp)
                }
            } else (maxWidth - barW) / 2
            val barY = if (firstR != null && lastR != null) {
                with(density) {
                    // Below the selection (Breeno); flip
                    // above only when there is no room.
                    val below = lastR.bottom.toDp() + 18.dp
                    if (below + 48.dp <=
                        maxHeight - navBottom - 56.dp
                    ) below
                    else (firstR.top.toDp() - 58.dp)
                        .coerceAtLeast(56.dp)
                }
            } else maxHeight - 160.dp
            Row(
                Modifier.align(Alignment.TopStart)
                    .offset(x = barX, y = barY)
                    .sensePopIn()
                    .clip(RoundedCornerShape(50))
                    .background(
                        Color(0xFF232328).copy(alpha = 0.72f)
                    )
                    .padding(horizontal = 6.dp, vertical = 2.dp),
                horizontalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                ToolIconBtn(Glyph.COPY) { copyText(text) }
                ToolIconBtn(Glyph.SEARCH) {
                    // Browser opens over a hidden overlay;
                    // scan re-shows on return, X only ends it.
                    if (!searchExternal(context, text)) {
                        showFeedback(
                            SenseScanLogic.FeedbackKind.FAILED
                        )
                    }
                }
                ToolIconBtn(Glyph.SHARE) {
                    // Hide-and-return; failure is shown,
                    // never a silent no-op.
                    if (!SenseActions.share(context, text)) {
                        showFeedback(
                            SenseScanLogic.FeedbackKind.FAILED
                        )
                    }
                }
            }
        }

        // Crop toolbar: icon-only pill centred directly
        // under the crop (flips above near the bottom),
        // tracking the rect as handles move it — the
        // Breeno layout. Copy/extract read the CURRENT
        // adjusted rect, never the original lasso.
        crop?.let { c ->
            val inCrop = result.blocks.filter { b ->
                b.rect?.let { mapRect(it).overlaps(c) } == true
            }
            val cropText = inCrop.joinToString("\n") { it.text }
            val barW = 210.dp
            val barX = with(density) {
                (c.center.x.toDp() - barW / 2)
                    .coerceIn(8.dp, maxWidth - barW - 8.dp)
            }
            val barY = with(density) {
                val below = c.bottom.toDp() + 12.dp
                if (below + 56.dp <= maxHeight - navBottom - 64.dp) {
                    below
                } else {
                    (c.top.toDp() - 64.dp).coerceAtLeast(56.dp)
                }
            }
            Row(
                Modifier.align(Alignment.TopStart)
                    .offset(x = barX, y = barY)
                    .sensePopIn()
                    .clip(RoundedCornerShape(50))
                    .background(
                        Color(0xFF232328).copy(alpha = 0.72f)
                    )
                    .padding(horizontal = 6.dp, vertical = 2.dp),
                horizontalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                // Every button answers visibly: press dip,
                // then a feedback pill or a real external
                // screen. No silent no-ops (recorded
                // defect: 6.4s of taps, zero frame change).
                ToolIconBtn(Glyph.DOWNLOAD) {
                    scope.launch {
                        val ok = withContext(Dispatchers.IO) {
                            saveCrop(context, bitmap, c, sx, sy)
                        }
                        showFeedback(
                            if (ok) {
                                SenseScanLogic.FeedbackKind.SAVED
                            } else {
                                SenseScanLogic.FeedbackKind.FAILED
                            }
                        )
                    }
                }
                ToolIconBtn(Glyph.PEN) {
                    // Edit means edit (was a duplicate Share).
                    // Prepare on IO, launch on main: launching
                    // from IO raced the overlay hide and the
                    // editor/chooser could open underneath.
                    scope.launch {
                        val intent = withContext(Dispatchers.IO) {
                            editCropIntent(context, bitmap, c, sx, sy)
                        }
                        val ok = intent?.let {
                            SenseOverlayWindow.launchExternal(
                                context, it
                            )
                        } ?: false
                        if (!ok) {
                            showFeedback(
                                SenseScanLogic.FeedbackKind.FAILED
                            )
                        }
                    }
                }
                ToolIconBtn(Glyph.COPY) {
                    if (cropText.isNotBlank()) copyText(cropText)
                    else scope.launch {
                        val ok = withContext(Dispatchers.IO) {
                            copyCropImage(
                                context, bitmap, c, sx, sy
                            )
                        }
                        showFeedback(
                            if (ok) {
                                SenseScanLogic.FeedbackKind.COPIED
                            } else {
                                SenseScanLogic.FeedbackKind.FAILED
                            }
                        )
                    }
                }
                ToolIconBtn(Glyph.EXTRACT) {
                    if (cropText.isNotBlank()) {
                        extractOverride = result.copy(
                            blocks = inCrop,
                            fullText = cropText,
                            entities = result.entities.filter { e ->
                                e.rect?.let {
                                    mapRect(it).overlaps(c)
                                } == true
                            }
                        )
                        showExtract = true
                    } else {
                        scope.launch {
                            val ok = withContext(Dispatchers.IO) {
                                copyCropImage(
                                    context, bitmap, c, sx, sy
                                )
                            }
                            showFeedback(
                                if (ok) {
                                    SenseScanLogic
                                        .FeedbackKind.COPIED
                                } else {
                                    SenseScanLogic
                                        .FeedbackKind.FAILED
                                }
                            )
                        }
                    }
                }
                ToolIconBtn(Glyph.SHARE) {
                    // First tap opens: intent prepared on IO,
                    // launched on main with hide-and-return.
                    scope.launch {
                        val intent = withContext(Dispatchers.IO) {
                            shareCropIntent(context, bitmap, c, sx, sy)
                        }
                        val ok = intent?.let {
                            SenseOverlayWindow.launchExternal(
                                context, it
                            )
                        } ?: false
                        if (!ok) {
                            showFeedback(
                                SenseScanLogic.FeedbackKind.FAILED
                            )
                        }
                    }
                }
            }
        }

        // Bottom bar (v4.2.75 Breeno): ONE translucent
        // compact bar, no borders, segments inside it —
        // circle-select, Extract text, Export. Hidden
        // while text is selected (Stop selecting pill
        // replaces it, Breeno selection state); lasso
        // mode also collapses to Stop selecting.
        val barBg = Color.White.copy(alpha = 0.10f)
        if (mode == SenseMode.LASSO ||
            selected.isNotEmpty()
        ) {
            Row(
                Modifier.align(Alignment.BottomStart)
                    .padding(
                        start = 14.dp,
                        bottom = navBottom + 14.dp
                    )
                    .height(38.dp)
                    .clip(RoundedCornerShape(50))
                    .background(
                        Color(0xFF26262B).copy(alpha = 0.55f)
                    )
                    .sensePress(
                        SenseScanLogic.Press.PILL_SCALE
                    ) {
                        if (mode == SenseMode.LASSO) {
                            mode = SenseMode.SELECT
                            cropState.value = null
                        } else {
                            selState.value =
                                SenseScanLogic.SenseSelection()
                        }
                    }
                    .padding(horizontal = 14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                GlyphIcon(Glyph.LASSO, Color.White, 17.dp)
                Spacer(Modifier.width(7.dp))
                Text(
                    "Stop selecting", fontFamily = IslandFont,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    color = Color.White
                )
            }
        } else {
            Row(
                Modifier.align(Alignment.BottomStart)
                    .padding(
                        start = 14.dp,
                        bottom = navBottom + 14.dp
                    )
                    .height(38.dp)
                    .clip(RoundedCornerShape(50))
                    .background(
                        Color(0xFF26262B).copy(alpha = 0.55f)
                    )
                    .padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    Modifier.size(38.dp).clip(CircleShape)
                        .background(barBg)
                        .sensePress(
                            SenseScanLogic.Press.ICON_SCALE
                        ) {
                            cropState.value = null
                            mode = SenseMode.LASSO
                        },
                    contentAlignment = Alignment.Center
                ) {
                    GlyphIcon(Glyph.LASSO, Color.White, 19.dp)
                }
                BarSegment(Glyph.EXTRACT, "Extract text") {
                    extractOverride = null
                    showExtract = true
                }
                BarSegment(Glyph.EXPORT, "Export") {
                    if (!SenseActions.share(
                            context, result.fullText)
                    ) {
                        showFeedback(
                            SenseScanLogic.FeedbackKind.FAILED
                        )
                    }
                }
            }
        }

        feedback?.let { (kind, trigger, preview) ->
            // Preview card bottom-left (Breeno); failure
            // pill bottom-centre above the bars.
            if (kind != SenseScanLogic.FeedbackKind.FAILED &&
                !preview.isNullOrBlank()
            ) {
                FeedbackPill(
                    kind, trigger,
                    Modifier.align(Alignment.BottomStart)
                        .padding(
                            start = 14.dp,
                            bottom = navBottom + 64.dp
                        ),
                    preview = preview
                )
            } else {
                FeedbackPill(
                    kind, trigger,
                    Modifier.align(Alignment.BottomCenter)
                        .padding(bottom = navBottom + 64.dp)
                )
            }
        }

        if (showExtract) {
            // Breeno extract: page shrinks to a centred
            // thumbnail on black, sheet rises below it.
            // No scrim-tap close (Close / expand returns).
            val sheetAnim = remember {
                Animatable(0f)
            }
            LaunchedEffect(Unit) {
                sheetAnim.animateTo(
                    1f,
                    tween(
                        320, easing = FastOutSlowInEasing
                    )
                )
            }
            Column(
                Modifier.fillMaxSize()
                    .background(
                        Color.Black.copy(
                            alpha = 0.92f * sheetAnim.value
                        )
                    )
            ) {
                Box(
                    Modifier.fillMaxWidth()
                        .weight(1f)
                        .graphicsLayer {
                            val sc = 1.35f -
                                0.35f * sheetAnim.value
                            scaleX = sc; scaleY = sc
                            alpha = sheetAnim.value
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Box(
                        Modifier.fillMaxWidth(0.72f)
                            .height(boxMaxH * 0.34f)
                            .clip(RoundedCornerShape(12.dp))
                    ) {
                        Image(
                            bitmap.asImageBitmap(),
                            contentDescription = null,
                            modifier = Modifier.fillMaxSize(),
                            contentScale =
                                ContentScale.FillBounds,
                            filterQuality = FilterQuality.High
                        )
                        Box(
                            Modifier.align(
                                Alignment.BottomEnd)
                                .padding(8.dp)
                                .size(30.dp)
                                .clip(CircleShape)
                                .background(
                                    Color.Black.copy(
                                        alpha = 0.45f)
                                )
                                .sensePress(
                                    SenseScanLogic.Press
                                        .ICON_SCALE
                                ) { showExtract = false },
                            contentAlignment =
                                Alignment.Center
                        ) {
                            GlyphIcon(
                                Glyph.NORTH_EAST,
                                Color.White, 15.dp
                            )
                        }
                    }
                }
                Box(
                    Modifier.graphicsLayer {
                        translationY =
                            (1f - sheetAnim.value) * 220f
                    }
                ) {
                    ExtractSheet(
                        extractOverride ?: result,
                        { showExtract = false },
                        onCopied = { copied ->
                            showFeedback(
                                SenseScanLogic.FeedbackKind
                                    .COPIED,
                                copied
                            )
                        },
                        onFailed = {
                            showFeedback(
                                SenseScanLogic.FeedbackKind
                                    .FAILED
                            )
                        }
                    )
                }
            }
        }
        entitySheet?.let { e ->
            Box(
                Modifier.fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.45f))
                    .clickable { entitySheet = null }
            )
            Column(
                Modifier.align(Alignment.BottomCenter)
                    .sensePopIn()
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp))
                    .background(Color(0xFF141417))
                    .padding(16.dp)
            ) {
                SenseEntityCard(e, onClose)
                Spacer(Modifier.height(10.dp))
            }
        }
    }
}

/** Icon-only toolbar button (crop bar, frame study). */
@Composable
private fun ToolIconBtn(glyph: Glyph, onClick: () -> Unit) {
    Box(
        Modifier.size(40.dp).clip(CircleShape)
            .sensePress(SenseScanLogic.Press.ICON_SCALE) {
                onClick()
            },
        contentAlignment = Alignment.Center
    ) { GlyphIcon(glyph, Color.White, 21.dp) }
}

/** Bottom-bar segment: icon + 13sp label, no border. */
@Composable
private fun BarSegment(
    glyph: Glyph, label: String, onClick: () -> Unit
) {
    Row(
        Modifier.height(38.dp)
            .clip(RoundedCornerShape(50))
            .sensePress(SenseScanLogic.Press.PILL_SCALE) {
                onClick()
            }
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        GlyphIcon(glyph, Color.White, 17.dp)
        Spacer(Modifier.width(6.dp))
        Text(
            label, fontFamily = IslandFont, fontSize = 13.sp,
            fontWeight = FontWeight.Medium, color = Color.White
        )
    }
}

/** Extract text sheet: word chips, select all, copy/search/share. */
@Composable
private fun ExtractSheet(
    result: SenseScanResult,
    onClose: () -> Unit,
    full: Boolean = false,
    onCopied: (String) -> Unit = {},
    onFailed: () -> Unit = {}
) {
    val context = LocalContext.current
    val words = remember(result.fullText) {
        SenseScanLogic.segmentWords(result.fullText).take(600)
    }
    val selected = remember { mutableStateListOf<Int>() }
    val text = if (selected.isEmpty()) result.fullText
    else selected.sorted().joinToString(" ") { words[it] }
    BoxWithConstraints {
        val sheetH = if (full) maxHeight
            else maxHeight * 0.54f
        Column(
            Modifier.fillMaxWidth()
                .height(sheetH)
                .clip(
                    RoundedCornerShape(
                        topStart = 26.dp, topEnd = 26.dp)
                )
                .background(Color(0xFF17171A))
                .padding(horizontal = 18.dp, vertical = 10.dp)
        ) {
            // Drag handle (Breeno sheet).
            Box(
                Modifier.align(Alignment.CenterHorizontally)
                    .width(36.dp).height(4.dp)
                    .clip(RoundedCornerShape(50))
                    .background(
                        Color.White.copy(alpha = 0.28f))
            )
            Spacer(Modifier.height(10.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                "Close", fontFamily = IslandFont, fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                color = Color(0xFFFF5CA8),
                modifier = Modifier
                    .sensePress(SenseScanLogic.Press.PILL_SCALE) {
                        onClose()
                    }
                    .padding(6.dp)
            )
            Spacer(Modifier.weight(1f))
            Text(
                "Extract text", fontFamily = IslandFont,
                fontSize = 16.sp, fontWeight = FontWeight.Bold,
                color = Color.White
            )
            Spacer(Modifier.weight(1f))
            Text(
                if (selected.size == words.size && words.isNotEmpty()) {
                    "Deselect all"
                } else "Select all",
                fontFamily = IslandFont, fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                color = Color(0xFFFF5CA8),
                modifier = Modifier.sensePress(
                    SenseScanLogic.Press.PILL_SCALE
                ) {
                    if (selected.size == words.size) selected.clear()
                    else {
                        selected.clear()
                        selected.addAll(words.indices)
                    }
                }.padding(6.dp)
            )
        }
        Spacer(Modifier.height(12.dp))
        Column(
            Modifier.weight(1f)
                .verticalScroll(rememberScrollState())
        ) {
            SenseWordChips(words, selected)
        if (result.entities.isNotEmpty()) {
            Spacer(Modifier.height(10.dp))
            Column(
                Modifier.heightIn(max = 240.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                result.entities.forEach { SenseEntityCard(it, onClose) }
            }
        }
        }
        Spacer(Modifier.height(14.dp))
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceEvenly
        ) {
            ToolIconBtn(Glyph.COPY) {
                val cm = context.getSystemService(
                    ClipboardManager::class.java
                )
                cm?.setPrimaryClip(
                    ClipData.newPlainText("Screen Sense", text)
                )
                onCopied(text)
            }
            ToolIconBtn(Glyph.SEARCH) {
                if (!searchExternal(context, text)) {
                    onFailed()
                }
            }
            ToolIconBtn(Glyph.SHARE) {
                if (!SenseActions.share(context, text)) {
                    onFailed()
                }
            }
        }
        Spacer(Modifier.height(16.dp))
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SenseWordChips(
    words: List<String>,
    selected: MutableList<Int>
) {
    // True flow layout (Breeno), 8dp gaps both axes.
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        words.forEachIndexed { i, word ->
            val isSel = i in selected
            SenseWordChip(word, isSel) {
                if (isSel) selected.remove(i)
                else selected.add(i)
            }
        }
    }
}

@Composable
private fun SenseWordChip(
    word: String, isSel: Boolean, onClick: () -> Unit
) {
    val bg by animateColorAsState(
        targetValue = if (isSel) {
            Color(SenseScanLogic.Highlight.SELECT_COLOR)
                .copy(alpha = 0.85f)
        } else Color(0xFF2A2A2E),
        animationSpec = tween(180),
        label = "chipBg"
    )
    val fg by animateColorAsState(
        targetValue = if (isSel) Color.White
        else Color.White.copy(alpha = 0.9f),
        animationSpec = tween(180),
        label = "chipFg"
    )
    Box(
        Modifier.clip(RoundedCornerShape(10.dp))
            .background(bg)
            .sensePress(SenseScanLogic.Press.CHIP_SCALE) {
                onClick()
            }
            .padding(horizontal = 11.dp, vertical = 7.dp)
    ) {
        Text(
            word, fontFamily = IslandFont,
            fontSize = 15.5.sp,
            fontWeight = if (isSel) FontWeight.Bold
            else FontWeight.Medium,
            color = fg
        )
    }
}

private fun cropBitmap(
    bitmap: Bitmap, c: Rect, sx: Float, sy: Float
): Bitmap? {
    val l = (c.left / sx).toInt().coerceIn(0, bitmap.width - 1)
    val t = (c.top / sy).toInt().coerceIn(0, bitmap.height - 1)
    val r = (c.right / sx).toInt().coerceIn(l + 1, bitmap.width)
    val b = (c.bottom / sy).toInt().coerceIn(t + 1, bitmap.height)
    return try {
        Bitmap.createBitmap(bitmap, l, t, r - l, b - t)
    } catch (e: Exception) {
        null
    }
}

private fun saveCrop(
    context: Context, bitmap: Bitmap, c: Rect, sx: Float, sy: Float
): Boolean {
    val crop = cropBitmap(bitmap, c, sx, sy) ?: return false
    return try {
        val values = ContentValues().apply {
            put(
                MediaStore.Images.Media.DISPLAY_NAME,
                "screen-sense-${System.currentTimeMillis()}.png"
            )
            put(MediaStore.Images.Media.MIME_TYPE, "image/png")
            if (Build.VERSION.SDK_INT >= 29) {
                put(
                    MediaStore.Images.Media.RELATIVE_PATH,
                    Environment.DIRECTORY_PICTURES +
                        "/Mohnish Island"
                )
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
        }
        val uri = context.contentResolver.insert(
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values
        ) ?: return false
        // Verify the write: the old code returned true
        // even when the stream was null or compress
        // failed, so Save could claim success on an
        // empty gallery entry.
        val written = context.contentResolver
            .openOutputStream(uri)?.use { out ->
                crop.compress(Bitmap.CompressFormat.PNG, 100, out)
            } ?: false
        if (Build.VERSION.SDK_INT >= 29) {
            values.clear()
            values.put(MediaStore.Images.Media.IS_PENDING, 0)
            context.contentResolver.update(uri, values, null, null)
        }
        if (!written) {
            context.contentResolver.delete(uri, null, null)
        }
        DiagLog.log(
            DiagLog.STATE, "senseScan saveCrop ok=$written"
        )
        written
    } catch (e: Exception) {
        DiagLog.log(
            DiagLog.STATE,
            "senseScan saveCrop failed ${e.javaClass.simpleName}"
        )
        false
    }
}

private fun cropFile(
    context: Context, bitmap: Bitmap, c: Rect, sx: Float, sy: Float
): File? {
    val crop = cropBitmap(bitmap, c, sx, sy) ?: return null
    return try {
        val dir = File(context.cacheDir, "scans").apply { mkdirs() }
        val file = File(dir, "sense-crop.png")
        val written = FileOutputStream(file).use { out ->
            crop.compress(Bitmap.CompressFormat.PNG, 100, out)
        }
        if (written && file.length() > 0) file else null
    } catch (e: Exception) {
        DiagLog.log(
            DiagLog.STATE,
            "senseScan cropFile failed ${e.javaClass.simpleName}"
        )
        null
    }
}

/** FileProvider uri for the crop, or null (never throws). */
private fun cropUri(
    context: Context, bitmap: Bitmap, c: Rect, sx: Float, sy: Float
): android.net.Uri? {
    val file = cropFile(context, bitmap, c, sx, sy) ?: return null
    return try {
        FileProvider.getUriForFile(
            context, context.packageName + ".scannerfiles", file
        )
    } catch (e: Exception) {
        DiagLog.log(
            DiagLog.STATE,
            "senseScan cropUri failed ${e.javaClass.simpleName}"
        )
        null
    }
}

/**
 * Share-crop chooser intent (IO: writes the crop file).
 * Launching is the caller's job, on the main thread via
 * SenseOverlayWindow.launchExternal — hide-and-return,
 * never dismiss. Grant flag + ClipData on BOTH the send
 * intent and the chooser (Android 10+ only propagates
 * the uri grant through ClipData).
 */
private fun shareCropIntent(
    context: Context, bitmap: Bitmap, c: Rect, sx: Float, sy: Float
): Intent? {
    val uri = cropUri(context, bitmap, c, sx, sy) ?: return null
    val intent = Intent(Intent.ACTION_SEND)
        .setType("image/png")
        .putExtra(Intent.EXTRA_STREAM, uri)
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    intent.clipData = ClipData.newUri(
        context.contentResolver, "Screen Sense", uri
    )
    val chooser = Intent.createChooser(intent, "Share")
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    chooser.clipData = intent.clipData
    return chooser
}

/** Edit-crop intent (IO). No editor installed: fall
 *  back to sharing rather than a dead-feeling tap. */
private fun editCropIntent(
    context: Context, bitmap: Bitmap, c: Rect, sx: Float, sy: Float
): Intent? {
    val uri = cropUri(context, bitmap, c, sx, sy) ?: return null
    val intent = Intent(Intent.ACTION_EDIT)
        .setDataAndType(uri, "image/png")
        .addFlags(
            Intent.FLAG_GRANT_READ_URI_PERMISSION or
                Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        )
    intent.clipData = ClipData.newUri(
        context.contentResolver, "Screen Sense", uri
    )
    val resolved = try {
        context.packageManager.queryIntentActivities(intent, 0)
    } catch (e: Exception) {
        emptyList()
    }
    if (resolved.isEmpty()) {
        return shareCropIntent(context, bitmap, c, sx, sy)
    }
    return intent
}

/**
 * Web search for [text]: browser over a hidden overlay,
 * scan re-shows when the scanned app returns.
 */
private fun searchExternal(context: Context, text: String): Boolean {
    val search = Intent(Intent.ACTION_WEB_SEARCH)
        .putExtra(android.app.SearchManager.QUERY, text)
    if (SenseOverlayWindow.launchExternal(context, search)) {
        return true
    }
    val view = Intent(
        Intent.ACTION_VIEW,
        android.net.Uri.parse(
            "https://www.google.com/search?q=" +
                android.net.Uri.encode(text)
        )
    )
    return SenseOverlayWindow.launchExternal(context, view)
}

private fun copyCropImage(
    context: Context, bitmap: Bitmap, c: Rect, sx: Float, sy: Float
): Boolean {
    val uri = cropUri(context, bitmap, c, sx, sy) ?: return false
    val cm = context.getSystemService(ClipboardManager::class.java)
        ?: return false
    return try {
        cm.setPrimaryClip(
            ClipData.newUri(
                context.contentResolver, "Screen Sense", uri
            )
        )
        true
    } catch (e: Exception) {
        false
    }
}

package com.mohnish.island

import android.os.SystemClock
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * v4.2.58 story surface: 88dp stage, strip-relative scene,
 * label safe-zone left (head can never collide), 66dp pet
 * doing physical work on a ~56dp prop as one centred group,
 * cosy rug/light-pool + contact shadows, restrained
 * per-story radial tint (off on pure black), rationed
 * payoff sparkles. Single clock offset by the morph-in so
 * the opening is seen; scheduler deadline includes it.
 */
@Composable
fun StoryStripCard(card: CardData) {
    val state = IslandState.state.value
    // Frozen spec: live fields changing under a running story
    // (percent, progress) never swap the choreography mid-t.
    val spec = Story457.byId(state.previewStripSpecId)
        ?: Story457.forCard(card) ?: return
    val startedAt = state.previewStripStartedAtElapsedMs
    var elapsed by remember(card.id, startedAt, spec.id) {
        mutableLongStateOf(
            StoryClock457.storyElapsedMs(
                SystemClock.elapsedRealtime() - startedAt))
    }
    LaunchedEffect(card.id, startedAt, spec.id) {
        while (elapsed < spec.durationMs) {
            withFrameMillis {
                elapsed = StoryClock457.storyElapsedMs(
                    SystemClock.elapsedRealtime() - startedAt)
            }
        }
    }
    // Master prompt Phase 3: charging uses the sprite-sheet
    // production renderer (same as PetAnimationGallery).
    // Every other alert keeps its existing choreography
    // until charging is owner-approved (Phase 6).
    if (spec.id == "charging") {
        PetChargingSpriteScene(
            elapsedMs = elapsed,
            durationMs = spec.durationMs,
            percent = card.percent,
            modifier = Modifier.fillMaxSize()
        )
        return
    }
    StoryStripScene(
        spec = spec,
        elapsedMs = elapsed,
        percent = card.percent,
        label = stripLabel(card)
    )
}

private fun stripLabel(card: CardData): String = when (card.type) {
    CardType.CHARGING -> "${card.percent.coerceIn(0, 100)}%"
    CardType.PROGRESS ->
        if (card.percent in 0..100) "${card.percent}%" else ""
    CardType.SCREEN_RECORDING ->
        if (card.extra["paused"] == "true") "Paused"
        else card.timeText.ifBlank { "Recording" }
    else -> card.title.take(30)
}

@Composable
fun StoryStripScene(
    spec: StorySpec457,
    elapsedMs: Long,
    percent: Int,
    label: String,
    btKind: BtKind? = null
) {
    val t = (elapsedMs.toFloat() / spec.durationMs)
        .coerceIn(0f, 1f)
    BoxWithConstraints(
        Modifier.fillMaxSize().background(Color.Black)
    ) {
        val w = maxWidth.value
        // Strip-relative scene at final geometry: measured
        // settled-size and clip-revealed by the morphing
        // shell, never compressed into it (no decapitation).
        val sceneW = StoryGeometry457.sceneWidthDp(w)
        val sceneLeft = StoryGeometry457.sceneLeftDp(w)
        val scaled = spec.copy(
            xScale = StoryGeometry457.sceneScale(w))
        val pose = Story457.poseAt(scaled, elapsedMs)
        val mech = Story457.mechanismAt(scaled, t)
        val groundDp = StoryGeometry457.GROUND_DP
        val petCxDp = sceneLeft + pose.xDp
        val labelWDp = StoryGeometry457.LABEL_W_DP *
            scaled.xScale
        val tint = storyTint(scaled, percent)
        val pureBlack = Prefs.pureBlackIsland
        Canvas(Modifier.fillMaxSize()) {
            val groundY = groundDp * density
            val sl = sceneLeft * density
            // Per-story radial tint, restrained, behind the
            // action point only. Pure black: fully off.
            if (!pureBlack) {
                val cxPx = sl + scaled.pawX * density
                val cyPx = groundY - 30.dp.toPx()
                val rPx = 92.dp.toPx()
                drawCircle(
                    brush = androidx.compose.ui.graphics.Brush
                        .radialGradient(
                            0f to tint.copy(alpha = 0.17f),
                            0.65f to tint.copy(alpha = 0.06f),
                            1f to Color.Transparent,
                            center = Offset(cxPx, cyPx),
                            radius = rPx),
                    radius = rPx, center = Offset(cxPx, cyPx))
            }
            // Cosy rug / light-pool under the duo only —
            // no full-width treadmill bar.
            val rugLeft = sl + (labelWDp + 2f) * density
            val rugW = (sceneW - labelWDp - 4f) * density
            drawOval(
                if (pureBlack) Color(0xFF101216)
                else tint.copy(alpha = 0.13f),
                Offset(rugLeft, groundY - 6.dp.toPx()),
                Size(rugW, 12.dp.toPx()))
            drawOval(
                Color.White.copy(alpha = 0.05f),
                Offset(rugLeft + rugW * 0.18f,
                    groundY - 4.5.dp.toPx()),
                Size(rugW * 0.64f, 9.dp.toPx()))
            // Prop contact shadow.
            drawOval(
                Color.Black.copy(alpha = 0.55f),
                Offset(
                    sl + (scaled.propCx - 32f) * density,
                    groundY - 3.5.dp.toPx()),
                Size(64.dp.toPx(), 7.dp.toPx())
            )
            drawStoryProp(
                scaled, mech, t, percent, btKind,
                sceneLeftDp = sceneLeft,
                pawXD = pose.pawXD,
                groundY = groundY)
            // Operating handle at the mechanism point.
            val mechXD = if (scaled.mode ==
                StoryMode457.PULL_AWAY) pose.pawXD + 4f
            else scaled.mechX
            if (t >= scaled.contactT - 0.06f &&
                t <= scaled.workEndT + 0.04f
            ) {
                val hx = sl + mechXD * density
                val hy = groundY + pose.pawYD * density
                drawRoundRect(
                    Color(0xFF3D4A61),
                    Offset(hx - 3.dp.toPx(), hy - 9.dp.toPx()),
                    Size(10.dp.toPx(), 18.dp.toPx()),
                    CornerRadius(5.dp.toPx())
                )
                drawCircle(
                    Color.White.copy(alpha = 0.9f),
                    2.6.dp.toPx(), Offset(hx + 2.dp.toPx(), hy))
            }
            // Pull tether: visibly hauls the mechanism.
            if (scaled.mode == StoryMode457.PULL_AWAY &&
                scaled.id != "dark_on" && scaled.id != "dark_off" &&
                scaled.id != "charging" &&
                t >= scaled.contactT - 0.04f &&
                t <= scaled.workEndT + 0.10f
            ) {
                val pawPx = Offset(
                    sl + pose.pawXD * density,
                    groundY + pose.pawYD * density)
                val mechPx = Offset(
                    sl + scaled.mechX * density,
                    groundY - 28.dp.toPx())
                val tether = Path().apply {
                    moveTo(pawPx.x, pawPx.y)
                    quadraticBezierTo(
                        (pawPx.x + mechPx.x) / 2f,
                        maxOf(pawPx.y, mechPx.y) + 7.dp.toPx(),
                        mechPx.x, mechPx.y)
                }
                drawPath(
                    tether,
                    if (scaled.id.startsWith("dnd"))
                        Color(0xFF5E5CE6)
                    else Color(0xFF8FA3C4),
                    style = Stroke(
                        4.dp.toPx(),
                        cap = androidx.compose.ui.graphics
                            .StrokeCap.Round))
            }
            // Climb step under lifted feet.
            if (scaled.liftDp > 0f && pose.yDp < -3f) {
                val stepH = (-pose.yDp).coerceAtMost(scaled.liftDp)
                drawRoundRect(
                    Color(0xFF42506B),
                    Offset(
                        (petCxDp - 24f) * density,
                        groundY - stepH * density),
                    Size(48.dp.toPx(), stepH * density),
                    CornerRadius(4.dp.toPx())
                )
                drawLine(
                    Color.White.copy(alpha = 0.35f),
                    Offset(
                        (petCxDp - 24f) * density,
                        groundY - stepH * density),
                    Offset(
                        (petCxDp + 24f) * density,
                        groundY - stepH * density),
                    strokeWidth = 2.5.dp.toPx())
            }
            // Pet contact shadow: shrinks/fades as it lifts.
            val lift = (-pose.yDp).coerceIn(0f, 24f)
            val shadowW = 50f - lift * 0.7f
            drawOval(
                Color.Black.copy(
                    alpha = 0.55f - lift * 0.012f),
                Offset(
                    (petCxDp - shadowW / 2f) * density,
                    groundY - 3.5.dp.toPx()),
                Size(shadowW * density, 7.dp.toPx())
            )
            // Contact spark at the paw, first step only.
            if (t in scaled.contactT..(scaled.contactT + 0.07f)) {
                val cx = sl + pose.pawXD * density
                val cy = groundY + pose.pawYD * density
                for (i in 0..2) {
                    val a = -0.9f + i * 0.9f
                    drawLine(
                        Color.White.copy(alpha = 0.9f),
                        Offset(cx, cy),
                        Offset(
                            cx + cos(a) * 8.dp.toPx(),
                            cy + sin(a) * 8.dp.toPx()),
                        strokeWidth = 2.6.dp.toPx())
                }
            }
            // Payoff sparkles: 2–3, success only, rationed.
            val sparks = Story457.sparkleCount(scaled)
            if (sparks > 0 && t > scaled.workEndT) {
                val p = ((t - scaled.workEndT) /
                    (1f - scaled.workEndT)).coerceIn(0f, 1f)
                val alpha = sin(p * PI.toFloat())
                    .coerceIn(0f, 1f) * 0.95f
                if (alpha > 0.02f) {
                    val spots = listOf(
                        -14f to -58f, 16f to -64f, 30f to -44f)
                    for (i in 0 until sparks) {
                        val (dx, dy) = spots[i]
                        val sxPx = sl +
                            (scaled.propCx + dx) * density
                        val syPx = groundY +
                            (dy - p * 8f) * density
                        val r = (3.4f + i * 0.7f) * density
                        val c = tint.copy(alpha = alpha)
                        drawLine(c, Offset(sxPx - r, syPx),
                            Offset(sxPx + r, syPx),
                            strokeWidth = 2.2.dp.toPx(),
                            cap = androidx.compose.ui.graphics
                                .StrokeCap.Round)
                        drawLine(c, Offset(sxPx, syPx - r),
                            Offset(sxPx, syPx + r),
                            strokeWidth = 2.2.dp.toPx(),
                            cap = androidx.compose.ui.graphics
                                .StrokeCap.Round)
                    }
                }
            }
        }
        StoryPetRig(
            kind = PetKind.fromName(Prefs.petKind),
            colour = PetColour.fromName(Prefs.petColour),
            pose = pose,
            elapsedMs = elapsedMs,
            modifier = Modifier
                .offset(
                    x = (petCxDp - 34f).dp,
                    y = (groundDp - 68f + pose.yDp).dp)
                .size(68.dp)
        )
        if (label.isNotBlank()) {
            // Label safe-zone: pet travel starts right of
            // this column, so head/sprout never collide.
            val isValue = label.any { it.isDigit() } &&
                label.length <= 7
            Box(
                Modifier.offset(x = sceneLeft.dp)
                    .size(width = labelWDp.dp, height = 88.dp)
                    .padding(start = 4.dp, end = 6.dp),
                contentAlignment = Alignment.CenterStart
            ) {
                Text(
                    label,
                    style = androidx.compose.ui.text.TextStyle(
                        fontSize = if (isValue) 21.sp else 13.sp,
                        lineHeight = if (isValue) 24.sp else 17.sp,
                        fontWeight = if (isValue)
                            FontWeight.Bold else FontWeight.SemiBold,
                        color = Color.White,
                        fontFeatureSettings = "tnum"),
                    maxLines = 3, softWrap = true)
            }
        }
    }
}

/** Restrained per-story accent (tint + sparkles). */
private fun storyTint(spec: StorySpec457, percent: Int): Color =
    when {
        spec.id == "charging" || spec.id == "charge_full" ->
            Color(ChargingColours.pillTintArgb(
                percent.coerceIn(0, 100)))
        spec.id.startsWith("low") -> Color(0xFFFF2D55)
        spec.id.startsWith("wifi") ||
            spec.id.startsWith("bt") ||
            spec.id.startsWith("buds") -> Color(0xFF32ADE6)
        spec.id.startsWith("dnd") -> Color(0xFF5E5CE6)
        spec.id.startsWith("dark") -> Color(0xFF7D7AFF)
        spec.id.startsWith("bright") -> Color(0xFFFFC107)
        spec.id.startsWith("media") -> Color(0xFFFF375F)
        spec.id == "unlock" -> Color(0xFFFFD60A)
        spec.id.startsWith("hotspot") -> Color(0xFF30B0C7)
        spec.id.startsWith("vpn") -> Color(0xFF0A84FF)
        spec.id.startsWith("plane") -> Color(0xFFFF9500)
        spec.id.startsWith("silent") ||
            spec.id == "vibrate" || spec.id == "sound" ->
            Color(0xFF64D2FF)
        else -> Color(0xFF8FA3C4)
    }

private class P(val s: DrawScope, val cx: Float, val groundY: Float) {
    val d = s.density
    fun x(v: Float) = cx + v * d
    fun y(v: Float) = groundY + v * d
    fun rr(c: Color, l: Float, t: Float, w: Float, h: Float,
           r: Float = 5f) = s.drawRoundRect(
        c, Offset(x(l), y(t)), Size(w * d, h * d), CornerRadius(r * d))
    // One thick-shape art system: minimum 3dp stroke, minimum
    // 2.4dp dot — detail that dies at strip size is deleted
    // by construction, never shrunk into hairlines.
    fun rrStroke(c: Color, l: Float, t: Float, w: Float,
                 h: Float, r: Float = 5f, sw: Float = 3f) =
        s.drawRoundRect(c, Offset(x(l), y(t)), Size(w * d, h * d),
            CornerRadius(r * d),
            style = Stroke(maxOf(sw, 3f) * d))
    fun circ(c: Color, cxv: Float, cyv: Float, r: Float) =
        s.drawCircle(
            c, maxOf(r, 2.4f) * d, Offset(x(cxv), y(cyv)))
    fun ring(c: Color, cxv: Float, cyv: Float, r: Float,
             sw: Float = 3f) = s.drawCircle(
        c, r * d, Offset(x(cxv), y(cyv)),
        style = Stroke(maxOf(sw, 3f) * d))
    fun line(c: Color, x1: Float, y1: Float, x2: Float,
             y2: Float, sw: Float = 3.4f) = s.drawLine(
        c, Offset(x(x1), y(y1)), Offset(x(x2), y(y2)),
        strokeWidth = maxOf(sw, 3f) * d,
        cap = androidx.compose.ui.graphics.StrokeCap.Round)
    fun arc(c: Color, cxv: Float, cyv: Float, r: Float,
            start: Float, sweep: Float, sw: Float = 3.2f) =
        s.drawArc(c, start, sweep, false,
            Offset(x(cxv - r), y(cyv - r)),
            Size(2 * r * d, 2 * r * d),
            style = Stroke(
                maxOf(sw, 3f) * d,
                cap = androidx.compose.ui.graphics.StrokeCap.Round))
}

private val Body = Color(0xFF2E3850)
private val Body2 = Color(0xFF42506B)
private val LineC = Color.White.copy(alpha = 0.88f)
private val Dim = Color.White.copy(alpha = 0.52f)
private fun lerpF(a: Float, b: Float, t: Float) = a + (b - a) * t

private fun DrawScope.drawStoryProp(
    spec: StorySpec457, m: Float, t: Float, percent: Int,
    btKind: BtKind?, sceneLeftDp: Float, pawXD: Float,
    groundY: Float
) {
    val cx = (sceneLeftDp + spec.propCx) * density
    val scale = Story457.propScale(spec.prop)
    withTransform({
        scale(scale, scale, Offset(cx, groundY))
    }) {
    val p = P(this, cx, groundY)
    val band = Color(ChargingColours.pillTintArgb(
        percent.coerceIn(0, 100)))
    when (spec.prop) {
        StoryProp456.BOWL_TAP_20, StoryProp456.BOWL_SIPHON_10,
        StoryProp456.BOWL_TANK_5 -> {
            // Droopy battery character-prop (chunky filled):
            // big rounded cell, cap, sleepy face, low fill.
            // Never a monitor on a stand again.
            val fill = when (spec.prop) {
                StoryProp456.BOWL_TAP_20 -> 0.20f
                StoryProp456.BOWL_SIPHON_10 -> 0.10f
                else -> 0.05f
            }
            val droop = sin(m * PI.toFloat()) * 3f
            rotate(droop - 4f, Offset(p.x(0f), p.y(0f))) {
                p.rr(Body2, 24f, -38f, 8f, 18f, 4f) // cap
                p.rr(Body, -26f, -48f, 52f, 48f, 12f)
                p.rrStroke(LineC, -26f, -48f, 52f, 48f, 12f)
                // Low fill at the bottom, band red.
                p.rr(Color(0xFFFF2D55), -21f,
                    -5f - 38f * fill, 42f, 38f * fill + 2f, 6f)
                // Sleepy droopy face.
                p.arc(LineC, -10f, -30f, 5f, 20f, 140f, 3f)
                p.arc(LineC, 10f, -30f, 5f, 20f, 140f, 3f)
                p.arc(Dim, 0f, -14f, 6f, 200f, 140f, 3f)
                if (m > 0.5f) {
                    // One tired drip, rationed.
                    val dy = ((m - 0.5f) * 2f) * 6f
                    p.circ(Color(0xFFFF2D55), 18f, -6f + dy, 2.6f)
                }
            }
            // Little feet so it stands on the rug.
            p.rr(Body2, -18f, -4f, 12f, 5f, 2.5f)
            p.rr(Body2, 8f, -4f, 12f, 5f, 2.5f)
        }
        StoryProp456.PADLOCK_KEY -> {
            p.rr(Color(0xFF3A4A6B), -34f, -8f, 34f, 8f, 2f)
            p.rr(Color(0xFF6B3A4A), -30f, -16f, 30f, 8f, 2f)
            p.arc(Color(0xFFFFC107), lerpF(6f, 14f, m), -34f, 13f,
                180f - m * 55f, 180f, 4f)
            p.rr(Color(0xFFFF9500), -8f, -36f, 32f, 30f, 6f)
            p.circ(Color(0xFF5C3A00), 8f, -24f, 4.5f)
            p.line(Color(0xFF5C3A00), 8f, -24f, 8f, -15f, 4f)
            // Key is carried in the paw, inserted, then turned.
            val kx = if (t <= spec.workEndT)
                pawXD - spec.propCx + 14f
            else -14f
            val turn = ((m - 0.6f) / 0.4f).coerceIn(0f, 1f)
            rotate(turn * 55f, Offset(p.x(kx), p.y(-20f))) {
                p.ring(Color(0xFFFFD60A), kx - 14f, -20f, 7.5f, 4f)
                p.line(Color(0xFFFFD60A), kx - 7f, -20f,
                    minOf(kx + 22f, 8f), -20f, 4.5f)
                p.line(Color(0xFFFFD60A), kx + 12f, -20f, kx + 12f, -12f, 4f)
                p.line(Color(0xFFFFD60A), kx + 18f, -20f, kx + 18f, -11f, 4f)
            }
            if (m >= 1f) {
                p.line(Color.White, 24f, -44f, 30f, -50f, 2f)
                p.line(Color.White, 28f, -34f, 35f, -36f, 2f)
            }
        }
        StoryProp456.CRATE_RAMP -> {
            val ramp = Path().apply {
                moveTo(p.x(-42f), p.y(0f)); lineTo(p.x(18f), p.y(-26f))
                lineTo(p.x(18f), p.y(0f)); close()
            }
            drawPath(ramp, Body2)
            p.line(LineC, -42f, 0f, 18f, -26f, 3.6f)
            p.line(LineC, 14f, -30f, 38f, -30f, 3.6f)
            val cxv = lerpF(-30f, 26f, m)
            val cyv = lerpF(-15f, -45f, m)
            p.rr(Color(0xFF6B4E2E), cxv - 15f, cyv, 30f, 30f, 5f)
            p.rrStroke(Color(0xFFD8C9A3), cxv - 15f, cyv, 30f, 30f, 5f)
            p.line(Color(0xFF9D7BFF), cxv, cyv + 19f, cxv, cyv + 7f, 3.5f)
            p.line(Color(0xFF9D7BFF), cxv - 6f, cyv + 13f, cxv, cyv + 6f, 3.5f)
            p.line(Color(0xFF9D7BFF), cxv + 6f, cyv + 13f, cxv, cyv + 6f, 3.5f)
            if (m >= 1f) {
                p.circ(Color(0xFF9D7BFF), 8f, -50f, 2f)
                p.circ(Color.White, 38f, -48f, 2f)
            }
        }
        StoryProp456.ROUTER_ON, StoryProp456.ROUTER_OFF -> {
            val on = spec.prop == StoryProp456.ROUTER_ON
            val state = if (on) m else 1f - m
            fun antenna(baseX: Float, angDeg: Float) {
                val rad = (angDeg - 90f) * PI.toFloat() / 180f
                p.line(LineC, baseX, -22f,
                    baseX + cos(rad) * 30f, -22f + sin(rad) * 30f, 4f)
                p.circ(Color(0xFF32ADE6),
                    baseX + cos(rad) * 30f, -22f + sin(rad) * 30f, 3.6f)
            }
            antenna(-17f, lerpF(72f, 38f, (state * 2f).coerceIn(0f, 1f)))
            antenna(17f, lerpF(-72f, -38f,
                ((state - 0.4f) * 1.8f).coerceIn(0f, 1f)))
            p.rr(Body, -28f, -24f, 56f, 24f, 8f)
            p.rrStroke(LineC, -28f, -24f, 56f, 24f, 8f)
            p.rr(Body2, -8f, -19f, 16f, 12f, 4f)
            p.circ(if (state > 0.5f) Color(0xFF32ADE6) else Dim,
                0f, lerpF(-8f, -14f, state), 3.8f)
            if (state > 0.45f) {
                val arcs = ((state - 0.45f) / 0.55f * 3f)
                    .toInt().coerceIn(0, 3)
                for (i in 1..arcs) p.arc(
                    Color(0xFF32ADE6).copy(alpha = 1f - i * 0.18f),
                    0f, -34f, 9f + i * 9f, -145f, 110f, 3.4f)
            }
            if (!on && m > 0.4f) {
                p.ring(Dim, -34f, -14f, 8f, 2.5f)
                p.ring(Dim, -34f, -14f, 4.5f, 2f)
                if (m < 0.8f) p.circ(Dim, 0f, -34f, 4f)
            }
        }
        StoryProp456.BUDS_CASE_ON, StoryProp456.BUDS_CASE_OFF -> {
            val on = spec.prop == StoryProp456.BUDS_CASE_ON
            val open = if (on) m else 1f - m
            val slide = if (on) 0f else m * 16f
            p.rr(Body2, -24f + slide, -30f, 48f, 30f, 11f)
            p.rrStroke(LineC, -24f + slide, -30f, 48f, 30f, 11f)
            rotate(-open * 105f, Offset(p.x(-24f + slide), p.y(-30f))) {
                p.rr(Body, -24f + slide, -42f, 48f, 14f, 7f)
            }
            val budY = lerpF(-32f, -50f, open)
            p.circ(Color.White, -11f + slide, budY, 7.5f)
            p.circ(Color.White, 11f + slide, budY, 7.5f)
            p.line(Color.White, -11f + slide, budY, -16f + slide, budY + 11f, 3.6f)
            p.line(Color.White, 11f + slide, budY, 16f + slide, budY + 11f, 3.6f)
            if (percent in 0..100) {
                val lit = (percent / 34).coerceIn(0, 3)
                for (i in 0..2) p.circ(
                    if (i < lit) Color(0xFF34C759) else Dim,
                    -8f + i * 8f + slide, -7f, 2.2f)
            }
            if (!on) p.line(Dim, -34f, -2f, 36f, -2f, 2f)
        }
        StoryProp456.DEVICE_PLUG_ON, StoryProp456.DEVICE_PLUG_OFF -> {
            val on = spec.prop == StoryProp456.DEVICE_PLUG_ON
            val plug = if (on) m else 1f - m
            drawBtDevice(p, btKind, if (on) 0f else m * 14f,
                if (on) 0.55f + 0.45f * m else 1f - 0.35f * m, t)
            val plugX = lerpF(-40f, -24f, plug)
            val path = Path().apply {
                moveTo(p.x(-52f), p.y(-4f))
                quadraticBezierTo(p.x(-44f), p.y(-26f),
                    p.x(plugX), p.y(-18f))
            }
            drawPath(path, LineC, style = Stroke(3.2f * density))
            rotate(plug * 90f, Offset(p.x(plugX), p.y(-18f))) {
                p.rr(Color(0xFF0A84FF), plugX - 4f, -23f, 10f, 10f, 3f)
            }
            if (on && m > 0.6f) p.ring(
                Color(0xFF0A84FF).copy(alpha = 0.7f),
                2f, -24f, 20f + (m - 0.6f) * 22f, 2f)
            if (!on && m > 0.5f) p.ring(Dim, -42f, -12f, 7f, 2.5f)
        }
        StoryProp456.PLANE_TOWERS_ON, StoryProp456.PLANE_FLAG_OFF -> {
            // Paper plane + dotted loop (chunky). Airplane ON:
            // plane loops and signal arcs fade; OFF: plane
            // lands, arcs return. No graveyard crosses.
            val on = spec.prop == StoryProp456.PLANE_TOWERS_ON
            val signal = if (on) 1f - m else m
            // Signal arcs top-right, chunky.
            if (signal > 0.15f) for (i in 1..3) {
                p.arc(
                    Color(0xFFFF9500).copy(
                        alpha = signal * (1f - i * 0.18f)),
                    26f, -34f, 8f + i * 8f, -150f, 120f, 3.6f)
            }
            p.circ(
                if (signal > 0.15f) Color(0xFFFF9500) else Dim,
                26f, -32f, 3.4f)
            // Dotted loop trail.
            for (i in 0..9) {
                val a = i / 10f * 2f * PI.toFloat()
                val lx = -8f + cos(a) * 30f
                val ly = -30f + sin(a) * 17f
                val lit = if (on) (i / 10f) < m else (i / 10f) > m
                p.circ(
                    if (lit) Color.White.copy(alpha = 0.85f)
                    else Dim.copy(alpha = 0.35f),
                    lx, ly, 2.2f)
            }
            // Plane arcs across the loop, nose along travel;
            // never a downward white triangle at payoff.
            val fly = if (on) m else 1f - m
            val px = lerpF(-36f, 28f, fly)
            val py = -26f - sin(fly * PI.toFloat()) * 20f
            drawPaperPlane(p, px, py,
                if (on) -16f + fly * 22f else 164f - fly * 22f)
            // Runway rug line.
            p.line(Dim, -38f, -2f, 38f, -2f, 3f)
        }
        StoryProp456.MAST_LANTERN_ON, StoryProp456.MAST_LANTERN_OFF -> {
            // Hotspot router (chunky filled): wide base, two
            // antennae, radiating rings, guest devices light.
            // Never a signpost/lamp again.
            val on = spec.prop == StoryProp456.MAST_LANTERN_ON
            val ext = if (on) m else 1f - m
            for (side in listOf(-1f, 1f)) {
                val ax = side * 20f
                val tipY = -30f - 18f * ext
                p.line(LineC, ax, -24f, ax + side * 6f, tipY, 4.5f)
                p.circ(
                    if (ext > 0.6f) Color(0xFF30B0C7) else Dim,
                    ax + side * 6f, tipY, 4f)
            }
            p.rr(Body, -30f, -26f, 60f, 26f, 9f)
            p.rrStroke(LineC, -30f, -26f, 60f, 26f, 9f)
            p.circ(
                if (ext > 0.5f) Color(0xFF30B0C7) else Dim,
                0f, -13f, 5f)
            p.rr(Body2, -20f, -18f, 10f, 5f, 2.5f)
            p.rr(Body2, 10f, -18f, 10f, 5f, 2.5f)
            if (ext > 0.45f) {
                val rings = ((ext - 0.45f) / 0.55f * 3f)
                    .toInt().coerceIn(0, 3)
                for (i in 1..rings) p.arc(
                    Color(0xFF30B0C7).copy(alpha = 1f - i * 0.2f),
                    0f, -40f, 10f + i * 9f, -150f, 120f, 3.6f)
            }
            if (on && m > 0.65f) for (i in 0..1) {
                val dx = -38f + i * 76f
                p.rr(Body2, dx - 7f, -15f, 14f, 15f, 4f)
                p.circ(Color(0xFF30B0C7), dx, -7f, 3f)
            }
        }
        StoryProp456.SHIELD_ZIP_ON, StoryProp456.SHIELD_FOLD_OFF -> {
            val on = spec.prop == StoryProp456.SHIELD_ZIP_ON
            // Shield silhouette never melts away: zip raises
            // it from part-raised, unzip lowers it part-way.
            val cover = if (on) 0.38f + 0.62f * m
            else 1f - 0.55f * m
            p.rr(Body2, -9f, -34f, 18f, 34f, 5f)
            p.circ(Dim, 0f, -26f, 3f)
            val shield = Path().apply {
                moveTo(p.x(-26f), p.y(-6f - 30f * cover))
                quadraticBezierTo(p.x(0f), p.y(-58f * cover - 6f),
                    p.x(26f), p.y(-6f - 30f * cover))
                quadraticBezierTo(p.x(20f), p.y(-2f), p.x(0f), p.y(2f))
                quadraticBezierTo(p.x(-20f), p.y(-2f),
                    p.x(-26f), p.y(-6f - 30f * cover))
                close()
            }
            drawPath(shield,
                Color(0xFF0A84FF).copy(alpha = 0.28f + 0.4f * cover))
            drawPath(shield, Color(0xFF0A84FF),
                style = Stroke(3.2f * density))
            val zipY = lerpF(-44f, -8f, cover)
            p.line(Color.White, 0f, -44f * cover, 0f, zipY, 2.5f)
            p.circ(Color.White, 0f, zipY, 3f)
            if (on) for (i in 0..2) {
                val ex = -34f + i * 34f
                val ey = -46f + sin(t * 9f + i) * 3f
                p.ring(Dim, ex, ey, 5f, 2f)
                p.circ(Dim, ex, ey, 2f)
            } else if (m > 0.6f) p.circ(Color(0xFFFFCC00), 30f, -42f, 7f)
        }
        StoryProp456.MOON_BLANKET_BELL,
        StoryProp456.BELL_MALLET_WAKE -> {
            // Bell under a crescent blanket dome (chunky):
            // indigo dome with stars + crescent, bell peeking
            // at the base; wake = dome lifts, mallet rings.
            val dndOn = spec.prop == StoryProp456.MOON_BLANKET_BELL
            val cover = if (dndOn) m else 1f - m
            drawBell(p, 10f, Color(0xFFFFC107))
            if (cover > 0.04f) {
                val domeH = 12f + 38f * cover
                val dome = Path().apply {
                    moveTo(p.x(-24f), p.y(-2f))
                    quadraticBezierTo(
                        p.x(-24f), p.y(-2f - domeH),
                        p.x(10f), p.y(-2f - domeH))
                    quadraticBezierTo(
                        p.x(44f), p.y(-2f - domeH),
                        p.x(44f), p.y(-2f))
                    close()
                }
                drawPath(dome, Color(0xFF5E5CE6))
                // Crescent + stars on the dome.
                p.arc(Color(0xFFFFD60A), 2f, -16f - 18f * cover,
                    9f, 55f, 250f, 5f)
                p.circ(Color.White.copy(alpha = 0.85f),
                    24f, -14f - 16f * cover, 2.4f)
                p.circ(Color.White.copy(alpha = 0.6f),
                    -8f, -10f - 10f * cover, 2f)
                p.line(Color(0xFF8B89FF), -24f, -4f, 44f, -4f, 4f)
            }
            if (dndOn && m > 0.7f) {
                // One sleepy z, rationed.
                p.line(Dim, 38f, -46f, 45f, -46f, 2.6f)
                p.line(Dim, 45f, -46f, 38f, -39f, 2.6f)
                p.line(Dim, 38f, -39f, 45f, -39f, 2.6f)
            }
            if (!dndOn && m > 0.45f) {
                val swing = sin(((m - 0.45f) / 0.55f) * PI.toFloat())
                p.line(Color(0xFF8A5A2B), 36f, -14f,
                    36f - swing * 14f, -32f, 4f)
                p.circ(Body2, 36f - swing * 14f, -34f, 6.5f)
                for (i in 1..2) p.arc(
                    Color(0xFFFFC107).copy(alpha = 0.8f - i * 0.25f),
                    10f, -26f, 18f + i * 9f, -60f, 120f, 3f)
            }
        }
        StoryProp456.SUN_METER, StoryProp456.SUN_PIN -> {
            val auto = spec.prop == StoryProp456.SUN_METER
            val sunY = if (auto) -36f + sin(t * 5f) * 3f
            else lerpF(-46f, -30f, m)
            val bright = if (auto)
                0.55f + 0.45f * (0.5f + 0.5f * sin(t * 5f)) else 1f
            p.circ(Color(0xFFFFCC00).copy(alpha = bright), 14f, sunY, 11f)
            for (i in 0..7) {
                val a = i * PI.toFloat() / 4f
                p.line(Color(0xFFFFCC00).copy(alpha = bright),
                    14f + cos(a) * 14f, sunY + sin(a) * 14f,
                    14f + cos(a) * 18f, sunY + sin(a) * 18f, 2.5f)
            }
            if (auto) {
                val cloudX = lerpF(-30f, 26f, t)
                p.circ(Dim, cloudX, -46f, 8f)
                p.circ(Dim, cloudX + 9f, -43f, 6f)
                p.arc(LineC, -22f, -8f, 13f, 180f, 180f, 2.5f)
                val na = (180f + bright * 160f) * PI.toFloat() / 180f
                p.line(Color(0xFFFFCC00), -22f, -8f,
                    -22f + cos(na) * 11f, -8f + sin(na) * 11f, 2.5f)
                p.circ(LineC, -22f, -8f, 2.5f)
            } else if (m > 0.7f) {
                p.circ(Color(0xFFFF2D55), 14f, sunY, 4f)
                p.line(Color.White, 14f, sunY, 14f, sunY + 10f, 2.5f)
            }
        }
        StoryProp456.CURTAIN_NIGHT, StoryProp456.CURTAIN_DAY -> {
            // Moon+stars window panel (chunky, rounded):
            // paw grips the panel edge and pulls it across.
            // Night covers, day opens to the sun. Never
            // prison bars / sharp rectangle again.
            val night = spec.prop == StoryProp456.CURTAIN_NIGHT
            val sceneRightLocal =
                StoryGeometry457.SCENE_W_DP * spec.xScale -
                    spec.propCx
            val edgeLocal = pawXD + 4f - spec.propCx
            val panelW = (sceneRightLocal - edgeLocal)
                .coerceAtLeast(10f)
            p.rr(Color(0xFF232E52), edgeLocal, -66f,
                panelW, 62f, 14f)
            p.rrStroke(Color(0xFF7D7AFF), edgeLocal, -66f,
                panelW, 62f, 14f, 3f)
            // Soft folds, restrained.
            var fx = edgeLocal + 16f
            while (fx < sceneRightLocal - 10f) {
                p.line(Color.White.copy(alpha = 0.07f),
                    fx, -58f, fx, -12f, 5f)
                fx += 20f
            }
            if (night) {
                if (panelW > 44f) {
                    p.arc(Color(0xFFFFD60A),
                        edgeLocal + panelW - 24f, -44f, 11f,
                        55f, 250f, 5.5f)
                    p.circ(Color.White, edgeLocal + 20f, -52f, 2.6f)
                    p.circ(Color.White.copy(alpha = 0.7f),
                        edgeLocal + 34f, -30f, 2.2f)
                    p.circ(Color.White.copy(alpha = 0.5f),
                        edgeLocal + 16f, -22f, 2f)
                }
            } else if (m > 0.3f) {
                // Sun revealed left of the opening panel,
                // right of the label safe-zone.
                val sunX = StoryGeometry457.LABEL_W_DP *
                    spec.xScale + 22f - spec.propCx
                p.circ(Color(0xFFFFCC00), sunX, -48f, 12f)
                for (i in 0..7) {
                    val a = i * PI.toFloat() / 4f
                    p.line(Color(0xFFFFCC00),
                        sunX + cos(a) * 16f, -48f + sin(a) * 16f,
                        sunX + cos(a) * 21f, -48f + sin(a) * 21f,
                        3.6f)
                }
            }
            // Grip edge the paw holds.
            p.line(Color(0xFF7D7AFF), edgeLocal + 2f, -60f,
                edgeLocal + 2f, -10f, 5f)
        }
        StoryProp456.PHONE_GYRO, StoryProp456.PHONE_BRAKE -> {
            val gyro = spec.prop == StoryProp456.PHONE_GYRO
            val rot = if (gyro) sin(m * PI.toFloat()) * 90f
            else lerpF(24f, 0f, m)
            rotate(rot, Offset(p.x(6f), p.y(-24f))) {
                p.rr(Body2, -6f, -46f, 24f, 44f, 6f)
                p.rrStroke(LineC, -6f, -46f, 24f, 44f, 6f)
                p.circ(Dim, 6f, -38f, 3f)
                p.line(Dim, -1f, -8f, 13f, -8f, 2.5f)
            }
            if (gyro) {
                p.ring(Color(0xFF34C759).copy(alpha = 0.55f),
                    6f, -24f, 30f, 2f)
                p.arc(Color(0xFF34C759), 6f, -24f, 30f,
                    -90f + m * 300f, 70f, 3f)
            } else {
                val wx = lerpF(-34f, -12f, m)
                val wedge = Path().apply {
                    moveTo(p.x(wx), p.y(0f))
                    lineTo(p.x(wx + 18f), p.y(0f))
                    lineTo(p.x(wx + 18f), p.y(-12f)); close()
                }
                drawPath(wedge, Color(0xFFFF9500))
                if (m >= 1f) p.line(Color.White, 24f, -44f, 30f, -50f, 2f)
            }
        }
        StoryProp456.BELL_SCARF, StoryProp456.BELL_BUZZ,
        StoryProp456.BELL_RINGING -> {
            val buzz = if (spec.prop == StoryProp456.BELL_BUZZ)
                sin(t * 55f) * 1.5f * m else 0f
            val silent = spec.prop == StoryProp456.BELL_SCARF
            // Silent: muted slate bell + bold red slash.
            // Never a loud yellow bell with no slash again.
            drawBell(
                p, 6f + buzz,
                if (silent) Color(0xFF7C8DA6)
                else Color(0xFFFFC107))
            when (spec.prop) {
                StoryProp456.BELL_SCARF -> {
                    if (m > 0.25f) {
                        val slash = ((m - 0.25f) / 0.5f)
                            .coerceIn(0f, 1f)
                        p.line(
                            Color(0xFFFF2D55),
                            -12f, -46f,
                            -12f + 38f * slash,
                            -46f + 42f * slash, 6f)
                    }
                }
                StoryProp456.BELL_BUZZ -> {
                    if (m > 0.3f) for (i in 0..2) {
                        p.line(Dim, -22f, -36f + i * 11f,
                            -13f, -36f + i * 11f, 3f)
                        p.line(Dim, 25f, -36f + i * 11f,
                            34f, -36f + i * 11f, 3f)
                    }
                }
                else -> {
                    if (m < 0.5f) p.arc(Color(0xFF2FB9F0), 6f, -18f,
                        19f, 20f, 140f * (1f - m * 2f), 6f)
                    if (m > 0.4f) {
                        val swing = sin(((m - 0.4f) / 0.6f) * PI.toFloat())
                        p.line(Color(0xFF8A5A2B), 34f, -12f,
                            34f - swing * 16f, -32f, 4f)
                        p.circ(Body2, 34f - swing * 16f, -34f, 6.5f)
                        for (i in 1..3) p.arc(
                            Color(0xFF2FB9F0).copy(alpha = 0.85f - i * 0.2f),
                            6f, -26f, 17f + i * 8f, -65f, 130f, 3f)
                    }
                }
            }
        }
        StoryProp456.USB_PORT_ON, StoryProp456.USB_PORT_OFF -> {
            val on = spec.prop == StoryProp456.USB_PORT_ON
            val inserted = if (on) m else 1f - m
            p.rr(Body2, 12f, -34f, 26f, 34f, 6f)
            p.rr(Color.Black, 16f, -26f, 18f, 12f, 3f)
            p.rrStroke(Dim, 16f, -26f, 18f, 12f, 3f)
            val plugX = lerpF(-34f, 2f, inserted) +
                if (!on && m in 0.2f..0.7f)
                    -sin(m * PI.toFloat()) * 8f else 0f
            val flip = if (on && m <= 0.85f)
                sin(m * PI.toFloat()) * 180f else 0f
            rotate(flip, Offset(p.x(plugX), p.y(-20f))) {
                p.rr(Color(0xFF34C759), plugX - 16f, -27f, 18f, 14f, 4f)
                p.rr(LineC, plugX + 2f, -25f, 12f, 10f, 2f)
                p.circ(Color.Black, plugX + 6f, -20f, 1.8f)
                p.circ(Color.Black, plugX + 10f, -20f, 1.8f)
            }
            val cable = Path().apply {
                moveTo(p.x(plugX - 16f), p.y(-20f))
                quadraticBezierTo(p.x(-48f), p.y(-6f),
                    p.x(-54f), p.y(-2f))
            }
            drawPath(cable, LineC, style = Stroke(3.2f * density))
            if (inserted > 0.8f) for (i in 0..3) {
                val f = ((t * 1.6f + i * 0.25f) % 1f)
                p.circ(Color(0xFF34C759), lerpF(-50f, 20f, f),
                    -8f - sin(f * PI.toFloat()) * 12f, 2.2f)
            }
            if (!on && m < 0.4f) p.circ(Color(0xFFFF9500), 25f, -40f, 4f)
        }
        StoryProp456.PHONE_CHARGE, StoryProp456.PHONE_FULL -> {
            // Adapter at scene left, pet hauls the cable in,
            // pushes the plug into the phone port in steps;
            // full = pulls the plug back out and coils it.
            // Band colour + percent label stay exact-old.
            val full = spec.prop == StoryProp456.PHONE_FULL
            val adapterX = StoryGeometry457.LABEL_W_DP *
                spec.xScale + 14f - spec.propCx
            p.rr(Body2, adapterX - 10f, -30f, 20f, 30f, 6f)
            p.line(Color(0xFFFFC107), adapterX, -22f,
                adapterX, -11f, 4f)
            p.rr(Body, -2f, -52f, 30f, 52f, 8f)
            val fillF = if (full) 1f
            else (percent.coerceIn(0, 100) / 100f) * m
            if (fillF > 0.02f) p.rr(band.copy(alpha = 0.6f), 1f,
                -3f - 46f * fillF, 24f, 46f * fillF, 5f)
            p.rrStroke(LineC, -2f, -52f, 30f, 52f, 8f)
            val pawLocalX = pawXD - spec.propCx
            val plugTipX = if (full)
                lerpF(-4f, pawLocalX + 10f, m)
            else lerpF(pawLocalX + 10f, -4f, m)
            val cable = Path().apply {
                moveTo(p.x(adapterX + 10f), p.y(-8f))
                quadraticBezierTo(
                    p.x((adapterX + pawLocalX) / 2f), p.y(4f),
                    p.x(pawLocalX), p.y(-16f))
            }
            drawPath(cable, LineC,
                style = Stroke(3.6f * density,
                    cap = androidx.compose.ui.graphics
                        .StrokeCap.Round))
            p.line(LineC, pawLocalX, -16f, plugTipX, -10f, 5f)
            p.rr(Color(0xFFFFC107), plugTipX - 4f, -15f,
                9f, 10f, 3f)
            if ((!full && m > 0.05f) || (full && m < 0.5f)) {
                val bolt = Path().apply {
                    moveTo(p.x(16f), p.y(-44f))
                    lineTo(p.x(7f), p.y(-26f))
                    lineTo(p.x(12f), p.y(-26f))
                    lineTo(p.x(10f), p.y(-12f))
                    lineTo(p.x(19f), p.y(-30f))
                    lineTo(p.x(14f), p.y(-30f)); close()
                }
                drawPath(bolt, Color(0xFFFFC107))
            }
            if (full && m > 0.5f) {
                p.ring(band, 13f, -28f, 11f, 3.4f)
                p.line(Color.White, 8f, -28f, 12f, -24f, 3.4f)
                p.line(Color.White, 12f, -24f, 19f, -33f, 3.4f)
                p.ring(Dim, pawLocalX - 2f, -12f, 8f, 3f)
            }
        }
        StoryProp456.TURNTABLE_ON, StoryProp456.TURNTABLE_OFF -> {
            val playing = spec.prop == StoryProp456.TURNTABLE_ON
            val spin = if (playing) m * 540f else (1f - m) * 180f
            p.rr(Body2, -30f, -12f, 60f, 12f, 5f)
            val discX = if (playing) lerpF(-16f, 0f, m) else 0f
            p.circ(Color(0xFF15181F), discX, -26f, 20f)
            p.ring(Dim, discX, -26f, 20f, 2f)
            p.ring(Dim, discX, -26f, 13f, 1.5f)
            val rad = spin * PI.toFloat() / 180f
            p.circ(Color(0xFFFF2D55),
                discX + cos(rad) * 16f, -26f + sin(rad) * 16f, 2.5f)
            p.circ(Color(0xFFFF2D55), discX, -26f, 5f)
            val needleY = if (playing) lerpF(-48f, -34f, m)
            else lerpF(-34f, -48f, m)
            p.line(LineC, 28f, -44f, 12f, needleY, 3f)
            p.circ(Body2, 28f, -44f, 5f)
            if (playing && m > 0.6f) for (i in 0..2) {
                val nx = -24f + i * 18f
                val ny = -48f - ((t * 2f + i * 0.33f) % 1f) * 8f
                p.circ(Color.White, nx, ny, 3f)
                p.line(Color.White, nx + 3f, ny, nx + 3f, ny - 9f, 2f)
            }
        }
        StoryProp456.MAP_PIN, StoryProp456.MAP_SPIN_PROP,
        StoryProp456.MAP_FLAG -> {
            val unroll = m.coerceAtLeast(0.25f)
            p.rr(Color(0xFFE8DCC0), -38f, -46f, 76f * unroll, 42f, 4f)
            val route = Path().apply {
                moveTo(p.x(-30f), p.y(-10f))
                lineTo(p.x(-12f), p.y(-22f)); lineTo(p.x(2f), p.y(-14f))
                lineTo(p.x(18f), p.y(-30f)); lineTo(p.x(28f), p.y(-38f))
            }
            drawPath(route, Color(0xFF0A84FF),
                style = Stroke(3f * density))
            p.circ(Color(0xFF34C759), -30f, -10f, 4f)
            if (spec.prop == StoryProp456.MAP_SPIN_PROP) {
                rotate(sin(m * PI.toFloat()) * 160f,
                    Offset(p.x(0f), p.y(-25f))) {
                    p.line(Color(0xFFFF2D55), 0f, -25f, 0f, -44f, 3f)
                    p.circ(Color(0xFFFF2D55), 0f, -44f, 6f)
                }
                if (m > 0.7f) for (i in 0..2) {
                    val a = t * 8f + i * 2.1f
                    p.circ(Color(0xFFFFCC00),
                        cos(a) * 30f, -48f + sin(a) * 4f, 2f)
                }
            } else {
                val pinY = lerpF(-58f, -38f, m)
                p.line(Color(0xFFFF2D55), 28f, pinY + 10f, 28f, -38f, 3f)
                p.circ(Color(0xFFFF2D55), 28f, pinY, 7f)
                p.circ(Color.White, 28f, pinY, 3f)
            }
            if (spec.prop == StoryProp456.MAP_FLAG && m > 0.5f) {
                val f = (m - 0.5f) * 2f
                p.line(LineC, 12f, -4f, 12f, -4f - 34f * f, 3f)
                val flag = Path().apply {
                    moveTo(p.x(12f), p.y(-38f * f - 4f))
                    lineTo(p.x(34f), p.y(-32f * f - 4f))
                    lineTo(p.x(12f), p.y(-26f * f - 4f)); close()
                }
                drawPath(flag, Color(0xFF34C759))
            }
        }
        StoryProp456.CLOCK_KEY -> {
            p.circ(Body2, 4f, -28f, 24f)
            p.ring(LineC, 4f, -28f, 24f, 3f)
            val ha = (-90f + m * 300f) * PI.toFloat() / 180f
            val ma = (-90f + m * 720f) * PI.toFloat() / 180f
            p.line(Color.White, 4f, -28f,
                4f + cos(ha) * 13f, -28f + sin(ha) * 13f, 3.5f)
            p.line(Color(0xFFFF9500), 4f, -28f,
                4f + cos(ma) * 18f, -28f + sin(ma) * 18f, 2.5f)
            val ka = m * 720f * PI.toFloat() / 180f
            p.line(Color(0xFFFFC107), -22f, -28f,
                -22f + cos(ka) * 9f, -28f + sin(ka) * 9f, 3.5f)
            p.ring(Color(0xFFFFC107),
                -22f + cos(ka) * 11f, -28f + sin(ka) * 11f, 5f, 3f)
            p.arc(Color(0xFFFFC107), 4f, -52f, 9f, 180f, 180f, 4f)
        }
        StoryProp456.STOPWATCH_TRACK -> {
            p.ring(Color(0xFFB3541E), -4f, -24f, 25f, 5.5f)
            p.ring(Dim, -4f, -24f, 18f, 3f)
            p.circ(Body2, 18f, -38f, 15f)
            p.ring(LineC, 18f, -38f, 15f, 2.5f)
            val ha = (-90f + m * 360f) * PI.toFloat() / 180f
            p.line(Color(0xFFFF9500), 18f, -38f,
                18f + cos(ha) * 11f, -38f + sin(ha) * 11f, 3f)
            p.rr(Color(0xFFFF2D55), 12f,
                -58f + sin(m * PI.toFloat()) * 4f, 12f, 7f, 3f)
        }
        StoryProp456.DESK_TOMATO, StoryProp456.CUP_TOMATO -> {
            val focus = spec.prop == StoryProp456.DESK_TOMATO
            p.line(LineC, -32f, -16f, 32f, -16f, 5f)
            p.line(LineC, -25f, -16f, -25f, 0f, 4.5f)
            p.line(LineC, 25f, -16f, 25f, 0f, 4.5f)
            if (focus) {
                val book = Path().apply {
                    moveTo(p.x(-22f), p.y(-16f))
                    quadraticBezierTo(p.x(-8f), p.y(-24f - 6f * m),
                        p.x(4f), p.y(-16f))
                    quadraticBezierTo(p.x(14f), p.y(-24f - 6f * m),
                        p.x(24f), p.y(-16f)); close()
                }
                drawPath(book, Color.White.copy(alpha = 0.92f))
                p.line(Dim, -16f, -20f, -2f, -20f, 1.8f)
                p.line(Dim, 8f, -20f, 20f, -20f, 1.8f)
            } else {
                p.rr(Color.White, -8f, -30f, 18f, 14f, 4f)
                p.arc(LineC, 13f, -23f, 6f, -80f, 160f, 2.5f)
                if (m > 0.4f) for (i in 0..1) {
                    p.arc(Dim, -2f + i * 8f,
                        -38f - sin(t * 6f + i) * 2f, 4f, 0f, 180f, 2f)
                }
            }
            p.circ(Color(0xFFFF3B30), 30f, -24f, 9f)
            p.line(Color(0xFF34C759), 30f, -33f, 30f, -38f, 3f)
            p.line(Color(0xFF34C759), 24f, -34f, 36f, -34f, 3f)
            if (focus) {
                val a = (-90f + m * 270f) * PI.toFloat() / 180f
                p.line(Color.White, 30f, -24f,
                    30f + cos(a) * 6f, -24f + sin(a) * 6f, 2.5f)
            }
        }
        StoryProp456.HAMMOCK_CLOCK -> {
            p.circ(Body2, 26f, -36f, 17f)
            p.ring(LineC, 26f, -36f, 17f, 2.5f)
            p.line(Color.White, 26f, -36f, 26f, -48f, 3f)
            p.line(Color(0xFFFF9500), 26f, -36f, 36f, -30f, 2.5f)
            val ham = Path().apply {
                moveTo(p.x(-36f), p.y(-34f))
                quadraticBezierTo(p.x(-4f),
                    p.y(-34f + (10f + 8f * m) * 2f), p.x(24f), p.y(-40f))
            }
            drawPath(ham, Color(0xFF30B0C7),
                style = Stroke(5f * density))
            p.line(Dim, -36f, -34f, -36f, -48f, 2.5f)
            if (m > 0.7f) {
                p.line(Dim, 2f, -44f, 8f, -44f, 2f)
                p.line(Dim, 8f, -44f, 2f, -38f, 2f)
                p.line(Dim, 2f, -38f, 8f, -38f, 2f)
            }
        }
        StoryProp456.CALENDAR_PROP -> {
            p.rr(Color.White.copy(alpha = 0.94f), -24f, -50f, 48f, 48f, 5f)
            p.rr(Color(0xFFFF2D55), -24f, -50f, 48f, 12f, 5f)
            val torn = (m * 3f).toInt()
            for (i in 0 until 3 - torn) {
                p.line(Dim, -16f, -30f + i * 9f, 16f, -30f + i * 9f, 2f)
            }
            if (m in 0.05f..0.9f) {
                rotate(-30f * m, Offset(p.x(-30f), p.y(-40f))) {
                    p.rr(Color.White.copy(alpha = 0.7f),
                        -44f, -52f, 20f, 24f, 3f)
                }
            }
            if (m > 0.6f) p.ring(Color(0xFFFF2D55), 8f, -14f, 8f, 3f)
            p.circ(Color(0xFF1C1C1E), 8f, -14f, 2.5f)
        }
        StoryProp456.CLAPPER_REC, StoryProp456.PAUSE_SIGN_PROP -> {
            if (spec.prop == StoryProp456.CLAPPER_REC) {
                p.rr(Body2, -24f, -36f, 44f, 32f, 4f)
                rotate(lerpF(-38f, 0f, m),
                    Offset(p.x(-24f), p.y(-36f))) {
                    p.rr(Color.White, -24f, -46f, 44f, 10f, 3f)
                    for (i in 0..3) p.line(Color.Black,
                        -16f + i * 11f, -46f, -20f + i * 11f, -36f, 3f)
                }
                p.line(LineC, -16f, -24f, 12f, -24f, 2.5f)
                p.line(Dim, -16f, -15f, 4f, -15f, 2.5f)
                if (m > 0.55f) {
                    val pulse = 0.7f + 0.3f * sin(t * 10f)
                    p.circ(Color(0xFFFF2D40).copy(alpha = pulse),
                        32f, -40f, 7f)
                    p.ring(Color(0xFFFF2D40).copy(alpha = 0.4f),
                        32f, -40f, 11f, 2f)
                } else p.circ(Dim, 32f, -40f, 7f)
            } else {
                p.line(LineC, 0f, 0f, 0f, -26f, 3.5f)
                p.rr(Color(0xFFFFCC00), -22f, -54f, 44f, 30f, 6f)
                p.rr(Color.Black, -11f, -48f, 8f, 18f, 3f)
                p.rr(Color.Black, 3f, -48f, 8f, 18f, 3f)
            }
        }
        StoryProp456.MIC_WAVE_ON, StoryProp456.MIC_WAVE_OFF -> {
            val recording = spec.prop == StoryProp456.MIC_WAVE_ON
            val level = if (recording) m else 1f - m
            val micY = lerpF(-18f, -38f, level)
            rotate(lerpF(24f, -8f, level),
                Offset(p.x(-14f), p.y(-6f))) {
                p.rr(Body2, -23f, micY - 15f, 18f, 30f, 9f)
                p.rrStroke(LineC, -23f, micY - 15f, 18f, 30f, 9f)
                p.line(LineC, -14f, micY + 15f, -14f, -4f, 4f)
            }
            p.arc(LineC, -14f, micY + 2f, 13f, 20f, 140f, 2.5f)
            for (i in 0..6) {
                val bx = 6f + i * 6f
                val bh = (3f + 15f * level *
                    abs(sin(t * 9f + i * 1.3f))).coerceAtLeast(2f)
                p.line(if (level > 0.2f) Color(0xFFFF9500) else Dim,
                    bx, -24f - bh / 2f, bx, -24f + bh / 2f, 3.5f)
            }
        }
        StoryProp456.TRUCK_BOXES, StoryProp456.BOX_TAPE,
        StoryProp456.BOX_SPILL -> {
            when (spec.prop) {
                StoryProp456.TRUCK_BOXES -> {
                    p.rr(Body2, -12f, -50f, 50f, 42f, 6f)
                    p.rrStroke(LineC, -12f, -50f, 50f, 42f, 6f)
                    p.rr(Body2, 38f, -36f, 16f, 28f, 5f)
                    p.circ(Body2, 0f, -5f, 7.5f)
                    p.circ(Body2, 42f, -5f, 7.5f)
                    p.circ(LineC, 0f, -5f, 3f)
                    p.circ(LineC, 42f, -5f, 3f)
                    val fillF = if (percent in 0..100)
                        percent / 100f else m
                    for (i in 0 until (fillF * 6f).toInt()) {
                        val bx = -2f + (i % 3) * 14f
                        val by = -22f - (i / 3) * 15f
                        p.rr(Color(0xFF4A3826), bx, by, 13f, 13f, 2f)
                        p.line(Color(0xFF37A8FE), bx + 6.5f, by,
                            bx + 6.5f, by + 13f, 2f)
                    }
                    p.rr(Color(0xFF4A3826), -42f, -14f, 14f, 14f, 2f)
                    p.rr(Color(0xFF5A4630), -36f, -27f, 13f, 13f, 2f)
                }
                StoryProp456.BOX_TAPE -> {
                    p.rr(Color(0xFF4A3826), -24f, -38f, 48f, 38f, 5f)
                    val tape = (m * 1.6f).coerceIn(0f, 1f)
                    p.line(Color(0xFFD8C9A3), -24f, -38f,
                        lerpF(-24f, 24f, tape), -38f, 7f)
                    p.line(Color(0xFFD8C9A3), 0f, -38f, 0f,
                        lerpF(-38f, 0f, tape), 5f)
                    if (m > 0.65f) {
                        p.ring(Color(0xFF00C677), 12f, -16f, 10f, 3f)
                        p.line(Color(0xFF00C677), 7f, -16f, 11f, -12f, 3f)
                        p.line(Color(0xFF00C677), 11f, -12f, 18f, -21f, 3f)
                    }
                }
                else -> {
                    rotate(m * 38f, Offset(p.x(8f), p.y(-6f))) {
                        p.rr(Color(0xFF4A3826), -14f, -34f, 40f, 32f, 5f)
                        p.line(Dim, 6f, -34f, 6f, -2f, 2.5f)
                    }
                    if (m > 0.4f) for (i in 0..3) {
                        rotate(-20f + i * 14f,
                            Offset(p.x(-24f + i * 12f), p.y(-4f))) {
                            p.rr(Color.White.copy(alpha = 0.9f),
                                -30f + i * 12f, -12f, 12f, 9f, 2f)
                        }
                    }
                }
            }
        }
        StoryProp456.DUSTBIN_SWEEP -> {
            p.rr(Body2, 8f, -38f, 30f, 38f, 5f)
            p.line(Dim, 16f, -30f, 16f, -8f, 2.5f)
            p.line(Dim, 23f, -30f, 23f, -8f, 2.5f)
            p.line(Dim, 30f, -30f, 30f, -8f, 2.5f)
            rotate(-sin(m * PI.toFloat()) * 55f,
                Offset(p.x(8f), p.y(-38f))) {
                p.rr(LineC, 5f, -43f, 36f, 6f, 3f)
            }
            val sweepX = sin(t * 13f) * 8f
            p.line(Color(0xFF8A5A2B), -18f + sweepX, -34f,
                -8f + sweepX, -8f, 3.5f)
            for (i in 0..3) p.line(Color(0xFFFFC107),
                -8f + sweepX, -8f, -14f + sweepX + i * 4f, 0f, 2.5f)
            val crumbX = lerpF(-26f, 4f, m)
            for (i in 0..2) p.circ(Dim,
                crumbX + i * 7f, -3f - (i % 2) * 3f, 2.2f)
        }
        StoryProp456.SCORE_FLAG -> {
            p.rr(Body2, -6f, -50f, 46f, 34f, 6f)
            p.rrStroke(LineC, -6f, -50f, 46f, 34f, 6f)
            val flip = sin(m * PI.toFloat())
            p.rr(Color.White.copy(alpha = 0.9f), 2f,
                -44f + flip * 3f, 13f, 16f - flip * 6f, 3f)
            p.rr(Color.White.copy(alpha = 0.9f), 20f,
                -44f + (1f - flip) * 3f, 13f, 10f + flip * 6f, 3f)
            p.line(Dim, 2f, -22f, 33f, -22f, 2.5f)
            p.line(LineC, -24f, 0f, -24f, -46f, 3f)
            val wave = sin(t * 11f) * 4f
            val flag = Path().apply {
                moveTo(p.x(-24f), p.y(-46f))
                quadraticBezierTo(p.x(-10f), p.y(-48f + wave),
                    p.x(2f), p.y(-42f + wave))
                quadraticBezierTo(p.x(-10f), p.y(-36f + wave),
                    p.x(-24f), p.y(-34f)); close()
            }
            drawPath(flag, Color(0xFF38B5FF))
        }
        StoryProp456.PARCEL_PACK, StoryProp456.PARCEL_HAND -> {
            val hand = spec.prop == StoryProp456.PARCEL_HAND
            val px = if (hand) lerpF(-6f, 8f, m) else 0f
            p.rr(Color(0xFF4A3826), px - 24f, -36f, 48f, 36f, 5f)
            if (!hand) {
                val flap = (m * 2f).coerceIn(0f, 1f)
                rotate(-flap * 80f, Offset(p.x(-24f), p.y(-36f))) {
                    p.rr(Color(0xFF5A4630), -24f, -44f, 24f, 9f, 3f)
                }
                rotate(flap * 80f, Offset(p.x(24f), p.y(-36f))) {
                    p.rr(Color(0xFF5A4630), 0f, -44f, 24f, 9f, 3f)
                }
                if (m > 0.5f) p.line(Color(0xFFD8C9A3),
                    -24f, -36f, 24f, -36f, 6f)
                if (m > 0.75f) {
                    p.rr(Color.White, -12f, -24f, 24f, 13f, 2f)
                    p.line(Dim, -8f, -19f, 8f, -19f, 2f)
                    p.line(Dim, -8f, -15f, 4f, -15f, 2f)
                }
            } else {
                p.line(Color(0xFFD8C9A3), px - 24f, -36f,
                    px + 24f, -36f, 6f)
                if (m > 0.7f) {
                    p.ring(Color(0xFF00C677), px + 12f, -14f, 9f, 3f)
                    p.line(Color(0xFF00C677), px + 7f, -14f,
                        px + 11f, -10f, 3f)
                    p.line(Color(0xFF00C677), px + 11f, -10f,
                        px + 18f, -19f, 3f)
                }
            }
        }
        StoryProp456.POT_STIR -> {
            val pot = Path().apply {
                moveTo(p.x(-26f), p.y(-32f))
                quadraticBezierTo(p.x(-24f), p.y(0f), p.x(0f), p.y(0f))
                quadraticBezierTo(p.x(24f), p.y(0f), p.x(26f), p.y(-32f))
                close()
            }
            drawPath(pot, Body2)
            p.rr(Color(0xFFFF9500), -26f, -36f, 52f, 8f, 4f)
            val a = t * 16f
            p.line(Color(0xFF8A5A2B),
                cos(a) * 12f, -44f + sin(a) * 4f, cos(a) * 6f, -30f, 3.5f)
            p.circ(Body2, cos(a) * 13f, -46f + sin(a) * 4f, 5f)
            if (m > 0.3f) for (i in 0..2) {
                p.arc(Dim, -14f + i * 14f,
                    -46f - sin(t * 6f + i * 2f) * 3f, 5f, 0f, 180f, 2.2f)
            }
        }
        StoryProp456.SCOOTER_LOAD, StoryProp456.SCOOTER_RIDE_PROP -> {
            val ride = spec.prop == StoryProp456.SCOOTER_RIDE_PROP
            val sx = if (ride) lerpF(-30f, 16f, m) else 4f
            if (ride) for (i in 0..4) {
                val dx = -50f + ((i * 24f - t * 90f) % 110f)
                p.line(Dim, dx, -1f, dx + 12f, -1f, 2.5f)
            }
            p.circ(Body2, sx - 16f, -7f, 7f)
            p.circ(Body2, sx + 20f, -7f, 7f)
            p.ring(Dim, sx - 16f, -7f, 7f, 2f)
            p.ring(Dim, sx + 20f, -7f, 7f, 2f)
            val body = Path().apply {
                moveTo(p.x(sx - 18f), p.y(-10f))
                quadraticBezierTo(p.x(sx), p.y(-24f),
                    p.x(sx + 14f), p.y(-14f))
                lineTo(p.x(sx + 20f), p.y(-7f))
                lineTo(p.x(sx - 8f), p.y(-7f)); close()
            }
            drawPath(body, Color(0xFF00B8A9))
            p.line(LineC, sx + 16f, -14f, sx + 22f, -34f, 3.5f)
            p.line(LineC, sx + 16f, -34f, sx + 28f, -34f, 3.5f)
            p.rr(Body2, sx - 16f, -30f, 22f, 7f, 3f)
            val parcelY = if (ride) -52f else lerpF(-16f, -52f, m)
            val parcelX = if (ride) sx - 14f
            else lerpF(-38f, sx - 14f, m)
            p.rr(Color(0xFF4A3826), parcelX, parcelY, 24f, 22f, 4f)
            p.line(Color(0xFFD8C9A3), parcelX, parcelY + 11f,
                parcelX + 24f, parcelY + 11f, 3f)
            if (!ride && m > 0.7f) p.line(Color(0xFFFF2D55),
                parcelX + 12f, parcelY, parcelX + 12f, -24f, 3f)
            if (ride) p.circ(Color(0xFFFFCC00), sx + 24f, -28f, 4f)
        }
        StoryProp456.BARBELL -> {
            val lift = abs(sin(t * 9f)) * 10f * m
            p.line(LineC, -34f, -22f - lift, 34f, -22f - lift, 4f)
            for (side in listOf(-1f, 1f)) {
                p.rr(Color(0xFFCBFF00), side * 26f - 5f,
                    -38f - lift, 10f, 32f, 4f)
                p.rr(Body2, side * 35f - 4f, -33f - lift, 8f, 22f, 3f)
            }
            p.line(Dim, -8f, -6f - lift * 0.6f,
                8f, -6f - lift * 0.6f, 3f)
            p.circ(Body2, -10f, -6f - lift * 0.6f, 5f)
            p.circ(Body2, 10f, -6f - lift * 0.6f, 5f)
        }
    }
    }
}

private fun DrawScope.drawBell(p: P, cxv: Float, colour: Color) {
    val bell = Path().apply {
        moveTo(p.x(cxv - 15f), p.y(-8f))
        quadraticBezierTo(p.x(cxv - 13f), p.y(-34f),
            p.x(cxv), p.y(-38f))
        quadraticBezierTo(p.x(cxv + 13f), p.y(-34f),
            p.x(cxv + 15f), p.y(-8f)); close()
    }
    drawPath(bell, colour)
    p.circ(colour, cxv, -40f, 4f)
    p.circ(Body2, cxv, -4f, 5f)
    p.line(colour, cxv - 17f, -8f, cxv + 17f, -8f, 4f)
}

private fun DrawScope.drawPaperPlane(
    p: P, cxv: Float, cyv: Float, rot: Float
) {
    rotate(rot, Offset(p.x(cxv), p.y(cyv))) {
        val plane = Path().apply {
            moveTo(p.x(cxv + 20f), p.y(cyv))
            lineTo(p.x(cxv - 16f), p.y(cyv - 11f))
            lineTo(p.x(cxv - 8f), p.y(cyv))
            lineTo(p.x(cxv - 16f), p.y(cyv + 11f)); close()
        }
        drawPath(plane, Color.White)
        p.line(Dim, cxv + 20f, cyv, cxv - 8f, cyv, 2f)
    }
}

private fun DrawScope.drawBtDevice(
    p: P, kind: BtKind?, exitX: Float, alpha: Float, t: Float
) {
    val c = Color.White.copy(alpha = alpha)
    val body = Body2.copy(alpha = alpha)
    val blue = Color(0xFF0A84FF).copy(alpha = alpha)
    when (kind) {
        BtKind.BUDS -> {
            p.rr(body, -6f + exitX, -28f, 36f, 28f, 9f)
            p.circ(c, 6f + exitX, -34f, 6f)
            p.circ(c, 20f + exitX, -34f, 6f)
        }
        BtKind.HEADPHONES -> {
            p.arc(body, 12f + exitX, -26f, 20f, 180f, 180f, 6f)
            p.rr(body, -10f + exitX, -30f, 11f, 22f, 5f)
            p.rr(body, 23f + exitX, -30f, 11f, 22f, 5f)
            p.circ(blue, -4f + exitX, -19f, 3f)
            p.circ(blue, 28f + exitX, -19f, 3f)
        }
        BtKind.SPEAKER -> {
            p.rr(body, -4f + exitX, -44f, 32f, 44f, 8f)
            val bounce = abs(sin(t * 12f)) * 3f
            p.ring(blue, 12f + exitX, -18f - bounce, 9f, 3f)
            p.circ(blue, 12f + exitX, -18f - bounce, 4f)
            p.circ(c, 12f + exitX, -36f, 4f)
        }
        BtKind.WATCH -> {
            p.rr(body, 2f + exitX, -52f, 20f, 52f, 8f)
            p.rr(Color.Black.copy(alpha = alpha),
                5f + exitX, -40f, 14f, 24f, 5f)
            p.line(c, 12f + exitX, -28f, 12f + exitX, -36f, 2.5f)
            p.line(blue, 12f + exitX, -28f, 17f + exitX, -24f, 2.5f)
        }
        BtKind.KEYBOARD -> {
            p.rr(body, -16f + exitX, -26f, 52f, 24f, 6f)
            for (r in 0..2) for (i in 0..5) {
                val pop = if ((i + r) % 3 == (t * 6f).toInt() % 3)
                    2f else 0f
                p.rr(c, -11f + i * 8f + exitX,
                    -22f + r * 7f - pop, 6f, 5f, 1.5f)
            }
        }
        BtKind.MOUSE -> {
            val mouse = Path().apply {
                moveTo(p.x(-2f + exitX), p.y(-2f))
                quadraticBezierTo(p.x(-4f + exitX), p.y(-36f),
                    p.x(12f + exitX), p.y(-38f))
                quadraticBezierTo(p.x(28f + exitX), p.y(-36f),
                    p.x(26f + exitX), p.y(-2f)); close()
            }
            drawPath(mouse, body)
            p.line(Dim, 12f + exitX, -38f, 12f + exitX, -24f, 2.5f)
            p.rr(blue, 9f + exitX, -34f + sin(t * 14f) * 2f, 6f, 9f, 3f)
        }
        BtKind.GAMEPAD -> {
            p.rr(body, -18f + exitX, -32f, 56f, 28f, 13f)
            p.line(c, -6f + exitX, -20f, 6f + exitX, -20f, 4f)
            p.line(c, 0f + exitX, -26f, 0f + exitX, -14f, 4f)
            p.circ(Color(0xFFFF2D55).copy(alpha = alpha),
                24f + exitX, -24f, 4f)
            p.circ(Color(0xFF34C759).copy(alpha = alpha),
                30f + exitX, -16f, 4f)
            p.circ(blue, 18f + exitX, -16f, 4f)
        }
        BtKind.CAR -> {
            val car = Path().apply {
                moveTo(p.x(-20f + exitX), p.y(-8f))
                lineTo(p.x(-14f + exitX), p.y(-24f))
                lineTo(p.x(2f + exitX), p.y(-34f))
                lineTo(p.x(22f + exitX), p.y(-34f))
                lineTo(p.x(34f + exitX), p.y(-22f))
                lineTo(p.x(36f + exitX), p.y(-8f)); close()
            }
            drawPath(car, Color(0xFF0A84FF).copy(alpha = alpha))
            p.rr(Color.White.copy(alpha = 0.75f * alpha),
                4f + exitX, -31f, 16f, 9f, 3f)
            p.circ(Body, -8f + exitX, -6f, 7f)
            p.circ(Body, 26f + exitX, -6f, 7f)
            p.circ(Color(0xFFFFCC00).copy(alpha = alpha),
                34f + exitX, -16f, 3.5f)
        }
        else -> {
            p.rr(body, -2f + exitX, -44f, 26f, 44f, 7f)
            p.ring(blue, 11f + exitX, -24f, 8f, 2.5f)
            p.circ(blue, 11f + exitX, -24f, 3f)
        }
    }
}

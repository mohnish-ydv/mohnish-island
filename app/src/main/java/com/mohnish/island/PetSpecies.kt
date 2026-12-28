package com.mohnish.island

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.lerp
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * v4.2.54 cute species (PET-CUTE-SPEC-v454): Piku Mint Mochi
 * Sprout, Nori Baby Axolotl, Lulu Pudding Chick. Squat wide
 * blob, face ~70% of body, huge low eyes, big cheeks, nub
 * limbs, one signature each (sprout / gills / beak+tuft) —
 * silhouette-readable at 28dp, total width <= 0.98s.
 *
 * Safe-box contract: every extent stays inside the canvas; the
 * caller additionally clips + insets (PetCanvas), so nothing
 * ever draws outside the pill/card. One prop max.
 */

private val Cream = Color(0xFFFFF3E0)
private val Ink = Color(0xFF26202B)
private val Cheek = Color(0xFFFF9E9E)
private val PropWood = Color(0xFFB08968)
private val PropPaper = Color(0xFFFFE8A3)
private val PropMetal = Color(0xFFADB5BD)

private class Pose(
    val bob: Float,        // fraction of s, +down
    val tiltDeg: Float,
    val armDeg: Float,     // worker arm/flipper/wing/tentacle angle
    val squash: Float,
    val glow: Float        // 0..1 (charging/full/music)
)

private fun poseFor(
    work: PetWork?, mood: PetMood, expression: PetExpression,
    frameMs: Long, squashIn: Float
): Pose {
    val t = frameMs / 1000f
    val breath = sin(t * 2f * PI.toFloat() / 3.2f) * 0.012f
    var bob = breath
    var tilt = sin(t * 2f * PI.toFloat() / 4.8f) * 1.2f
    var arm = 8f + sin(t * 2f * PI.toFloat() / 2.4f) * 5f
    var glow = 0f
    when (work) {
        PetWork.CHARGE_CRANK -> {
            // Crank turning: arm circles, body rocks per turn.
            val turn = t * 2f * PI.toFloat() / 1.4f
            arm = sin(turn) * 42f
            bob += abs(sin(turn)) * 0.018f
            tilt += sin(turn) * 2.5f
            glow = 0.55f + 0.45f * sin(turn)
        }
        PetWork.THROW_FILES, PetWork.CARRY_BOX -> {
            val flick = (t % 1.6f) / 1.6f
            arm = -10f - sin(flick * PI.toFloat()) * 48f
            bob += abs(sin(flick * PI.toFloat())) * -0.015f
        }
        PetWork.SWEEP_DUSTBIN -> {
            arm = sin(t * 2f * PI.toFloat() / 1.1f) * 30f
            tilt += sin(t * 2f * PI.toFloat() / 1.1f) * 3f
        }
        PetWork.WIND_CLOCK, PetWork.TEAR_CALENDAR -> {
            arm = -24f + sin(t * 2f * PI.toFloat() / 1.8f) * 14f
            tilt += sin(t * 2f * PI.toFloat() / 3.6f) * 2f
        }
        PetWork.MUSIC_DANCE -> {
            val beat = (frameMs % 500L) / 500f
            bob -= abs(sin(beat * PI.toFloat())) * 0.045f
            tilt = sin(t * 2f * PI.toFloat()) * 6f
            arm = -34f + sin(t * 2f * PI.toFloat()) * 18f
            glow = 0.4f
        }
        PetWork.SCOOTER_PARCEL -> {
            bob += sin(t * 2f * PI.toFloat() / 0.9f) * 0.012f
            tilt += 2f
            arm = -18f
        }
        PetWork.TORCH_HOLD -> { arm = -30f; glow = 0.7f }
        PetWork.STAMP_DOC -> {
            val stamp = (t % 1.4f) / 1.4f
            arm = -8f - abs(sin(stamp * PI.toFloat())) * 36f
            bob += abs(sin(stamp * PI.toFloat())) * 0.014f
        }
        PetWork.GREET, PetWork.WAVE_BYE, PetWork.WAKE_STRETCH -> {
            arm = -52f + sin(t * 2f * PI.toFloat() / 0.8f) * 16f
            bob -= abs(sin(t * PI.toFloat() / 0.8f)) * 0.02f
        }
        PetWork.WEAR_DEVICE -> {
            bob -= abs(sin(t * PI.toFloat() / 0.9f)) * 0.035f
            arm = -28f
            glow = 0.35f
        }
        PetWork.DROOP_BOWL -> { bob += 0.03f; tilt += 3f; arm = 20f }
        PetWork.COPILOT_MAP -> { arm = -20f; tilt += 2f }
        PetWork.CAMERA_STILL -> { arm = -16f } // still: dot pulses, pet doesn't
        // v4.2.54 choreography poses (grouped by gesture).
        PetWork.HEADPHONE_BOB, PetWork.BELL_RING,
        PetWork.FLAG_WAVE, PetWork.PEEK_WAVE -> {
            bob -= abs(sin(t * PI.toFloat() / 0.6f)) * 0.035f
            arm = -40f + sin(t * 2f * PI.toFloat() / 0.7f) * 16f
        }
        PetWork.SIT_SWING, PetWork.MIC_DOWN -> {
            bob += 0.02f
            arm = 14f + sin(t * 2f * PI.toFloat() / 1.6f) * 8f
        }
        PetWork.SLEEP_PEEK, PetWork.HAMMOCK_NAP,
        PetWork.MOON_SIGN, PetWork.BLANKET_NIGHT -> {
            bob += 0.025f; tilt += 2f; arm = 18f
        }
        PetWork.PLUG_CABLE, PetWork.PLUG_USB,
        PetWork.COIL_CABLE, PetWork.SWITCH_FLICK,
        PetWork.MIC_TAP, PetWork.STOPWATCH_CLICK,
        PetWork.STAMP_THUMP, PetWork.CLAPPER_THUMP -> {
            val tap = (t % 0.9f) / 0.9f
            arm = -14f - abs(sin(tap * PI.toFloat())) * 30f
            bob += abs(sin(tap * PI.toFloat())) * 0.012f
        }
        PetWork.UNPLUG_STRETCH, PetWork.CHECK_HOP,
        PetWork.BOX_CHECK, PetWork.CARTWHEEL -> {
            val hop = (t % 0.9f) / 0.9f
            bob -= abs(sin(hop * PI.toFloat())) * 0.05f
            if (work == PetWork.CARTWHEEL) {
                tilt = sin(hop * 2f * PI.toFloat()) * 24f
            }
            arm = -46f
            glow = 0.6f
        }
        PetWork.TAPE_BOX, PetWork.PACK_PARCEL,
        PetWork.LOAD_SCOOTER, PetWork.LIFT_BOX,
        PetWork.CARRY_BIN, PetWork.CARRY_ARROW,
        PetWork.HAND_PARCEL -> {
            arm = -22f
            bob += sin(t * 2f * PI.toFloat() / 0.8f) * 0.014f
            tilt += 2f
        }
        PetWork.TRIP_SPILL, PetWork.SPIN_SIGN,
        PetWork.DIZZY_PEEK -> {
            tilt = sin(t * 2f * PI.toFloat() / 0.7f) * 7f
            arm = -30f
            bob += 0.015f
        }
        PetWork.TOSS_BOX, PetWork.PAPER_PLANE,
        PetWork.PLANE_CATCH, PetWork.CATCH_ARCS -> {
            val flick = (t % 1.4f) / 1.4f
            arm = -12f - sin(flick * PI.toFloat()) * 44f
            bob -= abs(sin(flick * PI.toFloat())) * 0.02f
        }
        PetWork.POINT_TURN, PetWork.FLAG_PLANT,
        PetWork.FLAG_CHEER -> {
            arm = -38f
            bob -= abs(sin(t * PI.toFloat() / 0.7f)) * 0.03f
        }
        PetWork.STIR_POT, PetWork.STIR_SPOON -> {
            arm = -18f + sin(t * 2f * PI.toFloat() / 0.8f) * 20f
            tilt += sin(t * 2f * PI.toFloat() / 0.8f) * 2f
        }
        PetWork.BOW_PARCEL -> {
            tilt += 10f + sin(t * 2f * PI.toFloat() / 1.6f) * 4f
            arm = -10f
        }
        PetWork.HELMET_PEEK, PetWork.SHIELD_HOOD,
        PetWork.HOOD_DOWN, PetWork.SHADES -> {
            arm = -34f
            bob -= abs(sin(t * PI.toFloat() / 0.9f)) * 0.025f
        }
        PetWork.HOURGLASS_FLIP, PetWork.CIRCLE_DATE,
        PetWork.BOOK_READ, PetWork.STUDY_BOOK -> {
            arm = -20f + sin(t * 2f * PI.toFloat() / 2f) * 10f
            tilt += 2f
        }
        PetWork.LAP_RUN -> {
            bob -= abs(sin(t * PI.toFloat() / 0.45f)) * 0.04f
            tilt += 5f
            arm = sin(t * 2f * PI.toFloat() / 0.45f) * 30f
        }
        PetWork.STRETCH_SIP -> {
            arm = -48f
            tilt += sin(t * 2f * PI.toFloat() / 1.8f) * 4f
        }
        PetWork.CLAPPER, PetWork.PAUSE_SIGN -> {
            arm = -24f
        }
        PetWork.MIC_HOLD -> {
            arm = -28f
            tilt += sin(t * 2f * PI.toFloat() / 1.2f) * 3f
        }
        PetWork.SLIDER_PUSH, PetWork.SUN_PULL -> {
            arm = -26f
            tilt += sin(t * 2f * PI.toFloat() / 1.4f) * 3f
            bob += abs(sin(t * 2f * PI.toFloat() / 1.4f)) * 0.012f
        }
        PetWork.COVER_EARS, PetWork.SHUSH -> {
            arm = -44f; tilt += 2f
        }
        PetWork.SPEAKER_HOLD, PetWork.SUN_HOLD,
        PetWork.ANTENNA_HOLD, PetWork.ANTENNA_FOLD,
        PetWork.HOLD_STEADY, PetWork.DEVICE_PLAY -> {
            arm = -24f
            bob -= abs(sin(t * PI.toFloat() / 0.8f)) * 0.02f
        }
        PetWork.SPOT_LIFTER -> {
            arm = -36f + sin(t * 2f * PI.toFloat() / 1f) * 12f
            bob -= abs(sin(t * PI.toFloat() / 0.5f)) * 0.02f
        }
        PetWork.DUMBBELL_CURL -> {
            arm = -16f - abs(sin(t * 2f * PI.toFloat() / 1.1f)) * 34f
        }
        PetWork.SWEAT_PEEK, PetWork.UMBRELLA_SHRUG -> {
            bob += 0.02f; tilt += 3f; arm = 16f
        }
        PetWork.SUN_SIGN, PetWork.LAMP_UP -> {
            arm = -42f
            bob -= abs(sin(t * PI.toFloat() / 0.7f)) * 0.035f
            glow = 0.5f
        }
        PetWork.BUZZ -> {
            tilt = sin(t * 2f * PI.toFloat() / 0.18f) * 3f
            arm = -20f
        }
        null -> Unit
    }
    when (mood) {
        PetMood.FULL, PetMood.HAPPY -> {
            val hop = (frameMs % 900L) / 900f
            bob -= abs(sin(hop * PI.toFloat())) * 0.04f
            if (work == null) arm = -38f +
                sin(t * 2f * PI.toFloat() / 0.9f) * 14f
            glow = maxOf(glow, 0.6f)
        }
        PetMood.CHARGING -> glow = maxOf(glow, 0.5f)
        PetMood.LOW_BATTERY -> { bob += 0.028f; arm = 20f }
        PetMood.SLEEPING -> { bob += 0.018f; arm = 16f }
        PetMood.MUSIC -> if (work == null) {
            val beat = (frameMs % 500L) / 500f
            bob -= abs(sin(beat * PI.toFloat())) * 0.04f
            tilt = sin(t * 2f * PI.toFloat()) * 6f
            arm = -34f + sin(t * 2f * PI.toFloat()) * 16f
        }
        PetMood.IDLE -> Unit
    }
    if (expression == PetExpression.WAKE) arm = -52f
    return Pose(bob, tilt, arm, squashIn.coerceIn(-0.2f, 0.3f), glow)
}

private fun lidFor(mood: PetMood, expression: PetExpression, frameMs: Long): Float =
    maxOf(
        PetLogic.blinkClosure(frameMs),
        when {
            mood == PetMood.SLEEPING -> 1f
            mood == PetMood.LOW_BATTERY -> 0.55f
            expression == PetExpression.HAPPY_EYES -> 0.92f
            mood == PetMood.HAPPY || mood == PetMood.FULL -> 0.12f
            else -> 0f
        }
    )

private fun tint(base: Color, colour: PetColour): Color =
    if (colour == PetColour.ORIGINAL) base
    else lerp(base, Color(colour.bodyArgb), 0.45f)

internal fun DrawScope.drawSpeciesPet(
    kind: PetKind, mood: PetMood, growth: GrowthStage,
    frameMs: Long, colour: PetColour, expression: PetExpression,
    gazeX: Float, squashIn: Float, work: PetWork?,
    progress: Float, detail: Int, reducedMotion: Boolean,
    btKind: BtKind? = null
) {
    val s = size.minDimension
    val pose = poseFor(work, mood, expression, frameMs, squashIn)
    val lid = lidFor(mood, expression, frameMs)
    val cx = size.width / 2f - if (work != null) s * 0.055f else 0f
    val groundY = size.height * 0.92f + pose.bob * s
    rotate(pose.tiltDeg, pivot = Offset(cx, groundY)) {
        when (kind) {
            PetKind.PIKU -> drawPiku(
                s, cx, groundY, mood, growth, frameMs, colour,
                expression, gazeX, pose, lid, detail)
            PetKind.NORI -> drawNori(
                s, cx, groundY, mood, growth, frameMs, colour,
                expression, gazeX, pose, lid, detail)
            PetKind.LULU -> drawLulu(
                s, cx, groundY, mood, growth, frameMs, colour,
                expression, gazeX, pose, lid, detail)
        }
    }
    if (work != null) {
        drawWorkProp(work, s, size.width / 2f, groundY, frameMs, progress, pose, btKind)
    }
    if (!reducedMotion) {
        with(drawContext.canvas) {
            save()
            clipRect(0f, 0f, size.width, size.height)
            when (mood) {
                PetMood.CHARGING, PetMood.FULL ->
                    drawSparkles(cx, size.height / 2f, s, frameMs)
                PetMood.HAPPY ->
                    drawFloatingHearts(cx, size.height / 2f, s, frameMs)
                PetMood.SLEEPING ->
                    drawZzz(cx, size.height / 2f, s, frameMs)
                PetMood.MUSIC ->
                    drawMusicNote(cx, size.height / 2f, s, frameMs)
                else -> Unit
            }
            if (mood == PetMood.FULL ||
                expression == PetExpression.HEART
            ) drawFloatingHearts(cx, size.height / 2f, s, frameMs)
            restore()
        }
    }
}

// ------------------------------------------------------------------
// v4.2.54 cute species (PET-CUTE-SPEC-v454): squat wide blob,
// face ~70% of body, huge low wide-set eyes, big pink cheeks,
// nub limbs, 2-3 flat pastel colours + cream belly, one
// signature each. Total width incl. signature <= 0.98s so
// nothing clips in the 136x41 pill or any card.
// Piku Mint Mochi Sprout · Nori Baby Axolotl · Lulu Pudding Chick
// ------------------------------------------------------------------

private class BlobGeo(
    val cx: Float, val bottom: Float, val w: Float, val h: Float
) {
    val top: Float get() = bottom - h
    val eyeY: Float get() = top + h * 0.55f
}

private fun blobGeo(
    s: Float, cx: Float, groundY: Float, frameMs: Long,
    pose: Pose, mood: PetMood
): BlobGeo {
    // Breathe: volume-preserving squash (cute = squashy).
    val breathe = sin(frameMs / 1000f * 2.4f) * 0.022f
    val droop = if (mood == PetMood.LOW_BATTERY ||
        mood == PetMood.SLEEPING
    ) 0.05f else 0f
    val squash = pose.squash + breathe + droop
    val w = s * 0.86f * (1f + squash * 0.6f)
    val h = s * 0.74f * (1f - squash * 0.7f)
    return BlobGeo(cx, groundY - s * 0.035f, w, h)
}

private fun DrawScope.drawBlobBody(
    g: BlobGeo, body: Color, belly: Color, detail: Int
) {
    // Superellipse-ish blob: two cubic beziers, zero sharp corners.
    val path = Path().apply {
        moveTo(g.cx - g.w / 2f, g.bottom - g.h * 0.42f)
        cubicTo(
            g.cx - g.w / 2f, g.top + g.h * 0.10f,
            g.cx - g.w * 0.30f, g.top,
            g.cx, g.top
        )
        cubicTo(
            g.cx + g.w * 0.30f, g.top,
            g.cx + g.w / 2f, g.top + g.h * 0.10f,
            g.cx + g.w / 2f, g.bottom - g.h * 0.42f
        )
        cubicTo(
            g.cx + g.w / 2f, g.bottom - g.h * 0.08f,
            g.cx + g.w * 0.32f, g.bottom,
            g.cx, g.bottom
        )
        cubicTo(
            g.cx - g.w * 0.32f, g.bottom,
            g.cx - g.w / 2f, g.bottom - g.h * 0.08f,
            g.cx - g.w / 2f, g.bottom - g.h * 0.42f
        )
        close()
    }
    drawPath(path, body)
    if (detail > 0) drawOval(
        Color.White.copy(alpha = 0.35f),
        topLeft = Offset(g.cx - g.w * 0.26f, g.top + g.h * 0.06f),
        size = Size(g.w * 0.52f, g.h * 0.20f)
    )
    // Cream belly (kept at pill size: carries face contrast).
    drawOval(
        belly,
        topLeft = Offset(g.cx - g.w * 0.24f, g.bottom - g.h * 0.29f),
        size = Size(g.w * 0.48f, g.h * 0.27f)
    )
}

private fun DrawScope.drawBlobFace(
    s: Float, g: BlobGeo, body: Color, mood: PetMood,
    expression: PetExpression, gazeX: Float, lid: Float,
    detail: Int, beak: Boolean
) {
    // Big pink cheeks.
    for (side in -1..1 step 2) {
        drawOval(
            Cheek.copy(alpha = 0.75f),
            topLeft = Offset(
                g.cx + side * s * 0.315f - s * 0.075f,
                g.eyeY + s * 0.055f
            ),
            size = Size(s * 0.15f, s * 0.085f)
        )
    }
    // Huge low wide-set glossy eyes (double highlight in helper).
    val glance = gazeX.coerceIn(-1f, 1f) * s * 0.015f
    for (side in -1..1 step 2) {
        val wink = expression == PetExpression.WINK && side > 0
        drawGlossyEye(
            center = Offset(
                g.cx + side * s * 0.175f + glance, g.eyeY
            ),
            w = s * 0.125f, h = s * 0.165f,
            lid = if (wink) 1f else lid, body = body,
            expression = expression, detail = detail
        )
    }
    val mouthY = g.eyeY + s * 0.105f
    when {
        beak -> {
            val beakPath = Path().apply {
                moveTo(g.cx - s * 0.055f, mouthY - s * 0.02f)
                lineTo(g.cx + s * 0.055f, mouthY - s * 0.02f)
                lineTo(g.cx, mouthY + s * 0.055f)
                close()
            }
            drawPath(beakPath, Color(0xFFFF963C))
            drawCircle(
                Color(0xFFFF963C), s * 0.02f,
                Offset(g.cx - s * 0.055f, mouthY - s * 0.02f)
            )
            drawCircle(
                Color(0xFFFF963C), s * 0.02f,
                Offset(g.cx + s * 0.055f, mouthY - s * 0.02f)
            )
            if (mood == PetMood.HAPPY || mood == PetMood.FULL) {
                drawOval(
                    Color(0xFFC85A28),
                    topLeft = Offset(
                        g.cx - s * 0.028f, mouthY + s * 0.018f
                    ),
                    size = Size(s * 0.056f, s * 0.04f)
                )
            }
        }
        mood == PetMood.HAPPY || mood == PetMood.FULL ||
            expression == PetExpression.HAPPY_EYES -> {
            // Open happy mouth + tongue.
            drawOval(
                Ink,
                topLeft = Offset(
                    g.cx - s * 0.036f, mouthY - s * 0.024f
                ),
                size = Size(s * 0.072f, s * 0.068f)
            )
            drawOval(
                Color(0xFFFF8FAB),
                topLeft = Offset(
                    g.cx - s * 0.03f, mouthY + s * 0.012f
                ),
                size = Size(s * 0.06f, s * 0.04f)
            )
        }
        mood == PetMood.SLEEPING -> drawCircle(
            Ink, s * 0.022f, Offset(g.cx, mouthY),
            style = Stroke(width = s * 0.014f)
        )
        else -> for (side in -1..1 step 2) {
            // Tiny omega mouth.
            drawArc(
                Ink, 10f, 160f, false,
                topLeft = Offset(
                    g.cx + side * s * 0.026f - s * 0.026f, mouthY
                ),
                size = Size(s * 0.052f, s * 0.045f),
                style = Stroke(
                    width = s * 0.015f, cap = StrokeCap.Round
                )
            )
        }
    }
}

private fun DrawScope.drawNubArm(
    s: Float, g: BlobGeo, side: Int, colour: Color,
    angleDeg: Float, wing: Boolean = false
) {
    val shoulder = Offset(
        g.cx + side * g.w * 0.46f, g.top + g.h * 0.68f
    )
    rotate(side * angleDeg, pivot = shoulder) {
        drawOval(
            colour,
            topLeft = Offset(
                shoulder.x - s * 0.055f,
                shoulder.y - s * 0.02f
            ),
            size = Size(
                s * if (wing) 0.13f else 0.11f,
                s * if (wing) 0.24f else 0.17f
            )
        )
    }
}

private fun DrawScope.drawFeet(
    s: Float, g: BlobGeo, colour: Color, frameMs: Long,
    patter: Boolean
) {
    for (side in -1..1 step 2) {
        val step = if (patter) {
            sin(frameMs / 1000f * 7f) * s * 0.018f * side
        } else 0f
        drawOval(
            colour,
            topLeft = Offset(
                g.cx + side * s * 0.19f - s * 0.085f,
                g.bottom - s * 0.045f + step
            ),
            size = Size(s * 0.17f, s * 0.065f)
        )
    }
}

private fun DrawScope.drawShadow(s: Float, cx: Float, groundY: Float, detail: Int) {
    if (detail > 0) drawOval(
        Color.Black.copy(alpha = 0.30f),
        topLeft = Offset(cx - s * 0.36f, groundY - s * 0.035f),
        size = Size(s * 0.72f, s * 0.07f)
    )
}

// Piku — Mint Mochi Sprout (refined original)
private fun DrawScope.drawPiku(
    s: Float, cx: Float, groundY: Float, mood: PetMood,
    growth: GrowthStage, frameMs: Long, colour: PetColour,
    expression: PetExpression, gazeX: Float, pose: Pose,
    lid: Float, detail: Int
) {
    val body = tint(Color(0xFFC4F0D6), colour)
    val belly = Color(0xFFFFFCF0)
    val leaf = Color(0xFF58D68D)
    val g = blobGeo(s, cx, groundY, frameMs, pose, mood)
    drawShadow(s, cx, groundY, detail)
    drawFeet(s, g, belly, frameMs, mood == PetMood.HAPPY)
    drawNubArm(s, g, -1, body, -pose.armDeg * 0.35f)
    drawBlobBody(g, body, belly, detail)
    // Sprout: stem + 2 fat leaves, sway lags body ~140ms.
    val sway = sin((frameMs - 140L) / 1000f * 2.4f) * 7f
    val base = Offset(cx, g.top + s * 0.015f)
    rotate(sway, pivot = base) {
        drawLine(
            leaf, base, Offset(base.x, base.y - s * 0.09f),
            strokeWidth = s * 0.028f, cap = StrokeCap.Round
        )
        when (growth) {
            GrowthStage.SPROUT -> for (side in -1..1 step 2) {
                rotate(
                    side * 38f,
                    pivot = Offset(base.x, base.y - s * 0.09f)
                ) {
                    drawOval(
                        leaf,
                        topLeft = Offset(
                            base.x + if (side > 0) 0f else -s * 0.14f,
                            base.y - s * 0.14f
                        ),
                        size = Size(s * 0.14f, s * 0.075f)
                    )
                }
            }
            GrowthStage.BUD -> drawOval(
                Color(0xFFFF8FAB),
                topLeft = Offset(
                    base.x - s * 0.045f, base.y - s * 0.20f
                ),
                size = Size(s * 0.09f, s * 0.115f)
            )
            GrowthStage.FLOWER -> {
                for (i in 0 until 5) {
                    val a = (i * 72f - 90f) * PI.toFloat() / 180f
                    drawCircle(
                        Color(0xFFFFB3C7), s * 0.04f, Offset(
                            base.x + cos(a) * s * 0.052f,
                            base.y - s * 0.15f +
                                sin(a) * s * 0.052f
                        )
                    )
                }
                drawCircle(
                    Color(0xFFFFD93D), s * 0.032f,
                    Offset(base.x, base.y - s * 0.15f)
                )
            }
        }
    }
    if (detail > 0) drawHeart(
        Offset(cx, g.top + g.h * 0.20f), s * 0.028f,
        Color(0xFFFF8FAB)
    )
    drawBlobFace(
        s, g, body, mood, expression, gazeX, lid, detail,
        beak = false
    )
    drawNubArm(s, g, 1, body, pose.armDeg)
}

// Nori — Baby Axolotl (short fat gill lobes, never spidery)
private fun DrawScope.drawNori(
    s: Float, cx: Float, groundY: Float, mood: PetMood,
    growth: GrowthStage, frameMs: Long, colour: PetColour,
    expression: PetExpression, gazeX: Float, pose: Pose,
    lid: Float, detail: Int
) {
    val body = tint(Color(0xFFFFCDDC), colour)
    val belly = Color(0xFFFFFCF0)
    val gill = Color(0xFFFF8FAB)
    val g = blobGeo(s, cx, groundY, frameMs, pose, mood)
    drawShadow(s, cx, groundY, detail)
    drawFeet(s, g, belly, frameMs, mood == PetMood.HAPPY)
    // 3 short fat gill lobes per side (len <= 0.19s, w 0.145s),
    // wiggle phase-offset, lagging the body.
    for (side in -1..1 step 2) {
        for (i in 0..2) {
            val wiggle = sin(
                (frameMs - 140L) / 1000f * 3f + i * 0.9f +
                    if (side > 0) 0.4f else 0f
            ) * 6f
            val root = Offset(
                cx + side * g.w * 0.40f,
                g.top + g.h * (0.30f + i * 0.17f)
            )
            rotate(
                side * (-28f + i * 26f) + wiggle, pivot = root
            ) {
                drawOval(
                    gill,
                    topLeft = Offset(
                        root.x + if (side > 0) -s * 0.02f
                        else -s * 0.17f,
                        root.y - s * 0.072f
                    ),
                    size = Size(s * 0.19f, s * 0.145f)
                )
            }
        }
    }
    drawNubArm(s, g, -1, body, -pose.armDeg * 0.35f)
    drawBlobBody(g, body, belly, detail)
    if (growth == GrowthStage.FLOWER) {
        // Tiny bow at FLOWER stage.
        for (side in -1..1 step 2) {
            drawOval(
                Color(0xFFFF5C8A),
                topLeft = Offset(
                    cx + s * 0.20f +
                        if (side > 0) 0f else -s * 0.09f,
                    g.top + s * 0.01f
                ),
                size = Size(s * 0.09f, s * 0.055f)
            )
        }
        drawCircle(
            Color(0xFFFF8FAB), s * 0.026f,
            Offset(cx + s * 0.20f, g.top + s * 0.038f)
        )
    }
    drawBlobFace(
        s, g, body, mood, expression, gazeX, lid, detail,
        beak = false
    )
    drawNubArm(s, g, 1, body, pose.armDeg)
}

// Lulu — Pudding Chick (butter-yellow egg, beak, tuft, wings)
private fun DrawScope.drawLulu(
    s: Float, cx: Float, groundY: Float, mood: PetMood,
    growth: GrowthStage, frameMs: Long, colour: PetColour,
    expression: PetExpression, gazeX: Float, pose: Pose,
    lid: Float, detail: Int
) {
    val body = tint(Color(0xFFFFE082), colour)
    val wing = Color(0xFFFFC442)
    val belly = Color(0xFFFFF8DC)
    val g = blobGeo(s, cx, groundY, frameMs, pose, mood)
    drawShadow(s, cx, groundY, detail)
    drawFeet(
        s, g, Color(0xFFFF963C), frameMs,
        mood == PetMood.HAPPY || mood == PetMood.FULL
    )
    val flap = if (mood == PetMood.HAPPY) {
        sin(frameMs / 1000f * 9f) * 14f
    } else sin(frameMs / 1000f * 2.4f) * 4f
    drawNubArm(s, g, -1, wing, -flap, wing = true)
    drawBlobBody(g, body, belly, detail)
    // 2-strand tuft, bounce lags body.
    val bounce = sin((frameMs - 140L) / 1000f * 2.6f) * s * 0.015f
    for ((dx, dy) in listOf(-0.05f to 0.10f, 0.045f to 0.125f)) {
        drawLine(
            wing,
            Offset(cx, g.top + s * 0.02f),
            Offset(cx + dx * s + bounce, g.top - dy * s),
            strokeWidth = s * 0.045f, cap = StrokeCap.Round
        )
        drawCircle(
            wing, s * 0.028f,
            Offset(cx + dx * s + bounce, g.top - dy * s)
        )
    }
    if (growth == GrowthStage.FLOWER) {
        // Star clip at FLOWER stage.
        val c = Offset(cx + s * 0.24f, g.top + s * 0.05f)
        val star = Path().apply {
            for (i in 0 until 10) {
                val a = (i * 36f - 90f) * PI.toFloat() / 180f
                val r = if (i % 2 == 0) s * 0.045f else s * 0.02f
                val px = c.x + cos(a) * r
                val py = c.y + sin(a) * r
                if (i == 0) moveTo(px, py) else lineTo(px, py)
            }
            close()
        }
        drawPath(star, Color(0xFFFF963C))
    }
    drawBlobFace(
        s, g, body, mood, expression, gazeX, lid, detail,
        beak = true
    )
    drawNubArm(
        s, g, 1, wing, pose.armDeg + flap * 0.4f, wing = true
    )
}


// ------------------------------------------------------------------
// Worker props — one per job, silhouette-readable, muted
// ------------------------------------------------------------------

private fun DrawScope.drawWorkProp(
    work: PetWork, s: Float, cx: Float, groundY: Float,
    frameMs: Long, progress: Float, pose: Pose,
    btKind: BtKind? = null
) {
    val t = frameMs / 1000f
    when (work) {
        PetWork.CHARGE_CRANK -> {
            // Hand-crank wheel bottom-right + bolt badge
            val c = Offset(cx + s * 0.34f, groundY - s * 0.16f)
            val r = s * 0.13f
            drawCircle(PropWood, r, c,
                style = Stroke(width = s * 0.035f))
            val a = t * 2f * PI.toFloat() / 1.4f
            drawLine(PropWood, c,
                Offset(c.x + cos(a) * r, c.y + sin(a) * r),
                strokeWidth = s * 0.03f, cap = StrokeCap.Round)
            drawCircle(Color(0xFFFFD93D), s * 0.04f,
                Offset(c.x + cos(a) * r, c.y + sin(a) * r))
            val bolt = Path().apply {
                moveTo(c.x + s * 0.02f, c.y - s * 0.07f)
                lineTo(c.x - s * 0.045f, c.y + s * 0.01f)
                lineTo(c.x - s * 0.005f, c.y + s * 0.01f)
                lineTo(c.x - s * 0.02f, c.y + s * 0.07f)
                lineTo(c.x + s * 0.045f, c.y - s * 0.01f)
                lineTo(c.x + s * 0.005f, c.y - s * 0.01f)
                close()
            }
            drawPath(bolt, Color(0xFF22E570))
        }
        PetWork.THROW_FILES, PetWork.CARRY_BOX -> {
            // File arcs into a folder; folder fills with progress
            val folder = Offset(cx + s * 0.30f, groundY - s * 0.10f)
            drawRoundRect(Color(0xFFFFC107),
                topLeft = Offset(folder.x - s * 0.11f, folder.y - s * 0.09f),
                size = Size(s * 0.22f, s * 0.17f),
                cornerRadius = CornerRadius(s * 0.03f, s * 0.03f))
            val fill = progress.coerceIn(0f, 1f)
            if (fill > 0f) drawRoundRect(Color(0xFF22E570),
                topLeft = Offset(folder.x - s * 0.11f,
                    folder.y + s * 0.08f - s * 0.17f * fill),
                size = Size(s * 0.22f, s * 0.17f * fill),
                cornerRadius = CornerRadius(s * 0.03f, s * 0.03f))
            val flick = (t % 1.6f) / 1.6f
            val fx = cx + s * 0.05f + flick * s * 0.25f
            val fy = groundY - s * 0.55f -
                sin(flick * PI.toFloat()) * s * 0.16f
            rotate(flick * 40f - 20f, pivot = Offset(fx, fy)) {
                drawRoundRect(PropPaper,
                    topLeft = Offset(fx - s * 0.055f, fy - s * 0.07f),
                    size = Size(s * 0.11f, s * 0.14f),
                    cornerRadius = CornerRadius(s * 0.015f, s * 0.015f))
            }
        }
        PetWork.SWEEP_DUSTBIN -> {
            // Dustbin right, broom sweeping toward it
            val binX = cx + s * 0.34f
            val bin = Path().apply {
                moveTo(binX - s * 0.10f, groundY - s * 0.30f)
                lineTo(binX + s * 0.10f, groundY - s * 0.30f)
                lineTo(binX + s * 0.075f, groundY - s * 0.02f)
                lineTo(binX - s * 0.075f, groundY - s * 0.02f)
                close()
            }
            drawPath(bin, PropMetal)
            drawLine(PropMetal, Offset(binX - s * 0.12f, groundY - s * 0.33f),
                Offset(binX + s * 0.12f, groundY - s * 0.33f),
                strokeWidth = s * 0.035f, cap = StrokeCap.Round)
            val sweep = sin(t * 2f * PI.toFloat() / 1.1f)
            val broomTop = Offset(cx + s * 0.16f + sweep * s * 0.03f,
                groundY - s * 0.42f)
            val broomBot = Offset(cx + s * 0.24f + sweep * s * 0.06f,
                groundY - s * 0.06f)
            drawLine(PropWood, broomTop, broomBot,
                strokeWidth = s * 0.028f, cap = StrokeCap.Round)
            for (i in -1..1) {
                drawLine(Color(0xFFFFD93D), broomBot,
                    Offset(broomBot.x + i * s * 0.045f,
                        groundY - s * 0.005f),
                    strokeWidth = s * 0.022f, cap = StrokeCap.Round)
            }
        }
        PetWork.WIND_CLOCK -> {
            // Hourglass right, sand falling
            val hx = cx + s * 0.36f
            val hy = groundY - s * 0.34f
            drawLine(PropWood, Offset(hx - s * 0.08f, hy),
                Offset(hx + s * 0.08f, hy),
                strokeWidth = s * 0.03f, cap = StrokeCap.Round)
            drawLine(PropWood, Offset(hx - s * 0.08f, hy + s * 0.30f),
                Offset(hx + s * 0.08f, hy + s * 0.30f),
                strokeWidth = s * 0.03f, cap = StrokeCap.Round)
            val glass = Path().apply {
                moveTo(hx - s * 0.065f, hy + s * 0.015f)
                lineTo(hx + s * 0.065f, hy + s * 0.015f)
                lineTo(hx, hy + s * 0.15f)
                lineTo(hx + s * 0.065f, hy + s * 0.285f)
                lineTo(hx - s * 0.065f, hy + s * 0.285f)
                lineTo(hx, hy + s * 0.15f)
                close()
            }
            drawPath(glass, Color(0xFFBDE0FE).copy(alpha = 0.55f))
            drawCircle(Color(0xFFFFC107), s * 0.035f,
                Offset(hx, hy + s * 0.24f))
        }
        PetWork.TEAR_CALENDAR -> {
            val px = cx + s * 0.34f
            val py = groundY - s * 0.42f
            val tear = ((t % 2f) / 2f)
            drawRoundRect(Color.White,
                topLeft = Offset(px - s * 0.10f, py),
                size = Size(s * 0.20f, s * 0.24f),
                cornerRadius = CornerRadius(s * 0.025f, s * 0.025f))
            drawRoundRect(Color(0xFFFF453A),
                topLeft = Offset(px - s * 0.10f, py),
                size = Size(s * 0.20f, s * 0.07f),
                cornerRadius = CornerRadius(s * 0.025f, s * 0.025f))
            rotate(-tear * 24f, pivot = Offset(px - s * 0.10f, py)) {
                drawRoundRect(PropPaper.copy(alpha = 1f - tear * 0.6f),
                    topLeft = Offset(px - s * 0.10f, py - s * 0.02f),
                    size = Size(s * 0.20f, s * 0.10f),
                    cornerRadius = CornerRadius(s * 0.02f, s * 0.02f))
            }
        }
        PetWork.COPILOT_MAP -> {
            // Signpost arrow — direction only, never fake distance
            val px = cx + s * 0.34f
            drawLine(PropWood, Offset(px, groundY - s * 0.02f),
                Offset(px, groundY - s * 0.52f),
                strokeWidth = s * 0.035f, cap = StrokeCap.Round)
            val arrow = Path().apply {
                moveTo(px - s * 0.13f, groundY - s * 0.52f)
                lineTo(px + s * 0.06f, groundY - s * 0.52f)
                lineTo(px + s * 0.14f, groundY - s * 0.44f)
                lineTo(px + s * 0.06f, groundY - s * 0.36f)
                lineTo(px - s * 0.13f, groundY - s * 0.36f)
                close()
            }
            drawPath(arrow, Color(0xFF0A84FF))
        }
        PetWork.SCOOTER_PARCEL -> {
            // Tiny scooter + parcel along the bottom
            val wy = groundY - s * 0.045f
            for (wx in listOf(0.16f, 0.40f)) {
                drawCircle(Ink, s * 0.045f, Offset(cx + wx * s, wy))
                drawCircle(PropMetal, s * 0.02f, Offset(cx + wx * s, wy))
            }
            drawLine(Color(0xFFFF453A),
                Offset(cx + s * 0.16f, wy),
                Offset(cx + s * 0.34f, wy - s * 0.10f),
                strokeWidth = s * 0.035f, cap = StrokeCap.Round)
            drawLine(Color(0xFFFF453A),
                Offset(cx + s * 0.34f, wy - s * 0.10f),
                Offset(cx + s * 0.40f, wy),
                strokeWidth = s * 0.035f, cap = StrokeCap.Round)
            drawRoundRect(PropWood,
                topLeft = Offset(cx + s * 0.10f, wy - s * 0.24f),
                size = Size(s * 0.16f, s * 0.14f),
                cornerRadius = CornerRadius(s * 0.02f, s * 0.02f))
            drawLine(Cream, Offset(cx + s * 0.18f, wy - s * 0.24f),
                Offset(cx + s * 0.18f, wy - s * 0.10f),
                strokeWidth = s * 0.02f, cap = StrokeCap.Round)
        }
        PetWork.MUSIC_DANCE -> {
            // Headphones arc over the head
            drawArc(Ink, 180f, 180f, false,
                topLeft = Offset(cx - s * 0.36f, groundY - s * 0.96f),
                size = Size(s * 0.72f, s * 0.58f),
                style = Stroke(width = s * 0.045f, cap = StrokeCap.Round))
            for (side in -1..1 step 2) {
                drawRoundRect(Color(0xFFFF5C8A),
                    topLeft = Offset(cx + side * s * 0.36f - s * 0.045f,
                        groundY - s * 0.72f),
                    size = Size(s * 0.09f, s * 0.15f),
                    cornerRadius = CornerRadius(s * 0.035f, s * 0.035f))
            }
        }
        PetWork.TORCH_HOLD -> {
            // Torch + beam cone, clipped inside the stage
            val tx = cx + s * 0.30f
            val ty = groundY - s * 0.38f
            val beam = Path().apply {
                moveTo(tx + s * 0.05f, ty - s * 0.03f)
                lineTo(cx + s * 0.48f, ty - s * 0.17f)
                lineTo(cx + s * 0.48f, ty + s * 0.13f)
                lineTo(tx + s * 0.05f, ty + s * 0.03f)
                close()
            }
            drawPath(beam, Color(0xFFFFE8A3).copy(alpha = 0.45f))
            drawRoundRect(PropMetal,
                topLeft = Offset(tx - s * 0.09f, ty - s * 0.045f),
                size = Size(s * 0.15f, s * 0.09f),
                cornerRadius = CornerRadius(s * 0.025f, s * 0.025f))
            drawCircle(Color(0xFFFFF3E0), s * 0.04f,
                Offset(tx + s * 0.06f, ty))
        }
        PetWork.STAMP_DOC -> {
            // Paper + stamp coming down (saved!)
            val px = cx + s * 0.32f
            drawRoundRect(Color.White,
                topLeft = Offset(px - s * 0.11f, groundY - s * 0.26f),
                size = Size(s * 0.22f, s * 0.24f),
                cornerRadius = CornerRadius(s * 0.02f, s * 0.02f))
            val stampT = abs(sin((t % 1.4f) / 1.4f * PI.toFloat()))
            val sy = groundY - s * 0.44f + stampT * s * 0.10f
            drawRoundRect(Color(0xFF0A84FF),
                topLeft = Offset(px - s * 0.07f, sy),
                size = Size(s * 0.14f, s * 0.06f),
                cornerRadius = CornerRadius(s * 0.015f, s * 0.015f))
            drawLine(PropWood, Offset(px, sy),
                Offset(px, sy - s * 0.09f),
                strokeWidth = s * 0.035f, cap = StrokeCap.Round)
            if (stampT > 0.85f) drawCircle(
                Color(0xFF22E570), s * 0.045f,
                Offset(px, groundY - s * 0.14f),
                style = Stroke(width = s * 0.02f))
        }
        PetWork.DROOP_BOWL -> {
            // Empty bowl — asks, never guilts
            val bx = cx + s * 0.30f
            drawArc(PropMetal, 0f, 180f, false,
                topLeft = Offset(bx - s * 0.13f, groundY - s * 0.20f),
                size = Size(s * 0.26f, s * 0.18f),
                style = Stroke(width = s * 0.035f, cap = StrokeCap.Round))
            drawLine(PropMetal, Offset(bx - s * 0.13f, groundY - s * 0.11f),
                Offset(bx + s * 0.13f, groundY - s * 0.11f),
                strokeWidth = s * 0.025f, cap = StrokeCap.Round)
        }
        PetWork.WEAR_DEVICE -> {
            // Buds in ears
            for (side in -1..1 step 2) {
                drawCircle(Color.White, s * 0.05f,
                    Offset(cx + side * s * 0.36f, groundY - s * 0.64f))
                drawLine(Color.White,
                    Offset(cx + side * s * 0.36f, groundY - s * 0.64f),
                    Offset(cx + side * s * 0.40f, groundY - s * 0.52f),
                    strokeWidth = s * 0.03f, cap = StrokeCap.Round)
            }
        }
        PetWork.CAMERA_STILL -> {
            // Camera with truthful red tally (static pet)
            val px = cx + s * 0.32f
            val py = groundY - s * 0.40f
            drawRoundRect(Ink,
                topLeft = Offset(px - s * 0.12f, py),
                size = Size(s * 0.24f, s * 0.17f),
                cornerRadius = CornerRadius(s * 0.03f, s * 0.03f))
            drawCircle(PropMetal, s * 0.055f,
                Offset(px, py + s * 0.085f))
            drawCircle(Color(0xFF0A84FF), s * 0.028f,
                Offset(px, py + s * 0.085f))
            drawCircle(Color(0xFFFF2D40), s * 0.028f,
                Offset(px + s * 0.085f, py + s * 0.035f))
        }
        PetWork.GREET, PetWork.WAVE_BYE, PetWork.WAKE_STRETCH,
        PetWork.PEEK_WAVE -> {
            // Wave lines by the raised arm
            val wx = cx + s * 0.38f
            val wy = groundY - s * 0.66f
            for (i in 0..1) {
                drawArc(Color(0xFFFFD93D), -50f, 100f, false,
                    topLeft = Offset(wx - s * (0.05f + i * 0.045f),
                        wy - s * (0.05f + i * 0.045f)),
                    size = Size(s * (0.10f + i * 0.09f),
                        s * (0.10f + i * 0.09f)),
                    style = Stroke(width = s * 0.022f,
                        cap = StrokeCap.Round))
            }
        }
        // ---- v4.2.54 props: one readable shape per job ----
        PetWork.HEADPHONE_BOB -> {
            drawArc(Ink, 180f, 180f, false,
                topLeft = Offset(cx - s * 0.34f, groundY - s * 0.94f),
                size = Size(s * 0.68f, s * 0.56f),
                style = Stroke(width = s * 0.045f, cap = StrokeCap.Round))
            for (side in -1..1 step 2) {
                drawRoundRect(Color(0xFFFF5C8A),
                    topLeft = Offset(cx + side * s * 0.34f - s * 0.045f,
                        groundY - s * 0.70f),
                    size = Size(s * 0.09f, s * 0.16f),
                    cornerRadius = CornerRadius(s * 0.035f, s * 0.035f))
            }
        }
        PetWork.SIT_SWING, PetWork.MIC_DOWN -> {
            // Seat ledge + swinging feet line.
            drawLine(PropWood, Offset(cx - s * 0.30f, groundY - s * 0.10f),
                Offset(cx + s * 0.30f, groundY - s * 0.10f),
                strokeWidth = s * 0.04f, cap = StrokeCap.Round)
            val swing = sin(t * 2f * PI.toFloat() / 1.6f) * s * 0.05f
            drawCircle(Color(0xFFFFD93D), s * 0.04f,
                Offset(cx + s * 0.18f + swing, groundY - s * 0.02f))
        }
        PetWork.SLEEP_PEEK, PetWork.HAMMOCK_NAP,
        PetWork.MOON_SIGN, PetWork.BLANKET_NIGHT -> {
            // Crescent moon sign.
            val mx = cx + s * 0.36f
            val my = groundY - s * 0.62f
            drawCircle(Color(0xFFFFD93D), s * 0.11f, Offset(mx, my))
            drawCircle(Color.Black.copy(alpha = 0.85f), s * 0.095f,
                Offset(mx + s * 0.055f, my - s * 0.03f))
            if (work == PetWork.HAMMOCK_NAP) {
                drawArc(Color(0xFF2EC4B6), 15f, 150f, false,
                    topLeft = Offset(cx - s * 0.38f, groundY - s * 0.22f),
                    size = Size(s * 0.76f, s * 0.22f),
                    style = Stroke(width = s * 0.04f, cap = StrokeCap.Round))
            }
        }
        PetWork.PLUG_CABLE, PetWork.PLUG_USB -> {
            val px = cx + s * 0.36f
            val py = groundY - s * 0.34f
            drawRoundRect(Color.White,
                topLeft = Offset(px - s * 0.06f, py - s * 0.07f),
                size = Size(s * 0.12f, s * 0.14f),
                cornerRadius = CornerRadius(s * 0.025f, s * 0.025f))
            for (dx in listOf(-0.03f, 0.03f)) {
                drawLine(PropMetal, Offset(px + dx * s, py - s * 0.07f),
                    Offset(px + dx * s, py - s * 0.13f),
                    strokeWidth = s * 0.022f, cap = StrokeCap.Round)
            }
            val cable = Path().apply {
                moveTo(px, py + s * 0.07f)
                cubicTo(px, py + s * 0.20f, cx + s * 0.16f,
                    groundY - s * 0.04f, cx + s * 0.05f,
                    groundY - s * 0.04f)
            }
            drawPath(cable, Color(0xFF22E570),
                style = Stroke(width = s * 0.03f, cap = StrokeCap.Round))
        }
        PetWork.UNPLUG_STRETCH, PetWork.CHECK_HOP,
        PetWork.BOX_CHECK -> {
            val check = Path().apply {
                moveTo(cx + s * 0.24f, groundY - s * 0.44f)
                lineTo(cx + s * 0.34f, groundY - s * 0.32f)
                lineTo(cx + s * 0.48f, groundY - s * 0.58f)
            }
            drawPath(check, Color(0xFF22E570),
                style = Stroke(width = s * 0.055f, cap = StrokeCap.Round))
            if (work == PetWork.BOX_CHECK) {
                drawRoundRect(PropWood,
                    topLeft = Offset(cx + s * 0.20f, groundY - s * 0.24f),
                    size = Size(s * 0.24f, s * 0.20f),
                    cornerRadius = CornerRadius(s * 0.02f, s * 0.02f))
            }
        }
        PetWork.TAPE_BOX, PetWork.PACK_PARCEL,
        PetWork.LOAD_SCOOTER, PetWork.LIFT_BOX,
        PetWork.HAND_PARCEL, PetWork.BOW_PARCEL,
        PetWork.TOSS_BOX -> {
            val bx = cx + s * 0.32f
            val by = groundY - s * 0.30f -
                if (work == PetWork.LIFT_BOX) s * 0.10f else 0f
            drawRoundRect(PropWood,
                topLeft = Offset(bx - s * 0.13f, by),
                size = Size(s * 0.26f, s * 0.22f),
                cornerRadius = CornerRadius(s * 0.02f, s * 0.02f))
            drawLine(Cream, Offset(bx, by), Offset(bx, by + s * 0.22f),
                strokeWidth = s * 0.028f, cap = StrokeCap.Round)
            drawLine(Cream, Offset(bx - s * 0.13f, by + s * 0.07f),
                Offset(bx + s * 0.13f, by + s * 0.07f),
                strokeWidth = s * 0.02f, cap = StrokeCap.Round)
        }
        PetWork.TRIP_SPILL, PetWork.SWEAT_PEEK -> {
            // Spilled box + sweat drop.
            rotate(28f, pivot = Offset(cx + s * 0.34f, groundY - s * 0.12f)) {
                drawRoundRect(PropWood,
                    topLeft = Offset(cx + s * 0.22f, groundY - s * 0.22f),
                    size = Size(s * 0.24f, s * 0.20f),
                    cornerRadius = CornerRadius(s * 0.02f, s * 0.02f))
            }
            val drop = Path().apply {
                moveTo(cx + s * 0.30f, groundY - s * 0.72f)
                cubicTo(cx + s * 0.38f, groundY - s * 0.60f,
                    cx + s * 0.38f, groundY - s * 0.52f,
                    cx + s * 0.30f, groundY - s * 0.52f)
                cubicTo(cx + s * 0.22f, groundY - s * 0.52f,
                    cx + s * 0.22f, groundY - s * 0.60f,
                    cx + s * 0.30f, groundY - s * 0.72f)
                close()
            }
            drawPath(drop, Color(0xFF64D2FF))
        }
        PetWork.POINT_TURN -> {
            val arrow = Path().apply {
                moveTo(cx + s * 0.20f, groundY - s * 0.50f)
                lineTo(cx + s * 0.40f, groundY - s * 0.50f)
                lineTo(cx + s * 0.40f, groundY - s * 0.60f)
                lineTo(cx + s * 0.52f, groundY - s * 0.44f)
                lineTo(cx + s * 0.40f, groundY - s * 0.28f)
                lineTo(cx + s * 0.40f, groundY - s * 0.38f)
                lineTo(cx + s * 0.20f, groundY - s * 0.38f)
                close()
            }
            drawPath(arrow, Color(0xFF0A84FF))
        }
        PetWork.SPIN_SIGN, PetWork.DIZZY_PEEK -> {
            val px = cx + s * 0.34f
            drawLine(PropWood, Offset(px, groundY - s * 0.02f),
                Offset(px, groundY - s * 0.52f),
                strokeWidth = s * 0.035f, cap = StrokeCap.Round)
            rotate(sin(t * 2f * PI.toFloat() / 0.7f) * 36f,
                pivot = Offset(px, groundY - s * 0.44f)) {
                drawRoundRect(Color(0xFFFFC107),
                    topLeft = Offset(px - s * 0.14f, groundY - s * 0.52f),
                    size = Size(s * 0.28f, s * 0.16f),
                    cornerRadius = CornerRadius(s * 0.03f, s * 0.03f))
            }
        }
        PetWork.FLAG_PLANT, PetWork.FLAG_CHEER,
        PetWork.FLAG_WAVE -> {
            val px = cx + s * 0.34f
            drawLine(PropWood, Offset(px, groundY - s * 0.02f),
                Offset(px, groundY - s * 0.62f),
                strokeWidth = s * 0.03f, cap = StrokeCap.Round)
            val wave = sin(t * 2f * PI.toFloat() / 0.8f) * s * 0.03f
            val flag = Path().apply {
                moveTo(px, groundY - s * 0.62f)
                quadraticTo(px + s * 0.10f, groundY - s * 0.58f + wave,
                    px + s * 0.17f, groundY - s * 0.54f + wave)
                quadraticTo(px + s * 0.09f, groundY - s * 0.48f - wave,
                    px, groundY - s * 0.44f)
                close()
            }
            drawPath(flag, Color(0xFFFF453A))
        }
        PetWork.STIR_POT, PetWork.STIR_SPOON -> {
            val px = cx + s * 0.32f
            drawArc(PropMetal, 0f, 180f, false,
                topLeft = Offset(px - s * 0.14f, groundY - s * 0.30f),
                size = Size(s * 0.28f, s * 0.24f),
                style = Stroke(width = s * 0.04f, cap = StrokeCap.Round))
            val stir = sin(t * 2f * PI.toFloat() / 0.8f) * s * 0.05f
            drawLine(PropWood, Offset(px + stir, groundY - s * 0.52f),
                Offset(px - stir, groundY - s * 0.26f),
                strokeWidth = s * 0.032f, cap = StrokeCap.Round)
            drawCircle(Color(0xFFFF963C), s * 0.035f,
                Offset(px + stir, groundY - s * 0.52f))
        }
        PetWork.HELMET_PEEK, PetWork.SHIELD_HOOD,
        PetWork.HOOD_DOWN -> {
            drawArc(
                if (work == PetWork.HELMET_PEEK)
                    Color(0xFFFF453A) else Color(0xFF0A84FF),
                180f, 180f, false,
                topLeft = Offset(cx - s * 0.36f, groundY - s * 0.96f),
                size = Size(s * 0.72f, s * 0.58f),
                style = Stroke(width = s * 0.07f, cap = StrokeCap.Round))
        }
        PetWork.HOURGLASS_FLIP -> {
            rotate(((t % 2f) / 2f) * 180f,
                pivot = Offset(cx + s * 0.36f, groundY - s * 0.32f)) {
                val hx = cx + s * 0.36f
                val hy = groundY - s * 0.47f
                drawLine(PropWood, Offset(hx - s * 0.08f, hy),
                    Offset(hx + s * 0.08f, hy),
                    strokeWidth = s * 0.03f, cap = StrokeCap.Round)
                drawLine(PropWood, Offset(hx - s * 0.08f, hy + s * 0.30f),
                    Offset(hx + s * 0.08f, hy + s * 0.30f),
                    strokeWidth = s * 0.03f, cap = StrokeCap.Round)
                val glass = Path().apply {
                    moveTo(hx - s * 0.065f, hy + s * 0.015f)
                    lineTo(hx + s * 0.065f, hy + s * 0.015f)
                    lineTo(hx, hy + s * 0.15f)
                    lineTo(hx + s * 0.065f, hy + s * 0.285f)
                    lineTo(hx - s * 0.065f, hy + s * 0.285f)
                    lineTo(hx, hy + s * 0.15f)
                    close()
                }
                drawPath(glass, Color(0xFFBDE0FE).copy(alpha = 0.6f))
            }
        }
        PetWork.LAP_RUN, PetWork.STOPWATCH_CLICK -> {
            val px = cx + s * 0.36f
            val py = groundY - s * 0.40f
            drawCircle(Color.White, s * 0.12f, Offset(px, py))
            drawCircle(Ink, s * 0.12f, Offset(px, py),
                style = Stroke(width = s * 0.025f))
            val a = t * 2f * PI.toFloat() / 2f - PI.toFloat() / 2f
            drawLine(Color(0xFFFF453A), Offset(px, py),
                Offset(px + cos(a) * s * 0.09f, py + sin(a) * s * 0.09f),
                strokeWidth = s * 0.022f, cap = StrokeCap.Round)
            drawLine(PropMetal, Offset(px, py - s * 0.12f),
                Offset(px, py - s * 0.17f),
                strokeWidth = s * 0.035f, cap = StrokeCap.Round)
        }
        PetWork.STUDY_BOOK, PetWork.BOOK_READ -> {
            val bx = cx + s * 0.30f
            val by = groundY - s * 0.38f
            drawRoundRect(Color(0xFF0A84FF),
                topLeft = Offset(bx - s * 0.13f, by),
                size = Size(s * 0.26f, s * 0.30f),
                cornerRadius = CornerRadius(s * 0.025f, s * 0.025f))
            drawRoundRect(Color.White,
                topLeft = Offset(bx - s * 0.10f, by + s * 0.03f),
                size = Size(s * 0.20f, s * 0.24f),
                cornerRadius = CornerRadius(s * 0.015f, s * 0.015f))
            for (i in 0..2) {
                drawLine(PropMetal,
                    Offset(bx - s * 0.07f, by + s * (0.09f + i * 0.06f)),
                    Offset(bx + s * 0.07f, by + s * (0.09f + i * 0.06f)),
                    strokeWidth = s * 0.016f, cap = StrokeCap.Round)
            }
        }
        PetWork.STRETCH_SIP -> {
            // Water bottle.
            val bx = cx + s * 0.36f
            drawRoundRect(Color(0xFF64D2FF),
                topLeft = Offset(bx - s * 0.06f, groundY - s * 0.36f),
                size = Size(s * 0.12f, s * 0.26f),
                cornerRadius = CornerRadius(s * 0.035f, s * 0.035f))
            drawRoundRect(Color.White,
                topLeft = Offset(bx - s * 0.035f, groundY - s * 0.43f),
                size = Size(s * 0.07f, s * 0.07f),
                cornerRadius = CornerRadius(s * 0.015f, s * 0.015f))
        }
        PetWork.CIRCLE_DATE -> {
            val px = cx + s * 0.34f
            val py = groundY - s * 0.46f
            drawRoundRect(Color.White,
                topLeft = Offset(px - s * 0.11f, py),
                size = Size(s * 0.22f, s * 0.26f),
                cornerRadius = CornerRadius(s * 0.025f, s * 0.025f))
            drawRoundRect(Color(0xFFFF453A),
                topLeft = Offset(px - s * 0.11f, py),
                size = Size(s * 0.22f, s * 0.07f),
                cornerRadius = CornerRadius(s * 0.025f, s * 0.025f))
            drawCircle(Color(0xFFFF453A), s * 0.055f,
                Offset(px, py + s * 0.17f),
                style = Stroke(width = s * 0.022f))
        }
        PetWork.CARRY_BIN -> {
            val binX = cx + s * 0.05f
            val bin = Path().apply {
                moveTo(binX - s * 0.13f, groundY - s * 0.98f)
                lineTo(binX + s * 0.13f, groundY - s * 0.98f)
                lineTo(binX + s * 0.10f, groundY - s * 0.72f)
                lineTo(binX - s * 0.10f, groundY - s * 0.72f)
                close()
            }
            drawPath(bin, PropMetal)
        }
        PetWork.SWITCH_FLICK -> {
            val px = cx + s * 0.36f
            val py = groundY - s * 0.40f
            drawRoundRect(Color.White,
                topLeft = Offset(px - s * 0.07f, py - s * 0.11f),
                size = Size(s * 0.14f, s * 0.22f),
                cornerRadius = CornerRadius(s * 0.03f, s * 0.03f))
            drawCircle(Color(0xFFFFD93D), s * 0.04f,
                Offset(px, py - s * 0.04f))
        }
        PetWork.CLAPPER, PetWork.CLAPPER_THUMP,
        PetWork.PAUSE_SIGN -> {
            val px = cx + s * 0.32f
            val py = groundY - s * 0.42f
            drawRoundRect(Ink,
                topLeft = Offset(px - s * 0.13f, py),
                size = Size(s * 0.26f, s * 0.20f),
                cornerRadius = CornerRadius(s * 0.02f, s * 0.02f))
            val clap = if (work == PetWork.PAUSE_SIGN) 0f
            else abs(sin(t * 2f * PI.toFloat() / 1.2f)) * 18f
            rotate(-clap, pivot = Offset(px - s * 0.13f, py)) {
                drawRoundRect(Color.White,
                    topLeft = Offset(px - s * 0.13f, py - s * 0.07f),
                    size = Size(s * 0.26f, s * 0.07f),
                    cornerRadius = CornerRadius(s * 0.015f, s * 0.015f))
            }
            if (work == PetWork.PAUSE_SIGN) {
                for (dx in listOf(-0.045f, 0.045f)) {
                    drawLine(Color.White,
                        Offset(px + dx * s, py + s * 0.05f),
                        Offset(px + dx * s, py + s * 0.15f),
                        strokeWidth = s * 0.03f, cap = StrokeCap.Round)
                }
            }
        }
        PetWork.MIC_HOLD, PetWork.MIC_TAP -> {
            val px = cx + s * 0.34f
            val py = groundY - s * 0.46f
            drawOval(Ink,
                topLeft = Offset(px - s * 0.06f, py - s * 0.12f),
                size = Size(s * 0.12f, s * 0.20f))
            drawArc(PropMetal, 0f, 180f, false,
                topLeft = Offset(px - s * 0.10f, py - s * 0.06f),
                size = Size(s * 0.20f, s * 0.18f),
                style = Stroke(width = s * 0.025f, cap = StrokeCap.Round))
            drawLine(PropMetal, Offset(px, py + s * 0.12f),
                Offset(px, py + s * 0.22f),
                strokeWidth = s * 0.028f, cap = StrokeCap.Round)
        }
        PetWork.SLIDER_PUSH -> {
            // No mini slider of its own (v458): the pet rides
            // the real track fill edge; only a tiny contact
            // spark at the paw sells the push.
            drawCircle(
                Color.White.copy(alpha = 0.85f), s * 0.028f,
                Offset(cx + s * 0.30f, groundY - s * 0.30f))
        }
        PetWork.COVER_EARS, PetWork.SHUSH -> {
            // Shush finger + quiet arcs.
            drawLine(Color(0xFFFFD93D),
                Offset(cx + s * 0.30f, groundY - s * 0.52f),
                Offset(cx + s * 0.30f, groundY - s * 0.34f),
                strokeWidth = s * 0.04f, cap = StrokeCap.Round)
            drawArc(Color(0xFFAF52DE), -50f, 100f, false,
                topLeft = Offset(cx + s * 0.34f, groundY - s * 0.52f),
                size = Size(s * 0.14f, s * 0.14f),
                style = Stroke(width = s * 0.022f, cap = StrokeCap.Round))
        }
        PetWork.SPEAKER_HOLD, PetWork.BELL_RING -> {
            val px = cx + s * 0.32f
            val py = groundY - s * 0.42f
            if (work == PetWork.BELL_RING) {
                val bell = Path().apply {
                    moveTo(px - s * 0.10f, py + s * 0.08f)
                    cubicTo(px - s * 0.10f, py - s * 0.06f,
                        px - s * 0.04f, py - s * 0.12f, px, py - s * 0.12f)
                    cubicTo(px + s * 0.04f, py - s * 0.12f,
                        px + s * 0.10f, py - s * 0.06f,
                        px + s * 0.10f, py + s * 0.08f)
                    close()
                }
                drawPath(bell, Color(0xFFFFD93D))
                drawCircle(PropWood, s * 0.035f,
                    Offset(px, py + s * 0.12f))
            } else {
                val spk = Path().apply {
                    moveTo(px - s * 0.12f, py - s * 0.04f)
                    lineTo(px - s * 0.04f, py - s * 0.04f)
                    lineTo(px + s * 0.06f, py - s * 0.13f)
                    lineTo(px + s * 0.06f, py + s * 0.13f)
                    lineTo(px - s * 0.04f, py + s * 0.04f)
                    lineTo(px - s * 0.12f, py + s * 0.04f)
                    close()
                }
                drawPath(spk, Color.White)
                drawArc(Color(0xFF0A84FF), -55f, 110f, false,
                    topLeft = Offset(px + s * 0.02f, py - s * 0.10f),
                    size = Size(s * 0.16f, s * 0.20f),
                    style = Stroke(width = s * 0.025f, cap = StrokeCap.Round))
            }
        }
        PetWork.SUN_PULL, PetWork.SUN_HOLD, PetWork.SUN_SIGN,
        PetWork.LAMP_UP -> {
            val px = cx + s * 0.36f
            val py = groundY - s * 0.58f
            if (work == PetWork.SUN_PULL) {
                drawLine(PropWood, Offset(px, py + s * 0.10f),
                    Offset(cx + s * 0.14f, groundY - s * 0.30f),
                    strokeWidth = s * 0.022f, cap = StrokeCap.Round)
            }
            drawCircle(Color(0xFFFFD93D), s * 0.10f, Offset(px, py))
            for (i in 0 until 8) {
                val a = i * PI.toFloat() / 4f
                drawLine(Color(0xFFFFC107),
                    Offset(px + cos(a) * s * 0.13f, py + sin(a) * s * 0.13f),
                    Offset(px + cos(a) * s * 0.17f, py + sin(a) * s * 0.17f),
                    strokeWidth = s * 0.024f, cap = StrokeCap.Round)
            }
        }
        PetWork.SHADES -> {
            for (side in -1..1 step 2) {
                drawRoundRect(Ink,
                    topLeft = Offset(cx + side * s * 0.175f - s * 0.085f,
                        groundY - s * 0.62f),
                    size = Size(s * 0.17f, s * 0.11f),
                    cornerRadius = CornerRadius(s * 0.04f, s * 0.04f))
            }
            drawLine(Ink, Offset(cx - s * 0.09f, groundY - s * 0.58f),
                Offset(cx + s * 0.09f, groundY - s * 0.58f),
                strokeWidth = s * 0.025f, cap = StrokeCap.Round)
        }
        PetWork.SPOT_LIFTER, PetWork.DUMBBELL_CURL -> {
            val px = cx + s * 0.34f
            val py = groundY - s * 0.36f -
                if (work == PetWork.DUMBBELL_CURL)
                    abs(sin(t * 2f * PI.toFloat() / 1.1f)) * s * 0.08f
                else 0f
            drawLine(PropMetal, Offset(px - s * 0.11f, py),
                Offset(px + s * 0.11f, py),
                strokeWidth = s * 0.032f, cap = StrokeCap.Round)
            for (dx in listOf(-0.11f, -0.07f, 0.07f, 0.11f)) {
                drawRoundRect(Ink,
                    topLeft = Offset(px + dx * s - s * 0.018f,
                        py - s * 0.075f),
                    size = Size(s * 0.036f, s * 0.15f),
                    cornerRadius = CornerRadius(s * 0.012f, s * 0.012f))
            }
        }
        PetWork.STAMP_THUMP -> {
            val px = cx + s * 0.34f
            drawCircle(Color(0xFF22E570), s * 0.09f,
                Offset(px, groundY - s * 0.30f),
                style = Stroke(width = s * 0.03f))
            val check = Path().apply {
                moveTo(px - s * 0.045f, groundY - s * 0.30f)
                lineTo(px - s * 0.01f, groundY - s * 0.26f)
                lineTo(px + s * 0.055f, groundY - s * 0.36f)
            }
            drawPath(check, Color(0xFF22E570),
                style = Stroke(width = s * 0.028f, cap = StrokeCap.Round))
        }
        PetWork.CARRY_ARROW -> {
            val arrow = Path().apply {
                moveTo(cx + s * 0.22f, groundY - s * 0.62f)
                lineTo(cx + s * 0.42f, groundY - s * 0.62f)
                lineTo(cx + s * 0.42f, groundY - s * 0.44f)
                lineTo(cx + s * 0.52f, groundY - s * 0.44f)
                lineTo(cx + s * 0.32f, groundY - s * 0.24f)
                lineTo(cx + s * 0.12f, groundY - s * 0.44f)
                lineTo(cx + s * 0.22f, groundY - s * 0.44f)
                close()
            }
            drawPath(arrow, Color(0xFF9D7BFF))
        }
        PetWork.CATCH_ARCS, PetWork.ANTENNA_HOLD,
        PetWork.ANTENNA_FOLD -> {
            val px = cx + s * 0.34f
            val py = groundY - s * 0.30f
            if (work != PetWork.CATCH_ARCS) {
                drawLine(PropMetal, Offset(px, groundY - s * 0.04f),
                    Offset(px, py),
                    strokeWidth = s * 0.03f, cap = StrokeCap.Round)
                drawCircle(Color(0xFF30B0C7), s * 0.04f, Offset(px, py))
            }
            val rings = if (work == PetWork.ANTENNA_FOLD) 1 else 3
            for (i in 0 until rings) {
                val r = s * (0.08f + i * 0.06f)
                val pulse = 0.45f + 0.55f *
                    abs(sin(t * 2f * PI.toFloat() / 1.2f - i * 0.7f))
                drawArc(Color(0xFF32ADE6).copy(alpha = pulse),
                    -140f, 100f, false,
                    topLeft = Offset(px - r, py - r),
                    size = Size(r * 2f, r * 2f),
                    style = Stroke(width = s * 0.028f, cap = StrokeCap.Round))
            }
        }
        PetWork.UMBRELLA_SHRUG -> {
            val px = cx + s * 0.10f
            drawArc(Color(0xFFFF453A), 180f, 180f, false,
                topLeft = Offset(px - s * 0.34f, groundY - s * 1.0f),
                size = Size(s * 0.68f, s * 0.42f),
                style = Stroke(width = s * 0.06f, cap = StrokeCap.Round))
            drawLine(PropWood, Offset(px, groundY - s * 0.82f),
                Offset(px, groundY - s * 0.40f),
                strokeWidth = s * 0.028f, cap = StrokeCap.Round)
        }
        PetWork.PAPER_PLANE, PetWork.PLANE_CATCH -> {
            val flick = (t % 1.4f) / 1.4f
            val px = cx + s * (0.16f + flick * 0.30f)
            val py = groundY - s * (0.55f +
                sin(flick * PI.toFloat()) * 0.18f)
            val plane = Path().apply {
                moveTo(px + s * 0.14f, py)
                lineTo(px - s * 0.10f, py - s * 0.07f)
                lineTo(px - s * 0.04f, py + s * 0.02f)
                lineTo(px - s * 0.10f, py + s * 0.09f)
                close()
            }
            drawPath(plane, Color.White)
        }
        PetWork.CARTWHEEL, PetWork.HOLD_STEADY -> {
            drawRoundRect(Color(0xFF34C759),
                topLeft = Offset(cx + s * 0.24f, groundY - s * 0.52f),
                size = Size(s * 0.20f, s * 0.32f),
                cornerRadius = CornerRadius(s * 0.035f, s * 0.035f),
                style = Stroke(width = s * 0.028f))
        }
        PetWork.BUZZ -> {
            for (side in -1..1 step 2) {
                for (i in 0..1) {
                    val x = cx + side * s * (0.40f + i * 0.06f)
                    drawLine(Color(0xFF2FB9F0),
                        Offset(x, groundY - s * 0.58f),
                        Offset(x + side * s * 0.03f, groundY - s * 0.44f),
                        strokeWidth = s * 0.024f, cap = StrokeCap.Round)
                }
            }
        }
        PetWork.COIL_CABLE -> {
            for (i in 0..2) {
                drawCircle(Color(0xFF22E570), s * (0.07f + i * 0.035f),
                    Offset(cx + s * 0.34f, groundY - s * 0.20f),
                    style = Stroke(width = s * 0.026f))
            }
        }
        PetWork.DEVICE_PLAY -> {
            val px = cx + s * 0.34f
            val py = groundY - s * 0.38f
            when (btKind) {
                BtKind.WATCH -> {
                    drawCircle(Color.White, s * 0.10f, Offset(px, py))
                    drawCircle(Ink, s * 0.10f, Offset(px, py),
                        style = Stroke(width = s * 0.025f))
                    drawLine(Color(0xFFFF453A), Offset(px, py),
                        Offset(px, py - s * 0.07f),
                        strokeWidth = s * 0.02f, cap = StrokeCap.Round)
                }
                BtKind.KEYBOARD -> {
                    drawRoundRect(Color.White,
                        topLeft = Offset(px - s * 0.15f, py - s * 0.07f),
                        size = Size(s * 0.30f, s * 0.14f),
                        cornerRadius = CornerRadius(s * 0.025f, s * 0.025f))
                    for (r in 0..1) for (c in 0..3) {
                        drawCircle(Ink, s * 0.016f, Offset(
                            px - s * 0.10f + c * s * 0.065f,
                            py - s * 0.03f + r * s * 0.06f))
                    }
                }
                BtKind.MOUSE -> {
                    drawOval(Color.White,
                        topLeft = Offset(px - s * 0.08f, py - s * 0.13f),
                        size = Size(s * 0.16f, s * 0.26f))
                    drawLine(Ink, Offset(px, py - s * 0.13f),
                        Offset(px, py - s * 0.04f),
                        strokeWidth = s * 0.018f, cap = StrokeCap.Round)
                }
                BtKind.GAMEPAD -> {
                    drawRoundRect(Color(0xFF5856D6),
                        topLeft = Offset(px - s * 0.16f, py - s * 0.09f),
                        size = Size(s * 0.32f, s * 0.18f),
                        cornerRadius = CornerRadius(s * 0.07f, s * 0.07f))
                    drawCircle(Color.White, s * 0.025f,
                        Offset(px + s * 0.08f, py - s * 0.03f))
                    drawCircle(Color(0xFFFFD93D), s * 0.025f,
                        Offset(px + s * 0.12f, py + s * 0.02f))
                }
                BtKind.SPEAKER -> {
                    drawRoundRect(Color(0xFF0A84FF),
                        topLeft = Offset(px - s * 0.09f, py - s * 0.15f),
                        size = Size(s * 0.18f, s * 0.30f),
                        cornerRadius = CornerRadius(s * 0.04f, s * 0.04f))
                    drawCircle(Color.White, s * 0.055f,
                        Offset(px, py + s * 0.05f))
                    drawCircle(Color.White, s * 0.03f,
                        Offset(px, py - s * 0.08f))
                }
                BtKind.CAR -> {
                    drawCircle(Ink, s * 0.13f, Offset(px, py),
                        style = Stroke(width = s * 0.035f))
                    drawLine(Ink, Offset(px - s * 0.13f, py),
                        Offset(px + s * 0.13f, py),
                        strokeWidth = s * 0.028f, cap = StrokeCap.Round)
                    drawCircle(PropMetal, s * 0.04f, Offset(px, py))
                }
                else -> {
                    drawCircle(Color(0xFF0A84FF), s * 0.10f,
                        Offset(px, py))
                    drawCircle(Color.White, s * 0.045f,
                        Offset(px, py))
                }
            }
        }
    }
}

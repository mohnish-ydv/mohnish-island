package com.mohnish.island

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.semantics.clearAndSetSemantics
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * v4.2.58 story pet rig: a 66dp full-body character (75% of
 * the 88dp stage), not a floating head. Determined-cute
 * work face (no angry brows ever), proud closed-eye payoff,
 * gaze on the prop, blink/breathing, squash pivoted at the
 * feet, tail/appendage lag, near paw drawn to the exact
 * mechanism point — contact is geometry, not proximity.
 *
 * Local space is a 64dp design box scaled to the measured
 * box (scene passes 68dp); ground at the box bottom, pet
 * centre at box centre. Paw contact stays exact under scale.
 */
@Composable
fun StoryPetRig(
    kind: PetKind,
    colour: PetColour,
    pose: StoryPose457,
    elapsedMs: Long,
    modifier: Modifier = Modifier
) {
    Canvas(modifier.clearAndSetSemantics {}) {
        drawStoryPet(kind, colour, pose, elapsedMs)
    }
}

private fun tint457(base: Color, colour: PetColour): Color =
    if (colour == PetColour.ORIGINAL) base
    else lerp(base, Color(colour.bodyArgb), 0.45f)

private fun DrawScope.drawStoryPet(
    kind: PetKind,
    colour: PetColour,
    pose: StoryPose457,
    elapsedMs: Long
) {
    val d = density
    // Design box 64dp centred in the measured box.
    val k = (size.minDimension / d) / 64f
    val ox = (size.width / d - 64f) / 2f
    val oy = size.height / d - 64f
    fun x(v: Float) = (v + ox) * d
    fun y(v: Float) = (v + oy) * d
    val body = tint457(
        when (kind) {
            PetKind.PIKU -> Color(0xFFB9EDCB)
            PetKind.NORI -> Color(0xFFFFC7D9)
            PetKind.LULU -> Color(0xFFFFDF7E)
        }, colour)
    val shade = lerp(body, Color.Black, 0.16f)
    val belly = Color(0xFFFFFCF0)
    val ink = Color(0xFF26202B)
    val cheek = Color(0xFFFF9E9E).copy(alpha = 0.8f)
    val accent = when (kind) {
        PetKind.PIKU -> Color(0xFF3FAE6A)
        PetKind.NORI -> Color(0xFFFF7FA5)
        PetKind.LULU -> Color(0xFFFF963C)
    }

    // Paw target in local dp (scene paw minus pet centre,
    // ground-relative). The near arm is drawn to this point
    // outside the squash transform so contact stays exact.
    val pawLocal = Offset(
        x(32f + (pose.pawXD - pose.xDp) / k),
        y(64f + (pose.pawYD - pose.yDp) / k)
    )
    val shoulder = Offset(x(44f), y(39f))

    withTransform({
        scale(k, k, Offset(x(32f), y(64f)))
        rotate(pose.leanDeg, Offset(x(32f), y(64f)))
        // Volume-preserved squash about the feet.
        scale(
            1f + pose.squash * 0.85f,
            1f - pose.squash * 0.85f,
            Offset(x(32f), y(64f))
        )
    }) {
        // Tail / rear appendage: follow-through, never frozen.
        drawTail(kind, accent, shade, pose, d)
        // Far arm swings against the step.
        val farSwing = sin(pose.stepPhase) * 6f
        drawLine(
            shade,
            Offset(x(21f), y(39f)),
            Offset(x(14f + farSwing * 0.4f), y(50f + farSwing * 0.3f)),
            strokeWidth = x(8.5f), cap = StrokeCap.Round
        )
        drawCircle(
            shade, x(4.6f),
            Offset(x(14f + farSwing * 0.4f), y(50f + farSwing * 0.3f))
        )
        // Legs + feet: alternate steps while travelling,
        // planted brace while working.
        for (side in -1..1 step 2) {
            val phase = pose.stepPhase + if (side > 0) 0f else PI.toFloat()
            val swing = sin(phase) * (1f - pose.effort * 0.75f)
            val lift = maxOf(0f, cos(phase)) *
                (1f - pose.effort * 0.8f) * 3.2f
            val hip = Offset(x(32f + side * 8f), y(49f))
            val foot = Offset(
                x(32f + side * 10f + swing * 5f),
                y(61.5f - lift)
            )
            drawLine(
                shade, hip, foot,
                strokeWidth = x(8f), cap = StrokeCap.Round
            )
            drawOval(
                if (kind == PetKind.LULU) accent else belly,
                topLeft = Offset(foot.x - x(7f), foot.y - y(3f)),
                size = Size(x(14f), y(6.5f))
            )
        }
        // Torso with cream belly.
        drawOval(
            body,
            topLeft = Offset(x(15f), y(26f)),
            size = Size(x(34f), y(30f))
        )
        drawOval(
            belly.copy(alpha = 0.88f),
            topLeft = Offset(x(22f), y(40f)),
            size = Size(x(20f), y(15f))
        )
        // Nori gills behind the head.
        if (kind == PetKind.NORI) {
            for (side in -1..1 step 2) {
                for (i in 0..2) {
                    val root = Offset(
                        x(32f + side * 15f), y(13f + i * 7f))
                    rotate(
                        side * (-24f + i * 24f) +
                            pose.appendageDeg * 0.6f,
                        pivot = root
                    ) {
                        drawOval(
                            accent,
                            topLeft = Offset(
                                root.x + if (side > 0) -x(2f)
                                else -x(13f),
                                root.y - y(4.5f)
                            ),
                            size = Size(x(15f), y(9f))
                        )
                    }
                }
            }
        }
        // Head: big, low eyes, cheeks — baby schema at 60dp.
        drawOval(
            body,
            topLeft = Offset(x(14f), y(3f)),
            size = Size(x(36f), y(34f))
        )
        drawOval(
            Color.White.copy(alpha = 0.38f),
            topLeft = Offset(x(21f), y(5f)),
            size = Size(x(16f), y(7f))
        )
        val proud = pose.expression ==
            StoryExpression457.HAPPY ||
            pose.expression == StoryExpression457.CONTENT
        for (side in -1..1 step 2) {
            val cw = if (proud) 11f else 9f
            drawOval(
                if (proud) cheek.copy(alpha = 0.95f) else cheek,
                topLeft = Offset(
                    x(32f + side * 12.5f - cw / 2f), y(24f)),
                size = Size(x(cw), y(if (proud) 6.5f else 5.5f))
            )
        }
        drawStoryFace(kind, pose, elapsedMs, ink, accent, d)
        // Signature on top, lagging the body.
        when (kind) {
            PetKind.PIKU -> {
                val base = Offset(x(32f), y(4f))
                rotate(pose.appendageDeg, pivot = base) {
                    drawLine(
                        accent, base, Offset(x(32f), y(-3f)),
                        strokeWidth = x(3.2f), cap = StrokeCap.Round
                    )
                    for (side in -1..1 step 2) {
                        rotate(
                            side * 36f,
                            pivot = Offset(x(32f), y(-3f))
                        ) {
                            drawOval(
                                accent,
                                topLeft = Offset(
                                    x(32f + if (side > 0) 0f else -10f),
                                    y(-7f)
                                ),
                                size = Size(x(10f), y(5.5f))
                            )
                        }
                    }
                }
            }
            PetKind.LULU -> {
                val bounce = sin(pose.appendageDeg * PI.toFloat() / 180f) * 1.6f
                for (dx in listOf(-3.5f, 3f)) {
                    drawLine(
                        accent,
                        Offset(x(32f), y(4f)),
                        Offset(x(32f + dx + bounce), y(-4f)),
                        strokeWidth = x(3.6f), cap = StrokeCap.Round
                    )
                    drawCircle(
                        accent, x(2.4f),
                        Offset(x(32f + dx + bounce), y(-4f))
                    )
                }
            }
            PetKind.NORI -> Unit // gills are the signature
        }
    }

    // Near arm to the exact paw point + paw. Thick capsule,
    // slight arc via a mid control point above the line.
    // Drawn under the same design-box scale as the body.
    withTransform({
        scale(k, k, Offset(x(32f), y(64f)))
    }) {
    val mid = Offset(
        (shoulder.x + pawLocal.x) / 2f,
        (shoulder.y + pawLocal.y) / 2f - y(3f)
    )
    val arm = Path().apply {
        moveTo(shoulder.x, shoulder.y)
        quadraticBezierTo(mid.x, mid.y, pawLocal.x, pawLocal.y)
    }
    // Shade under-stroke so the arm reads against the body
    // at payoff (mint-on-mint wave was invisible).
    drawPath(
        arm, shade,
        style = Stroke(width = x(11f), cap = StrokeCap.Round)
    )
    drawPath(
        arm, body,
        style = Stroke(width = x(9f), cap = StrokeCap.Round)
    )
    drawCircle(body, x(5.6f), pawLocal)
    drawCircle(
        Color.White.copy(alpha = 0.35f), x(2.2f),
        Offset(pawLocal.x - x(1.6f), pawLocal.y - y(1.8f))
    )
    }
}

private fun DrawScope.drawTail(
    kind: PetKind, accent: Color, shade: Color,
    pose: StoryPose457, d: Float
) {
    fun x(v: Float) = v * d
    fun y(v: Float) = v * d
    val sway = pose.tailDeg
    when (kind) {
        PetKind.PIKU -> {
            val root = Offset(x(18f), y(47f))
            rotate(-18f + sway, pivot = root) {
                drawOval(
                    accent,
                    topLeft = Offset(x(4f), y(42f)),
                    size = Size(x(15f), y(8f))
                )
            }
        }
        PetKind.NORI -> {
            val root = Offset(x(18f), y(46f))
            rotate(sway, pivot = root) {
                val fin = Path().apply {
                    moveTo(root.x, root.y)
                    quadraticBezierTo(
                        x(6f), y(36f), x(3f), y(44f))
                    quadraticBezierTo(
                        x(8f), y(48f), x(4f), y(55f))
                    quadraticBezierTo(
                        x(12f), y(54f), root.x, root.y)
                    close()
                }
                drawPath(fin, accent)
            }
        }
        PetKind.LULU -> {
            for (i in -1..1) {
                val root = Offset(x(18f), y(45f))
                rotate(i * 16f + sway * 0.8f, pivot = root) {
                    drawLine(
                        accent, root,
                        Offset(x(5f), y(40f + i * 3f)),
                        strokeWidth = x(5f), cap = StrokeCap.Round
                    )
                }
            }
        }
    }
    // Shade hint where tail meets body (contact, not sticker).
    drawCircle(shade.copy(alpha = 0.5f), x(4f), Offset(x(18f), y(46f)))
}

private fun DrawScope.drawStoryFace(
    kind: PetKind, pose: StoryPose457, elapsedMs: Long,
    ink: Color, accent: Color, d: Float
) {
    fun x(v: Float) = v * d
    fun y(v: Float) = v * d
    val expr = pose.expression
    val blink = PetLogic.blinkClosure(elapsedMs)
    val lid = maxOf(
        blink,
        when (expr) {
            StoryExpression457.SLEEPY -> 0.68f
            StoryExpression457.FOCUSED -> 0.15f
            StoryExpression457.EFFORT -> 0.18f
            StoryExpression457.WORRIED -> 0.14f
            StoryExpression457.CONTENT -> 0.42f
            else -> 0f
        }
    )
    val gazeX = pose.gazeX.coerceIn(-1f, 1f) * 3.2f
    val gazeY = pose.gazeY.coerceIn(-1f, 1f) * 2.0f +
        if (expr == StoryExpression457.SLEEPY) 1f else 0f
    val closedHappy = expr == StoryExpression457.HAPPY ||
        expr == StoryExpression457.CONTENT
    for (side in -1..1 step 2) {
        val cx = 32f + side * 8f + gazeX
        val cy = 19f + gazeY
        if (closedHappy) {
            // Proud payoff: closed happy arc eyes ^^.
            drawArc(
                ink, 185f, 170f, false,
                topLeft = Offset(x(cx - 4.2f), y(cy - 3.4f)),
                size = Size(x(8.4f), y(6.8f)),
                style = Stroke(width = x(2.8f), cap = StrokeCap.Round)
            )
            continue
        }
        val openH = maxOf(0.8f, 9.5f * (1f - lid))
        drawOval(
            ink,
            topLeft = Offset(x(cx - 3.6f), y(cy - openH / 2f)),
            size = Size(x(7.2f), y(openH))
        )
        if (lid < 0.8f) {
            drawCircle(
                Color.White, x(1.5f),
                Offset(x(cx - 1.3f), y(cy - openH * 0.24f))
            )
            drawCircle(
                Color.White.copy(alpha = 0.85f), x(0.8f),
                Offset(x(cx + 1.6f), y(cy + openH * 0.2f))
            )
        }
        // No angry brows, ever (v457 audit P0). Only a soft
        // worried arc, thin and translucent; determined-cute
        // work reads from gaze + lid + mouth, not brows.
        if (expr == StoryExpression457.WORRIED) drawLine(
            ink.copy(alpha = 0.5f),
            Offset(x(cx - 3.0f), y(11.4f - side * 1.4f)),
            Offset(x(cx + 3.0f), y(11.4f + side * 1.4f)),
            strokeWidth = x(1.6f), cap = StrokeCap.Round
        )
    }
    val mouthY = 27.5f
    if (kind == PetKind.LULU) {
        val open = expr == StoryExpression457.HAPPY ||
            expr == StoryExpression457.EFFORT
        val beak = Path().apply {
            moveTo(x(27.5f), y(mouthY - 1.6f))
            lineTo(x(36.5f), y(mouthY - 1.6f))
            lineTo(x(32f), y(mouthY + if (open) 5f else 3.6f))
            close()
        }
        drawPath(beak, accent)
        if (open) drawOval(
            Color(0xFFC85A28),
            topLeft = Offset(x(29.8f), y(mouthY + 0.6f)),
            size = Size(x(4.4f), y(3f))
        )
        return
    }
    when (expr) {
        StoryExpression457.HAPPY -> {
            drawOval(
                ink,
                topLeft = Offset(x(27.8f), y(mouthY - 2.0f)),
                size = Size(x(8.4f), y(7.2f))
            )
            drawOval(
                Color(0xFFFF8FAB),
                topLeft = Offset(x(29.2f), y(mouthY + 1.8f)),
                size = Size(x(5.6f), y(3.6f))
            )
        }
        StoryExpression457.EFFORT -> for (side in -1..1 step 2) {
            // Determined-cute effort puff: tiny ω, never the
            // shocked O mouth of v457.
            drawArc(
                ink, 10f, 160f, false,
                topLeft = Offset(
                    x(32f + side * 1.7f - 1.7f), y(mouthY - 0.6f)),
                size = Size(x(3.4f), y(3.0f)),
                style = Stroke(
                    width = x(2.1f), cap = StrokeCap.Round)
            )
        }
        StoryExpression457.DIZZY -> drawOval(
            ink,
            topLeft = Offset(x(30.6f), y(mouthY - 1.0f)),
            size = Size(x(2.8f), y(3.2f))
        )
        StoryExpression457.WORRIED -> drawArc(
            ink, 200f, 140f, false,
            topLeft = Offset(x(28.8f), y(mouthY + 0.6f)),
            size = Size(x(6.4f), y(4.6f)),
            style = Stroke(width = x(2.2f), cap = StrokeCap.Round)
        )
        StoryExpression457.SLEEPY -> drawCircle(
            ink, x(1.7f), Offset(x(32f), y(mouthY + 0.6f)),
            style = Stroke(width = x(1.8f))
        )
        StoryExpression457.CONTENT,
        StoryExpression457.CALM -> drawArc(
            ink, 20f, 140f, false,
            topLeft = Offset(x(28.8f), y(mouthY - 2.4f)),
            size = Size(x(6.4f), y(4.8f)),
            style = Stroke(width = x(2.2f), cap = StrokeCap.Round)
        )
        else -> for (side in -1..1 step 2) {
            drawArc(
                ink, 10f, 160f, false,
                topLeft = Offset(
                    x(32f + side * 1.9f - 1.9f), y(mouthY - 1f)),
                size = Size(x(3.8f), y(3.4f)),
                style = Stroke(
                    width = x(2f), cap = StrokeCap.Round)
            )
        }
    }
}

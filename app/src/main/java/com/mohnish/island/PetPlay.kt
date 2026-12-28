package com.mohnish.island

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.LocalDate
import java.time.LocalTime
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Living Island Pet card (v4.2.52): idle companion only.
 * No games, tabs, quests, shop, rooms, accessories, evolution
 * or guilt copy — this is a Dynamic Island, not a game.
 * Card: pet centre, name + mood, hearts, Feed and Pet only.
 * Lowest priority: any real card evicts this instantly.
 */

@Composable
fun PetHomeCard(
    petKind: PetKind,
    mood: PetMood,
    batteryPct: Int?,
    charging: Boolean,
    animate: Boolean = true,
    frameClockMs: Long? = null,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val bondTick by PetBondStore.bondTick.collectAsState()
    @Suppress("UNUSED_EXPRESSION") bondTick
    val bond = remember(bondTick) { Prefs.petBond }
    val name = Prefs.petName.ifBlank { petKind.displayName }
    val today = LocalDate.now()
    val festival = PetWorld.festival(
        today.year, today.monthValue, today.dayOfMonth
    )
    val greeting = festival?.greeting
        ?: PetWorld.moodWord(mood, LocalTime.now().hour)
    var expression by remember { mutableStateOf(PetExpression.NORMAL) }
    val squash = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(Unit) { PetBondStore.greet() }

    fun react(expr: PetExpression, chirp: PetChirp, action: PetAction) {
        expression = expr
        PetBondStore.interact(action)
        PetSound.play(context, chirp) // default OFF, silent/DND safe
        PetHaptics.play(context, chirp) // default ON, very light
        PetEventHub.post(PetEvent.TAP)
        scope.launch {
            squash.snapTo(0.22f)
            squash.animateTo(
                0f,
                spring(
                    dampingRatio = Spring.DampingRatioMediumBouncy,
                    stiffness = Spring.StiffnessMedium
                )
            )
            delay(900L)
            if (expression == expr) expression = PetExpression.NORMAL
        }
    }

    Row(
        modifier.fillMaxSize().padding(horizontal = 18.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        // Tap = boop: squash spring + hearts + light haptic.
        Box(
            Modifier.size(104.dp)
                .clip(RoundedCornerShape(28.dp))
                .clickable {
                    react(PetExpression.HEART, PetChirp.BOOP, PetAction.PET)
                },
            contentAlignment = Alignment.Center
        ) {
            PetCanvas(
                kind = petKind, mood = mood,
                animate = animate, frameClockMs = frameClockMs,
                modifier = Modifier.size(100.dp),
                colour = PetColour.fromName(Prefs.petColour),
                expression = expression,
                squash = squash.value
            )
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    name, color = Color.White, fontSize = 18.sp,
                    fontWeight = FontWeight.Bold, maxLines = 1,
                    softWrap = false
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    greeting,
                    color = Color.White.copy(alpha = 0.65f),
                    fontSize = 12.sp, maxLines = 1, softWrap = false
                )
            }
            Spacer(Modifier.height(5.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                PetHeartsRow(PetGrowth.heartFills(bond))
                if (batteryPct != null) {
                    Spacer(Modifier.width(10.dp))
                    Text(
                        IdleLogic.batteryText(batteryPct),
                        color = if (batteryPct < 20 && !charging)
                            Color(IdleLogic.COLOR_LOW_ARGB)
                        else Color.White.copy(alpha = 0.75f),
                        fontSize = 12.sp, fontWeight = FontWeight.SemiBold
                    )
                }
            }
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                PetCardButton("Feed") {
                    react(
                        PetExpression.HAPPY_EYES, PetChirp.EAT,
                        PetAction.FEED
                    )
                }
                PetCardButton("Pet") {
                    react(
                        PetExpression.HEART, PetChirp.BOOP,
                        PetAction.PET
                    )
                }
            }
        }
    }
}

@Composable
private fun PetCardButton(label: String, onClick: () -> Unit) {
    Box(
        Modifier.clip(RoundedCornerShape(16.dp))
            .background(Color.White.copy(alpha = 0.12f))
            .clickable(onClick = onClick)
            .padding(horizontal = 22.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center
    ) {
        // Labels never wrap.
        Text(
            label, color = Color.White, fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1, softWrap = false
        )
    }
}

@Composable
fun PetHeartsRow(fills: List<Float>, pulse: Boolean = false) {
    Canvas(Modifier.size(76.dp, 14.dp)) {
        val r = size.height * 0.42f
        for (i in 0 until PetGrowth.MAX_HEARTS) {
            val cx = r + i * (size.width - 2 * r) /
                maxOf(1, PetGrowth.MAX_HEARTS - 1)
            drawPetHeart(
                Offset(cx, size.height / 2f), r,
                Color.White.copy(alpha = 0.18f)
            )
            val fill = fills.getOrElse(i) { 0f }
            if (fill > 0f) {
                val left = cx - r * 1.5f
                with(drawContext.canvas) {
                    save()
                    clipRect(left, 0f, left + r * 3f * fill, size.height)
                    drawPetHeart(
                        Offset(cx, size.height / 2f), r,
                        Color(0xFFFF5C8A)
                    )
                    restore()
                }
            }
        }
    }
}

internal fun DrawScope.drawPetHeart(
    center: Offset, radius: Float, color: Color
) {
    val p = Path().apply {
        moveTo(center.x, center.y + radius * 0.95f)
        cubicTo(
            center.x - radius * 1.5f, center.y + radius * 0.05f,
            center.x - radius * 0.95f, center.y - radius * 1.05f,
            center.x, center.y - radius * 0.35f
        )
        cubicTo(
            center.x + radius * 0.95f, center.y - radius * 1.05f,
            center.x + radius * 1.5f, center.y + radius * 0.05f,
            center.x, center.y + radius * 0.95f
        )
        close()
    }
    drawPath(p, color)
}

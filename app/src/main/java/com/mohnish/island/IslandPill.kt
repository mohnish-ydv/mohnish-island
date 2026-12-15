package com.mohnish.island

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

private fun pillTextStyle(size: Float = 14f) = TextStyle(
    fontFamily = IslandFont,
    fontSize = size.sp,
    fontWeight = FontWeight.SemiBold,
    color = Color.White,
    fontFeatureSettings = "tnum"
)

/** Fixed 28dp left slot: every type shares one optical centre
 *  (14dp padding + 14dp half-slot = 28dp from the left edge). */
@Composable
private fun LeftSlot(content: @Composable () -> Unit) {
    Box(Modifier.size(28.dp), contentAlignment = Alignment.Center) { content() }
}

/**
 * Collapsed pill content at the uniform 136x41dp (user rule
 * v4.2.2): 14dp padding both sides all types, fixed left slot,
 * value right, camera in centre gap. Icon-only states centre the
 * single glyph instead of leaving an empty right side.
 */
@Composable
fun PillContent(card: CardData) {
    val iconOnly = (card.type == CardType.FLASHLIGHT && card.percent < 0) ||
        card.type == CardType.WIDGET
    if (iconOnly) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            GlyphIcon(
                if (card.type == CardType.WIDGET) Glyph.WIDGETS else Glyph.TORCH,
                Color.White, 20.dp
            )
        }
        return
    }
    Row(
        Modifier.fillMaxSize().padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        when (card.type) {
            CardType.MEDIA -> {
                LeftSlot {
                    if (card.artBitmap != null) {
                        Image(
                            card.artBitmap.asImageBitmap(), null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.size(28.dp).clip(CircleShape)
                        )
                    } else {
                        Box(
                            Modifier.size(28.dp).clip(CircleShape)
                                .background(Tokens.MediaLayer2),
                            contentAlignment = Alignment.Center
                        ) { GlyphIcon(Glyph.WAVE, Color.White, 15.dp) }
                    }
                }
                EqBars(playing = card.isPlaying)
            }
            CardType.CHARGING -> {
                // Bolt joins the 720ms Linear band transition.
                val boltColour by animateColorAsState(
                    targetValue = Color(ChargingColours.pillTintArgb(card.percent)),
                    animationSpec = tween(720, easing = LinearEasing),
                    label = "boltColour"
                )
                LeftSlot { GlyphIcon(Glyph.BOLT, boltColour, 17.dp) }
                Row(verticalAlignment = Alignment.Bottom) {
                    Text(
                        "${card.percent}",
                        style = pillTextStyle(15f).copy(
                            fontStyle = FontStyle.Italic,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = (-0.3).sp
                        )
                    )
                    Text(
                        "%",
                        style = pillTextStyle(11f).copy(
                            fontStyle = FontStyle.Italic,
                            fontWeight = FontWeight.Bold
                        ),
                        modifier = Modifier.padding(bottom = 1.dp)
                    )
                }
            }
            CardType.FLASHLIGHT -> {
                LeftSlot { GlyphIcon(Glyph.TORCH, Color.White, 20.dp) }
                Text("${card.percent}%", style = pillTextStyle())
            }
            CardType.CLOCK -> {
                val isTimer = card.extra["kind"] == "timer"
                // Live ticking digits in the pill too (D1/D2).
                var tick by remember(card.id) { mutableLongStateOf(0L) }
                LaunchedEffect(card.id) {
                    while (true) { delay(500); tick++ }
                }
                val live = remember(card, tick) { liveClockText(card) }
                LeftSlot {
                    GlyphIcon(
                        if (isTimer) Glyph.CLOCK else Glyph.TIMER,
                        if (isTimer) Color(0xFF64B5F6) else Color.White,
                        20.dp
                    )
                }
                RollingTimeText(
                    text = compactTime(live),
                    fontSize = 13.5f, compact = true
                )
            }
            CardType.VOICE -> {
                // Reference pill: waveform + time, no red dot.
                VoiceWaveMini(active = card.isOn)
                Box(Modifier.width(56.dp), contentAlignment = Alignment.CenterEnd) {
                    RollingTimeText(
                        text = card.timeText.ifBlank { card.subtitle }
                            .ifBlank { "00:00" },
                        fontSize = 14f, compact = true
                    )
                }
            }
            CardType.GRAVL -> {
                LeftSlot {
                    if (card.iconBitmap != null) {
                        Image(
                            card.iconBitmap.asImageBitmap(), null,
                            modifier = Modifier.size(28.dp).clip(CircleShape)
                        )
                    } else {
                        Box(
                            Modifier.size(28.dp).clip(CircleShape)
                                .background(card.accent),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                card.title.take(1).uppercase(), color = Color.White,
                                fontFamily = IslandFont, fontSize = 13.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
                Box(Modifier.size(8.dp).clip(CircleShape).background(card.accent))
            }
            CardType.SPORTS -> {
                LeftSlot { FlagChip(card.extra["flag1"] ?: "") }
                Text(
                    card.extra["score"] ?: card.title,
                    style = pillTextStyle(), maxLines = 1
                )
            }
            CardType.NAVIGATION -> {
                LeftSlot { GlyphIcon(Glyph.PIN, Color(0xFFEA4335), 20.dp) }
                Text(
                    card.title.substringBefore("·").trim().take(11),
                    style = pillTextStyle(13.5f), maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            CardType.PROGRESS -> {
                LeftSlot {
                    CurlyRing(
                        progress = card.progress,
                        size = 26.dp,
                        strokeDp = 2.2f,
                        active = card.percent in 0..99
                    )
                }
                Text(
                    if (card.percent >= 0) "${card.percent}%" else "…",
                    style = pillTextStyle()
                )
            }
            CardType.VOLUME -> {
                LeftSlot { GlyphIcon(Glyph.VOLUME, Color.White, 20.dp) }
                Text("${card.percent}%", style = pillTextStyle())
            }
            CardType.BRIGHTNESS -> {
                LeftSlot { GlyphIcon(Glyph.BRIGHTNESS, Color.White, 20.dp) }
                Text("${card.percent}%", style = pillTextStyle())
            }
            CardType.WIDGET -> {
                // Handled by iconOnly above; kept for exhaustiveness.
                LeftSlot { GlyphIcon(Glyph.WIDGETS, Color.White, 20.dp) }
            }
        }
    }
}

/** Small flag chip for the sports pill (initials fallback, flag colours). */
@Composable
fun FlagChip(code: String) {
    val colors = flagColors(code)
    Box(
        Modifier.size(width = 24.dp, height = 17.dp)
            .clip(RoundedCornerShape(3.dp))
            .background(
                androidx.compose.ui.graphics.Brush.verticalGradient(colors)
            ),
        contentAlignment = Alignment.Center
    ) {
        Text(
            code.uppercase().take(3), color = Color.White,
            fontFamily = IslandFont, fontSize = 8.sp, fontWeight = FontWeight.Bold,
            maxLines = 1
        )
    }
}

fun flagColors(code: String): List<Color> = when (code.uppercase()) {
    "AU", "AUS" -> listOf(Color(0xFF123A7A), Color(0xFF1B4F9C))
    "IN", "IND" -> listOf(Color(0xFFFF9933), Color(0xFFFFFFFF), Color(0xFF138808))
    "CSK" -> listOf(Color(0xFFF9CD05), Color(0xFFF5A800))
    "MI" -> listOf(Color(0xFF004BA0), Color(0xFF2A6FDB))
    "ENG" -> listOf(Color(0xFFFFFFFF), Color(0xFFCF081F))
    "NZ" -> listOf(Color(0xFF1A1A2E), Color(0xFF2A2A4A))
    "PAK" -> listOf(Color(0xFF01411C), Color(0xFF046A38))
    "SA" -> listOf(Color(0xFF007749), Color(0xFFFFB612))
    else -> listOf(Color(0xFF1C2B3A), Color(0xFF2A3F55))
}

private fun compactTime(time: String): String {
    val parts = time.split(":")
    return when {
        parts.size == 3 && parts[0] == "00" -> "${parts[1]}:${parts[2]}"
        time.isBlank() -> "00:00"
        else -> time
    }
}

/**
 * Capsule event pill content at uniform 136x41: icon left in the
 * fixed slot, label right with weight + ellipsis, auto-shrink
 * 13->11sp for long labels. Sound-profile: icon + check only.
 */
@Composable
fun CapsuleContent(capsule: CapsuleData) {
    Row(
        Modifier.fillMaxSize().padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (capsule.event.isSoundProfile) {
            LeftSlot { GlyphIcon(capsuleGlyph(capsule.event), Color.White, 20.dp) }
            Spacer(Modifier.weight(1f))
            GlyphIcon(Glyph.CHECK, Color.White, 20.dp)
        } else {
            LeftSlot {
                GlyphIcon(capsuleGlyph(capsule.event), capsule.event.color, 19.dp)
            }
            Spacer(Modifier.width(8.dp))
            Text(
                capsule.text, color = Color.White, fontFamily = IslandFont,
                fontSize = IslandGeometry.capsuleLabelSp(capsule.text).sp,
                fontWeight = FontWeight.SemiBold, maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
                textAlign = androidx.compose.ui.text.style.TextAlign.End
            )
        }
    }
}

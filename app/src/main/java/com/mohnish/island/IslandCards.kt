package com.mohnish.island

import android.app.RemoteInput
import android.content.Context
import android.content.Intent
import android.app.ActivityOptions
import android.app.PendingIntent
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animateIntAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.layout.offset
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

@Composable
private fun Modifier.noRippleClick(
    id: String = "card_tap", onClick: () -> Unit
): Modifier {
    val context = androidx.compose.ui.platform.LocalContext.current
    return this.clickable(
        interactionSource = remember { MutableInteractionSource() },
        indication = null
    ) {
        Actions.haptic(context)
        DiagLog.log(DiagLog.STATE, "button tap id=$id")
        onClick()
    }
}

private fun cardText(
    size: Float,
    weight: FontWeight = FontWeight.SemiBold,
    color: Color = Color.White,
    tabular: Boolean = false
) = TextStyle(
    fontFamily = IslandFont, fontSize = size.sp, fontWeight = weight, color = color,
    fontFeatureSettings = if (tabular) "tnum" else null
)

@Composable
fun CardShell(
    card: CardData,
    condensed: Boolean,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    Box(
        modifier.fillMaxWidth().height(cardHeightDp(card, condensed).dp)
            .clip(RoundedCornerShape(Tokens.CARD_RADIUS_DP.dp))
            .background(Tokens.CardBg)
    ) { content() }
}

@Composable
fun IslandCard(card: CardData, condensed: Boolean, isTop: Boolean) {
    when (card.type) {
        CardType.MEDIA -> MediaCard(card, condensed)
        CardType.CHARGING -> ChargingCard(card, condensed)
        CardType.FLASHLIGHT -> FlashlightCard(card)
        CardType.CLOCK -> ClockCard(card, condensed)
        CardType.VOICE -> VoiceCard(card, condensed)
        CardType.NAVIGATION -> NavigationCard(card, condensed)
        CardType.PROGRESS -> ProgressCard(card, condensed)
        CardType.SPORTS -> SportsCard(card, condensed)
        CardType.VOLUME -> VolumeCard(card)
        CardType.BRIGHTNESS -> BrightnessCard(card)
        CardType.GRAVL -> NotificationCard(card, condensed)
        CardType.WIDGET -> WidgetCard(card)
    }
}

// ---------------- Media ----------------
/**
 * Media card rebuilt v4.2.2 to FIX422-MEDIA-CARDS measured values:
 * 216dp full / 152 condensed, background = smooth 3-band artwork
 * gradient (never the bitmap — placeholder disc became a giant
 * pixelated target), 66dp r16 art, title 16 / artist 13.5, seek
 * amp 2.6 wavelength 42, prev/next 42, play 54 white 92%, EQ-bars
 * glyph right (not queue), paused desaturation. Seek/transport
 * wiring unchanged.
 */
@Composable
fun MediaCard(card: CardData, condensed: Boolean) {
    val context = LocalContext.current
    var ripple by remember { mutableFloatStateOf(0f) }
    var rippleKey by remember { mutableLongStateOf(0L) }
    val rippleAnim by animateFloatAsState(
        targetValue = ripple,
        animationSpec = tween(520, easing = FastOutSlowIn),
        label = "ripple"
    )
    LaunchedEffect(rippleKey) {
        if (rippleKey > 0) {
            ripple = 1f
            delay(540)
            ripple = 0f
        }
    }
    val bandColours = remember(card.artBitmap, card.isPlaying) {
        val art = card.artBitmap
        if (art == null) {
            MediaArtLogic.slateGradient.map { Color(it) }
        } else {
            try {
                val small = android.graphics.Bitmap.createScaledBitmap(art, 12, 12, true)
                val pixels = IntArray(12 * 12)
                small.getPixels(pixels, 0, 12, 0, 0, 12, 12)
                MediaArtLogic.bandColours(pixels, playing = card.isPlaying)
                    .map { Color(it) }
            } catch (e: Exception) {
                MediaArtLogic.slateGradient.map { Color(it) }
            }
        }
    }
    CardShell(card, condensed) {
        Box(
            Modifier.fillMaxSize().background(Brush.verticalGradient(bandColours))
        )
        // reference measurement white overlay 12% -> 4.5% -> 2.5%
        Box(
            Modifier.fillMaxSize().background(
                Brush.verticalGradient(
                    listOf(
                        Color.White.copy(alpha = 0.12f),
                        Color.White.copy(alpha = 0.045f),
                        Color.White.copy(alpha = 0.025f)
                    )
                )
            )
        )
        if (rippleAnim > 0f) {
            Canvas(Modifier.fillMaxSize()) {
                val centre = Offset(size.width / 2, size.height - 42.dp.toPx())
                drawCircle(
                    Color.White.copy(alpha = 0.22f * (1f - rippleAnim)),
                    radius = size.width * 1.0f * rippleAnim,
                    center = centre,
                    style = androidx.compose.ui.graphics.drawscope.Stroke(
                        width = 2.5.dp.toPx()
                    )
                )
            }
        }
        Column(
            Modifier.fillMaxSize().padding(
                start = if (condensed) 18.dp else 22.dp,
                end = if (condensed) 18.dp else 22.dp,
                top = if (condensed) 14.dp else 20.dp,
                bottom = if (condensed) 12.dp else 16.dp
            )
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.noRippleClick("music_open") {
                    MediaSource.openApp(context)
                }
            ) {
                if (card.artBitmap != null) {
                    Image(
                        bitmap = card.artBitmap.asImageBitmap(),
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        colorFilter = if (card.isPlaying) null else
                            androidx.compose.ui.graphics.ColorFilter.colorMatrix(
                                androidx.compose.ui.graphics.ColorMatrix().apply {
                                    setToSaturation(0.38f)
                                }
                            ),
                        modifier = Modifier
                            .size(if (condensed) 48.dp else 66.dp)
                            .clip(RoundedCornerShape(if (condensed) 13.dp else 16.dp))
                    )
                } else {
                    Box(
                        Modifier.size(if (condensed) 48.dp else 66.dp)
                            .clip(RoundedCornerShape(if (condensed) 13.dp else 16.dp))
                            .background(Color.White.copy(alpha = 0.14f)),
                        contentAlignment = Alignment.Center
                    ) { GlyphIcon(Glyph.MUSIC, Color.White, 28.dp) }
                }
                Spacer(Modifier.width(15.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        card.title,
                        style = cardText(
                            if (condensed) 15f else 16f, FontWeight.Bold
                        ).copy(letterSpacing = (-0.1).sp),
                        maxLines = 1, overflow = TextOverflow.Ellipsis
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        card.subtitle,
                        style = cardText(
                            if (condensed) 12.5f else 13.5f, FontWeight.Medium,
                            Color.White.copy(alpha = 0.72f)
                        ),
                        maxLines = 1, overflow = TextOverflow.Ellipsis
                    )
                }
            }
            Spacer(Modifier.height(8.dp))
            WavySlider(
                fraction = if (card.progress >= 0f) card.progress else 0f,
                active = card.isPlaying,
                amplitudeDp = 2.6f,
                wavelengthDp = 42f,
                onSeek = { MediaSource.seekFraction(it) }
            )
            if (!condensed) {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        formatMs(card.positionMs),
                        style = cardText(
                            12f, FontWeight.Medium,
                            Color.White.copy(alpha = 0.86f), tabular = true
                        )
                    )
                    Text(
                        "-" + formatMs(
                            (card.durationMs - card.positionMs).coerceAtLeast(0)
                        ),
                        style = cardText(
                            12f, FontWeight.Medium,
                            Color.White.copy(alpha = 0.76f), tabular = true
                        )
                    )
                }
            }
            Spacer(Modifier.weight(1f))
            Box(Modifier.fillMaxWidth()) {
                Row(
                    Modifier.align(Alignment.Center),
                    horizontalArrangement = Arrangement.spacedBy(18.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    CircleButton(
                        Glyph.PREV,
                        size = if (condensed) 38.dp else 42.dp,
                        glyphSize = 20.dp,
                        bg = Color.White.copy(alpha = 0.22f), id = "music_prev"
                    ) { MediaSource.previous() }
                    CircleButton(
                        if (card.isPlaying) Glyph.PAUSE else Glyph.PLAY,
                        size = if (condensed) 48.dp else 54.dp,
                        bg = Color.White.copy(alpha = 0.92f),
                        tint = Color.Black,
                        glyphSize = 24.dp, id = "music_play_pause"
                    ) {
                        rippleKey = System.currentTimeMillis()
                        MediaSource.playPause()
                    }
                    CircleButton(
                        Glyph.NEXT,
                        size = if (condensed) 38.dp else 42.dp,
                        glyphSize = 20.dp,
                        bg = Color.White.copy(alpha = 0.22f), id = "music_next"
                    ) { MediaSource.next() }
                }
                // EQ bars (reference), no circle; tap opens the app.
                Box(
                    Modifier.align(Alignment.CenterEnd).size(40.dp)
                        .noRippleClick("music_eq_open") {
                            MediaSource.openApp(context)
                        },
                    contentAlignment = Alignment.Center
                ) {
                    EqBars(
                        playing = card.isPlaying,
                        color = Color.White.copy(alpha = 0.85f)
                    )
                }
            }
        }
    }
}

// ---------------- Charging ----------------
@Composable
fun ChargingCard(card: CardData, condensed: Boolean) {
    val context = LocalContext.current
    val animatedPercent by animateIntAsState(
        targetValue = card.percent.coerceAtLeast(0),
        animationSpec = tween(700, easing = FastOutSlowIn),
        label = "chargePercent"
    )
    CardShell(card, condensed) {
        LiquidBackground(levelFraction = card.percent / 100f)
        if (condensed) {
            Row(
                Modifier.fillMaxSize().padding(horizontal = 20.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                GlyphIcon(Glyph.BOLT, Color.White, 22.dp)
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text("Charging", style = cardText(16f, FontWeight.Bold))
                    val stats = listOf(
                        card.extra["watts"]?.ifBlank { null } ?: "-- W",
                        card.extra["voltage"]?.ifBlank { null } ?: "-- V"
                    ).joinToString(" · ")
                    Text(
                        stats,
                        style = cardText(13f, FontWeight.Medium, Color.White.copy(alpha = 0.85f), tabular = true),
                        maxLines = 1, softWrap = false
                    )
                }
                Text(
                    "$animatedPercent%",
                    style = cardText(15f, FontWeight.Bold, tabular = true),
                    maxLines = 1, softWrap = false
                )
            }
        } else {
            Row(
                Modifier.fillMaxSize().padding(start = 22.dp, end = 20.dp, top = 18.dp, bottom = 20.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1.15f)) {
                    Text("Charging", style = cardText(16f, FontWeight.Bold))
                    Row(verticalAlignment = Alignment.Bottom) {
                        Text(
                            "$animatedPercent",
                            style = cardText(38f, FontWeight.Bold, tabular = true)
                                .copy(lineHeight = 40.sp)
                        )
                        Text(
                            "%", style = cardText(24f, FontWeight.Bold),
                            modifier = Modifier.padding(bottom = 4.dp)
                        )
                    }
                    val remain = when {
                        card.percent >= 100 -> "Fully charged"
                        else -> card.extra["remain"]?.ifBlank { null } ?: "Charging"
                    }
                    Text(
                        remain,
                        style = cardText(13.5f, FontWeight.Medium, Color.White.copy(alpha = 0.88f)),
                        maxLines = 1, softWrap = false
                    )
                }
                Box(
                    Modifier.width(1.dp).height(84.dp)
                        .background(Color.White.copy(alpha = 0.20f))
                )
                Spacer(Modifier.width(16.dp))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                    StatRow(Glyph.BOLT, card.extra["voltage"] ?: "", "-- V")
                    StatRow(Glyph.WATTS, card.extra["watts"] ?: "", "-- W")
                    StatRow(Glyph.THERMOMETER, card.extra["temp"] ?: "", "-- °C")
                }
                val powerIntent = Intent(Intent.ACTION_POWER_USAGE_SUMMARY)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                if (powerIntent.resolveActivity(context.packageManager) != null) {
                    CircleButton(
                        Glyph.CHEVRON_RIGHT, size = 44.dp,
                        bg = Color.White.copy(alpha = 0.14f), glyphSize = 18.dp,
                        id = "charging_power"
                    ) {
                        try {
                            context.startActivity(powerIntent)
                        } catch (e: Exception) {
                            DiagLog.log(
                                DiagLog.STATE,
                                "button charging_power FAILED ${e.javaClass.simpleName}"
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun StatRow(glyph: Glyph, value: String, placeholder: String = "--") {
    // Always three rows (reference shows "-- W" when watts unknown).
    Row(verticalAlignment = Alignment.CenterVertically) {
        GlyphIcon(glyph, Color.White, 18.dp)
        Spacer(Modifier.width(7.dp))
        Text(
            value.ifBlank { placeholder },
            style = cardText(14.5f, FontWeight.SemiBold, tabular = true),
            maxLines = 1, softWrap = false
        )
    }
}

// ---------------- Flashlight ----------------
@Composable
fun FlashlightCard(card: CardData) {
    val context = LocalContext.current
    val supported = card.extra["strengthSupported"] == "true"
    val sliderLive = card.extra["sliderInteractive"] != "false"
    CardShell(card, condensed = false) {
        Column(Modifier.fillMaxSize().padding(horizontal = 20.dp, vertical = 16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(
                        "Flashlight", style = cardText(18f, FontWeight.Bold),
                        maxLines = 1, softWrap = false
                    )
                    // Split Row: a layout spacer cannot collapse like
                    // the font space glyph did ("100%brightness").
                    if (card.isOn && supported && card.percent >= 0) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                "${card.percent}%",
                                style = cardText(
                                    13f, FontWeight.Medium,
                                    Color.White.copy(alpha = 0.78f),
                                    tabular = true
                                ),
                                maxLines = 1, softWrap = false
                            )
                            Spacer(Modifier.width(4.dp))
                            Text(
                                "brightness",
                                style = cardText(
                                    13f, FontWeight.Medium,
                                    Color.White.copy(alpha = 0.78f)
                                ),
                                maxLines = 1, softWrap = false
                            )
                        }
                    } else {
                        Text(
                            card.subtitle,
                            style = cardText(
                                13f, FontWeight.Medium,
                                Color.White.copy(alpha = 0.78f)
                            ),
                            maxLines = 1, softWrap = false
                        )
                    }
                }
                // Smooth circle power (reference frame), 46dp.
                CircleButton(
                    Glyph.POWER, size = 46.dp, id = "torch_power",
                    bg = if (card.isOn) Tokens.FlashRed else Tokens.FlashSlate,
                    glyphSize = 22.dp
                ) { FlashlightSource.toggle(context) }
            }
            Spacer(Modifier.height(18.dp))
            // Slider ends before the power button (reference).
            Box(Modifier.padding(end = 64.dp)) {
            if (sliderLive) {
                // Interactive while UNPROBED too: the drag runs the
                // route ladder; percent appears only once verified.
                WavySlider(
                    fraction = card.progress.coerceIn(0f, 1f),
                    active = card.isOn,
                    color = if (card.isOn) Color(0xFFD6E9FF)
                        else Color.White.copy(alpha = 0.60f),
                    wavePeriodMs = 1500,
                    amplitudeDp = 3.2f,
                    onSeek = { FlashlightSource.setBrightness(context, it) }
                )
            } else {
                // Honest NONE (ladder proven dead): straight, dimmed,
                // non-moving slider at full — no pretend percent.
                WavySlider(
                    fraction = 1f,
                    active = false,
                    color = Color.White.copy(alpha = 0.35f),
                    trackColor = Color.White.copy(alpha = 0.35f),
                    wavePeriodMs = 1500,
                    amplitudeDp = 3.2f,
                    onSeek = null
                )
            }
            }
        }
    }
}

// ---------------- Clock ----------------
@Composable
fun ClockCard(card: CardData, condensed: Boolean) {
    val context = LocalContext.current
    var tick by remember { mutableLongStateOf(0L) }
    LaunchedEffect(card.id) {
        while (true) { delay(500); tick++ }
    }
    // Preview local fake state: buttons must do something visible.
    var previewPaused by remember(card.id) { mutableStateOf(false) }
    var previewResetAt by remember(card.id) { mutableLongStateOf(0L) }
    val displayTime = remember(card, tick, previewPaused, previewResetAt) {
        if (card.isPreview && previewResetAt > 0L) {
            val sec = if (previewPaused) 0L
                else (System.currentTimeMillis() - previewResetAt) / 1000
            ClockFormat.hms(sec)
        } else liveClockText(card)
    }
    val isTimer = card.extra["kind"] == "timer"
    val kinds = card.actions.map {
        it to ActionMatch.classify(it.label, it.semanticAction)
    }
    fun actionOf(vararg kindsWanted: ActionMatch.Kind): CardAction? =
        kinds.firstOrNull { it.second in kindsWanted }?.first
    val pause = actionOf(ActionMatch.Kind.PAUSE, ActionMatch.Kind.RESUME)
    val lap = actionOf(ActionMatch.Kind.LAP)
    val reset = actionOf(ActionMatch.Kind.RESET)
    val addMinute = actionOf(ActionMatch.Kind.ADD_MINUTE)
    val stop = actionOf(
        ActionMatch.Kind.STOP, ActionMatch.Kind.DISMISS, ActionMatch.Kind.DELETE
    )
    val paused = if (card.isPreview) previewPaused
        else card.extra["paused"] == "true" ||
            ClockTimeLogic.isPaused(kinds.map { it.second })
    CardShell(card, condensed) {
        Box(Modifier.fillMaxSize().background(Color.Black))
        Row(
            Modifier.fillMaxSize().padding(horizontal = 20.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // Body tap opens Clock (reference behaviour).
            Column(
                Modifier.weight(1f).noRippleClick("clock_open") {
                    if (!card.isPreview) {
                        fireContentIntent(context, card, "clock_open")
                        IslandState.setExpanded(false)
                    }
                }
            ) {
                RollingTimeText(
                    text = if (isTimer) displayTime
                    else ClockFormat.normaliseHms(displayTime),
                    fontSize = 40f
                )
                Text(
                    card.labelText.ifBlank { card.subtitle },
                    style = cardText(
                        13f, FontWeight.SemiBold,
                        if (isTimer) Color(0xFF64B5F6)
                        else Color.White.copy(alpha = 0.65f)
                    ),
                    maxLines = 1, softWrap = false
                )
            }
            if (isTimer) {
                GlyphIcon(Glyph.CLOCK, Color(0xFF64B5F6), 26.dp)
                Spacer(Modifier.width(10.dp))
            }
            if (pause != null || card.isPreview) {
                CircleButton(
                    if (paused) Glyph.PLAY else Glyph.PAUSE,
                    size = 51.dp, bg = Color(0xFF2C3242), glyphSize = 22.dp,
                    id = "clock_pause_resume"
                ) {
                    if (card.isPreview) {
                        previewPaused = !previewPaused
                        if (!previewPaused && previewResetAt == 0L) {
                            previewResetAt = System.currentTimeMillis() - 33_000
                        }
                    } else if (pause != null) {
                        fireActionConfirmed(context, card, pause)
                    }
                }
                Spacer(Modifier.width(10.dp))
            }
            if (addMinute != null) {
                PillActionButton(
                    "+1 min", Modifier.width(74.dp), id = "clock_add_minute"
                ) { fireActionConfirmed(context, card, addMinute) }
                Spacer(Modifier.width(10.dp))
            }
            // Flag ONLY for a real Lap action; Reset gets stop glyph.
            if (lap != null) {
                CircleButton(
                    Glyph.FLAG, size = 51.dp, bg = Color(0xFFD6E2FF),
                    tint = Color(0xFF0F1A2D), glyphSize = 22.dp,
                    id = "clock_lap"
                ) { fireActionConfirmed(context, card, lap) }
                Spacer(Modifier.width(10.dp))
            } else if (reset != null || card.isPreview) {
                CircleButton(
                    Glyph.STOP, size = 51.dp, bg = Color(0xFFD6E2FF),
                    tint = Color(0xFF0F1A2D), glyphSize = 22.dp,
                    id = "clock_reset"
                ) {
                    if (card.isPreview) {
                        previewResetAt = System.currentTimeMillis()
                        previewPaused = false
                    } else if (reset != null) {
                        fireActionConfirmed(context, card, reset)
                    }
                }
                Spacer(Modifier.width(10.dp))
            }
            // X only when a real stop/dismiss action exists (or
            // preview): fires it unconditionally, card leaves only
            // when Clock confirms by removing/reposting. No pretend X.
            if (stop != null || card.isPreview) {
                CircleButton(
                    Glyph.CLOSE, size = 51.dp, bg = Color(0xFF3A2830),
                    glyphSize = 21.dp, id = "clock_stop"
                ) {
                    if (card.isPreview) {
                        IslandState.removeCard(card.id)
                    } else if (stop != null) {
                        fireActionConfirmed(context, card, stop)
                    }
                }
            }
        }
    }
}

/**
 * Per-digit roll-DOWN (reference measurement; SEGMENT direction was wrong):
 * new digit enters from above (-height/3), old exits below
 * (+height/3). Expanded: slide 120/100ms + fade 120/100ms.
 * Compact: slide 120/100ms + fade 80/60ms. No scale/blur.
 */
@Composable
fun RollingTimeText(text: String, fontSize: Float = 38f, compact: Boolean = false) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        text.forEachIndexed { index, ch ->
            if (ch.isDigit()) {
                RollingDigit(ch, index, fontSize, compact)
            } else {
                Text(
                    ch.toString(),
                    style = cardText(fontSize, FontWeight.Bold, tabular = true)
                        .copy(letterSpacing = (-0.5).sp),
                    maxLines = 1, softWrap = false
                )
            }
        }
    }
}

@Composable
private fun RollingDigit(ch: Char, position: Int, fontSize: Float, compact: Boolean) {
    val progress = remember(position) { Animatable(1f) }
    var previous by remember(position) { mutableStateOf<Char?>(null) }
    var exiting by remember(position) { mutableStateOf<Char?>(null) }
    LaunchedEffect(ch) {
        val prev = previous
        previous = ch
        if (prev != null && prev != ch) {
            exiting = prev
            progress.snapTo(0f)
            progress.animateTo(1f, tween(120, easing = FastOutSlowIn))
            exiting = null
        }
    }
    val p = progress.value
    val third = fontSize / 3f
    Box(Modifier.clipToBounds()) {
        // Exiting digit: slides down to +h/3 over 100ms (reference measurement exit slide;
        // enter slide stays 120ms), fades out (100/60ms).
        exiting?.let { old ->
            val exitSlide = (p * 120f / 100f).coerceIn(0f, 1f)
            val exitFade = if (compact) {
                1f - (p * 120f / 60f).coerceIn(0f, 1f)
            } else {
                1f - (p * 120f / 100f).coerceIn(0f, 1f)
            }
            Text(
                old.toString(),
                style = cardText(fontSize, FontWeight.Bold, tabular = true)
                    .copy(letterSpacing = (-0.5).sp),
                maxLines = 1, softWrap = false,
                modifier = Modifier
                    .offset(y = (exitSlide * third).dp)
                    .graphicsLayer { alpha = exitFade }
            )
        }
        // Entering digit: from -h/3, fades in (120/80ms).
        val enterFade = if (compact) {
            (p * 120f / 80f).coerceIn(0f, 1f)
        } else p
        Text(
            ch.toString(),
            style = cardText(fontSize, FontWeight.Bold, tabular = true)
                .copy(letterSpacing = (-0.5).sp),
            maxLines = 1, softWrap = false,
            modifier = Modifier
                .offset(y = (-(1f - p) * third).dp)
                .graphicsLayer { alpha = enterFade }
        )
    }
}

/** Live clock text via ClockTimeLogic; never blank (D1/D2). */
internal fun liveClockText(card: CardData): String =
    ClockTimeLogic.display(
        isTimer = card.extra["kind"] == "timer",
        showChronometer = card.extra["showChronometer"] == "true",
        countDown = card.extra["countDown"] == "true",
        whenMs = card.extra["when"]?.toLongOrNull() ?: 0L,
        pausedElapsedMs = card.extra["pausedElapsedMs"]?.toLongOrNull() ?: 0L,
        fallbackText = card.timeText.ifBlank { card.title },
        nowWallMs = System.currentTimeMillis()
    )

// ---------------- Voice recording ----------------
@Composable
fun VoiceCard(card: CardData, condensed: Boolean) {
    val context = LocalContext.current
    // reference measurement: NO pause/stop buttons in this card at all; time
    // left, 31-bar waveform fills the rest. Bg #050505 -> #19110B ->
    // #4B2D11, 1dp border white alpha 0.10.
    CardShell(card, condensed) {
        Box(
            Modifier.fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        listOf(Color(0xFF050505), Color(0xFF19110B), Color(0xFF4B2D11))
                    )
                )
                .border(
                    1.dp, Color.White.copy(alpha = 0.10f),
                    RoundedCornerShape(Tokens.CARD_RADIUS_DP.dp)
                )
        )
        Column(
            Modifier.fillMaxSize()
                .noRippleClick("voice_open") {
                    if (!card.isPreview) {
                        fireContentIntent(context, card, "voice_open")
                        IslandState.setExpanded(false)
                    }
                }
                .padding(
                    horizontal = if (condensed) 14.dp else 20.dp,
                    vertical = if (condensed) 9.dp else 15.dp
                )
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier.size(if (condensed) 6.dp else 7.dp)
                        .clip(CircleShape).background(Color(0xFFFF3B30))
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    card.title,
                    style = cardText(
                        if (condensed) 11f else 13f,
                        FontWeight.SemiBold, Color(0xFFFF6878)
                    ),
                    maxLines = 1, softWrap = false
                )
            }
            Spacer(Modifier.height(4.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier.width(if (condensed) 80.dp else 94.dp),
                    contentAlignment = Alignment.CenterStart
                ) {
                    RollingTimeText(
                        text = card.timeText.ifBlank { card.subtitle },
                        fontSize = if (condensed) 25f else 34f,
                        compact = condensed
                    )
                }
                Spacer(Modifier.width(10.dp))
                Box(Modifier.fillMaxWidth(0.62f)) {
                    RecordingWave(
                        active = card.isOn,
                        heightDp = if (condensed) 25f else 30f
                    )
                }
            }
        }
    }
}

// ---------------- Navigation ----------------
@Composable
fun NavigationCard(card: CardData, condensed: Boolean) {
    val context = LocalContext.current
    CardShell(card, condensed) {
        Column(Modifier.fillMaxSize().padding(horizontal = 20.dp, vertical = 16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (card.iconBitmap != null) {
                    Image(
                        card.iconBitmap.asImageBitmap(), null,
                        Modifier.size(30.dp).clip(CircleShape)
                            .background(Color.White).padding(3.dp)
                    )
                } else {
                    Box(
                        Modifier.size(30.dp).clip(CircleShape).background(Color.White),
                        contentAlignment = Alignment.Center
                    ) { GlyphIcon(Glyph.PIN, Color(0xFFEA4335), 19.dp) }
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f).noRippleClick("nav_open") {
                    if (card.isPreview) IslandState.removeCard(card.id)
                    else fireContentIntent(context, card, "nav_open")
                }) {
                    Text(
                        card.title, style = cardText(17f, FontWeight.Bold),
                        maxLines = 1, overflow = TextOverflow.Ellipsis
                    )
                    if (card.subtitle.isNotBlank()) {
                        Text(
                            card.subtitle,
                            style = cardText(13.5f, FontWeight.SemiBold, Color(0xFF64B5F6)),
                            maxLines = 1, overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                Spacer(Modifier.width(12.dp))
                // Turn-arrow in outlined circle (reference, P0).
                Box(
                    Modifier.size(44.dp).clip(CircleShape)
                        .border(
                            1.5.dp, Color(0xFF3B82F6).copy(alpha = 0.65f),
                            CircleShape
                        ),
                    contentAlignment = Alignment.Center
                ) { GlyphIcon(Glyph.NAV_ARROW, Color(0xFF64B5F6), 22.dp) }
            }
            if (!condensed) {
                Spacer(Modifier.height(14.dp))
                // 6dp straight progress with ring thumb (reference).
                Box(Modifier.fillMaxWidth().height(14.dp)) {
                    Box(
                        Modifier.fillMaxWidth().height(6.dp)
                            .align(Alignment.CenterStart)
                            .clip(RoundedCornerShape(50))
                            .background(Color.White.copy(alpha = 0.18f))
                    ) {
                        val frac = (if (card.progress >= 0f) card.progress
                            else 0f).coerceIn(0f, 1f)
                        Box(
                            Modifier.fillMaxWidth(frac).height(6.dp)
                                .clip(RoundedCornerShape(50))
                                .background(Color(0xFF3B82F6))
                        )
                    }
                    val frac = (if (card.progress >= 0f) card.progress
                        else 0f).coerceIn(0f, 1f)
                    BoxWithConstraints(Modifier.fillMaxSize()) {
                        Box(
                            Modifier.offset(x = (maxWidth - 14.dp) * frac)
                                .size(14.dp).clip(CircleShape)
                                .background(Color(0xFF3B82F6))
                                .border(2.5.dp, Color.White, CircleShape)
                        )
                    }
                }
                Spacer(Modifier.weight(1f))
                val exit = card.actions.firstOrNull {
                    ActionMatch.classify(it.label, it.semanticAction) ==
                        ActionMatch.Kind.EXIT
                }
                if (exit != null || card.isPreview) {
                    PillActionButton(
                        "Exit navigation", Modifier.fillMaxWidth(),
                        glyph = Glyph.CLOSE, id = "nav_exit", height = 52.dp
                    ) {
                        if (card.isPreview) IslandState.removeCard(card.id)
                        else if (exit != null) {
                            fireActionConfirmed(context, card, exit)
                        }
                    }
                }
            }
        }
    }
}

// ---------------- Progress (upload / download) ----------------
@Composable
fun ProgressCard(card: CardData, condensed: Boolean) {
    val animatedPercent by animateIntAsState(
        targetValue = card.percent.coerceAtLeast(0),
        animationSpec = tween(600, easing = FastOutSlowIn),
        label = "progressPercent"
    )
    CardShell(card, condensed) {
        Box(Modifier.fillMaxSize()) {
            // Curly wavy ring badge top-right (developer frames V2 0:42)
            CurlyRing(
                progress = card.progress,
                size = 46.dp,
                strokeDp = 2.5f,
                active = card.percent in 0..99,
                modifier = Modifier.align(Alignment.TopEnd)
                    .padding(end = 20.dp, top = 18.dp)
            )
            Row(
                Modifier.fillMaxSize().padding(horizontal = 20.dp, vertical = 16.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (card.iconBitmap != null) {
                    Image(
                        card.iconBitmap.asImageBitmap(), null,
                        Modifier.size(40.dp).clip(RoundedCornerShape(12.dp))
                    )
                    Spacer(Modifier.width(13.dp))
                }
                Column(Modifier.weight(1f)) {
                    Text(
                        card.title, style = cardText(14f, FontWeight.Bold),
                        maxLines = 1, overflow = TextOverflow.Ellipsis
                    )
                    if (card.subtitle.isNotBlank()) {
                        Spacer(Modifier.height(3.dp))
                        Text(
                            card.subtitle,
                            style = cardText(11.5f, FontWeight.Medium, Color.White.copy(alpha = 0.75f)),
                            maxLines = 1, overflow = TextOverflow.Ellipsis
                        )
                    }
                    Spacer(Modifier.height(12.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (card.percent >= 0) {
                            Text(
                                "$animatedPercent%",
                                style = cardText(18f, FontWeight.Bold, tabular = true)
                            )
                            Spacer(Modifier.width(14.dp))
                        }
                        Box(
                            Modifier.weight(1f).height(3.5.dp).clip(RoundedCornerShape(50))
                                .background(Color.White.copy(alpha = 0.16f))
                        ) {
                            val frac = if (card.progress >= 0f) card.progress else 0.3f
                            Box(
                                Modifier.fillMaxWidth(frac.coerceIn(0f, 1f)).height(3.5.dp)
                                    .clip(RoundedCornerShape(50))
                                    .background(Tokens.ProgressCyan)
                            )
                        }
                    }
                }
                Spacer(Modifier.width(58.dp))
            }
        }
    }
}

// ---------------- Sports / cricket ----------------
@Composable
fun SportsCard(card: CardData, condensed: Boolean) {
    val e = card.extra
    CardShell(card, condensed) {
        Box(
            Modifier.fillMaxSize().background(
                Brush.verticalGradient(listOf(Color(0xFF071728), Color(0xFF02060D)))
            )
        )
        if (condensed) {
            Row(
                Modifier.fillMaxSize().padding(horizontal = 20.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                FlagCircle(e["flag1"] ?: "", 40.dp)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        e["score"] ?: card.title,
                        style = cardText(22f, FontWeight.Bold, tabular = true)
                    )
                    Text(
                        "${e["team1"] ?: ""} vs ${e["team2"] ?: ""}",
                        style = cardText(12.5f, FontWeight.Medium, Color.White.copy(alpha = 0.7f))
                    )
                }
                LiveChip(e["status"] ?: "LIVE")
            }
            return@CardShell
        }
        Column(Modifier.fillMaxSize().padding(horizontal = 20.dp, vertical = 14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                GlyphIcon(Glyph.TROPHY, Color(0xFFF5B301), 17.dp)
                Spacer(Modifier.width(7.dp))
                Text(
                    e["league"] ?: card.title,
                    style = cardText(12f, FontWeight.Bold),
                    modifier = Modifier.weight(1f), maxLines = 1
                )
                LiveChip(e["status"] ?: "LIVE")
                if (!e["session"].isNullOrBlank()) {
                    Spacer(Modifier.width(8.dp))
                    Text(
                        e["session"]!!,
                        style = cardText(11f, FontWeight.Medium, Color.White.copy(alpha = 0.8f))
                    )
                }
            }
            Spacer(Modifier.height(12.dp))
            // Flags at sides, centre score (reference layout)
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Top
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.width(76.dp)
                ) {
                    FlagCircle(e["flag1"] ?: "", 48.dp)
                    Spacer(Modifier.height(5.dp))
                    Text(
                        e["team1"] ?: "", style = cardText(13f, FontWeight.Bold),
                        maxLines = 1, overflow = TextOverflow.Ellipsis
                    )
                }
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.weight(1f)
                ) {
                    Text(
                        e["score"] ?: "",
                        style = cardText(28f, FontWeight.Bold, tabular = true)
                            .copy(lineHeight = 34.sp),
                        maxLines = 1
                    )
                    if (!e["overs"].isNullOrBlank()) {
                        Text(
                            e["overs"]!!,
                            style = cardText(11f, FontWeight.Medium, Color.White.copy(alpha = 0.75f), tabular = true)
                        )
                    }
                    if (!e["score2"].isNullOrBlank()) {
                        Text(
                            e["score2"]!!,
                            style = cardText(12.5f, FontWeight.SemiBold, Color.White.copy(alpha = 0.6f), tabular = true)
                        )
                    }
                }
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.width(76.dp)
                ) {
                    FlagCircle(e["flag2"] ?: "", 48.dp)
                    Spacer(Modifier.height(5.dp))
                    Text(
                        e["team2"] ?: "", style = cardText(13f, FontWeight.Bold),
                        maxLines = 1, overflow = TextOverflow.Ellipsis
                    )
                }
            }
            Spacer(Modifier.height(10.dp))
            Box(Modifier.fillMaxWidth().height(1.dp).background(Color.White.copy(alpha = 0.12f)))
            Spacer(Modifier.height(10.dp))
            // BATTERS / BOWLER two columns
            Row(Modifier.fillMaxWidth()) {
                Column(Modifier.weight(1.3f)) {
                    Text(
                        "BATTERS",
                        style = cardText(10f, FontWeight.Bold, Color.White.copy(alpha = 0.55f))
                    )
                    Spacer(Modifier.height(4.dp))
                    (e["batters"] ?: "").lines().filter { it.isNotBlank() }.take(2).forEach {
                        Text(it, style = cardText(12.5f, FontWeight.Medium, tabular = true), maxLines = 1)
                    }
                }
                Box(
                    Modifier.width(1.dp).height(52.dp)
                        .background(Color.White.copy(alpha = 0.12f))
                )
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        "BOWLER",
                        style = cardText(10f, FontWeight.Bold, Color.White.copy(alpha = 0.55f))
                    )
                    Spacer(Modifier.height(4.dp))
                    (e["bowler"] ?: "").lines().filter { it.isNotBlank() }.take(2).forEach {
                        Text(it, style = cardText(12.5f, FontWeight.Medium, tabular = true), maxLines = 1)
                    }
                }
            }
            if (!e["lead"].isNullOrBlank()) {
                Spacer(Modifier.height(12.dp))
                Box(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(50))
                        .background(Tokens.CricketPanel)
                        .padding(horizontal = 18.dp, vertical = 11.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        e["lead"]!!,
                        style = cardText(13f, FontWeight.SemiBold, Tokens.CricketAccent),
                        maxLines = 1, textAlign = TextAlign.Center
                    )
                }
            }
            val timeline = (e["timeline"] ?: "").split("|").filter { it.isNotBlank() }
            if (timeline.size > 1) {
                Spacer(Modifier.height(10.dp))
                val pos = (e["timelinePos"]?.toIntOrNull() ?: 0)
                    .coerceIn(0, timeline.lastIndex)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    timeline.forEachIndexed { i, label ->
                        Text(
                            label,
                            style = cardText(
                                10.5f,
                                if (i == pos) FontWeight.Bold else FontWeight.Medium,
                                if (i == pos) Color.White else Color.White.copy(alpha = 0.55f)
                            )
                        )
                    }
                }
                Spacer(Modifier.height(5.dp))
                Canvas(Modifier.fillMaxWidth().height(14.dp)) {
                    val step = size.width / (timeline.size - 1)
                    drawLine(
                        Color.White.copy(alpha = 0.25f),
                        Offset(6.dp.toPx(), size.height / 2),
                        Offset(size.width - 6.dp.toPx(), size.height / 2),
                        strokeWidth = 2.5.dp.toPx(),
                        cap = androidx.compose.ui.graphics.StrokeCap.Round
                    )
                    drawLine(
                        Color(0xFF168BFF),
                        Offset(6.dp.toPx(), size.height / 2),
                        Offset(6.dp.toPx() + step * pos, size.height / 2),
                        strokeWidth = 2.5.dp.toPx(),
                        cap = androidx.compose.ui.graphics.StrokeCap.Round
                    )
                    timeline.indices.forEach { i ->
                        val cx = 6.dp.toPx() + step * i
                        if (i == pos) {
                            drawCircle(Color.White, 5.5.dp.toPx(), Offset(cx, size.height / 2))
                            drawCircle(Color(0xFF168BFF), 3.5.dp.toPx(), Offset(cx, size.height / 2))
                        } else {
                            drawCircle(
                                Color.White.copy(alpha = 0.5f), 3.5.dp.toPx(),
                                Offset(cx, size.height / 2),
                                style = androidx.compose.ui.graphics.drawscope.Stroke(1.6.dp.toPx())
                            )
                        }
                    }
                }
                if (!e["timelineLabel"].isNullOrBlank()) {
                    Text(
                        e["timelineLabel"]!!,
                        style = cardText(10f, FontWeight.Medium, Color.White.copy(alpha = 0.65f)),
                        modifier = Modifier.align(Alignment.CenterHorizontally)
                    )
                }
            }
            Spacer(Modifier.weight(1f))
            val sportsContext = LocalContext.current
            PillActionButton(
                "Open match", Modifier.fillMaxWidth(),
                glyph = Glyph.NORTH_EAST, id = "sports_open", height = 50.dp
            ) {
                if (card.isPreview) IslandState.setExpanded(false)
                else {
                    fireContentIntent(sportsContext, card, "sports_open")
                    IslandState.setExpanded(false)
                }
            }
        }
    }
}

@Composable
private fun LiveChip(status: String) {
    Row(
        Modifier.clip(RoundedCornerShape(50))
            .background(Color(0xFF168BFF).copy(alpha = 0.20f))
            .padding(horizontal = 8.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(Modifier.size(6.dp).clip(CircleShape).background(Tokens.CricketAccent))
        Spacer(Modifier.width(5.dp))
        Text(status, style = cardText(10.5f, FontWeight.Bold, Tokens.CricketAccent))
    }
}

@Composable
private fun FlagCircle(code: String, size: androidx.compose.ui.unit.Dp) {
    Box(
        Modifier.size(size).clip(CircleShape)
            .background(Brush.verticalGradient(flagColors(code))),
        contentAlignment = Alignment.Center
    ) {
        Text(
            code.uppercase().take(3), color = Color.White,
            fontFamily = IslandFont,
            fontSize = if (code.length > 2) 11.sp else 13.sp,
            fontWeight = FontWeight.Bold
        )
    }
}

// ---------------- Volume / Brightness ----------------
@Composable
fun VolumeCard(card: CardData) {
    val context = LocalContext.current
    val ringer = card.extra["ringer"]?.toIntOrNull() ?: 2
    val accent = when (ringer) {
        android.media.AudioManager.RINGER_MODE_VIBRATE -> Tokens.VibrateAmber
        android.media.AudioManager.RINGER_MODE_SILENT -> Tokens.SilentRed
        else -> Tokens.SoundBlue
    }
    CardShell(card, condensed = false) {
        Column(Modifier.fillMaxSize().padding(horizontal = 20.dp, vertical = 16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Volume", style = cardText(17f, FontWeight.Bold))
                    Text(
                        card.subtitle,
                        style = cardText(13.5f, FontWeight.Medium, Color.White.copy(alpha = 0.78f), tabular = true)
                    )
                }
                Row(
                    Modifier.clip(RoundedCornerShape(50))
                        .background(Color(0xFF1A2230)).padding(3.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    val silentCapable = Build.VERSION.SDK_INT < 35 ||
                        ShizukuHelper.isReady()
                    ClusterButton(
                        Glyph.SILENT,
                        ringer == android.media.AudioManager.RINGER_MODE_SILENT,
                        Tokens.SilentRed,
                        enabled = silentCapable,
                        id = "volume_silent"
                    ) {
                        VolumeSource.setRingerMode(context, android.media.AudioManager.RINGER_MODE_SILENT)
                        refreshVolumeLater(context)
                    }
                    ClusterButton(
                        Glyph.VIBRATE,
                        ringer == android.media.AudioManager.RINGER_MODE_VIBRATE,
                        Tokens.VibrateAmber
                    ) {
                        VolumeSource.setRingerMode(context, android.media.AudioManager.RINGER_MODE_VIBRATE)
                        refreshVolumeLater(context)
                    }
                    ClusterButton(
                        Glyph.VOLUME,
                        ringer == android.media.AudioManager.RINGER_MODE_NORMAL,
                        Tokens.SoundBlue
                    ) {
                        VolumeSource.setRingerMode(context, android.media.AudioManager.RINGER_MODE_NORMAL)
                        refreshVolumeLater(context)
                    }
                }
            }
            Spacer(Modifier.height(20.dp))
            WavySlider(
                fraction = card.progress.coerceIn(0f, 1f),
                active = false,
                color = accent,
                onSeek = { f ->
                    VolumeSource.setPercent(context, (f * 100).toInt())
                    IslandState.upsertCard(VolumeSource.card(context))
                }
            )
        }
    }
}

@Composable
private fun ClusterButton(
    glyph: Glyph, selected: Boolean, accent: Color,
    enabled: Boolean = true, id: String = "",
    onClick: () -> Unit
) {
    val context = LocalContext.current
    Box(
        Modifier.size(32.dp).clip(CircleShape)
            .background(
                if (selected) accent else Color(0xFF1C2534)
            )
            .then(
                if (enabled) Modifier.noRippleClick(
                    id.ifBlank { "cluster_${glyph.name}" }
                ) { onClick() }
                else Modifier.clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null
                ) {
                    DiagLog.log(
                        DiagLog.STATE,
                        "button tap id=${id.ifBlank { glyph.name }} disabled-capability"
                    )
                    Toast.makeText(
                        context, "Needs Shizuku for this", Toast.LENGTH_SHORT
                    ).show()
                }
            ),
        contentAlignment = Alignment.Center
    ) {
        GlyphIcon(
            glyph,
            if (enabled) Color.White else Color.White.copy(alpha = 0.35f),
            17.dp
        )
    }
}

private fun refreshVolumeLater(context: Context) {
    android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
        if (IslandState.state.value.sheet == CardType.VOLUME) {
            IslandState.upsertCard(VolumeSource.card(context))
        }
    }, 350)
}

@Composable
fun BrightnessCard(card: CardData) {
    val context = LocalContext.current
    val canWrite = android.provider.Settings.System.canWrite(context) ||
        ShizukuHelper.isReady()
    CardShell(card, condensed = false) {
        Column(Modifier.fillMaxSize().padding(horizontal = 20.dp, vertical = 16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Brightness", style = cardText(17f, FontWeight.Bold))
                    Text(
                        if (!canWrite) "Needs permission in Settings"
                        else if (card.isOn) "Adaptive brightness"
                        else "Manual brightness",
                        style = cardText(13.5f, FontWeight.Medium, Color.White.copy(alpha = 0.78f))
                    )
                }
                Row(
                    Modifier.clip(RoundedCornerShape(50))
                        .background(Color(0xFF1A2230)).padding(3.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    ClusterButton(
                        Glyph.BRIGHTNESS, !card.isOn, Tokens.SoundBlue,
                        enabled = canWrite, id = "brightness_manual"
                    ) {
                        BrightnessSource.setAdaptive(context, false)
                        IslandState.upsertCard(BrightnessSource.card(context))
                    }
                    ClusterButton(
                        Glyph.BRIGHTNESS_AUTO, card.isOn, Tokens.SoundBlue,
                        enabled = canWrite, id = "brightness_auto"
                    ) {
                        BrightnessSource.setAdaptive(context, true)
                        IslandState.upsertCard(BrightnessSource.card(context))
                    }
                }
            }
            Spacer(Modifier.height(20.dp))
            WavySlider(
                fraction = card.progress.coerceIn(0f, 1f),
                active = false,
                color = if (canWrite) Tokens.SoundBlue
                    else Color.White.copy(alpha = 0.35f),
                onSeek = if (canWrite) { f ->
                    BrightnessSource.setPercent(context, (f * 100).toInt())
                    IslandState.upsertCard(BrightnessSource.card(context))
                } else null
            )
        }
    }
}

// ---------------- Notification + inline reply ----------------
@Composable
fun NotificationCard(card: CardData, condensed: Boolean) {
    val context = LocalContext.current
    val replyAction = card.actions.firstOrNull { it.remoteInputKey != null }
    val otherActions = card.actions.filter { it.remoteInputKey == null }.take(3)
    Box(
        Modifier.fillMaxWidth().height(cardHeightDp(card, condensed).dp)
            .clip(RoundedCornerShape(Tokens.CARD_RADIUS_DP.dp))
            .background(Tokens.CardBg)
    ) {
        Column(Modifier.fillMaxSize().padding(horizontal = 18.dp, vertical = 14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Row(
                    Modifier.clip(RoundedCornerShape(50))
                        .background(Color(0xFF1E2634))
                        .padding(horizontal = 10.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (card.iconBitmap != null) {
                        Image(
                            card.iconBitmap.asImageBitmap(), null,
                            Modifier.size(16.dp).clip(CircleShape)
                        )
                    } else {
                        Box(Modifier.size(7.dp).clip(CircleShape).background(card.accent))
                    }
                    Spacer(Modifier.width(6.dp))
                    Text(
                        card.appName.ifBlank { "Notification" },
                        style = cardText(12f, FontWeight.SemiBold)
                    )
                }
                Spacer(Modifier.weight(1f))
                Text(
                    card.extra["time"] ?: "now",
                    style = cardText(12f, FontWeight.Medium, Color.White.copy(alpha = 0.75f))
                )
                Spacer(Modifier.width(8.dp))
                CircleButton(
                    Glyph.CHEVRON_DOWN, size = 28.dp, id = "notif_collapse",
                    bg = Color(0xFF232D3D), glyphSize = 15.dp
                ) { IslandState.setExpanded(false) }
            }
            Spacer(Modifier.height(12.dp))
            // Avatar left, sender + message stacked right (reference layout)
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.noRippleClick("notif_open") {
                    if (card.isPreview) IslandState.setExpanded(false)
                    else {
                        fireContentIntent(context, card, "notif_open")
                        IslandState.setExpanded(false)
                    }
                }
            ) {
                if (card.iconBitmap != null) {
                    Image(
                        card.iconBitmap.asImageBitmap(), null,
                        Modifier.size(40.dp).clip(CircleShape)
                    )
                } else {
                    Box(
                        Modifier.size(40.dp).clip(CircleShape).background(card.accent),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            card.title.take(1).uppercase(), color = Color.White,
                            fontFamily = IslandFont, fontWeight = FontWeight.Bold,
                            fontSize = 13.sp
                        )
                    }
                }
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        card.title, style = cardText(15.5f, FontWeight.Bold),
                        maxLines = 1, overflow = TextOverflow.Ellipsis
                    )
                    if (card.subtitle.isNotBlank()) {
                        Text(
                            card.subtitle,
                            style = cardText(
                                13.5f, FontWeight.Medium,
                                Color.White.copy(alpha = 0.92f)
                            ),
                            maxLines = if (condensed) 1 else 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
            val isCall = card.extra["call"] == "true"
            if (isCall) {
                // Dedicated answer/decline, semantic-matched, shown
                // even condensed; never removed before confirmation.
                val answer = card.actions.firstOrNull {
                    ActionMatch.classify(it.label, it.semanticAction) ==
                        ActionMatch.Kind.ANSWER
                }
                val decline = card.actions.firstOrNull {
                    ActionMatch.classify(it.label, it.semanticAction) ==
                        ActionMatch.Kind.DECLINE
                }
                if (answer != null || decline != null) {
                    Spacer(Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        if (decline != null) {
                            PillActionButton(
                                "Decline", Modifier.weight(1f),
                                glyph = Glyph.CLOSE,
                                bg = Color(0xFFD93025), id = "call_decline", height = 48.dp
                            ) { fireActionConfirmed(context, card, decline) }
                        }
                        if (answer != null) {
                            PillActionButton(
                                "Answer", Modifier.weight(1f),
                                glyph = Glyph.CALL,
                                bg = Color(0xFF1D873B), id = "call_answer", height = 48.dp
                            ) { fireActionConfirmed(context, card, answer) }
                        }
                    }
                }
            } else if (!condensed && otherActions.isNotEmpty()) {
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(22.dp)) {
                    otherActions.forEach { action ->
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.noRippleClick("notif_action") {
                                if (card.isPreview) {
                                    IslandState.removeCard(card.id)
                                } else {
                                    // No remove-before-confirm: the
                                    // listener removes the card when
                                    // the notification actually goes.
                                    fireAction(context, action, card.id)
                                }
                            }
                        ) {
                            Text(
                                action.label,
                                style = cardText(13.5f, FontWeight.SemiBold, card.accent)
                            )
                            Spacer(Modifier.width(5.dp))
                            GlyphIcon(
                                if (action.label.contains("mute", true)) Glyph.MUTE
                                else Glyph.READ,
                                card.accent, 14.dp
                            )
                        }
                    }
                }
            }
            if (!condensed && replyAction != null) {
                Spacer(Modifier.weight(1f))
                InlineReplyField(card, replyAction)
            }
        }
    }
}

@Composable
private fun InlineReplyField(card: CardData, action: CardAction) {
    val context = LocalContext.current
    var text by remember { mutableStateOf("") }
    val focusRequester = remember { FocusRequester() }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier.weight(1f).height(44.dp).clip(RoundedCornerShape(22.dp))
                .background(Color(0xFF1A2436))
                .padding(horizontal = 14.dp)
                .noRippleClick("reply_field") {
                    // Tapping the field enters reply mode (focusable window
                    // + keyboard relocation), then requests focus.
                    IslandState.setReplyCard(card.id)
                    try { focusRequester.requestFocus() } catch (e: Exception) { /* ignore */ }
                },
            contentAlignment = Alignment.CenterStart
        ) {
            if (text.isEmpty()) {
                Text(
                    action.remoteInputLabel?.takeIf { it.isNotBlank() } ?: "Message…",
                    style = cardText(14f, FontWeight.Medium, Color.White.copy(alpha = 0.45f))
                )
            }
            BasicTextField(
                value = text,
                onValueChange = { text = it },
                textStyle = cardText(14f, FontWeight.Medium),
                cursorBrush = SolidColor(card.accent),
                modifier = Modifier.fillMaxWidth()
                    .focusRequester(focusRequester)
                    .onFocusChanged {
                        if (it.isFocused) IslandState.setReplyCard(card.id)
                    }
            )
        }
        Spacer(Modifier.width(9.dp))
        CircleButton(
            Glyph.SEND, size = 40.dp,
            bg = if (text.isNotBlank()) card.accent else Color(0xFF2A3446),
            glyphSize = 17.dp, id = "reply_send"
        ) {
            if (text.isNotBlank()) {
                if (card.isPreview) {
                    IslandState.setReplyCard(null)
                    IslandState.removeCard(card.id)
                } else if (sendReply(context, action, text, card.id)) {
                    text = ""
                    IslandState.setReplyCard(null)
                    // Card leaves when the notification updates/is
                    // removed — not on our say-so.
                } else {
                    Toast.makeText(
                        context, "Reply could not be sent", Toast.LENGTH_SHORT
                    ).show()
                }
            }
        }
    }
}

fun sendReply(
    context: Context, action: CardAction, text: String, cardId: String = ""
): Boolean {
    val pending = action.pendingIntent
    val key = action.remoteInputKey
    if (pending == null || key == null) {
        DiagLog.log(
            DiagLog.STATE,
            "reply send FAILED null pendingIntent/key card=${DiagLog.idHash(cardId)}"
        )
        return false
    }
    return try {
        val intent = Intent()
        val bundle = Bundle()
        bundle.putCharSequence(key, text)
        RemoteInput.addResultsToIntent(
            arrayOf(RemoteInput.Builder(key).build()), intent, bundle
        )
        pending.send(
            context, 0, intent,
            { _, _, resultCode, _, _ ->
                DiagLog.log(
                    DiagLog.STATE,
                    "reply send result=$resultCode card=${DiagLog.idHash(cardId)}"
                )
            },
            Handler(Looper.getMainLooper()),
            null, balOptions()
        )
        DiagLog.log(
            DiagLog.STATE,
            "reply send fired card=${DiagLog.idHash(cardId)}"
        )
        true
    } catch (e: Exception) {
        DiagLog.log(
            DiagLog.STATE,
            "reply send FAILED ${e.javaClass.simpleName}: ${e.message}"
        )
        false
    }
}

/** BAL opt-in so activity PendingIntents sent from the background
 *  overlay are not silently dropped (Android 14+). */
private fun balOptions(): Bundle? = try {
    if (Build.VERSION.SDK_INT >= 34) {
        ActivityOptions.makeBasic()
            .setPendingIntentBackgroundActivityStartMode(
                ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED
            ).toBundle()
    } else null
} catch (e: Exception) { null }

/**
 * Fire a notification action and REPORT: label, null-PI, exception
 * and OnFinished result all logged. Returns true iff send() was
 * accepted (not proof the app acted — see confirmation watchdog).
 */
fun fireAction(
    context: Context, action: CardAction, cardId: String = ""
): Boolean {
    val pending = action.pendingIntent
    if (pending == null) {
        DiagLog.log(
            DiagLog.STATE,
            "fireAction FAILED null pendingIntent label=${action.label} " +
                "card=${DiagLog.idHash(cardId)}"
        )
        return false
    }
    return try {
        pending.send(
            context, 0, null,
            { _, _, resultCode, _, _ ->
                DiagLog.log(
                    DiagLog.STATE,
                    "fireAction result=$resultCode label=${action.label} " +
                        "card=${DiagLog.idHash(cardId)}"
                )
            },
            Handler(Looper.getMainLooper()),
            null, balOptions()
        )
        DiagLog.log(
            DiagLog.STATE,
            "fireAction fired label=${action.label} " +
                "semantic=${action.semanticAction} card=${DiagLog.idHash(cardId)}"
        )
        true
    } catch (e: Exception) {
        DiagLog.log(
            DiagLog.STATE,
            "fireAction FAILED label=${action.label} " +
                "${e.javaClass.simpleName}: ${e.message}"
        )
        false
    }
}

fun fireContentIntent(context: Context, card: CardData, id: String): Boolean {
    val pending = card.contentIntent
    if (pending == null) {
        DiagLog.log(
            DiagLog.STATE,
            "contentIntent FAILED null id=$id card=${DiagLog.idHash(card.id)}"
        )
        // Fall back to launching the app package directly.
        val pkg = card.packageName
        if (pkg.isNotBlank()) {
            val intent = context.packageManager.getLaunchIntentForPackage(pkg)
            if (intent != null) {
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                return try {
                    context.startActivity(intent)
                    DiagLog.log(DiagLog.STATE, "contentIntent fallback launch pkg=$pkg")
                    true
                } catch (e: Exception) { false }
            }
        }
        return false
    }
    return try {
        pending.send(context, 0, null, null, null, null, balOptions())
        DiagLog.log(
            DiagLog.STATE,
            "contentIntent fired id=$id card=${DiagLog.idHash(card.id)}"
        )
        true
    } catch (e: Exception) {
        DiagLog.log(
            DiagLog.STATE,
            "contentIntent FAILED id=$id ${e.javaClass.simpleName}: ${e.message}"
        )
        false
    }
}

/**
 * Fire + confirmation watchdog: expect the listener repost/removal
 * within 1.5s. If the card is unchanged, log it, tell the user
 * honestly and open the app — never pretend it worked, never
 * remove the card ourselves.
 */
fun fireActionConfirmed(context: Context, card: CardData, action: CardAction) {
    val before = card.actions.map { it.label } to card.extra["paused"]
    val sent = fireAction(context, action, card.id)
    if (!sent) {
        Toast.makeText(
            context, "Could not control ${card.appName.ifBlank { "app" }}",
            Toast.LENGTH_SHORT
        ).show()
        return
    }
    Handler(Looper.getMainLooper()).postDelayed({
        val now = IslandState.state.value.cards.firstOrNull { it.id == card.id }
        val unchanged = now != null &&
            (now.actions.map { it.label } to now.extra["paused"]) == before &&
            now.updatedAt == card.updatedAt
        DiagLog.log(
            DiagLog.STATE,
            "fireAction confirm label=${action.label} " +
                "card=${DiagLog.idHash(card.id)} unchanged=$unchanged " +
                "present=${now != null}"
        )
        if (unchanged) {
            Toast.makeText(
                context,
                "Couldn't control ${card.appName.ifBlank { "app" }} — opening it",
                Toast.LENGTH_SHORT
            ).show()
            fireContentIntent(context, card, "confirm_fallback")
        }
    }, 1500)
}

// ---------------- Widget ----------------
@Composable
fun WidgetCard(card: CardData) {
    val context = LocalContext.current
    CardShell(card, condensed = false) {
        val widgetId = Prefs.selectedWidgetId
        if (widgetId == 0) {
            Column(
                Modifier.fillMaxSize().padding(20.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                Text("No Widget Selected", style = cardText(18f, FontWeight.Bold))
                Spacer(Modifier.height(12.dp))
                PillActionButton("Select Widget", Modifier.width(180.dp)) {
                    context.startActivity(
                        Intent(context, WidgetConfigActivity::class.java)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    )
                }
            }
        } else {
            androidx.compose.ui.viewinterop.AndroidView(
                factory = { ctx -> WidgetHost.createView(ctx, widgetId) },
                modifier = Modifier.fillMaxSize().padding(8.dp)
            )
        }
    }
}

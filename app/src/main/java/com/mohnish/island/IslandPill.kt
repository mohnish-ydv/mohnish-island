package com.mohnish.island

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateIntAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.LocalContext
import kotlin.math.pow
import kotlin.math.sin
import androidx.compose.foundation.Image
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.geometry.Offset
import androidx.compose.runtime.withFrameMillis
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.ui.layout.layout
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay


/**
 * J2 pill/quick-alert motion (v4.2.43, best-of-all: Apple spring
 * staging + Material emphasized easing + Dynamic-Motion fluid
 * settle). Entrance spring + preset transform come from
 * IslandMotion (J1); icon/text/mark staging constants below
 * are the pill-content extension of that table.
 * Shell geometry (136x41, grow/swipe/drag) stays in
 * OverlayController; this layer owns CONTENT motion only, read
 * in graphicsLayer (layer phase) so entrance frames never
 * recompose the pill subtree.
 */
object PillMotion {
    // Spring specs (damping, stiffness), Smooth preset base.
    const val VALUE_POP_DAMPING = 0.70f
    const val VALUE_POP_STIFFNESS = 620f
    const val GLIDE_DAMPING = 1.00f
    const val GLIDE_STIFFNESS = 240f
    const val RING_GLIDE_STIFFNESS = 120f
    const val COLOUR_DAMPING = 1.00f
    const val COLOUR_STIFFNESS = 180f
    // Staging inside one entrance progress 0..1: icon leads,
    // value/text follows (Apple DI grammar), never together.
    const val ICON_STAGE_END = 0.62f
    const val TEXT_STAGE_START = 0.22f
    const val TEXT_STAGE_END = 1.0f
    // Capsule mark lands after the icon gesture, not at t=0.
    const val MARK_DELAY_FRACTION = 0.38f
    const val MARK_WINDOW_MS = 300L
    const val CALL_PULSE_PERIOD_MS = 1_150
}

object PillMotionLogic {
    /** Preset-adjusted (damping, stiffness): Snappy faster and
     *  calmer, Bouncy looser; Smooth is the authored base. */
    fun adjusted(
        damping: Float, stiffness: Float, presetName: String?
    ): Pair<Float, Float> = when (presetName) {
        // Same whole-table transform as IslandMotion.tokens.
        "Snappy" -> (damping + 0.05f).coerceAtMost(1f) to
            stiffness * 1.5f
        "Bouncy" -> (damping - 0.13f).coerceAtLeast(0.68f) to
            stiffness * 0.92f
        else -> damping to stiffness
    }

    fun staged(p: Float, start: Float, end: Float): Float {
        if (end <= start) return if (p >= end) 1f else 0f
        return ((p - start) / (end - start)).coerceIn(0f, 1f)
    }

    /** Mild overshoot ease (back-out, c=1.2): lands, breathes
     *  ~3% past, settles. No cartoon bounce. */
    fun easeOutBackMild(t: Float): Float {
        val x = t.coerceIn(0f, 1f) - 1f
        val c = 1.2f
        return 1f + (c + 1f) * x * x * x + c * x * x
    }

    fun easeOutQuint(t: Float): Float {
        val x = 1f - t.coerceIn(0f, 1f)
        return 1f - x * x * x * x * x
    }

    fun easeOutExpo(t: Float): Float {
        val x = t.coerceIn(0f, 1f)
        return if (x >= 1f) 1f else 1f - 2f.pow(-10f * x)
    }

    /** Icon-slot transform from entrance progress. */
    fun iconAlpha(p: Float): Float =
        easeOutQuint(staged(p, 0f, PillMotion.ICON_STAGE_END))
    fun iconScale(p: Float): Float =
        0.72f + 0.28f * easeOutBackMild(
            staged(p, 0f, PillMotion.ICON_STAGE_END)
        )
    fun iconShiftYDp(p: Float): Float =
        3.5f * (1f - easeOutQuint(
            staged(p, 0f, PillMotion.ICON_STAGE_END)
        ))

    /** Value/text-slot transform: fade + slide from centre gap. */
    fun textAlpha(p: Float): Float = easeOutQuint(
        staged(p, PillMotion.TEXT_STAGE_START, PillMotion.TEXT_STAGE_END)
    )
    fun textShiftXDp(p: Float): Float =
        -5f * (1f - easeOutQuint(
            staged(p, PillMotion.TEXT_STAGE_START, PillMotion.TEXT_STAGE_END)
        ))
    fun textScale(p: Float): Float =
        0.94f + 0.06f * easeOutBackMild(
            staged(p, PillMotion.TEXT_STAGE_START, PillMotion.TEXT_STAGE_END)
        )

    /** Capsule content tied to shell grow: invisible while the
     *  shell is a notch dot, full once it is ~80% grown. */
    fun growAlpha(grow: Float): Float =
        easeOutQuint(staged(grow, 0.25f, 0.85f))
    fun growScale(grow: Float): Float =
        0.86f + 0.14f * easeOutBackMild(staged(grow, 0.1f, 1f))

    /** Mark (check/cross/value) progress: delayed spring pop. */
    fun markProgress(elapsedMs: Long, iconDurationMs: Long): Float {
        val delay = (iconDurationMs *
            PillMotion.MARK_DELAY_FRACTION).toLong()
        return staged(
            (elapsedMs - delay).toFloat(),
            0f, PillMotion.MARK_WINDOW_MS.toFloat()
        )
    }
    fun markScale(p: Float): Float =
        0.40f + 0.60f * easeOutBackMild(p)
    fun markAlpha(p: Float): Float = easeOutQuint(p)
    fun markRotationDeg(p: Float): Float =
        -16f * (1f - easeOutQuint(p))

    /** Front-load capsule icon timelines: gesture lands by ~65%
     *  of the window, last third is settle (was smoothstep over
     *  the full 1.1s = slow-motion feel). Monotonic, 0/1 exact. */
    fun iconProgress(p: Float): Float {
        val x = p.coerceIn(0f, 1f)
        return (0.72f * easeOutQuint(x) + 0.28f * x)
            .coerceIn(0f, 1f)
    }

    /** Incoming-call pulse ring: phase 0..1 -> (scale, alpha). */
    fun callPulse(phase: Float): Pair<Float, Float> {
        val x = phase.coerceIn(0f, 1f)
        return (1f + 0.55f * easeOutQuint(x)) to
            (0.45f * (1f - x) * (1f - x))
    }
    fun callGlyphScale(phase: Float): Float =
        1f + 0.07f * sin(phase.coerceIn(0f, 1f) *
            2f * Math.PI.toFloat())

    /** Value-change pop scale from its spring progress. */
    fun valuePopScale(p: Float): Float =
        1f + 0.10f * (1f - easeOutBackMild(p))
}

@Composable
internal fun rememberReduceMotion(): Boolean {
    val context = LocalContext.current
    return remember {
        try {
            android.provider.Settings.Global.getFloat(
                context.contentResolver,
                android.provider.Settings.Global
                    .ANIMATOR_DURATION_SCALE, 1f
            ) == 0f
        } catch (e: Exception) { false }
    }
}

/** Entrance progress for one pill identity; layer-phase read. */
@Composable
internal fun rememberPillEntrance(identity: String): Animatable<Float, *> {
    val reduce = rememberReduceMotion()
    val progress = remember(identity) {
        Animatable(if (reduce) 1f else 0f)
    }
    LaunchedEffect(identity) {
        if (reduce) { progress.snapTo(1f); return@LaunchedEffect }
        val arrival = IslandMotion.tokens(
            AnimPresetLogic.fromName(Prefs.animationPreset)
        ).arrival
        val (d, k) = arrival.damping to arrival.stiffness
        progress.animateTo(
            1f, spring(dampingRatio = d, stiffness = k,
                visibilityThreshold = 0.001f)
        )
    }
    return progress
}

internal fun Modifier.pillIconEntrance(
    progress: Animatable<Float, *>
): Modifier = graphicsLayer {
    val p = progress.value
    alpha = PillMotionLogic.iconAlpha(p)
    val sc = PillMotionLogic.iconScale(p)
    scaleX = sc; scaleY = sc
    translationY = PillMotionLogic.iconShiftYDp(p).dp.toPx()
}

internal fun Modifier.pillTextEntrance(
    progress: Animatable<Float, *>
): Modifier = graphicsLayer {
    val p = progress.value
    alpha = PillMotionLogic.textAlpha(p)
    val sc = PillMotionLogic.textScale(p)
    scaleX = sc; scaleY = sc
    translationX = PillMotionLogic.textShiftXDp(p).dp.toPx()
}

/** Pop on value change (volume %, torch %, label…): first
 *  composition is still, later changes spring 1.10 -> 1. */
@Composable
internal fun ValuePop(value: String, content: @Composable () -> Unit) {
    val reduce = rememberReduceMotion()
    val progress = remember { Animatable(1f) }
    var first by remember { mutableStateOf(true) }
    LaunchedEffect(value) {
        if (first) { first = false; return@LaunchedEffect }
        if (reduce) return@LaunchedEffect
        val (d, k) = PillMotionLogic.adjusted(
            PillMotion.VALUE_POP_DAMPING,
            PillMotion.VALUE_POP_STIFFNESS, Prefs.animationPreset
        )
        progress.snapTo(0f)
        progress.animateTo(
            1f, spring(dampingRatio = d, stiffness = k,
                visibilityThreshold = 0.001f)
        )
    }
    Box(Modifier.graphicsLayer {
        val sc = PillMotionLogic.valuePopScale(progress.value)
        scaleX = sc; scaleY = sc
        alpha = 0.55f + 0.45f * progress.value
    }) { content() }
}

/** Timer font that always fits the notch-aware right slot,
 *  even with a large system font scale (v4.2.21 clip fix). */
@Composable
private fun pillTimeFontSp(
    layout: PillCutoutLogic.Layout, charCount: Int
): Float {
    val fontScale = LocalDensity.current.fontScale
    val fitted = PillCutoutLogic.timeFontSp(
        layout.rightTextMaxWidthDp, charCount
    )
    return (fitted / fontScale.coerceAtLeast(1f)).coerceAtLeast(6f)
}

@Composable
private fun pillTextStyle(size: Float = 14f): TextStyle {
    val resolved = LocalAlertColours.current
    return TextStyle(
        fontFamily = IslandFont,
        fontSize = size.sp,
        fontWeight = FontWeight.SemiBold,
        color = if (resolved != null) {
            Color.White.dimForPureBlack(resolved)
        } else Color.White,
        fontFeatureSettings = "tnum"
    )
}

/** Fixed 28dp left slot: every type shares one optical centre
 *  (14dp padding + 14dp half-slot = 28dp from the left edge). */
@Composable
private fun LeftSlot(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    Box(
        Modifier.size(28.dp).then(modifier),
        contentAlignment = Alignment.Center
    ) { content() }
}

/** Fixed 56dp right slot (FIX424-PILL-SIZE §5.3): text values
 *  right-aligned, icon marks centred — same centre x every type. */
@Composable
private fun RightSlot(
    centred: Boolean = false,
    layout: PillCutoutLogic.Layout? = null,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    // Right text capped so it never slides under the camera;
    // centred marks right-align if a wide cutout reaches them.
    val alignEnd = !centred ||
        (layout?.rightMarkRightAligned == true)
    // QA v4.2.6: width(56) followed by widthIn(max<56) is coerced
    // back to 56 by Compose constraints — the cap never applied
    // and right text could slide under the camera. Size directly.
    val slotWidthDp = if (!centred && layout != null) {
        minOf(56f, layout.rightTextMaxWidthDp)
    } else 56f
    Box(
        Modifier.width(slotWidthDp.dp).clipToBounds().then(modifier),
        contentAlignment = if (alignEnd) Alignment.CenterEnd
        else Alignment.Center
    ) { content() }
}

/** Default layout (synthetic centre notch) for previews/settings. */
fun defaultPillLayout(): PillCutoutLogic.Layout =
    PillCutoutLogic.layout(
        pillWidthDp = 136f, pillHeightDp = 41f,
        pillLeftScreenDp = 112f, pillTopScreenDp = 0f,
        cutoutsScreenDp = listOf(
            PillCutoutLogic.syntheticRect(360f, 24f)
        ),
        requestedShiftDp = 0f
    )

/**
 * v4.2.49 idle pill, self-ticking: the coordinator publishes
 * ONE stable synthetic snapshot (id="idle") and never
 * re-upserts it per minute, so time/battery freshness lives
 * here — a minute-aligned [LaunchedEffect] for the clock and
 * the sticky ACTION_BATTERY_CHANGED intent re-read on the
 * same tick (plus power connect/disconnect via the tick's
 * charging flag). Sides the snapshot hid (blank timeText /
 * percent -1, e.g. pet-only home) stay hidden: ticking only
 * refreshes values the coordinator chose to show. The loop
 * dies with composition (preemption / screen off), so a
 * hidden idle pill costs nothing.
 */
@Composable
private fun IdlePillLive(
    card: CardData,
    layout: PillCutoutLogic.Layout
) {
    val context = LocalContext.current
    // v4.2.50 fix: snapshot card carries percent=-1/no timeText;
    // gating on it hid time+battery forever. Prefs decide.
    // Unified idle flag: pikuPetEnabled alone drives
    // idle pet presence (old petEnabled hard-off).
    val pikuIdle = Prefs.pikuPetEnabled
    // Pet-integrated idle keeps the time (left wing
    // face + time); hiding it was the old pocket.
    val showTime = Prefs.idlePillEnabled
    val showBattery = Prefs.idlePillEnabled || pikuIdle
    var timeText by remember(card.id) {
        mutableStateOf(
            card.extra["timeText"]?.takeIf { it.isNotBlank() }
                ?: card.title.takeIf { it.isNotBlank() }
        )
    }
    var batteryPct by remember(card.id) {
        mutableStateOf(card.percent.takeIf { it >= 0 })
    }
    var charging by remember(card.id) {
        mutableStateOf(
            card.extra["charging"] == "true" || card.isOn
        )
    }
    fun refresh() {
            if (showTime) {
                val cal = java.util.Calendar.getInstance()
                timeText = IdleLogic.formatTime(
                    cal.get(java.util.Calendar.HOUR_OF_DAY),
                    cal.get(java.util.Calendar.MINUTE),
                    android.text.format.DateFormat
                        .is24HourFormat(context)
                )
            }
            if (showBattery) {
                // Sticky intent: current battery, no receiver
                // registration, one cheap IPC per minute.
                val intent = try {
                    context.registerReceiver(
                        null,
                        android.content.IntentFilter(
                            android.content.Intent
                                .ACTION_BATTERY_CHANGED
                        )
                    )
                } catch (t: Throwable) {
                    null
                }
                if (intent != null) {
                    val level = intent.getIntExtra(
                        android.os.BatteryManager.EXTRA_LEVEL, -1
                    )
                    val scale = intent.getIntExtra(
                        android.os.BatteryManager.EXTRA_SCALE, 100
                    )
                    if (level >= 0 && scale > 0) {
                        batteryPct =
                            (level * 100 / scale).coerceIn(0, 100)
                    }
                    val status = intent.getIntExtra(
                        android.os.BatteryManager.EXTRA_STATUS, -1
                    )
                    val plugged = intent.getIntExtra(
                        android.os.BatteryManager.EXTRA_PLUGGED, 0
                    )
                    charging = plugged > 0 ||
                        status == android.os.BatteryManager
                            .BATTERY_STATUS_CHARGING ||
                        status == android.os.BatteryManager
                            .BATTERY_STATUS_FULL
                }
            }
    }
    // Plug/unplug (and level changes) refresh instantly
    // instead of waiting for the minute tick; receiver
    // lives only while the idle pill is composed.
    androidx.compose.runtime.DisposableEffect(card.id) {
        val receiver = object :
            android.content.BroadcastReceiver() {
            override fun onReceive(
                c: android.content.Context?,
                intent: android.content.Intent?
            ) {
                refresh()
            }
        }
        val filter = android.content.IntentFilter().apply {
            addAction(
                android.content.Intent.ACTION_BATTERY_CHANGED)
            addAction(
                android.content.Intent.ACTION_POWER_CONNECTED)
            addAction(
                android.content.Intent
                    .ACTION_POWER_DISCONNECTED)
        }
        try {
            context.registerReceiver(receiver, filter)
        } catch (t: Throwable) { }
        onDispose {
            try {
                context.unregisterReceiver(receiver)
            } catch (t: Throwable) { }
        }
    }
    LaunchedEffect(card.id, showTime, showBattery) {
        refresh()
        while (true) {
            // Wake just after the next minute boundary so
            // the shown minute flips on time, never early.
            val now = System.currentTimeMillis()
            delay(60_000L - (now % 60_000L) + 50L)
            refresh()
        }
    }
    // Network speed wings (v4.2.78): down-left / up-right
    // at 12.5sp tabular while traffic flows; time+battery
    // yield the wings (opt-in feature, transient), centre
    // notch untouched. Pet idle keeps its wings — the
    // expanded idle card carries the full pair instead.
    val networkDown by NetworkSpeedSource.downWing
        .collectAsState()
    val networkUp by NetworkSpeedSource.upWing
        .collectAsState()
    val showNetworkWings = networkDown != null &&
        networkUp != null && !pikuIdle
    Box(Modifier.fillMaxSize()) {
        if (showNetworkWings) {
            Row(
                Modifier.fillMaxSize()
                    .padding(horizontal = 14.dp),
                horizontalArrangement =
                    Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    networkDown!!,
                    color = Color(0xFF64D2FF),
                    fontFamily = IslandFont,
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.Bold,
                    style = TextStyle(
                        fontFeatureSettings = "tnum"),
                    maxLines = 1, softWrap = false
                )
                Text(
                    networkUp!!,
                    color = Color(0xFF7DE85A),
                    fontFamily = IslandFont,
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.Bold,
                    style = TextStyle(
                        fontFeatureSettings = "tnum"),
                    maxLines = 1, softWrap = false
                )
            }
        } else if (pikuIdle) {
            // Settle idle album+pet (Proposal-1 zones).
            PikuIdlePocket(
                batteryPct = if (showBattery)
                    batteryPct else null,
                charging = charging,
                timeText = if (showTime) timeText
                    else null,
                layout = layout)
        } else IdlePillContent(
            timeText = if (showTime) timeText else null,
            batteryPct = if (showBattery) batteryPct else null,
            charging = charging,
            petEnabled = false,
            petKind = PetKind.fromName(Prefs.petKind),
            mood = PetBondStore.mood(batteryPct, charging),
            growth = GrowthStage.SPROUT,
            event = PetEventHub.current().let {
                if (it != PetEvent.IDLE) it else when {
                    (batteryPct ?: 100) < 20 &&
                        !charging -> PetEvent.LOW_BATTERY
                    charging && (batteryPct ?: 0) >= 100 ->
                        PetEvent.FULL
                    charging -> PetEvent.CHARGING
                    else -> PetEventLogic.dayEvent(
                        java.util.Calendar.getInstance()
                            .get(java.util.Calendar.HOUR_OF_DAY)
                    )
                }
            },
            colour = PetColour.fromName(Prefs.petColour),
            layout = layout
        )
        // Screen Sense glyph / code-screen peek. Lowest tier.
        // First peek is labelled; tap explains + Turn off.
        if (Prefs.screenSenseEnabled) {
            val sense by ScreenSenseHub.applied.collectAsState()
            val glyph = sense.effects.pillGlyph
            if (glyph != null &&
                (!sense.effects.peekOtp || Prefs.sensePeek)
            ) {
                Row(
                    Modifier.align(Alignment.BottomStart)
                        .padding(start = 4.dp, bottom = 2.dp)
                        .clickable {
                            ImportantPopupHub.show(
                                context, "sense_explain",
                                "Dim during video & games",
                                SenseCopy.explain(
                                    sense.result.context
                                ),
                                actionLabel = "Turn off",
                                glyph = glyph
                            ) {
                                Prefs.screenSenseEnabled = false
                                ScreenSenseHub.suppressPeek()
                                OverlayController
                                    .refreshVisibility()
                            }
                        },
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    GlyphIcon(glyph, Color(0xFFFFD93D), 13.dp)
                    val label = sense.effects.peekLabel
                    if (label != null && sense.effects.peekOtp) {
                        Text(
                            " $label",
                            color = Color(0xFFFFD93D),
                            fontSize = 9.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1, softWrap = false
                        )
                    }
                }
            }
        }
    }
}

/**
 * Collapsed pill content at the uniform 136x41dp (owner rule
 * v4.2.2): 14dp padding both sides all types, fixed left slot,
 * value right, camera in centre gap. Icon-only states centre the
 * single glyph instead of leaving an empty right side.
 */
@Composable
fun PillContent(
    card: CardData,
    layout: PillCutoutLogic.Layout = defaultPillLayout()
) {
    // Two-zone grammar for every pill (FIX426-NOTCH): nothing is
    // ever centred in the shell — the centre is camera territory.
    // Torch: glyph + glow left, segment % right.
    // Widget: glyph left, chevron right.
    val entrance = rememberPillEntrance(
        card.type.name + ":" + card.id
    )
    val iconMod = Modifier.pillIconEntrance(entrance)
    val textMod = Modifier.pillTextEntrance(entrance)
    // v4.2.49 idle home owns the full 136x41 shell (its own
    // two-zone layout keeps the notch centre untouched); no
    // entrance replay on minute/battery snapshot updates.
    val resolvedColours = rememberAlertColours(
        AlertColours.groupForCard(card)
    )
    if (card.type == CardType.IDLE) {
        androidx.compose.runtime.CompositionLocalProvider(
            LocalAlertColours provides resolvedColours
        ) { IdlePillLive(card, layout) }
        return
    }
    // v4.2.54: collapsed action is DIFFERENT from expanded
    // work. STAY types keep the pet as the left slot (inside
    // PillContentInner); identity/data glyphs (ring, artwork,
    // app icon, arrow, glow, dot) get a ~0.9s flourish in the
    // left slot then a clipped peek over the glyph edge —
    // never replaced, right value never covered, centre notch
    // untouched. RED (OTP/payment/call/message/MyQR/scanner
    // camera+UPI/widget/pin HUD): no pet at all.
    androidx.compose.runtime.CompositionLocalProvider(
        LocalAlertColours provides resolvedColours
    ) {
        Box(Modifier.fillMaxSize().clipToBounds()) {
            PillContentInner(
                card, layout, entrance, iconMod, textMod
            )
            PillPetFlourish(card)
            // Piku collapsed face badge (pet ON only;
            // identity glyph + right value untouched).
            PikuCollapsedBadge(card)
        }
    }
}

/** Pill worker in the 28dp left slot (safe-boxed, 28dp). */
@Composable
private fun PillPetWorker(
    work: PetWork, percent: Int, btKind: BtKind? = null
) {
    PetCanvas(
        kind = PetKind.fromName(Prefs.petKind),
        mood = PetWorkLogic.moodFor(work, percent),
        growth = GrowthStage.SPROUT,
        modifier = Modifier.size(28.dp),
        colour = PetColour.fromName(Prefs.petColour),
        work = work,
        progress = if (percent in 0..100) percent / 100f else -1f,
        btKind = btKind
    )
}

/**
 * Flourish -> peek for identity-glyph pills: pet performs the
 * pill action in the left slot for ~0.9s after collapse, then
 * shrinks to a breathing peek clipped inside the pill. STAY
 * types render inside PillContentInner instead. Touch-
 * transparent (Canvas, no semantics).
 */
@Composable
private fun androidx.compose.foundation.layout.BoxScope
    .PillPetFlourish(card: CardData) {
    if (!Prefs.petEnabled) return
    // Charging pill is bolt + italic % + arc only: pet
    // worked in the strip / chevron circle, never overlaps.
    if (card.type == CardType.CHARGING) return
    val choreo = PetChoreo454.forCard(card)
    if (choreo.pillMode != PillPetMode.FLOURISH_PEEK) return
    val work = choreo.pillWork ?: return
    var flourishing by remember(card.id, card.type, work) {
        mutableStateOf(true)
    }
    LaunchedEffect(card.id, card.type, work) {
        flourishing = true
        delay(900L)
        flourishing = false
    }
    Box(
        Modifier.align(Alignment.CenterStart)
            .padding(start = if (flourishing) 14.dp else 4.dp)
            .graphicsLayer {
                alpha = if (flourishing) 1f else 0.92f
                val sc = if (flourishing) 1f else 0.72f
                scaleX = sc; scaleY = sc
            }
    ) {
        PillPetWorker(work, card.percent)
    }
}

@Composable
private fun PillContentInner(
    card: CardData,
    layout: PillCutoutLogic.Layout,
    entrance: androidx.compose.animation.core.Animatable<Float, *>,
    iconMod: Modifier,
    textMod: Modifier
) {
    // Collapsed placement charging settle (Proposal-1
    // zones): pet face in stage x7..35, album bolt disc
    // 24 at x41, percent text zone x70..130. Perimeter
    // arc (shell) and % truth unchanged.
    if (card.type == CardType.CHARGING &&
        Prefs.pikuPetEnabled &&
        Prefs.pikuPetPlacement == PetPlacement.COLLAPSED) {
        val pct = card.percent.coerceIn(0, 100)
        val animatedPercent by animateIntAsState(
            targetValue = pct,
            animationSpec = tween(600, easing = FastOutSlowIn),
            label = "pillChargePercentZones")
        val boltColour by animateColorAsState(
            targetValue = Color(
                ChargingColours.pillTintArgb(pct)),
            animationSpec = tween(
                720,
                easing = androidx.compose.animation.core
                    .LinearEasing),
            label = "pillBoltColourZones")
        Box(Modifier.fillMaxSize()) {
            PikuCollapsedFace(
                Modifier.align(Alignment.CenterStart)
                    .offset(x = 7.dp)
                    .requiredSize(
                        PetPlacementGeometry
                            .SETTLE_FACE_DP.dp))
            Box(
                Modifier.align(Alignment.CenterStart)
                    .offset(
                        x = PetPlacementGeometry
                            .ALBUM_LEFT_DP.dp)
                    .size(PetPlacementGeometry.ALBUM_DP.dp)
                    .clip(CircleShape)
                    .background(boltColour),
                contentAlignment = Alignment.Center
            ) {
                GlyphIcon(Glyph.BOLT, Color.Black, 14.dp)
            }
            Row(
                Modifier.align(Alignment.CenterStart)
                    .offset(
                        x = PetPlacementGeometry
                            .TEXT_LEFT_DP.dp)
                    .width(PetPlacementGeometry.TEXT_W_DP.dp)
                    .then(textMod),
                verticalAlignment = Alignment.Bottom
            ) {
                Text(
                    "$animatedPercent",
                    style = pillTextStyle(15f).copy(
                        fontWeight = FontWeight.Bold,
                        fontStyle = FontStyle.Italic),
                    maxLines = 1, softWrap = false)
                Text(
                    "%",
                    style = pillTextStyle(11f).copy(
                        fontWeight = FontWeight.Bold,
                        fontStyle = FontStyle.Italic),
                    maxLines = 1, softWrap = false,
                    modifier = Modifier.padding(bottom = 1.dp))
            }
        }
        return
    }
    if (card.type == CardType.MEDIA) {
        MediaRedesignPillContent(
            card = card,
            iconModifier = iconMod,
            textModifier = textMod
        )
        return
    }
    // Slots pulled inward (18dp): pet+value read as one
    // balanced group, no huge empty middle; centre stays
    // clear of the notch (left slot ends 46dp, right text
    // still capped by cutout layout).
    Row(
        Modifier.fillMaxSize().padding(horizontal = 18.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        when (card.type) {
            CardType.MEDIA -> Unit // handled above
            CardType.CHARGING -> {
                // Pet OFF: exact old pill — bolt in band
                // colour left, bold italic % right, perimeter
                // arc (shell). Pet ON (owner flow 2026-12-26):
                // after the story strip, the collapsed pill
                // shows Piku's celebration face (different
                // face/action) with a bolt badge; % and arc
                // are untouched, size stays 136x41.
                val pct = card.percent.coerceIn(0, 100)
                val animatedPercent by androidx.compose.animation
                    .core.animateIntAsState(
                        targetValue = pct,
                        animationSpec = androidx.compose.animation
                            .core.tween(
                                600,
                                easing = FastOutSlowIn),
                        label = "pillChargePercent")
                val boltColour by androidx.compose.animation
                    .animateColorAsState(
                        targetValue = Color(
                            ChargingColours.pillTintArgb(pct)),
                        animationSpec = androidx.compose.animation
                            .core.tween(
                                720,
                                easing = androidx.compose.animation
                                    .core.LinearEasing),
                        label = "pillBoltColour")
                LeftSlot(iconMod) {
                    if (Prefs.pikuPetEnabled) {
                        Box(contentAlignment =
                            Alignment.BottomEnd) {
                            PikuCollapsedFace(
                                Modifier.requiredSize(
                                    PikuPetLogic
                                        .COLLAPSED_FACE_DP.dp))
                            Box(
                                Modifier.size(11.dp)
                                    .offset(x = 2.dp, y = 2.dp)
                                    .clip(CircleShape)
                                    .background(boltColour)
                                    .border(
                                        1.5.dp, Color.Black,
                                        CircleShape),
                                contentAlignment =
                                    Alignment.Center
                            ) {
                                GlyphIcon(
                                    Glyph.BOLT, Color.Black,
                                    7.dp)
                            }
                        }
                    } else {
                        GlyphIcon(Glyph.BOLT, boltColour, 21.dp)
                    }
                }
                RightSlot(layout = layout, modifier = textMod) {
                    Row(verticalAlignment = Alignment.Bottom) {
                        Text(
                            "$animatedPercent",
                            style = pillTextStyle(15f).copy(
                                fontWeight = FontWeight.Bold,
                                fontStyle = androidx.compose.ui.text
                                    .font.FontStyle.Italic),
                            maxLines = 1, softWrap = false)
                        Text(
                            "%",
                            style = pillTextStyle(11f).copy(
                                fontWeight = FontWeight.Bold,
                                fontStyle = androidx.compose.ui.text
                                    .font.FontStyle.Italic),
                            maxLines = 1, softWrap = false,
                            modifier = Modifier.padding(bottom = 1.dp))
                    }
                }
            }
            CardType.FLASHLIGHT -> {
                // 136x41 uniform pill (locked): glyph 18dp over
                // level-scaled glow left, segment % 13sp right,
                // centre clear of the notch. Binary-only mode
                // shows no % (no fake levels).
                LeftSlot(iconMod) {
                    Box(contentAlignment = Alignment.Center) {
                        if (card.isOn) {
                            Canvas(Modifier.size(28.dp)) {
                                drawCircle(
                                    brush = Brush.radialGradient(
                                        listOf(
                                            Color.White.copy(
                                                alpha = 0.25f + 0.35f *
                                                    TorchLogic
                                                        .clampFraction(
                                                            card.progress
                                                        )
                                            ),
                                            Color.Transparent
                                        ),
                                        center = center,
                                        radius = size.minDimension / 2f
                                    ),
                                    radius = size.minDimension / 2f,
                                    center = center
                                )
                            }
                        }
                        AnimatedGlyphIcon(
                            Glyph.TORCH,
                            if (card.isOn) Color.White
                            else Color.White.copy(alpha = 0.70f),
                            18.dp
                        )
                    }
                }
                RightSlot(layout = layout, modifier = textMod) {
                  // Segment percent only, clamped in TorchLogic:
                  // a raw card percent must never render >100.
                  ValuePop("${card.isOn}:" +
                      TorchLogic.displayPercentForCard(card.percent)) {
                    Text(
                        when {
                            !card.isOn -> "Off"
                            card.extra["binaryOnly"] == "true" -> ""
                            card.percent >= 0 -> "${TorchLogic
                                .displayPercentForCard(card.percent)}%"
                            else -> "Off"
                        },
                        style = pillTextStyle(13f).copy(
                            fontWeight = FontWeight.Medium
                        ),
                        maxLines = 1, softWrap = false
                    )
                  }
                }
            }
            CardType.CLOCK -> {
                val isTimer = card.extra["kind"] == "timer"
                val pomodoro = card.extra["pomodoro"] == "true"
                // Live ticking digits in the pill too (D1/D2).
                var tick by remember(card.id) { mutableLongStateOf(0L) }
                LaunchedEffect(card.id) {
                    while (true) { delay(TickAlign.nextDelayMs(System.currentTimeMillis())); tick++ }
                }
                val live = remember(card, tick) { liveClockText(card) }
                LeftSlot(iconMod) {
                    if (pomodoro) {
                        val duration = card.extra["durationMs"]
                            ?.toLongOrNull() ?: 1L
                        val remaining = remember(card, tick) {
                            liveAnchorMs(card)
                        }
                        val fraction = (remaining.toFloat() /
                            duration.coerceAtLeast(1L))
                            .coerceIn(0f, 1f)
                        val animatedFraction by
                            androidx.compose.animation.core
                                .animateFloatAsState(
                                    fraction,
                                    spring(
                                        dampingRatio =
                                            PillMotion.GLIDE_DAMPING,
                                        stiffness =
                                            PillMotion.RING_GLIDE_STIFFNESS
                                    ),
                                    label = "pomoRing")
                        val accent by animateColorAsState(
                            card.accent,
                            spring(
                                dampingRatio =
                                    PillMotion.COLOUR_DAMPING,
                                stiffness =
                                    PillMotion.COLOUR_STIFFNESS
                            ),
                            label = "pomoAccent")
                        Box(
                            Modifier.size(26.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Canvas(Modifier.fillMaxSize()) {
                                drawArc(
                                    Color.White.copy(alpha = 0.14f),
                                    -90f, 360f, false,
                                    style = androidx.compose.ui
                                        .graphics.drawscope.Stroke(
                                            2.4.dp.toPx(),
                                            cap = StrokeCap.Round))
                                drawArc(
                                    accent, -90f,
                                    360f * animatedFraction,
                                    false,
                                    style = androidx.compose.ui
                                        .graphics.drawscope.Stroke(
                                            2.4.dp.toPx(),
                                            cap = StrokeCap.Round))
                            }
                            if (Prefs.petEnabled) {
                                PillPetWorker(
                                    PetWork.HOURGLASS_FLIP, card.percent)
                            } else {
                                GlyphIcon(
                                    Glyph.HOURGLASS, accent, 15.dp)
                            }
                        }
                    } else if (Prefs.petEnabled) {
                        PillPetWorker(PetWork.HOURGLASS_FLIP, card.percent)
                    } else {
                        GlyphIcon(
                            if (isTimer) Glyph.HOURGLASS
                            else Glyph.TIMER,
                            if (isTimer) {
                                Color(
                                    ClockPillLogic
                                        .LABEL_GREY_ARGB)
                            } else Color.White,
                            21.dp
                        )
                    }
                }
                RightSlot(layout = layout, modifier = textMod) {
                    if (isTimer) {
                        // Whole minutes only: 00:04:59 -> "04m".
                        val mins = remember(card, tick) {
                            ClockPillLogic.timerPillText(
                                liveAnchorMs(card)
                            )
                        }
                        if (pomodoro) {
                            // Time only (24:43): phase text
                            // truncated in the notch slot.
                            RollingTimeText(
                                text = live,
                                fontSize = pillTimeFontSp(
                                    layout, live.length),
                                compact = true)
                        } else {
                            Text(
                                mins,
                                style = pillTextStyle(15f),
                                maxLines = 1,
                                overflow =
                                    TextOverflow.Ellipsis)
                        }
                    } else {
                        RollingTimeText(
                            text = live,
                            fontSize = pillTimeFontSp(
                                layout, live.length
                            ), compact = true
                        )
                    }
                }
            }
            CardType.SCREEN_RECORDING -> {
                val paused = card.extra["paused"] == "true"
                var tick by remember(card.id) { mutableLongStateOf(0L) }
                LaunchedEffect(card.id) {
                    while (true) { delay(TickAlign.nextDelayMs(System.currentTimeMillis())); tick++ }
                }
                val live = remember(card, tick) {
                    ElapsedAnchorLogic.formatPill(
                        RecStateLogic.monotonic(
                            card.extra["displayHighWaterMs"]
                                ?.toLongOrNull() ?: 0L,
                            liveAnchorMs(card)
                        )
                    )
                }
                LeftSlot(iconMod) {
                    Box(contentAlignment = Alignment.Center) {
                        Box(
                            Modifier.size(20.dp).clip(CircleShape)
                                .background(
                                    Tokens.RecordingRed.copy(
                                        alpha = if (paused) 0.08f else 0.16f
                                    )
                                )
                        )
                        if (paused) {
                            Box(
                                Modifier.size(10.dp).clip(CircleShape)
                                    .background(Tokens.RecordingRed)
                            )
                        } else {
                            PulsingDot(
                                Tokens.RecordingRed, size = 10.dp,
                                periodMs = 1200
                            )
                        }
                    }
                }
                RightSlot(layout = layout, modifier = textMod) {
                    RollingTimeText(
                        text = live,
                        fontSize = pillTimeFontSp(layout, live.length),
                        compact = true
                    )
                }
            }
            CardType.VOICE -> {
                // Reference pill: red waveform left, live white
                // timer right (red cap arcs in the shell layer).
                // Timer ticks from the elapsed anchor, not from
                // recorder reposts.
                var tick by remember(card.id) { mutableLongStateOf(0L) }
                LaunchedEffect(card.id) {
                    while (true) { delay(TickAlign.nextDelayMs(System.currentTimeMillis())); tick++ }
                }
                val live = remember(card, tick) {
                    if (card.extra.containsKey("anchorElapsedMs")) {
                        ElapsedAnchorLogic.formatPill(liveAnchorMs(card))
                    } else {
                        card.timeText.ifBlank { card.subtitle }
                            .ifBlank { "00:00" }
                    }
                }
                LeftSlot(iconMod) { VoiceWaveMini(active = card.isOn) }
                RightSlot(layout = layout, modifier = textMod) {
                    RollingTimeText(
                        text = live,
                        fontSize = pillTimeFontSp(
                            layout, live.length
                        ), compact = true
                    )
                }
            }
            CardType.GRAVL -> {
              if (RestTimerLogic.isRestCard(card)) {
                // Gravl rest pill: lime hourglass left, live
                // countdown right.
                var tick by remember(card.id) { mutableLongStateOf(0L) }
                LaunchedEffect(card.id) {
                    while (true) { delay(TickAlign.nextDelayMs(System.currentTimeMillis())); tick++ }
                }
                val remaining = remember(card, tick) {
                    RestTimerLogic.format(liveAnchorMs(card))
                }
                LeftSlot(iconMod) {
                    GlyphIcon(
                        Glyph.HOURGLASS, Tokens.WorkoutLime, 21.dp
                    )
                }
                RightSlot(layout = layout, modifier = textMod) {
                    RollingTimeText(
                        text = remaining,
                        fontSize = pillTimeFontSp(
                            layout, remaining.length
                        ),
                        compact = true
                    )
                }
              } else {
                // Message/call pill: avatar + name/count or call
                // state; accent outline ring in shell layer.
                val isCall = card.extra["call"] == "true"
                val callState = card.extra["callState"] ?: ""
                LeftSlot(iconMod) { AvatarBadge(card, 28.dp, badge = false, ring = false) }
                RightSlot(layout = layout, modifier = textMod) {
                    when {
                        isCall && callState == "ongoing" -> {
                            var tick by remember(card.id) {
                                mutableLongStateOf(0L)
                            }
                            LaunchedEffect(card.id) {
                                while (true) { delay(TickAlign.nextDelayMs(System.currentTimeMillis())); tick++ }
                            }
                            val anchor = card.extra["callStartElapsedMs"]
                                ?.toLongOrNull()
                                ?: android.os.SystemClock.elapsedRealtime()
                            val duration = remember(anchor, tick) {
                                ElapsedAnchorLogic.formatPill(
                                    (android.os.SystemClock
                                        .elapsedRealtime() - anchor)
                                        .coerceAtLeast(0)
                                )
                            }
                            RollingTimeText(
                                duration,
                                pillTimeFontSp(
                                    layout, duration.length
                                ),
                                compact = true
                            )
                        }
                        isCall && callState == "incoming" ->
                            IncomingCallPulse(card.accent)
                        isCall -> Text(
                            "···", style = pillTextStyle(15f),
                            maxLines = 1
                        )
                        else -> {
                            val (label, isCount) =
                                MessageCallLogic.pillLabel(
                                    card.title,
                                    card.extra["msgCount"]
                                        ?.toIntOrNull() ?: 0
                                )
                            if (isCount) {
                                Box(
                                    Modifier.size(20.dp).clip(CircleShape)
                                        .background(card.accent),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        label, color = Color.White,
                                        fontFamily = IslandFont,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            } else {
                                Text(
                                    label,
                                    style = pillTextStyle(13.5f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
              }
            }
            CardType.SPORTS -> {
                LeftSlot(iconMod) { FlagChip(card.extra["flag1"] ?: "") }
                RightSlot(layout = layout, modifier = textMod) {
                    Text(
                        card.extra["score"] ?: card.title,
                        style = pillTextStyle(), maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            CardType.NAVIGATION -> {
                // v4.2.31: arrow disc left, distance right
                // (Apple Maps Live Activity style). Presence-only
                // (no real distance) shows a pin, never fake data.
                val maneuver = try {
                    NavParseLogic.Maneuver.valueOf(
                        card.extra["maneuver"] ?: "UNKNOWN"
                    )
                } catch (e: Exception) {
                    NavParseLogic.Maneuver.UNKNOWN
                }
                val arrived = card.extra["phase"] == "ARRIVED"
                val rerouting = card.extra["phase"] == "REROUTING"
                val distance = card.extra["distanceText"] ?: ""
                LeftSlot(iconMod) {
                    Box(
                        Modifier.size(28.dp).clip(CircleShape)
                            .background(
                                Brush.radialGradient(
                                    listOf(
                                        Color(0xFF1D4ED8),
                                        Color(0xFF0B2A5B)
                                    )
                                )
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        when {
                            rerouting -> RerouteGlyph(Color.White, 16.dp)
                            card.artBitmap != null && !arrived -> Image(
                                card.artBitmap.asImageBitmap(), null,
                                contentScale = ContentScale.Fit,
                                modifier = Modifier.size(17.dp)
                            )
                            maneuver ==
                                NavParseLogic.Maneuver.UNKNOWN &&
                                !arrived -> GlyphIcon(
                                Glyph.NAV_ARROW, Color.White, 16.dp
                            )
                            else -> ManeuverGlyph(
                                if (arrived) {
                                    NavParseLogic.Maneuver.DESTINATION
                                } else maneuver,
                                Color.White, 17.dp
                            )
                        }
                    }
                }
                RightSlot(centred = distance.isBlank(), layout = layout, modifier = textMod) {
                    if (distance.isNotBlank() && !arrived) {
                        Text(
                            distance,
                            style = pillTextStyle(13.5f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    } else {
                        Box(
                            Modifier.size(28.dp).clip(CircleShape)
                                .background(Color(0xFF1C1C1E)),
                            contentAlignment = Alignment.Center
                        ) {
                            GlyphIcon(
                                Glyph.PIN, Color(0xFFEA4335), 16.dp
                            )
                        }
                    }
                }
            }
            CardType.PROGRESS -> {
                // App icon left, ring/check right, no % (study).
                // Complete: green check #00C677 over the ring.
                val complete = ProgressAnimLogic.isComplete(card.percent)
                val failed = card.extra["failed"] == "true"
                LeftSlot(iconMod) {
                    if (card.iconBitmap != null) {
                        Image(
                            card.iconBitmap.asImageBitmap(), null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.size(28.dp)
                                .clip(CircleShape)
                        )
                    } else {
                        Box(
                            Modifier.size(28.dp).clip(CircleShape)
                                .background(Color(0xFF1C1C1E)),
                            contentAlignment = Alignment.Center
                        ) {
                            GlyphIcon(
                                Glyph.DOWNLOAD, Color.White, 15.dp
                            )
                        }
                    }
                }
                RightSlot(centred = true, layout = layout, modifier = textMod) {
                    Box(contentAlignment = Alignment.Center) {
                        CurlyRing(
                            progress = card.progress,
                            size = 26.dp,
                            strokeDp = 2.2f,
                            active = card.percent in 0..99,
                            color = if (failed) {
                                Color(0xFFFF2D55)
                            } else Tokens.ProgressCyan
                        )
                        when {
                            failed -> GlyphIcon(
                                Glyph.CLOSE, Color(0xFFFF2D55), 14.dp
                            )
                            complete -> AnimatedGlyphIcon(
                                Glyph.CHECK, Tokens.ProgressCheck,
                                15.dp, animateIn = true
                            )
                        }
                    }
                }
            }
            CardType.UNINSTALL -> {
                LeftSlot(iconMod) {
                    if (Prefs.petEnabled) {
                        PillPetWorker(
                            PetWork.CARRY_BIN, card.percent)
                    } else {
                        UninstallTrashIcon(sizeDp = 34)
                    }
                }
                RightSlot(centred = true, layout = layout, modifier = textMod) {
                    GlyphIcon(Glyph.CHECK, Color(0xFFFF453A), 16.dp)
                }
            }
            CardType.VOLUME -> {
                // Glyph mirrors the ringer mode (v4.2.32 part C).
                val volumeGlyph = when (
                    card.extra["ringer"]?.toIntOrNull()
                ) {
                    VolumeLogic.MODE_SILENT -> Glyph.SILENT
                    VolumeLogic.MODE_VIBRATE -> Glyph.VIBRATE
                    else -> Glyph.VOLUME
                }
                LeftSlot(iconMod) {
                    if (Prefs.petEnabled) {
                        PillPetWorker(
                            PetWorkLogic.pillWork(card)
                                ?: PetWork.SPEAKER_HOLD,
                            card.percent)
                    } else {
                        AnimatedGlyphIcon(
                            volumeGlyph, Color.White, 21.dp)
                    }
                }
                RightSlot(layout = layout, modifier = textMod) {
                    ValuePop(card.percent.toString()) {
                        Text(
                            "${card.percent}%",
                            style = pillTextStyle(), maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
            CardType.BRIGHTNESS -> {
                LeftSlot(iconMod) {
                    if (Prefs.petEnabled) {
                        PillPetWorker(
                            PetWorkLogic.pillWork(card)
                                ?: PetWork.SUN_HOLD,
                            card.percent)
                    } else {
                        AnimatedGlyphIcon(
                            Glyph.BRIGHTNESS, Color.White, 21.dp)
                    }
                }
                RightSlot(layout = layout, modifier = textMod) {
                    ValuePop(card.percent.toString()) {
                        Text(
                            "${card.percent}%",
                            style = pillTextStyle(), maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
            CardType.WIDGET -> {
                LeftSlot(iconMod) { GlyphIcon(Glyph.WIDGETS, Color.White, 21.dp) }
                RightSlot(centred = true, layout = layout, modifier = textMod) {
                    GlyphIcon(Glyph.CHEVRON_RIGHT, Color.White, 20.dp)
                }
            }
            CardType.OTP -> OtpPill(card, entrance)
            CardType.PAYMENT -> PaymentPill(card, entrance)
            CardType.LIVE_UPDATE -> LiveUpdatePill(card, entrance)
            CardType.TOOLBOX -> {
                LeftSlot(iconMod) { GlyphIcon(Glyph.APPS, Color.White, 20.dp) }
                RightSlot(centred = true, layout = layout, modifier = textMod) {
                    GlyphIcon(Glyph.CHEVRON_DOWN, Color.White, 18.dp)
                }
            }
            CardType.COUNTDOWN -> {
                LeftSlot(iconMod) {
                    // Calendar pill rides the countdown card:
                    // calendar glyph, never the pet worker
                    // (private surface), same two-zone shell —
                    // glyph left, countdown in the notch-safe
                    // right slot, centre untouched.
                    if (card.extra["calendar"] == "true") {
                        GlyphIcon(
                            Glyph.CALENDAR, Color(0xFF5AC8FA),
                            20.dp)
                    } else if (Prefs.petEnabled) {
                        PillPetWorker(
                            PetWork.CIRCLE_DATE, card.percent)
                    } else {
                        GlyphIcon(Glyph.CLOCK, Color(0xFFFF9F0A), 20.dp)
                    }
                }
                RightSlot(layout = layout, modifier = textMod) {
                    ValuePop(card.extra["pillText"] ?: "") {
                        Text(
                            card.extra["pillText"] ?: "",
                            style = pillTextStyle(12.5f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
            CardType.SCANNER -> {
                LeftSlot(iconMod) {
                    GlyphIcon(
                        if (card.extra["mode"] == "DOC") Glyph.DOC
                        else Glyph.QR,
                        Color.White, 20.dp)
                }
                RightSlot(layout = layout, modifier = textMod) {
                    Text(
                        card.extra["pillText"] ?: "Scan",
                        style = pillTextStyle(12.5f),
                        maxLines = 1, overflow = TextOverflow.Ellipsis
                    )
                }
            }
            CardType.IDLE -> Unit // handled above the Row
            CardType.MYQR -> {
                LeftSlot(iconMod) {
                    GlyphIcon(
                        Glyph.QR, Color(0xFF64D2FF), 20.dp)
                }
                RightSlot(layout = layout, modifier = textMod) {
                    Text(
                        card.extra["pillText"] ?: "My QR",
                        style = pillTextStyle(12.5f),
                        maxLines = 1, overflow = TextOverflow.Ellipsis
                    )
                }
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


/**
 * Capsule alerts, icon-only: slot centres 22dp from each shell
 * edge, marks 17dp, no words. Left icon is animated per event
 * (v4.2.11, CapsuleAnimatedIcon) in the measured colours: icon
 * white + check in the event colour (WiFi/Bluetooth/hotspot:
 * icon event colour, check white). Off: white icon + red slash
 * drawing on, white cross. Low battery drains to its % value.
 * App-updated runs its celebration timeline instead of slots.
 */
@Composable
fun CapsuleContent(
    capsule: CapsuleData, growProgress: Float = 1f,
    layout: PillCutoutLogic.Layout = defaultPillLayout(),
    finalWidthDp: Float = 344f
) {
    val resolvedColours = rememberAlertColours(
        AlertColours.groupForCapsule(capsule.event)
    )
    androidx.compose.runtime.CompositionLocalProvider(
        LocalAlertColours provides resolvedColours
    ) {
        CapsuleContentInner(
            capsule, growProgress, layout, finalWidthDp
        )
    }
}

@Composable
private fun CapsuleContentInner(
    capsule: CapsuleData, growProgress: Float = 1f,
    layout: PillCutoutLogic.Layout = defaultPillLayout(),
    finalWidthDp: Float = 344f
) {
    val event = capsule.event
    // Single clock offset by morph-in: vessel leads, story
    // opening is seen at final geometry, never spent inside
    // the growing pill. Pet-off capsule clock unchanged.
    fun ageMs(): Long {
        val raw = android.os.SystemClock.elapsedRealtime() -
            capsule.postedAtElapsed
        return if (Prefs.petEnabled)
            StoryClock457.storyElapsedMs(raw)
        else raw.coerceAtLeast(0L)
    }
    var elapsedMs by remember(event, capsule.postedAtElapsed) {
        mutableLongStateOf(ageMs())
    }
    LaunchedEffect(event, capsule.postedAtElapsed) {
        val limit = maxOf(
            CapsuleIconAnimLogic.durationMsFor(event.name) + 60L,
            if (Prefs.petEnabled)
                StoryClock457.quickStoryMs(event) + 600L
            else 0L
        )
        while (elapsedMs < limit) {
            withFrameMillis { elapsedMs = ageMs() }
        }
    }
    // v4.2.58: every quick alert plays its story strip when
    // pet on, measured at FINAL geometry and clip-revealed
    // by the morphing shell — content never compresses or
    // decapitates mid-morph, in or out. Content fade/scale
    // delayed behind the vessel (Apple grammar).
    if (Prefs.petEnabled) {
        Box(
            Modifier.fillMaxSize().layout { measurable, constraints ->
                val wPx = finalWidthDp.dp.roundToPx()
                val hPx = StoryGeometry457.HEIGHT_DP.dp.roundToPx()
                val placeable = measurable.measure(
                    androidx.compose.ui.unit.Constraints
                        .fixed(wPx, hPx))
                layout(constraints.maxWidth, constraints.maxHeight) {
                    placeable.placeRelative(
                        (constraints.maxWidth - wPx) / 2,
                        (constraints.maxHeight - hPx) / 2)
                }
            }.graphicsLayer {
                val g = growProgress.coerceIn(0f, 1f)
                alpha = ((g - 0.12f) / 0.55f).coerceIn(0f, 1f)
                val sc = 0.96f + 0.04f * g
                scaleX = sc; scaleY = sc
            }
        ) {
        StoryStripScene(
            spec = Story457.forEvent(event),
            elapsedMs = elapsedMs,
            percent = capsule.batteryPercent ?: when (event) {
                CapsuleEvent.LOW_BATTERY_20 -> 20
                CapsuleEvent.LOW_BATTERY_10 -> 10
                CapsuleEvent.LOW_BATTERY_5 -> 5
                else -> -1
            },
            label = capsule.text.take(30),
            btKind = capsule.btKind
        )
        }
        return
    }
    if (event == CapsuleEvent.APP_UPDATED) {
        AppUpdatedCelebration(elapsedMs)
        return
    }
    val mark = CapsuleVisualLogic.mark(event.name)
    // Alert colours (v4.2.62): pure black dims white glyphs
    // (off-events grey, near-white event colour grey) while
    // real event accents stay; accent/Material You choices
    // recolour the event accent. Low-battery red is semantic
    // and never recoloured.
    val resolved = LocalAlertColours.current
        ?: AlertColours.Resolved.DEFAULT
    val offEvent = CapsuleVisualLogic.isOff(event.name)
    val lowBattery = CapsuleVisualLogic.isLowBattery(event.name)
    val eventAccent = when {
        lowBattery -> event.color
        resolved.accent != null && !resolved.pureBlack ->
            resolved.accent!!
        else -> event.color.dimForPureBlack(
            resolved, offEvent = offEvent
        )
    }
    val neutralGlyph = Color.White.dimForPureBlack(
        resolved, offEvent = offEvent
    )
    val iconColour = if (
        CapsuleVisualLogic.iconColour(event.name) ==
        CapsuleVisualLogic.ColourKind.EVENT
    ) eventAccent else neutralGlyph
    val markColour = if (
        CapsuleVisualLogic.markColour(event.name) ==
        CapsuleVisualLogic.ColourKind.EVENT
    ) eventAccent else neutralGlyph
    val slotDp = (CapsulePolishLogic.SLOT_CENTRE_DP * 2).dp
    // Content rides the shell grow (growProgress was unused):
    // icon fades/scales in as the notch dot becomes the pill,
    // mark pops after the icon gesture lands.
    val markP = PillMotionLogic.markProgress(
        elapsedMs, CapsuleIconAnimLogic.durationMsFor(event.name)
    )
    Box(Modifier.fillMaxSize()) {
        Box(
            Modifier.align(Alignment.CenterStart).width(slotDp)
                .fillMaxHeight()
                .graphicsLayer {
                    alpha = PillMotionLogic.growAlpha(growProgress)
                    val sc = PillMotionLogic.growScale(growProgress)
                    scaleX = sc; scaleY = sc
                },
            contentAlignment = Alignment.Center
        ) {
            // v4.2.54: LEFT-slot capsule pets (low battery
            // droop+bowl, % on the right untouched).
            val capsuleChoreo = PetChoreo454.forCapsule(event)
            if (Prefs.petEnabled &&
                capsuleChoreo.slot ==
                PetChoreo454.CapsuleSlot.LEFT
            ) {
                PillPetWorker(
                    PetChoreo454.capsuleWork(event, capsule.btKind),
                    capsule.batteryPercent ?: -1, capsule.btKind)
            } else {
                CapsuleAnimatedIcon(
                    event, elapsedMs, iconColour, capsule.btKind,
                    accentColour = eventAccent
                )
            }
        }
        Box(
            Modifier.align(Alignment.CenterEnd).width(slotDp)
                .fillMaxHeight()
                .graphicsLayer {
                    alpha = PillMotionLogic.markAlpha(markP) *
                        PillMotionLogic.growAlpha(growProgress)
                    val sc = PillMotionLogic.markScale(markP)
                    scaleX = sc; scaleY = sc
                    rotationZ =
                        PillMotionLogic.markRotationDeg(markP)
                },
            contentAlignment = Alignment.Center
        ) {
            // Buds/Bluetooth: real battery % first, else the
            // device name, else the usual check/cross mark.
            val budsText = if (
                event == CapsuleEvent.HEADPHONES_CONNECTED ||
                event == CapsuleEvent.HEADPHONES_DISCONNECTED ||
                event == CapsuleEvent.BLUETOOTH_CONNECTED ||
                event == CapsuleEvent.BLUETOOTH_DISCONNECTED
            ) {
                BudsLogic.validBattery(capsule.batteryPercent)
                    ?.let { "$it%" }
                    ?: if (Prefs.hideBtNames) null
                    else BudsLogic.displayName(capsule.text)
            } else null
            // v4.2.54: MARK-slot pet for every capsule event
            // (one gesture, settles); buds %/name data always
            // wins the slot (bounce defers to idle instead).
            // Low-battery % is a VALUE mark and stays.
            val markChoreo = PetChoreo454.forCapsule(event)
            if (Prefs.petEnabled && budsText == null &&
                markChoreo.slot ==
                PetChoreo454.CapsuleSlot.MARK &&
                CapsuleVisualLogic.mark(event.name) !=
                CapsuleVisualLogic.Mark.VALUE
            ) {
                PillPetWorker(
                    PetChoreo454.capsuleWork(event, capsule.btKind),
                    capsule.batteryPercent ?: -1, capsule.btKind)
            } else if (budsText != null) {
                Text(
                    budsText,
                    style = pillTextStyle(11.5f).copy(
                        color = when (
                            capsule.batteryPercent?.let {
                                BtStateLogic.batteryBand(it)
                            }
                        ) {
                            0 -> Color(0xFF30E15D)
                            1 -> Color(0xFFFFC107)
                            2 -> Color(0xFFFF2D55)
                            else -> neutralGlyph
                        },
                        fontWeight = FontWeight.SemiBold
                    ),
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = 4.dp)
                )
            } else when (mark) {
                CapsuleVisualLogic.Mark.VALUE -> Text(
                    CapsuleVisualLogic.valueText(event.name) ?: "",
                    style = pillTextStyle(15f).copy(
                        color = neutralGlyph,
                        fontWeight = FontWeight.Bold
                    ),
                    maxLines = 1, overflow = TextOverflow.Ellipsis
                )
                CapsuleVisualLogic.Mark.CHECK -> GlyphIcon(
                    Glyph.CHECK, markColour,
                    CapsulePolishLogic.MARK_DP.dp
                )
                CapsuleVisualLogic.Mark.CROSS -> GlyphIcon(
                    Glyph.CLOSE, neutralGlyph,
                    CapsulePolishLogic.MARK_DP.dp
                )
            }
        }
    }
}

/**
 * App-update celebration (300 appear + 2000 visible + 800 exit):
 * purple arrow travels left slot -> right slot, morphs into a
 * mint tick, tick travels right with sparkles, then exits right.
 * Shell dot->half->bounce lives in the overlay geometry.
 */
@Composable
private fun AppUpdatedCelebration(elapsedMs: Long) {
    val resolved = LocalAlertColours.current
        ?: AlertColours.Resolved.DEFAULT
    val purple = if (resolved.accent != null &&
        !resolved.pureBlack
    ) resolved.accent!!
    else Color(CapsulePolishLogic.UPDATE_PURPLE_ARGB)
    val mint = Color(CapsulePolishLogic.UPDATE_MINT_ARGB)
    val sparkleWhite = Color.White.dimForPureBlack(resolved)
    val morph = CapsulePolishLogic.updateMorphAt(elapsedMs)
    val travel = CapsulePolishLogic.updateGlyphTravelAt(elapsedMs)
    val sparkleAlpha =
        CapsulePolishLogic.updateSparkleAlphaAt(elapsedMs)
    val exitAlpha = if (
        elapsedMs <= CapsulePolishLogic.UPDATE_TICK_END_MS
    ) 1f else (1f - (elapsedMs -
        CapsulePolishLogic.UPDATE_TICK_END_MS).toFloat() /
        CapsulePolishLogic.UPDATE_EXIT_MS).coerceIn(0f, 1f)
    androidx.compose.foundation.layout.BoxWithConstraints(
        Modifier.fillMaxSize()
    ) {
        val centreDp = CapsulePolishLogic.SLOT_CENTRE_DP +
            (maxWidth.value -
                CapsulePolishLogic.SLOT_CENTRE_DP * 2) * travel
        if (sparkleAlpha > 0.01f) {
            Canvas(Modifier.fillMaxSize()) {
                val cx = centreDp.dp.toPx()
                val cy = size.height / 2f
                // Six deterministic sparkles around the tick,
                // drifting outward as the celebration plays.
                val drift = (elapsedMs % 900L) / 900f
                val spots = listOf(
                    -16f to -11f, -6f to -15f, 7f to -14f,
                    16f to -8f, 13f to 10f, -13f to 11f
                )
                spots.forEachIndexed { i, (dx, dy) ->
                    val phase = ((drift + i * 0.17f) % 1f)
                    val a = sparkleAlpha *
                        kotlin.math.sin(phase * Math.PI).toFloat()
                    if (a <= 0.02f) return@forEachIndexed
                    val r = (2.2f + 1.6f * phase).dp.toPx()
                    val sx = cx + (dx * (0.8f + 0.35f * phase))
                        .dp.toPx()
                    val sy = cy + (dy * (0.8f + 0.35f * phase))
                        .dp.toPx()
                    val colour = if (i % 2 == 0) mint else sparkleWhite
                    // Four-point star: two tapered lines.
                    drawLine(
                        colour.copy(alpha = a),
                        Offset(sx - r, sy), Offset(sx + r, sy),
                        strokeWidth = 1.4.dp.toPx(),
                        cap = StrokeCap.Round
                    )
                    drawLine(
                        colour.copy(alpha = a),
                        Offset(sx, sy - r), Offset(sx, sy + r),
                        strokeWidth = 1.4.dp.toPx(),
                        cap = StrokeCap.Round
                    )
                }
            }
        }
        Box(
            Modifier.align(Alignment.CenterStart)
                .offset(x = (centreDp - 10f).dp)
                .size(20.dp),
            contentAlignment = Alignment.Center
        ) {
            if (Prefs.petEnabled && morph < 1f) {
                // Pet carries the update arrow across the pill,
                // sets it down as the tick (same timing).
                Box(Modifier.offset(x = (-6).dp)
                    .graphicsLayer { alpha = exitAlpha }) {
                    PillPetWorker(PetWork.CARRY_ARROW, -1)
                }
            } else if (morph < 1f) {
                Box(
                    Modifier.graphicsLayer {
                        alpha = (1f - morph) * exitAlpha
                        val sc = 1f - 0.30f * morph
                        scaleX = sc; scaleY = sc
                        rotationZ = -24f * morph
                    }
                ) {
                    GlyphIcon(
                        Glyph.ARROW_DOWN,
                        lerp(purple, mint, morph), 19.dp
                    )
                }
            }
            if (morph > 0f) {
                Box(
                    Modifier.graphicsLayer {
                        alpha = morph * exitAlpha
                        val sc = 0.70f + 0.30f * morph
                        scaleX = sc; scaleY = sc
                        rotationZ = 18f * (1f - morph)
                    }
                ) {
                    GlyphIcon(Glyph.CHECK, mint, 19.dp)
                }
            }
        }
    }
}

/** Incoming-call pill pulse: expanding accent ring + gentle
 *  glyph breathing, gated to the incoming state only (the
 *  infinite clock exists only while this is composed). */
@Composable
private fun IncomingCallPulse(accent: Color) {
    val reduce = rememberReduceMotion()
    val colour = accentLightOf(accent)
    if (reduce) {
        GlyphIcon(Glyph.CALL, colour, 20.dp)
        return
    }
    val transition =
        androidx.compose.animation.core.rememberInfiniteTransition(
            label = "callPulse"
        )
    val phase by transition.animateFloat(
        initialValue = 0f, targetValue = 1f,
        animationSpec =
            androidx.compose.animation.core.infiniteRepeatable(
                animation = tween(
                    PillMotion.CALL_PULSE_PERIOD_MS,
                    easing =
                        androidx.compose.animation.core.LinearEasing
                ),
                repeatMode =
                    androidx.compose.animation.core.RepeatMode.Restart
            ),
        label = "callPulsePhase"
    )
    Box(contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(26.dp)) {
            val (scale, alpha) = PillMotionLogic.callPulse(phase)
            drawCircle(
                colour.copy(alpha = alpha),
                radius = size.minDimension / 2f * scale / 1.55f,
                center = center,
                style = androidx.compose.ui.graphics.drawscope.Stroke(
                    1.6.dp.toPx()
                )
            )
        }
        Box(Modifier.graphicsLayer {
            val sc = PillMotionLogic.callGlyphScale(phase)
            scaleX = sc; scaleY = sc
        }) { GlyphIcon(Glyph.CALL, colour, 20.dp) }
    }
}

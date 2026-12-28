package com.mohnish.island

import android.os.Build
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlin.math.pow

/**
 * Alert colours (v4.2.62): per-group colour choice for island
 * alerts — Default (today's look, exact), Material You
 * (dynamic colour, API 31+), Pure black, or one of 8 accents.
 *
 * Precedence: per-group > All > Pure black island toggle >
 * Default. An explicit All=Default therefore beats a legacy
 * pure-black toggle; absent keys mean "no choice".
 *
 * Pure resolver: choice + dynamic scheme colours in,
 * bg/arc/accent ARGB out. Background luminance is capped
 * (~<= 0.08) by blending toward black so white text stays
 * readable on every choice. Semantic colours (recording red,
 * call answer/decline, OTP/payment status, low-battery red,
 * charging band) are never overridden by callers of this file.
 */
enum class AlertGroup(
    val key: String,
    val label: String,
    /** Previews.show key, or "capsule" for CapsuleHub. */
    val previewKey: String
) {
    MUSIC("music", "Music", "media"),
    CALLS_MESSAGES("calls_messages", "Calls & messages", "message_alerts"),
    CHARGING_BATTERY("charging_battery", "Charging & battery", "charging"),
    TIMER_RECORDING("timer_recording", "Timer & recording", "clock"),
    DIRECTIONS_DELIVERY("directions_delivery", "Directions & delivery", "navigation"),
    DOWNLOADS("downloads", "Downloads", "progress_indication"),
    MONEY_CODES("money_codes", "Money & codes", "otp"),
    TORCH_SLIDERS("torch_sliders", "Torch & sliders", "flashlight"),
    LIVE_SCORE("live_score", "Live score", "sports_score"),
    QUICK_ALERTS("quick_alerts", "Quick alerts", "capsule");

    companion object {
        fun fromKey(key: String): AlertGroup? =
            entries.firstOrNull { it.key == key }
    }
}

enum class AlertColourChoice(val key: String, val label: String) {
    DEFAULT("default", "Default"),
    MATERIAL_YOU("material_you", "Material You"),
    PURE_BLACK("pure_black", "Pure black"),
    BLUE("accent:blue", "Blue"),
    TEAL("accent:teal", "Teal"),
    GREEN("accent:green", "Green"),
    AMBER("accent:amber", "Amber"),
    ORANGE("accent:orange", "Orange"),
    PINK("accent:pink", "Pink"),
    PURPLE("accent:purple", "Purple"),
    RED("accent:red", "Red");

    val isAccent: Boolean get() = key.startsWith("accent:")

    companion object {
        fun parse(stored: String?): AlertColourChoice? =
            entries.firstOrNull { it.key == stored }
        val ACCENTS: List<AlertColourChoice> =
            entries.filter { it.isAccent }
    }
}

object AlertColours {
    const val ALL_KEY = "alert_colour_all"
    fun groupKey(group: AlertGroup): String =
        "alert_colour_${group.key}"

    const val BLACK_ARGB: Int = 0xFF000000.toInt()
    const val TRANSPARENT_ARGB: Int = 0
    /** Dimmed neutral glyph/text under pure black (~85-90%). */
    const val DIM_GLYPH_ARGB: Int = 0xFFD9D9DE.toInt()
    const val DIM_TEXT_ARGB: Int = 0xFFE6E6EA.toInt()
    /** Off-event grey under pure black (never near-white). */
    const val OFF_GREY_ARGB: Int = 0xFF8E8E93.toInt()
    const val BG_LUMINANCE_CAP: Double = 0.08

    private val ACCENT_ARGB = mapOf(
        AlertColourChoice.BLUE to 0xFF0A84FF.toInt(),
        AlertColourChoice.TEAL to 0xFF00C7BE.toInt(),
        AlertColourChoice.GREEN to 0xFF30D158.toInt(),
        AlertColourChoice.AMBER to 0xFFFFB340.toInt(),
        AlertColourChoice.ORANGE to 0xFFFF7A1A.toInt(),
        AlertColourChoice.PINK to 0xFFFF375F.toInt(),
        AlertColourChoice.PURPLE to 0xFFBF5AF2.toInt(),
        AlertColourChoice.RED to 0xFFFF453A.toInt()
    )

    fun accentArgb(choice: AlertColourChoice): Int? =
        ACCENT_ARGB[choice]

    fun materialYouAvailable(sdkInt: Int): Boolean = sdkInt >= 31

    /**
     * Card -> group. GRAVL sub-kind: rest timer is a timer,
     * everything else is calls & messages. IDLE / TOOLBOX /
     * SCANNER / MYQR / WIDGET are excluded (null): alert
     * colours never touch them (pure-black toggle still does,
     * exactly as before this feature).
     */
    fun groupForCard(type: CardType, kind: String?): AlertGroup? =
        when (type) {
            CardType.MEDIA -> AlertGroup.MUSIC
            CardType.GRAVL ->
                if (kind == RestTimerLogic.KIND) {
                    AlertGroup.TIMER_RECORDING
                } else AlertGroup.CALLS_MESSAGES
            CardType.NAVIGATION, CardType.LIVE_UPDATE ->
                AlertGroup.DIRECTIONS_DELIVERY
            CardType.FLASHLIGHT, CardType.VOLUME,
            CardType.BRIGHTNESS -> AlertGroup.TORCH_SLIDERS
            CardType.CLOCK, CardType.SCREEN_RECORDING,
            CardType.VOICE, CardType.COUNTDOWN ->
                AlertGroup.TIMER_RECORDING
            CardType.CHARGING -> AlertGroup.CHARGING_BATTERY
            CardType.SPORTS -> AlertGroup.LIVE_SCORE
            CardType.PROGRESS -> AlertGroup.DOWNLOADS
            CardType.OTP, CardType.PAYMENT ->
                AlertGroup.MONEY_CODES
            CardType.UNINSTALL -> AlertGroup.QUICK_ALERTS
            CardType.WIDGET, CardType.TOOLBOX,
            CardType.SCANNER, CardType.IDLE,
            CardType.MYQR -> null
        }

    fun groupForCard(card: CardData): AlertGroup? =
        groupForCard(card.type, card.extra["kind"])

    /** Capsule -> group; low battery lives with charging. */
    fun groupForCapsule(event: CapsuleEvent): AlertGroup =
        when (event) {
            CapsuleEvent.LOW_BATTERY_20,
            CapsuleEvent.LOW_BATTERY_10,
            CapsuleEvent.LOW_BATTERY_5 ->
                AlertGroup.CHARGING_BATTERY
            else -> AlertGroup.QUICK_ALERTS
        }

    /**
     * Effective choice. [groupChoice]/[allChoice] null = no
     * stored choice ("Same as All" / never set). Excluded
     * surfaces (group null) only follow the pure-black toggle.
     */
    fun effectiveChoice(
        group: AlertGroup?,
        groupChoice: AlertColourChoice?,
        allChoice: AlertColourChoice?,
        pureBlackIsland: Boolean
    ): AlertColourChoice {
        if (group == null) {
            return if (pureBlackIsland) {
                AlertColourChoice.PURE_BLACK
            } else AlertColourChoice.DEFAULT
        }
        if (groupChoice != null) return groupChoice
        if (allChoice != null) return allChoice
        if (pureBlackIsland) return AlertColourChoice.PURE_BLACK
        return AlertColourChoice.DEFAULT
    }

    data class Resolved(
        val choice: AlertColourChoice,
        /** Null = caller keeps today's background exactly. */
        val bgArgb: Int?,
        /** Null = caller keeps today's arc; 0 = suppressed. */
        val arcArgb: Int?,
        /** Null = caller keeps today's accent. */
        val accentArgb: Int?,
        val textArgb: Int,
        val glyphArgb: Int
    ) {
        val pureBlack: Boolean
            get() = choice == AlertColourChoice.PURE_BLACK
        val isDefault: Boolean
            get() = choice == AlertColourChoice.DEFAULT
        /** Outline/glow suppressed under pure black. */
        val suppressOutlineGlow: Boolean get() = pureBlack
        val bg: Color? get() = bgArgb?.let { Color(it) }
        val arc: Color? get() = arcArgb?.let { Color(it) }
        val accent: Color? get() = accentArgb?.let { Color(it) }

        companion object {
            val DEFAULT = Resolved(
                AlertColourChoice.DEFAULT, null, null, null,
                0xFFFFFFFF.toInt(), 0xFFFFFFFF.toInt()
            )
        }
    }

    /**
     * Pure resolver. [dynamicPrimaryArgb]/[dynamicSurfaceArgb]
     * come from dynamicDarkColorScheme on API 31+; below 31
     * (or missing scheme) Material You falls back to Default.
     */
    fun resolve(
        choice: AlertColourChoice,
        sdkInt: Int,
        dynamicPrimaryArgb: Int? = null,
        dynamicSurfaceArgb: Int? = null
    ): Resolved = when (choice) {
        AlertColourChoice.DEFAULT -> Resolved.DEFAULT
        AlertColourChoice.PURE_BLACK -> Resolved(
            choice = choice,
            bgArgb = BLACK_ARGB,
            arcArgb = TRANSPARENT_ARGB,
            accentArgb = DIM_GLYPH_ARGB,
            textArgb = DIM_TEXT_ARGB,
            glyphArgb = DIM_GLYPH_ARGB
        )
        AlertColourChoice.MATERIAL_YOU -> {
            if (!materialYouAvailable(sdkInt) ||
                dynamicPrimaryArgb == null
            ) {
                Resolved.DEFAULT
            } else {
                val accent = vivid(dynamicPrimaryArgb)
                val base = dynamicSurfaceArgb
                    ?.let { blend(it, accent, 0.35f) }
                    ?: blend(BLACK_ARGB, accent, 0.22f)
                Resolved(
                    choice = choice,
                    bgArgb = capBackground(base),
                    arcArgb = accent,
                    accentArgb = accent,
                    textArgb = 0xFFFFFFFF.toInt(),
                    glyphArgb = 0xFFFFFFFF.toInt()
                )
            }
        }
        else -> {
            val accent = ACCENT_ARGB.getValue(choice)
            Resolved(
                choice = choice,
                bgArgb = capBackground(
                    blend(BLACK_ARGB, accent, 0.22f)
                ),
                arcArgb = accent,
                accentArgb = accent,
                textArgb = 0xFFFFFFFF.toInt(),
                glyphArgb = 0xFFFFFFFF.toInt()
            )
        }
    }

    /** Resolve from stored prefs for [group] (null = excluded). */
    fun resolveStored(
        group: AlertGroup?,
        groupStored: String?,
        allStored: String?,
        pureBlackIsland: Boolean,
        sdkInt: Int,
        dynamicPrimaryArgb: Int? = null,
        dynamicSurfaceArgb: Int? = null
    ): Resolved = resolve(
        effectiveChoice(
            group,
            AlertColourChoice.parse(groupStored),
            AlertColourChoice.parse(allStored),
            pureBlackIsland
        ),
        sdkInt, dynamicPrimaryArgb, dynamicSurfaceArgb
    )

    // ---- Colour math (ARGB ints, JVM-testable) ----

    fun luminance(argb: Int): Double {
        fun lin(c: Int): Double {
            val s = c / 255.0
            return if (s <= 0.03928) s / 12.92
            else ((s + 0.055) / 1.055).pow(2.4)
        }
        val r = (argb shr 16) and 0xFF
        val g = (argb shr 8) and 0xFF
        val b = argb and 0xFF
        return 0.2126 * lin(r) + 0.7152 * lin(g) +
            0.0722 * lin(b)
    }

    /** Blend [from] toward [to] by [fraction] (0..1), opaque. */
    fun blend(fromArgb: Int, toArgb: Int, fraction: Float): Int {
        val f = fraction.coerceIn(0f, 1f)
        fun ch(shift: Int): Int {
            val a = (fromArgb shr shift) and 0xFF
            val b = (toArgb shr shift) and 0xFF
            return (a + (b - a) * f).toInt().coerceIn(0, 255)
        }
        return (0xFF shl 24) or (ch(16) shl 16) or
            (ch(8) shl 8) or ch(0)
    }

    /** Darken toward black until luminance <= cap. */
    fun capBackground(argb: Int): Int {
        var out = argb or (0xFF shl 24)
        var guard = 0
        while (luminance(out) > BG_LUMINANCE_CAP && guard < 40) {
            out = blend(out, BLACK_ARGB, 0.18f)
            guard++
        }
        return out
    }

    /** Keep a dynamic primary vivid: lift very dark primaries. */
    fun vivid(argb: Int): Int {
        var out = argb or (0xFF shl 24)
        var guard = 0
        while (luminance(out) < 0.06 && guard < 20) {
            out = blend(out, 0xFFFFFFFF.toInt(), 0.18f)
            guard++
        }
        return out
    }

    fun isNearWhite(argb: Int): Boolean {
        val r = (argb shr 16) and 0xFF
        val g = (argb shr 8) and 0xFF
        val b = argb and 0xFF
        val spread = maxOf(r, g, b) - minOf(r, g, b)
        return luminance(argb) > 0.72 && spread < 42
    }

    /**
     * Pure-black glyph/text mapping: near-white dims to a
     * readable neutral (off-events to grey); event accents and
     * semantic colours pass through untouched. Non-pure-black
     * choices return the colour unchanged.
     */
    fun dimForPureBlack(
        argb: Int,
        resolved: Resolved,
        offEvent: Boolean = false,
        semantic: Boolean = false
    ): Int {
        if (!resolved.pureBlack || semantic) return argb
        if (!isNearWhite(argb)) return argb
        val alpha = argb and (0xFF shl 24)
        val base = if (offEvent) OFF_GREY_ARGB else DIM_GLYPH_ARGB
        return alpha or (base and 0x00FFFFFF)
    }

    /** Label shown on a group row for its effective choice. */
    fun rowLabel(
        groupChoice: AlertColourChoice?,
        allChoice: AlertColourChoice?,
        pureBlackIsland: Boolean,
        group: AlertGroup
    ): String {
        if (groupChoice != null) return groupChoice.label
        val eff = effectiveChoice(
            group, null, allChoice, pureBlackIsland
        )
        return "Same as All · ${eff.label}"
    }
}

/** Resolved colours for the card/capsule being composed. */
val LocalAlertColours =
    compositionLocalOf<AlertColours.Resolved?> { null }

/**
 * Reactive resolved colours for [group]: recomposes when the
 * alert-colour tick or the pure-black toggle flips (same
 * pattern as pureBlackIslandOn / animPresetTick).
 */
@Composable
fun rememberAlertColours(
    group: AlertGroup?
): AlertColours.Resolved {
    val context = LocalContext.current
    val tick by remember {
        IslandState.state.map {
            it.alertColourTick to it.pureBlackIsland
        }.distinctUntilChanged()
    }.collectAsState(
        initial = IslandState.state.value.let {
            it.alertColourTick to it.pureBlackIsland
        }
    )
    return remember(group, tick, context) {
        currentAlertColours(group, context)
    }
}

/** Non-composable read (overlay arc/shell, already reactive). */
fun currentAlertColours(
    group: AlertGroup?,
    context: android.content.Context
): AlertColours.Resolved {
    val sdk = Build.VERSION.SDK_INT
    var primary: Int? = null
    var surface: Int? = null
    if (AlertColours.materialYouAvailable(sdk)) {
        try {
            val scheme = dynamicDarkColorScheme(context)
            primary = scheme.primary.toArgb()
            surface = scheme.surfaceContainerLow.toArgb()
        } catch (t: Throwable) {
            primary = null
            surface = null
        }
    }
    return AlertColours.resolveStored(
        group = group,
        groupStored = group?.let { Prefs.alertColourGroup(it) },
        allStored = Prefs.alertColourAll,
        pureBlackIsland = Prefs.pureBlackIsland,
        sdkInt = sdk,
        dynamicPrimaryArgb = primary,
        dynamicSurfaceArgb = surface
    )
}

/** Dim a Compose colour under pure black (see ARGB version). */
fun Color.dimForPureBlack(
    resolved: AlertColours.Resolved,
    offEvent: Boolean = false,
    semantic: Boolean = false
): Color = Color(
    AlertColours.dimForPureBlack(
        toArgb(), resolved, offEvent, semantic
    )
)

/** Inner white-alpha fill routed through the resolved choice:
 *  Default = exact today, Pure black = halved (no bright
 *  surface), accent/Material You = accent tint. */
@Composable
fun alertFill(alpha: Float): Color {
    val r = LocalAlertColours.current
    return when {
        r == null || r.isDefault ->
            Color.White.copy(alpha = alpha)
        r.pureBlack ->
            Color.White.copy(alpha = alpha * 0.55f)
        else -> (r.accent ?: Color.White)
            .copy(alpha = (alpha * 1.7f).coerceAtMost(0.85f))
    }
}

/** Solid-white surface (slider fill, badge, knob): dimmed
 *  under pure black, accent under accent/Material You. */
@Composable
fun alertSolidWhite(): Color {
    val r = LocalAlertColours.current
    return when {
        r == null || r.isDefault -> Color.White
        r.pureBlack -> Color(AlertColours.DIM_GLYPH_ARGB)
        else -> r.accent ?: Color.White
    }
}

/** Inner card gradient: resolved bg replaces the default
 *  gradient; Default returns it untouched. */
@Composable
fun alertGradient(default: List<Color>): List<Color> {
    val r = LocalAlertColours.current
    val bg = r?.bg ?: return default
    if (r.pureBlack) return listOf(Color.Black, Color.Black)
    val top = Color(
        AlertColours.blend(
            r.bgArgb!!, r.accentArgb ?: r.bgArgb, 0.16f
        )
    )
    return listOf(top, bg)
}

/** Near-white button surface dimmed/tinted per choice;
 *  semantic colours pass through. */
fun alertSurface(
    colour: Color, resolved: AlertColours.Resolved?
): Color {
    if (resolved == null || resolved.isDefault) return colour
    val argb = colour.toArgb()
    val whiteish = AlertColours.isNearWhite(argb) ||
        (colour.alpha < 1f &&
            AlertColours.isNearWhite(argb or (0xFF shl 24)))
    if (!whiteish) return colour
    return if (resolved.pureBlack) {
        Color(AlertColours.DIM_GLYPH_ARGB)
            .copy(alpha = colour.alpha)
    } else {
        (resolved.accent ?: colour).copy(alpha = colour.alpha)
    }
}

/** Resolved shell bg or the caller's default exactly. */
@Composable
fun alertBg(default: Color): Color =
    LocalAlertColours.current?.bg ?: default

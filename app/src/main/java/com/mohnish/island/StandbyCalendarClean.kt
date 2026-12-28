package com.mohnish.island

import android.content.BroadcastReceiver
import androidx.activity.compose.setContent
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.BatteryManager
import android.os.Build
import android.provider.Settings
import android.service.dreams.DreamService
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import java.util.Calendar
import kotlin.math.roundToInt
import androidx.compose.animation.core.spring
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.graphics.asImageBitmap
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay

/**
 * v4.2.77 candidate module (NEW FILE ONLY — coordinator wires it):
 *
 *  1. StandBy charging clock — DreamService-ready, OLED true
 *     black, slow pixel-shift, time / date / battery. Extends
 *     Charging Cinema (V452.kt); does not replace it. Cinema is
 *     the plug-in moment, StandBy is the all-night surface.
 *  2. Calendar next-event pill logic — events are PASSED IN.
 *     This file reads no calendar and assumes no permission.
 *     ⚠️ PERMISSION DECISION NEEDED: READ_CALENDAR was removed
 *     from the manifest before (it is absent in v4.2.76; only
 *     insert-intents remain in SenseScanUi/QrPayload/Toolbox).
 *     Do NOT re-add it silently. Options, coordinator/owner
 *     picks ONE: (a) re-add READ_CALENDAR as an opt-in runtime
 *     permission behind a default-OFF toggle, requested only
 *     when the user turns Calendar pill on; (b) no permission —
 *     derive events from calendar reminder notifications the
 *     listener already sees (lossy: no title guarantee, only
 *     when a reminder fires); (c) no permission — user-pinned
 *     countdowns / scheduled pins only (already in app).
 *     Recommendation: (a) opt-in only, because (b) cannot
 *     promise "next event" truthfully. Until decided, this
 *     logic is source-agnostic and fully testable.
 *  3. Clean status bar policy — default OFF, Settings.Secure
 *     `icon_blacklist`, exact restore, ColorOS guard, never
 *     stuck. Same one-time WRITE_SECURE_SETTINGS grant path
 *     as HeadsUpBlock; Shizuku is grant-once only, never a
 *     runtime dependency.
 *
 * Locked rules honoured: minimalist (no extra text), battery
 * bands <20 #FF2D55 / 20–50 #FFC107 / >50 #22E570, uniform
 * 136x41dp collapsed pill, no INTERNET, single process,
 * important messages are popups (status strings here are for
 * the coordinator's popup/row, never a toast from this file).
 */

// =====================================================================
// 1. STANDBY CHARGING CLOCK
// =====================================================================

object StandByLogic {

    /** StandBy is opt-in. Never default-on. */
    const val DEFAULT_ENABLED = false

    /** Pixel-shift grid half-extent (dp). Invisible, burn-in real. */
    const val SHIFT_MAX_DP = 6

    /** Content alpha floor at night / full charge (OLED dim). */
    const val DIM_ALPHA = 0.55f
    const val FULL_ALPHA = 1.0f

    enum class ExitReason {
        UNPLUGGED, CALL, UNLOCKED, USER_TAP, DISABLED,
        SCHEDULE_ENDED, NONE
    }

    data class Input(
        val enabled: Boolean = DEFAULT_ENABLED,
        val plugged: Boolean = false,
        val charging: Boolean = false,
        val batteryPct: Int? = null,
        val callActive: Boolean = false,
        val locked: Boolean = true,
        /** True when launched by the system as a Dream. The
         *  system already decided idle+charging policy; we
         *  only gate on our own toggle + call safety. */
        val fromDreamService: Boolean = false,
        /** Manual preview from Settings: show even unplugged. */
        val preview: Boolean = false,
        /** Inside the user's StandBy schedule window (or no
         *  schedule set). Manual preview/open bypasses it;
         *  dream + fallback auto-activation obey it. */
        val scheduleActive: Boolean = true
    )

    /**
     * Show policy. Dream path: system owns idle detection, so
     * plugged is not re-demanded (a Dream can legitimately run
     * on battery if the user picked "while charging or docked"
     * variants) — but our toggle and call safety still gate.
     * Non-dream path (lock wake style): plugged + locked only,
     * same family as ChargingCinemaLogic.lockWakeAllowed.
     */
    fun shouldShow(input: Input): Boolean {
        if (!input.enabled && !input.preview) return false
        if (input.callActive) return false
        if (input.preview) return true
        if (!input.scheduleActive) return false
        if (input.fromDreamService) return true
        return input.plugged && input.locked
    }

    fun exitReason(
        input: Input, userTapped: Boolean = false
    ): ExitReason = when {
        userTapped && !input.fromDreamService -> ExitReason.USER_TAP
        !input.enabled && !input.preview -> ExitReason.DISABLED
        input.callActive -> ExitReason.CALL
        !input.preview && !input.scheduleActive ->
            ExitReason.SCHEDULE_ENDED
        !input.fromDreamService && !input.preview &&
            !input.plugged -> ExitReason.UNPLUGGED
        !input.fromDreamService && !input.preview &&
            !input.locked -> ExitReason.UNLOCKED
        else -> ExitReason.NONE
    }

    /**
     * Burn-in pixel shift: one step per minute, walking a
     * deterministic 5x5-ish orbit inside ±[SHIFT_MAX_DP]dp.
     * Stepping on the minute boundary hides the move inside
     * the clock's own redraw — no visible jump, no extra
     * wakeups (the minute tick already exists). Every offset
     * is visited before repeating, so no glyph edge sits on
     * one pixel row all night. Pure: same minute, same offset.
     */
    fun pixelShift(epochMinute: Long): Pair<Int, Int> {
        // 13-point orbit, max |6|dp, centre visited once/cycle.
        val orbit = arrayOf(
            0 to 0, 3 to -2, 6 to 0, 3 to 3, 0 to 6,
            -3 to 3, -6 to 0, -3 to -3, 0 to -6, 5 to -5,
            -5 to 5, -5 to -5, 5 to 5
        )
        val idx = ((epochMinute % orbit.size) + orbit.size) %
            orbit.size
        return orbit[idx.toInt()]
    }

    /** Locked battery band colour (ARGB). Null pct -> white. */
    fun bandArgb(batteryPct: Int?): Int = when {
        batteryPct == null -> 0xFFFFFFFF.toInt()
        batteryPct < 20 -> 0xFFFF2D55.toInt()
        batteryPct <= 50 -> 0xFFFFC107.toInt()
        else -> 0xFF22E570.toInt()
    }

    /**
     * Content brightness policy (alpha, layered under the
     * window-brightness override in StandByBrightnessLogic;
     * alpha keeps the black truly black on OLED). Night
     * hours and a full
     * battery both dim — nothing left to watch at 100%.
     */
    fun contentAlpha(hour24: Int, batteryPct: Int?): Float {
        val night = hour24 >= 23 || hour24 < 6
        val full = (batteryPct ?: 0) >= 100
        return when {
            night && full -> DIM_ALPHA
            night -> 0.75f
            full -> 0.8f
            else -> FULL_ALPHA
        }
    }

    /** Delay to the next redraw boundary. Minute-aligned by
     *  default (one wakeup/minute); second-aligned only when
     *  the user explicitly shows seconds. Never a fixed poll. */
    fun nextTickDelayMs(nowMs: Long, showSeconds: Boolean): Long {
        val period = if (showSeconds) 1_000L else 60_000L
        val rem = ((nowMs % period) + period) % period
        // +30ms past the boundary so the new minute is certain.
        return (period - rem + 30L).coerceIn(30L, period + 30L)
    }

    data class ClockFields(
        val hour24: Int, val minute: Int, val second: Int,
        /** 1=Sunday .. 7=Saturday (Calendar convention). */
        val dayOfWeek: Int, val dayOfMonth: Int,
        /** 1..12 */ val month: Int, val year: Int = 2026
    )

    fun fieldsAt(nowMs: Long): ClockFields {
        val c = Calendar.getInstance().apply { timeInMillis = nowMs }
        return ClockFields(
            hour24 = c.get(Calendar.HOUR_OF_DAY),
            minute = c.get(Calendar.MINUTE),
            second = c.get(Calendar.SECOND),
            dayOfWeek = c.get(Calendar.DAY_OF_WEEK),
            dayOfMonth = c.get(Calendar.DAY_OF_MONTH),
            month = c.get(Calendar.MONTH) + 1,
            year = c.get(Calendar.YEAR)
        )
    }

    /** "9:41" / "21:41" (+":07" when seconds shown). No AM/PM
     *  clutter on the big clock; date line carries context. */
    fun timeText(f: ClockFields, use24h: Boolean,
                 showSeconds: Boolean = false): String {
        val h = if (use24h) f.hour24
            else ((f.hour24 + 11) % 12) + 1
        val base = "%d:%02d".format(h, f.minute)
        return if (showSeconds) "%s:%02d".format(base, f.second)
            else base
    }

    private val DAYS = arrayOf(
        "Sunday", "Monday", "Tuesday", "Wednesday",
        "Thursday", "Friday", "Saturday"
    )
    private val MONTHS = arrayOf(
        "Jan", "Feb", "Mar", "Apr", "May", "Jun",
        "Jul", "Aug", "Sep", "Oct", "Nov", "Dec"
    )

    /** "Tuesday, 30 Dec" — one line, nothing else. */
    fun dateText(f: ClockFields): String {
        val day = DAYS.getOrElse(f.dayOfWeek - 1) { "" }
        val mon = MONTHS.getOrElse(f.month - 1) { "" }
        return "$day, ${f.dayOfMonth} $mon"
    }

    /** Battery line: "82% · Charging" / "100% · Full" /
     *  "82%" unplugged preview. Null pct hides the line. */
    fun batteryText(pct: Int?, charging: Boolean,
                    plugged: Boolean): String? {
        if (pct == null) return null
        val p = pct.coerceIn(0, 100)
        return when {
            p >= 100 && plugged -> "100% · Full"
            charging -> "$p% · Charging"
            plugged -> "$p% · Plugged in"
            else -> "$p%"
        }
    }

    /** ETA text, same rounding family as Charging Cinema.
     *  Null when unknown/implausible — never invent a number. */
    fun etaText(remainMs: Long?, pct: Int?): String? {
        if (pct != null && pct >= 100) return null
        val ms = remainMs ?: return null
        if (ms !in 1..86_400_000L) return null
        val mins = ((ms + 30_000L) / 60_000L).toInt()
        return when {
            mins < 2 -> "~1 min to full"
            mins < 60 -> "~$mins min to full"
            else -> "~${mins / 60} h ${mins % 60} min to full"
        }
    }
}


/**
 * StandBy schedule: an optional daily window (minutes of
 * day) outside which StandBy never auto-activates — the
 * system dream finishes immediately and the charging
 * fallback does not launch. Default OFF = any time, exactly
 * the pre-schedule behaviour. A window whose end is before
 * its start wraps past midnight (22:00-06:00). Start is
 * inclusive, end exclusive, so 19:00-22:00 is live at
 * 19:00 and done at 22:00. Start == end means all day
 * (a zero-length window must never mean "never"). Manual
 * "Open StandBy now" and the Settings preview are the
 * user's explicit tap and are never gated.
 */
object StandByScheduleLogic {
    const val KEY_ENABLED = "standby_schedule_enabled"
    const val KEY_START_MIN = "standby_schedule_start_min"
    const val KEY_END_MIN = "standby_schedule_end_min"
    const val DEFAULT_ENABLED = false
    /** First window offered when the schedule is turned on. */
    const val DEFAULT_START_MIN = 22 * 60
    const val DEFAULT_END_MIN = 6 * 60
    const val MINUTES_PER_DAY = 24 * 60

    /** Any stored/crafted value -> a real minute of day. */
    fun normalize(minuteOfDay: Int): Int =
        ((minuteOfDay % MINUTES_PER_DAY) +
            MINUTES_PER_DAY) % MINUTES_PER_DAY

    fun minuteOfDay(hour24: Int, minute: Int): Int =
        normalize(hour24 * 60 + minute)

    fun isActive(
        enabled: Boolean, startMin: Int, endMin: Int,
        nowMin: Int
    ): Boolean {
        if (!enabled) return true
        val start = normalize(startMin)
        val end = normalize(endMin)
        val now = normalize(nowMin)
        return when {
            start == end -> true
            start < end -> now in start until end
            else -> now >= start || now < end
        }
    }

    /** "7:00 PM" / "19:00", matching the clock's own format. */
    fun format(minuteOfDay: Int, use24h: Boolean): String {
        val m = normalize(minuteOfDay)
        val h = m / 60
        val min = m % 60
        return if (use24h) "%d:%02d".format(h, min)
        else "%d:%02d %s".format(
            ((h + 11) % 12) + 1, min,
            if (h < 12) "AM" else "PM")
    }

    /** One short line for the collapsed row / schedule row. */
    fun summary(
        enabled: Boolean, startMin: Int, endMin: Int,
        use24h: Boolean
    ): String = if (!enabled) "Any time"
        else "${format(startMin, use24h)} – " +
            format(endMin, use24h)
}

/**
 * Features StandBy card collapse (owner screenshot: the
 * setup card was a wall of text/space). One row by
 * default. Setup steps appear on their own only while
 * setup is incomplete; everything else (preview, 24-hour,
 * schedule, auto-open) lives behind a tap to expand.
 */
object StandByCardLogic {
    fun stepsVisible(
        standbyOn: Boolean, dreamReady: Boolean,
        expanded: Boolean
    ): Boolean = standbyOn && (!dreamReady || expanded)

    fun detailsVisible(
        standbyOn: Boolean, expanded: Boolean
    ): Boolean = standbyOn && expanded

    /** The single subtitle line on the collapsed row. */
    fun subtitle(
        standbyOn: Boolean, dreamReady: Boolean,
        scheduleEnabled: Boolean, startMin: Int,
        endMin: Int, use24h: Boolean
    ): String = when {
        !standbyOn -> "Clock while charging"
        !dreamReady -> "Setup incomplete"
        scheduleEnabled -> StandByScheduleLogic.summary(
            true, startMin, endMin, use24h)
        else -> "On"
    }
}

/**
 * StandBy brightness (owner report: full-max panel, battery
 * drain). Root cause: the dream host only set a window
 * brightness at night; by day the surface inherited the
 * system brightness, which can be maximum. Fix: ALWAYS set
 * a per-window override (WindowManager.LayoutParams
 * .screenBrightness) while StandBy shows — never the system
 * setting, so leaving StandBy restores the user's own
 * brightness by construction, and the host also restores
 * the captured original explicitly on exit.
 *
 * Day and night remember SEPARATE values: a bright daytime
 * choice must not blast the bedroom at 2am, and a night
 * choice must not make the daytime clock unreadable. Until
 * the user adjusts a period, its low default applies.
 * The slider mapping is geometric so the low end (where
 * night use lives) gets fine control instead of the whole
 * bottom half of the rail being one jump.
 */
object StandByBrightnessLogic {
    /** Never 0: a black trap with an invisible control. */
    const val MIN = 0.01f
    const val MAX = 1.0f
    /** First-run defaults, before any user adjustment. */
    const val NIGHT_DEFAULT = 0.04f
    const val DAY_DEFAULT = 0.25f
    const val PREF_KEY_DAY = "standby_brightness_day"
    const val PREF_KEY_NIGHT = "standby_brightness_night"
    /** WindowManager BRIGHTNESS_OVERRIDE_NONE. */
    const val OVERRIDE_NONE = -1f

    /** Same night window as contentAlpha / palette. */
    fun isNight(hour24: Int): Boolean =
        hour24 >= 23 || hour24 < 6

    /** Stored value -> usable value, or null when unset.
     *  Unset is stored as a negative sentinel; NaN and
     *  non-positive junk also mean "never adjusted". */
    fun sanitizeStored(stored: Float?): Float? = when {
        stored == null || stored.isNaN() -> null
        stored <= 0f -> null
        else -> stored.coerceIn(MIN, MAX)
    }

    fun clamp(value: Float): Float =
        if (value.isNaN()) MIN else value.coerceIn(MIN, MAX)

    /** Effective brightness for an hour given the two
     *  remembered values (null = never adjusted). */
    fun resolve(
        hour24: Int, storedDay: Float?, storedNight: Float?
    ): Float = if (isNight(hour24))
        sanitizeStored(storedNight) ?: NIGHT_DEFAULT
    else
        sanitizeStored(storedDay) ?: DAY_DEFAULT

    fun resolvePeriod(night: Boolean, stored: Float?): Float =
        sanitizeStored(stored)
            ?: if (night) NIGHT_DEFAULT else DAY_DEFAULT

    /** Rail position -> brightness. [fractionFromTop] 0 is
     *  the top of the rail (brightest), 1 the bottom. */
    fun valueForFractionFromTop(fractionFromTop: Float): Float {
        val t = 1f - fractionFromTop.coerceIn(0f, 1f)
        // Geometric: halfway down the rail is ~0.10, so
        // 0.01..0.10 gets half the travel.
        return clamp(
            MIN * Math.pow(
                (MAX / MIN).toDouble(), t.toDouble()
            ).toFloat())
    }

    /** Brightness -> rail fill fraction (0 bottom, 1 top).
     *  Exact inverse of [valueForFractionFromTop]. */
    fun fractionForValue(value: Float): Float {
        val v = clamp(value)
        return (Math.log((v / MIN).toDouble()) /
            Math.log((MAX / MIN).toDouble()))
            .toFloat().coerceIn(0f, 1f)
    }

    fun percentText(value: Float): String =
        "${(clamp(value) * 100f).roundToInt()}%"
}

/** Immutable render state for [StandByClockContent]. */
data class StandByUiState(
    val timeText: String,
    val dateText: String,
    val batteryPct: Int?,
    val batteryText: String?,
    val etaText: String?,
    val bandArgb: Int,
    val contentAlpha: Float,
    val shiftXdp: Int,
    val shiftYdp: Int,
    /** Render-only facts for the charging/night faces.
     *  Defaulted so existing constructions stay valid. */
    val charging: Boolean = false,
    val plugged: Boolean = false,
    /** 23:00-06:00, same window as contentAlpha dimming. */
    val night: Boolean = false,
    val hour24: Int = 21,
    val minute: Int = 41,
    val dayOfMonth: Int = 30,
    val month: Int = 12,
    val year: Int = 2026
)

object StandByStateFactory {
    fun from(
        nowMs: Long, batteryPct: Int?, charging: Boolean,
        plugged: Boolean, etaMs: Long? = null,
        use24h: Boolean = false, showSeconds: Boolean = false
    ): StandByUiState {
        val f = StandByLogic.fieldsAt(nowMs)
        val (dx, dy) = StandByLogic.pixelShift(nowMs / 60_000L)
        return StandByUiState(
            timeText = StandByLogic.timeText(f, use24h, showSeconds),
            dateText = StandByLogic.dateText(f),
            batteryPct = batteryPct?.coerceIn(0, 100),
            batteryText = StandByLogic.batteryText(
                batteryPct, charging, plugged),
            etaText = StandByLogic.etaText(etaMs, batteryPct),
            bandArgb = StandByLogic.bandArgb(batteryPct),
            contentAlpha = StandByLogic.contentAlpha(
                f.hour24, batteryPct),
            shiftXdp = dx, shiftYdp = dy,
            charging = charging, plugged = plugged,
            night = f.hour24 >= 23 || f.hour24 < 6,
            hour24 = f.hour24, minute = f.minute,
            dayOfMonth = f.dayOfMonth, month = f.month,
            year = f.year
        )
    }
}

/**
 * StandBy templates (v4.2.81, owner order): the four
 * premium preview designs of 2026-12-27 are now the ONLY
 * faces — Mist GT (supercar in fog), RISE (crimson hero),
 * Discipline (samurai analog), Eclipse (astronaut) — plus
 * the user's own photo. Original artwork plates (no
 * copies, no logos); clock / date / battery are LIVE
 * native layers over the plate, never baked into it.
 * The old Aurora/Halo/Stack/Editorial faces are removed.
 * Swipe or tap dots to change face; choice persists.
 * Night dim + window brightness + schedule unchanged.
 */
enum class StandByClockStyle(
    val label: String, val plateRes: Int
) {
    MIST_GT("Mist GT", R.drawable.standby_mist_gt),
    RISE("RISE", R.drawable.standby_rise),
    DISCIPLINE("Discipline", R.drawable.standby_discipline),
    ECLIPSE("Eclipse", R.drawable.standby_eclipse),
    CUSTOM("My photo", 0)
}

enum class StandByTimePosition(val label: String) {
    TOP("Top"), CENTER("Centre"), BOTTOM("Bottom")
}

enum class StandByTimeStyle(val label: String) {
    THIN("Thin"), BOLD("Bold"),
    SERIF("Serif"), ANALOG("Analog")
}

/** Custom-photo face settings. Defaults are the automated
 *  choice made at upload (darkest zone, contrast dim);
 *  every field is user-editable on the StandBy page. */
data class StandByCustomSettings(
    val position: StandByTimePosition =
        StandByTimePosition.TOP,
    val style: StandByTimeStyle = StandByTimeStyle.THIN,
    /** Black overlay over the photo, 0..0.75. */
    val dim: Float = 0.35f,
    /** Crop zoom 1..2.5 and pan -0.5..0.5 (fractions). */
    val zoom: Float = 1f,
    val offsetX: Float = 0f,
    val offsetY: Float = 0f
) {
    fun sanitized() = copy(
        dim = if (dim.isNaN()) 0.35f
            else dim.coerceIn(0f, 0.75f),
        zoom = if (zoom.isNaN()) 1f
            else zoom.coerceIn(1f, 2.5f),
        offsetX = if (offsetX.isNaN()) 0f
            else offsetX.coerceIn(-0.5f, 0.5f),
        offsetY = if (offsetY.isNaN()) 0f
            else offsetY.coerceIn(-0.5f, 0.5f))
}

object StandByCustomLogic {
    /** Automated placement: white type goes in the darkest
     *  of the top/centre/bottom zones. [zones] = mean
     *  luminance 0..1 of each zone, top first. */
    fun autoPosition(zones: List<Float>):
        StandByTimePosition {
        if (zones.size < 3) return StandByTimePosition.TOP
        val darkest = zones.indices.minByOrNull {
            zones[it] } ?: 0
        return StandByTimePosition.entries[darkest]
    }

    /** Contrast dim for a zone luminance: bright zones get
     *  a stronger veil so white type always reads, dark
     *  zones keep the photo almost untouched. */
    fun autoDim(zoneLuminance: Float): Float {
        val l = if (zoneLuminance.isNaN()) 0.4f
            else zoneLuminance.coerceIn(0f, 1f)
        return (0.08f + 0.62f * l).coerceIn(0.08f, 0.70f)
    }

    fun autoSettings(zones: List<Float>):
        StandByCustomSettings {
        val pos = autoPosition(zones)
        val lum = zones.getOrElse(pos.ordinal) { 0.4f }
        return StandByCustomSettings(
            position = pos, dim = autoDim(lum))
    }

    /** Mean luminance of the three clock zones of a
     *  sampled pixel grid (ARGB ints, row-major). */
    fun zoneLuminances(
        pixels: IntArray, width: Int, height: Int
    ): List<Float> {
        if (width <= 0 || height <= 0 ||
            pixels.isEmpty()) return listOf(0.4f, 0.4f, 0.4f)
        val bands = listOf(
            0.06f to 0.30f, 0.38f to 0.62f, 0.66f to 0.88f)
        return bands.map { (from, to) ->
            val y0 = (height * from).toInt()
                .coerceIn(0, height - 1)
            val y1 = (height * to).toInt()
                .coerceIn(y0 + 1, height)
            var sum = 0.0; var n = 0
            var y = y0
            while (y < y1) {
                var x = 0
                while (x < width) {
                    val p = pixels[y * width + x]
                    val r = (p shr 16) and 0xFF
                    val g = (p shr 8) and 0xFF
                    val b = p and 0xFF
                    sum += (0.2126 * r + 0.7152 * g +
                        0.0722 * b) / 255.0
                    n++; x += 4
                }
                y += 4
            }
            if (n == 0) 0.4f else (sum / n).toFloat()
        }
    }
}

/**
 * The user's StandBy photo: one file in app-private
 * storage (filesDir/standby/custom.webp), downscaled +
 * WebP so it stays small, included in backup. Upload is
 * fully automated: EXIF rotation, resize, darkest-zone
 * clock placement and contrast dim are chosen for the
 * user; the page lets them adjust afterwards.
 */
object StandByCustomPhoto {
    const val DIR = "standby"
    const val FILE = "custom.webp"
    private const val MAX_DIM = 1440

    fun file(context: Context) =
        java.io.File(java.io.File(context.filesDir, DIR), FILE)

    fun exists(context: Context): Boolean =
        try { file(context).let { it.isFile && it.length() > 0 } }
        catch (t: Throwable) { false }

    fun delete(context: Context) {
        try { file(context).delete() } catch (t: Throwable) { }
    }

    /** Decode the stored photo, downsampled to [maxWidth]. */
    fun decode(
        context: Context, maxWidth: Int = 900
    ): android.graphics.Bitmap? = try {
        val f = file(context)
        if (!f.isFile) null else {
            val bounds = android.graphics.BitmapFactory
                .Options().apply { inJustDecodeBounds = true }
            android.graphics.BitmapFactory.decodeFile(
                f.absolutePath, bounds)
            var sample = 1
            while (bounds.outWidth / (sample * 2) >= maxWidth) {
                sample *= 2
            }
            android.graphics.BitmapFactory.decodeFile(
                f.absolutePath,
                android.graphics.BitmapFactory.Options().apply {
                    inSampleSize = sample
                })
        }
    } catch (t: Throwable) { null }

    /**
     * Import [uri] as the custom photo. Returns the
     * automated settings, or null when the image cannot
     * be read (caller shows a popup, never a toast).
     */
    fun import(
        context: Context, uri: android.net.Uri
    ): StandByCustomSettings? = try {
        val resolver = context.contentResolver
        val bounds = android.graphics.BitmapFactory
            .Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(uri)?.use {
            android.graphics.BitmapFactory.decodeStream(
                it, null, bounds)
        }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
            null
        } else {
            var sample = 1
            while (maxOf(bounds.outWidth, bounds.outHeight) /
                (sample * 2) >= MAX_DIM) sample *= 2
            var bmp = resolver.openInputStream(uri)?.use {
                android.graphics.BitmapFactory.decodeStream(
                    it, null,
                    android.graphics.BitmapFactory.Options()
                        .apply { inSampleSize = sample })
            }
            if (bmp == null) null else {
                // EXIF rotation (gallery photos).
                val rotation = try {
                    resolver.openInputStream(uri)?.use {
                        android.media.ExifInterface(it)
                            .getAttributeInt(
                                android.media.ExifInterface
                                    .TAG_ORIENTATION,
                                android.media.ExifInterface
                                    .ORIENTATION_NORMAL)
                    } ?: android.media.ExifInterface
                        .ORIENTATION_NORMAL
                } catch (t: Throwable) {
                    android.media.ExifInterface
                        .ORIENTATION_NORMAL
                }
                val degrees = when (rotation) {
                    android.media.ExifInterface
                        .ORIENTATION_ROTATE_90 -> 90f
                    android.media.ExifInterface
                        .ORIENTATION_ROTATE_180 -> 180f
                    android.media.ExifInterface
                        .ORIENTATION_ROTATE_270 -> 270f
                    else -> 0f
                }
                if (degrees != 0f) {
                    val m = android.graphics.Matrix()
                        .apply { postRotate(degrees) }
                    bmp = android.graphics.Bitmap.createBitmap(
                        bmp, 0, 0, bmp.width, bmp.height,
                        m, true)
                }
                // Cap the long edge; keep aspect (the face
                // centre-crops, zoom/pan are user edits).
                val longEdge = maxOf(bmp.width, bmp.height)
                if (longEdge > MAX_DIM) {
                    val scale = MAX_DIM.toFloat() / longEdge
                    bmp = android.graphics.Bitmap
                        .createScaledBitmap(
                            bmp,
                            (bmp.width * scale).toInt()
                                .coerceAtLeast(1),
                            (bmp.height * scale).toInt()
                                .coerceAtLeast(1), true)
                }
                val dir = java.io.File(context.filesDir, DIR)
                dir.mkdirs()
                val out = java.io.File(dir, FILE)
                val tmp = java.io.File(dir, "$FILE.tmp")
                tmp.outputStream().use { stream ->
                    @Suppress("DEPRECATION")
                    bmp.compress(
                        android.graphics.Bitmap
                            .CompressFormat.WEBP, 82, stream)
                }
                if (!tmp.renameTo(out)) {
                    tmp.copyTo(out, overwrite = true)
                    tmp.delete()
                }
                // Automated placement + contrast.
                val smallW = 72
                val smallH = (72f * bmp.height / bmp.width)
                    .toInt().coerceIn(24, 220)
                val small = android.graphics.Bitmap
                    .createScaledBitmap(bmp, smallW, smallH, true)
                val pixels = IntArray(smallW * smallH)
                small.getPixels(
                    pixels, 0, smallW, 0, 0, smallW, smallH)
                StandByCustomLogic.autoSettings(
                    StandByCustomLogic.zoneLuminances(
                        pixels, smallW, smallH))
            }
        }
    } catch (t: Throwable) { null }
}

@Composable
fun StandByClockContent(
    state: StandByUiState,
    landscape: Boolean = false,
    modifier: Modifier = Modifier,
    onTap: (() -> Unit)? = null,
    nextEvent: (@Composable () -> Unit)? = null,
    footer: (@Composable () -> Unit)? = null,
    initialStyle: StandByClockStyle =
        StandByClockStyle.MIST_GT,
    onStyleChange: ((StandByClockStyle) -> Unit)? = null,
    showChrome: Boolean = true,
    brightness: Float? = null,
    onBrightnessChange: ((Float) -> Unit)? = null,
    /** Custom-photo settings; null = read the stored ones
     *  (the StandBy page passes live edits). */
    customSettings: StandByCustomSettings? = null,
    /** Screenshot/test override for the custom photo. */
    customBitmap: androidx.compose.ui.graphics
        .ImageBitmap? = null
) {
    val alpha = state.contentAlpha
    val night = state.night
    val context = androidx.compose.ui.platform
        .LocalContext.current
    val storedCustom = remember {
        try { Prefs.standbyCustomSettings }
        catch (t: Throwable) { StandByCustomSettings() }
    }
    val custom = (customSettings ?: storedCustom).sanitized()
    val hasPhoto = customBitmap != null ||
        remember { StandByCustomPhoto.exists(context) }
    val styles = remember(hasPhoto) {
        StandByClockStyle.entries.filter {
            it != StandByClockStyle.CUSTOM || hasPhoto
        }
    }
    val startStyle = if (initialStyle in styles) initialStyle
        else StandByClockStyle.MIST_GT
    val pagerState = androidx.compose.foundation.pager
        .rememberPagerState(
            initialPage = styles.indexOf(startStyle)
                .coerceAtLeast(0),
            pageCount = { styles.size })
    val scope = rememberCoroutineScope()
    var chromeTick by remember { mutableIntStateOf(0) }
    var chromeAwake by remember { mutableStateOf(showChrome) }
    LaunchedEffect(chromeTick) {
        if (chromeTick > 0) chromeAwake = true
        delay(2_600L)
        chromeAwake = false
    }
    val chrome by animateFloatAsState(
        if (chromeAwake) 1f else 0f, tween(650),
        label = "standbyChrome")
    LaunchedEffect(pagerState.settledPage) {
        styles.getOrNull(pagerState.settledPage)?.let {
            onStyleChange?.invoke(it)
        }
    }
    LaunchedEffect(pagerState.isScrollInProgress) {
        if (pagerState.isScrollInProgress) chromeTick++
    }
    var entered by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { entered = true }
    val entrance by animateFloatAsState(
        if (entered) 1f else 0f,
        tween(700, easing = FastOutSlowInEasing),
        label = "standbyEntrance")
    // Custom photo decoded off the main thread, once.
    val loadedPhoto by androidx.compose.runtime
        .produceState<androidx.compose.ui.graphics
            .ImageBitmap?>(customBitmap, hasPhoto) {
            if (customBitmap == null && hasPhoto) {
                value = kotlinx.coroutines.withContext(
                    kotlinx.coroutines.Dispatchers.IO) {
                    StandByCustomPhoto.decode(context)
                        ?.asImageBitmap()
                }
            }
        }

    BoxWithConstraints(
        modifier.fillMaxSize()
            .background(Color.Black)
            .then(
                if (onTap != null) Modifier.clickable {
                    chromeTick++
                    onTap()
                } else Modifier.clickable { chromeTick++ }
            )
    ) {
        val shiftX = (state.shiftXdp * 2 / 3).dp
        val shiftY = (state.shiftYdp * 2 / 3).dp
        Box(
            Modifier.fillMaxSize()
                .offset(shiftX, shiftY)
                .graphicsLayer {
                    this.alpha = entrance
                    translationY = (1f - entrance) * 24f
                }
        ) {
            androidx.compose.foundation.pager.HorizontalPager(
                state = pagerState,
                modifier = Modifier.fillMaxSize(),
                flingBehavior = androidx.compose.foundation
                    .pager.PagerDefaults.flingBehavior(
                        state = pagerState,
                        snapAnimationSpec = spring(
                            dampingRatio = 0.86f,
                            stiffness = 300f))
            ) { page ->
                val offset = (
                    (pagerState.currentPage - page) +
                        pagerState.currentPageOffsetFraction)
                Box(
                    Modifier.fillMaxSize().graphicsLayer {
                        translationX = offset * size.width * 0.18f
                        this.alpha = 1f -
                            kotlin.math.abs(offset)
                                .coerceIn(0f, 1f) * 0.35f
                    }
                ) {
                    StandByTemplateFace(
                        style = styles[page],
                        state = state, alpha = alpha,
                        night = night, landscape = landscape,
                        customBitmap = loadedPhoto,
                        custom = custom,
                        nextEvent = nextEvent, footer = footer)
                }
            }
            if (chrome > 0.01f) {
                StandByStyleDots(
                    styles = styles,
                    styleIndex = pagerState.currentPage,
                    accent = Color.White,
                    alpha = alpha, chrome = chrome,
                    onSelect = { i ->
                        chromeTick++
                        scope.launch {
                            pagerState.animateScrollToPage(
                                i,
                                animationSpec = spring(
                                    dampingRatio = 0.86f,
                                    stiffness = 300f))
                        }
                    },
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = 14.dp)
                )
            }
            val railBrightness = brightness
            val railCallback = onBrightnessChange
            if (railBrightness != null &&
                railCallback != null) {
                StandByBrightnessRail(
                    brightness = railBrightness,
                    accent = Color.White,
                    chrome = chrome,
                    onChange = railCallback,
                    onInteract = { chromeTick++ },
                    modifier = Modifier
                        .align(Alignment.CenterEnd)
                        .padding(end = 2.dp)
                )
            }
        }
    }
}

/** "09:41" preview typography from the live state. */
private fun standByPreviewTime(state: StandByUiState): String {
    val parts = state.timeText.split(":")
    if (parts.size < 2) return state.timeText
    val h = parts[0].toIntOrNull() ?: return state.timeText
    return "%02d:%s".format(h, parts.drop(1).joinToString(":"))
}

/** "SUNDAY · 27 DECEMBER" from the live state. */
private fun standByPreviewDate(state: StandByUiState): String {
    val weekday = state.dateText.substringBefore(",")
        .trim().uppercase()
    val month = listOf(
        "JANUARY", "FEBRUARY", "MARCH", "APRIL", "MAY",
        "JUNE", "JULY", "AUGUST", "SEPTEMBER", "OCTOBER",
        "NOVEMBER", "DECEMBER"
    ).getOrElse(state.month - 1) { "" }
    return "$weekday · ${state.dayOfMonth} $month"
}

private val standByTextShadow =
    androidx.compose.ui.graphics.Shadow(
        color = Color.Black.copy(alpha = 0.45f),
        offset = Offset(0f, 3f), blurRadius = 16f)

/**
 * One template face: artwork plate full-bleed, live
 * clock/date over it, live battery pill at the bottom —
 * the preview composition, with real values.
 */
@Composable
private fun StandByTemplateFace(
    style: StandByClockStyle,
    state: StandByUiState,
    alpha: Float,
    night: Boolean,
    landscape: Boolean,
    customBitmap: androidx.compose.ui.graphics.ImageBitmap?,
    custom: StandByCustomSettings,
    nextEvent: (@Composable () -> Unit)?,
    footer: (@Composable () -> Unit)?
) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val w = maxWidth.value
        val h = maxHeight.value
        // ---- artwork plate ----
        if (style == StandByClockStyle.CUSTOM) {
            if (customBitmap != null) {
                androidx.compose.foundation.Image(
                    bitmap = customBitmap,
                    contentDescription = null,
                    contentScale = androidx.compose.ui.layout
                        .ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                        .graphicsLayer {
                            scaleX = custom.zoom
                            scaleY = custom.zoom
                            translationX =
                                custom.offsetX * size.width
                            translationY =
                                custom.offsetY * size.height
                        })
            } else {
                Box(
                    Modifier.fillMaxSize().background(
                        Brush.verticalGradient(listOf(
                            Color(0xFF1B2432),
                            Color(0xFF05070B)))))
            }
        } else {
            androidx.compose.foundation.Image(
                painter = androidx.compose.ui.res
                    .painterResource(style.plateRes),
                contentDescription = null,
                contentScale = androidx.compose.ui.layout
                    .ContentScale.Crop,
                modifier = Modifier.fillMaxSize())
        }
        // Contrast / night veil. Custom dim is the user's
        // (auto-set at upload); templates get a whisper by
        // day and a real veil at night.
        val veil = when {
            style == StandByClockStyle.CUSTOM ->
                if (night) maxOf(custom.dim, 0.45f)
                else custom.dim
            night -> 0.42f
            style == StandByClockStyle.DISCIPLINE -> 0.10f
            else -> 0.06f
        }
        if (veil > 0.01f) {
            Box(Modifier.fillMaxSize()
                .background(Color.Black.copy(alpha = veil)))
        }

        val analog = style == StandByClockStyle.DISCIPLINE ||
            (style == StandByClockStyle.CUSTOM &&
                custom.style == StandByTimeStyle.ANALOG)
        val clockTopFraction = when {
            landscape -> 0.10f
            style == StandByClockStyle.DISCIPLINE -> 0.20f
            style == StandByClockStyle.CUSTOM -> when (
                custom.position) {
                StandByTimePosition.TOP -> 0.11f
                StandByTimePosition.CENTER -> 0.36f
                StandByTimePosition.BOTTOM -> 0.62f
            }
            else -> 0.11f
        }
        Column(
            Modifier.fillMaxWidth()
                .offset(y = (h * clockTopFraction).dp)
                .padding(horizontal = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            if (analog) {
                val dial = if (landscape) h * 0.52f
                    else minOf(w * 0.62f, h * 0.34f)
                StandByAnalogDial(
                    state, alpha, Modifier.size(dial.dp))
                Spacer(Modifier.height(18.dp))
            } else {
                val timeStyle = if (
                    style == StandByClockStyle.CUSTOM
                ) custom.style else StandByTimeStyle.THIN
                val sizeSp = if (landscape) h * 0.30f
                    else w * 0.255f
                AnimatedContent(
                    targetState = standByPreviewTime(state),
                    transitionSpec = {
                        fadeIn(tween(420)).togetherWith(
                            fadeOut(tween(300)))
                    },
                    label = "standbyTimeRoll"
                ) { text ->
                    val scale = if (text.length > 5)
                        5.4f / text.length else 1f
                    Text(
                        text,
                        style = TextStyle(
                            fontFamily = when (timeStyle) {
                                StandByTimeStyle.SERIF ->
                                    NoteSerifFont
                                else -> IslandFont
                            },
                            fontSize = (sizeSp * scale).sp,
                            fontWeight = when (timeStyle) {
                                StandByTimeStyle.BOLD ->
                                    FontWeight.Bold
                                else -> FontWeight.Normal
                            },
                            letterSpacing = 1.sp,
                            lineHeight = (sizeSp * scale).sp,
                            fontFeatureSettings = "tnum",
                            shadow = standByTextShadow),
                        color = Color.White.copy(alpha = alpha),
                        textAlign = TextAlign.Center,
                        maxLines = 1, softWrap = false)
                }
                Spacer(Modifier.height(10.dp))
            }
            Text(
                standByPreviewDate(state),
                style = TextStyle(
                    fontFamily = IslandFont,
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.Medium,
                    letterSpacing = 3.4.sp,
                    shadow = standByTextShadow),
                color = Color.White.copy(alpha = 0.92f * alpha),
                textAlign = TextAlign.Center,
                maxLines = 1, softWrap = false)
            if (nextEvent != null) {
                Spacer(Modifier.height(14.dp))
                nextEvent()
            }
            if (footer != null) {
                Spacer(Modifier.height(8.dp))
                footer()
            }
        }

        // ---- live battery pill (preview grammar) ----
        state.batteryText?.let { battery ->
            Row(
                Modifier.align(Alignment.BottomCenter)
                    .padding(bottom = if (landscape) 22.dp
                        else 44.dp)
                    .clip(CircleShape)
                    .background(
                        Color.Black.copy(alpha = 0.30f))
                    .border(
                        1.dp,
                        Color.White.copy(alpha = 0.35f * alpha),
                        CircleShape)
                    .padding(
                        horizontal = 18.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center
            ) {
                if ((state.batteryPct ?: 0) >= 100 &&
                    state.plugged) {
                    StandByCheck(Color.White, alpha)
                } else if (state.charging || state.plugged) {
                    StandByBolt(Color.White, alpha)
                }
                if (state.charging || state.plugged) {
                    Spacer(Modifier.width(7.dp))
                }
                Text(
                    (battery + (state.etaText?.let {
                        " · $it" } ?: "")).uppercase(),
                    style = TextStyle(
                        fontFamily = IslandFont,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Medium,
                        letterSpacing = 2.2.sp,
                        fontFeatureSettings = "tnum",
                        shadow = standByTextShadow),
                    color = Color.White.copy(alpha = alpha),
                    maxLines = 1, softWrap = false)
            }
        }
    }
}

/** Live analog dial (Discipline / custom analog): thin
 *  ring, quarter ticks, hour + minute hands. Static
 *  between minutes — no all-night animation loop. */
@Composable
private fun StandByAnalogDial(
    state: StandByUiState, alpha: Float, modifier: Modifier
) {
    Canvas(modifier) {
        val c = center
        val r = size.minDimension / 2f
        fun hand(angleDeg: Double, length: Float,
                 width: Float, colour: Color) {
            val a = Math.toRadians(angleDeg - 90.0)
            drawLine(
                colour,
                c,
                Offset(
                    c.x + (length * kotlin.math.cos(a))
                        .toFloat(),
                    c.y + (length * kotlin.math.sin(a))
                        .toFloat()),
                strokeWidth = width, cap = StrokeCap.Round)
        }
        // Soft shadow pass, then the dial itself.
        drawCircle(
            Color.Black.copy(alpha = 0.30f * alpha),
            r, Offset(c.x, c.y + r * 0.012f),
            style = Stroke(r * 0.008f))
        drawCircle(
            Color.White.copy(alpha = 0.88f * alpha),
            r, c, style = Stroke(r * 0.008f))
        for (i in 0 until 12) {
            val quarter = i % 3 == 0
            val a = Math.toRadians(i * 30.0 - 90.0)
            val inner = r * if (quarter) 0.90f else 0.94f
            drawLine(
                Color.White.copy(
                    alpha = (if (quarter) 0.95f else 0.55f)
                        * alpha),
                Offset(
                    c.x + (inner * kotlin.math.cos(a))
                        .toFloat(),
                    c.y + (inner * kotlin.math.sin(a))
                        .toFloat()),
                Offset(
                    c.x + (r * 0.985f * kotlin.math.cos(a))
                        .toFloat(),
                    c.y + (r * 0.985f * kotlin.math.sin(a))
                        .toFloat()),
                strokeWidth = r * 0.008f,
                cap = StrokeCap.Round)
        }
        val minuteAngle = state.minute * 6.0
        val hourAngle = (state.hour24 % 12) * 30.0 +
            state.minute * 0.5
        hand(hourAngle, r * 0.52f, r * 0.016f,
            Color.White.copy(alpha = 0.95f * alpha))
        hand(minuteAngle, r * 0.78f, r * 0.012f,
            Color.White.copy(alpha = 0.95f * alpha))
        drawCircle(
            Color.White.copy(alpha = alpha), r * 0.018f, c)
    }
}

/**
 * Minimalist brightness control: a sun glyph, a thin rail
 * and a thumb. Tap the rail to jump, drag vertically to
 * adjust (geometric mapping, fine control at the dim end).
 * The percent shows only while chrome is awake/dragging —
 * no permanent text. Faint-but-visible at idle.
 */
@Composable
private fun StandByBrightnessRail(
    brightness: Float,
    accent: Color,
    chrome: Float,
    onChange: (Float) -> Unit,
    onInteract: () -> Unit,
    modifier: Modifier = Modifier
) {
    var dragging by remember { mutableStateOf(false) }
    val railAlpha by animateFloatAsState(
        if (dragging) 1f else 0.32f + 0.68f * chrome,
        tween(400), label = "standbyBrightnessRail")
    val fraction =
        StandByBrightnessLogic.fractionForValue(brightness)
    val railHeightDp = 190f
    fun setFromY(yPx: Float, heightPx: Int) {
        if (heightPx <= 0) return
        onChange(
            StandByBrightnessLogic.valueForFractionFromTop(
                yPx / heightPx))
    }
    Column(
        modifier.width(56.dp),
        horizontalAlignment = Alignment.End
    ) {
        Text(
            StandByBrightnessLogic.percentText(brightness),
            style = TextStyle(
                fontFamily = IslandFont, fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                fontFeatureSettings = "tnum"),
            color = Color.White.copy(
                alpha = railAlpha *
                    if (dragging) 1f else chrome),
            maxLines = 1, softWrap = false,
            modifier = Modifier.padding(end = 4.dp)
        )
        Spacer(Modifier.height(4.dp))
        // Sun glyph, drawn (no icon font dependency).
        Canvas(
            Modifier.padding(end = 5.dp).size(18.dp)
        ) {
            val c = center
            val r = size.minDimension * 0.22f
            drawCircle(
                Color.White.copy(alpha = railAlpha), r, c)
            repeat(8) { i ->
                val a = Math.toRadians(i * 45.0)
                val inner = r * 1.7f
                val outer = r * 2.5f
                drawLine(
                    Color.White.copy(alpha = railAlpha),
                    Offset(
                        c.x + (inner * kotlin.math.cos(a))
                            .toFloat(),
                        c.y + (inner * kotlin.math.sin(a))
                            .toFloat()),
                    Offset(
                        c.x + (outer * kotlin.math.cos(a))
                            .toFloat(),
                        c.y + (outer * kotlin.math.sin(a))
                            .toFloat()),
                    strokeWidth = 2f, cap = StrokeCap.Round)
            }
        }
        Spacer(Modifier.height(8.dp))
        Box(
            Modifier.width(56.dp).height(railHeightDp.dp)
                .pointerInput(Unit) {
                    detectTapGestures { offset ->
                        onInteract()
                        setFromY(offset.y, size.height)
                    }
                }
                .pointerInput(Unit) {
                    detectVerticalDragGestures(
                        onDragStart = { offset ->
                            dragging = true
                            onInteract()
                            setFromY(offset.y, size.height)
                        },
                        onDragEnd = { dragging = false },
                        onDragCancel = { dragging = false }
                    ) { change, _ ->
                        change.consume()
                        setFromY(
                            change.position.y, size.height)
                    }
                }
        ) {
            // Track (centre ~14dp from the screen edge,
            // clear of the faces' 26dp content padding).
            Box(
                Modifier.align(Alignment.CenterEnd)
                    .padding(end = 12.dp)
                    .width(4.dp).fillMaxHeight()
                    .clip(CircleShape)
                    .background(
                        Color.White.copy(
                            alpha = 0.20f * railAlpha))
            )
            // Fill up to the current value.
            Box(
                Modifier.align(Alignment.BottomEnd)
                    .padding(end = 12.dp)
                    .width(4.dp)
                    .fillMaxHeight(fraction)
                    .clip(CircleShape)
                    .background(
                        accent.copy(alpha = railAlpha))
            )
            // Thumb.
            Box(
                Modifier.align(Alignment.BottomEnd)
                    .padding(
                        end = 7.dp,
                        bottom = (railHeightDp * fraction -
                            7f).coerceIn(
                                0f, railHeightDp - 14f).dp)
                    .size(14.dp)
                    .clip(CircleShape)
                    .background(
                        Color.White.copy(alpha = railAlpha))
            )
        }
    }
}

@Composable
private fun StandByBolt(colour: Color, alpha: Float) {
    Canvas(Modifier.size(width = 13.dp, height = 18.dp)) {
        val w = size.width
        val h = size.height
        val path = Path().apply {
            moveTo(w * 0.58f, 0f)
            lineTo(w * 0.12f, h * 0.56f)
            lineTo(w * 0.42f, h * 0.56f)
            lineTo(w * 0.34f, h)
            lineTo(w * 0.88f, h * 0.42f)
            lineTo(w * 0.56f, h * 0.42f)
            close()
        }
        drawPath(path, colour.copy(alpha = alpha))
    }
    Spacer(Modifier.height(3.dp))
}

/** Full-charge check: quiet completion, replaces the bolt. */
@Composable
private fun StandByCheck(colour: Color, alpha: Float) {
    Canvas(Modifier.size(width = 20.dp, height = 15.dp)) {
        val w = size.width
        val h = size.height
        val path = Path().apply {
            moveTo(w * 0.06f, h * 0.55f)
            lineTo(w * 0.38f, h * 0.92f)
            lineTo(w * 0.94f, h * 0.10f)
        }
        drawPath(
            path, colour.copy(alpha = alpha),
            style = Stroke(
                width = size.minDimension * 0.17f,
                cap = StrokeCap.Round, join = StrokeJoin.Round
            )
        )
    }
    Spacer(Modifier.height(3.dp))
}

/** Style dots. No label here — it overlapped the
 *  battery pill; the picker page names every face. */
@Composable
private fun StandByStyleDots(
    styles: List<StandByClockStyle>,
    styleIndex: Int, accent: Color, alpha: Float,
    chrome: Float, onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier,
        horizontalArrangement = Arrangement.spacedBy(7.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        styles.forEachIndexed { i, _ ->
            val active = i == styleIndex
            val w by animateFloatAsState(
                if (active) 22f else 7f,
                tween(380, easing = FastOutSlowInEasing)
            )
            Box(
                Modifier
                    .clickable { onSelect(i) }
                    .padding(horizontal = 3.dp, vertical = 10.dp)
                    .size(width = w.dp, height = 7.dp)
                    .clip(RoundedCornerShape(50))
                    .background(
                        if (active) accent.copy(
                            alpha = alpha *
                                (0.35f + 0.65f * chrome)
                        )
                        else Color.White.copy(
                            alpha = 0.28f * alpha * chrome
                        )
                    )
            )
        }
    }
}

/**
 * Self-ticking StandBy: one minute-aligned wakeup (second-
 * aligned only if [showSeconds]), battery read from the
 * sticky intent each tick — no receiver, no polling loop.
 * [batteryPct]/[charging]/[plugged] overrides let the
 * coordinator feed live BatterySource values instead.
 * [initialStyle]/[onStyleChange] are the persistence seam
 * for the swipeable faces; both default to inert.
 */
@Composable
fun StandByClock(
    landscape: Boolean = false,
    use24h: Boolean = false,
    showSeconds: Boolean = false,
    batteryPct: Int? = null,
    charging: Boolean? = null,
    plugged: Boolean? = null,
    etaMs: Long? = null,
    modifier: Modifier = Modifier,
    onTap: (() -> Unit)? = null,
    nextEvent: (@Composable () -> Unit)? = null,
    footer: (@Composable () -> Unit)? = null,
    showChrome: Boolean = true,
    initialStyle: StandByClockStyle =
        StandByClockStyle.MIST_GT,
    onStyleChange: ((StandByClockStyle) -> Unit)? = null,
    /** Remembered brightness per period (null = never
     *  adjusted, low default applies). Only real hosts
     *  pass these + [onBrightnessChange]; the Settings
     *  preview passes neither and shows no rail. */
    brightnessDay: Float? = null,
    brightnessNight: Float? = null,
    /** (night, value, fromUser). Fires once on entry and
     *  again when the day/night period flips mid-session
     *  (fromUser=false: apply to the window only), and on
     *  every rail adjustment (fromUser=true: persist the
     *  period's value, then apply). */
    onBrightnessChange:
        ((night: Boolean, value: Float,
          fromUser: Boolean) -> Unit)? = null,
    /** Schedule gate for auto-activated hosts (dream /
     *  fallback) only: re-checked on the existing minute
     *  tick, [onOutsideSchedule] fires when the window
     *  ends mid-session. Preview/manual hosts pass null
     *  and are never kicked out. */
    scheduleActive: (() -> Boolean)? = null,
    onOutsideSchedule: (() -> Unit)? = null,
    customSettings: StandByCustomSettings? = null
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(showSeconds) {
        while (true) {
            delay(StandByLogic.nextTickDelayMs(
                System.currentTimeMillis(), showSeconds))
            nowMs = System.currentTimeMillis()
        }
    }
    // Schedule end, on the same minute tick (no extra
    // wakeup): an auto-activated StandBy leaves when its
    // window closes instead of running all night.
    LaunchedEffect(nowMs / 60_000L) {
        if (scheduleActive?.invoke() == false) {
            onOutsideSchedule?.invoke()
        }
    }
    // Sticky battery read, refreshed on the same tick.
    val sticky = remember(nowMs / 60_000L) {
        readStickyBattery(context)
    }
    val state = StandByStateFactory.from(
        nowMs = nowMs,
        batteryPct = batteryPct ?: sticky.first,
        charging = charging ?: sticky.second,
        plugged = plugged ?: sticky.third,
        etaMs = etaMs, use24h = use24h, showSeconds = showSeconds
    )
    // Day/night brightness, remembered separately. The
    // period comes from the same minute tick as the clock,
    // so crossing 23:00/06:00 re-applies that period's
    // value with no extra wakeup.
    var dayBrightness by remember {
        mutableFloatStateOf(
            StandByBrightnessLogic.resolvePeriod(
                night = false, stored = brightnessDay))
    }
    var nightBrightness by remember {
        mutableFloatStateOf(
            StandByBrightnessLogic.resolvePeriod(
                night = true, stored = brightnessNight))
    }
    val currentBrightness =
        if (state.night) nightBrightness else dayBrightness
    LaunchedEffect(state.night) {
        onBrightnessChange?.invoke(
            state.night, currentBrightness, false)
    }
    StandByClockContent(
        state, landscape, modifier, onTap, nextEvent, footer,
        initialStyle, onStyleChange, showChrome,
        brightness = if (onBrightnessChange != null)
            currentBrightness else null,
        onBrightnessChange = if (onBrightnessChange == null)
            null else { value: Float ->
            val clamped =
                StandByBrightnessLogic.clamp(value)
            if (state.night) nightBrightness = clamped
            else dayBrightness = clamped
            onBrightnessChange?.invoke(
                state.night, clamped, true)
        },
        customSettings = customSettings
    )
}

/** (pct, charging, plugged) from the sticky battery intent. */
fun readStickyBattery(context: Context): Triple<Int?, Boolean, Boolean> {
    val intent = try {
        context.registerReceiver(
            null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
    } catch (t: Throwable) { null } ?: return Triple(null, false, false)
    val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
    val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
    val pct = if (level >= 0 && scale > 0)
        (level * 100f / scale).roundToInt() else null
    val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
    val pluggedType = intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0)
    return Triple(
        pct,
        status == BatteryManager.BATTERY_STATUS_CHARGING ||
            status == BatteryManager.BATTERY_STATUS_FULL,
        pluggedType != 0
    )
}

/** Lifecycle owner for ComposeView inside a DreamService. */
private class DreamComposeOwner :
    LifecycleOwner, SavedStateRegistryOwner {
    private val registry = LifecycleRegistry(this)
    private val savedState = SavedStateRegistryController.create(this)
    override val lifecycle: Lifecycle get() = registry
    override val savedStateRegistry: SavedStateRegistry
        get() = savedState.savedStateRegistry
    fun create() {
        savedState.performRestore(null)
        registry.currentState = Lifecycle.State.CREATED
    }
    fun start() { registry.currentState = Lifecycle.State.STARTED }
    fun stop() { registry.currentState = Lifecycle.State.CREATED }
    fun destroy() { registry.currentState = Lifecycle.State.DESTROYED }
}

/**
 * Per-window brightness override for a StandBy host.
 * Captures the window's original screenBrightness before
 * the first apply (usually OVERRIDE_NONE = follow system)
 * and restores exactly that on exit. The system setting
 * is never touched, so the user's own brightness — even
 * if changed while StandBy was up — is what they return
 * to. Apply is idempotent and never re-captures (that
 * would record our own dimmed value as "original");
 * restore is idempotent and re-arms capture.
 */
class StandByWindowBrightness(
    private val window: android.view.Window
) {
    private var original: Float? = null
    var appliedValue: Float? = null
        private set

    fun apply(value: Float) {
        try {
            val lp = window.attributes
            if (original == null) {
                original = lp.screenBrightness
            }
            val clamped =
                StandByBrightnessLogic.clamp(value)
            lp.screenBrightness = clamped
            window.attributes = lp
            appliedValue = clamped
        } catch (t: Throwable) { /* never crash the host */ }
    }

    fun restore() {
        val restoreTo = original ?: return
        original = null
        appliedValue = null
        try {
            val lp = window.attributes
            lp.screenBrightness = restoreTo
            window.attributes = lp
        } catch (t: Throwable) { /* window already gone */ }
    }
}

/**
 * DreamService host — READY, NOT REGISTERED. Coordinator adds
 * to the manifest (exported, BIND_DREAM_SERVICE permission,
 * meta-data android.service.dream) + a Settings toggle that
 * opens Settings.ACTION_DREAM_SETTINGS, only after the owner
 * approves StandBy. Until then this class is inert dead code
 * R8 can strip. System owns idle/charging activation; we set
 * fullscreen + non-interactive + screenBright=false so the
 * panel stays at minimum brightness on true black.
 */
class StandByDreamService : DreamService() {
    private var owner: DreamComposeOwner? = null
    private var windowBrightness:
        StandByWindowBrightness? = null
    private var lastBrightness: Float? = null

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        // Schedule gate: the system starts dreams on its
        // own policy and knows nothing of the user's
        // window, so outside it we finish before any
        // content (or bright first frame) exists. Same
        // for a stale component left selected while the
        // in-app toggle is off.
        Prefs.init(this)
        if (!Prefs.standbyEnabled ||
            !StandByActivation.scheduleActiveNow()) {
            finish()
            return
        }
        isInteractive = true
        isFullscreen = true
        isScreenBright = false
        // Always override the window brightness (day too:
        // inheriting the system value is how StandBy ran
        // at full max and drained the battery). Applied
        // before content so there is no bright first frame.
        Prefs.init(this)
        val hour = java.util.Calendar.getInstance()
            .get(java.util.Calendar.HOUR_OF_DAY)
        val initial = StandByBrightnessLogic.resolve(
            hour, Prefs.standbyBrightnessDay,
            Prefs.standbyBrightnessNight)
        lastBrightness = initial
        windowBrightness = window?.let {
            StandByWindowBrightness(it).also { wb ->
                wb.apply(initial)
            }
        }
        val o = DreamComposeOwner().also { it.create() }
        owner = o
        val view = ComposeView(this)
        view.setViewTreeLifecycleOwner(o)
        view.setViewTreeSavedStateRegistryOwner(o)
        view.setContent {
            val landscape = resources.configuration.orientation ==
                android.content.res.Configuration
                    .ORIENTATION_LANDSCAPE
            Prefs.init(this@StandByDreamService)
            StandByClock(
                landscape = landscape,
                use24h = Prefs.standbyUse24h,
                initialStyle = Prefs.standbyStyle,
                onStyleChange = { Prefs.standbyStyle = it },
                showChrome = false,
                brightnessDay = Prefs.standbyBrightnessDay,
                brightnessNight =
                    Prefs.standbyBrightnessNight,
                onBrightnessChange =
                    { night, value, fromUser ->
                        if (fromUser) {
                            if (night) {
                                Prefs.standbyBrightnessNight =
                                    value
                            } else {
                                Prefs.standbyBrightnessDay =
                                    value
                            }
                        }
                        lastBrightness = value
                        windowBrightness?.apply(value)
                    },
                scheduleActive = {
                    StandByActivation.scheduleActiveNow()
                },
                onOutsideSchedule = { finish() })
        }
        setContentView(view)
    }

    override fun onDreamingStarted() {
        super.onDreamingStarted()
        // Window may have closed between attach and start.
        if (!StandByActivation.scheduleActiveNow()) {
            finish()
            return
        }
        // Re-apply in case the system dimmed the window
        // after attach, or a previous stop restored it.
        lastBrightness?.let { windowBrightness?.apply(it) }
        owner?.start()
    }

    override fun onDreamingStopped() {
        owner?.stop()
        windowBrightness?.restore()
        super.onDreamingStopped()
    }

    override fun onDetachedFromWindow() {
        windowBrightness?.restore()
        windowBrightness = null
        owner?.destroy()
        owner = null
        super.onDetachedFromWindow()
    }
}


// =====================================================================
// StandBy activation (v4.2.78 ship-blocker fix)
//
// Owner report: charging, screen locked, waited — StandBy
// never appeared. Root cause family: a DreamService only
// runs when the SYSTEM screensaver is (a) enabled,
// (b) set to start while charging/docked
// (screensaver_activate_on_sleep), and (c) our component
// is the selected screensaver. The in-app toggle alone
// only enables the component; ColorOS defaults can leave
// any of a/b/c unset, and nothing in-app said so.
//
// Fix, two layers:
//  1. Detect the real system state (Settings.Secure
//     screensaver_* keys are world-readable) and show an
//     honest checklist with one-tap to the system
//     screensaver settings.
//  2. Fallback that does not depend on ColorOS dream
//     policy: while StandBy is on and the dream is NOT
//     fully configured, screen-off-while-charging (or
//     plug-in while locked) opens [StandByActivity] over
//     the lock screen. The island already holds
//     draw-over-other-apps, which exempts background
//     activity starts. Once the dream is configured the
//     fallback stands down so the two never fight.
// =====================================================================

data class StandByActivationState(
    val componentEnabled: Boolean,
    val screensaverEnabled: Boolean,
    val activateOnSleep: Boolean,
    val activateOnDock: Boolean,
    val selected: Boolean
) {
    /** Dream will actually run on its own. */
    val dreamReady: Boolean
        get() = componentEnabled && screensaverEnabled &&
            activateOnSleep && selected
}

object StandByActivationLogic {
    /** Pure: is our component in the flattened
     *  screensaver_components list? Entries are
     *  "pkg/class" colon-separated, class may be
     *  relative (".StandByDreamService"). */
    fun isSelected(
        components: String?, defaultComponent: String?,
        pkg: String, className: String
    ): Boolean {
        val candidates = listOfNotNull(
            components, defaultComponent)
            .flatMap { it.split(":") }
            .map { it.trim() }
            .filter { it.isNotEmpty() }
        return candidates.any { entry ->
            val slash = entry.indexOf('/')
            if (slash <= 0) false
            else {
                val p = entry.substring(0, slash)
                var c = entry.substring(slash + 1)
                if (c.startsWith(".")) c = p + c
                p == pkg && c == className
            }
        }
    }

    /** Pure fallback decision. */
    fun shouldFallbackLaunch(
        standbyEnabled: Boolean,
        fallbackEnabled: Boolean,
        dreamReady: Boolean,
        charging: Boolean,
        screenInteractive: Boolean,
        keyguardLocked: Boolean,
        alreadyShowing: Boolean,
        scheduleActive: Boolean = true
    ): Boolean =
        standbyEnabled && fallbackEnabled && !dreamReady &&
            charging && !alreadyShowing && scheduleActive &&
            (!screenInteractive || keyguardLocked)

    /** Checklist rows: label to done. Short on purpose —
     *  the card is one collapsed row now (owner order). */
    fun checklist(
        s: StandByActivationState
    ): List<Pair<String, Boolean>> = listOf(
        "StandBy on" to s.componentEnabled,
        "Screensaver on" to s.screensaverEnabled,
        "Starts while charging" to s.activateOnSleep,
        "Mohnish Island selected" to s.selected
    )
}

object StandByActivation {
    @Volatile var activityShowing: Boolean = false

    /** Intent extra marking a fallback auto-open, so the
     *  activity obeys the schedule; a manual "Open now"
     *  (no extra) never does. */
    const val EXTRA_AUTO = "standby_auto"

    /** Inside the schedule window right now? Caller must
     *  have Prefs.init'd (all hosts do). */
    fun scheduleActiveNow(
        nowMs: Long = System.currentTimeMillis()
    ): Boolean {
        val f = StandByLogic.fieldsAt(nowMs)
        return StandByScheduleLogic.isActive(
            Prefs.standbyScheduleEnabled,
            Prefs.standbyScheduleStartMin,
            Prefs.standbyScheduleEndMin,
            StandByScheduleLogic.minuteOfDay(
                f.hour24, f.minute))
    }

    fun read(context: Context): StandByActivationState {
        val cr = context.contentResolver
        fun intKey(key: String): Boolean = try {
            Settings.Secure.getInt(cr, key, 0) == 1
        } catch (t: Throwable) { false }
        fun strKey(key: String): String? = try {
            Settings.Secure.getString(cr, key)
        } catch (t: Throwable) { null }
        val componentEnabled = try {
            val state = context.packageManager
                .getComponentEnabledSetting(
                    android.content.ComponentName(
                        context, StandByDreamService::class.java))
            state != PackageManager
                .COMPONENT_ENABLED_STATE_DISABLED &&
                state != PackageManager
                    .COMPONENT_ENABLED_STATE_DISABLED_USER
        } catch (t: Throwable) { false }
        return StandByActivationState(
            componentEnabled = componentEnabled,
            screensaverEnabled =
                intKey("screensaver_enabled"),
            activateOnSleep =
                intKey("screensaver_activate_on_sleep"),
            activateOnDock =
                intKey("screensaver_activate_on_dock"),
            selected = StandByActivationLogic.isSelected(
                strKey("screensaver_components"),
                strKey("screensaver_default_component"),
                context.packageName,
                StandByDreamService::class.java.name)
        )
    }

    /** Called on plug-in and on screen-off. Launches the
     *  fallback surface only when the dream cannot run. */
    fun maybeFallbackLaunch(context: Context) {
        try {
            Prefs.init(context)
            if (!Prefs.standbyEnabled ||
                !Prefs.standbyFallback) return
            val state = read(context)
            val pm = context.getSystemService(
                Context.POWER_SERVICE)
                as? android.os.PowerManager
            val km = context.getSystemService(
                Context.KEYGUARD_SERVICE)
                as? android.app.KeyguardManager
            val sticky = readStickyBattery(context)
            val charging = sticky.second || sticky.third
            val launch = StandByActivationLogic
                .shouldFallbackLaunch(
                    standbyEnabled = Prefs.standbyEnabled,
                    fallbackEnabled = Prefs.standbyFallback,
                    dreamReady = state.dreamReady,
                    charging = charging,
                    screenInteractive =
                        pm?.isInteractive ?: true,
                    keyguardLocked =
                        km?.isKeyguardLocked ?: false,
                    alreadyShowing = activityShowing,
                    scheduleActive = scheduleActiveNow())
            if (!launch) return
            context.startActivity(
                Intent(context, StandByActivity::class.java)
                    .putExtra(EXTRA_AUTO, true)
                    .addFlags(
                        Intent.FLAG_ACTIVITY_NEW_TASK or
                            Intent.FLAG_ACTIVITY_CLEAR_TOP))
        } catch (t: Throwable) { /* never crash a receiver */ }
    }
}

/**
 * Fallback StandBy surface over the lock screen. Tap
 * exits back to the lock screen; swipe changes face
 * (persisted). Keeps the screen on while charging;
 * remembered per-period brightness. Unplug exits.
 */
class StandByActivity :
    androidx.activity.ComponentActivity() {

    private var receiver: BroadcastReceiver? = null
    private var windowBrightness:
        StandByWindowBrightness? = null

    override fun onCreate(
        savedInstanceState: android.os.Bundle?
    ) {
        super.onCreate(savedInstanceState)
        Prefs.init(applicationContext)
        // Fallback auto-open obeys the schedule (race: the
        // window may have closed since the launch check);
        // manual "Open now" carries no extra and always
        // opens — it is the user's explicit tap.
        val auto = intent?.getBooleanExtra(
            StandByActivation.EXTRA_AUTO, false) == true
        if (auto && !StandByActivation.scheduleActiveNow()) {
            finish()
            return
        }
        if (Build.VERSION.SDK_INT >= 27) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(
                android.view.WindowManager.LayoutParams
                    .FLAG_SHOW_WHEN_LOCKED or
                    android.view.WindowManager.LayoutParams
                        .FLAG_TURN_SCREEN_ON)
        }
        window.addFlags(
            android.view.WindowManager.LayoutParams
                .FLAG_KEEP_SCREEN_ON)
        // Window override only (never the system setting);
        // remembered per period, low defaults first run,
        // original restored in onDestroy.
        val hour = Calendar.getInstance()
            .get(Calendar.HOUR_OF_DAY)
        windowBrightness =
            StandByWindowBrightness(window).also {
                it.apply(
                    StandByBrightnessLogic.resolve(
                        hour, Prefs.standbyBrightnessDay,
                        Prefs.standbyBrightnessNight))
            }
        androidx.core.view.WindowCompat
            .setDecorFitsSystemWindows(window, false)
        androidx.core.view.WindowInsetsControllerCompat(
            window, window.decorView).hide(
            androidx.core.view.WindowInsetsCompat.Type
                .systemBars())
        setContent {
            val landscape =
                resources.configuration.orientation ==
                    android.content.res.Configuration
                        .ORIENTATION_LANDSCAPE
            StandByClock(
                landscape = landscape,
                use24h = Prefs.standbyUse24h,
                initialStyle = Prefs.standbyStyle,
                onStyleChange = { Prefs.standbyStyle = it },
                showChrome = false,
                onTap = { finish() },
                brightnessDay = Prefs.standbyBrightnessDay,
                brightnessNight =
                    Prefs.standbyBrightnessNight,
                onBrightnessChange =
                    { night, value, fromUser ->
                        if (fromUser) {
                            if (night) {
                                Prefs.standbyBrightnessNight =
                                    value
                            } else {
                                Prefs.standbyBrightnessDay =
                                    value
                            }
                        }
                        windowBrightness?.apply(value)
                    },
                // Auto-opened: leave when the window ends.
                // Manual open: never kicked out.
                scheduleActive = if (auto) {
                    { StandByActivation.scheduleActiveNow() }
                } else null,
                onOutsideSchedule = { finish() })
        }
        receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context?, i: Intent?) {
                when (i?.action) {
                    Intent.ACTION_POWER_DISCONNECTED,
                    Intent.ACTION_USER_PRESENT -> finish()
                }
            }
        }
        try {
            registerReceiver(
                receiver,
                IntentFilter().apply {
                    addAction(Intent.ACTION_POWER_DISCONNECTED)
                    addAction(Intent.ACTION_USER_PRESENT)
                })
        } catch (t: Throwable) { /* ignore */ }
    }

    override fun onResume() {
        super.onResume()
        StandByActivation.activityShowing = true
    }

    override fun onPause() {
        StandByActivation.activityShowing = false
        super.onPause()
    }

    override fun onDestroy() {
        // Restore the window's original brightness (usually
        // "follow system") on every exit path: tap, unplug,
        // unlock, call. The system setting was never touched.
        windowBrightness?.restore()
        windowBrightness = null
        receiver?.let {
            try { unregisterReceiver(it) }
            catch (t: Throwable) { /* ignore */ }
        }
        receiver = null
        super.onDestroy()
    }
}


// =====================================================================
// 2. CALENDAR NEXT-EVENT PILL (events passed in, no permission here)
// =====================================================================

object CalendarPillLogic {

    /**
     * ⚠️ The permission this feature WOULD need if the owner
     * approves reading the device calendar. It was removed
     * before and is absent in v4.2.76. This constant exists so
     * the decision is explicit in code review — nothing in
     * this file requests, declares, or assumes it.
     */
    const val REQUIRED_PERMISSION_IF_APPROVED =
        "android.permission.READ_CALENDAR"

    /** Calendar pill is opt-in, default OFF. */
    const val DEFAULT_ENABLED = false

    /** Show the pill this long before an event starts. */
    const val DEFAULT_LEAD_MS = 60L * 60_000L

    /** Never look further than this for "next event". */
    const val DEFAULT_HORIZON_MS = 24L * 60 * 60_000L

    /** Invalid/zero-length events get this assumed duration
     *  for ongoing detection instead of vanishing. */
    const val ASSUMED_DURATION_MS = 30L * 60_000L

    data class EventInput(
        val id: Long,
        val title: String,
        val startMs: Long,
        val endMs: Long,
        val allDay: Boolean = false,
        val location: String? = null,
        val calendarName: String? = null,
        /** User declined this invite: never pill it. */
        val declined: Boolean = false,
        val cancelled: Boolean = false
    ) {
        val effectiveEndMs: Long
            get() = if (endMs > startMs) endMs
                else startMs + ASSUMED_DURATION_MS
    }

    enum class Phase { ONGOING, STARTING_SOON, UPCOMING }

    data class NextEvent(
        val event: EventInput,
        val phase: Phase,
        /** Negative while ongoing. */
        val startsInMs: Long,
        val endsInMs: Long
    )

    /**
     * Pick the next event worth showing. Rules:
     *  - declined/cancelled/blank-title events never show;
     *  - all-day events never pill (they belong in the
     *    StandBy slot only, [includeAllDay] for that caller);
     *  - ongoing beats upcoming; earliest start wins;
     *  - duplicates (same title+start, e.g. mirrored
     *    calendars) collapse to one;
     *  - beyond [horizonMs] is not "next", it is noise.
     */
    fun nextEvent(
        events: List<EventInput>, nowMs: Long,
        leadMs: Long = DEFAULT_LEAD_MS,
        horizonMs: Long = DEFAULT_HORIZON_MS,
        includeAllDay: Boolean = false
    ): NextEvent? {
        val usable = events
            .filter { !it.declined && !it.cancelled }
            .filter { it.title.isNotBlank() }
            .filter { includeAllDay || !it.allDay }
            .filter { it.effectiveEndMs > nowMs }
            .filter { it.startMs - nowMs <= horizonMs }
            .distinctBy { it.title.trim().lowercase() to it.startMs }
        val pick = usable.minWithOrNull(
            compareBy<EventInput>(
                { if (it.startMs <= nowMs) 0 else 1 },
                { it.startMs },
                { it.effectiveEndMs }
            )
        ) ?: return null
        val startsIn = pick.startMs - nowMs
        return NextEvent(
            event = pick,
            phase = when {
                startsIn <= 0 -> Phase.ONGOING
                startsIn <= leadMs -> Phase.STARTING_SOON
                else -> Phase.UPCOMING
            },
            startsInMs = startsIn,
            endsInMs = pick.effectiveEndMs - nowMs
        )
    }

    /** Pill visibility: ongoing or inside the lead window.
     *  UPCOMING (beyond lead) is StandBy-slot material only —
     *  a pill hours early is clutter, and live alerts are
     *  never auto-hidden, so an early pill would squat. */
    fun pillVisible(next: NextEvent?): Boolean =
        next != null && next.phase != Phase.UPCOMING

    /**
     * When to re-evaluate, so the coordinator schedules ONE
     * wakeup instead of polling: the next boundary among
     * (start-lead, start, end) across usable events, capped
     * at 15 min so a calendar edit is picked up reasonably
     * soon even without a content observer. Null = nothing
     * scheduled; re-check on next natural anchor (unlock,
     * listener connect, toggle on).
     */
    fun refreshDelayMs(
        events: List<EventInput>, nowMs: Long,
        leadMs: Long = DEFAULT_LEAD_MS
    ): Long? {
        val boundaries = events
            .filter { !it.declined && !it.cancelled && !it.allDay }
            .flatMap {
                listOf(it.startMs - leadMs, it.startMs,
                    it.effectiveEndMs)
            }
            .filter { it > nowMs }
        val next = boundaries.minOrNull() ?: return null
        return (next - nowMs).coerceIn(1_000L, 15L * 60_000L)
    }

    /** Countdown text: "now", "in 5 min", "in 1 h 20 min",
     *  "tomorrow 9:00" handled by caller date formatting. */
    fun countdownText(next: NextEvent): String {
        if (next.phase == Phase.ONGOING) {
            val leftMin = (next.endsInMs + 59_999L) / 60_000L
            return if (leftMin <= 1L) "ending now"
                else "ends in $leftMin min"
        }
        val mins = ((next.startsInMs + 30_000L) / 60_000L)
            .coerceAtLeast(1L)
        return when {
            mins < 60 -> "in $mins min"
            mins % 60L == 0L -> "in ${mins / 60} h"
            else -> "in ${mins / 60} h ${mins % 60} min"
        }
    }

    /** Pill title: trimmed, single line, hard-capped so the
     *  uniform 136dp pill never clips digits or squeezes. */
    fun pillTitle(title: String, maxChars: Int = 18): String {
        val clean = title.trim().replace(Regex("\\s+"), " ")
        if (clean.length <= maxChars) return clean
        return clean.take(maxChars - 1).trimEnd() + "…"
    }

    /** StandBy slot line: "9:00 · Dentist · in 1 h 20 min"
     *  (time formatted by caller for locale/24h truth). */
    fun standbyLine(
        next: NextEvent, startTimeText: String
    ): String = "$startTimeText · ${pillTitle(next.event.title, 28)}" +
        " · ${countdownText(next)}"
}

/**
 * Calendar pill content for the uniform 136x41dp shell
 * (caller owns shell + gestures, same contract as
 * IdlePillContent). Dot + title + countdown, nothing else.
 * Renders nothing when [next] is not pill-visible.
 */
@Composable
fun CalendarPillContent(
    next: CalendarPillLogic.NextEvent?,
    modifier: Modifier = Modifier,
    accentArgb: Int = 0xFF5AC8FA.toInt()
) {
    if (!CalendarPillLogic.pillVisible(next) || next == null) return
    Row(
        modifier.padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier.size(7.dp).clip(RoundedCornerShape(50))
                .background(Color(accentArgb))
        )
        Spacer(Modifier.width(6.dp))
        Text(
            CalendarPillLogic.pillTitle(next.event.title),
            color = Color.White, fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold, maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false)
        )
        Spacer(Modifier.width(6.dp))
        Text(
            CalendarPillLogic.countdownText(next),
            color = Color.White.copy(alpha = 0.65f),
            fontSize = 12.sp, maxLines = 1
        )
    }
}

/** StandBy next-event slot: one quiet line under the clock. */
@Composable
fun CalendarStandBySlot(
    next: CalendarPillLogic.NextEvent?,
    startTimeText: String,
    modifier: Modifier = Modifier
) {
    if (next == null) return
    Text(
        buildAnnotatedString {
            withStyle(
                SpanStyle(color = Color(0xFF5AC8FA))
            ) { append("\u2022  ") }
            append(CalendarPillLogic.standbyLine(
                next, startTimeText))
        },
        style = TextStyle(
            fontFamily = IslandFont, fontSize = 15.sp,
            fontWeight = FontWeight.Medium,
            letterSpacing = 0.2.sp,
            fontFeatureSettings = "tnum"
        ),
        color = Color.White.copy(alpha = 0.72f),
        maxLines = 1, overflow = TextOverflow.Ellipsis,
        textAlign = TextAlign.Center, modifier = modifier
    )
}

// =====================================================================
// 3. CLEAN STATUS BAR (icon_blacklist, default OFF, never stuck)
// =====================================================================

object CleanStatusBarLogic {

    /** Default OFF. Always. This touches a system surface. */
    const val DEFAULT_ENABLED = false

    /** Settings.Secure key (AOSP StatusBarManager slot list). */
    const val KEY = "icon_blacklist"

    /** Manual escape hatch, shown in Help if ever needed. */
    const val RESTORE_COMMAND =
        "adb shell settings delete secure icon_blacklist"

    /**
     * Slots we may hide (AOSP slot names). Deliberately NOT
     * hideable here: battery, clock, signal, wifi, mobile
     * data — hiding those removes information the island
     * does not replace. Alarm/bluetooth/volume/zen are the
     * classic clutter the pill already surfaces.
     */
    enum class Slot(val key: String, val label: String) {
        ALARM("alarm_clock", "Alarm"),
        BLUETOOTH("bluetooth", "Bluetooth"),
        VOLUME("volume", "Volume / mute"),
        ZEN("zen", "Do Not Disturb"),
        HEADSET("headset", "Headset"),
        LOCATION("location", "Location"),
        SYNC("sync", "Sync"),
        TTY("tty", "TTY"),
        SPEAKERPHONE("speakerphone", "Speakerphone"),
        CAST("cast", "Cast")
    }

    /** Default hide set when the user first turns it on. */
    val DEFAULT_SLOTS: Set<Slot> =
        setOf(Slot.ALARM, Slot.BLUETOOTH, Slot.VOLUME)

    /** Parse a blacklist value: comma list, tolerant of
     *  spaces/empties/duplicates. Null/blank -> empty. */
    fun parse(value: String?): List<String> =
        value?.split(',')
            ?.map { it.trim() }
            ?.filter { it.isNotEmpty() }
            ?.distinct()
            ?: emptyList()

    fun serialise(slots: List<String>): String =
        slots.distinct().joinToString(",")

    /**
     * Value to write when applying: the user's existing
     * entries FIRST (preserved verbatim, order kept), then
     * our additions. Never drops an entry we did not add.
     */
    fun mergedValue(original: String?, hide: Set<Slot>): String {
        val existing = parse(original)
        val additions = hide.map { it.key }
            .filter { it !in existing }
        return serialise(existing + additions)
    }

    /** Slots WE added on top of [original] (for merge-restore). */
    fun addedByUs(original: String?, hide: Set<Slot>): List<String> {
        val existing = parse(original)
        return hide.map { it.key }.filter { it !in existing }
    }

    sealed interface Write {
        data class Put(val value: String) : Write
        /** Delete the key: exact restore of "was absent". */
        data object DeleteKey : Write
        data object NoOp : Write
    }

    /**
     * Exact-restore decision.
     *  - Current == what we wrote: restore the original
     *    snapshot exactly (delete key if it was absent).
     *  - Current differs (user/another app changed it while
     *    we were applied): remove ONLY our additions, keep
     *    theirs. If nothing remains and original was absent,
     *    delete; if nothing remains but original existed,
     *    restore original. Never clobber a later user edit.
     *  - We never applied: NoOp (touch nothing).
     */
    fun restoreWrite(
        original: String?,
        writtenByUs: String?,
        current: String?,
        hide: Set<Slot>
    ): Write {
        if (writtenByUs == null) return Write.NoOp
        if (serialise(parse(current)) ==
            serialise(parse(writtenByUs))) {
            return if (original == null) Write.DeleteKey
                else Write.Put(original)
        }
        val ours = addedByUs(original, hide).toSet()
        val remaining = parse(current).filter { it !in ours }
        return when {
            remaining.isNotEmpty() -> Write.Put(serialise(remaining))
            original == null -> Write.DeleteKey
            else -> Write.Put(original)
        }
    }

    enum class Action {
        APPLY, RESTORE, NOOP, NEEDS_MECHANISM, UNSUPPORTED_OEM
    }

    /**
     * Reconcile decision (pure; adapter executes).
     * [mechanismAvailable] = WRITE_SECURE_SETTINGS grant held
     * (one-time Shizuku/adb grant, same as HeadsUpBlock).
     * [readbackMatched] = after a previous apply, reading the
     * key back gave our value. ColorOS/Oplus SystemUI is
     * known to ignore or rewrite icon_blacklist on some
     * builds: if readback does not match, we declare
     * unsupported, restore, and STOP — no retry loop, no
     * fighting the OEM, never stuck half-applied.
     */
    fun decide(
        enabled: Boolean,
        masterEnabled: Boolean,
        appliedByUs: Boolean,
        mechanismAvailable: Boolean,
        readbackMatched: Boolean?,
        applyAttempts: Int
    ): Action {
        val desired = enabled && masterEnabled
        if (!desired) {
            return if (appliedByUs) Action.RESTORE else Action.NOOP
        }
        if (readbackMatched == false) return Action.UNSUPPORTED_OEM
        if (!mechanismAvailable) return Action.NEEDS_MECHANISM
        if (appliedByUs && readbackMatched == true) return Action.NOOP
        // Hard cap: a value that will not stick must not be
        // rewritten forever (battery + OEM fight). 3 attempts
        // per enable, then unsupported until re-toggled.
        if (applyAttempts >= 3) return Action.UNSUPPORTED_OEM
        return Action.APPLY
    }

    /** Honest status line for the settings row / popup. */
    fun statusText(action: Action, appliedByUs: Boolean): String =
        when (action) {
            Action.APPLY -> "Applying…"
            Action.RESTORE -> "Restoring…"
            Action.NEEDS_MECHANISM ->
                "Needs one-time Shizuku grant"
            Action.UNSUPPORTED_OEM ->
                "Not supported on this phone's status bar"
            Action.NOOP ->
                if (appliedByUs) "Clean status bar on" else "Off"
        }

    /** OEMs whose SystemUI may ignore icon_blacklist. Used
     *  only to warn in UI copy, never to pre-block: readback
     *  is the truth, some ColorOS builds do obey it. */
    fun oemMayIgnore(manufacturer: String?, brand: String?): Boolean {
        val m = (manufacturer ?: "").lowercase()
        val b = (brand ?: "").lowercase()
        return m in setOf("oppo", "realme", "oneplus") ||
            b in setOf("oppo", "realme", "oneplus")
    }
}

/**
 * Persistence the coordinator backs with Prefs (new keys:
 * clean_status_bar_enabled=false, clean_status_bar_slots,
 * clean_status_bar_original_present/value,
 * clean_status_bar_written, clean_status_bar_applied).
 * Snapshot MUST be saved before the first write, with
 * commit()-level durability: a kill between write and save
 * is exactly how a user gets stuck.
 */
interface CleanStatusBarStore {
    var enabled: Boolean
    var hideSlots: Set<CleanStatusBarLogic.Slot>
    var originalPresent: Boolean
    var originalValue: String?
    var writtenValue: String?
    var appliedByUs: Boolean
    var applyAttempts: Int
    var readbackMatched: Boolean?
}

/**
 * Android adapter. Executes [CleanStatusBarLogic.decide];
 * all policy is in the pure object above. Restore is called
 * on toggle-off, master-off, and every service/boot anchor
 * while disabled-but-applied (never-stuck net). Apply is
 * NEVER called from an anchor when disabled.
 */
object CleanStatusBar {

    fun current(context: Context): String? = try {
        Settings.Secure.getString(context.contentResolver,
            CleanStatusBarLogic.KEY)
    } catch (t: Throwable) { null }

    fun hasGrant(context: Context): Boolean =
        context.checkSelfPermission(
            android.Manifest.permission.WRITE_SECURE_SETTINGS
        ) == PackageManager.PERMISSION_GRANTED

    /**
     * One reconcile pass. Returns the action taken (or the
     * blocking action) for status UI. Synchronous Settings
     * I/O only — call off the main thread if the coordinator
     * prefers; it is a single provider call either way.
     */
    fun reconcile(
        context: Context, store: CleanStatusBarStore,
        masterEnabled: Boolean
    ): CleanStatusBarLogic.Action {
        val action = CleanStatusBarLogic.decide(
            enabled = store.enabled,
            masterEnabled = masterEnabled,
            appliedByUs = store.appliedByUs,
            mechanismAvailable = hasGrant(context),
            readbackMatched = store.readbackMatched,
            applyAttempts = store.applyAttempts
        )
        when (action) {
            CleanStatusBarLogic.Action.APPLY -> apply(context, store)
            CleanStatusBarLogic.Action.RESTORE,
            CleanStatusBarLogic.Action.UNSUPPORTED_OEM ->
                if (store.appliedByUs) restore(context, store)
            else -> Unit
        }
        return action
    }

    private fun apply(context: Context, store: CleanStatusBarStore) {
        // Snapshot first, durably (store impl commits), then write.
        if (!store.appliedByUs) {
            val cur = current(context)
            store.originalPresent = cur != null
            store.originalValue = cur
        }
        val target = CleanStatusBarLogic.mergedValue(
            if (store.originalPresent) store.originalValue else null,
            store.hideSlots
        )
        store.writtenValue = target
        store.appliedByUs = true
        store.applyAttempts += 1
        write(context, CleanStatusBarLogic.Write.Put(target))
        // Readback is the ColorOS guard: if the OEM rewrote or
        // ignored the value, next decide() -> UNSUPPORTED_OEM
        // -> restore + stop. Never claim success unverified.
        val back = current(context)
        store.readbackMatched =
            CleanStatusBarLogic.serialise(
                CleanStatusBarLogic.parse(back)) ==
                CleanStatusBarLogic.serialise(
                    CleanStatusBarLogic.parse(target))
        if (store.readbackMatched == false) restore(context, store)
    }

    private fun restore(context: Context, store: CleanStatusBarStore) {
        val write = CleanStatusBarLogic.restoreWrite(
            original = if (store.originalPresent)
                store.originalValue else null,
            writtenByUs = store.writtenValue,
            current = current(context),
            hide = store.hideSlots
        )
        write(context, write)
        store.appliedByUs = false
        store.writtenValue = null
        store.applyAttempts = 0
        store.readbackMatched = null
        // Keep original snapshot until a fresh apply re-snapshots;
        // clearing it here would lose exact-restore if the write
        // above silently failed and an anchor retries restore.
        if (write == CleanStatusBarLogic.Write.NoOp) {
            store.originalPresent = false
            store.originalValue = null
        }
    }

    private fun write(
        context: Context, write: CleanStatusBarLogic.Write
    ) {
        try {
            when (write) {
                is CleanStatusBarLogic.Write.Put ->
                    Settings.Secure.putString(
                        context.contentResolver,
                        CleanStatusBarLogic.KEY, write.value)
                CleanStatusBarLogic.Write.DeleteKey ->
                    Settings.Secure.putString(
                        context.contentResolver,
                        CleanStatusBarLogic.KEY, null)
                CleanStatusBarLogic.Write.NoOp -> Unit
            }
        } catch (t: Throwable) {
            // SecurityException without grant: status surfaces
            // via decide() NEEDS_MECHANISM on next pass. Never
            // crash a service anchor over a status-bar icon.
        }
    }

    /** SDK/manufacturer facts for UI copy (warn, don't block). */
    fun oemWarningNeeded(): Boolean =
        CleanStatusBarLogic.oemMayIgnore(
            Build.MANUFACTURER, Build.BRAND)
}

/**
 * Minimal settings row slot for Clean status bar. Coordinator
 * may instead render with SettingsRow/BlueSwitch for exact
 * settings-chrome parity — this slot exists so the feature
 * is previewable standalone. One title, one status line,
 * one switch. No paragraph.
 */
@Composable
fun CleanStatusBarRow(
    enabled: Boolean,
    status: String,
    onToggle: (Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                "Clean status bar",
                fontSize = 16.sp, fontWeight = FontWeight.Medium
            )
            Text(
                status, fontSize = 13.sp,
                color = Color.Gray, maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        // Text switch placeholder keeps this file free of
        // settings-chrome imports; coordinator swaps BlueSwitch.
        Text(
            if (enabled) "On" else "Off",
            fontSize = 15.sp, fontWeight = FontWeight.SemiBold,
            modifier = Modifier
                .clip(RoundedCornerShape(50))
                .clickable { onToggle(!enabled) }
                .padding(horizontal = 14.dp, vertical = 8.dp)
        )
    }
}

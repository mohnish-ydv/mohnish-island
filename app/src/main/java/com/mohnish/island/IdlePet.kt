package com.mohnish.island

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.offset
import androidx.compose.ui.text.TextStyle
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
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * Workstream B (2026-12-23): Idle Time+Battery pill + Living Island Pet.
 *
 * Self-contained: pure logic ([IdleLogic], [PetLogic]) + Compose UI
 * ([IdlePillContent], [PetExpandedCard], [PetCanvas]). The coordinator
 * wires state/prefs/gestures; nothing here reads Prefs, services or
 * the clock by itself, so every behaviour is unit-testable and the
 * pill stays the LOWEST priority tier — any capsule/card/toolbox
 * preempts it instantly (see [IdleLogic.shouldShowIdle]).
 *
 * Locked rules honoured: uniform 136x41dp pill, notch centre left
 * untouched, charging bands <20 #FF2D55 / 20-50 #FFC107 / >50
 * #22E570, idle default ON, pet default OFF, pet never dies / no
 * guilt / no shop / no streaks, original code-drawn art only.
 */

// ---------------------------------------------------------------------
// Prefs contract (coordinator adds these to Prefs.kt; defaults locked)
// ---------------------------------------------------------------------

object IdlePetPrefs {
    /** Idle Time+Battery pill. Default ON (owner-approved 2026-12-23). */
    const val KEY_IDLE_ENABLED = "idle_pill_enabled"
    const val DEFAULT_IDLE_ENABLED = true

    /** Living Island Pet. Default OFF (opt-in; preview sells it). */
    const val KEY_PET_ENABLED = "pet_enabled"
    const val DEFAULT_PET_ENABLED = false

    /** [PetKind.name] of the chosen pet. Default Piku. */
    const val KEY_PET_KIND = "pet_kind"
    val DEFAULT_PET_KIND: String = PetKind.PIKU.name

    /** Bond points, only ever grows (never decays, pet never dies). */
    const val KEY_PET_BOND = "pet_bond"
    const val DEFAULT_PET_BOND = 0

    /** Bond earned from interactions today + its day stamp (cap). */
    const val KEY_PET_BOND_TODAY = "pet_bond_today"
    const val KEY_PET_BOND_DAY = "pet_bond_day"

    /** One-time pet preview popup already shown. */
    const val KEY_PET_PREVIEW_SHOWN = "pet_preview_shown"
}

// ---------------------------------------------------------------------
// Idle pill logic (pure)
// ---------------------------------------------------------------------

enum class BatteryBand { LOW, MID, HIGH }

object IdleLogic {
    const val PILL_WIDTH_DP = 136f
    const val PILL_HEIGHT_DP = 41f

    /** Lowest tier in the island: everything else preempts idle. */
    const val PRIORITY = 0

    const val LOW_BATTERY_PCT = 20
    const val MID_BATTERY_MAX_PCT = 50

    // Owner-locked charging-band colours (same pill + card).
    const val COLOR_LOW_ARGB: Int = 0xFFFF2D55.toInt()
    const val COLOR_MID_ARGB: Int = 0xFFFFC107.toInt()
    const val COLOR_HIGH_ARGB: Int = 0xFF22E570.toInt()

    /** <20 LOW, 20..50 MID, >50 HIGH. Input clamped to 0..100. */
    fun band(batteryPct: Int): BatteryBand {
        val pct = batteryPct.coerceIn(0, 100)
        return when {
            pct < LOW_BATTERY_PCT -> BatteryBand.LOW
            pct <= MID_BATTERY_MAX_PCT -> BatteryBand.MID
            else -> BatteryBand.HIGH
        }
    }

    fun bandColorArgb(batteryPct: Int): Int = when (band(batteryPct)) {
        BatteryBand.LOW -> COLOR_LOW_ARGB
        BatteryBand.MID -> COLOR_MID_ARGB
        BatteryBand.HIGH -> COLOR_HIGH_ARGB
    }

    fun batteryText(batteryPct: Int): String =
        "${batteryPct.coerceIn(0, 100)}%"

    /**
     * Minimalist pill time: "9:41" / "21:41", never AM/PM, minute
     * always two digits, hour never zero-padded.
     */
    fun formatTime(hour24: Int, minute: Int, use24Hour: Boolean): String {
        val h = ((hour24 % 24) + 24) % 24
        val m = ((minute % 60) + 60) % 60
        val shown = if (use24Hour) h else when {
            h == 0 -> 12
            h > 12 -> h - 12
            else -> h
        }
        return "$shown:${m.toString().padStart(2, '0')}"
    }

    /**
     * Idle shows only when nothing higher-priority wants the island.
     * Pet alone (idle off) still gets its home; both off = no pill.
     * [preempted] = capsule, card, toolbox, call, OTP, live alert…
     * anything at all. Yield is instant; there is no idle queue.
     */
    fun shouldShowIdle(
        idleEnabled: Boolean,
        petEnabled: Boolean,
        preempted: Boolean,
        screenOn: Boolean = true
    ): Boolean =
        screenOn && !preempted && (idleEnabled || petEnabled)

    /** True when the pet slot is shown inside the idle pill. */
    fun petSlotVisible(petEnabled: Boolean, preempted: Boolean): Boolean =
        petEnabled && !preempted
}

// ---------------------------------------------------------------------
// Pet logic (pure)
// ---------------------------------------------------------------------

enum class PetKind(val displayName: String, val species: String) {
    /** v4.2.54 cute species (names kept, species replaced). */
    PIKU("Piku", "Mint Mochi Sprout"),
    NORI("Nori", "Baby Axolotl"),
    LULU("Lulu", "Pudding Chick");

    companion object {
        /** Unknown/legacy stored value falls back to the default. */
        fun fromName(name: String?): PetKind =
            entries.firstOrNull { it.name == name } ?: PIKU
    }
}

enum class PetMood {
    IDLE, HAPPY, CHARGING, FULL, MUSIC, LOW_BATTERY, SLEEPING
}

enum class GrowthStage { SPROUT, BUD, FLOWER }

enum class PetAction { FEED, PET, PLAY }

object PetLogic {
    const val LOW_BATTERY_PCT = IdleLogic.LOW_BATTERY_PCT

    /** Interaction keeps the pet visibly happy this long. */
    const val HAPPY_WINDOW_MS = 6_000L

    /** No interaction + quiet this long -> sleep (also night hours). */
    const val SLEEP_AFTER_IDLE_MS = 90_000L
    const val NIGHT_START_HOUR = 23
    const val NIGHT_END_HOUR = 7

    // Bond: only grows, capped per day so growth stays meaningful.
    const val BOND_FEED = 2
    const val BOND_PET = 1
    const val BOND_PLAY = 3
    const val BOND_DAILY_CAP = 20
    const val BUD_AT_BOND = 28
    const val FLOWER_AT_BOND = 132
    const val MAX_HEARTS = 5
    const val BOND_PER_HEART = 10

    // Animation periods (battery-frugal, state-driven; see UI clock).
    const val BREATH_PERIOD_MS = 2_400L
    const val SWAY_PERIOD_MS = 1_600L
    const val BLINK_CLOSE_MS = 90L
    const val BLINK_HOLD_MS = 50L
    const val BLINK_OPEN_MS = 130L

    /**
     * Mood from phone state. Priority: just-interacted HAPPY >
     * FULL (100% charging, hop) > LOW_BATTERY droop > CHARGING >
     * MUSIC sway > SLEEPING (night or long idle) > IDLE.
     * Music/charging while sleeping still reads awake-and-happy;
     * low battery always droops unless plugged in.
     */
    fun mood(
        batteryPct: Int,
        charging: Boolean,
        musicPlaying: Boolean,
        hour24: Int,
        msSinceInteraction: Long,
        msSinceActivity: Long
    ): PetMood {
        val pct = batteryPct.coerceIn(0, 100)
        return when {
            msSinceInteraction in 0 until HAPPY_WINDOW_MS -> PetMood.HAPPY
            charging && pct >= 100 -> PetMood.FULL
            !charging && pct < LOW_BATTERY_PCT -> PetMood.LOW_BATTERY
            charging -> PetMood.CHARGING
            musicPlaying -> PetMood.MUSIC
            isNight(hour24) || msSinceActivity >= SLEEP_AFTER_IDLE_MS ->
                PetMood.SLEEPING
            else -> PetMood.IDLE
        }
    }

    fun isNight(hour24: Int): Boolean {
        val h = ((hour24 % 24) + 24) % 24
        return h >= NIGHT_START_HOUR || h < NIGHT_END_HOUR
    }

    /** One short mood word for the expanded card (minimal text). */
    fun moodWord(mood: PetMood): String = when (mood) {
        PetMood.IDLE -> "Chilling"
        PetMood.HAPPY -> "Happy"
        PetMood.CHARGING -> "Charging"
        PetMood.FULL -> "Full!"
        PetMood.MUSIC -> "Vibing"
        PetMood.LOW_BATTERY -> "Need charge"
        PetMood.SLEEPING -> "Sleeping"
    }

    /** Sprout -> bud -> flower. Bond never decays: no demotion. */
    fun growthStage(bond: Int): GrowthStage = when {
        bond >= FLOWER_AT_BOND -> GrowthStage.FLOWER
        bond >= BUD_AT_BOND -> GrowthStage.BUD
        else -> GrowthStage.SPROUT
    }

    /** 0..5 hearts from lifetime bond; never decreases. */
    fun hearts(bond: Int): Int =
        (max(0, bond) / BOND_PER_HEART).coerceIn(0, MAX_HEARTS)

    /** Per-heart fill 0..1: bond 6 = first heart 30% pink, so
     *  Feed/Pet/Play visibly progress from day one (daily cap 10
     *  made a full heart impossible on day one before). */
    fun heartFills(bond: Int): List<Float> =
        (0 until MAX_HEARTS).map { i ->
            ((max(0, bond) - i * BOND_PER_HEART).toFloat() /
                BOND_PER_HEART).coerceIn(0f, 1f)
        }

    fun bondFor(action: PetAction): Int = when (action) {
        PetAction.FEED -> BOND_FEED
        PetAction.PET -> BOND_PET
        PetAction.PLAY -> BOND_PLAY
    }

    /**
     * Bond after an interaction, honouring the daily cap.
     * Returns (newBond, newBondToday). Past the cap the pet still
     * reacts happily — only growth pauses until tomorrow.
     */
    fun bondAfter(
        action: PetAction,
        bond: Int,
        bondToday: Int
    ): Pair<Int, Int> {
        val room = max(0, BOND_DAILY_CAP - max(0, bondToday))
        val gain = min(bondFor(action), room)
        return max(0, bond) + gain to max(0, bondToday) + gain
    }

    // ---- Pure animation phases: f(frameClockMs) only -------------

    /** Breathing 0..1 (0 = rest, 1 = full inhale), 2.4s cycle. */
    fun breathPhase(frameClockMs: Long): Float {
        val t = (frameClockMs % BREATH_PERIOD_MS).toFloat() /
            BREATH_PERIOD_MS
        return (0.5f - 0.5f * cos(2f * PI.toFloat() * t))
    }

    /** Music sway -1..1, 1.6s cycle. Gentle; never fakes a beat. */
    fun swayPhase(frameClockMs: Long): Float {
        val t = (frameClockMs % SWAY_PERIOD_MS).toFloat() /
            SWAY_PERIOD_MS
        return sin(2f * PI.toFloat() * t)
    }

    /**
     * Eyelid closure 0 (open) .. 1 (shut). Deterministic jittered
     * blink every ~2.8-4.6s derived from the cycle index, so the
     * same clock always draws the same frame (testable, no state).
     * Sleeping / low-battery lids are applied by the renderer on
     * top of this; blinking itself never fully stops the eyes
     * opening again — the pet is always alive and well.
     */
    fun blinkClosure(frameClockMs: Long): Float {
        if (frameClockMs < 0) return 0f
        // Normalise so an epoch-millis clock cannot make the cycle
        // walk below unbounded; 1h wrap is invisible in practice.
        val t = frameClockMs % 3_600_000L
        // Walk jittered cycles until we land inside one.
        var cycleStart = 0L
        var cycle = 0L
        while (true) {
            val period = blinkPeriodMs(cycle)
            if (t < cycleStart + period) {
                val into = t - cycleStart
                // Blink sits at the end of each cycle.
                val blinkStart = period -
                    (BLINK_CLOSE_MS + BLINK_HOLD_MS + BLINK_OPEN_MS)
                if (into < blinkStart) return 0f
                val b = into - blinkStart
                return when {
                    b < BLINK_CLOSE_MS ->
                        b.toFloat() / BLINK_CLOSE_MS
                    b < BLINK_CLOSE_MS + BLINK_HOLD_MS -> 1f
                    else -> 1f - (b - BLINK_CLOSE_MS - BLINK_HOLD_MS)
                        .toFloat() / BLINK_OPEN_MS
                }.coerceIn(0f, 1f)
            }
            cycleStart += period
            cycle++
        }
    }

    /** 2800..4600ms, deterministic per cycle (splitmix-ish hash). */
    fun blinkPeriodMs(cycle: Long): Long {
        var x = cycle * -7046029254386353131L + 0x2545F4914F6CDD1DL
        x = x xor (x ushr 33)
        x *= -49064778989728563L
        x = x xor (x ushr 29)
        val frac = ((x ushr 11) and 0xFFFF).toFloat() / 0xFFFF
        return 2_800L + (frac * 1_800f).toLong()
    }

    /** Floating-hearts phase 0..1 for HAPPY/FULL, 1.8s loop. */
    fun heartsPhase(frameClockMs: Long): Float =
        ((frameClockMs % 1_800L).toFloat() / 1_800f).coerceIn(0f, 1f)

    /** Sleep "Zzz" rise phase 0..1, 2.6s loop. */
    fun zzzPhase(frameClockMs: Long): Float =
        ((frameClockMs % 2_600L).toFloat() / 2_600f).coerceIn(0f, 1f)
}

// ---------------------------------------------------------------------
// Compose UI
// ---------------------------------------------------------------------

/**
 * v4.2.53 single shared pet clock for the whole overlay: one
 * ticker, phase-continuous across surfaces, rate from
 * [PetFrameTiers] (interacting 16ms / expanded 33ms / idle 66ms /
 * saver 250ms / reduced-motion or hidden = static). The fastest
 * composed surface wins; when nothing is composed the ticker
 * dies. Read in draw phase only — ticks never recompose.
 */
object PetClockHub {
    val nowMs = mutableLongStateOf(0L)
    private var subscribers = 0
    private var fastestMs = Long.MAX_VALUE
    @Volatile var running = false
        private set

    /** Exactly one composed surface owns the ticker; if it
     *  leaves, another subscriber claims it within 200ms. */
    @Synchronized fun claim(): Boolean {
        if (running) return false
        running = true
        return true
    }

    @Synchronized fun release() { running = false }

    @Synchronized fun subscribe(delayMs: Long): Boolean {
        subscribers++
        if (delayMs in 1 until fastestMs) fastestMs = delayMs
        return subscribers == 1
    }

    @Synchronized fun unsubscribe() {
        subscribers = maxOf(0, subscribers - 1)
        if (subscribers == 0) fastestMs = Long.MAX_VALUE
    }

    @Synchronized fun currentDelayMs(): Long =
        if (fastestMs == Long.MAX_VALUE) 66L else fastestMs

    fun subscriberCount(): Int = subscribers
}

@Composable
internal fun rememberPetReduceMotion(): Boolean {
    val context = LocalContext.current
    var reduced by remember { mutableStateOf(false) }
    DisposableEffect(context) {
        fun read() {
            reduced = try {
                android.provider.Settings.Global.getFloat(
                    context.contentResolver,
                    android.provider.Settings.Global
                        .ANIMATOR_DURATION_SCALE, 1f
                ) == 0f
            } catch (e: Exception) { false }
        }
        read()
        val observer = object : android.database.ContentObserver(
            android.os.Handler(android.os.Looper.getMainLooper())
        ) {
            override fun onChange(selfChange: Boolean) = read()
        }
        try {
            context.contentResolver.registerContentObserver(
                android.provider.Settings.Global.getUriFor(
                    android.provider.Settings.Global
                        .ANIMATOR_DURATION_SCALE),
                false, observer)
        } catch (e: Exception) { }
        onDispose {
            try {
                context.contentResolver
                    .unregisterContentObserver(observer)
            } catch (e: Exception) { }
        }
    }
    return reduced
}

@Composable
private fun rememberPetClock(
    animate: Boolean,
    frameClockMs: Long?,
    expanded: Boolean = false,
    interacting: Boolean = false
): State<Long> {
    val context = LocalContext.current
    val reduced = rememberPetReduceMotion()
    val saver = remember(context) {
        try {
            val pm = context.getSystemService(
                android.os.PowerManager::class.java)
            pm?.isPowerSaveMode == true
        } catch (e: Exception) { false }
    }
    val delayMs = PetFrameTiers.frameDelayMs(
        expanded = expanded, interacting = interacting,
        batterySaver = saver, batteryPct = null,
        reduceMotion = reduced || !animate, visible = animate)
    if (frameClockMs == null && delayMs > 0L) {
        DisposableEffect(delayMs) {
            val first = PetClockHub.subscribe(delayMs)
            onDispose { PetClockHub.unsubscribe() }
        }
        LaunchedEffect(Unit) {
            // Owner ticks; others only watch for ownership.
            while (true) {
                if (PetClockHub.claim()) {
                    try {
                        val start =
                            android.os.SystemClock.uptimeMillis() -
                                PetClockHub.nowMs.longValue
                        while (PetClockHub.subscriberCount() > 0) {
                            PetClockHub.nowMs.longValue =
                                android.os.SystemClock
                                    .uptimeMillis() - start
                            kotlinx.coroutines.delay(
                                PetClockHub.currentDelayMs())
                        }
                    } finally {
                        PetClockHub.release()
                    }
                }
                kotlinx.coroutines.delay(200L)
            }
        }
    }
    val external = androidx.compose.runtime.rememberUpdatedState(
        frameClockMs)
    val frozen = remember { mutableLongStateOf(1200L) }
    return remember(delayMs) {
        androidx.compose.runtime.derivedStateOf {
            external.value ?: if (delayMs == 0L) frozen.longValue
            else PetClockHub.nowMs.longValue
        }
    }
}

/**
 * Idle zones with a cutout-safety guarantee
 * (2026-12-27): [IdlePillGeometry.zones] wings/cluster
 * are safe for a nominal centre hole, but its
 * shrink-to-fit fallback can overflow a WIDE centre
 * notch (dead x40..96: stacked wings need type below
 * its 12sp floor, fallback cluster then crosses the
 * hole). If any placed element intersects the real
 * forbidden span, re-place as wings here: pet ring
 * centred in the left wing, time over battery% in
 * the right wing, type stepping down to 10sp before
 * anything is dropped. No forbidden span / safe
 * zones = returned unchanged (K12x cluster intact).
 */
internal fun idleZonesSafe(
    pillWidthDp: Float,
    pillHeightDp: Float,
    forbidden: List<PillCutoutLogic.RectDp>,
    showPet: Boolean,
    timeText: String?,
    batteryText: String?,
    fontScale: Float = 1f
): IdlePillGeometry.Zones {
    val zones = IdlePillGeometry.zones(
        pillWidthDp, pillHeightDp, forbidden,
        showPet, timeText, batteryText, fontScale)
    val dead = PetCutoutSafe.deadSpan(
        pillWidthDp, forbidden) ?: return zones
    fun hits(left: Float, width: Float): Boolean =
        width > 0f && left < dead.second &&
            left + width > dead.first
    val unsafe = hits(zones.petLeftDp, zones.petSizeDp) ||
        hits(zones.timeLeftDp, zones.timeWidthDp) ||
        hits(zones.batteryIconLeftDp,
            zones.batteryIconWidthDp) ||
        hits(zones.batteryLeftDp, zones.batteryWidthDp)
    if (!unsafe) return zones
    val fs = fontScale.coerceIn(0.85f, 1.6f)
    val leftSeg = dead.first
    val rightLeft = dead.second + PetCutoutSafe.SNUG_DP
    val rightW = max(0f,
        pillWidthDp - 10f - rightLeft)
    val hasTime = !timeText.isNullOrBlank()
    val hasBatt = !batteryText.isNullOrBlank()
    var sp = 15f
    while (sp > 10f) {
        val tw = if (hasTime) IdlePillGeometry
            .textWidthDp(timeText!!, sp) * fs else 0f
        val bw = if (hasBatt) IdlePillGeometry
            .textWidthDp(batteryText!!, sp - 1f) * fs
            else 0f
        if (max(tw, bw) <= rightW) break
        sp -= 0.5f
    }
    val timeW = if (hasTime) min(rightW,
        IdlePillGeometry.textWidthDp(timeText!!, sp) * fs)
        else 0f
    val battW = if (hasBatt) min(rightW,
        IdlePillGeometry.textWidthDp(
            batteryText!!, sp - 1f) * fs) else 0f
    val petSize = if (showPet)
        min(32f, max(18f, leftSeg - 12f)) else 0f
    val petLeft = if (showPet)
        max(PetCutoutSafe.PAD_DP,
            (leftSeg - petSize) / 2f) else 0f
    // Pet OFF: battery icon rides the left wing
    // (level visual), stacked text stays right.
    val iconW = if (!showPet && hasBatt)
        min(20f, max(0f, leftSeg - 12f)) else 0f
    val iconLeft = if (iconW > 0f)
        max(PetCutoutSafe.PAD_DP,
            (leftSeg - iconW) / 2f) else 0f
    val stacked = hasTime && hasBatt
    return IdlePillGeometry.Zones(
        mode = IdlePillGeometry.Mode.WINGS,
        petLeftDp = petLeft, petSizeDp = petSize,
        timeLeftDp = if (hasTime) rightLeft else 0f,
        timeWidthDp = timeW, timeFontSp = sp,
        batteryIconLeftDp = iconLeft,
        batteryIconWidthDp = iconW,
        batteryLeftDp = if (hasBatt) rightLeft else 0f,
        batteryWidthDp = battW, batteryFontSp = sp - 1f,
        deadLeftDp = dead.first, deadRightDp = dead.second,
        maxInteriorGapDp = 0f,
        contentLeftDp = min(
            if (showPet) petLeft else iconLeft, rightLeft),
        contentRightDp = rightLeft + max(timeW, battW),
        stacked = stacked,
        timeYOffsetDp = if (stacked) -8.5f else 0f,
        batteryYOffsetDp = if (stacked) 8.5f else 0f)
}

/**
 * Idle pill content for the uniform 136x41dp shell
 * (caller owns the black shell + gestures; this fills
 * it). Geometry: [IdlePillGeometry] — one centred
 * cluster when no camera is inside the pill, snug
 * wings only around a real centre notch (2026-12-27;
 * the old phantom centre gap is gone).
 *  - pet OFF: time + battery icon + % as one cluster
 *  - pet ON (legacy/preview): pet + time + % cluster
 * Battery % is white, band colour only as a low alarm
 * (<20%); the icon/ring carries the band colour.
 * Null [timeText]/[batteryPct] hides that side.
 * [layout] = runtime cutout layout; null = preview.
 */
@Composable
fun IdlePillContent(
    timeText: String?,
    batteryPct: Int?,
    charging: Boolean,
    petEnabled: Boolean,
    petKind: PetKind = PetKind.PIKU,
    mood: PetMood = PetMood.IDLE,
    growth: GrowthStage = GrowthStage.SPROUT,
    animate: Boolean = true,
    frameClockMs: Long? = null,
    modifier: Modifier = Modifier,
    event: PetEvent = PetEvent.IDLE,
    colour: PetColour = PetColour.ORIGINAL,
    layout: PillCutoutLogic.Layout? = null
) {
    val clock = rememberPetClock(animate && petEnabled, frameClockMs)
    val pctColour = if (batteryPct != null && batteryPct < 20 && !charging)
        Color(IdleLogic.COLOR_LOW_ARGB) else Color.White
    // v4.2.76 non-pet idle: intrinsic centred Row, never
    // absolute offsets — time was clipping at the pill's
    // left edge ('16:47' showed as '47'). Only a real
    // splitting cutout needs the zone geometry below.
    if (!petEnabled &&
        layout?.forbiddenLocal.isNullOrEmpty()
    ) {
        Row(
            modifier = modifier.fillMaxSize()
                .padding(horizontal = 10.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (!timeText.isNullOrBlank()) {
                Text(
                    timeText,
                    style = TextStyle(
                        fontFamily = IslandFont,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = Color.White,
                        fontFeatureSettings = "tnum"),
                    maxLines = 1, softWrap = false)
            }
            if (batteryPct != null) {
                if (!timeText.isNullOrBlank()) {
                    Spacer(Modifier.width(8.dp))
                }
                BatteryIcon(
                    batteryPct, charging,
                    Modifier.size(20.dp, 11.dp))
                Spacer(Modifier.width(4.dp))
                Text(
                    IdleLogic.batteryText(batteryPct),
                    style = TextStyle(
                        fontFamily = IslandFont,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = pctColour,
                        fontFeatureSettings = "tnum"),
                    maxLines = 1, softWrap = false)
            }
        }
        return
    }
    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val zones = idleZonesSafe(
            pillWidthDp = maxWidth.value,
            pillHeightDp = maxHeight.value,
            forbidden = layout?.forbiddenLocal ?: emptyList(),
            showPet = petEnabled,
            timeText = timeText,
            batteryText = batteryPct?.let {
                IdleLogic.batteryText(it)
            },
            fontScale = LocalDensity.current.fontScale)
        if (petEnabled && zones.petSizeDp > 0f) {
            PetCanvas(
                kind = petKind,
                mood = if (event != PetEvent.IDLE)
                    PetEventLogic.moodFor(event) else mood,
                growth = growth,
                clock = clock,
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .offset(x = zones.petLeftDp.dp)
                    .size(zones.petSizeDp.dp),
                colour = colour,
                expression = PetEventLogic.expressionFor(event)
            )
        }
        if (!timeText.isNullOrBlank() &&
            zones.timeWidthDp > 0f) {
            Text(
                timeText,
                style = TextStyle(
                    fontFamily = IslandFont,
                    fontSize = zones.timeFontSp.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = Color.White,
                    fontFeatureSettings = "tnum"),
                maxLines = 1, softWrap = false,
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .offset(x = zones.timeLeftDp.dp,
                        y = zones.timeYOffsetDp.dp)
                    .width(zones.timeWidthDp.dp))
        }
        if (batteryPct != null &&
            zones.batteryIconWidthDp > 0f) {
            BatteryIcon(
                batteryPct, charging,
                Modifier.align(Alignment.CenterStart)
                    .offset(x = zones.batteryIconLeftDp.dp)
                    .size(zones.batteryIconWidthDp.dp, 11.dp))
        }
        if (batteryPct != null &&
            zones.batteryWidthDp > 0f) {
            Text(
                IdleLogic.batteryText(batteryPct),
                style = TextStyle(
                    fontFamily = IslandFont,
                    fontSize = zones.batteryFontSp.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = pctColour,
                    fontFeatureSettings = "tnum"),
                maxLines = 1, softWrap = false,
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .offset(x = zones.batteryLeftDp.dp,
                        y = zones.batteryYOffsetDp.dp)
                    .width(zones.batteryWidthDp.dp))
        }
    }
}

/** Canvas battery: band-coloured fill, white shell, bolt charging. */
@Composable
fun BatteryIcon(
    batteryPct: Int,
    charging: Boolean,
    modifier: Modifier = Modifier
) {
    val pct = batteryPct.coerceIn(0, 100)
    val fill = Color(IdleLogic.bandColorArgb(pct))
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        val bodyW = w * 0.88f
        val r = h * 0.32f
        // Shell
        drawRoundRect(
            color = Color.White.copy(alpha = 0.55f),
            size = Size(bodyW, h),
            cornerRadius = CornerRadius(r, r),
            style = Stroke(width = h * 0.11f)
        )
        // Nub
        drawRoundRect(
            color = Color.White.copy(alpha = 0.55f),
            topLeft = Offset(bodyW + w * 0.02f, h * 0.30f),
            size = Size(w * 0.09f, h * 0.40f),
            cornerRadius = CornerRadius(h * 0.14f, h * 0.14f)
        )
        // Fill (min sliver so 0% still reads as a battery)
        val inset = h * 0.17f
        val fillW = max(h * 0.22f, (bodyW - inset * 2) * pct / 100f)
        drawRoundRect(
            color = fill,
            topLeft = Offset(inset, inset),
            size = Size(fillW, h - inset * 2),
            cornerRadius = CornerRadius(r * 0.6f, r * 0.6f)
        )
        if (charging) {
            val cx = bodyW / 2f
            val bolt = Path().apply {
                moveTo(cx + w * 0.05f, h * 0.10f)
                lineTo(cx - w * 0.09f, h * 0.56f)
                lineTo(cx - w * 0.005f, h * 0.56f)
                lineTo(cx - w * 0.05f, h * 0.92f)
                lineTo(cx + w * 0.10f, h * 0.42f)
                lineTo(cx + w * 0.01f, h * 0.42f)
                close()
            }
            drawPath(bolt, Color.Black.copy(alpha = 0.85f))
        }
    }
}

/**
 * Expanded pet card (~320x176dp shell owned by caller): pet 96dp,
 * name + mood word, hearts, Feed and Pet buttons only.
 * Callbacks only — coordinator persists bond and re-derives mood.
 */
@Composable
fun PetExpandedCard(
    petKind: PetKind,
    mood: PetMood,
    growth: GrowthStage,
    bond: Int,
    batteryPct: Int?,
    charging: Boolean,
    onFeed: () -> Unit,
    onPet: () -> Unit,
    animate: Boolean = true,
    frameClockMs: Long? = null,
    modifier: Modifier = Modifier
) {
    val clock = rememberPetClock(animate, frameClockMs)
    Row(
        modifier = modifier.fillMaxSize().padding(horizontal = 18.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        PetCanvas(
            kind = petKind, mood = mood, growth = growth, clock = clock,
            modifier = Modifier.size(96.dp)
        )
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    petKind.displayName, color = Color.White,
                    fontSize = 19.sp, fontWeight = FontWeight.Bold
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    PetLogic.moodWord(mood),
                    color = Color.White.copy(alpha = 0.65f),
                    fontSize = 13.sp
                )
            }
            Spacer(Modifier.height(5.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                HeartsRow(PetGrowth.heartFills(bond))
                if (batteryPct != null) {
                    Spacer(Modifier.width(10.dp))
                    Text(
                        IdleLogic.batteryText(batteryPct),
                        color = Color(IdleLogic.bandColorArgb(batteryPct)),
                        fontSize = 12.sp, fontWeight = FontWeight.SemiBold
                    )
                    Spacer(Modifier.width(4.dp))
                    BatteryIcon(batteryPct, charging, Modifier.size(19.dp, 10.dp))
                }
            }
            Spacer(Modifier.height(13.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                PetActionButton(PetAction.FEED, "Feed", onFeed)
                PetActionButton(PetAction.PET, "Pet", onPet)
            }
        }
    }
}

@Composable
private fun HeartsRow(fills: List<Float>) {
    Canvas(Modifier.size(76.dp, 14.dp)) {
        val r = size.height * 0.42f
        for (i in 0 until PetLogic.MAX_HEARTS) {
            val cx = r + i * (size.width - 2 * r) /
                max(1, PetLogic.MAX_HEARTS - 1)
            drawHeart(
                center = Offset(cx, size.height / 2f), radius = r,
                color = Color.White.copy(alpha = 0.18f)
            )
            val fill = fills.getOrElse(i) { 0f }
            if (fill > 0f) {
                // Partial pink fill clipped to heart width.
                val left = cx - r * 1.5f
                val w = r * 3f * fill
                with(drawContext.canvas) {
                    save()
                    clipRect(left, 0f, left + w, size.height)
                    drawHeart(
                        center = Offset(cx, size.height / 2f),
                        radius = r, color = Color(0xFFFF5C8A)
                    )
                    restore()
                }
            }
        }
    }
}

@Composable
private fun PetActionButton(
    action: PetAction,
    label: String,
    onClick: () -> Unit
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .clip(RoundedCornerShape(16.dp))
            .background(Color.White.copy(alpha = 0.10f))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 8.dp)
    ) {
        Canvas(Modifier.size(22.dp)) {
            when (action) {
                PetAction.FEED -> { // berry + leaf
                    drawCircle(
                        Color(0xFFFF5C8A), size.minDimension * 0.34f,
                        Offset(size.width / 2f, size.height * 0.62f)
                    )
                    drawOval(
                        Color(0xFF7ED957),
                        topLeft = Offset(size.width * 0.48f, size.height * 0.06f),
                        size = Size(size.width * 0.42f, size.height * 0.26f)
                    )
                }
                PetAction.PET -> drawHeart(
                    Offset(size.width / 2f, size.height / 2f),
                    size.minDimension * 0.42f, Color(0xFFFF8FAB)
                )
                PetAction.PLAY -> { // ball with stripe
                    drawCircle(
                        Color(0xFF6EC6FF), size.minDimension * 0.40f, center
                    )
                    drawArc(
                        Color.White.copy(alpha = 0.85f), 20f, 140f, false,
                        topLeft = Offset(size.width * 0.22f, size.height * 0.22f),
                        size = Size(size.width * 0.56f, size.height * 0.56f),
                        style = Stroke(
                            width = size.minDimension * 0.13f,
                            cap = StrokeCap.Round
                        )
                    )
                }
            }
        }
        Spacer(Modifier.height(3.dp))
        Text(label, color = Color.White, fontSize = 11.sp, maxLines = 1, softWrap = false)
    }
}

internal fun DrawScope.drawHeart(center: Offset, radius: Float, color: Color) {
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

/**
 * The pet itself (v4.2.54 cute species: Mint Mochi Sprout /
 * Baby Axolotl / Pudding Chick), optional worker job + prop,
 * safe-box clipped so
 * nothing ever draws outside its stage. All motion is a pure
 * function of the shared frame clock, read in draw phase only.
 * Reduced motion = one static cosy pose, no particles.
 */
enum class PetExpression {
    NORMAL, HAPPY_EYES, WINK, STAR, HEART, DIZZY, SURPRISED, WAKE, DANCE
}

@Composable
fun PetCanvas(
    kind: PetKind,
    mood: PetMood,
    growth: GrowthStage = GrowthStage.SPROUT,
    animate: Boolean = true,
    frameClockMs: Long? = null,
    modifier: Modifier = Modifier,
    colour: PetColour = PetColour.ORIGINAL,
    expression: PetExpression = PetExpression.NORMAL,
    gazeX: Float = 0f,
    squash: Float = 0f,
    work: PetWork? = null,
    progress: Float = -1f,
    expanded: Boolean = false,
    interacting: Boolean = false,
    btKind: BtKind? = null
) {
    val clock = rememberPetClock(
        animate && (work == null || PetWorkLogic.animated(work)),
        frameClockMs, expanded = expanded, interacting = interacting)
    PetCanvas(kind, mood, growth, clock, modifier, colour,
        expression, gazeX, squash, work, progress, btKind)
}

@Composable
internal fun PetCanvas(
    kind: PetKind,
    mood: PetMood,
    growth: GrowthStage,
    clock: State<Long>,
    modifier: Modifier = Modifier,
    colour: PetColour = PetColour.ORIGINAL,
    expression: PetExpression = PetExpression.NORMAL,
    gazeX: Float = 0f,
    squash: Float = 0f,
    work: PetWork? = null,
    progress: Float = -1f,
    btKind: BtKind? = null
) {
    val reduced = rememberPetReduceMotion()
    val density = LocalDensity.current.density
    Canvas(modifier.clipToBounds().clearAndSetSemantics {}) {
        // Clock read in draw phase only: ticks never recompose.
        // Detail tier by dp, not pixels (same dp = same detail
        // on every density).
        val dpSize = size.minDimension / density
        val detail = when {
            dpSize < 32f -> 0
            dpSize < 72f -> 1
            else -> 2
        }
        // Safe-box: inset the whole rig so animated extents
        // (leaf, tentacles, props, squash) fit the stage;
        // clipToBounds above is the guarantee, this is why it
        // never visibly crops.
        clipRect(0f, 0f, size.width, size.height) {
            val inset = 0.07f
            withTransform({
                translate(size.width * inset, size.height * inset)
                scale(1f - inset * 2f, 1f - inset * 2f, Offset.Zero)
            }) {
                drawSpeciesPet(
                    kind, mood, growth,
                    if (reduced) 1200L else clock.value,
                    colour, expression, gazeX, squash, work,
                    progress, detail, reduced, btKind)
            }
        }
    }
}


internal fun DrawScope.drawGlossyEye(
    center: Offset,
    w: Float,
    h: Float,
    lid: Float,
    body: Color,
    expression: PetExpression = PetExpression.NORMAL,
    detail: Int = 1
) {
    if (expression == PetExpression.STAR && lid < 0.5f) {
        val r = w * 0.62f
        val star = Path().apply {
            for (i in 0 until 10) {
                val a = (i * 36f - 90f) * PI.toFloat() / 180f
                val rr = if (i % 2 == 0) r else r * 0.45f
                val px = center.x + cos(a) * rr
                val py = center.y + sin(a) * rr
                if (i == 0) moveTo(px, py) else lineTo(px, py)
            }
            close()
        }
        drawPath(star, Color(0xFFFFC107))
        return
    }
    if (expression == PetExpression.HEART && lid < 0.5f) {
        drawHeart(center, w * 0.52f, Color(0xFFFF5C8A))
        return
    }
    if (expression == PetExpression.DIZZY && lid < 0.5f) {
        val ink = Color(0xFF2B2135)
        drawLine(ink, Offset(center.x - w * 0.32f, center.y - w * 0.32f),
            Offset(center.x + w * 0.32f, center.y + w * 0.32f),
            strokeWidth = w * 0.16f, cap = StrokeCap.Round)
        drawLine(ink, Offset(center.x + w * 0.32f, center.y - w * 0.32f),
            Offset(center.x - w * 0.32f, center.y + w * 0.32f),
            strokeWidth = w * 0.16f, cap = StrokeCap.Round)
        return
    }
    val openH = max(h * 0.06f, h * (1f - lid))
    // Layered iris: plum base, violet depth, glossy highlights.
    drawOval(Color(0xFF2B2135),
        topLeft = Offset(center.x - w / 2f, center.y - openH / 2f),
        size = Size(w, openH))
    if (lid < 0.85f && detail > 0) {
        drawOval(Color(0xFF5B4A8A).copy(alpha = 0.85f),
            topLeft = Offset(center.x - w * 0.36f, center.y - openH * 0.10f),
            size = Size(w * 0.72f, openH * 0.52f))
        drawOval(Color(0xFF2B2135),
            topLeft = Offset(center.x - w * 0.20f, center.y - openH * 0.28f),
            size = Size(w * 0.40f, openH * 0.56f))
    }
    if (lid < 0.85f) {
        drawCircle(Color.White.copy(alpha = 0.97f), w * 0.21f,
            Offset(center.x - w * 0.17f, center.y - openH * 0.24f))
        drawCircle(Color.White.copy(alpha = 0.85f), w * 0.095f,
            Offset(center.x + w * 0.21f, center.y + openH * 0.20f))
        if (detail == 2) {
            drawCircle(Color.White.copy(alpha = 0.6f), w * 0.05f,
                Offset(center.x + w * 0.05f, center.y - openH * 0.38f))
        }
    }
    if (lid > 0.55f) {
        drawArc(Color(0xFF2B2135), 15f, 150f, false,
            topLeft = Offset(center.x - w * 0.58f, center.y - h * 0.30f),
            size = Size(w * 1.16f, h * 0.64f),
            style = Stroke(width = w * 0.17f, cap = StrokeCap.Round))
    }
}


// ---- Mood overlays -------------------------------------------------

internal fun DrawScope.drawSparkles(cx: Float, cy: Float, s: Float, frameMs: Long) {
    val phase = PetLogic.heartsPhase(frameMs)
    val spots = listOf(
        -0.46f to -0.30f, 0.46f to -0.36f, 0.52f to 0.05f, -0.52f to 0.02f
    )
    spots.forEachIndexed { i, (dx, dy) ->
        val tw = 0.5f + 0.5f * sin((phase + i * 0.25f) * 2f * PI.toFloat())
        val r = s * (0.020f + 0.022f * tw)
        val c = Offset(cx + dx * s, cy + dy * s)
        val star = Path().apply {
            moveTo(c.x, c.y - r)
            quadraticTo(c.x, c.y, c.x + r, c.y)
            quadraticTo(c.x, c.y, c.x, c.y + r)
            quadraticTo(c.x, c.y, c.x - r, c.y)
            quadraticTo(c.x, c.y, c.x, c.y - r)
            close()
        }
        drawPath(star, Color(0xFFFFD93D).copy(alpha = 0.45f + 0.55f * tw))
    }
}

internal fun DrawScope.drawFloatingHearts(cx: Float, cy: Float, s: Float, frameMs: Long) {
    val phase = PetLogic.heartsPhase(frameMs)
    for (i in 0..2) {
        val t = (phase + i / 3f) % 1f
        val x = cx + (i - 1) * s * 0.34f + sin(t * 5f + i) * s * 0.02f
        val y = cy - s * 0.30f - t * s * 0.26f
        drawHeart(
            Offset(x, y), s * 0.038f,
            Color(0xFFFF5C8A).copy(alpha = (1f - t) * 0.95f)
        )
    }
}

internal fun DrawScope.drawZzz(cx: Float, cy: Float, s: Float, frameMs: Long) {
    val phase = PetLogic.zzzPhase(frameMs)
    for (i in 0..2) {
        val t = (phase + i / 3f) % 1f
        val sizeZ = s * (0.05f + i * 0.028f)
        val x = cx + s * 0.34f + t * s * 0.10f
        val y = cy - s * 0.34f - t * s * 0.22f
        val a = (1f - t) * 0.9f
        val ink = Color(0xFFB8C7FF).copy(alpha = a)
        val w = sizeZ * 0.16f
        drawLine(ink, Offset(x, y), Offset(x + sizeZ, y), w, StrokeCap.Round)
        drawLine(
            ink, Offset(x + sizeZ, y), Offset(x, y + sizeZ), w,
            StrokeCap.Round
        )
        drawLine(
            ink, Offset(x, y + sizeZ), Offset(x + sizeZ, y + sizeZ), w,
            StrokeCap.Round
        )
    }
}

internal fun DrawScope.drawMusicNote(cx: Float, cy: Float, s: Float, frameMs: Long) {
    val phase = PetLogic.heartsPhase(frameMs)
    val bob = sin(phase * 2f * PI.toFloat()) * s * 0.02f
    val x = cx + s * 0.44f
    val y = cy - s * 0.30f + bob
    val ink = Color(0xFFB8C7FF)
    drawOval(
        ink,
        topLeft = Offset(x - s * 0.045f, y + s * 0.055f),
        size = Size(s * 0.09f, s * 0.065f)
    )
    drawLine(
        ink, Offset(x + s * 0.040f, y + s * 0.085f),
        Offset(x + s * 0.040f, y - s * 0.075f),
        strokeWidth = s * 0.016f, cap = StrokeCap.Round
    )
    val flag = Path().apply {
        moveTo(x + s * 0.040f, y - s * 0.075f)
        quadraticTo(
            x + s * 0.115f, y - s * 0.055f,
            x + s * 0.095f, y + s * 0.005f
        )
        quadraticTo(
            x + s * 0.075f, y - s * 0.030f,
            x + s * 0.040f, y - s * 0.035f
        )
        close()
    }
    drawPath(flag, ink)
}

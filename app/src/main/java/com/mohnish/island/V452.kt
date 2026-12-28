package com.mohnish.island

import android.app.Activity
import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin
import kotlinx.coroutines.delay

/**
 * v4.2.52: pet companion events, Aurora Comet charging cinema,
 * lock-screen charging wake, and small pure UI-state helpers.
 * Original code only. No INTERNET, single process.
 */

// ------------------------------------------------------------------
// Pet companion events (idle companion, never a game)
// ------------------------------------------------------------------

enum class PetEvent {
    IDLE, CHARGING, DOWNLOAD_DONE, MUSIC, NOTIFICATION, TIMER_DONE,
    LOW_BATTERY, NIGHT, MORNING, TAP, CALL_END, FULL, UNLOCK
}

object PetEventLogic {
    /** Lowest priority: any real alert wins instantly. */
    fun shouldYield(realAlertPresent: Boolean): Boolean =
        realAlertPresent

    fun moodFor(event: PetEvent): PetMood = when (event) {
        PetEvent.CHARGING -> PetMood.CHARGING
        PetEvent.FULL, PetEvent.DOWNLOAD_DONE,
        PetEvent.TIMER_DONE, PetEvent.TAP,
        PetEvent.CALL_END, PetEvent.MORNING,
        PetEvent.UNLOCK, PetEvent.NOTIFICATION -> PetMood.HAPPY
        PetEvent.MUSIC -> PetMood.MUSIC
        PetEvent.LOW_BATTERY -> PetMood.LOW_BATTERY
        PetEvent.NIGHT -> PetMood.SLEEPING
        PetEvent.IDLE -> PetMood.IDLE
    }

    fun expressionFor(event: PetEvent): PetExpression = when (event) {
        PetEvent.NOTIFICATION -> PetExpression.SURPRISED
        PetEvent.DOWNLOAD_DONE, PetEvent.TIMER_DONE,
        PetEvent.FULL -> PetExpression.HEART
        PetEvent.MUSIC -> PetExpression.DANCE
        PetEvent.MORNING, PetEvent.UNLOCK -> PetExpression.WAKE
        PetEvent.TAP -> PetExpression.HAPPY_EYES
        PetEvent.CALL_END -> PetExpression.WINK
        else -> PetExpression.NORMAL
    }

    /** Particles stay inside the pill: hard cap. */
    fun particleCap(expanded: Boolean): Int = if (expanded) 12 else 6

    fun eventForCard(type: CardType, percent: Int): PetEvent? = when {
        type == CardType.CHARGING && percent >= 100 -> PetEvent.FULL
        type == CardType.CHARGING -> PetEvent.CHARGING
        type == CardType.MEDIA -> PetEvent.MUSIC
        type == CardType.PROGRESS && percent >= 100 ->
            PetEvent.DOWNLOAD_DONE
        type == CardType.CLOCK || type == CardType.COUNTDOWN ->
            PetEvent.TIMER_DONE
        else -> null
    }

    /** Morning stretch window; night sleep window. */
    fun dayEvent(hour24: Int): PetEvent = when (((hour24 % 24) + 24) % 24) {
        in 5..8 -> PetEvent.MORNING
        in 23..23, in 0..4 -> PetEvent.NIGHT
        else -> PetEvent.IDLE
    }

    /** Sound + haptics: both default OFF (v4.2.53). */
    const val SOUND_DEFAULT = false
    const val HAPTICS_DEFAULT = false

    /** Low-battery chirp at most once an hour. */
    fun lowBatterySoundAllowed(lastMs: Long, nowMs: Long): Boolean =
        nowMs - lastMs >= 3_600_000L
}

/** Latest pet event for the idle pill / guest corner. */
object PetEventHub {
    @Volatile var event: PetEvent = PetEvent.IDLE
        private set
    @Volatile var atMs: Long = 0L
        private set

    fun post(e: PetEvent, nowMs: Long = System.currentTimeMillis()) {
        event = e; atMs = nowMs
    }

    /** Event decays back to idle after its moment. */
    fun current(nowMs: Long = System.currentTimeMillis()): PetEvent =
        if (nowMs - atMs in 0..4_000L) event else PetEvent.IDLE
}

// ------------------------------------------------------------------
// Aurora Comet charging cinema (pure logic)
// ------------------------------------------------------------------

object ChargingCinemaLogic {
    /** Plug flicker debounce: ignore toggles faster than this. */
    const val PLUG_DEBOUNCE_MS = 450L
    /** Entrance sequence length; then steady and still. */
    const val ENTRANCE_MS = 1_900L
    const val LOCK_WAKE_MS = 2_500L

    fun plugAccepted(lastChangeMs: Long, nowMs: Long): Boolean =
        nowMs - lastChangeMs >= PLUG_DEBOUNCE_MS

    /** Bolt draws first (0..0.35), then comet sweeps. */
    fun boltProgress(t: Float): Float =
        (t.coerceIn(0f, 1f) / 0.35f).coerceIn(0f, 1f)

    /** Comet sweep lands on the REAL percent, never from a fake
     *  count-up: the number shown is always the true percent. */
    fun sweepFraction(t: Float, percent: Int): Float {
        val p = percent.coerceIn(0, 100) / 100f
        val k = ((t.coerceIn(0f, 1f) - 0.25f) / 0.75f)
            .coerceIn(0f, 1f)
        val eased = 1f - (1f - k) * (1f - k) * (1f - k)
        return p * eased
    }

    /** Sparse sparks: pill max 6, card max 12, none when steady. */
    fun sparkCount(expanded: Boolean, entranceT: Float): Int =
        if (entranceT >= 1f) 0 else if (expanded) 12 else 6

    /** Band colour crossfades near 20 / 50 instead of snapping. */
    fun bandColorArgb(percent: Int): Int =
        IdleLogic.bandColorArgb(percent)

    fun crossfadeBand(percent: Int): Pair<Int, Int> {
        // (from,to) around a boundary within +-2 points.
        return when {
            percent in 18..22 ->
                IdleLogic.COLOR_LOW_ARGB to IdleLogic.COLOR_MID_ARGB
            percent in 48..52 ->
                IdleLogic.COLOR_MID_ARGB to IdleLogic.COLOR_HIGH_ARGB
            else -> bandColorArgb(percent) to bandColorArgb(percent)
        }
    }

    fun crossfadeT(percent: Int): Float = when {
        percent in 18..22 -> (percent - 18) / 4f
        percent in 48..52 -> (percent - 48) / 4f
        else -> 0f
    }

    /** ETA: smoothed, rounded, "~" only. Unstable -> tier word.
     *  No watts, no decimals, ever. */
    fun etaText(remainMs: Long?, percent: Int): String {
        if (percent >= 100) return "Fully charged"
        val ms = remainMs ?: return tierWord(percent)
        if (ms !in 1..86_400_000L) return tierWord(percent)
        val mins = ((ms + 30_000L) / 60_000L).toInt()
        return when {
            mins < 2 -> "~1 min to full"
            mins < 60 -> "~$mins min to full"
            else -> "~${mins / 60} h ${mins % 60} min to full"
        }
    }

    fun tierWord(percent: Int): String = when {
        percent >= 100 -> "Fully charged"
        percent < 20 -> "Charging"
        percent <= 50 -> "Fast charging"
        else -> "Charging"
    }

    /** EMA smoothing so ETA never jumps minute to minute. */
    fun smoothEta(prevMs: Long?, nextMs: Long?): Long? = when {
        nextMs == null || nextMs !in 1..86_400_000L -> prevMs
        prevMs == null -> nextMs
        else -> (prevMs * 0.7 + nextMs * 0.3).toLong()
    }

    /** Lock wake policy: default OFF, short, dim, never blocks
     *  unlock. Finish on unlock / call / screen off / timeout. */
    fun lockWakeAllowed(
        enabled: Boolean, locked: Boolean, charging: Boolean,
        callActive: Boolean, screenOn: Boolean
    ): Boolean = enabled && locked && charging &&
        !callActive && screenOn

    fun lockShouldFinish(
        unlocked: Boolean, callActive: Boolean,
        screenOff: Boolean, elapsedMs: Long
    ): Boolean = unlocked || callActive || screenOff ||
        elapsedMs >= LOCK_WAKE_MS

    /** OLED pixel shift: tiny slow orbit, +-2dp. */
    fun pixelShift(elapsedMs: Long): Pair<Int, Int> {
        val phase = (elapsedMs / 800L) % 4L
        return when (phase) {
            0L -> 0 to 0
            1L -> 2 to 0
            2L -> 2 to 2
            else -> 0 to 2
        }
    }
}

/**
 * Aurora Comet ring: bolt draws, comet arc sweeps to the real
 * percent with a glowing head, sparse sparks, then steady.
 * [entrance] 0..1; at 1 the drawing is completely static.
 */
@Composable
fun AuroraCometRing(
    percent: Int,
    entrance: Float,
    expanded: Boolean,
    modifier: Modifier = Modifier
) {
    val pct = percent.coerceIn(0, 100)
    val (fromArgb, toArgb) = ChargingCinemaLogic.crossfadeBand(pct)
    val band = lerp(
        Color(fromArgb), Color(toArgb),
        ChargingCinemaLogic.crossfadeT(pct)
    )
    Canvas(modifier) {
        val s = size.minDimension
        val centre = Offset(size.width / 2f, size.height / 2f)
        val radius = s * 0.42f
        val stroke = s * 0.055f
        val arcSize = Size(radius * 2, radius * 2)
        val topLeft = Offset(centre.x - radius, centre.y - radius)
        // Track.
        drawArc(
            Color.White.copy(alpha = 0.14f), -90f, 360f, false,
            topLeft, arcSize, style = Stroke(stroke, cap = StrokeCap.Round)
        )
        val sweep = ChargingCinemaLogic.sweepFraction(entrance, pct)
        if (sweep > 0f) {
            // Aurora gradient along the arc (band -> violet -> cyan).
            drawArc(
                brush = Brush.sweepGradient(
                    listOf(band, Color(0xFF9D7BFF), Color(0xFF5AC8FA), band),
                    centre
                ),
                startAngle = -90f, sweepAngle = 360f * sweep,
                useCenter = false, topLeft = topLeft, size = arcSize,
                style = Stroke(stroke, cap = StrokeCap.Round)
            )
            // Comet head: bright core + halo at the arc tip.
            val ang = (-90f + 360f * sweep) * PI.toFloat() / 180f
            val head = Offset(
                centre.x + radius * cos(ang),
                centre.y + radius * sin(ang)
            )
            drawCircle(band.copy(alpha = 0.35f), stroke * 1.9f, head)
            drawCircle(Color.White, stroke * 0.72f, head)
            // Sparse sparks trailing the head, entrance only.
            val sparks = ChargingCinemaLogic.sparkCount(expanded, entrance)
            for (i in 0 until sparks) {
                val back = (i + 1) * 0.045f
                val a2 = ang - back * 2f * PI.toFloat() * sweep
                val r2 = radius + sin(i * 2.4f) * stroke * 1.6f
                val alpha = (1f - i.toFloat() / maxOf(1, sparks)) *
                    (1f - entrance)
                if (alpha > 0.02f) {
                    drawCircle(
                        band.copy(alpha = alpha * 0.8f),
                        stroke * 0.30f,
                        Offset(
                            centre.x + r2 * cos(a2),
                            centre.y + r2 * sin(a2)
                        )
                    )
                }
            }
        }
        // Bolt draws in, or a check at 100%.
        val boltT = ChargingCinemaLogic.boltProgress(entrance)
        if (pct >= 100) {
            val check = Path().apply {
                moveTo(centre.x - s * 0.16f, centre.y)
                lineTo(centre.x - s * 0.05f, centre.y + s * 0.12f)
                lineTo(centre.x + s * 0.18f, centre.y - s * 0.14f)
            }
            drawPath(
                check, band,
                style = Stroke(s * 0.055f, cap = StrokeCap.Round)
            )
        } else if (boltT > 0f) {
            val h = s * 0.30f * boltT
            val w = s * 0.17f
            val bolt = Path().apply {
                moveTo(centre.x + w * 0.35f, centre.y - h)
                lineTo(centre.x - w * 0.55f, centre.y + h * 0.15f)
                lineTo(centre.x - w * 0.05f, centre.y + h * 0.15f)
                lineTo(centre.x - w * 0.35f, centre.y + h)
                lineTo(centre.x + w * 0.55f, centre.y - h * 0.15f)
                lineTo(centre.x + w * 0.05f, centre.y - h * 0.15f)
                close()
            }
            drawPath(bolt, band.copy(alpha = 0.25f + 0.75f * boltT))
        }
    }
}

/** Entrance driver: runs once per plug, then holds steady. */
@Composable
fun rememberCinemaEntrance(key: Any?): Float {
    val anim = remember(key) { Animatable(0f) }
    LaunchedEffect(key) {
        anim.snapTo(0f)
        anim.animateTo(
            1f,
            tween(
                ChargingCinemaLogic.ENTRANCE_MS.toInt(),
                easing = FastOutSlowInEasing
            )
        )
    }
    return anim.value
}

// ------------------------------------------------------------------
// Lock-screen charging wake (default OFF, never blocks unlock)
// ------------------------------------------------------------------

/**
 * Shows the comet over the lock screen for ~2.5s when plugged
 * in while locked. showWhenLocked only: it never dismisses the
 * keyguard, never asks for a PIN, and finishes on unlock, call,
 * screen-off, tap, back, or timeout. Dim + pixel-shifted.
 * OEMs may still show their own lock screen first; the toggle
 * subtitle says so honestly.
 */
class ChargingLockActivity : ComponentActivity() {
    private var receiver: BroadcastReceiver? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= 27) {
            setShowWhenLocked(true)
            // Deliberately NOT setTurnScreenOn for long: wake is
            // brief and the system timeout still applies.
            setTurnScreenOn(true)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(
                WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                    WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON
            )
        }
        window.attributes = window.attributes.apply {
            screenBrightness = 0.25f // dim
        }
        val pct = intent.getIntExtra("percent", -1)
        setContent {
            ChargingLockContent(pct) { finish() }
        }
        receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context?, i: Intent?) {
                when (i?.action) {
                    Intent.ACTION_USER_PRESENT,
                    Intent.ACTION_SCREEN_OFF -> finish()
                }
            }
        }
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_USER_PRESENT)
            addAction(Intent.ACTION_SCREEN_OFF)
        }
        try { registerReceiver(receiver, filter) } catch (t: Throwable) { }
    }

    override fun onPause() {
        super.onPause()
        // Unlock / call / shade: never linger over anything.
        val km = getSystemService(KeyguardManager::class.java)
        if (km?.isKeyguardLocked != true) finish()
    }

    override fun onDestroy() {
        receiver?.let {
            try { unregisterReceiver(it) } catch (t: Throwable) { }
        }
        super.onDestroy()
    }

    companion object {
        fun maybeShow(context: Context, percent: Int) {
            val km = context.getSystemService(KeyguardManager::class.java)
            val locked = km?.isKeyguardLocked == true
            if (!ChargingCinemaLogic.lockWakeAllowed(
                    enabled = Prefs.chargingLockWake,
                    locked = locked, charging = true,
                    callActive = false, screenOn = true
                )
            ) return
            try {
                context.startActivity(
                    Intent(context, ChargingLockActivity::class.java)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        .putExtra("percent", percent)
                )
            } catch (t: Throwable) {
                DiagLog.log(
                    DiagLog.STATE,
                    "charging lock wake blocked ${t.javaClass.simpleName}"
                )
            }
        }
    }
}

@Composable
private fun ChargingLockContent(percent: Int, onDone: () -> Unit) {
    var elapsed by remember { mutableIntStateOf(0) }
    var pct by remember { mutableIntStateOf(percent) }
    LaunchedEffect(Unit) {
        val start = System.currentTimeMillis()
        while (true) {
            delay(200L)
            elapsed = (System.currentTimeMillis() - start).toInt()
            if (ChargingCinemaLogic.lockShouldFinish(
                    unlocked = false, callActive = false,
                    screenOff = false, elapsedMs = elapsed.toLong()
                )
            ) { onDone(); break }
        }
    }
    val entrance = rememberCinemaEntrance(Unit)
    val (dx, dy) = ChargingCinemaLogic.pixelShift(elapsed.toLong())
    Box(
        Modifier.fillMaxSize().background(Color.Black)
            .clickable { onDone() },
        contentAlignment = Alignment.Center
    ) {
        Column(
            Modifier.offset(dx.dp, dy.dp).padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            AuroraCometRing(
                percent = pct.coerceAtLeast(0), entrance = entrance,
                expanded = true, modifier = Modifier.size(190.dp)
            )
            if (pct >= 0) {
                Text(
                    "$pct%",
                    color = Color.White, fontSize = 56.sp,
                    fontWeight = FontWeight.Light
                )
            }
            Text(
                ChargingCinemaLogic.tierWord(pct.coerceAtLeast(0)),
                color = Color.White.copy(alpha = 0.65f),
                fontSize = 15.sp, fontWeight = FontWeight.Medium
            )
        }
    }
}

// ------------------------------------------------------------------
// Small pure UI-state helpers (v4.2.52 declutter)
// ------------------------------------------------------------------

object HomeStatusLogic {
    data class Status(val title: String, val subtitle: String)

    /** Home status truth: never "on/ready" with missing > 0. */
    fun status(masterOn: Boolean, missing: Int, limited: Boolean): Status =
        when {
            // Master off must not hide missing permissions:
            // the banner still routes to Repair (v4.2.60).
            !masterOn && missing > 0 -> Status(
                "Island is off",
                if (missing == 1) {
                    "1 permission missing · tap to fix"
                } else {
                    "$missing permissions missing · tap to fix"
                }
            )
            !masterOn && limited -> Status(
                "Island is off",
                "Limited mode · tap for Permissions"
            )
            !masterOn -> Status(
                "Island is off",
                "Tap the circle to turn on · tap here for Permissions"
            )
            limited -> Status(
                "Needs attention",
                "Limited mode — Advanced Protection is on"
            )
            missing == 1 -> Status(
                "Needs attention", "1 permission missing"
            )
            missing > 1 -> Status(
                "Needs attention", "$missing permissions missing"
            )
            else -> Status("Island is on", "Listening for apps")
        }
}

object CardOrderLogic {
    /** Stored order merged with defaults, duplicates removed. */
    fun merged(stored: List<String>, defaults: List<String>): List<String> =
        (stored.filter { it in defaults } + defaults).distinct()
}

object OnboardingLogic {
    const val STEPS = 3
    /** One job per screen, simple English, <= 25 words. */
    val TITLES = listOf(
        "See notifications in the island",
        "Show over your apps",
        "Keep it alive"
    )
    val BODIES = listOf(
        "Allow notification access so alerts can appear.",
        "Allow Accessibility so the island can float on top.",
        "Set battery to Unrestricted so Android does not stop it."
    )
    fun progressLabel(step: Int): String =
        "${step.coerceIn(0, STEPS - 1) + 1} of $STEPS"
}

object SenseCopy {
    /** Simple English only. No Hinglish, no jargon. */
    fun status(context: SenseContext): String = when (context) {
        SenseContext.VIDEO, SenseContext.FULLSCREEN ->
            "Video on screen. Island is dim."
        SenseContext.GAME -> "Game on screen. Island is dim."
        SenseContext.OTP_ENTRY ->
            "Code screen. A small lock shows."
        SenseContext.SENSITIVE ->
            "Private screen. Island is dim."
        SenseContext.TYPING -> "Typing screen."
        SenseContext.MEDIA -> "Music screen."
        else -> "Normal screen. Nothing happens. That is fine."
    }

    fun explain(context: SenseContext): String = when (context) {
        SenseContext.OTP_ENTRY ->
            "This looks like a code entry screen, so a small " +
                "lock shows in the island. Nothing is read."
        SenseContext.VIDEO, SenseContext.FULLSCREEN,
        SenseContext.GAME ->
            "Video or game is on screen, so the island dims " +
                "to stay out of the way."
        SenseContext.SENSITIVE ->
            "This looks like a private screen, so the island dims."
        else ->
            "The island only notices the kind of screen. " +
                "It never reads what is on it."
    }
}

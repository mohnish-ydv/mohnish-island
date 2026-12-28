package com.mohnish.island

import android.graphics.Paint
import kotlin.math.atan2
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.security.SecureRandom
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.min
import kotlin.math.sin
import kotlin.random.Random
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Decide (v4.2.76, new Toolbox tile) — one tile, six ways
 * to settle it: picker wheel, Yes/No, coin, dice, number,
 * teams/order. Research notes (wheel-of-names sites +
 * decision-maker apps, 2026-12-27):
 *  - The winner is drawn FIRST from a secure random source;
 *    the wheel animation then lands on that slice. Speed of
 *    the tap/animation never changes the odds, and the
 *    result is identical on a slow phone.
 *  - Remove-winner turns the wheel into a draw without
 *    replacement (nobody wins twice); restore puts everyone
 *    back. Duplicate lines are kept: two slices, double
 *    chance — deliberate, not a bug.
 *  - One tap, zero setup for Yes/No, coin, dice, number:
 *    the button is the whole tool. Names are typed/pasted
 *    one per line (commas also split), shuffle reorders,
 *    teams are shuffled then dealt like cards so sizes
 *    differ by at most one.
 *  - Tick feedback as slices pass the pointer + a long
 *    ease-out deceleration is what makes a spin feel real.
 * Fully offline: no INTERNET, no account, names never
 * leave the device. Coordinator wires the ONE tile
 * (key/label/glyph below) and the haptic/sound slots.
 */
object DecisionHelper {
    const val TILE_KEY = "decide"
    /** Tile label. Simple English, one word, fits beside
     *  Timer/Pomodoro. ("Faisla" was the runner-up: warmer
     *  Hinglish, but Decide reads instantly for lakhs of
     *  users who do not speak Hindi.) */
    const val TILE_LABEL = "Decide"
}

enum class DecisionMode(val label: String) {
    WHEEL("Wheel"), YES_NO("Yes/No"), COIN("Coin"),
    DICE("Dice"), NUMBER("Number"), TEAMS("Teams")
}

/** Coordinator maps these to Actions.haptic / its sound
 *  engine. Tick = slice passing the pointer (throttle
 *  there if the pattern is strong). */
enum class DecisionHaptic { TAP, TICK, WIN, FLIP, ROLL }
enum class DecisionSound { TAP, TICK, SPIN, WIN, COIN, DICE, POP }

/** Injectable randomness: secure in production, seeded/
 *  scripted in tests. nextInt must be uniform in
 *  [0, bound) — SecureRandom.nextInt already is. */
interface DecisionRng {
    fun nextInt(bound: Int): Int
    fun nextFloat(): Float
}

object SecureDecisionRng : DecisionRng {
    private val secure = SecureRandom()
    override fun nextInt(bound: Int): Int {
        require(bound > 0) { "bound must be positive" }
        return secure.nextInt(bound)
    }
    override fun nextFloat(): Float = secure.nextFloat()
}

class SeededDecisionRng(seed: Long) : DecisionRng {
    private val random = Random(seed)
    override fun nextInt(bound: Int): Int {
        require(bound > 0) { "bound must be positive" }
        return random.nextInt(bound)
    }
    override fun nextFloat(): Float = random.nextFloat()
}

/** Pure logic. No Android, no Compose — unit-tested. */
object DecisionHelperLogic {
    const val MAX_NAMES = 60
    const val MAX_NAME_CHARS = 40
    const val MAX_DICE = 6
    const val MAX_TEAMS = 6
    const val MIN_TEAMS = 2
    const val SPIN_TURNS = 5
    const val SPIN_MS = 4200

    /** Blank by default (owner rule v4.2.78): no
     *  prefilled names; the wheel invites adding them
     *  and SPIN stays disabled until 2+ exist. */
    val DEFAULT_NAMES: List<String> = emptyList()

    // ---- names -------------------------------------------------

    /** One per line; commas also split (pasted lists).
     *  Blanks dropped, duplicates KEPT (double slice =
     *  double chance), capped for a legible wheel. */
    fun parseNames(text: String): List<String> =
        text.split('\n', ',')
            .map { it.trim().take(MAX_NAME_CHARS) }
            .filter { it.isNotEmpty() }
            .take(MAX_NAMES)

    fun cleanNames(names: List<String>): List<String> =
        names.map { it.trim().take(MAX_NAME_CHARS) }
            .filter { it.isNotEmpty() }
            .take(MAX_NAMES)

    fun namesToText(names: List<String>): String =
        names.joinToString("\n")

    /** Persistence slot: coordinator may store this string
     *  in Prefs; no schema change needed here. */
    fun encodeNames(names: List<String>): String =
        cleanNames(names).joinToString("\n") {
            it.replace("\\", "\\\\").replace("\n", "\\n")
        }

    fun decodeNames(stored: String): List<String> {
        if (stored.isBlank()) return emptyList()
        return cleanNames(stored.split("\n").map { line ->
            val out = StringBuilder(); var i = 0
            while (i < line.length) {
                if (line[i] == '\\' && i + 1 < line.length) {
                    out.append(
                        if (line[i + 1] == 'n') '\n'
                        else line[i + 1])
                    i += 2
                } else { out.append(line[i]); i++ }
            }
            out.toString()
        })
    }

    // ---- wheel geometry ---------------------------------------
    // Local wheel space: 0 deg = top (pointer), clockwise.
    // Segment i spans [i*seg, (i+1)*seg). After rotating the
    // wheel by R degrees clockwise, the pointer reads the
    // segment containing mod(-R, 360).

    fun segmentDegrees(count: Int): Float =
        if (count <= 0) 360f else 360f / count

    fun mod360(degrees: Float): Float {
        val m = degrees % 360f
        return if (m < 0f) m + 360f else m
    }

    fun winnerIndexAtRotation(rotation: Float, count: Int): Int {
        if (count <= 0) return -1
        val seg = segmentDegrees(count)
        return floor(mod360(-rotation) / seg).toInt()
            .coerceIn(0, count - 1)
    }

    /**
     * Final rotation for a spin starting at [current] that
     * lands [winner] under the pointer. Always moves
     * forward at least [turns] full turns (never backwards,
     * never a lazy half-spin). [jitter] in [-0.35, 0.35]
     * offsets the resting point inside the slice so it does
     * not stop dead-centre every time; the winner is the
     * same regardless.
     */
    fun targetRotation(
        current: Float,
        winner: Int,
        count: Int,
        turns: Int = SPIN_TURNS,
        jitter: Float = 0f
    ): Float {
        require(count > 0) { "wheel needs entries" }
        val seg = segmentDegrees(count)
        val w = winner.coerceIn(0, count - 1)
        val centre = (w + 0.5f) * seg
        val rest = mod360(-centre +
            jitter.coerceIn(-0.35f, 0.35f) * seg)
        val delta = mod360(rest - mod360(current))
        return current + turns.coerceAtLeast(1) * 360f + delta
    }

    /** Ease-out quint: fast launch, long physical settle.
     *  angleAt(0)=from, angleAt(1)=to, velocity only falls. */
    fun easeOutQuint(t: Float): Float {
        val x = t.coerceIn(0f, 1f)
        val inv = 1f - x
        return 1f - inv * inv * inv * inv * inv
    }

    fun angleAt(from: Float, to: Float, t: Float): Float =
        from + (to - from) * easeOutQuint(t)

    /** Slices passed between two rotations — drives the
     *  tick haptic/sound. Forward spins only. */
    fun ticksBetween(from: Float, to: Float, count: Int): Int {
        if (count <= 0 || to <= from) return 0
        val seg = segmentDegrees(count)
        return (floor(to / seg) - floor(from / seg))
            .toInt().coerceAtLeast(0)
    }

    /** Palette slot per segment; neighbours never share a
     *  colour, including last-vs-first when count % 8 == 1. */
    fun paletteIndex(index: Int, count: Int, palette: Int = 8): Int {
        if (palette <= 1) return 0
        var slot = ((index % palette) + palette) % palette
        if (index == count - 1 && count > 1 &&
            slot == paletteIndex(0, count, palette)) {
            slot = (slot + 1) % palette
        }
        return slot
    }

    fun pickIndex(count: Int, rng: DecisionRng): Int {
        require(count > 0) { "nothing to pick" }
        return rng.nextInt(count)
    }

    /** Draw without replacement. Removing the last entry
     *  leaves an empty wheel (UI offers Restore). */
    fun removeWinner(
        names: List<String>, winnerIndex: Int
    ): List<String> =
        if (winnerIndex !in names.indices) names
        else names.filterIndexed { i, _ -> i != winnerIndex }

    // ---- quick tools ------------------------------------------

    enum class YesNo { YES, NO, MAYBE }
    enum class CoinSide { HEADS, TAILS }

    fun yesNo(rng: DecisionRng, includeMaybe: Boolean): YesNo =
        when (rng.nextInt(if (includeMaybe) 3 else 2)) {
            0 -> YesNo.YES
            1 -> YesNo.NO
            else -> YesNo.MAYBE
        }

    fun coin(rng: DecisionRng): CoinSide =
        if (rng.nextInt(2) == 0) CoinSide.HEADS
        else CoinSide.TAILS

    /** [count] dice clamped 1..6, each 1..[sides]. */
    fun rollDice(
        count: Int, rng: DecisionRng, sides: Int = 6
    ): List<Int> {
        val s = sides.coerceIn(2, 100)
        return List(count.coerceIn(1, MAX_DICE)) {
            rng.nextInt(s) + 1
        }
    }

    /** Pip centres on a 3x3 grid (0..2, 0..2) per face. */
    fun pips(face: Int): List<Pair<Int, Int>> = when (face) {
        1 -> listOf(1 to 1)
        2 -> listOf(0 to 0, 2 to 2)
        3 -> listOf(0 to 0, 1 to 1, 2 to 2)
        4 -> listOf(0 to 0, 2 to 0, 0 to 2, 2 to 2)
        5 -> listOf(0 to 0, 2 to 0, 1 to 1, 0 to 2, 2 to 2)
        6 -> listOf(0 to 0, 2 to 0, 0 to 1, 2 to 1, 0 to 2, 2 to 2)
        else -> emptyList()
    }

    /** Inclusive range; swapped ends are forgiven, full
     *  Int span cannot overflow (Long maths). */
    fun randomNumber(min: Int, max: Int, rng: DecisionRng): Int {
        val lo = minOf(min, max).toLong()
        val hi = maxOf(min, max).toLong()
        val span = hi - lo + 1L
        if (span <= 1L) return lo.toInt()
        // Rejection-free for every realistic UI range; the
        // full-span corner falls back to two 16-bit draws.
        return if (span <= Int.MAX_VALUE) {
            (lo + rng.nextInt(span.toInt())).toInt()
        } else {
            val bits = (rng.nextInt(65536) shl 16) or
                rng.nextInt(65536)
            (lo + (bits.toLong() and 0xFFFFFFFFL) % span).toInt()
        }
    }

    // ---- shuffle / teams --------------------------------------

    /** Fisher-Yates: every order equally likely. */
    fun <T> shuffled(items: List<T>, rng: DecisionRng): List<T> {
        val out = items.toMutableList()
        for (i in out.lastIndex downTo 1) {
            val j = rng.nextInt(i + 1)
            val tmp = out[i]; out[i] = out[j]; out[j] = tmp
        }
        return out
    }

    /**
     * Balanced teams: shuffle, then deal like cards
     * (1st -> team 1, 2nd -> team 2, ...). Sizes differ by
     * at most one; empty teams are dropped when there are
     * fewer names than teams.
     */
    fun splitTeams(
        names: List<String>, teamCount: Int, rng: DecisionRng
    ): List<List<String>> {
        val clean = cleanNames(names)
        if (clean.isEmpty()) return emptyList()
        val teams = teamCount.coerceIn(MIN_TEAMS, MAX_TEAMS)
            .coerceAtMost(clean.size)
        val dealt = List(teams) { mutableListOf<String>() }
        shuffled(clean, rng).forEachIndexed { i, name ->
            dealt[i % teams].add(name)
        }
        return dealt
    }

    // ---- one-time blank-names migration (v4.2.79) -------
    // v77 shipped prefilled default names and they were
    // persisted into decide_names, so v78's blank default
    // never showed for existing installs (owner video:
    // Aarav etc. still there). Clear ONCE, then never
    // again: names the user adds after the migration are
    // theirs and stay. Returns the value to store, or
    // null when already migrated (leave storage alone).
    fun migratedDecideNames(
        stored: String, alreadyMigrated: Boolean
    ): String? = if (alreadyMigrated) null else ""

    // ---- best-of series (Yes/No, Coin) ------------------
    val BEST_OF_OPTIONS = listOf(1, 3, 5)

    fun normalizeBestOf(bestOf: Int): Int =
        BEST_OF_OPTIONS.minByOrNull {
            kotlin.math.abs(it - bestOf)
        } ?: 1

    /** Scoreboard for a best-of series. [aWon] null =
     *  undecided; Maybe/draw rounds score nobody. Once
     *  complete, further rounds change nothing until
     *  reset — the series winner cannot be overturned
     *  by tapping Again without resetting first. */
    data class Series(
        val bestOf: Int = 1,
        val aWins: Int = 0,
        val bWins: Int = 0
    ) {
        val winsNeeded: Int
            get() = (normalizeBestOf(bestOf) + 1) / 2
        val aWon: Boolean?
            get() = when {
                aWins >= winsNeeded -> true
                bWins >= winsNeeded -> false
                else -> null
            }
        val complete: Boolean get() = aWon != null
        val rounds: Int get() = aWins + bWins
    }

    fun recordSeries(series: Series, aWon: Boolean?): Series {
        if (aWon == null || series.complete) return series
        return if (aWon) series.copy(aWins = series.aWins + 1)
        else series.copy(bWins = series.bWins + 1)
    }

    fun resetSeries(bestOf: Int): Series =
        Series(normalizeBestOf(bestOf))

    // ---- wheel spin speed --------------------------------
    /** Duration + full turns per speed. The winner is
     *  drawn before the animation either way, so speed
     *  changes feel only, never the odds. */
    enum class SpinSpeed(
        val label: String, val durationMs: Int, val turns: Int
    ) {
        SLOW("Slow", 6200, 4),
        NORMAL("Normal", 4200, 5),
        FAST("Fast", 2400, 7)
    }

    // ---- dice sides ---------------------------------------
    val DICE_SIDES = listOf(6, 10, 20)

    fun normalizeDiceSides(sides: Int): Int =
        if (sides in DICE_SIDES) sides else 6

    fun diceTotal(faces: List<Int>): Int = faces.sum()

// ---- number, no repeat --------------------------------
    /** Uniform over the range EXCLUDING [previous] when
     *  it lies inside (one offset draw, shifted past the
     *  previous value — no rejection loop, no bias).
     *  Single-value range and out-of-range previous fall
     *  back to the plain draw. */
    fun randomNumberNoRepeat(
        min: Int, max: Int, previous: Int?, rng: DecisionRng
    ): Int {
        val lo = minOf(min, max).toLong()
        val hi = maxOf(min, max).toLong()
        val span = hi - lo + 1L
        if (span <= 1L) return lo.toInt()
        if (previous == null ||
            previous.toLong() !in lo..hi) {
            return randomNumber(min, max, rng)
        }
        if (span - 1L > Int.MAX_VALUE) {
            // Full-span corner: rejection is ~never twice.
            repeat(16) {
                val v = randomNumber(min, max, rng)
                if (v != previous) return v
            }
            return if (previous == Int.MAX_VALUE)
                previous - 1 else previous + 1
        }
        var v = lo + rng.nextInt((span - 1L).toInt())
        if (v >= previous.toLong()) v += 1L
        return v.toInt()
    }

    // ---- reshuffle (must actually change) -----------------
    /** Re-deal teams until the partition differs from
     *  [previous] (as sets — swapping team labels is not
     *  a reshuffle). Bounded attempts; if every deal
     *  lands on the same partition (tiny inputs), the
     *  last deal stands rather than looping forever. */
    fun reshuffleTeams(
        names: List<String>, teamCount: Int,
        previous: List<List<String>>, rng: DecisionRng,
        attempts: Int = 12
    ): List<List<String>> {
        var last = splitTeams(names, teamCount, rng)
        if (previous.isEmpty() || last.size < 2) return last
        val prevSets = previous.map { it.toSet() }.toSet()
        repeat((attempts - 1).coerceAtLeast(0)) {
            if (last.map { it.toSet() }.toSet() != prevSets) {
                return last
            }
            last = splitTeams(names, teamCount, rng)
        }
        return last
    }

    /** Shuffle order until it differs from [previous]. */
    fun reshuffledOrder(
        names: List<String>, previous: List<String>,
        rng: DecisionRng, attempts: Int = 12
    ): List<String> {
        var last = shuffled(names, rng)
        if (previous.isEmpty() || names.size < 2) return last
        repeat((attempts - 1).coerceAtLeast(0)) {
            if (last != previous) return last
            last = shuffled(names, rng)
        }
        return last
    }

    /** Content-sized HUD height per mode (dp). Audited
     *  against each mode's fixed rows: back row ~52 +
     *  panel padding 8 + mode pill 48 + tool rows +
     *  history line 20. v78 used one 580dp sheet for all
     *  modes — the 212dp wheel floated in ~298dp of stage
     *  (~43dp void above AND below, owner video), while
     *  Dice/Number/Coin were mostly empty. Each mode now
     *  hugs its content; the wheel stage weight-fills
     *  only the few dp of breathing room. Editing grows
     *  the sheet so the wheel never clips behind the
     *  names editor. Toolbox clamps to the screen. */
    fun hudHeightDp(
        mode: DecisionMode, editing: Boolean = false,
        teamsStage: Int = 0
    ): Int =
        // v4.2.80 declutter: result state is result +
        // Again + one More button; every secondary
        // control lives in the More sheet, so each mode
        // hugs its stage with no button rows under it.
        when (mode) {
            DecisionMode.WHEEL -> if (editing) 500 else 438
            DecisionMode.YES_NO -> 386
            DecisionMode.COIN -> 378
            DecisionMode.DICE -> 348
            DecisionMode.NUMBER -> 362
            DecisionMode.TEAMS -> when {
                editing -> 548
                teamsStage >= 2 -> 548
                teamsStage == 1 -> 472
                else -> 432
            }
        }

    /** Recent results, newest first, capped. */
    fun pushHistory(
        history: List<String>, entry: String, cap: Int = 20
    ): List<String> =
        (listOf(entry.trim()) + history)
            .filter { it.isNotEmpty() }
            .take(cap.coerceAtLeast(1))
}

// ---- palette: jewel segments (v4.2.78 rebuild) ----------
// Each hue is a radial triple deep -> vivid -> bright so
// segments read as cut jewels under a fixed gloss dome,
// never flat dull wedges.
private data class Jewel(
    val deep: Color, val vivid: Color, val bright: Color
)

private val SegmentJewels = listOf(
    Jewel(Color(0xFF123A8F), Color(0xFF2F6BFF),
        Color(0xFF8FB4FF)),
    Jewel(Color(0xFF8F1238), Color(0xFFFF2E63),
        Color(0xFFFF8FAB)),
    Jewel(Color(0xFF0B5C2E), Color(0xFF1DB954),
        Color(0xFF7DE8A3)),
    Jewel(Color(0xFF8A4B00), Color(0xFFFF9F0A),
        Color(0xFFFFD60A)),
    Jewel(Color(0xFF4A0E7A), Color(0xFF9D4EDD),
        Color(0xFFD0A2FF)),
    Jewel(Color(0xFF005C7A), Color(0xFF00B4D8),
        Color(0xFF90E0EF)),
    Jewel(Color(0xFF7A0E0E), Color(0xFFFF3B30),
        Color(0xFFFF9F8A)),
    Jewel(Color(0xFF00695C), Color(0xFF00C2A8),
        Color(0xFF7FF0DD))
)
private val SegmentColours = SegmentJewels.map { it.vivid }
private val Ink = Color.White
private val InkMuted = Color(0xFF9AA3B2)
private val GlassStroke = Color.White.copy(alpha = 0.16f)
private val Accent = Color(0xFF5A8BFF)
private val SpinEasing: Easing =
    CubicBezierEasing(0.10f, 0.72f, 0.06f, 1f)

private fun jewelFor(index: Int, count: Int): Jewel =
    SegmentJewels[DecisionHelperLogic.paletteIndex(
        index, count, SegmentJewels.size)]

/**
 * The whole tool, sized for the Toolbox HUD. v4.2.78:
 * no duplicate header, no inner card — the HUD back row
 * already titles it; the stage itself is the surface.
 * Names are BLANK by default (owner rule): the wheel
 * invites adding names and SPIN stays disabled under 2.
 */
@Composable
fun DecisionHelperPanel(
    modifier: Modifier = Modifier,
    initialNames: List<String> = emptyList(),
    rng: DecisionRng = SecureDecisionRng,
    onNamesChanged: (List<String>) -> Unit = {},
    /** Teams members: a SEPARATE store from wheel names
     *  (owner rule v4.2.80). Editing one never touches
     *  the other; both blank by default. */
    initialTeamMembers: List<String> = emptyList(),
    onTeamMembersChanged: (List<String>) -> Unit = {},
    /** Per-mode content height (dp); coordinator maps it
     *  to ToolboxHub.setHudHeight, clamped to screen. */
    onContentHeight: (Int) -> Unit = {},
    onHaptic: (DecisionHaptic) -> Unit = {},
    onSound: (DecisionSound) -> Unit = {},
    initialMode: DecisionMode = DecisionMode.WHEEL
) {
    var mode by remember { mutableStateOf(initialMode) }
    var namesText by remember {
        mutableStateOf(DecisionHelperLogic.namesToText(
            DecisionHelperLogic.cleanNames(initialNames)))
    }
    val names = remember(namesText) {
        DecisionHelperLogic.parseNames(namesText)
    }
    val history = remember { mutableStateListOf<String>() }
    var wheelEditing by remember { mutableStateOf(false) }
    var teamsEditing by remember { mutableStateOf(false) }
    var teamsStage by remember { mutableIntStateOf(0) }
    var teamText by remember {
        mutableStateOf(DecisionHelperLogic.namesToText(
            DecisionHelperLogic.cleanNames(
                initialTeamMembers)))
    }
    val teamMembers = remember(teamText) {
        DecisionHelperLogic.parseNames(teamText)
    }
    LaunchedEffect(
        mode, wheelEditing, teamsEditing, teamsStage) {
        onContentHeight(DecisionHelperLogic.hudHeightDp(
            mode,
            editing = wheelEditing || teamsEditing,
            teamsStage = teamsStage))
    }
    fun record(entry: String) {
        val next = DecisionHelperLogic.pushHistory(history, entry)
        history.clear(); history.addAll(next)
    }

    Column(modifier.fillMaxSize()) {
        ModePillRow(mode) { m ->
            if (mode != m) {
                mode = m
                onHaptic(DecisionHaptic.TAP)
                onSound(DecisionSound.TAP)
            }
        }
        Spacer(Modifier.height(8.dp))
        Box(Modifier.weight(1f).fillMaxWidth()) {
            AnimatedContent(
                targetState = mode, label = "decideMode",
                transitionSpec = {
                    (fadeIn(spring(stiffness = 300f)) +
                        slideInHorizontally(
                            spring(dampingRatio = 0.86f,
                                stiffness = 300f)) { it / 6 })
                        .togetherWith(
                            fadeOut(tween(120)) +
                                slideOutHorizontally(tween(160)) {
                                    -it / 8 })
                }
            ) { current ->
                when (current) {
                    DecisionMode.WHEEL -> WheelTool(
                        names, namesText, rng,
                        onNamesText = {
                            namesText = it
                            onNamesChanged(
                                DecisionHelperLogic
                                    .parseNames(it))
                        },
                        onRecord = ::record,
                        wheelHistory = history
                            .filter { it.startsWith("Wheel · ") }
                            .map { it.removePrefix("Wheel · ") },
                        onEditingChanged = { wheelEditing = it },
                        onClearWheelHistory = {
                            history.removeAll {
                                it.startsWith("Wheel · ") }
                        },
                        onHaptic = onHaptic, onSound = onSound)
                    DecisionMode.YES_NO -> YesNoTool(
                        rng, ::record, onHaptic, onSound,
                        history.filter {
                            it.startsWith("Yes/No · ") },
                        { history.removeAll {
                            it.startsWith("Yes/No · ") } })
                    DecisionMode.COIN -> CoinTool(
                        rng, ::record, onHaptic, onSound,
                        history.filter {
                            it.startsWith("Coin · ") },
                        { history.removeAll {
                            it.startsWith("Coin · ") } })
                    DecisionMode.DICE -> DiceTool(
                        rng, ::record, onHaptic, onSound,
                        history.filter {
                            it.startsWith("Dice ") },
                        { history.removeAll {
                            it.startsWith("Dice ") } })
                    DecisionMode.NUMBER -> NumberTool(
                        rng, ::record, onHaptic, onSound,
                        history.filter {
                            it.startsWith("Number · ") },
                        { history.removeAll {
                            it.startsWith("Number · ") } })
                    DecisionMode.TEAMS -> TeamsTool(
                        teamMembers, teamText, rng, ::record,
                        onMembersText = {
                            teamText = it
                            onTeamMembersChanged(
                                DecisionHelperLogic
                                    .parseNames(it))
                        },
                        onEditingChanged = {
                            teamsEditing = it },
                        onStageChanged = { teamsStage = it },
                        onHaptic = onHaptic,
                        onSound = onSound)
                }
            }
        }
    }
}

/** Mode pill with a sliding indicator (spring), not six
 *  separate dull chips. */
@Composable
private fun ModePillRow(
    mode: DecisionMode, onMode: (DecisionMode) -> Unit
) {
    val modes = DecisionMode.entries
    val index = modes.indexOf(mode).coerceAtLeast(0)
    val indicator by animateFloatAsState(
        index.toFloat(),
        spring(dampingRatio = 0.82f, stiffness = 380f),
        label = "modeIndicator")
    BoxWithConstraints(
        Modifier.fillMaxWidth().height(40.dp)
            .clip(CircleShape)
            .background(Color.White.copy(alpha = 0.07f))
            .border(1.dp, GlassStroke, CircleShape)
            .padding(4.dp)
    ) {
        val slot = maxWidth / modes.size
        Box(
            Modifier.offset(x = slot * indicator)
                .width(slot).fillMaxHeight()
                .clip(CircleShape)
                .background(
                    Brush.horizontalGradient(
                        listOf(
                            Color(0xFF2F6BFF),
                            Color(0xFF9D4EDD))))
        )
        Row(Modifier.fillMaxSize()) {
            modes.forEach { m ->
                Box(
                    Modifier.weight(1f).fillMaxHeight()
                        .clip(CircleShape)
                        .clickable { onMode(m) }
                        .semantics {
                            contentDescription =
                                "Mode ${m.label}" },
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        m.label,
                        color = if (m == mode) Color.White
                            else InkMuted,
                        style = islandButtonTextStyle(
                            9.5f, FontWeight.SemiBold),
                        maxLines = 1, softWrap = false,
                        overflow = androidx.compose.ui.text
                            .style.TextOverflow.Ellipsis,
                        modifier = Modifier.padding(
                            horizontal = 2.dp))
                }
            }
        }
    }
}

/** Distinct tile glyph: mini jewel wheel + pointer. */
@Composable
fun DecisionHelperTileGlyph(modifier: Modifier = Modifier) {
    Canvas(modifier.semantics {
        contentDescription = DecisionHelper.TILE_LABEL
    }) {
        val r = min(size.width, size.height) / 2f
        val c = Offset(size.width / 2f, size.height / 2f + r * 0.08f)
        val seg = 360f / SegmentJewels.size
        SegmentJewels.forEachIndexed { i, jewel ->
            drawArc(
                brush = Brush.radialGradient(
                    colors = listOf(
                        jewel.deep, jewel.vivid, jewel.bright),
                    center = c, radius = r * 0.88f),
                startAngle = -90f + i * seg,
                sweepAngle = seg - 3f, useCenter = true,
                topLeft = Offset(c.x - r * 0.88f, c.y - r * 0.88f),
                size = Size(r * 1.76f, r * 1.76f))
        }
        drawCircle(Color(0xFF141A21), r * 0.30f, c)
        drawCircle(Color.White, r * 0.30f, c,
            style = Stroke(r * 0.07f))
        val pointer = Path().apply {
            moveTo(c.x - r * 0.22f, c.y - r * 1.02f)
            lineTo(c.x + r * 0.22f, c.y - r * 1.02f)
            lineTo(c.x, c.y - r * 0.62f)
            close()
        }
        drawPath(pointer, Color.White)
    }
}

// ---- shared bits -------------------------------------------

/** Ambient stage glow behind a tool, tinted by its
 *  current/result colour. Draw-only. */
@Composable
private fun StageGlow(colour: Color, modifier: Modifier = Modifier) {
    val animated by animateColorAsState(
        colour, tween(450), label = "stageGlow")
    Canvas(modifier.fillMaxSize()) {
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(
                    animated.copy(alpha = 0.30f),
                    animated.copy(alpha = 0.10f),
                    Color.Transparent),
                center = center,
                radius = size.minDimension * 0.62f),
            radius = size.minDimension * 0.62f,
            center = center)
    }
}

@Composable
private fun PrimaryButton(
    label: String, enabled: Boolean = true, onClick: () -> Unit
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        if (pressed) 0.93f else 1f,
        spring(dampingRatio = 0.52f, stiffness = 520f),
        label = "btnScale")
    Box(
        Modifier
            .heightIn(min = 54.dp)
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .clip(CircleShape)
            .background(
                if (enabled) Brush.horizontalGradient(
                    listOf(
                        Color(0xFF2F6BFF), Color(0xFF7B4DFF),
                        Color(0xFF9D4EDD)))
                else SolidColor(Color.White.copy(alpha = 0.10f)))
            .border(
                1.dp,
                if (enabled) Color.White.copy(alpha = 0.38f)
                else GlassStroke,
                CircleShape)
            .clickable(interaction, indication = null,
                enabled = enabled) { onClick() },
        contentAlignment = Alignment.Center
    ) {
        // Glass specular: fixed top sheen over the gradient.
        Box(
            Modifier.matchParentSize().clip(CircleShape)
                .background(
                    Brush.verticalGradient(
                        listOf(
                            Color.White.copy(alpha = 0.30f),
                            Color.White.copy(alpha = 0.04f),
                            Color.Transparent))))
        Text(label,
            color = if (enabled) Color.White else InkMuted,
            style = islandButtonTextStyle(18f),
            maxLines = 1, softWrap = false,
            overflow = androidx.compose.ui.text.style
                .TextOverflow.Ellipsis,
            modifier = Modifier.padding(
                horizontal = 38.dp, vertical = 14.dp))
    }
}

@Composable
private fun SmallChip(
    label: String, selected: Boolean = false,
    onClick: () -> Unit
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        if (pressed) 0.92f else 1f,
        spring(dampingRatio = 0.52f, stiffness = 540f),
        label = "chipScale")
    Box(
        Modifier
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .clip(CircleShape)
            .background(
                if (selected) Brush.horizontalGradient(
                    listOf(
                        Color(0xFF2F6BFF), Color(0xFF9D4EDD)))
                else Brush.verticalGradient(
                    listOf(
                        Color.White.copy(alpha = 0.14f),
                        Color.White.copy(alpha = 0.06f))))
            .border(
                1.dp,
                if (selected) Color.White.copy(alpha = 0.38f)
                else GlassStroke,
                CircleShape)
            .clickable(interaction, indication = null) {
                onClick()
            }
            .padding(horizontal = 13.dp, vertical = 7.dp)
    ) {
        Text(label, color = if (selected) Color.White else Ink,
            style = islandButtonTextStyle(
                12.5f, FontWeight.SemiBold),
            maxLines = 1, softWrap = false,
            overflow = androidx.compose.ui.text.style
                .TextOverflow.Ellipsis)
    }
}

/** Best-of selector + reset — lives in the More sheet
 *  (v4.2.80). The score itself is integrated into the
 *  result banner, never repeated as a second pill. */
@Composable
private fun SeriesControls(
    series: DecisionHelperLogic.Series,
    onBestOf: (Int) -> Unit, onReset: () -> Unit
) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        DecisionHelperLogic.BEST_OF_OPTIONS.forEach { n ->
            SmallChip(
                if (n == 1) "Single" else "Best of $n",
                selected = series.bestOf == n) { onBestOf(n) }
        }
        if (series.rounds > 0) {
            SmallChip("Reset") { onReset() }
        }
    }
}


/** The ONE secondary affordance in result state
 *  (v4.2.80 declutter): a quiet circle, everything
 *  else lives in the sheet it opens. */
@Composable
private fun MoreButton(onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        if (pressed) 0.88f else 1f,
        spring(dampingRatio = 0.5f, stiffness = 560f),
        label = "moreScale")
    Box(
        Modifier.size(40.dp)
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .clip(CircleShape)
            .background(Brush.verticalGradient(listOf(
                Color.White.copy(alpha = 0.16f),
                Color.White.copy(alpha = 0.07f))))
            .border(1.dp, GlassStroke, CircleShape)
            .clickable(interaction, indication = null) {
                onClick() }
            .semantics { contentDescription = "More options" },
        contentAlignment = Alignment.Center
    ) {
        Text("•••", color = Ink,
            style = islandButtonTextStyle(15f),
            maxLines = 1, softWrap = false)
    }
}

/** In-HUD More sheet: slides over the stage, scrim tap
 *  or × closes. Secondary actions stay one tap away
 *  without cluttering the result state. */
@Composable
private fun MoreSheet(
    visible: Boolean, title: String,
    onClose: () -> Unit,
    content: @Composable () -> Unit
) {
    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(tween(160)),
        exit = fadeOut(tween(140))
    ) {
        Box(Modifier.fillMaxSize()) {
            Box(
                Modifier.fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.55f))
                    .clickable(
                        remember { MutableInteractionSource() },
                        indication = null) { onClose() }
                    .semantics {
                        contentDescription = "Close options" })
            Column(
                Modifier.align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(24.dp))
                    .background(Color(0xFF161C26))
                    .border(1.dp, GlassStroke,
                        RoundedCornerShape(24.dp))
                    .padding(horizontal = 16.dp, vertical = 12.dp)
            ) {
                Row(verticalAlignment =
                        Alignment.CenterVertically) {
                    Text(title, color = Ink,
                        fontFamily = IslandFont, fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.weight(1f))
                    Box(
                        Modifier.size(30.dp).clip(CircleShape)
                            .background(Color.White
                                .copy(alpha = 0.10f))
                            .clickable { onClose() }
                            .semantics {
                                contentDescription = "Close" },
                        contentAlignment = Alignment.Center
                    ) {
                        Text("×", color = Ink,
                            fontFamily = IslandFont,
                            fontSize = 17.sp,
                            fontWeight = FontWeight.Bold)
                    }
                }
                Spacer(Modifier.height(8.dp))
                Column(
                    Modifier.verticalScroll(
                        rememberScrollState()),
                    verticalArrangement =
                        Arrangement.spacedBy(8.dp)
                ) { content() }
            }
        }
    }
}

@Composable
private fun SheetLabel(text: String) {
    Text(text, color = InkMuted, fontFamily = IslandFont,
        fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold)
}

/** Recent results inside More — never stacked under the
 *  result any more. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RecentSection(
    history: List<String>, onClear: () -> Unit
) {
    if (history.isEmpty()) return
    SheetLabel("Recent")
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        history.take(8).forEach { entry ->
            Box(
                Modifier.clip(CircleShape)
                    .background(Color.White.copy(alpha = 0.08f))
                    .border(1.dp, GlassStroke, CircleShape)
                    .padding(horizontal = 10.dp, vertical = 5.dp)
            ) {
                Text(entry, color = Ink, fontFamily = IslandFont,
                    fontSize = 11.5.sp, maxLines = 1)
            }
        }
        SmallChip("Clear") { onClear() }
    }
}

/** Important message = popup with ×, never a toast
 *  (locked rule). */
@Composable
private fun DecidePopup(
    message: String?, onDismiss: () -> Unit
) {
    AnimatedVisibility(
        visible = message != null,
        enter = fadeIn(tween(160)),
        exit = fadeOut(tween(140))
    ) {
        Box(
            Modifier.fillMaxSize()
                .background(Color.Black.copy(alpha = 0.55f))
                .clickable(
                    remember { MutableInteractionSource() },
                    indication = null) { onDismiss() },
            contentAlignment = Alignment.Center
        ) {
            Column(
                Modifier.fillMaxWidth(0.86f)
                    .clip(RoundedCornerShape(22.dp))
                    .background(Color(0xFF1A212E))
                    .border(1.dp, GlassStroke,
                        RoundedCornerShape(22.dp))
                    .clickable(
                        remember { MutableInteractionSource() },
                        indication = null) {}
                    .padding(18.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Row(verticalAlignment =
                        Alignment.CenterVertically) {
                    Spacer(Modifier.weight(1f))
                    Box(
                        Modifier.size(30.dp).clip(CircleShape)
                            .background(Color.White
                                .copy(alpha = 0.10f))
                            .clickable { onDismiss() }
                            .semantics {
                                contentDescription = "Close" },
                        contentAlignment = Alignment.Center
                    ) {
                        Text("×", color = Ink,
                            fontFamily = IslandFont,
                            fontSize = 17.sp,
                            fontWeight = FontWeight.Bold)
                    }
                }
                Text(message ?: "", color = Ink,
                    fontFamily = IslandFont, fontSize = 15.sp,
                    lineHeight = 21.sp,
                    textAlign = TextAlign.Center)
                Spacer(Modifier.height(14.dp))
                SmallChip("Got it", selected = true) {
                    onDismiss() }
            }
        }
    }
}

@Composable
private fun Stepper(
    value: Int, min: Int, max: Int, onChange: (Int) -> Unit
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        StepButton("−") { onChange((value - 1).coerceAtLeast(min)) }
        Text("$value", color = Ink, fontFamily = IslandFont,
            fontSize = 17.sp, fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center,
            modifier = Modifier.width(36.dp))
        StepButton("+") { onChange((value + 1).coerceAtMost(max)) }
    }
}

@Composable
private fun StepButton(label: String, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        if (pressed) 0.88f else 1f,
        spring(dampingRatio = 0.5f, stiffness = 560f),
        label = "stepScale")
    Box(
        Modifier.size(38.dp)
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .clip(CircleShape)
            .background(
                Brush.verticalGradient(
                    listOf(
                        Color.White.copy(alpha = 0.16f),
                        Color.White.copy(alpha = 0.07f))))
            .border(1.dp, GlassStroke, CircleShape)
            .clickable(interaction, indication = null) {
                onClick()
            },
        contentAlignment = Alignment.Center
    ) {
        Text(label, color = Ink,
            style = islandButtonTextStyle(19f),
            maxLines = 1, softWrap = false)
    }
}

/** Result banner pill, springs in. Shared by modes. */
@Composable
private fun ResultBanner(
    text: String, colour: Color, modifier: Modifier = Modifier
) {
    val pop = remember(text) { Animatable(0.75f) }
    LaunchedEffect(text) {
        pop.snapTo(0.75f)
        pop.animateTo(
            1f, spring(dampingRatio = 0.48f, stiffness = 380f))
    }
    Box(
        modifier.graphicsLayer {
                scaleX = pop.value; scaleY = pop.value
            }
            .clip(CircleShape)
            .background(
                Brush.horizontalGradient(
                    listOf(
                        colour.copy(alpha = 0.32f),
                        colour.copy(alpha = 0.16f))))
            .border(
                1.dp, colour.copy(alpha = 0.65f), CircleShape)
            .padding(horizontal = 16.dp, vertical = 9.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text, color = Ink,
            style = islandButtonTextStyle(17f),
            maxLines = 1, softWrap = false,
            overflow = TextOverflow.Ellipsis)
    }
}

/** Observe (never consume) a tap on a HUD text field and
 *  flip the overlay window focusable in the Initial pass,
 *  BEFORE the field itself takes focus — the exact
 *  pattern HudNameField uses. v4.2.78 put a clickable on
 *  the container UNDER a fillMaxSize BasicTextField: the
 *  tap landed on the field in a FLAG_NOT_FOCUSABLE
 *  window, onFocusChanged flipped the flags only after
 *  focus was granted, the relayout dropped that focus,
 *  and HudTextFocusState read it as focus-lost and
 *  dismissed — keyboard never stayed up (owner video).
 *  Initial-pass request flips first; a re-tap while
 *  already focused (no onFocusChanged fires) also
 *  re-requests, so a failed first show always retries. */
internal fun Modifier.hudFieldTap(
    focus: HudTextFocusState, reason: String
): Modifier = pointerInput(focus) {
    awaitEachGesture {
        awaitFirstDown(
            requireUnconsumed = false,
            pass = PointerEventPass.Initial)
        focus.request(reason)
    }
}

/** Names editor — ONLY inside edit mode. TextFieldValue
 *  (cursor/selection survive recomposition; the String
 *  overload reset them), NO nested verticalScroll (the
 *  field scrolls internally; the extra scrollable stole
 *  tap slop), tap observer on field AND container ring. */
@Composable
private fun NamesEditor(
    text: String, count: Int, enabled: Boolean,
    focus: HudTextFocusState,
    onText: (String) -> Unit,
    onDone: () -> Unit
) {
    var fieldValue by remember {
        mutableStateOf(
            TextFieldValue(text, TextRange(text.length)))
    }
    // External change (shuffle/remove/restore) while the
    // editor is composed: adopt it, cursor to the end.
    // Typing round-trips the same text, so no reset.
    LaunchedEffect(text) {
        if (fieldValue.text != text) {
            fieldValue = TextFieldValue(
                text, TextRange(text.length))
        }
    }
    Column {
        Box(
            Modifier.fillMaxWidth().height(92.dp)
                .clip(RoundedCornerShape(18.dp))
                .background(Color.Black.copy(alpha = 0.35f))
                .border(
                    1.dp,
                    if (focus.focused) Accent else GlassStroke,
                    RoundedCornerShape(18.dp))
                .hudFieldTap(focus, "decide-names-ring")
                .padding(horizontal = 14.dp, vertical = 10.dp)
        ) {
            if (fieldValue.text.isEmpty()) {
                Text(
                    "One name per line",
                    color = InkMuted, fontFamily = IslandFont,
                    fontSize = 14.sp)
            }
            BasicTextField(
                value = fieldValue,
                onValueChange = {
                    fieldValue = it
                    onText(it.text)
                },
                enabled = enabled,
                keyboardOptions = KeyboardOptions(
                    capitalization =
                        KeyboardCapitalization.Words),
                textStyle = TextStyle(color = Ink,
                    fontFamily = IslandFont, fontSize = 15.sp,
                    lineHeight = 21.sp),
                cursorBrush = SolidColor(Accent),
                modifier = Modifier.fillMaxSize()
                    .hudFieldTap(focus, "decide-names-field")
                    .focusRequester(focus.focusRequester)
                    .onFocusChanged { focus.onFocusChanged(it) })
        }
        Spacer(Modifier.height(6.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                when {
                    count == 0 -> "Add at least 2 names"
                    count == 1 -> "1 name · add one more"
                    else -> "$count names"
                },
                color = InkMuted, fontFamily = IslandFont,
                fontSize = 12.sp,
                modifier = Modifier.weight(1f))
            SmallChip("Done", selected = true) {
                focus.dismiss("decide-names-done")
                onDone()
            }
        }
    }
}

// ---- wheel --------------------------------------------------

@Composable
private fun WheelTool(
    names: List<String>,
    namesText: String,
    rng: DecisionRng,
    onNamesText: (String) -> Unit,
    onRecord: (String) -> Unit,
    wheelHistory: List<String> = emptyList(),
    onEditingChanged: (Boolean) -> Unit = {},
    onClearWheelHistory: () -> Unit = {},
    onHaptic: (DecisionHaptic) -> Unit,
    onSound: (DecisionSound) -> Unit
) {
    val scope = rememberCoroutineScope()
    val rotation = remember { Animatable(0f) }
    var spinning by remember { mutableStateOf(false) }
    var winner by remember { mutableStateOf<String?>(null) }
    var winnerIndex by remember { mutableIntStateOf(-1) }
    var removeWinner by remember { mutableStateOf(false) }
    var removed by remember { mutableStateOf<List<String>>(emptyList()) }
    var editing by remember { mutableStateOf(false) }
    var showMore by remember { mutableStateOf(false) }
    var spinSpeed by remember {
        mutableStateOf(DecisionHelperLogic.SpinSpeed.NORMAL)
    }
    var currentIndex by remember { mutableIntStateOf(0) }
    val nameFocus = rememberHudTextFocus("toolbox")
    // Open the editor AND flip the overlay window
    // focusable synchronously inside the tap gesture
    // (before the editor even composes): the retry loop
    // in request() then lands focus + IME once the field
    // attaches. Requesting only from a delayed
    // LaunchedEffect raced the non-focusable window and
    // the keyboard silently never stayed up.
    fun openEditor() {
        editing = true
        nameFocus.request("decide-edit-tap")
    }
    LaunchedEffect(editing) { onEditingChanged(editing) }
    // Backup retry if the first show still missed.
    LaunchedEffect(editing) {
        if (editing) {
            delay(220L)
            if (editing && !nameFocus.focused) {
                nameFocus.request("decide-edit-retry")
            }
        }
    }
    // Jewel flapper: snaps -18deg on each peg tick, then
    // springs back. One Animatable, no per-frame alloc.
    val flapper = remember { Animatable(0f) }
    val labelPaint = remember {
        Paint().apply {
            isAntiAlias = true
            typeface = android.graphics.Typeface.create(
                android.graphics.Typeface.DEFAULT,
                android.graphics.Typeface.BOLD)
            textAlign = Paint.Align.CENTER
        }
    }

    // Tick + current segment as slices pass the pointer.
    LaunchedEffect(names.size) {
        var last = rotation.value
        snapshotFlow { rotation.value }.collect { value ->
            if (names.isNotEmpty()) {
                val idx = DecisionHelperLogic
                    .winnerIndexAtRotation(value, names.size)
                if (idx != currentIndex) currentIndex = idx
            }
            val ticks = DecisionHelperLogic.ticksBetween(
                last, value, names.size)
            if (ticks > 0 && spinning) {
                scope.launch {
                    flapper.snapTo(-18f)
                    flapper.animateTo(
                        0f,
                        spring(
                            dampingRatio = 0.32f,
                            stiffness = 650f))
                }
                onHaptic(DecisionHaptic.TICK)
                onSound(DecisionSound.TICK)
            }
            last = value
        }
    }

    fun spin() {
        if (spinning || names.size < 2) return
        // Winner first (secure draw); animation lands on
        // it. Drag/flick only changes the start angle.
        val picked = DecisionHelperLogic.pickIndex(names.size, rng)
        val jitter = (rng.nextFloat() * 2f - 1f) * 0.35f
        val target = DecisionHelperLogic.targetRotation(
            rotation.value, picked, names.size,
            turns = spinSpeed.turns, jitter = jitter)
        spinning = true; winner = null; winnerIndex = -1
        onHaptic(DecisionHaptic.TAP); onSound(DecisionSound.SPIN)
        scope.launch {
            rotation.animateTo(target, tween(
                spinSpeed.durationMs, easing = SpinEasing))
            spinning = false
            winnerIndex = picked
            winner = names.getOrNull(picked)
            onHaptic(DecisionHaptic.WIN)
            onSound(DecisionSound.WIN)
            winner?.let { onRecord("Wheel · $it") }
            if (removeWinner && winner != null) {
                removed = removed + winner!!
                onNamesText(DecisionHelperLogic.namesToText(
                    DecisionHelperLogic.removeWinner(names, picked)))
                winnerIndex = -1
            }
        }
    }

    val glowColour = when {
        winner != null && winnerIndex >= 0 ->
            jewelFor(winnerIndex, names.size).vivid
        names.isNotEmpty() ->
            jewelFor(
                currentIndex.coerceIn(0, names.lastIndex),
                names.size).vivid
        else -> Accent
    }

    Box(Modifier.fillMaxSize()) {
    Column(
        Modifier.fillMaxSize(),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        // ---- stage: glow + wheel + flapper + hub ----
        BoxWithConstraints(
            Modifier.weight(1f).fillMaxWidth(),
            contentAlignment = Alignment.Center
        ) {
            // Wheel fills the stage (216dp at rest, shrinks
            // only when the editor/keyboard squeezes it) —
            // no dead band above/below, never clipped.
            val wheelDp = minOf(260.dp, maxHeight, maxWidth)
            val wheelScale = wheelDp / 216.dp
            StageGlow(glowColour)
            Box(
                contentAlignment = Alignment.TopCenter,
                modifier = Modifier.size(wheelDp)
            ) {
                Canvas(
                    Modifier.size(wheelDp)
                        .semantics {
                            contentDescription = "Picker wheel"
                        }
                        // Drag to turn, flick to spin. The
                        // winner is still drawn first in
                        // spin(), so fairness is untouched.
                        .pointerInput(names.size, spinning) {
                            if (spinning || names.size < 2) {
                                return@pointerInput
                            }
                            var lastAngle = 0f
                            var lastTime = 0L
                            var velocity = 0f
                            detectDragGestures(
                                onDragStart = { offset ->
                                    val c = Offset(
                                        size.width / 2f,
                                        size.height / 2f)
                                    lastAngle = atan2(
                                        offset.y - c.y,
                                        offset.x - c.x)
                                    lastTime =
                                        System.currentTimeMillis()
                                    velocity = 0f
                                    winner = null
                                    winnerIndex = -1
                                },
                                onDragEnd = {
                                    if (kotlin.math.abs(velocity) >
                                        140f) {
                                        spin()
                                    }
                                },
                                onDrag = { change, _ ->
                                    change.consume()
                                    val c = Offset(
                                        size.width / 2f,
                                        size.height / 2f)
                                    val angle = atan2(
                                        change.position.y - c.y,
                                        change.position.x - c.x)
                                    var delta = Math.toDegrees(
                                        (angle - lastAngle)
                                            .toDouble()).toFloat()
                                    if (delta > 180f) delta -= 360f
                                    if (delta < -180f) delta += 360f
                                    lastAngle = angle
                                    val now =
                                        System.currentTimeMillis()
                                    val dt = (now - lastTime)
                                        .coerceAtLeast(1L)
                                    velocity = delta * 1000f / dt
                                    lastTime = now
                                    scope.launch {
                                        rotation.snapTo(
                                            rotation.value + delta)
                                    }
                                }
                            )
                        }
                ) {
                    val r = min(size.width, size.height) / 2f
                    val c = Offset(size.width / 2f, size.height / 2f)
                    // Soft shadow under the wheel.
                    drawCircle(
                        Color.Black.copy(alpha = 0.45f),
                        r * 0.99f,
                        Offset(c.x, c.y + r * 0.035f))
                    if (names.isEmpty()) {
                        // Blank default: dashed invite ring.
                        drawCircle(
                            Color.White.copy(alpha = 0.10f),
                            r * 0.94f, c)
                        drawCircle(
                            color = Color.White
                                .copy(alpha = 0.35f),
                            radius = r * 0.94f, center = c,
                            style = Stroke(
                                width = 2f,
                                pathEffect = PathEffect
                                    .dashPathEffect(
                                        floatArrayOf(10f, 8f))))
                    }
                    val seg = DecisionHelperLogic
                        .segmentDegrees(names.size)
                    val winnerShown = winner != null &&
                        winnerIndex >= 0 && !spinning
                    rotate(rotation.value, c) {
                        names.forEachIndexed { i, name ->
                            val jewel = jewelFor(i, names.size)
                            drawArc(
                                brush = Brush.radialGradient(
                                    colors = listOf(
                                        jewel.deep,
                                        jewel.vivid,
                                        jewel.bright),
                                    center = c,
                                    radius = r * 0.97f),
                                startAngle = -90f + i * seg + 0.7f,
                                sweepAngle = (seg - 1.4f)
                                    .coerceAtLeast(1f),
                                useCenter = true,
                                topLeft = Offset(
                                    c.x - r * 0.97f,
                                    c.y - r * 0.97f),
                                size = Size(
                                    r * 1.94f, r * 1.94f))
                            // Winner moment: others dim.
                            if (winnerShown && i != winnerIndex) {
                                drawArc(
                                    Color.Black
                                        .copy(alpha = 0.48f),
                                    startAngle =
                                        -90f + i * seg + 0.7f,
                                    sweepAngle = (seg - 1.4f)
                                        .coerceAtLeast(1f),
                                    useCenter = true,
                                    topLeft = Offset(
                                        c.x - r * 0.97f,
                                        c.y - r * 0.97f),
                                    size = Size(
                                        r * 1.94f, r * 1.94f))
                            }
                            if (names.size <= 24) {
                                val mid = Math.toRadians(
                                    (-90f + (i + 0.5f) * seg)
                                        .toDouble())
                                val labelR = r * 0.66f
                                val x = c.x +
                                    (labelR * cos(mid)).toFloat()
                                val y = c.y +
                                    (labelR * sin(mid)).toFloat()
                                labelPaint.color =
                                    Color.White.toArgb()
                                labelPaint.textSize = when {
                                    names.size <= 8 -> r * 0.115f
                                    names.size <= 14 -> r * 0.09f
                                    else -> r * 0.07f
                                }
                                labelPaint.setShadowLayer(
                                    4f, 0f, 1f,
                                    Color.Black
                                        .copy(alpha = 0.45f)
                                        .toArgb())
                                val shown = if (name.length > 12)
                                    name.take(11) + "…" else name
                                drawContext.canvas.nativeCanvas
                                    .apply {
                                        save()
                                        rotate(
                                            (i + 0.5f) * seg +
                                                if ((i + 0.5f) * seg >
                                                    180f) 90f
                                                else -90f,
                                            x, y)
                                        drawText(
                                            shown, x,
                                            y + labelPaint
                                                .textSize * 0.35f,
                                            labelPaint)
                                        restore()
                                    }
                            }
                        }
                        // Peg dots at segment boundaries —
                        // the flapper clicks over these.
                        if (names.size >= 2) {
                            names.indices.forEach { i ->
                                val a = Math.toRadians(
                                    (-90f + i * seg).toDouble())
                                val px = c.x +
                                    (r * 0.935f * cos(a)).toFloat()
                                val py = c.y +
                                    (r * 0.935f * sin(a)).toFloat()
                                drawCircle(
                                    Color(0xFF2A2F3A),
                                    r * 0.028f,
                                    Offset(px, py + 1f))
                                drawCircle(
                                    Color(0xFFE8ECF4),
                                    r * 0.028f,
                                    Offset(px, py))
                            }
                        }
                    }
                    // Winner glow arc (fixed frame: winner
                    // rests under the pointer at top).
                    if (winnerShown) {
                        val jewel = jewelFor(
                            winnerIndex, names.size)
                        drawArc(
                            color = jewel.bright
                                .copy(alpha = 0.9f),
                            startAngle = -90f - seg / 2f,
                            sweepAngle = seg,
                            useCenter = false,
                            topLeft = Offset(
                                c.x - r * 0.985f,
                                c.y - r * 0.985f),
                            size = Size(r * 1.97f, r * 1.97f),
                            style = Stroke(
                                width = r * 0.035f,
                                cap = StrokeCap.Round))
                    }
                    // Metallic rim ring (fixed, sweep sheen).
                    drawCircle(
                        brush = Brush.sweepGradient(
                            colors = listOf(
                                Color(0xFF8E97A8),
                                Color(0xFFF2F5FA),
                                Color(0xFF6B7484),
                                Color(0xFFD7DEE9),
                                Color(0xFF8E97A8)),
                            center = c),
                        radius = r * 0.985f, center = c,
                        style = Stroke(width = r * 0.028f))
                    // Fixed gloss dome: specular top-left +
                    // shade bottom. Never rotates.
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(
                                Color.White.copy(alpha = 0.30f),
                                Color.White.copy(alpha = 0.06f),
                                Color.Transparent),
                            center = Offset(
                                c.x - r * 0.38f,
                                c.y - r * 0.48f),
                            radius = r * 1.05f),
                        radius = r * 0.97f, center = c)
                    drawArc(
                        brush = Brush.verticalGradient(
                            colors = listOf(
                                Color.Transparent,
                                Color.Black.copy(alpha = 0.22f)),
                            startY = c.y,
                            endY = c.y + r),
                        startAngle = 15f, sweepAngle = 150f,
                        useCenter = true,
                        topLeft = Offset(
                            c.x - r * 0.97f, c.y - r * 0.97f),
                        size = Size(r * 1.94f, r * 1.94f))
                }
                // Jewel pointer flapper; centre dot wears
                // the segment colour under it.
                Canvas(
                    Modifier.size(38.dp * wheelScale)
                        .graphicsLayer {
                            rotationZ = flapper.value
                            transformOrigin =
                                TransformOrigin(0.5f, 0.12f)
                        }
                ) {
                    val w = size.width; val h = size.height
                    val path = Path().apply {
                        moveTo(w * 0.10f, h * 0.06f)
                        quadraticTo(
                            w * 0.5f, -h * 0.06f,
                            w * 0.90f, h * 0.06f)
                        quadraticTo(
                            w * 0.78f, h * 0.55f,
                            w * 0.5f, h * 0.98f)
                        quadraticTo(
                            w * 0.22f, h * 0.55f,
                            w * 0.10f, h * 0.06f)
                        close()
                    }
                    drawPath(
                        path,
                        brush = Brush.verticalGradient(
                            listOf(
                                Color.White,
                                Color(0xFFC9D2E0),
                                Color(0xFF8E97A8))))
                    drawPath(
                        path,
                        Color.Black.copy(alpha = 0.22f),
                        style = Stroke(1.5f))
                    drawCircle(
                        glowColour, w * 0.13f,
                        Offset(w * 0.5f, h * 0.30f))
                    drawCircle(
                        Color.White.copy(alpha = 0.85f),
                        w * 0.045f,
                        Offset(w * 0.44f, h * 0.24f))
                }
                // Winner confetti (draw-only).
                if (winner != null && !spinning) {
                    WheelConfetti(winner!!, glowColour, wheelDp)
                }
                // Hub = glass SPIN dome.
                val hubInteraction =
                    remember { MutableInteractionSource() }
                val hubPressed by hubInteraction
                    .collectIsPressedAsState()
                val hubScale by animateFloatAsState(
                    if (hubPressed) 0.92f else 1f,
                    spring(
                        dampingRatio = 0.55f, stiffness = 520f),
                    label = "hubScale")
                Box(
                    Modifier.align(Alignment.Center)
                        .size(78.dp * wheelScale)
                        .graphicsLayer {
                            scaleX = hubScale; scaleY = hubScale
                        }
                        .clip(CircleShape)
                        .background(
                            Brush.verticalGradient(
                                listOf(
                                    Color(0xFF39445A),
                                    Color(0xFF141A26),
                                    Color(0xFF0A0E16))))
                        .border(
                            1.5.dp,
                            Color.White.copy(alpha = 0.35f),
                            CircleShape)
                        .clickable(
                            hubInteraction, indication = null,
                            enabled = !spinning &&
                                names.size >= 2
                        ) { spin() }
                        .semantics {
                            contentDescription = "Spin"
                        },
                    contentAlignment = Alignment.Center
                ) {
                    // Dome specular.
                    Canvas(Modifier.fillMaxSize()) {
                        drawCircle(
                            brush = Brush.radialGradient(
                                colors = listOf(
                                    Color.White
                                        .copy(alpha = 0.35f),
                                    Color.Transparent),
                                center = Offset(
                                    size.width * 0.36f,
                                    size.height * 0.28f),
                                radius = size.minDimension * 0.55f),
                            radius = size.minDimension / 2f,
                            center = center)
                    }
                    Text(
                        if (spinning) "···" else "SPIN",
                        color = if (names.size >= 2) Ink
                            else InkMuted,
                        fontFamily = IslandFont,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        style = TextStyle(letterSpacing = 1.2.sp))
                }
            }
        }

        // ---- result / hint: ONE result + Again + More ----
        // v4.2.80: no button rows, name chips or Recent
        // stacked under the winner (owner screenshot
        // clutter). Everything secondary is in More.
        Box(
            Modifier.fillMaxWidth().height(52.dp),
            contentAlignment = Alignment.Center
        ) {
            when {
                winner != null -> Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement =
                        Arrangement.spacedBy(8.dp)
                ) {
                    ResultBanner(winner!!, glowColour)
                    SmallChip("Again") { spin() }
                    MoreButton {
                        showMore = true
                        onHaptic(DecisionHaptic.TAP) }
                }
                spinning -> Text(
                    "Spinning…", color = InkMuted,
                    fontFamily = IslandFont, fontSize = 13.sp)
                names.size < 2 -> Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement =
                        Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        "Add names to spin", color = InkMuted,
                        fontFamily = IslandFont, fontSize = 13.5.sp)
                    SmallChip("Add names", selected = true) {
                        openEditor()
                        onHaptic(DecisionHaptic.TAP)
                    }
                    MoreButton {
                        showMore = true
                        onHaptic(DecisionHaptic.TAP) }
                }
                else -> Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement =
                        Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        "Tap SPIN or flick the wheel",
                        color = InkMuted, fontFamily = IslandFont,
                        fontSize = 13.sp)
                    MoreButton {
                        showMore = true
                        onHaptic(DecisionHaptic.TAP) }
                }
            }
        }
        if (editing) {
            NamesEditor(
                namesText, names.size, !spinning, nameFocus,
                onNamesText
            ) { editing = false }
        }
    }
    MoreSheet(showMore, "Wheel options",
        onClose = { showMore = false }) {
        SheetLabel("Names")
        Row(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            SmallChip("Edit names", selected = true) {
                showMore = false
                openEditor()
                onHaptic(DecisionHaptic.TAP)
            }
            if (names.size > 1) {
                SmallChip("Shuffle") {
                    if (!spinning) {
                        onNamesText(
                            DecisionHelperLogic.namesToText(
                                DecisionHelperLogic
                                    .shuffled(names, rng)))
                        winner = null; winnerIndex = -1
                        onHaptic(DecisionHaptic.TAP)
                        onSound(DecisionSound.POP)
                    }
                }
            }
            if (removed.isNotEmpty()) {
                SmallChip("Restore ${removed.size}") {
                    onNamesText(DecisionHelperLogic.namesToText(
                        (names + removed).take(
                            DecisionHelperLogic.MAX_NAMES)))
                    removed = emptyList()
                    onHaptic(DecisionHaptic.TAP)
                }
            }
        }
        if (names.isNotEmpty()) {
            WheelNameChips(names) {
                showMore = false
                openEditor()
                onHaptic(DecisionHaptic.TAP)
            }
        }
        SheetLabel("Draw")
        Row(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            SmallChip("Remove winner", removeWinner) {
                removeWinner = !removeWinner
                onHaptic(DecisionHaptic.TAP)
            }
            if (!removeWinner && winner != null &&
                winnerIndex >= 0) {
                SmallChip("Remove ${winner!!}") {
                    removed = removed + winner!!
                    onNamesText(DecisionHelperLogic.namesToText(
                        DecisionHelperLogic.removeWinner(
                            names, winnerIndex)))
                    winner = null; winnerIndex = -1
                    showMore = false
                    onHaptic(DecisionHaptic.TAP)
                    onSound(DecisionSound.POP)
                }
            }
        }
        SheetLabel("Spin speed")
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            DecisionHelperLogic.SpinSpeed.entries.forEach {
                    speed ->
                SmallChip(speed.label,
                    selected = spinSpeed == speed) {
                    spinSpeed = speed
                    onHaptic(DecisionHaptic.TAP)
                }
            }
        }
        RecentSection(wheelHistory) {
            onClearWheelHistory()
            onHaptic(DecisionHaptic.TAP)
        }
    }
    }
}

/** Name chips with segment colours — inside More now,
 *  tap opens the editor. Wraps, never clips off-edge. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun WheelNameChips(
    names: List<String>, onTap: () -> Unit
) {
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        names.forEachIndexed { i, name ->
            Row(
                Modifier.clip(CircleShape)
                    .background(Brush.verticalGradient(listOf(
                        Color.White.copy(alpha = 0.13f),
                        Color.White.copy(alpha = 0.06f))))
                    .border(1.dp, GlassStroke, CircleShape)
                    .clickable { onTap() }
                    .semantics {
                        contentDescription =
                            "Edit names, $name" }
                    .padding(horizontal = 11.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(Modifier.size(9.dp).clip(CircleShape)
                    .background(jewelFor(i, names.size).vivid))
                Spacer(Modifier.width(6.dp))
                Text(name, color = Ink, fontFamily = IslandFont,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

/** Winner confetti over the wheel. Draw-only, one pass. */
@Composable
private fun WheelConfetti(
    seedKey: String, colour: Color,
    sizeDp: androidx.compose.ui.unit.Dp = 216.dp
) {
    val progress = remember(seedKey) { Animatable(0f) }
    LaunchedEffect(seedKey) {
        progress.snapTo(0f)
        progress.animateTo(1f, tween(1100))
    }
    Canvas(Modifier.size(sizeDp)) {
        val t = progress.value
        if (t >= 1f) return@Canvas
        val fade = (1f - t).coerceIn(0f, 1f)
        val colours = listOf(
            colour, Color(0xFFFFD60A), Color.White,
            Color(0xFF7DE85A))
        val rnd = kotlin.random.Random(seedKey.hashCode())
        repeat(52) { i ->
            val angle = rnd.nextFloat() * 2f * Math.PI.toFloat()
            val speed = 0.25f + rnd.nextFloat() * 0.8f
            val dist = speed * t * size.minDimension * 0.55f
            val x = center.x + cos(angle) * dist
            val y = center.y + sin(angle) * dist +
                t * t * size.height * 0.20f
            drawCircle(
                colours[i % colours.size].copy(alpha = fade),
                radius = (2f + rnd.nextFloat() * 3f) * density,
                center = Offset(x, y))
        }
    }
}

// ---- yes / no ------------------------------------------------

@Composable
private fun YesNoTool(
    rng: DecisionRng, onRecord: (String) -> Unit,
    onHaptic: (DecisionHaptic) -> Unit,
    onSound: (DecisionSound) -> Unit,
    history: List<String> = emptyList(),
    onClearHistory: () -> Unit = {}
) {
    var answer by remember {
        mutableStateOf<DecisionHelperLogic.YesNo?>(null) }
    var maybe by remember { mutableStateOf(false) }
    var showMore by remember { mutableStateOf(false) }
    var series by remember {
        mutableStateOf(DecisionHelperLogic.Series()) }
    // Reveal, not instant spoiler: the orb flips and
    // cycles YES/NO for ~700ms before landing.
    var revealing by remember { mutableStateOf(false) }
    var cycleText by remember { mutableStateOf("?") }
    val flip = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    val colour = when {
        revealing -> Accent
        answer == DecisionHelperLogic.YesNo.YES ->
            Color(0xFF30D158)
        answer == DecisionHelperLogic.YesNo.NO ->
            Color(0xFFFF453A)
        answer == DecisionHelperLogic.YesNo.MAYBE ->
            Color(0xFFFFB340)
        else -> Accent
    }
    fun ask() {
        if (revealing) return
        // Series decided: Again starts a fresh series.
        if (series.complete) {
            series = DecisionHelperLogic
                .resetSeries(series.bestOf)
        }
        val result = DecisionHelperLogic.yesNo(rng, maybe)
        revealing = true
        answer = null
        onHaptic(DecisionHaptic.FLIP)
        onSound(DecisionSound.POP)
        scope.launch {
            launch {
                flip.snapTo(0f)
                flip.animateTo(360f, spring(
                    dampingRatio = 0.72f, stiffness = 160f))
            }
            val faces = listOf("YES", "NO", "YES", "NO", "?")
            for (face in faces) {
                cycleText = face
                delay(130L)
            }
            answer = result
            revealing = false
            // Maybe scores nobody; best-of needs a winner.
            series = DecisionHelperLogic.recordSeries(
                series,
                when (result) {
                    DecisionHelperLogic.YesNo.YES -> true
                    DecisionHelperLogic.YesNo.NO -> false
                    DecisionHelperLogic.YesNo.MAYBE -> null
                })
            onHaptic(DecisionHaptic.WIN)
            onSound(DecisionSound.WIN)
            onRecord(
                "Yes/No · ${result.name.lowercase()
                    .replaceFirstChar { it.uppercase() }}")
        }
    }
    Box(
        Modifier.fillMaxSize(),
        contentAlignment = Alignment.Center
    ) {
        StageGlow(colour)
        Column(
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Box(
                Modifier.size(188.dp)
                    .graphicsLayer {
                        rotationY = flip.value
                        cameraDistance = 14f * density
                    }
                    .clip(CircleShape)
                    .background(Brush.radialGradient(listOf(
                        colour.copy(alpha = 0.95f),
                        colour.copy(alpha = 0.50f))))
                    .border(1.5.dp,
                        Color.White.copy(alpha = 0.35f),
                        CircleShape)
                    .clickable(enabled = !revealing) { ask() }
                    .semantics {
                        contentDescription = "Decide yes or no"
                    },
                contentAlignment = Alignment.Center
            ) {
                Canvas(Modifier.fillMaxSize()) {
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(
                                Color.White.copy(alpha = 0.38f),
                                Color.Transparent),
                            center = Offset(
                                size.width * 0.34f,
                                size.height * 0.26f),
                            radius = size.minDimension * 0.6f),
                        radius = size.minDimension / 2f,
                        center = center)
                }
                Text(
                    when {
                        revealing -> cycleText
                        answer ==
                            DecisionHelperLogic.YesNo.YES -> "YES"
                        answer ==
                            DecisionHelperLogic.YesNo.NO -> "NO"
                        answer ==
                            DecisionHelperLogic.YesNo.MAYBE ->
                            "MAYBE"
                        else -> "?"
                    },
                    color = Color.White, fontFamily = IslandFont,
                    fontSize = if (answer ==
                        DecisionHelperLogic.YesNo.MAYBE &&
                        !revealing) 34.sp else 46.sp,
                    fontWeight = FontWeight.Bold)
            }
            Spacer(Modifier.height(14.dp))
            Box(
                Modifier.height(52.dp),
                contentAlignment = Alignment.Center
            ) {
                if (answer != null && !revealing) {
                    Row(
                        verticalAlignment =
                            Alignment.CenterVertically,
                        horizontalArrangement =
                            Arrangement.spacedBy(8.dp)
                    ) {
                        // ONE integrated result+score line
                        // (was banner + score pill + footer).
                        ResultBanner(
                            when {
                                series.aWon == true ->
                                    "YES wins ${series.aWins}–" +
                                        "${series.bWins}"
                                series.aWon == false ->
                                    "NO wins ${series.bWins}–" +
                                        "${series.aWins}"
                                series.bestOf > 1 ||
                                    series.rounds > 1 ->
                                    "${if (answer ==
                                        DecisionHelperLogic
                                            .YesNo.YES) "YES"
                                        else if (answer ==
                                            DecisionHelperLogic
                                                .YesNo.NO) "NO"
                                        else "MAYBE"} · " +
                                        "${series.aWins}–" +
                                        "${series.bWins}"
                                answer ==
                                    DecisionHelperLogic
                                        .YesNo.YES -> "Go for it"
                                answer ==
                                    DecisionHelperLogic
                                        .YesNo.NO ->
                                    "Not this time"
                                else -> "Maybe — your call"
                            }, colour)
                        SmallChip("Again") { ask() }
                        MoreButton {
                            showMore = true
                            onHaptic(DecisionHaptic.TAP) }
                    }
                } else {
                    Row(
                        verticalAlignment =
                            Alignment.CenterVertically,
                        horizontalArrangement =
                            Arrangement.spacedBy(10.dp)
                    ) {
                        Text(
                            "Ask in your head. Tap. Go with it.",
                            color = InkMuted,
                            fontFamily = IslandFont,
                            fontSize = 13.sp)
                        MoreButton {
                            showMore = true
                            onHaptic(DecisionHaptic.TAP) }
                    }
                }
            }
        }
        MoreSheet(showMore, "Yes / No options",
            onClose = { showMore = false }) {
            SheetLabel("Series")
            SeriesControls(series,
                onBestOf = { n ->
                    series = DecisionHelperLogic.resetSeries(n)
                    answer = null
                    onHaptic(DecisionHaptic.TAP)
                },
                onReset = {
                    series = DecisionHelperLogic
                        .resetSeries(series.bestOf)
                    answer = null
                    onHaptic(DecisionHaptic.TAP)
                })
            if (series.bestOf > 1) {
                Text("First to ${series.winsNeeded} · " +
                    "YES ${series.aWins} — ${series.bWins} NO",
                    color = InkMuted, fontFamily = IslandFont,
                    fontSize = 12.sp)
            }
            SheetLabel("Answer")
            Row {
                SmallChip("Include Maybe", maybe) {
                    maybe = !maybe
                    onHaptic(DecisionHaptic.TAP)
                }
            }
            RecentSection(
                history.map {
                    it.removePrefix("Yes/No · ") }) {
                onClearHistory()
                onHaptic(DecisionHaptic.TAP)
            }
        }
    }
}

// ---- coin -----------------------------------------------------

@Composable
private fun CoinTool(
    rng: DecisionRng, onRecord: (String) -> Unit,
    onHaptic: (DecisionHaptic) -> Unit,
    onSound: (DecisionSound) -> Unit,
    history: List<String> = emptyList(),
    onClearHistory: () -> Unit = {}
) {
    var side by remember {
        mutableStateOf<DecisionHelperLogic.CoinSide?>(null) }
    var series by remember {
        mutableStateOf(DecisionHelperLogic.Series()) }
    var busy by remember { mutableStateOf(false) }
    var showMore by remember { mutableStateOf(false) }
    val flip = remember { Animatable(0f) }
    val lift = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    var spinStartHeads by remember { mutableStateOf(true) }
    val halfTurnsDone =
        kotlin.math.floor((flip.value + 90f) / 180f).toInt()
    val showingHeads =
        if (halfTurnsDone % 2 == 0) spinStartHeads
        else !spinStartHeads
    fun flipCoin() {
        if (busy) return
        if (series.complete) {
            series = DecisionHelperLogic
                .resetSeries(series.bestOf)
        }
        val result = DecisionHelperLogic.coin(rng)
        spinStartHeads = showingHeads
        busy = true
        side = null
        onHaptic(DecisionHaptic.FLIP)
        onSound(DecisionSound.COIN)
        scope.launch {
            flip.snapTo(0f)
            launch {
                lift.animateTo(1f, tween(320,
                    easing = CubicBezierEasing(
                        0.2f, 0.7f, 0.3f, 1f)))
                lift.animateTo(0f, spring(
                    dampingRatio = 0.5f, stiffness = 320f))
            }
            val halfTurns = if (
                (result ==
                    DecisionHelperLogic.CoinSide.HEADS) ==
                    spinStartHeads) 8 else 9
            flip.animateTo(halfTurns * 180f, tween(
                1050, easing = SpinEasing))
            side = result
            busy = false
            series = DecisionHelperLogic.recordSeries(
                series,
                result ==
                    DecisionHelperLogic.CoinSide.HEADS)
            onHaptic(DecisionHaptic.WIN)
            onSound(DecisionSound.WIN)
            onRecord("Coin · ${result.name
                .lowercase().replaceFirstChar {
                    it.uppercase() }}")
        }
    }
    Box(
        Modifier.fillMaxSize(),
        contentAlignment = Alignment.Center
    ) {
        StageGlow(Color(0xFFFFB340))
        Column(
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Box(
                Modifier.size(180.dp)
                    .graphicsLayer {
                        rotationY = flip.value
                        translationY = -lift.value * 46f
                        cameraDistance = 14f * density
                    }
                    .clip(CircleShape)
                    .background(Brush.radialGradient(listOf(
                        Color(0xFFFFE29A), Color(0xFFFFB340),
                        Color(0xFFC77400))))
                    .border(2.dp, Color(0xFFFFE29A), CircleShape)
                    .clickable(enabled = !busy) { flipCoin() }
                    .semantics { contentDescription = "Flip coin" },
                contentAlignment = Alignment.Center
            ) {
                Canvas(Modifier.size(144.dp)) {
                    drawCircle(
                        Color(0xFFC77400).copy(alpha = 0.55f),
                        size.minDimension / 2f,
                        style = Stroke(2.dp.toPx()))
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(
                                Color.White.copy(alpha = 0.35f),
                                Color.Transparent),
                            center = Offset(
                                size.width * 0.34f,
                                size.height * 0.26f),
                            radius = size.minDimension * 0.6f),
                        radius = size.minDimension / 2f,
                        center = center)
                }
                Text(if (showingHeads) "H" else "T",
                    color = Color(0xFF6B3E00),
                    fontFamily = IslandFont,
                    fontSize = 68.sp, fontWeight = FontWeight.Bold)
            }
            Spacer(Modifier.height(14.dp))
            Box(
                Modifier.height(52.dp),
                contentAlignment = Alignment.Center
            ) {
                when {
                    busy -> Text(
                        "Flipping…", color = InkMuted,
                        fontFamily = IslandFont, fontSize = 14.sp)
                    side != null -> Row(
                        verticalAlignment =
                            Alignment.CenterVertically,
                        horizontalArrangement =
                            Arrangement.spacedBy(8.dp)
                    ) {
                        ResultBanner(
                            when {
                                series.aWon == true ->
                                    "Heads wins " +
                                        "${series.aWins}–" +
                                        "${series.bWins}"
                                series.aWon == false ->
                                    "Tails wins " +
                                        "${series.bWins}–" +
                                        "${series.aWins}"
                                series.bestOf > 1 ||
                                    series.rounds > 1 ->
                                    "${if (side ==
                                        DecisionHelperLogic
                                            .CoinSide.HEADS)
                                        "Heads" else "Tails"} · " +
                                        "${series.aWins}–" +
                                        "${series.bWins}"
                                side == DecisionHelperLogic
                                    .CoinSide.HEADS -> "Heads"
                                else -> "Tails"
                            },
                            Color(0xFFFFB340))
                        SmallChip("Again") { flipCoin() }
                        MoreButton {
                            showMore = true
                            onHaptic(DecisionHaptic.TAP) }
                    }
                    else -> Row(
                        verticalAlignment =
                            Alignment.CenterVertically,
                        horizontalArrangement =
                            Arrangement.spacedBy(10.dp)
                    ) {
                        Text(
                            "Tap the coin", color = InkMuted,
                            fontFamily = IslandFont,
                            fontSize = 14.sp)
                        MoreButton {
                            showMore = true
                            onHaptic(DecisionHaptic.TAP) }
                    }
                }
            }
        }
        MoreSheet(showMore, "Coin options",
            onClose = { showMore = false }) {
            SheetLabel("Series")
            SeriesControls(series,
                onBestOf = { n ->
                    series = DecisionHelperLogic.resetSeries(n)
                    side = null
                    onHaptic(DecisionHaptic.TAP)
                },
                onReset = {
                    series = DecisionHelperLogic
                        .resetSeries(series.bestOf)
                    side = null
                    onHaptic(DecisionHaptic.TAP)
                })
            if (series.bestOf > 1) {
                Text("First to ${series.winsNeeded} · " +
                    "Heads ${series.aWins} — " +
                    "${series.bWins} Tails",
                    color = InkMuted, fontFamily = IslandFont,
                    fontSize = 12.sp)
            }
            RecentSection(
                history.map { it.removePrefix("Coin · ") }) {
                onClearHistory()
                onHaptic(DecisionHaptic.TAP)
            }
        }
    }
}

// ---- dice ------------------------------------------------------

@Composable
private fun DiceTool(
    rng: DecisionRng, onRecord: (String) -> Unit,
    onHaptic: (DecisionHaptic) -> Unit,
    onSound: (DecisionSound) -> Unit,
    history: List<String> = emptyList(),
    onClearHistory: () -> Unit = {}
) {
    var count by remember { mutableIntStateOf(2) }
    var sides by remember { mutableIntStateOf(6) }
    var faces by remember { mutableStateOf(listOf(3, 5)) }
    var rolling by remember { mutableStateOf(false) }
    var rolled by remember { mutableStateOf(false) }
    var showMore by remember { mutableStateOf(false) }
    val shake = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    Box(
        Modifier.fillMaxSize(),
        contentAlignment = Alignment.Center
    ) {
        StageGlow(Color(0xFF64D2FF))
        Column(
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                // Dice shrink to fit — never a clipped
                // scroll row at 5–6 dice.
                val dieDp = when (faces.size) {
                    1, 2, 3 -> 76.dp
                    4 -> 66.dp
                    5 -> 58.dp
                    else -> 50.dp
                }
                faces.forEachIndexed { i, face ->
                    DieFace(face, sides, dieDp, Modifier
                        .graphicsLayer {
                            rotationZ = shake.value *
                                if (i % 2 == 0) 1f else -1f
                            translationY = -kotlin.math.abs(
                                shake.value) * 0.7f
                        })
                }
            }
            Spacer(Modifier.height(12.dp))
            Box(
                Modifier.height(46.dp),
                contentAlignment = Alignment.Center
            ) {
                if (rolled && !rolling) {
                    ResultBanner(
                        "Total ${DecisionHelperLogic
                            .diceTotal(faces)}",
                        Color(0xFF64D2FF))
                } else {
                    Text(
                        if (rolling) "Rolling…" else "Tap Roll",
                        color = InkMuted, fontFamily = IslandFont,
                        fontSize = 14.sp)
                }
            }
            Spacer(Modifier.height(12.dp))
            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                PrimaryButton("Roll", enabled = !rolling) {
                val result = DecisionHelperLogic
                    .rollDice(count, rng, sides)
                rolling = true
                onHaptic(DecisionHaptic.ROLL)
                onSound(DecisionSound.DICE)
                scope.launch {
                    launch {
                        shake.animateTo(16f, tween(90))
                        shake.animateTo(-13f, tween(110))
                        shake.animateTo(8f, tween(110))
                        shake.animateTo(0f, spring(
                            dampingRatio = 0.45f, stiffness = 380f))
                    }
                    repeat(7) {
                        faces = DecisionHelperLogic
                            .rollDice(count, rng, sides)
                        onHaptic(DecisionHaptic.TICK)
                        delay(62)
                    }
                    faces = result
                    rolling = false
                    rolled = true
                    onHaptic(DecisionHaptic.WIN)
                    onSound(DecisionSound.WIN)
                    onRecord(
                        "Dice d$sides · " +
                            result.joinToString("+") +
                            " = ${DecisionHelperLogic
                                .diceTotal(result)}")
                }
            }
                MoreButton {
                    showMore = true
                    onHaptic(DecisionHaptic.TAP) }
            }
        }
        MoreSheet(showMore, "Dice options",
            onClose = { showMore = false }) {
            SheetLabel("Dice")
            Row(verticalAlignment = Alignment.CenterVertically) {
                Stepper(count, 1,
                    DecisionHelperLogic.MAX_DICE) {
                    count = it
                    faces = List(it) { idx ->
                        faces.getOrElse(idx) { 1 }
                            .coerceAtMost(sides)
                    }
                    rolled = false
                    onHaptic(DecisionHaptic.TAP)
                }
            }
            SheetLabel("Sides")
            Row(horizontalArrangement =
                    Arrangement.spacedBy(6.dp)) {
                DecisionHelperLogic.DICE_SIDES.forEach { sd ->
                    SmallChip("d$sd", selected = sides == sd) {
                        sides = sd
                        faces = faces.map { it.coerceAtMost(sd) }
                        rolled = false
                        onHaptic(DecisionHaptic.TAP)
                    }
                }
            }
            RecentSection(history) {
                onClearHistory()
                onHaptic(DecisionHaptic.TAP)
            }
        }
    }
}

@Composable
private fun DieFace(
    face: Int, sides: Int = 6,
    sizeDp: androidx.compose.ui.unit.Dp = 72.dp,
    modifier: Modifier = Modifier
) {
    Box(
        modifier.size(sizeDp)
            .clip(RoundedCornerShape(18.dp))
            .background(Brush.verticalGradient(listOf(
                Color.White, Color(0xFFD8DEE9))))
            .border(1.dp, GlassStroke, RoundedCornerShape(18.dp))
            .semantics {
                contentDescription = "Die $face of $sides"
            },
        contentAlignment = Alignment.Center
    ) {
        if (sides == 6) {
            Canvas(Modifier.fillMaxSize()) {
                val step = size.minDimension / 4f
                DecisionHelperLogic.pips(face).forEach {
                        (gx, gy) ->
                    drawCircle(
                        if (face == 1) Color(0xFFFF453A)
                        else Color(0xFF141A21),
                        radius = step * 0.30f,
                        center = Offset(
                            step * (gx + 1), step * (gy + 1)))
                }
            }
        } else {
            // d10/d20: numeral face, sides tag under it.
            Column(
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text("$face", color = Color(0xFF141A21),
                    fontFamily = IslandFont, fontSize = 30.sp,
                    fontWeight = FontWeight.Bold,
                    style = TextStyle(
                        fontFeatureSettings = "tnum"))
                Text("d$sides", color = InkMuted,
                    fontFamily = IslandFont, fontSize = 10.sp,
                    fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

// ---- number ----------------------------------------------------

@Composable
private fun NumberTool(
    rng: DecisionRng, onRecord: (String) -> Unit,
    onHaptic: (DecisionHaptic) -> Unit,
    onSound: (DecisionSound) -> Unit,
    history: List<String> = emptyList(),
    onClearHistory: () -> Unit = {}
) {
    var minText by remember { mutableStateOf("1") }
    var maxText by remember { mutableStateOf("100") }
    var value by remember { mutableStateOf<Int?>(null) }
    var noRepeat by remember { mutableStateOf(false) }
    var previous by remember { mutableStateOf<Int?>(null) }
    var busy by remember { mutableStateOf(false) }
    var showMore by remember { mutableStateOf(false) }
    val pop = remember { Animatable(1f) }
    val scope = rememberCoroutineScope()
    val lo = minText.toIntOrNull()
    val hi = maxText.toIntOrNull()
    val valid = lo != null && hi != null && lo != hi
    Box(
        Modifier.fillMaxSize(),
        contentAlignment = Alignment.Center
    ) {
        StageGlow(Color(0xFFBF5AF2))
        Column(
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Box(
                    Modifier.fillMaxWidth().height(104.dp)
                    .clip(RoundedCornerShape(24.dp))
                    .background(Color.Black.copy(alpha = 0.30f))
                    .border(1.dp, GlassStroke,
                        RoundedCornerShape(24.dp)),
                contentAlignment = Alignment.Center
            ) {
                Text(value?.toString() ?: "—", color = Ink,
                    fontFamily = IslandFont, fontSize = 58.sp,
                    fontWeight = FontWeight.Bold, maxLines = 1,
                    style = TextStyle(
                        fontFeatureSettings = "tnum"),
                    modifier = Modifier.graphicsLayer {
                        scaleX = pop.value; scaleY = pop.value
                    })
            }
            Spacer(Modifier.height(12.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                NumberField(minText) { minText = it }
                Text("  to  ", color = InkMuted,
                    fontFamily = IslandFont, fontSize = 14.sp)
                NumberField(maxText) { maxText = it }
            }
            Spacer(Modifier.height(12.dp))
            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                PrimaryButton("Pick", enabled = valid && !busy) {
                val result = if (noRepeat) {
                    DecisionHelperLogic.randomNumberNoRepeat(
                        lo!!, hi!!, previous, rng)
                } else {
                    DecisionHelperLogic
                        .randomNumber(lo!!, hi!!, rng)
                }
                previous = result
                busy = true
                onHaptic(DecisionHaptic.TAP)
                onSound(DecisionSound.POP)
                scope.launch {
                    repeat(8) {
                        value = DecisionHelperLogic
                            .randomNumber(lo, hi, rng)
                        delay(48)
                    }
                    value = result; busy = false
                    pop.snapTo(0.82f)
                    pop.animateTo(1f, spring(
                        dampingRatio = 0.45f, stiffness = 380f))
                    onHaptic(DecisionHaptic.WIN)
                    onSound(DecisionSound.WIN)
                    onRecord("Number · $result")
                }
            }
                MoreButton {
                    showMore = true
                    onHaptic(DecisionHaptic.TAP) }
            }
            if (!valid) {
                Spacer(Modifier.height(8.dp))
                Text("Enter two different numbers",
                    color = InkMuted, fontFamily = IslandFont,
                    fontSize = 12.sp)
            }
        }
        MoreSheet(showMore, "Number options",
            onClose = { showMore = false }) {
            SheetLabel("Range")
            Row(horizontalArrangement =
                    Arrangement.spacedBy(6.dp)) {
                listOf(10, 50, 100, 1000).forEach { preset ->
                    SmallChip("1–$preset",
                        lo == 1 && hi == preset) {
                        minText = "1"
                        maxText = preset.toString()
                        previous = null
                        onHaptic(DecisionHaptic.TAP)
                    }
                }
            }
            SheetLabel("Draw")
            Row {
                SmallChip("No repeat", noRepeat) {
                    noRepeat = !noRepeat
                    if (!noRepeat) previous = null
                    onHaptic(DecisionHaptic.TAP)
                }
            }
            RecentSection(
                history.map {
                    it.removePrefix("Number · ") }) {
                onClearHistory()
                onHaptic(DecisionHaptic.TAP)
            }
        }
    }
}

@Composable
private fun NumberField(text: String, onText: (String) -> Unit) {
    // Same overlay-focus wiring as the names editor:
    // Initial-pass tap observer flips the window BEFORE
    // the field takes focus; TextFieldValue keeps the
    // cursor stable while typing.
    val focus = rememberHudTextFocus("toolbox")
    var fieldValue by remember {
        mutableStateOf(
            TextFieldValue(text, TextRange(text.length)))
    }
    LaunchedEffect(text) {
        if (fieldValue.text != text) {
            fieldValue = TextFieldValue(
                text, TextRange(text.length))
        }
    }
    Box(
        Modifier.width(92.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(Color.Black.copy(alpha = 0.30f))
            .border(
                1.dp,
                if (focus.focused) Accent else GlassStroke,
                RoundedCornerShape(14.dp))
            .hudFieldTap(focus, "decide-number-ring")
            .padding(horizontal = 12.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center
    ) {
        BasicTextField(
            value = fieldValue,
            onValueChange = { raw ->
                val clean = raw.text.filterIndexed { i, ch ->
                    ch.isDigit() || (ch == '-' && i == 0)
                }.take(9)
                fieldValue = TextFieldValue(
                    clean, TextRange(clean.length))
                onText(clean)
            },
            singleLine = true,
            keyboardOptions = KeyboardOptions(
                keyboardType = KeyboardType.Number),
            textStyle = TextStyle(color = Ink,
                fontFamily = IslandFont, fontSize = 17.sp,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center),
            cursorBrush = SolidColor(Accent),
            modifier = Modifier
                .hudFieldTap(focus, "decide-number-field")
                .focusRequester(focus.focusRequester)
                .onFocusChanged { focus.onFocusChanged(it) })
    }
}

// ---- teams / order ----------------------------------------------
// v4.2.80 (owner): Teams has its OWN members list,
// completely separate from wheel names. Add / edit /
// remove members here; blank by default. Validation is
// a popup, never a toast. Result cards fill the stage.

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TeamsTool(
    members: List<String>,
    membersText: String,
    rng: DecisionRng,
    onRecord: (String) -> Unit,
    onMembersText: (String) -> Unit,
    onEditingChanged: (Boolean) -> Unit = {},
    onStageChanged: (Int) -> Unit = {},
    onHaptic: (DecisionHaptic) -> Unit,
    onSound: (DecisionSound) -> Unit
) {
    var teamCount by remember { mutableIntStateOf(2) }
    var orderMode by remember { mutableStateOf(false) }
    var teams by remember {
        mutableStateOf<List<List<String>>>(emptyList()) }
    var order by remember { mutableStateOf<List<String>>(emptyList()) }
    var editing by remember { mutableStateOf(false) }
    var popup by remember { mutableStateOf<String?>(null) }
    val memberFocus = rememberHudTextFocus("toolbox")
    fun openEditor() {
        editing = true
        memberFocus.request("decide-teams-edit-tap")
    }
    LaunchedEffect(editing) { onEditingChanged(editing) }
    LaunchedEffect(editing) {
        if (editing) {
            delay(220L)
            if (editing && !memberFocus.focused) {
                memberFocus.request("decide-teams-edit-retry")
            }
        }
    }
    val hasResult = if (orderMode) order.isNotEmpty()
        else teams.isNotEmpty()
    LaunchedEffect(members.size, hasResult) {
        onStageChanged(when {
            hasResult -> 2
            members.isNotEmpty() -> 1
            else -> 0
        })
    }
    fun setMembers(text: String) {
        // Stale result must never outlive its members.
        teams = emptyList(); order = emptyList()
        onMembersText(text)
    }
    fun make(reshuffle: Boolean) {
        when {
            members.size < 2 -> popup =
                "Add at least 2 members first, " +
                    "then make teams."
            !orderMode && teamCount > members.size -> popup =
                "You have ${members.size} members. " +
                    "Pick ${members.size} teams or fewer, " +
                    "or add more members."
            else -> {
                onHaptic(DecisionHaptic.TAP)
                onSound(DecisionSound.POP)
                if (orderMode) {
                    order = if (reshuffle &&
                        order.isNotEmpty())
                        DecisionHelperLogic.reshuffledOrder(
                            members, order, rng)
                    else DecisionHelperLogic
                        .shuffled(members, rng)
                    onRecord("Order · " +
                        "${order.firstOrNull() ?: ""} first")
                } else {
                    teams = if (reshuffle &&
                        teams.isNotEmpty())
                        DecisionHelperLogic.reshuffleTeams(
                            members, teamCount, teams, rng)
                    else DecisionHelperLogic.splitTeams(
                        members, teamCount, rng)
                    onRecord("Teams · ${teams.size} teams")
                }
                onHaptic(DecisionHaptic.WIN)
                onSound(DecisionSound.WIN)
            }
        }
    }
    Box(Modifier.fillMaxSize()) {
        StageGlow(Color(0xFF30D158))
        Column(Modifier.fillMaxSize()) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.Center
            ) {
                Row(horizontalArrangement =
                        Arrangement.spacedBy(6.dp)) {
                    SmallChip("Teams", !orderMode) {
                        orderMode = false
                        onHaptic(DecisionHaptic.TAP) }
                    SmallChip("Order", orderMode) {
                        orderMode = true
                        onHaptic(DecisionHaptic.TAP) }
                }
            }
            Spacer(Modifier.height(10.dp))
            if (editing) {
                NamesEditor(
                    membersText, members.size, true,
                    memberFocus,
                    onText = { setMembers(it) }
                ) { editing = false }
                Spacer(Modifier.height(8.dp))
            } else if (members.isEmpty()) {
                // Invite fills the stage — no empty void.
                Box(
                    Modifier.weight(1f).fillMaxWidth()
                        .clip(RoundedCornerShape(22.dp))
                        .background(Color.White
                            .copy(alpha = 0.05f))
                        .border(1.dp, GlassStroke,
                            RoundedCornerShape(22.dp))
                        .clickable {
                            openEditor()
                            onHaptic(DecisionHaptic.TAP) }
                        .semantics {
                            contentDescription =
                                "Add members" },
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment =
                            Alignment.CenterHorizontally) {
                        Text("+", color = Accent,
                            fontFamily = IslandFont,
                            fontSize = 34.sp,
                            fontWeight = FontWeight.Bold)
                        Text("Add members", color = Ink,
                            fontFamily = IslandFont,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold)
                        Spacer(Modifier.height(4.dp))
                        Text(
                            if (orderMode)
                                "Who goes first?"
                            else "Split them into teams",
                            color = InkMuted,
                            fontFamily = IslandFont,
                            fontSize = 12.5.sp)
                    }
                }
                Spacer(Modifier.height(10.dp))
            } else {
                Row(verticalAlignment =
                        Alignment.CenterVertically) {
                    Text("Members · ${members.size}",
                        color = InkMuted,
                        fontFamily = IslandFont,
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.weight(1f))
                    SmallChip("Edit") {
                        openEditor()
                        onHaptic(DecisionHaptic.TAP) }
                    Spacer(Modifier.width(6.dp))
                    SmallChip("+ Add", selected = true) {
                        openEditor()
                        onHaptic(DecisionHaptic.TAP) }
                }
                Spacer(Modifier.height(8.dp))
                FlowRow(
                    horizontalArrangement =
                        Arrangement.spacedBy(6.dp),
                    verticalArrangement =
                        Arrangement.spacedBy(6.dp)
                ) {
                    members.forEachIndexed { i, name ->
                        Row(
                            Modifier.clip(CircleShape)
                                .background(Brush
                                    .verticalGradient(listOf(
                                        Color.White
                                            .copy(alpha = 0.13f),
                                        Color.White
                                            .copy(alpha = 0.06f))))
                                .border(1.dp, GlassStroke,
                                    CircleShape)
                                .padding(start = 11.dp,
                                    end = 5.dp,
                                    top = 5.dp, bottom = 5.dp),
                            verticalAlignment =
                                Alignment.CenterVertically
                        ) {
                            Box(Modifier.size(9.dp)
                                .clip(CircleShape)
                                .background(jewelFor(
                                    i, members.size).vivid))
                            Spacer(Modifier.width(6.dp))
                            Text(name, color = Ink,
                                fontFamily = IslandFont,
                                fontSize = 12.5.sp,
                                fontWeight =
                                    FontWeight.SemiBold,
                                maxLines = 1,
                                overflow =
                                    TextOverflow.Ellipsis,
                                modifier = Modifier.clickable {
                                    openEditor()
                                    onHaptic(
                                        DecisionHaptic.TAP) }
                                    .semantics {
                                        contentDescription =
                                            "Edit member $name" })
                            Spacer(Modifier.width(4.dp))
                            Box(
                                Modifier.size(20.dp)
                                    .clip(CircleShape)
                                    .background(Color.White
                                        .copy(alpha = 0.10f))
                                    .clickable {
                                        setMembers(
                                            DecisionHelperLogic
                                                .namesToText(
                                                    members
                                                        .filterIndexed {
                                                            j, _ ->
                                                            j != i }))
                                        onHaptic(
                                            DecisionHaptic.TAP)
                                        onSound(
                                            DecisionSound.POP) }
                                    .semantics {
                                        contentDescription =
                                            "Remove $name" },
                                contentAlignment =
                                    Alignment.Center
                            ) {
                                Text("×", color = InkMuted,
                                    fontFamily = IslandFont,
                                    fontSize = 13.sp,
                                    fontWeight =
                                        FontWeight.Bold)
                            }
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))
            }
            if (!editing) {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment =
                        Alignment.CenterVertically,
                    horizontalArrangement =
                        Arrangement.spacedBy(10.dp)
                ) {
                    if (!orderMode) {
                        Text("Teams", color = InkMuted,
                            fontFamily = IslandFont,
                            fontSize = 13.sp)
                        Stepper(teamCount,
                            DecisionHelperLogic.MIN_TEAMS,
                            DecisionHelperLogic.MAX_TEAMS) {
                            teamCount = it
                            onHaptic(DecisionHaptic.TAP)
                        }
                        Spacer(Modifier.weight(1f))
                    } else {
                        Spacer(Modifier.weight(1f))
                    }
                    if (hasResult) {
                        SmallChip("Reshuffle",
                            selected = true) { make(true) }
                    }
                }
                Spacer(Modifier.height(10.dp))
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.Center
                ) {
                    PrimaryButton(
                        if (orderMode) "Shuffle order"
                        else "Make teams",
                        enabled = true
                    ) { make(false) }
                }
            }
            // ---- result fills remaining stage ----
            if (!editing && hasResult) {
                Spacer(Modifier.height(12.dp))
                Column(
                    Modifier.weight(1f).fillMaxWidth()
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement =
                        Arrangement.spacedBy(8.dp)
                ) {
                    if (orderMode) {
                        order.forEachIndexed { i, name ->
                            Row(
                                Modifier.fillMaxWidth()
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(Color.White
                                        .copy(alpha = 0.07f))
                                    .border(1.dp, GlassStroke,
                                        RoundedCornerShape(14.dp))
                                    .padding(horizontal = 14.dp,
                                        vertical = 10.dp),
                                verticalAlignment =
                                    Alignment.CenterVertically
                            ) {
                                Text("${i + 1}", color = Accent,
                                    fontFamily = IslandFont,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier =
                                        Modifier.width(30.dp))
                                Text(name, color = Ink,
                                    fontFamily = IslandFont,
                                    fontSize = 15.sp, maxLines = 1,
                                    overflow =
                                        TextOverflow.Ellipsis)
                            }
                        }
                    } else {
                        teams.forEachIndexed { i, team ->
                            val colour = SegmentColours[
                                DecisionHelperLogic.paletteIndex(
                                    i, teams.size,
                                    SegmentColours.size)]
                            Column(
                                Modifier.fillMaxWidth()
                                    .clip(RoundedCornerShape(18.dp))
                                    .background(colour
                                        .copy(alpha = 0.10f))
                                    .border(1.dp,
                                        colour.copy(alpha = 0.40f),
                                        RoundedCornerShape(18.dp))
                                    .padding(14.dp)
                            ) {
                                Row(verticalAlignment =
                                        Alignment.CenterVertically) {
                                    Box(Modifier.size(10.dp)
                                        .clip(CircleShape)
                                        .background(colour))
                                    Spacer(Modifier.width(8.dp))
                                    Text("Team ${i + 1}",
                                        color = Ink,
                                        fontFamily = IslandFont,
                                        fontSize = 14.sp,
                                        fontWeight =
                                            FontWeight.Bold)
                                    Spacer(Modifier.weight(1f))
                                    Text("${team.size}",
                                        color = InkMuted,
                                        fontFamily = IslandFont,
                                        fontSize = 12.sp)
                                }
                                Spacer(Modifier.height(8.dp))
                                FlowRow(
                                    horizontalArrangement =
                                        Arrangement.spacedBy(6.dp),
                                    verticalArrangement =
                                        Arrangement.spacedBy(6.dp)
                                ) {
                                    team.forEach { name ->
                                        Box(
                                            Modifier.clip(CircleShape)
                                                .background(Color.White
                                                    .copy(alpha = 0.10f))
                                                .padding(
                                                    horizontal = 11.dp,
                                                    vertical = 6.dp)
                                        ) {
                                            Text(name, color = Ink,
                                                fontFamily =
                                                    IslandFont,
                                                fontSize = 13.sp,
                                                fontWeight =
                                                    FontWeight
                                                        .SemiBold,
                                                maxLines = 1)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            } else if (!editing && members.isNotEmpty()) {
                Box(
                    Modifier.weight(1f).fillMaxWidth(),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        if (orderMode)
                            "Tap Shuffle order"
                        else "Tap Make teams",
                        color = InkMuted,
                        fontFamily = IslandFont, fontSize = 13.sp)
                }
            }
        }
        DecidePopup(popup) { popup = null }
    }
}

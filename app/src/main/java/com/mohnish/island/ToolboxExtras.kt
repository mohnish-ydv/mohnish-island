package com.mohnish.island

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.TextRange
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlin.math.atan2
import kotlin.math.log10
import kotlin.math.sqrt
import kotlin.random.Random

// Toolbox extras (new file, coordinator integrates):
// Gully Cricket. Lucky Draw superseded by DecisionHelper (owner 2026-12-27). Samjho/Island Lab removed per owner.
// All logic is pure + unit-tested; composables are
// state-hoisted and talk back only through callbacks.
// No INTERNET, no sensors, no prefs are touched here.

// ------------------------------------------------------------------
// 1) Gully Cricket scorekeeper
// ------------------------------------------------------------------

object GullyCricketLogic {

    enum class Extra { NONE, WIDE, NO_BALL }

    /** Editable gully rules (v4.2.80, owner: har gali
     *  ka apna niyam). Defaults = pre-v80 behaviour
     *  exactly: 6 overs, 6 balls, 11 players (10
     *  wickets), wide/no-ball = 1 run + extra ball,
     *  no last-man. Research (gully/street cricket
     *  house rules): overs, wide/no-ball value + re-bowl,
     *  team size, last-man batting are the scoring
     *  rules lanes actually argue about; one-tip-one-
     *  hand / six-and-out / no-LBW are umpiring calls
     *  the scorer already records as Wicket, so they
     *  need no engine setting. */
    data class Rules(
        val overs: Int = 6,
        val ballsPerOver: Int = 6,
        val playersPerTeam: Int = 11,
        val wideRuns: Int = 1,
        val wideCountsBall: Boolean = false,
        val noBallRuns: Int = 1,
        val noBallCountsBall: Boolean = false,
        val lastManStanding: Boolean = false
    ) {
        val wicketsLimit: Int
            get() = if (lastManStanding) playersPerTeam
                else (playersPerTeam - 1).coerceAtLeast(1)
        fun sanitized() = copy(
            overs = overs.coerceIn(1, 50),
            ballsPerOver = ballsPerOver.coerceIn(3, 10),
            playersPerTeam = playersPerTeam.coerceIn(2, 11),
            wideRuns = wideRuns.coerceIn(0, 3),
            noBallRuns = noBallRuns.coerceIn(0, 3))
        /** Compact persistence: o,b,p,wr,wc,nr,nc,lm */
        fun encode(): String = listOf(
            overs, ballsPerOver, playersPerTeam, wideRuns,
            if (wideCountsBall) 1 else 0, noBallRuns,
            if (noBallCountsBall) 1 else 0,
            if (lastManStanding) 1 else 0
        ).joinToString(",")
        companion object {
            fun decode(text: String): Rules {
                val n = text.split(",")
                    .map { it.trim().toIntOrNull() }
                if (n.size != 8 || n.any { it == null }) {
                    return Rules()
                }
                return Rules(
                    n[0]!!, n[1]!!, n[2]!!, n[3]!!,
                    n[4] == 1, n[5]!!, n[6] == 1, n[7] == 1
                ).sanitized()
            }
        }
    }

    /** One delivery. [runs] is the TOTAL added to the score,
     *  including the 1-run wide/no-ball penalty. */
    data class BallEvent(
        val runs: Int,
        val wicket: Boolean = false,
        val extra: Extra = Extra.NONE,
        /** Wide/no-ball counts as a ball only when the
         *  lane's rule says so (stamped at record time,
         *  so undo/history stay correct). */
        val countsBall: Boolean = extra == Extra.NONE,
        val penalty: Int = 1
    ) {
        val isLegal: Boolean get() = countsBall
        val label: String
            get() = when {
                wicket && runs == 0 -> "W"
                extra == Extra.WIDE -> if (runs > 1) "${runs}wd" else "wd"
                extra == Extra.NO_BALL ->
                    if (runs > penalty) "${runs - penalty}nb" else "nb"
                else -> runs.toString()
            }
    }

    /** What a delivery deserves on screen, if anything.
     *  Wicket outranks runs (run-out off a boundary ball
     *  still reads as a wicket); extras never celebrate. */
    enum class Celebration { FOUR, SIX, WICKET }

    fun celebrationFor(event: BallEvent): Celebration? = when {
        event.wicket -> Celebration.WICKET
        event.extra != Extra.NONE -> null
        event.runs == 6 -> Celebration.SIX
        event.runs == 4 -> Celebration.FOUR
        else -> null
    }

    fun ball(runs: Int) =
        BallEvent(runs.coerceIn(0, 6))

    fun wicket(runs: Int = 0) =
        BallEvent(runs.coerceIn(0, 6), wicket = true)

    /** Wide: penalty (lane rule) + extra runs run. */
    fun wide(
        extraRuns: Int = 0, rules: Rules = Rules()
    ) = BallEvent(
        rules.wideRuns + extraRuns.coerceIn(0, 6),
        extra = Extra.WIDE,
        countsBall = rules.wideCountsBall,
        penalty = rules.wideRuns)

    /** No-ball: penalty (lane rule) + runs off bat. */
    fun noBall(
        runsOffBat: Int = 0, wicket: Boolean = false,
        rules: Rules = Rules()
    ) = BallEvent(
        rules.noBallRuns + runsOffBat.coerceIn(0, 6),
        wicket = wicket, extra = Extra.NO_BALL,
        countsBall = rules.noBallCountsBall,
        penalty = rules.noBallRuns)

    data class Innings(
        val battingTeam: String,
        val events: List<BallEvent> = emptyList(),
        val ballsPerOver: Int = 6
    ) {
        val runs: Int get() = events.sumOf { it.runs }
        val wickets: Int get() = events.count { it.wicket }
        val legalBalls: Int get() = events.count { it.isLegal }
        val oversText: String
            get() = "${legalBalls / ballsPerOver}." +
                "${legalBalls % ballsPerOver}"
        val runRate: Double
            get() = if (legalBalls == 0) 0.0
            else runs * ballsPerOver.toDouble() / legalBalls
        /** Labels of the current (last) over, for the HUD strip. */
        val thisOver: List<String>
            get() {
                // Legal balls in the current/last over; a
                // just-finished over stays visible (6) until
                // the next delivery starts a new one.
                val inOver = when {
                    legalBalls == 0 -> 0
                    legalBalls % ballsPerOver == 0 -> ballsPerOver
                    else -> legalBalls % ballsPerOver
                }
                if (inOver == 0) {
                    // Only extras bowled so far.
                    return events.map { it.label }
                }
                var legalSeen = 0
                var start = events.size
                while (start > 0 && legalSeen < inOver) {
                    start--
                    if (events[start].isLegal) legalSeen++
                }
                return events.subList(start, events.size)
                    .map { it.label }
            }
        /** Events of the current/last over (same window as
         *  [thisOver] labels) for colour-coded ball dots. */
        val thisOverEvents: List<BallEvent>
            get() {
                val inOver = when {
                    legalBalls == 0 -> 0
                    legalBalls % ballsPerOver == 0 -> ballsPerOver
                    else -> legalBalls % ballsPerOver
                }
                if (inOver == 0) return events
                var legalSeen = 0
                var start = events.size
                while (start > 0 && legalSeen < inOver) {
                    start--
                    if (events[start].isLegal) legalSeen++
                }
                return events.subList(start, events.size)
            }
        /** Ball-by-ball strip that always fits the HUD:
         *  this-over events (oldest trimmed first when a
         *  wide/no-ball spree overflows) plus dashed slots
         *  for legal balls still to come. The total never
         *  exceeds [maxSlots], so the row can never push
         *  the partnership off a narrow HUD. */
        data class OverStrip(
            val events: List<BallEvent>,
            val emptySlots: Int
        )

        fun overStrip(maxSlots: Int = 9): OverStrip {
            val cap = maxSlots.coerceAtLeast(1)
            val all = thisOverEvents
            val legalInOver = all.count { it.isLegal }
            val empty = (ballsPerOver - legalInOver)
                .coerceIn(0, ballsPerOver)
            val shown = all.takeLast(
                (cap - empty).coerceAtLeast(0))
            return OverStrip(
                events = shown,
                emptySlots = (cap - shown.size)
                    .coerceAtMost(empty))
        }

        /** Current partnership: runs (incl. extras) and
         *  legal balls since the last wicket fell. */
        val partnership: Partnership
            get() {
                val since = events
                    .indexOfLast { it.wicket }
                val tail = if (since < 0) events
                    else events.subList(since + 1, events.size)
                return Partnership(
                    runs = tail.sumOf { it.runs },
                    balls = tail.count { it.isLegal })
            }
    }

    data class Partnership(val runs: Int, val balls: Int)

    data class MatchState(
        val teamA: String = "Team A",
        val teamB: String = "Team B",
        val maxOvers: Int = 6,
        val maxWickets: Int = 10,
        val rules: Rules = Rules(
            overs = maxOvers,
            playersPerTeam = maxWickets + 1),
        val innings: List<Innings> = listOf(
            Innings(teamA,
                ballsPerOver = rules.ballsPerOver))
    ) {
        /** Effective limits from the lane rules. */
        val oversLimit: Int get() = rules.overs
        val wicketsLimit: Int get() = rules.wicketsLimit
        val ballsLimit: Int
            get() = rules.overs * rules.ballsPerOver
        val current: Innings get() = innings.last()
        val isSecondInnings: Boolean get() = innings.size >= 2
        /** Runs needed to win the chase; null in innings 1. */
        val target: Int?
            get() = if (isSecondInnings) innings[0].runs + 1 else null
        val runsNeeded: Int?
            get() = target?.let { (it - current.runs).coerceAtLeast(0) }
        val ballsRemaining: Int
            get() = (ballsLimit - current.legalBalls)
                .coerceAtLeast(0)
        val requiredRunRate: Double?
            get() = runsNeeded?.let {
                if (ballsRemaining == 0) null
                else it * rules.ballsPerOver.toDouble() / ballsRemaining
            }

        fun isInningsComplete(inn: Innings = current): Boolean {
            if (inn.wickets >= wicketsLimit) return true
            if (inn.legalBalls >= ballsLimit) return true
            // Chase ends the moment the target is passed.
            if (isSecondInnings && inn === innings.last() &&
                inn.runs >= (target ?: Int.MAX_VALUE)
            ) return true
            return false
        }

        val isMatchComplete: Boolean
            get() = isSecondInnings && isInningsComplete()

        val resultText: String?
            get() {
                if (!isMatchComplete) return null
                val first = innings[0]
                val second = innings[1]
                return when {
                    second.runs > first.runs -> {
                        val left = wicketsLimit - second.wickets
                        "${second.battingTeam} won by " +
                            "$left wicket${if (left == 1) "" else "s"}"
                    }
                    second.runs < first.runs -> {
                        val diff = first.runs - second.runs
                        "${first.battingTeam} won by " +
                            "$diff run${if (diff == 1) "" else "s"}"
                    }
                    else -> "Match tied"
                }
            }

        /** Projected final score at current run rate
         *  (innings 1 only; null before a legal ball). */
        val projected: Int?
            get() {
                if (isSecondInnings) return null
                if (current.legalBalls == 0) return null
                if (isInningsComplete()) return current.runs
                val remainingOvers = ballsRemaining /
                    rules.ballsPerOver.toDouble()
                return current.runs +
                    (current.runRate * remainingOvers).toInt()
            }

        /** Scoreboard progress 0..1: overs used in
         *  innings 1, chase completion in innings 2. */
        val progressFraction: Float
            get() = if (isSecondInnings) {
                val t = target ?: 1
                (current.runs.toFloat() / t).coerceIn(0f, 1f)
            } else {
                val total = ballsLimit.coerceAtLeast(1)
                (current.legalBalls.toFloat() / total)
                    .coerceIn(0f, 1f)
            }

        /** One context line under the score: projected /
         *  chase need + RRR / result. Never invented. */
        val contextLine: String
            get() = when {
                resultText != null -> resultText!!
                isMatchComplete -> "Match complete"
                isSecondInnings && isInningsComplete() ->
                    "Innings complete"
                !isSecondInnings && isInningsComplete() ->
                    "Target for $teamB: ${current.runs + 1}"
                isSecondInnings -> {
                    val need = runsNeeded ?: 0
                    val rrr = requiredRunRate
                    "Need $need off $ballsRemaining balls" +
                        (rrr?.let {
                            " · RRR ${"%.2f".format(it)}"
                        } ?: "")
                }
                projected != null ->
                    "Projected $projected · " +
                        "${ballsRemaining} balls left"
                else -> "${rules.overs} overs · " +
                        "$wicketsLimit wickets"
            }

        /** Which story the context strip is telling, so the
         *  HUD colours it without sniffing [contextLine]. */
        enum class ContextKind {
            SETUP, PROJECTED, CHASE, TARGET, RESULT
        }

        val contextKind: ContextKind
            get() = when {
                resultText != null || isMatchComplete ->
                    ContextKind.RESULT
                isSecondInnings -> ContextKind.CHASE
                isInningsComplete() -> ContextKind.TARGET
                projected != null -> ContextKind.PROJECTED
                else -> ContextKind.SETUP
            }

        /** Bold half of the context strip. */
        val contextHeadline: String
            get() = when (contextKind) {
                // Centre card already shows the result;
                // strip must not repeat it (owner shot).
                ContextKind.RESULT -> "Match complete"
                ContextKind.CHASE ->
                    "Need ${runsNeeded ?: 0} off " +
                        "$ballsRemaining balls"
                ContextKind.TARGET ->
                    "Target for $teamB: ${current.runs + 1}"
                ContextKind.PROJECTED -> "Projected $projected"
                ContextKind.SETUP ->
                    "${rules.overs} overs · " +
                        "$wicketsLimit wickets"
            }

        /** Quiet pill on the right of the context strip;
         *  null when there is nothing honest to add. */
        val contextDetail: String?
            get() = when (contextKind) {
                ContextKind.CHASE -> requiredRunRate?.let {
                    "RRR ${"%.2f".format(it)}"
                }
                ContextKind.PROJECTED ->
                    "$ballsRemaining balls left"
                ContextKind.RESULT ->
                    innings.joinToString(" · ") {
                        "${it.runs}/${it.wickets}"
                    }
                else -> null
            }

        /** How steep the chase is, for the RRR pill colour.
         *  Null outside a live chase. */
        enum class ChasePressure { CALM, TENSE, STEEP }

        val chasePressure: ChasePressure?
            get() {
                if (contextKind != ContextKind.CHASE) return null
                val rrr = requiredRunRate ?: return null
                return when {
                    rrr <= 6.0 -> ChasePressure.CALM
                    rrr <= 9.0 -> ChasePressure.TENSE
                    else -> ChasePressure.STEEP
                }
            }
    }

    fun newMatch(
        teamA: String = "Team A",
        teamB: String = "Team B",
        maxOvers: Int = 6,
        maxWickets: Int = 10,
        rules: Rules? = null
    ): MatchState {
        val r = (rules ?: Rules(
            overs = maxOvers,
            playersPerTeam = maxWickets + 1)).sanitized()
        return MatchState(
            teamA = teamA.ifBlank { "Team A" },
            teamB = teamB.ifBlank { "Team B" },
            maxOvers = r.overs,
            maxWickets = r.wicketsLimit,
            rules = r,
            innings = listOf(Innings(
                teamA.ifBlank { "Team A" },
                ballsPerOver = r.ballsPerOver)))
    }

    /** Rename teams mid-match (safe: labels only). */
    fun renameTeams(
        state: MatchState, teamA: String, teamB: String
    ): MatchState {
        val a = teamA.trim().take(24).ifBlank { "Team A" }
        val b = teamB.trim().take(24).ifBlank { "Team B" }
        return state.copy(
            teamA = a, teamB = b,
            innings = state.innings.mapIndexed { i, inn ->
                inn.copy(battingTeam = if (i == 0) a else b)
            })
    }

    /** Apply new rules only before a ball is bowled;
     *  a live match is never corrupted — caller keeps
     *  them as next-match defaults instead. */
    fun applyRulesIfFresh(
        state: MatchState, rules: Rules
    ): MatchState {
        val started = state.innings.any {
            it.events.isNotEmpty() } || state.isSecondInnings
        if (started) return state
        return newMatch(state.teamA, state.teamB,
            rules = rules)
    }

    /** Record a delivery. No-op once the innings/match is
     *  complete — caller must [startSecondInnings] first. */
    fun record(state: MatchState, event: BallEvent): MatchState {
        if (state.isInningsComplete()) return state
        val updated = state.current.copy(
            events = state.current.events + event
        )
        return state.copy(
            innings = state.innings.dropLast(1) + updated
        )
    }

    fun startSecondInnings(state: MatchState): MatchState {
        if (state.isSecondInnings) return state
        if (!state.isInningsComplete(state.innings[0])) return state
        return state.copy(
            innings = state.innings + Innings(state.teamB,
                ballsPerOver = state.rules.ballsPerOver)
        )
    }

    /** Undo the last delivery. Reopens a completed innings;
     *  undoing an empty 2nd innings returns to innings 1. */
    fun undo(state: MatchState): MatchState {
        val cur = state.current
        if (cur.events.isEmpty()) {
            return if (state.isSecondInnings)
                state.copy(innings = state.innings.dropLast(1))
            else state
        }
        val updated = cur.copy(events = cur.events.dropLast(1))
        return state.copy(
            innings = state.innings.dropLast(1) + updated
        )
    }

    fun scorecardText(state: MatchState): String {
        val sb = StringBuilder()
        sb.append("🏏 ${state.teamA} vs ${state.teamB}")
        sb.append(" (${state.rules.overs} overs)\n")
        state.innings.forEachIndexed { i, inn ->
            sb.append(
                "${inn.battingTeam}: ${inn.runs}/${inn.wickets}" +
                    " (${inn.oversText} ov)"
            )
            if (i < state.innings.lastIndex) sb.append("\n")
        }
        when {
            state.resultText != null ->
                sb.append("\n${state.resultText} 🏆")
            state.isSecondInnings ->
                sb.append(
                    "\nTarget ${state.target} · need " +
                        "${state.runsNeeded} off " +
                        "${state.ballsRemaining} balls"
                )
            state.isInningsComplete() ->
                sb.append("\nTarget for ${state.teamB}: " +
                    "${state.current.runs + 1}")
        }
        return sb.toString()
    }
}

/** Stadium-night Gully Cricket HUD (v4.2.78 rebuild).
 *  Own deep green-black glass surface — zero Material
 *  Button defaults, no plum. Content-sized: the run pad
 *  weight-fills, so there is never a black void or a
 *  scroll. Coordinator owns [state]; callbacks apply the
 *  pure logic. [onShare] receives scorecard text. */
@Composable
fun GullyCricketHud(
    state: GullyCricketLogic.MatchState,
    onEvent: (GullyCricketLogic.BallEvent) -> Unit,
    onUndo: () -> Unit,
    onNextInnings: () -> Unit,
    onShare: (String) -> Unit,
    onReset: () -> Unit,
    /** Lane rules + team names from settings sheet.
     *  Coordinator persists as defaults, renames live,
     *  applies rules only to a fresh/next match. */
    onRulesChanged: (GullyCricketLogic.Rules, String, String)
        -> Unit = { _, _, _ -> },
    modifier: Modifier = Modifier
) {
    val cur = state.current
    val pureBlack = pureBlackIslandOn()
    var confirmReset by remember { mutableStateOf(false) }
    var showRules by remember { mutableStateOf(false) }
    // Long-press stepper morph for wide/no-ball extra runs.
    var stepperExtra by remember {
        mutableStateOf<GullyCricketLogic.Extra?>(null)
    }
    var stepperRuns by remember { mutableIntStateOf(0) }

    // Celebration: only for a delivery recorded while this
    // HUD is open (count grows by one) — never on restore,
    // undo, or innings change. Never blocks input.
    var celebration by remember {
        mutableStateOf<GullyCricketLogic.BallEvent?>(null)
    }
    var prevCount by remember {
        mutableIntStateOf(cur.events.size)
    }
    var prevInnings by remember {
        mutableIntStateOf(state.innings.size)
    }
    LaunchedEffect(cur.events.size, state.innings.size) {
        val grew = state.innings.size == prevInnings &&
            cur.events.size == prevCount + 1
        if (grew) {
            val last = cur.events.lastOrNull()
            if (last != null &&
                GullyCricketLogic.celebrationFor(last) != null
            ) {
                celebration = last
                delay(1050L)
                if (celebration === last) celebration = null
            }
        }
        prevCount = cur.events.size
        prevInnings = state.innings.size
    }

    val lime = Color(0xFFB6F09C)
    val limeStrong = Color(0xFF7DE85A)
    val gold = Color(0xFFFFD60A)
    val red = Color(0xFFFF453A)
    val sky = Color(0xFF64D2FF)
    val amber = Color(0xFFFFB340)
    val ink = Color.White
    val muted = Color.White.copy(alpha = 0.62f)
    val glass = Color.White.copy(alpha = 0.07f)
    val glassBorder = if (pureBlack) Color.Transparent
        else Color.White.copy(alpha = 0.13f)

    Box(
        modifier.fillMaxSize()
            .background(
                if (pureBlack) Brush.verticalGradient(
                    listOf(Color.Black, Color.Black))
                else Brush.verticalGradient(
                    listOf(
                        Color(0xFF07301F),
                        Color(0xFF041A10),
                        Color(0xFF020B06)
                    )
                )
            )
    ) {
        // Floodlight wash, top corners (never in pure black).
        if (!pureBlack) {
            Canvas(Modifier.fillMaxSize()) {
                listOf(0.08f, 0.92f).forEach { fx ->
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(
                                limeStrong.copy(alpha = 0.16f),
                                Color.Transparent
                            ),
                            center = Offset(
                                size.width * fx, 0f),
                            radius = size.width * 0.55f
                        ),
                        radius = size.width * 0.55f,
                        center = Offset(size.width * fx, 0f)
                    )
                }
            }
        }
        Column(
            Modifier.fillMaxSize()
                .padding(horizontal = 14.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            // ---- glass scoreboard hero ----
            Column(
                Modifier.fillMaxWidth()
                    .clip(RoundedCornerShape(26.dp))
                    .background(
                        if (pureBlack) Brush.verticalGradient(
                            listOf(Color.Black, Color.Black))
                        else Brush.verticalGradient(
                            listOf(
                                Color.White.copy(alpha = 0.11f),
                                Color.White.copy(alpha = 0.045f)
                            )
                        )
                    )
                    .border(
                        1.dp,
                        if (pureBlack) Brush.verticalGradient(
                            listOf(
                                Color.Transparent,
                                Color.Transparent))
                        else Brush.verticalGradient(
                            listOf(
                                Color.White.copy(alpha = 0.28f),
                                Color.White.copy(alpha = 0.06f)
                            )
                        ),
                        RoundedCornerShape(26.dp))
                    .padding(horizontal = 16.dp, vertical = 10.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    // Live dot pulses only while play is live.
                    val live = !state.isInningsComplete()
                    val pulse = remember { Animatable(1f) }
                    LaunchedEffect(live) {
                        if (live) {
                            while (true) {
                                pulse.animateTo(
                                    0.35f, tween(700))
                                pulse.animateTo(
                                    1f, tween(700))
                            }
                        } else pulse.snapTo(0.35f)
                    }
                    Box(
                        Modifier.size(16.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        // Halo breathes opposite the core.
                        Box(
                            Modifier.size(16.dp)
                                .clip(CircleShape)
                                .background(
                                    red.copy(
                                        alpha = 0.22f *
                                            (1.35f - pulse.value)))
                        )
                        Box(
                            Modifier.size(8.dp).clip(CircleShape)
                                .background(
                                    red.copy(alpha = pulse.value))
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    Text(
                        cur.battingTeam,
                        color = ink, fontFamily = IslandFont,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    Spacer(Modifier.width(8.dp))
                    val pillTint = if (state.isSecondInnings)
                        gold else limeStrong
                    Box(
                        Modifier.clip(CircleShape)
                            .background(
                                pillTint.copy(alpha = 0.15f))
                            .border(
                                1.dp,
                                if (pureBlack) Color.Transparent
                                else pillTint.copy(alpha = 0.38f),
                                CircleShape)
                            .padding(
                                horizontal = 10.dp, vertical = 4.dp)
                    ) {
                        Text(
                            if (state.isSecondInnings)
                                "2ND INNINGS · TARGET " +
                                    "${state.target}"
                            else "1ST INNINGS",
                            color = if (state.isSecondInnings)
                                gold else lime,
                            fontFamily = IslandFont,
                            fontSize = 9.5.sp,
                            fontWeight = FontWeight.Bold,
                            style = TextStyle(
                                fontFeatureSettings = "tnum",
                                letterSpacing = 0.8.sp),
                            maxLines = 1, softWrap = false
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    Box(
                        Modifier.size(30.dp).clip(CircleShape)
                            .background(Color.White
                                .copy(alpha = 0.08f))
                            .border(1.dp, glassBorder,
                                CircleShape)
                            .clickable { showRules = true }
                            .semantics {
                                contentDescription =
                                    "Match rules" },
                        contentAlignment = Alignment.Center
                    ) {
                        GlyphIcon(Glyph.SETTINGS, muted, 17.dp)
                    }
                }
                Spacer(Modifier.height(4.dp))
                Row(
                    verticalAlignment = Alignment.Bottom
                ) {
                    // Giant tabular score; springs on change.
                    val scorePop = remember { Animatable(1f) }
                    LaunchedEffect(cur.runs, cur.wickets) {
                        scorePop.snapTo(1.06f)
                        scorePop.animateTo(
                            1f,
                            spring(
                                dampingRatio = 0.55f,
                                stiffness = 420f))
                    }
                    Text(
                        "${cur.runs}",
                        color = ink, fontFamily = IslandFont,
                        fontSize = 50.sp,
                        fontWeight = FontWeight.Bold,
                        style = TextStyle(
                            fontFeatureSettings = "tnum",
                            lineHeight = 52.sp),
                        maxLines = 1, softWrap = false,
                        modifier = Modifier.graphicsLayer {
                            scaleX = scorePop.value
                            scaleY = scorePop.value
                            transformOrigin =
                                TransformOrigin(0f, 1f)
                        }
                    )
                    Text(
                        "/${cur.wickets}",
                        color = muted, fontFamily = IslandFont,
                        fontSize = 27.sp,
                        fontWeight = FontWeight.Bold,
                        style = TextStyle(
                            fontFeatureSettings = "tnum"),
                        maxLines = 1, softWrap = false,
                        modifier = Modifier.padding(bottom = 4.dp)
                    )
                    Spacer(Modifier.weight(1f))
                    Column(
                        horizontalAlignment = Alignment.End,
                        modifier = Modifier.padding(bottom = 6.dp)
                    ) {
                        Text(
                            "${cur.oversText} / ${state.rules.overs} ov",
                            color = ink, fontFamily = IslandFont,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold,
                            style = TextStyle(
                                fontFeatureSettings = "tnum"),
                            maxLines = 1, softWrap = false
                        )
                        Text(
                            "CRR ${"%.2f".format(cur.runRate)}",
                            color = muted, fontFamily = IslandFont,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            style = TextStyle(
                                fontFeatureSettings = "tnum",
                                letterSpacing = 0.4.sp),
                            maxLines = 1, softWrap = false
                        )
                    }
                }
                // Context strip: the one story that matters
                // now (projected / chase / target / result),
                // tinted by kind; detail rides as a quiet pill
                // whose colour carries chase pressure.
                val kind = state.contextKind
                val stripTint = when (kind) {
                    GullyCricketLogic.MatchState
                        .ContextKind.RESULT -> gold
                    GullyCricketLogic.MatchState
                        .ContextKind.CHASE -> sky
                    GullyCricketLogic.MatchState
                        .ContextKind.TARGET -> gold
                    GullyCricketLogic.MatchState
                        .ContextKind.PROJECTED -> limeStrong
                    GullyCricketLogic.MatchState
                        .ContextKind.SETUP -> Color.White
                }
                Row(
                    Modifier.fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(
                            if (pureBlack) Color.Black
                            else stripTint.copy(alpha = 0.10f))
                        .border(
                            1.dp,
                            if (pureBlack) Color.Transparent
                            else stripTint.copy(alpha = 0.22f),
                            RoundedCornerShape(14.dp))
                        .padding(
                            horizontal = 12.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        Modifier.size(width = 3.dp, height = 16.dp)
                            .clip(CircleShape)
                            .background(stripTint)
                    )
                    Spacer(Modifier.width(9.dp))
                    Text(
                        state.contextHeadline,
                        color = if (kind ==
                            GullyCricketLogic.MatchState
                                .ContextKind.RESULT
                        ) gold else ink,
                        fontFamily = IslandFont,
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.Bold,
                        style = TextStyle(
                            fontFeatureSettings = "tnum"),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    state.contextDetail?.let { detail ->
                        Spacer(Modifier.width(8.dp))
                        val detailTint = when (
                            state.chasePressure
                        ) {
                            GullyCricketLogic.MatchState
                                .ChasePressure.STEEP -> red
                            GullyCricketLogic.MatchState
                                .ChasePressure.TENSE -> amber
                            GullyCricketLogic.MatchState
                                .ChasePressure.CALM -> limeStrong
                            null -> stripTint
                        }
                        Box(
                            Modifier.clip(CircleShape)
                                .background(
                                    detailTint.copy(alpha = 0.16f))
                                .border(
                                    1.dp,
                                    if (pureBlack)
                                        Color.Transparent
                                    else detailTint
                                        .copy(alpha = 0.4f),
                                    CircleShape)
                                .padding(
                                    horizontal = 9.dp,
                                    vertical = 3.dp)
                        ) {
                            Text(
                                detail,
                                color = detailTint,
                                fontFamily = IslandFont,
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.Bold,
                                style = TextStyle(
                                    fontFeatureSettings = "tnum"),
                                maxLines = 1, softWrap = false
                            )
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
                // Progress: overs used / chase completion.
                val progress by animateFloatAsState(
                    state.progressFraction,
                    spring(
                        dampingRatio = 0.86f, stiffness = 300f),
                    label = "gullyProgress")
                Box(
                    Modifier.fillMaxWidth().height(7.dp)
                        .clip(CircleShape)
                        .background(
                            Color.White.copy(alpha = 0.10f))
                ) {
                    if (progress > 0.001f) {
                        Box(
                            Modifier.fillMaxWidth(progress)
                                .fillMaxHeight()
                                .clip(CircleShape)
                                .background(
                                    Brush.horizontalGradient(
                                        listOf(limeStrong, gold)))
                        ) {
                            // Glowing tip rides the fill edge.
                            Box(
                                Modifier.align(Alignment.CenterEnd)
                                    .size(7.dp).clip(CircleShape)
                                    .background(Color.White)
                            )
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text(
                            "PARTNERSHIP",
                            color = muted, fontFamily = IslandFont,
                            fontSize = 9.5.sp,
                            fontWeight = FontWeight.Bold,
                            style = TextStyle(
                                letterSpacing = 1.4.sp),
                            maxLines = 1, softWrap = false
                        )
                        Row(
                            verticalAlignment =
                                Alignment.Bottom
                        ) {
                            Text(
                                "${cur.partnership.runs}",
                                color = ink,
                                fontFamily = IslandFont,
                                fontSize = 16.sp,
                                fontWeight = FontWeight.Bold,
                                style = TextStyle(
                                    fontFeatureSettings = "tnum",
                                    lineHeight = 17.sp),
                                maxLines = 1, softWrap = false
                            )
                            Spacer(Modifier.width(4.dp))
                            Text(
                                "off ${cur.partnership.balls}",
                                color = muted,
                                fontFamily = IslandFont,
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                style = TextStyle(
                                    fontFeatureSettings = "tnum"),
                                maxLines = 1, softWrap = false,
                                modifier = Modifier
                                    .padding(bottom = 1.dp)
                            )
                        }
                    }
                    Spacer(Modifier.weight(1f))
                    // This-over ball dots, colour-coded;
                    // empty legal slots stay dashed. The
                    // strip is capped in logic so an extras
                    // spree can never overflow the HUD.
                    Column(
                        horizontalAlignment = Alignment.End
                    ) {
                        Text(
                            "THIS OVER",
                            color = muted, fontFamily = IslandFont,
                            fontSize = 9.5.sp,
                            fontWeight = FontWeight.Bold,
                            style = TextStyle(
                                letterSpacing = 1.4.sp),
                            maxLines = 1, softWrap = false
                        )
                        Spacer(Modifier.height(3.dp))
                        Row(
                            horizontalArrangement =
                                Arrangement.spacedBy(5.dp),
                            verticalAlignment =
                                Alignment.CenterVertically
                        ) {
                            val strip = cur.overStrip()
                            strip.events.forEachIndexed { i, ev ->
                                GullyBallDot(
                                    ev, pureBlack,
                                    isLatest = i ==
                                        strip.events.lastIndex)
                            }
                            repeat(strip.emptySlots) {
                                Canvas(Modifier.size(27.dp)) {
                                    drawCircle(
                                        color = Color.White
                                            .copy(alpha = 0.24f),
                                        radius = size
                                            .minDimension / 2f - 1f,
                                        style = Stroke(
                                            width = 1.2f,
                                            pathEffect = PathEffect
                                                .dashPathEffect(
                                                    floatArrayOf(
                                                        4f, 4f))
                                        )
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // ---- play area: pad / hero CTA ----
            when {
                state.isMatchComplete -> {
                    // Labelled actions restored (v4.2.80
                    // removed the yellow Share hero as a
                    // "duplicate" instead of fixing its
                    // clipped label — owner rejected that).
                    // Share + New match are clear, labelled,
                    // height-floored buttons; nothing blank.
                    BoxWithConstraints(
                        Modifier.weight(1f).fillMaxWidth()
                            .clip(RoundedCornerShape(24.dp))
                            .background(
                                if (pureBlack) Color.Black
                                else gold.copy(alpha = 0.08f))
                            .border(
                                1.dp,
                                if (pureBlack) Color.Transparent
                                else gold.copy(alpha = 0.35f),
                                RoundedCornerShape(24.dp))
                            .padding(horizontal = 18.dp,
                                vertical = 14.dp)
                    ) {
                        val compact = maxHeight < 285.dp
                        Column(
                            Modifier.fillMaxSize(),
                            horizontalAlignment =
                                Alignment.CenterHorizontally,
                            verticalArrangement =
                                Arrangement.Center
                        ) {
                            val trophyPop = remember {
                                Animatable(0.6f)
                            }
                            LaunchedEffect(Unit) {
                                trophyPop.animateTo(
                                    1f,
                                    spring(
                                        dampingRatio = 0.45f,
                                        stiffness = 260f))
                            }
                            Box(
                                Modifier.size(
                                    if (compact) 36.dp
                                    else 76.dp)
                                    .graphicsLayer {
                                        scaleX = trophyPop.value
                                        scaleY = trophyPop.value
                                    }
                                    .clip(CircleShape)
                                    .background(
                                        gold.copy(alpha = 0.14f))
                                    .border(
                                        1.dp,
                                        if (pureBlack)
                                            Color.Transparent
                                        else gold.copy(
                                            alpha = 0.45f),
                                        CircleShape),
                                contentAlignment =
                                    Alignment.Center
                            ) {
                                GlyphIcon(
                                    Glyph.TROPHY, gold,
                                    if (compact) 20.dp
                                    else 40.dp)
                            }
                            Spacer(Modifier.height(
                                if (compact) 6.dp else 12.dp))
                            Text(
                                state.resultText
                                    ?: "Match complete",
                                color = gold,
                                style = islandButtonTextStyle(
                                    if (compact) 16f else 22f),
                                textAlign = TextAlign.Center,
                                maxLines = 2
                            )
                            Spacer(Modifier.height(4.dp))
                            Text(
                                state.innings.joinToString(
                                    "  ·  ") {
                                    "${it.battingTeam} " +
                                        "${it.runs}/${it.wickets}"
                                },
                                color = muted,
                                style = islandButtonTextStyle(
                                    if (compact) 11.5f else 13f,
                                    FontWeight.Medium),
                                textAlign = TextAlign.Center,
                                maxLines = 2
                            )
                            Spacer(Modifier.height(
                                if (compact) 8.dp else 16.dp))
                            if (compact) {
                                // Short HUD: actions side by
                                // side so both labels always
                                // fit — never squeezed blank.
                                Row(
                                    Modifier.fillMaxWidth(),
                                    horizontalArrangement =
                                        Arrangement.spacedBy(8.dp),
                                    verticalAlignment =
                                        Alignment.CenterVertically
                                ) {
                                    GullyHeroButton(
                                        "Share scorecard",
                                        gold, Color(0xFF2A1E00),
                                        Modifier.weight(1.25f),
                                        minHeightDp = 48
                                    ) {
                                        onShare(
                                            GullyCricketLogic
                                                .scorecardText(
                                                    state))
                                    }
                                    GullyGhostPill(
                                        "New match", pureBlack,
                                        Modifier.weight(1f)
                                            .height(48.dp)
                                    ) { confirmReset = true }
                                }
                            } else {
                                GullyHeroButton(
                                    "Share scorecard",
                                    gold, Color(0xFF2A1E00),
                                    Modifier.fillMaxWidth()
                                ) {
                                    onShare(
                                        GullyCricketLogic
                                            .scorecardText(state))
                                }
                                Spacer(Modifier.height(8.dp))
                                GullyGhostPill(
                                    "New match", pureBlack,
                                    Modifier.fillMaxWidth()
                                        .height(46.dp)
                                ) { confirmReset = true }
                            }
                        }
                    }
                }
                state.isInningsComplete() -> {
                    // Adaptive: on a short HUD the target
                    // numeral shrinks FIRST so the hero
                    // button (last child) is never squeezed
                    // into a blank pill again.
                    BoxWithConstraints(
                        Modifier.weight(1f).fillMaxWidth()
                            .clip(RoundedCornerShape(24.dp))
                            .background(
                                if (pureBlack) Color.Black
                                else glass)
                            .border(
                                1.dp, glassBorder,
                                RoundedCornerShape(24.dp))
                            .padding(horizontal = 18.dp,
                                vertical = 14.dp)
                    ) {
                        val compact = maxHeight < 250.dp
                        val tiny = maxHeight < 215.dp
                        Column(
                            Modifier.fillMaxSize(),
                            horizontalAlignment =
                                Alignment.CenterHorizontally,
                            verticalArrangement =
                                Arrangement.Center
                        ) {
                            Text(
                                "INNINGS COMPLETE",
                                color = muted,
                                style = islandButtonTextStyle(
                                    if (tiny) 10f else 11f).copy(
                                    letterSpacing = 2.sp),
                                maxLines = 1, softWrap = false
                            )
                            Spacer(Modifier.height(
                                if (compact) 4.dp else 8.dp))
                            val targetPop = remember {
                                Animatable(0.7f)
                            }
                            LaunchedEffect(Unit) {
                                targetPop.animateTo(
                                    1f,
                                    spring(
                                        dampingRatio = 0.5f,
                                        stiffness = 300f))
                            }
                            Text(
                                "${cur.runs + 1}",
                                color = gold,
                                style = islandButtonTextStyle(
                                    when {
                                        tiny -> 34f
                                        compact -> 44f
                                        else -> 60f
                                    })
                                    .copy(
                                        fontFeatureSettings =
                                            "tnum"),
                                maxLines = 1, softWrap = false,
                                modifier = Modifier
                                    .graphicsLayer {
                                        scaleX = targetPop.value
                                        scaleY = targetPop.value
                                    }
                            )
                            Spacer(Modifier.height(4.dp))
                            Text(
                                "${state.teamB} need " +
                                    "${cur.runs + 1} to win",
                                color = lime,
                                style = islandButtonTextStyle(
                                    if (tiny) 13.5f else 15f,
                                    FontWeight.SemiBold)
                                    .copy(
                                        fontFeatureSettings =
                                            "tnum"),
                                textAlign = TextAlign.Center,
                                maxLines = 2
                            )
                            Spacer(Modifier.height(
                                if (tiny) 8.dp
                                else if (compact) 12.dp
                                else 16.dp))
                            GullyHeroButton(
                                "Start ${state.teamB} innings",
                                limeStrong, Color(0xFF0B2A12),
                                Modifier.fillMaxWidth()
                            ) { onNextInnings() }
                        }
                    }
                }
                else -> {
                    // Run pad 3x2, weight-fills the HUD.
                    Column(
                        Modifier.weight(1f),
                        verticalArrangement =
                            Arrangement.spacedBy(8.dp)
                    ) {
                        listOf(
                            listOf(0, 1, 2),
                            listOf(3, 4, 6)
                        ).forEach { rowRuns ->
                            Row(
                                Modifier.weight(1f)
                                    .fillMaxWidth(),
                                horizontalArrangement =
                                    Arrangement.spacedBy(8.dp)
                            ) {
                                rowRuns.forEach { r ->
                                    GullyRunCell(
                                        runs = r,
                                        pureBlack = pureBlack,
                                        modifier = Modifier
                                            .weight(1f)
                                            .fillMaxHeight(),
                                        onTap = {
                                            onEvent(
                                                GullyCricketLogic
                                                    .ball(r))
                                        },
                                        onLongPress =
                                            if (r == 4) {
                                                {
                                                    onEvent(
                                                        GullyCricketLogic
                                                            .ball(5))
                                                }
                                            } else null
                                    )
                                }
                            }
                        }
                    }
                    // Extras / stepper morph.
                    if (stepperExtra == null) {
                        Row(
                            Modifier.fillMaxWidth()
                                .height(50.dp),
                            horizontalArrangement =
                                Arrangement.spacedBy(8.dp)
                        ) {
                            GullyExtraPill(
                                "Wicket", red, pureBlack,
                                Modifier.weight(1f)
                                    .fillMaxHeight(),
                                strong = true,
                                onTap = {
                                    onEvent(
                                        GullyCricketLogic
                                            .wicket())
                                },
                                onLongPress = null
                            )
                            GullyExtraPill(
                                "Wide", sky, pureBlack,
                                Modifier.weight(1f)
                                    .fillMaxHeight(),
                                onTap = {
                                    onEvent(
                                        GullyCricketLogic.wide(rules = state.rules))
                                },
                                onLongPress = {
                                    stepperExtra =
                                        GullyCricketLogic
                                            .Extra.WIDE
                                    stepperRuns = 0
                                }
                            )
                            GullyExtraPill(
                                "No-ball", amber, pureBlack,
                                Modifier.weight(1f)
                                    .fillMaxHeight(),
                                onTap = {
                                    onEvent(
                                        GullyCricketLogic
                                            .noBall(rules = state.rules))
                                },
                                onLongPress = {
                                    stepperExtra =
                                        GullyCricketLogic
                                            .Extra.NO_BALL
                                    stepperRuns = 0
                                }
                            )
                        }
                    } else {
                        val extra = stepperExtra!!
                        val accent = if (extra ==
                            GullyCricketLogic.Extra.WIDE
                        ) sky else amber
                        // Morph in with a spring, not a cut.
                        val morph = remember(extra) {
                            Animatable(0f)
                        }
                        LaunchedEffect(extra) {
                            morph.animateTo(
                                1f,
                                spring(
                                    dampingRatio = 0.7f,
                                    stiffness = 420f))
                        }
                        Row(
                            Modifier.fillMaxWidth()
                                .height(50.dp)
                                .graphicsLayer {
                                    alpha = morph.value
                                    val sc = 0.96f +
                                        0.04f * morph.value
                                    scaleX = sc; scaleY = sc
                                }
                                .clip(RoundedCornerShape(26.dp))
                                .background(
                                    accent.copy(alpha = 0.14f))
                                .border(
                                    1.dp,
                                    if (pureBlack)
                                        Color.Transparent
                                    else accent.copy(alpha = 0.45f),
                                    RoundedCornerShape(26.dp))
                                .padding(horizontal = 8.dp),
                            verticalAlignment =
                                Alignment.CenterVertically
                        ) {
                            Text(
                                if (extra ==
                                    GullyCricketLogic.Extra.WIDE
                                ) "Wide +" else "No-ball +",
                                color = accent,
                                fontFamily = IslandFont,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1, softWrap = false
                            )
                            Spacer(Modifier.weight(1f))
                            GullyStepButton("−", accent) {
                                stepperRuns = (stepperRuns - 1)
                                    .coerceAtLeast(0)
                            }
                            Text(
                                "$stepperRuns",
                                color = ink,
                                fontFamily = IslandFont,
                                fontSize = 18.sp,
                                fontWeight = FontWeight.Bold,
                                style = TextStyle(
                                    fontFeatureSettings = "tnum"),
                                textAlign = TextAlign.Center,
                                modifier = Modifier.width(36.dp)
                            )
                            GullyStepButton("+", accent) {
                                stepperRuns = (stepperRuns + 1)
                                    .coerceAtMost(6)
                            }
                            Spacer(Modifier.width(8.dp))
                            Box(
                                Modifier.clip(CircleShape)
                                    .background(accent)
                                    .clickable {
                                        onEvent(
                                            if (extra ==
                                                GullyCricketLogic
                                                    .Extra.WIDE
                                            ) GullyCricketLogic
                                                .wide(stepperRuns, state.rules)
                                            else GullyCricketLogic
                                                .noBall(stepperRuns, rules = state.rules))
                                        stepperExtra = null
                                    }
                                    .padding(
                                        horizontal = 16.dp,
                                        vertical = 9.dp)
                            ) {
                                Text(
                                    "Done",
                                    color = Color(0xFF101418),
                                    style = islandButtonTextStyle(
                                        13.5f),
                                    maxLines = 1, softWrap = false
                                )
                            }
                            Spacer(Modifier.width(4.dp))
                            Box(
                                Modifier.size(36.dp)
                                    .clip(CircleShape)
                                    .clickable {
                                        stepperExtra = null
                                    },
                                contentAlignment =
                                    Alignment.Center
                            ) {
                                GlyphIcon(
                                    Glyph.CLOSE, muted, 16.dp)
                            }
                        }
                    }
                }
            }

            // ---- footer ghost pills ----
            Row(
                Modifier.fillMaxWidth().height(44.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                GullyGhostPill(
                    "Undo", pureBlack,
                    Modifier.weight(1f).fillMaxHeight()
                ) { onUndo() }
                GullyGhostPill(
                    "Share", pureBlack,
                    Modifier.weight(1f).fillMaxHeight()
                ) {
                    onShare(
                        GullyCricketLogic.scorecardText(state))
                }
                GullyGhostPill(
                    "New match", pureBlack,
                    Modifier.weight(1f).fillMaxHeight()
                ) { confirmReset = true }
            }
        }

        // Celebration overlay: draw-only, input passes
        // through (no pointerInput on this layer).
        celebration?.let { ev ->
            GullyCelebration(ev)
        }

        if (showRules) {
            GullyRulesSheet(
                state = state,
                pureBlack = pureBlack,
                onClose = { showRules = false },
                onApply = { rules, a, b ->
                    showRules = false
                    onRulesChanged(rules, a, b)
                })
        }

        // New-match confirm: readable popup, cross dismiss
        // (owner rule: important = popup, never toast).
        if (confirmReset) {
            Box(
                Modifier.fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.62f))
                    .clickable { confirmReset = false },
                contentAlignment = Alignment.Center
            ) {
                val popupPop = remember { Animatable(0f) }
                LaunchedEffect(Unit) {
                    popupPop.animateTo(
                        1f,
                        spring(
                            dampingRatio = 0.72f,
                            stiffness = 420f))
                }
                Column(
                    Modifier.padding(horizontal = 28.dp)
                        .fillMaxWidth()
                        .graphicsLayer {
                            alpha = popupPop.value
                            val sc = 0.92f + 0.08f * popupPop.value
                            scaleX = sc; scaleY = sc
                        }
                        .clip(RoundedCornerShape(26.dp))
                        .background(
                            if (pureBlack) Color.Black
                            else Color(0xFF0A2417))
                        .border(
                            1.dp, glassBorder,
                            RoundedCornerShape(26.dp))
                        .clickable { }
                        .padding(20.dp)
                ) {
                    Row(
                        verticalAlignment =
                            Alignment.CenterVertically
                    ) {
                        Text(
                            "New match?",
                            color = ink, fontFamily = IslandFont,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.weight(1f)
                        )
                        Box(
                            Modifier.size(34.dp)
                                .clip(CircleShape)
                                .background(
                                    Color.White
                                        .copy(alpha = 0.08f))
                                .clickable {
                                    confirmReset = false
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            GlyphIcon(Glyph.CLOSE, ink, 15.dp)
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "This scorecard will be cleared.",
                        color = muted, fontFamily = IslandFont,
                        fontSize = 13.5.sp
                    )
                    Spacer(Modifier.height(16.dp))
                    Row(
                        horizontalArrangement =
                            Arrangement.spacedBy(8.dp)
                    ) {
                        GullyGhostPill(
                            "Keep playing", pureBlack,
                            Modifier.weight(1f).height(46.dp)
                        ) { confirmReset = false }
                        Box(
                            Modifier.weight(1f).height(46.dp)
                                .clip(CircleShape)
                                .background(red)
                                .clickable {
                                    confirmReset = false
                                    stepperExtra = null
                                    onReset()
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                "New match",
                                color = Color.White,
                                style = islandButtonTextStyle(
                                    14f),
                                maxLines = 1, softWrap = false
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun GullyBallDot(
    ev: GullyCricketLogic.BallEvent,
    pureBlack: Boolean,
    isLatest: Boolean = false
) {
    val (bg, fg) = when {
        ev.wicket -> Color(0xFFFF453A) to Color.White
        ev.extra == GullyCricketLogic.Extra.WIDE ->
            Color(0xFF64D2FF) to Color(0xFF06283A)
        ev.extra == GullyCricketLogic.Extra.NO_BALL ->
            Color(0xFFFFB340) to Color(0xFF332000)
        ev.runs == 4 ->
            Color(0xFF7DE85A) to Color(0xFF0B2A12)
        ev.runs == 6 ->
            Color(0xFFFFD60A) to Color(0xFF2A1E00)
        ev.runs == 0 ->
            Color.White.copy(alpha = 0.14f) to
                Color.White.copy(alpha = 0.75f)
        else -> Color.White.copy(alpha = 0.88f) to
            Color(0xFF0B2417)
    }
    // The newest ball springs in and keeps a bright ring
    // so the eye lands on "just bowled" instantly.
    val pop = remember(ev, isLatest) {
        Animatable(if (isLatest) 0.3f else 1f)
    }
    LaunchedEffect(ev, isLatest) {
        if (isLatest) {
            pop.animateTo(
                1f,
                spring(dampingRatio = 0.45f, stiffness = 480f))
        } else pop.snapTo(1f)
    }
    Box(
        Modifier.size(27.dp)
            .graphicsLayer {
                val sc = pop.value *
                    if (isLatest) 1.1f else 1f
                scaleX = sc; scaleY = sc
            }
            .clip(CircleShape)
            .background(bg)
            .border(
                if (isLatest) 1.5.dp else 1.dp,
                when {
                    pureBlack && !isLatest -> Color.Transparent
                    isLatest -> Color.White.copy(alpha = 0.85f)
                    else -> Color.White.copy(alpha = 0.18f)
                },
                CircleShape),
        contentAlignment = Alignment.Center
    ) {
        Text(
            ev.label,
            color = fg, fontFamily = IslandFont,
            fontSize = if (ev.label.length > 2) 9.sp else 11.sp,
            fontWeight = FontWeight.Bold,
            style = TextStyle(fontFeatureSettings = "tnum"),
            maxLines = 1, softWrap = false
        )
    }
}

@Composable
private fun GullyRunCell(
    runs: Int,
    pureBlack: Boolean,
    modifier: Modifier = Modifier,
    onTap: () -> Unit,
    onLongPress: (() -> Unit)?
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        if (pressed) 0.92f else 1f,
        spring(dampingRatio = 0.5f, stiffness = 520f),
        label = "gullyCellScale")
    // Press glow: the glass lights up under the thumb.
    val glow by animateFloatAsState(
        if (pressed) 1f else 0f,
        spring(dampingRatio = 0.8f, stiffness = 600f),
        label = "gullyCellGlow")
    val boundary = runs == 4 || runs == 6
    val tint = when (runs) {
        4 -> Color(0xFF7DE85A)
        6 -> Color(0xFFFFD60A)
        else -> Color.White
    }
    val bgAlpha = when {
        boundary -> 0.17f
        runs == 0 -> 0.045f
        else -> 0.075f
    } + 0.14f * glow
    val caption = when (runs) {
        0 -> "DOT"
        1 -> "SINGLE"
        2 -> "DOUBLE"
        3 -> "TRIPLE"
        4 -> "FOUR · HOLD 5"
        else -> "SIX"
    }
    // Height-aware: on a short HUD (small phone, cricket
    // floor height) the caption drops and the numeral
    // shrinks instead of clipping inside the cell.
    BoxWithConstraints(
        modifier.graphicsLayer {
                scaleX = scale; scaleY = scale
            }
            .clip(RoundedCornerShape(24.dp))
            .background(
                if (pureBlack) Brush.verticalGradient(
                    listOf(Color.Black, Color.Black))
                else Brush.verticalGradient(
                    listOf(
                        tint.copy(alpha = bgAlpha + 0.07f),
                        tint.copy(alpha = bgAlpha * 0.55f)
                    )
                )
            )
            .border(
                1.dp,
                if (pureBlack) Brush.verticalGradient(
                    listOf(Color.Transparent, Color.Transparent))
                else Brush.verticalGradient(
                    listOf(
                        tint.copy(
                            alpha = (if (boundary) 0.55f
                                else 0.26f) + 0.3f * glow),
                        tint.copy(
                            alpha = if (boundary) 0.18f
                                else 0.07f)
                    )
                ),
                RoundedCornerShape(24.dp))
            .combinedClickable(
                interactionSource = interaction,
                indication = null,
                onClick = onTap,
                onLongClick = onLongPress
            )
            .semantics {
                contentDescription = "$runs runs" +
                    if (runs == 4) ", long press for 5" else ""
            },
        contentAlignment = Alignment.Center
    ) {
        val roomy = maxHeight >= 58.dp
        Column(
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                "$runs",
                color = if (boundary) tint else Color.White,
                fontFamily = IslandFont,
                fontSize = if (roomy) 36.sp else 30.sp,
                fontWeight = FontWeight.Bold,
                style = TextStyle(
                    fontFeatureSettings = "tnum",
                    lineHeight = if (roomy) 38.sp else 32.sp),
                maxLines = 1, softWrap = false
            )
            if (roomy) {
                Spacer(Modifier.height(2.dp))
                Text(
                    caption,
                    color = if (boundary)
                        tint.copy(alpha = 0.8f)
                    else Color.White.copy(alpha = 0.45f),
                    fontFamily = IslandFont, fontSize = 9.sp,
                    fontWeight = FontWeight.Bold,
                    style = TextStyle(letterSpacing = 1.6.sp),
                    maxLines = 1, softWrap = false
                )
            }
        }
    }
}

@Composable
private fun GullyExtraPill(
    label: String,
    accent: Color,
    pureBlack: Boolean,
    modifier: Modifier = Modifier,
    strong: Boolean = false,
    onTap: () -> Unit,
    onLongPress: (() -> Unit)?
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        if (pressed) 0.94f else 1f,
        spring(dampingRatio = 0.5f, stiffness = 520f),
        label = "gullyExtraScale")
    val glow by animateFloatAsState(
        if (pressed) 1f else 0f,
        spring(dampingRatio = 0.8f, stiffness = 600f),
        label = "gullyExtraGlow")
    val baseAlpha = (if (strong) 0.24f else 0.13f) +
        0.16f * glow
    Box(
        modifier.graphicsLayer {
                scaleX = scale; scaleY = scale
            }
            .clip(CircleShape)
            .background(
                if (pureBlack) Brush.verticalGradient(
                    listOf(Color.Black, Color.Black))
                else Brush.verticalGradient(
                    listOf(
                        accent.copy(alpha = baseAlpha + 0.06f),
                        accent.copy(alpha = baseAlpha * 0.6f)
                    )
                )
            )
            .border(
                1.dp,
                if (pureBlack) Brush.verticalGradient(
                    listOf(Color.Transparent, Color.Transparent))
                else Brush.verticalGradient(
                    listOf(
                        accent.copy(alpha = 0.65f + 0.3f * glow),
                        accent.copy(alpha = 0.25f)
                    )
                ),
                CircleShape)
            .combinedClickable(
                interactionSource = interaction,
                indication = null,
                onClick = onTap,
                onLongClick = onLongPress
            )
            .semantics {
                contentDescription = label +
                    if (onLongPress != null)
                        ", long press for extra runs" else ""
            },
        contentAlignment = Alignment.Center
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically
        ) {
            // Ball-colour dot ties the pill to its dot in
            // the this-over strip.
            Box(
                Modifier.size(8.dp).clip(CircleShape)
                    .background(accent)
            )
            Spacer(Modifier.width(7.dp))
            Text(
                label, color = accent,
                style = islandButtonTextStyle(13.5f),
                maxLines = 1, softWrap = false,
                overflow = androidx.compose.ui.text.style
                    .TextOverflow.Ellipsis,
                modifier = Modifier.padding(
                    horizontal = 2.dp))
            if (onLongPress != null) {
                Spacer(Modifier.width(5.dp))
                Text(
                    "+",
                    color = accent.copy(alpha = 0.65f),
                    style = islandButtonTextStyle(13f),
                    maxLines = 1, softWrap = false
                )
            }
        }
    }
}

@Composable
private fun GullyGhostPill(
    label: String,
    pureBlack: Boolean,
    modifier: Modifier = Modifier,
    onTap: () -> Unit
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        if (pressed) 0.95f else 1f,
        spring(dampingRatio = 0.5f, stiffness = 520f),
        label = "gullyGhostScale")
    val glow by animateFloatAsState(
        if (pressed) 1f else 0f,
        spring(dampingRatio = 0.8f, stiffness = 600f),
        label = "gullyGhostGlow")
    Box(
        modifier.graphicsLayer {
                scaleX = scale; scaleY = scale
            }
            .clip(CircleShape)
            .background(
                if (pureBlack) Brush.verticalGradient(
                    listOf(Color.Black, Color.Black))
                else Brush.verticalGradient(
                    listOf(
                        Color.White.copy(
                            alpha = 0.09f + 0.1f * glow),
                        Color.White.copy(
                            alpha = 0.04f + 0.06f * glow)
                    )
                )
            )
            .border(
                1.dp,
                if (pureBlack) Brush.verticalGradient(
                    listOf(Color.Transparent, Color.Transparent))
                else Brush.verticalGradient(
                    listOf(
                        Color.White.copy(
                            alpha = 0.22f + 0.25f * glow),
                        Color.White.copy(alpha = 0.08f)
                    )
                ),
                CircleShape)
            .clickable(
                interactionSource = interaction,
                indication = null
            ) { onTap() },
        contentAlignment = Alignment.Center
    ) {
        Text(
            label,
            color = Color.White.copy(alpha = 0.92f),
            style = islandButtonTextStyle(
                12.5f, FontWeight.SemiBold),
            maxLines = 1, softWrap = false,
            overflow = androidx.compose.ui.text.style
                .TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 4.dp)
        )
    }
}

@Composable
private fun GullyHeroButton(
    label: String, bg: Color, fg: Color,
    modifier: Modifier = Modifier,
    minHeightDp: Int = 54,
    onTap: () -> Unit
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        if (pressed) 0.95f else 1f,
        spring(dampingRatio = 0.5f, stiffness = 520f),
        label = "gullyHeroScale")
    BoxWithConstraints(
        // heightIn floor: this pill is the last child of a
        // weight column; on a short HUD / large font scale
        // it was squeezed until the clip cut the label to
        // a blank button (owner 2026-12-28). The floor,
        // islandButtonTextStyle and the width-fitted label
        // size below make a blank hero button impossible:
        // the label always fits ONE line inside the pill
        // (a wrapped second line was the match-won blank).
        modifier.heightIn(min = minHeightDp.dp)
            .graphicsLayer {
                scaleX = scale; scaleY = scale
            }
            .clip(RoundedCornerShape(27.dp))
            .background(
                Brush.verticalGradient(
                    listOf(
                        bg,
                        bg.copy(alpha = 0.82f)
                    )
                )
            )
            .border(
                1.dp, Color.White.copy(alpha = 0.35f),
                RoundedCornerShape(27.dp))
            .clickable(
                interactionSource = interaction,
                indication = null
            ) { onTap() }
            .semantics { contentDescription = label }
            .padding(horizontal = 16.dp, vertical = 12.dp),
        contentAlignment = Alignment.Center
    ) {
        val fontScale = androidx.compose.ui.platform
            .LocalDensity.current.fontScale
        // ~0.54em average bold glyph; fit one line.
        val fittedSp = (
            (maxWidth.value - 32f) /
                (label.length.coerceAtLeast(1) * 0.54f *
                    fontScale)
            ).coerceIn(11f, 16f)
        Text(
            label, color = fg,
            style = islandButtonTextStyle(fittedSp),
            textAlign = androidx.compose.ui.text.style
                .TextAlign.Center,
            maxLines = 1, softWrap = false,
            overflow = androidx.compose.ui.text.style
                .TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun GullyStepButton(
    label: String, accent: Color, onTap: () -> Unit
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        if (pressed) 0.88f else 1f,
        spring(dampingRatio = 0.45f, stiffness = 560f),
        label = "gullyStepScale")
    Box(
        Modifier.size(38.dp)
            .graphicsLayer {
                scaleX = scale; scaleY = scale
            }
            .clip(CircleShape)
            .background(
                Color.White.copy(
                    alpha = if (pressed) 0.2f else 0.09f))
            .border(
                1.dp, accent.copy(alpha = 0.4f), CircleShape)
            .clickable(
                interactionSource = interaction,
                indication = null
            ) { onTap() },
        contentAlignment = Alignment.Center
    ) {
        Text(
            label, color = Color.White,
            style = islandButtonTextStyle(19f),
            maxLines = 1, softWrap = false
        )
    }
}


/** Lane rules settings (v4.2.80): gear sheet, steppers
 *  + toggles, no text walls. Team names apply at once;
 *  scoring rules apply to a fresh/next match so a live
 *  match is never corrupted. */
@Composable
private fun GullyRulesSheet(
    state: GullyCricketLogic.MatchState,
    pureBlack: Boolean,
    onClose: () -> Unit,
    onApply: (GullyCricketLogic.Rules, String, String) -> Unit
) {
    var rules by remember { mutableStateOf(state.rules) }
    var teamA by remember { mutableStateOf(state.teamA) }
    var teamB by remember { mutableStateOf(state.teamB) }
    val started = state.innings.any {
        it.events.isNotEmpty() } || state.isSecondInnings
    val ink = Color.White
    val muted = Color.White.copy(alpha = 0.62f)
    val lime = Color(0xFF7DE85A)
    Box(
        Modifier.fillMaxSize()
            .background(Color.Black.copy(alpha = 0.62f))
            .clickable { onClose() },
        contentAlignment = Alignment.BottomCenter
    ) {
        Column(
            Modifier.fillMaxWidth()
                .clip(RoundedCornerShape(26.dp))
                .background(
                    if (pureBlack) Color.Black
                    else Color(0xFF0A2417))
                .border(1.dp,
                    Color.White.copy(alpha = 0.14f),
                    RoundedCornerShape(26.dp))
                .clickable { }
                .padding(horizontal = 18.dp, vertical = 14.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Match rules", color = ink,
                    fontFamily = IslandFont, fontSize = 17.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f))
                Box(
                    Modifier.size(32.dp).clip(CircleShape)
                        .background(Color.White
                            .copy(alpha = 0.08f))
                        .clickable { onClose() }
                        .semantics {
                            contentDescription = "Close" },
                    contentAlignment = Alignment.Center
                ) { GlyphIcon(Glyph.CLOSE, ink, 15.dp) }
            }
            if (started) {
                Text("Rules apply to next match",
                    color = Color(0xFFFFD60A),
                    fontFamily = IslandFont, fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold)
            }
            Spacer(Modifier.height(8.dp))
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Row(horizontalArrangement =
                        Arrangement.spacedBy(8.dp)) {
                    GullyNameField(teamA, "Team A",
                        Modifier.weight(1f)) { teamA = it }
                    GullyNameField(teamB, "Team B",
                        Modifier.weight(1f)) { teamB = it }
                }
                GullyRuleStepper("Overs", rules.overs, 1, 20) {
                    rules = rules.copy(overs = it) }
                GullyRuleStepper("Balls per over",
                    rules.ballsPerOver, 3, 10) {
                    rules = rules.copy(ballsPerOver = it) }
                GullyRuleStepper("Players per team",
                    rules.playersPerTeam, 2, 11) {
                    rules = rules.copy(playersPerTeam = it) }
                GullyRuleStepper("Wide runs",
                    rules.wideRuns, 0, 3) {
                    rules = rules.copy(wideRuns = it) }
                GullyRuleToggle("Wide counts as ball",
                    rules.wideCountsBall) {
                    rules = rules.copy(wideCountsBall = it) }
                GullyRuleStepper("No-ball runs",
                    rules.noBallRuns, 0, 3) {
                    rules = rules.copy(noBallRuns = it) }
                GullyRuleToggle("No-ball counts as ball",
                    rules.noBallCountsBall) {
                    rules = rules.copy(
                        noBallCountsBall = it) }
                GullyRuleToggle("Last man standing",
                    rules.lastManStanding) {
                    rules = rules.copy(lastManStanding = it) }
            }
            Spacer(Modifier.height(12.dp))
            GullyHeroButton("Done", lime, Color(0xFF0B2A12),
                Modifier.fillMaxWidth()) {
                onApply(rules.sanitized(), teamA, teamB)
            }
        }
    }
}

@Composable
private fun GullyNameField(
    text: String, hint: String,
    modifier: Modifier = Modifier,
    onText: (String) -> Unit
) {
    val focus = rememberHudTextFocus("toolbox")
    var fieldValue by remember {
        mutableStateOf(
            TextFieldValue(text, TextRange(text.length)))
    }
    Box(
        modifier.clip(RoundedCornerShape(14.dp))
            .background(Color.Black.copy(alpha = 0.30f))
            .border(1.dp,
                if (focus.focused) Color(0xFF7DE85A)
                else Color.White.copy(alpha = 0.14f),
                RoundedCornerShape(14.dp))
            .hudFieldTap(focus, "gully-team-name")
            .padding(horizontal = 12.dp, vertical = 11.dp)
    ) {
        if (fieldValue.text.isEmpty()) {
            Text(hint,
                color = Color.White.copy(alpha = 0.45f),
                fontFamily = IslandFont, fontSize = 14.sp)
        }
        BasicTextField(
            value = fieldValue,
            onValueChange = {
                val clean = it.text.take(24)
                fieldValue = TextFieldValue(
                    clean, TextRange(clean.length))
                onText(clean)
            },
            singleLine = true,
            keyboardOptions = KeyboardOptions(
                capitalization =
                    KeyboardCapitalization.Words),
            textStyle = TextStyle(color = Color.White,
                fontFamily = IslandFont, fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold),
            cursorBrush = SolidColor(Color(0xFF7DE85A)),
            modifier = Modifier.fillMaxWidth()
                .hudFieldTap(focus, "gully-team-field")
                .focusRequester(focus.focusRequester)
                .onFocusChanged { focus.onFocusChanged(it) })
    }
}

@Composable
private fun GullyRuleStepper(
    label: String, value: Int, min: Int, max: Int,
    onChange: (Int) -> Unit
) {
    Row(
        Modifier.fillMaxWidth().height(46.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, color = Color.White,
            fontFamily = IslandFont, fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.weight(1f))
        GullyStepButton("−", Color(0xFF7DE85A)) {
            onChange((value - 1).coerceAtLeast(min)) }
        Text("$value", color = Color.White,
            fontFamily = IslandFont, fontSize = 16.sp,
            fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center,
            modifier = Modifier.width(38.dp))
        GullyStepButton("+", Color(0xFF7DE85A)) {
            onChange((value + 1).coerceAtMost(max)) }
    }
}

@Composable
private fun GullyRuleToggle(
    label: String, on: Boolean, onChange: (Boolean) -> Unit
) {
    Row(
        Modifier.fillMaxWidth().height(46.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, color = Color.White,
            fontFamily = IslandFont, fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.weight(1f))
        Box(
            Modifier.width(52.dp).height(30.dp)
                .clip(CircleShape)
                .background(
                    if (on) Color(0xFF7DE85A)
                    else Color.White.copy(alpha = 0.14f))
                .clickable { onChange(!on) }
                .semantics {
                    contentDescription =
                        "$label ${if (on) "on" else "off"}" }
                .padding(3.dp),
            contentAlignment = if (on) Alignment.CenterEnd
                else Alignment.CenterStart
        ) {
            Box(Modifier.size(24.dp).clip(CircleShape)
                .background(Color.White))
        }
    }
}

/** Boundary/wicket celebration. Draw-only overlay:
 *  no pointerInput, so the pad stays live underneath.
 *  The stamp springs in with overshoot, holds, then
 *  fades in the last third — never a linear dissolve. */
@Composable
private fun GullyCelebration(
    ev: GullyCricketLogic.BallEvent
) {
    val progress = remember(ev) { Animatable(0f) }
    val stamp = remember(ev) { Animatable(0.55f) }
    LaunchedEffect(ev) {
        progress.snapTo(0f)
        stamp.snapTo(0.55f)
        stamp.animateTo(
            1f,
            spring(dampingRatio = 0.42f, stiffness = 300f))
    }
    LaunchedEffect(ev) {
        progress.animateTo(1f, tween(1000))
    }
    val kind = GullyCricketLogic.celebrationFor(ev)
        ?: return
    val t = progress.value
    // Full strength through the hold, fade at the end.
    val fade = when {
        t < 0.62f -> 1f
        else -> (1f - (t - 0.62f) / 0.38f).coerceIn(0f, 1f)
    }
    val accent = when (kind) {
        GullyCricketLogic.Celebration.WICKET ->
            Color(0xFFFF453A)
        GullyCricketLogic.Celebration.SIX -> Color(0xFFFFD60A)
        GullyCricketLogic.Celebration.FOUR -> Color(0xFF7DE85A)
    }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        // Soft stadium glow behind the stamp.
        Canvas(Modifier.fillMaxSize()) {
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        accent.copy(alpha = 0.20f * fade),
                        Color.Transparent
                    ),
                    center = center,
                    radius = size.minDimension * 0.55f
                ),
                radius = size.minDimension * 0.55f,
                center = center
            )
        }
        when (kind) {
            GullyCricketLogic.Celebration.WICKET -> {
                Canvas(Modifier.fillMaxSize()) {
                    // Red vignette closing from the edges.
                    drawRect(
                        brush = Brush.radialGradient(
                            colors = listOf(
                                Color.Transparent,
                                accent.copy(alpha = 0.42f * fade)
                            ),
                            center = center,
                            radius = size.maxDimension * 0.72f
                        )
                    )
                }
                Column(
                    horizontalAlignment =
                        Alignment.CenterHorizontally,
                    modifier = Modifier.graphicsLayer {
                        scaleX = stamp.value
                        scaleY = stamp.value
                        // Stamp lands slightly askew, settles.
                        rotationZ = -5f * (1f - t)
                        alpha = fade
                    }
                ) {
                    Text(
                        "WICKET",
                        color = Color(0xFFFF6B61),
                        fontFamily = IslandFont, fontSize = 46.sp,
                        fontWeight = FontWeight.Bold,
                        style = TextStyle(letterSpacing = 4.sp)
                    )
                    Spacer(Modifier.height(4.dp))
                    Box(
                        Modifier.size(width = 120.dp, height = 3.dp)
                            .clip(CircleShape)
                            .background(accent)
                    )
                }
            }
            GullyCricketLogic.Celebration.SIX -> {
                // Gold confetti burst: rotating ribbons and
                // dots, deterministic pieces, real gravity.
                Canvas(Modifier.fillMaxSize()) {
                    val colours = listOf(
                        Color(0xFFFFD60A), Color(0xFF7DE85A),
                        Color.White, Color(0xFFFFB340))
                    val rnd = kotlin.random.Random(6)
                    repeat(52) { i ->
                        val angle = rnd.nextFloat() *
                            2f * Math.PI.toFloat()
                        val speed = 0.25f + rnd.nextFloat() * 0.75f
                        val spin = rnd.nextFloat() * 540f - 270f
                        val w = (3f + rnd.nextFloat() * 4f) * density
                        val dist = speed * t *
                            size.minDimension * 0.52f
                        val x = center.x +
                            kotlin.math.cos(angle) * dist
                        val y = center.y +
                            kotlin.math.sin(angle) * dist +
                            t * t * size.height * 0.18f
                        val colour = colours[i % colours.size]
                            .copy(alpha = fade)
                        if (i % 3 == 0) {
                            drawCircle(
                                colour, radius = w * 0.45f,
                                center = Offset(x, y))
                        } else {
                            rotate(spin * t, Offset(x, y)) {
                                drawRect(
                                    colour,
                                    topLeft = Offset(
                                        x - w / 2f, y - w / 4f),
                                    size = androidx.compose.ui
                                        .geometry.Size(w, w / 2f)
                                )
                            }
                        }
                    }
                }
                Text(
                    "6",
                    color = accent,
                    fontFamily = IslandFont, fontSize = 96.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.graphicsLayer {
                        scaleX = stamp.value
                        scaleY = stamp.value
                        alpha = fade
                    }
                )
            }
            GullyCricketLogic.Celebration.FOUR -> {
                Canvas(Modifier.fillMaxSize()) {
                    // Expanding rings + short boundary rays.
                    val r = size.minDimension *
                        (0.12f + 0.38f * t)
                    drawCircle(
                        accent.copy(alpha = 0.75f * fade),
                        radius = r, center = center,
                        style = Stroke(width = 5f * density)
                    )
                    drawCircle(
                        accent.copy(alpha = 0.30f * fade),
                        radius = r * 0.78f, center = center,
                        style = Stroke(width = 2.5f * density)
                    )
                    repeat(12) { i ->
                        val a = i * Math.PI.toFloat() / 6f
                        val inner = r * 1.06f
                        val outer = r * (1.16f + 0.1f * t)
                        drawLine(
                            accent.copy(alpha = 0.55f * fade),
                            start = Offset(
                                center.x +
                                    kotlin.math.cos(a) * inner,
                                center.y +
                                    kotlin.math.sin(a) * inner),
                            end = Offset(
                                center.x +
                                    kotlin.math.cos(a) * outer,
                                center.y +
                                    kotlin.math.sin(a) * outer),
                            strokeWidth = 3f * density,
                            cap = androidx.compose.ui.graphics
                                .StrokeCap.Round
                        )
                    }
                }
                Text(
                    "4",
                    color = Color(0xFFB6F09C),
                    fontFamily = IslandFont, fontSize = 96.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.graphicsLayer {
                        scaleX = stamp.value
                        scaleY = stamp.value
                        alpha = fade
                    }
                )
            }
        }
    }
}


// ------------------------------------------------------------------
// Lucky Draw picker (legacy logic; UI superseded by DecisionHelper)
// ------------------------------------------------------------------

object LuckyDrawLogic {

    const val MAX_NAMES = 200

    /** Parse names from lines/commas/semicolons. Trims,
     *  drops blanks, dedupes case-insensitively keeping the
     *  first spelling, caps at [MAX_NAMES]. */
    fun parseNames(text: String): List<String> {
        val seen = mutableSetOf<String>()
        val out = mutableListOf<String>()
        for (raw in text.split(Regex("[\\n,;]+"))) {
            val name = raw.trim()
            if (name.isEmpty()) continue
            if (!seen.add(name.lowercase())) continue
            out += name
            if (out.size >= MAX_NAMES) break
        }
        return out
    }

    /** Fair uniform pick; null if no names. Inject a seeded
     *  [Random] in tests. */
    fun pick(
        names: List<String>, random: Random = Random.Default
    ): String? =
        if (names.isEmpty()) null
        else names[random.nextInt(names.size)]

    /** Draw-without-replacement session: winners are removed
     *  from [remaining] until [reset]. Immutable. */
    data class Session(
        val all: List<String>,
        val remaining: List<String> = all,
        val winners: List<String> = emptyList()
    ) {
        val isExhausted: Boolean get() = remaining.isEmpty()
        val lastWinner: String? get() = winners.lastOrNull()
    }

    fun newSession(names: List<String>) = Session(names)

    /** Returns (newSession, winner?) — winner null when the
     *  pool is exhausted or empty. */
    fun draw(
        session: Session, random: Random = Random.Default
    ): Pair<Session, String?> {
        val winner = pick(session.remaining, random)
            ?: return session to null
        return session.copy(
            remaining = session.remaining - winner,
            winners = session.winners + winner
        ) to winner
    }

    fun reset(session: Session): Session =
        Session(session.all)
}


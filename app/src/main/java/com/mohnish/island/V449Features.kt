package com.mohnish.island

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

/**
 * v4.2.49 workstream D: Swipe Carousel + Moment Celebrations +
 * Share Shelf 2.0 / Scheduled Pins + What's New popup.
 *
 * Self-contained on purpose: the coordinator wires this into
 * IslandState / Prefs / the notification pipeline. Nothing here
 * reads or writes prefs, posts notifications, or touches
 * IslandState directly — every decision is a pure function of
 * its inputs so it is unit-testable without a phone.
 *
 * Locked rules honoured:
 *  - Carousel only changes WHICH live alert is shown; it never
 *    dismisses, auto-hides, or resurrects anything. Live-alert
 *    dismiss stays two-step (reveal, then Dismiss); a
 *    non-dismissible alert can only session-hide.
 *  - Newest live alert takes the collapsed pill (unless the
 *    user is actively browsing the carousel).
 *  - Important popup look: black glass, cross (X) dismiss,
 *    scrim tap does not lose the message, minimal text.
 *  - No INTERNET, no new permission, original confetti code.
 */

// ---------------------------------------------------------------------------
// 1. Swipe Carousel — pure logic
// ---------------------------------------------------------------------------

object CarouselLogic {

    /** Swipe left = next (older), swipe right = previous
     *  (newer). Matches PillRotation's +1 / -1 convention. */
    enum class SwipeDirection(val step: Int) {
        LEFT(+1), RIGHT(-1), NONE(0)
    }

    enum class EntryKind { LIVE_ALERT, NOTIFICATION }

    /**
     * One carousel entry. [arrivedAtMs] is when the alert
     * first arrived (not last update), so a chatty live alert
     * cannot keep stealing the front of the queue.
     * [dismissible] false = ongoing/non-dismissible: carousel
     * and dismiss gestures may only session-hide it.
     */
    data class Entry(
        val id: String,
        val arrivedAtMs: Long,
        val kind: EntryKind = EntryKind.LIVE_ALERT,
        val dismissible: Boolean = true
    )

    /** Drag (dp) that commits a cycle on release. The pill is
     *  136dp wide; 36dp is a deliberate swipe, not a tap wobble. */
    const val DISTANCE_THRESHOLD_DP = 36f

    /** Fling speed (dp/s) that commits even on a short drag. */
    const val FLING_VELOCITY_DP_PER_SEC = 350f

    /** A fling still needs this much travel in its direction,
     *  so a jittery release cannot cycle the pill. */
    const val FLING_MIN_DRAG_DP = 10f

    /** Horizontal must dominate vertical by this factor, else
     *  the gesture belongs to expand / dismiss, not carousel. */
    const val HORIZONTAL_DOMINANCE = 1.2f

    /** Newest first. Ties keep input order (stable), so two
     *  alerts in the same millisecond never swap places. */
    fun ordered(entries: List<Entry>): List<Entry> =
        entries.withIndex()
            .sortedWith(
                compareByDescending<IndexedValue<Entry>> {
                    it.value.arrivedAtMs
                }.thenBy { it.index }
            )
            .map { it.value }

    fun orderedIds(entries: List<Entry>): List<String> =
        ordered(entries).map { it.id }

    fun canCycle(entryCount: Int): Boolean = entryCount > 1

    /**
     * Index after one [direction] step in a newest-first list
     * of [size], wrapping at both ends: swipe left past the
     * oldest lands back on the newest, and vice versa.
     * Empty -> -1. Single entry -> 0. A stale [currentIndex]
     * (entry removed mid-gesture) re-enters at the newest for
     * LEFT and the oldest for RIGHT instead of crashing.
     */
    fun nextIndex(
        currentIndex: Int,
        size: Int,
        direction: SwipeDirection
    ): Int {
        if (size <= 0) return -1
        if (size == 1 || direction == SwipeDirection.NONE) {
            return currentIndex.coerceIn(0, size - 1)
        }
        if (currentIndex !in 0 until size) {
            return if (direction == SwipeDirection.LEFT) 0
            else size - 1
        }
        return (currentIndex + direction.step).mod(size)
    }

    /** Id after one swipe, or null when there is nothing to
     *  show. Unknown [currentId] enters at newest (LEFT) or
     *  oldest (RIGHT), same as [nextIndex]. */
    fun nextId(
        entries: List<Entry>,
        currentId: String?,
        direction: SwipeDirection
    ): String? {
        val ids = orderedIds(entries)
        if (ids.isEmpty()) return null
        val idx = ids.indexOf(currentId)
        if (idx < 0 && direction == SwipeDirection.NONE) {
            return ids.first()
        }
        val next = nextIndex(idx, ids.size, direction)
        return ids.getOrNull(next)
    }

    /** Position of [currentId] for the dot indicator.
     *  Unknown id -> 0 (newest); empty -> -1. */
    fun indexOf(entries: List<Entry>, currentId: String?): Int {
        val ids = orderedIds(entries)
        if (ids.isEmpty()) return -1
        val idx = ids.indexOf(currentId)
        return if (idx < 0) 0 else idx
    }

    /**
     * Decide a finished drag. Inputs in dp / dp-per-second
     * (coordinator divides px by density).
     *
     *  - Vertical-dominant drags are not carousel swipes.
     *  - Past [DISTANCE_THRESHOLD_DP] horizontally: cycle.
     *  - Short but fast fling with matching drag direction:
     *    cycle.
     *  - A strong fling AGAINST the drag cancels it (the user
     *    dragged left, then flicked back right to stay) —
     *    unless the drag already travelled twice the
     *    threshold, where the drag wins.
     */
    fun decideSwipe(
        dragXDp: Float,
        dragYDp: Float,
        velocityXDpPerSec: Float,
        velocityYDpPerSec: Float
    ): SwipeDirection {
        if (abs(dragXDp) < abs(dragYDp) * HORIZONTAL_DOMINANCE) {
            return SwipeDirection.NONE
        }
        val dragDir = when {
            dragXDp <= -FLING_MIN_DRAG_DP -> SwipeDirection.LEFT
            dragXDp >= FLING_MIN_DRAG_DP -> SwipeDirection.RIGHT
            else -> SwipeDirection.NONE
        }
        val flingDir = when {
            velocityXDpPerSec <= -FLING_VELOCITY_DP_PER_SEC &&
                abs(velocityXDpPerSec) >=
                abs(velocityYDpPerSec) * HORIZONTAL_DOMINANCE ->
                SwipeDirection.LEFT
            velocityXDpPerSec >= FLING_VELOCITY_DP_PER_SEC &&
                abs(velocityXDpPerSec) >=
                abs(velocityYDpPerSec) * HORIZONTAL_DOMINANCE ->
                SwipeDirection.RIGHT
            else -> SwipeDirection.NONE
        }
        if (flingDir != SwipeDirection.NONE &&
            dragDir != SwipeDirection.NONE &&
            flingDir != dragDir &&
            abs(dragXDp) < DISTANCE_THRESHOLD_DP * 2f
        ) {
            return SwipeDirection.NONE
        }
        if (abs(dragXDp) >= DISTANCE_THRESHOLD_DP &&
            dragDir != SwipeDirection.NONE
        ) {
            return dragDir
        }
        if (flingDir != SwipeDirection.NONE &&
            flingDir == dragDir
        ) {
            return flingDir
        }
        return SwipeDirection.NONE
    }

    /** Horizontal-only convenience for callers that already
     *  axis-locked the gesture. */
    fun decideSwipe(
        dragXDp: Float,
        velocityXDpPerSec: Float
    ): SwipeDirection = decideSwipe(
        dragXDp, 0f, velocityXDpPerSec, 0f
    )

    /**
     * Which id to show when [newId] just arrived. Locked rule:
     * the newest live alert takes the collapsed pill. The one
     * exception is [carouselActive] — the user is mid-browse —
     * where yanking the pill away would lose their place; the
     * coordinator re-applies the newest when browsing ends.
     */
    fun idOnNewArrival(
        entries: List<Entry>,
        currentId: String?,
        newId: String,
        carouselActive: Boolean = false
    ): String? {
        val ids = orderedIds(entries)
        if (ids.isEmpty()) return null
        if (carouselActive && currentId in ids) return currentId
        return if (newId in ids) newId else ids.first()
    }

    /**
     * Where to land after [removedId] is dismissed/expires.
     * Next older neighbour first (reading order), else the
     * newer neighbour — deliberately NO wrap here: dismissing
     * the oldest alert should not teleport to the newest.
     * Null when nothing remains. [orderedIdsBefore] is the
     * newest-first order captured before removal.
     */
    fun idAfterRemoval(
        orderedIdsBefore: List<String>,
        removedId: String,
        remainingIds: Collection<String>
    ): String? {
        val remaining = remainingIds.toSet()
        if (remaining.isEmpty()) return null
        val idx = orderedIdsBefore.indexOf(removedId)
        if (idx < 0) {
            return orderedIdsBefore.firstOrNull { it in remaining }
                ?: remaining.first()
        }
        for (i in idx + 1 until orderedIdsBefore.size) {
            if (orderedIdsBefore[i] in remaining) {
                return orderedIdsBefore[i]
            }
        }
        for (i in idx - 1 downTo 0) {
            if (orderedIdsBefore[i] in remaining) {
                return orderedIdsBefore[i]
            }
        }
        return remaining.first()
    }

    enum class DismissAction {
        /** Nothing happens (e.g. carousel swipe itself). */
        NONE,
        /** First step of the live-alert two-step: reveal the
         *  Dismiss control, alert stays. */
        REVEAL_DISMISS,
        /** Actually dismiss (notification, or live alert whose
         *  Dismiss was already revealed and tapped). */
        DISMISS,
        /** Non-dismissible: hide from the island for this
         *  session only; the alert itself lives on. */
        SESSION_HIDE
    }

    /**
     * Dismiss rules, preserved exactly: a carousel swipe never
     * dismisses ([DismissAction.NONE] — callers pass
     * [viaCarouselSwipe] true); a live alert needs reveal
     * first; a non-dismissible alert can only session-hide,
     * revealed or not.
     */
    fun dismissAction(
        entry: Entry,
        dismissRevealed: Boolean,
        viaCarouselSwipe: Boolean = false
    ): DismissAction = when {
        viaCarouselSwipe -> DismissAction.NONE
        !entry.dismissible -> DismissAction.SESSION_HIDE
        entry.kind == EntryKind.LIVE_ALERT &&
            !dismissRevealed -> DismissAction.REVEAL_DISMISS
        else -> DismissAction.DISMISS
    }

    /** Dot-indicator window: at most [maxDots] dots, centred
     *  on [currentIndex] where possible. Empty when total<=1
     *  (one pill needs no dots). */
    fun dotWindow(
        total: Int,
        currentIndex: Int,
        maxDots: Int = 5
    ): IntRange {
        if (total <= 1 || maxDots <= 0) return IntRange.EMPTY
        if (total <= maxDots) return 0 until total
        val cur = currentIndex.coerceIn(0, total - 1)
        var start = cur - maxDots / 2
        start = start.coerceIn(0, total - maxDots)
        return start until start + maxDots
    }
}

/** Tiny carousel dots. Renders nothing for 0-1 alerts. */
@Composable
fun CarouselDots(
    total: Int,
    currentIndex: Int,
    modifier: Modifier = Modifier,
    activeColor: Color = Color.White,
    inactiveColor: Color = Color.White.copy(alpha = 0.35f)
) {
    val window = CarouselLogic.dotWindow(total, currentIndex)
    if (window.isEmpty()) return
    Row(
        modifier.semantics {
            contentDescription =
                "Alert ${currentIndex + 1} of $total"
        },
        verticalAlignment = Alignment.CenterVertically
    ) {
        for (i in window) {
            val active = i == currentIndex
            Box(
                Modifier
                    .size(if (active) 6.dp else 4.dp)
                    .clip(CircleShape)
                    .background(
                        if (active) activeColor else inactiveColor
                    )
            )
            if (i != window.last) Spacer(Modifier.width(4.dp))
        }
    }
}

// ---------------------------------------------------------------------------
// 2. Moment Celebrations — pure classifier + confetti overlay
// ---------------------------------------------------------------------------

object MomentLogic {

    enum class Kind { WICKET, GOAL, DOWNLOAD_COMPLETE, PAYMENT_SUCCESS }

    /**
     * A detected celebration. [headline] is the notification's
     * own words, trimmed — never invented text. [detail] is an
     * extracted score/amount when one was structurally present.
     * [key] dedupes reposts of the same notification.
     */
    data class Moment(
        val kind: Kind,
        val headline: String,
        val detail: String? = null,
        val key: String
    )

    /** Brief by design: long enough to enjoy, never in the way. */
    fun durationMs(kind: Kind): Long = when (kind) {
        Kind.WICKET, Kind.GOAL -> 3_200L
        Kind.DOWNLOAD_COMPLETE, Kind.PAYMENT_SUCCESS -> 2_600L
    }

    /** Same moment reposted inside this window never replays. */
    const val DEDUPE_WINDOW_MS = 10 * 60 * 1000L

    /** Two different moments closer than this: second waits /
     *  is dropped by the coordinator, never stacked. */
    const val MIN_GAP_MS = 3_500L

    fun celebrationDue(
        moment: Moment,
        lastKey: String?,
        lastAtMs: Long,
        nowMs: Long
    ): Boolean {
        if (lastAtMs <= 0L) return true
        val since = nowMs - lastAtMs
        if (since < 0L) return false
        if (moment.key == lastKey && since < DEDUPE_WINDOW_MS) {
            return false
        }
        return since >= MIN_GAP_MS
    }

    // -- classifier ----------------------------------------------------
    //
    // Structure over keywords: a bare "wicket" in a chat, a
    // "goal" in a to-do app, a "download now" button, or a
    // payment REQUEST must never celebrate. Every kind needs
    // its event word PLUS a structural witness (score line,
    // dismissal pattern, completion verb, amount+recipient),
    // and veto words (failed / pending / request / OTP ...)
    // kill the match outright.

    private val WHITESPACE = Regex("\\s+")
    private val CRICKET_SCORE = Regex("\\b\\d{1,3}/\\d{1,2}\\b")
    private val FOOTBALL_SCORE = Regex("\\b\\d{1,2}\\s*[-–—]\\s*\\d{1,2}\\b")
    private val MINUTE_MARK = Regex("\\b\\d{1,3}(\\+\\d{1,2})?'")
    private val AMOUNT = Regex(
        "(?:₹|rs\\.?|inr)\\s*[\\d,]+(?:\\.\\d{1,2})?" +
            "|[\\d,]+(?:\\.\\d{1,2})?\\s*(?:₹|rs\\.?|inr)",
        RegexOption.IGNORE_CASE
    )
    // "c Sharma b Bumrah" / "lbw b ..." / "run out" dismissal shape.
    private val DISMISSAL = Regex(
        "\\b(c\\s+\\S+\\s+b|lbw\\s+b|b\\s+\\S+|run out|" +
            "st\\s+\\S+\\s+b|hit wicket|caught (and|&) bowled)\\b"
    )

    private fun norm(raw: String): String =
        raw.lowercase().replace(WHITESPACE, " ").trim()

    private fun has(text: String, vararg phrases: String): Boolean =
        phrases.any { text.contains(it) }

    private fun word(text: String, w: String): Boolean =
        Regex("\\b${Regex.escape(w)}\\b").containsMatchIn(text)

    /**
     * Classify one notification. [title] and [body] are the
     * notification's title/text (either may be blank).
     * Returns null for anything that is not a clear moment —
     * when in doubt, no celebration.
     */
    fun classify(title: String, body: String): Moment? {
        val t = norm(title)
        val b = norm(body)
        val all = "$t $b".trim()
        if (all.isBlank()) return null

        // Privacy / safety vetoes, before anything else. An OTP
        // is never celebrated, quoted, or shown as a moment.
        if (has(
                all, "otp", "one-time password",
                "one time password", "verification code",
                "do not share", "don't share"
            )
        ) return null

        val headline = title.trim().ifBlank { body.trim() }
            .replace(WHITESPACE, " ").take(64)

        fun moment(kind: Kind, detail: String?) = Moment(
            kind = kind,
            headline = headline,
            detail = detail,
            key = "${kind.name}|$t|$b".take(160)
        )

        // Payment first: most specific structure, and a payment
        // text mentioning a "goal"/"download" is still payment.
        paymentMoment(all)?.let { return moment(Kind.PAYMENT_SUCCESS, it) }
        if (isDownloadComplete(all)) {
            return moment(Kind.DOWNLOAD_COMPLETE, null)
        }
        if (isWicket(t, all)) {
            return moment(
                Kind.WICKET,
                CRICKET_SCORE.find(all)?.value
            )
        }
        if (isGoal(t, all)) {
            return moment(
                Kind.GOAL,
                FOOTBALL_SCORE.find(all)?.value
                    ?.replace(WHITESPACE, "")
            )
        }
        return null
    }

    /** Returns the amount detail, or null. Explicit success
     *  word, or paid/sent + amount + recipient, or received +
     *  amount + payment context. Requests, dues, failures,
     *  pendings, offers and refunds never celebrate. */
    private fun paymentMoment(all: String): String? {
        if (has(
                all, "failed", "failure", "declined", "pending",
                "processing", "request", "requested", "due",
                "overdue", "reminder", "will be debited",
                "will be credited", "refund", "cashback offer",
                "coupon", "offer", "insufficient", "reversed",
                "chargeback", "bill generated",
                "payment link", "pay now", "collect"
            )
        ) return null
        if (word(all, "emi")) return null
        val amount = AMOUNT.find(all)?.value
            ?.replace(WHITESPACE, " ")?.trim()
        val explicitSuccess = has(
            all, "payment successful", "payment success",
            "payment completed", "payment done",
            "transaction successful", "transaction success",
            "paid successfully", "sent successfully",
            "upi payment successful"
        )
        if (explicitSuccess) return amount ?: ""
        // "Paid ₹500 to Sharma" / "₹500 paid to ..." /
        // "Sent ₹500 to ..." — amount AND recipient required.
        val paidTo = (word(all, "paid") || word(all, "sent")) &&
            amount != null &&
            Regex("\\bto\\s+\\S+").containsMatchIn(all)
        if (paidTo) return amount
        // "₹500 received via UPI" — amount AND payment context;
        // "you received a gift/offer" has neither.
        val received = word(all, "received") && amount != null &&
            has(all, "upi", "bank", "payment", "credited")
        if (received) return amount
        return null
    }

    private fun isDownloadComplete(all: String): Boolean =
        DownloadCompleteTextLogic.isMomentComplete(all)
    private fun isWicket(title: String, all: String): Boolean {
        if (has(
                all, "no wicket", "wicketkeeper",
                "wicket keeper", "wicket-keeper"
            )
        ) return false
        val score = CRICKET_SCORE.containsMatchIn(all)
        val dismissal = DISMISSAL.containsMatchIn(all)
        val cricketContext = score || dismissal || has(
            all, "overs", "innings", "batting", "bowling",
            "cricket", "test match", "odi", "t20", "ipl"
        )
        // Headline-shaped: title leads with the event.
        val headlineWicket =
            title.startsWith("wicket") ||
                title.contains("wicket!") ||
                title.contains("wicket:")
        if (headlineWicket && cricketContext) return true
        // Body-shaped: "Wicket! IND 142/3" / "... falls, 142/3".
        if (word(all, "wicket") && score) return true
        // Dismissal line with a score, even without the word
        // "wicket": "Sharma c Rahul b Bumrah, IND 142/3".
        if (dismissal && score && has(
                all, "out", "falls", "dismissed", "wicket"
            )
        ) return true
        return false
    }

    private fun isGoal(title: String, all: String): Boolean {
        if (has(
                all, "no goal", "goal disallowed", "disallowed",
                "offside", "goal kick", "own goal", "goalkeeper",
                "goal keeper", "daily goal", "step goal",
                "fitness goal", "my goal", "your goal",
                "goal achieved", "goal completed", "calorie",
                "steps", "goal difference", "golden goal rule"
            )
        ) return false
        val score = FOOTBALL_SCORE.containsMatchIn(all)
        val minute = MINUTE_MARK.containsMatchIn(all)
        val footballContext = score || minute || has(
            all, "football", "premier league", "champions league",
            "la liga", "bundesliga", "serie a", "fifa",
            "world cup", "penalty", "striker"
        )
        val headlineGoal =
            title.startsWith("goal") ||
                title.contains("goal!") ||
                title.contains("goal:")
        if (headlineGoal && footballContext) return true
        // "Goal for Arsenal, 2-1" / "scores! 2-1 in the 45'".
        if (word(all, "goal") && (score || minute)) return true
        return false
    }

    // -- confetti particles (pure, deterministic) ----------------------

    enum class ParticleShape { RECT, CIRCLE, SPARKLE }

    data class Particle(
        /** Start x as a fraction of overlay width, 0..1. */
        val xFraction: Float,
        /** 0..0.35 — staggered launch. */
        val delayFraction: Float,
        /** Fall speed multiplier, 0.75..1.3. */
        val fallSpeed: Float,
        /** Sway phase in radians. */
        val swayPhase: Float,
        val sizeDp: Float,
        /** Degrees spun over the whole fall. */
        val spinDegrees: Float,
        val colorIndex: Int,
        val shape: ParticleShape
    )

    const val PARTICLE_COUNT = 72

    /** Same seed -> same burst, so a recomposition never
     *  reshuffles the confetti mid-flight. */
    fun confettiParticles(
        seed: Int,
        count: Int = PARTICLE_COUNT
    ): List<Particle> {
        val rnd = Random(seed)
        return List(count.coerceAtLeast(0)) {
            Particle(
                xFraction = rnd.nextFloat(),
                delayFraction = rnd.nextFloat() * 0.35f,
                fallSpeed = 0.75f + rnd.nextFloat() * 0.55f,
                swayPhase = rnd.nextFloat() * 6.283f,
                sizeDp = 4f + rnd.nextFloat() * 5f,
                spinDegrees =
                    (rnd.nextFloat() - 0.5f) * 720f,
                colorIndex = rnd.nextInt(6),
                shape = ParticleShape.entries[
                    rnd.nextInt(ParticleShape.entries.size)]
            )
        }
    }

    /** Palette per moment. Original colours, island-bright. */
    fun palette(kind: Kind): List<Color> = when (kind) {
        Kind.WICKET -> listOf(
            Color(0xFF22E570), Color(0xFFFFC107),
            Color(0xFF5AC8FA), Color(0xFFFFFFFF),
            Color(0xFFFF9500), Color(0xFF0A84FF)
        )
        Kind.GOAL -> listOf(
            Color(0xFF22E570), Color(0xFFFFFFFF),
            Color(0xFFFFC107), Color(0xFF5AC8FA),
            Color(0xFFFF2D55), Color(0xFFBF5AF2)
        )
        Kind.DOWNLOAD_COMPLETE -> listOf(
            Color(0xFF5AC8FA), Color(0xFF22E570),
            Color(0xFFFFFFFF), Color(0xFF0A84FF),
            Color(0xFFFFC107), Color(0xFF64D2FF)
        )
        Kind.PAYMENT_SUCCESS -> listOf(
            Color(0xFF22E570), Color(0xFFFFC107),
            Color(0xFFFFFFFF), Color(0xFF30D158),
            Color(0xFFFFD60A), Color(0xFF5AC8FA)
        )
    }

    fun glyph(kind: Kind): Glyph = when (kind) {
        Kind.WICKET -> Glyph.CRICKET
        Kind.GOAL -> Glyph.TROPHY
        Kind.DOWNLOAD_COMPLETE -> Glyph.DOWNLOAD
        Kind.PAYMENT_SUCCESS -> Glyph.CHECK
    }

    /** Short label under the headline. Minimal text. */
    fun label(kind: Kind): String = when (kind) {
        Kind.WICKET -> "Wicket"
        Kind.GOAL -> "Goal"
        Kind.DOWNLOAD_COMPLETE -> "Download complete"
        Kind.PAYMENT_SUCCESS -> "Payment successful"
    }
}

/**
 * Brief celebration overlay: original Canvas confetti/sparkle
 * burst over a small black-glass moment card. Tap anywhere to
 * dismiss early; otherwise it dismisses itself after
 * [MomentLogic.durationMs]. The coordinator owns placement
 * (island overlay window) and must not let it cover a call/OTP
 * card — same urgency rule as the important popup.
 */
@Composable
fun MomentCelebrationOverlay(
    moment: MomentLogic.Moment,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    val progress = remember(moment.key) { Animatable(0f) }
    LaunchedEffect(moment.key) {
        progress.snapTo(0f)
        progress.animateTo(
            1f,
            tween(MomentLogic.durationMs(moment.kind).toInt())
        )
        onDismiss()
    }
    val particles = remember(moment.key) {
        MomentLogic.confettiParticles(moment.key.hashCode())
    }
    val colors = remember(moment.kind) {
        MomentLogic.palette(moment.kind)
    }
    val pop = remember(moment.key) { Animatable(0f) }
    LaunchedEffect(moment.key) {
        pop.snapTo(0f)
        pop.animateTo(
            1f, spring(dampingRatio = 0.62f, stiffness = 320f)
        )
    }
    Box(
        modifier
            .fillMaxSize()
            .semantics {
                contentDescription =
                    MomentLogic.label(moment.kind) +
                        ". Tap to dismiss."
            }
            .clickable(
                interactionSource = remember {
                    MutableInteractionSource()
                },
                indication = null
            ) { onDismiss() },
        contentAlignment = Alignment.Center
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val p = progress.value
            for (particle in particles) {
                val local = ((p - particle.delayFraction) /
                    (1f - particle.delayFraction))
                    .coerceIn(0f, 1f)
                if (local <= 0f) continue
                val fall = local * particle.fallSpeed
                val sway = sin(
                    particle.swayPhase + local * 9f
                ) * 14.dp.toPx()
                val x = particle.xFraction * size.width + sway
                val y = -24.dp.toPx() +
                    fall * (size.height + 48.dp.toPx())
                if (y > size.height + 24.dp.toPx()) continue
                val alpha = when {
                    local < 0.08f -> local / 0.08f
                    local > 0.82f -> (1f - local) / 0.18f
                    else -> 1f
                }.coerceIn(0f, 1f)
                val color = colors[
                    particle.colorIndex % colors.size
                ].copy(alpha = alpha)
                val s = particle.sizeDp.dp.toPx()
                when (particle.shape) {
                    MomentLogic.ParticleShape.CIRCLE ->
                        drawCircle(color, s * 0.42f, Offset(x, y))
                    MomentLogic.ParticleShape.RECT -> {
                        // Flip illusion: width breathes with spin.
                        val flip = abs(
                            cos(
                                Math.toRadians(
                                    (particle.spinDegrees *
                                        local).toDouble()
                                )
                            )
                        ).toFloat().coerceAtLeast(0.12f)
                        drawRect(
                            color,
                            topLeft = Offset(
                                x - s * flip / 2f, y - s * 0.32f
                            ),
                            size = Size(s * flip, s * 0.64f)
                        )
                    }
                    MomentLogic.ParticleShape.SPARKLE -> {
                        val r = s * (0.7f + 0.3f * sin(
                            particle.swayPhase + local * 14f
                        ))
                        drawLine(
                            color,
                            Offset(x - r, y), Offset(x + r, y),
                            strokeWidth = 1.6.dp.toPx()
                        )
                        drawLine(
                            color,
                            Offset(x, y - r), Offset(x, y + r),
                            strokeWidth = 1.6.dp.toPx()
                        )
                    }
                }
            }
        }
        Column(
            Modifier
                .padding(horizontal = 32.dp)
                .widthIn(max = 320.dp)
                .graphicsLayer {
                    val sc = 0.82f + 0.18f * pop.value
                    scaleX = sc; scaleY = sc
                    alpha = pop.value.coerceIn(0f, 1f)
                }
                .shadow(28.dp, RoundedCornerShape(28.dp))
                .clip(RoundedCornerShape(28.dp))
                .background(
                    Brush.verticalGradient(
                        listOf(
                            Color(0xFF2C2C30).copy(alpha = 0.94f),
                            Color(0xFF17171B).copy(alpha = 0.97f)
                        )
                    )
                )
                .border(
                    0.5.dp, Color.White.copy(alpha = 0.22f),
                    RoundedCornerShape(28.dp)
                )
                .padding(horizontal = 22.dp, vertical = 18.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            GlyphIcon(
                MomentLogic.glyph(moment.kind),
                colors.first(), 30.dp
            )
            Spacer(Modifier.height(10.dp))
            Text(
                MomentLogic.label(moment.kind),
                fontFamily = IslandFont,
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold,
                color = Color.White,
                textAlign = TextAlign.Center
            )
            val sub = listOfNotNull(
                moment.detail?.takeIf { it.isNotBlank() },
                moment.headline.takeIf {
                    it.isNotBlank() &&
                        !it.equals(
                            MomentLogic.label(moment.kind),
                            ignoreCase = true
                        )
                }
            ).joinToString("  ·  ")
            if (sub.isNotBlank()) {
                Spacer(Modifier.height(4.dp))
                Text(
                    sub,
                    fontFamily = IslandFont,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    color = Color.White.copy(alpha = 0.72f),
                    textAlign = TextAlign.Center,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

// ---------------------------------------------------------------------------
// 3. Share Shelf 2.0 — Scheduled Pins (pure logic)
// ---------------------------------------------------------------------------

object ScheduledPinLogic {

    enum class Category(val label: String) {
        EXAM("Exam"), TRAIN("Train"),
        MEDICINE("Medicine"), CUSTOM("Custom")
    }

    enum class Repeat { NONE, DAILY, WEEKLY }

    /**
     * A pin that surfaces at a set time.
     * [triggerAtMs] is the EVENT time (exam start, train
     * departure, dose time); it fires [leadMinutes] earlier.
     * [lastFiredAtMs] is the fire-occurrence last delivered,
     * so a reboot/repost can never double-fire. [snoozeUntilMs]
     * defers the pending occurrence without shifting a
     * daily/weekly series.
     */
    data class ScheduledPin(
        val id: String,
        val title: String,
        val triggerAtMs: Long,
        val repeat: Repeat = Repeat.NONE,
        val category: Category = Category.CUSTOM,
        val note: String = "",
        val leadMinutes: Int = 0,
        val enabled: Boolean = true,
        val createdAtMs: Long = 0L,
        val lastFiredAtMs: Long = 0L,
        val snoozeUntilMs: Long = 0L
    )

    fun glyph(category: Category): Glyph = when (category) {
        Category.EXAM -> Glyph.DOC
        Category.TRAIN -> Glyph.NAV_ARROW
        Category.MEDICINE -> Glyph.CLOCK
        Category.CUSTOM -> Glyph.PIN
    }

    /** Default lead per category when the user picks none:
     *  exam/train need warning, medicine is on the dot. */
    fun defaultLeadMinutes(category: Category): Int =
        when (category) {
            Category.EXAM -> 60
            Category.TRAIN -> 45
            Category.MEDICINE -> 0
            Category.CUSTOM -> 10
        }

    /** How late a missed occurrence may still fire. A dose
     *  30 min late matters; yesterday's does not. */
    const val DEFAULT_GRACE_MS = 2 * 60 * 60 * 1000L

    const val MAX_TITLE_CHARS = 80
    const val MAX_LEAD_MINUTES = 7 * 24 * 60

    enum class PinError {
        BLANK_ID, BLANK_TITLE, TITLE_TOO_LONG,
        PAST_ONE_TIME, LEAD_OUT_OF_RANGE
    }

    /** Empty list = valid. A one-time pin in the past is an
     *  error at creation; repeating pins may anchor in the
     *  past (their next occurrence is what matters). */
    fun validate(
        pin: ScheduledPin,
        nowMs: Long
    ): List<PinError> = buildList {
        if (pin.id.isBlank()) add(PinError.BLANK_ID)
        if (pin.title.isBlank()) add(PinError.BLANK_TITLE)
        if (pin.title.trim().length > MAX_TITLE_CHARS) {
            add(PinError.TITLE_TOO_LONG)
        }
        if (pin.leadMinutes !in 0..MAX_LEAD_MINUTES) {
            add(PinError.LEAD_OUT_OF_RANGE)
        }
        if (pin.repeat == Repeat.NONE &&
            fireBaseMs(pin) <= nowMs
        ) {
            add(PinError.PAST_ONE_TIME)
        }
    }

    /** Build from a picked local date-time in [zone]. */
    fun create(
        id: String,
        title: String,
        dateTime: LocalDateTime,
        zone: ZoneId,
        repeat: Repeat = Repeat.NONE,
        category: Category = Category.CUSTOM,
        note: String = "",
        leadMinutes: Int = defaultLeadMinutes(category),
        nowMs: Long = System.currentTimeMillis()
    ): ScheduledPin = ScheduledPin(
        id = id,
        title = title.trim(),
        triggerAtMs = dateTime.atZone(zone)
            .toInstant().toEpochMilli(),
        repeat = repeat,
        category = category,
        note = note.trim(),
        leadMinutes = leadMinutes,
        createdAtMs = nowMs
    )

    /** First fire instant: event time minus lead. */
    fun fireBaseMs(pin: ScheduledPin): Long =
        pin.triggerAtMs - pin.leadMinutes.coerceAtLeast(0) * 60_000L

    private fun periodDays(repeat: Repeat): Long = when (repeat) {
        Repeat.DAILY -> 1L
        Repeat.WEEKLY -> 7L
        Repeat.NONE -> 0L
    }

    /**
     * First fire occurrence strictly after [afterMs], or null
     * when a one-time pin has no future occurrence. Daily /
     * weekly advance by calendar days in [zone], so a 9:00
     * medicine pin stays 9:00 across a DST change instead of
     * drifting by an hour.
     */
    fun nextOccurrenceAfter(
        pin: ScheduledPin,
        afterMs: Long,
        zone: ZoneId
    ): Long? {
        val base = fireBaseMs(pin)
        if (pin.repeat == Repeat.NONE) {
            return if (base > afterMs) base else null
        }
        val period = periodDays(pin.repeat)
        val baseZ = Instant.ofEpochMilli(base).atZone(zone)
        val afterZ = Instant.ofEpochMilli(afterMs).atZone(zone)
        if (base > afterMs) return base
        val daysBetween = ChronoUnit.DAYS.between(
            baseZ.toLocalDate(), afterZ.toLocalDate()
        )
        var steps = (daysBetween / period).coerceAtLeast(0L)
        var candidate = baseZ.plusDays(steps * period)
        // At most a couple of corrections either way.
        while (candidate.toInstant().toEpochMilli() <= afterMs) {
            steps++
            candidate = baseZ.plusDays(steps * period)
        }
        while (steps > 0L) {
            val prev = baseZ.plusDays((steps - 1) * period)
            if (prev.toInstant().toEpochMilli() > afterMs) {
                steps--
                candidate = prev
            } else break
        }
        return candidate.toInstant().toEpochMilli()
    }

    /** Latest fire occurrence at or before [atMs], or null. */
    fun latestOccurrenceAtOrBefore(
        pin: ScheduledPin,
        atMs: Long,
        zone: ZoneId
    ): Long? {
        val base = fireBaseMs(pin)
        if (base > atMs) return null
        if (pin.repeat == Repeat.NONE) return base
        val next = nextOccurrenceAfter(pin, atMs, zone)
            ?: return base
        val prev = Instant.ofEpochMilli(next).atZone(zone)
            .minusDays(periodDays(pin.repeat))
            .toInstant().toEpochMilli()
        return if (prev >= base) prev else base
    }

    /**
     * Is an occurrence due right now? Due = enabled, the
     * latest occurrence is unfired, not snoozed, and no older
     * than [graceMs]. Older than grace = missed for good;
     * the series moves on instead of firing stale.
     */
    fun isDue(
        pin: ScheduledPin,
        nowMs: Long,
        zone: ZoneId,
        graceMs: Long = DEFAULT_GRACE_MS
    ): Boolean {
        if (!pin.enabled) return false
        if (nowMs < pin.snoozeUntilMs) return false
        val occ = latestOccurrenceAtOrBefore(pin, nowMs, zone)
            ?: return false
        if (occ <= pin.lastFiredAtMs) return false
        return nowMs - occ <= graceMs
    }

    /**
     * When the coordinator should next wake for this pin:
     * a due (within-grace, unfired) occurrence returns itself
     * (fire immediately), a snooze returns the snooze end,
     * otherwise the next future unfired occurrence. Null =
     * nothing to schedule (disabled, or one-time spent).
     */
    fun nextTriggerMs(
        pin: ScheduledPin,
        nowMs: Long,
        zone: ZoneId,
        graceMs: Long = DEFAULT_GRACE_MS
    ): Long? {
        if (!pin.enabled) return null
        if (isDue(pin, nowMs, zone, graceMs)) {
            return latestOccurrenceAtOrBefore(pin, nowMs, zone)
        }
        if (pin.snoozeUntilMs > nowMs) {
            // Snoozed pending occurrence: wake at snooze end,
            // unless the pin is already spent.
            val pending = latestOccurrenceAtOrBefore(
                pin, pin.snoozeUntilMs, zone
            )
            val future = nextOccurrenceAfter(pin, nowMs, zone)
            return if (pending != null &&
                pending > pin.lastFiredAtMs
            ) pin.snoozeUntilMs else future
        }
        val after = maxOf(nowMs, pin.lastFiredAtMs)
        return nextOccurrenceAfter(pin, after, zone)
    }

    fun duePins(
        pins: List<ScheduledPin>,
        nowMs: Long,
        zone: ZoneId,
        graceMs: Long = DEFAULT_GRACE_MS
    ): List<ScheduledPin> =
        pins.filter { isDue(it, nowMs, zone, graceMs) }

    /** Shelf order: due first (oldest due first), then soonest
     *  next trigger, disabled/spent last. */
    fun sortForShelf(
        pins: List<ScheduledPin>,
        nowMs: Long,
        zone: ZoneId
    ): List<ScheduledPin> = pins.sortedWith(
        compareBy<ScheduledPin> {
            when {
                isDue(it, nowMs, zone) -> 0
                nextTriggerMs(it, nowMs, zone) != null -> 1
                else -> 2
            }
        }.thenBy {
            nextTriggerMs(it, nowMs, zone) ?: Long.MAX_VALUE
        }.thenBy { it.createdAtMs }
    )

    /** Record delivery. One-time pins disable themselves so
     *  they can never refire; series pins just stamp. */
    fun markFired(
        pin: ScheduledPin,
        occurrenceMs: Long
    ): ScheduledPin = pin.copy(
        lastFiredAtMs = maxOf(pin.lastFiredAtMs, occurrenceMs),
        snoozeUntilMs = 0L,
        enabled = if (pin.repeat == Repeat.NONE) false
        else pin.enabled
    )

    /** Defer the pending occurrence to [untilMs]. */
    fun snooze(pin: ScheduledPin, untilMs: Long): ScheduledPin =
        pin.copy(snoozeUntilMs = untilMs)

    fun isExhausted(pin: ScheduledPin, nowMs: Long): Boolean =
        pin.repeat == Repeat.NONE &&
            (pin.lastFiredAtMs >= fireBaseMs(pin) ||
                (!pin.enabled && fireBaseMs(pin) <= nowMs))

    /** Minimal countdown text: "Due now", "in 45m", "in 3h",
     *  "in 2d", or null when nothing is scheduled. */
    fun countdownLabel(
        pin: ScheduledPin,
        nowMs: Long,
        zone: ZoneId
    ): String? {
        if (isDue(pin, nowMs, zone)) return "Due now"
        val next = nextTriggerMs(pin, nowMs, zone) ?: return null
        val diffMin = (next - nowMs) / 60_000L
        return when {
            diffMin < 1L -> "Due now"
            diffMin < 60L -> "in ${diffMin}m"
            diffMin < 24 * 60L -> {
                val h = diffMin / 60L
                val m = diffMin % 60L
                if (m == 0L) "in ${h}h" else "in ${h}h ${m}m"
            }
            else -> "in ${(diffMin + 24 * 60L - 1) / (24 * 60L)}d"
        }
    }

    // -- storage codec (coordinator persists via Prefs) ----------------
    // v1|id|title|triggerAtMs|repeat|category|note|lead|
    // enabled|createdAt|lastFired|snoozeUntil, with %, | and
    // newlines percent-escaped in text fields.

    private fun esc(s: String): String = s
        .replace("%", "%25")
        .replace("|", "%7C")
        .replace("\n", "%0A")
        .replace("\r", "%0D")

    private fun unesc(s: String): String = s
        .replace("%0D", "\r")
        .replace("%0A", "\n")
        .replace("%7C", "|")
        .replace("%25", "%")

    fun encodePin(pin: ScheduledPin): String = listOf(
        "v1", esc(pin.id), esc(pin.title),
        pin.triggerAtMs.toString(), pin.repeat.name,
        pin.category.name, esc(pin.note),
        pin.leadMinutes.toString(),
        if (pin.enabled) "1" else "0",
        pin.createdAtMs.toString(),
        pin.lastFiredAtMs.toString(),
        pin.snoozeUntilMs.toString()
    ).joinToString("|")

    /** Null on any malformed input — a corrupt stored pin is
     *  dropped, never a crash. */
    fun decodePin(raw: String): ScheduledPin? {
        val p = raw.split("|")
        if (p.size != 12 || p[0] != "v1") return null
        return try {
            ScheduledPin(
                id = unesc(p[1]),
                title = unesc(p[2]),
                triggerAtMs = p[3].toLong(),
                repeat = Repeat.valueOf(p[4]),
                category = Category.valueOf(p[5]),
                note = unesc(p[6]),
                leadMinutes = p[7].toInt(),
                enabled = p[8] == "1",
                createdAtMs = p[9].toLong(),
                lastFiredAtMs = p[10].toLong(),
                snoozeUntilMs = p[11].toLong()
            )
        } catch (t: Throwable) {
            null
        }
    }

    fun encodePins(pins: List<ScheduledPin>): String =
        pins.joinToString("\n") { encodePin(it) }

    fun decodePins(raw: String): List<ScheduledPin> =
        raw.lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .mapNotNull { decodePin(it) }
            .toList()
}

// ---------------------------------------------------------------------------
// 4. What's New — data, once-logic, popup UI
// ---------------------------------------------------------------------------

object WhatsNewLogic {

    /** Last GitHub release the popup summarises from. */
    const val SINCE_VERSION = "4.2.40"

    /** Release this popup ships with. The coordinator passes
     *  the real current version to [shouldShow]; this is the
     *  fallback/label only, not a version bump. */
    const val WHATS_NEW_VERSION = "4.2.61"

    /**
     * One feature row. [toggleKey] non-null = show an enable
     * switch in the popup (used for default-OFF features);
     * [defaultOn] is its state before the user touches it.
     * Keys are proposals for the coordinator to bind to the
     * real pref of each workstream.
     */
    data class Feature(
        val id: String,
        val title: String,
        val body: String,
        val glyph: Glyph,
        val toggleKey: String? = null,
        val defaultOn: Boolean = true
    )

    /** Main features since GitHub v4.2.40. One short line
     *  each — minimal text, simple English. */
    /** v4.2.54: cuter pets with own Home page, instant
     *  charging watts, pet work everywhere safe. Max 3 rows. */
    val FEATURES: List<Feature> = listOf(
        Feature(
            "bugfix", "Bug fixes",
            "Volume, media, downloads and setup fixes.",
            Glyph.BOLT
        ),
        Feature(
            "charging_details", "Charging card",
            "Exact split card, instant live watts.",
            Glyph.BOLT
        ),
        Feature(
            "alert_colours", "Alert colours",
            "Material You or pure black, per alert.",
            Glyph.SPARKLE
        )
    )

    /** Numeric dotted compare: "4.2.49" > "4.2.40", missing
     *  parts are 0, any "-beta" suffix is ignored. */
    fun compareVersions(a: String, b: String): Int {
        fun parts(v: String): List<Int> = v.trim()
            .substringBefore('-').substringBefore('+')
            .split('.')
            .map { it.filter { c -> c.isDigit() }
                .toIntOrNull() ?: 0 }
        val pa = parts(a)
        val pb = parts(b)
        for (i in 0 until maxOf(pa.size, pb.size)) {
            val x = pa.getOrElse(i) { 0 }
            val y = pb.getOrElse(i) { 0 }
            if (x != y) return x.compareTo(y)
        }
        return 0
    }

    /**
     * Show once after an update, never on fresh install.
     * [lastSeenVersion] is what the coordinator stored when
     * the popup was last dismissed (null/blank = never, e.g.
     * updating from v4.2.40 which had no such key).
     * [isFreshInstall] must be true only when there is no
     * prior install data at all — then the coordinator just
     * records [currentVersion] as seen without showing.
     */
    fun shouldShow(
        lastSeenVersion: String?,
        currentVersion: String,
        isFreshInstall: Boolean
    ): Boolean {
        if (isFreshInstall) return false
        if (lastSeenVersion.isNullOrBlank()) return true
        return compareVersions(lastSeenVersion, currentVersion) < 0
    }

    /** Features to list, or empty when the popup must not show. */
    fun featuresFor(
        lastSeenVersion: String?,
        currentVersion: String,
        isFreshInstall: Boolean
    ): List<Feature> =
        if (shouldShow(lastSeenVersion, currentVersion, isFreshInstall)) {
            FEATURES
        } else {
            emptyList()
        }

    /** Features that carry a popup switch. */
    fun toggleFeatures(
        features: List<Feature> = FEATURES
    ): List<Feature> = features.filter { it.toggleKey != null }
}

/**
 * What's New popup: black glass, same family as the island
 * important popup. Cross (X) and Done both dismiss; scrim tap
 * does not (the message must be read). Default-OFF features
 * carry a switch; every change is reported through [onToggle]
 * with the feature's toggleKey so the coordinator can write
 * the real pref immediately. Back handling belongs to the
 * host (activity BackHandler / overlay key), as with
 * ImportantPopupHost.
 *
 * The coordinator shows this when [WhatsNewLogic.shouldShow]
 * is true and stores the current version as last-seen on
 * dismiss — that pair is the whole once-logic.
 */
@Composable
fun WhatsNewPopup(
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    features: List<WhatsNewLogic.Feature> = WhatsNewLogic.FEATURES,
    toggleStates: Map<String, Boolean> = emptyMap(),
    onToggle: (toggleKey: String, enabled: Boolean) -> Unit =
        { _, _ -> },
    petKind: PetKind = PetKind.PIKU,
    petBond: Int = 0,
    petColour: PetColour = PetColour.ORIGINAL,
) {
    val pop = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        pop.snapTo(0f)
        pop.animateTo(
            1f, spring(dampingRatio = 0.72f, stiffness = 380f)
        )
    }
    // Local switch state seeded from the coordinator, so a tap
    // moves instantly even before the pref round-trips.
    val switches = remember(features) {
        mutableStateMapOf<String, Boolean>().apply {
            for (f in features) {
                val key = f.toggleKey ?: continue
                put(key, toggleStates[key] ?: f.defaultOn)
            }
        }
    }
    Box(
        modifier
            .fillMaxSize()
            .background(
                Color.Black.copy(
                    alpha = 0.42f *
                        pop.value.coerceIn(0f, 1f)
                )
            )
            .clickable(
                interactionSource = remember {
                    MutableInteractionSource()
                },
                indication = null
            ) { },
        contentAlignment = Alignment.Center
    ) {
        Column(
            Modifier
                .padding(horizontal = 24.dp, vertical = 32.dp)
                .widthIn(max = 380.dp)
                .fillMaxWidth()
                .graphicsLayer {
                    val sc = 0.86f + 0.14f * pop.value
                    scaleX = sc; scaleY = sc
                    alpha = pop.value.coerceIn(0f, 1f)
                    translationY = (1f - pop.value) * 18f
                }
                .shadow(36.dp, RoundedCornerShape(30.dp))
                .clip(RoundedCornerShape(30.dp))
                .background(
                    Brush.verticalGradient(
                        listOf(
                            Color(0xFF2C2C30).copy(alpha = 0.94f),
                            Color(0xFF17171B).copy(alpha = 0.97f)
                        )
                    )
                )
                .border(
                    0.5.dp, Color.White.copy(alpha = 0.22f),
                    RoundedCornerShape(30.dp)
                )
                .padding(
                    start = 22.dp, end = 22.dp,
                    top = 18.dp, bottom = 22.dp
                )
        ) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        "What's new",
                        fontFamily = IslandFont,
                        fontSize = 22.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color.White
                    )
                    Text(
                        "Since v${WhatsNewLogic.SINCE_VERSION}",
                        fontFamily = IslandFont,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        color = Color.White.copy(alpha = 0.60f)
                    )
                }
                Box(
                    Modifier
                        .size(36.dp)
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.10f))
                        .semantics {
                            role = Role.Button
                            contentDescription = "Close"
                        }
                        .clickable(
                            interactionSource = remember {
                                MutableInteractionSource()
                            },
                            indication = null
                        ) { onDismiss() },
                    contentAlignment = Alignment.Center
                ) {
                    GlyphIcon(Glyph.CLOSE, Color.White, 18.dp)
                }
            }
            Spacer(Modifier.height(14.dp))
            Column(
                Modifier
                    .heightIn(max = 460.dp)
                    .verticalScroll(rememberScrollState())
            ) {
                for ((index, feature) in features.withIndex()) {
                    WhatsNewRow(
                        feature = feature,
                        checked = feature.toggleKey?.let {
                            switches[it] ?: feature.defaultOn
                        },
                        onCheckedChange = { enabled ->
                            val key = feature.toggleKey
                            if (key != null) {
                                switches[key] = enabled
                                onToggle(key, enabled)
                            }
                        }
                    )
                    if (index != features.lastIndex) {
                        Spacer(Modifier.height(6.dp))
                    }
                }
            }
            Spacer(Modifier.height(18.dp))
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(52.dp)
                    .clip(RoundedCornerShape(26.dp))
                    .background(Color.White)
                    .semantics { role = Role.Button }
                    .clickable(
                        interactionSource = remember {
                            MutableInteractionSource()
                        },
                        indication = null
                    ) { onDismiss() },
                contentAlignment = Alignment.Center
            ) {
                Text(
                    "Done",
                    fontFamily = IslandFont,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = Color.Black
                )
            }
        }
    }
}

@Composable
private fun WhatsNewRow(
    feature: WhatsNewLogic.Feature,
    checked: Boolean?,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(Color.White.copy(alpha = 0.05f))
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier
                .size(40.dp)
                .clip(CircleShape)
                .background(
                    Brush.linearGradient(
                        listOf(
                            Color(0xFF3A3A40), Color(0xFF232328)
                        )
                    )
                ),
            contentAlignment = Alignment.Center
        ) {
            GlyphIcon(feature.glyph, Color.White, 20.dp)
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                feature.title,
                fontFamily = IslandFont,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                color = Color.White,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                feature.body,
                fontFamily = IslandFont,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                color = Color.White.copy(alpha = 0.66f),
                lineHeight = 17.sp
            )
        }
        if (checked != null) {
            Spacer(Modifier.width(10.dp))
            WhatsNewSwitch(
                checked = checked,
                label = feature.title,
                onCheckedChange = onCheckedChange
            )
        }
    }
}

/** Small original pill switch for the black-glass popup. */
@Composable
private fun WhatsNewSwitch(
    checked: Boolean,
    label: String,
    onCheckedChange: (Boolean) -> Unit
) {
    val knob by animateFloatAsState(
        targetValue = if (checked) 1f else 0f,
        animationSpec = spring(
            dampingRatio = 0.8f, stiffness = 500f
        ),
        label = "whatsNewSwitch"
    )
    Box(
        Modifier
            .size(width = 50.dp, height = 30.dp)
            .clip(RoundedCornerShape(15.dp))
            .background(
                if (checked) Color(0xFF22E570)
                else Color.White.copy(alpha = 0.18f)
            )
            .semantics {
                contentDescription = label
                stateDescription = if (checked) "On" else "Off"
            }
            .toggleable(
                value = checked,
                interactionSource = remember {
                    MutableInteractionSource()
                },
                indication = null,
                role = Role.Switch,
                onValueChange = onCheckedChange
            )
            .padding(3.dp)
    ) {
        Box(
            Modifier
                .offset(x = (20f * knob).dp)
                .size(24.dp)
                .shadow(2.dp, CircleShape)
                .clip(CircleShape)
                .background(Color.White)
        )
    }
}

package com.mohnish.island

import kotlin.math.abs

/**
 * SeekEngine (v4.2.43): replaces the v4.2.42 seek layers.
 *
 * Proven v4.2.42 failure: publish() overwrote the card position
 * with the optimistic target, the card "confirmed" pending by
 * comparing that guess to itself, and monotonic hold then
 * predicted the false timeline forward forever. Stepping was
 * blind, single-route, unverified, on a possibly stale cached
 * controller; verify compared extrapolated position with a
 * tolerance that grew with delay, so small ignored seeks
 * false-learned SESSION_OK and DEAD latched permanently.
 *
 * Rules here: confirm only from a raw fresh post-dispatch
 * sample; optimistic display hold expires at 3s and reverts to
 * the real position (display error >2s never persists >3s);
 * identity pinned by pkg+token+track; routes tried in measured
 * order with movement acknowledgement; honest failure, and a
 * truly dead session disables the seekbar instead of lying.
 * Diagnostics are structure-only and bucketed (no titles, no
 * exact positions).
 *
 * Batch optimisation: stepping one press per ack took ~7.7s
 * for a 40-step seek (song near the end, dragged back: the
 * position crawled ruk-ruk, stepwise). Now: one probe press
 * measures this direction's step today, then staged batches
 * (trust cap doubling on full batch acks) with 2 steps always
 * reserved for the closed-loop finish, so a batch can never
 * knowingly cross the target and coalesced presses (player
 * merges rapid FF/REW) are detected by movement plateau and
 * replanned from the real position. Batching only on the
 * pinned-controller routes (transport/button); notification
 * and global-key presses stay single-step closed loop.
 * Display hides stepping behind a smooth glide to the target
 * inside the honest pending hold; settle target <2.5s even
 * for a large backward seek near the end.
 */
object SeekLogic {
    const val LEARN_MIN_DISTANCE_MS = 4000L
    const val ACCEPT_ERR_MS = 2000L
    const val DEAD_TRAJECTORY_ERR_MS = 1500L
    const val DISPLAY_HOLD_MAX_MS = 3000L
    const val SAMPLE_FRESH_MAX_AGE_MS = 2500L
    const val ROUTE_TTL_MS = 30L * 24 * 3600 * 1000
    // A "none" verdict re-probes sooner: an app update may fix
    // its session long before 30 days pass.
    const val NONE_TTL_MS = 3L * 24 * 3600 * 1000
    const val STEP_DONE_TOL_MS = 1500L
    const val STEP_PROBE_MIN_MS = 4000L
    // 96: a 5s-step app needs ~90 presses across a long song,
    // and coalesced batches waste presses that must be repaid.
    const val MAX_STEPS = 96
    const val STEPPING_MAX_MS = 15_000L
    /** Steps always left for the closed-loop finish. */
    const val BATCH_RESERVE_STEPS = 2
    const val BATCH_STAGE_START = 4
    const val BATCH_STAGE_TRUSTED = 16
    const val BATCH_STAGE_MAX = 64
    /** Display glide to target on release (no stepwise crawl). */
    const val DISPLAY_ANIM_MS = 320L

    enum class Route(val cacheName: String) {
        SESSION("session"),
        TOKEN_SESSION("token-session"),
        STEP_TRANSPORT("step-transport"),
        STEP_BUTTON("step-button"),
        STEP_NOTIF("step-notif"),
        STEP_KEY("step-key");

        val isStepping: Boolean
            get() = this != SESSION && this != TOKEN_SESSION

        /** Only pinned-controller routes may batch presses.
         *  Notification PendingIntents and global key events
         *  can coalesce or land on another app: single-step. */
        val batchable: Boolean
            get() = this == STEP_TRANSPORT || this == STEP_BUTTON

        companion object {
            fun fromCacheName(name: String?): Route? =
                entries.firstOrNull { it.cacheName == name }
        }
    }

    /** Raw session sample. Never the displayed/optimistic value. */
    data class RawSample(
        val positionMs: Long,
        val updateTimeMs: Long,
        val playing: Boolean,
        val buffering: Boolean = false,
        val speed: Float = 1f
    ) {
        /** Trajectory of this sample at [atMs] (elapsedRealtime). */
        fun projectedAt(atMs: Long): Long =
            if (playing && speed > 0f && updateTimeMs > 0L) {
                positionMs + ((atMs - updateTimeMs) * speed).toLong()
            } else positionMs
    }

    enum class Verdict { OK, PARTIAL, DEAD, INCONCLUSIVE }

    /**
     * Classify a post-dispatch raw sample against the seek
     * trajectory and the no-seek trajectory, both evaluated at
     * the sample's own update time. Extrapolated display values
     * are never an input.
     */
    fun classify(
        before: RawSample, targetMs: Long, dispatchAtMs: Long,
        after: RawSample, nowMs: Long
    ): Verdict {
        if (after.positionMs < 0L || before.positionMs < 0L) {
            return Verdict.INCONCLUSIVE
        }
        if (after.updateTimeMs <= dispatchAtMs) {
            return Verdict.INCONCLUSIVE // no post-seek sample yet
        }
        if (after.buffering) return Verdict.INCONCLUSIVE
        if (nowMs - after.updateTimeMs > SAMPLE_FRESH_MAX_AGE_MS) {
            return Verdict.INCONCLUSIVE // stale sample, cannot learn
        }
        val expectedSeek = targetMs +
            if (after.playing && after.speed > 0f) {
                ((after.updateTimeMs - dispatchAtMs) * after.speed)
                    .toLong()
            } else 0L
        val errSeek = abs(after.positionMs - expectedSeek)
        if (before.playing != after.playing) {
            // Pause/play mid-seek: no-seek trajectory is unknown.
            // Near target still proves the seek; far proves nothing.
            return if (errSeek <= ACCEPT_ERR_MS) Verdict.OK
            else Verdict.INCONCLUSIVE
        }
        val expectedNoSeek = before.projectedAt(after.updateTimeMs)
        val errNoSeek = abs(after.positionMs - expectedNoSeek)
        val distance = abs(targetMs - before.projectedAt(dispatchAtMs))
        if (errSeek <= ACCEPT_ERR_MS && errSeek < errNoSeek) {
            return Verdict.OK
        }
        if (distance >= LEARN_MIN_DISTANCE_MS &&
            errNoSeek <= DEAD_TRAJECTORY_ERR_MS &&
            errSeek > ACCEPT_ERR_MS
        ) {
            return Verdict.DEAD
        }
        // Moved substantially toward the target but landed off it
        // (keyframe/partial seek): accept the actual position,
        // do not step on top of a working seek.
        val movedToward = abs(expectedNoSeek - targetMs) -
            abs(after.positionMs - targetMs)
        if (distance >= LEARN_MIN_DISTANCE_MS &&
            movedToward >= LEARN_MIN_DISTANCE_MS &&
            errSeek <= 6000L
        ) {
            return Verdict.PARTIAL
        }
        return Verdict.INCONCLUSIVE
    }

    fun seekDistanceMs(
        before: RawSample, targetMs: Long, dispatchAtMs: Long
    ): Long = abs(targetMs - before.projectedAt(dispatchAtMs))

    /** Measured step size from raw samples, playback removed. */
    fun measureStepMs(
        before: RawSample, after: RawSample, forward: Boolean
    ): Long? {
        if (after.updateTimeMs <= before.updateTimeMs) return null
        if (after.positionMs < 0L || before.positionMs < 0L) return null
        val delta = after.positionMs -
            before.projectedAt(after.updateTimeMs)
        val step = if (forward) delta else -delta
        return if (step in 1000L..60_000L) step else null
    }

    /** Movement toward [forward] of at least 1s, ack for a step. */
    fun movementAckMs(
        before: RawSample, after: RawSample, forward: Boolean
    ): Long {
        if (after.updateTimeMs <= before.updateTimeMs) return 0L
        val delta = after.positionMs -
            before.projectedAt(after.updateTimeMs)
        return if (forward) delta else -delta
    }

    sealed interface StepDecision {
        data class Step(val forward: Boolean) : StepDecision
        data object Done : StepDecision
        data object Approx : StepDecision
        data object Exhausted : StepDecision
    }

    /**
     * Closed-loop stepping decision. Never knowingly cross the
     * target when the step size is measured, never probe blind
     * for a small remainder, at most one direction reversal.
     */
    fun decideStep(
        remainingMs: Long, measuredStepMs: Long?,
        projectedMs: Long, durationMs: Long,
        stepsDone: Int, maxSteps: Int,
        reversals: Int, lastDirection: Int
    ): StepDecision {
        if (abs(remainingMs) <= STEP_DONE_TOL_MS) {
            return StepDecision.Done
        }
        if (stepsDone >= maxSteps) return StepDecision.Exhausted
        val forward = remainingMs > 0
        val direction = if (forward) 1 else -1
        if (lastDirection != 0 && direction != lastDirection &&
            reversals >= 1
        ) {
            return StepDecision.Approx // no ping-pong
        }
        val step = measuredStepMs
        if (step != null &&
            abs(remainingMs) < step - STEP_DONE_TOL_MS
        ) {
            // Never knowingly cross the target: a step from
            // here lands past it by more than the done
            // tolerance (next-track risk near the end).
            return StepDecision.Approx
        }
        if (step == null && abs(remainingMs) < STEP_PROBE_MIN_MS) {
            return StepDecision.Approx // do not probe blind small
        }
        if (forward && durationMs > 0L) {
            val assumed = step ?: 10_000L
            if (projectedMs + assumed > durationMs - 500L &&
                remainingMs < assumed
            ) {
                return StepDecision.Approx // avoid next track
            }
        }
        return StepDecision.Step(forward)
    }

    /**
     * Presses in the next batch, or 0 for single-step.
     * Always reserves [BATCH_RESERVE_STEPS] steps of remaining
     * distance AND of press budget for the closed-loop finish,
     * caps by the current trust stage, and never plans past
     * either track boundary. A batch therefore cannot cross
     * the target at the measured step size; if the player
     * coalesces presses it only undershoots, and the finish
     * replans from the real position.
     */
    fun planBatch(
        remainingMs: Long, measuredStepMs: Long?,
        stageCap: Int, stepsLeft: Int,
        projectedMs: Long, durationMs: Long
    ): Int {
        val step = measuredStepMs ?: return 0
        if (step <= 0L || stageCap < 2) return 0
        val needed = abs(remainingMs) / step
        var count = minOf(
            stageCap.toLong(),
            needed - BATCH_RESERVE_STEPS,
            (stepsLeft - BATCH_RESERVE_STEPS).toLong())
        if (remainingMs > 0 && durationMs > 0L) {
            val byBoundary =
                (durationMs - 500L - projectedMs) / step
            count = minOf(count, byBoundary)
        }
        if (remainingMs < 0) {
            count = minOf(count, projectedMs / step)
        }
        return if (count >= 2L) count.toInt() else 0
    }

    enum class BatchAck { FULL, COALESCED, OVERSHOOT, NONE, OPPOSITE }

    /**
     * Classify batch movement against count x measured step.
     * Tolerance is under one press, so even one coalesced
     * press in a large batch is detected, not learned as ok.
     */
    fun classifyBatch(
        movementMs: Long, count: Int, stepMs: Long
    ): BatchAck {
        if (movementMs <= -1000L) return BatchAck.OPPOSITE
        if (movementMs < 1000L) return BatchAck.NONE
        val expected = count * stepMs
        val tol = maxOf(1000L, stepMs * 3L / 4L)
        return when {
            movementMs > expected + tol -> BatchAck.OVERSHOOT
            movementMs >= expected - tol -> BatchAck.FULL
            else -> BatchAck.COALESCED
        }
    }

    /**
     * Movement has stopped growing: the batch is done being
     * applied (coalesced or finished short). Stable for
     * >=300ms so a player applying presses sequentially with
     * position updates in between is not cut off early and
     * double-dispatched.
     */
    fun batchPlateau(
        movementMs: Long, stableSinceMs: Long, nowMs: Long
    ): Boolean =
        movementMs >= 1000L && nowMs - stableSinceMs >= 300L

    fun maxStepsFor(initialRemainingMs: Long, measuredStepMs: Long?): Int {
        val step = measuredStepMs ?: return MAX_STEPS
        if (step <= 0L) return MAX_STEPS
        // Headroom to repay coalesced presses; every press is
        // still movement-acked and decideStep guards overshoot.
        val needed = abs(initialRemainingMs) / step
        return (needed * 2L + 8L)
            .coerceIn(8L, MAX_STEPS.toLong()).toInt()
    }

    /**
     * Single display truth while a seek is pending: optimistic
     * target only inside the hold budget, real position after.
     */
    fun displayPositionMs(
        targetMs: Long, releaseAtMs: Long, nowMs: Long,
        realMs: Long, playing: Boolean
    ): Long = displayPositionMs(
        targetMs, targetMs, releaseAtMs, nowMs, realMs, playing)

    /**
     * Smooth glide from the position shown at release to the
     * target over [DISPLAY_ANIM_MS] (ease-out, monotonic, no
     * stepwise crawl behind the stepping engine), then hold
     * the target timeline inside the pending budget. This is
     * display only: seekState stays honestly "pending" until
     * the engine confirms from raw samples, and hold expiry
     * still reverts to the real position. When the user
     * scrubbed, start == target (finger already there), so
     * there is no jump back before the glide.
     */
    fun displayPositionMs(
        startMs: Long, targetMs: Long, releaseAtMs: Long,
        nowMs: Long, realMs: Long, playing: Boolean,
        speed: Float = 1f,
        holdMaxMs: Long = DISPLAY_HOLD_MAX_MS
    ): Long {
        // Advance only on a real playing timeline: buffering
        // passes playing=false (frozen at the target the
        // player is buffering toward), speed scales advance
        // (2x playback must not crawl at 1x then snap).
        val advance = if (playing && speed > 0f) {
            speed.coerceIn(0f, 4f)
        } else 0f
        val elapsed = (nowMs - releaseAtMs).coerceAtLeast(0L)
        if (elapsed >= holdMaxMs) return realMs
        if (elapsed >= DISPLAY_ANIM_MS) {
            return targetMs + (elapsed * advance).toLong()
        }
        val t = elapsed.toDouble() / DISPLAY_ANIM_MS
        // Smootherstep: gentle at both ends, no first-frame
        // jump and no hard stop on the target.
        val eased = t * t * t * (t * (t * 6.0 - 15.0) + 10.0)
        val glide = startMs + ((targetMs - startMs) * eased).toLong()
        return glide + (elapsed * eased * advance).toLong()
    }

    /** 5s buckets for structure-only diagnostics. */
    fun bucket(ms: Long): Long = ms / 5000L

    /**
     * Route cache v3:
     * route|evidence|learnedAtMs|stepMs|stepFwdMs|stepBackMs|burstOk.
     * Step size is per direction (players are asymmetric:
     * e.g. +10s / -5s); [burstOk] means a batch acked at full
     * count x step, so the next seek may start at the trusted
     * stage after its probe. Legacy v2 (4 fields) decodes with
     * direction steps unknown and burstOk=false: its stepMs is
     * a single-step hint only, never a batch plan.
     */
    data class CacheEntry(
        val routeName: String,
        val evidence: String,
        val learnedAtMs: Long,
        val stepMs: Long = 0L,
        val stepForwardMs: Long = 0L,
        val stepBackwardMs: Long = 0L,
        val burstOk: Boolean = false
    ) {
        fun encode(): String =
            "$routeName|$evidence|$learnedAtMs|$stepMs|" +
                "$stepForwardMs|$stepBackwardMs|" +
                if (burstOk) "1" else "0"

        /** Learned step for one direction, or null if unknown. */
        fun directionStepMs(forward: Boolean): Long? =
            (if (forward) stepForwardMs else stepBackwardMs)
                .takeIf { it > 0L }

        fun isExpired(nowMs: Long): Boolean {
            val ttl = if (routeName == NONE_ROUTE) NONE_TTL_MS
            else ROUTE_TTL_MS
            return learnedAtMs <= 0L || nowMs - learnedAtMs > ttl
        }

        companion object {
            const val NONE_ROUTE = "none"

            fun decode(raw: String?): CacheEntry? {
                if (raw.isNullOrBlank()) return null
                // Legacy v4.2.42 values were learned under the
                // broken verify: hint only, already expired so
                // the fresh-controller route is re-probed first.
                when (raw) {
                    "session-ok" -> return CacheEntry(
                        Route.SESSION.cacheName, "legacy", 0L)
                    "session-dead" -> return CacheEntry(
                        Route.STEP_BUTTON.cacheName, "legacy", 0L)
                }
                val parts = raw.split("|")
                if (parts.size < 3) return null
                val at = parts[2].toLongOrNull() ?: return null
                return CacheEntry(
                    parts[0], parts[1], at,
                    stepMs = parts.getOrNull(3)
                        ?.toLongOrNull() ?: 0L,
                    stepForwardMs = parts.getOrNull(4)
                        ?.toLongOrNull() ?: 0L,
                    stepBackwardMs = parts.getOrNull(5)
                        ?.toLongOrNull() ?: 0L,
                    burstOk = parts.getOrNull(6) == "1")
            }
        }
    }

    fun availableRoutes(
        seekSupported: Boolean, hasTokenRoute: Boolean,
        hasNotifStep: Boolean
    ): List<Route> {
        val routes = mutableListOf<Route>()
        if (seekSupported) {
            routes += Route.SESSION
            if (hasTokenRoute) routes += Route.TOKEN_SESSION
        }
        routes += Route.STEP_TRANSPORT
        routes += Route.STEP_BUTTON
        if (hasNotifStep) routes += Route.STEP_NOTIF
        routes += Route.STEP_KEY
        return routes
    }

    /**
     * Measured order: a valid learned route first, the rest as
     * fallback in the same seek. A valid "none" entry means no
     * routes at all (seekbar disabled until re-probe TTL).
     */
    fun routeOrder(
        learned: CacheEntry?, nowMs: Long,
        seekSupported: Boolean, hasTokenRoute: Boolean,
        hasNotifStep: Boolean
    ): List<Route> {
        if (learned != null && !learned.isExpired(nowMs) &&
            learned.routeName == CacheEntry.NONE_ROUTE
        ) {
            return emptyList()
        }
        val available = availableRoutes(
            seekSupported, hasTokenRoute, hasNotifStep)
        val learnedRoute = learned
            ?.takeIf { !it.isExpired(nowMs) }
            ?.let { Route.fromCacheName(it.routeName) }
        return if (learnedRoute != null && learnedRoute in available) {
            listOf(learnedRoute) + available.filter { it != learnedRoute }
        } else available
    }
}

/** Media-open confirmation chain decisions (audit 2026-12-21). */
object MediaOpenLogic {
    enum class Decision { CONFIRMED, NEXT_ROUTE, UNCONFIRMED_FINAL }

    /** Per-route foreground check delay after a route is sent. */
    const val CONFIRM_DELAY_MS = 800L
    /** Extra checks granted when there is no foreground signal
     *  at all (accessibility off / root window is our own
     *  overlay): a cold-starting player may simply not be
     *  foreground yet, and firing the next route duplicates
     *  the open. A real other-package foreground is proof
     *  enough to move on immediately. */
    const val NO_SIGNAL_RECHECKS = 1

    fun decide(
        routeIndex: Int, routeCount: Int, foregroundPkg: String?,
        targetPkg: String
    ): Decision = when {
        foregroundPkg != null && foregroundPkg == targetPkg ->
            Decision.CONFIRMED
        routeIndex + 1 < routeCount -> Decision.NEXT_ROUTE
        else -> Decision.UNCONFIRMED_FINAL
    }

    /** No usable foreground signal: accessibility unavailable,
     *  no root window, or the root window is our own overlay
     *  (expanded island was the active window — the app may
     *  already be open underneath it). */
    fun isNoSignal(foregroundPkg: String?, ownPkg: String): Boolean =
        foregroundPkg.isNullOrBlank() || foregroundPkg == ownPkg

    fun shouldRecheck(
        foregroundPkg: String?, ownPkg: String, rechecksLeft: Int
    ): Boolean = rechecksLeft > 0 && isNoSignal(foregroundPkg, ownPkg)
}

/**
 * Bounded per-package store for the media control bridge
 * (v4.2.45): the old single-slot bridge lost the card app's
 * token/actions/contentIntent the moment another app's
 * transport notification posted (paused YT Music overwriting
 * playing Poweramp), so open/control fallbacks silently
 * vanished. Latest offer per package wins wholesale; oldest
 * packages evict beyond [maxEntries]. Not thread-safe —
 * callers synchronize.
 */
class BoundedPackageStore<T>(private val maxEntries: Int) {
    private val entries = LinkedHashMap<String, T>()

    fun offer(pkg: String, value: T) {
        if (pkg.isBlank()) return
        // Re-offer refreshes recency.
        entries.remove(pkg)
        entries[pkg] = value
        while (entries.size > maxEntries) {
            entries.remove(entries.keys.first())
        }
    }

    fun get(pkg: String): T? =
        if (pkg.isBlank()) null else entries[pkg]

    fun clear(pkg: String) {
        entries.remove(pkg)
    }
}

/**
 * One seek, one engine. Ports keep it testable with a scripted
 * FakeSession; MediaSource adapts the real session, pinned by
 * package + token + track identity, re-resolved fresh at every
 * phase (never a stale cached controller, never another app).
 */
class SeekEngine(
    private val generation: Int,
    private val pkg: String,
    private val targetMs: Long,
    private val durationMs: Long,
    private val seekSupported: Boolean,
    private val hasTokenRoute: Boolean,
    private val hasNotifStep: Boolean,
    private val learned: SeekLogic.CacheEntry?,
    private val port: Port,
    private val clock: Clock,
    private val scheduler: Scheduler,
    private val store: RouteStore,
    private val diag: (String) -> Unit,
    private val listener: Listener
) {
    interface Port {
        /** Fresh raw sample for the pinned identity, or null. */
        fun sample(): SeekLogic.RawSample?
        /** Dispatch seekTo on [route]; false = route unavailable. */
        fun seekTo(route: SeekLogic.Route, targetMs: Long): Boolean
        /** Dispatch one FF/REW step; false = route unavailable. */
        fun step(route: SeekLogic.Route, forward: Boolean): Boolean

        /**
         * Dispatch [count] FF/REW presses back-to-back;
         * returns presses actually dispatched. Only called
         * for batchable routes. The real port resolves the
         * pinned controller once for the whole batch.
         */
        fun stepBatch(
            route: SeekLogic.Route, forward: Boolean, count: Int
        ): Int {
            var sent = 0
            repeat(count) {
                if (!step(route, forward)) return sent
                sent++
            }
            return sent
        }
    }

    fun interface Clock { fun nowMs(): Long }
    fun interface Scheduler { fun post(delayMs: Long, block: () -> Unit) }

    interface RouteStore {
        fun learn(pkg: String, entry: SeekLogic.CacheEntry)
        fun clear(pkg: String)
    }

    interface Listener {
        /** 3s display budget spent: revert display to real. */
        fun onHoldExpired(generation: Int)
        fun onFinished(
            generation: Int, outcome: Outcome,
            route: SeekLogic.Route?
        )
    }

    enum class Outcome {
        CONFIRMED, APPROX, FAILED, FAILED_DEAD
    }

    private var cancelled = false
    private var finished = false
    private var startedAtMs = 0L
    private var routes: List<SeekLogic.Route> = emptyList()
    private var retriedSession = false
    private var sawDeadEvidence = false
    private var sawInconclusive = false
    private var approxOnly = true
    private var anyMovement = false
    private var seekDistanceMs = 0L
    private var totalPresses = 0

    fun cancel() { cancelled = true }
    val isFinished: Boolean get() = finished

    fun start() {
        startedAtMs = clock.nowMs()
        routes = SeekLogic.routeOrder(
            learned, startedAtMs, seekSupported,
            hasTokenRoute, hasNotifStep)
        diag(
            "seekDiag gen=$generation pkg=$pkg event=start " +
                "targetBucket=${SeekLogic.bucket(targetMs)} " +
                "supported=$seekSupported " +
                "learnedBefore=${learned?.routeName ?: "none"} " +
                "routes=${routes.joinToString(">") { it.cacheName }}")
        if (routes.isEmpty()) {
            finish(Outcome.FAILED_DEAD, null)
            return
        }
        scheduler.post(SeekLogic.DISPLAY_HOLD_MAX_MS) {
            if (!cancelled && !finished) {
                diag(
                    "seekDiag gen=$generation pkg=$pkg " +
                        "event=hold-expired result=revert-real")
                listener.onHoldExpired(generation)
            }
        }
        attempt(0)
    }

    private fun attempt(index: Int) {
        if (cancelled || finished) return
        if (index >= routes.size) {
            // All stepping routes dead: one fresh seekTo retry
            // before declaring honest failure.
            if (!retriedSession &&
                SeekLogic.Route.SESSION in routes &&
                seekDistanceMs >= SeekLogic.LEARN_MIN_DISTANCE_MS
            ) {
                retriedSession = true
                attemptSession(SeekLogic.Route.SESSION) { failAll() }
                return
            }
            failAll()
            return
        }
        val route = routes[index]
        if (route.isStepping) {
            attemptStepping(route) { attempt(index + 1) }
        } else {
            attemptSession(route) { attempt(index + 1) }
        }
    }

    private fun failAll() {
        val outcome = when {
            anyMovement -> Outcome.APPROX
            sawDeadEvidence && !sawInconclusive ->
                Outcome.FAILED_DEAD
            sawInconclusive -> Outcome.FAILED
            approxOnly -> Outcome.APPROX
            else -> Outcome.FAILED
        }
        if (outcome == Outcome.FAILED_DEAD) {
            store.learn(
                pkg, SeekLogic.CacheEntry(
                    SeekLogic.CacheEntry.NONE_ROUTE, "all-dead",
                    clock.nowMs()))
        }
        finish(outcome, null)
    }

    private fun attemptSession(
        route: SeekLogic.Route, next: () -> Unit
    ) {
        if (cancelled || finished) return
        val before = port.sample()
        if (before == null) {
            sawInconclusive = true
            next(); return
        }
        val dispatchAt = clock.nowMs()
        seekDistanceMs = SeekLogic.seekDistanceMs(
            before, targetMs, dispatchAt)
        if (!port.seekTo(route, targetMs)) {
            approxOnly = false
            diag(
                "seekDiag gen=$generation pkg=$pkg " +
                    "route=${route.cacheName} result=dispatch-fail")
            next(); return
        }
        diag(
            "seekDiag gen=$generation pkg=$pkg " +
                "route=${route.cacheName} event=dispatch " +
                "rawBeforeBucket=${SeekLogic.bucket(before.positionMs)} " +
                "deltaBucket=${SeekLogic.bucket(seekDistanceMs)}")
        verifySession(route, before, dispatchAt, 0, next)
    }

    private fun verifySession(
        route: SeekLogic.Route, before: SeekLogic.RawSample,
        dispatchAt: Long, checkIndex: Int, next: () -> Unit
    ) {
        val offsets = listOf(400L, 800L, 1200L)
        if (checkIndex >= offsets.size) {
            // Buffering/slow players get a bounded extension.
            val sample = port.sample()
            val elapsed = clock.nowMs() - dispatchAt
            if (sample?.buffering == true && elapsed < 2500L) {
                scheduler.post(600L) {
                    if (!cancelled && !finished) {
                        verifySession(
                            route, before, dispatchAt,
                            checkIndex - 1, next)
                    }
                }
                return
            }
            if (seekDistanceMs < SeekLogic.LEARN_MIN_DISTANCE_MS) {
                // Small seek: real position is within the learn
                // distance of target either way; stepping would
                // overshoot. Settle honestly at the real position.
                finish(Outcome.APPROX, route)
                return
            }
            sawInconclusive = true
            diag(
                "seekDiag gen=$generation pkg=$pkg " +
                    "route=${route.cacheName} result=inconclusive " +
                    "latencyMs=${clock.nowMs() - dispatchAt}")
            next()
            return
        }
        val delay = if (checkIndex == 0) offsets[0]
        else offsets[checkIndex] - offsets[checkIndex - 1]
        scheduler.post(delay) {
            if (cancelled || finished) return@post
            val now = clock.nowMs()
            val after = port.sample()
            if (after == null) {
                sawInconclusive = true
                verifySession(
                    route, before, dispatchAt, checkIndex + 1, next)
                return@post
            }
            when (SeekLogic.classify(
                before, targetMs, dispatchAt, after, now)) {
                SeekLogic.Verdict.OK -> {
                    anyMovement = true
                    learnIfProven(route, "verify-ok", 0L)
                    diag(
                        "seekDiag gen=$generation pkg=$pkg " +
                            "route=${route.cacheName} result=ok " +
                            "rawAfterBucket=" +
                            "${SeekLogic.bucket(after.positionMs)} " +
                            "latencyMs=${now - dispatchAt}")
                    finish(Outcome.CONFIRMED, route)
                }
                SeekLogic.Verdict.PARTIAL -> {
                    anyMovement = true
                    learnIfProven(route, "verify-partial", 0L)
                    diag(
                        "seekDiag gen=$generation pkg=$pkg " +
                            "route=${route.cacheName} result=partial " +
                            "rawAfterBucket=" +
                            "${SeekLogic.bucket(after.positionMs)} " +
                            "latencyMs=${now - dispatchAt}")
                    finish(Outcome.APPROX, route)
                }
                SeekLogic.Verdict.DEAD -> {
                    sawDeadEvidence = true
                    approxOnly = false
                    diag(
                        "seekDiag gen=$generation pkg=$pkg " +
                            "route=${route.cacheName} result=dead " +
                            "rawAfterBucket=" +
                            "${SeekLogic.bucket(after.positionMs)} " +
                            "latencyMs=${now - dispatchAt}")
                    next()
                }
                SeekLogic.Verdict.INCONCLUSIVE ->
                    verifySession(
                        route, before, dispatchAt,
                        checkIndex + 1, next)
            }
        }
    }

    private fun learnIfProven(
        route: SeekLogic.Route, evidence: String, stepMs: Long,
        forward: Boolean? = null, burstOk: Boolean = false
    ) {
        if (seekDistanceMs < SeekLogic.LEARN_MIN_DISTANCE_MS) return
        // Preserve the other direction's learned step for the
        // same route; burstOk is this seek's verdict (a
        // coalesced seek downgrades a previously trusted app).
        val prev = learned?.takeIf {
            it.routeName == route.cacheName && route.isStepping
        }
        val entry = SeekLogic.CacheEntry(
            route.cacheName, evidence, clock.nowMs(),
            stepMs = stepMs,
            stepForwardMs = if (forward == true && stepMs > 0L) {
                stepMs
            } else prev?.stepForwardMs ?: 0L,
            stepBackwardMs = if (forward == false && stepMs > 0L) {
                stepMs
            } else prev?.stepBackwardMs ?: 0L,
            burstOk = burstOk && route.batchable)
        store.learn(pkg, entry)
        diag(
            "seekDiag gen=$generation pkg=$pkg " +
                "event=learned route=${route.cacheName} " +
                "evidence=$evidence burstOk=${entry.burstOk}")
    }

    private class SteppingState(
        var measuredStepMs: Long?,
        var stepsDone: Int = 0,
        var movedSteps: Int = 0,
        var reversals: Int = 0,
        var lastDirection: Int = 0,
        var initialRemainingMs: Long = Long.MIN_VALUE,
        var deadAckRetries: Int = 0,
        val startedAtMs: Long,
        /** Direction step measured by a probe press this seek. */
        var probed: Boolean = false,
        /** Trust stage: max presses in the next batch. */
        var stageCap: Int = SeekLogic.BATCH_STAGE_START,
        var batchDisabled: Boolean = false,
        var batchFullAck: Boolean = false,
        var batchBad: Boolean = false,
        var coalescedBatches: Int = 0
    ) {
        /** Learn burstOk only on a clean full-ack batch seek. */
        val burstOkToLearn: Boolean
            get() = batchFullAck && !batchBad
    }

    private fun attemptStepping(
        route: SeekLogic.Route, next: () -> Unit
    ) {
        val cached = learned?.takeIf {
            it.routeName == route.cacheName &&
                !it.isExpired(clock.nowMs())
        }
        val state = SteppingState(
            // Legacy generic step is a single-step hint; the
            // probe press re-measures this direction before
            // any batch is planned from it.
            measuredStepMs = cached?.stepMs?.takeIf { it > 0L },
            startedAtMs = clock.nowMs(),
            stageCap = if (cached?.burstOk == true &&
                (cached.stepForwardMs > 0L ||
                    cached.stepBackwardMs > 0L)
            ) {
                SeekLogic.BATCH_STAGE_TRUSTED
            } else SeekLogic.BATCH_STAGE_START)
        stepLoop(route, state, next)
    }

    private fun stepLoop(
        route: SeekLogic.Route, state: SteppingState,
        next: () -> Unit
    ) {
        if (cancelled || finished) return
        if (clock.nowMs() - state.startedAtMs >
            SeekLogic.STEPPING_MAX_MS
        ) {
            steppingDone(route, state, next); return
        }
        val sample = port.sample()
        if (sample == null) {
            sawInconclusive = true
            steppingDone(route, state, next); return
        }
        val now = clock.nowMs()
        val projected = sample.projectedAt(now)
        val remaining = targetMs - projected
        if (state.initialRemainingMs == Long.MIN_VALUE) {
            state.initialRemainingMs = remaining
            if (seekDistanceMs == 0L) {
                seekDistanceMs = kotlin.math.abs(remaining)
            }
            // Direction is known now: prefer its learned step
            // over any legacy generic hint (asymmetric players).
            val cached = learned?.takeIf {
                it.routeName == route.cacheName &&
                    !it.isExpired(now)
            }
            val directionStep =
                cached?.directionStepMs(remaining > 0)
            if (directionStep != null) {
                state.measuredStepMs = directionStep
            } else if (cached?.burstOk == true) {
                // Burst trust was earned in the other
                // direction only: re-stage from the start.
                state.stageCap = SeekLogic.BATCH_STAGE_START
            }
        }
        val decision = SeekLogic.decideStep(
            remaining, state.measuredStepMs, projected, durationMs,
            state.stepsDone,
            SeekLogic.maxStepsFor(
                state.initialRemainingMs, state.measuredStepMs),
            state.reversals, state.lastDirection)
        when (decision) {
            is SeekLogic.StepDecision.Done -> {
                if (state.movedSteps > 0) {
                    learnIfProven(
                        route, "stepping",
                        state.measuredStepMs ?: 0L,
                        forward = state.lastDirection > 0,
                        burstOk = state.burstOkToLearn)
                    finish(Outcome.CONFIRMED, route)
                } else {
                    // Already at target; nothing proven.
                    finish(Outcome.APPROX, route)
                }
            }
            is SeekLogic.StepDecision.Approx,
            is SeekLogic.StepDecision.Exhausted ->
                steppingDone(route, state, next)
            is SeekLogic.StepDecision.Step -> {
                val forward = decision.forward
                val direction = if (forward) 1 else -1
                if (state.lastDirection != 0 &&
                    direction != state.lastDirection
                ) {
                    state.reversals++
                    // Reverse direction: its step is unprobed
                    // and trust resets to the first stage.
                    state.probed = false
                    state.stageCap = SeekLogic.BATCH_STAGE_START
                    state.measuredStepMs = learned?.takeIf {
                        it.routeName == route.cacheName &&
                            !it.isExpired(now)
                    }?.directionStepMs(forward)
                }
                state.lastDirection = direction
                val maxSteps = SeekLogic.maxStepsFor(
                    state.initialRemainingMs, state.measuredStepMs)
                val batchCount = if (route.batchable &&
                    state.probed && !state.batchDisabled
                ) {
                    SeekLogic.planBatch(
                        remaining, state.measuredStepMs,
                        state.stageCap,
                        maxSteps - state.stepsDone,
                        projected, durationMs)
                } else 0
                if (batchCount >= 2) {
                    val sent = port.stepBatch(
                        route, forward, batchCount)
                    if (sent <= 0) {
                        approxOnly = false
                        diag(
                            "seekDiag gen=$generation pkg=$pkg " +
                                "route=${route.cacheName} " +
                                "result=batch-dispatch-fail " +
                                "presses=0")
                        steppingDone(route, state, next); return
                    }
                    state.stepsDone += sent
                    totalPresses += sent
                    diag(
                        "seekDiag gen=$generation pkg=$pkg " +
                            "route=${route.cacheName} " +
                            "event=batch presses=$sent " +
                            "stage=${state.stageCap} " +
                            "totalPresses=$totalPresses")
                    ackBatch(
                        route, state, sample, forward, sent,
                        0, next, Long.MIN_VALUE, clock.nowMs())
                    return
                }
                if (!port.step(route, forward)) {
                    approxOnly = false
                    diag(
                        "seekDiag gen=$generation pkg=$pkg " +
                            "route=${route.cacheName} " +
                            "result=step-dispatch-fail")
                    steppingDone(route, state, next); return
                }
                state.stepsDone++
                totalPresses++
                ackStep(route, state, sample, forward, 0, next)
            }
        }
    }

    private fun ackStep(
        route: SeekLogic.Route, state: SteppingState,
        beforeStep: SeekLogic.RawSample, forward: Boolean,
        checkIndex: Int, next: () -> Unit
    ) {
        // Faster ack poll: a landed step usually shows in the
        // first sample; waiting 150ms per press was the crawl.
        val offsets = listOf(60L, 140L, 280L, 450L, 700L)
        if (checkIndex >= offsets.size) {
            // No movement acknowledgement on this route.
            val after = port.sample()
            val fresh = after != null &&
                after.updateTimeMs > beforeStep.updateTimeMs
            if (fresh) {
                sawDeadEvidence = true
                approxOnly = false
            } else {
                sawInconclusive = true
            }
            diag(
                "seekDiag gen=$generation pkg=$pkg " +
                    "route=${route.cacheName} result=step-no-ack " +
                    "steps=${state.stepsDone} fresh=$fresh")
            if (state.movedSteps > 0 && state.deadAckRetries < 1) {
                state.deadAckRetries++
                stepLoop(route, state, next)
            } else {
                steppingDone(route, state, next)
            }
            return
        }
        val delay = if (checkIndex == 0) offsets[0]
        else offsets[checkIndex] - offsets[checkIndex - 1]
        scheduler.post(delay) {
            if (cancelled || finished) return@post
            val after = port.sample()
            if (after == null) {
                ackStep(
                    route, state, beforeStep, forward,
                    checkIndex + 1, next)
                return@post
            }
            if (kotlin.math.abs(after.speed) >= 3f && after.playing) {
                // Scan mode, not a discrete step: stop and abort
                // this route rather than racing past the target.
                port.step(route, !forward)
                totalPresses++
                diag(
                    "seekDiag gen=$generation pkg=$pkg " +
                        "route=${route.cacheName} result=scan-abort")
                sawInconclusive = true
                steppingDone(route, state, next)
                return@post
            }
            val movement = SeekLogic.movementAckMs(
                beforeStep, after, forward)
            if (movement >= 1000L) {
                anyMovement = true
                state.movedSteps++
                state.deadAckRetries = 0
                SeekLogic.measureStepMs(beforeStep, after, forward)
                    ?.let { measured ->
                        val cachedStep = state.measuredStepMs
                        if (!state.probed && cachedStep != null &&
                            kotlin.math.abs(measured - cachedStep) >
                            cachedStep / 4
                        ) {
                            // Step size changed since the cache
                            // was learned: trusted stage is void,
                            // re-stage from the first batch size.
                            state.stageCap =
                                SeekLogic.BATCH_STAGE_START
                        }
                        state.measuredStepMs = measured
                        state.probed = true
                    }
                diag(
                    "seekDiag gen=$generation pkg=$pkg " +
                        "route=${route.cacheName} result=step-ack " +
                        "presses=1 steps=${state.stepsDone} " +
                        "stepBucket=${SeekLogic.bucket(
                            state.measuredStepMs ?: 0L)} " +
                        "rawAfterBucket=" +
                        "${SeekLogic.bucket(after.positionMs)}")
                stepLoop(route, state, next)
            } else if (movement <= -1000L) {
                diag(
                    "seekDiag gen=$generation pkg=$pkg " +
                        "route=${route.cacheName} " +
                        "result=step-opposite")
                sawInconclusive = true
                steppingDone(route, state, next)
            } else {
                ackStep(
                    route, state, beforeStep, forward,
                    checkIndex + 1, next)
            }
        }
    }

    /**
     * Batch acknowledgement by movement plateau. Full movement
     * acks at the first poll that shows it; short movement
     * acks only once it stops growing (coalesced), then the
     * loop replans from the real position. Trust doubles on
     * full acks, halves on coalescing, and batching switches
     * off after repeated coalescing (singles ack faster).
     */
    private fun ackBatch(
        route: SeekLogic.Route, state: SteppingState,
        beforeBatch: SeekLogic.RawSample, forward: Boolean,
        count: Int, checkIndex: Int, next: () -> Unit,
        lastMovementMs: Long, stableSinceMs: Long
    ) {
        val offsets = listOf(60L, 120L, 220L, 340L, 500L, 700L)
        val stepMs = state.measuredStepMs ?: 0L
        if (checkIndex >= offsets.size) {
            val after = port.sample()
            val movement = after?.let {
                SeekLogic.movementAckMs(beforeBatch, it, forward)
            } ?: 0L
            when (SeekLogic.classifyBatch(movement, count, stepMs)) {
                SeekLogic.BatchAck.COALESCED ->
                    batchCoalesced(
                        route, state, count, movement, next)
                SeekLogic.BatchAck.FULL, SeekLogic.BatchAck.OVERSHOOT ->
                    batchMoved(
                        route, state, count, movement, next)
                else -> {
                    val fresh = after != null &&
                        after.updateTimeMs > beforeBatch.updateTimeMs
                    if (fresh) {
                        sawDeadEvidence = true
                        approxOnly = false
                    } else {
                        sawInconclusive = true
                    }
                    state.batchDisabled = true
                    state.batchBad = true
                    diag(
                        "seekDiag gen=$generation pkg=$pkg " +
                            "route=${route.cacheName} " +
                            "result=batch-no-ack presses=$count " +
                            "steps=${state.stepsDone} fresh=$fresh")
                    if (state.movedSteps > 0 &&
                        state.deadAckRetries < 1
                    ) {
                        state.deadAckRetries++
                        stepLoop(route, state, next)
                    } else {
                        steppingDone(route, state, next)
                    }
                }
            }
            return
        }
        val delay = if (checkIndex == 0) offsets[0]
        else offsets[checkIndex] - offsets[checkIndex - 1]
        scheduler.post(delay) {
            if (cancelled || finished) return@post
            val after = port.sample()
            if (after == null) {
                ackBatch(
                    route, state, beforeBatch, forward, count,
                    checkIndex + 1, next,
                    lastMovementMs, stableSinceMs)
                return@post
            }
            if (kotlin.math.abs(after.speed) >= 3f && after.playing) {
                port.step(route, !forward)
                totalPresses++
                diag(
                    "seekDiag gen=$generation pkg=$pkg " +
                        "route=${route.cacheName} " +
                        "result=scan-abort presses=$count")
                sawInconclusive = true
                steppingDone(route, state, next)
                return@post
            }
            val now = clock.nowMs()
            val movement = SeekLogic.movementAckMs(
                beforeBatch, after, forward)
            val stableSince = if (lastMovementMs == Long.MIN_VALUE ||
                kotlin.math.abs(movement - lastMovementMs) > 300L
            ) now else stableSinceMs
            when (SeekLogic.classifyBatch(movement, count, stepMs)) {
                SeekLogic.BatchAck.FULL,
                SeekLogic.BatchAck.OVERSHOOT ->
                    batchMoved(route, state, count, movement, next)
                SeekLogic.BatchAck.OPPOSITE -> {
                    diag(
                        "seekDiag gen=$generation pkg=$pkg " +
                            "route=${route.cacheName} " +
                            "result=batch-opposite presses=$count")
                    sawInconclusive = true
                    steppingDone(route, state, next)
                }
                SeekLogic.BatchAck.COALESCED ->
                    if (SeekLogic.batchPlateau(
                            movement, stableSince, now)
                    ) {
                        batchCoalesced(
                            route, state, count, movement, next)
                    } else {
                        ackBatch(
                            route, state, beforeBatch, forward,
                            count, checkIndex + 1, next,
                            movement, stableSince)
                    }
                SeekLogic.BatchAck.NONE ->
                    ackBatch(
                        route, state, beforeBatch, forward,
                        count, checkIndex + 1, next,
                        movement, stableSince)
            }
        }
    }

    private fun batchMoved(
        route: SeekLogic.Route, state: SteppingState,
        count: Int, movementMs: Long, next: () -> Unit
    ) {
        val stepMs = state.measuredStepMs ?: 0L
        val overshoot = SeekLogic.classifyBatch(
            movementMs, count, stepMs) ==
            SeekLogic.BatchAck.OVERSHOOT
        anyMovement = true
        state.movedSteps += count
        state.deadAckRetries = 0
        // Effective per-press step from the batch itself.
        val effective = if (count > 0) movementMs / count else 0L
        if (effective in 1000L..60_000L) {
            state.measuredStepMs = effective
        }
        if (overshoot) {
            state.batchBad = true
            state.stageCap = SeekLogic.BATCH_STAGE_START
        } else {
            state.batchFullAck = true
            state.stageCap = minOf(
                SeekLogic.BATCH_STAGE_MAX, state.stageCap * 2)
        }
        diag(
            "seekDiag gen=$generation pkg=$pkg " +
                "route=${route.cacheName} " +
                "result=${if (overshoot) "batch-overshoot"
                else "batch-ack"} presses=$count " +
                "steps=${state.stepsDone} stage=${state.stageCap} " +
                "stepBucket=${SeekLogic.bucket(
                    state.measuredStepMs ?: 0L)}")
        stepLoop(route, state, next)
    }

    private fun batchCoalesced(
        route: SeekLogic.Route, state: SteppingState,
        count: Int, movementMs: Long, next: () -> Unit
    ) {
        anyMovement = true
        val stepMs = state.measuredStepMs ?: 1L
        state.movedSteps +=
            maxOf(1L, movementMs / maxOf(1L, stepMs)).toInt()
        state.deadAckRetries = 0
        state.batchBad = true
        state.coalescedBatches++
        state.stageCap = maxOf(2, state.stageCap / 2)
        if (state.coalescedBatches >= 2) {
            // Presses merge faster than singles ack: finish
            // closed-loop instead of fighting coalescing.
            state.batchDisabled = true
        }
        diag(
            "seekDiag gen=$generation pkg=$pkg " +
                "route=${route.cacheName} " +
                "result=batch-coalesced presses=$count " +
                "steps=${state.stepsDone} stage=${state.stageCap} " +
                "movedBucket=${SeekLogic.bucket(movementMs)}")
        stepLoop(route, state, next)
    }

    private fun steppingDone(
        route: SeekLogic.Route, state: SteppingState,
        next: () -> Unit
    ) {
        if (cancelled || finished) return
        if (state.movedSteps > 0) {
            learnIfProven(
                route, "stepping", state.measuredStepMs ?: 0L,
                forward = state.lastDirection > 0,
                burstOk = state.burstOkToLearn)
            finish(Outcome.APPROX, route)
        } else {
            next()
        }
    }

    private fun finish(outcome: Outcome, route: SeekLogic.Route?) {
        if (finished || cancelled) return
        finished = true
        diag(
            "seekDiag gen=$generation pkg=$pkg event=settle " +
                "route=${route?.cacheName ?: "none"} " +
                "result=${outcome.name.lowercase()} " +
                "presses=$totalPresses " +
                "latencyMs=${clock.nowMs() - startedAtMs}")
        listener.onFinished(generation, outcome, route)
    }
}

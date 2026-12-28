package com.mohnish.island

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * SeekEngine matrix (v4.2.43) with a scripted FakeSession.
 * Invariant under test: displayed error >2s never persists
 * beyond 3s after release; confirm only from raw fresh samples.
 */
class SeekLogicTest {

    // ---------- fakes ----------

    private class FakeClock(var now: Long = 100_000L) :
        SeekEngine.Clock {
        override fun nowMs(): Long = now
    }

    private class FakeScheduler(private val clock: FakeClock) :
        SeekEngine.Scheduler {
        private val queue =
            mutableListOf<Pair<Long, () -> Unit>>()

        override fun post(delayMs: Long, block: () -> Unit) {
            queue += (clock.now + delayMs) to block
        }

        fun advance(ms: Long) {
            val until = clock.now + ms
            while (true) {
                val next = queue.filter { it.first <= until }
                    .minByOrNull { it.first } ?: break
                queue.remove(next)
                clock.now = next.first
                next.second()
            }
            clock.now = until
        }
    }

    private enum class SeekBehaviour { WORK, IGNORE, PARTIAL, SLOW }

    private class FakeSession(
        private val clock: FakeClock,
        private val scheduler: FakeScheduler,
        startPosMs: Long = 30_000L,
        var playing: Boolean = true
    ) : SeekEngine.Port {
        var anchorPos = startPosMs
        var anchorTime = clock.now
        var speed = 1f
        var frozen = false
        var sampleNull = false
        var bufferingUntil = 0L
        var seekBehaviour = SeekBehaviour.WORK
        var slowDelayMs = 1000L
        val stepSizes = mutableMapOf<SeekLogic.Route, Long>()
        val stepSizesForward =
            mutableMapOf<SeekLogic.Route, Long>()
        val stepSizesBackward =
            mutableMapOf<SeekLogic.Route, Long>()
        val unavailableRoutes = mutableSetOf<SeekLogic.Route>()
        val scanRoutes = mutableSetOf<SeekLogic.Route>()
        val seekDispatches = mutableListOf<SeekLogic.Route>()
        val stepDispatches =
            mutableListOf<Pair<SeekLogic.Route, Boolean>>()
        val batchDispatches =
            mutableListOf<Triple<SeekLogic.Route, Boolean, Int>>()
        /** >1: player merges rapid presses (only 1 in N lands). */
        var batchCoalesceDivisor = 1
        var clampDurationMs = 0L
        var minPosMs = startPosMs
        var maxPosMs = startPosMs

        private fun stepSize(
            route: SeekLogic.Route, forward: Boolean
        ): Long = (if (forward) stepSizesForward
            else stepSizesBackward)[route]
            ?: stepSizes[route] ?: 0L

        private fun applySteps(
            route: SeekLogic.Route, forward: Boolean, count: Int
        ) {
            val size = stepSize(route, forward)
            if (size > 0L && count > 0) {
                var pos = projected() +
                    if (forward) size * count else -size * count
                if (clampDurationMs > 0L) {
                    pos = pos.coerceIn(0L, clampDurationMs)
                }
                anchorPos = pos
                anchorTime = clock.now
                minPosMs = minOf(minPosMs, pos)
                maxPosMs = maxOf(maxPosMs, pos)
            }
        }

        private fun projected(): Long = anchorPos +
            if (playing) clock.now - anchorTime else 0L

        override fun sample(): SeekLogic.RawSample? {
            if (sampleNull) return null
            if (frozen) {
                return SeekLogic.RawSample(
                    anchorPos, anchorTime, playing)
            }
            return SeekLogic.RawSample(
                projected(), clock.now, playing,
                buffering = clock.now < bufferingUntil,
                speed = speed)
        }

        override fun seekTo(
            route: SeekLogic.Route, targetMs: Long
        ): Boolean {
            if (route in unavailableRoutes) return false
            seekDispatches += route
            when (seekBehaviour) {
                SeekBehaviour.WORK -> {
                    anchorPos = targetMs; anchorTime = clock.now
                }
                SeekBehaviour.PARTIAL -> {
                    anchorPos = targetMs - 4000L
                    anchorTime = clock.now
                }
                SeekBehaviour.SLOW -> {
                    bufferingUntil = clock.now + slowDelayMs
                    scheduler.post(slowDelayMs) {
                        anchorPos = targetMs
                        anchorTime = clock.now
                    }
                }
                SeekBehaviour.IGNORE -> Unit
            }
            return true
        }

        override fun step(
            route: SeekLogic.Route, forward: Boolean
        ): Boolean {
            if (route in unavailableRoutes) return false
            stepDispatches += route to forward
            if (route in scanRoutes) {
                speed = if (speed >= 3f) 1f else 8f
                return true
            }
            applySteps(route, forward, 1)
            return true
        }

        override fun stepBatch(
            route: SeekLogic.Route, forward: Boolean, count: Int
        ): Int {
            if (route in unavailableRoutes) return 0
            batchDispatches += Triple(route, forward, count)
            if (route in scanRoutes) {
                speed = if (speed >= 3f) 1f else 8f
                return count
            }
            val effective = (count + batchCoalesceDivisor - 1) /
                batchCoalesceDivisor
            applySteps(route, forward, effective)
            return count
        }
    }

    private class Harness(
        val targetMs: Long = 90_000L,
        val durationMs: Long = 240_000L,
        val seekSupported: Boolean = true,
        val learned: SeekLogic.CacheEntry? = null,
        startPosMs: Long = 30_000L,
        playing: Boolean = true,
        val hasNotifStep: Boolean = false
    ) {
        val clock = FakeClock()
        val scheduler = FakeScheduler(clock)
        val session = FakeSession(
            clock, scheduler, startPosMs, playing)
        val outcomes = mutableListOf<SeekEngine.Outcome>()
        val outcomeRoutes = mutableListOf<SeekLogic.Route?>()
        var holdExpired = 0
        val store = mutableMapOf<String, SeekLogic.CacheEntry>()
        val diag = mutableListOf<String>()
        lateinit var engine: SeekEngine

        fun start(): Harness {
            engine = SeekEngine(
                generation = 1, pkg = "com.example.player",
                targetMs = targetMs, durationMs = durationMs,
                seekSupported = seekSupported,
                hasTokenRoute = false, hasNotifStep = hasNotifStep,
                learned = learned, port = session, clock = clock,
                scheduler = scheduler,
                store = object : SeekEngine.RouteStore {
                    override fun learn(
                        pkg: String,
                        entry: SeekLogic.CacheEntry
                    ) { store[pkg] = entry }

                    override fun clear(pkg: String) {
                        store.remove(pkg)
                    }
                },
                diag = { diag += it },
                listener = object : SeekEngine.Listener {
                    override fun onHoldExpired(generation: Int) {
                        holdExpired++
                    }

                    override fun onFinished(
                        generation: Int,
                        outcome: SeekEngine.Outcome,
                        route: SeekLogic.Route?
                    ) {
                        outcomes += outcome
                        outcomeRoutes += route
                    }
                })
            engine.start()
            return this
        }
    }

    // ---------- pure logic ----------

    @Test fun classifyOkDeadInconclusive() {
        val before = SeekLogic.RawSample(30_000, 1000, true)
        // Landed on target trajectory.
        assertEquals(
            SeekLogic.Verdict.OK,
            SeekLogic.classify(
                before, 90_000, 1000,
                SeekLogic.RawSample(90_400, 1400, true), 1400))
        // Still on no-seek trajectory, far from target.
        assertEquals(
            SeekLogic.Verdict.DEAD,
            SeekLogic.classify(
                before, 90_000, 1000,
                SeekLogic.RawSample(30_400, 1400, true), 1400))
        // No post-dispatch sample yet.
        assertEquals(
            SeekLogic.Verdict.INCONCLUSIVE,
            SeekLogic.classify(
                before, 90_000, 1000,
                SeekLogic.RawSample(30_000, 1000, true), 1400))
        // Buffering, stale, and -1 samples never classify.
        assertEquals(
            SeekLogic.Verdict.INCONCLUSIVE,
            SeekLogic.classify(
                before, 90_000, 1000,
                SeekLogic.RawSample(
                    30_400, 1400, true, buffering = true), 1400))
        assertEquals(
            SeekLogic.Verdict.INCONCLUSIVE,
            SeekLogic.classify(
                before, 90_000, 1000,
                SeekLogic.RawSample(30_400, 1400, true), 9000))
        assertEquals(
            SeekLogic.Verdict.INCONCLUSIVE,
            SeekLogic.classify(
                before, 90_000, 1000,
                SeekLogic.RawSample(-1, 1400, true), 1400))
        // Partial/keyframe landing: accept actual, do not step.
        assertEquals(
            SeekLogic.Verdict.PARTIAL,
            SeekLogic.classify(
                before, 90_000, 1000,
                SeekLogic.RawSample(86_400, 1400, true), 1400))
    }

    @Test fun displayHoldExpiresAtThreeSeconds() {
        // Error >2s never persists beyond 3s after release.
        assertEquals(
            92_999L,
            SeekLogic.displayPositionMs(
                90_000, 0, 2999, 32_999, playing = true))
        assertEquals(
            33_000L,
            SeekLogic.displayPositionMs(
                90_000, 0, 3000, 33_000, playing = true))
        assertEquals(
            90_000L,
            SeekLogic.displayPositionMs(
                90_000, 0, 1000, 31_000, playing = false))
    }

    @Test fun routeOrderAndCacheTtl() {
        val now = 10_000_000_000L
        val learned = SeekLogic.CacheEntry(
            "step-button", "stepping", now - 1000, 10_000)
        assertEquals(
            SeekLogic.Route.STEP_BUTTON,
            SeekLogic.routeOrder(
                learned, now, true, false, false).first())
        // Valid none: no routes (seekbar disabled).
        val none = SeekLogic.CacheEntry(
            "none", "all-dead", now - 1000)
        assertTrue(
            SeekLogic.routeOrder(
                none, now, true, false, false).isEmpty())
        // Expired none re-probes.
        val oldNone = SeekLogic.CacheEntry(
            "none", "all-dead",
            now - SeekLogic.NONE_TTL_MS - 1)
        assertEquals(
            SeekLogic.Route.SESSION,
            SeekLogic.routeOrder(
                oldNone, now, true, false, false).first())
        // Legacy poisoned values are expired hints: fresh
        // session route is re-probed first, not stepping-first.
        val legacy = SeekLogic.CacheEntry.decode("session-dead")
        assertEquals(
            SeekLogic.Route.SESSION,
            SeekLogic.routeOrder(
                legacy, now, true, false, false).first())
        // Unsupported seekTo: stepping routes only.
        assertFalse(
            SeekLogic.Route.SESSION in SeekLogic.routeOrder(
                null, now, false, false, false))
        // Encode/decode round trip.
        assertEquals(
            learned,
            SeekLogic.CacheEntry.decode(learned.encode()))
    }

    @Test fun decideStepGuards() {
        fun decide(
            remaining: Long, measured: Long?,
            projected: Long = 30_000, duration: Long = 240_000,
            reversals: Int = 0, lastDir: Int = 0
        ) = SeekLogic.decideStep(
            remaining, measured, projected, duration,
            stepsDone = 0, maxSteps = 40,
            reversals = reversals, lastDirection = lastDir)

        assertEquals(
            SeekLogic.StepDecision.Done, decide(1000, 10_000))
        // Half-step remainder: stepping lands no closer.
        assertEquals(
            SeekLogic.StepDecision.Approx, decide(4000, 10_000))
        // Never knowingly cross the target by > done tol.
        assertEquals(
            SeekLogic.StepDecision.Approx, decide(6000, 10_000))
        assertEquals(
            SeekLogic.StepDecision.Step(true),
            decide(9000, 10_000))
        // Small remainder, unknown step: never probe blind.
        assertEquals(
            SeekLogic.StepDecision.Approx, decide(3000, null))
        assertEquals(
            SeekLogic.StepDecision.Step(true),
            decide(60_000, null))
        assertEquals(
            SeekLogic.StepDecision.Step(false),
            decide(-60_000, 10_000))
        // No ping-pong after one reversal.
        assertEquals(
            SeekLogic.StepDecision.Approx,
            decide(-20_000, 10_000, reversals = 1, lastDir = 1))
        // Boundary: do not step into the next track.
        assertEquals(
            SeekLogic.StepDecision.Approx,
            decide(
                8000, 10_000, projected = 235_000,
                duration = 240_000))
    }

    @Test fun openLogicDecisions() {
        assertEquals(
            MediaOpenLogic.Decision.CONFIRMED,
            MediaOpenLogic.decide(0, 3, "com.a", "com.a"))
        assertEquals(
            MediaOpenLogic.Decision.NEXT_ROUTE,
            MediaOpenLogic.decide(0, 3, "com.b", "com.a"))
        assertEquals(
            MediaOpenLogic.Decision.NEXT_ROUTE,
            MediaOpenLogic.decide(0, 3, null, "com.a"))
        assertEquals(
            MediaOpenLogic.Decision.UNCONFIRMED_FINAL,
            MediaOpenLogic.decide(2, 3, null, "com.a"))
    }

    // ---------- engine matrix ----------

    @Test fun sessionSeekWorksAndLearns() {
        val h = Harness().start()
        h.scheduler.advance(400)
        assertEquals(
            listOf(SeekEngine.Outcome.CONFIRMED), h.outcomes)
        assertEquals(
            "session", h.store["com.example.player"]?.routeName)
        assertEquals(0, h.holdExpired)
    }

    @Test fun pausedSeekWorks() {
        val h = Harness(playing = false).start()
        h.scheduler.advance(400)
        assertEquals(
            listOf(SeekEngine.Outcome.CONFIRMED), h.outcomes)
    }

    @Test fun deadSessionSteppingTransportWorks() {
        val h = Harness()
        h.session.seekBehaviour = SeekBehaviour.IGNORE
        h.session.stepSizes[SeekLogic.Route.STEP_TRANSPORT] =
            10_000L
        h.start()
        h.scheduler.advance(5000)
        assertEquals(
            listOf(SeekEngine.Outcome.CONFIRMED), h.outcomes)
        assertEquals(
            SeekLogic.Route.STEP_TRANSPORT,
            h.outcomeRoutes.first())
        val entry = h.store["com.example.player"]
        assertEquals("step-transport", entry?.routeName)
        assertEquals(10_000L, entry?.stepMs)
    }

    @Test fun deadSessionBackwardSteppingAsymmetric() {
        val h = Harness(
            targetMs = 30_000, startPosMs = 90_000)
        h.session.seekBehaviour = SeekBehaviour.IGNORE
        // ExoPlayer-style asymmetry: back step is only 5s.
        h.session.stepSizes[SeekLogic.Route.STEP_BUTTON] = 5000L
        h.session.unavailableRoutes +=
            SeekLogic.Route.STEP_TRANSPORT
        h.start()
        h.scheduler.advance(10_000)
        assertTrue(h.outcomes.first() in listOf(
            SeekEngine.Outcome.CONFIRMED,
            SeekEngine.Outcome.APPROX))
        assertEquals(
            "step-button",
            h.store["com.example.player"]?.routeName)
        assertEquals(
            5000L, h.store["com.example.player"]?.stepMs)
    }

    @Test fun everythingDeadHonestFailureAndNoneCache() {
        val h = Harness()
        h.session.seekBehaviour = SeekBehaviour.IGNORE
        h.start()
        h.scheduler.advance(20_000)
        assertEquals(
            listOf(SeekEngine.Outcome.FAILED_DEAD), h.outcomes)
        assertEquals(
            "none", h.store["com.example.player"]?.routeName)
        // Every stepping route was movement-acked before dying,
        // plus one fresh session retry.
        assertTrue(
            h.session.stepDispatches.map { it.first }
                .containsAll(listOf(
                    SeekLogic.Route.STEP_TRANSPORT,
                    SeekLogic.Route.STEP_BUTTON,
                    SeekLogic.Route.STEP_KEY)))
        assertEquals(2, h.session.seekDispatches.size)
        // Structure-only bucketed diag.
        assertTrue(h.diag.all { it.startsWith("seekDiag") })
        assertTrue(h.diag.any { it.contains("targetBucket=") })
    }

    @Test fun frozenReportsFailNotDead() {
        val h = Harness()
        h.session.frozen = true
        h.session.seekBehaviour = SeekBehaviour.IGNORE
        h.start()
        h.scheduler.advance(30_000)
        assertEquals(
            listOf(SeekEngine.Outcome.FAILED), h.outcomes)
        assertFalse(
            h.store["com.example.player"]?.routeName == "none")
        assertEquals(1, h.holdExpired)
    }

    @Test fun smallIgnoredSeekApproxNoLearnNoStepping() {
        val h = Harness(targetMs = 32_000)
        h.session.seekBehaviour = SeekBehaviour.IGNORE
        h.start()
        h.scheduler.advance(5000)
        assertEquals(
            listOf(SeekEngine.Outcome.APPROX), h.outcomes)
        assertTrue(h.store.isEmpty())
        assertTrue(h.session.stepDispatches.isEmpty())
    }

    @Test fun slowSeekConfirmsWithinWindow() {
        val h = Harness()
        h.session.seekBehaviour = SeekBehaviour.SLOW
        h.session.slowDelayMs = 1000L
        h.start()
        h.scheduler.advance(2000)
        assertEquals(
            listOf(SeekEngine.Outcome.CONFIRMED), h.outcomes)
    }

    @Test fun slowBufferingSeekExtendsVerify() {
        val h = Harness()
        h.session.seekBehaviour = SeekBehaviour.SLOW
        h.session.slowDelayMs = 1800L
        h.start()
        h.scheduler.advance(4000)
        assertEquals(
            listOf(SeekEngine.Outcome.CONFIRMED), h.outcomes)
    }

    @Test fun partialSeekAcceptedNoStepping() {
        val h = Harness()
        h.session.seekBehaviour = SeekBehaviour.PARTIAL
        h.start()
        h.scheduler.advance(2000)
        assertEquals(
            listOf(SeekEngine.Outcome.APPROX), h.outcomes)
        assertTrue(h.session.stepDispatches.isEmpty())
        assertEquals(
            "session", h.store["com.example.player"]?.routeName)
    }

    @Test fun unsupportedSeekSteppingFirst() {
        val h = Harness(seekSupported = false)
        h.session.stepSizes[SeekLogic.Route.STEP_TRANSPORT] =
            15_000L
        h.start()
        h.scheduler.advance(5000)
        assertTrue(h.session.seekDispatches.isEmpty())
        assertEquals(
            listOf(SeekEngine.Outcome.CONFIRMED), h.outcomes)
    }

    @Test fun learnedSteppingRouteFirstSecondSeek() {
        val learned = SeekLogic.CacheEntry(
            "step-button", "stepping",
            100_000L - 1000, 10_000L)
        val h = Harness(learned = learned)
        h.session.seekBehaviour = SeekBehaviour.IGNORE
        h.session.stepSizes[SeekLogic.Route.STEP_BUTTON] =
            10_000L
        h.start()
        h.scheduler.advance(5000)
        assertTrue(h.session.seekDispatches.isEmpty())
        assertEquals(
            SeekLogic.Route.STEP_BUTTON,
            h.session.stepDispatches.first().first)
        assertEquals(
            listOf(SeekEngine.Outcome.CONFIRMED), h.outcomes)
    }

    @Test fun scanRouteAbortsToNextRoute() {
        val h = Harness()
        h.session.seekBehaviour = SeekBehaviour.IGNORE
        h.session.scanRoutes += SeekLogic.Route.STEP_TRANSPORT
        h.session.stepSizes[SeekLogic.Route.STEP_BUTTON] =
            10_000L
        h.start()
        h.scheduler.advance(10_000)
        assertEquals(
            listOf(SeekEngine.Outcome.CONFIRMED), h.outcomes)
        assertEquals(
            SeekLogic.Route.STEP_BUTTON,
            h.outcomeRoutes.first())
    }

    @Test fun supersededEngineNeverFinishes() {
        val h = Harness()
        h.session.seekBehaviour = SeekBehaviour.IGNORE
        h.start()
        h.scheduler.advance(200)
        h.engine.cancel()
        h.scheduler.advance(30_000)
        assertTrue(h.outcomes.isEmpty())
        assertEquals(0, h.holdExpired)
    }

    @Test fun sessionGoneFailsNotDead() {
        val h = Harness()
        h.session.sampleNull = true
        h.start()
        h.scheduler.advance(30_000)
        assertEquals(
            listOf(SeekEngine.Outcome.FAILED), h.outcomes)
    }

    @Test fun validNoneCacheDisablesImmediately() {
        val learned = SeekLogic.CacheEntry(
            "none", "all-dead", 100_000L - 1000)
        val h = Harness(learned = learned).start()
        h.scheduler.advance(1000)
        assertEquals(
            listOf(SeekEngine.Outcome.FAILED_DEAD), h.outcomes)
        assertTrue(h.session.seekDispatches.isEmpty())
        assertTrue(h.session.stepDispatches.isEmpty())
    }

    // ---------- batch optimisation ----------

    @Test fun planBatchReserveStageAndBoundaries() {
        fun plan(
            remaining: Long, step: Long? = 5000, cap: Int = 64,
            stepsLeft: Int = 96, projected: Long = 30_000,
            duration: Long = 240_000
        ) = SeekLogic.planBatch(
            remaining, step, cap, stepsLeft, projected, duration)

        // 40 steps away, reserve 2 for closed-loop finish.
        assertEquals(38, plan(200_000))
        // Trust stage caps the batch.
        assertEquals(4, plan(200_000, cap = 4))
        assertEquals(16, plan(200_000, cap = 16))
        // Reserve eats small remainders: single-step finish.
        assertEquals(0, plan(15_000))
        assertEquals(0, plan(10_000))
        assertEquals(2, plan(20_000))
        // Press budget reserve too.
        assertEquals(0, plan(200_000, stepsLeft = 3))
        assertEquals(2, plan(200_000, stepsLeft = 4))
        // Unknown step never batches.
        assertEquals(0, plan(200_000, step = null))
        // Forward boundary: never plan into the next track.
        assertEquals(
            7, plan(200_000, projected = 200_000))
        // Backward boundary: never plan before 0.
        assertEquals(
            4, plan(-200_000, projected = 20_000))
        assertEquals(
            38, plan(-200_000, projected = 235_000))
        // Batch ack classification: one coalesced press in a
        // big batch is still detected.
        assertEquals(
            SeekLogic.BatchAck.FULL,
            SeekLogic.classifyBatch(80_000, 16, 5000))
        assertEquals(
            SeekLogic.BatchAck.COALESCED,
            SeekLogic.classifyBatch(75_000, 16, 5000))
        assertEquals(
            SeekLogic.BatchAck.OVERSHOOT,
            SeekLogic.classifyBatch(90_000, 16, 5000))
        assertEquals(
            SeekLogic.BatchAck.NONE,
            SeekLogic.classifyBatch(0, 16, 5000))
        assertEquals(96, SeekLogic.MAX_STEPS)
    }

    @Test fun cacheV3DirectionStepBurstAndLegacyDecode() {
        val entry = SeekLogic.CacheEntry(
            "step-button", "stepping", 123_000, stepMs = 5000,
            stepForwardMs = 10_000, stepBackwardMs = 5000,
            burstOk = true)
        assertEquals(
            entry, SeekLogic.CacheEntry.decode(entry.encode()))
        assertEquals(10_000L, entry.directionStepMs(true))
        assertEquals(5000L, entry.directionStepMs(false))
        // Legacy v2: generic step hint only, no direction
        // trust, no burst trust.
        val legacy = SeekLogic.CacheEntry.decode(
            "step-button|stepping|123000|10000")
        assertEquals(10_000L, legacy?.stepMs)
        assertEquals(null, legacy?.directionStepMs(true))
        assertEquals(null, legacy?.directionStepMs(false))
        assertEquals(false, legacy?.burstOk)
    }

    @Test fun displayGlidesSmoothlyNoStepwiseCrawl() {
        // Song near end dragged back: 235s -> 35s. Real
        // position crawls stepwise behind; display must glide
        // monotonically to target in DISPLAY_ANIM_MS and then
        // hold the target timeline, never showing the crawl.
        val start = 235_000L
        val target = 35_000L
        var prev = Long.MAX_VALUE
        var at16 = 0L
        for (now in 0L..1000L step 16L) {
            val realStepwise = start - (now / 200L) * 5000L
            val shown = SeekLogic.displayPositionMs(
                start, target, 0L, now, realStepwise,
                playing = true)
            if (now <= SeekLogic.DISPLAY_ANIM_MS) {
                assertTrue("monotonic glide at $now", shown <= prev)
            } else {
                // Landed: target timeline advancing with
                // playback, never the stepwise real position.
                assertEquals(target + now, shown)
            }
            if (prev != Long.MAX_VALUE &&
                now <= SeekLogic.DISPLAY_ANIM_MS) {
                // Smooth: no jump bigger than one glide frame.
                assertTrue(
                    "no jump at $now", prev - shown <= 20_000L)
            }
            if (now == 16L) at16 = shown
            prev = shown
        }
        // Moving immediately, landed by the anim budget, then
        // target + playback elapsed (pending hold, no crawl).
        assertTrue(at16 < start)
        assertEquals(
            target + SeekLogic.DISPLAY_ANIM_MS,
            SeekLogic.displayPositionMs(
                start, target, 0L, SeekLogic.DISPLAY_ANIM_MS,
                200_000, playing = true))
        assertEquals(
            target + 1000L,
            SeekLogic.displayPositionMs(
                start, target, 0L, 1000, 180_000,
                playing = true))
        // Scrubbed release: start == target, no jump back.
        assertEquals(
            target,
            SeekLogic.displayPositionMs(
                target, target, 0L, 0, start, playing = false))
        // Hold expiry still reverts honestly to real.
        assertEquals(
            180_000L,
            SeekLogic.displayPositionMs(
                start, target, 0L,
                SeekLogic.DISPLAY_HOLD_MAX_MS, 180_000,
                playing = true))
    }

    @Test fun fortyStepBackwardNearEndSettlesUnder2500() {
        // Owner case: near the end (235s/240s), dragged back
        // to 35s on a 5s-step app = 40 presses, session dead.
        val h = Harness(
            targetMs = 35_000, durationMs = 240_000,
            startPosMs = 235_000)
        h.session.seekBehaviour = SeekBehaviour.IGNORE
        h.session.stepSizes[SeekLogic.Route.STEP_TRANSPORT] =
            5000L
        h.session.clampDurationMs = 240_000L
        h.start()
        h.scheduler.advance(2499)
        assertEquals(
            listOf(SeekEngine.Outcome.CONFIRMED), h.outcomes)
        // Probe -> staged batches 4,8,16,9 -> 2 closed-loop.
        assertEquals(
            listOf(4, 8, 16, 9),
            h.session.batchDispatches.map { it.third })
        assertTrue(h.session.batchDispatches.all {
            it.first == SeekLogic.Route.STEP_TRANSPORT && !it.second
        })
        // 40 presses total, never overshot below the target.
        assertTrue(h.diag.any {
            it.contains("event=settle") &&
                it.contains("presses=40")
        })
        assertTrue(h.session.minPosMs >= 35_000L - 1500L)
        assertTrue(h.session.maxPosMs <= 240_000L)
        val entry = h.store["com.example.player"]
        assertEquals(5000L, entry?.stepBackwardMs)
        assertEquals(true, entry?.burstOk)
    }

    @Test fun coalescedBatchReplansNoOvershoot() {
        // Player merges rapid presses: only half land.
        val h = Harness(
            targetMs = 190_000, durationMs = 240_000,
            startPosMs = 30_000)
        h.session.seekBehaviour = SeekBehaviour.IGNORE
        h.session.stepSizes[SeekLogic.Route.STEP_BUTTON] =
            10_000L
        h.session.unavailableRoutes +=
            SeekLogic.Route.STEP_TRANSPORT
        h.session.batchCoalesceDivisor = 2
        h.session.clampDurationMs = 240_000L
        h.start()
        h.scheduler.advance(10_000)
        assertTrue(h.outcomes.first() in listOf(
            SeekEngine.Outcome.CONFIRMED,
            SeekEngine.Outcome.APPROX))
        // Never crossed the target, coalescing was detected
        // and burst trust was NOT learned.
        assertTrue(h.session.maxPosMs <= 190_000L + 1500L)
        assertTrue(h.diag.any {
            it.contains("result=batch-coalesced")
        })
        assertEquals(
            false, h.store["com.example.player"]?.burstOk)
        assertEquals(
            10_000L,
            h.store["com.example.player"]?.stepForwardMs)
    }

    @Test fun asymmetricDirectionStepsAndTrustedStage() {
        val learned = SeekLogic.CacheEntry(
            "step-button", "stepping", 100_000L - 1000,
            stepMs = 5000, stepForwardMs = 10_000,
            stepBackwardMs = 5000, burstOk = true)
        // Backward: plans from the 5s back-step, trusted
        // stage 16 after the probe.
        val back = Harness(
            targetMs = 90_000, durationMs = 240_000,
            startPosMs = 190_000, learned = learned,
            playing = false)
        back.session.seekBehaviour = SeekBehaviour.IGNORE
        back.session.stepSizesForward[
            SeekLogic.Route.STEP_BUTTON] = 10_000L
        back.session.stepSizesBackward[
            SeekLogic.Route.STEP_BUTTON] = 5000L
        back.start()
        back.scheduler.advance(2499)
        assertEquals(
            listOf(SeekEngine.Outcome.CONFIRMED), back.outcomes)
        assertEquals(
            16, back.session.batchDispatches.first().third)
        // Other direction's step preserved, burst re-learned.
        val entry = back.store["com.example.player"]
        assertEquals(10_000L, entry?.stepForwardMs)
        assertEquals(5000L, entry?.stepBackwardMs)
        assertEquals(true, entry?.burstOk)
        // Forward: plans from the 10s step (smaller batch).
        val fwd = Harness(
            targetMs = 130_000, durationMs = 240_000,
            startPosMs = 30_000, learned = learned,
            playing = false)
        fwd.session.seekBehaviour = SeekBehaviour.IGNORE
        fwd.session.stepSizesForward[
            SeekLogic.Route.STEP_BUTTON] = 10_000L
        fwd.session.stepSizesBackward[
            SeekLogic.Route.STEP_BUTTON] = 5000L
        fwd.start()
        fwd.scheduler.advance(2499)
        assertEquals(
            listOf(SeekEngine.Outcome.CONFIRMED), fwd.outcomes)
        assertEquals(
            7, fwd.session.batchDispatches.first().third)
    }

    @Test fun notifAndKeyRoutesNeverBatch() {
        // Notification-action stepping: singles only.
        val notif = Harness(
            targetMs = 90_000, seekSupported = false,
            hasNotifStep = true)
        notif.session.unavailableRoutes +=
            SeekLogic.Route.STEP_TRANSPORT
        notif.session.unavailableRoutes +=
            SeekLogic.Route.STEP_BUTTON
        notif.session.stepSizes[SeekLogic.Route.STEP_NOTIF] =
            10_000L
        notif.start()
        notif.scheduler.advance(5000)
        assertEquals(
            listOf(SeekEngine.Outcome.CONFIRMED), notif.outcomes)
        assertTrue(notif.session.batchDispatches.isEmpty())
        assertTrue(notif.session.stepDispatches.all {
            it.first == SeekLogic.Route.STEP_NOTIF
        })
        // Global-key stepping: singles only.
        val key = Harness(
            targetMs = 90_000, seekSupported = false,
            hasNotifStep = true)
        key.session.unavailableRoutes +=
            SeekLogic.Route.STEP_TRANSPORT
        key.session.unavailableRoutes +=
            SeekLogic.Route.STEP_BUTTON
        key.session.unavailableRoutes +=
            SeekLogic.Route.STEP_NOTIF
        key.session.stepSizes[SeekLogic.Route.STEP_KEY] =
            10_000L
        key.start()
        key.scheduler.advance(5000)
        assertEquals(
            listOf(SeekEngine.Outcome.CONFIRMED), key.outcomes)
        assertTrue(key.session.batchDispatches.isEmpty())
        assertTrue(key.session.stepDispatches.all {
            it.first == SeekLogic.Route.STEP_KEY
        })
    }

    @Test fun boundarySeeksDoNotCrossTrackEnds() {
        // Forward to near the end: no next-track overshoot.
        val fwd = Harness(
            targetMs = 235_000, durationMs = 240_000,
            startPosMs = 200_000)
        fwd.session.seekBehaviour = SeekBehaviour.IGNORE
        fwd.session.stepSizes[SeekLogic.Route.STEP_TRANSPORT] =
            5000L
        fwd.session.clampDurationMs = 240_000L
        fwd.start()
        fwd.scheduler.advance(2499)
        assertEquals(
            listOf(SeekEngine.Outcome.CONFIRMED), fwd.outcomes)
        assertTrue(fwd.session.maxPosMs <= 235_000L + 1500L)
        // Backward to near the start: no before-zero overshoot.
        val back = Harness(
            targetMs = 5000, durationMs = 240_000,
            startPosMs = 40_000)
        back.session.seekBehaviour = SeekBehaviour.IGNORE
        back.session.stepSizes[SeekLogic.Route.STEP_TRANSPORT] =
            5000L
        back.session.clampDurationMs = 240_000L
        back.start()
        back.scheduler.advance(2499)
        assertEquals(
            listOf(SeekEngine.Outcome.CONFIRMED), back.outcomes)
        assertTrue(back.session.minPosMs >= 5000L - 1500L)
    }
}

package com.mohnish.island

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Decide tile: wheel landing maths, fair draws, teams.
 *  Pure logic only — no Compose, no Android. */
class DecisionHelperTest {

    /** Scripted RNG: returns queued values mod bound. */
    private class FakeRng(vararg values: Int) : DecisionRng {
        private val queue = ArrayDeque(values.toList())
        var lastBound = -1
        override fun nextInt(bound: Int): Int {
            lastBound = bound
            val v = if (queue.isEmpty()) 0 else queue.removeFirst()
            return ((v % bound) + bound) % bound
        }
        override fun nextFloat(): Float = 0.5f
    }

    // ---- names ----

    @Test fun parseNamesLinesCommasBlanksDuplicates() {
        assertEquals(
            listOf("Aarav", "Diya", "Aarav", "Kabir"),
            DecisionHelperLogic.parseNames(
                " Aarav \nDiya, Aarav\n\n Kabir "))
        assertEquals(emptyList<String>(),
            DecisionHelperLogic.parseNames(" \n , "))
    }

    @Test fun parseNamesCapsCountAndLength() {
        val many = (1..100).joinToString("\n") { "N$it" }
        assertEquals(DecisionHelperLogic.MAX_NAMES,
            DecisionHelperLogic.parseNames(many).size)
        assertEquals(DecisionHelperLogic.MAX_NAME_CHARS,
            DecisionHelperLogic.parseNames("x".repeat(90))
                .single().length)
    }

    @Test fun namesEncodeDecodeRoundTrip() {
        val names = listOf("Aarav", "Di\\ya", "Kabir")
        assertEquals(names, DecisionHelperLogic.decodeNames(
            DecisionHelperLogic.encodeNames(names)))
        assertEquals(emptyList<String>(),
            DecisionHelperLogic.decodeNames(""))
    }

    // ---- wheel landing: the fairness contract ----

    @Test fun spinAlwaysLandsOnDrawnWinner() {
        for (count in 2..24) {
            for (winner in 0 until count) {
                for (jitter in listOf(-0.35f, 0f, 0.35f)) {
                    val target = DecisionHelperLogic
                        .targetRotation(123.4f, winner, count,
                            jitter = jitter)
                    assertEquals(
                        "count=$count winner=$winner j=$jitter",
                        winner,
                        DecisionHelperLogic
                            .winnerIndexAtRotation(target, count))
                }
            }
        }
    }

    @Test fun spinMovesForwardAtLeastFullTurns() {
        val target = DecisionHelperLogic
            .targetRotation(700f, 0, 6)
        assertTrue(target - 700f >=
            DecisionHelperLogic.SPIN_TURNS * 360f)
        assertTrue(target - 700f <
            (DecisionHelperLogic.SPIN_TURNS + 1) * 360f)
        // Consecutive spins keep accumulating forward.
        val again = DecisionHelperLogic
            .targetRotation(target, 3, 6)
        assertTrue(again > target)
        assertEquals(3, DecisionHelperLogic
            .winnerIndexAtRotation(again, 6))
    }

    @Test fun winnerIndexAtRestAndWrap() {
        // Rotation 0: pointer reads segment 0.
        assertEquals(0, DecisionHelperLogic
            .winnerIndexAtRotation(0f, 6))
        // One full turn changes nothing; negative wraps.
        assertEquals(0, DecisionHelperLogic
            .winnerIndexAtRotation(360f, 6))
        assertEquals(0, DecisionHelperLogic
            .winnerIndexAtRotation(-360f, 6))
        assertEquals(-1, DecisionHelperLogic
            .winnerIndexAtRotation(0f, 0))
    }

    @Test fun decelerationIsMonotonicAndExact() {
        var prev = DecisionHelperLogic.angleAt(0f, 1800f, 0f)
        assertEquals(0f, prev, 0.001f)
        var prevStep = Float.MAX_VALUE
        for (i in 1..20) {
            val angle = DecisionHelperLogic
                .angleAt(0f, 1800f, i / 20f)
            assertTrue(angle > prev)
            // Each step is smaller: pure deceleration.
            assertTrue(angle - prev <= prevStep + 0.001f)
            prevStep = angle - prev
            prev = angle
        }
        assertEquals(1800f, prev, 0.001f)
        assertEquals(0f, DecisionHelperLogic.easeOutQuint(-1f),
            0.001f)
        assertEquals(1f, DecisionHelperLogic.easeOutQuint(2f),
            0.001f)
    }

    @Test fun ticksCountSlicesPassed() {
        // 6 slices: 60 deg each.
        assertEquals(0, DecisionHelperLogic
            .ticksBetween(0f, 59f, 6))
        assertEquals(1, DecisionHelperLogic
            .ticksBetween(0f, 61f, 6))
        assertEquals(6, DecisionHelperLogic
            .ticksBetween(0f, 360f, 6))
        assertEquals(0, DecisionHelperLogic
            .ticksBetween(360f, 0f, 6))
        assertEquals(0, DecisionHelperLogic
            .ticksBetween(0f, 360f, 0))
    }

    @Test fun paletteNeighboursNeverMatch() {
        for (count in 2..40) {
            for (i in 0 until count) {
                val here = DecisionHelperLogic
                    .paletteIndex(i, count)
                val next = DecisionHelperLogic
                    .paletteIndex((i + 1) % count, count)
                assertTrue("count=$count i=$i", here != next)
            }
        }
    }

    @Test fun removeWinnerIsDrawWithoutReplacement() {
        val names = listOf("A", "B", "C")
        assertEquals(listOf("A", "C"),
            DecisionHelperLogic.removeWinner(names, 1))
        assertEquals(names,
            DecisionHelperLogic.removeWinner(names, 9))
        assertEquals(emptyList<String>(),
            DecisionHelperLogic.removeWinner(listOf("A"), 0))
    }

    @Test fun pickIndexUsesFullRange() {
        val rng = FakeRng(5)
        assertEquals(5, DecisionHelperLogic.pickIndex(6, rng))
        assertEquals(6, rng.lastBound)
    }

    // ---- quick tools ----

    @Test fun yesNoAndCoinMapping() {
        assertEquals(DecisionHelperLogic.YesNo.YES,
            DecisionHelperLogic.yesNo(FakeRng(0), false))
        assertEquals(DecisionHelperLogic.YesNo.NO,
            DecisionHelperLogic.yesNo(FakeRng(1), false))
        assertEquals(DecisionHelperLogic.YesNo.MAYBE,
            DecisionHelperLogic.yesNo(FakeRng(2), true))
        // Without Maybe the draw is strictly 50/50.
        val rng = FakeRng(0)
        DecisionHelperLogic.yesNo(rng, false)
        assertEquals(2, rng.lastBound)
        assertEquals(DecisionHelperLogic.CoinSide.HEADS,
            DecisionHelperLogic.coin(FakeRng(0)))
        assertEquals(DecisionHelperLogic.CoinSide.TAILS,
            DecisionHelperLogic.coin(FakeRng(1)))
    }

    @Test fun diceClampAndRange() {
        assertEquals(listOf(1, 6, 3),
            DecisionHelperLogic.rollDice(3, FakeRng(0, 5, 2)))
        assertEquals(1,
            DecisionHelperLogic.rollDice(0, FakeRng(0)).size)
        assertEquals(DecisionHelperLogic.MAX_DICE,
            DecisionHelperLogic.rollDice(99, FakeRng(0)).size)
        val rng = SeededDecisionRng(42)
        repeat(500) {
            DecisionHelperLogic.rollDice(6, rng)
                .forEach { assertTrue(it in 1..6) }
        }
    }

    @Test fun pipsMatchFaces() {
        for (face in 1..6) {
            assertEquals(face,
                DecisionHelperLogic.pips(face).size)
            DecisionHelperLogic.pips(face).forEach { (x, y) ->
                assertTrue(x in 0..2 && y in 0..2)
            }
        }
        assertTrue(DecisionHelperLogic.pips(0).isEmpty())
        assertTrue(DecisionHelperLogic.pips(7).isEmpty())
    }

    @Test fun randomNumberInclusiveSwappedAndSafe() {
        assertEquals(1, DecisionHelperLogic
            .randomNumber(1, 100, FakeRng(0)))
        assertEquals(100, DecisionHelperLogic
            .randomNumber(1, 100, FakeRng(99)))
        // Swapped ends forgiven.
        assertEquals(100, DecisionHelperLogic
            .randomNumber(100, 1, FakeRng(99)))
        assertEquals(7, DecisionHelperLogic
            .randomNumber(7, 7, FakeRng(0)))
        assertEquals(-5, DecisionHelperLogic
            .randomNumber(-5, 5, FakeRng(0)))
        // Full Int span must not overflow or crash.
        val rng = SeededDecisionRng(7)
        repeat(100) {
            DecisionHelperLogic.randomNumber(
                Int.MIN_VALUE, Int.MAX_VALUE, rng)
        }
        val seeded = SeededDecisionRng(99)
        repeat(500) {
            assertTrue(DecisionHelperLogic
                .randomNumber(5, 9, seeded) in 5..9)
        }
    }

    // ---- shuffle / teams ----

    @Test fun shuffleIsPermutationAndDeterministic() {
        val names = (1..20).map { "N$it" }
        val a = DecisionHelperLogic
            .shuffled(names, SeededDecisionRng(123))
        val b = DecisionHelperLogic
            .shuffled(names, SeededDecisionRng(123))
        assertEquals(a, b)
        assertEquals(names.sorted(), a.sorted())
        assertEquals(emptyList<String>(),
            DecisionHelperLogic.shuffled(
                emptyList<String>(), FakeRng(0)))
    }

    @Test fun teamsAreBalancedAndComplete() {
        val names = (1..10).map { "N$it" }
        val teams = DecisionHelperLogic
            .splitTeams(names, 3, SeededDecisionRng(5))
        assertEquals(3, teams.size)
        assertEquals(listOf(3, 3, 4),
            teams.map { it.size }.sorted())
        assertEquals(names.sorted(), teams.flatten().sorted())
        // Even split stays even.
        val even = DecisionHelperLogic
            .splitTeams(names, 2, SeededDecisionRng(5))
        assertEquals(listOf(5, 5), even.map { it.size })
    }

    @Test fun teamsClampAndDegenerateCases() {
        assertEquals(emptyList<List<String>>(),
            DecisionHelperLogic.splitTeams(
                emptyList(), 2, FakeRng(0)))
        // Fewer names than teams: no empty teams.
        val teams = DecisionHelperLogic.splitTeams(
            listOf("A", "B"), 6, SeededDecisionRng(1))
        assertEquals(2, teams.size)
        assertTrue(teams.all { it.size == 1 })
        // Team count clamps into 2..6.
        assertEquals(2, DecisionHelperLogic.splitTeams(
            (1..8).map { "N$it" }, 1, SeededDecisionRng(1)).size)
    }

    @Test fun historyNewestFirstCapped() {
        var history = emptyList<String>()
        repeat(30) { i ->
            history = DecisionHelperLogic
                .pushHistory(history, "R$i")
        }
        assertEquals(20, history.size)
        assertEquals("R29", history.first())
        assertEquals(history, DecisionHelperLogic
            .pushHistory(history, "  "))
    }

    @Test fun seededRngStaysInBounds() {
        val rng = SeededDecisionRng(2026)
        repeat(1000) {
            assertTrue(rng.nextInt(6) in 0..5)
            val f = rng.nextFloat()
            assertTrue(f >= 0f && f < 1f)
        }
    }

    // ---- v4.2.79: migration / series / speeds / sides ----

    @Test fun decideNamesClearedOnceThenKept() {
        // v77 defaults persisted: cleared exactly once.
        assertEquals("", DecisionHelperLogic
            .migratedDecideNames("Aarav\nDiya", false))
        assertEquals("", DecisionHelperLogic
            .migratedDecideNames("", false))
        // After migration user names are never touched.
        assertEquals(null, DecisionHelperLogic
            .migratedDecideNames("Mummy\nPapa", true))
        assertEquals(null, DecisionHelperLogic
            .migratedDecideNames("", true))
    }

    @Test fun bestOfSeriesScoring() {
        var s = DecisionHelperLogic.resetSeries(3)
        assertEquals(2, s.winsNeeded)
        s = DecisionHelperLogic.recordSeries(s, true)
        assertEquals(1, s.aWins)
        assertEquals(null, s.aWon)
        // Maybe scores nobody.
        s = DecisionHelperLogic.recordSeries(s, null)
        assertEquals(1, s.rounds)
        s = DecisionHelperLogic.recordSeries(s, false)
        s = DecisionHelperLogic.recordSeries(s, true)
        assertEquals(true, s.aWon)
        assertTrue(s.complete)
        // Decided series cannot be overturned by more taps.
        val after = DecisionHelperLogic.recordSeries(s, false)
        assertEquals(s, after)
        // Single = first round decides; best of 5 needs 3.
        assertEquals(1, DecisionHelperLogic
            .resetSeries(1).winsNeeded)
        assertEquals(3, DecisionHelperLogic
            .resetSeries(5).winsNeeded)
        // Odd options only; junk normalises to nearest.
        assertEquals(3, DecisionHelperLogic.normalizeBestOf(4))
        assertEquals(1, DecisionHelperLogic.normalizeBestOf(0))
        assertEquals(5, DecisionHelperLogic.normalizeBestOf(99))
        // Reset keeps the chosen best-of, zeroes score.
        val reset = DecisionHelperLogic.resetSeries(s.bestOf)
        assertEquals(3, reset.bestOf)
        assertEquals(0, reset.rounds)
    }

    @Test fun spinSpeedsFeelOnly() {
        val speeds = DecisionHelperLogic.SpinSpeed.entries
        assertEquals(listOf("Slow", "Normal", "Fast"),
            speeds.map { it.label })
        // Faster = shorter duration, more turns.
        assertTrue(speeds[0].durationMs >
            speeds[1].durationMs)
        assertTrue(speeds[1].durationMs >
            speeds[2].durationMs)
        assertTrue(speeds[2].turns > speeds[0].turns)
        // Every speed still lands on the drawn winner.
        for (speed in speeds) {
            val target = DecisionHelperLogic.targetRotation(
                40f, 3, 6, turns = speed.turns, jitter = 0.2f)
            assertEquals(3, DecisionHelperLogic
                .winnerIndexAtRotation(target, 6))
        }
    }

    @Test fun diceSidesAndTotal() {
        assertEquals(listOf(6, 10, 20),
            DecisionHelperLogic.DICE_SIDES)
        assertEquals(20, DecisionHelperLogic
            .normalizeDiceSides(20))
        assertEquals(6, DecisionHelperLogic
            .normalizeDiceSides(7))
        assertEquals(listOf(20, 1), DecisionHelperLogic
            .rollDice(2, FakeRng(19, 0), sides = 20))
        assertEquals(listOf(10), DecisionHelperLogic
            .rollDice(1, FakeRng(9), sides = 10))
        val rng = SeededDecisionRng(3)
        repeat(300) {
            DecisionHelperLogic.rollDice(4, rng, sides = 20)
                .forEach { assertTrue(it in 1..20) }
        }
        assertEquals(11, DecisionHelperLogic
            .diceTotal(listOf(3, 8)))
        assertEquals(0, DecisionHelperLogic
            .diceTotal(emptyList()))
    }

    @Test fun numberNoRepeatSkipsPrevious() {
        // Range 1..3, previous 2: offset 0 -> 1, 1 -> 3.
        assertEquals(1, DecisionHelperLogic
            .randomNumberNoRepeat(1, 3, 2, FakeRng(0)))
        assertEquals(3, DecisionHelperLogic
            .randomNumberNoRepeat(1, 3, 2, FakeRng(1)))
        // Previous at an end.
        assertEquals(2, DecisionHelperLogic
            .randomNumberNoRepeat(1, 3, 1, FakeRng(0)))
        assertEquals(2, DecisionHelperLogic
            .randomNumberNoRepeat(1, 3, 3, FakeRng(1)))
        // No/out-of-range previous = plain draw.
        assertEquals(2, DecisionHelperLogic
            .randomNumberNoRepeat(1, 3, null, FakeRng(1)))
        assertEquals(2, DecisionHelperLogic
            .randomNumberNoRepeat(1, 3, 99, FakeRng(1)))
        // Single-value range cannot avoid itself.
        assertEquals(7, DecisionHelperLogic
            .randomNumberNoRepeat(7, 7, 7, FakeRng(0)))
        // Never repeats over a long seeded run.
        val rng = SeededDecisionRng(11)
        var prev: Int? = null
        repeat(500) {
            val v = DecisionHelperLogic
                .randomNumberNoRepeat(1, 5, prev, rng)
            assertTrue(v in 1..5)
            assertTrue(v != prev)
            prev = v
        }
    }

    @Test fun reshuffleActuallyChanges() {
        val names = listOf("A", "B", "C", "D")
        val previous = listOf(listOf("A", "C"), listOf("B", "D"))
        // Scripted: identity deal (=previous), label-swap
        // deal (same partition), then a real change.
        val rng = FakeRng(3, 2, 1, 0, 0, 0, 1, 1, 1)
        val teams = DecisionHelperLogic
            .reshuffleTeams(names, 2, previous, rng)
        assertEquals(
            setOf(setOf("A", "D"), setOf("B", "C")),
            teams.map { it.toSet() }.toSet())
        // No previous = plain split, still complete.
        val fresh = DecisionHelperLogic.reshuffleTeams(
            names, 2, emptyList(), SeededDecisionRng(2))
        assertEquals(names.sorted(), fresh.flatten().sorted())
        // Order reshuffle differs from previous order.
        assertEquals(listOf("B", "A"), DecisionHelperLogic
            .reshuffledOrder(
                listOf("A", "B"), listOf("A", "B"),
                FakeRng(0)))
        val order = DecisionHelperLogic.reshuffledOrder(
            names, names, SeededDecisionRng(9))
        assertTrue(order != names)
        assertEquals(names.sorted(), order.sorted())
    }

    @Test fun hudHeightsContentSizedPerMode() {
        // No mode keeps the old void-filled 580 sheet;
        // wheel is the tallest stage, dice the shortest.
        for (mode in DecisionMode.entries) {
            val h = DecisionHelperLogic.hudHeightDp(mode)
            assertTrue("$mode $h", h in 340..560)
        }
        assertEquals(438, DecisionHelperLogic
            .hudHeightDp(DecisionMode.WHEEL))
        assertTrue(DecisionHelperLogic.hudHeightDp(
            DecisionMode.WHEEL, editing = true) >
            DecisionHelperLogic.hudHeightDp(
                DecisionMode.WHEEL))
        assertTrue(DecisionHelperLogic.hudHeightDp(
            DecisionMode.DICE) <
            DecisionHelperLogic.hudHeightDp(
                DecisionMode.WHEEL))
        assertTrue(DecisionHelperLogic.hudHeightDp(
            DecisionMode.COIN) <
            DecisionHelperLogic.hudHeightDp(
                DecisionMode.YES_NO))
    }

    @Test fun teamsMembersStoreIndependentOfWheel() {
        // Separate encode slots: writing teams members
        // never changes wheel names and vice versa.
        val wheel = DecisionHelperLogic.encodeNames(
            listOf("Ayush", "Golu"))
        val members = DecisionHelperLogic.encodeNames(
            listOf("Harsh", "Meera", "Kabir"))
        assertEquals(listOf("Ayush", "Golu"),
            DecisionHelperLogic.decodeNames(wheel))
        assertEquals(listOf("Harsh", "Meera", "Kabir"),
            DecisionHelperLogic.decodeNames(members))
        assertTrue(DecisionHelperLogic.DEFAULT_NAMES.isEmpty())
        // Teams split uses members list only.
        val teams = DecisionHelperLogic.splitTeams(
            DecisionHelperLogic.decodeNames(members), 2,
            SeededDecisionRng(3))
        assertEquals(
            setOf("Harsh", "Meera", "Kabir"),
            teams.flatten().toSet())
    }

    @Test fun tileIdentity() {
        assertEquals("decide", DecisionHelper.TILE_KEY)
        assertEquals("Decide", DecisionHelper.TILE_LABEL)
        assertEquals(6, DecisionMode.entries.size)
    }
}

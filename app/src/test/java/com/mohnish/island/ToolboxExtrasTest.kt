package com.mohnish.island

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class ToolboxExtrasTest {

    // Gully Cricket ---------------------------------------------
    private fun play(
        state: GullyCricketLogic.MatchState,
        vararg events: GullyCricketLogic.BallEvent
    ) = events.fold(state) { s, e ->
        GullyCricketLogic.record(s, e)
    }

    @Test fun cricketScoringAndOvers() {
        var s = GullyCricketLogic.newMatch("A", "B", maxOvers = 2)
        s = play(
            s,
            GullyCricketLogic.ball(4),
            GullyCricketLogic.ball(1),
            GullyCricketLogic.wide(),
            GullyCricketLogic.ball(6),
            GullyCricketLogic.wicket(),
            GullyCricketLogic.ball(0),
            GullyCricketLogic.ball(2)
        )
        // 4+1+1wd+6+W+0+2 = 14, 1 wicket, 6 legal balls.
        assertEquals(14, s.current.runs)
        assertEquals(1, s.current.wickets)
        assertEquals(6, s.current.legalBalls)
        assertEquals("1.0", s.current.oversText)
        assertEquals(14.0, s.current.runRate, 0.001)
        assertFalse(s.isInningsComplete())
    }

    @Test fun cricketNoBallAndWideAreNotLegal() {
        var s = GullyCricketLogic.newMatch(maxOvers = 1)
        s = play(
            s,
            GullyCricketLogic.noBall(4),
            GullyCricketLogic.wide(2)
        )
        assertEquals(8, s.current.runs) // 5 + 3
        assertEquals(0, s.current.legalBalls)
        assertEquals(listOf("4nb", "3wd"), s.current.thisOver)
    }

    @Test fun cricketInningsEndsOnOversAndWickets() {
        var s = GullyCricketLogic.newMatch(
            maxOvers = 1, maxWickets = 2
        )
        s = play(
            s,
            GullyCricketLogic.wicket(),
            GullyCricketLogic.wicket()
        )
        assertTrue(s.isInningsComplete())
        // Further balls are no-ops until next innings.
        val after = play(s, GullyCricketLogic.ball(6))
        assertEquals(s, after)
    }

    @Test fun cricketChaseWinByWickets() {
        var s = GullyCricketLogic.newMatch(
            "Home", "Away", maxOvers = 1, maxWickets = 5
        )
        s = play(
            s, *Array(6) { GullyCricketLogic.ball(1) }
        )
        assertEquals(6, s.current.runs)
        s = GullyCricketLogic.startSecondInnings(s)
        assertEquals(7, s.target)
        assertEquals(7, s.runsNeeded)
        s = play(s, GullyCricketLogic.ball(6))
        assertFalse(s.isMatchComplete)
        s = play(s, GullyCricketLogic.ball(1))
        assertTrue(s.isMatchComplete)
        assertEquals("Away won by 5 wickets", s.resultText)
        assertTrue(
            GullyCricketLogic.scorecardText(s)
                .contains("Away won by 5 wickets")
        )
    }

    @Test fun cricketWinByRunsAndTie() {
        fun match(secondRuns: List<Int>):
            GullyCricketLogic.MatchState {
            var s = GullyCricketLogic.newMatch(
                "A", "B", maxOvers = 1
            )
            s = play(s, *Array(6) { GullyCricketLogic.ball(2) })
            s = GullyCricketLogic.startSecondInnings(s)
            secondRuns.forEach {
                s = play(s, GullyCricketLogic.ball(it))
            }
            return s
        }
        assertEquals(
            "A won by 6 runs",
            match(listOf(1, 1, 1, 1, 1, 1)).resultText
        )
        assertEquals(
            "Match tied",
            match(listOf(2, 2, 2, 2, 2, 2)).resultText
        )
    }

    @Test fun cricketUndoReopensAndCrossesInnings() {
        var s = GullyCricketLogic.newMatch(
            "A", "B", maxOvers = 1
        )
        s = play(s, *Array(6) { GullyCricketLogic.ball(1) })
        assertTrue(s.isInningsComplete())
        s = GullyCricketLogic.undo(s)
        assertFalse(s.isInningsComplete())
        assertEquals(5, s.current.runs)
        s = play(s, GullyCricketLogic.ball(4))
        s = GullyCricketLogic.startSecondInnings(s)
        assertTrue(s.isSecondInnings)
        // Undo empty 2nd innings -> back to innings 1.
        s = GullyCricketLogic.undo(s)
        assertFalse(s.isSecondInnings)
        assertEquals(9, s.current.runs)
    }

    @Test fun cricketScorecardWhatsAppText() {
        var s = GullyCricketLogic.newMatch(
            "Mohalla", "Gali", maxOvers = 6
        )
        s = play(
            s,
            GullyCricketLogic.ball(4),
            GullyCricketLogic.wicket()
        )
        val text = GullyCricketLogic.scorecardText(s)
        assertTrue(text.contains("Mohalla vs Gali (6 overs)"))
        assertTrue(text.contains("Mohalla: 4/1 (0.2 ov)"))
    }

    @Test fun cricketRequiredRunRate() {
        var s = GullyCricketLogic.newMatch(
            "A", "B", maxOvers = 2
        )
        s = play(s, *Array(12) { GullyCricketLogic.ball(1) })
        s = GullyCricketLogic.startSecondInnings(s)
        // Need 13 off 12 balls.
        assertEquals(6.5, s.requiredRunRate!!, 0.001)
    }

    @Test fun cricketCelebrationKind() {
        val c = GullyCricketLogic::celebrationFor
        assertEquals(
            GullyCricketLogic.Celebration.FOUR,
            c(GullyCricketLogic.ball(4)))
        assertEquals(
            GullyCricketLogic.Celebration.SIX,
            c(GullyCricketLogic.ball(6)))
        assertEquals(
            GullyCricketLogic.Celebration.WICKET,
            c(GullyCricketLogic.wicket()))
        // Wicket outranks runs; extras never celebrate.
        assertEquals(
            GullyCricketLogic.Celebration.WICKET,
            c(GullyCricketLogic.wicket(4)))
        assertNull(c(GullyCricketLogic.ball(3)))
        assertNull(c(GullyCricketLogic.wide(3)))
        assertNull(c(GullyCricketLogic.noBall(6)))
    }

    @Test fun cricketOverStripNeverOverflows() {
        // Wide spree: 12 extras, no legal ball yet.
        val spree = GullyCricketLogic.Innings(
            "A", List(12) { GullyCricketLogic.wide() })
        val strip = spree.overStrip()
        assertTrue(strip.events.size + strip.emptySlots <= 9)
        assertEquals(6, strip.emptySlots)
        assertEquals(3, strip.events.size)
        // Normal over: dots + dashed = 6 legal slots.
        val normal = GullyCricketLogic.Innings(
            "A",
            listOf(
                GullyCricketLogic.ball(1),
                GullyCricketLogic.wide(),
                GullyCricketLogic.ball(4)))
        val nStrip = normal.overStrip()
        assertEquals(3, nStrip.events.size)
        assertEquals(4, nStrip.emptySlots)
        // Completed over: no dashed slots.
        val done = GullyCricketLogic.Innings(
            "A", List(6) { GullyCricketLogic.ball(1) })
        assertEquals(0, done.overStrip().emptySlots)
        assertEquals(6, done.overStrip().events.size)
    }

    @Test fun cricketContextHeadlineAndDetail() {
        var s = GullyCricketLogic.newMatch("A", "B", maxOvers = 2)
        assertEquals(
            GullyCricketLogic.MatchState.ContextKind.SETUP,
            s.contextKind)
        assertNull(s.contextDetail)
        assertNull(s.chasePressure)
        s = play(s, GullyCricketLogic.ball(6))
        assertEquals(
            GullyCricketLogic.MatchState.ContextKind.PROJECTED,
            s.contextKind)
        assertEquals("Projected 72", s.contextHeadline)
        assertEquals("11 balls left", s.contextDetail)
        // Finish innings 1 at 12, start the chase.
        s = play(s, *Array(11) { GullyCricketLogic.ball(0) })
        s = GullyCricketLogic.undo(s)
        s = play(s, GullyCricketLogic.ball(6))
        assertTrue(s.isInningsComplete())
        assertEquals(
            GullyCricketLogic.MatchState.ContextKind.TARGET,
            s.contextKind)
        assertEquals("Target for B: 13", s.contextHeadline)
        s = GullyCricketLogic.startSecondInnings(s)
        assertEquals(
            GullyCricketLogic.MatchState.ContextKind.CHASE,
            s.contextKind)
        assertEquals("Need 13 off 12 balls", s.contextHeadline)
        assertEquals("RRR 6.50", s.contextDetail)
        assertEquals(
            GullyCricketLogic.MatchState.ChasePressure.TENSE,
            s.chasePressure)
    }

    @Test fun cricketChasePressureBands() {
        fun chase(firstRuns: Int):
            GullyCricketLogic.MatchState {
            var s = GullyCricketLogic.newMatch(
                "A", "B", maxOvers = 1)
            s = play(
                s,
                GullyCricketLogic.ball(firstRuns.coerceAtMost(6)),
                *Array(5) { GullyCricketLogic.ball(0) })
            return GullyCricketLogic.startSecondInnings(s)
        }
        // Need 6 off 6 -> RRR 6.00 calm; 7 off 6 tense.
        assertEquals(
            GullyCricketLogic.MatchState.ChasePressure.CALM,
            chase(5).chasePressure)
        assertEquals(
            GullyCricketLogic.MatchState.ChasePressure.TENSE,
            chase(6).chasePressure)
        // Steep: need 25 off 6 after a big first over.
        var s = GullyCricketLogic.newMatch("A", "B", maxOvers = 1)
        s = play(s, *Array(4) { GullyCricketLogic.ball(6) },
            GullyCricketLogic.ball(0), GullyCricketLogic.ball(0))
        s = GullyCricketLogic.startSecondInnings(s)
        assertEquals(
            GullyCricketLogic.MatchState.ChasePressure.STEEP,
            s.chasePressure)
    }

    // Editable lane rules (v4.2.80) ---------------------------
    @Test fun cricketRulesDefaultsMatchOldBehaviour() {
        val r = GullyCricketLogic.Rules()
        assertEquals(6, r.overs); assertEquals(6, r.ballsPerOver)
        assertEquals(10, r.wicketsLimit)
        assertEquals(1, GullyCricketLogic.wide().runs)
        assertFalse(GullyCricketLogic.wide().isLegal)
        assertEquals(r, GullyCricketLogic.Rules.decode(r.encode()))
        assertEquals(r, GullyCricketLogic.Rules.decode("junk"))
    }

    @Test fun cricketFourBallOverEndsOverAndInnings() {
        val rules = GullyCricketLogic.Rules(
            overs = 1, ballsPerOver = 4)
        var s = GullyCricketLogic.newMatch(rules = rules)
        s = play(s, GullyCricketLogic.ball(1),
            GullyCricketLogic.ball(1),
            GullyCricketLogic.ball(1))
        assertFalse(s.isInningsComplete())
        assertEquals("0.3", s.current.oversText)
        s = play(s, GullyCricketLogic.ball(1))
        assertTrue(s.isInningsComplete())
        assertEquals("1.0", s.current.oversText)
        assertEquals(0, s.ballsRemaining)
        // Undo under custom rules reopens it.
        s = GullyCricketLogic.undo(s)
        assertFalse(s.isInningsComplete())
        assertEquals(3, s.current.legalBalls)
    }

    @Test fun cricketWideAndNoBallValuesAndCountsBall() {
        val rules = GullyCricketLogic.Rules(
            wideRuns = 2, wideCountsBall = true,
            noBallRuns = 0, noBallCountsBall = false)
        var s = GullyCricketLogic.newMatch(rules = rules)
        s = play(s, GullyCricketLogic.wide(rules = rules))
        assertEquals(2, s.current.runs)
        assertEquals(1, s.current.legalBalls)
        s = play(s, GullyCricketLogic.noBall(3, rules = rules))
        assertEquals(5, s.current.runs)
        assertEquals(1, s.current.legalBalls)
        s = GullyCricketLogic.undo(s)
        assertEquals(2, s.current.runs)
    }

    @Test fun cricketPlayersAndLastManStanding() {
        val normal = GullyCricketLogic.Rules(
            playersPerTeam = 5)
        assertEquals(4, normal.wicketsLimit)
        var s = GullyCricketLogic.newMatch(rules = normal)
        repeat(4) {
            s = play(s, GullyCricketLogic.wicket()) }
        assertTrue(s.isInningsComplete())
        val lastMan = normal.copy(lastManStanding = true)
        assertEquals(5, lastMan.wicketsLimit)
        var t = GullyCricketLogic.newMatch(rules = lastMan)
        repeat(4) {
            t = play(t, GullyCricketLogic.wicket()) }
        assertFalse(t.isInningsComplete())
        t = play(t, GullyCricketLogic.wicket())
        assertTrue(t.isInningsComplete())
    }

    @Test fun cricketRulesNeverCorruptLiveMatch() {
        var s = GullyCricketLogic.newMatch()
        val fresh = GullyCricketLogic.applyRulesIfFresh(
            s, GullyCricketLogic.Rules(overs = 2))
        assertEquals(2, fresh.rules.overs)
        s = play(s, GullyCricketLogic.ball(4))
        val live = GullyCricketLogic.applyRulesIfFresh(
            s, GullyCricketLogic.Rules(overs = 2))
        assertEquals(6, live.rules.overs)
        assertEquals(4, live.current.runs)
        val renamed = GullyCricketLogic.renameTeams(
            s, "Gali Boys", "Mohalla")
        assertEquals("Gali Boys", renamed.current.battingTeam)
        assertEquals(4, renamed.current.runs)
    }

    @Test fun cricketResultNotDuplicatedInStrip() {
        var s = GullyCricketLogic.newMatch(
            "A", "B", maxOvers = 1)
        s = play(s, GullyCricketLogic.ball(6))
        repeat(5) { s = play(s, GullyCricketLogic.ball(0)) }
        s = GullyCricketLogic.startSecondInnings(s)
        s = play(s, GullyCricketLogic.ball(6),
            GullyCricketLogic.ball(1))
        assertTrue(s.isMatchComplete)
        assertEquals("Match complete", s.contextHeadline)
        assertTrue(s.resultText!!.contains("won by"))
    }

    // Lucky Draw --------------------------------------------------
    @Test fun luckyParseNames() {
        assertEquals(
            listOf("Asha", "Ravi", "Meena"),
            LuckyDrawLogic.parseNames(
                " Asha \nRavi, asha\n\nMeena;RAVI "
            )
        )
        assertTrue(LuckyDrawLogic.parseNames(" \n,").isEmpty())
    }

    @Test fun luckyPickFairSeededAndSession() {
        val names = listOf("A", "B", "C", "D")
        assertNull(LuckyDrawLogic.pick(emptyList()))
        assertTrue(LuckyDrawLogic.pick(names, Random(42)) in names)
        var session = LuckyDrawLogic.newSession(names)
        val winners = mutableSetOf<String>()
        repeat(4) {
            val (next, winner) =
                LuckyDrawLogic.draw(session, Random(it + 7))
            session = next
            winners += winner!!
        }
        // Without replacement: everyone wins exactly once.
        assertEquals(names.toSet(), winners)
        assertTrue(session.isExhausted)
        val (_, none) = LuckyDrawLogic.draw(session, Random(1))
        assertNull(none)
        session = LuckyDrawLogic.reset(session)
        assertEquals(names, session.remaining)
        assertTrue(session.winners.isEmpty())
    }
}

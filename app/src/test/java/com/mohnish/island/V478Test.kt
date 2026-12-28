package com.mohnish.island

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** v4.2.78: Gully derivations, toolbox migration,
 *  Decide blank default, alarm logic, network wings,
 *  StandBy activation. */
class V478Test {

    private fun innings(vararg e: GullyCricketLogic.BallEvent) =
        GullyCricketLogic.Innings("A", e.toList())

    @Test fun thisOverEventsIncludesExtras() {
        val inn = innings(
            GullyCricketLogic.ball(1),
            GullyCricketLogic.wide(),
            GullyCricketLogic.ball(4),
            GullyCricketLogic.noBall(2),
            GullyCricketLogic.ball(6)
        )
        assertEquals(
            listOf("1", "wd", "4", "2nb", "6"),
            inn.thisOverEvents.map { it.label })
    }

    @Test fun thisOverEventsCompletedOverStays() {
        val balls = List(6) { GullyCricketLogic.ball(1) } +
            GullyCricketLogic.ball(2)
        val inn = innings(*balls.toTypedArray())
        assertEquals(1, inn.thisOverEvents.size)
        val full = innings(
            *List(6) { GullyCricketLogic.ball(1) }
                .toTypedArray())
        assertEquals(6, full.thisOverEvents.size)
    }

    @Test fun partnershipSinceLastWicket() {
        val inn = innings(
            GullyCricketLogic.ball(4),
            GullyCricketLogic.wicket(),
            GullyCricketLogic.ball(1),
            GullyCricketLogic.wide(1),
            GullyCricketLogic.ball(6)
        )
        assertEquals(9, inn.partnership.runs)
        assertEquals(2, inn.partnership.balls)
    }

    @Test fun projectedAndContext() {
        val state = GullyCricketLogic.MatchState(
            maxOvers = 6,
            innings = listOf(innings(
                *List(6) { GullyCricketLogic.ball(2) }
                    .toTypedArray())))
        // 12 off 1 over, RR 12, 5 overs left -> 72.
        assertEquals(72, state.projected)
        assertTrue(state.contextLine.contains("Projected 72"))
        assertEquals(1f / 6f, state.progressFraction, 0.001f)
    }

    @Test fun chaseContextAndProgress() {
        val first = innings(
            *List(6) { GullyCricketLogic.ball(2) }
                .toTypedArray())
        val second = GullyCricketLogic.Innings(
            "B", listOf(GullyCricketLogic.ball(4)))
        val state = GullyCricketLogic.MatchState(
            maxOvers = 1, innings = listOf(first, second))
        assertTrue(state.contextLine.contains("Need 9"))
        assertEquals(4f / 13f, state.progressFraction, 0.001f)
    }

    @Test fun toolboxDefaultIncludesNewTiles() {
        assertTrue("cricket" in ToolboxLogic.DEFAULT)
        assertTrue("decide" in ToolboxLogic.DEFAULT)
    }

    @Test fun migrationAddsOnceNoDuplicates() {
        val (layout, seen) = ToolboxLogic.migrateNewTiles(
            listOf("torch", "cricket"), emptySet())
        assertEquals(
            listOf("torch", "cricket", "decide"), layout)
        val (again, _) = ToolboxLogic.migrateNewTiles(
            layout, seen)
        assertEquals(layout, again)
    }

    @Test fun migrationRemovalSticks() {
        val (layout, _) = ToolboxLogic.migrateNewTiles(
            listOf("torch"),
            setOf("cricket", "decide"))
        assertEquals(listOf("torch"), layout)
    }

    @Test fun migrationEmptyStaysEmptyStamped() {
        val (layout, seen) = ToolboxLogic.migrateNewTiles(
            emptyList(), emptySet())
        assertTrue(layout.isEmpty())
        assertEquals(
            setOf("cricket", "decide"), seen)
    }

    @Test fun decideDefaultNamesBlank() {
        assertTrue(
            DecisionHelperLogic.DEFAULT_NAMES.isEmpty())
    }

    @Test fun alarmLogic() {
        assertEquals(
            0.55f,
            CompletionSoundLogic.alarmGainAt(0), 0.001f)
        assertEquals(
            0.80f,
            CompletionSoundLogic.alarmGainAt(15_000), 0.001f)
        assertEquals(
            1.35f,
            CompletionSoundLogic.alarmGainAt(60_000), 0.001f)
        assertFalse(
            CompletionSoundLogic.alarmExpired(60_000))
        assertTrue(CompletionSoundLogic.alarmExpired(
            CompletionSoundLogic.ALARM_MAX_RING_MS))
        assertEquals(
            5L * 60_000L,
            CompletionSoundLogic.ALARM_SNOOZE_MS)
        // Normal audio mode = 0; in-call = 2.
        assertTrue(
            CompletionSoundLogic.shouldRingAlarm(true, 0))
        assertFalse(
            CompletionSoundLogic.shouldRingAlarm(false, 0))
        assertFalse(
            CompletionSoundLogic.shouldRingAlarm(true, 2))
    }

    @Test fun networkWings() {
        assertEquals(
            "320K",
            NetworkSpeedLogic.formatWing(320_000.0))
        assertEquals(
            "1.5M",
            NetworkSpeedLogic.formatWing(1_500_000.0))
        assertEquals(
            "↓1.5M",
            NetworkSpeedLogic.formatDownWing(
                NetworkSpeedLogic.Speed(1_500_000.0, 0.0)))
        assertEquals(
            "↑320K",
            NetworkSpeedLogic.formatUpWing(
                NetworkSpeedLogic.Speed(0.0, 320_000.0)))
    }

    @Test fun standbySelectedParsing() {
        val pkg = "com.mohnish.island"
        val cls = "$pkg.StandByDreamService"
        assertTrue(StandByActivationLogic.isSelected(
            "$pkg/.StandByDreamService", null, pkg, cls))
        assertTrue(StandByActivationLogic.isSelected(
            "com.other/.Clock:$pkg/$cls", null, pkg, cls))
        assertTrue(StandByActivationLogic.isSelected(
            null, "$pkg/.StandByDreamService", pkg, cls))
        assertFalse(StandByActivationLogic.isSelected(
            "com.other/.Clock", null, pkg, cls))
        assertFalse(StandByActivationLogic.isSelected(
            null, null, pkg, cls))
    }

    @Test fun standbyFallbackDecision() {
        fun decide(
            dreamReady: Boolean = false,
            charging: Boolean = true,
            interactive: Boolean = false,
            locked: Boolean = true,
            showing: Boolean = false,
            enabled: Boolean = true,
            fallback: Boolean = true
        ) = StandByActivationLogic.shouldFallbackLaunch(
            enabled, fallback, dreamReady, charging,
            interactive, locked, showing)
        assertTrue(decide())
        assertFalse(decide(dreamReady = true))
        assertFalse(decide(charging = false))
        assertFalse(decide(
            interactive = true, locked = false))
        assertTrue(decide(
            interactive = true, locked = true))
        assertFalse(decide(showing = true))
        assertFalse(decide(enabled = false))
        assertFalse(decide(fallback = false))
    }

    @Test fun standbyChecklist() {
        val rows = StandByActivationLogic.checklist(
            StandByActivationState(
                componentEnabled = true,
                screensaverEnabled = false,
                activateOnSleep = false,
                activateOnDock = true,
                selected = false))
        assertEquals(4, rows.size)
        assertTrue(rows[0].second)
        assertFalse(rows[1].second)
        assertFalse(
            StandByActivationState(
                true, true, true, false, true)
                .dreamReady.not())
    }
}

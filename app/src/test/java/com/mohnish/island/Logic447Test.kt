package com.mohnish.island

import org.junit.Assert.*
import org.junit.Test

class Logic447Test {
    @Test fun defaultPresetClassic() {
        val d = PomodoroLogic.DEFAULT
        assertEquals(25, d.focusMin)
        assertEquals(5, d.restMin)
        assertEquals(20, d.longRestMin)
        assertEquals(4, d.rounds)
        assertTrue(PomodoroLogic.BUILT_INS.any {
            it.focusMin == 45 && it.restMin == 15 &&
                it.longRestMin == 30 && it.rounds == 5
        })
    }

    @Test fun automaticCycleWithLongRest() {
        val p = PomodoroLogic.Preset("Study", 45, 15, 30, 5)
        var phase = PomodoroLogic.Phase.FOCUS
        var round = 1
        val seen = mutableListOf<String>()
        repeat(11) {
            seen += "${phase.name}$round"
            val n = PomodoroLogic.next(p, phase, round)
            phase = n.first; round = n.second
        }
        assertEquals(
            listOf(
                "FOCUS1", "REST1", "FOCUS2", "REST2",
                "FOCUS3", "REST3", "FOCUS4", "REST4",
                "FOCUS5", "LONG_REST5", "FOCUS1"),
            seen)
    }

    @Test fun presetsSaveReplaceDeleteEncode() {
        var user = PomodoroLogic.saved(
            emptyList(),
            PomodoroLogic.Preset("Exam", 45, 15, 30, 5))
        user = PomodoroLogic.saved(
            user, PomodoroLogic.Preset("exam", 50, 10, 30, 3))
        assertEquals(1, user.size)
        assertEquals(50, user[0].focusMin)
        val round = PomodoroLogic.decode(
            PomodoroLogic.encode(user))
        assertEquals(user, round)
        assertTrue(PomodoroLogic.removed(user, "EXAM").isEmpty())
    }

    @Test fun clampsAndExtraRoundTrip() {
        val p = PomodoroLogic.Preset(" X ", 999, 0, 999, 99)
            .clamped()
        assertEquals(180, p.focusMin)
        assertEquals(1, p.restMin)
        assertEquals(90, p.longRestMin)
        assertEquals(12, p.rounds)
        assertEquals(
            p.copy(builtIn = false),
            PomodoroLogic.fromExtra(PomodoroLogic.toExtra(p)))
    }

    @Test fun toolboxHasPomodoro() {
        assertTrue(ToolboxLogic.CATALOG.any {
            it.key == "pomodoro" && it.label == "Pomodoro"
        })
        assertTrue("pomodoro" in ToolboxLogic.DEFAULT)
        assertFalse("play_pause" in ToolboxLogic.DEFAULT)
        assertTrue(HudLogic.isHudMode("pomodoro"))
    }

    @Test fun savedPillHeightHasBreathingRoom() {
        // header 48 + thumb 72 + buttons 40 + padding 14
        // = 174 minimum; plan must exceed it (overlap bug).
        val h = ScannerLogic.heightForPhase(
            ScannerPhase.SAVED.name)
        assertTrue(h >= 48 + 72 + 40 + 14 + 16)
    }
}

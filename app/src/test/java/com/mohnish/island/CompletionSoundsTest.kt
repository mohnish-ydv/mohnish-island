package com.mohnish.island

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Completion chimes: silent/vibrate/DND decision matrix +
 *  distinct, sane patterns. Pure logic only — playback is
 *  phone-verdict territory. */
class CompletionSoundsTest {

    private val logic = CompletionSoundLogic

    @Test fun constantsMirrorAndroid() {
        // AudioManager ringer modes.
        assertEquals(0, logic.RINGER_SILENT)
        assertEquals(1, logic.RINGER_VIBRATE)
        assertEquals(2, logic.RINGER_NORMAL)
        // NotificationManager interruption filters.
        assertEquals(0, logic.DND_UNKNOWN)
        assertEquals(1, logic.DND_ALL)
        assertEquals(2, logic.DND_PRIORITY)
        assertEquals(3, logic.DND_NONE)
        assertEquals(4, logic.DND_ALARMS)
        // AudioManager audio modes.
        assertEquals(0, logic.AUDIO_MODE_NORMAL)
        assertEquals(1, logic.AUDIO_MODE_RINGTONE)
        assertEquals(2, logic.AUDIO_MODE_IN_CALL)
        assertEquals(3, logic.AUDIO_MODE_IN_COMMUNICATION)
    }

    @Test fun playsOnlyWhenNormalAndDndOff() {
        assertTrue(
            logic.shouldPlay(
                logic.RINGER_NORMAL, logic.DND_ALL, true
            )
        )
        // DND unreadable: ringer check still applied, play.
        assertTrue(
            logic.shouldPlay(
                logic.RINGER_NORMAL, logic.DND_UNKNOWN, true
            )
        )
    }

    @Test fun silentAndVibrateSuppress() {
        for (dnd in listOf(
            logic.DND_UNKNOWN, logic.DND_ALL,
            logic.DND_PRIORITY, logic.DND_NONE, logic.DND_ALARMS
        )) {
            assertFalse(
                logic.shouldPlay(logic.RINGER_SILENT, dnd, true)
            )
            assertFalse(
                logic.shouldPlay(logic.RINGER_VIBRATE, dnd, true)
            )
        }
    }

    @Test fun everyDndModeSuppresses() {
        // Priority / none / alarms-only: a finished timer is
        // not an alarm clock and not a starred contact.
        for (dnd in listOf(
            logic.DND_PRIORITY, logic.DND_NONE, logic.DND_ALARMS
        )) {
            assertFalse(
                logic.shouldPlay(logic.RINGER_NORMAL, dnd, true)
            )
        }
    }

    @Test fun toggleOffAlwaysSuppresses() {
        for (ringer in listOf(
            logic.RINGER_SILENT, logic.RINGER_VIBRATE,
            logic.RINGER_NORMAL
        )) {
            for (dnd in listOf(
                logic.DND_UNKNOWN, logic.DND_ALL,
                logic.DND_PRIORITY, logic.DND_NONE,
                logic.DND_ALARMS
            )) {
                assertFalse(logic.shouldPlay(ringer, dnd, false))
            }
        }
    }

    @Test fun unknownRingerValueSuppresses() {
        assertFalse(logic.shouldPlay(99, logic.DND_ALL, true))
        assertFalse(logic.shouldPlay(-1, logic.DND_ALL, true))
    }

    @Test fun callAndRingingSuppress() {
        for (mode in listOf(
            logic.AUDIO_MODE_RINGTONE,
            logic.AUDIO_MODE_IN_CALL,
            logic.AUDIO_MODE_IN_COMMUNICATION
        )) {
            assertFalse(
                logic.shouldPlay(
                    logic.RINGER_NORMAL, logic.DND_ALL,
                    true, mode
                )
            )
        }
        assertTrue(
            logic.shouldPlay(
                logic.RINGER_NORMAL, logic.DND_ALL, true,
                logic.AUDIO_MODE_NORMAL
            )
        )
    }

    @Test fun patternsAreDistinctAndSane() {
        val patterns = CompletionSound.values()
            .map { logic.pattern(it) }
        // Every sound has a distinct pattern (v4.2.78
        // added Decide tick/win to the original four).
        assertEquals(
            CompletionSound.values().size,
            patterns.toSet().size)
        for (pattern in patterns) {
            assertTrue(pattern.isNotEmpty())
            // Starts sorted, first note immediate.
            assertEquals(0, pattern.first().startMs)
            assertEquals(
                pattern.map { it.startMs }.sorted(),
                pattern.map { it.startMs }
            )
            for (note in pattern) {
                // Pleasant register, no shrill top end.
                assertTrue(note.freqHz in 400f..1600f)
                assertTrue(note.durationMs > 0)
            }
        }
        // Completion chimes: one short pass each.
        // Decide tick/win are UI sounds, much shorter.
        for (sound in CompletionSound.values()) {
            if (sound == CompletionSound.DECIDE_TICK ||
                sound == CompletionSound.DECIDE_WIN) {
                assertTrue(logic.totalMs(sound) in 30..900)
            } else {
                assertTrue(logic.totalMs(sound) in 700..2000)
            }
        }
    }

    @Test fun patternShapesMatchMeaning() {
        // Timer: double rising ding (same pair twice).
        val timer = logic.pattern(CompletionSound.TIMER_DONE)
        assertEquals(4, timer.size)
        assertEquals(timer[0].freqHz, timer[2].freqHz)
        assertEquals(timer[1].freqHz, timer[3].freqHz)
        assertTrue(timer[1].freqHz > timer[0].freqHz)

        // Focus done descends into the break; break done
        // ascends back to work. Opposite shapes on purpose.
        val focus = logic.pattern(
            CompletionSound.POMODORO_FOCUS_DONE
        )
        assertTrue(
            focus.zipWithNext().all { (a, b) ->
                b.freqHz < a.freqHz
            }
        )
        val rest = logic.pattern(
            CompletionSound.POMODORO_BREAK_DONE
        )
        assertTrue(
            rest.zipWithNext().all { (a, b) ->
                b.freqHz > a.freqHz
            }
        )

        // Countdown: four-note rising arpeggio.
        val countdown = logic.pattern(
            CompletionSound.COUNTDOWN_DONE
        )
        assertEquals(4, countdown.size)
        assertTrue(
            countdown.zipWithNext().all { (a, b) ->
                b.freqHz > a.freqHz
            }
        )
    }
}

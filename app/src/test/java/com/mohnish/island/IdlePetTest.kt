package com.mohnish.island

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Workstream B: idle Time+Battery pill + Living Island Pet logic.
 * Pure-logic coverage only; rendering is phone-verdict gated.
 */
class IdlePetTest {

    // ---- Idle pill geometry / defaults ----

    @Test
    fun idle_uniformPillAndDefaults() {
        assertEquals(136f, IdleLogic.PILL_WIDTH_DP, 0f)
        assertEquals(41f, IdleLogic.PILL_HEIGHT_DP, 0f)
        assertEquals(0, IdleLogic.PRIORITY) // lowest tier
        assertTrue(IdlePetPrefs.DEFAULT_IDLE_ENABLED)
        assertFalse(IdlePetPrefs.DEFAULT_PET_ENABLED)
        assertEquals(PetKind.PIKU.name, IdlePetPrefs.DEFAULT_PET_KIND)
    }

    // ---- Charging bands (owner-locked colours + boundaries) ----

    @Test
    fun band_boundaries() {
        assertEquals(BatteryBand.LOW, IdleLogic.band(0))
        assertEquals(BatteryBand.LOW, IdleLogic.band(19))
        assertEquals(BatteryBand.MID, IdleLogic.band(20))
        assertEquals(BatteryBand.MID, IdleLogic.band(50))
        assertEquals(BatteryBand.HIGH, IdleLogic.band(51))
        assertEquals(BatteryBand.HIGH, IdleLogic.band(100))
    }

    @Test
    fun band_clampsOutOfRange() {
        assertEquals(BatteryBand.LOW, IdleLogic.band(-5))
        assertEquals(BatteryBand.HIGH, IdleLogic.band(140))
        assertEquals("0%", IdleLogic.batteryText(-5))
        assertEquals("100%", IdleLogic.batteryText(140))
        assertEquals("82%", IdleLogic.batteryText(82))
    }

    @Test
    fun bandColours_exactLockedHex() {
        assertEquals(0xFFFF2D55.toInt(), IdleLogic.bandColorArgb(10))
        assertEquals(0xFFFFC107.toInt(), IdleLogic.bandColorArgb(35))
        assertEquals(0xFF22E570.toInt(), IdleLogic.bandColorArgb(80))
    }

    // ---- Time format ----

    @Test
    fun formatTime_12And24Hour() {
        assertEquals("9:41", IdleLogic.formatTime(9, 41, false))
        assertEquals("12:05", IdleLogic.formatTime(0, 5, false))
        assertEquals("12:30", IdleLogic.formatTime(12, 30, false))
        assertEquals("1:07", IdleLogic.formatTime(13, 7, false))
        assertEquals("21:41", IdleLogic.formatTime(21, 41, true))
        assertEquals("0:05", IdleLogic.formatTime(0, 5, true))
    }

    // ---- Priority: idle/pet always yield ----

    @Test
    fun shouldShowIdle_lowestPriority() {
        // Idle on, nothing else: shows.
        assertTrue(IdleLogic.shouldShowIdle(true, false, preempted = false))
        // Pet alone still gets its home.
        assertTrue(IdleLogic.shouldShowIdle(false, true, preempted = false))
        // Both off: no pill.
        assertFalse(IdleLogic.shouldShowIdle(false, false, preempted = false))
        // Anything higher preempts instantly, pet included.
        assertFalse(IdleLogic.shouldShowIdle(true, true, preempted = true))
        assertFalse(IdleLogic.petSlotVisible(true, preempted = true))
        assertTrue(IdleLogic.petSlotVisible(true, preempted = false))
        // Screen off: nothing.
        assertFalse(
            IdleLogic.shouldShowIdle(true, true, false, screenOn = false)
        )
    }

    // ---- Pet kinds ----

    @Test
    fun petKind_defaultAndFallback() {
        assertEquals(PetKind.PIKU, PetKind.fromName("PIKU"))
        assertEquals(PetKind.NORI, PetKind.fromName("NORI"))
        assertEquals(PetKind.LULU, PetKind.fromName("LULU"))
        assertEquals(PetKind.PIKU, PetKind.fromName(null))
        assertEquals(PetKind.PIKU, PetKind.fromName("garbage"))
        assertEquals("Piku", PetKind.PIKU.displayName)
    }

    // ---- Mood priority ----

    private fun mood(
        pct: Int = 80,
        charging: Boolean = false,
        music: Boolean = false,
        hour: Int = 14,
        sinceInteraction: Long = Long.MAX_VALUE,
        sinceActivity: Long = 0L
    ) = PetLogic.mood(pct, charging, music, hour, sinceInteraction, sinceActivity)

    @Test
    fun mood_basicStates() {
        assertEquals(PetMood.IDLE, mood())
        assertEquals(PetMood.CHARGING, mood(charging = true))
        assertEquals(PetMood.FULL, mood(pct = 100, charging = true))
        assertEquals(PetMood.MUSIC, mood(music = true))
        assertEquals(PetMood.LOW_BATTERY, mood(pct = 19))
        assertEquals(PetMood.IDLE, mood(pct = 20))
    }

    @Test
    fun mood_priorityOrder() {
        // Just petted beats everything, even low battery.
        assertEquals(
            PetMood.HAPPY,
            mood(pct = 5, sinceInteraction = 100L)
        )
        // Happy window expires.
        assertEquals(
            PetMood.LOW_BATTERY,
            mood(pct = 5, sinceInteraction = PetLogic.HAPPY_WINDOW_MS)
        )
        // Plugged in rescues the droop.
        assertEquals(PetMood.CHARGING, mood(pct = 5, charging = true))
        // Droop beats music; charging beats music.
        assertEquals(PetMood.LOW_BATTERY, mood(pct = 10, music = true))
        assertEquals(
            PetMood.CHARGING, mood(charging = true, music = true)
        )
        // 100% not charging is just idle, not FULL.
        assertEquals(PetMood.IDLE, mood(pct = 100))
    }

    @Test
    fun mood_sleepNightAndIdle() {
        assertEquals(PetMood.SLEEPING, mood(hour = 23))
        assertEquals(PetMood.SLEEPING, mood(hour = 3))
        assertEquals(PetMood.IDLE, mood(hour = 7))
        assertEquals(PetMood.IDLE, mood(hour = 22))
        assertEquals(
            PetMood.SLEEPING,
            mood(sinceActivity = PetLogic.SLEEP_AFTER_IDLE_MS)
        )
        // Music / charging keep the pet awake at night.
        assertEquals(PetMood.MUSIC, mood(hour = 2, music = true))
        assertEquals(PetMood.CHARGING, mood(hour = 2, charging = true))
        assertTrue(PetLogic.isNight(23))
        assertTrue(PetLogic.isNight(0))
        assertFalse(PetLogic.isNight(12))
    }

    @Test
    fun moodWord_everyMoodHasShortWord() {
        for (m in PetMood.entries) {
            val w = PetLogic.moodWord(m)
            assertTrue(w.isNotBlank() && w.length <= 12)
        }
    }

    // ---- Growth + hearts: only ever up, never dies ----

    @Test
    fun growth_sproutBudFlower() {
        assertEquals(GrowthStage.SPROUT, PetLogic.growthStage(0))
        assertEquals(
            GrowthStage.SPROUT,
            PetLogic.growthStage(PetLogic.BUD_AT_BOND - 1)
        )
        assertEquals(
            GrowthStage.BUD, PetLogic.growthStage(PetLogic.BUD_AT_BOND)
        )
        assertEquals(
            GrowthStage.BUD,
            PetLogic.growthStage(PetLogic.FLOWER_AT_BOND - 1)
        )
        assertEquals(
            GrowthStage.FLOWER,
            PetLogic.growthStage(PetLogic.FLOWER_AT_BOND)
        )
        assertEquals(GrowthStage.SPROUT, PetLogic.growthStage(-10))
    }

    @Test
    fun hearts_zeroToFiveMonotonic() {
        assertEquals(0, PetLogic.hearts(0))
        assertEquals(1, PetLogic.hearts(10))
        assertEquals(5, PetLogic.hearts(50))
        assertEquals(5, PetLogic.hearts(10_000))
        // Day-one bond visibly fills first heart partially.
        assertEquals(listOf(0f,0f,0f,0f,0f), PetLogic.heartFills(0))
        assertEquals(0.6f, PetLogic.heartFills(6)[0], 0.001f)
        assertEquals(listOf(1f,1f,1f,0f,0f), PetLogic.heartFills(30))
        var prev = 0
        for (bond in 0..200) {
            val h = PetLogic.hearts(bond)
            assertTrue(h >= prev && h in 0..5)
            prev = h
        }
    }

    @Test
    fun bondAfter_gainsAndDailyCap() {
        assertEquals(2 to 2, PetLogic.bondAfter(PetAction.FEED, 0, 0))
        assertEquals(1 to 1, PetLogic.bondAfter(PetAction.PET, 0, 0))
        assertEquals(3 to 3, PetLogic.bondAfter(PetAction.PLAY, 0, 0))
        // Partial room left today.
        assertEquals(13 to 12, PetLogic.bondAfter(PetAction.PLAY, 10, 9))
        assertEquals(21 to 20, PetLogic.bondAfter(PetAction.PLAY, 20, 19))
        // Cap reached: no gain, no loss, pet still fine.
        assertEquals(50 to 20, PetLogic.bondAfter(PetAction.FEED, 50, 20))
        // Bond never decreases whatever the inputs.
        val (bond, _) = PetLogic.bondAfter(PetAction.PET, 7, 999)
        assertEquals(7, bond)
    }

    // ---- Pure animation phases ----

    @Test
    fun breathPhase_rangeAndPeriod() {
        assertEquals(0f, PetLogic.breathPhase(0), 1e-4f)
        assertEquals(
            1f, PetLogic.breathPhase(PetLogic.BREATH_PERIOD_MS / 2), 1e-4f
        )
        for (t in 0L..PetLogic.BREATH_PERIOD_MS step 37) {
            assertTrue(PetLogic.breathPhase(t) in 0f..1f)
        }
        assertEquals(
            PetLogic.breathPhase(500),
            PetLogic.breathPhase(500 + PetLogic.BREATH_PERIOD_MS), 1e-4f
        )
    }

    @Test
    fun swayPhase_range() {
        for (t in 0L..PetLogic.SWAY_PERIOD_MS step 41) {
            assertTrue(PetLogic.swayPhase(t) in -1f..1f)
        }
        assertEquals(0f, PetLogic.swayPhase(0), 1e-4f)
    }

    @Test
    fun blink_mostlyOpenSometimesShutDeterministic() {
        var shut = 0
        var open = 0
        var t = 0L
        while (t < 60_000L) {
            val c = PetLogic.blinkClosure(t)
            assertTrue(c in 0f..1f)
            assertEquals(c, PetLogic.blinkClosure(t), 0f) // deterministic
            if (c >= 0.99f) shut++
            if (c == 0f) open++
            t += 16L
        }
        assertTrue("pet blinks", shut > 0)
        assertTrue("eyes open most of the time", open > shut * 5)
        assertEquals(0f, PetLogic.blinkClosure(-1L), 0f)
    }

    @Test
    fun blinkPeriod_jitteredInRange() {
        val periods = (0L..50L).map { PetLogic.blinkPeriodMs(it) }
        assertTrue(periods.all { it in 2_800L..4_600L })
        assertTrue("jittered, not metronome", periods.toSet().size > 10)
    }

    @Test
    fun overlayPhases_inRange() {
        for (t in 0L..10_000L step 53) {
            assertTrue(PetLogic.heartsPhase(t) in 0f..1f)
            assertTrue(PetLogic.zzzPhase(t) in 0f..1f)
        }
    }
}

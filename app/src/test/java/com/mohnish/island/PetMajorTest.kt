package com.mohnish.island

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pet companion: moods/hearts/battery. No games. */
class PetMajorTest {

    @Test fun hearts_tenPerHeartVisibleDayOne() {
        assertEquals(10, PetGrowth.BOND_PER_HEART)
        assertEquals(0.1f, PetGrowth.heartFills(1)[0], 0.001f)
        assertEquals(listOf(1f, 0.5f, 0f, 0f, 0f),
            PetGrowth.heartFills(15))
        assertEquals(5, PetGrowth.fullHearts(50))
    }

    @Test fun earn_dailyCap20NeverNegative() {
        assertEquals(Triple(5, 5, 5), PetGrowth.earn(0, 0, 5))
        assertEquals(Triple(21, 20, 1), PetGrowth.earn(20, 19, 4))
        assertEquals(Triple(50, 20, 0), PetGrowth.earn(50, 20, 3))
        assertEquals(Triple(7, 0, 0), PetGrowth.earn(7, 0, -5))
    }

    @Test fun togetherDays_neverResets() {
        assertEquals(1 to 100L, PetGrowth.togetherAfter(0, 0, 100))
        assertEquals(5 to 100L, PetGrowth.togetherAfter(5, 100, 100))
        assertEquals(6 to 105L, PetGrowth.togetherAfter(5, 100, 105))
        assertEquals(6 to 1000L, PetGrowth.togetherAfter(5, 100, 1000))
    }

    @Test fun mood_unknownBatteryNeutralNeverFake() {
        // Unknown battery: no Sleepy/Need charge, no Full.
        assertEquals(PetMood.IDLE, PetWorld.mood(
            null, false, false, 14, Long.MAX_VALUE, 0))
        assertEquals(PetMood.CHARGING, PetWorld.mood(
            null, true, false, 14, Long.MAX_VALUE, 0))
        assertEquals(PetMood.LOW_BATTERY, PetWorld.mood(
            10, false, false, 14, Long.MAX_VALUE, 0))
        assertEquals("Need charge",
            PetWorld.moodWord(PetMood.LOW_BATTERY))
        assertEquals(PetMood.FULL, PetWorld.mood(
            100, true, false, 14, Long.MAX_VALUE, 0))
    }

    @Test fun mood_sleepActivityGated() {
        // Night but user active: awake.
        assertEquals(PetMood.IDLE, PetWorld.mood(
            80, false, false, 2, Long.MAX_VALUE, 0))
        // Night + idle: sleeping.
        assertEquals(PetMood.SLEEPING, PetWorld.mood(
            80, false, false, 2, Long.MAX_VALUE,
            PetLogic.SLEEP_AFTER_IDLE_MS))
        // Day + short idle: awake; very long idle: nap.
        assertEquals(PetMood.IDLE, PetWorld.mood(
            80, false, false, 14, Long.MAX_VALUE,
            PetLogic.SLEEP_AFTER_IDLE_MS))
        assertEquals(PetMood.SLEEPING, PetWorld.mood(
            80, false, false, 14, Long.MAX_VALUE,
            4 * PetLogic.SLEEP_AFTER_IDLE_MS))
    }

    @Test fun dayPhaseSeasonFestival() {
        assertEquals(DayPhase.DAWN, PetWorld.dayPhase(6))
        assertEquals(DayPhase.NIGHT, PetWorld.dayPhase(23))
        assertEquals(PetWorld.Season.MONSOON, PetWorld.season(7))
        assertEquals("umbrella", PetWorld.seasonProp(7))
        assertEquals("Diwali",
            PetWorld.festival(2026, 11, 8)?.name)
        assertEquals("Diwali",
            PetWorld.festival(2027, 10, 28)?.name)
        assertEquals("Christmas",
            PetWorld.festival(2030, 12, 25)?.name)
        assertNull(PetWorld.festival(2026, 6, 15))
        assertTrue(PetWorld.isBirthday(5, 9, 5, 9))
        assertFalse(PetWorld.isBirthday(5, 9, 0, 0))
    }

    @Test fun frameTiers_pauseAndSaver() {
        assertEquals(0L, PetFrameTiers.frameDelayMs(
            true, true, false, 80, false, visible = false))
        assertEquals(0L, PetFrameTiers.frameDelayMs(
            true, true, false, 80, reduceMotion = true, visible = true))
        assertEquals(16L, PetFrameTiers.frameDelayMs(
            true, true, false, 80, false, true))
        assertEquals(33L, PetFrameTiers.frameDelayMs(
            true, false, false, 80, false, true))
        assertEquals(66L, PetFrameTiers.frameDelayMs(
            false, false, false, 80, false, true))
        assertEquals(250L, PetFrameTiers.frameDelayMs(
            false, false, true, 80, false, true))
        assertEquals(250L, PetFrameTiers.frameDelayMs(
            false, false, false, 10, false, true))
        // Unknown battery does not slow the pet.
        assertEquals(66L, PetFrameTiers.frameDelayMs(
            false, false, false, null, false, true))
    }

    @Test fun reactions_allowlistDenyOtpCall() {
        assertTrue(PetReactions.allowed(CardType.CHARGING))
        assertTrue(PetReactions.allowed(CardType.MEDIA))
        assertFalse(PetReactions.allowed(CardType.OTP))
        assertFalse(PetReactions.allowed(CardType.TOOLBOX))
        assertFalse(PetReactions.allowed(CardType.SCANNER))
        assertFalse(PetReactions.allowed(CardType.GRAVL))
        assertNull(PetReactions.forCard(CardType.OTP, 100, true))
        assertEquals(PetReaction.FULL,
            PetReactions.forCard(CardType.CHARGING, 100, true))
        assertEquals(PetReaction.DOWNLOAD,
            PetReactions.forCard(CardType.PROGRESS, 100, false))
        // Worker carries during the download, not only at 100%.
        assertEquals(PetReaction.DOWNLOAD,
            PetReactions.forCard(CardType.PROGRESS, 50, false))
        // CLOCK fix: timer/pomodoro finally gets its pet.
        assertTrue(PetReactions.allowed(CardType.CLOCK))
        assertEquals(PetReaction.TIMER,
            PetReactions.forCard(CardType.CLOCK, -1, true))
        assertFalse(PetReactions.allowed(CardType.PAYMENT))
        assertFalse(PetReactions.allowed(CardType.MYQR))
        val d = PetReactions.Deferred(PetReaction.DOWNLOAD, 1000)
        assertTrue(PetReactions.deferredAlive(d, 2000))
        assertFalse(PetReactions.deferredAlive(
            d, 1000 + PetReactions.DEFERRED_TTL_MS + 1))
    }

    @Test fun visualShouldShow_idleCounts() {
        assertTrue(WindowSpec.visualShouldShow(
            masterEnabled = true, safeMode = false,
            gateHidden = false, hasActivity = false,
            shortcutsArmed = false, glowActive = false,
            idleArmed = true))
        assertFalse(WindowSpec.visualShouldShow(
            masterEnabled = true, safeMode = false,
            gateHidden = false, hasActivity = false,
            shortcutsArmed = false, glowActive = false,
            idleArmed = false))
        assertFalse(WindowSpec.visualShouldShow(
            masterEnabled = false, safeMode = false,
            gateHidden = false, hasActivity = true,
            shortcutsArmed = true, glowActive = true,
            idleArmed = true))
    }

    @Test fun whatsNew_maxThreeBugfixNoPet() {
        assertTrue(WhatsNewLogic.FEATURES.size <= 3)
        assertTrue(WhatsNewLogic.FEATURES.none {
            it.body.contains("game", ignoreCase = true) ||
                it.title.contains("game", ignoreCase = true)
        })
        assertTrue(WhatsNewLogic.FEATURES.none {
            it.id == "pet" || it.toggleKey == "pet"
        })
        assertEquals("4.2.61", WhatsNewLogic.WHATS_NEW_VERSION)
    }

    @Test fun idleCardHeight_companionCompact() {
        val pet = CardData(CardType.IDLE, "idle",
            extra = mapOf("pet" to "true"))
        val plain = CardData(CardType.IDLE, "idle")
        assertEquals(148, cardHeightDp(pet, false))
        assertEquals(148, cardHeightDp(plain, false))
    }

    @Test fun colour_freeForEveryone() {
        assertEquals(PetColour.ORIGINAL, PetColour.fromName("junk"))
        assertEquals(PetColour.MINT, PetColour.fromName("MINT"))
    }
}

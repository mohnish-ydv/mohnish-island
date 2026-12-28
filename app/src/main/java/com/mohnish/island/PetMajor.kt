package com.mohnish.island

import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Living Island Pet — companion logic (v4.2.52).
 * Idle companion only: no games, quests, shop, rooms,
 * accessories or evolution. Pet never dies, no guilt copy,
 * lowest priority, bond only grows, minimalist words.
 */

// ------------------------------------------------------------------
// Bond / level / hearts / evolution
// ------------------------------------------------------------------

object PetGrowth {
    const val DAILY_CAP = 20
    const val BOND_PER_HEART = 10
    const val MAX_HEARTS = 5

    /** Hearts are the visible bond meter: 1 heart per 10 bond,
     *  partial fill so day-one taps visibly move it. */
    fun heartFills(bond: Int): List<Float> =
        (0 until MAX_HEARTS).map { i ->
            ((max(0, bond) - i * BOND_PER_HEART).toFloat() /
                BOND_PER_HEART).coerceIn(0f, 1f)
        }

    fun fullHearts(bond: Int): Int =
        (max(0, bond) / BOND_PER_HEART).coerceIn(0, MAX_HEARTS)

    /**
     * Earn bond honouring the daily cap. Returns
     * (newBond, newBondToday, gained). Past the cap the pet
     * still reacts — only growth pauses, never a guilt word.
     */
    fun earn(bond: Int, bondToday: Int, amount: Int): Triple<Int, Int, Int> {
        val room = max(0, DAILY_CAP - max(0, bondToday))
        val gain = min(max(0, amount), room)
        return Triple(max(0, bond) + gain, max(0, bondToday) + gain, gain)
    }

    /** Together days: distinct days the pet was greeted.
     *  Never resets — a missed day changes nothing. */
    fun togetherAfter(
        storedDays: Int, lastDay: Long, today: Long
    ): Pair<Int, Long> = when {
        lastDay == today -> max(0, storedDays) to today
        lastDay <= 0L -> max(1, storedDays) to today
        else -> (max(0, storedDays) + 1) to today
    }
}

// ------------------------------------------------------------------
// Moods, day phases, seasons, festivals (India)
// ------------------------------------------------------------------

enum class DayPhase { DAWN, MORNING, AFTERNOON, EVENING, NIGHT }

object PetWorld {
    fun dayPhase(hour24: Int): DayPhase = when (((hour24 % 24) + 24) % 24) {
        in 5..7 -> DayPhase.DAWN
        in 8..11 -> DayPhase.MORNING
        in 12..16 -> DayPhase.AFTERNOON
        in 17..20 -> DayPhase.EVENING
        else -> DayPhase.NIGHT
    }

    /**
     * Mood with nullable battery: unknown battery is neutral —
     * never fake 0%/100%, never "Sleepy" from missing data.
     * Sleep is activity-gated: night alone does not force sleep
     * while the user is actively using the phone.
     */
    fun mood(
        batteryPct: Int?,
        charging: Boolean,
        musicPlaying: Boolean,
        hour24: Int,
        msSinceInteraction: Long,
        msSinceActivity: Long
    ): PetMood {
        val pct = batteryPct?.coerceIn(0, 100)
        return when {
            msSinceInteraction in 0 until PetLogic.HAPPY_WINDOW_MS ->
                PetMood.HAPPY
            charging && pct != null && pct >= 100 -> PetMood.FULL
            !charging && pct != null && pct < PetLogic.LOW_BATTERY_PCT ->
                PetMood.LOW_BATTERY
            charging -> PetMood.CHARGING
            musicPlaying -> PetMood.MUSIC
            msSinceActivity >= PetLogic.SLEEP_AFTER_IDLE_MS &&
                (PetLogic.isNight(hour24) ||
                    msSinceActivity >= 4 * PetLogic.SLEEP_AFTER_IDLE_MS) ->
                PetMood.SLEEPING
            else -> PetMood.IDLE
        }
    }

    /** One short word. Low battery asks, never guilts. */
    fun moodWord(mood: PetMood, hour24: Int = 14): String = when (mood) {
        PetMood.IDLE -> when (dayPhase(hour24)) {
            DayPhase.DAWN -> "Good morning"
            DayPhase.EVENING -> "Golden hour"
            DayPhase.NIGHT -> "Cosy night"
            else -> "Chilling"
        }
        PetMood.HAPPY -> "Happy"
        PetMood.CHARGING -> "Charging"
        PetMood.FULL -> "Full!"
        PetMood.MUSIC -> "Vibing"
        PetMood.LOW_BATTERY -> "Need charge"
        PetMood.SLEEPING -> "Sleeping"
    }

    enum class Season { WINTER, SUMMER, MONSOON, FESTIVE }

    /** India seasons by month (1..12). */
    fun season(month: Int): Season = when (month) {
        12, 1, 2 -> Season.WINTER
        3, 4, 5 -> Season.SUMMER
        6, 7, 8, 9 -> Season.MONSOON
        else -> Season.FESTIVE // Oct-Nov
    }

    fun seasonProp(month: Int): String = when (season(month)) {
        Season.WINTER -> "scarf"
        Season.SUMMER -> "shades"
        Season.MONSOON -> "umbrella"
        Season.FESTIVE -> "diya"
    }

    data class Festival(val name: String, val prop: String, val greeting: String)

    // Fixed-date festivals (month to day).
    private val FIXED = mapOf(
        (1 to 1) to Festival("New Year", "party-hat", "Happy New Year!"),
        (1 to 14) to Festival("Makar Sankranti", "kite", "Happy Sankranti!"),
        (1 to 26) to Festival("Republic Day", "flag", "Happy Republic Day!"),
        (8 to 15) to Festival("Independence Day", "flag", "Happy Independence Day!"),
        (10 to 2) to Festival("Gandhi Jayanti", "flower", "Gandhi Jayanti"),
        (12 to 25) to Festival("Christmas", "santa-hat", "Merry Christmas!"),
        (12 to 31) to Festival("New Year Eve", "party-hat", "Almost New Year!")
    )

    // Movable festivals, 2026 + 2027 (year, month, day).
    private val MOVABLE = mapOf(
        Triple(2026, 3, 4) to Festival("Holi", "colours", "Happy Holi!"),
        Triple(2027, 3, 22) to Festival("Holi", "colours", "Happy Holi!"),
        Triple(2026, 3, 20) to Festival("Eid", "moon", "Eid Mubarak!"),
        Triple(2027, 3, 10) to Festival("Eid", "moon", "Eid Mubarak!"),
        Triple(2026, 8, 28) to Festival("Rakhi", "rakhi", "Happy Rakhi!"),
        Triple(2027, 8, 17) to Festival("Rakhi", "rakhi", "Happy Rakhi!"),
        Triple(2026, 9, 14) to Festival("Ganesh Chaturthi", "modak", "Ganpati Bappa Morya!"),
        Triple(2027, 9, 3) to Festival("Ganesh Chaturthi", "modak", "Ganpati Bappa Morya!"),
        Triple(2026, 10, 20) to Festival("Dussehra", "bow", "Happy Dussehra!"),
        Triple(2027, 10, 9) to Festival("Dussehra", "bow", "Happy Dussehra!"),
        Triple(2026, 11, 8) to Festival("Diwali", "diya", "Happy Diwali!"),
        Triple(2027, 10, 28) to Festival("Diwali", "diya", "Happy Diwali!"),
        Triple(2026, 11, 10) to Festival("Bhai Dooj", "tilak", "Happy Bhai Dooj!"),
        Triple(2027, 10, 30) to Festival("Bhai Dooj", "tilak", "Happy Bhai Dooj!")
    )

    fun festival(year: Int, month: Int, day: Int): Festival? =
        MOVABLE[Triple(year, month, day)] ?: FIXED[month to day]

    /** Pet birthday = first-enable day; user birthday optional
     *  (month/day, 0 = unset). */
    fun isBirthday(month: Int, day: Int, bMonth: Int, bDay: Int): Boolean =
        bMonth in 1..12 && bDay in 1..31 && month == bMonth && day == bDay
}

// ------------------------------------------------------------------
// Frame-rate tiers (battery frugal)
// ------------------------------------------------------------------

object PetFrameTiers {
    /** Delay between draw ticks; 0 = paused (static frame). */
    fun frameDelayMs(
        expanded: Boolean,
        interacting: Boolean,
        batterySaver: Boolean,
        batteryPct: Int?,
        reduceMotion: Boolean,
        visible: Boolean
    ): Long = when {
        !visible || reduceMotion -> 0L
        interacting -> 16L          // ~60fps while touching/playing
        expanded -> 33L             // ~30fps card
        batterySaver || (batteryPct != null && batteryPct < 15) -> 250L
        else -> 66L                 // ~15fps idle pill
    }
}

// ------------------------------------------------------------------
// Reactions: guest corner allowlist + one deferred celebration
// ------------------------------------------------------------------

enum class PetReaction { CHARGING, FULL, MUSIC, DOWNLOAD, TIMER, UNINSTALL, UNLOCK, NOTIFICATION, CALL_END, WORKER }

object PetReactions {
    /** Card types the pet may work on (v4.2.54 choreography).
     *  RED surfaces (OTP/payment/call/message/MyQR/scanner
     *  camera+UPI/widget/pin HUD) are DENIED here and in
     *  [PetChoreo454]; phase-gated types resolve there. */
    fun allowed(type: CardType): Boolean = when (type) {
        CardType.CHARGING, CardType.MEDIA, CardType.PROGRESS,
        CardType.COUNTDOWN, CardType.UNINSTALL, CardType.CLOCK,
        CardType.NAVIGATION, CardType.LIVE_UPDATE,
        CardType.FLASHLIGHT, CardType.SCREEN_RECORDING,
        CardType.VOICE, CardType.SPORTS, CardType.VOLUME,
        CardType.BRIGHTNESS -> true
        else -> false
    }

    fun forCard(type: CardType, percent: Int, isOn: Boolean): PetReaction? =
        when {
            !allowed(type) -> null
            type == CardType.CHARGING && percent >= 100 -> PetReaction.FULL
            type == CardType.CHARGING -> PetReaction.CHARGING
            type == CardType.MEDIA -> PetReaction.MUSIC
            type == CardType.PROGRESS -> PetReaction.DOWNLOAD
            type == CardType.COUNTDOWN -> PetReaction.TIMER
            // v4.2.53 CLOCK fix: was allowed but returned null, so
            // timer/pomodoro/stopwatch never got a pet.
            type == CardType.CLOCK -> PetReaction.TIMER
            type == CardType.UNINSTALL -> PetReaction.UNINSTALL
            else -> PetReaction.WORKER
        }

    /** One deferred celebration, TTL-bound; newer replaces older. */
    data class Deferred(val reaction: PetReaction, val atMs: Long)

    const val DEFERRED_TTL_MS = 10 * 60_000L

    fun deferredAlive(d: Deferred?, nowMs: Long): Boolean =
        d != null && nowMs - d.atMs in 0..DEFERRED_TTL_MS
}

// ------------------------------------------------------------------
// Colour choice (free for everyone, nothing to earn or buy)
// ------------------------------------------------------------------

enum class PetColour(val label: String, val bodyArgb: Long, val bellyArgb: Long) {
    ORIGINAL("Original", 0L, 0L),
    MINT("Mint", 0xFFD9F7E3, 0xFFB9EDCB),
    PEACH("Peach", 0xFFFFE3D3, 0xFFFFCDB2),
    SKY("Sky", 0xFFDCEEFF, 0xFFBFE0FF),
    LILAC("Lilac", 0xFFEDE4FF, 0xFFDCCBFF),
    BUTTER("Butter", 0xFFFFF3C4, 0xFFFFE79A),
    ROSE("Rose", 0xFFFFDCE8, 0xFFFFC2D6),
    COCOA("Cocoa", 0xFFE8D5C4, 0xFFD9BFA6);

    companion object {
        fun fromName(n: String?) = entries.firstOrNull { it.name == n } ?: ORIGINAL
    }
}

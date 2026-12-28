package com.mohnish.island

import android.content.Context
import androidx.compose.ui.graphics.Color

/**
 * Pomodoro (v4.2.35): focus / rest / long-rest cycles,
 * entirely in the island HUD. Default = Classic
 * 25 focus · 5 rest · 20 long rest, long rest after
 * 4 rounds (Cirillo's original; research supports
 * scheduled breaks, exact numbers are tunable — the
 * HUD says so in one short line, no lecture).
 */
object PomodoroLogic {
    enum class Phase { FOCUS, REST, LONG_REST }

    data class Preset(
        val name: String,
        val focusMin: Int,
        val restMin: Int,
        val longRestMin: Int,
        val rounds: Int,
        val builtIn: Boolean = false
    ) {
        fun clamped() = copy(
            name = name.trim().take(24).ifBlank { "Preset" },
            focusMin = focusMin.coerceIn(1, 180),
            restMin = restMin.coerceIn(1, 60),
            longRestMin = longRestMin.coerceIn(1, 90),
            rounds = rounds.coerceIn(1, 12)
        )
        fun summary() =
            "$focusMin · $restMin · $longRestMin ×$rounds"
    }

    val BUILT_INS = listOf(
        Preset("Classic", 25, 5, 20, 4, builtIn = true),
        Preset("Study", 45, 15, 30, 5, builtIn = true),
        Preset("Deep", 50, 10, 30, 3, builtIn = true)
    )
    val DEFAULT = BUILT_INS[0]
    const val MAX_USER_PRESETS = 12

    fun phaseLabel(phase: Phase): String = when (phase) {
        Phase.FOCUS -> "Focus"
        Phase.REST -> "Rest"
        Phase.LONG_REST -> "Long rest"
    }

    fun phaseMinutes(p: Preset, phase: Phase): Int =
        when (phase) {
            Phase.FOCUS -> p.focusMin
            Phase.REST -> p.restMin
            Phase.LONG_REST -> p.longRestMin
        }

    /**
     * Automatic cycle. [round] is the focus round just
     * finished / about to run (1-based). After the last
     * focus round comes the long rest, then round 1.
     * Returns next phase to its round number.
     */
    fun next(
        p: Preset, phase: Phase, round: Int
    ): Pair<Phase, Int> = when (phase) {
        Phase.FOCUS ->
            if (round >= p.rounds) Phase.LONG_REST to round
            else Phase.REST to round
        Phase.REST -> Phase.FOCUS to (round + 1)
        Phase.LONG_REST -> Phase.FOCUS to 1
    }

    /** Save/replace a user preset by name (case-blind). */
    fun saved(
        user: List<Preset>, preset: Preset
    ): List<Preset> {
        val clean = preset.clamped().copy(builtIn = false)
        return (listOf(clean) + user.filter {
            !it.name.equals(clean.name, ignoreCase = true)
        }).take(MAX_USER_PRESETS)
    }

    fun removed(
        user: List<Preset>, name: String
    ): List<Preset> = user.filter {
        !it.name.equals(name, ignoreCase = true)
    }

    private fun esc(s: String) = s
        .replace("\\", "\\\\").replace("\t", "\\t")
        .replace("\n", "\\n")
    private fun unesc(s: String): String {
        val out = StringBuilder(); var i = 0
        while (i < s.length) {
            if (s[i] == '\\' && i + 1 < s.length) {
                out.append(
                    when (s[i + 1]) {
                        't' -> '\t'; 'n' -> '\n'
                        else -> s[i + 1]
                    }); i += 2
            } else { out.append(s[i]); i++ }
        }
        return out.toString()
    }

    fun encode(list: List<Preset>): String =
        list.joinToString("\n") {
            listOf(
                esc(it.name), it.focusMin, it.restMin,
                it.longRestMin, it.rounds
            ).joinToString("\t")
        }

    fun decode(stored: String): List<Preset> {
        if (stored.isBlank()) return emptyList()
        return stored.split("\n").mapNotNull { line ->
            val p = line.split("\t")
            if (p.size != 5) return@mapNotNull null
            Preset(
                unesc(p[0]),
                p[1].toIntOrNull() ?: return@mapNotNull null,
                p[2].toIntOrNull() ?: return@mapNotNull null,
                p[3].toIntOrNull() ?: return@mapNotNull null,
                p[4].toIntOrNull() ?: return@mapNotNull null
            ).clamped()
        }.take(MAX_USER_PRESETS)
    }

    fun fromExtra(extra: Map<String, String>): Preset =
        Preset(
            extra["pomoName"] ?: DEFAULT.name,
            extra["pomoFocus"]?.toIntOrNull() ?: DEFAULT.focusMin,
            extra["pomoRest"]?.toIntOrNull() ?: DEFAULT.restMin,
            extra["pomoLong"]?.toIntOrNull()
                ?: DEFAULT.longRestMin,
            extra["pomoRounds"]?.toIntOrNull() ?: DEFAULT.rounds
        ).clamped()

    fun toExtra(p: Preset): Map<String, String> = mapOf(
        "pomoName" to p.name,
        "pomoFocus" to p.focusMin.toString(),
        "pomoRest" to p.restMin.toString(),
        "pomoLong" to p.longRestMin.toString(),
        "pomoRounds" to p.rounds.toString()
    )
}

object PomodoroHub {
    const val ID = "clock_pomodoro"
    private val handler =
        android.os.Handler(android.os.Looper.getMainLooper())
    @Volatile private var generation = 0

    private fun accent(phase: PomodoroLogic.Phase) =
        when (phase) {
            PomodoroLogic.Phase.FOCUS -> Color(0xFFFF453A)
            PomodoroLogic.Phase.REST -> Color(0xFF30D158)
            PomodoroLogic.Phase.LONG_REST -> Color(0xFF64D2FF)
        }

    fun start(context: Context, preset: PomodoroLogic.Preset) {
        publish(
            context, preset.clamped(),
            PomodoroLogic.Phase.FOCUS, 1, paused = false)
    }

    private fun publish(
        context: Context,
        preset: PomodoroLogic.Preset,
        phase: PomodoroLogic.Phase,
        round: Int,
        paused: Boolean,
        frozenMs: Long = 0L,
        alert: Boolean = false,
        // Chime for the phase that just FINISHED; only
        // set on a natural phase end (alert), never skip.
        finishedSound: CompletionSound? = null
    ) {
        val app = context.applicationContext
        val now = android.os.SystemClock.elapsedRealtime()
        val durationMs =
            PomodoroLogic.phaseMinutes(preset, phase) * 60_000L
        val remaining = if (paused) {
            frozenMs.takeIf { it > 0 } ?: durationMs
        } else durationMs
        val label = PomodoroLogic.phaseLabel(phase) +
            " · Round $round/${preset.rounds}"
        val card = CardData(
            type = CardType.CLOCK, id = ID,
            title = label, labelText = label,
            accent = accent(phase),
            extra = PomodoroLogic.toExtra(preset) + mapOf(
                "kind" to "timer",
                "pomodoro" to "true",
                "pomoPhase" to phase.name,
                "pomoRound" to round.toString(),
                "durationMs" to durationMs.toString(),
                "anchorElapsedMs" to (now + remaining).toString(),
                "anchorUp" to "false",
                "paused" to paused.toString(),
                "frozenMs" to remaining.toString()
            ),
            isOngoing = true
        )
        val existing = IslandState.state.value.cards
            .any { it.id == ID }
        if (existing) {
            IslandState.upsertCard(card, stealIfNew = false)
        } else {
            IslandState.replaceToolboxWith(card)
        }
        if (!paused) schedule(app, remaining)
        else generation++
        if (alert) {
            // Gentle phase-change alert: surface + haptic,
            // never a banner, never auto-dismiss the cycle.
            IslandState.bringToTopId(ID)
            IslandState.setExpanded(true)
            Actions.haptic(app)
            if (finishedSound != null) {
                CompletionSounds.startAlarm(
                    app, finishedSound,
                    enabled = Prefs.completionSoundEnabled)
            }
        }
        OverlayController.refreshVisibility()
    }

    private fun schedule(context: Context, delayMs: Long) {
        val app = context.applicationContext
        val gen = ++generation
        handler.postDelayed({
            if (gen != generation) return@postDelayed
            advance(app, alert = true)
        }, delayMs.coerceAtLeast(0L))
    }

    /** Phase finished (or skipped): automatic next phase. */
    fun advance(context: Context, alert: Boolean = false) {
        val card = IslandState.state.value.cards
            .firstOrNull { it.id == ID } ?: return
        if (!alert && card.extra["paused"] == "true") {
            // Skip while paused lands paused on next phase.
        }
        val preset = PomodoroLogic.fromExtra(card.extra)
        val phase = runCatching {
            PomodoroLogic.Phase.valueOf(
                card.extra["pomoPhase"] ?: "FOCUS")
        }.getOrDefault(PomodoroLogic.Phase.FOCUS)
        val round = card.extra["pomoRound"]?.toIntOrNull() ?: 1
        val (nextPhase, nextRound) =
            PomodoroLogic.next(preset, phase, round)
        publish(
            context, preset, nextPhase, nextRound,
            paused = card.extra["paused"] == "true" && !alert,
            alert = alert,
            // Alert guard: skip (alert=false) stays silent;
            // a natural end chimes for the finished phase.
            finishedSound = if (!alert) null
            else if (phase == PomodoroLogic.Phase.FOCUS)
                CompletionSound.POMODORO_FOCUS_DONE
            else CompletionSound.POMODORO_BREAK_DONE)
    }

    fun skip(context: Context) {
        CompletionSounds.stop()
        advance(context)
    }

    fun toggle(context: Context) {
        CompletionSounds.stop()
        val card = IslandState.state.value.cards
            .firstOrNull { it.id == ID } ?: return
        val preset = PomodoroLogic.fromExtra(card.extra)
        val phase = runCatching {
            PomodoroLogic.Phase.valueOf(
                card.extra["pomoPhase"] ?: "FOCUS")
        }.getOrDefault(PomodoroLogic.Phase.FOCUS)
        val round = card.extra["pomoRound"]?.toIntOrNull() ?: 1
        val now = android.os.SystemClock.elapsedRealtime()
        if (card.extra["paused"] == "true") {
            val frozen = card.extra["frozenMs"]
                ?.toLongOrNull()?.takeIf { it > 0 }
                ?: PomodoroLogic.phaseMinutes(preset, phase) *
                    60_000L
            // Resume with the frozen remainder.
            val label = PomodoroLogic.phaseLabel(phase) +
                " · Round $round/${preset.rounds}"
            IslandState.upsertCard(
                card.copy(
                    title = label, labelText = label,
                    extra = card.extra + mapOf(
                        "paused" to "false",
                        "anchorElapsedMs" to
                            (now + frozen).toString()
                    ),
                    updatedAt = System.currentTimeMillis()),
                stealIfNew = false)
            schedule(context, frozen)
        } else {
            val deadline = card.extra["anchorElapsedMs"]
                ?.toLongOrNull() ?: now
            generation++
            IslandState.upsertCard(
                card.copy(
                    extra = card.extra + mapOf(
                        "paused" to "true",
                        "frozenMs" to IslandTimerLogic
                            .remainingMs(deadline, now).toString()
                    ),
                    updatedAt = System.currentTimeMillis()),
                stealIfNew = false)
        }
        OverlayController.refreshVisibility()
    }

    /** Reset = current phase starts over, paused state kept. */
    fun reset(context: Context) {
        val card = IslandState.state.value.cards
            .firstOrNull { it.id == ID } ?: return
        val preset = PomodoroLogic.fromExtra(card.extra)
        val phase = runCatching {
            PomodoroLogic.Phase.valueOf(
                card.extra["pomoPhase"] ?: "FOCUS")
        }.getOrDefault(PomodoroLogic.Phase.FOCUS)
        val round = card.extra["pomoRound"]?.toIntOrNull() ?: 1
        publish(
            context, preset, phase, round,
            paused = card.extra["paused"] == "true")
    }

    fun stop() {
        CompletionSounds.stop()
        generation++
        IslandState.removeCardNow(ID)
        if (IslandState.state.value.cards.isEmpty()) {
            IslandState.setExpanded(false)
        }
        OverlayController.refreshVisibility()
    }

    fun isRunning(): Boolean =
        IslandState.state.value.cards.any { it.id == ID }
}

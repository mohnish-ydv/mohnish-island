package com.mohnish.island

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * v4.2.58 pet story system — 100x polish after the v4.2.57
 * owner-video audit (empty-left stage, angry/shocked face,
 * morph decapitation, blank pill).
 *
 * One centred stage, one clock, physical contact:
 *  - 88dp stage, radius 38, top = max(status, cutout)+8
 *    (pill geometry / top margin locked, unchanged).
 *  - Strip-relative scene (strip-28dp, 272–336dp): label
 *    safe-zone left, 66dp pet (75% of stage height) and a
 *    ~56dp prop as one balanced group; no empty left third,
 *    label can never collide with the pet's head.
 *  - Short purposeful travel, paw lands ≤4dp from the
 *    mechanism, mechanism changes in ≥2 steps with re-grip,
 *    proud payoff. Breath/blink/tail/appendage lag run on
 *    the same clock through holds and the exit morph.
 *  - Story clock starts after the vessel morph-in
 *    (StoryClock457.MORPH_IN_MS) so the opening is seen;
 *    deadline = start + morph-in + duration. Exit keeps the
 *    strip composed while the shell collapses (IslandState).
 *  - Every quick (30) + live variant keeps its own path, prop
 *    and mechanism; on/off pairs are inverse operations.
 *    RED (OTP/payment/call/message/MyQR/scanner/widget/
 *    toolbox) and user-driven controls have no story at all.
 */
object StoryGeometry457 {
    const val HEIGHT_DP = 88
    const val RADIUS_DP = 38f
    const val TOP_GAP_DP = 8f

    /** Nominal scene width (at a 344dp strip); the live
     *  scene scales strip-relative, see sceneWidthDp. */
    const val SCENE_W_DP = 300f
    const val PET_DP = 66f
    const val PROP_H_DP = 56f
    const val PROP_W_DP = 72f
    const val GROUND_DP = 84f

    // Scene-local layout (dp from scene left / ground line).
    // Label safe-zone 0..88; pet+prop group fills the rest.
    const val LABEL_W_DP = 88f
    const val START_CX = 118f
    const val CONTACT_CX = 178f
    const val PROP_CX = 246f
    const val MECH_X = 218f
    const val PAW_X = 214f
    const val TRAVEL_DP = CONTACT_CX - START_CX // 60dp

    /** Screen-recording expanded width: screen-16, 320..384. */
    fun widthDp(screenWidthDp: Float): Float =
        IslandGeometry.expandedWidthDp(screenWidthDp)

    /** Never top-cut: below status bar AND cutout, +8dp air. */
    fun topDp(statusBarDp: Float, cutoutBottomDp: Float): Float =
        maxOf(statusBarDp, cutoutBottomDp) + TOP_GAP_DP

    fun sideMarginDp(screenWidthDp: Float): Float =
        (screenWidthDp - widthDp(screenWidthDp)) / 2f

    /** Strip-relative scene width: balanced margins at
     *  every expanded width, never a fixed island of action
     *  floating in a wider black void. */
    fun sceneWidthDp(stripWidthDp: Float): Float =
        (stripWidthDp - 28f).coerceIn(272f, 336f)

    /** Horizontal scale from nominal scene to live scene. */
    fun sceneScale(stripWidthDp: Float): Float =
        sceneWidthDp(stripWidthDp) / SCENE_W_DP

    fun sceneLeftDp(stripWidthDp: Float): Float =
        (stripWidthDp - sceneWidthDp(stripWidthDp)) / 2f

    /** Scene as a fraction of strip width. */
    fun occupiedFraction(stripWidthDp: Float): Float =
        sceneWidthDp(stripWidthDp) / stripWidthDp
}

/** Physical verb the pet performs on the mechanism. */
enum class StoryVerb457 {
    PUSH, PULL, LIFT, TURN, PRESS, CARRY, CLIMB, ORBIT,
    RIDE, SWEEP, STIR
}

/** How the pet stages the work across the scene. */
enum class StoryMode457 {
    /** Travel in, operate the mechanism at the prop. */
    APPROACH,
    /** Start gripping the mechanism, pull it away travelling. */
    PULL_AWAY,
    /** Carry/push the working object in to the prop. */
    CARRY_IN,
    /** Ride across the scene on/with the prop. */
    RIDE_ACROSS,
    /** Shuttle between pile and prop, loading in steps. */
    SHUTTLE
}

enum class StoryEmotion457 {
    HAPPY, PROUD, CONTENT, CALM, SLEEPY, WORRIED, DIZZY
}

enum class StoryExpression457 {
    CURIOUS, FOCUSED, EFFORT, HAPPY, CONTENT, CALM,
    SLEEPY, WORRIED, DIZZY
}

data class StorySpec457(
    val base: StorySpec456,
    val verb: StoryVerb457,
    val mode: StoryMode457,
    val emotion: StoryEmotion457,
    val durationMs: Long,
    /** Fraction of story when the paw first contacts. */
    val contactT: Float,
    /** Fraction when mechanism work completes. */
    val workEndT: Float,
    /** Pet lift at the mechanism (climb/step), dp up. */
    val liftDp: Float = 0f,
    /** Paw height at the mechanism, dp above ground. */
    val pawHeightDp: Float = 30f,
    /** Wide props shift left so nothing leaves the scene. */
    val wideShiftDp: Float = 0f,
    /** Strip-relative horizontal scale (renderer-set). */
    val xScale: Float = 1f
) {
    val id: String get() = base.id
    val path: StoryPath456 get() = base.path
    val prop: StoryProp456 get() = base.prop
    val inverseId: String? get() = base.inverseId

    /** Pull direction: -1 pull away left, +1 pull open right
     *  (dark-off curtain: grip the edge, travel right). */
    val pullDir: Float get() = if (id == "dark_off") 1f else -1f
    val startCx: Float get() =
        StoryGeometry457.START_CX * xScale
    /** Pull-away end: a short haul, never a rope-arm trek
     *  across an empty stage. */
    val pullEndCx: Float get() = contactCx - 44f * xScale
    val contactCx: Float get() =
        (StoryGeometry457.CONTACT_CX - wideShiftDp) * xScale
    val propCx: Float get() =
        (StoryGeometry457.PROP_CX - wideShiftDp) * xScale
    val mechX: Float get() =
        (StoryGeometry457.MECH_X - wideShiftDp) * xScale
    val pawX: Float get() =
        (StoryGeometry457.PAW_X - wideShiftDp) * xScale
    val travelDp: Float get() = abs(contactCx - startCx)

    /** Mechanism step windows: step1, re-grip, step2. */
    val step1EndT: Float get() =
        contactT + (workEndT - contactT) * 0.42f
    val step2StartT: Float get() =
        contactT + (workEndT - contactT) * 0.58f
}

data class StoryPose457(
    /** Pet centre, scene-local dp. */
    val xDp: Float,
    /** Vertical offset from ground, dp (negative = up). */
    val yDp: Float,
    val leanDeg: Float,
    /** Volume-preserving squash amount (see renderer). */
    val squash: Float,
    val facing: Float,
    val gazeX: Float,
    val gazeY: Float,
    /** Paw point, scene-local dp from scene left / ground. */
    val pawXD: Float,
    val pawYD: Float,
    /** Leg step phase (radians); feet alternate from this. */
    val stepPhase: Float,
    /** Tail / appendage follow-through, degrees. */
    val tailDeg: Float,
    val appendageDeg: Float,
    val expression: StoryExpression457,
    /** 0..1 mechanism-work effort (arm strain, brow). */
    val effort: Float
)

object Story457 {

    private fun verbFor(id: String): StoryVerb457 = when (id) {
        "low20" -> StoryVerb457.PUSH
        "low10" -> StoryVerb457.TURN
        "low5" -> StoryVerb457.LIFT
        "unlock" -> StoryVerb457.CLIMB
        "updated" -> StoryVerb457.PUSH
        "wifi_on" -> StoryVerb457.PRESS
        "wifi_off" -> StoryVerb457.PULL
        "buds_on" -> StoryVerb457.LIFT
        "buds_off" -> StoryVerb457.PULL
        "bt_on" -> StoryVerb457.TURN
        "bt_off" -> StoryVerb457.PULL
        "plane_on" -> StoryVerb457.PUSH
        "plane_off" -> StoryVerb457.CARRY
        "hotspot_on" -> StoryVerb457.CLIMB
        "hotspot_off" -> StoryVerb457.PULL
        "vpn_on" -> StoryVerb457.LIFT
        "vpn_off" -> StoryVerb457.PULL
        "dnd_on" -> StoryVerb457.PULL
        "dnd_off" -> StoryVerb457.PRESS
        "bright_auto_on" -> StoryVerb457.PRESS
        "bright_auto_off" -> StoryVerb457.PULL
        "dark_on" -> StoryVerb457.PULL
        "dark_off" -> StoryVerb457.PULL
        "rotate_on" -> StoryVerb457.TURN
        "rotate_off" -> StoryVerb457.PUSH
        "silent" -> StoryVerb457.PRESS
        "vibrate" -> StoryVerb457.PRESS
        "sound" -> StoryVerb457.PRESS
        "usb_on" -> StoryVerb457.PUSH
        "usb_off" -> StoryVerb457.PULL
        "charging" -> StoryVerb457.CARRY
        "charge_full" -> StoryVerb457.PULL
        "media_play" -> StoryVerb457.PUSH
        "media_pause" -> StoryVerb457.LIFT
        "nav_guide" -> StoryVerb457.PUSH
        "nav_reroute" -> StoryVerb457.TURN
        "nav_arrived" -> StoryVerb457.PRESS
        "timer" -> StoryVerb457.TURN
        "stopwatch" -> StoryVerb457.ORBIT
        "pomo_focus" -> StoryVerb457.PUSH
        "pomo_rest" -> StoryVerb457.LIFT
        "pomo_long" -> StoryVerb457.CLIMB
        "countdown" -> StoryVerb457.PULL
        "recording" -> StoryVerb457.PRESS
        "rec_pause" -> StoryVerb457.PRESS
        "voice_rec" -> StoryVerb457.PRESS
        "voice_pause" -> StoryVerb457.PRESS
        "progress" -> StoryVerb457.CARRY
        "progress_done" -> StoryVerb457.PRESS
        "progress_fail" -> StoryVerb457.CARRY
        "uninstall" -> StoryVerb457.SWEEP
        "sports" -> StoryVerb457.PRESS
        "live0" -> StoryVerb457.PRESS
        "live1" -> StoryVerb457.STIR
        "live2" -> StoryVerb457.LIFT
        "live3" -> StoryVerb457.RIDE
        "live4" -> StoryVerb457.CARRY
        "rest_timer" -> StoryVerb457.LIFT
        else -> StoryVerb457.PRESS
    }

    private fun modeFor(id: String): StoryMode457 = when (id) {
        // Grip the mechanism and pull it away, travelling:
        // the inverse of approach-and-operate.
        "wifi_off", "buds_off", "bt_off", "hotspot_off",
        "vpn_off", "dnd_on", "dnd_off", "dark_on", "dark_off",
        "bright_auto_off", "usb_off", "charge_full" ->
            StoryMode457.PULL_AWAY
        "unlock", "charging", "updated", "plane_off",
        "live4" -> StoryMode457.CARRY_IN
        "live3" -> StoryMode457.RIDE_ACROSS
        "progress" -> StoryMode457.SHUTTLE
        else -> StoryMode457.APPROACH
    }

    private fun emotionFor(id: String): StoryEmotion457 = when (id) {
        "low20", "low10", "low5", "progress_fail" ->
            StoryEmotion457.WORRIED
        "dnd_on", "dark_on", "pomo_rest", "pomo_long" ->
            StoryEmotion457.SLEEPY
        "charging" -> StoryEmotion457.CONTENT
        "charge_full", "unlock", "progress_done",
        "nav_arrived", "live4" -> StoryEmotion457.PROUD
        "nav_reroute" -> StoryEmotion457.DIZZY
        "wifi_off", "buds_off", "bt_off", "hotspot_off",
        "vpn_off", "usb_off", "bright_auto_off", "plane_off",
        "silent", "media_pause", "rec_pause", "voice_pause" ->
            StoryEmotion457.CALM
        else -> StoryEmotion457.HAPPY
    }

    private fun liftFor(id: String): Float = when (id) {
        "unlock", "hotspot_on" -> 9f
        "pomo_long" -> 7f
        "low5", "bright_auto_off" -> 8f
        "sports" -> 7f
        "countdown", "live2", "media_pause" -> 6f
        else -> 0f
    }

    private fun wideShiftFor(prop: StoryProp456): Float =
        when (prop) {
            StoryProp456.TRUCK_BOXES, StoryProp456.MAP_PIN,
            StoryProp456.MAP_SPIN_PROP, StoryProp456.MAP_FLAG,
            StoryProp456.PLANE_TOWERS_ON,
            StoryProp456.PLANE_FLAG_OFF,
            StoryProp456.SCOOTER_LOAD,
            StoryProp456.SCOOTER_RIDE_PROP,
            StoryProp456.BARBELL, StoryProp456.TURNTABLE_ON,
            StoryProp456.TURNTABLE_OFF,
            StoryProp456.DESK_TOMATO, StoryProp456.CUP_TOMATO,
            StoryProp456.HAMMOCK_CLOCK,
            StoryProp456.SCORE_FLAG -> 6f
            else -> 0f
        }

    private fun wrap(base: StorySpec456): StorySpec457 {
        val mode = modeFor(base.id)
        val contactT = when (mode) {
            StoryMode457.PULL_AWAY -> 0.10f
            StoryMode457.CARRY_IN -> 0.42f
            StoryMode457.RIDE_ACROSS,
            StoryMode457.SHUTTLE -> 0.30f
            StoryMode457.APPROACH -> 0.36f
        }
        val workEndT = when (mode) {
            StoryMode457.PULL_AWAY -> 0.62f
            StoryMode457.CARRY_IN -> 0.78f
            StoryMode457.SHUTTLE -> 0.80f
            else -> 0.74f
        }
        return StorySpec457(
            base = base,
            verb = verbFor(base.id),
            mode = mode,
            emotion = emotionFor(base.id),
            // Room for anticipation + 102dp travel + two
            // mechanism steps + reaction; never rushed,
            // never padded with a dead hold.
            durationMs = (base.durationMs + 600L)
                .coerceIn(2600L, 3600L),
            contactT = contactT,
            workEndT = workEndT,
            liftDp = liftFor(base.id),
            pawHeightDp = when (base.id) {
                "charging", "charge_full", "usb_on",
                "usb_off" -> 20f
                "unlock" -> 28f
                else -> 34f
            },
            wideShiftDp = wideShiftFor(base.prop)
        )
    }

    fun forEvent(event: CapsuleEvent): StorySpec457 =
        wrap(StoryCatalog456.forEvent(event))

    /** Live story, or null = no strip (RED / user-driven). */
    fun forCard(card: CardData): StorySpec457? =
        StoryCatalog456.forCard(card)?.let { wrap(it) }

    fun allQuick(): List<StorySpec457> =
        CapsuleEvent.entries.map { forEvent(it) }

    /** Every live variant card, for previews/tests/GIFs. */
    fun liveCatalogueCards(): List<CardData> = listOf(
        CardData(CardType.CHARGING, percent = 50),
        CardData(CardType.CHARGING, percent = 100),
        CardData(CardType.MEDIA, isPlaying = true),
        CardData(CardType.MEDIA, isPlaying = false),
        CardData(CardType.NAVIGATION),
        CardData(
            CardType.NAVIGATION,
            extra = mapOf("phase" to "REROUTING")),
        CardData(
            CardType.NAVIGATION,
            extra = mapOf("phase" to "ARRIVED")),
        CardData(
            CardType.CLOCK, extra = mapOf("kind" to "timer")),
        CardData(
            CardType.CLOCK,
            extra = mapOf("kind" to "stopwatch")),
        CardData(
            CardType.CLOCK, extra = mapOf(
                "pomodoro" to "true",
                "pomodoroPhase" to "FOCUS")),
        CardData(
            CardType.CLOCK, extra = mapOf(
                "pomodoro" to "true",
                "pomodoroPhase" to "REST")),
        CardData(
            CardType.CLOCK, extra = mapOf(
                "pomodoro" to "true",
                "pomodoroPhase" to "LONG_REST")),
        CardData(CardType.COUNTDOWN),
        CardData(CardType.SCREEN_RECORDING),
        CardData(
            CardType.SCREEN_RECORDING,
            extra = mapOf("paused" to "true")),
        CardData(CardType.VOICE),
        CardData(
            CardType.VOICE, extra = mapOf("paused" to "true")),
        CardData(CardType.PROGRESS, percent = 40),
        CardData(CardType.PROGRESS, percent = 100),
        CardData(
            CardType.PROGRESS, percent = 40,
            extra = mapOf("failed" to "true")),
        CardData(CardType.UNINSTALL),
        CardData(CardType.SPORTS),
        CardData(
            CardType.GRAVL,
            extra = mapOf("kind" to RestTimerLogic.KIND))
    ) + (0..4).map { stage ->
        CardData(
            CardType.LIVE_UPDATE,
            extra = mapOf("stageIndex" to stage.toString()))
    }

    fun allLive(): List<StorySpec457> =
        liveCatalogueCards().map { card ->
            forCard(card) ?: error("missing live ${card.type}")
        }

    fun all(): List<StorySpec457> = allQuick() + allLive()

    private val byIdMap: Map<String, StorySpec457> by lazy {
        all().associateBy { it.id }
    }

    /** Frozen-spec lookup: a running story never swaps spec
     *  mid-clock when live fields change under it. */
    fun byId(id: String?): StorySpec457? = byIdMap[id]

    /**
     * Mechanism state 0..1: inert before paw contact, step 1
     * to 0.5, re-grip hold, step 2 to 1. Two visible steps,
     * causality preserved (nothing moves before contact).
     */
    fun mechanismAt(spec: StorySpec457, tRaw: Float): Float {
        val t = tRaw.coerceIn(0f, 1f)
        return when {
            t < spec.contactT -> 0f
            t < spec.step1EndT -> 0.5f * smooth(
                (t - spec.contactT) /
                    (spec.step1EndT - spec.contactT))
            t < spec.step2StartT -> 0.5f
            t < spec.workEndT -> 0.5f + 0.5f * smooth(
                (t - spec.step2StartT) /
                    (spec.workEndT - spec.step2StartT))
            else -> 1f
        }
    }

    private fun smooth(x: Float): Float {
        val c = x.coerceIn(0f, 1f)
        return c * c * (3f - 2f * c)
    }

    private fun easeOut(x: Float): Float {
        val c = x.coerceIn(0f, 1f)
        return 1f - (1f - c) * (1f - c) * (1f - c)
    }

    private fun lerp(a: Float, b: Float, t: Float) =
        a + (b - a) * t

    /**
     * Pet pose at [elapsedMs] on the single story clock.
     * Story fraction clamps at the payoff; micro-motion
     * (breath, tail, appendage, blink phase in the rig) keeps
     * running past the end so the exit morph never freezes.
     */
    fun poseAt(spec: StorySpec457, elapsedMs: Long): StoryPose457 {
        val t = (elapsedMs.toFloat() / spec.durationMs)
            .coerceIn(0f, 1f)
        val ms = elapsedMs.toFloat()
        val contact = spec.contactT
        val workEnd = spec.workEndT
        val startCx = spec.startCx
        val contactCx = spec.contactCx
        val pawRestY = -spec.pawHeightDp -
            spec.liftDp * 0.5f

        var x: Float
        var y = 0f
        var lean = 0f
        var squash = 0f
        var facing = 1f
        var gazeX = 1f
        var gazeY = 0.55f // eyes on the prop, not camera
        var pawX: Float
        var pawY: Float
        var effort = 0f
        var expression = StoryExpression457.CURIOUS
        var travelled = 0f

        when (spec.mode) {
            StoryMode457.PULL_AWAY -> {
                // Grip at the mechanism, lean back, pull the
                // mechanism away travelling left in two steps.
                val pull = mechanismAt(spec, t)
                x = if (spec.pullDir < 0f)
                    lerp(contactCx, spec.pullEndCx, pull)
                else lerp(startCx, contactCx, pull)
                travelled = abs(x - spec.startCx)
                facing = 1f // faces the mechanism it pulls
                lean = when {
                    t < contact -> -6f * smooth(t / contact)
                    t < workEnd -> -11f
                    else -> -11f * (1f - smooth(
                        (t - workEnd) / (1f - workEnd)))
                }
                squash = when {
                    t < contact -> 0.09f * sin(
                        (t / contact) * PI.toFloat())
                    t < workEnd -> 0.06f +
                        0.05f * abs(sin(pull * 2f * PI.toFloat()))
                    else -> 0.05f * sin(
                        ((t - workEnd) / (1f - workEnd)) *
                            PI.toFloat())
                }
                y = if (t in contact..workEnd)
                    -abs(sin(pull * 3f * PI.toFloat())) * 2.5f
                else 0f
                pawX = x + 36f
                pawY = pawRestY + sin(pull * 2f * PI.toFloat()) * 3f
                effort = if (t in contact..workEnd) 1f else 0f
                expression = when {
                    t < contact -> StoryExpression457.CURIOUS
                    t < workEnd -> StoryExpression457.EFFORT
                    else -> payoffExpression(spec.emotion)
                }
                if (t >= workEnd) {
                    // Payoff: small hop, look back at camera.
                    val p = (t - workEnd) / (1f - workEnd)
                    y -= sin(p * PI.toFloat()) *
                        if (spec.emotion ==
                            StoryEmotion457.SLEEPY) 2f else 7f
                    gazeX = lerp(1f, 0f, smooth(p * 2f))
                    gazeY = lerp(0.55f, -0.15f, smooth(p * 2f))
                    pawX = x + lerp(36f, 22f, smooth(p))
                    pawY = lerp(pawY, -54f, smooth(p))
                }
            }
            else -> {
                // Approach / carry / ride / shuttle: anticipate,
                // travel with steps, work the mechanism in two
                // steps, react.
                val anticipateEnd = 0.07f
                when {
                    t < anticipateEnd -> {
                        val p = t / anticipateEnd
                        x = startCx - 4f * sin(p * PI.toFloat())
                        squash = 0.11f * sin(p * PI.toFloat())
                        lean = -5f * sin(p * PI.toFloat())
                        pawX = x + 18f
                        pawY = -26f
                    }
                    t < contact -> {
                        val p = smooth(
                            (t - anticipateEnd) /
                                (contact - anticipateEnd))
                        x = lerp(startCx, contactCx, p)
                        travelled = x - startCx
                        // Step bob + arc; climb rises late.
                        y = -abs(sin(p * 3f * PI.toFloat())) * 3f -
                            spec.liftDp * smooth(
                                ((p - 0.7f) / 0.3f).coerceIn(0f, 1f))
                        lean = 8f * sin(p * PI.toFloat())
                        squash = -0.05f * sin(p * PI.toFloat())
                        pawX = x + lerp(18f, 36f, p)
                        pawY = lerp(-26f, pawRestY, p) +
                            sin(p * 3f * PI.toFloat()) * 2f
                    }
                    t < workEnd -> {
                        val work = (t - contact) /
                            (workEnd - contact)
                        val mech = mechanismAt(spec, t)
                        travelled = contactCx - startCx
                        x = contactCx
                        y = -spec.liftDp
                        effort = 1f
                        expression =
                            if (work in 0.42f..0.58f)
                                StoryExpression457.FOCUSED
                            else StoryExpression457.EFFORT
                        // Verb body language: weight into the
                        // mechanism, never parked.
                        when (spec.verb) {
                            StoryVerb457.PUSH, StoryVerb457.CARRY -> {
                                x += 4f * sin(mech * 2f * PI.toFloat())
                                lean = 10f
                                squash = 0.07f *
                                    abs(sin(mech * 2f * PI.toFloat()))
                            }
                            StoryVerb457.PULL -> {
                                x -= 5f * sin(mech * PI.toFloat())
                                lean = -9f
                                squash = 0.08f *
                                    sin(mech * PI.toFloat())
                            }
                            StoryVerb457.LIFT, StoryVerb457.CLIMB -> {
                                y -= 5f * sin(mech * PI.toFloat())
                                lean = 6f
                                squash = 0.09f *
                                    abs(sin(mech * 2f * PI.toFloat()))
                            }
                            StoryVerb457.TURN, StoryVerb457.ORBIT,
                            StoryVerb457.STIR -> {
                                x += cos(mech * 2f * PI.toFloat()) * 4f
                                y -= abs(sin(mech * 2f * PI.toFloat())) * 3f
                                lean = sin(mech * 2f * PI.toFloat()) * 9f
                                squash = 0.05f *
                                    abs(sin(mech * 2f * PI.toFloat()))
                            }
                            StoryVerb457.PRESS -> {
                                x += 2.5f *
                                    abs(sin(mech * 2f * PI.toFloat()))
                                lean = 8f
                                squash = 0.10f *
                                    abs(sin(mech * 2f * PI.toFloat()))
                            }
                            StoryVerb457.SWEEP -> {
                                x += sin(work * 4f * PI.toFloat()) * 8f
                                lean = sin(work * 4f * PI.toFloat()) * 8f
                                squash = 0.04f
                            }
                            StoryVerb457.RIDE -> {
                                y -= abs(sin(work * 6f * PI.toFloat())) * 2f
                                lean = 5f
                                squash = 0.03f
                            }
                        }
                        if (spec.mode == StoryMode457.SHUTTLE) {
                            // Load step 1 at the truck, shuttle
                            // back for the next box during the
                            // re-grip hold, load step 2.
                            val shuttle = if (work in 0.42f..0.58f)
                                sin((work - 0.42f) / 0.16f *
                                    PI.toFloat())
                            else 0f
                            x = lerp(contactCx, startCx + 26f,
                                shuttle)
                            facing = if (work in 0.42f..0.50f)
                                -1f else 1f
                            y = -abs(sin(work * 6f * PI.toFloat())) * 3f
                            lean = 7f * facing
                        }
                        pawX = spec.pawX
                        pawY = pawRestY + when (spec.verb) {
                            StoryVerb457.TURN, StoryVerb457.ORBIT,
                            StoryVerb457.STIR ->
                                sin(mech * 2f * PI.toFloat()) * 7f
                            StoryVerb457.LIFT, StoryVerb457.CLIMB ->
                                -6f * sin(mech * PI.toFloat())
                            StoryVerb457.PRESS ->
                                4f * abs(sin(mech * 2f * PI.toFloat()))
                            else -> sin(mech * 2f * PI.toFloat()) * 3f
                        }
                        if (spec.mode == StoryMode457.SHUTTLE &&
                            work in 0.42f..0.58f
                        ) {
                            pawX = x + 26f * facing
                            pawY = -26f
                        }
                    }
                    else -> {
                        val p = (t - workEnd) / (1f - workEnd)
                        travelled = contactCx - startCx
                        val hop = when (spec.emotion) {
                            StoryEmotion457.HAPPY,
                            StoryEmotion457.PROUD -> 10f
                            StoryEmotion457.DIZZY -> 6f
                            StoryEmotion457.CONTENT -> 4f
                            StoryEmotion457.SLEEPY,
                            StoryEmotion457.WORRIED,
                            StoryEmotion457.CALM -> 2.5f
                        }
                        x = lerp(contactCx, contactCx - 16f,
                            easeOut(p))
                        y = -spec.liftDp * (1f - smooth(p * 1.6f)) -
                            sin(p * PI.toFloat()) * hop
                        lean = lerp(8f, -3f, smooth(p)) +
                            if (spec.emotion ==
                                StoryEmotion457.DIZZY)
                                sin(p * 3f * PI.toFloat()) * 7f
                            else 0f
                        squash = 0.10f * sin(p * PI.toFloat()) -
                            0.04f * sin(p * 2f * PI.toFloat())
                        gazeX = lerp(1f, 0f, smooth(p * 2f))
                        gazeY = lerp(0.55f, -0.15f, smooth(p * 2f))
                        expression = payoffExpression(spec.emotion)
                        // Wave / hold-up payoff paw, then settle
                        // into breathing (never a frozen frame).
                        pawX = x + lerp(36f, 22f, smooth(p))
                        pawY = lerp(pawRestY, -54f,
                            sin(p * PI.toFloat()).coerceAtLeast(0f))
                    }
                }
            }
        }

        // Continuous life on the same clock: breath, tail and
        // appendage follow-through with lag. Holds move.
        val breath = sin(ms / 460f) * 0.8f
        y += breath * 0.5f
        squash += sin(ms / 460f + 0.6f) * 0.018f
        val tail = sin(ms / 380f) * 11f +
            lean * -0.7f
        val appendage = sin(ms / 380f - 0.9f) * 9f +
            lean * -0.5f
        val stepPhase = travelled / 13f * PI.toFloat() +
            if (effort > 0f) sin(ms / 160f) * 0.35f else 0f

        return StoryPose457(
            xDp = x,
            yDp = y,
            leanDeg = lean,
            squash = squash.coerceIn(-0.14f, 0.20f),
            facing = facing,
            gazeX = gazeX,
            gazeY = gazeY,
            pawXD = pawX,
            pawYD = pawY,
            stepPhase = stepPhase,
            tailDeg = tail,
            appendageDeg = appendage,
            expression = expression,
            effort = effort
        )
    }

    private fun payoffExpression(
        emotion: StoryEmotion457
    ): StoryExpression457 = when (emotion) {
        StoryEmotion457.HAPPY, StoryEmotion457.PROUD ->
            StoryExpression457.HAPPY
        StoryEmotion457.CONTENT -> StoryExpression457.CONTENT
        StoryEmotion457.CALM -> StoryExpression457.CALM
        StoryEmotion457.SLEEPY -> StoryExpression457.SLEEPY
        StoryEmotion457.WORRIED -> StoryExpression457.WORRIED
        StoryEmotion457.DIZZY -> StoryExpression457.DIZZY
    }

    /** Paw-to-mechanism gap at contact, dp. ≤4 by layout. */
    fun contactGapDp(spec: StorySpec457): Float {
        val pose = poseAt(
            spec, (spec.durationMs * spec.contactT).toLong() + 40L)
        val mechX = if (spec.mode == StoryMode457.PULL_AWAY)
            pose.pawXD + 4f else spec.mechX
        return abs(mechX - pose.pawXD)
    }

    /** Prop scale system: one chunky art family, prop
     *  height lands ~52–60dp (0.79–0.91× the 66dp pet).
     *  Wide props scale down a touch, tiny props up —
     *  never the old tiny/huge chaos. */
    fun propScale(prop: StoryProp456): Float = when (prop) {
        StoryProp456.MAP_PIN, StoryProp456.MAP_SPIN_PROP,
        StoryProp456.MAP_FLAG -> 0.98f
        StoryProp456.TRUCK_BOXES -> 0.92f
        StoryProp456.PLANE_TOWERS_ON,
        StoryProp456.PLANE_FLAG_OFF -> 1.0f
        StoryProp456.CURTAIN_NIGHT,
        StoryProp456.CURTAIN_DAY -> 1.0f
        StoryProp456.MAST_LANTERN_ON,
        StoryProp456.MAST_LANTERN_OFF,
        StoryProp456.USB_PORT_ON, StoryProp456.USB_PORT_OFF,
        StoryProp456.BOWL_TAP_20, StoryProp456.BOWL_SIPHON_10,
        StoryProp456.BOWL_TANK_5 -> 1.14f
        else -> 1.08f
    }

    /** Payoff sparkles: rationed 2–3, success only. */
    fun sparkleCount(spec: StorySpec457): Int =
        when (spec.emotion) {
            StoryEmotion457.PROUD -> 3
            StoryEmotion457.HAPPY,
            StoryEmotion457.CONTENT -> 2
            else -> 0
        }
}

/**
 * Single-clock story timing. The vessel morphs first
 * (MORPH_IN_MS, content clip-revealed at final geometry),
 * then the story clock runs — the opening anticipation is
 * seen, not spent inside a 136×41 pill. Deadline includes
 * the morph-in; exit keeps content composed through the
 * collapse (IslandState), so no blank-pill frame exists.
 */
object StoryClock457 {
    const val MORPH_IN_MS = 280L
    const val EXIT_MS = 480L

    fun storyMs(card: CardData): Long =
        Story457.forCard(card)?.durationMs ?: 2600L

    fun deadlineElapsedMs(card: CardData, startElapsedMs: Long): Long =
        startElapsedMs + MORPH_IN_MS + storyMs(card)

    /** Quick capsule visible lifetime incl. morph-in hold. */
    fun quickStoryMs(event: CapsuleEvent): Long =
        MORPH_IN_MS + Story457.forEvent(event).durationMs

    /** Story elapsed for a raw age since posting/start. */
    fun storyElapsedMs(rawAgeMs: Long): Long =
        (rawAgeMs - MORPH_IN_MS).coerceAtLeast(0L)

    /** Test-preview auto-close: morph + story + collapse +
     *  a short collapsed-pill look at the pill action. */
    fun previewAutoCloseMs(card: CardData): Long =
        MORPH_IN_MS + storyMs(card) + 1400L
}

/**
 * Test-preview catalogue: every quick + live story is
 * reachable from the preview buttons by tapping again.
 * Quick rows cycle their events; live keys cycle variants.
 */
object PreviewCatalog457 {
    fun variantCount(key: String): Int = when (key) {
        "media", "screen_recording", "voice_recorder",
        "charging" -> 2
        "navigation", "progress_indication" -> 3
        "clock" -> 5 // timer, stopwatch, pomo x3
        "live_update" -> 5
        else -> 1
    }

    fun variantAt(key: String, tapIndex: Int): Int {
        val n = variantCount(key)
        return ((tapIndex % n) + n) % n
    }

    /** Live preview key -> story ids its taps cycle through. */
    val liveKeyStoryIds: Map<String, List<String>> = mapOf(
        "media" to listOf("media_play", "media_pause"),
        "navigation" to listOf(
            "nav_guide", "nav_reroute", "nav_arrived"),
        "clock" to listOf(
            "timer", "stopwatch", "pomo_focus",
            "pomo_rest", "pomo_long"),
        "screen_recording" to listOf("recording", "rec_pause"),
        "voice_recorder" to listOf("voice_rec", "voice_pause"),
        "progress_indication" to listOf(
            "progress", "progress_done", "progress_fail"),
        "live_update" to listOf(
            "live0", "live1", "live2", "live3", "live4"),
        "charging" to listOf("charging", "charge_full"),
        "countdown" to listOf("countdown"),
        "app_uninstalled" to listOf("uninstall"),
        "sports_score" to listOf("sports"),
        "gravl" to listOf("rest_timer")
    )
}

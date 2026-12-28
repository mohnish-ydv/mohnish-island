package com.mohnish.island

import android.content.Context
import android.content.SharedPreferences
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import kotlin.math.roundToInt

/**
 * Pure torch decisions (v4.2.43). Four user levels, always:
 * 25/50/75/100%. The beam drags continuously, but the level —
 * and the percent shown — is always one real segment, never a
 * fake continuous number.
 */
object TorchLogic {
    const val LEVELS = 4
    const val TURN_ON_TIMEOUT_MS = 900L

    enum class State { OFF, TURNING_ON, ON, TURNING_OFF }

    /** Display fraction hard clamp: beam/thumb NEVER vanish
     *  below 25% and never pass 100% (v4.2.43 verdict: beam
     *  disappeared on downward drag, label still 25%). */
    fun clampFraction(fraction: Float): Float =
        fraction.coerceIn(0.25f, 1f)

    /** Continuous % following the beam exactly, 25..100. */
    fun continuousPercent(fraction: Float): Int =
        (clampFraction(fraction) * 100f).roundToInt()
            .coerceIn(25, 100)

    /** Nearest segment (never reads ahead of the beam). */
    fun levelForFraction(fraction: Float): Int =
        (clampFraction(fraction) * LEVELS).roundToInt()
            .coerceIn(1, LEVELS)

    /** Hardware segment with 2% hysteresis around the
     *  37.5/62.5/87.5 boundaries: no flicker, no haptic
     *  machine-gun when the finger rests on a boundary. */
    fun levelWithHysteresis(fraction: Float, current: Int): Int {
        val f = clampFraction(fraction)
        var level = current.coerceIn(1, LEVELS)
        while (level < LEVELS &&
            f > (level + 0.5f) / LEVELS + 0.02f) level++
        while (level > 1 &&
            f < (level - 0.5f) / LEVELS - 0.02f) level--
        return level
    }

    /** Honesty gate: binary-only UI (arc parked 100%, no %,
     *  no drag) when the HAL advertises no strength levels
     *  AND a phone verdict has proven levels don't step.
     *  Until that verdict the owner-ordered beam stays, so
     *  the verdict can actually be taken. */
    fun binaryOnly(advertisedMax: Int, levelsProvenAbsent: Boolean):
        Boolean = advertisedMax <= 1 && levelsProvenAbsent

    fun fractionForLevel(level: Int): Float =
        level.coerceIn(1, LEVELS).toFloat() / LEVELS

    fun percentForLevel(level: Int): Int =
        level.coerceIn(1, LEVELS) * 100 / LEVELS

    /** Every percent surface clamps through here: no producer,
     *  morph or spring overshoot can ever render above 100
     *  (owner saw 160% on v4.2.43; the pill rendered the raw
     *  card percent unclamped). */
    fun clampPercent(percent: Int): Int = percent.coerceIn(0, 100)

    /** Any incoming percent -> real segment. 160 -> 4 (100%),
     *  0/negative -> 1 (dimmest ON; off is its own state). */
    fun levelForPercent(percent: Int): Int =
        (clampPercent(percent) / 25).coerceIn(1, LEVELS)

    /**
     * Percent from the CONFIRMED segment while on (desired
     * only before turn-on): never a fake continuous number,
     * never ahead of the hardware (v4.2.60).
     */
    fun displayPercent(
        desiredLevel: Int, confirmedLevel: Int, on: Boolean
    ): Int = percentForLevel(
        if (on) confirmedLevel else desiredLevel)

    /** Honest unit word: on max<=1 hardware the percent is a
     *  level segment, not measured brightness. Beam stays. */
    fun percentUnit(advertisedMax: Int): String =
        if (advertisedMax <= 1) "level" else "brightness"

    /** Percent a surface may show for a card: always a real
     *  segment (25/50/75/100), whatever the card carried. */
    fun displayPercentForCard(percent: Int): Int =
        percentForLevel(levelForPercent(percent))

    // ---- beam geometry (dp, pure; UI converts) -----------------
    // One source for finger mapping AND drawing, so the arc
    // under the finger is the arc on screen. All bounds are
    // inside the beam box by construction, for any fraction
    // (spring overshoot included) and any card width.
    const val BEAM_BOX_HEIGHT_DP = 58f
    const val BEAM_X0_DP = 42f          // glyph head: beam connected
    const val BEAM_END_INSET_DP = 20f   // arc bulge + stroke + margin
    const val BEAM_ORIGIN_HALF_DP = 2.6f
    const val BEAM_GLOW_SCALE = 1.35f   // outermost volumetric layer
    const val ARC_EXTRA_HALF_DP = 5.5f  // thumb taller than cone

    data class BeamGeometry(
        val fraction: Float,        // clamped 0.25..1
        val endXDp: Float,          // beam end / arc endpoints x
        val halfHeightDp: Float,    // beam half-height at end
        val arcHalfHeightDp: Float, // thumb half-height (cone+extra)
        val arcCenterXDp: Float,
        val arcRadiusDp: Float,
        val arcStartDeg: Float,     // negative, top endpoint
        val arcSweepDeg: Float
    ) {
        /** Arc bulge rightmost point; must stay in the box. */
        val arcRightDp: Float get() = arcCenterXDp + arcRadiusDp
        /** Outermost glow layer half-height, capped to the box
         *  (its alpha reaches 0 at the cap: no hard clip). */
        val glowHalfDp: Float get() = minOf(
            halfHeightDp * BEAM_GLOW_SCALE, BEAM_BOX_HEIGHT_DP / 2f)
    }

    fun beamEndMaxDp(widthDp: Float): Float =
        maxOf(BEAM_X0_DP + 40f, widthDp - BEAM_END_INSET_DP)

    /** Finger x -> fraction, inverse of [beamGeometry] endX. */
    fun fractionForBeamX(xDp: Float, widthDp: Float): Float {
        val endMax = beamEndMaxDp(widthDp)
        return clampFraction(
            (xDp - BEAM_X0_DP) / (endMax - BEAM_X0_DP))
    }

    fun beamGeometry(fraction: Float, widthDp: Float): BeamGeometry {
        val f = clampFraction(fraction)
        val endMax = beamEndMaxDp(widthDp)
        val endX = BEAM_X0_DP + f * (endMax - BEAM_X0_DP)
        // Cone half-height grows with brightness.
        val halfH = 7.5f + 13.5f * f
        // Arc attached by construction: endpoints at
        // (endX, cy +/- arcHalf) — same x as the beam end
        // face, zero gap; beam face curves to meet it.
        val arcHalf = halfH + ARC_EXTRA_HALF_DP
        val centreInset = arcHalf * 0.55f
        val radius = kotlin.math.sqrt(
            centreInset * centreInset + arcHalf * arcHalf
        )
        val halfSweep = Math.toDegrees(
            kotlin.math.atan2(arcHalf.toDouble(), centreInset.toDouble())
        ).toFloat()
        return BeamGeometry(
            fraction = f,
            endXDp = endX,
            halfHeightDp = halfH,
            arcHalfHeightDp = arcHalf,
            arcCenterXDp = endX - centreInset,
            arcRadiusDp = radius,
            arcStartDeg = -halfSweep,
            arcSweepDeg = halfSweep * 2f
        )
    }

    /**
     * User segment -> hardware strength, scaled across the
     * advertised range. Null when the device advertises no
     * strength control (max <= 1): plain setTorchMode only.
     */
    fun hardwareLevel(level: Int, advertisedMax: Int): Int? {
        if (advertisedMax <= 1) return null
        val seg = level.coerceIn(1, LEVELS)
        return (1 + (seg - 1).toFloat() * (advertisedMax - 1) /
            (LEVELS - 1)).roundToInt().coerceIn(1, advertisedMax)
    }

    /** Hardware strength -> nearest user segment (external sync). */
    fun levelForHardware(hardware: Int, advertisedMax: Int): Int {
        if (advertisedMax <= 1) return LEVELS
        val hw = hardware.coerceIn(1, advertisedMax)
        return (1 + (hw - 1).toFloat() * (LEVELS - 1) /
            (advertisedMax - 1)).roundToInt().coerceIn(1, LEVELS)
    }

    /** Toggle flips the pending command, not stale hardware. */
    fun toggleTarget(state: State): Boolean =
        state == State.OFF || state == State.TURNING_OFF

    /**
     * Mode callback -> next state. ON is reached only from a
     * mode-on callback (ours confirmed, or external adopted).
     * A mode-off during TURNING_ON is ignored as stale (the
     * registration seed races the command); the 900ms timeout
     * is the honest failure path. Mode-off confirms TURNING_OFF
     * and adopts external off from ON.
     */
    fun onModeChanged(state: State, enabled: Boolean): State = when {
        enabled -> State.ON
        state == State.TURNING_ON -> State.TURNING_ON
        else -> State.OFF
    }

    /** While the toolbox is open the tile is the state display:
     *  never stack a fresh flashlight card under it. */
    fun suppressCardWhileToolbox(
        sheetIsToolbox: Boolean,
        cardExists: Boolean,
        displayOn: Boolean
    ): Boolean = sheetIsToolbox && displayOn && !cardExists
}

/**
 * Torch controller (v4.2.43) — full replacement of the old
 * route-ladder stack. App identity only, zero Shizuku (owner
 * one-time rule 2026-12-21): setTorchMode, plus
 * turnOnTorchWithStrengthLevel where the HAL advertises
 * max > 1, scaled to the 4 user levels.
 *
 * Honest state: the pill/card show ON only after a TorchCallback
 * mode-on confirmation. TURNING_ON that is not confirmed within
 * 900ms force-offs every flash id and toasts — never a lying
 * pill, never a silently lit LED.
 *
 * HONEST DEGRADE (K12x advertises max=1): the owner ordered the
 * beam UI regardless, so on max<=1 devices the beam and percent
 * reflect the DESIRED level while the LED is plain on. Physical
 * brightness steps on such a device are UNPROVEN pending the
 * owner's phone verdict — do not claim them anywhere. Diag
 * lines carry degrade=max1 so the verdict can be checked.
 */
object TorchController {
    @Volatile var state: TorchLogic.State = TorchLogic.State.OFF
        private set
    @Volatile var desiredLevel = TorchLogic.LEVELS; private set
    @Volatile var confirmedLevel = TorchLogic.LEVELS; private set
    @Volatile var advertisedMax = 1; private set

    /** Confirmed on only — never optimistic. */
    val isOn: Boolean get() = state == TorchLogic.State.ON

    /** On or on its way (toolbox suppression / resurface). */
    val displayOn: Boolean
        get() = state == TorchLogic.State.ON ||
            state == TorchLogic.State.TURNING_ON

    /** Real strength control exists (advertised max > 1). */
    val strengthSupported: Boolean get() = advertisedMax > 1

    /** Beam is always interactive (owner order, see degrade). */
    val sliderInteractive: Boolean get() = true
    val effectiveMaxLevel: Int get() = TorchLogic.LEVELS
    val currentLevel: Int get() = confirmedLevel

    private val handler = Handler(Looper.getMainLooper())
    private var appContext: Context? = null
    private var cameraId: String? = null
    private val backFlashIds = mutableSetOf<String>()
    private val onIds = mutableSetOf<String>()
    private var discoveryDone = false
    private var callbackRegistered = false
    private var prefListenerRegistered = false
    private var ownedByUs = false
    private var dragging = false
    private var generation = 0L
    private var timeout: Runnable? = null
    private var toolboxResurface: Runnable? = null
    private var levelLoaded = false

    fun displayPercent(): Int = TorchLogic.displayPercent(
        desiredLevel, confirmedLevel, isOn)

    fun displayFraction(): Float =
        TorchLogic.fractionForLevel(desiredLevel)

    fun subtitle(): String =
        if (isOn) "${displayPercent()}% " +
            TorchLogic.percentUnit(advertisedMax) else "Off"

    // ---- lifecycle -------------------------------------------------

    fun start(
        context: Context, from: String = "unknown",
        publishAfter: Boolean = true, logStart: Boolean = true
    ) {
        val app = context.applicationContext
        appContext = app
        Prefs.init(app)
        DiagLog.init(app)
        if (!levelLoaded) {
            levelLoaded = true
            // Legacy stored level may be 1..5 (old panel count);
            // clamp into the 4 segments. Route cache is dead:
            // never read again.
            val stored = try { Prefs.flashlightLevel } catch (e: Exception) { 0 }
            desiredLevel = if (stored > 0) {
                stored.coerceIn(1, TorchLogic.LEVELS)
            } else TorchLogic.LEVELS
            confirmedLevel = desiredLevel
        }
        discover(app)
        registerPrefListener()
        if (!callbackRegistered) {
            val cm = app.getSystemService(CameraManager::class.java)
            if (cm == null) {
                DiagLog.log(
                    DiagLog.TORCH,
                    "torch register FAILED no CameraManager from=$from"
                )
            } else try {
                cm.registerTorchCallback(torchCallback, handler)
                callbackRegistered = true
                DiagLog.log(
                    DiagLog.TORCH,
                    "torch callback registered from=$from " +
                        "ids=${DiagLog.idsHash(backFlashIds)} " +
                        "chosen=${DiagLog.idHash(cameraId)} " +
                        "advertisedMax=$advertisedMax" +
                        if (advertisedMax <= 1) " degrade=max1" else ""
                )
            } catch (e: Exception) {
                DiagLog.log(
                    DiagLog.TORCH,
                    "torch register FAILED ${e.javaClass.simpleName} from=$from"
                )
            }
        }
        if (publishAfter) publish()
    }

    /** Integration/master switched off: extinguish if we lit it.
     *  An externally lit torch is not ours to kill. */
    private fun registerPrefListener() {
        if (prefListenerRegistered) return
        prefListenerRegistered = true
        val listener = SharedPreferences.OnSharedPreferenceChangeListener {
                _, key ->
            if (key == "flashlight_enabled" || key == "master_enabled") {
                handler.post {
                    if (!Prefs.masterEnabled ||
                        !Prefs.integrationEnabled("flashlight")
                    ) extinguish("integration-off")
                    publish()
                }
            }
        }
        try { Prefs.raw.registerOnSharedPreferenceChangeListener(listener) }
        catch (e: Exception) { /* publish() still guards */ }
    }

    private fun discover(app: Context) {
        if (discoveryDone) return
        val cm = app.getSystemService(CameraManager::class.java) ?: return
        discoveryDone = true
        var bestId: String? = null
        var bestMax = 1
        var bestBack = false
        try {
            for (id in cm.cameraIdList) {
                try {
                    val chars = cm.getCameraCharacteristics(id)
                    if (chars.get(
                            CameraCharacteristics.FLASH_INFO_AVAILABLE
                        ) != true
                    ) continue
                    val back = chars.get(
                        CameraCharacteristics.LENS_FACING
                    ) == CameraCharacteristics.LENS_FACING_BACK
                    var max = 1
                    if (Build.VERSION.SDK_INT >= 33) {
                        max = maxOf(max, try {
                            chars.get(
                                CameraCharacteristics
                                    .FLASH_INFO_STRENGTH_MAXIMUM_LEVEL
                            ) ?: 1
                        } catch (e: Exception) { 1 })
                    }
                    if (Build.VERSION.SDK_INT >= 35) {
                        max = maxOf(max, try {
                            chars.get(
                                CameraCharacteristics
                                    .FLASH_TORCH_STRENGTH_MAX_LEVEL
                            ) ?: 1
                        } catch (e: Exception) { 1 })
                    }
                    if (back) backFlashIds.add(id)
                    val better = when {
                        bestId == null -> true
                        back && !bestBack -> true
                        back == bestBack && max > bestMax -> true
                        else -> false
                    }
                    if (better) {
                        bestId = id; bestMax = max; bestBack = back
                    }
                } catch (e: Exception) { /* skip this camera */ }
            }
        } catch (e: Exception) {
            DiagLog.log(
                DiagLog.TORCH,
                "discovery FAILED ${e.javaClass.simpleName}"
            )
        }
        cameraId = bestId
        advertisedMax = bestMax.coerceAtLeast(1)
        if (backFlashIds.isEmpty() && bestId != null) {
            backFlashIds.add(bestId)
        }
        DiagLog.log(
            DiagLog.TORCH,
            "discovery chosen=${DiagLog.idHash(cameraId)} " +
                "advertisedMax=$advertisedMax " +
                "ids=${DiagLog.idsHash(backFlashIds)}" +
                if (advertisedMax <= 1) {
                    " degrade=max1 levels-unproven-pending-phone-verdict"
                } else ""
        )
    }

    // ---- hardware callbacks ----------------------------------------

    private val torchCallback = object : CameraManager.TorchCallback() {
        override fun onTorchModeChanged(id: String, enabled: Boolean) =
            safeCallback("torchModeChanged") {
                if (backFlashIds.isNotEmpty() && id !in backFlashIds) return@safeCallback
                if (enabled) onIds.add(id) else onIds.remove(id)
                val anyOn = onIds.isNotEmpty()
                val prev = state
                val next = TorchLogic.onModeChanged(prev, anyOn)
                DiagLog.log(
                    DiagLog.TORCH,
                    "mode id=${DiagLog.idHash(id)} enabled=$enabled " +
                        "state $prev->$next owned=$ownedByUs"
                )
                if (next == TorchLogic.State.ON &&
                    prev != TorchLogic.State.ON
                ) {
                    cancelTimeout()
                    if (prev == TorchLogic.State.TURNING_ON) {
                        ownedByUs = true
                        confirmedLevel = desiredLevel
                    } else {
                        // External adopt (QS tile / panel): sync
                        // segment from hardware where real.
                        ownedByUs = false
                        syncLevelFromHardware(id)
                    }
                    appContext?.let { LiveHide.init(it) }
                    SuppressionStore.bumpEpoch("flashlight")
                }
                if (next == TorchLogic.State.OFF &&
                    prev != TorchLogic.State.OFF
                ) {
                    cancelTimeout()
                    ownedByUs = false
                    dragging = false
                    LiveHide.clear("flashlight", "torchOff")
                }
                state = next
                publish()
            }

        override fun onTorchModeUnavailable(id: String) =
            safeCallback("torchUnavailable") {
                // Camera/scanner took the LED: adopt off, never
                // fight it. This is the scanner extinguish sync.
                onIds.remove(id)
                DiagLog.log(
                    DiagLog.TORCH,
                    "unavailable id=${DiagLog.idHash(id)} state=$state"
                )
                if (onIds.isEmpty() &&
                    state != TorchLogic.State.OFF
                ) {
                    cancelTimeout()
                    state = TorchLogic.State.OFF
                    ownedByUs = false
                    dragging = false
                    LiveHide.clear("flashlight", "torchUnavailable")
                    publish()
                }
            }

        override fun onTorchStrengthLevelChanged(id: String, level: Int) =
            safeCallback("torchStrength") {
                if (backFlashIds.isNotEmpty() && id !in backFlashIds) return@safeCallback
                if (advertisedMax <= 1) return@safeCallback
                val seg = TorchLogic.levelForHardware(level, advertisedMax)
                confirmedLevel = seg
                if (!dragging && seg != desiredLevel) {
                    // External panel change: adopt as desired.
                    desiredLevel = seg
                    storeLevel(seg)
                }
                DiagLog.log(
                    DiagLog.TORCH,
                    "strength id=${DiagLog.idHash(id)} hw=$level " +
                        "segment=$seg desired=$desiredLevel"
                )
                publish()
            }
    }

    private fun syncLevelFromHardware(id: String) {
        if (advertisedMax <= 1 || Build.VERSION.SDK_INT < 33) {
            confirmedLevel = desiredLevel
            return
        }
        val hw = try {
            appContext?.getSystemService(CameraManager::class.java)
                ?.getTorchStrengthLevel(id)
        } catch (e: Exception) { null }
        if (hw != null) {
            confirmedLevel =
                TorchLogic.levelForHardware(hw, advertisedMax)
            desiredLevel = confirmedLevel
            storeLevel(desiredLevel)
        }
    }

    // ---- commands ----------------------------------------------------

    fun toggle(context: Context) =
        setTorch(context, TorchLogic.toggleTarget(state))

    fun setTorch(context: Context, on: Boolean) {
        start(context, from = "setTorch", publishAfter = false,
            logStart = false)
        val app = context.applicationContext
        if (on) {
            if (state == TorchLogic.State.ON ||
                state == TorchLogic.State.TURNING_ON
            ) return
            val id = cameraId
            if (id == null) {
                toast(app, "Torch not available on this phone")
                DiagLog.log(DiagLog.TORCH, "setTorch on FAILED no camera")
                return
            }
            LiveHide.clear("flashlight", "setTorch")
            generation++
            val gen = generation
            state = TorchLogic.State.TURNING_ON
            val hw = TorchLogic.hardwareLevel(desiredLevel, advertisedMax)
            try {
                val cm = app.getSystemService(CameraManager::class.java)
                    ?: throw IllegalStateException("no CameraManager")
                if (hw != null && Build.VERSION.SDK_INT >= 33) {
                    cm.turnOnTorchWithStrengthLevel(id, hw)
                } else {
                    // max<=1 degrade: plain on, beam/% = desired.
                    cm.setTorchMode(id, true)
                }
                DiagLog.log(
                    DiagLog.TORCH,
                    "setTorch on level=$desiredLevel hw=${hw ?: -1} " +
                        "advertisedMax=$advertisedMax" +
                        if (hw == null) " degrade=max1" else ""
                )
            } catch (e: Exception) {
                state = TorchLogic.State.OFF
                DiagLog.log(
                    DiagLog.TORCH,
                    "setTorch on FAILED ${e.javaClass.simpleName}"
                )
                toast(app, "Couldn't turn on torch")
                publish()
                return
            }
            armTimeout(gen) {
                // No mode-on confirmation: force every id off so
                // no LED is left lit behind an honest OFF.
                DiagLog.log(
                    DiagLog.TORCH,
                    "turn-on timeout ${TorchLogic.TURN_ON_TIMEOUT_MS}ms " +
                        "-> forceOff all ids"
                )
                forceOffAll(app)
                state = TorchLogic.State.OFF
                ownedByUs = false
                toast(app, "Couldn't turn on torch")
                publish()
            }
            publish()
        } else {
            if (state == TorchLogic.State.OFF) return
            generation++
            val gen = generation
            state = TorchLogic.State.TURNING_OFF
            ownedByUs = false
            dragging = false
            forceOffAll(app)
            DiagLog.log(DiagLog.TORCH, "setTorch off forceOff all ids")
            // Settle even if the off callback never lands (LED
            // already commanded off on every id).
            armTimeout(gen) {
                if (state == TorchLogic.State.TURNING_OFF) {
                    state = TorchLogic.State.OFF
                    LiveHide.clear("flashlight", "torchOffSettle")
                    publish()
                }
            }
            publish()
        }
    }

    /** Extinguish only a torch we lit (scanner open, integration
     *  off). External torch stays external. */
    fun extinguish(reason: String) {
        val app = appContext ?: return
        if (!ownedByUs && state != TorchLogic.State.TURNING_ON) return
        DiagLog.log(DiagLog.TORCH, "extinguish reason=$reason")
        setTorch(app, false)
    }

    private fun forceOffAll(app: Context) {
        val cm = app.getSystemService(CameraManager::class.java) ?: return
        val ids = (backFlashIds + onIds + listOfNotNull(cameraId)).toSet()
        for (id in ids) {
            try { cm.setTorchMode(id, false) } catch (e: Exception) {
                DiagLog.log(
                    DiagLog.TORCH,
                    "forceOff id=${DiagLog.idHash(id)} FAILED " +
                        e.javaClass.simpleName
                )
            }
        }
        onIds.clear()
    }

    private fun armTimeout(gen: Long, block: () -> Unit) {
        cancelTimeout()
        val r = Runnable {
            timeout = null
            if (gen == generation) block()
        }
        timeout = r
        handler.postDelayed(r, TorchLogic.TURN_ON_TIMEOUT_MS)
    }

    private fun cancelTimeout() {
        timeout?.let { handler.removeCallbacks(it) }
        timeout = null
    }

    // ---- level -------------------------------------------------------

    private fun storeLevel(level: Int) {
        try {
            Prefs.flashlightLevel = level
            Prefs.flashlightBrightness =
                TorchLogic.fractionForLevel(level)
            Prefs.flashlightLevelExplicit = true
        } catch (e: Exception) { /* Prefs not init yet */ }
    }

    /** Apply a user segment. While ON with real strength this
     *  drives hardware immediately; on max<=1 it updates the
     *  desired level only (degrade, see class doc). */
    fun setLevel(context: Context, level: Int) {
        val seg = level.coerceIn(1, TorchLogic.LEVELS)
        if (seg == desiredLevel && state != TorchLogic.State.ON) return
        val prevDesired = desiredLevel
        desiredLevel = seg
        storeLevel(seg)
        if (state == TorchLogic.State.ON) {
            val hw = TorchLogic.hardwareLevel(seg, advertisedMax)
            val id = cameraId
            if (hw != null && id != null &&
                Build.VERSION.SDK_INT >= 33
            ) {
                try {
                    context.applicationContext
                        .getSystemService(CameraManager::class.java)
                        ?.turnOnTorchWithStrengthLevel(id, hw)
                    DiagLog.log(
                        DiagLog.TORCH,
                        "level segment=$seg hw=$hw applied"
                    )
                } catch (e: Exception) {
                    // Honest revert: beam/% return to confirmed.
                    desiredLevel = confirmedLevel
                    storeLevel(desiredLevel)
                    DiagLog.log(
                        DiagLog.TORCH,
                        "level segment=$seg FAILED " +
                            "${e.javaClass.simpleName} revert=$confirmedLevel"
                    )
                }
            } else if (seg != prevDesired) {
                DiagLog.log(
                    DiagLog.TORCH,
                    "level segment=$seg degrade=max1 desired-only"
                )
            }
        }
        publish()
    }

    fun setBrightness(context: Context, fraction: Float) =
        setLevel(context, TorchLogic.levelForFraction(fraction))

    fun onSliderDragStart() { dragging = true }

    fun onSliderDragEnd(context: Context, fraction: Float) {
        dragging = false
        setBrightness(context, fraction)
    }

    fun onSliderDragAbort(@Suppress("UNUSED_PARAMETER") dyDp: Float) {
        dragging = false
        publish()
    }

    // ---- publish -----------------------------------------------------

    private fun torchSession(): String = LiveHideLogic.sessionHash(
        "flashlight:${LiveHide.bootCount()}:" +
            SuppressionStore.epoch("flashlight")
    )

    private fun cardExtra(): Map<String, String> = mapOf(
        "strengthSupported" to strengthSupported.toString(),
        "sliderInteractive" to "true",
        "level" to desiredLevel.toString(),
        "confirmedLevel" to confirmedLevel.toString(),
        "maxLevel" to TorchLogic.LEVELS.toString(),
        "advertisedMax" to advertisedMax.toString(),
        "binaryOnly" to TorchLogic.binaryOnly(
            advertisedMax,
            try { Prefs.torchLevelsProvenAbsent }
            catch (e: Exception) { false }
        ).toString(),
        "state" to state.name,
        "liveSession" to torchSession(),
        "liveState" to "on"
    )

    fun publish() {
        if (IslandState.hasPreview(CardType.FLASHLIGHT)) return
        if (!Prefs.masterEnabled ||
            !Prefs.integrationEnabled("flashlight")
        ) {
            IslandState.removeType(CardType.FLASHLIGHT)
            return
        }
        val sheetIsToolbox =
            IslandState.state.value.sheet == CardType.TOOLBOX
        if (TorchLogic.suppressCardWhileToolbox(
                sheetIsToolbox,
                IslandState.cardOf(CardType.FLASHLIGHT) != null,
                displayOn
            )
        ) {
            scheduleToolboxResurface(); return
        }
        if (isOn) {
            if (!LiveHide.epochGate("flashlight", torchSession())) return
            IslandState.upsertCard(
                CardData(
                    type = CardType.FLASHLIGHT,
                    title = "Flashlight",
                    subtitle = subtitle(),
                    percent = displayPercent(),
                    progress = TorchLogic.clampFraction(displayFraction()),
                    isOn = true,
                    extra = cardExtra()
                )
            )
        } else {
            // Expanded card stays visible in its off state (tap
            // glyph to relight); collapsed pill never lies.
            val existing = IslandState.cardOf(CardType.FLASHLIGHT)
            if (existing != null && IslandState.state.value.expanded) {
                IslandState.upsertCard(
                    existing.copy(
                        subtitle = "Off", isOn = false,
                        percent = displayPercent(),
                        progress = TorchLogic.clampFraction(displayFraction()),
                        extra = cardExtra()
                    )
                )
            } else {
                IslandState.removeType(CardType.FLASHLIGHT)
            }
        }
    }

    private fun scheduleToolboxResurface() {
        if (toolboxResurface != null) return
        val r = Runnable {
            toolboxResurface = null
            when {
                !displayOn -> Unit
                IslandState.state.value.sheet == CardType.TOOLBOX ||
                    state == TorchLogic.State.TURNING_ON ->
                    scheduleToolboxResurface()
                else -> publish()
            }
        }
        toolboxResurface = r
        handler.postDelayed(r, 350L)
    }

    fun showCard() {
        LiveHide.clear("flashlight", "showCard")
        IslandState.upsertCard(
            CardData(
                type = CardType.FLASHLIGHT,
                title = "Flashlight",
                subtitle = subtitle(),
                percent = displayPercent(),
                progress = TorchLogic.clampFraction(displayFraction()),
                isOn = isOn,
                extra = cardExtra()
            )
        )
        IslandState.bringToTop(CardType.FLASHLIGHT)
        IslandState.setExpanded(true)
    }

    // Torch failures are important: readable popup with X,
    // never a disappearing toast.
    private fun toast(app: Context, text: String) {
        handler.post {
            try {
                ImportantPopupHub.show(
                    app, "torch_failed", text,
                    "Try again. If it keeps failing, open the torch from your phone.")
            } catch (e: Exception) { /* no window */ }
        }
    }
}

/**
 * Compatibility facade for callers outside the torch workstream
 * (services, Actions, Previews, SettingsUi). All behaviour lives
 * in [TorchController]; preview cards never reach it (the card
 * UI keeps preview state local).
 */
object FlashlightSource {
    val isOn: Boolean get() = TorchController.isOn
    val displayOn: Boolean get() = TorchController.displayOn
    val strengthSupported: Boolean get() = TorchController.strengthSupported
    val sliderInteractive: Boolean get() = TorchController.sliderInteractive
    val effectiveMaxLevel: Int get() = TorchController.effectiveMaxLevel
    val currentLevel: Int get() = TorchController.currentLevel

    fun start(
        context: Context, from: String = "unknown",
        publishAfter: Boolean = true, logStart: Boolean = true
    ) = TorchController.start(context, from, publishAfter, logStart)

    fun toggle(context: Context) = TorchController.toggle(context)
    fun setTorch(context: Context, on: Boolean) =
        TorchController.setTorch(context, on)
    fun setBrightness(context: Context, fraction: Float) =
        TorchController.setBrightness(context, fraction)
    fun onSliderDragStart() = TorchController.onSliderDragStart()
    fun onSliderDragEnd(context: Context, fraction: Float) =
        TorchController.onSliderDragEnd(context, fraction)
    fun onSliderDragAbort(dyDp: Float) =
        TorchController.onSliderDragAbort(dyDp)
    fun displayPercent(): Int = TorchController.displayPercent()
    fun displayFraction(): Float = TorchController.displayFraction()
    fun subtitle(): String = TorchController.subtitle()
    fun publish() = TorchController.publish()
    fun showCard() = TorchController.showCard()
    fun extinguish(reason: String) = TorchController.extinguish(reason)
}

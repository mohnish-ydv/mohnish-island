package com.mohnish.island

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sign
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Pure, Android-free decision logic for the island shell. Everything here is
 * JVM-unit-testable (see app/src/test). The audits traced the v4.0.1 failures
 * to logic buried inside Android/Compose callbacks; v4.1 keeps the decisions
 * here and the Android code as a thin adapter.
 */

// ---------------------------------------------------------------------------
// Window type / flags (INTERACTION-AUDIT P0, reference measurement A3/C1)
// ---------------------------------------------------------------------------

object WindowSpec {
    const val TYPE_ACCESSIBILITY_OVERLAY = 2032
    const val TYPE_APPLICATION_OVERLAY = 2038

    // WindowManager.LayoutParams flag values (mirrored for pure tests).
    const val FLAG_DIM_BEHIND = 0x00000002
    const val FLAG_BLUR_BEHIND = 0x00000004
    const val FLAG_NOT_FOCUSABLE = 0x00000008
    const val FLAG_NOT_TOUCHABLE = 0x00000010
    const val FLAG_NOT_TOUCH_MODAL = 0x00000020
    const val FLAG_LAYOUT_IN_SCREEN = 0x00000100
    const val FLAG_WATCH_OUTSIDE_TOUCH = 0x00040000

    /** Visual window, collapsed: fullscreen, never touches (reference measurement 280). */
    const val VISUAL_COLLAPSED_FLAGS =
        FLAG_LAYOUT_IN_SCREEN or FLAG_NOT_TOUCHABLE or FLAG_NOT_FOCUSABLE // 280

    /** Pill touch-rect window (spec 262440). */
    const val TOUCH_FLAGS =
        FLAG_WATCH_OUTSIDE_TOUCH or FLAG_LAYOUT_IN_SCREEN or
            FLAG_NOT_TOUCH_MODAL or FLAG_NOT_FOCUSABLE // 262440

    /** Visual window, expanded: dim+blur; focusable only for inline reply. */
    fun visualExpandedFlags(progress: Float, sdk: Int, replying: Boolean): Int {
        var flags = FLAG_LAYOUT_IN_SCREEN
        if (!replying) flags = flags or FLAG_NOT_FOCUSABLE
        if (progress > 0.001f && sdk >= 31) {
            flags = flags or FLAG_BLUR_BEHIND or FLAG_DIM_BEHIND
        }
        return flags
    }

    /**
     * 2032-first: an application-overlay pill sitting in the status-bar band
     * loses every touch to SystemUI (v4.0.1 tap/swipe-dead root cause).
     * 2038 is only a visibility fallback when accessibility is unbound.
     */
    fun preferredType(accessibilityBound: Boolean, canDrawOverlays: Boolean): Int? = when {
        accessibilityBound -> TYPE_ACCESSIBILITY_OVERLAY
        canDrawOverlays -> TYPE_APPLICATION_OVERLAY
        else -> null
    }

    /** LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS (3) on API 30+, SHORT_EDGES (1) below. */
    fun cutoutMode(sdk: Int): Int = if (sdk >= 30) 3 else 1
}

// ---------------------------------------------------------------------------
// Accessibility granted-vs-bound (v4.1.1: user had Accessibility Granted
// yet the shell sat on the application-overlay fallback with tap/swipe
// dead, and the diagnostic wrongly told him to enable what was granted)
// ---------------------------------------------------------------------------

object AccessibilityParse {
    /**
     * Parse Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES properly.
     * Entries are colon-separated flattened ComponentNames; the class part
     * may be relative (".FooService") or fully qualified, and OEM builds
     * vary. Substring matching (v4.1.0) can false-positive on another
     * package whose name merely contains ours.
     */
    fun isEnabled(flat: String?, packageName: String, className: String): Boolean {
        if (flat.isNullOrBlank()) return false
        return flat.split(':').any { entry ->
            val trimmed = entry.trim()
            val slash = trimmed.indexOf('/')
            if (slash <= 0) return@any false
            val pkg = trimmed.substring(0, slash)
            var cls = trimmed.substring(slash + 1)
            if (cls.startsWith(".")) cls = pkg + cls
            pkg == packageName && cls == className
        }
    }
}

enum class OverlayStatus {
    /** 2032 window live: pill tap/swipe works. */
    ACCESSIBILITY_OVERLAY,
    /** Granted in Settings but service instance not connected (ColorOS
     *  killed/never rebound it): fallback window, tap/swipe dead. */
    GRANTED_NOT_BOUND,
    /** Service connected but the 2032 addView failed; fallback in use. */
    BOUND_UPGRADE_FAILED,
    /** Accessibility not granted; fallback window in use. */
    NOT_GRANTED,
    /** No window attached at all. */
    NOT_ATTACHED
}

object OverlayStatusLogic {
    fun status(
        windowTypeUsed: Int?,
        accessibilityGranted: Boolean,
        accessibilityBound: Boolean,
        upgradeError: String?
    ): OverlayStatus = when {
        windowTypeUsed == WindowSpec.TYPE_ACCESSIBILITY_OVERLAY ->
            OverlayStatus.ACCESSIBILITY_OVERLAY
        windowTypeUsed == null -> OverlayStatus.NOT_ATTACHED
        accessibilityBound -> OverlayStatus.BOUND_UPGRADE_FAILED
        accessibilityGranted -> OverlayStatus.GRANTED_NOT_BOUND
        else -> OverlayStatus.NOT_GRANTED
    }

    /** Owner-facing diagnostic. Never tells him to enable what is granted. */
    fun diagnostic(
        windowTypeUsed: Int?,
        accessibilityGranted: Boolean,
        accessibilityBound: Boolean,
        upgradeError: String?,
        lastAttachError: String?
    ): String = when (
        status(windowTypeUsed, accessibilityGranted, accessibilityBound, upgradeError)
    ) {
        OverlayStatus.ACCESSIBILITY_OVERLAY ->
            "Island window attached (accessibility overlay) — pill tap/swipe active"
        OverlayStatus.GRANTED_NOT_BOUND ->
            "Island window attached (application overlay) — Accessibility is " +
                "granted but the service is not connected, so pill tap/swipe " +
                "is off. Tap here, then turn Accessibility off and on again."
        OverlayStatus.BOUND_UPGRADE_FAILED ->
            "Island window attached (application overlay) — Accessibility " +
                "service is connected but its window failed" +
                (upgradeError?.let { " ($it)" } ?: "") +
                "; retrying automatically. Pill tap/swipe may be off until it succeeds."
        OverlayStatus.NOT_GRANTED ->
            "Island window attached (application overlay) — enable " +
                "Accessibility for pill tap/swipe"
        OverlayStatus.NOT_ATTACHED ->
            if (lastAttachError != null) "Island window FAILED: $lastAttachError"
            else "Island window not attached yet"
    }
}

// ---------------------------------------------------------------------------
// Pill gesture machine (INTERACTION-AUDIT P1-7, spec tap/long-press/swipe)
// ---------------------------------------------------------------------------

sealed interface GestureEffect {
    data object None : GestureEffect
    data class DragOffset(val offsetPx: Float) : GestureEffect
    data object Tap : GestureEffect
    data object LongPress : GestureEffect
    /** direction +1 = next card (swipe left), -1 = previous (swipe right). */
    data class Swap(val direction: Int) : GestureEffect
    /** Spring the pill back; [tapAfter] = sub-threshold swipe counts as tap. */
    data class SpringBack(val tapAfter: Boolean) : GestureEffect
}

/**
 * Unified tap / long-press / swipe-swap reducer. One detector, no restarts:
 * the touch window feeds raw MotionEvents; card-count/capsule are read at
 * release time, so a card arriving mid-gesture cannot cancel the gesture.
 */
class PillGestureReducer(
    private val pillWidthPx: () -> Float,
    private val touchSlopPx: Float,
    private val tapMovePx: Float,
    private val longPressMs: Long = 400L
) {
    private var downX = 0f
    private var downY = 0f
    private var downTime = 0L
    private var isDown = false
    private var dragging = false
    private var longPressed = false
    private var rawDx = 0f

    val isDragging: Boolean get() = dragging

    fun onDown(x: Float, y: Float, timeMs: Long): GestureEffect {
        downX = x; downY = y; downTime = timeMs
        isDown = true; dragging = false; longPressed = false; rawDx = 0f
        return GestureEffect.None
    }

    fun onMove(x: Float, y: Float): GestureEffect {
        if (!isDown || longPressed) return GestureEffect.None
        val dx = x - downX
        val dy = y - downY
        if (!dragging && abs(dx) > touchSlopPx && abs(dx) > abs(dy)) {
            dragging = true
        }
        if (!dragging) return GestureEffect.None
        rawDx = dx
        return GestureEffect.DragOffset(resistedOffset(dx, pillWidthPx()))
    }

    /** Called by the view's long-press timer; fires only for a still press. */
    fun onLongPressTimeout(x: Float, y: Float): GestureEffect {
        if (!isDown || dragging || longPressed) return GestureEffect.None
        val dist = sqrt((x - downX) * (x - downX) + (y - downY) * (y - downY))
        if (dist > tapMovePx) return GestureEffect.None
        longPressed = true
        return GestureEffect.LongPress
    }

    fun onUp(x: Float, y: Float, timeMs: Long, cardCount: Int, capsuleShowing: Boolean): GestureEffect {
        if (!isDown) return GestureEffect.None
        isDown = false
        if (longPressed) return GestureEffect.None
        if (dragging) {
            dragging = false
            val threshold = max(pillWidthPx() * 0.22f, 28f)
            return when {
                abs(rawDx) >= threshold && cardCount > 1 && !capsuleShowing ->
                    GestureEffect.Swap(if (rawDx < 0) 1 else -1)
                abs(rawDx) >= threshold -> GestureEffect.SpringBack(tapAfter = false)
                else -> GestureEffect.SpringBack(tapAfter = true) // spec: = tap
            }
        }
        val dist = sqrt((x - downX) * (x - downX) + (y - downY) * (y - downY))
        return if (timeMs - downTime < longPressMs && dist <= tapMovePx) {
            GestureEffect.Tap
        } else {
            GestureEffect.None
        }
    }

    fun onCancel(): GestureEffect {
        val wasDragging = dragging
        isDown = false; dragging = false
        return if (wasDragging) GestureEffect.SpringBack(tapAfter = false)
        else GestureEffect.None
    }

    companion object {
        /** Spec resistance: 0.26*W asymptote, 0.75*W knee. */
        fun resistedOffset(rawDx: Float, pillWidthPx: Float): Float {
            if (pillWidthPx <= 0f) return 0f
            return 0.26f * pillWidthPx *
                (1f - 1f / (abs(rawDx) / (0.75f * pillWidthPx) + 1f)) * sign(rawDx)
        }
    }
}

// ---------------------------------------------------------------------------
// Battery / charging gate (INTERACTION-AUDIT Bug 3)
// ---------------------------------------------------------------------------

data class BatteryDecision(
    val isCharging: Boolean,
    val chargeCount: Int,
    val showCard: Boolean
)

object BatteryGate {
    /**
     * The POWER_CONNECTED broadcast IS the plug signal: forcePlug forces
     * charging=true even if the sticky BATTERY_CHANGED still says plugged=0
     * (the "pill appeared late" race). Symmetric for disconnect. First
     * observation already-charging seeds the gate open (deliberate deviation
     * from the reference chargeCount=-1 quirk — user expects the pill).
     */
    fun decide(
        wasCharging: Boolean?,
        chargeCount: Int,
        plugged: Boolean,
        statusChargingOrFull: Boolean,
        forcePlug: Boolean,
        forceUnplug: Boolean,
        integrationEnabled: Boolean
    ): BatteryDecision {
        val isCharging = when {
            forcePlug -> true
            forceUnplug -> false
            else -> plugged || statusChargingOrFull
        }
        var count = chargeCount
        if (isCharging) {
            count = when {
                count < 0 -> 0 // forcePlug or first-observation seed
                wasCharging == false -> count + 1
                else -> count
            }
        }
        return BatteryDecision(
            isCharging = isCharging,
            chargeCount = count,
            showCard = integrationEnabled && isCharging && count >= 0
        )
    }
}

// ---------------------------------------------------------------------------
// Preview expiry tokens (ANIMATION-RELIABILITY-AUDIT §1)
// ---------------------------------------------------------------------------

/** Generation tokens so re-tapping a preview cannot be killed by an old timer. */
class PreviewTokens {
    private val generations = mutableMapOf<String, Int>()

    fun next(id: String): Int {
        val gen = (generations[id] ?: 0) + 1
        generations[id] = gen
        return gen
    }

    fun isCurrent(id: String, token: Int): Boolean = generations[id] == token

    fun invalidate(id: String) {
        generations[id] = (generations[id] ?: 0) + 1
    }
}

// ---------------------------------------------------------------------------
// Geometry (PERSISTENCE-AUDIT §3, STYLE-AUDIT P0-2, user bug 11)
// ---------------------------------------------------------------------------

object IslandGeometry {
    // Owner rule v4.2.2: EVERY collapsed pill one fixed size, all
    // types and capsules, idle included. Calibration delta applies
    // uniformly, so it cannot break uniformity.
    const val PILL_WIDTH_DP = 136f
    const val PILL_HEIGHT_DP = 41f
    const val CARD_RADIUS_DP = 38f       // measured reference frame ≈37-42dp
    const val STACK_GAP_DP = 14f      // 2026-12-14 frames: 18-24px gap ≈10-14dp
    const val TOUCH_MARGIN_DP = 44f      // drag travel room inside touch window

    fun pillWidthDp(calibWidth: Float, screenWidthDp: Float): Float =
        (PILL_WIDTH_DP + calibWidth).coerceIn(84f, max(84f, screenWidthDp - 16f))

    fun pillHeightDp(calibHeight: Float): Float =
        (PILL_HEIGHT_DP + calibHeight).coerceIn(32f, 64f)

    /** Capsule label size: shrink long labels instead of truncating. */
    fun capsuleLabelSp(text: String): Float = if (text.length > 12) 11f else 13f

    /** Centre X: cutout centre wins; horizontal offset clamped on-screen (reference measurement A5). */
    fun pillCentreXD(
        alignment: String,
        screenWidthDp: Float,
        pillWidthDp: Float,
        cutoutCentreXD: Float?,
        calibHorizontal: Float
    ): Float {
        val base = when (alignment) {
            "left" -> screenWidthDp * 0.18f
            "right" -> screenWidthDp * 0.82f
            else -> screenWidthDp / 2f // reference pill centre = screen centre; cutout centre shifted ours right
        }
        val maxOffset = max(0f, (screenWidthDp - pillWidthDp) / 2f - 8f)
        return (base + calibHorizontal.coerceIn(-maxOffset, maxOffset))
            .coerceIn(pillWidthDp / 2f + 4f, screenWidthDp - pillWidthDp / 2f - 4f)
    }

    /** Pill top centres the pill on the cutout when one is known. */
    fun pillTopDp(
        cutoutCentreYD: Float?,
        pillHeightDp: Float,
        calibVertical: Float,
        statusBarDp: Float
    ): Float {
        val base = if (cutoutCentreYD != null) {
            cutoutCentreYD - pillHeightDp / 2f
        } else {
            max(6f, statusBarDp / 2f - pillHeightDp / 2f)
        }
        return (base + calibVertical).coerceIn(2f, statusBarDp + 24f)
    }

    fun expandedWidthDp(screenWidthDp: Float): Float =
        (screenWidthDp - 16f).coerceIn(320f, 384f)

    /** Expanded stack top: below status bar AND cutout by default. */
    fun expandedTopDp(
        belowStatus: Boolean,
        statusBarDp: Float,
        cutoutBottomDp: Float,
        calibVertical: Float,
        pillTopDp: Float
    ): Float {
        if (!belowStatus) return pillTopDp
        val inset = max(statusBarDp, cutoutBottomDp)
        return inset + 8f + max(0f, calibVertical)
    }
}

// ---------------------------------------------------------------------------
// Morph content alpha + liquid + curly ring (ANIMATION audit §2/§3, bug 10)
// ---------------------------------------------------------------------------

object MorphMath {
    /** Geometry progress with overshoot allowed through (no plateau jiggle). */
    fun geometryT(s: Float): Float = s.coerceIn(-0.03f, 1.03f)

    /**
     * Content alpha window (v4.2.1, reference video frame-measured): expand
     * content fades in from ~35% shell progress, done by ~80% (was
     * 0.55..0.95, which left an empty-shell hang); collapse content is
     * gone by ~35% progress (was lingering to 0.08). No hard swap.
     */
    // v4.2.2 D3: content starts almost immediately (was 0.35, which
    // left a near-full-size empty black blob for ~0.3s on expand).
    fun contentAlpha(s: Float, expanding: Boolean): Float = if (expanding) {
        ((s - 0.05f) / 0.40f).coerceIn(0f, 1f)
    } else {
        ((s - 0.15f) / 0.40f).coerceIn(0f, 1f)
    }

    /** Pill content alpha: visible collapsed, gone by s=0.12 on expand
     *  (reference video: pill content gone in the first frame or two). */
    fun pillAlpha(s: Float): Float = (1f - (s / 0.12f)).coerceIn(0f, 1f)

    /** Charging liquid surface as fraction of card height from the top. */
    fun liquidSurfaceFraction(levelFraction: Float): Float =
        1f - (0.18f + 0.72f * levelFraction.coerceIn(0f, 1f))

    /** Scalloped ("curly") ring radius at [angleRad]; 8 lobes per reference. */
    fun curlyRadius(baseR: Float, amp: Float, lobes: Int, angleRad: Float, phase: Float): Float =
        baseR + amp * sin(angleRad * lobes + phase)

    /** Dim/blur quantisation so window updates coalesce (reference measurement Δ≥0.008). */
    fun quantiseProgress(s: Float): Float = (s.coerceIn(0f, 1f) * 100f).toInt() / 100f

    fun lerp(a: Float, b: Float, t: Float): Float = a + (b - a) * t

    /** Ease-out-back for drag spring-back (spec hk1). */
    fun easeOutBack(f: Float): Float {
        val u = f - 1f
        return 1f + u * u * (2.6f * u + 1.6f)
    }

    @Suppress("unused")
    private fun unusedCos() = cos(0f)
}

// ---------------------------------------------------------------------------
// Pill persistence policy (user 2026-12-13: display-time 5s removed EVERY
// pill). Display/auto-hide timers apply ONLY to transient pills
// (generic notifications, capsule events, paused media). STATUS pills
// persist until their task finishes / notification is removed:
// order tracking, upload/download progress, charging, media playing,
// navigation, timer/stopwatch, recording, call, sports, flashlight on.
// ---------------------------------------------------------------------------

object PillPersistence {
    /** Types that are live status by nature: never auto-hide. */
    fun isStatusType(typeKey: String): Boolean = typeKey in setOf(
        "media", "navigation", "clock", "charging", "sports_score",
        "voice_recorder", "progress_indication", "flashlight"
    )

    /**
     * May the notification auto-hide timer remove this card?
     * Only a non-ongoing generic notification. Ongoing notifications
     * (Zomato tracking, WhatsApp upload, foreground-service status)
     * persist until the notification itself is removed.
     */
    fun autoHideAllowed(typeKey: String, isOngoing: Boolean, isPreview: Boolean): Boolean =
        !isPreview && !isOngoing && !isStatusType(typeKey)
}

// ---------------------------------------------------------------------------
// v4.2.0 (2026-12-14): structural status/notification separation.
// Owner bug every build: a WhatsApp notification arriving while a status
// pill (charging) was active made ALL pills vanish. Root-cause report
// (compare-2026-12-14/BUG-ROOT-CAUSE.md) proved the window/gate layer was
// the vanish path, but the state model is now split so the user's rule
// is structural: transient notifications live in their own store, the
// display-time timer can only ever touch that store, and expiry/removal
// falls back to the highest-priority status activity.
// ---------------------------------------------------------------------------

object ActivityStores {
    enum class Store { STATUS, NOTIFICATION }

    /**
     * Which store a card belongs in. Status = synthetic/live sources
     * (charging, media, flashlight, volume/brightness/widget sheets) plus
     * notification-backed status (clock, voice, nav, progress, sports)
     * plus ongoing generic notifications (order tracking, upload, call).
     * Only transient generic notifications land in the notification store,
     * and only that store has a display-time timer.
     */
    fun storeFor(typeKey: String, isOngoing: Boolean): Store = when {
        PillPersistence.isStatusType(typeKey) -> Store.STATUS
        typeKey in setOf("volume", "brightness", "widget") -> Store.STATUS
        typeKey == "gravl" && isOngoing -> Store.STATUS
        else -> Store.NOTIFICATION
    }

    /** Insert into the owning store; remove from the other (reclassify). */
    fun <T> upsert(
        status: Map<String, T>, notification: Map<String, T>,
        id: String, value: T, store: Store
    ): Pair<Map<String, T>, Map<String, T>> = when (store) {
        Store.STATUS -> (status + (id to value)) to (notification - id)
        Store.NOTIFICATION -> (status - id) to (notification + (id to value))
    }

    /**
     * Display-time expiry. Takes ONLY the notification store: there is no
     * reference to the status store here, so a timer can never remove a
     * charging/recording/stopwatch/music/upload/order pill, even by bug.
     */
    fun <T> expireNotification(
        notification: Map<String, T>, id: String
    ): Map<String, T> = notification - id

    /**
     * Current-pill fallback after removal/expiry: highest-priority status
     * activity first (charging resurfaces), then notifications.
     * Ids must be passed in priority order.
     */
    fun fallbackId(
        statusIdsByPriority: List<String>,
        notificationIdsByPriority: List<String>
    ): String? = statusIdsByPriority.firstOrNull()
        ?: notificationIdsByPriority.firstOrNull()
}

// ---------------------------------------------------------------------------
// Panel-avoidance gate (root cause 2): one matching window event used to
// hide the island until the NEXT window event, which on an idle home
// screen may not come for a long time. Now auto-clears after 3s unless
// re-asserted, and the keyword match is fixed (class names contain no
// spaces, so "screen recording" could never match).
// ---------------------------------------------------------------------------

object PanelGate {
    const val TIMEOUT_MS = 3000L

    /** Normalise: lowercase, strip non-alphanumerics ("Screen Recording" -> "screenrecording"). */
    fun normalise(s: String?): String =
        (s ?: "").lowercase().filter { it.isLetterOrDigit() }

    fun isPanelWindow(className: String?, texts: List<String?> = emptyList()): Boolean {
        val haystacks = (listOf(className) + texts).map { normalise(it) }
        val keywords = listOf("volume", "screenrecording", "recordingcontrols")
        return haystacks.any { h -> keywords.any { h.contains(it) } }
    }

    /** Gate is active only within the timeout of its last assertion. */
    fun isActive(setAtMs: Long, nowMs: Long, timeoutMs: Long = TIMEOUT_MS): Boolean =
        setAtMs > 0 && nowMs - setAtMs < timeoutMs
}

// ---------------------------------------------------------------------------
// Window attach decision (root cause 1): an accessibility unbind removes
// TYPE_ACCESSIBILITY_OVERLAY windows; the old attach() early-returned on
// stale non-null view refs (or returned with them still set when no
// overlay permission remained), so the island never came back.
// ---------------------------------------------------------------------------

object AttachLogic {
    enum class Decision { REUSE, RECREATE, CLEAR_AND_WAIT }

    fun decide(
        hasView: Boolean,
        viewAttached: Boolean,
        preferredType: Int?,
        windowTypeUsed: Int?,
        forceRecreate: Boolean
    ): Decision = when {
        // No legal window type: clear stale refs, wait for a permission/
        // bind change (the poller keeps retrying). Never keep dead refs.
        preferredType == null -> Decision.CLEAR_AND_WAIT
        // Stale view the system already removed: recreate, never reuse.
        hasView && !viewAttached -> Decision.RECREATE
        forceRecreate -> Decision.RECREATE
        hasView && windowTypeUsed == preferredType -> Decision.REUSE
        else -> Decision.RECREATE
    }
}

// ---------------------------------------------------------------------------
// Expanded stack layout (2026-12-14): tapped/shown activity full-size on
// top, others below FULL height (reference keeps charging full with
// recording/stopwatch below full). Condensed only beyond 3 cards or when
// the stack would exceed the height cap (condense from the bottom up,
// top card always full).
// ---------------------------------------------------------------------------

object StackLayout {
    fun condensedFlags(
        fullHeightsDp: List<Int>,
        condensedHeightsDp: List<Int>,
        capDp: Float,
        gapDp: Float
    ): List<Boolean> {
        val n = fullHeightsDp.size
        if (n == 0) return emptyList()
        val flags = MutableList(n) { it >= 3 }
        fun total(): Float {
            var sum = gapDp * (n - 1)
            for (i in 0 until n) {
                sum += if (flags[i]) condensedHeightsDp[i] else fullHeightsDp[i]
            }
            return sum
        }
        var i = n - 1
        while (total() > capDp && i > 0) {
            if (!flags[i]) flags[i] = true
            i--
        }
        return flags
    }
}

// ---------------------------------------------------------------------------
// Clock formatting: stopwatch is always HH:MM:SS (reference expanded
// card 00:00:08; ours showed MM:SS). Collapsed pill stays compact MM:SS.
// ---------------------------------------------------------------------------

object ClockFormat {
    fun hms(totalSeconds: Long): String {
        val s = totalSeconds.coerceAtLeast(0)
        return "%02d:%02d:%02d".format(s / 3600, (s % 3600) / 60, s % 60)
    }

    /** "04:05" -> "00:04:05"; "1:02:03" -> "01:02:03". Blank/junk
     *  never renders blank (v4.2.2 D1): falls back to 00:00:00. */
    fun normaliseHms(text: String): String {
        val parts = text.trim().split(":")
        if (parts.size !in 2..3 || parts.any { it.isEmpty() || !it.all { c -> c.isDigit() } }) {
            return "00:00:00"
        }
        val nums = parts.map { it.toLong() }
        val total = if (nums.size == 3) {
            nums[0] * 3600 + nums[1] * 60 + nums[2]
        } else {
            nums[0] * 60 + nums[1]
        }
        return hms(total)
    }
}

// ---------------------------------------------------------------------------
// Charging pill perimeter arc: fraction of the stadium perimeter drawn,
// starting top-centre, clockwise (reference: 77% battery = 77% of the
// perimeter, gap in the top-left quadrant).
// ---------------------------------------------------------------------------

object PerimeterArc {
    fun fraction(percent: Int): Float = (percent.coerceIn(0, 100)) / 100f
}

// ---------------------------------------------------------------------------
// Charging colours (reference measurement 2026-12-14 exact hexes; v4.2.2 user
// rule: ONE band palette for pill arc/bolt AND card liquid, so the
// two can never disagree — the old continuous card lerp was yellow
// at 54% while the pill was green).
// ARGB ints keep this JVM-testable without Compose/Android colour types.
// ---------------------------------------------------------------------------

object ChargingColours {
    data class LiquidPalette(val main: Int, val topGlow: Int, val deep: Int)

    /** One palette per band for pill AND card (user rule v4.2.2):
     *  <20 red, 20-50 amber, >50 green. main == pill tint exactly;
     *  glow/deep are the reference measurement liquid shades at that band's stop. */
    fun bandPalette(percent: Int): LiquidPalette {
        val p = percent.coerceIn(0, 100)
        return when {
            p < 20 ->
                LiquidPalette(0xFFFF2D55.toInt(), 0xFFFF5252.toInt(), 0xFF8E0000.toInt())
            p <= 50 ->
                LiquidPalette(0xFFFFC107.toInt(), 0xFFFFD54F.toInt(), 0xFFE65100.toInt())
            else ->
                LiquidPalette(0xFF22E570.toInt(), 0xFFB9F6CA.toInt(), 0xFF004D40.toInt())
        }
    }

    fun pillTintArgb(percent: Int): Int = bandPalette(percent).main
    fun liquidPalette(percent: Int): LiquidPalette = bandPalette(percent)
}


// ---------------------------------------------------------------------------
// Swipe-swap rotation (v4.2.1): rotate over the STABLE priority list
// (IslandUiState.cards), never over orderedCards — that list re-centres
// on the current card, so indexing it by direction always jumps to the
// highest/lowest-priority non-current card and 3+ pills ping-pong
// between two of them (charging unreachable behind music+torch).
// ---------------------------------------------------------------------------

object PillRotation {
    /**
     * Next pill id when swiping [direction] (+1 next / swipe-left,
     * -1 previous / swipe-right) through [rotationIds] in stable
     * priority order. Wraps at both ends; every id is reachable by
     * repeated same-direction swipes.
     *
     * - Empty list -> null. Single id -> itself. Direction 0 -> current.
     * - [currentId] missing/null (stale): enter the rotation at the
     *   first id for +1, the last for -1.
     */
    fun nextId(rotationIds: List<String>, currentId: String?, direction: Int): String? {
        if (rotationIds.isEmpty()) return null
        if (rotationIds.size == 1 || direction == 0) {
            return currentId?.takeIf { it in rotationIds } ?: rotationIds.first()
        }
        val step = if (direction > 0) 1 else -1
        val idx = rotationIds.indexOf(currentId)
        if (idx < 0) return if (step > 0) rotationIds.first() else rotationIds.last()
        return rotationIds[(idx + step).mod(rotationIds.size)]
    }
}

// ---------------------------------------------------------------------------
// Torch strength mapping (v4.2.1): hardware levels are integers
// 1..maxLevel; 0 does not exist and must never be sent (slider far
// left = dimmest ON, off is the power button only). Displayed percent
// always equals a real level (max=4 -> 25/50/75/100), never a fake
// continuous percent the LED is not actually at.
// ---------------------------------------------------------------------------

object TorchLevels {
    /** Slider fraction -> level, ceil so any position maps to >= 1. */
    fun levelForFraction(fraction: Float, maxLevel: Int): Int {
        val max = maxLevel.coerceAtLeast(1)
        return kotlin.math.ceil(fraction.coerceIn(0f, 1f) * max)
            .toInt().coerceIn(1, max)
    }

    /** Level -> displayed percent (round(level * 100 / max)). */
    fun percentForLevel(level: Int, maxLevel: Int): Int {
        val max = maxLevel.coerceAtLeast(1)
        return kotlin.math.round(level.coerceIn(1, max) * 100f / max).toInt()
    }

    /** Level -> slider fraction. */
    fun fractionForLevel(level: Int, maxLevel: Int): Float {
        val max = maxLevel.coerceAtLeast(1)
        return level.coerceIn(1, max).toFloat() / max
    }
}

// ---------------------------------------------------------------------------
// Generic-notification gate (v4.2.1 second pass): notifications default
// ON for all apps when the user never chose; any explicit stored choice
// (OFF, a picked set, even picked-none) is respected exactly. Pure so
// the migration buckets are unit-tested, not phone-discovered.
// ---------------------------------------------------------------------------

object NotificationGate {
    /** Unconfigured allowlist = every app; configured = member only. */
    fun appAllowed(configured: Boolean, allowed: Set<String>, pkg: String): Boolean =
        !configured || pkg in allowed

    /**
     * Picker toggle. From unconfigured (all shown selected) the first
     * toggle materialises the full installed set, then flips [pkg] —
     * so turning one app off yields all-but-one, now configured.
     */
    fun materialiseToggle(
        configured: Boolean,
        current: Set<String>,
        allInstalled: Collection<String>,
        pkg: String
    ): Set<String> {
        val base = if (configured) current.toMutableSet()
        else allInstalled.toMutableSet()
        if (pkg in base) base.remove(pkg) else base.add(pkg)
        return base
    }

    /**
     * Enable/disable-all from any state. From unconfigured all-on,
     * disable-all ends empty-but-configured (none allowed, respected);
     * from configured-empty, enable-all adds every installed app.
     */
    fun setAll(
        configured: Boolean,
        current: Set<String>,
        allInstalled: Collection<String>,
        enable: Boolean
    ): Set<String> = if (enable) {
        (if (configured) current else emptySet()) + allInstalled
    } else {
        emptySet()
    }

    data class Importance(val value: Int, val source: String)

    /**
     * Ranking fallback: a missing ranking entry leaves importance at
     * IMPORTANCE_UNSPECIFIED (-1000), which must not read as silent.
     * Fall back to the channel importance (0..5), else DEFAULT (3).
     */
    fun importance(
        rankingFound: Boolean,
        rankingImportance: Int,
        channelImportance: Int?
    ): Importance = when {
        rankingFound && rankingImportance != -1000 ->
            Importance(rankingImportance, "ranking")
        channelImportance != null && channelImportance in 0..5 ->
            Importance(channelImportance, "channel")
        else -> Importance(3, "default")
    }

    /**
     * Replay (listener reconnect) must not parade old shade
     * notifications as pills: only ongoing (status-like) or still
     * inside the auto-hide window may upsert on replay.
     */
    fun replayAllowed(
        isNew: Boolean,
        isOngoing: Boolean,
        postTimeMs: Long,
        nowMs: Long,
        autoHideSeconds: Int
    ): Boolean {
        if (isNew || isOngoing) return true
        if (postTimeMs <= 0L) return false
        val age = nowMs - postTimeMs
        return age in 0..(autoHideSeconds.coerceAtLeast(1) * 1000L)
    }

    /**
     * One decision for a generic candidate: "shown" or the filter
     * reason, in gate order. Every return path in the listener logs
     * exactly one decision line built from this.
     */
    fun decision(
        notificationsEnabled: Boolean,
        gravlEnabled: Boolean,
        appsConfigured: Boolean,
        allowedApps: Set<String>,
        pkg: String,
        groupSummary: Boolean,
        ambient: Boolean,
        importance: Int,
        ongoingService: Boolean,
        replayOk: Boolean
    ): String = when {
        !notificationsEnabled -> "notifications_off"
        !gravlEnabled -> "gravl_off"
        !appAllowed(appsConfigured, allowedApps, pkg) -> "app_not_allowed"
        groupSummary -> "group_summary"
        ambient -> "ambient"
        importance < 3 -> "importance_$importance"
        ongoingService -> "ongoing_service"
        !replayOk -> "replay_stale"
        else -> "shown"
    }
}

// ---------------------------------------------------------------------------
// Hide phone banners (heads_up_notifications_enabled) state decisions.
// Desired vs applied are separate; restore only what we applied, and
// never stomp a value someone else set (externally blocked stays).
// ---------------------------------------------------------------------------

object HeadsUpLogic {
    fun desired(master: Boolean, notifications: Boolean, block: Boolean): Boolean =
        master && notifications && block

    enum class Apply { WRITE_ZERO, ALREADY_OURS, EXTERNALLY_BLOCKED }
    enum class Restore { RESTORE_ORIGINAL, NOT_OURS, CHANGED_UNDER_US }

    /** current: null = unset (effective 1). */
    fun applyDecision(current: Int?, appliedByUs: Boolean): Apply = when {
        current == 0 && appliedByUs -> Apply.ALREADY_OURS
        current == 0 -> Apply.EXTERNALLY_BLOCKED
        else -> Apply.WRITE_ZERO
    }

    fun restoreDecision(current: Int?, appliedByUs: Boolean): Restore = when {
        !appliedByUs -> Restore.NOT_OURS
        current != 0 -> Restore.CHANGED_UNDER_US
        else -> Restore.RESTORE_ORIGINAL
    }

    enum class Reconcile { APPLY, RESTORE, DRIFT_REPAIR, WAIT, NONE }

    /**
     * v4.2.2: desired-but-unapplied is self-healing. Any anchor
     * (app start, Shizuku binder received, resume, heartbeat) may
     * reconcile; throttling only spaces repeated attempts.
     */
    fun reconcileDecision(
        desired: Boolean, appliedByUs: Boolean, current: Int?,
        mechanismAvailable: Boolean, msSinceLastAttempt: Long,
        throttleMs: Long, force: Boolean
    ): Reconcile {
        val throttled = !force && msSinceLastAttempt in 0 until throttleMs
        return when {
            desired && appliedByUs && current != 0 ->
                if (mechanismAvailable && !throttled) Reconcile.DRIFT_REPAIR
                else Reconcile.WAIT
            desired && current != 0 ->
                if (mechanismAvailable && !throttled) Reconcile.APPLY
                else Reconcile.WAIT
            !desired && appliedByUs ->
                if (mechanismAvailable && !throttled) Reconcile.RESTORE
                else Reconcile.WAIT
            else -> Reconcile.NONE
        }
    }
}


// ---------------------------------------------------------------------------
// v4.2.2 pure logic: swipe-dismiss, action matching, clock time,
// torch route ladder, banner reconcile/channel decisions.
// ---------------------------------------------------------------------------

object SwipeDismissLogic {
    // v4.2.3 (FIX423-SWIPE §5.1): lighter, still deliberate.
    const val THRESHOLD_FRACTION = 0.30f
    const val THRESHOLD_MAX_DP = 110f
    const val FLING_DP_PER_SEC = 650f
    const val FLING_MIN_DP = 32f

    fun thresholdDp(cardWidthDp: Float): Float =
        minOf(THRESHOLD_FRACTION * cardWidthDp, THRESHOLD_MAX_DP)

    enum class Release { DISMISS_LEFT, DISMISS_RIGHT, SPRING_BACK }

    fun decide(
        offsetDp: Float, velocityDpPerSec: Float,
        cardWidthDp: Float, dismissible: Boolean
    ): Release {
        if (!dismissible || cardWidthDp <= 0f || offsetDp.isNaN()) {
            return Release.SPRING_BACK
        }
        val a = abs(offsetDp)
        val v = velocityDpPerSec
        // Counter-fling cancels even past the distance threshold.
        if (abs(v) >= FLING_DP_PER_SEC && sign(v) != sign(offsetDp) && a > 0f) {
            return Release.SPRING_BACK
        }
        val byDistance = a >= thresholdDp(cardWidthDp)
        val byFling = abs(v) >= FLING_DP_PER_SEC && a >= FLING_MIN_DP &&
            sign(v) == sign(offsetDp)
        return if (byDistance || byFling) {
            if (offsetDp < 0f) Release.DISMISS_LEFT else Release.DISMISS_RIGHT
        } else Release.SPRING_BACK
    }

    fun dragAlpha(offsetDp: Float, cardWidthDp: Float): Float {
        if (cardWidthDp <= 0f) return 1f
        return 1f - 0.45f * (abs(offsetDp) / cardWidthDp).coerceIn(0f, 1f)
    }

    enum class DismissMode { CANCEL, HIDE, SPRING_BACK }

    /**
     * v4.2.3 (FIX423-SWIPE §2-§3): every notification-derived card
     * (carries sbnKey) dismisses — clearable cancels from the shade,
     * ongoing/non-clearable hides from the island only (tombstone
     * stops resurrection), calls hide-only. Own-source live status
     * (charging/music/torch/stopwatch — no sbnKey, clock) springs
     * back. Store membership no longer gates dismissal.
     * [replyingThisCard] narrows the old all-cards reply veto.
     */
    fun dismissMode(
        hasSbnKey: Boolean, isPreview: Boolean, typeKey: String,
        isCall: Boolean, clearable: Boolean,
        sheetOpen: Boolean, replyingThisCard: Boolean
    ): DismissMode = when {
        isPreview || sheetOpen || replyingThisCard -> DismissMode.SPRING_BACK
        !hasSbnKey -> DismissMode.SPRING_BACK
        typeKey == "clock" -> DismissMode.SPRING_BACK
        isCall -> DismissMode.HIDE
        clearable -> DismissMode.CANCEL
        else -> DismissMode.HIDE
    }

    /** Down inside slider bounds (+pad) must not engage card drag. */
    fun downInsideSlider(
        downX: Float, downY: Float,
        left: Float, top: Float, right: Float, bottom: Float,
        pad: Float
    ): Boolean = downX in (left - pad)..(right + pad) &&
        downY in (top - pad)..(bottom + pad)

    /** Slider cards get no card-drag modifier at all (seek safety). */
    fun hasSlider(typeKey: String, torchSliderLive: Boolean): Boolean =
        typeKey in setOf("media", "volume", "brightness", "widget") ||
            (typeKey == "flashlight" && torchSliderLive)

    /** After dismissing, current = next below, else above, else null.
     *  Dismissing a non-current card leaves current unchanged. */
    fun nextCurrentId(
        orderedIds: List<String>, dismissedId: String, currentId: String?
    ): String? {
        if (dismissedId !in orderedIds) return currentId
        if (dismissedId != currentId) return currentId
        val idx = orderedIds.indexOf(dismissedId)
        return orderedIds.getOrNull(idx + 1) ?: orderedIds.getOrNull(idx - 1)
    }
}

/** Notification action classification: semantic action first
 *  (locale-proof), English label second. Semantic values mirror
 *  Notification.Action.SEMANTIC_ACTION_*: REPLY=1, MARK_AS_READ=2,
 *  MARK_AS_UNREAD=3, DELETE=4, ARCHIVE=5, MUTE=6, UNMUTE=7, THUMBS_UP=8,
 *  THUMBS_DOWN=9, CALL=10. */
object ActionMatch {
    enum class Kind {
        PAUSE, RESUME, RESET, LAP, STOP, DISMISS, ADD_MINUTE,
        ANSWER, DECLINE, REPLY, EXIT, DELETE, OTHER
    }

    fun classify(label: String, semanticAction: Int = 0): Kind {
        when (semanticAction) {
            1 -> return Kind.REPLY
            4 -> return Kind.DELETE
            10 -> return Kind.ANSWER
        }
        val l = label.trim().lowercase()
        return when {
            l.contains("+1") || l.contains("add 1") || l.contains("add minute") ||
                l.contains("1 min") -> Kind.ADD_MINUTE
            l.contains("pause") -> Kind.PAUSE
            l.contains("resume") || l.contains("play") || l.contains("start") -> Kind.RESUME
            l.contains("lap") || l.contains("flag") -> Kind.LAP
            l.contains("reset") -> Kind.RESET
            l.contains("dismiss") -> Kind.DISMISS
            l.contains("stop") || l.contains("cancel") || l.contains("delete") -> Kind.STOP
            l.contains("answer") || l.contains("accept") -> Kind.ANSWER
            l.contains("decline") || l.contains("reject") || l.contains("hang") -> Kind.DECLINE
            l.contains("reply") -> Kind.REPLY
            l.contains("exit") || l.contains("end navigation") || l == "end" -> Kind.EXIT
            else -> Kind.OTHER
        }
    }
}

/** Clock display time (v4.2.2 D1/D2). Chronometer base is
 *  notification.when (wall clock) + showChronometer; the old
 *  "android.chronometerBase" extra does not exist, which blanked
 *  Google Clock stopwatch digits. Never returns blank. */
object ClockTimeLogic {
    fun display(
        isTimer: Boolean,
        showChronometer: Boolean,
        countDown: Boolean,
        whenMs: Long,
        pausedElapsedMs: Long,
        fallbackText: String,
        nowWallMs: Long
    ): String {
        if (pausedElapsedMs > 0L) {
            val sec = pausedElapsedMs / 1000
            return if (isTimer && sec < 3600) {
                "%02d:%02d".format(sec / 60, sec % 60)
            } else ClockFormat.hms(sec)
        }
        if (showChronometer && whenMs > 0L) {
            if (countDown) {
                val remainSec = ((whenMs - nowWallMs) / 1000).coerceAtLeast(0)
                return if (remainSec >= 3600) ClockFormat.hms(remainSec)
                else "%02d:%02d".format(remainSec / 60, remainSec % 60)
            }
            val elapsedSec = ((nowWallMs - whenMs) / 1000).coerceAtLeast(0)
            return ClockFormat.hms(elapsedSec)
        }
        val fb = fallbackText.trim()
        val looksLikeTime = fb.split(":").let { parts ->
            parts.size in 2..3 &&
                parts.all { it.isNotEmpty() && it.all { c -> c.isDigit() } }
        }
        return if (looksLikeTime) fb
        else if (isTimer) "00:00" else "00:00:00"
    }

    /** Paused = a Resume/Play action is offered instead of Pause. */
    fun isPaused(actionKinds: List<ActionMatch.Kind>): Boolean =
        ActionMatch.Kind.RESUME in actionKinds &&
            ActionMatch.Kind.PAUSE !in actionKinds
}

/** Torch route ladder decisions (v4.2.2). N parameterised: user
 *  says 5 panel levels, OPPO material says 4 modes — phone test
 *  settles it; mapping formulas are identical either way. */
object TorchRouteLogic {
    const val PANEL_LEVELS = 5
    enum class Route { PUBLIC, APP_UNADVERTISED, SHELL_API, NONE, UNPROBED }

    /** Advertised max (old or Android-15 key) > 1 wins outright. */
    fun initialRoute(advertisedMax: Int, cached: Route, cachedVersionOk: Boolean): Route =
        when {
            advertisedMax > 1 -> Route.PUBLIC
            cachedVersionOk && cached != Route.UNPROBED -> cached
            else -> Route.UNPROBED
        }

    /** After a ladder attempt: verified route caches; total failure
     *  caches NONE only if Shizuku was available to try shell route. */
    fun afterAttempt(
        appVerified: Boolean, shellVerified: Boolean, shizukuWasReady: Boolean
    ): Route = when {
        appVerified -> Route.APP_UNADVERTISED
        shellVerified -> Route.SHELL_API
        shizukuWasReady -> Route.NONE
        else -> Route.UNPROBED
    }

    fun sliderInteractive(route: Route): Boolean = route != Route.NONE
    fun percentHonest(route: Route): Boolean =
        route == Route.PUBLIC || route == Route.APP_UNADVERTISED ||
            route == Route.SHELL_API

    /** Effective level count for mapping. */
    fun effectiveN(route: Route, advertisedMax: Int, verifiedN: Int): Int = when {
        route == Route.PUBLIC -> advertisedMax.coerceAtLeast(1)
        verifiedN > 1 -> verifiedN
        else -> PANEL_LEVELS
    }
}


/**
 * Media artwork treatment (v4.2.2, FIX422-MEDIA-CARDS §3): the card
 * background is a smooth 3-band average gradient sampled from the art —
 * never the artwork bitmap itself (a placeholder disc became a giant
 * pixelated target). Placeholder art (near-monochrome, uniform corners)
 * is treated as no-art everywhere.
 */
object MediaArtLogic {
    /** pixels: 16x16 ARGB. Placeholder = mean absolute chroma < 0.08
     *  (HSV saturation is meaningless near black — #0A0F13 scores 0.47)
     *  and corners uniform near-black or near-white. */
    fun isPlaceholder(pixels: IntArray, size: Int = 16): Boolean {
        if (pixels.size < size * size) return true
        var satSum = 0.0
        var n = 0
        for (px in pixels) {
            val a = (px ushr 24) and 0xFF
            if (a < 128) continue
            satSum += chroma(px)
            n++
        }
        if (n == 0) return true
        if (satSum / n >= 0.08) return false
        val corners = listOf(
            pixels[0], pixels[size - 1],
            pixels[(size - 1) * size], pixels[size * size - 1]
        )
        fun lum(px: Int): Double {
            val r = (px shr 16) and 0xFF
            val g = (px shr 8) and 0xFF
            val b = px and 0xFF
            return (0.299 * r + 0.587 * g + 0.114 * b) / 255.0
        }
        val lums = corners.map { lum(it) }
        val uniform = (lums.max() - lums.min()) < 0.08
        return uniform && (lums.average() < 0.12 || lums.average() > 0.88)
    }

    /** Absolute chroma (max-min channel), 0..1. */
    fun chroma(px: Int): Double {
        val r = ((px shr 16) and 0xFF) / 255.0
        val g = ((px shr 8) and 0xFF) / 255.0
        val b = (px and 0xFF) / 255.0
        return maxOf(r, g, b) - minOf(r, g, b)
    }

    /**
     * 3 band colours (top/mid/bottom) from 12x12 ARGB pixels.
     * Saturation x1.08 playing / x0.92 paused, lift toward white 18%,
     * luminance capped for white-text legibility, near-black lifted
     * toward slate. Paused also lerps 40% toward grey.
     */
    fun bandColours(pixels: IntArray, size: Int = 12, playing: Boolean): List<Int> {
        val bands = listOf(0..3, 4..7, 8..11)
        return bands.map { rows ->
            var rSum = 0L; var gSum = 0L; var bSum = 0L; var n = 0
            for (y in rows) for (x in 0 until size) {
                val px = pixels.getOrNull(y * size + x) ?: continue
                if (((px ushr 24) and 0xFF) < 128) continue
                rSum += (px shr 16) and 0xFF
                gSum += (px shr 8) and 0xFF
                bSum += px and 0xFF
                n++
            }
            if (n == 0) return@map 0xFF232E3D.toInt()
            var r = (rSum / n).toDouble()
            var g = (gSum / n).toDouble()
            var b = (bSum / n).toDouble()
            // saturation scale around grey
            val grey = 0.299 * r + 0.587 * g + 0.114 * b
            val satScale = if (playing) 1.08 else 0.92
            r = grey + (r - grey) * satScale
            g = grey + (g - grey) * satScale
            b = grey + (b - grey) * satScale
            if (!playing) {
                r += (grey - r) * 0.40
                g += (grey - g) * 0.40
                b += (grey - b) * 0.40
            }
            // lift toward white 18%
            r += (255 - r) * 0.18
            g += (255 - g) * 0.18
            b += (255 - b) * 0.18
            val lum = (0.299 * r + 0.587 * g + 0.114 * b) / 255.0
            when {
                lum > 0.75 -> { r *= 0.85; g *= 0.85; b *= 0.85 }
                lum < 0.08 -> {
                    // toward MediaLayer1 #1C2430 50%
                    r += (0x1C - r) * 0.5
                    g += (0x24 - g) * 0.5
                    b += (0x30 - b) * 0.5
                }
            }
            (0xFF shl 24) or
                (r.toInt().coerceIn(0, 255) shl 16) or
                (g.toInt().coerceIn(0, 255) shl 8) or
                b.toInt().coerceIn(0, 255)
        }
    }

    /** No-art slate gradient (Tokens.MediaLayer family). */
    val slateGradient: List<Int> = listOf(
        0xFF1C2430.toInt(), 0xFF232E3D.toInt(), 0xFF1F2A36.toInt()
    )
}

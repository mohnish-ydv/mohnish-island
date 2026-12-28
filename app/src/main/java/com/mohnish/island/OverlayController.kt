package com.mohnish.island

import android.animation.ValueAnimator
import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.ComponentCallbacks
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.graphics.PixelFormat
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.util.Log
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.InputMethodManager
import android.widget.FrameLayout
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.animation.animateColorAsState
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import kotlinx.coroutines.async
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.ui.layout.layout
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import kotlin.math.roundToInt

val FastOutSlowIn = CubicBezierEasing(0.4f, 0f, 0.2f, 1f)
val LinearOutSlowIn = CubicBezierEasing(0f, 0f, 0.2f, 1f)

// IslandMotion adapters (v4.2.43): pure tokens -> Compose specs.
// Geometry tokens become springs (interruptible, velocity is
// carried across retargets by Animatable); fade tokens become
// tweens whose delay/duration derive from the geometry spring.
private fun IslandMotion.Spring.spec(
    visibilityThreshold: Float = 0.002f
) = spring(
    dampingRatio = damping, stiffness = stiffness,
    visibilityThreshold = visibilityThreshold
)

private fun IslandMotion.Fade.spec() = tween<Float>(
    durationMillis = durationMs, delayMillis = delayMs,
    easing = CubicBezierEasing(
        easing.x1, easing.y1, easing.x2, easing.y2
    )
)

private fun IslandMotion.Fade.specColor() =
    tween<androidx.compose.ui.graphics.Color>(
        durationMillis = durationMs, delayMillis = delayMs,
        easing = CubicBezierEasing(
            easing.x1, easing.y1, easing.x2, easing.y2
        )
    )

private class OverlayOwners : LifecycleOwner, ViewModelStoreOwner, SavedStateRegistryOwner {
    private val registry = LifecycleRegistry(this)
    override val lifecycle: Lifecycle get() = registry
    override val viewModelStore = ViewModelStore()
    private val savedStateController = SavedStateRegistryController.create(this)
    override val savedStateRegistry: SavedStateRegistry
        get() = savedStateController.savedStateRegistry

    fun create() {
        savedStateController.performRestore(null)
        registry.currentState = Lifecycle.State.CREATED
        registry.currentState = Lifecycle.State.STARTED
        registry.currentState = Lifecycle.State.RESUMED
    }

    fun destroy() {
        registry.currentState = Lifecycle.State.DESTROYED
        viewModelStore.clear()
    }
}

/**
 * Two-window overlay shell (exact-copy architecture, REA A3/C1):
 *
 *  1. Visual window — always MATCH_PARENT. Collapsed flags 280
 *     (NOT_TOUCHABLE); expanded dim/blur flags track quantised morph
 *     progress. The window NEVER resizes during the morph, which kills
 *     the v4.0.1 black-flash / teleport / clipped-shell glitches and the
 *     per-frame updateViewLayout backlog behind the "jiggle".
 *  2. Pill touch window — a plain-View rect (pill + drag margins) with
 *     spec flags 262440 and a unified gesture machine. This is what
 *     receives tap/swipe over the status bar.
 *
 * Both windows are TYPE_ACCESSIBILITY_OVERLAY (2032) first, added through
 * the accessibility service's own context; TYPE_APPLICATION_OVERLAY
 * (2038) is only a fallback because a 2038 pill in the status-bar band
 * loses every touch to SystemUI (v4.0.1 root cause).
 */
// Charging comet passes (width dp, alpha scale, white lerp),
// hoisted so the draw loop allocates nothing per frame.
private val COMET_PASSES = listOf(
    Triple(8f, 0.14f, 0.84f),
    Triple(5.2f, 0.30f, 0.93f),
    Triple(3.2f, 0.62f, 0.97f),
    Triple(0.8f, 1.0f, 0.99f)
)

/**
 * Pill-tap reliability decisions (audit 2026-12-23), pure so the
 * dead-zone regression is unit-testable without a window.
 *
 * Root cause fixed here: touch enable was driven by the 5%-bucket
 * quantised progress flow while the decision read raw progress
 * > 0.02. The quantised value hits 0 below 0.025; if that collect
 * landed in (0.02, 0.025) it disabled touch and distinctUntilChanged
 * suppressed every later 0 emission, so touch never re-enabled and
 * the collapsed pill stayed dead. Touch now follows its own boolean
 * flow ([touchEnabled]); the quantised flow drives dim/blur only.
 */
internal object PillTapLogic {
    /** Raw morph progress above which the pill touch rect yields
     *  to the expanded visual window (unchanged v4.2.48 value). */
    const val PROGRESS_TOUCH_THRESHOLD = 0.02f

    /** Stale-sheet grace: sheet-open sequences upsert the card
     *  before setting the sheet, but a cross-thread interleave can
     *  still show sheet-without-card for a tick. Only a sustained
     *  absence is repaired. */
    const val STALE_SHEET_GRACE_MS = 1_500L

    /** Boolean touch decision for the dedicated snapshotFlow. */
    fun touchEnabled(expandedTarget: Boolean, progress: Float): Boolean =
        !(expandedTarget || progress > PROGRESS_TOUCH_THRESHOLD)

    /** 5% bucket, diag only (never a touch decision input). */
    fun progressBucket(progress: Float): Float =
        (progress.coerceIn(0f, 1f) * 20f).roundToInt() / 20f

    /** Poller heal: collapsed, no sheet/reply/keyboard, yet the
     *  pill touch rect is wanted-off — that state can only be a
     *  leftover (dead-zone, recreation race), never intent. */
    fun healTouchNeeded(
        expanded: Boolean,
        sheetNull: Boolean,
        replyNull: Boolean,
        textInputActive: Boolean,
        touchWanted: Boolean
    ): Boolean = !expanded && sheetNull && replyNull &&
        !textInputActive && !touchWanted

    enum class InvariantRepair { NONE, COLLAPSE_EXPANDED, CLEAR_STALE_SHEET }

    /**
     * Stale expanded/sheet state rendering collapsed (audit
     * secondary): expanded with nothing to expand, or a sheet
     * whose card is gone. Text input is never repaired under the
     * keyboard; the expanded watchdog owns that path.
     */
    fun invariantRepair(
        expanded: Boolean,
        cardCount: Int,
        sheetPresent: Boolean,
        sheetCardPresent: Boolean,
        textInputActive: Boolean,
        sheetAbsentForMs: Long
    ): InvariantRepair = when {
        textInputActive -> InvariantRepair.NONE
        sheetPresent && !sheetCardPresent &&
            sheetAbsentForMs >= STALE_SHEET_GRACE_MS ->
            InvariantRepair.CLEAR_STALE_SHEET
        expanded && cardCount == 0 && !sheetPresent ->
            InvariantRepair.COLLAPSE_EXPANDED
        else -> InvariantRepair.NONE
    }

    /** Expanded watchdog must not force the visual window
     *  NOT_TOUCHABLE while the Toolbox Save popup is pending:
     *  the popup lives in that window and would go dead. */
    fun watchdogForceVisualAllowed(toolboxGuardPending: Boolean): Boolean =
        !toolboxGuardPending

    /**
     * ACTION_CANCEL salvage (2026-12-27 diag: dozens of
     * effect=None source=cancel, cards=2, never expanded).
     * The system cancels an overlay gesture when the touch
     * window is relaid out / hidden mid-press or another
     * window takes the stream; the reducer then dropped a
     * press that was indistinguishable from a tap. A short,
     * stationary, non-dragging press that never long-pressed
     * still counts as the tap it was. A dragging press
     * (swipe-swap / swipe-dismiss intent), a fired
     * long-press, a long hold, or a press that travelled
     * past tap tolerance (e.g. shade pull-down takeover)
     * never salvages — swipe behaviour is unchanged.
     * [maxDistPx] is the largest displacement seen during
     * the press, not the cancel event's coords (unreliable).
     */
    fun cancelSalvagesTap(
        wasDown: Boolean,
        dragging: Boolean,
        longPressed: Boolean,
        heldMs: Long,
        maxDistPx: Float,
        tapMovePx: Float
    ): Boolean = wasDown && !dragging && !longPressed &&
        heldMs in 0L until PillGestureReducer.SLOW_TAP_MAX_MS &&
        maxDistPx <= tapMovePx

    /**
     * Touch-window relayout must never land mid-gesture:
     * updateViewLayout on the window being touched makes
     * the system cancel the stream (same diag as above).
     * Geometry keeps updating in the fields; the rect is
     * applied once the gesture ends. Forced applies
     * (attach) always go through.
     */
    fun deferTouchRect(gestureActive: Boolean, force: Boolean): Boolean =
        gestureActive && !force

    // ScrollState.maxValue is Int.MAX_VALUE before first layout.
    // Treating the sentinel as a real max showed a spurious
    // bottom fade and polluted stackScroll diag.
    fun stackAtBottom(valuePx: Int, maxValuePx: Int): Boolean =
        maxValuePx == Int.MAX_VALUE || maxValuePx <= 0 ||
            valuePx >= maxValuePx - 2

    fun stackScrollEndLoggable(maxValuePx: Int): Boolean =
        maxValuePx > 0 && maxValuePx != Int.MAX_VALUE

    /** Diag form of maxValue: -1 = pre-layout sentinel. */
    fun stackMaxForDiag(maxValuePx: Int): Int =
        if (maxValuePx == Int.MAX_VALUE) -1 else maxValuePx
}

object OverlayController {
    /** Screen Sense capture gate (v4.2.66): while true the
     *  island window is GONE so the screenshot reads the app
     *  underneath, never our own pill. Restored immediately
     *  after capture; a watchdog clears it if a caller dies. */
    @Volatile private var captureHidden = false
    private var captureWatchdog: Runnable? = null

    /** Screen Sense overlay gate (v4.2.75): while the
     *  scan overlay is up the island pill is suppressed
     *  (it floated over the scanned page, duplicating
     *  the status area — recorded defect). Restored on
     *  dismiss and while an external screen is up. */
    @Volatile private var senseHidden = false

    fun setSenseHidden(hidden: Boolean) {
        if (senseHidden == hidden) return
        senseHidden = hidden
        handler.post {
            lastVisualVisible = null
            lastTouchVisible = null
            updateVisibility()
        }
    }

    fun setCaptureHidden(hidden: Boolean) {
        captureHidden = hidden
        handler.post {
            captureWatchdog?.let { handler.removeCallbacks(it) }
            captureWatchdog = null
            if (hidden) {
                val watchdog = Runnable {
                    captureHidden = false
                    lastVisualVisible = null
                    lastTouchVisible = null
                    updateVisibility()
                }
                captureWatchdog = watchdog
                handler.postDelayed(watchdog, 3_000L)
            }
            lastVisualVisible = null
            lastTouchVisible = null
            updateVisibility()
        }
    }

    private var visualView: View? = null
    private var composeView: ComposeView? = null
    private var touchView: PillTouchView? = null
    private var owners: OverlayOwners? = null
    private var windowManager: WindowManager? = null
    private var savedBrightness = -1f
    fun applyMyQrBoost(on: Boolean) {
        val wm = windowManager ?: return
        val view = visualView ?: return
        val params = view.layoutParams as?
            WindowManager.LayoutParams ?: return
        if (on) {
            if (savedBrightness < 0f) {
                savedBrightness = params.screenBrightness
            }
            params.screenBrightness = 1f
        } else {
            params.screenBrightness =
                if (savedBrightness >= 0f) savedBrightness else -1f
            savedBrightness = -1f
        }
        try { wm.updateViewLayout(view, params) }
        catch (t: Throwable) { }
    }
    private var appContext: Context? = null

    fun appContextRef(): Context? = appContext
    private var panelAvoidance = false
    private var panelSetAtMs = 0L
    private var panelSource = ""
    private var pollerTicks = 0
    private var lastNoWindowLogMs = 0L
    // No-permission attach throttle (QA defect 2026-12-14): without a
    // legal window type, non-forced attach attempts (1s poller,
    // refreshVisibility on every state change) run at most every 15s
    // and the CLEAR_AND_WAIT line logs once per state change (30s
    // repeat). Permission appearing makes preferred != null, which
    // bypasses the throttle immediately; bind/unbind force-recreate
    // always bypasses it.
    private var lastNoPermissionAttachMs = 0L
    private var lastClearAndWaitLogMs = 0L
    private var lastClearAndWaitSig: String? = null
    private val handler = Handler(Looper.getMainLooper())
    private var gatePoller: Runnable? = null
    private var gateReceiverRegistered = false

    // v4.2.46 safe mode is a real kill switch for the
    // overlay: attach/bind/poller all stop here, not just
    // in Application/MainActivity (audit-v446: system
    // rebinds resurrected the crashing surface in safe
    // mode). Fail closed: an unreadable flag = safe.
    internal fun safeModeOn(): Boolean = try {
        Prefs.safeMode
    } catch (t: Throwable) { true }

    /** Stop the 1s gate poller (safe mode). A later
     *  attach() after safe mode clears restarts it. */
    private fun stopGatePolling() {
        gatePoller?.let { handler.removeCallbacks(it) }
        gatePoller = null
    }

    // Expanded/sheet watchdog (audit-v446): last real
    // interaction with the touch-modal window, and the
    // expanded signature it belongs to. No interaction
    // for WindowSpec.EXPANDED_WATCHDOG_MS (120s for text
    // input) -> forced collapse, so a stuck/dead
    // composition can never keep eating every touch.
    @Volatile private var lastExpandedInteractionMs = 0L
    private var watchdogSignature: String? = null
    private var watchdogGuardFired = false

    internal fun noteExpandedInteraction() {
        lastExpandedInteractionMs =
            android.os.SystemClock.elapsedRealtime()
        watchdogGuardFired = false
    }

    @Volatile var accessibilityBound = false
        private set
    @Volatile private var accessibilityContext: Context? = null
    @Volatile private var windowTypeUsed: Int? = null
    @Volatile var lastAttachError: String? = null
        private set
    /** Why the 2032 window failed while the 2038 fallback succeeded.
     *  v4.1.0 cleared this on fallback success, hiding the real cause. */
    @Volatile var lastUpgradeError: String? = null
        private set
    @Volatile private var lastUpgradeRetryMs = 0L
    private var accessibilityObserverRegistered = false

    /** Pill drag offset (px), written by the touch window, read by Compose. */
    val dragOffsetPx = mutableFloatStateOf(0f)

    /** Direction of the last committed swipe-swap (+1 next / -1 prev),
     *  consumed by the pill shrink-grow sequence for centre shift. */
    @Volatile var pendingSwapDirection: Int = 0

    // Pill exit hold (study §2): when the last activity ends (or
    // master turns off) the window must stay visible for the 200ms
    // shrink into the cutout instead of going GONE instantly.
    // Gate-hidden (screen off / lock / panel) never holds.
    @Volatile private var exitHoldUntilMs: Long = 0L
    @Volatile private var wasVisibleWithActivity: Boolean = false

    // Latest pill geometry from composition (dp), for the touch window.
    @Volatile private var pillCentreXD = 180f
    @Volatile private var pillTopDp = 8f
    @Volatile private var pillWidthDp = IslandGeometry.PILL_WIDTH_DP
    @Volatile private var pillHeightDp = IslandGeometry.PILL_HEIGHT_DP
    @Volatile private var touchExact = false
    @Volatile private var touchWanted = true
    // Pill gesture in flight (DOWN accepted, no UP/CANCEL
    // yet). Touch-rect relayout defers while true so our
    // own geometry flow cannot cancel the tap it serves.
    @Volatile private var pillGestureActive = false
    private var touchRectDeferred = false

    internal fun notePillGestureStarted() {
        pillGestureActive = true
    }

    internal fun notePillGestureEnded() {
        pillGestureActive = false
        if (touchRectDeferred) {
            touchRectDeferred = false
            applyTouchRect(force = false)
        }
    }
    // Coalesced main-thread visibility post (audit item 3):
    // updateVisibility is main-confined; off-main callers queue
    // at most one pending run, which reads the latest state.
    @Volatile private var visibilityPostPending = false
    // Stale-sheet invariant grace tracking (poller, main only).
    private var staleSheetType: CardType? = null
    private var staleSheetSinceMs = 0L

    // Text input (keyboard) ownership. replyCardId alone could
    // not drive the flag flip deterministically: it travelled
    // state -> recomposition -> snapshotFlow -> coalesced handler
    // post, and the single delayed requestFocus raced it. This
    // flag is flipped synchronously by setTextInputActive, and
    // updateVisualWindow can never stomp it back to 270/280
    // while a field owns the keyboard.
    @Volatile var textInputActive = false
        private set

    /**
     * Typing poke (v4.2.60): keyboard input never touches the
     * overlay window, so the expanded watchdog could collapse
     * a Countdown HUD mid-typing. Every keystroke resets it.
     */
    fun pokeExpandedWatchdog() {
        lastExpandedInteractionMs =
            android.os.SystemClock.elapsedRealtime()
    }
    @Volatile private var textInputReplyId: String? = null
    @Volatile private var textInputOwnerKey: String? = null
    // Holder-registered clean-dismiss (hide + clearFocus in
    // Compose); external close/back routes through it so the
    // field, not just the window flags, is torn down.
    private var textInputDismissHandler: ((String) -> Unit)? = null

    // Coalesced window-update state (change-checked, one pending runnable).
    private var pendingVisualUpdate: Runnable? = null
    private var lastVisualFlags = -1
    private var lastVisualDim = -1f
    private var lastVisualBlur = -1
    private var lastTouchRect = IntArray(4) { Int.MIN_VALUE }

    fun onAccessibilityBound(context: Context) {
        accessibilityBound = true
        accessibilityContext = context
        DiagLog.init(context)
        Prefs.init(context)
        if (safeModeOn()) {
            // Record the bind (diagnostics stay honest) but
            // never attach in safe mode; kill any window a
            // pre-safe attach left behind.
            DiagLog.log(DiagLog.A11Y,
                "accessibility bound in safe mode; overlay stays detached")
            detachInternal()
            stopGatePolling()
            return
        }
        DiagLog.log(DiagLog.A11Y, "accessibility bound; force-recreating windows")
        // Force recreate on every bind transition (root cause 1): a
        // previous unbind may have left windows the system removed.
        attach(context, forceRecreate = true)
    }

    fun onAccessibilityUnbound(suppressRestart: Boolean = false) {
        DiagLog.log(DiagLog.A11Y,
            "accessibility unbound/destroyed suppressRestart=$suppressRestart")
        val wasBound = accessibilityBound
        accessibilityBound = false
        accessibilityContext = null
        if (safeModeOn()) {
            // Safe mode: no fallback re-attach, no restart.
            detachInternal()
            stopGatePolling()
            return
        }
        if (!wasBound && visualView != null &&
            windowTypeUsed == WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        ) return // duplicate unbind/destroy: already on fallback
        appContext?.let {
            // Stay on 2038 overlay fallback either way; the
            // circuit breaker only stops 400ms restart churn
            // when the system keeps unbinding in <10s (v4.2.41).
            attach(it, forceRecreate = true)
            if (Prefs.masterEnabled && !safeModeOn() && !suppressRestart) {
                IslandService.scheduleRestart(it, 400)
            }
        }
    }

    /**
     * Reconcile the bound flag with the live service instance. Covers:
     * service connected before this object saw it (ordering inside
     * onServiceConnected), stale bound=true after a destroy that never
     * unbound, and ColorOS killing the service without a callback.
     */
    private fun reconcileAccessibility() {
        val svc = ExpressiveIslandAccessibilityService.instance
        if (svc != null) {
            if (!accessibilityBound || accessibilityContext !== svc) {
                accessibilityBound = true
                accessibilityContext = svc
            }
        } else if (accessibilityBound) {
            accessibilityBound = false
            accessibilityContext = null
        }
    }

    fun accessibilityGranted(context: Context): Boolean =
        ExpressiveIslandAccessibilityService.isEnabled(context)

    /** Granted in Settings but the service is not connected: the owner
     *  must toggle it off/on; nothing the app can do forces a rebind. */
    fun grantedNotBound(context: Context): Boolean {
        reconcileAccessibility()
        return accessibilityGranted(context) && !accessibilityBound
    }

    fun diagnostic(context: Context): String {
        reconcileAccessibility()
        return OverlayStatusLogic.diagnostic(
            windowTypeUsed = if (visualView != null) windowTypeUsed else null,
            accessibilityGranted = accessibilityGranted(context),
            accessibilityBound = accessibilityBound,
            upgradeError = lastUpgradeError,
            lastAttachError = lastAttachError
        )
    }

    // v4.2.31 per-app rules: foreground app fed by a11y.
    @Volatile private var foregroundPkg = ""
    /** Cached foreground package (a11y scan, bg lane). Never
     *  query rootInActiveWindow on main: self-deadlock ANR. */
    fun foregroundPackage(): String? =
        foregroundPkg.ifBlank { null }
    @Volatile private var foregroundFullscreen = false
    fun foregroundFullscreen(): Boolean = foregroundFullscreen
    @Volatile private var foregroundGame = false
    fun onForegroundApp(pkg: String, fullscreen: Boolean, game: Boolean) {
        if (pkg == foregroundPkg && fullscreen == foregroundFullscreen &&
            game == foregroundGame) return
        foregroundPkg = pkg; foregroundFullscreen = fullscreen
        foregroundGame = game
        appContext?.let { updateGate(it) }
    }

    fun refreshVisibility() {
        if (safeModeOn()) {
            if (visualView != null || touchView != null) {
                detachInternal()
            }
            stopGatePolling()
            return
        }
        if (visualView == null) appContext?.let { attach(it) }
        // Profile toggle flips must hide/show immediately too.
        appContext?.let { updateGate(it) }
        val st = IslandState.state.value
        if (!st.expanded && st.sheet == null && !textInputActive) {
            setTouchEnabled(true, reason = "refresh-collapsed")
            updateVisualWindow(expandedIn = false, progress = 0f, replying = false)
        }
        updateVisibility()
    }

    fun setPanelAvoidance(active: Boolean, source: String = "") {
        if (active) {
            panelSetAtMs = System.currentTimeMillis()
            if (!panelAvoidance || panelSource != source) {
                DiagLog.log(DiagLog.GATE, "panel avoidance ON source=$source (auto-clears in ${PanelGate.TIMEOUT_MS}ms)")
            }
            panelSource = source
        } else if (panelAvoidance) {
            DiagLog.log(DiagLog.GATE, "panel avoidance OFF source=$source")
        }
        if (panelAvoidance == active && !active) return
        panelAvoidance = active
        appContext?.let { updateGate(it) } ?: updateVisibility()
    }

    /** Panel gate with 3s timeout (root cause 2): never sticky. */
    private fun panelGateActive(): Boolean {
        if (!panelAvoidance) return false
        if (PanelGate.isActive(panelSetAtMs, System.currentTimeMillis())) return true
        panelAvoidance = false
        DiagLog.log(DiagLog.GATE, "panel avoidance TIMEOUT cleared (was source=$panelSource)")
        return false
    }

    @Synchronized
    fun attach(context: Context, forceRecreate: Boolean = false) {
        val app = context.applicationContext
        appContext = app
        Prefs.init(app)
        if (safeModeOn()) {
            // Kill switch: detach whatever exists, stop the
            // self-heal poller, add nothing. Every revival
            // path (service, a11y, NLS, watchdog) funnels
            // through here, so this one gate stops them all.
            detachInternal()
            stopGatePolling()
            DiagLog.init(app)
            DiagLog.log(DiagLog.WINDOW,
                "attach refused: safe mode (overlay detached)")
            return
        }
        reconcileAccessibility()
        registerAccessibilityObserver(app)
        DiagLog.init(app)
        // State-driven visibility: card arrival re-shows a GONE window
        // immediately; the 1s poller is only a watchdog (root cause 4).
        IslandState.onStateChanged = { refreshVisibility() }
        startGatePolling(app)
        val canOverlay = Settings.canDrawOverlays(app)
        val preferred = WindowSpec.preferredType(
            accessibilityBound && accessibilityContext != null,
            canOverlay
        )
        if (preferred != null) {
            // Permission/a11y present: self-heal immediately, and reset
            // so a later permission loss is attempted/logged at once.
            lastNoPermissionAttachMs = 0L
            lastClearAndWaitSig = null
        } else if (!forceRecreate && visualView == null) {
            // Already cleared and still no legal window type: throttle.
            // (visualView != null falls through so stale refs clear now.)
            val nowMs = System.currentTimeMillis()
            if (nowMs - lastNoPermissionAttachMs < NO_PERMISSION_RETRY_MS) return
            lastNoPermissionAttachMs = nowMs
        }
        val viewAttached = visualView?.parent != null ||
            visualView?.isAttachedToWindow == true
        when (AttachLogic.decide(
            hasView = visualView != null,
            viewAttached = viewAttached,
            preferredType = preferred,
            windowTypeUsed = windowTypeUsed,
            forceRecreate = forceRecreate
        )) {
            AttachLogic.Decision.REUSE -> {
                // Recreation hygiene: a reused window must not
                // inherit a dead touch rect from a prior morph.
                val stReuse = IslandState.state.value
                if (PillTapLogic.healTouchNeeded(
                        stReuse.expanded, stReuse.sheet == null,
                        stReuse.replyCardId == null,
                        textInputActive, touchWanted)
                ) {
                    setTouchEnabled(true, reason = "attach-reuse-heal")
                }
                updateVisibility()
                return
            }
            AttachLogic.Decision.CLEAR_AND_WAIT -> {
                // Root cause 1: never return with stale dead refs set.
                detachInternal()
                lastAttachError =
                    "no overlay permission (grant Accessibility or Display over other apps)"
                val nowMs = System.currentTimeMillis()
                lastNoPermissionAttachMs = nowMs
                val sig = "canDrawOverlays=$canOverlay bound=$accessibilityBound"
                if (sig != lastClearAndWaitSig ||
                    nowMs - lastClearAndWaitLogMs > NO_PERMISSION_LOG_MS
                ) {
                    lastClearAndWaitSig = sig
                    lastClearAndWaitLogMs = nowMs
                    DiagLog.log(
                        DiagLog.WINDOW,
                        "attach CLEAR_AND_WAIT $sig (retry throttled)"
                    )
                }
                return
            }
            AttachLogic.Decision.RECREATE -> Unit
        }
        if (visualView != null && !viewAttached) {
            DiagLog.log(DiagLog.WINDOW, "stale detached window detected; recreating")
        }
        detachInternal()
        val preferredType = preferred ?: return // CLEAR_AND_WAIT returned above
        // Preferred first, other type as fallback. 2032 must go through the
        // accessibility service's own WindowManager or addView throws.
        val candidates = mutableListOf<Pair<Context, Int>>()
        fun addCandidate(type: Int) {
            when (type) {
                WindowSpec.TYPE_ACCESSIBILITY_OVERLAY ->
                    accessibilityContext?.let { candidates.add(it to type) }
                else -> if (Settings.canDrawOverlays(app)) {
                    candidates.add(app to type)
                }
            }
        }
        addCandidate(preferredType)
        addCandidate(
            if (preferredType == WindowSpec.TYPE_ACCESSIBILITY_OVERLAY) {
                WindowSpec.TYPE_APPLICATION_OVERLAY
            } else {
                WindowSpec.TYPE_ACCESSIBILITY_OVERLAY
            }
        )
        for ((windowContext, type) in candidates) {
            val wm = windowContext.getSystemService(WindowManager::class.java) ?: continue
            val own = OverlayOwners().apply { create() }
            val compose = ComposeView(windowContext).apply {
                setViewTreeLifecycleOwner(own)
                setViewTreeViewModelStoreOwner(own)
                setViewTreeSavedStateRegistryOwner(own)
                setContent {
                    SafeCompose("island-root") { IslandRoot() }
                }
            }
            // ComposeView is final; the wrapper sees back
            // before Compose focus (clean text dismiss).
            // Owners MUST also be on the wrapper root:
            // Compose resolves the window recomposer from
            // the root view, not the ComposeView child.
            // Missing root owners = deterministic
            // "ViewTreeLifecycleOwner not found" crash on
            // attach (v4.2.44-47 crash-on-open root cause).
            val visual = TextInputFrameLayout(windowContext)
                .apply {
                    setViewTreeLifecycleOwner(own)
                    setViewTreeViewModelStoreOwner(own)
                    setViewTreeSavedStateRegistryOwner(own)
                    addView(
                        compose,
                        FrameLayout.LayoutParams(
                            FrameLayout.LayoutParams.MATCH_PARENT,
                            FrameLayout.LayoutParams.MATCH_PARENT))
                }
            val touch = PillTouchView(windowContext)
            try {
                wm.addView(visual, visualParams(type))
                try {
                    wm.addView(touch, touchParams(type))
                } catch (e: Throwable) {
                    try { wm.removeView(visual) } catch (_: Throwable) {}
                    throw e
                }
            } catch (e: Throwable) {
                lastAttachError = "addView type=$type: ${e.javaClass.simpleName}"
                DiagLog.log(DiagLog.WINDOW, "attach FAILED type=$type ${e.javaClass.simpleName}")
                own.destroy()
                continue
            }
            windowManager = wm
            owners = own
            visualView = visual
            composeView = compose
            lastVisualVisible = null
            lastTouchVisible = null
            touchView = touch
            windowTypeUsed = type
            if (type == WindowSpec.TYPE_ACCESSIBILITY_OVERLAY) {
                lastAttachError = null
                lastUpgradeError = null
            } else if (accessibilityBound) {
                // Fallback while bound: keep the 2032 failure visible.
                lastUpgradeError = lastAttachError
                lastAttachError = null
            } else {
                lastAttachError = null
            }
            lastVisualFlags = -1; lastVisualDim = -1f; lastVisualBlur = -1
            lastTouchRect = IntArray(4) { Int.MIN_VALUE }
            // Recreation hygiene (audit item 3): touch intent is
            // re-derived from state for the NEW windows, never
            // inherited. The fresh composition's boolean touch
            // flow re-asserts this on its first emission; until
            // then a collapsed pill is touchable and an expanded
            // one is not, matching the morph it is about to run.
            val stAttach = IslandState.state.value
            touchWanted = PillTapLogic.touchEnabled(
                expandedTarget = stAttach.expanded &&
                    (stAttach.cards.isNotEmpty() ||
                        stAttach.sheet != null),
                progress = 0f
            )
            staleSheetType = null
            staleSheetSinceMs = 0L
            DiagLog.log(
                DiagLog.WINDOW,
                "attached type=$type bound=$accessibilityBound " +
                    "canDrawOverlays=${Settings.canDrawOverlays(app)} " +
                    "revivalDeltaMs=" + RevivalLogic.deltaMs(
                        Prefs.revivalStampMs,
                        System.currentTimeMillis()
                    )
            )
            // Stamp consumed: later unrelated attaches must not
            // report a stale revival delta (QA minor).
            if (Prefs.revivalStampMs != 0L) Prefs.revivalStampMs = 0L
            startGatePolling(app)
            applyTouchRect(force = true)
            updateVisibility()
            return
        }
    }

    private const val TAG = "MohnishIsland"
    private const val NO_PERMISSION_RETRY_MS = 15_000L
    private const val NO_PERMISSION_LOG_MS = 30_000L

    private fun baseParams(type: Int, flags: Int): WindowManager.LayoutParams =
        WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            type, flags, PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            layoutInDisplayCutoutMode = WindowSpec.cutoutMode(Build.VERSION.SDK_INT)
            if (Build.VERSION.SDK_INT >= 30) setFitInsetsTypes(0)
            softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
        }

    private fun visualParams(type: Int) =
        baseParams(type, WindowSpec.VISUAL_COLLAPSED_FLAGS)

    private fun touchParams(type: Int): WindowManager.LayoutParams {
        val density = (appContext?.resources?.displayMetrics?.density ?: 2f)
        // v4.2.56 story surface: touch rect matches the
        // visible strip exactly (no drag margin, no offset).
        val margin = if (touchExact) 0f
        else IslandGeometry.TOUCH_MARGIN_DP
        val widthDp = pillWidthDp + margin * 2
        val heightDp = if (touchExact) pillHeightDp
        else pillHeightDp + 8f
        return baseParams(type, WindowSpec.TOUCH_FLAGS).apply {
            width = (widthDp * density).roundToInt()
            height = (heightDp * density).roundToInt()
            x = ((pillCentreXD - widthDp / 2f) * density).roundToInt()
            y = ((pillTopDp - if (touchExact) 0f else 4f) *
                density).roundToInt()
        }
    }

    @Synchronized
    private fun detachInternal() {
        pendingVisualUpdate?.let { handler.removeCallbacks(it) }
        pendingVisualUpdate = null
        textInputActive = false
        textInputReplyId = null
        textInputOwnerKey = null
        textInputDismissHandler = null
        val wm = windowManager
        try { composeView?.disposeComposition() } catch (_: Throwable) {}
        composeView = null
        touchView?.let { try { wm?.removeViewImmediate(it) } catch (_: Throwable) {
            try { wm?.removeView(it) } catch (_: Throwable) {} } }
        visualView?.let { try { wm?.removeViewImmediate(it) } catch (_: Throwable) {
            try { wm?.removeView(it) } catch (_: Throwable) {} } }
        owners?.destroy()
        windowManager = null
        visualView = null
        lastVisualVisible = null
        lastTouchVisible = null
        // No windows: touch intent resets; attach re-derives it
        // from state for the next window pair.
        touchWanted = true
        // A gesture on the dead window will never deliver
        // UP/CANCEL; never leave rect deferral stuck on.
        pillGestureActive = false
        touchRectDeferred = false
        staleSheetType = null
        staleSheetSinceMs = 0L
        touchView = null
        owners = null
        windowTypeUsed = null
    }

    fun detach() = detachInternal()

    /** React the moment the owner toggles Accessibility in Settings. */
    private fun registerAccessibilityObserver(context: Context) {
        if (accessibilityObserverRegistered) return
        accessibilityObserverRegistered = true
        try {
            val uri = Settings.Secure.getUriFor(
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
            )
            context.contentResolver.registerContentObserver(
                uri, false,
                object : android.database.ContentObserver(handler) {
                    override fun onChange(selfChange: Boolean) {
                        handler.postDelayed({
                            reconcileAccessibility()
                            if (Prefs.masterEnabled && !safeModeOn()) {
                                appContext?.let { attach(it) }
                            }
                        }, 600) // let the system finish binding first
                    }
                }
            )
        } catch (e: Exception) {
            Log.w(TAG, "accessibility observer", e)
        }
    }

    private var configCallbacksRegistered = false

    private fun startGatePolling(context: Context) {
        if (!configCallbacksRegistered) {
            configCallbacksRegistered = true
            // Instant orientation gate: rotation must hide/show now,
            // not on the 1s poller tick (v4.2.20 landscape bug).
            try {
                context.applicationContext.registerComponentCallbacks(
                    object : ComponentCallbacks {
                        override fun onConfigurationChanged(
                            newConfig: Configuration
                        ) {
                            handler.post {
                                appContext?.let { updateGate(it) }
                                refreshVisibility()
                            }
                        }
                        override fun onLowMemory() {}
                    }
                )
            } catch (e: Exception) {
                Log.w(TAG, "config callbacks", e)
            }
        }
        if (gatePoller != null) return // one watchdog only, even across re-attach
        if (!gateReceiverRegistered) {
            gateReceiverRegistered = true
            val receiver = object : BroadcastReceiver() {
                override fun onReceive(c: Context, intent: Intent) {
                    updateGate(context)
                    if (intent.action == Intent.ACTION_SCREEN_ON ||
                        intent.action == Intent.ACTION_USER_PRESENT
                    ) {
                        MediaSource.refreshNow(context)
                    }
                }
            }
            try {
                context.registerReceiver(receiver, IntentFilter().apply {
                    addAction(Intent.ACTION_SCREEN_ON)
                    addAction(Intent.ACTION_SCREEN_OFF)
                    addAction(Intent.ACTION_USER_PRESENT)
                })
            } catch (e: Exception) { Log.w(TAG, "gate receiver", e) }
        }
        val poller = object : Runnable {
            override fun run() {
                if (safeModeOn()) {
                    // Safe mode entered while running: detach
                    // and stop polling for good (attach()
                    // restarts the poller once safe clears).
                    detachInternal()
                    stopGatePolling()
                    DiagLog.log(DiagLog.WINDOW,
                        "gate poller stopped: safe mode")
                    return
                }
                try {
                    tick(context)
                } catch (t: Throwable) {
                    // One bad tick must never kill the
                    // self-heal watchdog (audit P0-4).
                    DiagLog.log(DiagLog.WINDOW,
                        "gate poller tick failed " +
                            t.javaClass.simpleName)
                }
                handler.postDelayed(this, 1000)
            }

            private fun tick(context: Context) {
                pollerTicks++
                if (Prefs.masterEnabled) {
                    // Periodic recheck: if the accessibility service
                    // connects late (or ColorOS finally rebinds it),
                    // migrate off the fallback window automatically.
                    val wasBound = accessibilityBound
                    reconcileAccessibility()
                    // Opt Fix 6: canDrawOverlays IPC only when a
                    // branch can consume it (not attached on 2032
                    // with bound accessibility).
                    val canOverlay = if (
                        accessibilityBound && visualView != null &&
                        windowTypeUsed == 2032
                    ) true else Settings.canDrawOverlays(context)
                    val preferred = WindowSpec.preferredType(
                        accessibilityBound && accessibilityContext != null,
                        canOverlay
                    )
                    val now = System.currentTimeMillis()
                    val view = visualView
                    when {
                        // No legal window type: do NOT call attach() every
                        // tick (QA log/churn loop). Clear stale refs once
                        // if a view lingers; otherwise just log throttled.
                        // The tick permission/a11y appears, preferred !=
                        // null and the branch below attaches immediately.
                        preferred == null -> {
                            if (view != null) {
                                appContext?.let { attach(it) }
                            } else if (now - lastNoWindowLogMs > NO_PERMISSION_LOG_MS) {
                                lastNoWindowLogMs = now
                                DiagLog.log(
                                    DiagLog.WINDOW,
                                    "no legal window type: bound=$accessibilityBound " +
                                        "canDrawOverlays=$canOverlay (grant Accessibility " +
                                        "or Display over other apps)"
                                )
                            }
                        }
                        // Self-heal: view gone or detached by the system
                        // (accessibility unbind) -> recreate.
                        view == null || view.parent == null ->
                            appContext?.let { attach(it) }
                        windowTypeUsed != preferred &&
                            (accessibilityBound != wasBound ||
                                now - lastUpgradeRetryMs > 5000) -> {
                            lastUpgradeRetryMs = now
                            appContext?.let { attach(it) }
                        }
                    }
                    // Crash net: keep a restart alarm armed while healthy
                    // (refreshed here, so it only fires if we actually die).
                    if (pollerTicks % 20 == 0) {
                        IslandService.armCrashNet(context)
                    }
                    // Visibility mismatch heal.
                    val stNow = IslandState.state.value
                    val expectedVisible = WindowSpec.visualShouldShow(
                        masterEnabled = stNow.masterEnabled,
                        safeMode = safeModeOn(),
                        gateHidden = stNow.gateHidden,
                        hasActivity = stNow.hasActivity,
                        shortcutsArmed = Prefs.singleTapEnabled ||
                            Prefs.longPressEnabled,
                        glowActive = false,
                        idleArmed = Prefs.idlePillEnabled ||
                            Prefs.pikuPetEnabled)
                    val actualVisible = visualView?.visibility == View.VISIBLE
                    if (visualView != null && expectedVisible != actualVisible) {
                        updateVisibility()
                    }
                }
                // Invariant repair + pill-touch heal (audit
                // items 2+4): stale expanded/sheet state is
                // repaired, then a collapsed pill whose touch
                // rect is still wanted-off is re-enabled. This
                // bounds any touch-dead state to one poller tick
                // instead of "until the next state change".
                repairStateInvariants()
                val stHeal = IslandState.state.value
                if (PillTapLogic.healTouchNeeded(
                        stHeal.expanded, stHeal.sheet == null,
                        stHeal.replyCardId == null,
                        textInputActive, touchWanted)
                ) {
                    DiagLog.log(DiagLog.WINDOW,
                        "pillTapDiag poller-heal touchWanted=false->true " +
                            "expanded=${stHeal.expanded} " +
                            "sheet=${stHeal.sheet} " +
                            "cards=${stHeal.cards.size}")
                    setTouchEnabled(true, reason = "poller-heal")
                }
                // Touch watchdog: collapsed/idle => visual window MUST be
                // FLAG_NOT_TOUCHABLE; never block the user's phone.
                val st = IslandState.state.value
                if (!st.expanded && st.sheet == null && st.replyCardId == null &&
                    !textInputActive &&
                    lastVisualFlags != -1 &&
                    lastVisualFlags and WindowSpec.FLAG_NOT_TOUCHABLE == 0
                ) {
                    Log.w(TAG, "touch watchdog: forcing visual window not-touchable")
                    updateVisualWindow(expandedIn = false, progress = 0f, replying = false)
                }
                expandedWatchdogTick()
                // Opt Fix 6: screen-off + already gate-hidden ->
                // skip gate/visibility work until SCREEN_ON (the
                // receiver forces updateGate). Tick cadence and
                // heal branches above are untouched.
                val pm = cachedPowerManager(context)
                val screenOn = pm?.isInteractive ?: true
                if (screenOn || !IslandState.state.value.gateHidden) {
                    updateGate(context)
                }
            }
        }
        gatePoller = poller
        handler.post(poller)
    }

    @Volatile private var powerManager: PowerManager? = null
    @Volatile private var keyguardManager: KeyguardManager? = null
    private var lastCalibrationProfile: String? = null
    private var lastCalibrationEnabled: Boolean = true
    private var lastCalibrationTick: Int = -1

    private fun cachedPowerManager(context: Context): PowerManager? {
        if (powerManager == null) {
            powerManager = context.getSystemService(
                PowerManager::class.java
            )
        }
        return powerManager
    }

    /**
     * Invariant repair (audit item 4), poller-driven (main):
     * expanded with no cards/sheet collapses; a sheet whose card
     * has been absent past the grace window is cleared (stack
     * stays expanded if other cards remain, else collapses).
     * Structure-only diag: types/counts, never content.
     */
    private fun repairStateInvariants() {
        val st = IslandState.state.value
        val sheet = st.sheet
        val sheetCardPresent = sheet != null &&
            st.cards.any { it.type == sheet }
        val now = android.os.SystemClock.elapsedRealtime()
        val absentForMs = if (sheet != null && !sheetCardPresent) {
            if (staleSheetType != sheet) {
                staleSheetType = sheet
                staleSheetSinceMs = now
            }
            now - staleSheetSinceMs
        } else {
            staleSheetType = null
            staleSheetSinceMs = 0L
            0L
        }
        when (PillTapLogic.invariantRepair(
            expanded = st.expanded,
            cardCount = st.cards.size,
            sheetPresent = sheet != null,
            sheetCardPresent = sheetCardPresent,
            textInputActive = textInputActive,
            sheetAbsentForMs = absentForMs
        )) {
            PillTapLogic.InvariantRepair.NONE -> Unit
            PillTapLogic.InvariantRepair.COLLAPSE_EXPANDED -> {
                DiagLog.log(DiagLog.WINDOW,
                    "pillTapDiag invariant-repair collapse-expanded " +
                        "cards=0 sheet=null reply=${st.replyCardId != null}")
                IslandState.setExpanded(false)
            }
            PillTapLogic.InvariantRepair.CLEAR_STALE_SHEET -> {
                DiagLog.log(DiagLog.WINDOW,
                    "pillTapDiag invariant-repair clear-stale-sheet " +
                        "sheet=$sheet cards=${st.cards.size} " +
                        "absentMs=$absentForMs")
                staleSheetType = null
                staleSheetSinceMs = 0L
                IslandState.clearStaleSheet()
            }
        }
    }

    /**
     * Expanded/sheet rescue timeout (audit-v446 §3): the
     * fullscreen touch-modal window previously had NO
     * exit if composition froze while expanded. Any real
     * touch/key on the visual or pill window, and any
     * expanded/sheet/reply transition, resets the clock.
     * Toolbox with unsaved work first gets its Save popup
     * (ToolboxCloseGuard); if it is still open at the
     * next deadline the collapse is forced — the phone
     * must always come back.
     */
    private fun expandedWatchdogTick() {
        val st = IslandState.state.value
        val expandedOrSheet = st.expanded || st.sheet != null ||
            st.replyCardId != null
        if (!expandedOrSheet && !textInputActive) {
            watchdogSignature = null
            watchdogGuardFired = false
            return
        }
        // v4.2.64: QR display is persistent until outside
        // tap — scanning can take over 30s with no touch.
        if (st.currentType == CardType.MYQR &&
            st.sheet == null && !textInputActive
        ) {
            watchdogSignature = null
            watchdogGuardFired = false
            return
        }
        val sig = "${st.expanded}|${st.sheet}|${st.replyCardId}|" +
            "$textInputActive"
        val now = android.os.SystemClock.elapsedRealtime()
        if (sig != watchdogSignature) {
            watchdogSignature = sig
            lastExpandedInteractionMs = now
            watchdogGuardFired = false
            return
        }
        if (!WindowSpec.expandedWatchdogDue(
                expandedOrSheet, textInputActive,
                lastExpandedInteractionMs, now)
        ) return
        DiagLog.log(DiagLog.WINDOW,
            "expanded watchdog: collapsing sheet=${st.sheet} " +
                "textInput=$textInputActive " +
                "guardFired=$watchdogGuardFired")
        if (textInputActive || st.replyCardId != null) {
            requestTextInputDismiss("expanded-watchdog")
        }
        when {
            st.sheet == CardType.TOOLBOX && !watchdogGuardFired -> {
                watchdogGuardFired = true
                // Fresh deadline for the Save popup; a
                // second expiry forces the close below.
                lastExpandedInteractionMs = now
                ToolboxCloseGuard.requestClose {
                    ToolboxHub.close()
                }
            }
            st.sheet == CardType.TOOLBOX -> {
                watchdogGuardFired = false
                if (ToolboxCloseGuard.pending.value != null) {
                    ToolboxCloseGuard.discardOrYes()
                } else {
                    ToolboxHub.close()
                }
            }
            st.sheet != null -> IslandState.collapseSheet()
            else -> IslandState.setExpanded(false)
        }
        // Flags/dim back to collapsed now, not next morph —
        // unless the Toolbox Save popup is pending in this
        // window (audit item 5): forcing NOT_TOUCHABLE here
        // made the popup itself dead for up to a full extra
        // watchdog period. The popup's own close/discard path
        // collapses the sheet, and the next expiry forces.
        if (PillTapLogic.watchdogForceVisualAllowed(
                ToolboxCloseGuard.pending.value != null)
        ) {
            updateVisualWindow(
                expandedIn = false, progress = 0f, replying = false)
        } else {
            DiagLog.log(DiagLog.WINDOW,
                "expanded watchdog: visual force skipped, " +
                    "toolbox guard pending")
        }
        updateVisibility()
    }

    private fun updateGate(context: Context) {
        val pm = cachedPowerManager(context)
        if (keyguardManager == null) {
            keyguardManager = context.getSystemService(
                KeyguardManager::class.java
            )
        }
        val km = keyguardManager
        val screenOn = pm?.isInteractive ?: true
        val locked = km?.isKeyguardLocked ?: false
        val config = context.resources.configuration
        val profile = OrientationGate.profile(
            landscape = config.orientation ==
                Configuration.ORIENTATION_LANDSCAPE,
            smallestWidthDp = config.smallestScreenWidthDp
        )
        // Calibration read cached per profile; calibrationTick
        // (bumped on every settings change) invalidates.
        val tick = IslandState.state.value.calibrationTick
        if (profile != lastCalibrationProfile ||
            tick != lastCalibrationTick
        ) {
            lastCalibrationProfile = profile
            lastCalibrationTick = tick
            lastCalibrationEnabled = Prefs.calibration(profile).enabled
        }
        val orientationHidden = OrientationGate.hidden(
            lastCalibrationEnabled
        )
        val dndOn = try {
            val nm = context.getSystemService(
                android.app.NotificationManager::class.java)
            nm != null && nm.currentInterruptionFilter !=
                android.app.NotificationManager.INTERRUPTION_FILTER_ALL &&
                nm.currentInterruptionFilter !=
                android.app.NotificationManager.INTERRUPTION_FILTER_UNKNOWN
        } catch (e: Exception) { false }
        val perAppHidden = PerAppGateLogic.hidden(
            foregroundPkg = foregroundPkg,
            ownPkg = context.packageName,
            hiddenApps = Prefs.hiddenApps,
            hideFullscreen = Prefs.hideInFullscreen,
            isFullscreen = foregroundFullscreen,
            isGame = foregroundGame,
            respectDnd = Prefs.respectDnd,
            dndOn = dndOn,
            hasCallCard = IslandState.state.value.cards.any {
                it.extra["call"] == "true"
            }
        )
        val hidden = !screenOn || (locked && !Prefs.showOnLockScreen) ||
            panelGateActive() || orientationHidden || perAppHidden
        IslandState.setGateHidden(hidden)
        updateVisibility()
    }

    private fun updateVisibility() {
        // Main-confined (audit item 3): visibility bookkeeping
        // (lastVisualVisible/exit hold) raced when state changes
        // arrived off-main. Off-main callers queue one coalesced
        // run that reads the latest state on the main thread.
        if (Looper.myLooper() != Looper.getMainLooper()) {
            if (!visibilityPostPending) {
                visibilityPostPending = true
                handler.post {
                    visibilityPostPending = false
                    updateVisibility()
                }
            }
            return
        }
        visibilityPostPending = false
        val visual = visualView ?: return
        val touch = touchView
        val s = IslandState.state.value
        val shortcutsArmed = Prefs.singleTapEnabled || Prefs.longPressEnabled
        val glowActive = s.glowSummonAtMs > 0L &&
            android.os.SystemClock.elapsedRealtime() - s.glowSummonAtMs <
                FourFingerLogic.GLOW_TOTAL_MS + 200
        val safe = safeModeOn()
        val desired = WindowSpec.visualShouldShow(
            masterEnabled = s.masterEnabled,
            safeMode = safe,
            gateHidden = s.gateHidden,
            hasActivity = s.hasActivity,
            shortcutsArmed = shortcutsArmed,
            glowActive = glowActive,
            idleArmed = Prefs.idlePillEnabled || Prefs.pikuPetEnabled)
        val now = System.currentTimeMillis()
        if (desired && s.hasActivity) wasVisibleWithActivity = true
        if (!desired && wasVisibleWithActivity && !s.gateHidden &&
            s.masterEnabled && !safe) {
            // Last pill leaving / master off: hold the window for
            // the shrink, then re-check. Touch dies immediately.
            wasVisibleWithActivity = false
            exitHoldUntilMs = now + 340L
            handler.postDelayed({ updateVisibility() }, 360L)
        }
        if (s.gateHidden || safe || !s.masterEnabled) {
            // Master off / safe / gate-hidden: GONE now,
            // no exit-hold shrink keeping a fullscreen
            // window alive (audit-v446).
            wasVisibleWithActivity = false
            exitHoldUntilMs = 0L
        }
        val visible = !captureHidden && !senseHidden &&
            (desired || (!s.gateHidden && !safe &&
                s.masterEnabled && now < exitHoldUntilMs))
        val touchVisible = !captureHidden && !senseHidden &&
            desired && touchWanted
        // Opt Fix 6: post only on change (was 86,400 no-op
        // posts/day). Exit-hold changes `visible`, so it posts.
        if (visible == lastVisualVisible &&
            touchVisible == lastTouchVisible
        ) return
        lastVisualVisible = visible
        lastTouchVisible = touchVisible
        handler.post {
            // Identity-guarded (audit item 3): a visibility post
            // queued for a previous window pair must never GONE
            // the freshly recreated touch window.
            if (visualView === visual) {
                visual.visibility =
                    if (visible) View.VISIBLE else View.GONE
            }
            if (touch != null && touchView === touch) {
                touch.visibility =
                    if (touchVisible) View.VISIBLE else View.GONE
            }
        }
    }

    private var lastVisualVisible: Boolean? = null
    private var lastTouchVisible: Boolean? = null

    /** Composition reports pill geometry; touch window follows (change-checked). */
    fun updateTouchGeometry(
        centreXD: Float, topDp: Float, widthDp: Float,
        heightDp: Float, exact: Boolean = false
    ) {
        pillCentreXD = centreXD
        pillTopDp = topDp
        pillWidthDp = widthDp
        pillHeightDp = heightDp
        touchExact = exact
        applyTouchRect(force = false)
    }

    private fun applyTouchRect(force: Boolean) {
        val touch = touchView ?: return
        val wm = windowManager ?: return
        val type = windowTypeUsed ?: return
        val params = touchParams(type)
        val rect = intArrayOf(params.x, params.y, params.width, params.height)
        if (!force && rect.contentEquals(lastTouchRect)) return
        // Mid-gesture relayout cancels the touch stream
        // (2026-12-27 cancel diag). Defer: geometry fields
        // already hold the latest values, and
        // notePillGestureEnded re-derives the rect then.
        // lastTouchRect is left stale on purpose so the
        // flush is not change-checked away.
        if (PillTapLogic.deferTouchRect(pillGestureActive, force)) {
            touchRectDeferred = true
            return
        }
        lastTouchRect = rect
        handler.post {
            // A DOWN may have landed between this post and
            // its run; re-check before relayouting the
            // window under the finger.
            if (PillTapLogic.deferTouchRect(pillGestureActive, force)) {
                touchRectDeferred = true
                lastTouchRect = IntArray(4) { Int.MIN_VALUE }
                return@post
            }
            try {
                if (touchView === touch && touch.parent != null) {
                    wm.updateViewLayout(touch, params)
                }
            } catch (e: Exception) {
                Log.e(TAG, "touch updateViewLayout failed", e)
            }
        }
    }

    /**
     * Pill touch-rect intent. Main-confined (audit item 3);
     * flips are diag-logged structure-only (audit item 6) so a
     * dead pill can be traced to the exact flip that killed it.
     * [progress] is the caller's raw morph progress, bucketed
     * for the log; it never feeds the decision here.
     */
    fun setTouchEnabled(
        enabled: Boolean,
        reason: String = "",
        progress: Float? = null
    ) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            handler.post { setTouchEnabled(enabled, reason, progress) }
            return
        }
        if (touchWanted == enabled) return
        touchWanted = enabled
        val st = IslandState.state.value
        DiagLog.log(DiagLog.WINDOW,
            "pillTapDiag touchEnabled=$enabled reason=$reason " +
                "expanded=${st.expanded} sheet=${st.sheet} " +
                "cards=${st.cards.size} " +
                "reply=${st.replyCardId != null} " +
                "progressBucket=" +
                (progress?.let { PillTapLogic.progressBucket(it) }
                    ?.toString() ?: "na"))
        updateVisibility()
    }

    /**
     * Deterministic text-input flag flip. Called synchronously
     * from the field's tap / onFocusChanged (main thread), this
     * applies 262 (focusable expanded) or restores 270/280 via
     * updateViewLayout NOW — no recomposition, snapshotFlow or
     * coalesced handler post in between for requestFocus/show()
     * to race. Flag values are the unchanged spec set.
     *
     * [replyId] is the IslandState replyCardId ("toolbox" for
     * HUD fields, the card id for inline reply); [ownerKey]
     * distinguishes holder instances sharing one replyId, so a
     * disposing HUD can never tear down its successor's keyboard.
     * Returns the flags applied (or targeted, pre-attach).
     */
    fun setTextInputActive(
        active: Boolean,
        replyId: String? = null,
        ownerKey: String? = replyId,
        reason: String = ""
    ): Int {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            handler.post {
                setTextInputActive(active, replyId, ownerKey, reason)
            }
            return lastVisualFlags
        }
        val prevFlags = lastVisualFlags
        if (active) {
            noteExpandedInteraction()
            textInputActive = true
            textInputReplyId = replyId
            textInputOwnerKey = ownerKey
            if (replyId != null &&
                IslandState.state.value.replyCardId != replyId
            ) {
                IslandState.setReplyCard(replyId)
            }
            val flags = applyVisualWindow(
                expandedIn = true, progress = 1f,
                replying = true, immediate = true)
            DiagLog.log(
                DiagLog.WINDOW,
                "textInput active=true reason=$reason " +
                    "reply=${DiagLog.idHash(replyId)} " +
                    "flags=$prevFlags->$flags " +
                    "imeBottom=${imeBottomPx()}")
            return flags
        }
        // Stale holder (a successor field already owns the
        // keyboard): its dispose/focus-loss must not restore
        // flags or hide the successor's IME.
        if (ownerKey != null && textInputActive &&
            textInputOwnerKey != null &&
            ownerKey != textInputOwnerKey
        ) {
            DiagLog.log(
                DiagLog.WINDOW,
                "textInput dismiss ignored stale owner " +
                    "reason=$reason flags=$prevFlags")
            return prevFlags
        }
        val wasActive = textInputActive
        textInputActive = false
        textInputReplyId = null
        textInputOwnerKey = null
        textInputDismissHandler = null
        hideKeyboard()
        visualView?.clearFocus()
        val st = IslandState.state.value
        if (st.replyCardId != null &&
            (replyId == null || st.replyCardId == replyId)
        ) {
            IslandState.setReplyCard(null)
        }
        val now = IslandState.state.value
        val expandedOrSheet = now.expanded || now.sheet != null
        val flags = applyVisualWindow(
            expandedIn = expandedOrSheet,
            progress = if (expandedOrSheet) 1f else 0f,
            replying = false, immediate = true)
        if (wasActive || prevFlags != flags) {
            DiagLog.log(
                DiagLog.WINDOW,
                "textInput active=false reason=$reason " +
                    "reply=${DiagLog.idHash(replyId)} " +
                    "flags=$prevFlags->$flags " +
                    "imeBottom=${imeBottomPx()}")
        }
        return flags
    }

    /** Holder registers its Compose clean-dismiss while active. */
    fun registerTextInputDismissHandler(
        ownerKey: String, handler: (String) -> Unit
    ) {
        if (textInputOwnerKey == ownerKey) {
            textInputDismissHandler = handler
        }
    }

    fun unregisterTextInputDismissHandler(ownerKey: String) {
        if (textInputOwnerKey == ownerKey) {
            textInputDismissHandler = null
        }
    }

    fun isTextInputOwner(ownerKey: String): Boolean =
        textInputActive && textInputOwnerKey == ownerKey

    /**
     * External clean dismiss (toolbox close, back-to-grid, back
     * key): route through the holder so it hides the keyboard
     * and clears Compose focus, then restores flags/replyCard.
     * With no holder composed, restore directly — never leave a
     * focusable window or a stuck replyCard behind.
     */
    fun requestTextInputDismiss(reason: String) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            handler.post { requestTextInputDismiss(reason) }
            return
        }
        val handler = textInputDismissHandler
        if (handler != null && textInputActive) {
            handler(reason)
        } else if (textInputActive ||
            IslandState.state.value.replyCardId != null
        ) {
            setTextInputActive(
                false, IslandState.state.value.replyCardId,
                textInputOwnerKey, reason)
        }
    }

    /**
     * Hardware/gesture back reaching the window (IME already
     * down but field still focused). While the IME is up it
     * consumes back itself; the holder sees the inset fall and
     * dismisses from there. Both paths land in the same clean
     * dismiss.
     */
    internal fun handleTextInputBackKey(event: KeyEvent): Boolean {
        if (!textInputActive ||
            event.keyCode != KeyEvent.KEYCODE_BACK
        ) return false
        if (event.action == KeyEvent.ACTION_UP) {
            requestTextInputDismiss("back")
        }
        return true
    }

    /** Current IME inset bottom (px), 0 when keyboard is down. */
    fun imeBottomPx(): Int {
        if (Build.VERSION.SDK_INT < 30) return 0
        val insets = try {
            visualView?.rootWindowInsets
        } catch (e: Exception) { null } ?: return 0
        return try {
            insets.getInsets(
                android.view.WindowInsets.Type.ime()).bottom
        } catch (e: Exception) { 0 }
    }

    private fun hideKeyboard() {
        val view = visualView ?: return
        val token = view.windowToken ?: return
        try {
            val imm = (appContext ?: view.context)
                .getSystemService(InputMethodManager::class.java)
            val hidden = imm?.hideSoftInputFromWindow(token, 0)
            DiagLog.log(
                DiagLog.WINDOW,
                "textInput hideKeyboard result=$hidden")
        } catch (e: Exception) {
            DiagLog.log(
                DiagLog.WINDOW,
                "textInput hideKeyboard failed " +
                    e.javaClass.simpleName)
        }
    }

    /**
     * Expanded/collapsed visual-window state. Coalesced: at most one
     * pending runnable, quantised dim/blur, skipped when unchanged.
     */
    fun updateVisualWindow(expandedIn: Boolean, progress: Float, replying: Boolean) {
        applyVisualWindow(expandedIn, progress, replying, immediate = false)
    }

    private fun applyVisualWindow(
        expandedIn: Boolean,
        progress: Float,
        replying: Boolean,
        immediate: Boolean
    ): Int {
        val st = IslandState.state.value
        // P0 failsafe (owner: whole-screen touch died after stopping a
        // screen recording): the MATCH_PARENT visual window may be
        // touchable ONLY while state is truly expanded/sheet/replying.
        // A stuck morph progress must never keep it touchable.
        // Active text input is itself proof of expansion intent,
        // and morph frames must never flip it back to 270.
        val expanded = (expandedIn || textInputActive) &&
            (st.expanded || st.sheet != null ||
                st.replyCardId != null ||
                (textInputActive && expandedIn))
        val q = MorphMath.quantiseProgress(progress)
        val flags = WindowSpec.textInputFlags(
            active = (textInputActive || replying) && expanded,
            expandedOrSheet = expanded,
            progress = q,
            sdk = Build.VERSION.SDK_INT)
        // Dim/blur quantised to 0.1 steps: at most ~10
        // updateViewLayout calls per morph instead of ~100
        // (spec jank fix); the in-window scrim carries the
        // smooth part, flags still flip on first progress.
        val qWindow = (q * 10f).roundToInt() / 10f
        val dim = WindowSpec.dimAmount(expanded, qWindow)
        val blur = if (expanded &&
            Build.VERSION.SDK_INT >= 31
        ) {
            val density = appContext?.resources
                ?.displayMetrics?.density ?: 2f
            (density * 16 * qWindow).toInt()
        } else 0
        if (!immediate && flags == lastVisualFlags &&
            dim == lastVisualDim && blur == lastVisualBlur
        ) return flags
        lastVisualFlags = flags
        lastVisualDim = dim
        lastVisualBlur = blur
        pendingVisualUpdate?.let { handler.removeCallbacks(it) }
        pendingVisualUpdate = null
        val visual = visualView ?: return flags
        val wm = windowManager ?: return flags
        val update = Runnable {
            // Identity-guarded (audit item 3): a coalesced post
            // for a previous visual window must not mutate or,
            // on failure, detach/recreate its successor.
            if (visualView !== visual) return@Runnable
            val params = visual.layoutParams
                as? WindowManager.LayoutParams ?: return@Runnable
            params.flags = flags
            params.dimAmount = dim.coerceIn(
                0f, WindowSpec.MAX_DIM_AMOUNT)
            if (Build.VERSION.SDK_INT >= 31) {
                params.blurBehindRadius = blur
            }
            try {
                if (visual.parent != null) {
                    wm.updateViewLayout(visual, params)
                }
            } catch (e: Exception) {
                DiagLog.log(
                    DiagLog.WINDOW,
                    "visual updateViewLayout failed " +
                        "${e.javaClass.simpleName}; re-attaching"
                )
                detachInternal()
                appContext?.let { attach(it, forceRecreate = true) }
            }
        }
        if (immediate) {
            // Deterministic flip: layout params change before
            // requestFocus/show() run, not a handler turn later.
            update.run()
        } else {
            pendingVisualUpdate = update
            handler.post(update)
        }
        return flags
    }

    internal fun pillWidthPx(): Float {
        val density = appContext?.resources?.displayMetrics?.density ?: 2f
        return pillWidthDp * density
    }

    internal fun pillBoundsInTouchWindow(): FloatArray {
        // left, top, right, bottom (px) of the pill inside the touch window
        val density = appContext?.resources?.displayMetrics?.density ?: 2f
        if (touchExact) return floatArrayOf(
            0f, 0f, pillWidthDp * density, pillHeightDp * density
        )
        val marginPx = IslandGeometry.TOUCH_MARGIN_DP * density
        return floatArrayOf(
            marginPx, 4f * density,
            marginPx + pillWidthDp * density, (4f + pillHeightDp) * density
        )
    }
}

/**
 * Visual window root that sees back before Compose focus
 * does, so a focused field with the IME already down still
 * dismisses cleanly instead of leaking the key underneath.
 */
private class TextInputFrameLayout(
    context: Context
) : FrameLayout(context) {
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        OverlayController.noteExpandedInteraction()
        if (OverlayController.handleTextInputBackKey(event)) {
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    override fun dispatchTouchEvent(
        event: MotionEvent
    ): Boolean {
        // Any touch on the expanded window is proof the
        // user is interacting: reset the rescue watchdog.
        OverlayController.noteExpandedInteraction()
        return super.dispatchTouchEvent(event)
    }
}

/** Plain-View pill touch rect feeding the unified gesture machine. */
private class PillTouchView(context: Context) : View(context) {
    private val handler = Handler(Looper.getMainLooper())
    private var lastX = 0f
    private var lastY = 0f
    private var lastMoveX = 0f
    private var lastMoveTimeMs = 0L
    private var velocityPxPerSec = 0f
    private var springAnimator: ValueAnimator? = null
    // Press bookkeeping for ACTION_CANCEL salvage: the
    // reducer's state is private and the cancel event's
    // coords are unreliable, so track the press here.
    private var gestureDown = false
    private var downX = 0f
    private var downY = 0f
    private var downTimeMs = 0L
    private var maxDistPx = 0f
    private var longPressFired = false

    // Audit item 9: 12dp rejected taps with ordinary
    // vertical finger drift on the 41dp pill, silently.
    // 18dp stays well inside the pill; horizontal swipe
    // detection (slop + dominance) is unchanged.
    private val tapMovePx = 18f * resources.displayMetrics.density

    private val reducer = PillGestureReducer(
        pillWidthPx = { OverlayController.pillWidthPx() },
        touchSlopPx = android.view.ViewConfiguration.get(context).scaledTouchSlop.toFloat(),
        tapMovePx = tapMovePx
    )

    private val longPressRunnable = Runnable {
        dispatch(reducer.onLongPressTimeout(lastX, lastY), "longpress")
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            OverlayController.noteExpandedInteraction()
        }
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val b = OverlayController.pillBoundsInTouchWindow()
                val pad = 6f * resources.displayMetrics.density
                if (event.x < b[0] - pad || event.x > b[2] + pad ||
                    event.y < b[1] - pad || event.y > b[3] + pad
                ) {
                    // Structure-only diag (audit item 6): a tap
                    // that lands in the touch window but outside
                    // the pill rect was previously invisible.
                    val stDown = IslandState.state.value
                    DiagLog.log(DiagLog.WINDOW,
                        "pillTapDiag down reject outside-pill " +
                            "expanded=${stDown.expanded} " +
                            "sheet=${stDown.sheet} " +
                            "cards=${stDown.cards.size} " +
                            "capsule=${stDown.capsule != null}")
                    return false // outside the pill: not our gesture
                }
                val stDown = IslandState.state.value
                DiagLog.log(DiagLog.WINDOW,
                    "pillTapDiag down accept " +
                        "expanded=${stDown.expanded} " +
                        "sheet=${stDown.sheet} " +
                        "cards=${stDown.cards.size} " +
                        "capsule=${stDown.capsule != null}")
                springAnimator?.cancel()
                velocityPxPerSec = 0f
                lastMoveX = event.x
                lastMoveTimeMs = event.eventTime
                lastX = event.x; lastY = event.y
                gestureDown = true
                downX = event.x; downY = event.y
                downTimeMs = event.eventTime
                maxDistPx = 0f
                longPressFired = false
                OverlayController.notePillGestureStarted()
                reducer.onDown(event.x, event.y, event.eventTime)
                handler.removeCallbacks(longPressRunnable)
                handler.postDelayed(longPressRunnable, 400)
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                val dtMs = event.eventTime - lastMoveTimeMs
                if (dtMs > 0L) {
                    val instant = (event.x - lastMoveX) *
                        1000f / dtMs
                    // EMA so one jittery sample cannot fling
                    // the pill; release velocity feeds the
                    // spring-back below.
                    velocityPxPerSec = velocityPxPerSec * 0.6f +
                        instant * 0.4f
                }
                lastMoveX = event.x
                lastMoveTimeMs = event.eventTime
                lastX = event.x; lastY = event.y
                if (gestureDown) {
                    val dx = event.x - downX
                    val dy = event.y - downY
                    val dist = kotlin.math.sqrt(dx * dx + dy * dy)
                    if (dist > maxDistPx) maxDistPx = dist
                }
                dispatch(reducer.onMove(event.x, event.y))
                return true
            }
            MotionEvent.ACTION_UP -> {
                handler.removeCallbacks(longPressRunnable)
                val s = IslandState.state.value
                dispatch(
                    reducer.onUp(
                        event.x, event.y, event.eventTime,
                        cardCount = s.cards.size,
                        capsuleShowing = s.capsule != null
                    ),
                    "up"
                )
                gestureDown = false
                OverlayController.notePillGestureEnded()
                return true
            }
            MotionEvent.ACTION_OUTSIDE -> {
                // FLAG_WATCH_OUTSIDE_TOUCH + NOT_TOUCH_MODAL:
                // every touch elsewhere on the phone lands
                // here. It is NOT a cancellation — the old
                // shared branch called reducer.onCancel(),
                // killing any in-flight pill press (and
                // flooding diag with effect=None
                // source=cancel for ordinary outside taps,
                // 2026-12-27). Ignore it entirely; only log
                // the decision-worthy case, an outside touch
                // during a pill press.
                if (gestureDown) {
                    val stOut = IslandState.state.value
                    DiagLog.log(DiagLog.WINDOW,
                        "pillTapDiag outside-during-press ignored " +
                            "expanded=${stOut.expanded} " +
                            "sheet=${stOut.sheet} " +
                            "cards=${stOut.cards.size}")
                }
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                handler.removeCallbacks(longPressRunnable)
                val heldMs = event.eventTime - downTimeMs
                val dragging = reducer.isDragging
                val salvage = PillTapLogic.cancelSalvagesTap(
                    wasDown = gestureDown,
                    dragging = dragging,
                    longPressed = longPressFired,
                    heldMs = heldMs,
                    maxDistPx = maxDistPx,
                    tapMovePx = tapMovePx
                )
                val density = resources.displayMetrics.density
                dispatch(
                    reducer.onCancel(), "cancel",
                    extraDiag = "heldMs=$heldMs " +
                        "maxDistDp=${(maxDistPx / density).toInt()} " +
                        "dragging=$dragging salvage=$salvage"
                )
                gestureDown = false
                OverlayController.notePillGestureEnded()
                // Short stationary press cancelled by the
                // system (relayout/hide/takeover) was a tap:
                // expand exactly as UP would have. Dragging
                // presses dispatched SpringBack above and
                // never reach here as a tap.
                if (salvage) onPillTap(context)
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    private fun dispatch(
        effect: GestureEffect,
        source: String = "move",
        extraDiag: String = ""
    ) {
        // Structure-only diag (audit item 6): every terminal
        // reducer effect is logged; per-move drag offsets are
        // not (flood). A rejected tap now leaves a None line
        // instead of silence.
        if (effect !is GestureEffect.DragOffset && source != "move") {
            val stFx = IslandState.state.value
            DiagLog.log(DiagLog.WINDOW,
                "pillTapDiag effect=$effect source=$source " +
                    "expanded=${stFx.expanded} sheet=${stFx.sheet} " +
                    "cards=${stFx.cards.size} " +
                    "capsule=${stFx.capsule != null}" +
                    (if (extraDiag.isEmpty()) "" else " $extraDiag"))
        }
        when (effect) {
            is GestureEffect.None -> {}
            is GestureEffect.DragOffset ->
                OverlayController.dragOffsetPx.floatValue = effect.offsetPx
            is GestureEffect.Tap -> onPillTap(context)
            is GestureEffect.LongPress -> {
                longPressFired = true
                onPillLongPress(context)
            }
            is GestureEffect.Swap -> {
                // Shrink-into-cutout sequence (study §5) runs in
                // composition off the identity change; direction
                // feeds the 6dp centre shift. Drag offset returns
                // under the shrinking shell.
                if (Prefs.carouselEnabled) {
                    OverlayController.pendingSwapDirection =
                        effect.direction
                    IslandState.swapCurrent(effect.direction)
                }
                Actions.haptic(context)
                springBack(velocityPxPerSec)
            }
            is GestureEffect.SpringBack -> {
                springBack(velocityPxPerSec)
                if (effect.tapAfter) onPillTap(context)
            }
        }
    }

    private fun springBack(velocityPxPerSec: Float = 0f) {
        val from = OverlayController.dragOffsetPx.floatValue
        if (from == 0f && velocityPxPerSec == 0f) return
        springAnimator?.cancel()
        // Critically-damped, velocity-aware spring-back
        // (IslandMotion): a flick toward centre lands sooner,
        // a flick away first travels out, then settles with
        // no oscillation past centre at rest.
        val omega = IslandMotion.tokens(
            AnimPresetLogic.fromName(Prefs.animationPreset),
            reducedMotion = IslandMotion.isReducedMotion(
                try {
                    Settings.Global.getFloat(
                        context.contentResolver,
                        Settings.Global.ANIMATOR_DURATION_SCALE, 1f
                    )
                } catch (e: Exception) { 1f }
            )
        ).dragOmega
        val startMs = android.os.SystemClock.uptimeMillis()
        springAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            // 1% envelope of the critical spring; the old
            // fixed 420ms ran long past visible motion.
            duration = (6600f / omega).toLong()
                .coerceIn(180L, 450L)
            interpolator = android.view.animation.LinearInterpolator()
            addUpdateListener {
                val elapsed = android.os.SystemClock.uptimeMillis() - startMs
                OverlayController.dragOffsetPx.floatValue =
                    IslandMotion.springBackOffset(
                        from, velocityPxPerSec, elapsed, omega
                    )
            }
            start()
        }
    }
}

/** Retained pill identity for shrink/grow sequences: what is on
 *  screen may lag state by one sequence (swap/supersede/exit). */
private data class PillSnapshot(
    val id: String,
    val card: CardData?,
    val capsule: CapsuleData?
)

/** Retained Piku story surface: outlives the state flag
 *  by the shrink-to-pill (live) / exit (quick) animation,
 *  never by a preempt (that snaps in the same pass). */
private data class PikuStorySnapshot(
    val hostId: String,
    val isCapsule: Boolean,
    val label: String,
    val startedAtElapsedMs: Long,
    /** Registry alert this story belongs to; the surface
     *  renders that spec's source/geometry. */
    val alertId: String = "charging",
    /** Placement frozen at story start (selector changes
     *  mid-story never jump the shell); notch recording
     *  fallback already applied. */
    val placement: PetPlacement = PetPlacement.STORY_A
)

/**
 * Pure morph geometry (v4.2.43 smoothness): the exact formulas
 * IslandRoot used to evaluate in Composition on every morph
 * frame, extracted unchanged so layout/graphicsLayer/draw
 * lambdas can evaluate them in their own phase. No value,
 * threshold or easing changes; equivalence is unit-tested in
 * MorphGeometryTest against the pre-refactor formulas.
 */
internal object MorphGeometry {
    data class CapsuleSize(val widthDp: Float, val heightDp: Float)

    data class Frame(
        val t: Float,
        val widthDp: Float,
        val heightDp: Float,
        val topDp: Float,
        val radiusDp: Float,
        val leftDp: Float,
        val effectiveTopDp: Float,
        val contentAlpha: Float,
        val shellAlpha: Float,
        val shellTintAlpha: Float,
        val pillAlpha: Float,
        val dragScale: Float,
        val shadowElevationDp: Float
    )

    fun capsuleSize(
        widthProgress: Float,
        pillWidthDp: Float,
        pillHeightDp: Float,
        capsuleBounce: Boolean,
        appUpdated: Boolean,
        capsuleElapsedMs: Long
    ): CapsuleSize {
        // IslandMotion width: +/-3% overshoot band passes
        // through so arrival/swap-grow settle liquid past the
        // 136dp token instead of plateauing at the old 0..1
        // clamp. Resting width is still exactly the token.
        // Capsules keep the clamped width: their measured
        // bounce clock already owns the overshoot, stacking
        // both would double-bounce past the measured peak.
        val grownPillWidthDp = if (capsuleBounce) {
            PillTransitionLogic.pillWidthDp(
                widthProgress, pillWidthDp
            )
        } else {
            IslandMotion.pillWidthDp(widthProgress, pillWidthDp)
        }
        val widthDp = when {
            !capsuleBounce -> grownPillWidthDp
            appUpdated && capsuleElapsedMs <
                CapsulePolishLogic.UPDATE_APPEAR_MS ->
                CapsulePolishLogic.updateShellWidthDp(
                    capsuleElapsedMs, pillWidthDp,
                    AnimTokens.PILL_MIN_WIDTH_DP
                ) * CapsulePolishLogic.widthScale(capsuleElapsedMs)
            else -> grownPillWidthDp *
                CapsulePolishLogic.widthScale(capsuleElapsedMs)
        }
        val heightDp = if (capsuleBounce) {
            pillHeightDp *
                CapsulePolishLogic.heightScale(capsuleElapsedMs)
        } else pillHeightDp
        return CapsuleSize(widthDp, heightDp)
    }

    fun frame(
        s: Float,
        expanding: Boolean,
        capsuleWidthDp: Float,
        capsuleHeightDp: Float,
        expandedWidthDp: Float,
        expandedHeightDp: Float,
        pillTopDp: Float,
        pillHeightDp: Float,
        expandedTopDp: Float,
        centreX: Float,
        screenWidthDp: Float,
        burnOffsetDp: Float,
        centreShiftDp: Float,
        replyActive: Boolean,
        replyTopDp: Float,
        pureBlack: Boolean,
        pillContentFactor: Float,
        capsuleExitAlpha: Float,
        waistEnabled: Boolean = true,
        capsuleTopDp: Float? = null,
        capsuleRadiusDp: Float? = null
    ): Frame {
        val t = MorphMath.geometryT(s)
        // Collapse waist-jelly (spec): width squeezes toward
        // 0.72x token as the shell lands, height bumps, top
        // lifts; bump is zero at s=0 and s>=0.18 so resting
        // and expanded geometry stay exact. Expand has no
        // waist (asymmetric, Droidtools/Apple).
        val (waistFactor, heightBumpDp, topLiftDp) =
            if (!expanding && waistEnabled) {
                IslandMotion.waistJelly(s)
            } else {
                Triple(1f, 0f, 0f)
            }
        val widthDp = MorphMath.lerp(
            capsuleWidthDp, expandedWidthDp, t
        ) * waistFactor
        val heightDp = MorphMath.lerp(
            capsuleHeightDp, expandedHeightDp, t
        ) + heightBumpDp
        // Story capsule rests at expandedTop (below status/
        // cutout), never centred on the notch pill: growing
        // 41->68dp can no longer push the top off-screen.
        val topDp = MorphMath.lerp(
            capsuleTopDp
                ?: (pillTopDp - (capsuleHeightDp - pillHeightDp) / 2f),
            expandedTopDp, t
        ) + topLiftDp
        val radiusDp = MorphMath.lerp(
            capsuleRadiusDp ?: (capsuleHeightDp / 2f),
            IslandGeometry.CARD_RADIUS_DP, t
        )
        val effectiveTopDp = if (replyActive) replyTopDp else topDp
        val leftDp = if (replyActive) {
            (screenWidthDp - widthDp) / 2f
        } else {
            centreX - widthDp / 2f +
                (burnOffsetDp + centreShiftDp) *
                (1f - t.coerceIn(0f, 1f))
        }
        // Single alpha window both directions: reversing
        // mid-morph cannot pop (old windows jumped
        // 0.11<->0.57 at s=0.5).
        val contentAlpha = IslandMotion.contentAlpha(s)
        val shellAlpha = (1f - contentAlpha).coerceIn(0f, 1f)
        val shellTintAlpha = PureBlackLogic.shellTintAlpha(
            MorphMath.shellTintAlpha(s) * shellAlpha, pureBlack
        )
        val pillAlpha = MorphMath.pillAlpha(s) *
            pillContentFactor * capsuleExitAlpha *
            if (PillCutoutLogic.contentVisibleAtWidth(capsuleWidthDp)) {
                1f
            } else 0f
        return Frame(
            t = t,
            widthDp = widthDp,
            heightDp = heightDp,
            topDp = topDp,
            radiusDp = radiusDp,
            leftDp = leftDp,
            effectiveTopDp = effectiveTopDp,
            contentAlpha = contentAlpha,
            shellAlpha = shellAlpha,
            shellTintAlpha = shellTintAlpha,
            pillAlpha = pillAlpha,
            dragScale = 1f - t.coerceIn(0f, 1f),
            // No elevation shadow ever: Android spot
            // shadow offsets down-left and tints with
            // wallpaper/accent = red fringe peeking
            // behind pill (owner screenshot 2026-12-26).
            shadowElevationDp = 0f
        )
    }
}

@Composable
private fun IslandRoot() {
    val state by IslandState.state.collectAsState()
    val context = LocalContext.current
    val density = LocalDensity.current
    val view = LocalView.current

    val expandedTarget = state.expanded && (state.cards.isNotEmpty() || state.sheet != null)
    // Animation preset (v4.2.26): Smooth = v4.2.25 verbatim.
    val animPreset = remember(state.animPresetTick) {
        AnimPresetLogic.fromName(Prefs.animationPreset)
    }
    // Unified motion tokens (IslandMotion): preset + system
    // reduced-motion (animator duration scale 0) transform
    // the whole table; every animation below reads tokens.
    val motion = remember(state.animPresetTick) {
        IslandMotion.tokens(
            animPreset,
            reducedMotion = IslandMotion.isReducedMotion(
                try {
                    Settings.Global.getFloat(
                        context.contentResolver,
                        Settings.Global.ANIMATOR_DURATION_SCALE, 1f
                    )
                } catch (e: Exception) { 1f }
            )
        )
    }
    val progress = remember { Animatable(0f) }
    // Holder form so derivedStateOf/lambdas below can read the
    // current value without capturing a stale composition local.
    val expandingState = remember { mutableStateOf(false) }
    var expanding by expandingState
    // v4.2.43 phase deferral: morph progress is NOT read in
    // Composition any more. Geometry/alpha are evaluated inside
    // Modifier.layout/offset/graphicsLayer/draw lambdas (layout
    // and draw phases), and composition only observes these
    // threshold booleans, which flip once per morph crossing
    // instead of recomposing IslandRoot on every frame.
    val morphPast90 by remember {
        derivedStateOf { progress.value > 0.9f }
    }
    val morphPast99 by remember {
        derivedStateOf { progress.value > 0.99f }
    }
    val morphAt99 by remember {
        derivedStateOf { progress.value >= 0.99f }
    }
    val morphPastHalf by remember {
        derivedStateOf { progress.value > 0.5f }
    }
    val morphNearZero by remember {
        derivedStateOf { progress.value < 0.01f }
    }
    val pillLayerVisible by remember {
        derivedStateOf { progress.value < 0.3f }
    }
    val contentVisible by remember {
        derivedStateOf {
            IslandMotion.contentAlpha(progress.value) > 0.01f
        }
    }
    val shellVisible by remember {
        derivedStateOf {
            (1f - IslandMotion.contentAlpha(progress.value))
                .coerceIn(0f, 1f) > 0.01f
        }
    }
    val shellTintVisible by remember(state.pureBlackIsland) {
        derivedStateOf {
            val shellAlpha = (1f - IslandMotion.contentAlpha(
                progress.value
            )).coerceIn(0f, 1f)
            PureBlackLogic.shellTintAlpha(
                MorphMath.shellTintAlpha(progress.value) * shellAlpha,
                state.pureBlackIsland
            ) > 0.01f
        }
    }

    LaunchedEffect(expandedTarget) {
        expanding = expandedTarget
        // Liquid expand (~305ms settle, ~1.5% overshoot inside
        // the geometry clamp), collapse visibly faster with
        // no bounce. Same Animatable both ways: reversing
        // mid-morph retargets the spring keeping velocity.
        if (expandedTarget) {
            progress.animateTo(1f, motion.expand.spec())
        } else if (progress.value > 0f) {
            progress.animateTo(0f, motion.collapse.spec())
        }
    }

    val metrics = context.resources.displayMetrics
    val screenWidthDp = metrics.widthPixels / metrics.density
    val screenHeightDp = metrics.heightPixels / metrics.density
    val orientation = context.resources.configuration.orientation
    val profile = OrientationGate.profile(
        landscape = orientation == Configuration.ORIENTATION_LANDSCAPE,
        smallestWidthDp =
            context.resources.configuration.smallestScreenWidthDp
    )
    val calib = remember(state.calibrationTick, profile) { Prefs.calibration(profile) }
    val effectiveCalib = if (calib.enabled) calib else Prefs.Calibration()

    // Cutout geometry: real rects via insets listener (FIX426-
    // NOTCH §3.1) — no stale-null remember.
    var cutout by remember(profile) {
        mutableStateOf(cutoutInfo(view, context))
    }
    DisposableEffect(view, profile) {
        view.setOnApplyWindowInsetsListener { _, insets ->
            val fresh = cutoutInfo(view, context)
            if (fresh != cutout) {
                cutout = fresh
                DiagLog.log(
                    DiagLog.WINDOW,
                    "cutout src=${fresh.source} rects=" +
                        fresh.rectsDp.joinToString(",") { r ->
                            "[${r.left.toInt()},${r.top.toInt()}," +
                                "${r.right.toInt()},${r.bottom.toInt()}]dp"
                        }
                )
            }
            insets
        }
        view.requestApplyInsets()
        onDispose { view.setOnApplyWindowInsetsListener(null) }
    }
    val statusBarDp = maxOf(statusBarHeightDp(context), cutout.safeInsetTopDp)

    val current = state.currentCard
    val capsule = state.capsule
    val idle = state.cards.isEmpty() && capsule == null && state.sheet == null

    // Uniform 136dp for every pill/capsule (owner rule v4.2.2);
    // width spring now only glides calibration changes.
    val targetPillWidth = IslandGeometry.pillWidthDp(
        calibWidth = effectiveCalib.width,
        screenWidthDp = screenWidthDp
    )
    // Pill width glides on card/capsule change instead of jumping.
    // Holder form (v4.2.43): read in layout/effect/pill-child
    // phases only, never delegated-read in IslandRoot composition.
    val pillWidthState = animateFloatAsState(
        targetValue = targetPillWidth,
        // No overshoot (damping 1.0): 0.86 spring was the jiggle.
        animationSpec = motion.pillWidth.spec(0.01f),
        label = "pillWidth"
    )
    val pillHeightDp = IslandGeometry.pillHeightDp(effectiveCalib.height)
    // Pill lifecycle (study §2/§5): grow-in 300ms from the 28dp
    // cutout dot, content from 55%; disappear shrinks 200ms (never
    // instant); swipe-swap shrink -> bare hold -> grow ~580ms;
    // supersede/takeover mini shrink-grow 160/220ms. The retained
    // snapshot is what is on screen; state may already want the
    // next pill. Expanded syncs instantly (morph owns motion).
    val liveSnapshot = when {
        capsule != null -> PillSnapshot(
            "capsule:${capsule.event.name}:${capsule.postedAtElapsed}",
            null, capsule
        )
        current != null -> PillSnapshot(current.id, current, null)
        // v4.2.49 idle tier (lowest priority): time+battery
        // (default ON) / pet. Any card/capsule preempts above.
        state.masterEnabled && !state.gateHidden &&
            (Prefs.idlePillEnabled ||
                Prefs.pikuPetEnabled) ->
            PillSnapshot(
                "idle",
                CardData(
                    type = CardType.IDLE, id = "idle",
                    percent = -1, isOngoing = true,
                    extra = mapOf(
                        "pet" to Prefs.pikuPetEnabled.toString()
                    )
                ),
                null
            )
        else -> null
    }
    var displayed by remember { mutableStateOf<PillSnapshot?>(null) }
    val widthProgress = remember { Animatable(0f) }
    val pillContentFactor = remember { Animatable(0f) }
    val centreShiftDp = remember { Animatable(0f) }
    val liveId = liveSnapshot?.id
    var collapsedByMaster by remember { mutableStateOf(false) }
    LaunchedEffect(
        liveId, expandedTarget, state.masterEnabled, state.gateHidden
    ) {
        if (state.gateHidden) {
            // Screen off / lock / panel: hide now, no animation.
            displayed = null
            widthProgress.snapTo(0f)
            pillContentFactor.snapTo(0f)
            centreShiftDp.snapTo(0f)
            return@LaunchedEffect
        }
        if (!state.masterEnabled) {
            if (displayed != null) {
                // Master off (§11): collapse 220ms if expanded,
                // then pill shrink 200ms, then clear.
                if (progress.value > 0.02f) {
                    collapsedByMaster = true
                    expanding = false
                    progress.animateTo(0f, motion.collapse.spec())
                }
                kotlinx.coroutines.coroutineScope {
                    launch {
                        pillContentFactor.animateTo(
                            0f, motion.contentOut.spec()
                        )
                    }
                    widthProgress.animateTo(
                        0f, motion.pillExit.spec()
                    )
                }
                displayed = null
                centreShiftDp.snapTo(0f)
            }
            return@LaunchedEffect
        }
        // Morph in flight (collapse-then-remove): let the shell land
        // as a pill first, then run the takeover sequence.
        if (!expandedTarget && progress.value > 0.02f &&
            displayed != null && liveId != displayed?.id
        ) {
            kotlinx.coroutines.delay(
                IslandMotion.settleMs(motion.collapse) + 40L
            )
        }
        val swipeDir = OverlayController.pendingSwapDirection
        OverlayController.pendingSwapDirection = 0
        val capsuleLeaving = capsule != null &&
            state.capsulePhase == CapsulePhase.DISAPPEARING &&
            displayed == null
        val plan = if (capsuleLeaving) {
            PillTransitionLogic.Plan(PillTransitionLogic.Kind.NONE)
        } else {
            PillTransitionLogic.plan(
                displayed?.id, liveId, expandedTarget, swipeDir,
                preset = animPreset
            )
        }
        when (plan.kind) {
            PillTransitionLogic.Kind.NONE -> {
                // Resting invariant (FIX424-PILL-SIZE §5.4): heal
                // any stuck sub-token width/content/shift.
                if (PillRestingLogic.healNeeded(
                        plan.kind, widthProgress.value,
                        pillContentFactor.value, centreShiftDp.value,
                        expandedTarget, displayed != null
                    ) && state.capsulePhase != CapsulePhase.DISAPPEARING
                ) {
                    kotlinx.coroutines.coroutineScope {
                        launch {
                            pillContentFactor.animateTo(
                                1f, motion.contentIn.spec()
                            )
                        }
                        launch {
                            centreShiftDp.animateTo(
                                0f, motion.centreShift.spec()
                            )
                        }
                        widthProgress.animateTo(
                            1f, motion.arrival.spec()
                        )
                    }
                }
            }
            PillTransitionLogic.Kind.CAPSULE_CROSSFADE -> {
                // Latest wins in place (FIX424-QUICK-ALERT §2.3):
                // shell stays token width, content crossfades via
                // AnimatedContent; revive from DISAPPEARING shrink.
                displayed = liveSnapshot
                kotlinx.coroutines.coroutineScope {
                    launch {
                        pillContentFactor.animateTo(
                            1f, motion.contentIn.spec()
                        )
                    }
                    widthProgress.animateTo(
                        1f, motion.arrival.spec()
                    )
                }
                centreShiftDp.snapTo(0f)
            }
            PillTransitionLogic.Kind.SYNC_EXPANDED -> {
                val hadPill = displayed != null
                displayed = liveSnapshot
                if (hadPill) {
                    widthProgress.snapTo(1f)
                    pillContentFactor.snapTo(1f)
                    centreShiftDp.snapTo(0f)
                } else {
                    // Sheet/notification opening straight to a card
                    // from idle: shell grows from cutout width (§11).
                    // Gate return while already expanded lands full.
                    widthProgress.snapTo(progress.value.coerceIn(0f, 1f))
                    pillContentFactor.snapTo(1f)
                }
                if (collapsedByMaster) {
                    collapsedByMaster = false
                    expanding = true
                    progress.animateTo(1f, motion.expand.spec())
                }
            }
            PillTransitionLogic.Kind.GROW_IN -> {
                displayed = liveSnapshot
                // No width snap: arriving during an exit shrink
                // retargets the same spring from its current
                // width/velocity instead of teleporting to the
                // dot. Content factor snaps (new identity).
                pillContentFactor.snapTo(0f)
                kotlinx.coroutines.coroutineScope {
                    launch {
                        kotlinx.coroutines.delay(
                            motion.contentInDelayMs(
                                motion.arrival
                            ).toLong()
                        )
                        pillContentFactor.animateTo(
                            1f, motion.contentIn.spec()
                        )
                    }
                    launch {
                        centreShiftDp.animateTo(
                            0f, motion.centreShift.spec()
                        )
                    }
                    widthProgress.animateTo(
                        1f, motion.arrival.spec()
                    )
                }
            }
            PillTransitionLogic.Kind.SHRINK_EXIT -> {
                // Completed download already held for the user-set
                // display time by the listener; no extra exit hold
                // (it also delayed swipe/tap dismissal by 1.2s).
                kotlinx.coroutines.coroutineScope {
                    launch {
                        pillContentFactor.animateTo(
                            0f, motion.contentOut.spec()
                        )
                    }
                    widthProgress.animateTo(
                        0f, motion.pillExit.spec()
                    )
                }
                displayed = null
                centreShiftDp.snapTo(0f)
            }
            PillTransitionLogic.Kind.SWAP,
            PillTransitionLogic.Kind.SUPERSEDE -> {
                // Hand-over through the waist (spec: pass
                // ~108dp, never the cutout dot), phases
                // overlapped ColorOS-style: shrink starts,
                // identity crosses mid-flight, grow retargets
                // the same Animatable keeping velocity (the
                // inward motion decelerates into the jelly
                // settle). No hold, no dead phase: ~350ms
                // swap, supersede crosses sooner.
                val isSwap =
                    plan.kind == PillTransitionLogic.Kind.SWAP
                val shrink = if (isSwap) {
                    motion.swapShrink
                } else {
                    motion.supersedeShrink
                }
                val grow = if (isSwap) {
                    motion.swapGrow
                } else {
                    motion.supersedeGrow
                }
                val waist = IslandMotion.waistProgress(
                    pillWidthState.value
                )
                kotlinx.coroutines.coroutineScope {
                    launch {
                        pillContentFactor.animateTo(
                            0f, motion.contentOut.spec()
                        )
                    }
                    launch {
                        centreShiftDp.animateTo(
                            plan.centreShiftDp,
                            motion.centreShift.spec()
                        )
                    }
                    val shrinkJob = launch {
                        widthProgress.animateTo(
                            waist, shrink.spec(0.01f)
                        )
                    }
                    kotlinx.coroutines.delay(
                        if (isSwap) {
                            motion.swapCrossMs
                        } else {
                            motion.supersedeCrossMs
                        }
                    )
                    displayed = liveSnapshot
                    launch {
                        // Shell is already at the waist, so
                        // content delay is the spec floor.
                        kotlinx.coroutines.delay(
                            minOf(
                                motion.contentInDelayMs(grow), 70
                            ).toLong()
                        )
                        pillContentFactor.animateTo(
                            1f, motion.contentIn.spec()
                        )
                    }
                    launch {
                        centreShiftDp.animateTo(
                            0f, motion.centreShift.spec()
                        )
                    }
                    // Retarget mid-flight: Animatable carries
                    // current width + velocity into the grow.
                    widthProgress.animateTo(1f, grow.spec(0.01f))
                    shrinkJob.cancel()
                }
            }
        }
    }
    // Capsule shell shrink lives in the last 200ms of the exit
    // window (530ms undraw / 800ms app-update); content fades
    // over the last 150ms of the undraw (measured study).
    LaunchedEffect(state.capsulePhase) {
        if (state.capsulePhase == CapsulePhase.DISAPPEARING &&
            displayed?.capsule != null && !expandedTarget
        ) {
            val leaving = displayed
            kotlinx.coroutines.delay(
                (CapsulePreemptLogic.disappearMs(
                    leaving?.capsule?.event?.name ?: ""
                ) - IslandMotion.settleMs(motion.pillExit))
                    .coerceAtLeast(0L)
            )
            // Replaced during DISAPPEARING: never shrink the new
            // alert (FIX424-QUICK-ALERT §2.3).
            if (!PillRestingLogic.capsuleExitMayShrink(
                    displayed?.id, leaving?.id
                ) || state.capsulePhase != CapsulePhase.DISAPPEARING
            ) {
                return@LaunchedEffect
            }
            widthProgress.animateTo(0f, motion.pillExit.spec())
            if (displayed?.id == leaving?.id) displayed = null
        }
    }
    // Sheet-from-idle morph landed: pill is full width from here.
    // Threshold booleans (derivedStateOf) replace the per-frame
    // progress read; the effect still fires exactly on crossing.
    LaunchedEffect(morphPast99) {
        if (morphPast99 && displayed != null) widthProgress.snapTo(1f)
    }
    // Collapse landed on the same pill: full width + content, no
    // leftover shrink state. Guarded by was-morphing so grow-in
    // (progress == 0 throughout) is never snapped.
    var wasMorphing by remember { mutableStateOf(false) }
    LaunchedEffect(morphPastHalf, morphNearZero) {
        if (morphPastHalf) wasMorphing = true
        if (wasMorphing && morphNearZero && !expandedTarget &&
            displayed != null && displayed?.id == liveId &&
            state.masterEnabled
        ) {
            wasMorphing = false
            widthProgress.snapTo(1f)
            pillContentFactor.snapTo(1f)
        }
    }
    val shown = when {
        displayed == null -> null
        liveSnapshot != null && displayed?.id == liveId -> liveSnapshot
        else -> displayed
    }
    val shownCard = shown?.card
    val shownCapsule = shown?.capsule
    // Piku story phase (owner flow 2026-12-26): arrival
    // story strip -> shrink to collapsed 136x41 pill ->
    // tap expands the original card. Pet-off: host id is
    // always null and every branch below is inert.
    val pikuStoryHostId = state.pikuStoryCardId
        ?: state.pikuStoryCapsuleId
    val pikuStoryActive = Prefs.pikuPetEnabled &&
        !expandedTarget && pikuStoryHostId != null &&
        liveId == pikuStoryHostId &&
        !(state.pikuStoryCapsuleId != null &&
            state.capsulePhase == CapsulePhase.DISAPPEARING)
    var retainedPikuStory by remember {
        mutableStateOf<PikuStorySnapshot?>(null)
    }
    val pikuStoryGrow = remember { Animatable(0f) }
    val pikuStorySurfaceVisible by remember {
        derivedStateOf {
            retainedPikuStory != null &&
                pikuStoryGrow.value > 0.01f
        }
    }
    LaunchedEffect(
        pikuStoryHostId, expandedTarget, state.capsulePhase,
        liveId
    ) {
        if (pikuStoryActive && pikuStoryHostId != null) {
            // Safe label only: registry labelFor never
            // surfaces a message/notification title/body.
            val label = when {
                state.pikuStoryCapsuleId != null ->
                    liveSnapshot?.capsule?.text
                        ?.takeIf { it.isNotBlank() }
                        ?: liveSnapshot?.capsule?.event?.label
                        ?: ""
                liveSnapshot?.card != null -> {
                    val spec = state.pikuStoryAlertId
                        ?.let { PetStoryRegistry.spec(it) }
                        ?: PetStoryRegistry.specForCardSurface(
                            liveSnapshot.card)
                    if (spec != null) PetStoryRegistry
                        .labelFor(liveSnapshot.card, spec)
                    else ""
                }
                else -> ""
            }
            // Variant frozen at story start in state;
            // updates never swap the playing clip.
            val storyAlertId = state.pikuStoryAlertId
                ?: when {
                    state.pikuStoryCapsuleId != null ->
                        liveSnapshot?.capsule?.event?.let {
                            PetStoryRegistry.alertId(it)
                        } ?: "charging"
                    else -> liveSnapshot?.card?.let {
                        PetStoryRegistry.specForCardSurface(it)
                            ?.alertId
                    } ?: "charging"
                }
            retainedPikuStory = PikuStorySnapshot(
                hostId = pikuStoryHostId,
                isCapsule = state.pikuStoryCapsuleId != null,
                label = label,
                startedAtElapsedMs =
                    state.pikuStoryStartedAtElapsedMs,
                alertId = storyAlertId,
                placement = PetPlacementGeometry.effective(
                    Prefs.pikuPetPlacement, storyAlertId))
            if (motion.reducedMotion) {
                pikuStoryGrow.snapTo(1f)
            } else {
                pikuStoryGrow.animateTo(
                    1f,
                    spring(
                        dampingRatio =
                            PikuPetLogic.SPRING_DAMPING,
                        stiffness =
                            PikuPetLogic.SPRING_STIFFNESS))
            }
        } else if (retainedPikuStory != null) {
            val retained = retainedPikuStory!!
            val naturalLiveEnd = !retained.isCapsule &&
                !expandedTarget &&
                liveId == retained.hostId
            val naturalQuickExit = retained.isCapsule &&
                state.capsulePhase ==
                    CapsulePhase.DISAPPEARING &&
                liveId == retained.hostId
            when {
                // Story duration over: shrink strip ->
                // collapsed pill, face revealed underneath.
                naturalLiveEnd -> {
                    if (motion.reducedMotion) {
                        pikuStoryGrow.snapTo(0f)
                    } else {
                        pikuStoryGrow.animateTo(
                            0f,
                            spring(
                                dampingRatio =
                                    PikuPetLogic
                                        .SPRING_DAMPING,
                                stiffness =
                                    PikuPetLogic
                                        .SPRING_STIFFNESS))
                    }
                    if (retainedPikuStory == retained) {
                        retainedPikuStory = null
                    }
                }
                // Quick story over: shrink away with the
                // capsule exit, nothing left behind.
                naturalQuickExit -> {
                    pikuStoryGrow.animateTo(
                        0f,
                        tween(
                            CapsulePreemptLogic.disappearMs(
                                shownCapsule?.event?.name
                                    ?: "").toInt()))
                    if (retainedPikuStory == retained) {
                        retainedPikuStory = null
                    }
                }
                // Tap-expand of the story host itself:
                // keep the strip as the morph's start
                // geometry so it grows straight into the
                // original expanded card, no pop to pill.
                expandedTarget && !retained.isCapsule &&
                    liveId == retained.hostId -> {
                    kotlinx.coroutines.delay(420L)
                    pikuStoryGrow.snapTo(0f)
                    if (retainedPikuStory == retained) {
                        retainedPikuStory = null
                    }
                }
                // Preempt (OTP/call/payment/capsule), swap,
                // unplug, dismiss: instant, no shrink
                // delaying the new surface.
                else -> {
                    pikuStoryGrow.snapTo(0f)
                    retainedPikuStory = null
                }
            }
        }
    }
    // Alert colours (v4.2.62) for the shown surface: shell
    // base, arc and glow all read this one resolved value.
    val shownGroup = when {
        shownCapsule != null ->
            AlertColours.groupForCapsule(shownCapsule.event)
        shownCard != null -> AlertColours.groupForCard(shownCard)
        else -> null
    }
    val resolvedShown = rememberAlertColours(shownGroup)
    // Incoming-call breathing: width +4dp sine 1600ms, ringing only
    // (§11 sole loop-on-pill exception; stops on answer/decline
    // because the answer action leaves the card).
    val ringing = shownCard?.extra?.get("call") == "true" &&
        shownCard.actions.any {
            ActionMatch.classify(it.label, it.semanticAction) ==
                ActionMatch.Kind.ANSWER
        } && !expandedTarget
    // Opt Fix 2: infinite transition composed only while ringing
    // (it previously ran its frame clock for every activity,
    // including screen-off).
    val ringingAlpha = if (ringing && !motion.reducedMotion) {
        val breathTransition =
            androidx.compose.animation.core.rememberInfiniteTransition(
                label = "callBreath"
            )
        val breathPhase by breathTransition.animateFloat(
            initialValue = 0f, targetValue = (2 * Math.PI).toFloat(),
            animationSpec = androidx.compose.animation.core
                .infiniteRepeatable(
                    animation = tween(
                        1600,
                        easing = androidx.compose.animation.core
                            .LinearEasing
                    ),
                    repeatMode = androidx.compose.animation.core
                        .RepeatMode.Restart
                ),
            label = "breathPhase"
        )
        // Ringing emphasis is outline alpha only — pill width
        // never breathes (FIX424-PILL-SIZE §5.1, uniform token).
        0.65f + 0.35f * (0.5f + 0.5f * kotlin.math.sin(breathPhase))
    } else 1f
    // Capsule measured motion: arrival bounce (width +9.5% peak
    // ~350ms, settle 550ms, height +3%), 700ms clockwise arc,
    // 530ms counter-clockwise undraw. Clocks key on the capsule
    // identity, so capsule->capsule restarts arc + bounce.
    // Holder form (v4.2.43): elapsed clocks are read only in
    // layout/draw lambdas and effects, so capsule bounce/arc
    // frames no longer recompose IslandRoot.
    val capsuleIdentity = if (shownCapsule != null) shown?.id else null
    val capsuleElapsedMsState = remember { mutableLongStateOf(0L) }
    LaunchedEffect(capsuleIdentity) {
        capsuleElapsedMsState.longValue = 0L
        if (capsuleIdentity != null) {
            // Arc (700ms) is the longest overlay-clock consumer;
            // stop ticking once it and the bounce have landed.
            val start = withFrameMillis { it }
            while (capsuleElapsedMsState.longValue < 800L) {
                withFrameMillis {
                    capsuleElapsedMsState.longValue = it - start
                }
            }
        }
    }
    val capsuleExitElapsedMsState = remember { mutableLongStateOf(0L) }
    LaunchedEffect(state.capsulePhase, capsuleIdentity) {
        capsuleExitElapsedMsState.longValue = 0L
        if (state.capsulePhase == CapsulePhase.DISAPPEARING &&
            capsuleIdentity != null
        ) {
            val start = withFrameMillis { it }
            while (capsuleExitElapsedMsState.longValue < 1_000L) {
                withFrameMillis {
                    capsuleExitElapsedMsState.longValue = it - start
                }
            }
        }
    }
    val capsuleBounce = shownCapsule != null &&
        !expandedTarget && retainedPikuStory == null
    val pillTopDp = IslandGeometry.pillTopDp(
        cutout.centreYD, pillHeightDp, effectiveCalib.vertical, statusBarDp
    )
    val cutoutRects = when {
        cutout.rectsDp.isNotEmpty() -> cutout.rectsDp
        cutout.source == CutoutSource.NONE_CONFIRMED -> emptyList()
        else -> listOf(
            PillCutoutLogic.syntheticRect(
                screenWidthDp, cutout.safeInsetTopDp
            )
        )
    }
    // Slow-input geometry helpers. Fast inputs (pill width,
    // width progress, capsule clocks) are passed in by callers
    // running in layout/draw/effect/pill-child phases.
    fun pillLayoutFor(pillWidth: Float): PillCutoutLogic.Layout {
        val baseCentreX = IslandGeometry.pillCentreXD(
            effectiveCalib.alignment, screenWidthDp, pillWidth,
            cutout.centreXD, 0f
        )
        return PillCutoutLogic.layout(
            pillWidthDp = pillWidth,
            pillHeightDp = pillHeightDp,
            pillLeftScreenDp = baseCentreX - pillWidth / 2f,
            pillTopScreenDp = pillTopDp,
            cutoutsScreenDp = cutoutRects,
            requestedShiftDp = effectiveCalib.horizontal
        )
    }
    fun centreXFor(pillWidth: Float, capsuleWidth: Float): Float {
        val baseCentreX = IslandGeometry.pillCentreXD(
            effectiveCalib.alignment, screenWidthDp, pillWidth,
            cutout.centreXD, 0f
        )
        val clampWidthDp = maxOf(pillWidth, capsuleWidth)
        return (baseCentreX +
            pillLayoutFor(pillWidth).effectiveShiftDp)
            .coerceIn(
                clampWidthDp / 2f + 4f,
                screenWidthDp - clampWidthDp / 2f - 4f
            )
    }
    // v4.2.57 story surface active (quick capsule or live
    // preview strip, pet on): recording expanded geometry.
    fun storyCapsuleActive(): Boolean =
        Prefs.petEnabled && shownCapsule != null && !expandedTarget
    fun storyStripActive(): Boolean =
        Prefs.petEnabled && state.previewStripCardId != null
    fun storyTopDp(): Float = StoryGeometry457.topDp(
        statusBarDp, cutout.bottomDp)
    // Runtime-inset cutout width for the notch strip
    // clearance zones (0 = none confirmed).
    val cutoutWidthDp = cutoutRects
        .maxOfOrNull { it.right - it.left } ?: 0f
    /** Arrival target for a placement at current
     *  geometry inputs (read in layout/effect phases). */
    fun pikuTarget(
        placement: PetPlacement
    ): PetPlacementGeometry.Target =
        PetPlacementGeometry.target(
            placement = placement,
            screenWidthDp = screenWidthDp,
            pillWidthDp = pillWidthState.value,
            pillHeightDp = pillHeightDp,
            pillTopDp = pillTopDp,
            pillCentreXD = centreXFor(
                pillWidthState.value, pillWidthState.value),
            cutoutCentreXD = cutout.centreXD,
            storyTopDp = storyTopDp(),
            cutoutWidthDp = cutoutWidthDp)
    fun currentCapsuleSize(): MorphGeometry.CapsuleSize {
        // Piku story: lerp the live pill/capsule base
        // (grow-in, takeover waist, capsule exit all keep
        // working underneath) to the full story strip.
        // Grow 0 = exact collapsed pill; grow 1 = strip.
        if (retainedPikuStory != null) {
            val grow = pikuStoryGrow.value.coerceIn(0f, 1f)
            if (grow > 0.001f) {
                val base = MorphGeometry.capsuleSize(
                    widthProgress = widthProgress.value,
                    pillWidthDp = pillWidthState.value,
                    pillHeightDp = pillHeightDp,
                    capsuleBounce = capsuleBounce,
                    appUpdated = shownCapsule?.event ==
                        CapsuleEvent.APP_UPDATED,
                    capsuleElapsedMs =
                        capsuleElapsedMsState.longValue
                )
                val target = pikuTarget(
                    retainedPikuStory!!.placement)
                val targetW = target.widthDp
                val targetH = target.heightDp
                return MorphGeometry.CapsuleSize(
                    widthDp = base.widthDp +
                        (targetW - base.widthDp) * grow,
                    heightDp = base.heightDp +
                        (targetH - base.heightDp) * grow
                )
            }
        }
        if (storyCapsuleActive()) {
            val grow = widthProgress.value.coerceIn(0f, 1f)
            val targetW = StoryGeometry457.widthDp(screenWidthDp)
            return MorphGeometry.CapsuleSize(
                widthDp = pillWidthState.value +
                    (targetW - pillWidthState.value) * grow,
                heightDp = pillHeightDp +
                    (StoryGeometry457.HEIGHT_DP -
                        pillHeightDp) * grow
            )
        }
        return MorphGeometry.capsuleSize(
            widthProgress = widthProgress.value,
            pillWidthDp = pillWidthState.value,
            pillHeightDp = pillHeightDp,
            capsuleBounce = capsuleBounce,
            appUpdated = shownCapsule?.event ==
                CapsuleEvent.APP_UPDATED,
            capsuleElapsedMs = capsuleElapsedMsState.longValue
        )
    }
    LaunchedEffect(
        effectiveCalib.horizontal, effectiveCalib.alignment,
        screenWidthDp, cutout, pillTopDp, pillHeightDp
    ) {
        // Same clamp log as before, driven by snapshotFlow over
        // the pill-width glide instead of a composition read.
        snapshotFlow { pillLayoutFor(pillWidthState.value).clamped }
            .collect { clamped ->
                if (clamped) {
                    DiagLog.log(
                        DiagLog.WINDOW,
                        "calibClamp req=${effectiveCalib.horizontal} " +
                            "eff=${pillLayoutFor(pillWidthState.value)
                                .effectiveShiftDp}"
                    )
                }
            }
    }
    val expandedWidthDp = IslandGeometry.expandedWidthDp(screenWidthDp)
    val baseExpandedTopDp = IslandGeometry.expandedTopDp(
        effectiveCalib.expandedBelowStatus, statusBarDp, cutout.bottomDp,
        effectiveCalib.vertical, pillTopDp
    )
    // Live story strip sits at recording top exactly:
    // max(status, cutout) + 8, whatever calibration says.
    val expandedTopDp = if (storyStripActive()) storyTopDp()
    else baseExpandedTopDp
    val ordered = state.orderedCards
    // Mid-stack add/remove (study §4): a card removed by the system
    // while expanded exits 200ms instead of popping; swipe-dismissed
    // cards already played their exit and are never retained.
    var exitingCards by remember {
        mutableStateOf<List<Triple<CardData, Int, Boolean>>>(emptyList())
    }
    var prevOrdered by remember { mutableStateOf<List<CardData>>(emptyList()) }
    var prevCondensed by remember { mutableStateOf<List<Boolean>>(emptyList()) }
    val knownIds = remember { mutableSetOf<String>() }
    val prevIndexMap = remember { mutableMapOf<String, Int>() }
    // Live charging W/V poll only while expanded + charging visible.
    val hasChargingCard = ordered.any { it.type == CardType.CHARGING }
    LaunchedEffect(expandedTarget) {
        if (expandedTarget && ordered.any {
                it.type == CardType.SCREEN_RECORDING && !it.isPreview
            }
        ) {
            RecordingControlHub.refresh()
        }
    }
    LaunchedEffect(expandedTarget, hasChargingCard) {
        BatterySource.setStatsVisible(
            expandedTarget && hasChargingCard,
            if (expandedTarget) "expand" else "collapse"
        )
    }
    // Stack order (2026-12-14): shown/tapped activity full on top,
    // others below full height; condensed only beyond 3 cards or over
    // the height cap (bottom-up). Charging is never demoted just for
    // not being newest.
    val condensedFlags = StackLayout.condensedFlags(
        fullHeightsDp = ordered.map { cardHeightDp(it, condensed = false) },
        condensedHeightsDp = ordered.map { cardHeightDp(it, condensed = true) },
        capDp = screenHeightDp * StackScrollLogic.CAP_FRACTION,
        gapDp = IslandGeometry.STACK_GAP_DP
    )
    LaunchedEffect(ordered.map { it.id }, expandedTarget) {
        val prev = prevOrdered
        if (!expandedTarget) {
            exitingCards = emptyList()
        } else if (progress.value > 0.9f && prev.isNotEmpty()) {
            val nowIds = ordered.map { it.id }.toSet()
            val dismissedRecent =
                System.currentTimeMillis() - IslandState.lastDismissedAtMs < 1500L
            val removed = prev.withIndex().filter { (_, card) ->
                card.id !in nowIds &&
                    // HUD swap (toolbox->scanner): no exiting
                    // ghost — it flashed as a black shadow
                    // strip below the scanner (v4.2.34).
                    card.type != CardType.TOOLBOX &&
                    card.type != CardType.SCANNER &&
                    !(dismissedRecent && card.id == IslandState.lastDismissedId) &&
                    exitingCards.none { it.first.id == card.id }
            }.map { (index, card) ->
                Triple(
                    card, index,
                    prevCondensed.getOrElse(index) { false }
                )
            }
            if (removed.isNotEmpty()) exitingCards = exitingCards + removed
        }
        prevOrdered = ordered
        prevCondensed = condensedFlags
        knownIds.clear()
        knownIds.addAll(ordered.map { it.id })
    }
    // Display list: live cards with exiting ghosts at their old slot.
    val displayCards: List<Triple<CardData, Boolean, Boolean>> = run {
        val live = ordered.mapIndexed { index, card ->
            Triple(card, condensedFlags.getOrElse(index) { false }, false)
        }.toMutableList()
        exitingCards.sortedBy { it.second }.forEach { (card, index, cond) ->
            if (live.none { it.first.id == card.id }) {
                live.add(
                    index.coerceIn(0, live.size),
                    Triple(card, cond, true)
                )
            }
        }
        live
    }
    // Content height includes exiting ghosts + bottom pad so the
    // last card can scroll fully into view (FIX424-STACK-SCROLL).
    val soleStoryStrip = displayCards.size == 1 &&
        storyStripActive() &&
        displayCards[0].first.id == state.previewStripCardId
    val contentHeightDp = if (displayCards.isEmpty()) 155f else {
        displayCards.sumOf { (card, condensed, _) ->
            cardHeightDp(card, condensed)
        }.toFloat() +
            IslandGeometry.STACK_GAP_DP * (displayCards.size - 1) +
            // Sole story strip is exactly 88dp: no 14dp
            // black tail under the recording-size surface.
            if (soleStoryStrip) 0f
            else StackScrollLogic.CONTENT_BOTTOM_PAD_DP
    }
    val targetExpandedHeight = StackScrollLogic.viewportDp(
        contentHeightDp, screenHeightDp, expandedTopDp
    )
    val stackScrollable = StackScrollLogic.scrollable(
        contentHeightDp, targetExpandedHeight
    )
    // Hoisted scroll state: survives collapse/contentAlpha so the
    // offset is retained/clamped, fresh expand returns to top.
    val stackScrollState = rememberScrollState()
    val stackScope = rememberCoroutineScope()
    var wasExpandedForScroll by remember { mutableStateOf(false) }
    LaunchedEffect(expandedTarget) {
        if (expandedTarget && !wasExpandedForScroll) {
            stackScrollState.scrollTo(0)
            // Log after layout (audit item 7): maxValue is the
            // Int.MAX_VALUE pre-layout sentinel at expand time.
            val cardsAtExpand = ordered.size
            val contentAtExpand = contentHeightDp.toInt()
            val viewportAtExpand = targetExpandedHeight.toInt()
            kotlinx.coroutines.delay(60L)
            DiagLog.log(
                DiagLog.STATE,
                "stackScroll expand cards=$cardsAtExpand " +
                    "contentDp=$contentAtExpand " +
                    "viewportDp=$viewportAtExpand " +
                    "maxScroll=" +
                    PillTapLogic.stackMaxForDiag(
                        stackScrollState.maxValue)
            )
        }
        wasExpandedForScroll = expandedTarget
    }
    // Arriving pill while toolbox sheet open: glide stack to
    // it (toolbox preserved above, scroll back returns).
    // When it leaves, glide back to the toolbox.
    var prevSheetCardIds by remember {
        mutableStateOf<Set<String>>(emptySet())
    }
    LaunchedEffect(ordered.map { it.id }, state.sheet) {
        val ids = ordered.map { it.id }.toSet()
        if (state.sheet != null && expandedTarget) {
            val arrived = ordered.firstOrNull {
                it.type != state.sheet &&
                    it.id !in prevSheetCardIds &&
                    prevSheetCardIds.isNotEmpty()
            }
            if (arrived != null) {
                val idx = ordered.indexOf(arrived)
                val offsetDp = ordered.take(idx).sumOf {
                    cardHeightDp(it, condensed = false)
                } + IslandGeometry.STACK_GAP_DP * idx
                stackScope.launch {
                    stackScrollState.animateScrollTo(
                        with(density) { offsetDp.dp.roundToPx() },
                        motion.scrollGlide.spec()
                    )
                }
                DiagLog.log(
                    DiagLog.STATE,
                    "sheetStack arrive scrollTo idx=$idx")
            } else if (ordered.none { it.type != state.sheet } &&
                stackScrollState.value > 0
            ) {
                stackScope.launch {
                    stackScrollState.animateScrollTo(
                        0, motion.scrollGlide.spec())
                }
            }
        }
        prevSheetCardIds = ids
    }
    LaunchedEffect(stackScrollState.isScrollInProgress) {
        if (!stackScrollState.isScrollInProgress &&
            PillTapLogic.stackScrollEndLoggable(
                stackScrollState.maxValue)
        ) {
            DiagLog.log(
                DiagLog.STATE,
                "stackScroll end value=${stackScrollState.value} " +
                    "max=${stackScrollState.maxValue}"
            )
        }
    }
    // Reveal timeout: 4s untouched closes (touch tick resets).
    LaunchedEffect(state.revealedCardKey, state.revealTouchTick) {
        if (state.revealedCardKey != null) {
            kotlinx.coroutines.delay(LiveRevealLogic.TIMEOUT_MS)
            IslandState.setRevealed(null)
            DiagLog.log(DiagLog.STATE, "liveReveal close reason=timeout")
        }
    }
    LaunchedEffect(state.currentCardId, expandedTarget) {
        if (!expandedTarget) IslandState.setRevealed(null)
    }
    // Stack height animates when cards arrive/leave while expanded
    val expandedHeightState = animateFloatAsState(
        targetValue = targetExpandedHeight,
        // Add rides 260ms; remove 240ms starting 40ms after the
        // exit begins (§4). Reorder glides on the same tween.
        animationSpec = motion.stackHeight.spec(0.5f),
        label = "stackHeight"
    )

    // Burn-in drift, tweened 650ms (REA B5) instead of stepping
    var burnTick by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(Prefs.burnInEnabled) {
        while (Prefs.burnInEnabled) {
            kotlinx.coroutines.delay(60_000)
            burnTick += 1f
        }
    }
    val burnTarget = if (Prefs.burnInEnabled) {
        val level = when (Prefs.burnInLevel) {
            "Subtle" -> 1f; "Enhanced" -> 3f; else -> 2f
        }
        (kotlin.math.sin(burnTick * 1.7f) * level).toFloat()
    } else 0f
    val burnOffsetState = animateFloatAsState(
        targetValue = burnTarget,
        animationSpec = tween(
            if (motion.reducedMotion) 1 else 650,
            easing = LinearOutSlowIn
        ),
        label = "burnIn"
    )

    val replying = state.replyCardId != null
    // Inline-reply glide (§11): card glides to above the
    // keyboard instead of teleporting via imePadding.
    // v4.2.32 pin-typing freeze: reading the raw IME inset
    // here recomposed this whole root on every keyboard
    // animation frame, and each frame restarted a 300ms
    // tween, so the glide (and typing) stuttered for
    // seconds. Quantise the inset via derivedStateOf (root
    // recomposes only per 16dp step) and retarget a spring,
    // which keeps velocity instead of restarting.
    val imeInsets = WindowInsets.ime
    val imeBottomDp by remember(density, imeInsets) {
        derivedStateOf {
            val raw = with(density) {
                imeInsets.getBottom(density).toDp().value
            }
            (raw / 16f).toInt() * 16f
        }
    }
    val replyTopDp = remember { Animatable(0f) }
    val replyGlideActiveState = remember { mutableStateOf(false) }
    var replyGlideActive by replyGlideActiveState
    // Frame evaluator for layout/draw lambdas: reads every fast
    // holder at call time, so the calling phase (layout, layer
    // or draw) is invalidated per frame, never Composition.
    // Slow inputs are captured from this composition; when one
    // changes IslandRoot recomposes and new lambdas replace old.
    fun currentFrame(): MorphGeometry.Frame {
        val capsule = currentCapsuleSize()
        val pillWidth = pillWidthState.value
        val capsuleExitAlpha = if (
            shownCapsule != null &&
            state.capsulePhase == CapsulePhase.DISAPPEARING &&
            (shownCapsule.event != CapsuleEvent.APP_UPDATED ||
                Prefs.petEnabled)
        ) {
            CapsulePolishLogic.exitContentAlphaAt(
                capsuleExitElapsedMsState.longValue
            )
        } else 1f
        val story = storyCapsuleActive() ||
            storyStripActive() || pikuStorySurfaceVisible
        val grow = if (retainedPikuStory != null) {
            pikuStoryGrow.value.coerceIn(0f, 1f)
        } else widthProgress.value.coerceIn(0f, 1f)
        val pikuPlacement = retainedPikuStory?.placement
        val pikuTgt = pikuPlacement?.let { pikuTarget(it) }
        // Collapsed shell never moves: burn/shift stay.
        val driftFactor = if (pikuPlacement ==
            PetPlacement.COLLAPSED) 1f else 1f - grow
        return MorphGeometry.frame(
            s = progress.value,
            expanding = expandingState.value,
            capsuleWidthDp = capsule.widthDp,
            capsuleHeightDp = capsule.heightDp,
            expandedWidthDp = expandedWidthDp,
            expandedHeightDp = expandedHeightState.value,
            pillTopDp = pillTopDp,
            pillHeightDp = pillHeightDp,
            expandedTopDp = expandedTopDp,
            // Story surface centred: equal side margins,
            // burn-in drift never pushes an edge off-screen.
            // Piku story centre lerps pill-centre -> screen
            // centre with the grow (no jump at either end);
            // old story surfaces keep their exact centre.
            centreX = when {
                retainedPikuStory != null -> {
                    val pillCentre =
                        centreXFor(pillWidth, capsule.widthDp)
                    pillCentre +
                        ((pikuTgt?.centreXD
                            ?: screenWidthDp / 2f) -
                            pillCentre) * grow
                }
                story -> screenWidthDp / 2f
                else -> centreXFor(pillWidth, capsule.widthDp)
            },
            screenWidthDp = screenWidthDp,
            burnOffsetDp = if (retainedPikuStory != null) {
                burnOffsetState.value * driftFactor
            } else if (story) 0f
            else burnOffsetState.value,
            centreShiftDp = if (retainedPikuStory != null) {
                centreShiftDp.value * driftFactor
            } else if (story) 0f
            else centreShiftDp.value,
            replyActive = replying || replyGlideActiveState.value,
            replyTopDp = replyTopDp.value,
            pureBlack = resolvedShown.pureBlack,
            pillContentFactor = pillContentFactor.value,
            capsuleExitAlpha = capsuleExitAlpha,
            waistEnabled = !motion.reducedMotion,
            capsuleTopDp = when {
                retainedPikuStory != null ->
                    pillTopDp +
                        ((pikuTgt?.topDp ?: storyTopDp()) -
                            pillTopDp) * grow
                storyCapsuleActive() ->
                    pillTopDp + (storyTopDp() - pillTopDp) * grow
                else -> null
            },
            capsuleRadiusDp = when {
                retainedPikuStory != null -> {
                    val targetRadius = pikuTgt?.radiusDp
                        ?: PikuPetLogic.STORY_RADIUS_DP
                    pillHeightDp / 2f +
                        (targetRadius - pillHeightDp / 2f) * grow
                }
                storyCapsuleActive() ->
                    pillHeightDp / 2f +
                        (StoryGeometry457.RADIUS_DP -
                            pillHeightDp / 2f) * grow
                else -> null
            }
        )
    }
    LaunchedEffect(replying) {
        if (replying) {
            // Fresh entry starts at resting top; re-entry mid
            // dismiss-glide keeps the current position.
            if (!replyGlideActive) replyTopDp.snapTo(expandedTopDp)
            replyGlideActive = true
        } else if (replyGlideActive) {
            // Dismiss glide (reverse of the 300ms entry): glide
            // back to the resting expanded top over 260ms instead
            // of snapping. If the card is also collapsing, the
            // morph owns the motion — hand straight back to it.
            if (expandedTarget) {
                replyTopDp.animateTo(
                    expandedTopDp, motion.replyGlide.spec(0.5f)
                )
            }
            replyGlideActive = false
        }
    }
    // Frame height deliberately not a key: it changes every
    // morph frame and restarted the glide each time. The
    // spring target refreshes on inset steps / reply toggle,
    // reading the current frame height inside the effect.
    LaunchedEffect(replying, imeBottomDp) {
        if (replying) {
            // Settled target height, not the mid-animation
            // frame height (v4.2.76 half-cut HUD bug).
            val target = (screenHeightDp - imeBottomDp -
                targetExpandedHeight - 12f)
                .coerceAtLeast(expandedTopDp)
            replyTopDp.animateTo(
                target, motion.replyGlide.spec(0.5f)
            )
        }
    }
    // Touch geometry follows pill centre/width via snapshotFlow
    // (effect phase), including capsule bounce/grow centre
    // shifts, instead of recomposing on every geometry frame.
    LaunchedEffect(
        pillTopDp, pillHeightDp, effectiveCalib.alignment,
        effectiveCalib.horizontal, screenWidthDp, cutout,
        capsuleBounce, shownCapsule?.event, expandedTarget,
        state.previewStripCardId, statusBarDp,
        state.pikuStoryCardId, state.pikuStoryCapsuleId
    ) {
        // Quantised to 2dp buckets: touch-window relayout
        // follows the pill in steps, not per animation frame
        // (spec jank fix); final bucket lands on the token.
        // Story surface: touch rect = visible strip exactly.
        snapshotFlow {
            val capsule = currentCapsuleSize()
            val centre = centreXFor(
                pillWidthState.value, capsule.widthDp
            )
            fun q(v: Float) = (v * 2f).roundToInt() / 2f
            when {
                // Piku arrival: touch rect = placement
                // target exactly (collapsed = pill rect
                // with normal drag margin), so tap/swipe
                // work on the visible shell.
                pikuStoryActive -> {
                    val placement =
                        retainedPikuStory?.placement
                            ?: PetPlacementGeometry.effective(
                                Prefs.pikuPetPlacement,
                                state.pikuStoryAlertId)
                    if (placement ==
                        PetPlacement.COLLAPSED) {
                        listOf(
                            q(centre), q(pillTopDp),
                            q(pillWidthState.value),
                            q(pillHeightDp), 0f)
                    } else {
                        val t = pikuTarget(placement)
                        listOf(
                            q(t.centreXD), q(t.topDp),
                            q(t.widthDp), q(t.heightDp), 1f)
                    }
                }
                storyCapsuleActive() -> listOf(
                    q(screenWidthDp / 2f), q(storyTopDp()),
                    q(StoryGeometry457.widthDp(screenWidthDp)),
                    StoryGeometry457.HEIGHT_DP.toFloat(), 1f)
                storyStripActive() -> listOf(
                    q(screenWidthDp / 2f), q(storyTopDp()),
                    q(StoryGeometry457.widthDp(screenWidthDp)),
                    StoryGeometry457.HEIGHT_DP.toFloat(), 1f)
                else -> listOf(
                    q(centre), q(pillTopDp),
                    q(pillWidthState.value), q(pillHeightDp), 0f)
            }
        }.distinctUntilChanged().collect { g ->
            OverlayController.updateTouchGeometry(
                g[0], g[1], g[2], g[3], exact = g[4] > 0f
            )
        }
    }
    // Visual-window dim/blur follow quantised progress via
    // snapshotFlow: same quantisation and values as the old
    // LaunchedEffect(expandedTarget, quantiseProgress(s), replying),
    // without recomposing IslandRoot per quantised step.
    // Dim/blur ONLY (audit item 1): touch must never ride this
    // 5%-bucket flow — its 0 bucket spans raw progress up to
    // 0.025, past the 0.02 touch threshold, and
    // distinctUntilChanged then suppresses the re-enable.
    LaunchedEffect(expandedTarget, replying) {
        snapshotFlow {
            (progress.value.coerceIn(0f, 1f) * 20f)
                .roundToInt() / 20f
        }.distinctUntilChanged().collect { quantised ->
            OverlayController.updateVisualWindow(
                expandedIn = expandedTarget,
                progress = quantised,
                replying = replying
            )
        }
    }
    // Pill touch follows its own BOOLEAN flow (audit item 1):
    // the boolean flips exactly at the raw-progress threshold
    // crossing, so a collapse through 0.03 -> 0.024 -> 0.01 -> 0
    // always ends with touch enabled, whatever frame timing
    // the quantised dim flow happened to collect on.
    LaunchedEffect(expandedTarget) {
        snapshotFlow {
            PillTapLogic.touchEnabled(expandedTarget, progress.value)
        }.distinctUntilChanged().collect { enabled ->
            OverlayController.setTouchEnabled(
                enabled,
                reason = "morph-boolean",
                progress = progress.value
            )
        }
    }
    // Morph re-drive (audit item 4): if the expand animateTo
    // was cancelled without a target change, expandedTarget
    // stays true with progress ~0 — rendering collapsed, visual
    // window touchable, taps eaten by the outside-tap layer.
    // The keyed morph effect cannot restart (target unchanged),
    // so watch the stuck boolean and re-drive once it has
    // clearly outlived a normal expand (~305ms settle).
    LaunchedEffect(expandedTarget, state.masterEnabled, state.gateHidden) {
        if (!expandedTarget || !state.masterEnabled ||
            state.gateHidden
        ) {
            return@LaunchedEffect
        }
        snapshotFlow {
            progress.value <= PillTapLogic.PROGRESS_TOUCH_THRESHOLD
        }.distinctUntilChanged().collect { stuckLow ->
            if (!stuckLow) return@collect
            kotlinx.coroutines.delay(650L)
            val stNow = IslandState.state.value
            val stillTarget = stNow.expanded &&
                (stNow.cards.isNotEmpty() || stNow.sheet != null) &&
                stNow.masterEnabled && !stNow.gateHidden
            if (stillTarget &&
                progress.value <= PillTapLogic.PROGRESS_TOUCH_THRESHOLD
            ) {
                DiagLog.log(DiagLog.WINDOW,
                    "pillTapDiag morph-redrive expanded=true " +
                        "sheet=${stNow.sheet} " +
                        "cards=${stNow.cards.size} " +
                        "progressBucket=" +
                        PillTapLogic.progressBucket(progress.value))
                try {
                    progress.animateTo(1f, motion.expand.spec())
                } catch (e: kotlinx.coroutines.CancellationException) {
                    // Interrupted by a retarget (collapse): the
                    // collector lives on; a real effect
                    // cancellation still propagates.
                    if (!kotlinx.coroutines.currentCoroutineContext()
                            .isActive
                    ) throw e
                }
            }
        }
    }

    val shortcutsArmed = Prefs.singleTapEnabled || Prefs.longPressEnabled
    if (state.gateHidden) {
        Box(Modifier.size(1.dp))
        return
    }
    if (shown == null && state.glowSummonAtMs == 0L &&
        (!state.masterEnabled || idle ||
            (!state.hasActivity && !shortcutsArmed))
    ) {
        // Idle draws nothing; the touch window still catches
        // shortcuts. A retained exiting pill (shown != null)
        // keeps drawing until its shrink lands (§2).
        Box(Modifier.size(1.dp))
        return
    }

    // Drag affordance: content dips to 0.55 at swap threshold (§5).
    // Drag dip + threshold computed in layer phase (see pill
    // graphicsLayer); pill width is read there, not in composition.
    val dragDip: () -> Float = {
        if (expandedTarget) 1f else {
            PillTransitionLogic.dragContentAlpha(
                with(density) {
                    OverlayController.dragOffsetPx.floatValue
                        .toDp().value
                },
                maxOf(pillWidthState.value * 0.22f, 14f)
            )
        }
    }
    // Shell surface = top card's colour (§3): media artwork mid-tone,
    // charging liquid deep band, sports navy, voice brown, else card
    // bg. Collapsed pill stays pure black; tint rides shellTintAlpha.
    val topCard = ordered.firstOrNull()
    val mediaMidTone = remember(
        topCard?.artBitmap, topCard?.isPlaying, topCard?.type
    ) {
        val art = topCard?.artBitmap
        if (topCard?.type != CardType.MEDIA || art == null) {
            Tokens.MediaLayer2
        } else {
            try {
                val small = android.graphics.Bitmap
                    .createScaledBitmap(art, 12, 12, true)
                val pixels = IntArray(12 * 12)
                small.getPixels(pixels, 0, 12, 0, 0, 12, 12)
                // Neutralised: raw art mid-tone bled a
                // red shadow/glow around the pill
                // (YouTube art). Darken toward black so
                // the shell reads as clean neutral.
                androidx.compose.ui.graphics.lerp(
                    Color(
                        MediaArtLogic.bandColours(
                            pixels,
                            playing = topCard.isPlaying
                        )[1]
                    ),
                    Color.Black, 0.68f
                )
            } catch (e: Exception) {
                Tokens.MediaLayer2
            }
        }
    }
    val shellSurface = when (topCard?.type) {
        CardType.MEDIA -> mediaMidTone
        CardType.CHARGING -> Color(
            ChargingColours.bandPalette(topCard.percent).deep
        )
        CardType.SPORTS -> Tokens.CricketNavy
        CardType.VOICE -> Color(0xFF19110B)
        else -> Tokens.CardBg
    }
    Box(Modifier.fillMaxSize()) {
        // Outside-tap collapse layer (only reachable while expanded:
        // collapsed visual window is NOT_TOUCHABLE)
        if (expandedTarget) {
            // Tap-only collapse: a drag in the dim area neither
            // collapses nor scrolls (FIX424-STACK-SCROLL §2.4).
            // Reveal open: first tap closes the reveal only.
            Box(
                Modifier.fillMaxSize().pointerInput(state.revealedCardKey) {
                    detectTapGestures {
                        if (state.revealedCardKey != null) {
                            IslandState.setRevealed(null)
                            DiagLog.log(
                                DiagLog.STATE,
                                "liveReveal close reason=tapElsewhere"
                            )
                        } else if (state.sheet != null ||
                            state.currentType == CardType.TOOLBOX ||
                            state.currentType == CardType.SCANNER
                        ) {
                            // Toolbox/HUD outside tap: confirm
                            // popup, never direct close. Popup
                            // outside tap = No/stay (guard).
                            ToolboxCloseGuard.requestClose {
                                if (state.currentType ==
                                    CardType.SCANNER) {
                                    ScannerHub.close()
                                } else {
                                    OverlayController
                                        .requestTextInputDismiss(
                                            "outside-tap-close")
                                    IslandState.collapseSheet()
                                }
                            }
                        } else {
                            OverlayController
                                .requestTextInputDismiss(
                                    "outside-tap-collapse")
                            IslandState.setExpanded(false)
                        }
                    }
                }
            )
        }

        // Shell geometry in layout/layer phases only (v4.2.43):
        // offset + size are Modifier.layout/offset lambdas, and
        // shadow/clip are graphicsLayer lambdas mirroring exactly
        // what Modifier.shadow + Modifier.clip did with the same
        // elevation/shape/colours. Morph frames relayout/redraw
        // the shell without recomposing IslandRoot or the stack.
        val stackModifier = Modifier.offset {
            // Drag + frame read in layout phase only: no
            // recomposition per pointer move or morph frame
            // (v4.2.22 shake fix, extended to the morph).
            val frame = currentFrame()
            IntOffset(
                with(density) { frame.leftDp.dp.roundToPx() } +
                    (OverlayController.dragOffsetPx.floatValue *
                        frame.dragScale).toInt(),
                with(density) { frame.effectiveTopDp.dp.roundToPx() }
            )
        }
        Box(
            stackModifier
                .layout { measurable, constraints ->
                    val frame = currentFrame()
                    val wPx = frame.widthDp.dp.roundToPx().coerceIn(
                        constraints.minWidth, constraints.maxWidth
                    )
                    val hPx = frame.heightDp.dp.roundToPx().coerceIn(
                        constraints.minHeight, constraints.maxHeight
                    )
                    val placeable = measurable.measure(
                        constraints.copy(
                            minWidth = wPx, maxWidth = wPx,
                            minHeight = hPx, maxHeight = hPx
                        )
                    )
                    layout(wPx, hPx) { placeable.placeRelative(0, 0) }
                }
                .graphicsLayer {
                    val frame = currentFrame()
                    shadowElevation =
                        frame.shadowElevationDp.dp.toPx()
                    shape = RoundedCornerShape(frame.radiusDp.dp)
                    // Clean neutral shadow, never tinted
                    // by media art / accent.
                    ambientShadowColor = Color.Black
                        .copy(alpha = 0.55f)
                    spotShadowColor = Color.Black
                        .copy(alpha = 0.55f)
                }
                .graphicsLayer {
                    clip = true
                    shape = RoundedCornerShape(
                        currentFrame().radiusDp.dp
                    )
                }
            // No shell tap-consume (v4.2.2 P0 gesture stack): it sat
            // between the window and every card button. Outside-tap
            // collapse is the sibling layer; shell gaps are card
            // area, taps there reach cards/buttons directly.
        ) {
            // Morph shell: centred on the pill throughout, coloured like
            // the top card (Expressive collapse is a dark-green shrink),
            // fades out as card content fades in. No offset shell.
            if (shellVisible) {
                // Opaque black base (collapsed pill pure black,
                // charging polish untouched), then the top card's
                // surface tint inside the growing shell before any
                // text (§3). Shell itself never alpha-fades as a
                // whole; content crossfades over it.
                Box(
                    Modifier.fillMaxSize()
                        .graphicsLayer {
                            alpha = currentFrame().shellAlpha
                        }
                        // Resolved alert bg (pure black /
                        // accent / Material You); Default
                        // keeps the black pill exactly.
                        .background(resolvedShown.bg ?: Color.Black)
                )
                if (shellTintVisible && resolvedShown.isDefault) {
                    Box(
                        Modifier.fillMaxSize()
                            .graphicsLayer {
                                alpha = currentFrame().shellTintAlpha
                            }
                            .background(shellSurface)
                    )
                }
            }
            // Expanded stack content (final size, clipped by morphing shell)
            if (contentVisible && displayCards.isNotEmpty()) {
                Column(
                    Modifier
                        .layout { measurable, constraints ->
                            // Stack height glide read in layout
                            // phase: card add/remove height
                            // animation no longer recomposes root.
                            val wPx = expandedWidthDp.dp.roundToPx()
                                .coerceIn(
                                    constraints.minWidth,
                                    constraints.maxWidth
                                )
                            val hPx = expandedHeightState.value.dp
                                .roundToPx().coerceIn(
                                    constraints.minHeight,
                                    constraints.maxHeight
                                )
                            val placeable = measurable.measure(
                                constraints.copy(
                                    minWidth = wPx, maxWidth = wPx,
                                    minHeight = hPx, maxHeight = hPx
                                )
                            )
                            layout(wPx, hPx) {
                                placeable.placeRelative(0, 0)
                            }
                        }
                        .graphicsLayer {
                            alpha = currentFrame().contentAlpha
                            // Content blur matched to the
                            // alpha window (spec: incoming
                            // blur 8->0 as it lands; none
                            // under reduced motion). Layer
                            // phase only, transient morph.
                            val blurDp = if (
                                motion.reducedMotion ||
                                Build.VERSION.SDK_INT < 31
                            ) {
                                0f
                            } else {
                                IslandMotion.contentBlurDp(
                                    progress.value
                                )
                            }
                            renderEffect = if (blurDp > 0.5f) {
                                val r = blurDp.dp.toPx()
                                androidx.compose.ui.graphics
                                    .BlurEffect(
                                        r, r,
                                        androidx.compose.ui.graphics
                                            .TileMode.Decal
                                    )
                            } else {
                                null
                            }
                        }
                        .verticalScroll(
                            stackScrollState,
                            // Sheet open must not freeze stack:
                            // arriving pill stays reachable.
                            enabled = SheetStackLogic
                                .stackScrollEnabled(
                                    expandedTarget, morphAt99,
                                    state.replyCardId != null,
                                    CardDragState.dragging)
                        )
                ) {
                    displayCards.forEachIndexed { index, (card, condensed, isExiting) ->
                        key(card.id) {
                            val isNewCard = card.id !in knownIds &&
                                expandedTarget && morphPast90 && !isExiting
                            val prevIndex = prevIndexMap[card.id]
                            val indexChanged = prevIndex != null &&
                                prevIndex != index && expandedTarget &&
                                morphPast90 && !isNewCard && !isExiting
                            val enter = remember(card.id) { Animatable(0f) }
                            LaunchedEffect(expandedTarget, card.id) {
                                when {
                                    isExiting -> enter.snapTo(1f)
                                    expandedTarget && index == 0 &&
                                        !isNewCard -> enter.snapTo(1f)
                                    expandedTarget -> {
                                        // Snap only on expand
                                        // stagger (shell morph
                                        // covers it); a card
                                        // arriving mid-stack
                                        // keeps its velocity.
                                        if (!isNewCard) {
                                            enter.snapTo(0f)
                                        }
                                        kotlinx.coroutines.delay(
                                            motion.enterDelayMs(
                                                index, isNewCard
                                            )
                                        )
                                        enter.animateTo(
                                            1f,
                                            motion.cardEnter.spec()
                                        )
                                    }
                                    else -> enter.snapTo(1f)
                                }
                            }
                            // Reorder/bring-to-top glide (§4 P2): new
                            // position is laid out instantly, offset
                            // compensates and glides 260ms; top card
                            // also crossfades via enter on index 0.
                            val reorderOffsetPx =
                                remember(card.id) { Animatable(0f) }
                            LaunchedEffect(index) {
                                if (indexChanged && prevIndex != null) {
                                    val stepDp = cardHeightDp(
                                        card, condensed
                                    ) + IslandGeometry.STACK_GAP_DP
                                    reorderOffsetPx.snapTo(
                                        with(density) {
                                            ((prevIndex - index) * stepDp)
                                                .dp.toPx()
                                        }
                                    )
                                    reorderOffsetPx.animateTo(
                                        0f,
                                        motion.reorder.spec(0.5f)
                                    )
                                }
                                prevIndexMap[card.id] = index
                            }
                            // Condensed <-> full crossfade (§4 P2):
                            // alpha dip inside the height tween
                            // (duplicating the card would double
                            // slider-bounds registration).
                            val condensedAlpha =
                                remember(card.id) { Animatable(1f) }
                            var prevCondensedFlag by remember(card.id) {
                                mutableStateOf(condensed)
                            }
                            LaunchedEffect(condensed) {
                                if (prevCondensedFlag != condensed) {
                                    prevCondensedFlag = condensed
                                    condensedAlpha.snapTo(0.35f)
                                    condensedAlpha.animateTo(
                                        1f,
                                        motion.condensedFade.spec()
                                    )
                                }
                            }
                            // Mid-stack remove exit (§4 P1).
                            val exitFraction =
                                remember(card.id) { Animatable(1f) }
                            LaunchedEffect(isExiting, card.id) {
                                if (isExiting) {
                                    exitFraction.animateTo(
                                        0f, motion.cardExit.spec()
                                    )
                                    exitingCards = exitingCards.filterNot {
                                        it.first.id == card.id
                                    }
                                }
                            }
                            // Per-card morph/enter/exit values as
                            // lambdas (v4.2.43): SwipeDismissCard
                            // evaluates them in its graphicsLayer/
                            // layout phase, so card enter, exit,
                            // reorder, condensed crossfade and
                            // collapse alpha frames never recompose
                            // the stack. Formulas unchanged.
                            fun collapseA(): Float =
                                StackAnimLogic.collapseAlpha(
                                    progress.value, index,
                                    displayCards.size
                                )
                            val cardAlpha: () -> Float = {
                                when {
                                    isExiting -> exitFraction.value
                                    expandingState.value ->
                                        enter.value.coerceAtMost(1f)
                                    index == 0 -> 1f
                                    else -> collapseA()
                                } * condensedAlpha.value
                            }
                            val risePx: () -> Float = {
                                val riseDp = when {
                                    isExiting -> StackAnimLogic
                                        .collapseRiseDp(
                                            exitFraction.value
                                        )
                                    expandingState.value ->
                                        (1f - enter.value) * 18f
                                    index == 0 -> 0f
                                    else -> StackAnimLogic
                                        .collapseRiseDp(collapseA())
                                }
                                with(density) { riseDp.dp.toPx() } +
                                    reorderOffsetPx.value
                            }
                            val scaleY: () -> Float = {
                                when {
                                    isExiting -> StackAnimLogic
                                        .collapseScaleY(
                                            exitFraction.value
                                        )
                                    expandingState.value ->
                                        0.97f + 0.03f * enter.value
                                    index == 0 -> 1f
                                    else -> StackAnimLogic
                                        .collapseScaleY(collapseA())
                                }
                            }
                            val dismissMode = SwipeDismissLogic.dismissMode(
                                hasSbnKey = card.extra["sbnKey"] != null,
                                isPreview = card.isPreview,
                                typeKey = card.type.key,
                                isCall = card.extra["call"] == "true",
                                clearable = card.extra["clearable"] == "true",
                                sheetOpen = state.sheet != null,
                                replyingThisCard =
                                    state.replyCardId == card.id
                            )
                            SwipeDismissCard(
                                card = card,
                                index = index,
                                condensed = condensed,
                                cardAlpha = cardAlpha,
                                risePx = risePx,
                                scaleY = scaleY,
                                heightFraction = {
                                    if (isExiting) {
                                        exitFraction.value
                                    } else 1f
                                },
                                cardWidthDp = expandedWidthDp,
                                // v4.2.64: QR card gets NO drag
                                // modifier at all — the NONE
                                // branch still rubber-banded it,
                                // which was the shake.
                                dragEnabled = card.type !=
                                    CardType.MYQR &&
                                    SheetStackLogic.cardDragEnabled(
                                        expandedTarget, morphAt99,
                                        state.sheet != null,
                                        card.type == state.sheet,
                                        isExiting,
                                        state.replyCardId == card.id),
                                mode = dismissMode,
                                gesture = CardGestureLogic.gestureFor(
                                    typeKey = card.type.key,
                                    hasSbnKey =
                                        card.extra["sbnKey"] != null,
                                    isPreview = card.isPreview,
                                    sheetOpen = state.sheet != null,
                                    replyingThisCard =
                                        state.replyCardId == card.id,
                                    isCall = card.extra["call"] == "true",
                                    clearable =
                                        card.extra["clearable"] == "true",
                                    isOngoing = card.isOngoing,
                                    isOn = card.isOn,
                                    terminalState =
                                        CardGestureLogic.isTerminalState(
                                            card.type.key, card.percent,
                                            card.extra["failed"] == "true",
                                            card.extra["saved"] == "true",
                                            card.extra["status"] ?: ""
                                        )
                                ),
                                motion = motion,
                                isLastCard = ordered.size == 1,
                                onBringToTop = {
                                    IslandState.bringToTopId(card.id)
                                    stackScope.launch {
                                        stackScrollState.animateScrollTo(
                                            0, motion.scrollGlide.spec()
                                        )
                                    }
                                }
                            )
                        }
                    }
                    if (!soleStoryStrip) Spacer(
                        Modifier.height(
                            StackScrollLogic.CONTENT_BOTTOM_PAD_DP.dp
                        )
                    )
                }
            }
            // Scroll indicator + bottom fade (never touchable).
            // Thumb geometry/alpha read scroll state in layout/
            // layer phases (v4.2.43): scrolling no longer
            // recomposes IslandRoot per scroll frame. Only the
            // at-bottom boolean (derivedStateOf) and the
            // scroll-in-progress boolean flip composition.
            if (contentVisible && stackScrollable &&
                expandedTarget
            ) {
                val indicatorAlphaState = animateFloatAsState(
                    targetValue = if (
                        stackScrollState.isScrollInProgress
                    ) 1f else 0.55f,
                    animationSpec = motion.indicatorFade.spec(),
                    label = "scrollIndicator"
                )
                Box(
                    Modifier.align(Alignment.TopEnd)
                        .padding(end = 5.dp)
                        .layout { measurable, constraints ->
                            val indicator = StackScrollLogic.indicator(
                                contentHeightDp, targetExpandedHeight,
                                stackScrollState.value,
                                stackScrollState.maxValue
                            )
                            if (indicator == null) {
                                layout(0, 0) {}
                            } else {
                                val wPx = 3.dp.roundToPx().coerceIn(
                                    constraints.minWidth,
                                    constraints.maxWidth
                                )
                                val hPx = indicator.thumbHeightDp.dp
                                    .roundToPx().coerceIn(
                                        constraints.minHeight,
                                        constraints.maxHeight
                                    )
                                val placeable = measurable.measure(
                                    constraints.copy(
                                        minWidth = wPx, maxWidth = wPx,
                                        minHeight = hPx, maxHeight = hPx
                                    )
                                )
                                layout(wPx, hPx) {
                                    placeable.placeRelative(
                                        0,
                                        indicator.thumbTopDp.dp
                                            .roundToPx()
                                    )
                                }
                            }
                        }
                        .clip(RoundedCornerShape(1.5.dp))
                        .graphicsLayer {
                            alpha = indicatorAlphaState.value
                        }
                        .background(
                            when {
                                resolvedShown.pureBlack ->
                                    Color.White.copy(alpha = 0.18f)
                                resolvedShown.accent != null ->
                                    resolvedShown.accent!!
                                        .copy(alpha = 0.55f)
                                else ->
                                    Color.White.copy(alpha = 0.35f)
                            }
                        )
                        .clearAndSetSemantics {}
                )
                val atBottom by remember(stackScrollState) {
                    derivedStateOf {
                        // Sentinel-safe (audit item 7): the
                        // pre-layout Int.MAX_VALUE max previously
                        // read as "not at bottom" and showed a
                        // spurious bottom fade.
                        PillTapLogic.stackAtBottom(
                            stackScrollState.value,
                            stackScrollState.maxValue
                        )
                    }
                }
                if (!atBottom) {
                    Box(
                        Modifier.align(Alignment.BottomCenter)
                            .fillMaxWidth().height(24.dp)
                            .background(
                                androidx.compose.ui.graphics.Brush
                                    .verticalGradient(
                                        listOf(
                                            Color.Transparent,
                                            (resolvedShown.bg ?: if (resolvedShown.pureBlack) Color.Black else Tokens.CardBg).copy(alpha = 0.55f)
                                        )
                                    )
                            )
                            .clearAndSetSemantics {}
                    )
                }
            }
            // Pill content layer, centred at pill size inside the
            // shell; shown snapshot lags state during sequences.
            if (shown != null && pillLayerVisible) {
                // Capsule content composes from arrival (alpha
                // gates visibility) so its celebration/rotation
                // clock aligns with the shell arc + bounce.
                // Visibility is a derived boolean: composition
                // flips once at the alpha threshold, while the
                // alpha value itself rides the graphicsLayer.
                val pillContentVisible by remember(
                    shownCapsule, state.capsulePhase, expandedTarget
                ) {
                    derivedStateOf {
                        shownCapsule != null ||
                            currentFrame().pillAlpha > 0.01f
                    }
                }
                if (pillContentVisible) {
                    Box(
                        Modifier.align(Alignment.TopCenter)
                            .layout { measurable, _ ->
                                // requiredSize semantics: exact
                                // capsule size, read in layout
                                // phase from the frame holders.
                                val capsule = currentCapsuleSize()
                                val wPx = capsule.widthDp.dp
                                    .roundToPx()
                                val hPx = capsule.heightDp.dp
                                    .roundToPx()
                                val placeable = measurable.measure(
                                    androidx.compose.ui.unit.Constraints
                                        .fixed(wPx, hPx)
                                )
                                layout(wPx, hPx) {
                                    placeable.placeRelative(0, 0)
                                }
                            }
                            .graphicsLayer {
                                alpha = currentFrame().pillAlpha *
                                    dragDip()
                            }
                    ) {
                        PillContentLayer(
                            shownCard = shownCard,
                            shownCapsule = shownCapsule,
                            pillWidthState = pillWidthState,
                            widthProgress = widthProgress,
                            pillHeightDp = pillHeightDp,
                            pillTopDp = pillTopDp,
                            screenWidthDp = screenWidthDp,
                            alignment = effectiveCalib.alignment,
                            cutoutCentreXD = cutout.centreXD,
                            cutoutRects = cutoutRects,
                            horizontalShiftDp =
                                effectiveCalib.horizontal,
                            motion = motion
                        )
                        // Piku story surface at final strip
                        // geometry, clip-revealed by the
                        // morphing shell; alpha rides the
                        // grow so shrink crossfades into
                        // the collapsed pill face beneath.
                        retainedPikuStory?.let { story ->
                            val storySpec = PetStoryRegistry
                                .spec(story.alertId)
                                ?.takeIf { it.isReady }
                            val storyLabel =
                                if (!story.isCapsule &&
                                    shownCard?.id ==
                                        story.hostId &&
                                    storySpec != null
                                ) PetStoryRegistry.labelFor(
                                    shownCard, storySpec)
                                else story.label
                            // Download crate follows the
                            // real percent while strip is up.
                            val scrubFraction =
                                if (storySpec?.alertId ==
                                    "progress_indication" &&
                                    shownCard?.id ==
                                    story.hostId)
                                    shownCard.percent
                                        .coerceIn(0, 99) / 100f
                                else null
                            Box(
                                Modifier.fillMaxSize()
                                    .layout { measurable, c ->
                                        val t = pikuTarget(
                                            story.placement)
                                        val wPx = t.widthDp
                                            .dp.roundToPx()
                                        val hPx = t.heightDp
                                            .dp.roundToPx()
                                        val placeable =
                                            measurable.measure(
                                                androidx.compose
                                                    .ui.unit
                                                    .Constraints
                                                    .fixed(wPx, hPx))
                                        layout(
                                            c.maxWidth,
                                            c.maxHeight) {
                                            placeable
                                                .placeRelative(
                                                    (c.maxWidth -
                                                        wPx) / 2,
                                                    (c.maxHeight -
                                                        hPx) / 2)
                                        }
                                    }
                                    .graphicsLayer {
                                        alpha =
                                            pikuStoryGrow.value
                                                .coerceIn(0f, 1f) *
                                                if (shown?.id ==
                                                    story.hostId
                                                ) 1f else 0f
                                    }
                            ) {
                                key(
                                    story.hostId,
                                    story.startedAtElapsedMs
                                ) {
                                    PikuStorySurface(
                                        storyLabel,
                                        Modifier.fillMaxSize(),
                                        spec = storySpec
                                            ?: PetStoryRegistry
                                                .spec("charging")!!,
                                        scrubFraction =
                                            scrubFraction,
                                        placement =
                                            story.placement,
                                        albumBitmap =
                                            shownCard?.artBitmap
                                                ?: shownCard
                                                    ?.iconBitmap,
                                        cutoutWidthDp =
                                            cutoutWidthDp,
                                        cutoutDeadLeftRelDp =
                                            run {
                                                val tgt = pikuTarget(
                                                    story.placement)
                                                val rect =
                                                    cutoutRects
                                                        .minByOrNull {
                                                            kotlin.math.abs(
                                                                (it.left +
                                                                    it.right) /
                                                                    2f -
                                                                    (cutout.centreXD
                                                                        ?: 0f))
                                                        }
                                                rect?.let {
                                                    it.left -
                                                        PetPlacementGeometry
                                                            .NOTCH_CLEARANCE_DP -
                                                        (tgt.centreXD -
                                                            tgt.widthDp /
                                                                2f)
                                                }
                                            })
                                }
                            }
                        }
                    }
                }
                // Pill outline (REA addendum exact values):
                // - charging: stadium perimeter arc from top-centre
                //   clockwise, trim -> percent/100 over 550ms
                //   FastOutSlowIn, NO track on the remainder, stroke
                //   stack glow a50/5.5dp + a120/3.6dp + core 2.0dp,
                //   discrete band tint, 720ms Linear colour sweep on
                //   band change (old colour ahead of the front), plus
                //   3.2s energy-flow comet.
                // - notification: app-colour arc sweeping in.
                // - capsule: measured arc top-centre clockwise
                //   700ms (0/.38@200/.72@333/.90@467/1@700), exit
                //   counter-clockwise undraw 530ms, glow stack
                //   5.5dp@50 + 3.6dp@120 + 2.5dp core@100%;
                //   off outline #EBEBF5 at 100%.
                run {
                    val isChargingPill = shownCapsule == null &&
                        shownCard?.type == CardType.CHARGING
                    val isCallPill = shownCard?.extra?.get("call") == "true"
                    // Capsule arc fraction is clock-driven below;
                    // widget/flashlight
                    // icon-only pills get white 25% so they do not
                    // look empty (§11); call green (§11).
                    // One outline envelope (FIX424-PILL-SIZE §5.2):
                    // every pill full perimeter, charging percent.
                    val arcFraction = when {
                        // Story strip: clean recording surface,
                        // no perimeter arc around 384x68.
                        retainedPikuStory != null -> 0f
                        shownCapsule != null && Prefs.petEnabled -> 0f
                        shownCapsule != null ->
                            PillOutlineLogic.forCapsule(
                                shownCapsule.event.name
                            ).arcFraction
                        shownCard != null -> PillOutlineLogic.forType(
                            shownCard.type.key, shownCard.percent
                        ).arcFraction
                        else -> 0f
                    }
                    val bandTint = if (isChargingPill) {
                        Color(ChargingColours.pillTintArgb(shownCard!!.percent))
                    } else null
                    // Band-change colour sweep state.
                    var shownTint by remember { androidx.compose.runtime.mutableStateOf(bandTint) }
                    var sweepFrom by remember { androidx.compose.runtime.mutableStateOf<Color?>(null) }
                    val sweep = remember { Animatable(1f) }
                    LaunchedEffect(bandTint) {
                        if (motion.reducedMotion) {
                            shownTint = bandTint
                            sweepFrom = null
                            sweep.snapTo(1f)
                        } else if (bandTint != null && shownTint != null && bandTint != shownTint) {
                            sweepFrom = shownTint
                            sweep.snapTo(0f)
                            sweep.animateTo(
                                1f,
                                tween(720, easing = androidx.compose.animation.core.LinearEasing)
                            )
                            shownTint = bandTint
                            sweepFrom = null
                        } else if (bandTint != null) {
                            shownTint = bandTint
                        }
                    }
                    // Alert colours: pure black suppresses
                    // outline/glow except semantic arcs
                    // (charging band, call, recording, OTP /
                    // payment status, low-battery red);
                    // accent/Material You recolours the arc.
                    val arcColor = when {
                        shownCapsule != null -> {
                            val ev = shownCapsule.event
                            when {
                                CapsuleVisualLogic
                                    .isLowBattery(ev.name) -> ev.color
                                resolvedShown.pureBlack ->
                                    Color.Transparent
                                resolvedShown.accent != null ->
                                    resolvedShown.accent!!
                                CapsuleVisualLogic.isOff(ev.name) ->
                                    Color(
                                        CapsulePolishLogic
                                            .OFF_OUTLINE_ARGB
                                    )
                                else -> ev.color
                            }
                        }
                        isChargingPill -> bandTint!!
                        isCallPill ->
                            Color(0xFF34C759).copy(alpha = ringingAlpha)
                        shownCard?.type == CardType.SCREEN_RECORDING ->
                            Tokens.RecordingRed
                        shownCard?.type == CardType.VOICE ->
                            Color(0xFFFD3D55)
                        shownCard?.type == CardType.OTP ->
                            Color(0xFFFFB040)
                        shownCard?.type == CardType.PAYMENT ->
                            Color(0xFF30D158)
                        resolvedShown.pureBlack ->
                            Color.Transparent
                        resolvedShown.accent != null ->
                            resolvedShown.accent!!
                        shownCard?.type == CardType.GRAVL -> shownCard.accent
                        shownCard?.type == CardType.PROGRESS ->
                            Tokens.ProgressCyan
                        shownCard?.type == CardType.NAVIGATION ->
                            Color(0xFF3B82F6)
                        shownCard?.type == CardType.CLOCK &&
                            shownCard.extra["kind"] == "timer" ->
                            Color(0xFF64B5F6)
                        shownCard?.type == CardType.LIVE_UPDATE ->
                            shownCard.accent
                        shownCard != null ->
                            Color(PureBlackLogic.neutralOutlineArgb(
                                resolvedShown.pureBlack))
                        else -> Color.Transparent
                    }
                    val tweenedArcColorState = animateColorAsState(
                        targetValue = arcColor,
                        animationSpec = motion.arcColourFade.specColor(),
                        label = "outlineColour"
                    )
                    // Colour tween read in draw phase only.
                    val arcColorNow: () -> Color =
                        if (shownCapsule != null) {
                            { arcColor }
                        } else {
                            { tweenedArcColorState.value }
                        }
                    // Capsule arc is clock-driven (measured
                    // keyframes; capsule->capsule restarts it).
                    // Charging arc snaps on appear, tweens 850ms
                    // only on percent change (§8); every other
                    // outline sweeps in clockwise 400ms on
                    // identity change (§10).
                    val arcAnim = remember { Animatable(0f) }
                    var arcIdentity by remember {
                        mutableStateOf<String?>(null)
                    }
                    var arcPrevFraction by remember {
                        mutableFloatStateOf(-1f)
                    }
                    LaunchedEffect(shown?.id, arcFraction, isChargingPill) {
                        val identity = shown?.id
                        if (motion.reducedMotion) {
                            arcAnim.snapTo(arcFraction)
                            arcIdentity = identity
                            arcPrevFraction = arcFraction
                            return@LaunchedEffect
                        }
                        when {
                            shownCapsule != null -> {
                                // Clock-driven below; keep the
                                // generic anim parked at full so a
                                // following status pill sweeps from
                                // a known state.
                                arcAnim.snapTo(1f)
                            }
                            isChargingPill && ProgressAnimLogic
                                .arcShouldTween(
                                    arcIdentity, identity,
                                    arcPrevFraction, arcFraction
                                ) -> arcAnim.animateTo(
                                    arcFraction,
                                    tween(
                                        ChargingArcLogic.SWEEP_MS,
                                        easing = FastOutSlowIn
                                    )
                                )
                            identity != arcIdentity -> {
                                if (isChargingPill) {
                                    // Sweep 0 -> fraction 550ms,
                                    // never snap (study).
                                    arcAnim.snapTo(0f)
                                    arcAnim.animateTo(
                                        arcFraction,
                                        tween(
                                            ChargingArcLogic.SWEEP_MS,
                                            easing = FastOutSlowIn
                                        )
                                    )
                                } else {
                                    arcAnim.snapTo(0f)
                                    arcAnim.animateTo(
                                        arcFraction,
                                        tween(
                                            AnimTokens.OUTLINE_SWEEP_MS,
                                            easing = FastOutSlowIn
                                        )
                                    )
                                }
                            }
                            arcFraction != arcPrevFraction ->
                                arcAnim.animateTo(
                                    arcFraction,
                                    tween(
                                        AnimTokens.OUTLINE_SWEEP_MS,
                                        easing = FastOutSlowIn
                                    )
                                )
                        }
                        arcIdentity = identity
                        arcPrevFraction = arcFraction
                    }
                    // Arc fraction evaluated in draw phase:
                    // capsule clocks / arc tween frames redraw
                    // the outline without recomposing the root.
                    val arcFractionNow: () -> Float =
                        if (shownCapsule != null) {
                            {
                                if (state.capsulePhase ==
                                    CapsulePhase.DISAPPEARING
                                ) {
                                    CapsulePolishLogic
                                        .exitArcFractionAt(
                                            capsuleExitElapsedMsState
                                                .longValue
                                        )
                                } else {
                                    CapsulePolishLogic.arcFractionAt(
                                        capsuleElapsedMsState.longValue
                                    )
                                }
                            }
                        } else {
                            { arcAnim.value }
                        }
                    // Energy-flow phase: 3.2s Linear loop, composed
                    // only while the charging pill is visible
                    // (opt Fix 2); phase seeded from the clock so
                    // expand/collapse never jumps the comet.
                    // Pill layer gate already implies progress
                    // < 0.3 here, so the charging check alone
                    // preserves when this clock is composed.
                    // Phase is read in draw phase only.
                    val flowPhaseNow: () -> Float =
                        if (isChargingPill &&
                            !motion.reducedMotion) {
                        val flowTransition = androidx.compose
                            .animation.core.rememberInfiniteTransition(
                                label = "energyFlow"
                            )
                        val phaseState = flowTransition.animateFloat(
                            initialValue = 0f, targetValue = 1f,
                            animationSpec = androidx.compose.animation
                                .core.infiniteRepeatable(
                                    animation = tween(
                                        3200,
                                        easing = androidx.compose
                                            .animation.core.LinearEasing
                                    ),
                                    repeatMode = androidx.compose
                                        .animation.core.RepeatMode.Restart
                                ),
                            label = "flowPhase"
                        )
                        ({ phaseState.value })
                    } else {
                        ({
                            (android.os.SystemClock.uptimeMillis() %
                                3200L) / 3200f
                        })
                    }
                    // Opt Fix 7: outline Canvas leaves composition
                    // once expanded (alpha was 0 there); arc state
                    // above stays composed for seamless collapse.
                    // Opt Fix 1: stadium path + measure cached per
                    // (size, stroke); one scratch segment path
                    // reused. Pixel-identical geometry.
                    val outlineCache = remember {
                        mutableMapOf<String, Pair<Path, PathMeasure>>()
                    }
                    val scratchSeg = remember { Path() }
                    if (arcFraction > 0f) {
                        Canvas(
                            Modifier.align(Alignment.TopCenter)
                                .layout { measurable, _ ->
                                    val capsule = currentCapsuleSize()
                                    val wPx = capsule.widthDp.dp
                                        .roundToPx()
                                    val hPx = capsule.heightDp.dp
                                        .roundToPx()
                                    val placeable = measurable.measure(
                                        androidx.compose.ui.unit
                                            .Constraints.fixed(wPx, hPx)
                                    )
                                    layout(wPx, hPx) {
                                        placeable.placeRelative(0, 0)
                                    }
                                }
                                .graphicsLayer {
                                    alpha = MorphMath.pillAlpha(
                                        progress.value
                                    ) * dragDip()
                                }
                        ) {
                            val animatedArc = arcFractionNow()
                            val animatedArcColor = arcColorNow()
                            val flowPhase = flowPhaseNow()
                            val inset = PillOutlineLogic.INSET_DP.dp.toPx()
                            fun cachedMeasure(
                                insetPx: Float
                            ): PathMeasure {
                                val key = "${size.width.toInt()}x" +
                                    "${size.height.toInt()}:" +
                                    insetPx.toInt()
                                outlineCache[key]?.let {
                                    return it.second
                                }
                                if (outlineCache.size > 24) {
                                    outlineCache.clear()
                                }
                                val path = stadiumPerimeterPath(
                                    size, insetPx
                                )
                                val m = PathMeasure()
                                m.setPath(path, false)
                                outlineCache[key] = path to m
                                return m
                            }
                            val measure = cachedMeasure(inset)
                            val length = measure.length
                            val filled = length * animatedArc.coerceIn(0f, 1f)
                            fun segment(from: Float, to: Float): Path {
                                scratchSeg.rewind()
                                if (to > from) measure.getSegment(
                                    from.coerceAtLeast(0f),
                                    to.coerceAtMost(length),
                                    scratchSeg, true
                                )
                                return scratchSeg
                            }
                            // Envelope layers: inset per stroke so
                            // every outer extent is 2dp from edge.
                            fun layerSegment(
                                strokeDp: Float, fromFrac: Float,
                                toFrac: Float
                            ): Path {
                                val m = cachedMeasure(
                                    PillOutlineLogic
                                        .insetForStroke(strokeDp)
                                        .dp.toPx()
                                )
                                scratchSeg.rewind()
                                val from = m.length * fromFrac
                                val to = m.length * toFrac
                                if (to > from) m.getSegment(
                                    from.coerceAtLeast(0f),
                                    to.coerceAtMost(m.length),
                                    scratchSeg, true
                                )
                                return scratchSeg
                            }
                            val arcFrac = animatedArc.coerceIn(0f, 1f)
                            if (isChargingPill) {
                                val oldTint = sweepFrom
                                // Old colour ahead of the sweep front.
                                val baseColour = oldTint ?: arcColor
                                drawPath(
                                    layerSegment(5.5f, 0f, arcFrac),
                                    baseColour.copy(alpha = 50f / 255f),
                                    style = Stroke(5.5.dp.toPx(), cap = StrokeCap.Round)
                                )
                                drawPath(
                                    layerSegment(3.6f, 0f, arcFrac),
                                    baseColour.copy(alpha = 120f / 255f),
                                    style = Stroke(3.6.dp.toPx(), cap = StrokeCap.Round)
                                )
                                drawPath(
                                    layerSegment(2.0f, 0f, arcFrac),
                                    baseColour,
                                    style = Stroke(2.0.dp.toPx(), cap = StrokeCap.Round)
                                )
                                if (oldTint != null) {
                                    val front = filled * sweep.value
                                    val frontFrac = if (length > 0f) {
                                        front / length
                                    } else 0f
                                    drawPath(
                                        layerSegment(5.5f, 0f, frontFrac),
                                        arcColor.copy(alpha = 50f / 255f),
                                        style = Stroke(5.5.dp.toPx(), cap = StrokeCap.Round)
                                    )
                                    drawPath(
                                        layerSegment(3.6f, 0f, frontFrac),
                                        arcColor.copy(alpha = 120f / 255f),
                                        style = Stroke(3.6.dp.toPx(), cap = StrokeCap.Round)
                                    )
                                    drawPath(
                                        layerSegment(2.0f, 0f, frontFrac),
                                        arcColor,
                                        style = Stroke(2.0.dp.toPx(), cap = StrokeCap.Round)
                                    )
                                }
                                // Energy-flow comet, clipped to filled arc.
                                if (filled > 10.dp.toPx()) {
                                    val comet = minOf(
                                        maxOf(0.35f * length, 24.dp.toPx()),
                                        0.8f * length
                                    )
                                    val head = -comet + flowPhase * (filled + comet)
                                    val passes = COMET_PASSES
                                    val segments = 32
                                    for (i in 0 until segments) {
                                        val f0 = i.toFloat() / segments
                                        val f1 = (i + 1).toFloat() / segments
                                        val a0 = head + comet * f0
                                        val a1 = head + comet * f1
                                        if (a1 <= 0f || a0 >= filled) continue
                                        val mid = (f0 + f1) / 2f
                                        val rise = (mid / 0.28f).coerceIn(0f, 1f)
                                        val fall = ((1f - mid) / 0.18f).coerceIn(0f, 1f)
                                        val envelope = rise * rise * (3f - 2f * rise) *
                                            (fall * fall * (3f - 2f * fall))
                                        if (envelope <= 0.01f) continue
                                        val segFromFrac = if (length > 0f) {
                                            a0.coerceAtLeast(0f) / length
                                        } else 0f
                                        val segToFrac = if (length > 0f) {
                                            a1.coerceAtMost(filled) / length
                                        } else 0f
                                        passes.forEachIndexed { passIndex, (w, alphaScale, whiteLerp) ->
                                            var a = envelope * alphaScale
                                            if (passIndex == 3) {
                                                val d = (mid - 0.76f) / 0.14f
                                                a *= kotlin.math.exp(-d * d / 2f)
                                            }
                                            if (a <= 0.01f) return@forEachIndexed
                                            drawPath(
                                                layerSegment(
                                                    w, segFromFrac, segToFrac
                                                ),
                                                androidx.compose.ui.graphics.lerp(
                                                    arcColor, Color.White, whiteLerp
                                                ).copy(alpha = a.coerceIn(0f, 1f)),
                                                style = Stroke(
                                                    w.dp.toPx(), cap = StrokeCap.Round
                                                )
                                            )
                                        }
                                    }
                                }
                            } else if (shownCapsule != null) {
                                // Measured glow stack, widest
                                // first; core 2.5dp at 100%.
                                CapsulePolishLogic.glowLayers
                                    .forEach { (strokeDp, alpha255) ->
                                        drawPath(
                                            layerSegment(
                                                strokeDp, 0f, arcFrac
                                            ),
                                            animatedArcColor.copy(
                                                alpha = alpha255 / 255f
                                            ),
                                            style = Stroke(
                                                strokeDp.dp.toPx(),
                                                cap = StrokeCap.Round
                                            )
                                        )
                                    }
                            } else if (
                                shownCard?.type == CardType.VOICE
                            ) {
                                // Voice reference: red arcs on
                                // the two caps only, never the
                                // full perimeter (screen rec).
                                PillOutlineLogic.voiceArcSegments()
                                    .forEach { (fromFrac, toFrac) ->
                                        val endFrac = fromFrac +
                                            (toFrac - fromFrac) * arcFrac
                                        drawPath(
                                            segment(
                                                length * fromFrac,
                                                length * endFrac
                                            ),
                                            animatedArcColor,
                                            style = Stroke(
                                                PillOutlineLogic
                                                    .STROKE_DP.dp.toPx(),
                                                cap = StrokeCap.Round
                                            )
                                        )
                                    }
                            } else {
                                drawPath(
                                    segment(0f, filled),
                                    animatedArcColor,
                                    style = Stroke(
                                        PillOutlineLogic.STROKE_DP.dp.toPx(),
                                        cap = StrokeCap.Round
                                    )
                                )
                            }
                        }
                    }
                }
            }
        }
        // Four-finger summon glow: full-screen edge aurora
        // above everything, never touchable (visual window
        // flags govern touch; this layer has no pointer input).
        // v4.2.49 Moment celebrations via MomentHub hook.
        val moment by MomentHub.current.collectAsState()
        LaunchedEffect(Unit) {
            MyQrBoost.boost.collect { on ->
                OverlayController.applyMyQrBoost(on)
            }
        }
        moment?.let { m ->
            MomentCelebrationOverlay(
                m, onDismiss = { MomentHub.dismiss() })
        }
        if (state.glowSummonAtMs > 0L) {
            GlowSummon(state.glowSummonAtMs)
        }
    }
}

/**
 * Pill content subtree (v4.2.43): the only place pill width /
 * width-progress are composition-read, because PillContent and
 * CapsuleContent take plain Float/layout values. Grow-in and
 * calibration-glide frames therefore recompose only this small
 * subtree, never IslandRoot or the expanded stack. Values and
 * crossfade identity are unchanged from the inline version.
 */
@Composable
private fun PillContentLayer(
    shownCard: CardData?,
    shownCapsule: CapsuleData?,
    pillWidthState: State<Float>,
    widthProgress: Animatable<Float, *>,
    pillHeightDp: Float,
    pillTopDp: Float,
    screenWidthDp: Float,
    alignment: String,
    cutoutCentreXD: Float?,
    cutoutRects: List<PillCutoutLogic.RectDp>,
    horizontalShiftDp: Float,
    motion: IslandMotion.Tokens
) {
    val pillWidth = pillWidthState.value
    val baseCentreX = IslandGeometry.pillCentreXD(
        alignment, screenWidthDp, pillWidth, cutoutCentreXD, 0f
    )
    val pillLayout = PillCutoutLogic.layout(
        pillWidthDp = pillWidth,
        pillHeightDp = pillHeightDp,
        pillLeftScreenDp = baseCentreX - pillWidth / 2f,
        pillTopScreenDp = pillTopDp,
        cutoutsScreenDp = cutoutRects,
        requestedShiftDp = horizontalShiftDp
    )
    when {
        shownCapsule != null -> AnimatedContent(
            targetState = shownCapsule,
            transitionSpec = {
                fadeIn(motion.crossfade.spec()) togetherWith
                    fadeOut(motion.crossfade.spec())
            },
            // Identity key: capsule->capsule (even same event)
            // restarts content, arc and bounce.
            contentKey = {
                it.event.name + ":" + it.postedAtElapsed
            },
            label = "capsuleCrossfade"
        ) { capsule ->
            // Content crossfades while the shell bounces /
            // arc redraws.
            Box(Modifier.fillMaxSize()) {
                CapsuleContent(
                    capsule,
                    growProgress = widthProgress.value,
                    layout = pillLayout,
                    finalWidthDp = StoryGeometry457
                        .widthDp(screenWidthDp)
                )
            }
        }
        shownCard != null -> {
            // Screen Sense dim: fullscreen/game/sensitive.
            val sense by ScreenSenseHub.applied.collectAsState()
            val dimmed = Prefs.screenSenseEnabled && Prefs.senseDim &&
                sense.effects.dim &&
                !IslandState.state.value.expanded
            Box(
                Modifier.fillMaxSize().then(
                    if (dimmed) Modifier.graphicsLayer(alpha = 0.55f)
                    else Modifier
                )
            ) {
                PillContent(shownCard, pillLayout)
            }
        }
        else -> Box(Modifier.fillMaxSize())
    }
}

/** Breeno/Gemini-style edge glow: pink -> orange -> violet
 *  aurora hugging the screen edges, blooming in then
 *  dissolving as the Toolbox springs open. Draw-phase only:
 *  frame clock in a snapshot read inside Canvas. */
@Composable
private fun GlowSummon(startAtMs: Long) {
    var elapsedMs by remember(startAtMs) {
        mutableLongStateOf(0L)
    }
    LaunchedEffect(startAtMs) {
        val start = withFrameMillis { it }
        while (elapsedMs < FourFingerLogic.GLOW_TOTAL_MS) {
            withFrameMillis { elapsedMs = it - start }
        }
    }
    Canvas(Modifier.fillMaxSize()) {
        val alpha = FourFingerLogic.glowAlpha(elapsedMs)
        if (alpha <= 0.01f) return@Canvas
        val w = size.width; val h = size.height
        val depth = (90f + 70f * alpha).dp.toPx()
        val pink = Color(0xFFFF4D8D)
        val orange = Color(0xFFFF8A3D)
        val violet = Color(0xFF8B5CF6)
        fun edge(
            brush: androidx.compose.ui.graphics.Brush,
            topLeft: Offset,
            rectSize: androidx.compose.ui.geometry.Size
        ) = drawRect(brush, topLeft, rectSize)
        // Left: violet -> pink, fading inward.
        edge(
            androidx.compose.ui.graphics.Brush.horizontalGradient(
                listOf(
                    violet.copy(alpha = 0.55f * alpha),
                    pink.copy(alpha = 0.35f * alpha),
                    Color.Transparent
                ), startX = 0f, endX = depth
            ), Offset.Zero,
            androidx.compose.ui.geometry.Size(depth, h)
        )
        // Right: orange -> pink.
        edge(
            androidx.compose.ui.graphics.Brush.horizontalGradient(
                listOf(
                    Color.Transparent,
                    pink.copy(alpha = 0.35f * alpha),
                    orange.copy(alpha = 0.55f * alpha)
                ), startX = w - depth, endX = w
            ), Offset(w - depth, 0f),
            androidx.compose.ui.geometry.Size(depth, h)
        )
        // Top: pink crown.
        edge(
            androidx.compose.ui.graphics.Brush.verticalGradient(
                listOf(
                    pink.copy(alpha = 0.50f * alpha),
                    Color.Transparent
                ), startY = 0f, endY = depth
            ), Offset.Zero,
            androidx.compose.ui.geometry.Size(w, depth)
        )
        // Bottom: orange floor.
        edge(
            androidx.compose.ui.graphics.Brush.verticalGradient(
                listOf(
                    Color.Transparent,
                    orange.copy(alpha = 0.50f * alpha)
                ), startY = h - depth, endY = h
            ), Offset(0f, h - depth),
            androidx.compose.ui.geometry.Size(w, depth)
        )
        // Bright rim line, the Breeno signature.
        val rim = 3.dp.toPx()
        val rimBrush =
            androidx.compose.ui.graphics.Brush.horizontalGradient(
                listOf(
                    violet.copy(alpha = alpha),
                    pink.copy(alpha = alpha),
                    orange.copy(alpha = alpha)
                )
            )
        drawRect(rimBrush, Offset.Zero,
            androidx.compose.ui.geometry.Size(w, rim))
        drawRect(rimBrush, Offset(0f, h - rim),
            androidx.compose.ui.geometry.Size(w, rim))
        drawRect(
            androidx.compose.ui.graphics.Brush.verticalGradient(
                listOf(
                    pink.copy(alpha = alpha),
                    violet.copy(alpha = alpha)
                )
            ), Offset.Zero,
            androidx.compose.ui.geometry.Size(rim, h)
        )
        drawRect(
            androidx.compose.ui.graphics.Brush.verticalGradient(
                listOf(
                    pink.copy(alpha = alpha),
                    orange.copy(alpha = alpha)
                )
            ), Offset(w - rim, 0f),
            androidx.compose.ui.geometry.Size(rim, h)
        )
    }
}



/**
 * Drag-glow state for one expanded card. [centre]/[alpha] are
 * snapshot state read ONLY inside the draw lambda, so finger
 * moves and frame steps invalidate draw, never composition or
 * layout. [target]/[down] are plain vars written by the
 * non-consuming Initial-pass observer.
 */
private class DragGlowState {
    var centre by mutableStateOf(Offset.Zero)
    var alpha by mutableFloatStateOf(0f)
    var target: Offset = Offset.Zero
        private set
    var down: Boolean = false
        private set
    var pointerId: PointerId? = null
        private set

    val settling: Boolean get() = down || alpha > 0f

    fun press(id: PointerId, pos: Offset) {
        if (down) return // first finger owns the glow
        down = true
        pointerId = id
        target = pos
        centre = pos // appear under the finger, then fade in
    }

    fun move(id: PointerId, pos: Offset) {
        if (down && id == pointerId) target = pos
    }

    fun release(id: PointerId) {
        if (id != pointerId) return
        down = false
        pointerId = null
        target = centre // frozen centre while fading out
    }

    fun forceRelease() {
        down = false
        pointerId = null
        target = centre
    }

    fun step(dtMs: Float) {
        if (down) {
            centre = Offset(
                DragGlowLogic.smooth(centre.x, target.x, dtMs),
                DragGlowLogic.smooth(centre.y, target.y, dtMs)
            )
        }
        alpha = DragGlowLogic.fadeStep(alpha, dtMs, down)
    }
}

/** Equals by card identity+version so Compose can skip the
 *  expensive card subtree when nothing about it changed. */
@androidx.compose.runtime.Stable
private class CardHolder(val card: CardData) {
    // Full-card equality (v4.2.26 opt Fix 18): the old subset
    // equals + precedence bug could skip a genuinely changed card
    // once dedupe made updatedAt stable. Bitmap/PendingIntent
    // identity semantics are the desired ones here.
    override fun equals(other: Any?): Boolean =
        other is CardHolder && other.card == card
    override fun hashCode(): Int = card.hashCode()
}

@Composable
private fun StableIslandCard(
    holder: CardHolder, condensed: Boolean, isTop: Boolean
) {
    IslandCard(holder.card, condensed = condensed, isTop = isTop)
}

private enum class SwipePhase { IDLE, DRAGGING, EXITING, COLLAPSING }

/** True while a stack card is horizontal-dragging: parent scroll
 *  disables so vertical scroll never fights the swipe (shake). */
object CardDragState {
    var dragging by mutableStateOf(false)
}

/**
 * Card swipe wrapper (v4.2.4, FIX424-LIVE-DISMISS + STACK-SCROLL):
 * - DIRECT_DISMISS (clearable notification): swipe either way past
 *   threshold/fling removes island + shade.
 * - LIVE_REVEAL (live/ongoing/non-clearable/call): swipe right
 *   reveals ✕ + Dismiss tray; tap ✕ hides for the session only —
 *   never cancels the notification, never stops the activity.
 * - NONE: rubber-band spring-back (sheets/preview/reply).
 * GestureArbiter decides vertical (scroll) vs horizontal; down is
 * never consumed; slider zone never starts card drag.
 */
@Composable
private fun SwipeDismissCard(
    card: CardData,
    index: Int,
    condensed: Boolean,
    // Lambda form (v4.2.43): evaluated in graphicsLayer/layout
    // phase below, never composition-read by the caller stack.
    cardAlpha: () -> Float,
    risePx: () -> Float,
    scaleY: () -> Float = { 1f },
    heightFraction: () -> Float = { 1f },
    cardWidthDp: Float,
    motion: IslandMotion.Tokens,
    dragEnabled: Boolean,
    mode: SwipeDismissLogic.DismissMode,
    gesture: CardGestureLogic.Gesture,
    isLastCard: Boolean,
    onBringToTop: () -> Unit = {}
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    // Only revealed key: collecting whole state recomposed every
    // card on every timer/media tick (v4.2.22 shake fix).
    val revealedCardKey by remember {
        IslandState.state.map { it.revealedCardKey }
            .distinctUntilChanged()
    }.collectAsState(
        initial = IslandState.state.value.revealedCardKey
    )
    var offsetPx by remember(card.id) { mutableFloatStateOf(0f) }
    var collapseFraction by remember(card.id) { mutableFloatStateOf(1f) }
    var phase by remember(card.id) { mutableStateOf(SwipePhase.IDLE) }
    var committed by remember(card.id) { mutableStateOf(false) }
    var notificationCommitted by remember(card.id) { mutableStateOf(false) }
    var dismissDirection by remember(card.id) { mutableStateOf("right") }
    var dismissFling by remember(card.id) { mutableStateOf(false) }
    val velocityTracker = remember(card.id) { VelocityTracker() }
    var hapticArmed by remember(card.id) { mutableStateOf(true) }
    // Plain holder: snapshot state here recomposed the card on
    // every scroll/layout pass (v4.2.22 shake fix).
    val wrapperPos = remember(card.id) {
        object { var value: Offset = Offset.Zero }
    }
    // One Animatable owns every offset animation (settle,
    // reveal, dismiss): retargeting it mid-flight carries
    // velocity instead of the old fresh-Animatable-per-call
    // pattern, which restarted from zero and could leave two
    // animators writing offsetPx against each other.
    val offsetAnim = remember(card.id) { Animatable(0f) }
    val exitAlpha = remember(card.id) { Animatable(1f) }
    val trayFade = remember(card.id) { Animatable(1f) }
    val direct = gesture == CardGestureLogic.Gesture.DIRECT_DISMISS
    val live = gesture == CardGestureLogic.Gesture.LIVE_REVEAL
    val revealKey = card.id + ":" +
        (card.extra["sbnKey"] ?: card.extra["liveSession"] ?: card.type.key)
    val revealOpen = live && revealedCardKey == revealKey
    val gapDp = if (index > 0) IslandGeometry.STACK_GAP_DP else 0f
    val fullHeightDp = cardHeightDp(card, condensed) + gapDp
    val cardHeightOnlyDp = cardHeightDp(card, condensed).toFloat()
    val revealOffsetPx = with(density) {
        LiveRevealLogic.REVEAL_WIDTH_DP.dp.toPx()
    }

    // Drag glow: Initial-pass observer, never consumes, so
    // swipe/scroll/slider/buttons are untouched. glowActive
    // flips once per press/release (starts/stops the frame
    // loop); centre/alpha are read only in the draw lambda.
    val glow = remember(card.id) { DragGlowState() }
    var glowActive by remember(card.id) { mutableStateOf(false) }
    LaunchedEffect(glowActive, card.id) {
        if (!glow.settling) return@LaunchedEffect
        var lastMs = withFrameMillis { it }
        while (glow.settling) {
            val nowMs = withFrameMillis { it }
            val dtMs = (nowMs - lastMs).toFloat().coerceIn(0f, 64f)
            lastMs = nowMs
            if (dtMs > 0f) glow.step(dtMs)
        }
    }
    LaunchedEffect(dragEnabled) {
        if (!dragEnabled) {
            glow.forceRelease()
            glowActive = false
        }
    }
    val glowObserver = if (dragEnabled) {
        Modifier.pointerInput(card.id) {
            awaitPointerEventScope {
                while (true) {
                    val event = awaitPointerEvent(
                        PointerEventPass.Initial
                    )
                    for (change in event.changes) {
                        when {
                            change.pressed &&
                                !change.previousPressed -> {
                                IslandState.notePreviewTouch()
                                glow.press(change.id, change.position)
                                if (glow.pointerId == change.id) {
                                    glowActive = true
                                }
                            }
                            change.changedUpOrCanceled() -> {
                                val wasOwner =
                                    glow.pointerId == change.id
                                glow.release(change.id)
                                if (wasOwner) glowActive = false
                            }
                            else -> glow.move(
                                change.id, change.position
                            )
                        }
                    }
                    // Deliberately no consume(): observation only.
                }
            }
        }
    } else Modifier
    val glowResolved = rememberAlertColours(
        AlertColours.groupForCard(card)
    )
    val glowDraw = Modifier.drawWithContent {
        drawContent()
        // No glow redraw while swipe-dragging: smoothness
        // first. Pure black suppresses the glow entirely.
        val fade = if (CardDragState.dragging ||
            glowResolved.pureBlack) 0f else glow.alpha
        if (fade > 0.001f) {
            val radiusPx = DragGlowLogic.RADIUS_DP.dp.toPx()
            val clipRadiusPx =
                DragGlowLogic.CLIP_RADIUS_DP.dp.toPx()
            val gapPx = gapDp.dp.toPx()
            val clip = Path().apply {
                addRoundRect(
                    RoundRect(
                        Rect(0f, gapPx, size.width, size.height),
                        CornerRadius(clipRadiusPx, clipRadiusPx)
                    )
                )
            }
            val base = glowResolved.accent
                ?: Color(DragGlowLogic.COLOR_ARGB)
            clipPath(clip) {
                drawCircle(
                    brush = Brush.radialGradient(
                        colorStops = DragGlowLogic.STOPS
                            .map { (stop, alpha) ->
                                stop to base.copy(alpha = alpha * fade)
                            }.toTypedArray(),
                        center = glow.centre,
                        radius = radiusPx
                    ),
                    radius = radiusPx,
                    center = glow.centre
                )
            }
        }
    }

    suspend fun animateOffsetTo(
        targetPx: Float,
        token: IslandMotion.Spring,
        initialVelocityPx: Float = 0f
    ) {
        // Seed only when idle (drag wrote offsetPx directly);
        // mid-flight retargets keep the Animatable velocity
        // unless the gesture supplies a fresher one.
        if (!offsetAnim.isRunning) offsetAnim.snapTo(offsetPx)
        offsetAnim.animateTo(
            targetPx, token.spec(0.5f),
            initialVelocity = if (initialVelocityPx != 0f) {
                initialVelocityPx
            } else {
                offsetAnim.velocity
            }
        ) { offsetPx = value }
    }

    // Reveal closed elsewhere (timeout/tap/scroll/collapse): settle.
    LaunchedEffect(revealOpen) {
        if (!revealOpen && live && phase == SwipePhase.IDLE &&
            offsetPx > 1f
        ) {
            animateOffsetTo(0f, motion.reveal)
        }
    }
    LaunchedEffect(revealOpen, card.extra["sbnKey"], card.extra["liveSession"]) {
        if (revealOpen) {
            if (kotlin.math.abs(offsetPx - revealOffsetPx) > 1f &&
                phase == SwipePhase.IDLE
            ) {
                animateOffsetTo(revealOffsetPx, motion.reveal)
            }
        }
    }

    fun commitNotification() {
        if (notificationCommitted) return
        notificationCommitted = true
        if (live) {
            if (card.type == CardType.COUNTDOWN) {
                // Countdown dismiss hides pill only; list kept,
                // persisted, reactivate from toolbox (v4.2.41).
                CountdownSource.onDismissed(context)
            } else {
                // ✕ commit: persist session-hide, never cancel.
                LiveHide.commit(card)
            }
        } else {
            val result = GravlNotificationListenerService
                .dismissNotification(
                    card, mode, dismissDirection, dismissFling
                )
            DiagLog.log(
                DiagLog.STATE,
                "swipeDismiss commit card=${DiagLog.idHash(card.id)} " +
                    "mode=$mode result=$result"
            )
        }
    }

    fun commitDismiss(): Boolean {
        if (committed) return true
        committed = true
        commitNotification()
        if (IslandState.state.value.revealedCardKey == revealKey) {
            IslandState.setRevealed(null)
        }
        IslandState.dismissCard(card.id)
        return true
    }

    DisposableEffect(card.id) {
        onDispose {
            if ((phase == SwipePhase.EXITING ||
                    phase == SwipePhase.COLLAPSING) && !committed
            ) {
                commitDismiss()
            }
        }
    }

    fun springBack(velocityPx: Float = 0f) {
        CardDragState.dragging = false
        phase = SwipePhase.IDLE
        scope.launch {
            animateOffsetTo(0f, motion.swipeSettle, velocityPx)
        }
    }

    fun settleReveal(open: Boolean, velocityPx: Float = 0f) {
        CardDragState.dragging = false
        phase = SwipePhase.IDLE
        if (open) {
            IslandState.setRevealed(revealKey)
            IslandState.touchReveal()
            DiagLog.log(
                DiagLog.STATE,
                "liveReveal open type=${card.type.key}"
            )
        } else {
            if (IslandState.state.value.revealedCardKey == revealKey) {
                IslandState.setRevealed(null)
            }
            DiagLog.log(
                DiagLog.STATE,
                "liveReveal close reason=swipeBack type=${card.type.key}"
            )
        }
        scope.launch {
            animateOffsetTo(
                if (open) revealOffsetPx else 0f,
                motion.reveal, velocityPx
            )
        }
    }

    fun startDismiss(
        directionSign: Float, viaFling: Boolean,
        velocityPx: Float = 0f
    ) {
        if (phase == SwipePhase.EXITING || phase == SwipePhase.COLLAPSING) return
        // Swipe-dismissing the card that owns the keyboard:
        // clean dismiss now, not at dispose after the exit.
        if (IslandState.state.value.replyCardId == card.id) {
            OverlayController
                .requestTextInputDismiss("swipe-dismiss")
        }
        CardDragState.dragging = false
        phase = SwipePhase.EXITING
        dismissDirection = if (directionSign < 0) "left" else "right"
        dismissFling = viaFling
        DiagLog.log(
            DiagLog.STATE,
            "swipeDismiss start card=${DiagLog.idHash(card.id)} " +
                "mode=$mode gesture=$gesture dir=$dismissDirection " +
                "fling=$viaFling last=$isLastCard"
        )
        commitNotification()
        scope.launch {
            if (live) {
                // Tray fades in place, then card exits right.
                trayFade.animateTo(0f, motion.trayFade.spec())
            }
            val exitPx = with(density) {
                directionSign * (cardWidthDp + 24f).dp.toPx()
            }
            exitAlpha.snapTo(
                if (direct) {
                    SwipeDismissLogic.dragAlpha(
                        with(density) { offsetPx.toDp().value }, cardWidthDp
                    )
                } else 1f
            )
            // Dismiss exit is a spring carrying the fling
            // velocity: a hard flick leaves fast, a slow
            // threshold release glides out, neither restarts
            // from zero like the old 200ms tween.
            val exitJob = async {
                animateOffsetTo(
                    exitPx, motion.swipeDismiss, velocityPx
                )
            }
            launch {
                exitAlpha.animateTo(
                    0.25f, motion.dismissFade.spec()
                )
            }
            if (isLastCard) {
                exitJob.await()
                IslandState.setExpanded(false)
                kotlinx.coroutines.delay(
                    motion.dismissSettleDelayMs
                )
                commitDismiss()
                return@launch
            }
            kotlinx.coroutines.delay(motion.dismissCollapseDelayMs)
            phase = SwipePhase.COLLAPSING
            val anim = Animatable(1f)
            anim.animateTo(
                0f, motion.collapseHeightFade.spec()
            ) {
                collapseFraction = value
            }
            exitJob.await()
            commitDismiss()
        }
    }

    val dragModifier = if (dragEnabled &&
        phase != SwipePhase.EXITING && phase != SwipePhase.COLLAPSING
    ) {
        Modifier.pointerInput(card.id, gesture, revealOpen) {
            awaitPointerEventScope {
                while (true) {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    IslandState.notePreviewTouch()
                    val downPos = down.position
                    val sliderRect = SliderBoundsRegistry.rect(card.id)
                    val padPx = 12.dp.toPx()
                    val downOnSlider = sliderRect != null &&
                        SwipeDismissLogic.downInsideSlider(
                            downX = downPos.x, downY = downPos.y,
                            left = sliderRect.left - wrapperPos.value.x,
                            top = sliderRect.top - wrapperPos.value.y,
                            right = sliderRect.right - wrapperPos.value.x,
                            bottom = sliderRect.bottom - wrapperPos.value.y,
                            pad = padPx
                        )
                    val wasOpen = revealOpen
                    val startOffsetPx = offsetPx
                    var locked = false
                    var dead = downOnSlider
                    hapticArmed = true
                    velocityTracker.resetTracking()
                    velocityTracker.addPosition(down.uptimeMillis, downPos)
                    if (wasOpen) IslandState.touchReveal()
                    var finished = false
                    while (!finished) {
                        val event = awaitPointerEvent()
                        if (event.changes.size > 1 && locked) {
                            // Multi-touch: settle pre-gesture state.
                            if (live) settleReveal(wasOpen)
                            else springBack()
                            finished = true
                            break
                        }
                        val change = event.changes
                            .firstOrNull { it.id == down.id }
                        if (change == null) {
                            if (locked) {
                                if (live) settleReveal(wasOpen)
                                else springBack()
                            }
                            finished = true
                            break
                        }
                        if (change.changedUpOrCanceled()) {
                            if (locked) {
                                change.consume()
                                velocityTracker.addPosition(
                                    change.uptimeMillis, change.position
                                )
                                val velocityPx = try {
                                    velocityTracker.calculateVelocity().x
                                } catch (e: Exception) { 0f }
                                val velocityDp = with(density) {
                                    velocityPx.toDp().value
                                }
                                when {
                                    live -> {
                                        val decision =
                                            LiveRevealLogic.decide(
                                                wasOpen,
                                                with(density) {
                                                    offsetPx.toDp().value
                                                },
                                                velocityDp
                                            )
                                        settleReveal(
                                            decision ==
                                                LiveRevealLogic
                                                    .RevealRelease.OPEN,
                                            velocityPx
                                        )
                                    }
                                    direct -> {
                                        val decision =
                                            SwipeDismissLogic.decide(
                                                offsetDp = with(density) {
                                                    offsetPx.toDp().value
                                                },
                                                velocityDpPerSec = velocityDp,
                                                cardWidthDp = cardWidthDp,
                                                dismissible = true
                                            )
                                        val fling = kotlin.math.abs(
                                            velocityDp
                                        ) >= SwipeDismissLogic
                                            .FLING_DP_PER_SEC
                                        when (decision) {
                                            SwipeDismissLogic.Release
                                                .DISMISS_LEFT ->
                                                startDismiss(
                                                    -1f, fling,
                                                    velocityPx
                                                )
                                            SwipeDismissLogic.Release
                                                .DISMISS_RIGHT ->
                                                startDismiss(
                                                    1f, fling,
                                                    velocityPx
                                                )
                                            SwipeDismissLogic.Release
                                                .SPRING_BACK ->
                                                springBack(velocityPx)
                                        }
                                    }
                                    else -> springBack(velocityPx)
                                }
                            }
                            finished = true
                        } else if (!dead) {
                            val dx = change.position.x - downPos.x
                            val dy = change.position.y - downPos.y
                            if (!locked) {
                                when (GestureArbiter.lock(
                                    dx / this.density, dy / this.density,
                                    viewConfiguration.touchSlop / this.density
                                )) {
                                    GestureArbiter.Lock.HORIZONTAL -> {
                                        locked = true
                                        // Grabbing a settling
                                        // card takes the offset
                                        // over; the spring must
                                        // not fight the finger.
                                        scope.launch {
                                            offsetAnim.stop()
                                        }
                                        phase = SwipePhase.DRAGGING
                                        CardDragState.dragging = true
                                        DiagLog.log(
                                            DiagLog.STATE,
                                            "gestureLock src=card dir=horizontal"
                                        )
                                    }
                                    GestureArbiter.Lock.VERTICAL -> {
                                        dead = true
                                        if (IslandState.state.value
                                                .revealedCardKey != null
                                        ) {
                                            IslandState.setRevealed(null)
                                            DiagLog.log(
                                                DiagLog.STATE,
                                                "liveReveal close reason=scroll"
                                            )
                                        }
                                        DiagLog.log(
                                            DiagLog.STATE,
                                            "gestureLock src=card dir=vertical"
                                        )
                                    }
                                    GestureArbiter.Lock.NONE -> {}
                                }
                            }
                            if (locked) {
                                change.consume()
                                velocityTracker.addPosition(
                                    change.uptimeMillis, change.position
                                )
                                val rawDp = with(density) {
                                    (startOffsetPx + dx).toDp().value
                                }
                                offsetPx = when {
                                    direct -> startOffsetPx + dx
                                    live -> with(density) {
                                        LiveRevealLogic.dragOffsetDp(rawDp)
                                            .dp.toPx()
                                    }
                                    else -> PillGestureReducer
                                        .cappedResistedOffset(
                                            startOffsetPx + dx,
                                            with(density) {
                                                AnimTokens
                                                    .CARD_RUBBER_CAP_DP
                                                    .dp.toPx()
                                            }
                                        )
                                }
                                val nowDp = with(density) {
                                    offsetPx.toDp().value
                                }
                                val threshold = when {
                                    direct -> SwipeDismissLogic
                                        .thresholdDp(cardWidthDp)
                                    live -> LiveRevealLogic
                                        .OPEN_THRESHOLD_DP
                                    else -> Float.MAX_VALUE
                                }
                                val crossed = if (direct) {
                                    kotlin.math.abs(nowDp) >= threshold
                                } else nowDp >= threshold
                                if (hapticArmed && crossed) {
                                    hapticArmed = false
                                    Actions.haptic(context)
                                } else if (
                                    kotlin.math.abs(nowDp) <
                                    0.9f * threshold
                                ) {
                                    hapticArmed = true
                                }
                            }
                        }
                    }
                }
            }
        }
    } else Modifier

    val semanticsModifier = if (direct || live) {
        Modifier.semantics {
            customActions = listOf(
                CustomAccessibilityAction("Dismiss") {
                    startDismiss(1f, false)
                    true
                }
            )
        }
    } else Modifier

    // Tap-elsewhere observer (Initial pass): a tap on another card
    // while a reveal is open closes the reveal and is consumed.
    val tapElsewhereModifier = Modifier.pointerInput(revealKey) {
        awaitPointerEventScope {
            while (true) {
                val down = awaitFirstDown(
                    requireUnconsumed = false,
                    pass = androidx.compose.ui.input.pointer
                        .PointerEventPass.Initial
                )
                val openKey = IslandState.state.value.revealedCardKey
                if (openKey != null && openKey != revealKey) {
                    var moved = false
                    var finished = false
                    while (!finished) {
                        val event = awaitPointerEvent(
                            androidx.compose.ui.input.pointer
                                .PointerEventPass.Initial
                        )
                        val change = event.changes
                            .firstOrNull { it.id == down.id }
                        if (change == null) {
                            finished = true
                        } else if (change.changedUpOrCanceled()) {
                            if (!moved) {
                                change.consume()
                                IslandState.setRevealed(null)
                                DiagLog.log(
                                    DiagLog.STATE,
                                    "liveReveal close reason=tapElsewhere"
                                )
                            }
                            finished = true
                        } else {
                            val dx = change.position.x - down.position.x
                            val dy = change.position.y - down.position.y
                            if (GestureArbiter.lock(
                                    dx / this.density, dy / this.density,
                                    viewConfiguration.touchSlop / this.density
                                ) != GestureArbiter.Lock.NONE
                            ) {
                                moved = true
                                IslandState.setRevealed(null)
                                finished = true
                            }
                        }
                    }
                }
            }
        }
    }

    Box(
        Modifier
            .fillMaxWidth()
            .layout { measurable, constraints ->
                // collapseFraction read in layout phase only:
                // no recomposition per collapse frame.
                val hPx = (fullHeightDp * collapseFraction *
                    heightFraction()).dp.roundToPx()
                val placeable = measurable.measure(
                    constraints.copy(
                        minHeight = hPx, maxHeight = hPx
                    )
                )
                layout(placeable.width, hPx) {
                    placeable.placeRelative(0, 0)
                }
            }
            .clipToBounds()
            .onGloballyPositioned {
                // Plain holder (not snapshot state) read only by
                // the slider-zone pointer check; guard the write
                // so unchanged layout passes do no work. Audit
                // note: this was already recomposition-free.
                val pos = it.positionInWindow()
                if (wrapperPos.value != pos) wrapperPos.value = pos
            }
            .graphicsLayer {
                alpha = cardAlpha()
                translationY = risePx()
                this.scaleY = scaleY()
            }
            .then(tapElsewhereModifier)
    ) {
        // Reveal tray behind the card (live cards only).
        if (live) {
            run {
                Box(
                    Modifier
                        .offset(y = gapDp.dp)
                        .size(
                            LiveRevealLogic.REVEAL_WIDTH_DP.dp,
                            cardHeightOnlyDp.dp
                        )
                        .background(
                            androidx.compose.ui.graphics.Brush
                                .horizontalGradient(
                                    listOf(
                                        Color(0xFFFF2D55).copy(
                                            alpha = 0.16f
                                        ),
                                        Color.Transparent
                                    )
                                )
                        )
                        .graphicsLayer {
                            val f = LiveRevealLogic.fraction(
                                offsetPx / density.density
                            )
                            alpha = trayFade.value *
                                LiveRevealLogic.trayAlpha(f)
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier
                            .graphicsLayer {
                                val f = LiveRevealLogic.fraction(
                                    offsetPx / density.density
                                )
                                val scale = LiveRevealLogic.trayScale(f)
                                scaleX = scale; this.scaleY = scale
                                translationX =
                                    LiveRevealLogic.trayTranslationDp(f) *
                                        density.density
                                alpha = LiveRevealLogic.trayAlpha(f)
                            }
                            .then(
                                if (revealOpen) {
                                    Modifier.semantics {
                                        contentDescription =
                                            "Dismiss ${card.type.key} card"
                                    }
                                } else Modifier.clearAndSetSemantics {}
                            )
                            .clickable(
                                interactionSource = remember {
                                    MutableInteractionSource()
                                },
                                indication = null
                            ) {
                                Actions.haptic(context)
                                DiagLog.log(
                                    DiagLog.STATE,
                                    "liveReveal xTap type=${card.type.key}"
                                )
                                startDismiss(1f, false)
                            }
                            .padding(vertical = 6.dp)
                    ) {
                        Box(
                            Modifier.size(44.dp)
                                .clip(
                                    androidx.compose.foundation.shape
                                        .CircleShape
                                )
                                .background(Color(0xFFFF2D55)),
                            contentAlignment = Alignment.Center
                        ) {
                            GlyphIcon(Glyph.CLOSE, Color.White, 20.dp)
                        }
                        Spacer(Modifier.height(6.dp))
                        androidx.compose.material3.Text(
                            "Dismiss",
                            color = Color.White.copy(
                                alpha = 0.85f
                            ),
                            fontFamily = IslandFont,
                            fontSize = androidx.compose.ui.unit.TextUnit(
                                11f,
                                androidx.compose.ui.unit.TextUnitType.Sp
                            ),
                            fontWeight =
                                androidx.compose.ui.text.font.FontWeight.Medium,
                            maxLines = 1, softWrap = false
                        )
                    }
                }
            }
        }
        Box(
            Modifier.fillMaxWidth()
                .graphicsLayer {
                    // offsetPx read ONLY here (layer phase):
                    // drag frames never recompose the card.
                    val offsetDp = offsetPx / density.density
                    alpha = when {
                        phase == SwipePhase.EXITING ||
                            phase == SwipePhase.COLLAPSING ->
                            exitAlpha.value
                        direct -> SwipeDismissLogic.dragAlpha(
                            offsetDp, cardWidthDp
                        )
                        else -> 1f
                    }
                    translationX = offsetPx
                    val squash = when {
                        direct -> 1f
                        live -> 1f - 0.005f *
                            ((offsetDp - LiveRevealLogic.REVEAL_WIDTH_DP)
                                .coerceAtLeast(0f) /
                                LiveRevealLogic.OVERSHOOT_CAP_DP)
                                .coerceIn(0f, 1f)
                        else -> 1f - 0.005f *
                            (kotlin.math.abs(offsetDp) /
                                AnimTokens.CARD_RUBBER_CAP_DP)
                                .coerceIn(0f, 1f)
                    }
                    scaleX = squash
                }
                .then(glowObserver)
                .then(glowDraw)
                .then(dragModifier)
                .then(semanticsModifier)
                .then(
                    if (index > 0 && !revealOpen) {
                        Modifier.clickable(
                            interactionSource = remember {
                                MutableInteractionSource()
                            },
                            indication = null
                        ) {
                            if (IslandState.state.value
                                    .revealedCardKey != null
                            ) {
                                IslandState.setRevealed(null)
                            } else {
                                onBringToTop()
                            }
                        }
                    } else Modifier
                )
        ) {
            Column {
                if (index > 0) Spacer(Modifier.height(gapDp.dp))
                StableIslandCard(CardHolder(card), condensed, index == 0)
            }
        }
    }
}

/**
 * Stadium (pill) perimeter path starting at top-centre, going clockwise:
 * top edge rightwards, right cap, bottom edge leftwards, left cap.
 * Used for the charging progress arc (gap lands top-left below 100%).
 */
private fun stadiumPerimeterPath(size: Size, inset: Float): Path {
    val x0 = inset
    val y0 = inset
    val x1 = size.width - inset
    val y1 = size.height - inset
    val r = (y1 - y0) / 2f
    return Path().apply {
        moveTo(size.width / 2f, y0)
        lineTo(x1 - r, y0)
        arcTo(Rect(x1 - 2f * r, y0, x1, y1), -90f, 180f, false)
        lineTo(x0 + r, y1)
        arcTo(Rect(x0, y0, x0 + 2f * r, y1), 90f, 180f, false)
        close()
    }
}

private enum class CutoutSource { REAL, SYNTHETIC, NONE_CONFIRMED, UNKNOWN }

private data class CutoutInfo(
    val centreXD: Float?,
    val centreYD: Float?,
    val bottomDp: Float,
    val safeInsetTopDp: Float,
    val rectsDp: List<PillCutoutLogic.RectDp> = emptyList(),
    val source: CutoutSource = CutoutSource.UNKNOWN
)

private fun cutoutInfo(view: View, context: Context): CutoutInfo {
    val density = context.resources.displayMetrics.density
    if (Build.VERSION.SDK_INT < 28) {
        return CutoutInfo(null, null, 0f, 0f, source = CutoutSource.UNKNOWN)
    }
    val insets = try { view.rootWindowInsets } catch (e: Exception) { null }
        ?: return CutoutInfo(
            null, null, 0f, 0f, source = CutoutSource.UNKNOWN
        )
    val cutout = insets.displayCutout
    val safeTop = (cutout?.safeInsetTop ?: 0) / density
    val rects = PillCutoutLogic.topEdgeRects(
        cutout?.boundingRects
            ?.filter { !it.isEmpty }
            ?.map {
                PillCutoutLogic.RectDp(
                    it.left / density, it.top / density,
                    it.right / density, it.bottom / density
                )
            } ?: emptyList())
    if (rects.isEmpty()) {
        return CutoutInfo(
            null, null, 0f, safeTop,
            source = if (safeTop > 0f) {
                CutoutSource.SYNTHETIC
            } else CutoutSource.NONE_CONFIRMED
        )
    }
    // Centre/bottom keep current behaviour: rect nearest top-centre.
    val screenW = context.resources.displayMetrics.widthPixels / density
    val centreRect = rects.minByOrNull {
        kotlin.math.abs((it.left + it.right) / 2f - screenW / 2f) +
            it.top
    }
    return CutoutInfo(
        centreXD = centreRect?.let { (it.left + it.right) / 2f },
        centreYD = centreRect?.let { (it.top + it.bottom) / 2f },
        bottomDp = centreRect?.bottom ?: 0f,
        safeInsetTopDp = safeTop,
        rectsDp = rects,
        source = CutoutSource.REAL
    )
}

private fun statusBarHeightDp(context: Context): Float {
    val resId = context.resources.getIdentifier("status_bar_height", "dimen", "android")
    return if (resId > 0) {
        context.resources.getDimensionPixelSize(resId) /
            context.resources.displayMetrics.density
    } else 36f
}

/** Structure-only pill-tap branch diag (audit item 6):
 *  branch name, card type, counts — never content or package. */
private fun pillTapBranchDiag(branch: String, state: IslandUiState) {
    DiagLog.log(DiagLog.WINDOW,
        "pillTapDiag onPillTap branch=$branch " +
            "expanded=${state.expanded} sheet=${state.sheet} " +
            "cards=${state.cards.size} " +
            "currentType=${state.currentType} " +
            "capsule=${state.capsule != null}")
}

private fun onPillTap(context: Context) {
    // A tap acknowledges a completion chime: cut it now
    // (no-op when nothing is playing).
    CompletionSounds.stop()
    val state = IslandState.state.value
    if (state.capsule != null) {
        // Capsule showing: shortcut only, sheet actions suppressed (spec)
        if (Prefs.singleTapEnabled) {
            val action = Prefs.singleTapAction
            val sheetActions = setOf(
                "toolbox",
                "volume_card", "brightness_card", "cycle_volume_modes", "toggle_flashlight"
            )
            if (action !in sheetActions) {
                pillTapBranchDiag("capsule-shortcut", state)
                Handler(Looper.getMainLooper()).postDelayed(
                    { Actions.run(context, action) }, 90
                )
            } else {
                pillTapBranchDiag("capsule-sheet-action-ignored", state)
                Actions.haptic(context)
            }
        } else {
            pillTapBranchDiag("capsule-disabled", state)
            Actions.haptic(context) // feedback: ignored by design, not dead
        }
        return
    }
    if (state.cards.isEmpty()) {
        // v4.2.49 idle pill tap: pet expands its card,
        // otherwise Toolbox (owner spec).
        if (Prefs.petEnabled) {
            pillTapBranchDiag("idle-pet-expand", state)
            val snap = BatterySnapshot.read(context)
            val cal = java.util.Calendar.getInstance()
            IslandState.upsertCard(
                V449Cards.idleCard(
                    timeText = IdleLogic.formatTime(
                        cal.get(java.util.Calendar.HOUR_OF_DAY),
                        cal.get(java.util.Calendar.MINUTE),
                        android.text.format.DateFormat
                            .is24HourFormat(context)),
                    batteryPct = snap?.first ?: -1,
                    charging = snap?.second ?: false
                ),
                stealIfNew = true
            )
            IslandState.setExpanded(true)
            return
        }
        if (Prefs.idlePillEnabled) {
            pillTapBranchDiag("idle-toolbox", state)
            Actions.run(context, "toolbox")
            return
        }
        pillTapBranchDiag(
            if (Prefs.singleTapEnabled) "empty-shortcut" else "empty-noop",
            state)
        if (Prefs.singleTapEnabled) Actions.run(context, Prefs.singleTapAction)
        return
    }
    // OTP Deleted · Undo pill: tap restores, never expands.
    val current = state.currentCard
    if (current?.type == CardType.OTP &&
        current.extra["undo"] == "true"
    ) {
        pillTapBranchDiag("otp-undo", state)
        GlimpseHub.undoOtpDismiss(context, current)
        return
    }
    // Completed download: tap opens the file (the completion
    // notification's contentIntent), like tapping its shade
    // entry. Island card goes; shade entry is only ever removed
    // by the app's own auto-cancel flag, never by us. An explicit
    // per-app "none" tap setting still wins.
    if (current?.type == CardType.PROGRESS &&
        current.percent >= 100 &&
        current.extra["failed"] != "true" &&
        !current.isPreview &&
        Prefs.appTapAction(current.packageName) != "none"
    ) {
        if (fireContentIntent(context, current, "progress_open_file")) {
            pillTapBranchDiag("progress-open-file", state)
            Actions.haptic(context)
            IslandState.removeCard(current.id)
            return
        }
        // No intent and app won't launch: fall through to expand.
    }
    // v4.2.31 per-app tap behaviour.
    when (Prefs.appTapAction(current?.packageName ?: "")) {
        "none" -> {
            pillTapBranchDiag("per-app-none", state)
            Actions.haptic(context); return
        }
        "open" -> {
            val pkg = current?.packageName ?: ""
            val intent = if (pkg.isNotBlank()) {
                context.packageManager.getLaunchIntentForPackage(pkg)
            } else null
            var opened = false
            if (intent != null) {
                opened = BalLaunch.startActivity(context, intent)
            }
            if (!opened && current?.contentIntent != null) {
                opened = BalLaunch.send(context, current.contentIntent)
            }
            if (opened) {
                pillTapBranchDiag("per-app-open", state)
                Actions.haptic(context); return
            }
        }
    }
    pillTapBranchDiag("expand", state)
    IslandState.setExpanded(true)
}

private fun onPillLongPress(context: Context) {
    val state = IslandState.state.value
    val current = state.currentCard
    var opened = false
    if (current != null && state.capsule == null) {
        when (current.type) {
            // OTP pill long-press = copy immediately (power path).
            CardType.OTP -> {
                if (GlimpseHub.copyOtp(context, current.id)) {
                    Actions.haptic(context)
                    return
                }
            }
            CardType.MEDIA -> {
                // openApp is Unit + seek/debounce-suppressing:
                // never claim opened=true here. Haptic + return
                // (no Toolbox over a media open attempt); honest
                // opened result needs openApp to return Boolean
                // (media-open workstream).
                MediaSource.openApp(context)
                Actions.haptic(context)
                return
            }
            else -> {
                // Completed download: open the file itself, not
                // just the app (contentIntent first).
                if (current.type == CardType.PROGRESS &&
                    current.percent >= 100 &&
                    current.extra["failed"] != "true" &&
                    !current.isPreview
                ) {
                    opened = fireContentIntent(
                        context, current, "progress_open_file_lp"
                    )
                    if (opened) IslandState.removeCard(current.id)
                }
                val pkg = current.packageName
                if (!opened && pkg.isNotBlank()) {
                    val intent = context.packageManager.getLaunchIntentForPackage(pkg)
                    if (intent != null) {
                        opened = BalLaunch.startActivity(context, intent)
                    }
                }
                if (!opened && current.contentIntent != null) {
                    opened = BalLaunch.send(context, current.contentIntent)
                }
            }
        }
    }
    if (opened) {
        Actions.haptic(context)
        return
    }
    // v4.2.32: Toolbox opens only when it is the selected
    // long-press action (idle notch/pill); a previously
    // chosen action runs instead and never opens Toolbox;
    // long-press disabled opens nothing.
    when (LongPressLogic.decide(
        enabled = Prefs.longPressEnabled,
        action = Prefs.longPressAction,
        idle = state.cards.isEmpty(),
        capsule = state.capsule != null
    )) {
        LongPressLogic.Outcome.TOOLBOX ->
            ToolboxHub.open(context)
        LongPressLogic.Outcome.ACTION ->
            Actions.run(context, Prefs.longPressAction)
        LongPressLogic.Outcome.NONE -> Actions.haptic(context)
    }
}

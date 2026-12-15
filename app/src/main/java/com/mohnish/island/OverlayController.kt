package com.mohnish.island

import android.animation.ValueAnimator
import android.app.KeyguardManager
import android.content.BroadcastReceiver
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
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import kotlinx.coroutines.launch
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.draw.shadow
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
 * Two-window overlay shell (measured-reference architecture, reference measurement A3/C1):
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
object OverlayController {
    private var visualView: ComposeView? = null
    private var touchView: PillTouchView? = null
    private var owners: OverlayOwners? = null
    private var windowManager: WindowManager? = null
    private var appContext: Context? = null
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

    // Latest pill geometry from composition (dp), for the touch window.
    @Volatile private var pillCentreXD = 180f
    @Volatile private var pillTopDp = 8f
    @Volatile private var pillWidthDp = IslandGeometry.PILL_WIDTH_DP
    @Volatile private var pillHeightDp = IslandGeometry.PILL_HEIGHT_DP
    @Volatile private var touchWanted = true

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
        DiagLog.log(DiagLog.A11Y, "accessibility bound; force-recreating windows")
        // Force recreate on every bind transition (root cause 1): a
        // previous unbind may have left windows the system removed.
        attach(context, forceRecreate = true)
    }

    fun onAccessibilityUnbound() {
        DiagLog.log(DiagLog.A11Y, "accessibility unbound/destroyed")
        val wasBound = accessibilityBound
        accessibilityBound = false
        accessibilityContext = null
        if (!wasBound && visualView != null &&
            windowTypeUsed == WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        ) return // duplicate unbind/destroy: already on fallback
        appContext?.let {
            attach(it, forceRecreate = true)
            if (Prefs.masterEnabled) IslandService.scheduleRestart(it, 400)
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

    /** Granted in Settings but the service is not connected: the user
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

    fun refreshVisibility() {
        if (visualView == null) appContext?.let { attach(it) }
        val st = IslandState.state.value
        if (!st.expanded && st.sheet == null) {
            touchWanted = true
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
            val visual = ComposeView(windowContext).apply {
                setViewTreeLifecycleOwner(own)
                setViewTreeViewModelStoreOwner(own)
                setViewTreeSavedStateRegistryOwner(own)
                setContent { IslandRoot() }
            }
            val touch = PillTouchView(windowContext)
            try {
                wm.addView(visual, visualParams(type))
                try {
                    wm.addView(touch, touchParams(type))
                } catch (e: Exception) {
                    try { wm.removeView(visual) } catch (_: Exception) {}
                    throw e
                }
            } catch (e: Exception) {
                lastAttachError = "addView type=$type: ${e.javaClass.simpleName}: ${e.message}"
                DiagLog.log(DiagLog.WINDOW, "attach FAILED type=$type ${e.javaClass.simpleName}: ${e.message}")
                own.destroy()
                continue
            }
            windowManager = wm
            owners = own
            visualView = visual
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
            DiagLog.log(DiagLog.WINDOW, "attached type=$type bound=$accessibilityBound canDrawOverlays=${Settings.canDrawOverlays(app)}")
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
        val margin = IslandGeometry.TOUCH_MARGIN_DP
        val widthDp = pillWidthDp + margin * 2
        val heightDp = pillHeightDp + 8f
        return baseParams(type, WindowSpec.TOUCH_FLAGS).apply {
            width = (widthDp * density).roundToInt()
            height = (heightDp * density).roundToInt()
            x = ((pillCentreXD - widthDp / 2f) * density).roundToInt()
            y = ((pillTopDp - 4f) * density).roundToInt()
        }
    }

    @Synchronized
    private fun detachInternal() {
        val wm = windowManager
        touchView?.let { try { wm?.removeView(it) } catch (_: Exception) {} }
        visualView?.let { try { wm?.removeView(it) } catch (_: Exception) {} }
        owners?.destroy()
        visualView = null
        touchView = null
        owners = null
        windowTypeUsed = null
    }

    fun detach() = detachInternal()

    /** React the moment the user toggles Accessibility in Settings. */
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
                            if (Prefs.masterEnabled) {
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

    private fun startGatePolling(context: Context) {
        if (gatePoller != null) return // one watchdog only, even across re-attach
        if (!gateReceiverRegistered) {
            gateReceiverRegistered = true
            val receiver = object : BroadcastReceiver() {
                override fun onReceive(c: Context, intent: Intent) = updateGate(context)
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
                pollerTicks++
                if (Prefs.masterEnabled) {
                    // Periodic recheck: if the accessibility service
                    // connects late (or ColorOS finally rebinds it),
                    // migrate off the fallback window automatically.
                    val wasBound = accessibilityBound
                    reconcileAccessibility()
                    val canOverlay = Settings.canDrawOverlays(context)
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
                    if (pollerTicks % 60 == 0) {
                        IslandService.armCrashNet(context)
                    }
                    // Visibility mismatch heal.
                    val stNow = IslandState.state.value
                    val expectedVisible = stNow.masterEnabled && !stNow.gateHidden &&
                        (stNow.hasActivity || Prefs.singleTapEnabled ||
                            Prefs.longPressEnabled)
                    val actualVisible = visualView?.visibility == View.VISIBLE
                    if (visualView != null && expectedVisible != actualVisible) {
                        updateVisibility()
                    }
                }
                // Touch watchdog: collapsed/idle => visual window MUST be
                // FLAG_NOT_TOUCHABLE; never block the user's phone.
                val st = IslandState.state.value
                if (!st.expanded && st.sheet == null && st.replyCardId == null &&
                    lastVisualFlags != -1 &&
                    lastVisualFlags and WindowSpec.FLAG_NOT_TOUCHABLE == 0
                ) {
                    Log.w(TAG, "touch watchdog: forcing visual window not-touchable")
                    updateVisualWindow(expandedIn = false, progress = 0f, replying = false)
                }
                updateGate(context)
                handler.postDelayed(this, 1000) // 1s: less battery blame than 250ms
            }
        }
        gatePoller = poller
        handler.post(poller)
    }

    private fun updateGate(context: Context) {
        val pm = context.getSystemService(PowerManager::class.java)
        val km = context.getSystemService(KeyguardManager::class.java)
        val screenOn = pm?.isInteractive ?: true
        val locked = km?.isKeyguardLocked ?: false
        val hidden = !screenOn || (locked && !Prefs.showOnLockScreen) || panelGateActive()
        IslandState.setGateHidden(hidden)
        updateVisibility()
    }

    private fun updateVisibility() {
        val visual = visualView ?: return
        val s = IslandState.state.value
        val shortcutsArmed = Prefs.singleTapEnabled || Prefs.longPressEnabled
        val visible = s.masterEnabled && !s.gateHidden &&
            (s.hasActivity || shortcutsArmed)
        handler.post {
            visual.visibility = if (visible) View.VISIBLE else View.GONE
            touchView?.visibility =
                if (visible && touchWanted) View.VISIBLE else View.GONE
        }
    }

    /** Composition reports pill geometry; touch window follows (change-checked). */
    fun updateTouchGeometry(centreXD: Float, topDp: Float, widthDp: Float, heightDp: Float) {
        pillCentreXD = centreXD
        pillTopDp = topDp
        pillWidthDp = widthDp
        pillHeightDp = heightDp
        applyTouchRect(force = false)
    }

    private fun applyTouchRect(force: Boolean) {
        val touch = touchView ?: return
        val wm = windowManager ?: return
        val type = windowTypeUsed ?: return
        val params = touchParams(type)
        val rect = intArrayOf(params.x, params.y, params.width, params.height)
        if (!force && rect.contentEquals(lastTouchRect)) return
        lastTouchRect = rect
        handler.post {
            try {
                if (touch.parent != null) wm.updateViewLayout(touch, params)
            } catch (e: Exception) {
                Log.e(TAG, "touch updateViewLayout failed", e)
            }
        }
    }

    fun setTouchEnabled(enabled: Boolean) {
        if (touchWanted == enabled) return
        touchWanted = enabled
        updateVisibility()
    }

    /**
     * Expanded/collapsed visual-window state. Coalesced: at most one
     * pending runnable, quantised dim/blur, skipped when unchanged.
     */
    fun updateVisualWindow(expandedIn: Boolean, progress: Float, replying: Boolean) {
        val visual = visualView ?: return
        val wm = windowManager ?: return
        val context = appContext ?: return
        // P0 failsafe (user: whole-screen touch died after stopping a
        // screen recording): the MATCH_PARENT visual window may be
        // touchable ONLY while state is truly expanded/sheet/replying.
        // A stuck morph progress must never keep it touchable.
        val st = IslandState.state.value
        val expanded = expandedIn &&
            (st.expanded || st.sheet != null || st.replyCardId != null)
        val q = MorphMath.quantiseProgress(progress)
        val flags = if (expanded) {
            WindowSpec.visualExpandedFlags(q, Build.VERSION.SDK_INT, replying)
        } else {
            WindowSpec.VISUAL_COLLAPSED_FLAGS
        }
        val dim = if (expanded) 0.18f * q else 0f
        val blur = if (expanded && Build.VERSION.SDK_INT >= 31) {
            (context.resources.displayMetrics.density * 16 * q).toInt()
        } else 0
        if (flags == lastVisualFlags && dim == lastVisualDim && blur == lastVisualBlur) return
        lastVisualFlags = flags; lastVisualDim = dim; lastVisualBlur = blur
        pendingVisualUpdate?.let { handler.removeCallbacks(it) }
        val update = Runnable {
            val params = visual.layoutParams as? WindowManager.LayoutParams ?: return@Runnable
            params.flags = flags
            params.dimAmount = dim
            if (Build.VERSION.SDK_INT >= 31) params.blurBehindRadius = blur
            try {
                if (visual.parent != null) wm.updateViewLayout(visual, params)
            } catch (e: Exception) {
                DiagLog.log(
                    DiagLog.WINDOW,
                    "visual updateViewLayout failed ${e.javaClass.simpleName}; re-attaching"
                )
                detachInternal()
                appContext?.let { attach(it, forceRecreate = true) }
            }
        }
        pendingVisualUpdate = update
        handler.post(update)
    }

    internal fun pillWidthPx(): Float {
        val density = appContext?.resources?.displayMetrics?.density ?: 2f
        return pillWidthDp * density
    }

    internal fun pillBoundsInTouchWindow(): FloatArray {
        // left, top, right, bottom (px) of the pill inside the touch window
        val density = appContext?.resources?.displayMetrics?.density ?: 2f
        val marginPx = IslandGeometry.TOUCH_MARGIN_DP * density
        return floatArrayOf(
            marginPx, 4f * density,
            marginPx + pillWidthDp * density, (4f + pillHeightDp) * density
        )
    }
}

/** Plain-View pill touch rect feeding the unified gesture machine. */
private class PillTouchView(context: Context) : View(context) {
    private val handler = Handler(Looper.getMainLooper())
    private var lastX = 0f
    private var lastY = 0f
    private var springAnimator: ValueAnimator? = null

    private val reducer = PillGestureReducer(
        pillWidthPx = { OverlayController.pillWidthPx() },
        touchSlopPx = android.view.ViewConfiguration.get(context).scaledTouchSlop.toFloat(),
        tapMovePx = 12f * resources.displayMetrics.density
    )

    private val longPressRunnable = Runnable {
        dispatch(reducer.onLongPressTimeout(lastX, lastY))
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val b = OverlayController.pillBoundsInTouchWindow()
                val pad = 6f * resources.displayMetrics.density
                if (event.x < b[0] - pad || event.x > b[2] + pad ||
                    event.y < b[1] - pad || event.y > b[3] + pad
                ) {
                    return false // outside the pill: not our gesture
                }
                springAnimator?.cancel()
                lastX = event.x; lastY = event.y
                reducer.onDown(event.x, event.y, event.eventTime)
                handler.removeCallbacks(longPressRunnable)
                handler.postDelayed(longPressRunnable, 400)
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                lastX = event.x; lastY = event.y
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
                    )
                )
                return true
            }
            MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_OUTSIDE -> {
                handler.removeCallbacks(longPressRunnable)
                dispatch(reducer.onCancel())
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    private fun dispatch(effect: GestureEffect) {
        when (effect) {
            is GestureEffect.None -> {}
            is GestureEffect.DragOffset ->
                OverlayController.dragOffsetPx.floatValue = effect.offsetPx
            is GestureEffect.Tap -> onPillTap(context)
            is GestureEffect.LongPress -> onPillLongPress(context)
            is GestureEffect.Swap -> {
                IslandState.swapCurrent(effect.direction)
                Actions.haptic(context)
                springBack()
            }
            is GestureEffect.SpringBack -> {
                springBack()
                if (effect.tapAfter) onPillTap(context)
            }
        }
    }

    private fun springBack() {
        val from = OverlayController.dragOffsetPx.floatValue
        if (from == 0f) return
        springAnimator?.cancel()
        springAnimator = ValueAnimator.ofFloat(from, 0f).apply {
            // v4.2.1: 260ms FastOutSlowIn, no easeOutBack overshoot
            // (reference video swipe settle never passes centre / bounces).
            duration = 260
            interpolator = android.view.animation.PathInterpolator(
                0.4f, 0f, 0.2f, 1f
            )
            addUpdateListener {
                OverlayController.dragOffsetPx.floatValue = it.animatedValue as Float
            }
            start()
        }
    }
}

@Composable
private fun IslandRoot() {
    val state by IslandState.state.collectAsState()
    val context = LocalContext.current
    val density = LocalDensity.current
    val view = LocalView.current

    val expandedTarget = state.expanded && (state.cards.isNotEmpty() || state.sheet != null)
    val progress = remember { Animatable(0f) }
    var expanding by remember { androidx.compose.runtime.mutableStateOf(false) }

    LaunchedEffect(expandedTarget) {
        expanding = expandedTarget
        // v4.2.1 reference video-measured: expand shell 260ms, collapse 220ms
        // (collapse visibly faster), FastOutSlowIn, no overshoot.
        if (expandedTarget) {
            progress.animateTo(1f, tween(260, easing = FastOutSlowIn))
        } else if (progress.value > 0f) {
            progress.animateTo(0f, tween(220, easing = FastOutSlowIn))
        }
    }

    val s = progress.value
    val metrics = context.resources.displayMetrics
    val screenWidthDp = metrics.widthPixels / metrics.density
    val screenHeightDp = metrics.heightPixels / metrics.density
    val orientation = context.resources.configuration.orientation
    val profile = if (orientation == Configuration.ORIENTATION_LANDSCAPE) "landscape" else "portrait"
    val calib = remember(state.calibrationTick, profile) { Prefs.calibration(profile) }
    val effectiveCalib = if (calib.enabled) calib else Prefs.Calibration()

    // Cutout geometry (centre + bottom) for pill centring / expanded inset
    val cutout = remember(state.calibrationTick, profile) { cutoutInfo(view, context) }
    val statusBarDp = maxOf(statusBarHeightDp(context), cutout.safeInsetTopDp)

    val current = state.currentCard
    val capsule = state.capsule
    val idle = state.cards.isEmpty() && capsule == null && state.sheet == null

    // Uniform 136dp for every pill/capsule (user rule v4.2.2);
    // width spring now only glides calibration changes.
    val targetPillWidth = IslandGeometry.pillWidthDp(
        calibWidth = effectiveCalib.width,
        screenWidthDp = screenWidthDp
    )
    // Pill width glides on card/capsule change instead of jumping
    val pillWidthDp by animateFloatAsState(
        targetValue = targetPillWidth,
        // No overshoot (damping 1.0): 0.86 spring was the jiggle.
        animationSpec = spring(dampingRatio = 1.0f, stiffness = 380f, visibilityThreshold = 0.01f),
        label = "pillWidth"
    )
    val pillHeightDp = IslandGeometry.pillHeightDp(effectiveCalib.height)
    // Pill grow-in (v4.2.1 reference video): first appearance grows width-first
    // out of the cutout dot (~24dp) over 480ms LinearOutSlowIn, shell
    // opaque, content fades in only in the last ~180ms. Card swaps
    // (hasPill stays true) glide via the width spring instead.
    val hasPill = current != null || capsule != null
    val growIn = remember { Animatable(0f) }
    LaunchedEffect(hasPill) {
        if (hasPill) {
            growIn.snapTo(0f)
            growIn.animateTo(1f, tween(480, easing = LinearOutSlowIn))
        } else {
            growIn.snapTo(1f)
        }
    }
    val grownPillWidthDp = MorphMath.lerp(24f, pillWidthDp, growIn.value)
    val growContentAlpha = ((growIn.value - 0.30f) / 0.50f).coerceIn(0f, 1f)
    val pillTopDp = IslandGeometry.pillTopDp(
        cutout.centreYD, pillHeightDp, effectiveCalib.vertical, statusBarDp
    )
    val centreX = IslandGeometry.pillCentreXD(
        effectiveCalib.alignment, screenWidthDp, pillWidthDp,
        cutout.centreXD, effectiveCalib.horizontal
    )

    val expandedWidthDp = IslandGeometry.expandedWidthDp(screenWidthDp)
    val expandedTopDp = IslandGeometry.expandedTopDp(
        effectiveCalib.expandedBelowStatus, statusBarDp, cutout.bottomDp,
        effectiveCalib.vertical, pillTopDp
    )
    val ordered = state.orderedCards
    // Stack order (2026-12-14): shown/tapped activity full on top,
    // others below full height; condensed only beyond 3 cards or over
    // the height cap (bottom-up). Charging is never demoted just for
    // not being newest.
    val condensedFlags = StackLayout.condensedFlags(
        fullHeightsDp = ordered.map { cardHeightDp(it, condensed = false) },
        condensedHeightsDp = ordered.map { cardHeightDp(it, condensed = true) },
        capDp = screenHeightDp * 0.72f,
        gapDp = IslandGeometry.STACK_GAP_DP
    )
    val uncappedExpandedHeight = if (ordered.isEmpty()) 155f else {
        ordered.mapIndexed { index, card ->
            cardHeightDp(card, condensed = condensedFlags.getOrElse(index) { false })
        }.sum().toFloat() + IslandGeometry.STACK_GAP_DP * (ordered.size - 1)
    }
    // Video v4.1.0: 6-card stack covered 100% of the screen and trapped
    // touch. Cap the shell; the stack scrolls inside it.
    val targetExpandedHeight = uncappedExpandedHeight
        .coerceAtMost(screenHeightDp * 0.72f)
    // Stack height animates when cards arrive/leave while expanded
    val expandedHeightDp by animateFloatAsState(
        targetValue = targetExpandedHeight,
        animationSpec = tween(220, easing = FastOutSlowIn),
        label = "stackHeight"
    )

    // Burn-in drift, tweened 650ms (reference measurement B5) instead of stepping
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
    val burnOffsetDp by animateFloatAsState(
        targetValue = burnTarget,
        animationSpec = tween(650, easing = LinearOutSlowIn),
        label = "burnIn"
    )

    val t = MorphMath.geometryT(s)
    val widthDp = MorphMath.lerp(grownPillWidthDp, expandedWidthDp, t)
    val heightDp = MorphMath.lerp(pillHeightDp, expandedHeightDp, t)
    val topDp = MorphMath.lerp(pillTopDp, expandedTopDp, t)
    val radiusDp = MorphMath.lerp(pillHeightDp / 2f, IslandGeometry.CARD_RADIUS_DP, t)
    val dragDp = with(density) { OverlayController.dragOffsetPx.floatValue.toDp().value }
    val leftDp = centreX - widthDp / 2f +
        (burnOffsetDp + dragDp) * (1f - t.coerceIn(0f, 1f))

    val replying = state.replyCardId != null
    LaunchedEffect(centreX, pillTopDp, pillWidthDp, pillHeightDp) {
        OverlayController.updateTouchGeometry(centreX, pillTopDp, pillWidthDp, pillHeightDp)
    }
    LaunchedEffect(expandedTarget, MorphMath.quantiseProgress(s), replying) {
        OverlayController.updateVisualWindow(
            expandedIn = expandedTarget,
            progress = s,
            replying = replying
        )
        OverlayController.setTouchEnabled(!(expandedTarget || s > 0.02f))
    }

    val capsuleAlphaTarget = when (state.capsulePhase) {
        CapsulePhase.APPEARING, CapsulePhase.VISIBLE -> 1f
        CapsulePhase.DISAPPEARING -> 0f
        CapsulePhase.HIDDEN -> 1f
    }
    val capsuleAlpha by animateFloatAsState(
        targetValue = capsuleAlphaTarget,
        animationSpec = tween(
            when (state.capsulePhase) {
                CapsulePhase.APPEARING -> 650
                CapsulePhase.DISAPPEARING -> 850
                else -> 200
            }, easing = FastOutSlowIn
        ), label = "capsuleAlpha"
    )

    val shortcutsArmed = Prefs.singleTapEnabled || Prefs.longPressEnabled
    if (!state.masterEnabled || state.gateHidden ||
        (!state.hasActivity && !shortcutsArmed)
    ) {
        Box(Modifier.size(1.dp))
        return
    }
    if (idle) {
        // Idle draws nothing; the touch window still catches shortcuts.
        Box(Modifier.size(1.dp))
        return
    }

    val contentAlpha = MorphMath.contentAlpha(s, expanding)
    val pillAlpha = MorphMath.pillAlpha(s) * capsuleAlpha * growContentAlpha
    val shellAlpha = (1f - contentAlpha).coerceIn(0f, 1f)

    Box(Modifier.fillMaxSize()) {
        // Outside-tap collapse layer (only reachable while expanded:
        // collapsed visual window is NOT_TOUCHABLE)
        if (expandedTarget) {
            Box(
                Modifier.fillMaxSize().clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null
                ) {
                    if (state.sheet != null) IslandState.collapseSheet()
                    else IslandState.setExpanded(false)
                }
            )
        }

        val stackModifier = if (replying) {
            Modifier.align(Alignment.BottomCenter).imePadding().padding(bottom = 12.dp)
        } else {
            Modifier.offset {
                IntOffset(
                    with(density) { leftDp.dp.roundToPx() },
                    with(density) { topDp.dp.roundToPx() }
                )
            }
        }
        Box(
            stackModifier
                .size(widthDp.dp, heightDp.dp)
                .shadow(
                    MorphMath.lerp(6f, 12f, t.coerceIn(0f, 1f)).dp,
                    RoundedCornerShape(radiusDp.dp)
                )
                .clip(RoundedCornerShape(radiusDp.dp))
            // No shell tap-consume (v4.2.2 P0 gesture stack): it sat
            // between the window and every card button. Outside-tap
            // collapse is the sibling layer; shell gaps are card
            // area, taps there reach cards/buttons directly.
        ) {
            // Morph shell: centred on the pill throughout, coloured like
            // the top card (reference collapse is a dark-green shrink),
            // fades out as card content fades in. No offset shell.
            if (shellAlpha > 0.01f) {
                // Black shell for every type (v4.2.2 perceived-size
                // equalisation: green charging fill read as bigger).
                val shellColor = Color.Black
                Box(
                    Modifier.fillMaxSize()
                        .background(shellColor.copy(alpha = shellAlpha))
                )
            }
            // Expanded stack content (final size, clipped by morphing shell)
            if (contentAlpha > 0.01f && ordered.isNotEmpty()) {
                Column(
                    Modifier.size(expandedWidthDp.dp, expandedHeightDp.dp)
                        .alpha(contentAlpha)
                        .verticalScroll(rememberScrollState())
                ) {
                    ordered.forEachIndexed { index, card ->
                        key(card.id) {
                            val enter = remember { Animatable(0f) }
                            LaunchedEffect(expandedTarget, card.id) {
                                if (expandedTarget && index > 0) {
                                    enter.snapTo(0f)
                                    kotlinx.coroutines.delay(
                                        minOf(70L * index, 210L)
                                    )
                                    enter.animateTo(
                                        1f, tween(220, easing = FastOutSlowIn)
                                    )
                                } else {
                                    enter.snapTo(1f)
                                }
                            }
                            val cardAlpha = when {
                                index == 0 -> 1f
                                expanding -> enter.value
                                else -> ((s - 0.55f) / 0.45f).coerceIn(0f, 1f)
                            }
                            val risePx = with(density) {
                                (1f - enter.value) * 24.dp.toPx()
                            }
                            val dismissible = SwipeDismissLogic.isDismissible(
                                inNotificationStore =
                                    card.id in state.notificationActivities,
                                typeKey = card.type.key,
                                isOngoing = card.isOngoing,
                                isPreview = card.isPreview,
                                isCall = card.extra["call"] == "true",
                                hasSbnKey = card.extra["sbnKey"] != null,
                                clearable = card.extra["clearable"] == "true",
                                sheetOpen = state.sheet != null,
                                replying = replying
                            )
                            SwipeDismissCard(
                                card = card,
                                index = index,
                                condensed = condensedFlags.getOrElse(index) { false },
                                cardAlpha = cardAlpha,
                                risePx = if (expanding && index > 0) risePx else 0f,
                                cardWidthDp = expandedWidthDp,
                                dragEnabled = expandedTarget && s >= 0.99f &&
                                    state.sheet == null && !replying,
                                dismissible = dismissible,
                                hasSlider = SwipeDismissLogic.hasSlider(
                                    card.type.key,
                                    card.extra["sliderInteractive"] != "false"
                                ),
                                isLastCard = ordered.size == 1
                            )
                        }
                    }
                }
            }
            // Pill content layer, centred at pill size inside the shell
            if (pillAlpha > 0.01f) {
                Box(
                    Modifier.align(Alignment.TopCenter)
                        .requiredSize(pillWidthDp.dp, pillHeightDp.dp)
                        .alpha(pillAlpha)
                ) {
                    when {
                        capsule != null -> CapsuleContent(capsule)
                        current != null -> PillContent(current)
                        else -> Box(Modifier.fillMaxSize())
                    }
                }
                // Pill outline (measured reference values):
                // - charging: stadium perimeter arc from top-centre
                //   clockwise, trim -> percent/100 over 850ms
                //   FastOutSlowIn, NO track on the remainder, stroke
                //   stack glow a50/5.5dp + a120/3.6dp + core 2.0dp,
                //   discrete band tint, 720ms Linear colour sweep on
                //   band change (old colour ahead of the front), plus
                //   3.2s energy-flow comet.
                // - notification: app-colour arc sweeping in.
                // - sound-profile capsule: thick 2.5dp blue outline.
                if (s < 0.3f) {
                    val isChargingPill = capsule == null &&
                        current?.type == CardType.CHARGING
                    // Outline only: sound-profile capsule (2.5dp blue),
                    // charging arc, notification/progress arc. Other
                    // capsules plain black (reference).
                    val isSoundCapsule = capsule?.event?.name
                        ?.startsWith("SOUND_PROFILE") == true
                    val arcFraction = when {
                        capsule != null -> if (isSoundCapsule) 1f else 0f
                        isChargingPill -> PerimeterArc.fraction(current!!.percent)
                        current?.type == CardType.GRAVL -> 1f
                        current?.type == CardType.PROGRESS -> 1f
                        else -> 0f
                    }
                    val bandTint = if (isChargingPill) {
                        Color(ChargingColours.pillTintArgb(current!!.percent))
                    } else null
                    // Band-change colour sweep state.
                    var shownTint by remember { androidx.compose.runtime.mutableStateOf(bandTint) }
                    var sweepFrom by remember { androidx.compose.runtime.mutableStateOf<Color?>(null) }
                    val sweep = remember { Animatable(1f) }
                    LaunchedEffect(bandTint) {
                        if (bandTint != null && shownTint != null && bandTint != shownTint) {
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
                    val arcColor = when {
                        capsule != null -> Color(0xFF2FB9F0)
                        isChargingPill -> bandTint!!
                        current?.type == CardType.GRAVL -> current.accent
                        current?.type == CardType.PROGRESS -> Tokens.ProgressCyan
                        else -> Color.Transparent
                    }
                    // Charging arc sweeps 850ms; other outlines are
                    // full immediately (900ms re-sweep looked broken, D6).
                    val animatedArcState = animateFloatAsState(
                        targetValue = arcFraction,
                        animationSpec = tween(850, easing = FastOutSlowIn),
                        label = "pillArc"
                    )
                    val animatedArc = if (isChargingPill) {
                        animatedArcState.value
                    } else arcFraction
                    // Energy-flow phase: 3.2s Linear loop.
                    val flowTransition = androidx.compose.animation.core
                        .rememberInfiniteTransition(label = "energyFlow")
                    val flowPhase by flowTransition.animateFloat(
                        initialValue = 0f, targetValue = 1f,
                        animationSpec = androidx.compose.animation.core.infiniteRepeatable(
                            animation = tween(
                                3200,
                                easing = androidx.compose.animation.core.LinearEasing
                            ),
                            repeatMode = androidx.compose.animation.core.RepeatMode.Restart
                        ),
                        label = "flowPhase"
                    )
                    if (arcFraction > 0f) {
                        Canvas(
                            Modifier.align(Alignment.TopCenter)
                                .requiredSize(pillWidthDp.dp, pillHeightDp.dp)
                                .alpha(pillAlpha)
                        ) {
                            val inset = 3.dp.toPx()
                            val path = stadiumPerimeterPath(size, inset)
                            val measure = PathMeasure()
                            measure.setPath(path, false)
                            val length = measure.length
                            val filled = length * animatedArc.coerceIn(0f, 1f)
                            fun segment(from: Float, to: Float): Path {
                                val seg = Path()
                                if (to > from) measure.getSegment(
                                    from.coerceAtLeast(0f),
                                    to.coerceAtMost(length), seg, true
                                )
                                return seg
                            }
                            if (isChargingPill) {
                                val oldTint = sweepFrom
                                // Old colour ahead of the sweep front.
                                val baseColour = oldTint ?: arcColor
                                drawPath(
                                    segment(0f, filled),
                                    baseColour.copy(alpha = 50f / 255f),
                                    style = Stroke(5.5.dp.toPx(), cap = StrokeCap.Round)
                                )
                                drawPath(
                                    segment(0f, filled),
                                    baseColour.copy(alpha = 120f / 255f),
                                    style = Stroke(3.6.dp.toPx(), cap = StrokeCap.Round)
                                )
                                drawPath(
                                    segment(0f, filled), baseColour,
                                    style = Stroke(2.0.dp.toPx(), cap = StrokeCap.Round)
                                )
                                if (oldTint != null) {
                                    val front = filled * sweep.value
                                    drawPath(
                                        segment(0f, front),
                                        arcColor.copy(alpha = 50f / 255f),
                                        style = Stroke(5.5.dp.toPx(), cap = StrokeCap.Round)
                                    )
                                    drawPath(
                                        segment(0f, front),
                                        arcColor.copy(alpha = 120f / 255f),
                                        style = Stroke(3.6.dp.toPx(), cap = StrokeCap.Round)
                                    )
                                    drawPath(
                                        segment(0f, front), arcColor,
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
                                    val passes = listOf(
                                        Triple(8f, 0.14f, 0.84f),
                                        Triple(5.2f, 0.30f, 0.93f),
                                        Triple(3.2f, 0.62f, 0.97f),
                                        Triple(0.8f, 1.0f, 0.99f)
                                    )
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
                                        val segPath = segment(
                                            a0.coerceAtLeast(0f),
                                            a1.coerceAtMost(filled)
                                        )
                                        passes.forEachIndexed { passIndex, (w, alphaScale, whiteLerp) ->
                                            var a = envelope * alphaScale
                                            if (passIndex == 3) {
                                                val d = (mid - 0.76f) / 0.14f
                                                a *= kotlin.math.exp(-d * d / 2f)
                                            }
                                            if (a <= 0.01f) return@forEachIndexed
                                            drawPath(
                                                segPath,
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
                            } else {
                                val strokeDp = if (isSoundCapsule) 2.5f else 2.0f
                                drawPath(
                                    segment(0f, filled), arcColor,
                                    style = Stroke(strokeDp.dp.toPx(), cap = StrokeCap.Round)
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}


private enum class SwipePhase { IDLE, DRAGGING, EXITING, COLLAPSING }

/**
 * Swipe-to-dismiss wrapper (v4.2.2, FIX422-SWIPE-DISMISS).
 * Dismissible (transient clearable notifications): 1:1 follow,
 * threshold/fling decision in SwipeDismissLogic, exit slide ->
 * cancelNotification -> height collapse -> dismissCard, stack
 * stays expanded. Status cards: resisted rubber-band (~29dp cap)
 * and spring back — never killed, never hidden. Slider cards get
 * no drag modifier at all. Top card has NO wrapper clickable
 * (P0 gesture stack); lower cards tap = bring to top.
 */
@Composable
private fun SwipeDismissCard(
    card: CardData,
    index: Int,
    condensed: Boolean,
    cardAlpha: Float,
    risePx: Float,
    cardWidthDp: Float,
    dragEnabled: Boolean,
    dismissible: Boolean,
    hasSlider: Boolean,
    isLastCard: Boolean
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    var offsetPx by remember(card.id) { mutableFloatStateOf(0f) }
    var collapseFraction by remember(card.id) { mutableFloatStateOf(1f) }
    var phase by remember(card.id) { mutableStateOf(SwipePhase.IDLE) }
    var committed by remember(card.id) { mutableStateOf(false) }
    val velocityTracker = remember(card.id) { VelocityTracker() }
    var rawDx by remember(card.id) { mutableFloatStateOf(0f) }
    var hapticArmed by remember(card.id) { mutableStateOf(true) }

    val gapDp = if (index > 0) IslandGeometry.STACK_GAP_DP else 0f
    val fullHeightDp = cardHeightDp(card, condensed) + gapDp
    val offsetDp = with(density) { offsetPx.toDp().value }

    fun commitDismiss(): Boolean {
        if (committed) return true
        val key = card.extra["sbnKey"] ?: return false
        val result = GravlNotificationListenerService
            .dismissNotification(key, card.id)
        DiagLog.log(
            DiagLog.STATE,
            "swipeDismiss commit card=${DiagLog.idHash(card.id)} result=$result"
        )
        return when (result) {
            GravlNotificationListenerService.DismissResult.DISMISSED,
            GravlNotificationListenerService.DismissResult.NOT_FOUND,
            GravlNotificationListenerService.DismissResult.LISTENER_DEAD -> {
                committed = true
                IslandState.dismissCard(card.id)
                true
            }
            GravlNotificationListenerService.DismissResult.NOT_CLEARABLE ->
                false
        }
    }

    // Half-dismissed card must not linger if the stack collapses
    // or the wrapper disposes mid-exit: commit immediately.
    DisposableEffect(card.id) {
        onDispose {
            if ((phase == SwipePhase.EXITING ||
                    phase == SwipePhase.COLLAPSING) && !committed
            ) {
                commitDismiss()
            }
        }
    }

    suspend fun animateOffsetTo(
        targetPx: Float, durationMs: Int, initialVelocityPx: Float = 0f
    ) {
        val anim = Animatable(offsetPx)
        anim.animateTo(
            targetPx,
            if (durationMs <= 0) {
                spring(dampingRatio = 1.0f, stiffness = 400f)
            } else {
                tween(durationMs, easing = FastOutSlowIn)
            },
            initialVelocity = initialVelocityPx
        ) { offsetPx = value }
    }

    fun springBack(velocityPx: Float = 0f) {
        phase = SwipePhase.IDLE
        scope.launch { animateOffsetTo(0f, 0, velocityPx) }
    }

    fun startDismiss(directionSign: Float, viaFling: Boolean) {
        phase = SwipePhase.EXITING
        DiagLog.log(
            DiagLog.STATE,
            "swipeDismiss start card=${DiagLog.idHash(card.id)} " +
                "dir=${if (directionSign < 0) "left" else "right"} " +
                "fling=$viaFling last=$isLastCard"
        )
        scope.launch {
            val exitPx = with(density) {
                directionSign * (cardWidthDp + 24f).dp.toPx()
            }
            animateOffsetTo(exitPx, 190)
            if (isLastCard) {
                // Morph closed first, then remove, so the shell
                // doesn't vanish instead of shrinking to the pill.
                IslandState.setExpanded(false)
                kotlinx.coroutines.delay(230)
                if (!commitDismiss()) {
                    // Refusal (became NOT_CLEARABLE mid-exit): restore
                    // the expanded stack too, not just the offset —
                    // QA v4.2.2.
                    phase = SwipePhase.IDLE
                    IslandState.setExpanded(true)
                    animateOffsetTo(0f, 240)
                }
                return@launch
            }
            // Commit check before height collapse: NOT_CLEARABLE
            // slides back, card stays.
            val key = card.extra["sbnKey"]
            val result = if (key != null) {
                GravlNotificationListenerService.dismissNotification(key, card.id)
            } else null
            DiagLog.log(
                DiagLog.STATE,
                "swipeDismiss commit card=${DiagLog.idHash(card.id)} result=$result"
            )
            if (result ==
                GravlNotificationListenerService.DismissResult.NOT_CLEARABLE
            ) {
                phase = SwipePhase.IDLE
                animateOffsetTo(0f, 240)
                return@launch
            }
            committed = true
            phase = SwipePhase.COLLAPSING
            val anim = Animatable(1f)
            anim.animateTo(0f, tween(210, easing = FastOutSlowIn)) {
                collapseFraction = value
            }
            IslandState.dismissCard(card.id)
        }
    }

    val dragModifier = if (dragEnabled && !hasSlider &&
        phase != SwipePhase.EXITING && phase != SwipePhase.COLLAPSING
    ) {
        Modifier.pointerInput(card.id, dismissible) {
            detectHorizontalDragGestures(
                onDragStart = {
                    phase = SwipePhase.DRAGGING
                    rawDx = 0f
                    hapticArmed = true
                    velocityTracker.resetTracking()
                },
                onDragEnd = {
                    val velocityPx = try {
                        velocityTracker.calculateVelocity().x
                    } catch (e: Exception) { 0f }
                    val velocityDp = with(density) { velocityPx.toDp().value }
                    val decision = SwipeDismissLogic.decide(
                        offsetDp = with(density) { offsetPx.toDp().value },
                        velocityDpPerSec = velocityDp,
                        cardWidthDp = cardWidthDp,
                        dismissible = dismissible
                    )
                    when (decision) {
                        SwipeDismissLogic.Release.DISMISS_LEFT ->
                            startDismiss(-1f, kotlin.math.abs(velocityDp) >= 800f)
                        SwipeDismissLogic.Release.DISMISS_RIGHT ->
                            startDismiss(1f, kotlin.math.abs(velocityDp) >= 800f)
                        SwipeDismissLogic.Release.SPRING_BACK ->
                            springBack(velocityPx)
                    }
                },
                onDragCancel = { springBack() },
                onHorizontalDrag = { change, dragAmount ->
                    change.consume()
                    velocityTracker.addPosition(
                        change.uptimeMillis, change.position
                    )
                    rawDx += dragAmount
                    offsetPx = if (dismissible) {
                        rawDx
                    } else {
                        PillGestureReducer.resistedOffset(
                            rawDx, with(density) { 112.dp.toPx() }
                        )
                    }
                    if (dismissible) {
                        val nowDp = kotlin.math.abs(
                            with(density) { offsetPx.toDp().value }
                        )
                        val threshold =
                            SwipeDismissLogic.THRESHOLD_FRACTION * cardWidthDp
                        if (hapticArmed && nowDp >= threshold) {
                            hapticArmed = false
                            Actions.haptic(context)
                        } else if (nowDp < 0.9f * threshold) {
                            hapticArmed = true
                        }
                    }
                }
            )
        }
    } else Modifier

    val semanticsModifier = if (dismissible) {
        Modifier.semantics {
            customActions = listOf(
                CustomAccessibilityAction("Dismiss") {
                    startDismiss(1f, false)
                    true
                }
            )
        }
    } else Modifier

    Box(
        Modifier
            .fillMaxWidth()
            .height((fullHeightDp * collapseFraction).dp)
            .clipToBounds()
            .graphicsLayer {
                alpha = cardAlpha * if (dismissible) {
                    SwipeDismissLogic.dragAlpha(offsetDp, cardWidthDp)
                } else 1f
                translationX = offsetPx
                translationY = risePx
            }
            .then(dragModifier)
            .then(semanticsModifier)
            .then(
                // Bring-to-top only on lower cards; top card wrapper
                // must never compete with its buttons.
                if (index > 0) Modifier.clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null
                ) { IslandState.bringToTopId(card.id) }
                else Modifier
            )
    ) {
        Column {
            if (index > 0) Spacer(Modifier.height(gapDp.dp))
            IslandCard(card, condensed = condensed, isTop = index == 0)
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

private data class CutoutInfo(
    val centreXD: Float?,
    val centreYD: Float?,
    val bottomDp: Float,
    val safeInsetTopDp: Float
)

private fun cutoutInfo(view: View, context: Context): CutoutInfo {
    val density = context.resources.displayMetrics.density
    if (Build.VERSION.SDK_INT < 28) return CutoutInfo(null, null, 0f, 0f)
    val cutout = try {
        view.rootWindowInsets?.displayCutout
    } catch (e: Exception) { null } ?: return CutoutInfo(null, null, 0f, 0f)
    val screenH = context.resources.displayMetrics.heightPixels
    val rects = cutout.boundingRects.filter { it.top < screenH / 4 && !it.isEmpty }
    val rect = rects.minByOrNull {
        kotlin.math.abs(it.centerX() - context.resources.displayMetrics.widthPixels / 2)
    }
    return CutoutInfo(
        centreXD = rect?.let { it.centerX() / density },
        centreYD = rect?.let { it.centerY() / density },
        bottomDp = (rect?.bottom ?: 0) / density,
        safeInsetTopDp = cutout.safeInsetTop / density
    )
}

private fun statusBarHeightDp(context: Context): Float {
    val resId = context.resources.getIdentifier("status_bar_height", "dimen", "android")
    return if (resId > 0) {
        context.resources.getDimensionPixelSize(resId) /
            context.resources.displayMetrics.density
    } else 36f
}

private fun onPillTap(context: Context) {
    val state = IslandState.state.value
    if (state.capsule != null) {
        // Capsule showing: shortcut only, sheet actions suppressed (spec)
        if (Prefs.singleTapEnabled) {
            val action = Prefs.singleTapAction
            val sheetActions = setOf(
                "volume_card", "brightness_card", "cycle_volume_modes", "toggle_flashlight"
            )
            if (action !in sheetActions) {
                Handler(Looper.getMainLooper()).postDelayed(
                    { Actions.run(context, action) }, 90
                )
            } else {
                Actions.haptic(context)
            }
        } else {
            Actions.haptic(context) // feedback: ignored by design, not dead
        }
        return
    }
    if (state.cards.isEmpty()) {
        if (Prefs.singleTapEnabled) Actions.run(context, Prefs.singleTapAction)
        return
    }
    IslandState.setExpanded(true)
}

private fun onPillLongPress(context: Context) {
    val state = IslandState.state.value
    val current = state.currentCard
    var opened = false
    if (current != null && state.capsule == null) {
        when (current.type) {
            CardType.MEDIA -> { MediaSource.openApp(context); opened = true }
            else -> {
                val pkg = current.packageName
                if (pkg.isNotBlank()) {
                    val intent = context.packageManager.getLaunchIntentForPackage(pkg)
                    if (intent != null) {
                        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        try { context.startActivity(intent); opened = true }
                        catch (e: Exception) { /* ignore */ }
                    }
                }
                if (!opened && current.contentIntent != null) {
                    try { current.contentIntent.send(); opened = true }
                    catch (e: Exception) { /* ignore */ }
                }
            }
        }
    }
    if (opened) {
        Actions.haptic(context)
        return
    }
    if (Prefs.longPressEnabled) {
        Actions.run(context, Prefs.longPressAction)
    } else if (state.cards.isNotEmpty() && state.capsule == null) {
        IslandState.setExpanded(true)
    }
}

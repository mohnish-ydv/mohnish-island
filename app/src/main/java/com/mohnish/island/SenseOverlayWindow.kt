package com.mohnish.island

import android.content.Context
import android.content.Intent
import android.graphics.PixelFormat
import android.os.Build
import android.provider.Settings
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import androidx.compose.ui.platform.ComposeView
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
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue

/**
 * Screen Sense overlay window (v4.2.71).
 *
 * Breeno behaviour, owner-ordered: the scan lives ON TOP
 * of the page being scanned (TYPE_APPLICATION_OVERLAY,
 * full-screen), and closing it returns to that same page.
 * It never opens inside the Mohnish Island app, so Back
 * never lands on Island. The screenshot is captured
 * BEFORE this window is added, so the overlay never
 * photographs itself.
 *
 * Fallback order (honest, only if the overlay cannot be
 * added): accessibility overlay via the service context,
 * then the old activity. The activity is a last resort
 * for missing overlay permission, not the normal path.
 */
object SenseOverlayWindow {

    private class Owners :
        LifecycleOwner, ViewModelStoreOwner,
        SavedStateRegistryOwner {
        private val registry = LifecycleRegistry(this)
        override val lifecycle: Lifecycle get() = registry
        override val viewModelStore = ViewModelStore()
        private val controller =
            SavedStateRegistryController.create(this)
        override val savedStateRegistry: SavedStateRegistry
            get() = controller.savedStateRegistry

        fun create() {
            controller.performRestore(null)
            registry.currentState = Lifecycle.State.CREATED
            registry.currentState = Lifecycle.State.STARTED
            registry.currentState = Lifecycle.State.RESUMED
        }

        fun destroy() {
            registry.currentState = Lifecycle.State.DESTROYED
            viewModelStore.clear()
        }
    }

    @Volatile private var root: FrameLayout? = null
    @Volatile private var owners: Owners? = null
    @Volatile private var windowManager: WindowManager? = null
    @Volatile private var layoutParams:
        WindowManager.LayoutParams? = null

    // Hidden-for-external state (share/edit/search/entity
    // action up). The window stays ATTACHED, invisible and
    // non-touchable, so composition state (selection,
    // crop) survives and re-show is instant. Only X/Back
    // on the scan dismisses; a button action never does
    // (owner-ordered 2026-12-27, recorded defect: share
    // killed the scan).
    @Volatile private var hiddenForExternal = false
    @Volatile private var returnPkg = ""
    @Volatile private var externalSeen = false
    @Volatile private var hiddenAtMs = 0L
    private val mainHandler = Handler(Looper.getMainLooper())

    val isShowing: Boolean get() = root != null
    val isHiddenForExternal: Boolean get() = hiddenForExternal

    private val returnPoll = object : Runnable {
        override fun run() {
            if (!hiddenForExternal) return
            // A11y window events are the primary signal;
            // this cached-foreground poll is the safety net
            // for a missed event.
            onForegroundPackage(
                OverlayController.foregroundPackage() ?: ""
            )
            if (!hiddenForExternal) return
            if (SenseScanLogic.ExternalReturn
                    .launchNeverAppeared(
                        externalSeen,
                        SystemClock.elapsedRealtime() - hiddenAtMs
                    )
            ) {
                DiagLog.log(
                    DiagLog.STATE,
                    "senseScan external never appeared, re-show"
                )
                reshow()
                return
            }
            mainHandler.postDelayed(this, 600L)
        }
    }

    /** Show (or keep showing) the scan overlay. Main-safe. */
    fun show(context: Context) {
        val app = context.applicationContext
        android.os.Handler(android.os.Looper.getMainLooper())
            .post { showOnMain(app) }
    }

    private fun showOnMain(app: Context) {
        if (root != null) {
            // Already over the page; if an external action
            // had it hidden, a fresh trigger brings it back.
            if (hiddenForExternal) reshow()
            return
        }
        Prefs.init(app)
        val own = Owners().apply { create() }
        val compose = ComposeView(app).apply {
            setViewTreeLifecycleOwner(own)
            setViewTreeViewModelStoreOwner(own)
            setViewTreeSavedStateRegistryOwner(own)
            setContent {
                val state by SenseScanHub.state.collectAsState()
                SenseScanScreen(state) { dismiss() }
            }
        }
        // Wrapper sees Back before the ComposeView child;
        // Back closes the overlay and the scanned page is
        // simply there again underneath.
        val wrapper = object : FrameLayout(app) {
            override fun dispatchKeyEvent(
                event: KeyEvent
            ): Boolean {
                if (event.keyCode == KeyEvent.KEYCODE_BACK &&
                    event.action == KeyEvent.ACTION_UP
                ) {
                    dismiss()
                    return true
                }
                return super.dispatchKeyEvent(event)
            }
        }.apply {
            setViewTreeLifecycleOwner(own)
            setViewTreeViewModelStoreOwner(own)
            setViewTreeSavedStateRegistryOwner(own)
            isFocusable = true
            isFocusableInTouchMode = true
            addView(
                compose,
                FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT
                )
            )
        }

        val attempts = mutableListOf<Pair<Context, Int>>()
        if (Build.VERSION.SDK_INT < 23 ||
            Settings.canDrawOverlays(app)
        ) {
            attempts.add(
                app to WindowManager.LayoutParams
                    .TYPE_APPLICATION_OVERLAY
            )
        }
        ExpressiveIslandAccessibilityService.instance?.let {
            attempts.add(
                it to WindowManager.LayoutParams
                    .TYPE_ACCESSIBILITY_OVERLAY
            )
        }
        for ((ctx, type) in attempts) {
            try {
                val wm = ctx.getSystemService(
                    WindowManager::class.java
                ) ?: continue
                // Pixel-exact same-page geometry (v4.2.71):
                // exact display bounds at (0,0), no inset
                // fitting, into the cutout, no window
                // animation, transparent system bars. Any
                // inset/letterbox/animation here shifts or
                // squashes the screenshot vs the live page
                // and reads as a page change. The real
                // status/nav bars stay live above us.
                val bounds = if (Build.VERSION.SDK_INT >= 30) {
                    wm.currentWindowMetrics.bounds
                } else null
                val params = WindowManager.LayoutParams(
                    bounds?.width()
                        ?: WindowManager.LayoutParams.MATCH_PARENT,
                    bounds?.height()
                        ?: WindowManager.LayoutParams.MATCH_PARENT,
                    type,
                    WindowManager.LayoutParams
                        .FLAG_LAYOUT_IN_SCREEN or
                        WindowManager.LayoutParams
                            .FLAG_LAYOUT_NO_LIMITS or
                        WindowManager.LayoutParams
                            .FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS or
                        WindowManager.LayoutParams
                            .FLAG_HARDWARE_ACCELERATED,
                    PixelFormat.TRANSLUCENT
                ).apply {
                    gravity = Gravity.TOP or Gravity.START
                    x = 0
                    y = 0
                    windowAnimations = 0
                    // No bar colours to set on an overlay
                    // LayoutParams: bars are the system's,
                    // live above us — that is the point.
                    if (Build.VERSION.SDK_INT >= 28) {
                        layoutInDisplayCutoutMode =
                            WindowManager.LayoutParams
                                .LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                    }
                    if (Build.VERSION.SDK_INT >= 30) {
                        fitInsetsTypes = 0
                        fitInsetsSides = 0
                    }
                }
                wm.addView(wrapper, params)
                OverlayController.setSenseHidden(true)
                root = wrapper
                owners = own
                windowManager = wm
                layoutParams = params
                wrapper.requestFocus()
                DiagLog.log(
                    DiagLog.STATE,
                    "senseScan overlay shown type=$type"
                )
                return
            } catch (t: Throwable) {
                DiagLog.log(
                    DiagLog.STATE,
                    "senseScan overlay add failed type=$type " +
                        t.javaClass.simpleName
                )
            }
        }
        // Last resort only: no overlay route at all.
        own.destroy()
        DiagLog.log(
            DiagLog.STATE,
            "senseScan overlay unavailable, activity fallback"
        )
        BalLaunch.startActivity(
            app,
            Intent(app, SenseScanActivity::class.java).addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP
            )
        )
    }

    /**
     * Launch an external activity (share chooser, editor,
     * browser, dialer, UPI app...) from a scan button.
     *
     * First-tap fix (recorded 2026-12-27: repeated Share
     * taps, nothing opened): text share used to launch
     * with this full-screen overlay still up, so the
     * chooser opened UNDER it — invisible, and every
     * extra tap stacked another chooser underneath. Crop
     * share/edit launched from an IO thread and then
     * DISMISSED the scan outright.
     *
     * Now, on the main thread: launch first (the visible
     * overlay keeps the background-activity-start
     * exemption), then hide the overlay in the same turn
     * before the external window draws. The scan state
     * is kept; [onForegroundPackage] re-shows the exact
     * same scan when the scanned app returns. Returns
     * whether the launch was accepted; a failed launch
     * leaves the scan up for the failure pill.
     */
    fun launchExternal(
        context: Context, intent: Intent
    ): Boolean {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            // Never launch from IO: ordering vs the hide
            // must be atomic on main. Callers prepare on
            // IO, launch here.
            mainHandler.post { launchExternal(context, intent) }
            return true
        }
        if (hiddenForExternal) {
            // Queued repeat tap while the external screen
            // is already up: do not stack a second chooser.
            return true
        }
        val ok = BalLaunch.startActivity(context, intent)
        DiagLog.log(
            DiagLog.STATE,
            "senseScan external launch ok=$ok " +
                "action=${intent.action} type=${intent.type}"
        )
        if (ok && root != null) hideForExternal(context)
        return ok
    }

    private fun hideForExternal(context: Context) {
        val view = root ?: return
        val params = layoutParams ?: return
        returnPkg = (SenseScanHub.state.value
            as? SenseScanState.Done)?.result?.foregroundPackage
            ?.takeIf { it.isNotBlank() }
            ?: OverlayController.foregroundPackage() ?: ""
        externalSeen = false
        hiddenAtMs = SystemClock.elapsedRealtime()
        hiddenForExternal = true
        OverlayController.setSenseHidden(false)
        params.flags = params.flags or
            WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
        view.visibility = View.INVISIBLE
        try {
            windowManager?.updateViewLayout(view, params)
        } catch (t: Throwable) {
            DiagLog.log(
                DiagLog.STATE,
                "senseScan hide failed ${t.javaClass.simpleName}"
            )
        }
        DiagLog.log(
            DiagLog.STATE,
            "senseScan hidden for external returnPkg=$returnPkg"
        )
        mainHandler.removeCallbacks(returnPoll)
        mainHandler.postDelayed(returnPoll, 600L)
    }

    /**
     * Foreground package feed (accessibility window
     * events + poll). Re-shows the scan once an external
     * screen has been seen and the scanned app is back.
     */
    fun onForegroundPackage(pkg: String) {
        if (!hiddenForExternal) return
        val own = root?.context?.packageName ?: ""
        when (SenseScanLogic.ExternalReturn.decide(
            returnPkg, externalSeen, pkg, own
        )) {
            SenseScanLogic.ExternalReturn.Decision.MARK_EXTERNAL ->
                if (!externalSeen) {
                    externalSeen = true
                    DiagLog.log(
                        DiagLog.STATE,
                        "senseScan external up pkg=$pkg"
                    )
                }
            SenseScanLogic.ExternalReturn.Decision.RESHOW ->
                mainHandler.post { reshow() }
            SenseScanLogic.ExternalReturn.Decision.WAIT -> Unit
        }
    }

    private fun reshow() {
        if (!hiddenForExternal) return
        hiddenForExternal = false
        OverlayController.setSenseHidden(true)
        externalSeen = false
        mainHandler.removeCallbacks(returnPoll)
        val view = root ?: return
        val params = layoutParams ?: return
        params.flags = params.flags and
            WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv() and
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE.inv()
        view.visibility = View.VISIBLE
        try {
            windowManager?.updateViewLayout(view, params)
        } catch (t: Throwable) {
            DiagLog.log(
                DiagLog.STATE,
                "senseScan re-show failed ${t.javaClass.simpleName}"
            )
        }
        view.requestFocus()
        DiagLog.log(DiagLog.STATE, "senseScan re-shown after external")
    }

    /** X / Back on the scan itself: the ONLY dismiss.
     *  Fades out ~200ms to the clean page (Breeno exit),
     *  island pill restored as the fade starts. */
    fun dismiss() {
        mainHandler.post {
            hiddenForExternal = false
            externalSeen = false
            mainHandler.removeCallbacks(returnPoll)
            val view = root ?: return@post
            root = null
            layoutParams = null
            OverlayController.setSenseHidden(false)
            val wm = windowManager
            windowManager = null
            val own = owners
            owners = null
            view.animate().alpha(0f).setDuration(200L)
                .withEndAction {
                    try {
                        wm?.removeView(view)
                    } catch (t: Throwable) {
                        try {
                            wm?.removeViewImmediate(view)
                        } catch (t2: Throwable) { /* gone */ }
                    }
                    own?.destroy()
                }.start()
            SenseScanHub.clear()
        }
    }
}

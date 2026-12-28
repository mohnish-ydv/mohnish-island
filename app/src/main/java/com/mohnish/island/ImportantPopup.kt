package com.mohnish.island

import android.content.Context
import android.graphics.PixelFormat
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.KeyEvent
import android.widget.FrameLayout
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update

/**
 * Important-message popup (owner order 2026-12-21): anything
 * important or actionable must NOT be a Toast — it disappears
 * before it can be read. It is a beautiful popup the user
 * reads and closes with the cross (X). Trivial confirmations
 * (Copied, Saved) may stay subtle Toasts.
 *
 * Architecture (fits the codebase, no OverlayController edit):
 *  - [ImportantPopupHub] owns one FIFO queue, one popup at a
 *    time, deduped by key while queued/shown (callers keep
 *    their own once-per-episode/throttle logic).
 *  - Settings host: [ImportantPopupHost] inside SettingsRoot
 *    (system-theme liquid glass, same glassSurface as cards).
 *  - Island/background host: hub-owned black-glass overlay
 *    window (TYPE_APPLICATION_OVERLAY) when the app is not in
 *    front and overlay permission exists. It never blocks an
 *    urgent island alert: while a call/OTP card is live the
 *    overlay waits (recheck chain), and if one arrives while
 *    shown, the window steps aside and returns after.
 *  - No overlay permission + app closed: the popup stays
 *    queued and shows on next app open. Never lost, never
 *    spam, always dismissible with X. Outside tap does NOT
 *    dismiss (the message must be read); back does.
 */
object ImportantPopupLogic {

    data class Item(
        val key: String,
        val title: String,
        val body: String,
        val actionLabel: String? = null,
        val glyph: Glyph = Glyph.INFO
    )

    data class Queue(
        val current: Item? = null,
        val pending: List<Item> = emptyList()
    ) {
        val size: Int get() =
            (if (current != null) 1 else 0) + pending.size
    }

    /** Hard cap: a broken caller can never bury the user. */
    const val MAX_QUEUE = 5

    /** Enqueue, deduped by key. Returns the queue unchanged
     *  when the same key is already shown/queued (once per
     *  episode) or the queue is full. */
    fun enqueue(queue: Queue, item: Item): Queue {
        if (queue.current?.key == item.key) return queue
        if (queue.pending.any { it.key == item.key }) return queue
        if (queue.size >= MAX_QUEUE) return queue
        return if (queue.current == null) {
            queue.copy(current = item)
        } else {
            queue.copy(pending = queue.pending + item)
        }
    }

    /** Dismiss current (X / back / action): next in line. */
    fun dismiss(queue: Queue): Queue = Queue(
        current = queue.pending.firstOrNull(),
        pending = queue.pending.drop(1)
    )

    /** Urgent island alert live? Call (extra call=true or a
     *  callState) or OTP. Pure over card shapes. */
    fun urgentActive(cards: List<CardData>): Boolean =
        cards.any {
            it.type == CardType.OTP ||
                it.extra["call"] == "true" ||
                !it.extra["callState"].isNullOrBlank()
        }

    /** Overlay may present only when the app is not in front
     *  (activity host owns it then), overlay permission is
     *  held, a popup waits, and no urgent alert is live. */
    fun overlayMayShow(
        activityForeground: Boolean,
        canDrawOverlays: Boolean,
        hasCurrent: Boolean,
        urgent: Boolean,
        safeMode: Boolean = false
    ): Boolean = !safeMode && !activityForeground &&
        canDrawOverlays && hasCurrent && !urgent

    /** v4.2.46 failsafe: a popup nobody dismisses must
     *  never keep a fullscreen touch-modal window (or
     *  sit stale in the queue) forever. */
    const val AUTO_DISMISS_MS = 60_000L

    fun autoDismissDue(
        shownAtMs: Long, nowMs: Long
    ): Boolean = shownAtMs > 0L &&
        nowMs - shownAtMs >= AUTO_DISMISS_MS
}

object ImportantPopupHub {

    private val _queue =
        MutableStateFlow(ImportantPopupLogic.Queue())
    val queue: StateFlow<ImportantPopupLogic.Queue> = _queue

    private val actions = mutableMapOf<String, () -> Unit>()
    private val handler = Handler(Looper.getMainLooper())
    @Volatile private var activityForeground = false
    @Volatile private var appContext: Context? = null
    private var overlayView: FrameLayout? = null
    private var overlayOwners: PopupOwners? = null
    // Context whose WindowManager added the view: removal
    // must go through the same one or it silently leaks.
    private var overlayContext: Context? = null
    private var recheckPosted = false
    private var timeoutKey: String? = null
    private var timeoutRunnable: Runnable? = null
    // Composition proof: host reports its key once
    // composed; no proof shortly after addView = blank
    // fullscreen window -> remove it, activity host only.
    @Volatile private var overlayComposedKey: String? = null
    private var overlayFailedKey: String? = null
    private var composeCheckRunnable: Runnable? = null

    private fun safeModeOn(): Boolean = try {
        appContext?.let { Prefs.init(it) }
        Prefs.safeMode
    } catch (t: Throwable) { true }

    /**
     * Show an important message. [key] dedupes while queued/
     * shown — use a stable episode key. [context] any context;
     * used only to present the background overlay. Safe from
     * any thread.
     */
    fun show(
        context: Context?,
        key: String,
        title: String,
        body: String,
        actionLabel: String? = null,
        glyph: Glyph = Glyph.INFO,
        onAction: (() -> Unit)? = null
    ) {
        if (context != null) {
            appContext = context.applicationContext
        }
        if (safeModeOn()) {
            // Safe mode: no popup window, no queue. The
            // safe screen is the only surface.
            DiagLog.log(DiagLog.STATE,
                "importantPopup suppressed in safe mode key=$key")
            handler.post { present() }
            return
        }
        val item = ImportantPopupLogic.Item(
            key, title, body, actionLabel, glyph)
        var added = false
        _queue.update { q ->
            val next = ImportantPopupLogic.enqueue(q, item)
            added = next !== q
            next
        }
        if (added && onAction != null) {
            synchronized(actions) { actions[key] = onAction }
        }
        DiagLog.log(
            DiagLog.STATE,
            "importantPopup key=$key added=$added " +
                "queue=${_queue.value.size}")
        handler.post { present() }
    }

    /** Convenience: one-line important message. */
    fun showMessage(
        context: Context?, key: String, title: String,
        body: String = ""
    ) = show(context, key, title, body)

    fun dismiss() {
        overlayFailedKey = null
        val key = _queue.value.current?.key
        if (key != null) {
            synchronized(actions) { actions.remove(key) }
        }
        _queue.update { ImportantPopupLogic.dismiss(it) }
        handler.post { present() }
    }

    fun performAction() {
        val key = _queue.value.current?.key ?: return
        val action = synchronized(actions) { actions.remove(key) }
        _queue.update { ImportantPopupLogic.dismiss(it) }
        handler.post { present() }
        try { action?.invoke() } catch (t: Throwable) {
            DiagLog.log(
                DiagLog.STATE,
                "importantPopup action failed key=$key")
        }
    }

    /** MainActivity lifecycle: activity host takes over in
     *  front (overlay steps aside, same popup, no duplicate);
     *  leaving with an unread popup re-presents the overlay. */
    fun setActivityForeground(foreground: Boolean) {
        activityForeground = foreground
        handler.post { present() }
    }

    private fun urgent(): Boolean = try {
        ImportantPopupLogic.urgentActive(
            IslandState.state.value.cards)
    } catch (t: Throwable) { false }

    private fun present() {
        if (safeModeOn()) {
            hideOverlay()
            cancelAutoDismiss()
            if (_queue.value.size > 0) {
                _queue.value = ImportantPopupLogic.Queue()
                synchronized(actions) { actions.clear() }
            }
            return
        }
        armAutoDismiss()
        val ctx = appContext
        val currentKey = _queue.value.current?.key
        val mayShow = ctx != null &&
            currentKey != overlayFailedKey &&
            ImportantPopupLogic.overlayMayShow(
                activityForeground = activityForeground,
                canDrawOverlays = try {
                    Settings.canDrawOverlays(ctx)
                } catch (t: Throwable) { false },
                hasCurrent = currentKey != null,
                urgent = urgent(),
                safeMode = false
            )
        if (mayShow) {
            showOverlay(ctx!!)
            scheduleRecheck()
        } else {
            hideOverlay()
            // Waiting on an urgent alert: keep checking so the
            // popup returns by itself once the call/OTP ends.
            if (_queue.value.current != null &&
                !activityForeground && urgent()
            ) scheduleRecheck()
        }
    }

    /** 60s auto-dismiss for the current popup, whichever
     *  host shows it. Re-armed only when the key changes,
     *  so recheck/present churn cannot extend it. */
    private fun armAutoDismiss() {
        val key = _queue.value.current?.key
        if (key == timeoutKey) return
        cancelAutoDismiss()
        timeoutKey = key ?: return
        val runnable = Runnable {
            timeoutRunnable = null
            if (_queue.value.current?.key == key) {
                DiagLog.log(DiagLog.STATE,
                    "importantPopup auto-dismiss key=$key")
                dismiss()
            }
        }
        timeoutRunnable = runnable
        handler.postDelayed(
            runnable, ImportantPopupLogic.AUTO_DISMISS_MS)
    }

    private fun cancelAutoDismiss() {
        timeoutRunnable?.let { handler.removeCallbacks(it) }
        timeoutRunnable = null
        timeoutKey = null
    }

    /** Overlay host composed successfully for [key]. */
    internal fun onOverlayComposed(key: String) {
        overlayComposedKey = key
    }

    private fun scheduleRecheck() {
        if (recheckPosted) return
        recheckPosted = true
        handler.postDelayed({
            recheckPosted = false
            present()
        }, 1200L)
    }

    private fun showOverlay(ctx: Context) {
        val existing = overlayView
        if (existing != null) {
            if (existing.isAttachedToWindow ||
                existing.parent != null
            ) return
            // Stale ref: system detached the view (overlay
            // permission revoked, OEM window kill). Clean
            // up and recreate instead of blocking forever.
            DiagLog.log(DiagLog.STATE,
                "importantPopup stale overlay view; recreating")
            hideOverlay()
        }
        val key = _queue.value.current?.key ?: return
        var owners: PopupOwners? = null
        var wrapper: PopupWindowLayout? = null
        try {
            owners = PopupOwners().also { it.create() }
            val compose = ComposeView(ctx).apply {
                setViewTreeLifecycleOwner(owners)
                setViewTreeViewModelStoreOwner(owners)
                setViewTreeSavedStateRegistryOwner(owners)
                setContent { ImportantPopupOverlayHost() }
            }
            // Owners on root too: Compose window
            // recomposer lookup starts at root view
            // (v4.2.44-47 crash root cause).
            wrapper = PopupWindowLayout(ctx).apply {
                setViewTreeLifecycleOwner(owners)
                setViewTreeViewModelStoreOwner(owners)
                setViewTreeSavedStateRegistryOwner(owners)
                addView(compose, FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT))
            }
            val type =
                if (Build.VERSION.SDK_INT >= 26) {
                    WindowManager.LayoutParams
                        .TYPE_APPLICATION_OVERLAY
                } else {
                    @Suppress("DEPRECATION")
                    WindowManager.LayoutParams.TYPE_PHONE
                }
            val params = WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT,
                type,
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT
            ).apply { gravity = Gravity.CENTER }
            ctx.getSystemService(WindowManager::class.java)
                ?.addView(wrapper, params)
            overlayView = wrapper
            overlayOwners = owners
            overlayContext = ctx
            // Composition-failure failsafe: if the host
            // never reports composed, this is a blank
            // fullscreen touch-modal window. Remove it and
            // leave the popup to the activity host.
            overlayComposedKey = null
            composeCheckRunnable?.let {
                handler.removeCallbacks(it)
            }
            val check = Runnable {
                composeCheckRunnable = null
                if (overlayView === wrapper &&
                    overlayComposedKey != key &&
                    _queue.value.current?.key == key
                ) {
                    DiagLog.log(DiagLog.STATE,
                        "importantPopup overlay composition " +
                            "unproven; removing window key=$key")
                    overlayFailedKey = key
                    hideOverlay()
                }
            }
            composeCheckRunnable = check
            handler.postDelayed(check, COMPOSE_PROOF_MS)
        } catch (t: Throwable) {
            // No window: popup stays queued for the activity.
            DiagLog.log(
                DiagLog.STATE,
                "importantPopup overlay failed " +
                    t.javaClass.simpleName)
            wrapper?.let { w ->
                try {
                    ctx.getSystemService(
                        WindowManager::class.java)
                        ?.removeView(w)
                } catch (ignored: Throwable) { }
            }
            owners?.destroy()
            overlayView = null
            overlayOwners = null
            overlayContext = null
            overlayFailedKey = key
        }
    }

    private const val COMPOSE_PROOF_MS = 2_000L

    private fun hideOverlay() {
        composeCheckRunnable?.let {
            handler.removeCallbacks(it)
        }
        composeCheckRunnable = null
        val view = overlayView ?: return
        overlayView = null
        val wmContext = overlayContext ?: appContext
        overlayContext = null
        try {
            wmContext?.getSystemService(
                WindowManager::class.java)
                ?.removeViewImmediate(view)
        } catch (t: Throwable) {
            // Fall back to the app context's manager.
            try {
                appContext?.getSystemService(
                    WindowManager::class.java)
                    ?.removeView(view)
            } catch (ignored: Throwable) { /* already gone */ }
        }
        overlayOwners?.destroy()
        overlayOwners = null
        overlayComposedKey = null
    }
}

/** Overlay window root: Back dismisses. The overlay
 *  has no activity, so BackHandler has no dispatcher to
 *  hear it — the key event itself is the exit (the
 *  focusable window previously swallowed Back). */
private class PopupWindowLayout(
    context: Context
) : FrameLayout(context) {
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.keyCode == KeyEvent.KEYCODE_BACK) {
            if (event.action == KeyEvent.ACTION_UP) {
                ImportantPopupHub.dismiss()
            }
            return true
        }
        return super.dispatchKeyEvent(event)
    }
}

private class PopupOwners :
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
        registry.currentState = Lifecycle.State.RESUMED
    }

    fun destroy() {
        registry.currentState = Lifecycle.State.DESTROYED
        viewModelStore.clear()
    }
}

/** Settings host: system-theme liquid glass (inside
 *  SettingsRoot, above nav + Telegram popup). */
@Composable
fun ImportantPopupHost() {
    val queue by ImportantPopupHub.queue.collectAsState()
    val item = queue.current ?: return
    BackHandler { ImportantPopupHub.dismiss() }
    ImportantPopupCard(item, island = false)
}

/** Background host: black island glass, same card. */
@Composable
fun ImportantPopupOverlayHost() {
    val queue by ImportantPopupHub.queue.collectAsState()
    val item = queue.current ?: return
    LaunchedEffect(item.key) {
        ImportantPopupHub.onOverlayComposed(item.key)
    }
    ImportantPopupCard(item, island = true)
}

/**
 * The card itself, shared by both hosts and the goldens.
 * Settings: liquid-glass surface + palette (Telegram/Save
 * radius 30, accent pill button). Island: black glass
 * gradient + white pill button (Save-confirmation look).
 * Apple spring pop, same as the Save popup.
 */
@Composable
fun ImportantPopupCard(
    item: ImportantPopupLogic.Item,
    island: Boolean,
    onDismiss: () -> Unit = { ImportantPopupHub.dismiss() },
    onAction: () -> Unit = { ImportantPopupHub.performAction() }
) {
    val palette = LocalSettingsPalette.current
    val pop = remember(item.key) { Animatable(0f) }
    LaunchedEffect(item.key) {
        pop.snapTo(0f)
        pop.animateTo(
            1f, spring(dampingRatio = 0.72f, stiffness = 380f))
    }
    val titleColor = if (island) Color.White else palette.text
    val bodyColor =
        if (island) Color.White.copy(alpha = 0.72f)
        else palette.muted
    Box(
        Modifier.fillMaxSize()
            .background(
                Color.Black.copy(
                    alpha = (if (island) 0.42f else 0.38f) *
                        pop.value.coerceIn(0f, 1f)))
            // Scrim tap must not lose the message: only X,
            // back, or the action button closes it.
            .clickable(
                interactionSource = remember {
                    MutableInteractionSource()
                }, indication = null
            ) { },
        contentAlignment = Alignment.Center
    ) {
        Column(
            Modifier.padding(horizontal = 24.dp)
                .widthIn(max = 380.dp).fillMaxWidth()
                .graphicsLayer {
                    val sc = 0.86f + 0.14f * pop.value
                    scaleX = sc; scaleY = sc
                    alpha = pop.value.coerceIn(0f, 1f)
                    translationY = (1f - pop.value) * 18f
                }
                .shadow(36.dp, RoundedCornerShape(30.dp))
                .clip(RoundedCornerShape(30.dp))
                .then(
                    if (island) {
                        Modifier.background(
                            Brush.verticalGradient(
                                listOf(
                                    Color(0xFF2C2C30)
                                        .copy(alpha = 0.94f),
                                    Color(0xFF17171B)
                                        .copy(alpha = 0.97f)
                                )))
                            .border(
                                0.5.dp,
                                Color.White.copy(alpha = 0.22f),
                                RoundedCornerShape(30.dp))
                    } else {
                        Modifier.glassSurface(radius = 30)
                    }
                )
                .padding(
                    start = 24.dp, end = 24.dp,
                    top = 20.dp, bottom = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Row(Modifier.fillMaxWidth()) {
                Spacer(Modifier.weight(1f))
                // Cross (X): the one obvious way out.
                Box(
                    Modifier.size(36.dp).clip(CircleShape)
                        .background(
                            if (island) {
                                Color.White.copy(alpha = 0.10f)
                            } else palette.chip)
                        .semantics {
                            role = Role.Button
                            contentDescription = "Close"
                        }
                        .clickable(
                            interactionSource = remember {
                                MutableInteractionSource()
                            }, indication = null
                        ) { onDismiss() },
                    contentAlignment = Alignment.Center
                ) {
                    GlyphIcon(
                        Glyph.CLOSE,
                        if (island) Color.White else palette.text,
                        18.dp)
                }
            }
            Box(
                Modifier.size(60.dp).clip(CircleShape)
                    .background(
                        if (island) {
                            Brush.linearGradient(
                                listOf(
                                    Color(0xFF3A3A40),
                                    Color(0xFF232328)))
                        } else {
                            Brush.linearGradient(
                                listOf(
                                    palette.accent,
                                    palette.accent.copy(
                                        alpha = 0.78f)))
                        }),
                contentAlignment = Alignment.Center
            ) {
                GlyphIcon(item.glyph, Color.White, 28.dp)
            }
            Spacer(Modifier.height(16.dp))
            Text(
                item.title,
                fontFamily = IslandFont,
                fontSize = 20.sp,
                fontWeight = FontWeight.Bold,
                color = titleColor,
                textAlign = TextAlign.Center,
                lineHeight = 25.sp
            )
            if (item.body.isNotBlank()) {
                Spacer(Modifier.height(8.dp))
                Text(
                    item.body,
                    fontFamily = IslandFont,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Medium,
                    color = bodyColor,
                    textAlign = TextAlign.Center,
                    lineHeight = 21.sp
                )
            }
            if (item.actionLabel != null) {
                Spacer(Modifier.height(22.dp))
                Box(
                    Modifier.fillMaxWidth().height(52.dp)
                        .clip(RoundedCornerShape(26.dp))
                        .background(
                            if (island) {
                                Brush.linearGradient(
                                    listOf(
                                        Color.White, Color.White))
                            } else {
                                Brush.linearGradient(
                                    listOf(
                                        palette.accent,
                                        palette.accent.copy(
                                            alpha = 0.82f)))
                            })
                        .semantics { role = Role.Button }
                        .clickable(
                            interactionSource = remember {
                                MutableInteractionSource()
                            }, indication = null
                        ) { onAction() },
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        item.actionLabel,
                        fontFamily = IslandFont,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = if (island) Color.Black
                        else palette.onAccent
                    )
                }
            }
        }
    }
}

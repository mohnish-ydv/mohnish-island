package com.mohnish.island

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.graphics.Bitmap
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Display
import android.view.accessibility.AccessibilityEvent
import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import android.widget.Toast
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Accessibility service (class name kept per owner decision):
 * overlay window type anchor, Clock sync, system-panel avoidance, screenshot.
 */
class ExpressiveIslandAccessibilityService : AccessibilityService() {
    private val handler = Handler(Looper.getMainLooper())

    // v4.2.30 instant payment (a11y primary route) + Maps PiP
    // window tracker. Event-driven only, no polling.
    private val paymentSession = PaymentScreenLogic.Session()
    private var foregroundUpiPkg = ""
    private var lastPaymentScanMs = 0L
    private var paymentScanPending = false
    private var lastPayDiagKey = ""
    private var lastPayDiagMs = 0L
    private var lastMapsScanMs = 0L
    private var lastMapsDataMs = 0L
    private val gameCache = HashMap<String, Boolean>()
    private var mapsScanPending = false
    private var lastForegroundScanMs = 0L
    private var foregroundScanPending = false
    // True once a status-bar window has been observed, so its
    // later absence really means immersive (bars hidden).
    private var statusBarSeen = false
    // v4.2.41 fast-unbind circuit breaker state (per bind).
    private var boundAtElapsedMs: Long = 0L
    private var lostHandled = false

    // ---- GitHub #6 ANR fix: window/root queries OFF main ----
    // getRoot()/rootInActiveWindow is synchronous Binder IPC;
    // for a window owned by this process the answer is produced
    // on our main thread, so querying from main self-deadlocks
    // (ANR). Own accessibility-overlay windows are skipped
    // before getRoot (A11yWindowLogic); every other query runs
    // on these single-thread lanes and posts state back to
    // main. Lanes: event scans (payment/Maps/foreground) never
    // queue behind recorder/call/snapshot walks, and vice
    // versa. ScanGates coalesce bursts into one trailing rerun.
    @Volatile private var scanExecutor: ExecutorService =
        newLane("a11y-window-scan")
    @Volatile private var controlExecutor: ExecutorService =
        newLane("a11y-window-control")

    private fun newLane(name: String): ExecutorService =
        Executors.newSingleThreadExecutor { r ->
            Thread(r, name).apply { isDaemon = true }
        }

    /** Lanes are shut down on unbind; the same instance can
     *  be rebound, so revive them on (re)connect. */
    private fun ensureExecutors() {
        if (scanExecutor.isShutdown) {
            scanExecutor = newLane("a11y-window-scan")
        }
        if (controlExecutor.isShutdown) {
            controlExecutor = newLane("a11y-window-control")
        }
    }
    private val paymentGate = A11yWindowLogic.ScanGate()
    private val mapsGate = A11yWindowLogic.ScanGate()
    private val foregroundGate = A11yWindowLogic.ScanGate()
    private val snapshotGate = A11yWindowLogic.ScanGate()
    private val recorderGate = A11yWindowLogic.ScanGate()
    private val callStateGate = A11yWindowLogic.ScanGate()
    @Volatile private var pendingPaymentPkg = ""
    @Volatile private var pendingPaymentEventMs = 0L
    // Last computed values for the synchronous public APIs:
    // main-thread callers get the cache + an async refresh,
    // never a blocking query (blocking main would re-create
    // the deadlock: the IPC answer needs the main thread).
    @Volatile private var cachedSnapshot: RecordingSnapshot? = null
    @Volatile private var cachedRecorder: LiveRecorder? = null
    private data class CachedCallState(
        val value: Boolean?, val atMs: Long)
    private val cachedCallStates =
        ConcurrentHashMap<String, CachedCallState>()
    private val pendingCallStateKeys =
        ConcurrentHashMap.newKeySet<String>()

    private fun onMainThread(): Boolean =
        Looper.myLooper() == Looper.getMainLooper()

    /** Run [task] on [executor] coalesced by [gate]: bursts
     *  during a run collapse into one trailing rerun. */
    private fun runGated(
        gate: A11yWindowLogic.ScanGate,
        executor: ExecutorService,
        task: () -> Unit
    ) {
        if (!gate.request()) return
        fun submit() {
            try {
                executor.execute {
                    try {
                        task()
                    } catch (t: Throwable) {
                        DiagLog.log(DiagLog.A11Y,
                            "windowScan failed " +
                                t.javaClass.simpleName)
                    } finally {
                        if (gate.finish()) submit()
                    }
                }
            } catch (t: Throwable) {
                // Executor shut down (unbind): drop, stay idle.
                gate.reset()
            }
        }
        submit()
    }

    /** All windows, or empty. Background thread only. */
    private fun safeWindows(): List<AccessibilityWindowInfo> =
        try { windows ?: emptyList() } catch (t: Throwable) {
            emptyList()
        }

    /**
     * Root of [win], or null. Own accessibility-overlay (and
     * magnification-overlay) windows are skipped BEFORE the
     * getRoot IPC. Background thread only: an own application
     * window cannot be identified pre-query, and only off the
     * main thread can that IPC be answered without deadlock.
     */
    private fun safeRoot(
        win: AccessibilityWindowInfo
    ): AccessibilityNodeInfo? {
        val type = try { win.type } catch (t: Throwable) {
            return null
        }
        if (!A11yWindowLogic.mayQueryRoot(type)) return null
        return try { win.root } catch (t: Throwable) { null }
    }

    /** Fail-closed safe-mode read (v4.2.46). */
    private fun safeModeOn(): Boolean = try {
        Prefs.init(this)
        Prefs.safeMode
    } catch (t: Throwable) { true }

    override fun onServiceConnected() {
        super.onServiceConnected()
        ensureExecutors()
        instance = this
        setBoundFlow(true)
        // QA v4.2.7: bind anchors isolated (Throwable -> skip + log).
        LaunchGuard.run("a11y-prefs") { Prefs.init(this) }
        LaunchGuard.run("a11y-diagLog") { DiagLog.init(this) }
        LaunchGuard.run("a11y-log") {
            DiagLog.log(
                DiagLog.A11Y,
                "service connected revivalDeltaMs=" +
                    RevivalLogic.deltaMs(
                        Prefs.revivalStampMs,
                        System.currentTimeMillis()
                    )
            )
        }
        val master = try { Prefs.masterEnabled } catch (t: Throwable) {
            LaunchGuard.run("a11y-masterRead") { throw t }; false
        }
        // v4.2.46 safe mode kill switch: a system rebind
        // must not resurrect service/sources/overlay while
        // safe. Bind state above stays recorded so
        // diagnostics remain honest; nothing starts.
        val safe = try { Prefs.safeMode } catch (t: Throwable) {
            true
        }
        if (safe) {
            LaunchGuard.run("a11y-safeMode") {
                DiagLog.log(DiagLog.A11Y,
                    "service connected in safe mode; " +
                        "service/sources/overlay not started")
                OverlayController.detach()
            }
        }
        if (master && !safe) {
            LaunchGuard.run("a11y-heartbeat") {
                IslandService.armHeartbeat(this)
            }
            LaunchGuard.run("a11y-service") { IslandService.start(this) }
            LaunchGuard.run("a11y-flashlight") {
                FlashlightSource.start(this, from = "accessibility")
            }
            LaunchGuard.run("a11y-battery") { BatterySource.start(this) }
            LaunchGuard.run("a11y-capsule") { CapsuleHub.start(this) }
            LaunchGuard.run("a11y-media") { MediaSource.start(this) }
        }
        // In safe mode onAccessibilityBound only records
        // the bind and detaches; it never attaches.
        LaunchGuard.run("a11y-overlay") {
            OverlayController.onAccessibilityBound(this)
        }
        boundAtElapsedMs = SystemClock.elapsedRealtime()
        lostHandled = false
        LaunchGuard.run("a11y-diag441") { logBindDiagnostics() }
        // Healthy bind (>=30s) clears fast-unbind history.
        handler.postDelayed({
            if (instance === this && !lostHandled &&
                !safeModeOn()) {
                LaunchGuard.run("a11y-healthy") {
                    Prefs.init(this)
                    if (Prefs.a11yFastUnbinds.isNotEmpty()) {
                        Prefs.a11yFastUnbinds = ""
                        DiagLog.log(DiagLog.A11Y,
                            "a11y healthy bound>=30s history cleared")
                    }
                }
            }
        }, A11yBindLogic.HEALTHY_BOUND_MS)
        // v4.2.41: HeadsUp/Shizuku self-grant + Maps/nav scans
        // deferred off the bind path (Find X8 unbinds ~2s in;
        // heavy bind work must not be the trigger / churn).
        handler.postDelayed({
            if (instance !== this || lostHandled ||
                safeModeOn()) return@postDelayed
            LaunchGuard.run("a11y-headsup") {
                HeadsUpBlock.reapply(
                    this, "accessibility-bind", force = true)
            }
            LaunchGuard.run("a11y-mapsWindow") { scanMapsWindow() }
            LaunchGuard.run("a11y-navSweep") {
                GravlNotificationListenerService.pullNavSweep()
            }
        }, 3000L)
    }

    /** Honest bind diagnostics: install source, battery state,
     *  historical exit reasons (API 30+). No content logged. */
    private fun logBindDiagnostics() {
        val installSource = try {
            if (Build.VERSION.SDK_INT >= 30) {
                packageManager.getInstallSourceInfo(packageName)
                    .installingPackageName ?: "unknown"
            } else {
                @Suppress("DEPRECATION")
                packageManager.getInstallerPackageName(packageName)
                    ?: "unknown"
            }
        } catch (e: Exception) { "unknown" }
        val batteryOpt = try {
            val pm = getSystemService(
                android.os.PowerManager::class.java)
            pm?.isIgnoringBatteryOptimizations(packageName)
        } catch (e: Exception) { null }
        var exits = ""
        if (Build.VERSION.SDK_INT >= 30) {
            exits = try {
                val am = getSystemService(
                    android.app.ActivityManager::class.java)
                am?.getHistoricalProcessExitReasons(
                    packageName, 0, 3)
                    ?.joinToString(",") {
                        "${it.reason}/${it.status}" } ?: ""
            } catch (e: Exception) { "" }
        }
        DiagLog.log(
            DiagLog.A11Y,
            "a11yDiag installSource=$installSource " +
                "batteryUnrestricted=$batteryOpt " +
                "sdk=${Build.VERSION.SDK_INT} exits=[$exits] " +
                "lastBoundMs=${Prefs.a11yLastBoundMs}")
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        event ?: return
        try {
            handleEvent(event)
        } catch (t: Throwable) {
            DiagLog.log(DiagLog.A11Y, "event handler failed ${t.javaClass.simpleName}")
        }
    }

    private fun handleEvent(event: AccessibilityEvent) {
        val pkg = event.packageName?.toString() ?: return
        // Screen Sense hidden for a share/edit/search: the
        // scan re-shows when the scanned app returns. Fed
        // before every filter (chooser pkgs included).
        if (event.eventType ==
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED &&
            SenseOverlayWindow.isHiddenForExternal
        ) {
            SenseOverlayWindow.onForegroundPackage(pkg)
        }
        // Own overlay/settings events: nothing to classify, and
        // reacting to ourselves risks feedback loops (v4.2.41).
        if (pkg == packageName) return
        // Clock sync removed in v4.2.4 (FIX424-CLOCK §5.7): the
        // anchor model ticks digits without reading the Clock UI.
        // System panel avoidance: hide pill only while recorder
        // controls are on top (volume panel coexists, v4.2.19).
        // Match className AND window text with
        // normalised keywords (class names have no spaces, so the old
        // "screen recording" keyword could never match). The gate
        // auto-clears after 3s in OverlayController (root cause 2).
        // Recorder toolbar changed: let the control hub re-classify
        // (throttled inside the hub; other pkgs ignored).
        if (pkg == "com.oplus.screenrecorder" &&
            (event.eventType ==
                AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED ||
                event.eventType ==
                    AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED ||
                event.eventType ==
                    AccessibilityEvent.TYPE_WINDOWS_CHANGED)
        ) {
            RecordingControlHub.onToolbarEvent()
        }
        if (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            val className = event.className?.toString()
            val texts = event.text?.map { it?.toString() } ?: emptyList()
            val panel = PanelGate.isPanelWindow(className, texts)
            if (PanelGate.isVolumePanelWindow(className, texts)) {
                // Structure only: island stays visible beside the
                // system volume panel; live pill is not replaced.
                DiagLog.log(
                    DiagLog.GATE,
                    "volumePanel seen pkg=$pkg gate=off " +
                        "hasActivity=" +
                        IslandState.state.value.hasActivity
                )
            }
            OverlayController.setPanelAvoidance(
                panel, source = "$pkg/${className ?: "?"}"
            )
        }
        // v4.2.30 instant routes (event-driven, no polling).
        val type = event.eventType
        if (type == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED ||
            type == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED
        ) {
            if (pkg in PaymentLogic.UPI_PKGS) {
                foregroundUpiPkg = pkg
                maybePaymentScan(pkg, event)
            } else if (
                type == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED &&
                foregroundUpiPkg.isNotEmpty() &&
                pkg != packageName &&
                pkg != "com.android.systemui" && pkg != "android"
            ) {
                // UPI app left the foreground: re-arm the
                // success-screen session for a genuine repeat.
                foregroundUpiPkg = ""
                paymentSession.onPkgLeftForeground()
            }
        }
        if (type == AccessibilityEvent.TYPE_WINDOWS_CHANGED ||
            type == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED ||
            // Maps PiP content refreshes (distance/ETA ticks)
            // arrive as content changes, not window changes.
            (type ==
                AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED &&
                pkg == MapsPipHub.MAPS_PKG)
        ) {
            maybeMapsScan()
        }
        // Per-app rules: foreground app + immersive state.
        // Re-evaluated on window changes too, so entering /
        // leaving immersive inside one app (video fullscreen)
        // and returning to launcher never leave a stale
        // foreground package hiding the island.
        if (type == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED ||
            type == AccessibilityEvent.TYPE_WINDOWS_CHANGED
        ) {
            maybeForegroundScan()
        }
        // Screen Sense Phase 1: structure-only, throttled,
        // coalesced off-main. No new event types.
        if (Prefs.screenSenseEnabled &&
            (type == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED ||
                type == AccessibilityEvent.TYPE_WINDOWS_CHANGED)
        ) {
            val now = SystemClock.elapsedRealtime()
            if (now - lastScreenSenseMs >= 800L) {
                lastScreenSenseMs = now
                requestScreenSenseScan(applicationContext, pkg)
            }
        }
    }

    @Volatile private var lastScreenSenseMs: Long = 0L

    /**
     * Instant payment scan (owner speed order: <300ms from
     * success screen). Immediate on the event; only duplicate
     * scans inside 120ms are throttled, with one trailing scan
     * so a success text landing just after the window event
     * is never missed. Cheap first pass = success phrase in
     * event texts; full node walk only for a foreground UPI
     * pkg while Payment is on. Publish happens before icon
     * load / overlay ensure (PaymentPublisher).
     */
    private fun maybePaymentScan(
        pkg: String, event: AccessibilityEvent
    ) {
        val eventElapsedMs = SystemClock.elapsedRealtime()
        if (!Prefs.masterEnabled || !Prefs.paymentEnabled) return
        val now = eventElapsedMs
        if (now - lastPaymentScanMs < 120L) {
            if (!paymentScanPending) {
                paymentScanPending = true
                handler.postDelayed({
                    paymentScanPending = false
                    if (foregroundUpiPkg == pkg) {
                        runPaymentScan(pkg, eventElapsedMs)
                    }
                }, 120L - (now - lastPaymentScanMs))
            }
            return
        }
        runPaymentScan(pkg, eventElapsedMs)
    }

    private fun runPaymentScan(pkg: String, eventElapsedMs: Long) {
        lastPaymentScanMs = SystemClock.elapsedRealtime()
        if (!Prefs.masterEnabled || !Prefs.paymentEnabled) return
        // Window texts are collected on the scan lane (getRoot
        // IPC must never run on main, GitHub #6); evaluation +
        // publish post back to main so paymentSession /
        // foregroundUpiPkg stay main-confined. Gate coalescing
        // keeps only the latest pkg/event for a trailing rerun.
        pendingPaymentPkg = pkg
        pendingPaymentEventMs = eventElapsedMs
        runGated(paymentGate, scanExecutor) {
            val scanPkg = pendingPaymentPkg
            val scanEventMs = pendingPaymentEventMs
            val texts = collectWindowTexts(scanPkg)
            if (texts.isEmpty()) return@runGated
            handler.post {
                try {
                    evalPaymentScan(scanPkg, scanEventMs, texts)
                } catch (t: Throwable) {
                    DiagLog.log(DiagLog.A11Y,
                        "payment eval failed " +
                            t.javaClass.simpleName)
                }
            }
        }
    }

    /** Main thread: session evaluation + publish. */
    private fun evalPaymentScan(
        pkg: String, eventElapsedMs: Long, texts: List<String>
    ) {
        // UPI app left while collecting: stale screen, drop.
        if (foregroundUpiPkg != pkg) return
        if (!Prefs.masterEnabled || !Prefs.paymentEnabled) return
        // Cheap first pass before full evaluation.
        if (!PaymentScreenLogic.hasSuccessPhrase(texts)) {
            paymentSession.onEval(
                pkg,
                PaymentScreenLogic.Eval(
                    PaymentScreenLogic.Decision.ABSENT
                )
            )
            return
        }
        val eval = PaymentScreenLogic.evaluate(pkg, texts)
        val fire = paymentSession.onEval(pkg, eval)
        if (eval.decision != PaymentScreenLogic.Decision.FIRE) {
            // Candidate screen, rejected: structure-only diag,
            // throttled per decision so content-change bursts
            // cannot flood the log.
            val key = pkg + ":" + eval.decision.name
            val now = SystemClock.elapsedRealtime()
            if (key != lastPayDiagKey ||
                now - lastPayDiagMs >= 5_000L
            ) {
                lastPayDiagKey = key
                lastPayDiagMs = now
                PaymentPublisher.logDiag(
                    pkg, "a11y", null,
                    eval.decision.name.lowercase(),
                    eventElapsedMs,
                    pattern = "success_phrase"
                )
            }
            return
        }
        if (!fire) return // same success session, already fired
        val result = eval.result ?: return
        PaymentPublisher.publish(
            context = this,
            pkg = pkg,
            result = result,
            route = "a11y",
            eventElapsedMs = eventElapsedMs,
            cardId = "payment_instant",
            // Session re-arm guarantees a genuine new payment.
            forceNewSession = true,
            ensureOverlay = true
        )
    }

    /** Visible node texts of [pkg]'s window, in memory only.
     *  Capped nodes/depth; text + contentDescription only.
     *  BACKGROUND THREAD ONLY (GitHub #6): rootInActiveWindow /
     *  getRoot IPC for an own window is answered on the main
     *  thread, so calling this from main self-deadlocks. The
     *  main-thread guard makes that structurally impossible. */
    private fun collectWindowTexts(pkg: String): List<String> {
        if (onMainThread()) {
            DiagLog.log(DiagLog.A11Y,
                "collectWindowTexts blocked on main pkg=$pkg")
            return emptyList()
        }
        val root = try {
            val active = rootInActiveWindow
            if (active?.packageName?.toString() == pkg) {
                active
            } else {
                safeWindows().firstNotNullOfOrNull { win ->
                    // safeRoot skips own overlay windows pre-IPC.
                    safeRoot(win)?.takeIf {
                        it.packageName?.toString() == pkg
                    }
                }
            }
        } catch (t: Throwable) { null } ?: return emptyList()
        val out = ArrayList<String>(64)
        var visited = 0
        fun walk(node: AccessibilityNodeInfo, depth: Int) {
            if (depth > 14 || visited >= 220 || out.size >= 96) {
                return
            }
            visited++
            val text = node.text?.toString()?.trim()
            if (!text.isNullOrEmpty()) out += text
            val desc = node.contentDescription?.toString()?.trim()
            if (!desc.isNullOrEmpty() && desc != text) out += desc
            for (i in 0 until node.childCount) {
                val child = try {
                    node.getChild(i)
                } catch (t: Throwable) { null } ?: continue
                walk(child, depth + 1)
                if (visited >= 220) return
            }
        }
        try {
            walk(root, 0)
        } catch (t: Throwable) {
            DiagLog.log(
                DiagLog.A11Y,
                "payment scan FAILED ${t.javaClass.simpleName}"
            )
        }
        return out
    }

    private fun maybeForegroundScan() {
        val now = SystemClock.elapsedRealtime()
        if (now - lastForegroundScanMs < 300L) {
            if (!foregroundScanPending) {
                foregroundScanPending = true
                handler.postDelayed({
                    foregroundScanPending = false
                    scanForeground()
                }, 300L - (now - lastForegroundScanMs))
            }
            return
        }
        scanForeground()
    }

    private fun scanForeground() {
        lastForegroundScanMs = SystemClock.elapsedRealtime()
        // Background lane (GitHub #6); state posts to main.
        // statusBarSeen/gameCache are confined to this lane.
        runGated(foregroundGate, scanExecutor) {
            scanForegroundOnBg()
        }
    }

    private fun scanForegroundOnBg() {
        val wins = safeWindows()
        if (wins.isEmpty()) return
        val dm = resources.displayMetrics
        // Status bar visible? A thin system window pinned to
        // the top. Edge-to-edge apps keep it; immersive hides
        // it. Only trusted after being seen once. Bounds are
        // local metadata: check them BEFORE any getRoot IPC,
        // and skip own overlay windows outright.
        var statusBarVisible = false
        for (win in wins) {
            try {
                val b = Rect(); win.getBoundsInScreen(b)
                if (b.top > 0 || b.height() <= 0 ||
                    b.height() >= dm.heightPixels * 0.12 ||
                    b.width() < dm.widthPixels * 0.9
                ) continue
                val rootPkg =
                    safeRoot(win)?.packageName?.toString()
                if (rootPkg == "com.android.systemui" ||
                    rootPkg == "android"
                ) {
                    statusBarVisible = true
                    statusBarSeen = true
                }
            } catch (t: Throwable) { }
        }
        val activePkg = try {
            rootInActiveWindow?.packageName?.toString()
        } catch (t: Throwable) { null }
        // One root query per application window, reused for
        // selection + package (was up to 3x per window).
        val appWins = wins.filter { win ->
            try {
                win.type == AccessibilityWindowInfo
                    .TYPE_APPLICATION
            } catch (t: Throwable) { false }
        }.map { win ->
            win to safeRoot(win)?.packageName?.toString()
        }
        val appEntry = appWins.firstOrNull { (_, rootPkg) ->
            rootPkg != null && rootPkg == activePkg
        } ?: appWins.firstOrNull { (win, _) ->
            try { win.isActive } catch (t: Throwable) { false }
        }
        val appWin = appEntry?.first
        val pkg = appEntry?.second ?: activePkg ?: ""
        if (pkg.isBlank() || pkg == packageName ||
            pkg == "com.android.systemui" || pkg == "android"
        ) {
            // Launcher / own app / system UI: clear stale
            // foreground so no hide rule sticks.
            handler.post {
                OverlayController.onForegroundApp("", false, false)
            }
            return
        }
        var fullBounds = false
        try {
            if (appWin != null) {
                val b = Rect(); appWin.getBoundsInScreen(b)
                fullBounds =
                    b.width() >= dm.widthPixels * 0.98 &&
                    b.height() >= dm.heightPixels * 0.98
            }
        } catch (t: Throwable) { }
        val immersive = PerAppGateLogic.immersive(
            fullBounds, statusBarVisible, statusBarSeen)
        val game = gameCache.getOrPut(pkg) {
            try {
                val info = packageManager.getApplicationInfo(pkg, 0)
                Build.VERSION.SDK_INT >= 26 &&
                    info.category ==
                    android.content.pm.ApplicationInfo.CATEGORY_GAME
            } catch (t: Throwable) { false }
        }
        handler.post {
            OverlayController.onForegroundApp(pkg, immersive, game)
        }
    }

    /** Maps window tracker: PiP / foreground / absent,
     *  transitions only (MapsPipHub dedupes + logs). */
    private fun maybeMapsScan() {
        val now = SystemClock.elapsedRealtime()
        if (now - lastMapsScanMs < 250L) {
            if (!mapsScanPending) {
                mapsScanPending = true
                handler.postDelayed({
                    mapsScanPending = false
                    scanMapsWindow()
                }, 250L - (now - lastMapsScanMs))
            }
            return
        }
        scanMapsWindow()
    }

    private fun scanMapsWindow() {
        lastMapsScanMs = SystemClock.elapsedRealtime()
        // Background lane (GitHub #6); hub state posts to main.
        // lastMapsDataMs is confined to this lane.
        runGated(mapsGate, scanExecutor) { scanMapsWindowOnBg() }
    }

    private fun scanMapsWindowOnBg() {
        val wins = safeWindows()
        if (wins.isEmpty()) return
        val dm = resources.displayMetrics
        var state = MapsPipHub.MapsWindow.ABSENT
        for (win in wins) {
            // safeRoot skips own overlay windows before the
            // getRoot IPC; Maps is never an overlay window.
            val root = safeRoot(win) ?: continue
            if (root.packageName?.toString() !=
                MapsPipHub.MAPS_PKG
            ) continue
            val pip = try {
                win.isInPictureInPictureMode
            } catch (t: Throwable) { false }
            if (pip) {
                state = MapsPipHub.MapsWindow.PIP
                break
            }
            val bounds = Rect()
            try { win.getBoundsInScreen(bounds) } catch (t: Throwable) { }
            val small = bounds.width() > 0 &&
                bounds.width() < dm.widthPixels * 0.65 &&
                bounds.height() < dm.heightPixels * 0.45
            if (small &&
                win.type ==
                AccessibilityWindowInfo.TYPE_APPLICATION
            ) {
                state = MapsPipHub.MapsWindow.PIP
                break
            }
            state = MapsPipHub.MapsWindow.FOREGROUND
        }
        val foundState = state
        handler.post {
            MapsPipHub.onMapsWindow(this, foundState, "a11y")
        }
        // v4.2.31: harvest real nav data from Maps window texts
        // (PiP shows distance/ETA; foreground nav screen too, so
        // PiP card is data-rich instantly). Throttled 1s.
        // Cache ONLY during active navigation / PiP: browsing
        // Maps must never seed a later PiP card with place
        // distances or opening hours.
        if (state == MapsPipHub.MapsWindow.PIP ||
            (state == MapsPipHub.MapsWindow.FOREGROUND &&
                MapsPipHub.isActiveNav())
        ) {
            val now = SystemClock.elapsedRealtime()
            if (now - lastMapsDataMs >= 1_000L) {
                lastMapsDataMs = now
                val data = NavPipDataLogic.parse(
                    collectWindowTexts(MapsPipHub.MAPS_PKG))
                if (data.hasData) {
                    handler.post {
                        MapsPipHub.updateData(this, data)
                    }
                    DiagLog.log(DiagLog.NOTIF,
                        "navDiag pipData hasDistance=" +
                        data.distanceText.isNotBlank() +
                        " hasInstruction=" +
                        data.instruction.isNotBlank() +
                        " hasEta=" + data.etaLine.isNotBlank() +
                        " maneuver=" + data.maneuver)
                }
            }
        }
    }

    override fun onInterrupt() { /* no-op */ }

    data class RecordingSnapshot(
        val windowHeaders: List<String>,
        val ownBounds: String,
        val nodeChunks: List<String>,
        val recorderWindowCount: Int,
        val systemUiWindowCount: Int,
        val recorderVerbs: Map<ToolbarNodeLogic.Verb, ToolbarNodeLogic.KindBy>,
        val verbSummary: String,
        val clickableCount: Int,
        val unclassifiedCount: Int,
        val timerSummary: String,
        val recorderTimerSec: Long?,
        val shapeSig: String
    )

    private data class CollectedNode(
        val input: ToolbarNodeLogic.NodeInput,
        val pkg: String,
        val windowIdx: Int
    )

    /**
     * Diag/state snapshot (FIX426-C §6.4/§7): ALL windows
     * enumerated shape-only; nodes walked for recorder + SystemUI
     * windows (cap 120/window, depth ≤12), clickable + label +
     * timer nodes retained, subtree-merged verb per clickable.
     * Raw text/desc/stateDesc never leave this process. No
     * clicking in v4.2.6.
     */
    /**
     * Synchronous API kept for existing callers, but NEVER
     * queries windows on the main thread (GitHub #6: the
     * 1-2s main-thread poll walked our own overlay root and
     * self-deadlocked). Main-thread callers get the last
     * computed snapshot and trigger an async refresh, so
     * polls lag by at most one cycle; background callers
     * compute fresh and update the cache.
     */
    fun recordingSnapshot(): RecordingSnapshot {
        if (onMainThread()) {
            runGated(snapshotGate, controlExecutor) {
                cachedSnapshot = recordingSnapshotOnBg()
            }
            return cachedSnapshot ?: RecordingSnapshot(
                emptyList(), "none", emptyList(), 0, 0,
                emptyMap(), "", 0, 0, "", null, ""
            )
        }
        val snap = recordingSnapshotOnBg()
        cachedSnapshot = snap
        return snap
    }

    private fun recordingSnapshotOnBg(): RecordingSnapshot {
        val headers = mutableListOf<String>()
        var ownBounds = "none"
        val collected = mutableListOf<CollectedNode>()
        var recorderWindows = 0
        var systemUiWindows = 0
        val wins = safeWindows()
        wins.forEachIndexed { winIdx, win ->
            // safeRoot skips own overlay windows before the
            // getRoot IPC; their bounds/type are still listed.
            val root = safeRoot(win)
            val rootPkg = root?.packageName?.toString() ?: ""
            val winType = try { win.type } catch (t: Throwable) { -1 }
            val bounds = Rect()
            try { win.getBoundsInScreen(bounds) } catch (t: Throwable) { }
            val pkgLabel = when {
                A11yWindowLogic.isOwnOverlayType(winType) ->
                    "own-overlay"
                rootPkg == packageName -> "own"
                rootPkg == "com.oplus.screenrecorder" ||
                    rootPkg == "com.android.systemui" ||
                    rootPkg == "android" -> rootPkg
                else -> "other:${DiagLog.idHash(rootPkg).take(8)}"
            }
            if (rootPkg == packageName ||
                A11yWindowLogic.isOwnOverlayType(winType)
            ) {
                ownBounds = "${bounds.width()}x${bounds.height()}" +
                    "@${bounds.left},${bounds.top}"
            }
            headers += "$winIdx:$pkgLabel:${win.type}:${win.layer}:" +
                "focused=${if (win.isFocused) 1 else 0}:" +
                "active=${if (win.isActive) 1 else 0}:" +
                "${bounds.width()}x${bounds.height()}@${bounds.left},${bounds.top}:" +
                "root=${root?.className?.toString()?.substringAfterLast('.') ?: "none"}:" +
                "children=${root?.childCount ?: 0}"
            if (root == null) return@forEachIndexed
            val isRecorder = ScreenRecLogic.isRecorderPackage(rootPkg)
            val isSystemUi = rootPkg == "com.android.systemui"
            if (!isRecorder && !isSystemUi) return@forEachIndexed
            if (isRecorder) recorderWindows++ else systemUiWindows++
            val windowNodes = mutableListOf<CollectedNode>()
            fun merged(node: AccessibilityNodeInfo, depth: Int): Array<String> {
                // text, desc, viewId, stateDesc merged over subtree.
                val out = arrayOf(
                    node.text?.toString() ?: "",
                    node.contentDescription?.toString() ?: "",
                    node.viewIdResourceName ?: "",
                    if (Build.VERSION.SDK_INT >= 30) {
                        node.stateDescription?.toString() ?: ""
                    } else ""
                )
                if (depth < 3) {
                    for (i in 0 until node.childCount) {
                        val child = try {
                            node.getChild(i)
                        } catch (t: Throwable) { null } ?: continue
                        val sub = merged(child, depth + 1)
                        for (j in out.indices) {
                            if (out[j].isBlank()) out[j] = sub[j]
                        }
                    }
                }
                return out
            }
            fun walk(
                node: AccessibilityNodeInfo, depth: Int, path: String
            ) {
                if (depth > 12 || windowNodes.size >= 120) return
                val nb = Rect()
                try { node.getBoundsInScreen(nb) } catch (t: Throwable) { }
                val text = node.text?.toString() ?: ""
                val desc = node.contentDescription?.toString() ?: ""
                val stateDesc = if (Build.VERSION.SDK_INT >= 30) {
                    node.stateDescription?.toString() ?: ""
                } else ""
                val clickable = node.isClickable && node.isEnabled &&
                    node.isVisibleToUser
                val probe = ToolbarNodeLogic.NodeInput(
                    text = text, desc = desc
                )
                val retain = clickable || text.isNotBlank() ||
                    desc.isNotBlank() || stateDesc.isNotBlank() ||
                    ToolbarNodeLogic.isTimerNode(probe)
                if (retain) {
                    val m = if (clickable) {
                        merged(node, 0)
                    } else arrayOf("", "", "", "")
                    windowNodes += CollectedNode(
                        ToolbarNodeLogic.NodeInput(
                            text = text, desc = desc,
                            viewId = node.viewIdResourceName ?: "",
                            className = node.className?.toString() ?: "",
                            clickable = clickable,
                            left = nb.left, top = nb.top,
                            right = nb.right, bottom = nb.bottom,
                            stateDesc = stateDesc,
                            pkg = rootPkg, windowIdx = winIdx,
                            mergedText = m[0], mergedDesc = m[1],
                            mergedViewId = m[2], mergedStateDesc = m[3],
                            depth = depth, path = path,
                            childCount = node.childCount,
                            longClickable = node.isLongClickable,
                            enabled = node.isEnabled,
                            visible = node.isVisibleToUser,
                            checkable = node.isCheckable,
                            checked = node.isChecked,
                            selected = node.isSelected,
                            focusable = node.isFocusable,
                            actionsMask = try {
                                node.actionList.fold(0) { acc, a ->
                                    acc or a.id
                                }
                            } catch (t: Throwable) { 0 }
                        ),
                        rootPkg, winIdx
                    )
                }
                for (i in 0 until node.childCount) {
                    val child = try {
                        node.getChild(i)
                    } catch (t: Throwable) { null } ?: continue
                    walk(child, depth + 1, "$path.$i")
                }
            }
            walk(root, 0, "0")
            collected += windowNodes
        }
        // Classification with provenance; state signals only from
        // recorder-package windows.
        val recorderNodes = collected.filter {
            ScreenRecLogic.isRecorderPackage(it.pkg)
        }
        val recorderClassified = ToolbarNodeLogic.classify(
            recorderNodes.map { it.input }
        )
        val allClassified = ToolbarNodeLogic.classify(
            collected.map { it.input }
        )
        val verbSummary = collected.indices.mapNotNull { i ->
            val hit = allClassified.verbs.entries
                .firstOrNull { it.value.first == i } ?: return@mapNotNull null
            "${hit.key.name}@${hit.value.second.name.lowercase()}" +
                ":win${collected[i].windowIdx}:${collected[i].pkg}"
        }.joinToString(",")
        val clickables = collected.filter { it.input.clickable }
        val classifiedIdx = allClassified.verbs.values
            .map { it.first }.toSet()
        val unclassified = collected.indices.count { i ->
            collected[i].input.clickable && i !in classifiedIdx &&
                !ToolbarNodeLogic.isTimerNode(collected[i].input)
        }
        // Timer candidates: shape + wall-clock equality only.
        val wall = java.util.Calendar.getInstance()
        val wallHm = "%d:%02d".format(
            wall.get(java.util.Calendar.HOUR_OF_DAY),
            wall.get(java.util.Calendar.MINUTE)
        )
        val wallHm12 = "%d:%02d".format(
            wall.get(java.util.Calendar.HOUR).let {
                if (it == 0) 12 else it
            },
            wall.get(java.util.Calendar.MINUTE)
        )
        var recorderTimerSec: Long? = null
        val timerSummary = collected.mapNotNull { c ->
            if (!ToolbarNodeLogic.isTimerNode(c.input)) {
                return@mapNotNull null
            }
            val token = c.input.text.trim().ifBlank { c.input.desc.trim() }
            val sec = ElapsedAnchorLogic.parseTimeMs(token)
                ?.div(1000)
            if (ScreenRecLogic.isRecorderPackage(c.pkg) &&
                recorderTimerSec == null
            ) {
                recorderTimerSec = sec
            }
            "win${c.windowIdx}:${c.pkg}:shape=timer:" +
                "equalsWallClock=${token == wallHm || token == wallHm12}:" +
                "proven=${ScreenRecLogic.isRecorderPackage(c.pkg)}"
        }.joinToString(",")
        val nodeStrings = collected.map { c ->
            val n = c.input
            val verb = allClassified.verbs.entries
                .firstOrNull { collected[it.value.first] === c }
            "${n.path}:${n.depth}:" +
                "${n.className.substringAfterLast('.')}:" +
                "${n.viewId.substringAfterLast('/')}:t${n.text.length}:" +
                "d${n.desc.length}:s${n.stateDesc.length}:" +
                "textShape=${RecDiagLogic.textShape(n.text)}:" +
                "descShape=${RecDiagLogic.textShape(n.desc)}:" +
                "click=${if (n.clickable) 1 else 0}:" +
                "longClick=${if (n.longClickable) 1 else 0}:" +
                "enabled=${if (n.enabled) 1 else 0}:" +
                "visible=${if (n.visible) 1 else 0}:" +
                "checkable=${if (n.checkable) 1 else 0}:" +
                "checked=${if (n.checked) 1 else 0}:" +
                "selected=${if (n.selected) 1 else 0}:" +
                "focusable=${if (n.focusable) 1 else 0}:" +
                "actions=${n.actionsMask}:" +
                "${n.right - n.left}x${n.bottom - n.top}@${n.left},${n.top}:" +
                "children=${n.childCount}:" +
                "verb=${verb?.key?.name ?: "none"}:" +
                "verbBy=${verb?.value?.second?.name?.lowercase() ?: "none"}:" +
                "win=${c.windowIdx}:pkg=${c.pkg}"
        }
        val shapeSig = NotificationFingerprint.hash(
            "recshape", "",
            listOf(
                headers.joinToString(","),
                nodeStrings.joinToString(",") {
                    it.replace(Regex("@[0-9]+,[0-9]+"), "@b")
                }
            )
        )
        return RecordingSnapshot(
            windowHeaders = headers,
            ownBounds = ownBounds,
            nodeChunks = RecDiagLogic.chunk(nodeStrings),
            recorderWindowCount = recorderWindows,
            systemUiWindowCount = systemUiWindows,
            recorderVerbs = recorderClassified.verbs
                .mapValues { it.value.second },
            verbSummary = verbSummary,
            clickableCount = clickables.size,
            unclassifiedCount = unclassified,
            timerSummary = timerSummary,
            recorderTimerSec = recorderTimerSec,
            shapeSig = shapeSig
        )
    }


    // ---- v4.2.8 live node control (proven toolbar / dialer) ----
    data class LiveRecorder(
        val expanded: Boolean, val togglePresent: Boolean,
        val endPresent: Boolean, val expandPresent: Boolean,
        val timerSec: Long?,
        // v4.2.9 End confirm signals (owner diag 21:00:47):
        // preview_rootview = recording stopped, share preview up;
        // toolbarPresent = tv_record_time/fl_container still live.
        val previewPresent: Boolean = false,
        val toolbarPresent: Boolean = false,
        val windowPresent: Boolean = false
    )

    /** Background thread only (see safeRoot). */
    private fun recorderRoot(): AccessibilityNodeInfo? {
        for (win in safeWindows()) {
            val root = safeRoot(win) ?: continue
            if (root.packageName?.toString() ==
                "com.oplus.screenrecorder"
            ) return root
        }
        return null
    }

    private fun findByIdSuffix(
        root: AccessibilityNodeInfo, suffix: String
    ): AccessibilityNodeInfo? {
        try {
            val hits = root.findAccessibilityNodeInfosByViewId(
                "com.oplus.screenrecorder:id/$suffix"
            )
            if (!hits.isNullOrEmpty()) return hits[0]
        } catch (t: Throwable) { }
        var found: AccessibilityNodeInfo? = null
        fun walk(node: AccessibilityNodeInfo, depth: Int) {
            if (found != null || depth > 12) return
            if ((node.viewIdResourceName ?: "")
                    .substringAfterLast('/') == suffix
            ) { found = node; return }
            for (i in 0 until node.childCount) {
                val c = try { node.getChild(i) } catch (t: Throwable) { null }
                    ?: continue
                walk(c, depth + 1)
                if (found != null) return
            }
        }
        walk(root, 0)
        return found
    }

    /**
     * Never queries windows on the main thread (GitHub #6):
     * main-thread callers (tap baseline, confirm checks) get
     * the last computed value + an async refresh; background
     * callers (tap click loop) compute fresh.
     */
    fun recorderControls(): LiveRecorder {
        if (onMainThread()) {
            runGated(recorderGate, controlExecutor) {
                cachedRecorder = recorderControlsOnBg()
            }
            return cachedRecorder
                ?: LiveRecorder(false, false, false, false, null)
        }
        val live = recorderControlsOnBg()
        cachedRecorder = live
        return live
    }

    private fun recorderControlsOnBg(): LiveRecorder {
        // v4.2.9 QA: search ALL recorder windows (toolbar and
        // preview can coexist; first-window-only missed preview).
        // safeRoot skips own overlay windows before getRoot IPC.
        val roots = safeWindows()
            .mapNotNull { win -> safeRoot(win) }
            .filter {
                it.packageName?.toString() ==
                    "com.oplus.screenrecorder"
            }
        if (roots.isEmpty()) {
            return LiveRecorder(false, false, false, false, null)
        }
        fun find(suffix: String) = roots.firstNotNullOfOrNull {
            findByIdSuffix(it, suffix)
        }
        val toggle = find("iv_play_or_pause")
        val end = find("iv_quit_or_finish")
        val expand = find("fl_container")
        val timerNode = find("tv_record_time")
        val preview = find("preview_rootview")
        val token = timerNode?.text?.toString()?.trim()
            ?: timerNode?.contentDescription?.toString()?.trim()
        val sec = token?.let {
            ElapsedAnchorLogic.parseTimeMs(it)?.div(1000)
        }
        fun usable(n: AccessibilityNodeInfo?) =
            n != null && n.isClickable && n.isEnabled && n.isVisibleToUser
        return LiveRecorder(
            expanded = usable(toggle) && usable(end),
            togglePresent = usable(toggle),
            endPresent = usable(end),
            expandPresent = usable(expand),
            timerSec = sec,
            previewPresent = preview != null &&
                preview.isVisibleToUser,
            toolbarPresent =
                (timerNode?.isVisibleToUser == true) ||
                    (expand?.isVisibleToUser == true),
            windowPresent = true
        )
    }

    /** Click a proven recorder toolbar node by exact id suffix.
     *  Re-found at click instant; never cached. From the main
     *  thread the click is dispatched to the control lane and
     *  true is returned optimistically (GitHub #6: querying
     *  windows on main self-deadlocks; callers confirm the
     *  resulting state and revert on timeout). */
    fun clickRecorderNode(suffix: String): Boolean {
        if (onMainThread()) {
            return try {
                controlExecutor.execute {
                    val clicked = try {
                        clickRecorderNodeOnBg(suffix)
                    } catch (t: Throwable) { false }
                    DiagLog.log(DiagLog.A11Y,
                        "clickRecorderNode async suffix=$suffix " +
                            "clicked=$clicked")
                }
                true
            } catch (t: Throwable) { false }
        }
        return clickRecorderNodeOnBg(suffix)
    }

    private fun clickRecorderNodeOnBg(suffix: String): Boolean {
        val root = recorderRoot() ?: return false
        val node = findByIdSuffix(root, suffix) ?: return false
        if (!node.isClickable || !node.isEnabled ||
            !node.isVisibleToUser
        ) return false
        return try {
            node.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        } catch (t: Throwable) { false }
    }

    /**
     * v4.2.8 dialer fallback: click the dialer's own Speaker /
     * Mute toggle (the route other island apps use when Telecom
     * ignores AudioManager). Searches only the call app's window,
     * never our overlay. Returns clicked or not.
     */
    fun clickCallAppControl(pkg: String, speaker: Boolean): Boolean {
        // Main thread: dispatch async, optimistic true; the
        // caller's confirm loop verifies and falls through to
        // the next route on timeout (GitHub #6).
        if (onMainThread()) {
            return try {
                controlExecutor.execute {
                    val clicked = try {
                        clickCallAppControlOnBg(pkg, speaker)
                    } catch (t: Throwable) { false }
                    DiagLog.log(DiagLog.A11Y,
                        "clickCallAppControl async pkg=$pkg " +
                            "speaker=$speaker clicked=$clicked")
                }
                true
            } catch (t: Throwable) { false }
        }
        return clickCallAppControlOnBg(pkg, speaker)
    }

    private fun clickCallAppControlOnBg(
        pkg: String, speaker: Boolean
    ): Boolean {
        val needles = if (speaker) {
            listOf("speaker")
        } else listOf("mute", "unmute")
        for (win in safeWindows()) {
            val root = safeRoot(win) ?: continue
            if (root.packageName?.toString() != pkg) continue
            var target: AccessibilityNodeInfo? = null
            fun walk(node: AccessibilityNodeInfo, depth: Int) {
                if (target != null || depth > 14) return
                val hay = listOf(
                    node.text?.toString() ?: "",
                    node.contentDescription?.toString() ?: "",
                    node.viewIdResourceName ?: ""
                ).joinToString(" ").lowercase()
                if (node.isClickable && node.isEnabled &&
                    node.isVisibleToUser &&
                    needles.any { hay.contains(it) } &&
                    !hay.contains("video")
                ) { target = node; return }
                for (i in 0 until node.childCount) {
                    val c = try { node.getChild(i) }
                        catch (t: Throwable) { null } ?: continue
                    walk(c, depth + 1)
                    if (target != null) return
                }
            }
            walk(root, 0)
            val node = target
            if (node != null) {
                return try {
                    node.performAction(
                        AccessibilityNodeInfo.ACTION_CLICK)
                } catch (t: Throwable) { false }
            }
        }
        return false
    }

    /** Dialer toggle state guess for mute/speaker confirm:
     *  true = on/muted, false = off, null = unknown/absent.
     *  Never queries windows on the main thread (GitHub #6:
     *  the confirm loop polls this every 50ms on main, and
     *  getRoot on our own overlay self-deadlocked). Main
     *  callers get the cached value; a gated background
     *  refresh runs when it is older than 120ms, so confirm
     *  sees fresh state within ~one refresh cycle. */
    fun callAppControlState(pkg: String, speaker: Boolean): Boolean? {
        val key = "$pkg|$speaker"
        if (onMainThread()) {
            val cached = cachedCallStates[key]
            val now = SystemClock.elapsedRealtime()
            if (cached == null || now - cached.atMs >= 120L) {
                pendingCallStateKeys += key
                runGated(callStateGate, controlExecutor) {
                    val keys = pendingCallStateKeys.toList()
                    pendingCallStateKeys.removeAll(keys.toSet())
                    for (k in keys) {
                        val parts = k.split("|")
                        val value = callAppControlStateOnBg(
                            parts[0], parts[1].toBoolean())
                        cachedCallStates[k] = CachedCallState(
                            value, SystemClock.elapsedRealtime())
                    }
                }
            }
            return cached?.value
        }
        val value = callAppControlStateOnBg(pkg, speaker)
        cachedCallStates[key] = CachedCallState(
            value, SystemClock.elapsedRealtime())
        return value
    }

    private fun callAppControlStateOnBg(
        pkg: String, speaker: Boolean
    ): Boolean? {
        val needles = if (speaker) listOf("speaker")
            else listOf("mute", "unmute")
        for (win in safeWindows()) {
            val root = safeRoot(win) ?: continue
            if (root.packageName?.toString() != pkg) continue
            var result: Boolean? = null
            var seen = false
            fun walk(node: AccessibilityNodeInfo, depth: Int) {
                if (seen || depth > 14) return
                val hay = listOf(
                    node.text?.toString() ?: "",
                    node.contentDescription?.toString() ?: "",
                    node.viewIdResourceName ?: ""
                ).joinToString(" ").lowercase()
                if (node.isClickable && node.isVisibleToUser &&
                    needles.any { hay.contains(it) } &&
                    !hay.contains("video")
                ) {
                    seen = true
                    result = when {
                        node.isCheckable -> node.isChecked
                        node.isSelected -> true
                        hay.contains("unmute") -> true
                        hay.contains("speaker on") ||
                            hay.contains("speaker: on") -> true
                        hay.contains("speaker off") ||
                            hay.contains("speaker: off") -> false
                        else -> null
                    }
                    return
                }
                for (i in 0 until node.childCount) {
                    val c = try { node.getChild(i) }
                        catch (t: Throwable) { null } ?: continue
                    walk(c, depth + 1)
                    if (seen) return
                }
            }
            walk(root, 0)
            if (seen) return result
        }
        return null
    }

    override fun onUnbind(intent: Intent?): Boolean {
        handleLost("onUnbind")
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        handleLost("onDestroy")
        super.onDestroy()
    }

    /** Once per bind, every step LaunchGuard-isolated so a
     *  failing cleanup step cannot crash / skip the rest.
     *  Fast unbind (<10s) x2 in 10min trips the breaker:
     *  overlay fallback stays, 400ms restart churn stops,
     *  repair guidance is throttled (v4.2.41). Revival/Protect
     *  untouched. */
    private fun handleLost(reason: String) {
        if (lostHandled) return
        lostHandled = true
        val boundMs = if (boundAtElapsedMs > 0L) {
            SystemClock.elapsedRealtime() - boundAtElapsedMs
        } else -1L
        var suppressRestart = false
        var guidanceDue = false
        var advancedProtection = false
        var apProbe = "probe-fail"
        LaunchGuard.run("a11y-lost-diag") {
            Prefs.init(this); DiagLog.init(this)
            val now = System.currentTimeMillis()
            val history = A11yBindLogic.record(
                A11yBindLogic.decode(Prefs.a11yFastUnbinds),
                boundMs, now)
            Prefs.a11yFastUnbinds = A11yBindLogic.encode(history)
            Prefs.a11yLastBoundMs = boundMs
            suppressRestart = !A11yBindLogic.mayRestart(history, now)
            guidanceDue = A11yBindLogic.guidanceDue(
                history, now, Prefs.a11yGuidanceAtMs)
            if (guidanceDue) Prefs.a11yGuidanceAtMs = now
            // Structure-only AP state: distinguishes an
            // Advanced Protection revoke (Find X8 / Android
            // 17 suspect) from an OEM kill. No personal data.
            val probe = try {
                AdvancedProtection.probe(this)
            } catch (t: Throwable) {
                AdvancedProtection.Probe.PROBE_FAIL
            }
            advancedProtection = AdvancedProtection.lockdown(
                probe == AdvancedProtection.Probe.ON,
                AdvancedProtection.restrictionPresent(this),
                Build.VERSION.SDK_INT)
            apProbe = probe.diag
            DiagLog.log(
                DiagLog.A11Y,
                "$reason boundMs=$boundMs " +
                    "ap=$apProbe " +
                    "isEnabled=${isEnabled(this)} " +
                    "fastUnbinds=${history.size} " +
                    "breakerTripped=$suppressRestart")
        }
        LaunchGuard.run("a11y-lost-payment") {
            paymentSession.onPkgLeftForeground()
            foregroundUpiPkg = ""
        }
        // Stop window-query lanes; a rebind gets a fresh
        // service instance with fresh executors. Queued scans
        // are dropped (gates reset via rejection handling).
        LaunchGuard.run("a11y-lost-executors") {
            scanExecutor.shutdownNow()
            controlExecutor.shutdownNow()
            cachedSnapshot = null
            cachedRecorder = null
            cachedCallStates.clear()
            pendingCallStateKeys.clear()
        }
        LaunchGuard.run("a11y-lost-maps") {
            MapsPipHub.onMapsWindow(
                this, MapsPipHub.MapsWindow.ABSENT, "a11y_$reason")
        }
        LaunchGuard.run("a11y-lost-foreground") {
            OverlayController.onForegroundApp("", false, false)
        }
        LaunchGuard.run("a11y-lost-overlay") {
            if (instance === this) {
                instance = null
                setBoundFlow(false)
                OverlayController.onAccessibilityUnbound(
                    suppressRestart = suppressRestart)
            }
        }
        // Toolbar buttons must disappear honestly when a11y dies.
        LaunchGuard.run("a11y-lost-recording") {
            RecordingControlHub.refresh()
        }
        // Warn on genuine revoke after a healthy bind too
        // (locked rule); fast-unbind churn warns throttled.
        if (guidanceDue || boundMs >= A11yBindLogic.HEALTHY_BOUND_MS) {
            LaunchGuard.run("a11y-lost-popup") {
                // Important: readable popup with X, never a
                // toast. Under AP lockdown the Accessibility
                // row is greyed out: repair-steps wording
                // would send the user into a dead loop, so
                // show the honest AP choice instead. AP on
                // Android 16 is not lockdown (normal repair).
                if (advancedProtection) {
                    AdvancedProtection.showPopup(this)
                } else {
                    ImportantPopupHub.show(
                        this, "a11y_keeps_off",
                        "Accessibility keeps turning off",
                        "Open Mohnish Island → Permissions " +
                            "for repair steps.",
                        actionLabel = "Open Mohnish Island"
                    ) {
                        try {
                            startActivity(
                                android.content.Intent(
                                    this,
                                    MainActivity::class.java)
                                    .addFlags(
                                        android.content.Intent
                                            .FLAG_ACTIVITY_NEW_TASK))
                        } catch (e: Exception) { /* stay */ }
                    }
                }
            }
        }
    }

    companion object {
        @Volatile var instance: ExpressiveIslandAccessibilityService? = null

        // Bound as a flow (v4.2.43): Setup/Home/Repair observe
        // the real bind landing instead of a stale resume-time
        // snapshot (false-warning root cause). Mirrors
        // instance; isBound() stays the synchronous truth.
        private val _boundFlow = MutableStateFlow(false)
        val boundFlow: StateFlow<Boolean> = _boundFlow

        internal fun setBoundFlow(bound: Boolean) {
            _boundFlow.value = bound
        }

        fun isEnabled(context: android.content.Context): Boolean {
            val flat = android.provider.Settings.Secure.getString(
                context.contentResolver,
                android.provider.Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
            )
            return AccessibilityParse.isEnabled(
                flat, context.packageName,
                ExpressiveIslandAccessibilityService::class.java.name
            )
        }

        /** Granted in Settings AND actually connected in this process. */
        fun isBound(): Boolean = instance != null

        /**
         * Screen Sense scan: structure only, <=300 nodes,
         * off-main coalesced. Returns false when a11y is off
         * (caller shows fallback popup once).
         */
        fun requestScreenSenseScan(
            context: android.content.Context,
            foregroundPkg: String = ""
        ): Boolean {
            val service = instance ?: return false
            val app = context.applicationContext
            ScreenSenseCollector.requestScan(
                rootProvider = { service.rootInActiveWindow },
                snapshotExtras = {
                    val pkg = foregroundPkg.ifBlank {
                        try {
                            service.rootInActiveWindow
                                ?.packageName?.toString() ?: ""
                        } catch (t: Throwable) { "" }
                    }
                    val category = try {
                        app.packageManager
                            .getApplicationInfo(pkg, 0).category
                    } catch (t: Throwable) { -1 }
                    val ime = try {
                        service.windows.any {
                            it.type == android.view.accessibility
                                .AccessibilityWindowInfo
                                .TYPE_INPUT_METHOD
                        }
                    } catch (t: Throwable) { false }
                    val media = try {
                        app.getSystemService(
                            android.media.AudioManager::class.java
                        )?.isMusicActive ?: false
                    } catch (t: Throwable) { false }
                    val locked = try {
                        app.getSystemService(
                            android.app.KeyguardManager::class.java
                        )?.isKeyguardLocked ?: false
                    } catch (t: Throwable) { false }
                    SenseSnapshot(
                        packageName = pkg,
                        appCategory = category,
                        imeVisible = ime,
                        mediaPlaying = media,
                        lockScreen = locked,
                        fullscreen =
                            OverlayController.foregroundFullscreen()
                    )
                },
                onSnapshot = { snap ->
                    ScreenSenseHub.onSnapshot(
                        snap, System.currentTimeMillis()
                    )
                    OverlayController.refreshVisibility()
                }
            )
            return true
        }

        /** Fast-unbind breaker currently tripped (v4.2.41). */
        fun fastUnbindTripped(
            context: android.content.Context
        ): Boolean {
            Prefs.init(context)
            return A11yBindLogic.tripped(
                A11yBindLogic.decode(Prefs.a11yFastUnbinds),
                System.currentTimeMillis())
        }

        fun openNotifications(): Boolean = try {
            instance?.performGlobalAction(
                GLOBAL_ACTION_NOTIFICATIONS) == true
        } catch (e: Exception) { false }

        fun takeScreenshot(): Boolean {
            val service = instance ?: return false
            if (Build.VERSION.SDK_INT < 30) return false
            return try {
                service.takeScreenshot(
                    Display.DEFAULT_DISPLAY,
                    service.mainExecutor,
                    object : TakeScreenshotCallback {
                        override fun onSuccess(result: ScreenshotResult) {
                            var saved = false
                            try {
                                val bitmap = Bitmap.wrapHardwareBuffer(
                                    result.hardwareBuffer, result.colorSpace
                                )?.copy(Bitmap.Config.ARGB_8888, false)
                                result.hardwareBuffer.close()
                                if (bitmap != null) {
                                    saved = saveToGallery(service, bitmap)
                                    bitmap.recycle()
                                }
                            } catch (e: Exception) { saved = false }
                            if (saved) {
                                // Trivial confirmation: subtle.
                                Toast.makeText(
                                    service, "Screenshot saved",
                                    Toast.LENGTH_SHORT
                                ).show()
                            } else {
                                ImportantPopupHub.show(
                                    service, "screenshot_failed",
                                    "Screenshot failed",
                                    "Try again.")
                            }
                        }

                        override fun onFailure(errorCode: Int) {
                            ImportantPopupHub.show(
                                service, "screenshot_failed",
                                "Screenshot failed", "Try again.")
                        }
                    }
                )
                true
            } catch (e: Exception) {
                false
            }
        }

        /** Scoped-storage save: MediaStore insert into
         *  Pictures/Screenshots (no storage permission). */
        private fun saveToGallery(
            context: android.content.Context, bitmap: Bitmap
        ): Boolean {
            val name = "Island_${System.currentTimeMillis()}.png"
            val values = android.content.ContentValues().apply {
                put(
                    android.provider.MediaStore.Images.Media
                        .DISPLAY_NAME, name)
                put(
                    android.provider.MediaStore.Images.Media
                        .MIME_TYPE, "image/png")
                if (Build.VERSION.SDK_INT >= 29) {
                    put(
                        android.provider.MediaStore.Images.Media
                            .RELATIVE_PATH,
                        android.os.Environment.DIRECTORY_PICTURES +
                            "/Screenshots")
                    put(
                        android.provider.MediaStore.Images.Media
                            .IS_PENDING, 1)
                }
            }
            val resolver = context.contentResolver
            val uri = resolver.insert(
                android.provider.MediaStore.Images.Media
                    .EXTERNAL_CONTENT_URI, values) ?: return false
            return try {
                val ok = resolver.openOutputStream(uri)?.use { out ->
                    bitmap.compress(
                        Bitmap.CompressFormat.PNG, 100, out)
                } ?: false
                if (ok && Build.VERSION.SDK_INT >= 29) {
                    values.clear()
                    values.put(
                        android.provider.MediaStore.Images.Media
                            .IS_PENDING, 0)
                    resolver.update(uri, values, null, null)
                }
                if (!ok) resolver.delete(uri, null, null)
                ok
            } catch (e: Exception) {
                try { resolver.delete(uri, null, null) }
                catch (ignored: Exception) { }
                false
            }
        }
    }
}

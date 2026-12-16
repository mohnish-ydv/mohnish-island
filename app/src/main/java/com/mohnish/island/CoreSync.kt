package com.mohnish.island

import android.app.Application
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import java.io.File
import java.net.URLDecoder
import java.net.URLEncoder

/**
 * v4.2.13 process split (Recents-swipe persistence).
 *
 * The settings UI runs in a separate `:ui` process (MainActivity /
 * WidgetConfigActivity), so swiping the app card out of Recents kills
 * only the UI process. Everything that keeps the island alive —
 * foreground service, overlay windows, accessibility + notification
 * listener services, event sources — stays in the core (main) process,
 * which is the same arrangement dynamicSpot uses to survive the swipe.
 *
 * The two processes talk through:
 *  - [CoreCommand]: explicit, non-exported broadcast intents from UI
 *    to core (master on/off, previews, calibration, ...). An explicit
 *    broadcast also wakes the core process if it is dead.
 *  - [Prefs] commit() writes + a core-side XML reload override, so a
 *    preference written in the UI process is what core getters return.
 *  - [CoreStatus]: a small snapshot file written by core (bound
 *    states, heads-up status, companion state, ...) that the UI reads
 *    freshness-checked instead of touching core singletons that do
 *    not exist in its process.
 *
 * Honest limit, unchanged: Force stop still stops everything until
 * the owner opens the app again. No non-root app can survive that.
 */
object ProcessGuard {
    enum class Kind { CORE, UI, OTHER }

    @Volatile private var packageName: String? = null
    @Volatile private var processName: String? = null

    fun init(context: Context) {
        packageName = context.packageName
        processName = currentProcessName()
    }

    fun currentProcessName(): String? = try {
        Application.getProcessName()
    } catch (t: Throwable) {
        null
    }

    /** Pure classification, unit-tested. */
    fun classify(packageName: String?, processName: String?): Kind {
        val proc = processName?.takeIf { it.isNotBlank() } ?: return Kind.CORE
        val pkg = packageName?.takeIf { it.isNotBlank() }
        if (pkg != null) {
            return when (proc) {
                pkg -> Kind.CORE
                "$pkg:ui" -> Kind.UI
                else -> Kind.OTHER
            }
        }
        // Package unknown (very early / unit tests): the core process
        // is the one without a ":suffix".
        return when {
            proc.endsWith(":ui") -> Kind.UI
            ':' in proc -> Kind.OTHER
            else -> Kind.CORE
        }
    }

    fun kind(): Kind = classify(
        packageName, processName ?: currentProcessName()
    )

    fun isCoreProcess(): Boolean = kind() == Kind.CORE
    fun isUiProcess(): Boolean = kind() == Kind.UI
}

/** Commands the UI process may ask the core process to run. */
object CoreCommand {
    const val MASTER_ON = "MASTER_ON"
    const val MASTER_OFF = "MASTER_OFF"
    const val PREFS_CHANGED = "PREFS_CHANGED"
    const val PREVIEW = "PREVIEW"
    const val CAPSULE_PREVIEW = "CAPSULE_PREVIEW"
    const val CALIBRATION_CHANGED = "CALIBRATION_CHANGED"
    const val WIDGET_CHANGED = "WIDGET_CHANGED"
    const val HEADSUP_RECONCILE = "HEADSUP_RECONCILE"
    const val COMPANION_SET = "COMPANION_SET"
    const val SOURCES_REFRESH = "SOURCES_REFRESH"
    const val STATUS_REQUEST = "STATUS_REQUEST"

    val KNOWN: Set<String> = setOf(
        MASTER_ON, MASTER_OFF, PREFS_CHANGED, PREVIEW, CAPSULE_PREVIEW,
        CALIBRATION_CHANGED, WIDGET_CHANGED, HEADSUP_RECONCILE,
        COMPANION_SET, SOURCES_REFRESH, STATUS_REQUEST
    )

    fun isKnown(command: String?): Boolean = command in KNOWN

    const val EXTRA_COMMAND = "command"
    const val EXTRA_KEY = "key"
    const val EXTRA_EVENT = "event"
    const val EXTRA_BT_KIND = "btKind"
    const val EXTRA_REASON = "reason"
    const val EXTRA_ENABLED = "enabled"
    const val EXTRA_USER_INITIATED = "userInitiated"
    const val EXTRA_PREVIEW = "preview"

    /**
     * Send a command to core. From core itself this runs directly
     * (no broadcast round-trip); from UI/other it is an explicit
     * intent to the non-exported manifest receiver, which also
     * starts the core process if it is not running.
     */
    fun send(
        context: Context,
        command: String,
        key: String? = null,
        event: String? = null,
        btKind: String? = null,
        reason: String? = null,
        enabled: Boolean? = null,
        userInitiated: Boolean = false,
        preview: Boolean = false
    ) {
        if (!isKnown(command)) return
        val app = context.applicationContext
        if (ProcessGuard.isCoreProcess()) {
            CoreCommandHandler.handle(
                app, command, key, event, btKind, reason,
                enabled, userInitiated, preview
            )
            return
        }
        try {
            val intent = Intent().apply {
                // v4.2.16: wake core even if the package is in the
                // stopped state (force-stop / update), not only
                // when its process merely died.
                addFlags(Intent.FLAG_INCLUDE_STOPPED_PACKAGES)
                component = ComponentName(app, CoreCommandReceiver::class.java)
                putExtra(EXTRA_COMMAND, command)
                if (key != null) putExtra(EXTRA_KEY, key)
                if (event != null) putExtra(EXTRA_EVENT, event)
                if (btKind != null) putExtra(EXTRA_BT_KIND, btKind)
                if (reason != null) putExtra(EXTRA_REASON, reason)
                if (enabled != null) putExtra(EXTRA_ENABLED, enabled)
                putExtra(EXTRA_USER_INITIATED, userInitiated)
                putExtra(EXTRA_PREVIEW, preview)
            }
            app.sendBroadcast(intent)
        } catch (t: Throwable) {
            // Never let a sync failure crash the settings UI; the
            // FileObserver backstop + next resume still converge.
            // v4.2.16: record it in DiagLog (the :ui file when sent
            // from :ui) — Log.w alone was invisible to diagnostics.
            try {
                DiagLog.init(app)
                DiagLog.log(
                    DiagLog.STATE,
                    "core command send FAILED $command " +
                        t.javaClass.simpleName
                )
            } catch (ignored: Throwable) { /* never crash in armour */ }
        }
    }
}

/** Manifest receiver, exported=false, explicit intents only. */
class CoreCommandReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (!ProcessGuard.isCoreProcess()) return
        val command = intent?.getStringExtra(CoreCommand.EXTRA_COMMAND)
        if (!CoreCommand.isKnown(command)) return
        LaunchGuard.run("core-command-$command") {
            CoreCommandHandler.handle(
                context.applicationContext,
                command!!,
                key = intent.getStringExtra(CoreCommand.EXTRA_KEY),
                event = intent.getStringExtra(CoreCommand.EXTRA_EVENT),
                btKind = intent.getStringExtra(CoreCommand.EXTRA_BT_KIND),
                reason = intent.getStringExtra(CoreCommand.EXTRA_REASON),
                enabled = if (intent.hasExtra(CoreCommand.EXTRA_ENABLED)) {
                    intent.getBooleanExtra(CoreCommand.EXTRA_ENABLED, false)
                } else null,
                userInitiated = intent.getBooleanExtra(
                    CoreCommand.EXTRA_USER_INITIATED, false
                ),
                preview = intent.getBooleanExtra(
                    CoreCommand.EXTRA_PREVIEW, false
                )
            )
        }
    }
}

object CoreCommandHandler {
    private val handler = Handler(Looper.getMainLooper())
    @Volatile private var lastRebindRequestMs: Long = 0L

    /** Granted-but-unbound listener: ask Android to rebind it.
     *  Throttled; no-op when bound or not granted. */
    @Volatile private var lastPermDiagMs: Long = 0L

    /** Throttled granted/bound/core-alive line (v4.2.15). */
    fun logPermDiag(app: Context) {
        val now = System.currentTimeMillis()
        if (now - lastPermDiagMs < 30_000L) return
        lastPermDiagMs = now
        DiagLog.log(
            DiagLog.STATE,
            "permDiag listenerGranted=" +
                "${GravlNotificationListenerService.isEnabled(app)} " +
                "listenerBound=" +
                "${GravlNotificationListenerService.isBound()} " +
                "a11yGranted=" +
                "${ExpressiveIslandAccessibilityService.isEnabled(app)} " +
                "a11yBound=" +
                "${ExpressiveIslandAccessibilityService.isBound()} " +
                "corePid=${android.os.Process.myPid()} " +
                "windowAttached=${OverlayController.windowAttached()} " +
                "master=${Prefs.masterEnabled}"
        )
    }

    fun maybeRequestListenerRebind(app: Context) {
        try {
            if (GravlNotificationListenerService.isBound()) return
            if (!GravlNotificationListenerService.isEnabled(app)) return
            val now = System.currentTimeMillis()
            if (now - lastRebindRequestMs < 10_000L) return
            lastRebindRequestMs = now
            android.service.notification.NotificationListenerService
                .requestRebind(
                    ComponentName(
                        app, GravlNotificationListenerService::class.java
                    )
                )
            DiagLog.log(DiagLog.STATE, "listener rebind requested")
        } catch (t: Throwable) { /* honest Reconnect remains */ }
    }

    fun handle(
        context: Context,
        command: String,
        key: String? = null,
        event: String? = null,
        btKind: String? = null,
        reason: String? = null,
        enabled: Boolean? = null,
        userInitiated: Boolean = false,
        preview: Boolean = false
    ) {
        if (!ProcessGuard.isCoreProcess()) return
        val app = context.applicationContext
        Prefs.init(app)
        DiagLog.init(app)
        // Every command first converges core preferences with what
        // the UI process committed to disk.
        Prefs.reloadFromDisk()
        if (command == CoreCommand.STATUS_REQUEST) {
            // v4.2.14: UI polls this every ~2s while a settings
            // page is open — no diag-log spam. Heal first: if the
            // listener is granted but unbound (ColorOS after an
            // update), ask the system to rebind it (throttled);
            // make sure service+overlay poller run so the
            // snapshot keeps refreshing. Then write fresh status.
            // v4.2.15: snapshot FIRST and in finally — a heal throw
            // (attach) must never starve the write again.
            CoreStatus.write(app, force = true)
            try {
                if (Prefs.masterEnabled) {
                    LaunchGuard.run("status-heal-service") {
                        IslandService.start(app)
                    }
                    LaunchGuard.run("status-heal-overlay") {
                        OverlayController.attach(app)
                    }
                }
                maybeRequestListenerRebind(app)
                logPermDiag(app)
            } finally {
                CoreStatus.write(app, force = true)
            }
            return
        }
        DiagLog.log(DiagLog.STATE, "core command $command")
        when (command) {
            CoreCommand.MASTER_ON -> {
                // Re-verify after the disk reload above: a stale or
                // reordered MASTER_ON must never resurrect the
                // island after the owner turned master off.
                if (!Prefs.masterEnabled) {
                    DiagLog.log(
                        DiagLog.STATE,
                        "MASTER_ON ignored: master_enabled=false on disk"
                    )
                    CoreStatus.write(app, force = true)
                    return
                }
                IslandService.intentionalStop = false
                IslandState.refreshMaster()
                IslandService.armHeartbeat(app)
                IslandService.start(app)
                OverlayController.attach(app)
                OverlayController.refreshVisibility()
                startSources(app, "master-on")
                HeadsUpBlock.reconcile(app, "master-on") {
                    CoreStatus.write(app)
                }
            }
            CoreCommand.MASTER_OFF -> {
                // Restore phone banners first, then stop everything
                // (intentionalStop + cancel nets + detach in stop()).
                HeadsUpBlock.reconcile(app, "master-off") {
                    CoreStatus.write(app)
                }
                IslandService.stop(app)
            }
            CoreCommand.PREFS_CHANGED -> {
                IslandState.refreshMaster()
                // Never re-attach a window while master is off
                // (the debounced notify lands after MASTER_OFF).
                if (Prefs.masterEnabled) {
                    OverlayController.refreshVisibility()
                }
                // Banner desire may have flipped with the prefs
                // (notifications/block-banner toggles): reconcile
                // here too, not only on the explicit command.
                HeadsUpBlock.reconcile(app, "prefs-changed") {
                    CoreStatus.write(app)
                }
            }
            CoreCommand.PREVIEW -> {
                // Master off: no service start, no overlay attach,
                // no poller — previews never resurrect the island.
                if (key != null && Prefs.masterEnabled) {
                    IslandService.start(app)
                    OverlayController.attach(app)
                    Previews.show(app, key)
                }
            }
            CoreCommand.CAPSULE_PREVIEW -> {
                val capsuleEvent = CapsuleEvent.entries.firstOrNull {
                    it.name == event
                }
                if (capsuleEvent != null && Prefs.masterEnabled) {
                    IslandService.start(app)
                    OverlayController.attach(app)
                    CapsuleHub.fire(
                        capsuleEvent, capsuleEvent.label,
                        btKind = BtKind.entries.firstOrNull {
                            it.name == btKind
                        }
                    )
                }
            }
            CoreCommand.CALIBRATION_CHANGED -> {
                IslandState.bumpCalibration()
                if (preview && Prefs.masterEnabled) {
                    IslandService.start(app)
                    OverlayController.attach(app)
                    // Show a pill so calibration is visible live.
                    if (IslandState.state.value.cards.isEmpty()) {
                        Previews.show(app, "charging")
                        IslandState.setExpanded(false)
                    } else {
                        OverlayController.refreshVisibility()
                    }
                } else if (Prefs.masterEnabled) {
                    OverlayController.refreshVisibility()
                }
            }
            CoreCommand.WIDGET_CHANGED -> {
                // Tick forces the overlay to recompose and re-read
                // the selected widget id.
                IslandState.bumpCalibration()
                if (Prefs.masterEnabled) {
                    OverlayController.refreshVisibility()
                }
            }
            CoreCommand.HEADSUP_RECONCILE -> {
                HeadsUpBlock.reconcile(
                    app, reason ?: "ui", userInitiated = userInitiated
                ) { CoreStatus.write(app) }
            }
            CoreCommand.COMPANION_SET -> {
                if (enabled != null) {
                    CallControlHub.setCompanionEnabled(app, enabled)
                    // Setup verifies asynchronously; refresh the
                    // snapshot again once it has had time to land.
                    handler.postDelayed({ CoreStatus.write(app) }, 2_500)
                    handler.postDelayed({ CoreStatus.write(app) }, 7_000)
                }
            }
            CoreCommand.SOURCES_REFRESH -> {
                if (Prefs.masterEnabled) {
                    IslandService.intentionalStop = false
                    IslandService.start(app)
                    OverlayController.attach(app)
                    startSources(app, reason ?: "ui-refresh")
                    HeadsUpBlock.reapply(app, reason ?: "ui-refresh")
                }
            }
            else -> return
        }
        CoreStatus.write(app)
    }

    private fun startSources(app: Context, from: String) {
        LaunchGuard.run("core-sources-flashlight") {
            FlashlightSource.start(app, from = from)
        }
        LaunchGuard.run("core-sources-battery") { BatterySource.start(app) }
        LaunchGuard.run("core-sources-capsule") { CapsuleHub.start(app) }
        LaunchGuard.run("core-sources-media") { MediaSource.start(app) }
        LaunchGuard.run("core-sources-rescan") {
            GravlNotificationListenerService.instance?.rescanActive()
        }
    }
}

/**
 * Core status snapshot: the only core state the UI process reads.
 * Written by core on change and by the overlay poller; read by UI
 * with a freshness check so a dead core never looks "bound".
 * Contains no personal data: booleans, status strings, class names.
 */
data class CoreStatusSnapshot(
    val timestampMs: Long = 0L,
    val masterEnabled: Boolean = true,
    val accessibilityBound: Boolean = false,
    val listenerBound: Boolean = false,
    val grantedNotBound: Boolean = false,
    val overlayDiagnostic: String = "",
    val headsUpStatus: String = "",
    val headsUpMechanismAvailable: Boolean = false,
    val companionState: String = "",
    val companionEnabled: Boolean = true,
    val shizukuRunning: Boolean = false,
    val shizukuReady: Boolean = false,
    val lastForegroundError: String? = null,
    val exactAlarmAllowed: Boolean = false,
    val batteryExempt: Boolean = false,
    val capsuleShowing: Boolean = false,
    val hasCards: Boolean = false,
    // v4.2.15: distinguish granted / bound / core-alive in diag.
    val listenerGranted: Boolean = false,
    val accessibilityGranted: Boolean = false,
    val corePid: Int = 0,
    val windowAttached: Boolean = false
) {
    fun isFresh(nowMs: Long, maxAgeMs: Long = CoreStatus.FRESH_MS): Boolean =
        timestampMs > 0L && nowMs - timestampMs in 0..maxAgeMs

    fun encode(): String {
        fun enc(v: String) = URLEncoder.encode(v, "UTF-8")
        return listOf(
            "timestampMs=$timestampMs",
            "masterEnabled=$masterEnabled",
            "accessibilityBound=$accessibilityBound",
            "listenerBound=$listenerBound",
            "grantedNotBound=$grantedNotBound",
            "overlayDiagnostic=${enc(overlayDiagnostic)}",
            "headsUpStatus=${enc(headsUpStatus)}",
            "headsUpMechanismAvailable=$headsUpMechanismAvailable",
            "companionState=${enc(companionState)}",
            "companionEnabled=$companionEnabled",
            "shizukuRunning=$shizukuRunning",
            "shizukuReady=$shizukuReady",
            "lastForegroundError=${enc(lastForegroundError ?: "")}",
            "exactAlarmAllowed=$exactAlarmAllowed",
            "batteryExempt=$batteryExempt",
            "capsuleShowing=$capsuleShowing",
            "hasCards=$hasCards",
            "listenerGranted=$listenerGranted",
            "accessibilityGranted=$accessibilityGranted",
            "corePid=$corePid",
            "windowAttached=$windowAttached"
        ).joinToString("\n")
    }

    companion object {
        fun decode(text: String): CoreStatusSnapshot? {
            val map = mutableMapOf<String, String>()
            for (line in text.lineSequence()) {
                val eq = line.indexOf('=')
                if (eq <= 0) continue
                map[line.substring(0, eq)] = line.substring(eq + 1)
            }
            val ts = map["timestampMs"]?.toLongOrNull() ?: return null
            fun bool(k: String) = map[k] == "true"
            fun str(k: String) = try {
                URLDecoder.decode(map[k] ?: "", "UTF-8")
            } catch (e: Exception) { map[k] ?: "" }
            return CoreStatusSnapshot(
                timestampMs = ts,
                masterEnabled = map["masterEnabled"] != "false",
                accessibilityBound = bool("accessibilityBound"),
                listenerBound = bool("listenerBound"),
                grantedNotBound = bool("grantedNotBound"),
                overlayDiagnostic = str("overlayDiagnostic"),
                headsUpStatus = str("headsUpStatus"),
                headsUpMechanismAvailable = bool("headsUpMechanismAvailable"),
                companionState = str("companionState"),
                companionEnabled = map["companionEnabled"] != "false",
                shizukuRunning = bool("shizukuRunning"),
                shizukuReady = bool("shizukuReady"),
                lastForegroundError = str("lastForegroundError")
                    .takeIf { it.isNotBlank() },
                exactAlarmAllowed = bool("exactAlarmAllowed"),
                batteryExempt = bool("batteryExempt"),
                capsuleShowing = bool("capsuleShowing"),
                hasCards = bool("hasCards"),
                listenerGranted = bool("listenerGranted"),
                accessibilityGranted = bool("accessibilityGranted"),
                corePid = map["corePid"]?.toIntOrNull() ?: 0,
                windowAttached = bool("windowAttached")
            )
        }
    }
}

object CoreStatus {
    const val FRESH_MS = 25_000L
    private const val FILE_NAME = "core-status.txt"
    private val lock = Any()
    @Volatile private var lastWritten: CoreStatusSnapshot? = null
    @Volatile private var lastWriteMs: Long = 0L

    private fun file(context: Context): File =
        File(context.applicationContext.filesDir, FILE_NAME)

    /** Core only. Throttled: at most one write per second unless
     *  a field actually changed. */
    fun write(context: Context, force: Boolean = false) {
        if (!ProcessGuard.isCoreProcess()) return
        val app = context.applicationContext
        try {
            Prefs.init(app)
            // v4.2.15: never all-or-nothing. Bound/granted first;
            // every other getter isolated so one throw cannot starve
            // the snapshot (UI then fabricated Reconnect for bound
            // services). Failures go to DiagLog, not just Log.w.
            fun <T> safe(name: String, fallback: T, block: () -> T): T =
                try { block() } catch (t: Throwable) {
                    DiagLog.log(
                        DiagLog.STATE,
                        "core status field $name failed " +
                            t.javaClass.simpleName
                    )
                    fallback
                }
            val snapshot = CoreStatusSnapshot(
                timestampMs = System.currentTimeMillis(),
                masterEnabled = safe("master", true) {
                    Prefs.masterEnabled
                },
                accessibilityBound = safe("a11yBound", false) {
                    ExpressiveIslandAccessibilityService.isBound()
                },
                listenerBound = safe("listenerBound", false) {
                    GravlNotificationListenerService.isBound()
                },
                listenerGranted = safe("listenerGranted", false) {
                    GravlNotificationListenerService.isEnabled(app)
                },
                accessibilityGranted =
                    safe("accessibilityGranted", false) {
                        ExpressiveIslandAccessibilityService.isEnabled(app)
                    },
                corePid = android.os.Process.myPid(),
                windowAttached = safe("windowAttached", false) {
                    OverlayController.windowAttached()
                },
                grantedNotBound = safe("grantedNotBound", false) {
                    OverlayController.grantedNotBound(app)
                },
                overlayDiagnostic = safe("overlayDiagnostic", "") {
                    OverlayController.diagnostic(app)
                },
                headsUpStatus = safe("headsUpStatus", "") {
                    HeadsUpBlock.status(app)
                },
                headsUpMechanismAvailable =
                    safe("headsUpMechanism", false) {
                        HeadsUpBlock.mechanismAvailable(app)
                    },
                companionState = safe("companionState", "") {
                    CallControlHub.setupState(app)
                },
                companionEnabled = safe("companionEnabled", true) {
                    CallControlHub.companionEnabled(app)
                },
                shizukuRunning = safe("shizukuRunning", false) {
                    ShizukuHelper.isRunning()
                },
                shizukuReady = safe("shizukuReady", false) {
                    ShizukuHelper.isReady()
                },
                lastForegroundError = IslandService.lastForegroundError,
                exactAlarmAllowed = safe("exactAlarm", false) {
                    IslandService.exactAlarmsAllowed(app)
                },
                batteryExempt = safe("batteryExempt", false) {
                    app.getSystemService(PowerManager::class.java)
                        ?.isIgnoringBatteryOptimizations(
                            app.packageName
                        ) == true
                },
                capsuleShowing = safe("capsuleShowing", false) {
                    IslandState.state.value.capsule != null
                },
                hasCards = safe("hasCards", false) {
                    IslandState.state.value.cards.isNotEmpty()
                }
            )
            synchronized(lock) {
                val prev = lastWritten
                val changed = prev == null ||
                    prev.copy(timestampMs = snapshot.timestampMs) != snapshot
                if (!shouldWrite(
                        changed, force,
                        snapshot.timestampMs - lastWriteMs
                    )
                ) return
                val target = file(app)
                val tmp = File(target.parentFile, "$FILE_NAME.tmp")
                tmp.writeText(snapshot.encode())
                if (!tmp.renameTo(target)) {
                    target.writeText(snapshot.encode())
                    tmp.delete()
                }
                lastWritten = snapshot
                lastWriteMs = snapshot.timestampMs
            }
        } catch (t: Throwable) {
            DiagLog.log(
                DiagLog.STATE,
                "core status write FAILED ${t.javaClass.simpleName}"
            )
        }
    }

    /** Pure write decision, unit-tested (v4.2.14): a changed
     *  snapshot always writes at once (bind/unbind); an unchanged
     *  one writes at most once a second even when forced, so the
     *  UI's 2s status poll keeps the file fresh without churn. */
    fun shouldWrite(changed: Boolean, force: Boolean, ageMs: Long): Boolean =
        changed || ageMs >= if (force) 1_000L else 5_000L

    /** Any process may read. Null when core never wrote one. */
    fun read(context: Context): CoreStatusSnapshot? = try {
        val f = file(context)
        if (!f.exists()) null else CoreStatusSnapshot.decode(f.readText())
    } catch (t: Throwable) {
        null
    }

    fun readFresh(
        context: Context,
        maxAgeMs: Long = FRESH_MS
    ): CoreStatusSnapshot? =
        read(context)?.takeIf {
            it.isFresh(System.currentTimeMillis(), maxAgeMs)
        }
}

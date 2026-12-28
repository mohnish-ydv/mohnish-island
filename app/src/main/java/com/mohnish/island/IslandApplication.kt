package com.mohnish.island

import android.app.Application
import android.os.Build
import android.os.Handler
import android.os.Looper

class IslandApplication : Application() {
    companion object {
        /** Freshness process watermark (FIX426-A §5.4): set once at
         *  first main-process start, never persisted, never reset
         *  on listener rebind. */
        @Volatile var processWatermarkMs: Long = 0L
    }

    override fun onCreate() {
        super.onCreate()
        // Main process only: Shizuku user-service / bound-service processes
        // must not spawn spurious FGS starts and restart alarms.
        if (Build.VERSION.SDK_INT >= 28 && getProcessName() != packageName) return
        installCrashLoopGuard()
        if (processWatermarkMs == 0L) {
            processWatermarkMs = System.currentTimeMillis()
        }
        // v4.2.7 launch guard: every startup anchor is isolated.
        // A Throwable in any one is logged and that anchor is
        // skipped (safe mode); Application.onCreate always
        // completes so the app opens instead of crash-looping.
        LaunchGuard.run("app-prefs") { Prefs.init(this) }
        // v446 launch-marker loop breaker: commit this launch
        // BEFORE any heavy anchor. A 2nd launch within 60s of
        // the previous marker means the last process died
        // young — enter safe mode even if the crash handler
        // never ran (native crash, ANR kill, pre-handler).
        LaunchGuard.run("app-launchMarker") {
            Prefs.recordLaunchAttempt(System.currentTimeMillis())
        }
        // Safe read fails closed: unreadable prefs = safe.
        val safe = try { Prefs.safeMode } catch (t: Throwable) { true }
        LaunchGuard.run("app-seenStore") { SeenStore.init(this) }
        LaunchGuard.run("app-diagLog") { DiagLog.init(this) }
        LaunchGuard.run("app-suppressionStore") {
            SuppressionStore.init(this)
        }
        LaunchGuard.run("app-processStartLog") {
            DiagLog.log(
                DiagLog.WINDOW,
                "process start safe=$safe"
            )
        }
        LaunchGuard.run("app-refreshMaster") {
            IslandState.refreshMaster()
        }
        if (!safe) {
            // v446: heavy anchors used to run unconditionally,
            // so safe mode still rewrote heads-up, ticked the
            // live mirror and hooked Shizuku. In safe mode the
            // island is paused — only the minimal stores and
            // diag above run, whatever door opened the process.
            LaunchGuard.run("app-headsup") {
                HeadsUpBlock.onAppStart(this)
            }
            // Four-finger hold removed in v4.2.43: it needed
            // Shizuku running always, breaking the one-time
            // rule. Summon routes are now long-press notch,
            // Hold Power button (assistant role) and the QS
            // tile. FourFingerHub stays dormant, never started.
            LaunchGuard.run("app-liveMirror") {
                LiveMirror.start(this)
            }
            LaunchGuard.run("app-callControl") {
                CallControlHub.onAppStart(this)
            }
            // Shizuku protection persists: re-apply on every binder
            // (re)bind if it was verified before (v4.2.19).
            LaunchGuard.run("app-shizukuProtect") {
                ShizukuHelper.addBinderReceivedHook(this, "protect") {
                    ShizukuProtect.autoReapplyIfProtected(this)
                }
            }
        }
        val master = try {
            Prefs.masterEnabled && !Prefs.safeMode
        } catch (t: Throwable) {
            LaunchGuard.run("app-masterRead") { throw t }
            false
        }
        if (master) {
            // Register sources early so a plug-in is never missed while
            // the service is still starting (charging-late audit).
            LaunchGuard.run("app-flashlight") {
                FlashlightSource.start(this, from = "application")
            }
            LaunchGuard.run("app-battery") { BatterySource.start(this) }
            LaunchGuard.run("app-capsule") { CapsuleHub.start(this) }
            LaunchGuard.run("app-media") { MediaSource.start(this) }
            LaunchGuard.run("app-uninstall") {
                UninstallSource.start(this)
            }
            LaunchGuard.run("app-heartbeat") {
                IslandService.armHeartbeat(this)
            }
            LaunchGuard.run("app-serviceStart") {
                IslandService.start(this)
            }
        }
        if (!safe) {
            // Healthy for 10s: forget the launch marker so an
            // ordinary later restart is never counted as a
            // rapid relaunch. If safe mode was entered in the
            // meantime, keep the marker (Try again clears it).
            try {
                Handler(Looper.getMainLooper()).postDelayed({
                    try {
                        if (!Prefs.safeMode) Prefs.clearLaunchMarker()
                    } catch (t: Throwable) { }
                }, LaunchLoopLogic.HEALTHY_CLEAR_MS)
            } catch (t: Throwable) { }
        }
    }

    /**
     * Crash-loop guard (v4.2.45, hardened v446). Order is
     * the fix: (1) commit the safe flag + launch marker
     * synchronously FIRST — v445 used apply() then killed
     * the process, so the flag could be lost and the
     * relaunched process crash-looped; (2) cancel the
     * revival nets (heartbeat/crash-net/watchdog alarms and
     * jobs, overlay detach, service stop via the existing
     * IslandService.stop) so nothing resurrects the crashing
     * surface behind the safe screen; (3) only a first
     * MAIN-thread crash relaunches MainActivity once into
     * the minimal safe screen, then kills this process. A
     * background-thread crash, or any crash while already
     * safe, just sets safe and delegates to the system
     * handler — no surprise activity over the user's app,
     * and never a relaunch+kill loop.
     */
    private fun installCrashLoopGuard() {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            val wasSafe = try {
                Prefs.init(this); Prefs.safeMode
            } catch (t: Throwable) { true }
            // (1) Flag first, synchronous, before anything
            // that can throw or race process death.
            try {
                Prefs.init(this)
                Prefs.commitSafeModeFromCrash(
                    System.currentTimeMillis(),
                    error, thread.name
                )
            } catch (t: Throwable) { }
            // (2) Cancel revival nets / detach / stop service.
            // stop() touches no prefs: safe flag and every
            // user setting stay exactly as they were.
            try { IslandService.stop(this) } catch (t: Throwable) { }
            try {
                // "FAILED" makes DiagLog flush urgently instead
                // of buffering the evidence into the kill.
                DiagLog.log(
                    DiagLog.WINDOW,
                    "crashGuard FAILED " +
                        "${error.javaClass.simpleName} " +
                        "thread=${thread.name} wasSafe=$wasSafe " +
                        "-> safe mode"
                )
            } catch (t: Throwable) { }
            val isMain = try {
                thread === Looper.getMainLooper().thread
            } catch (t: Throwable) { false }
            when (CrashGuardLogic.decide(wasSafe, isMain)) {
                CrashGuardLogic.Action.DELEGATE -> {
                    previous?.uncaughtException(thread, error)
                }
                CrashGuardLogic.Action.RELAUNCH_SAFE_SCREEN -> {
                    try {
                        val intent = android.content.Intent(
                            this, MainActivity::class.java
                        ).addFlags(
                            android.content.Intent.FLAG_ACTIVITY_NEW_TASK or
                                android.content.Intent.FLAG_ACTIVITY_CLEAR_TASK
                        )
                        startActivity(intent)
                    } catch (t: Throwable) {
                        previous?.uncaughtException(thread, error)
                        return@setDefaultUncaughtExceptionHandler
                    }
                    android.os.Process.killProcess(
                        android.os.Process.myPid()
                    )
                }
            }
        }
    }
}

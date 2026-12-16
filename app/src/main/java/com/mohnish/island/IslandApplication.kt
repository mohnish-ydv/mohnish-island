package com.mohnish.island

import android.app.Application

class IslandApplication : Application() {
    companion object {
        /** Freshness process watermark (FIX426-A §5.4): set once at
         *  first core-process start, never persisted, never reset
         *  on listener rebind. */
        @Volatile var processWatermarkMs: Long = 0L
    }

    override fun onCreate() {
        super.onCreate()
        ProcessGuard.init(this)
        // v4.2.16: DiagLog.init is the FIRST anchor in every
        // process, and the process identity is logged at once —
        // a core that never starts must still leave evidence in
        // the :ui log of what :ui saw and attempted.
        LaunchGuard.run("app-diagLog-first") { DiagLog.init(this) }
        LaunchGuard.run("app-processLog") {
            DiagLog.log(
                DiagLog.WINDOW,
                "process start name=${ProcessGuard.currentProcessName()} " +
                    "kind=${ProcessGuard.kind()} " +
                    "pid=${android.os.Process.myPid()}"
            )
        }
        when (ProcessGuard.kind()) {
            ProcessGuard.Kind.UI -> {
                // Settings process (:ui, v4.2.13): preferences and
                // diagnostics only here; MainActivity revives core
                // directly via CoreStarter (v4.2.16). Swiping this
                // process out of Recents must not touch the island.
                LaunchGuard.run("ui-prefs") { Prefs.init(this) }
                return
            }
            ProcessGuard.Kind.OTHER -> {
                // Shizuku user-service processes (:shell/:torch) and
                // any other bound-service process: nothing to start.
                return
            }
            ProcessGuard.Kind.CORE -> Unit
        }
        if (processWatermarkMs == 0L) {
            processWatermarkMs = System.currentTimeMillis()
        }
        // v4.2.7 launch guard: every startup anchor is isolated.
        // A Throwable in any one is logged and that anchor is
        // skipped (safe mode); Application.onCreate always
        // completes so the app opens instead of crash-looping.
        LaunchGuard.run("app-prefs") { Prefs.init(this) }
        LaunchGuard.run("app-prefsReload") { Prefs.reloadFromDisk() }
        LaunchGuard.run("app-prefsObserver") {
            Prefs.onReloaded = {
                IslandState.refreshMaster()
                if (Prefs.masterEnabled) {
                    OverlayController.refreshVisibility()
                }
                // FileObserver path (missed command): banner
                // desire may have flipped — reconcile like
                // PREFS_CHANGED does. Own writes never reach here
                // (overrides already equal disk, reload = no-op).
                HeadsUpBlock.reconcile(this, "prefs-reloaded") {
                    CoreStatus.write(this)
                }
                CoreStatus.write(this)
            }
            Prefs.startFileObserver()
        }
        LaunchGuard.run("app-seenStore") { SeenStore.init(this) }
        LaunchGuard.run("app-suppressionStore") {
            SuppressionStore.init(this)
        }
        LaunchGuard.run("app-refreshMaster") {
            IslandState.refreshMaster()
        }
        LaunchGuard.run("app-headsup") { HeadsUpBlock.onAppStart(this) }
        LaunchGuard.run("app-callControl") {
            CallControlHub.onAppStart(this)
        }
        val master = try {
            Prefs.masterEnabled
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
            LaunchGuard.run("app-heartbeat") {
                IslandService.armHeartbeat(this)
            }
            LaunchGuard.run("app-serviceStart") {
                IslandService.start(this)
            }
        }
        LaunchGuard.run("app-coreStatus") { CoreStatus.write(this) }
    }
}

package com.mohnish.island

import android.app.Application
import android.os.Build

class IslandApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        // Main process only: Shizuku user-service / bound-service processes
        // must not spawn spurious FGS starts and restart alarms.
        if (Build.VERSION.SDK_INT >= 28 && getProcessName() != packageName) return
        Prefs.init(this)
        DiagLog.init(this)
        DiagLog.log(DiagLog.WINDOW, "process start")
        IslandState.refreshMaster()
        HeadsUpBlock.onAppStart(this)
        if (Prefs.masterEnabled) {
            // Register sources early so a plug-in is never missed while
            // the service is still starting (charging-late audit).
            FlashlightSource.start(this, from = "application")
            BatterySource.start(this)
            CapsuleHub.start(this)
            MediaSource.start(this)
            IslandService.armHeartbeat(this)
            IslandService.start(this)
        }
    }
}

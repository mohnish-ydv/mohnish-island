package com.mohnish.island

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.Handler
import android.os.Looper

/**
 * App-uninstall live alert (v4.2.19). PACKAGE_REMOVED also fires
 * during updates (EXTRA_REPLACING) — those never alert; the
 * app-update celebration remains the update signal. A genuine
 * uninstall publishes a live card (newest-live pill priority,
 * two-step Dismiss when expanded), plays the trash animation,
 * then auto-removes. It never lingers.
 */
object UninstallSource {
    private var registered = false
    private val handler = Handler(Looper.getMainLooper())
    // Labels cached while apps exist; after removal the package
    // manager can no longer name them. Names only, never logged.
    private val labelCache = mutableMapOf<String, String>()

    fun start(context: Context) {
        if (registered) return
        val app = context.applicationContext
        Thread {
            try {
                val pm = app.packageManager
                pm.getInstalledApplications(0).forEach { info ->
                    labelCache[info.packageName] =
                        pm.getApplicationLabel(info).toString()
                }
            } catch (e: Exception) { /* generic title fallback */ }
        }.start()
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context, intent: Intent) =
                LaunchGuard.run("uninstallReceiver") {
                    onPackageEvent(app, intent)
                }
        }
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_PACKAGE_REMOVED)
            addAction(Intent.ACTION_PACKAGE_FULLY_REMOVED)
            addDataScheme("package")
        }
        try {
            if (Build.VERSION.SDK_INT >= 33) {
                app.registerReceiver(
                    receiver, filter, Context.RECEIVER_EXPORTED
                )
            } else {
                app.registerReceiver(receiver, filter)
            }
            registered = true
            DiagLog.log(DiagLog.SOURCE, "uninstall receiver registered")
        } catch (e: Exception) {
            DiagLog.log(
                DiagLog.SOURCE,
                "uninstall receiver FAILED ${e.javaClass.simpleName}"
            )
        }
    }

    private fun onPackageEvent(context: Context, intent: Intent) {
        val pkg = intent.data?.schemeSpecificPart ?: return
        val replacing = intent.getBooleanExtra(
            Intent.EXTRA_REPLACING, false
        )
        val dataRemoved = intent.getBooleanExtra(
            Intent.EXTRA_DATA_REMOVED, false
        )
        val genuine = UninstallLogic.isGenuineUninstall(
            action = intent.action,
            replacing = replacing,
            dataRemoved = dataRemoved,
            ownPackage = pkg == context.packageName
        )
        DiagLog.log(
            DiagLog.SOURCE,
            "packageRemoved genuine=$genuine replacing=$replacing " +
                "dataRemoved=$dataRemoved"
        )
        if (!genuine) return
        Prefs.init(context)
        if (!Prefs.masterEnabled ||
            !Prefs.integrationEnabled("app_uninstalled")
        ) return
        val label = labelCache.remove(pkg) ?: "App"
        val cardId = "uninstall_" + DiagLog.idHash(pkg)
        IslandState.upsertCard(
            CardData(
                type = CardType.UNINSTALL,
                id = cardId,
                title = label,
                subtitle = "Uninstalled",
                appName = label,
                packageName = pkg,
                isOngoing = true,
                extra = mapOf(
                    "liveSession" to LiveHideLogic.sessionHash(
                        "uninstall:$pkg:" +
                            System.currentTimeMillis()
                    ),
                    "liveState" to "uninstalled"
                )
            )
        )
        // Auto-remove once the animation completes: never linger,
        // even if expanded (removeCard collapses first).
        handler.postDelayed({
            IslandState.removeCard(cardId)
            DiagLog.log(
                DiagLog.SOURCE,
                "uninstall alert auto-removed ${DiagLog.idField(cardId)}"
            )
        }, UninstallLogic.TOTAL_HOLD_MS)
    }
}

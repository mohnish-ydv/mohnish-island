package com.mohnish.island

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.net.Uri
import android.os.SystemClock
import android.util.Log
import androidx.core.app.NotificationCompat

/**
 * Persistence anchor. v4.1 nets (PERSISTENCE-AUDIT §2.2), all armed while
 * healthy so a ColorOS SIGKILL (no callbacks) still leaves a resurrection
 * path:
 *  - heartbeat exact alarm (+5min, own PendingIntent) re-armed on every
 *    start and by the receiver before it restarts the service;
 *  - immediate net (+400ms, distinct PendingIntent) from onTaskRemoved /
 *    onDestroy, plus a direct FGS restart attempt in onTaskRemoved;
 *  - persisted periodic JobScheduler job as a third net;
 *  - accessibility + notification-listener anchors re-attach directly.
 * Honest limit: without the ColorOS whitelist (auto-launch, background
 * activity, battery unrestricted, Recents lock) no non-root trick
 * guarantees survival — see Setup checklist.
 */
class IslandService : Service() {
    private val verifyHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private val bannerVerify = object : Runnable {
        override fun run() {
            // Cheap periodic verify while service alive (banner
            // persistence v4.2.2): read + rewrite only if reset.
            HeadsUpBlock.reapply(this@IslandService, "service-verify")
            verifyHandler.postDelayed(this, 60_000L)
        }
    }

    override fun onCreate() {
        super.onCreate()
        // QA v4.2.7: anchors isolated (Throwable -> skip + log).
        // startForeground stays unguarded: swallowing its failure
        // would only trade it for an FGS-start-timeout crash.
        LaunchGuard.run("service-create-prefs") { Prefs.init(this) }
        // Master guard BEFORE arming any net/source/overlay: a
        // stale start after master-off must not resurrect nets.
        // Fresh disk read (UI process may have toggled it).
        // startForeground still runs first-class: an FGS start
        // that never goes foreground crashes the app.
        LaunchGuard.run("service-create-prefsReload") {
            Prefs.reloadFromDisk()
        }
        if (!Prefs.masterEnabled) {
            intentionalStop = true
            startForegroundWithNotification()
            // v4.2.16: snapshot even when self-stopping, so :ui
            // sees a fresh core answer instead of stale/missing.
            LaunchGuard.run("service-create-statusOff") {
                CoreStatus.write(this, force = true)
            }
            stopSelf()
            return
        }
        intentionalStop = false
        startForegroundWithNotification()
        // v4.2.16: snapshot right after going foreground — the
        // service itself never wrote one, so a core revived only
        // via FGS start could stay invisible to :ui.
        LaunchGuard.run("service-create-status") {
            CoreStatus.write(this, force = true)
        }
        LaunchGuard.run("service-create-heartbeat") { armHeartbeat(this) }
        LaunchGuard.run("service-create-crashNet") { armCrashNet(this) }
        LaunchGuard.run("service-create-watchdog") {
            scheduleWatchdogJob(this)
        }
        LaunchGuard.run("service-create-overlay") {
            OverlayController.attach(this)
        }
        LaunchGuard.run("service-create-flashlight") {
            FlashlightSource.start(this, from = "service-create")
        }
        LaunchGuard.run("service-create-battery") { BatterySource.start(this) }
        LaunchGuard.run("service-create-capsule") { CapsuleHub.start(this) }
        LaunchGuard.run("service-create-media") { MediaSource.start(this) }
        LaunchGuard.run("service-create-refreshMaster") {
            IslandState.refreshMaster()
        }
        LaunchGuard.run("service-create-headsup") {
            HeadsUpBlock.reapply(this, "service-create", force = true)
        }
        LaunchGuard.run("service-create-verify") {
            verifyHandler.removeCallbacks(bannerVerify)
            verifyHandler.postDelayed(bannerVerify, 60_000L)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        LaunchGuard.run("service-start-prefs") { Prefs.init(this) }
        LaunchGuard.run("service-start-prefsReload") {
            Prefs.reloadFromDisk()
        }
        val master = try {
            Prefs.masterEnabled
        } catch (t: Throwable) {
            LaunchGuard.run("service-start-masterRead") { throw t }
            false
        }
        if (!master) {
            // This start may be an FGS start (CoreStarter is
            // unconditional): go foreground before stopping, and
            // leave a fresh snapshot either way (v4.2.16).
            intentionalStop = true
            startForegroundWithNotification()
            LaunchGuard.run("service-start-statusOff") {
                CoreStatus.write(this, force = true)
            }
            stopSelf()
            return START_NOT_STICKY
        }
        intentionalStop = false
        startForegroundWithNotification()
        LaunchGuard.run("service-start-status") {
            CoreStatus.write(this, force = true)
        }
        LaunchGuard.run("service-start-heartbeat") { armHeartbeat(this) }
        LaunchGuard.run("service-start-crashNet") { armCrashNet(this) }
        LaunchGuard.run("service-start-watchdog") {
            scheduleWatchdogJob(this)
        }
        LaunchGuard.run("service-start-overlay") {
            OverlayController.attach(this)
        }
        LaunchGuard.run("service-start-flashlight") {
            FlashlightSource.start(this, from = "service-start")
        }
        LaunchGuard.run("service-start-battery") { BatterySource.start(this) }
        LaunchGuard.run("service-start-capsule") { CapsuleHub.start(this) }
        LaunchGuard.run("service-start-media") { MediaSource.start(this) }
        LaunchGuard.run("service-start-refreshMaster") {
            IslandState.refreshMaster()
        }
        LaunchGuard.run("service-start-headsup") {
            HeadsUpBlock.reapply(this, "service-start")
        }
        return START_STICKY
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        // Recents swipe: with the :ui split this should now only
        // fire for the core task itself, but keep every net armed:
        // direct restart while still foreground (legal), immediate
        // exact-alarm net as backup. Distinct PI from heartbeat.
        // Fresh master read: the UI process may have toggled it.
        LaunchGuard.run("taskRemoved-prefsReload") {
            Prefs.reloadFromDisk()
        }
        if (Prefs.masterEnabled && !intentionalStop) {
            try {
                startForegroundService(Intent(this, IslandService::class.java))
            } catch (e: Exception) {
                Log.w(TAG, "onTaskRemoved direct restart blocked", e)
            }
            scheduleRestart(this, 400)
        }
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        verifyHandler.removeCallbacks(bannerVerify)
        // Fresh master read (v4.2.13): never resurrect after the
        // owner turned the island off from the UI process, and
        // never skip a restart because core prefs were stale.
        LaunchGuard.run("destroy-prefsReload") { Prefs.reloadFromDisk() }
        if (Prefs.masterEnabled && !intentionalStop) {
            scheduleRestart(this, 400)
        }
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun startForegroundWithNotification() {
        val nm = getSystemService(NotificationManager::class.java)
        val channel = NotificationChannel(
            CHANNEL_ID, "Mohnish Island", NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "Keeps the island alive"
            setShowBadge(false)
        }
        nm?.createNotificationChannel(channel)
        val openIntent = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java).addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP
            ),
            PendingIntent.FLAG_UPDATE_CURRENT or
                PendingIntent.FLAG_IMMUTABLE
        )
        val notification: Notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("Mohnish Island")
            .setContentText("Island is running")
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentIntent(openIntent)
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .build()
        try {
            if (Build.VERSION.SDK_INT >= 34) {
                startForeground(
                    NOTIFICATION_ID, notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
                )
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
            lastForegroundError = null
        } catch (e: Exception) {
            // Never fail silently: a non-foreground service is killed in
            // seconds and looks exactly like a ColorOS kill on-phone.
            lastForegroundError = e.javaClass.simpleName
            Log.e(TAG, "startForeground failed", e)
            try {
                startForeground(NOTIFICATION_ID, notification)
                lastForegroundError = null
            } catch (e2: Exception) {
                Log.e(TAG, "startForeground retry failed", e2)
                if (Prefs.masterEnabled) scheduleRestart(this, 400)
            }
        }
    }

    companion object {
        private const val TAG = "MohnishIsland"
        private const val CHANNEL_ID = "mohnish_island"
        private const val NOTIFICATION_ID = 4001
        private const val PI_IMMEDIATE = 4002
        private const val PI_HEARTBEAT = 4003
        private const val PI_CRASH = 4005
        private const val JOB_WATCHDOG = 4004
        const val HEARTBEAT_MS = 5 * 60_000L

        @Volatile var intentionalStop = false
        @Volatile var lastForegroundError: String? = null
            private set

        fun start(context: Context) {
            Prefs.init(context)
            try { DiagLog.init(context) } catch (t: Throwable) { }
            // v4.2.16: reload from disk BEFORE the master check —
            // a stale override snapshot could latch master=false
            // in core and silently skip every revival attempt.
            LaunchGuard.run("service-start-prefsReload") {
                Prefs.reloadFromDisk()
            }
            if (!Prefs.masterEnabled) {
                DiagLog.log(
                    DiagLog.STATE,
                    "IslandService.start skipped master=false"
                )
                return
            }
            try {
                val intent = Intent(context, IslandService::class.java)
                if (Build.VERSION.SDK_INT >= 26) context.startForegroundService(intent)
                else context.startService(intent)
            } catch (e: Exception) {
                // Background FGS start blocked: heartbeat net (never the
                // immediate PI, which must stay free for swipe restarts).
                Log.w(TAG, "FGS start blocked, heartbeat will retry", e)
                DiagLog.log(
                    DiagLog.STATE,
                    "IslandService.start FGS blocked " +
                        "${e.javaClass.simpleName}, heartbeat will retry"
                )
                // Never push an existing sooner heartbeat later:
                // that would delay the very retry we depend on.
                armHeartbeat(context, onlyIfSooner = true)
            }
        }

        /** Real master-off: stop service, cancel nets, detach overlay. */
        fun stop(context: Context) {
            intentionalStop = true
            cancelAlarm(context, PI_IMMEDIATE)
            cancelAlarm(context, PI_HEARTBEAT)
            cancelAlarm(context, PI_CRASH)
            try {
                context.getSystemService(JobScheduler::class.java)?.cancel(JOB_WATCHDOG)
            } catch (e: Exception) { /* ignore */ }
            OverlayController.detach()
            IslandState.removePreviewCards()
            IslandState.dismissCapsule()
            IslandState.refreshMaster()
            try {
                context.stopService(Intent(context, IslandService::class.java))
            } catch (e: Exception) { /* ignore */ }
            CoreStatus.write(context, force = true)
        }

        fun scheduleRestart(context: Context, delayMs: Long) =
            scheduleAlarm(context, delayMs, PI_IMMEDIATE)

        /**
         * Crash net (root cause 3): armed while healthy and refreshed by
         * the overlay watchdog every minute, so it only fires if the
         * process actually dies (crash bypasses onTaskRemoved/onDestroy).
         * Restart within ~90s of a crash where ColorOS allows.
         */
        fun armCrashNet(context: Context) {
            Prefs.init(context)
            if (Prefs.masterEnabled && !intentionalStop) {
                scheduleAlarm(context, 90_000L, PI_CRASH)
            }
        }

        /** Elapsed-realtime trigger of the pending heartbeat, 0 = none. */
        @Volatile var nextHeartbeatTriggerMs: Long = 0L
            private set

        /**
         * Pure heartbeat decision (unit-tested): a blocked-start
         * retry must never move an existing sooner alarm later.
         */
        fun heartbeatShouldArm(
            nowElapsedMs: Long,
            existingTriggerMs: Long,
            delayMs: Long,
            onlyIfSooner: Boolean
        ): Boolean {
            if (!onlyIfSooner) return true
            if (existingTriggerMs <= nowElapsedMs) return true
            return nowElapsedMs + delayMs < existingTriggerMs
        }

        fun armHeartbeat(context: Context, onlyIfSooner: Boolean = false) {
            Prefs.init(context)
            // v4.2.16: fresh disk read before the master gate
            // (same latched-false failure as IslandService.start).
            LaunchGuard.run("heartbeat-prefsReload") {
                Prefs.reloadFromDisk()
            }
            if (Prefs.masterEnabled && !intentionalStop) {
                val now = SystemClock.elapsedRealtime()
                if (heartbeatShouldArm(
                        now, nextHeartbeatTriggerMs,
                        HEARTBEAT_MS, onlyIfSooner
                    )
                ) {
                    scheduleAlarm(context, HEARTBEAT_MS, PI_HEARTBEAT)
                } else {
                    DiagLog.log(
                        DiagLog.STATE,
                        "heartbeat kept sooner existing alarm"
                    )
                }
            }
        }

        /** Alarm kind per PendingIntent request code (pure). */
        fun alarmKind(requestCode: Int): String = when (requestCode) {
            PI_IMMEDIATE -> "immediate"
            PI_HEARTBEAT -> "heartbeat"
            PI_CRASH -> "crash"
            else -> "unknown"
        }

        fun alarmAction(kind: String): String =
            "com.mohnish.island.action.RESTART.$kind"

        fun kindFromAction(action: String?): String {
            val prefix = "com.mohnish.island.action.RESTART."
            return if (action != null && action.startsWith(prefix)) {
                action.removePrefix(prefix).ifBlank { "unknown" }
            } else "unknown"
        }

        /**
         * Restart intent distinguished by action + data per alarm
         * kind, so PendingIntent identity can never merge the
         * immediate / heartbeat / crash nets into one.
         */
        private fun restartIntent(context: Context, requestCode: Int): Intent {
            val kind = alarmKind(requestCode)
            return Intent(context, RestartReceiver::class.java).apply {
                action = alarmAction(kind)
                data = Uri.parse("island://restart/$kind")
            }
        }

        private fun scheduleAlarm(context: Context, delayMs: Long, requestCode: Int) {
            try {
                val am = context.getSystemService(AlarmManager::class.java) ?: return
                val pending = PendingIntent.getBroadcast(
                    context, requestCode, restartIntent(context, requestCode),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                val trigger = SystemClock.elapsedRealtime() + delayMs
                if (requestCode == PI_HEARTBEAT) {
                    nextHeartbeatTriggerMs = trigger
                }
                if (Build.VERSION.SDK_INT >= 31 && am.canScheduleExactAlarms()) {
                    am.setExactAndAllowWhileIdle(
                        AlarmManager.ELAPSED_REALTIME_WAKEUP, trigger, pending
                    )
                } else {
                    am.setAndAllowWhileIdle(
                        AlarmManager.ELAPSED_REALTIME_WAKEUP, trigger, pending
                    )
                }
            } catch (e: Exception) {
                Log.e(TAG, "scheduleAlarm failed", e)
            }
        }

        private fun cancelAlarm(context: Context, requestCode: Int) {
            try {
                val am = context.getSystemService(AlarmManager::class.java) ?: return
                val pending = PendingIntent.getBroadcast(
                    context, requestCode, restartIntent(context, requestCode),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                am.cancel(pending)
                if (requestCode == PI_HEARTBEAT) {
                    nextHeartbeatTriggerMs = 0L
                }
            } catch (e: Exception) { /* ignore */ }
        }

        fun exactAlarmsAllowed(context: Context): Boolean {
            if (Build.VERSION.SDK_INT < 31) return true
            return try {
                context.getSystemService(AlarmManager::class.java)
                    ?.canScheduleExactAlarms() == true
            } catch (e: Exception) { false }
        }

        /** Third net: persisted periodic job (15min platform minimum). */
        fun scheduleWatchdogJob(context: Context) {
            // v4.2.16: gate on a fresh master read so unconditional
            // revival attempts (package-replaced) never arm the
            // job while master is really off.
            try {
                Prefs.init(context)
                Prefs.reloadFromDisk()
                if (!Prefs.masterEnabled) {
                    DiagLog.log(
                        DiagLog.STATE,
                        "watchdog job skipped master=false"
                    )
                    return
                }
            } catch (t: Throwable) { /* schedule attempt below */ }
            try {
                val scheduler = context.getSystemService(JobScheduler::class.java) ?: return
                val job = JobInfo.Builder(
                    JOB_WATCHDOG,
                    ComponentName(context, IslandWatchdogJobService::class.java)
                )
                    .setPeriodic(15 * 60_000L)
                    .setPersisted(true)
                    .build()
                val result = scheduler.schedule(job)
                DiagLog.log(
                    DiagLog.STATE,
                    "watchdog job schedule result=$result"
                )
            } catch (e: Exception) {
                Log.w(TAG, "watchdog job schedule failed", e)
                DiagLog.log(
                    DiagLog.STATE,
                    "watchdog job schedule FAILED ${e.javaClass.simpleName}"
                )
            }
        }
    }
}

class IslandWatchdogJobService : JobService() {
    override fun onStartJob(params: JobParameters?): Boolean {
        LaunchGuard.run("watchdog-prefs") { Prefs.init(this) }
        val master = try { Prefs.masterEnabled } catch (t: Throwable) {
            LaunchGuard.run("watchdog-masterRead") { throw t }; false
        }
        if (master && !IslandService.intentionalStop) {
            LaunchGuard.run("watchdog-heartbeat") {
                IslandService.armHeartbeat(this)
            }
            LaunchGuard.run("watchdog-service") { IslandService.start(this) }
            LaunchGuard.run("watchdog-overlay") {
                OverlayController.attach(this)
            }
            LaunchGuard.run("watchdog-flashlight") {
                FlashlightSource.start(this, from = "watchdog")
            }
            LaunchGuard.run("watchdog-headsup") {
                HeadsUpBlock.reapply(this, "watchdog", force = true)
            }
        }
        return false
    }

    override fun onStopJob(params: JobParameters?): Boolean = false
}

class RestartReceiver : android.content.BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        // Alarm kind travels in the intent action/data (v4.2.13),
        // so immediate / heartbeat / crash nets are distinguishable
        // in logs and can never merge into one PendingIntent.
        val kind = IslandService.kindFromAction(intent?.action)
        LaunchGuard.run("restart-prefs") { Prefs.init(context) }
        LaunchGuard.run("restart-prefsReload") { Prefs.reloadFromDisk() }
        val master = try { Prefs.masterEnabled } catch (t: Throwable) {
            LaunchGuard.run("restart-masterRead") { throw t }; false
        }
        DiagLog.log(
            DiagLog.STATE,
            "restart alarm kind=$kind master=$master"
        )
        if (!master || IslandService.intentionalStop) return
        // Re-arm FIRST: the next SIGKILL must also leave a pending net.
        LaunchGuard.run("restart-heartbeat") {
            IslandService.armHeartbeat(context)
        }
        LaunchGuard.run("restart-crashNet") {
            IslandService.armCrashNet(context)
        }
        LaunchGuard.run("restart-service") { IslandService.start(context) }
        LaunchGuard.run("restart-overlay") {
            OverlayController.attach(context)
        }
        LaunchGuard.run("restart-flashlight") {
            FlashlightSource.start(context, from = "restart")
        }
        LaunchGuard.run("restart-battery") { BatterySource.start(context) }
        LaunchGuard.run("restart-capsule") { CapsuleHub.start(context) }
        LaunchGuard.run("restart-media") { MediaSource.start(context) }
        LaunchGuard.run("restart-headsup") {
            HeadsUpBlock.reapply(context, "heartbeat", force = true)
        }
        LaunchGuard.run("restart-status") { CoreStatus.write(context) }
    }
}

/**
 * Exact-alarm permission granted/revoked in Settings: re-arm every
 * net immediately so alarms convert between exact and inexact
 * without waiting for the next service start.
 */
class ExactAlarmReceiver : android.content.BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        LaunchGuard.run("exactAlarm-prefs") { Prefs.init(context) }
        LaunchGuard.run("exactAlarm-prefsReload") {
            Prefs.reloadFromDisk()
        }
        val allowed = IslandService.exactAlarmsAllowed(context)
        DiagLog.log(DiagLog.STATE, "exact alarm permission allowed=$allowed")
        if (Prefs.masterEnabled && !IslandService.intentionalStop) {
            LaunchGuard.run("exactAlarm-heartbeat") {
                IslandService.armHeartbeat(context)
            }
            LaunchGuard.run("exactAlarm-crashNet") {
                IslandService.armCrashNet(context)
            }
            LaunchGuard.run("exactAlarm-service") {
                IslandService.start(context)
            }
        }
        LaunchGuard.run("exactAlarm-status") {
            CoreStatus.write(context, force = true)
        }
    }
}

class BootReceiver : android.content.BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        LaunchGuard.run("boot-prefs") { Prefs.init(context) }
        LaunchGuard.run("boot-prefsReload") { Prefs.reloadFromDisk() }
        val master = try { Prefs.masterEnabled } catch (t: Throwable) {
            LaunchGuard.run("boot-masterRead") { throw t }; false
        }
        DiagLog.init(context)
        DiagLog.log(
            DiagLog.STATE,
            "bootReceiver action=${intent?.action} master=$master"
        )
        when (intent?.action) {
            Intent.ACTION_MY_PACKAGE_REPLACED -> {
                // v4.2.16: attempt service start + heartbeat + job
                // BEFORE the master gate — each reloads prefs from
                // disk and self-gates, so a latched-false master
                // read here can no longer leave core dead after an
                // update with no snapshot at all.
                LaunchGuard.run("package-replaced-serviceFirst") {
                    IslandService.start(context)
                }
                LaunchGuard.run("package-replaced-heartbeatFirst") {
                    IslandService.armHeartbeat(context)
                }
                LaunchGuard.run("package-replaced-watchdogFirst") {
                    IslandService.scheduleWatchdogJob(context)
                }
                if (!master) {
                    LaunchGuard.run("package-replaced-statusOff") {
                        CoreStatus.write(context, force = true)
                    }
                    return
                }
                // Re-arm every net + source after an update: the
                // update kills both processes, and nothing else is
                // guaranteed to run until the owner opens the app.
                LaunchGuard.run("package-replaced-heartbeat") {
                    IslandService.armHeartbeat(context)
                }
                LaunchGuard.run("package-replaced-crashNet") {
                    IslandService.armCrashNet(context)
                }
                LaunchGuard.run("package-replaced-watchdog") {
                    IslandService.scheduleWatchdogJob(context)
                }
                LaunchGuard.run("package-replaced-flashlight") {
                    FlashlightSource.start(context, from = "package-replaced")
                }
                LaunchGuard.run("package-replaced-battery") {
                    BatterySource.start(context)
                }
                LaunchGuard.run("package-replaced-capsule") {
                    CapsuleHub.start(context)
                }
                LaunchGuard.run("package-replaced-media") {
                    MediaSource.start(context)
                }
                LaunchGuard.run("package-replaced-service") {
                    IslandService.start(context)
                }
                LaunchGuard.run("package-replaced-overlay") {
                    OverlayController.attach(context)
                }
                LaunchGuard.run("package-replaced-rebind") {
                    CoreCommandHandler.maybeRequestListenerRebind(
                        context.applicationContext
                    )
                    CoreCommandHandler.logPermDiag(
                        context.applicationContext
                    )
                }
                LaunchGuard.run("package-replaced-headsup") {
                    HeadsUpBlock.reapply(
                        context, "package-replaced", force = true
                    )
                }
                LaunchGuard.run("package-replaced-companion") {
                    CallControlHub.reapplyCompanion(
                        context, "package-replaced", force = true
                    )
                }
                // goAsync: keep the process alive for the delayed
                // APP_UPDATED capsule instead of hoping it survives.
                val pending = goAsync()
                android.os.Handler(android.os.Looper.getMainLooper())
                    .postDelayed({
                        try {
                            CapsuleHub.fire(CapsuleEvent.APP_UPDATED, "")
                            CoreStatus.write(context)
                        } finally {
                            pending.finish()
                        }
                    }, 1500)
            }
            else -> if (master) {
                LaunchGuard.run("boot-heartbeat") {
                    IslandService.armHeartbeat(context)
                }
                LaunchGuard.run("boot-flashlight") {
                    FlashlightSource.start(context, from = "boot")
                }
                LaunchGuard.run("boot-service") {
                    IslandService.start(context)
                }
                LaunchGuard.run("boot-battery") {
                    BatterySource.start(context)
                }
                LaunchGuard.run("boot-capsule") {
                    CapsuleHub.start(context)
                }
                LaunchGuard.run("boot-media") { MediaSource.start(context) }
                // Banner persistence: reapply heads_up=0 at boot,
                // before any message can banner (grant write needs
                // no Shizuku once self-granted).
                LaunchGuard.run("boot-headsup") {
                    HeadsUpBlock.reapply(context, "boot", force = true)
                }
                LaunchGuard.run("boot-companion") {
                    CallControlHub.reapplyCompanion(
                        context, "boot", force = true
                    )
                }
            }
        }
    }
}

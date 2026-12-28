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
import android.os.SystemClock
import android.util.Log
import androidx.core.app.NotificationCompat

/**
 * Persistence anchor. v4.1 nets (PERSISTENCE-AUDIT §2.2), all armed while
 * healthy so a ColorOS SIGKILL (no callbacks) still leaves a resurrection
 * path:
 *  - heartbeat exact alarm (+5min, own PendingIntent) re-armed on every
 *    start and by the receiver before it restarts the service;
 *  - immediate net (+100ms exact alarm, distinct PendingIntent) and
 *    a parallel expedited job from onTaskRemoved / onDestroy, plus a
 *    direct FGS restart attempt in onTaskRemoved (v4.2.19: swipe
 *    return was 5-6s; every net now fires at once, attach first);
 *  - persisted periodic JobScheduler job as a third net;
 *  - accessibility + notification-listener anchors re-attach directly.
 * Honest limit: without the ColorOS whitelist (auto-launch, background
 * activity, battery unrestricted, Recents lock) no non-root trick
 * guarantees survival — see Setup checklist.
 */
class IslandService : Service() {
    @Volatile private var destroyed = false
    private val verifyHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private val bannerVerify = object : Runnable {
        override fun run() {
            // Cheap periodic verify while service alive (banner
            // persistence v4.2.2): read + rewrite only if reset.
            // Throwable-guarded with repost in finally (v446
            // P0-4): an Error must not kill the verify chain.
            try {
                HeadsUpBlock.reapply(
                    this@IslandService, "service-verify"
                )
                // v4.2.49 scheduled pins ride this 60s loop:
                // due pins surface within a minute, no extra
                // alarm/poll. Guarded inside checkDue too.
                if (Prefs.masterEnabled) {
                    ScheduledPinHub.checkDue(this@IslandService)
                }
            } catch (t: Throwable) {
                try {
                    DiagLog.log(
                        DiagLog.SOURCE,
                        "bannerVerify FAILED " +
                            t.javaClass.simpleName
                    )
                } catch (ignored: Throwable) { }
            } finally {
                if (!destroyed) {
                    verifyHandler.postDelayed(this, 60_000L)
                }
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        LaunchGuard.run("service-create-diag") { DiagLog.init(this) }
        LaunchGuard.run("service-create-prefs") { Prefs.init(this) }
        if (safeMode(this)) {
            // Safe gate (v446): never resurrect the crashing
            // surface. This create may come from
            // startForegroundService, so foreground minimally
            // first (did-not-start crash otherwise), then stop
            // and cancel every revival net. No anchors run.
            intentionalStop = true
            DiagLog.log(
                DiagLog.SOURCE,
                "revival serviceCreate blocked reason=safe_mode"
            )
            startForegroundWithNotification()
            cancelRevivalNets(this)
            // Never-stuck net: safe mode must not leave the
            // status bar cleaned or a calendar pill up.
            // Override false = restore-or-noop, never apply.
            LaunchGuard.run("service-create-safe-cleanBar") {
                CleanStatusBarAnchor.reconcileNow(
                    this, "service-create-safe",
                    masterOverride = false)
            }
            LaunchGuard.run("service-create-safe-calendar") {
                CalendarPillSource.remove(
                    this, "service-create-safe")
            }
            stopSelf()
            return
        }
        // Guarded: a pref/diag throw here must not precede
        // startForeground (crash + FGS-start-timeout, P0-2/3).
        LaunchGuard.run("service-create-revivalDiag") {
            DiagLog.log(
                DiagLog.SOURCE,
                "revival serviceCreate deltaMs=" +
                    RevivalLogic.deltaMs(
                        Prefs.revivalStampMs,
                        System.currentTimeMillis()
                    )
            )
            Prefs.raw.edit()
                .putInt("revival_retry_count", 0).apply()
        }
        // QA v4.2.7: anchors isolated (Throwable -> skip + log).
        intentionalStop = false
        if (!startForegroundWithNotification()) {
            // Both foreground attempts failed: stopSelf cancels
            // the FGS obligation instead of the ~5s
            // did-not-start system crash (P0-3). No immediate
            // retry loop: a11y/NLS/activity anchors re-start
            // the service on their next bind/resume.
            intentionalStop = true
            stopSelf()
            return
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
        LaunchGuard.run("service-create-integrationC") {
            IntegrationCSources.start(this)
        }
        // Idempotent anchor (QA minor): covers master off->on in a
        // process that started with master off.
        LaunchGuard.run("service-create-uninstall") {
            if (Prefs.masterEnabled) UninstallSource.start(this)
        }
        LaunchGuard.run("service-create-refreshMaster") {
            IslandState.refreshMaster()
        }
        LaunchGuard.run("service-create-headsup") {
            HeadsUpBlock.reapply(this, "service-create", force = true)
        }
        // Clean status bar service anchor: apply when the
        // feature + master are on, exact-restore when either
        // is off. Idempotent; the calendar pill producer
        // anchors via IntegrationCSources above.
        LaunchGuard.run("service-create-cleanBar") {
            CleanStatusBarAnchor.reconcileNow(
                this, "service-create")
        }
        LaunchGuard.run("service-create-verify") {
            verifyHandler.removeCallbacks(bannerVerify)
            verifyHandler.postDelayed(bannerVerify, 60_000L)
        }
        // Pins that came due while the service was dead
        // (reboot / Recents swipe) fire on return, within
        // the logic's grace window.
        LaunchGuard.run("service-create-scheduledPins") {
            if (Prefs.masterEnabled) {
                ScheduledPinHub.checkDue(this)
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        LaunchGuard.run("service-start-prefs") { Prefs.init(this) }
        LaunchGuard.run("service-start-revivalDiag") {
            DiagLog.log(
                DiagLog.SOURCE,
                "revival serviceStart deltaMs=" +
                    RevivalLogic.deltaMs(
                        Prefs.revivalStampMs,
                        System.currentTimeMillis()
                    ) + " flags=$flags"
            )
        }
        val safe = safeMode(this)
        val master = masterEnabled(this)
        if (safe || !master) {
            // Foreground minimally BEFORE stopping (P0-3): this
            // start may be a startForegroundService delivery
            // (master/safe toggled after start() checked), and
            // stopSelf alone leaves the did-not-start crash.
            intentionalStop = true
            DiagLog.log(
                DiagLog.SOURCE,
                "revival serviceStart blocked reason=" +
                    if (safe) "safe_mode" else "master_off"
            )
            startForegroundWithNotification()
            if (safe) cancelRevivalNets(this)
            // Master-off / safe anchor: exact-restore the
            // status bar, drop the calendar pill.
            LaunchGuard.run("service-start-blocked-cleanBar") {
                CleanStatusBarAnchor.reconcileNow(
                    this, "service-start-blocked",
                    masterOverride = false)
            }
            LaunchGuard.run("service-start-blocked-calendar") {
                CalendarPillSource.remove(
                    this, "service-start-blocked")
            }
            stopSelf()
            return START_NOT_STICKY
        }
        intentionalStop = false
        if (intent?.hasExtra(EXTRA_CAMERA_FGS) == true) {
            cameraForeground =
                intent.getBooleanExtra(EXTRA_CAMERA_FGS, false)
        }
        if (!startForegroundWithNotification()) {
            intentionalStop = true
            stopSelf()
            return START_NOT_STICKY
        }
        LaunchGuard.run("service-start-heartbeat") { armHeartbeat(this) }
        LaunchGuard.run("service-start-crashNet") { armCrashNet(this) }
        LaunchGuard.run("service-start-overlay") {
            OverlayController.attach(this)
        }
        LaunchGuard.run("service-start-flashlight") {
            FlashlightSource.start(this, from = "service-start")
        }
        LaunchGuard.run("service-start-battery") { BatterySource.start(this) }
        LaunchGuard.run("service-start-capsule") { CapsuleHub.start(this) }
        LaunchGuard.run("service-start-media") { MediaSource.start(this) }
        LaunchGuard.run("service-start-integrationC") {
            IntegrationCSources.start(this)
        }
        LaunchGuard.run("service-start-uninstall") {
            UninstallSource.start(this)
        }
        LaunchGuard.run("service-start-refreshMaster") {
            IslandState.refreshMaster()
        }
        LaunchGuard.run("service-start-headsup") {
            HeadsUpBlock.reapply(this, "service-start")
        }
        LaunchGuard.run("service-start-cleanBar") {
            CleanStatusBarAnchor.reconcileNow(
                this, "service-start")
        }
        return START_STICKY
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        // Stamp first, committed: the process may die right after
        // this returns and the stamp proves the revival delay.
        // Guarded: a pref throw must not escape a lifecycle
        // callback (and safe mode must still be honoured).
        LaunchGuard.run("service-taskRemoved-stamp") {
            Prefs.init(this)
            Prefs.revivalStampMs = System.currentTimeMillis()
            DiagLog.log(
                DiagLog.SOURCE,
                "revival taskRemoved " +
                    "master=${masterEnabled(this)} " +
                    "safe=${safeMode(this)} " +
                    "intentional=$intentionalStop " +
                    "exact=${exactAlarmsAllowed(this)}"
            )
        }
        // Recents swipe: direct restart while still foreground
        // (legal) + 100ms exact alarm + expedited job, all at once.
        // Whichever lands first re-attaches; the rest no-op on the
        // already-attached window. Distinct PI from heartbeat.
        if (masterEnabled(this) && !safeMode(this) &&
            !intentionalStop
        ) {
            try {
                startForegroundService(Intent(this, IslandService::class.java))
            } catch (e: Exception) {
                Log.w(TAG, "onTaskRemoved direct restart blocked", e)
            }
            scheduleRestart(this, RevivalLogic.IMMEDIATE_ALARM_MS)
            scheduleExpeditedRevival(this)
        }
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        destroyed = true
        verifyHandler.removeCallbacks(bannerVerify)
        if (masterEnabled(this) && !safeMode(this) &&
            !intentionalStop
        ) {
            scheduleRestart(this, RevivalLogic.IMMEDIATE_ALARM_MS)
            scheduleExpeditedRevival(this)
        }
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private var cameraForeground = false

    /**
     * Foreground with the keep-alive notification. Returns
     * false only when BOTH attempts failed; callers then
     * stopSelf to cancel the FGS obligation (P0-3) instead
     * of taking the did-not-start system crash. Also used
     * as the minimal foreground on safe/master-off stops.
     */
    private fun startForegroundWithNotification(): Boolean {
        val notification: Notification = try {
            buildForegroundNotification()
        } catch (t: Throwable) {
            lastForegroundError = t.javaClass.simpleName
            Log.e(TAG, "foreground notification build failed", t)
            return false
        }
        try {
            if (Build.VERSION.SDK_INT >= 34) {
                val type = if (cameraForeground &&
                    checkSelfPermission(
                        android.Manifest.permission.CAMERA
                    ) == android.content.pm.PackageManager
                        .PERMISSION_GRANTED
                ) {
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE or
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA
                } else {
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
                }
                startForeground(NOTIFICATION_ID, notification, type)
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
            lastForegroundError = null
            return true
        } catch (e: Throwable) {
            // Never fail silently: a non-foreground service is killed in
            // seconds and looks exactly like a ColorOS kill on-phone.
            lastForegroundError = e.javaClass.simpleName
            Log.e(TAG, "startForeground failed", e)
        }
        return try {
            startForeground(NOTIFICATION_ID, notification)
            lastForegroundError = null
            true
        } catch (e2: Throwable) {
            lastForegroundError = e2.javaClass.simpleName
            Log.e(TAG, "startForeground retry failed", e2)
            false
        }
    }

    private fun buildForegroundNotification(): Notification {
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
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("Mohnish Island")
            .setContentText("Island is running")
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentIntent(openIntent)
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .build()
    }

    companion object {
        private const val TAG = "MohnishIsland"
        const val EXTRA_CAMERA_FGS = "camera_fgs"

        fun setCameraForeground(context: Context, active: Boolean) {
            if (safeMode(context)) return
            try {
                val intent = Intent(context, IslandService::class.java)
                    .putExtra(EXTRA_CAMERA_FGS, active)
                if (Build.VERSION.SDK_INT >= 26) {
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
            } catch (e: Exception) {
                Log.w(TAG, "camera FGS toggle failed", e)
            }
        }
        private const val CHANNEL_ID = "mohnish_island"
        private const val NOTIFICATION_ID = 4001
        private const val PI_IMMEDIATE = 4002
        private const val PI_HEARTBEAT = 4003
        private const val PI_CRASH = 4005
        private const val JOB_WATCHDOG = 4004
        private const val JOB_EXPEDITED = 4006
        const val HEARTBEAT_MS = 5 * 60_000L

        @Volatile var intentionalStop = false
        @Volatile var lastForegroundError: String? = null
            private set

        /**
         * Safe-mode read, fail-closed (v446): if prefs cannot
         * be read at all, treat as safe so no revival path
         * resurrects a possibly-crashing surface. Prefs.safeMode
         * itself is type-safe; this only covers init failure.
         */
        internal fun safeMode(context: Context): Boolean =
            try {
                Prefs.init(context)
                Prefs.safeMode
            } catch (t: Throwable) {
                true
            }

        /** Master read, fail-closed to off (existing pattern). */
        internal fun masterEnabled(context: Context): Boolean =
            try {
                Prefs.init(context)
                Prefs.masterEnabled
            } catch (t: Throwable) {
                LaunchGuard.run("service-masterRead") { throw t }
                false
            }

        /**
         * Cancel every revival net (alarms + jobs) without
         * touching overlay/state: safe-mode paths use this so
         * an already-armed net cannot resurrect the island.
         * Does not clear the safe flag; exiting safe mode
         * re-arms via service onCreate.
         */
        internal fun cancelRevivalNets(context: Context) {
            intentionalStop = true
            cancelAlarm(context, PI_IMMEDIATE)
            cancelAlarm(context, PI_HEARTBEAT)
            cancelAlarm(context, PI_CRASH)
            try {
                context.getSystemService(JobScheduler::class.java)
                    ?.apply {
                        cancel(JOB_WATCHDOG); cancel(JOB_EXPEDITED)
                    }
            } catch (e: Exception) { /* ignore */ }
        }

        fun start(context: Context) {
            if (safeMode(context) || !masterEnabled(context)) {
                // Master-toggle anchor for callers that only
                // ever call start(): restore-or-noop the
                // status bar, drop the calendar pill. The
                // healthy path reconciles in onCreate /
                // onStartCommand instead (no double pass).
                LaunchGuard.run("service-startGate-cleanBar") {
                    CleanStatusBarAnchor.reconcileNow(
                        context, "start-gate-closed",
                        masterOverride = false)
                }
                LaunchGuard.run("service-startGate-calendar") {
                    CalendarPillSource.remove(
                        context, "start-gate-closed")
                }
                return
            }
            try {
                val intent = Intent(context, IslandService::class.java)
                if (Build.VERSION.SDK_INT >= 26) context.startForegroundService(intent)
                else context.startService(intent)
            } catch (e: Exception) {
                // Background FGS start blocked: bounded fast retry on
                // the immediate net (was: 5min heartbeat — a revival
                // could wait minutes), heartbeat as the final net.
                // Bookkeeping guarded (P0-2): a wrong-type retry
                // count must not throw out of this catch block;
                // scheduleRestart/armHeartbeat re-check safe mode.
                Log.w(TAG, "FGS start blocked, fast retry", e)
                LaunchGuard.run("service-startBlockedRetry") {
                    Prefs.init(context)
                    val attempt = try {
                        Prefs.raw.getInt("revival_retry_count", 0)
                    } catch (t: Throwable) { 0 } + 1
                    Prefs.raw.edit()
                        .putInt("revival_retry_count", attempt)
                        .apply()
                    DiagLog.log(
                        DiagLog.SOURCE,
                        "revival startBlocked attempt=$attempt " +
                            "deltaMs=" + RevivalLogic.deltaMs(
                                try {
                                    Prefs.revivalStampMs
                                } catch (t: Throwable) { 0L },
                                System.currentTimeMillis()
                            )
                    )
                    if (RevivalLogic.retryAllowed(attempt)) {
                        scheduleRestart(
                            context, RevivalLogic.START_RETRY_MS
                        )
                    } else {
                        armHeartbeat(context)
                    }
                }
            }
        }

        /** Real master-off: stop service, cancel nets, detach overlay. */
        fun stop(context: Context) {
            // Exact-restore first (master-off toggle, backup
            // restore, crash guard): the phone's status bar
            // goes back to its snapshot even if the process
            // dies right after. Calendar pill drops too.
            LaunchGuard.run("service-stop-cleanBar") {
                CleanStatusBarAnchor.reconcileNow(
                    context, "service-stop",
                    masterOverride = false)
            }
            LaunchGuard.run("service-stop-calendar") {
                CalendarPillSource.remove(context, "service-stop")
            }
            cancelRevivalNets(context)
            OverlayController.detach()
            IslandState.removePreviewCards()
            IslandState.dismissCapsule()
            IslandState.refreshMaster()
            try {
                context.stopService(Intent(context, IslandService::class.java))
            } catch (e: Exception) { /* ignore */ }
        }

        fun scheduleRestart(context: Context, delayMs: Long) {
            if (safeMode(context)) return
            scheduleAlarm(context, delayMs, PI_IMMEDIATE)
        }

        /**
         * Crash net (root cause 3): armed while healthy and refreshed by
         * the overlay watchdog every minute, so it only fires if the
         * process actually dies (crash bypasses onTaskRemoved/onDestroy).
         * Restart within ~90s of a crash where ColorOS allows.
         */
        fun armCrashNet(context: Context) {
            if (masterEnabled(context) && !safeMode(context) &&
                !intentionalStop
            ) {
                // Refreshed every 20s by the overlay poller, so a
                // silent kill surfaces in 15-35s, not 30-90s.
                scheduleAlarm(context, 35_000L, PI_CRASH)
            }
        }

        /**
         * Expedited one-shot job (API 31+): parallel revival net
         * beside the exact alarm. Held by the system, so it
         * survives our process death; runs IslandWatchdogJobService
         * which attaches first. Quota exhaustion just fails the
         * schedule — the alarm net still stands.
         */
        fun scheduleExpeditedRevival(context: Context) {
            if (safeMode(context)) return
            if (Build.VERSION.SDK_INT < 31) return
            try {
                val scheduler =
                    context.getSystemService(JobScheduler::class.java)
                        ?: return
                val job = JobInfo.Builder(
                    JOB_EXPEDITED,
                    ComponentName(
                        context, IslandWatchdogJobService::class.java
                    )
                )
                    // Expedited jobs reject latency/deadline
                    // constraints: setMinimumLatency /
                    // setOverrideDeadline with setExpedited(true)
                    // throws IllegalArgumentException at build()
                    // (QA v4.2.19 — the net never scheduled).
                    .setExpedited(true)
                    .build()
                val result = scheduler.schedule(job)
                DiagLog.log(
                    DiagLog.SOURCE,
                    "revival expeditedJob result=$result"
                )
            } catch (e: Exception) {
                Log.w(TAG, "expedited revival schedule failed", e)
            }
        }

        fun armHeartbeat(context: Context) {
            if (masterEnabled(context) && !safeMode(context) &&
                !intentionalStop
            ) {
                scheduleAlarm(context, HEARTBEAT_MS, PI_HEARTBEAT)
            }
        }

        private fun scheduleAlarm(context: Context, delayMs: Long, requestCode: Int) {
            try {
                val am = context.getSystemService(AlarmManager::class.java) ?: return
                val pending = PendingIntent.getBroadcast(
                    context, requestCode, Intent(context, RestartReceiver::class.java),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                val trigger = SystemClock.elapsedRealtime() + delayMs
                if (requestCode == PI_IMMEDIATE) {
                    DiagLog.log(
                        DiagLog.SOURCE,
                        "revival alarm delayMs=$delayMs exact=" +
                            (Build.VERSION.SDK_INT < 31 ||
                                am.canScheduleExactAlarms())
                    )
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
                    context, requestCode, Intent(context, RestartReceiver::class.java),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                am.cancel(pending)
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
            if (safeMode(context)) return
            try {
                val scheduler = context.getSystemService(JobScheduler::class.java) ?: return
                val job = JobInfo.Builder(
                    JOB_WATCHDOG,
                    ComponentName(context, IslandWatchdogJobService::class.java)
                )
                    .setPeriodic(15 * 60_000L)
                    .setPersisted(true)
                    .build()
                scheduler.schedule(job)
            } catch (e: Exception) {
                Log.w(TAG, "watchdog job schedule failed", e)
            }
        }
    }
}

/**
 * Boot/service reconcile anchor shared by the watchdog,
 * restart and boot receivers: clean status bar reconciles
 * (apply only when [master] is true; false = exact-restore
 * or noop) and the calendar pill re-evaluates or drops.
 * Runs in the receiver itself so a blocked FGS start can
 * never leave the status bar cleaned or the pill stale.
 */
private fun reconcileCleanAndCalendar(
    context: Context, reason: String, master: Boolean
) {
    LaunchGuard.run("$reason-cleanBar") {
        CleanStatusBarAnchor.reconcileNow(
            context, reason, masterOverride = master)
    }
    LaunchGuard.run("$reason-calendar") {
        if (master) {
            CalendarPillSource.refresh(context, reason)
        } else {
            CalendarPillSource.remove(context, reason)
        }
    }
}

class IslandWatchdogJobService : JobService() {
    override fun onStartJob(params: JobParameters?): Boolean {
        LaunchGuard.run("watchdog-prefs") { Prefs.init(this) }
        if (IslandService.safeMode(this)) {
            // Safe gate (v446): cancel the persisted job and
            // every alarm so revival cannot loop in safe mode.
            DiagLog.log(
                DiagLog.SOURCE,
                "revival job blocked reason=safe_mode"
            )
            IslandService.cancelRevivalNets(this)
            reconcileCleanAndCalendar(this, "watchdog-safe", false)
            return false
        }
        val master = IslandService.masterEnabled(this)
        if (master && !IslandService.intentionalStop) {
            LaunchGuard.run("watchdog-revivalDiag") {
                DiagLog.log(
                    DiagLog.SOURCE,
                    "revival job deltaMs=" + RevivalLogic.deltaMs(
                        Prefs.revivalStampMs,
                        System.currentTimeMillis()
                    )
                )
            }
            // Attach first: the window is what the owner sees.
            LaunchGuard.run("watchdog-overlay") {
                OverlayController.attach(this)
            }
            LaunchGuard.run("watchdog-service") { IslandService.start(this) }
            LaunchGuard.run("watchdog-heartbeat") {
                IslandService.armHeartbeat(this)
            }
            LaunchGuard.run("watchdog-flashlight") {
                FlashlightSource.start(this, from = "watchdog")
            }
            LaunchGuard.run("watchdog-headsup") {
                HeadsUpBlock.reapply(this, "watchdog", force = true)
            }
            reconcileCleanAndCalendar(this, "watchdog", true)
        } else {
            // Master off / intentional stop: periodic
            // never-stuck restore net.
            reconcileCleanAndCalendar(this, "watchdog-off", false)
        }
        return false
    }

    override fun onStopJob(params: JobParameters?): Boolean = false
}

class RestartReceiver : android.content.BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        LaunchGuard.run("restart-prefs") { Prefs.init(context) }
        LaunchGuard.run("restart-diag") { DiagLog.init(context) }
        if (IslandService.safeMode(context)) {
            // Safe gate (v446): heartbeat/crash-net/immediate
            // alarms land here; cancel all nets, revive nothing.
            DiagLog.log(
                DiagLog.SOURCE,
                "revival restartReceiver blocked reason=safe_mode"
            )
            IslandService.cancelRevivalNets(context)
            reconcileCleanAndCalendar(
                context, "restart-safe", false)
            return
        }
        LaunchGuard.run("restart-revivalDiag") {
            DiagLog.log(
                DiagLog.SOURCE,
                "revival restartReceiver deltaMs=" +
                    RevivalLogic.deltaMs(
                        Prefs.revivalStampMs,
                        System.currentTimeMillis()
                    )
            )
        }
        val master = IslandService.masterEnabled(context)
        if (!master || IslandService.intentionalStop) {
            reconcileCleanAndCalendar(
                context, "restart-off", false)
            return
        }
        // Attach FIRST (what the owner sees), then FGS, then re-arm
        // nets for the next kill.
        LaunchGuard.run("restart-overlay") {
            OverlayController.attach(context)
        }
        LaunchGuard.run("restart-service") { IslandService.start(context) }
        LaunchGuard.run("restart-heartbeat") {
            IslandService.armHeartbeat(context)
        }
        LaunchGuard.run("restart-flashlight") {
            FlashlightSource.start(context, from = "restart")
        }
        LaunchGuard.run("restart-battery") { BatterySource.start(context) }
        LaunchGuard.run("restart-headsup") {
            HeadsUpBlock.reapply(context, "heartbeat", force = true)
        }
        LaunchGuard.run("restart-countdown") {
            CountdownSource.check(context)
        }
        reconcileCleanAndCalendar(context, "restart", true)
    }
}

class BootReceiver : android.content.BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        LaunchGuard.run("boot-prefs") { Prefs.init(context) }
        if (IslandService.safeMode(context)) {
            // Safe gate (v446): BOOT and MY_PACKAGE_REPLACED
            // must not restart the crashing surface (the
            // latter fires right after an update install).
            DiagLog.log(
                DiagLog.SOURCE,
                "revival bootReceiver blocked reason=safe_mode " +
                    "action=${intent?.action}"
            )
            IslandService.cancelRevivalNets(context)
            // Boot anchor, restore side: a cleaned status
            // bar from before the crash/reboot goes back to
            // its exact snapshot; calendar pill drops.
            reconcileCleanAndCalendar(context, "boot-safe", false)
            return
        }
        val master = IslandService.masterEnabled(context)
        when (intent?.action) {
            Intent.ACTION_MY_PACKAGE_REPLACED -> {
                if (!master) {
                    reconcileCleanAndCalendar(
                        context, "package-replaced-off", false)
                    return
                }
                LaunchGuard.run("package-replaced-flashlight") {
                    FlashlightSource.start(context, from = "package-replaced")
                }
                LaunchGuard.run("package-replaced-service") {
                    IslandService.start(context)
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
                reconcileCleanAndCalendar(
                    context, "package-replaced", true)
                android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
                    LaunchGuard.run("package-replaced-capsule") {
                        CapsuleHub.fire(CapsuleEvent.APP_UPDATED, "")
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
                // Boot anchor: clean status bar re-applies
                // (or exact-restores if the feature was
                // turned off before reboot) and the calendar
                // pill re-evaluates, even if the FGS start
                // above was blocked.
                reconcileCleanAndCalendar(context, "boot", true)
            } else {
                // Master off at boot: never-stuck restore.
                reconcileCleanAndCalendar(
                    context, "boot-off", false)
            }
        }
    }
}

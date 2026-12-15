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
        Prefs.init(this)
        intentionalStop = false
        startForegroundWithNotification()
        armHeartbeat(this)
        armCrashNet(this)
        scheduleWatchdogJob(this)
        OverlayController.attach(this)
        FlashlightSource.start(this, from = "service-create")
        BatterySource.start(this)
        CapsuleHub.start(this)
        MediaSource.start(this)
        IslandState.refreshMaster()
        HeadsUpBlock.reapply(this, "service-create", force = true)
        verifyHandler.removeCallbacks(bannerVerify)
        verifyHandler.postDelayed(bannerVerify, 60_000L)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        Prefs.init(this)
        if (!Prefs.masterEnabled) {
            stopSelf()
            return START_NOT_STICKY
        }
        intentionalStop = false
        startForegroundWithNotification()
        armHeartbeat(this)
        armCrashNet(this)
        OverlayController.attach(this)
        FlashlightSource.start(this, from = "service-start")
        BatterySource.start(this)
        CapsuleHub.start(this)
        MediaSource.start(this)
        IslandState.refreshMaster()
        HeadsUpBlock.reapply(this, "service-start")
        return START_STICKY
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        // Recents swipe: direct restart while still foreground (legal),
        // immediate exact-alarm net as backup. Distinct PI from heartbeat.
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
            Intent(this, MainActivity::class.java),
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
            lastForegroundError = "${e.javaClass.simpleName}: ${e.message}"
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
            if (!Prefs.masterEnabled) return
            try {
                val intent = Intent(context, IslandService::class.java)
                if (Build.VERSION.SDK_INT >= 26) context.startForegroundService(intent)
                else context.startService(intent)
            } catch (e: Exception) {
                // Background FGS start blocked: heartbeat net (never the
                // immediate PI, which must stay free for swipe restarts).
                Log.w(TAG, "FGS start blocked, heartbeat will retry", e)
                armHeartbeat(context)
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
            IslandState.dismissCapsule()
            IslandState.refreshMaster()
            try {
                context.stopService(Intent(context, IslandService::class.java))
            } catch (e: Exception) { /* ignore */ }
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

        fun armHeartbeat(context: Context) {
            Prefs.init(context)
            if (Prefs.masterEnabled && !intentionalStop) {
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

class IslandWatchdogJobService : JobService() {
    override fun onStartJob(params: JobParameters?): Boolean {
        Prefs.init(this)
        if (Prefs.masterEnabled && !IslandService.intentionalStop) {
            IslandService.armHeartbeat(this)
            IslandService.start(this)
            OverlayController.attach(this)
            FlashlightSource.start(this, from = "watchdog")
            HeadsUpBlock.reapply(this, "watchdog", force = true)
        }
        return false
    }

    override fun onStopJob(params: JobParameters?): Boolean = false
}

class RestartReceiver : android.content.BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        Prefs.init(context)
        if (!Prefs.masterEnabled || IslandService.intentionalStop) return
        // Re-arm FIRST: the next SIGKILL must also leave a pending net.
        IslandService.armHeartbeat(context)
        IslandService.start(context)
        OverlayController.attach(context)
        FlashlightSource.start(context, from = "restart")
        BatterySource.start(context)
        HeadsUpBlock.reapply(context, "heartbeat", force = true)
    }
}

class BootReceiver : android.content.BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        Prefs.init(context)
        when (intent?.action) {
            Intent.ACTION_MY_PACKAGE_REPLACED -> {
                if (!Prefs.masterEnabled) return
                FlashlightSource.start(context, from = "package-replaced")
                IslandService.start(context)
                HeadsUpBlock.reapply(context, "package-replaced", force = true)
                android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
                    CapsuleHub.fire(CapsuleEvent.APP_UPDATED, "")
                }, 1500)
            }
            else -> if (Prefs.masterEnabled) {
                IslandService.armHeartbeat(context)
                FlashlightSource.start(context, from = "boot")
                IslandService.start(context)
                BatterySource.start(context)
                // Banner persistence: reapply heads_up=0 at boot,
                // before any message can banner (grant write needs
                // no Shizuku once self-granted).
                HeadsUpBlock.reapply(context, "boot", force = true)
            }
        }
    }
}

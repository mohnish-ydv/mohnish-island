package com.mohnish.island

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.IBinder
import rikka.shizuku.Shizuku
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Shizuku (uid 2000 shell identity) for: true Silent mode, adaptive
 * brightness override, hide-banners settings write, v4.2.2 torch
 * strength ladder + notification-channel downgrade.
 * UserService version 2 (v4.2.2 AIDL methods) so a stale v1 shell
 * process is never reused.
 */
object ShizukuHelper {
    fun isRunning(): Boolean = try { Shizuku.pingBinder() } catch (e: Exception) { false }

    fun isGranted(): Boolean = try {
        Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
    } catch (e: Exception) { false }

    fun isReady(): Boolean = isRunning() && isGranted()

    fun requestPermission(code: Int = 1001) {
        try { Shizuku.requestPermission(code) } catch (e: Exception) { /* silent */ }
    }

    private fun userServiceArgs(context: Context) = Shizuku.UserServiceArgs(
        ComponentName(context.applicationContext, ShellService::class.java)
    ).daemon(false).processNameSuffix("shell").debuggable(false)
        .version(2).tag("mohnish-island-shell")

    /**
     * Blocking one-shot service call; call off main thread.
     * Returns null on bind timeout / failure (distinguishable in logs
     * by callers). The service process is killed on unbind — never
     * use this for torch ownership (see TorchShellClient).
     */
    fun <T> withService(
        context: Context, timeoutMs: Long = 4_000,
        block: (IShellService) -> T
    ): T? {
        if (!isReady()) return null
        val latch = CountDownLatch(1)
        var service: IShellService? = null
        val connection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
                service = IShellService.Stub.asInterface(binder)
                latch.countDown()
            }
            override fun onServiceDisconnected(name: ComponentName?) { service = null }
        }
        val args = userServiceArgs(context)
        return try {
            Shizuku.bindUserService(args, connection)
            if (!latch.await(timeoutMs, TimeUnit.MILLISECONDS)) {
                try { Shizuku.unbindUserService(args, connection, true) } catch (e: Exception) {}
                DiagLog.log(DiagLog.SOURCE, "shizuku bind timeout ${timeoutMs}ms")
                return null
            }
            val svc = service ?: return null
            try {
                block(svc)
            } finally {
                try { Shizuku.unbindUserService(args, connection, true) } catch (e: Exception) {}
            }
        } catch (e: Exception) {
            DiagLog.log(
                DiagLog.SOURCE,
                "shizuku withService FAILED ${e.javaClass.simpleName}: ${e.message}"
            )
            null
        }
    }

    /** Blocking; call off main thread. Output starts "exit=N". */
    fun exec(context: Context, command: String, timeoutMs: Long = 4_000): String? =
        withService(context, timeoutMs) { it.exec(command) }

    private var binderListenerRegistered = false

    /** Reconcile hook: Shizuku starting after our process must
     *  re-apply desired state (banner hole 1, v4.2.2). */
    fun addBinderReceivedHook(context: Context, onReceived: () -> Unit) {
        if (binderListenerRegistered) return
        binderListenerRegistered = true
        val app = context.applicationContext
        try {
            Shizuku.addBinderReceivedListenerSticky {
                DiagLog.log(DiagLog.SOURCE, "shizuku binder received")
                try { onReceived() } catch (e: Exception) { /* ignore */ }
            }
            DiagLog.log(DiagLog.SOURCE, "shizuku binder listener registered")
        } catch (e: Exception) {
            binderListenerRegistered = false
            DiagLog.log(
                DiagLog.SOURCE,
                "shizuku binder listener FAILED ${e.javaClass.simpleName}"
            )
        }
        @Suppress("UNUSED_EXPRESSION") app
    }

    fun setSilent(context: Context) {
        Thread { exec(context, "cmd audio set-ringer-mode SILENT", 2_000) }.start()
    }

    /** Override brightness while keeping adaptive mode enabled. */
    fun overrideBrightness(context: Context, fraction: Float) {
        val value = (fraction.coerceIn(0f, 1f) * 255).toInt().coerceIn(1, 255)
        Thread {
            val out = exec(context, "cmd display set-brightness $value", 2_000)
            if (out == null || out.contains("ERROR", true) || out.contains("Unknown", true)) {
                exec(context, "settings put system screen_brightness $value", 2_000)
            }
        }.start()
    }
}

/**
 * Persistent bound shell service for torch ownership: the process
 * that turns the torch on owns it — unbinding with remove=true
 * kills that process and cameraserver turns the torch off. Hold
 * the connection while the torch is on via the shell route;
 * release only after torch-off is observed.
 */
object TorchShellClient {
    @Volatile private var service: IShellService? = null
    @Volatile private var connection: ServiceConnection? = null
    @Volatile private var args: Shizuku.UserServiceArgs? = null
    private val lock = Any()

    val isBound: Boolean get() = service != null

    /** Blocking bind (off main thread). Returns service or null. */
    fun bind(context: Context, timeoutMs: Long = 4_000): IShellService? {
        service?.let { return it }
        if (!ShizukuHelper.isReady()) return null
        synchronized(lock) {
            service?.let { return it }
            val latch = CountDownLatch(1)
            val conn = object : ServiceConnection {
                override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
                    service = IShellService.Stub.asInterface(binder)
                    latch.countDown()
                }
                override fun onServiceDisconnected(name: ComponentName?) {
                    service = null
                }
            }
            val a = Shizuku.UserServiceArgs(
                ComponentName(context.applicationContext, ShellService::class.java)
            ).daemon(false).processNameSuffix("shell").debuggable(false)
                .version(2).tag("mohnish-island-shell")
            return try {
                val t0 = System.currentTimeMillis()
                Shizuku.bindUserService(a, conn)
                if (!latch.await(timeoutMs, TimeUnit.MILLISECONDS)) {
                    DiagLog.log(DiagLog.TORCH, "torchprobe shell bind timeout")
                    try { Shizuku.unbindUserService(a, conn, true) } catch (e: Exception) {}
                    null
                } else {
                    connection = conn
                    args = a
                    DiagLog.log(
                        DiagLog.TORCH,
                        "torchprobe shell bound ms=${System.currentTimeMillis() - t0}"
                    )
                    service
                }
            } catch (e: Exception) {
                DiagLog.log(
                    DiagLog.TORCH,
                    "torchprobe shell bind FAILED ${e.javaClass.simpleName}: ${e.message}"
                )
                null
            }
        }
    }

    /** Release after torch-off. remove=true kills shell process. */
    fun release() {
        synchronized(lock) {
            val a = args; val c = connection
            service = null; connection = null; args = null
            if (a != null && c != null) {
                try { Shizuku.unbindUserService(a, c, true) } catch (e: Exception) {}
            }
        }
    }
}

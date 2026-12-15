package com.mohnish.island

import android.content.Context
import android.hardware.camera2.CameraManager
import android.os.Build
import androidx.annotation.Keep

/**
 * Shizuku user service: runs at ADB level (uid 2000, shell identity).
 * v4.2.2: keeps Context (torch strength from shell identity),
 * exec reports exit code (banner reapply + self-grant proof).
 */
class ShellService : IShellService.Stub {
    private var appContext: Context? = null

    constructor() : super()

    @Keep
    constructor(context: Context) : super() {
        appContext = context.applicationContext
    }

    override fun exec(command: String): String {
        return try {
            val process = ProcessBuilder("sh", "-c", command)
                .redirectErrorStream(true).start()
            val out = process.inputStream.bufferedReader().readText()
            val exit = process.waitFor()
            "exit=$exit\n$out"
        } catch (e: Exception) {
            "exit=-1\nERROR: ${e.javaClass.simpleName}: ${e.message}"
        }
    }

    override fun setTorchStrength(cameraId: String, level: Int): String {
        return try {
            val ctx = appContext ?: return "error:NoContext"
            if (Build.VERSION.SDK_INT < 33) return "error:SdkTooOld"
            val cm = ctx.getSystemService(CameraManager::class.java)
                ?: return "error:NoCameraManager"
            cm.turnOnTorchWithStrengthLevel(cameraId, level)
            val readback = try { cm.getTorchStrengthLevel(cameraId) } catch (e: Exception) { -1 }
            "ok readback=$readback"
        } catch (e: Exception) {
            "error:${e.javaClass.simpleName}:${e.message}"
        }
    }

    override fun getTorchStrength(cameraId: String): String {
        return try {
            val ctx = appContext ?: return "error:NoContext"
            if (Build.VERSION.SDK_INT < 33) return "error:SdkTooOld"
            val cm = ctx.getSystemService(CameraManager::class.java)
                ?: return "error:NoCameraManager"
            "ok readback=${cm.getTorchStrengthLevel(cameraId)}"
        } catch (e: Exception) {
            "error:${e.javaClass.simpleName}:${e.message}"
        }
    }

    override fun destroy() {
        System.exit(0)
    }
}

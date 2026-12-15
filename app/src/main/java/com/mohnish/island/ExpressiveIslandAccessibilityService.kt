package com.mohnish.island

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.graphics.Bitmap
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.Display
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Toast
import java.io.File
import java.io.FileOutputStream

/**
 * Accessibility service (class name kept per user decision):
 * overlay window type anchor, Clock sync, system-panel avoidance, screenshot.
 */
class ExpressiveIslandAccessibilityService : AccessibilityService() {
    private val handler = Handler(Looper.getMainLooper())
    private var lastClockSync = 0L

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        Prefs.init(this)
        DiagLog.init(this)
        DiagLog.log(DiagLog.A11Y, "service connected")
        if (Prefs.masterEnabled) {
            IslandService.armHeartbeat(this)
            IslandService.start(this)
            FlashlightSource.start(this, from = "accessibility")
            BatterySource.start(this)
            CapsuleHub.start(this)
            MediaSource.start(this)
        }
        HeadsUpBlock.reapply(this, "accessibility-bind", force = true)
        OverlayController.onAccessibilityBound(this)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        event ?: return
        try {
            handleEvent(event)
        } catch (e: Exception) {
            DiagLog.log(DiagLog.A11Y, "event handler failed ${e.javaClass.simpleName}")
        }
    }

    private fun handleEvent(event: AccessibilityEvent) {
        val pkg = event.packageName?.toString() ?: return
        // Clock sync fallback: read visible timer/stopwatch labels.
        if ((pkg.contains("deskclock") || pkg == "app.expressiveclock") &&
            System.currentTimeMillis() - lastClockSync > 500
        ) {
            lastClockSync = System.currentTimeMillis()
            syncClockFromWindow()
        }
        // System panel avoidance: hide pill while volume panel / recorder
        // controls are on top. Match className AND window text with
        // normalised keywords (class names have no spaces, so the old
        // "screen recording" keyword could never match). The gate
        // auto-clears after 3s in OverlayController (root cause 2).
        if (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            val className = event.className?.toString()
            val texts = event.text?.map { it?.toString() } ?: emptyList()
            val panel = PanelGate.isPanelWindow(className, texts)
            OverlayController.setPanelAvoidance(
                panel, source = "$pkg/${className ?: "?"}"
            )
        }
    }

    private fun syncClockFromWindow() {
        val root = rootInActiveWindow ?: return
        val texts = mutableListOf<String>()
        collectTexts(root, texts, 0)
        val timeRegex = Regex("""^\d{1,2}:\d{2}(:\d{2})?$""")
        val time = texts.firstOrNull { timeRegex.matches(it.trim()) }?.trim() ?: return
        val existing = IslandState.cardOf(CardType.CLOCK) ?: return
        if (existing.timeText != time) {
            IslandState.upsertCard(existing.copy(title = time, timeText = time))
        }
    }

    private fun collectTexts(node: AccessibilityNodeInfo?, out: MutableList<String>, depth: Int) {
        if (node == null || depth > 8 || out.size > 60) return
        node.text?.toString()?.let { if (it.isNotBlank()) out.add(it) }
        for (i in 0 until node.childCount) {
            collectTexts(node.getChild(i), out, depth + 1)
        }
    }

    override fun onInterrupt() { /* no-op */ }

    override fun onUnbind(intent: Intent?): Boolean {
        DiagLog.log(DiagLog.A11Y, "onUnbind")
        if (instance === this) instance = null
        OverlayController.onAccessibilityUnbound()
        // Warn if permission revoked (user decision)
        try {
            Toast.makeText(
                this,
                "Mohnish Island: Accessibility was turned off — island may stop. Re-enable it in Settings.",
                Toast.LENGTH_LONG
            ).show()
        } catch (e: Exception) { /* ignore */ }
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        DiagLog.log(DiagLog.A11Y, "onDestroy")
        // v4.1.0 left OverlayController.accessibilityBound=true with a dead
        // context when destroy arrived without unbind; attach then kept
        // trying the dead service and silently fell back.
        if (instance === this) {
            instance = null
            OverlayController.onAccessibilityUnbound()
        }
        super.onDestroy()
    }

    companion object {
        @Volatile var instance: ExpressiveIslandAccessibilityService? = null

        fun isEnabled(context: android.content.Context): Boolean {
            val flat = android.provider.Settings.Secure.getString(
                context.contentResolver,
                android.provider.Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
            )
            return AccessibilityParse.isEnabled(
                flat, context.packageName,
                ExpressiveIslandAccessibilityService::class.java.name
            )
        }

        /** Granted in Settings AND actually connected in this process. */
        fun isBound(): Boolean = instance != null

        fun takeScreenshot(): Boolean {
            val service = instance ?: return false
            if (Build.VERSION.SDK_INT < 30) return false
            return try {
                service.takeScreenshot(
                    Display.DEFAULT_DISPLAY,
                    service.mainExecutor,
                    object : TakeScreenshotCallback {
                        override fun onSuccess(result: ScreenshotResult) {
                            try {
                                val bitmap = Bitmap.wrapHardwareBuffer(
                                    result.hardwareBuffer, result.colorSpace
                                )?.copy(Bitmap.Config.ARGB_8888, false)
                                result.hardwareBuffer.close()
                                if (bitmap != null) {
                                    val dir = File(
                                        android.os.Environment.getExternalStoragePublicDirectory(
                                            android.os.Environment.DIRECTORY_PICTURES
                                        ), "Screenshots"
                                    )
                                    dir.mkdirs()
                                    val file = File(
                                        dir,
                                        "Island_${System.currentTimeMillis()}.png"
                                    )
                                    FileOutputStream(file).use { out ->
                                        bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
                                    }
                                    android.media.MediaScannerConnection.scanFile(
                                        service, arrayOf(file.absolutePath), null, null
                                    )
                                }
                            } catch (e: Exception) { /* ignore */ }
                        }

                        override fun onFailure(errorCode: Int) { /* ignore */ }
                    }
                )
                true
            } catch (e: Exception) {
                false
            }
        }
    }
}

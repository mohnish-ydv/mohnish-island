package com.mohnish.island

import android.content.Context
import androidx.annotation.Keep

/**
 * Shizuku user service: runs at ADB level (uid 2000, shell identity).
 * Keeps Context (call control from shell identity); exec reports
 * exit code (banner reapply + self-grant proof).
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
            // Drain on a side thread with a hard cap (keep draining
            // past the cap so the child never blocks on a full pipe),
            // and never wait forever on a hung command.
            val buf = StringBuilder()
            val reader = Thread {
                try {
                    val chunk = CharArray(4096)
                    val input = process.inputStream.bufferedReader()
                    while (true) {
                        val n = input.read(chunk)
                        if (n < 0) break
                        synchronized(buf) {
                            if (buf.length < ShellOutputLogic.MAX_CHARS) {
                                buf.append(
                                    chunk, 0,
                                    minOf(
                                        n,
                                        ShellOutputLogic.MAX_CHARS -
                                            buf.length
                                    )
                                )
                            }
                        }
                    }
                } catch (e: Exception) { /* stream closed on kill */ }
            }.apply { isDaemon = true; start() }
            val finished = process.waitFor(
                ShellOutputLogic.TIMEOUT_MS,
                java.util.concurrent.TimeUnit.MILLISECONDS
            )
            if (!finished) {
                process.destroyForcibly()
                reader.join(500)
                val out = synchronized(buf) { buf.toString() }
                return "exit=124\nTIMEOUT after " +
                    "${ShellOutputLogic.TIMEOUT_MS}ms\n" +
                    ShellOutputLogic.cap(out)
            }
            reader.join(2_000)
            val out = synchronized(buf) { buf.toString() }
            "exit=${process.exitValue()}\n" + ShellOutputLogic.cap(out)
        } catch (e: Exception) {
            "exit=-1\nERROR: ${e.javaClass.simpleName}"
        }
    }

    /**
     * Privileged Telecom from shell identity (FIX426-B §2.6):
     * satisfies the privileged-caller condition for self-managed
     * calls. Attempt-and-confirm by the caller; never assumed.
     */
    @Suppress("DEPRECATION")
    override fun callControl(action: String): String {
        return try {
            val ctx = appContext ?: return "error:NoContext"
            val tm = ctx.getSystemService(
                android.telecom.TelecomManager::class.java
            ) ?: return "error:NoTelecomManager"
            when (action) {
                "answer" -> { tm.acceptRingingCall(); "ok answer" }
                "end" -> "ok end=${tm.endCall()}"
                else -> "error:UnknownAction"
            }
        } catch (e: Exception) {
            "error:${e.javaClass.simpleName}"
        }
    }

    // ---- Four-finger touch watcher (v4.2.42) ----
    // Shell uid can read the touchscreen evdev node; the app
    // process cannot. We parse ONLY slot tracking ids and
    // report the active finger COUNT — coordinates are never
    // read into state, logged, or sent across the binder.
    @Volatile private var touchThread: Thread? = null
    @Volatile private var touchStream: java.io.InputStream? = null

    override fun startTouchWatch(callback: ITouchCallback?): String {
        if (callback == null) return "error:NoCallback"
        stopTouchWatch()
        val node = findTouchNode() ?: return "error:NoTouchNode"
        val stream = try {
            java.io.FileInputStream(node)
        } catch (e: Exception) {
            return "error:Open${e.javaClass.simpleName}"
        }
        touchStream = stream
        touchThread = Thread {
            // input_event (64-bit): timeval 16B + type u16 +
            // code u16 + value s32 = 24B, little-endian.
            val buf = ByteArray(24)
            val slots = BooleanArray(16)
            var slot = 0
            var lastCount = 0
            try {
                while (true) {
                    var read = 0
                    while (read < 24) {
                        val n = stream.read(buf, read, 24 - read)
                        if (n < 0) throw java.io.EOFException()
                        read += n
                    }
                    val type = (buf[16].toInt() and 0xFF) or
                        ((buf[17].toInt() and 0xFF) shl 8)
                    val code = (buf[18].toInt() and 0xFF) or
                        ((buf[19].toInt() and 0xFF) shl 8)
                    val value = (buf[20].toInt() and 0xFF) or
                        ((buf[21].toInt() and 0xFF) shl 8) or
                        ((buf[22].toInt() and 0xFF) shl 16) or
                        (buf[23].toInt() shl 24)
                    if (type != 3) continue // EV_ABS only
                    when (code) {
                        0x2F -> slot = value.coerceIn(0, 15) // ABS_MT_SLOT
                        0x39 -> { // ABS_MT_TRACKING_ID
                            slots[slot] = value != -1
                            val count = slots.count { it }
                            if (count != lastCount) {
                                lastCount = count
                                try {
                                    callback.onFingerCount(count)
                                } catch (e: Exception) {
                                    throw java.io.EOFException()
                                }
                            }
                        }
                    }
                }
            } catch (e: Exception) {
                // Stream closed / app died: watcher ends quietly.
            } finally {
                try { stream.close() } catch (e: Exception) {}
            }
        }.apply { isDaemon = true; name = "touch-watch"; start() }
        return "ok node=$node"
    }

    override fun stopTouchWatch() {
        try { touchStream?.close() } catch (e: Exception) {}
        touchStream = null
        touchThread = null
    }

    /** Touchscreen node = input device advertising
     *  ABS_MT_TRACKING_ID (bit 0x39 in ABS bitmap). */
    private fun findTouchNode(): String? {
        return try {
            val text = java.io.File("/proc/bus/input/devices")
                .readText()
            var handlers: String? = null
            for (block in text.split("\n\n")) {
                val absLine = block.lines()
                    .firstOrNull { it.startsWith("B: ABS=") }
                    ?: continue
                val hex = absLine.removePrefix("B: ABS=").trim()
                // Bitmap words are space-separated, high word
                // first; bit 57 lives in the low 64-bit word
                // when present, else check any word pair.
                val words = hex.split(" ")
                    .mapNotNull { it.toLongOrNull(16) }
                val hasMt = words.any { w ->
                    // bit 57 within a 64-bit word, or bit
                    // 57-32=25 in a 32-bit high word pairing.
                    (w ushr 57) and 1L == 1L ||
                        (words.size > 1 && (w ushr 25) and 1L == 1L &&
                            w > 0xFFFFFFFFL)
                }
                if (!hasMt) continue
                handlers = block.lines()
                    .firstOrNull { it.startsWith("H: Handlers=") }
                val event = handlers
                    ?.split(" ")?.firstOrNull {
                        it.startsWith("event")
                    } ?: continue
                return "/dev/input/$event"
            }
            null
        } catch (e: Exception) {
            null
        }
    }

    override fun destroy() {
        System.exit(0)
    }
}

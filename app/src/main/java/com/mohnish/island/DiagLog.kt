package com.mohnish.island

import android.content.Context
import android.content.Intent
import android.util.Log
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Diagnostic log (v4.2.0). The WhatsApp-kills-all-pills bug survived every
 * build because the listener/state/accessibility paths logged nothing and
 * logcat is not available to the owner. Rolling in-app file
 * (filesDir/island-log.txt, ~512KB cap) + "Share diagnostics" in Setup.
 *
 * NEVER log message content, and never a raw sbn.key / card id: the
 * notification tag embedded in sbn.key can identify a chat (QA defect
 * 2026-12-14). Ids go through [idHash] (short SHA-256 hex) everywhere;
 * in-memory ids are unchanged. Package names, types, counts and branch
 * names only otherwise.
 */
object DiagLog {
    const val NOTIF = "MI-Notif"
    const val STATE = "MI-State"
    const val WINDOW = "MI-Window"
    const val GATE = "MI-Gate"
    const val A11Y = "MI-A11y"
    const val TORCH = "MI-Torch"
    const val SOURCE = "MI-Source"

    private const val MAX_BYTES = 512 * 1024
    private const val TRIM_TO_BYTES = 256 * 1024
    const val CORE_FILE_NAME = "island-log.txt"
    const val UI_FILE_NAME = "island-log-ui.txt"
    private val lock = Any()
    @Volatile private var coreFile: File? = null
    @Volatile private var uiFile: File? = null

    /** Pure: which file a process writes (unit-tested, v4.2.16). */
    fun fileNameFor(isCore: Boolean): String =
        if (isCore) CORE_FILE_NAME else UI_FILE_NAME
    // SimpleDateFormat is not thread-safe; one per calling thread.
    private val timeFormat = ThreadLocal.withInitial {
        SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.US)
    }
    // File writes run on a single daemon thread (bounded queue,
    // oldest dropped under flood) so log() never does disk I/O on
    // the main / listener thread. Order is preserved.
    private val writer = ThreadPoolExecutor(
        1, 1, 0L, TimeUnit.MILLISECONDS,
        ArrayBlockingQueue(512),
        { r -> Thread(r, "island-diaglog").apply { isDaemon = true } },
        ThreadPoolExecutor.DiscardOldestPolicy()
    )

    /** Short SHA-256 hex (12 chars) of an id/key for logs. Deterministic
     *  so the same card correlates across lines; raw value never emitted. */
    fun idHash(id: String?): String {
        if (id == null) return "null"
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(id.toByteArray(Charsets.UTF_8))
        return digest.take(6).joinToString("") { "%02x".format(it) }
    }

    /** `id=<hash>` field, the only form a card id may take in a log line. */
    fun idField(id: String?): String = "id=${idHash(id)}"

    /** Hashed id list, e.g. `[a1b2c3d4e5f6, ...]`; never raw ids. */
    fun idsHash(ids: Collection<String>): String =
        ids.joinToString(", ", "[", "]") { idHash(it) }

    fun init(context: Context) {
        if (coreFile == null || uiFile == null) synchronized(lock) {
            val dir = context.applicationContext.filesDir
            if (coreFile == null) coreFile = File(dir, CORE_FILE_NAME)
            if (uiFile == null) uiFile = File(dir, UI_FILE_NAME)
        }
    }

    private fun appendTrimmed(f: File, line: String, tag: String) {
        try {
            f.appendText(line)
            if (f.length() > MAX_BYTES) {
                val text = f.readText()
                f.writeText(text.takeLast(TRIM_TO_BYTES))
            }
        } catch (e: Exception) {
            Log.w(tag, "diag log write failed: " +
                e.javaClass.simpleName)
        }
    }

    fun log(tag: String, message: String) {
        val capped = if (message.length > 4_000) {
            message.take(4_000) + "[truncated]"
        } else message
        Log.i(tag, capped)
        // v4.2.16: every process logs to a file, but never the
        // same one — core writes island-log.txt, non-core (:ui
        // and any other) writes island-log-ui.txt. Before this,
        // :ui failures (e.g. a blocked core FGS start) were
        // invisible in shared diagnostics. Non-core appends are
        // synchronous under the lock so the line survives an
        // immediate process kill (Recents swipe); core keeps the
        // async writer so listener/main threads never do disk I/O.
        val isCore = ProcessGuard.isCoreProcess()
        val f = (if (isCore) coreFile else uiFile) ?: return
        val line = "${timeFormat.get()!!.format(Date())} $tag $capped\n"
        try {
            if (isCore) {
                writer.execute {
                    synchronized(lock) { appendTrimmed(f, line, tag) }
                }
            } else {
                synchronized(lock) { appendTrimmed(f, line, tag) }
            }
        } catch (t: Throwable) {
            // Logging must never become the crash.
        }
    }

    private fun readTail(f: File?, maxLines: Int): String {
        if (f == null) return "(diagnostic log not initialised)"
        synchronized(lock) {
            return try {
                if (!f.exists()) "(diagnostic log is empty)"
                else f.readLines().takeLast(maxLines).joinToString("\n")
            } catch (e: Exception) {
                "(diagnostic log unreadable: ${e.javaClass.simpleName})"
            }
        }
    }

    fun coreTail(maxLines: Int = 200): String {
        // Flush barrier: wait (bounded) for queued core writes so
        // the shared tail includes the most recent lines.
        try {
            writer.submit { }.get(400, TimeUnit.MILLISECONDS)
        } catch (t: Throwable) { /* read what is on disk */ }
        return readTail(coreFile, maxLines)
    }

    fun uiTail(maxLines: Int = 200): String =
        readTail(uiFile, maxLines)

    fun tail(maxLines: Int = 200): String = coreTail(maxLines)

    /** Share sheet with the log tail as text (no message content in it).
     *  [diagnostic] lets the :ui process pass the core snapshot's
     *  overlay diagnostic instead of reading core singletons. */
    fun share(context: Context, diagnostic: String? = null) {
        init(context)
        val body = buildString {
            append("Mohnish Island diagnostics\n")
            append(
                diagnostic ?: OverlayController.diagnostic(context)
            ).append("\n\n")
            // v4.2.16: merge both process logs, labelled, so a
            // dead core still shows what :ui attempted.
            append("--- UI process log ($UI_FILE_NAME) ---\n")
            append(uiTail(150)).append("\n\n")
            append("--- Core process log ($CORE_FILE_NAME) ---\n")
            append(coreTail(300))
        }
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, "Mohnish Island diagnostics")
            putExtra(Intent.EXTRA_TEXT, body.take(60_000))
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        try {
            context.startActivity(
                Intent.createChooser(intent, "Share diagnostics")
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        } catch (e: Exception) {
            Log.w(WINDOW, "share diagnostics failed: " +
                e.javaClass.simpleName)
        }
    }
}

/**
 * Launch crash guard (v4.2.7): startup anchors must never
 * crash-loop the app. A failing anchor is logged and skipped
 * (safe mode for that anchor only) and startup continues, so
 * the app still opens. This is armour around anchors, NOT a
 * substitute for fixing root causes — the v4.2.6 Shizuku hook
 * recursion is fixed in BinderHookRegistry itself.
 */
object LaunchGuard {
    fun run(anchor: String, block: () -> Unit) {
        try {
            block()
        } catch (t: Throwable) {
            try {
                DiagLog.log(
                    DiagLog.WINDOW,
                    "launchGuard anchor=$anchor FAILED " +
                        "${t.javaClass.simpleName} " +
                        "(anchor skipped, safe mode, app continues)"
                )
            } catch (ignored: Throwable) {
                // Logging must never become the crash.
            }
        }
    }
}

/**
 * Listener/callback armour: a Throwable in any system callback
 * (notification, a11y, torch, media, call, receiver) degrades to
 * "that event is dropped" + a class-only log line, never process
 * death. Exception messages are never logged (may embed content).
 */
inline fun safeCallback(name: String, block: () -> Unit) {
    try {
        block()
    } catch (t: Throwable) {
        try {
            DiagLog.log(
                DiagLog.STATE,
                "callback FAILED name=$name ${t.javaClass.simpleName}"
            )
        } catch (ignored: Throwable) { /* never crash in armour */ }
    }
}

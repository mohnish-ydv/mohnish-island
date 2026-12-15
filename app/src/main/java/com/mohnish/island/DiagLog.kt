package com.mohnish.island

import android.content.Context
import android.content.Intent
import android.util.Log
import java.io.File
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Diagnostic log (v4.2.0). The WhatsApp-kills-all-pills bug survived every
 * build because the listener/state/accessibility paths logged nothing and
 * logcat is not available to the user. Rolling in-app file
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
    private val lock = Any()
    @Volatile private var file: File? = null
    private val timeFormat = SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.US)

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
        if (file == null) {
            file = File(context.applicationContext.filesDir, "island-log.txt")
        }
    }

    fun log(tag: String, message: String) {
        Log.i(tag, message)
        val f = file ?: return
        synchronized(lock) {
            try {
                f.appendText(
                    "${timeFormat.format(Date())} $tag $message\n"
                )
                if (f.length() > MAX_BYTES) {
                    val text = f.readText()
                    f.writeText(text.takeLast(TRIM_TO_BYTES))
                }
            } catch (e: Exception) {
                Log.w(tag, "diag log write failed", e)
            }
        }
    }

    fun tail(maxLines: Int = 200): String {
        val f = file ?: return "(diagnostic log not initialised)"
        synchronized(lock) {
            return try {
                if (!f.exists()) "(diagnostic log is empty)"
                else f.readLines().takeLast(maxLines).joinToString("\n")
            } catch (e: Exception) {
                "(diagnostic log unreadable: ${e.message})"
            }
        }
    }

    /** Share sheet with the log tail as text (no message content in it). */
    fun share(context: Context) {
        init(context)
        val body = buildString {
            append("Mohnish Island diagnostics\n")
            append(OverlayController.diagnostic(context)).append("\n\n")
            append(tail(300))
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
            Log.w(WINDOW, "share diagnostics failed", e)
        }
    }
}

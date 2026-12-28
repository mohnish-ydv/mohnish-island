package com.mohnish.island

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.OpenableColumns
import java.io.File

/** Download ETA tracker: per-card percent velocity. */
object DownloadEtaTracker {
    private data class Entry(
        var sample: DownloadEtaLogic.Sample,
        var velocity: Double?
    )
    private val entries = mutableMapOf<String, Entry>()

    @Synchronized
    fun etaSeconds(cardId: String, percent: Int): Long? {
        if (percent !in 0..99) {
            entries.remove(cardId)
            return null
        }
        val now = SystemClock.elapsedRealtime()
        val next = DownloadEtaLogic.Sample(percent, now)
        val e = entries[cardId]
        if (e == null) {
            entries[cardId] = Entry(next, null)
            return null
        }
        if (percent != e.sample.percent ||
            now - e.sample.atMs >= 2_000
        ) {
            e.velocity = DownloadEtaLogic.velocity(
                e.sample, e.velocity, next
            )
            e.sample = next
        }
        if (entries.size > 24) entries.clear()
        return DownloadEtaLogic.etaSeconds(percent, e.velocity)
    }
}

/**
 * Promoted Live Update mirror (v4.2.42, opt-in, default
 * OFF): posts our own Android 16 ProgressStyle Live Update
 * for the top download/timer/pomodoro/countdown so the
 * lock screen + status-bar chip show it too. Never mirrors
 * another app's already-promoted update. Polls state 1/s
 * only while enabled; reposts only on visible change.
 */
object LiveMirror {
    private const val CHANNEL = "live_mirror"
    private const val NOTIF_ID = 4242
    private val handler = Handler(Looper.getMainLooper())
    private var running = false
    private var lastAtMs = 0L
    private var lastKey = ""
    private var appContext: Context? = null

    fun start(context: Context) {
        appContext = context.applicationContext
        refresh()
    }

    fun refresh() {
        val app = appContext ?: return
        val want = Prefs.liveUpdateMirror &&
            Prefs.masterEnabled &&
            !Prefs.safeMode &&
            Build.VERSION.SDK_INT >= 36
        if (want && !running) {
            running = true
            handler.post(tick)
            DiagLog.log(DiagLog.SOURCE, "liveMirror on")
        } else if (!want && running) {
            running = false
            handler.removeCallbacks(tick)
            cancel(app)
            DiagLog.log(DiagLog.SOURCE, "liveMirror off")
        } else if (!want) {
            cancel(app)
        }
    }

    private val tick = object : Runnable {
        override fun run() {
            if (!running) return
            // Throwable (not just Exception) + finally
            // repost (v446 P0-4): an Error must not leave
            // running=true with a dead tick chain.
            try {
                sync()
            } catch (t: Throwable) {
                try {
                    DiagLog.log(
                        DiagLog.SOURCE,
                        "liveMirror sync ${t.javaClass.simpleName}"
                    )
                } catch (ignored: Throwable) { }
            } finally {
                if (running) handler.postDelayed(this, 1_000)
            }
        }
    }

    private fun sync() {
        val app = appContext ?: return
        val state = IslandState.state.value
        val card = state.cards.firstOrNull {
            LiveMirrorLogic.mirrorable(it.type.key, it.percent) &&
                !it.isPreview
        }
        if (card == null || !state.masterEnabled) {
            if (lastKey.isNotEmpty()) {
                cancel(app)
                lastKey = ""
            }
            return
        }
        val timeText = card.timeText.ifBlank {
            card.extra["pillText"] ?: ""
        }
        val short = LiveMirrorLogic.shortText(
            card.type.key, card.percent, timeText
        )
        val key = "${card.id}|${card.percent}|$short"
        val now = SystemClock.elapsedRealtime()
        if (!LiveMirrorLogic.shouldPost(
                lastAtMs, lastKey, now, key
            ) && lastKey.isNotEmpty()
        ) return
        lastAtMs = now
        lastKey = key
        post(app, card, short)
    }

    private fun post(app: Context, card: CardData, short: String) {
        if (Build.VERSION.SDK_INT < 36) return
        val nm = app.getSystemService(NotificationManager::class.java)
            ?: return
        if (!nm.areNotificationsEnabled()) return
        // No promotion available (36.0 / user disabled /
        // ColorOS Live Alerts off): a plain duplicate ongoing
        // entry is worse than nothing — don't post.
        if (!nm.canPostPromotedNotifications()) {
            DiagLog.log(
                DiagLog.SOURCE,
                "liveMirror canPostPromoted=false, skipped"
            )
            return
        }
        nm.createNotificationChannel(
            NotificationChannel(
                CHANNEL, "Live activities",
                NotificationManager.IMPORTANCE_LOW
            ).apply { setShowBadge(false) }
        )
        val open = PendingIntent.getActivity(
            app, 0,
            Intent(app, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE
        )
        val style = Notification.ProgressStyle()
            .setStyledByProgress(true)
        if (card.type == CardType.PROGRESS &&
            card.percent in 0..99
        ) {
            style.setProgress(card.percent)
            style.addProgressSegment(
                Notification.ProgressStyle.Segment(100)
                    .setColor(0xFF37A8FE.toInt())
            )
        } else {
            style.setProgressIndeterminate(true)
        }
        val builder = Notification.Builder(app, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(card.title.ifBlank { "Mohnish Island" })
            .setContentText(
                card.subtitle.ifBlank { short }
            )
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setContentIntent(open)
            .setStyle(style)
            .setShortCriticalText(short)
            .setColor(0xFF37A8FE.toInt())
        card.iconBitmap?.let {
            builder.setLargeIcon(
                Icon.createWithBitmap(it)
            )
        }
        // Promotion is criteria-based on Android 16
        // (ongoing + ProgressStyle + short critical text);
        // the extra is the androidx-compatible request flag.
        builder.addExtras(Bundle().apply {
            putBoolean("android.requestPromotedOngoing", true)
        })
        try {
            nm.notify(NOTIF_ID, builder.build())
        } catch (e: Exception) {
            DiagLog.log(
                DiagLog.SOURCE,
                "liveMirror post ${e.javaClass.simpleName}"
            )
        }
    }

    private fun cancel(app: Context) {
        try {
            app.getSystemService(NotificationManager::class.java)
                ?.cancel(NOTIF_ID)
        } catch (e: Exception) { /* silent */ }
    }
}

/**
 * Share-to-island shelf (v4.2.42): transparent trampoline.
 * Text/link -> Storage + pin; image/file -> copied into our
 * shared folder + Storage. Feedback is the island saved
 * pill; no sheet, no flash. Toggle off = still saves
 * (user explicitly chose us in the share sheet) — the
 * toggle only controls pinning.
 */
class ShareActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Prefs.init(applicationContext)
        val intent = intent
        Thread {
            val saved = try {
                handle(intent)
            } catch (e: Exception) {
                DiagLog.log(
                    DiagLog.SOURCE,
                    "shareShelf ${e.javaClass.simpleName}"
                )
                0
            }
            runOnUiThread {
                if (saved > 0) {
                    Actions.haptic(applicationContext)
                    IslandState.upsertCard(
                        CardData(
                            type = CardType.COUNTDOWN,
                            id = "share_saved",
                            title = if (saved == 1) {
                                "Saved to island"
                            } else {
                                "$saved saved to island"
                            },
                            subtitle = "Storage",
                            accent = androidx.compose.ui.graphics
                                .Color(0xFF30D158),
                            extra = mapOf("pillText" to "Saved"),
                            isOngoing = false
                        )
                    )
                    OverlayController.refreshVisibility()
                    Handler(Looper.getMainLooper()).postDelayed({
                        IslandState.removeCard("share_saved")
                    }, 4_000)
                }
                finish()
            }
        }.apply { isDaemon = true; start() }
    }

    private fun handle(intent: Intent): Int {
        val mime = intent.type
        val subject = intent.getStringExtra(Intent.EXTRA_SUBJECT)
        val text = intent.getStringExtra(Intent.EXTRA_TEXT)
        var saved = 0
        val uris = mutableListOf<Uri>()
        @Suppress("DEPRECATION")
        (intent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM))
            ?.let { uris += it }
        @Suppress("DEPRECATION")
        intent.getParcelableArrayListExtra<Uri>(
            Intent.EXTRA_STREAM
        )?.let { uris += it }
        for (uri in uris.distinct()) {
            if (saveUri(uri, mime, subject)) saved++
        }
        if (saved == 0 && !text.isNullOrBlank()) {
            val kind = ShareShelfLogic.kindFor(mime, text)
            val title = ShareShelfLogic.titleFor(
                subject, text, null
            )
            ToolboxHub.saveToStorage(kind, title, text.trim())
            if (Prefs.shareShelf &&
                ShareShelfLogic.shouldPin(kind)
            ) {
                Prefs.pinHistory = PinHistoryLogic.added(
                    Prefs.pinHistory, text.trim()
                )
            }
            saved = 1
        }
        DiagLog.log(
            DiagLog.SOURCE,
            "shareShelf saved=$saved mime=${mime ?: "none"}"
        )
        return saved
    }

    private fun saveUri(
        uri: Uri, mime: String?, subject: String?
    ): Boolean {
        val resolver = contentResolver
        val realMime = mime ?: resolver.getType(uri)
        var name: String? = null
        try {
            resolver.query(
                uri, arrayOf(OpenableColumns.DISPLAY_NAME),
                null, null, null
            )?.use { c ->
                if (c.moveToFirst()) name = c.getString(0)
            }
        } catch (e: Exception) { /* name optional */ }
        val ext = name?.substringAfterLast('.', "")
            ?.takeIf { it.length in 1..5 }
            ?: when {
                realMime?.startsWith("image/") == true -> "jpg"
                realMime == "application/pdf" -> "pdf"
                else -> "bin"
            }
        val dir = File(
            getExternalFilesDir(null) ?: filesDir, "shared"
        ).apply { mkdirs() }
        val file = File(
            dir,
            "shared_${System.currentTimeMillis()}.$ext"
        )
        val input = resolver.openInputStream(uri) ?: return false
        var bytes = 0L
        input.use { ins ->
            file.outputStream().use { out ->
                val buf = ByteArray(64 * 1024)
                while (true) {
                    val n = ins.read(buf)
                    if (n < 0) break
                    bytes += n
                    if (bytes > 200_000_000L) {
                        file.delete()
                        return false
                    }
                    out.write(buf, 0, n)
                }
            }
        }
        if (bytes == 0L) {
            file.delete()
            return false
        }
        val kind = ShareShelfLogic.kindFor(realMime, null)
        val title = ShareShelfLogic.titleFor(subject, null, name)
        ToolboxHub.saveToStorage(
            kind, title, Uri.fromFile(file).toString()
        )
        return true
    }
}

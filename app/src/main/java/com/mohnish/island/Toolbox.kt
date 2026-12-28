package com.mohnish.island

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color as AndroidColor
import android.graphics.Matrix
import android.graphics.pdf.PdfRenderer
import android.media.ExifInterface
import android.net.Uri
import android.os.Build
import android.os.ParcelFileDescriptor
import android.provider.CalendarContract
import android.provider.MediaStore
import android.util.LruCache
import android.widget.Toast
import androidx.core.content.FileProvider
import java.io.File
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

// v4.2.31 idle toolbox + countdown/calendar.
// Behaviour inspired by category research; original code.

object ToolboxLogic {
    data class Tool(val key: String, val label: String)

    val CATALOG = listOf(
        Tool("qr", "Scan code"),
        Tool("doc", "Scan document"),
        Tool("my_qr", "QR"),
        Tool("sense_scan", "Screen Sense"),
        Tool("storage", "Storage"),
        Tool("scheduled_pins", "Scheduled pins"),
        Tool("torch", "Flashlight"),
        Tool("timer", "Timer"),
        Tool("stopwatch", "Stopwatch"),
        Tool("pomodoro", "Pomodoro"),
        Tool("countdown", "Countdown"),
        Tool("draw", "Draw"),
        Tool("pin_note", "Notes"),
        Tool("internet", "Internet"),
        Tool("volume", "Volume"),
        Tool("dnd", "DND"),
        Tool("brightness", "Brightness"),
        Tool("assistant", "Assistant"),
        Tool("cricket", "Gully Cricket"),
        Tool(DecisionHelper.TILE_KEY, DecisionHelper.TILE_LABEL)
    )
    // Owner reference order (video 2026-12-18), 6 per page.
    val DEFAULT = listOf(
        "qr", "doc", "my_qr", "sense_scan", "storage",
        "torch", "timer",
        "stopwatch", "pomodoro", "pin_note", "internet",
        "volume", "dnd", "countdown", "draw",
        "scheduled_pins",
        // Owner rule (v4.2.78): new Toolbox features are
        // ADDED by default; user can edit/remove them.
        "cricket", "decide"
    )

    /** New-feature tiles that must appear in existing
     *  layouts once (owner rule). Append future tiles
     *  here AND to [DEFAULT]; [migrateNewTiles] adds each
     *  exactly once per install (seen stamp), never
     *  duplicates, and a later user removal sticks. */
    val DEFAULT_ADDED_TILES = listOf("cricket", "decide")

    /**
     * One-time add of [DEFAULT_ADDED_TILES] to an existing
     * layout. [seen] = tiles already offered to this
     * install. Returns (layout, newSeen). Rules:
     *  - unseen tile missing from layout -> appended once
     *  - unseen tile already present -> just stamped
     *  - seen tile absent (user removed it) -> stays absent
     *  - empty layout (remove-all choice) -> untouched,
     *    but stamped so it is never resurrected later
     *  - order of existing tiles never changes
     */
    fun migrateNewTiles(
        current: List<String>,
        seen: Set<String>
    ): Pair<List<String>, Set<String>> {
        val unseen = DEFAULT_ADDED_TILES.filter { it !in seen }
        if (unseen.isEmpty()) return current to seen
        val newSeen = seen + unseen
        if (current.isEmpty()) return current to newSeen
        val additions = unseen.filter { it !in current }
        return (current + additions).distinct() to newSeen
    }

    /** Tiles the owner removed; stored/restored layouts
     *  drop them silently on parse (never re-addable:
     *  they are out of CATALOG and the add-sheet groups). */
    val REMOVED = setOf(
        "scans", "screenshot", "copy_otp", "play_pause",
        "inbox", "sound", "screen_sense")

    fun parse(stored: String): List<String> {
        val list = stored.split(",").map { it.trim() }
            // v4.2.38: old Timer 1m/5m tiles migrate to
            // the single Timer tile (wheel HUD).
            .map {
                if (it == "timer1" || it == "timer5") {
                    "timer"
                } else it
            }
            .filter { it.isNotBlank() && it !in REMOVED }
            .distinct()
        // Empty is a real choice (remove-all stays empty);
        // Prefs supplies DEFAULT only when never set.
        return list
    }

    fun label(key: String, appLabel: (String) -> String): String =
        CATALOG.firstOrNull { it.key == key }?.label
            ?: if (key.startsWith("app:")) {
                appLabel(key.removePrefix("app:"))
            } else key

    /**
     * Live tile state (torch / DND) only changes
     * under the user for these tools; the grid tick that
     * re-reads it runs only when one is on the visible
     * page (smoothness: no 600ms recompose otherwise).
     */
    fun needsLiveTick(visibleTools: List<String>): Boolean =
        visibleTools.any {
            it == "torch" || it == "dnd"
        }

    /** Move one step for reorder UI. */
    fun moved(list: List<String>, key: String, dir: Int): List<String> {
        val i = list.indexOf(key)
        val j = i + dir
        if (i < 0 || j !in list.indices) return list
        val copy = list.toMutableList()
        copy[i] = copy[j]; copy[j] = key
        return copy
    }
}

/**
 * Saved pins (v4.2.32): newest first, deduped, capped.
 * Local only — never in settings backup (private notes).
 * Pure encode/decode so it is unit-testable.
 */
object PinHistoryLogic {
    const val MAX = 30
    const val MAX_CHARS = 120

    fun clean(text: String): String =
        text.trim().take(MAX_CHARS)

    fun added(
        list: List<String>, text: String, max: Int = MAX
    ): List<String> {
        val clean = clean(text)
        if (clean.isBlank()) return list
        return (listOf(clean) + list.filter { it != clean })
            .take(max)
    }

    fun removed(list: List<String>, text: String): List<String> =
        list.filter { it != text }

    fun encode(list: List<String>): String =
        list.joinToString("\n") {
            it.replace("\\", "\\\\")
                .replace("\n", "\\n")
                .replace("\r", "\\r")
        }

    fun decode(
        stored: String, max: Int = MAX
    ): List<String> {
        if (stored.isBlank()) return emptyList()
        return stored.split("\n").map { line ->
            val out = StringBuilder()
            var i = 0
            while (i < line.length) {
                if (line[i] == '\\' && i + 1 < line.length) {
                    when (line[i + 1]) {
                        'n' -> out.append('\n')
                        'r' -> out.append('\r')
                        else -> out.append(line[i + 1])
                    }
                    i += 2
                } else {
                    out.append(line[i]); i++
                }
            }
            out.toString()
        }.filter { it.isNotBlank() }.distinct().take(max)
    }
}

/**
 * Pin Bin (v4.2.33): deleting a pin is never final.
 * Delete/clear move pins here; only an explicit
 * "Delete forever" / "Empty bin" in the Bin destroys
 * them. Pure transitions on (history, bin) pairs so the
 * HUD, Settings and Undo all share one behaviour.
 * Local only, never in settings backup (Prefs.pinBin).
 */
object PinBinLogic {
    const val MAX = 60

    /** One pin history -> bin. No-op if not in history. */
    fun deleted(
        history: List<String>, bin: List<String>, text: String
    ): Pair<List<String>, List<String>> {
        if (text !in history) return history to bin
        return PinHistoryLogic.removed(history, text) to
            PinHistoryLogic.added(bin, text, MAX)
    }

    /** Clear-all -> bin (newest pins stay newest in bin). */
    fun cleared(
        history: List<String>, bin: List<String>
    ): Pair<List<String>, List<String>> =
        emptyList<String>() to
            (history + bin.filter { it !in history }).take(MAX)

    /** Bin -> history (front, deduped). No-op if absent. */
    fun restored(
        history: List<String>, bin: List<String>, text: String
    ): Pair<List<String>, List<String>> {
        if (text !in bin) return history to bin
        return PinHistoryLogic.added(history, text) to
            PinHistoryLogic.removed(bin, text)
    }

    fun deletedForever(
        bin: List<String>, text: String
    ): List<String> = PinHistoryLogic.removed(bin, text)
}

/**
 * Scan list/viewer decisions (v4.2.33), pure + testable.
 * One doc scan is saved as several files (gallery JPG +
 * Documents JPG + PDF, same stem); the HUD shows ONE row
 * per stem, so delete/restore always cover every copy.
 */
object ScanLogic {
    enum class Kind { PDF, IMAGE, OTHER }

    fun kind(name: String): Kind =
        when (name.substringAfterLast('.', "").lowercase()) {
            "pdf" -> Kind.PDF
            "jpg", "jpeg", "png", "webp", "heic", "heif" ->
                Kind.IMAGE
            else -> Kind.OTHER
        }

    fun isPdf(name: String): Boolean = kind(name) == Kind.PDF

    /** Group key: file name without extension. */
    fun stem(name: String): String =
        name.substringBeforeLast('.', name).lowercase()

    /** "Scan_20261218_180457.pdf" -> "Scan"; other names
     *  keep their words, underscores become spaces. */
    fun displayTitle(name: String): String {
        val base = name.substringBeforeLast('.', name)
        val pretty = base
            .replace(Regex("_\\d{8}_\\d{6}(_\\d+)?$"), "")
            .replace('_', ' ').trim()
        return pretty.ifBlank { "Scan" }
    }

    /** Power-of-two sample so neither side exceeds ~2x
     *  [maxDim] after decode (thumbnail/viewer memory). */
    fun sampleSize(
        width: Int, height: Int, maxDim: Int
    ): Int {
        if (width <= 0 || height <= 0 || maxDim <= 0) return 1
        var sample = 1
        while (maxOf(width, height) / (sample * 2) >= maxDim) {
            sample *= 2
        }
        return sample
    }

    fun clampPage(page: Int, pageCount: Int): Int =
        if (pageCount <= 0) 0
        else page.coerceIn(0, pageCount - 1)

    fun clampZoom(zoom: Float): Float =
        if (zoom.isNaN()) 1f else zoom.coerceIn(1f, 5f)

    /** Pan limit (px) for [zoom] in a [sizePx] viewport:
     *  content may move at most half the overflow. */
    fun clampPan(panPx: Float, zoom: Float, sizePx: Float): Float {
        if (panPx.isNaN() || sizePx <= 0f) return 0f
        val limit = sizePx * (clampZoom(zoom) - 1f) / 2f
        return panPx.coerceIn(-limit, limit)
    }

    /** Primary copy to open: PDF first (all pages), then
     *  the newest image. Thumbnail: image first (cheap),
     *  PDF first page only when no image copy exists. */
    fun <T> primary(
        items: List<T>, name: (T) -> String,
        modifiedMs: (T) -> Long
    ): T? = items.filter { isPdf(name(it)) }
        .maxByOrNull(modifiedMs)
        ?: items.maxByOrNull(modifiedMs)

    /** URIs of only the PDF copies, or only the image
     *  copies, of one scan. A doc scan's JPG and PDF are
     *  separate Storage files: deleting one must never
     *  delete the other. */
    fun copyUris(
        copies: List<Pair<String, String>>, pdf: Boolean
    ): List<String> = copies
        .filter { isPdf(it.first) == pdf }
        .map { it.second }

    /** Duplicate copies of one scan (same stem): older
     *  builds saved Gallery JPG + Documents JPG + PDF, so
     *  Storage showed 2 Photo rows + 1 PDF. Keep the
     *  newest image and newest PDF; return the extra
     *  URIs safe to delete (another copy of the same
     *  kind + stem always remains). */
    fun <T> duplicateUris(
        items: List<T>, name: (T) -> String,
        uri: (T) -> String, modifiedMs: (T) -> Long
    ): List<String> {
        val out = mutableListOf<String>()
        items.groupBy { stem(name(it)) }.values
            .forEach { copies ->
                listOf(true, false).forEach { pdf ->
                    val same = copies.filter {
                        isPdf(name(it)) == pdf }
                        .sortedByDescending(modifiedMs)
                    out += same.drop(1).map(uri)
                }
            }
        return out
    }

    /** Copies capped at one image + one PDF per stem
     *  for display, even before file cleanup runs. */
    fun <T> cappedCopies(
        copies: List<T>, name: (T) -> String,
        modifiedMs: (T) -> Long
    ): List<T> {
        val keep = mutableListOf<T>()
        listOf(false, true).forEach { pdf ->
            copies.filter { isPdf(name(it)) == pdf }
                .maxByOrNull(modifiedMs)?.let { keep += it }
        }
        return keep.ifEmpty { copies }
    }

    fun <T> thumbnailSource(
        items: List<T>, name: (T) -> String,
        modifiedMs: (T) -> Long
    ): T? = items.filter { kind(name(it)) == Kind.IMAGE }
        .maxByOrNull(modifiedMs)
        ?: primary(items, name, modifiedMs)
}

/**
 * Scan Bin (v4.2.33): deleting a scan only records its
 * URIs here — the files stay put, so restore is instant
 * and accidental deletes lose nothing. "Delete forever"
 * is the only path that removes the underlying files.
 * Local only, never in settings backup (Prefs.scanBin).
 */
object ScanBinLogic {
    const val MAX = 100

    data class Entry(
        val name: String,
        val uri: String,
        val modifiedMs: Long,
        val deletedMs: Long
    )

    fun added(
        bin: List<Entry>, entries: List<Entry>
    ): List<Entry> {
        val fresh = entries.filter {
            it.uri.isNotBlank() &&
                bin.none { b -> b.uri == it.uri }
        }
        return (fresh + bin).take(MAX)
    }

    fun removed(bin: List<Entry>, uris: Collection<String>):
        List<Entry> = bin.filter { it.uri !in uris }

    fun binnedUris(bin: List<Entry>): Set<String> =
        bin.map { it.uri }.toSet()

    /** Scans still visible = not in the bin. */
    fun <T> visible(
        items: List<T>, bin: List<Entry>, uri: (T) -> String
    ): List<T> {
        val hidden = binnedUris(bin)
        return items.filter { uri(it) !in hidden }
    }

    private fun esc(s: String): String = s
        .replace("\\", "\\\\").replace("\t", "\\t")
        .replace("\n", "\\n").replace("\r", "\\r")

    private fun unesc(s: String): String {
        val out = StringBuilder()
        var i = 0
        while (i < s.length) {
            if (s[i] == '\\' && i + 1 < s.length) {
                when (s[i + 1]) {
                    't' -> out.append('\t')
                    'n' -> out.append('\n')
                    'r' -> out.append('\r')
                    else -> out.append(s[i + 1])
                }
                i += 2
            } else {
                out.append(s[i]); i++
            }
        }
        return out.toString()
    }

    fun encode(bin: List<Entry>): String =
        bin.joinToString("\n") {
            listOf(
                esc(it.name), esc(it.uri),
                it.modifiedMs.toString(),
                it.deletedMs.toString()
            ).joinToString("\t")
        }

    /** Malformed lines are skipped, never crash the HUD. */
    fun decode(stored: String): List<Entry> {
        if (stored.isBlank()) return emptyList()
        return stored.split("\n").mapNotNull { line ->
            val parts = line.split("\t")
            if (parts.size != 4) return@mapNotNull null
            val uri = unesc(parts[1])
            if (uri.isBlank()) return@mapNotNull null
            Entry(
                unesc(parts[0]), uri,
                parts[2].toLongOrNull() ?: 0L,
                parts[3].toLongOrNull() ?: 0L
            )
        }.distinctBy { it.uri }.take(MAX)
    }
}

/**
 * Persisted scan index: the raw (name, uri, modified)
 * copies behind Storage/Scans, cached in Prefs so both
 * surfaces render instantly from the last known list and
 * only refresh in the background (stale-while-revalidate).
 * A fresh index skips the disk/MediaStore scan entirely.
 * Local only, never in settings backup (Prefs.scanIndex).
 * Pure encode/decode/freshness so it is unit-testable.
 */
object ScanIndexLogic {
    data class Entry(
        val name: String, val uri: String,
        val modifiedMs: Long
    )

    const val MAX = 200
    /** Younger than this: opening Storage does no scan. */
    const val FRESH_MS = 60_000L
    /** A scan older than this is treated as hung: the
     *  loading flag clears even if its thread never
     *  returns (a late result may still publish). */
    const val WATCHDOG_MS = 15_000L

    fun isFresh(indexedAtMs: Long, nowMs: Long): Boolean {
        val age = nowMs - indexedAtMs
        return indexedAtMs > 0L && age in 0 until FRESH_MS
    }

    /** Partial-refresh merge: fresh copies win, cached
     *  copies not seen yet stay (no flicker/disappear
     *  while the slower MediaStore phase is still out). */
    fun merged(
        cached: List<Entry>, fresh: List<Entry>
    ): List<Entry> {
        val freshUris = fresh.map { it.uri }.toSet()
        return (fresh + cached.filter { it.uri !in freshUris })
            .distinctBy { it.uri }
            .sortedByDescending { it.modifiedMs }
            .take(MAX)
    }

    private fun esc(s: String): String = s
        .replace("\\", "\\\\").replace("\t", "\\t")
        .replace("\n", "\\n").replace("\r", "\\r")

    private fun unesc(s: String): String {
        val out = StringBuilder()
        var i = 0
        while (i < s.length) {
            if (s[i] == '\\' && i + 1 < s.length) {
                when (s[i + 1]) {
                    't' -> out.append('\t')
                    'n' -> out.append('\n')
                    'r' -> out.append('\r')
                    else -> out.append(s[i + 1])
                }
                i += 2
            } else {
                out.append(s[i]); i++
            }
        }
        return out.toString()
    }

    fun encode(index: List<Entry>): String =
        index.take(MAX).joinToString("\n") {
            listOf(
                esc(it.name), esc(it.uri),
                it.modifiedMs.toString()
            ).joinToString("\t")
        }

    /** Malformed lines are skipped, never crash Storage. */
    fun decode(stored: String): List<Entry> {
        if (stored.isBlank()) return emptyList()
        return stored.split("\n").mapNotNull { line ->
            val parts = line.split("\t")
            if (parts.size != 3) return@mapNotNull null
            val uri = unesc(parts[1])
            if (uri.isBlank()) return@mapNotNull null
            Entry(
                unesc(parts[0]), uri,
                parts[2].toLongOrNull() ?: 0L
            )
        }.distinctBy { it.uri }.take(MAX)
    }
}

/**
 * HUD sizing (v4.2.32): pin/scans open as a tall HUD over
 * the app (~55% of screen height), morphing from the
 * toolbox grid instead of redirecting anywhere.
 */
object HudLogic {
    const val FRACTION = 0.55f
    fun heightDp(screenHeightDp: Float): Int =
        (screenHeightDp * FRACTION).toInt().coerceIn(340, 620)
    fun isHudMode(mode: String?): Boolean =
        mode == "pin_entry" || mode == "scans" ||
            mode == "storage" || mode == "pomodoro" ||
            mode == "countdown" || mode == "timer" ||
            mode == "draw" || mode == "scheduled_pins" ||
            mode == "cricket" || mode == "decide"

    /** Content-sized HUD heights: Pomodoro/Timer hug
     *  their content (no dead space under Start/Play);
     *  list HUDs keep the tall ~55% sheet. */
    fun heightForMode(
        mode: String?, screenHeightDp: Float
    ): Int = when (mode) {
        "pomodoro" -> POMODORO_DP
        "timer" -> TIMER_DP
        // v4.2.78 content-sized: no scroll, no void.
        // Cricket run pad weight-fills the difference on
        // taller phones. Decide is per-mode content-sized
        // (DecisionHelperLogic.hudHeightDp, applied live
        // by DecideHud): the old single 580dp sheet left
        // the wheel floating with ~43dp void above/below
        // and Dice/Coin/Number mostly empty (owner v78
        // video). DECIDE_DP is just the opening (wheel)
        // height before the panel reports its mode.
        "cricket" -> CRICKET_DP
            .coerceAtMost(screenHeightDp.toInt() - 90)
            .coerceAtLeast(472)
        "decide" -> decideHeightDp(DECIDE_DP, screenHeightDp)
        else -> heightDp(screenHeightDp)
    }
    const val POMODORO_DP = 442
    const val POMODORO_EDIT_DP = 496
    const val TIMER_DP = 596
    const val CRICKET_DP = 528
    const val DECIDE_DP = 512
    /** Clamp a per-mode Decide height to the screen:
     *  never taller than screen-90, never a sliver. */
    fun decideHeightDp(contentDp: Int, screenHeightDp: Float): Int =
        contentDp
            .coerceAtMost(screenHeightDp.toInt() - 90)
            .coerceAtLeast(400)
}

/** In-process deep link: HUD "Open in app" -> settings page.
 *  Observable so a backgrounded settings activity navigates
 *  on return, not only on cold start. */
object AppNav {
    val pendingPage =
        androidx.compose.runtime.mutableStateOf<String?>(null)
    /** HUD tile long-press: open Toolbox in edit mode. */
    val toolboxEditRequested =
        androidx.compose.runtime.mutableStateOf(false)
    const val EXTRA_PAGE = "open_page"
}

/** In-island timer decisions (pure, testable). */
object IslandTimerLogic {
    fun remainingMs(deadlineElapsedMs: Long, nowElapsedMs: Long): Long =
        (deadlineElapsedMs - nowElapsedMs).coerceAtLeast(0L)
    fun deadlineAfterAddMinute(
        deadlineElapsedMs: Long, nowElapsedMs: Long
    ): Long = maxOf(deadlineElapsedMs, nowElapsedMs) + 60_000L
}

/**
 * Timer (v4.2.38): one toolbox tile opens the wheel
 * HUD (HH:MM:SS) + frequently used named timers.
 * Replaces the old fixed Timer 1m/5m tiles and the
 * in-app duration editor. Pure + testable.
 */
object TimerLogic {
    data class Frequent(val name: String, val seconds: Int)

    const val MAX_SECONDS = 23 * 3600 + 59 * 60 + 59
    const val MAX_FREQUENT = 12

    val DEFAULT_FREQUENT = listOf(
        Frequent("Brush teeth", 2 * 60),
        Frequent("Boil eggs", 10 * 60),
        Frequent("Face mask", 15 * 60),
        Frequent("Nap", 30 * 60)
    )

    fun clampSeconds(seconds: Int): Int =
        seconds.coerceIn(1, MAX_SECONDS)

    fun totalSeconds(h: Int, m: Int, s: Int): Int =
        clampSeconds(
            h.coerceIn(0, 23) * 3600 +
                m.coerceIn(0, 59) * 60 +
                s.coerceIn(0, 59))

    /** "00:02:00" like the reference list. */
    fun formatHms(seconds: Int): String {
        val t = seconds.coerceAtLeast(0)
        return "%02d:%02d:%02d".format(
            t / 3600, (t % 3600) / 60, t % 60)
    }

    fun added(
        list: List<Frequent>, name: String, seconds: Int
    ): List<Frequent> {
        val clean = name.trim().take(28)
            .ifBlank { "Timer" }
        val item = Frequent(clean, clampSeconds(seconds))
        return (listOf(item) + list.filter {
            !(it.name.equals(clean, true) &&
                it.seconds == item.seconds)
        }).take(MAX_FREQUENT)
    }

    fun removed(
        list: List<Frequent>, item: Frequent
    ): List<Frequent> = list.filter { it != item }

    fun encode(list: List<Frequent>): String =
        list.joinToString("\n") {
            it.name.replace("|", " ")
                .replace("\n", " ") + "|" + it.seconds
        }

    /** Null stored = never set -> defaults; empty
     *  string = user removed all (stays empty). */
    fun decode(stored: String?): List<Frequent> {
        if (stored == null) return DEFAULT_FREQUENT
        return stored.lines().mapNotNull { line ->
            val i = line.lastIndexOf('|')
            if (i <= 0) return@mapNotNull null
            val secs = line.substring(i + 1)
                .toIntOrNull() ?: return@mapNotNull null
            Frequent(
                line.substring(0, i).trim(),
                clampSeconds(secs))
        }.filter { it.name.isNotBlank() }
            .take(MAX_FREQUENT)
    }
}

object ToolboxHub {
    fun open(context: Context) {
        // No separate on/off pref (v4.2.32): callers gate on
        // the selected long-press action; Settings preview
        // and single-tap Toolbox are explicit selections.
        // v4.2.49: due scheduled pins surface on toolbox
        // open too (service 60s loop is the primary path).
        try {
            ScheduledPinHub.checkDue(context.applicationContext)
        } catch (t: Throwable) { }
        val state = IslandState.state.value
        // Never interfere with an active pill or call.
        if (state.cards.any { it.extra["call"] == "true" }) return
        // Atomic single emission (audit 2026-12-23 item 8):
        // upsert+sheet+current+expanded together, so a
        // concurrent arrival cannot steal current mid-open.
        IslandState.openToolbox(
            CardData(
                type = CardType.TOOLBOX, id = "toolbox",
                title = "Toolbox", accent = Color(0xFF64D2FF),
                isOngoing = false
            )
        )
        OverlayController.refreshVisibility()
        Actions.haptic(context)
    }

    fun close() {
        // Clean keyboard dismiss first (hide + clearFocus +
        // replyCard null + flags restore), then collapse.
        OverlayController.requestTextInputDismiss("toolbox-close")
        IslandState.collapseSheet()
        IslandState.removeCardNow("toolbox")
    }

    /**
     * External toggle (v4.2.43): Power-button assistant
     * trigger and QS tile. Gates are decided by the
     * caller (AssistantEntryLogic); this only performs
     * the toggle. Second trigger closes through
     * ToolboxCloseGuard, so unsaved Draw work still gets
     * its Save popup. Cold process (overlay never
     * attached): start the island service first so the
     * HUD has a window; state set by open() is read on
     * attach.
     */
    fun openExternal(context: Context) {
        val app = context.applicationContext
        if (IslandState.state.value.sheet == CardType.TOOLBOX) {
            ToolboxCloseGuard.requestClose { close() }
            return
        }
        if (OverlayController.appContextRef() == null) {
            IslandService.start(app)
        }
        open(app)
    }

    /**
     * Tile label. Scan tiles always read "Scan code" /
     * "Scan document" (v4.2.32 bundled scanner, ScannerHub).
     */
    fun displayLabel(context: Context, key: String): String =
        when (key) {
            "qr" -> "Scan code"
            "doc" -> "Scan document"
            "scans" -> "Scans"
            "storage" -> "Storage"
            "torch" ->
                // Honest: "Torch on" only after mode-on confirm.
                if (FlashlightSource.isOn) "Torch on"
                else "Flashlight"
            "dnd" -> if (dndOn(context)) "DND on" else "DND"
            "timer" -> "Timer"
            else -> ToolboxLogic.label(key) { pkg ->
                try {
                    context.packageManager.getApplicationLabel(
                        context.packageManager
                            .getApplicationInfo(pkg, 0)
                    ).toString()
                } catch (e: Exception) { pkg }
            }
        }

    fun dndOn(context: Context): Boolean {
        val nm = context.getSystemService(
            android.app.NotificationManager::class.java)
        return nm != null &&
            nm.currentInterruptionFilter !=
            android.app.NotificationManager
                .INTERRUPTION_FILTER_ALL &&
            nm.currentInterruptionFilter !=
            android.app.NotificationManager
                .INTERRUPTION_FILTER_UNKNOWN
    }

    fun run(context: Context, key: String) {
        val app = context.applicationContext
        // Pin note stays in-island: switch the toolbox card
        // to text entry instead of reading the clipboard
        // (background clipboard reads are blocked).
        if (key == "pin_note") {
            // HUD-first: same card morphs grid -> tall pin
            // HUD (entry + history), no redirect.
            if (openHudMode(app, "pin_entry")) {
                // No text-input pre-arm (v4.2.76): it put
                // Notes in reply-glide mode before any
                // field focused, bottom-anchoring the HUD
                // half off-screen. Fields self-arm on tap.
                Actions.haptic(app)
                return
            }
        }
        if (key == "scans") {
            if (openHudMode(app, "scans")) {
                loadScans(app)
                Actions.haptic(app)
                return
            }
        }
        if (key == "pomodoro") {
            if (PomodoroHub.isRunning()) {
                IslandState.removeCardNow("toolbox")
                IslandState.setSheet(null)
                IslandState.bringToTopId(PomodoroHub.ID)
                IslandState.setExpanded(true)
                OverlayController.refreshVisibility()
            } else if (openHudMode(app, "pomodoro")) {
                Actions.haptic(app)
            }
            return
        }
        if (key == "countdown") {
            // Dismissed pill comes back from here; else
            // the setup/list popup opens in the HUD.
            if (CountdownSource.reopen(app)) {
                // Reactivate as collapsed pill (v4.2.41).
                OverlayController
                    .requestTextInputDismiss("countdown-reopen")
                IslandState.removeCardNow("toolbox")
                IslandState.setSheet(null)
                IslandState.bringToTopId("countdown")
                IslandState.setExpanded(false)
                OverlayController.refreshVisibility()
            } else if (openHudMode(app, "countdown")) {
                Actions.haptic(app)
            }
            return
        }
        if (key == "my_qr") {
            // My QR (v4.2.63): display the saved QR(s) in
            // the island (switcher when several). The
            // creator/editor opens only from the separate
            // Create / edit button on that island card.
            IslandState.removeCardNow("toolbox")
            IslandState.setSheet(null)
            V449Cards.showSavedQrInIsland(app)
            Actions.haptic(app)
            return
        }
        if (key == "scheduled_pins") {
            // Due check first: a pin that came due while
            // the toolbox was closed surfaces now; the HUD
            // list still opens for managing the rest.
            ScheduledPinHub.checkDue(app)
            if (openHudMode(app, "scheduled_pins")) {
                // No pre-arm: same half-cut bug as Notes.
                Actions.haptic(app)
                return
            }
        }
        if (key == "storage") {
            if (openHudMode(app, "storage")) {
                loadScans(app)
                Actions.haptic(app)
                return
            }
        }
        if (key == "sense_scan") {
            // Close the HUD first so capture reads the app
            // underneath, not the toolbox. Settle lets the
            // morph finish before the screenshot.
            close()
            SenseScanHub.trigger(app, "toolbox", settleMs = 380)
            return
        }
        if (key == "qr" || key == "doc") {
            // ScannerHub atomically swaps toolbox -> scanner
            // HUD in one emission (morph, no collapse first);
            // the toolbox card never stays under the scanner.
            if (key == "qr") ScannerHub.openQr(app)
            else ScannerHub.openDoc(app)
            return
        }
        if (key == "torch") {
            // Direct toggle (v4.2.43): tap on, tap again off,
            // toolbox stays open and the tile flips only on
            // hardware confirmation (live tick re-reads). The
            // flashlight pill surfaces when the toolbox closes
            // (publish suppression + resurface in TorchController).
            FlashlightSource.toggle(app)
            IslandState.cardOf(CardType.TOOLBOX)?.let { tb ->
                IslandState.upsertCard(
                    tb.copy(
                        extra = tb.extra + ("torchTick" to
                            System.currentTimeMillis().toString())
                    )
                )
            }
            OverlayController.refreshVisibility()
            Actions.haptic(app)
            return
        }
        // HUD tools swap in while expanded (morph, no
        // collapse/re-expand): timer, stopwatch, volume,
        // brightness. Everything else closes first.
        if (key == "draw") {
            if (openHudMode(app, "draw")) {
                Actions.haptic(app)
            }
            return
        }
        if (key == "cricket" || key == "decide") {
            if (openHudMode(app, key)) {
                Actions.haptic(app)
            }
            return
        }
        if (key == "timer") {
            // Wheel picker + frequently used, in-HUD;
            // no app opening, no old fixed tiles.
            if (openHudMode(app, "timer")) {
                Actions.haptic(app)
            }
            return
        }
        if (key == "stopwatch") {
            startStopwatch(app)
            Actions.haptic(app)
            return
        }
        if (key == "volume" || key == "brightness") {
            IslandState.removeCardNow("toolbox")
            IslandState.setSheet(null)
            Actions.run(
                app,
                if (key == "volume") "volume_card"
                else "brightness_card")
            return
        }
        close()
        when {
            key == "assistant" -> Actions.run(app, "assistant")
            key == "internet" -> {
                val routes = listOf(
                    Intent("android.settings.panel.action.INTERNET_CONNECTIVITY"),
                    Intent(android.provider.Settings.ACTION_WIRELESS_SETTINGS)
                )
                if (!tryRoutes(app, routes)) {
                    toast(app, "Could not open")
                }
            }
            key == "dnd" -> {
                val nm = app.getSystemService(
                    android.app.NotificationManager::class.java)
                if (nm != null && nm.isNotificationPolicyAccessGranted) {
                    val on = dndOn(app)
                    nm.setInterruptionFilter(
                        if (on) android.app.NotificationManager
                            .INTERRUPTION_FILTER_ALL
                        else android.app.NotificationManager
                            .INTERRUPTION_FILTER_PRIORITY)
                    // Trivial state confirmation: subtle.
                    toast(
                        app,
                        if (on) "Do Not Disturb off"
                        else "Do Not Disturb on",
                        important = false)
                } else {
                    val routes = listOf(
                        Intent(android.provider.Settings
                            .ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS)
                    )
                    if (!tryRoutes(app, routes)) {
                        toast(app, "Could not open")
                    } else {
                        toast(app, "Allow Do Not Disturb access",
                            body = "Allow it on the next screen, then try again.")
                    }
                }
            }
            key.startsWith("app:") -> {
                val pkg = key.removePrefix("app:")
                val intent = app.packageManager
                    .getLaunchIntentForPackage(pkg)
                if (intent == null) {
                    toast(app, "App not found")
                } else if (!BalLaunch.startActivity(app, intent)) {
                    toast(app, "Could not open")
                }
            }
        }
        Actions.haptic(app)
    }

    /** Morph the toolbox card into a tall HUD mode. */
    fun openHudMode(
        context: Context, mode: String,
        extra: Map<String, String> = emptyMap()
    ): Boolean {
        val card = IslandState.state.value.cards
            .firstOrNull { it.id == "toolbox" } ?: return false
        val dm = context.resources.displayMetrics
        val screenDp = dm.heightPixels / dm.density
        IslandState.upsertCard(
            card.copy(
                // Drop any stale showBin from a previous
                // deep-open before applying this one.
                extra = (card.extra - "showBin") + mapOf(
                    "mode" to mode,
                    "hudHeightDp" to HudLogic
                        .heightForMode(mode, screenDp)
                        .toString()
                ) + extra,
                updatedAt = System.currentTimeMillis()
            ), stealIfNew = false)
        OverlayController.refreshVisibility()
        return true
    }

    /** Resize the open HUD (Pomodoro editor expands,
     *  start view hugs content). Island springs. */
    fun setHudHeight(dp: Int) {
        val card = IslandState.state.value.cards
            .firstOrNull { it.id == "toolbox" } ?: return
        if (card.extra["hudHeightDp"] == dp.toString()) {
            return
        }
        IslandState.upsertCard(
            card.copy(
                extra = card.extra +
                    ("hudHeightDp" to dp.toString()),
                updatedAt = System.currentTimeMillis()
            ), stealIfNew = false)
        OverlayController.refreshVisibility()
    }

    /**
     * Settings Library deep-open: open the toolbox, then
     * morph straight into [mode] (storage / scans /
     * pin_entry), optionally on its Bin view.
     */
    fun openMode(
        context: Context, mode: String,
        showBin: Boolean = false
    ) {
        open(context)
        openHudMode(
            context, mode,
            if (showBin) mapOf("showBin" to "true")
            else emptyMap()
        )
        if (mode == "scans" || mode == "storage") {
            loadScans(context)
        }
    }

    /** HUD -> grid morph back (keyboard released). */
    fun backToGrid() {
        val card = IslandState.state.value.cards
            .firstOrNull { it.id == "toolbox" } ?: return
        OverlayController.requestTextInputDismiss("back-to-grid")
        IslandState.upsertCard(
            card.copy(
                extra = card.extra - "mode" - "hudHeightDp" -
                    "showBin",
                updatedAt = System.currentTimeMillis()
            ), stealIfNew = false)
        OverlayController.refreshVisibility()
    }

    /** Hidden long-press reveal target: full list in app. */
    fun openInApp(context: Context) = openAppPage(context, "toolbox")

    /** HUD tile long-press: customize in the app editor. */
    fun openToolboxEdit(context: Context) =
        openAppPage(context, "toolbox_edit")

    private fun openAppPage(context: Context, page: String) {
        val app = context.applicationContext
        AppNav.pendingPage.value = page
        close()
        if (!BalLaunch.startActivity(
                app,
                Intent(app, MainActivity::class.java)
                    .putExtra(AppNav.EXTRA_PAGE, page)
                    .addFlags(
                        Intent.FLAG_ACTIVITY_CLEAR_TOP or
                            Intent.FLAG_ACTIVITY_SINGLE_TOP)
            )
        ) toast(app, "Could not open")
        Actions.haptic(app)
    }

    // ---- Scans HUD (own scans only, local) ----
    /**
     * One HUD row = every saved copy of one scan (same
     * stem: gallery JPG + Documents JPG + PDF). [uri] is
     * the primary copy to open (PDF first), [thumbUri] the
     * cheapest thumbnail source (image first), [uris] all
     * copies so Bin/restore/delete-forever cover them all.
     */
    data class ScanItem(
        val name: String, val uri: String, val modifiedMs: Long,
        val uris: List<String> = listOf(uri),
        val thumbUri: String = uri,
        val thumbName: String = name,
        /** (name, uri) of every copy, for Bin entries. */
        val copies: List<Pair<String, String>> =
            listOf(name to uri)
    ) {
        val isPdf: Boolean get() = ScanLogic.isPdf(name)
        /** Image (JPG) copies only — Photos row target. */
        val imageUris: List<String>
            get() = ScanLogic.copyUris(copies, pdf = false)
        /** PDF copies only — Documents row target. */
        val pdfUris: List<String>
            get() = ScanLogic.copyUris(copies, pdf = true)
    }
    // Observable state: HUD/Library read these in
    // composition and recompose when the background
    // refresh lands — no polling, no card-timestamp hack.
    // [scans] is hydrated from the persisted index before
    // any scan runs, so opening Storage is instant; an
    // empty list is a real empty ("No files"), never a
    // stuck "Loading…" — [scansLoading] is informational
    // only and is watchdog-cleared if a scan hangs.
    var scans: List<ScanItem> by mutableStateOf(emptyList())
        private set
    var scansLoading: Boolean by mutableStateOf(false)
        private set
    /** True once the index is known (hydrated from a
     *  previous scan, or the first scan finished). */
    var scansLoaded: Boolean by mutableStateOf(false)
        private set

    private data class RawScan(
        val name: String, val uri: String, val modifiedMs: Long
    )

    /** Raw copies behind [scans] (index entries, binned
     *  included — grouping hides them). Guarded by
     *  [scanLock] for writes; reads are volatile. */
    @Volatile private var rawIndex:
        List<ScanIndexLogic.Entry> = emptyList()
    @Volatile private var indexHydrated = false
    private val scanLock = Any()
    private var scanInFlight = false
    private var scanDirty = false
    private var scanGeneration = 0
    private val scanHandler =
        android.os.Handler(android.os.Looper.getMainLooper())

    /** Group copies by stem, hide binned, newest first. */
    private fun grouped(raw: List<RawScan>): List<ScanItem> {
        val visible = ScanBinLogic.visible(
            raw.distinctBy { it.uri }, Prefs.scanBin) { it.uri }
        return visible.groupBy { ScanLogic.stem(it.name) }
            .values.mapNotNull { copies ->
                val primary = ScanLogic.primary(
                    copies, { it.name }, { it.modifiedMs })
                    ?: return@mapNotNull null
                val thumb = ScanLogic.thumbnailSource(
                    copies, { it.name }, { it.modifiedMs })
                    ?: primary
                val capped = ScanLogic.cappedCopies(
                    copies, { it.name }, { it.modifiedMs })
                ScanItem(
                    name = primary.name,
                    uri = primary.uri,
                    modifiedMs = copies.maxOf { it.modifiedMs },
                    uris = capped.map { it.uri },
                    thumbUri = thumb.uri,
                    thumbName = thumb.name,
                    copies = capped.map { it.name to it.uri }
                )
            }.sortedByDescending { it.modifiedMs }.take(50)
    }

    /** Bin rows grouped the same way as the scans list. */
    fun scanBinItems(): List<ScanItem> {
        val raw = Prefs.scanBin.map {
            RawScan(it.name, it.uri, it.modifiedMs)
        }
        // grouped() hides binned URIs, so group directly.
        // Stem + kind: a binned JPG and binned PDF of the
        // same scan stay separate Bin rows, so restore /
        // delete-forever of one never touches the other.
        return raw.distinctBy { it.uri }
            .groupBy {
                ScanLogic.stem(it.name) to
                    ScanLogic.isPdf(it.name)
            }
            .values.mapNotNull { copies ->
                val primary = ScanLogic.primary(
                    copies, { it.name }, { it.modifiedMs })
                    ?: return@mapNotNull null
                val thumb = ScanLogic.thumbnailSource(
                    copies, { it.name }, { it.modifiedMs })
                    ?: primary
                ScanItem(
                    primary.name, primary.uri,
                    copies.maxOf { it.modifiedMs },
                    copies.map { it.uri },
                    thumb.uri, thumb.name,
                    copies.map { it.name to it.uri }
                )
            }.sortedByDescending { it.modifiedMs }
    }

    /** Publish [scans] from the in-memory index. Cheap
     *  (<=200 entries); safe on any thread. Bin changes
     *  (delete/restore/undo) regroup through here instead
     *  of rescanning disk. */
    private fun publishFromIndex() {
        if (!indexHydrated) return
        scans = grouped(rawIndex.map {
            RawScan(it.name, it.uri, it.modifiedMs)
        })
    }

    /** First call per process: load the persisted index
     *  so Storage renders before any scan runs. */
    private fun hydrateIndex() {
        if (indexHydrated) return
        synchronized(scanLock) {
            if (indexHydrated) return
            rawIndex = Prefs.scanIndex
            indexHydrated = true
            if (Prefs.scanIndexAtMs > 0L) scansLoaded = true
        }
        publishFromIndex()
    }

    /**
     * Instant + background refresh: cached rows are
     * already published; a fresh index (<60s) does no IO
     * at all, a stale one rescans off-thread
     * (single-flight, watchdog-cleared) and publishes
     * incrementally — app dirs first, MediaStore second.
     * Never blocks the caller; empty stays empty.
     */
    fun loadScans(context: Context, force: Boolean = false) {
        val app = context.applicationContext
        Prefs.init(app)
        hydrateIndex()
        // Regroup even on the fresh path: Bin/undo may
        // have changed what the index should show.
        publishFromIndex()
        if (!force && ScanIndexLogic.isFresh(
                Prefs.scanIndexAtMs,
                System.currentTimeMillis())
        ) {
            scansLoaded = true
            return
        }
        val generation: Int
        synchronized(scanLock) {
            if (scanInFlight) {
                // One scan at a time; a forced request
                // (new save) reruns once it finishes.
                if (force) scanDirty = true
                return
            }
            scanInFlight = true
            generation = ++scanGeneration
        }
        scansLoading = true
        // Watchdog: a hung MediaStore query must never
        // leave the loading flag (or single-flight) stuck.
        scanHandler.postDelayed({
            synchronized(scanLock) {
                if (generation == scanGeneration &&
                    scanInFlight
                ) {
                    scanInFlight = false
                    scansLoading = false
                    scansLoaded = true
                }
            }
        }, ScanIndexLogic.WATCHDOG_MS)
        Thread {
            try {
                // Phase 1 (fast): app-owned dirs only,
                // targeted listing — no recursive walk.
                val local = scanAppDirs(app)
                synchronized(scanLock) {
                    if (generation == scanGeneration) {
                        rawIndex = ScanIndexLogic.merged(
                            rawIndex, local)
                        publishFromIndex()
                    }
                }
                // Phase 2 (authoritative): own MediaStore
                // copies (gallery JPGs, Documents PDF/JPG).
                val found = local.toMutableList()
                if (Build.VERSION.SDK_INT >= 29) {
                    queryMediaStore(
                        app,
                        MediaStore.Images.Media
                            .EXTERNAL_CONTENT_URI,
                        MediaStore.Images.Media._ID,
                        MediaStore.Images.Media.DISPLAY_NAME,
                        MediaStore.Images.Media.DATE_MODIFIED,
                        MediaStore.Images.Media
                            .OWNER_PACKAGE_NAME,
                        MediaStore.Images.Media.RELATIVE_PATH,
                        found
                    )
                    queryMediaStore(
                        app,
                        MediaStore.Files
                            .getContentUri("external"),
                        MediaStore.Files.FileColumns._ID,
                        MediaStore.Files.FileColumns.DISPLAY_NAME,
                        MediaStore.Files.FileColumns.DATE_MODIFIED,
                        MediaStore.Files.FileColumns
                            .OWNER_PACKAGE_NAME,
                        MediaStore.Files.FileColumns.RELATIVE_PATH,
                        found
                    )
                }
                // Merge existing duplicates safely: same
                // stem + kind, keep newest, delete extras
                // (never a binned copy, never the last
                // copy of a kind).
                val binned = ScanBinLogic
                    .binnedUris(Prefs.scanBin)
                val dupUris = ScanLogic.duplicateUris(
                    found.distinctBy { it.uri }
                        .filter { it.uri !in binned },
                    { it.name }, { it.uri },
                    { it.modifiedMs })
                if (dupUris.isNotEmpty()) {
                    dupUris.forEach { dup ->
                        deleteUnderlying(app, dup) }
                    found.removeAll { it.uri in dupUris }
                    Prefs.storageRefs = Prefs.storageRefs
                        .filter { it.ref !in dupUris }
                }
                synchronized(scanLock) {
                    if (generation == scanGeneration) {
                        rawIndex = found
                            .distinctBy { it.uri }
                            .sortedByDescending {
                                it.modifiedMs
                            }
                            .take(ScanIndexLogic.MAX)
                        publishFromIndex()
                        Prefs.scanIndex = rawIndex
                        Prefs.scanIndexAtMs =
                            System.currentTimeMillis()
                        scansLoaded = true
                    }
                }
            } catch (e: Exception) {
                // Cached index stays on screen, honest.
                scansLoaded = true
            } finally {
                val rerun: Boolean
                synchronized(scanLock) {
                    if (generation == scanGeneration) {
                        scanInFlight = false
                        scansLoading = false
                    }
                    rerun = scanDirty && !scanInFlight
                    if (rerun) scanDirty = false
                }
                if (rerun) loadScans(app, force = true)
            }
        }.start()
    }

    /** A scan was just saved: refresh the index now so
     *  Storage shows it on open (bypasses freshness). */
    fun noteScansChanged(context: Context) =
        loadScans(context, force = true)

    /** App-owned save dirs (API 28 route + fallback),
     *  listed directly and one level down — bounded, no
     *  recursive walk over filesDir. */
    private fun scanAppDirs(
        app: Context
    ): List<ScanIndexLogic.Entry> {
        val roots = listOfNotNull(
            app.getExternalFilesDir(
                android.os.Environment.DIRECTORY_DOCUMENTS),
            app.getExternalFilesDir(
                android.os.Environment.DIRECTORY_PICTURES),
            app.filesDir
        )
        val out = mutableListOf<ScanIndexLogic.Entry>()
        for (root in roots) {
            val dirs = listOf(root) + try {
                root.listFiles()
                    ?.filter { it.isDirectory }
                    ?: emptyList()
            } catch (e: Exception) { emptyList() }
            for (dir in dirs) {
                val files = try {
                    dir.listFiles() ?: emptyArray()
                } catch (e: Exception) { emptyArray() }
                for (file in files) {
                    if (out.size >= ScanIndexLogic.MAX) break
                    if (!file.isFile || file.length() <= 0L) {
                        continue
                    }
                    if (ScanLogic.kind(file.name) ==
                        ScanLogic.Kind.OTHER
                    ) continue
                    out += ScanIndexLogic.Entry(
                        file.name,
                        Uri.fromFile(file).toString(),
                        file.lastModified())
                }
            }
        }
        return out.distinctBy { it.uri }
    }

    private fun queryMediaStore(
        app: Context, collection: Uri,
        idCol: String, nameCol: String, modifiedCol: String,
        ownerCol: String, pathCol: String,
        out: MutableList<ScanIndexLogic.Entry>
    ) {
        try {
            app.contentResolver.query(
                collection,
                arrayOf(idCol, nameCol, modifiedCol),
                "$ownerCol = ? AND ($pathCol LIKE ? OR " +
                    "$pathCol LIKE ?)",
                arrayOf(
                    app.packageName,
                    "Documents/Mohnish Island%",
                    "Pictures/Mohnish Island%"
                ),
                "$modifiedCol DESC"
            )?.use { c ->
                var rows = 0
                while (c.moveToNext() &&
                    rows < ScanIndexLogic.MAX
                ) {
                    val name = c.getString(1) ?: continue
                    if (ScanLogic.kind(name) ==
                        ScanLogic.Kind.OTHER
                    ) continue
                    rows++
                    out += ScanIndexLogic.Entry(
                        name,
                        Uri.withAppendedPath(
                            collection,
                            c.getLong(0).toString()).toString(),
                        c.getLong(2) * 1000L)
                }
            }
        } catch (e: Exception) { /* dirs still shown */ }
    }

    /**
     * Delete = move to Bin (files untouched, restore is
     * instant). Returns the binned URIs for Undo.
     */
    /**
     * Move copies to Bin. [onlyUris] scopes it to one
     * Storage file (the JPG copies OR the PDF copies of
     * a doc scan — never both); null = every copy.
     * Pin notes referencing a deleted copy go to the
     * pin Bin too, scoped the same way.
     */
    fun deleteScan(
        item: ScanItem,
        onlyUris: Collection<String>? = null
    ): List<String> {
        val targets = item.copies.filter {
            onlyUris == null || it.second in onlyUris
        }
        val now = System.currentTimeMillis()
        Prefs.scanBin = ScanBinLogic.added(
            Prefs.scanBin,
            targets.map { (name, uri) ->
                ScanBinLogic.Entry(
                    name, uri, item.modifiedMs, now)
            })
        val targetUris = targets.map { it.second }
        Prefs.pinHistory.filter { pin ->
            StorageLogic.extractUri(pin) in targetUris
        }.forEach { deletePin(it) }
        // Index keeps the copies; grouping hides binned.
        publishFromIndex()
        return targetUris
    }

    fun restoreScan(uris: Collection<String>) {
        Prefs.scanBin = ScanBinLogic.removed(Prefs.scanBin, uris)
        // Instant from the index — no rescan needed.
        publishFromIndex()
    }

    /**
     * Explicit Storage save (interface for scanner Save):
     * kind "link" | "photo" | "document", ref = URL/URI.
     * Deduped by ref; derived pins/scans need no call.
     */
    fun saveToStorage(kind: String, title: String, ref: String) {
        Prefs.storageRefs = StorageLogic.added(
            Prefs.storageRefs,
            StorageLogic.Entry(
                kind, title, ref, System.currentTimeMillis()))
    }

    fun deleteStorageRef(ref: String) {
        Prefs.storageRefs =
            StorageLogic.removed(Prefs.storageRefs, ref)
    }

    /** Delete an explicit Storage ref into the unified
     *  Bin (links -> pin Bin, files -> scan Bin) so
     *  restore works from one place. HUD + Library. */
    fun binStorageRef(
        title: String, entry: StorageLogic.Entry
    ) {
        deleteStorageRef(entry.ref)
        if (StorageLogic.tabOf(entry.kind) ==
            StorageLogic.Tab.LINKS
        ) {
            Prefs.pinBin = PinHistoryLogic.added(
                Prefs.pinBin, entry.ref, PinBinLogic.MAX)
        } else {
            Prefs.scanBin = ScanBinLogic.added(
                Prefs.scanBin,
                listOf(
                    ScanBinLogic.Entry(
                        title, entry.ref, entry.addedMs,
                        System.currentTimeMillis())))
        }
    }

    /**
     * The only destructive scan path: remove the files,
     * then the Bin entries. IO thread; [onDone] on main
     * with how many copies were actually removed (a copy
     * already gone elsewhere still leaves the Bin).
     */
    fun deleteScanForever(
        context: Context, uris: Collection<String>,
        onDone: (Int) -> Unit = {}
    ) {
        val app = context.applicationContext
        val targets = uris.toList()
        Thread {
            var removed = 0
            for (uriText in targets) {
                if (deleteUnderlying(app, uriText)) removed++
            }
            Prefs.scanBin = ScanBinLogic.removed(
                Prefs.scanBin, targets)
            // Prune the index too, or the deleted copies
            // would resurrect from cache on next open.
            synchronized(scanLock) {
                rawIndex = rawIndex.filter {
                    it.uri !in targets
                }
                Prefs.scanIndex = rawIndex
            }
            publishFromIndex()
            android.os.Handler(android.os.Looper.getMainLooper())
                .post { onDone(removed) }
        }.start()
    }

    fun emptyScanBin(
        context: Context, onDone: (Int) -> Unit = {}
    ) = deleteScanForever(
        context, ScanBinLogic.binnedUris(Prefs.scanBin), onDone)

    private fun deleteUnderlying(
        app: Context, uriText: String
    ): Boolean = try {
        val uri = Uri.parse(uriText)
        when (uri.scheme) {
            "file" -> {
                val file = File(uri.path ?: "")
                // Only ever delete inside our own dirs.
                val own = listOfNotNull(
                    app.getExternalFilesDir(null), app.filesDir,
                    app.cacheDir
                ).any { root ->
                    file.canonicalPath.startsWith(
                        root.canonicalPath + File.separator)
                }
                own && file.delete()
            }
            "content" ->
                app.contentResolver.delete(uri, null, null) > 0
            else -> false
        }
    } catch (e: Exception) { false }

    /**
     * Explicit "Open in app" only (long-press / viewer
     * button) — a plain tap opens the in-HUD viewer.
     * file:// copies go through FileProvider: a raw
     * file:// VIEW intent throws FileUriExposedException.
     */
    fun openScanExternal(context: Context, item: ScanItem) {
        val app = context.applicationContext
        var uri = Uri.parse(item.uri)
        if (uri.scheme == "file") {
            uri = try {
                FileProvider.getUriForFile(
                    app, "${app.packageName}.scannerfiles",
                    File(uri.path ?: ""))
            } catch (e: Exception) { uri }
        }
        val type = if (item.isPdf) "application/pdf"
            else "image/*"
        if (BalLaunch.startActivity(
                app,
                Intent(Intent.ACTION_VIEW)
                    .setDataAndType(uri, type)
                    .addFlags(
                        Intent.FLAG_GRANT_READ_URI_PERMISSION)
            )
        ) close()
        else toast(app, "No app to open this scan")
    }

    /** Share one saved file from the in-app/HUD viewer. */
    fun shareScan(context: Context, item: ScanItem) {
        val app = context.applicationContext
        var uri = Uri.parse(item.uri)
        if (uri.scheme == "file") {
            uri = try {
                FileProvider.getUriForFile(
                    app, "${app.packageName}.scannerfiles",
                    File(uri.path ?: ""))
            } catch (e: Exception) { uri }
        }
        val type = if (item.isPdf) "application/pdf"
            else "image/*"
        if (!BalLaunch.startActivity(
                app,
                Intent.createChooser(
                    Intent(Intent.ACTION_SEND).apply {
                        this.type = type
                        putExtra(Intent.EXTRA_STREAM, uri)
                        addFlags(
                            Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }, "Share"))
        ) toast(app, "No app can share this")
    }

    // ---- Scan bitmaps: sampled decode, IO-thread only ----
    // ~8 MB of thumbnails; viewer pages are not cached.
    private val thumbCache = object :
        LruCache<String, Bitmap>(8 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int =
            value.byteCount / 1024
    }

    // One decode per thumbnail at a time, bounded
    // parallelism: a full list must not stampede IO with
    // 50 simultaneous decodes (rows are lazy, so only
    // visible ones ask at all).
    private val thumbInFlight = mutableMapOf<
        String, java.util.concurrent.CompletableFuture<Bitmap?>>()
    private val thumbPermits =
        java.util.concurrent.Semaphore(3)

    /** Instant cache peek for first frame: a thumbnail
     *  decoded before shows immediately, no glyph flash
     *  and no IO hop. Null = decode async. */
    fun cachedThumbnail(
        item: ScanItem, maxDim: Int = 240
    ): Bitmap? = synchronized(thumbCache) {
        thumbCache.get("${item.thumbUri}@$maxDim")
    }

    /** Cached thumbnail (image copy, else PDF page 1).
     *  Blocking: call on an IO thread. Concurrent asks
     *  for the same thumbnail share one decode. */
    fun scanThumbnail(
        context: Context, item: ScanItem, maxDim: Int = 240
    ): Bitmap? {
        val key = "${item.thumbUri}@$maxDim"
        cachedThumbnail(item, maxDim)?.let { return it }
        val (future, owner) = synchronized(thumbInFlight) {
            val existing = thumbInFlight[key]
            if (existing != null) {
                existing to false
            } else {
                val created =
                    java.util.concurrent
                        .CompletableFuture<Bitmap?>()
                thumbInFlight[key] = created
                created to true
            }
        }
        if (!owner) {
            return try {
                future.get(
                    ScanIndexLogic.WATCHDOG_MS,
                    java.util.concurrent.TimeUnit.MILLISECONDS)
            } catch (e: Exception) { null }
        }
        var bmp: Bitmap? = null
        try {
            thumbPermits.acquire()
            try {
                bmp = decodeScanBitmap(
                    context, item.thumbUri,
                    item.thumbName, maxDim)
            } finally {
                thumbPermits.release()
            }
            if (bmp != null) {
                synchronized(thumbCache) {
                    thumbCache.put(key, bmp)
                }
            }
            return bmp
        } catch (e: Exception) {
            return null
        } finally {
            synchronized(thumbInFlight) {
                thumbInFlight.remove(key)
            }
            future.complete(bmp)
        }
    }

    /** Sampled image decode (EXIF-upright) or PDF page 1.
     *  Blocking: call on an IO thread. */
    fun decodeScanBitmap(
        context: Context, uriText: String, name: String,
        maxDim: Int
    ): Bitmap? = if (ScanLogic.isPdf(name)) {
        renderPdfPage(context, uriText, 0, maxDim)
    } else {
        decodeImageSampled(context, uriText, maxDim)
    }

    private fun openFd(
        context: Context, uriText: String
    ): ParcelFileDescriptor? {
        val uri = Uri.parse(uriText)
        return if (uri.scheme == "file") {
            ParcelFileDescriptor.open(
                File(uri.path ?: ""),
                ParcelFileDescriptor.MODE_READ_ONLY)
        } else {
            context.contentResolver.openFileDescriptor(uri, "r")
        }
    }

    private fun decodeImageSampled(
        context: Context, uriText: String, maxDim: Int
    ): Bitmap? {
        return try {
        val uri = Uri.parse(uriText)
        fun openStream() = if (uri.scheme == "file") {
            File(uri.path ?: "").inputStream()
        } else {
            context.contentResolver.openInputStream(uri)
        }
        val bounds = BitmapFactory.Options()
            .apply { inJustDecodeBounds = true }
        openStream()?.use {
            BitmapFactory.decodeStream(it, null, bounds)
        }
        val opts = BitmapFactory.Options().apply {
            inSampleSize = ScanLogic.sampleSize(
                bounds.outWidth, bounds.outHeight, maxDim)
        }
        val decoded = openStream()?.use {
            BitmapFactory.decodeStream(it, null, opts)
        } ?: return null
        // Upright per EXIF (camera/gallery copies).
        val orientation = try {
            openStream()?.use {
                ExifInterface(it).getAttributeInt(
                    ExifInterface.TAG_ORIENTATION,
                    ExifInterface.ORIENTATION_NORMAL)
            } ?: ExifInterface.ORIENTATION_NORMAL
        } catch (e: Exception) {
            ExifInterface.ORIENTATION_NORMAL
        }
        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 ->
                matrix.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 ->
                matrix.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 ->
                matrix.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL ->
                matrix.postScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL ->
                matrix.postScale(1f, -1f)
            else -> return decoded
        }
        Bitmap.createBitmap(
            decoded, 0, 0, decoded.width, decoded.height,
            matrix, true)
    } catch (e: Exception) { null }
    }

    fun pdfPageCount(context: Context, uriText: String): Int =
        try {
            openFd(context, uriText)?.use { fd ->
                PdfRenderer(fd).use { it.pageCount }
            } ?: 0
        } catch (e: Exception) { 0 }

    /** One PDF page on white, longest side <= [maxDim].
     *  Blocking: call on an IO thread. */
    fun renderPdfPage(
        context: Context, uriText: String, page: Int,
        maxDim: Int
    ): Bitmap? = try {
        openFd(context, uriText)?.use { fd ->
            PdfRenderer(fd).use { renderer ->
                if (renderer.pageCount <= 0) {
                    return@use null
                }
                val index = ScanLogic.clampPage(
                    page, renderer.pageCount)
                renderer.openPage(index).use { pdfPage ->
                    val scale = maxDim.toFloat() /
                        maxOf(pdfPage.width, pdfPage.height)
                            .coerceAtLeast(1)
                    val w = (pdfPage.width * scale).toInt()
                        .coerceIn(1, maxDim)
                    val h = (pdfPage.height * scale).toInt()
                        .coerceIn(1, maxDim)
                    val bmp = Bitmap.createBitmap(
                        w, h, Bitmap.Config.ARGB_8888)
                    Canvas(bmp).drawColor(AndroidColor.WHITE)
                    pdfPage.render(
                        bmp, null, null,
                        PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    bmp
                }
            }
        }
    } catch (e: Exception) { null }

    // ---- In-island timer (no Clock redirect) ----
    const val TIMER_ID = "clock_island_timer"
    private val timerHandler =
        android.os.Handler(android.os.Looper.getMainLooper())
    @Volatile private var timerGeneration = 0

    fun startTimer(
        context: Context, seconds: Int,
        label: String = "Timer"
    ) {
        val now = android.os.SystemClock.elapsedRealtime()
        val card = CardData(
            type = CardType.CLOCK, id = TIMER_ID,
            title = label, labelText = label,
            accent = Color(0xFFFF9F0A),
            extra = mapOf(
                "kind" to "timer",
                "islandTimer" to "true",
                "durationMs" to (seconds * 1000L).toString(),
                "anchorElapsedMs" to
                    (now + seconds * 1000L).toString(),
                "anchorUp" to "false",
                "paused" to "false",
                "frozenMs" to "0"
            ),
            isOngoing = true
        )
        IslandState.replaceToolboxWith(card)
        scheduleTimerExpiry(context, seconds * 1000L)
        OverlayController.refreshVisibility()
    }

    private fun scheduleTimerExpiry(
        context: Context, delayMs: Long
    ) {
        val app = context.applicationContext
        val gen = ++timerGeneration
        timerHandler.postDelayed({
            if (gen != timerGeneration) return@postDelayed
            val card = IslandState.state.value.cards
                .firstOrNull { it.id == TIMER_ID }
                ?: return@postDelayed
            if (card.extra["paused"] == "true") {
                return@postDelayed
            }
            IslandState.upsertCard(
                card.copy(
                    title = "Timer done",
                    labelText = "Timer done",
                    extra = card.extra + mapOf(
                        "paused" to "true",
                        "frozenMs" to "0",
                        "done" to "true"
                    ),
                    updatedAt = System.currentTimeMillis()),
                stealIfNew = false)
            IslandState.bringToTopId(TIMER_ID)
            IslandState.setExpanded(true)
            OverlayController.refreshVisibility()
            Actions.haptic(app)
            CompletionSounds.startAlarm(
                app, CompletionSound.TIMER_DONE,
                enabled = Prefs.completionSoundEnabled)
        }, delayMs.coerceAtLeast(0L))
    }

    fun toggleTimer(context: Context) {
        // Any timer control acknowledges a ringing alarm.
        CompletionSounds.stop()
        val card = IslandState.state.value.cards
            .firstOrNull { it.id == TIMER_ID } ?: return
        val now = android.os.SystemClock.elapsedRealtime()
        val paused = card.extra["paused"] == "true"
        val extra = card.extra.toMutableMap()
        extra.remove("done")
        if (paused) {
            val frozen = card.extra["frozenMs"]
                ?.toLongOrNull()?.takeIf { it > 0 }
                ?: card.extra["durationMs"]?.toLongOrNull()
                ?: 60_000L
            extra["anchorElapsedMs"] = (now + frozen).toString()
            extra["paused"] = "false"
            scheduleTimerExpiry(context, frozen)
        } else {
            val deadline = card.extra["anchorElapsedMs"]
                ?.toLongOrNull() ?: now
            extra["frozenMs"] = IslandTimerLogic
                .remainingMs(deadline, now).toString()
            extra["paused"] = "true"
            timerGeneration++
        }
        IslandState.upsertCard(
            card.copy(
                title = "Timer", labelText = "Timer",
                extra = extra,
                updatedAt = System.currentTimeMillis()),
            stealIfNew = false)
    }

    fun addMinuteTimer(context: Context) {
        CompletionSounds.stop()
        val card = IslandState.state.value.cards
            .firstOrNull { it.id == TIMER_ID } ?: return
        val now = android.os.SystemClock.elapsedRealtime()
        val extra = card.extra.toMutableMap()
        extra.remove("done")
        if (card.extra["paused"] == "true") {
            val frozen = (card.extra["frozenMs"]
                ?.toLongOrNull() ?: 0L) + 60_000L
            extra["frozenMs"] = frozen.toString()
        } else {
            val deadline = card.extra["anchorElapsedMs"]
                ?.toLongOrNull() ?: now
            val next = IslandTimerLogic
                .deadlineAfterAddMinute(deadline, now)
            extra["anchorElapsedMs"] = next.toString()
            scheduleTimerExpiry(context, next - now)
        }
        IslandState.upsertCard(
            card.copy(
                title = "Timer", labelText = "Timer",
                extra = extra,
                updatedAt = System.currentTimeMillis()),
            stealIfNew = false)
    }

    fun stopTimer() {
        CompletionSounds.stop()
        timerGeneration++
        IslandState.removeCardNow(TIMER_ID)
        if (IslandState.state.value.cards.isEmpty()) {
            IslandState.setExpanded(false)
        }
        OverlayController.refreshVisibility()
    }

    /**
     * Pin the typed note as a live island card + save it to
     * history. One atomic state transition (v4.2.32): the
     * old close()+upsert+bringToTop+expand+refresh chain
     * fired ~6 visibility/gate passes on the main thread in
     * the save frame, on top of keyboard-hide + morph.
     */
    fun pinNote(context: Context, text: String) {
        val clean = PinHistoryLogic.clean(text)
        if (clean.isBlank()) {
            close()
            return
        }
        IslandState.showPinnedNote(
            CardData(
                type = CardType.COUNTDOWN,
                id = "pinned_note",
                title = clean,
                subtitle = "Pinned note",
                accent = Color(0xFFFFD60A),
                extra = mapOf("pillText" to "Note"),
                isOngoing = true
            )
        )
        // Tiny (<=30 short strings), apply() is async on disk.
        Prefs.pinHistory =
            PinHistoryLogic.added(Prefs.pinHistory, clean)
        // Re-pinning a binned note makes it live again:
        // it must not sit in the Bin too.
        if (clean in Prefs.pinBin) {
            Prefs.pinBin = PinBinLogic.deletedForever(
                Prefs.pinBin, clean)
        }
        Actions.haptic(context)
    }

    /** Delete = move to Bin, never destroy (v4.2.33). */
    fun deletePin(text: String) {
        val (history, bin) = PinBinLogic.deleted(
            Prefs.pinHistory, Prefs.pinBin, text)
        Prefs.pinHistory = history
        Prefs.pinBin = bin
    }

    /** Clear-all = move all to Bin. */
    fun clearPins() {
        val (history, bin) = PinBinLogic.cleared(
            Prefs.pinHistory, Prefs.pinBin)
        Prefs.pinHistory = history
        Prefs.pinBin = bin
    }

    fun restorePin(text: String) {
        val (history, bin) = PinBinLogic.restored(
            Prefs.pinHistory, Prefs.pinBin, text)
        Prefs.pinHistory = history
        Prefs.pinBin = bin
    }

    /** Only from the Bin, explicit: gone for good. */
    fun deletePinForever(text: String) {
        Prefs.pinBin = PinBinLogic.deletedForever(
            Prefs.pinBin, text)
    }

    fun emptyPinBin() {
        Prefs.pinBin = emptyList()
    }

    /** Undo snapshot restore (HUD/Settings Undo bar). */
    fun setPins(history: List<String>, bin: List<String>) {
        Prefs.pinHistory = history
        Prefs.pinBin = bin
    }

    /** Real island stopwatch (not the Clock app). */
    fun startStopwatch(context: Context) {
        val existing = IslandState.state.value.cards
            .firstOrNull { it.id == STOPWATCH_ID }
        if (existing == null) {
            IslandState.replaceToolboxWith(
                CardData(
                    type = CardType.CLOCK, id = STOPWATCH_ID,
                    title = "Stopwatch", labelText = "Stopwatch",
                    accent = Color(0xFFFF9F0A),
                    extra = mapOf(
                        "kind" to "stopwatch",
                        "islandStopwatch" to "true",
                        "anchorElapsedMs" to
                            android.os.SystemClock
                                .elapsedRealtime().toString(),
                        "anchorUp" to "true",
                        "paused" to "false",
                        "frozenMs" to "0"
                    ),
                    isOngoing = true
                )
            )
        }
        if (existing != null) {
            IslandState.removeCardNow("toolbox")
            IslandState.setSheet(null)
            IslandState.bringToTopId(STOPWATCH_ID)
            IslandState.setExpanded(true)
        }
        OverlayController.refreshVisibility()
    }

    fun toggleStopwatch() {
        val card = IslandState.state.value.cards
            .firstOrNull { it.id == STOPWATCH_ID } ?: return
        val now = android.os.SystemClock.elapsedRealtime()
        val paused = card.extra["paused"] == "true"
        val extra = card.extra.toMutableMap()
        if (paused) {
            val frozen = card.extra["frozenMs"]
                ?.toLongOrNull() ?: 0L
            extra["anchorElapsedMs"] = (now - frozen).toString()
            extra["paused"] = "false"
        } else {
            val anchor = card.extra["anchorElapsedMs"]
                ?.toLongOrNull() ?: now
            extra["frozenMs"] =
                (now - anchor).coerceAtLeast(0L).toString()
            extra["paused"] = "true"
        }
        IslandState.upsertCard(
            card.copy(
                extra = extra,
                updatedAt = System.currentTimeMillis()),
            stealIfNew = false)
    }

    fun resetStopwatch() {
        val card = IslandState.state.value.cards
            .firstOrNull { it.id == STOPWATCH_ID } ?: return
        IslandState.upsertCard(
            card.copy(
                extra = card.extra + mapOf(
                    "anchorElapsedMs" to
                        android.os.SystemClock
                            .elapsedRealtime().toString(),
                    "paused" to "false",
                    "frozenMs" to "0"
                ),
                updatedAt = System.currentTimeMillis()),
            stealIfNew = false)
    }

    const val STOPWATCH_ID = "clock_island_stopwatch"

    private fun tryRoutes(
        context: Context, routes: List<Intent>
    ): Boolean {
        for (route in routes) {
            route.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            val handler = try {
                context.packageManager.resolveActivity(route, 0)
            } catch (e: Exception) { null }
            if (handler == null) continue
            if (BalLaunch.startActivity(context, route)) {
                return true
            }
            // else try next route
        }
        return false
    }

    /** Failures/guidance are important: readable popup
     *  with X. Only trivial confirmations stay a toast. */
    private fun toast(
        context: Context, text: String,
        important: Boolean = true, body: String = "Try again."
    ) {
        if (important) {
            ImportantPopupHub.show(
                context,
                "toolbox_" + text.lowercase()
                    .replace(Regex("[^a-z0-9]+"), "_"),
                text, body)
        } else {
            Toast.makeText(
                context, text, Toast.LENGTH_SHORT).show()
        }
    }
}

/** Toolbox close guard (v4.2.42): normal toolbox closes
 *  directly on outside tap (close confirmation removed at
 *  owner order). Only unsaved work asks: Save / Don't save /
 *  Cancel. Popup outside tap = Cancel/stay. */
object ToolboxCloseLogic {
    enum class Kind { CLOSE_DIRECT, SAVE_DISCARD, STAY }
    fun decide(
        confirmShowing: Boolean, unsaved: Boolean
    ): Kind = when {
        confirmShowing -> Kind.STAY
        unsaved -> Kind.SAVE_DISCARD
        else -> Kind.CLOSE_DIRECT
    }
    fun title(unsaved: Boolean, contextTitle: String): String =
        contextTitle
}

object DrawCloseLogic {
    fun needsConfirm(strokeCount: Int, saved: Boolean): Boolean =
        strokeCount > 0 && !saved
}

object ToolboxCloseGuard {
    data class Context(
        val title: String,
        val unsaved: Boolean,
        val save: (() -> Boolean)? = null
    )
    data class Pending(
        val title: String,
        val unsaved: Boolean,
        val save: (() -> Boolean)?,
        val close: () -> Unit
    )
    @Volatile var context: Context? = null
    val pending =
        androidx.compose.runtime.mutableStateOf<Pending?>(null)

    /** Unsaved work intercepts with Save popup; otherwise
     *  closes directly. True = caller must not close itself. */
    fun requestClose(close: () -> Unit): Boolean {
        val ctx = context
        val unsaved = ctx?.unsaved == true
        when (ToolboxCloseLogic.decide(
            pending.value != null, unsaved)) {
            ToolboxCloseLogic.Kind.STAY -> return true
            ToolboxCloseLogic.Kind.CLOSE_DIRECT -> {
                context = null
                close()
                return true
            }
            else -> pending.value = Pending(
                title = ToolboxCloseLogic.title(
                    unsaved, ctx?.title ?: "Save changes?"),
                unsaved = unsaved,
                save = ctx?.save,
                close = close)
        }
        return true
    }

    fun stay() { pending.value = null }
    fun discardOrYes() {
        val p = pending.value ?: return
        pending.value = null
        context = null
        p.close()
    }
    /** Save then close; failed save stays. */
    fun saveAndClose() {
        val p = pending.value ?: return
        val ok = try { p.save?.invoke() ?: false }
        catch (e: Exception) { false }
        if (ok) {
            pending.value = null
            context = null
            p.close()
        }
    }
    fun clearContext() { context = null }
}

object CountdownLogic {
    /** Gentle label: days when far, hours/minutes when near. */
    fun remainingLabel(targetMs: Long, nowMs: Long): String {
        val diff = targetMs - nowMs
        if (diff <= 0) return "Now"
        val minutes = diff / 60_000L
        val hours = minutes / 60
        val days = hours / 24
        return when {
            days >= 2 -> "$days days"
            days == 1L -> "1 day"
            hours >= 1 -> "${hours}h ${minutes % 60}m"
            else -> "${maxOf(1L, minutes)} min"
        }
    }

    fun whenLabel(targetMs: Long, nowMs: Long): String {
        val fmt = SimpleDateFormat("EEE d MMM · HH:mm", Locale.ENGLISH)
        return fmt.format(Date(targetMs))
    }

    /** "25 Dec" (year added when not the current year). */
    fun dateLabel(targetMs: Long, nowMs: Long): String {
        val sameYear = SimpleDateFormat("yyyy", Locale.ENGLISH)
            .format(Date(targetMs)) ==
            SimpleDateFormat("yyyy", Locale.ENGLISH)
                .format(Date(nowMs))
        val pattern = if (sameYear) "d MMM" else "d MMM yyyy"
        return SimpleDateFormat(pattern, Locale.ENGLISH)
            .format(Date(targetMs))
    }

    fun isGeneric(name: String): Boolean =
        name.isBlank() || name.trim() == "Countdown"

    /** Unnamed (or legacy generic "Countdown") shows the date:
     *  "Countdown · 25 Dec", never bare generic (v4.2.41). */
    fun displayTitle(
        name: String, targetMs: Long, nowMs: Long
    ): String = if (isGeneric(name)) {
        "Countdown · " + dateLabel(targetMs, nowMs)
    } else name.trim()

    /** Pill item: selected future countdown if set, else next. */
    fun pick(
        items: List<Pair<String, Long>>,
        selectedAtMs: Long, nowMs: Long
    ): Pair<String, Long>? {
        val future = items.filter { it.second > nowMs }
            .sortedBy { it.second }
        return future.firstOrNull { it.second == selectedAtMs }
            ?: future.firstOrNull()
    }

    fun shouldShow(
        enabled: Boolean, dismissed: Boolean,
        item: Pair<String, Long>?
    ): Boolean = enabled && !dismissed && item != null

    /** Pill: date for unnamed, remaining for named. */
    fun pillLabel(
        name: String, targetMs: Long, nowMs: Long
    ): String = if (isGeneric(name)) dateLabel(targetMs, nowMs)
    else remainingLabel(targetMs, nowMs)
}

object CountdownSource {
    @Volatile private var wasPresent = false

    // Completion-chime transition guard: a countdown only
    // chimes if this process SAW it in the future (armed)
    // and then saw its moment pass, and only once per
    // target (announced). A target already past at first
    // check (boot / restore) never rings stale.
    @Volatile private var armedTargetMs = 0L
    private val announcedTargets = mutableSetOf<Long>()

    private fun maybeChime(context: Context, now: Long) {
        val armed = armedTargetMs
        if (armed <= 0L || armed > now) return
        armedTargetMs = 0L
        synchronized(announcedTargets) {
            if (!announcedTargets.add(armed)) return
            // Bound the dedupe set; targets are one-shot.
            if (announcedTargets.size > 64) {
                announcedTargets.retainAll(setOf(armed))
            }
        }
        Actions.haptic(context)
        CompletionSounds.startAlarm(
            context, CompletionSound.COUNTDOWN_DONE,
            enabled = Prefs.completionSoundEnabled)
    }

    /** Toolbox tap: bring a dismissed pill back. */
    fun reopen(context: Context): Boolean {
        Prefs.init(context)
        val present = IslandState.state.value.cards.any {
            it.id == "countdown" }
        if (present && !Prefs.countdownDismissed) return false
        if (CountdownLogic.pick(
                Prefs.countdowns, Prefs.countdownSelectedAtMs,
                System.currentTimeMillis()) == null
        ) return false
        Prefs.countdownDismissed = false
        Prefs.countdownEnabled = true
        check(context)
        return IslandState.state.value.cards.any {
            it.id == "countdown" }
    }

    /** List tap: this countdown becomes the pill. */
    fun reactivate(context: Context, atMs: Long): Boolean {
        Prefs.init(context)
        Prefs.countdownSelectedAtMs = atMs
        Prefs.countdownDismissed = false
        Prefs.countdownEnabled = true
        check(context)
        return IslandState.state.value.cards.any {
            it.id == "countdown" }
    }

    /** Just added: selected, not dismissed, pill shows. */
    fun onAdded(context: Context, atMs: Long) {
        reactivate(context, atMs)
    }

    /** Swipe dismiss: hide pill only. List/memory kept,
     *  persisted; reactivate via toolbox tile or list tap. */
    fun onDismissed(context: Context) {
        CompletionSounds.stop()
        Prefs.init(context)
        Prefs.countdownDismissed = true
        wasPresent = false
        // Dismissed before its moment: no chime later.
        armedTargetMs = 0L
        DiagLog.log(DiagLog.STATE,
            "countdown dismissed pill hidden list kept " +
                "items=${Prefs.countdowns.size}")
    }

    /** Called on heartbeat + settings change. Default off:
     *  publishes nothing unless the user opted in. */
    fun check(context: Context) {
        try {
            checkInner(context)
        } catch (t: Throwable) {
            DiagLog.log(
                DiagLog.STATE,
                "countdown check FAILED ${t.javaClass.simpleName}"
            )
        }
    }

    private fun checkInner(context: Context) {
        Prefs.init(context)
        val now = System.currentTimeMillis()
        val next = CountdownLogic.pick(
            Prefs.countdowns, Prefs.countdownSelectedAtMs, now)
        val present = IslandState.state.value.cards.any {
            it.id == "countdown" }
        // The armed countdown's moment just passed (next
        // is now a later one or none): chime once. Only
        // while the feature is on and not dismissed.
        if (Prefs.countdownEnabled &&
            !Prefs.countdownDismissed
        ) {
            maybeChime(context, now)
        } else {
            armedTargetMs = 0L
        }
        // Inference fallback (dismiss paths that bypass
        // onDismissed): present -> gone while enabled = dismiss.
        if (wasPresent && !present && next != null &&
            Prefs.countdownEnabled && !Prefs.countdownDismissed
        ) {
            Prefs.countdownDismissed = true
        }
        if (!CountdownLogic.shouldShow(
                Prefs.countdownEnabled,
                Prefs.countdownDismissed, next)
        ) {
            wasPresent = false
            if (next == null) {
                // Nothing future: reset so a later add shows.
                Prefs.countdownDismissed = false
                Prefs.countdownSelectedAtMs = 0L
                if (present) IslandState.removeCardNow("countdown")
            }
            return
        }
        val item = next!!
        wasPresent = true
        armedTargetMs = item.second
        IslandState.upsertCard(
            CardData(
                type = CardType.COUNTDOWN, id = "countdown",
                title = CountdownLogic.displayTitle(
                    item.first, item.second, now),
                subtitle = CountdownLogic.remainingLabel(
                    item.second, now) + " · " +
                    CountdownLogic.whenLabel(item.second, now),
                accent = Color(0xFFFF9F0A),
                extra = mapOf(
                    "pillText" to CountdownLogic.pillLabel(
                        item.first, item.second, now),
                    "countdownAtMs" to item.second.toString()),
                isOngoing = true
            ),
            stealIfNew = false
        )
    }
}

/**
 * Storage (v4.2.33): file-manager tabs All / Photos /
 * Links / Documents in the toolbox HUD. Derived, no
 * migration: Photos/Documents come from saved scans,
 * Links (and document-ref notes) from pin history —
 * so a scan's direct Save (text/link/doc note into
 * pinHistory) surfaces here automatically. Explicit
 * refs can also be saved via [ToolboxHub.saveToStorage]
 * (Prefs.storageRefs, local only, never backed up);
 * derived + explicit are merged and deduped by ref.
 */
object StorageLogic {
    enum class Tab { ALL, PHOTOS, LINKS, DOCUMENTS }
    enum class PinKind { LINK, DOCUMENT, NOTE }

    data class Entry(
        val kind: String, // "link" | "photo" | "document"
        val title: String,
        val ref: String, // URL or content/file URI
        val addedMs: Long
    )

    const val MAX = 100

    private val URL_RE = Regex(
        """(?i)\b(?:https?://|www\.)[^\s<>"']+""")
    private val URI_RE = Regex(
        """(?i)\b(?:content|file)://[^\s<>"']+""")
    private val DOC_FILE_RE = Regex(
        """(?i)[\w .()\-]+\.(?:pdf|docx?|xlsx?|pptx?|txt|rtf|odt)\b""")

    /** First URL in [text], trailing punctuation trimmed;
     *  www. links get https:// so they can open. */
    fun extractUrl(text: String): String? {
        val raw = URL_RE.find(text)?.value ?: return null
        val clean = raw.trimEnd('.', ',', ';', ':', '!', '?',
            ')', ']', '}', '"', '\'')
        if (clean.isBlank()) return null
        return if (clean.startsWith("www.", true)) {
            "https://$clean"
        } else clean
    }

    fun extractUri(text: String): String? =
        URI_RE.find(text)?.value?.trimEnd(
            '.', ',', ';', ')', ']', '"', '\'')

    /** How a saved pin surfaces in Storage. Plain notes
     *  stay notes (not Storage); links and document
     *  references (URI, doc filename, "Document: …" /
     *  "Saved document …" notes) appear in their tab. */
    fun classifyPin(text: String): PinKind = when {
        extractUrl(text) != null -> PinKind.LINK
        extractUri(text) != null -> PinKind.DOCUMENT
        DOC_FILE_RE.containsMatchIn(text) -> PinKind.DOCUMENT
        text.trimStart().startsWith("Document", true) ->
            PinKind.DOCUMENT
        text.trimStart().startsWith("Saved document", true) ->
            PinKind.DOCUMENT
        else -> PinKind.NOTE
    }

    /** Short row title for a link/document pin. */
    fun pinTitle(text: String): String {
        val url = extractUrl(text)
        if (url != null) {
            val host = url.substringAfter("://")
                .substringBefore('/').substringBefore('?')
                .removePrefix("www.")
            val before = text.substringBefore(
                URL_RE.find(text)?.value ?: "")
                .trim().trimEnd(':', '-', '·')
            return before.ifBlank { host.ifBlank { "Link" } }
        }
        // Doc-ref note: "Scan (3 pages) · content://…"
        val uri = extractUri(text)
        if (uri != null) {
            val before = text.substringBefore(uri)
                .trim().trimEnd('·', ':', '-').trim()
            if (before.isNotBlank()) return before.take(60)
        }
        val doc = DOC_FILE_RE.find(text)?.value?.trim()
        if (doc != null) {
            return ScanLogic.displayTitle(doc)
        }
        return text.lineSequence().firstOrNull()
            ?.trim()?.take(60)?.ifBlank { "Document" }
            ?: "Document"
    }

    fun tabOf(kind: String): Tab = when (kind.lowercase()) {
        "photo", "image" -> Tab.PHOTOS
        "link" -> Tab.LINKS
        else -> Tab.DOCUMENTS
    }

    fun added(bin: List<Entry>, entry: Entry): List<Entry> {
        if (entry.ref.isBlank()) return bin
        return (listOf(entry) +
            bin.filter { it.ref != entry.ref }).take(MAX)
    }

    fun removed(bin: List<Entry>, ref: String): List<Entry> =
        bin.filter { it.ref != ref }

    private fun esc(s: String): String = s
        .replace("\\", "\\\\").replace("\t", "\\t")
        .replace("\n", "\\n").replace("\r", "\\r")

    private fun unesc(s: String): String {
        val out = StringBuilder()
        var i = 0
        while (i < s.length) {
            if (s[i] == '\\' && i + 1 < s.length) {
                when (s[i + 1]) {
                    't' -> out.append('\t')
                    'n' -> out.append('\n')
                    'r' -> out.append('\r')
                    else -> out.append(s[i + 1])
                }
                i += 2
            } else {
                out.append(s[i]); i++
            }
        }
        return out.toString()
    }

    fun encode(list: List<Entry>): String =
        list.joinToString("\n") {
            listOf(
                esc(it.kind), esc(it.title), esc(it.ref),
                it.addedMs.toString()
            ).joinToString("\t")
        }

    fun decode(stored: String): List<Entry> {
        if (stored.isBlank()) return emptyList()
        return stored.split("\n").mapNotNull { line ->
            val parts = line.split("\t")
            if (parts.size != 4) return@mapNotNull null
            val ref = unesc(parts[2])
            if (ref.isBlank()) return@mapNotNull null
            Entry(
                unesc(parts[0]), unesc(parts[1]), ref,
                parts[3].toLongOrNull() ?: 0L)
        }.distinctBy { it.ref }.take(MAX)
    }
}

/**
 * Gully Cricket persistence: the whole match in one prefs
 * string. Format (v1):
 *   teamA|teamB|maxOvers|maxWickets|innings1;innings2
 * each innings = comma events, event = runs + flags
 * (w = wicket, d = wide, n = no-ball). Team names escape
 * \ | ; , and newlines. Malformed stored text decodes to
 * a fresh match, never a crash.
 */
object GullyCricketStateCodec {
    private fun esc(s: String): String = s
        .replace("\\", "\\\\").replace("|", "\\|")
        .replace(";", "\\;").replace(",", "\\,")
        .replace("\n", "\\n").replace("\r", "\\r")

    private fun unesc(s: String): String {
        val out = StringBuilder(); var i = 0
        while (i < s.length) {
            if (s[i] == '\\' && i + 1 < s.length) {
                out.append(
                    when (s[i + 1]) {
                        'n' -> '\n'; 'r' -> '\r'
                        else -> s[i + 1]
                    }); i += 2
            } else { out.append(s[i]); i++ }
        }
        return out.toString()
    }

    /** Split on unescaped [sep], keeping escapes intact. */
    private fun splitEscaped(s: String, sep: Char): List<String> {
        val parts = mutableListOf<String>()
        val cur = StringBuilder(); var i = 0
        while (i < s.length) {
            when {
                s[i] == '\\' && i + 1 < s.length -> {
                    cur.append(s[i]); cur.append(s[i + 1]); i += 2
                }
                s[i] == sep -> {
                    parts += cur.toString(); cur.clear(); i++
                }
                else -> { cur.append(s[i]); i++ }
            }
        }
        parts += cur.toString()
        return parts
    }

    fun encode(state: GullyCricketLogic.MatchState): String {
        val innings = state.innings.joinToString(";") { inn ->
            inn.events.joinToString(",") { e ->
                buildString {
                    append(e.runs)
                    if (e.wicket) append('w')
                    when (e.extra) {
                        GullyCricketLogic.Extra.WIDE -> append('d')
                        GullyCricketLogic.Extra.NO_BALL -> append('n')
                        GullyCricketLogic.Extra.NONE -> Unit
                    }
                    if (e.extra !=
                        GullyCricketLogic.Extra.NONE &&
                        e.countsBall) append('b')
                }
            }
        }
        return listOf(
            esc(state.teamA), esc(state.teamB),
            state.maxOvers.toString(),
            state.maxWickets.toString(), innings,
            state.rules.encode()
        ).joinToString("|")
    }

    fun decode(stored: String): GullyCricketLogic.MatchState {
        if (stored.isBlank()) return GullyCricketLogic.newMatch()
        return try {
            val parts = splitEscaped(stored, '|')
            if (parts.size !in 5..6) {
                return GullyCricketLogic.newMatch()
            }
            val teamA = unesc(parts[0]).ifBlank { "Team A" }
            val teamB = unesc(parts[1]).ifBlank { "Team B" }
            val rules = if (parts.size == 6)
                GullyCricketLogic.Rules.decode(parts[5])
            else GullyCricketLogic.Rules(
                overs = parts[2].toIntOrNull() ?: 6,
                playersPerTeam =
                    (parts[3].toIntOrNull() ?: 10) + 1)
            val base = GullyCricketLogic.newMatch(
                teamA, teamB, rules = rules)
            val inningsTexts = splitEscaped(parts[4], ';')
                .take(2)
            val innings = inningsTexts.mapIndexed { idx, text ->
                val events = if (text.isBlank()) emptyList()
                else splitEscaped(text, ',').mapNotNull { code ->
                    val runs = code.takeWhile { it.isDigit() }
                        .toIntOrNull() ?: return@mapNotNull null
                    val extra = when {
                        'd' in code ->
                            GullyCricketLogic.Extra.WIDE
                        'n' in code ->
                            GullyCricketLogic.Extra.NO_BALL
                        else -> GullyCricketLogic.Extra.NONE
                    }
                    GullyCricketLogic.BallEvent(
                        runs = runs.coerceIn(0, 13),
                        wicket = 'w' in code,
                        extra = extra,
                        countsBall = extra ==
                            GullyCricketLogic.Extra.NONE ||
                            'b' in code)
                }
                GullyCricketLogic.Innings(
                    if (idx == 0) teamA else teamB, events,
                    ballsPerOver = rules.ballsPerOver)
            }
            if (innings.isEmpty()) base
            else base.copy(innings = innings)
        } catch (t: Throwable) {
            GullyCricketLogic.newMatch()
        }
    }
}

/** Distinct drawn tile glyphs for the Play tools: Decide
 *  uses its own wheel glyph; Cricket is a drawn bat + ball.
 *  Never a recoloured copy of another tile. */
@Composable
fun ToolboxTileGlyph(key: String, modifier: Modifier = Modifier) {
    when (key) {
        "decide" -> DecisionHelperTileGlyph(modifier)
        "cricket" -> Canvas(
            modifier.semantics {
                contentDescription = "Gully Cricket"
            }
        ) {
            val u = minOf(size.width, size.height) / 24f
            fun p(x: Float, y: Float) = Offset(x * u, y * u)
            // Bat: handle + blade, diagonal.
            drawLine(
                Color(0xFFFFD60A), p(15.5f, 3.5f), p(12.5f, 8f),
                strokeWidth = 2.4f * u, cap = StrokeCap.Round)
            val blade = Path().apply {
                moveTo(13.6f * u, 7.2f * u)
                lineTo(17f * u, 10.2f * u)
                lineTo(10.6f * u, 19.6f * u)
                quadraticTo(
                    9.4f * u, 21.2f * u, 7.8f * u, 20.2f * u)
                lineTo(5.6f * u, 18.6f * u)
                quadraticTo(
                    4.6f * u, 17.4f * u, 5.8f * u, 15.8f * u)
                close()
            }
            drawPath(blade, Color(0xFFFF9F0A))
            drawLine(
                Color(0xFF7A4A00), p(12.2f, 9.6f), p(7.4f, 17.6f),
                strokeWidth = 1.1f * u, cap = StrokeCap.Round)
            // Ball with seam, bottom right.
            drawCircle(Color(0xFFFF453A), 3.4f * u, p(18.2f, 18.2f))
            drawArc(
                Color.White, startAngle = -70f, sweepAngle = 140f,
                useCenter = false,
                topLeft = p(15.6f, 15.6f),
                size = androidx.compose.ui.geometry.Size(
                    5.2f * u, 5.2f * u),
                style = Stroke(0.9f * u))
        }
        else -> Box(modifier)
    }
}

@Composable
private fun HudBackRow(title: String) {
    Box(
        Modifier.fillMaxWidth().padding(
            horizontal = 16.dp, vertical = 10.dp)
    ) {
        Text(
            "‹ Tools", color = Color.White.copy(alpha = 0.75f),
            fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
            modifier = Modifier
                .align(Alignment.CenterStart)
                .clickable { ToolboxHub.backToGrid() }
                .padding(6.dp))
        Text(
            title, color = Color.White, fontSize = 16.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.align(Alignment.Center))
    }
}

/** Gully Cricket HUD mode: state persisted on every ball,
 *  scorecard shared as plain text (WhatsApp etc.).
 *  v4.2.78: content-sized, NO scroll — the stadium HUD
 *  weight-fills the card; haptics differ by event. */
@Composable
fun CricketHud() {
    val context = LocalContext.current
    var state by remember {
        mutableStateOf(
            GullyCricketStateCodec.decode(Prefs.gullyCricketState))
    }
    fun update(next: GullyCricketLogic.MatchState) {
        state = next
        Prefs.gullyCricketState =
            GullyCricketStateCodec.encode(next)
    }
    Column(Modifier.fillMaxSize()) {
        HudBackRow("Gully Cricket")
        Box(Modifier.weight(1f).fillMaxWidth()) {
            GullyCricketHud(
                state = state,
                onEvent = { event ->
                    update(GullyCricketLogic.record(state, event))
                    Actions.hapticKind(
                        context,
                        when {
                            event.wicket ->
                                Actions.HapticKind.WICKET
                            event.extra ==
                                GullyCricketLogic.Extra.NONE &&
                                (event.runs == 4 ||
                                    event.runs == 6) ->
                                Actions.HapticKind.BOUNDARY
                            else -> Actions.HapticKind.TAP
                        })
                },
                onUndo = {
                    update(GullyCricketLogic.undo(state))
                    Actions.hapticKind(
                        context, Actions.HapticKind.TAP)
                },
                onNextInnings = {
                    update(
                        GullyCricketLogic.startSecondInnings(state))
                    Actions.hapticKind(
                        context, Actions.HapticKind.WIN)
                },
                onShare = { text ->
                    val send = Intent(Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(Intent.EXTRA_TEXT, text)
                    }
                    BalLaunch.startActivity(
                        context,
                        Intent.createChooser(
                            send, "Share scorecard"))
                },
                onRulesChanged = { rules, a, b ->
                    Prefs.gullyRules = rules.encode()
                    val renamed = GullyCricketLogic
                        .renameTeams(state, a, b)
                    update(GullyCricketLogic
                        .applyRulesIfFresh(renamed, rules))
                    Actions.hapticKind(
                        context, Actions.HapticKind.TAP)
                },
                onReset = {
                    update(
                        GullyCricketLogic.newMatch(
                            state.teamA, state.teamB,
                            rules = GullyCricketLogic.Rules
                                .decode(Prefs.gullyRules)
                                .takeIf {
                                    Prefs.gullyRules
                                        .isNotBlank() }
                                ?: state.rules))
                    Actions.hapticKind(
                        context, Actions.HapticKind.TAP)
                })
        }
    }
}

/** Decide HUD mode: wheel names persisted (blank by
 *  default — owner rule, no prefilled names).
 *  v4.2.78: differentiated haptics (ticks are feather
 *  pulses, throttled, never the user's multi-tap pattern)
 *  + quiet tick/win sounds via CompletionSounds. */
@Composable
fun DecideHud() {
    val context = LocalContext.current
    // Throttle state lives outside composition values so
    // tick storms never recompose the HUD.
    val lastTickAt = remember { longArrayOf(0L) }
    val lastTickSoundAt = remember { longArrayOf(0L) }
    Column(Modifier.fillMaxSize()) {
        HudBackRow(DecisionHelper.TILE_LABEL)
        Box(
            Modifier.weight(1f).fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 4.dp)
        ) {
            DecisionHelperPanel(
                initialNames = DecisionHelperLogic
                    .decodeNames(Prefs.decideNames),
                onNamesChanged = { names ->
                    Prefs.decideNames =
                        DecisionHelperLogic.encodeNames(names)
                },
                initialTeamMembers = DecisionHelperLogic
                    .decodeNames(Prefs.decideTeamMembers),
                onTeamMembersChanged = { members ->
                    Prefs.decideTeamMembers =
                        DecisionHelperLogic
                            .encodeNames(members)
                },
                // Per-mode content height: island springs
                // between modes, no void, no congestion.
                onContentHeight = { dp ->
                    val dm = context.resources.displayMetrics
                    ToolboxHub.setHudHeight(
                        HudLogic.decideHeightDp(
                            dp, dm.heightPixels / dm.density))
                },
                onHaptic = { kind ->
                    when (kind) {
                        DecisionHaptic.TICK -> {
                            val now =
                                android.os.SystemClock
                                    .elapsedRealtime()
                            if (now - lastTickAt[0] >= 45L) {
                                lastTickAt[0] = now
                                Actions.hapticKind(
                                    context,
                                    Actions.HapticKind.TICK)
                            }
                        }
                        DecisionHaptic.WIN ->
                            Actions.hapticKind(
                                context, Actions.HapticKind.WIN)
                        DecisionHaptic.FLIP ->
                            Actions.hapticKind(
                                context, Actions.HapticKind.FLIP)
                        DecisionHaptic.ROLL ->
                            Actions.hapticKind(
                                context, Actions.HapticKind.ROLL)
                        DecisionHaptic.TAP ->
                            Actions.hapticKind(
                                context, Actions.HapticKind.TAP)
                    }
                },
                onSound = { sound ->
                    when (sound) {
                        DecisionSound.TICK -> {
                            val now =
                                android.os.SystemClock
                                    .elapsedRealtime()
                            if (now - lastTickSoundAt[0] >= 90L) {
                                lastTickSoundAt[0] = now
                                CompletionSounds.play(
                                    context,
                                    CompletionSound.DECIDE_TICK,
                                    enabled = Prefs
                                        .completionSoundEnabled)
                            }
                        }
                        DecisionSound.WIN ->
                            CompletionSounds.play(
                                context,
                                CompletionSound.DECIDE_WIN,
                                enabled = Prefs
                                    .completionSoundEnabled)
                        else -> Unit
                    }
                })
        }
    }
}

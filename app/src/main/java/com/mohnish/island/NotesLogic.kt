package com.mohnish.island

import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Notes (ColorOS Notes reference, HUD edition): pure model +
 * logic, unit-testable, no Android types. A note is a title,
 * paragraph blocks (style / list kind / indent / align /
 * font / size / colour + inline span marks), attachments
 * (photo / file / doodle / voice) and table blocks
 * (spreadsheet, values only). Locked notes store only an
 * AES-GCM cipher of the payload (PIN-derived key) — title,
 * body and attachments are not readable at rest.
 * Local only: never in the settings backup allowlist.
 */
object NotesLogic {

    enum class ParaStyle(val label: String, val sizeSp: Int) {
        TITLE("Title", 24), SUBTITLE("Subtitle", 18),
        HEADING("Heading", 17), BODY("Body", 15),
        NOTE("Note", 13)
    }

    enum class BlockKind { TEXT, CHECK, BULLET, NUMBER, TABLE }
    enum class Align { START, CENTER, END }

    /** Inline marks over [start, end) of a block's text.
     *  colour/highlight are ARGB longs, 0 = none. size 0 =
     *  paragraph size. font 0 default, 1 serif, 2 mono,
     *  3 cursive. */
    data class SpanMark(
        val start: Int, val end: Int,
        val bold: Boolean = false,
        val italic: Boolean = false,
        val underline: Boolean = false,
        val strike: Boolean = false,
        val highlight: Long = 0L,
        val color: Long = 0L,
        val size: Int = 0,
        val font: Int = 0
    )

    data class NoteBlock(
        val id: String,
        val text: String = "",
        val style: ParaStyle = ParaStyle.BODY,
        val kind: BlockKind = BlockKind.TEXT,
        val checked: Boolean = false,
        val indent: Int = 0,
        val align: Align = Align.START,
        val font: Int = 0,
        val size: Int = 0,
        val color: Long = 0L,
        val spans: List<SpanMark> = emptyList(),
        /** TABLE blocks: rows of cells, values only. */
        val table: List<List<String>> = emptyList()
    )

    data class Attachment(
        val id: String,
        /** PHOTO | FILE | DOODLE | VOICE */
        val kind: String,
        /** Absolute file path inside app storage. */
        val ref: String,
        val title: String = "",
        /** VOICE: "durationMs|amp,amp,…" (amps 0..100). */
        val meta: String = ""
    )

    data class NoteItem(
        val id: String,
        val title: String = "",
        val blocks: List<NoteBlock> = listOf(
            NoteBlock("b0")),
        val attachments: List<Attachment> = emptyList(),
        val createdMs: Long = 0L,
        val modifiedMs: Long = 0L,
        val pinned: Boolean = false,
        val folder: String = "",
        val skin: Int = 0,
        val reminderMs: Long = 0L,
        /** Non-blank = locked; payload lives only here. */
        val lockedCipher: String = ""
    ) {
        val locked: Boolean get() = lockedCipher.isNotBlank()
    }

    const val MAX_NOTES = 200
    const val MAX_BLOCKS = 200
    const val MAX_BLOCK_CHARS = 10_000
    const val MAX_ATTACHMENTS = 20
    const val MAX_TABLE_COLS = 6
    const val MAX_TABLE_ROWS = 30
    const val MAX_VOICE_MS = 5 * 60 * 1000L
    const val MAX_FILE_BYTES = 25L * 1024 * 1024
    val DEFAULT_FOLDERS =
        listOf("Personal", "Work", "Study", "Ideas")
    /** Skin names; colours live in the HUD. */
    val SKINS = listOf(
        "Midnight", "Amber", "Forest", "Ocean",
        "Plum", "Rose", "Slate")

    fun newId(prefix: String, nowMs: Long, salt: Int): String =
        prefix + "_" + nowMs.toString(36) + "_" +
            (salt and 0xFFFF).toString(36)

    fun blankNote(
        id: String, nowMs: Long, folder: String = "",
        skin: Int = 0, checklist: Boolean = false
    ): NoteItem = NoteItem(
        id = id,
        blocks = listOf(
            NoteBlock(
                id + "_b0",
                kind = if (checklist) BlockKind.CHECK
                else BlockKind.TEXT)),
        createdMs = nowMs, modifiedMs = nowMs,
        folder = folder, skin = skin
    )

    /** A brand-new note with nothing in it is discarded,
     *  never saved as clutter. */
    fun isEmpty(note: NoteItem): Boolean =
        !note.locked && note.title.isBlank() &&
            note.attachments.isEmpty() &&
            note.blocks.all {
                it.text.isBlank() &&
                    it.table.all { row ->
                        row.all { c -> c.isBlank() }
                    }
            }

    fun displayTitle(note: NoteItem): String = when {
        note.locked -> "Locked note"
        note.title.isNotBlank() -> note.title.trim()
        else -> note.blocks.firstOrNull {
            it.text.isNotBlank()
        }?.text?.trim()?.lineSequence()?.firstOrNull()
            ?.take(60)?.ifBlank { null }
            ?: note.attachments.firstOrNull()?.title
                ?.ifBlank { null }
            ?: "Untitled"
    }

    /** List preview: body lines after the title line. */
    fun preview(note: NoteItem): String {
        if (note.locked) return "Locked"
        val lines = note.blocks
            .filter { it.kind != BlockKind.TABLE }
            .map { it.text.trim() }
            .filter { it.isNotBlank() }
        val body = if (note.title.isBlank() &&
            lines.isNotEmpty()
        ) lines.drop(1) else lines
        val checks = note.blocks.count {
            it.kind == BlockKind.CHECK && it.text.isNotBlank()
        }
        val text = body.joinToString("  ·  ")
        return when {
            text.isNotBlank() -> text.take(140)
            checks > 0 -> "$checks to-do" +
                if (checks == 1) "" else "s"
            note.attachments.isNotEmpty() ->
                note.attachments.joinToString("  ·  ") {
                    it.title.ifBlank { it.kind.lowercase() }
                }.take(140)
            else -> "No additional text"
        }
    }

    /** (done, total) checklist progress. */
    fun checkProgress(note: NoteItem): Pair<Int, Int> {
        val items = note.blocks.filter {
            it.kind == BlockKind.CHECK
        }
        return items.count { it.checked } to items.size
    }

    fun wordCount(note: NoteItem): Int {
        val all = note.title + " " + note.blocks
            .joinToString(" ") { it.text }
        return all.split(Regex("\\s+"))
            .count { it.isNotBlank() }
    }

    /** Plain text for share / pin-to-island / smart pen. */
    fun plainText(note: NoteItem): String {
        if (note.locked) return ""
        val out = StringBuilder()
        if (note.title.isNotBlank()) {
            out.append(note.title.trim()).append("\n\n")
        }
        var number = 0
        for (b in note.blocks) {
            when (b.kind) {
                BlockKind.CHECK -> out.append(
                    if (b.checked) "☑ " else "☐ ")
                BlockKind.BULLET -> out.append("• ")
                BlockKind.NUMBER -> out.append("${++number}. ")
                BlockKind.TABLE -> {
                    b.table.forEach { row ->
                        out.append(
                            row.joinToString(" | ")).append('\n')
                    }
                    continue
                }
                BlockKind.TEXT -> number = 0
            }
            if (b.kind != BlockKind.NUMBER &&
                b.kind != BlockKind.BULLET &&
                b.kind != BlockKind.CHECK
            ) number = 0
            out.append(b.text).append('\n')
        }
        return out.toString().trim()
    }

    // ---- list: search / sort / folders ----

    enum class SortOrder { RECENT, AZ, CREATED }

    fun visible(
        notes: List<NoteItem>, query: String,
        folder: String, sort: SortOrder
    ): List<NoteItem> {
        val q = query.trim().lowercase()
        val filtered = notes.filter { n ->
            (folder.isBlank() || n.folder == folder) &&
                (q.isBlank() || (!n.locked && (
                    n.title.lowercase().contains(q) ||
                        n.folder.lowercase().contains(q) ||
                        n.blocks.any {
                            it.text.lowercase().contains(q)
                        })))
        }
        val bySort: Comparator<NoteItem> = when (sort) {
            SortOrder.RECENT ->
                compareByDescending { it.modifiedMs }
            SortOrder.CREATED ->
                compareByDescending { it.createdMs }
            SortOrder.AZ -> compareBy {
                displayTitle(it).lowercase()
            }
        }
        // Pinned always first, then the chosen order.
        return filtered.sortedWith(
            compareByDescending<NoteItem> { it.pinned }
                .then(bySort))
    }

    fun upsert(
        notes: List<NoteItem>, note: NoteItem
    ): List<NoteItem> =
        (listOf(note) + notes.filter { it.id != note.id })
            .take(MAX_NOTES)

    fun removed(
        notes: List<NoteItem>, id: String
    ): List<NoteItem> = notes.filter { it.id != id }

    // ---- block editing (pure transitions) ----

    /** Adjust span marks after a text edit, using the
     *  common prefix/suffix diff. Marks fully inside the
     *  replaced range drop; marks after it shift. */
    fun adjustSpans(
        spans: List<SpanMark>, oldText: String,
        newText: String
    ): List<SpanMark> {
        if (oldText == newText) return spans
        var prefix = 0
        val maxPrefix = minOf(oldText.length, newText.length)
        while (prefix < maxPrefix &&
            oldText[prefix] == newText[prefix]
        ) prefix++
        var suffix = 0
        while (suffix < maxPrefix - prefix &&
            oldText[oldText.length - 1 - suffix] ==
            newText[newText.length - 1 - suffix]
        ) suffix++
        val oldEnd = oldText.length - suffix
        val delta = newText.length - oldText.length
        return spans.mapNotNull { s ->
            when {
                s.end <= prefix -> s
                s.start >= oldEnd -> s.copy(
                    start = s.start + delta,
                    end = s.end + delta)
                s.start < prefix && s.end > oldEnd ->
                    s.copy(end = s.end + delta)
                s.start < prefix -> s.copy(end = prefix)
                s.end > oldEnd -> s.copy(
                    start = prefix + (newText.length -
                        suffix - prefix),
                    end = s.end + delta)
                else -> null
            }
        }.filter { it.end > it.start }
            .map {
                it.copy(
                    start = it.start.coerceIn(
                        0, newText.length),
                    end = it.end.coerceIn(0, newText.length))
            }.filter { it.end > it.start }
    }

    /** Toggle one mark kind over [start, end). If every
     *  char already has it, remove it; else apply to the
     *  whole range (splitting existing marks). */
    fun toggleMark(
        spans: List<SpanMark>, start: Int, end: Int,
        kind: String, textLength: Int
    ): List<SpanMark> {
        val s0 = start.coerceIn(0, textLength)
        val e0 = end.coerceIn(s0, textLength)
        if (e0 <= s0) return spans
        fun has(s: SpanMark): Boolean = when (kind) {
            "bold" -> s.bold
            "italic" -> s.italic
            "underline" -> s.underline
            "strike" -> s.strike
            "highlight" -> s.highlight != 0L
            else -> false
        }
        val covered = BooleanArray(e0 - s0)
        spans.filter { has(it) }.forEach { s ->
            for (i in maxOf(s.start, s0) until
                minOf(s.end, e0)) covered[i - s0] = true
        }
        val allOn = covered.all { it }
        // Split existing marks at the range edges.
        val split = spans.flatMap { s ->
            val parts = mutableListOf<SpanMark>()
            if (s.start < s0) parts += s.copy(
                end = minOf(s.end, s0))
            if (s.end > e0) parts += s.copy(
                start = maxOf(s.start, e0))
            val midStart = maxOf(s.start, s0)
            val midEnd = minOf(s.end, e0)
            if (midEnd > midStart) {
                parts += s.copy(start = midStart, end = midEnd)
            }
            parts.filter { it.end > it.start }
        }
        val out = split.map { s ->
            if (s.start >= s0 && s.end <= e0) {
                when (kind) {
                    "bold" -> s.copy(bold = !allOn)
                    "italic" -> s.copy(italic = !allOn)
                    "underline" -> s.copy(underline = !allOn)
                    "strike" -> s.copy(strike = !allOn)
                    "highlight" -> s.copy(
                        highlight = if (allOn) 0L
                        else HIGHLIGHT_ARGB)
                    else -> s
                }
            } else s
        }.toMutableList()
        if (!allOn) {
            // Fill gaps not covered by any mark.
            val coveredAny = BooleanArray(e0 - s0)
            out.filter { it.start >= s0 && it.end <= e0 }
                .forEach { s ->
                    for (i in s.start until s.end) {
                        coveredAny[i - s0] = true
                    }
                }
            var i = 0
            while (i < coveredAny.size) {
                if (!coveredAny[i]) {
                    var j = i
                    while (j < coveredAny.size &&
                        !coveredAny[j]) j++
                    out += when (kind) {
                        "bold" -> SpanMark(
                            s0 + i, s0 + j, bold = true)
                        "italic" -> SpanMark(
                            s0 + i, s0 + j, italic = true)
                        "underline" -> SpanMark(
                            s0 + i, s0 + j, underline = true)
                        "strike" -> SpanMark(
                            s0 + i, s0 + j, strike = true)
                        "highlight" -> SpanMark(
                            s0 + i, s0 + j,
                            highlight = HIGHLIGHT_ARGB)
                        else -> SpanMark(s0 + i, s0 + j)
                    }
                    i = j
                } else i++
            }
        }
        return mergeSpans(out)
    }

    /** Set colour/size/font over a range (0 clears). */
    fun setSpanAttr(
        spans: List<SpanMark>, start: Int, end: Int,
        textLength: Int, color: Long? = null,
        size: Int? = null, font: Int? = null
    ): List<SpanMark> {
        val s0 = start.coerceIn(0, textLength)
        val e0 = end.coerceIn(s0, textLength)
        if (e0 <= s0) return spans
        val split = spans.flatMap { s ->
            val parts = mutableListOf<SpanMark>()
            if (s.start < s0) parts += s.copy(
                end = minOf(s.end, s0))
            if (s.end > e0) parts += s.copy(
                start = maxOf(s.start, e0))
            val ms = maxOf(s.start, s0)
            val me = minOf(s.end, e0)
            if (me > ms) parts += s.copy(start = ms, end = me)
            parts.filter { it.end > it.start }
        }
        val out = split.map { s ->
            if (s.start >= s0 && s.end <= e0) s.copy(
                color = color ?: s.color,
                size = size ?: s.size,
                font = font ?: s.font)
            else s
        }.toMutableList()
        val coveredAny = BooleanArray(e0 - s0)
        out.filter { it.start >= s0 && it.end <= e0 }
            .forEach { s ->
                for (i in s.start until s.end) {
                    coveredAny[i - s0] = true
                }
            }
        var i = 0
        while (i < coveredAny.size) {
            if (!coveredAny[i]) {
                var j = i
                while (j < coveredAny.size &&
                    !coveredAny[j]) j++
                out += SpanMark(
                    s0 + i, s0 + j,
                    color = color ?: 0L,
                    size = size ?: 0, font = font ?: 0)
                i = j
            } else i++
        }
        return mergeSpans(out)
    }

    fun mergeSpans(spans: List<SpanMark>): List<SpanMark> {
        val clean = spans.filter {
            it.end > it.start && (it.bold || it.italic ||
                it.underline || it.strike ||
                it.highlight != 0L || it.color != 0L ||
                it.size != 0 || it.font != 0)
        }.sortedBy { it.start }
        val out = mutableListOf<SpanMark>()
        for (s in clean) {
            val last = out.lastOrNull()
            if (last != null && last.end == s.start &&
                last.copy(start = 0, end = 0) ==
                s.copy(start = 0, end = 0)
            ) {
                out[out.lastIndex] = last.copy(end = s.end)
            } else out += s
        }
        return out
    }

    const val HIGHLIGHT_ARGB = 0x66FFD60AL

    /** Enter inside a block: split at [cursor]. List
     *  blocks continue their kind; Enter on an empty list
     *  item exits the list instead of splitting. Returns
     *  (blocks, focusIndex, focusCursor). */
    fun splitBlock(
        blocks: List<NoteBlock>, index: Int, cursor: Int,
        newBlockId: String
    ): Triple<List<NoteBlock>, Int, Int> {
        val b = blocks.getOrNull(index)
            ?: return Triple(blocks, index, cursor)
        val isList = b.kind == BlockKind.CHECK ||
            b.kind == BlockKind.BULLET ||
            b.kind == BlockKind.NUMBER
        if (isList && b.text.isBlank()) {
            val out = blocks.toMutableList()
            out[index] = b.copy(
                kind = BlockKind.TEXT, checked = false,
                indent = 0)
            return Triple(out, index, 0)
        }
        if (blocks.size >= MAX_BLOCKS) {
            return Triple(blocks, index, cursor)
        }
        val at = cursor.coerceIn(0, b.text.length)
        val head = b.copy(
            text = b.text.substring(0, at),
            spans = b.spans.mapNotNull { s ->
                if (s.start >= at) null
                else s.copy(end = minOf(s.end, at))
            }.filter { it.end > it.start })
        val tail = b.copy(
            id = newBlockId,
            text = b.text.substring(at),
            checked = false,
            // Heading/title Enter drops to Body (ColorOS).
            style = if (b.style == ParaStyle.TITLE ||
                b.style == ParaStyle.HEADING ||
                b.style == ParaStyle.SUBTITLE
            ) ParaStyle.BODY else b.style,
            spans = b.spans.mapNotNull { s ->
                if (s.end <= at) null
                else s.copy(
                    start = maxOf(s.start, at) - at,
                    end = s.end - at)
            }.filter { it.end > it.start })
        val out = blocks.toMutableList()
        out[index] = head
        out.add(index + 1, tail)
        return Triple(out, index + 1, 0)
    }

    /** Backspace at block start: merge into previous text
     *  block (never into a table). Returns null = no merge. */
    fun mergeWithPrevious(
        blocks: List<NoteBlock>, index: Int
    ): Pair<List<NoteBlock>, Int>? {
        if (index <= 0) return null
        val prev = blocks[index - 1]
        val cur = blocks[index]
        if (prev.kind == BlockKind.TABLE ||
            cur.kind == BlockKind.TABLE) return null
        val joinAt = prev.text.length
        val merged = prev.copy(
            text = prev.text + cur.text,
            spans = mergeSpans(
                prev.spans + cur.spans.map {
                    it.copy(
                        start = it.start + joinAt,
                        end = it.end + joinAt)
                }))
        val out = blocks.toMutableList()
        out[index - 1] = merged
        out.removeAt(index)
        return out to joinAt
    }

    /** Display number for NUMBER blocks (1-based within a
     *  consecutive run at the same indent). */
    fun numberAt(blocks: List<NoteBlock>, index: Int): Int {
        val b = blocks.getOrNull(index) ?: return 1
        var n = 1
        var i = index - 1
        while (i >= 0) {
            val p = blocks[i]
            if (p.kind != BlockKind.NUMBER ||
                p.indent != b.indent) break
            n++; i--
        }
        return n
    }

    fun tableResized(
        table: List<List<String>>, rows: Int, cols: Int
    ): List<List<String>> {
        val r = rows.coerceIn(1, MAX_TABLE_ROWS)
        val c = cols.coerceIn(1, MAX_TABLE_COLS)
        return List(r) { i ->
            List(c) { j ->
                table.getOrNull(i)?.getOrNull(j) ?: ""
            }
        }
    }

    // ---- find in note ----

    data class FindHit(
        val blockIndex: Int, val start: Int, val end: Int)

    fun findHits(note: NoteItem, query: String): List<FindHit> {
        val q = query.trim().lowercase()
        if (q.isEmpty() || note.locked) return emptyList()
        val out = mutableListOf<FindHit>()
        note.blocks.forEachIndexed { bi, b ->
            val hay = b.text.lowercase()
            var from = 0
            while (true) {
                val at = hay.indexOf(q, from)
                if (at < 0) break
                out += FindHit(bi, at, at + q.length)
                from = at + q.length
            }
        }
        return out
    }

    // ---- undo / redo ----

    class UndoStack<T>(private val cap: Int = 50) {
        private val undo = ArrayDeque<T>()
        private val redo = ArrayDeque<T>()
        val canUndo: Boolean get() = undo.isNotEmpty()
        val canRedo: Boolean get() = redo.isNotEmpty()
        /** Record [previous] before a change. */
        fun push(previous: T) {
            undo.addLast(previous)
            while (undo.size > cap) undo.removeFirst()
            redo.clear()
        }
        fun undo(current: T): T? {
            val prev = undo.removeLastOrNull() ?: return null
            redo.addLast(current)
            return prev
        }
        fun redo(current: T): T? {
            val next = redo.removeLastOrNull() ?: return null
            undo.addLast(current)
            return next
        }
        fun clear() { undo.clear(); redo.clear() }
    }

    // ---- Smart pen (on-device, honest subset of AI pen) ----

    fun suggestTitle(note: NoteItem): String {
        val lines = note.blocks.map { it.text.trim() }
            .filter { it.length >= 3 }
        val first = lines.firstOrNull() ?: return ""
        val sentence = first.split(
            Regex("(?<=[.!?])\\s+")).firstOrNull()
            ?.trim().orEmpty()
        val base = sentence.ifBlank { first }
        return base.take(48).trimEnd('.', ',', ';')
    }

    /** Extractive summary: sentences scored by word
     *  frequency, top ones kept in original order. */
    fun summarize(text: String, maxSentences: Int = 3): String {
        // Strip list markers (☐/☑/•/1.) — plainText adds
        // them for sharing, they are not prose and turned
        // summaries into "pen ☐pen☐paper" garbage.
        val prose = text.lines().joinToString(" ") { line ->
            line.trim()
                .removePrefix("☐ ").removePrefix("☑ ")
                .removePrefix("• ")
                .replace(Regex("^\\d+\\.\\s+"), "")
        }
        val sentences = prose
            .split(Regex("(?<=[.!?])\\s+"))
            .map { it.trim() }
            .filter { it.length >= 12 }
            .distinct()
        // Nothing summarisable (short list note): insert
        // nothing instead of echoing the note back.
        if (sentences.isEmpty()) return ""
        if (sentences.size <= maxSentences) {
            return sentences.joinToString(" ")
        }
        val freq = mutableMapOf<String, Int>()
        val stop = setOf(
            "the", "and", "for", "with", "that", "this",
            "from", "have", "will", "your", "you", "are",
            "hai", "aur", "kya", "nahi", "mera", "mein")
        sentences.forEach { s ->
            s.lowercase().split(Regex("[^a-z0-9]+"))
                .filter { it.length > 2 && it !in stop }
                .forEach { freq[it] = (freq[it] ?: 0) + 1 }
        }
        val scored = sentences.mapIndexed { i, s ->
            val words = s.lowercase()
                .split(Regex("[^a-z0-9]+"))
                .filter { it.length > 2 }
            val score = if (words.isEmpty()) 0.0 else
                words.sumOf { (freq[it] ?: 0).toDouble() } /
                    words.size
            i to score
        }
        val keep = scored.sortedByDescending { it.second }
            .take(maxSentences).map { it.first }.toSet()
        return sentences.filterIndexed { i, _ -> i in keep }
            .joinToString(" ")
    }

    /** Spacing + sentence capitalisation cleanup. */
    fun cleanUp(text: String): String {
        var t = text.replace(Regex("[ \\t]+"), " ")
            .replace(Regex(" +([,.!?;:])"), "$1")
            .replace(Regex("([,.!?;:])([A-Za-z])"), "$1 $2")
            .trim()
        t = t.replace(
            Regex("(^|[.!?]\\s+)([a-z])")) { m ->
                m.groupValues[1] +
                    m.groupValues[2].uppercase()
            }
        return t
    }

    data class Extracted(
        val links: List<String>, val phones: List<String>,
        val dates: List<String>)

    fun extract(text: String): Extracted {
        val links = Regex(
            """(?i)\b(?:https?://|www\.)[^\s<>"]+""")
            .findAll(text).map {
                it.value.trimEnd('.', ',', ';', ')')
            }.distinct().toList()
        val phones = Regex(
            """(?<!\d)(?:\+?\d[\d\s-]{8,14}\d)(?!\d)""")
            .findAll(text).map { it.value.trim() }
            .filter {
                it.count { c -> c.isDigit() } in 10..13
            }.distinct().toList()
        val dates = Regex(
            """(?i)\b\d{1,2}[-/ ](?:\d{1,2}|jan|feb|mar|apr|may|jun|jul|aug|sep|oct|nov|dec)[-/ ]\d{2,4}\b|\b(?:tomorrow|kal|today|aaj)\b""")
            .findAll(text).map { it.value }
            .distinct().toList()
        return Extracted(links, phones, dates)
    }

    /** Lines of text blocks -> checklist blocks. */
    fun toChecklist(
        blocks: List<NoteBlock>, idFor: (Int) -> String
    ): List<NoteBlock> {
        val out = mutableListOf<NoteBlock>()
        var n = 0
        for (b in blocks) {
            if (b.kind == BlockKind.TABLE ||
                b.text.isBlank()
            ) {
                if (b.kind == BlockKind.TABLE) out += b
                continue
            }
            b.text.lines().map { it.trim() }
                .filter { it.isNotEmpty() }
                .forEach { line ->
                    out += NoteBlock(
                        id = idFor(n++),
                        text = line.removePrefix("☐")
                            .removePrefix("☑")
                            .removePrefix("-")
                            .removePrefix("•").trim(),
                        kind = BlockKind.CHECK)
                }
        }
        return out.ifEmpty { blocks }
    }

    // ---- voice meta ----

    fun voiceMeta(durationMs: Long, amps: List<Int>): String =
        durationMs.coerceAtLeast(0).toString() + "|" +
            downsampleAmps(amps, 48).joinToString(",")

    fun voiceDurationMs(meta: String): Long =
        meta.substringBefore('|').toLongOrNull() ?: 0L

    fun voiceAmps(meta: String): List<Int> =
        meta.substringAfter('|', "")
            .split(',').mapNotNull { it.toIntOrNull() }
            .map { it.coerceIn(0, 100) }

    fun downsampleAmps(amps: List<Int>, bars: Int): List<Int> {
        if (amps.isEmpty()) return List(bars) { 4 }
        if (amps.size <= bars) {
            return amps.map { it.coerceIn(2, 100) } +
                List(bars - amps.size) { 4 }
        }
        return List(bars) { i ->
            val from = i * amps.size / bars
            val to = maxOf(
                from + 1, (i + 1) * amps.size / bars)
            amps.subList(from, minOf(to, amps.size))
                .max().coerceIn(2, 100)
        }
    }

    fun formatDuration(ms: Long): String {
        val totalSec = (ms.coerceAtLeast(0) / 1000).toInt()
        return "%d:%02d".format(totalSec / 60, totalSec % 60)
    }

    // ---- migration from old pin notes ----

    /** Old saved pins become notes once. Skin emoji prefix
     *  (old hack) maps to a real skin and is stripped. */
    fun seedFromPins(
        pins: List<String>, nowMs: Long
    ): List<NoteItem> {
        val skins = listOf("🟡", "🟢", "🔵", "🟣", "🔴", "⚪")
        return pins.mapIndexed { i, pin ->
            val skinIdx = skins.indexOfFirst {
                pin.startsWith(it)
            }
            val clean = if (skinIdx >= 0) {
                pin.removePrefix(skins[skinIdx]).trimStart()
            } else pin
            val lines = clean.lines()
            NoteItem(
                id = "note_seed_$i",
                title = if (lines.size > 1) {
                    lines.first().take(80)
                } else "",
                blocks = listOf(
                    NoteBlock(
                        "note_seed_${i}_b0",
                        text = if (lines.size > 1) {
                            lines.drop(1).joinToString("\n")
                        } else clean)),
                createdMs = nowMs - i * 1000L,
                modifiedMs = nowMs - i * 1000L,
                skin = when (skinIdx) {
                    1 -> 2; 2 -> 3; 3 -> 4; 4 -> 5
                    5 -> 6; else -> 1
                }
            )
        }
    }

    // ---- encode / decode ----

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

    /** One note payload (also the locked-plaintext form). */
    fun encodeNote(n: NoteItem): String {
        val lines = mutableListOf<String>()
        lines += listOf(
            "N", esc(n.id), n.createdMs.toString(),
            n.modifiedMs.toString(),
            if (n.pinned) "1" else "0", esc(n.folder),
            n.skin.toString(), n.reminderMs.toString(),
            esc(n.title), esc(n.lockedCipher)
        ).joinToString("\t")
        if (!n.locked) {
            n.blocks.forEachIndexed { bi, b ->
                lines += listOf(
                    "B", esc(b.id), b.style.name, b.kind.name,
                    if (b.checked) "1" else "0",
                    b.indent.toString(), b.align.name,
                    b.font.toString(), b.size.toString(),
                    b.color.toString(), esc(b.text)
                ).joinToString("\t")
                b.spans.forEach { s ->
                    lines += listOf(
                        "S", bi.toString(),
                        s.start.toString(), s.end.toString(),
                        (if (s.bold) 1 else 0).toString() +
                            (if (s.italic) 1 else 0) +
                            (if (s.underline) 1 else 0) +
                            (if (s.strike) 1 else 0),
                        s.highlight.toString(),
                        s.color.toString(), s.size.toString(),
                        s.font.toString()
                    ).joinToString("\t")
                }
                if (b.kind == BlockKind.TABLE) {
                    val cells = b.table.flatten()
                    lines += (listOf(
                        "T", bi.toString(),
                        b.table.size.toString(),
                        (b.table.firstOrNull()?.size ?: 0)
                            .toString()
                    ) + cells.map { esc(it) })
                        .joinToString("\t")
                }
            }
            n.attachments.forEach { a ->
                lines += listOf(
                    "A", esc(a.id), a.kind, esc(a.ref),
                    esc(a.title), esc(a.meta)
                ).joinToString("\t")
            }
        }
        return lines.joinToString("\n")
    }

    fun encode(notes: List<NoteItem>): String =
        notes.take(MAX_NOTES)
            .joinToString("\n\n") { encodeNote(it) }

    /** Tolerant: malformed records are skipped. */
    fun decode(stored: String): List<NoteItem> {
        if (stored.isBlank()) return emptyList()
        return stored.split("\n\n").mapNotNull { chunk ->
            decodeNote(chunk)
        }.distinctBy { it.id }.take(MAX_NOTES)
    }

    fun decodeNote(chunk: String): NoteItem? {
        var note: NoteItem? = null
        val blocks = mutableListOf<NoteBlock>()
        val spansByBlock = mutableMapOf<Int, MutableList<SpanMark>>()
        val tablesByBlock = mutableMapOf<Int, List<List<String>>>()
        val attachments = mutableListOf<Attachment>()
        for (line in chunk.lines()) {
            if (line.isBlank()) continue
            val p = line.split("\t")
            try {
                when (p[0]) {
                    "N" -> {
                        if (p.size < 10) return null
                        note = NoteItem(
                            id = unesc(p[1]),
                            createdMs = p[2].toLongOrNull() ?: 0L,
                            modifiedMs = p[3].toLongOrNull() ?: 0L,
                            pinned = p[4] == "1",
                            folder = unesc(p[5]),
                            skin = p[6].toIntOrNull() ?: 0,
                            reminderMs = p[7].toLongOrNull() ?: 0L,
                            title = unesc(p[8]),
                            lockedCipher = unesc(p[9])
                        )
                    }
                    "B" -> {
                        if (p.size < 11) continue
                        blocks += NoteBlock(
                            id = unesc(p[1]),
                            style = ParaStyle.entries
                                .firstOrNull { it.name == p[2] }
                                ?: ParaStyle.BODY,
                            kind = BlockKind.entries
                                .firstOrNull { it.name == p[3] }
                                ?: BlockKind.TEXT,
                            checked = p[4] == "1",
                            indent = (p[5].toIntOrNull() ?: 0)
                                .coerceIn(0, 4),
                            align = Align.entries
                                .firstOrNull { it.name == p[6] }
                                ?: Align.START,
                            font = p[7].toIntOrNull() ?: 0,
                            size = p[8].toIntOrNull() ?: 0,
                            color = p[9].toLongOrNull() ?: 0L,
                            text = unesc(p[10])
                        )
                    }
                    "S" -> {
                        if (p.size < 9) continue
                        val flags = p[4]
                        spansByBlock.getOrPut(
                            p[1].toIntOrNull() ?: -1
                        ) { mutableListOf() } += SpanMark(
                            start = p[2].toIntOrNull() ?: 0,
                            end = p[3].toIntOrNull() ?: 0,
                            bold = flags.getOrNull(0) == '1',
                            italic = flags.getOrNull(1) == '1',
                            underline = flags.getOrNull(2) == '1',
                            strike = flags.getOrNull(3) == '1',
                            highlight = p[5].toLongOrNull() ?: 0L,
                            color = p[6].toLongOrNull() ?: 0L,
                            size = p[7].toIntOrNull() ?: 0,
                            font = p[8].toIntOrNull() ?: 0
                        )
                    }
                    "T" -> {
                        if (p.size < 4) continue
                        val rows = (p[2].toIntOrNull() ?: 0)
                            .coerceIn(0, MAX_TABLE_ROWS)
                        val cols = (p[3].toIntOrNull() ?: 0)
                            .coerceIn(0, MAX_TABLE_COLS)
                        val cells = p.drop(4).map { unesc(it) }
                        tablesByBlock[
                            p[1].toIntOrNull() ?: -1] =
                            List(rows) { r ->
                                List(cols) { c ->
                                    cells.getOrNull(
                                        r * cols + c) ?: ""
                                }
                            }
                    }
                    "A" -> {
                        if (p.size < 6) continue
                        attachments += Attachment(
                            id = unesc(p[1]), kind = p[2],
                            ref = unesc(p[3]),
                            title = unesc(p[4]),
                            meta = unesc(p[5]))
                    }
                }
            } catch (e: Exception) {
                continue
            }
        }
        val base = note ?: return null
        if (base.id.isBlank()) return null
        if (base.locked) {
            return base.copy(
                title = "", blocks = listOf(
                    NoteBlock(base.id + "_b0")),
                attachments = emptyList())
        }
        val withSpans = blocks.mapIndexed { i, b ->
            b.copy(
                spans = mergeSpans(
                    spansByBlock[i] ?: emptyList()),
                table = tablesByBlock[i] ?: b.table)
        }.take(MAX_BLOCKS)
        return base.copy(
            blocks = withSpans.ifEmpty {
                listOf(NoteBlock(base.id + "_b0"))
            },
            attachments = attachments.take(MAX_ATTACHMENTS))
    }

    // ---- lock crypto (PIN -> AES-GCM) ----

    private const val PBKDF2_ITERATIONS = 60_000

    private fun deriveKey(
        pin: String, salt: ByteArray
    ): SecretKeySpec {
        val spec = PBEKeySpec(
            pin.toCharArray(), salt, PBKDF2_ITERATIONS, 256)
        val bytes = SecretKeyFactory
            .getInstance("PBKDF2WithHmacSHA256")
            .generateSecret(spec).encoded
        return SecretKeySpec(bytes, "AES")
    }

    /** Verifier stored in Prefs: "saltB64:hashB64". */
    fun pinVerifier(pin: String): String {
        val salt = ByteArray(16).also {
            SecureRandom().nextBytes(it)
        }
        val hash = deriveKey(pin, salt).encoded
        val enc = Base64.getEncoder()
        return enc.encodeToString(salt) + ":" +
            enc.encodeToString(hash)
    }

    fun pinMatches(pin: String, verifier: String): Boolean {
        val parts = verifier.split(":")
        if (parts.size != 2) return false
        return try {
            val dec = Base64.getDecoder()
            val salt = dec.decode(parts[0])
            val expected = dec.decode(parts[1])
            val actual = deriveKey(pin, salt).encoded
            java.security.MessageDigest.isEqual(
                expected, actual)
        } catch (e: Exception) {
            false
        }
    }

    /** Encrypt a note payload. Format:
     *  saltB64.ivB64.cipherB64 */
    fun encryptPayload(pin: String, plain: String): String {
        val rnd = SecureRandom()
        val salt = ByteArray(16).also { rnd.nextBytes(it) }
        val iv = ByteArray(12).also { rnd.nextBytes(it) }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(
            Cipher.ENCRYPT_MODE, deriveKey(pin, salt),
            GCMParameterSpec(128, iv))
        val out = cipher.doFinal(
            plain.toByteArray(Charsets.UTF_8))
        val enc = Base64.getEncoder()
        return listOf(salt, iv, out)
            .joinToString(".") { enc.encodeToString(it) }
    }

    /** Null = wrong PIN / corrupt. Never throws. */
    fun decryptPayload(pin: String, stored: String): String? {
        val parts = stored.split(".")
        if (parts.size != 3) return null
        return try {
            val dec = Base64.getDecoder()
            val salt = dec.decode(parts[0])
            val iv = dec.decode(parts[1])
            val data = dec.decode(parts[2])
            val cipher = Cipher.getInstance(
                "AES/GCM/NoPadding")
            cipher.init(
                Cipher.DECRYPT_MODE, deriveKey(pin, salt),
                GCMParameterSpec(128, iv))
            String(
                cipher.doFinal(data), Charsets.UTF_8)
        } catch (e: Exception) {
            null
        }
    }

    /** Lock: payload (title/blocks/attachments) encrypted;
     *  list metadata (folder/skin/pinned/dates) stays. */
    fun locked(note: NoteItem, pin: String): NoteItem {
        val payload = encodeNote(
            note.copy(lockedCipher = ""))
        return note.copy(
            title = "",
            blocks = listOf(NoteBlock(note.id + "_b0")),
            attachments = emptyList(),
            lockedCipher = encryptPayload(pin, payload))
    }

    /** Unlock: null on wrong PIN. Metadata from the locked
     *  record wins (pin/folder/skin may have changed). */
    fun unlocked(note: NoteItem, pin: String): NoteItem? {
        val plain = decryptPayload(pin, note.lockedCipher)
            ?: return null
        val inner = decodeNote(plain) ?: return null
        return inner.copy(
            id = note.id,
            createdMs = note.createdMs,
            modifiedMs = note.modifiedMs,
            pinned = note.pinned, folder = note.folder,
            skin = note.skin, reminderMs = note.reminderMs,
            lockedCipher = "")
    }
}

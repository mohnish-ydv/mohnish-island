package com.mohnish.island

import java.util.Locale

/**
 * Screen Sense recognition (v4.2.66) — pure logic.
 *
 * Original code. Behaviour informed by competitive research
 * (Breeno Touch / Circle to Search / AI Select): extract the
 * text already on screen, surface obvious next actions as
 * cards, never guess. Everything here is deterministic and
 * offline: regex + validators, confidence-gated. A wrong chip
 * is worse than no chip (locked OTP rule: no false positives),
 * so ambiguous patterns need context words nearby.
 *
 * This file has no Android imports: entity extraction, UPI/QR
 * payload classification, reading-order merge of accessibility
 * tree text with OCR text, and word segmentation are all
 * unit-tested on the JVM with a labelled synthetic corpus.
 */

/** Pixel rect in screenshot coordinates. */
data class SenseRect(
    val left: Float, val top: Float,
    val right: Float, val bottom: Float
) {
    val width get() = right - left
    val height get() = bottom - top
    val centreX get() = (left + right) / 2f
    val centreY get() = (top + bottom) / 2f

    fun iou(other: SenseRect): Float {
        val l = maxOf(left, other.left)
        val t = maxOf(top, other.top)
        val r = minOf(right, other.right)
        val b = minOf(bottom, other.bottom)
        if (r <= l || b <= t) return 0f
        val inter = (r - l) * (b - t)
        val union = width * height +
            other.width * other.height - inter
        return if (union <= 0f) 0f else inter / union
    }

    /** Fraction of [other] covered by this rect. */
    fun covers(other: SenseRect): Float {
        val l = maxOf(left, other.left)
        val t = maxOf(top, other.top)
        val r = minOf(right, other.right)
        val b = minOf(bottom, other.bottom)
        if (r <= l || b <= t) return 0f
        val area = other.width * other.height
        return if (area <= 0f) 0f else (r - l) * (b - t) / area
    }
}

enum class SenseSource { TREE, OCR, QR }

data class SenseTextBlock(
    val text: String,
    val rect: SenseRect? = null,
    val source: SenseSource = SenseSource.OCR,
    /** 0..1 recognizer confidence; tree text is exact = 1. */
    val confidence: Float = 1f,
    /**
     * Per-line rects inside [rect] (v4.2.75): Breeno slabs
     * are one per text LINE with gaps, ragged right edge.
     * Tree blocks are whole paragraphs; mergeBlocks fills
     * this from the OCR line rects the paragraph covers.
     * Empty = draw the block rect as one slab.
     */
    val lineRects: List<SenseRect> = emptyList()
)

enum class SenseEntityType {
    UPI_QR, UPI_ID, OTP, PHONE, EMAIL, LINK, MEETING,
    ADDRESS, DATE, AMOUNT, IFSC, PAN, CARD, TRACKING,
    PNR, FLIGHT, VEHICLE, GEO, WIFI, QR_TEXT,
    CONTACT, SMS, CALENDAR_EVENT, PRODUCT, CRYPTO,
    AUTH, APP_LINK, MESSAGING, PAYMENT_QR, ID_CARD,
    BOARDING_PASS
}

data class SenseEntity(
    val type: SenseEntityType,
    /** Human title, e.g. "Pay ₹250" / "Call". */
    val title: String,
    /** Value shown on the card (masked for cards). */
    val display: String,
    /** Value the action uses (full, corrected). */
    val actionValue: String,
    val subtitle: String? = null,
    /** 0..1. Cards below the gate never render. */
    val confidence: Float = 0.9f,
    val rect: SenseRect? = null,
    val source: SenseSource = SenseSource.OCR
)

object SenseScanLogic {
    /** Cards render only at or above this confidence. */
    const val CONFIDENCE_GATE = 0.60f
    const val MAX_ENTITIES = 24
    const val MAX_BLOCKS = 220

    // -----------------------------------------------------
    // Reading order + tree/OCR merge
    // -----------------------------------------------------

    /**
     * Merge accessibility-tree blocks (exact ground truth)
     * with OCR blocks (fills images/canvas/WebView gaps).
     * An OCR block that mostly overlaps a tree block with
     * similar text is dropped; the tree version wins.
     * Result is in reading order: top-to-bottom, then
     * left-to-right within a line band.
     */
    fun mergeBlocks(
        tree: List<SenseTextBlock>,
        ocr: List<SenseTextBlock>
    ): List<SenseTextBlock> {
        val cleanTree = tree.filter { it.text.isNotBlank() }
            .distinctBy { normalize(it.text) to it.rect }
        val keptOcr = ocr.filter { o ->
            o.text.isNotBlank() && cleanTree.none { t ->
                val tr = t.rect; val orr = o.rect
                if (tr != null && orr != null) {
                    // Tree paragraph vs its OCR lines:
                    // line tokens are a subset of the
                    // paragraph, so containment (not
                    // Jaccard-style similarity) decides —
                    // otherwise every line duplicates.
                    (tr.iou(orr) > 0.35f ||
                        tr.covers(orr) > 0.6f) &&
                        (textSimilarity(t.text, o.text) >
                            0.45f ||
                            tokenContainment(
                                t.text, o.text) > 0.6f)
                } else {
                    normalize(t.text) == normalize(o.text)
                }
            }
        }
        // Dedupe OCR lines repeated by dual-script passes:
        // same place + similar text keeps higher confidence.
        val deduped = mutableListOf<SenseTextBlock>()
        for (b in keptOcr.sortedByDescending { it.confidence }) {
            val dup = deduped.any { d ->
                val dr = d.rect; val br = b.rect
                if (dr != null && br != null) {
                    (dr.iou(br) > 0.4f || dr.covers(br) > 0.65f) &&
                        textSimilarity(d.text, b.text) > 0.5f
                } else normalize(d.text) == normalize(b.text)
            }
            if (!dup) deduped.add(b)
        }
        // Per-line slab geometry (v4.2.75 P0/P1): a tree
        // paragraph keeps its exact text, but its slab
        // shape comes from the OCR lines inside it — one
        // slab per line, no merged grey card, no glyph
        // clipped at a paragraph edge the OCR line
        // extends past. Lines are widened to the union
        // with any tree-edge overflow so ink is covered.
        val withLines = cleanTree.map { t ->
            val tr = t.rect ?: return@map t
            val lines = ocr.mapNotNull { o ->
                val orr = o.rect ?: return@mapNotNull null
                if (o.text.isBlank()) null
                else if (tr.covers(orr) > 0.55f) orr else null
            }.sortedBy { it.top }
            // Dedupe dual-script repeats of the same line.
            val uniq = mutableListOf<SenseRect>()
            for (l in lines) {
                if (uniq.none { it.iou(l) > 0.45f }) uniq.add(l)
            }
            if (uniq.size < 2) t else t.copy(lineRects = uniq)
        }
        return readingOrder(withLines + deduped)
            .take(MAX_BLOCKS)
    }

    fun readingOrder(
        blocks: List<SenseTextBlock>
    ): List<SenseTextBlock> {
        if (blocks.size < 2) return blocks
        // Line band = median block height (min 8px).
        val heights = blocks.mapNotNull { it.rect?.height }
            .filter { it > 0f }.sorted()
        val band = if (heights.isEmpty()) 24f
            else maxOf(8f, heights[heights.size / 2] * 0.7f)
        return blocks.sortedWith(
            compareBy<SenseTextBlock> {
                val r = it.rect
                if (r == null) Float.MAX_VALUE
                else (r.centreY / band).toInt().toFloat()
            }.thenBy { it.rect?.left ?: 0f }
                .thenBy { it.rect?.top ?: 0f }
        )
    }

    /**
     * Drop status-bar / navigation-bar OCR garbage (clock,
     * battery %, gesture pill labels). A block whose centre
     * sits inside a system bar is never screen content.
     * [statusBottom]/[navTop] are screenshot-pixel edges;
     * pass 0 / height when unknown (no filtering that side).
     */
    fun filterSystemBars(
        blocks: List<SenseTextBlock>,
        statusBottom: Float, navTop: Float
    ): List<SenseTextBlock> = blocks.filter { b ->
        val r = b.rect ?: return@filter true
        r.centreY > statusBottom && r.centreY < navTop
    }

    /** Index of the block nearest to a touch point, or -1. */
    fun nearestBlockIndex(
        rects: List<SenseRect?>, x: Float, y: Float
    ): Int {
        var best = -1; var bestD = Float.MAX_VALUE
        rects.forEachIndexed { i, r ->
            if (r == null) return@forEachIndexed
            val dx = when {
                x < r.left -> r.left - x
                x > r.right -> x - r.right
                else -> 0f
            }
            val dy = when {
                y < r.top -> r.top - y
                y > r.bottom -> y - r.bottom
                else -> 0f
            }
            // Vertical distance dominates: reading order is
            // line-by-line, a finger between lines must snap
            // to the nearer line, not a far same-line block.
            val d = dy * 4f + dx
            if (d < bestD) { bestD = d; best = i }
        }
        return best
    }

    /**
     * Contiguous reading-order selection between anchor and
     * current block (Breeno behaviour). Never a scattered
     * rectangle-overlap set: every block between the two
     * endpoints is selected, nothing outside is.
     */
    fun contiguousSelection(anchor: Int, current: Int): IntRange =
        if (anchor < 0 || current < 0) IntRange.EMPTY
        else minOf(anchor, current)..maxOf(anchor, current)

    // -----------------------------------------------------
    // Geometric selection (v4.2.70). Raw OCR index order is
    // NOT visual order: ML Kit returns blocks in arbitrary
    // order, so a contiguous index range could select lines
    // on the opposite side of the screen from the finger
    // (the recorded "selection jumps opposite" defect).
    // Selection therefore runs in GEOMETRIC reading order:
    // rows grouped by vertical overlap, left-to-right
    // inside a row. Positions below are indices into that
    // order, never raw block indices.
    // -----------------------------------------------------

    /** Block indices in geometric reading order. */
    fun geometricOrder(rects: List<SenseRect?>): List<Int> {
        val idx = rects.indices.filter { rects[it] != null }
        if (idx.isEmpty()) return emptyList()
        val heights = idx.map { rects[it]!!.height }
            .sorted()
        val medianH = heights[heights.size / 2]
            .coerceAtLeast(1f)
        val rows = mutableListOf<MutableList<Int>>()
        val rowCentre = mutableListOf<Float>()
        for (i in idx.sortedBy { rects[it]!!.centreY }) {
            val r = rects[i]!!
            val row = rows.indices.firstOrNull { k ->
                kotlin.math.abs(rowCentre[k] - r.centreY) <
                    medianH * 0.6f
            }
            if (row == null) {
                rows.add(mutableListOf(i))
                rowCentre.add(r.centreY)
            } else {
                rows[row].add(i)
                rowCentre[row] = rows[row]
                    .map { rects[it]!!.centreY }.average()
                    .toFloat()
            }
        }
        return rows.indices
            .sortedBy { rowCentre[it] }
            .flatMap { k ->
                rows[k].sortedBy { rects[it]!!.left }
            }
    }

    /**
     * Position (into [order]) of the line under the touch.
     * Row first, then x inside the row: the end follows the
     * finger exactly and can never snap to a far block just
     * because its raw index is near. [prevPos] adds
     * hysteresis: while the finger stays within the
     * previous row's expanded band, that row is kept, so
     * jitter on a row boundary cannot flicker the
     * selection up/down (opposite-direction jump).
     */
    fun hitPosition(
        rects: List<SenseRect?>, order: List<Int>,
        x: Float, y: Float, prevPos: Int = -1
    ): Int {
        if (order.isEmpty()) return -1
        // Group ordered positions into rows again (same
        // grouping rule as readingOrder, contiguous here).
        val heights = order.map { rects[it]!!.height }
            .sorted()
        val medianH = heights[heights.size / 2]
            .coerceAtLeast(1f)
        val rows = mutableListOf<MutableList<Int>>()
        for (pos in order.indices) {
            val cy = rects[order[pos]]!!.centreY
            val last = rows.lastOrNull()
            if (last == null || kotlin.math.abs(
                    cy - last.map {
                        rects[order[it]]!!.centreY
                    }.average().toFloat()
                ) >= medianH * 0.6f
            ) rows.add(mutableListOf(pos)) else last.add(pos)
        }
        fun rowOf(pos: Int) =
            rows.indexOfFirst { pos in it }
        fun pickInRow(row: List<Int>): Int {
            // Exact x: containing block, else nearest edge;
            // left of all -> first, right of all -> last.
            var best = row.first(); var bestD = Float.MAX_VALUE
            for (pos in row) {
                val r = rects[order[pos]]!!
                val d = when {
                    x < r.left -> r.left - x
                    x > r.right -> x - r.right
                    else -> 0f
                }
                if (d < bestD) { bestD = d; best = pos }
            }
            return best
        }
        if (prevPos in order.indices) {
            val pr = rowOf(prevPos)
            if (pr >= 0) {
                val bandTop = rows[pr].minOf {
                    rects[order[it]]!!.top
                } - medianH * 0.45f
                val bandBottom = rows[pr].maxOf {
                    rects[order[it]]!!.bottom
                } + medianH * 0.45f
                if (y in bandTop..bandBottom) {
                    return pickInRow(rows[pr])
                }
            }
        }
        val row = rows.minByOrNull { r ->
            val top = r.minOf { rects[order[it]]!!.top }
            val bottom = r.maxOf { rects[order[it]]!!.bottom }
            when {
                y < top -> top - y
                y > bottom -> y - bottom
                else -> 0f
            }
        } ?: return -1
        return pickInRow(row)
    }

    /** Word index inside a line for touch x (proportional). */
    fun wordIndexAt(
        rect: SenseRect, text: String, x: Float
    ): Int {
        val words = segmentWords(text)
        if (words.size <= 1 || rect.width <= 0f) return 0
        val frac = ((x - rect.left) / rect.width)
            .coerceIn(0f, 1f)
        val total = words.sumOf { it.length + 1 }
        var acc = 0
        for ((i, w) in words.withIndex()) {
            acc += w.length + 1
            if (frac <= acc.toFloat() / total) return i
        }
        return words.lastIndex
    }

    /** X fraction where word [wordIdx] starts/ends in line. */
    fun wordFraction(
        text: String, wordIdx: Int, end: Boolean
    ): Float {
        val words = segmentWords(text)
        if (words.isEmpty()) return if (end) 1f else 0f
        val total = words.sumOf { it.length + 1 }
            .toFloat()
        val upto = words.take(
            wordIdx.coerceIn(0, words.lastIndex) +
                if (end) 1 else 0
        ).sumOf { it.length + 1 }
        return (upto / total).coerceIn(0f, 1f)
    }

    // -----------------------------------------------------
    // Selection state (v4.2.71). ONE immutable holder: the
    // gesture handler reads/writes this single value, so it
    // can never act on stale captured state. Root cause of
    // the recorded "drag bottom pin, top pin disappears":
    // pointerInput(mode, result) never restarted, so
    // onDragStart saw the INITIAL empty selection, fell
    // into the new-selection branch and collapsed the
    // range to the touched line — both pins landed on one
    // line and the far pin "vanished". Grabbing a pin now
    // provably preserves the range and the other end.
    // -----------------------------------------------------

    data class SenseSelection(
        val anchorPos: Int = -1,
        val curPos: Int = -1,
        val anchorWord: Int = 0,
        val curWord: Int = 0,
        /** 0 = start pin grabbed, 1 = end pin, -1 = none. */
        val activeEnd: Int = -1
    ) {
        val range: IntRange
            get() = contiguousSelection(anchorPos, curPos)
        val isEmpty: Boolean get() = range.isEmpty()
        val startPos: Int get() = minOf(anchorPos, curPos)
        val endPos: Int get() = maxOf(anchorPos, curPos)
        val startWord: Int
            get() = if (anchorPos <= curPos) anchorWord
            else curWord
        val endWord: Int
            get() = if (anchorPos <= curPos) curWord
            else anchorWord
    }

    /**
     * Pin grab decision. [dStart]/[dEnd] are finger distances
     * to the two pin points. Returns the selection with the
     * nearer pin active and the OTHER end pinned as anchor —
     * range and both pins unchanged. Null = no pin grabbed
     * (caller starts a fresh selection).
     */
    fun grabPin(
        sel: SenseSelection, dStart: Float, dEnd: Float,
        grabRadius: Float
    ): SenseSelection? {
        if (sel.isEmpty) return null
        val nearStart = dStart < grabRadius
        val nearEnd = dEnd < grabRadius
        if (!nearStart && !nearEnd) return null
        // Nearer pin wins; ties go to the end pin so a
        // one-line selection stays adjustable both ways.
        val grabStart = nearStart &&
            (!nearEnd || dStart < dEnd)
        return if (grabStart) {
            // Dragging the start: anchor = current end.
            SenseSelection(
                anchorPos = sel.endPos,
                curPos = sel.startPos,
                anchorWord = sel.endWord,
                curWord = sel.startWord,
                activeEnd = 0
            )
        } else {
            SenseSelection(
                anchorPos = sel.startPos,
                curPos = sel.endPos,
                anchorWord = sel.startWord,
                curWord = sel.endWord,
                activeEnd = 1
            )
        }
    }

    /** Fresh selection anchored at the touched line/word. */
    fun startSelection(pos: Int, word: Int): SenseSelection =
        if (pos < 0) SenseSelection()
        else SenseSelection(
            anchorPos = pos, curPos = pos,
            anchorWord = word, curWord = word, activeEnd = 1
        )

    /**
     * Drag the active end to [pos]/[word]. The anchor end
     * never moves, so the far pin stays exactly where it
     * was for the whole drag.
     */
    fun dragSelection(
        sel: SenseSelection, pos: Int, word: Int
    ): SenseSelection =
        if (sel.anchorPos < 0 || pos < 0) sel
        else sel.copy(curPos = pos, curWord = word)

    fun normalize(text: String): String =
        text.lowercase(Locale.ROOT)
            .replace(Regex("[^\\p{L}\\p{N}]+"), " ")
            .trim().replace(Regex("\\s+"), " ")

    /** Token-overlap similarity 0..1 (order-free). */
    /** Fraction of [b]'s tokens present in [a]. */
    fun tokenContainment(a: String, b: String): Float {
        val ta = normalize(a).split(' ')
            .filter { it.isNotEmpty() }.toSet()
        val tb = normalize(b).split(' ')
            .filter { it.isNotEmpty() }.toSet()
        if (ta.isEmpty() || tb.isEmpty()) return 0f
        return ta.intersect(tb).size.toFloat() / tb.size
    }

    fun textSimilarity(a: String, b: String): Float {
        val ta = normalize(a).split(' ').filter { it.isNotEmpty() }
            .toSet()
        val tb = normalize(b).split(' ').filter { it.isNotEmpty() }
            .toSet()
        if (ta.isEmpty() || tb.isEmpty()) return 0f
        val inter = ta.intersect(tb).size.toFloat()
        return inter / maxOf(ta.size, tb.size)
    }

    /** Full screen text in reading order, one block per line. */
    fun fullText(blocks: List<SenseTextBlock>): String =
        blocks.joinToString("\n") { it.text.trim() }
            .replace(Regex("\n{3,}"), "\n\n").trim()

    /**
     * Word segmentation for tap-to-select chips. Keeps
     * Devanagari words intact, splits on whitespace, trims
     * edge punctuation into its own non-selectable gap.
     */
    fun segmentWords(text: String): List<String> =
        text.split(Regex("\\s+"))
            .map { it.trim() }
            .filter { it.isNotEmpty() }

    // -----------------------------------------------------
    // Entity extraction
    // -----------------------------------------------------

    private data class Hit(
        val entity: SenseEntity,
        val start: Int, val end: Int,
        val priority: Int
    )

    private val UPI_HANDLES = setOf(
        "upi", "okhdfcbank", "okicici", "oksbi", "okaxis",
        "okbizaxis", "paytm", "ybl", "ibl", "axl", "apl",
        "rapl", "sbi", "icici", "hdfcbank", "axisbank",
        "kotak", "barodampay", "mahb", "cnrb", "idfcbank",
        "federal", "rbl", "indus", "yesbank", "dbs",
        "jupiteraxis", "fi", "sliceaxis", "onecard",
        "freecharge", "mobikwik", "amazonpay", "gpay",
        "phonepe", "bhim", "airtel", "jio", "postbank",
        "idbi", "pnb", "ubi", "cbin", "kvb", "tmb", "aubank"
    )

    private val EMAIL_TLDS = setOf(
        "com", "in", "org", "net", "co", "io", "gov", "edu",
        "info", "me", "app", "dev", "ai", "biz", "ac", "res"
    )

    private fun contextHas(
        text: String, start: Int, end: Int,
        words: List<String>, window: Int = 60
    ): Boolean {
        val from = maxOf(0, start - window)
        val to = minOf(text.length, end + window)
        val ctx = text.substring(from, to).lowercase(Locale.ROOT)
        return words.any { ctx.contains(it) }
    }

    /**
     * Extract action entities from screen text. [rectFor]
     * optionally maps a character range to its block rect
     * for on-screen highlighting.
     */
    fun extract(
        text: String,
        source: SenseSource = SenseSource.OCR,
        rectFor: (Int, Int) -> SenseRect? = { _, _ -> null }
    ): List<SenseEntity> {
        if (text.isBlank()) return emptyList()
        val hits = mutableListOf<Hit>()
        fun add(
            type: SenseEntityType, title: String,
            display: String, action: String,
            subtitle: String?, conf: Float,
            m: MatchResult, priority: Int
        ) {
            hits.add(
                Hit(
                    SenseEntity(
                        type, title, display, action, subtitle,
                        conf, rectFor(m.range.first, m.range.last + 1),
                        source
                    ),
                    m.range.first, m.range.last + 1, priority
                )
            )
        }

        // Meeting links before generic links.
        Regex(
            """https?://(?:meet\.google\.com|[\w-]+\.zoom\.us|teams\.microsoft\.com|[\w-]+\.webex\.com)/[^\s<>"')\]]+""",
            RegexOption.IGNORE_CASE
        ).findAll(text).forEach { m ->
            add(
                SenseEntityType.MEETING, "Join meeting",
                m.value, m.value, "Video call link", 0.97f, m, 1
            )
        }

        // Links: scheme, www, bare domain with known TLD.
        Regex(
            """(?:https?://|www\.)[^\s<>"')\]]+""",
            RegexOption.IGNORE_CASE
        ).findAll(text).forEach { m ->
            val url = m.value.trimEnd('.', ',', ';', ':')
            val full = if (url.startsWith("www.", true))
                "https://$url" else url
            add(
                SenseEntityType.LINK, "Open link", url, full,
                null, 0.96f, m, 2
            )
        }
        Regex(
            """\b(?:[a-z0-9-]+\.)+(com|in|org|net|co|io|gov|edu|info|me|app|dev|ai)(?:/[^\s<>"')\]]*)?""",
            RegexOption.IGNORE_CASE
        ).findAll(text).forEach { m ->
            // Not the tail of an email / UPI id.
            val before = text.getOrNull(m.range.first - 1)
            if (before == '@' || before == '.') return@forEach
            add(
                SenseEntityType.LINK, "Open link", m.value,
                "https://${m.value}", null, 0.82f, m, 3
            )
        }

        // Email (before UPI: dotted domain = email).
        Regex(
            """[A-Za-z0-9._%+-]+@[A-Za-z0-9-]+(?:\.[A-Za-z0-9-]+)+"""
        ).findAll(text).forEach { m ->
            val tld = m.value.substringAfterLast('.')
                .lowercase(Locale.ROOT)
            if (tld in EMAIL_TLDS) {
                add(
                    SenseEntityType.EMAIL, "Email", m.value,
                    m.value, null, 0.97f, m, 2
                )
            }
        }

        // UPI id: known handle, or UPI context nearby.
        Regex("""\b[\w.\-]{2,}@[a-zA-Z][a-zA-Z0-9]{1,}\b""")
            .findAll(text).forEach { m ->
                val handle = m.value.substringAfter('@')
                    .lowercase(Locale.ROOT)
                val known = handle in UPI_HANDLES
                val ctx = contextHas(
                    text, m.range.first, m.range.last + 1,
                    listOf(
                        "upi", "pay", "gpay", "phonepe", "paytm",
                        "bhim", "भुगतान"
                    )
                )
                if (known || ctx) {
                    add(
                        SenseEntityType.UPI_ID, "Pay with UPI",
                        m.value, m.value,
                        if (known) "UPI ID" else "Looks like a UPI ID",
                        if (known) 0.96f else 0.78f, m, 2
                    )
                }
            }

        // IFSC: 4 bank letters + 0 + 6 alnum. Context or
        // strong shape (letters-only bank code) both fine;
        // require context when the tail is all digits to
        // avoid random codes.
        Regex("""\b[A-Z]{4}0[A-Z0-9]{6}\b""")
            .findAll(text).forEach { m ->
                val ctx = contextHas(
                    text, m.range.first, m.range.last + 1,
                    listOf("ifsc", "bank", "branch", "neft", "rtgs")
                )
                val tailHasLetter = m.value.drop(5)
                    .any { it.isLetter() }
                if (ctx || tailHasLetter) {
                    add(
                        SenseEntityType.IFSC, "Copy IFSC",
                        m.value, m.value, "Bank branch code",
                        if (ctx) 0.97f else 0.8f, m, 3
                    )
                }
            }

        // PAN: context-gated (shape alone is too generic).
        Regex("""\b[A-Z]{5}[0-9]{4}[A-Z]\b""")
            .findAll(text).forEach { m ->
                if (contextHas(
                        text, m.range.first, m.range.last + 1,
                        listOf("pan", "पैन")
                    )
                ) {
                    add(
                        SenseEntityType.PAN, "Copy PAN",
                        m.value, m.value, null, 0.92f, m, 3
                    )
                }
            }

        // Card: grouped digits + Luhn. Masked display.
        Regex("""\b(?:\d[ -]?){12,18}\d\b""")
            .findAll(text).forEach { m ->
                val digits = m.value.filter { it.isDigit() }
                if (digits.length in 13..19 && luhn(digits)) {
                    add(
                        SenseEntityType.CARD, "Copy card number",
                        "•••• ${digits.takeLast(4)}", digits,
                        "${digits.length}-digit card", 0.9f, m, 2
                    )
                }
            }

        // Indian mobile: optional +91 / 91 / 0, grouped ok.
        Regex(
            """(?<!\d)(?:\+91[\s-]?|91[\s-]|0)?[6-9](?:[\s-]?\d){9}(?!\d)"""
        ).findAll(text).forEach { m ->
            val digits = m.value.filter { it.isDigit() }
            val mobile = when {
                digits.length == 10 -> digits
                digits.length == 11 && digits.startsWith("0") ->
                    digits.drop(1)
                digits.length == 12 && digits.startsWith("91") ->
                    digits.drop(2)
                else -> return@forEach
            }
            if (mobile.first() !in '6'..'9') return@forEach
            // A bare 10-digit run inside an OTP/PNR context is
            // handled by those higher-priority claims; phone
            // still wins over amount/date fragments.
            add(
                SenseEntityType.PHONE, "Call",
                "+91 $mobile", "+91$mobile",
                "Mobile number", 0.94f, m, 4
            )
        }

        // OTP: digits ONLY with code context nearby. Never a
        // bare number. Excludes years and amounts by shape.
        Regex("""(?<!\d)(\d{4,8})(?!\d)""")
            .findAll(text).forEach { m ->
                val code = m.value
                val ctx = contextHas(
                    text, m.range.first, m.range.last + 1,
                    listOf(
                        "otp", "one time", "one-time",
                        "verification code", "verify code",
                        "code is", "your code", "passcode",
                        "ओटीपी", "कोड"
                    ), window = 70
                )
                if (!ctx) return@forEach
                // "OTP ID 123456" is an id, not the code.
                val before = text.substring(
                    maxOf(0, m.range.first - 14), m.range.first
                ).lowercase(Locale.ROOT)
                if (before.contains("otp id") ||
                    before.contains("otp-id") ||
                    before.trimEnd().endsWith("id")
                ) return@forEach
                add(
                    SenseEntityType.OTP, "Copy code", code, code,
                    "One-time code", 0.95f, m, 1
                )
            }

        // PNR: rail 10-digit or flight 6-char, context-gated.
        Regex("""(?<!\d)(\d{10})(?!\d)""")
            .findAll(text).forEach { m ->
                if (contextHas(
                        text, m.range.first, m.range.last + 1,
                        listOf("pnr", "train", "irctc", "railway")
                    )
                ) {
                    add(
                        SenseEntityType.PNR, "Copy PNR", m.value,
                        m.value, "Train PNR", 0.94f, m, 1
                    )
                }
            }
        Regex("""\b[A-Z0-9]{6}\b""")
            .findAll(text).forEach { m ->
                val v = m.value
                if (v.none { it.isLetter() } ||
                    v.none { it.isDigit() }
                ) return@forEach
                if (contextHas(
                        text, m.range.first, m.range.last + 1,
                        listOf("pnr", "booking ref", "booking reference")
                    )
                ) {
                    add(
                        SenseEntityType.PNR, "Copy PNR", v, v,
                        "Booking reference", 0.9f, m, 2
                    )
                }
            }

        // Flight number: known Indian carriers + context.
        Regex("""\b(AI|6E|SG|UK|QP|IX|I5|G8)[\s-]?(\d{3,4})\b""")
            .findAll(text).forEach { m ->
                if (contextHas(
                        text, m.range.first, m.range.last + 1,
                        listOf(
                            "flight", "airline", "airways",
                            "depart", "arrival", "terminal",
                            "boarding", "indigo", "air india",
                            "spicejet", "vistara", "akasa"
                        )
                    )
                ) {
                    val v = m.groupValues[1] + m.groupValues[2]
                    add(
                        SenseEntityType.FLIGHT, "Track flight",
                        v, v, "Flight number", 0.88f, m, 3
                    )
                }
            }

        // Tracking / AWB / order id: context-gated alnum.
        Regex("""\b[A-Z0-9][A-Z0-9-]{7,19}\b""")
            .findAll(text).forEach { m ->
                val v = m.value
                if (v.none { it.isDigit() }) return@forEach
                if (contextHas(
                        text, m.range.first, m.range.last + 1,
                        listOf(
                            "tracking", "track", "awb", "waybill",
                            "order id", "order no", "shipment",
                            "courier", "delhivery", "bluedart",
                            "ekart", "xpressbees"
                        )
                    )
                ) {
                    add(
                        SenseEntityType.TRACKING, "Copy tracking ID",
                        v, v, "Parcel / order", 0.86f, m, 3
                    )
                }
            }

        // Vehicle plate (India).
        Regex("""\b[A-Z]{2}\s?\d{1,2}\s?[A-Z]{1,3}\s?\d{4}\b""")
            .findAll(text).forEach { m ->
                val v = m.value.replace(" ", "")
                add(
                    SenseEntityType.VEHICLE, "Copy plate", v, v,
                    "Vehicle number", 0.84f, m, 5
                )
            }

        // Amount: ₹ / Rs / INR + Indian-grouped number.
        Regex(
            """(?:₹|Rs\.?|INR)\s?([\d,]+(?:\.\d{1,2})?)""",
            RegexOption.IGNORE_CASE
        ).findAll(text).forEach { m ->
            val num = m.groupValues[1].replace(",", "")
            val value = num.toDoubleOrNull() ?: return@forEach
            if (value <= 0) return@forEach
            add(
                SenseEntityType.AMOUNT, "Copy amount",
                "₹${m.groupValues[1]}", m.groupValues[1],
                "Amount", 0.92f, m, 5
            )
        }

        // Dates: numeric, named-month, ISO, relative.
        val datePatterns = listOf(
            Regex("""\b(\d{1,2})[/-](\d{1,2})[/-](\d{2,4})\b"""),
            Regex(
                """\b(\d{1,2})\s+(Jan|Feb|Mar|Apr|May|Jun|Jul|Aug|Sep|Oct|Nov|Dec)[a-z]*\s+(\d{4})\b""",
                RegexOption.IGNORE_CASE
            ),
            Regex(
                """\b(Jan|Feb|Mar|Apr|May|Jun|Jul|Aug|Sep|Oct|Nov|Dec)[a-z]*\s+(\d{1,2}),?\s+(\d{4})\b""",
                RegexOption.IGNORE_CASE
            ),
            Regex("""\b(\d{4})-(\d{2})-(\d{2})\b""")
        )
        datePatterns.forEach { rx ->
            rx.findAll(text).forEach { m ->
                val parsed = parseDateMatch(m) ?: return@forEach
                add(
                    SenseEntityType.DATE, "Add to calendar",
                    m.value, parsed, "Date", 0.9f, m, 4
                )
            }
        }
        Regex(
            """\b(today|tomorrow|tonight)(?:\s+at)?\s+(\d{1,2})(?::(\d{2}))?\s*(am|pm)?\b""",
            RegexOption.IGNORE_CASE
        ).findAll(text).forEach { m ->
            add(
                SenseEntityType.DATE, "Add to calendar",
                m.value, "REL:${m.value}", "Date & time",
                0.84f, m, 4
            )
        }

        // Coordinates.
        Regex("""\b(-?\d{1,2}\.\d{4,}),\s*(-?\d{1,3}\.\d{4,})\b""")
            .findAll(text).forEach { m ->
                val lat = m.groupValues[1].toDoubleOrNull()
                val lng = m.groupValues[2].toDoubleOrNull()
                if (lat != null && lng != null &&
                    lat in -90.0..90.0 && lng in -180.0..180.0
                ) {
                    add(
                        SenseEntityType.GEO, "Open in Maps",
                        m.value, "${m.groupValues[1]},${m.groupValues[2]}",
                        "Location", 0.9f, m, 4
                    )
                }
            }

        // Address: line with PIN code + address words, or a
        // strong address line without PIN.
        val addressWords = listOf(
            "road", "street", "nagar", "sector", "colony",
            "marg", "chowk", "near", "opposite", "floor",
            "apartment", "building", "district", "village",
            "post", "pin", "block", "phase", "extension",
            "enclave", "vihar", "puram", "ganj", "bazaar",
            "market", "station", "hospital", "school"
        )
        text.lineSequence().forEach { line ->
            val trimmed = line.trim()
            if (trimmed.length < 12) return@forEach
            val lower = trimmed.lowercase(Locale.ROOT)
            val hasPin = Regex("""\b[1-9]\d{5}\b""")
                .containsMatchIn(trimmed)
            val wordHits = addressWords.count { lower.contains(it) }
            val commas = trimmed.count { it == ',' }
            val conf = when {
                hasPin && wordHits >= 1 -> 0.9f
                hasPin && commas >= 2 -> 0.84f
                wordHits >= 2 && commas >= 1 -> 0.78f
                else -> return@forEach
            }
            val start = text.indexOf(line)
            if (start < 0) return@forEach
            val fake = object : MatchResult {
                override val value = trimmed
                override val range =
                    start until (start + line.length)
                override val groups: MatchGroupCollection
                    get() = throw UnsupportedOperationException()
                override val groupValues = listOf(trimmed)
                override fun next(): MatchResult? = null
            }
            add(
                SenseEntityType.ADDRESS, "Open in Maps",
                trimmed, trimmed, "Address", conf, fake, 6
            )
        }

        // Claim spans by priority, then confidence; drop
        // overlaps and duplicates; gate low confidence.
        val claimed = mutableListOf<IntRange>()
        val out = mutableListOf<SenseEntity>()
        val seen = mutableSetOf<String>()
        for (hit in hits.sortedWith(
            compareBy<Hit> { it.priority }
                .thenByDescending { it.entity.confidence }
        )) {
            val e = hit.entity
            if (e.confidence < CONFIDENCE_GATE) continue
            val key = "${e.type}:${e.actionValue.lowercase(Locale.ROOT)}"
            if (key in seen) continue
            val range = hit.start until hit.end
            val overlaps = claimed.any { c ->
                range.first < c.last + 1 && c.first < range.last + 1
            }
            // Address lines legitimately contain PIN/phone
            // fragments; the specific entities already won
            // their spans, the address card still helps.
            if (overlaps && e.type != SenseEntityType.ADDRESS) {
                continue
            }
            seen.add(key)
            claimed.add(range)
            out.add(e)
            if (out.size >= MAX_ENTITIES) break
        }
        // Display order: money/code first, then contact,
        // then the rest — the obvious next action on top.
        val order = listOf(
            SenseEntityType.UPI_QR, SenseEntityType.OTP,
            SenseEntityType.UPI_ID, SenseEntityType.CONTACT,
            SenseEntityType.PHONE, SenseEntityType.SMS,
            SenseEntityType.MEETING, SenseEntityType.LINK,
            SenseEntityType.EMAIL, SenseEntityType.ADDRESS,
            SenseEntityType.CALENDAR_EVENT,
            SenseEntityType.DATE, SenseEntityType.PNR,
            SenseEntityType.FLIGHT, SenseEntityType.TRACKING,
            SenseEntityType.AMOUNT, SenseEntityType.IFSC,
            SenseEntityType.GEO, SenseEntityType.WIFI,
            SenseEntityType.CARD, SenseEntityType.PAN,
            SenseEntityType.VEHICLE, SenseEntityType.PRODUCT,
            SenseEntityType.CRYPTO, SenseEntityType.AUTH,
            SenseEntityType.APP_LINK, SenseEntityType.MESSAGING,
            SenseEntityType.PAYMENT_QR, SenseEntityType.ID_CARD,
            SenseEntityType.BOARDING_PASS,
            SenseEntityType.QR_TEXT
        )
        return out.sortedBy { order.indexOf(it.type) }
    }

    /** "yyyy-MM-dd" for calendar intent, or null if invalid. */
    private fun parseDateMatch(m: MatchResult): String? {
        val g = m.groupValues
        val months = mapOf(
            "jan" to 1, "feb" to 2, "mar" to 3, "apr" to 4,
            "may" to 5, "jun" to 6, "jul" to 7, "aug" to 8,
            "sep" to 9, "oct" to 10, "nov" to 11, "dec" to 12
        )
        var y = 0; var mo = 0; var d = 0
        when {
            g.size == 4 && g[1].length == 4 -> {
                y = g[1].toInt(); mo = g[2].toInt(); d = g[3].toInt()
            }
            g.size == 4 && g[2].length == 3 &&
                g[2].lowercase(Locale.ROOT) in months -> {
                d = g[1].toInt()
                mo = months[g[2].lowercase(Locale.ROOT)] ?: 0
                y = g[3].toInt()
            }
            g.size == 4 && g[1].length == 3 &&
                g[1].lowercase(Locale.ROOT) in months -> {
                mo = months[g[1].lowercase(Locale.ROOT)] ?: 0
                d = g[2].toInt(); y = g[3].toInt()
            }
            g.size == 4 -> {
                // Indian order dd/mm/yyyy.
                d = g[1].toInt(); mo = g[2].toInt(); y = g[3].toInt()
                if (y < 100) y += 2000
            }
            else -> return null
        }
        if (mo !in 1..12 || d !in 1..31 || y !in 2000..2100) {
            return null
        }
        return "%04d-%02d-%02d".format(y, mo, d)
    }

    fun luhn(digits: String): Boolean {
        var sum = 0
        var alt = false
        for (i in digits.length - 1 downTo 0) {
            var n = digits[i] - '0'
            if (n !in 0..9) return false
            if (alt) {
                n *= 2
                if (n > 9) n -= 9
            }
            sum += n
            alt = !alt
        }
        return digits.isNotEmpty() && sum % 10 == 0
    }

    // -----------------------------------------------------
    // QR payload classification (raw decoded string)
    // -----------------------------------------------------

    data class QrPayload(
        val kind: SenseEntityType,
        val title: String,
        val display: String,
        val actionValue: String,
        val subtitle: String?
    )

    /** Classify a decoded QR/barcode payload. Parsing is
     *  shared with the Toolbox scanner (QrPayloadLogic) so
     *  a contact/event/Wi-Fi code is an action card here
     *  too, never raw text. UPI parsing itself lives in
     *  UpiLogic (existing scanner flow). */
    fun classifyQr(raw: String): QrPayload {
        val payload = QrPayloadLogic.parse(raw)
        val kind = when (payload.kind) {
            QrKind.UPI -> SenseEntityType.UPI_QR
            QrKind.CONTACT -> SenseEntityType.CONTACT
            QrKind.WIFI -> SenseEntityType.WIFI
            QrKind.PHONE -> SenseEntityType.PHONE
            QrKind.SMS -> SenseEntityType.SMS
            QrKind.EMAIL -> SenseEntityType.EMAIL
            QrKind.GEO -> SenseEntityType.GEO
            QrKind.CALENDAR -> SenseEntityType.CALENDAR_EVENT
            QrKind.LINK -> SenseEntityType.LINK
            QrKind.PRODUCT -> SenseEntityType.PRODUCT
            QrKind.CRYPTO -> SenseEntityType.CRYPTO
            QrKind.AUTH -> SenseEntityType.AUTH
            QrKind.APP -> SenseEntityType.APP_LINK
            QrKind.MESSAGING -> SenseEntityType.MESSAGING
            QrKind.PAYMENT -> SenseEntityType.PAYMENT_QR
            QrKind.ID_CARD -> SenseEntityType.ID_CARD
            QrKind.BOARDING -> SenseEntityType.BOARDING_PASS
            QrKind.TEXT -> SenseEntityType.QR_TEXT
        }
        val title = when (payload) {
            is UpiPayload -> "UPI payment"
            is ContactPayload -> payload.title
            is WifiPayload -> payload.ssid
            is CalendarPayload -> payload.eventTitle
            is LinkPayload -> "Open link"
            is TextPayload -> "Code text"
            else -> payload.title
        }
        val display = when (payload) {
            is UpiPayload -> payload.raw.trim()
            is LinkPayload -> payload.url
            is TextPayload -> payload.title
            else -> payload.details.joinToString(" \u00B7 ")
                .ifBlank { payload.title }
        }
        val subtitle = when (payload) {
            is UpiPayload -> "Payment code"
            is WifiPayload ->
                if (payload.password.isNullOrEmpty()) {
                    "Open network"
                } else "Tap Join, or copy password"
            is TextPayload -> "Copy or search"
            else -> payload.kind.label
        }
        return QrPayload(
            kind, title, display, raw.trim(), subtitle)
    }

    fun wifiPassword(raw: String): String? =
        (QrPayloadLogic.parse(raw) as? WifiPayload)?.password


    // -----------------------------------------------------
    // Circle-to-select crop adjustment (Breeno flow):
    // after the lasso snaps to a rect, its corners/edges
    // stay draggable (enlarge/shrink) and the inside
    // moves the whole rect. Never a fixed auto-scan box.
    // -----------------------------------------------------

    enum class CropHandle {
        NONE, MOVE, TOP_LEFT, TOP_RIGHT,
        BOTTOM_LEFT, BOTTOM_RIGHT, LEFT, RIGHT, TOP, BOTTOM
    }

    /** Which part of [r] a touch at ([x],[y]) grabs. */
    fun hitCropHandle(
        r: SenseRect, x: Float, y: Float, grab: Float
    ): CropHandle {
        val nearL = kotlin.math.abs(x - r.left) <= grab
        val nearR = kotlin.math.abs(x - r.right) <= grab
        val nearT = kotlin.math.abs(y - r.top) <= grab
        val nearB = kotlin.math.abs(y - r.bottom) <= grab
        val inX = x >= r.left - grab && x <= r.right + grab
        val inY = y >= r.top - grab && y <= r.bottom + grab
        if (!inX || !inY) return CropHandle.NONE
        return when {
            nearL && nearT -> CropHandle.TOP_LEFT
            nearR && nearT -> CropHandle.TOP_RIGHT
            nearL && nearB -> CropHandle.BOTTOM_LEFT
            nearR && nearB -> CropHandle.BOTTOM_RIGHT
            nearL -> CropHandle.LEFT
            nearR -> CropHandle.RIGHT
            nearT -> CropHandle.TOP
            nearB -> CropHandle.BOTTOM
            else -> CropHandle.MOVE
        }
    }

    /**
     * Drag [handle] of [r] by ([dx],[dy]): edges/corners
     * resize, MOVE translates. Clamped inside
     * [boundsW]x[boundsH], never smaller than [minSize]
     * on either axis, never inverted.
     */
    fun adjustCrop(
        r: SenseRect, handle: CropHandle,
        dx: Float, dy: Float,
        boundsW: Float, boundsH: Float, minSize: Float
    ): SenseRect {
        var l = r.left; var t = r.top
        var rr = r.right; var b = r.bottom
        when (handle) {
            CropHandle.NONE -> return r
            CropHandle.MOVE -> {
                val w = r.width; val h = r.height
                l = (l + dx).coerceIn(0f, maxOf(0f, boundsW - w))
                t = (t + dy).coerceIn(0f, maxOf(0f, boundsH - h))
                rr = l + w; b = t + h
            }
            else -> {
                if (handle == CropHandle.LEFT ||
                    handle == CropHandle.TOP_LEFT ||
                    handle == CropHandle.BOTTOM_LEFT
                ) l += dx
                if (handle == CropHandle.RIGHT ||
                    handle == CropHandle.TOP_RIGHT ||
                    handle == CropHandle.BOTTOM_RIGHT
                ) rr += dx
                if (handle == CropHandle.TOP ||
                    handle == CropHandle.TOP_LEFT ||
                    handle == CropHandle.TOP_RIGHT
                ) t += dy
                if (handle == CropHandle.BOTTOM ||
                    handle == CropHandle.BOTTOM_LEFT ||
                    handle == CropHandle.BOTTOM_RIGHT
                ) b += dy
                l = l.coerceIn(0f, boundsW - minSize)
                t = t.coerceIn(0f, boundsH - minSize)
                rr = rr.coerceIn(minSize, boundsW)
                b = b.coerceIn(minSize, boundsH)
                // Min size wins over the dragged edge: the
                // opposite edge stays put, so shrinking
                // stops instead of flipping the rect.
                if (rr - l < minSize) {
                    if (handle == CropHandle.LEFT ||
                        handle == CropHandle.TOP_LEFT ||
                        handle == CropHandle.BOTTOM_LEFT
                    ) l = rr - minSize else rr = l + minSize
                }
                if (b - t < minSize) {
                    if (handle == CropHandle.TOP ||
                        handle == CropHandle.TOP_LEFT ||
                        handle == CropHandle.TOP_RIGHT
                    ) t = b - minSize else b = t + minSize
                }
                l = l.coerceAtLeast(0f); t = t.coerceAtLeast(0f)
                rr = rr.coerceAtMost(boundsW)
                b = b.coerceAtMost(boundsH)
            }
        }
        return SenseRect(l, t, rr, b)
    }

    // -----------------------------------------------------
    // Magic glow model (measured 2026-12-27, frame-diff of
    // Mohnish's Breeno recording vs ours, 30fps):
    //  - Ours saturated the corners (zone RGB-sum TL 267 /
    //    TR 289 vs Breeno plateau ~140 / ~150) because the
    //    old alpha clamped at 0.92 at the edge, which also
    //    flattened the brightness wave to invisible.
    //  - Breeno energy sits bottom-mid + side-mids, top
    //    corners nearly clean, and a diffuse wash tints
    //    the bottom third across the full width (centre
    //    y=0.75 still +35/+19/+47 over the dimmed page),
    //    reaching ~21% of width in from the sides.
    //  - Wave: zone peaks travel (TR 42.3s, BR 43.1s,
    //    BOT 43.8s, BL 45.8s, BOT again 47.2s), period
    //    ~4.6s, amplitude ~+-15% of zone brightness.
    //  - Entry: dim in one frame, colour blooms ~200ms
    //    with a small overshoot (act1 TL 194 at 0.7s,
    //    settling ~145), exit fades in ~200ms.
    // These constants are the single source the AGSL
    // shader, the pre-33 fallback and the unit tests all
    // mirror; alphaAt() is the CPU twin of the shader.
    // -----------------------------------------------------

    object Glow {
        // v4.2.75 retune to Breeno scan #1 (first-trigger
        // flood), NOT the weak scan #2 the v4.2.74 retune
        // targeted (DIFF-v4274-vs-BREENO.md: that choice
        // was the root cause of the 55% verdict). CPU-sim
        // verified over the Breeno clean page, dim 0.24:
        // edge sat mean 28.1 peak 37.5 trough 20.0 lum
        // 70.8; bottom 40.0/91.4; left 32.5/62.2; right
        // 21.3/65.6; top 17.6/64.0; lower 30.3/83.5;
        // band decay 0.79; %sat>25 peak 45.7; entry lower
        // sat 46.3 at 0.20s; frame-diff 0.63; side-bottom
        // corr <= 0.86. Two passes in the shader: SrcOver
        // wash + Screen light-leak flood (alpha-over-dim
        // alone cannot add light; bottom lum 97 measured).
        const val WASH_AMP = 0.22f
        const val WASH_LEN = 0.46f // x screen width
        const val WIDE_AMP = 0.30f
        const val WIDE_LEN = 0.48f
        const val CORE_AMP = 0.08f
        const val CORE_LEN = 0.011f
        const val RIBBON_AMP = 0.38f
        const val RIBBON_LEN = 0.45f
        /** Top edge carries this fraction of bottom boost. */
        const val TOP_BOOST = 0.90f
        const val BOOST_POW = 1.2f
        /** Corners damped vs edge-mids. */
        const val CORNER_DAMP = 0.90f
        /** Bottom-third inner wash, centre-belled. */
        const val BOT_AMP = 0.24f
        const val BOT_START = 0.38f // y fraction where it begins
        const val CLAMP = 0.82f
        /** Overall wash alpha scale (flood is separate). */
        const val ALPHA_SCALE = 0.115f
        /** Screen-blend light-leak flood amplitudes. */
        const val FLOOD_BOT = 0.30f
        const val FLOOD_TL = 0.14f
        const val FLOOD_LEFT = 0.11f
        const val FLOOD_RIGHT = 0.11f
        const val FLOOD_TR = 0.16f
        const val FLOOD_TOP = 0.18f
        /** Inward travelling wavefront + entry rush. */
        const val WAVE_AMP = 0.42f
        const val ENTRY_AMP = 0.22f
        /** Entry bloom: overshoot then settle (flood
         *  first, recede — measured scan #1 entry). */
        const val BLOOM_RISE_MS = 260
        const val BLOOM_OVERSHOOT = 1.35f
        const val BLOOM_SETTLE_MS = 460
        /** Breathing period, seconds (measured 2.50). */
        const val FLOW_BREATH_PERIOD_S = 2.5f
        /** Rim saturation factor trough -> bottom peak. */
        const val FLOW_SAT_TROUGH = 0.50f
        const val FLOW_SAT_PEAK = 0.95f
        /** Inward propagation, dp/sec (measured ~98). */
        const val FLOW_INWARD_DP_S = 98f
        /** Bottom lag behind sides, seconds (~0.25). */
        const val FLOW_BOTTOM_LAG_S = 0.25f
        /** Persistent static glow, highlight phase.
         *  Neutral blue-grey, equal every side (measured
         *  RGB ~48,52,58, sat 9-11); the frozen scan
         *  palette left a hole on the right (sat 4.5). */
        const val STATIC_STRENGTH = 0.36f
        /** Dimmer static glow while selecting. */
        const val SELECT_STRENGTH = 0.32f
        /** Selection surround dim (Breeno darkens only
         *  slightly; 0.46 was far too heavy). */
        const val SELECT_DIM = 0.22f
        /** Settle: gradual drain, then dim pause, then
         *  slabs+static+X step in together (measured
         *  0.27-0.30s drain + 1.37s pause; ours was a
         *  1-frame cut with no pause). */
        const val SETTLE_DRAIN_MS = 280
        const val SETTLE_PAUSE_MS = 1250
        /** Minimum living-scan time so the envelope swell
         *  + one full breath are seen even when OCR is
         *  fast (Breeno scan #1 ran 5.67s of real work;
         *  faking all of it would be pure friction). */
        const val MIN_SCAN_MS = 2750

        /** Side amplitude weight: B1.0 L0.70 R0.74 T0.44. */
        fun sideWeight(angleRad: Float): Float =
            0.72f + 0.28f * kotlin.math.sin(angleRad) +
                0.02f * kotlin.math.cos(angleRad)

        /**
         * CPU twin of shader saturation factor at a
         * point: 2.5s breathing, inward phase lag,
         * bottom lags sides 0.25s, rim-weighted, phase
         * offset so the first peak lands ~0.42s after
         * entry (inside the bloom settle).
         */
        fun saturationAt(
            angleRad: Float, dFrac: Float, timeS: Float
        ): Float {
            val w = sideWeight(angleRad)
            val phase = 6.28318f * timeS /
                FLOW_BREATH_PERIOD_S + 1.15f - 10.6f * dFrac -
                0.63f * maxOf(
                    kotlin.math.sin(angleRad), 0f
                )
            val pulse = 0.5f + 0.5f *
                kotlin.math.sin(phase)
            val rim = kotlin.math.exp(-dFrac / 0.10f)
            return FLOW_SAT_TROUGH +
                (FLOW_SAT_PEAK - FLOW_SAT_TROUGH) *
                w * pulse * rim +
                0.10f * pulse * (1f - rim)
        }

        /** Scanning plateau strength (flood included). */
        const val SCAN_STRENGTH = 1.05f
        const val LASSO_STRENGTH = 1.0f

        /**
         * CPU twin of the GLOW_AGSL wash-pass alpha at a
         * point (fbm plume at its mean 0.5, organic ~1.0,
         * spatial warp at 0). The Screen flood pass is
         * simulated separately (see verification report);
         * this twin covers the SrcOver wash only.
         */
        fun alphaAt(
            dFrac: Float, angleRad: Float,
            xFrac: Float, yFrac: Float,
            timeS: Float = 0f, strength: Float = 1f
        ): Float {
            val s = kotlin.math.sin(angleRad)
            val w = sideWeight(angleRad)
            val phase = 2.5133f * timeS + 1.15f -
                10.6f * dFrac - 0.63f * maxOf(s, 0f)
            val pulse = 0.5f + 0.5f *
                kotlin.math.sin(phase)
            val wash = WASH_AMP *
                (0.15f + 1.35f * w.pow(1.5f) * pulse) *
                kotlin.math.exp(
                    -(dFrac / WASH_LEN).pow(2.2f)
                )
            val wide = WIDE_AMP *
                (0.58f + 0.60f * pulse) *
                kotlin.math.exp(
                    -(dFrac / WIDE_LEN).pow(2.0f)
                )
            val core = CORE_AMP *
                (0.35f + 1.15f * w * pulse) *
                kotlin.math.exp(-dFrac / CORE_LEN)
            // plume^2.5 at plume=0.5 is 0.177.
            val ribbon = RIBBON_AMP * 0.177f *
                kotlin.math.exp(-dFrac / RIBBON_LEN) *
                (0.7f + 0.6f * pulse)
            val fph = (timeS / 1.25f) % 1f
            val fd = fph * 0.30f
            val wave = kotlin.math.exp(
                -((dFrac - fd) / 0.06f).let { it * it }
            ) * (1f - fph).pow(1.5f) * (0.45f + 0.55f * w)
            val entry = kotlin.math.exp(
                -((dFrac - timeS * 0.55f) / 0.06f)
                    .let { it * it }
            ) * kotlin.math.exp(-timeS * 2.2f)
            val boost = TOP_BOOST + (1f - TOP_BOOST) *
                ((s + 1f) / 2f).pow(BOOST_POW)
            val corner = 1f - (1f - CORNER_DAMP) *
                kotlin.math.abs(kotlin.math.sin(2f * angleRad))
            val bell = maxOf(0f, 1f - (2f * xFrac - 1f).let {
                it * it
            }).pow(0.8f)
            val botT = maxOf(
                0f, (yFrac - BOT_START) / (1f - BOT_START)
            )
            val bot = BOT_AMP * botT.pow(1.7f) * bell *
                (0.70f + 0.60f * pulse)
            val envT = (timeS / 2.5f).coerceIn(0f, 1f)
            val env = 0.80f + 0.20f *
                envT * envT * (3f - 2f * envT)
            val a = boost * corner *
                (wash + wide + core + ribbon +
                    WAVE_AMP * wave + ENTRY_AMP * entry) + bot
            return (a * ALPHA_SCALE).coerceIn(0f, CLAMP) *
                strength * env
        }

        private fun Float.pow(e: Float): Float =
            Math.pow(toDouble(), e.toDouble()).toFloat()
    }

    // -----------------------------------------------------
    // Feedback pill + press feel (pure specs, UI mirrors)
    // -----------------------------------------------------

    enum class FeedbackKind { SAVED, COPIED, FAILED }

    object Feedback {
        const val SHOW_MS = 2600L
        const val POP_FROM_SCALE = 0.6f
        // Apple-style spring: quick, one soft overshoot.
        const val SPRING_DAMPING = 0.55f
        const val SPRING_STIFFNESS = 520f
        const val CHECK_DRAW_MS = 320
        fun label(kind: FeedbackKind): String = when (kind) {
            FeedbackKind.SAVED -> "Saved"
            FeedbackKind.COPIED -> "Copied"
            FeedbackKind.FAILED -> "Couldn't do that"
        }
    }

    object Press {
        /** Icon buttons dip a touch more than wide pills. */
        const val ICON_SCALE = 0.90f
        const val PILL_SCALE = 0.96f
        const val CHIP_SCALE = 0.94f
        const val SPRING_DAMPING = 0.60f
        const val SPRING_STIFFNESS = 640f
    }

    /**
     * Which external launches must dismiss the overlay
     * first (recorded defect, 2026-12-27): the crop
     * toolbar's image Share/Edit and web Search produced
     * zero visible response for 6.4s of taps — their
     * chooser/browser activity opens UNDER the full-screen
     * TYPE_APPLICATION_OVERLAY window (or the launch is
     * dropped), while the ColorOS text sharesheet draws
     * above it and returns to the scan on cancel (38.1s
     * in, 40.3s back to the extract sheet). So image
     * share/edit + search dismiss on accepted launch;
     * text share keeps the scan alive underneath.
     */
    enum class ExternalKind { IMAGE_SHARE, IMAGE_EDIT, SEARCH, TEXT_SHARE }

    fun dismissOverlayFor(kind: ExternalKind): Boolean =
        kind != ExternalKind.TEXT_SHARE

    // -----------------------------------------------------
    // After-scan highlight (measured 2026-12-27 from the
    // Breeno recording, 862x1920, vs our recording)
    // -----------------------------------------------------

    /**
     * Breeno after-scan look, pixel-measured: the page
     * surround is blurred and washed ~6% white (dark page
     * bg 34,35,42 -> 47,51,57); every text line sits in a
     * sharp chip of the ORIGINAL pixels (chip interior
     * 34,35,42 = untouched page), pad ~7-12px / radius
     * ~8px at recording scale (~3.5dp / 4dp / 3.5dp).
     * Selected text: muted rose 205,120,124 at ~0.30
     * alpha inside the chip (chip 34,35,42 -> 84,61,64,
     * glyphs stay readable 221,198,204), tight to the
     * glyph box so a dark chip rim remains. Our old
     * FF5CA8 at 0.50 with no chips was far more saturated
     * and washed the text out.
     */
    object Highlight {
        const val SELECT_COLOR = 0xFFCD787CL
        const val SELECT_ALPHA = 0.30f
        const val SELECT_PAD_DP = 1f
        const val SELECT_RADIUS_DP = 3f
        // Per-line dark slab (measured): fill RGB
        // 34,35,42 (~28% black over the blurred
        // surround 47,51,57), radius 6-10px, left
        // padding 12px, text contrast 10.7:1, slabs
        // cover ~43% of the page, appear in one step.
        // Implemented as slab fill + sharp original
        // line re-drawn inside it, so the fill is the
        // measured colour and glyphs keep full contrast
        // (our pink was 5.6:1, half of Breeno's).
        const val SLAB_FILL = 0xFF22232AL // 34,35,42
        const val CHIP_PAD_X_DP = 3.5f
        const val CHIP_PAD_Y_DP = 2.5f
        const val CHIP_RADIUS_DP = 3f // ~8px
        const val SURROUND_WASH_ALPHA = 0.10f
        /** Screenshot downscale for the surround blur. */
        const val BLUR_DOWNSCALE = 28
    }

    // -----------------------------------------------------
    // External action return (share/edit/search/entity):
    // the scan NEVER dismisses on a button action. The
    // overlay hides while the external activity is up and
    // re-shows when the scanned app is foreground again.
    // Only the X (or Back on the scan itself) dismisses.
    // -----------------------------------------------------

    object ExternalReturn {
        enum class Decision { WAIT, MARK_EXTERNAL, RESHOW }

        /** Chooser/resolver/system surfaces: external, but
         *  never the scanned page itself. */
        private val SYSTEM_PKGS = setOf(
            "com.android.systemui"
        )

        fun decide(
            scannedPkg: String,
            externalSeen: Boolean,
            foregroundPkg: String,
            ownPkg: String
        ): Decision {
            val fg = foregroundPkg.trim()
            if (fg.isEmpty() || fg == ownPkg ||
                fg in SYSTEM_PKGS
            ) return Decision.WAIT
            if (scannedPkg.isNotEmpty() && fg == scannedPkg) {
                return if (externalSeen) Decision.RESHOW
                else Decision.WAIT
            }
            return Decision.MARK_EXTERNAL
        }

        /** Launch silently blocked (BAL) and nothing ever
         *  came up: bring the scan back so the tap is
         *  visibly answered instead of a vanished scan. */
        fun launchNeverAppeared(
            externalSeen: Boolean, hiddenForMs: Long
        ): Boolean = !externalSeen && hiddenForMs >= 4_000L
    }

    // -----------------------------------------------------
    // Honest copy (single source for page + popup + board)
    // -----------------------------------------------------

    object Copy {
        const val NAME = "Screen Sense"
        const val TAGLINE =
            "Reads this screen. Acts on it. Nothing leaves the phone."
        const val EXPLAIN_TITLE = "Screen Sense"
        const val EXPLAIN_BODY =
            "Tap Screen Sense and the island reads the screen " +
                "you are on — text first, then on-device OCR " +
                "for images — and shows actions: pay a UPI QR, " +
                "call a number, copy a code, open a link or " +
                "address.\n\n" +
                "Everything runs on this phone. The screenshot " +
                "is never saved or uploaded, and Mohnish Island " +
                "has no internet permission. Apps that block " +
                "screenshots (banking, payment PIN screens) " +
                "cannot be read — Screen Sense will say so.\n\n" +
                "Two-finger press is a system-only gesture, so " +
                "use the Toolbox tile, the Quick Settings tile, " +
                "or set long-press on the pill."
        const val SECURE_TITLE = "This app blocks screenshots"
        const val SECURE_BODY =
            "Banking and payment apps protect their screen. " +
                "Screen Sense cannot read it, and that is a " +
                "good thing. Text the app itself exposes may " +
                "still be shown below."
        const val EMPTY_TITLE = "Nothing to act on"
        const val EMPTY_BODY =
            "No text, code or link found on this screen."
        const val NO_A11Y_TITLE = "Accessibility is off"
        const val NO_A11Y_BODY =
            "Screen Sense reads the screen through " +
                "Accessibility, the same switch the island " +
                "uses. Turn it on, then try again."
    }
}

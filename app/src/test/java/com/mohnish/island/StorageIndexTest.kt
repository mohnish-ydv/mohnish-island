package com.mohnish.island

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Storage instant loading: persisted scan index
 *  encode/decode, freshness, partial-refresh merge. */
class StorageIndexTest {

    private fun entry(
        name: String, uri: String, ms: Long
    ) = ScanIndexLogic.Entry(name, uri, ms)

    @Test fun indexRoundTrips() {
        val index = listOf(
            entry("Scan_1.pdf", "content://media/1", 300L),
            entry("Scan\t2.jpg", "file:///a b/2.jpg", 200L),
            entry("Scan\\3.jpg", "content://media/3", 100L)
        )
        assertEquals(
            index,
            ScanIndexLogic.decode(
                ScanIndexLogic.encode(index)))
    }

    @Test fun emptyIndexDecodesEmpty() {
        assertEquals(
            emptyList<ScanIndexLogic.Entry>(),
            ScanIndexLogic.decode(""))
        assertEquals(
            "",
            ScanIndexLogic.encode(emptyList()))
    }

    @Test fun malformedLinesSkipped() {
        val stored = listOf(
            "garbage",
            "only\ttwo",
            "Scan.pdf\t\t123",
            "Scan.pdf\tcontent://media/9\tnotanumber",
            "Scan.pdf\tcontent://media/9\t456"
        ).joinToString("\n")
        // Blank-uri and wrong-field lines drop; the
        // duplicate uri keeps the first surviving entry.
        assertEquals(
            listOf(entry("Scan.pdf", "content://media/9", 0L)),
            ScanIndexLogic.decode(stored))
    }

    @Test fun freshOnlyWithinTtl() {
        val now = 1_000_000L
        assertTrue(
            ScanIndexLogic.isFresh(now - 1_000L, now))
        assertFalse(
            ScanIndexLogic.isFresh(
                now - ScanIndexLogic.FRESH_MS, now))
        assertFalse(ScanIndexLogic.isFresh(0L, now))
        // Clock skew (index from the future) rescans.
        assertFalse(
            ScanIndexLogic.isFresh(now + 1_000L, now))
    }

    @Test fun mergeKeepsCachedUntilAuthoritative() {
        val cached = listOf(
            entry("Old.pdf", "content://media/1", 100L),
            entry("Gone.jpg", "content://media/2", 90L)
        )
        val fresh = listOf(
            entry("Old.pdf", "content://media/1", 150L),
            entry("New.jpg", "content://media/3", 200L)
        )
        // Fresh copy wins, unseen cached copy stays (no
        // flicker), newest first.
        assertEquals(
            listOf(
                entry("New.jpg", "content://media/3", 200L),
                entry("Old.pdf", "content://media/1", 150L),
                entry("Gone.jpg", "content://media/2", 90L)
            ),
            ScanIndexLogic.merged(cached, fresh))
    }

    @Test fun mergeCapsAtMax() {
        val many = (1..ScanIndexLogic.MAX + 50).map {
            entry("S$it.jpg", "content://media/$it", it.toLong())
        }
        assertEquals(
            ScanIndexLogic.MAX,
            ScanIndexLogic.merged(emptyList(), many).size)
    }
}

/** Doc scan JPG/PDF delete independently: copy targets
 *  for one kind never include the other. */
class ScanCopyIndependenceTest {

    private val copies = listOf(
        "Scan_20261218_180457.jpg" to "content://media/1",
        "Scan_20261218_180457.jpg" to "content://media/2",
        "Scan_20261218_180457.pdf" to "content://media/3"
    )

    @Test fun photoDeleteTargetsOnlyJpgs() {
        assertEquals(
            listOf("content://media/1", "content://media/2"),
            ScanLogic.copyUris(copies, pdf = false))
    }

    @Test fun pdfDeleteTargetsOnlyPdf() {
        assertEquals(
            listOf("content://media/3"),
            ScanLogic.copyUris(copies, pdf = true))
    }

    @Test fun singleKindScanHasNoOtherTarget() {
        val pdfOnly = listOf(
            "Scan.pdf" to "content://media/9")
        assertEquals(
            emptyList<String>(),
            ScanLogic.copyUris(pdfOnly, pdf = false))
        assertEquals(
            listOf("content://media/9"),
            ScanLogic.copyUris(pdfOnly, pdf = true))
    }
}

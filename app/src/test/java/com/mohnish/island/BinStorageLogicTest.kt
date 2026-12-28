package com.mohnish.island

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** v4.2.33 chunk B: pin Bin, scan Bin/viewer, Storage
 *  derivation, toolbox hold-to-dismiss. Pure logic. */
class BinStorageLogicTest {

    // ---- Pin Bin ----

    @Test fun pinDeleteMovesToBinNotGone() {
        val (history, bin) = PinBinLogic.deleted(
            listOf("a", "b", "c"), listOf("old"), "b")
        assertEquals(listOf("a", "c"), history)
        assertEquals(listOf("b", "old"), bin)
    }

    @Test fun pinDeletePhantomIsNoOp() {
        val (history, bin) = PinBinLogic.deleted(
            listOf("a"), listOf("x"), "zzz")
        assertEquals(listOf("a"), history)
        assertEquals(listOf("x"), bin)
    }

    @Test fun pinClearAllMovesAllToBinInOrder() {
        val (history, bin) = PinBinLogic.cleared(
            listOf("new", "mid", "old"), listOf("older"))
        assertEquals(emptyList<String>(), history)
        assertEquals(
            listOf("new", "mid", "old", "older"), bin)
    }

    @Test fun pinRestoreReturnsToFrontDeduped() {
        val (history, bin) = PinBinLogic.restored(
            listOf("a"), listOf("b", "c"), "c")
        assertEquals(listOf("c", "a"), history)
        assertEquals(listOf("b"), bin)
        // Restoring an absent pin changes nothing.
        val (h2, b2) = PinBinLogic.restored(
            history, bin, "zzz")
        assertEquals(history, h2)
        assertEquals(bin, b2)
    }

    @Test fun pinBinCapAndForeverAndRoundTrip() {
        var bin = emptyList<String>()
        var history = (1..40).map { "pin $it" }
        val cleared = PinBinLogic.cleared(history, bin)
        history = cleared.first; bin = cleared.second
        assertEquals(40, bin.size)
        assertEquals(
            listOf("pin 2"),
            PinBinLogic.deletedForever(
                listOf("pin 1", "pin 2"), "pin 1"))
        val encoded = PinHistoryLogic.encode(bin)
        assertEquals(
            bin,
            PinHistoryLogic.decode(encoded, PinBinLogic.MAX))
    }

    @Test fun binsAndStorageInCompleteBackup() {
        // v4.2.64 owner order: nothing user-made left behind.
        assertTrue(BackupLogic.exportable("pin_history"))
        assertTrue(BackupLogic.exportable("pin_bin"))
        assertTrue(BackupLogic.exportable("scan_bin"))
        assertTrue(BackupLogic.exportable("storage_refs"))
    }

    // ---- Scan Bin ----

    private fun entry(uri: String) = ScanBinLogic.Entry(
        "Scan_20261218_180000.pdf", uri, 100L, 200L)

    @Test fun scanBinAddRemoveVisible() {
        var bin = ScanBinLogic.added(
            emptyList(),
            listOf(entry("content://a"), entry("content://b")))
        // Duplicate URI never double-binned.
        bin = ScanBinLogic.added(bin, listOf(entry("content://a")))
        assertEquals(2, bin.size)
        val visible = ScanBinLogic.visible(
            listOf("content://a", "content://c"), bin) { it }
        assertEquals(listOf("content://c"), visible)
        bin = ScanBinLogic.removed(bin, listOf("content://a"))
        assertEquals(
            listOf("content://b"),
            bin.map { it.uri })
    }

    @Test fun scanBinEncodeRoundTripAndMalformed() {
        val bin = listOf(
            ScanBinLogic.Entry(
                "weird\tname\n.pdf", "content://x/1", 5L, 6L),
            entry("file:///data/Scan.jpg"))
        assertEquals(
            bin, ScanBinLogic.decode(ScanBinLogic.encode(bin)))
        assertEquals(
            emptyList<ScanBinLogic.Entry>(),
            ScanBinLogic.decode("garbage\n\t\t\n"))
        // One malformed line does not lose the rest.
        val mixed = "bad line\n" + ScanBinLogic.encode(bin)
        assertEquals(bin, ScanBinLogic.decode(mixed))
    }

    // ---- Scan grouping / viewer math ----

    @Test fun scanKindStemTitle() {
        assertEquals(
            ScanLogic.Kind.PDF, ScanLogic.kind("Scan.PDF"))
        assertEquals(
            ScanLogic.Kind.IMAGE, ScanLogic.kind("a.jpeg"))
        assertEquals(
            ScanLogic.Kind.OTHER, ScanLogic.kind("a.txt"))
        assertEquals(
            "scan_20261218_180000",
            ScanLogic.stem("Scan_20261218_180000.pdf"))
        assertEquals(
            "Scan",
            ScanLogic.displayTitle("Scan_20261218_180000.pdf"))
        assertEquals(
            "My Receipt",
            ScanLogic.displayTitle("My_Receipt.jpg"))
    }

    @Test fun scanPrimaryPdfThumbImage() {
        val copies = listOf(
            "Scan_1.jpg" to 10L,
            "Scan_1.pdf" to 9L,
            "Scan_1.jpg" to 11L)
        val primary = ScanLogic.primary(
            copies, { it.first }, { it.second })
        assertEquals("Scan_1.pdf", primary?.first)
        val thumb = ScanLogic.thumbnailSource(
            copies, { it.first }, { it.second })
        assertEquals(11L, thumb?.second)
    }

    @Test fun sampleSizeAndClamps() {
        assertEquals(2, ScanLogic.sampleSize(800, 600, 240))
        assertEquals(16, ScanLogic.sampleSize(4000, 3000, 240))
        assertEquals(1, ScanLogic.sampleSize(0, 0, 240))
        assertEquals(0, ScanLogic.clampPage(-1, 5))
        assertEquals(4, ScanLogic.clampPage(99, 5))
        assertEquals(0, ScanLogic.clampPage(2, 0))
        assertEquals(1f, ScanLogic.clampZoom(0.2f))
        assertEquals(5f, ScanLogic.clampZoom(99f))
        assertEquals(1f, ScanLogic.clampZoom(Float.NaN))
        assertEquals(0f, ScanLogic.clampPan(500f, 1f, 1000f))
        assertEquals(
            500f, ScanLogic.clampPan(900f, 2f, 1000f))
        assertEquals(
            -500f, ScanLogic.clampPan(-900f, 2f, 1000f))
    }

    // ---- Storage derivation ----

    @Test fun storageLinkExtraction() {
        assertEquals(
            "https://example.com/a?b=1",
            StorageLogic.extractUrl(
                "Read https://example.com/a?b=1."))
        assertEquals(
            "https://www.example.com/x",
            StorageLogic.extractUrl("www.example.com/x, ok"))
        assertNull(StorageLogic.extractUrl("just a note"))
    }

    @Test fun storagePinClassification() {
        assertEquals(
            StorageLogic.PinKind.LINK,
            StorageLogic.classifyPin("https://a.b/c"))
        assertEquals(
            StorageLogic.PinKind.DOCUMENT,
            StorageLogic.classifyPin(
                "Document: content://media/external/file/9"))
        assertEquals(
            StorageLogic.PinKind.DOCUMENT,
            StorageLogic.classifyPin("Saved Scan_20261218.pdf"))
        assertEquals(
            StorageLogic.PinKind.NOTE,
            StorageLogic.classifyPin("buy milk"))
    }

    @Test fun storagePinTitles() {
        assertEquals(
            "Example",
            StorageLogic.pinTitle(
                "Example: https://example.com/page"))
        assertEquals(
            "example.com",
            StorageLogic.pinTitle("https://www.example.com/p"))
        // Chunk A doc-reference note format.
        assertEquals(
            "Scan (3 pages)",
            StorageLogic.pinTitle(
                "Scan (3 pages) · " +
                    "content://media/external/file/9"))
        assertEquals(
            StorageLogic.PinKind.DOCUMENT,
            StorageLogic.classifyPin(
                "Scan · content://media/external/file/9"))
    }

    @Test fun storageRefsRoundTripDedupe() {
        var refs = StorageLogic.added(
            emptyList(),
            StorageLogic.Entry(
                "link", "A", "https://a.b", 1L))
        refs = StorageLogic.added(
            refs,
            StorageLogic.Entry(
                "link", "A2", "https://a.b", 2L))
        assertEquals(1, refs.size)
        assertEquals("A2", refs.first().title)
        assertEquals(
            refs,
            StorageLogic.decode(StorageLogic.encode(refs)))
        assertEquals(
            StorageLogic.Tab.PHOTOS,
            StorageLogic.tabOf("photo"))
        assertEquals(
            StorageLogic.Tab.DOCUMENTS,
            StorageLogic.tabOf("document"))
    }

    @Test fun storageTileInCatalogAndDefault() {
        assertTrue(
            ToolboxLogic.CATALOG.any { it.key == "storage" })
        assertTrue("storage" in ToolboxLogic.DEFAULT)
        assertTrue(HudLogic.isHudMode("storage"))
    }

}

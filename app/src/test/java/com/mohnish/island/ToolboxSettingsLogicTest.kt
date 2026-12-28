package com.mohnish.island

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Toolbox tab overhaul: counts, drag reorder, long-press
 *  preservation, live-tick gating. Pure logic. */
class ToolboxSettingsLogicTest {

    private fun scan(
        vararg uris: String,
        image: Boolean = true, pdf: Boolean = false
    ) = ToolboxSettingsLogic.ScanShape(
        uris.toList(), image, pdf)

    @Test fun storageCountMirrorsHudRows() {
        // Image+PDF scan = 2 rows; image-only = 1.
        val scans = listOf(
            scan("content://a.jpg", "content://a.pdf",
                pdf = true),
            scan("content://b.jpg")
        )
        val pins = listOf(
            "Read https://example.com/x",
            "Again https://example.com/x", // dup URL
            "Scan · content://a.pdf", // same file as scan
            "Notes · content://other.pdf", // own doc row
            "plain note" // not Storage
        )
        val refs = listOf(
            StorageLogic.Entry(
                "link", "Ex", "https://example.com/x", 1L),
            StorageLogic.Entry(
                "link", "New", "https://new.example", 2L),
            StorageLogic.Entry(
                "photo", "P", "content://b.jpg", 3L)
        )
        // 3 scan rows + 1 link pin + 1 doc pin + 1 link ref
        assertEquals(
            6,
            ToolboxSettingsLogic.storageCount(scans, pins, refs))
        assertEquals(
            0,
            ToolboxSettingsLogic.storageCount(
                emptyList(), emptyList(), emptyList()))
    }

    @Test fun binCountExcludesPlainNotePins() {
        assertEquals(
            4,
            ToolboxSettingsLogic.binCount(
                2,
                listOf(
                    "plain note",
                    "https://example.com",
                    "Doc · content://x.pdf"
                )))
        assertEquals(
            0,
            ToolboxSettingsLogic.binCount(
                0, listOf("plain note")))
    }

    @Test fun movedToReordersAndClamps() {
        val list = listOf("a", "b", "c", "d")
        assertEquals(
            listOf("b", "c", "a", "d"),
            ToolboxSettingsLogic.movedTo(list, 0, 2))
        assertEquals(
            listOf("d", "a", "b", "c"),
            ToolboxSettingsLogic.movedTo(list, 3, 0))
        assertEquals(
            listOf("b", "c", "d", "a"),
            ToolboxSettingsLogic.movedTo(list, 0, 99))
        assertEquals(
            list, ToolboxSettingsLogic.movedTo(list, 1, 1))
        assertEquals(
            list, ToolboxSettingsLogic.movedTo(list, 9, 0))
        assertEquals(
            emptyList<String>(),
            ToolboxSettingsLogic.movedTo(emptyList(), 0, 0))
    }

    @Test fun toggleNeverOverwritesChosenAction() {
        assertEquals(
            false to "screenshot",
            ToolboxSettingsLogic.toggleLongPress(
                false, "screenshot"))
        assertEquals(
            true to "screenshot",
            ToolboxSettingsLogic.toggleLongPress(
                true, "screenshot"))
        assertEquals(
            true to "toolbox",
            ToolboxSettingsLogic.useToolbox())
    }

    @Test fun countLabelWording() {
        assertEquals("Empty", ToolboxSettingsLogic.countLabel(0))
        assertEquals("1 item", ToolboxSettingsLogic.countLabel(1))
        assertEquals(
            "5 items", ToolboxSettingsLogic.countLabel(5))
    }

    @Test fun categoriesPartitionCatalogExactlyOnce() {
        val grouped = ToolboxSettingsLogic.CATEGORIES
            .flatMap { it.second }
        assertEquals(
            ToolboxLogic.CATALOG.map { it.key }.toSet(),
            grouped.toSet())
        assertEquals(grouped.size, grouped.toSet().size)
    }

    @Test fun availableByCategoryDropsAddedAndEmpty() {
        val available = ToolboxSettingsLogic
            .availableByCategory(ToolboxLogic.DEFAULT)
        // Default holds all of Capture/Time/Notes and
        // torch/internet/volume/dnd.
        // v4.2.52: Screen Sense tile removed from the catalog.
        assertEquals(
            listOf("Controls", "Play"),
            available.map { it.first })
        assertEquals(
            listOf("brightness", "assistant"),
            available.first { it.first == "Controls" }.second)
        assertTrue(
            ToolboxSettingsLogic.availableByCategory(
                ToolboxLogic.CATALOG.map { it.key }
            ).isEmpty())
    }

    @Test fun pageCountEditBlankPageOnlyWhenFull() {
        assertEquals(1, ToolboxSettingsLogic.pageCount(0, false))
        assertEquals(1, ToolboxSettingsLogic.pageCount(0, true))
        assertEquals(1, ToolboxSettingsLogic.pageCount(6, false))
        assertEquals(2, ToolboxSettingsLogic.pageCount(6, true))
        assertEquals(2, ToolboxSettingsLogic.pageCount(7, true))
        assertEquals(3, ToolboxSettingsLogic.pageCount(16, false))
        assertEquals(3, ToolboxSettingsLogic.pageCount(16, true))
        assertEquals(4, ToolboxSettingsLogic.pageCount(18, true))
    }

    @Test fun slotTargetClampsToLastTile() {
        assertEquals(
            0, ToolboxSettingsLogic.slotTarget(0, 0, 0, 16))
        assertEquals(
            5, ToolboxSettingsLogic.slotTarget(0, 2, 1, 16))
        assertEquals(
            11, ToolboxSettingsLogic.slotTarget(1, 2, 1, 16))
        // Empty slot on the last page targets the end.
        assertEquals(
            15, ToolboxSettingsLogic.slotTarget(2, 2, 1, 16))
        assertEquals(
            0, ToolboxSettingsLogic.slotTarget(2, 2, 1, 0))
    }

    @Test fun removedTilesGoneAndMigratedSilently() {
        val removed = listOf(
            "screenshot", "copy_otp", "play_pause", "inbox")
        removed.forEach { key ->
            assertFalse(ToolboxLogic.CATALOG.any {
                it.key == key })
            assertFalse(key in ToolboxLogic.DEFAULT)
            assertFalse(ToolboxSettingsLogic.CATEGORIES
                .any { key in it.second })
        }
        // Stored layout from before the removal: tiles
        // drop out, order of the rest is preserved.
        assertEquals(
            listOf("qr", "torch", "pin_note", "internet"),
            ToolboxLogic.parse(
                "qr,screenshot,torch,copy_otp," +
                    "pin_note,play_pause,inbox,internet"))
        // A layout of only removed tiles stays empty
        // (remove-all is a real choice, no DEFAULT refill).
        assertEquals(
            emptyList<String>(),
            ToolboxLogic.parse(
                "screenshot,copy_otp,play_pause,inbox"))
    }

    @Test fun liveTickOnlyForLiveTilesOnVisiblePage() {
        assertTrue(
            ToolboxLogic.needsLiveTick(listOf("qr", "torch")))
        assertTrue(ToolboxLogic.needsLiveTick(listOf("dnd")))
        assertFalse(
            ToolboxLogic.needsLiveTick(listOf("play_pause")))
        assertFalse(
            ToolboxLogic.needsLiveTick(
                listOf("qr", "doc", "scans", "storage",
                    "timer", "pin_note")))
        assertFalse(ToolboxLogic.needsLiveTick(emptyList()))
    }
}

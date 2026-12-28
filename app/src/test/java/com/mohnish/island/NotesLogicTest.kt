package com.mohnish.island

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NotesLogicTest {

    private fun note(
        title: String = "Trip",
        blocks: List<NotesLogic.NoteBlock> = listOf(
            NotesLogic.NoteBlock("b0", "Pack bags")),
        modified: Long = 1000L
    ) = NotesLogic.NoteItem(
        id = "n1", title = title, blocks = blocks,
        createdMs = 500L, modifiedMs = modified)

    @Test
    fun encodeDecodeRoundTrip() {
        val original = note(
            blocks = listOf(
                NotesLogic.NoteBlock(
                    "b0", "Hello\tworld\nline2",
                    style = NotesLogic.ParaStyle.HEADING,
                    spans = listOf(
                        NotesLogic.SpanMark(
                            0, 5, bold = true,
                            color = 0xFFFFD60AL))),
                NotesLogic.NoteBlock(
                    "b1", "Milk",
                    kind = NotesLogic.BlockKind.CHECK,
                    checked = true, indent = 1),
                NotesLogic.NoteBlock(
                    "b2",
                    kind = NotesLogic.BlockKind.TABLE,
                    table = listOf(
                        listOf("A", "B"),
                        listOf("1", "2"))))
        ).copy(
            pinned = true, folder = "Work", skin = 3,
            reminderMs = 9999L,
            attachments = listOf(
                NotesLogic.Attachment(
                    "a1", "VOICE", "/x/voice.m4a",
                    "Voice note", "65000|10,50,90"),
                NotesLogic.Attachment(
                    "a2", "PHOTO", "/x/photo.jpg", "Photo")))
        val decoded = NotesLogic.decode(
            NotesLogic.encode(listOf(original)))
        assertEquals(1, decoded.size)
        assertEquals(original, decoded[0])
    }

    @Test
    fun decodeSkipsMalformed() {
        assertTrue(NotesLogic.decode("").isEmpty())
        assertTrue(
            NotesLogic.decode("garbage\n\nmore").isEmpty())
        val mixed = NotesLogic.encode(listOf(note())) +
            "\n\nbroken\trow"
        assertEquals(1, NotesLogic.decode(mixed).size)
    }

    @Test
    fun emptyAndTitlePreview() {
        val blank = NotesLogic.blankNote("n", 100L)
        assertTrue(NotesLogic.isEmpty(blank))
        assertFalse(NotesLogic.isEmpty(note()))
        assertEquals("Trip", NotesLogic.displayTitle(note()))
        assertEquals(
            "Pack bags",
            NotesLogic.displayTitle(note(title = "")))
        assertEquals(
            "Untitled",
            NotesLogic.displayTitle(blank))
    }

    @Test
    fun checklistProgressAndPlainText() {
        val n = note(
            blocks = listOf(
                NotesLogic.NoteBlock(
                    "b0", "One",
                    kind = NotesLogic.BlockKind.CHECK,
                    checked = true),
                NotesLogic.NoteBlock(
                    "b1", "Two",
                    kind = NotesLogic.BlockKind.CHECK),
                NotesLogic.NoteBlock(
                    "b2", "Three",
                    kind = NotesLogic.BlockKind.NUMBER),
                NotesLogic.NoteBlock(
                    "b3", "Four",
                    kind = NotesLogic.BlockKind.NUMBER)))
        assertEquals(1 to 2, NotesLogic.checkProgress(n))
        val text = NotesLogic.plainText(n)
        assertTrue(text.contains("☑ One"))
        assertTrue(text.contains("☐ Two"))
        assertTrue(text.contains("1. Three"))
        assertTrue(text.contains("2. Four"))
    }

    @Test
    fun visibleSearchSortPinnedFolder() {
        val a = note().copy(
            id = "a", title = "Alpha", modifiedMs = 10L)
        val b = note().copy(
            id = "b", title = "Beta", modifiedMs = 20L,
            pinned = true, folder = "Work")
        val c = note().copy(
            id = "c", title = "Gamma", modifiedMs = 30L)
        val all = listOf(a, b, c)
        // Pinned first, then recent.
        assertEquals(
            listOf("b", "c", "a"),
            NotesLogic.visible(
                all, "", "", NotesLogic.SortOrder.RECENT)
                .map { it.id })
        assertEquals(
            listOf("b", "a", "c"),
            NotesLogic.visible(
                all, "", "", NotesLogic.SortOrder.AZ)
                .map { it.id })
        assertEquals(
            listOf("b"),
            NotesLogic.visible(
                all, "beta", "",
                NotesLogic.SortOrder.RECENT).map { it.id })
        assertEquals(
            listOf("b"),
            NotesLogic.visible(
                all, "", "Work",
                NotesLogic.SortOrder.RECENT).map { it.id })
        // Body search.
        assertEquals(
            3,
            NotesLogic.visible(
                all, "pack", "",
                NotesLogic.SortOrder.RECENT).size)
    }

    @Test
    fun toggleMarkOnAndOff() {
        var spans = NotesLogic.toggleMark(
            emptyList(), 0, 5, "bold", 11)
        assertEquals(1, spans.size)
        assertTrue(spans[0].bold)
        // Partial overlap extends to whole range.
        spans = NotesLogic.toggleMark(
            spans, 3, 8, "bold", 11)
        assertEquals(1, spans.size)
        assertEquals(0, spans[0].start)
        assertEquals(8, spans[0].end)
        // Fully covered -> off.
        spans = NotesLogic.toggleMark(
            spans, 0, 8, "bold", 11)
        assertTrue(spans.isEmpty())
        // Highlight + italic coexist.
        spans = NotesLogic.toggleMark(
            spans, 0, 4, "highlight", 11)
        spans = NotesLogic.toggleMark(
            spans, 2, 6, "italic", 11)
        assertTrue(spans.any { it.highlight != 0L })
        assertTrue(spans.any { it.italic })
    }

    @Test
    fun adjustSpansOnEdit() {
        val spans = listOf(
            NotesLogic.SpanMark(6, 11, bold = true))
        // Insert before: shifts.
        val shifted = NotesLogic.adjustSpans(
            spans, "hello world", "say hello world")
        assertEquals(10, shifted[0].start)
        assertEquals(15, shifted[0].end)
        // Delete the marked word: drops.
        val dropped = NotesLogic.adjustSpans(
            spans, "hello world", "hello ")
        assertTrue(dropped.isEmpty())
        // Append after: unchanged.
        val same = NotesLogic.adjustSpans(
            spans, "hello world", "hello world!")
        assertEquals(6, same[0].start)
    }

    @Test
    fun splitAndMergeBlocks() {
        val blocks = listOf(
            NotesLogic.NoteBlock("b0", "hello world"))
        val (split, focus, _) = NotesLogic.splitBlock(
            blocks, 0, 5, "b1")
        assertEquals(2, split.size)
        assertEquals("hello", split[0].text)
        assertEquals(" world", split[1].text)
        assertEquals(1, focus)
        val merged = NotesLogic.mergeWithPrevious(split, 1)
        assertNotNull(merged)
        assertEquals("hello world", merged!!.first[0].text)
        assertEquals(5, merged.second)
        // Empty checklist item Enter exits the list.
        val check = listOf(
            NotesLogic.NoteBlock(
                "b0", "",
                kind = NotesLogic.BlockKind.CHECK))
        val (exited, _, _) = NotesLogic.splitBlock(
            check, 0, 0, "b1")
        assertEquals(
            NotesLogic.BlockKind.TEXT, exited[0].kind)
        assertEquals(1, exited.size)
        // Heading Enter drops to Body.
        val heading = listOf(
            NotesLogic.NoteBlock(
                "b0", "Head",
                style = NotesLogic.ParaStyle.HEADING))
        val (dropped, _, _) = NotesLogic.splitBlock(
            heading, 0, 4, "b1")
        assertEquals(
            NotesLogic.ParaStyle.BODY, dropped[1].style)
    }

    @Test
    fun numberingRuns() {
        val blocks = listOf(
            NotesLogic.NoteBlock(
                "b0", "a",
                kind = NotesLogic.BlockKind.NUMBER),
            NotesLogic.NoteBlock(
                "b1", "b",
                kind = NotesLogic.BlockKind.NUMBER),
            NotesLogic.NoteBlock("b2", "text"),
            NotesLogic.NoteBlock(
                "b3", "c",
                kind = NotesLogic.BlockKind.NUMBER))
        assertEquals(1, NotesLogic.numberAt(blocks, 0))
        assertEquals(2, NotesLogic.numberAt(blocks, 1))
        assertEquals(1, NotesLogic.numberAt(blocks, 3))
    }

    @Test
    fun findHits() {
        val n = note(
            blocks = listOf(
                NotesLogic.NoteBlock(
                    "b0", "Milk and milk"),
                NotesLogic.NoteBlock("b1", "Eggs")))
        val hits = NotesLogic.findHits(n, "milk")
        assertEquals(2, hits.size)
        assertEquals(0, hits[0].start)
        assertEquals(9, hits[1].start)
        assertTrue(NotesLogic.findHits(n, "").isEmpty())
        assertTrue(NotesLogic.findHits(n, "zzz").isEmpty())
    }

    @Test
    fun undoRedoStack() {
        val stack = NotesLogic.UndoStack<String>(cap = 3)
        assertFalse(stack.canUndo)
        stack.push("a"); stack.push("b"); stack.push("c")
        stack.push("d")
        assertEquals("d", stack.undo("e"))
        assertEquals("c", stack.undo("d"))
        assertTrue(stack.canRedo)
        assertEquals("d", stack.redo("c"))
        // New push clears redo.
        stack.push("x")
        assertFalse(stack.canRedo)
    }

    @Test
    fun smartPen() {
        val n = note(
            title = "",
            blocks = listOf(
                NotesLogic.NoteBlock(
                    "b0",
                    "Buy train tickets tomorrow. " +
                        "The train leaves early morning. " +
                        "Pack warm clothes for the train. " +
                        "Call mom after reaching.")))
        assertEquals(
            "Buy train tickets tomorrow",
            NotesLogic.suggestTitle(n))
        val summary = NotesLogic.summarize(
            NotesLogic.plainText(n), maxSentences = 2)
        assertTrue(summary.isNotBlank())
        assertTrue(
            summary.split(".").count {
                it.isNotBlank()
            } <= 2)
        assertEquals(
            "Hello world. Next one.",
            NotesLogic.cleanUp(
                "hello  world .next one."))
        val extracted = NotesLogic.extract(
            "See https://example.com/x, call " +
                "+91 98765 43210 tomorrow")
        assertEquals(
            listOf("https://example.com/x"),
            extracted.links)
        assertEquals(1, extracted.phones.size)
        assertTrue(extracted.dates.isNotEmpty())
        val checklist = NotesLogic.toChecklist(
            listOf(
                NotesLogic.NoteBlock(
                    "b0", "- Milk\n• Eggs\nBread"))
        ) { i -> "c$i" }
        assertEquals(3, checklist.size)
        assertTrue(
            checklist.all {
                it.kind == NotesLogic.BlockKind.CHECK
            })
        assertEquals("Milk", checklist[0].text)
    }

    @Test
    fun voiceMetaAndDuration() {
        val meta = NotesLogic.voiceMeta(
            65_000L, listOf(10, 50, 100, 30))
        assertEquals(65_000L, NotesLogic.voiceDurationMs(meta))
        assertEquals(48, NotesLogic.voiceAmps(meta).size)
        assertEquals("1:05", NotesLogic.formatDuration(65_000L))
        assertEquals("5:00", NotesLogic.formatDuration(
            NotesLogic.MAX_VOICE_MS))
        val down = NotesLogic.downsampleAmps(
            (1..200).toList(), 40)
        assertEquals(40, down.size)
        assertTrue(down.all { it in 2..100 })
    }

    @Test
    fun tableResizeKeepsCells() {
        val table = listOf(
            listOf("A", "B"), listOf("1", "2"))
        val bigger = NotesLogic.tableResized(table, 3, 3)
        assertEquals(3, bigger.size)
        assertEquals(3, bigger[0].size)
        assertEquals("B", bigger[0][1])
        assertEquals("", bigger[2][2])
        val smaller = NotesLogic.tableResized(table, 1, 1)
        assertEquals(listOf(listOf("A")), smaller)
        // Caps.
        val capped = NotesLogic.tableResized(
            table, 99, 99)
        assertEquals(NotesLogic.MAX_TABLE_ROWS, capped.size)
        assertEquals(
            NotesLogic.MAX_TABLE_COLS, capped[0].size)
    }

    @Test
    fun seedFromPinsStripsSkinEmoji() {
        val seeded = NotesLogic.seedFromPins(
            listOf("🟢 Buy milk", "Plain pin"), 10_000L)
        assertEquals(2, seeded.size)
        assertEquals("Buy milk", seeded[0].blocks[0].text)
        assertEquals(2, seeded[0].skin)
        assertEquals("Plain pin", seeded[1].blocks[0].text)
    }

    @Test
    fun lockEncryptsAndUnlocks() {
        val original = note().copy(
            folder = "Work", pinned = true)
        val lockedNote = NotesLogic.locked(original, "1234")
        assertTrue(lockedNote.locked)
        assertEquals("", lockedNote.title)
        assertTrue(
            lockedNote.blocks.all { it.text.isEmpty() })
        assertEquals("Locked note",
            NotesLogic.displayTitle(lockedNote))
        // Cipher must not leak plaintext.
        assertFalse(
            lockedNote.lockedCipher.contains("Trip"))
        assertFalse(
            lockedNote.lockedCipher.contains("Pack"))
        // Wrong PIN fails, right PIN restores.
        assertNull(NotesLogic.unlocked(lockedNote, "9999"))
        val opened = NotesLogic.unlocked(lockedNote, "1234")
        assertNotNull(opened)
        assertEquals("Trip", opened!!.title)
        assertEquals("Pack bags", opened.blocks[0].text)
        assertEquals("Work", opened.folder)
        assertTrue(opened.pinned)
        assertFalse(opened.locked)
        // Locked note survives encode/decode locked.
        val roundTrip = NotesLogic.decode(
            NotesLogic.encode(listOf(lockedNote)))[0]
        assertTrue(roundTrip.locked)
        assertNotNull(
            NotesLogic.unlocked(roundTrip, "1234"))
        // Locked notes are not searchable.
        assertTrue(
            NotesLogic.visible(
                listOf(lockedNote), "Trip", "",
                NotesLogic.SortOrder.RECENT).isEmpty())
        assertEquals(
            1,
            NotesLogic.visible(
                listOf(lockedNote), "", "",
                NotesLogic.SortOrder.RECENT).size)
    }

    @Test
    fun pinVerifier() {
        val verifier = NotesLogic.pinVerifier("4321")
        assertTrue(NotesLogic.pinMatches("4321", verifier))
        assertFalse(NotesLogic.pinMatches("1234", verifier))
        assertFalse(NotesLogic.pinMatches("4321", "junk"))
        assertFalse(verifier.contains("4321"))
    }

    @Test
    fun upsertCapsAndReplaces() {
        var notes = listOf(note())
        notes = NotesLogic.upsert(
            notes, note(title = "Updated"))
        assertEquals(1, notes.size)
        assertEquals("Updated", notes[0].title)
        val many = (1..250).map {
            note().copy(id = "n$it")
        }
        assertEquals(
            NotesLogic.MAX_NOTES,
            NotesLogic.upsert(many, note()).size)
    }
}

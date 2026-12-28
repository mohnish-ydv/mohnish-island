package com.mohnish.island

import androidx.compose.ui.geometry.Offset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ScannerLogicTest {

    @Test fun classifyPayloads() {
        assertEquals(ScannerLogic.PayloadKind.LINK,
            ScannerLogic.classify("https://example.com/x"))
        assertEquals(ScannerLogic.PayloadKind.LINK,
            ScannerLogic.classify("www.example.com"))
        assertEquals(ScannerLogic.PayloadKind.UPI,
            ScannerLogic.classify("upi://pay?pa=a@okbank&am=10"))
        assertEquals(ScannerLogic.PayloadKind.WIFI,
            ScannerLogic.classify("WIFI:S:Home;P:secret;T:WPA;;"))
        assertEquals(ScannerLogic.PayloadKind.PHONE,
            ScannerLogic.classify("tel:+919999999999"))
        assertEquals(ScannerLogic.PayloadKind.TEXT,
            ScannerLogic.classify("Hello World"))
    }

    @Test fun openUriAndLabels() {
        assertEquals("https://www.example.com",
            ScannerLogic.openUri("www.example.com"))
        assertEquals("Pay",
            ScannerLogic.openLabel("upi://pay?pa=a@okbank"))
        assertNull(ScannerLogic.openUri("Hello World"))
        assertNull(ScannerLogic.openUri("WIFI:S:Home;P:x;;"))
        assertEquals("Wi-Fi · Home",
            ScannerLogic.displayValue("WIFI:S:Home;P:secret;T:WPA;;"))
    }

    @Test fun phaseHeightsMorph() {
        assertEquals(460,
            ScannerLogic.heightForPhase(ScannerPhase.SCANNING.name))
        assertEquals(178,
            ScannerLogic.heightForPhase(ScannerPhase.RESULT.name))
        assertEquals(512,
            ScannerLogic.heightForPhase(ScannerPhase.DOC_REVIEW.name))
        assertEquals(460, ScannerLogic.heightForPhase(null))
    }

    @Test fun orderCorners() {
        val ordered = ScannerLogic.orderCorners(listOf(
            Offset(0.9f, 0.9f), Offset(0.1f, 0.9f),
            Offset(0.9f, 0.1f), Offset(0.1f, 0.1f)))
        assertEquals(Offset(0.1f, 0.1f), ordered[0])
        assertEquals(Offset(0.9f, 0.1f), ordered[1])
        assertEquals(Offset(0.9f, 0.9f), ordered[2])
        assertEquals(Offset(0.1f, 0.9f), ordered[3])
    }

    @Test fun detectCornersFindsBrightPage() {
        val w = 100; val h = 100
        val gray = IntArray(w * h) { 30 }
        for (y in 20..80) for (x in 15..85) gray[y * w + x] = 230
        val c = ScannerLogic.detectCorners(gray, w, h)
        assertTrue(c[0].x in 0.10f..0.20f && c[0].y in 0.15f..0.25f)
        assertTrue(c[2].x in 0.80f..0.90f && c[2].y in 0.75f..0.85f)
    }

    @Test fun detectCornersFallsBackOnBlank() {
        val gray = IntArray(100 * 100) { 200 }
        assertEquals(ScannerLogic.defaultCorners(),
            ScannerLogic.detectCorners(gray, 100, 100))
    }

    @Test fun homographyMapsQuad() {
        val src = listOf(
            Offset(0f, 0f), Offset(100f, 0f),
            Offset(100f, 100f), Offset(0f, 100f))
        val dst = listOf(
            Offset(10f, 20f), Offset(210f, 20f),
            Offset(210f, 220f), Offset(10f, 220f))
        val h = ScannerLogic.homography(src, dst)
        assertNotNull(h)
        val p = ScannerLogic.mapPoint(h!!, Offset(50f, 50f))
        assertEquals(110f, p.x, 0.5f)
        assertEquals(120f, p.y, 0.5f)
        val corner = ScannerLogic.mapPoint(h, Offset(100f, 100f))
        assertEquals(210f, corner.x, 0.5f)
        assertEquals(220f, corner.y, 0.5f)
    }

    @Test fun directSaveNoteText() {
        assertEquals("https://example.com/a?b=1",
            ScannerLogic.savedNoteText(
                "  https://example.com/a?b=1  "))
        assertNull(ScannerLogic.savedNoteText("   "))
        assertEquals(ScannerLogic.MAX_SAVED_CHARS,
            ScannerLogic.savedNoteText("x".repeat(900))!!.length)
        // Long links survive whole (pin card limit is separate).
        val link = "https://example.com/" + "a".repeat(200)
        assertEquals(link, ScannerLogic.savedNoteText(link))
    }

    @Test fun directSaveHistoryNewestFirstDedupedCapped() {
        val existing = listOf("old", "https://a.example")
        assertEquals(
            listOf("https://a.example", "old"),
            ScannerLogic.historyWithSaved(
                existing, "https://a.example"))
        assertEquals(existing,
            ScannerLogic.historyWithSaved(existing, "  "))
        val full = (1..PinHistoryLogic.MAX).map { "pin$it" }
        val capped = ScannerLogic.historyWithSaved(full, "new")
        assertEquals(PinHistoryLogic.MAX, capped.size)
        assertEquals("new", capped.first())
    }

    @Test fun docReferenceAndSaveLabel() {
        assertEquals("Scan · content://media/1",
            ScannerLogic.docReferenceText("content://media/1", 1))
        assertEquals("Scan (3 pages) · content://media/2",
            ScannerLogic.docReferenceText("content://media/2", 3))
        assertNull(ScannerLogic.docReferenceText(null, 1))
        assertNull(ScannerLogic.docReferenceText(" ", 1))
        assertEquals("Save", ScannerLogic.saveLabel(false))
        assertEquals("Saved ✓", ScannerLogic.saveLabel(true))
    }

    @Test fun disposeActionCleanExitMatrix() {
        // X already closed: ghost dispose is a no-op.
        assertEquals(ScannerLogic.DisposeAction.NONE,
            ScannerLogic.disposeAction(
                true, ScannerPhase.CLOSED))
        assertEquals(ScannerLogic.DisposeAction.NONE,
            ScannerLogic.disposeAction(
                false, ScannerPhase.CLOSED))
        // Collapse/minimise with card still present: full exit,
        // never a stuck compact pill.
        assertEquals(ScannerLogic.DisposeAction.CLEAN_EXIT,
            ScannerLogic.disposeAction(
                true, ScannerPhase.SCANNING))
        assertEquals(ScannerLogic.DisposeAction.CLEAN_EXIT,
            ScannerLogic.disposeAction(
                true, ScannerPhase.RESULT))
        // Swipe-dismiss already removed it: cleanup only.
        assertEquals(ScannerLogic.DisposeAction.CLEANUP_ONLY,
            ScannerLogic.disposeAction(
                false, ScannerPhase.SCANNING))
        assertEquals(ScannerLogic.DisposeAction.CLEANUP_ONLY,
            ScannerLogic.disposeAction(
                false, ScannerPhase.DOC_CAPTURE))
    }

    @Test fun cameraPhaseAndClosedHeight() {
        assertTrue(ScannerLogic.isCameraPhase(
            ScannerPhase.SCANNING))
        assertTrue(ScannerLogic.isCameraPhase(
            ScannerPhase.DOC_CAPTURE))
        assertTrue(!ScannerLogic.isCameraPhase(
            ScannerPhase.RESULT))
        assertTrue(!ScannerLogic.isCameraPhase(
            ScannerPhase.CLOSED))
        assertEquals(164, ScannerLogic.heightForPhase(
            ScannerPhase.CLOSED.name))
    }

    @Test fun warpSizeCaps() {
        val (w, h) = ScannerLogic.warpSize(listOf(
            Offset(0f, 0f), Offset(4000f, 0f),
            Offset(4000f, 3000f), Offset(0f, 3000f)))
        assertEquals(2000, w)
        assertEquals(1500, h)
    }
}

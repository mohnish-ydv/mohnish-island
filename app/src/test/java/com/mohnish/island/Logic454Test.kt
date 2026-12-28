package com.mohnish.island

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class Logic454Test {
    @Test fun pureBlackRemovesNeutralOutlineAndTint() {
        assertEquals(0, PureBlackLogic.neutralOutlineArgb(true))
        assertTrue(PureBlackLogic.neutralOutlineArgb(false) != 0)
        assertEquals(
            listOf(PureBlackLogic.BLACK, PureBlackLogic.BLACK),
            PureBlackLogic.gradientArgb(listOf(0xFF112233.toInt(), 0xFF445566.toInt()), true))
        assertEquals(0f, PureBlackLogic.shellTintAlpha(0.8f, true), 0.001f)
        assertEquals(0.8f, PureBlackLogic.shellTintAlpha(0.8f, false), 0.001f)
    }

    @Test fun artMatchesOnlySameTrack() {
        assertTrue(MediaArtMatchLogic.matches("Mann Mera", "Mann Mera"))
        assertTrue(MediaArtMatchLogic.matches("Mann Mera - Gajendra Verma", "Mann Mera"))
        assertFalse(MediaArtMatchLogic.matches("Jo Tum Mere Ho", "Mann Mera"))
        assertFalse(MediaArtMatchLogic.matches("", "Mann Mera"))
        assertFalse(MediaArtMatchLogic.matches("Mann Mera", ""))
    }

    @Test fun seekRouteLearning() {
        assertEquals(SeekRouteLogic.SESSION_OK,
            SeekRouteLogic.afterVerify(near900 = true, near1800 = false))
        assertEquals(SeekRouteLogic.SESSION_DEAD,
            SeekRouteLogic.afterVerify(near900 = false, near1800 = false))
        assertTrue(SeekRouteLogic.useSteppingFirst(
            SeekRouteLogic.SESSION_DEAD, seekSupported = true))
        assertFalse(SeekRouteLogic.useSteppingFirst(
            SeekRouteLogic.SESSION_OK, seekSupported = true))
        assertTrue(SeekRouteLogic.useSteppingFirst(null, seekSupported = false))
        assertTrue(SeekRouteLogic.shouldStop(4000L, 10000L))
        assertFalse(SeekRouteLogic.shouldStop(8000L, 10000L))
        assertTrue(SeekRouteLogic.shouldStop(-2000L, 10000L))
    }

    @Test fun sheetDoesNotFreezeStack() {
        assertTrue(SheetStackLogic.stackScrollEnabled(
            expanded = true, morphDone = true,
            replying = false, dragging = false))
        // Arriving notification dismissible while sheet open.
        assertTrue(SheetStackLogic.cardDragEnabled(
            expanded = true, morphDone = true, sheetOpen = true,
            isSheetCard = false, exiting = false,
            replyingThisCard = false))
        // Toolbox card itself keeps pager/tool gestures.
        assertFalse(SheetStackLogic.cardDragEnabled(
            expanded = true, morphDone = true, sheetOpen = true,
            isSheetCard = true, exiting = false,
            replyingThisCard = false))
    }

    @Test fun closeDirectUnlessUnsaved() {
        assertEquals(ToolboxCloseLogic.Kind.CLOSE_DIRECT,
            ToolboxCloseLogic.decide(false, unsaved = false))
        assertEquals(ToolboxCloseLogic.Kind.SAVE_DISCARD,
            ToolboxCloseLogic.decide(false, unsaved = true))
    }

    @Test fun fourFingerHoldFiresOnce() {
        var st = FourFingerLogic.State()
        var fire = false
        // 3 fingers never fires.
        val r1 = FourFingerLogic.onCount(st, 3, 0L)
        st = r1.first; assertFalse(r1.second)
        // 4 down: not yet.
        val r2 = FourFingerLogic.onCount(st, 4, 100L)
        st = r2.first; assertFalse(r2.second)
        // Held past HOLD_MS: fires.
        val r3 = FourFingerLogic.onCount(
            st, 4, 100L + FourFingerLogic.HOLD_MS)
        st = r3.first; assertTrue(r3.second)
        // Lingering hand: no re-fire.
        val r4 = FourFingerLogic.onCount(st, 5, 5000L)
        st = r4.first; assertFalse(r4.second)
        // Lift to 1: re-arms.
        val r5 = FourFingerLogic.onCount(st, 1, 5100L)
        st = r5.first
        val r6 = FourFingerLogic.onCount(st, 4, 5200L)
        st = r6.first; assertFalse(r6.second)
        val r7 = FourFingerLogic.onCount(
            st, 4, 5200L + FourFingerLogic.HOLD_MS)
        assertTrue(r7.second)
        // Brief 4-touch under hold: no fire.
        var st2 = FourFingerLogic.State()
        st2 = FourFingerLogic.onCount(st2, 4, 0L).first
        val rb = FourFingerLogic.onCount(st2, 0, 100L)
        assertFalse(rb.second)
    }

    @Test fun glowEnvelope() {
        assertEquals(0f, FourFingerLogic.glowAlpha(0L), 0.01f)
        assertEquals(1f, FourFingerLogic.glowAlpha(550L), 0.01f)
        assertEquals(
            0f,
            FourFingerLogic.glowAlpha(
                FourFingerLogic.GLOW_TOTAL_MS), 0.01f)
        assertTrue(
            FourFingerLogic.TOOLBOX_AT_MS <
                FourFingerLogic.GLOW_TOTAL_MS)
    }

    @Test fun compactPillNoColouredOutline() {
        for (type in listOf(
            "media", "gravl", "progress", "screen_recording",
            "voice", "navigation", "clock", "otp", "payment",
            "live_update", "toolbox", "countdown"
        )) {
            assertEquals(
                type, 0f,
                PillOutlineLogic.forType(type, 50).arcFraction,
                0.01f)
        }
        assertEquals(
            0f, PillOutlineLogic.forCapsule("WIFI_ON")
                .arcFraction, 0.01f)
        // Charging arc stays: it encodes percent (locked).
        assertEquals(
            0.5f,
            PillOutlineLogic.forType("charging", 50)
                .arcFraction, 0.01f)
    }

    @Test fun downloadEtaAndDetail() {
        val s1 = DownloadEtaLogic.Sample(10, 0L)
        val s2 = DownloadEtaLogic.Sample(20, 10_000L)
        val v = DownloadEtaLogic.velocity(s1, null, s2)
        assertEquals(1.0, v!!, 0.01)
        assertEquals(80L, DownloadEtaLogic.etaSeconds(20, v))
        assertEquals("1m 20s left", DownloadEtaLogic.formatEta(80))
        assertEquals("35s left", DownloadEtaLogic.formatEta(35))
        // Percent drop resets velocity.
        assertEquals(null, DownloadEtaLogic.velocity(
            s2, v, DownloadEtaLogic.Sample(5, 20_000L)))
        // MB only byte-like.
        assertEquals(
            "42% · 35s left",
            DownloadEtaLogic.detailText(42, 42, 100, 35))
        assertEquals(
            "42% · 18.1 MB of 43.0 MB · 35s left",
            DownloadEtaLogic.detailText(
                42, 18_060_000, 43_000_000, 35))
        assertEquals(
            "100%",
            DownloadEtaLogic.detailText(100, 100, 100, 0))
    }

    @Test fun shareShelfClassify() {
        assertTrue(ShareShelfLogic.isUrl(
            "https://example.com/a"))
        assertFalse(ShareShelfLogic.isUrl("hello world"))
        assertEquals("photo",
            ShareShelfLogic.kindFor("image/png", null))
        assertEquals("document",
            ShareShelfLogic.kindFor("application/pdf", null))
        assertEquals("link", ShareShelfLogic.kindFor(
            "text/plain", "https://example.com/a"))
        assertTrue(ShareShelfLogic.shouldPin("link"))
        assertFalse(ShareShelfLogic.shouldPin("photo"))
        assertEquals("file.pdf", ShareShelfLogic.titleFor(
            null, null, "file.pdf"))
    }

    @Test fun liveMirrorSelection() {
        assertTrue(LiveMirrorLogic.mirrorable(
            "progress_indication", 42))
        assertFalse(LiveMirrorLogic.mirrorable(
            "progress_indication", 100))
        assertTrue(LiveMirrorLogic.mirrorable("clock", -1))
        assertFalse(LiveMirrorLogic.mirrorable(
            "live_update", 42))
        assertFalse(LiveMirrorLogic.mirrorable("media", -1))
        assertEquals("42%", LiveMirrorLogic.shortText(
            "progress_indication", 42, ""))
        assertTrue(LiveMirrorLogic.shouldPost(
            0L, "a", 1000L, "b"))
        assertFalse(LiveMirrorLogic.shouldPost(
            0L, "a", 100L, "b"))
        assertFalse(LiveMirrorLogic.shouldPost(
            0L, "a", 5000L, "a"))
    }
}

package com.mohnish.island

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Media redesign pure logic: tint extraction, last-8 history,
 * vinyl/source/seek gates, and the measured height budgets
 * against the existing 196/140dp MEDIA shell.
 */
class MediaRedesignTest {

    private fun solid(argb: Int, w: Int = 24, h: Int = 24) =
        IntArray(w * h) { argb }

    private fun chroma(argb: Int): Int {
        val r = (argb shr 16) and 0xFF
        val g = (argb shr 8) and 0xFF
        val b = argb and 0xFF
        return maxOf(r, g, b) - minOf(r, g, b)
    }

    // ---- Tint extraction ----

    @Test fun solidRedDominantAndAccentAreRed() {
        val tint = MediaTintLogic.extract(
            solid(0xFFD81F26.toInt()), 24, 24, playing = true
        )
        assertFalse(tint.isFallback)
        val r = (tint.accentArgb shr 16) and 0xFF
        val g = (tint.accentArgb shr 8) and 0xFF
        val b = tint.accentArgb and 0xFF
        assertTrue("accent red-dominant: $r,$g,$b", r > g + 60)
        assertTrue(r > b + 60)
    }

    @Test fun gradientBandsStayDarkForWhiteText() {
        // Even a bright cover must yield a dark surface.
        val tint = MediaTintLogic.extract(
            solid(0xFFFFE14D.toInt()), 24, 24, playing = true
        )
        assertEquals(3, tint.gradientArgb.size)
        tint.gradientArgb.forEach { band ->
            assertTrue(
                "band luminance ${AlertColours.luminance(band)}",
                AlertColours.luminance(band) <= 0.085
            )
        }
    }

    @Test fun transparentArtFallsBackToSlate() {
        val tint = MediaTintLogic.extract(
            solid(0x00000000), 24, 24, playing = true
        )
        assertTrue(tint.isFallback)
        assertEquals(
            MediaArtLogic.slateGradient, tint.gradientArgb
        )
    }

    @Test fun monochromeArtFallsBack() {
        val tint = MediaTintLogic.extract(
            solid(0xFF808080.toInt()), 24, 24, playing = true
        )
        assertTrue(tint.isFallback)
    }

    @Test fun emptyAndMismatchedPixelsFallBack() {
        assertTrue(
            MediaTintLogic.extract(
                IntArray(0), 0, 0, playing = true
            ).isFallback
        )
        assertTrue(
            MediaTintLogic.extract(
                IntArray(10), 24, 24, playing = true
            ).isFallback
        )
    }

    @Test fun pausedTintIsLessSaturatedThanPlaying() {
        val pixels = solid(0xFF1DB954.toInt())
        val playing = MediaTintLogic.extract(
            pixels, 24, 24, playing = true
        )
        val paused = MediaTintLogic.extract(
            pixels, 24, 24, playing = false
        )
        assertTrue(
            chroma(paused.dominantArgb) <
                chroma(playing.dominantArgb)
        )
    }

    @Test fun accentLuminanceIsBounded() {
        // Near-black saturated art: accent must still read
        // on a black surface, without glaring.
        val tint = MediaTintLogic.extract(
            solid(0xFF0A1E5A.toInt()), 24, 24, playing = true
        )
        val lum = AlertColours.luminance(tint.accentArgb)
        assertTrue("accent luminance $lum", lum in 0.09..0.66)
    }

    @Test fun colourfulRegionBeatsWhiteBackground() {
        // Half white cover background, half blue art: the
        // downweighted white must not become the accent.
        val pixels = IntArray(24 * 24) { i ->
            if (i % 24 < 12) 0xFFFFFFFF.toInt()
            else 0xFF1450C8.toInt()
        }
        val tint = MediaTintLogic.extract(
            pixels, 24, 24, playing = true
        )
        val b = tint.accentArgb and 0xFF
        val r = (tint.accentArgb shr 16) and 0xFF
        assertTrue("accent blue-dominant r=$r b=$b", b > r + 40)
    }

    // ---- Last-8 history ----

    private fun track(
        title: String,
        artist: String = "Artist",
        pkg: String = "com.spotify.music",
        at: Long = 0L
    ) = MediaTrackRef(
        key = MediaHistoryLogic.keyOf(title, artist, pkg),
        title = title, artist = artist, packageName = pkg,
        lastPlayedAtMs = at
    )

    @Test fun historyCapsAtEightMostRecentFirst() {
        var history = emptyList<MediaTrackRef>()
        for (i in 1..12) {
            history = MediaHistoryLogic.push(
                history, track("Song $i", at = i.toLong())
            )
        }
        assertEquals(8, history.size)
        assertEquals("Song 12", history.first().title)
        assertEquals("Song 5", history.last().title)
    }

    @Test fun replayMovesToFrontWithoutDuplicating() {
        var history = emptyList<MediaTrackRef>()
        history = MediaHistoryLogic.push(history, track("A"))
        history = MediaHistoryLogic.push(history, track("B"))
        history = MediaHistoryLogic.push(
            history, track("A", at = 99L)
        )
        assertEquals(2, history.size)
        assertEquals("A", history.first().title)
        assertEquals(99L, history.first().lastPlayedAtMs)
    }

    @Test fun sameSongInTwoAppsIsTwoEntries() {
        var history = emptyList<MediaTrackRef>()
        history = MediaHistoryLogic.push(
            history, track("A", pkg = "com.spotify.music")
        )
        history = MediaHistoryLogic.push(
            history,
            track("A", pkg = "com.google.android.apps.youtube.music")
        )
        assertEquals(2, history.size)
    }

    @Test fun blankTitleNeverEntersHistory() {
        val history = MediaHistoryLogic.push(
            listOf(track("A")), track("  ")
        )
        assertEquals(1, history.size)
        assertEquals("A", history.first().title)
        assertNull(
            MediaHistoryLogic.fromCard(
                CardData(type = CardType.MEDIA, title = "")
            )
        )
    }

    @Test fun keyNormalisesCaseAndWhitespace() {
        assertEquals(
            MediaHistoryLogic.keyOf(" Song ", "ARTIST", "Pkg"),
            MediaHistoryLogic.keyOf("song", "artist", "pkg")
        )
    }

    // ---- Gates ----

    @Test fun vinylOnlyForSquareMusicArt() {
        assertTrue(
            MediaRedesignLogic.vinylFor(
                "com.spotify.music", spoken = false, 512, 512
            )
        )
        assertFalse(
            MediaRedesignLogic.vinylFor(
                "com.google.android.youtube", false, 512, 512
            )
        )
        assertFalse(
            MediaRedesignLogic.vinylFor(
                "com.spotify.music", spoken = true, 512, 512
            )
        )
        assertFalse(
            MediaRedesignLogic.vinylFor(
                "com.spotify.music", false, 1280, 720
            )
        )
        // Unknown art size: vinyl with fallback disc.
        assertTrue(
            MediaRedesignLogic.vinylFor(
                "com.spotify.music", false, 0, 0
            )
        )
    }

    @Test fun sourceLabelKnownPackagesOnly() {
        assertEquals(
            "Spotify",
            MediaRedesignLogic.sourceLabel("com.spotify.music")
        )
        assertEquals(
            "YT Music",
            MediaRedesignLogic.sourceLabel(
                "com.google.android.apps.youtube.music"
            )
        )
        assertNull(
            MediaRedesignLogic.sourceLabel("com.example.player")
        )
        assertNull(MediaRedesignLogic.sourceLabel(""))
    }

    @Test fun seekGateMatchesExistingRules() {
        val base = CardData(
            type = CardType.MEDIA, title = "Song",
            durationMs = 200_000L
        )
        assertTrue(MediaRedesignLogic.seekEnabled(base))
        assertFalse(
            MediaRedesignLogic.seekEnabled(
                base.copy(durationMs = 0L)
            )
        )
        assertFalse(
            MediaRedesignLogic.seekEnabled(
                base.copy(isPreview = true)
            )
        )
        assertFalse(
            MediaRedesignLogic.seekEnabled(
                base.copy(extra = mapOf("seekDead" to "true"))
            )
        )
    }

    @Test fun customActionDescriptions() {
        assertEquals(
            "Save",
            MediaCustomAction(
                MediaCustomActionKind.SAVE, active = false
            ).contentDescription
        )
        assertEquals(
            "Saved",
            MediaCustomAction(
                MediaCustomActionKind.SAVE, active = true
            ).contentDescription
        )
        assertEquals(
            "Like",
            MediaCustomAction(
                MediaCustomActionKind.LIKE, active = false
            ).contentDescription
        )
        assertEquals(
            "Liked",
            MediaCustomAction(
                MediaCustomActionKind.LIKE, active = true
            ).contentDescription
        )
    }

    // ---- Measured budgets vs existing shell heights ----

    @Test fun expandedBudgetFits196Shell() {
        assertEquals(196, CardType.MEDIA.heightDp)
        assertTrue(
            MediaRedesignTokens.EXPANDED_FIXED_DP <=
                CardType.MEDIA.heightDp
        )
        // Slack is the weighted spacer, kept >= 8dp so the
        // transport row never crowds the seek labels.
        assertTrue(
            CardType.MEDIA.heightDp -
                MediaRedesignTokens.EXPANDED_FIXED_DP >= 8
        )
    }

    @Test fun condensedBudgetFits140Shell() {
        assertEquals(140, CardType.MEDIA.condensedDp)
        assertTrue(
            MediaRedesignTokens.CONDENSED_FIXED_DP <=
                CardType.MEDIA.condensedDp
        )
    }

    @Test fun touchTargetsMeetMinimums() {
        // Play largest; skip/custom at the 44dp floor;
        // condensed custom is the one documented exception
        // at 40dp inside a 140dp shell.
        assertTrue(MediaRedesignTokens.PLAY_DP >= 48)
        assertTrue(MediaRedesignTokens.SKIP_DP >= 44)
        assertTrue(MediaRedesignTokens.CUSTOM_DP >= 44)
        assertTrue(MediaRedesignTokens.SKIP_GAP_DP >= 8)
        assertEquals(40, MediaRedesignTokens.CUSTOM_CONDENSED_DP)
    }
}

package com.mohnish.island

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v4.2.45 media audit: expanded-card tap-open fallbacks and
 * Poweramp/YT Music progress consistency (extrapolation,
 * buffering, seek-pending display).
 */
class Media445Test {

    // ---- Extrapolation (sparse-updating players) ----

    @Test fun extrapolationSparseSampleNoFreezeJump() {
        // YT Music sample published 8s ago at 30s: bar must be
        // at 38s, not frozen at 32s (old 2s cap) then jumping.
        assertEquals(38_000L, SeekScrubLogic.extrapolatedPositionMs(
            30_000L, 1_000L, 9_000L, 1f, 200_000L, playing = true))
        // 2x speed doubles elapsed.
        assertEquals(46_000L, SeekScrubLogic.extrapolatedPositionMs(
            30_000L, 1_000L, 9_000L, 2f, 200_000L, playing = true))
        // Clamped to duration near the end.
        assertEquals(200_000L, SeekScrubLogic.extrapolatedPositionMs(
            199_000L, 1_000L, 9_000L, 1f, 200_000L, playing = true))
    }

    @Test fun extrapolationGuards() {
        // Unknown position never invents progress from age.
        assertEquals(0L, SeekScrubLogic.extrapolatedPositionMs(
            -1L, 1_000L, 61_000L, 1f, 200_000L, playing = true))
        // Bogus stamp freezes at the sample.
        assertEquals(30_000L, SeekScrubLogic.extrapolatedPositionMs(
            30_000L, 0L, 61_000L, 1f, 200_000L, playing = true))
        // Speed 0 while "playing" freezes (player bug, no lie).
        assertEquals(30_000L, SeekScrubLogic.extrapolatedPositionMs(
            30_000L, 1_000L, 61_000L, 0f, 200_000L, playing = true))
        // Future stamp: no negative movement.
        assertEquals(30_000L, SeekScrubLogic.extrapolatedPositionMs(
            30_000L, 61_000L, 1_000L, 1f, 200_000L, playing = true))
        // Buffering: caller passes playing=false, frozen.
        assertEquals(30_000L, SeekScrubLogic.extrapolatedPositionMs(
            30_000L, 1_000L, 61_000L, 1f, 200_000L, playing = false))
        // Unknown duration (live): elapsed capped at 30s so a
        // dead session cannot run the label away forever.
        assertEquals(40_000L, SeekScrubLogic.extrapolatedPositionMs(
            10_000L, 1_000L, 601_000L, 1f, 0L, playing = true))
    }

    // ---- Prediction (speed + horizon) ----

    @Test fun predictionScalesWithSpeed() {
        // 100s track, 1.2s horizon: 1x predicts +1.2%,
        // 2x predicts +2.4% (fixed 1x lagged then snapped).
        assertEquals(0.512f, SeekScrubLogic.predictionFraction(
            0.5f, 100_000L, playing = true,
            scrubbingOrPending = false,
            speed = 1f, horizonMs = 1200L), 0.0001f)
        assertEquals(0.524f, SeekScrubLogic.predictionFraction(
            0.5f, 100_000L, playing = true,
            scrubbingOrPending = false,
            speed = 2f, horizonMs = 1200L), 0.0001f)
        // Speed 0 never predicts.
        assertEquals(0.5f, SeekScrubLogic.predictionFraction(
            0.5f, 100_000L, playing = true,
            scrubbingOrPending = false,
            speed = 0f, horizonMs = 1200L), 0.0001f)
    }

    // ---- Session pick (buffering vs paused other app) ----

    @Test fun sessionPickBufferingOutranksPaused() {
        val playing = MediaSessionPickLogic.STATE_PLAYING
        val buffering = MediaSessionPickLogic.STATE_BUFFERING
        val connecting = MediaSessionPickLogic.STATE_CONNECTING
        val paused = 2 // PlaybackState.STATE_PAUSED
        // Paused Poweramp (metadata) + buffering YT Music:
        // card stays on YT Music, never flips mid-seek.
        assertEquals(1, MediaSessionPickLogic.pickIndex(
            listOf(paused, buffering), listOf(true, true)))
        assertEquals(1, MediaSessionPickLogic.pickIndex(
            listOf(paused, connecting), listOf(true, true)))
        // Playing beats buffering.
        assertEquals(1, MediaSessionPickLogic.pickIndex(
            listOf(buffering, playing), listOf(true, true)))
        // Metadata fallback, then nothing.
        assertEquals(1, MediaSessionPickLogic.pickIndex(
            listOf(paused, paused), listOf(false, true)))
        assertEquals(-1, MediaSessionPickLogic.pickIndex(
            listOf(paused), listOf(false)))
        assertEquals(-1, MediaSessionPickLogic.pickIndex(
            emptyList(), emptyList()))
    }

    // ---- Open confirmation (no-signal recheck) ----

    @Test fun openNoSignalRecheck() {
        // Accessibility off / no root window: no signal.
        assertTrue(MediaOpenLogic.isNoSignal(null, "com.island"))
        assertTrue(MediaOpenLogic.isNoSignal("", "com.island"))
        // Our own overlay was the active window: no signal,
        // the app may already be open underneath.
        assertTrue(MediaOpenLogic.isNoSignal(
            "com.island", "com.island"))
        // A real other foreground is a signal: move on now.
        assertFalse(MediaOpenLogic.isNoSignal(
            "com.launcher", "com.island"))
        assertTrue(MediaOpenLogic.shouldRecheck(
            null, "com.island", rechecksLeft = 1))
        assertFalse(MediaOpenLogic.shouldRecheck(
            null, "com.island", rechecksLeft = 0))
        assertFalse(MediaOpenLogic.shouldRecheck(
            "com.launcher", "com.island", rechecksLeft = 1))
    }

    // ---- Per-package control bridge store ----

    @Test fun bridgeStoreKeepsOtherPackages() {
        val store = BoundedPackageStore<String>(maxEntries = 4)
        store.offer("com.poweramp", "poweramp-entry")
        // Paused YT Music transport post must not evict the
        // playing Poweramp entry (old single-slot bridge).
        store.offer("com.ytmusic", "yt-entry")
        assertEquals("poweramp-entry", store.get("com.poweramp"))
        assertEquals("yt-entry", store.get("com.ytmusic"))
        // Same-package repost replaces wholesale.
        store.offer("com.poweramp", "poweramp-new")
        assertEquals("poweramp-new", store.get("com.poweramp"))
        // Clear removes only its own package.
        store.clear("com.ytmusic")
        assertNull(store.get("com.ytmusic"))
        assertEquals("poweramp-new", store.get("com.poweramp"))
        // Blank package never stored or returned.
        store.offer("", "blank")
        assertNull(store.get(""))
    }

    @Test fun bridgeStoreEvictsOldestBeyondCap() {
        val store = BoundedPackageStore<Int>(maxEntries = 2)
        store.offer("a", 1)
        store.offer("b", 2)
        // Re-offer refreshes recency: a survives, b evicts.
        store.offer("a", 3)
        store.offer("c", 4)
        assertEquals(3, store.get("a"))
        assertNull(store.get("b"))
        assertEquals(4, store.get("c"))
    }

    // ---- Seek-pending display (buffering + speed) ----

    @Test fun pendingDisplayFrozenWhileBuffering() {
        // Buffering at target: frozen at target inside the
        // extended hold, never reverting to pre-seek real
        // position at the 3s engine hold expiry.
        assertEquals(50_000L, SeekLogic.displayPositionMs(
            startMs = 50_000L, targetMs = 50_000L,
            releaseAtMs = 0L, nowMs = 5_000L,
            realMs = 10_000L, playing = false,
            holdMaxMs = SeekScrubLogic.PENDING_MAX_MS))
        // Extended cap still reverts honestly.
        assertEquals(10_000L, SeekLogic.displayPositionMs(
            startMs = 50_000L, targetMs = 50_000L,
            releaseAtMs = 0L,
            nowMs = SeekScrubLogic.PENDING_MAX_MS,
            realMs = 10_000L, playing = false,
            holdMaxMs = SeekScrubLogic.PENDING_MAX_MS))
    }

    @Test fun pendingDisplayAdvancesAtSpeed() {
        // 2x playback: pending timeline advances at 2x.
        assertEquals(52_000L, SeekLogic.displayPositionMs(
            startMs = 50_000L, targetMs = 50_000L,
            releaseAtMs = 0L, nowMs = 1_000L,
            realMs = 10_000L, playing = true, speed = 2f))
        // Speed 0: no fabricated advance.
        assertEquals(50_000L, SeekLogic.displayPositionMs(
            startMs = 50_000L, targetMs = 50_000L,
            releaseAtMs = 0L, nowMs = 1_000L,
            realMs = 10_000L, playing = true, speed = 0f))
    }
}

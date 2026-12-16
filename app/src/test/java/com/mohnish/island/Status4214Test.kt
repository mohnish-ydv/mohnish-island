package com.mohnish.island

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** v4.2.14: false "Reconnect" after v4.2.13 update. */
class Status4214Test {
    @Test fun changedSnapshotAlwaysWrites() {
        assertTrue(CoreStatus.shouldWrite(true, false, 0))
        assertTrue(CoreStatus.shouldWrite(true, true, 0))
    }
    @Test fun forcedPollKeepsFileFresh() {
        // UI polls STATUS_REQUEST every ~2s; unchanged snapshot
        // must still rewrite so freshness never expires.
        assertTrue(CoreStatus.shouldWrite(false, true, 2_000))
        assertFalse(CoreStatus.shouldWrite(false, true, 500))
    }
    @Test fun unforcedWriteThrottled() {
        assertFalse(CoreStatus.shouldWrite(false, false, 4_999))
        assertTrue(CoreStatus.shouldWrite(false, false, 5_000))
    }
    @Test fun freshnessWindowCoversPollGap() {
        val snap = CoreStatusSnapshot(timestampMs = 100_000)
        assertTrue(snap.isFresh(100_000 + 20_000))
        assertFalse(snap.isFresh(100_000 + 30_000))
    }
}

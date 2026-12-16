package com.mohnish.island
import org.junit.Assert.*
import org.junit.Test

/** v4.2.16 core-revival: bounded Connecting, CoreStarter
 *  throttle/staleness, per-process diag log files. */
class Status4216Test {
    @Test fun staleOver10sReconnects() {
        // Granted, snapshot stale since 1000, now 11_001: core
        // not running — honest Reconnect, not Connecting forever.
        assertEquals(PermissionLogic.Row.RECONNECT,
            PermissionLogic.row(true, false, false, 0, 11_001, 1_000))
    }
    @Test fun staleWithin10sStillConnecting() {
        assertEquals(PermissionLogic.Row.CONNECTING,
            PermissionLogic.row(true, false, false, 0, 11_000, 1_000))
        assertEquals(PermissionLogic.Row.CONNECTING,
            PermissionLogic.row(true, false, false, 0, 5_000, 1_000))
    }
    @Test fun boundButStaleReconnectsAfterBound() {
        // Last snapshot said bound, but it is long stale: bound
        // is no longer believable.
        assertEquals(PermissionLogic.Row.RECONNECT,
            PermissionLogic.row(true, false, true, 0, 999_999, 1_000))
        assertEquals(PermissionLogic.Row.CONNECTING,
            PermissionLogic.row(true, false, true, 0, 5_000, 1_000))
    }
    @Test fun notGrantedStaysFixEvenWhenStale() {
        assertEquals(PermissionLogic.Row.FIX,
            PermissionLogic.row(false, false, false, 0, 999_999, 1_000))
    }
    @Test fun freshPathsUnchangedByStaleParam() {
        assertEquals(PermissionLogic.Row.ON,
            PermissionLogic.row(true, true, true, 0, 999_999, 1_000))
        assertEquals(PermissionLogic.Row.CONNECTING,
            PermissionLogic.row(true, true, false, 999_000, 999_999, 1_000))
        assertEquals(PermissionLogic.Row.RECONNECT,
            PermissionLogic.row(true, true, false, 1_000, 20_000, 0))
    }
    @Test fun unknownStaleSinceKeepsConnecting() {
        // Default/0 stale-since (old callers): never fabricate.
        assertEquals(PermissionLogic.Row.CONNECTING,
            PermissionLogic.row(true, false, false, 0, 999_999))
        assertEquals(PermissionLogic.Row.CONNECTING,
            PermissionLogic.row(true, false, false, 0, 999_999, 0))
    }
    @Test fun coreStarterThrottle() {
        assertTrue(CoreStarter.shouldAttempt(0, 1_000, 5_000))
        assertFalse(CoreStarter.shouldAttempt(1_000, 5_999, 5_000))
        assertTrue(CoreStarter.shouldAttempt(1_000, 6_000, 5_000))
        assertTrue(CoreStarter.shouldAttempt(1_000, 60_000, 5_000))
    }
    @Test fun snapshotStaleness() {
        assertTrue(CoreStarter.snapshotStale(null, 100_000))
        assertTrue(CoreStarter.snapshotStale(0L, 100_000))
        assertFalse(CoreStarter.snapshotStale(100_000, 100_000))
        assertFalse(CoreStarter.snapshotStale(95_000, 100_000))
        assertTrue(CoreStarter.snapshotStale(94_999, 100_000))
        assertTrue(CoreStarter.snapshotStale(200_000, 100_000))
    }
    @Test fun diagLogFilePerProcess() {
        assertEquals("island-log.txt", DiagLog.fileNameFor(true))
        assertEquals("island-log-ui.txt", DiagLog.fileNameFor(false))
    }
}

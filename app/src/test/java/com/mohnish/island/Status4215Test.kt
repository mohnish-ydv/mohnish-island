package com.mohnish.island
import org.junit.Assert.*
import org.junit.Test
class Status4215Test {
    @Test fun staleSnapshotNeverReconnect() {
        assertEquals(PermissionLogic.Row.CONNECTING,
            PermissionLogic.row(true, false, false, 0, 100_000))
        assertEquals(PermissionLogic.Row.CONNECTING,
            PermissionLogic.row(true, false, false, 1, 999_999))
    }
    @Test fun grantedBoundOn() {
        assertEquals(PermissionLogic.Row.ON,
            PermissionLogic.row(true, true, true, 0, 1000))
    }
    @Test fun notGrantedFix() {
        assertEquals(PermissionLogic.Row.FIX,
            PermissionLogic.row(false, true, false, 0, 1000))
    }
    @Test fun freshUnboundReconnectOnlyAfterGrace() {
        assertEquals(PermissionLogic.Row.CONNECTING,
            PermissionLogic.row(true, true, false, 1000, 5000))
        assertEquals(PermissionLogic.Row.RECONNECT,
            PermissionLogic.row(true, true, false, 1000, 20_000))
    }
    @Test fun snapshotRoundTripNewFields() {
        val s = CoreStatusSnapshot(timestampMs=5, listenerBound=true,
            listenerGranted=true, accessibilityGranted=true,
            corePid=123, windowAttached=true)
        val d = CoreStatusSnapshot.decode(s.encode())!!
        assertTrue(d.listenerBound); assertTrue(d.listenerGranted)
        assertTrue(d.accessibilityGranted); assertEquals(123, d.corePid)
        assertTrue(d.windowAttached)
    }
    @Test fun oldSnapshotDecodes() {
        val d = CoreStatusSnapshot.decode("timestampMs=5\nlistenerBound=true")!!
        assertTrue(d.listenerBound); assertEquals(0, d.corePid)
    }
}

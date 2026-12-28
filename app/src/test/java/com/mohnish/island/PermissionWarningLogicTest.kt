package com.mohnish.island

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v4.2.43 Issue 1 + Advanced Protection survival.
 * Fake readings only; no real permission state.
 */
class PermissionWarningLogicTest {

    private fun reading(
        granted: Boolean?,
        bound: Boolean = false,
        listed: Boolean = false,
        ap: Boolean = false,
        breaker: Boolean = false
    ) = PermissionWarningLogic.Reading(
        granted, bound, listed, ap, breaker)

    private fun a11yEpisode() = PermissionWarningLogic.Episode(
        PermissionWarningLogic.Kind.ACCESSIBILITY)

    // -- Bind race: the false warning itself --------------------

    @Test fun bindAt800msNoToast() {
        val ep = a11yEpisode()
        val d0 = ep.onReading(reading(granted = true), 0L)
        assertEquals(
            PermissionWarningLogic.State.CHECKING, d0.state)
        assertNull(d0.toast)
        assertEquals(600L, d0.nextRecheckDelayMs)
        val d1 = ep.onReading(reading(granted = true), 600L)
        assertEquals(
            PermissionWarningLogic.State.CHECKING, d1.state)
        assertNull(d1.toast)
        // Bind lands at 800ms: next read is bound, chain ends.
        val d2 = ep.onReading(
            reading(granted = true, bound = true), 1500L)
        assertEquals(
            PermissionWarningLogic.State.GRANTED_BOUND, d2.state)
        assertNull(d2.toast)
        assertNull(d2.nextRecheckDelayMs)
    }

    @Test fun neverBindsOneToastAfterGrace() {
        val ep = a11yEpisode()
        var toasts = 0
        for (t in PermissionWarningLogic.RECHECK_OFFSETS_MS) {
            val d = ep.onReading(reading(granted = true), t)
            if (d.toast != null) toasts++
            if (t < 5000L) {
                assertEquals(
                    PermissionWarningLogic.State.CHECKING, d.state)
                assertNull(d.toast)
            } else {
                assertEquals(
                    PermissionWarningLogic.State.GRANTED_NOT_BOUND,
                    d.state)
                assertEquals(
                    "Mohnish Island needs Accessibility " +
                        "(turn off, then on).", d.toast)
                assertNull(d.nextRecheckDelayMs)
            }
        }
        assertEquals(1, toasts)
        // Same episode, later resume read: still no second toast.
        val again = ep.onReading(reading(granted = true), 60_000L)
        assertNull(again.toast)
    }

    @Test fun recheckLadderDelays() {
        val ep = a11yEpisode()
        assertEquals(
            600L,
            ep.onReading(reading(true), 0L).nextRecheckDelayMs)
        assertEquals(
            900L,
            ep.onReading(reading(true), 600L).nextRecheckDelayMs)
        assertEquals(
            1500L,
            ep.onReading(reading(true), 1500L).nextRecheckDelayMs)
        assertEquals(
            2000L,
            ep.onReading(reading(true), 3000L).nextRecheckDelayMs)
    }

    // -- Parse vs bound / manager-listed -------------------------

    @Test fun parseFalseButBoundIsOk() {
        val ep = a11yEpisode()
        val d = ep.onReading(
            reading(granted = false, bound = true), 0L)
        assertEquals(
            PermissionWarningLogic.State.GRANTED_BOUND, d.state)
        assertNull(d.toast)
    }

    @Test fun parseFalseButManagerListedGoesToGraceNotRevoked() {
        val ep = a11yEpisode()
        val d0 = ep.onReading(
            reading(granted = false, listed = true), 0L)
        assertEquals(
            PermissionWarningLogic.State.CHECKING, d0.state)
        assertNull(d0.toast)
        // Listed + bound lands: OK.
        val d1 = ep.onReading(
            reading(granted = false, bound = true, listed = true),
            600L)
        assertEquals(
            PermissionWarningLogic.State.GRANTED_BOUND, d1.state)
    }

    @Test fun managerListedNeverBindsStillWarnsAfterGrace() {
        val ep = a11yEpisode()
        ep.onReading(reading(false, listed = true), 0L)
        val d = ep.onReading(reading(false, listed = true), 5000L)
        assertEquals(
            PermissionWarningLogic.State.GRANTED_NOT_BOUND, d.state)
        assertTrue(d.toast!!.contains("turn off, then on"))
    }

    // -- Revoked: double-read confirm, real warning preserved ----

    @Test fun revokeFlipWarnsAfterConfirm() {
        val ep = a11yEpisode()
        ep.onReading(reading(true, bound = true), 0L)
        val d0 = ep.onReading(reading(false), 10_000L)
        assertEquals(
            PermissionWarningLogic.State.CHECKING, d0.state)
        assertNull(d0.toast)
        assertEquals(1500L, d0.nextRecheckDelayMs)
        val d1 = ep.onReading(reading(false), 11_500L)
        assertEquals(
            PermissionWarningLogic.State.REVOKED, d1.state)
        assertEquals(
            "Mohnish Island needs Accessibility.", d1.toast)
    }

    @Test fun revokeFlapBackToBoundNoToast() {
        val ep = a11yEpisode()
        ep.onReading(reading(false), 0L)
        val d = ep.onReading(reading(true, bound = true), 1500L)
        assertEquals(
            PermissionWarningLogic.State.GRANTED_BOUND, d.state)
        assertNull(d.toast)
    }

    @Test fun grantedToRevokedFlipRestartsConfirmClock() {
        val ep = a11yEpisode()
        ep.onReading(reading(true), 0L)
        // Flip at 4000: revoke confirm runs from the flip.
        val d0 = ep.onReading(reading(false), 4000L)
        assertEquals(
            PermissionWarningLogic.State.CHECKING, d0.state)
        assertNull(d0.toast)
        val d1 = ep.onReading(reading(false), 5500L)
        assertEquals(
            PermissionWarningLogic.State.REVOKED, d1.state)
        assertTrue(d1.toast != null)
    }

    @Test fun reRevokeAfterGrantWarnsAgain() {
        val ep = a11yEpisode()
        ep.onReading(reading(false), 0L)
        assertTrue(ep.onReading(reading(false), 1500L).toast != null)
        ep.onReading(reading(true, bound = true), 2000L)
        ep.onReading(reading(false), 3000L)
        assertTrue(ep.onReading(reading(false), 4500L).toast != null)
    }

    // -- Null / unreadable ---------------------------------------

    @Test fun nullGrantIsUnknownNeverRevoked() {
        val ep = a11yEpisode()
        var t = 0L
        repeat(6) {
            val d = ep.onReading(reading(null), t)
            assertEquals(
                PermissionWarningLogic.State.UNKNOWN, d.state)
            assertNull(d.toast)
            t += d.nextRecheckDelayMs ?: 0L
        }
        // Chain ends after the ladder, no polling forever.
        val last = ep.onReading(reading(null), t + 10_000L)
        assertNull(last.toast)
    }

    @Test fun nullBetweenRevokedReadsDoesNotConfirm() {
        val ep = a11yEpisode()
        ep.onReading(reading(false), 0L)
        val dNull = ep.onReading(reading(null), 1500L)
        assertEquals(
            PermissionWarningLogic.State.UNKNOWN, dNull.state)
        assertNull(dNull.toast)
    }

    // -- Breaker --------------------------------------------------

    @Test fun breakerTrippedSuppressesToast() {
        val ep = a11yEpisode()
        ep.onReading(reading(true, breaker = true), 0L)
        val d = ep.onReading(reading(true, breaker = true), 5000L)
        assertEquals(
            PermissionWarningLogic.State.GRANTED_NOT_BOUND, d.state)
        assertNull(d.toast)
    }

    // -- Advanced Protection --------------------------------------

    @Test fun advancedProtectionLimitedNoOffOnLoop() {
        val ep = a11yEpisode()
        val d = ep.onReading(reading(false, ap = true), 0L)
        assertEquals(
            PermissionWarningLogic.State
                .ADVANCED_PROTECTION_LIMITED, d.state)
        assertEquals(
            "Advanced Protection is on. " +
                "Island is in limited mode.", d.toast)
        assertFalse(d.toast!!.contains("turn off"))
        assertNull(d.nextRecheckDelayMs)
        // Once per episode.
        assertNull(ep.onReading(reading(false, ap = true), 60_000L)
            .toast)
    }

    @Test fun advancedProtectionGrantedButUnboundIsLimited() {
        val ep = a11yEpisode()
        val d = ep.onReading(reading(true, ap = true), 0L)
        assertEquals(
            PermissionWarningLogic.State
                .ADVANCED_PROTECTION_LIMITED, d.state)
    }

    @Test fun advancedProtectionBoundStillOk() {
        val ep = a11yEpisode()
        val d = ep.onReading(
            reading(true, bound = true, ap = true), 0L)
        assertEquals(
            PermissionWarningLogic.State.GRANTED_BOUND, d.state)
        assertNull(d.toast)
    }

    @Test fun advancedProtectionDoesNotMaskNotification() {
        val ep = PermissionWarningLogic.Episode(
            PermissionWarningLogic.Kind.NOTIFICATION)
        // AP flag is only fed to the accessibility reading, but
        // even if present it must not limit notifications.
        val d = ep.onReading(reading(false, ap = true), 0L)
        assertEquals(
            PermissionWarningLogic.State.CHECKING, d.state)
        val d1 = ep.onReading(reading(false, ap = true), 1500L)
        assertEquals(
            PermissionWarningLogic.State.REVOKED, d1.state)
        assertEquals(
            "Mohnish Island needs Notification access.", d1.toast)
    }

    // -- NLS masking (same machine, own episode) ------------------

    @Test fun notificationGrantedNotBoundWarnsAfterGrace() {
        val ep = PermissionWarningLogic.Episode(
            PermissionWarningLogic.Kind.NOTIFICATION)
        ep.onReading(reading(true), 0L)
        assertNull(ep.onReading(reading(true), 3000L).toast)
        val d = ep.onReading(reading(true), 5000L)
        assertEquals(
            "Mohnish Island needs Notification access " +
                "(turn off, then on).", d.toast)
    }

    // -- Persisted throttle ---------------------------------------

    @Test fun toastThrottle() {
        val key = PermissionWarningLogic.toastKey(
            PermissionWarningLogic.Kind.ACCESSIBILITY,
            PermissionWarningLogic.State.REVOKED)
        assertTrue(
            PermissionWarningLogic.toastAllowed(key, 1000L, null, 0L))
        assertFalse(
            PermissionWarningLogic.toastAllowed(
                key, 2000L, key, 1000L))
        assertTrue(
            PermissionWarningLogic.toastAllowed(
                key,
                1000L + PermissionWarningLogic.TOAST_THROTTLE_MS,
                key, 1000L))
        // Different key (other permission/state) not throttled.
        assertTrue(
            PermissionWarningLogic.toastAllowed(
                "NOTIFICATION:REVOKED", 2000L, key, 1000L))
    }

    // -- Snapshot matrix ------------------------------------------

    private fun snapshot(
        nls: PermissionWarningLogic.State,
        a11y: PermissionWarningLogic.State,
        overlay: Boolean = true,
        liveMirror: Boolean = false
    ) = PermissionWarningLogic.Snapshot(
        notification = nls,
        accessibility = a11y,
        advancedProtection = a11y ==
            PermissionWarningLogic.State
                .ADVANCED_PROTECTION_LIMITED,
        overlayGranted = overlay,
        liveUpdateMirrorOn = liveMirror,
        breakerTripped = false
    )

    @Test fun snapshotMissingCountsConfirmedOnly() {
        val ok = PermissionWarningLogic.State.GRANTED_BOUND
        assertEquals(0, snapshot(ok, ok).missingCount)
        assertEquals(
            0,
            snapshot(
                PermissionWarningLogic.State.CHECKING,
                PermissionWarningLogic.State.CHECKING
            ).missingCount)
        assertEquals(
            0,
            snapshot(
                PermissionWarningLogic.State.UNKNOWN,
                PermissionWarningLogic.State.UNKNOWN
            ).missingCount)
        assertEquals(
            1,
            snapshot(
                PermissionWarningLogic.State.REVOKED, ok
            ).missingCount)
        assertEquals(
            1,
            snapshot(
                ok,
                PermissionWarningLogic.State.GRANTED_NOT_BOUND
            ).missingCount)
        // AP limited counts so Home routes to the explanation.
        assertEquals(
            1,
            snapshot(
                ok,
                PermissionWarningLogic.State
                    .ADVANCED_PROTECTION_LIMITED
            ).missingCount)
        // Overlay missing only counts when a11y not bound.
        assertEquals(0, snapshot(ok, ok, overlay = false)
            .missingCount)
        assertEquals(
            2,
            snapshot(
                ok,
                PermissionWarningLogic.State.REVOKED,
                overlay = false
            ).missingCount)
    }

    @Test fun repairItemsAdvancedProtectionRow() {
        val ok = PermissionWarningLogic.State.GRANTED_BOUND
        val snap = snapshot(
            ok,
            PermissionWarningLogic.State
                .ADVANCED_PROTECTION_LIMITED,
            liveMirror = false)
        val items = snap.repairItems(
            batteryOk = true, shizukuOk = false)
        val a11y = items.first { it.key == "a11y" }
        assertEquals(PermissionHealthLogic.State.OFF, a11y.state)
        assertTrue(a11y.hint.contains("Advanced Protection"))
        assertFalse(a11y.hint.contains("turn off, then on"))
        val live = items.first { it.key == "live_update" }
        assertEquals(PermissionHealthLogic.State.OFF, live.state)
        assertTrue(live.hint.contains("limited mode"))
        // Mirror on -> OK row.
        val on = snapshot(
            ok,
            PermissionWarningLogic.State
                .ADVANCED_PROTECTION_LIMITED,
            liveMirror = true
        ).repairItems(batteryOk = true, shizukuOk = true)
        assertEquals(
            PermissionHealthLogic.State.OK,
            on.first { it.key == "live_update" }.state)
    }

    @Test fun repairItemsNoLiveRowWhenNotLimited() {
        val ok = PermissionWarningLogic.State.GRANTED_BOUND
        val items = snapshot(ok, ok)
            .repairItems(batteryOk = true, shizukuOk = true)
        assertTrue(items.none { it.key == "live_update" })
        assertEquals(
            "All good", PermissionHealthLogic.summary(items))
    }

    @Test fun diagLineIsStructureOnly() {
        val ok = PermissionWarningLogic.State.GRANTED_BOUND
        val line = snapshot(ok, ok).diagLine()
        assertTrue(line.startsWith("permSnap "))
        assertTrue(line.contains("a11y=GRANTED_BOUND"))
        assertFalse(line.contains("com.mohnish"))
    }

    // -- Parser hardening -----------------------------------------

    @Test fun parserHardening() {
        val pkg = "com.mohnish.island"
        val cls =
            "com.mohnish.island.ExpressiveIslandAccessibilityService"
        // Canonical forms still work.
        assertTrue(AccessibilityParse.isEnabled(
            "$pkg/.ExpressiveIslandAccessibilityService", pkg, cls))
        assertTrue(AccessibilityParse.isEnabled(
            "com.other/.Svc:$pkg/$cls", pkg, cls))
        // Inner whitespace around parts.
        assertTrue(AccessibilityParse.isEnabled(
            " $pkg / .ExpressiveIslandAccessibilityService ",
            pkg, cls))
        // Semicolon separator.
        assertTrue(AccessibilityParse.isEnabled(
            "com.other/.Svc;$pkg/$cls", pkg, cls))
        // Bare fully-qualified class.
        assertTrue(AccessibilityParse.isEnabled(cls, pkg, cls))
        // Bare simple class after slash.
        assertTrue(AccessibilityParse.isEnabled(
            "$pkg/ExpressiveIslandAccessibilityService", pkg, cls))
        // Still exact: no substring false positives.
        assertFalse(AccessibilityParse.isEnabled(
            "com.mohnish.island.fake/.ExpressiveIslandAccessibilityService",
            pkg, cls))
        assertFalse(AccessibilityParse.isEnabled(
            "com.other/$cls", pkg, cls))
        assertFalse(AccessibilityParse.isEnabled(null, pkg, cls))
        assertFalse(AccessibilityParse.isEnabled("", pkg, cls))
        assertFalse(AccessibilityParse.isEnabled(
            "com.other/.Svc", pkg, cls))
    }
}

package com.mohnish.island

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PrivacyNetworkBatteryTest {

    // Privacy Pause ---------------------------------------------
    private fun snap(
        event: PrivacyPauseLogic.Event =
            PrivacyPauseLogic.Event.BT_AUDIO_DISCONNECTED,
        playing: Boolean = true,
        route: PrivacyPauseLogic.Route =
            PrivacyPauseLogic.Route.BLUETOOTH,
        call: Boolean = false,
        dnd: Boolean = false
    ) = PrivacyPauseLogic.Snapshot(
        event, playing, route, call, dnd
    )

    @Test fun privacyPauseHappyPathDefaultOn() {
        assertTrue(PrivacyPauseLogic.ENABLED)
        val d = PrivacyPauseLogic.decide(snap(), nowMs = 10_000)
        assertTrue(d.shouldPause)
        assertEquals(
            PrivacyPauseLogic.Reason.PAUSE_NOW, d.reason
        )
    }

    @Test fun privacyPauseGuards() {
        assertEquals(
            PrivacyPauseLogic.Reason.NOT_A_DISCONNECT,
            PrivacyPauseLogic.decide(
                snap(
                    event = PrivacyPauseLogic.Event
                        .BT_AUDIO_CONNECTED
                ), 0
            ).reason
        )
        assertEquals(
            PrivacyPauseLogic.Reason.NOTHING_PLAYING,
            PrivacyPauseLogic.decide(
                snap(playing = false), 0
            ).reason
        )
        assertEquals(
            PrivacyPauseLogic.Reason.CALL_ACTIVE,
            PrivacyPauseLogic.decide(snap(call = true), 0).reason
        )
        assertEquals(
            PrivacyPauseLogic.Reason.DND_ACTIVE,
            PrivacyPauseLogic.decide(snap(dnd = true), 0).reason
        )
        assertEquals(
            PrivacyPauseLogic.Reason.ALREADY_ON_SPEAKER,
            PrivacyPauseLogic.decide(
                snap(route = PrivacyPauseLogic.Route.SPEAKER), 0
            ).reason
        )
        assertEquals(
            PrivacyPauseLogic.Reason.NOT_ON_BLUETOOTH,
            PrivacyPauseLogic.decide(
                snap(route = PrivacyPauseLogic.Route.WIRED), 0
            ).reason
        )
        assertEquals(
            PrivacyPauseLogic.Reason.NOT_ON_BLUETOOTH,
            PrivacyPauseLogic.decide(
                snap(route = PrivacyPauseLogic.Route.UNKNOWN), 0
            ).reason
        )
    }

    @Test fun privacyPauseDebounce() {
        val first = PrivacyPauseLogic.decide(snap(), 10_000)
        assertTrue(first.shouldPause)
        val repeat = PrivacyPauseLogic.decide(
            snap(), nowMs = 11_000, lastPauseAtMs = 10_000
        )
        assertFalse(repeat.shouldPause)
        assertEquals(
            PrivacyPauseLogic.Reason.DEBOUNCED, repeat.reason
        )
        val later = PrivacyPauseLogic.decide(
            snap(), nowMs = 13_000, lastPauseAtMs = 10_000
        )
        assertTrue(later.shouldPause)
    }

    // Network speed ---------------------------------------------
    @Test fun networkSpeedFromDeltas() {
        val prev = NetworkSpeedLogic.Sample(
            rxBytes = 1_000_000, txBytes = 500_000, atMs = 0
        )
        val cur = NetworkSpeedLogic.Sample(
            rxBytes = 2_500_000, txBytes = 820_000, atMs = 1_000
        )
        val speed = NetworkSpeedLogic.speedBetween(prev, cur)!!
        assertEquals(1_500_000.0, speed.downBytesPerSec, 0.001)
        assertEquals(320_000.0, speed.upBytesPerSec, 0.001)
        assertEquals(
            "↓ 1.5 MB/s  ↑ 320 KB/s",
            NetworkSpeedLogic.formatPair(speed)
        )
    }

    @Test fun networkSpeedRejectsBadSamples() {
        val base = NetworkSpeedLogic.Sample(1000, 1000, 1000)
        // Unsupported counter.
        assertNull(
            NetworkSpeedLogic.speedBetween(
                base, NetworkSpeedLogic.Sample(-1, 1000, 2000)
            )
        )
        // Counter reset (reboot).
        assertNull(
            NetworkSpeedLogic.speedBetween(
                base, NetworkSpeedLogic.Sample(10, 1000, 2000)
            )
        )
        // Zero / negative time delta.
        assertNull(
            NetworkSpeedLogic.speedBetween(
                base, NetworkSpeedLogic.Sample(2000, 2000, 1000)
            )
        )
    }

    @Test fun networkFormatUnits() {
        assertEquals("0 B/s", NetworkSpeedLogic.format(0.0))
        assertEquals("512 B/s", NetworkSpeedLogic.format(512.0))
        assertEquals(
            "1.5 KB/s", NetworkSpeedLogic.format(1500.0)
        )
        assertEquals(
            "12 MB/s", NetworkSpeedLogic.format(12_000_000.0)
        )
        assertEquals(
            "1.2 GB/s",
            NetworkSpeedLogic.format(1_200_000_000.0)
        )
        assertEquals("0 B/s", NetworkSpeedLogic.format(-5.0))
    }

    @Test fun networkOptInAndIdleHide() {
        assertFalse(NetworkSpeedLogic.DEFAULT_ENABLED)
        val busy = NetworkSpeedLogic.Speed(5000.0, 0.0)
        val idle = NetworkSpeedLogic.Speed(10.0, 0.0)
        assertTrue(NetworkSpeedLogic.shouldShow(true, busy))
        assertFalse(NetworkSpeedLogic.shouldShow(false, busy))
        assertFalse(NetworkSpeedLogic.shouldShow(true, idle))
        assertFalse(NetworkSpeedLogic.shouldShow(true, null))
        // Smoothing moves part-way toward the new value.
        val smoothed = NetworkSpeedLogic.smooth(
            NetworkSpeedLogic.Speed(0.0, 0.0),
            NetworkSpeedLogic.Speed(1000.0, 500.0),
            alpha = 0.4
        )
        assertEquals(400.0, smoothed.downBytesPerSec, 0.001)
        assertEquals(200.0, smoothed.upBytesPerSec, 0.001)
    }

    // Battery Saver ---------------------------------------------
    @Test fun batterySaverActivePolicy() {
        val p = BatterySaverPolicy.policy(
            BatterySaverPolicy.Input(
                userEnabled = true,
                systemPowerSaveMode = false,
                batteryPercent = 80,
                isCharging = false
            )
        )
        assertTrue(p.active)
        assertEquals(30, p.motionFpsCap)
        assertFalse(p.blurEnabled)
        assertTrue(p.opaqueSurface)
        assertFalse(p.decorativeAnimationEnabled)
        assertTrue(p.islandVisible) // never hides island
        assertFalse(p.suggestEnable)
    }

    @Test fun batterySaverNormalPolicy() {
        val p = BatterySaverPolicy.policy(
            BatterySaverPolicy.Input(
                userEnabled = false,
                systemPowerSaveMode = false,
                batteryPercent = 80,
                isCharging = false
            )
        )
        assertFalse(p.active)
        assertEquals(0, p.motionFpsCap)
        assertTrue(p.blurEnabled)
        assertFalse(p.opaqueSurface)
        assertTrue(p.islandVisible)
        assertFalse(p.suggestEnable)
        assertNull(p.suggestReason)
    }

    @Test fun batterySaverAutoSuggestOnSystemSaver() {
        val p = BatterySaverPolicy.policy(
            BatterySaverPolicy.Input(
                userEnabled = false,
                systemPowerSaveMode = true,
                batteryPercent = 60,
                isCharging = false
            )
        )
        // Suggest only — never auto-enable.
        assertFalse(p.active)
        assertTrue(p.suggestEnable)
        assertEquals(
            "System Battery Saver is on", p.suggestReason
        )
        // Low battery also suggests; charging does not.
        assertTrue(
            BatterySaverPolicy.policy(
                BatterySaverPolicy.Input(
                    false, false, 10, isCharging = false
                )
            ).suggestEnable
        )
        assertFalse(
            BatterySaverPolicy.policy(
                BatterySaverPolicy.Input(
                    false, false, 10, isCharging = true
                )
            ).suggestEnable
        )
    }

    @Test fun batterySaverSuggestCooldown() {
        val dismissed = BatterySaverPolicy.policy(
            BatterySaverPolicy.Input(
                userEnabled = false,
                systemPowerSaveMode = true,
                batteryPercent = 60,
                isCharging = false,
                suggestionDismissedAtMs = 1_000,
                nowMs = 2_000
            )
        )
        assertFalse(dismissed.suggestEnable)
        val afterCooldown = BatterySaverPolicy.policy(
            BatterySaverPolicy.Input(
                userEnabled = false,
                systemPowerSaveMode = true,
                batteryPercent = 60,
                isCharging = false,
                suggestionDismissedAtMs = 1_000,
                nowMs = 1_000 +
                    BatterySaverPolicy.SUGGEST_COOLDOWN_MS
            )
        )
        assertTrue(afterCooldown.suggestEnable)
    }

    @Test fun batterySaverFrameThrottle() {
        val saver = BatterySaverPolicy.policy(
            BatterySaverPolicy.Input(true, false, 50, false)
        )
        assertEquals(
            33L, BatterySaverPolicy.frameIntervalMs(30)
        )
        assertFalse(
            BatterySaverPolicy.shouldDrawFrame(
                saver, lastFrameAtMs = 1000, nowMs = 1016
            )
        )
        assertTrue(
            BatterySaverPolicy.shouldDrawFrame(
                saver, lastFrameAtMs = 1000, nowMs = 1033
            )
        )
        val normal = BatterySaverPolicy.policy(
            BatterySaverPolicy.Input(false, false, 50, false)
        )
        assertTrue(
            BatterySaverPolicy.shouldDrawFrame(
                normal, lastFrameAtMs = 1000, nowMs = 1001
            )
        )
    }
}

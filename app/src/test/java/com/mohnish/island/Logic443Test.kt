package com.mohnish.island

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class Logic443Test {
    @Test fun disclaimerShowsOnceAndCancelStaysOff() {
        assertEquals(
            PaymentDisclaimerLogic.Action.SHOW_DISCLAIMER,
            PaymentDisclaimerLogic.onToggle(true, false, false))
        // Toggle spam while showing is ignored (flicker bug).
        assertEquals(
            PaymentDisclaimerLogic.Action.NONE,
            PaymentDisclaimerLogic.onToggle(true, false, true))
        assertEquals(
            PaymentDisclaimerLogic.Action.NONE,
            PaymentDisclaimerLogic.onToggle(false, false, true))
        assertEquals(
            PaymentDisclaimerLogic.Action.TURN_OFF,
            PaymentDisclaimerLogic.onToggle(false, true, false))
        assertEquals(
            PaymentDisclaimerLogic.Action.NONE,
            PaymentDisclaimerLogic.onToggle(true, true, false))
    }

    @Test fun navPipParseRealData() {
        val d = NavPipDataLogic.parse(listOf(
            "200 m", "Turn right onto MG Road",
            "6 min · 4.9 km · Arrive 12:12"))
        assertTrue(d.hasData)
        assertEquals("200 m", d.distanceText)
        assertEquals("RIGHT", d.maneuver)
        assertTrue(d.instruction.contains("Turn right"))
        assertTrue(d.etaLine.contains("6 min"))
    }

    @Test fun navPipParseEmptyIsPresenceOnly() {
        val d = NavPipDataLogic.parse(emptyList())
        assertFalse(d.hasData)
        assertEquals("Navigation on", d.title)
        val d2 = NavPipDataLogic.parse(listOf("Maps"))
        assertFalse(d2.hasData)
    }

    @Test fun navPipManeuvers() {
        assertEquals("LEFT",
            NavPipDataLogic.maneuverOf("Turn left"))
        assertEquals("ROUNDABOUT",
            NavPipDataLogic.maneuverOf("At the roundabout"))
        assertEquals("STRAIGHT",
            NavPipDataLogic.maneuverOf("Continue straight"))
    }

    @Test fun perAppGate() {
        fun hidden(pkg: String = "com.game", apps: Set<String> = emptySet(),
                   fs: Boolean = false, isFs: Boolean = false,
                   game: Boolean = false, dnd: Boolean = false,
                   dndOn: Boolean = false, call: Boolean = false) =
            PerAppGateLogic.hidden(pkg, "com.mohnish.island", apps,
                fs, isFs, game, dnd, dndOn, call)
        assertTrue(hidden(apps = setOf("com.game")))
        assertTrue(hidden(fs = true, isFs = true))
        // "Hide in fullscreen & games" opt-in: a detected
        // game hides even when not immersive; with the
        // toggle off a game never hides by category.
        assertTrue(hidden(fs = true, game = true))
        assertFalse(hidden(fs = false, game = true))
        assertFalse(hidden(fs = true, game = true, call = true))
        // Call card exempt from hidden-app rule too.
        assertFalse(hidden(apps = setOf("com.game"),
            call = true))
        assertTrue(hidden(dnd = true, dndOn = true))
        assertFalse(hidden(dnd = true, dndOn = true, call = true))
        assertFalse(hidden(pkg = "com.mohnish.island",
            apps = setOf("com.mohnish.island")))
        assertFalse(hidden())
    }

    @Test fun cutoutDetect() {
        assertEquals("left",
            CutoutPresetLogic.detect(0.02f, 0.10f).key)
        assertEquals("centre",
            CutoutPresetLogic.detect(0.46f, 0.54f).key)
        assertEquals("wide",
            CutoutPresetLogic.detect(0.30f, 0.70f).key)
        assertEquals("right",
            CutoutPresetLogic.detect(0.90f, 0.98f).key)
        assertEquals("none",
            CutoutPresetLogic.detect(null, null).key)
    }

    @Test fun backupRoundTripNoSecrets() {
        val encoded = BackupLogic.encode(mapOf(
            "master_enabled" to true,
            "animation_preset" to "Snappy",
            "hidden_apps" to setOf("com.a", "com.b"),
            "notification_auto_hide_duration" to 5,
            "calibration_portrait_horizontal" to 2.5f,
            "some_secret_key" to "nope",
            "revival_task_removed_ms" to 123L
        ))
        assertFalse(encoded.contains("nope"))
        assertFalse(encoded.contains("revival"))
        val decoded = BackupLogic.decode(encoded)!!
        assertEquals(true, decoded["master_enabled"])
        assertEquals("Snappy", decoded["animation_preset"])
        assertEquals(setOf("com.a", "com.b"), decoded["hidden_apps"])
        assertEquals(5, decoded["notification_auto_hide_duration"])
        assertEquals(2.5f,
            decoded["calibration_portrait_horizontal"])
        assertNull(BackupLogic.decode("hello"))
    }

    @Test fun toolboxAndCountdown() {
        // Remove-all stays empty (Prefs defaults only unset).
        assertEquals(emptyList<String>(),
            ToolboxLogic.parse(""))
        assertEquals(listOf("b", "a", "c"),
            ToolboxLogic.moved(listOf("a", "b", "c"), "b", -1))
        assertEquals("62 days", CountdownLogic.remainingLabel(
            62L * 24 * 3600_000L, 0L))
        assertEquals("Now", CountdownLogic.remainingLabel(0L, 1L))
        assertEquals("Scan code",
            ToolboxLogic.label("qr") { it })
    }

    @Test fun permissionSummary() {
        val ok = PermissionHealthLogic.Item(
            "a", "A", PermissionHealthLogic.State.OK)
        val fix = PermissionHealthLogic.Item(
            "b", "B", PermissionHealthLogic.State.FIX)
        assertEquals("All good",
            PermissionHealthLogic.summary(listOf(ok)))
        assertEquals("1 to fix",
            PermissionHealthLogic.summary(listOf(ok, fix)))
        assertTrue(PermissionHealthLogic.restrictedHint(34)
            .contains("restricted"))
        assertEquals("", PermissionHealthLogic.restrictedHint(32))
    }

    @Test fun navBrowseTextInventsNothing() {
        // Place page: hours, place distance, rating.
        val place = NavPipDataLogic.parse(listOf(
            "Cafe Aroma", "4.5 ★ (1,204) · Cafe",
            "Open · Closes 10:00 pm", "2.3 km away"))
        assertFalse(place.hasData)
        assertEquals("UNKNOWN", place.maneuver)
        // Browse list with drive time alone.
        val browse = NavPipDataLogic.parse(listOf(
            "Restaurants nearby", "10 min drive",
            "Directions", "Save"))
        assertFalse(browse.hasData)
        // Bare clock is not an ETA.
        val hours = NavPipDataLogic.parse(listOf(
            "Turn left onto MG Road", "Closes 9:30 pm"))
        assertTrue(hours.etaLine.isBlank())
    }

    @Test fun navEtaNeedsCombinedEvidence() {
        val d = NavPipDataLogic.parse(listOf(
            "200 m", "Turn right onto MG Road",
            "6 min · 4.9 km · Arrive 12:12"))
        assertEquals("6 min · 4.9 km · Arrive 12:12", d.etaLine)
        // Standalone distance, no manoeuvre: nothing.
        assertFalse(NavPipDataLogic.parse(
            listOf("500 m")).hasData)
        // Rerouting is real nav evidence.
        assertEquals("REROUTING", NavPipDataLogic.parse(
            listOf("Rerouting…")).phase)
    }

    @Test fun immersiveNeedsBarsHidden() {
        // Edge-to-edge: full bounds, status bar visible.
        assertFalse(PerAppGateLogic.immersive(
            fullBounds = true, statusBarVisible = true,
            statusBarSeen = true))
        // True immersive.
        assertTrue(PerAppGateLogic.immersive(
            fullBounds = true, statusBarVisible = false,
            statusBarSeen = true))
        // Never seen the status bar: unknown, not hidden.
        assertFalse(PerAppGateLogic.immersive(
            fullBounds = true, statusBarVisible = false,
            statusBarSeen = false))
        assertFalse(PerAppGateLogic.immersive(
            fullBounds = false, statusBarVisible = false,
            statusBarSeen = true))
    }

    @Test fun backupAllowlistAndVersion() {
        val encoded = BackupLogic.encode(mapOf(
            "master_enabled" to true,
            "bluetooth_excluded_device_names" to
                setOf("My Buds"),
            "bluetooth_excluded_device_addresses" to
                setOf("AA:BB"),
            "selected_widget_id" to 7,
            "torch_route" to "SHELL",
            "app_tap_com.whatsapp" to "open",
            "app_tap_com.bad" to "explode",
            "evil_key" to "x"
        ))
        assertFalse(encoded.contains("My Buds"))
        assertFalse(encoded.contains("AA:BB"))
        assertFalse(encoded.contains("selected_widget"))
        assertFalse(encoded.contains("torch_route"))
        assertFalse(encoded.contains("evil"))
        val decoded = BackupLogic.decode(encoded)!!
        // Dotted per-app tap keys round-trip; bad value dropped.
        assertEquals("open", decoded["app_tap_com.whatsapp"])
        assertFalse(decoded.containsKey("app_tap_com.bad"))
        // Future version rejected.
        assertNull(BackupLogic.decode(
            encoded.replace("\"version\":2", "\"version\":99")))
        // Wrong app marker rejected.
        assertNull(BackupLogic.decode(
            encoded.replace(
                "mohnish-island-backup", "other-app")))
        // Oversize rejected.
        assertNull(BackupLogic.decode(
            encoded + " ".repeat(BackupLogic.MAX_BYTES)))
        // Type poisoning dropped, good keys kept.
        val poisoned = BackupLogic.decode(
            "{\"app\":\"mohnish-island-backup\"," +
            "\"version\":1,\"settings\":{" +
            "\"master_enabled\":\"yes\"," +
            "\"animation_preset\":\"Snappy\"}}")!!
        assertFalse(poisoned.containsKey("master_enabled"))
        assertEquals("Snappy", poisoned["animation_preset"])
    }

    @Test fun permissionOptionalChip() {
        assertEquals("Optional", PermissionHealthLogic.chipText(
            PermissionHealthLogic.State.OFF))
        assertEquals("Fix ›", PermissionHealthLogic.chipText(
            PermissionHealthLogic.State.FIX))
        // Optional-off does not count as to-fix.
        val items = listOf(
            PermissionHealthLogic.Item(
                "overlay", "Show over apps",
                PermissionHealthLogic.State.OFF),
            PermissionHealthLogic.Item(
                "battery", "Battery",
                PermissionHealthLogic.State.OFF))
        assertEquals("All good",
            PermissionHealthLogic.summary(items))
    }
}

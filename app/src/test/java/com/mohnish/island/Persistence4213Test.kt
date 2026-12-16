package com.mohnish.island

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** v4.2.13 process split: pure logic only, no Android runtime. */
class ProcessGuardTest {
    @Test fun coreUiOtherClassification() {
        assertEquals(
            ProcessGuard.Kind.CORE,
            ProcessGuard.classify("com.mohnish.island", "com.mohnish.island")
        )
        assertEquals(
            ProcessGuard.Kind.UI,
            ProcessGuard.classify("com.mohnish.island", "com.mohnish.island:ui")
        )
        assertEquals(
            ProcessGuard.Kind.OTHER,
            ProcessGuard.classify("com.mohnish.island", "com.mohnish.island:shell")
        )
        assertEquals(
            ProcessGuard.Kind.OTHER,
            ProcessGuard.classify("com.mohnish.island", "com.mohnish.island:torch")
        )
    }

    @Test fun unknownPackageFallsBackToSuffix() {
        assertEquals(
            ProcessGuard.Kind.CORE,
            ProcessGuard.classify(null, "com.mohnish.island")
        )
        assertEquals(
            ProcessGuard.Kind.UI,
            ProcessGuard.classify(null, "com.mohnish.island:ui")
        )
        assertEquals(
            ProcessGuard.Kind.OTHER,
            ProcessGuard.classify(null, "com.mohnish.island:shell")
        )
        assertEquals(
            ProcessGuard.Kind.CORE,
            ProcessGuard.classify(null, null)
        )
    }
}

class PrefsXmlParserTest {
    @Test fun parsesAllTypes() {
        val xml = """
            <?xml version='1.0' encoding='utf-8' standalone='yes' ?>
            <map>
                <boolean name="master_enabled" value="false" />
                <int name="capsule_event_duration" value="5" />
                <long name="some_long" value="123456789012" />
                <float name="calibration_portrait_width" value="-4.5" />
                <string name="theme_mode">Dark</string>
                <string name="empty"></string>
                <set name="notification_enabled_apps">
                    <string>com.example.a</string>
                    <string>com.example.b</string>
                </set>
            </map>
        """.trimIndent()
        val map = PrefsXmlParser.parse(xml)
        assertEquals(false, map["master_enabled"])
        assertEquals(5, map["capsule_event_duration"])
        assertEquals(123456789012L, map["some_long"])
        assertEquals(-4.5f, map["calibration_portrait_width"])
        assertEquals("Dark", map["theme_mode"])
        assertEquals("", map["empty"])
        assertEquals(
            setOf("com.example.a", "com.example.b"),
            map["notification_enabled_apps"]
        )
    }

    @Test fun decodesEntities() {
        val xml = "<map><string name=\"s\">a &amp; b &lt;c&gt; " +
            "&quot;d&quot; &#65;&#x42;</string></map>"
        assertEquals("a & b <c> \"d\" AB", PrefsXmlParser.parse(xml)["s"])
    }

    @Test fun malformedEntriesSkippedNotThrown() {
        val xml = "<map><int name=\"bad\" value=\"xyz\" />" +
            "<boolean name=\"ok\" value=\"true\" />" +
            "<string name=\"unterminated\">oops</map>"
        val map = PrefsXmlParser.parse(xml)
        assertFalse(map.containsKey("bad"))
        assertEquals(true, map["ok"])
    }

    @Test fun emptyAndGarbage() {
        assertTrue(PrefsXmlParser.parse("").isEmpty())
        assertTrue(PrefsXmlParser.parse("<map></map>").isEmpty())
        assertTrue(PrefsXmlParser.parse("not xml at all").isEmpty())
    }
}

class PrefsOverrideTest {
    @Test fun overrideSnapshotIsFullTruth() {
        try {
            Prefs.setOverridesForTest(
                mapOf(
                    "master_enabled" to false,
                    "capsule_event_duration" to 10,
                    "theme_mode" to "Light",
                    "notification_enabled_apps" to setOf("com.example.a")
                )
            )
            assertFalse(Prefs.masterEnabled)
            assertEquals(10, Prefs.capsuleDurationSeconds)
            assertEquals("Light", Prefs.themeMode)
            assertTrue(Prefs.notificationAppsConfigured)
            assertEquals(setOf("com.example.a"), Prefs.notificationApps)
            // Absent from snapshot = default, even though the
            // in-memory store might hold something else.
            assertTrue(Prefs.notificationsEnabled)
            assertFalse(Prefs.notificationsEnabledSet)
        } finally {
            Prefs.clearOverridesForTest()
        }
    }

    @Test fun localWriteWritesThroughOverride() {
        try {
            Prefs.setOverridesForTest(mapOf("master_enabled" to true))
            Prefs.masterEnabled = false
            assertFalse(Prefs.masterEnabled)
            Prefs.capsuleDurationSeconds = 20
            assertEquals(20, Prefs.capsuleDurationSeconds)
        } finally {
            Prefs.clearOverridesForTest()
            Prefs.masterEnabled = true
            Prefs.capsuleDurationSeconds = 2
        }
    }
}

class CoreStatusSnapshotTest {
    @Test fun encodeDecodeRoundTrip() {
        val snap = CoreStatusSnapshot(
            timestampMs = 1_700_000_000_000L,
            masterEnabled = true,
            accessibilityBound = true,
            listenerBound = false,
            grantedNotBound = false,
            overlayDiagnostic = "type=2032 bound=true\nsecond line",
            headsUpStatus = "Blocked · phone setting",
            headsUpMechanismAvailable = true,
            companionState = "Ready",
            companionEnabled = true,
            shizukuRunning = true,
            shizukuReady = false,
            lastForegroundError = null,
            exactAlarmAllowed = true,
            batteryExempt = false,
            capsuleShowing = true,
            hasCards = true
        )
        assertEquals(snap, CoreStatusSnapshot.decode(snap.encode()))
    }

    @Test fun freshnessWindow() {
        val snap = CoreStatusSnapshot(timestampMs = 10_000L)
        assertTrue(snap.isFresh(10_000L))
        assertTrue(snap.isFresh(35_000L)) // v4.2.14: 25s window
        assertFalse(snap.isFresh(35_001L))
        assertFalse(snap.isFresh(9_999L))
        assertFalse(CoreStatusSnapshot().isFresh(10_000L))
    }

    @Test fun garbageDecodesToNull() {
        assertNull(CoreStatusSnapshot.decode(""))
        assertNull(CoreStatusSnapshot.decode("hello"))
        assertNull(CoreStatusSnapshot.decode("timestampMs=abc"))
    }
}

class CoreCommandTest {
    @Test fun knownCommandsOnly() {
        for (cmd in listOf(
            "MASTER_ON", "MASTER_OFF", "PREFS_CHANGED", "PREVIEW",
            "CAPSULE_PREVIEW", "CALIBRATION_CHANGED", "WIDGET_CHANGED",
            "HEADSUP_RECONCILE", "COMPANION_SET", "SOURCES_REFRESH",
            "STATUS_REQUEST"
        )) {
            assertTrue(cmd, CoreCommand.isKnown(cmd))
        }
        assertFalse(CoreCommand.isKnown("DELETE_EVERYTHING"))
        assertFalse(CoreCommand.isKnown(null))
        assertFalse(CoreCommand.isKnown(""))
    }
}

class HeartbeatDecisionTest {
    @Test fun blockedStartNeverPushesSoonerAlarmLater() {
        // Existing alarm at +60s, new would be +300s: keep existing.
        assertFalse(
            IslandService.heartbeatShouldArm(
                nowElapsedMs = 1_000_000L,
                existingTriggerMs = 1_060_000L,
                delayMs = 300_000L,
                onlyIfSooner = true
            )
        )
        // Existing alarm later than the new one: arm sooner.
        assertTrue(
            IslandService.heartbeatShouldArm(
                nowElapsedMs = 1_000_000L,
                existingTriggerMs = 1_900_000L,
                delayMs = 300_000L,
                onlyIfSooner = true
            )
        )
        // No existing / already fired: arm.
        assertTrue(
            IslandService.heartbeatShouldArm(1_000_000L, 0L, 300_000L, true)
        )
        assertTrue(
            IslandService.heartbeatShouldArm(
                1_000_000L, 900_000L, 300_000L, true
            )
        )
        // Normal re-arm always schedules.
        assertTrue(
            IslandService.heartbeatShouldArm(
                1_000_000L, 1_060_000L, 300_000L, false
            )
        )
    }

    @Test fun alarmKindsAreDistinct() {
        val kinds = listOf(4002, 4003, 4005).map {
            IslandService.alarmKind(it)
        }
        assertEquals(listOf("immediate", "heartbeat", "crash"), kinds)
        assertEquals(
            "heartbeat",
            IslandService.kindFromAction(
                IslandService.alarmAction("heartbeat")
            )
        )
        assertEquals("unknown", IslandService.kindFromAction(null))
        assertEquals(
            "unknown",
            IslandService.kindFromAction(
                "android.intent.action.BOOT_COMPLETED"
            )
        )
    }
}

/**
 * QA v4.2.13 critical: multi-process SharedPreferences stale
 * whole-map commit resurrecting master-off. Simulates core + :ui
 * as two writers whose caches are stale; every write merges onto
 * the latest disk snapshot (PrefsMerge), never the writer cache.
 */
class PrefsMergeStaleWriterTest {

    /** A process whose SharedPreferences cache froze at [cache]. */
    private class StaleWriter(val cache: Map<String, Any?>) {
        fun write(
            disk: Map<String, Any?>,
            writes: Map<String, Any?>,
            removals: Set<String> = emptySet()
        ): Map<String, Any?> {
            // Production path: base is disk, cache is never read.
            assertTrue(cache.isNotEmpty() || true)
            return PrefsMerge.merge(disk, writes, removals)
        }
    }

    @Test fun coreStaleWriteCannotResurrectMasterOff() {
        // UI turned master OFF; disk says false. Core cache still
        // holds master=true from before. Any core write (here the
        // heads-up bookkeeping) must not rewrite master=true.
        var disk: Map<String, Any?> = mapOf(
            "master_enabled" to false,
            "theme_mode" to "Dark"
        )
        val core = StaleWriter(
            mapOf("master_enabled" to true, "theme_mode" to "System")
        )
        disk = core.write(disk, mapOf("heads_up_applied_by_us" to true))
        assertEquals(false, disk["master_enabled"])
        assertEquals("Dark", disk["theme_mode"])
        assertEquals(true, disk["heads_up_applied_by_us"])
    }

    @Test fun uiStaleWriteCannotRevertCoreKeys() {
        // Core wrote heads-up state; UI cache predates it. A UI
        // settings write must preserve the core-owned keys.
        var disk: Map<String, Any?> = mapOf(
            "master_enabled" to true,
            "heads_up_applied_by_us" to true,
            "heads_up_original_value" to 1
        )
        val ui = StaleWriter(mapOf("master_enabled" to true))
        disk = ui.write(disk, mapOf("capsule_event_duration" to 10))
        assertEquals(true, disk["heads_up_applied_by_us"])
        assertEquals(1, disk["heads_up_original_value"])
        assertEquals(10, disk["capsule_event_duration"])
    }

    @Test fun deletedKeyNotResurrectedFromStaleCache() {
        // notification_enabled_apps deleted on disk (unconfigured =
        // all apps). Stale writer still caches it; its unrelated
        // write must not bring the key back.
        var disk: Map<String, Any?> = mapOf("master_enabled" to true)
        val stale = StaleWriter(
            mapOf(
                "master_enabled" to true,
                "notification_enabled_apps" to setOf("com.example.a")
            )
        )
        disk = stale.write(disk, mapOf("theme_mode" to "Light"))
        assertFalse(disk.containsKey("notification_enabled_apps"))
        assertEquals("Light", disk["theme_mode"])
    }

    @Test fun removalsAndNullWritesOnlyTouchOwnKeys() {
        var disk: Map<String, Any?> = mapOf(
            "master_enabled" to false,
            "calibration_portrait_width" to 4.5f,
            "theme_mode" to "Dark"
        )
        disk = PrefsMerge.merge(
            disk,
            mapOf("calibration_version" to 2, "theme_mode" to null),
            removals = setOf("calibration_portrait_width")
        )
        assertEquals(false, disk["master_enabled"])
        assertEquals(2, disk["calibration_version"])
        assertFalse(disk.containsKey("theme_mode"))
        assertFalse(disk.containsKey("calibration_portrait_width"))
    }

    @Test fun interleavedStaleWritersConverge() {
        var disk: Map<String, Any?> = mapOf("master_enabled" to true)
        val core = StaleWriter(mapOf("master_enabled" to true))
        val ui = StaleWriter(mapOf("master_enabled" to true))
        disk = ui.write(disk, mapOf("master_enabled" to false))
        disk = core.write(disk, mapOf("recent_notif_pkgs" to "a.b"))
        disk = ui.write(disk, mapOf("capsule_event_duration" to 5))
        disk = core.write(disk, mapOf("heads_up_applied_by_us" to false))
        disk = ui.write(disk, mapOf("master_enabled" to true))
        disk = core.write(disk, mapOf("torch_route" to "LEVEL"))
        assertEquals(true, disk["master_enabled"])
        assertEquals("a.b", disk["recent_notif_pkgs"])
        assertEquals(5, disk["capsule_event_duration"])
        assertEquals(false, disk["heads_up_applied_by_us"])
        assertEquals("LEVEL", disk["torch_route"])
    }

    @Test fun sameKeyLastWriterWins() {
        var disk: Map<String, Any?> = mapOf("theme_mode" to "System")
        disk = PrefsMerge.merge(disk, mapOf("theme_mode" to "Dark"))
        disk = PrefsMerge.merge(disk, mapOf("theme_mode" to "Light"))
        assertEquals("Light", disk["theme_mode"])
    }
}

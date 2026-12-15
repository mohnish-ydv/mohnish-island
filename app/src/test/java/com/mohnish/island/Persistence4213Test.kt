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
        assertTrue(snap.isFresh(25_000L))
        assertFalse(snap.isFresh(25_001L))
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

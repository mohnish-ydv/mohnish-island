package com.mohnish.island

import android.content.SharedPreferences
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * v446 fix part A: safe-mode flag persistence, launch-marker
 * loop breaker, crash-handler decision, and type-safe Prefs
 * getters/setters. Corrupt-type values are written straight
 * into the underlying store, the way a legacy key or a
 * restored old backup would leave them.
 */
@RunWith(org.robolectric.RobolectricTestRunner::class)
@Config(sdk = [35])
class SafeModePrefsTest {

    private lateinit var store: SharedPreferences

    @Before
    fun setUp() {
        val app = RuntimeEnvironment.getApplication()
        Prefs.init(app)
        // Prefs binds once per process; under Robolectric each
        // test method gets a fresh Application/filesystem but
        // the Prefs singleton keeps the first store. Assert
        // against the store Prefs actually bound (Prefs.raw),
        // writing corrupt types straight into it.
        store = Prefs.raw
        clean()
    }

    @After
    fun tearDown() = clean()

    private fun clean() {
        store.edit()
            .remove("safe_mode_v445")
            .remove("launch_marker_at_ms")
            .remove("launch_marker_count")
            .remove("otp_enabled")
            .remove("otp_mode")
            .remove("capsule_event_duration")
            .remove("a11y_guidance_at_ms")
            .remove("flashlight_brightness")
            .remove("hidden_apps")
            .remove("notification_enabled_apps")
            .remove("calibration_portrait_width")
            .remove("calibration_portrait_enabled")
            .commit()
    }

    // ---- LaunchLoopLogic (pure) ----

    @Test
    fun firstLaunchNeverSafe() {
        val d = LaunchLoopLogic.evaluate(0L, 0, 1_000_000L)
        assertEquals(1, d.count)
        assertFalse(d.enterSafe)
    }

    @Test
    fun secondLaunchWithin60sEntersSafe() {
        val d = LaunchLoopLogic.evaluate(1_000_000L, 1, 1_030_000L)
        assertEquals(2, d.count)
        assertTrue(d.enterSafe)
    }

    @Test
    fun launchAfterWindowResets() {
        val d = LaunchLoopLogic.evaluate(1_000_000L, 5, 1_060_001L)
        assertEquals(1, d.count)
        assertFalse(d.enterSafe)
    }

    @Test
    fun clockBackwardsResetsInsteadOfSafeLock() {
        val d = LaunchLoopLogic.evaluate(2_000_000L, 3, 1_000_000L)
        assertEquals(1, d.count)
        assertFalse(d.enterSafe)
    }

    // ---- CrashGuardLogic (pure) ----

    @Test
    fun onlyFirstMainThreadCrashRelaunches() {
        assertEquals(
            CrashGuardLogic.Action.RELAUNCH_SAFE_SCREEN,
            CrashGuardLogic.decide(wasSafe = false, isMainThread = true)
        )
        assertEquals(
            CrashGuardLogic.Action.DELEGATE,
            CrashGuardLogic.decide(wasSafe = false, isMainThread = false)
        )
        assertEquals(
            CrashGuardLogic.Action.DELEGATE,
            CrashGuardLogic.decide(wasSafe = true, isMainThread = true)
        )
        assertEquals(
            CrashGuardLogic.Action.DELEGATE,
            CrashGuardLogic.decide(wasSafe = true, isMainThread = false)
        )
    }

    // ---- Safe flag + marker persistence ----

    @Test
    fun safeModeSetterCommitsSynchronously() {
        Prefs.safeMode = true
        // Visible in the underlying store immediately: commit,
        // not a queued apply() the kill could drop.
        assertTrue(store.getBoolean("safe_mode_v445", false))
        Prefs.safeMode = false
        assertFalse(store.getBoolean("safe_mode_v445", true))
    }

    @Test
    fun rapidRelaunchEntersSafeAndTryAgainClearsAll() {
        val t0 = 5_000_000L
        assertFalse(Prefs.recordLaunchAttempt(t0))
        assertFalse(Prefs.safeMode)
        // Process died young; relaunched 5s later.
        assertTrue(Prefs.recordLaunchAttempt(t0 + 5_000L))
        assertTrue(Prefs.safeMode)
        assertTrue(store.getBoolean("safe_mode_v445", false))
        // "Try again" clears safe + marker in one commit.
        Prefs.clearSafeModeAndLaunchMarker()
        assertFalse(Prefs.safeMode)
        assertFalse(store.contains("launch_marker_at_ms"))
        assertFalse(store.contains("launch_marker_count"))
        // And the retry launch is a fresh first launch.
        assertFalse(Prefs.recordLaunchAttempt(t0 + 6_000L))
        assertFalse(Prefs.safeMode)
    }

    @Test
    fun healthyClearStopsCounting() {
        val t0 = 6_000_000L
        assertFalse(Prefs.recordLaunchAttempt(t0))
        Prefs.clearLaunchMarker()
        assertFalse(Prefs.recordLaunchAttempt(t0 + 5_000L))
        assertFalse(Prefs.safeMode)
    }

    @Test
    fun crashCommitSetsSafeAndMarkerAtomically() {
        Prefs.commitSafeModeFromCrash(7_000_000L)
        assertTrue(store.getBoolean("safe_mode_v445", false))
        assertEquals(
            7_000_000L, store.getLong("launch_marker_at_ms", 0L)
        )
        assertTrue(Prefs.safeMode)
    }

    // ---- Type-safe getters ----

    @Test
    fun corruptTypesReturnDefaultsNeverThrow() {
        store.edit()
            .putString("otp_enabled", "yes")
            .putInt("otp_mode", 7)
            .putString("capsule_event_duration", "two")
            .putString("a11y_guidance_at_ms", "soon")
            .putString("flashlight_brightness", "bright")
            .putString("hidden_apps", "com.example")
            .putInt("notification_enabled_apps", 3)
            .putString("calibration_portrait_width", "wide")
            .putString("calibration_portrait_enabled", "on")
            .putString("safe_mode_v445", "true")
            .commit()
        assertTrue(Prefs.otpEnabled)               // default true
        assertEquals("Expanded", Prefs.otpMode)
        assertEquals(2, Prefs.capsuleDurationSeconds)
        assertEquals(0L, Prefs.a11yGuidanceAtMs)
        assertEquals(1f, Prefs.flashlightBrightness, 0f)
        assertTrue(Prefs.hiddenApps.isEmpty())
        assertTrue(Prefs.notificationApps.isEmpty())
        val cal = Prefs.calibration("portrait")
        assertEquals(0f, cal.width, 0f)
        assertTrue(cal.enabled)
        // Wrong-type safe flag reads as not-safe (a real
        // Boolean true is the only way in); an unreadable
        // store is the fail-closed case, covered by the
        // getter's catch.
        assertFalse(Prefs.safeMode)
    }

    @Test
    fun numericTypesCoerceSoSettingsSurvive() {
        // Stored as Int where Long/Float are read (and the
        // reverse): the setting is kept, not reset.
        store.edit()
            .putInt("a11y_guidance_at_ms", 42)
            .putInt("flashlight_brightness", 1)
            .putLong("capsule_event_duration", 10L)
            .commit()
        assertEquals(42L, Prefs.a11yGuidanceAtMs)
        assertEquals(1f, Prefs.flashlightBrightness, 0f)
        assertEquals(10, Prefs.capsuleDurationSeconds)
    }

    @Test
    fun settersRoundTripThroughSafeWrapper() {
        Prefs.otpEnabled = false
        assertFalse(Prefs.otpEnabled)
        Prefs.hiddenApps = setOf("com.example.a", "com.example.b")
        assertEquals(
            setOf("com.example.a", "com.example.b"), Prefs.hiddenApps
        )
        Prefs.capsuleDurationSeconds = 10
        assertEquals(10, Prefs.capsuleDurationSeconds)
        // Raw facade (IslandService revival count etc.) is
        // type-safe too.
        store.edit().putString("capsule_event_duration", "x").commit()
        assertEquals(2, Prefs.raw.getInt("capsule_event_duration", 2))
    }
}

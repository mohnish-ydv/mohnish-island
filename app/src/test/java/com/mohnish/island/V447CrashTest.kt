package com.mohnish.island

import android.content.Context
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLooper
import java.util.concurrent.TimeUnit

/**
 * v4.2.47: Home rendered ~1s then crash back to safe mode.
 * Audits found no deterministic throw; the unguarded delayed
 * permission-warning step and raw typed stores were the
 * timing-matched vehicles. These tests pin the guards and
 * the structure-only crash record.
 */
@RunWith(org.robolectric.RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h800dp-xxhdpi")
class V447CrashTest {

    @Test
    fun crashRecordHasClassAndFramesNeverMessage() {
        val secret = "private-message-content-12345"
        val e = IllegalStateException(secret)
        val out = CrashRecordLogic.format(e, "main", 42L)
        assertTrue(out.contains("IllegalStateException"))
        assertTrue(out.contains("thread=main"))
        assertTrue(out.contains("at "))
        assertFalse(out.contains(secret))
    }

    @Test
    fun corruptRawStoresDoNotThrow() {
        val app = RuntimeEnvironment.getApplication()
        app.getSharedPreferences(
            "mohnish_island_suppression", Context.MODE_PRIVATE
        ).edit()
            .putInt("records_v2", 7)
            .putString("epoch_charging", "x")
            .putString("last_plug_type", "y")
            .commit()
        app.getSharedPreferences(
            "mohnish_island_seen", Context.MODE_PRIVATE
        ).edit().putInt("seen_v1", 9).commit()
        app.getSharedPreferences(
            "perm_warning", Context.MODE_PRIVATE
        ).edit()
            .putInt("last_toast_key", 3)
            .putString("last_toast_at_ms", "soon")
            .commit()
        SuppressionStore.init(app)
        SeenStore.init(app)
        assertEquals(0, SuppressionStore.epoch("charging"))
        assertEquals(0, SuppressionStore.lastPlugType())
        assertTrue(SuppressionStore.records().isEmpty())
        assertEquals(0, SeenStore.count())
    }

    @Test
    fun homeSurvivesDelayedRecheckWindow() {
        val app = RuntimeEnvironment.getApplication()
        app.getSharedPreferences(
            "expressive_island_preferences", Context.MODE_PRIVATE
        ).edit()
            .putBoolean("setup_complete", true)
            .putBoolean("master_enabled", true)
            .putBoolean("safe_mode_v445", false)
            .commit()
        val controller = Robolectric.buildActivity(
            MainActivity::class.java
        ).setup()
        // Advance through the 600/1500/3000/5000ms rechecks.
        ShadowLooper.idleMainLooper(6, TimeUnit.SECONDS)
        assertFalse(controller.get().isFinishing)
        controller.destroy()
    }
}

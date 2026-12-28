package com.mohnish.island

import android.content.Context
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLooper

/**
 * Launch regression (v4.2.45): v4.2.44 crashed on open on the
 * owner's phone while 817 logic tests + 41 goldens passed,
 * because nothing ever launched MainActivity/Application or
 * composed SettingsRoot. These tests do exactly that.
 */
@RunWith(org.robolectric.RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h800dp-xxhdpi")
class LaunchTest {

    @Test
    fun mainActivityLaunchesAndResumes() {
        val controller = Robolectric.buildActivity(
            MainActivity::class.java
        ).setup()
        ShadowLooper.idleMainLooper()
        assertFalse(controller.get().isFinishing)
        controller.pause().resume()
        ShadowLooper.idleMainLooper()
        assertFalse(controller.get().isFinishing)
        controller.destroy()
    }

    @Test
    fun launchSurvivesCorruptPrefTypes() {
        // Upgrade-with-data crash class: a stored value whose
        // type no longer matches the reader throws
        // ClassCastException during first composition. The app
        // must degrade, never crash-loop on open.
        val app = RuntimeEnvironment.getApplication()
        app.getSharedPreferences(
            "expressive_island_preferences", Context.MODE_PRIVATE
        ).edit()
            .putString("setup_complete", "yes")
            .putString("master_enabled", "on")
            .putInt("theme_mode", 7)
            .putString("pure_black", "true")
            .putString("telegram_popup_shown", "shown")
            .commit()
        val controller = Robolectric.buildActivity(
            MainActivity::class.java
        ).setup()
        ShadowLooper.idleMainLooper()
        assertFalse(controller.get().isFinishing)
        controller.destroy()
    }
}

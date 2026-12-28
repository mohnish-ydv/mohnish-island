package com.mohnish.island

import android.app.Application
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.hasStateDescription
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.performClick
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * GitHub#7: toggle switches on Features (SupportedAppsPage)
 * and Quick alerts (CapsulePage) snapped back visually.
 * Prefs flipped, but the LazyColumn item never recomposed
 * (tick was read only in the page composable), so the
 * controlled switch kept the stale checked value and its
 * honesty snapback returned the thumb.
 *
 * The switch semantics stateDescription ("On"/"Off") is
 * driven by that same checked value, so asserting it after
 * a click — past the 700ms snapback delay — is asserting
 * the visual state the user sees.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(
    sdk = [35],
    qualifiers = "w360dp-h800dp-xxhdpi",
    application = Application::class
)
class SettingsToggleSnapbackTest {

    @get:Rule val composeRule = createComposeRule()

    private fun setPage(content: @Composable () -> Unit) {
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            val palette = SettingsThemeLogic.palette(
                dark = false, pureBlack = false
            )
            CompositionLocalProvider(
                LocalSettingsPalette provides palette
            ) {
                MaterialTheme {
                    Box(
                        Modifier.fillMaxSize()
                            .background(palette.bg)
                    ) { content() }
                }
            }
        }
        composeRule.mainClock.advanceTimeBy(600)
    }

    /** Switch states in composition order: All, then rows. */
    private fun switchStates(): List<String> =
        composeRule.onAllNodes(
            hasStateDescription("On") or
                hasStateDescription("Off"),
            useUnmergedTree = true
        ).fetchSemanticsNodes().map {
            it.config[SemanticsProperties.StateDescription]
        }

    private fun clickSwitch(index: Int) {
        composeRule.onAllNodes(
            hasStateDescription("On") or
                hasStateDescription("Off"),
            useUnmergedTree = true
        )[index].performClick()
        // Past the toggle's 700ms honesty snapback: if
        // checked were stale, the thumb would be back by now.
        composeRule.mainClock.advanceTimeBy(1000)
    }

    @Test
    fun featuresRowToggleStaysFlipped() {
        val savedOrder = Prefs.cardOrder
        val saved = Prefs.INTEGRATIONS.associate {
            it.first to Prefs.integrationEnabled(it.first)
        }
        try {
            Prefs.cardOrder = Prefs.DEFAULT_ORDER
            Prefs.INTEGRATIONS.forEach {
                Prefs.setIntegrationEnabled(it.first, true)
            }
            setPage {
                SupportedAppsPage(refresh = 0, onBack = null)
            }
            // [0] = All live activities, [1] = Music row (v4.2.52:
            // OTP/payment rows moved to Notifications only).
            assertEquals("On", switchStates()[0])
            assertEquals("On", switchStates()[1])

            clickSwitch(1)
            assertFalse(Prefs.integrationEnabled("media"))
            assertEquals("Off", switchStates()[1])
            // All-switch must follow the row down too.
            assertEquals("Off", switchStates()[0])

            clickSwitch(1)
            assertTrue(Prefs.integrationEnabled("media"))
            assertEquals("On", switchStates()[1])
            assertEquals("On", switchStates()[0])
        } finally {
            saved.forEach { (key, value) ->
                Prefs.setIntegrationEnabled(key, value)
            }
            Prefs.cardOrder = savedOrder
        }
    }

    @Test
    fun quickAlertsRowToggleStaysFlipped() {
        val keys = CAPSULE_ROWS.flatMap { it.keys }
        val saved = keys.associateWith {
            Prefs.capsuleEventEnabled(it)
        }
        try {
            keys.forEach { Prefs.setCapsuleEventEnabled(it, true) }
            setPage {
                CapsulePage(
                    refresh = 0, onBack = {}, onBluetooth = {}
                )
            }
            // [0] = All quick alerts, [1] = Low battery row.
            assertEquals("On", switchStates()[0])
            assertEquals("On", switchStates()[1])

            clickSwitch(1)
            assertFalse(
                Prefs.capsuleEventEnabled("event_low_battery")
            )
            assertEquals("Off", switchStates()[1])
            // All-switch must follow the row down too.
            assertEquals("Off", switchStates()[0])

            clickSwitch(1)
            assertTrue(
                Prefs.capsuleEventEnabled("event_low_battery")
            )
            assertEquals("On", switchStates()[1])
            assertEquals("On", switchStates()[0])

            // All-switch must flip every row, and itself.
            clickSwitch(0)
            assertFalse(
                Prefs.capsuleEventEnabled("event_low_battery")
            )
            assertEquals("Off", switchStates()[0])
            assertEquals("Off", switchStates()[1])

            clickSwitch(0)
            assertTrue(
                Prefs.capsuleEventEnabled("event_low_battery")
            )
            assertEquals("On", switchStates()[0])
            assertEquals("On", switchStates()[1])
        } finally {
            saved.forEach { (key, value) ->
                Prefs.setCapsuleEventEnabled(key, value)
            }
        }
    }
}

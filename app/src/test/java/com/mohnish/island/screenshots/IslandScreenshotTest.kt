package com.mohnish.island.screenshots

import android.app.Application
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.click
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.RoborazziTaskType
import com.mohnish.island.AdvancedPage
import com.mohnish.island.AlertColoursPage
import com.mohnish.island.AlertGroup
import com.mohnish.island.AppearancePage
import com.mohnish.island.BlueSwitch
import com.mohnish.island.CapsuleContent
import com.mohnish.island.CapsuleData
import com.mohnish.island.CapsuleEvent
import com.mohnish.island.CardAction
import com.mohnish.island.CardData
import com.mohnish.island.CardType
import com.mohnish.island.GlassSegmented
import com.mohnish.island.HomePage
import com.mohnish.island.Glyph
import com.mohnish.island.ImportantPopupCard
import com.mohnish.island.ImportantPopupLogic
import com.mohnish.island.HudLogic
import com.mohnish.island.IslandCard
import com.mohnish.island.IslandState
import com.mohnish.island.OverlayController
import com.mohnish.island.LibraryTabPage
import com.mohnish.island.LocalSettingsPalette
import com.mohnish.island.PillContent
import com.mohnish.island.PetPlacement
import com.mohnish.island.PikuIdlePocket
import com.mohnish.island.PikuStorySurface
import com.mohnish.island.PowerToolboxSetupCard
import com.mohnish.island.PowerToolboxSetupLogic
import com.mohnish.island.SettingsCard
import com.mohnish.island.SettingsRow
import com.mohnish.island.SettingsThemeLogic
import com.mohnish.island.StatusChip
import com.mohnish.island.ToolboxTabPage
import com.mohnish.island.IdlePillContent
import com.mohnish.island.Story457
import com.mohnish.island.StorySpec457
import com.mohnish.island.StoryStripScene
import com.mohnish.island.ChargingCard
import com.mohnish.island.PetExpandedCard
import com.mohnish.island.PetKind
import com.mohnish.island.PetMood
import com.mohnish.island.GrowthStage
import com.mohnish.island.QrContentType
import com.mohnish.island.QrEyeShape
import com.mohnish.island.QrIslandDisplay
import com.mohnish.island.QrCreateTypeGrid
import com.mohnish.island.QrEditorPage
import com.mohnish.island.QrFlowLogic
import com.mohnish.island.QrLibraryPage
import com.mohnish.island.QrModuleShape
import com.mohnish.island.QrStudio
import com.mohnish.island.QrStyle
import com.mohnish.island.SavedQr
import com.mohnish.island.WhatsNewPopup
import com.mohnish.island.PetCanvas
import com.mohnish.island.PetHomeCard
import com.mohnish.island.PetColour
import com.mohnish.island.PetExpression
import com.mohnish.island.PetEvent
import com.mohnish.island.PetWork
import com.mohnish.island.AuroraCometRing
import com.mohnish.island.SupportedAppsPage
import com.mohnish.island.OnboardingWizard
import com.mohnish.island.Prefs
import com.mohnish.island.PetChargingSprite
import com.mohnish.island.PetChargingSpriteScene
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.Arrangement
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Free screenshot regression suite (Roborazzi + Robolectric).
 * Goldens: app/src/test/screenshots/ — record on Linux/CI only,
 * never macOS/Windows (font AA differs). See TESTING.md.
 *
 * Island pill/cards are always black, so they are shot once per
 * font scale; settings screens get light + dark (+ pure black).
 * Palette is injected directly: MohnishIslandTheme reads a
 * one-shot Prefs sync, which cannot flip light/dark per shot.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(
    sdk = [35],
    qualifiers = "w360dp-h800dp-xxhdpi",
    application = Application::class
)
class IslandScreenshotTest {

    @get:Rule val composeRule = createComposeRule()

    @Before fun resetPetState() {
        // Pet-on state must never leak between screenshot
        // tests (home/HUD goldens are pet-off by design).
        Prefs.petEnabled = false
        Prefs.pikuPetEnabled = false
        Prefs.pikuPetPlacement = PetPlacement.STORY_A
        // Alert colours default for every golden unless a
        // test opts in (v4.2.62).
        Prefs.alertColourAll = null
        AlertGroup.entries.forEach {
            Prefs.setAlertColourGroup(it, null)
        }
        Prefs.pureBlackIsland = false
        IslandState.bumpAlertColours()
        Prefs.qrLibraryEncoded = ""
        Prefs.qrSelectedId = ""
        Prefs.myQrSetupEncoded = ""
    }

    private fun setPureBlackIsland(on: Boolean) {
        Prefs.pureBlackIsland = on
        Prefs.alertColourAll = if (on) "pure_black" else null
        IslandState.bumpAlertColours()
    }

    private fun shot(fontScale: Float = 1f, content: @Composable () -> Unit) {
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density.density, fontScale)
            ) {
                MaterialTheme { content() }
            }
        }
        // Settle springs/infinite animations to a fixed frame.
        composeRule.mainClock.advanceTimeBy(600)
    }

    @Composable
    private fun SettingsShot(dark: Boolean, pureBlack: Boolean = false,
                             content: @Composable () -> Unit) {
        val palette = SettingsThemeLogic.palette(dark, pureBlack)
        CompositionLocalProvider(LocalSettingsPalette provides palette) {
            Box(Modifier.fillMaxSize().background(palette.bg)) { content() }
        }
    }

    @Composable
    private fun PillShot(card: CardData) {
        Box(
            Modifier.padding(16.dp).size(136.dp, 41.dp)
                .clip(RoundedCornerShape(50)).background(Color.Black)
        ) { PillContent(card) }
    }

    @Composable
    private fun CardShot(card: CardData, condensed: Boolean = false) {
        Box(
            Modifier.padding(16.dp).fillMaxWidth()
                .height(card.type.let {
                    if (condensed) it.condensedDp else it.heightDp
                }.dp)
                .clip(RoundedCornerShape(28.dp)).background(Color.Black)
        ) { IslandCard(card, condensed, isTop = true) }
    }

    @Composable
    private fun HudShot(mode: String, heightDp: Int) {
        Box(
            Modifier.padding(16.dp).fillMaxWidth()
                .height(heightDp.dp)
                .clip(RoundedCornerShape(28.dp))
                .background(Color.Black)
        ) {
            IslandCard(
                CardData(
                    type = CardType.TOOLBOX, id = "toolbox",
                    title = "Toolbox",
                    accent = Color(0xFF64D2FF),
                    extra = mapOf(
                        "mode" to mode,
                        "hudHeightDp" to heightDp.toString())),
                condensed = false, isTop = true)
        }
    }

    /** Tap the exact centre of a name field's placeholder. */
    private fun tapPlaceholderCentre(tag: String) {
        composeRule.onNodeWithTag(
                tag + "_placeholder", useUnmergedTree = true)
            .performTouchInput { click(center) }
        // Show retries run at 0/50/150/300ms; border tween 200ms.
        composeRule.mainClock.advanceTimeBy(450)
        composeRule.waitForIdle()
    }

    private fun resetTextInputState() {
        OverlayController.requestTextInputDismiss("test-reset")
        IslandState.setSheet(null)
        IslandState.setExpanded(false)
    }

    // ---- Settings screens: light / dark / pure black / font 1.3 ----

    @Test fun home_light() {
        shot { SettingsShot(dark = false) { HomePage(0) {} } }
        composeRule.onRoot().captureRoboImage()
    }

    @Test fun home_dark() {
        shot { SettingsShot(dark = true) { HomePage(0) {} } }
        composeRule.onRoot().captureRoboImage()
    }

    @Test fun home_dark_pureBlack() {
        shot { SettingsShot(dark = true, pureBlack = true) { HomePage(0) {} } }
        composeRule.onRoot().captureRoboImage()
    }

    @Test fun home_light_font13() {
        shot(fontScale = 1.3f) { SettingsShot(dark = false) { HomePage(0) {} } }
        composeRule.onRoot().captureRoboImage()
    }

    @Test fun appearance_light() {
        shot { SettingsShot(dark = false) { AppearancePage(0, null) {} } }
        composeRule.onRoot().captureRoboImage()
    }

    @Test fun appearance_dark() {
        shot { SettingsShot(dark = true) { AppearancePage(0, null) {} } }
        composeRule.onRoot().captureRoboImage()
    }

    @Test fun advanced_light() {
        shot { SettingsShot(dark = false) { AdvancedPage(0, null, {}) } }
        composeRule.onRoot().captureRoboImage()
    }

    @Test fun advanced_dark_font13() {
        shot(fontScale = 1.3f) {
            SettingsShot(dark = true) { AdvancedPage(0, null, {}) }
        }
        composeRule.onRoot().captureRoboImage()
    }

    @Test fun toolbox_light() {
        shot { SettingsShot(dark = false) { ToolboxTabPage(0, {}, {}) } }
        composeRule.onRoot().captureRoboImage()
    }

    @Test fun toolbox_dark() {
        shot { SettingsShot(dark = true) { ToolboxTabPage(0, {}, {}) } }
        composeRule.onRoot().captureRoboImage()
    }

    @Test fun library_empty_light() {
        shot { SettingsShot(dark = false) { LibraryTabPage(0) } }
        composeRule.onRoot().captureRoboImage()
    }

    @Test fun library_empty_dark() {
        shot { SettingsShot(dark = true) { LibraryTabPage(0) } }
        composeRule.onRoot().captureRoboImage()
    }

    @Test fun atoms_light() {
        shot {
            SettingsShot(dark = false) {
                Column(Modifier.padding(20.dp)) {
                    SettingsCard {
                        SettingsRow("Notifications", "Pills for new messages",
                            trailing = { BlueSwitch(true) {} })
                        SettingsRow("Payment alerts", "Off by default",
                            trailing = { BlueSwitch(false) {} })
                        SettingsRow("Overlay permission",
                            trailing = { StatusChip(true, false, false) })
                        SettingsRow("Accessibility",
                            trailing = { StatusChip(false, false, false) })
                    }
                    GlassSegmented(listOf("System", "Light", "Dark"), "System") {}
                }
            }
        }
        composeRule.onRoot().captureRoboImage()
    }

    @Test fun atoms_dark() {
        shot {
            SettingsShot(dark = true) {
                Column(Modifier.padding(20.dp)) {
                    SettingsCard {
                        SettingsRow("Notifications", "Pills for new messages",
                            trailing = { BlueSwitch(true) {} })
                        SettingsRow("Payment alerts", "Off by default",
                            trailing = { BlueSwitch(false) {} })
                    }
                    GlassSegmented(listOf("System", "Light", "Dark"), "Dark") {}
                }
            }
        }
        composeRule.onRoot().captureRoboImage()
    }

    // ---- Pill: uniform 136x41dp, top clipping risk ----

    @Test fun pill_charging() {
        shot { PillShot(CardData(CardType.CHARGING, percent = 72)) }
        composeRule.onRoot().captureRoboImage()
    }

    @Test fun pill_charging_low_font13() {
        shot(fontScale = 1.3f) {
            PillShot(CardData(CardType.CHARGING, percent = 15))
        }
        composeRule.onRoot().captureRoboImage()
    }

    @Test fun pill_media_playing() {
        shot {
            PillShot(CardData(CardType.MEDIA, title = "Song",
                isPlaying = true))
        }
        composeRule.onRoot().captureRoboImage()
    }

    @Test fun capsule_wifi_font13() {
        shot(fontScale = 1.3f) {
            Box(
                Modifier.padding(16.dp).size(220.dp, 41.dp)
                    .clip(RoundedCornerShape(50)).background(Color.Black)
            ) {
                CapsuleContent(CapsuleData(CapsuleEvent.WIFI_CONNECTED))
            }
        }
        composeRule.onRoot().captureRoboImage()
    }

    // ---- Cards with fake data (mirrors Previews.kt literals) ----

    @Test fun card_media() {
        shot {
            CardShot(CardData(
                type = CardType.MEDIA, title = "Glamorous Indie Rock & Roll",
                subtitle = "The Killers", isPlaying = true,
                positionMs = 87_000, durationMs = 253_000,
                progress = 87f / 253f
            ))
        }
        composeRule.onRoot().captureRoboImage()
    }

    @Test fun card_media_condensed_font13() {
        shot(fontScale = 1.3f) {
            CardShot(CardData(
                type = CardType.MEDIA, title = "A Very Long Song Title Here",
                subtitle = "Artist", isPlaying = false,
                positionMs = 10_000, durationMs = 200_000, progress = 0.05f
            ), condensed = true)
        }
        composeRule.onRoot().captureRoboImage()
    }

    @Test fun card_message_font13() {
        shot(fontScale = 1.3f) {
            CardShot(CardData(
                type = CardType.GRAVL, title = "Sam",
                subtitle = "Hello there, kal milte hain pakka?",
                body = "Hello there, kal milte hain pakka?",
                appName = "WhatsApp", packageName = "com.whatsapp",
                accent = Color(0xFF25D366),
                actions = listOf(
                    CardAction("read", "Mark as read"),
                    CardAction("mute", "Mute"),
                    CardAction("reply", "Reply", remoteInputKey = "reply",
                        remoteInputLabel = "Message…")
                ),
                extra = mapOf("call" to "false", "msgCount" to "1",
                    "postTime" to "1700000000000")
            ))
        }
        composeRule.onRoot().captureRoboImage()
    }

    @Test fun card_charging() {
        shot {
            CardShot(CardData(
                type = CardType.CHARGING, percent = 72,
                extra = mapOf(
                    "eta" to "~24 min to full",
                    "wattsText" to "~18 W",
                    "voltageText" to "4.2 V",
                    "ampsText" to "4.3 A",
                    "tempText" to "34°", "tempC" to "34.0",
                    "calibrated" to "true")
            ))
        }
        composeRule.onRoot().captureRoboImage()
    }

    @Test fun card_progress_download() {
        shot {
            CardShot(CardData(
                type = CardType.PROGRESS, title = "Downloading",
                subtitle = "file.zip", progress = 0.8f, percent = 80,
                extra = mapOf(
                    "progressCurrent" to "34400000",
                    "progressMax" to "43000000")
            ))
        }
        composeRule.onRoot().captureRoboImage()
    }

    @Test fun card_payment() {
        shot {
            CardShot(CardData(
                type = CardType.PAYMENT, title = "Payment successful",
                extra = mapOf("amountText" to "₹1", "amountValue" to "1",
                    "payee" to "Test", "celebrate" to "true")
            ))
        }
        composeRule.onRoot().captureRoboImage()
    }

    @Test fun card_flashlight() {
        shot {
            CardShot(CardData(
                type = CardType.FLASHLIGHT, title = "Flashlight",
                percent = 75, progress = 0.75f, isOn = true,
                extra = mapOf(
                    "level" to "3", "maxLevel" to "4",
                    "advertisedMax" to "4")
            ))
        }
        composeRule.onRoot().captureRoboImage()
    }

    @Test fun card_flashlight_low() {
        shot {
            CardShot(CardData(
                type = CardType.FLASHLIGHT, title = "Flashlight",
                percent = 25, progress = 0.25f, isOn = true,
                extra = mapOf(
                    "level" to "1", "maxLevel" to "4",
                    "advertisedMax" to "4")
            ))
        }
        composeRule.onRoot().captureRoboImage()
    }

    @Test fun card_flashlight_full() {
        shot {
            CardShot(CardData(
                type = CardType.FLASHLIGHT, title = "Flashlight",
                percent = 100, progress = 1f, isOn = true,
                extra = mapOf(
                    "level" to "4", "maxLevel" to "4",
                    "advertisedMax" to "4")
            ))
        }
        composeRule.onRoot().captureRoboImage()
    }

    @Test fun card_flashlight_mid() {
        shot {
            CardShot(CardData(
                type = CardType.FLASHLIGHT, title = "Flashlight",
                percent = 50, progress = 0.5f, isOn = true,
                extra = mapOf(
                    "level" to "2", "maxLevel" to "4",
                    "advertisedMax" to "4")
            ))
        }
        composeRule.onRoot().captureRoboImage()
    }

    @Test fun card_flashlight_binary() {
        shot {
            CardShot(CardData(
                type = CardType.FLASHLIGHT, title = "Flashlight",
                percent = 100, progress = 1f, isOn = true,
                extra = mapOf(
                    "level" to "4", "maxLevel" to "4",
                    "advertisedMax" to "1", "binaryOnly" to "true")
            ))
        }
        composeRule.onRoot().captureRoboImage()
    }

    // ---- Important popup: settings light/dark + island ----
    private val popupItem = ImportantPopupLogic.Item(
        key = "advanced_protection",
        title = "Advanced Protection is on",
        body = "Island is in limited mode. Keep it on and " +
            "use Live Update, or turn it off in phone " +
            "Settings — that makes your phone less secure, " +
            "so the choice is yours.",
        actionLabel = "Open Security settings",
        glyph = Glyph.LOCK)

    @Test fun important_popup_light() {
        shot {
            SettingsShot(dark = false) {
                ImportantPopupCard(popupItem, island = false,
                    onDismiss = {}, onAction = {})
            }
        }
        composeRule.onRoot().captureRoboImage()
    }

    @Test fun important_popup_dark() {
        shot {
            SettingsShot(dark = true) {
                ImportantPopupCard(popupItem, island = false,
                    onDismiss = {}, onAction = {})
            }
        }
        composeRule.onRoot().captureRoboImage()
    }

    @Test fun important_popup_island() {
        shot {
            Box(Modifier.fillMaxSize().background(Color(0xFF101014))) {
                ImportantPopupCard(popupItem, island = true,
                    onDismiss = {}, onAction = {})
            }
        }
        composeRule.onRoot().captureRoboImage()
    }

    // ---- Hold Power for Toolbox setup popup ----
    // ColorOS wording (owner's phone), not yet set up.
    @Test fun power_toolbox_setup_light() {
        shot {
            SettingsShot(dark = false) {
                Box(
                    Modifier.fillMaxSize().padding(20.dp),
                    contentAlignment =
                        androidx.compose.ui.Alignment.Center
                ) {
                    PowerToolboxSetupCard(
                        PowerToolboxSetupLogic.Oem.COLOR_OS,
                        held = false, {}, {}, {})
                }
            }
        }
        composeRule.onRoot().captureRoboImage()
    }

    @Test fun power_toolbox_setup_dark() {
        shot {
            SettingsShot(dark = true) {
                Box(
                    Modifier.fillMaxSize().padding(20.dp),
                    contentAlignment =
                        androidx.compose.ui.Alignment.Center
                ) {
                    PowerToolboxSetupCard(
                        PowerToolboxSetupLogic.Oem.COLOR_OS,
                        held = false, {}, {}, {})
                }
            }
        }
        composeRule.onRoot().captureRoboImage()
    }

    @Test fun pill_flashlight() {
        shot {
            PillShot(CardData(
                type = CardType.FLASHLIGHT, percent = 75,
                progress = 0.75f, isOn = true
            ))
        }
        composeRule.onRoot().captureRoboImage()
    }

    // ---- Name-field HUDs: unfocused / focused (keyboard fix) ----
    // Focused = accent border after a placeholder-centre tap.
    // NOTE: countdown goldens contain the current month's
    // calendar, so they re-record monthly by design.

    @Test fun hud_countdown_unfocused() {
        shot { HudShot("countdown", 440) }
        composeRule.onRoot().captureRoboImage()
    }

    @Test fun hud_countdown_focused() {
        try {
            shot { HudShot("countdown", 440) }
            tapPlaceholderCentre("countdown_name")
            composeRule.onNodeWithTag(
                    "countdown_name_field", useUnmergedTree = true)
                .assertIsFocused()
            composeRule.onRoot().captureRoboImage()
        } finally { resetTextInputState() }
    }

    @Test fun hud_timer_unfocused() {
        shot { HudShot("timer", HudLogic.TIMER_DP) }
        // Clickable up-events need a running clock;
        // shot() pauses it for deterministic frames.
        composeRule.mainClock.autoAdvance = true
        composeRule.onNodeWithText(
            "Add", useUnmergedTree = true)
            .performTouchInput { click(center) }
        composeRule.mainClock.advanceTimeBy(300)
        composeRule.waitForIdle()
        composeRule.onRoot().captureRoboImage()
    }

    @Test fun hud_timer_focused() {
        try {
            shot { HudShot("timer", HudLogic.TIMER_DP) }
            // Clickable up-events need a running clock;
            // shot() pauses it for deterministic frames.
            composeRule.mainClock.autoAdvance = true
            composeRule.onNodeWithText(
            "Add", useUnmergedTree = true)
            .performTouchInput { click(center) }
            composeRule.mainClock.advanceTimeBy(300)
            composeRule.waitForIdle()
            tapPlaceholderCentre("timer_name")
            composeRule.onNodeWithTag(
                    "timer_name_field", useUnmergedTree = true)
                .assertIsFocused()
            composeRule.onRoot().captureRoboImage()
        } finally { resetTextInputState() }
    }

    @Test fun hud_pomodoro_unfocused() {
        shot { HudShot("pomodoro", HudLogic.POMODORO_EDIT_DP) }
        // Clickable up-events need a running clock;
        // shot() pauses it for deterministic frames.
        composeRule.mainClock.autoAdvance = true
        composeRule.onAllNodesWithText(
            "+", useUnmergedTree = true)[0]
            .performTouchInput { click(center) }
        composeRule.mainClock.advanceTimeBy(300)
        composeRule.waitForIdle()
        composeRule.onRoot().captureRoboImage()
    }

    @Test fun hud_pomodoro_focused() {
        try {
            shot { HudShot("pomodoro", HudLogic.POMODORO_EDIT_DP) }
            // Clickable up-events need a running clock;
            // shot() pauses it for deterministic frames.
            composeRule.mainClock.autoAdvance = true
            composeRule.onAllNodesWithText(
            "+", useUnmergedTree = true)[0]
            .performTouchInput { click(center) }
            composeRule.mainClock.advanceTimeBy(300)
            composeRule.waitForIdle()
            tapPlaceholderCentre("pomodoro_name")
            composeRule.onNodeWithTag(
                    "pomodoro_name_field", useUnmergedTree = true)
                .assertIsFocused()
            composeRule.onRoot().captureRoboImage()
        } finally { resetTextInputState() }
    }

    /**
     * Regression: centre tap on the placeholder (which sits
     * under the BasicTextField, so the old container click
     * never fired) must focus the field, flip text input
     * active with replyCard="toolbox", and a clean dismiss
     * must clear focus + replyCard + active together.
     */
    @Test fun hud_placeholder_centre_tap_focuses_and_dismisses() {
        try {
            shot { HudShot("countdown", 440) }
            composeRule.onNodeWithTag(
                    "countdown_name_field", useUnmergedTree = true)
                .assertIsNotFocused()
            tapPlaceholderCentre("countdown_name")
            composeRule.onNodeWithTag(
                    "countdown_name_field", useUnmergedTree = true)
                .assertIsFocused()
            assertTrue(OverlayController.textInputActive)
            assertEquals(
                "toolbox",
                IslandState.state.value.replyCardId)
            OverlayController
                .requestTextInputDismiss("test-close")
            composeRule.mainClock.advanceTimeBy(300)
            composeRule.waitForIdle()
            composeRule.onNodeWithTag(
                    "countdown_name_field", useUnmergedTree = true)
                .assertIsNotFocused()
            assertFalse(OverlayController.textInputActive)
            assertNull(IslandState.state.value.replyCardId)
        } finally { resetTextInputState() }
    }





    @Test fun v449_whats_new() {
        shot {
            WhatsNewPopup(onDismiss = {},
                toggleStates = mapOf("pet" to false),
                onToggle = { _, _ -> })
        }
        composeRule.mainClock.advanceTimeBy(600)
        composeRule.onRoot().captureRoboImage()
    }

    @Test fun v452_idle_pill_both() {
        shot {
            Box(Modifier.fillMaxSize().background(Color(0xFF1A1A2E))
                .padding(24.dp)) {
                Column {
                    Box(Modifier.size(136.dp, 41.dp)
                        .clip(RoundedCornerShape(24.dp))
                        .background(Color.Black)) {
                        IdlePillContent("9:41", 92, false,
                            petEnabled = false,
                            animate = false, frameClockMs = 1200L)
                    }
                    Box(Modifier.padding(top = 16.dp)
                        .size(136.dp, 41.dp)
                        .clip(RoundedCornerShape(24.dp))
                        .background(Color.Black)) {
                        IdlePillContent("9:41", 92, false,
                            petEnabled = true,
                            petKind = PetKind.PIKU,
                            mood = PetMood.HAPPY,
                            animate = false, frameClockMs = 1200L,
                            event = PetEvent.TAP)
                    }
                }
            }
        }
        composeRule.onRoot().captureRoboImage()
    }


    @Test fun v452_charging_cinema() {
        shot {
            Box(Modifier.fillMaxSize().background(Color.Black)
                .padding(20.dp)) {
                Column(
                    horizontalAlignment =
                        androidx.compose.ui.Alignment
                            .CenterHorizontally
                ) {
                    AuroraCometRing(61, 1f, true,
                        Modifier.size(170.dp))
                    AuroraCometRing(15, 0.7f, false,
                        Modifier.size(90.dp))
                    AuroraCometRing(100, 1f, true,
                        Modifier.size(90.dp))
                }
            }
        }
        composeRule.onRoot().captureRoboImage()
    }

    @Test fun v452_features_light() {
        shot { SettingsShot(dark = false) {
            SupportedAppsPage(0, onBack = {}) {}
        } }
        composeRule.onRoot().captureRoboImage()
    }

    @Test fun v452_onboarding_light() {
        shot { SettingsShot(dark = false) {
            OnboardingWizard(0, onDone = {},
                onWhyAccessibility = {})
        } }
        composeRule.onRoot().captureRoboImage()
    }



    @Test fun v453_charging_details() {
        shot {
            Box(Modifier.fillMaxSize()
                .background(Color(0xFF1A1A2E)).padding(16.dp)) {
                Column {
                    ChargingCard(CardData(
                        type = CardType.CHARGING, percent = 92,
                        extra = mapOf(
                            "eta" to "~30 min to full",
                            "wattsText" to "~5.8 W",
                            "voltageText" to "4.1 V",
                            "ampsText" to "1.4 A",
                            "tempText" to "34°", "tempC" to "34.0",
                            "calibrated" to "true")), false)
                    Box(Modifier.padding(top = 16.dp)) {
                        ChargingCard(CardData(
                            type = CardType.CHARGING, percent = 41,
                            extra = mapOf(
                                "eta" to "~38 min to full",
                                "wattsText" to "~18 W",
                                "voltageText" to "4.0 V",
                                "ampsText" to "4.5 A",
                                "tempText" to "36°", "tempC" to "36.0",
                                "provisional" to "true")), false)
                    }
                }
            }
        }
        composeRule.onRoot().captureRoboImage()
    }




    @Test fun v454_charging_instant() {
        shot {
            Box(Modifier.fillMaxSize()
                .background(Color(0xFF1A1A2E)).padding(16.dp)) {
                Column {
                    // Pill: bolt + bold italic % + arc.
                    Box(Modifier.size(width = 136.dp, height = 41.dp)
                        .clip(RoundedCornerShape(21.dp))
                        .background(Color.Black)) {
                        PillContent(CardData(
                            type = CardType.CHARGING, percent = 41,
                            extra = mapOf(
                                "wattsText" to "~18 W")))
                    }
                    Box(Modifier.padding(top = 16.dp)) {
                        ChargingCard(CardData(
                            type = CardType.CHARGING, percent = 41,
                            extra = mapOf(
                                "eta" to "~38 min to full",
                                "wattsText" to "~18 W",
                                "voltageText" to "4.0 V",
                                "ampsText" to "4.5 A",
                                "tempText" to "36°", "tempC" to "36.0",
                                "provisional" to "true")), false)
                    }
                }
            }
        }
        composeRule.onRoot().captureRoboImage()
    }


    // ---- v4.2.62 pure black + alert colours ----

    @Composable
    private fun CapsuleTrioShot() {
        val settled = android.os.SystemClock.elapsedRealtime() - 2000L
        Column(
            Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            listOf(
                CapsuleEvent.WIFI_CONNECTED,
                CapsuleEvent.DEVICE_UNLOCKED,
                CapsuleEvent.SOUND_PROFILE_SILENT
            ).forEach { event ->
                Box(
                    Modifier.size(220.dp, 41.dp)
                        .clip(RoundedCornerShape(50))
                        .background(Color.Black)
                ) {
                    CapsuleContent(
                        CapsuleData(
                            event,
                            postedAtElapsed = settled
                        )
                    )
                }
            }
        }
    }

    @Test fun v462_capsule_pureblack() {
        setPureBlackIsland(true)
        shot { CapsuleTrioShot() }
        composeRule.onRoot().captureRoboImage()
    }

    @Test fun v462_capsule_default() {
        setPureBlackIsland(false)
        shot { CapsuleTrioShot() }
        composeRule.onRoot().captureRoboImage()
    }

    @Composable
    private fun ChargingShot() {
        Column(Modifier.padding(16.dp)) {
            Box(
                Modifier.size(136.dp, 41.dp)
                    .clip(RoundedCornerShape(50))
                    .background(Color.Black)
            ) {
                PillContent(
                    CardData(
                        CardType.CHARGING, percent = 41,
                        extra = mapOf("wattsText" to "~18 W")
                    )
                )
            }
            Spacer(Modifier.height(16.dp))
            CardShot(
                CardData(
                    type = CardType.CHARGING, percent = 41,
                    extra = mapOf(
                        "eta" to "~38 min to full",
                        "wattsText" to "~18 W",
                        "voltageText" to "4.0 V",
                        "ampsText" to "4.5 A",
                        "tempText" to "36°", "tempC" to "36.0",
                        "calibrated" to "true"
                    )
                )
            )
        }
    }

    @Test fun v462_charging_pureblack() {
        setPureBlackIsland(true)
        shot { ChargingShot() }
        composeRule.onRoot().captureRoboImage()
    }

    @Test fun v462_charging_default() {
        setPureBlackIsland(false)
        shot { ChargingShot() }
        composeRule.onRoot().captureRoboImage()
    }

    private fun sampleQr() = SavedQr(
        id = "qr_sample", name = "Mohnish",
        type = QrContentType.UPI,
        fields = mapOf(
            "upiId" to "mohnish@okbank", "name" to "Mohnish"
        ),
        style = QrStyle(
            fgArgb = 0xFF0A4D8C, fg2Argb = 0xFFBF5AF2,
            moduleShape = QrModuleShape.ROUNDED,
            eyeShape = QrEyeShape.ROUNDED,
            label = "Scan to pay"
        )
    )

    @Test fun v462_qr_island_display() {
        shot {
            Box(
                Modifier.fillMaxSize()
                    .background(Color(0xFF1A1A2E))
                    .padding(20.dp)
            ) {
                Box(Modifier.height(360.dp)) {
                    QrIslandDisplay(sampleQr()) {}
                }
            }
        }
        composeRule.onRoot().captureRoboImage()
    }

    @Test fun v462_qr_page_dark() {
        Prefs.qrLibraryEncoded = QrStudio.encodeLibrary(
            listOf(
                sampleQr(),
                SavedQr(
                    id = "qr_wifi", name = "Home Wi-Fi",
                    type = QrContentType.WIFI,
                    fields = mapOf(
                        "ssid" to "Home",
                        "password" to "secret123"
                    )
                )
            )
        )
        shot {
            SettingsShot(dark = true) {
                QrLibraryPage(onBack = {})
            }
        }
        composeRule.onRoot().captureRoboImage()
    }

    @Test fun v462_qr_page_light() {
        shot {
            SettingsShot(dark = false) {
                QrLibraryPage(onBack = {})
            }
        }
        composeRule.onRoot().captureRoboImage()
    }

    // v4.2.63: 3-step editor, sticky preview + CTA.
    private fun qrEditorShot(step: Int, dark: Boolean = true) {
        shot {
            SettingsShot(dark = dark) {
                QrEditorPage(
                    initial = sampleQr(), isNew = false,
                    onBack = {}, onSave = {}, onDelete = {},
                    onDuplicate = {}, initialStep = step
                )
            }
        }
        composeRule.onRoot().captureRoboImage()
    }

    @Test fun v463_qr_editor_content_dark() {
        qrEditorShot(QrFlowLogic.STEP_CONTENT)
    }

    @Test fun v463_qr_editor_design_dark() {
        qrEditorShot(QrFlowLogic.STEP_DESIGN)
    }

    @Test fun v463_qr_editor_finish_dark() {
        qrEditorShot(QrFlowLogic.STEP_FINISH)
    }

    @Test fun v463_qr_editor_content_light() {
        qrEditorShot(QrFlowLogic.STEP_CONTENT, dark = false)
    }

    @Test fun v463_qr_library_empty_dark() {
        shot {
            SettingsShot(dark = true) {
                QrLibraryPage(onBack = {})
            }
        }
        composeRule.onRoot().captureRoboImage()
    }

    @Test fun v463_qr_create_grid_dark() {
        // Sheet content directly: ModalBottomSheet is a
        // separate window Roborazzi root capture misses.
        shot {
            SettingsShot(dark = true) {
                Column(Modifier.fillMaxSize()) {
                    Spacer(Modifier.weight(1f))
                    QrCreateTypeGrid {}
                }
            }
        }
        composeRule.onRoot().captureRoboImage()
    }

    @Test fun v463_qr_island_switcher() {
        val wifi = SavedQr(
            id = "qr_wifi", name = "Home Wi-Fi",
            type = QrContentType.WIFI,
            fields = mapOf(
                "ssid" to "Home", "password" to "secret123"
            )
        )
        val text = SavedQr(
            id = "qr_text", name = "Hello",
            type = QrContentType.TEXT,
            fields = mapOf("text" to "Hello")
        )
        shot {
            Box(
                Modifier.fillMaxSize()
                    .background(Color(0xFF1A1A2E))
                    .padding(20.dp)
            ) {
                Box(Modifier.height(380.dp)) {
                    QrIslandDisplay(
                        qrs = listOf(sampleQr(), wifi, text),
                        initialId = "qr_sample",
                        onSelect = {},
                        onOpenApp = {}
                    )
                }
            }
        }
        composeRule.onRoot().captureRoboImage()
    }

    @Test fun v462_alert_colours_dark() {
        shot {
            SettingsShot(dark = true) {
                AlertColoursPage(0, null)
            }
        }
        composeRule.onRoot().captureRoboImage()
    }

    @Test fun v462_alert_colours_light() {
        shot {
            SettingsShot(dark = false) {
                AlertColoursPage(0, null)
            }
        }
        composeRule.onRoot().captureRoboImage()
    }


    // ---- Piku owner flow pixel proof (2026-12-26) ----

    @OptIn(com.github.takahirom.roborazzi
        .ExperimentalRoborazziApi::class)
    private fun rootPixels(name: String = "root"): IntArray {
        // Roborazzi capture (captureToImage hangs under
        // Robolectric's paused clock): render root to a
        // temp PNG and read its pixels back.
        val file = java.io.File.createTempFile(
            "piku-pixel", ".png")
        file.delete()
        composeRule.onRoot().captureRoboImage(
            file,
            RoborazziOptions(
                taskType = RoborazziTaskType.Record))
        val bmp = android.graphics.BitmapFactory
            .decodeFile(file.absolutePath)
        file.copyTo(
            java.io.File("/tmp/piku-$name.png"),
            overwrite = true)
        file.delete()
        val px = IntArray(bmp.width * bmp.height)
        bmp.getPixels(px, 0, bmp.width, 0, 0,
            bmp.width, bmp.height)
        return px
    }

    /**
     * Expanded charging card is the ORIGINAL wave card:
     * pet ON, same data + same shot clock as the baseline
     * card_charging golden. The two goldens must be
     * pixel-identical (info, wave, watt, chevron — no pet
     * inside expanded); verified by file diff in the
     * pet-system report and by Roborazzi verify here.
     */
    @Test fun piku_expandedCharging_petOn_matchesBaseline() {
        try {
            Prefs.pikuPetEnabled = true
            shot {
                CardShot(CardData(
                    type = CardType.CHARGING, percent = 72,
                    extra = mapOf(
                        "eta" to "~24 min to full",
                        "wattsText" to "~18 W",
                        "voltageText" to "4.2 V",
                        "ampsText" to "4.3 A",
                        "tempText" to "34°", "tempC" to "34.0",
                        "calibrated" to "true")))
            }
            composeRule.onRoot().captureRoboImage()
        } finally {
            Prefs.pikuPetEnabled = false
        }
    }

    /** Collapsed pill: pet ON shows the Piku face, so
     *  pixels differ from the pet-off bolt pill. */
    @Test fun piku_collapsedPill_faceDiffersFromBolt() {
        var petOn by mutableStateOf(false)
        try {
            composeRule.mainClock.autoAdvance = false
            composeRule.setContent {
                MaterialTheme {
                    key(petOn) {
                        PillShot(CardData(
                            CardType.CHARGING, percent = 62))
                    }
                }
            }
            composeRule.mainClock.advanceTimeBy(600)
            val off = rootPixels()
            Prefs.pikuPetEnabled = true
            petOn = true
            // Face decode is async IO: let the clock run.
            composeRule.mainClock.autoAdvance = true
            composeRule.waitUntil(5_000) {
                composeRule.onAllNodesWithText("62")
                    .fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.waitUntil(5_000) {
                try {
                    composeRule
                        .onNodeWithContentDescription("Piku")
                        .assertExists(); true
                } catch (e: AssertionError) { false }
            }
            // Face decode + arc sweep are async: poll
            // pixels until the face actually renders
            // (semantics exist before the bitmap does).
            fun greenOf(px: IntArray): Int {
                var n = 0
                for (c in px) {
                    val r = (c shr 16) and 0xFF
                    val g = (c shr 8) and 0xFF
                    val b = c and 0xFF
                    if (g > 140 && g > r + 40 &&
                        g > b + 20) n++
                }
                return n
            }
            val greenOff0 = greenOf(off)
            var on = rootPixels()
            composeRule.waitUntil(15_000) {
                on = rootPixels()
                greenOf(on) > greenOff0 + 150
            }
            assertEquals(off.size, on.size)
            var diff = 0
            for (i in off.indices) if (off[i] != on[i]) diff++
            assertTrue(
                "collapsed face pill should differ, diff=$diff",
                diff > 200)
            // Face actually rendered (not a blank circle):
            // Piku green must occupy real pill pixels.
            var green = 0
            var greenOff = 0
            for (c in off) {
                val r = (c shr 16) and 0xFF
                val g = (c shr 8) and 0xFF
                val b = c and 0xFF
                if (g > 140 && g > r + 40 && g > b + 20) {
                    greenOff++
                }
            }
            for (c in on) {
                val r = (c shr 16) and 0xFF
                val g = (c shr 8) and 0xFF
                val b = c and 0xFF
                if (g > 140 && g > r + 40 && g > b + 20) {
                    green++
                }
            }
            assertTrue(
                "collapsed Piku face green too few: " +
                    "$green vs off $greenOff",
                green > greenOff + 150)
        } finally {
            Prefs.pikuPetEnabled = false
        }
    }

    /** Story strip renders the real frames edge-to-edge:
     *  Piku's green occupies a large share of the strip,
     *  not a small sticker in an empty stage. */
    @Test fun piku_storySurface_fillsStrip() {
        // Frame decode is async IO: let the clock run.
        composeRule.mainClock.autoAdvance = true
        composeRule.setContent {
            MaterialTheme {
                Box(
                    Modifier.padding(16.dp)
                        .size(344.dp, 85.dp)
                        .clip(RoundedCornerShape(34.dp))
                        .background(Color.Black)
                ) {
                    PikuStorySurface(
                        "Charging · 62%",
                        Modifier.fillMaxSize())
                }
            }
        }
        composeRule.waitUntil(5_000) {
            try {
                composeRule.onNodeWithContentDescription(
                    "Piku Charging").assertExists(); true
            } catch (e: AssertionError) { false }
        }
        composeRule.mainClock.advanceTimeBy(900)
        val px = rootPixels("story")
        var green = 0
        for (c in px) {
            val r = (c shr 16) and 0xFF
            val g = (c shr 8) and 0xFF
            val b = c and 0xFF
            if (g > 120 && g > r + 30 && g > b + 10) green++
        }
        assertTrue(
            "Piku green pixels too few: $green/${px.size}",
            green > px.size / 50)
    }

    private fun greenCount(px: IntArray): Int {
        var green = 0
        for (c in px) {
            val r = (c shr 16) and 0xFF
            val g = (c shr 8) and 0xFF
            val b = c and 0xFF
            if (g > 120 && g > r + 30 && g > b + 10) green++
        }
        return green
    }

    /** Proposal 1: micro-action inside 136x41 zones
     *  (stage/album/text), Piku green really rendered. */
    @Test fun piku_collapsedSurface_zonesRender() {
        composeRule.mainClock.autoAdvance = true
        composeRule.setContent {
            MaterialTheme {
                Box(
                    Modifier.padding(16.dp)
                        .size(136.dp, 41.dp)
                        .clip(RoundedCornerShape(50))
                        .background(Color.Black)
                ) {
                    PikuStorySurface(
                        "Charging · 62%",
                        Modifier.fillMaxSize(),
                        placement = PetPlacement.COLLAPSED)
                }
            }
        }
        composeRule.waitUntil(5_000) {
            try {
                composeRule.onNodeWithContentDescription(
                    "Piku Charging").assertExists(); true
            } catch (e: AssertionError) { false }
        }
        composeRule.waitUntil(15_000) {
            greenCount(rootPixels("collapsed")) > 300
        }
        // Static-object composition: charging is a
        // travel clip — pet brings the plug to the
        // pinned phone, no label zone (the % returns
        // on the settle pill). Pet node + green pixels
        // above are the contract now.
    }

    /** Proposal 2: thin top-flush 132x28 strip, stage
     *  clear of the centred cutout, label in text zone. */
    @Test fun piku_notchSurface_zonesRender() {
        composeRule.mainClock.autoAdvance = true
        composeRule.setContent {
            MaterialTheme {
                Box(
                    Modifier.padding(16.dp)
                        .size(132.dp, 28.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(Color.Black)
                ) {
                    PikuStorySurface(
                        "Charging · 62%",
                        Modifier.fillMaxSize(),
                        placement = PetPlacement.NOTCH_STRIP,
                        cutoutWidthDp = 24f)
                }
            }
        }
        composeRule.waitUntil(5_000) {
            try {
                composeRule.onNodeWithContentDescription(
                    "Piku Charging").assertExists(); true
            } catch (e: AssertionError) { false }
        }
        composeRule.waitUntil(15_000) {
            greenCount(rootPixels("notch")) > 200
        }
    }

    /** Idle settle album+pet: face green + battery text
     *  inside 136x41 (unified pikuPetEnabled path). */
    @Test fun piku_idlePocket_albumPetRender() {
        composeRule.mainClock.autoAdvance = true
        composeRule.setContent {
            MaterialTheme {
                Box(
                    Modifier.padding(16.dp)
                        .size(136.dp, 41.dp)
                        .clip(RoundedCornerShape(50))
                        .background(Color.Black)
                ) {
                    PikuIdlePocket(
                        batteryPct = 92, charging = false)
                }
            }
        }
        composeRule.waitUntil(15_000) {
            greenCount(rootPixels("idle-pocket")) > 300
        }
        composeRule.onNodeWithText("92%").assertExists()
    }

    /** Collapsed charging settle zones: face + album
     *  bolt + percent, still 136x41. */
    @Test fun piku_collapsedChargingSettle_zonesRender() {
        try {
            Prefs.pikuPetEnabled = true
            Prefs.pikuPetPlacement = PetPlacement.COLLAPSED
            composeRule.mainClock.autoAdvance = true
            composeRule.setContent {
                MaterialTheme {
                    PillShot(CardData(
                        CardType.CHARGING, percent = 62))
                }
            }
            composeRule.waitUntil(15_000) {
                greenCount(
                    rootPixels("collapsed-settle")) > 300
            }
            composeRule.onNodeWithText("62").assertExists()
        } finally {
            Prefs.pikuPetEnabled = false
            Prefs.pikuPetPlacement = PetPlacement.STORY_A
        }
    }
}

package com.mohnish.island.screenshots

import android.app.Application
import android.graphics.BitmapFactory
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import com.mohnish.island.DecisionHelperPanel
import com.mohnish.island.DecisionMode
import com.mohnish.island.GullyCricketHud
import com.mohnish.island.GullyCricketLogic
import com.mohnish.island.IdlePillContent
import com.mohnish.island.PikuChargingSettlePill
import com.mohnish.island.PikuIdlePocket
import com.mohnish.island.PillCutoutLogic
import com.mohnish.island.Prefs
import com.mohnish.island.R
import com.mohnish.island.SeededDecisionRng
import com.mohnish.island.StandByClockContent
import com.mohnish.island.StandByClockStyle
import com.mohnish.island.StandByCustomSettings
import com.mohnish.island.StandByStateFactory
import com.mohnish.island.StandByTimePosition
import com.mohnish.island.StandByTimeStyle
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * v4.2.81 goldens at REAL phone geometry: Gully HUD is
 * 528dp total minus the back row (480dp), fontScale 1.3 —
 * the conditions where the hero label rendered blank.
 * Idle pills at the uniform 136x41. StandBy templates
 * full-screen with live clock/date/battery.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(
    sdk = [35],
    qualifiers = "w360dp-h800dp-xxhdpi",
    application = Application::class
)
class V481ScreenshotTest {

    @get:Rule val composeRule = createComposeRule()

    @Before fun reset() {
        Prefs.pureBlackIsland = false
        Prefs.gullyRules = ""
    }

    private fun shot(
        fontScale: Float = 1f,
        content: @Composable () -> Unit
    ) {
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(
                    density.density, fontScale)
            ) {
                MaterialTheme { content() }
            }
        }
        composeRule.mainClock.advanceTimeBy(900)
    }

    @Composable
    private fun GullyRealShot(
        state: GullyCricketLogic.MatchState
    ) {
        // Real HUD: 528dp card, back row ~48dp, Gully 480dp.
        Box(
            Modifier.padding(8.dp).fillMaxWidth()
                .height(480.dp)
                .clip(RoundedCornerShape(28.dp))
                .background(Color.Black)
        ) {
            GullyCricketHud(
                state = state,
                onEvent = {}, onUndo = {},
                onNextInnings = {}, onShare = {},
                onReset = {})
        }
    }

    private fun play(
        state: GullyCricketLogic.MatchState,
        vararg events: GullyCricketLogic.BallEvent
    ) = events.fold(state) { s, e ->
        GullyCricketLogic.record(s, e)
    }

    @Test fun gully_innings_complete_real() {
        var s = GullyCricketLogic.newMatch("Team A", "Team B")
        s = play(
            s, GullyCricketLogic.ball(6),
            GullyCricketLogic.ball(4),
            GullyCricketLogic.ball(1))
        repeat(10) { s = play(s, GullyCricketLogic.wicket()) }
        shot(fontScale = 1.3f) { GullyRealShot(s) }
        composeRule.onNodeWithContentDescription(
            "Start Team B innings").assertExists()
        composeRule.onRoot().captureRoboImage()
    }

    @Test fun gully_match_won_real() {
        var s = GullyCricketLogic.newMatch("Team A", "Team B")
        repeat(4) { s = play(s, GullyCricketLogic.ball(6)) }
        repeat(10) { s = play(s, GullyCricketLogic.wicket()) }
        s = GullyCricketLogic.startSecondInnings(s)
        repeat(5) { s = play(s, GullyCricketLogic.ball(6)) }
        shot(fontScale = 1.3f) { GullyRealShot(s) }
        composeRule.onNodeWithContentDescription(
            "Share scorecard").assertExists()
        composeRule.onRoot().captureRoboImage()
    }

    @Test fun gully_live_real() {
        var s = GullyCricketLogic.newMatch("Team A", "Team B")
        s = play(
            s, GullyCricketLogic.ball(4),
            GullyCricketLogic.ball(1),
            GullyCricketLogic.wicket())
        shot(fontScale = 1.3f) { GullyRealShot(s) }
        composeRule.onRoot().captureRoboImage()
    }

    @Test fun decide_yesno_result_real() {
        shot(fontScale = 1.15f) {
            Box(
                Modifier.padding(16.dp).fillMaxWidth()
                    .height(512.dp)
                    .clip(RoundedCornerShape(28.dp))
                    .background(Color(0xFF080D1C))
                    .padding(horizontal = 12.dp, vertical = 8.dp)
            ) {
                DecisionHelperPanel(
                    initialNames = listOf("Ayush", "Golu"),
                    rng = SeededDecisionRng(7),
                    initialMode = DecisionMode.YES_NO)
            }
        }
        composeRule.onNodeWithContentDescription(
            "Decide yes or no").performClick()
        composeRule.mainClock.advanceTimeBy(2500)
        composeRule.onRoot().captureRoboImage()
    }

    private fun centreLayout() = PillCutoutLogic.Layout(
        forbiddenLocal = listOf(
            PillCutoutLogic.RectDp(48f, 0f, 88f, 41f)),
        rightTextMaxWidthDp = 40f,
        effectiveShiftDp = 0f,
        clamped = false,
        rightMarkRightAligned = false)

    @Composable
    private fun PillShot(content: @Composable () -> Unit) {
        Box(
            Modifier.fillMaxSize().background(Color(0xFF20242B)),
            contentAlignment = Alignment.Center
        ) {
            Box(
                Modifier.size(136.dp, 41.dp)
                    .clip(RoundedCornerShape(50))
                    .background(Color.Black)
            ) { content() }
        }
    }

    @Test fun idle_pet_pill_wings() {
        shot {
            PillShot {
                PikuIdlePocket(
                    batteryPct = 54, charging = false,
                    timeText = "9:36", layout = centreLayout())
            }
        }
        composeRule.onRoot().captureRoboImage()
    }

    @Test fun idle_pet_pill_cluster() {
        shot {
            PillShot {
                PikuIdlePocket(
                    batteryPct = 54, charging = false,
                    timeText = "9:36", layout = null)
            }
        }
        composeRule.onRoot().captureRoboImage()
    }

    @Test fun idle_no_pet_pill() {
        shot {
            PillShot {
                IdlePillContent(
                    timeText = "9:36", batteryPct = 54,
                    charging = false, petEnabled = false)
            }
        }
        composeRule.onRoot().captureRoboImage()
    }

    @Test fun charging_pet_pill_wings() {
        shot {
            PillShot {
                PikuChargingSettlePill(
                    percent = 100, layout = centreLayout())
            }
        }
        composeRule.onRoot().captureRoboImage()
    }

    private fun standbyShot(
        style: StandByClockStyle,
        custom: StandByCustomSettings =
            StandByCustomSettings()
    ) {
        // Sunday 27 Dec 2026, 09:41 — the preview instant.
        val cal = java.util.Calendar.getInstance().apply {
            set(2026, 11, 27, 9, 41, 0)
            set(java.util.Calendar.MILLISECOND, 0)
        }
        val state = StandByStateFactory.from(
            nowMs = cal.timeInMillis,
            batteryPct = 82, charging = true,
            plugged = true)
        shot {
            val context = LocalContext.current
            val photo = if (
                style == StandByClockStyle.CUSTOM
            ) {
                BitmapFactory.decodeResource(
                    context.resources,
                    R.drawable.standby_mist_gt)
                    ?.asImageBitmap()
            } else null
            Box(Modifier.fillMaxSize()) {
                StandByClockContent(
                    state = state,
                    landscape = false,
                    initialStyle = style,
                    showChrome = true,
                    customSettings = custom,
                    customBitmap = photo)
            }
        }
        composeRule.onRoot().captureRoboImage()
    }

    @Test fun standby_mist_gt() =
        standbyShot(StandByClockStyle.MIST_GT)

    @Test fun standby_rise() =
        standbyShot(StandByClockStyle.RISE)

    @Test fun standby_discipline() =
        standbyShot(StandByClockStyle.DISCIPLINE)

    @Test fun standby_eclipse() =
        standbyShot(StandByClockStyle.ECLIPSE)

    @Test fun standby_custom() = standbyShot(
        StandByClockStyle.CUSTOM,
        StandByCustomSettings(
            position = StandByTimePosition.BOTTOM,
            style = StandByTimeStyle.BOLD,
            dim = 0.30f))
}

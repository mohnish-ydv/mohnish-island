package com.mohnish.island.screenshots

import android.app.Application
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import com.mohnish.island.DecisionHelperLogic
import com.mohnish.island.DecisionHelperPanel
import com.mohnish.island.DecisionMode
import com.mohnish.island.GullyCricketHud
import com.mohnish.island.GullyCricketLogic
import com.mohnish.island.Prefs
import com.mohnish.island.SeededDecisionRng
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** v4.2.80: Decide declutter + Teams members, Gully
 *  clipped-button / duplicate-result fixes + rules. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(
    sdk = [35],
    qualifiers = "w360dp-h800dp-xxhdpi",
    application = Application::class
)
class V480ScreenshotTest {

    @get:Rule val composeRule = createComposeRule()

    @Before fun reset() {
        Prefs.pureBlackIsland = false
        Prefs.decideNames = ""
        Prefs.decideTeamMembers = ""
        Prefs.gullyRules = ""
    }

    private fun shot(content: @Composable () -> Unit) {
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent { MaterialTheme { content() } }
        composeRule.mainClock.advanceTimeBy(700)
    }

    @Composable
    private fun DecideShot(mode: DecisionMode) {
        Box(
            Modifier.padding(16.dp).fillMaxWidth()
                .height(
                    (DecisionHelperLogic.hudHeightDp(mode, teamsStage = 2) + 52).dp)
                .clip(RoundedCornerShape(28.dp))
                .background(Color(0xFF080D1C))
                .padding(horizontal = 12.dp, vertical = 8.dp)
        ) {
            DecisionHelperPanel(
                initialNames = listOf("Ayush", "Golu", "Harsh"),
                initialTeamMembers = listOf(
                    "Meera", "Kabir", "Zoya", "Rohan",
                    "Isha", "Aarav"),
                rng = SeededDecisionRng(42),
                initialMode = mode)
        }
    }

    private fun tab(label: String) {
        composeRule.onNodeWithContentDescription("Mode $label")
            .performClick()
        composeRule.mainClock.advanceTimeBy(700)
    }

    @Test fun decide_wheel_result() {
        shot { DecideShot(DecisionMode.WHEEL) }
        composeRule.onNodeWithContentDescription("Spin")
            .performClick()
        composeRule.mainClock.advanceTimeBy(6000)
        composeRule.onRoot().captureRoboImage()
    }

    @Test fun decide_wheel_more() {
        shot { DecideShot(DecisionMode.WHEEL) }
        composeRule.onNodeWithContentDescription("Spin")
            .performClick()
        composeRule.mainClock.advanceTimeBy(6000)
        composeRule.onNodeWithContentDescription("More options")
            .performClick()
        composeRule.mainClock.advanceTimeBy(700)
        composeRule.onRoot().captureRoboImage()
    }

    @Test fun decide_yesno_result() {
        shot { DecideShot(DecisionMode.YES_NO) }
        composeRule.onNodeWithContentDescription(
            "Decide yes or no").performClick()
        composeRule.mainClock.advanceTimeBy(2000)
        composeRule.onRoot().captureRoboImage()
    }

    @Test fun decide_coin_result() {
        shot { DecideShot(DecisionMode.COIN) }
        composeRule.onNodeWithContentDescription("Flip coin")
            .performClick()
        composeRule.mainClock.advanceTimeBy(2500)
        composeRule.onRoot().captureRoboImage()
    }

    @Test fun decide_dice_result() {
        shot { DecideShot(DecisionMode.DICE) }
        composeRule.onNodeWithText("Roll").performClick()
        composeRule.mainClock.advanceTimeBy(2000)
        composeRule.onRoot().captureRoboImage()
    }

    @Test fun decide_number_result() {
        shot { DecideShot(DecisionMode.NUMBER) }
        composeRule.onNodeWithText("Pick").performClick()
        composeRule.mainClock.advanceTimeBy(2000)
        composeRule.onRoot().captureRoboImage()
    }

    @Test fun decide_teams_members() {
        shot { DecideShot(DecisionMode.TEAMS) }
        composeRule.onRoot().captureRoboImage()
    }

    @Test fun decide_teams_result() {
        shot { DecideShot(DecisionMode.TEAMS) }
        composeRule.onNodeWithText("Make teams").performClick()
        composeRule.mainClock.advanceTimeBy(700)
        composeRule.onRoot().captureRoboImage()
    }

    @Composable
    private fun GullyShot(
        state: GullyCricketLogic.MatchState
    ) {
        Box(
            Modifier.padding(16.dp).fillMaxWidth()
                .height(580.dp)
                .clip(RoundedCornerShape(28.dp))
                .background(Color.Black)
        ) {
            Column {
                GullyCricketHud(
                    state = state,
                    onEvent = {}, onUndo = {},
                    onNextInnings = {}, onShare = {},
                    onReset = {})
            }
        }
    }

    private fun play(
        state: GullyCricketLogic.MatchState,
        vararg events: GullyCricketLogic.BallEvent
    ) = events.fold(state) { s, e ->
        GullyCricketLogic.record(s, e)
    }

    @Test fun gully_live() {
        var s = GullyCricketLogic.newMatch(
            "Team A", "Team B")
        s = play(s, GullyCricketLogic.ball(4),
            GullyCricketLogic.ball(1),
            GullyCricketLogic.wicket(),
            GullyCricketLogic.ball(6))
        shot { GullyShot(s) }
        composeRule.onRoot().captureRoboImage()
    }

    @Test fun gully_innings_complete() {
        var s = GullyCricketLogic.newMatch(
            "Team A", "Team B")
        repeat(10) { s = play(s, GullyCricketLogic.wicket()) }
        // 24 runs before all out is not needed; target
        // button readability is the point.
        shot { GullyShot(s) }
        composeRule.onRoot().captureRoboImage()
    }

    @Test fun gully_match_won() {
        var s = GullyCricketLogic.newMatch(
            "Team A", "Team B")
        s = play(s, GullyCricketLogic.ball(6),
            GullyCricketLogic.ball(6),
            GullyCricketLogic.ball(6),
            GullyCricketLogic.ball(6))
        repeat(10) { s = play(s, GullyCricketLogic.wicket()) }
        s = GullyCricketLogic.startSecondInnings(s)
        repeat(5) { s = play(s, GullyCricketLogic.ball(6)) }
        shot { GullyShot(s) }
        composeRule.onRoot().captureRoboImage()
    }

    @Test fun gully_rules_sheet() {
        val s = GullyCricketLogic.newMatch(
            "Team A", "Team B")
        shot { GullyShot(s) }
        composeRule.onNodeWithContentDescription("Match rules")
            .performClick()
        composeRule.mainClock.advanceTimeBy(700)
        composeRule.onRoot().captureRoboImage()
    }
}

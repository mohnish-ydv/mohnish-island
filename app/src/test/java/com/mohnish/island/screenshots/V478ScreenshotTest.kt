package com.mohnish.island.screenshots

import android.app.Application
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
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
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import com.mohnish.island.CardData
import com.mohnish.island.CardType
import com.mohnish.island.DecisionHelperLogic
import com.mohnish.island.GullyCricketLogic
import com.mohnish.island.GullyCricketStateCodec
import com.mohnish.island.IslandCard
import com.mohnish.island.IslandState
import com.mohnish.island.Prefs
import com.mohnish.island.StandByClockContent
import com.mohnish.island.StandByClockStyle
import com.mohnish.island.StandByStateFactory
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** v4.2.78 goldens: Gully / Decide / India / StandBy. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(
    sdk = [35],
    qualifiers = "w360dp-h800dp-xxhdpi",
    application = Application::class
)
class V478ScreenshotTest {

    @get:Rule val composeRule = createComposeRule()

    @Before fun reset() {
        Prefs.petEnabled = false
        Prefs.pikuPetEnabled = false
        Prefs.pureBlackIsland = false
        Prefs.alertColourAll = null
        IslandState.bumpAlertColours()
        Prefs.gullyCricketState = ""
        Prefs.decideNames = ""
    }

    private fun shot(content: @Composable () -> Unit) {
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            MaterialTheme { content() }
        }
        composeRule.mainClock.advanceTimeBy(700)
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

    @Test fun gully_live() {
        var state = GullyCricketLogic.newMatch(
            "Mohalla XI", "Gully Kings", 6, 10)
        listOf(
            GullyCricketLogic.ball(1),
            GullyCricketLogic.ball(4),
            GullyCricketLogic.wicket(),
            GullyCricketLogic.ball(6),
            GullyCricketLogic.wide(),
            GullyCricketLogic.ball(2),
            GullyCricketLogic.noBall(1),
            GullyCricketLogic.ball(1),
            GullyCricketLogic.ball(4)
        ).forEach {
            state = GullyCricketLogic.record(state, it)
        }
        Prefs.gullyCricketState =
            GullyCricketStateCodec.encode(state)
        shot { HudShot("cricket", 528) }
        composeRule.onRoot().captureRoboImage()
    }

    @Test fun decide_blank() {
        Prefs.decideNames = ""
        shot { HudShot("decide", 580) }
        composeRule.onRoot().captureRoboImage()
    }

    @Test fun decide_names() {
        Prefs.decideNames = DecisionHelperLogic.encodeNames(
            listOf(
                "Aarav", "Meera", "Kabir",
                "Zoya", "Rohan", "Isha"))
        shot { HudShot("decide", 580) }
        composeRule.onRoot().captureRoboImage()
    }

    @Test fun india_stage() {
        val card = CardData(
            type = CardType.LIVE_UPDATE, id = "india1",
            title = "Uber · Arriving",
            subtitle = "Driver nearby",
            accent = Color(0xFF64D2FF),
            extra = mapOf(
                "tier" to "INDIA_STAGE",
                "stageIndex" to "2",
                "stageCount" to "4",
                "stageLabel" to "Driver arriving",
                "category" to "RIDE",
                "etaMinutes" to "4",
                "etaClock" to "9:45 PM",
                "plate" to "UP32 AB 1234",
                "platform" to "",
                "delayMinutes" to "0",
                "nextStop" to "Pickup point",
                "terminal" to "false"))
        shot {
            Box(
                Modifier.padding(16.dp).fillMaxWidth()
                    .height(card.type.heightDp.dp)
                    .clip(RoundedCornerShape(28.dp))
                    .background(Color.Black)
            ) {
                IslandCard(card, condensed = false, isTop = true)
            }
        }
        composeRule.onRoot().captureRoboImage()
    }

    @Test fun calendar_expanded() {
        val now = System.currentTimeMillis()
        val card = CardData(
            type = CardType.COUNTDOWN, id = "cal1",
            title = "Physics revision",
            subtitle = "9:45 PM – 10:30 PM",
            accent = Color(0xFF5AC8FA),
            extra = mapOf(
                "calendar" to "true",
                "pillText" to "24m",
                "calendarStartMs" to
                    (now + 24 * 60_000L).toString(),
                "calendarEndMs" to
                    (now + 69 * 60_000L).toString()))
        shot {
            Box(
                Modifier.padding(16.dp).fillMaxWidth()
                    .height(card.type.heightDp.dp)
                    .clip(RoundedCornerShape(28.dp))
                    .background(Color.Black)
            ) {
                IslandCard(card, condensed = false, isTop = true)
            }
        }
        composeRule.onRoot().captureRoboImage()
    }

    private fun standbyShot(style: StandByClockStyle) {
        // Fixed evening instant: 2026-12-30 21:41 local.
        val cal = java.util.Calendar.getInstance().apply {
            set(2026, 11, 30, 21, 41, 0)
            set(java.util.Calendar.MILLISECOND, 0)
        }
        val state = StandByStateFactory.from(
            nowMs = cal.timeInMillis,
            batteryPct = 82, charging = true,
            plugged = true, etaMs = 24 * 60_000L)
        shot {
            Box(Modifier.fillMaxSize()) {
                StandByClockContent(
                    state = state,
                    landscape = false,
                    initialStyle = style,
                    showChrome = true)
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
}

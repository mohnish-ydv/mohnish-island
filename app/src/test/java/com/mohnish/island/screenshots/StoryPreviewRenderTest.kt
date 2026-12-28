package com.mohnish.island.screenshots

import android.app.Application
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import com.mohnish.island.CapsuleEvent
import com.mohnish.island.PetKind
import com.mohnish.island.Prefs
import com.mohnish.island.Story457
import com.mohnish.island.StorySpec457
import com.mohnish.island.StoryStripScene
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * Animated-preview frame renderer (v4.2.57). Gated by
 * STORY_PREVIEW_DIR so the normal suite skips it:
 *   STORY_PREVIEW_DIR=$PWD/previews-v457/frames \
 *     ./gradlew :app:testDebugUnitTest \
 *       --tests '*StoryPreviewRenderTest*'
 * Renders every quick + live story as a 12-frame contact
 * sheet (344×88dp frames); previews-v457/make_gifs.py crops
 * them into per-story GIFs. Real composable frames, headless
 * — not a phone capture.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(
    sdk = [35],
    qualifiers = "w360dp-h1200dp-xxhdpi",
    application = Application::class
)
class StoryPreviewRenderTest {

    private fun labelFor(spec: StorySpec457): String =
        CapsuleEvent.entries.firstOrNull {
            Story457.forEvent(it).id == spec.id
        }?.label ?: when (spec.id) {
            "charging" -> "50%"
            "charge_full" -> "100%"
            "media_play" -> "Song"
            "media_pause" -> "Paused"
            "nav_guide" -> "350 m"
            "nav_reroute" -> "Rerouting…"
            "nav_arrived" -> "Arrived"
            "timer" -> "Timer"
            "stopwatch" -> "Stopwatch"
            "pomo_focus" -> "24:59"
            "pomo_rest" -> "04:59"
            "pomo_long" -> "14:59"
            "countdown" -> "54 days"
            "recording" -> "01:05"
            "rec_pause" -> "Paused"
            "voice_rec" -> "Recording"
            "voice_pause" -> "Paused"
            "progress" -> "40%"
            "progress_done" -> "100%"
            "progress_fail" -> "Failed"
            "uninstall" -> "Example app"
            "sports" -> "Test Match"
            "rest_timer" -> "00:45"
            "live0" -> "Confirmed"
            "live1" -> "Preparing"
            "live2" -> "Picked up"
            "live3" -> "On the way"
            "live4" -> "Delivered"
            else -> spec.id
        }

    private fun percentFor(spec: StorySpec457): Int =
        when (spec.id) {
            "low20" -> 20
            "low10" -> 10
            "low5" -> 5
            "charging" -> 50
            "charge_full", "progress_done" -> 100
            "progress" -> 40
            "progress_fail" -> 62
            "buds_on", "buds_off" -> 80
            "live0" -> 0
            "live1" -> 25
            "live2" -> 50
            "live3" -> 75
            "live4" -> 100
            else -> -1
        }

    @Test fun renderAllStoryFrames() {
        val dir = System.getProperty("storyPreviewDir")
            ?: System.getenv("STORY_PREVIEW_DIR")
        assumeTrue("storyPreviewDir not set", !dir.isNullOrBlank())
        val outDir = File(dir!!).apply { mkdirs() }
        Prefs.petEnabled = true
        try {
            for (spec in Story457.all()) {
                captureRoboImage(
                    File(outDir, "sheet-${spec.id}.png")
                ) {
                    MaterialTheme {
                        Column(
                            Modifier.width(344.dp)
                                .background(Color(0xFF1A1A2E))
                        ) {
                            for (frame in 0 until 12) {
                                val frac = frame / 11f
                                Box(
                                    Modifier.width(344.dp)
                                        .height(88.dp)
                                        .clip(
                                            RoundedCornerShape(
                                                38.dp))
                                ) {
                                    StoryStripScene(
                                        spec = spec,
                                        elapsedMs =
                                            (spec.durationMs *
                                                frac).toLong(),
                                        percent =
                                            percentFor(spec),
                                        label = labelFor(spec)
                                    )
                                }
                            }
                        }
                    }
                }
            }
            // Species check: same story, all three pets.
            val wifi = Story457.forEvent(
                CapsuleEvent.WIFI_CONNECTED)
            for (kind in PetKind.entries) {
                Prefs.petKind = kind.name
                captureRoboImage(
                    File(
                        outDir,
                        "sheet-species-${kind.name.lowercase()}.png")
                ) {
                    MaterialTheme {
                        Column(
                            Modifier.width(344.dp)
                                .background(Color(0xFF1A1A2E))
                        ) {
                            for (frame in 0 until 12) {
                                val frac = frame / 11f
                                Box(
                                    Modifier.width(344.dp)
                                        .height(88.dp)
                                        .clip(
                                            RoundedCornerShape(
                                                38.dp))
                                ) {
                                    StoryStripScene(
                                        spec = wifi,
                                        elapsedMs =
                                            (wifi.durationMs *
                                                frac).toLong(),
                                        percent = -1,
                                        label = "WiFi Connected"
                                    )
                                }
                            }
                        }
                    }
                }
            }
        } finally {
            Prefs.petEnabled = false
            Prefs.petKind = PetKind.PIKU.name
        }
    }
}

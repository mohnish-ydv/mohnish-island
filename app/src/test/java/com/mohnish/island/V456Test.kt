package com.mohnish.island

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class V456Test {
    @Test fun storyGeometryIsRecordingExpanded() {
        assertEquals(88, StoryGeometry457.HEIGHT_DP)
        assertEquals(38f, StoryGeometry457.RADIUS_DP, 0.001f)
        // width = screen-16 clamp 320..384
        assertEquals(377f, StoryGeometry457.widthDp(393f), 0.001f)
        assertEquals(320f, StoryGeometry457.widthDp(300f), 0.001f)
        assertEquals(384f, StoryGeometry457.widthDp(500f), 0.001f)
        // top = max(status, cutout) + 8, never negative
        assertEquals(56f, StoryGeometry457.topDp(48f, 40f), 0.001f)
        assertEquals(60f, StoryGeometry457.topDp(40f, 52f), 0.001f)
        assertTrue(StoryGeometry457.topDp(0f, 0f) >= 8f)
        assertEquals(8f, StoryGeometry457.sideMarginDp(393f), 0.001f)
        assertEquals(88, StoryGeometry457.HEIGHT_DP)
    }

    @Test fun morphStoryCapsuleRestsBelowStatus() {
        val f = MorphGeometry.frame(
            s = 0f, expanding = false,
            capsuleWidthDp = 384f, capsuleHeightDp = 88f,
            expandedWidthDp = 384f, expandedHeightDp = 88f,
            pillTopDp = 5f, pillHeightDp = 41f,
            expandedTopDp = 56f, centreX = 214.5f,
            screenWidthDp = 429f, burnOffsetDp = 0f,
            centreShiftDp = 0f, replyActive = false,
            replyTopDp = 0f, pureBlack = false,
            pillContentFactor = 1f, capsuleExitAlpha = 1f,
            capsuleTopDp = 56f, capsuleRadiusDp = 38f)
        assertEquals(56f, f.topDp, 0.001f)
        assertEquals(38f, f.radiusDp, 0.001f)
        assertEquals(384f, f.widthDp, 0.001f)
        assertEquals(88f, f.heightDp, 0.001f)
        assertEquals(22.5f, f.leftDp, 0.001f)
    }

    @Test fun all30QuickStoriesDistinct() {
        val specs = Story457.allQuick()
        assertEquals(30, specs.size)
        assertEquals(30, specs.map { it.id }.distinct().size)
        assertEquals(30, specs.map { it.path }.distinct().size)
        assertEquals(30, specs.map { it.prop }.distinct().size)
        for (spec in specs) {
            assertTrue(spec.durationMs in 2600L..3600L)
            assertTrue(spec.contactT in 0.05f..0.50f)
        }
        // Unlock is key haul/climb/hang, WiFi antennas+switch.
        assertEquals(StoryPath456.KEY_CLIMB_HANG,
            Story457.forEvent(
                CapsuleEvent.DEVICE_UNLOCKED).path)
        assertEquals(StoryProp456.ROUTER_ON,
            Story457.forEvent(
                CapsuleEvent.WIFI_CONNECTED).prop)
        assertEquals(StoryProp456.ROUTER_OFF,
            Story457.forEvent(
                CapsuleEvent.WIFI_DISCONNECTED).prop)
    }

    @Test fun onOffPairsAreInverse() {
        val byId = Story457.allQuick().associateBy { it.id }
        for (spec in byId.values) {
            val inv = spec.inverseId ?: continue
            assertEquals(spec.id, byId[inv]?.inverseId)
            assertTrue(spec.path != byId[inv]?.path)
            assertTrue(spec.prop != byId[inv]?.prop)
        }
        // At least the 10 on/off pairs carry inverses.
        assertTrue(byId.values.count { it.inverseId != null } >= 20)
    }

    @Test fun mechanismInertBeforeContact() {
        val all = Story457.allQuick() + liveSpecs()
        for (spec in all) {
            assertEquals(0f, Story457.mechanismAt(
                spec, spec.contactT - 0.05f), 0.001f)
            assertEquals(0f, Story457.mechanismAt(
                spec, 0f), 0.001f)
            assertEquals(1f, Story457.mechanismAt(
                spec, 1f), 0.001f)
            // Pose stays inside the 88dp stage at all times.
            for (i in 0..20) {
                val pose = Story457.poseAt(
                    spec, spec.durationMs * i / 20L)
                assertTrue(pose.xDp in 90f..195f)
                assertTrue(pose.yDp in -30f..4f)
            }
        }
    }

    private fun liveSpecs(): List<StorySpec457> {
        val cards = listOf(
            CardData(CardType.CHARGING, percent = 50),
            CardData(CardType.CHARGING, percent = 100),
            CardData(CardType.MEDIA, isPlaying = true),
            CardData(CardType.MEDIA, isPlaying = false),
            CardData(CardType.NAVIGATION),
            CardData(CardType.NAVIGATION,
                extra = mapOf("phase" to "REROUTING")),
            CardData(CardType.NAVIGATION,
                extra = mapOf("phase" to "ARRIVED")),
            CardData(CardType.CLOCK,
                extra = mapOf("kind" to "timer")),
            CardData(CardType.CLOCK,
                extra = mapOf("kind" to "stopwatch")),
            CardData(CardType.CLOCK, extra = mapOf(
                "pomodoro" to "true", "pomodoroPhase" to "FOCUS")),
            CardData(CardType.CLOCK, extra = mapOf(
                "pomodoro" to "true", "pomodoroPhase" to "REST")),
            CardData(CardType.CLOCK, extra = mapOf(
                "pomodoro" to "true",
                "pomodoroPhase" to "LONG_REST")),
            CardData(CardType.COUNTDOWN),
            CardData(CardType.SCREEN_RECORDING),
            CardData(CardType.SCREEN_RECORDING,
                extra = mapOf("paused" to "true")),
            CardData(CardType.VOICE),
            CardData(CardType.VOICE,
                extra = mapOf("paused" to "true")),
            CardData(CardType.PROGRESS, percent = 40),
            CardData(CardType.PROGRESS, percent = 100),
            CardData(CardType.PROGRESS, percent = 40,
                extra = mapOf("failed" to "true")),
            CardData(CardType.UNINSTALL),
            CardData(CardType.SPORTS),
            CardData(CardType.GRAVL,
                extra = mapOf("kind" to RestTimerLogic.KIND))
        ) + (0..4).map { stage ->
            CardData(CardType.LIVE_UPDATE,
                extra = mapOf("stageIndex" to stage.toString()))
        }
        return cards.map { card ->
            Story457.forCard(card)
                ?: error("missing live story ${card.type}")
        }
    }

    @Test fun liveVariantsDistinct() {
        val specs = liveSpecs()
        assertEquals(specs.size, specs.map { it.id }.distinct().size)
        assertEquals(specs.size,
            specs.map { it.path }.distinct().size)
        assertEquals(specs.size,
            specs.map { it.prop }.distinct().size)
        assertEquals(3600L, StoryClock457.storyMs(
            CardData(CardType.CHARGING, percent = 50)))
        assertEquals(3200L, StoryClock457.storyMs(
            CardData(CardType.CHARGING, percent = 100)))
    }

    @Test fun redAndControlsHaveNoStory() {
        for (type in listOf(
            CardType.OTP, CardType.PAYMENT, CardType.MYQR,
            CardType.WIDGET, CardType.SCANNER, CardType.IDLE,
            CardType.FLASHLIGHT, CardType.VOLUME,
            CardType.BRIGHTNESS
        )) assertNull("$type", Story457.forCard(
            CardData(type)))
        // Message + call content: RED.
        assertNull(Story457.forCard(CardData(
            CardType.GRAVL, extra = mapOf("kind" to "message"))))
        assertNull(Story457.forCard(CardData(
            CardType.GRAVL, extra = mapOf("call" to "true"))))
        assertNull(Story457.forCard(CardData(
            CardType.TOOLBOX, extra = mapOf("mode" to "pin_entry"))))
        assertNull(Story457.forCard(CardData(
            CardType.TOOLBOX, extra = mapOf("mode" to "scans"))))
        // Rest timer is the only Gravl story.
        assertNotNull(Story457.forCard(CardData(
            CardType.GRAVL,
            extra = mapOf("kind" to RestTimerLogic.KIND))))
    }

    @Test fun batteryExactOldHeights() {
        assertEquals(112, CardType.CHARGING.heightDp)
        assertEquals(84, CardType.CHARGING.condensedDp)
        assertEquals(68, CardType.SCREEN_RECORDING.heightDp)
    }

    @Test fun previewVariantsCycleAll() {
        assertEquals(2, PreviewCatalog457.variantCount("media"))
        assertEquals(3, PreviewCatalog457.variantCount("navigation"))
        assertEquals(5, PreviewCatalog457.variantCount("clock"))
        assertEquals(5, PreviewCatalog457.variantCount("live_update"))
        assertEquals(3, PreviewCatalog457.variantCount(
            "progress_indication"))
        assertEquals(2, PreviewCatalog457.variantCount("charging"))
        for (key in listOf("media", "navigation", "clock",
            "live_update", "progress_indication", "charging",
            "screen_recording", "voice_recorder")) {
            val n = PreviewCatalog457.variantCount(key)
            val seen = (0 until n).map {
                PreviewCatalog457.variantAt(key, it)
            }
            assertEquals((0 until n).toList(), seen)
            assertEquals(0, PreviewCatalog457.variantAt(key, n))
        }
    }
}

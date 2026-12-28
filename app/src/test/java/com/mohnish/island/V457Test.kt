package com.mohnish.island

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/**
 * v4.2.57 story rebuild gates: the audit failures (tiny pet,
 * parked standing, no paw contact, frozen tail, three clocks)
 * are asserted as numbers so they cannot silently return.
 */
class V457Test {

    @Test fun stageGeometry() {
        assertEquals(88, StoryGeometry457.HEIGHT_DP)
        assertEquals(38f, StoryGeometry457.RADIUS_DP, 0.001f)
        assertEquals(66f, StoryGeometry457.PET_DP, 0.001f)
        // Pet 72–78% of stage height.
        assertTrue(StoryGeometry457.PET_DP / 88f in 0.72f..0.78f)
        // Prop 0.75–0.95× pet body height.
        val ratio = StoryGeometry457.PROP_H_DP /
            StoryGeometry457.PET_DP
        assertTrue(ratio in 0.75f..0.95f)
        // Screen-recording width + top margin.
        assertEquals(377f, StoryGeometry457.widthDp(393f), 0.001f)
        assertEquals(320f, StoryGeometry457.widthDp(300f), 0.001f)
        assertEquals(384f, StoryGeometry457.widthDp(500f), 0.001f)
        assertEquals(56f, StoryGeometry457.topDp(48f, 40f), 0.001f)
        assertEquals(60f, StoryGeometry457.topDp(40f, 52f), 0.001f)
        assertEquals(8f, StoryGeometry457.sideMarginDp(393f), 0.001f)
        // Strip-relative scene: balanced margins, no empty
        // left third at any expanded width.
        for (w in listOf(320f, 344f, 360f, 384f)) {
            val f = StoryGeometry457.occupiedFraction(w)
            assertTrue("$w -> $f", f in 0.84f..0.93f)
            val left = StoryGeometry457.sceneLeftDp(w)
            val right = w - left -
                StoryGeometry457.sceneWidthDp(w)
            assertEquals("$w margins", left, right, 0.001f)
        }
        // Label safe-zone: pet head never enters it.
        assertTrue(
            StoryGeometry457.START_CX - 26f >=
                StoryGeometry457.LABEL_W_DP)
        // Paw contact in the centre band of a 344 strip.
        val pawFrac = (StoryGeometry457.sceneLeftDp(344f) +
            StoryGeometry457.PAW_X *
            StoryGeometry457.sceneScale(344f)) / 344f
        assertTrue("paw $pawFrac", pawFrac in 0.55f..0.70f)
    }

    @Test fun everyStoryTravelsAndContacts() {
        val all = Story457.all()
        assertEquals(58, all.size)
        for (spec in all) {
            assertTrue(
                "${spec.id} travel ${spec.travelDp}",
                spec.travelDp >= 52f)
            // Measured pose travel, not just layout constants.
            var minX = Float.MAX_VALUE
            var maxX = -Float.MAX_VALUE
            var step = 0L
            while (step <= spec.durationMs) {
                val pose = Story457.poseAt(spec, step)
                minX = minOf(minX, pose.xDp)
                maxX = maxOf(maxX, pose.xDp)
                step += 40L
            }
            assertTrue(
                "${spec.id} pose travel ${maxX - minX}",
                maxX - minX >= 42f)
            assertTrue(
                "${spec.id} contact gap " +
                    Story457.contactGapDp(spec),
                Story457.contactGapDp(spec) <= 4.01f)
            assertTrue(spec.durationMs in 2600L..3600L)
        }
    }

    @Test fun mechanismTwoStepsInertBeforeContact() {
        for (spec in Story457.all()) {
            assertEquals(
                spec.id, 0f,
                Story457.mechanismAt(spec, 0f), 0.001f)
            assertEquals(
                spec.id, 0f,
                Story457.mechanismAt(
                    spec, spec.contactT - 0.02f), 0.001f)
            // Step 1 lands at half, re-grip holds, step 2 ends.
            assertEquals(
                spec.id, 0.5f,
                Story457.mechanismAt(spec, spec.step1EndT),
                0.001f)
            val midHold =
                (spec.step1EndT + spec.step2StartT) / 2f
            assertEquals(
                spec.id, 0.5f,
                Story457.mechanismAt(spec, midHold), 0.001f)
            assertEquals(
                spec.id, 1f,
                Story457.mechanismAt(spec, spec.workEndT),
                0.001f)
            assertEquals(
                spec.id, 1f,
                Story457.mechanismAt(spec, 1f), 0.001f)
            // Both steps actually move.
            val s1a = Story457.mechanismAt(
                spec, spec.contactT + 0.02f)
            val s1b = Story457.mechanismAt(
                spec, spec.step1EndT - 0.02f)
            val s2a = Story457.mechanismAt(
                spec, spec.step2StartT + 0.02f)
            val s2b = Story457.mechanismAt(
                spec, spec.workEndT - 0.02f)
            assertTrue(spec.id, s1b > s1a && s2b > s2a)
        }
    }

    @Test fun noStaticStandingNoFrozenTail() {
        for (spec in Story457.all()) {
            val poses = (0..40).map { i ->
                Story457.poseAt(
                    spec, spec.durationMs * i / 40L)
            }
            // Tail/appendage follow-through always alive.
            val tailRange = poses.maxOf { it.tailDeg } -
                poses.minOf { it.tailDeg }
            assertTrue("${spec.id} tail $tailRange", tailRange > 8f)
            val appRange = poses.maxOf { it.appendageDeg } -
                poses.minOf { it.appendageDeg }
            assertTrue("${spec.id} appendage", appRange > 6f)
            // No 3-sample (~200ms+) window is fully still.
            for (i in 0 until poses.size - 3) {
                val window = poses.subList(i, i + 4)
                val motion = listOf(
                    window.maxOf { it.xDp } -
                        window.minOf { it.xDp },
                    window.maxOf { it.yDp } -
                        window.minOf { it.yDp },
                    window.maxOf { it.leanDeg } -
                        window.minOf { it.leanDeg },
                    window.maxOf { it.squash } -
                        window.minOf { it.squash },
                    window.maxOf { it.tailDeg } -
                        window.minOf { it.tailDeg },
                    window.maxOf { it.pawXD } -
                        window.minOf { it.pawXD },
                    window.maxOf { it.pawYD } -
                        window.minOf { it.pawYD }
                ).max()
                assertTrue(
                    "${spec.id} still window $i motion $motion",
                    motion > 0.15f)
            }
            // Gaze leads to prop, returns to camera at payoff;
            // expression changes across the story.
            assertTrue(spec.id, poses.first().gazeX > 0.5f)
            assertTrue(
                spec.id, abs(poses.last().gazeX) < 0.2f)
            assertTrue(
                spec.id,
                poses.map { it.expression }.distinct().size >= 2)
            // Anticipation squash + work effort exist.
            assertTrue(
                spec.id, poses.maxOf { it.squash } > 0.05f)
            assertTrue(spec.id, poses.any { it.effort > 0f })
        }
    }

    @Test fun distinctRealWorkAndInversePairs() {
        val quick = Story457.allQuick()
        val live = Story457.allLive()
        assertEquals(30, quick.size)
        assertEquals(28, live.size)
        for (specs in listOf(quick, live)) {
            assertEquals(
                specs.size, specs.map { it.id }.distinct().size)
            assertEquals(
                specs.size, specs.map { it.path }.distinct().size)
            assertEquals(
                specs.size, specs.map { it.prop }.distinct().size)
        }
        // Physical verbs + staging modes actually vary.
        assertTrue(
            Story457.all().map { it.verb }.distinct().size >= 8)
        assertTrue(
            Story457.all().map { it.mode }.distinct().size >= 4)
        val byId = quick.associateBy { it.id }
        var pairs = 0
        for (spec in quick) {
            val inv = spec.inverseId?.let { byId[it] } ?: continue
            pairs++
            assertEquals(spec.id, inv.inverseId)
            assertTrue(spec.path != inv.path)
            assertTrue(spec.prop != inv.prop)
            // Reverse operation: verb, staging or pull
            // direction differs (never the same animation).
            assertTrue(
                "${spec.id}/${inv.id}",
                spec.verb != inv.verb ||
                    spec.mode != inv.mode ||
                    spec.pullDir != inv.pullDir)
        }
        assertTrue(pairs >= 20)
    }

    @Test fun redAndControlsHaveNoStory() {
        for (type in listOf(
            CardType.OTP, CardType.PAYMENT, CardType.MYQR,
            CardType.WIDGET, CardType.SCANNER, CardType.IDLE,
            CardType.FLASHLIGHT, CardType.VOLUME,
            CardType.BRIGHTNESS, CardType.TOOLBOX
        )) assertNull("$type", Story457.forCard(CardData(type)))
        // Message + call content: RED, no pet.
        assertNull(Story457.forCard(CardData(
            CardType.GRAVL, extra = mapOf("kind" to "message"))))
        assertNull(Story457.forCard(CardData(
            CardType.GRAVL, extra = mapOf("call" to "true"))))
        assertNull(Story457.forCard(CardData(
            CardType.GRAVL,
            extra = mapOf("callState" to "incoming"))))
        assertNotNull(Story457.forCard(CardData(
            CardType.GRAVL,
            extra = mapOf("kind" to RestTimerLogic.KIND))))
    }

    @Test fun singleClockDurationIsStory() {
        for (card in Story457.liveCatalogueCards()) {
            val spec = Story457.forCard(card)!!
            assertEquals(
                StoryClock457.MORPH_IN_MS + spec.durationMs,
                StoryClock457.deadlineElapsedMs(card, 10_000L) -
                    10_000L)
            assertEquals(
                StoryClock457.MORPH_IN_MS +
                    spec.durationMs + 1400L,
                StoryClock457.previewAutoCloseMs(card))
        }
        for (event in CapsuleEvent.entries) {
            assertEquals(
                StoryClock457.MORPH_IN_MS +
                    Story457.forEvent(event).durationMs,
                StoryClock457.quickStoryMs(event))
        }
        // Morph-in offset: opening held, then story runs.
        assertEquals(0L, StoryClock457.storyElapsedMs(100L))
        assertEquals(
            0L,
            StoryClock457.storyElapsedMs(
                StoryClock457.MORPH_IN_MS))
        assertEquals(
            500L,
            StoryClock457.storyElapsedMs(
                StoryClock457.MORPH_IN_MS + 500L))
        // Frozen-spec lookup round-trips every story.
        for (spec in Story457.all()) {
            assertEquals(spec.id, Story457.byId(spec.id)?.id)
        }
        assertNull(Story457.byId("nope"))
        assertNull(Story457.byId(null))
    }

    @Test fun previewCatalogueCoversAllQuickAndLive() {
        // Quick: row preview taps reach every one of the 30.
        val reached = mutableSetOf<CapsuleEvent>()
        for (row in CAPSULE_ROWS) {
            for (tap in 0..5) {
                CapsulePreviewCycle454.eventFor(row.keys, tap)
                    ?.let { reached.add(it) }
            }
        }
        assertEquals(CapsuleEvent.entries.toSet(), reached)
        // Live: preview keys cycle through every live story.
        val liveIds = Story457.allLive().map { it.id }.toSet()
        val previewIds = PreviewCatalog457.liveKeyStoryIds
            .values.flatten().toSet()
        assertEquals(liveIds, previewIds)
        for ((key, ids) in PreviewCatalog457.liveKeyStoryIds) {
            assertEquals(
                key, ids.size,
                PreviewCatalog457.variantCount(key))
            val seen = (0 until ids.size).map {
                PreviewCatalog457.variantAt(key, it)
            }
            assertEquals(key, (0 until ids.size).toList(), seen)
        }
    }

    @Test fun collapsedActionDiffersFromStoryWork() {
        for (card in Story457.liveCatalogueCards()) {
            val choreo = PetChoreo454.forCard(card)
            val expanded = choreo.expandedWork
            val pill = choreo.pillWork
            if (expanded != null && pill != null) {
                assertTrue(
                    "${card.type} $expanded vs $pill",
                    expanded != pill)
            }
        }
    }

    @Test fun batteryExactOldHeightsKept() {
        assertEquals(112, CardType.CHARGING.heightDp)
        assertEquals(84, CardType.CHARGING.condensedDp)
        assertEquals(68, CardType.SCREEN_RECORDING.heightDp)
    }

    @Test fun sparklesRationedAndPropScaleSystem() {
        for (spec in Story457.all()) {
            assertTrue(
                spec.id,
                Story457.sparkleCount(spec) in 0..3)
            val scale = Story457.propScale(spec.prop)
            assertTrue("${spec.id} propScale $scale",
                scale in 0.9f..1.2f)
        }
        // Worried/sleepy/calm never celebrate.
        for (id in listOf("low5", "dnd_on", "wifi_off")) {
            assertEquals(
                id, 0,
                Story457.sparkleCount(Story457.byId(id)!!))
        }
    }

    @Test fun voltageUnitBands() {
        assertEquals(4f, WattageLogic.voltageVolts(4)!!, 0.001f)
        assertEquals(4.2f, WattageLogic.voltageVolts(42)!!, 0.001f)
        assertEquals(4.2f, WattageLogic.voltageVolts(420)!!, 0.001f)
        assertEquals(
            4.2f, WattageLogic.voltageVolts(4200)!!, 0.001f)
        assertEquals(
            8.4f, WattageLogic.voltageVolts(8400)!!, 0.001f)
        // Gaps / nonsense rejected, never guessed.
        for (raw in listOf(0, 2, 11, 24, 101, 249, 1001,
            2499, 10001, -4200)) {
            assertNull("$raw", WattageLogic.voltageVolts(raw))
        }
    }
}

package com.mohnish.island

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Piku owner flow (2026-12-26): story strip on arrival
 * -> collapsed 136x41 pill (different face) -> tap ->
 * original expanded card, pet-free. Quick story -> gone.
 * OTP/payment/call preempt instantly, never get a pet.
 */
class PikuPetTest {

    @Test fun springC_benchmarkValues() {
        assertEquals(0.86f, PikuPetLogic.SPRING_DAMPING, 0f)
        assertEquals(300f, PikuPetLogic.SPRING_STIFFNESS, 0f)
    }

    @Test fun speed_125x_keepsAll96Frames() {
        assertEquals(1.25f, PikuPetLogic.SPEED, 0f)
        assertEquals(96, PikuPetLogic.FRAME_COUNT)
        assertEquals(33L, PikuPetLogic.frameMs)
        assertEquals(3168L, PikuPetLogic.durationMs)
        assertEquals(95, PikuPetLogic.SETTLE_FRAME)
        // Arrival -> collapsed = morph-in + animation.
        assertEquals(280L + 3168L, PikuPetLogic.storyTotalMs)
    }

    @Test fun playbackSequence_fullInMiniAndMax() {
        // Regression 2026-12-27: Mini tail-truncated
        // charging to frames 71..95 (plug already in),
        // so only the plug part showed. Sequence is
        // the full segment at every placement now.
        val charging = PetStoryRegistry.chargingSource
        val seq = PikuPetLogic.playbackSequence(charging)
        assertEquals(96, seq.size)
        assertEquals(0, seq.first())
        assertEquals(95, seq.last())
        assertEquals((0..95).toList(), seq)
        // Every enabled frame clip: full segment,
        // reverse clips fully reversed (pet leaves).
        for (spec in PetStoryRegistry.allSpecs.filter {
            it.alertId in PetStoryRegistry.ENABLED_ALERTS
        }) {
            val src = spec.source as?
                PetStorySource.Frames ?: continue
            val s = PikuPetLogic.playbackSequence(src)
            assertEquals(spec.alertId, src.segmentCount,
                s.size)
            if (src.reverse) {
                assertEquals(src.segmentEnd, s.first())
                assertEquals(src.startFrame, s.last())
            } else {
                assertEquals(src.startFrame, s.first())
                assertEquals(src.segmentEnd, s.last())
            }
        }
    }

    @Test fun frameAsset_names() {
        assertEquals("piku_charging/frame_000.webp",
            PikuPetLogic.frameAsset(0))
        assertEquals("piku_charging/frame_095.webp",
            PikuPetLogic.frameAsset(95))
        assertEquals("piku_charging/frame_095.webp",
            PikuPetLogic.frameAsset(999))
    }

    @Test fun storyStrip_balancedFull_pikuLarge() {
        // Panorama ratio fills the strip: no empty band.
        assertEquals(85.0f,
            PikuPetLogic.storyHeightDp(344f), 0.1f)
        assertEquals(79.1f,
            PikuPetLogic.storyHeightDp(320f), 0.1f)
        // Piku stands ~75dp in a 344dp strip (large).
        assertTrue(
            PikuPetLogic.storyPikuHeightDp(344f) >= 72f)
        assertTrue(
            PikuPetLogic.storyPikuHeightDp(320f) >= 68f)
    }

    @Test fun collapsedFace_differentFromStorySettle() {
        assertTrue(PikuPetLogic.COLLAPSED_FACE_FRAME !=
            PikuPetLogic.SETTLE_FRAME)
        assertEquals(30, PikuPetLogic.COLLAPSED_FACE_DP)
        // Head crop stays inside the frame.
        assertTrue(PikuPetLogic.FACE_CROP_X_PX +
            PikuPetLogic.FACE_CROP_SIZE_PX <=
            PikuPetLogic.FRAME_W_PX)
        assertTrue(PikuPetLogic.FACE_CROP_Y_PX +
            PikuPetLogic.FACE_CROP_SIZE_PX <=
            PikuPetLogic.FRAME_H_PX)
    }

    @Test fun registry_onlyTruthfulStatesPlay() {
        fun card(type: CardType, isOn: Boolean = false,
            isPlaying: Boolean = false,
            extra: Map<String, String> = emptyMap()) =
            CardData(type = type, isOn = isOn,
                isPlaying = isPlaying, extra = extra)
        assertTrue(PikuPetLogic.liveStoryEligible(
            card(CardType.CHARGING, isOn = true)))
        assertTrue(PikuPetLogic.liveStoryEligible(
            card(CardType.MEDIA, isPlaying = true)))
        assertTrue(PikuPetLogic.quickStoryEligible(
            CapsuleEvent.USB_MOUNTED))
        assertTrue(PikuPetLogic.quickStoryEligible(
            CapsuleEvent.HEADPHONES_CONNECTED))
        assertTrue(PikuPetLogic.collapsedFaceEligible(
            card(CardType.MEDIA, isPlaying = true)))
        // No truthful state = exact old behaviour.
        assertFalse(PikuPetLogic.liveStoryEligible(
            card(CardType.CHARGING, isOn = false)))
        assertFalse(PikuPetLogic.liveStoryEligible(
            card(CardType.NAVIGATION, extra = mapOf(
                "maneuver" to "STRAIGHT",
                "phase" to "GUIDING"))))
    }

    @Test fun otpPaymentCall_neverPet_alwaysPreempt() {
        assertTrue(PikuPetLogic.isPreemptType(
            CardType.OTP, isCall = false))
        assertTrue(PikuPetLogic.isPreemptType(
            CardType.PAYMENT, isCall = false))
        assertTrue(PikuPetLogic.isPreemptType(
            CardType.GRAVL, isCall = true))
        assertFalse(PikuPetLogic.liveStoryEligible(
            CardData(type = CardType.OTP)))
        assertFalse(PikuPetLogic.liveStoryEligible(
            CardData(type = CardType.PAYMENT)))
        assertFalse(PikuPetLogic.liveStoryEligible(
            CardData(type = CardType.GRAVL,
                extra = mapOf("call" to "true"))))
        assertFalse(PikuPetLogic.liveStoryEligible(
            CardData(type = CardType.GRAVL, extra = mapOf(
                "msgCount" to "1", "private" to "true"))))
    }

    private fun start(
        petOn: Boolean = true,
        card: CardData = CardData(
            type = CardType.CHARGING, isOn = true),
        isNew: Boolean = true,
        isCurrent: Boolean = true,
        expanded: Boolean = false,
        sheet: Boolean = false,
        reply: Boolean = false,
        capsule: Boolean = false
    ) = PikuPetLogic.shouldStartLiveStory(
        petOn, card, isNew, isCurrent,
        expanded, sheet, reply, capsule)

    @Test fun liveStory_startContract() {
        assertTrue(start())
        // Pet OFF: byte-identical old behaviour.
        assertFalse(start(petOn = false))
        // Percent/watt updates never replay the story.
        assertFalse(start(isNew = false))
        assertFalse(start(isCurrent = false))
        assertFalse(start(expanded = true))
        assertFalse(start(sheet = true))
        assertFalse(start(reply = true))
        assertFalse(start(capsule = true))
        assertFalse(start(
            card = CardData(type = CardType.OTP)))
    }

    @Test fun quickStory_startContract() {
        assertTrue(PikuPetLogic.shouldStartQuickStory(
            petOn = true,
            CapsuleEvent.USB_MOUNTED, expanded = false))
        assertFalse(PikuPetLogic.shouldStartQuickStory(
            petOn = false,
            CapsuleEvent.USB_MOUNTED, expanded = false))
        assertFalse(PikuPetLogic.shouldStartQuickStory(
            petOn = true,
            CapsuleEvent.USB_MOUNTED, expanded = true))
        assertTrue(PikuPetLogic.shouldStartQuickStory(
            petOn = true,
            CapsuleEvent.HEADPHONES_CONNECTED, expanded = false))
    }

    @Test fun lru_evictsOldest_recyclesEvicted() {
        val recycled = mutableListOf<String>()
        val c = PikuLruCache<String>(4) { recycled.add(it) }
        for (i in 0..5) c.put(i, "f$i")
        assertEquals(4, c.size)
        assertEquals(listOf("f0", "f1"), recycled)
        assertNull(c.get(0))
        assertEquals("f5", c.get(5))
    }

    @Test fun lru_neverRecyclesPinnedDisplayedFrame() {
        val recycled = mutableListOf<String>()
        val c = PikuLruCache<String>(4) { recycled.add(it) }
        c.put(0, "f0"); c.pin(0)
        // Prefetch runs far ahead of the displayed frame.
        for (i in 1..10) c.put(i, "f$i")
        assertTrue("displayed frame recycled!",
            "f0" !in recycled)
        assertEquals("f0", c.get(0))
        assertTrue(c.size <= 4)
    }

    @Test fun lru_clearRecyclesAllButPinned_returnsPinned() {
        val recycled = mutableListOf<String>()
        val c = PikuLruCache<String>(4) { recycled.add(it) }
        for (i in 0..3) c.put(i, "f$i")
        c.pin(2)
        val pinned = c.clear()
        assertEquals("f2", pinned)
        assertEquals(setOf("f0", "f1", "f3"),
            recycled.toSet())
        assertEquals(0, c.size)
        assertNull(c.pinned)
    }

    @Test fun lru_preemptClearStress_noCrashBounded() {
        // Regression 2026-12-26: preempt (gravl) clear
        // raced focal scan/draw and recycled a bitmap
        // mid-getPixel. Production cache now drops
        // references only; hammer put/pin/clear from
        // several threads and assert bounded + no throw.
        val c = PikuLruCache<String>(4) { }
        val threads = (0 until 4).map { t ->
            Thread {
                repeat(250) { i ->
                    c.put((t * 250 + i) % 96, "f$i")
                    c.pin(i % 96)
                    c.get(i % 96)
                    if (i % 17 == 0) c.clear()
                }
            }
        }
        threads.forEach { it.start() }
        threads.forEach { it.join(10_000) }
        assertTrue(c.size <= 4)
        c.clear(); assertEquals(0, c.size)
    }

    @Test fun lru_repeatedCycles_leaveNothingBehind() {
        val recycled = mutableListOf<String>()
        repeat(20) { cycle ->
            val c = PikuLruCache<String>(4) {
                recycled.add(it)
            }
            for (i in 0 until 96) {
                c.put(i, "c$cycle-f$i"); c.pin(i)
            }
            val pinned = c.clear()
            if (pinned != null) recycled.add(pinned)
            assertEquals(0, c.size)
        }
        // Every frame of every cycle recycled exactly once:
        // no leak, no double-recycle.
        assertEquals(20 * 96, recycled.size)
        assertEquals(recycled.size, recycled.toSet().size)
    }
}

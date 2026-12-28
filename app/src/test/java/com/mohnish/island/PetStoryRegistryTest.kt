package com.mohnish.island

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Final integration registry + ChatGPT QA contract:
 * catalogue completeness (hosts + variants), only
 * truthful assets play, split segments enforced,
 * OTP/payment/private/MyQR/scanner/call never get a
 * pet, updates/repeats never restart, wave untouched.
 */
class PetStoryRegistryTest {

    private val reg = PetStoryRegistry
    private fun spec(id: String) = reg.spec(id)!!

    @Test fun catalogue_coversEveryHostAndVariant() {
        // 22 CardTypes (29 live variants + alarm planned)
        // + call + 10 never surfaces... live total 40,
        // quick 30.
        assertEquals(40, reg.liveSpecs.size)
        assertEquals(30, reg.quickSpecs.size)
        assertEquals(70, reg.allSpecs.size)
        assertEquals(70,
            reg.allSpecs.map { it.alertId }.toSet().size)
        CardType.entries.forEach { type ->
            assertTrue(type.key, reg.liveSpecs.any {
                it.hostKey == type.key })
        }
        CapsuleEvent.entries.forEach {
            assertTrue(it.name, reg.specFor(it) != null)
        }
        assertEquals(emptyList<String>(), reg.validate())
    }

    @Test fun readySet_everyTruthfulAlert() {
        val ready = reg.allSpecs.filter { it.isReady }
            .map { it.alertId }.toSet()
        val expectedLive = setOf(
            "charging", "media", "media_paused",
            "gravl_message", "gravl_notification",
            "gravl_rest", "navigation", "navigation_left",
            "clock_timer", "clock_timer_finish",
            "clock_stopwatch", "clock_pomodoro",
            "clock_pomodoro_break", "screen_recording",
            "screen_recording_paused", "sports_score",
            "sports_finished", "voice_recorder",
            "voice_recorder_paused", "progress_indication",
            "progress_complete", "app_uninstalled",
            "live_update_delivery",
            "live_update_delivery_arriving",
            "live_update_delivery_done", "live_update_ride",
            "live_update_ride_arrived", "countdown")
        assertEquals(expectedLive,
            ready.filter {
                reg.spec(it)!!.kind == PetStoryKind.LIVE
            }.toSet())
        // Every quick event is READY (frames or poster).
        assertEquals(30, reg.quickSpecs.count { it.isReady })
        // Alarm is the one PLANNED live variant: clip
        // exists but no ringing producer in catalogue.
        assertEquals(PetStoryStatus.PLANNED,
            spec("clock_alarm").status)
        assertNull(spec("clock_alarm").source)
    }

    @Test fun chargingSpec_landscapeSwapFlowUnchanged() {
        val s = spec("charging")
        assertEquals(PikuPetLogic.storyTotalMs, s.totalMs)
        assertEquals(3448L, s.totalMs)
        val src = s.source as PetStorySource.Frames
        assertEquals("piku_charging", src.assetDir)
        assertEquals(96, src.frameCount)
        assertEquals("piku_charging/frame_095.webp",
            src.frameAsset(999))
        assertEquals(PetStoryExit.TO_COLLAPSED_PILL, s.exit)
        val face = s.collapsedFace as
            PetCollapsedFace.FrameCrop
        assertTrue(face.frame != src.settleFrame)
        // USB now has its own plug clip, exits gone.
        val usb = spec("usb_mounted")
        assertEquals("piku_usb_mounted",
            (usb.source as PetStorySource.Frames).assetDir)
        assertEquals(PetStoryExit.GONE, usb.exit)
        val usbOff = spec("usb_unmounted")
        assertTrue((usbOff.source as
            PetStorySource.Frames).reverse)
    }

    @Test fun splitSegments_truthfulRanges() {
        fun src(id: String) =
            spec(id).source as PetStorySource.Frames
        // Timer sparkle only at finish.
        assertEquals(27, src("clock_timer").segmentEnd)
        assertEquals(24, src("clock_timer_finish").startFrame)
        // Record red disc only while recording.
        assertEquals(11,
            src("screen_recording_paused").segmentEnd)
        assertEquals(35, src("screen_recording").segmentEnd)
        // Media disc only while playing.
        assertEquals(14, src("media_paused").segmentEnd)
        // Sports celebrate only when finished.
        assertEquals(13, src("sports_score").segmentEnd)
        assertEquals(29, src("sports_finished").segmentEnd)
        // Download scrub excludes lid-pop; complete owns it.
        assertTrue(src("progress_indication").scrub)
        assertEquals(28,
            src("progress_indication").segmentEnd)
        assertEquals(31, src("progress_complete").segmentEnd)
        assertEquals(0, src("progress_indication")
            .scrubFrame(0f))
        assertEquals(14, src("progress_indication")
            .scrubFrame(0.5f))
        assertEquals(28, src("progress_indication")
            .scrubFrame(1f))
        // Delivery/ride segment = stage, no early present.
        assertEquals(20,
            src("live_update_delivery").segmentEnd)
        assertEquals(31,
            src("live_update_delivery_done").startFrame)
        assertEquals(27, src("live_update_ride").segmentEnd)
        assertEquals(28,
            src("live_update_ride_arrived").startFrame)
        // Nav left is the mirrored clip.
        assertTrue(src("navigation_left").mirrorX)
        assertFalse(src("navigation").mirrorX)
        // Quick off-events reverse the on clip.
        listOf("wifi_disconnected",
            "headphones_disconnected",
            "airplane_mode_off", "vpn_disabled",
            "usb_unmounted").forEach {
            assertTrue(it, src(it).reverse)
            assertEquals(it, listOf(
                src(it).segmentEnd downTo 0).flatten()
                .take(1), src(it).frameSequence().take(1))
        }
    }

    @Test fun selector_stateGates() {
        fun card(
            type: CardType, extra: Map<String, String> =
                emptyMap(), percent: Int = -1,
            isPlaying: Boolean = false, isOn: Boolean = false,
            pkg: String = "", progress: Float = -1f,
            title: String = ""
        ) = CardData(type = type, extra = extra,
            percent = percent, isPlaying = isPlaying,
            isOn = isOn, packageName = pkg,
            progress = progress, title = title)
        fun id(c: CardData) = reg.specForCard(c)?.alertId
        assertEquals("media", id(card(CardType.MEDIA,
            isPlaying = true)))
        assertEquals("media_paused", id(card(CardType.MEDIA)))
        assertEquals("gravl_message", id(card(CardType.GRAVL,
            mapOf("msgCount" to "2"))))
        assertEquals("gravl_notification",
            id(card(CardType.GRAVL, mapOf("msgCount" to "0"))))
        assertEquals("gravl_rest", id(card(CardType.GRAVL,
            mapOf("kind" to RestTimerLogic.KIND))))
        // Private message: no pet, ever.
        assertNull(id(card(CardType.GRAVL, mapOf(
            "msgCount" to "1", "private" to "true"))))
        assertNull(id(card(CardType.GRAVL, mapOf(
            "msgCount" to "1", "redacted" to "true"))))
        // Nav direction truth.
        assertEquals("navigation", id(card(
            CardType.NAVIGATION, mapOf(
                "maneuver" to "RIGHT", "phase" to "GUIDING"))))
        assertEquals("navigation_left", id(card(
            CardType.NAVIGATION, mapOf(
                "maneuver" to "SLIGHT_LEFT",
                "phase" to "GUIDING"))))
        assertNull(id(card(CardType.NAVIGATION, mapOf(
            "maneuver" to "STRAIGHT", "phase" to "GUIDING"))))
        assertNull(id(card(CardType.NAVIGATION, mapOf(
            "maneuver" to "ROUNDABOUT",
            "phase" to "GUIDING"))))
        assertNull(id(card(CardType.NAVIGATION, mapOf(
            "maneuver" to "RIGHT", "phase" to "ARRIVED"))))
        assertNull(id(card(CardType.NAVIGATION, mapOf(
            "maneuver" to "UNKNOWN", "phase" to "GUIDING"))))
        // Clock variants + paused gates.
        assertEquals("clock_timer", id(card(CardType.CLOCK,
            mapOf("kind" to "timer", "paused" to "false"))))
        assertEquals("clock_timer_finish",
            id(card(CardType.CLOCK, mapOf(
                "kind" to "timer", "timerState" to "zero"))))
        assertNull(id(card(CardType.CLOCK, mapOf(
            "kind" to "timer", "paused" to "true"))))
        assertEquals("clock_stopwatch",
            id(card(CardType.CLOCK,
                mapOf("kind" to "stopwatch"))))
        assertEquals("clock_pomodoro", id(card(
            CardType.CLOCK, mapOf("pomodoro" to "true",
                "pomoPhase" to "FOCUS"))))
        assertEquals("clock_pomodoro_break", id(card(
            CardType.CLOCK, mapOf("pomodoro" to "true",
                "pomoPhase" to "REST"))))
        // Recording truth.
        assertEquals("screen_recording", id(card(
            CardType.SCREEN_RECORDING, isOn = true)))
        assertEquals("screen_recording_paused", id(card(
            CardType.SCREEN_RECORDING,
            mapOf("paused" to "true"))))
        assertNull(id(card(CardType.VOICE,
            mapOf("saved" to "true"))))
        // Download truth.
        assertEquals("progress_indication", id(card(
            CardType.PROGRESS, percent = 45)))
        assertEquals("progress_complete", id(card(
            CardType.PROGRESS, percent = 100)))
        assertNull(id(card(CardType.PROGRESS,
            mapOf("failed" to "true"), percent = 62)))
        assertNull(id(card(CardType.PROGRESS, percent = -1)))
        // Delivery vs ride by package + stage.
        assertEquals("live_update_delivery", id(card(
            CardType.LIVE_UPDATE,
            mapOf("stageIndex" to "2"),
            pkg = "in.swiggy.android")))
        assertEquals("live_update_delivery_done", id(card(
            CardType.LIVE_UPDATE,
            mapOf("stageIndex" to "4"),
            pkg = "in.swiggy.android")))
        assertEquals("live_update_ride", id(card(
            CardType.LIVE_UPDATE,
            mapOf("stageIndex" to "2"), pkg = "com.ubercab")))
        assertEquals("live_update_ride_arrived", id(card(
            CardType.LIVE_UPDATE,
            mapOf("stageIndex" to "4"), pkg = "com.ubercab")))
        // Never set.
        assertNull(id(card(CardType.OTP)))
        assertNull(id(card(CardType.PAYMENT)))
        assertNull(id(card(CardType.MYQR)))
        assertNull(id(card(CardType.SCANNER)))
        assertNull(id(card(CardType.GRAVL,
            mapOf("call" to "true", "msgCount" to "1"))))
        assertNull(id(card(CardType.FLASHLIGHT, isOn = true)))
        assertNull(id(card(CardType.CHARGING, isOn = false)))
        assertEquals("charging", id(card(
            CardType.CHARGING, isOn = true, percent = 56)))
    }

    @Test fun label_neverPrivateContent() {
        val msg = CardData(type = CardType.GRAVL,
            title = "Secret Sender", body = "secret body",
            extra = mapOf("msgCount" to "1"))
        val label = reg.labelFor(msg, spec("gravl_message"))
        assertEquals("Message", label)
        assertFalse(label.contains("Secret"))
    }

    @Test fun neverSet_otpPaymentCallMyQrScanner() {
        listOf("otp", "payment", "call").forEach {
            assertEquals(it, PetStoryStatus.NEVER_PREEMPT,
                spec(it).status)
            assertNull(spec(it).source)
        }
        listOf("myqr", "scanner", "toolbox", "idle",
            "volume", "brightness", "flashlight", "widget")
            .forEach {
                assertEquals(it,
                    PetStoryStatus.NEVER_SURFACE,
                    spec(it).status)
                assertNull(spec(it).source)
            }
        assertEquals("call",
            reg.specFor(CardType.GRAVL, isCall = true)
                ?.alertId)
    }

    @Test fun transitions_neverAlertsKillPlayingStory() {
        val playing = spec("charging")
        listOf("otp", "payment", "call", "myqr", "scanner")
            .forEach { id ->
                assertEquals(id,
                    PetStoryRegistry.ArrivalAction
                        .CANCEL_AND_NONE,
                    reg.decideArrival(
                        petOn = true, incoming = spec(id),
                        playing = playing, isNewCard = true))
            }
        assertEquals(
            PetStoryRegistry.ArrivalAction.CANCEL_AND_NONE,
            reg.decideArrival(
                petOn = true, incoming = spec("gravl_message"),
                playing = playing, isNewCard = true,
                incomingPrivate = true))
        assertTrue(reg.isPrivate(mapOf("private" to "true")))
        assertTrue(reg.isPrivate(mapOf("redacted" to "true")))
        assertFalse(reg.isPrivate(mapOf("call" to "true")))
        assertEquals(PetStoryRegistry.ArrivalAction.NONE,
            reg.decideArrival(
                petOn = true, incoming = spec("otp"),
                playing = null, isNewCard = true))
    }

    @Test fun liveUpdatesAndRepeats_neverRestart_coalesce() {
        val charging = spec("charging")
        assertEquals(
            PetStoryRegistry.ArrivalAction.KEEP_PLAYING,
            reg.decideArrival(
                petOn = true, incoming = charging,
                playing = charging, isNewCard = false))
        assertEquals(
            PetStoryRegistry.ArrivalAction.KEEP_PLAYING,
            reg.decideArrival(
                petOn = true, incoming = charging,
                playing = charging, isNewCard = true,
                isRepeatOfPlaying = true))
        assertEquals(PetStoryRegistry.ArrivalAction.NONE,
            reg.decideArrival(
                petOn = true, incoming = charging,
                playing = null, isNewCard = false))
        assertEquals(PetStoryRegistry.ArrivalAction.START,
            reg.decideArrival(
                petOn = true, incoming = charging,
                playing = null, isNewCard = true))
        assertEquals(PetStoryRegistry.ArrivalAction.NONE,
            reg.decideArrival(
                petOn = false, incoming = charging,
                playing = null, isNewCard = true))
    }

    @Test fun arbitration_quickPreemptsLive() {
        val charging = spec("charging")
        val usb = spec("usb_mounted")
        assertTrue(reg.canPreempt(usb, charging))
        assertFalse(reg.canPreempt(charging, usb))
        assertTrue(reg.canPreempt(spec("otp"), usb))
        assertFalse(reg.canPreempt(spec("clock_alarm"),
            charging))
    }

    @Test fun stateTruthful_everyReadySpecHasRealGate() {
        reg.allSpecs.filter { it.isReady }.forEach {
            assertTrue(it.alertId, it.stateGate.isNotBlank())
            assertTrue(it.alertId, it.totalMs > 0)
        }
        assertTrue(spec("charging").stateGate
            .contains("BatterySource"))
        assertTrue(spec("bluetooth_connected").stateGate
            .contains("STATE_CONNECTED"))
        // Procedural off-states never carry success overlay.
        listOf("bluetooth_disconnected",
            "hotspot_disabled").forEach {
            val src = spec(it).source as
                PetStorySource.Procedural
            assertEquals(it, ProceduralOverlay.NONE,
                src.overlay)
            assertTrue(it, src.desaturate)
        }
        assertEquals(ProceduralOverlay.ARCS,
            (spec("bluetooth_connected").source as
                PetStorySource.Procedural).overlay)
    }

    @Test fun waveCard_noSpecTouchesExpanded() {
        reg.allSpecs.forEach {
            if (it.kind == PetStoryKind.QUICK) {
                assertEquals(it.alertId, PetStoryExit.GONE,
                    it.exit)
                assertEquals(it.alertId,
                    PetCollapsedFace.Identity,
                    it.collapsedFace)
            }
        }
    }

    @Test fun gallery_groupsCoverCatalogue() {
        assertEquals(29, reg.galleryLive.size)
        assertEquals(30, reg.galleryQuick.size)
        assertEquals(11, reg.galleryNever.size)
        assertEquals(reg.allSpecs.size,
            reg.galleryLive.size + reg.galleryQuick.size +
                reg.galleryNever.size)
        // Every READY gallery row has a test path.
        reg.galleryLive.filter { it.isReady }.forEach {
            assertTrue(it.alertId,
                it.previewKey.isNotBlank())
        }
    }
}

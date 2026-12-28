package com.mohnish.island

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** v4.2.54: instant watts, cute species, full pet choreography,
 *  preview catalogue/cycling. */
class V454Test {

    // ---- Battery: provisional divisor, instant watts ----

    @Test fun provisionalDivisorFirstSample() {
        // Burned case: raw 13,000 at 92% = 1.3A in 100uA units.
        // Provisional pick must be 10,000 — never 52W, never wait.
        val d = ProvisionalWattage454.provisionalDivisor(
            13_000, 4.0f, 92, 1_800_000L, 19.95f)
        assertEquals(10_000.0, d!!, 0.0)
        val amps = WattageLogic.amps(13_000, d)!!
        assertEquals("~5.2 W", WattageLogic.formatWatts(4.0f * amps))
        // uA device: raw 1,300,000 -> divisor 1e6.
        assertEquals(1_000_000.0,
            ProvisionalWattage454.provisionalDivisor(
                1_300_000, 4.0f, 50, null, 0f)!!, 0.0)
        // mA device: raw 1,300 -> divisor 1e3 (closest to 1.2A).
        assertEquals(1_000.0,
            ProvisionalWattage454.provisionalDivisor(
                1_300, 4.0f, 50, null, 0f)!!, 0.0)
        // Sentinel / no voltage: no invented number.
        assertNull(ProvisionalWattage454.provisionalDivisor(
            Int.MIN_VALUE, 4.0f, 50, null, 0f))
        assertNull(ProvisionalWattage454.provisionalDivisor(
            13_000, null, 50, null, 0f))
        assertNull(ProvisionalWattage454.provisionalDivisor(
            0, 4.0f, 50, null, 0f))
    }

    @Test fun instantWattsThenSmoothedNoFake() {
        val cal = WattageLogic.Calibrator()
        val d = ProvisionalWattage454.provisionalDivisor(
            13_000, 4.0f, 92, 1_800_000L, 19.95f)!!
        cal.setProvisional(d)
        assertTrue(cal.provisional)
        assertFalse(cal.calibrated)
        assertEquals(d, cal.effectiveDivisor!!, 0.0)
        val sm = WattageLogic.DisplaySmoother()
        val amps = WattageLogic.amps(13_000, cal.effectiveDivisor)
        // First sample already shows ~5.2W.
        val first = sm.feed(amps, 4.0f, 92, 1_800_000L, 19.95f, 0L)
        assertNotNull(first)
        assertEquals(5.2f, first!!, 0.3f)
        // Implausible spike never shows; held, then hidden.
        val held = sm.feed(13f, 4.0f, 92, 1_800_000L, 19.95f, 1_000L)
        assertEquals(first, held!!, 0.001f)
        assertNull(sm.feed(null, null, 92, null, 0f, 20_000L))
    }

    @Test fun calibrationVerifierOnlySwapsScale() {
        // Provisional wrong (1e3), verifier proves 1e4 over two
        // windows: divisor swaps, number never disappears.
        val cal = WattageLogic.Calibrator()
        cal.setProvisional(1_000.0)
        fun sample(atMs: Long, counter: Long) =
            WattageLogic.Sample(atMs, 13_000, counter, 0L, 92, 4.0f)
        val base = 4_692_000L
        cal.feed(sample(0L, base))
        assertNotNull(cal.effectiveDivisor)
        cal.feed(sample(60_000L, base + 21_667L))
        assertNotNull(cal.effectiveDivisor) // still showing
        assertTrue(cal.feed(sample(90_000L, base + 32_500L)))
        assertTrue(cal.calibrated)
        assertFalse(cal.provisional)
        assertEquals(10_000.0, cal.divisor!!, 0.0)
    }

    @Test fun plugPoll90sWindow() {
        val plug = 1_000_000L
        // Collapsed inside window: poll (verifier).
        assertTrue(ProvisionalWattage454.shouldPoll(
            charging = true, masterEnabled = true,
            integrationEnabled = true, statsVisible = false,
            plugAtMs = plug, nowMs = plug + 89_000L))
        // Collapsed after window: stop.
        assertFalse(ProvisionalWattage454.shouldPoll(
            charging = true, masterEnabled = true,
            integrationEnabled = true, statsVisible = false,
            plugAtMs = plug, nowMs = plug + 91_000L))
        // Card open after window: keep polling.
        assertTrue(ProvisionalWattage454.shouldPoll(
            charging = true, masterEnabled = true,
            integrationEnabled = true, statsVisible = true,
            plugAtMs = plug, nowMs = plug + 600_000L))
        // Unplugged / master off: never.
        assertFalse(ProvisionalWattage454.shouldPoll(
            charging = false, masterEnabled = true,
            integrationEnabled = true, statsVisible = true,
            plugAtMs = plug, nowMs = plug))
        assertFalse(ProvisionalWattage454.shouldPoll(
            charging = true, masterEnabled = false,
            integrationEnabled = true, statsVisible = true,
            plugAtMs = plug, nowMs = plug))
        assertEquals(90_000L, ProvisionalWattage454.PLUG_POLL_MS)
    }

    // ---- Choreography: exhaustive, RED, expanded != pill ----

    @Test fun everyLiveTypeMapped() {
        assertEquals(22, CardType.entries.size)
        for (type in CardType.entries) {
            val c = PetChoreo454.forCard(
                CardData(type, percent = 50, isOn = true,
                    isPlaying = true))
            when (c.tier) {
                PetTier.RED -> {
                    assertNull("$type", c.expandedWork)
                    assertNull("$type", c.pillWork)
                }
                PetTier.GREEN, PetTier.AMBER -> {
                    if (type != CardType.IDLE) {
                        assertNotNull("$type", c.expandedWork)
                        assertNotNull("$type", c.pillWork)
                        assertNotEquals(
                            "$type expanded must differ from pill",
                            c.expandedWork, c.pillWork)
                        assertNotEquals(
                            "$type anchor", PetAnchor.NONE,
                            c.anchor)
                    }
                }
            }
        }
    }

    @Test fun redPrivacySurfaces() {
        val redCards = listOf(
            CardData(CardType.OTP),
            CardData(CardType.PAYMENT),
            CardData(CardType.MYQR),
            CardData(CardType.WIDGET),
            CardData(CardType.GRAVL, extra = mapOf(
                "call" to "true", "callState" to "ongoing")),
            CardData(CardType.GRAVL), // message content
            CardData(CardType.GRAVL, extra = mapOf(
                "kind" to "scheduled_pin")),
            CardData(CardType.SCANNER, extra = mapOf(
                "phase" to "SCANNING")),
            CardData(CardType.SCANNER, extra = mapOf(
                "phase" to "RESULT", "upi" to "true")),
            CardData(CardType.TOOLBOX, extra = mapOf(
                "mode" to "pin_entry")),
            CardData(CardType.MEDIA, isPlaying = true,
                extra = mapOf("callState" to "incoming"))
        )
        for (card in redCards) {
            val c = PetChoreo454.forCard(card)
            assertEquals("${card.type}", PetTier.RED, c.tier)
            assertNull(c.expandedWork)
            assertNull(c.pillWork)
            assertNull(PetWorkLogic.forCard(card))
            assertNull(PetWorkLogic.pillWork(card))
            assertTrue(PetWorkLogic.vetoed(card.type, card.extra) ||
                card.extra["callState"] != null)
        }
        // Rest timer carve-out is GREEN; scanner saved AMBER.
        assertEquals(PetTier.GREEN, PetChoreo454.forCard(
            CardData(CardType.GRAVL, extra = mapOf(
                "kind" to RestTimerLogic.KIND))).tier)
        assertEquals(PetTier.AMBER, PetChoreo454.forCard(
            CardData(CardType.SCANNER, extra = mapOf(
                "phase" to "SAVED"))).tier)
    }

    @Test fun variantChoreography() {
        fun work(card: CardData) =
            PetChoreo454.forCard(card).let {
                it.expandedWork to it.pillWork
            }
        assertEquals(PetWork.MUSIC_DANCE to PetWork.HEADPHONE_BOB,
            work(CardData(CardType.MEDIA, isPlaying = true)))
        assertEquals(PetWork.SIT_SWING to PetWork.SLEEP_PEEK,
            work(CardData(CardType.MEDIA, isPlaying = false)))
        assertEquals(PetWork.UNPLUG_STRETCH to PetWork.CHECK_HOP,
            work(CardData(CardType.CHARGING, percent = 100)))
        assertEquals(PetWork.TRIP_SPILL to PetWork.SWEAT_PEEK,
            work(CardData(CardType.PROGRESS, percent = 40,
                extra = mapOf("failed" to "true"))))
        assertEquals(PetWork.TAPE_BOX to PetWork.BOX_CHECK,
            work(CardData(CardType.PROGRESS, percent = 100)))
        assertEquals(PetWork.SPIN_SIGN to PetWork.DIZZY_PEEK,
            work(CardData(CardType.NAVIGATION,
                extra = mapOf("phase" to "REROUTING"))))
        assertEquals(PetWork.FLAG_PLANT to PetWork.FLAG_CHEER,
            work(CardData(CardType.NAVIGATION,
                extra = mapOf("phase" to "ARRIVED"))))
        for ((stage, pair) in listOf(
            0 to (PetWork.PACK_PARCEL to PetWork.STAMP_THUMP),
            1 to (PetWork.STIR_POT to PetWork.STIR_SPOON),
            2 to (PetWork.LOAD_SCOOTER to PetWork.LIFT_BOX),
            3 to (PetWork.SCOOTER_PARCEL to PetWork.HELMET_PEEK),
            4 to (PetWork.HAND_PARCEL to PetWork.BOW_PARCEL)
        )) {
            assertEquals(pair, work(CardData(
                CardType.LIVE_UPDATE,
                extra = mapOf("stageIndex" to stage.toString()))))
        }
        assertEquals(PetWork.LAP_RUN to PetWork.STOPWATCH_CLICK,
            work(CardData(CardType.CLOCK,
                extra = mapOf("kind" to "stopwatch"))))
        assertEquals(PetWork.STUDY_BOOK to PetWork.BOOK_READ,
            work(CardData(CardType.CLOCK, extra = mapOf(
                "pomodoro" to "true",
                "pomodoroPhase" to "FOCUS"))))
        assertEquals(PetWork.COVER_EARS to PetWork.SHUSH,
            work(CardData(CardType.VOLUME,
                extra = mapOf("ringer" to "0"))))
        assertEquals(PetWork.SHADES to PetWork.SUN_HOLD,
            work(CardData(CardType.BRIGHTNESS,
                extra = mapOf("auto" to "true"))))
        assertEquals(PetWork.SPOT_LIFTER to PetWork.DUMBBELL_CURL,
            work(CardData(CardType.GRAVL, extra = mapOf(
                "kind" to RestTimerLogic.KIND))))
        assertEquals(PetWork.FLAG_CHEER to PetWork.FLAG_WAVE,
            work(CardData(CardType.SPORTS)))
    }

    @Test fun all30CapsulesMapped() {
        assertEquals(30, CapsuleEvent.entries.size)
        for (event in CapsuleEvent.entries) {
            val c = PetChoreo454.forCapsule(event)
            assertNotNull("$event", c.work)
            assertEquals(c.work, PetWorkLogic.forCapsule(event))
        }
        // Low battery pet in LEFT slot, % keeps the mark slot.
        assertEquals(PetChoreo454.CapsuleSlot.LEFT,
            PetChoreo454.forCapsule(
                CapsuleEvent.LOW_BATTERY_5).slot)
        // Sound profile: mark slot only.
        assertEquals(PetChoreo454.CapsuleSlot.MARK,
            PetChoreo454.forCapsule(
                CapsuleEvent.SOUND_PROFILE_SILENT).slot)
        // Bluetooth device kinds play with the device.
        assertEquals(PetWork.DEVICE_PLAY,
            PetChoreo454.capsuleWork(
                CapsuleEvent.BLUETOOTH_CONNECTED, BtKind.WATCH))
        assertEquals(PetWork.WEAR_DEVICE,
            PetChoreo454.capsuleWork(
                CapsuleEvent.BLUETOOTH_CONNECTED, BtKind.BUDS))
    }

    @Test fun noAutoExpandForLiveAlerts() {
        // Media / recording / charging / timer arrivals go
        // straight to the pill (v4.2.62 owner order).
        for (t in listOf(
            CardType.MEDIA, CardType.SCREEN_RECORDING,
            CardType.CHARGING, CardType.CLOCK,
            CardType.NAVIGATION, CardType.PROGRESS,
            CardType.SPORTS, CardType.LIVE_UPDATE,
            CardType.GRAVL, CardType.VOICE,
            CardType.UNINSTALL, CardType.COUNTDOWN
        )) {
            assertFalse(
                "$t",
                AutoExpandLogic.autoPreviewExpands(
                    t, mapOf("kind" to RestTimerLogic.KIND)
                )
            )
            assertFalse(
                "$t urgent",
                AutoExpandLogic.urgentDirectExpand(
                    t, emptyMap()
                )
            )
        }
    }

    // ---- Species ----

    @Test fun cuteSpeciesNamesAndSilhouette() {
        assertEquals("Mint Mochi Sprout", PetKind.PIKU.species)
        assertEquals("Baby Axolotl", PetKind.NORI.species)
        assertEquals("Pudding Chick", PetKind.LULU.species)
        assertTrue(PetSilhouette.distinct())
        assertTrue(PetKind.entries.all {
            PetSilhouette.aspect(it) in 1.0f..1.35f
        })
    }

    // ---- Test previews ----

    @Test fun previewCatalogueLatestSequence() {
        // Every key in the catalogue is a real preview key;
        // live_update seed exists (was the dead play button).
        assertTrue("live_update" in PreviewCatalog454.KEYS)
        assertEquals(Prefs.DEFAULT_ORDER, PreviewCatalog454.KEYS)
        assertEquals(5, PreviewCatalog454.LIVE_STAGES.size)
        assertEquals(0, PreviewCatalog454.liveStageAt(0))
        assertEquals(4, PreviewCatalog454.liveStageAt(4))
        assertEquals(0, PreviewCatalog454.liveStageAt(5))
        assertEquals(1f, PreviewCatalog454.liveFraction(4), 0.001f)
        assertEquals(0f, PreviewCatalog454.liveFraction(0), 0.001f)
    }

    @Test fun capsuleVariantCycling() {
        val wifi = listOf(
            "event_wifi_connected", "event_wifi_disconnected")
        assertEquals(CapsuleEvent.WIFI_CONNECTED,
            CapsulePreviewCycle454.eventFor(wifi, 0))
        assertEquals(CapsuleEvent.WIFI_DISCONNECTED,
            CapsulePreviewCycle454.eventFor(wifi, 1))
        assertEquals(CapsuleEvent.WIFI_CONNECTED,
            CapsulePreviewCycle454.eventFor(wifi, 2))
        val low = listOf("event_low_battery")
        assertEquals(CapsuleEvent.LOW_BATTERY_20,
            CapsulePreviewCycle454.eventFor(low, 0))
        assertEquals(CapsuleEvent.LOW_BATTERY_10,
            CapsulePreviewCycle454.eventFor(low, 1))
        assertEquals(CapsuleEvent.LOW_BATTERY_5,
            CapsulePreviewCycle454.eventFor(low, 2))
        assertEquals(CapsuleEvent.LOW_BATTERY_20,
            CapsulePreviewCycle454.eventFor(low, 3))
        val sound = listOf("event_sound_profile")
        assertEquals(CapsuleEvent.SOUND_PROFILE_SILENT,
            CapsulePreviewCycle454.eventFor(sound, 0))
        assertEquals(CapsuleEvent.SOUND_PROFILE_VIBRATE,
            CapsulePreviewCycle454.eventFor(sound, 1))
        assertEquals(CapsuleEvent.SOUND_PROFILE_SOUND,
            CapsulePreviewCycle454.eventFor(sound, 2))
        // Bluetooth cycles device kinds.
        val kinds = (0 until BtKind.entries.size).map {
            CapsulePreviewCycle454.btKindFor(
                CapsuleEvent.BLUETOOTH_CONNECTED, it)
        }
        assertEquals(BtKind.entries.toSet(), kinds.toSet())
        assertNull(CapsulePreviewCycle454.eventFor(
            listOf("nope"), 0))
    }

    @Test fun masterOffPreviewBlocked() {
        assertFalse(MasterSwitchLogic.previewAllowed(false))
        assertTrue(MasterSwitchLogic.previewAllowed(true))
    }
}

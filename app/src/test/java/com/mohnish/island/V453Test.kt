package com.mohnish.island

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** v4.2.53: honest wattage, pet worker map, 5s preview, defaults. */
class V453Test {

    // ---- Wattage calibration ----

    @Test fun raw13000Is52Never52() {
        // The burned case: 92%, raw 13,000 in 100uA units = 1.3A.
        assertEquals(10_000.0,
            WattageLogic.chooseDivisor(13_000, 1.3)!!, 0.0)
        val amps = WattageLogic.amps(13_000, 10_000.0)!!
        assertEquals(1.3f, amps, 0.001f)
        assertEquals("~5.2 W", WattageLogic.formatWatts(4.0f * amps))
        // Uncalibrated hides the number entirely.
        assertNull(WattageLogic.amps(13_000, null))
        // Anchor that matches nothing proves nothing.
        assertNull(WattageLogic.chooseDivisor(13_000, 7.7))
    }

    @Test fun calibratorNeedsTwoAgreeingWindows() {
        val cal = WattageLogic.Calibrator()
        assertFalse(cal.calibrated)
        // 1.3A for 60s = 21,667 uAh. Level 92, counter sane.
        fun sample(atMs: Long, counter: Long) =
            WattageLogic.Sample(atMs, 13_000, counter, 0L, 92, 4.0f)
        val base = 4_692_000L // 92% of 5,100 mAh in uAh
        assertFalse(cal.feed(sample(0L, base)))
        // First agreeing window (>=45s): still measuring.
        assertFalse(cal.feed(sample(60_000L, base + 21_667L)))
        assertFalse(cal.calibrated)
        // Second window >=15s later: proven.
        assertTrue(cal.feed(sample(90_000L, base + 32_500L)))
        assertTrue(cal.calibrated)
        assertEquals(10_000.0, cal.divisor!!, 0.0)
    }

    @Test fun calibratorPersistedTrustedThenRevalidated() {
        val cal = WattageLogic.Calibrator(10_000.0)
        assertTrue(cal.calibrated) // instant from persisted scale
        // Counter slope now says 13A (divisor 1,000): two
        // disagreeing windows adopt the proven scale (v454
        // verifier — never back to a measuring state).
        fun sample(atMs: Long, counter: Long) =
            WattageLogic.Sample(atMs, 13_000, counter, 0L, 50, 4.0f)
        val base = 2_550_000L
        cal.feed(sample(0L, base))
        cal.feed(sample(60_000L, base + 216_667L)) // 13A slope
        assertTrue(cal.calibrated)
        cal.feed(sample(90_000L, base + 325_000L))
        assertTrue(cal.calibrated)
        assertEquals(1_000.0, cal.divisor!!, 0.0)
    }

    @Test fun calibratorEnergyAnchorAndMahCounter() {
        // Energy slope anchor: 5.2W for 60s = 0.0867Wh.
        val cal = WattageLogic.Calibrator()
        fun esample(atMs: Long, nwh: Long) =
            WattageLogic.Sample(atMs, 13_000, 0L, nwh, 92, 4.0f)
        cal.feed(esample(0L, 18_000_000_000L))
        cal.feed(esample(60_000L, 18_086_700_000L))
        assertTrue(cal.feed(esample(90_000L, 18_130_000_000L)))
        assertEquals(10_000.0, cal.divisor!!, 0.0)
    }

    @Test fun plausibilityGates() {
        // SOC envelope: taper is real.
        assertFalse(WattageLogic.plausible(52f, 92, 1_800_000L, 19.95f))
        assertTrue(WattageLogic.plausible(5.8f, 92, 1_800_000L, 19.95f))
        assertFalse(WattageLogic.plausible(30f, 85, null, 0f))
        assertTrue(WattageLogic.plausible(40f, 40, null, 0f))
        assertFalse(WattageLogic.plausible(80f, 40, null, 0f))
        // ETA cross-check alone: 14W at 92% vs 30min ETA implies
        // ~3.2W average; 14 > 3x3.2 -> reject even inside envelope.
        assertFalse(WattageLogic.plausible(14f, 92, 1_800_000L, 19.95f))
        assertTrue(WattageLogic.plausible(9f, 92, 1_800_000L, 19.95f))
    }

    @Test fun displaySmootherMedianEmaDeadbandHoldHide() {
        val sm = WattageLogic.DisplaySmoother()
        // v454: first plausible sample shows instantly.
        val shown = sm.feed(1.3f, 4.0f, 92, 1_800_000L, 19.95f, 0L)
        sm.feed(1.3f, 4.0f, 92, 1_800_000L, 19.95f, 1_000L)
        sm.feed(1.3f, 4.0f, 92, 1_800_000L, 19.95f, 2_000L)
        assertNotNull(shown)
        assertEquals(5.2f, shown!!, 0.3f)
        // Spike sample rejected by gates; last good held.
        val held = sm.feed(13f, 4.0f, 92, 1_800_000L, 19.95f, 3_000L)
        assertEquals(shown, held!!, 0.001f)
        // Held <=5s, then hidden (never a frozen lie).
        assertNotNull(sm.feed(null, null, 92, null, 0f, 6_000L))
        assertNull(sm.feed(null, null, 92, null, 0f, 9_000L))
    }

    @Test fun formattingAndSpeedWord() {
        assertEquals("~23 W", WattageLogic.formatWatts(23.4f))
        assertEquals("~5.8 W", WattageLogic.formatWatts(5.8f))
        assertEquals("", WattageLogic.formatWatts(null))
        assertEquals("4.1 V", WattageLogic.formatVoltage(4.14f, 1))
        assertEquals("1.4 A", WattageLogic.formatAmps(1.36f))
        assertEquals("34°", WattageLogic.formatTemp(34.2f))
        assertEquals("", WattageLogic.formatTemp(0f - 50f))
        assertEquals("", WattageLogic.formatTemp(null))
        assertEquals("Gentle", WattageLogic.speedWord(5f))
        assertEquals("Fast", WattageLogic.speedWord(12f))
        assertEquals("Rapid", WattageLogic.speedWord(30f))
        assertEquals("", WattageLogic.speedWord(null))
        assertEquals(8.4f, WattageLogic.voltageVolts(8400)!!, 0.001f)
        // v458 unit bands: 435 = centivolts.
        assertEquals(4.35f, WattageLogic.voltageVolts(435)!!, 0.001f)
        assertNull(WattageLogic.voltageVolts(1001))
    }

    // ---- Pet worker map ----

    @Test fun workerMapP0P1() {
        assertEquals(PetWork.CHARGE_CRANK,
            PetWorkLogic.forCard(CardType.CHARGING, 61, true))
        assertEquals(PetWork.THROW_FILES,
            PetWorkLogic.forCard(CardType.PROGRESS, 40, false))
        assertEquals(PetWork.WIND_CLOCK,
            PetWorkLogic.forCard(CardType.CLOCK, -1, true))
        assertEquals(PetWork.MUSIC_DANCE,
            PetWorkLogic.forCard(CardData(
                CardType.MEDIA, isPlaying = true)))
        assertEquals(PetWork.SIT_SWING,
            PetWorkLogic.forCard(CardType.MEDIA, -1, true))
        assertEquals(PetWork.SWEEP_DUSTBIN,
            PetWorkLogic.forCard(CardType.UNINSTALL, -1, false))
        assertEquals(PetWork.SCOOTER_PARCEL,
            PetWorkLogic.forCard(CardType.LIVE_UPDATE, 50, false))
        assertEquals(PetWork.TORCH_HOLD,
            PetWorkLogic.forCard(CardType.FLASHLIGHT, 50, true))
        assertEquals(PetWork.COPILOT_MAP,
            PetWorkLogic.forCard(CardType.NAVIGATION, -1, false))
        assertEquals(PetWork.CLAPPER,
            PetWorkLogic.forCard(CardType.SCREEN_RECORDING, -1, true))
        assertFalse(PetWorkLogic.animated(PetWork.PAUSE_SIGN))
        assertEquals(PetWork.GREET,
            PetWorkLogic.forCard(CardType.TOOLBOX, -1, false))
        assertEquals(PetWork.DROOP_BOWL,
            PetWorkLogic.forCapsule(CapsuleEvent.LOW_BATTERY_10))
        assertEquals(PetWork.WEAR_DEVICE,
            PetWorkLogic.forCapsule(CapsuleEvent.BLUETOOTH_CONNECTED))
        assertEquals(PetWork.WAKE_STRETCH,
            PetWorkLogic.forCapsule(CapsuleEvent.DEVICE_UNLOCKED))
    }

    @Test fun workerVetoes() {
        assertNull(PetWorkLogic.forCard(CardType.OTP, -1, false))
        assertNull(PetWorkLogic.forCard(CardType.PAYMENT, -1, false))
        assertNull(PetWorkLogic.forCard(CardType.MYQR, -1, false))
        assertNull(PetWorkLogic.forCard(CardType.GRAVL, -1, false))
        // Call during: veto even on an otherwise allowed type.
        assertNull(PetWorkLogic.forCard(
            CardType.MEDIA, -1, true, mapOf("call" to "true")))
        // Scanner camera phases vetoed; saved/result allowed;
        // UPI result is a payment surface: vetoed.
        assertNull(PetWorkLogic.forCard(CardType.SCANNER, -1, false,
            mapOf("phase" to "SCANNING")))
        assertNull(PetWorkLogic.forCard(CardType.SCANNER, -1, false,
            mapOf("phase" to "DOC_REVIEW")))
        assertEquals(PetWork.STAMP_DOC,
            PetWorkLogic.forCard(CardType.SCANNER, -1, false,
                mapOf("phase" to "SAVED")))
        assertNull(PetWorkLogic.forCard(CardType.SCANNER, -1, false,
            mapOf("phase" to "RESULT", "upi" to "true")))
        // Toolbox HUD modes: no greeter inside private content.
        assertNull(PetWorkLogic.forCard(CardType.TOOLBOX, -1, false,
            mapOf("mode" to "pin_entry")))
    }

    @Test fun pillWorkOnlyRedundantGlyphSlots() {
        // v454: pill action is DIFFERENT from expanded work.
        assertEquals(PetWork.HOURGLASS_FLIP,
            PetWorkLogic.pillWork(CardType.CLOCK))
        assertEquals(PetWork.CIRCLE_DATE,
            PetWorkLogic.pillWork(CardType.COUNTDOWN))
        assertEquals(PetWork.CARRY_BIN,
            PetWorkLogic.pillWork(CardType.UNINSTALL))
        // Identity glyphs get flourish+peek, never replaced;
        // RED surfaces get no pill pet at all.
        assertEquals(PetWork.PLUG_CABLE,
            PetWorkLogic.pillWork(CardType.CHARGING))
        for (t in listOf(CardType.OTP, CardType.PAYMENT,
            CardType.GRAVL, CardType.MYQR, CardType.WIDGET)) {
            assertNull("$t", PetWorkLogic.pillWork(t))
        }
    }

    @Test fun speciesDistinctSilhouettes() {
        assertEquals("Mint Mochi Sprout", PetKind.PIKU.species)
        assertEquals("Baby Axolotl", PetKind.NORI.species)
        assertEquals("Pudding Chick", PetKind.LULU.species)
        assertTrue(PetSilhouette.distinct())
        // All squat+wide now (cute spec), gills widest.
        assertTrue(PetKind.entries.all {
            PetSilhouette.aspect(it) > 1f })
        assertTrue(PetSilhouette.aspect(PetKind.NORI) >
            PetSilhouette.aspect(PetKind.PIKU))
    }

    // ---- No auto-expand (v4.2.62 owner order) ----

    @Test fun realAlertsNeverAutoPreviewExpand() {
        for (t in CardType.entries) {
            assertFalse(
                "$t must not auto-expand",
                AutoExpandLogic.autoPreviewExpands(
                    t, emptyMap()
                )
            )
            assertFalse(
                AutoExpandLogic.autoPreviewExpands(
                    t, mapOf("call" to "true"), isPreview = true
                )
            )
        }
    }

    @Test fun urgentSurfacesStillDirectExpand() {
        assertTrue(AutoExpandLogic.urgentDirectExpand(
            CardType.OTP, emptyMap()))
        assertTrue(AutoExpandLogic.urgentDirectExpand(
            CardType.PAYMENT, emptyMap()))
        assertTrue(AutoExpandLogic.urgentDirectExpand(
            CardType.GRAVL,
            mapOf(
                "call" to "true", "callState" to "incoming"
            )))
        assertFalse(AutoExpandLogic.urgentDirectExpand(
            CardType.GRAVL,
            mapOf(
                "call" to "true", "callState" to "ongoing"
            )))
        assertFalse(AutoExpandLogic.urgentDirectExpand(
            CardType.MEDIA, emptyMap()))
        assertFalse(AutoExpandLogic.urgentDirectExpand(
            CardType.SCREEN_RECORDING, emptyMap()))
    }

    // ---- Defaults / migration ----

    @Test fun hapticsSoundDefaultOffMigration() {
        assertFalse(PetDefaults453.HAPTICS_DEFAULT)
        assertFalse(PetDefaults453.SOUND_DEFAULT)
        // Never chose -> OFF; explicit choice kept exactly.
        assertFalse(PetDefaults453.hapticsEnabled(null))
        assertTrue(PetDefaults453.hapticsEnabled(true))
        assertFalse(PetDefaults453.hapticsEnabled(false))
        assertFalse(PetDefaults453.soundEnabled(null))
    }

    @Test fun whatsNew453() {
        assertEquals("4.2.61", WhatsNewLogic.WHATS_NEW_VERSION)
        assertEquals(3, WhatsNewLogic.FEATURES.size)
        assertTrue(WhatsNewLogic.FEATURES.none {
            it.id == "pet" })
    }
}

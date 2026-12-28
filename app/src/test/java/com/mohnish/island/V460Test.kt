package com.mohnish.island

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** v4.2.60 bugfix-only audit items, pure logic. */
class V460Test {

    // 1. Media buffering verify + double-fire
    @Test fun mediaPauseFromBuffering() {
        assertEquals(
            "pause",
            MediaToggleLogic.toggleAction(
                MediaToggleLogic.STATE_BUFFERING))
        assertTrue(MediaToggleLogic.verified(
            "pause", MediaToggleLogic.STATE_BUFFERING,
            MediaToggleLogic.STATE_PAUSED))
        assertFalse(MediaToggleLogic.verified(
            "pause", MediaToggleLogic.STATE_BUFFERING,
            MediaToggleLogic.STATE_BUFFERING))
        // Play landing in buffering has landed: no retry route.
        assertTrue(MediaToggleLogic.verified(
            "play", MediaToggleLogic.STATE_PAUSED,
            MediaToggleLogic.STATE_BUFFERING))
        assertTrue(MediaToggleLogic.verified(
            "play", MediaToggleLogic.STATE_PAUSED,
            MediaToggleLogic.STATE_CONNECTING))
        assertFalse(MediaToggleLogic.verified(
            "play", MediaToggleLogic.STATE_PAUSED,
            MediaToggleLogic.STATE_PAUSED))
    }

    @Test fun mediaToggleDoubleFireGuard() {
        val g = MediaToggleGuard()
        assertTrue(g.accept("com.a", 1_000))
        assertFalse(g.accept("com.a", 1_100)) // twin delivery
        assertTrue(g.accept("com.b", 1_100)) // other app
        assertTrue(g.accept("com.b", 2_000)) // later real tap
    }

    // 2. Download complete text
    @Test fun downloadCompleteExplicitBeatsVeto() {
        assertTrue(DownloadCompleteTextLogic.isComplete(
            "Download complete", "Downloading next file"))
        assertTrue(DownloadCompleteTextLogic.isComplete(
            "Finished downloading", ""))
        assertTrue(DownloadCompleteTextLogic.isComplete(
            "File saved", "Saved to Downloads"))
        assertTrue(DownloadCompleteTextLogic.isComplete(
            "Download successful", ""))
        assertTrue(DownloadCompleteTextLogic.isComplete(
            "Saved", "your file is ready"))
        assertFalse(DownloadCompleteTextLogic.isComplete(
            "Downloading file…", "45%"))
        assertFalse(DownloadCompleteTextLogic.isComplete(
            "Download failed", "tap to retry"))
        assertTrue(DownloadCompleteTextLogic.isMomentComplete(
            "download complete. downloading next"))
        assertFalse(DownloadCompleteTextLogic.isMomentComplete(
            "downloading now"))
        assertTrue(DownloadCompleteTextLogic.isMomentComplete(
            "file saved successfully"))
    }

    // 3. Watt label + provisional ambiguity/prior
    @Test fun wattLabelIntoBattery() {
        assertEquals(
            "~5.8 W into battery",
            WattLabelLogic.intoBattery("~5.8 W"))
        assertEquals("", WattLabelLogic.intoBattery(""))
    }

    @Test fun provisionalAmbiguityPrior() {
        // raw 12000 @4V: 1.2A (div 1e4) and 12A (div 1e3)
        // both plausible at 50% with no ETA.
        val noPrior = ProvisionalWattage454.provisionalDivisor(
            12_000, 4.0f, 50, null, 15f)
        assertEquals(10_000.0, noPrior!!, 0.0)
        val withPrior = ProvisionalWattage454.provisionalDivisor(
            12_000, 4.0f, 50, null, 15f, priorDivisor = 1_000.0)
        assertEquals(1_000.0, withPrior!!, 0.0)
        // Real ETA evidence (~48W implied) beats the prior.
        val etaWins = ProvisionalWattage454.provisionalDivisor(
            12_000, 4.0f, 50, 562_500L, 15f,
            priorDivisor = 10_000.0)
        assertEquals(1_000.0, etaWins!!, 0.0)
        assertNull(ProvisionalWattage454.provisionalDivisor(
            0, 4.0f, 50, null, 15f))
    }

    // 4. Volume sound only on release write
    @Test fun volumeSoundOnlyOnRelease() {
        assertEquals(0, VolumeLogic.writeFlags(false, 10))
        assertEquals(
            VolumeLogic.FLAG_PLAY_SOUND,
            VolumeLogic.writeFlags(true, 10))
        assertEquals(0, VolumeLogic.writeFlags(true, 0))
    }

    // 5. Torch segment percent honesty, beam kept
    @Test fun torchSegmentPercent() {
        assertEquals(50, TorchLogic.displayPercent(4, 2, true))
        assertEquals(100, TorchLogic.displayPercent(4, 2, false))
        assertEquals("level", TorchLogic.percentUnit(1))
        assertEquals("brightness", TorchLogic.percentUnit(5))
        assertFalse(TorchLogic.binaryOnly(1, false))
    }

    // 6. Countdown keyboard retry includes 800ms
    @Test fun keyboardRetry800() {
        assertEquals(
            listOf(0L, 50L, 150L, 300L, 800L),
            WindowSpec.KEYBOARD_SHOW_RETRY_OFFSETS_MS)
    }

    // 7. OTP prox denylist, segment trust, redacted copy
    private fun parse(
        source: OtpLogicV2.Source, text: String
    ) = OtpLogicV2.parseV2(source, "", text).result?.code

    @Test fun otpProxDenylistT0T1() {
        val t0 = OtpLogicV2.Source(
            pkg = "com.google.android.apps.messaging",
            sender = "VM-HDFCBK-T")
        assertNull(parse(t0, "OTP helpline 0804719"))
        assertNull(parse(t0, "login code attempts left: 4654"))
        assertNull(parse(t0, "OTP support 1800419"))
        assertNull(parse(t0, "verification code tries left 1234"))
        // Real codes still land, T0 and T1 corpus.
        assertEquals("123456", parse(
            t0, "123456 is your OTP. Do not share it."))
        assertEquals("654321", parse(
            t0, "Your OTP is 654321. Valid for 10 mins."))
        val gmail = OtpLogicV2.Source(pkg = "com.google.android.gm")
        assertEquals("482910", parse(
            gmail, "Your verification code is 482910"))
        assertNull(parse(gmail, "OTP helpline 0804719"))
    }

    @Test fun otpPackageSegmentTrust() {
        assertEquals(
            OtpLogicV2.PkgClass.UNKNOWN,
            OtpLogicV2.pkgClassOf("com.evil.bankscam"))
        assertEquals(
            OtpLogicV2.PkgClass.UNKNOWN,
            OtpLogicV2.pkgClassOf("com.evil.notmail"))
        assertEquals(
            OtpLogicV2.PkgClass.BANK,
            OtpLogicV2.pkgClassOf("com.hdfcbank.mobile"))
        assertEquals(
            OtpLogicV2.PkgClass.EMAIL,
            OtpLogicV2.pkgClassOf("com.example.mail"))
    }

    @Test fun otpRedactedCopyLabel() {
        assertTrue(OtpLogicV2.isOtpCopyLabel("Copy OTP"))
        assertTrue(OtpLogicV2.isOtpCopyLabel("Copy code"))
        assertFalse(OtpLogicV2.isOtpCopyLabel("Copy"))
        assertFalse(OtpLogicV2.isOtpCopyLabel("Copy link"))
        assertFalse(OtpLogicV2.redactedFallbackAllowed(
            OtpLogicV2.Source(
                pkg = "com.whatsapp", hasCopyAction = true,
                copyActionLabel = "Copy")))
        assertTrue(OtpLogicV2.redactedFallbackAllowed(
            OtpLogicV2.Source(
                pkg = "com.whatsapp", hasCopyAction = true,
                copyActionLabel = "Copy OTP")))
        assertTrue(OtpLogicV2.redactedFallbackAllowed(
            OtpLogicV2.Source(pkg = "com.google.android.gm")))
    }

    // 8. Master-off banner + diag
    @Test fun masterOffStatusShowsMissing() {
        val s = HomeStatusLogic.status(false, 2, false)
        assertEquals("Island is off", s.title)
        assertTrue(s.subtitle.contains("2 permissions missing"))
        assertTrue(HomeStatusLogic.status(false, 0, false)
            .subtitle.contains("Permissions"))
        val snap = PermissionWarningLogic.Snapshot(
            notification = PermissionWarningLogic.State.REVOKED,
            accessibility = PermissionWarningLogic.State.REVOKED,
            advancedProtection = false, overlayGranted = false,
            liveUpdateMirrorOn = false, breakerTripped = false,
            masterEnabled = false)
        assertTrue(snap.diagLine().contains("master=false"))
    }

    // 9. HyperOS honesty
    @Test fun xiaomiDetectionAndCopy() {
        assertTrue(RepairCopyLogic.isXiaomi("Xiaomi", "Redmi"))
        assertTrue(RepairCopyLogic.isXiaomi(null, "POCO"))
        assertFalse(RepairCopyLogic.isXiaomi("OPPO", "OPPO"))
        assertTrue(RepairCopyLogic.DUPLICATE_HELP
            .contains("Floating notifications"))
    }

    // 10. Landscape cutout top-edge filter
    @Test fun cutoutTopEdgeOnly() {
        val rects = listOf(
            PillCutoutLogic.RectDp(0f, 150f, 24f, 174f), // side
            PillCutoutLogic.RectDp(180f, 0f, 220f, 24f)) // top
        val top = PillCutoutLogic.topEdgeRects(rects)
        assertEquals(1, top.size)
        assertEquals(180f, top[0].left, 0f)
        assertTrue(PillCutoutLogic.topEdgeRects(
            listOf(PillCutoutLogic.RectDp(0f, 150f, 24f, 174f)))
            .isEmpty())
    }

    // 11. Onboarding gate / overlay / Samsung
    @Test fun onboardingGate() {
        assertFalse(OnboardingGateLogic.canComplete(
            false, false, false))
        assertFalse(OnboardingGateLogic.canComplete(
            true, false, false))
        assertTrue(OnboardingGateLogic.canComplete(
            true, true, false))
        assertTrue(OnboardingGateLogic.canComplete(
            true, false, true))
        assertTrue(OnboardingGateLogic.needsOverlayStep(
            false, true, false))
        assertFalse(OnboardingGateLogic.needsOverlayStep(
            true, true, false))
        assertTrue(OnboardingGateLogic.isSamsung("samsung", null))
        assertFalse(OnboardingGateLogic.isSamsung("OPPO", null))
    }

    // 12. Live Update SDK, artwork aspect, pure black borders
    @Test fun liveUpdateSdkHonesty() {
        assertFalse(LiveUpdateRowLogic.supported(35))
        assertTrue(LiveUpdateRowLogic.supported(36))
        assertTrue(LiveUpdateRowLogic.subtitle(35)
            .contains("Android 16"))
    }

    @Test fun artworkAspectBox() {
        assertTrue(ArtworkBoxLogic.isWide(1280, 720))
        assertFalse(ArtworkBoxLogic.isWide(500, 500))
        assertEquals(96, ArtworkBoxLogic.widthDp(
            "com.spotify.music", false, 1280, 720))
        assertEquals(54, ArtworkBoxLogic.heightDp(
            "com.spotify.music", false, 1280, 720))
        assertEquals(60, ArtworkBoxLogic.widthDp(
            "com.google.android.youtube", false, 500, 500))
    }

    @Test fun pureBlackInnerBorderGate() {
        assertEquals(0, PureBlackLogic.innerBorderArgb(true, 0.14f))
        assertTrue(PureBlackLogic.innerBorderArgb(false, 0.14f) != 0)
    }

    // 13. AP survival promotes Show over apps
    @Test fun apRepairPromotesOverlay() {
        val snap = PermissionWarningLogic.Snapshot(
            notification =
                PermissionWarningLogic.State.GRANTED_BOUND,
            accessibility = PermissionWarningLogic.State
                .ADVANCED_PROTECTION_LIMITED,
            advancedProtection = true, overlayGranted = false,
            liveUpdateMirrorOn = false, breakerTripped = false,
            sdkInt = 36)
        val items = snap.repairItems(
            batteryOk = true, shizukuOk = false)
        val keys = items.map { it.key }
        assertEquals(
            listOf("listener", "a11y", "overlay", "live_update"),
            keys.take(4))
        assertTrue(items[2].hint.contains("limited mode"))
        // SDK < 36: no Live Update row at all.
        val old = snap.copy(sdkInt = 35)
            .repairItems(batteryOk = true, shizukuOk = false)
        assertFalse(old.any { it.key == "live_update" })
    }
}

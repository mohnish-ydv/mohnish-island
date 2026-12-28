package com.mohnish.island

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v4.2.43 verification gates (workstream F).
 *
 * Gate A (Nut Cracker): expanded-card / pill tap-to-open must
 * use the BAL opt-in everywhere. Android 14+ silently drops
 * activity PendingIntents / background startActivity without
 * MODE_BACKGROUND_ACTIVITY_START_ALLOWED — send() returns
 * normally and nothing opens. Source-scan style: a bare send
 * anywhere in main, or a bare startActivity in the owned tap
 * files, fails here instead of on a user's phone.
 *
 * Gate B (Ashik Find X8): fast-unbind breaker trips, AP
 * wording stays honest, unbind diag carries boundMs + ap=.
 */
class BalLaunchGateTest {

    // -- source location (gradle cwd is the app module) ------

    private fun mainDir(): File {
        var dir: File? = File(System.getProperty("user.dir"))
        repeat(6) {
            val d = dir ?: return@repeat
            for (rel in listOf(
                "src/main/java/com/mohnish/island",
                "app/src/main/java/com/mohnish/island"
            )) {
                val f = File(d, rel)
                if (File(f, "BalLaunch.kt").isFile) return f
            }
            dir = d.parentFile
        }
        error("main source dir not found from user.dir")
    }

    private fun src(name: String): String =
        File(mainDir(), name).readText()

    private fun allMainSources(): List<Pair<String, String>> =
        mainDir().listFiles { f -> f.name.endsWith(".kt") }
            .orEmpty()
            .map { it.name to it.readText() }

    // -- Gate A: BAL options construction --------------------

    @Test fun balModeOnlyFromSdk34() {
        assertFalse(BalLaunchLogic.useBalMode(31))
        assertFalse(BalLaunchLogic.useBalMode(33))
        assertTrue(BalLaunchLogic.useBalMode(34))
        assertTrue(BalLaunchLogic.useBalMode(36))
        assertEquals(34, BalLaunchLogic.BAL_MODE_MIN_SDK)
    }

    @Test fun balLaunchBuildsAllowedModeOptions() {
        val s = src("BalLaunch.kt")
        assertTrue(
            s.contains(
                "setPendingIntentBackgroundActivityStartMode"))
        assertTrue(
            s.contains(
                "MODE_BACKGROUND_ACTIVITY_START_ALLOWED"))
        assertTrue(s.contains("BalLaunchLogic.useBalMode"))
        // Both entry points pass the options bundle.
        assertTrue(
            s.contains(
                "pending.send(context, 0, null, null, " +
                    "null, null, options())"))
        assertTrue(
            s.contains("context.startActivity(intent, options())"))
    }

    // -- Gate A: no bare PendingIntent.send() anywhere -------

    @Test fun noBarePendingIntentSendAnywhere() {
        // pi.send() / pi.send(context) = the silent-drop bug.
        val bare = Regex("""\.send\(\s*\)|\.send\([^,)]*\)""")
        for ((name, text) in allMainSources()) {
            // Comments may name the bug; scan code lines only.
            val code = text.lines()
                .filterNot { it.trimStart().startsWith("//") }
                .joinToString("\n")
            assertFalse(
                "bare PendingIntent.send in $name",
                bare.containsMatchIn(code)
            )
            // Every remaining .send( must carry BAL options
            // in its argument list.
            var idx = code.indexOf(".send(")
            while (idx >= 0) {
                val window = code.substring(
                    idx, minOf(idx + 600, code.length))
                assertTrue(
                    ".send( without BAL options in $name " +
                        "near: ${window.take(80)}",
                    window.contains("balOptions()") ||
                        window.contains("options()") ||
                        // BalLaunch.send(...) is the wrapper.
                        code.substring(
                            maxOf(0, idx - 9), idx
                        ).endsWith("BalLaunch")
                )
                idx = code.indexOf(".send(", idx + 1)
            }
        }
    }

    // -- Gate A: owned tap files have no bare startActivity --

    @Test fun ownedTapFilesLaunchViaBalLaunch() {
        val bare = Regex("""(?<!BalLaunch)\.startActivity\(""")
        // Zero bare startActivity in every tap/launch file,
        // including the v4.2.43 coordinator conversions
        // (Actions self-tile guard, Toolbox, Scanner,
        // AssistantEntry settings routes).
        for (name in listOf(
            "IslandCards.kt", "GlimpseCards.kt",
            "MessageCallUi.kt", "Actions.kt", "Toolbox.kt",
            "Scanner.kt", "AssistantEntry.kt",
            "OverlayController.kt"
        )) {
            assertFalse(
                "bare startActivity in $name",
                bare.containsMatchIn(src(name))
            )
        }
        assertTrue(src("Actions.kt").contains("route=gemini-app"))
        // Scanner open extinguishes our torch first (camera
        // conflict), proactively.
        assertTrue(
            src("Scanner.kt")
                .contains("FlashlightSource.extinguish(\"scanner\")"))
        // Four-finger summon defaults OFF until proven.
        assertTrue(
            src("Prefs.kt").contains(
                "bool(\"four_finger_summon\", false)"))
        // Orphaned shell torch stays removed; AIDL ids 4-6
        // stable, retired 2/3 never reused.
        assertFalse(src("ShizukuHelper.kt")
            .contains("TorchShellClient"))
        assertFalse(src("ShellService.kt")
            .contains("setTorchStrength"))
        assertFalse(src("ShellService.kt")
            .contains("getTorchStrength"))
    }

    // -- Gate A: every card body is a tap-to-open target -----

    @Test fun wholeCardBodyTapTargetsExist() {
        val cards = src("IslandCards.kt")
        // Media (YouTube Music / others): whole shell.
        assertTrue(cards.contains("\"music_card_open\""))
        assertTrue(cards.contains("MediaSource.openApp(context, card.packageName)"))
        // Message / generic / call: whole body, controls
        // consume their own touches as children.
        assertTrue(
            cards.contains("Whole expanded card body tappable"))
        assertTrue(cards.contains("fireContentIntent(context, card, \"notif_open\")"))
        // Maps: header + whole body + Open Maps button.
        assertTrue(cards.contains("\"nav_open_body\""))
        assertTrue(cards.contains("\"nav_open\""))
        // Download: whole row always opens — completed opens
        // the file, incomplete/failed opens the app and the
        // card stays (Nut Cracker). No complete-only gate.
        assertTrue(cards.contains("\"progress_open_file\""))
        assertTrue(cards.contains("\"progress_open_app\""))
        assertFalse(cards.contains("val openFile = complete"))
        // Sports: whole body opens, not only the button.
        assertTrue(cards.contains("\"sports_open_body\""))
        assertTrue(cards.contains("\"sports_open\""))
        // Pill long-press never claims a media open it cannot
        // verify (openApp is Unit/suppressing).
        assertFalse(
            src("OverlayController.kt").contains("opened = true"))
        // Voice / clock / rest / sports bodies.
        assertTrue(cards.contains("\"voice_open\""))
        assertTrue(cards.contains("\"clock_open\""))
        assertTrue(cards.contains("\"gravl_rest_open\""))
        assertTrue(cards.contains("\"sports_open\""))
        val glimpse = src("GlimpseCards.kt")
        assertTrue(glimpse.contains("\"payment_open\""))
        assertTrue(glimpse.contains("\"live_update_open\""))
        assertTrue(glimpse.contains("\"otp_redacted_open\""))
    }

    @Test fun contentIntentFailureFallsBackToLaunch() {
        val cards = src("IslandCards.kt")
        // Null PI and cancelled/stale PI both fall back to
        // launching the package; neither returns a fake true.
        assertTrue(cards.contains("contentIntent fallback launch"))
        assertTrue(cards.contains("fallbackOpened="))
        assertTrue(
            cards.contains(
                "BalLaunch.launchPackage(\n" +
                    "            context, card.packageName)"))
    }

    @Test fun mediaBridgeClearsStaleContentIntentOnSwitch() {
        // MediaSource is not edited by this gate; assert the
        // package-switch clear stays (stale open/control).
        val media = src("MediaSource.kt")
        // v4.2.45: per-package bounded store replaces the
        // single slot; wholesale replace per package means a
        // stale contentIntent can never serve another app.
        assertTrue(media.contains("BoundedPackageStore<Entry>"))
        assertTrue(media.contains("store.get(packageName)"))
        assertTrue(media.contains("fun contentIntentFor"))
        assertTrue(media.contains("BalLaunch.send(context, pi)"))
        assertTrue(
            media.contains("BalLaunch.launchPackage(context, pkg)"))
    }

    // -- Gate B: breaker + honest AP survival ----------------

    @Test fun fastUnbindBreakerTripsAtTwoInWindow() {
        // Ashik pattern: unbind ~2.2s after bind, twice.
        val now = 1_000_000L
        var history = A11yBindLogic.record(
            emptyList(), boundMs = 2_200L, nowMs = now)
        assertFalse(A11yBindLogic.tripped(history, now))
        assertTrue(A11yBindLogic.mayRestart(history, now))
        history = A11yBindLogic.record(
            history, boundMs = 2_200L, nowMs = now + 60_000L)
        assertTrue(
            A11yBindLogic.tripped(history, now + 60_000L))
        assertFalse(
            A11yBindLogic.mayRestart(history, now + 60_000L))
        assertTrue(
            A11yBindLogic.guidanceDue(
                history, now + 60_000L, lastGuidanceMs = 0L))
        // Healthy bind clears; guidance stays throttled.
        assertTrue(
            A11yBindLogic.record(
                history, boundMs = 45_000L,
                nowMs = now + 120_000L).isEmpty())
        assertFalse(
            A11yBindLogic.guidanceDue(
                history, now + 120_000L,
                lastGuidanceMs = now + 60_000L))
    }

    @Test fun advancedProtectionWordingIsHonest() {
        val toast = PermissionWarningLogic.toastText(
            PermissionWarningLogic.Kind.ACCESSIBILITY,
            PermissionWarningLogic.State
                .ADVANCED_PROTECTION_LIMITED
        )
        assertEquals(
            "Advanced Protection is on. " +
                "Island is in limited mode.", toast)
        // Never the off/on loop: the row is greyed out.
        assertFalse(toast!!.contains("turn off"))
        assertTrue(
            PermissionWarningLogic.AP_EXPLANATION
                .contains("limited"))
        assertFalse(
            PermissionWarningLogic.AP_EXPLANATION
                .contains("turn off, then on"))
    }

    @Test fun unbindDiagCarriesBoundMsAndApState() {
        val a11y = src(
            "ExpressiveIslandAccessibilityService.kt")
        assertTrue(a11y.contains("boundMs=\$boundMs"))
        // Probe diag distinguishes on/off/probe-fail; a probe
        // failure must never log as AP off.
        assertTrue(a11y.contains("ap=\$apProbe"))
        assertTrue(
            a11y.contains("AdvancedProtection.probe(this)"))
        val ap = src("AdvancedProtection.kt")
        assertTrue(ap.contains("PROBE_FAIL(\"probe-fail\")"))
        assertTrue(ap.contains("enum class Probe"))
        // Breaker/guidance toast is AP-aware: limited-mode
        // wording under AP, repair steps only otherwise.
        assertTrue(a11y.contains("if (advancedProtection)"))
        assertTrue(
            a11y.contains("for repair steps"))
        // Lockdown-gated (Android 16 AP-on is not limited);
        // the old isEnabled assert was the broken gate.
        assertTrue(
            a11y.contains("AdvancedProtection.lockdown("))
        assertTrue(
            a11y.contains("AdvancedProtection.showPopup(this)"))
        assertTrue(a11y.contains("breakerTripped="))
        // AP toast branch, not repair-steps wording.
        assertTrue(
            PermissionWarningLogic.AP_EXPLANATION
                .contains("limited"))
        // Snapshot diag is structure-only with ap= too.
        val snap = PermissionWarningLogic.Snapshot(
            notification =
                PermissionWarningLogic.State.GRANTED_BOUND,
            accessibility = PermissionWarningLogic.State
                .ADVANCED_PROTECTION_LIMITED,
            advancedProtection = true,
            overlayGranted = true,
            liveUpdateMirrorOn = false,
            breakerTripped = true
        )
        assertTrue(snap.diagLine().contains("ap=on"))
        assertTrue(snap.accessibilityLimited)
        // Probe-fail diag is explicit, never ap=off.
        val probeFail = snap.copy(
            advancedProtection = false, apProbe = "probe-fail")
        assertTrue(
            probeFail.diagLine().contains("ap=probe-fail"))
        assertFalse(probeFail.diagLine().contains("ap=off"))
    }

    @Test fun repairPageWiredToSnapshotAndApSafe() {
        val repair = src("SettingsV443.kt")
        // Same snapshot + repairItems as toast/Setup/Home.
        assertTrue(
            repair.contains("PermissionSnapshot.flow.collectAsState()"))
        assertTrue(
            repair.contains(
                "snapshot.repairItems(batteryOk, shizukuOk)"))
        // live_update row toggles the mirror + refreshes it.
        assertTrue(repair.contains("\"live_update\""))
        assertTrue(repair.contains("Prefs.liveUpdateMirror = on"))
        assertTrue(repair.contains("LiveMirror.refresh()"))
        // AP limited: explanation + step-0 check replace the
        // off/on repair steps (steps only in the else branch).
        assertTrue(repair.contains("if (limited)"))
        assertTrue(
            repair.contains("PermissionWarningLogic.AP_EXPLANATION"))
        assertTrue(repair.contains("AP_POPUP_ACTION"))
        assertTrue(repair.contains("AP_STEPS"))
        assertFalse(repair.contains("INSTALL_SOURCE_HINT"))
        assertTrue(
            repair.contains(
                "} else if (snapshot.breakerTripped"))
        assertTrue(
            repair.contains("0 · Advanced Protection"))
        // NotificationsPage reads the live snapshot too;
        // CHECKING never flashes the warning card.
        val settings = src("SettingsUi.kt")
        assertTrue(settings.contains("listenerChecking"))
        assertTrue(
            settings.contains(
                "if (!listenerBound && !listenerChecking)"))
    }
}

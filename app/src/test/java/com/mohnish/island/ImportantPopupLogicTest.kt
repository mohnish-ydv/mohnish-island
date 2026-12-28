package com.mohnish.island

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Important-message popup (2026-12-21): queue one at a time,
 * dedupe per episode key, X dismiss advances, urgent call/OTP
 * defers the background overlay, AP copy is honest. Source
 * gates: important sites must not regress to Toast.
 */
class ImportantPopupLogicTest {

    private fun item(key: String) =
        ImportantPopupLogic.Item(key, "Title $key", "Body")

    private fun src(name: String): String {
        val roots = listOf(
            "app/src/main/java/com/mohnish/island",
            "src/main/java/com/mohnish/island",
            "../app/src/main/java/com/mohnish/island"
        )
        for (r in roots) {
            val f = File(r, name)
            if (f.exists()) return f.readText()
        }
        error("source not found: $name")
    }

    @Test fun queueOneAtATimeFifo() {
        var q = ImportantPopupLogic.Queue()
        q = ImportantPopupLogic.enqueue(q, item("a"))
        q = ImportantPopupLogic.enqueue(q, item("b"))
        q = ImportantPopupLogic.enqueue(q, item("c"))
        assertEquals("a", q.current?.key)
        assertEquals(listOf("b", "c"), q.pending.map { it.key })
        q = ImportantPopupLogic.dismiss(q)
        assertEquals("b", q.current?.key)
        q = ImportantPopupLogic.dismiss(q)
        assertEquals("c", q.current?.key)
        q = ImportantPopupLogic.dismiss(q)
        assertNull(q.current)
        // Dismiss on empty is a no-op, never a crash.
        assertNull(ImportantPopupLogic.dismiss(q).current)
    }

    @Test fun sameKeyOncePerEpisode() {
        var q = ImportantPopupLogic.enqueue(
            ImportantPopupLogic.Queue(), item("perm"))
        val again = ImportantPopupLogic.enqueue(q, item("perm"))
        assertSame(q, again)
        q = ImportantPopupLogic.enqueue(q, item("other"))
        assertSame(
            q, ImportantPopupLogic.enqueue(q, item("other")))
        // After dismiss the key may warn again (new episode;
        // caller throttle still applies upstream).
        q = ImportantPopupLogic.dismiss(q)
        q = ImportantPopupLogic.dismiss(q)
        q = ImportantPopupLogic.enqueue(q, item("perm"))
        assertEquals("perm", q.current?.key)
    }

    @Test fun queueCappedNoSpam() {
        var q = ImportantPopupLogic.Queue()
        repeat(20) {
            q = ImportantPopupLogic.enqueue(q, item("k$it"))
        }
        assertEquals(ImportantPopupLogic.MAX_QUEUE, q.size)
    }

    @Test fun urgentCallAndOtpDeferOverlay() {
        val otp = CardData(type = CardType.OTP)
        val call = CardData(
            type = CardType.GRAVL,
            extra = mapOf("call" to "true"))
        val callState = CardData(
            type = CardType.GRAVL,
            extra = mapOf("callState" to "ongoing"))
        val media = CardData(type = CardType.MEDIA)
        assertTrue(ImportantPopupLogic.urgentActive(listOf(otp)))
        assertTrue(ImportantPopupLogic.urgentActive(listOf(call)))
        assertTrue(
            ImportantPopupLogic.urgentActive(listOf(callState)))
        assertFalse(
            ImportantPopupLogic.urgentActive(listOf(media)))
        assertFalse(ImportantPopupLogic.urgentActive(emptyList()))
        // Overlay only: background + permission + waiting +
        // no urgent alert. Activity host owns it in front.
        assertTrue(ImportantPopupLogic.overlayMayShow(
            activityForeground = false,
            canDrawOverlays = true,
            hasCurrent = true, urgent = false))
        assertFalse(ImportantPopupLogic.overlayMayShow(
            activityForeground = false,
            canDrawOverlays = true,
            hasCurrent = true, urgent = true))
        assertFalse(ImportantPopupLogic.overlayMayShow(
            activityForeground = true,
            canDrawOverlays = true,
            hasCurrent = true, urgent = false))
        assertFalse(ImportantPopupLogic.overlayMayShow(
            activityForeground = false,
            canDrawOverlays = false,
            hasCurrent = true, urgent = false))
    }

    // -- Advanced Protection honesty ---------------------------

    @Test fun android16ApOnIsNotLimited() {
        // Lockdown is SDK 37 / restriction only.
        assertFalse(AdvancedProtection.lockdown(
            apOn = true, restriction = false, sdkInt = 36))
        assertTrue(AdvancedProtection.lockdown(
            apOn = true, restriction = false, sdkInt = 37))
        assertTrue(AdvancedProtection.lockdown(
            apOn = false, restriction = true, sdkInt = 36))
        assertFalse(AdvancedProtection.lockdown(
            apOn = false, restriction = false, sdkInt = 37))
        // Episode: AP on, no lockdown, granted-unbound follows
        // the normal grace path, never LIMITED.
        val ep = PermissionWarningLogic.Episode(
            PermissionWarningLogic.Kind.ACCESSIBILITY)
        val r = PermissionWarningLogic.Reading(
            granted = true, bound = false,
            advancedProtection = true, apLockdown = false)
        assertEquals(
            PermissionWarningLogic.State.CHECKING,
            ep.onReading(r, 0L).state)
        assertEquals(
            PermissionWarningLogic.State.GRANTED_NOT_BOUND,
            ep.onReading(r, 5000L).state)
    }

    @Test fun apCopyLessSecureChoiceKeepOnPath() {
        val e = PermissionWarningLogic.AP_EXPLANATION
        assertTrue(e.contains("less secure"))
        assertTrue(e.contains("choice is yours"))
        assertTrue(e.contains("keep it on"))
        assertTrue(e.contains("Live Update"))
        assertTrue(e.contains("limited mode"))
        assertFalse(e.contains("turn off, then on"))
        val steps = PermissionWarningLogic.AP_STEPS
        assertTrue(steps.contains("Pixel"))
        assertTrue(steps.contains("Samsung"))
        assertTrue(steps.contains("ColorOS"))
        assertTrue(
            PermissionWarningLogic.AP_POPUP_BODY
                .contains("less secure"))
    }

    @Test fun apManifestPermissionAndNoShizukuOff() {
        val manifest = listOf(
            "app/src/main/AndroidManifest.xml",
            "src/main/AndroidManifest.xml"
        ).map(::File).first { it.exists() }.readText()
        assertTrue(manifest.contains(
            "QUERY_ADVANCED_PROTECTION_MODE"))
        val ap = src("AdvancedProtection.kt")
        // Opener chain + route diag, never a setter/Shizuku.
        assertTrue(ap.contains("apOpen route="))
        assertTrue(ap.contains("ACTION_SECURITY_SETTINGS"))
        assertFalse(ap.contains("ShizukuHelper"))
        assertFalse(ap.contains("setAdvancedProtection"))
        // AP card must not carry the install-source hint.
        assertFalse(src("SettingsV443.kt")
            .contains("INSTALL_SOURCE_HINT"))
    }

    @Test fun importantSitesUsePopupNotToast() {
        // Permission warning + breaker + torch + assistant.
        assertTrue(src("AdvancedProtection.kt")
            .contains("ImportantPopupHub.show("))
        assertFalse(src("AdvancedProtection.kt")
            .contains("Toast.makeText"))
        assertTrue(src("ExpressiveIslandAccessibilityService.kt")
            .contains("AdvancedProtection.showPopup(this)"))
        assertFalse(src("TorchController.kt")
            .contains("Toast.makeText"))
        assertFalse(src("AssistantEntry.kt")
            .contains("Toast.makeText"))
        assertFalse(src("CallControls.kt")
            .contains("Toast.makeText"))
        assertFalse(src("Actions.kt").contains("Toast.makeText"))
        // Hosts wired: settings glass + activity foreground.
        assertTrue(src("SettingsUi.kt")
            .contains("ImportantPopupHost()"))
        assertTrue(src("MainActivity.kt")
            .contains("setActivityForeground"))
        // Card has a cross with Close semantics.
        val popup = src("ImportantPopup.kt")
        assertTrue(popup.contains("Glyph.CLOSE"))
        assertTrue(popup.contains("contentDescription = \"Close\""))
        assertTrue(popup.contains("glassSurface(radius = 30)"))
    }
}

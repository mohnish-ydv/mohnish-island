package com.mohnish.island

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** v4.2.64: QR persistent card, user categories,
 *  complete backup round-trip. */
class V464Test {

    private fun qr(id: String, cat: String? = null) = SavedQr(
        id = id, name = id, type = QrContentType.TEXT,
        fields = mapOf("text" to "hello"),
        categoryId = cat
    )

    @Test fun qrCardNeverSwipeDismissible() {
        assertEquals(
            CardGestureLogic.Gesture.NONE,
            CardGestureLogic.gestureFor(
                typeKey = "myqr", hasSbnKey = false,
                isPreview = false, sheetOpen = false,
                replyingThisCard = false, isCall = false,
                clearable = false, isOngoing = true,
                isOn = false
            )
        )
        assertEquals(
            SwipeDismissLogic.DismissMode.SPRING_BACK,
            SwipeDismissLogic.dismissMode(
                hasSbnKey = false, isPreview = false,
                typeKey = "myqr", isCall = false,
                clearable = false, sheetOpen = false,
                replyingThisCard = false
            )
        )
    }

    @Test fun categoriesCreateRenameDeleteFilter() {
        val pay = QrCategoryLogic.create(
            emptyList(), "  Payment ", 1000L)!!
        assertEquals("Payment", pay.name)
        // Duplicate ignoring case rejected.
        assertNull(
            QrCategoryLogic.create(listOf(pay), "payment", 2L))
        assertNull(QrCategoryLogic.create(listOf(pay), " ", 2L))
        val contact = QrCategoryLogic.create(
            listOf(pay), "Contact", 2000L)!!
        val cats = listOf(pay, contact)
        val renamed = QrCategoryLogic.rename(
            cats, pay.id, "UPI")!!
        assertEquals("UPI", renamed[0].name)
        assertNull(
            QrCategoryLogic.rename(cats, pay.id, "contact"))
        val qrs = listOf(
            qr("a", pay.id), qr("b", contact.id), qr("c"))
        assertEquals(
            listOf("a"),
            QrCategoryLogic.filter(qrs, pay.id).map { it.id })
        assertEquals(3, QrCategoryLogic.filter(qrs, null).size)
        assertEquals(
            cats,
            QrCategoryLogic.usedCategories(cats, qrs))
        // Delete unassigns, never deletes QRs.
        val (nextCats, nextQrs) =
            QrCategoryLogic.delete(cats, qrs, pay.id)
        assertEquals(listOf(contact), nextCats)
        assertEquals(3, nextQrs.size)
        assertNull(nextQrs[0].categoryId)
        // Encode/decode round-trip with tricky name.
        val tricky = listOf(QrCategory("cat_1", "My Pay ₹"))
        assertEquals(
            tricky,
            QrCategoryLogic.decode(
                QrCategoryLogic.encode(tricky)))
    }

    @Test fun qrCategorySurvivesLibraryRoundTrip() {
        val list = listOf(qr("a", "cat_1"), qr("b"))
        val decoded = QrStudio.decodeLibrary(
            QrStudio.encodeLibrary(list))
        assertEquals("cat_1", decoded[0].categoryId)
        assertNull(decoded[1].categoryId)
        // Old library without categoryId still decodes.
        val old = QrStudio.encodeLibrary(list)
            .replace(Regex("categoryId=[^\n]*\n?"), "")
        assertNull(
            QrStudio.decodeLibrary(old)[0].categoryId)
    }

    @Test fun backupCompleteRoundTrip() {
        val bigQr = "x".repeat(50_000)
        val values = mapOf<String, Any?>(
            "master_enabled" to true,
            "pure_black_island" to true,
            "idle_pill_enabled" to true,
            "toolbox_tools" to "torch,myqr,scanner",
            "qr_library_v462" to bigQr,
            "qr_categories_v464" to "cat_1\tPayment",
            "qr_selected_id" to "qr_1",
            "pin_history" to "note one",
            "storage_refs" to "link|t|https://x|1",
            "scheduled_pins_v449" to "pin",
            "pomodoro_presets" to "Classic",
            "countdowns" to "Trip\\nName|123",
            "hidden_apps" to setOf("com.example.app"),
            "notification_enabled_apps" to setOf("com.a"),
            "app_tap_com.example.app" to "open",
            AlertColours.ALL_KEY to "material_you",
            // Device/session state must never export.
            "safe_mode_v445" to true,
            "torch_route" to "SHELL",
            "bluetooth_excluded_device_addresses" to
                setOf("AA:BB"),
            "selected_widget_id" to 7
        )
        val files = listOf(
            BackupLogic.BackupFile("qr/logo_1.png", "aGVsbG8="),
            BackupLogic.BackupFile(
                "shared/shared_1.pdf", "d29ybGQ="),
            BackupLogic.BackupFile("../evil", "AAAA")
        )
        val encoded = BackupLogic.encode(values, files)
        val decoded = BackupLogic.decodeFull(encoded)!!
        assertEquals(true, decoded.settings["master_enabled"])
        assertEquals(true, decoded.settings["idle_pill_enabled"])
        assertEquals(bigQr, decoded.settings["qr_library_v462"])
        assertEquals(
            "cat_1\tPayment",
            decoded.settings["qr_categories_v464"])
        assertEquals("note one", decoded.settings["pin_history"])
        assertEquals(
            "Trip\\nName|123", decoded.settings["countdowns"])
        assertEquals(
            setOf("com.example.app"),
            decoded.settings["hidden_apps"])
        assertEquals(
            "open",
            decoded.settings["app_tap_com.example.app"])
        assertFalse(decoded.settings.containsKey("safe_mode_v445"))
        assertFalse(decoded.settings.containsKey("torch_route"))
        assertFalse(
            decoded.settings.containsKey(
                "bluetooth_excluded_device_addresses"))
        assertFalse(
            decoded.settings.containsKey("selected_widget_id"))
        assertEquals(
            listOf("qr/logo_1.png", "shared/shared_1.pdf"),
            decoded.files.map { it.path })
        assertEquals("aGVsbG8=", decoded.files[0].base64)
    }

    @Test fun backupV1StillRestores() {
        val v1 = """{"app":"mohnish-island-backup",""" +
            """"version":1,"settings":{"master_enabled":true,""" +
            """"toolbox_tools":"torch,scanner"}}"""
        val decoded = BackupLogic.decodeFull(v1)!!
        assertEquals(true, decoded.settings["master_enabled"])
        assertTrue(decoded.files.isEmpty())
        assertNotNull(BackupLogic.decode(v1))
    }

    @Test fun backupFilePathGuard() {
        assertTrue(BackupLogic.validFilePath("qr/a.png"))
        assertTrue(BackupLogic.validFilePath("shared/b.pdf"))
        assertFalse(BackupLogic.validFilePath("../a"))
        assertFalse(BackupLogic.validFilePath("qr/../a"))
        assertFalse(BackupLogic.validFilePath("/qr/a"))
        assertFalse(BackupLogic.validFilePath("other/a"))
    }
}

package com.mohnish.island

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** QR studio (v4.2.62): payloads, style guardrails,
 *  library serialisation, legacy migration, EC levels. */
class QrStudioTest {

    private fun qr(
        type: QrContentType,
        fields: Map<String, String>,
        style: QrStyle = QrStyle(),
        name: String = "Test"
    ) = SavedQr(
        id = "qr_test", name = name, type = type,
        fields = fields, style = style
    )

    @Test fun payloadBuilders() {
        assertEquals(
            "Hello",
            qr(QrContentType.TEXT, mapOf("text" to " Hello "))
                .payload
        )
        assertEquals(
            "https://example.com/x",
            qr(
                QrContentType.URL,
                mapOf("url" to "example.com/x")
            ).payload
        )
        assertNull(
            qr(QrContentType.URL, mapOf("url" to "nope"))
                .payload
        )
        assertEquals(
            "WIFI:T:WPA;S:Home;P:secret123;;",
            qr(
                QrContentType.WIFI,
                mapOf(
                    "ssid" to "Home",
                    "password" to "secret123"
                )
            ).payload
        )
        assertTrue(
            qr(
                QrContentType.UPI,
                mapOf(
                    "upiId" to "mohnish@okhdfcbank",
                    "name" to "Mohnish", "amount" to "50"
                )
            ).payload!!.contains("am=50")
        )
        assertEquals(
            "tel:+919876543210",
            qr(
                QrContentType.PHONE,
                mapOf("phone" to "+91 98765-43210")
            ).payload
        )
        assertTrue(
            qr(
                QrContentType.EMAIL,
                mapOf(
                    "email" to "a@b.com",
                    "subject" to "Hi there"
                )
            ).payload!!.startsWith(
                "mailto:a@b.com?subject=Hi%20there"
            )
        )
        assertEquals(
            "SMSTO:9876543210:Hello",
            qr(
                QrContentType.SMS,
                mapOf(
                    "phone" to "9876543210",
                    "message" to "Hello"
                )
            ).payload
        )
        assertEquals(
            "geo:28.613900,77.209000?q=Delhi",
            qr(
                QrContentType.LOCATION,
                mapOf(
                    "lat" to "28.6139", "lng" to "77.2090",
                    "label" to "Delhi"
                )
            ).payload
        )
        assertNull(
            qr(
                QrContentType.LOCATION,
                mapOf("lat" to "999", "lng" to "0")
            ).payload
        )
        val vcard = qr(
            QrContentType.CONTACT,
            mapOf(
                "name" to "Mohnish",
                "phone" to "9876543210",
                "email" to "a@b.com"
            )
        ).payload!!
        assertTrue(vcard.startsWith("BEGIN:VCARD"))
        assertTrue(vcard.contains("FN:Mohnish"))
        assertTrue(vcard.contains("TEL;TYPE=CELL:9876543210"))
        assertTrue(vcard.endsWith("END:VCARD"))
        // Pasted / imported content is preserved exactly.
        assertEquals(
            "upi://pay?pa=x@ybank&cu=INR",
            qr(
                QrContentType.RAW,
                mapOf("text" to "upi://pay?pa=x@ybank&cu=INR")
            ).payload
        )
    }

    @Test fun contrastGuardrails() {
        assertTrue(
            QrStudio.contrastRatio(0xFF000000, 0xFFFFFFFF) > 20
        )
        assertEquals(
            1.0,
            QrStudio.contrastRatio(0xFFFFFFFF, 0xFFFFFFFF),
            0.001
        )
        // Near-identical colours: blocked, never silent.
        val bad = qr(
            QrContentType.TEXT, mapOf("text" to "Hi"),
            QrStyle(fgArgb = 0xFFEEEEEE, bgArgb = 0xFFFFFFFF)
        )
        assertNotNull(QrStudio.errorFor(bad))
        // Gradient end is checked too.
        val badGradient = qr(
            QrContentType.TEXT, mapOf("text" to "Hi"),
            QrStyle(
                fgArgb = 0xFF000000, bgArgb = 0xFFFFFFFF,
                fg2Argb = 0xFFF2F2F2
            )
        )
        assertNotNull(QrStudio.errorFor(badGradient))
        // Eye colour is checked too.
        val badEye = qr(
            QrContentType.TEXT, mapOf("text" to "Hi"),
            QrStyle(eyeArgb = 0xFFFAFAFA)
        )
        assertNotNull(QrStudio.errorFor(badEye))
        // Default black on white: clean.
        val good = qr(
            QrContentType.TEXT, mapOf("text" to "Hi")
        )
        assertNull(QrStudio.errorFor(good))
        assertNull(QrStudio.warningFor(good))
        // Small quiet zone warns.
        val tight = qr(
            QrContentType.TEXT, mapOf("text" to "Hi"),
            QrStyle(quietZone = 2)
        )
        assertNotNull(QrStudio.warningFor(tight))
    }

    @Test fun logoRaisesEcAndCapsPayload() {
        val style = QrStyle(
            ecLevel = QrEcLevel.L, logoFile = "logo.png"
        )
        assertEquals(QrEcLevel.H, style.effectiveEc)
        assertTrue(QrStudio.MAX_LOGO_FRACTION <= 0.25f)
        // Long text + logo (H capacity) is rejected.
        val long = qr(
            QrContentType.TEXT,
            mapOf("text" to "a".repeat(150)),
            style
        )
        assertNotNull(QrStudio.errorFor(long))
        val fits = qr(
            QrContentType.TEXT,
            mapOf("text" to "a".repeat(100)), style
        )
        assertNull(QrStudio.errorFor(fits))
    }

    @Test fun ecLevelsEncode() {
        assertEquals(271, QrEncoder.maxBytes(QrEcLevel.L))
        assertEquals(213, QrEncoder.maxBytes(QrEcLevel.M))
        assertEquals(151, QrEncoder.maxBytes(QrEcLevel.Q))
        assertEquals(119, QrEncoder.maxBytes(QrEcLevel.H))
        for (ec in QrEcLevel.entries) {
            assertNotNull(
                "$ec", QrEncoder.encode("HELLO QR", ec)
            )
            assertNotNull(
                "$ec max",
                QrEncoder.encode(
                    "a".repeat(QrEncoder.maxBytes(ec)), ec
                )
            )
            assertNull(
                "$ec over",
                QrEncoder.encode(
                    "a".repeat(QrEncoder.maxBytes(ec) + 1), ec
                )
            )
        }
        // Known format-information values.
        assertEquals(
            0x77C4, QrEncoder.formatBits(QrEcLevel.L, 0)
        )
        assertEquals(
            0x1689, QrEncoder.formatBits(QrEcLevel.H, 0)
        )
    }

    @Test fun libraryRoundTrip() {
        val list = listOf(
            qr(
                QrContentType.WIFI,
                mapOf(
                    "ssid" to "Home;Net",
                    "password" to "p@ss=word&%",
                    "security" to "WPA", "hidden" to "true"
                ),
                QrStyle(
                    fgArgb = 0xFF0A4D8C, bgArgb = 0xFFFFF3D6,
                    fg2Argb = 0xFFBF5AF2,
                    moduleShape = QrModuleShape.DOTS,
                    eyeShape = QrEyeShape.CIRCLE,
                    eyeArgb = 0xFFD70015, quietZone = 3,
                    ecLevel = QrEcLevel.Q, label = "Scan me",
                    exportSizePx = 2048,
                    logoFile = "logo_1.png"
                ),
                name = "Home Wi-Fi"
            ),
            SavedQr(
                id = "qr_img", name = "Imported",
                type = QrContentType.RAW,
                source = QrSource.IMPORTED_IMAGE,
                imageFile = "import_1.png", updatedAt = 42L
            )
        )
        val decoded = QrStudio.decodeLibrary(
            QrStudio.encodeLibrary(list)
        )
        assertEquals(list, decoded)
        assertTrue(decoded[1].isImageOnly)
        assertNull(QrStudio.errorFor(decoded[1]))
        // Tolerant decode.
        assertTrue(QrStudio.decodeLibrary("").isEmpty())
        assertTrue(
            QrStudio.decodeLibrary("garbage\n===\n=x")
                .isEmpty()
        )
    }

    @Test fun legacyMigrationPreserves() {
        val setup = MyQrSetup(
            upiId = "mohnish@okhdfcbank",
            payeeName = "Mohnish",
            wifiSsid = "Home", wifiPassword = "secret123",
            loyaltyLabel = "Store", loyaltyCode = "12345"
        )
        val migrated = QrStudio.migrateLegacy(setup, 1000L)
        assertEquals(3, migrated.size)
        assertEquals(
            MyQrLogic.payloadFor(setup, MyQrKind.UPI),
            migrated[0].payload
        )
        assertEquals(
            MyQrLogic.payloadFor(setup, MyQrKind.WIFI),
            migrated[1].payload
        )
        assertEquals("12345", migrated[2].payload)
        assertTrue(
            QrStudio.migrateLegacy(MyQrSetup(), 1L).isEmpty()
        )
    }

    @Test fun finderGeometryAndHex() {
        assertTrue(QrStudio.isFinderModule(0, 0, 29))
        assertTrue(QrStudio.isFinderModule(28, 6, 29))
        assertTrue(QrStudio.isFinderModule(6, 28, 29))
        assertFalse(QrStudio.isFinderModule(14, 14, 29))
        assertEquals(0xFF0A84FF, QrStudio.parseHex("#0A84FF"))
        assertEquals(0xFF0A84FF, QrStudio.parseHex("0a84ff"))
        assertNull(QrStudio.parseHex("#12345"))
        assertNull(QrStudio.parseHex("blue"))
        assertEquals("#0A84FF", QrStudio.hexOf(0xFF0A84FF))
    }

    @Test fun duplicateGetsNewId() {
        val original = qr(
            QrContentType.TEXT, mapOf("text" to "Hi")
        )
        val copy = QrStudio.duplicate(original, 5000L)
        assertTrue(copy.id != original.id)
        assertEquals("Test copy", copy.name)
        assertEquals(original.payload, copy.payload)
    }

    // v4.2.63 friction flow: steps + island switcher.
    @Test fun editorStepsFreeAndImageOnlySkipsDesign() {
        assertEquals(
            listOf(0, 1, 2), QrFlowLogic.steps(false)
        )
        assertEquals(listOf(0, 2), QrFlowLogic.steps(true))
        // Continue chain (never validity-gated in UI).
        assertEquals(1, QrFlowLogic.next(0, false))
        assertEquals(2, QrFlowLogic.next(1, false))
        assertNull(QrFlowLogic.next(2, false))
        assertEquals(2, QrFlowLogic.next(0, true))
        // Back chain; Content back = exit (null).
        assertEquals(1, QrFlowLogic.previous(2, false))
        assertEquals(0, QrFlowLogic.previous(1, false))
        assertNull(QrFlowLogic.previous(0, false))
        assertEquals(0, QrFlowLogic.previous(2, true))
        assertEquals(2, QrFlowLogic.normalise(1, true))
        assertEquals(0, QrFlowLogic.normalise(9, false))
    }

    @Test fun islandSwitcherWraps() {
        assertEquals(1, QrFlowLogic.switchIndex(0, 1, 3))
        assertEquals(0, QrFlowLogic.switchIndex(2, 1, 3))
        assertEquals(2, QrFlowLogic.switchIndex(0, -1, 3))
        assertEquals(0, QrFlowLogic.switchIndex(0, 1, 1))
        assertEquals(0, QrFlowLogic.switchIndex(0, 1, 0))
    }

    @Test fun createGridPrimaryPlusMoreCoversAllTypes() {
        val all = QrFlowLogic.primaryTypes +
            QrFlowLogic.moreTypes
        assertEquals(9, all.size)
        assertEquals(9, all.toSet().size)
        assertFalse(all.contains(QrContentType.RAW))
        assertEquals(
            QrContentType.UPI, QrFlowLogic.primaryTypes.first()
        )
    }
}

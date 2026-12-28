package com.mohnish.island

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MyQrUpiTest {

    // ---- My QR payloads + validation ------------------------------

    @Test fun upiIdValidation() {
        assertTrue(MyQrLogic.isValidUpiId("mohnish@okhdfcbank"))
        assertTrue(MyQrLogic.isValidUpiId("9876543210@paytm"))
        assertTrue(MyQrLogic.isValidUpiId("first.last-1@okaxis"))
        assertTrue(MyQrLogic.isValidUpiId("  Name@OKICICI "))
        assertFalse(MyQrLogic.isValidUpiId(""))
        assertFalse(MyQrLogic.isValidUpiId("no-at-sign"))
        assertFalse(MyQrLogic.isValidUpiId("a@okbank"))
        assertFalse(MyQrLogic.isValidUpiId("name@12345"))
        assertFalse(MyQrLogic.isValidUpiId("name@"))
        assertFalse(MyQrLogic.isValidUpiId("@okbank"))
        assertFalse(MyQrLogic.isValidUpiId("na me@okbank"))
        assertFalse(MyQrLogic.isValidUpiId("name..x@okbank"))
        assertEquals(
            "mohnish@okhdfcbank",
            MyQrLogic.normalizeUpiId("  Mohnish@OKHDFCBank ")
        )
        assertNotNull(MyQrLogic.upiIdError(""))
        assertNotNull(MyQrLogic.upiIdError("abc"))
        assertNull(MyQrLogic.upiIdError("abc@okbank"))
    }

    @Test fun buildUpiPayload() {
        assertEquals(
            "upi://pay?pa=mohnish@okhdfcbank" +
                "&pn=Mohnish%20Raj&cu=INR",
            MyQrLogic.buildUpiPayload(
                "Mohnish@okhdfcbank", "Mohnish Raj"
            )
        )
        assertEquals(
            "upi://pay?pa=a1@okaxis&cu=INR",
            MyQrLogic.buildUpiPayload("a1@okaxis")
        )
        assertEquals(
            "upi://pay?pa=a1@okaxis&pn=Shop&am=49.50" +
                "&cu=INR&tn=Tea%20%26%20bun",
            MyQrLogic.buildUpiPayload(
                "a1@okaxis", "Shop", "49.50", "Tea & bun"
            )
        )
        assertNull(MyQrLogic.buildUpiPayload("bad"))
        // A broken amount must never be baked into a QR.
        assertNull(
            MyQrLogic.buildUpiPayload(
                "a1@okaxis", "Shop", "49.505"
            )
        )
    }

    @Test fun buildWifiPayloadEscapes() {
        assertEquals(
            "WIFI:T:WPA;S:HomeNet;P:secret123;;",
            MyQrLogic.buildWifiPayload(
                "HomeNet", "secret123"
            )
        )
        // ; , : " and backslash are escaped in both fields.
        assertEquals(
            "WIFI:T:WPA;S:Home\\;Net\\,5G;" +
                "P:p\\:ss\\\"word\\\\;;",
            MyQrLogic.buildWifiPayload(
                "Home;Net,5G", "p:ss\"word\\"
            )
        )
        assertEquals(
            "WIFI:T:nopass;S:Cafe;;",
            MyQrLogic.buildWifiPayload(
                "Cafe", "", WifiSecurity.NOPASS
            )
        )
        assertEquals(
            "WIFI:T:WPA;S:Hidden;P:secret123;H:true;;",
            MyQrLogic.buildWifiPayload(
                "Hidden", "secret123",
                WifiSecurity.WPA, hidden = true
            )
        )
        assertNull(MyQrLogic.buildWifiPayload("", "secret123"))
        assertNull(
            MyQrLogic.buildWifiPayload("Home", "short")
        )
        assertEquals(
            "a\\;b\\,c\\:d\\\"e\\\\f",
            MyQrLogic.escapeWifiField("a;b,c:d\"e\\f")
        )
    }

    @Test fun loyaltyAndSetupPayloads() {
        assertEquals(
            "1234 5678",
            MyQrLogic.buildLoyaltyPayload(" 1234 5678 ")
        )
        assertNull(MyQrLogic.buildLoyaltyPayload("  "))
        val setup = MyQrSetup(
            upiId = "mohnish@okhdfcbank",
            payeeName = "Mohnish",
            wifiSsid = "Home",
            wifiPassword = "secret123",
            loyaltyLabel = "Store",
            loyaltyCode = "LOYAL-42"
        )
        assertEquals(
            listOf(
                MyQrKind.UPI, MyQrKind.WIFI,
                MyQrKind.LOYALTY
            ),
            setup.configuredKinds
        )
        assertEquals(
            "LOYAL-42",
            MyQrLogic.payloadFor(setup, MyQrKind.LOYALTY)
        )
        assertFalse(MyQrSetup().isConfigured(MyQrKind.UPI))
        assertNull(
            MyQrLogic.payloadFor(MyQrSetup(), MyQrKind.WIFI)
        )
        assertNotNull(
            MyQrLogic.errorFor(MyQrSetup(), MyQrKind.UPI)
        )
        assertNull(MyQrLogic.errorFor(setup, MyQrKind.UPI))
    }

    @Test fun setupEncodeDecodeRoundTrip() {
        val setup = MyQrSetup(
            upiId = "mohnish@okhdfcbank",
            payeeName = "Mohnish Raj & Co",
            wifiSsid = "Home;Net=5G",
            wifiPassword = "p@ss\nword%",
            wifiSecurity = WifiSecurity.WEP,
            wifiHidden = true,
            loyaltyLabel = "Café",
            loyaltyCode = "1234=5678"
        )
        assertEquals(
            setup,
            MyQrLogic.decodeSetup(
                MyQrLogic.encodeSetup(setup)
            )
        )
        assertEquals(
            MyQrSetup(), MyQrLogic.decodeSetup("")
        )
        // Garbage never throws, defaults survive.
        assertEquals(
            MyQrSetup(),
            MyQrLogic.decodeSetup("nonsense\n=bad\nx")
        )
    }

    // ---- QR encoder ------------------------------------------------

    @Test fun qrVersionAndCapacity() {
        assertEquals(1, QrEncoder.versionFor("a".repeat(14)))
        assertEquals(2, QrEncoder.versionFor("a".repeat(15)))
        assertEquals(
            10, QrEncoder.versionFor("a".repeat(213))
        )
        assertNull(QrEncoder.versionFor("a".repeat(214)))
        assertEquals(213, QrEncoder.maxBytes(QrEcLevel.M))
        assertEquals(151, QrEncoder.maxBytes(QrEcLevel.Q))
        assertNull(QrEncoder.encode("a".repeat(214)))
        assertNotNull(QrEncoder.encode("a".repeat(213)))
        assertNotNull(
            QrEncoder.encode(
                "a".repeat(151), QrEcLevel.Q
            )
        )
        assertNull(
            QrEncoder.encode(
                "a".repeat(152), QrEcLevel.Q
            )
        )
        // UTF-8 bytes count, not chars.
        assertEquals(
            2, QrEncoder.versionFor("₹".repeat(5))
        )
    }

    @Test fun qrFormatBitsKnownValues() {
        assertEquals(
            0x5412,
            QrEncoder.formatBits(QrEcLevel.M, 0)
        )
        assertEquals(
            0x45F9,
            QrEncoder.formatBits(QrEcLevel.M, 4)
        )
        assertEquals(
            0x355F,
            QrEncoder.formatBits(QrEcLevel.Q, 0)
        )
        assertEquals(
            0x2BED,
            QrEncoder.formatBits(QrEcLevel.Q, 7)
        )
    }

    @Test fun qrKnownAnswerHello() {
        // Pinned matrix: any change to data encoding,
        // Reed-Solomon, placement, masking or format bits
        // breaks this, which is the point.
        val matrix = QrEncoder.encode("HELLO")
        assertNotNull(matrix)
        matrix!!
        assertEquals(1, matrix.version)
        assertEquals(4, matrix.mask)
        assertEquals(21, matrix.size)
        assertEquals(HELLO_ROWS, matrix.rows())
    }

    @Test fun qrKnownAnswerUpiPayload() {
        val payload =
            "upi://pay?pa=mohnish@okhdfcbank" +
                "&pn=Mohnish&cu=INR"
        val matrix = QrEncoder.encode(payload)
        assertNotNull(matrix)
        matrix!!
        assertEquals(4, matrix.version)
        assertEquals(2, matrix.mask)
        assertEquals(33, matrix.size)
        assertEquals(561, matrix.darkCount)
        assertEquals(UPI_ROWS, matrix.rows())
    }

    @Test fun qrStructureFindersAndTiming() {
        val matrix = QrEncoder.encode(
            "WIFI:T:WPA;S:Home;P:secret123;;"
        )!!
        val size = matrix.size
        // Finder centres and corners.
        assertTrue(matrix.isDark(3, 3))
        assertTrue(matrix.isDark(size - 4, 3))
        assertTrue(matrix.isDark(3, size - 4))
        assertTrue(matrix.isDark(0, 0))
        assertFalse(matrix.isDark(1, 1))
        // Separators are light.
        assertFalse(matrix.isDark(7, 0))
        assertFalse(matrix.isDark(0, 7))
        // Timing alternates between the finders.
        for (i in 8 until size - 8) {
            assertEquals(i % 2 == 0, matrix.isDark(i, 6))
            assertEquals(i % 2 == 0, matrix.isDark(6, i))
        }
        // Dark module is always dark.
        assertTrue(matrix.isDark(8, size - 8))
        // Out of bounds reads light (quiet zone rendering).
        assertFalse(matrix.isDark(-1, 0))
        assertFalse(matrix.isDark(size, size))
    }

    @Test fun qrEncodesAllMyQrPayloadKinds() {
        val setup = MyQrSetup(
            upiId = "mohnish@okhdfcbank",
            payeeName = "Mohnish",
            wifiSsid = "Home;Net",
            wifiPassword = "secret123",
            loyaltyCode = "LOYALTY-1234567890"
        )
        for (kind in MyQrKind.entries) {
            val payload = MyQrLogic.payloadFor(setup, kind)
            assertNotNull(payload)
            assertNotNull(QrEncoder.encode(payload!!))
            assertNotNull(
                QrEncoder.encode(payload, QrEcLevel.Q)
            )
        }
    }

    // ---- UPI parse + warnings --------------------------------------

    @Test fun parseUpiBasic() {
        val preview = UpiLogic.parse(
            "upi://pay?pa=Shop@OKAxis&pn=Chai%20Point" +
                "&cu=INR"
        )
        assertNotNull(preview)
        preview!!
        assertEquals("shop@okaxis", preview.payeeVpa)
        assertEquals("Chai Point", preview.payeeName)
        assertNull(preview.amountText)
        assertNull(preview.displayAmount)
        assertEquals("INR", preview.currency)
        assertTrue(preview.isPayable)
        assertTrue(preview.warnings.isEmpty())
    }

    @Test fun parseUpiAmountAndNote() {
        val preview = UpiLogic.parse(
            "upi://pay?pa=shop@okaxis&pn=Chai+Point" +
                "&am=49.50&cu=INR&tn=Tea%20%26%20bun" +
                "&mc=5411&tr=TXN123"
        )!!
        assertEquals("Chai Point", preview.payeeName)
        assertEquals("49.50", preview.amountText)
        assertEquals(4950L, preview.amountPaise)
        assertEquals("₹49.50", preview.displayAmount)
        assertEquals("Tea & bun", preview.note)
        assertEquals("5411", preview.merchantCode)
        assertEquals("TXN123", preview.transactionRef)
        assertEquals(
            listOf(UpiWarning.AMOUNT_PREFILLED),
            preview.warnings
        )
        assertTrue(preview.isPayable)
    }

    @Test fun parseUpiWarnings() {
        // No name, no amount: payable but warned.
        val noName = UpiLogic.parse(
            "upi://pay?pa=shop@okaxis"
        )!!
        assertEquals(
            listOf(UpiWarning.NAME_MISSING),
            noName.warnings
        )
        assertTrue(noName.isPayable)
        assertEquals("INR", noName.currency)

        // Missing / invalid VPA: never payable.
        val missing = UpiLogic.parse(
            "upi://pay?pn=Shop&am=10"
        )!!
        assertTrue(
            UpiWarning.VPA_MISSING in missing.warnings
        )
        assertFalse(missing.isPayable)
        assertNull(UpiLogic.buildIntentUri(missing))

        val invalid = UpiLogic.parse(
            "upi://pay?pa=not-a-vpa&pn=Shop"
        )!!
        assertTrue(
            UpiWarning.VPA_INVALID in invalid.warnings
        )
        assertFalse(invalid.isPayable)

        // Broken amounts: warned, not payable.
        for (bad in listOf("0", "-5", "10.999", "1,000",
            "abc", "1e3")) {
            val preview = UpiLogic.parse(
                "upi://pay?pa=shop@okaxis&pn=S&am=$bad"
            )!!
            assertTrue(
                bad,
                UpiWarning.AMOUNT_INVALID in preview.warnings
            )
            assertFalse(bad, preview.isPayable)
        }

        // Non-INR currency is called out.
        val usd = UpiLogic.parse(
            "upi://pay?pa=shop@okaxis&pn=S&am=5&cu=USD"
        )!!
        assertTrue(
            UpiWarning.CURRENCY_NOT_INR in usd.warnings
        )
        assertEquals("USD", usd.currency)
    }

    @Test fun parseRejectsNonPayPayloads() {
        assertNull(UpiLogic.parse("https://example.com"))
        assertNull(UpiLogic.parse("WIFI:S:Home;P:x;;"))
        assertNull(UpiLogic.parse("upi://collect?pa=a@ok"))
        assertNull(UpiLogic.parse(""))
        assertTrue(UpiLogic.isUpiUri("UPI://pay?pa=a@ok"))
        // Case-insensitive scheme/host, fragment dropped,
        // first duplicate parameter wins.
        val preview = UpiLogic.parse(
            "UPI://PAY?pa=first@okaxis&pa=second@okaxis" +
                "&pn=Shop#frag"
        )!!
        assertEquals("first@okaxis", preview.payeeVpa)
        assertEquals("Shop", preview.payeeName)
    }

    @Test fun parseMinimumAmount() {
        val preview = UpiLogic.parse(
            "upi://pay?pa=shop@okaxis&pn=Shop&mam=100"
        )!!
        assertTrue(preview.isMinimumAmount)
        assertEquals(10000L, preview.amountPaise)
        assertEquals("₹100", preview.displayAmount)
        assertTrue(
            UpiWarning.AMOUNT_PREFILLED in preview.warnings
        )
    }

    @Test fun amountParseAndFormat() {
        assertEquals(4900L, UpiLogic.parseAmountPaise("49"))
        assertEquals(4950L, UpiLogic.parseAmountPaise("49.5"))
        assertEquals(
            4955L, UpiLogic.parseAmountPaise("49.55")
        )
        assertEquals(1L, UpiLogic.parseAmountPaise("0.01"))
        assertNull(UpiLogic.parseAmountPaise("0"))
        assertNull(UpiLogic.parseAmountPaise("0.00"))
        assertNull(UpiLogic.parseAmountPaise(".50"))
        assertNull(UpiLogic.parseAmountPaise("49."))
        assertNull(UpiLogic.parseAmountPaise("1234567890"))

        assertEquals("₹49", UpiLogic.formatAmountInr(4900))
        assertEquals(
            "₹49.50", UpiLogic.formatAmountInr(4950)
        )
        assertEquals(
            "₹0.01", UpiLogic.formatAmountInr(1)
        )
        assertEquals(
            "₹1,000", UpiLogic.formatAmountInr(100000)
        )
        assertEquals(
            "₹1,00,000",
            UpiLogic.formatAmountInr(10000000)
        )
        assertEquals(
            "₹12,34,567.89",
            UpiLogic.formatAmountInr(123456789)
        )
    }

    // ---- Intent URI + app detection (pure) -------------------------

    @Test fun buildIntentUriPreservesPayment() {
        val preview = UpiLogic.parse(
            "upi://pay?tn=Tea%20%26%20bun&am=49.00" +
                "&pa=Shop@OKAxis&pn=Chai%20Point" +
                "&mc=5411&tr=TXN123&cu=INR&extra=keep%20me"
        )!!
        // Canonical order, every parameter preserved and
        // re-encoded, amount string untouched: the chosen
        // app opens this exact payment, no re-scan.
        assertEquals(
            "upi://pay?pa=shop@okaxis&pn=Chai%20Point" +
                "&mc=5411&tr=TXN123&tn=Tea%20%26%20bun" +
                "&am=49.00&cu=INR&extra=keep%20me",
            UpiLogic.buildIntentUri(preview)
        )
        // cu added when the QR omitted it.
        val noCurrency = UpiLogic.parse(
            "upi://pay?pa=shop@okaxis&pn=Shop"
        )!!
        assertEquals(
            "upi://pay?pa=shop@okaxis&pn=Shop&cu=INR",
            UpiLogic.buildIntentUri(noCurrency)
        )
        // Round trip: our intent URI parses to the same
        // payment the scanner saw.
        val reparsed = UpiLogic.parse(
            UpiLogic.buildIntentUri(preview)!!
        )!!
        assertEquals(preview.payeeVpa, reparsed.payeeVpa)
        assertEquals(preview.payeeName, reparsed.payeeName)
        assertEquals(preview.amountPaise, reparsed.amountPaise)
        assertEquals(preview.note, reparsed.note)
        assertEquals(
            preview.transactionRef, reparsed.transactionRef
        )
    }

    @Test fun knownAppsAndInstalledFilter() {
        assertEquals(
            listOf(
                "com.phonepe.app",
                "com.google.android.apps.nbu.paisa.user",
                "net.one97.paytm",
                "in.org.npci.upiapp",
                "com.amazon.mShop.android.shopping"
            ),
            UpiLogic.KNOWN_APPS.map { it.packageName }
        )
        val installed = UpiLogic.installedApps(
            setOf("net.one97.paytm", "com.phonepe.app",
                "com.example.other")
        )
        // Display order is ours, not the set's.
        assertEquals(
            listOf("PhonePe", "Paytm"),
            installed.map { it.label }
        )
        assertTrue(
            UpiLogic.installedApps(emptySet()).isEmpty()
        )
    }

    @Test fun mergeResolvedApps() {
        val known = UpiLogic.installedApps(
            setOf("com.phonepe.app")
        )
        val merged = UpiLogic.mergeResolvedApps(
            known,
            resolved = listOf(
                "com.phonepe.app" to "PhonePe",
                "com.bank.upi" to "Bank UPI",
                "com.mohnish.island" to "Mohnish Island",
                "com.bank.upi" to "Bank UPI again",
                "" to "Blank"
            ),
            ownPackage = "com.mohnish.island"
        )
        assertEquals(
            listOf("PhonePe", "Bank UPI"),
            merged.map { it.label }
        )
        assertEquals("app:com.bank.upi", merged[1].id)
    }

    @Test fun orderAppsPreferredFirst() {
        val apps = UpiLogic.installedApps(
            setOf(
                "com.phonepe.app", "net.one97.paytm",
                "in.org.npci.upiapp"
            )
        )
        assertEquals(
            listOf("Paytm", "PhonePe", "BHIM"),
            UpiLogic.orderApps(apps, "net.one97.paytm")
                .map { it.label }
        )
        assertEquals(
            apps, UpiLogic.orderApps(apps, null)
        )
        assertEquals(
            apps,
            UpiLogic.orderApps(apps, "com.not.installed")
        )
    }

    private companion object {
        // Pinned QR matrices (see qrKnownAnswer* tests).
        val HELLO_ROWS = listOf(
            "#######.##.#..#######",
            "#.....#..##.#.#.....#",
            "#.###.#..####.#.###.#",
            "#.###.#.#..#..#.###.#",
            "#.###.#.#...#.#.###.#",
            "#.....#.#.##..#.....#",
            "#######.#.#.#.#######",
            "........#####........",
            "#...#.######.#####..#",
            "...###..#.###..#.####",
            "#.##..#.#.##..###..#.",
            "###..#...#...##.#....",
            "..#.###..#..###...##.",
            "........###.###..#.##",
            "#######.##..##...#.#.",
            "#.....#....##..#...#.",
            "#.###.#.#..#..###.#.#",
            "#.###.#....##....#.##",
            "#.###.#..###..####...",
            "#.....#..#...##......",
            "#######.#...#####.#.#"
        )
        val UPI_ROWS = listOf(
            "#######..#..#...#.####.#..#######",
            "#.....#...#....##.#..##...#.....#",
            "#.###.#.#.##..##.....##...#.###.#",
            "#.###.#.#.#.#..#..#....#..#.###.#",
            "#.###.#.#.########..#.##..#.###.#",
            "#.....#.#.#..##..#.#.##...#.....#",
            "#######.#.#.#.#.#.#.#.#.#.#######",
            "........####....#..######........",
            "#.#####..#.####..#.#..#...#####..",
            "#.#.##...###.#..###.#..##.#...#.#",
            "#..##.#.#.##.###.#...##..###..##.",
            "##.##.....####...##..##.#.##.##..",
            "#..#####....#.###..####.##.##....",
            ".#.###..####...#.##....#..#..#.##",
            "###.###.##..#######.#.#.#..#...#.",
            "##..#..#....##.#.....###.#.##.##.",
            "#.....#...##.#.#.#....#.##..##.#.",
            "#.##.#..#...###.#.###..#.##....##",
            "####..##..##..###.#.##..#.#.####.",
            "...###......#.#....#.##.##..#.#.#",
            "#.#.#.#####.##.#..#..##.##.###.#.",
            "####.#.##.###..###..#..####..#.##",
            "#..##.#..#.#..#...##.#..#.#.####.",
            "#......##...###.#.####..##..####.",
            "#.###.#..#..#.#..#.##.#######.#..",
            "........##......#####..##...#...#",
            "#######..###...#.#..#.###.#.#....",
            "#.....#.#..##...###..#.##...#.###",
            "#.###.#.##.##..##..#.##.#####...#",
            "#.###.#.##...###..#...##...###.##",
            "#.###.#.##....###.....##.###.##..",
            "#.....#...#..###..##.#......###..",
            "#######.##.###.#.#....#####.#..#."
        )
    }
}

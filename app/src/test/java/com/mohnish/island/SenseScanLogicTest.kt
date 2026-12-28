package com.mohnish.island

import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.MultiFormatReader
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeWriter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Screen Sense entity corpus (v4.2.66): labelled synthetic
 * screens (the text layer OCR/tree would deliver) measuring
 * precision/recall of the entity engine, plus merge,
 * segmentation, QR classification and a ZXing encode/decode
 * round-trip. ML Kit OCR/barcode are native and phone-gated;
 * this measures everything deterministic around them.
 */
class SenseScanLogicTest {

    private data class Case(
        val text: String,
        /** Expected (type to actionValue) pairs. */
        val expect: List<Pair<SenseEntityType, String>>,
        /** Types that must NOT appear. */
        val forbid: List<SenseEntityType> = emptyList()
    )

    private val corpus = listOf(
        // UPI id / email separation
        Case(
            "Pay to mohnish@okhdfcbank for chai",
            listOf(SenseEntityType.UPI_ID to "mohnish@okhdfcbank")
        ),
        Case(
            "UPI ID: shop.kirana@paytm",
            listOf(SenseEntityType.UPI_ID to "shop.kirana@paytm")
        ),
        Case(
            "Write to mohnish.ydv@gmail.com today",
            listOf(SenseEntityType.EMAIL to "mohnish.ydv@gmail.com"),
            listOf(SenseEntityType.UPI_ID)
        ),
        Case(
            "username@randomhandle is my handle",
            emptyList(), listOf(SenseEntityType.UPI_ID)
        ),
        Case(
            "Send UPI payment to 9876543210@upi",
            listOf(SenseEntityType.UPI_ID to "9876543210@upi")
        ),
        // Phone
        Case(
            "Call me on 98765 43210 after 6",
            listOf(SenseEntityType.PHONE to "+919876543210")
        ),
        Case(
            "WhatsApp +91-9812345678",
            listOf(SenseEntityType.PHONE to "+919812345678")
        ),
        Case(
            "Office: 011 4155 1234",
            emptyList(), listOf(SenseEntityType.PHONE)
        ),
        // OTP context gating (locked: no false positives)
        Case(
            "Your OTP is 482913. Do not share it.",
            listOf(SenseEntityType.OTP to "482913")
        ),
        Case(
            "482913 is your verification code",
            listOf(SenseEntityType.OTP to "482913")
        ),
        Case(
            "OTP ID 88273641 generated",
            emptyList(), listOf(SenseEntityType.OTP)
        ),
        Case(
            "Order 482913 delivered",
            emptyList(), listOf(SenseEntityType.OTP)
        ),
        Case(
            "आपका ओटीपी कोड 739201 है",
            listOf(SenseEntityType.OTP to "739201")
        ),
        Case(
            "Meeting in room 402 at 5",
            emptyList(), listOf(SenseEntityType.OTP)
        ),
        // Links / meeting
        Case(
            "See https://example.com/offer?id=9 now",
            listOf(
                SenseEntityType.LINK to
                    "https://example.com/offer?id=9"
            )
        ),
        Case(
            "Join https://meet.google.com/abc-defg-hij",
            listOf(
                SenseEntityType.MEETING to
                    "https://meet.google.com/abc-defg-hij"
            ),
            listOf(SenseEntityType.LINK)
        ),
        Case(
            "Visit www.mohnishisland.in/download",
            listOf(
                SenseEntityType.LINK to
                    "https://www.mohnishisland.in/download"
            )
        ),
        // IFSC / PAN / card
        Case(
            "IFSC: HDFC0001234 branch MG Road",
            listOf(SenseEntityType.IFSC to "HDFC0001234")
        ),
        Case(
            "Code SBIN0123456 for NEFT",
            listOf(SenseEntityType.IFSC to "SBIN0123456")
        ),
        Case(
            "PAN card ABCDE1234F verified",
            listOf(SenseEntityType.PAN to "ABCDE1234F")
        ),
        Case(
            "Ticket ABCDE1234F confirmed",
            emptyList(), listOf(SenseEntityType.PAN)
        ),
        Case(
            "Card 4111 1111 1111 1111 expires soon",
            listOf(SenseEntityType.CARD to "4111111111111111")
        ),
        Case(
            "Number 4111 1111 1111 1112 here",
            emptyList(), listOf(SenseEntityType.CARD)
        ),
        // Amount
        Case(
            "Total ₹1,249.50 paid",
            listOf(SenseEntityType.AMOUNT to "1,249.50")
        ),
        Case(
            "Rs. 500 only",
            listOf(SenseEntityType.AMOUNT to "500")
        ),
        // Dates
        Case(
            "Exam on 17/02/2027 at centre",
            listOf(SenseEntityType.DATE to "2027-02-17")
        ),
        Case(
            "Boards start 17 Feb 2027",
            listOf(SenseEntityType.DATE to "2027-02-17")
        ),
        Case(
            "Party on Feb 17, 2027 evening",
            listOf(SenseEntityType.DATE to "2027-02-17")
        ),
        Case(
            "Date 32/13/2027 printed",
            emptyList(), listOf(SenseEntityType.DATE)
        ),
        Case(
            "Call tomorrow at 6 pm",
            listOf(
                SenseEntityType.DATE to "REL:tomorrow at 6 pm"
            )
        ),
        // PNR / flight / tracking
        Case(
            "PNR 8521479630 train 12951",
            listOf(SenseEntityType.PNR to "8521479630"),
            listOf(SenseEntityType.PHONE)
        ),
        Case(
            "Booking ref XK7P2Q flight AI202",
            listOf(
                SenseEntityType.PNR to "XK7P2Q",
                SenseEntityType.FLIGHT to "AI202"
            )
        ),
        Case(
            "IndiGo flight 6E 2341 departs 09:40",
            listOf(SenseEntityType.FLIGHT to "6E2341")
        ),
        Case(
            "Room AI202 is booked",
            emptyList(), listOf(SenseEntityType.FLIGHT)
        ),
        Case(
            "Tracking ID DLH123456789 out for delivery",
            listOf(
                SenseEntityType.TRACKING to "DLH123456789"
            )
        ),
        Case(
            "Code DLH123456789 printed",
            emptyList(), listOf(SenseEntityType.TRACKING)
        ),
        // Address / geo / vehicle
        Case(
            "Shop 4, MG Road, Bengaluru 560001",
            listOf(
                SenseEntityType.ADDRESS to
                    "Shop 4, MG Road, Bengaluru 560001"
            )
        ),
        Case(
            "Meet at 28.6139, 77.2090 sharp",
            listOf(
                SenseEntityType.GEO to "28.6139,77.2090"
            )
        ),
        Case(
            "Car UP32AB1234 parked outside",
            listOf(SenseEntityType.VEHICLE to "UP32AB1234")
        ),
        // Mixed screen: the real job
        Case(
            "Kirana Store\nPay ₹250 to kirana@okaxis\n" +
                "Call 9812345678\nMG Road, Lucknow 226001",
            listOf(
                SenseEntityType.UPI_ID to "kirana@okaxis",
                SenseEntityType.AMOUNT to "250",
                SenseEntityType.PHONE to "+919812345678",
                SenseEntityType.ADDRESS to
                    "MG Road, Lucknow 226001"
            )
        ),
        Case(
            "Your OTP is 193847 for payment of ₹2,000 " +
                "to shop@paytm",
            listOf(
                SenseEntityType.OTP to "193847",
                SenseEntityType.AMOUNT to "2,000",
                SenseEntityType.UPI_ID to "shop@paytm"
            )
        ),
        // Nothing to act on
        Case("Hello, how are you today?", emptyList()),
        Case("नमस्ते, आप कैसे हैं?", emptyList())
    )

    @Test
    fun entityCorpusPrecisionRecall() {
        var tp = 0; var fp = 0; var fn = 0
        val misses = mutableListOf<String>()
        for (case in corpus) {
            val got = SenseScanLogic.extract(case.text)
            val gotPairs = got.map { it.type to it.actionValue }
            for (e in case.expect) {
                if (e in gotPairs) tp++ else {
                    fn++
                    misses.add("MISS $e in '${case.text}' got $gotPairs")
                }
            }
            for (g in gotPairs) {
                // Address display may vary in whitespace;
                // count unexpected types as FP only when the
                // case does not expect that type at all.
                if (g !in case.expect &&
                    case.expect.none { it.first == g.first }
                ) {
                    fp++
                    misses.add("FP $g in '${case.text}'")
                }
            }
            for (f in case.forbid) {
                assertTrue(
                    "forbidden $f in '${case.text}': $gotPairs",
                    got.none { it.type == f }
                )
            }
        }
        val precision = tp.toFloat() / (tp + fp).coerceAtLeast(1)
        val recall = tp.toFloat() / (tp + fn).coerceAtLeast(1)
        println(
            "SENSE_ENTITY_CORPUS cases=${corpus.size} tp=$tp " +
                "fp=$fp fn=$fn precision=$precision recall=$recall"
        )
        misses.forEach { println(it) }
        assertTrue("precision $precision", precision >= 0.90f)
        assertTrue("recall $recall", recall >= 0.90f)
    }

    @Test
    fun mergeTreeWinsOverOcr() {
        val tree = listOf(
            SenseTextBlock(
                "Pay kirana@okaxis",
                SenseRect(0f, 100f, 400f, 140f),
                SenseSource.TREE
            )
        )
        val ocr = listOf(
            SenseTextBlock(
                "Pay kirana@okaxis",
                SenseRect(2f, 102f, 398f, 138f),
                SenseSource.OCR, 0.9f
            ),
            SenseTextBlock(
                "₹250 only today",
                SenseRect(0f, 160f, 300f, 200f),
                SenseSource.OCR, 0.88f
            )
        )
        val merged = SenseScanLogic.mergeBlocks(tree, ocr)
        assertEquals(2, merged.size)
        assertEquals(SenseSource.TREE, merged[0].source)
        assertEquals("₹250 only today", merged[1].text)
    }

    @Test
    fun readingOrderTopToBottom() {
        val blocks = listOf(
            SenseTextBlock("bottom", SenseRect(0f, 500f, 200f, 540f)),
            SenseTextBlock("top", SenseRect(0f, 10f, 200f, 50f)),
            SenseTextBlock("middle", SenseRect(0f, 250f, 200f, 290f))
        )
        assertEquals(
            listOf("top", "middle", "bottom"),
            SenseScanLogic.readingOrder(blocks).map { it.text }
        )
    }

    @Test
    fun segmentKeepsDevanagariWords() {
        assertEquals(
            listOf("आपका", "ओटीपी", "739201", "है"),
            SenseScanLogic.segmentWords("आपका ओटीपी 739201 है")
        )
    }

    @Test
    fun qrClassification() {
        assertEquals(
            SenseEntityType.UPI_QR,
            SenseScanLogic.classifyQr(
                "upi://pay?pa=a@okaxis&pn=A&am=250"
            ).kind
        )
        assertEquals(
            SenseEntityType.WIFI,
            SenseScanLogic.classifyQr(
                "WIFI:T:WPA;S:HomeNet;P:secret123;;"
            ).kind
        )
        assertEquals(
            "secret123",
            SenseScanLogic.wifiPassword(
                "WIFI:T:WPA;S:HomeNet;P:secret123;;"
            )
        )
        assertEquals(
            SenseEntityType.PHONE,
            SenseScanLogic.classifyQr("tel:+919812345678").kind
        )
        assertEquals(
            SenseEntityType.QR_TEXT,
            SenseScanLogic.classifyQr("hello world").kind
        )
    }

    @Test
    fun zxingQrRoundTripUpiPayload() {
        val payload =
            "upi://pay?pa=kirana@okaxis&pn=Kirana&am=250&cu=INR"
        val matrix = QRCodeWriter().encode(
            payload, BarcodeFormat.QR_CODE, 480, 480
        )
        val pixels = IntArray(480 * 480)
        for (y in 0 until 480) {
            for (x in 0 until 480) {
                pixels[y * 480 + x] =
                    if (matrix[x, y]) 0xFF000000.toInt()
                    else 0xFFFFFFFF.toInt()
            }
        }
        val source = RGBLuminanceSource(480, 480, pixels)
        val result = MultiFormatReader().decode(
            BinaryBitmap(HybridBinarizer(source)),
            mapOf(DecodeHintType.TRY_HARDER to true)
        )
        assertEquals(payload, result.text)
        // And the UPI layer parses the decoded payload.
        val preview = UpiLogic.parse(result.text)
        assertTrue(preview != null && preview.isPayable)
        assertEquals("₹250", preview!!.displayAmount)
    }

    @Test
    fun systemBarsExcludedAndSelectionContiguous() {
        fun block(text: String, top: Float) = SenseTextBlock(
            text, SenseRect(40f, top, 600f, top + 40f)
        )
        val blocks = listOf(
            block("07:11", 20f),          // status bar clock
            block("98%", 24f),            // status battery
            block("In India, DOP stands", 300f),
            block("Department of Posts", 360f),
            block("Director of Photography", 420f),
            block("gesture", 1560f)       // nav bar
        )
        val kept = SenseScanLogic.filterSystemBars(
            blocks, statusBottom = 90f, navTop = 1500f
        )
        assertEquals(
            listOf(
                "In India, DOP stands",
                "Department of Posts",
                "Director of Photography"
            ),
            kept.map { it.text }
        )
        // Contiguous reading order, either drag direction.
        assertEquals(
            1..3, SenseScanLogic.contiguousSelection(1, 3)
        )
        assertEquals(
            1..3, SenseScanLogic.contiguousSelection(3, 1)
        )
        assertTrue(
            SenseScanLogic.contiguousSelection(-1, 2).isEmpty()
        )
        // Finger between lines snaps to nearer line.
        val rects = kept.map { it.rect }
        assertEquals(
            1, SenseScanLogic.nearestBlockIndex(rects, 100f, 395f)
        )
        assertEquals(
            0, SenseScanLogic.nearestBlockIndex(rects, 100f, 310f)
        )
    }

    @Test
    fun selectionFollowsTouchNeverJumpsOpposite() {
        // Video repro: Google-results-like lines, OCR order
        // shuffled (raw index order != visual order).
        fun line(top: Float, left: Float = 40f, right: Float = 1000f) =
            SenseRect(left, top, right, top + 44f)
        val rects = listOf(
            line(500f),   // 0 visual row 4
            line(200f),   // 1 visual row 1
            line(800f),   // 2 visual row 7
            line(300f),   // 3 visual row 2
            line(700f),   // 4 visual row 6
            line(400f),   // 5 visual row 3
            line(600f)    // 6 visual row 5
        )
        val order = SenseScanLogic.geometricOrder(rects)
        assertEquals(listOf(1, 3, 5, 0, 6, 4, 2), order)
        // Drag path from the video: touch row1, drag down
        // line by line, jitter on boundaries, drag back up.
        // End position must move monotonically with finger y
        // and never leap to a far/opposite row.
        val path = listOf(
            220f, 260f, 320f, 345f, 338f, 420f, 520f,
            545f, 538f, 620f, 720f, 700f, 620f, 520f, 420f
        )
        var prev = -1
        val positions = path.map { y ->
            val pos = SenseScanLogic.hitPosition(
                rects, order, 500f, y, prevPos = prev
            )
            prev = pos; pos
        }
        // Down-drag: non-decreasing; up-drag: non-increasing.
        assertTrue(
            positions.take(11).zipWithNext()
                .all { (a, b) -> b >= a }
        )
        assertTrue(
            positions.drop(10).zipWithNext()
                .all { (a, b) -> b <= a }
        )
        // No single step jumps more than one row.
        assertTrue(
            positions.zipWithNext()
                .all { (a, b) -> kotlin.math.abs(b - a) <= 1 }
        )
        // Boundary jitter keeps the same row (hysteresis).
        var p = SenseScanLogic.hitPosition(
            rects, order, 500f, 320f
        )
        repeat(6) { i ->
            p = SenseScanLogic.hitPosition(
                rects, order, 500f,
                if (i % 2 == 0) 348f else 352f, prevPos = p
            )
        }
        assertEquals(1, p)
        // X follows finger inside a two-column row.
        val cols = listOf(
            SenseRect(40f, 200f, 480f, 244f),
            SenseRect(520f, 200f, 1000f, 244f),
            SenseRect(40f, 300f, 1000f, 344f)
        )
        val colOrder = SenseScanLogic.geometricOrder(cols)
        assertEquals(
            0, SenseScanLogic.hitPosition(
                cols, colOrder, 100f, 220f
            )
        )
        assertEquals(
            1, SenseScanLogic.hitPosition(
                cols, colOrder, 900f, 220f
            )
        )
        // Word granularity inside a line.
        val r = SenseRect(0f, 0f, 1000f, 44f)
        val text = "Government and Postal Department of Posts"
        assertEquals(
            0, SenseScanLogic.wordIndexAt(r, text, 30f)
        )
        assertTrue(
            SenseScanLogic.wordIndexAt(r, text, 970f) >= 4
        )
        assertTrue(
            SenseScanLogic.wordFraction(text, 0, false) == 0f
        )
    }

    @Test
    fun luhnValidator() {
        assertTrue(SenseScanLogic.luhn("4111111111111111"))
        assertTrue(!SenseScanLogic.luhn("4111111111111112"))
    }
    @Test
    fun pinGrabNeverLosesFarPin() {
        // Recorded defect: drag bottom pin -> top pin
        // disappears (and vice versa). Grabbing either pin
        // must preserve the range and the far end exactly,
        // for the whole drag.
        val sel = SenseScanLogic.SenseSelection(
            anchorPos = 2, curPos = 9,
            anchorWord = 1, curWord = 4
        )
        // Grab END pin (near end, far from start).
        val grabEnd = SenseScanLogic.grabPin(
            sel, dStart = 900f, dEnd = 12f, grabRadius = 180f
        )!!
        assertEquals(1, grabEnd.activeEnd)
        assertEquals(2..9, grabEnd.range)
        assertEquals(2, grabEnd.startPos)
        assertEquals(1, grabEnd.startWord)
        // Drag end further down: start pin stays put.
        val dragged = SenseScanLogic.dragSelection(
            grabEnd, pos = 12, word = 2
        )
        assertEquals(2, dragged.startPos)
        assertEquals(1, dragged.startWord)
        assertEquals(12, dragged.endPos)
        // Drag end ABOVE the start: pins swap roles, range
        // still contiguous, neither pin vanishes.
        val crossed = SenseScanLogic.dragSelection(
            grabEnd, pos = 0, word = 0
        )
        assertEquals(0..2, crossed.range)
        // Grab START pin.
        val grabStart = SenseScanLogic.grabPin(
            sel, dStart = 10f, dEnd = 900f, grabRadius = 180f
        )!!
        assertEquals(0, grabStart.activeEnd)
        assertEquals(2..9, grabStart.range)
        assertEquals(9, grabStart.endPos)
        assertEquals(4, grabStart.endWord)
        val draggedUp = SenseScanLogic.dragSelection(
            grabStart, pos = 0, word = 3
        )
        assertEquals(9, draggedUp.endPos)
        assertEquals(4, draggedUp.endWord)
        assertEquals(0..9, draggedUp.range)
        // Touch away from both pins: no grab (fresh
        // selection is the caller's job).
        assertTrue(
            SenseScanLogic.grabPin(
                sel, 900f, 900f, 180f
            ) == null
        )
        // Empty selection never grabs.
        assertTrue(
            SenseScanLogic.grabPin(
                SenseScanLogic.SenseSelection(), 0f, 0f, 180f
            ) == null
        )
        // Reversed anchor (dragged upward) keeps words with
        // their own ends.
        val rev = SenseScanLogic.SenseSelection(
            anchorPos = 9, curPos = 2,
            anchorWord = 4, curWord = 1
        )
        assertEquals(2, rev.startPos)
        assertEquals(1, rev.startWord)
        assertEquals(9, rev.endPos)
        assertEquals(4, rev.endWord)
        val revGrab = SenseScanLogic.grabPin(
            rev, dStart = 8f, dEnd = 900f, grabRadius = 180f
        )!!
        assertEquals(2..9, revGrab.range)
        assertEquals(4, revGrab.endWord)
    }

    // -----------------------------------------------------
    // Magic glow model (measured 2026-12-27 frame-diff):
    // corners mute, bottom-mid strongest, wash reaches
    // ~21% of width, centre clean, wave travels.
    // -----------------------------------------------------

    private fun glowAt(
        dFrac: Float, deg: Float, x: Float, y: Float,
        t: Float = 0f
    ): Float = SenseScanLogic.Glow.alphaAt(
        dFrac, Math.toRadians(deg.toDouble()).toFloat(),
        x, y, t
    )

    @Test
    fun glowCornersMuteBottomStrongest() {
        val tl = glowAt(0.01f, -135f, 0.05f, 0.02f)
        val tr = glowAt(0.01f, -45f, 0.95f, 0.02f)
        val bot = glowAt(0.01f, 90f, 0.5f, 0.99f)
        val left = glowAt(0.01f, 180f, 0.01f, 0.5f)
        // Old shader clamped corners at 0.92 (5-10x
        // Breeno); measured model keeps them soft.
        assertTrue("TL $tl", tl < 0.38f)
        assertTrue("TR $tr", tr < 0.38f)
        assertTrue("BOT $bot", bot > tl * 1.3f)
        assertTrue("BOT $bot vs L $left", bot > left)
        assertTrue(bot <= SenseScanLogic.Glow.CLAMP)
    }

    @Test
    fun glowWashReaches21PercentCentreClean() {
        // 21% of width in from the left edge: still a
        // visible wash, but gentle.
        val at21 = glowAt(0.21f, 180f, 0.21f, 0.5f)
        assertTrue("at21 $at21", at21 in 0.008f..0.06f)
        // Bottom-third inner wash at centre x, y=0.75.
        val inner = glowAt(0.55f, 90f, 0.5f, 0.75f)
        assertTrue("inner $inner", inner > 0.008f)
        // Screen centre: wash only, weaker than 21% band.
        val centre = glowAt(0.5f, 90f, 0.5f, 0.5f)
        assertTrue("centre $centre", centre < 0.04f)
        // Falloff is monotonic from the edge.
        val near = glowAt(0.02f, 180f, 0.02f, 0.5f)
        val mid = glowAt(0.10f, 180f, 0.10f, 0.5f)
        assertTrue(near > mid && mid > at21)
    }

    @Test
    fun glowWaveTravelsAndBreathes() {
        // Same point, quarter period apart: brightness
        // changes (wave), and opposite zones peak at
        // different times (travel, not global pulse).
        val period = SenseScanLogic.Glow.FLOW_BREATH_PERIOD_S
        val leftEarly = glowAt(0.01f, 180f, 0.01f, 0.5f, 0f)
        // Quarter period: at angle 180deg the wave is
        // at zero-crossing at t=0 and half period.
        val leftLate = glowAt(
            0.01f, 180f, 0.01f, 0.5f, period / 4
        )
        assertTrue(
            "wave $leftEarly vs $leftLate",
            kotlin.math.abs(leftEarly - leftLate) > 0.004f
        )
        // One full period returns to the same value
        // (after entry rush + envelope swell settle).
        val leftCycle = glowAt(
            0.01f, 180f, 0.01f, 0.5f, period * 2
        )
        val leftBase = glowAt(
            0.01f, 180f, 0.01f, 0.5f, period
        )
        assertEquals(leftBase, leftCycle, 0.001f)
        // Strength scales (scanning plateau hotter).
        val scan = SenseScanLogic.Glow.alphaAt(
            0.01f, 1.5708f, 0.5f, 0.99f, 0f,
            SenseScanLogic.Glow.SCAN_STRENGTH
        )
        val lasso = SenseScanLogic.Glow.alphaAt(
            0.01f, 1.5708f, 0.5f, 0.99f, 0f,
            SenseScanLogic.Glow.LASSO_STRENGTH
        )
        assertTrue(scan > lasso)
    }

    @Test
    fun glowSaturationBreathingMatchesMeasured() {
        val g = SenseScanLogic.Glow
        // Side weights: bottom/left heavy, top quiet.
        assertEquals(1.0f, g.sideWeight(1.5708f), 0.01f)
        assertEquals(0.44f, g.sideWeight(-1.5708f), 0.01f)
        assertTrue(g.sideWeight(3.1416f) > 0.6f)
        // Bottom rim saturation pulses ~2x over 2.5s.
        var lo = 9f; var hi = 0f
        for (i in 0 until 100) {
            val v = g.saturationAt(1.5708f, 0f, i * 0.025f)
            lo = minOf(lo, v); hi = maxOf(hi, v)
        }
        assertTrue("sat $lo..$hi", hi / lo in 1.8f..2.2f)
        // Period exactly 2.5s.
        assertEquals(
            g.saturationAt(1f, 0.05f, 0.7f),
            g.saturationAt(1f, 0.05f, 3.2f), 0.001f
        )
        // Top amplitude much smaller than bottom.
        var tLo = 9f; var tHi = 0f
        for (i in 0 until 100) {
            val v = g.saturationAt(-1.5708f, 0f, i * 0.025f)
            tLo = minOf(tLo, v); tHi = maxOf(tHi, v)
        }
        assertTrue((hi - lo) > (tHi - tLo) * 2f)
        // Inward lag: deeper point peaks later, so at
        // rim-peak time the inner wash is still rising
        // (values differ), and wide wash barely moves.
        val rimPeakT = 0.42f // first peak, phase offset
        val rim = g.saturationAt(1.5708f, 0f, rimPeakT)
        val inner = g.saturationAt(1.5708f, 0.18f, rimPeakT)
        assertTrue(rim > inner + 0.15f)
        // Static glow never off, selection dimmer.
        assertTrue(g.STATIC_STRENGTH > 0.2f)
        assertTrue(g.SELECT_STRENGTH < g.STATIC_STRENGTH)
        // Entry flood bloom: fast rise, overshoot,
        // settle (scan #1 flood-first entry).
        assertTrue(g.BLOOM_RISE_MS in 200..320)
        assertEquals(1.35f, g.BLOOM_OVERSHOOT, 0.001f)
        assertTrue(g.BLOOM_SETTLE_MS in 350..600)
        // Settle drain + dim pause, never a 1-frame cut.
        assertTrue(g.SETTLE_DRAIN_MS in 240..340)
        assertTrue(g.SETTLE_PAUSE_MS in 1100..1450)
        assertTrue(g.MIN_SCAN_MS in 2400..3200)
        // Flood amplitudes: bottom strongest.
        assertTrue(g.FLOOD_BOT > g.FLOOD_TL)
        assertTrue(g.FLOOD_BOT > g.FLOOD_LEFT)
    }

    @Test
    fun mergeBlocksAttachesOcrLineRects() {
        val tree = listOf(
            SenseTextBlock(
                "First line of the paragraph and " +
                    "second line follows here",
                SenseRect(40f, 100f, 900f, 220f),
                SenseSource.TREE
            )
        )
        val ocr = listOf(
            SenseTextBlock(
                "First line of the paragraph and",
                SenseRect(44f, 104f, 896f, 152f),
                SenseSource.OCR, 0.9f
            ),
            SenseTextBlock(
                "second line follows here",
                SenseRect(44f, 164f, 700f, 212f),
                SenseSource.OCR, 0.9f
            )
        )
        val merged = SenseScanLogic.mergeBlocks(tree, ocr)
        assertEquals(1, merged.size)
        // One slab per line, ragged right edge kept.
        assertEquals(2, merged[0].lineRects.size)
        assertEquals(
            700f, merged[0].lineRects[1].right, 0.1f)
    }

    @Test
    fun feedbackAndPressSpecsSane() {
        assertEquals(
            "Saved",
            SenseScanLogic.Feedback.label(
                SenseScanLogic.FeedbackKind.SAVED
            )
        )
        assertEquals(
            "Copied",
            SenseScanLogic.Feedback.label(
                SenseScanLogic.FeedbackKind.COPIED
            )
        )
        // Spring overshoots (damping < 1) but settles.
        assertTrue(SenseScanLogic.Feedback.SPRING_DAMPING < 1f)
        assertTrue(SenseScanLogic.Press.SPRING_DAMPING < 1f)
        // Press dip: visible, never cartoonish.
        assertTrue(SenseScanLogic.Press.ICON_SCALE in 0.85f..0.95f)
        assertTrue(SenseScanLogic.Press.PILL_SCALE in 0.93f..0.99f)
        assertTrue(
            SenseScanLogic.Press.ICON_SCALE <
                SenseScanLogic.Press.PILL_SCALE
        )
    }

    @Test
    fun externalLaunchDismissPolicy() {
        // Chooser/browser under the overlay = dead button;
        // text sharesheet draws above it and returns.
        assertTrue(
            SenseScanLogic.dismissOverlayFor(
                SenseScanLogic.ExternalKind.IMAGE_SHARE
            )
        )
        assertTrue(
            SenseScanLogic.dismissOverlayFor(
                SenseScanLogic.ExternalKind.IMAGE_EDIT
            )
        )
        assertTrue(
            SenseScanLogic.dismissOverlayFor(
                SenseScanLogic.ExternalKind.SEARCH
            )
        )
        assertTrue(
            !SenseScanLogic.dismissOverlayFor(
                SenseScanLogic.ExternalKind.TEXT_SHARE
            )
        )
    }
}

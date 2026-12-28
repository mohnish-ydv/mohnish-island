package com.mohnish.island

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.Locale

// Workstream C: My QR Card + Scanner UPI flow.
//
// QR generation: the app has NO QR encoder dependency. ML Kit
// barcode-scanning (Scanner.kt) only DECODES, and there is no
// ZXing in app/build.gradle.kts. So [QrEncoder] below is a
// small self-contained encoder (byte mode, UTF-8, EC levels
// L/M/Q/H, versions 1-10 = up to 271 bytes at L) written for this
// app — no new dependency, no INTERNET, works offline. Its
// output is pinned by known-answer tests (MyQrUpiTest) and
// was cross-checked by extracting the codewords back out of
// the matrix and verifying Reed-Solomon syndromes + payload.
//
// Everything except the two @Composable cards and [UpiIntents]
// is pure logic (no Android types) so it is unit-testable.

// ------------------------------------------------------------------
// My QR: setup data model + validation + payloads
// ------------------------------------------------------------------

enum class MyQrKind(val label: String) {
    UPI("UPI"), WIFI("Wi-Fi"), LOYALTY("Loyalty")
}

enum class WifiSecurity { WPA, WEP, NOPASS }

/**
 * Everything the user can put on their own QR card. Stored by
 * the coordinator (Prefs); [MyQrLogic.encodeSetup] /
 * [MyQrLogic.decodeSetup] give a single-string form if wanted.
 * Local only — a Wi-Fi password / UPI id never leaves the phone
 * except inside the QR the user chooses to show.
 */
data class MyQrSetup(
    val upiId: String = "",
    val payeeName: String = "",
    val wifiSsid: String = "",
    val wifiPassword: String = "",
    val wifiSecurity: WifiSecurity = WifiSecurity.WPA,
    val wifiHidden: Boolean = false,
    val loyaltyLabel: String = "",
    val loyaltyCode: String = ""
) {
    fun isConfigured(kind: MyQrKind): Boolean =
        MyQrLogic.payloadFor(this, kind) != null

    val configuredKinds: List<MyQrKind>
        get() = MyQrKind.entries.filter { isConfigured(it) }
}

object MyQrLogic {

    // VPA: handle@psp. Handle may be a phone number or a name
    // with . _ - inside; PSP is alphanumeric-ish and must
    // contain a letter (rejects "name@12345" style junk).
    private val UPI_ID_REGEX = Regex(
        "^[A-Za-z0-9][A-Za-z0-9._-]*@[A-Za-z0-9][A-Za-z0-9._-]*$"
    )

    fun normalizeUpiId(raw: String): String =
        raw.trim().lowercase(Locale.ROOT)

    fun isValidUpiId(raw: String): Boolean {
        val v = normalizeUpiId(raw)
        if (v.length !in 5..80) return false
        if (!UPI_ID_REGEX.matches(v)) return false
        val handle = v.substringBefore('@')
        val psp = v.substringAfter('@')
        if (handle.length < 2) return false
        if (handle.endsWith('.') || handle.endsWith('-')) {
            return false
        }
        if (handle.contains("..")) return false
        if (psp.none { it.isLetter() }) return false
        if (psp.endsWith('.') || psp.endsWith('-')) return false
        return true
    }

    /** Simple-English error for the setup form, or null. */
    fun upiIdError(raw: String): String? = when {
        raw.isBlank() -> "Enter your UPI ID"
        !raw.contains('@') -> "UPI ID looks like name@bank"
        !isValidUpiId(raw) -> "Check this UPI ID"
        else -> null
    }

    fun wifiError(
        ssid: String,
        password: String,
        security: WifiSecurity
    ): String? = when {
        ssid.isBlank() -> "Enter the Wi-Fi name"
        ssid.toByteArray(Charsets.UTF_8).size > 32 ->
            "Wi-Fi name is too long"
        security == WifiSecurity.WPA &&
            password.length !in 8..63 ->
            "Wi-Fi password is 8 to 63 characters"
        security == WifiSecurity.WEP && password.isBlank() ->
            "Enter the Wi-Fi password"
        else -> null
    }

    fun loyaltyError(code: String): String? = when {
        code.isBlank() -> "Enter the card number"
        code.trim().length > 128 -> "Card number is too long"
        else -> null
    }

    /** Error for one kind of [setup], or null when ready. */
    fun errorFor(setup: MyQrSetup, kind: MyQrKind): String? =
        when (kind) {
            MyQrKind.UPI -> upiIdError(setup.upiId)
            MyQrKind.WIFI -> wifiError(
                setup.wifiSsid, setup.wifiPassword,
                setup.wifiSecurity
            )
            MyQrKind.LOYALTY -> loyaltyError(setup.loyaltyCode)
        }

    /**
     * Own UPI receive QR. No amount: the payer types it.
     * `upi://pay?pa=<vpa>&pn=<name>&cu=INR`
     * Null when the VPA is not valid.
     */
    fun buildUpiPayload(
        upiId: String,
        payeeName: String = "",
        amountText: String? = null,
        note: String? = null
    ): String? {
        if (!isValidUpiId(upiId)) return null
        val sb = StringBuilder("upi://pay?pa=")
        sb.append(percentEncode(normalizeUpiId(upiId), keepAt = true))
        val name = payeeName.trim().take(80)
        if (name.isNotEmpty()) {
            sb.append("&pn=").append(percentEncode(name))
        }
        val amount = amountText?.trim()?.takeIf { it.isNotEmpty() }
        if (amount != null) {
            // Only a clean amount may be baked into a QR.
            if (UpiLogic.parseAmountPaise(amount) == null) {
                return null
            }
            sb.append("&am=").append(amount)
        }
        sb.append("&cu=INR")
        val cleanNote = note?.trim()?.take(80)
            ?.takeIf { it.isNotEmpty() }
        if (cleanNote != null) {
            sb.append("&tn=").append(percentEncode(cleanNote))
        }
        return sb.toString()
    }

    /** Escape one WIFI: field value (ZXing Wi-Fi QR format). */
    fun escapeWifiField(raw: String): String {
        val sb = StringBuilder()
        for (c in raw) {
            if (c == '\\' || c == ';' || c == ',' ||
                c == ':' || c == '"'
            ) sb.append('\\')
            sb.append(c)
        }
        return sb.toString()
    }

    /**
     * `WIFI:T:WPA;S:<ssid>;P:<password>;;`
     * Open networks: `WIFI:T:nopass;S:<ssid>;;`
     * Hidden networks add `H:true;`. Null when invalid.
     */
    fun buildWifiPayload(
        ssid: String,
        password: String = "",
        security: WifiSecurity = WifiSecurity.WPA,
        hidden: Boolean = false
    ): String? {
        if (wifiError(ssid, password, security) != null) {
            return null
        }
        val type = when (security) {
            WifiSecurity.WPA -> "WPA"
            WifiSecurity.WEP -> "WEP"
            WifiSecurity.NOPASS -> "nopass"
        }
        val sb = StringBuilder("WIFI:T:")
        sb.append(type).append(";S:")
            .append(escapeWifiField(ssid.trim())).append(';')
        if (security != WifiSecurity.NOPASS) {
            sb.append("P:")
                .append(escapeWifiField(password)).append(';')
        }
        if (hidden) sb.append("H:true;")
        sb.append(';')
        return sb.toString()
    }

    /** Loyalty card: the raw card number as QR text. */
    fun buildLoyaltyPayload(code: String): String? =
        code.trim().takeIf { loyaltyError(it) == null }

    /** QR text for [kind], or null when not set up / invalid. */
    fun payloadFor(setup: MyQrSetup, kind: MyQrKind): String? =
        when (kind) {
            MyQrKind.UPI -> buildUpiPayload(
                setup.upiId, setup.payeeName
            )
            MyQrKind.WIFI -> buildWifiPayload(
                setup.wifiSsid, setup.wifiPassword,
                setup.wifiSecurity, setup.wifiHidden
            )
            MyQrKind.LOYALTY -> buildLoyaltyPayload(
                setup.loyaltyCode
            )
        }

    // Single-string persistence form (key=percent-encoded
    // value per line). Tolerant decode: unknown keys ignored,
    // missing keys keep defaults, never throws.
    fun encodeSetup(setup: MyQrSetup): String = listOf(
        "upiId" to setup.upiId,
        "payeeName" to setup.payeeName,
        "wifiSsid" to setup.wifiSsid,
        "wifiPassword" to setup.wifiPassword,
        "wifiSecurity" to setup.wifiSecurity.name,
        "wifiHidden" to setup.wifiHidden.toString(),
        "loyaltyLabel" to setup.loyaltyLabel,
        "loyaltyCode" to setup.loyaltyCode
    ).joinToString("\n") { (k, v) -> "$k=${percentEncode(v)}" }

    fun decodeSetup(stored: String): MyQrSetup {
        if (stored.isBlank()) return MyQrSetup()
        val map = HashMap<String, String>()
        for (line in stored.split('\n')) {
            val eq = line.indexOf('=')
            if (eq <= 0) continue
            map[line.substring(0, eq)] =
                percentDecode(line.substring(eq + 1))
        }
        return MyQrSetup(
            upiId = map["upiId"] ?: "",
            payeeName = map["payeeName"] ?: "",
            wifiSsid = map["wifiSsid"] ?: "",
            wifiPassword = map["wifiPassword"] ?: "",
            wifiSecurity = try {
                WifiSecurity.valueOf(
                    map["wifiSecurity"] ?: "WPA"
                )
            } catch (e: Exception) {
                WifiSecurity.WPA
            },
            wifiHidden = map["wifiHidden"] == "true",
            loyaltyLabel = map["loyaltyLabel"] ?: "",
            loyaltyCode = map["loyaltyCode"] ?: ""
        )
    }

    /** QR bitmap for [text], or null when it cannot fit. */
    fun qrBitmap(
        text: String,
        sizePx: Int = 512,
        ecLevel: QrEcLevel = QrEcLevel.M
    ): Bitmap? = QrEncoder.encode(text, ecLevel)
        ?.toBitmap(sizePx)

    internal fun percentEncode(
        raw: String,
        keepAt: Boolean = false
    ): String {
        val sb = StringBuilder()
        for (b in raw.toByteArray(Charsets.UTF_8)) {
            val c = b.toInt().toChar()
            val unreserved = c in 'A'..'Z' || c in 'a'..'z' ||
                c in '0'..'9' || c == '-' || c == '.' ||
                c == '_' || c == '~' || (keepAt && c == '@')
            if (unreserved) {
                sb.append(c)
            } else {
                sb.append('%')
                sb.append(
                    "%02X".format(Locale.US, b.toInt() and 0xFF)
                )
            }
        }
        return sb.toString()
    }

    internal fun percentDecode(raw: String): String {
        val bytes = ArrayList<Byte>(raw.length)
        var i = 0
        while (i < raw.length) {
            val c = raw[i]
            when {
                c == '%' && i + 2 < raw.length -> {
                    val hex = raw.substring(i + 1, i + 3)
                    val value = hex.toIntOrNull(16)
                    if (value != null) {
                        bytes.add(value.toByte())
                        i += 3
                    } else {
                        bytes.add('%'.code.toByte())
                        i++
                    }
                }
                c == '+' -> {
                    bytes.add(' '.code.toByte())
                    i++
                }
                else -> {
                    for (b in c.toString()
                        .toByteArray(Charsets.UTF_8)) {
                        bytes.add(b)
                    }
                    i++
                }
            }
        }
        return String(
            ByteArray(bytes.size) { bytes[it] },
            Charsets.UTF_8
        )
    }
}

// ------------------------------------------------------------------
// QR encoder (byte mode, UTF-8, EC M/Q, versions 1-10)
// ------------------------------------------------------------------

enum class QrEcLevel(
    internal val formatBits: Int, val label: String
) {
    L(0b01, "L"), M(0b00, "M"), Q(0b11, "Q"), H(0b10, "H")
}

/** One encoded QR symbol. [modules] is row-major, size x size. */
class QrMatrix(
    val version: Int,
    val mask: Int,
    val size: Int,
    val modules: BooleanArray
) {
    fun isDark(x: Int, y: Int): Boolean =
        x in 0 until size && y in 0 until size &&
            modules[y * size + x]

    /** Rows of '#' / '.', for tests and debugging. */
    fun rows(): List<String> = (0 until size).map { y ->
        buildString(size) {
            for (x in 0 until size) {
                append(if (isDark(x, y)) '#' else '.')
            }
        }
    }

    val darkCount: Int get() = modules.count { it }

    /**
     * Render to a square bitmap with a quiet zone
     * (4 modules by default, as scanners expect).
     */
    fun toBitmap(sizePx: Int = 512, quietZone: Int = 4): Bitmap {
        val total = size + quietZone * 2
        val px = sizePx.coerceAtLeast(total)
        val pixels = IntArray(px * px)
        for (py in 0 until px) {
            val my = py * total / px - quietZone
            for (pxx in 0 until px) {
                val mx = pxx * total / px - quietZone
                pixels[py * px + pxx] =
                    if (isDark(mx, my)) {
                        0xFF000000.toInt()
                    } else {
                        0xFFFFFFFF.toInt()
                    }
            }
        }
        val bitmap = Bitmap.createBitmap(
            px, px, Bitmap.Config.ARGB_8888
        )
        bitmap.setPixels(pixels, 0, px, 0, 0, px, px)
        return bitmap
    }
}

object QrEncoder {

    // Per version 1..10: total codewords, remainder bits,
    // alignment pattern centres.
    private val TOTAL_CW = intArrayOf(
        26, 44, 70, 100, 134, 172, 196, 242, 292, 346
    )
    private val REMAINDER_BITS = intArrayOf(
        0, 7, 7, 7, 7, 7, 0, 0, 0, 0
    )
    private val ALIGNMENT = arrayOf(
        intArrayOf(),
        intArrayOf(6, 18), intArrayOf(6, 22),
        intArrayOf(6, 26), intArrayOf(6, 30),
        intArrayOf(6, 34), intArrayOf(6, 22, 38),
        intArrayOf(6, 24, 42), intArrayOf(6, 26, 46),
        intArrayOf(6, 28, 50)
    )
    // Version information bits for versions 7..10.
    private val VERSION_BITS = mapOf(
        7 to 0x07C94, 8 to 0x085BC,
        9 to 0x09A99, 10 to 0x0A4D3
    )

    /** (EC codewords per block, block count) per version. */
    private fun ecTable(
        ec: QrEcLevel
    ): Array<IntArray> = when (ec) {
        QrEcLevel.L -> arrayOf(
            intArrayOf(7, 1), intArrayOf(10, 1),
            intArrayOf(15, 1), intArrayOf(20, 1),
            intArrayOf(26, 1), intArrayOf(17, 2),
            intArrayOf(19, 2), intArrayOf(23, 2),
            intArrayOf(29, 2), intArrayOf(18, 4)
        )
        QrEcLevel.H -> arrayOf(
            intArrayOf(17, 1), intArrayOf(28, 1),
            intArrayOf(22, 2), intArrayOf(16, 4),
            intArrayOf(22, 4), intArrayOf(28, 4),
            intArrayOf(26, 5), intArrayOf(26, 6),
            intArrayOf(24, 8), intArrayOf(28, 8)
        )
        QrEcLevel.M -> arrayOf(
            intArrayOf(10, 1), intArrayOf(16, 1),
            intArrayOf(26, 1), intArrayOf(18, 2),
            intArrayOf(24, 2), intArrayOf(16, 4),
            intArrayOf(18, 4), intArrayOf(22, 4),
            intArrayOf(22, 5), intArrayOf(26, 5)
        )
        QrEcLevel.Q -> arrayOf(
            intArrayOf(13, 1), intArrayOf(22, 1),
            intArrayOf(18, 2), intArrayOf(26, 2),
            intArrayOf(18, 4), intArrayOf(24, 4),
            intArrayOf(18, 6), intArrayOf(22, 6),
            intArrayOf(20, 8), intArrayOf(24, 8)
        )
    }

    private fun dataCapacityCw(
        version: Int,
        ec: QrEcLevel
    ): Int {
        val (ecPerBlock, blocks) =
            ecTable(ec)[version - 1].let { it[0] to it[1] }
        return TOTAL_CW[version - 1] - ecPerBlock * blocks
    }

    /** Most UTF-8 bytes that fit (version 10). */
    fun maxBytes(ec: QrEcLevel = QrEcLevel.M): Int {
        // 4 mode bits + 16 length bits at version 10.
        return (dataCapacityCw(10, ec) * 8 - 20) / 8
    }

    /** Smallest version that fits [text], or null. */
    fun versionFor(
        text: String,
        ec: QrEcLevel = QrEcLevel.M
    ): Int? {
        val byteCount =
            text.toByteArray(Charsets.UTF_8).size
        for (version in 1..10) {
            val header = 4 + if (version <= 9) 8 else 16
            if (header + byteCount * 8 <=
                dataCapacityCw(version, ec) * 8
            ) return version
        }
        return null
    }

    /**
     * Encode [text], choosing the mask with the lowest
     * penalty score. Null when the text is too long for
     * version 10 at this EC level (213 bytes at M,
     * 151 at Q) — callers show a setup error, never a
     * broken QR.
     */
    fun encode(
        text: String,
        ec: QrEcLevel = QrEcLevel.M
    ): QrMatrix? = try {
        val version = versionFor(text, ec)
        if (version == null) {
            null
        } else {
            encodeVersion(text, version, ec)
        }
    } catch (e: Exception) {
        // A QR must never crash the HUD; no QR is better.
        null
    }

    private fun encodeVersion(
        text: String,
        version: Int,
        ec: QrEcLevel
    ): QrMatrix? {
        val dataCw = dataCodewords(text, version, ec)
        val allCw = interleave(dataCw, version, ec)
        var best: QrMatrix? = null
        var bestPenalty = Int.MAX_VALUE
        for (mask in 0..7) {
            val canvas = QrCanvas(version)
            canvas.drawFunctionPatterns()
            canvas.placeData(allCw)
            canvas.applyMask(mask)
            canvas.drawFormat(ec, mask)
            val penalty = canvas.penalty()
            if (penalty < bestPenalty) {
                bestPenalty = penalty
                best = QrMatrix(
                    version, mask, canvas.size,
                    canvas.modules.copyOf()
                )
            }
        }
        return best
    }

    /** 15 format-information bits for (ec, mask). */
    fun formatBits(ec: QrEcLevel, mask: Int): Int {
        val data = (ec.formatBits shl 3) or mask
        var rem = data
        repeat(10) {
            rem = (rem shl 1) xor ((rem shr 9) * 0x537)
        }
        return ((data shl 10) or rem) xor 0x5412
    }

    // ---- data codewords -------------------------------------------

    private fun dataCodewords(
        text: String,
        version: Int,
        ec: QrEcLevel
    ): IntArray {
        val bytes = text.toByteArray(Charsets.UTF_8)
        val capacity = dataCapacityCw(version, ec)
        val bits = ArrayList<Int>(capacity * 8)
        fun put(value: Int, count: Int) {
            for (i in count - 1 downTo 0) {
                bits.add((value shr i) and 1)
            }
        }
        put(0b0100, 4) // byte mode
        put(bytes.size, if (version <= 9) 8 else 16)
        for (b in bytes) put(b.toInt() and 0xFF, 8)
        put(0, minOf(4, capacity * 8 - bits.size))
        while (bits.size % 8 != 0) bits.add(0)
        var padIndex = 0
        while (bits.size < capacity * 8) {
            put(if (padIndex % 2 == 0) 0xEC else 0x11, 8)
            padIndex++
        }
        return IntArray(capacity) { i ->
            var value = 0
            for (j in 0..7) {
                value = (value shl 1) or bits[i * 8 + j]
            }
            value
        }
    }

    private fun interleave(
        dataCw: IntArray,
        version: Int,
        ec: QrEcLevel
    ): IntArray {
        val (ecPerBlock, blockCount) =
            ecTable(ec)[version - 1].let { it[0] to it[1] }
        val shortLength = dataCw.size / blockCount
        val longCount = dataCw.size % blockCount
        val shortCount = blockCount - longCount
        val blocks = ArrayList<IntArray>(blockCount)
        val eccs = ArrayList<IntArray>(blockCount)
        var pos = 0
        for (i in 0 until blockCount) {
            val length =
                shortLength + if (i >= shortCount) 1 else 0
            val block = dataCw.copyOfRange(pos, pos + length)
            pos += length
            blocks.add(block)
            eccs.add(rsRemainder(block, ecPerBlock))
        }
        val out = ArrayList<Int>(TOTAL_CW[version - 1])
        val maxBlock = blocks.maxOf { it.size }
        for (i in 0 until maxBlock) {
            for (block in blocks) {
                if (i < block.size) out.add(block[i])
            }
        }
        for (i in 0 until ecPerBlock) {
            for (ecc in eccs) out.add(ecc[i])
        }
        return out.toIntArray()
    }

    // ---- Reed-Solomon over GF(256), primitive 0x11D ---------------

    private val GF_EXP = IntArray(512)
    private val GF_LOG = IntArray(256)

    init {
        var x = 1
        for (i in 0..254) {
            GF_EXP[i] = x
            GF_LOG[x] = i
            x = x shl 1
            if (x and 0x100 != 0) x = x xor 0x11D
        }
        for (i in 255..511) GF_EXP[i] = GF_EXP[i - 255]
    }

    private fun gfMultiply(a: Int, b: Int): Int =
        if (a == 0 || b == 0) 0
        else GF_EXP[GF_LOG[a] + GF_LOG[b]]

    private fun rsRemainder(
        data: IntArray,
        degree: Int
    ): IntArray {
        // Generator polynomial, highest degree first.
        var generator = intArrayOf(1)
        for (i in 0 until degree) {
            val next = IntArray(generator.size + 1)
            for (j in generator.indices) {
                next[j] = next[j] xor generator[j]
                next[j + 1] = next[j + 1] xor
                    gfMultiply(generator[j], GF_EXP[i])
            }
            generator = next
        }
        val remainder = IntArray(degree)
        for (byte in data) {
            val factor = byte xor remainder[0]
            System.arraycopy(
                remainder, 1, remainder, 0, degree - 1
            )
            remainder[degree - 1] = 0
            for (i in 0 until degree) {
                remainder[i] = remainder[i] xor
                    gfMultiply(generator[i + 1], factor)
            }
        }
        return remainder
    }

    // ---- module placement ------------------------------------------

    private class QrCanvas(val version: Int) {
        val size: Int = version * 4 + 17
        val modules = BooleanArray(size * size)
        private val function = BooleanArray(size * size)

        private fun set(x: Int, y: Int, dark: Boolean) {
            if (x in 0 until size && y in 0 until size) {
                modules[y * size + x] = dark
                function[y * size + x] = true
            }
        }

        fun drawFunctionPatterns() {
            // Timing patterns.
            for (i in 0 until size) {
                set(6, i, i % 2 == 0)
                set(i, 6, i % 2 == 0)
            }
            // Finder patterns with separators.
            for ((cx, cy) in listOf(
                3 to 3, size - 4 to 3, 3 to size - 4
            )) {
                for (dy in -4..4) {
                    for (dx in -4..4) {
                        val dist = maxOf(
                            kotlin.math.abs(dx),
                            kotlin.math.abs(dy)
                        )
                        set(
                            cx + dx, cy + dy,
                            dist != 2 && dist != 4
                        )
                    }
                }
            }
            // Alignment patterns (skipping finder corners).
            val centers = ALIGNMENT[version - 1]
            for (cy in centers) {
                for (cx in centers) {
                    val corner =
                        (cx == centers.first() &&
                            cy == centers.first()) ||
                            (cx == centers.first() &&
                                cy == centers.last()) ||
                            (cx == centers.last() &&
                                cy == centers.first())
                    if (corner) continue
                    for (dy in -2..2) {
                        for (dx in -2..2) {
                            val dist = maxOf(
                                kotlin.math.abs(dx),
                                kotlin.math.abs(dy)
                            )
                            set(cx + dx, cy + dy, dist != 1)
                        }
                    }
                }
            }
            // Reserve format-information areas (filled later)
            // and set the always-dark module.
            for (i in 0..5) set(8, i, true)
            set(8, 7, true)
            set(8, 8, true)
            set(7, 8, true)
            for (i in 9..14) set(14 - i, 8, true)
            for (i in 0..7) set(size - 1 - i, 8, true)
            for (i in 8..14) set(8, size - 15 + i, true)
            set(8, size - 8, true)
            // Version information (versions 7+).
            if (version >= 7) {
                val bits = VERSION_BITS.getValue(version)
                for (i in 0..17) {
                    val dark = ((bits shr i) and 1) == 1
                    set(size - 11 + i % 3, i / 3, dark)
                    set(i / 3, size - 11 + i % 3, dark)
                }
            }
        }

        fun placeData(codewords: IntArray) {
            val totalBits = codewords.size * 8 +
                REMAINDER_BITS[version - 1]
            var bitIndex = 0
            fun nextBit(): Boolean {
                val index = bitIndex++
                if (index >= codewords.size * 8) return false
                val byte = codewords[index / 8]
                return ((byte shr (7 - index % 8)) and 1) == 1
            }
            var upward = true
            var x = size - 1
            while (x >= 1) {
                if (x == 6) x = 5 // skip timing column
                val ys = if (upward) {
                    size - 1 downTo 0
                } else {
                    0 until size
                }
                for (y in ys) {
                    for (dx in intArrayOf(0, -1)) {
                        val xx = x + dx
                        if (!function[y * size + xx]) {
                            modules[y * size + xx] = nextBit()
                        }
                    }
                }
                x -= 2
                upward = !upward
            }
            check(bitIndex == totalBits) {
                "QR data placement mismatch"
            }
        }

        fun applyMask(mask: Int) {
            for (y in 0 until size) {
                for (x in 0 until size) {
                    if (function[y * size + x]) continue
                    val invert = when (mask) {
                        0 -> (x + y) % 2 == 0
                        1 -> y % 2 == 0
                        2 -> x % 3 == 0
                        3 -> (x + y) % 3 == 0
                        4 -> (x / 3 + y / 2) % 2 == 0
                        5 -> (x * y) % 2 + (x * y) % 3 == 0
                        6 -> ((x * y) % 2 + (x * y) % 3) % 2 == 0
                        else -> ((x + y) % 2 + (x * y) % 3) % 2 == 0
                    }
                    if (invert) {
                        modules[y * size + x] =
                            !modules[y * size + x]
                    }
                }
            }
        }

        fun drawFormat(ec: QrEcLevel, mask: Int) {
            val bits = formatBits(ec, mask)
            fun bit(i: Int): Boolean =
                ((bits shr i) and 1) == 1
            for (i in 0..5) set(8, i, bit(i))
            set(8, 7, bit(6))
            set(8, 8, bit(7))
            set(7, 8, bit(8))
            for (i in 9..14) set(14 - i, 8, bit(i))
            for (i in 0..7) set(size - 1 - i, 8, bit(i))
            for (i in 8..14) set(8, size - 15 + i, bit(i))
            set(8, size - 8, true) // dark module
        }

        /** Mask penalty score (lower is better). */
        fun penalty(): Int {
            var penalty = 0
            // Rule 1: long runs of one colour.
            for (horizontal in booleanArrayOf(true, false)) {
                for (a in 0 until size) {
                    var run = 1
                    for (b in 1 until size) {
                        val current = if (horizontal) {
                            modules[a * size + b]
                        } else {
                            modules[b * size + a]
                        }
                        val previous = if (horizontal) {
                            modules[a * size + b - 1]
                        } else {
                            modules[(b - 1) * size + a]
                        }
                        if (current == previous) {
                            run++
                        } else {
                            if (run >= 5) penalty += 3 + (run - 5)
                            run = 1
                        }
                    }
                    if (run >= 5) penalty += 3 + (run - 5)
                }
            }
            // Rule 2: 2x2 blocks of one colour.
            for (y in 0 until size - 1) {
                for (x in 0 until size - 1) {
                    val c = modules[y * size + x]
                    if (c == modules[y * size + x + 1] &&
                        c == modules[(y + 1) * size + x] &&
                        c == modules[(y + 1) * size + x + 1]
                    ) penalty += 3
                }
            }
            // Rule 3: finder-like patterns.
            val pattern1 = intArrayOf(
                1, 0, 1, 1, 1, 0, 1, 0, 0, 0, 0
            )
            val pattern2 = intArrayOf(
                0, 0, 0, 0, 1, 0, 1, 1, 1, 0, 1
            )
            for (horizontal in booleanArrayOf(true, false)) {
                for (a in 0 until size) {
                    val line = IntArray(size) { b ->
                        val dark = if (horizontal) {
                            modules[a * size + b]
                        } else {
                            modules[b * size + a]
                        }
                        if (dark) 1 else 0
                    }
                    for (b in 0..size - 11) {
                        var match1 = true
                        var match2 = true
                        for (i in 0..10) {
                            if (line[b + i] != pattern1[i]) {
                                match1 = false
                            }
                            if (line[b + i] != pattern2[i]) {
                                match2 = false
                            }
                        }
                        if (match1 || match2) penalty += 40
                    }
                }
            }
            // Rule 4: dark/light balance.
            val dark = modules.count { it }
            val total = size * size
            val k = kotlin.math.abs(dark * 20 - total * 10) / total
            penalty += k * 10
            return penalty
        }
    }
}

// ------------------------------------------------------------------
// Scanner UPI: parse a scanned upi://pay QR, preview, hand off
// ------------------------------------------------------------------

/**
 * Things the payer must notice before paying. There is
 * deliberately no "safe / verified" state: a QR code alone
 * proves nothing about who will receive the money, so the UI
 * never claims it does.
 */
enum class UpiWarning(val message: String) {
    VPA_MISSING("No UPI ID in this code"),
    VPA_INVALID("UPI ID in this code looks wrong"),
    NAME_MISSING("No name in this code — check in the app"),
    AMOUNT_PREFILLED("Amount is already filled — check it"),
    AMOUNT_INVALID("Amount in this code looks wrong"),
    CURRENCY_NOT_INR("Currency is not rupees")
}

/**
 * Parsed `upi://pay?...` payload, ready for [UpiPreviewCard]
 * and for building the per-app intent URI. [amountText] is
 * the original `am` string (preserved exactly for the
 * hand-off); [amountPaise] is its parsed value.
 */
data class UpiPreview(
    val raw: String,
    val payeeVpa: String?,
    val payeeName: String?,
    val amountText: String?,
    val amountPaise: Long?,
    val isMinimumAmount: Boolean,
    val currency: String,
    val note: String?,
    val merchantCode: String?,
    val transactionRef: String?,
    /** Every original query parameter, first value wins. */
    val params: Map<String, String>,
    val warnings: List<UpiWarning>
) {
    /** True when it is reasonable to offer the app row. */
    val isPayable: Boolean
        get() = payeeVpa != null &&
            UpiWarning.VPA_INVALID !in warnings &&
            UpiWarning.AMOUNT_INVALID !in warnings

    /** "₹49" / "₹49.50", or null when no amount is set. */
    val displayAmount: String?
        get() = amountPaise?.let {
            UpiLogic.formatAmountInr(it)
        }
}

data class UpiApp(
    val id: String,
    val label: String,
    val packageName: String
)

object UpiLogic {

    /**
     * Known UPI apps, in display order. Package names are
     * the public Play Store ids.
     */
    val KNOWN_APPS: List<UpiApp> = listOf(
        UpiApp("phonepe", "PhonePe", "com.phonepe.app"),
        UpiApp(
            "gpay", "Google Pay",
            "com.google.android.apps.nbu.paisa.user"
        ),
        UpiApp("paytm", "Paytm", "net.one97.paytm"),
        UpiApp("bhim", "BHIM", "in.org.npci.upiapp"),
        UpiApp(
            "amazon", "Amazon Pay",
            "com.amazon.mShop.android.shopping"
        )
    )

    fun isUpiUri(raw: String): Boolean =
        raw.trim().lowercase(Locale.ROOT)
            .startsWith("upi://")

    /**
     * Parse a scanned UPI payload. Returns null when [raw]
     * is not a `upi://pay` URI at all (other payload kinds
     * keep the existing Scanner result UI). A pay URI with
     * problems still returns a preview carrying [warnings]
     * so the UI can explain instead of silently failing.
     */
    fun parse(raw: String): UpiPreview? {
        val trimmed = raw.trim()
        val lower = trimmed.lowercase(Locale.ROOT)
        if (!lower.startsWith("upi://")) return null
        val afterScheme = trimmed.substring("upi://".length)
        val host = afterScheme.substringBefore('?')
            .substringBefore('/')
            .lowercase(Locale.ROOT)
        if (host != "pay") return null
        val query = afterScheme.substringAfter('?', "")
            .substringBefore('#')
        val params = LinkedHashMap<String, String>()
        for (pair in query.split('&')) {
            if (pair.isEmpty()) continue
            val key = pair.substringBefore('=')
                .trim().lowercase(Locale.ROOT)
            if (key.isEmpty() || key in params) continue
            val value = if ('=' in pair) {
                MyQrLogic.percentDecode(
                    pair.substringAfter('=')
                ).trim()
            } else {
                ""
            }
            params[key] = value
        }

        val warnings = ArrayList<UpiWarning>()
        val vpaRaw = params["pa"]?.takeIf { it.isNotBlank() }
        val vpa = vpaRaw?.let {
            MyQrLogic.normalizeUpiId(it)
        }
        when {
            vpa == null -> warnings.add(UpiWarning.VPA_MISSING)
            !MyQrLogic.isValidUpiId(vpa) ->
                warnings.add(UpiWarning.VPA_INVALID)
        }
        val name = params["pn"]?.takeIf { it.isNotBlank() }
        if (name == null) {
            warnings.add(UpiWarning.NAME_MISSING)
        }
        // am = fixed amount, mam = minimum amount.
        val amountRaw = params["am"]
            ?.takeIf { it.isNotBlank() }
        val minimumRaw = params["mam"]
            ?.takeIf { it.isNotBlank() }
        val amountText = amountRaw ?: minimumRaw
        var amountPaise: Long? = null
        if (amountText != null) {
            amountPaise = parseAmountPaise(amountText)
            if (amountPaise == null) {
                warnings.add(UpiWarning.AMOUNT_INVALID)
            } else {
                warnings.add(UpiWarning.AMOUNT_PREFILLED)
            }
        }
        val currency = (params["cu"]
            ?.takeIf { it.isNotBlank() } ?: "INR")
            .uppercase(Locale.ROOT)
        if (currency != "INR") {
            warnings.add(UpiWarning.CURRENCY_NOT_INR)
        }
        return UpiPreview(
            raw = trimmed,
            payeeVpa = vpa,
            payeeName = name,
            amountText = amountText,
            amountPaise = amountPaise,
            isMinimumAmount = amountRaw == null &&
                minimumRaw != null,
            currency = currency,
            note = params["tn"]?.takeIf { it.isNotBlank() },
            merchantCode = params["mc"]
                ?.takeIf { it.isNotBlank() },
            transactionRef = params["tr"]
                ?.takeIf { it.isNotBlank() },
            params = params,
            warnings = warnings
        )
    }

    /**
     * "49", "49.5", "49.50" -> paise. Null for anything
     * else: zero/negative, more than 2 decimals, commas,
     * signs, exponent, absurdly large.
     */
    fun parseAmountPaise(text: String): Long? {
        val clean = text.trim()
        if (!Regex("^\\d{1,9}(\\.\\d{1,2})?$")
                .matches(clean)
        ) return null
        val rupees = clean.substringBefore('.').toLong()
        val paisePart = clean.substringAfter('.', "")
            .padEnd(2, '0')
        val paise = rupees * 100 +
            if (paisePart.isEmpty()) 0 else paisePart.toLong()
        return paise.takeIf { it > 0 }
    }

    /**
     * Paise -> "₹49", "₹49.50", Indian grouping
     * ("₹1,00,000"). Whole rupees show no decimals.
     */
    fun formatAmountInr(paise: Long): String {
        val rupees = paise / 100
        val rest = (paise % 100).toInt()
        val digits = rupees.toString()
        val grouped = if (digits.length <= 3) {
            digits
        } else {
            val head = digits.dropLast(3)
            val tail = digits.takeLast(3)
            val parts = ArrayList<String>()
            var restHead = head
            while (restHead.length > 2) {
                parts.add(0, restHead.takeLast(2))
                restHead = restHead.dropLast(2)
            }
            parts.add(0, restHead)
            parts.joinToString(",") + "," + tail
        }
        return if (rest == 0) {
            "₹$grouped"
        } else {
            "₹$grouped." + "%02d".format(Locale.US, rest)
        }
    }

    /**
     * The URI handed to the chosen UPI app. Every original
     * parameter is preserved (pa/pn/am/mam/cu/tn plus
     * merchant mc/tr/tid/url and anything else), in a
     * canonical order, re-encoded — so the app opens its
     * amount / PIN page directly for this exact payment,
     * with no re-scan. `cu=INR` is added when missing.
     * Null when the preview is not payable.
     */
    fun buildIntentUri(preview: UpiPreview): String? {
        if (!preview.isPayable) return null
        val orderedKeys = listOf(
            "pa", "pn", "mc", "tid", "tr", "tn",
            "am", "mam", "cu", "url"
        )
        val params = LinkedHashMap(preview.params)
        // Canonical VPA (case-insensitive, shown to the
        // user in this form on the preview card).
        preview.payeeVpa?.let { params["pa"] = it }
        if (params["cu"].isNullOrBlank()) {
            params["cu"] = "INR"
        }
        val keys = orderedKeys.filter { it in params } +
            params.keys.filter { it !in orderedKeys }
        val query = keys.joinToString("&") { key ->
            val value = params.getValue(key)
            val encoded = MyQrLogic.percentEncode(
                value, keepAt = key == "pa"
            )
            "$key=$encoded"
        }
        return "upi://pay?$query"
    }

    /** Known apps that are installed, in display order. */
    fun installedApps(
        installedPackages: Set<String>
    ): List<UpiApp> = KNOWN_APPS.filter {
        it.packageName in installedPackages
    }

    /**
     * Merge known-installed apps with whatever else the
     * system resolves for `upi://pay` (bank apps etc.).
     * Known apps keep their order first; unknown resolved
     * apps follow in resolve order, deduped by package;
     * our own package is never offered.
     *
     * [resolved] is (packageName, label) pairs — pure, so
     * the Android query in [UpiIntents] stays a thin shell.
     */
    fun mergeResolvedApps(
        knownInstalled: List<UpiApp>,
        resolved: List<Pair<String, String>>,
        ownPackage: String
    ): List<UpiApp> {
        val seen = HashSet<String>()
        val out = ArrayList<UpiApp>()
        for (app in knownInstalled) {
            if (app.packageName == ownPackage) continue
            if (seen.add(app.packageName)) out.add(app)
        }
        for ((packageName, label) in resolved) {
            if (packageName.isBlank() ||
                packageName == ownPackage
            ) continue
            if (!seen.add(packageName)) continue
            out.add(
                UpiApp(
                    id = "app:$packageName",
                    label = label.ifBlank { packageName },
                    packageName = packageName
                )
            )
        }
        return out
    }

    /** Last-used app first, the rest keep their order. */
    fun orderApps(
        apps: List<UpiApp>,
        preferredPackage: String?
    ): List<UpiApp> {
        if (preferredPackage.isNullOrBlank()) return apps
        val preferred = apps.firstOrNull {
            it.packageName == preferredPackage
        } ?: return apps
        return listOf(preferred) +
            apps.filter { it != preferred }
    }
}

/**
 * Android shell for UPI hand-off. Detection uses
 * QUERY_ALL_PACKAGES (already declared in the manifest)
 * plus a `upi://pay` intent query, so bank UPI apps beyond
 * the known five also appear. Launching goes through
 * [BalLaunch] like every other island launch.
 */
object UpiIntents {

    fun detectInstalledApps(context: Context): List<UpiApp> {
        val pm = context.packageManager
        val installedKnown = UpiLogic.KNOWN_APPS.filter { app ->
            try {
                pm.getPackageInfo(app.packageName, 0)
                true
            } catch (e: PackageManager.NameNotFoundException) {
                false
            } catch (e: Exception) {
                false
            }
        }
        val resolved = try {
            val probe = Intent(
                Intent.ACTION_VIEW,
                Uri.parse(
                    "upi://pay?pa=probe@upi&pn=Probe&cu=INR"
                )
            )
            @Suppress("DEPRECATION")
            pm.queryIntentActivities(probe, 0).map { info ->
                val packageName =
                    info.activityInfo.packageName
                val label = try {
                    info.loadLabel(pm).toString()
                } catch (e: Exception) {
                    packageName
                }
                packageName to label
            }
        } catch (e: Exception) {
            emptyList()
        }
        return UpiLogic.mergeResolvedApps(
            installedKnown, resolved, context.packageName
        )
    }

    /**
     * Intent that opens [app] straight on this payment
     * (amount page, no re-scan). Null when not payable.
     */
    fun intentForApp(
        preview: UpiPreview,
        app: UpiApp
    ): Intent? {
        val uri = UpiLogic.buildIntentUri(preview)
            ?: return null
        return Intent(Intent.ACTION_VIEW, Uri.parse(uri))
            .setPackage(app.packageName)
    }

    /** Generic UPI intent (system chooser) as a fallback. */
    fun chooserIntent(preview: UpiPreview): Intent? {
        val uri = UpiLogic.buildIntentUri(preview)
            ?: return null
        return Intent(Intent.ACTION_VIEW, Uri.parse(uri))
    }

    /**
     * Open [app] on this payment. True when the launch was
     * accepted. The coordinator closes the scanner card on
     * success (same as ScannerHub.openValue) and shows a
     * popup on failure.
     */
    fun openInApp(
        context: Context,
        preview: UpiPreview,
        app: UpiApp
    ): Boolean {
        val intent = intentForApp(preview, app) ?: return false
        return BalLaunch.startActivity(context, intent)
    }
}

// ------------------------------------------------------------------
// Compose UI (black island HUD style, like Scanner.kt)
// ------------------------------------------------------------------

private val MyQrAccent = Color(0xFF64D2FF)
private val MyQrAmber = Color(0xFFFFC107)

private fun myQrText(
    size: Float,
    weight: FontWeight = FontWeight.SemiBold,
    color: Color = Color.White
) = androidx.compose.ui.text.TextStyle(
    fontFamily = IslandFont,
    fontSize = size.sp,
    fontWeight = weight,
    color = color
)

/**
 * Scanned-UPI preview: who, how much, warnings, then the
 * installed UPI apps. Tapping an app hands this exact
 * payment to it (amount page opens directly, no re-scan).
 *
 * Never claims the payment is safe or verified — a QR code
 * cannot prove that. Warnings are amber and specific
 * (amount already filled, no name in the code, ...), and
 * the footer tells the user to check in the app.
 */
@Composable
fun UpiPreviewCard(
    preview: UpiPreview,
    apps: List<UpiApp>,
    onAppTap: (UpiApp) -> Unit,
    modifier: Modifier = Modifier,
    onCopyVpa: (() -> Unit)? = null,
    onGenericTap: (() -> Unit)? = null
) {
    Column(modifier.fillMaxWidth()) {
        // Hero: who + how much, one calm glass surface.
        Column(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(30.dp))
                .background(Brush.linearGradient(listOf(
                    Color(0xFF123B2A), Color(0xFF0A1F33), Color.Black)))
                .padding(20.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(52.dp).clip(CircleShape)
                    .background(Brush.linearGradient(listOf(
                        Color(0xFF22E570), Color(0xFF64D2FF)))),
                    contentAlignment = Alignment.Center) {
                    Text((preview.payeeName ?: preview.payeeVpa ?: "U")
                        .trim().firstOrNull()?.uppercase() ?: "U",
                        style = myQrText(22f, FontWeight.Bold, Color.Black))
                }
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text("UPI PAYMENT", style = myQrText(11f, FontWeight.Bold,
                        Color(0xFF7DFFB2)))
                    Text(preview.payeeName ?: "Name not in code",
                        style = myQrText(20f, FontWeight.Bold),
                        maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
            val amount = preview.displayAmount
            Spacer(Modifier.height(16.dp))
            Text(when {
                amount != null && preview.isMinimumAmount -> "At least $amount"
                amount != null -> amount
                preview.isPayable -> "Enter amount in the app"
                else -> "Cannot pay this code"
            }, style = myQrText(if (amount != null) 38f else 19f, FontWeight.Bold))
            if (preview.payeeVpa != null) {
                Spacer(Modifier.height(12.dp))
                Row(Modifier.clip(RoundedCornerShape(16.dp))
                    .background(Color.White.copy(alpha = 0.09f))
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Text(preview.payeeVpa,
                        style = myQrText(14f, FontWeight.SemiBold,
                            Color.White.copy(alpha = 0.85f)),
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f))
                    if (onCopyVpa != null) {
                        Spacer(Modifier.width(10.dp))
                        Text("Copy", style = myQrText(13f, FontWeight.Bold, MyQrAccent),
                            modifier = Modifier.clip(RoundedCornerShape(12.dp))
                                .motionClickable(0.94f) { onCopyVpa() }
                                .padding(horizontal = 8.dp, vertical = 4.dp))
                    }
                }
            }
            if (!preview.note.isNullOrBlank()) {
                Spacer(Modifier.height(10.dp))
                Text(preview.note, style = myQrText(14f, FontWeight.Medium,
                    Color.White.copy(alpha = 0.65f)), maxLines = 2,
                    overflow = TextOverflow.Ellipsis)
            }
        }
        for (warning in preview.warnings) {
            Spacer(Modifier.height(10.dp))
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp))
                .background(MyQrAmber.copy(alpha = 0.14f))
                .padding(horizontal = 14.dp, vertical = 11.dp),
                verticalAlignment = Alignment.CenterVertically) {
                GlyphIcon(Glyph.INFO, MyQrAmber, 17.dp)
                Spacer(Modifier.width(9.dp))
                Text(warning.message, style = myQrText(13f, FontWeight.SemiBold, MyQrAmber))
            }
        }
        if (preview.isPayable) {
            Spacer(Modifier.height(20.dp))
            Text("Pay with", style = myQrText(15f, FontWeight.Bold,
                Color.White.copy(alpha = 0.75f)))
            Spacer(Modifier.height(10.dp))
            if (apps.isEmpty()) {
                Text("No UPI app found on this phone",
                    style = myQrText(14f, FontWeight.Medium, Color.White.copy(alpha = 0.65f)))
                if (onGenericTap != null) {
                    Spacer(Modifier.height(10.dp))
                    UpiAppRow("Open UPI app", null, MyQrAccent, 0) { onGenericTap() }
                }
            } else {
                apps.forEachIndexed { i, app ->
                    UpiAppRow(app.label, app.packageName, upiAppColor(app.id), i) { onAppTap(app) }
                    if (i < apps.lastIndex) Spacer(Modifier.height(8.dp))
                }
            }
            Spacer(Modifier.height(14.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                GlyphIcon(Glyph.LOCK, Color.White.copy(alpha = 0.55f), 14.dp)
                Spacer(Modifier.width(7.dp))
                Text("Check the name and amount in the app before you pay.",
                    style = myQrText(12.5f, FontWeight.Medium, Color.White.copy(alpha = 0.55f)))
            }
        }
    }
}

@Composable
private fun UpiAppRow(label: String, packageName: String?, color: Color, index: Int, onClick: () -> Unit) {
    val context = LocalContext.current
    val icon = remember(packageName) {
        packageName?.let { pkg ->
            runCatching {
                val d = context.packageManager.getApplicationIcon(pkg)
                val bmp = Bitmap.createBitmap(144, 144, Bitmap.Config.ARGB_8888)
                val canvas = android.graphics.Canvas(bmp)
                d.setBounds(0, 0, 144, 144); d.draw(canvas); bmp
            }.getOrNull()
        }
    }
    Row(Modifier.fillMaxWidth().height(68.dp)
        .motionEnter(index = index, key = label)
        .clip(RoundedCornerShape(22.dp))
        .background(Color.White.copy(alpha = 0.08f))
        .motionClickable(0.98f) { onClick() }
        .padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically) {
        if (icon != null) {
            Image(icon.asImageBitmap(), null,
                Modifier.size(46.dp).clip(RoundedCornerShape(14.dp)),
                contentScale = ContentScale.Crop)
        } else {
            Box(Modifier.size(46.dp).clip(RoundedCornerShape(14.dp)).background(color),
                contentAlignment = Alignment.Center) {
                Text(label.firstOrNull()?.uppercase() ?: "U",
                    style = myQrText(19f, FontWeight.Bold, Color.White))
            }
        }
        Spacer(Modifier.width(14.dp))
        Text(label, style = myQrText(17f, FontWeight.Bold),
            maxLines = 2, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f))
        Text("›", style = myQrText(24f, FontWeight.Medium, Color.White.copy(alpha = 0.45f)))
    }
}

/** Brand-ish chip colours; unknown bank apps get the accent. */
private fun upiAppColor(id: String): Color = when (id) {
    "phonepe" -> Color(0xFF5F259F)
    "gpay" -> Color(0xFF4285F4)
    "paytm" -> Color(0xFF00B9F1)
    "bhim" -> Color(0xFF0B7A55)
    "amazon" -> Color(0xFFFF9900)
    else -> MyQrAccent
}

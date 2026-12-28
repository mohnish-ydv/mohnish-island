package com.mohnish.island

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.net.Uri
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.common.InputImage
import java.io.File
import java.io.FileOutputStream
import java.util.Locale
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

// QR studio (v4.2.62): create custom QRs + add own QR
// (import image / paste content), full offline
// customisation, scannability guardrails. The island only
// DISPLAYS a saved QR; editing lives in the app QR page.
// No INTERNET anywhere: encode is QrEncoder (MyQrUpi.kt),
// decode/self-check is bundled ML Kit (Scanner.kt stack).

enum class QrContentType(val label: String) {
    TEXT("Text"), URL("Link"), WIFI("Wi-Fi"), UPI("UPI"),
    CONTACT("Contact"), PHONE("Phone"), EMAIL("Email"),
    SMS("SMS"), LOCATION("Location"), RAW("Imported")
}

enum class QrModuleShape(val label: String) {
    SQUARE("Square"), ROUNDED("Rounded"), DOTS("Dots")
}

enum class QrEyeShape(val label: String) {
    SQUARE("Square"), ROUNDED("Rounded"), CIRCLE("Circle")
}

enum class QrSource { CREATED, IMPORTED_IMAGE, PASTED }

data class QrStyle(
    val fgArgb: Long = 0xFF000000,
    val bgArgb: Long = 0xFFFFFFFF,
    /** Gradient end colour; null = solid foreground. */
    val fg2Argb: Long? = null,
    val moduleShape: QrModuleShape = QrModuleShape.SQUARE,
    val eyeShape: QrEyeShape = QrEyeShape.SQUARE,
    /** Finder-eye colour; null = follow foreground. */
    val eyeArgb: Long? = null,
    val quietZone: Int = 4,
    val ecLevel: QrEcLevel = QrEcLevel.M,
    val label: String = "",
    val exportSizePx: Int = 1024,
    /** File name under filesDir/qr (logo), or null. */
    val logoFile: String? = null
) {
    /** Logo needs headroom: EC auto-raises to H. */
    val effectiveEc: QrEcLevel
        get() = if (logoFile != null) QrEcLevel.H else ecLevel
}

data class SavedQr(
    val id: String,
    val name: String,
    val type: QrContentType,
    val fields: Map<String, String> = emptyMap(),
    val style: QrStyle = QrStyle(),
    val source: QrSource = QrSource.CREATED,
    /** Original imported image file (filesDir/qr), kept
     *  when its content could not be decoded. */
    val imageFile: String? = null,
    val updatedAt: Long = 0L,
    /** User category id (v4.2.64); null = uncategorised. */
    val categoryId: String? = null
) {
    val payload: String? get() = QrStudio.payloadFor(this)
    val isImageOnly: Boolean
        get() = payload == null && imageFile != null
}

/** User-made QR category (v4.2.64): free name, own id. */
data class QrCategory(val id: String, val name: String)

/**
 * Pure category rules: user creates/renames/deletes freely
 * (no preset-only list), names unique ignoring case, a
 * deleted category unassigns its QRs (never deletes them).
 */
object QrCategoryLogic {
    const val MAX_NAME = 24
    const val MAX_CATEGORIES = 30

    fun cleanName(raw: String): String =
        raw.trim().replace(Regex("\\s+"), " ").take(MAX_NAME)

    fun nameError(
        raw: String, existing: List<QrCategory>,
        exceptId: String? = null
    ): String? {
        val name = cleanName(raw)
        if (name.isEmpty()) return "Give the category a name"
        if (existing.any {
                it.id != exceptId &&
                    it.name.equals(name, ignoreCase = true)
            }
        ) return "That category already exists"
        if (exceptId == null &&
            existing.size >= MAX_CATEGORIES
        ) return "Too many categories"
        return null
    }

    fun create(
        existing: List<QrCategory>, rawName: String,
        nowMs: Long
    ): QrCategory? {
        if (nameError(rawName, existing) != null) return null
        return QrCategory(
            id = "cat_${nowMs}_${existing.size}",
            name = cleanName(rawName)
        )
    }

    fun rename(
        existing: List<QrCategory>, id: String,
        rawName: String
    ): List<QrCategory>? {
        if (nameError(rawName, existing, id) != null) {
            return null
        }
        if (existing.none { it.id == id }) return null
        return existing.map {
            if (it.id == id) it.copy(name = cleanName(rawName))
            else it
        }
    }

    /** Delete category; its QRs become uncategorised. */
    fun delete(
        existing: List<QrCategory>, qrs: List<SavedQr>,
        id: String
    ): Pair<List<QrCategory>, List<SavedQr>> =
        existing.filter { it.id != id } to qrs.map {
            if (it.categoryId == id) it.copy(categoryId = null)
            else it
        }

    /** null filter = All. */
    fun filter(
        qrs: List<SavedQr>, categoryId: String?
    ): List<SavedQr> = if (categoryId == null) qrs
    else qrs.filter { it.categoryId == categoryId }

    /** Categories that actually hold a QR (island chips). */
    fun usedCategories(
        categories: List<QrCategory>, qrs: List<SavedQr>
    ): List<QrCategory> = categories.filter { cat ->
        qrs.any { it.categoryId == cat.id }
    }

    fun encode(categories: List<QrCategory>): String =
        categories.joinToString("\n") {
            it.id + "\t" + MyQrLogic.percentEncode(it.name)
        }

    fun decode(stored: String): List<QrCategory> {
        if (stored.isBlank()) return emptyList()
        val seen = HashSet<String>()
        return stored.lines().mapNotNull { line ->
            val tab = line.indexOf('\t')
            if (tab <= 0) return@mapNotNull null
            val id = line.substring(0, tab)
            val name = cleanName(
                MyQrLogic.percentDecode(line.substring(tab + 1))
            )
            if (name.isEmpty() || !seen.add(id)) null
            else QrCategory(id, name)
        }.take(MAX_CATEGORIES)
    }
}

object QrStudio {

    const val MAX_LOGO_FRACTION = 0.22f
    const val MIN_QUIET_ZONE = 2
    const val MAX_QUIET_ZONE = 6
    /** Below this contrast a QR is blocked, never silent. */
    const val CONTRAST_BLOCK = 2.5
    const val CONTRAST_WARN = 4.5

    val SWATCHES: List<Long> = listOf(
        0xFF000000, 0xFF1C1C1E, 0xFF0A4D8C, 0xFF0A84FF,
        0xFF00A3A3, 0xFF0B7A55, 0xFF30D158, 0xFFB25F00,
        0xFFFF7A1A, 0xFFD70015, 0xFFFF375F, 0xFFBF5AF2,
        0xFF5E5CE6, 0xFF8E8E93, 0xFFFFFFFF, 0xFFFFF3D6
    )

    fun newId(nowMs: Long, salt: Int): String =
        "qr_${nowMs}_$salt"

    // ---- Payload builders (pure) --------------------------

    fun payloadFor(qr: SavedQr): String? =
        payloadFor(qr.type, qr.fields)

    fun payloadFor(
        type: QrContentType, f: Map<String, String>
    ): String? = when (type) {
        QrContentType.TEXT, QrContentType.RAW ->
            f["text"]?.trim()?.takeIf { it.isNotEmpty() }
        QrContentType.URL -> buildUrl(f["url"] ?: "")
        QrContentType.WIFI -> MyQrLogic.buildWifiPayload(
            f["ssid"] ?: "", f["password"] ?: "",
            try {
                WifiSecurity.valueOf(f["security"] ?: "WPA")
            } catch (e: Exception) {
                WifiSecurity.WPA
            },
            f["hidden"] == "true"
        )
        QrContentType.UPI -> MyQrLogic.buildUpiPayload(
            f["upiId"] ?: "", f["name"] ?: "",
            f["amount"], f["note"]
        )
        QrContentType.CONTACT -> buildVCard(f)
        QrContentType.PHONE -> cleanPhone(f["phone"] ?: "")
            ?.let { "tel:$it" }
        QrContentType.EMAIL -> buildEmail(f)
        QrContentType.SMS -> cleanPhone(f["phone"] ?: "")
            ?.let { "SMSTO:$it:${f["message"]?.trim() ?: ""}" }
        QrContentType.LOCATION -> buildLocation(f)
    }

    fun buildUrl(raw: String): String? {
        val v = raw.trim()
        if (v.isEmpty() || v.contains(' ')) return null
        val withScheme = if (
            v.startsWith("http://", true) ||
            v.startsWith("https://", true)
        ) v else "https://$v"
        val host = withScheme.substringAfter("://")
            .substringBefore('/').substringBefore('?')
        if (!host.contains('.') || host.startsWith(".")) {
            return null
        }
        return withScheme
    }

    fun cleanPhone(raw: String): String? {
        val v = raw.trim().replace(" ", "")
            .replace("-", "").replace("(", "").replace(")", "")
        if (v.length !in 5..20) return null
        val digits = v.removePrefix("+")
        if (digits.isEmpty() || !digits.all { it.isDigit() }) {
            return null
        }
        return v
    }

    fun buildEmail(f: Map<String, String>): String? {
        val email = (f["email"] ?: "").trim()
        if (!email.contains('@') ||
            !email.substringAfter('@').contains('.')
        ) return null
        val params = ArrayList<String>()
        f["subject"]?.trim()?.takeIf { it.isNotEmpty() }?.let {
            params.add(
                "subject=" + MyQrLogic.percentEncode(it)
            )
        }
        f["body"]?.trim()?.takeIf { it.isNotEmpty() }?.let {
            params.add("body=" + MyQrLogic.percentEncode(it))
        }
        return "mailto:$email" +
            if (params.isEmpty()) "" else
                "?" + params.joinToString("&")
    }

    fun buildVCard(f: Map<String, String>): String? {
        val name = (f["name"] ?: "").trim()
        val phone = cleanPhone(f["phone"] ?: "")
        val email = (f["email"] ?: "").trim()
        if (name.isEmpty() && phone == null &&
            email.isEmpty()
        ) return null
        fun esc(v: String) = v.replace("\\", "\\\\")
            .replace(";", "\\;").replace(",", "\\,")
            .replace("\n", "\\n")
        val sb = StringBuilder("BEGIN:VCARD\nVERSION:3.0\n")
        if (name.isNotEmpty()) {
            sb.append("FN:").append(esc(name)).append('\n')
            sb.append("N:").append(esc(name)).append(";;;;\n")
        }
        if (phone != null) {
            sb.append("TEL;TYPE=CELL:").append(phone)
                .append('\n')
        }
        if (email.isNotEmpty()) {
            sb.append("EMAIL:").append(esc(email)).append('\n')
        }
        f["org"]?.trim()?.takeIf { it.isNotEmpty() }?.let {
            sb.append("ORG:").append(esc(it)).append('\n')
        }
        sb.append("END:VCARD")
        return sb.toString()
    }

    fun buildLocation(f: Map<String, String>): String? {
        val lat = (f["lat"] ?: "").trim().toDoubleOrNull()
        val lng = (f["lng"] ?: "").trim().toDoubleOrNull()
        if (lat == null || lng == null) return null
        if (lat !in -90.0..90.0 || lng !in -180.0..180.0) {
            return null
        }
        val label = f["label"]?.trim()
            ?.takeIf { it.isNotEmpty() }
        val base = String.format(
            Locale.US, "geo:%.6f,%.6f", lat, lng
        )
        return if (label == null) base else
            base + "?q=" + MyQrLogic.percentEncode(label)
    }

    /** Simple-English problem, or null when ready to save. */
    fun errorFor(qr: SavedQr): String? {
        if (qr.name.isBlank()) return "Give it a name"
        val payload = qr.payload
        if (payload == null) {
            return if (qr.isImageOnly) null
            else "Check the details"
        }
        val ec = qr.style.effectiveEc
        if (payload.toByteArray(Charsets.UTF_8).size >
            QrEncoder.maxBytes(ec)
        ) {
            return "Too much text for one QR" +
                if (qr.style.logoFile != null) {
                    " with a logo"
                } else ""
        }
        val contrast = worstContrast(qr.style)
        if (contrast < CONTRAST_BLOCK) {
            return "Colours are too close to scan"
        }
        return null
    }

    fun warningFor(qr: SavedQr): String? {
        if (qr.isImageOnly) {
            return "Original image kept. " +
                "Its content could not be read."
        }
        if (worstContrast(qr.style) < CONTRAST_WARN) {
            return "Low contrast. Test scan before sharing."
        }
        if (qr.style.quietZone < 4) {
            return "Small quiet zone. Test scan first."
        }
        return null
    }

    // ---- Contrast (WCAG) ----------------------------------

    fun luminance(argb: Long): Double {
        fun channel(v: Long): Double {
            val c = (v and 0xFF).toDouble() / 255.0
            return if (c <= 0.03928) c / 12.92
            else ((c + 0.055) / 1.055).pow(2.4)
        }
        return 0.2126 * channel(argb shr 16) +
            0.7152 * channel(argb shr 8) +
            0.0722 * channel(argb)
    }

    fun contrastRatio(a: Long, b: Long): Double {
        val la = luminance(a)
        val lb = luminance(b)
        return (max(la, lb) + 0.05) / (min(la, lb) + 0.05)
    }

    /** Weakest fg/bg pairing the scanner must separate. */
    fun worstContrast(style: QrStyle): Double {
        var worst = contrastRatio(style.fgArgb, style.bgArgb)
        style.fg2Argb?.let {
            worst = min(worst, contrastRatio(it, style.bgArgb))
        }
        style.eyeArgb?.let {
            worst = min(worst, contrastRatio(it, style.bgArgb))
        }
        return worst
    }

    fun parseHex(raw: String): Long? {
        val v = raw.trim().removePrefix("#")
        if (v.length != 6 && v.length != 8) return null
        val parsed = v.toLongOrNull(16) ?: return null
        return if (v.length == 6) 0xFF000000 or parsed
        else parsed
    }

    fun hexOf(argb: Long): String =
        "#%06X".format(Locale.US, argb and 0xFFFFFF)

    // ---- Library serialisation (pure, tolerant) -----------

    fun encodeLibrary(list: List<SavedQr>): String =
        list.joinToString("\n===\n") { encodeOne(it) }

    private fun encodeOne(qr: SavedQr): String {
        val lines = ArrayList<String>()
        fun put(k: String, v: String) {
            lines.add("$k=${MyQrLogic.percentEncode(v)}")
        }
        put("id", qr.id)
        put("name", qr.name)
        put("type", qr.type.name)
        put("source", qr.source.name)
        put("updatedAt", qr.updatedAt.toString())
        qr.imageFile?.let { put("imageFile", it) }
        qr.categoryId?.let { put("categoryId", it) }
        for ((k, v) in qr.fields) put("f.$k", v)
        val st = qr.style
        put("fg", st.fgArgb.toString())
        put("bg", st.bgArgb.toString())
        st.fg2Argb?.let { put("fg2", it.toString()) }
        put("moduleShape", st.moduleShape.name)
        put("eyeShape", st.eyeShape.name)
        st.eyeArgb?.let { put("eye", it.toString()) }
        put("quietZone", st.quietZone.toString())
        put("ec", st.ecLevel.name)
        put("label", st.label)
        put("exportSize", st.exportSizePx.toString())
        st.logoFile?.let { put("logoFile", it) }
        return lines.joinToString("\n")
    }

    fun decodeLibrary(stored: String): List<SavedQr> {
        if (stored.isBlank()) return emptyList()
        return stored.split("\n===\n").mapNotNull { block ->
            try {
                decodeOne(block)
            } catch (e: Exception) {
                null
            }
        }
    }

    private fun decodeOne(block: String): SavedQr? {
        val map = HashMap<String, String>()
        for (line in block.split('\n')) {
            val eq = line.indexOf('=')
            if (eq <= 0) continue
            map[line.substring(0, eq)] =
                MyQrLogic.percentDecode(line.substring(eq + 1))
        }
        val id = map["id"]?.takeIf { it.isNotBlank() }
            ?: return null
        val fields = map.entries
            .filter { it.key.startsWith("f.") }
            .associate { it.key.removePrefix("f.") to it.value }
        fun <T : Enum<T>> enumOf(
            name: String?, values: Array<T>, fallback: T
        ): T = values.firstOrNull { it.name == name }
            ?: fallback
        return SavedQr(
            id = id,
            name = map["name"] ?: "QR",
            type = enumOf(
                map["type"], QrContentType.entries.toTypedArray(),
                QrContentType.TEXT
            ),
            fields = fields,
            source = enumOf(
                map["source"], QrSource.entries.toTypedArray(),
                QrSource.CREATED
            ),
            imageFile = map["imageFile"],
            categoryId = map["categoryId"]
                ?.takeIf { it.isNotBlank() },
            updatedAt = map["updatedAt"]?.toLongOrNull() ?: 0L,
            style = QrStyle(
                fgArgb = map["fg"]?.toLongOrNull()
                    ?: 0xFF000000,
                bgArgb = map["bg"]?.toLongOrNull()
                    ?: 0xFFFFFFFF,
                fg2Argb = map["fg2"]?.toLongOrNull(),
                moduleShape = enumOf(
                    map["moduleShape"],
                    QrModuleShape.entries.toTypedArray(),
                    QrModuleShape.SQUARE
                ),
                eyeShape = enumOf(
                    map["eyeShape"],
                    QrEyeShape.entries.toTypedArray(),
                    QrEyeShape.SQUARE
                ),
                eyeArgb = map["eye"]?.toLongOrNull(),
                quietZone = (map["quietZone"]?.toIntOrNull()
                    ?: 4).coerceIn(MIN_QUIET_ZONE, MAX_QUIET_ZONE),
                ecLevel = enumOf(
                    map["ec"], QrEcLevel.entries.toTypedArray(),
                    QrEcLevel.M
                ),
                label = map["label"] ?: "",
                exportSizePx = map["exportSize"]
                    ?.toIntOrNull() ?: 1024,
                logoFile = map["logoFile"]
            )
        )
    }

    /** Old 3-option setup -> library entries (preserve). */
    fun migrateLegacy(
        setup: MyQrSetup, nowMs: Long
    ): List<SavedQr> {
        val out = ArrayList<SavedQr>()
        if (setup.isConfigured(MyQrKind.UPI)) {
            out.add(
                SavedQr(
                    id = newId(nowMs, 1),
                    name = setup.payeeName.trim()
                        .ifBlank { "UPI" },
                    type = QrContentType.UPI,
                    fields = mapOf(
                        "upiId" to setup.upiId,
                        "name" to setup.payeeName
                    ),
                    updatedAt = nowMs
                )
            )
        }
        if (setup.isConfigured(MyQrKind.WIFI)) {
            out.add(
                SavedQr(
                    id = newId(nowMs, 2),
                    name = setup.wifiSsid.trim(),
                    type = QrContentType.WIFI,
                    fields = mapOf(
                        "ssid" to setup.wifiSsid,
                        "password" to setup.wifiPassword,
                        "security" to setup.wifiSecurity.name,
                        "hidden" to setup.wifiHidden.toString()
                    ),
                    updatedAt = nowMs
                )
            )
        }
        if (setup.isConfigured(MyQrKind.LOYALTY)) {
            out.add(
                SavedQr(
                    id = newId(nowMs, 3),
                    name = setup.loyaltyLabel.trim()
                        .ifBlank { "Loyalty" },
                    type = QrContentType.TEXT,
                    fields = mapOf("text" to setup.loyaltyCode),
                    updatedAt = nowMs
                )
            )
        }
        return out
    }

    fun duplicate(qr: SavedQr, nowMs: Long): SavedQr =
        qr.copy(
            id = newId(nowMs, (nowMs % 997).toInt()),
            name = qr.name + " copy",
            updatedAt = nowMs
        )

    // ---- Render geometry (pure decisions) -----------------

    fun isFinderModule(x: Int, y: Int, size: Int): Boolean {
        val inTl = x in 0..6 && y in 0..6
        val inTr = x in size - 7 until size && y in 0..6
        val inBl = x in 0..6 && y in size - 7 until size
        return inTl || inTr || inBl
    }

    fun matrixFor(qr: SavedQr): QrMatrix? =
        qr.payload?.let {
            QrEncoder.encode(it, qr.style.effectiveEc)
        }

    // ---- Bitmap render (export + self-check) --------------

    fun renderBitmap(
        qr: SavedQr, sizePx: Int, logo: Bitmap?
    ): Bitmap? {
        val matrix = matrixFor(qr) ?: return null
        val style = qr.style
        val label = style.label.trim()
        val labelH = if (label.isEmpty()) 0
        else (sizePx * 0.14f).toInt()
        val bitmap = Bitmap.createBitmap(
            sizePx, sizePx + labelH, Bitmap.Config.ARGB_8888
        )
        val canvas = Canvas(bitmap)
        val bgPaint = Paint().apply {
            color = style.bgArgb.toInt()
        }
        canvas.drawRect(
            0f, 0f, sizePx.toFloat(),
            (sizePx + labelH).toFloat(), bgPaint
        )
        val total = matrix.size + style.quietZone * 2
        val cell = sizePx.toFloat() / total
        val fgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = style.fgArgb.toInt()
            style.fg2Argb?.let { end ->
                shader = LinearGradient(
                    0f, 0f, sizePx.toFloat(), sizePx.toFloat(),
                    style.fgArgb.toInt(), end.toInt(),
                    Shader.TileMode.CLAMP
                )
            }
        }
        val eyePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = (style.eyeArgb ?: style.fgArgb).toInt()
        }
        fun moduleRect(x: Int, y: Int): RectF {
            val left = (x + style.quietZone) * cell
            val top = (y + style.quietZone) * cell
            return RectF(left, top, left + cell, top + cell)
        }
        for (y in 0 until matrix.size) {
            for (x in 0 until matrix.size) {
                if (!matrix.isDark(x, y)) continue
                if (isFinderModule(x, y, matrix.size)) continue
                val r = moduleRect(x, y)
                when (style.moduleShape) {
                    QrModuleShape.SQUARE -> canvas.drawRect(
                        r.left, r.top, r.right + 0.5f,
                        r.bottom + 0.5f, fgPaint
                    )
                    QrModuleShape.ROUNDED -> {
                        val inset = cell * 0.03f
                        canvas.drawRoundRect(
                            RectF(
                                r.left + inset, r.top + inset,
                                r.right - inset, r.bottom - inset
                            ),
                            cell * 0.30f, cell * 0.30f, fgPaint
                        )
                    }
                    QrModuleShape.DOTS -> canvas.drawCircle(
                        r.centerX(), r.centerY(),
                        cell * 0.44f, fgPaint
                    )
                }
            }
        }
        // Finder eyes: outer 7, bg 5, centre 3 (modules).
        val eyes = listOf(
            0 to 0, matrix.size - 7 to 0, 0 to matrix.size - 7
        )
        for ((ex, ey) in eyes) {
            fun eyeRect(insetModules: Int): RectF {
                val left =
                    (ex + insetModules + style.quietZone) * cell
                val top =
                    (ey + insetModules + style.quietZone) * cell
                val span = (7 - insetModules * 2) * cell
                return RectF(left, top, left + span, top + span)
            }
            fun drawEye(r: RectF, paint: Paint) {
                when (style.eyeShape) {
                    QrEyeShape.SQUARE -> canvas.drawRect(r, paint)
                    QrEyeShape.ROUNDED -> canvas.drawRoundRect(
                        r, r.width() * 0.28f, r.width() * 0.28f,
                        paint
                    )
                    QrEyeShape.CIRCLE -> canvas.drawOval(r, paint)
                }
            }
            drawEye(eyeRect(0), eyePaint)
            drawEye(eyeRect(1), bgPaint)
            drawEye(eyeRect(2), eyePaint)
        }
        if (logo != null) {
            val logoSize = sizePx * MAX_LOGO_FRACTION
            val left = (sizePx - logoSize) / 2f
            val top = (sizePx - logoSize) / 2f
            val pad = logoSize * 0.10f
            canvas.drawRoundRect(
                RectF(
                    left - pad, top - pad,
                    left + logoSize + pad,
                    top + logoSize + pad
                ),
                logoSize * 0.22f, logoSize * 0.22f, bgPaint
            )
            canvas.save()
            val clip = android.graphics.Path().apply {
                addRoundRect(
                    RectF(
                        left, top, left + logoSize,
                        top + logoSize
                    ),
                    logoSize * 0.18f, logoSize * 0.18f,
                    android.graphics.Path.Direction.CW
                )
            }
            canvas.clipPath(clip)
            canvas.drawBitmap(
                logo, null,
                RectF(left, top, left + logoSize, top + logoSize),
                Paint(Paint.FILTER_BITMAP_FLAG)
            )
            canvas.restore()
        }
        if (label.isNotEmpty()) {
            val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = style.fgArgb.toInt()
                textAlign = Paint.Align.CENTER
                isFakeBoldText = true
                textSize = labelH * 0.46f
            }
            canvas.drawText(
                label, sizePx / 2f,
                sizePx + labelH * 0.68f, textPaint
            )
        }
        return bitmap
    }

    // ---- Files (logo / imported originals) ----------------

    fun qrDir(context: Context): File =
        File(context.filesDir, "qr").apply { mkdirs() }

    fun loadBitmapFile(
        context: Context, fileName: String?
    ): Bitmap? {
        if (fileName.isNullOrBlank()) return null
        return try {
            val file = File(qrDir(context), fileName)
            if (!file.exists()) null
            else BitmapFactory.decodeFile(file.absolutePath)
        } catch (e: Exception) {
            null
        }
    }

    /** Copy a picked image in, downscaled. Returns name. */
    fun importImageFile(
        context: Context, uri: Uri, prefix: String
    ): String? = try {
        val bitmap = decodeUri(context, uri, 1024)
        if (bitmap == null) null else {
            val name =
                "${prefix}_${System.currentTimeMillis()}.png"
            val file = File(qrDir(context), name)
            FileOutputStream(file).use { out ->
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
            }
            name
        }
    } catch (e: Exception) {
        null
    }

    fun decodeUri(
        context: Context, uri: Uri, maxPx: Int
    ): Bitmap? = try {
        val raw = context.contentResolver
            .openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it)
            }
        if (raw == null) null else {
            val scale = maxPx.toFloat() /
                max(raw.width, raw.height).toFloat()
            if (scale >= 1f) raw else Bitmap.createScaledBitmap(
                raw, (raw.width * scale).toInt().coerceAtLeast(1),
                (raw.height * scale).toInt().coerceAtLeast(1),
                true
            )
        }
    } catch (e: Exception) {
        null
    }

    fun deleteFile(context: Context, fileName: String?) {
        if (fileName.isNullOrBlank()) return
        try {
            File(qrDir(context), fileName).delete()
        } catch (e: Exception) { }
    }

    // ---- ML Kit decode: import + preview self-check -------

    /**
     * Decode a QR bitmap offline. Callback gets the raw
     * value, or null when unreadable / ML Kit unavailable.
     */
    fun decodeQr(
        bitmap: Bitmap, onResult: (String?) -> Unit
    ) {
        try {
            val client = BarcodeScanning.getClient(
                com.google.mlkit.vision.barcode
                    .BarcodeScannerOptions.Builder()
                    .setBarcodeFormats(Barcode.FORMAT_QR_CODE)
                    .build()
            )
            client.process(InputImage.fromBitmap(bitmap, 0))
                .addOnSuccessListener { codes ->
                    onResult(
                        codes.firstOrNull()?.rawValue
                            ?.takeIf { it.isNotBlank() }
                    )
                    try { client.close() } catch (e: Exception) { }
                }
                .addOnFailureListener {
                    onResult(null)
                    try { client.close() } catch (e: Exception) { }
                }
        } catch (e: Exception) {
            onResult(null)
        }
    }

    /** Self-check: rendered QR must decode to its payload. */
    fun selfCheck(
        context: Context, qr: SavedQr,
        onResult: (Boolean) -> Unit
    ) {
        val payload = qr.payload
        if (payload == null) {
            onResult(qr.isImageOnly)
            return
        }
        val logo = loadBitmapFile(context, qr.style.logoFile)
        val bitmap = renderBitmap(qr, 1024, logo)
        if (bitmap == null) {
            onResult(false)
            return
        }
        decodeQr(bitmap) { decoded ->
            onResult(decoded == payload)
        }
    }
}

/** Library persistence + legacy migration, via Prefs. */
object QrLibrary {
    fun load(): List<SavedQr> {
        val stored = Prefs.qrLibraryEncoded
        if (stored.isNotBlank()) {
            return QrStudio.decodeLibrary(stored)
        }
        val legacy = QrStudio.migrateLegacy(
            MyQrLogic.decodeSetup(Prefs.myQrSetupEncoded),
            System.currentTimeMillis()
        )
        if (legacy.isNotEmpty()) save(legacy)
        return legacy
    }

    fun save(list: List<SavedQr>) {
        Prefs.qrLibraryEncoded = QrStudio.encodeLibrary(list)
    }

    fun categories(): List<QrCategory> =
        QrCategoryLogic.decode(Prefs.qrCategoriesEncoded)

    fun saveCategories(categories: List<QrCategory>) {
        Prefs.qrCategoriesEncoded =
            QrCategoryLogic.encode(categories)
    }

    fun selected(): SavedQr? {
        val list = load()
        return list.firstOrNull { it.id == Prefs.qrSelectedId }
            ?: list.firstOrNull()
    }
}

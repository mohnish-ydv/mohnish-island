package com.mohnish.island

import android.Manifest
import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.documentscanner.GmsDocumentScannerOptions
import com.google.mlkit.vision.documentscanner.GmsDocumentScanning
import com.google.mlkit.vision.documentscanner.GmsDocumentScanningResult
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// v4.2.32 in-built scanners, living in the Dynamic Island HUD.
//
// Owner sketch: toolbox QR tile -> island morphs into a ~55%
// screen HUD scanner (corner brackets) -> collapses to a result
// strip. No activity redirect: camera preview renders inside
// the overlay card (CameraX PreviewView in COMPATIBLE/TextureView
// mode so it clips + morphs with the island). The ONLY activity
// is a transparent trampoline for the CAMERA permission request
// (and the optional Google document scanner), which finishes
// instantly and returns to the HUD.
//
// QR/barcode: ML Kit BUNDLED model (com.google.mlkit:
// barcode-scanning) — statically linked, top accuracy, works
// fully offline from first use, no Play services. Native model
// shipped arm64-only + compressed (see build.gradle.kts) to stay
// in the 2-3 MB module budget. No INTERNET permission: the one
// ML Kit's metrics lib merges is removed in the manifest.
//
// Document: built-in HUD capture -> auto edge-detect -> draggable
// corners -> perspective warp + enhance -> save gallery/Documents
// + share, all in the HUD. Optional "Google scan" uses ML Kit
// document scanner (Play services downloads/runs its module in
// its own process — this app still needs no INTERNET and no
// CAMERA for that route; first use may need a device connection
// if the module is not on the phone yet). Any failure falls back
// to the built-in HUD flow, honestly labelled.

enum class ScannerMode { QR, DOC }

enum class ScannerPhase {
    NEED_PERMISSION, SCANNING, RESULT, DOC_CAPTURE, DOC_REVIEW,
    SAVING, SAVED, DENIED, ERROR,
    // Terminal: card is leaving (X / swipe / collapse). The HUD
    // renders blank and the camera unmounts at once, so the
    // stack's exit ghost can never restart the preview.
    CLOSED
}

data class ScannerState(
    val mode: ScannerMode = ScannerMode.QR,
    val phase: ScannerPhase = ScannerPhase.CLOSED,
    val value: String = "",
    val message: String = "",
    val captured: Bitmap? = null,
    val corners: List<Offset> = ScannerLogic.defaultCorners(),
    val enhance: Boolean = true,
    val savedUris: List<Uri> = emptyList(),
    val savedLabel: String = "",
    val pageCount: Int = 1,
    /** Result already saved to pin history (Save -> Saved). */
    val savedToPins: Boolean = false
)

// ------------------------------------------------------------------
// Pure logic (unit-tested)
// ------------------------------------------------------------------

object ScannerLogic {

    enum class PayloadKind(val label: String) {
        LINK("Link"), UPI("UPI payment"), PHONE("Phone"),
        SMS("Message"), EMAIL("Email"), WIFI("Wi-Fi"),
        GEO("Location"), CONTACT("Contact"),
        CALENDAR("Event"), PRODUCT("Product"),
        CRYPTO("Wallet"), AUTH("Authenticator"),
        APP("App"), MESSAGING("Chat"), PAYMENT("Payment"),
        ID_CARD("ID card"), BOARDING("Boarding pass"),
        TEXT("Text")
    }

    fun classify(raw: String): PayloadKind =
        when (QrPayloadLogic.parse(raw).kind) {
            QrKind.LINK -> PayloadKind.LINK
            QrKind.UPI -> PayloadKind.UPI
            QrKind.PHONE -> PayloadKind.PHONE
            QrKind.SMS -> PayloadKind.SMS
            QrKind.EMAIL -> PayloadKind.EMAIL
            QrKind.WIFI -> PayloadKind.WIFI
            QrKind.GEO -> PayloadKind.GEO
            QrKind.CONTACT -> PayloadKind.CONTACT
            QrKind.CALENDAR -> PayloadKind.CALENDAR
            QrKind.PRODUCT -> PayloadKind.PRODUCT
            QrKind.CRYPTO -> PayloadKind.CRYPTO
            QrKind.AUTH -> PayloadKind.AUTH
            QrKind.APP -> PayloadKind.APP
            QrKind.MESSAGING -> PayloadKind.MESSAGING
            QrKind.PAYMENT -> PayloadKind.PAYMENT
            QrKind.ID_CARD -> PayloadKind.ID_CARD
            QrKind.BOARDING -> PayloadKind.BOARDING
            QrKind.TEXT -> PayloadKind.TEXT
        }

    /** Intent URI to open, or null when the primary action
     *  is not a plain VIEW (contact / Wi-Fi / calendar). */
    fun openUri(raw: String): String? =
        when (val payload = QrPayloadLogic.parse(raw)) {
            is LinkPayload -> payload.url
            is UpiPayload -> payload.raw.trim()
            is PhonePayload -> "tel:" + payload.number
                .replace(" ", "")
            is GeoPayload -> payload.geoUri
            is SmsPayload -> "sms:" + payload.number +
                (payload.body?.let {
                    "?body=" + QrPayloadLogic.percentEncode(it)
                } ?: "")
            is SmartPayload -> payload.actionUri
            is EmailPayload -> "mailto:" +
                payload.addresses.joinToString(",") +
                (payload.subject?.let {
                    "?subject=" +
                        QrPayloadLogic.percentEncode(it)
                } ?: "")
            else -> null
        }

    fun openLabel(raw: String): String =
        QrPayloadLogic.parse(raw).primaryLabel ?: "Open"

    /** WIFI:S:name;P:pass;T:WPA;; -> name (for the result strip). */
    fun wifiSsid(raw: String): String? =
        (QrPayloadLogic.parse(raw) as? WifiPayload)?.ssid

    fun displayValue(raw: String): String {
        val payload = QrPayloadLogic.parse(raw)
        return if (payload is WifiPayload) {
            "Wi-Fi \u00B7 ${payload.ssid}"
        } else payload.title
    }

    /**
     * Result-card height by parsed content: header 48 +
     * kind/title + one line per detail + button row.
     * Structured cards (contact/event) grow; phone stays
     * compact. UPI keeps its tall preview (460).
     */
    fun resultHeight(raw: String): Int {
        val payload = QrPayloadLogic.parse(raw)
        var height = 168 + payload.details.size * 20
        if (payload is TextPayload &&
            payload.title.length > 42
        ) height += 22
        return height
    }

    fun heightForPhase(phase: String?): Int = when (phase) {
        // Content-only heights (v4.2.34 compact audit):
        // header 48 + content + button row 54.
        ScannerPhase.RESULT.name -> 178
        ScannerPhase.DENIED.name, ScannerPhase.ERROR.name,
        ScannerPhase.NEED_PERMISSION.name -> 178
        ScannerPhase.SAVED.name -> 206
        ScannerPhase.DOC_REVIEW.name -> 512
        ScannerPhase.CLOSED.name -> 164
        ScannerPhase.SAVING.name -> 226
        else -> 460 // SCANNING / DOC_CAPTURE
    }

    fun defaultCorners(): List<Offset> = listOf(
        Offset(0.08f, 0.08f), Offset(0.92f, 0.08f),
        Offset(0.92f, 0.92f), Offset(0.08f, 0.92f)
    )

    /** Order 4 points TL, TR, BR, BL. */
    fun orderCorners(points: List<Offset>): List<Offset> {
        if (points.size != 4) return defaultCorners()
        val tl = points.minByOrNull { it.x + it.y }!!
        val br = points.maxByOrNull { it.x + it.y }!!
        val tr = points.maxByOrNull { it.x - it.y }!!
        val bl = points.minByOrNull { it.x - it.y }!!
        return listOf(tl, tr, br, bl)
    }

    /**
     * Auto edge-detect: Otsu threshold on a small grayscale grid,
     * document = bright region; corners = extreme points of that
     * region. Falls back to inset rectangle when the bright
     * region is implausible (too small / whole frame).
     * gray: row-major luminance 0..255, w x h.
     */
    fun detectCorners(gray: IntArray, w: Int, h: Int): List<Offset> {
        if (w < 8 || h < 8 || gray.size < w * h) return defaultCorners()
        val hist = IntArray(256)
        for (i in 0 until w * h) hist[gray[i].coerceIn(0, 255)]++
        val total = w * h
        var sum = 0.0
        for (i in 0..255) sum += i * hist[i]
        var sumB = 0.0; var wB = 0; var maxVar = -1.0; var thresh = 127
        for (i in 0..255) {
            wB += hist[i]
            if (wB == 0) continue
            val wF = total - wB
            if (wF == 0) break
            sumB += i * hist[i]
            val mB = sumB / wB
            val mF = (sum - sumB) / wF
            val between = wB.toDouble() * wF * (mB - mF) * (mB - mF)
            if (between > maxVar) { maxVar = between; thresh = i }
        }
        var bright = 0
        var tl = Offset(1f, 1f); var br = Offset(0f, 0f)
        var tr = Offset(0f, 1f); var bl = Offset(1f, 0f)
        var tlScore = Float.MAX_VALUE; var brScore = -Float.MAX_VALUE
        var trScore = -Float.MAX_VALUE; var blScore = Float.MAX_VALUE
        for (y in 0 until h) {
            for (x in 0 until w) {
                if (gray[y * w + x] <= thresh) continue
                bright++
                val fx = x.toFloat() / (w - 1)
                val fy = y.toFloat() / (h - 1)
                if (fx + fy < tlScore) { tlScore = fx + fy; tl = Offset(fx, fy) }
                if (fx + fy > brScore) { brScore = fx + fy; br = Offset(fx, fy) }
                if (fx - fy > trScore) { trScore = fx - fy; tr = Offset(fx, fy) }
                if (fx - fy < blScore) { blScore = fx - fy; bl = Offset(fx, fy) }
            }
        }
        val frac = bright.toFloat() / total
        if (frac < 0.12f || frac > 0.97f) return defaultCorners()
        val ordered = orderCorners(listOf(tl, tr, br, bl))
        // Reject degenerate quads (tiny area).
        if (quadArea(ordered) < 0.08f) return defaultCorners()
        return ordered.map {
            Offset(it.x.coerceIn(0.01f, 0.99f), it.y.coerceIn(0.01f, 0.99f))
        }
    }

    fun quadArea(c: List<Offset>): Float {
        if (c.size != 4) return 0f
        var a = 0f
        for (i in 0..3) {
            val p = c[i]; val q = c[(i + 1) % 4]
            a += p.x * q.y - q.x * p.y
        }
        return abs(a) / 2f
    }

    /**
     * Homography mapping src quad -> dst quad (4 point pairs).
     * Returns 9 coefficients (row-major, h[8]=1) or null.
     */
    fun homography(src: List<Offset>, dst: List<Offset>): DoubleArray? {
        if (src.size != 4 || dst.size != 4) return null
        val a = Array(8) { DoubleArray(9) }
        for (i in 0..3) {
            val x = src[i].x.toDouble(); val y = src[i].y.toDouble()
            val u = dst[i].x.toDouble(); val v = dst[i].y.toDouble()
            a[2 * i] = doubleArrayOf(
                x, y, 1.0, 0.0, 0.0, 0.0, -u * x, -u * y, u)
            a[2 * i + 1] = doubleArrayOf(
                0.0, 0.0, 0.0, x, y, 1.0, -v * x, -v * y, v)
        }
        // Gaussian elimination with partial pivoting.
        for (col in 0..7) {
            var pivot = col
            for (r in col + 1..7) {
                if (abs(a[r][col]) > abs(a[pivot][col])) pivot = r
            }
            if (abs(a[pivot][col]) < 1e-12) return null
            if (pivot != col) { val t = a[col]; a[col] = a[pivot]; a[pivot] = t }
            for (r in 0..7) {
                if (r == col) continue
                val f = a[r][col] / a[col][col]
                if (f == 0.0) continue
                for (c in col..8) a[r][c] -= f * a[col][c]
            }
        }
        val h = DoubleArray(9)
        for (i in 0..7) h[i] = a[i][8] / a[i][i]
        h[8] = 1.0
        return h
    }

    fun mapPoint(h: DoubleArray, p: Offset): Offset {
        val d = h[6] * p.x + h[7] * p.y + h[8]
        return Offset(
            ((h[0] * p.x + h[1] * p.y + h[2]) / d).toFloat(),
            ((h[3] * p.x + h[4] * p.y + h[5]) / d).toFloat()
        )
    }

    /** Output size for a warped document, capped. */
    fun warpSize(cornersPx: List<Offset>, cap: Int = 2000): Pair<Int, Int> {
        fun dist(a: Offset, b: Offset): Float {
            val dx = a.x - b.x; val dy = a.y - b.y
            return sqrt(dx * dx + dy * dy)
        }
        val w = max(dist(cornersPx[0], cornersPx[1]),
            dist(cornersPx[3], cornersPx[2]))
        val h = max(dist(cornersPx[0], cornersPx[3]),
            dist(cornersPx[1], cornersPx[2]))
        val scale = min(1f, cap / max(w, h).coerceAtLeast(1f))
        return max(16, (w * scale).roundToInt()) to
            max(16, (h * scale).roundToInt())
    }

    fun scanFileName(prefix: String, ext: String, now: Date = Date()): String {
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(now)
        return "${prefix}_$stamp.$ext"
    }

    /**
     * Gallery decode: several codes in one photo -> the
     * largest (most prominent) one wins. Candidates are
     * (rawValue, boundingBoxAreaPx).
     */
    fun pickGalleryCode(
        candidates: List<Pair<String, Int>>
    ): String? = candidates
        .filter { it.first.isNotBlank() }
        .maxByOrNull { it.second }?.first

    fun isCameraPhase(phase: ScannerPhase): Boolean =
        phase == ScannerPhase.SCANNING ||
            phase == ScannerPhase.DOC_CAPTURE

    // ---- Direct Save to pin history (v4.2.33) ----
    // One tap saves the result into Prefs.pinHistory WITHOUT
    // forcing a pinned pill on the island (the old Pin flow
    // left a pill the user then had to remove). Saved entries
    // live in Toolbox -> Pin note history; tap there re-pins.
    // Cap is generous (500) so links survive whole; pinning
    // from history still applies the pin card's own limit.

    const val MAX_SAVED_CHARS = 500

    /** Note text for a scan result, or null when blank. */
    fun savedNoteText(raw: String): String? =
        raw.trim().take(MAX_SAVED_CHARS).takeIf { it.isNotBlank() }

    /** History with [raw] saved newest-first, deduped, capped. */
    fun historyWithSaved(
        existing: List<String>, raw: String
    ): List<String> {
        val text = savedNoteText(raw) ?: return existing
        return (listOf(text) + existing.filter { it != text })
            .take(PinHistoryLogic.MAX)
    }

    /** Note text referencing a saved document/image. */
    fun docReferenceText(uri: String?, pageCount: Int): String? {
        val ref = uri?.trim()?.takeIf { it.isNotBlank() }
            ?: return null
        val label = if (pageCount > 1) {
            "Scan ($pageCount pages)"
        } else "Scan"
        return savedNoteText("$label · $ref")
    }

    fun saveLabel(saved: Boolean): String =
        if (saved) "Saved ✓" else "Save"

    // ---- Clean-exit decision (v4.2.33) ----
    // The scanner card leaving composition means one of:
    //  - already CLOSED (X tapped): nothing to do;
    //  - card still in IslandState: the stack collapsed /
    //    gate hid it (outside tap, minimise) — a scanner must
    //    never linger as a stuck compact pill, so close fully;
    //  - card already removed: swipe-reveal ✕ dismissed it
    //    behind ScannerHub's back — reset state + camera FGS
    //    only, leave the rest of the stack exactly as it is.
    enum class DisposeAction { NONE, CLEAN_EXIT, CLEANUP_ONLY }

    fun disposeAction(
        cardPresent: Boolean, phase: ScannerPhase
    ): DisposeAction = when {
        phase == ScannerPhase.CLOSED -> DisposeAction.NONE
        cardPresent -> DisposeAction.CLEAN_EXIT
        else -> DisposeAction.CLEANUP_ONLY
    }
}

// ------------------------------------------------------------------
// Hub: publishes the HUD card; never launches a scanner activity
// (permission / Google-doc trampoline excepted).
// ------------------------------------------------------------------

object ScannerHub {
    const val CARD_ID = "scanner"
    private val main = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    private val _state = MutableStateFlow(ScannerState())
    private var appContext: Context? = null

    private fun syncCameraFgs() {
        val app = appContext ?: return
        val active = ScannerLogic.isCameraPhase(_state.value.phase)
        IslandService.setCameraForeground(app, active)
    }
    val state: StateFlow<ScannerState> = _state

    fun openQr(context: Context) = open(context, ScannerMode.QR)
    fun openDoc(context: Context) = open(context, ScannerMode.DOC)

    private fun open(
        context: Context, mode: ScannerMode,
        message: String = "", autoRequestPermission: Boolean = true
    ) {
        val app = context.applicationContext
        appContext = app
        // Camera conflict: a torch we lit would fight the
        // scanner preview (same camera). Extinguish first;
        // an external torch is left alone.
        FlashlightSource.extinguish("scanner")
        val granted = ContextCompat.checkSelfPermission(
            app, Manifest.permission.CAMERA) ==
            PackageManager.PERMISSION_GRANTED
        _state.value = ScannerState(
            mode = mode,
            phase = when {
                !granted && autoRequestPermission ->
                    ScannerPhase.NEED_PERMISSION
                !granted -> ScannerPhase.DENIED
                mode == ScannerMode.QR -> ScannerPhase.SCANNING
                else -> ScannerPhase.DOC_CAPTURE
            },
            message = message
        )
        // Atomic toolbox -> scanner swap: the toolbox card
        // must never stay in the stack under/behind the HUD
        // (it showed through below the scanner and survived
        // close as a stuck compact pill).
        publish(replaceToolbox = true)
        syncCameraFgs()
        Actions.haptic(app)
        if (!granted && autoRequestPermission) {
            launchTrampoline(app, MODE_PERMISSION)
        }
    }

    /**
     * Clean exit (X / Done / open / collapse): terminal CLOSED
     * first so the HUD blanks and the camera preview unmounts
     * immediately (exit ghost included), camera FGS off, and
     * both the scanner card and any legacy toolbox card under
     * it leave — never a minimised stuck pill.
     */
    fun close() {
        if (_state.value.phase == ScannerPhase.CLOSED) return
        _state.value = ScannerState(
            mode = _state.value.mode, phase = ScannerPhase.CLOSED)
        syncCameraFgs()
        IslandState.removeCardNow(CARD_ID)
        IslandState.removeCardNow("toolbox")
        if (IslandState.state.value.sheet == CardType.TOOLBOX) {
            IslandState.setSheet(null)
        }
        if (IslandState.state.value.cards.isEmpty()) {
            IslandState.setExpanded(false)
        }
        OverlayController.refreshVisibility()
    }

    // Mount token: only the latest ScannerCard composition may
    // trigger exit cleanup, so an exit ghost disposing after a
    // reopen can never close the fresh scanner.
    private var mountSeq = 0
    private var activeMount = 0

    fun onCardMounted(): Int {
        activeMount = ++mountSeq
        return activeMount
    }

    /** ScannerCard left composition (swipe ✕ / collapse / gate). */
    fun onCardDisposed(token: Int) {
        if (token != activeMount) return
        activeMount = 0
        val cardPresent = IslandState.state.value.cards
            .any { it.id == CARD_ID }
        when (ScannerLogic.disposeAction(
            cardPresent, _state.value.phase)) {
            ScannerLogic.DisposeAction.NONE -> Unit
            ScannerLogic.DisposeAction.CLEAN_EXIT -> close()
            ScannerLogic.DisposeAction.CLEANUP_ONLY -> {
                // Swipe-dismiss removed the card directly:
                // reset + camera FGS off, stack untouched.
                _state.value = ScannerState(
                    mode = _state.value.mode,
                    phase = ScannerPhase.CLOSED)
                syncCameraFgs()
                IslandState.removeCardNow("toolbox")
                OverlayController.refreshVisibility()
            }
        }
    }

    private fun publish(replaceToolbox: Boolean = false) {
        val s = _state.value
        if (s.phase == ScannerPhase.CLOSED) return
        val card = CardData(
            type = CardType.SCANNER,
            id = CARD_ID,
            title = if (s.mode == ScannerMode.QR) "Scan Code"
                else "Scan Document",
            accent = Color(0xFF64D2FF),
            extra = mapOf(
                "phase" to s.phase.name,
                "mode" to s.mode.name,
                "pillText" to if (s.mode == ScannerMode.QR)
                    "Scan" else "Doc",
                // v4.2.49: UPI result is a tall preview card,
                // not the 178dp result strip (height stamp).
                "upi" to (s.phase == ScannerPhase.RESULT &&
                    UpiLogic.parse(s.value) != null).toString(),
                // Parsed result card height (contact/event
                // cards are taller than the old strip).
                "resultH" to if (
                    s.phase == ScannerPhase.RESULT
                ) ScannerLogic.resultHeight(s.value).toString()
                else ""
            ),
            isOngoing = true
        )
        if (replaceToolbox) {
            // One emission: toolbox out, scanner in, expanded,
            // sheet cleared — morphs, never stacks.
            IslandState.replaceToolboxWith(card)
        } else {
            IslandState.upsertCard(card)
            IslandState.bringToTopId(CARD_ID)
            IslandState.setExpanded(true)
        }
        OverlayController.refreshVisibility()
    }

    private fun update(transform: (ScannerState) -> ScannerState) {
        main.post {
            // Late callbacks (permission / Google scan / save)
            // must never resurrect a scanner the user closed.
            if (_state.value.phase == ScannerPhase.CLOSED) {
                return@post
            }
            _state.value = transform(_state.value)
            publish()
            syncCameraFgs()
        }
    }

    // -- trampoline callbacks --------------------------------------

    fun onPermissionResult(granted: Boolean) {
        if (granted) {
            update {
                it.copy(phase = if (it.mode == ScannerMode.QR)
                    ScannerPhase.SCANNING else ScannerPhase.DOC_CAPTURE)
            }
        } else {
            update { it.copy(phase = ScannerPhase.DENIED) }
        }
    }

    fun requestPermissionAgain(context: Context) {
        update { it.copy(phase = ScannerPhase.NEED_PERMISSION) }
        launchTrampoline(context.applicationContext, MODE_PERMISSION)
    }

    fun openGoogleDocScanner(context: Context) {
        launchTrampoline(context.applicationContext, MODE_GMS_DOC)
    }

    /**
     * Scan from a gallery photo: the HUD closes first so
     * the system photo picker is never under the overlay
     * (its outside-tap layer would eat picker taps), the
     * trampoline decodes the picked image, and the same
     * smart result card comes back. No camera permission
     * needed for this route.
     */
    fun openGallery(context: Context) {
        val app = context.applicationContext
        appContext = app
        val launched = BalLaunch.startActivity(
            app,
            Intent(app, ScannerTrampolineActivity::class.java)
                .putExtra(EXTRA_MODE, MODE_GALLERY))
        if (launched) close()
        else toast(context, "Could not open photos")
    }

    /** Decoded gallery code -> same smart action card. */
    fun onGalleryResult(context: Context, value: String) {
        val app = context.applicationContext
        appContext = app
        FlashlightSource.extinguish("scanner")
        _state.value = ScannerState(
            mode = ScannerMode.QR,
            phase = ScannerPhase.RESULT, value = value)
        publish(replaceToolbox = true)
        syncCameraFgs()
        Actions.haptic(app)
    }

    /** Picker cancelled / no code in photo: scanner back. */
    fun onGalleryMiss(context: Context, message: String) {
        open(
            context, ScannerMode.QR, message = message,
            autoRequestPermission = false)
    }

    fun onGoogleDocFailed(message: String) {
        // Honest fallback: back to the built-in HUD capture.
        update {
            it.copy(
                phase = ScannerPhase.DOC_CAPTURE,
                message = message
            )
        }
    }

    fun onGoogleDocResult(context: Context, result: GmsDocumentScanningResult) {
        val app = context.applicationContext
        val pageUris = result.pages?.map { it.imageUri } ?: emptyList()
        val pdfUri = result.pdf?.uri
        if (pageUris.isEmpty() && pdfUri == null) {
            onGoogleDocFailed("Google scanner returned nothing.")
            return
        }
        update {
            it.copy(
                phase = ScannerPhase.SAVING, message = "",
                savedToPins = false)
        }
        scope.launch {
            val saved = withContext(Dispatchers.IO) {
                val out = mutableListOf<Uri>()
                pageUris.forEachIndexed { i, uri ->
                    copyToDocuments(app, uri,
                        ScannerLogic.scanFileName(
                            "Scan${if (pageUris.size > 1) "_${i + 1}" else ""}",
                            "jpg"), "image/jpeg")?.let { out += it }
                    // No extra Gallery copy: one JPG per
                    // page + one PDF max (no duplicates).
                }
                if (pdfUri != null) {
                    copyToDocuments(app, pdfUri,
                        ScannerLogic.scanFileName("Scan", "pdf"),
                        "application/pdf")?.let { out += it }
                }
                out
            }
            // Index the new copies now so Storage shows
            // them instantly on open (background refresh).
            if (saved.isNotEmpty()) {
                ToolboxHub.noteScansChanged(app)
            }
            val preview = withContext(Dispatchers.IO) {
                pageUris.firstOrNull()?.let { decodeDownsampled(app, it, 720) }
            }
            update {
                it.copy(
                    phase = ScannerPhase.SAVED,
                    captured = preview,
                    savedUris = saved,
                    pageCount = max(1, pageUris.size),
                    savedLabel = if (saved.isEmpty())
                        "Scanned, but saving failed."
                    else "Saved to Documents"
                )
            }
        }
    }

    private fun launchTrampoline(context: Context, mode: String) {
        if (!BalLaunch.startActivity(
                context,
                Intent(context, ScannerTrampolineActivity::class.java)
                    .putExtra(EXTRA_MODE, mode)
            )
        ) {
            update {
                it.copy(
                    phase = ScannerPhase.ERROR,
                    message = "Could not open the permission screen."
                )
            }
        }
    }

    // -- QR result ---------------------------------------------------

    fun onQrResult(context: Context, value: String) {
        if (_state.value.phase != ScannerPhase.SCANNING) return
        val app = context.applicationContext
        update {
            it.copy(
                phase = ScannerPhase.RESULT, value = value,
                savedToPins = false)
        }
        main.post { Actions.haptic(app) }
    }

    fun scanAgain(context: Context) {
        val granted = ContextCompat.checkSelfPermission(
            context, Manifest.permission.CAMERA) ==
            PackageManager.PERMISSION_GRANTED
        if (granted) {
            update {
                it.copy(
                    phase = ScannerPhase.SCANNING, value = "",
                    message = "", savedToPins = false)
            }
        } else {
            update {
                it.copy(
                    phase = ScannerPhase.NEED_PERMISSION,
                    value = "", savedToPins = false)
            }
            launchTrampoline(
                context.applicationContext, MODE_PERMISSION)
        }
    }

    fun onCameraError(message: String) = update {
        if (it.phase == ScannerPhase.SCANNING ||
            it.phase == ScannerPhase.DOC_CAPTURE) {
            it.copy(phase = ScannerPhase.ERROR, message = message)
        } else it
    }

    // -- document flow ----------------------------------------------

    fun onDocCaptured(bitmap: Bitmap) {
        scope.launch {
            val corners = withContext(Dispatchers.Default) {
                detectCorners(bitmap)
            }
            update {
                it.copy(
                    phase = ScannerPhase.DOC_REVIEW,
                    captured = bitmap,
                    corners = corners,
                    message = ""
                )
            }
        }
    }

    fun setCorners(corners: List<Offset>) {
        // Local-only update: no card republish per drag frame.
        _state.value = _state.value.copy(corners = corners)
    }

    fun setEnhance(on: Boolean) {
        _state.value = _state.value.copy(enhance = on)
    }

    fun retakeDoc() = update {
        it.copy(
            phase = ScannerPhase.DOC_CAPTURE, captured = null,
            message = "", savedToPins = false)
    }

    fun saveDoc(context: Context) {
        val s = _state.value
        val src = s.captured ?: return
        val app = context.applicationContext
        update {
            it.copy(
                phase = ScannerPhase.SAVING, savedToPins = false)
        }
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val warped = warpBitmap(src, s.corners)
                    val final = if (s.enhance) enhanceBitmap(warped)
                        else warped
                    val uris = mutableListOf<Uri>()
                    // One JPG (Gallery) + one PDF
                    // (Documents) max — a second JPG copy
                    // showed as a duplicate Photo row.
                    saveBitmapToGallery(app, final,
                        ScannerLogic.scanFileName("Scan", "jpg"))
                        ?.let { uris += it }
                    savePdfToDocuments(app, final,
                        ScannerLogic.scanFileName("Scan", "pdf"))
                        ?.let { uris += it }
                    final to uris
                }
            }
            result.onSuccess { (final, uris) ->
                if (uris.isNotEmpty()) {
                    ToolboxHub.noteScansChanged(app)
                }
                update {
                    it.copy(
                        phase = ScannerPhase.SAVED,
                        captured = final,
                        savedUris = uris,
                        pageCount = 1,
                        savedLabel = if (uris.isEmpty())
                            "Saving failed." else "Saved to Documents"
                    )
                }
            }.onFailure {
                update {
                    it.copy(
                        phase = ScannerPhase.DOC_REVIEW,
                        message = "Saving failed. Try again."
                    )
                }
            }
        }
    }

    // -- actions ------------------------------------------------------

    /**
     * Primary action for the parsed payload: add contact,
     * join Wi-Fi, compose mail/SMS, dial, maps, add event,
     * open link. Success closes the scanner; failure is an
     * important popup and the scanner stays for Copy/Again.
     * Wi-Fi fallback (old Android / WEP / enterprise) copies
     * the password first, then opens Wi-Fi settings.
     */
    fun openValue(context: Context) {
        val payload = QrPayloadLogic.parse(_state.value.value)
        val intent = QrPayloadIntents.intentFor(payload)
        if (intent == null) {
            if (payload.primaryLabel
                    ?.startsWith("Copy") == true
            ) {
                copyTextQuiet(context, payload.copyText)
                toast(context, "Copied", important = false)
            } else {
                toast(context, "No app can open this")
            }
            return
        }
        QrPayloadIntents.copyFirstText(payload)?.let { pass ->
            copyTextQuiet(context, pass)
        }
        if (BalLaunch.startActivity(context, intent)) {
            close()
        } else {
            toast(context, "No app can open this")
        }
    }

    private fun copyTextQuiet(context: Context, text: String) {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE)
            as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("scan", text))
    }

    fun copyValue(context: Context) {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE)
            as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText(
            "scan",
            QrPayloadLogic.parse(_state.value.value).copyText))
        toast(context, "Copied", important = false)
    }

    /**
     * v4.2.49 scan-and-pay: hand the scanned payment to the
     * chosen UPI app (amount page directly, no re-scan).
     * Success closes the scanner like [openValue]; failure
     * is an important popup, scanner stays for another try.
     */
    fun openUpiApp(context: Context, app: UpiApp) {
        val preview = UpiLogic.parse(_state.value.value)
            ?: return
        if (UpiIntents.openInApp(context, preview, app)) {
            close()
        } else {
            toast(context, "Could not open ${app.label}")
        }
    }

    /** Generic UPI hand-off (system chooser) fallback. */
    fun openUpiGeneric(context: Context) {
        val preview = UpiLogic.parse(_state.value.value)
            ?: return
        val intent = UpiIntents.chooserIntent(preview)
        if (intent != null &&
            BalLaunch.startActivity(context, intent)
        ) {
            close()
        } else {
            toast(context, "No UPI app found")
        }
    }

    fun copyText(context: Context, text: String) {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE)
            as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("scan", text))
        toast(context, "Copied", important = false)
    }

    /**
     * Direct Save: result text/link goes straight into pin
     * history (Toolbox -> Pin note), no pinned pill forced on
     * the island and nothing to remove afterwards. The raw
     * value is saved so links stay usable.
     */
    fun saveValue(context: Context) {
        val s = _state.value
        if (s.savedToPins) return
        val saveText = QrPayloadLogic.parse(s.value).saveText
        if (ScannerLogic.savedNoteText(saveText) == null) return
        Prefs.pinHistory = ScannerLogic.historyWithSaved(
            Prefs.pinHistory, saveText)
        update { it.copy(savedToPins = true) }
        Actions.haptic(context)
    }

    /** Direct Save for a document: pin-history reference note. */
    fun saveDocReference(context: Context) {
        val s = _state.value
        if (s.savedToPins || s.savedUris.isEmpty()) return
        val pdf = s.savedUris.firstOrNull {
            context.contentResolver.getType(it) == "application/pdf"
        }
        val text = ScannerLogic.docReferenceText(
            (pdf ?: s.savedUris.first()).toString(), s.pageCount)
            ?: return
        Prefs.pinHistory = ScannerLogic.historyWithSaved(
            Prefs.pinHistory, text)
        update { it.copy(savedToPins = true) }
        Actions.haptic(context)
    }

    fun shareSaved(context: Context) {
        val uris = _state.value.savedUris
        if (uris.isEmpty()) { toast(context, "Nothing to share"); return }
        // Prefer the PDF for documents, else first image.
        val pdf = uris.firstOrNull {
            context.contentResolver.getType(it) == "application/pdf"
        }
        val target = pdf ?: uris.first()
        val type = context.contentResolver.getType(target) ?: "*/*"
        try {
            val send = Intent(Intent.ACTION_SEND).apply {
                this.type = type
                putExtra(Intent.EXTRA_STREAM, target)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            if (!BalLaunch.startActivity(
                    context,
                    Intent.createChooser(send, "Share scan"))
            ) toast(context, "No app can share this")
        } catch (e: Exception) {
            toast(context, "No app can share this")
        }
    }

    fun openAppSettings(context: Context) {
        BalLaunch.startActivity(
            context,
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
                .setData(Uri.parse("package:${context.packageName}")))
    }

    /** Failures are important: readable popup with X.
     *  Only trivial confirmations (Copied) stay a toast. */
    private fun toast(
        context: Context, text: String,
        important: Boolean = true
    ) {
        main.post {
            if (important) {
                ImportantPopupHub.show(
                    context,
                    "scanner_" + text.lowercase()
                        .replace(Regex("[^a-z0-9]+"), "_"),
                    text, "Try again.")
            } else {
                Toast.makeText(
                    context, text, Toast.LENGTH_SHORT).show()
            }
        }
    }

    const val EXTRA_MODE = "scanner_mode"
    const val MODE_PERMISSION = "permission"
    const val MODE_GMS_DOC = "gms_doc"
    const val MODE_GALLERY = "gallery"
}

// ------------------------------------------------------------------
// Transparent trampoline: permission + optional Google doc scanner.
// No UI of its own; always returns to the HUD card.
// ------------------------------------------------------------------

class ScannerTrampolineActivity : ComponentActivity() {

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        ScannerHub.onPermissionResult(granted)
        finish()
    }

    private val gmsDocLauncher = registerForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val scan = GmsDocumentScanningResult
                .fromActivityResultIntent(result.data)
            if (scan != null) {
                ScannerHub.onGoogleDocResult(this, scan)
            } else {
                ScannerHub.onGoogleDocFailed(
                    "Google scanner returned nothing.")
            }
        } else {
            // User backed out: return to HUD capture quietly.
            ScannerHub.onGoogleDocFailed("")
        }
        finish()
    }

    // Gallery scan: system photo picker (no permission),
    // decode on-device, same smart card as a camera scan.
    private val galleryLauncher = registerForActivityResult(
        ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri == null) {
            ScannerHub.onGalleryMiss(this, "")
            finish()
        } else {
            decodeGalleryImage(uri)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        when (intent.getStringExtra(ScannerHub.EXTRA_MODE)) {
            ScannerHub.MODE_GMS_DOC -> startGoogleDocScanner()
            ScannerHub.MODE_GALLERY -> galleryLauncher.launch(
                androidx.activity.result.PickVisualMediaRequest(
                    ActivityResultContracts.PickVisualMedia
                        .ImageOnly))
            else -> permissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    /**
     * ML Kit all-formats decode of a picked photo. Tries
     * the file (EXIF-aware), then a downsampled bitmap,
     * then inverted (dark-mode screenshots) before giving
     * up honestly. Largest code wins when several appear.
     */
    private fun decodeGalleryImage(uri: Uri) {
        val client = try {
            BarcodeScanning.getClient(
                com.google.mlkit.vision.barcode
                    .BarcodeScannerOptions.Builder()
                    .setBarcodeFormats(Barcode.FORMAT_ALL_FORMATS)
                    .build())
        } catch (e: Throwable) {
            ScannerHub.onGalleryMiss(
                this, "Scanner unavailable on this phone.")
            finish()
            return
        }
        fun done(value: String?) {
            try { client.close() } catch (e: Exception) { }
            if (value != null) {
                ScannerHub.onGalleryResult(this, value)
            } else {
                ScannerHub.onGalleryMiss(
                    this, "No code found in that photo.")
            }
            finish()
        }
        fun attempt(image: InputImage?, next: () -> Unit) {
            if (image == null) { next(); return }
            client.process(image)
                .addOnSuccessListener { codes ->
                    val picked = ScannerLogic.pickGalleryCode(
                        codes.map { code ->
                            (code.rawValue ?: "") to
                                (code.boundingBox?.let {
                                    it.width() * it.height()
                                } ?: 0)
                        })
                    if (picked != null) done(picked) else next()
                }
                .addOnFailureListener { next() }
        }
        val fromFile = try {
            InputImage.fromFilePath(this, uri)
        } catch (e: Exception) { null }
        attempt(fromFile) {
            val bitmap = decodeDownsampled(this, uri, 2400)
            attempt(bitmap?.let {
                InputImage.fromBitmap(it, 0)
            }) {
                val inverted = bitmap?.let { invertBitmap(it) }
                attempt(inverted?.let {
                    InputImage.fromBitmap(it, 0)
                }) { done(null) }
            }
        }
    }

    private fun invertBitmap(src: Bitmap): Bitmap? = try {
        val out = Bitmap.createBitmap(
            src.width, src.height,
            src.config ?: Bitmap.Config.ARGB_8888)
        val paint = Paint().apply {
            colorFilter = ColorMatrixColorFilter(
                ColorMatrix(floatArrayOf(
                    -1f, 0f, 0f, 0f, 255f,
                    0f, -1f, 0f, 0f, 255f,
                    0f, 0f, -1f, 0f, 255f,
                    0f, 0f, 0f, 1f, 0f)))
        }
        Canvas(out).drawBitmap(src, 0f, 0f, paint)
        out
    } catch (e: Exception) { null }

    private fun startGoogleDocScanner() {
        val options = GmsDocumentScannerOptions.Builder()
            .setGalleryImportAllowed(true)
            .setPageLimit(10)
            .setResultFormats(
                GmsDocumentScannerOptions.RESULT_FORMAT_JPEG,
                GmsDocumentScannerOptions.RESULT_FORMAT_PDF
            )
            .setScannerMode(GmsDocumentScannerOptions.SCANNER_MODE_FULL)
            .build()
        try {
            GmsDocumentScanning.getClient(options)
                .getStartScanIntent(this)
                .addOnSuccessListener { sender ->
                    gmsDocLauncher.launch(
                        androidx.activity.result.IntentSenderRequest
                            .Builder(sender).build())
                }
                .addOnFailureListener {
                    // No Play services / module not downloaded yet
                    // (first use needs a connection): HUD fallback.
                    ScannerHub.onGoogleDocFailed(
                        "Google scanner unavailable. " +
                            "Using built-in scanner.")
                    finish()
                }
        } catch (e: Exception) {
            ScannerHub.onGoogleDocFailed(
                "Google scanner unavailable. Using built-in scanner.")
            finish()
        }
    }
}

// ------------------------------------------------------------------
// Image processing + storage (all on-device)
// ------------------------------------------------------------------

private fun detectCorners(bitmap: Bitmap): List<Offset> {
    val w = 160
    val h = max(8, (160f * bitmap.height / bitmap.width).roundToInt())
    val small = Bitmap.createScaledBitmap(bitmap, w, h, true)
    val px = IntArray(w * h)
    small.getPixels(px, 0, w, 0, 0, w, h)
    if (small !== bitmap) small.recycle()
    val gray = IntArray(w * h) { i ->
        val c = px[i]
        ((c shr 16 and 0xFF) * 299 + (c shr 8 and 0xFF) * 587 +
            (c and 0xFF) * 114) / 1000
    }
    return ScannerLogic.detectCorners(gray, w, h)
}

/** Perspective-warp the corner quad to a rectangle (bilinear). */
private fun warpBitmap(src: Bitmap, cornersNorm: List<Offset>): Bitmap {
    val cornersPx = cornersNorm.map {
        Offset(it.x * src.width, it.y * src.height)
    }
    val (outW, outH) = ScannerLogic.warpSize(cornersPx)
    val dst = listOf(
        Offset(0f, 0f), Offset(outW.toFloat(), 0f),
        Offset(outW.toFloat(), outH.toFloat()), Offset(0f, outH.toFloat())
    )
    // Inverse map: output pixel -> source pixel.
    val h = ScannerLogic.homography(dst, cornersPx)
        ?: return src
    val srcPx = IntArray(src.width * src.height)
    src.getPixels(srcPx, 0, src.width, 0, 0, src.width, src.height)
    val outPx = IntArray(outW * outH)
    for (y in 0 until outH) {
        for (x in 0 until outW) {
            val p = ScannerLogic.mapPoint(h, Offset(x.toFloat(), y.toFloat()))
            outPx[y * outW + x] = bilinear(srcPx, src.width, src.height, p)
        }
    }
    return Bitmap.createBitmap(outPx, outW, outH, Bitmap.Config.ARGB_8888)
}

private fun bilinear(px: IntArray, w: Int, h: Int, p: Offset): Int {
    val x = p.x.coerceIn(0f, (w - 1).toFloat())
    val y = p.y.coerceIn(0f, (h - 1).toFloat())
    val x0 = x.toInt(); val y0 = y.toInt()
    val x1 = min(w - 1, x0 + 1); val y1 = min(h - 1, y0 + 1)
    val fx = x - x0; val fy = y - y0
    fun channel(c: Int, shift: Int) = (c shr shift) and 0xFF
    var result = 0xFF shl 24
    for (shift in intArrayOf(16, 8, 0)) {
        val top = channel(px[y0 * w + x0], shift) * (1 - fx) +
            channel(px[y0 * w + x1], shift) * fx
        val bottom = channel(px[y1 * w + x0], shift) * (1 - fx) +
            channel(px[y1 * w + x1], shift) * fx
        val v = (top * (1 - fy) + bottom * fy).roundToInt()
            .coerceIn(0, 255)
        result = result or (v shl shift)
    }
    return result
}

/** Document enhance: contrast/brightness lift, colours kept. */
private fun enhanceBitmap(src: Bitmap): Bitmap {
    val out = Bitmap.createBitmap(src.width, src.height, src.config
        ?: Bitmap.Config.ARGB_8888)
    val paint = Paint().apply {
        colorFilter = ColorMatrixColorFilter(
            ColorMatrix(floatArrayOf(
                1.28f, 0f, 0f, 0f, -28f,
                0f, 1.28f, 0f, 0f, -28f,
                0f, 0f, 1.28f, 0f, -28f,
                0f, 0f, 0f, 1f, 0f
            )))
    }
    Canvas(out).drawBitmap(src, 0f, 0f, paint)
    return out
}

private fun decodeDownsampled(
    context: Context, uri: Uri, maxDim: Int
): Bitmap? = try {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    context.contentResolver.openInputStream(uri)?.use {
        BitmapFactory.decodeStream(it, null, bounds)
    }
    var sample = 1
    while (max(bounds.outWidth, bounds.outHeight) / sample > maxDim) {
        sample *= 2
    }
    val opts = BitmapFactory.Options().apply { inSampleSize = sample }
    context.contentResolver.openInputStream(uri)?.use {
        BitmapFactory.decodeStream(it, null, opts)
    }
} catch (e: Exception) { null }

private fun saveBitmapToGallery(
    context: Context, bitmap: Bitmap, name: String
): Uri? {
    if (Build.VERSION.SDK_INT < 29) return null // needs storage perm
    return try {
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, name)
            put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
            put(MediaStore.Images.Media.RELATIVE_PATH,
                Environment.DIRECTORY_PICTURES + "/Mohnish Island")
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }
        val uri = context.contentResolver.insert(
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
            ?: return null
        context.contentResolver.openOutputStream(uri)?.use { out ->
            bitmap.compress(Bitmap.CompressFormat.JPEG, 92, out)
        }
        values.clear()
        values.put(MediaStore.Images.Media.IS_PENDING, 0)
        context.contentResolver.update(uri, values, null, null)
        uri
    } catch (e: Exception) { null }
}

private fun saveBitmapToDocuments(
    context: Context, bitmap: Bitmap, name: String
): Uri? = saveToDocuments(context, name, "image/jpeg") { out ->
    bitmap.compress(Bitmap.CompressFormat.JPEG, 92, out)
}

private fun savePdfToDocuments(
    context: Context, bitmap: Bitmap, name: String
): Uri? = saveToDocuments(context, name, "application/pdf") { out ->
    val doc = PdfDocument()
    val page = doc.startPage(
        PdfDocument.PageInfo.Builder(bitmap.width, bitmap.height, 1)
            .create())
    page.canvas.drawBitmap(bitmap, 0f, 0f, null)
    doc.finishPage(page)
    doc.writeTo(out)
    doc.close()
}

private fun copyToDocuments(
    context: Context, from: Uri, name: String, mime: String
): Uri? = saveToDocuments(context, name, mime) { out ->
    context.contentResolver.openInputStream(from)?.use { it.copyTo(out) }
}

private fun copyToGallery(
    context: Context, from: Uri, name: String
): Uri? {
    val bmp = decodeDownsampled(context, from, 4096) ?: return null
    return saveBitmapToGallery(context, bmp, name)
}

private fun saveToDocuments(
    context: Context, name: String, mime: String,
    write: (java.io.OutputStream) -> Unit
): Uri? {
    if (Build.VERSION.SDK_INT >= 29) {
        return try {
            val values = ContentValues().apply {
                put(MediaStore.Files.FileColumns.DISPLAY_NAME, name)
                put(MediaStore.Files.FileColumns.MIME_TYPE, mime)
                put(MediaStore.Files.FileColumns.RELATIVE_PATH,
                    Environment.DIRECTORY_DOCUMENTS + "/Mohnish Island")
                put(MediaStore.Files.FileColumns.IS_PENDING, 1)
            }
            val uri = context.contentResolver.insert(
                MediaStore.Files.getContentUri("external"), values)
                ?: return null
            context.contentResolver.openOutputStream(uri)?.use(write)
            values.clear()
            values.put(MediaStore.Files.FileColumns.IS_PENDING, 0)
            context.contentResolver.update(uri, values, null, null)
            uri
        } catch (e: Exception) { null }
    }
    // API 28: app-specific Documents + FileProvider (shareable,
    // no storage permission). Honestly not the public folder.
    return try {
        val dir = File(
            context.getExternalFilesDir(Environment.DIRECTORY_DOCUMENTS),
            "Mohnish Island").apply { mkdirs() }
        val file = File(dir, name)
        FileOutputStream(file).use(write)
        FileProvider.getUriForFile(
            context, "${context.packageName}.scannerfiles", file)
    } catch (e: Exception) { null }
}

// ------------------------------------------------------------------
// HUD card UI
// ------------------------------------------------------------------

private val ScanAccent = Color(0xFF64D2FF)
private val ScanGreen = Color(0xFF22E570)

private fun scanText(
    size: Float,
    weight: FontWeight = FontWeight.SemiBold,
    color: Color = Color.White
) = androidx.compose.ui.text.TextStyle(
    fontFamily = IslandFont,
    fontSize = size.sp,
    fontWeight = weight,
    color = color
)

@Composable
fun ScannerCard(card: CardData, condensed: Boolean) {
    val state by ScannerHub.state.collectAsState()
    val context = LocalContext.current
    // Leaving composition = swipe ✕ / collapse / gate-hide:
    // ScannerHub turns it into a clean exit (never a stuck
    // compact pill, camera FGS always released).
    DisposableEffect(Unit) {
        val token = ScannerHub.onCardMounted()
        onDispose {
            ToolboxCloseGuard.clearContext()
            ScannerHub.onCardDisposed(token)
        }
    }
    // Unsaved scanner context (v4.2.41 close guard).
    androidx.compose.runtime.SideEffect {
        val unsaved = when (state.phase) {
            ScannerPhase.RESULT -> !state.savedToPins &&
                state.value.isNotBlank()
            ScannerPhase.DOC_REVIEW -> state.captured != null
            ScannerPhase.SAVED -> !state.savedToPins &&
                state.savedUris.isNotEmpty()
            else -> false
        }
        ToolboxCloseGuard.context =
            ToolboxCloseGuard.Context(
                if (state.phase == ScannerPhase.DOC_REVIEW)
                    "Save document?" else "Save scan?",
                unsaved
            ) {
                when (state.phase) {
                    ScannerPhase.RESULT -> {
                        ScannerHub.saveValue(context); true
                    }
                    ScannerPhase.DOC_REVIEW -> {
                        ScannerHub.saveDoc(context); true
                    }
                    ScannerPhase.SAVED -> {
                        ScannerHub.saveDocReference(context); true
                    }
                    else -> false
                }
            }
    }
    // Height from the card stamp, not live state: the stack's
    // exit ghost keeps its size while CLOSED blanks the HUD.
    val heightDp = if (card.extra["upi"] == "true") 460
        else card.extra["resultH"]?.toIntOrNull()?.takeIf {
            (card.extra["phase"] ?: state.phase.name) ==
                ScannerPhase.RESULT.name
        } ?: ScannerLogic.heightForPhase(
            card.extra["phase"] ?: state.phase.name)
    if (state.phase == ScannerPhase.CLOSED) {
        Box(
            Modifier.fillMaxWidth().height(heightDp.dp)
                .clip(RoundedCornerShape(28.dp))
                .background(Color.Black)
        )
        return
    }
    Box(
        Modifier.fillMaxWidth()
            .height(heightDp.dp)
            .clip(RoundedCornerShape(28.dp))
            .background(Color.Black)
    ) {
        val motionReduced = rememberMotionReduced()
        AnimatedContent(
            targetState = state.phase,
            transitionSpec = {
                MotionUi.panelEnter(motionReduced) togetherWith
                    MotionUi.panelExit(motionReduced)
            },
            label = "scannerPhase"
        ) { phase ->
            when (phase) {
                ScannerPhase.SCANNING, ScannerPhase.DOC_CAPTURE ->
                    ScannerCaptureUi(state)
                ScannerPhase.RESULT -> ScannerResultUi(state)
                ScannerPhase.DOC_REVIEW -> ScannerReviewUi(state)
                ScannerPhase.SAVED -> ScannerSavedUi(state)
                ScannerPhase.SAVING -> ScannerSavingUi(state)
                ScannerPhase.NEED_PERMISSION -> ScannerMessageUi(
                    title = "Camera permission",
                    body = "Allow camera to scan. " +
                        "Scanning stays on this phone.",
                    primary = null,
                    onPrimary = {}
                )
                ScannerPhase.DENIED -> ScannerMessageUi(
                    title = "Camera permission needed",
                    body = "Scanning happens on this phone only. " +
                        "Nothing is uploaded.",
                    primary = "Allow",
                    onPrimary = {
                        ScannerHub.requestPermissionAgain(context)
                    },
                    secondary = "Settings",
                    onSecondary = { ScannerHub.openAppSettings(context) }
                )
                ScannerPhase.CLOSED -> Box(Modifier.fillMaxSize())
                ScannerPhase.ERROR -> ScannerMessageUi(
                    title = "Scanner unavailable",
                    body = state.message.ifBlank {
                        "Something went wrong. Try again."
                    },
                    primary = "Retry",
                    onPrimary = {
                        if (state.mode == ScannerMode.QR) {
                            ScannerHub.openQr(context)
                        } else ScannerHub.openDoc(context)
                    }
                )
            }
        }
        ToolboxCloseConfirmPopup()
    }
}

@Composable
private fun ScannerHeader(
    state: ScannerState,
    torchOn: Boolean = false,
    showTorch: Boolean = false,
    onTorch: () -> Unit = {}
) {
    Row(
        Modifier.fillMaxWidth().height(48.dp)
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        GlyphIcon(
            if (state.mode == ScannerMode.QR) Glyph.QR else Glyph.DOC,
            ScanAccent, 20.dp
        )
        Spacer(Modifier.width(8.dp))
        Text(
            if (state.mode == ScannerMode.QR) "Scan Code"
            else "Scan Document",
            style = scanText(15f, FontWeight.Bold)
        )
        Spacer(Modifier.weight(1f))
        if (showTorch) {
            val torchBg by animateColorAsState(
                if (torchOn) ScanAccent.copy(alpha = 0.25f)
                else Color.White.copy(alpha = 0.10f),
                IslandMotion.glide(), label = "torchBg"
            )
            val torchTint by animateColorAsState(
                if (torchOn) ScanAccent else Color.White,
                IslandMotion.glide(), label = "torchTint"
            )
            Box(
                Modifier.size(36.dp).clip(CircleShape)
                    .background(torchBg)
                    .motionClickable(0.88f) { onTorch() },
                contentAlignment = Alignment.Center
            ) {
                GlyphIcon(Glyph.TORCH, torchTint, 18.dp)
            }
            Spacer(Modifier.width(8.dp))
        }
        Box(
            Modifier.size(36.dp).clip(CircleShape)
                .background(Color.White.copy(alpha = 0.10f))
                .motionClickable(0.88f) {
                    ToolboxCloseGuard.requestClose {
                        ScannerHub.close() }
                },
            contentAlignment = Alignment.Center
        ) { GlyphIcon(Glyph.CLOSE, Color.White, 16.dp) }
    }
}

@Composable
private fun ScannerCaptureUi(state: ScannerState) {
    val context = LocalContext.current
    var torchOn by remember { mutableStateOf(false) }
    var capture by remember { mutableStateOf<ImageCapture?>(null) }
    var flash by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize()) {
        ScannerHeader(state, torchOn, showTorch = true) {
            torchOn = !torchOn
        }
        Box(
            Modifier.fillMaxWidth().weight(1f)
                .padding(horizontal = 12.dp)
                .clip(RoundedCornerShape(22.dp))
                .background(Color(0xFF0A0E14))
        ) {
            ScannerCameraPreview(
                mode = state.mode,
                torchOn = torchOn,
                onCaptureReady = { capture = it },
                modifier = Modifier.fillMaxSize()
            )
            ScannerBrackets(
                docMode = state.mode == ScannerMode.DOC,
                modifier = Modifier.fillMaxSize()
            )
            if (flash) {
                Box(Modifier.fillMaxSize().background(Color.White))
                LaunchedEffect(Unit) {
                    kotlinx.coroutines.delay(90)
                    flash = false
                }
            }
            if (state.message.isNotBlank()) {
                Text(
                    state.message,
                    style = scanText(12f, FontWeight.Medium),
                    modifier = Modifier.align(Alignment.BottomCenter)
                        .motionEnter(riseDp = 6f)
                        .padding(10.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(Color.Black.copy(alpha = 0.65f))
                        .padding(horizontal = 10.dp, vertical = 6.dp)
                )
            }
        }
        Box(
            Modifier.fillMaxWidth().height(64.dp)
                .padding(horizontal = 16.dp),
            contentAlignment = Alignment.Center
        ) {
            if (state.mode == ScannerMode.QR) {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        Modifier.clip(RoundedCornerShape(20.dp))
                            .background(
                                Color.White.copy(alpha = 0.12f))
                            .motionClickable(0.94f) {
                                ScannerHub.openGallery(context)
                            }
                            .padding(
                                horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment =
                            Alignment.CenterVertically
                    ) {
                        GlyphIcon(
                            Glyph.IMAGE, ScanAccent, 17.dp)
                        Spacer(Modifier.width(7.dp))
                        Text(
                            "Gallery",
                            style = scanText(
                                13.5f, FontWeight.Bold))
                    }
                    Text(
                        "Point at a code",
                        style = scanText(
                            13f, FontWeight.Medium,
                            Color.White.copy(alpha = 0.65f)),
                        modifier = Modifier.weight(1f),
                        textAlign = androidx.compose.ui.text
                            .style.TextAlign.Center
                    )
                    Spacer(Modifier.width(96.dp))
                }
            } else {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Spacer(Modifier.weight(1f))
                    // Shutter
                    Box(
                        Modifier.size(54.dp).clip(CircleShape)
                            .background(Color.White)
                            .motionClickable(0.90f) {
                                val cap = capture
                                if (cap != null) {
                                    flash = true
                                    takeDocPhoto(context, cap)
                                }
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Box(
                            Modifier.size(44.dp).clip(CircleShape)
                                .background(Color.Black)
                        )
                        Box(
                            Modifier.size(38.dp).clip(CircleShape)
                                .background(Color.White)
                        )
                    }
                    Box(
                        Modifier.weight(1f),
                        contentAlignment = Alignment.CenterEnd
                    ) {
                        Text(
                            "Google scan",
                            style = scanText(13f, FontWeight.SemiBold,
                                ScanAccent),
                            modifier = Modifier
                                .clip(RoundedCornerShape(14.dp))
                                .motionClickable(0.94f) {
                                    ScannerHub
                                        .openGoogleDocScanner(context)
                                }
                                .padding(
                                    horizontal = 8.dp, vertical = 6.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ScannerBrackets(docMode: Boolean, modifier: Modifier) {
    val transition = rememberInfiniteTransition(label = "scanLine")
    val line by transition.animateFloat(
        initialValue = 0f, targetValue = 1f,
        animationSpec = infiniteRepeatable(
            tween(1700, easing = FastOutSlowInEasing),
            RepeatMode.Reverse
        ),
        label = "scanLineY"
    )
    val pulse by transition.animateFloat(
        initialValue = 0.992f, targetValue = 1.008f,
        animationSpec = infiniteRepeatable(
            tween(1700, easing = FastOutSlowInEasing),
            RepeatMode.Reverse
        ),
        label = "bracketPulse"
    )
    Canvas(modifier.graphicsLayer {
        scaleX = pulse; scaleY = pulse
    }) {
        val w = size.width; val h = size.height
        val rectW = if (docMode) w * 0.82f else min(w, h) * 0.68f
        val rectH = if (docMode) h * 0.86f else rectW
        val left = (w - rectW) / 2f
        val top = (h - rectH) / 2f
        val len = 34.dp.toPx()
        val stroke = 4.dp.toPx()
        val r = 14.dp.toPx()
        val color = ScanAccent
        // Dim outside the scan window.
        val dim = Color.Black.copy(alpha = 0.28f)
        drawRect(dim, Offset(0f, 0f), androidx.compose.ui.geometry.Size(w, top))
        drawRect(dim, Offset(0f, top + rectH),
            androidx.compose.ui.geometry.Size(w, h - top - rectH))
        drawRect(dim, Offset(0f, top),
            androidx.compose.ui.geometry.Size(left, rectH))
        drawRect(dim, Offset(left + rectW, top),
            androidx.compose.ui.geometry.Size(w - left - rectW, rectH))
        fun corner(cx: Float, cy: Float, dx: Float, dy: Float) {
            drawLine(color, Offset(cx + dx * r, cy),
                Offset(cx + dx * len, cy), stroke,
                androidx.compose.ui.graphics.StrokeCap.Round)
            drawLine(color, Offset(cx, cy + dy * r),
                Offset(cx, cy + dy * len), stroke,
                androidx.compose.ui.graphics.StrokeCap.Round)
            drawArc(
                color,
                startAngle = when {
                    dx > 0 && dy > 0 -> 180f
                    dx < 0 && dy > 0 -> 270f
                    dx < 0 && dy < 0 -> 0f
                    else -> 90f
                },
                sweepAngle = 90f,
                useCenter = false,
                topLeft = Offset(
                    if (dx > 0) cx else cx - 2 * r,
                    if (dy > 0) cy else cy - 2 * r),
                size = androidx.compose.ui.geometry.Size(2 * r, 2 * r),
                style = androidx.compose.ui.graphics.drawscope.Stroke(stroke)
            )
        }
        corner(left, top, 1f, 1f)
        corner(left + rectW, top, -1f, 1f)
        corner(left + rectW, top + rectH, -1f, -1f)
        corner(left, top + rectH, 1f, -1f)
        if (!docMode) {
            val y = top + rectH * (0.08f + 0.84f * line)
            // Line softens at both ends of its travel.
            val lineAlpha = 0.25f + 0.65f *
                kotlin.math.sin(
                    (line * Math.PI).toFloat()
                ).coerceIn(0f, 1f)
            drawLine(
                ScanGreen.copy(alpha = lineAlpha),
                Offset(left + 14.dp.toPx(), y),
                Offset(left + rectW - 14.dp.toPx(), y),
                2.5.dp.toPx(),
                androidx.compose.ui.graphics.StrokeCap.Round
            )
        }
    }
}

@Composable
private fun ScanPill(
    text: String,
    filled: Boolean = false,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val pillBg by animateColorAsState(
        if (filled) ScanAccent
        else Color.White.copy(alpha = 0.12f),
        IslandMotion.glide(), label = "scanPillBg"
    )
    val pillText by animateColorAsState(
        if (filled) Color.Black else Color.White,
        IslandMotion.glide(), label = "scanPillText"
    )
    Box(
        modifier.height(40.dp).clip(RoundedCornerShape(20.dp))
            .background(pillBg)
            .motionClickable(0.96f) { onClick() }
            .padding(horizontal = 16.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text,
            style = scanText(14f, FontWeight.Bold, pillText),
            maxLines = 1
        )
    }
}

@Composable
private fun ScannerResultUi(state: ScannerState) {
    val context = LocalContext.current
    // v4.2.49: a scanned UPI payment gets the preview card
    // (who / how much / warnings / installed UPI apps);
    // every other payload keeps the result strip below.
    val upiPreview = remember(state.value) {
        UpiLogic.parse(state.value)
    }
    if (upiPreview != null) {
        val apps = remember(state.value) {
            UpiIntents.detectInstalledApps(context)
        }
        Column(Modifier.fillMaxSize()) {
            ScannerHeader(state)
            Column(
                Modifier.fillMaxWidth().weight(1f)
                    .verticalScroll(
                        androidx.compose.foundation
                            .rememberScrollState())
                    .padding(horizontal = 12.dp)
            ) {
                UpiPreviewCard(
                    preview = upiPreview,
                    apps = apps,
                    onAppTap = { app ->
                        ScannerHub.openUpiApp(context, app)
                    },
                    onCopyVpa = upiPreview.payeeVpa?.let { vpa ->
                        { ScannerHub.copyText(context, vpa) }
                    },
                    onGenericTap = {
                        ScannerHub.openUpiGeneric(context)
                    }
                )
            }
            Row(
                Modifier.fillMaxWidth().padding(
                    start = 14.dp, end = 14.dp, bottom = 14.dp,
                    top = 10.dp),
                horizontalArrangement =
                    Arrangement.spacedBy(8.dp)
            ) {
                ScanPill("Copy", modifier = Modifier.weight(1f)) {
                    ScannerHub.copyValue(context)
                }
                ScanPill(
                    ScannerLogic.saveLabel(state.savedToPins),
                    modifier = Modifier.weight(1f)
                ) { ScannerHub.saveValue(context) }
                ScanPill("Again", modifier = Modifier.weight(1f)) {
                    ScannerHub.scanAgain(context)
                }
            }
        }
        return
    }
    // Every known type is a titled action card (contact,
    // Wi-Fi, mail, SMS, call, maps, event, link) — never a
    // raw-text dump. Only plain text shows as text.
    val payload = remember(state.value) {
        QrPayloadLogic.parse(state.value)
    }
    val tint = qrKindTint(payload.kind)
    Column(Modifier.fillMaxSize()) {
        ScannerHeader(state)
        Row(
            Modifier.fillMaxWidth().weight(1f)
                .padding(horizontal = 18.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                Modifier.size(52.dp).clip(CircleShape)
                    .background(
                        if (payload is ContactPayload) tint
                        else tint.copy(alpha = 0.16f))
                    .motionSuccess(state.value),
                contentAlignment = Alignment.Center
            ) {
                if (payload is ContactPayload) {
                    // Oppo-style avatar: name initial.
                    Text(
                        payload.title.trim().firstOrNull()
                            ?.uppercase() ?: "?",
                        style = scanText(
                            22f, FontWeight.Bold, Color.White))
                } else {
                    GlyphIcon(
                        qrKindGlyph(payload.kind), tint, 26.dp)
                }
            }
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    if (payload is ContactPayload) {
                        "View contact details"
                    } else {
                        payload.kind.label
                            .uppercase(Locale.ROOT)
                    },
                    style = scanText(11f, FontWeight.Bold, tint),
                    maxLines = 1
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    payload.title,
                    style = scanText(17f, FontWeight.Bold),
                    maxLines = if (payload is TextPayload) 2 else 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.motionEnter(
                        index = 1, key = state.value)
                )
                payload.details.forEachIndexed { i, line ->
                    Spacer(Modifier.height(2.dp))
                    Text(
                        line,
                        style = scanText(
                            13.5f, FontWeight.Medium,
                            Color.White.copy(alpha = 0.68f)),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.motionEnter(
                            index = 2 + i, key = state.value)
                    )
                }
            }
        }
        Row(
            Modifier.fillMaxWidth().padding(
                start = 14.dp, end = 14.dp, bottom = 14.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            val primary = payload.primaryLabel
            if (primary != null) {
                ScanPill(
                    primary,
                    filled = true,
                    // "Add contact" / "Join Wi-Fi" need room;
                    // short labels keep equal pills.
                    modifier = Modifier.weight(
                        if (primary.length > 6) 1.55f else 1f)
                ) { ScannerHub.openValue(context) }
            }
            ScanPill("Copy", modifier = Modifier.weight(1f)) {
                ScannerHub.copyValue(context)
            }
            // Direct Save to pin history; no pinned pill.
            ScanPill(
                ScannerLogic.saveLabel(state.savedToPins),
                filled = primary == null,
                modifier = Modifier.weight(1f)
            ) { ScannerHub.saveValue(context) }
            ScanPill("Again", modifier = Modifier.weight(1f)) {
                ScannerHub.scanAgain(context)
            }
        }
    }
}

/** Distinct icon per payload type — never one icon recoloured. */
private fun qrKindGlyph(kind: QrKind): Glyph = when (kind) {
    QrKind.CONTACT -> Glyph.CONTACT
    QrKind.WIFI -> Glyph.WIFI
    QrKind.EMAIL -> Glyph.MAIL
    QrKind.SMS -> Glyph.CHAT
    QrKind.PHONE -> Glyph.CALL
    QrKind.GEO -> Glyph.PIN
    QrKind.CALENDAR -> Glyph.CALENDAR
    QrKind.UPI -> Glyph.BOLT
    QrKind.LINK -> Glyph.NORTH_EAST
    QrKind.PRODUCT -> Glyph.BARCODE
    QrKind.CRYPTO -> Glyph.COIN
    QrKind.AUTH -> Glyph.LOCK
    QrKind.APP -> Glyph.APPS
    QrKind.MESSAGING -> Glyph.SEND
    QrKind.PAYMENT -> Glyph.CARD
    QrKind.ID_CARD -> Glyph.DOC
    QrKind.BOARDING -> Glyph.AIRPLANE
    QrKind.TEXT -> Glyph.NOTE
}

private fun qrKindTint(kind: QrKind): Color = when (kind) {
    QrKind.CONTACT -> Color(0xFF64D2FF)
    QrKind.WIFI -> Color(0xFF0A84FF)
    QrKind.EMAIL -> Color(0xFFFF9F0A)
    QrKind.SMS -> Color(0xFF30D158)
    QrKind.PHONE -> Color(0xFF30D158)
    QrKind.GEO -> Color(0xFFFF453A)
    QrKind.CALENDAR -> Color(0xFFFF375F)
    QrKind.UPI -> ScanGreen
    QrKind.LINK -> Color(0xFFBF5AF2)
    QrKind.PRODUCT -> Color(0xFFFF9F0A)
    QrKind.CRYPTO -> Color(0xFFFFD60A)
    QrKind.AUTH -> Color(0xFF64D2FF)
    QrKind.APP -> Color(0xFF30D158)
    QrKind.MESSAGING -> Color(0xFF25D366)
    QrKind.PAYMENT -> ScanGreen
    QrKind.ID_CARD -> Color(0xFF64D2FF)
    QrKind.BOARDING -> Color(0xFF0A84FF)
    QrKind.TEXT -> Color(0xFFAEAEB2)
}

@Composable
private fun ScannerReviewUi(state: ScannerState) {
    val context = LocalContext.current
    val bitmap = state.captured
    Column(Modifier.fillMaxSize()) {
        ScannerHeader(state)
        Box(
            Modifier.fillMaxWidth().weight(1f)
                .padding(horizontal = 12.dp)
                .clip(RoundedCornerShape(22.dp))
                .background(Color(0xFF0A0E14))
        ) {
            if (bitmap != null) {
                CornerEditor(
                    bitmap = bitmap,
                    corners = state.corners,
                    onCorners = { ScannerHub.setCorners(it) },
                    modifier = Modifier.fillMaxSize()
                )
            }
            Text(
                "Drag corners to fit the page",
                style = scanText(12f, FontWeight.Medium),
                modifier = Modifier.align(Alignment.TopCenter)
                    .motionEnter(riseDp = 6f)
                    .padding(10.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(Color.Black.copy(alpha = 0.65f))
                    .padding(horizontal = 10.dp, vertical = 6.dp)
            )
            if (state.message.isNotBlank()) {
                Text(
                    state.message,
                    style = scanText(12f, FontWeight.Medium,
                        Color(0xFFFF6B6B)),
                    modifier = Modifier.align(Alignment.BottomCenter)
                        .padding(10.dp)
                )
            }
        }
        Row(
            Modifier.fillMaxWidth().padding(14.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            ScanPill("Retake", modifier = Modifier.weight(1f)) {
                ScannerHub.retakeDoc()
            }
            ScanPill(
                if (state.enhance) "Enhance on" else "Enhance off",
                modifier = Modifier.weight(1.2f)
            ) { ScannerHub.setEnhance(!state.enhance) }
            ScanPill("Save", filled = true,
                modifier = Modifier.weight(1f)) {
                ScannerHub.saveDoc(context)
            }
        }
    }
}

@Composable
private fun CornerEditor(
    bitmap: Bitmap,
    corners: List<Offset>,
    onCorners: (List<Offset>) -> Unit,
    modifier: Modifier
) {
    val density = LocalDensity.current
    BoxWithConstraints(modifier) {
        val boxW = with(density) { maxWidth.toPx() }
        val boxH = with(density) { maxHeight.toPx() }
        val imgAspect = bitmap.width.toFloat() / bitmap.height
        val boxAspect = boxW / boxH
        val dispW = if (imgAspect > boxAspect) boxW else boxH * imgAspect
        val dispH = if (imgAspect > boxAspect) boxW / imgAspect else boxH
        val offX = (boxW - dispW) / 2f
        val offY = (boxH - dispH) / 2f
        Image(
            bitmap.asImageBitmap(),
            contentDescription = null,
            modifier = Modifier.fillMaxSize(),
            contentScale = ContentScale.Fit
        )
        Canvas(Modifier.fillMaxSize()) {
            val pts = corners.map {
                Offset(offX + it.x * dispW, offY + it.y * dispH)
            }
            for (i in 0..3) {
                drawLine(
                    ScanAccent, pts[i], pts[(i + 1) % 4],
                    2.5.dp.toPx(),
                    androidx.compose.ui.graphics.StrokeCap.Round
                )
            }
        }
        var dragging by remember { mutableIntStateOf(-1) }
        corners.forEachIndexed { index, corner ->
            val cx = offX + corner.x * dispW
            val cy = offY + corner.y * dispH
            Box(
                Modifier
                    .offset {
                        IntOffset(
                            (cx - 22.dp.toPx()).roundToInt(),
                            (cy - 22.dp.toPx()).roundToInt()
                        )
                    }
                    .size(44.dp)
                    .motionSelected(
                        dragging == index, selectedScale = 1.3f
                    )
                    .pointerInput(index, dispW, dispH) {
                        detectDragGestures(
                            onDragStart = { dragging = index },
                            onDragEnd = { dragging = -1 },
                            onDragCancel = { dragging = -1 }
                        ) { change, drag ->
                            change.consume()
                            val current = ScannerHub.state.value.corners
                            val moved = current.toMutableList()
                            val c = moved[index]
                            moved[index] = Offset(
                                (c.x + drag.x / dispW)
                                    .coerceIn(0.01f, 0.99f),
                                (c.y + drag.y / dispH)
                                    .coerceIn(0.01f, 0.99f)
                            )
                            onCorners(moved)
                        }
                    },
                contentAlignment = Alignment.Center
            ) {
                Box(
                    Modifier.size(22.dp).clip(CircleShape)
                        .background(Color.White)
                )
                Box(
                    Modifier.size(14.dp).clip(CircleShape)
                        .background(ScanAccent)
                )
            }
        }
    }
}

@Composable
private fun ScannerSavedUi(state: ScannerState) {
    val context = LocalContext.current
    Column(Modifier.fillMaxSize()) {
        ScannerHeader(state)
        Row(
            Modifier.fillMaxWidth().weight(1f)
                .padding(horizontal = 18.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            state.captured?.let { bmp ->
                Image(
                    bmp.asImageBitmap(),
                    contentDescription = null,
                    modifier = Modifier.motionEnter()
                        .size(72.dp)
                        .clip(RoundedCornerShape(14.dp)),
                    contentScale = ContentScale.Crop
                )
                Spacer(Modifier.width(14.dp))
            }
            Column {
                Row(
                    Modifier.motionSuccess(state.savedLabel),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    GlyphIcon(Glyph.CHECK, ScanGreen, 16.dp)
                    Spacer(Modifier.width(6.dp))
                    Text(
                        state.savedLabel.ifBlank { "Saved" },
                        style = scanText(15f, FontWeight.Bold)
                    )
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    if (state.pageCount > 1)
                        "${state.pageCount} pages · JPG + PDF"
                    else "JPG + PDF · Gallery + Documents",
                    style = scanText(
                        13f, FontWeight.Medium,
                        Color.White.copy(alpha = 0.65f))
                )
            }
        }
        Row(
            Modifier.fillMaxWidth().padding(
                start = 14.dp, end = 14.dp, bottom = 14.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            ScanPill("Share", filled = true,
                modifier = Modifier.weight(1f)) {
                ScannerHub.shareSaved(context)
            }
            // Already saved: only Share + Done (owner
            // v4.2.34; Save/Scan more were redundant).
            ScanPill("Done", modifier = Modifier.weight(1f)) {
                ScannerHub.close()
            }
        }
    }
}

@Composable
private fun ScannerSavingUi(state: ScannerState) {
    val transition = rememberInfiniteTransition(label = "saving")
    val alpha by transition.animateFloat(
        0.35f, 1f,
        infiniteRepeatable(tween(650), RepeatMode.Reverse),
        label = "savingAlpha"
    )
    Column(Modifier.fillMaxSize()) {
        ScannerHeader(state)
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                state.captured?.let { bmp ->
                    Image(
                        bmp.asImageBitmap(),
                        contentDescription = null,
                        modifier = Modifier.graphicsLayer {
                            val s = 0.97f + 0.03f * alpha
                            scaleX = s; scaleY = s
                        }
                            .size(120.dp)
                            .clip(RoundedCornerShape(16.dp))
                            .alpha(alpha),
                        contentScale = ContentScale.Crop
                    )
                    Spacer(Modifier.height(14.dp))
                }
                Text(
                    "Saving…",
                    style = scanText(15f, FontWeight.Bold),
                    modifier = Modifier.alpha(alpha)
                )
            }
        }
    }
}

@Composable
private fun ScannerMessageUi(
    title: String,
    body: String,
    primary: String?,
    onPrimary: () -> Unit,
    secondary: String? = null,
    onSecondary: () -> Unit = {}
) {
    val state by ScannerHub.state.collectAsState()
    Column(Modifier.fillMaxSize()) {
        ScannerHeader(state)
        Column(
            Modifier.motionEnter().fillMaxWidth().weight(1f)
                .padding(horizontal = 20.dp),
            verticalArrangement = Arrangement.Center
        ) {
            Text(title, style = scanText(17f, FontWeight.Bold))
            Spacer(Modifier.height(6.dp))
            Text(
                body,
                style = scanText(
                    14f, FontWeight.Medium,
                    Color.White.copy(alpha = 0.7f))
            )
        }
        Row(
            Modifier.fillMaxWidth().padding(
                start = 14.dp, end = 14.dp, bottom = 14.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (primary != null) {
                ScanPill(primary, filled = true,
                    modifier = Modifier.weight(1f)) { onPrimary() }
            }
            if (secondary != null) {
                ScanPill(secondary, modifier = Modifier.weight(1f)) {
                    onSecondary()
                }
            }
            if (state.mode == ScannerMode.QR) {
                val context = LocalContext.current
                ScanPill("Gallery", modifier = Modifier.weight(1f)) {
                    ScannerHub.openGallery(context)
                }
            }
            ScanPill("Close", modifier = Modifier.weight(1f)) {
                ScannerHub.close()
            }
        }
    }
}

// ------------------------------------------------------------------
// CameraX inside the overlay. A hand-driven LifecycleOwner stands
// in for an Activity: RESUMED while the HUD card is composed,
// DESTROYED on dispose (collapse / dismiss / result) so the
// camera always releases with the card.
// ------------------------------------------------------------------

private class ScannerLifecycleOwner : LifecycleOwner {
    val registry = LifecycleRegistry(this)
    override val lifecycle: Lifecycle get() = registry
}

@Composable
private fun ScannerCameraPreview(
    mode: ScannerMode,
    torchOn: Boolean,
    onCaptureReady: (ImageCapture?) -> Unit,
    modifier: Modifier
) {
    val context = LocalContext.current
    val owner = remember { ScannerLifecycleOwner() }
    var camera by remember { mutableStateOf<Camera?>(null) }
    val analysisExecutor = remember {
        Executors.newSingleThreadExecutor()
    }
    val mlKit = remember {
        try {
            BarcodeScanning.getClient(
                com.google.mlkit.vision.barcode.BarcodeScannerOptions
                    .Builder()
                    .setBarcodeFormats(Barcode.FORMAT_ALL_FORMATS)
                    .build()
            )
        } catch (e: Throwable) {
            null
        }
    }

    DisposableEffect(owner) {
        owner.registry.currentState = Lifecycle.State.RESUMED
        onDispose {
            // Torch off + lifecycle DESTROYED: CameraX unbinds
            // every use case, so the camera always releases
            // with the HUD (X / swipe / collapse / result).
            try {
                camera?.cameraControl?.enableTorch(false)
            } catch (e: Exception) { }
            owner.registry.currentState = Lifecycle.State.DESTROYED
            analysisExecutor.shutdown()
            try { mlKit?.close() } catch (e: Exception) { }
            onCaptureReady(null)
        }
    }

    LaunchedEffect(torchOn, camera) {
        val cam = camera ?: return@LaunchedEffect
        try {
            if (cam.cameraInfo.hasFlashUnit()) {
                cam.cameraControl.enableTorch(torchOn)
            }
        } catch (e: Exception) { /* torch unavailable */ }
    }

    AndroidView(
        modifier = modifier.pointerInput(camera) {
            detectTapGestures { offset ->
                // Tap-to-focus is wired through the PreviewView's
                // metering factory in the factory block below via
                // a tag; here we just consume the tap so the HUD
                // stack does not collapse.
                val view = (context as? android.app.Activity)
                @Suppress("UNUSED_EXPRESSION") view
                @Suppress("UNUSED_EXPRESSION") offset
            }
        },
        factory = { ctx ->
            val previewView = PreviewView(ctx).apply {
                // TextureView: clips to the island's rounded
                // morph and animates with it (SurfaceView cannot).
                implementationMode =
                    PreviewView.ImplementationMode.COMPATIBLE
                scaleType = PreviewView.ScaleType.FILL_CENTER
            }
            val future = ProcessCameraProvider.getInstance(ctx)
            future.addListener({
                try {
                    val provider = future.get()
                    if (owner.registry.currentState ==
                        Lifecycle.State.DESTROYED) return@addListener
                    val preview = Preview.Builder().build().also {
                        it.surfaceProvider = previewView.surfaceProvider
                    }
                    val useCases = mutableListOf<androidx.camera.core
                        .UseCase>(preview)
                    if (mode == ScannerMode.QR) {
                        if (mlKit == null) {
                            ScannerHub.onCameraError(
                                "QR scanning is not supported " +
                                    "on this phone.")
                        } else {
                            val busy = AtomicBoolean(false)
                            val analysis = ImageAnalysis.Builder()
                                .setBackpressureStrategy(
                                    ImageAnalysis
                                        .STRATEGY_KEEP_ONLY_LATEST)
                                .setResolutionSelector(
                                    ResolutionSelector.Builder()
                                        .setResolutionStrategy(
                                            ResolutionStrategy(
                                                android.util.Size(
                                                    1280, 720),
                                                ResolutionStrategy
                                                    .FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER
                                            ))
                                        .build())
                                .build()
                            analysis.setAnalyzer(analysisExecutor) {
                                    proxy ->
                                analyzeQrFrame(
                                    ctx, mlKit, busy, proxy)
                            }
                            useCases += analysis
                        }
                    } else {
                        val capture = ImageCapture.Builder()
                            .setCaptureMode(
                                ImageCapture
                                    .CAPTURE_MODE_MAXIMIZE_QUALITY)
                            .build()
                        useCases += capture
                        onCaptureReady(capture)
                    }
                    provider.unbindAll()
                    camera = provider.bindToLifecycle(
                        owner,
                        CameraSelector.DEFAULT_BACK_CAMERA,
                        *useCases.toTypedArray()
                    )
                    // Tap-to-focus on the preview itself.
                    previewView.setOnTouchListener { view, event ->
                        if (event.action ==
                            android.view.MotionEvent.ACTION_UP) {
                            try {
                                val point = previewView
                                    .meteringPointFactory
                                    .createPoint(event.x, event.y)
                                camera?.cameraControl
                                    ?.startFocusAndMetering(
                                        FocusMeteringAction.Builder(
                                            point,
                                            FocusMeteringAction.FLAG_AF or
                                                FocusMeteringAction
                                                    .FLAG_AE
                                        ).build())
                            } catch (e: Exception) { }
                            view.performClick()
                        }
                        true
                    }
                } catch (e: Exception) {
                    ScannerHub.onCameraError(
                        "Camera could not start. " +
                            "It may be in use by another app.")
                }
            }, ContextCompat.getMainExecutor(ctx))
            previewView
        }
    )
}

private fun analyzeQrFrame(
    context: Context,
    client: com.google.mlkit.vision.barcode.BarcodeScanner,
    busy: AtomicBoolean,
    proxy: ImageProxy
) {
    val media = proxy.image
    if (media == null || !busy.compareAndSet(false, true)) {
        proxy.close()
        return
    }
    try {
        val image = InputImage.fromMediaImage(
            media, proxy.imageInfo.rotationDegrees)
        client.process(image)
            .addOnSuccessListener { barcodes ->
                val value = barcodes.firstOrNull()
                    ?.rawValue?.takeIf { it.isNotBlank() }
                if (value != null) {
                    ScannerHub.onQrResult(context, value)
                }
            }
            .addOnCompleteListener {
                busy.set(false)
                proxy.close()
            }
    } catch (e: Throwable) {
        busy.set(false)
        proxy.close()
    }
}

private fun takeDocPhoto(context: Context, capture: ImageCapture) {
    val executor = Executors.newSingleThreadExecutor()
    capture.takePicture(
        executor,
        object : ImageCapture.OnImageCapturedCallback() {
            override fun onCaptureSuccess(image: ImageProxy) {
                try {
                    var bitmap = image.toBitmap()
                    val rotation = image.imageInfo.rotationDegrees
                    if (rotation != 0) {
                        val matrix = Matrix()
                            .apply { postRotate(rotation.toFloat()) }
                        bitmap = Bitmap.createBitmap(
                            bitmap, 0, 0,
                            bitmap.width, bitmap.height, matrix, true)
                    }
                    val maxDim = 2400
                    val longest = max(bitmap.width, bitmap.height)
                    if (longest > maxDim) {
                        val scale = maxDim.toFloat() / longest
                        bitmap = Bitmap.createScaledBitmap(
                            bitmap,
                            (bitmap.width * scale).roundToInt(),
                            (bitmap.height * scale).roundToInt(),
                            true)
                    }
                    ScannerHub.onDocCaptured(bitmap)
                } catch (e: Exception) {
                    ScannerHub.onCameraError(
                        "Capture failed. Try again.")
                } finally {
                    image.close()
                    executor.shutdown()
                }
            }

            override fun onError(exception: ImageCaptureException) {
                ScannerHub.onCameraError("Capture failed. Try again.")
                executor.shutdown()
            }
        }
    )
}

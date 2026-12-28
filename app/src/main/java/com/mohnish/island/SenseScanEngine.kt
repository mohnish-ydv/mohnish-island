package com.mohnish.island

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Rect
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.Display
import android.view.WindowInsets
import android.view.WindowManager
import android.view.accessibility.AccessibilityNodeInfo
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.barcode.BarcodeScannerOptions
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.TextRecognizer
import com.google.mlkit.vision.text.devanagari.DevanagariTextRecognizerOptions
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.MultiFormatReader
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.GlobalHistogramBinarizer
import com.google.zxing.common.HybridBinarizer
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Screen Sense capture + recognition engine (v4.2.66).
 *
 * Pipeline (original code, research-backed order):
 *  1. Accessibility tree text first — exact, zero OCR error.
 *  2. In-memory screenshot via AccessibilityService
 *     takeScreenshot (island hidden for one settle), never
 *     written to storage.
 *  3. ML Kit bundled OCR, Latin + Devanagari in parallel,
 *     merged with tree text by SenseScanLogic.
 *  4. QR/barcode ladder: ML Kit full -> ML Kit downscaled
 *     -> ZXing TRY_HARDER/inverted -> potential-box crop.
 *  5. Entity extraction (pure logic) -> action cards.
 *
 * FLAG_SECURE screens fail capture with error 6: the result
 * says so honestly and still shows any tree text the app
 * itself exposes. No INTERNET permission is used anywhere;
 * ML Kit models are bundled in the APK.
 */

data class SenseQrHit(
    val raw: String,
    val rect: SenseRect?,
    val format: String
)

data class SenseScanResult(
    val bitmap: Bitmap?,
    val blocks: List<SenseTextBlock>,
    val fullText: String,
    val entities: List<SenseEntity>,
    val qrHits: List<SenseQrHit>,
    /** Screenshot blocked (FLAG_SECURE / secure window). */
    val secureBlocked: Boolean,
    /** No screenshot possible (old Android / failure). */
    val treeOnly: Boolean,
    val foregroundPackage: String,
    val elapsedMs: Long
)

sealed interface SenseScanState {
    data object Idle : SenseScanState
    data class Scanning(
        val bitmap: Bitmap?,
        val stage: String
    ) : SenseScanState
    data class Done(val result: SenseScanResult) : SenseScanState
    data class Failed(val title: String, val body: String) :
        SenseScanState
}

object SenseScanHub {
    private val _state =
        MutableStateFlow<SenseScanState>(SenseScanState.Idle)
    val state: StateFlow<SenseScanState> = _state

    private val busy = AtomicBoolean(false)
    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newFixedThreadPool(3) { r ->
        Thread(r, "screen-sense-scan").apply { isDaemon = true }
    }

    @Volatile private var latinOcr: TextRecognizer? = null
    @Volatile private var devanagariOcr: TextRecognizer? = null

    /**
     * Entry point for every trigger (Toolbox tile, QS tile,
     * pill long-press, Home page). [settleMs] lets the
     * trigger surface (toolbox HUD / QS shade) leave the
     * screen before capture so we read the app underneath.
     */
    fun trigger(context: Context, source: String, settleMs: Long = 120) {
        val app = context.applicationContext
        Prefs.init(app)
        if (!Prefs.senseScanEnabled) {
            // First tap explains, with the way in. Default
            // OFF: reading the screen is opt-in, always.
            ImportantPopupHub.show(
                app, "sense_scan_explain",
                SenseScanLogic.Copy.EXPLAIN_TITLE,
                SenseScanLogic.Copy.EXPLAIN_BODY,
                actionLabel = "Turn on & scan",
                glyph = Glyph.SCREEN_SENSE
            ) {
                Prefs.senseScanEnabled = true
                trigger(app, source, settleMs)
            }
            return
        }
        if (!busy.compareAndSet(false, true)) return
        val started = System.currentTimeMillis()
        Actions.haptic(app)
        DiagLog.log(DiagLog.STATE, "senseScan trigger $source")
        main.postDelayed({
            worker.execute {
                try {
                    runScan(app, started)
                } catch (t: Throwable) {
                    DiagLog.log(
                        DiagLog.STATE,
                        "senseScan failed ${t.javaClass.simpleName}"
                    )
                    _state.value = SenseScanState.Failed(
                        "Screen Sense could not read this screen",
                        "Try again. If it keeps failing, check " +
                            "that Accessibility is on for " +
                            "Mohnish Island."
                    )
                    openResult(app)
                } finally {
                    busy.set(false)
                }
            }
        }, settleMs)
    }

    fun clear() {
        val s = _state.value
        if (s is SenseScanState.Done) {
            s.result.bitmap?.let {
                if (!it.isRecycled) it.recycle()
            }
        }
        if (s is SenseScanState.Scanning) {
            s.bitmap?.let { if (!it.isRecycled) it.recycle() }
        }
        _state.value = SenseScanState.Idle
    }

    private fun openResult(app: Context) {
        // Overlay over the scanned page itself (v4.2.71):
        // closing returns to that page, never to the
        // Island app. Capture already happened, so the
        // overlay cannot photograph itself.
        SenseOverlayWindow.show(app)
    }

    private fun runScan(app: Context, started: Long) {
        val service = ExpressiveIslandAccessibilityService.instance
        if (service == null) {
            _state.value = SenseScanState.Failed(
                SenseScanLogic.Copy.NO_A11Y_TITLE,
                SenseScanLogic.Copy.NO_A11Y_BODY
            )
            openResult(app)
            return
        }

        // 1. Tree text first (exact). Off-main: binder IPC.
        val tree = collectTreeText(service, app.packageName)
        val foreground = tree.firstOrNull()?.let {
            OverlayController.foregroundPackage() ?: ""
        } ?: (OverlayController.foregroundPackage() ?: "")

        // 2. Screenshot with the island hidden.
        var bitmap: Bitmap? = null
        var secureBlocked = false
        var treeOnly = false
        if (Build.VERSION.SDK_INT >= 30) {
            OverlayController.setCaptureHidden(true)
            try {
                Thread.sleep(140) // one settle frame
                val shot = captureBitmap(service)
                bitmap = shot.bitmap
                secureBlocked = shot.errorCode ==
                    AccessibilityService
                        .ERROR_TAKE_SCREENSHOT_SECURE_WINDOW
                if (bitmap == null && !secureBlocked) {
                    treeOnly = true
                }
            } finally {
                OverlayController.setCaptureHidden(false)
            }
        } else {
            treeOnly = true
        }

        _state.value = SenseScanState.Scanning(
            bitmap, "Reading screen…"
        )
        openResult(app)

        // 3+4. OCR (dual script) and QR ladder in parallel.
        var ocrBlocks: List<SenseTextBlock> = emptyList()
        var qrHits: List<SenseQrHit> = emptyList()
        val bmp = bitmap
        if (bmp != null) {
            val ocrFuture = worker.submit(
                java.util.concurrent.Callable { runOcr(bmp) }
            )
            val qrFuture = worker.submit(
                java.util.concurrent.Callable { runQrLadder(bmp) }
            )
            ocrBlocks = try {
                ocrFuture.get(12, TimeUnit.SECONDS)
            } catch (t: Throwable) { emptyList() }
            qrHits = try {
                qrFuture.get(12, TimeUnit.SECONDS)
            } catch (t: Throwable) { emptyList() }
        }

        // Exclude status/nav bar garbage (clock 07:11,
        // battery %, gesture labels): Breeno never extracts
        // system bars, and neither do we. Insets from the
        // real window metrics; fall back to 4.5%/4% of the
        // screenshot height when metrics are unavailable.
        val (statusBottom, navTop) = systemBarEdges(app, bitmap)
        val blocks = SenseScanLogic.filterSystemBars(
            SenseScanLogic.mergeBlocks(tree, ocrBlocks),
            statusBottom, navTop
        )
        val fullText = SenseScanLogic.fullText(blocks)

        // Entity rects: map char range -> containing block.
        val blockRanges = mutableListOf<Pair<IntRange, SenseRect?>>()
        var cursor = 0
        for (b in blocks) {
            val len = b.text.trim().length
            blockRanges.add((cursor until cursor + len) to b.rect)
            cursor += len + 1
        }
        val textEntities = SenseScanLogic.extract(
            fullText,
            source = if (ocrBlocks.isEmpty()) SenseSource.TREE
                else SenseSource.OCR
        ) { start, _ ->
            blockRanges.firstOrNull { start in it.first }?.second
        }

        // QR entities lead the list; UPI QR keeps its exact
        // payload for the payment chooser.
        val qrEntities = qrHits.map { hit ->
            val p = SenseScanLogic.classifyQr(hit.raw)
            val upi = if (p.kind == SenseEntityType.UPI_QR) {
                UpiLogic.parse(hit.raw)
            } else null
            val title = when {
                upi != null && upi.displayAmount != null ->
                    "Pay ${upi.displayAmount}"
                upi != null -> "Pay with UPI"
                else -> p.title
            }
            val display = when {
                upi != null -> listOfNotNull(
                    upi.payeeName, upi.payeeVpa
                ).joinToString(" · ").ifBlank { p.display }
                else -> p.display
            }
            SenseEntity(
                type = p.kind, title = title, display = display,
                actionValue = p.actionValue,
                subtitle = upi?.warnings?.firstOrNull()?.message
                    ?: p.subtitle,
                confidence = 0.99f, rect = hit.rect,
                source = SenseSource.QR
            )
        }
        // A UPI id inside the QR must not duplicate as a
        // text entity when OCR also read it printed nearby.
        val qrVpas = qrEntities
            .filter { it.type == SenseEntityType.UPI_QR }
            .mapNotNull { UpiLogic.parse(it.actionValue)?.payeeVpa }
            .toSet()
        val entities = (qrEntities + textEntities.filterNot {
            it.type == SenseEntityType.UPI_ID &&
                it.actionValue in qrVpas
        }).distinctBy { it.type to it.actionValue }
            .take(SenseScanLogic.MAX_ENTITIES)

        val elapsed = System.currentTimeMillis() - started
        DiagLog.log(
            DiagLog.STATE,
            "senseScan done blocks=${blocks.size} " +
                "entities=${entities.size} qr=${qrHits.size} " +
                "secure=$secureBlocked treeOnly=$treeOnly " +
                "ms=$elapsed"
        )
        _state.value = SenseScanState.Done(
            SenseScanResult(
                bitmap = bitmap,
                blocks = blocks,
                fullText = fullText,
                entities = entities,
                qrHits = qrHits,
                secureBlocked = secureBlocked,
                treeOnly = treeOnly,
                foregroundPackage = foreground,
                elapsedMs = elapsed
            )
        )
    }

    private fun systemBarEdges(
        app: Context, bitmap: Bitmap?
    ): Pair<Float, Float> {
        val h = bitmap?.height?.toFloat() ?: return 0f to Float.MAX_VALUE
        if (Build.VERSION.SDK_INT >= 30) {
            try {
                val wm = app.getSystemService(WindowManager::class.java)
                val metrics = wm?.currentWindowMetrics
                if (metrics != null) {
                    val ins = metrics.windowInsets.getInsetsIgnoringVisibility(
                        WindowInsets.Type.statusBars() or
                            WindowInsets.Type.navigationBars()
                    )
                    // Screenshot may be scaled vs window bounds.
                    val scaleY = h / metrics.bounds.height()
                        .toFloat().coerceAtLeast(1f)
                    return (ins.top * scaleY) to
                        (h - ins.bottom * scaleY)
                }
            } catch (t: Throwable) { /* fall through */ }
        }
        return (h * 0.045f) to (h * 0.96f)
    }

    // -----------------------------------------------------
    // Accessibility tree text
    // -----------------------------------------------------

    private fun collectTreeText(
        service: AccessibilityService,
        ownPackage: String
    ): List<SenseTextBlock> {
        val root = try {
            service.rootInActiveWindow
        } catch (t: Throwable) { null } ?: return emptyList()
        if (root.packageName?.toString() == ownPackage) {
            return emptyList()
        }
        val out = mutableListOf<SenseTextBlock>()
        val seen = mutableSetOf<String>()
        val stack = ArrayDeque<AccessibilityNodeInfo>()
        stack.add(root)
        var visited = 0
        val bounds = Rect()
        while (stack.isNotEmpty() && visited < 500) {
            val node = stack.removeLast()
            visited++
            try {
                if (node.isVisibleToUser && !node.isPassword) {
                    val text = (node.text?.toString()
                        ?: node.contentDescription?.toString())
                        ?.trim()
                    if (!text.isNullOrBlank() &&
                        text.length <= 600
                    ) {
                        node.getBoundsInScreen(bounds)
                        val key = text + "@" + bounds.left +
                            "," + bounds.top
                        if (seen.add(key)) {
                            out.add(
                                SenseTextBlock(
                                    text = text,
                                    rect = if (bounds.width() > 0 &&
                                        bounds.height() > 0
                                    ) SenseRect(
                                        bounds.left.toFloat(),
                                        bounds.top.toFloat(),
                                        bounds.right.toFloat(),
                                        bounds.bottom.toFloat()
                                    ) else null,
                                    source = SenseSource.TREE,
                                    confidence = 1f
                                )
                            )
                        }
                    }
                }
                for (i in 0 until node.childCount) {
                    node.getChild(i)?.let { stack.add(it) }
                }
            } catch (t: Throwable) {
                // Node went stale mid-walk; keep the rest.
            }
        }
        // Parent containers often repeat child text in a
        // bigger box; keep the smallest box per text.
        return out.groupBy { it.text }.values.map { group ->
            group.minByOrNull {
                (it.rect?.width ?: 0f) * (it.rect?.height ?: 0f)
            } ?: group.first()
        }
    }

    // -----------------------------------------------------
    // Screenshot (in-memory only)
    // -----------------------------------------------------

    private data class Shot(val bitmap: Bitmap?, val errorCode: Int)

    private fun captureBitmap(service: AccessibilityService): Shot {
        var shot = captureOnce(service)
        // Rate limit (~1s between captures): one retry.
        if (shot.bitmap == null && shot.errorCode ==
            AccessibilityService
                .ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT
        ) {
            Thread.sleep(750)
            shot = captureOnce(service)
        }
        return shot
    }

    private fun captureOnce(service: AccessibilityService): Shot {
        val latch = java.util.concurrent.CountDownLatch(1)
        var result = Shot(null, -1)
        try {
            service.takeScreenshot(
                Display.DEFAULT_DISPLAY,
                { r -> r.run() },
                object : AccessibilityService.TakeScreenshotCallback {
                    override fun onSuccess(
                        r: AccessibilityService.ScreenshotResult
                    ) {
                        try {
                            val bmp = Bitmap.wrapHardwareBuffer(
                                r.hardwareBuffer, r.colorSpace
                            )?.copy(Bitmap.Config.ARGB_8888, false)
                            result = Shot(bmp, 0)
                        } catch (t: Throwable) {
                            result = Shot(null, -2)
                        } finally {
                            try { r.hardwareBuffer.close() }
                            catch (t: Throwable) { }
                            latch.countDown()
                        }
                    }

                    override fun onFailure(errorCode: Int) {
                        result = Shot(null, errorCode)
                        latch.countDown()
                    }
                }
            )
        } catch (t: Throwable) {
            return Shot(null, -3)
        }
        latch.await(4, TimeUnit.SECONDS)
        return result
    }

    // -----------------------------------------------------
    // OCR: bundled ML Kit, Latin + Devanagari
    // -----------------------------------------------------

    private fun latin(): TextRecognizer =
        latinOcr ?: TextRecognition.getClient(
            TextRecognizerOptions.DEFAULT_OPTIONS
        ).also { latinOcr = it }

    private fun devanagari(): TextRecognizer =
        devanagariOcr ?: TextRecognition.getClient(
            DevanagariTextRecognizerOptions.Builder().build()
        ).also { devanagariOcr = it }

    private fun runOcr(bitmap: Bitmap): List<SenseTextBlock> {
        val image = InputImage.fromBitmap(bitmap, 0)
        val latinFuture = worker.submit(
            java.util.concurrent.Callable { ocrWith(latin(), image) }
        )
        val devaFuture = worker.submit(
            java.util.concurrent.Callable {
                ocrWith(devanagari(), image)
            }
        )
        val latinBlocks = try {
            latinFuture.get(10, TimeUnit.SECONDS)
        } catch (t: Throwable) { emptyList() }
        val devaBlocks = try {
            devaFuture.get(10, TimeUnit.SECONDS)
        } catch (t: Throwable) { emptyList() }
        // Devanagari pass only contributes lines that carry
        // Devanagari script; its Latin reads duplicate the
        // dedicated Latin model (merge dedupes the rest).
        val devaOnly = devaBlocks.filter { b ->
            b.text.any { it in '\u0900'..'\u097F' }
        }
        return latinBlocks + devaOnly
    }

    private fun ocrWith(
        recognizer: TextRecognizer,
        image: InputImage
    ): List<SenseTextBlock> = try {
        val text = Tasks.await(recognizer.process(image), 10,
            TimeUnit.SECONDS)
        text.textBlocks.flatMap { block ->
            block.lines.map { line ->
                val conf = line.elements
                    .map { it.confidence }
                    .filter { it > 0f }
                    .average()
                    .takeIf { !it.isNaN() }?.toFloat() ?: 0.85f
                SenseTextBlock(
                    text = line.text,
                    rect = line.boundingBox?.let {
                        SenseRect(
                            it.left.toFloat(), it.top.toFloat(),
                            it.right.toFloat(), it.bottom.toFloat()
                        )
                    },
                    source = SenseSource.OCR,
                    confidence = conf
                )
            }
        }.filter { it.text.isNotBlank() }
    } catch (t: Throwable) {
        DiagLog.log(
            DiagLog.STATE,
            "senseScan ocr failed ${t.javaClass.simpleName}"
        )
        emptyList()
    }

    // -----------------------------------------------------
    // QR ladder: ML Kit -> downscale -> ZXing -> crop retry
    // -----------------------------------------------------

    private fun runQrLadder(bitmap: Bitmap): List<SenseQrHit> {
        val found = LinkedHashMap<String, SenseQrHit>()
        fun addAll(hits: List<SenseQrHit>) {
            for (h in hits) {
                if (h.raw.isNotBlank() && h.raw !in found) {
                    found[h.raw] = h
                }
            }
        }
        // 1. ML Kit on the screenshot as-is.
        val potentials = mutableListOf<Rect>()
        addAll(mlKitBarcodes(bitmap, 1f, potentials))
        if (found.isNotEmpty()) return found.values.toList()

        // 2. ML Kit on downscaled copies (noise averaging
        // makes modules read as clean squares again).
        for (target in listOf(1600, 1000, 640)) {
            val scaled = downscale(bitmap, target) ?: continue
            val scale = bitmap.width.toFloat() / scaled.width
            addAll(mlKitBarcodes(scaled, scale, potentials))
            if (scaled !== bitmap) scaled.recycle()
            if (found.isNotEmpty()) return found.values.toList()
        }

        // 3. ZXing second opinion: TRY_HARDER + inverted,
        // both binarizers, full + downscaled.
        addAll(zxingBarcodes(bitmap, 1f))
        if (found.isEmpty()) {
            val scaled = downscale(bitmap, 1200)
            if (scaled != null && scaled !== bitmap) {
                addAll(
                    zxingBarcodes(
                        scaled,
                        bitmap.width.toFloat() / scaled.width
                    )
                )
                scaled.recycle()
            }
        }
        if (found.isNotEmpty()) return found.values.toList()

        // 4. Crop ML Kit potential-barcode boxes, upscale
        // 2x with quiet-zone padding, retry both decoders.
        for (box in potentials.take(4)) {
            val crop = cropWithPadding(bitmap, box) ?: continue
            val offsetX = maxOf(0, box.left - box.width() / 4)
            val offsetY = maxOf(0, box.top - box.height() / 4)
            val up = Bitmap.createScaledBitmap(
                crop, crop.width * 2, crop.height * 2, true
            )
            addAll(
                mlKitBarcodes(up, 0.5f, null).map { h ->
                    h.copy(rect = h.rect?.offset(offsetX, offsetY))
                }
            )
            if (found.isEmpty()) {
                addAll(
                    zxingBarcodes(up, 0.5f).map { h ->
                        h.copy(
                            rect = h.rect?.offset(offsetX, offsetY)
                        )
                    }
                )
            }
            up.recycle()
            crop.recycle()
            if (found.isNotEmpty()) break
        }
        return found.values.toList()
    }

    private fun SenseRect.offset(dx: Int, dy: Int) = SenseRect(
        left + dx, top + dy, right + dx, bottom + dy
    )

    private fun mlKitBarcodes(
        bitmap: Bitmap,
        coordScale: Float,
        potentials: MutableList<Rect>?
    ): List<SenseQrHit> = try {
        val options = BarcodeScannerOptions.Builder()
            .setBarcodeFormats(Barcode.FORMAT_ALL_FORMATS)
            .enableAllPotentialBarcodes()
            .build()
        val scanner = BarcodeScanning.getClient(options)
        try {
            val codes = Tasks.await(
                scanner.process(InputImage.fromBitmap(bitmap, 0)),
                8, TimeUnit.SECONDS
            )
            codes.mapNotNull { code ->
                val raw = code.rawValue
                if (raw.isNullOrBlank()) {
                    code.boundingBox?.let { potentials?.add(it) }
                    null
                } else {
                    SenseQrHit(
                        raw = raw,
                        rect = code.boundingBox?.let {
                            SenseRect(
                                it.left * coordScale,
                                it.top * coordScale,
                                it.right * coordScale,
                                it.bottom * coordScale
                            )
                        },
                        format = code.format.toString()
                    )
                }
            }
        } finally {
            scanner.close()
        }
    } catch (t: Throwable) {
        DiagLog.log(
            DiagLog.STATE,
            "senseScan mlkit barcode failed " +
                t.javaClass.simpleName
        )
        emptyList()
    }

    private fun zxingBarcodes(
        bitmap: Bitmap,
        coordScale: Float
    ): List<SenseQrHit> {
        val pixels = IntArray(bitmap.width * bitmap.height)
        try {
            bitmap.getPixels(
                pixels, 0, bitmap.width, 0, 0,
                bitmap.width, bitmap.height
            )
        } catch (t: Throwable) {
            return emptyList()
        }
        val source = RGBLuminanceSource(
            bitmap.width, bitmap.height, pixels
        )
        val hints = mapOf(
            DecodeHintType.TRY_HARDER to true,
            DecodeHintType.ALSO_INVERTED to true
        )
        for (binarizer in listOf(
            HybridBinarizer(source),
            GlobalHistogramBinarizer(source)
        )) {
            try {
                val reader = MultiFormatReader()
                val result = reader.decode(
                    BinaryBitmap(binarizer), hints
                )
                val pts = result.resultPoints
                val rect = if (pts.isNotEmpty()) {
                    SenseRect(
                        pts.minOf { it.x } * coordScale,
                        pts.minOf { it.y } * coordScale,
                        pts.maxOf { it.x } * coordScale,
                        pts.maxOf { it.y } * coordScale
                    )
                } else null
                return listOf(
                    SenseQrHit(
                        result.text, rect,
                        result.barcodeFormat.name
                    )
                )
            } catch (t: Throwable) {
                // Not found with this binarizer; try next.
            }
        }
        return emptyList()
    }

    private fun downscale(bitmap: Bitmap, longestSide: Int): Bitmap? {
        val longest = maxOf(bitmap.width, bitmap.height)
        if (longest <= longestSide) return null
        val scale = longestSide.toFloat() / longest
        return Bitmap.createScaledBitmap(
            bitmap,
            (bitmap.width * scale).toInt().coerceAtLeast(1),
            (bitmap.height * scale).toInt().coerceAtLeast(1),
            true
        )
    }

    private fun cropWithPadding(bitmap: Bitmap, box: Rect): Bitmap? {
        val padX = box.width() / 4
        val padY = box.height() / 4
        val left = maxOf(0, box.left - padX)
        val top = maxOf(0, box.top - padY)
        val right = minOf(bitmap.width, box.right + padX)
        val bottom = minOf(bitmap.height, box.bottom + padY)
        if (right - left < 24 || bottom - top < 24) return null
        return Bitmap.createBitmap(
            bitmap, left, top, right - left, bottom - top
        )
    }
}

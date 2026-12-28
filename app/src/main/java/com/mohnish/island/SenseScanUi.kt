package com.mohnish.island

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import android.provider.CalendarContract
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.Calendar

/**
 * Screen Sense result UI (v4.2.66): pure-black, minimalist.
 * Screenshot preview with QR arrow markers, scan animation,
 * entity action cards, selectable segmented text.
 * Original code; no copied assets or layouts.
 */

private val SenseBg = Color.Black
private val SenseCard = Color(0xFF141417)
private val SenseCardBorder = Color.White.copy(alpha = 0.08f)
private val SenseAccent = Color(0xFF64D2FF)
private val SenseGreen = Color(0xFF30D158)
private val SenseAmber = Color(0xFFFFC107)
private val SenseMuted = Color.White.copy(alpha = 0.55f)

class SenseScanActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Prefs.init(this)
        setContent {
            val state by SenseScanHub.state.collectAsState()
            SenseScanScreen(state) { finish() }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        if (isFinishing) SenseScanHub.clear()
    }
}

/**
 * The ONE dim for the whole scan (v4.2.71 same-page
 * feel). Hoisted here so Scanning -> Done never restarts
 * it: the page fades once, gently, when the frame
 * arrives, then stays at exactly this alpha. Separate
 * alphas per phase read as a page change.
 */
internal const val SENSE_DIM_ALPHA = 0.24f

@Composable
internal fun SenseScanScreen(
    state: SenseScanState,
    onClose: () -> Unit
) {
    // Settle sequencing (v4.2.75, measured Breeno):
    // living scan (min MIN_SCAN_MS so the flood +
    // envelope swell are seen) -> 280ms drain -> 1.25s
    // dim pause -> slabs + static glow + X step in
    // together. v4.2.74 cut in one frame at a breathing
    // trough with no pause.
    var phase by remember { mutableStateOf(0) }
    // 0 scanning, 1 drain, 2 dim pause, 3 result
    var scanStartMs by remember { mutableStateOf(0L) }
    LaunchedEffect(state) {
        when (state) {
            is SenseScanState.Scanning -> {
                if (phase == 3) phase = 0
                if (scanStartMs == 0L) {
                    scanStartMs =
                        System.currentTimeMillis()
                }
            }
            is SenseScanState.Done -> {
                if (phase < 3) {
                    val elapsed = if (scanStartMs == 0L) {
                        SenseScanLogic.Glow.MIN_SCAN_MS
                            .toLong()
                    } else {
                        System.currentTimeMillis() -
                            scanStartMs
                    }
                    val hold = SenseScanLogic.Glow
                        .MIN_SCAN_MS - elapsed
                    if (hold > 0) {
                        kotlinx.coroutines.delay(hold)
                    }
                    phase = 1
                    kotlinx.coroutines.delay(
                        SenseScanLogic.Glow
                            .SETTLE_DRAIN_MS.toLong()
                    )
                    phase = 2
                    kotlinx.coroutines.delay(
                        SenseScanLogic.Glow
                            .SETTLE_PAUSE_MS.toLong()
                    )
                    phase = 3
                }
            }
            else -> {
                phase = 0
                scanStartMs = 0L
            }
        }
    }
    var shown by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { shown = true }
    val dimming = state is SenseScanState.Scanning ||
        phase == 1 || phase == 2
    val dimAlpha by animateFloatAsState(
        targetValue = if (shown && dimming)
            SENSE_DIM_ALPHA else 0f,
        animationSpec = tween(
            if (state is SenseScanState.Scanning) 200
            else SenseScanLogic.Glow.SETTLE_DRAIN_MS
        ),
        label = "senseDim"
    )
    val pageBg = when (state) {
        is SenseScanState.Scanning,
        is SenseScanState.Done -> Color.Transparent
        else -> SenseBg
    }
    Box(Modifier.fillMaxSize().background(pageBg)) {
        when (state) {
            is SenseScanState.Idle -> SenseMessage(
                "Screen Sense",
                "Tap the Toolbox tile, Quick Settings tile, " +
                    "or long-press the pill on any screen.",
                onClose
            )
            is SenseScanState.Failed -> SenseMessage(
                state.title, state.body, onClose
            )
            is SenseScanState.Scanning ->
                SenseScanningOverlay(
                    state.bitmap, state.stage, dimAlpha,
                    onClose
                )
            is SenseScanState.Done -> when (phase) {
                3 -> SenseResultOverlay(
                    state.result, dimAlpha, onClose
                )
                2 -> SenseSettlePause(
                    state.result.bitmap, dimAlpha, onClose
                )
                else -> SenseScanningOverlay(
                    state.result.bitmap, "", dimAlpha,
                    onClose,
                    drain = phase == 1
                )
            }
        }
    }
}

@Composable
private fun SenseTopBar(
    chip: String?,
    onClose: () -> Unit
) {
    Row(
        Modifier.fillMaxWidth()
            .padding(start = 18.dp, end = 18.dp, top = 44.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier.size(40.dp).clip(CircleShape)
                .background(Color.White.copy(alpha = 0.09f))
                .clickable { onClose() },
            contentAlignment = Alignment.Center
        ) {
            GlyphIcon(Glyph.CLOSE, Color.White, 19.dp)
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                "Screen Sense",
                fontFamily = IslandFont, fontSize = 20.sp,
                fontWeight = FontWeight.Bold, color = Color.White
            )
            Text(
                "On this phone only",
                fontFamily = IslandFont, fontSize = 12.5.sp,
                color = SenseMuted
            )
        }
        if (chip != null) {
            Box(
                Modifier.clip(RoundedCornerShape(50))
                    .background(SenseAccent.copy(alpha = 0.16f))
                    .border(
                        1.dp, SenseAccent.copy(alpha = 0.35f),
                        RoundedCornerShape(50)
                    )
                    .padding(horizontal = 11.dp, vertical = 6.dp)
            ) {
                Text(
                    chip, fontFamily = IslandFont,
                    fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
                    color = SenseAccent
                )
            }
        }
    }
}

@Composable
private fun SenseMessage(
    title: String, body: String, onClose: () -> Unit
) {
    Column(Modifier.fillMaxSize()) {
        SenseTopBar(null, onClose)
        Spacer(Modifier.height(60.dp))
        Column(Modifier.padding(horizontal = 26.dp)) {
            Box(
                Modifier.size(58.dp).clip(CircleShape)
                    .background(SenseAccent.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center
            ) {
                GlyphIcon(Glyph.SCREEN_SENSE, SenseAccent, 28.dp)
            }
            Spacer(Modifier.height(18.dp))
            Text(
                title, fontFamily = IslandFont, fontSize = 23.sp,
                fontWeight = FontWeight.Bold, color = Color.White
            )
            Spacer(Modifier.height(10.dp))
            Text(
                body, fontFamily = IslandFont, fontSize = 15.sp,
                lineHeight = 22.sp, color = SenseMuted
            )
        }
    }
}

@Composable
private fun SenseScanning(
    bitmap: Bitmap?, stage: String, onClose: () -> Unit
) {
    Column(Modifier.fillMaxSize()) {
        SenseTopBar("Scanning", onClose)
        Spacer(Modifier.height(18.dp))
        Box(
            Modifier.fillMaxWidth().padding(horizontal = 18.dp)
                .heightIn(max = 520.dp)
                .clip(RoundedCornerShape(26.dp))
                .background(Color(0xFF0B0B0D))
                .border(1.dp, SenseCardBorder, RoundedCornerShape(26.dp))
        ) {
            if (bitmap != null && !bitmap.isRecycled) {
                Image(
                    bitmap.asImageBitmap(), contentDescription = null,
                    modifier = Modifier.fillMaxWidth()
                        .aspectRatio(
                            bitmap.width.toFloat() /
                                bitmap.height.toFloat()
                        )
                        .alpha(0.75f),
                    contentScale = ContentScale.Fit
                )
            } else {
                Box(
                    Modifier.fillMaxWidth().height(420.dp),
                    contentAlignment = Alignment.Center
                ) {
                    GlyphIcon(Glyph.SCREEN_SENSE, SenseMuted, 44.dp)
                }
            }
            ScanLine()
            ScanCorners()
        }
        Spacer(Modifier.height(22.dp))
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically
        ) {
            PulseDot()
            Spacer(Modifier.width(9.dp))
            Text(
                stage, fontFamily = IslandFont, fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold, color = Color.White
            )
        }
        Text(
            "Text first · OCR for images · nothing uploaded",
            fontFamily = IslandFont, fontSize = 12.5.sp,
            color = SenseMuted,
            modifier = Modifier.fillMaxWidth()
                .padding(top = 7.dp),
            textAlign = androidx.compose.ui.text.style.TextAlign.Center
        )
    }
}

@Composable
private fun ScanLine() {
    val transition = rememberInfiniteTransition(label = "scan")
    val frac by transition.animateFloat(
        initialValue = 0f, targetValue = 1f,
        animationSpec = infiniteRepeatable(
            tween(1500, easing = LinearEasing),
            RepeatMode.Reverse
        ),
        label = "scanY"
    )
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val y = (maxHeight.value * frac).dp
        Box(
            Modifier.fillMaxWidth().height(64.dp)
                .offset(y = y - 32.dp)
                .background(
                    Brush.verticalGradient(
                        listOf(
                            Color.Transparent,
                            SenseAccent.copy(alpha = 0.20f),
                            Color.Transparent
                        )
                    )
                )
        )
        Box(
            Modifier.fillMaxWidth().height(2.dp)
                .offset(y = y)
                .background(SenseAccent)
        )
    }
}

@Composable
private fun ScanCorners() {
    val len = 26.dp
    val thick = 3.dp
    Box(Modifier.fillMaxSize().padding(14.dp)) {
        listOf(
            Alignment.TopStart, Alignment.TopEnd,
            Alignment.BottomStart, Alignment.BottomEnd
        ).forEach { align ->
            Box(Modifier.align(align).size(len)) {
                val top = align == Alignment.TopStart ||
                    align == Alignment.TopEnd
                val start = align == Alignment.TopStart ||
                    align == Alignment.BottomStart
                Box(
                    Modifier.align(
                        if (top) Alignment.TopStart
                        else Alignment.BottomStart
                    ).width(len).height(thick)
                        .background(SenseAccent, RoundedCornerShape(50))
                )
                Box(
                    Modifier.align(
                        if (start) Alignment.TopStart
                        else Alignment.TopEnd
                    ).width(thick).height(len)
                        .background(SenseAccent, RoundedCornerShape(50))
                )
            }
        }
    }
}

@Composable
private fun PulseDot() {
    val transition = rememberInfiniteTransition(label = "pulse")
    val scale by transition.animateFloat(
        initialValue = 0.7f, targetValue = 1.25f,
        animationSpec = infiniteRepeatable(
            tween(620), RepeatMode.Reverse
        ),
        label = "pulseScale"
    )
    Box(
        Modifier.size(9.dp)
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .clip(CircleShape).background(SenseAccent)
    )
}

// ---------------------------------------------------------
// Result
// ---------------------------------------------------------

@Composable
private fun SenseResult(
    result: SenseScanResult,
    onClose: () -> Unit
) {
    val context = LocalContext.current
    val chip = when {
        result.secureBlocked -> "Protected screen"
        result.treeOnly -> "Exact text"
        else -> "${result.entities.size} actions"
    }
    Column(Modifier.fillMaxSize()) {
        SenseTopBar(chip, onClose)
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                start = 18.dp, end = 18.dp, top = 16.dp,
                bottom = 42.dp
            ),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (result.bitmap != null &&
                !result.bitmap.isRecycled
            ) {
                item {
                    SensePreview(result) { entity ->
                        SenseActions.primary(context, entity, onClose)
                    }
                }
            }
            if (result.secureBlocked) {
                item {
                    SenseNotice(
                        SenseScanLogic.Copy.SECURE_TITLE,
                        SenseScanLogic.Copy.SECURE_BODY
                    )
                }
            }
            if (result.entities.isEmpty() &&
                result.fullText.isBlank()
            ) {
                item {
                    SenseNotice(
                        SenseScanLogic.Copy.EMPTY_TITLE,
                        SenseScanLogic.Copy.EMPTY_BODY
                    )
                }
            }
            itemsIndexed(result.entities) { index, entity ->
                var shown by remember(entity.actionValue) {
                    mutableStateOf(false)
                }
                LaunchedEffect(entity.actionValue) {
                    kotlinx.coroutines.delay(index * 55L)
                    shown = true
                }
                AnimatedVisibility(
                    visible = shown,
                    enter = fadeIn(tween(260)) +
                        slideInVertically(tween(320)) { it / 3 }
                ) {
                    SenseEntityCard(entity, onClose)
                }
            }
            if (result.fullText.isNotBlank()) {
                item { SenseTextSection(result) }
            }
            item {
                Text(
                    "Screenshot stayed in memory · " +
                        "${result.elapsedMs} ms · no internet used",
                    fontFamily = IslandFont, fontSize = 11.5.sp,
                    color = Color.White.copy(alpha = 0.35f),
                    modifier = Modifier.fillMaxWidth()
                        .padding(top = 4.dp),
                    textAlign =
                        androidx.compose.ui.text.style.TextAlign.Center
                )
            }
        }
    }
}

@Composable
private fun SenseNotice(title: String, body: String) {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp))
            .background(SenseAmber.copy(alpha = 0.10f))
            .border(
                1.dp, SenseAmber.copy(alpha = 0.30f),
                RoundedCornerShape(22.dp)
            )
            .padding(16.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            GlyphIcon(Glyph.LOCK, SenseAmber, 19.dp)
            Spacer(Modifier.width(9.dp))
            Text(
                title, fontFamily = IslandFont, fontSize = 15.5.sp,
                fontWeight = FontWeight.Bold, color = Color.White
            )
        }
        Spacer(Modifier.height(7.dp))
        Text(
            body, fontFamily = IslandFont, fontSize = 13.5.sp,
            lineHeight = 19.sp, color = SenseMuted
        )
    }
}

/** Screenshot preview with pulsing QR arrow markers. */
@Composable
private fun SensePreview(
    result: SenseScanResult,
    onMarker: (SenseEntity) -> Unit
) {
    val bitmap = result.bitmap ?: return
    val aspect = bitmap.width.toFloat() / bitmap.height.toFloat()
    BoxWithConstraints(
        Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(26.dp))
            .background(Color(0xFF0B0B0D))
            .border(1.dp, SenseCardBorder, RoundedCornerShape(26.dp)),
        contentAlignment = Alignment.Center
    ) {
        val maxH = 380.dp
        val w = minOf(maxWidth, maxH * aspect)
        val h = w / aspect
        Box(Modifier.size(w, h)) {
            Image(
                bitmap.asImageBitmap(), contentDescription = null,
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.FillBounds
            )
            Box(
                Modifier.fillMaxSize().background(
                    Brush.verticalGradient(
                        listOf(
                            Color.Transparent,
                            Color.Black.copy(alpha = 0.25f)
                        )
                    )
                )
            )
            // QR markers: ring + arrow chip, tap = act.
            result.entities
                .filter { it.source == SenseSource.QR && it.rect != null }
                .forEach { entity ->
                    val r = entity.rect!!
                    val density = LocalDensity.current
                    val cx = (r.centreX / bitmap.width) * w.value
                    val cy = (r.centreY / bitmap.height) * h.value
                    QrMarker(
                        Modifier.offset(
                            x = (cx - 23).dp, y = (cy - 23).dp
                        )
                    ) { onMarker(entity) }
                    @Suppress("UNUSED_EXPRESSION") density
                }
        }
    }
}

@Composable
private fun QrMarker(modifier: Modifier, onClick: () -> Unit) {
    val transition = rememberInfiniteTransition(label = "marker")
    val scale by transition.animateFloat(
        initialValue = 1f, targetValue = 1.16f,
        animationSpec = infiniteRepeatable(
            tween(700), RepeatMode.Reverse
        ),
        label = "markerScale"
    )
    Box(
        modifier.size(46.dp)
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .clip(CircleShape)
            .background(SenseGreen.copy(alpha = 0.22f))
            .border(2.dp, SenseGreen, CircleShape)
            .clickable { onClick() },
        contentAlignment = Alignment.Center
    ) {
        GlyphIcon(Glyph.NORTH_EAST, Color.White, 21.dp)
    }
}

// ---------------------------------------------------------
// Entity cards + actions
// ---------------------------------------------------------

private fun entityGlyph(type: SenseEntityType): Glyph = when (type) {
    SenseEntityType.UPI_QR, SenseEntityType.QR_TEXT -> Glyph.QR
    SenseEntityType.UPI_ID -> Glyph.BOLT
    SenseEntityType.OTP -> Glyph.LOCK
    SenseEntityType.PHONE -> Glyph.CALL
    SenseEntityType.EMAIL -> Glyph.MAIL
    SenseEntityType.CONTACT -> Glyph.CONTACT
    SenseEntityType.SMS -> Glyph.CHAT
    SenseEntityType.CALENDAR_EVENT -> Glyph.CALENDAR
    SenseEntityType.LINK -> Glyph.NORTH_EAST
    SenseEntityType.MEETING -> Glyph.CLOCK
    SenseEntityType.ADDRESS -> Glyph.PIN
    SenseEntityType.GEO -> Glyph.NAV_ARROW
    SenseEntityType.DATE -> Glyph.CALENDAR
    SenseEntityType.AMOUNT -> Glyph.WATTS
    SenseEntityType.IFSC, SenseEntityType.PAN -> Glyph.DOC
    SenseEntityType.CARD -> Glyph.CARD
    SenseEntityType.TRACKING -> Glyph.DOWNLOAD
    SenseEntityType.PNR -> Glyph.FLAG
    SenseEntityType.FLIGHT -> Glyph.AIRPLANE
    SenseEntityType.VEHICLE -> Glyph.REROUTE
    SenseEntityType.WIFI -> Glyph.WIFI
    SenseEntityType.PRODUCT -> Glyph.BARCODE
    SenseEntityType.CRYPTO -> Glyph.COIN
    SenseEntityType.AUTH -> Glyph.LOCK
    SenseEntityType.APP_LINK -> Glyph.APPS
    SenseEntityType.MESSAGING -> Glyph.SEND
    SenseEntityType.PAYMENT_QR -> Glyph.CARD
    SenseEntityType.ID_CARD -> Glyph.DOC
    SenseEntityType.BOARDING_PASS -> Glyph.AIRPLANE
}

private fun entityTint(type: SenseEntityType): Color = when (type) {
    SenseEntityType.UPI_QR, SenseEntityType.UPI_ID,
    SenseEntityType.AMOUNT -> SenseGreen
    SenseEntityType.OTP -> SenseAmber
    SenseEntityType.PHONE, SenseEntityType.MEETING -> SenseGreen
    else -> SenseAccent
}

@Composable
fun SenseEntityCard(
    entity: SenseEntity,
    onClose: () -> Unit
) {
    val context = LocalContext.current
    val tint = entityTint(entity.type)
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp))
            .background(SenseCard)
            .border(1.dp, SenseCardBorder, RoundedCornerShape(22.dp))
            .padding(15.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(44.dp).clip(CircleShape)
                    .background(tint.copy(alpha = 0.15f)),
                contentAlignment = Alignment.Center
            ) {
                GlyphIcon(entityGlyph(entity.type), tint, 22.dp)
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    entity.title, fontFamily = IslandFont,
                    fontSize = 15.5.sp, fontWeight = FontWeight.Bold,
                    color = Color.White, maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    entity.display, fontFamily = IslandFont,
                    fontSize = 13.5.sp, color = SenseMuted,
                    maxLines = 2, overflow = TextOverflow.Ellipsis
                )
                if (entity.subtitle != null) {
                    Text(
                        entity.subtitle, fontFamily = IslandFont,
                        fontSize = 11.5.sp,
                        color = if (entity.type ==
                            SenseEntityType.UPI_QR
                        ) SenseAmber else
                            Color.White.copy(alpha = 0.38f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
        Spacer(Modifier.height(12.dp))
        if (entity.type == SenseEntityType.UPI_QR) {
            SenseUpiChooser(entity, onClose)
        } else {
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                SenseActions.buttons(entity).forEachIndexed { i, label ->
                    SenseActionButton(
                        label = label,
                        primary = i == 0,
                        tint = tint
                    ) {
                        SenseActions.run(
                            context, entity, label, onClose
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SenseActionButton(
    label: String, primary: Boolean, tint: Color,
    onClick: () -> Unit
) {
    Box(
        Modifier.clip(RoundedCornerShape(50))
            .background(
                if (primary) tint
                else Color.White.copy(alpha = 0.09f)
            )
            .clickable { onClick() }
            .padding(horizontal = 16.dp, vertical = 9.dp)
    ) {
        Text(
            label, fontFamily = IslandFont, fontSize = 13.5.sp,
            fontWeight = FontWeight.Bold,
            color = if (primary) Color.Black else Color.White
        )
    }
}

/** UPI QR: amount (editable when the code has none) + app
 *  chooser. Never auto-pays; the chosen app confirms. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SenseUpiChooser(
    entity: SenseEntity,
    onClose: () -> Unit
) {
    val context = LocalContext.current
    val preview = remember(entity.actionValue) {
        UpiLogic.parse(entity.actionValue)
    }
    if (preview == null || !preview.isPayable) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SenseActionButton("Copy code", true, SenseGreen) {
                SenseActions.copy(context, entity.actionValue)
            }
        }
        return
    }
    var amount by remember(entity.actionValue) {
        mutableStateOf(preview.amountText ?: "")
    }
    val apps = remember {
        UpiIntents.detectInstalledApps(context)
    }
    if (preview.amountText == null) {
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp))
                .background(Color.White.copy(alpha = 0.06f))
                .padding(horizontal = 14.dp, vertical = 11.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                "₹", fontFamily = IslandFont, fontSize = 17.sp,
                fontWeight = FontWeight.Bold, color = SenseGreen
            )
            Spacer(Modifier.width(8.dp))
            BasicTextField(
                value = amount,
                onValueChange = { v ->
                    amount = v.filter {
                        it.isDigit() || it == '.'
                    }.take(10)
                },
                textStyle = TextStyle(
                    fontFamily = IslandFont, fontSize = 17.sp,
                    fontWeight = FontWeight.Bold, color = Color.White
                ),
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Decimal
                ),
                singleLine = true,
                modifier = Modifier.weight(1f),
                decorationBox = { inner ->
                    if (amount.isEmpty()) {
                        Text(
                            "Amount", fontFamily = IslandFont,
                            fontSize = 15.sp, color = SenseMuted
                        )
                    }
                    inner()
                }
            )
        }
        Spacer(Modifier.height(10.dp))
    }
    fun payWith(app: UpiApp?) {
        val paise = UpiLogic.parseAmountPaise(amount)
        val effective = if (preview.amountText == null &&
            paise != null
        ) {
            preview.copy(
                amountText = amount, amountPaise = paise,
                params = preview.params + ("am" to amount)
            )
        } else preview
        val intent = if (app != null) {
            UpiIntents.intentForApp(effective, app)
        } else {
            UpiIntents.chooserIntent(effective)
        }
        val ok = intent?.let {
            SenseOverlayWindow.launchExternal(context, it)
        } ?: false
        if (!ok) Toast.makeText(
            context, "No UPI app found", Toast.LENGTH_SHORT
        ).show()
    }
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        apps.forEach { app ->
            SenseActionButton(app.label, true, SenseGreen) {
                payWith(app)
            }
        }
        SenseActionButton(
            if (apps.isEmpty()) "Pay" else "More apps",
            apps.isEmpty(), SenseGreen
        ) { payWith(null) }
        SenseActionButton("Copy UPI ID", false, SenseGreen) {
            SenseActions.copy(
                context, preview.payeeVpa ?: entity.actionValue
            )
        }
    }
}

// ---------------------------------------------------------
// Selectable segmented text
// ---------------------------------------------------------

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SenseTextSection(result: SenseScanResult) {
    val context = LocalContext.current
    val words = remember(result.fullText) {
        SenseScanLogic.segmentWords(result.fullText).take(420)
    }
    val selected = remember { mutableStateListOf<Int>() }
    var showAll by remember { mutableStateOf(false) }
    val selectedText = selected.sorted()
        .joinToString(" ") { words[it] }

    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp))
            .background(SenseCard)
            .border(1.dp, SenseCardBorder, RoundedCornerShape(22.dp))
            .padding(15.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    "Text on screen", fontFamily = IslandFont,
                    fontSize = 15.5.sp, fontWeight = FontWeight.Bold,
                    color = Color.White
                )
                Text(
                    "Tap words to select",
                    fontFamily = IslandFont, fontSize = 12.sp,
                    color = SenseMuted
                )
            }
            SenseActionButton("Copy all", false, SenseAccent) {
                SenseActions.copy(context, result.fullText)
            }
        }
        Spacer(Modifier.height(12.dp))
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            words.forEachIndexed { index, word ->
                val isSel = index in selected
                Box(
                    Modifier.clip(RoundedCornerShape(9.dp))
                        .background(
                            if (isSel) SenseAccent
                            else Color.White.copy(alpha = 0.07f)
                        )
                        .clickable {
                            if (isSel) selected.remove(index)
                            else selected.add(index)
                        }
                        .padding(horizontal = 8.dp, vertical = 5.dp)
                ) {
                    Text(
                        word, fontFamily = IslandFont,
                        fontSize = 13.5.sp,
                        fontWeight = if (isSel) FontWeight.Bold
                            else FontWeight.Medium,
                        color = if (isSel) Color.Black
                            else Color.White.copy(alpha = 0.88f)
                    )
                }
            }
        }
        if (selected.isNotEmpty()) {
            Spacer(Modifier.height(13.dp))
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                SenseActionButton("Copy", true, SenseAccent) {
                    SenseActions.copy(context, selectedText)
                }
                SenseActionButton("Search", false, SenseAccent) {
                    SenseActions.search(context, selectedText)
                }
                SenseActionButton("Share", false, SenseAccent) {
                    SenseActions.share(context, selectedText)
                }
                SenseActionButton("Clear", false, SenseAccent) {
                    selected.clear()
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        Text(
            if (showAll) "Hide full text" else "Full text",
            fontFamily = IslandFont, fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold, color = SenseAccent,
            modifier = Modifier.clickable { showAll = !showAll }
                .padding(vertical = 4.dp)
        )
        if (showAll) {
            SelectionContainer {
                Text(
                    result.fullText, fontFamily = IslandFont,
                    fontSize = 13.5.sp, lineHeight = 20.sp,
                    color = Color.White.copy(alpha = 0.85f)
                )
            }
        }
    }
}

// ---------------------------------------------------------
// Actions
// ---------------------------------------------------------

object SenseActions {

    fun buttons(entity: SenseEntity): List<String> =
        when (entity.type) {
            SenseEntityType.PHONE ->
                listOf("Call", "WhatsApp", "Copy")
            SenseEntityType.EMAIL -> listOf("Mail", "Copy")
            SenseEntityType.LINK, SenseEntityType.MEETING ->
                listOf("Open", "Copy", "Share")
            SenseEntityType.ADDRESS, SenseEntityType.GEO ->
                listOf("Maps", "Copy")
            SenseEntityType.DATE -> listOf("Calendar", "Copy")
            SenseEntityType.UPI_ID -> listOf("Pay", "Copy")
            SenseEntityType.WIFI ->
                listOf("Join", "Copy password", "Copy name")
            SenseEntityType.CONTACT ->
                listOf("Add contact", "Copy")
            SenseEntityType.SMS -> listOf("Message", "Copy")
            SenseEntityType.CALENDAR_EVENT ->
                listOf("Add event", "Copy")
            SenseEntityType.PRODUCT -> listOf("Search", "Copy")
            SenseEntityType.CRYPTO ->
                listOf("Open wallet", "Copy")
            SenseEntityType.AUTH ->
                listOf("Add account", "Copy")
            SenseEntityType.APP_LINK ->
                listOf("Open store", "Copy")
            SenseEntityType.MESSAGING -> listOf("Chat", "Copy")
            SenseEntityType.PAYMENT_QR,
            SenseEntityType.ID_CARD -> listOf("Copy")
            SenseEntityType.BOARDING_PASS ->
                listOf("Search", "Copy")
            SenseEntityType.TRACKING, SenseEntityType.FLIGHT,
            SenseEntityType.QR_TEXT ->
                listOf("Copy", "Search")
            else -> listOf("Copy")
        }

    fun primary(
        context: Context, entity: SenseEntity, onClose: () -> Unit
    ) {
        if (entity.type == SenseEntityType.UPI_QR) {
            val preview = UpiLogic.parse(entity.actionValue)
            val intent = preview?.let {
                UpiIntents.chooserIntent(it)
            }
            if (intent != null &&
                SenseOverlayWindow.launchExternal(context, intent)
            ) {
                return
            }
        }
        run(context, entity, buttons(entity).first(), onClose)
    }

    fun run(
        context: Context, entity: SenseEntity,
        label: String, onClose: () -> Unit
    ) {
        val v = entity.actionValue
        if (entity.source == SenseSource.QR &&
            label == "Search"
        ) {
            val payload = QrPayloadLogic.parse(v)
            search(
                context,
                (payload as? SmartPayload)?.searchQuery
                    ?: payload.copyText)
            return
        }
        if (entity.source == SenseSource.QR &&
            label != "Search" && label != "Share" &&
            !label.startsWith("Copy")
        ) {
            val payload = QrPayloadLogic.parse(v)
            val intent = QrPayloadIntents.intentFor(payload)
            if (intent != null) {
                QrPayloadIntents.copyFirstText(payload)
                    ?.let { pass ->
                        val cm = context.getSystemService(
                            ClipboardManager::class.java)
                        cm?.setPrimaryClip(ClipData.newPlainText(
                            "Screen Sense", pass))
                    }
                open(context, intent, onClose)
                return
            }
        }
        when (label) {
            "Copy" -> copy(
                context,
                if (entity.source == SenseSource.QR) {
                    QrPayloadLogic.parse(v).copyText
                } else v
            )
            "Copy password" -> copy(
                context,
                SenseScanLogic.wifiPassword(v) ?: v
            )
            "Copy name" -> copy(context, entity.display)
            "Call" -> open(
                context,
                Intent(Intent.ACTION_DIAL, Uri.parse("tel:$v")),
                onClose
            )
            "WhatsApp" -> open(
                context,
                Intent(
                    Intent.ACTION_VIEW,
                    Uri.parse(
                        "https://wa.me/" +
                            v.filter { it.isDigit() }
                    )
                ),
                onClose
            )
            "Mail" -> open(
                context,
                Intent(
                    Intent.ACTION_SENDTO,
                    Uri.parse("mailto:$v")
                ),
                onClose
            )
            "Open" -> open(
                context,
                Intent(Intent.ACTION_VIEW, Uri.parse(v)),
                onClose
            )
            "Maps" -> {
                val uri = if (entity.type ==
                    SenseEntityType.GEO
                ) {
                    if (v.startsWith("geo:")) v else "geo:$v?q=$v"
                } else {
                    "geo:0,0?q=" + Uri.encode(v)
                }
                open(
                    context,
                    Intent(Intent.ACTION_VIEW, Uri.parse(uri)),
                    onClose
                )
            }
            "Calendar" -> addCalendar(context, entity, onClose)
            "Pay" -> {
                val uri = "upi://pay?pa=" +
                    Uri.encode(v) + "&cu=INR"
                open(
                    context,
                    Intent(Intent.ACTION_VIEW, Uri.parse(uri)),
                    onClose
                )
            }
            "Search" -> search(context, v)
            "Share" -> share(context, v)
        }
    }

    private fun open(
        context: Context, intent: Intent, onClose: () -> Unit
    ) {
        // Hide-and-return: the scan stays until X, even
        // after Call/Maps/Pay/Open. onClose is kept in
        // the signature for callers but never fired here.
        if (!SenseOverlayWindow.launchExternal(context, intent)) {
            Toast.makeText(
                context, "No app found for this",
                Toast.LENGTH_SHORT
            ).show()
        }
    }

    fun copy(context: Context, text: String) {
        val cm = context.getSystemService(
            ClipboardManager::class.java
        )
        cm?.setPrimaryClip(ClipData.newPlainText("Screen Sense", text))
        Toast.makeText(context, "Copied", Toast.LENGTH_SHORT).show()
    }

    fun search(context: Context, text: String): Boolean {
        val intent = Intent(Intent.ACTION_WEB_SEARCH)
            .putExtra(android.app.SearchManager.QUERY, text)
        if (SenseOverlayWindow.launchExternal(context, intent)) {
            return true
        }
        return SenseOverlayWindow.launchExternal(
            context,
            Intent(
                Intent.ACTION_VIEW,
                Uri.parse(
                    "https://www.google.com/search?q=" +
                        Uri.encode(text)
                )
            )
        )
    }

    fun share(context: Context, text: String): Boolean {
        // First tap must open: launchExternal hides the
        // overlay in the same turn, so the chooser cannot
        // open underneath it (recorded repeated-tap bug),
        // and re-shows the scan on return.
        val intent = Intent(Intent.ACTION_SEND)
            .setType("text/plain")
            .putExtra(Intent.EXTRA_TEXT, text)
        return SenseOverlayWindow.launchExternal(
            context, Intent.createChooser(intent, "Share")
        )
    }

    private fun addCalendar(
        context: Context, entity: SenseEntity,
        onClose: () -> Unit
    ) {
        val begin = parseBeginMillis(entity.actionValue)
        val intent = Intent(Intent.ACTION_INSERT)
            .setData(CalendarContract.Events.CONTENT_URI)
            .putExtra(
                CalendarContract.Events.TITLE,
                "Screen Sense: ${entity.display}"
            )
        if (begin != null) {
            intent.putExtra(
                CalendarContract.EXTRA_EVENT_BEGIN_TIME, begin
            )
            intent.putExtra(
                CalendarContract.EXTRA_EVENT_END_TIME,
                begin + 60 * 60 * 1000L
            )
        }
        open(context, intent, onClose)
    }

    /** yyyy-MM-dd or REL:tomorrow at 6 pm -> epoch millis. */
    fun parseBeginMillis(actionValue: String): Long? {
        val cal = Calendar.getInstance()
        if (actionValue.startsWith("REL:")) {
            val lower = actionValue.lowercase()
            if (lower.contains("tomorrow")) {
                cal.add(Calendar.DAY_OF_YEAR, 1)
            }
            val time = Regex("""(\d{1,2})(?::(\d{2}))?\s*(am|pm)?""")
                .find(lower.substringAfter("at", lower))
            if (time != null) {
                var hour = time.groupValues[1].toIntOrNull() ?: 9
                val minute =
                    time.groupValues[2].toIntOrNull() ?: 0
                val ampm = time.groupValues[3]
                if (ampm == "pm" && hour < 12) hour += 12
                if (ampm == "am" && hour == 12) hour = 0
                cal.set(Calendar.HOUR_OF_DAY, hour)
                cal.set(Calendar.MINUTE, minute)
            } else {
                cal.set(Calendar.HOUR_OF_DAY, 9)
                cal.set(Calendar.MINUTE, 0)
            }
            cal.set(Calendar.SECOND, 0)
            return cal.timeInMillis
        }
        val parts = actionValue.split("-")
        if (parts.size != 3) return null
        val y = parts[0].toIntOrNull() ?: return null
        val m = parts[1].toIntOrNull() ?: return null
        val d = parts[2].toIntOrNull() ?: return null
        cal.set(y, m - 1, d, 9, 0, 0)
        cal.set(Calendar.MILLISECOND, 0)
        return cal.timeInMillis
    }
}

package com.mohnish.island

import android.content.Intent
import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import java.io.File
import java.io.FileOutputStream

// QR studio UI (v4.2.63): friction redesign only. Library
// grid + 3-step editor (Content -> Design -> Finish) with a
// sticky live preview, sticky bottom CTA and one-open design
// accordions. All QR logic (payload / checked() self-check /
// import / paste / logo / share / island) is QrStudio.kt and
// unchanged. Island = clean display + switcher; the creator
// opens only from the separate QR button there.

/** Pure flow decisions (unit-tested, no Compose). */
internal object QrFlowLogic {
    const val STEP_CONTENT = 0
    const val STEP_DESIGN = 1
    const val STEP_FINISH = 2

    /** Visible steps; image-only QRs skip Design. */
    fun steps(imageOnly: Boolean): List<Int> =
        if (imageOnly) listOf(STEP_CONTENT, STEP_FINISH)
        else listOf(STEP_CONTENT, STEP_DESIGN, STEP_FINISH)

    fun stepLabel(step: Int): String = when (step) {
        STEP_CONTENT -> "Content"
        STEP_DESIGN -> "Design"
        else -> "Finish"
    }

    /** Next step, or null on Finish. Never gated on validity. */
    fun next(step: Int, imageOnly: Boolean): Int? {
        val list = steps(imageOnly)
        val i = list.indexOf(step)
        return if (i < 0 || i == list.lastIndex) null
        else list[i + 1]
    }

    /** Previous step, or null on Content (= exit editor). */
    fun previous(step: Int, imageOnly: Boolean): Int? {
        val list = steps(imageOnly)
        val i = list.indexOf(step)
        return if (i <= 0) null else list[i - 1]
    }

    fun normalise(step: Int, imageOnly: Boolean): Int =
        if (step in steps(imageOnly)) step
        else if (imageOnly && step == STEP_DESIGN) STEP_FINISH
        else STEP_CONTENT

    /** Island QR switcher: wraps both ways, safe when empty. */
    fun switchIndex(current: Int, delta: Int, count: Int): Int {
        if (count <= 0) return 0
        return ((current + delta) % count + count) % count
    }

    /** Create grid: everyday types first, rest under More. */
    val primaryTypes: List<QrContentType> = listOf(
        QrContentType.UPI, QrContentType.WIFI,
        QrContentType.URL, QrContentType.TEXT,
        QrContentType.CONTACT, QrContentType.PHONE
    )
    val moreTypes: List<QrContentType> = listOf(
        QrContentType.EMAIL, QrContentType.SMS,
        QrContentType.LOCATION
    )

    fun glyphFor(type: QrContentType): Glyph = when (type) {
        QrContentType.TEXT -> Glyph.NOTE
        QrContentType.URL -> Glyph.NORTH_EAST
        QrContentType.WIFI -> Glyph.WIFI
        QrContentType.UPI -> Glyph.BOLT
        QrContentType.CONTACT -> Glyph.DOC
        QrContentType.PHONE -> Glyph.CALL
        QrContentType.EMAIL -> Glyph.SEND
        QrContentType.SMS -> Glyph.REPLY
        QrContentType.LOCATION -> Glyph.PIN
        QrContentType.RAW -> Glyph.QR
    }
}

private fun argbColor(argb: Long): Color = Color(argb.toInt())

/** Styled QR tile. Preview = production render. */
@Composable
fun QrCanvasView(
    qr: SavedQr,
    modifier: Modifier = Modifier,
    showLabel: Boolean = true
) {
    val context = LocalContext.current
    val style = qr.style
    val matrix = remember(qr.payload, style.effectiveEc) {
        QrStudio.matrixFor(qr)
    }
    val logo = remember(style.logoFile) {
        QrStudio.loadBitmapFile(context, style.logoFile)
    }
    val original = remember(qr.imageFile) {
        QrStudio.loadBitmapFile(context, qr.imageFile)
    }
    Column(
        modifier.clip(RoundedCornerShape(20.dp))
            .background(argbColor(style.bgArgb)),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            Modifier.fillMaxWidth().weight(1f, fill = false),
            contentAlignment = Alignment.Center
        ) {
            if (matrix == null && original != null) {
                Image(
                    original.asImageBitmap(),
                    contentDescription = qr.name,
                    modifier = Modifier.fillMaxSize()
                        .padding(10.dp),
                    contentScale = ContentScale.Fit
                )
            } else if (matrix != null) {
                Canvas(Modifier.fillMaxSize()) {
                    val total = matrix.size + style.quietZone * 2
                    val cell = size.minDimension / total
                    val ox = (size.width -
                        cell * total) / 2f
                    val oy = (size.height -
                        cell * total) / 2f
                    val fgBrush = style.fg2Argb?.let { end ->
                        Brush.linearGradient(
                            listOf(
                                argbColor(style.fgArgb),
                                argbColor(end)
                            ),
                            start = Offset(ox, oy),
                            end = Offset(
                                ox + cell * total,
                                oy + cell * total
                            )
                        )
                    }
                    val fg = argbColor(style.fgArgb)
                    val eye = argbColor(
                        style.eyeArgb ?: style.fgArgb
                    )
                    val bg = argbColor(style.bgArgb)
                    for (y in 0 until matrix.size) {
                        for (x in 0 until matrix.size) {
                            if (!matrix.isDark(x, y)) continue
                            if (QrStudio.isFinderModule(
                                    x, y, matrix.size
                                )
                            ) continue
                            val left = ox +
                                (x + style.quietZone) * cell
                            val top = oy +
                                (y + style.quietZone) * cell
                            when (style.moduleShape) {
                                QrModuleShape.SQUARE -> {
                                    if (fgBrush != null) {
                                        drawRect(
                                            fgBrush,
                                            Offset(left, top),
                                            Size(
                                                cell + 0.5f,
                                                cell + 0.5f
                                            )
                                        )
                                    } else drawRect(
                                        fg, Offset(left, top),
                                        Size(
                                            cell + 0.5f,
                                            cell + 0.5f
                                        )
                                    )
                                }
                                QrModuleShape.ROUNDED -> {
                                    val inset = cell * 0.03f
                                    val sz = Size(
                                        cell - inset * 2,
                                        cell - inset * 2
                                    )
                                    val at = Offset(
                                        left + inset, top + inset
                                    )
                                    val radius = CornerRadius(
                                        cell * 0.30f, cell * 0.30f
                                    )
                                    if (fgBrush != null) {
                                        drawRoundRect(
                                            fgBrush, at, sz, radius
                                        )
                                    } else drawRoundRect(
                                        fg, at, sz, radius
                                    )
                                }
                                QrModuleShape.DOTS -> {
                                    val centre = Offset(
                                        left + cell / 2f,
                                        top + cell / 2f
                                    )
                                    if (fgBrush != null) {
                                        drawCircle(
                                            fgBrush, cell * 0.44f,
                                            centre
                                        )
                                    } else drawCircle(
                                        fg, cell * 0.44f, centre
                                    )
                                }
                            }
                        }
                    }
                    val eyes = listOf(
                        0 to 0, matrix.size - 7 to 0,
                        0 to matrix.size - 7
                    )
                    for ((ex, ey) in eyes) {
                        fun eyeBox(inset: Int):
                            Pair<Offset, Size> {
                            val left = ox + (ex + inset +
                                style.quietZone) * cell
                            val top = oy + (ey + inset +
                                style.quietZone) * cell
                            val span = (7 - inset * 2) * cell
                            return Offset(left, top) to
                                Size(span, span)
                        }
                        fun drawEye(inset: Int, colour: Color) {
                            val (at, sz) = eyeBox(inset)
                            when (style.eyeShape) {
                                QrEyeShape.SQUARE ->
                                    drawRect(colour, at, sz)
                                QrEyeShape.ROUNDED ->
                                    drawRoundRect(
                                        colour, at, sz,
                                        CornerRadius(
                                            sz.width * 0.28f,
                                            sz.width * 0.28f
                                        )
                                    )
                                QrEyeShape.CIRCLE -> drawOval(
                                    colour, at, sz
                                )
                            }
                        }
                        drawEye(0, eye)
                        drawEye(1, bg)
                        drawEye(2, eye)
                    }
                }
                if (logo != null) {
                    Box(
                        Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center
                    ) {
                        Box(
                            Modifier.fillMaxSize(0.24f)
                                .clip(RoundedCornerShape(14.dp))
                                .background(
                                    argbColor(style.bgArgb)
                                )
                                .padding(4.dp)
                        ) {
                            Image(
                                logo.asImageBitmap(),
                                contentDescription = null,
                                modifier = Modifier.fillMaxSize()
                                    .clip(
                                        RoundedCornerShape(10.dp)
                                    ),
                                contentScale = ContentScale.Crop
                            )
                        }
                    }
                }
            } else {
                GlyphIcon(
                    Glyph.QR,
                    argbColor(style.fgArgb).copy(alpha = 0.4f),
                    40.dp
                )
            }
        }
        if (showLabel && style.label.isNotBlank()) {
            Text(
                style.label.trim(),
                color = argbColor(style.fgArgb),
                fontSize = 15.sp, fontWeight = FontWeight.Bold,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(
                    horizontal = 12.dp, vertical = 8.dp
                )
            )
        }
    }
}

/**
 * Island display (v4.2.63): saved QR(s) only, clean switcher
 * when there are several (arrows + swipe + dots), and ONE
 * separate button to the app QR creator/editor page. The
 * Toolbox My QR tile lands here, never in the creator.
 */
@Composable
fun QrIslandDisplay(qr: SavedQr?, onOpenApp: () -> Unit) {
    QrIslandDisplay(
        qrs = listOfNotNull(qr),
        initialId = qr?.id,
        onSelect = {},
        onOpenApp = onOpenApp
    )
}

@Composable
fun QrIslandDisplay(
    qrs: List<SavedQr>,
    initialId: String?,
    onSelect: (SavedQr) -> Unit,
    categories: List<QrCategory> = emptyList(),
    onOpenApp: () -> Unit
) {
    // v4.2.64: persistent one-time card. The card itself is
    // NOT swipe-dismissible (CardGestureLogic NONE), so the
    // internal switcher swipe/arrows are the only horizontal
    // gesture and never fight a dismiss drag (the shake).
    // Outside tap closes the whole QR window; no pill kept.
    val usedCats = remember(categories, qrs) {
        QrCategoryLogic.usedCategories(categories, qrs)
    }
    var filterId by remember(initialId, usedCats.map { it.id }) {
        mutableStateOf<String?>(
            qrs.firstOrNull { it.id == initialId }?.categoryId
                ?.takeIf { id -> usedCats.any { it.id == id } }
        )
    }
    val visible = remember(qrs, filterId) {
        QrCategoryLogic.filter(qrs, filterId)
    }
    var index by remember(initialId, visible.map { it.id }) {
        mutableIntStateOf(
            visible.indexOfFirst { it.id == initialId }
                .coerceAtLeast(0)
        )
    }
    var direction by remember { mutableIntStateOf(1) }
    val qr = visible.getOrNull(index)
    val showing = qr != null &&
        (qr.payload != null || qr.isImageOnly)
    DisposableEffect(showing) {
        if (showing) MyQrBoost.set(true)
        onDispose { if (showing) MyQrBoost.set(false) }
    }
    fun switch(delta: Int) {
        if (visible.size < 2) return
        direction = if (delta >= 0) 1 else -1
        index = QrFlowLogic.switchIndex(
            index, delta, visible.size)
        visible.getOrNull(index)?.let(onSelect)
    }
    val multi = visible.size > 1
    val hasChips = usedCats.isNotEmpty() && qrs.size > 1
    Column(
        Modifier.fillMaxSize().clip(RoundedCornerShape(28.dp))
            .background(Color.Black).padding(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        if (hasChips) {
            Row(
                Modifier.fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                QrCategoryChip("All", filterId == null) {
                    filterId = null
                }
                usedCats.forEach { cat ->
                    QrCategoryChip(
                        cat.name, filterId == cat.id
                    ) { filterId = cat.id }
                }
            }
            Spacer(Modifier.height(10.dp))
        }
        if (qr != null && showing) {
            var dragTotal by remember { mutableStateOf(0f) }
            val motionReduced = rememberMotionReduced()
            AnimatedContent(
                targetState = qr,
                transitionSpec = {
                    MotionUi.pageEnter(
                        direction, fraction = 3,
                        reduced = motionReduced
                    ) togetherWith MotionUi.pageExit(
                        direction, fraction = 3,
                        reduced = motionReduced
                    )
                },
                label = "qrSwitch"
            ) { current ->
                Box(
                    Modifier.pointerInput(visible.size, index) {
                        detectHorizontalDragGestures(
                            onDragStart = { dragTotal = 0f },
                            onDragEnd = {
                                if (dragTotal < -48f) switch(1)
                                else if (dragTotal > 48f) {
                                    switch(-1)
                                }
                            },
                            onHorizontalDrag = { change, amount ->
                                change.consume()
                                dragTotal += amount
                            }
                        )
                    }
                ) {
                    QrCanvasView(
                        current,
                        Modifier.size(
                            when {
                                hasChips -> 196.dp
                                multi -> 218.dp
                                else -> 232.dp
                            }
                        )
                    )
                }
            }
            Spacer(Modifier.height(10.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center
            ) {
                if (multi) {
                    IslandSwitchButton(
                        "Previous QR", rotate = true
                    ) { switch(-1) }
                    Spacer(Modifier.width(10.dp))
                }
                Text(
                    qr.name, color = Color.White,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.width(
                        if (multi) 150.dp else 232.dp
                    )
                )
                if (multi) {
                    Spacer(Modifier.width(10.dp))
                    IslandSwitchButton(
                        "Next QR", rotate = false
                    ) { switch(1) }
                }
            }
            if (multi) {
                Spacer(Modifier.height(7.dp))
                if (visible.size <= 7) {
                    Row(
                        horizontalArrangement =
                            Arrangement.spacedBy(6.dp)
                    ) {
                        visible.forEachIndexed { i, _ ->
                            val dotSize by animateDpAsState(
                                if (i == index) 7.dp else 6.dp,
                                IslandMotion.glide(),
                                label = "qrDotSize"
                            )
                            val dotColour by animateColorAsState(
                                if (i == index) {
                                    Color(0xFF64D2FF)
                                } else {
                                    Color.White.copy(alpha = 0.30f)
                                },
                                IslandMotion.glide(),
                                label = "qrDotColour"
                            )
                            Box(
                                Modifier.size(dotSize)
                                    .clip(CircleShape)
                                    .background(dotColour)
                            )
                        }
                    }
                } else {
                    Text(
                        "${index + 1} / ${visible.size}",
                        color = Color.White.copy(alpha = 0.6f),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        } else {
            Box(
                Modifier.motionEnter().size(232.dp)
                    .clip(RoundedCornerShape(24.dp))
                    .background(Color.White.copy(alpha = 0.06f)),
                contentAlignment = Alignment.Center
            ) {
                Column(
                    horizontalAlignment =
                        Alignment.CenterHorizontally
                ) {
                    GlyphIcon(
                        Glyph.QR,
                        Color.White.copy(alpha = 0.5f), 36.dp
                    )
                    Spacer(Modifier.height(10.dp))
                    Text(
                        "No QR yet",
                        color = Color.White.copy(alpha = 0.75f),
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
            Spacer(Modifier.height(12.dp))
        }
        Spacer(Modifier.height(12.dp))
        Box(
            Modifier.clip(RoundedCornerShape(50))
                .background(Color(0xFF64D2FF))
                .semantics {
                    role = Role.Button
                    contentDescription = "Open QR creator"
                }
                .motionClickable(0.96f) { onOpenApp() }
                .padding(horizontal = 22.dp, vertical = 10.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                GlyphIcon(Glyph.QR, Color.Black, 18.dp)
                Spacer(Modifier.width(8.dp))
                Text(
                    if (qr == null) "Create QR"
                    else "Create / edit",
                    color = Color.Black,
                    fontSize = 14.sp, fontWeight = FontWeight.Bold
                )
            }
        }
    }
}

@Composable
private fun QrCategoryChip(
    label: String, selected: Boolean, onClick: () -> Unit
) {
    val chipBg by animateColorAsState(
        if (selected) Color(0xFF64D2FF)
        else Color.White.copy(alpha = 0.12f),
        IslandMotion.glide(), label = "qrChipBg"
    )
    val chipText by animateColorAsState(
        if (selected) Color.Black else Color.White,
        IslandMotion.glide(), label = "qrChipText"
    )
    Box(
        Modifier.motionSelected(selected, 1.04f)
            .clip(RoundedCornerShape(50))
            .background(chipBg)
            .semantics {
                role = Role.Button
                contentDescription = "Category $label"
            }
            .motionClickable(0.94f) { onClick() }
            .padding(horizontal = 14.dp, vertical = 7.dp)
    ) {
        Text(
            label,
            color = chipText,
            fontSize = 13.sp, fontWeight = FontWeight.Bold,
            maxLines = 1, overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun IslandSwitchButton(
    label: String, rotate: Boolean, onClick: () -> Unit
) {
    Box(
        Modifier.size(36.dp).clip(CircleShape)
            .background(Color.White.copy(alpha = 0.10f))
            .semantics {
                role = Role.Button
                contentDescription = label
            }
            .motionClickable(0.88f) { onClick() },
        contentAlignment = Alignment.Center
    ) {
        Box(
            Modifier.graphicsLayer {
                rotationZ = if (rotate) 180f else 0f
            }
        ) {
            GlyphIcon(Glyph.CHEVRON_RIGHT, Color.White, 20.dp)
        }
    }
}

// ---- Library page -----------------------------------------

@Composable
private fun QrTypeTile(
    label: String, glyph: Glyph,
    modifier: Modifier = Modifier,
    enterIndex: Int = 0,
    onClick: () -> Unit
) {
    Column(
        modifier.motionEnter(index = enterIndex)
            .clip(RoundedCornerShape(18.dp))
            .background(SettingsChipBg)
            .semantics {
                role = Role.Button
                contentDescription = "Create $label QR"
            }
            .motionClickable(0.96f) { onClick() }
            .padding(vertical = 14.dp, horizontal = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            Modifier.size(42.dp).clip(CircleShape)
                .background(SettingsBlue.copy(alpha = 0.16f)),
            contentAlignment = Alignment.Center
        ) {
            GlyphIcon(glyph, SettingsBlue, 21.dp)
        }
        Spacer(Modifier.height(8.dp))
        Text(
            label, color = SettingsText, fontSize = 13.5.sp,
            fontWeight = FontWeight.SemiBold, maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}


/** Create type picker: primary grid + More (v4.2.63). */
@Composable
internal fun QrCreateTypeGrid(
    onCreate: (QrContentType) -> Unit
) {
    var showMore by remember { mutableStateOf(false) }
    Column(
        Modifier.padding(horizontal = 20.dp, vertical = 8.dp)
            .padding(bottom = 24.dp)
    ) {
        Text(
            "Create QR", fontSize = 18.sp,
            fontWeight = FontWeight.Bold, color = SettingsText
        )
        Spacer(Modifier.height(14.dp))
        QrFlowLogic.primaryTypes.chunked(3)
            .forEachIndexed { rowIndex, rowTypes ->
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                rowTypes.forEachIndexed { colIndex, type ->
                    QrTypeTile(
                        type.label, QrFlowLogic.glyphFor(type),
                        Modifier.weight(1f),
                        enterIndex = rowIndex * 3 + colIndex
                    ) { onCreate(type) }
                }
            }
            Spacer(Modifier.height(10.dp))
        }
        Row(
            Modifier.fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .semantics { role = Role.Button }
                .motionClickable(0.98f) { showMore = !showMore }
                .padding(vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            Text(
                if (showMore) "Less" else "More",
                color = SettingsBlue, fontSize = 14.5.sp,
                fontWeight = FontWeight.Bold
            )
            Spacer(Modifier.width(4.dp))
            val rot by animateFloatAsState(
                if (showMore) 180f else 0f,
                IslandMotion.glide(), label = "moreChevron"
            )
            Box(Modifier.graphicsLayer { rotationZ = rot }) {
                GlyphIcon(Glyph.CHEVRON_DOWN, SettingsBlue, 18.dp)
            }
        }
        AnimatedVisibility(
            visible = showMore,
            enter = MotionUi.expandEnter(
                    rememberMotionReduced()
                ),
            exit = MotionUi.expandExit(
                    rememberMotionReduced()
                )
        ) {
            Column {
                Spacer(Modifier.height(4.dp))
                Row(
                    horizontalArrangement =
                        Arrangement.spacedBy(10.dp)
                ) {
                    QrFlowLogic.moreTypes
                        .forEachIndexed { i, type ->
                        QrTypeTile(
                            type.label,
                            QrFlowLogic.glyphFor(type),
                            Modifier.weight(1f),
                            enterIndex = i
                        ) { onCreate(type) }
                    }
                }
            }
        }
    }
}

@Composable
private fun LibraryCategoryChip(
    label: String, selected: Boolean, onClick: () -> Unit
) {
    val chipBg by animateColorAsState(
        if (selected) SettingsBlue else SettingsChipBg,
        IslandMotion.glide(), label = "libChipBg"
    )
    val chipText by animateColorAsState(
        if (selected) Color.White else SettingsText,
        IslandMotion.glide(), label = "libChipText"
    )
    Box(
        Modifier.motionSelected(selected, 1.04f)
            .clip(RoundedCornerShape(50))
            .background(chipBg)
            .semantics {
                role = Role.Button
                contentDescription = "Category $label"
            }
            .motionClickable(0.94f) { onClick() }
            .padding(horizontal = 14.dp, vertical = 8.dp)
    ) {
        Text(
            label,
            color = chipText,
            fontSize = 13.5.sp, fontWeight = FontWeight.Bold,
            maxLines = 1, overflow = TextOverflow.Ellipsis
        )
    }
}

/**
 * Manage user categories: create / rename / delete freely.
 * Deleting unassigns its QRs, never deletes them.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun QrCategoriesSheet(
    categories: List<QrCategory>,
    qrs: List<SavedQr>,
    onDismiss: () -> Unit,
    onChange: (List<QrCategory>, List<SavedQr>?) -> Unit
) {
    var newName by remember { mutableStateOf("") }
    var renameId by remember { mutableStateOf<String?>(null) }
    var renameText by remember { mutableStateOf("") }
    var deleteId by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(
            skipPartiallyExpanded = true
        ),
        containerColor = SettingsBg,
        contentColor = SettingsText
    ) {
        Column(
            Modifier.padding(horizontal = 20.dp, vertical = 8.dp)
                .padding(bottom = 24.dp)
        ) {
            Text(
                "Categories", fontSize = 18.sp,
                fontWeight = FontWeight.Bold, color = SettingsText
            )
            Spacer(Modifier.height(6.dp))
            Text(
                "Make your own, like Payment or Contact.",
                color = SettingsMuted, fontSize = 13.5.sp
            )
            Spacer(Modifier.height(14.dp))
            categories.forEachIndexed { index, cat ->
                val count = qrs.count { it.categoryId == cat.id }
                Row(
                    Modifier.motionEnter(index = index)
                        .fillMaxWidth()
                        .padding(vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            cat.name, color = SettingsText,
                            fontSize = 15.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            if (count == 1) "1 QR"
                            else "$count QRs",
                            color = SettingsMuted, fontSize = 12.5.sp
                        )
                    }
                    TextButton(onClick = {
                        renameId = cat.id
                        renameText = cat.name
                        error = null
                    }) { Text("Rename") }
                    TextButton(onClick = {
                        deleteId = cat.id
                    }) { Text("Delete") }
                }
            }
            AnimatedVisibility(
                visible = renameId != null,
                enter = MotionUi.expandEnter(
                    rememberMotionReduced()
                ),
                exit = MotionUi.expandExit(
                    rememberMotionReduced()
                )
            ) {
              Column {
                Spacer(Modifier.height(8.dp))
                SettingsSearchField(
                    renameText, "Category name"
                ) { renameText = it }
                Row(
                    horizontalArrangement =
                        Arrangement.spacedBy(10.dp)
                ) {
                    TextButton(onClick = {
                        val next = QrCategoryLogic.rename(
                            categories, renameId!!, renameText
                        )
                        if (next == null) {
                            error = QrCategoryLogic.nameError(
                                renameText, categories, renameId
                            ) ?: "Could not rename"
                        } else {
                            onChange(next, null)
                            renameId = null
                            error = null
                        }
                    }) { Text("Save name") }
                    TextButton(onClick = {
                        renameId = null; error = null
                    }) { Text("Cancel") }
                }
              }
            }
            Spacer(Modifier.height(12.dp))
            SettingsSearchField(
                newName, "New category"
            ) { newName = it }
            Spacer(Modifier.height(8.dp))
            PrimaryButton("Add category", 48) {
                val cat = QrCategoryLogic.create(
                    categories, newName,
                    System.currentTimeMillis()
                )
                if (cat == null) {
                    error = QrCategoryLogic.nameError(
                        newName, categories
                    ) ?: "Could not add"
                } else {
                    onChange(categories + cat, null)
                    newName = ""
                    error = null
                }
            }
            AnimatedVisibility(
                visible = error != null,
                enter = MotionUi.expandEnter(
                    rememberMotionReduced()
                ),
                exit = MotionUi.expandExit(
                    rememberMotionReduced()
                )
            ) {
                Column {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        error ?: "", color = Color(0xFFFF453A),
                        fontSize = 13.sp
                    )
                }
            }
        }
    }
    if (deleteId != null) {
        val cat = categories.firstOrNull { it.id == deleteId }
        AlertDialog(
            onDismissRequest = { deleteId = null },
            title = { Text("Delete category?") },
            text = {
                Text(
                    (cat?.name ?: "") +
                        " will be removed. Its QRs stay."
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    val (nextCats, nextQrs) =
                        QrCategoryLogic.delete(
                            categories, qrs, deleteId!!
                        )
                    onChange(nextCats, nextQrs)
                    deleteId = null
                }) { Text("Delete") }
            },
            dismissButton = {
                TextButton(onClick = { deleteId = null }) {
                    Text("Cancel")
                }
            }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun QrLibraryPage(onBack: () -> Unit) {
    val context = LocalContext.current
    var library by remember { mutableStateOf(QrLibrary.load()) }
    var editing by remember { mutableStateOf<SavedQr?>(null) }
    var isNew by remember { mutableStateOf(false) }
    var showCreate by remember { mutableStateOf(false) }
    var showAdd by remember { mutableStateOf(false) }
    var showPaste by remember { mutableStateOf(false) }
    var checkingId by remember { mutableStateOf<String?>(null) }
    var categories by remember {
        mutableStateOf(QrLibrary.categories())
    }
    var filterId by remember { mutableStateOf<String?>(null) }
    var showCategories by remember { mutableStateOf(false) }

    fun persist(list: List<SavedQr>) {
        library = list
        QrLibrary.save(list)
    }

    /** Quick show: same offline self-check as the editor. */
    fun showInIsland(qr: SavedQr) {
        if (checkingId != null) return
        val error = QrStudio.errorFor(qr)
        if (error != null) {
            ImportantPopupHub.show(
                context, "qr-invalid", "Check this QR", error
            )
            return
        }
        checkingId = qr.id
        QrStudio.selfCheck(context, qr) { ok ->
            checkingId = null
            if (ok) {
                Prefs.qrSelectedId = qr.id
                V449Cards.showQrInIsland(context, qr.id)
            } else {
                ImportantPopupHub.show(
                    context, "qr-unscannable",
                    "This QR may not scan",
                    "Change the colours, shape or logo, " +
                        "then try again."
                )
            }
        }
    }

    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val bitmap = QrStudio.decodeUri(context, uri, 1600)
        val fileName = QrStudio.importImageFile(
            context, uri, "import"
        )
        if (bitmap == null || fileName == null) {
            ImportantPopupHub.show(
                context, "qr-import-fail", "Could not add QR",
                "That image could not be read. " +
                    "Try another image."
            )
            return@rememberLauncherForActivityResult
        }
        QrStudio.decodeQr(bitmap) { payload ->
            val now = System.currentTimeMillis()
            val qr = if (payload != null) {
                SavedQr(
                    id = QrStudio.newId(now, 7),
                    name = "My QR",
                    type = QrContentType.RAW,
                    fields = mapOf("text" to payload),
                    source = QrSource.IMPORTED_IMAGE,
                    updatedAt = now
                )
            } else {
                SavedQr(
                    id = QrStudio.newId(now, 8),
                    name = "My QR",
                    type = QrContentType.RAW,
                    source = QrSource.IMPORTED_IMAGE,
                    imageFile = fileName,
                    updatedAt = now
                )
            }
            if (payload != null) {
                QrStudio.deleteFile(context, fileName)
            }
            isNew = true
            editing = qr
        }
    }

    if (editing != null) {
        // Editor owns back (step back, then exit); this is a
        // fallback only, registered first so the editor's
        // handler wins while it is composed.
        BackHandler { editing = null }
        QrEditorPage(
            initial = editing!!,
            isNew = isNew,
            onBack = { editing = null },
            onSave = { saved ->
                categories = QrLibrary.categories()
                val next = if (library.any {
                        it.id == saved.id
                    }
                ) {
                    library.map {
                        if (it.id == saved.id) saved else it
                    }
                } else library + saved
                persist(next)
                Prefs.qrSelectedId = saved.id
                editing = null
            },
            onDelete = { qr ->
                QrStudio.deleteFile(context, qr.imageFile)
                QrStudio.deleteFile(context, qr.style.logoFile)
                persist(library.filter { it.id != qr.id })
                editing = null
            },
            onDuplicate = { qr ->
                val copy = QrStudio.duplicate(
                    qr, System.currentTimeMillis()
                )
                persist(library + copy)
                editing = null
            }
        )
        return
    }

    Column(
        Modifier.fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(bottom = 30.dp)
    ) {
        PageHeader("QR codes", onBack = onBack)
        if (library.isEmpty()) {
            SettingsCard {
                Column(
                    Modifier.fillMaxWidth()
                        .padding(vertical = 26.dp),
                    horizontalAlignment =
                        Alignment.CenterHorizontally
                ) {
                    Box(
                        Modifier.size(64.dp).clip(CircleShape)
                            .background(
                                SettingsBlue.copy(alpha = 0.14f)
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        GlyphIcon(Glyph.QR, SettingsBlue, 30.dp)
                    }
                    Spacer(Modifier.height(14.dp))
                    Text(
                        "No QR codes yet", color = SettingsText,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(Modifier.height(5.dp))
                    Text(
                        "Create one, or add your own.",
                        color = SettingsMuted, fontSize = 13.5.sp
                    )
                }
            }
            Spacer(Modifier.height(16.dp))
        } else {
            if (categories.isNotEmpty()) {
                Row(
                    Modifier.padding(
                        horizontal =
                            DesignTokens.PagePaddingDp.dp
                    ).horizontalScroll(rememberScrollState()),
                    horizontalArrangement =
                        Arrangement.spacedBy(8.dp)
                ) {
                    LibraryCategoryChip(
                        "All", filterId == null
                    ) { filterId = null }
                    categories.forEach { cat ->
                        LibraryCategoryChip(
                            cat.name, filterId == cat.id
                        ) { filterId = cat.id }
                    }
                    LibraryCategoryChip("Manage", false) {
                        showCategories = true
                    }
                }
                Spacer(Modifier.height(12.dp))
            }
            if (QrCategoryLogic.filter(library, filterId)
                    .isEmpty()
            ) {
                SettingsCard {
                    Text(
                        "No QR in this category yet",
                        color = SettingsMuted, fontSize = 14.sp,
                        modifier = Modifier.padding(
                            vertical = 18.dp
                        )
                    )
                }
                Spacer(Modifier.height(16.dp))
            }
            SettingsCard {
                QrCategoryLogic.filter(library, filterId)
                    .forEachIndexed { index, qr ->
                    Row(
                        Modifier.motionEnter(index = index)
                            .fillMaxWidth()
                            .semantics { role = Role.Button }
                            .motionClickable(0.99f) {
                                isNew = false
                                editing = qr
                            }
                            .padding(vertical = 10.dp),
                        verticalAlignment =
                            Alignment.CenterVertically
                    ) {
                        QrCanvasView(
                            qr, Modifier.size(54.dp),
                            showLabel = false
                        )
                        Spacer(Modifier.width(14.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                qr.name, color = SettingsText,
                                fontSize = 16.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                listOfNotNull(
                                    qr.type.label,
                                    categories.firstOrNull {
                                        it.id == qr.categoryId
                                    }?.name
                                ).joinToString(" · "),
                                color = SettingsMuted,
                                fontSize = 13.sp
                            )
                        }
                        Box(
                            Modifier.motionPulse(
                                checkingId == qr.id
                            ).size(40.dp)
                                .clip(CircleShape)
                                .background(
                                    SettingsBlue
                                        .copy(alpha = 0.14f)
                                )
                                .semantics {
                                    role = Role.Button
                                    contentDescription =
                                        "Show ${qr.name} in island"
                                }
                                .motionClickable(0.88f) {
                                    showInIsland(qr)
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            GlyphIcon(
                                Glyph.QR, SettingsBlue, 19.dp
                            )
                        }
                        Spacer(Modifier.width(6.dp))
                        GlyphIcon(
                            Glyph.CHEVRON_RIGHT,
                            SettingsChevron, 20.dp
                        )
                    }
                }
            }
            Spacer(Modifier.height(16.dp))
        }
        if (categories.isEmpty() && library.isNotEmpty()) {
            Row(
                Modifier.padding(
                    horizontal = DesignTokens.PagePaddingDp.dp
                ).padding(bottom = 12.dp)
            ) {
                LibraryCategoryChip("+ Category", false) {
                    showCategories = true
                }
            }
        }
        Row(
            Modifier.padding(
                horizontal = DesignTokens.PagePaddingDp.dp
            ),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Box(Modifier.weight(1.25f)) {
                PrimaryButton("Create QR", 52) {
                    showCreate = true
                }
            }
            Box(
                Modifier.weight(1f).height(52.dp)
                    .clip(RoundedCornerShape(50))
                    .background(SettingsChipBg)
                    .semantics { role = Role.Button }
                    .motionClickable(0.97f) { showAdd = true },
                contentAlignment = Alignment.Center
            ) {
                Text(
                    "Add my QR", color = SettingsText,
                    fontSize = 15.5.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }
    }

    if (showCategories) {
        QrCategoriesSheet(
            categories = categories,
            onDismiss = { showCategories = false },
            onChange = { nextCats, nextQrs ->
                categories = nextCats
                QrLibrary.saveCategories(nextCats)
                if (nextQrs != null) persist(nextQrs)
                if (filterId != null &&
                    nextCats.none { it.id == filterId }
                ) filterId = null
            },
            qrs = library
        )
    }
    if (showCreate) {
        ModalBottomSheet(
            onDismissRequest = { showCreate = false },
            sheetState = rememberModalBottomSheetState(
                skipPartiallyExpanded = true
            ),
            containerColor = SettingsBg,
            contentColor = SettingsText
        ) {
            QrCreateTypeGrid { type ->
                showCreate = false
                val now = System.currentTimeMillis()
                isNew = true
                editing = SavedQr(
                    id = QrStudio.newId(now, type.ordinal),
                    name = type.label,
                    type = type,
                    updatedAt = now
                )
            }
        }
    }
    if (showAdd) {
        ModalBottomSheet(
            onDismissRequest = { showAdd = false },
            sheetState = rememberModalBottomSheetState(
                skipPartiallyExpanded = true
            ),
            containerColor = SettingsBg,
            contentColor = SettingsText
        ) {
            Column(
                Modifier.padding(
                    horizontal = 20.dp, vertical = 8.dp
                ).padding(bottom = 24.dp)
            ) {
                Text(
                    "Add my QR", fontSize = 18.sp,
                    fontWeight = FontWeight.Bold,
                    color = SettingsText
                )
                Spacer(Modifier.height(14.dp))
                Row(
                    horizontalArrangement =
                        Arrangement.spacedBy(10.dp)
                ) {
                    QrTypeTile(
                        "Import image", Glyph.IMAGE,
                        Modifier.weight(1f)
                    ) {
                        showAdd = false
                        importLauncher.launch("image/*")
                    }
                    QrTypeTile(
                        "Paste content", Glyph.DOC,
                        Modifier.weight(1f)
                    ) {
                        showAdd = false
                        showPaste = true
                    }
                }
            }
        }
    }
    if (showPaste) {
        var pasted by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showPaste = false },
            title = { Text("Paste content") },
            text = {
                SettingsSearchField(
                    pasted, "QR content"
                ) { pasted = it }
            },
            confirmButton = {
                TextButton(
                    enabled = pasted.isNotBlank(),
                    onClick = {
                        showPaste = false
                        val now = System.currentTimeMillis()
                        isNew = true
                        editing = SavedQr(
                            id = QrStudio.newId(now, 9),
                            name = "My QR",
                            type = QrContentType.RAW,
                            fields = mapOf(
                                "text" to pasted.trim()
                            ),
                            source = QrSource.PASTED,
                            updatedAt = now
                        )
                    }
                ) { Text("Add") }
            },
            dismissButton = {
                TextButton(onClick = { showPaste = false }) {
                    Text("Cancel")
                }
            }
        )
    }
}

// ---- Editor (3 steps, sticky preview + CTA) ---------------

@Composable
private fun QrField(
    label: String, value: String, hint: String,
    onChange: (String) -> Unit
) {
    Text(
        label, fontSize = 13.sp,
        fontWeight = FontWeight.SemiBold, color = SettingsMuted
    )
    Spacer(Modifier.height(6.dp))
    SettingsSearchField(value, hint, onChange)
    Spacer(Modifier.height(12.dp))
}

@Composable
private fun QrSectionLabel(text: String) {
    Text(
        text, fontSize = 13.sp,
        fontWeight = FontWeight.SemiBold, color = SettingsMuted
    )
    Spacer(Modifier.height(8.dp))
}

@Composable
private fun SwatchRow(
    label: String,
    selected: Long?,
    allowNone: Boolean = false,
    onPick: (Long?) -> Unit
) {
    QrSectionLabel(label)
    Row(
        Modifier.horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        if (allowNone) {
            Box(
                Modifier.motionSelected(selected == null, 1.12f)
                    .size(38.dp).clip(CircleShape)
                    .background(SettingsChipBg)
                    .border(
                        if (selected == null) 2.dp else 1.dp,
                        if (selected == null) SettingsBlue
                        else SettingsTrack, CircleShape
                    )
                    .semantics {
                        role = Role.Button
                        contentDescription = "$label none"
                    }
                    .motionClickable(0.90f) { onPick(null) },
                contentAlignment = Alignment.Center
            ) {
                Text(
                    "–", color = SettingsMuted, fontSize = 16.sp
                )
            }
        }
        QrStudio.SWATCHES.forEach { argb ->
            Box(
                Modifier.motionSelected(selected == argb, 1.12f)
                    .size(38.dp).clip(CircleShape)
                    .background(argbColor(argb))
                    .border(
                        if (selected == argb) 2.5.dp else 1.dp,
                        if (selected == argb) SettingsBlue
                        else SettingsTrack, CircleShape
                    )
                    .semantics {
                        role = Role.Button
                        contentDescription =
                            "$label ${QrStudio.hexOf(argb)}"
                    }
                    .motionClickable(0.90f) { onPick(argb) },
                contentAlignment = Alignment.Center
            ) {
                if (selected == argb) {
                    GlyphIcon(
                        Glyph.CHECK,
                        if (QrStudio.luminance(argb) > 0.4) {
                            Color.Black
                        } else Color.White,
                        16.dp
                    )
                }
            }
        }
    }
    Spacer(Modifier.height(14.dp))
}

/** One-open design accordion group. */
@Composable
private fun QrAccordion(
    title: String,
    summary: String,
    open: Boolean,
    onToggle: () -> Unit,
    content: @Composable () -> Unit
) {
    Column {
        Row(
            Modifier.fillMaxWidth()
                .semantics {
                    role = Role.Button
                    contentDescription =
                        "$title design options"
                }
                .motionClickable(0.99f) { onToggle() }
                .padding(vertical = 13.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                title, color = SettingsText, fontSize = 15.5.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f)
            )
            AnimatedVisibility(
                visible = !open && summary.isNotBlank(),
                enter = fadeIn(),
                exit = fadeOut()
            ) {
                Row {
                    Text(
                        summary, color = SettingsMuted,
                        fontSize = 13.sp, maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(Modifier.width(8.dp))
                }
            }
            val rot by animateFloatAsState(
                if (open) 180f else 0f,
                IslandMotion.glide(), label = "accordionChevron"
            )
            Box(Modifier.graphicsLayer { rotationZ = rot }) {
                GlyphIcon(
                    Glyph.CHEVRON_DOWN, SettingsChevron, 20.dp
                )
            }
        }
        AnimatedVisibility(
            visible = open,
            enter = MotionUi.expandEnter(
                    rememberMotionReduced()
                ),
            exit = MotionUi.expandExit(
                    rememberMotionReduced()
                )
        ) {
            Column(Modifier.padding(bottom = 8.dp)) {
                content()
            }
        }
    }
}

private data class QrTemplate(
    val name: String,
    val fg: Long, val bg: Long, val fg2: Long?,
    val module: QrModuleShape, val eye: QrEyeShape,
    val eyeArgb: Long? = null
) {
    fun applyTo(style: QrStyle): QrStyle = style.copy(
        fgArgb = fg, bgArgb = bg, fg2Argb = fg2,
        moduleShape = module, eyeShape = eye,
        eyeArgb = eyeArgb
    )
    fun matches(style: QrStyle): Boolean =
        style.fgArgb == fg && style.bgArgb == bg &&
            style.fg2Argb == fg2 &&
            style.moduleShape == module &&
            style.eyeShape == eye && style.eyeArgb == eyeArgb
}

private val QR_TEMPLATES = listOf(
    QrTemplate(
        "Classic", 0xFF000000, 0xFFFFFFFF, null,
        QrModuleShape.SQUARE, QrEyeShape.SQUARE
    ),
    QrTemplate(
        "Midnight", 0xFFFFFFFF, 0xFF101014, null,
        QrModuleShape.ROUNDED, QrEyeShape.CIRCLE
    ),
    QrTemplate(
        "Ocean", 0xFF0A4D8C, 0xFFFFFFFF, 0xFF00A3A3,
        QrModuleShape.ROUNDED, QrEyeShape.ROUNDED
    ),
    QrTemplate(
        "Sunset", 0xFFC21807, 0xFFFFF3D6, 0xFFB25F00,
        QrModuleShape.ROUNDED, QrEyeShape.ROUNDED
    ),
    QrTemplate(
        "Forest", 0xFF0B7A55, 0xFFFFFFFF, null,
        QrModuleShape.DOTS, QrEyeShape.CIRCLE
    ),
    QrTemplate(
        "Royal", 0xFF5E5CE6, 0xFFFFFFFF, 0xFF8E2DE2,
        QrModuleShape.ROUNDED, QrEyeShape.CIRCLE
    ),
    QrTemplate(
        "Dots", 0xFF1C1C1E, 0xFFFFFFFF, null,
        QrModuleShape.DOTS, QrEyeShape.CIRCLE
    )
)

@Composable
private fun QrStepIndicator(
    step: Int, imageOnly: Boolean, onStep: (Int) -> Unit
) {
    val steps = QrFlowLogic.steps(imageOnly)
    val index = steps.indexOf(step).coerceAtLeast(0)
    val animated by animateFloatAsState(
        targetValue = index.toFloat(),
        animationSpec = IslandMotion.glide(),
        label = "qrStepSlide"
    )
    val density = LocalDensity.current
    BoxWithConstraints(
        Modifier.padding(
            horizontal = DesignTokens.PagePaddingDp.dp
        ).clip(RoundedCornerShape(50))
            .background(SettingsChipBg).padding(4.dp)
    ) {
        val segWidth =
            (maxWidth - 4.dp * (steps.size - 1)) / steps.size
        Box(
            Modifier.graphicsLayer {
                translationX = with(density) {
                    (segWidth + 4.dp).toPx()
                } * animated
            }.width(segWidth).height(38.dp)
                .clip(RoundedCornerShape(50))
                .background(SettingsBlue)
        )
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            steps.forEach { s ->
                val selected = s == step
                val done = s < step
                val labelColour by animateColorAsState(
                    if (selected) Color.White else SettingsMuted,
                    IslandMotion.glide(), label = "qrStepLabel"
                )
                Box(
                    Modifier.weight(1f).height(38.dp)
                        .clip(RoundedCornerShape(50))
                        .semantics {
                            role = Role.Button
                            contentDescription =
                                "${QrFlowLogic.stepLabel(s)} step"
                        }
                        .motionClickable(0.96f) { onStep(s) },
                    contentAlignment = Alignment.Center
                ) {
                    Row(
                        verticalAlignment =
                            Alignment.CenterVertically
                    ) {
                        AnimatedVisibility(
                            visible = done,
                            enter = androidx.compose.animation
                                .scaleIn(
                                    IslandMotion.pop(),
                                    initialScale = 0.4f
                                ) + fadeIn(),
                            exit = androidx.compose.animation
                                .scaleOut() + fadeOut()
                        ) {
                            Row {
                                GlyphIcon(
                                    Glyph.CHECK,
                                    if (selected) Color.White
                                    else SettingsBlue,
                                    14.dp
                                )
                                Spacer(Modifier.width(5.dp))
                            }
                        }
                        Text(
                            QrFlowLogic.stepLabel(s),
                            color = labelColour,
                            fontSize = 13.5.sp,
                            fontWeight = if (selected) {
                                FontWeight.Bold
                            } else FontWeight.SemiBold
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun QrScanStatus(error: String?, warning: String?) {
    val (text, colour, glyph) = when {
        error != null -> Triple(error, SettingsAmber, Glyph.INFO)
        warning != null ->
            Triple(warning, SettingsAmber, Glyph.INFO)
        else -> Triple(
            "Ready to scan", SettingsGreen, Glyph.CHECK
        )
    }
    val statusColour by animateColorAsState(
        colour, IslandMotion.glide(), label = "qrStatusColour"
    )
    Row(
        Modifier.clip(RoundedCornerShape(50))
            .background(statusColour.copy(alpha = 0.14f))
            .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        val motionReduced = rememberMotionReduced()
        AnimatedContent(
            targetState = glyph to text,
            transitionSpec = {
                MotionUi.panelEnter(motionReduced) togetherWith
                    MotionUi.panelExit(motionReduced)
            },
            label = "qrScanStatus"
        ) { (g, t) ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                GlyphIcon(g, statusColour, 14.dp)
                Spacer(Modifier.width(6.dp))
                Text(
                    t, color = statusColour, fontSize = 12.5.sp,
                    fontWeight = FontWeight.SemiBold, maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun QrSummaryRow(
    label: String, value: String, enterIndex: Int = 0
) {
    Row(
        Modifier.motionEnter(index = enterIndex)
            .fillMaxWidth().padding(vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            label, color = SettingsMuted, fontSize = 13.5.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.width(92.dp)
        )
        Text(
            value, color = SettingsText, fontSize = 14.5.sp,
            fontWeight = FontWeight.Medium, maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
    }
}

/** Safe one-line content summary (never a password). */
private fun qrContentSummary(qr: SavedQr): String {
    fun f(key: String) = qr.fields[key]?.trim() ?: ""
    val value = when (qr.type) {
        QrContentType.WIFI -> f("ssid")
        QrContentType.UPI -> f("upiId")
        QrContentType.URL -> f("url")
        QrContentType.CONTACT ->
            f("name").ifBlank { f("phone") }
        QrContentType.PHONE, QrContentType.SMS -> f("phone")
        QrContentType.EMAIL -> f("email")
        QrContentType.LOCATION ->
            f("label").ifBlank {
                listOf(f("lat"), f("lng"))
                    .filter { it.isNotBlank() }
                    .joinToString(", ")
            }
        QrContentType.TEXT, QrContentType.RAW -> f("text")
    }
    return value.ifBlank {
        if (qr.isImageOnly) "Original image" else "—"
    }
}

@Composable
internal fun QrEditorPage(
    initial: SavedQr,
    isNew: Boolean,
    onBack: () -> Unit,
    onSave: (SavedQr) -> Unit,
    onDelete: (SavedQr) -> Unit,
    onDuplicate: (SavedQr) -> Unit,
    initialStep: Int = QrFlowLogic.STEP_CONTENT
) {
    val context = LocalContext.current
    var draft by remember(initial.id) { mutableStateOf(initial) }
    var confirmDelete by remember { mutableStateOf(false) }
    var checking by remember { mutableStateOf(false) }
    var step by remember(initial.id) {
        mutableIntStateOf(
            QrFlowLogic.normalise(
                initialStep, initial.isImageOnly
            )
        )
    }
    var categories by remember(initial.id) {
        mutableStateOf(QrLibrary.categories())
    }
    var openGroup by remember(initial.id) {
        mutableStateOf("Templates")
    }
    var fgHex by remember(initial.id) {
        mutableStateOf(QrStudio.hexOf(initial.style.fgArgb))
    }
    var bgHex by remember(initial.id) {
        mutableStateOf(QrStudio.hexOf(initial.style.bgArgb))
    }
    // One scroll position per step, kept while switching.
    val contentScroll = rememberScrollState()
    val designScroll = rememberScrollState()
    val finishScroll = rememberScrollState()

    fun setField(key: String, value: String) {
        draft = draft.copy(
            fields = draft.fields + (key to value)
        )
    }
    fun setStyle(style: QrStyle) {
        draft = draft.copy(style = style)
        fgHex = QrStudio.hexOf(style.fgArgb)
        bgHex = QrStudio.hexOf(style.bgArgb)
    }
    fun field(key: String): String = draft.fields[key] ?: ""

    fun goBack() {
        val prev = QrFlowLogic.previous(step, draft.isImageOnly)
        if (prev != null) step = prev else onBack()
    }
    BackHandler { goBack() }

    val logoLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val name = QrStudio.importImageFile(
            context, uri, "logo"
        )
        if (name == null) {
            ImportantPopupHub.show(
                context, "qr-logo-fail", "Could not add logo",
                "That image could not be read."
            )
        } else {
            setStyle(draft.style.copy(logoFile = name))
        }
    }

    fun checked(action: (SavedQr) -> Unit) {
        val error = QrStudio.errorFor(draft)
        if (error != null) {
            ImportantPopupHub.show(
                context, "qr-invalid", "Check this QR", error
            )
            return
        }
        checking = true
        QrStudio.selfCheck(context, draft) { ok ->
            checking = false
            if (ok) {
                action(
                    draft.copy(
                        updatedAt = System.currentTimeMillis()
                    )
                )
            } else {
                ImportantPopupHub.show(
                    context, "qr-unscannable",
                    "This QR may not scan",
                    "Change the colours, shape or logo, " +
                        "then try again."
                )
            }
        }
    }

    val imeVisible = WindowInsets.ime
        .getBottom(LocalDensity.current) > 0
    val previewSize by animateDpAsState(
        if (imeVisible) 118.dp else 180.dp,
        IslandMotion.glide(), label = "qrPreviewSize"
    )

    Column(
        Modifier.fillMaxSize().background(SettingsBg)
            .imePadding()
    ) {
        // ---- Sticky header: title + live preview + steps --
        Row(
            Modifier.padding(
                start = DesignTokens.PagePaddingDp.dp,
                end = DesignTokens.PagePaddingDp.dp,
                top = 44.dp
            ),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                Modifier.size(42.dp).clip(CircleShape)
                    .background(SettingsDisc)
                    .semantics {
                        role = Role.Button
                        contentDescription = "Back"
                    }
                    .motionClickable(0.90f) { goBack() },
                contentAlignment = Alignment.Center
            ) {
                GlyphIcon(
                    Glyph.ARROW_BACK, SettingsDiscGlyph, 21.dp
                )
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    if (isNew) "Create QR"
                    else draft.name.ifBlank { "QR" },
                    color = SettingsText, fontSize = 21.sp,
                    fontWeight = FontWeight.Bold, maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    draft.type.label, color = SettingsMuted,
                    fontSize = 13.sp
                )
            }
        }
        Spacer(Modifier.height(12.dp))
        Column(
            Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            // Live WYSIWYG: the exact production render.
            Box(
                Modifier.motionEnter()
                    .clip(RoundedCornerShape(26.dp))
                    .background(SettingsChipBg)
                    .padding(8.dp)
            ) {
                QrCanvasView(draft, Modifier.size(previewSize))
            }
            Spacer(Modifier.height(9.dp))
            QrScanStatus(
                QrStudio.errorFor(draft),
                QrStudio.warningFor(draft)
            )
        }
        Spacer(Modifier.height(12.dp))
        QrStepIndicator(step, draft.isImageOnly) { step = it }
        Spacer(Modifier.height(14.dp))

        // ---- Scrolling step body --------------------------
        Box(Modifier.weight(1f)) {
            val motionReduced = rememberMotionReduced()
            AnimatedContent(
                targetState = step,
                transitionSpec = {
                    val dir = if (targetState >= initialState) {
                        1
                    } else -1
                    MotionUi.pageEnter(
                        dir, fraction = 4,
                        reduced = motionReduced
                    ) togetherWith MotionUi.pageExit(
                        dir, fraction = 4,
                        reduced = motionReduced
                    )
                },
                label = "qrStep"
            ) { current ->
                Column(
                    Modifier.fillMaxSize().verticalScroll(
                        when (current) {
                            QrFlowLogic.STEP_DESIGN ->
                                designScroll
                            QrFlowLogic.STEP_FINISH ->
                                finishScroll
                            else -> contentScroll
                        }
                    ).padding(bottom = 18.dp)
                ) {
                    when (current) {
                        QrFlowLogic.STEP_CONTENT ->
                            QrContentStep(
                                draft = draft,
                                field = ::field,
                                onName = {
                                    draft = draft.copy(name = it)
                                },
                                onField = ::setField,
                                categories = categories,
                                onCategory = { id ->
                                    draft = draft.copy(
                                        categoryId = id
                                    )
                                },
                                onCreateCategory = { name ->
                                    val cat = QrCategoryLogic
                                        .create(
                                            categories, name,
                                            System
                                                .currentTimeMillis()
                                        )
                                    if (cat != null) {
                                        categories =
                                            categories + cat
                                        QrLibrary.saveCategories(
                                            categories
                                        )
                                        draft = draft.copy(
                                            categoryId = cat.id
                                        )
                                    }
                                    cat != null
                                }
                            )
                        QrFlowLogic.STEP_DESIGN ->
                            QrDesignStep(
                                draft = draft,
                                openGroup = openGroup,
                                onOpenGroup = {
                                    openGroup =
                                        if (openGroup == it) ""
                                        else it
                                },
                                fgHex = fgHex,
                                bgHex = bgHex,
                                onFgHex = { value ->
                                    fgHex = value
                                    QrStudio.parseHex(value)
                                        ?.let { argb ->
                                            draft = draft.copy(
                                                style = draft.style
                                                    .copy(
                                                        fgArgb = argb
                                                    )
                                            )
                                        }
                                },
                                onBgHex = { value ->
                                    bgHex = value
                                    QrStudio.parseHex(value)
                                        ?.let { argb ->
                                            draft = draft.copy(
                                                style = draft.style
                                                    .copy(
                                                        bgArgb = argb
                                                    )
                                            )
                                        }
                                },
                                onStyle = ::setStyle,
                                onLogo = {
                                    if (draft.style
                                            .logoFile == null
                                    ) {
                                        logoLauncher
                                            .launch("image/*")
                                    } else {
                                        setStyle(
                                            draft.style.copy(
                                                logoFile = null
                                            )
                                        )
                                    }
                                }
                            )
                        else -> QrFinishStep(
                            draft = draft,
                            isNew = isNew,
                            checking = checking,
                            onShowInIsland = {
                                checked { saved ->
                                    onSave(saved)
                                    V449Cards.showQrInIsland(
                                        context, saved.id
                                    )
                                }
                            },
                            onShare = {
                                checked { saved ->
                                    shareQrPng(context, saved)
                                }
                            },
                            onDuplicate = {
                                onDuplicate(draft)
                            },
                            onDelete = { confirmDelete = true }
                        )
                    }
                }
            }
        }

        // ---- Sticky bottom CTA ----------------------------
        Row(
            Modifier.padding(
                horizontal = DesignTokens.PagePaddingDp.dp,
                vertical = 10.dp
            ).padding(bottom = 14.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (step != QrFlowLogic.STEP_CONTENT) {
                Box(
                    Modifier.weight(0.85f).height(52.dp)
                        .clip(RoundedCornerShape(50))
                        .background(SettingsChipBg)
                        .semantics { role = Role.Button }
                        .motionClickable(0.97f) { goBack() },
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        "Back", color = SettingsText,
                        fontSize = 15.5.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
            Box(Modifier.weight(1.4f)) {
                if (step == QrFlowLogic.STEP_FINISH) {
                    PrimaryButton(
                        if (checking) "Checking…" else "Save",
                        52
                    ) {
                        if (!checking) checked { onSave(it) }
                    }
                } else {
                    // Continue is never gated on validity:
                    // the status chip + Finish popup guide.
                    PrimaryButton("Continue", 52) {
                        QrFlowLogic.next(step, draft.isImageOnly)
                            ?.let { step = it }
                    }
                }
            }
        }
    }
    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Delete this QR?") },
            text = { Text(draft.name) },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    onDelete(draft)
                }) { Text("Delete") }
            },
            dismissButton = {
                TextButton(onClick = {
                    confirmDelete = false
                }) { Text("Cancel") }
            }
        )
    }
}

@Composable
private fun QrContentStep(
    draft: SavedQr,
    field: (String) -> String,
    onName: (String) -> Unit,
    onField: (String, String) -> Unit,
    categories: List<QrCategory> = emptyList(),
    onCategory: (String?) -> Unit = {},
    onCreateCategory: (String) -> Boolean = { false }
) {
    var showNewCategory by remember { mutableStateOf(false) }
    var newCategoryName by remember { mutableStateOf("") }
    var categoryError by remember { mutableStateOf<String?>(null) }
    SettingsCard {
        Column(Modifier.padding(vertical = 12.dp)) {
            QrField("Name", draft.name, "Name", onName)
            when (draft.type) {
                QrContentType.TEXT, QrContentType.RAW ->
                    QrField(
                        "Content", field("text"), "Text"
                    ) { onField("text", it) }
                QrContentType.URL -> QrField(
                    "Link", field("url"), "example.com"
                ) { onField("url", it) }
                QrContentType.WIFI -> {
                    QrField(
                        "Wi-Fi name", field("ssid"), "Network"
                    ) { onField("ssid", it) }
                    QrField(
                        "Password", field("password"), "Password"
                    ) { onField("password", it) }
                    GlassSegmented(
                        listOf("WPA", "WEP", "Open"),
                        when (field("security")) {
                            "WEP" -> "WEP"
                            "NOPASS" -> "Open"
                            else -> "WPA"
                        }
                    ) { label ->
                        onField(
                            "security",
                            when (label) {
                                "WEP" -> "WEP"
                                "Open" -> "NOPASS"
                                else -> "WPA"
                            }
                        )
                    }
                    Spacer(Modifier.height(6.dp))
                    SettingsRow(
                        "Hidden network",
                        trailing = {
                            BlueSwitch(
                                field("hidden") == "true"
                            ) {
                                onField("hidden", it.toString())
                            }
                        }
                    )
                }
                QrContentType.UPI -> {
                    QrField(
                        "UPI ID", field("upiId"), "name@bank"
                    ) { onField("upiId", it) }
                    QrField(
                        "Your name", field("name"), "Name"
                    ) { onField("name", it) }
                    QrField(
                        "Amount (optional)", field("amount"), "₹"
                    ) { onField("amount", it) }
                    QrField(
                        "Note (optional)", field("note"), "Note"
                    ) { onField("note", it) }
                }
                QrContentType.CONTACT -> {
                    QrField(
                        "Name", field("name"), "Name"
                    ) { onField("name", it) }
                    QrField(
                        "Phone", field("phone"), "+91…"
                    ) { onField("phone", it) }
                    QrField(
                        "Email", field("email"), "Email"
                    ) { onField("email", it) }
                    QrField(
                        "Company (optional)", field("org"),
                        "Company"
                    ) { onField("org", it) }
                }
                QrContentType.PHONE -> QrField(
                    "Phone", field("phone"), "+91…"
                ) { onField("phone", it) }
                QrContentType.EMAIL -> {
                    QrField(
                        "Email", field("email"), "Email"
                    ) { onField("email", it) }
                    QrField(
                        "Subject (optional)", field("subject"),
                        "Subject"
                    ) { onField("subject", it) }
                    QrField(
                        "Message (optional)", field("body"),
                        "Message"
                    ) { onField("body", it) }
                }
                QrContentType.SMS -> {
                    QrField(
                        "Phone", field("phone"), "+91…"
                    ) { onField("phone", it) }
                    QrField(
                        "Message", field("message"), "Message"
                    ) { onField("message", it) }
                }
                QrContentType.LOCATION -> {
                    QrField(
                        "Latitude", field("lat"), "28.6139"
                    ) { onField("lat", it) }
                    QrField(
                        "Longitude", field("lng"), "77.2090"
                    ) { onField("lng", it) }
                    QrField(
                        "Label (optional)", field("label"),
                        "Place"
                    ) { onField("label", it) }
                }
            }
            Spacer(Modifier.height(14.dp))
            QrSectionLabel("Category")
            Spacer(Modifier.height(8.dp))
            Row(
                Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                LibraryCategoryChip(
                    "None", draft.categoryId == null
                ) { onCategory(null) }
                categories.forEach { cat ->
                    LibraryCategoryChip(
                        cat.name, draft.categoryId == cat.id
                    ) { onCategory(cat.id) }
                }
                LibraryCategoryChip("+ New", false) {
                    showNewCategory = true
                }
            }
        }
    }
    if (showNewCategory) {
        AlertDialog(
            onDismissRequest = { showNewCategory = false },
            title = { Text("New category") },
            text = {
                Column {
                    SettingsSearchField(
                        newCategoryName, "Like Payment"
                    ) { newCategoryName = it }
                    if (categoryError != null) {
                        Spacer(Modifier.height(8.dp))
                        Text(
                            categoryError!!,
                            color = Color(0xFFFF453A),
                            fontSize = 13.sp
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    if (onCreateCategory(newCategoryName)) {
                        showNewCategory = false
                        newCategoryName = ""
                        categoryError = null
                    } else {
                        categoryError = QrCategoryLogic
                            .nameError(newCategoryName, categories)
                            ?: "Could not add"
                    }
                }) { Text("Add") }
            },
            dismissButton = {
                TextButton(onClick = {
                    showNewCategory = false
                    categoryError = null
                }) { Text("Cancel") }
            }
        )
    }
}

@Composable
private fun QrDesignStep(
    draft: SavedQr,
    openGroup: String,
    onOpenGroup: (String) -> Unit,
    fgHex: String,
    bgHex: String,
    onFgHex: (String) -> Unit,
    onBgHex: (String) -> Unit,
    onStyle: (QrStyle) -> Unit,
    onLogo: () -> Unit
) {
    val style = draft.style
    SettingsCard {
        Column(Modifier.padding(vertical = 4.dp)) {
            QrAccordion(
                "Templates",
                QR_TEMPLATES.firstOrNull { it.matches(style) }
                    ?.name ?: "Custom",
                openGroup == "Templates",
                { onOpenGroup("Templates") }
            ) {
                Row(
                    Modifier.horizontalScroll(
                        rememberScrollState()
                    ),
                    horizontalArrangement =
                        Arrangement.spacedBy(12.dp)
                ) {
                    QR_TEMPLATES.forEachIndexed { i, template ->
                        val selected = template.matches(style)
                        Column(
                            Modifier.motionEnter(index = i),
                            horizontalAlignment =
                                Alignment.CenterHorizontally
                        ) {
                            Box(
                                Modifier.motionSelected(
                                    selected, 1.03f
                                ).clip(
                                    RoundedCornerShape(16.dp)
                                ).border(
                                    if (selected) 2.5.dp
                                    else 1.dp,
                                    if (selected) SettingsBlue
                                    else SettingsTrack,
                                    RoundedCornerShape(16.dp)
                                ).semantics {
                                    role = Role.Button
                                    contentDescription =
                                        "${template.name} template"
                                }.motionClickable(0.96f) {
                                    onStyle(
                                        template.applyTo(style)
                                    )
                                }.padding(3.dp)
                            ) {
                                QrCanvasView(
                                    draft.copy(
                                        style =
                                            template.applyTo(style)
                                    ),
                                    Modifier.size(74.dp),
                                    showLabel = false
                                )
                            }
                            Spacer(Modifier.height(6.dp))
                            val templateColour by
                                animateColorAsState(
                                    if (selected) SettingsBlue
                                    else SettingsMuted,
                                    IslandMotion.glide(),
                                    label = "templateLabel"
                                )
                            Text(
                                template.name,
                                color = templateColour,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }
                Spacer(Modifier.height(6.dp))
            }
            QrAccordion(
                "Colour",
                QrStudio.hexOf(style.fgArgb),
                openGroup == "Colour",
                { onOpenGroup("Colour") }
            ) {
                SwatchRow("Colour", style.fgArgb) { picked ->
                    if (picked != null) {
                        onStyle(style.copy(fgArgb = picked))
                    }
                }
                QrField("Colour hex", fgHex, "#000000", onFgHex)
                SwatchRow("Background", style.bgArgb) { picked ->
                    if (picked != null) {
                        onStyle(style.copy(bgArgb = picked))
                    }
                }
                QrField(
                    "Background hex", bgHex, "#FFFFFF", onBgHex
                )
                SwatchRow(
                    "Gradient", style.fg2Argb, allowNone = true
                ) { picked ->
                    onStyle(style.copy(fg2Argb = picked))
                }
                SwatchRow(
                    "Eye colour", style.eyeArgb,
                    allowNone = true
                ) { picked ->
                    onStyle(style.copy(eyeArgb = picked))
                }
            }
            QrAccordion(
                "Shape",
                "${style.moduleShape.label} · " +
                    style.eyeShape.label,
                openGroup == "Shape",
                { onOpenGroup("Shape") }
            ) {
                QrSectionLabel("Modules")
                GlassSegmented(
                    QrModuleShape.entries.map { it.label },
                    style.moduleShape.label
                ) { label ->
                    onStyle(
                        style.copy(
                            moduleShape = QrModuleShape.entries
                                .first { it.label == label }
                        )
                    )
                }
                Spacer(Modifier.height(14.dp))
                QrSectionLabel("Eyes")
                GlassSegmented(
                    QrEyeShape.entries.map { it.label },
                    style.eyeShape.label
                ) { label ->
                    onStyle(
                        style.copy(
                            eyeShape = QrEyeShape.entries
                                .first { it.label == label }
                        )
                    )
                }
                Spacer(Modifier.height(8.dp))
            }
            QrAccordion(
                "Logo",
                if (style.logoFile == null) "None" else "On",
                openGroup == "Logo",
                { onOpenGroup("Logo") }
            ) {
                SettingsRow(
                    if (style.logoFile == null) "Add logo"
                    else "Remove logo",
                    subtitle = if (style.logoFile == null) {
                        "Centre logo, scan-safe size"
                    } else "Correction is H with a logo",
                    onClick = onLogo
                )
            }
            QrAccordion(
                "Frame",
                style.label.trim().ifBlank {
                    "Quiet zone ${style.quietZone}"
                },
                openGroup == "Frame",
                { onOpenGroup("Frame") }
            ) {
                QrField(
                    "Label below QR", style.label, "Scan me"
                ) { onStyle(style.copy(label = it)) }
                QrSectionLabel("Quiet zone")
                GlassSegmented(
                    listOf("2", "3", "4", "5", "6"),
                    style.quietZone.toString()
                ) { label ->
                    onStyle(
                        style.copy(quietZone = label.toInt())
                    )
                }
                Spacer(Modifier.height(8.dp))
            }
            QrAccordion(
                "Advanced",
                "${style.effectiveEc.label} · " +
                    "${style.exportSizePx}px",
                openGroup == "Advanced",
                { onOpenGroup("Advanced") }
            ) {
                QrSectionLabel("Error correction")
                GlassSegmented(
                    QrEcLevel.entries.map { it.label },
                    style.effectiveEc.label
                ) { label ->
                    onStyle(
                        style.copy(
                            ecLevel = QrEcLevel.entries
                                .first { it.label == label }
                        )
                    )
                }
                if (style.logoFile != null) {
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "Logo on: correction is H.",
                        color = SettingsMuted, fontSize = 12.sp
                    )
                }
                Spacer(Modifier.height(14.dp))
                QrSectionLabel("Export size")
                GlassSegmented(
                    listOf("512", "1024", "2048"),
                    style.exportSizePx.toString()
                ) { label ->
                    onStyle(
                        style.copy(exportSizePx = label.toInt())
                    )
                }
                Spacer(Modifier.height(8.dp))
            }
        }
    }
}

@Composable
private fun QrFinishStep(
    draft: SavedQr,
    isNew: Boolean,
    checking: Boolean,
    onShowInIsland: () -> Unit,
    onShare: () -> Unit,
    onDuplicate: () -> Unit,
    onDelete: () -> Unit
) {
    SettingsCard {
        Column(Modifier.padding(vertical = 8.dp)) {
            QrSummaryRow(
                "Name", draft.name.ifBlank { "—" }, enterIndex = 0
            )
            QrSummaryRow("Type", draft.type.label, enterIndex = 1)
            QrSummaryRow(
                "Content", qrContentSummary(draft), enterIndex = 2
            )
            if (!draft.isImageOnly) {
                QrSummaryRow(
                    "Design",
                    "${QrStudio.hexOf(draft.style.fgArgb)} · " +
                        draft.style.moduleShape.label +
                        if (draft.style.logoFile != null) {
                            " · Logo"
                        } else "",
                    enterIndex = 3
                )
                QrSummaryRow(
                    "Export", "${draft.style.exportSizePx}px",
                    enterIndex = 4
                )
            }
        }
    }
    Spacer(Modifier.height(14.dp))
    SettingsCard {
        SettingsRow(
            if (checking) "Checking…" else "Show in island",
            onClick = onShowInIsland
        )
        SettingsRow("Share PNG", onClick = onShare)
        if (!isNew) {
            SettingsRow("Duplicate", onClick = onDuplicate)
            SettingsRow("Delete", onClick = onDelete)
        }
    }
}

private fun shareQrPng(
    context: android.content.Context, qr: SavedQr
) {
    try {
        val logo = QrStudio.loadBitmapFile(
            context, qr.style.logoFile
        )
        val bitmap: Bitmap? = if (qr.isImageOnly) {
            QrStudio.loadBitmapFile(context, qr.imageFile)
        } else {
            QrStudio.renderBitmap(
                qr, qr.style.exportSizePx, logo
            )
        }
        if (bitmap == null) throw IllegalStateException("render")
        val dir = File(context.cacheDir, "qr")
            .apply { mkdirs() }
        val file = File(
            dir,
            qr.name.replace(Regex("[^A-Za-z0-9_-]"), "_") +
                ".png"
        )
        FileOutputStream(file).use { out ->
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
        }
        val uri = FileProvider.getUriForFile(
            context, "${context.packageName}.scannerfiles", file
        )
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "image/png"
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        BalLaunch.startActivity(
            context,
            Intent.createChooser(send, "Share QR")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        )
    } catch (e: Exception) {
        ImportantPopupHub.show(
            context, "qr-share-fail", "Could not share QR",
            "Try again."
        )
    }
}

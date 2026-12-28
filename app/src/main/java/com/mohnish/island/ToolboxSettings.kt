package com.mohnish.island

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.StartOffset
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animateOffsetAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.roundToInt

// Library + Toolbox tabs, Countdown subpage. Minimalist:
// Library is the in-app file manager (Storage / Saved
// pins / Bin only); Toolbox is preview, tools
// and tool settings (Pomodoro presets, countdown). Prefs
// are read into remember snapshots, never on every
// recomposition.

/** Pure decisions for the Toolbox tab (unit-tested). */
object ToolboxSettingsLogic {
    /** One scan as Storage sees it (copies grouped). */
    data class ScanShape(
        val uris: List<String>,
        val thumbIsImage: Boolean,
        val isPdf: Boolean
    )

    /**
     * Rows in Storage "All", mirroring the HUD derivation:
     * a scan with an image copy and a PDF is two rows;
     * link pins dedupe by URL; a document pin/ref that is
     * the same file as a scan adds no row; plain notes are
     * not Storage.
     */
    fun storageCount(
        scans: List<ScanShape>,
        pins: List<String>,
        refs: List<StorageLogic.Entry>
    ): Int {
        var count = scans.count { it.thumbIsImage } +
            scans.count { it.isPdf }
        val seenUrls = mutableSetOf<String>()
        for (pin in pins) {
            when (StorageLogic.classifyPin(pin)) {
                StorageLogic.PinKind.LINK -> {
                    val url = StorageLogic.extractUrl(pin)
                    if (url != null && seenUrls.add(url)) count++
                }
                StorageLogic.PinKind.DOCUMENT -> {
                    val uri = StorageLogic.extractUri(pin)
                    if (uri == null ||
                        scans.none { uri in it.uris }
                    ) count++
                }
                StorageLogic.PinKind.NOTE -> { /* not Storage */ }
            }
        }
        for (ref in refs) {
            when (StorageLogic.tabOf(ref.kind)) {
                StorageLogic.Tab.LINKS ->
                    if (seenUrls.add(ref.ref)) count++
                else ->
                    if (scans.none { ref.ref in it.uris }) count++
            }
        }
        return count
    }

    /** Unified Bin rows: binned scans + binned link/doc
     *  pins (plain-note pins bin inside Saved pins). */
    fun binCount(scanBinCount: Int, pinBin: List<String>): Int =
        scanBinCount + pinBin.count {
            StorageLogic.classifyPin(it) !=
                StorageLogic.PinKind.NOTE
        }

    /** Drag reorder: move [from] to [to], clamped. */
    fun movedTo(
        list: List<String>, from: Int, to: Int
    ): List<String> {
        if (from !in list.indices || list.isEmpty()) return list
        val target = to.coerceIn(0, list.lastIndex)
        if (target == from) return list
        val copy = list.toMutableList()
        copy.add(target, copy.removeAt(from))
        return copy
    }

    /** Toggling long press never overwrites the action
     *  the user chose (e.g. Screenshot stays Screenshot). */
    fun toggleLongPress(
        enabled: Boolean, action: String
    ): Pair<Boolean, String> = enabled to action

    /** Explicit one-tap choice: long press opens Toolbox. */
    fun useToolbox(): Pair<Boolean, String> = true to "toolbox"

    /** Add-tile sheet groups (iOS-style categories).
     *  Partitions the whole catalog exactly once. */
    val CATEGORIES: List<Pair<String, List<String>>> = listOf(
        "Capture" to listOf("qr", "doc", "my_qr", "sense_scan"),
        "Time" to listOf(
            "timer", "stopwatch", "pomodoro",
            "countdown", "scheduled_pins"),
        "Notes" to listOf(
            "pin_note", "storage", "draw"),
        "Controls" to listOf(
            "torch", "internet", "volume",
            "dnd", "brightness", "assistant"),
        "Play" to listOf("cricket", "decide")
    )

    /** Not-yet-added tools, grouped; empty groups drop. */
    fun availableByCategory(
        tools: List<String>
    ): List<Pair<String, List<String>>> =
        CATEGORIES.map { (name, keys) ->
            name to keys.filter { it !in tools }
        }.filter { it.second.isNotEmpty() }

    /** Grid pages of 6. Edit mode with a full last page
     *  (or no tools) still shows one page to work on;
     *  a full last page gains a blank page to drag to. */
    fun pageCount(toolCount: Int, editing: Boolean): Int =
        when {
            toolCount <= 0 -> 1
            editing && toolCount % 6 == 0 ->
                toolCount / 6 + 1
            else -> (toolCount + 5) / 6
        }

    /** Global index a drag over [page]/[col]/[row]
     *  targets, clamped to the last tile. */
    fun slotTarget(
        page: Int, col: Int, row: Int, toolCount: Int
    ): Int {
        if (toolCount <= 0) return 0
        val slot = page * 6 +
            row.coerceIn(0, 1) * 3 + col.coerceIn(0, 2)
        return slot.coerceIn(0, toolCount - 1)
    }

    fun countLabel(count: Int): String = when {
        count <= 0 -> "Empty"
        count == 1 -> "1 item"
        else -> "$count items"
    }
}

private data class LibraryCounts(
    val storage: Int, val scans: Int,
    val pins: Int, val bin: Int
)

/** One snapshot read of the library stores. */
private fun libraryCounts(): LibraryCounts {
    val scans = ToolboxHub.scans
    val pins = Prefs.pinHistory
    return LibraryCounts(
        storage = ToolboxSettingsLogic.storageCount(
            scans.map {
                ToolboxSettingsLogic.ScanShape(
                    it.uris,
                    ScanLogic.kind(it.thumbName) ==
                        ScanLogic.Kind.IMAGE,
                    it.isPdf
                )
            },
            pins, Prefs.storageRefs
        ),
        scans = scans.size,
        pins = pins.size,
        bin = ToolboxSettingsLogic.binCount(
            ToolboxHub.scanBinItems().size, Prefs.pinBin
        )
    )
}

private fun toolGlyph(key: String): Glyph = when (key) {
    "qr" -> Glyph.QR_SCAN
    "my_qr" -> Glyph.QR
    "sense_scan" -> Glyph.SCREEN_SENSE
    "scheduled_pins" -> Glyph.PIN
    "doc" -> Glyph.DOC
    "scans" -> Glyph.IMAGE
    "storage" -> Glyph.FOLDER
    "torch" -> Glyph.TORCH
    "timer" -> Glyph.CLOCK
    "stopwatch" -> Glyph.TIMER
    "pomodoro" -> Glyph.HOURGLASS
    "countdown" -> Glyph.CALENDAR
    "draw" -> Glyph.PEN
    "pin_note" -> Glyph.NOTE
    "internet" -> Glyph.WIFI
    "volume" -> Glyph.VOLUME
    "dnd" -> Glyph.DND
    "brightness" -> Glyph.BRIGHTNESS
    "assistant" -> Glyph.ASSISTANT
    else -> Glyph.APPS
}

@Composable
private fun toolTint(
    key: String, fallback: Color = SettingsText
): Color = when (key) {
    "qr", "my_qr", "internet" -> Color(0xFF64D2FF)
    "sense_scan" -> Color(0xFFBF5AF2)
    "scheduled_pins" -> Color(0xFFFF9F0A)
    "doc", "scans" -> Color(0xFF30D158)
    "storage", "torch", "pin_note" -> Color(0xFFFFD60A)
    "timer", "stopwatch" -> Color(0xFFFF9F0A)
    "pomodoro" -> Color(0xFFFF453A)
    "countdown" -> Color(0xFFBF5AF2)
    "cricket" -> Color(0xFF30D158)
    "decide" -> Color(0xFF5A8BFF)
    "draw" -> Color(0xFFFF6482)
    "dnd" -> Color(0xFFBF5AF2)
    else -> fallback
}

/** Static settings label (never "Torch on" / "Pause"). */
@Composable
private fun rememberToolLabel(key: String): String {
    val context = LocalContext.current
    val catalogLabel = remember(key) {
        ToolboxLogic.label(key) { pkg ->
            try {
                context.packageManager.getApplicationLabel(
                    context.packageManager
                        .getApplicationInfo(pkg, 0)
                ).toString()
            } catch (e: Exception) { pkg }
        }
    }
    return catalogLabel
}

/**
 * Library tab: dedicated in-app file manager.
 * Storage / Saved pins / Bin only — nothing else,
 * and nothing here opens the island HUD.
 */
@Composable
fun LibraryTabPage(refresh: Int) {
    val context = LocalContext.current
    var section by remember { mutableStateOf("storage") }
    val scans = ToolboxHub.scans
    val counts = remember(refresh, section, scans) {
        libraryCounts()
    }
    LaunchedEffect(refresh, section) {
        ToolboxHub.loadScans(context)
    }
    Column(Modifier.fillMaxSize()) {
        PageHeader("Library")
        // Segmented glass control, same language as
        // island Storage tabs. Sliding bubble (v4.2.43:
        // was an instant background swap).
        val sections = listOf(
            Triple("storage", "Storage", counts.storage),
            Triple("pins", "Pins", counts.pins),
            Triple("bin", "Bin", counts.bin)
        )
        val sectionIndex = sections.indexOfFirst {
            it.first == section
        }.coerceAtLeast(0)
        val bubble by animateFloatAsState(
            sectionIndex.toFloat(), IslandMotion.glide(),
            label = "libraryBubble")
        BoxWithConstraints(
            Modifier.fillMaxWidth()
                .padding(horizontal = 18.dp)
                .clip(RoundedCornerShape(24.dp))
                .background(SettingsDisc)
                .padding(4.dp)
        ) {
            val segW = maxWidth / sections.size
            val bubbleDensity = LocalDensity.current
            Box(
                Modifier.graphicsLayer {
                    translationX = with(bubbleDensity) {
                        segW.toPx()
                    } * bubble
                }
                    .width(segW).height(40.dp)
                    .clip(RoundedCornerShape(20.dp))
                    .background(Color(0xFF0A84FF))
            )
            Row(Modifier.fillMaxWidth()) {
                sections.forEach { (key, label, count) ->
                    val sel = section == key
                    val labelColor by animateColorAsState(
                        if (sel) Color.White else SettingsMuted,
                        spring(dampingRatio = 1f, stiffness = 520f),
                        label = "librarySegLabel")
                    Box(
                        Modifier.weight(1f).height(40.dp)
                            .clip(RoundedCornerShape(20.dp))
                            .clickable(
                                interactionSource = remember {
                                    MutableInteractionSource() },
                                indication = null
                            ) { section = key },
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            if (count > 0) "$label $count"
                            else label,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = labelColor,
                            maxLines = 1)
                    }
                }
            }
        }
        Spacer(Modifier.height(6.dp))
        AnimatedContent(
            targetState = section,
            transitionSpec = {
                val order = listOf("storage", "pins", "bin")
                val dir = if (order.indexOf(targetState) >=
                    order.indexOf(initialState)) 1 else -1
                (fadeIn(tween(150)) +
                    slideInHorizontally(IslandMotion.page())
                    { dir * it / 10 }) togetherWith
                    (fadeOut(tween(120)) +
                        slideOutHorizontally(IslandMotion.page())
                        { -dir * it / 14 })
            },
            label = "librarySection",
            modifier = Modifier.weight(1f)
        ) { current ->
            LibraryPage(current, refresh,
                onBack = {}, embedded = true)
        }
    }
}

/**
 * Toolbox tab: iOS Control Centre-style customize.
 * Normal mode is the island grid preview (paged, 6 per
 * page). Edit / long-press enters edit mode: tiles
 * jiggle, minus badges remove, + opens the grouped
 * add-tile sheet, drag reorders live (hold at an edge
 * to flip pages), Done exits. Pomodoro presets and
 * countdown stay below as Toolbox settings.
 */
@OptIn(
    androidx.compose.foundation.ExperimentalFoundationApi::class,
    androidx.compose.material3.ExperimentalMaterial3Api::class
)
@Composable
fun ToolboxTabPage(
    refresh: Int,
    onAddApp: () -> Unit,
    onCountdown: () -> Unit,
    editRequested: Boolean = false,
    onEditConsumed: () -> Unit = {}
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    // Prefs snapshots: read once per refresh, then local
    // state is the truth while this page is open.
    val tools = remember(refresh) {
        mutableStateListOf<String>().apply {
            addAll(Prefs.toolboxTools)
        }
    }
    // State holders: the grid gesture detector lives for
    // the whole page (drag must survive page flips), so
    // it reads/writes holders, never captured values.
    val editingState = remember { mutableStateOf(false) }
    var editing by editingState
    val draggingKeyState = remember {
        mutableStateOf<String?>(null)
    }
    var draggingKey by draggingKeyState
    val dragCenterState = remember {
        mutableStateOf(Offset.Zero)
    }
    var dragCenter by dragCenterState
    val pressedKeyState = remember {
        mutableStateOf<String?>(null)
    }
    var pressedKey by pressedKeyState
    val editPageState = remember { mutableIntStateOf(0) }
    var editPage by editPageState
    val edgeSideState = remember { mutableIntStateOf(0) }
    var edgeSide by edgeSideState
    var showSheet by remember { mutableStateOf(false) }
    var removingKey by remember { mutableStateOf<String?>(null) }
    var gridWidthPx by remember { mutableFloatStateOf(0f) }
    val grabOffset = remember { mutableStateOf(Offset.Zero) }
    val lastFingerPos = remember { mutableStateOf(Offset.Zero) }
    val startOrder = remember {
        mutableStateOf<List<String>>(emptyList())
    }
    val cellHPx = with(density) { 100.dp.toPx() }
    val edgePx = with(density) { 40.dp.toPx() }
    val clampPx = with(density) { 24.dp.toPx() }
    val cellWPx = if (gridWidthPx > 0f) gridWidthPx / 3f else 1f
    // Edit mode with a full last page gets a blank page
    // to drag onto / add into, like iOS.
    val pageCount = ToolboxSettingsLogic.pageCount(
        tools.size, editing)
    val pagerState = rememberPagerState(
        pageCount = {
            ToolboxSettingsLogic.pageCount(
                tools.size, editingState.value)
        }
    )
    fun saveTools() { Prefs.toolboxTools = tools.toList() }
    fun enterEdit() {
        if (!editing) {
            editing = true
            Actions.haptic(context)
        }
    }
    fun exitEdit() {
        editing = false
        showSheet = false
        saveTools()
        Actions.haptic(context)
    }
    fun removeTool(key: String) {
        if (removingKey != null) return
        removingKey = key
        Actions.haptic(context)
        scope.launch {
            delay(180L)
            tools.remove(key)
            saveTools()
            removingKey = null
        }
    }
    fun addTool(key: String) {
        if (key !in tools) {
            tools.add(key)
            saveTools()
            Actions.haptic(context)
        }
    }
    fun slotCenter(index: Int): Offset {
        val slot = index % 6
        return Offset(
            (slot % 3 + 0.5f) * cellWPx,
            (slot / 3 + 0.5f) * cellHPx
        )
    }
    fun keyAt(pos: Offset): String? {
        if (gridWidthPx <= 0f) return null
        val col = (pos.x / cellWPx).toInt().coerceIn(0, 2)
        val row = (pos.y / cellHPx).toInt().coerceIn(0, 1)
        val index = editPage * 6 + row * 3 + col
        return tools.getOrNull(index)
    }
    // Minus-badge zone of a tile (edit mode): a tap
    // there removes the tile, never opens its editor.
    fun isBadgeTap(key: String, pos: Offset): Boolean {
        val index = tools.indexOf(key)
        if (index < 0 || index / 6 != editPage) return false
        val slot = index % 6
        val centerX = (slot % 3 + 0.5f) * cellWPx
        val topY = (slot / 3) * cellHPx
        val inset = with(density) { 34.dp.toPx() }
        val zone = with(density) { 34.dp.toPx() }
        return pos.x >= centerX - inset &&
            pos.x <= centerX - inset + zone &&
            pos.y >= topY && pos.y <= topY + zone
    }
    fun startDrag(key: String, downPos: Offset) {
        val index = tools.indexOf(key)
        if (index < 0) return
        editPage = index / 6
        startOrder.value = tools.toList()
        dragCenter = slotCenter(index)
        grabOffset.value = downPos - dragCenter
        lastFingerPos.value = downPos
        draggingKey = key
        edgeSide = 0
        Actions.haptic(context)
    }
    fun dragMove(pos: Offset) {
        val key = draggingKey ?: return
        lastFingerPos.value = pos
        val center = Offset(
            (pos.x - grabOffset.value.x)
                .coerceIn(clampPx, gridWidthPx - clampPx),
            (pos.y - grabOffset.value.y)
                .coerceIn(clampPx, cellHPx * 2f - clampPx)
        )
        dragCenter = center
        edgeSide = when {
            center.x < edgePx && editPage > 0 -> -1
            center.x > gridWidthPx - edgePx &&
                editPage < pageCount - 1 -> 1
            else -> 0
        }
        if (edgeSide != 0) return // waiting to flip
        val col = (center.x / cellWPx).toInt().coerceIn(0, 2)
        val row = (center.y / cellHPx).toInt().coerceIn(0, 1)
        val target = ToolboxSettingsLogic.slotTarget(
            editPage, col, row, tools.size)
        val from = tools.indexOf(key)
        if (from >= 0 && target != from) {
            val moved = ToolboxSettingsLogic.movedTo(
                tools.toList(), from, target)
            tools.clear(); tools.addAll(moved)
        }
    }
    fun endDrag(cancel: Boolean) {
        if (draggingKey == null) return
        if (cancel && startOrder.value.isNotEmpty()) {
            tools.clear(); tools.addAll(startOrder.value)
        } else {
            saveTools()
        }
        draggingKey = null
        edgeSide = 0
    }
    fun flipPage(side: Int) {
        val key = draggingKey ?: return
        val newPage = (editPage + side)
            .coerceIn(0, pageCount - 1)
        if (newPage == editPage) return
        // Land on the entry slot of the new page; the
        // tile then follows the finger from there.
        val boundary = if (side > 0) {
            minOf(newPage * 6, tools.lastIndex)
        } else {
            minOf(newPage * 6 + 5, tools.lastIndex)
        }
        val from = tools.indexOf(key)
        if (from >= 0 && boundary != from) {
            val moved = ToolboxSettingsLogic.movedTo(
                tools.toList(), from, boundary)
            tools.clear(); tools.addAll(moved)
        }
        editPage = newPage
        dragCenter = Offset(
            if (side > 0) cellWPx * 0.5f
            else gridWidthPx - cellWPx * 0.5f,
            dragCenter.y
        )
        grabOffset.value =
            lastFingerPos.value - dragCenter
        edgeSide = 0
        Actions.haptic(context)
        scope.launch {
            pagerState.animateScrollToPage(
                newPage,
                animationSpec = spring(
                    dampingRatio = 0.88f, stiffness = 380f))
        }
    }
    // Hold at an edge to flip pages mid-drag.
    LaunchedEffect(edgeSide, draggingKey, editPage) {
        if (edgeSide != 0 && draggingKey != null) {
            delay(380L)
            flipPage(edgeSide)
        }
    }
    // Manual pager swipes keep editPage in sync.
    LaunchedEffect(pagerState) {
        snapshotFlow { pagerState.settledPage }.collect {
            if (draggingKeyState.value == null) {
                editPageState.intValue = it
            }
        }
    }
    // Removing the last tile of a page: step back.
    LaunchedEffect(pageCount) {
        if (pagerState.currentPage >= pageCount) {
            editPage = pageCount - 1
            pagerState.scrollToPage(pageCount - 1)
        }
    }
    // HUD tile long-press lands here in edit mode.
    LaunchedEffect(editRequested) {
        if (editRequested) {
            editing = true
            onEditConsumed()
        }
    }
    // Pomodoro presets live in Toolbox settings, not
    // Library (never island HUD).
    var showPomodoro by remember { mutableStateOf(false) }
    BackHandler(enabled = showPomodoro) { showPomodoro = false }
    BackHandler(
        enabled = editing && !showSheet
    ) { exitEdit() }
    if (showPomodoro) {
        PomodoroPresetsPage(refresh) { showPomodoro = false }
        return
    }
    // Latest callbacks for the long-lived gesture detector.
    val keyAtNow by rememberUpdatedState { pos: Offset ->
        keyAt(pos)
    }
    val enterEditNow by rememberUpdatedState { enterEdit() }
    val startDragNow by rememberUpdatedState {
        key: String, pos: Offset -> startDrag(key, pos)
    }
    val dragMoveNow by rememberUpdatedState { pos: Offset ->
        dragMove(pos)
    }
    val endDragNow by rememberUpdatedState { cancel: Boolean ->
        endDrag(cancel)
    }

    Column(
        Modifier.fillMaxSize()
            .verticalScroll(
                rememberScrollState(), enabled = !editing)
            .padding(bottom = 30.dp)
    ) {
        // Header: Toolbox + Edit, or + / Done in edit
        // mode (iOS Control Centre).
        Row(
            Modifier.fillMaxWidth().height(92.dp).padding(
                start = 20.dp, end = 20.dp, top = 48.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            AnimatedContent(
                targetState = editing,
                transitionSpec = {
                    (fadeIn(tween(160)) + scaleIn(
                        IslandMotion.pop(), initialScale = 0.85f)
                    ) togetherWith
                        (fadeOut(tween(120)) + scaleOut(
                            tween(140), targetScale = 0.9f))
                },
                label = "toolboxHeader",
                modifier = Modifier.weight(1f)
            ) { isEditing ->
                if (isEditing) {
                    Box(
                        Modifier.size(40.dp).clip(CircleShape)
                            .background(SettingsDisc)
                            .semantics {
                                role = Role.Button
                                contentDescription = "Add tool"
                            }
                            .clickable(
                                interactionSource = remember {
                                    MutableInteractionSource()
                                },
                                indication = null
                            ) { showSheet = true },
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            "+", fontSize = 24.sp,
                            fontWeight = FontWeight.Medium,
                            color = SettingsText
                        )
                    }
                } else {
                    Text(
                        "Toolbox", fontSize = 24.sp,
                        fontWeight = FontWeight.Bold,
                        color = SettingsText
                    )
                }
            }
            Box(
                Modifier.clip(RoundedCornerShape(50))
                    .background(SettingsDisc)
                    .semantics {
                        role = Role.Button
                        contentDescription =
                            if (editing) "Done" else "Edit"
                    }
                    .clickable(
                        interactionSource = remember {
                            MutableInteractionSource()
                        },
                        indication = null
                    ) { if (editing) exitEdit() else enterEdit() }
                    .padding(horizontal = 18.dp, vertical = 9.dp)
            ) {
                AnimatedContent(
                    targetState = editing,
                    transitionSpec = {
                        (fadeIn(tween(150)) + scaleIn(
                            IslandMotion.pop(),
                            initialScale = 0.8f)
                        ) togetherWith fadeOut(tween(110))
                    },
                    label = "editDone"
                ) { isEditing ->
                    Text(
                        if (isEditing) "Done" else "Edit",
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = SettingsText
                    )
                }
            }
        }
        // Tile grid: dark island preview, paged 3x2.
        Box(
            Modifier.fillMaxWidth().padding(horizontal = 20.dp)
                .clip(RoundedCornerShape(28.dp))
                .background(
                    Brush.verticalGradient(
                        listOf(
                            Color(0xFF0B1220),
                            Color(0xFF05070D)
                        )
                    )
                )
                .border(
                    1.dp, Color.White.copy(alpha = 0.12f),
                    RoundedCornerShape(28.dp)
                )
                .padding(horizontal = 12.dp, vertical = 14.dp)
        ) {
            Column {
                BoxWithConstraints(Modifier.fillMaxWidth()) {
                    val cellW = maxWidth / 3
                    LaunchedEffect(maxWidth) {
                        gridWidthPx = with(density) {
                            maxWidth.toPx()
                        }
                    }
                    Box(
                        Modifier.fillMaxWidth().height(200.dp)
                            .pointerInput(Unit) {
                                val slop =
                                    viewConfiguration.touchSlop
                                val longMs = viewConfiguration
                                    .longPressTimeoutMillis
                                awaitPointerEventScope {
                                    var downId:
                                        androidx.compose.ui.input
                                            .pointer.PointerId? =
                                        null
                                    var downPos = Offset.Zero
                                    var downTime = 0L
                                    var downKey: String? = null
                                    var claimed = false
                                    var tracked = false
                                    var longFired = false
                                    while (true) {
                                        val needTimeout = tracked &&
                                            !claimed && !longFired &&
                                            !editingState.value
                                        val event = if (needTimeout) {
                                            val remain = longMs - (
                                                android.os.SystemClock
                                                    .uptimeMillis() -
                                                    downTime)
                                            if (remain <= 0L) null
                                            else withTimeoutOrNull(
                                                remain
                                            ) {
                                                awaitPointerEvent(
                                                    PointerEventPass
                                                        .Initial)
                                            }
                                        } else {
                                            awaitPointerEvent(
                                                PointerEventPass
                                                    .Initial)
                                        }
                                        if (event == null) {
                                            // Long-press enters
                                            // edit + grab (timer
                                            // is set in the HUD).
                                            longFired = true
                                            val k = downKey
                                            enterEditNow()
                                            if (k != null) {
                                                claimed = true
                                                startDragNow(
                                                    k, downPos)
                                            }
                                            continue
                                        }
                                        val pressedCount = event
                                            .changes
                                            .count { it.pressed }
                                        if (pressedCount > 1 &&
                                            claimed
                                        ) {
                                            endDragNow(false)
                                            claimed = false
                                            tracked = false
                                            downId = null
                                            pressedKeyState.value =
                                                null
                                            continue
                                        }
                                        val change = event.changes
                                            .firstOrNull {
                                                it.id == downId
                                            } ?: event.changes
                                            .firstOrNull()
                                            ?: continue
                                        if (change.pressed &&
                                            !change.previousPressed &&
                                            downId == null
                                        ) {
                                            downId = change.id
                                            downPos = change.position
                                            downTime =
                                                change.uptimeMillis
                                            downKey =
                                                keyAtNow(downPos)
                                            claimed = false
                                            tracked = true
                                            longFired = false
                                            pressedKeyState.value =
                                                downKey
                                        } else if (change.pressed &&
                                            change.id == downId
                                        ) {
                                            val moved = (
                                                change.position -
                                                    downPos
                                                ).getDistance()
                                            val k = downKey
                                            if (!claimed &&
                                                editingState.value &&
                                                k != null &&
                                                moved > slop
                                            ) {
                                                claimed = true
                                                startDragNow(
                                                    k, downPos)
                                            }
                                            if (claimed) {
                                                change.consume()
                                                dragMoveNow(
                                                    change.position)
                                            } else if (
                                                moved > slop
                                            ) {
                                                // Pager / scroll
                                                // owns this swipe.
                                                tracked = false
                                                pressedKeyState
                                                    .value = null
                                            }
                                        } else if (!change.pressed &&
                                            change.id == downId
                                        ) {
                                            if (claimed) {
                                                endDragNow(false)
                                            } else if (tracked &&
                                                downKey != null &&
                                                (change.position -
                                                    downPos)
                                                    .getDistance() <=
                                                    slop * 2
                                            ) {
                                                // Tap a tile = run
                                                // the tool. In edit
                                                // mode, tools with
                                                // settings open them.
                                                val k = downKey!!
                                                if (editingState
                                                        .value
                                                ) {
                                                    when (k) {
                                                        "pomodoro" ->
                                                            showPomodoro =
                                                                true
                                                        "countdown" ->
                                                            onCountdown()
                                                        else -> Unit
                                                    }
                                                } else {
                                                    IslandService
                                                        .start(context)
                                                    ToolboxHub
                                                        .open(context)
                                                    ToolboxHub.run(
                                                        context, k)
                                                }
                                            }
                                            downId = null
                                            tracked = false
                                            claimed = false
                                            downKey = null
                                            pressedKeyState.value =
                                                null
                                        }
                                    }
                                }
                            }
                    ) {
                        if (tools.isEmpty()) {
                            Box(
                                Modifier.fillMaxSize(),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    if (editing) {
                                        "Tap + to add tools"
                                    } else {
                                        "Long-press to customize"
                                    },
                                    color = Color.White
                                        .copy(alpha = 0.65f),
                                    fontSize = 14.sp
                                )
                            }
                        } else {
                            HorizontalPager(
                                state = pagerState,
                                userScrollEnabled =
                                    draggingKey == null,
                                modifier = Modifier.fillMaxSize()
                            ) { page ->
                                Box(Modifier.fillMaxSize()) {
                                    tools.drop(page * 6).take(6)
                                        .forEachIndexed { slot, key ->
                                        androidx.compose.runtime
                                            .key(key) {
                                            val target = Offset(
                                                (slot % 3) * cellWPx,
                                                (slot / 3) * cellHPx
                                            )
                                            val animated by
                                                animateOffsetAsState(
                                                    targetValue = target,
                                                    animationSpec =
                                                        IslandMotion
                                                            .glide(),
                                                    label = "tileSlot"
                                                )
                                            Box(
                                                Modifier
                                                    .offset {
                                                        IntOffset(
                                                            animated.x
                                                                .roundToInt(),
                                                            animated.y
                                                                .roundToInt()
                                                        )
                                                    }
                                                    .size(cellW, 100.dp)
                                                    .graphicsLayer {
                                                        alpha = if (
                                                            key ==
                                                            draggingKey
                                                        ) 0f else 1f
                                                    }
                                            ) {
                                                ToolTile(
                                                    key = key,
                                                    slot = slot,
                                                    editing = editing,
                                                    dragging = false,
                                                    pressed =
                                                        pressedKey ==
                                                            key &&
                                                            !editing,
                                                    removing =
                                                        removingKey ==
                                                            key,
                                                    onRemove = {
                                                        removeTool(key)
                                                    }
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        // Dragged tile floats above the pager,
                        // continuous across page flips.
                        val dragKey = draggingKey
                        if (dragKey != null) {
                            Box(
                                Modifier
                                    .offset {
                                        IntOffset(
                                            (dragCenter.x -
                                                cellWPx / 2f)
                                                .roundToInt(),
                                            (dragCenter.y -
                                                cellHPx / 2f)
                                                .roundToInt()
                                        )
                                    }
                                    .size(cellW, 100.dp)
                                    .zIndex(2f)
                            ) {
                                ToolTile(
                                    key = dragKey,
                                    slot = -1,
                                    editing = true,
                                    dragging = true,
                                    pressed = false,
                                    removing = false,
                                    onRemove = {}
                                )
                            }
                        }
                    }
                }
                if (pageCount > 1) {
                    Row(
                        Modifier.fillMaxWidth()
                            .padding(top = 10.dp),
                        horizontalArrangement = Arrangement.Center
                    ) {
                        repeat(pageCount) { i ->
                            val active =
                                i == pagerState.currentPage
                            val dotSize by animateDpAsState(
                                if (active) 8.dp else 6.dp,
                                IslandMotion.pop(),
                                label = "pageDotSize")
                            val dotColor by
                                animateColorAsState(
                                    if (active) Color.White
                                    else Color.White
                                        .copy(alpha = 0.3f),
                                    spring(
                                        dampingRatio = 1f,
                                        stiffness = 520f),
                                    label = "pageDotColor")
                            Box(
                                Modifier.padding(horizontal = 3.dp)
                                    .size(dotSize)
                                    .clip(CircleShape)
                                    .background(dotColor)
                            )
                        }
                    }
                }
            }
        }
    }
    if (showSheet) {
        AddToolSheet(
            tools = tools.toList(),
            onAdd = { addTool(it) },
            onAddApp = {
                showSheet = false
                onAddApp()
            },
            onReset = {
                tools.clear()
                tools.addAll(ToolboxLogic.DEFAULT)
                saveTools()
                editPage = 0
                scope.launch { pagerState.scrollToPage(0) }
            },
            onDismiss = { showSheet = false }
        )
    }
}

/** One toolbox tile: circle + label, jiggle + minus
 *  badge in edit mode, lifted while dragging. */
@Composable
private fun ToolTile(
    key: String,
    slot: Int = 0,
    editing: Boolean,
    dragging: Boolean,
    pressed: Boolean,
    removing: Boolean,
    onRemove: () -> Unit,
    labelOverride: String? = null
) {
    val label = labelOverride ?: rememberToolLabel(key)
    val scale by animateFloatAsState(
        targetValue = when {
            removing -> 0f
            dragging -> 1.12f
            pressed -> 0.92f
            else -> 1f
        },
        animationSpec = spring(
            dampingRatio = 0.72f, stiffness = 520f),
        label = "tileScale"
    )
    val alpha by animateFloatAsState(
        targetValue = if (removing) 0f else 1f,
        animationSpec = tween(170),
        label = "tileAlpha"
    )
    // Stagger-in per slot (grid open / tile added);
    // the dragged copy (slot -1) never replays it.
    var entered by remember(key) { mutableStateOf(slot < 0) }
    LaunchedEffect(key) {
        if (slot >= 0) {
            delay(slot * 35L)
            entered = true
        }
    }
    val entrance by animateFloatAsState(
        targetValue = if (entered) 1f else 0f,
        animationSpec = IslandMotion.pop(),
        label = "tileEntrance"
    )
    val tileDensity = LocalDensity.current
    // iOS jiggle: tiny rotation, phase per tile.
    val jiggle = if (editing && !dragging) {
        val transition = rememberInfiniteTransition(
            label = "jiggle")
        val rotation by transition.animateFloat(
            initialValue = -1.1f,
            targetValue = 1.1f,
            animationSpec = infiniteRepeatable(
                // Eased, not linear: sine-like iOS jiggle.
                animation = tween(
                    145, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse,
                initialStartOffset = StartOffset(
                    (key.hashCode() and 0x7F))
            ),
            label = "jiggleRotation"
        )
        rotation
    } else 0f
    Column(
        Modifier.fillMaxSize()
            .graphicsLayer {
                val enterScale = 0.82f + 0.18f * entrance
                scaleX = scale * enterScale
                scaleY = scale * enterScale
                this.alpha = alpha *
                    entrance.coerceIn(0f, 1f)
                translationY = with(tileDensity) {
                    14.dp.toPx()
                } * (1f - entrance)
                rotationZ = jiggle
            },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Box(Modifier.size(68.dp)) {
            Box(
                Modifier.size(56.dp)
                    .align(Alignment.Center)
                    .then(
                        if (dragging) {
                            Modifier.shadow(18.dp, CircleShape)
                        } else Modifier
                    )
                    .clip(CircleShape)
                    .background(
                        Color.White.copy(
                            alpha = if (dragging) 0.16f else 0.09f)
                    )
                    .border(
                        1.dp,
                        Color.White.copy(alpha = 0.14f),
                        CircleShape
                    ),
                contentAlignment = Alignment.Center
            ) {
                if (key == "cricket" || key == "decide") {
                    // Drawn glyphs, never a recoloured copy.
                    ToolboxTileGlyph(key, Modifier.size(26.dp))
                } else {
                    GlyphIcon(
                        toolGlyph(key),
                        toolTint(key, Color.White),
                        24.dp
                    )
                }
            }
            MinusBadge(
                visible = editing && !dragging,
                label = label,
                onRemove = onRemove,
                modifier = Modifier.align(Alignment.TopStart)
            )
        }
        Spacer(Modifier.height(3.dp))
        Text(
            label, fontSize = 11.sp,
            color = Color.White.copy(alpha = 0.88f),
            maxLines = 1, overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(horizontal = 4.dp)
        )
    }
}


/** iOS minus badge: grey circle, white dash. */
@Composable
private fun MinusBadge(
    visible: Boolean,
    label: String,
    onRemove: () -> Unit,
    modifier: Modifier = Modifier
) {
    AnimatedVisibility(
        visible = visible,
        enter = scaleIn(
            spring(dampingRatio = 0.6f, stiffness = 600f),
            initialScale = 0.4f
        ) + fadeIn(tween(140)),
        exit = scaleOut(
            spring(dampingRatio = 0.8f, stiffness = 560f),
            targetScale = 0.4f) + fadeOut(tween(110)),
        modifier = modifier
    ) {
        Box(
            Modifier.size(22.dp).clip(CircleShape)
                .background(Color(0xFF48484A))
                .border(
                    1.dp,
                    Color.White.copy(alpha = 0.25f),
                    CircleShape
                )
                .semantics {
                    role = Role.Button
                    contentDescription = "Remove $label"
                }
                .clickable(
                    interactionSource = remember {
                        MutableInteractionSource()
                    },
                    indication = null
                ) { onRemove() },
            contentAlignment = Alignment.Center
        ) {
            Box(
                Modifier.size(width = 10.dp, height = 2.5.dp)
                    .clip(RoundedCornerShape(50))
                    .background(Color.White)
            )
        }
    }
}

/** Add-tile sheet: grouped categories, tap to add.
 *  Stays open so several tiles can be added; added
 *  rows animate out of their group. */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
private fun AddToolSheet(
    tools: List<String>,
    onAdd: (String) -> Unit,
    onAddApp: () -> Unit,
    onReset: () -> Unit,
    onDismiss: () -> Unit
) {
    var confirmReset by remember { mutableStateOf(false) }
    val groups = ToolboxSettingsLogic.availableByCategory(tools)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(
            skipPartiallyExpanded = true),
        containerColor = SettingsBg,
        contentColor = SettingsText
    ) {
        Column(
            Modifier.fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 32.dp)
        ) {
            Text(
                "Add tool", fontSize = 20.sp,
                fontWeight = FontWeight.Bold, color = SettingsText
            )
            Spacer(Modifier.height(6.dp))
            LazyColumn(
                Modifier.fillMaxWidth().heightIn(max = 520.dp)
            ) {
                groups.forEach { (category, keys) ->
                    item(key = "cat:$category") {
                        Text(
                            category.uppercase(),
                            color = SettingsSection,
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 1.1.sp,
                            modifier = Modifier
                                .padding(top = 18.dp, bottom = 4.dp)
                                .animateItem()
                        )
                    }
                    items(keys, key = { "tool:$it" }) { key ->
                        AddToolSheetRow(key) { onAdd(key) }
                    }
                }
                if (groups.isEmpty()) {
                    item(key = "all-added") {
                        Text(
                            "All tools added",
                            color = SettingsMuted, fontSize = 14.sp,
                            modifier = Modifier
                                .padding(vertical = 16.dp)
                                .animateItem()
                        )
                    }
                }
                item(key = "cat:apps") {
                    Text(
                        "APPS",
                        color = SettingsSection,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 1.1.sp,
                        modifier = Modifier
                            .padding(top = 18.dp, bottom = 4.dp)
                            .animateItem()
                    )
                }
                item(key = "add-app") {
                    Row(
                        Modifier.fillMaxWidth().height(60.dp)
                            .animateItem()
                            .semantics { role = Role.Button }
                            .clickable(
                                interactionSource = remember {
                                    MutableInteractionSource()
                                },
                                indication = null
                            ) { onAddApp() },
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            Modifier.size(44.dp).clip(CircleShape)
                                .background(SettingsDisc),
                            contentAlignment = Alignment.Center
                        ) {
                            GlyphIcon(
                                Glyph.APPS, SettingsDiscGlyph, 22.dp)
                        }
                        Spacer(Modifier.width(14.dp))
                        Text(
                            "Add app", fontSize = 16.sp,
                            fontWeight = FontWeight.Medium,
                            color = SettingsText,
                            modifier = Modifier.weight(1f)
                        )
                        GlyphIcon(
                            Glyph.CHEVRON_RIGHT,
                            SettingsChevron, 18.dp)
                    }
                }
                if (tools != ToolboxLogic.DEFAULT) {
                    item(key = "reset") {
                        Box(
                            Modifier.fillMaxWidth()
                                .animateItem()
                                .semantics { role = Role.Button }
                                .clickable(
                                    interactionSource = remember {
                                        MutableInteractionSource()
                                    },
                                    indication = null
                                ) {
                                    if (confirmReset) {
                                        confirmReset = false
                                        onReset()
                                    } else confirmReset = true
                                }
                                .padding(vertical = 16.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                if (confirmReset) {
                                    "Tap again to reset"
                                } else "Reset tools",
                                color = SettingsMuted, fontSize = 13.sp
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun androidx.compose.foundation.lazy.LazyItemScope
    .AddToolSheetRow(key: String, onAdd: () -> Unit) {
    val label = rememberToolLabel(key)
    Row(
        Modifier.fillMaxWidth().height(60.dp)
            .animateItem()
            .semantics {
                role = Role.Button
                contentDescription = "Add $label"
            }
            .clickable(
                interactionSource = remember {
                    MutableInteractionSource()
                },
                indication = null
            ) { onAdd() },
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier.size(44.dp).clip(CircleShape)
                .background(SettingsDisc),
            contentAlignment = Alignment.Center
        ) {
            if (key == "cricket" || key == "decide") {
                ToolboxTileGlyph(key, Modifier.size(24.dp))
            } else {
                GlyphIcon(toolGlyph(key), toolTint(key), 22.dp)
            }
        }
        Spacer(Modifier.width(14.dp))
        Text(
            label, fontSize = 16.sp,
            fontWeight = FontWeight.Medium, color = SettingsText,
            maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        Box(
            Modifier.size(28.dp).clip(CircleShape)
                .background(SettingsBlue),
            contentAlignment = Alignment.Center
        ) {
            Text(
                "+", color = Color.White, fontSize = 18.sp,
                fontWeight = FontWeight.Bold
            )
        }
    }
}

// ---------- Countdown subpage ----------
// App side is only the on/off toggle; creating and
// managing countdowns lives in the toolbox HUD.

@Composable
fun CountdownPage(refresh: Int, onBack: () -> Unit) {
    val context = LocalContext.current
    val enter = remember {
        androidx.compose.animation.core.Animatable(0f)
    }
    LaunchedEffect(Unit) {
        enter.animateTo(1f, IslandMotion.glide())
    }
    val enterDensity = LocalDensity.current
    var countdownOn by remember(refresh) {
        mutableStateOf(Prefs.countdownEnabled)
    }
    Column(
        Modifier.fillMaxSize()
            .graphicsLayer {
                alpha = enter.value.coerceIn(0f, 1f)
                translationX = with(enterDensity) {
                    36.dp.toPx()
                } * (1f - enter.value)
            }
            .verticalScroll(rememberScrollState())
            .padding(bottom = 30.dp)
    ) {
        PageHeader("Countdown", onBack = onBack)
        SettingsCard {
            SettingsRow(
                "Countdown pill", null,
                trailing = {
                    BlueSwitch(countdownOn) {
                        countdownOn = it
                        Prefs.countdownEnabled = it
                        CountdownSource.check(context)
                    }
                }
            )
        }
    }
}

// ---------- In-app Library sections ----------
// File-manager sections inside the app: Storage tabs,
// saved pins, Bin. The island HUD is only for outside
// the app; nothing here opens it.


// One Library Storage file. A doc scan is two rows
// (Photos JPG + Documents PDF) with separate delete
// targets — deleting one never deletes the other.
private data class LibraryFileRow(
    val key: String,
    val tab: StorageLogic.Tab,
    val title: String,
    val subtitle: String,
    val openRef: String,
    val scan: ToolboxHub.ScanItem? = null,
    val deleteUris: List<String> = emptyList(),
    val pinText: String? = null,
    val ref: StorageLogic.Entry? = null,
    val viewItem: ToolboxHub.ScanItem? = null
)

private data class PendingLibraryDelete(
    val title: String,
    val message: String,
    val confirmLabel: String = "Delete",
    val action: () -> Unit
)

/** Every Library delete confirms first (file, pin note,
 *  multi-select, Bin forever; Bin empty has its own). */
@Composable
private fun LibraryDeleteDialog(
    pending: PendingLibraryDelete?,
    onCancel: () -> Unit
) {
    if (pending == null) return
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onCancel,
        title = { Text(pending.title) },
        text = { Text(pending.message) },
        confirmButton = {
            Text(
                pending.confirmLabel,
                color = Color(0xFFFF453A),
                fontWeight = FontWeight.Bold,
                modifier = Modifier.clickable(
                    interactionSource = remember {
                        MutableInteractionSource()
                    }, indication = null
                ) { pending.action() }.padding(8.dp)
            )
        },
        dismissButton = {
            Text(
                "Cancel", color = SettingsText,
                modifier = Modifier.clickable(
                    interactionSource = remember {
                        MutableInteractionSource()
                    }, indication = null
                ) { onCancel() }.padding(8.dp)
            )
        }
    )
}

@Composable
private fun LibrarySelectCheckbox(selected: Boolean) {
    Box(
        Modifier.size(26.dp).clip(CircleShape)
            .background(
                if (selected) Color(0xFF0A84FF)
                else Color.White.copy(alpha = 0.10f))
            .border(
                1.5.dp,
                if (selected) Color(0xFF0A84FF)
                else SettingsMuted.copy(alpha = 0.5f),
                CircleShape),
        contentAlignment = Alignment.Center
    ) {
        if (selected) {
            GlyphIcon(Glyph.CHECK, Color.White, 15.dp)
        }
    }
}

/** Trash button for pin/Bin rows (confirm is caller's). */
@Composable
private fun LibraryTrashButton(onClick: () -> Unit) {
    Box(
        Modifier.size(40.dp).clip(CircleShape)
            .semantics {
                role = Role.Button
                contentDescription = "Delete"
            }
            .clickable(
                interactionSource = remember {
                    MutableInteractionSource()
                },
                indication = null
            ) { onClick() },
        contentAlignment = Alignment.Center
    ) {
        GlyphIcon(
            Glyph.TRASH, Color(0xFFFF453A), 19.dp)
    }
}

/** Storage file row: tap opens (or toggles selection),
 *  long-press starts multi-select, trash deletes. */
@Composable
private fun LibraryFileRowView(
    row: LibraryFileRow,
    selecting: Boolean,
    isSelected: Boolean,
    onTap: () -> Unit,
    onLongPress: () -> Unit,
    onDelete: () -> Unit
) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 64.dp)
            .combinedClickable(
                interactionSource = remember(row.key) {
                    MutableInteractionSource()
                },
                indication = null,
                onClick = onTap,
                onLongClick = onLongPress
            )
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (selecting) {
            LibrarySelectCheckbox(isSelected)
            Spacer(Modifier.width(12.dp))
        }
        LibraryThumb(row)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                row.title, fontSize = 16.sp,
                fontWeight = FontWeight.Medium,
                color = SettingsText, maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                row.subtitle, color = SettingsMuted,
                fontSize = 13.sp, maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        if (!selecting) {
            LibraryTrashButton(onDelete)
        }
    }
}

@Composable
private fun LibraryThumb(row: LibraryFileRow) {
    val context = LocalContext.current
    val item = row.viewItem ?: if (
        row.tab == StorageLogic.Tab.PHOTOS ||
        row.tab == StorageLogic.Tab.DOCUMENTS) {
        ToolboxHub.ScanItem(
            row.title + if (
                row.tab == StorageLogic.Tab.DOCUMENTS) {
                ".pdf"
            } else ".jpg", row.openRef, 0L)
    } else null
    val bitmap by produceState<android.graphics.Bitmap?>(
        item?.let { ToolboxHub.cachedThumbnail(it) },
        item?.thumbUri) {
        value = if (item == null) null else
            withContext(Dispatchers.IO) {
                ToolboxHub.scanThumbnail(context, item)
            }
    }
    Box(
        Modifier.size(52.dp).clip(RoundedCornerShape(14.dp))
            .background(Color.White.copy(alpha = 0.08f)),
        contentAlignment = Alignment.Center
    ) {
        val bmp = bitmap
        if (bmp != null) {
            Image(
                bitmap = bmp.asImageBitmap(),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize())
        } else {
            GlyphIcon(
                when (row.tab) {
                    StorageLogic.Tab.PHOTOS -> Glyph.IMAGE
                    StorageLogic.Tab.LINKS -> Glyph.NORTH_EAST
                    else -> Glyph.DOC
                },
                Color(0xFF30D158).copy(alpha = 0.85f), 20.dp)
        }
        if (row.tab == StorageLogic.Tab.DOCUMENTS) {
            Box(
                Modifier.align(Alignment.BottomEnd)
                    .padding(3.dp)
                    .clip(RoundedCornerShape(5.dp))
                    .background(Color.Black.copy(alpha = 0.65f))
                    .padding(horizontal = 4.dp, vertical = 1.dp)
            ) {
                Text(
                    "PDF", fontSize = 8.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color.White)
            }
        }
    }
}

/** Full-bleed thumbnail for the Photos grid. */
@Composable
private fun LibraryThumbFill(row: LibraryFileRow) {
    val context = LocalContext.current
    val item = row.viewItem ?: ToolboxHub.ScanItem(
        row.title + ".jpg", row.openRef, 0L)
    val bitmap by produceState<android.graphics.Bitmap?>(
        ToolboxHub.cachedThumbnail(item), item.thumbUri) {
        value = withContext(Dispatchers.IO) {
            ToolboxHub.scanThumbnail(context, item)
        }
    }
    Box(
        Modifier.fillMaxSize()
            .background(Color.White.copy(alpha = 0.08f)),
        contentAlignment = Alignment.Center
    ) {
        val bmp = bitmap
        if (bmp != null) {
            Image(
                bitmap = bmp.asImageBitmap(),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize())
        } else {
            GlyphIcon(
                Glyph.IMAGE,
                Color(0xFF30D158).copy(alpha = 0.85f),
                24.dp)
        }
    }
}

/** In-app file viewer (v4.2.38 Apple Photos pattern):
 *  full-frame content, floating glass top bar below
 *  the status bar, bottom action bar, tap hides
 *  chrome, swipe between files, pinch zoom. */
@Composable
private fun LibraryViewer(
    rows: List<LibraryFileRow>,
    startIndex: Int,
    onBack: () -> Unit,
    onDelete: (LibraryFileRow) -> Unit
) {
    val context = LocalContext.current
    val files = rows.filter { it.viewItem != null ||
        it.tab != StorageLogic.Tab.LINKS }
    val start = files.indexOfFirst {
        it.key == rows.getOrNull(startIndex)?.key
    }.coerceAtLeast(0)
    val pager = rememberPagerState(
        initialPage = start, pageCount = { files.size })
    var chrome by remember { mutableStateOf(true) }
    var showInfo by remember { mutableStateOf(false) }
    BackHandler { onBack() }
    Box(
        Modifier.fillMaxSize().background(Color.Black)
    ) {
        HorizontalPager(
            state = pager,
            modifier = Modifier.fillMaxSize()
        ) { page ->
            val r = files[page]
            val item = r.viewItem ?: ToolboxHub.ScanItem(
                r.title + if (
                    r.tab == StorageLogic.Tab.DOCUMENTS) {
                    ".pdf"
                } else ".jpg", r.openRef, 0L)
            var pdfPage by remember(item.uri) {
                mutableIntStateOf(0)
            }
            val pageCount by produceState(1, item.uri) {
                value = if (item.isPdf) {
                    withContext(Dispatchers.IO) {
                        ToolboxHub.pdfPageCount(
                            context, item.uri)
                    }.coerceAtLeast(1)
                } else 1
            }
            val loaded by produceState<
                Pair<Boolean, android.graphics.Bitmap?>>(
                false to null, item.uri, pdfPage) {
                value = true to withContext(Dispatchers.IO) {
                    if (item.isPdf) {
                        ToolboxHub.renderPdfPage(
                            context, item.uri, pdfPage, 1600)
                    } else {
                        ToolboxHub.decodeScanBitmap(
                            context, item.uri, item.name, 2048)
                    }
                }
            }
            Box(
                Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center
            ) {
                val bmp = loaded.second
                when {
                    bmp != null -> ZoomableBitmap(
                        bmp, key = "${item.uri}@$pdfPage",
                        pagerMode = true,
                        onTap = {
                            chrome = !chrome
                            if (!chrome) showInfo = false
                        })
                    loaded.first -> Text(
                        "Could not open this file",
                        color = SettingsMuted)
                    else -> Text(
                        "Opening…", color = SettingsMuted)
                }
                if (item.isPdf && pageCount > 1 && chrome) {
                    Row(
                        Modifier.align(Alignment.BottomCenter)
                            .padding(bottom = 108.dp),
                        horizontalArrangement =
                            Arrangement.Center,
                        verticalAlignment =
                            Alignment.CenterVertically
                    ) {
                        Text(
                            "‹ Prev", color = Color.White,
                            modifier = Modifier.clickable(
                                interactionSource = remember {
                                    MutableInteractionSource()
                                }, indication = null) {
                                pdfPage = (pdfPage - 1)
                                    .coerceAtLeast(0)
                            }.padding(8.dp))
                        Text(
                            "${pdfPage + 1} / $pageCount",
                            color = Color.White
                                .copy(alpha = 0.8f))
                        Text(
                            "Next ›", color = Color.White,
                            modifier = Modifier.clickable(
                                interactionSource = remember {
                                    MutableInteractionSource()
                                }, indication = null) {
                                pdfPage = (pdfPage + 1)
                                    .coerceAtMost(pageCount - 1)
                            }.padding(8.dp))
                    }
                }
            }
        }
        val row = files.getOrNull(pager.currentPage)
        AnimatedVisibility(
            visible = chrome,
            enter = fadeIn(tween(200)) +
                slideInVertically(tween(240)) { -it / 2 },
            exit = fadeOut(tween(160)) +
                slideOutVertically(tween(200)) { -it / 2 },
            modifier = Modifier.align(Alignment.TopCenter)
                .statusBarsPadding()
                .padding(
                    start = 14.dp, end = 14.dp, top = 10.dp)
        ) {
            ViewerTopBar(
                title = row?.title ?: "",
                subtitle = if (files.size > 1) {
                    "${pager.currentPage + 1} / " +
                        "${files.size}"
                } else row?.subtitle ?: "",
                onBack = onBack
            )
        }
        Column(
            Modifier.align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(
                    start = 14.dp, end = 14.dp, bottom = 14.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            AnimatedVisibility(
                visible = chrome && showInfo && row != null,
                enter = fadeIn(tween(200)) +
                    slideInVertically(tween(240)) { it / 2 },
                exit = fadeOut(tween(140))
            ) {
                Column {
                    ViewerInfoCard(listOf(
                        "Name" to (row?.title ?: ""),
                        "Type" to (row?.subtitle ?: "—")
                    ))
                    Spacer(Modifier.height(10.dp))
                }
            }
            AnimatedVisibility(
                visible = chrome && row != null,
                enter = fadeIn(tween(200)) +
                    slideInVertically(tween(240)) { it / 2 },
                exit = fadeOut(tween(160)) +
                    slideOutVertically(tween(200)) { it / 2 }
            ) {
                ViewerBottomBar(
                    onShare = {
                        val r = row ?: return@ViewerBottomBar
                        val item = r.viewItem ?:
                            ToolboxHub.ScanItem(
                                r.title + ".pdf",
                                r.openRef, 0L)
                        ToolboxHub.shareScan(context, item)
                    },
                    onInfo = { showInfo = !showInfo },
                    onDelete = {
                        row?.let { onDelete(it) }
                    }
                )
            }
        }
    }
}
@Composable
fun LibraryPage(
    section: String, refresh: Int, onBack: () -> Unit,
    embedded: Boolean = false
) {
    val context = LocalContext.current
    var tab by remember {
        mutableStateOf(StorageLogic.Tab.ALL)
    }
    var pins by remember(refresh) {
        mutableStateOf(Prefs.pinHistory)
    }
    var pinBin by remember(refresh) {
        mutableStateOf(Prefs.pinBin)
    }
    // Observable scan index (instant from cache, updates
    // when the background refresh lands — no polling).
    val scans = ToolboxHub.scans
    var tick by remember { mutableIntStateOf(0) }
    val binScans = remember(refresh, tick) {
        ToolboxHub.scanBinItems()
    }
    var refs by remember(refresh) {
        mutableStateOf(Prefs.storageRefs)
    }
    var confirmEmpty by remember { mutableStateOf(false) }
    var pendingDelete by remember {
        mutableStateOf<PendingLibraryDelete?>(null)
    }
    // Long-press a file to select; tap toggles more.
    var selected by remember {
        mutableStateOf<Set<String>>(emptySet())
    }
    var viewing by remember {
        mutableStateOf<Pair<List<LibraryFileRow>, Int>?>(null)
    }
    LaunchedEffect(refresh) {
        ToolboxHub.loadScans(context)
    }
    fun reload() {
        pins = Prefs.pinHistory
        pinBin = Prefs.pinBin
        refs = Prefs.storageRefs
        tick++
    }
    fun deleteFileRows(rowsToDelete: List<LibraryFileRow>) {
        for (row in rowsToDelete) {
            when {
                row.scan != null -> ToolboxHub.deleteScan(
                    row.scan,
                    row.deleteUris.ifEmpty { row.scan.uris })
                row.pinText != null ->
                    ToolboxHub.deletePin(row.pinText)
                row.ref != null -> ToolboxHub.binStorageRef(
                    row.title, row.ref)
            }
        }
        selected = emptySet()
        reload()
    }
    fun openRef(ref: String) {
        try {
            val uri = android.net.Uri.parse(ref)
            val type = when {
                ref.endsWith(".pdf", true) -> "application/pdf"
                ref.endsWith(".jpg", true) ||
                    ref.endsWith(".jpeg", true) ||
                    ref.endsWith(".png", true) -> "image/*"
                ref.startsWith("http") -> null
                else -> "*/*"
            }
            val intent = android.content.Intent(
                android.content.Intent.ACTION_VIEW)
            if (type != null) {
                intent.setDataAndType(uri, type)
                    .addFlags(
                        android.content.Intent
                            .FLAG_GRANT_READ_URI_PERMISSION)
            } else intent.data = uri
            context.startActivity(intent)
        } catch (e: Exception) {
            ImportantPopupHub.show(
                context, "could_not_open", "Could not open",
                "Try again.")
        }
    }
    val title = when (section) {
        "pins" -> "Saved pins"
        "bin" -> "Bin"
        else -> "Storage"
    }
    val view = viewing
    if (view != null) {
        Box(Modifier.fillMaxSize()) {
            LibraryViewer(
                rows = view.first,
                startIndex = view.second,
                onBack = { viewing = null },
                onDelete = { row ->
                    pendingDelete = PendingLibraryDelete(
                        "Delete \"${row.title}\"?",
                        "It will move to the Bin.") {
                        pendingDelete = null
                        viewing = null
                        deleteFileRows(listOf(row))
                    }
                })
            LibraryDeleteDialog(pendingDelete) {
                pendingDelete = null
            }
        }
        return
    }

    Column(
        Modifier.fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(bottom = 30.dp)
    ) {
        if (!embedded) PageHeader(title, onBack = onBack)
        when (section) {
            "storage" -> {
                // Mirror the HUD derivation: a scan can be
                // a Photos row (JPG) AND a Documents row
                // (PDF), each deleting only its own copies.
                val allRows = mutableListOf<LibraryFileRow>()
                for (item in scans) {
                    if (ScanLogic.kind(item.thumbName) ==
                        ScanLogic.Kind.IMAGE
                    ) {
                        allRows += LibraryFileRow(
                            key = "scan:photo:" +
                                item.imageUris.firstOrNull(),
                            tab = StorageLogic.Tab.PHOTOS,
                            title = ScanLogic.displayTitle(
                                item.name),
                            subtitle = "Photo",
                            openRef = item.thumbUri,
                            scan = item,
                            viewItem = item.copy(
                                name = item.thumbName,
                                uri = item.thumbUri),
                            deleteUris = item.imageUris
                        )
                    }
                    if (item.isPdf) {
                        allRows += LibraryFileRow(
                            key = "scan:pdf:" +
                                item.pdfUris.firstOrNull(),
                            tab = StorageLogic.Tab.DOCUMENTS,
                            title = ScanLogic.displayTitle(
                                item.name),
                            subtitle = "Document",
                            openRef = item.uri,
                            scan = item, viewItem = item,
                            deleteUris = item.pdfUris
                        )
                    }
                }
                val seenUrls = mutableSetOf<String>()
                for (pin in pins) {
                    when (StorageLogic.classifyPin(pin)) {
                        StorageLogic.PinKind.LINK -> {
                            val url =
                                StorageLogic.extractUrl(pin)
                            if (url != null &&
                                seenUrls.add(url)
                            ) {
                                allRows += LibraryFileRow(
                                    key = "pin:$pin",
                                    tab = StorageLogic.Tab.LINKS,
                                    title = StorageLogic
                                        .pinTitle(pin),
                                    subtitle = "Link",
                                    openRef = url,
                                    pinText = pin
                                )
                            }
                        }
                        StorageLogic.PinKind.DOCUMENT -> {
                            val uri =
                                StorageLogic.extractUri(pin)
                            if (uri != null && scans.any {
                                    uri in it.uris
                                }
                            ) continue
                            allRows += LibraryFileRow(
                                key = "pin:$pin",
                                tab =
                                    StorageLogic.Tab.DOCUMENTS,
                                title = StorageLogic
                                    .pinTitle(pin),
                                subtitle = "Document",
                                openRef = uri ?: pin,
                                pinText = pin
                            )
                        }
                        StorageLogic.PinKind.NOTE -> {}
                    }
                }
                for (ref in refs) {
                    val refTab = StorageLogic.tabOf(ref.kind)
                    if (refTab == StorageLogic.Tab.LINKS &&
                        !seenUrls.add(ref.ref)
                    ) continue
                    if (scans.any { ref.ref in it.uris }) {
                        continue
                    }
                    allRows += LibraryFileRow(
                        key = "ref:${ref.ref}",
                        tab = refTab,
                        title = ref.title.ifBlank {
                            StorageLogic.pinTitle(ref.ref)
                        },
                        subtitle = when (refTab) {
                            StorageLogic.Tab.LINKS -> "Link"
                            StorageLogic.Tab.PHOTOS -> "Photo"
                            else -> "Document"
                        },
                        openRef = ref.ref,
                        ref = ref
                    )
                }
                val rows = allRows.filter {
                    tab == StorageLogic.Tab.ALL || tab == it.tab
                }
                // Segmented control (Apple Files style):
                // one glass track, selected pill inside.
                Row(
                    Modifier.fillMaxWidth()
                        .padding(horizontal = 20.dp)
                        .clip(RoundedCornerShape(22.dp))
                        .background(
                            Color.White.copy(alpha = 0.07f))
                        .border(
                            1.dp,
                            Color.White.copy(alpha = 0.08f),
                            RoundedCornerShape(22.dp))
                        .padding(4.dp),
                    horizontalArrangement =
                        Arrangement.spacedBy(4.dp)
                ) {
                    listOf(
                        StorageLogic.Tab.ALL to "All",
                        StorageLogic.Tab.PHOTOS to "Photos",
                        StorageLogic.Tab.LINKS to "Links",
                        StorageLogic.Tab.DOCUMENTS to "Documents"
                    ).forEach { (t, label) ->
                        val isTab = tab == t
                        val segBg by animateColorAsState(
                            if (isTab) SettingsAccentText
                            else Color.Transparent,
                            spring(dampingRatio = 1f, stiffness = 520f),
                            label = "storageSegBg")
                        val segText by animateColorAsState(
                            if (isTab) Color.White
                            else SettingsText,
                            spring(dampingRatio = 1f, stiffness = 520f),
                            label = "storageSegText")
                        Box(
                            Modifier.weight(1f)
                                .clip(RoundedCornerShape(20.dp))
                                .background(segBg)
                                .clickable(
                                    interactionSource = remember {
                                        MutableInteractionSource()
                                    },
                                    indication = null
                                ) {
                                    tab = t
                                    selected = emptySet()
                                }
                                .padding(vertical = 10.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                label, fontSize = 13.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = segText,
                                maxLines = 1
                            )
                        }
                    }
                }
                AnimatedVisibility(
                    visible = selected.isNotEmpty(),
                    enter = fadeIn(tween(180)) +
                        expandVertically(IslandMotion.glideSize()),
                    exit = fadeOut(tween(140)) +
                        shrinkVertically(IslandMotion.glideSize())
                ) {
                  Column {
                    Spacer(Modifier.height(12.dp))
                    Row(
                        Modifier.fillMaxWidth()
                            .padding(horizontal = 20.dp),
                        verticalAlignment =
                            Alignment.CenterVertically
                    ) {
                        Text(
                            "${selected.size} selected",
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = SettingsText,
                            modifier = Modifier.weight(1f)
                        )
                        Text(
                            "Cancel", color = SettingsMuted,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.clickable(
                                interactionSource = remember {
                                    MutableInteractionSource()
                                }, indication = null
                            ) { selected = emptySet() }
                                .padding(8.dp)
                        )
                        Text(
                            "Delete",
                            color = Color(0xFFFF453A),
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.clickable(
                                interactionSource = remember {
                                    MutableInteractionSource()
                                }, indication = null
                            ) {
                                val chosen = rows.filter {
                                    it.key in selected
                                }
                                pendingDelete =
                                    PendingLibraryDelete(
                                        "Delete " +
                                            "${chosen.size} " +
                                            if (chosen.size == 1) {
                                                "file?"
                                            } else "files?",
                                        "They will move to " +
                                            "the Bin."
                                    ) {
                                        pendingDelete = null
                                        deleteFileRows(chosen)
                                    }
                            }.padding(8.dp)
                        )
                    }
                  }
                }
                if (rows.isNotEmpty()) {
                Spacer(Modifier.height(12.dp))
                Text(
                    if (rows.size == 1) "1 file"
                    else "${rows.size} files",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    color = SettingsMuted,
                    modifier = Modifier.padding(
                        horizontal = 24.dp)
                )
                Spacer(Modifier.height(8.dp))
                }
                if (rows.isEmpty()) {
                    Column(
                        Modifier.fillMaxWidth()
                            .padding(vertical = 44.dp),
                        horizontalAlignment =
                            Alignment.CenterHorizontally
                    ) {
                        Box(
                            Modifier.size(72.dp)
                                .clip(CircleShape)
                                .background(
                                    Color.White
                                        .copy(alpha = 0.07f)),
                            contentAlignment =
                                Alignment.Center
                        ) {
                            GlyphIcon(
                                Glyph.FOLDER,
                                SettingsMuted, 32.dp)
                        }
                        Spacer(Modifier.height(14.dp))
                        Text(
                            "No files",
                            fontSize = 17.sp,
                            fontWeight = FontWeight.Bold,
                            color = SettingsText)
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "Scans and saved files " +
                                "will appear here.",
                            fontSize = 13.5.sp,
                            color = SettingsMuted)
                    }
                } else if (
                    tab == StorageLogic.Tab.PHOTOS &&
                    selected.isEmpty()
                ) {
                    // Photos grid (Apple Photos style).
                    Column(
                        Modifier.padding(horizontal = 20.dp),
                        verticalArrangement =
                            Arrangement.spacedBy(3.dp)
                    ) {
                        rows.chunked(3).forEach { rowChunk ->
                            Row(
                                horizontalArrangement =
                                    Arrangement.spacedBy(3.dp)
                            ) {
                                rowChunk.forEach { row ->
                                    Box(
                                        Modifier.weight(1f)
                                            .aspectRatio(1f)
                                            .clip(
                                                RoundedCornerShape(
                                                    6.dp))
                                            .combinedClickable(
                                                interactionSource =
                                                    remember(
                                                        row.key) {
                                                        MutableInteractionSource()
                                                    },
                                                indication = null,
                                                onClick = {
                                                    viewing =
                                                        rows to
                                                            rows.indexOf(
                                                                row)
                                                },
                                                onLongClick = {
                                                    selected =
                                                        selected +
                                                            row.key
                                                }
                                            )
                                    ) {
                                        LibraryThumbFill(row)
                                    }
                                }
                                repeat(3 - rowChunk.size) {
                                    Spacer(
                                        Modifier.weight(1f))
                                }
                            }
                        }
                    }
                } else {
                    // Inset grouped list, hairline
                    // separators (Apple Files style).
                    Column(
                        Modifier.fillMaxWidth()
                            .padding(horizontal = 20.dp)
                            .clip(RoundedCornerShape(24.dp))
                            .background(SettingsCardBg)
                            .border(
                                1.dp,
                                Color.White
                                    .copy(alpha = 0.07f),
                                RoundedCornerShape(24.dp))
                            .padding(horizontal = 14.dp)
                    ) {
                        rows.forEachIndexed { index, row ->
                            if (index > 0) {
                                Box(
                                    Modifier.fillMaxWidth()
                                        .padding(start = 64.dp)
                                        .height(1.dp)
                                        .background(
                                            Color.White.copy(
                                                alpha = 0.07f)))
                            }
                            LibraryFileRowView(
                                row = row,
                                selecting =
                                    selected.isNotEmpty(),
                                isSelected =
                                    row.key in selected,
                                onTap = {
                                    if (selected
                                            .isNotEmpty()) {
                                        selected =
                                            if (row.key in
                                                selected) {
                                                selected -
                                                    row.key
                                            } else {
                                                selected +
                                                    row.key
                                            }
                                    } else if (
                                        row.tab ==
                                        StorageLogic.Tab
                                            .LINKS) {
                                        openRef(row.openRef)
                                    } else {
                                        viewing = rows to
                                            rows.indexOf(row)
                                    }
                                },
                                onLongPress = {
                                    selected =
                                        selected + row.key
                                },
                                onDelete = {
                                    pendingDelete =
                                        PendingLibraryDelete(
                                            "Delete " +
                                                "\"${row.title}\"?",
                                            "It will move " +
                                                "to the Bin."
                                        ) {
                                            pendingDelete =
                                                null
                                            deleteFileRows(
                                                listOf(row))
                                        }
                                }
                            )
                        }
                    }
                }
            }
            "pins" -> {
                SettingsCard {
                    if (pins.isEmpty()) {
                        Text(
                            "No saved pins",
                            color = SettingsMuted,
                            fontSize = 14.sp,
                            modifier = Modifier.padding(
                                vertical = 14.dp)
                        )
                    }
                    pins.forEach { pin ->
                        SettingsRow(
                            pin, "Tap to pin",
                            trailing = {
                                LibraryTrashButton {
                                    pendingDelete =
                                        PendingLibraryDelete(
                                            "Delete this pin?",
                                            "It will move to " +
                                                "the Bin."
                                        ) {
                                            pendingDelete = null
                                            ToolboxHub
                                                .deletePin(pin)
                                            reload()
                                        }
                                }
                            }
                        ) {
                            ToolboxHub.pinNote(context, pin)
                            reload()
                        }
                    }
                }
                if (pins.isNotEmpty()) {
                    Spacer(Modifier.height(14.dp))
                    SettingsCard {
                        SettingsRow(
                            "Move all to Bin", null) {
                            pendingDelete =
                                PendingLibraryDelete(
                                    "Move all pins to Bin?",
                                    "All saved pins will " +
                                        "move to the Bin.",
                                    confirmLabel = "Move all"
                                ) {
                                    pendingDelete = null
                                    ToolboxHub.clearPins()
                                    reload()
                                }
                        }
                    }
                }
            }
            "bin" -> {
                SettingsCard {
                    if (binScans.isEmpty() &&
                        pinBin.isEmpty()
                    ) {
                        Text(
                            "Bin is empty",
                            color = SettingsMuted,
                            fontSize = 14.sp,
                            modifier = Modifier.padding(
                                vertical = 14.dp)
                        )
                    }
                    binScans.forEach { item ->
                        SettingsRow(
                            ScanLogic.displayTitle(item.name),
                            if (item.isPdf) {
                                "PDF · Tap to restore"
                            } else {
                                "Photo · Tap to restore"
                            },
                            trailing = {
                                LibraryTrashButton {
                                    pendingDelete =
                                        PendingLibraryDelete(
                                            "Delete forever?",
                                            "This file will " +
                                                "be deleted " +
                                                "forever.",
                                            confirmLabel =
                                                "Delete forever"
                                        ) {
                                            pendingDelete = null
                                            ToolboxHub
                                                .deleteScanForever(
                                                    context,
                                                    item.uris) {
                                                    reload()
                                                }
                                            reload()
                                        }
                                }
                            }
                        ) {
                            ToolboxHub.restoreScan(item.uris)
                            ToolboxHub.loadScans(context)
                            reload()
                        }
                    }
                    pinBin.forEach { pin ->
                        SettingsRow(
                            pin, "Tap to restore",
                            trailing = {
                                LibraryTrashButton {
                                    pendingDelete =
                                        PendingLibraryDelete(
                                            "Delete forever?",
                                            "This pin will " +
                                                "be deleted " +
                                                "forever.",
                                            confirmLabel =
                                                "Delete forever"
                                        ) {
                                            pendingDelete = null
                                            ToolboxHub
                                                .deletePinForever(
                                                    pin)
                                            reload()
                                        }
                                }
                            }
                        ) {
                            ToolboxHub.restorePin(pin)
                            reload()
                        }
                    }
                }
                if (binScans.isNotEmpty() ||
                    pinBin.isNotEmpty()
                ) {
                    Spacer(Modifier.height(14.dp))
                    SettingsCard {
                        SettingsRow("Empty bin", null) {
                            confirmEmpty = true
                        }
                    }
                }
            }
        }
    }
    LibraryDeleteDialog(pendingDelete) {
        pendingDelete = null
    }
    if (confirmEmpty) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { confirmEmpty = false },
            title = { Text("Empty bin?") },
            text = {
                Text("Deleted items will be gone forever.")
            },
            confirmButton = {
                Text(
                    "Empty",
                    color = Color(0xFFFF453A),
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.clickable(
                        interactionSource = remember {
                            MutableInteractionSource()
                        }, indication = null
                    ) {
                        confirmEmpty = false
                        ToolboxHub.emptyPinBin()
                        ToolboxHub.emptyScanBin(context) {
                            reload()
                        }
                        reload()
                    }.padding(8.dp)
                )
            },
            dismissButton = {
                Text(
                    "Cancel", color = SettingsText,
                    modifier = Modifier.clickable(
                        interactionSource = remember {
                            MutableInteractionSource()
                        }, indication = null
                    ) { confirmEmpty = false }
                        .padding(8.dp)
                )
            }
        )
    }
}

// ---------- Pomodoro presets (Toolbox settings) ----------
// Reached from the Toolbox tab, not Library. Built-ins
// are read-only; saved presets tap to delete.

@Composable
fun PomodoroPresetsPage(refresh: Int, onBack: () -> Unit) {
    val enter = remember {
        androidx.compose.animation.core.Animatable(0f)
    }
    LaunchedEffect(Unit) {
        enter.animateTo(1f, IslandMotion.glide())
    }
    val enterDensity = LocalDensity.current
    var presets by remember(refresh) {
        mutableStateOf(Prefs.pomodoroPresets)
    }
    Column(
        Modifier.fillMaxSize()
            .graphicsLayer {
                alpha = enter.value.coerceIn(0f, 1f)
                translationX = with(enterDensity) {
                    36.dp.toPx()
                } * (1f - enter.value)
            }
            .verticalScroll(rememberScrollState())
            .padding(bottom = 30.dp)
    ) {
        PageHeader("Pomodoro presets", onBack = onBack)
        SettingsCard {
            (PomodoroLogic.BUILT_INS + presets)
                .forEach { p ->
                    SettingsRow(
                        p.name,
                        p.summary() +
                            if (p.builtIn) ""
                            else " · tap to delete"
                    ) {
                        if (!p.builtIn) {
                            presets = PomodoroLogic.removed(
                                presets, p.name)
                            Prefs.pomodoroPresets = presets
                        }
                    }
                }
        }
        Spacer(Modifier.height(12.dp))
        Text(
            "Start from the Pomodoro tool.",
            color = SettingsMuted, fontSize = 13.sp,
            modifier = Modifier.padding(horizontal = 26.dp)
        )
    }
}

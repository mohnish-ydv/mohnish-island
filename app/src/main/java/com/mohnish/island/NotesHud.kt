package com.mohnish.island

import android.content.Intent
import android.graphics.BitmapFactory
import android.media.MediaPlayer
import android.webkit.MimeTypeMap
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.LocalTextSelectionColors
import androidx.compose.foundation.text.selection.TextSelectionColors
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/**
 * Notes HUD (ColorOS Notes reference, priority order in
 * NOTES-COLOROS-PRIORITY.md). List + block editor inside
 * the toolbox HUD (~55% sheet): title/date, checklist,
 * Aa format, Smart pen (on-device), voice record sheet,
 * Add sheet (Photos/Camera/Doodle/Spreadsheet/Files —
 * scan documents excluded, toolbox scanner exists), menu
 * (Find/Pin/Skins/Reminder/Move/Lock/Home/Settings/
 * Delete). Minimalist: five toolbar icons, sheets for
 * everything else, Apple spring motion throughout.
 */

private val NoteAccent = Color(0xFFFFD60A)

/** Skin gradients (top, bottom) + accent. */
private val SkinColours = listOf(
    Triple(Color(0xFF1B0F1E), Color(0xFF07040C), NoteAccent),
    Triple(Color(0xFF2A1D05), Color(0xFF120B02), Color(0xFFFFC107)),
    Triple(Color(0xFF0A2417), Color(0xFF04120B), Color(0xFF30D158)),
    Triple(Color(0xFF082238), Color(0xFF03101E), Color(0xFF64D2FF)),
    Triple(Color(0xFF24103A), Color(0xFF0E0518), Color(0xFFBF5AF2)),
    Triple(Color(0xFF2E0F1C), Color(0xFF15060D), Color(0xFFFF6482)),
    Triple(Color(0xFF1C2128), Color(0xFF0B0E12), Color(0xFFAEAEB2))
)

private fun skinOf(note: NotesLogic.NoteItem) =
    SkinColours[note.skin.coerceIn(0, SkinColours.lastIndex)]

private data class NotesSettings(
    val defaultSkin: Int = 0,
    val sort: NotesLogic.SortOrder =
        NotesLogic.SortOrder.RECENT,
    val showProgress: Boolean = true
) {
    fun encode(): String =
        "$defaultSkin|${sort.name}|${if (showProgress) 1 else 0}"
    companion object {
        fun decode(s: String): NotesSettings {
            val p = s.split("|")
            return NotesSettings(
                defaultSkin = p.getOrNull(0)
                    ?.toIntOrNull()?.coerceIn(0, 6) ?: 0,
                sort = NotesLogic.SortOrder.entries
                    .firstOrNull { it.name == p.getOrNull(1) }
                    ?: NotesLogic.SortOrder.RECENT,
                showProgress = p.getOrNull(2) != "0")
        }
    }
}

private fun dateLabel(ms: Long): String {
    if (ms <= 0L) return ""
    val cal = Calendar.getInstance()
    val today = cal.get(Calendar.DAY_OF_YEAR) to
        cal.get(Calendar.YEAR)
    cal.timeInMillis = ms
    val day = cal.get(Calendar.DAY_OF_YEAR) to
        cal.get(Calendar.YEAR)
    val time = SimpleDateFormat("h:mm a", Locale.getDefault())
        .format(Date(ms))
    return when {
        day == today -> "Today, $time"
        day.first == today.first - 1 &&
            day.second == today.second -> "Yesterday, $time"
        else -> SimpleDateFormat(
            "d MMM yyyy, h:mm a", Locale.getDefault())
            .format(Date(ms))
    }
}

private enum class NoteSheet {
    NONE, FORMAT, ADD, MENU, SMART, VOICE, SKINS, MOVE,
    REMINDER, FIND, SETTINGS, PIN
}

private data class EditorSession(
    val note: NotesLogic.NoteItem,
    val isNew: Boolean,
    /** PIN of an unlocked locked note (memory only). */
    val pin: String? = null,
    val initialSheet: NoteSheet = NoteSheet.NONE
)

@Composable
fun NotesHud() {
    val context = LocalContext.current
    var notes by remember {
        mutableStateOf(NotesStore.load())
    }
    var bin by remember {
        mutableStateOf(NotesStore.loadBin())
    }
    var settings by remember {
        mutableStateOf(
            NotesSettings.decode(Prefs.notesSettings))
    }
    var session by remember {
        mutableStateOf<EditorSession?>(null)
    }
    var showBin by remember { mutableStateOf(false) }
    var undo by remember { mutableStateOf<HudUndo?>(null) }
    var incoming by remember {
        mutableStateOf<NotesHub.PickResult?>(null)
    }
    var unlockTarget by remember {
        mutableStateOf<NotesLogic.NoteItem?>(null)
    }

    fun refresh() {
        notes = NotesStore.load()
        bin = NotesStore.loadBin()
    }

    fun openNote(
        note: NotesLogic.NoteItem, isNew: Boolean = false,
        pin: String? = null,
        sheet: NoteSheet = NoteSheet.NONE
    ) {
        if (note.locked && pin == null) {
            unlockTarget = note
        } else {
            session = EditorSession(note, isNew, pin, sheet)
        }
    }

    // Deep link / doodle return / attachment / error.
    LaunchedEffect(Unit) {
        NotesHub.reopenNoteId?.let { id ->
            NotesHub.reopenNoteId = null
            notes.firstOrNull { it.id == id }
                ?.let { openNote(it) }
        }
        val doodleId = NotesHub.pendingDoodleNoteId
        if (doodleId != null) {
            val drawing = Prefs.storageRefs.firstOrNull {
                it.kind == "photo" && it.title == "Drawing" &&
                    it.addedMs >= NotesHub.pendingDoodleSinceMs
            }
            NotesHub.pendingDoodleNoteId = null
            if (drawing != null) {
                val att = NotesLogic.Attachment(
                    id = NotesLogic.newId(
                        "att", drawing.addedMs,
                        drawing.ref.hashCode()),
                    kind = "DOODLE", ref = drawing.ref,
                    title = "Doodle")
                incoming = NotesHub.PickResult(doodleId, att)
            }
        }
    }
    LaunchedEffect(NotesHub.openNoteId) {
        val id = NotesHub.openNoteId ?: return@LaunchedEffect
        NotesHub.openNoteId = null
        if (session?.note?.id != id) {
            refresh()
            NotesStore.load().firstOrNull { it.id == id }
                ?.let { openNote(it) }
        }
    }
    LaunchedEffect(NotesHub.pendingPick) {
        val pick = NotesHub.pendingPick
            ?: return@LaunchedEffect
        NotesHub.pendingPick = null
        if (session?.note?.id == pick.noteId) {
            incoming = pick
        } else {
            // Editor closed meanwhile: attach to stored note.
            val target = NotesStore.load()
                .firstOrNull { it.id == pick.noteId }
            if (target != null && target.locked) {
                NotesHub.pendingError =
                    "Note is locked; attachment not added."
            } else if (target != null && !target.locked &&
                target.attachments.size <
                NotesLogic.MAX_ATTACHMENTS
            ) {
                NotesStore.save(
                    target.copy(
                        attachments = target.attachments +
                            pick.attachment,
                        modifiedMs =
                            System.currentTimeMillis()))
                refresh()
            }
        }
    }
    LaunchedEffect(incoming, session) {
        val pick = incoming ?: return@LaunchedEffect
        if (session != null) return@LaunchedEffect
        incoming = null
        val target = NotesStore.load()
            .firstOrNull { it.id == pick.noteId }
        if (target != null && !target.locked &&
            target.attachments.none {
                it.id == pick.attachment.id
            } && target.attachments.size <
            NotesLogic.MAX_ATTACHMENTS
        ) {
            NotesStore.save(
                target.copy(
                    attachments = target.attachments +
                        pick.attachment,
                    modifiedMs = System.currentTimeMillis()))
            refresh()
        }
    }
    LaunchedEffect(NotesHub.pendingError) {
        val err = NotesHub.pendingError
            ?: return@LaunchedEffect
        NotesHub.pendingError = null
        ImportantPopupHub.show(
            context, "notes_error", "Notes", err)
    }

    fun deleteToBin(note: NotesLogic.NoteItem) {
        val beforeNotes = notes
        val beforeBin = bin
        NotesHub.clearReminder(note)
        val clean = note.copy(reminderMs = 0L)
        notes = NotesLogic.removed(notes, note.id)
        bin = NotesLogic.upsert(bin, clean)
        NotesStore.saveAll(notes)
        NotesStore.saveBin(bin)
        session = null
        undo = HudUndo("Moved to Bin") {
            notes = beforeNotes
            bin = beforeBin
            NotesStore.saveAll(beforeNotes)
            NotesStore.saveBin(beforeBin)
        }
    }

    Box(Modifier.fillMaxSize()) {
        AnimatedContent(
            targetState = session,
            contentKey = { it?.note?.id ?: "list" },
            transitionSpec = {
                if (targetState == null) {
                    (fadeIn(tween(200)) +
                        slideInHorizontally(
                            spring(
                                dampingRatio = 0.88f,
                                stiffness = 320f)) { -it / 5 }
                        ) togetherWith
                        (fadeOut(tween(140)) +
                            slideOutHorizontally(
                                tween(220)) { it / 4 })
                } else {
                    (fadeIn(tween(200)) +
                        slideInHorizontally(
                            spring(
                                dampingRatio = 0.88f,
                                stiffness = 320f)) { it / 5 }
                        ) togetherWith
                        (fadeOut(tween(140)) +
                            slideOutHorizontally(
                                tween(220)) { -it / 4 })
                }
            },
            label = "notesScreen"
        ) { current ->
            if (current == null) {
                NotesList(
                    notes = notes, bin = bin,
                    showBin = showBin,
                    settings = settings,
                    onShowBin = { showBin = it },
                    onOpen = { openNote(it) },
                    onNew = { checklist, voice ->
                        val now = System.currentTimeMillis()
                        val note = NotesLogic.blankNote(
                            NotesLogic.newId(
                                "note", now,
                                (now % 100000).toInt()),
                            now, skin = settings.defaultSkin,
                            checklist = checklist)
                        openNote(
                            note, isNew = true,
                            sheet = if (voice) {
                                NoteSheet.VOICE
                            } else NoteSheet.NONE)
                    },
                    onDelete = { deleteToBin(it) },
                    onRestore = { note ->
                        bin = NotesLogic.removed(bin, note.id)
                        notes = NotesLogic.upsert(notes, note)
                        NotesStore.saveAll(notes)
                        NotesStore.saveBin(bin)
                    },
                    onDeleteForever = { note ->
                        bin = NotesLogic.removed(bin, note.id)
                        NotesStore.saveBin(bin)
                        NotesStore.deleteAttachmentFiles(note)
                    },
                    onEmptyBin = {
                        bin.forEach {
                            NotesStore
                                .deleteAttachmentFiles(it)
                        }
                        bin = emptyList()
                        NotesStore.saveBin(bin)
                    },
                    onPersist = { note ->
                        NotesStore.save(note)
                        refresh()
                    },
                    onSettings = {
                        settings = it
                        Prefs.notesSettings = it.encode()
                    },
                    undo = undo,
                    onUndoDismiss = { undo = null }
                )
            } else {
                key(current.note.id) {
                    NoteEditor(
                        session = current,
                        settings = settings,
                        incoming = incoming,
                        onIncomingConsumed = {
                            incoming = null
                        },
                        onPersist = { note ->
                            NotesStore.save(note)
                            notes = NotesLogic.upsert(
                                NotesStore.load(), note)
                        },
                        onClose = {
                            session = null
                            refresh()
                        },
                        onDelete = { deleteToBin(it) },
                        onSettings = {
                            settings = it
                            Prefs.notesSettings = it.encode()
                        }
                    )
                }
            }
        }
        // Unlock PIN pad over the list.
        val target = unlockTarget
        if (target != null) {
            PinPadSheet(
                title = "Enter PIN",
                subtitle = "Locked note",
                onCancel = { unlockTarget = null },
                onPin = { pin ->
                    val opened = NotesLogic.unlocked(
                        target, pin)
                    if (opened == null) {
                        false
                    } else {
                        unlockTarget = null
                        session = EditorSession(
                            opened, isNew = false, pin = pin)
                        true
                    }
                })
        }
    }
}

// ---------------- list ----------------

@Composable
private fun NotesList(
    notes: List<NotesLogic.NoteItem>,
    bin: List<NotesLogic.NoteItem>,
    showBin: Boolean,
    settings: NotesSettings,
    onShowBin: (Boolean) -> Unit,
    onOpen: (NotesLogic.NoteItem) -> Unit,
    onNew: (checklist: Boolean, voice: Boolean) -> Unit,
    onDelete: (NotesLogic.NoteItem) -> Unit,
    onRestore: (NotesLogic.NoteItem) -> Unit,
    onDeleteForever: (NotesLogic.NoteItem) -> Unit,
    onEmptyBin: () -> Unit,
    onPersist: (NotesLogic.NoteItem) -> Unit,
    onSettings: (NotesSettings) -> Unit,
    undo: HudUndo?,
    onUndoDismiss: () -> Unit
) {
    val context = LocalContext.current
    var queryValue by remember {
        mutableStateOf(TextFieldValue(""))
    }
    val query = queryValue.text
    var folder by remember { mutableStateOf("") }
    var menuNote by remember {
        mutableStateOf<NotesLogic.NoteItem?>(null)
    }
    var moveNote by remember {
        mutableStateOf<NotesLogic.NoteItem?>(null)
    }
    var confirm by remember {
        mutableStateOf<Pair<String, () -> Unit>?>(null)
    }
    val folders = remember(notes) {
        (Prefs.notesFolders + notes.map { it.folder })
            .filter { it.isNotBlank() }.distinct()
    }
    val rows = if (showBin) {
        bin.sortedByDescending { it.modifiedMs }
    } else {
        NotesLogic.visible(
            notes, query, folder, settings.sort)
    }
    val searchFocus = rememberHudTextFocus(
        "toolbox", autoFocus = false)

    Box(Modifier.fillMaxSize()) {
        Column(
            Modifier.fillMaxSize().padding(
                horizontal = 16.dp, vertical = 12.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                NoteIconButton(
                    Glyph.ARROW_BACK, "notes_back") {
                    searchFocus.dismiss("notes-back")
                    if (showBin) onShowBin(false)
                    else ToolboxHub.backToGrid()
                }
                Spacer(Modifier.width(10.dp))
                Text(
                    if (showBin) "Bin" else "Notes",
                    style = cardText(
                        19f, FontWeight.Bold),
                    modifier = Modifier.weight(1f),
                    maxLines = 1)
                if (!showBin) {
                    HudPill(
                        when (settings.sort) {
                            NotesLogic.SortOrder.RECENT ->
                                "Recent"
                            NotesLogic.SortOrder.AZ -> "A–Z"
                            NotesLogic.SortOrder.CREATED ->
                                "Created"
                        },
                        Color.White.copy(alpha = 0.85f)) {
                        val next = when (settings.sort) {
                            NotesLogic.SortOrder.RECENT ->
                                NotesLogic.SortOrder.AZ
                            NotesLogic.SortOrder.AZ ->
                                NotesLogic.SortOrder.CREATED
                            NotesLogic.SortOrder.CREATED ->
                                NotesLogic.SortOrder.RECENT
                        }
                        onSettings(settings.copy(sort = next))
                    }
                    Spacer(Modifier.width(6.dp))
                    HudPill(
                        if (bin.isEmpty()) "Bin"
                        else "Bin · ${bin.size}",
                        Color.White.copy(alpha = 0.85f)) {
                        onShowBin(true)
                    }
                } else if (bin.isNotEmpty()) {
                    HudPill("Empty bin", Color(0xFFFF453A)) {
                        confirm = "Empty the Bin forever?" to {
                            onEmptyBin()
                        }
                    }
                }
            }
            if (!showBin) {
                Spacer(Modifier.height(10.dp))
                HudNameField(
                    value = queryValue,
                    onValueChange = { queryValue = it },
                    placeholder = "Search notes…",
                    accent = NoteAccent,
                    focus = searchFocus,
                    modifier = Modifier.fillMaxWidth(),
                    height = 40.dp, corner = 20.dp,
                    textSize = 14f, placeholderSize = 13.5f,
                    maxChars = 80, testTag = "notes_search",
                    leading = {
                        GlyphIcon(
                            Glyph.SEARCH,
                            Color.White.copy(alpha = 0.55f),
                            16.dp)
                    })
                Spacer(Modifier.height(8.dp))
                Row(
                    Modifier.fillMaxWidth()
                        .horizontalScroll(
                            rememberScrollState()),
                    horizontalArrangement =
                        Arrangement.spacedBy(6.dp)
                ) {
                    FolderChip("All", folder.isBlank()) {
                        folder = ""
                    }
                    folders.forEach { f ->
                        FolderChip(f, folder == f) {
                            folder = if (folder == f) "" else f
                        }
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
            if (rows.isEmpty()) {
                Box(
                    Modifier.fillMaxWidth().weight(1f),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        horizontalAlignment =
                            Alignment.CenterHorizontally
                    ) {
                        GlyphIcon(
                            Glyph.NOTE,
                            Color.White.copy(alpha = 0.35f),
                            34.dp)
                        Spacer(Modifier.height(8.dp))
                        Text(
                            when {
                                showBin -> "Bin is empty"
                                query.isNotBlank() ->
                                    "No notes found"
                                else -> "No notes yet"
                            },
                            style = cardText(
                                14f, FontWeight.Medium,
                                Color.White.copy(alpha = 0.55f)))
                    }
                }
            } else {
                LazyColumn(
                    Modifier.fillMaxWidth().weight(1f),
                    verticalArrangement =
                        Arrangement.spacedBy(8.dp)
                ) {
                    items(rows, key = { it.id }) { note ->
                        NoteCard(
                            note = note,
                            showProgress =
                                settings.showProgress,
                            inBin = showBin,
                            modifier = Modifier.animateItem(
                                fadeInSpec = tween(200),
                                placementSpec = spring(
                                    dampingRatio = 0.88f,
                                    stiffness = 320f)),
                            onClick = {
                                if (!showBin) onOpen(note)
                            },
                            onLongClick = {
                                if (!showBin) menuNote = note
                            },
                            onRestore = { onRestore(note) },
                            onDeleteForever = {
                                confirm =
                                    "Delete forever?" to {
                                        onDeleteForever(note)
                                    }
                            })
                    }
                }
            }
            HudUndoBar(undo, onUndoDismiss)
            if (!showBin) {
                Spacer(Modifier.height(10.dp))
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement =
                        Arrangement.spacedBy(10.dp)
                ) {
                    NoteIconButton(
                        Glyph.CHECK, "notes_new_check",
                        size = 48.dp, tint = NoteAccent,
                        bg = NoteAccent.copy(alpha = 0.16f)
                    ) {
                        searchFocus.dismiss("notes-new")
                        onNew(true, false)
                    }
                    Box(
                        Modifier.weight(1f).height(48.dp)
                            .clip(RoundedCornerShape(24.dp))
                            .background(NoteAccent)
                            .noRippleClick("notes_new") {
                                searchFocus
                                    .dismiss("notes-new")
                                onNew(false, false)
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Row(
                            verticalAlignment =
                                Alignment.CenterVertically
                        ) {
                            Text(
                                "+",
                                style = cardText(
                                    18f, FontWeight.Bold,
                                    Color.Black))
                            Spacer(Modifier.width(6.dp))
                            Text(
                                "New note",
                                style = cardText(
                                    15f, FontWeight.Bold,
                                    Color.Black))
                        }
                    }
                    NoteIconButton(
                        Glyph.MIC, "notes_new_voice",
                        size = 48.dp, tint = NoteAccent,
                        bg = NoteAccent.copy(alpha = 0.16f)
                    ) {
                        searchFocus.dismiss("notes-new")
                        onNew(false, true)
                    }
                }
            }
        }
        // Long-press menu
        val target = menuNote
        NoteSheetHost(
            visible = target != null,
            onDismiss = { menuNote = null }
        ) {
            if (target != null) {
                MenuRow(Glyph.NOTE, "Open") {
                    menuNote = null; onOpen(target)
                }
                if (!target.locked) {
                    MenuRow(
                        Glyph.PIN,
                        if (target.pinned) "Unpin"
                        else "Pin to top") {
                        onPersist(
                            target.copy(
                                pinned = !target.pinned))
                        menuNote = null
                    }
                    MenuRow(Glyph.SEND, "Pin to island") {
                        menuNote = null
                        ToolboxHub.pinNote(
                            context,
                            NotesLogic.plainText(target)
                                .lines().firstOrNull {
                                    it.isNotBlank()
                                } ?: NotesLogic
                                    .displayTitle(target))
                    }
                    MenuRow(Glyph.COPY, "Duplicate") {
                        val now =
                            System.currentTimeMillis()
                        onPersist(
                            target.copy(
                                id = NotesLogic.newId(
                                    "note", now,
                                    target.id.hashCode()),
                                title = if (
                                    target.title.isBlank()
                                ) "" else
                                    target.title + " copy",
                                pinned = false,
                                reminderMs = 0L,
                                createdMs = now,
                                modifiedMs = now))
                        menuNote = null
                    }
                    MenuRow(Glyph.FOLDER, "Move") {
                        moveNote = target
                        menuNote = null
                    }
                    MenuRow(Glyph.SHARE, "Share") {
                        menuNote = null
                        shareNote(context, target)
                    }
                }
                MenuRow(
                    Glyph.TRASH, "Delete",
                    danger = true) {
                    menuNote = null
                    onDelete(target)
                }
            }
        }
        val moving = moveNote
        NoteSheetHost(
            visible = moving != null,
            onDismiss = { moveNote = null }
        ) {
            if (moving != null) {
                MoveRows(
                    current = moving.folder,
                    onPick = { f ->
                        onPersist(moving.copy(folder = f))
                        moveNote = null
                    })
            }
        }
        val pendingConfirm = confirm
        NoteSheetHost(
            visible = pendingConfirm != null,
            onDismiss = { confirm = null }
        ) {
            if (pendingConfirm != null) {
                Text(
                    pendingConfirm.first,
                    style = cardText(
                        16f, FontWeight.SemiBold),
                    modifier = Modifier.padding(
                        horizontal = 6.dp, vertical = 8.dp))
                MenuRow(Glyph.TRASH, "Delete forever",
                    danger = true) {
                    val action = pendingConfirm.second
                    confirm = null
                    action()
                }
                MenuRow(Glyph.CLOSE, "Cancel") {
                    confirm = null
                }
            }
        }
    }
}

@Composable
private fun FolderChip(
    label: String, selected: Boolean, onClick: () -> Unit
) {
    val bg by animateColorAsState(
        if (selected) NoteAccent
        else Color.White.copy(alpha = 0.08f),
        tween(200), label = "folderChip")
    Box(
        Modifier.clip(RoundedCornerShape(16.dp))
            .background(bg)
            .noRippleClick("notes_folder_$label") { onClick() }
            .padding(horizontal = 13.dp, vertical = 7.dp)
    ) {
        Text(
            label,
            style = cardText(
                12.5f, FontWeight.SemiBold,
                if (selected) Color.Black
                else Color.White.copy(alpha = 0.85f)),
            maxLines = 1)
    }
}

@Composable
private fun NoteCard(
    note: NotesLogic.NoteItem,
    showProgress: Boolean,
    inBin: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onRestore: () -> Unit,
    onDeleteForever: () -> Unit
) {
    val skin = skinOf(note)
    val interaction = remember(note.id) {
        MutableInteractionSource()
    }
    val (done, total) = NotesLogic.checkProgress(note)
    Column(
        modifier.fillMaxWidth()
            .pressScale(interaction, 0.98f)
            .clip(RoundedCornerShape(20.dp))
            .background(
                Brush.verticalGradient(
                    listOf(
                        skin.first.copy(alpha = 0.85f),
                        skin.second.copy(alpha = 0.85f))))
            .border(
                1.dp, skin.third.copy(alpha = 0.22f),
                RoundedCornerShape(20.dp))
            .combinedClickable(
                interactionSource = interaction,
                indication = null,
                onClick = onClick,
                onLongClick = onLongClick)
            .padding(horizontal = 14.dp, vertical = 11.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (note.pinned && !inBin) {
                GlyphIcon(Glyph.PIN, skin.third, 13.dp)
                Spacer(Modifier.width(6.dp))
            }
            if (note.locked) {
                GlyphIcon(
                    Glyph.LOCK,
                    Color.White.copy(alpha = 0.75f), 14.dp)
                Spacer(Modifier.width(6.dp))
            }
            Text(
                NotesLogic.displayTitle(note),
                style = cardText(
                    15f, FontWeight.SemiBold,
                    Color.White.copy(alpha = 0.96f)),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f))
            if (note.reminderMs > 0L && !inBin) {
                GlyphIcon(
                    Glyph.CLOCK,
                    Color.White.copy(alpha = 0.55f), 14.dp)
            }
        }
        Spacer(Modifier.height(3.dp))
        Text(
            NotesLogic.preview(note),
            style = cardText(
                13f, FontWeight.Normal,
                Color.White.copy(alpha = 0.62f)),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis)
        Spacer(Modifier.height(7.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                dateLabel(note.modifiedMs) +
                    if (note.folder.isNotBlank()) {
                        "  ·  " + note.folder
                    } else "",
                style = cardText(
                    11.5f, FontWeight.Medium,
                    Color.White.copy(alpha = 0.45f)),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f))
            if (!note.locked &&
                note.attachments.isNotEmpty()
            ) {
                val kinds = note.attachments
                    .map { it.kind }.distinct()
                kinds.forEach { kind ->
                    GlyphIcon(
                        when (kind) {
                            "VOICE" -> Glyph.MIC
                            "DOODLE" -> Glyph.PEN
                            "PHOTO" -> Glyph.IMAGE
                            else -> Glyph.DOC
                        },
                        Color.White.copy(alpha = 0.55f),
                        13.dp)
                    Spacer(Modifier.width(5.dp))
                }
            }
            if (showProgress && total > 0 && !note.locked) {
                Text(
                    "$done/$total",
                    style = cardText(
                        11.5f, FontWeight.SemiBold,
                        if (done == total) {
                            Color(0xFF30D158)
                        } else skin.third),
                    maxLines = 1)
            }
            if (inBin) {
                Spacer(Modifier.width(8.dp))
                HudPill("Restore", Color(0xFF30D158)) {
                    onRestore()
                }
                Spacer(Modifier.width(6.dp))
                HudPill("Delete", Color(0xFFFF453A)) {
                    onDeleteForever()
                }
            }
        }
        if (showProgress && total > 0 && !note.locked) {
            Spacer(Modifier.height(7.dp))
            val frac by animateFloatAsState(
                if (total == 0) 0f
                else done.toFloat() / total,
                spring(dampingRatio = 0.85f, stiffness = 300f),
                label = "checkProgress")
            Box(
                Modifier.fillMaxWidth().height(4.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(
                        Color.White.copy(alpha = 0.12f))
            ) {
                Box(
                    Modifier.fillMaxWidth(frac)
                        .fillMaxHeight()
                        .clip(RoundedCornerShape(2.dp))
                        .background(
                            if (done == total) {
                                Color(0xFF30D158)
                            } else skin.third)
                )
            }
        }
    }
}

// ---------------- editor ----------------

@Composable
private fun NoteEditor(
    session: EditorSession,
    settings: NotesSettings,
    incoming: NotesHub.PickResult?,
    onIncomingConsumed: () -> Unit,
    onPersist: (NotesLogic.NoteItem) -> Unit,
    onClose: () -> Unit,
    onDelete: (NotesLogic.NoteItem) -> Unit,
    onSettings: (NotesSettings) -> Unit
) {
    val context = LocalContext.current
    var working by remember(session.note.id) {
        mutableStateOf(session.note)
    }
    var sessionPin by remember(session.note.id) {
        mutableStateOf(session.pin)
    }
    var sheet by remember(session.note.id) {
        mutableStateOf(session.initialSheet)
    }
    var activeBlockId by remember(session.note.id) {
        mutableStateOf(
            session.note.blocks.firstOrNull()?.id ?: "")
    }
    val selections = remember(session.note.id) {
        mutableStateMapOf<String, TextRange>()
    }
    val focusRegistry = remember(session.note.id) {
        mutableMapOf<String, HudTextFocusState>()
    }
    val bringIntoView = remember(session.note.id) {
        mutableMapOf<String, BringIntoViewRequester>()
    }
    var pendingFocusBlock by remember {
        mutableStateOf<String?>(null)
    }
    var pendingFocusCursor by remember {
        mutableIntStateOf(-1)
    }
    val undoStack = remember(session.note.id) {
        NotesLogic.UndoStack<NotesLogic.NoteItem>()
    }
    var undoTick by remember { mutableIntStateOf(0) }
    var lastSaved by remember(session.note.id) {
        mutableStateOf<NotesLogic.NoteItem?>(null)
    }
    var lastPushMs by remember { mutableLongStateOf(0L) }
    var confirmDelete by remember { mutableStateOf(false) }
    var pinMode by remember { mutableStateOf("") }
    // pinMode: lock_set_1, lock_set_2, lock_verify
    var firstPin by remember { mutableStateOf("") }
    var findQuery by remember { mutableStateOf("") }
    var findIndex by remember { mutableIntStateOf(0) }
    val titleFocus = rememberHudTextFocus(
        "toolbox", autoFocus = session.isNew &&
            session.initialSheet == NoteSheet.NONE)
    var titleValue by remember(session.note.id) {
        mutableStateOf(
            TextFieldValue(
                session.note.title,
                TextRange(session.note.title.length)))
    }

    val skin = skinOf(working)
    val topColour by animateColorAsState(
        skin.first, tween(350), label = "noteSkinTop")
    val bottomColour by animateColorAsState(
        skin.second, tween(350), label = "noteSkinBottom")

    fun snapshotForUndo(force: Boolean = false) {
        val now = System.currentTimeMillis()
        if (force || now - lastPushMs > 1200L) {
            undoStack.push(working)
            lastPushMs = now
            undoTick++
        }
    }

    fun update(
        next: NotesLogic.NoteItem, undoable: Boolean = true,
        forceUndo: Boolean = false
    ) {
        if (undoable) snapshotForUndo(forceUndo)
        working = next
    }

    fun updateBlock(
        blockId: String,
        undoable: Boolean = true,
        forceUndo: Boolean = false,
        transform: (NotesLogic.NoteBlock) ->
            NotesLogic.NoteBlock
    ) {
        update(
            working.copy(
                blocks = working.blocks.map {
                    if (it.id == blockId) transform(it)
                    else it
                }),
            undoable, forceUndo)
    }

    fun persistedForm(
        note: NotesLogic.NoteItem
    ): NotesLogic.NoteItem {
        val stamped = note.copy(
            modifiedMs = System.currentTimeMillis())
        val pin = sessionPin
        return if (pin != null) {
            NotesLogic.locked(stamped, pin)
        } else stamped
    }

    fun saveNow(force: Boolean = false): Boolean {
        if (!force && session.isNew && lastSaved == null &&
            NotesLogic.isEmpty(working)
        ) {
            return false
        }
        val form = persistedForm(working)
        onPersist(form)
        lastSaved = working
        return true
    }

    fun close() {
        titleFocus.dismiss("note-close")
        focusRegistry.values.forEach {
            it.dismiss("note-close")
        }
        val voiceActive = NotesVoice.isActive
        if (voiceActive) NotesVoice.stop(save = true)
        saveNow(force = voiceActive)
        onClose()
    }

    // Autosave (debounced) — Done/back never lose work.
    LaunchedEffect(working) {
        delay(if (sessionPin != null) 1600L else 700L)
        if (working != lastSaved &&
            !(session.isNew && lastSaved == null &&
                NotesLogic.isEmpty(working))
        ) {
            saveNow()
        }
    }
    // Voice sheet opened from list quick action.
    LaunchedEffect(Unit) {
        if (session.initialSheet == NoteSheet.VOICE &&
            !NotesVoice.isActive
        ) {
            NotesVoice.requestStart(context, working.id)
        }
    }
    // Attachment landed (photo/file/doodle/voice).
    LaunchedEffect(incoming) {
        val pick = incoming ?: return@LaunchedEffect
        if (pick.noteId != working.id) return@LaunchedEffect
        onIncomingConsumed()
        if (working.attachments.any {
                it.id == pick.attachment.id
            }
        ) return@LaunchedEffect
        if (working.attachments.size >=
            NotesLogic.MAX_ATTACHMENTS
        ) {
            ImportantPopupHub.show(
                context, "notes_att_cap", "Notes",
                "This note already has " +
                    "${NotesLogic.MAX_ATTACHMENTS} " +
                    "attachments.")
            return@LaunchedEffect
        }
        update(
            working.copy(
                attachments = working.attachments +
                    pick.attachment),
            forceUndo = true)
        if (sheet == NoteSheet.VOICE &&
            pick.attachment.kind == "VOICE"
        ) {
            sheet = NoteSheet.NONE
        }
        Actions.haptic(context)
    }
    LaunchedEffect(pendingFocusBlock) {
        val id = pendingFocusBlock
            ?: return@LaunchedEffect
        // v4.2.76 checklist Enter: the new block may not
        // have registered its focus holder after 60ms, and
        // clearing anyway left the cursor on the upper
        // line. Retry until the holder exists.
        repeat(20) {
            delay(50L)
            val holder = focusRegistry[id]
            if (holder != null) {
                holder.request("note-block")
                pendingFocusBlock = null
                return@LaunchedEffect
            }
        }
        pendingFocusBlock = null
    }

    val dirty = working != lastSaved &&
        !(session.isNew && lastSaved == null &&
            NotesLogic.isEmpty(working))
    RegisterCloseContext(
        "Save note?", dirty
    ) {
        if (NotesVoice.isActive) {
            NotesVoice.stop(save = true)
        }
        saveNow()
        true
    }

    val findHits = remember(working, findQuery) {
        NotesLogic.findHits(working, findQuery)
    }
    LaunchedEffect(findHits.size) {
        if (findIndex >= findHits.size) findIndex = 0
    }
    LaunchedEffect(findIndex, sheet) {
        if (sheet == NoteSheet.FIND &&
            findHits.isNotEmpty()
        ) {
            val hit = findHits[
                findIndex.coerceIn(0, findHits.lastIndex)]
            val blockId = working.blocks
                .getOrNull(hit.blockIndex)?.id
            if (blockId != null) {
                try {
                    bringIntoView[blockId]
                        ?.bringIntoView()
                } catch (t: Throwable) { }
            }
        }
    }

    fun activeBlock(): NotesLogic.NoteBlock? =
        working.blocks.firstOrNull { it.id == activeBlockId }
            ?: working.blocks.lastOrNull()

    fun selectionOf(
        block: NotesLogic.NoteBlock
    ): TextRange {
        val sel = selections[block.id]
        return if (sel == null || sel.collapsed) {
            TextRange(0, block.text.length)
        } else sel
    }

    Box(
        Modifier.fillMaxSize().background(
            Brush.verticalGradient(
                listOf(topColour, bottomColour)))
    ) {
        Column(
            Modifier.fillMaxSize().padding(
                horizontal = 16.dp, vertical = 12.dp)
        ) {
            // Top bar: back · undo · redo · ⋯ · Done
            Row(verticalAlignment = Alignment.CenterVertically) {
                NoteIconButton(
                    Glyph.ARROW_BACK, "note_back") { close() }
                Spacer(Modifier.width(6.dp))
                @Suppress("UNUSED_EXPRESSION") undoTick
                NoteIconButton(
                    Glyph.REPLY, "note_undo",
                    enabled = undoStack.canUndo
                ) {
                    undoStack.undo(working)?.let { prev ->
                        working = prev
                        titleValue = TextFieldValue(
                            prev.title,
                            TextRange(prev.title.length))
                        undoTick++
                    }
                }
                NoteIconButton(
                    Glyph.SEND, "note_redo",
                    enabled = undoStack.canRedo,
                    flip = true
                ) {
                    undoStack.redo(working)?.let { next ->
                        working = next
                        titleValue = TextFieldValue(
                            next.title,
                            TextRange(next.title.length))
                        undoTick++
                    }
                }
                Spacer(Modifier.weight(1f))
                NoteIconButton(
                    Glyph.TUNE, "note_menu") {
                    sheet = NoteSheet.MENU
                }
                Spacer(Modifier.width(8.dp))
                Box(
                    Modifier.clip(RoundedCornerShape(18.dp))
                        .background(skin.third)
                        .noRippleClick("note_done") { close() }
                        .padding(
                            horizontal = 18.dp,
                            vertical = 9.dp)
                ) {
                    Text(
                        "Done",
                        style = cardText(
                            14f, FontWeight.Bold, Color.Black),
                        maxLines = 1)
                }
            }
            Spacer(Modifier.height(8.dp))
            // Title + date
            CompositionLocalProvider(
                LocalTextSelectionColors provides
                    TextSelectionColors(
                        handleColor = skin.third,
                        backgroundColor =
                            skin.third.copy(alpha = 0.35f))
            ) {
                Box {
                    if (titleValue.text.isEmpty()) {
                        Text(
                            "Title",
                            style = cardText(
                                23f, FontWeight.Bold,
                                Color.White.copy(alpha = 0.35f)),
                            maxLines = 1)
                    }
                    BasicTextField(
                        value = titleValue,
                        onValueChange = { v ->
                            val clean = v.copy(
                                text = v.text
                                    .replace("\n", " ")
                                    .take(120))
                            titleValue = clean
                            if (clean.text != working.title) {
                                update(
                                    working.copy(
                                        title = clean.text))
                            }
                        },
                        singleLine = true,
                        textStyle = cardText(
                            23f, FontWeight.Bold,
                            Color.White.copy(alpha = 0.97f)),
                        cursorBrush = SolidColor(skin.third),
                        keyboardOptions = KeyboardOptions(
                            imeAction = ImeAction.Next),
                        keyboardActions = KeyboardActions(
                            onNext = {
                                val first = working.blocks
                                    .firstOrNull()
                                if (first != null) {
                                    pendingFocusBlock =
                                        first.id
                                }
                            }),
                        modifier = Modifier.fillMaxWidth()
                            .testTag("note_title")
                            .focusRequester(titleFocus.focusRequester)
                            .onFocusChanged {
                                titleFocus.onFocusChanged(it)
                            }
                            .semantics {
                                contentDescription =
                                    "Note title"
                            }
                    )
                }
            }
            Spacer(Modifier.height(2.dp))
            Text(
                dateLabel(
                    if (session.isNew) {
                        working.createdMs
                    } else working.modifiedMs) +
                    "  ·  " +
                    NotesLogic.wordCount(working) +
                    " words" +
                    if (working.folder.isNotBlank()) {
                        "  ·  " + working.folder
                    } else "",
                style = cardText(
                    11.5f, FontWeight.Medium,
                    Color.White.copy(alpha = 0.45f)),
                maxLines = 1)
            Spacer(Modifier.height(8.dp))
            // Blocks + attachments
            Column(
                Modifier.fillMaxWidth().weight(1f)
                    .verticalScroll(rememberScrollState())
            ) {
                working.blocks.forEachIndexed { index, block ->
                    key(block.id) {
                        if (block.kind ==
                            NotesLogic.BlockKind.TABLE
                        ) {
                            TableBlock(
                                block = block,
                                accent = skin.third,
                                active =
                                    activeBlockId == block.id,
                                onActive = {
                                    activeBlockId = block.id
                                },
                                onChange = { table ->
                                    updateBlock(block.id) {
                                        it.copy(table = table)
                                    }
                                },
                                onDelete = {
                                    update(
                                        working.copy(
                                            blocks = working
                                                .blocks.filter {
                                                    it.id !=
                                                        block.id
                                                }.ifEmpty {
                                                    listOf(
                                                        NotesLogic
                                                            .NoteBlock(
                                                                working
                                                                    .id +
                                                                    "_b" +
                                                                    System
                                                                        .currentTimeMillis()))
                                                }),
                                        forceUndo = true)
                                })
                        } else {
                            NoteBlockField(
                                block = block,
                                number = NotesLogic
                                    .numberAt(
                                        working.blocks, index),
                                accent = skin.third,
                                selection =
                                    selections[block.id],
                                findHits = findHits
                                    .filter {
                                        it.blockIndex == index
                                    },
                                currentHit = findHits
                                    .getOrNull(findIndex)
                                    ?.takeIf {
                                        it.blockIndex == index
                                    },
                                focusRegistry = focusRegistry,
                                bringIntoView = bringIntoView,
                                pendingCursor =
                                    if (pendingFocusCursor >= 0 &&
                                        activeBlockId ==
                                        block.id
                                    ) pendingFocusCursor
                                    else -1,
                                onCursorConsumed = {
                                    pendingFocusCursor = -1
                                },
                                onActive = {
                                    activeBlockId = block.id
                                },
                                onSelection = { sel ->
                                    selections[block.id] = sel
                                },
                                onTextChange = { newText,
                                    cursor ->
                                    updateBlock(block.id) { b ->
                                        b.copy(
                                            text = newText,
                                            spans = NotesLogic
                                                .adjustSpans(
                                                    b.spans,
                                                    b.text,
                                                    newText))
                                    }
                                    selections[block.id] =
                                        TextRange(cursor)
                                },
                                onEnter = { cursor ->
                                    val newId = NotesLogic
                                        .newId(
                                            "b",
                                            System
                                                .currentTimeMillis(),
                                            (working.blocks
                                                .size * 31 +
                                                cursor))
                                    val (blocks, focusIdx, _) =
                                        NotesLogic.splitBlock(
                                            working.blocks,
                                            index, cursor,
                                            newId)
                                    update(
                                        working.copy(
                                            blocks = blocks),
                                        forceUndo = true)
                                    val focusBlock =
                                        blocks.getOrNull(
                                            focusIdx)
                                    if (focusBlock != null) {
                                        activeBlockId =
                                            focusBlock.id
                                        selections[
                                            focusBlock.id] =
                                            TextRange(0)
                                        pendingFocusCursor = 0
                                        pendingFocusBlock =
                                            focusBlock.id
                                    }
                                },
                                onBackspaceAtStart = {
                                    val merged = NotesLogic
                                        .mergeWithPrevious(
                                            working.blocks,
                                            index)
                                    if (merged != null) {
                                        val (blocks, joinAt) =
                                            merged
                                        update(
                                            working.copy(
                                                blocks = blocks),
                                            forceUndo = true)
                                        val prev = blocks
                                            .getOrNull(
                                                index - 1)
                                        if (prev != null) {
                                            activeBlockId =
                                                prev.id
                                            selections[prev.id] =
                                                TextRange(joinAt)
                                            pendingFocusCursor =
                                                joinAt
                                            pendingFocusBlock =
                                                prev.id
                                        }
                                        true
                                    } else false
                                },
                                onToggleCheck = {
                                    updateBlock(
                                        block.id,
                                        forceUndo = true) {
                                        it.copy(
                                            checked =
                                                !it.checked)
                                    }
                                })
                        }
                    }
                }
                if (working.attachments.isNotEmpty()) {
                    Spacer(Modifier.height(10.dp))
                    working.attachments.forEach { att ->
                        key(att.id) {
                            AttachmentView(
                                att = att,
                                accent = skin.third,
                                onRemove = {
                                    update(
                                        working.copy(
                                            attachments =
                                                working
                                                    .attachments
                                                    .filter {
                                                        it.id !=
                                                            att.id
                                                    }),
                                        forceUndo = true)
                                })
                            Spacer(Modifier.height(8.dp))
                        }
                    }
                }
                Spacer(Modifier.height(12.dp))
            }
            // Bottom toolbar: Smart · checklist · Aa ·
            // voice · +
            Row(
                Modifier.fillMaxWidth()
                    .clip(RoundedCornerShape(26.dp))
                    .background(
                        Color.White.copy(alpha = 0.07f))
                    .border(
                        1.dp,
                        Color.White.copy(alpha = 0.10f),
                        RoundedCornerShape(26.dp))
                    .padding(
                        horizontal = 8.dp, vertical = 6.dp),
                horizontalArrangement =
                    Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically
            ) {
                ToolbarButton(
                    Glyph.SPARKLE, "Smart pen",
                    active = sheet == NoteSheet.SMART,
                    accent = skin.third
                ) { sheet = NoteSheet.SMART }
                ToolbarButton(
                    Glyph.CHECK, "Checklist",
                    active = activeBlock()?.kind ==
                        NotesLogic.BlockKind.CHECK,
                    accent = skin.third
                ) {
                    val block = activeBlock()
                    if (block == null ||
                        block.kind ==
                        NotesLogic.BlockKind.TABLE
                    ) {
                        val newBlock = NotesLogic.NoteBlock(
                            id = NotesLogic.newId(
                                "b",
                                System.currentTimeMillis(),
                                working.blocks.size),
                            kind = NotesLogic.BlockKind.CHECK)
                        update(
                            working.copy(
                                blocks = working.blocks +
                                    newBlock),
                            forceUndo = true)
                        activeBlockId = newBlock.id
                        pendingFocusBlock = newBlock.id
                    } else {
                        updateBlock(
                            block.id, forceUndo = true) {
                            it.copy(
                                kind = if (it.kind ==
                                    NotesLogic.BlockKind.CHECK
                                ) NotesLogic.BlockKind.TEXT
                                else NotesLogic
                                    .BlockKind.CHECK,
                                checked = false)
                        }
                    }
                }
                Box(
                    Modifier.size(46.dp)
                        .clip(CircleShape)
                        .background(
                            if (sheet == NoteSheet.FORMAT) {
                                skin.third.copy(alpha = 0.25f)
                            } else Color.Transparent)
                        .noRippleClick("note_format") {
                            sheet = NoteSheet.FORMAT
                        }
                        .semantics {
                            contentDescription = "Format"
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        "Aa",
                        style = cardText(
                            17f, FontWeight.Bold,
                            if (sheet == NoteSheet.FORMAT) {
                                skin.third
                            } else Color.White.copy(
                                alpha = 0.9f)))
                }
                ToolbarButton(
                    Glyph.MIC, "Voice note",
                    active = NotesVoice.isActive ||
                        sheet == NoteSheet.VOICE,
                    accent = if (NotesVoice.isActive) {
                        Color(0xFFFF453A)
                    } else skin.third
                ) {
                    sheet = NoteSheet.VOICE
                    if (!NotesVoice.isActive) {
                        saveNow()
                        NotesVoice.requestStart(
                            context, working.id)
                    }
                }
                ToolbarButton(
                    Glyph.NOTE, "Add",
                    active = sheet == NoteSheet.ADD,
                    accent = skin.third,
                    labelOverride = "+"
                ) { sheet = NoteSheet.ADD }
            }
        }

        // ---- sheets ----
        NoteSheetHost(
            visible = sheet == NoteSheet.FORMAT,
            onDismiss = { sheet = NoteSheet.NONE }
        ) {
            FormatSheet(
                block = activeBlock(),
                selection = activeBlock()?.let {
                    selectionOf(it)
                },
                accent = skin.third,
                onStyle = { style ->
                    activeBlock()?.let { b ->
                        updateBlock(b.id, forceUndo = true) {
                            it.copy(style = style)
                        }
                    }
                },
                onMark = { kind ->
                    activeBlock()?.let { b ->
                        val sel = selectionOf(b)
                        updateBlock(b.id, forceUndo = true) {
                            it.copy(
                                spans = NotesLogic.toggleMark(
                                    it.spans, sel.start,
                                    sel.end, kind,
                                    it.text.length))
                        }
                    }
                },
                onKind = { kind ->
                    activeBlock()?.let { b ->
                        updateBlock(b.id, forceUndo = true) {
                            it.copy(
                                kind = if (it.kind == kind) {
                                    NotesLogic.BlockKind.TEXT
                                } else kind,
                                checked = false)
                        }
                    }
                },
                onIndent = { delta ->
                    activeBlock()?.let { b ->
                        updateBlock(b.id, forceUndo = true) {
                            it.copy(
                                indent = (it.indent + delta)
                                    .coerceIn(0, 4))
                        }
                    }
                },
                onAlign = {
                    activeBlock()?.let { b ->
                        updateBlock(b.id, forceUndo = true) {
                            it.copy(
                                align = when (it.align) {
                                    NotesLogic.Align.START ->
                                        NotesLogic.Align.CENTER
                                    NotesLogic.Align.CENTER ->
                                        NotesLogic.Align.END
                                    NotesLogic.Align.END ->
                                        NotesLogic.Align.START
                                })
                        }
                    }
                },
                onFont = { font ->
                    activeBlock()?.let { b ->
                        val sel = selections[b.id]
                        if (sel != null && !sel.collapsed) {
                            updateBlock(
                                b.id, forceUndo = true) {
                                it.copy(
                                    spans = NotesLogic
                                        .setSpanAttr(
                                            it.spans, sel.start,
                                            sel.end,
                                            it.text.length,
                                            font = font))
                            }
                        } else {
                            updateBlock(
                                b.id, forceUndo = true) {
                                it.copy(font = font)
                            }
                        }
                    }
                },
                onSize = { delta ->
                    activeBlock()?.let { b ->
                        val sel = selections[b.id]
                        val base = if (b.size > 0) b.size
                        else b.style.sizeSp
                        val next = (base + delta)
                            .coerceIn(11, 32)
                        if (sel != null && !sel.collapsed) {
                            updateBlock(
                                b.id, forceUndo = true) {
                                it.copy(
                                    spans = NotesLogic
                                        .setSpanAttr(
                                            it.spans, sel.start,
                                            sel.end,
                                            it.text.length,
                                            size = next))
                            }
                        } else {
                            updateBlock(
                                b.id, forceUndo = true) {
                                it.copy(size = next)
                            }
                        }
                    }
                },
                onColour = { argb ->
                    activeBlock()?.let { b ->
                        val sel = selections[b.id]
                        if (sel != null && !sel.collapsed) {
                            updateBlock(
                                b.id, forceUndo = true) {
                                it.copy(
                                    spans = NotesLogic
                                        .setSpanAttr(
                                            it.spans, sel.start,
                                            sel.end,
                                            it.text.length,
                                            color = argb))
                            }
                        } else {
                            updateBlock(
                                b.id, forceUndo = true) {
                                it.copy(color = argb)
                            }
                        }
                    }
                })
        }
        NoteSheetHost(
            visible = sheet == NoteSheet.ADD,
            onDismiss = { sheet = NoteSheet.NONE }
        ) {
            AddSheet(
                accent = skin.third,
                onPick = { mode ->
                    sheet = NoteSheet.NONE
                    saveNow(force = true)
                    if (!NotesHub.launchPick(
                            context, mode, working.id)
                    ) {
                        ImportantPopupHub.show(
                            context, "notes_pick_fail",
                            "Notes", "Could not open picker.")
                    }
                },
                onDoodle = {
                    sheet = NoteSheet.NONE
                    saveNow(force = true)
                    NotesHub.pendingDoodleNoteId = working.id
                    NotesHub.pendingDoodleSinceMs =
                        System.currentTimeMillis()
                    NotesHub.reopenNoteId = working.id
                    titleFocus.dismiss("note-doodle")
                    ToolboxHub.openHudMode(context, "draw")
                },
                onTable = {
                    sheet = NoteSheet.NONE
                    val tableBlock = NotesLogic.NoteBlock(
                        id = NotesLogic.newId(
                            "b", System.currentTimeMillis(),
                            working.blocks.size),
                        kind = NotesLogic.BlockKind.TABLE,
                        table = NotesLogic.tableResized(
                            emptyList(), 3, 3))
                    val idx = working.blocks.indexOfFirst {
                        it.id == activeBlockId
                    }
                    val blocks = working.blocks
                        .toMutableList()
                    blocks.add(
                        if (idx >= 0) idx + 1
                        else blocks.size, tableBlock)
                    update(
                        working.copy(blocks = blocks),
                        forceUndo = true)
                    activeBlockId = tableBlock.id
                })
        }
        NoteSheetHost(
            visible = sheet == NoteSheet.MENU,
            onDismiss = { sheet = NoteSheet.NONE }
        ) {
            MenuRow(Glyph.SEARCH, "Find") {
                sheet = NoteSheet.FIND
            }
            MenuRow(
                Glyph.PIN,
                if (working.pinned) "Unpin"
                else "Pin to top") {
                update(
                    working.copy(pinned = !working.pinned),
                    undoable = false)
                saveNow()
                sheet = NoteSheet.NONE
            }
            MenuRow(Glyph.SEND, "Pin to island") {
                sheet = NoteSheet.NONE
                saveNow()
                ToolboxHub.pinNote(
                    context,
                    NotesLogic.plainText(working).lines()
                        .firstOrNull { it.isNotBlank() }
                        ?: NotesLogic.displayTitle(working))
            }
            MenuRow(Glyph.SPARKLE, "Skins") {
                sheet = NoteSheet.SKINS
            }
            MenuRow(
                Glyph.CLOCK,
                if (working.reminderMs > 0L) {
                    "Reminder · " +
                        dateLabel(working.reminderMs)
                } else "Set reminder") {
                sheet = NoteSheet.REMINDER
            }
            MenuRow(Glyph.FOLDER, "Move") {
                sheet = NoteSheet.MOVE
            }
            if (sessionPin != null) {
                MenuRow(Glyph.LOCK_OPEN, "Remove lock") {
                    sessionPin = null
                    sheet = NoteSheet.NONE
                    // Persist plaintext now.
                    onPersist(
                        working.copy(
                            modifiedMs = System
                                .currentTimeMillis()))
                    lastSaved = working
                }
            } else {
                MenuRow(Glyph.LOCK, "Lock") {
                    sheet = NoteSheet.NONE
                    pinMode = if (Prefs.notesPinVerifier
                            .isBlank()
                    ) "lock_set_1" else "lock_verify"
                }
            }
            MenuRow(Glyph.HOME, "Add to Home") {
                sheet = NoteSheet.NONE
                saveNow()
                // Collapse HUD so launcher dialog is touchable,
                // sheet exits first (overlap bug v4.2.76).
                ToolboxHub.close()
                android.os.Handler(
                    android.os.Looper.getMainLooper())
                    .postDelayed({
                val ok = NotesHub.requestPinShortcut(
                    context,
                    if (sessionPin != null) {
                        NotesLogic.locked(
                            working, sessionPin!!)
                    } else working)
                if (!ok) {
                    ImportantPopupHub.show(
                        context, "notes_home_fail", "Notes",
                        "This launcher does not support " +
                            "pinned shortcuts.")
                }
                    }, 380L)
            }
            MenuRow(Glyph.SHARE, "Share") {
                sheet = NoteSheet.NONE
                shareNote(context, working)
            }
            MenuRow(Glyph.COPY, "Duplicate") {
                sheet = NoteSheet.NONE
                saveNow()
                val now = System.currentTimeMillis()
                val duplicate = working.copy(
                        id = NotesLogic.newId(
                            "note", now,
                            working.id.hashCode()),
                        title = if (working.title.isBlank()) {
                            ""
                        } else working.title + " copy",
                        pinned = false, reminderMs = 0L,
                        createdMs = now, modifiedMs = now)
                onPersist(
                    if (sessionPin != null) {
                        NotesLogic.locked(
                            duplicate, sessionPin!!)
                    } else duplicate)
            }
            MenuRow(Glyph.SETTINGS, "Settings") {
                sheet = NoteSheet.SETTINGS
            }
            MenuRow(Glyph.TRASH, "Delete", danger = true) {
                sheet = NoteSheet.NONE
                confirmDelete = true
            }
        }
        NoteSheetHost(
            visible = sheet == NoteSheet.SKINS,
            onDismiss = { sheet = NoteSheet.NONE }
        ) {
            Text(
                "Skins",
                style = cardText(15f, FontWeight.SemiBold),
                modifier = Modifier.padding(
                    horizontal = 6.dp, vertical = 6.dp))
            Row(
                Modifier.fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement =
                    Arrangement.spacedBy(12.dp)
            ) {
                SkinColours.forEachIndexed { i, colours ->
                    Column(
                        horizontalAlignment =
                            Alignment.CenterHorizontally,
                        modifier = Modifier
                            .noRippleClick("note_skin_$i") {
                                update(
                                    working.copy(skin = i),
                                    undoable = false)
                                saveNow()
                            }
                    ) {
                        Box(
                            Modifier.size(46.dp)
                                .clip(CircleShape)
                                .background(
                                    Brush.verticalGradient(
                                        listOf(
                                            colours.first,
                                            colours.second)))
                                .border(
                                    if (working.skin == i) {
                                        2.dp
                                    } else 1.dp,
                                    if (working.skin == i) {
                                        colours.third
                                    } else Color.White.copy(
                                        alpha = 0.2f),
                                    CircleShape),
                            contentAlignment =
                                Alignment.Center
                        ) {
                            if (working.skin == i) {
                                GlyphIcon(
                                    Glyph.CHECK,
                                    colours.third, 18.dp)
                            }
                        }
                        Spacer(Modifier.height(4.dp))
                        Text(
                            NotesLogic.SKINS[i],
                            style = cardText(
                                11f, FontWeight.Medium,
                                Color.White.copy(
                                    alpha = 0.75f)))
                    }
                }
            }
            Spacer(Modifier.height(6.dp))
        }
        NoteSheetHost(
            visible = sheet == NoteSheet.MOVE,
            onDismiss = { sheet = NoteSheet.NONE }
        ) {
            MoveRows(
                current = working.folder,
                onPick = { f ->
                    update(
                        working.copy(folder = f),
                        undoable = false)
                    saveNow()
                    sheet = NoteSheet.NONE
                })
        }
        NoteSheetHost(
            visible = sheet == NoteSheet.REMINDER,
            onDismiss = { sheet = NoteSheet.NONE }
        ) {
            ReminderSheet(
                note = working,
                accent = skin.third,
                onSet = { trigger, repeat ->
                    val updated = NotesHub.setReminder(
                        working, trigger, repeat)
                    working = updated
                    saveNow()
                    sheet = NoteSheet.NONE
                },
                onClear = {
                    working = NotesHub.clearReminder(working)
                    saveNow()
                    sheet = NoteSheet.NONE
                })
        }
        NoteSheetHost(
            visible = sheet == NoteSheet.FIND,
            onDismiss = { sheet = NoteSheet.NONE }
        ) {
            FindSheet(
                query = findQuery,
                hits = findHits.size,
                index = findIndex,
                accent = skin.third,
                onQuery = {
                    findQuery = it
                    findIndex = 0
                },
                onPrev = {
                    if (findHits.isNotEmpty()) {
                        findIndex = (findIndex - 1 +
                            findHits.size) % findHits.size
                    }
                },
                onNext = {
                    if (findHits.isNotEmpty()) {
                        findIndex =
                            (findIndex + 1) % findHits.size
                    }
                })
        }
        NoteSheetHost(
            visible = sheet == NoteSheet.SMART,
            onDismiss = { sheet = NoteSheet.NONE }
        ) {
            SmartSheet(
                note = working,
                accent = skin.third,
                onSuggestTitle = {
                    val title = NotesLogic
                        .suggestTitle(working)
                    if (title.isNotBlank()) {
                        titleValue = TextFieldValue(
                            title, TextRange(title.length))
                        update(
                            working.copy(title = title),
                            forceUndo = true)
                    }
                    sheet = NoteSheet.NONE
                },
                onSummarize = {
                    val summary = NotesLogic.summarize(
                        NotesLogic.plainText(working))
                    if (summary.isNotBlank()) {
                        val block = NotesLogic.NoteBlock(
                            id = NotesLogic.newId(
                                "b",
                                System.currentTimeMillis(),
                                working.blocks.size),
                            text = summary,
                            style = NotesLogic.ParaStyle.NOTE)
                        update(
                            working.copy(
                                blocks = working.blocks +
                                    block),
                            forceUndo = true)
                    }
                    sheet = NoteSheet.NONE
                },
                onCleanUp = {
                    update(
                        working.copy(
                            blocks = working.blocks.map { b ->
                                if (b.kind ==
                                    NotesLogic.BlockKind.TABLE
                                ) b else b.copy(
                                    text = NotesLogic
                                        .cleanUp(b.text),
                                    spans = emptyList())
                            }),
                        forceUndo = true)
                    sheet = NoteSheet.NONE
                },
                onChecklist = {
                    val blocks = NotesLogic.toChecklist(
                        working.blocks) { i ->
                        NotesLogic.newId(
                            "b",
                            System.currentTimeMillis() + i,
                            i)
                    }
                    update(
                        working.copy(blocks = blocks),
                        forceUndo = true)
                    sheet = NoteSheet.NONE
                })
        }
        NoteSheetHost(
            visible = sheet == NoteSheet.SETTINGS,
            onDismiss = { sheet = NoteSheet.NONE }
        ) {
            SettingsSheet(
                settings = settings,
                accent = skin.third,
                onSettings = onSettings)
        }
        NoteSheetHost(
            visible = sheet == NoteSheet.VOICE,
            onDismiss = { sheet = NoteSheet.NONE }
        ) {
            VoiceSheet(
                accent = skin.third,
                onDone = { sheet = NoteSheet.NONE })
        }
        NoteSheetHost(
            visible = confirmDelete,
            onDismiss = { confirmDelete = false }
        ) {
            Text(
                "Delete this note?",
                style = cardText(16f, FontWeight.SemiBold),
                modifier = Modifier.padding(
                    horizontal = 6.dp, vertical = 8.dp))
            MenuRow(Glyph.TRASH, "Delete", danger = true) {
                confirmDelete = false
                titleFocus.dismiss("note-delete")
                onDelete(
                    if (sessionPin != null) {
                        NotesLogic.locked(
                            working, sessionPin!!)
                    } else working)
            }
            MenuRow(Glyph.CLOSE, "Cancel") {
                confirmDelete = false
            }
        }
        if (pinMode.isNotBlank()) {
            PinPadSheet(
                title = when (pinMode) {
                    "lock_set_1" -> "Set a PIN"
                    "lock_set_2" -> "Confirm PIN"
                    else -> "Enter PIN to lock"
                },
                subtitle = "Locked notes are encrypted. " +
                    "Forgotten PIN cannot be recovered.",
                onCancel = {
                    pinMode = ""
                    firstPin = ""
                },
                onPin = { pin ->
                    when (pinMode) {
                        "lock_set_1" -> {
                            firstPin = pin
                            pinMode = "lock_set_2"
                            true
                        }
                        "lock_set_2" -> {
                            if (pin != firstPin) {
                                false
                            } else {
                                Prefs.notesPinVerifier =
                                    NotesLogic.pinVerifier(pin)
                                pinMode = ""
                                firstPin = ""
                                lockAndClose(
                                    working, pin, onPersist,
                                    onClose)
                                true
                            }
                        }
                        else -> {
                            if (!NotesLogic.pinMatches(
                                    pin,
                                    Prefs.notesPinVerifier)
                            ) {
                                false
                            } else {
                                pinMode = ""
                                lockAndClose(
                                    working, pin, onPersist,
                                    onClose)
                                true
                            }
                        }
                    }
                })
        }
    }
}

private fun lockAndClose(
    working: NotesLogic.NoteItem, pin: String,
    onPersist: (NotesLogic.NoteItem) -> Unit,
    onClose: () -> Unit
) {
    onPersist(
        NotesLogic.locked(
            working.copy(
                modifiedMs = System.currentTimeMillis()),
            pin))
    onClose()
}

// ---------------- blocks ----------------

private fun fontFamilyOf(font: Int): FontFamily =
    when (font) {
        1 -> NoteSerifFont
        2 -> NoteMonoFont
        3 -> NoteHandFont
        else -> IslandFont
    }

private fun annotatedBlock(
    block: NotesLogic.NoteBlock,
    findHits: List<NotesLogic.FindHit>,
    currentHit: NotesLogic.FindHit?,
    accent: Color
): AnnotatedString = buildAnnotatedString {
    append(block.text)
    block.spans.forEach { s ->
        val start = s.start.coerceIn(0, block.text.length)
        val end = s.end.coerceIn(start, block.text.length)
        if (end <= start) return@forEach
        addStyle(
            SpanStyle(
                fontWeight = if (s.bold) {
                    FontWeight.Bold
                } else null,
                fontStyle = if (s.italic) {
                    FontStyle.Italic
                } else null,
                textDecoration = when {
                    s.underline && s.strike ->
                        TextDecoration.combine(
                            listOf(
                                TextDecoration.Underline,
                                TextDecoration.LineThrough))
                    s.underline -> TextDecoration.Underline
                    s.strike -> TextDecoration.LineThrough
                    else -> null
                },
                background = if (s.highlight != 0L) {
                    Color(s.highlight)
                } else Color.Unspecified,
                color = if (s.color != 0L) {
                    Color(s.color)
                } else Color.Unspecified,
                fontSize = if (s.size > 0) {
                    s.size.sp
                } else androidx.compose.ui.unit
                    .TextUnit.Unspecified,
                fontFamily = if (s.font != 0) {
                    fontFamilyOf(s.font)
                } else null
            ), start, end)
    }
    findHits.forEach { hit ->
        val isCurrent = currentHit != null &&
            hit.start == currentHit.start &&
            hit.end == currentHit.end
        addStyle(
            SpanStyle(
                background = if (isCurrent) {
                    accent.copy(alpha = 0.75f)
                } else accent.copy(alpha = 0.30f),
                color = if (isCurrent) {
                    Color.Black
                } else Color.Unspecified
            ),
            hit.start.coerceIn(0, block.text.length),
            hit.end.coerceIn(0, block.text.length))
    }
}

@Composable
private fun NoteBlockField(
    block: NotesLogic.NoteBlock,
    number: Int,
    accent: Color,
    selection: TextRange?,
    findHits: List<NotesLogic.FindHit>,
    currentHit: NotesLogic.FindHit?,
    focusRegistry: MutableMap<String, HudTextFocusState>,
    bringIntoView: MutableMap<String, BringIntoViewRequester>,
    pendingCursor: Int,
    onCursorConsumed: () -> Unit,
    onActive: () -> Unit,
    onSelection: (TextRange) -> Unit,
    onTextChange: (String, Int) -> Unit,
    onEnter: (Int) -> Unit,
    onBackspaceAtStart: () -> Boolean,
    onToggleCheck: () -> Unit
) {
    val focus = rememberHudTextFocus(
        "toolbox", autoFocus = false)
    val requester = remember(block.id) {
        BringIntoViewRequester()
    }
    DisposableEffect(block.id) {
        focusRegistry[block.id] = focus
        bringIntoView[block.id] = requester
        onDispose {
            if (focusRegistry[block.id] === focus) {
                focusRegistry.remove(block.id)
            }
            if (bringIntoView[block.id] === requester) {
                bringIntoView.remove(block.id)
            }
        }
    }
    var value by remember(block.id) {
        mutableStateOf(
            TextFieldValue(
                annotatedString = AnnotatedString(block.text),
                selection = TextRange(block.text.length)))
    }
    // External changes (undo, format, smart pen, split):
    // adopt text, keep cursor sane.
    LaunchedEffect(block.text, block.spans, findHits,
        currentHit) {
        val sel = when {
            pendingCursor >= 0 -> TextRange(
                pendingCursor.coerceIn(
                    0, block.text.length))
            value.text == block.text -> value.selection
            else -> TextRange(
                value.selection.start.coerceIn(
                    0, block.text.length))
        }
        value = TextFieldValue(
            annotatedString = annotatedBlock(
                block, findHits, currentHit, accent),
            selection = sel)
        if (pendingCursor >= 0) onCursorConsumed()
    }
    LaunchedEffect(selection) {
        if (selection != null &&
            selection != value.selection &&
            selection.end <= block.text.length
        ) {
            value = value.copy(selection = selection)
        }
    }
    val sizeSp = if (block.size > 0) block.size
    else block.style.sizeSp
    val baseColour = when {
        block.checked -> Color.White.copy(alpha = 0.42f)
        block.color != 0L -> Color(block.color)
        block.style == NotesLogic.ParaStyle.NOTE ->
            Color.White.copy(alpha = 0.72f)
        else -> Color.White.copy(alpha = 0.95f)
    }
    Row(
        Modifier.fillMaxWidth()
            .bringIntoViewRequester(requester)
            .padding(
                start = (block.indent * 18).dp,
                top = when (block.style) {
                    NotesLogic.ParaStyle.TITLE -> 8.dp
                    NotesLogic.ParaStyle.HEADING,
                    NotesLogic.ParaStyle.SUBTITLE -> 6.dp
                    else -> 3.dp
                },
                bottom = 3.dp),
        verticalAlignment = Alignment.Top
    ) {
        when (block.kind) {
            NotesLogic.BlockKind.CHECK -> {
                val tickScale by animateFloatAsState(
                    if (block.checked) 1f else 0.6f,
                    spring(
                        dampingRatio = 0.55f,
                        stiffness = 420f),
                    label = "checkTick")
                Box(
                    Modifier.padding(top = 2.dp)
                        .size(24.dp).clip(CircleShape)
                        .background(
                            if (block.checked) {
                                Color(0xFF30D158)
                            } else Color.Transparent)
                        .border(
                            1.5.dp,
                            if (block.checked) {
                                Color(0xFF30D158)
                            } else Color.White.copy(
                                alpha = 0.45f),
                            CircleShape)
                        .noRippleClick("note_check") {
                            onToggleCheck()
                        }
                        .semantics {
                            contentDescription =
                                if (block.checked) {
                                    "Done, tap to undo"
                                } else "Mark done"
                        },
                    contentAlignment = Alignment.Center
                ) {
                    if (block.checked) {
                        Box(
                            Modifier.graphicsLayer {
                                scaleX = tickScale
                                scaleY = tickScale
                            }
                        ) {
                            GlyphIcon(
                                Glyph.CHECK, Color.Black,
                                14.dp)
                        }
                    }
                }
                Spacer(Modifier.width(10.dp))
            }
            NotesLogic.BlockKind.BULLET -> {
                Box(
                    Modifier.padding(top = 9.dp)
                        .size(6.dp).clip(CircleShape)
                        .background(accent))
                Spacer(Modifier.width(12.dp))
            }
            NotesLogic.BlockKind.NUMBER -> {
                Text(
                    "$number.",
                    style = cardText(
                        sizeSp.toFloat(), FontWeight.SemiBold,
                        accent),
                    modifier = Modifier
                        .width(24.dp)
                        .padding(top = 1.dp))
                Spacer(Modifier.width(4.dp))
            }
            else -> Unit
        }
        CompositionLocalProvider(
            LocalTextSelectionColors provides
                TextSelectionColors(
                    handleColor = accent,
                    backgroundColor =
                        accent.copy(alpha = 0.35f))
        ) {
            Box(Modifier.weight(1f)) {
                if (block.text.isEmpty()) {
                    Text(
                        when (block.kind) {
                            NotesLogic.BlockKind.CHECK ->
                                "To-do"
                            NotesLogic.BlockKind.BULLET,
                            NotesLogic.BlockKind.NUMBER ->
                                "List item"
                            else -> when (block.style) {
                                NotesLogic.ParaStyle.TITLE ->
                                    "Title"
                                NotesLogic.ParaStyle
                                    .SUBTITLE -> "Subtitle"
                                NotesLogic.ParaStyle
                                    .HEADING -> "Heading"
                                NotesLogic.ParaStyle.NOTE ->
                                    "Note"
                                else -> "Write…"
                            }
                        },
                        style = TextStyle(
                            fontFamily = fontFamilyOf(
                                block.font),
                            fontSize = sizeSp.sp,
                            fontWeight = when (block.style) {
                                NotesLogic.ParaStyle.TITLE,
                                NotesLogic.ParaStyle.HEADING ->
                                    FontWeight.Bold
                                NotesLogic.ParaStyle
                                    .SUBTITLE ->
                                    FontWeight.SemiBold
                                else -> FontWeight.Normal
                            },
                            color = Color.White.copy(
                                alpha = 0.32f),
                            textAlign = when (block.align) {
                                NotesLogic.Align.CENTER ->
                                    TextAlign.Center
                                NotesLogic.Align.END ->
                                    TextAlign.End
                                else -> TextAlign.Start
                            }),
                        modifier = Modifier.fillMaxWidth(),
                        maxLines = 1)
                }
                BasicTextField(
                    value = value,
                    onValueChange = { v ->
                        val oldText = block.text
                        val oldSel = value.selection
                        when {
                            v.text.contains('\n') -> {
                                val at = v.text
                                    .indexOf('\n')
                                val cleaned = v.text
                                    .removeRange(at, at + 1)
                                    .take(
                                        NotesLogic
                                            .MAX_BLOCK_CHARS)
                                if (cleaned != oldText) {
                                    onTextChange(cleaned, at)
                                }
                                onEnter(at)
                            }
                            v.text.length < oldText.length &&
                                oldSel.collapsed &&
                                oldSel.start == 0 &&
                                v.selection.start == 0 -> {
                                if (!onBackspaceAtStart()) {
                                    value = v
                                    onTextChange(
                                        v.text.take(
                                            NotesLogic
                                                .MAX_BLOCK_CHARS),
                                        v.selection.start)
                                }
                            }
                            else -> {
                                value = v
                                onSelection(v.selection)
                                if (v.text != oldText) {
                                    onTextChange(
                                        v.text.take(
                                            NotesLogic
                                                .MAX_BLOCK_CHARS),
                                        v.selection.start)
                                }
                            }
                        }
                    },
                    textStyle = TextStyle(
                        fontFamily = fontFamilyOf(block.font),
                        fontSize = sizeSp.sp,
                        lineHeight = (sizeSp * 1.38f).sp,
                        fontWeight = when (block.style) {
                            NotesLogic.ParaStyle.TITLE,
                            NotesLogic.ParaStyle.HEADING ->
                                FontWeight.Bold
                            NotesLogic.ParaStyle.SUBTITLE ->
                                FontWeight.SemiBold
                            else -> FontWeight.Normal
                        },
                        color = baseColour,
                        textDecoration = if (block.checked) {
                            TextDecoration.LineThrough
                        } else null,
                        textAlign = when (block.align) {
                            NotesLogic.Align.CENTER ->
                                TextAlign.Center
                            NotesLogic.Align.END ->
                                TextAlign.End
                            else -> TextAlign.Start
                        }),
                    cursorBrush = SolidColor(accent),
                    modifier = Modifier.fillMaxWidth()
                        .testTag("note_block_" + block.id)
                        .focusRequester(focus.focusRequester)
                        .onFocusChanged { state ->
                            focus.onFocusChanged(state)
                            if (state.isFocused) onActive()
                        }
                        .semantics {
                            contentDescription = "Note text"
                        }
                )
            }
        }
    }
}

@Composable
private fun TableBlock(
    block: NotesLogic.NoteBlock,
    accent: Color,
    active: Boolean,
    onActive: () -> Unit,
    onChange: (List<List<String>>) -> Unit,
    onDelete: () -> Unit
) {
    val keyboard =
        androidx.compose.ui.platform
            .LocalSoftwareKeyboardController.current
    val rows = block.table.size.coerceAtLeast(1)
    val cols = (block.table.firstOrNull()?.size ?: 1)
        .coerceAtLeast(1)
    Column(
        Modifier.fillMaxWidth().padding(vertical = 6.dp)
            .clip(RoundedCornerShape(14.dp))
            .border(
                1.dp, Color.White.copy(alpha = 0.16f),
                RoundedCornerShape(14.dp))
            .background(Color.White.copy(alpha = 0.04f))
            .padding(6.dp)
    ) {
        for (r in 0 until rows) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement =
                    Arrangement.spacedBy(4.dp)
            ) {
                for (c in 0 until cols) {
                    val cell = block.table
                        .getOrNull(r)?.getOrNull(c) ?: ""
                    var cellValue by remember(
                        block.id, r, c, cell) {
                        mutableStateOf(
                            TextFieldValue(
                                cell,
                                TextRange(cell.length)))
                    }
                    Box(
                        Modifier.weight(1f)
                            .clip(RoundedCornerShape(8.dp))
                            .background(
                                if (r == 0) {
                                    accent.copy(alpha = 0.14f)
                                } else Color.White.copy(
                                    alpha = 0.05f))
                            .padding(
                                horizontal = 8.dp,
                                vertical = 7.dp)
                    ) {
                        BasicTextField(
                            value = cellValue,
                            onValueChange = { v ->
                                val clean = v.copy(
                                    text = v.text
                                        .replace("\n", " ")
                                        .take(80))
                                cellValue = clean
                                if (clean.text != cell) {
                                    val table = block.table
                                        .mapIndexed { ri, row ->
                                            row.mapIndexed {
                                                ci, old ->
                                                if (ri == r &&
                                                    ci == c
                                                ) clean.text
                                                else old
                                            }
                                        }
                                    onChange(table)
                                }
                            },
                            singleLine = true,
                            textStyle = cardText(
                                13f,
                                if (r == 0) {
                                    FontWeight.SemiBold
                                } else FontWeight.Normal,
                                Color.White.copy(
                                    alpha = 0.94f)),
                            cursorBrush = SolidColor(accent),
                            modifier = Modifier.fillMaxWidth()
                                .onFocusChanged {
                                    if (it.isFocused) {
                                        onActive()
                                        OverlayController
                                            .setTextInputActive(
                                                true, "toolbox",
                                                "note-table",
                                                "table-cell")
                                        keyboard?.show()
                                    }
                                }
                                .semantics {
                                    contentDescription =
                                        "Table cell"
                                })
                    }
                }
            }
            if (r < rows - 1) Spacer(Modifier.height(4.dp))
        }
        AnimatedVisibility(
            visible = active,
            enter = fadeIn(tween(180)),
            exit = fadeOut(tween(120))
        ) {
            Row(
                Modifier.fillMaxWidth()
                    .padding(top = 8.dp)
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement =
                    Arrangement.spacedBy(6.dp)
            ) {
                HudPill("+ Row", accent) {
                    onChange(
                        NotesLogic.tableResized(
                            block.table, rows + 1, cols))
                }
                HudPill("+ Column", accent) {
                    onChange(
                        NotesLogic.tableResized(
                            block.table, rows, cols + 1))
                }
                if (rows > 1) {
                    HudPill("− Row",
                        Color.White.copy(alpha = 0.8f)) {
                        onChange(
                            NotesLogic.tableResized(
                                block.table, rows - 1, cols))
                    }
                }
                if (cols > 1) {
                    HudPill("− Column",
                        Color.White.copy(alpha = 0.8f)) {
                        onChange(
                            NotesLogic.tableResized(
                                block.table, rows, cols - 1))
                    }
                }
                HudPill("Delete table",
                    Color(0xFFFF453A)) { onDelete() }
            }
        }
    }
}

// ---------------- attachments ----------------

@Composable
private fun AttachmentView(
    att: NotesLogic.Attachment,
    accent: Color,
    onRemove: () -> Unit
) {
    val context = LocalContext.current
    Box(
        Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(Color.White.copy(alpha = 0.06f))
            .border(
                1.dp, Color.White.copy(alpha = 0.10f),
                RoundedCornerShape(18.dp))
    ) {
        when (att.kind) {
            "PHOTO", "DOODLE" -> {
                val bitmap by produceState<
                    android.graphics.Bitmap?>(null, att.ref) {
                    value = withContext(Dispatchers.IO) {
                        try {
                            val opts = BitmapFactory.Options()
                                .apply {
                                    inJustDecodeBounds = true
                                }
                            BitmapFactory.decodeFile(
                                att.ref, opts)
                            var sample = 1
                            while (maxOf(
                                    opts.outWidth,
                                    opts.outHeight) /
                                (sample * 2) >= 720
                            ) sample *= 2
                            BitmapFactory.decodeFile(
                                att.ref,
                                BitmapFactory.Options()
                                    .apply {
                                        inSampleSize = sample
                                    })
                        } catch (t: Throwable) {
                            null
                        }
                    }
                }
                Box(
                    Modifier.fillMaxWidth()
                        .heightIn(min = 90.dp, max = 220.dp)
                        .noRippleClick("note_att_open") {
                            openAttachment(context, att)
                        },
                    contentAlignment = Alignment.Center
                ) {
                    val bmp = bitmap
                    if (bmp != null) {
                        Image(
                            bitmap = bmp.asImageBitmap(),
                            contentDescription = att.title,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxWidth()
                                .heightIn(
                                    min = 90.dp, max = 220.dp))
                    } else {
                        GlyphIcon(
                            if (att.kind == "DOODLE") {
                                Glyph.PEN
                            } else Glyph.IMAGE,
                            accent, 26.dp)
                    }
                }
            }
            "VOICE" -> VoicePlayer(att, accent)
            else -> {
                Row(
                    Modifier.fillMaxWidth()
                        .noRippleClick("note_att_open") {
                            openAttachment(context, att)
                        }
                        .padding(
                            horizontal = 14.dp,
                            vertical = 12.dp),
                    verticalAlignment =
                        Alignment.CenterVertically
                ) {
                    GlyphIcon(Glyph.DOC, accent, 20.dp)
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            att.title.ifBlank { "File" },
                            style = cardText(
                                14f, FontWeight.Medium,
                                Color.White.copy(
                                    alpha = 0.94f)),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis)
                        val sizeKb = remember(att.ref) {
                            try {
                                File(att.ref).length() / 1024
                            } catch (t: Throwable) {
                                0L
                            }
                        }
                        Text(
                            if (sizeKb >= 1024) {
                                "%.1f MB".format(
                                    sizeKb / 1024f)
                            } else "$sizeKb KB",
                            style = cardText(
                                11.5f, FontWeight.Medium,
                                Color.White.copy(
                                    alpha = 0.5f)))
                    }
                    GlyphIcon(
                        Glyph.NORTH_EAST,
                        Color.White.copy(alpha = 0.55f),
                        16.dp)
                }
            }
        }
        Box(
            Modifier.align(Alignment.TopEnd)
                .padding(8.dp).size(30.dp)
                .clip(CircleShape)
                .background(Color.Black.copy(alpha = 0.45f))
                .noRippleClick("note_att_remove") {
                    onRemove()
                }
                .semantics {
                    contentDescription = "Remove attachment"
                },
            contentAlignment = Alignment.Center
        ) {
            GlyphIcon(Glyph.CLOSE, Color.White, 14.dp)
        }
    }
}

private fun openAttachment(
    context: android.content.Context,
    att: NotesLogic.Attachment
) {
    val file = File(att.ref)
    if (!file.exists()) {
        ImportantPopupHub.show(
            context, "notes_att_gone", "Notes",
            "This attachment file is missing.")
        return
    }
    val ext = file.extension.lowercase()
    val mime = MimeTypeMap.getSingleton()
        .getMimeTypeFromExtension(ext) ?: "*/*"
    val intent = Intent(Intent.ACTION_VIEW)
        .setDataAndType(
            NotesStore.fileUri(context, file), mime)
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    if (!BalLaunch.startActivity(context, intent)) {
        ImportantPopupHub.show(
            context, "notes_att_noapp", "Notes",
            "No app can open this file.")
    }
}

private fun shareNote(
    context: android.content.Context,
    note: NotesLogic.NoteItem
) {
    val text = NotesLogic.plainText(note)
    val photo = note.attachments.firstOrNull {
        (it.kind == "PHOTO" || it.kind == "DOODLE") &&
            File(it.ref).exists()
    }
    val intent = Intent(Intent.ACTION_SEND).apply {
        if (photo != null) {
            type = "image/*"
            putExtra(
                Intent.EXTRA_STREAM,
                NotesStore.fileUri(
                    context, File(photo.ref)))
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        } else {
            type = "text/plain"
        }
        putExtra(Intent.EXTRA_TEXT, text)
        putExtra(
            Intent.EXTRA_SUBJECT,
            NotesLogic.displayTitle(note))
    }
    if (!BalLaunch.startActivity(
            context,
            Intent.createChooser(intent, "Share note")
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    ) {
        ImportantPopupHub.show(
            context, "notes_share_fail", "Notes",
            "Could not share this note.")
    }
}

@Composable
private fun VoicePlayer(
    att: NotesLogic.Attachment, accent: Color
) {
    var playing by remember(att.id) { mutableStateOf(false) }
    var progress by remember(att.id) {
        mutableStateOf(0f)
    }
    val player = remember(att.id) { MediaPlayer() }
    DisposableEffect(att.id) {
        onDispose {
            try { player.release() } catch (t: Throwable) { }
        }
    }
    LaunchedEffect(playing) {
        while (playing) {
            try {
                val dur = player.duration
                if (dur > 0) {
                    progress = player.currentPosition
                        .toFloat() / dur
                }
            } catch (t: Throwable) { }
            delay(120L)
        }
    }
    val amps = remember(att.meta) {
        NotesLogic.voiceAmps(att.meta)
            .ifEmpty { List(48) { 8 } }
    }
    val duration = NotesLogic.voiceDurationMs(att.meta)
    Row(
        Modifier.fillMaxWidth().padding(
            horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier.size(42.dp).clip(CircleShape)
                .background(accent)
                .noRippleClick("note_voice_play") {
                    try {
                        if (playing) {
                            player.pause()
                            playing = false
                        } else {
                            if (progress >= 0.99f) {
                                player.seekTo(0)
                                progress = 0f
                            }
                            if (player.duration <= 0) {
                                player.reset()
                                player.setDataSource(att.ref)
                                player.prepare()
                                player.setOnCompletionListener {
                                    playing = false
                                    progress = 1f
                                }
                            }
                            player.start()
                            playing = true
                        }
                    } catch (t: Throwable) {
                        playing = false
                    }
                }
                .semantics {
                    contentDescription =
                        if (playing) "Pause" else "Play"
                },
            contentAlignment = Alignment.Center
        ) {
            GlyphIcon(
                if (playing) Glyph.PAUSE else Glyph.PLAY,
                Color.Black, 18.dp)
        }
        Spacer(Modifier.width(12.dp))
        WaveformBars(
            amps = amps, progress = progress,
            accent = accent,
            modifier = Modifier.weight(1f).height(38.dp))
        Spacer(Modifier.width(10.dp))
        Text(
            NotesLogic.formatDuration(
                (duration * (1f - progress)).toLong()),
            style = cardText(
                12.5f, FontWeight.SemiBold,
                Color.White.copy(alpha = 0.75f),
                tabular = true))
        Spacer(Modifier.width(26.dp))
    }
}

@Composable
private fun WaveformBars(
    amps: List<Int>, progress: Float, accent: Color,
    modifier: Modifier = Modifier
) {
    Canvas(modifier) {
        if (amps.isEmpty()) return@Canvas
        val barW = size.width / amps.size
        amps.forEachIndexed { i, amp ->
            val h = (amp / 100f).coerceIn(0.04f, 1f) *
                size.height
            val played = i.toFloat() / amps.size <= progress
            drawRoundRect(
                color = if (played) accent
                else Color.White.copy(alpha = 0.30f),
                topLeft = Offset(
                    i * barW + barW * 0.22f,
                    (size.height - h) / 2f),
                size = androidx.compose.ui.geometry.Size(
                    barW * 0.56f, h),
                cornerRadius = androidx.compose.ui.geometry
                    .CornerRadius(barW * 0.28f))
        }
    }
}

// ---------------- sheets & chrome ----------------

@Composable
private fun NoteSheetHost(
    visible: Boolean,
    onDismiss: () -> Unit,
    content: @Composable () -> Unit
) {
    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(tween(200)),
        exit = fadeOut(tween(160))
    ) {
        Box(
            Modifier.fillMaxSize()
                .background(Color.Black.copy(alpha = 0.42f))
                .noRippleClick("note_sheet_scrim") {
                    onDismiss()
                },
            contentAlignment = Alignment.BottomCenter
        ) {
            Column(
                Modifier.fillMaxWidth()
                    .heightIn(max = 560.dp)
                    .animateEnterExit(
                        enter = slideInVertically(
                            spring(
                                dampingRatio = 0.86f,
                                stiffness = 320f)) { it / 3 } +
                            fadeIn(tween(200)),
                        exit = slideOutVertically(
                            tween(200)) { it / 3 } +
                            fadeOut(tween(140)))
                    .clip(
                        RoundedCornerShape(
                            topStart = 26.dp,
                            topEnd = 26.dp))
                    .background(Color(0xFF1C1C22))
                    .border(
                        1.dp,
                        Color.White.copy(alpha = 0.10f),
                        RoundedCornerShape(
                            topStart = 26.dp,
                            topEnd = 26.dp))
                    .noRippleClick("note_sheet_card") { }
                    .padding(
                        horizontal = 14.dp, vertical = 10.dp)
            ) {
                Box(
                    Modifier.align(Alignment.CenterHorizontally)
                        .width(38.dp).height(4.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(
                            Color.White.copy(alpha = 0.28f)))
                Spacer(Modifier.height(8.dp))
                Column(
                    Modifier.fillMaxWidth()
                        .heightIn(max = 500.dp)
                        .verticalScroll(rememberScrollState())
                ) {
                    content()
                    Spacer(Modifier.height(6.dp))
                }
            }
        }
    }
}

@Composable
private fun MenuRow(
    glyph: Glyph, label: String,
    danger: Boolean = false,
    trailing: String? = null,
    onClick: () -> Unit
) {
    val colour = if (danger) Color(0xFFFF453A)
    else Color.White.copy(alpha = 0.92f)
    Row(
        Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .noRippleClick("note_menu_$label") { onClick() }
            .padding(horizontal = 10.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        GlyphIcon(glyph, colour, 19.dp)
        Spacer(Modifier.width(12.dp))
        Text(
            label,
            style = cardText(15f, FontWeight.Medium, colour),
            modifier = Modifier.weight(1f),
            maxLines = 1)
        if (trailing != null) {
            Text(
                trailing,
                style = cardText(
                    13f, FontWeight.Medium,
                    Color.White.copy(alpha = 0.5f)),
                maxLines = 1)
        }
    }
}

@Composable
private fun NoteIconButton(
    glyph: Glyph, id: String,
    size: androidx.compose.ui.unit.Dp = 40.dp,
    tint: Color = Color.White.copy(alpha = 0.9f),
    bg: Color = Color.White.copy(alpha = 0.08f),
    enabled: Boolean = true,
    flip: Boolean = false,
    onClick: () -> Unit
) {
    val interaction = remember(id) {
        MutableInteractionSource()
    }
    val context = LocalContext.current
    Box(
        Modifier.size(size).clip(CircleShape)
            .background(bg)
            .pressScale(interaction, 0.90f)
            .clickable(
                interactionSource = interaction,
                indication = null,
                enabled = enabled) {
                Actions.haptic(context)
                onClick()
            }
            .graphicsLayer {
                if (flip) scaleX = -1f
                alpha = if (enabled) 1f else 0.32f
            }
            .semantics { contentDescription = id },
        contentAlignment = Alignment.Center
    ) {
        GlyphIcon(glyph, tint, 18.dp)
    }
}

@Composable
private fun ToolbarButton(
    glyph: Glyph, label: String, active: Boolean,
    accent: Color, labelOverride: String? = null,
    onClick: () -> Unit
) {
    val bg by animateColorAsState(
        if (active) accent.copy(alpha = 0.25f)
        else Color.Transparent,
        tween(200), label = "toolbarBg")
    Box(
        Modifier.size(46.dp).clip(CircleShape)
            .background(bg)
            .noRippleClick("note_tool_$label") { onClick() }
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center
    ) {
        if (labelOverride != null) {
            Text(
                labelOverride,
                style = cardText(
                    22f, FontWeight.Medium,
                    if (active) accent
                    else Color.White.copy(alpha = 0.9f)))
        } else {
            GlyphIcon(
                glyph,
                if (active) accent
                else Color.White.copy(alpha = 0.9f),
                21.dp)
        }
    }
}

@Composable
private fun FormatSheet(
    block: NotesLogic.NoteBlock?,
    selection: TextRange?,
    accent: Color,
    onStyle: (NotesLogic.ParaStyle) -> Unit,
    onMark: (String) -> Unit,
    onKind: (NotesLogic.BlockKind) -> Unit,
    onIndent: (Int) -> Unit,
    onAlign: () -> Unit,
    onFont: (Int) -> Unit,
    onSize: (Int) -> Unit,
    onColour: (Long) -> Unit
) {
    if (block == null) {
        Text(
            "Tap a paragraph to format it.",
            style = cardText(
                14f, FontWeight.Medium,
                Color.White.copy(alpha = 0.7f)),
            modifier = Modifier.padding(8.dp))
        return
    }
    val sel = selection ?: TextRange(0, block.text.length)
    fun markOn(kind: String): Boolean {
        if (sel.end <= sel.start) return false
        val covered = BooleanArray(sel.end - sel.start)
        block.spans.forEach { s ->
            val on = when (kind) {
                "bold" -> s.bold
                "italic" -> s.italic
                "underline" -> s.underline
                "strike" -> s.strike
                "highlight" -> s.highlight != 0L
                else -> false
            }
            if (on) {
                for (i in maxOf(s.start, sel.start) until
                    minOf(s.end, sel.end)) {
                    covered[i - sel.start] = true
                }
            }
        }
        return covered.all { it }
    }
    // Paragraph styles
    Row(
        Modifier.fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        NotesLogic.ParaStyle.entries.forEach { style ->
            val selected = block.style == style
            Box(
                Modifier.clip(RoundedCornerShape(14.dp))
                    .background(
                        if (selected) {
                            accent.copy(alpha = 0.22f)
                        } else Color.White.copy(alpha = 0.07f))
                    .border(
                        1.dp,
                        if (selected) accent
                        else Color.White.copy(alpha = 0.12f),
                        RoundedCornerShape(14.dp))
                    .noRippleClick("note_style_${style.name}") {
                        onStyle(style)
                    }
                    .padding(
                        horizontal = 12.dp, vertical = 8.dp)
            ) {
                Text(
                    style.label,
                    style = TextStyle(
                        fontFamily = IslandFont,
                        fontSize = when (style) {
                            NotesLogic.ParaStyle.TITLE -> 17.sp
                            NotesLogic.ParaStyle.SUBTITLE ->
                                15.sp
                            NotesLogic.ParaStyle.HEADING ->
                                15.sp
                            NotesLogic.ParaStyle.NOTE -> 12.sp
                            else -> 14.sp
                        },
                        fontWeight = when (style) {
                            NotesLogic.ParaStyle.TITLE,
                            NotesLogic.ParaStyle.HEADING ->
                                FontWeight.Bold
                            NotesLogic.ParaStyle.SUBTITLE ->
                                FontWeight.SemiBold
                            else -> FontWeight.Normal
                        },
                        color = if (selected) accent
                        else Color.White.copy(alpha = 0.9f)),
                    maxLines = 1)
            }
        }
    }
    Spacer(Modifier.height(8.dp))
    // Marks
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceEvenly
    ) {
        MarkButton("B", markOn("bold"), accent,
            FontWeight.Bold) { onMark("bold") }
        MarkButton("I", markOn("italic"), accent,
            FontWeight.Normal, italic = true) {
            onMark("italic")
        }
        MarkButton("U", markOn("underline"), accent,
            FontWeight.Normal,
            decoration = TextDecoration.Underline) {
            onMark("underline")
        }
        MarkButton("S", markOn("strike"), accent,
            FontWeight.Normal,
            decoration = TextDecoration.LineThrough) {
            onMark("strike")
        }
        Box(
            Modifier.size(44.dp).clip(CircleShape)
                .background(
                    if (markOn("highlight")) {
                        NoteAccent.copy(alpha = 0.85f)
                    } else Color.White.copy(alpha = 0.08f))
                .noRippleClick("note_mark_highlight") {
                    onMark("highlight")
                }
                .semantics {
                    contentDescription = "Highlight"
                },
            contentAlignment = Alignment.Center
        ) {
            GlyphIcon(
                Glyph.PEN,
                if (markOn("highlight")) Color.Black
                else Color.White.copy(alpha = 0.9f),
                18.dp)
        }
    }
    Spacer(Modifier.height(8.dp))
    // Lists / indent / align
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceEvenly
    ) {
        ListButton(
            Glyph.CHECK, "Checklist",
            block.kind == NotesLogic.BlockKind.CHECK,
            accent) {
            onKind(NotesLogic.BlockKind.CHECK)
        }
        Box(
            Modifier.size(44.dp).clip(CircleShape)
                .background(
                    if (block.kind ==
                        NotesLogic.BlockKind.BULLET
                    ) accent.copy(alpha = 0.25f)
                    else Color.White.copy(alpha = 0.08f))
                .noRippleClick("note_list_bullet") {
                    onKind(NotesLogic.BlockKind.BULLET)
                }
                .semantics {
                    contentDescription = "Bullet list"
                },
            contentAlignment = Alignment.Center
        ) {
            Text(
                "•≡",
                style = cardText(
                    16f, FontWeight.Bold,
                    if (block.kind ==
                        NotesLogic.BlockKind.BULLET
                    ) accent
                    else Color.White.copy(alpha = 0.9f)))
        }
        Box(
            Modifier.size(44.dp).clip(CircleShape)
                .background(
                    if (block.kind ==
                        NotesLogic.BlockKind.NUMBER
                    ) accent.copy(alpha = 0.25f)
                    else Color.White.copy(alpha = 0.08f))
                .noRippleClick("note_list_number") {
                    onKind(NotesLogic.BlockKind.NUMBER)
                }
                .semantics {
                    contentDescription = "Numbered list"
                },
            contentAlignment = Alignment.Center
        ) {
            Text(
                "1≡",
                style = cardText(
                    15f, FontWeight.Bold,
                    if (block.kind ==
                        NotesLogic.BlockKind.NUMBER
                    ) accent
                    else Color.White.copy(alpha = 0.9f)))
        }
        MarkButton("⇤", false, accent, FontWeight.Normal) {
            onIndent(-1)
        }
        MarkButton("⇥", false, accent, FontWeight.Normal) {
            onIndent(1)
        }
        MarkButton(
            when (block.align) {
                NotesLogic.Align.START -> "☰"
                NotesLogic.Align.CENTER -> "≡"
                NotesLogic.Align.END -> "☷"
            },
            block.align != NotesLogic.Align.START,
            accent, FontWeight.Normal) { onAlign() }
    }
    Spacer(Modifier.height(8.dp))
    // Font
    Row(
        Modifier.fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        listOf(
            0 to "Default", 1 to "Serif",
            2 to "Mono", 3 to "Hand"
        ).forEach { (font, label) ->
            val selected = block.font == font
            Box(
                Modifier.clip(RoundedCornerShape(14.dp))
                    .background(
                        if (selected) {
                            accent.copy(alpha = 0.22f)
                        } else Color.White.copy(alpha = 0.07f))
                    .noRippleClick("note_font_$font") {
                        onFont(font)
                    }
                    .padding(
                        horizontal = 13.dp, vertical = 8.dp)
            ) {
                Text(
                    label,
                    style = TextStyle(
                        fontFamily = fontFamilyOf(font),
                        fontSize = if (font == 3) 17.sp else 14.sp,
                        color = if (selected) accent
                        else Color.White.copy(alpha = 0.9f)),
                    maxLines = 1)
            }
        }
        Spacer(Modifier.width(8.dp))
        // Size stepper
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.clip(
                RoundedCornerShape(14.dp))
                .background(Color.White.copy(alpha = 0.07f))
                .padding(horizontal = 6.dp, vertical = 4.dp)
        ) {
            Text(
                "A−",
                style = cardText(
                    14f, FontWeight.SemiBold,
                    Color.White.copy(alpha = 0.9f)),
                modifier = Modifier
                    .clip(RoundedCornerShape(10.dp))
                    .noRippleClick("note_size_down") {
                        onSize(-1)
                    }
                    .padding(
                        horizontal = 8.dp, vertical = 4.dp))
            Text(
                (if (block.size > 0) block.size
                else block.style.sizeSp).toString(),
                style = cardText(
                    13f, FontWeight.SemiBold, accent,
                    tabular = true))
            Text(
                "A+",
                style = cardText(
                    15f, FontWeight.SemiBold,
                    Color.White.copy(alpha = 0.9f)),
                modifier = Modifier
                    .clip(RoundedCornerShape(10.dp))
                    .noRippleClick("note_size_up") {
                        onSize(1)
                    }
                    .padding(
                        horizontal = 8.dp, vertical = 4.dp))
        }
    }
    Spacer(Modifier.height(8.dp))
    // Colour
    Row(
        Modifier.fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        val colours = listOf(
            0L to Color.White,
            0xFFFFD60AL to Color(0xFFFFD60A),
            0xFFFF9F0AL to Color(0xFFFF9F0A),
            0xFFFF453AL to Color(0xFFFF453A),
            0xFFFF6482L to Color(0xFFFF6482),
            0xFFBF5AF2L to Color(0xFFBF5AF2),
            0xFF64D2FFL to Color(0xFF64D2FF),
            0xFF30D158L to Color(0xFF30D158)
        )
        colours.forEach { (argb, colour) ->
            Box(
                Modifier.size(30.dp).clip(CircleShape)
                    .background(colour)
                    .border(
                        if (block.color == argb) 2.dp
                        else 1.dp,
                        if (block.color == argb) accent
                        else Color.White.copy(alpha = 0.25f),
                        CircleShape)
                    .noRippleClick("note_colour_$argb") {
                        onColour(argb)
                    }
                    .semantics {
                        contentDescription = "Text colour"
                    },
                contentAlignment = Alignment.Center
            ) {
                if (argb == 0L) {
                    Text(
                        "A",
                        style = cardText(
                            13f, FontWeight.Bold,
                            Color.Black))
                }
            }
        }
    }
    Spacer(Modifier.height(4.dp))
}

@Composable
private fun MarkButton(
    label: String, active: Boolean, accent: Color,
    weight: FontWeight, italic: Boolean = false,
    decoration: TextDecoration? = null,
    onClick: () -> Unit
) {
    val bg by animateColorAsState(
        if (active) accent.copy(alpha = 0.28f)
        else Color.White.copy(alpha = 0.08f),
        tween(180), label = "markBg")
    Box(
        Modifier.size(44.dp).clip(CircleShape)
            .background(bg)
            .noRippleClick("note_mark_$label") { onClick() }
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center
    ) {
        Text(
            label,
            style = TextStyle(
                fontFamily = IslandFont,
                fontSize = 16.sp, fontWeight = weight,
                fontStyle = if (italic) FontStyle.Italic
                else FontStyle.Normal,
                textDecoration = decoration,
                color = if (active) accent
                else Color.White.copy(alpha = 0.92f)))
    }
}

@Composable
private fun ListButton(
    glyph: Glyph, label: String, active: Boolean,
    accent: Color, onClick: () -> Unit
) {
    Box(
        Modifier.size(44.dp).clip(CircleShape)
            .background(
                if (active) accent.copy(alpha = 0.28f)
                else Color.White.copy(alpha = 0.08f))
            .noRippleClick("note_list_$label") { onClick() }
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center
    ) {
        GlyphIcon(
            glyph,
            if (active) accent
            else Color.White.copy(alpha = 0.92f),
            18.dp)
    }
}

@Composable
private fun AddSheet(
    accent: Color,
    onPick: (String) -> Unit,
    onDoodle: () -> Unit,
    onTable: () -> Unit
) {
    // Scan documents intentionally absent (owner order:
    // toolbox scanner already exists).
    val items = listOf(
        Triple(Glyph.IMAGE, "Photos") {
            onPick(NotesHub.MODE_PHOTO)
        },
        Triple(Glyph.CAMERA, "Camera") {
            onPick(NotesHub.MODE_CAMERA)
        },
        Triple(Glyph.PEN, "Doodle") { onDoodle() },
        Triple(Glyph.QUEUE, "Spreadsheet") { onTable() },
        Triple(Glyph.FOLDER, "Files") {
            onPick(NotesHub.MODE_FILE)
        }
    )
    Row(
        Modifier.fillMaxWidth().padding(vertical = 8.dp),
        horizontalArrangement = Arrangement.SpaceEvenly
    ) {
        items.forEach { (glyph, label, action) ->
            Column(
                horizontalAlignment =
                    Alignment.CenterHorizontally,
                modifier = Modifier
                    .noRippleClick("note_add_$label") {
                        action()
                    }
                    .padding(horizontal = 4.dp)
            ) {
                Box(
                    Modifier.size(54.dp).clip(CircleShape)
                        .background(accent.copy(alpha = 0.16f))
                        .border(
                            1.dp, accent.copy(alpha = 0.35f),
                            CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    GlyphIcon(glyph, accent, 23.dp)
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    label,
                    style = cardText(
                        11.5f, FontWeight.Medium,
                        Color.White.copy(alpha = 0.85f)),
                    maxLines = 1)
            }
        }
    }
}

@Composable
private fun MoveRows(
    current: String, onPick: (String) -> Unit
) {
    var folders by remember {
        mutableStateOf(Prefs.notesFolders)
    }
    var newFolderValue by remember {
        mutableStateOf(TextFieldValue(""))
    }
    val focus = rememberHudTextFocus(
        "toolbox", autoFocus = false)
    Text(
        "Move to",
        style = cardText(15f, FontWeight.SemiBold),
        modifier = Modifier.padding(
            horizontal = 6.dp, vertical = 6.dp))
    MenuRow(
        Glyph.NOTE, "No folder",
        trailing = if (current.isBlank()) "✓" else null
    ) { onPick("") }
    folders.forEach { f ->
        MenuRow(
            Glyph.FOLDER, f,
            trailing = if (current == f) "✓" else null
        ) { onPick(f) }
    }
    Spacer(Modifier.height(8.dp))
    Row(verticalAlignment = Alignment.CenterVertically) {
        HudNameField(
            value = newFolderValue,
            onValueChange = { newFolderValue = it },
            placeholder = "New folder…",
            accent = NoteAccent, focus = focus,
            modifier = Modifier.weight(1f),
            height = 42.dp, corner = 21.dp,
            maxChars = 28, testTag = "note_new_folder")
        Spacer(Modifier.width(8.dp))
        HudPill("Add", NoteAccent) {
            val clean = newFolderValue.text.trim()
            if (clean.isNotBlank()) {
                folders = (folders + clean).distinct()
                Prefs.notesFolders = folders
                focus.dismiss("note-folder-add")
                onPick(clean)
            }
        }
    }
}

@Composable
private fun ReminderSheet(
    note: NotesLogic.NoteItem, accent: Color,
    onSet: (Long, ScheduledPinLogic.Repeat) -> Unit,
    onClear: () -> Unit
) {
    Text(
        "Set reminder",
        style = cardText(15f, FontWeight.SemiBold),
        modifier = Modifier.padding(
            horizontal = 6.dp, vertical = 6.dp))
    if (note.reminderMs > 0L) {
        Text(
            "Current: " + dateLabel(note.reminderMs),
            style = cardText(
                13f, FontWeight.Medium,
                Color.White.copy(alpha = 0.65f)),
            modifier = Modifier.padding(horizontal = 6.dp))
        Spacer(Modifier.height(6.dp))
    }
    val now = System.currentTimeMillis()
    val zone = java.time.ZoneId.systemDefault()
    val nowLocal = java.time.LocalDateTime.now(zone)
    fun atMs(t: java.time.LocalDateTime): Long =
        t.atZone(zone).toInstant().toEpochMilli()
    MenuRow(Glyph.CLOCK, "In 1 hour") {
        onSet(
            now + 60 * 60 * 1000L,
            ScheduledPinLogic.Repeat.NONE)
    }
    MenuRow(Glyph.CALENDAR, "Tomorrow, 9:00 AM") {
        onSet(
            atMs(
                nowLocal.toLocalDate().plusDays(1)
                    .atTime(9, 0)),
            ScheduledPinLogic.Repeat.NONE)
    }
    MenuRow(Glyph.CALENDAR, "Daily, 9:00 AM") {
        var next9 = nowLocal.toLocalDate().atTime(9, 0)
        if (!next9.isAfter(nowLocal)) {
            next9 = next9.plusDays(1)
        }
        onSet(atMs(next9), ScheduledPinLogic.Repeat.DAILY)
    }
    if (note.reminderMs > 0L) {
        MenuRow(Glyph.CLOSE, "Remove reminder",
            danger = true) { onClear() }
    }
    @Suppress("UNUSED_EXPRESSION") accent
}

@Composable
private fun FindSheet(
    query: String, hits: Int, index: Int, accent: Color,
    onQuery: (String) -> Unit,
    onPrev: () -> Unit, onNext: () -> Unit
) {
    val focus = rememberHudTextFocus(
        "toolbox", autoFocus = true)
    Row(verticalAlignment = Alignment.CenterVertically) {
        HudNameField(
            value = TextFieldValue(
                query, TextRange(query.length)),
            onValueChange = { onQuery(it.text) },
            placeholder = "Find in note…",
            accent = accent, focus = focus,
            modifier = Modifier.weight(1f),
            height = 44.dp, corner = 22.dp,
            maxChars = 80, testTag = "note_find",
            leading = {
                GlyphIcon(
                    Glyph.SEARCH,
                    Color.White.copy(alpha = 0.55f), 16.dp)
            })
        Spacer(Modifier.width(10.dp))
        Text(
            if (query.isBlank()) "" else
                "${if (hits == 0) 0 else index + 1}/$hits",
            style = cardText(
                13f, FontWeight.SemiBold,
                Color.White.copy(alpha = 0.75f),
                tabular = true))
        Spacer(Modifier.width(6.dp))
        NoteIconButton(
            Glyph.ARROW_UP, "note_find_prev",
            enabled = hits > 0) { onPrev() }
        NoteIconButton(
            Glyph.ARROW_DOWN, "note_find_next",
            enabled = hits > 0) { onNext() }
    }
    if (query.isNotBlank() && hits == 0) {
        Spacer(Modifier.height(8.dp))
        Text(
            "No matches",
            style = cardText(
                13f, FontWeight.Medium,
                Color.White.copy(alpha = 0.55f)),
            modifier = Modifier.padding(horizontal = 6.dp))
    }
}

@Composable
private fun SmartSheet(
    note: NotesLogic.NoteItem, accent: Color,
    onSuggestTitle: () -> Unit,
    onSummarize: () -> Unit,
    onCleanUp: () -> Unit,
    onChecklist: () -> Unit
) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val extracted = remember(note) {
        NotesLogic.extract(NotesLogic.plainText(note))
    }
    Row(
        Modifier.padding(horizontal = 6.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        GlyphIcon(Glyph.SPARKLE, accent, 18.dp)
        Spacer(Modifier.width(8.dp))
        Text(
            "Smart pen",
            style = cardText(15f, FontWeight.SemiBold))
        Spacer(Modifier.width(8.dp))
        Text(
            "on-device",
            style = cardText(
                11.5f, FontWeight.Medium,
                Color.White.copy(alpha = 0.5f)))
    }
    MenuRow(Glyph.NOTE, "Suggest title") { onSuggestTitle() }
    MenuRow(Glyph.DOC, "Summarize") { onSummarize() }
    MenuRow(Glyph.SPARKLE, "Clean up spacing & caps") {
        onCleanUp()
    }
    MenuRow(Glyph.CHECK, "Turn lines into checklist") {
        onChecklist()
    }
    val items = extracted.links.map { "Link" to it } +
        extracted.phones.map { "Phone" to it } +
        extracted.dates.map { "Date" to it }
    if (items.isNotEmpty()) {
        Spacer(Modifier.height(6.dp))
        Text(
            "Found in this note — tap to copy",
            style = cardText(
                12f, FontWeight.SemiBold,
                Color.White.copy(alpha = 0.55f)),
            modifier = Modifier.padding(horizontal = 6.dp))
        items.take(8).forEach { (kind, value) ->
            MenuRow(
                when (kind) {
                    "Link" -> Glyph.SEND
                    "Phone" -> Glyph.CALL
                    else -> Glyph.CALENDAR
                },
                value, trailing = kind) {
                clipboard.setText(AnnotatedString(value))
                Actions.haptic(context)
            }
        }
    }
}

@Composable
private fun SettingsSheet(
    settings: NotesSettings, accent: Color,
    onSettings: (NotesSettings) -> Unit
) {
    Text(
        "Notes settings",
        style = cardText(15f, FontWeight.SemiBold),
        modifier = Modifier.padding(
            horizontal = 6.dp, vertical = 6.dp))
    Text(
        "Default skin for new notes",
        style = cardText(
            13f, FontWeight.Medium,
            Color.White.copy(alpha = 0.7f)),
        modifier = Modifier.padding(horizontal = 6.dp))
    Spacer(Modifier.height(8.dp))
    Row(
        Modifier.fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        SkinColours.forEachIndexed { i, colours ->
            Box(
                Modifier.size(38.dp).clip(CircleShape)
                    .background(
                        Brush.verticalGradient(
                            listOf(
                                colours.first,
                                colours.second)))
                    .border(
                        if (settings.defaultSkin == i) 2.dp
                        else 1.dp,
                        if (settings.defaultSkin == i) {
                            colours.third
                        } else Color.White.copy(alpha = 0.2f),
                        CircleShape)
                    .noRippleClick("note_def_skin_$i") {
                        onSettings(
                            settings.copy(defaultSkin = i))
                    }
                    .semantics {
                        contentDescription =
                            NotesLogic.SKINS[i]
                    },
                contentAlignment = Alignment.Center
            ) {
                if (settings.defaultSkin == i) {
                    GlyphIcon(
                        Glyph.CHECK, colours.third, 16.dp)
                }
            }
        }
    }
    Spacer(Modifier.height(12.dp))
    Text(
        "Sort notes by",
        style = cardText(
            13f, FontWeight.Medium,
            Color.White.copy(alpha = 0.7f)),
        modifier = Modifier.padding(horizontal = 6.dp))
    Spacer(Modifier.height(8.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        listOf(
            NotesLogic.SortOrder.RECENT to "Recent",
            NotesLogic.SortOrder.AZ to "A–Z",
            NotesLogic.SortOrder.CREATED to "Created"
        ).forEach { (sort, label) ->
            FolderChip(label, settings.sort == sort) {
                onSettings(settings.copy(sort = sort))
            }
        }
    }
    Spacer(Modifier.height(12.dp))
    Row(
        Modifier.fillMaxWidth()
            .padding(horizontal = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            "Checklist progress on cards",
            style = cardText(
                14f, FontWeight.Medium,
                Color.White.copy(alpha = 0.9f)),
            modifier = Modifier.weight(1f))
        val on = settings.showProgress
        Box(
            Modifier.width(52.dp).height(32.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(
                    if (on) Color(0xFF30D158)
                    else Color.White.copy(alpha = 0.18f))
                .noRippleClick("note_progress_toggle") {
                    onSettings(
                        settings.copy(showProgress = !on))
                }
                .semantics {
                    contentDescription =
                        "Checklist progress"
                }
        ) {
            val offset by animateFloatAsState(
                if (on) 22f else 2f,
                spring(dampingRatio = 0.8f, stiffness = 380f),
                label = "noteToggle")
            Box(
                Modifier.offset(x = offset.dp, y = 2.dp)
                    .size(28.dp).clip(CircleShape)
                    .background(Color.White))
        }
    }
    @Suppress("UNUSED_EXPRESSION") accent
}

@Composable
private fun VoiceSheet(
    accent: Color, onDone: () -> Unit
) {
    var tick by remember { mutableLongStateOf(0L) }
    LaunchedEffect(Unit) {
        while (true) {
            if (NotesVoice.state ==
                NotesVoice.State.RECORDING
            ) {
                NotesVoice.sampleAmp()
            }
            tick = NotesVoice.elapsedMs()
            delay(120L)
        }
    }
    val state = NotesVoice.state
    Column(
        Modifier.fillMaxWidth().padding(vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            when (state) {
                NotesVoice.State.WAITING ->
                    "Allow microphone…"
                NotesVoice.State.PAUSED -> "Paused"
                NotesVoice.State.RECORDING ->
                    "Recording"
                NotesVoice.State.IDLE -> "Voice note"
            },
            style = cardText(
                15f, FontWeight.SemiBold,
                if (state == NotesVoice.State.RECORDING) {
                    Color(0xFFFF453A)
                } else Color.White))
        Spacer(Modifier.height(6.dp))
        Text(
            NotesLogic.formatDuration(tick) + " / 5:00",
            style = cardText(
                13f, FontWeight.Medium,
                Color.White.copy(alpha = 0.65f),
                tabular = true))
        Spacer(Modifier.height(14.dp))
        val amps = NotesLogic.downsampleAmps(
            NotesVoice.amps, 40)
        WaveformBars(
            amps = amps, progress = 1f,
            accent = if (state ==
                NotesVoice.State.RECORDING
            ) Color(0xFFFF453A) else accent,
            modifier = Modifier.fillMaxWidth()
                .height(56.dp)
                .padding(horizontal = 8.dp))
        Spacer(Modifier.height(18.dp))
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(22.dp)
        ) {
            NoteIconButton(
                Glyph.CLOSE, "voice_cancel", size = 48.dp
            ) {
                NotesVoice.stop(save = false)
                onDone()
            }
            Box(
                Modifier.size(64.dp).clip(CircleShape)
                    .background(Color(0xFFFF453A))
                    .noRippleClick("voice_stop") {
                        NotesVoice.stop(save = true)
                        onDone()
                    }
                    .semantics {
                        contentDescription =
                            "Stop and save"
                    },
                contentAlignment = Alignment.Center
            ) {
                GlyphIcon(Glyph.STOP, Color.White, 24.dp)
            }
            NoteIconButton(
                if (state == NotesVoice.State.PAUSED) {
                    Glyph.PLAY
                } else Glyph.PAUSE,
                "voice_pause", size = 48.dp,
                enabled = state ==
                    NotesVoice.State.RECORDING ||
                    state == NotesVoice.State.PAUSED
            ) {
                if (state == NotesVoice.State.PAUSED) {
                    NotesVoice.resume()
                } else {
                    NotesVoice.pause()
                }
            }
        }
    }
}

@Composable
private fun PinPadSheet(
    title: String, subtitle: String,
    onCancel: () -> Unit,
    onPin: (String) -> Boolean
) {
    var entered by remember { mutableStateOf("") }
    var errorTick by remember { mutableIntStateOf(0) }
    val shake = remember { androidx.compose.animation
        .core.Animatable(0f) }
    LaunchedEffect(errorTick) {
        if (errorTick > 0) {
            shake.snapTo(0f)
            shake.animateTo(
                1f, tween(320,
                    easing = androidx.compose.animation.core
                        .LinearEasing))
            shake.snapTo(0f)
        }
    }
    Box(
        Modifier.fillMaxSize()
            .background(Color.Black.copy(alpha = 0.55f))
            .noRippleClick("pin_scrim") { onCancel() },
        contentAlignment = Alignment.Center
    ) {
        Column(
            Modifier.fillMaxWidth(0.82f)
                .graphicsLayer {
                    translationX = if (shake.value > 0f) {
                        kotlin.math.sin(
                            shake.value * 25f) * 10f *
                            (1f - shake.value)
                    } else 0f
                }
                .clip(RoundedCornerShape(28.dp))
                .background(Color(0xFF1C1C22))
                .border(
                    1.dp, Color.White.copy(alpha = 0.12f),
                    RoundedCornerShape(28.dp))
                .noRippleClick("pin_card") { }
                .padding(horizontal = 22.dp, vertical = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            GlyphIcon(Glyph.LOCK, NoteAccent, 24.dp)
            Spacer(Modifier.height(8.dp))
            Text(
                title,
                style = cardText(17f, FontWeight.SemiBold))
            Spacer(Modifier.height(4.dp))
            Text(
                subtitle,
                style = cardText(
                    12.5f, FontWeight.Medium,
                    Color.White.copy(alpha = 0.6f)),
                textAlign = TextAlign.Center)
            Spacer(Modifier.height(16.dp))
            Row(
                horizontalArrangement =
                    Arrangement.spacedBy(14.dp)
            ) {
                repeat(4) { i ->
                    val filled = i < entered.length
                    val scale by animateFloatAsState(
                        if (filled) 1f else 0.75f,
                        spring(
                            dampingRatio = 0.55f,
                            stiffness = 420f),
                        label = "pinDot")
                    Box(
                        Modifier.size(14.dp)
                            .graphicsLayer {
                                scaleX = scale
                                scaleY = scale
                            }
                            .clip(CircleShape)
                            .background(
                                if (filled) NoteAccent
                                else Color.White.copy(
                                    alpha = 0.22f)))
                }
            }
            Spacer(Modifier.height(18.dp))
            val keys = listOf(
                listOf("1", "2", "3"),
                listOf("4", "5", "6"),
                listOf("7", "8", "9"),
                listOf("", "0", "⌫"))
            keys.forEach { row ->
                Row(
                    horizontalArrangement =
                        Arrangement.spacedBy(18.dp)
                ) {
                    row.forEach { key ->
                        if (key.isEmpty()) {
                            Spacer(Modifier.size(58.dp))
                        } else {
                            Box(
                                Modifier.size(58.dp)
                                    .clip(CircleShape)
                                    .background(
                                        Color.White.copy(
                                            alpha = 0.08f))
                                    .noRippleClick(
                                        "pin_key_$key") {
                                        if (key == "⌫") {
                                            entered = entered
                                                .dropLast(1)
                                        } else if (
                                            entered.length < 4
                                        ) {
                                            entered += key
                                            if (entered
                                                    .length == 4
                                            ) {
                                                val pin = entered
                                                entered = ""
                                                if (!onPin(pin)) {
                                                    errorTick++
                                                }
                                            }
                                        }
                                    },
                                contentAlignment =
                                    Alignment.Center
                            ) {
                                Text(
                                    key,
                                    style = cardText(
                                        21f,
                                        FontWeight.SemiBold))
                            }
                        }
                    }
                }
                Spacer(Modifier.height(12.dp))
            }
            Text(
                "Cancel",
                style = cardText(
                    14f, FontWeight.Medium,
                    Color.White.copy(alpha = 0.7f)),
                modifier = Modifier
                    .clip(RoundedCornerShape(14.dp))
                    .noRippleClick("pin_cancel") {
                        onCancel()
                    }
                    .padding(
                        horizontal = 16.dp, vertical = 8.dp))
        }
    }
}

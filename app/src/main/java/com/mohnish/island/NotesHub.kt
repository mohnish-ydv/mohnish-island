package com.mohnish.island

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.MediaRecorder
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.OpenableColumns
import androidx.activity.ComponentActivity
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import java.io.File

/**
 * Notes store + system bridges. The HUD is an overlay (no
 * ActivityResult), so Photos / Camera / Files / voice
 * permission go through [NotesTrampolineActivity] — the
 * same transparent-trampoline pattern as the scanner.
 * Picked files are copied into app storage (files/notes)
 * so notes never depend on a revocable URI grant.
 */
object NotesStore {

    fun load(): List<NotesLogic.NoteItem> {
        if (!Prefs.notesSeeded) {
            val now = System.currentTimeMillis()
            val seeded = NotesLogic.seedFromPins(
                Prefs.pinHistory, now)
            val seededBin = NotesLogic.seedFromPins(
                Prefs.pinBin, now).mapIndexed { i, n ->
                n.copy(id = "note_seed_bin_$i")
            }
            if (Prefs.notesEncoded.isBlank()) {
                Prefs.notesEncoded =
                    NotesLogic.encode(seeded)
            }
            if (Prefs.notesBinEncoded.isBlank()) {
                Prefs.notesBinEncoded =
                    NotesLogic.encode(seededBin)
            }
            Prefs.notesSeeded = true
        }
        return NotesLogic.decode(Prefs.notesEncoded)
    }

    fun loadBin(): List<NotesLogic.NoteItem> =
        NotesLogic.decode(Prefs.notesBinEncoded)

    fun saveAll(notes: List<NotesLogic.NoteItem>) {
        Prefs.notesEncoded = NotesLogic.encode(notes)
    }

    fun saveBin(bin: List<NotesLogic.NoteItem>) {
        Prefs.notesBinEncoded = NotesLogic.encode(bin)
    }

    fun save(note: NotesLogic.NoteItem) {
        saveAll(NotesLogic.upsert(load(), note))
        // Keep Storage derivation honest: a note carrying
        // a link/document still surfaces in Storage tabs
        // via pin history (plain notes stay out).
        if (!note.locked) {
            val text = NotesLogic.plainText(note)
            if (StorageLogic.classifyPin(text) !=
                StorageLogic.PinKind.NOTE
            ) {
                val line = text.lines().firstOrNull {
                    StorageLogic.classifyPin(it) !=
                        StorageLogic.PinKind.NOTE
                } ?: text
                Prefs.pinHistory = PinHistoryLogic.added(
                    Prefs.pinHistory, line)
            }
        }
    }

    fun notesDir(context: Context): File =
        File(context.filesDir, "notes").apply { mkdirs() }

    fun fileUri(context: Context, file: File): Uri =
        FileProvider.getUriForFile(
            context,
            context.packageName + ".scannerfiles", file)

    /** Delete attachment files that no note references
     *  any more (delete-forever path only). */
    fun deleteAttachmentFiles(
        note: NotesLogic.NoteItem
    ) {
        // Duplicates share attachment files; only delete
        // when no surviving note/bin entry references it.
        val stillUsed = (load() + loadBin())
            .filter { it.id != note.id }
            .flatMap { it.attachments }
            .map { it.ref }.toSet()
        note.attachments.forEach { a ->
            if (a.ref in stillUsed) return@forEach
            try {
                val f = File(a.ref)
                if (f.exists() &&
                    f.parentFile?.name == "notes"
                ) f.delete()
            } catch (t: Throwable) { }
        }
    }
}

object NotesHub {
    const val EXTRA_MODE = "notes_mode"
    const val EXTRA_NOTE_ID = "notes_note_id"
    const val MODE_PHOTO = "photo"
    const val MODE_CAMERA = "camera"
    const val MODE_FILE = "file"
    const val MODE_VOICE = "voice"
    const val MODE_OPEN = "open"

    data class PickResult(
        val noteId: String,
        val attachment: NotesLogic.Attachment
    )

    /** Attachment landed from trampoline / voice / doodle;
     *  the editor consumes and clears it. */
    var pendingPick by mutableStateOf<PickResult?>(null)
    /** Human error from a pick (popup in HUD). */
    var pendingError by mutableStateOf<String?>(null)
    /** Deep link (Add to Home shortcut): open this note. */
    var openNoteId by mutableStateOf<String?>(null)
    /** Reopen this note when Notes HUD next composes
     *  (returning from Draw doodle). */
    var reopenNoteId: String? = null
    /** Doodle flow: note waiting for a Draw save. */
    var pendingDoodleNoteId by mutableStateOf<String?>(null)
    var pendingDoodleSinceMs: Long = 0L

    fun launchPick(
        context: Context, mode: String, noteId: String
    ): Boolean = BalLaunch.startActivity(
        context,
        Intent(context, NotesTrampolineActivity::class.java)
            .putExtra(EXTRA_MODE, mode)
            .putExtra(EXTRA_NOTE_ID, noteId)
    )

    fun openNote(context: Context, noteId: String) {
        openNoteId = noteId
        val app = context.applicationContext
        Prefs.init(app)
        if (OverlayController.appContextRef() == null) {
            IslandService.start(app)
        }
        if (IslandState.state.value.sheet ==
            CardType.TOOLBOX
        ) {
            ToolboxHub.openHudMode(app, "pin_entry")
        } else {
            ToolboxHub.openMode(app, "pin_entry")
        }
    }

    /** Reminder via the Scheduled Pins engine (fires as
     *  an island card). Replaces any previous reminder
     *  for this note. Returns the updated note. */
    fun setReminder(
        note: NotesLogic.NoteItem, triggerMs: Long,
        repeat: ScheduledPinLogic.Repeat
    ): NotesLogic.NoteItem {
        val pinId = "note_" + note.id
        val title = if (note.locked) "Locked note"
        else NotesLogic.displayTitle(note)
        val pin = ScheduledPinLogic.ScheduledPin(
            id = pinId,
            title = title.take(80),
            triggerAtMs = triggerMs,
            repeat = repeat,
            category = ScheduledPinLogic.Category.CUSTOM,
            note = "Note reminder",
            leadMinutes = 0,
            createdAtMs = System.currentTimeMillis()
        )
        ScheduledPinHub.save(
            ScheduledPinHub.load()
                .filter { it.id != pinId } + pin)
        return note.copy(reminderMs = triggerMs)
    }

    fun clearReminder(
        note: NotesLogic.NoteItem
    ): NotesLogic.NoteItem {
        ScheduledPinHub.delete("note_" + note.id)
        return note.copy(reminderMs = 0L)
    }

    /** Add to Home: pinned shortcut opening this note in
     *  the HUD. False = launcher does not support it. */
    fun requestPinShortcut(
        context: Context, note: NotesLogic.NoteItem
    ): Boolean {
        if (!ShortcutManagerCompat
                .isRequestPinShortcutSupported(context)
        ) return false
        val title = NotesLogic.displayTitle(note)
        val intent = Intent(
            context, NotesTrampolineActivity::class.java)
            .setAction(Intent.ACTION_VIEW)
            .putExtra(EXTRA_MODE, MODE_OPEN)
            .putExtra(EXTRA_NOTE_ID, note.id)
        val info = ShortcutInfoCompat.Builder(
            context, "note_" + note.id)
            .setShortLabel(title.take(24))
            .setLongLabel(title.take(48))
            .setIcon(
                IconCompat.createWithResource(
                    context, R.mipmap.ic_launcher))
            .setIntent(intent)
            .build()
        return try {
            ShortcutManagerCompat.requestPinShortcut(
                context, info, null)
        } catch (t: Throwable) {
            false
        }
    }
}

/**
 * Voice notes: MediaRecorder behind a translucent
 * trampoline Activity, so RECORD_AUDIO is requested
 * properly and the mic is legal (foreground activity)
 * while the HUD sheet (overlay, above it) shows the live
 * waveform and controls. 5:00 hard cap.
 */
object NotesVoice {
    enum class State { IDLE, WAITING, RECORDING, PAUSED }

    var state by mutableStateOf(State.IDLE)
        private set
    var amps by mutableStateOf<List<Int>>(emptyList())
        private set

    private var recorder: MediaRecorder? = null
    private var file: File? = null
    private var noteId: String = ""
    private var startedElapsed = 0L
    private var pausedTotal = 0L
    private var pauseStarted = 0L
    private var finishHost: (() -> Unit)? = null
    private val handler = Handler(Looper.getMainLooper())
    private var capRunnable: Runnable? = null

    val isActive: Boolean get() = state != State.IDLE

    fun elapsedMs(): Long {
        if (state == State.IDLE ||
            state == State.WAITING) return 0L
        val now = if (state == State.PAUSED) pauseStarted
        else SystemClock.elapsedRealtime()
        return (now - startedElapsed - pausedTotal)
            .coerceAtLeast(0L)
    }

    /** HUD entry: ask trampoline for permission+foreground. */
    fun requestStart(context: Context, forNoteId: String) {
        if (isActive) return
        noteId = forNoteId
        amps = emptyList()
        state = State.WAITING
        if (!NotesHub.launchPick(
                context, NotesHub.MODE_VOICE, forNoteId)
        ) {
            state = State.IDLE
            NotesHub.pendingError =
                "Could not start voice recording."
        }
    }

    /** Called by the trampoline once permission is granted
     *  and it is foreground. */
    fun beginRecording(
        context: Context, onHostFinish: () -> Unit
    ): Boolean {
        finishHost = onHostFinish
        return try {
            val dir = NotesStore.notesDir(context)
            val out = File(
                dir,
                "voice_" + System.currentTimeMillis() + ".m4a")
            @Suppress("DEPRECATION")
            val rec = if (Build.VERSION.SDK_INT >= 31) {
                MediaRecorder(context)
            } else MediaRecorder()
            rec.setAudioSource(MediaRecorder.AudioSource.MIC)
            rec.setOutputFormat(
                MediaRecorder.OutputFormat.MPEG_4)
            rec.setAudioEncoder(
                MediaRecorder.AudioEncoder.AAC)
            rec.setAudioSamplingRate(44100)
            rec.setAudioEncodingBitRate(96000)
            rec.setMaxDuration(
                NotesLogic.MAX_VOICE_MS.toInt())
            rec.setOutputFile(out.absolutePath)
            rec.prepare()
            rec.start()
            recorder = rec
            file = out
            startedElapsed = SystemClock.elapsedRealtime()
            pausedTotal = 0L
            state = State.RECORDING
            val cap = Runnable { stop(save = true) }
            capRunnable = cap
            handler.postDelayed(
                cap, NotesLogic.MAX_VOICE_MS + 500L)
            true
        } catch (t: Throwable) {
            state = State.IDLE
            NotesHub.pendingError =
                "Microphone could not start. " +
                    "Check mic permission and try again."
            false
        }
    }

    fun onPermissionDenied() {
        state = State.IDLE
        NotesHub.pendingError =
            "Microphone permission is needed for voice " +
                "notes. Allow it and try again."
    }

    /** Sample amplitude (HUD tick). Returns 0..100. */
    fun sampleAmp(): Int {
        val rec = recorder ?: return 0
        if (state != State.RECORDING) return 0
        val raw = try {
            rec.maxAmplitude
        } catch (t: Throwable) {
            0
        }
        val amp = if (raw <= 0) 3 else
            (kotlin.math.log10(raw.toDouble()) * 28)
                .toInt().coerceIn(3, 100)
        amps = (amps + amp).takeLast(240)
        return amp
    }

    fun pause() {
        if (state != State.RECORDING) return
        try {
            recorder?.pause()
            pauseStarted = SystemClock.elapsedRealtime()
            state = State.PAUSED
        } catch (t: Throwable) { }
    }

    fun resume() {
        if (state != State.PAUSED) return
        try {
            recorder?.resume()
            pausedTotal +=
                SystemClock.elapsedRealtime() - pauseStarted
            state = State.RECORDING
        } catch (t: Throwable) { }
    }

    fun stop(save: Boolean) {
        if (state == State.IDLE) return
        val duration = elapsedMs()
        val rec = recorder
        recorder = null
        capRunnable?.let { handler.removeCallbacks(it) }
        capRunnable = null
        var ok = false
        try {
            rec?.stop()
            ok = true
        } catch (t: Throwable) {
            ok = false
        }
        try { rec?.release() } catch (t: Throwable) { }
        val out = file
        file = null
        val forNote = noteId
        val recordedAmps = amps
        state = State.IDLE
        amps = emptyList()
        finishHost?.invoke()
        finishHost = null
        if (save && ok && out != null && out.exists() &&
            out.length() > 0L && duration >= 400L
        ) {
            NotesHub.pendingPick = NotesHub.PickResult(
                forNote,
                NotesLogic.Attachment(
                    id = NotesLogic.newId(
                        "att", System.currentTimeMillis(),
                        out.name.hashCode()),
                    kind = "VOICE",
                    ref = out.absolutePath,
                    title = "Voice note",
                    meta = NotesLogic.voiceMeta(
                        duration, recordedAmps)))
        } else {
            try { out?.delete() } catch (t: Throwable) { }
            // Too-short tap: discard silently (v4.2.76),
            // no popup interrupting the note.
        }
    }

    /** Trampoline destroyed under us (back / system):
     *  save what we have, never lose it silently. */
    fun onHostDestroyed() {
        if (state == State.RECORDING ||
            state == State.PAUSED
        ) {
            finishHost = null
            stop(save = true)
        } else if (state == State.WAITING) {
            state = State.IDLE
        }
    }
}

/**
 * Transparent trampoline: Photos / Camera / Files picks,
 * voice permission + foreground host, shortcut open.
 * No UI of its own; results land in [NotesHub] state and
 * the HUD (still open underneath) consumes them.
 */
class NotesTrampolineActivity : ComponentActivity() {

    private var noteId: String = ""
    private var cameraFile: File? = null
    private var voiceHost = false

    private val photoLauncher = registerForActivityResult(
        ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri == null) {
            finish()
        } else {
            copyIn(uri, "PHOTO", "Photo")
        }
    }

    private val cameraLauncher = registerForActivityResult(
        ActivityResultContracts.TakePicture()
    ) { taken ->
        val f = cameraFile
        if (taken && f != null && f.exists() &&
            f.length() > 0L
        ) {
            deliver(
                NotesLogic.Attachment(
                    id = NotesLogic.newId(
                        "att", System.currentTimeMillis(),
                        f.name.hashCode()),
                    kind = "PHOTO",
                    ref = f.absolutePath,
                    title = "Photo"))
        } else {
            try { f?.delete() } catch (t: Throwable) { }
        }
        finish()
    }

    private val fileLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) {
            finish()
        } else {
            copyIn(uri, "FILE", "File")
        }
    }

    private val micLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            startVoiceHost()
        } else {
            NotesVoice.onPermissionDenied()
            finish()
        }
    }

    override fun onCreate(
        savedInstanceState: android.os.Bundle?
    ) {
        super.onCreate(savedInstanceState)
        Prefs.init(this)
        noteId = intent?.getStringExtra(
            NotesHub.EXTRA_NOTE_ID) ?: ""
        when (intent?.getStringExtra(NotesHub.EXTRA_MODE)) {
            NotesHub.MODE_PHOTO -> photoLauncher.launch(
                PickVisualMediaRequest(
                    ActivityResultContracts.PickVisualMedia
                        .ImageOnly))
            NotesHub.MODE_CAMERA -> {
                val dir = NotesStore.notesDir(this)
                val f = File(
                    dir,
                    "photo_" + System.currentTimeMillis() +
                        ".jpg")
                cameraFile = f
                try {
                    cameraLauncher.launch(
                        NotesStore.fileUri(this, f))
                } catch (t: Throwable) {
                    NotesHub.pendingError =
                        "No camera app found."
                    finish()
                }
            }
            NotesHub.MODE_FILE -> fileLauncher.launch(
                arrayOf("*/*"))
            NotesHub.MODE_VOICE -> {
                voiceHost = true
                if (ContextCompat.checkSelfPermission(
                        this, Manifest.permission.RECORD_AUDIO
                    ) == PackageManager.PERMISSION_GRANTED
                ) {
                    startVoiceHost()
                } else {
                    micLauncher.launch(
                        Manifest.permission.RECORD_AUDIO)
                }
            }
            NotesHub.MODE_OPEN -> {
                NotesHub.openNote(this, noteId)
                finish()
            }
            else -> finish()
        }
    }

    private fun startVoiceHost() {
        val ok = NotesVoice.beginRecording(this) {
            if (!isFinishing && !isDestroyed) finish()
        }
        if (!ok) finish()
        // Stay alive (translucent) as mic foreground host;
        // HUD sheet controls stop/cancel via NotesVoice.
    }

    override fun onDestroy() {
        if (voiceHost) NotesVoice.onHostDestroyed()
        super.onDestroy()
    }

    private fun deliver(att: NotesLogic.Attachment) {
        NotesHub.pendingPick =
            NotesHub.PickResult(noteId, att)
    }

    /** Copy picked content into app storage off-thread. */
    private fun copyIn(uri: Uri, kind: String, fallback: String) {
        val app = applicationContext
        val forNote = noteId
        Thread {
            var error: String? = null
            var att: NotesLogic.Attachment? = null
            try {
                var name = fallback
                var size = -1L
                try {
                    app.contentResolver.query(
                        uri, null, null, null, null
                    )?.use { c ->
                    if (c.moveToFirst()) {
                        val ni = c.getColumnIndex(
                            OpenableColumns.DISPLAY_NAME)
                        if (ni >= 0) {
                            c.getString(ni)?.let {
                                if (it.isNotBlank()) name = it
                            }
                        }
                        val si = c.getColumnIndex(
                            OpenableColumns.SIZE)
                        if (si >= 0 && !c.isNull(si)) {
                            size = c.getLong(si)
                        }
                    }
                    }
                } catch (t: Throwable) { }
                if (size > NotesLogic.MAX_FILE_BYTES) {
                    error = "File is over 25 MB."
                } else {
                    val ext = name.substringAfterLast(
                        '.', "").take(8)
                        .filter { it.isLetterOrDigit() }
                    val dir = NotesStore.notesDir(app)
                    val out = File(
                        dir,
                        kind.lowercase() + "_" +
                            System.currentTimeMillis() +
                            if (ext.isNotBlank()) ".$ext"
                            else "")
                    val input = app.contentResolver
                        .openInputStream(uri)
                    if (input == null) {
                        error = "Could not read that file."
                    } else {
                        input.use { ins ->
                            out.outputStream().use { os ->
                                val buf = ByteArray(64 * 1024)
                                var total = 0L
                                while (true) {
                                    val read = ins.read(buf)
                                    if (read < 0) break
                                    total += read
                                    if (total >
                                        NotesLogic.MAX_FILE_BYTES
                                    ) {
                                        throw IllegalStateException(
                                            "too-big")
                                    }
                                    os.write(buf, 0, read)
                                }
                            }
                        }
                        att = NotesLogic.Attachment(
                            id = NotesLogic.newId(
                                "att",
                                System.currentTimeMillis(),
                                out.name.hashCode()),
                            kind = kind,
                            ref = out.absolutePath,
                            title = name.take(80))
                    }
                }
            } catch (t: Throwable) {
                error = if (t.message == "too-big") {
                    "File is over 25 MB."
                } else "Could not add that file."
            }
            Handler(Looper.getMainLooper()).post {
                if (att != null) {
                    NotesHub.pendingPick =
                        NotesHub.PickResult(forNote, att!!)
                } else if (error != null) {
                    NotesHub.pendingError = error
                }
                if (!isFinishing && !isDestroyed) finish()
            }
        }.start()
    }

    companion object {
        @Suppress("unused")
        private val RESULT_OK = Activity.RESULT_OK
    }
}

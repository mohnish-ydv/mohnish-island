package com.mohnish.island

import android.app.Activity
import android.app.PendingIntent
import android.app.role.RoleManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.provider.Settings
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.service.voice.VoiceInteractionService
import android.service.voice.VoiceInteractionSession
import android.service.voice.VoiceInteractionSessionService
import android.speech.RecognitionService
import android.speech.SpeechRecognizer

/**
 * Hold Power button -> Toolbox (v4.2.43, owner approved
 * after the full Gemini trade-off explanation).
 *
 * The only honest no-root route is the default-assistant
 * role: Android routes power long-press (where the OEM
 * set it to "Digital assistant"), corner swipe and
 * long-press Home to the role holder. We take that slot
 * ONLY when the user picks Mohnish Island in system
 * Settings; nothing here requests the role by itself
 * (ROLE_ASSISTANT is not requestable anyway).
 *
 * The session never renders Toolbox in its own window:
 * onShow delegates to the existing Toolbox HUD via
 * [ToolboxHub.openExternal] and hides. No AssistStructure
 * is read (show context disabled), no RECORD_AUDIO, no
 * INTERNET, no Shizuku, single process.
 */
object AssistantEntryLogic {

    /** Rapid duplicate callbacks (session + trampoline,
     *  OEM double-fire) inside this window are one press,
     *  not an open-then-close. */
    const val DOUBLE_TRIGGER_MS = 600L

    enum class Decision {
        OPEN, CLOSE, IGNORE_DUPLICATE, IGNORE_MASTER_OFF,
        IGNORE_GATE_HIDDEN, IGNORE_CALL,
        // Safe mode: never Toolbox; open the safe screen.
        OPEN_SAFE_SCREEN,
        // Trigger handling itself failed (guarded).
        IGNORE_ERROR
    }

    /**
     * One trigger = toggle. Closing always wins over the
     * orientation/call gates (closing is safe anywhere and
     * goes through ToolboxCloseGuard, so unsaved Draw work
     * still gets its Save popup); opening mirrors the
     * FourFingerHub gates: master on, orientation profile
     * not hiding the island, no active call.
     */
    fun decide(
        masterEnabled: Boolean,
        gateHidden: Boolean,
        callActive: Boolean,
        toolboxOpen: Boolean,
        msSinceLastTrigger: Long,
        safeMode: Boolean = false
    ): Decision = when {
        msSinceLastTrigger in 0 until DOUBLE_TRIGGER_MS ->
            Decision.IGNORE_DUPLICATE
        // Safe mode wins over every Toolbox path, even
        // closing an already-open sheet via the HUD.
        safeMode -> Decision.OPEN_SAFE_SCREEN
        !masterEnabled -> Decision.IGNORE_MASTER_OFF
        toolboxOpen -> Decision.CLOSE
        gateHidden -> Decision.IGNORE_GATE_HIDDEN
        callActive -> Decision.IGNORE_CALL
        else -> Decision.OPEN
    }

    enum class RowState {
        NOT_HOLDER, HOLDER_UNTESTED, WORKING, HOLDER_ISLAND_OFF
    }

    /**
     * Honest row state: WORKING only after a real trigger
     * has landed while we hold the role. Holding the role
     * alone never claims the Power button works — the OEM
     * may still route the hold to the power menu, and no
     * API can tell us.
     */
    fun rowState(
        held: Boolean,
        masterEnabled: Boolean,
        lastTriggerMs: Long
    ): RowState = when {
        !held -> RowState.NOT_HOLDER
        !masterEnabled -> RowState.HOLDER_ISLAND_OFF
        lastTriggerMs > 0L -> RowState.WORKING
        else -> RowState.HOLDER_UNTESTED
    }

    fun subtitle(state: RowState, holderLabel: String?): String =
        when (state) {
            RowState.NOT_HOLDER -> when {
                holderLabel.isNullOrBlank() ->
                    "Opens Toolbox · no assistant now"
                else -> "Opens Toolbox · replaces $holderLabel"
            }
            RowState.HOLDER_UNTESTED ->
                "Set · hold Power to test"
            RowState.WORKING ->
                "Working · hold Power for Toolbox"
            RowState.HOLDER_ISLAND_OFF ->
                "Set · turn Island on first"
        }

    /** Full disclosure, shown before the Settings deep-link.
     *  Simple English, nothing hidden. */
    val DISCLOSURE: List<String> = listOf(
        "Holding Power opens Toolbox. Corner swipe and " +
            "long-press Home open Toolbox too.",
        "Gemini stops being your assistant on all of " +
            "these. There is no way to take only the " +
            "Power button.",
        "\"Hey Google\" still wakes Gemini. The Gemini " +
            "app still works when you open it.",
        "Power menu moves to Power + Volume Up.",
        "Voice typing in other apps may change or stop.",
        "SMS permission may show as granted. Island " +
            "reads SMS only if you turn that on.",
        "Still seeing the power menu? Set Power button " +
            "to Digital assistant in phone Settings.",
        "Undo any time: choose Gemini again in the " +
            "same Settings list.",
        "No Power route on your phone? Add the Toolbox " +
            "tile in Quick Settings instead."
    )
}

object AssistantEntry {
    private const val PREFS = "assistant_entry"
    private const val KEY_LAST_TRIGGER = "assist_last_trigger_ms"

    @Volatile private var lastTriggerElapsedMs: Long = -1L

    data class Status(
        val held: Boolean,
        val holderLabel: String?,
        val state: AssistantEntryLogic.RowState,
        val subtitle: String
    )

    private fun prefs(context: Context) =
        context.applicationContext
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun lastTriggerMs(context: Context): Long = try {
        prefs(context).getLong(KEY_LAST_TRIGGER, 0L)
    } catch (e: Exception) { 0L }

    /** True only when the system says we hold the role
     *  (secure-settings mirror as pre-API-29 fallback). */
    fun isRoleHolder(context: Context): Boolean {
        val app = context.applicationContext
        if (Build.VERSION.SDK_INT >= 29) {
            try {
                val rm = app.getSystemService(
                    RoleManager::class.java)
                if (rm != null &&
                    rm.isRoleAvailable(RoleManager.ROLE_ASSISTANT)
                ) {
                    return rm.isRoleHeld(
                        RoleManager.ROLE_ASSISTANT)
                }
            } catch (e: Exception) { /* fall through */ }
        }
        return holderPackage(app) == app.packageName
    }

    private fun holderPackage(context: Context): String? {
        fun secure(key: String): String? = try {
            Settings.Secure.getString(
                context.contentResolver, key)
        } catch (e: Exception) { null }
        return AssistantLogic.holderPackage(
            secure("assistant"),
            secure("voice_interaction_service"),
            null, null
        )
    }

    /** Display name of the current holder, for the
     *  "replaces X" subtitle. Google's holder reads as
     *  Gemini, the name the user knows. */
    fun holderLabel(context: Context): String? {
        val app = context.applicationContext
        val pkg = holderPackage(app) ?: return null
        if (pkg == app.packageName) return null
        if (pkg == AssistantLogic.GEMINI_PKG ||
            pkg == AssistantLogic.GOOGLE_PKG
        ) return "Gemini"
        return try {
            val pm = app.packageManager
            pm.getApplicationLabel(
                pm.getApplicationInfo(pkg, 0)).toString()
        } catch (e: Exception) { pkg }
    }

    fun status(context: Context): Status {
        val app = context.applicationContext
        Prefs.init(app)
        val held = isRoleHolder(app)
        // Role lost (switched back, reset on update):
        // forget the old trigger so re-selecting us needs
        // a fresh Power hold before we say "Working".
        if (!held && lastTriggerMs(app) != 0L) {
            try {
                prefs(app).edit().remove(KEY_LAST_TRIGGER)
                    .apply()
            } catch (e: Exception) { }
        }
        val state = AssistantEntryLogic.rowState(
            held = held,
            masterEnabled = Prefs.masterEnabled,
            lastTriggerMs = if (held) lastTriggerMs(app) else 0L
        )
        val label = if (held) null else holderLabel(app)
        return Status(
            held = held,
            holderLabel = label,
            state = state,
            subtitle = AssistantEntryLogic.subtitle(state, label)
        )
    }

    /**
     * One assistant trigger (Power hold / corner swipe /
     * long-press Home / ACTION_ASSIST), or a QS tile tap
     * when [recordTrigger] is false. A landed trigger is
     * recorded before the gates: it proves the phone
     * routes the hold to us even if Toolbox stays shut
     * for a call or the orientation profile.
     */
    @Synchronized
    fun handleTrigger(
        context: Context,
        source: String,
        recordTrigger: Boolean = true
    ): AssistantEntryLogic.Decision {
        // Guarded end to end (audit P1-5): a throw here
        // used to skip session hide() / activity finish()
        // and crash the assistant entry point.
        return try {
            handleTriggerLocked(context, source, recordTrigger)
        } catch (t: Throwable) {
            DiagLog.log(
                DiagLog.STATE,
                "assist trigger failed source=$source " +
                    t.javaClass.simpleName)
            AssistantEntryLogic.Decision.IGNORE_ERROR
        }
    }

    private fun handleTriggerLocked(
        context: Context,
        source: String,
        recordTrigger: Boolean
    ): AssistantEntryLogic.Decision {
        val app = context.applicationContext
        Prefs.init(app)
        val safe = try {
            Prefs.safeMode
        } catch (t: Throwable) { true }
        if (!safe) IslandState.refreshMaster()
        val nowElapsed = SystemClock.elapsedRealtime()
        val sinceLast = if (lastTriggerElapsedMs < 0L) {
            Long.MAX_VALUE
        } else nowElapsed - lastTriggerElapsedMs
        val state = IslandState.state.value
        val decision = AssistantEntryLogic.decide(
            masterEnabled = state.masterEnabled,
            gateHidden = state.gateHidden,
            callActive = state.cards.any {
                it.extra["call"] == "true"
            },
            toolboxOpen = state.sheet == CardType.TOOLBOX,
            msSinceLastTrigger = sinceLast,
            safeMode = safe
        )
        if (decision !=
            AssistantEntryLogic.Decision.IGNORE_DUPLICATE
        ) {
            lastTriggerElapsedMs = nowElapsed
            if (recordTrigger) {
                try {
                    prefs(app).edit().putLong(
                        KEY_LAST_TRIGGER,
                        System.currentTimeMillis()
                    ).apply()
                } catch (e: Exception) { }
            }
        }
        // Structure only: source + decision, never content.
        DiagLog.log(
            DiagLog.STATE,
            "assist trigger source=$source " +
                "decision=${decision.name.lowercase()}"
        )
        when (decision) {
            AssistantEntryLogic.Decision.OPEN,
            AssistantEntryLogic.Decision.CLOSE ->
                ToolboxHub.openExternal(app)
            AssistantEntryLogic.Decision.OPEN_SAFE_SCREEN -> {
                // Power hold in safe mode = escape hatch to
                // the safe screen, never the Toolbox HUD
                // (which would restart the crashing surface).
                try {
                    BalLaunch.startActivity(
                        app,
                        Intent(app, MainActivity::class.java)
                            .addFlags(
                                Intent.FLAG_ACTIVITY_NEW_TASK or
                                    Intent.FLAG_ACTIVITY_CLEAR_TOP))
                } catch (t: Throwable) {
                    DiagLog.log(
                        DiagLog.STATE,
                        "assist safe-screen launch failed " +
                            t.javaClass.simpleName)
                }
            }
            else -> { }
        }
        return decision
    }

    /** Deep-link to where the user picks the assistant.
     *  Voice-input settings first (lands on the picker on
     *  most OEMs), default-apps list as fallback. */
    fun openAssistantSettings(context: Context): Boolean {
        val actions = listOf(
            Settings.ACTION_VOICE_INPUT_SETTINGS,
            Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS,
            Settings.ACTION_SETTINGS
        )
        for (action in actions) {
            if (BalLaunch.startActivity(
                    context, Intent(action))
            ) return true
            // else try next route
        }
        ImportantPopupHub.show(
            context, "assistant_choose",
            "Open phone Settings to choose",
            "Settings → Apps → Default apps → Assistant. " +
                "Pick Mohnish Island for Power hold, or keep " +
                "your current assistant.")
        return false
    }
}

/** Default-assistant service. Bound by the system only
 *  while Mohnish Island holds ROLE_ASSISTANT. */
class IslandVoiceInteractionService :
    VoiceInteractionService() {

    override fun onReady() {
        super.onReady()
        DiagLog.log(DiagLog.STATE, "assist service ready")
    }

    /** No Toolbox over the lock screen (v1): the xml says
     *  supportsLaunchVoiceAssistFromKeyguard=false, and
     *  this stays a no-op if an OEM calls it anyway. */
    override fun onLaunchVoiceAssistFromKeyguard() {
        DiagLog.log(
            DiagLog.STATE, "assist keyguard launch ignored")
    }
}

class IslandVoiceInteractionSessionService :
    VoiceInteractionSessionService() {

    override fun onNewSession(
        args: Bundle?
    ): VoiceInteractionSession =
        IslandVoiceInteractionSession(this)
}

class IslandVoiceInteractionSession(
    context: Context
) : VoiceInteractionSession(context) {

    private val appContext = context.applicationContext

    override fun onCreate() {
        super.onCreate()
        // Never read screen content: no AssistStructure,
        // no screenshot. Toolbox is the whole feature.
        setDisabledShowContext(
            SHOW_WITH_ASSIST or SHOW_WITH_SCREENSHOT)
        // No session window of our own; the island HUD is
        // the only surface, so nothing flashes empty.
        setUiEnabled(false)
    }

    override fun onShow(args: Bundle?, showFlags: Int) {
        super.onShow(args, showFlags)
        try {
            AssistantEntry.handleTrigger(appContext, "session")
        } finally {
            // Never leave the session window lingering.
            try { hide() } catch (t: Throwable) { }
        }
    }

    /** Structure is disabled above; if an OEM delivers
     *  one anyway, it is never read or logged. */
    @Deprecated("Deprecated in Java")
    override fun onHandleAssist(
        data: Bundle?,
        structure: android.app.assist.AssistStructure?,
        content: android.app.assist.AssistContent?
    ) {
        DiagLog.log(
            DiagLog.STATE,
            "assist structure ignored " +
                "present=${structure != null}")
    }
}

/**
 * Stub recognizer, required to complete the assistant
 * trio or the app silently never appears in the picker.
 * selectableAsDefault=false (res/xml) and no
 * RECORD_AUDIO: we never listen.
 */
class IslandRecognitionService : RecognitionService() {

    override fun onStartListening(
        recognizerIntent: Intent?,
        listener: Callback?
    ) {
        try {
            listener?.error(SpeechRecognizer.ERROR_CLIENT)
        } catch (e: Exception) { }
    }

    override fun onCancel(listener: Callback?) { }

    override fun onStopListening(listener: Callback?) { }
}

/**
 * ACTION_ASSIST trampoline: some OEMs/pickers route the
 * assistant slot to an activity instead of the service.
 * Transparent, finishes instantly, delegates to the HUD.
 * Also the QS tile's collapse target (extra source).
 */
class IslandAssistActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        try {
            handle(intent)
        } finally {
            finish()
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        try {
            handle(intent)
        } finally {
            finish()
        }
    }

    private fun handle(intent: Intent?) {
        val source = intent?.getStringExtra(EXTRA_SOURCE)
            ?: "assist_activity"
        AssistantEntry.handleTrigger(
            this,
            source = source,
            recordTrigger = source != SOURCE_QS_TILE
        )
    }

    companion object {
        const val EXTRA_SOURCE = "assist_source"
        const val SOURCE_QS_TILE = "qs_tile"
    }
}

/**
 * Quick Settings fallback: opens Toolbox with no
 * assistant-role trade-off, for phones whose Power hold
 * stays on the power menu. Never over the lock screen.
 */
class ToolboxTileService : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        qsTile?.let { tile ->
            tile.label = "Toolbox"
            tile.state = Tile.STATE_INACTIVE
            tile.updateTile()
        }
    }

    override fun onClick() {
        super.onClick()
        if (isLocked) {
            DiagLog.log(
                DiagLog.STATE, "assist qs tile locked ignored")
            return
        }
        // Collapse the shade onto the trampoline, which
        // toggles Toolbox once (duplicate-guarded).
        val intent = Intent(this, IslandAssistActivity::class.java)
            .putExtra(
                IslandAssistActivity.EXTRA_SOURCE,
                IslandAssistActivity.SOURCE_QS_TILE)
            .addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP)
        try {
            if (Build.VERSION.SDK_INT >= 34) {
                startActivityAndCollapse(
                    PendingIntent.getActivity(
                        this, 0, intent,
                        PendingIntent.FLAG_IMMUTABLE or
                            PendingIntent.FLAG_UPDATE_CURRENT))
            } else {
                @Suppress("DEPRECATION")
                startActivityAndCollapse(intent)
            }
        } catch (e: Exception) {
            DiagLog.log(
                DiagLog.STATE,
                "assist qs tile failed " +
                    e.javaClass.simpleName)
            try {
                AssistantEntry.handleTrigger(
                    this, "qs_tile", recordTrigger = false)
            } catch (t: Throwable) { /* guarded inside */ }
        }
    }
}

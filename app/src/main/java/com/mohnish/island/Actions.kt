package com.mohnish.island

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager

/** Shortcut actions (spec §4.5) + haptics (animations §8.6). */
object Actions {
    // Descriptions kept in data, no longer rendered (UI simplify).
    val SHORTCUTS = listOf(
        "toolbox" to ("Toolbox" to "Open the toolbox"),
        "screen_sense" to ("Screen Sense" to "Read this screen and act on it"),
        "screenshot" to ("Screenshot" to "Take a screenshot of the current screen"),
        "widget" to ("Widget" to "Show a selected Android widget"),
        "launch_app" to ("Open an app" to "Open a chosen application"),
        "assistant" to ("Assistant" to "Open your device's default assistant"),
        "toggle_flashlight" to ("Torch on–off" to "Turn the flashlight on or off"),
        "cycle_volume_modes" to ("Sound mode" to "Cycle through Sound, Vibrate and Silent"),
        "volume_card" to ("Volume" to "Show volume and sound profile controls"),
        "brightness_card" to ("Brightness" to "Adjust screen brightness and adaptive brightness")
    )

    fun label(id: String): String =
        SHORTCUTS.firstOrNull { it.first == id }?.second?.first ?: "Screenshot"

    fun run(context: Context, actionId: String) {
        val app = context.applicationContext
        DiagLog.log(DiagLog.STATE, "tapAction run $actionId")
        when (actionId) {
            "screenshot" -> {
                val taken = ExpressiveIslandAccessibilityService.takeScreenshot()
                if (!taken) ImportantPopupHub.show(
                    app, "screenshot_a11y",
                    "Enable Accessibility",
                    "Screenshot needs Accessibility. Turn it on, then try again.")
            }
            "widget" -> {
                if (Prefs.selectedWidgetId == 0) {
                    val intent = Intent(app, WidgetConfigActivity::class.java)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    BalLaunch.startActivity(app, intent)
                } else {
                    IslandState.upsertCard(
                        CardData(type = CardType.WIDGET, title = "Widget")
                    )
                    IslandState.setSheet(CardType.WIDGET)
                    IslandState.bringToTop(CardType.WIDGET)
                    IslandState.setExpanded(true)
                }
            }
            "launch_app" -> {
                val pkg = Prefs.launchAppPackage
                val intent = if (pkg.isNotBlank())
                    app.packageManager.getLaunchIntentForPackage(pkg) else null
                if (intent != null) {
                    intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    BalLaunch.startActivity(app, intent)
                } else {
                    ImportantPopupHub.show(
                        app, "no_app_chosen", "No app chosen",
                        "Choose an app for this action in Mohnish Island.")
                }
            }
            "screen_sense" -> {
                // Haptics inside trigger; skip shared haptic.
                SenseScanHub.trigger(app, "pill_action")
                return
            }
            "assistant" -> openAssistant(app)
            "toolbox" -> {
                // ToolboxHub.open haptics itself; skip the
                // shared haptic below so it never double-taps.
                ToolboxHub.open(app)
                return
            }
            "toggle_flashlight" -> FlashlightSource.toggle(app)
            "cycle_volume_modes" -> VolumeSource.cycleMode(app)
            "volume_card" -> VolumeSource.show(app)
            "brightness_card" -> BrightnessSource.show(app)
        }
        haptic(app)
    }

    /**
     * Open the already-selected default assistant directly,
     * never a select/picker dialog.
     *
     * A bare implicit ACTION_ASSIST is what produced the
     * picker: holding ROLE_ASSISTANT does not make an app
     * the preferred activity for that intent, so with
     * several handlers Android shows the resolver. The
     * public RoleManager API cannot name the holder either
     * (getRoleHolders / getDefaultApplication are @SystemApi
     * behind MANAGE_ROLE_HOLDERS; only isRoleHeld for self
     * is public). The system does mirror the selection into
     * secure settings ("assistant" component, plus
     * "voice_interaction_service" when it is a
     * VoiceInteractionService), readable by any app, so the
     * holder package comes from there and every intent is
     * pinned to it with setPackage / an explicit component.
     * A pinned intent can only resolve inside that package,
     * so no chooser can appear. If no assistant is selected
     * (settings empty and ACTION_ASSIST resolves only to
     * the system resolver), say so instead of launching
     * the picker.
     */
    private fun openAssistant(app: Context) {
        val pm = app.packageManager
        fun secure(key: String): String? = try {
            Settings.Secure.getString(app.contentResolver, key)
        } catch (e: Exception) { null }
        val assistantSetting = secure("assistant")
        val voiceSetting = secure("voice_interaction_service")
        // RoleManager holder (reflection: getRoleHolders
        // is @SystemApi; when reachable it is the truth,
        // secure settings mirror it otherwise).
        val roleHolder = try {
            val rm = app.getSystemService(
                android.app.role.RoleManager::class.java)
            val m = rm.javaClass.getMethod(
                "getRoleHolders", String::class.java)
            @Suppress("UNCHECKED_CAST")
            (m.invoke(rm, "android.app.role.ASSISTANT")
                as? List<String>)?.firstOrNull()
        } catch (e: Exception) { null }
        val resolved = try {
            pm.resolveActivity(
                Intent(Intent.ACTION_ASSIST),
                PackageManager.MATCH_DEFAULT_ONLY
            )?.activityInfo
        } catch (e: Exception) { null }
        val holder = roleHolder
            ?: AssistantLogic.holderPackage(
                assistantSetting, voiceSetting,
                resolved?.packageName, resolved?.name
            )
        fun installed(pkg: String): Boolean = try {
            pm.getPackageInfo(pkg, 0); true
        } catch (e: Exception) { false }
        // Self-loop guard (v4.2.43): when WE hold the
        // assistant role (Hold Power button -> Toolbox),
        // the Assistant tile must not summon ourselves.
        // It opens the Gemini app directly instead.
        val selfPlan = AssistantLogic.selfTilePlan(
            holder = holder,
            ownPackage = app.packageName,
            roleHeldBySelf = AssistantEntry.isRoleHolder(app),
            geminiInstalled = installed(
                AssistantLogic.GEMINI_PKG)
        )
        if (selfPlan != AssistantLogic.TilePlan.NORMAL) {
            if (selfPlan ==
                AssistantLogic.TilePlan.GEMINI_APP
            ) {
                val intent = pm.getLaunchIntentForPackage(
                    AssistantLogic.GEMINI_PKG)
                if (intent != null &&
                    BalLaunch.startActivity(app, intent)
                ) {
                    DiagLog.log(
                        DiagLog.STATE,
                        "assistantDiag pkg=self " +
                            "route=gemini-app")
                    return
                }
            }
            DiagLog.log(
                DiagLog.STATE,
                "assistantDiag pkg=self route=gemini-missing")
            ImportantPopupHub.show(
                app, "gemini_missing",
                "Gemini app not installed",
                "Install Gemini, or set another default assistant.")
            return
        }
        if (holder == null) {
            DiagLog.log(
                DiagLog.STATE,
                "assistantDiag pkg=none route=none")
            ImportantPopupHub.show(
                app, "no_assistant", "No default assistant set",
                "Set a default assistant in phone Settings.")
            return
        }
        // Explicit assist activities inside the holder
        // (package-pinned implicit ACTION_ASSIST can
        // resolve to the holder's search/home activity —
        // Gemini default opening the Google app).
        fun assistActivities(pkg: String): List<String> =
            try {
                pm.queryIntentActivities(
                    Intent(Intent.ACTION_ASSIST)
                        .setPackage(pkg), 0)
                    .map { it.activityInfo.name }
                    .filter {
                        !AssistantLogic.isResolver(pkg, it)
                    }
            } catch (e: Exception) { emptyList() }
        val plan = AssistantLogic.routePlan(
            holder = holder,
            assistantSetting = assistantSetting,
            voiceSetting = voiceSetting,
            geminiInstalled = installed(
                AssistantLogic.GEMINI_PKG),
            assistActivities = assistActivities(holder)
        )
        for (route in plan) {
            val intent = when (route) {
                is AssistantLogic.Route.Component ->
                    Intent(Intent.ACTION_ASSIST)
                        .setComponent(ComponentName(
                            route.pkg, route.cls))
                is AssistantLogic.Route.PackageAction ->
                    Intent(route.action)
                        .setPackage(route.pkg)
                is AssistantLogic.Route.LaunchApp ->
                    pm.getLaunchIntentForPackage(route.pkg)
                        ?: continue
            }
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            // BAL opt-in: launched from the background overlay,
            // a bare startActivity can be silently dropped.
            if (BalLaunch.startActivity(app, intent)) {
                DiagLog.log(
                    DiagLog.STATE,
                    "assistantDiag pkg=$holder " +
                        "route=${route.label}")
                return
            }
            DiagLog.log(
                DiagLog.STATE,
                "assistantDiag pkg=$holder " +
                    "route=${route.label} fail=launch")
        }
        ImportantPopupHub.show(
            app, "assistant_open_failed",
            "Could not open your assistant",
            "Open it from your phone instead.")
    }

    /** Light tick for slider segment crossings (torch beam):
     *  10ms@80, ignores the pattern pref (never multi-tap);
     *  [strong] = end-stop confirm 18ms@140. */
    fun lightTick(context: Context, strong: Boolean = false) {
        if (!Prefs.hapticEnabled) return
        try {
            val vibrator: Vibrator? = if (Build.VERSION.SDK_INT >= 31) {
                context.getSystemService(VibratorManager::class.java)
                    ?.defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                context.getSystemService(Vibrator::class.java)
            }
            vibrator?.vibrate(
                VibrationEffect.createOneShot(
                    if (strong) 18L else 10L,
                    if (strong) 140 else 80
                )
            )
        } catch (e: Exception) { /* ignore */ }
    }

    fun haptic(context: Context) {
        if (!Prefs.hapticEnabled) return
        try {
            val vibrator: Vibrator? = if (Build.VERSION.SDK_INT >= 31) {
                context.getSystemService(VibratorManager::class.java)?.defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                context.getSystemService(Vibrator::class.java)
            }
            val taps = when (Prefs.hapticPattern) {
                "two" -> 2
                "three" -> 3
                else -> 1
            }
            // [0,25] @200, repeated with 35ms gaps (spec)
            val timings = mutableListOf(0L)
            val amplitudes = mutableListOf(0)
            repeat(taps) { i ->
                timings.add(25L); amplitudes.add(200)
                if (i < taps - 1) { timings.add(35L); amplitudes.add(0) }
            }
            vibrator?.vibrate(
                VibrationEffect.createWaveform(
                    timings.toLongArray(), amplitudes.toIntArray(), -1
                )
            )
        } catch (e: Exception) { /* ignore */ }
    }
    /** Differentiated feedback (v4.2.78): wheel ticks must
     *  NEVER use the user's multi-tap pattern above — a tick
     *  is one feather pulse; boundaries/wickets/wins earn
     *  their own shapes. All respect the haptic toggle. */
    enum class HapticKind {
        TICK, TAP, BOUNDARY, WICKET, WIN, FLIP, ROLL, ALARM
    }

    fun hapticKind(context: Context, kind: HapticKind) {
        if (!Prefs.hapticEnabled) return
        try {
            val vibrator: Vibrator? =
                if (Build.VERSION.SDK_INT >= 31) {
                    context.getSystemService(
                        VibratorManager::class.java
                    )?.defaultVibrator
                } else {
                    @Suppress("DEPRECATION")
                    context.getSystemService(Vibrator::class.java)
                } ?: return
            // (timings, amplitudes) waveform per kind.
            val (timings, amps) = when (kind) {
                HapticKind.TICK ->
                    longArrayOf(0, 7) to intArrayOf(0, 55)
                HapticKind.TAP ->
                    longArrayOf(0, 14) to intArrayOf(0, 120)
                HapticKind.FLIP ->
                    longArrayOf(0, 10, 45, 16) to
                        intArrayOf(0, 90, 0, 150)
                HapticKind.ROLL ->
                    longArrayOf(0, 9, 40, 9, 40, 13) to
                        intArrayOf(0, 80, 0, 100, 0, 140)
                HapticKind.BOUNDARY ->
                    longArrayOf(0, 22, 55, 30) to
                        intArrayOf(0, 170, 0, 220)
                HapticKind.WICKET ->
                    longArrayOf(0, 45, 70, 45) to
                        intArrayOf(0, 230, 0, 230)
                HapticKind.WIN ->
                    longArrayOf(0, 18, 55, 18, 55, 34) to
                        intArrayOf(0, 150, 0, 190, 0, 240)
                HapticKind.ALARM ->
                    longArrayOf(0, 160, 90, 160, 90, 220) to
                        intArrayOf(0, 220, 0, 220, 0, 255)
            }
            vibrator?.vibrate(
                VibrationEffect.createWaveform(timings, amps, -1))
        } catch (e: Exception) { /* ignore */ }
    }
}

/**
 * Default-assistant holder resolution. Pure so it is
 * unit-testable without Android.
 *
 * Secure settings mirror the ROLE_ASSISTANT selection as
 * flattened components ("pkg/.Class" or "pkg/full.Class"):
 * "assistant" always, "voice_interaction_service" too when
 * the holder is a VoiceInteractionService (then the
 * "assistant" component is that service, not a launchable
 * activity). Both are empty when None is selected.
 */
object AssistantLogic {

    fun packageOf(flattened: String?): String? {
        val s = flattened?.trim().orEmpty()
        val slash = s.indexOf('/')
        if (slash <= 0) return null
        return s.substring(0, slash).trim()
            .takeIf { it.isNotEmpty() && ' ' !in it }
    }

    /** System chooser, never a real assistant handler. */
    fun isResolver(packageName: String?, className: String?): Boolean =
        packageName == "android" ||
            className?.endsWith("ResolverActivity") == true ||
            className?.endsWith("ChooserActivity") == true

    /**
     * Selected holder package: secure settings first; the
     * resolved ACTION_ASSIST handler only as a fallback for
     * OEMs that do not mirror the settings, and only when
     * it is a real preferred handler, not the resolver
     * (launching that is exactly the picker dialog).
     */
    fun holderPackage(
        assistantSetting: String?,
        voiceSetting: String?,
        resolvedPackage: String?,
        resolvedClass: String?
    ): String? =
        packageOf(assistantSetting)
            ?: packageOf(voiceSetting)
            ?: resolvedPackage?.takeIf {
                it.isNotBlank() && !isResolver(it, resolvedClass)
            }

    enum class TilePlan { NORMAL, GEMINI_APP, GEMINI_MISSING }

    /**
     * Assistant tile self-loop guard (v4.2.43): if we are
     * the default assistant, the tile opens Gemini
     * directly — never our own Toolbox summon. Role-held
     * is checked separately because some OEMs do not
     * mirror the holder into secure settings.
     */
    fun selfTilePlan(
        holder: String?,
        ownPackage: String,
        roleHeldBySelf: Boolean,
        geminiInstalled: Boolean
    ): TilePlan = when {
        holder != ownPackage && !roleHeldBySelf ->
            TilePlan.NORMAL
        geminiInstalled -> TilePlan.GEMINI_APP
        else -> TilePlan.GEMINI_MISSING
    }

    const val GEMINI_PKG = "com.google.android.apps.bard"
    const val GOOGLE_PKG =
        "com.google.android.googlequicksearchbox"

    sealed class Route(val label: String) {
        data class Component(
            val pkg: String, val cls: String
        ) : Route("component")
        data class PackageAction(
            val pkg: String, val action: String
        ) : Route("action:$action")
        data class LaunchApp(val pkg: String) :
            Route("launch:$pkg")
    }

    /**
     * Launch order for the selected holder. Gemini is
     * the trap: holder is the Google app package, and
     * its launch intent / implicit ACTION_ASSIST opens
     * Google Search, not Gemini — so the Gemini app
     * itself wins when installed. Explicit assist
     * activities beat package-pinned implicit intents;
     * holder launch intent is last resort only.
     */
    fun routePlan(
        holder: String,
        assistantSetting: String?,
        voiceSetting: String?,
        geminiInstalled: Boolean,
        assistActivities: List<String>
    ): List<Route> {
        val routes = mutableListOf<Route>()
        val geminiHolder = holder == GEMINI_PKG ||
            holder == GOOGLE_PKG
        if (geminiHolder && geminiInstalled) {
            routes += Route.LaunchApp(GEMINI_PKG)
        }
        assistActivityComponent(
            assistantSetting, voiceSetting
        )?.let { (pkg, cls) ->
            if (pkg == holder) {
                routes += Route.Component(pkg, cls)
            }
        }
        assistActivities.forEach { cls ->
            routes += Route.Component(holder, cls)
        }
        routes += Route.PackageAction(
            holder, "android.intent.action.VOICE_ASSIST")
        routes += Route.PackageAction(
            holder, Intent.ACTION_VOICE_COMMAND)
        routes += Route.PackageAction(
            holder, Intent.ACTION_ASSIST)
        routes += Route.LaunchApp(holder)
        return routes.distinct()
    }

    /**
     * Explicit assist activity component, or null when the
     * selection is service-type (voice service set) or
     * absent. Short class names (".Foo") are expanded.
     */
    fun assistActivityComponent(
        assistantSetting: String?,
        voiceSetting: String?
    ): Pair<String, String>? {
        if (!voiceSetting.isNullOrBlank()) return null
        val s = assistantSetting?.trim().orEmpty()
        val pkg = packageOf(s) ?: return null
        val cls = s.substring(s.indexOf('/') + 1).trim()
        if (cls.isEmpty() || ' ' in cls) return null
        return pkg to if (cls.startsWith(".")) pkg + cls else cls
    }
}

/**
 * Long-press = Toolbox migration + decision (v4.2.32).
 * Pure so it is unit-testable without Android.
 *
 * Single source of truth is long_press_enabled/action; the
 * old separate toolbox_enabled toggle is folded in once:
 * - A stored action is a real prior choice: keep it (and the
 *   stored enabled state; choosing implies on if the enabled
 *   key was never written, e.g. a partial backup). Toolbox
 *   then opens only if that choice IS "toolbox".
 * - No stored action + toolbox explicitly turned off: keep
 *   the old behaviour exactly (enabled = old long-press
 *   state, action = old default "screenshot").
 * - No stored action + long-press explicitly disabled and
 *   toolbox not explicitly turned on: stays disabled
 *   (nothing opens); action defaults to Toolbox for when
 *   the user turns long-press back on.
 * - Otherwise (fresh install, never chose, or toolbox was
 *   explicitly on while long-press was off): long-press on,
 *   action Toolbox.
 */
object LongPressLogic {
    data class Migrated(val enabled: Boolean, val action: String)

    fun migrate(
        hasEnabled: Boolean,
        enabled: Boolean,
        storedAction: String?,
        hasToolboxEnabled: Boolean,
        toolboxEnabled: Boolean
    ): Migrated {
        val chosen = storedAction?.takeIf { it.isNotBlank() }
        if (chosen != null) {
            return Migrated(
                enabled = if (hasEnabled) enabled else true,
                action = chosen
            )
        }
        if (hasToolboxEnabled && !toolboxEnabled) {
            return Migrated(
                enabled = hasEnabled && enabled,
                action = "screenshot"
            )
        }
        if (hasEnabled && !enabled &&
            !(hasToolboxEnabled && toolboxEnabled)
        ) {
            return Migrated(enabled = false, action = "toolbox")
        }
        return Migrated(enabled = true, action = "toolbox")
    }

    enum class Outcome { TOOLBOX, ACTION, NONE }

    /**
     * What a pill/notch long-press shortcut does, after any
     * active-card handling (OTP copy, open app) in the caller.
     * Disabled opens nothing. Toolbox opens only when it is
     * the selected action and the island is idle (no cards,
     * no capsule) so it never covers a live alert; other
     * actions keep their previous reach.
     */
    fun decide(
        enabled: Boolean,
        action: String,
        idle: Boolean,
        capsule: Boolean
    ): Outcome = when {
        !enabled -> Outcome.NONE
        action == "toolbox" ->
            if (idle && !capsule) Outcome.TOOLBOX
            else Outcome.NONE
        else -> Outcome.ACTION
    }
}

package com.mohnish.island

import android.content.Context
import android.content.SharedPreferences
import android.os.FileObserver
import android.os.Handler
import android.os.Looper
import java.io.File
import java.io.RandomAccessFile
import java.nio.channels.FileLock

/** All preferences, keys/defaults transcribed from the feature spec. */
object Prefs {
    @Volatile private var spRef: SharedPreferences? = null

    // Null-safe: before init (or if init failed under LaunchGuard)
    // every read returns its default and writes land in memory,
    // instead of UninitializedPropertyAccessException crash-looping
    // a listener/a11y bind. init() swaps in the real store.
    private val fallback = InMemorySharedPreferences()
    private val sp: SharedPreferences get() = spRef ?: fallback

    // ---- v4.2.13 cross-process sync ----
    // Settings UI runs in :ui; core getters must see UI writes.
    // Setters commit() (small file) and notify core, which reloads
    // the shared_prefs XML into this override map. When an override
    // snapshot is present it is the full truth: a key absent from
    // disk reads as its default even if this process's
    // SharedPreferences cache still holds a stale value. Local
    // writes write through into the override so they are never
    // shadowed by an older snapshot. All existing call sites are
    // unchanged; only the helpers below know about processes.
    private const val PREFS_NAME = "expressive_island_preferences"
    @Volatile private var appContext: Context? = null
    @Volatile private var overrides: Map<String, Any?>? = null
    private val overrideLock = Any()
    // Lazy + guarded: Prefs must stay readable before init and on
    // the JVM unit-test runtime where Looper is a stub.
    private val syncHandler: Handler? by lazy {
        try { Handler(Looper.getMainLooper()) } catch (t: Throwable) { null }
    }
    private var notifyPending = false
    private var prefsObserver: FileObserver? = null
    private var observerDebounce: Runnable? = null

    /** Core hook run after a FileObserver reload that changed values. */
    @Volatile var onReloaded: (() -> Unit)? = null

    private fun bool(key: String, def: Boolean): Boolean {
        val o = overrides
        return if (o != null) o[key] as? Boolean ?: def
        else sp.getBoolean(key, def)
    }
    private fun int(key: String, def: Int): Int {
        val o = overrides
        return if (o != null) (o[key] as? Number)?.toInt() ?: def
        else sp.getInt(key, def)
    }
    private fun long(key: String, def: Long): Long {
        val o = overrides
        return if (o != null) (o[key] as? Number)?.toLong() ?: def
        else sp.getLong(key, def)
    }
    private fun float(key: String, def: Float): Float {
        val o = overrides
        return if (o != null) (o[key] as? Number)?.toFloat() ?: def
        else sp.getFloat(key, def)
    }
    private fun string(key: String, def: String?): String? {
        val o = overrides
        return if (o != null) o[key] as? String ?: def
        else sp.getString(key, def)
    }
    @Suppress("UNCHECKED_CAST")
    private fun stringSet(key: String, def: Set<String>?): Set<String>? {
        val o = overrides
        return if (o != null) {
            (o[key] as? Set<String>)?.toSet() ?: def
        } else sp.getStringSet(key, def)
    }
    private fun containsKey(key: String): Boolean {
        val o = overrides
        return if (o != null) o.containsKey(key) else sp.contains(key)
    }

    private fun noteWrites(writes: Map<String, Any?>, removals: Set<String> = emptySet()) {
        synchronized(overrideLock) {
            val o = overrides
            if (o != null) {
                var next = o + writes
                if (removals.isNotEmpty()) next = next - removals
                overrides = next
            }
        }
        scheduleCoreNotify()
    }

    /** UI writes tell core to reload (debounced; sliders coalesce).
     *  Core writes need no notify: core is the reader that matters,
     *  and UI reloads on resume / reads the status snapshot. */
    private fun scheduleCoreNotify() {
        if (ProcessGuard.isCoreProcess()) return
        val ctx = appContext ?: return
        synchronized(overrideLock) {
            if (notifyPending) return
            notifyPending = true
        }
        val handler = syncHandler
        if (handler == null) {
            synchronized(overrideLock) { notifyPending = false }
            CoreCommand.send(ctx, CoreCommand.PREFS_CHANGED)
        } else {
            handler.postDelayed({
                synchronized(overrideLock) { notifyPending = false }
                CoreCommand.send(ctx, CoreCommand.PREFS_CHANGED)
            }, 300)
        }
    }

    // ---- Single-writer-safe merged writes (QA v4.2.13 critical) ----
    // SharedPreferences caches the WHOLE map per process and commit()
    // rewrites the whole XML from that cache. With core + :ui both
    // alive, a stale process writing any key resurrects every value
    // the other process changed since (e.g. core cache still held
    // master_enabled=true, so any core write rewrote the file with
    // master back ON after the owner turned it off in settings).
    // Fix: every write, under a cross-process file lock, re-reads
    // the latest disk XML, merges ONLY this write's keys onto that
    // snapshot (disk is the base, never the stale cache), then
    // commits an editor that forces this process's cache to exactly
    // the merged map. Neither process can revert the other's keys,
    // and keys deleted on disk are not resurrected from cache.
    private val writeLock = Any()
    private var writeDepth = 0 // guarded by writeLock

    private fun readDiskMap(): Map<String, Any?>? {
        val file = prefsFile() ?: return null
        repeat(3) { attempt ->
            try {
                if (!file.exists()) return emptyMap()
                return PrefsXmlParser.parse(file.readText())
            } catch (t: Throwable) {
                if (attempt < 2) {
                    try { Thread.sleep(10) } catch (ignored: Throwable) { }
                }
            }
        }
        return null
    }

    /** Run [block] holding the cross-process prefs file lock.
     *  Reentrant within this process via [writeDepth] (a second
     *  FileLock attempt in the same JVM would throw
     *  OverlappingFileLockException). Lock failure degrades to
     *  merge-only, which still fixes the sequential stale case. */
    private fun <T> withPrefsFileLock(block: () -> T): T {
        synchronized(writeLock) {
            if (writeDepth > 0) {
                writeDepth++
                try { return block() } finally { writeDepth-- }
            }
            var raf: RandomAccessFile? = null
            var lock: FileLock? = null
            try {
                val dir = prefsFile()?.parentFile
                if (dir != null) {
                    dir.mkdirs()
                    raf = RandomAccessFile(
                        File(dir, "$PREFS_NAME.lock"), "rw"
                    )
                    lock = raf.channel.lock()
                }
            } catch (t: Throwable) {
                lock = null // merge-only fallback, never block a write
            }
            writeDepth = 1
            try {
                return block()
            } finally {
                writeDepth = 0
                try { lock?.release() } catch (t: Throwable) { }
                try { raf?.close() } catch (t: Throwable) { }
            }
        }
    }

    private fun editorPut(
        editor: SharedPreferences.Editor, key: String, value: Any?
    ) {
        when (value) {
            is Boolean -> editor.putBoolean(key, value)
            is Int -> editor.putInt(key, value)
            is Long -> editor.putLong(key, value)
            is Float -> editor.putFloat(key, value)
            is String -> editor.putString(key, value)
            is Set<*> -> editor.putStringSet(
                key, value.filterIsInstance<String>().toSet()
            )
            null -> editor.remove(key)
            else -> editor.putString(key, value.toString())
        }
    }

    /**
     * The ONLY write path. [writes] maps key -> value (null removes).
     * Merges onto the latest disk snapshot under the file lock, so
     * a stale cache in either process can never revert keys the
     * other process owns. Returns the merged full map.
     */
    internal fun writeMerged(
        writes: Map<String, Any?>,
        removals: Set<String> = emptySet()
    ): Map<String, Any?> {
        val real = spRef
        if (real == null) {
            // Pre-init / unit tests: in-memory fallback only.
            val editor = fallback.edit()
            for ((k, v) in writes) editorPut(editor, k, v)
            for (k in removals) editor.remove(k)
            editor.commit()
            noteWrites(writes, removals)
            return fallback.all
        }
        val merged = withPrefsFileLock {
            val disk = readDiskMap()
                // Torn/unreadable disk after retries: fall back to
                // the freshest snapshot we have rather than lose
                // the write or wipe the file.
                ?: overrides ?: real.all
            val result = PrefsMerge.merge(disk, writes, removals)
            val editor = real.edit()
            // Force cache == merged: drop stale-only keys (deleted
            // on disk or never committed) so commit() cannot
            // resurrect them, then write every merged entry.
            for (staleKey in real.all.keys) {
                if (staleKey !in result) editor.remove(staleKey)
            }
            for ((k, v) in result) editorPut(editor, k, v)
            editor.commit()
            result
        }
        synchronized(overrideLock) { overrides = merged }
        scheduleCoreNotify()
        return merged
    }

    private fun putBool(key: String, v: Boolean) {
        writeMerged(mapOf(key to v))
    }
    private fun putInt(key: String, v: Int) {
        writeMerged(mapOf(key to v))
    }
    private fun putLong(key: String, v: Long) {
        writeMerged(mapOf(key to v))
    }
    private fun putFloat(key: String, v: Float) {
        writeMerged(mapOf(key to v))
    }
    private fun putString(key: String, v: String) {
        writeMerged(mapOf(key to v))
    }
    private fun putStringSet(key: String, v: Set<String>) {
        writeMerged(mapOf(key to v.toSet()))
    }

    private fun prefsFile(): File? = appContext?.let {
        File(it.dataDir, "shared_prefs/$PREFS_NAME.xml")
    }

    /**
     * Reload the on-disk XML into the override map. Returns true
     * when the snapshot changed. Safe on a missing file (nothing
     * written yet = empty truth) and on a torn read (keeps the
     * previous snapshot; the next command/observer retries).
     */
    fun reloadFromDisk(): Boolean {
        if (spRef == null) return false
        val file = prefsFile() ?: return false
        val parsed: Map<String, Any?> = try {
            if (!file.exists()) emptyMap()
            else PrefsXmlParser.parse(file.readText())
        } catch (t: Throwable) {
            return false
        }
        synchronized(overrideLock) {
            if (overrides == parsed) return false
            overrides = parsed
        }
        return true
    }

    /** Test/maintenance hook: drop the override snapshot. */
    internal fun clearOverridesForTest() {
        synchronized(overrideLock) { overrides = null }
    }

    internal fun setOverridesForTest(map: Map<String, Any?>?) {
        synchronized(overrideLock) { overrides = map }
    }

    /**
     * Core-only backstop: if a UI write ever misses its command
     * (process death between commit and broadcast), the file change
     * itself reloads core within ~300ms.
     */
    fun startFileObserver() {
        if (!ProcessGuard.isCoreProcess()) return
        if (prefsObserver != null) return
        val dir = prefsFile()?.parentFile ?: return
        try {
            dir.mkdirs()
            @Suppress("DEPRECATION")
            val observer = object : FileObserver(
                dir.absolutePath,
                MODIFY or MOVED_TO or CREATE or CLOSE_WRITE
            ) {
                override fun onEvent(event: Int, path: String?) {
                    if (path != null && path != "$PREFS_NAME.xml") return
                    val handler = syncHandler ?: return
                    observerDebounce?.let { handler.removeCallbacks(it) }
                    val runnable = Runnable {
                        if (reloadFromDisk()) {
                            try { onReloaded?.invoke() }
                            catch (t: Throwable) { /* hook armour */ }
                        }
                    }
                    observerDebounce = runnable
                    handler.postDelayed(runnable, 300)
                }
            }
            observer.startWatching()
            prefsObserver = observer
        } catch (t: Throwable) {
            // Command channel remains primary; observer is a backstop.
        }
    }

    fun init(context: Context) {
        appContext = context.applicationContext
        if (spRef != null) return
        synchronized(this) {
            if (spRef != null) return
            try {
                val real = context.applicationContext
                    .getSharedPreferences(
                        PREFS_NAME,
                        Context.MODE_PRIVATE
                    )
                // Writes made against the in-memory fallback
                // before init landed are newer than disk; carry
                // them over instead of silently reverting them
                // (QA v4.2.10).
                val pending = fallback.all
                spRef = real
                if (pending.isNotEmpty()) {
                    // Merged write: pre-init values land on top of
                    // the latest disk snapshot, never reverting
                    // keys the other process wrote meanwhile.
                    writeMerged(pending)
                }
                migrateCalibration()
                migrateThemeMode()
            } catch (t: Throwable) {
                spRef = null // stay on in-memory defaults
                try {
                    DiagLog.log(
                        DiagLog.STATE,
                        "prefs init FAILED ${t.javaClass.simpleName} " +
                            "(in-memory defaults)"
                    )
                } catch (ignored: Throwable) { }
            }
        }
    }

    /**
     * v4.1 calibration model change: base pill geometry is baked in
     * (136 x 41dp, uniform v4.2.2) and calibration values are pure deltas from 0.
     * Stored v4.0.x values (which shrank the owner's pill to ~100x32dp
     * and pushed cards over the status bar) are reset once.
     */
    private fun migrateCalibration() {
        if (int("calibration_version", 1) >= 2) return
        val removals = mutableSetOf<String>()
        for (profile in listOf("portrait", "landscape", "unfolded_portrait", "unfolded_landscape")) {
            removals += listOf(
                "calibration_${profile}_enabled",
                "calibration_${profile}_alignment",
                "calibration_${profile}_horizontal",
                "calibration_${profile}_vertical",
                "calibration_${profile}_width",
                "calibration_${profile}_height",
                "calibration_${profile}_expanded_below_status"
            )
        }
        writeMerged(mapOf("calibration_version" to 2), removals)
    }

    /**
     * v4.2.11: the Appearance Theme row was dead before (written,
     * never read), so any stored Light/Dark was not a real choice.
     * Reset to System once so system dark/light drives every
     * settings screen; choices made after this are kept.
     */
    private fun migrateThemeMode() {
        val version = int("theme_mode_migration_v4211", 0)
        if (version >= 1) return
        writeMerged(
            mapOf(
                "theme_mode" to SettingsThemeLogic.migratedMode(
                    string("theme_mode", "System") ?: "System",
                    version
                ),
                "theme_mode_migration_v4211" to 1
            )
        )
    }

    // ---- ColorOS keep-alive checklist (user-confirmed where no API) ----
    fun keepAliveConfirmed(key: String): Boolean =
        bool("keepalive_$key", false)
    fun setKeepAliveConfirmed(key: String, v: Boolean) =
        putBool("keepalive_$key", v)

    /** Direct store access. Bypasses the cross-process override:
     *  prefer typed properties; kept for compatibility only. */
    val raw: SharedPreferences get() = sp

    var callCompanionEnabled: Boolean
        get() = bool("call_companion_enabled", true)
        set(v) = putBool("call_companion_enabled", v)

    var setupComplete: Boolean
        get() = bool("setup_complete", false)
        set(v) = putBool("setup_complete", v)

    var masterEnabled: Boolean
        get() = bool("master_enabled", true)
        set(v) = putBool("master_enabled", v)

    fun integrationEnabled(key: String): Boolean = bool("${key}_enabled", true)

    /** Message alerts used to share the "gravl" key (that key is
     *  now the Gravl rest timer). Until the owner touches the new
     *  Message alerts switch, respect their old Gravl toggle so an
     *  upgrade never silently re-enables message cards. */
    fun messageAlertsEnabled(): Boolean =
        if (containsKey("message_alerts_enabled")) {
            bool("message_alerts_enabled", true)
        } else {
            bool("gravl_enabled", true)
        }

    /** A nav candidate was seen while Directions was off (v4.2.5):
     *  surfaced in Live activities so the off switch is never a
     *  silent cliff. */
    var navSeenWhileOff: Boolean
        get() = bool("nav_seen_while_off", false)
        set(v) = putBool("nav_seen_while_off", v)
    fun setIntegrationEnabled(key: String, v: Boolean) =
        putBool("${key}_enabled", v)

    /** Priority order of integration keys. */
    var cardOrder: List<String>
        get() {
            val stored = string("card_order", null)
            val parsed = stored?.split(",")?.filter { it.isNotBlank() } ?: emptyList()
            val defaults = DEFAULT_ORDER
            val merged = (parsed.filter { it in defaults } + defaults.filter { it !in parsed })
            return merged
        }
        set(v) = putString("card_order", v.joinToString(","))

    var themeMode: String
        get() = string("theme_mode", "System") ?: "System"
        set(v) = putString("theme_mode", v)

    var pureBlack: Boolean
        get() = bool("pure_black", false)
        set(v) = putBool("pure_black", v)

    var showOnLockScreen: Boolean
        get() = bool("show_on_lock_screen", false)
        set(v) = putBool("show_on_lock_screen", v)

    /** Inactive media pill seconds: -1 never, 0 instantly, else seconds. */
    var collapseDelaySeconds: Int
        get() = int("media_inactive_pill_duration_seconds", 30)
        set(v) = putInt("media_inactive_pill_duration_seconds", v)

    /** Capsule display time chips: 2/5/10/20/30. */
    var capsuleDurationSeconds: Int
        get() = int("capsule_event_duration", 2)
        set(v) = putInt("capsule_event_duration", v)

    var burnInEnabled: Boolean
        get() = bool("adaptive_burn_in_enabled", true)
        set(v) = putBool("adaptive_burn_in_enabled", v)

    var burnInLevel: String
        get() = string("adaptive_burn_in_level", "Balanced") ?: "Balanced"
        set(v) = putString("adaptive_burn_in_level", v)

    // v4.2.1 owner order: ON unless explicitly turned off. contains()
    // distinguishes never-chosen (absent -> ON/all apps) from an
    // explicit stored choice, which is respected exactly on upgrade.
    var notificationsEnabled: Boolean
        get() = bool("notifications_enabled", true)
        set(v) = putBool("notifications_enabled", v)

    val notificationsEnabledSet: Boolean get() = containsKey("notifications_enabled")

    /** Hide phone banners: desired ON when never set; explicit OFF respected. */
    var blockAndroidBanner: Boolean
        get() = bool("block_android_banner", true)
        set(v) = putBool("block_android_banner", v)

    val blockAndroidBannerSet: Boolean get() = containsKey("block_android_banner")

    var headsUpAppliedByUs: Boolean
        get() = bool("heads_up_applied_by_us", false)
        set(v) = putBool("heads_up_applied_by_us", v)

    var headsUpOriginalPresent: Boolean
        get() = bool("heads_up_original_present", false)
        set(v) = putBool("heads_up_original_present", v)

    var headsUpOriginalValue: Int
        get() = int("heads_up_original_value", 1)
        set(v) = putInt("heads_up_original_value", v)

    var notificationMode: String
        get() = string("notification_mode", "minimized") ?: "minimized"
        set(v) = putString("notification_mode", v)

    var notificationAutoHideSeconds: Int
        get() = int("notification_auto_hide_duration", 5)
        set(v) = putInt("notification_auto_hide_duration", v)

    var notificationApps: Set<String>
        get() = stringSet("notification_enabled_apps", emptySet()) ?: emptySet()
        set(v) = putStringSet("notification_enabled_apps", v)

    /** Unconfigured (key absent) = ALL apps allowed; configured (even
     *  empty) = exactly that set. Never seed an enumerated list: apps
     *  installed later must be allowed in the unconfigured state. */
    val notificationAppsConfigured: Boolean
        get() = containsKey("notification_enabled_apps")

    fun notificationAppAllowed(pkg: String): Boolean =
        NotificationGate.appAllowed(
            notificationAppsConfigured, notificationApps, pkg
        )

    var progressSelectedOnly: Boolean
        get() = bool("progress_selected_only", false)
        set(v) = putBool("progress_selected_only", v)

    var progressFilterPackages: Set<String>
        get() = stringSet("progress_filter_packages", emptySet()) ?: emptySet()
        set(v) = putStringSet("progress_filter_packages", v)

    var singleTapEnabled: Boolean
        get() = bool("single_tap_enabled", false)
        set(v) = putBool("single_tap_enabled", v)

    var singleTapAction: String
        get() = string("single_tap_action", "screenshot") ?: "screenshot"
        set(v) = putString("single_tap_action", v)

    var longPressEnabled: Boolean
        get() = bool("long_press_enabled", false)
        set(v) = putBool("long_press_enabled", v)

    var longPressAction: String
        get() = string("long_press_action", "screenshot") ?: "screenshot"
        set(v) = putString("long_press_action", v)

    var launchAppPackage: String
        get() = string("launch_app_package", "") ?: ""
        set(v) = putString("launch_app_package", v)

    var hapticEnabled: Boolean
        get() = bool("shortcut_haptic_enabled", true)
        set(v) = putBool("shortcut_haptic_enabled", v)

    var hapticPattern: String
        get() = string("shortcut_haptic_pattern", "one") ?: "one"
        set(v) = putString("shortcut_haptic_pattern", v)

    var swipeToStop: Boolean
        get() = bool("swipe_to_stop_activity", false)
        set(v) = putBool("swipe_to_stop_activity", v)

    var selectedWidgetId: Int
        get() = int("selected_widget_id", 0)
        set(v) = putInt("selected_widget_id", v)

    var flashlightBrightness: Float
        get() = float("flashlight_brightness", 1f)
        set(v) = putFloat("flashlight_brightness", v)

    /** Stored torch strength level (v4.2.1); 0 = unset, migrate from
     *  the legacy brightness fraction once the camera max is known. */
    var flashlightLevel: Int
        get() = int("flashlight_level", 0)
        set(v) = putInt("flashlight_level", v)

    // ---- Torch route ladder cache (v4.2.2) ----
    var torchRoute: String
        get() = string("torch_route", "UNPROBED") ?: "UNPROBED"
        set(v) = putString("torch_route", v)
    var torchVerifiedN: Int
        get() = int("torch_verified_n", 0)
        set(v) = putInt("torch_verified_n", v)
    var torchRouteVersion: Int
        get() = int("torch_route_version", 0)
        set(v) = putInt("torch_route_version", v)
    var flashlightLevelExplicit: Boolean
        get() = bool("flashlight_level_explicit", false)
        set(v) = putBool("flashlight_level_explicit", v)

    /** Most recent generic-notification sender packages (guided
     *  Banner-off fallback + lazy channel downgrade scope). */
    var recentNotifPkgs: List<String>
        get() = (string("recent_notif_pkgs", "") ?: "")
            .split(",").filter { it.isNotBlank() }
        set(v) = putString(
            "recent_notif_pkgs", v.distinct().take(12).joinToString(",")
        )
    fun noteRecentNotifPkg(pkg: String) {
        if (pkg.isBlank()) return
        recentNotifPkgs = listOf(pkg) + recentNotifPkgs.filter { it != pkg }
    }

    fun capsuleEventEnabled(key: String): Boolean = bool("${key}_enabled", true)
    fun setCapsuleEventEnabled(key: String, v: Boolean) =
        putBool("${key}_enabled", v)

    var bluetoothExcludedAddresses: Set<String>
        get() = stringSet("bluetooth_excluded_device_addresses", emptySet()) ?: emptySet()
        set(v) = putStringSet("bluetooth_excluded_device_addresses", v)

    var bluetoothExcludedNames: Set<String>
        get() = stringSet("bluetooth_excluded_device_names", emptySet()) ?: emptySet()
        set(v) = putStringSet("bluetooth_excluded_device_names", v)

    /** Per-device Bluetooth type override (address -> BtKind
     *  name). Internal key only; never displayed or logged. */
    fun btTypeOverride(address: String): BtKind? {
        val stored = string("bt_type_overrides", "") ?: ""
        return stored.split(";").firstNotNullOfOrNull { entry ->
            val parts = entry.split("=", limit = 2)
            if (parts.size == 2 && parts[0] == address) {
                BtKind.entries.firstOrNull { it.name == parts[1] }
            } else null
        }
    }

    fun setBtTypeOverride(address: String, kind: BtKind?) {
        val kept = (string("bt_type_overrides", "") ?: "")
            .split(";").filter {
                it.isNotBlank() && !it.startsWith("$address=")
            }.toMutableList()
        if (kind != null) kept.add("$address=${kind.name}")
        putString("bt_type_overrides", kept.joinToString(";"))
    }

    var hideBtNames: Boolean
        get() = bool("hide_bt_names", false)
        set(v) = putBool("hide_bt_names", v)

    // ---- Calibration profiles ----
    /** Pure deltas from the baked-in base geometry (v4.1 model). */
    data class Calibration(
        val enabled: Boolean = true,
        val alignment: String = "centre",
        val horizontal: Float = 0f,
        val vertical: Float = 0f,
        val width: Float = 0f,
        val height: Float = 0f,
        val expandedBelowStatus: Boolean = true
    )

    fun calibration(profile: String): Calibration = Calibration(
        enabled = bool("calibration_${profile}_enabled", true),
        alignment = string("calibration_${profile}_alignment", "centre") ?: "centre",
        horizontal = float("calibration_${profile}_horizontal", 0f),
        vertical = float("calibration_${profile}_vertical", 0f),
        width = float("calibration_${profile}_width", 0f),
        height = float("calibration_${profile}_height", 0f),
        expandedBelowStatus = bool("calibration_${profile}_expanded_below_status", true)
    )

    fun saveCalibration(profile: String, c: Calibration) {
        writeMerged(
            mapOf(
                "calibration_${profile}_enabled" to c.enabled,
                "calibration_${profile}_alignment" to c.alignment,
                "calibration_${profile}_horizontal" to c.horizontal,
                "calibration_${profile}_vertical" to c.vertical,
                "calibration_${profile}_width" to c.width,
                "calibration_${profile}_height" to c.height,
                "calibration_${profile}_expanded_below_status" to
                    c.expandedBelowStatus
            )
        )
    }

    val DEFAULT_ORDER = listOf(
        "media", "gravl", "message_alerts", "navigation", "flashlight", "clock",
        "screen_recording", "charging", "sports_score", "voice_recorder", "progress_indication",
        "volume", "widget"
    )

    /** Integration display rows: key to display name. */
    val INTEGRATIONS = listOf(
        "media" to "Music",
        "gravl" to "Gravl",
        "message_alerts" to "Message alerts",
        "navigation" to "Directions",
        "flashlight" to "Torch",
        "clock" to "Timer & stopwatch",
        "screen_recording" to "Screen recording",
        "charging" to "Charging",
        "sports_score" to "Live score",
        "voice_recorder" to "Voice recorder",
        "progress_indication" to "Downloads & progress",
        "volume" to "Volume",
        "widget" to "Widget"
    )
}


/**
 * Pure merge for single-writer-safe prefs writes: the latest disk
 * snapshot is the base and only the writer's own keys are applied
 * on top. A stale writer's cache is never an input, so it cannot
 * revert keys another process changed or deleted. Unit-tested
 * with two simulated stale writers.
 */
object PrefsMerge {
    fun merge(
        disk: Map<String, Any?>,
        writes: Map<String, Any?>,
        removals: Set<String> = emptySet()
    ): Map<String, Any?> {
        val out = LinkedHashMap<String, Any?>(disk)
        for ((k, v) in writes) {
            if (v == null) out.remove(k) else out[k] = v
        }
        for (k in removals) out.remove(k)
        return out
    }
}

/**
 * Parser for the SharedPreferences XML format, used by the core
 * reload override. Hand-rolled (no android.util.Xml) so it is
 * unit-testable on the JVM and tolerant of a torn/partial read:
 * malformed entries are skipped, never thrown. Values are the
 * app's own preferences only; nothing here is logged.
 */
object PrefsXmlParser {
    private val entryRegex = Regex(
        """<(boolean|int|long|float|string|set)\s+name="([^"]*)"""" +
            """(?:\s+value="([^"]*)")?\s*(/>|>(.*?)</\1>)""",
        RegexOption.DOT_MATCHES_ALL
    )
    private val setItemRegex = Regex(
        "<string>(.*?)</string>", RegexOption.DOT_MATCHES_ALL
    )

    fun parse(text: String): Map<String, Any?> {
        val out = mutableMapOf<String, Any?>()
        for (m in entryRegex.findAll(text)) {
            val type = m.groupValues[1]
            val name = decodeEntities(m.groupValues[2])
            if (name.isEmpty()) continue
            val value = m.groupValues[3]
            val body = m.groupValues[5]
            try {
                when (type) {
                    "boolean" -> out[name] = value.toBooleanStrictOrNull()
                        ?: continue
                    "int" -> out[name] = value.toIntOrNull() ?: continue
                    "long" -> out[name] = value.toLongOrNull() ?: continue
                    "float" -> out[name] = value.toFloatOrNull() ?: continue
                    "string" -> out[name] = decodeEntities(unwrapCdata(body))
                    "set" -> out[name] = setItemRegex.findAll(body)
                        .map { decodeEntities(unwrapCdata(it.groupValues[1])) }
                        .toSet()
                }
            } catch (t: Throwable) {
                // Skip the malformed entry; keep the rest.
            }
        }
        return out
    }

    private fun unwrapCdata(s: String): String {
        val trimmed = s.trim()
        return if (trimmed.startsWith("<![CDATA[") &&
            trimmed.endsWith("]]>")
        ) {
            trimmed.removePrefix("<![CDATA[").removeSuffix("]]>")
        } else s
    }

    internal fun decodeEntities(s: String): String {
        if ('&' !in s) return s
        var out = Regex("&#x([0-9a-fA-F]+);").replace(s) {
            it.groupValues[1].toIntOrNull(16)?.toChar()?.toString() ?: ""
        }
        out = Regex("&#(\\d+);").replace(out) {
            it.groupValues[1].toIntOrNull()?.toChar()?.toString() ?: ""
        }
        return out
            .replace("&quot;", "\"")
            .replace("&apos;", "'")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&amp;", "&")
    }
}

/** Map-backed SharedPreferences used only until real init lands. */
internal class InMemorySharedPreferences : SharedPreferences {
    private val map = mutableMapOf<String, Any?>()
    override fun getAll(): MutableMap<String, *> =
        synchronized(map) { HashMap(map) }
    override fun getString(key: String, defValue: String?): String? =
        map[key] as? String ?: defValue
    @Suppress("UNCHECKED_CAST")
    override fun getStringSet(
        key: String, defValues: MutableSet<String>?
    ): MutableSet<String>? =
        (map[key] as? Set<String>)?.toMutableSet() ?: defValues
    override fun getInt(key: String, defValue: Int): Int =
        map[key] as? Int ?: defValue
    override fun getLong(key: String, defValue: Long): Long =
        map[key] as? Long ?: defValue
    override fun getFloat(key: String, defValue: Float): Float =
        map[key] as? Float ?: defValue
    override fun getBoolean(key: String, defValue: Boolean): Boolean =
        map[key] as? Boolean ?: defValue
    override fun contains(key: String): Boolean = map.containsKey(key)
    override fun edit(): SharedPreferences.Editor = Editor()
    override fun registerOnSharedPreferenceChangeListener(
        listener: SharedPreferences.OnSharedPreferenceChangeListener?
    ) { }
    override fun unregisterOnSharedPreferenceChangeListener(
        listener: SharedPreferences.OnSharedPreferenceChangeListener?
    ) { }

    private inner class Editor : SharedPreferences.Editor {
        private val pending = mutableMapOf<String, Any?>()
        private var clearAll = false
        override fun putString(k: String, v: String?) = apply { pending[k] = v }
        override fun putStringSet(k: String, v: MutableSet<String>?) =
            apply { pending[k] = v?.toSet() }
        override fun putInt(k: String, v: Int) = apply { pending[k] = v }
        override fun putLong(k: String, v: Long) = apply { pending[k] = v }
        override fun putFloat(k: String, v: Float) = apply { pending[k] = v }
        override fun putBoolean(k: String, v: Boolean) =
            apply { pending[k] = v }
        override fun remove(k: String) = apply { pending[k] = null }
        override fun clear() = apply { clearAll = true }
        override fun commit(): Boolean { applyChanges(); return true }
        override fun apply() { applyChanges() }
        private fun applyChanges() {
            synchronized(map) {
                if (clearAll) map.clear()
                for ((k, v) in pending) {
                    if (v == null) map.remove(k) else map[k] = v
                }
            }
        }
    }
}

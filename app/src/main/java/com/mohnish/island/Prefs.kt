package com.mohnish.island

import android.content.Context
import android.content.SharedPreferences

/** All preferences, keys/defaults transcribed from the feature spec. */
object Prefs {
    @Volatile private var spRef: SharedPreferences? = null

    // Null-safe: before init (or if init failed under LaunchGuard)
    // every read returns its default and writes land in memory,
    // instead of UninitializedPropertyAccessException crash-looping
    // a listener/a11y bind. init() swaps in the real store.
    private val fallback = InMemorySharedPreferences()

    // Every access goes through SafeSharedPreferences: typed
    // getters can never ClassCastException on a wrong-type
    // stored value and editor apply/commit can never throw
    // into a caller (v446). Cached per underlying store so
    // hot-path reads allocate nothing.
    @Volatile private var wrappedFor: SharedPreferences? = null
    @Volatile private var wrapped: SharedPreferences? = null
    private val sp: SharedPreferences
        get() {
            val base = spRef ?: fallback
            val hit = wrapped
            if (hit != null && wrappedFor === base) return hit
            val made = SafeSharedPreferences(base)
            wrappedFor = base
            wrapped = made
            return made
        }

    fun init(context: Context) {
        if (spRef != null) return
        synchronized(this) {
            if (spRef != null) return
            try {
                val real = context.applicationContext
                    .getSharedPreferences(
                        "expressive_island_preferences",
                        Context.MODE_PRIVATE
                    )
                // Writes made against the in-memory fallback
                // before init landed are newer than disk; carry
                // them over instead of silently reverting them
                // (QA v4.2.10).
                val pending = fallback.all
                if (pending.isNotEmpty()) {
                    val editor = real.edit()
                    for ((k, v) in pending) when (v) {
                        is Boolean -> editor.putBoolean(k, v)
                        is Int -> editor.putInt(k, v)
                        is Long -> editor.putLong(k, v)
                        is Float -> editor.putFloat(k, v)
                        is String -> editor.putString(k, v)
                        is Set<*> -> editor.putStringSet(
                            k, v.filterIsInstance<String>().toSet()
                        )
                    }
                    editor.apply()
                }
                spRef = real
                migrateCalibration()
                migrateThemeMode()
                migratePaymentDefaultOff()
                migrateLongPressToolbox()
                migrateDecideNamesBlank()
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
        val e = sp.edit()
        for (profile in listOf("portrait", "landscape", "unfolded_portrait", "unfolded_landscape")) {
            e.remove("calibration_${profile}_enabled")
                .remove("calibration_${profile}_alignment")
                .remove("calibration_${profile}_horizontal")
                .remove("calibration_${profile}_vertical")
                .remove("calibration_${profile}_width")
                .remove("calibration_${profile}_height")
                .remove("calibration_${profile}_expanded_below_status")
        }
        e.putInt("calibration_version", 2).apply()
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
        sp.edit()
            .putString(
                "theme_mode",
                SettingsThemeLogic.migratedMode(
                    str("theme_mode", "System"),
                    version
                )
            )
            .putInt("theme_mode_migration_v4211", 1)
            .apply()
    }

    // ---- ColorOS keep-alive checklist (user-confirmed where no API) ----
    fun keepAliveConfirmed(key: String): Boolean =
        bool("keepalive_$key", false)
    fun setKeepAliveConfirmed(key: String, v: Boolean) =
        sp.edit().putBoolean("keepalive_$key", v).apply()

    val raw: SharedPreferences get() = sp

    // Type-safe reads (v446, all getters): a legacy/restored
    // wrong-type value returns the default, never
    // ClassCastException on a 1s poller, before
    // startForeground, or during first composition.
    // Numbers coerce across Int/Long/Float so a stored
    // setting survives a type change instead of resetting.
    private fun bool(key: String, def: Boolean): Boolean = try {
        sp.all[key] as? Boolean ?: def
    } catch (t: Throwable) { def }
    private fun str(key: String, def: String): String = try {
        sp.all[key] as? String ?: def
    } catch (t: Throwable) { def }
    private fun strOrNull(key: String): String? = try {
        sp.all[key] as? String
    } catch (t: Throwable) { null }
    private fun int(key: String, def: Int): Int = try {
        (sp.all[key] as? Number)?.toInt() ?: def
    } catch (t: Throwable) { def }
    private fun long(key: String, def: Long): Long = try {
        (sp.all[key] as? Number)?.toLong() ?: def
    } catch (t: Throwable) { def }
    private fun float(key: String, def: Float): Float = try {
        (sp.all[key] as? Number)?.toFloat() ?: def
    } catch (t: Throwable) { def }
    private fun stringSet(key: String): Set<String> = try {
        (sp.all[key] as? Set<*>)
            ?.filterIsInstance<String>()?.toSet()
            ?: emptySet()
    } catch (t: Throwable) { emptySet() }

    /** Crash-loop safe mode: set by the uncaught handler,
     *  cleared only from the safe-mode screen. Read fails
     *  CLOSED (unreadable prefs = safe) and the write is a
     *  synchronous commit(): apply() raced the handler's
     *  killProcess and could lose the flag, re-entering the
     *  exact crash loop safe mode exists to break (v446). */
    var safeMode: Boolean
        get() = try {
            sp.all["safe_mode_v445"] as? Boolean ?: false
        } catch (t: Throwable) { true }
        set(v) {
            try {
                sp.edit().putBoolean("safe_mode_v445", v).commit()
            } catch (t: Throwable) { }
        }

    // ---- Launch-marker loop breaker (v446) ----
    // Application records each process launch (commit) before
    // any anchor runs. A second launch within 60s of the
    // previous marker means the last process died young
    // (crash the handler never saw: native, ANR kill,
    // pre-handler) — enter safe mode. A healthy process
    // clears the marker after 10s (IslandApplication), and
    // "Try again" clears safe + marker together. Marker keys
    // are not in the backup allowlist; settings untouched.
    private const val KEY_LAUNCH_AT = "launch_marker_at_ms"
    private const val KEY_LAUNCH_COUNT = "launch_marker_count"

    /** Record this launch; returns true if safe mode was
     *  entered (2nd launch inside the window). */
    fun recordLaunchAttempt(nowMs: Long): Boolean {
        return try {
            val decision = LaunchLoopLogic.evaluate(
                prevAtMs = long(KEY_LAUNCH_AT, 0L),
                prevCount = int(KEY_LAUNCH_COUNT, 0),
                nowMs = nowMs
            )
            val editor = sp.edit()
                .putLong(KEY_LAUNCH_AT, nowMs)
                .putInt(KEY_LAUNCH_COUNT, decision.count)
            if (decision.enterSafe) {
                editor.putBoolean("safe_mode_v445", true)
            }
            editor.commit()
            decision.enterSafe
        } catch (t: Throwable) { false }
    }

    /** Healthy process (10s up, not safe): forget the marker
     *  so a later ordinary restart is never counted. */
    fun clearLaunchMarker() {
        try {
            sp.edit().remove(KEY_LAUNCH_AT)
                .remove(KEY_LAUNCH_COUNT).commit()
        } catch (t: Throwable) { }
    }

    /** Safe screen "Try again": clear safe + marker in one
     *  commit so the retry starts from a clean slate. */
    fun clearSafeModeAndLaunchMarker() {
        try {
            sp.edit().putBoolean("safe_mode_v445", false)
                .remove(KEY_LAUNCH_AT)
                .remove(KEY_LAUNCH_COUNT).commit()
        } catch (t: Throwable) { }
    }

    /** Crash handler's first act: safe flag + marker in ONE
     *  synchronous commit, before cancelling revival nets,
     *  logging, relaunching or delegating — nothing may
     *  race process death ahead of this write. */
    fun commitSafeModeFromCrash(
        nowMs: Long,
        error: Throwable? = null,
        threadName: String = ""
    ) {
        try {
            val decision = LaunchLoopLogic.evaluate(
                prevAtMs = long(KEY_LAUNCH_AT, 0L),
                prevCount = int(KEY_LAUNCH_COUNT, 0),
                nowMs = nowMs
            )
            val editor = sp.edit()
                .putBoolean("safe_mode_v445", true)
                .putLong(KEY_LAUNCH_AT, nowMs)
                .putInt(KEY_LAUNCH_COUNT, decision.count)
            // v447: persist structure-only crash identity in
            // the SAME commit, so the safe screen can offer
            // Copy diagnostics with the exact exception.
            // Class + our frames only, never the message
            // (messages can embed user content).
            if (error != null) {
                editor.putString(
                    "last_crash_v447",
                    CrashRecordLogic.format(
                        error, threadName, nowMs))
            }
            editor.commit()
        } catch (t: Throwable) { }
    }

    /** Last crash record for safe-screen Copy diagnostics. */
    fun lastCrashRecord(): String = str("last_crash_v447", "")

    var setupComplete: Boolean
        get() = bool("setup_complete", false)
        set(v) = sp.edit().putBoolean("setup_complete", v).apply()

    var masterEnabled: Boolean
        get() = bool("master_enabled", true)
        set(v) = sp.edit().putBoolean("master_enabled", v).apply()

    fun integrationEnabled(key: String): Boolean = bool("${key}_enabled", true)

    /** Message alerts used to share the "gravl" key (that key is
     *  now the Gravl rest timer). Until the owner touches the new
     *  Message alerts switch, respect their old Gravl toggle so an
     *  upgrade never silently re-enables message cards. */
    fun messageAlertsEnabled(): Boolean =
        if (sp.contains("message_alerts_enabled")) {
            bool("message_alerts_enabled", true)
        } else {
            bool("gravl_enabled", true)
        }

    /** A nav candidate was seen while Directions was off (v4.2.5):
     *  surfaced in Live activities so the off switch is never a
     *  silent cliff. */
    var navSeenWhileOff: Boolean
        get() = bool("nav_seen_while_off", false)
        set(v) = sp.edit().putBoolean("nav_seen_while_off", v).apply()
    fun setIntegrationEnabled(key: String, v: Boolean) =
        sp.edit().putBoolean("${key}_enabled", v).apply()

    // v4.2.26 (opt Fix 5 stage 1): parsed card order cached; the
    // getter used to split/merge the preference string on every
    // priorityIndex call (several times per morph frame).
    @Volatile private var cardOrderCache: List<String>? = null
    @Volatile private var cardOrderCacheRaw: String? = null

    /** Priority order of integration keys. */
    var cardOrder: List<String>
        get() {
            val stored = strOrNull("card_order")
            val cached = cardOrderCache
            if (cached != null && stored == cardOrderCacheRaw) {
                return cached
            }
            val parsed = stored?.split(",")?.filter { it.isNotBlank() } ?: emptyList()
            val defaults = DEFAULT_ORDER
            val merged = CardOrderLogic.merged(parsed, defaults)
            cardOrderCache = merged
            cardOrderCacheRaw = stored
            return merged
        }
        set(v) {
            cardOrderCache = null
            cardOrderCacheRaw = null
            sp.edit().putString("card_order", v.joinToString(",")).apply()
        }

    /** OTP glimpse mode: "Expanded" (default) or "Compact". */
    var otpMode: String
        get() = str("otp_mode", "Expanded")
        set(v) = sp.edit().putString("otp_mode", v).apply()

    /** OTP glimpse on/off (Live activities "otp" row, default on). */
    var otpEnabled: Boolean
        get() = bool("otp_enabled", true)
        set(v) = sp.edit().putBoolean("otp_enabled", v).apply()

    /** Optional SMS OTP route (v4.2.27, default OFF): reads SMS
     *  bodies via RECEIVE_SMS only when the owner enables it. */
    var smsOtpEnabled: Boolean
        get() = bool("sms_otp_enabled", false)
        set(v) = sp.edit().putBoolean("sms_otp_enabled", v).apply()

    /**
     * Payment success celebration (v4.2.30: DEFAULT OFF,
     * owner order). The setter records an explicit choice;
     * migration keeps an explicit legacy toggle and turns
     * everyone who only ever had the old default-on to off.
     */
    var paymentEnabled: Boolean
        get() = bool("payment_enabled", false)
        set(v) = sp.edit()
            .putBoolean("payment_enabled", v)
            .putBoolean("payment_enabled_explicit", true)
            .apply()

    private fun migratePaymentDefaultOff() {
        if (int("payment_default_off_migration_v442", 0) >= 1) {
            return
        }
        val value = PaymentPrefLogic.migratedValue(
            hasStored = sp.contains("payment_enabled"),
            stored = bool("payment_enabled", false),
            explicitSet = bool("payment_enabled_explicit", false)
        )
        sp.edit()
            .putBoolean("payment_enabled", value)
            .putInt("payment_default_off_migration_v442", 1)
            .apply()
    }

    /**
     * v4.2.32: Toolbox is a long-press action, not a separate
     * toggle. Fold toolbox_enabled into long_press_* once
     * (see LongPressLogic.migrate) and delete the old key so
     * the two can never disagree again.
     */
    private fun migrateLongPressToolbox() {
        if (int("long_press_toolbox_migration_v444", 0) >= 1) {
            return
        }
        val migrated = LongPressLogic.migrate(
            hasEnabled = sp.contains("long_press_enabled"),
            enabled = bool("long_press_enabled", false),
            storedAction = if (sp.contains("long_press_action")) {
                strOrNull("long_press_action")
            } else null,
            hasToolboxEnabled = sp.contains("toolbox_enabled"),
            toolboxEnabled = bool("toolbox_enabled", true)
        )
        sp.edit()
            .putBoolean("long_press_enabled", migrated.enabled)
            .putString("long_press_action", migrated.action)
            .remove("toolbox_enabled")
            .putInt("long_press_toolbox_migration_v444", 1)
            .apply()
    }

    /** Animation preset: Smooth (default) / Snappy / Bouncy. */
    var animationPreset: String
        get() = str("animation_preset", "Smooth")
        set(v) = sp.edit().putString("animation_preset", v).apply()

    var themeMode: String
        get() = str("theme_mode", "System")
        set(v) = sp.edit().putString("theme_mode", v).apply()

    var pureBlack: Boolean
        get() = bool("pure_black", false)
        set(v) = sp.edit().putBoolean("pure_black", v).apply()

    /** Pure black island (v4.2.22, user request): island/cards
     *  fully black, no grey outline. Separate from settings
     *  pure black theme. Default off = current look. */
    var pureBlackIsland: Boolean
        get() = bool("pure_black_island", false)
        set(v) = sp.edit().putBoolean("pure_black_island", v).apply()

    /** Alert colours (v4.2.62): All choice key, null = unset.
     *  Stored values are AlertColourChoice keys. */
    var alertColourAll: String?
        get() = strOrNull(AlertColours.ALL_KEY)
        set(v) {
            val e = sp.edit()
            if (v == null) e.remove(AlertColours.ALL_KEY)
            else e.putString(AlertColours.ALL_KEY, v)
            e.apply()
        }

    /** Per-group alert colour; null = Same as All. */
    fun alertColourGroup(group: AlertGroup): String? =
        strOrNull(AlertColours.groupKey(group))

    fun setAlertColourGroup(group: AlertGroup, v: String?) {
        val e = sp.edit()
        if (v == null) e.remove(AlertColours.groupKey(group))
        else e.putString(AlertColours.groupKey(group), v)
        e.apply()
    }

    /** Telegram join popup shown once (v4.2.22). */
    /** Four-finger hold summon (v4.2.42, owner idea):
     *  glow then Toolbox. Needs Shizuku touch watcher.
     *  Default OFF (v4.2.43): watcher unproven on ColorOS,
     *  opt-in only until it works on the owner phone. */
    var fourFingerSummon: Boolean
        get() = bool("four_finger_summon", false)
        set(v) = sp.edit().putBoolean("four_finger_summon", v).apply()

    /** Promoted Live Update mirror (v4.2.42, opt-in):
     *  post our own Android 16 Live Update for downloads /
     *  timers so lock screen + status chip show it too. */
    var liveUpdateMirror: Boolean
        get() = bool("live_update_mirror", false)
        set(v) = sp.edit().putBoolean("live_update_mirror", v).apply()

    /** Share-to-island shelf (v4.2.42): ACTION_SEND target
     *  saving to Storage (+ pin for text/links). */
    /** Always on (v4.2.78 minimalist audit): toggle
     *  removed, stored value ignored/migrated. */
    var shareShelf: Boolean
        get() = true
        set(v) = sp.edit().putBoolean("share_shelf", v).apply()

    /** Download detail (v4.2.42): % · MB · ETA computed
     *  line on the progress card. */
    /** Always on (v4.2.78): toggle removed. */
    var downloadDetail: Boolean
        get() = true
        set(v) = sp.edit().putBoolean("download_detail", v).apply()

    // ---- v4.2.49 packed ----
    var idlePillEnabled: Boolean
        get() = bool(IdlePetPrefs.KEY_IDLE_ENABLED, true)
        set(v) = sp.edit().putBoolean(IdlePetPrefs.KEY_IDLE_ENABLED, v).apply()
    // v4.2.61 bugfix release: pet system removed from the
    // shipped build (major feature returns separately).
    // Hard-off regardless of any stored value; setter is a
    // no-op so the old stored choice survives untouched.
    var petEnabled: Boolean
        get() = false
        set(v) { /* pet removed in bugfix release */ }
    /** Living Island Pet — Piku foundation
     *  (feature/piku-pet-system). Clean system, separate
     *  from the removed pet above which stays hard-off.
     *  Default OFF; idle time+battery stays default ON. */
    var pikuPetEnabled: Boolean
        get() = bool("piku_pet_enabled", false)
        set(v) = sp.edit()
            .putBoolean("piku_pet_enabled", v).apply()
    /** Piku pill size (Pet page, v4.2.65): only two
     *  user-facing sizes exist — "Max pill"
     *  ([PetPlacement.PURE_BLACK], default) and "Mini
     *  pill" ([PetPlacement.COLLAPSED]). Migration: any
     *  legacy stored value (notch_strip / story_a /
     *  unknown) reads as Max, and the setter only ever
     *  persists Max/Mini, so legacy placements are
     *  unreachable even though the enum keeps them.
     *  Only read on pet-ON story paths, so pet OFF is
     *  identical whatever is stored. */
    var pikuPetPlacement: PetPlacement
        get() = if (str("piku_pet_placement", "") ==
                PetPlacement.COLLAPSED.key)
            PetPlacement.COLLAPSED
        else PetPlacement.PURE_BLACK
        set(v) = sp.edit().putString(
            "piku_pet_placement",
            if (v == PetPlacement.COLLAPSED) v.key
            else PetPlacement.PURE_BLACK.key).apply()
    var petKind: String
        get() = str(IdlePetPrefs.KEY_PET_KIND, "PIKU")
        set(v) = sp.edit().putString(IdlePetPrefs.KEY_PET_KIND, v).apply()
    var petBond: Int
        get() = int(IdlePetPrefs.KEY_PET_BOND, 0)
        set(v) = sp.edit().putInt(IdlePetPrefs.KEY_PET_BOND, v).apply()
    var petBondToday: Int
        get() = int(IdlePetPrefs.KEY_PET_BOND_TODAY, 0)
        set(v) = sp.edit().putInt(IdlePetPrefs.KEY_PET_BOND_TODAY, v).apply()
    var petBondDay: Long
        get() = long(IdlePetPrefs.KEY_PET_BOND_DAY, 0L)
        set(v) = sp.edit().putLong(IdlePetPrefs.KEY_PET_BOND_DAY, v).apply()
    var myQrSetupEncoded: String
        get() = str("my_qr_setup_v449", "")
        set(v) = sp.edit().putString("my_qr_setup_v449", v).apply()
    /** QR studio library (v4.2.62). Legacy my_qr_setup_v449
     *  is migrated on first load and kept untouched. */
    var qrLibraryEncoded: String
        get() = str("qr_library_v462", "")
        set(v) = sp.edit().putString("qr_library_v462", v).apply()
    /** User QR categories (v4.2.64), encoded list. */
    var qrCategoriesEncoded: String
        get() = str("qr_categories_v464", "")
        set(v) = sp.edit()
            .putString("qr_categories_v464", v).apply()
    var qrSelectedId: String
        get() = str("qr_selected_id", "")
        set(v) = sp.edit().putString("qr_selected_id", v).apply()
    var scheduledPinsEncoded: String
        get() = str("scheduled_pins_v449", "")
        set(v) = sp.edit().putString("scheduled_pins_v449", v).apply()
    var whatsNewSeenVersion: String
        get() = str("whats_new_seen_version", "")
        set(v) = sp.edit().putString("whats_new_seen_version", v).apply()
    var momentsEnabled: Boolean
        get() = bool("moments_enabled", true)
        set(v) = sp.edit().putBoolean("moments_enabled", v).apply()
    /** Always on (v4.2.78): toggle removed. */
    var carouselEnabled: Boolean
        get() = true
        set(v) = sp.edit().putBoolean("carousel_enabled", v).apply()

    // ---- v4.2.50 pet major ----
    var petName: String
        get() = str("pet_name", "")
        set(v) = sp.edit().putString("pet_name", v.take(16)).apply()
    var petColour: String
        get() = str("pet_colour", "ORIGINAL")
        set(v) = sp.edit().putString("pet_colour", v).apply()
    var petSoundEnabled: Boolean
        get() = bool("pet_sound", false)
        set(v) = sp.edit().putBoolean("pet_sound", v).apply()

    /** Gully Cricket match, one encoded string (codec in
     *  Toolbox.kt). Local only, never in settings backup. */
    var gullyCricketState: String
        get() = str("gully_cricket_state", "")
        set(v) = sp.edit()
            .putString("gully_cricket_state", v).apply()

    /** Gully lane rules defaults (v4.2.80),
     *  GullyCricketLogic.Rules.encode form. */
    var gullyRules: String
        get() = str("gully_rules", "")
        set(v) = sp.edit().putString("gully_rules", v).apply()

    /** Decide wheel names, DecisionHelperLogic.encodeNames
     *  form. Local only, never leaves the device.
     *  One-time blank migration (v4.2.79): v77 prefilled
     *  default names (Aarav etc.) and they persisted, so
     *  v78's blank default never showed on existing
     *  installs. Until the flag is set the getter reads
     *  blank (defaults can never flash), init clears the
     *  stored value once and sets the flag, and the
     *  setter sets the flag too — names the user adds
     *  after this are kept forever, never re-cleared. */
    var decideNames: String
        get() = if (bool("decide_names_blank_once_v1", false))
            str("decide_names", "") else ""
        set(v) = sp.edit()
            .putString("decide_names", v)
            .putBoolean("decide_names_blank_once_v1", true)
            .apply()

    /** Decide Teams members (v4.2.80): SEPARATE store
     *  from wheel names (decide_names). Blank by
     *  default; editing wheel names never touches this
     *  and vice versa. Same encodeNames form. */
    var decideTeamMembers: String
        get() = str("decide_team_members", "")
        set(v) = sp.edit()
            .putString("decide_team_members", v).apply()

    private fun migrateDecideNamesBlank() {
        val cleared = DecisionHelperLogic.migratedDecideNames(
            stored = str("decide_names", ""),
            alreadyMigrated =
                bool("decide_names_blank_once_v1", false)
        ) ?: return
        sp.edit()
            .putString("decide_names", cleared)
            .putBoolean("decide_names_blank_once_v1", true)
            .apply()
    }
    /** v4.2.53 default OFF. Migration: absent key = never chose
     *  -> OFF; an explicit stored choice is kept exactly. */
    var petHapticsEnabled: Boolean
        get() = PetDefaults453.hapticsEnabled(
            if (sp.contains("pet_haptics"))
                sp.getBoolean("pet_haptics", false) else null)
        set(v) = sp.edit().putBoolean("pet_haptics", v).apply()
    /** Removed v4.2.62 (owner order): real alerts never
     *  auto-expand. Hard-off like the pet flag; the stored
     *  value is preserved untouched. Settings demo previews
     *  are separate (Previews, 5s auto-close). */
    var previewLiveAlerts: Boolean
        get() = false
        set(v) { /* auto-preview removed in v4.2.62 */ }
    /** Measured current divisor (WattageLogic) + device stamp.
     *  0 = uncalibrated: watts stay hidden, never guessed. */
    var chargingCurrentDivisor: Long
        get() = long("charging_current_divisor", 0L)
        set(v) = sp.edit().putLong("charging_current_divisor", v).apply()
    var chargingDivisorDevice: String
        get() = str("charging_divisor_device", "")
        set(v) = sp.edit().putString("charging_divisor_device", v).apply()
    var petTogetherDays: Int
        get() = int("pet_together_days", 0)
        set(v) = sp.edit().putInt("pet_together_days", v).apply()
    var petLastGreetDay: Long
        get() = long("pet_last_greet_day", 0L)
        set(v) = sp.edit().putLong("pet_last_greet_day", v).apply()
    var petBirthdayDay: Long
        get() = long("pet_birthday_day", 0L)
        set(v) = sp.edit().putLong("pet_birthday_day", v).apply()
    var userBirthdayMonth: Int
        get() = int("user_birthday_month", 0)
        set(v) = sp.edit().putInt("user_birthday_month", v).apply()
    var userBirthdayDay: Int
        get() = int("user_birthday_day", 0)
        set(v) = sp.edit().putInt("user_birthday_day", v).apply()
    // Screen Sense Phase 1: default OFF, per-context toggles.
    var screenSenseEnabled: Boolean
        get() = bool("screen_sense", false)
        set(v) = sp.edit().putBoolean("screen_sense", v).apply()
    var senseDim: Boolean
        get() = bool("sense_dim", true)
        set(v) = sp.edit().putBoolean("sense_dim", v).apply()
    var sensePeek: Boolean
        get() = bool("sense_peek", true)
        set(v) = sp.edit().putBoolean("sense_peek", v).apply()
    var senseReorder: Boolean
        get() = bool("sense_reorder", true)
        set(v) = sp.edit().putBoolean("sense_reorder", v).apply()
    /** Screen Sense recognition (v4.2.66): reads the screen
     *  only when the user taps a trigger. Default OFF —
     *  first tap explains, then turns on. */
    var senseScanEnabled: Boolean
        get() = bool("sense_scan", false)
        set(v) = sp.edit().putBoolean("sense_scan", v).apply()
    var senseFallbackShown: Boolean
        get() = bool("sense_fallback_shown", false)
        set(v) = sp.edit().putBoolean("sense_fallback_shown", v).apply()
    /** Charging lock wake: default OFF, never blocks unlock. */
    var chargingLockWake: Boolean
        get() = bool("charging_lock_wake", false)
        set(v) = sp.edit().putBoolean("charging_lock_wake", v).apply()

    // ---- v4.2.77 packed (Integration B) ----
    /** Island Battery Saver: default OFF. Caps motion and
     *  drops blur/decorative animation; never hides island. */
    var islandBatterySaver: Boolean
        get() = bool(BatterySaverPolicy.PREF_KEY,
            BatterySaverPolicy.DEFAULT_ENABLED)
        set(v) = sp.edit()
            .putBoolean(BatterySaverPolicy.PREF_KEY, v).apply()
    /** Network speed in island: default OFF, opt-in only. */
    var networkSpeedEnabled: Boolean
        get() = bool(NetworkSpeedLogic.PREF_KEY,
            NetworkSpeedLogic.DEFAULT_ENABLED)
        set(v) = sp.edit()
            .putBoolean(NetworkSpeedLogic.PREF_KEY, v).apply()
    /** StandBy charging clock: default OFF. The dream
     *  component is enabled only while this is on. */
    var standbyEnabled: Boolean
        get() = bool("standby_enabled",
            StandByLogic.DEFAULT_ENABLED)
        set(v) = sp.edit().putBoolean("standby_enabled", v).apply()
    /** StandBy face, persisted (v4.2.78): swipe in the
     *  Settings preview / dream host sticks. */
    var standbyStyle: StandByClockStyle
        // v4.2.81: old faces (Aurora/Halo/Stack/Editorial)
        // were removed for the four templates; any stored
        // old name lands on Mist GT, never a crash/blank.
        get() = StandByClockStyle.entries.firstOrNull {
            it.name == str("standby_style", "")
        } ?: StandByClockStyle.MIST_GT
        set(v) = sp.edit()
            .putString("standby_style", v.name).apply()
    /** Custom StandBy photo settings (position/style/dim/
     *  crop). Automated at upload, editable on the page. */
    var standbyCustomSettings: StandByCustomSettings
        get() = StandByCustomSettings(
            position = StandByTimePosition.entries
                .firstOrNull {
                    it.name == str("standby_custom_position", "")
                } ?: StandByTimePosition.TOP,
            style = StandByTimeStyle.entries.firstOrNull {
                it.name == str("standby_custom_style", "")
            } ?: StandByTimeStyle.THIN,
            dim = float("standby_custom_dim", 0.35f),
            zoom = float("standby_custom_zoom", 1f),
            offsetX = float("standby_custom_offset_x", 0f),
            offsetY = float("standby_custom_offset_y", 0f)
        ).sanitized()
        set(v) {
            val c = v.sanitized()
            sp.edit()
                .putString(
                    "standby_custom_position", c.position.name)
                .putString("standby_custom_style", c.style.name)
                .putFloat("standby_custom_dim", c.dim)
                .putFloat("standby_custom_zoom", c.zoom)
                .putFloat("standby_custom_offset_x", c.offsetX)
                .putFloat("standby_custom_offset_y", c.offsetY)
                .apply()
        }
    /** StandBy 24-hour clock, persisted (v4.2.78). */
    /** Fallback auto-open while charging when the
     *  system dream is not configured (v4.2.78). */
    var standbyFallback: Boolean
        get() = bool("standby_fallback", true)
        set(v) = sp.edit()
            .putBoolean("standby_fallback", v).apply()
    var standbyUse24h: Boolean
        get() = bool("standby_use_24h", false)
        set(v) = sp.edit()
            .putBoolean("standby_use_24h", v).apply()
    /** StandBy schedule window: default OFF = any time.
     *  When on, dream + fallback auto-activation only run
     *  inside start-end (wraps past midnight); manual open
     *  is never gated. Minutes of day, always normalized
     *  so a crafted backup cannot store nonsense. */
    var standbyScheduleEnabled: Boolean
        get() = bool(StandByScheduleLogic.KEY_ENABLED,
            StandByScheduleLogic.DEFAULT_ENABLED)
        set(v) = sp.edit().putBoolean(
            StandByScheduleLogic.KEY_ENABLED, v).apply()
    var standbyScheduleStartMin: Int
        get() = StandByScheduleLogic.normalize(
            int(StandByScheduleLogic.KEY_START_MIN,
                StandByScheduleLogic.DEFAULT_START_MIN))
        set(v) = sp.edit().putInt(
            StandByScheduleLogic.KEY_START_MIN,
            StandByScheduleLogic.normalize(v)).apply()
    var standbyScheduleEndMin: Int
        get() = StandByScheduleLogic.normalize(
            int(StandByScheduleLogic.KEY_END_MIN,
                StandByScheduleLogic.DEFAULT_END_MIN))
        set(v) = sp.edit().putInt(
            StandByScheduleLogic.KEY_END_MIN,
            StandByScheduleLogic.normalize(v)).apply()
    /** StandBy window brightness, remembered per period
     *  (day/night separate). Null = never adjusted; the
     *  low period default applies. Stored as a negative
     *  sentinel when unset. Window override only — the
     *  system brightness setting is never written. */
    var standbyBrightnessDay: Float?
        get() = StandByBrightnessLogic.sanitizeStored(
            float(StandByBrightnessLogic.PREF_KEY_DAY, -1f))
        set(v) {
            if (v == null) sp.edit().remove(
                StandByBrightnessLogic.PREF_KEY_DAY).apply()
            else sp.edit().putFloat(
                StandByBrightnessLogic.PREF_KEY_DAY,
                StandByBrightnessLogic.clamp(v)).apply()
        }
    var standbyBrightnessNight: Float?
        get() = StandByBrightnessLogic.sanitizeStored(
            float(StandByBrightnessLogic.PREF_KEY_NIGHT, -1f))
        set(v) {
            if (v == null) sp.edit().remove(
                StandByBrightnessLogic.PREF_KEY_NIGHT).apply()
            else sp.edit().putFloat(
                StandByBrightnessLogic.PREF_KEY_NIGHT,
                StandByBrightnessLogic.clamp(v)).apply()
        }
    /** Calendar next-event pill: default OFF. Turning it on
     *  requests READ_CALENDAR; without the grant it stays
     *  inert even if this stored choice is on. */
    var calendarPillEnabled: Boolean
        get() = bool("calendar_pill_enabled",
            CalendarPillLogic.DEFAULT_ENABLED)
        set(v) = sp.edit()
            .putBoolean("calendar_pill_enabled", v).apply()
    /** Clean status bar: default OFF (system surface). */
    var cleanStatusBarEnabled: Boolean
        get() = bool("clean_status_bar_enabled",
            CleanStatusBarLogic.DEFAULT_ENABLED)
        set(v) = sp.edit()
            .putBoolean("clean_status_bar_enabled", v).apply()
    /** Completion chime (timer/Pomodoro/countdown):
     *  default ON, like a normal timer. */
    /** Always on (v4.2.78): toggle removed; timer
     *  alarm must never be silently off. */
    var completionSoundEnabled: Boolean
        get() = true
        set(v) = sp.edit()
            .putBoolean("completion_sound_enabled", v).apply()

    /** Clean status bar persistence for [CleanStatusBar].
     *  Snapshot/applied state is device state: commit() so a
     *  kill between write and save cannot stick the user,
     *  and it is deliberately absent from the backup
     *  allowlist (only enabled + slots are user settings). */
    val cleanStatusBarStore: CleanStatusBarStore
        get() = object : CleanStatusBarStore {
            override var enabled: Boolean
                get() = cleanStatusBarEnabled
                set(v) { cleanStatusBarEnabled = v }
            override var hideSlots:
                Set<CleanStatusBarLogic.Slot>
                get() {
                    val raw = str("clean_status_bar_slots", "")
                    if (raw.isBlank())
                        return CleanStatusBarLogic.DEFAULT_SLOTS
                    val parsed = raw.split(',')
                        .mapNotNull { key ->
                            CleanStatusBarLogic.Slot.entries
                                .firstOrNull { it.key == key.trim() }
                        }.toSet()
                    return parsed.ifEmpty {
                        CleanStatusBarLogic.DEFAULT_SLOTS
                    }
                }
                set(v) {
                    sp.edit().putString(
                        "clean_status_bar_slots",
                        v.joinToString(",") { it.key }
                    ).commit()
                }
            override var originalPresent: Boolean
                get() = bool(
                    "clean_status_bar_original_present", false)
                set(v) {
                    sp.edit().putBoolean(
                        "clean_status_bar_original_present", v
                    ).commit()
                }
            override var originalValue: String?
                get() = strOrNull("clean_status_bar_original")
                set(v) {
                    val e = sp.edit()
                    if (v == null)
                        e.remove("clean_status_bar_original")
                    else e.putString(
                        "clean_status_bar_original", v)
                    e.commit()
                }
            override var writtenValue: String?
                get() = strOrNull("clean_status_bar_written")
                set(v) {
                    val e = sp.edit()
                    if (v == null)
                        e.remove("clean_status_bar_written")
                    else e.putString(
                        "clean_status_bar_written", v)
                    e.commit()
                }
            override var appliedByUs: Boolean
                get() = bool("clean_status_bar_applied", false)
                set(v) {
                    sp.edit().putBoolean(
                        "clean_status_bar_applied", v).commit()
                }
            override var applyAttempts: Int
                get() = int("clean_status_bar_attempts", 0)
                set(v) {
                    sp.edit().putInt(
                        "clean_status_bar_attempts", v).commit()
                }
            override var readbackMatched: Boolean?
                get() = when (int(
                    "clean_status_bar_readback", -1)) {
                    1 -> true
                    0 -> false
                    else -> null
                }
                set(v) {
                    sp.edit().putInt(
                        "clean_status_bar_readback",
                        when (v) {
                            true -> 1
                            false -> 0
                            null -> -1
                        }
                    ).commit()
                }
        }

    var telegramPopupShown: Boolean
        get() = bool("telegram_popup_shown", false)
        set(v) = sp.edit().putBoolean("telegram_popup_shown", v).apply()

    var showOnLockScreen: Boolean
        get() = bool("show_on_lock_screen", false)
        set(v) = sp.edit().putBoolean("show_on_lock_screen", v).apply()

    // v4.2.19: paused media never auto-hides (locked rule); the old
    // media_inactive_pill_duration_seconds setting is retired.

    /** Shizuku protection last VERIFIED by readback (v4.2.19).
     *  Persisted so reopening Setup shows Protected without a
     *  re-tap; re-measured on screen entry, never assumed. */
    // v4.2.41 a11y fast-unbind circuit breaker (wall ms list).
    var a11yFastUnbinds: String
        get() = str("a11y_fast_unbinds", "")
        set(v) = sp.edit().putString("a11y_fast_unbinds", v).apply()
    var a11yGuidanceAtMs: Long
        get() = long("a11y_guidance_at_ms", 0L)
        set(v) = sp.edit().putLong("a11y_guidance_at_ms", v).apply()
    var a11yLastBoundMs: Long
        get() = long("a11y_last_bound_ms", -1L)
        set(v) = sp.edit().putLong("a11y_last_bound_ms", v).apply()

    var shizukuProtectedVerified: Boolean
        get() = bool("shizuku_protected_verified", false)
        set(v) = sp.edit().putBoolean("shizuku_protected_verified", v).apply()

    var shizukuProtectedAtMs: Long
        get() = long("shizuku_protected_at_ms", 0L)
        set(v) = sp.edit().putLong("shizuku_protected_at_ms", v).apply()

    /** Revival stamp: wall ms of last onTaskRemoved, committed
     *  synchronously so it survives the kill it precedes. */
    var revivalStampMs: Long
        get() = long("revival_task_removed_ms", 0L)
        set(v) {
            sp.edit().putLong("revival_task_removed_ms", v).commit()
        }

    /** Capsule display time chips: 2/5/10/20/30. */
    var capsuleDurationSeconds: Int
        get() = int("capsule_event_duration", 2)
        set(v) = sp.edit().putInt("capsule_event_duration", v).apply()

    var burnInEnabled: Boolean
        get() = bool("adaptive_burn_in_enabled", true)
        set(v) = sp.edit().putBoolean("adaptive_burn_in_enabled", v).apply()

    var burnInLevel: String
        get() = str("adaptive_burn_in_level", "Balanced")
        set(v) = sp.edit().putString("adaptive_burn_in_level", v).apply()

    // v4.2.1 owner order: ON unless explicitly turned off. contains()
    // distinguishes never-chosen (absent -> ON/all apps) from an
    // explicit stored choice, which is respected exactly on upgrade.
    var notificationsEnabled: Boolean
        get() = bool("notifications_enabled", true)
        set(v) = sp.edit().putBoolean("notifications_enabled", v).apply()

    val notificationsEnabledSet: Boolean get() = sp.contains("notifications_enabled")

    /** Hide phone banners: desired ON when never set; explicit OFF respected. */
    var blockAndroidBanner: Boolean
        get() = bool("block_android_banner", true)
        set(v) = sp.edit().putBoolean("block_android_banner", v).apply()

    val blockAndroidBannerSet: Boolean get() = sp.contains("block_android_banner")

    var headsUpAppliedByUs: Boolean
        get() = bool("heads_up_applied_by_us", false)
        set(v) = sp.edit().putBoolean("heads_up_applied_by_us", v).apply()

    var headsUpOriginalPresent: Boolean
        get() = bool("heads_up_original_present", false)
        set(v) = sp.edit().putBoolean("heads_up_original_present", v).apply()

    var headsUpOriginalValue: Int
        get() = int("heads_up_original_value", 1)
        set(v) = sp.edit().putInt("heads_up_original_value", v).apply()

    var notificationMode: String
        get() = str("notification_mode", "minimized")
        set(v) = sp.edit().putString("notification_mode", v).apply()

    var notificationAutoHideSeconds: Int
        get() = int("notification_auto_hide_duration", 5)
        set(v) = sp.edit().putInt("notification_auto_hide_duration", v).apply()

    var notificationApps: Set<String>
        get() = stringSet("notification_enabled_apps")
        set(v) = sp.edit().putStringSet("notification_enabled_apps", v).apply()

    /** Unconfigured (key absent) = ALL apps allowed; configured (even
     *  empty) = exactly that set. Never seed an enumerated list: apps
     *  installed later must be allowed in the unconfigured state. */
    val notificationAppsConfigured: Boolean
        get() = sp.contains("notification_enabled_apps")

    fun notificationAppAllowed(pkg: String): Boolean =
        NotificationGate.appAllowed(
            notificationAppsConfigured, notificationApps, pkg
        )

    var progressSelectedOnly: Boolean
        get() = bool("progress_selected_only", false)
        set(v) = sp.edit().putBoolean("progress_selected_only", v).apply()

    var progressFilterPackages: Set<String>
        get() = stringSet("progress_filter_packages")
        set(v) = sp.edit().putStringSet("progress_filter_packages", v).apply()

    var singleTapEnabled: Boolean
        get() = bool("single_tap_enabled", false)
        set(v) = sp.edit().putBoolean("single_tap_enabled", v).apply()

    var singleTapAction: String
        get() = str("single_tap_action", "screenshot")
        set(v) = sp.edit().putString("single_tap_action", v).apply()

    // Default: long-press opens Toolbox (v4.2.32). Existing
    // choices are preserved by migrateLongPressToolbox().
    var longPressEnabled: Boolean
        get() = bool("long_press_enabled", true)
        set(v) = sp.edit().putBoolean("long_press_enabled", v).apply()

    var longPressAction: String
        get() = str("long_press_action", "toolbox")
        set(v) = sp.edit().putString("long_press_action", v).apply()

    var launchAppPackage: String
        get() = str("launch_app_package", "")
        set(v) = sp.edit().putString("launch_app_package", v).apply()

    var hapticEnabled: Boolean
        get() = bool("shortcut_haptic_enabled", true)
        set(v) = sp.edit().putBoolean("shortcut_haptic_enabled", v).apply()

    var hapticPattern: String
        get() = str("shortcut_haptic_pattern", "one")
        set(v) = sp.edit().putString("shortcut_haptic_pattern", v).apply()

    var swipeToStop: Boolean
        get() = bool("swipe_to_stop_activity", false)
        set(v) = sp.edit().putBoolean("swipe_to_stop_activity", v).apply()

    var selectedWidgetId: Int
        get() = int("selected_widget_id", 0)
        set(v) = sp.edit().putInt("selected_widget_id", v).apply()

    var flashlightBrightness: Float
        get() = float("flashlight_brightness", 1f)
        set(v) = sp.edit().putFloat("flashlight_brightness", v).apply()

    /** Stored torch strength level (v4.2.1); 0 = unset, migrate from
     *  the legacy brightness fraction once the camera max is known. */
    var flashlightLevel: Int
        get() = int("flashlight_level", 0)
        set(v) = sp.edit().putInt("flashlight_level", v).apply()

    // ---- Torch route ladder cache (v4.2.2) ----
    var torchRoute: String
        get() = str("torch_route", "UNPROBED")
        set(v) = sp.edit().putString("torch_route", v).apply()
    var torchVerifiedN: Int
        get() = int("torch_verified_n", 0)
        set(v) = sp.edit().putInt("torch_verified_n", v).apply()
    var torchRouteVersion: Int
        get() = int("torch_route_version", 0)
        set(v) = sp.edit().putInt("torch_route_version", v).apply()
    /** Set only after a phone verdict proves app-identity
     *  torch levels do not visibly step (advertisedMax=1):
     *  flips the torch card to honest binary-only UI. */
    var torchLevelsProvenAbsent: Boolean
        get() = bool("torch_levels_proven_absent", false)
        set(v) = sp.edit()
            .putBoolean("torch_levels_proven_absent", v).apply()
    var flashlightLevelExplicit: Boolean
        get() = bool("flashlight_level_explicit", false)
        set(v) = sp.edit().putBoolean("flashlight_level_explicit", v).apply()

    /** Most recent generic-notification sender packages (guided
     *  Banner-off fallback + lazy channel downgrade scope). */
    var recentNotifPkgs: List<String>
        get() = (str("recent_notif_pkgs", ""))
            .split(",").filter { it.isNotBlank() }
        set(v) = sp.edit().putString(
            "recent_notif_pkgs", v.distinct().take(12).joinToString(",")
        ).apply()
    fun noteRecentNotifPkg(pkg: String) {
        if (pkg.isBlank()) return
        recentNotifPkgs = listOf(pkg) + recentNotifPkgs.filter { it != pkg }
    }

    fun capsuleEventEnabled(key: String): Boolean = bool("${key}_enabled", true)
    fun setCapsuleEventEnabled(key: String, v: Boolean) =
        sp.edit().putBoolean("${key}_enabled", v).apply()

    var bluetoothExcludedAddresses: Set<String>
        get() = stringSet("bluetooth_excluded_device_addresses")
        set(v) = sp.edit().putStringSet("bluetooth_excluded_device_addresses", v).apply()

    var bluetoothExcludedNames: Set<String>
        get() = stringSet("bluetooth_excluded_device_names")
        set(v) = sp.edit().putStringSet("bluetooth_excluded_device_names", v).apply()

    /** Per-device Bluetooth type override (address -> BtKind
     *  name). Internal key only; never displayed or logged. */
    fun btTypeOverride(address: String): BtKind? {
        val stored = str("bt_type_overrides", "")
        return stored.split(";").firstNotNullOfOrNull { entry ->
            val parts = entry.split("=", limit = 2)
            if (parts.size == 2 && parts[0] == address) {
                BtKind.entries.firstOrNull { it.name == parts[1] }
            } else null
        }
    }

    fun setBtTypeOverride(address: String, kind: BtKind?) {
        val kept = (str("bt_type_overrides", ""))
            .split(";").filter {
                it.isNotBlank() && !it.startsWith("$address=")
            }.toMutableList()
        if (kind != null) kept.add("$address=${kind.name}")
        sp.edit().putString(
            "bt_type_overrides", kept.joinToString(";")
        ).apply()
    }

    var hideBtNames: Boolean
        get() = bool("hide_bt_names", false)
        set(v) = sp.edit().putBoolean("hide_bt_names", v).apply()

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
        alignment = str("calibration_${profile}_alignment", "centre"),
        horizontal = float("calibration_${profile}_horizontal", 0f),
        vertical = float("calibration_${profile}_vertical", 0f),
        width = float("calibration_${profile}_width", 0f),
        height = float("calibration_${profile}_height", 0f),
        expandedBelowStatus = bool("calibration_${profile}_expanded_below_status", true)
    )

    fun saveCalibration(profile: String, c: Calibration) {
        sp.edit()
            .putBoolean("calibration_${profile}_enabled", c.enabled)
            .putString("calibration_${profile}_alignment", c.alignment)
            .putFloat("calibration_${profile}_horizontal", c.horizontal)
            .putFloat("calibration_${profile}_vertical", c.vertical)
            .putFloat("calibration_${profile}_width", c.width)
            .putFloat("calibration_${profile}_height", c.height)
            .putBoolean("calibration_${profile}_expanded_below_status", c.expandedBelowStatus)
            .apply()
    }


    // ---- v4.2.31 per-app rules ----
    var hiddenApps: Set<String>
        get() = stringSet("hidden_apps")
        set(v) = sp.edit().putStringSet("hidden_apps", v).apply()
    var hideInFullscreen: Boolean
        get() = bool("hide_in_fullscreen", false)
        set(v) = sp.edit().putBoolean("hide_in_fullscreen", v).apply()
    var respectDnd: Boolean
        get() = bool("respect_dnd", false)
        set(v) = sp.edit().putBoolean("respect_dnd", v).apply()
    /** Per-app tap: pkg -> "expand" (default) / "open" / "none". */
    fun appTapAction(pkg: String): String =
        str("app_tap_$pkg", "expand")
    fun setAppTapAction(pkg: String, action: String) =
        sp.edit().putString("app_tap_$pkg", action).apply()
    var cutoutPreset: String
        get() = str("cutout_preset", "")
        set(v) = sp.edit().putString("cutout_preset", v).apply()

    /** Settings backup: allowlisted export, true restore.
     *  Restore replaces every allowlisted setting (absent =
     *  back to default), never merges. Imported payment-on
     *  is forced off until the disclaimer is confirmed in
     *  settings — a file must not silently enable it. */
    fun exportBackup(): String = try {
        BackupLogic.encode(sp.all)
    } catch (t: Throwable) {
        BackupLogic.encode(emptyMap())
    }

    /** Complete backup (v4.2.64): settings + user data +
     *  app-private files (QR logos/imports, shared files).
     *  Returns text + how many files were skipped for size,
     *  so the UI never silently leaves a file behind. */
    fun exportBackupFull(
        context: android.content.Context
    ): Pair<String, Int> {
        val files = ArrayList<BackupLogic.BackupFile>()
        var skipped = 0
        var total = 0L
        val dirs = listOf(
            "qr" to java.io.File(context.filesDir, "qr"),
            // StandBy custom photo rides in the backup.
            "standby" to java.io.File(
                context.filesDir, StandByCustomPhoto.DIR),
            "shared" to java.io.File(
                context.getExternalFilesDir(null)
                    ?: context.filesDir, "shared"
            )
        )
        for ((prefix, dir) in dirs) {
            val list = try {
                dir.listFiles()?.filter { it.isFile }
                    ?.sortedBy { it.name } ?: emptyList()
            } catch (t: Throwable) { emptyList() }
            for (file in list) {
                val path = "$prefix/${file.name}"
                if (!BackupLogic.validFilePath(path) ||
                    file.length() > BackupLogic.MAX_FILE_BYTES ||
                    total + file.length() >
                        BackupLogic.MAX_FILES_TOTAL_BYTES
                ) {
                    skipped++
                    continue
                }
                try {
                    val bytes = file.readBytes()
                    total += bytes.size
                    files.add(
                        BackupLogic.BackupFile(
                            path,
                            java.util.Base64.getEncoder()
                                .encodeToString(bytes)
                        )
                    )
                } catch (t: Throwable) {
                    skipped++
                }
            }
        }
        val text = try {
            BackupLogic.encode(sp.all, files)
        } catch (t: Throwable) {
            BackupLogic.encode(emptyMap(), files)
        }
        return text to skipped
    }

    fun importBackup(
        text: String,
        context: android.content.Context? = null
    ): BackupLogic.ImportResult? {
        val decoded = BackupLogic.decodeFull(text)
            ?: return null
        val values = decoded.settings
        // Unreadable store: refuse rather than half-restore.
        try { sp.all } catch (t: Throwable) { return null }
        val e = sp.edit()
        // True restore: clear current allowlisted keys first
        // (device/session keys are untouched).
        for (k in sp.all.keys) {
            if (BackupLogic.exportable(k)) e.remove(k)
        }
        var count = 0
        var paymentNeedsConfirm = false
        for ((k, v) in values) {
            if (k == "toolbox_enabled") {
                // Legacy key (pre-v4.2.32 backup): folded into
                // long_press_* below, never stored again.
                count++
                continue
            }
            if (k == "sense_scan" && v == true) {
                // Screen reading is opt-in with the explain
                // popup; a backup file must not silently
                // enable it (same rule as payment).
                e.putBoolean(k, false)
                count++
                continue
            }
            if (k == "payment_enabled" && v == true) {
                paymentNeedsConfirm = true
                e.putBoolean(k, false)
                e.putBoolean("payment_enabled_explicit", false)
                count++
                continue
            }
            when (v) {
                is Boolean -> e.putBoolean(k, v)
                is Int -> e.putInt(k, v)
                is Long -> e.putLong(k, v)
                is Float -> e.putFloat(k, v)
                is String -> e.putString(k, v)
                is Set<*> -> e.putStringSet(
                    k, v.filterIsInstance<String>().toSet())
                else -> continue
            }
            count++
        }
        if (values.containsKey("toolbox_enabled")) {
            val migrated = LongPressLogic.migrate(
                hasEnabled = values.containsKey("long_press_enabled"),
                enabled = values["long_press_enabled"] as? Boolean
                    ?: false,
                storedAction = values["long_press_action"] as? String,
                hasToolboxEnabled = true,
                toolboxEnabled = values["toolbox_enabled"] as? Boolean
                    ?: true
            )
            e.putBoolean("long_press_enabled", migrated.enabled)
            e.putString("long_press_action", migrated.action)
        }
        e.apply()
        cardOrderCache = null; cardOrderCacheRaw = null
        var filesRestored = 0
        if (context != null) {
            for (f in decoded.files) {
                if (!BackupLogic.validFilePath(f.path)) {
                    continue
                }
                try {
                    val bytes = java.util.Base64.getDecoder()
                        .decode(f.base64)
                    if (bytes.size >
                        BackupLogic.MAX_FILE_BYTES
                    ) continue
                    val dir = when {
                        f.path.startsWith("qr/") ->
                            java.io.File(context.filesDir, "qr")
                        f.path.startsWith("standby/") ->
                            java.io.File(
                                context.filesDir,
                                StandByCustomPhoto.DIR)
                        else ->
                        java.io.File(
                            context.getExternalFilesDir(null)
                                ?: context.filesDir, "shared"
                        )
                    }
                    dir.mkdirs()
                    java.io.File(
                        dir, f.path.substringAfter('/')
                    ).writeBytes(bytes)
                    filesRestored++
                } catch (t: Throwable) { /* skip bad file */ }
            }
        }
        return BackupLogic.ImportResult(
            count, paymentNeedsConfirm, filesRestored)
    }

    // ---- v4.2.31 toolbox tools + countdown (default off) ----
    // No toolbox on/off pref: long-press action is the switch.
    /** Saved pins, newest first. Local only: deliberately
     *  absent from the backup allowlist. */
    var pinHistory: List<String>
        get() = PinHistoryLogic.decode(
            str("pin_history", ""))
        set(v) = sp.edit().putString(
            "pin_history", PinHistoryLogic.encode(v)).apply()
    /** Deleted pins (Bin), newest first. Local only:
     *  "pin_bin" is absent from the backup allowlist, so
     *  export never includes it and restore never clears
     *  or replaces it (same rule as pin_history). */
    var pinBin: List<String>
        get() = PinHistoryLogic.decode(
            str("pin_bin", ""), PinBinLogic.MAX)
        set(v) = sp.edit().putString(
            "pin_bin", PinHistoryLogic.encode(v)).apply()
    /** Notes HUD (ColorOS-style): full notes + notes Bin.
     *  Local only, deliberately absent from the backup
     *  allowlist (private notes, locked payloads). */
    var notesEncoded: String
        get() = str("notes_v1", "")
        set(v) = sp.edit().putString("notes_v1", v).apply()
    var notesBinEncoded: String
        get() = str("notes_bin_v1", "")
        set(v) = sp.edit()
            .putString("notes_bin_v1", v).apply()
    var notesSeeded: Boolean
        get() = bool("notes_seeded_v1", false)
        set(v) = sp.edit()
            .putBoolean("notes_seeded_v1", v).apply()
    /** User folders, newline-joined. Local only. */
    var notesFolders: List<String>
        get() = str("notes_folders_v1", "")
            .lines().map { it.trim() }
            .filter { it.isNotBlank() }.distinct()
            .ifEmpty { NotesLogic.DEFAULT_FOLDERS }
        set(v) = sp.edit().putString(
            "notes_folders_v1",
            v.map { it.trim() }.filter { it.isNotBlank() }
                .distinct().joinToString("\n")).apply()
    /** PIN verifier (salt:hash), never the PIN itself. */
    var notesPinVerifier: String
        get() = str("notes_pin_verifier", "")
        set(v) = sp.edit()
            .putString("notes_pin_verifier", v).apply()
    /** Notes settings: "defaultSkin|sort|showProgress". */
    var notesSettings: String
        get() = str("notes_settings_v1", "")
        set(v) = sp.edit()
            .putString("notes_settings_v1", v).apply()
    /** Deleted scans (Bin): URIs only, files stay put
     *  until "Delete forever". Local only, not backed up
     *  ("scan_bin" absent from the backup allowlist). */
    var scanBin: List<ScanBinLogic.Entry>
        get() = ScanBinLogic.decode(
            str("scan_bin", ""))
        set(v) = sp.edit().putString(
            "scan_bin", ScanBinLogic.encode(v)).apply()
    /** Explicit Storage refs. Local only, not backed up
     *  ("storage_refs" absent from the backup allowlist).
     *  Storage also derives from pins + scans, so this
     *  is additive, never required. */
    var storageRefs: List<StorageLogic.Entry>
        get() = StorageLogic.decode(
            str("storage_refs", ""))
        set(v) = sp.edit().putString(
            "storage_refs", StorageLogic.encode(v)).apply()
    /** Cached scan index behind Storage/Scans: last known
     *  raw copies + when they were scanned, so opening
     *  Storage renders instantly and refreshes in the
     *  background. Local only, not backed up ("scan_index"
     *  / "scan_index_at" absent from the backup allowlist). */
    var scanIndex: List<ScanIndexLogic.Entry>
        get() = ScanIndexLogic.decode(
            str("scan_index", ""))
        set(v) = sp.edit().putString(
            "scan_index", ScanIndexLogic.encode(v)).apply()
    var scanIndexAtMs: Long
        get() = long("scan_index_at", 0L)
        set(v) = sp.edit().putLong("scan_index_at", v).apply()
    var pomodoroPresets: List<PomodoroLogic.Preset>
        get() = PomodoroLogic.decode(
            str("pomodoro_presets", ""))
        set(v) = sp.edit().putString(
            "pomodoro_presets", PomodoroLogic.encode(v)).apply()
    /** Frequently used named timers (wheel HUD).
     *  Never set = reference defaults; removing all
     *  stays empty. */
    var frequentTimers: List<TimerLogic.Frequent>
        get() = TimerLogic.decode(
            strOrNull("frequent_timers"))
        set(v) = sp.edit().putString(
            "frequent_timers",
            TimerLogic.encode(v)).apply()
    var toolboxTools: List<String>
        get() {
            if (!sp.contains("toolbox_tools")) {
                // Fresh install: DEFAULT already contains
                // the new tiles; stamp them seen so a later
                // removal is never undone by migration.
                sp.edit().putString(
                    "toolbox_new_tiles_seen",
                    ToolboxLogic.DEFAULT_ADDED_TILES
                        .joinToString(",")).apply()
                return ToolboxLogic.DEFAULT
            }
            var list = ToolboxLogic.parse(
                str("toolbox_tools", ""))
            // v4.2.35 one-time: surface Pomodoro for
            // existing users (after Stopwatch); removing
            // it afterwards sticks.
            if (!bool("pomodoro_tile_added", false)) {
                sp.edit().putBoolean(
                    "pomodoro_tile_added", true).apply()
                if ("pomodoro" !in list && list.isNotEmpty()) {
                    val i = list.indexOf("stopwatch")
                    list = if (i >= 0) {
                        list.toMutableList().apply {
                            add(i + 1, "pomodoro")
                        }
                    } else list + "pomodoro"
                    toolboxTools = list
                }
            }
            if (!bool("countdown_tile_added", false)) {
                sp.edit().putBoolean(
                    "countdown_tile_added", true).apply()
                if ("countdown" !in list && list.isNotEmpty()) {
                    list = list + "countdown"
                    toolboxTools = list
                }
            }
            // v4.2.66 one-time: surface Screen Sense tile
            // for existing users (after QR); removing it
            // afterwards sticks.
            if (!bool("sense_scan_tile_added", false)) {
                sp.edit().putBoolean(
                    "sense_scan_tile_added", true).apply()
                if ("sense_scan" !in list && list.isNotEmpty()) {
                    val i = list.indexOf("my_qr")
                    list = if (i >= 0) {
                        list.toMutableList().apply {
                            add(i + 1, "sense_scan")
                        }
                    } else list + "sense_scan"
                    toolboxTools = list
                }
            }
            if (!bool("draw_tile_added", false)) {
                sp.edit().putBoolean(
                    "draw_tile_added", true).apply()
                if ("draw" !in list && list.isNotEmpty()) {
                    list = list + "draw"
                    toolboxTools = list
                }
            }
            // Owner rule (v4.2.78): new Toolbox features
            // default ADDED (Gully Cricket, Decide, future
            // tiles in DEFAULT_ADDED_TILES) — added once
            // to existing layouts, no duplicates, later
            // removals stick via the seen stamp.
            val seenTiles = str("toolbox_new_tiles_seen", "")
                .split(",").map { it.trim() }
                .filter { it.isNotBlank() }.toSet()
            val (migrated, newSeen) =
                ToolboxLogic.migrateNewTiles(list, seenTiles)
            if (newSeen != seenTiles) {
                sp.edit().putString(
                    "toolbox_new_tiles_seen",
                    newSeen.joinToString(",")).apply()
            }
            if (migrated != list) {
                list = migrated
                toolboxTools = list
            }
            return list
        }
        set(v) = sp.edit().putString(
            "toolbox_tools",
            v.filter { it !in ToolboxLogic.REMOVED }
                .joinToString(",")).apply()
    /** Dismissed countdown pill stays dismissed (list kept)
     *  until toolbox/list reactivate (v4.2.41, persisted). */
    var countdownDismissed: Boolean
        get() = bool("countdown_dismissed", false)
        set(v) = sp.edit().putBoolean("countdown_dismissed", v).apply()
    /** Selected countdown target ms; 0 = next upcoming. */
    var countdownSelectedAtMs: Long
        get() = long("countdown_selected_at_ms", 0L)
        set(v) = sp.edit().putLong("countdown_selected_at_ms", v).apply()
    var countdownEnabled: Boolean
        get() = bool("countdown_enabled", false)
        set(v) = sp.edit().putBoolean("countdown_enabled", v).apply()
    var countdownTitle: String
        get() = str("countdown_title", "")
        set(v) = sp.edit().putString("countdown_title", v).apply()
    var countdownAtMs: Long
        get() = long("countdown_at_ms", 0L)
        set(v) = sp.edit().putLong("countdown_at_ms", v).apply()
    /** Multiple countdowns: "title|atMs" lines. Legacy
     *  single countdown migrates in on first read. */
    var countdowns: List<Pair<String, Long>>
        get() {
            val raw = strOrNull("countdowns")
            if (raw == null) {
                return if (countdownAtMs > 0) {
                    listOf(countdownTitle.ifBlank {
                        "Countdown" } to countdownAtMs)
                } else emptyList()
            }
            return raw.lines().mapNotNull { line ->
                val i = line.lastIndexOf('|')
                if (i <= 0) null else {
                    val at = line.substring(i + 1)
                        .toLongOrNull() ?: return@mapNotNull null
                    line.substring(0, i) to at
                }
            }.sortedBy { it.second }
        }
        set(v) = sp.edit().putString(
            "countdowns",
            v.sortedBy { it.second }.joinToString("\n") {
                "${it.first.replace("|", " ")}|${it.second}"
            }).apply()

    val DEFAULT_ORDER = listOf(
        "otp", "payment", "media", "gravl", "message_alerts", "navigation",
        "live_update", "flashlight", "clock",
        "screen_recording", "charging", "sports_score", "voice_recorder", "progress_indication",
        "app_uninstalled", "volume", "widget"
    )

    /** Integration display rows: key to display name. */
    // OTP + Payment live only in Notifications (single
    // disclaimer gate); message pills follow Notifications.
    val INTEGRATIONS = listOf(
        "media" to "Music",
        "gravl" to "Rest timer",
        "navigation" to "Directions",
        // v4.2.28: was missing here, so the row showed the raw
        // internal key "live_update". Plain English now.
        "live_update" to "Delivery & rides",
        "flashlight" to "Torch",
        "clock" to "Timer & stopwatch",
        "screen_recording" to "Screen recording",
        "charging" to "Charging",
        "sports_score" to "Live score",
        "voice_recorder" to "Voice recorder",
        "progress_indication" to "Downloads & progress",
        "app_uninstalled" to "App uninstall",
        "volume" to "Volume",
        "widget" to "Home screen widget"
    )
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

/**
 * Throw-proof SharedPreferences facade (v446): typed getters
 * read via all[key] as? T (wrong type = default, numbers
 * coerce), contains never throws, and editor apply/commit
 * swallow failures so no setter can crash a caller. getAll
 * deliberately delegates raw: Prefs.safeMode must see a
 * broken store and fail closed, not read an empty map.
 */
internal class SafeSharedPreferences(
    private val base: SharedPreferences
) : SharedPreferences {
    override fun getAll(): MutableMap<String, *> = base.all
    override fun getString(key: String, defValue: String?): String? =
        try { base.all[key] as? String ?: defValue }
        catch (t: Throwable) { defValue }
    override fun getStringSet(
        key: String, defValues: MutableSet<String>?
    ): MutableSet<String>? = try {
        (base.all[key] as? Set<*>)
            ?.filterIsInstance<String>()?.toMutableSet()
            ?: defValues
    } catch (t: Throwable) { defValues }
    override fun getInt(key: String, defValue: Int): Int =
        try { (base.all[key] as? Number)?.toInt() ?: defValue }
        catch (t: Throwable) { defValue }
    override fun getLong(key: String, defValue: Long): Long =
        try { (base.all[key] as? Number)?.toLong() ?: defValue }
        catch (t: Throwable) { defValue }
    override fun getFloat(key: String, defValue: Float): Float =
        try { (base.all[key] as? Number)?.toFloat() ?: defValue }
        catch (t: Throwable) { defValue }
    override fun getBoolean(key: String, defValue: Boolean): Boolean =
        try { base.all[key] as? Boolean ?: defValue }
        catch (t: Throwable) { defValue }
    override fun contains(key: String): Boolean =
        try { base.contains(key) } catch (t: Throwable) { false }
    override fun edit(): SharedPreferences.Editor =
        SafeEditor(base.edit())
    override fun registerOnSharedPreferenceChangeListener(
        listener: SharedPreferences.OnSharedPreferenceChangeListener?
    ) {
        try {
            base.registerOnSharedPreferenceChangeListener(listener)
        } catch (t: Throwable) { }
    }
    override fun unregisterOnSharedPreferenceChangeListener(
        listener: SharedPreferences.OnSharedPreferenceChangeListener?
    ) {
        try {
            base.unregisterOnSharedPreferenceChangeListener(listener)
        } catch (t: Throwable) { }
    }

    private class SafeEditor(
        private val e: SharedPreferences.Editor
    ) : SharedPreferences.Editor {
        override fun putString(k: String, v: String?) =
            apply { try { e.putString(k, v) } catch (t: Throwable) { } }
        override fun putStringSet(k: String, v: MutableSet<String>?) =
            apply { try { e.putStringSet(k, v) } catch (t: Throwable) { } }
        override fun putInt(k: String, v: Int) =
            apply { try { e.putInt(k, v) } catch (t: Throwable) { } }
        override fun putLong(k: String, v: Long) =
            apply { try { e.putLong(k, v) } catch (t: Throwable) { } }
        override fun putFloat(k: String, v: Float) =
            apply { try { e.putFloat(k, v) } catch (t: Throwable) { } }
        override fun putBoolean(k: String, v: Boolean) =
            apply { try { e.putBoolean(k, v) } catch (t: Throwable) { } }
        override fun remove(k: String) =
            apply { try { e.remove(k) } catch (t: Throwable) { } }
        override fun clear() =
            apply { try { e.clear() } catch (t: Throwable) { } }
        override fun commit(): Boolean =
            try { e.commit() } catch (t: Throwable) { false }
        override fun apply() {
            try { e.apply() } catch (t: Throwable) { }
        }
    }
}

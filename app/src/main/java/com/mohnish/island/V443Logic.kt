package com.mohnish.island

// v4.2.31 pure logic: payment disclaimer, Maps PiP data,
// permission health, per-app rules, cutout presets, backup.

object PaymentDisclaimerLogic {
    enum class Action { SHOW_DISCLAIMER, TURN_OFF, NONE }

    /** One decision per user intent. While the disclaimer is
     *  showing, further toggle events are ignored — the old
     *  segmented control's drag detector fired repeatedly and
     *  flipped the state under the dialog. */
    fun onToggle(wantOn: Boolean, currentOn: Boolean,
                 disclaimerShowing: Boolean): Action = when {
        disclaimerShowing -> Action.NONE
        wantOn && !currentOn -> Action.SHOW_DISCLAIMER
        !wantOn && currentOn -> Action.TURN_OFF
        else -> Action.NONE
    }
}

object NavPipDataLogic {
    data class Data(
        val distanceText: String = "",
        val instruction: String = "",
        val maneuver: String = "UNKNOWN",
        val etaLine: String = "",
        val phase: String = "GUIDING"
    ) {
        val hasData: Boolean
            get() = distanceText.isNotBlank() ||
                instruction.isNotBlank() || etaLine.isNotBlank()
        val title: String
            get() = listOf(distanceText, instruction)
                .filter { it.isNotBlank() }.joinToString(" · ")
                .ifBlank { "Navigation on" }
    }

    private val distanceRe = Regex(
        """(?i)\b(\d+(?:\.\d+)?)\s*(km|m|mi|ft|metres?|meters?|kilometres?|kilometers?|miles?|feet)\b"""
    )
    private val etaRe = Regex(
        """(?i)\b(\d+)\s*(min|mins|minutes?|hr|hrs|hours?)\b"""
    )
    // Arrival clock ONLY when labelled arrive/eta — a bare clock
    // is opening hours on a place page, never an ETA.
    private val arriveRe = Regex(
        """(?i)\b(?:arrive|eta)\s*:?\s*(\d{1,2}:\d{2}\s*(?:am|pm)?)\b"""
    )
    // Browse/place-page markers: lines carrying these are never
    // navigation evidence (hours, place distance, ratings…).
    private val browseMarkers = listOf(
        "open", "closes", "closed", "opening hours", "away",
        "reviews", "rating", "★", "sponsored", "nearby",
        "save", "share", "directions", "call", "website",
        "menu", "photos", "about", "similar", "people also",
        "explore", "search here", "your location"
    )
    // A real manoeuvre line starts with a direction verb (Maps
    // phrasing), it does not merely contain one mid-sentence.
    private val instructionStartRe = Regex(
        """(?i)^(turn|head|continue|keep|merge|exit|slight|sharp|""" +
        """make a u-turn|u-turn|at the roundabout|take the|stay|""" +
        """follow|bear|go straight|proceed)\b"""
    )

    fun maneuverOf(text: String): String {
        val t = text.lowercase()
        return when {
            "you have arrived" in t ||
                "arrived at" in t -> "DESTINATION"
            "roundabout" in t -> "ROUNDABOUT"
            "u-turn" in t || "uturn" in t -> "U_TURN_LEFT"
            "sharp left" in t -> "SHARP_LEFT"
            "sharp right" in t -> "SHARP_RIGHT"
            "slight left" in t -> "SLIGHT_LEFT"
            "slight right" in t -> "SLIGHT_RIGHT"
            "keep left" in t -> "KEEP_LEFT"
            "keep right" in t -> "KEEP_RIGHT"
            "exit" in t && "left" in t -> "EXIT_LEFT"
            "exit" in t -> "EXIT_RIGHT"
            "merge" in t -> "MERGE"
            "turn left" in t || t.startsWith("left") -> "LEFT"
            "turn right" in t || t.startsWith("right") -> "RIGHT"
            "straight" in t || "continue" in t ||
                t.startsWith("head ") -> "STRAIGHT"
            else -> "UNKNOWN"
        }
    }

    /**
     * Parse real Maps nav texts (PiP / active nav screen).
     * Guards: browsing a place (hours, "2.3 km away", ratings,
     * "10 min drive") must invent NOTHING. Data is returned
     * only with navigation evidence: a manoeuvre line, an
     * explicit rerouting/arrived phrase, or a combined
     * remaining-time + remaining-distance + arrive line.
     */
    fun parse(texts: List<String>): Data {
        val clean = texts.map { it.trim() }
            .filter { it.isNotEmpty() }.distinct()
            .filter { line ->
                val l = line.lowercase()
                browseMarkers.none { it in l }
            }
        if (clean.isEmpty()) return Data()
        val joined = clean.joinToString(" · ")
        val lower = joined.lowercase()
        val rerouting = "rerouting" in lower
        val arrived = "you have arrived" in lower ||
            "arrived at your destination" in lower
        val instructionLine = clean.firstOrNull { line ->
            line.length <= 110 &&
                instructionStartRe.containsMatchIn(line)
        } ?: ""
        // Combined ETA evidence on one line (PiP bottom bar):
        // time + distance together, or time + labelled arrival.
        val etaLineRaw = clean.firstOrNull { line ->
            etaRe.containsMatchIn(line) &&
                (distanceRe.containsMatchIn(line) ||
                    arriveRe.containsMatchIn(line))
        } ?: ""
        val hasEvidence = instructionLine.isNotBlank() ||
            etaLineRaw.isNotBlank() || rerouting || arrived
        if (!hasEvidence) return Data()
        val phase = when {
            rerouting -> "REROUTING"
            arrived -> "ARRIVED"
            else -> "GUIDING"
        }
        fun distIn(s: String): String =
            distanceRe.find(s)?.value?.replace(Regex("\\s+"), " ")
                ?: ""
        var distance = distIn(instructionLine)
        if (distance.isBlank() &&
            instructionLine.isNotBlank()
        ) {
            // Short standalone distance-to-turn line, only
            // trusted beside a real manoeuvre.
            distance = clean.firstOrNull {
                it.length <= 24 && distanceRe.containsMatchIn(it) &&
                    !etaRe.containsMatchIn(it)
            }?.let { distIn(it) } ?: ""
        }
        val instruction = instructionLine
            .replace(distanceRe, "")
            .trim(' ', '·', '-', '—', ',')
            .replaceFirstChar { it.uppercase() }
        val etaParts = mutableListOf<String>()
        if (etaLineRaw.isNotBlank()) {
            etaRe.find(etaLineRaw)?.let {
                etaParts += it.value.replace(Regex("\\s+"), " ")
            }
            distanceRe.findAll(etaLineRaw)
                .map { it.value.replace(Regex("\\s+"), " ") }
                .firstOrNull { it != distance }
                ?.let { etaParts += it }
            arriveRe.find(etaLineRaw)?.let {
                val t = it.groupValues[1].trim()
                if (t.isNotBlank()) etaParts += "Arrive $t"
            }
        }
        return Data(
            distanceText = distance,
            instruction = instruction,
            // Manoeuvre ONLY from the manoeuvre line — never
            // guessed from unrelated window text.
            maneuver = if (instructionLine.isNotBlank()) {
                maneuverOf(instructionLine)
            } else if (arrived) "DESTINATION" else "UNKNOWN",
            etaLine = etaParts.distinct().joinToString(" · "),
            phase = phase
        )
    }
}

object PermissionHealthLogic {
    enum class State { OK, FIX, OFF }
    data class Item(val key: String, val title: String,
                    val state: State, val hint: String = "")

    /** Chip text: optional-off is never a false "Fix". */
    fun chipText(state: State): String = when (state) {
        State.OK -> "✓ On"
        State.FIX -> "Fix ›"
        State.OFF -> "Optional"
    }

    fun summary(items: List<Item>): String {
        val fix = items.count { it.state == State.FIX }
        return if (fix == 0) "All good"
        else "$fix to fix"
    }

    /** Restricted-settings guidance applies on Android 13+
     *  sideloads when a toggle is greyed out. */
    fun restrictedHint(sdk: Int): String =
        if (sdk >= 33) "Greyed out? App info → ⋮ → " +
            "Allow restricted settings, then come back."
        else ""
}

object PerAppGateLogic {
    /**
     * True immersive fullscreen: full-bounds window AND the
     * status bar actually hidden. Edge-to-edge apps (status
     * bar visible) never count; a game category alone never
     * counts either. [statusBarSeen] guards OEMs whose status
     * bar window we have never observed — absent then means
     * "unknown", not hidden.
     */
    fun immersive(
        fullBounds: Boolean,
        statusBarVisible: Boolean,
        statusBarSeen: Boolean
    ): Boolean = fullBounds && statusBarSeen && !statusBarVisible

    /** Hide decision for the foreground app. Own app, launcher
     *  and system UI never hide the island. A live call card
     *  is exempt from every hide rule. */
    fun hidden(
        foregroundPkg: String,
        ownPkg: String,
        hiddenApps: Set<String>,
        hideFullscreen: Boolean,
        isFullscreen: Boolean,
        isGame: Boolean,
        respectDnd: Boolean,
        dndOn: Boolean,
        hasCallCard: Boolean
    ): Boolean {
        if (hasCallCard) return false
        if (foregroundPkg.isBlank() || foregroundPkg == ownPkg ||
            foregroundPkg == "com.android.systemui" ||
            foregroundPkg == "android"
        ) return false
        if (foregroundPkg in hiddenApps) return true
        // Toggle is "Hide in fullscreen & games" (opt-in,
        // default off): a detected game hides even when it
        // is not immersive (bars visible). isFullscreen
        // already means immersive.
        if (hideFullscreen && (isFullscreen || isGame)) return true
        if (respectDnd && dndOn) return true
        return false
    }
}

object CutoutPresetLogic {
    data class Preset(
        val key: String, val label: String,
        val alignment: String, val horizontal: Float,
        val vertical: Float, val width: Float, val height: Float
    )

    val PRESETS = listOf(
        Preset("centre", "Centre camera", "centre", 0f, 0f, 0f, 0f),
        Preset("left", "Left camera", "left", 0f, 0f, 0f, 0f),
        Preset("right", "Right camera", "right", 0f, 0f, 0f, 0f),
        Preset("wide", "Wide notch", "centre", 0f, 0f, 16f, 6f),
        Preset("none", "No notch", "centre", 0f, 6f, 0f, 0f)
    )

    /** Auto-detect from the display cutout bounding rect
     *  (fractions of screen width). Null rect = no notch. */
    fun detect(
        cutoutLeftFrac: Float?, cutoutRightFrac: Float?
    ): Preset {
        if (cutoutLeftFrac == null || cutoutRightFrac == null ||
            cutoutRightFrac <= cutoutLeftFrac
        ) return PRESETS.first { it.key == "none" }
        val centre = (cutoutLeftFrac + cutoutRightFrac) / 2f
        val widthFrac = cutoutRightFrac - cutoutLeftFrac
        return when {
            centre < 0.35f -> PRESETS.first { it.key == "left" }
            centre > 0.65f -> PRESETS.first { it.key == "right" }
            widthFrac > 0.28f -> PRESETS.first { it.key == "wide" }
            else -> PRESETS.first { it.key == "centre" }
        }
    }
}

object BackupLogic {
    const val MAGIC = "mohnish-island-backup"
    // v2 (v4.2.64): complete user data — QR library +
    // categories, pins, storage metadata, presets, per-app
    // rules — plus app-private files (QR logos/imports,
    // shared-shelf files) embedded base64. v1 files still
    // restore. Device/session state (safe mode, crash
    // marker, torch route, Bluetooth addresses, widget id,
    // calibration device stamps) never leaves the phone.
    const val VERSION = 2
    const val MAX_BYTES = 33_554_432
    const val MAX_ENTRIES = 1000
    const val MAX_FILE_BYTES = 10_485_760
    const val MAX_FILES_TOTAL_BYTES = 24_000_000

    data class BackupFile(val path: String, val base64: String)

    data class Decoded(
        val settings: Map<String, Any?>,
        val files: List<BackupFile>
    )

    data class ImportResult(
        val count: Int,
        val paymentNeedsConfirm: Boolean = false,
        val filesRestored: Int = 0
    )

    // Allowlist: user settings only. Device/session state,
    // Bluetooth names/addresses, widget id, torch route cache
    // and migration stamps never leave or enter via backup.
    private val BOOL_KEYS = setOf(
        "master_enabled", "notifications_enabled",
        "block_android_banner", "progress_selected_only",
        "single_tap_enabled", "long_press_enabled",
        "shortcut_haptic_enabled", "swipe_to_stop_activity",
        "adaptive_burn_in_enabled", "pure_black",
        "pure_black_island", "show_on_lock_screen",
        "live_update_mirror", "share_shelf", "download_detail",
        "four_finger_summon",
        "otp_enabled", "sms_otp_enabled", "payment_enabled",
        "hide_bt_names", "flashlight_level_explicit",
        "hide_in_fullscreen", "respect_dnd",
        // v4.2.64 completeness: idle, moments, carousel,
        // Screen Sense, charging lock, countdown state,
        // pet choices (stored while pet is out of build),
        // toolbox tile-added stamps (layout stays exact).
        "idle_pill_enabled", "moments_enabled",
        "carousel_enabled", "screen_sense", "sense_dim",
        "sense_peek", "sense_reorder", "sense_scan",
        "sense_scan_tile_added", "charging_lock_wake",
        "countdown_dismissed", "pet_enabled", "pet_sound",
        "pet_haptics", "setup_complete",
        "telegram_popup_shown", "pomodoro_tile_added",
        "countdown_tile_added", "draw_tile_added",
        // v4.2.77: battery saver, network speed, StandBy,
        // calendar pill, clean status bar, completion sound.
        // Clean-bar snapshot/applied state is device state
        // and stays out (see Prefs.cleanStatusBarStore).
        "island_battery_saver", "network_speed_enabled",
        "standby_enabled", "standby_use_24h", "standby_fallback", "calendar_pill_enabled",
        "standby_schedule_enabled",
        "clean_status_bar_enabled", "completion_sound_enabled",
        // Legacy only: decoded from old backups and folded
        // into long_press_* on import; never stored again.
        "toolbox_enabled", "countdown_enabled",
        "calendar_enabled", "call_companion_enabled",
        "message_alerts_enabled", "gravl_enabled"
    )
    private val INT_KEYS = setOf(
        "notification_auto_hide_duration",
        "capsule_event_duration", "flashlight_level",
        "calendar_lead_hours", "user_birthday_month",
        "user_birthday_day", "pet_bond", "pet_bond_today",
        "pet_together_days",
        // StandBy schedule window (minutes of day;
        // normalized on read in Prefs).
        "standby_schedule_start_min",
        "standby_schedule_end_min"
    )
    private val LONG_KEYS = setOf(
        "countdown_at_ms", "countdown_selected_at_ms",
        "pet_bond_day", "pet_last_greet_day",
        "pet_birthday_day"
    )
    private val FLOAT_KEYS = setOf(
        "flashlight_brightness",
        // StandBy remembered brightness (day/night).
        "standby_brightness_day", "standby_brightness_night",
        "standby_custom_dim", "standby_custom_zoom",
        "standby_custom_offset_x", "standby_custom_offset_y")
    private val STRING_KEYS = setOf(
        "animation_preset", "theme_mode", "otp_mode",
        "notification_mode", "card_order", "single_tap_action",
        "long_press_action", "launch_app_package",
        "shortcut_haptic_pattern", "adaptive_burn_in_level",
        "cutout_preset", "toolbox_tools", "countdown_title",
        "frequent_timers",
        // v4.2.64 user data (big strings, own caps below).
        "qr_library_v462", "qr_categories_v464",
        "qr_selected_id", "my_qr_setup_v449",
        "scheduled_pins_v449", "pin_history", "pin_bin",
        "scan_bin", "storage_refs", "pomodoro_presets",
        "countdowns", "pet_name", "pet_kind", "pet_colour",
        "whats_new_seen_version",
        // v4.2.77: clean status bar slot choice (csv).
        "clean_status_bar_slots", "toolbox_new_tiles_seen", "standby_style",
        "standby_custom_position", "standby_custom_style",
        // Alert colours (v4.2.62): All + per-group choices.
        AlertColours.ALL_KEY
    ) + AlertGroup.entries.map {
        AlertColours.groupKey(it)
    }.toSet()
    private val SET_KEYS = setOf(
        "notification_enabled_apps", "progress_filter_packages",
        "hidden_apps"
    )
    // Integration + capsule-event toggles: "<key>_enabled".
    private val TOGGLE_BASES = setOf(
        "otp", "payment", "media", "gravl", "message_alerts",
        "navigation", "live_update", "flashlight", "clock",
        "screen_recording", "charging", "sports_score",
        "voice_recorder", "progress_indication",
        "app_uninstalled", "volume", "widget",
        "event_low_battery", "event_device_unlocked",
        "event_app_updated", "event_wifi_connected",
        "event_wifi_disconnected",
        "event_headphones_connected",
        "event_headphones_disconnected",
        "event_bluetooth_connected",
        "event_bluetooth_disconnected",
        "event_airplane_on", "event_airplane_off",
        "event_hotspot_enabled", "event_hotspot_disabled",
        "event_vpn_enabled", "event_vpn_disabled",
        "event_dnd_enabled", "event_dnd_disabled",
        "event_adaptive_brightness_enabled",
        "event_adaptive_brightness_disabled",
        "event_dark_theme_enabled", "event_dark_theme_disabled",
        "event_auto_rotate_enabled",
        "event_auto_rotate_disabled", "event_sound_profile",
        "event_usb_mounted", "event_usb_unmounted"
    )
    private val CALIB_RE = Regex(
        """calibration_(portrait|landscape|unfolded_portrait|""" +
        """unfolded_landscape)_(enabled|alignment|horizontal|""" +
        """vertical|width|height|expanded_below_status)"""
    )
    private val APP_TAP_RE = Regex(
        """app_tap_[A-Za-z][A-Za-z0-9_]*(\.[A-Za-z][A-Za-z0-9_]*)+"""
    )
    private val KEEPALIVE_RE = Regex("""keepalive_[a-z_]+""")

    /** True only for allowlisted user-setting keys. */
    fun exportable(key: String): Boolean = when {
        key in BOOL_KEYS || key in INT_KEYS ||
            key in LONG_KEYS || key in FLOAT_KEYS ||
            key in STRING_KEYS || key in SET_KEYS -> true
        key.endsWith("_enabled") &&
            key.removeSuffix("_enabled") in TOGGLE_BASES -> true
        CALIB_RE.matches(key) -> true
        APP_TAP_RE.matches(key) -> true
        KEEPALIVE_RE.matches(key) -> true
        else -> false
    }

    /** Big user-data strings get real room; a truncated
     *  QR library would restore corrupt, so caps are
     *  generous and decode rejects oversize whole-file. */
    fun stringCap(key: String): Int = when (key) {
        "qr_library_v462" -> 1_000_000
        "pin_history", "pin_bin", "scan_bin",
        "storage_refs", "scheduled_pins_v449",
        "pomodoro_presets", "countdowns",
        "qr_categories_v464", "my_qr_setup_v449" -> 262_144
        "toolbox_tools", "frequent_timers",
        "card_order" -> 10_000
        else -> 2_000
    }

    /** Type-checked value for [key], or null to skip it.
     *  Numeric coercion only int<->long/float where the
     *  stored type is known; anything else is rejected so a
     *  crafted file cannot poison a pref's type (ClassCast
     *  on next read). */
    fun validated(key: String, value: Any?): Any? {
        if (!exportable(key) || value == null) return null
        return when {
            key in BOOL_KEYS || KEEPALIVE_RE.matches(key) ||
                (key.endsWith("_enabled") &&
                    key.removeSuffix("_enabled") in
                    TOGGLE_BASES) ||
                key.endsWith("_enabled") &&
                    CALIB_RE.matches(key) ||
                key.endsWith("_expanded_below_status") ->
                value as? Boolean
            key in INT_KEYS ->
                (value as? Number)?.toInt()
            key in LONG_KEYS ->
                (value as? Number)?.toLong()
            key in FLOAT_KEYS ->
                (value as? Number)?.toFloat()
            key in STRING_KEYS ->
                (value as? String)?.take(stringCap(key))
            key in SET_KEYS -> (value as? Set<*>)
                ?.filterIsInstance<String>()
                ?.filter { it.length <= 200 }
                ?.take(500)?.toSet()
            APP_TAP_RE.matches(key) ->
                (value as? String)?.takeIf {
                    it in setOf("expand", "open", "none")
                }
            CALIB_RE.matches(key) -> when {
                key.endsWith("_alignment") ->
                    (value as? String)?.takeIf {
                        it in setOf("centre", "left", "right")
                    }
                else -> (value as? Number)?.toFloat()
            }
            else -> null
        }
    }

    private fun esc(s: String): String = s
        .replace("\\", "\\\\").replace("\"", "\\\"")
        .replace("\n", "\\n").replace("\r", "\\r")
        .replace("\t", "\\t")

    /** Minimal JSON writer (no org.json in unit tests). */
    fun encode(
        values: Map<String, Any?>,
        files: List<BackupFile> = emptyList()
    ): String {
        val sb = StringBuilder()
        sb.append("{\"app\":\"").append(MAGIC)
            .append("\",\"version\":").append(VERSION)
            .append(",\"settings\":{")
        var first = true
        for ((k, v) in values.toSortedMap()) {
            val value = validated(k, v) ?: continue
            if (!first) sb.append(',')
            first = false
            sb.append('"').append(esc(k)).append("\":")
            when (value) {
                is Boolean -> sb.append(value)
                is Int, is Long -> sb.append(value)
                is Float, is Double -> sb.append(value)
                is String -> sb.append('"')
                    .append(esc(value)).append('"')
                is Set<*> -> {
                    sb.append('[')
                    sb.append(value.filterIsInstance<String>()
                        .sorted().joinToString(",") {
                            "\"" + esc(it) + "\""
                        })
                    sb.append(']')
                }
                else -> sb.append('"')
                    .append(esc(value.toString())).append('"')
            }
        }
        sb.append('}')
        if (files.isNotEmpty()) {
            sb.append(",\"files\":{")
            var firstFile = true
            for (f in files) {
                if (!validFilePath(f.path)) continue
                if (!firstFile) sb.append(',')
                firstFile = false
                sb.append('"').append(esc(f.path))
                    .append("\":\"").append(f.base64)
                    .append('"')
            }
            sb.append('}')
        }
        sb.append('}')
        return sb.toString()
    }

    /** Only app-private user files ride in the backup. */
    fun validFilePath(path: String): Boolean {
        if (path.contains("..") || path.startsWith("/")) {
            return false
        }
        val parts = path.split("/")
        if (parts.size != 2) return false
        if (parts[0] !in setOf("qr", "shared", "standby")) return false
        return parts[1].isNotBlank() &&
            parts[1].all {
                it.isLetterOrDigit() || it in "._-"
            }
    }

    /**
     * Strict parser for our own format. Rejects: oversize,
     * wrong app marker, missing/future version, no settings.
     * Keys are allowlisted + type-validated; dotted
     * app_tap_<pkg> keys round-trip.
     */
    fun decode(text: String): Map<String, Any?>? =
        decodeFull(text)?.settings

    fun decodeFull(text: String): Decoded? {
        if (text.length > MAX_BYTES) return null
        val appRe = Regex(
            """"app"\s*:\s*"""" + MAGIC + """""""
        )
        if (!appRe.containsMatchIn(text)) return null
        val version = Regex(""""version"\s*:\s*(\d+)""")
            .find(text)?.groupValues?.get(1)?.toIntOrNull()
            ?: return null
        if (version < 1 || version > VERSION) return null
        val start = text.indexOf("\"settings\"")
        if (start < 0) return null
        val filesStart = text.indexOf("\"files\"", start)
        val body = if (filesStart > start) {
            text.substring(start, filesStart)
        } else text.substring(start)
        val out = mutableMapOf<String, Any?>()
        // Manual scan (v4.2.64): regex over a 50k+ QR library
        // string stack-overflowed. Parse key/value by index.
        var i = body.indexOf('{')
        if (i < 0) return null
        i++
        while (i < body.length && out.size < MAX_ENTRIES) {
            while (i < body.length &&
                body[i] in " \t\n\r,"
            ) i++
            if (i >= body.length || body[i] == '}') break
            if (body[i] != '"') break
            val keyEnd = body.indexOf('"', i + 1)
            if (keyEnd < 0) break
            val key = body.substring(i + 1, keyEnd)
            i = keyEnd + 1
            while (i < body.length && body[i] in " \t:") i++
            if (i >= body.length) break
            val parsed: Any?
            when {
                body.startsWith("true", i) -> {
                    parsed = true; i += 4
                }
                body.startsWith("false", i) -> {
                    parsed = false; i += 5
                }
                body[i] == '"' -> {
                    val sb = StringBuilder()
                    i++
                    while (i < body.length && body[i] != '"') {
                        if (body[i] == '\\' &&
                            i + 1 < body.length
                        ) {
                            sb.append(body[i])
                                .append(body[i + 1])
                            i += 2
                        } else {
                            sb.append(body[i]); i++
                        }
                    }
                    i++ // closing quote
                    parsed = unesc(sb.toString())
                }
                body[i] == '[' -> {
                    val endArr = body.indexOf(']', i)
                    if (endArr < 0) break
                    val inner = body.substring(i, endArr + 1)
                    parsed = Regex(
                        "\"((?:[^\"\\\\]|\\\\.)*)\""
                    ).findAll(inner)
                        .map { unesc(it.groupValues[1]) }
                        .toSet()
                    i = endArr + 1
                }
                else -> {
                    var j = i
                    while (j < body.length &&
                        (body[j].isDigit() || body[j] in "-.+eE")
                    ) j++
                    val raw = body.substring(i, j)
                    parsed = if (raw.contains('.') ||
                        raw.contains('e') || raw.contains('E')
                    ) raw.toFloatOrNull()
                    else raw.toLongOrNull()?.let {
                        if (it in Int.MIN_VALUE..Int.MAX_VALUE) {
                            it.toInt()
                        } else it
                    }
                    i = j
                }
            }
            if (exportable(key)) {
                validated(key, parsed)?.let { out[key] = it }
            }
        }
        if (out.isEmpty()) return null
        val files = ArrayList<BackupFile>()
        if (filesStart > start) {
            val fileBody = text.substring(filesStart)
            var total = 0
            var i = fileBody.indexOf('{')
            if (i >= 0) {
                i++
                while (i < fileBody.length) {
                    while (i < fileBody.length &&
                        fileBody[i] in " \t\n\r,"
                    ) i++
                    if (i >= fileBody.length ||
                        fileBody[i] == '}'
                    ) break
                    if (fileBody[i] != '"') break
                    val keyEnd = fileBody.indexOf('"', i + 1)
                    if (keyEnd < 0) break
                    val path = fileBody.substring(i + 1, keyEnd)
                    i = keyEnd + 1
                    while (i < fileBody.length &&
                        fileBody[i] in " \t:"
                    ) i++
                    if (i >= fileBody.length ||
                        fileBody[i] != '"'
                    ) break
                    val valEnd = fileBody.indexOf('"', i + 1)
                    if (valEnd < 0) break
                    val b64 = fileBody.substring(i + 1, valEnd)
                    i = valEnd + 1
                    val approxBytes = b64.length * 3 / 4
                    if (!validFilePath(path) ||
                        approxBytes > MAX_FILE_BYTES
                    ) continue
                    total += approxBytes
                    if (total > MAX_FILES_TOTAL_BYTES) break
                    files.add(BackupFile(path, b64))
                }
            }
        }
        return Decoded(out, files)
    }

    /** Single-pass unescape: chained replaces corrupted a
     *  literal backslash-n into backslash+newline. */
    private fun unesc(s: String): String {
        if (!s.contains('\\')) return s
        val sb = StringBuilder(s.length)
        var i = 0
        while (i < s.length) {
            if (s[i] == '\\' && i + 1 < s.length) {
                when (s[i + 1]) {
                    'n' -> sb.append('\n')
                    'r' -> sb.append('\r')
                    't' -> sb.append('\t')
                    '"' -> sb.append('"')
                    '\\' -> sb.append('\\')
                    else -> {
                        sb.append(s[i]); sb.append(s[i + 1])
                    }
                }
                i += 2
            } else {
                sb.append(s[i]); i++
            }
        }
        return sb.toString()
    }
}

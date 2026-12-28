package com.mohnish.island

import java.util.Locale
import kotlin.math.roundToInt

/**
 * PET STORY REGISTRY — final integration (2026-12-26).
 * One catalogue entry per alert variant: every live
 * [CardType] (with state variants where the real card
 * carries sub-state: message vs notification, timer vs
 * stopwatch vs pomodoro, delivery stage, nav direction,
 * download percent...), the call pseudo-alert, and every
 * quick [CapsuleEvent].
 *
 * Flow (Variant A, owner-locked):
 *  - LIVE story -> story strip on arrival -> shrinks to
 *    the uniform collapsed 136x41 pill (identity glyph
 *    kept, different Piku face badge; charging keeps its
 *    face+bolt+% slot) -> tap = exact original expanded
 *    card, pet never inside it, wave untouched.
 *  - QUICK story -> story strip -> gone. No pill remains.
 *  - OTP / payment / call / private / MyQR / scanner ->
 *    NEVER a pet, preempt a playing story instantly.
 *  - Pet OFF (default) -> no spec consulted on any
 *    behaviour path; production behaviour identical.
 *
 * State truthfulness (ChatGPT QA): a clip only depicts a
 * state the producer has confirmed. Split segments are
 * enforced here as frame ranges (timer sparkle only at
 * finish, record ring only while recording, download
 * crate scrubbed by real %, nav arrow mirrored for left
 * and gated off for straight/roundabout/unknown, media
 * disc segment only while playing, sports celebrate only
 * when finished, delivery/ride segment = real stage).
 * Success clips ride success broadcasts only (package
 * removed/replaced, keyguard dismissed, profile/A2DP
 * connected, AP/VPN/DND confirmed by their producers).
 *
 * Assets: app/src/main/assets/piku_<alertId>/ with
 * frame_000.webp.. + manifest.json, or poster.webp for
 * procedural stories (poster + Compose spring
 * micro-motion, see PikuPet.kt). Shared clips (on/off
 * reverse, low-battery thresholds, rest-timer) share one
 * folder — never duplicated bytes.
 */

enum class PetStoryKind { LIVE, QUICK }

enum class PetStoryStatus {
    READY,
    PLANNED,
    NEVER_PREEMPT,
    NEVER_SURFACE
}

enum class PetStoryExit { TO_COLLAPSED_PILL, GONE, NONE }

enum class ProceduralMotion {
    POP, SLIDE_DOWN, SLIDE_UP, ROTATE_CW, ROTATE_CCW,
    SHAKE, PRESS
}

enum class ProceduralOverlay { NONE, ARCS, DOME }

sealed interface PetStorySource {
    /**
     * Frame sequence in assets. Only [startFrame]..
     * [segmentEnd] plays (split-segment truthfulness);
     * [reverse] plays it backwards (quick off-events);
     * [mirrorX] mirrors the whole frame (nav left);
     * [scrub] holds the frame mapped from real percent
     * instead of advancing on a clock (download).
     */
    data class Frames(
        val assetDir: String,
        val frameCount: Int,
        val fps: Int = 24,
        val speed: Float = 1.25f,
        val frameWidthPx: Int = 680,
        val frameHeightPx: Int = 168,
        val settleFrame: Int = frameCount - 1,
        val startFrame: Int = 0,
        val endFrame: Int = -1,
        val reverse: Boolean = false,
        val mirrorX: Boolean = false,
        val scrub: Boolean = false
    ) : PetStorySource {
        val segmentEnd: Int
            get() = if (endFrame < 0) frameCount - 1
            else endFrame
        val segmentCount: Int
            get() = (segmentEnd - startFrame + 1)
                .coerceAtLeast(1)
        val frameMs: Long
            get() = (1000.0 / fps / speed).toLong()
        val durationMs: Long
            get() = frameMs * segmentCount

        fun frameAsset(index: Int): String =
            "$assetDir/frame_%03d.webp".format(
                Locale.US, index.coerceIn(0, frameCount - 1))

        /** Playback order of segment frame indices. */
        fun frameSequence(): List<Int> {
            val range = (startFrame..segmentEnd).toList()
            return if (reverse) range.reversed() else range
        }

        /** Download scrub: real fraction -> segment frame,
         *  never ahead of the real percent. */
        fun scrubFrame(fraction: Float): Int {
            val f = fraction.coerceIn(0f, 1f)
            return startFrame +
                (f * (segmentEnd - startFrame)).roundToInt()
        }

        fun storyHeightDp(stripWidthDp: Float): Float =
            (stripWidthDp * frameHeightPx / frameWidthPx)
                .coerceIn(76f, 96f)
    }

    /**
     * Procedural story: one poster pose + Compose spring
     * micro-motion (transform + optional truthful overlay
     * arcs/dome drawn only in the confirmed state).
     * [reverse] = off/disconnected direction;
     * [desaturate] = off state reads grey, label confirms.
     */
    data class Procedural(
        val assetDir: String,
        val durationMs: Long = 1_150L,
        val motion: ProceduralMotion = ProceduralMotion.POP,
        val reverse: Boolean = false,
        val desaturate: Boolean = false,
        val overlay: ProceduralOverlay =
            ProceduralOverlay.NONE
    ) : PetStorySource {
        val posterAsset: String get() = "$assetDir/poster.webp"
    }
}

sealed interface PetCollapsedFace {
    /** Head crop of one story frame (or poster.webp). */
    data class FrameCrop(
        val assetDir: String,
        val frame: Int,
        val cropXPx: Int,
        val cropYPx: Int = 0,
        val cropSizePx: Int = 144,
        val sizeDp: Int = 20,
        val file: String? = null
    ) : PetCollapsedFace {
        fun frameAsset(): String = if (file != null)
            "$assetDir/$file"
        else "$assetDir/frame_%03d.webp".format(
            Locale.US, frame)
    }

    data object Identity : PetCollapsedFace
}

data class PetStorySpec(
    /** Unique variant id, e.g. "media", "media_paused",
     *  "wifi_disconnected". Asset folder is usually
     *  piku_<alertId> (shared clips name their folder in
     *  the source). */
    val alertId: String,
    val title: String,
    val kind: PetStoryKind,
    val status: PetStoryStatus,
    val priority: Int,
    val exit: PetStoryExit,
    val source: PetStorySource? = null,
    val collapsedFace: PetCollapsedFace =
        PetCollapsedFace.Identity,
    val note: String = "",
    /** Real producer state that must hold to play. */
    val stateGate: String = "",
    /** Host catalogue key: CardType.key for live,
     *  CapsuleEvent name lowercase for quick, "call". */
    val hostKey: String = alertId,
    /** Gallery test key (Previews pet variant / capsule). */
    val previewKey: String = alertId
) {
    val isReady: Boolean get() = status == PetStoryStatus.READY
    val expectedAssetDir: String get() = "piku_$alertId"
    val durationMs: Long
        get() = when (val s = source) {
            is PetStorySource.Frames -> s.durationMs
            is PetStorySource.Procedural -> s.durationMs
            null -> 0L
        }

    /** Arrival -> collapsed pill (live) / gone (quick).
     *  Short truthful segments hold their settle pose so
     *  the story still reads; charging is unchanged. */
    val totalMs: Long
        get() = if (isReady)
            PikuPetLogic.STORY_MORPH_IN_MS +
                maxOf(durationMs, MIN_STORY_MS)
        else 0L

    companion object { const val MIN_STORY_MS = 1_400L }
}

object PetStoryRegistry {
    const val PRIORITY_NEVER_PREEMPT = 1000
    const val PRIORITY_QUICK = 500
    const val PRIORITY_LIVE = 100

    private fun frames(
        dir: String, count: Int, w: Int = 680, h: Int = 168,
        settle: Int = count - 1, start: Int = 0, end: Int = -1,
        reverse: Boolean = false, mirrorX: Boolean = false,
        scrub: Boolean = false
    ) = PetStorySource.Frames(
        dir, count, 24, 1.25f, w, h, settle, start, end,
        reverse, mirrorX, scrub)

    private fun face(
        dir: String, frame: Int, cropX: Int,
        size: Int = 144, file: String? = null
    ) = PetCollapsedFace.FrameCrop(
        dir, frame, cropX, 0, size, 20, file)

    val chargingSource = frames(
        PikuPetLogic.ASSET_DIR, PikuPetLogic.FRAME_COUNT,
        settle = PikuPetLogic.SETTLE_FRAME)
    val chargingFace = PetCollapsedFace.FrameCrop(
        PikuPetLogic.ASSET_DIR,
        PikuPetLogic.COLLAPSED_FACE_FRAME,
        PikuPetLogic.FACE_CROP_X_PX,
        PikuPetLogic.FACE_CROP_Y_PX,
        PikuPetLogic.FACE_CROP_SIZE_PX,
        PikuPetLogic.COLLAPSED_FACE_DP)

    private fun live(
        type: CardType, alertId: String, title: String,
        source: PetStorySource, face: PetCollapsedFace,
        gate: String, note: String = "",
        priority: Int = PRIORITY_LIVE
    ) = PetStorySpec(
        alertId = alertId, title = title,
        kind = PetStoryKind.LIVE,
        status = PetStoryStatus.READY, priority = priority,
        exit = PetStoryExit.TO_COLLAPSED_PILL,
        source = source, collapsedFace = face,
        note = note, stateGate = gate, hostKey = type.key)

    private fun never(
        type: CardType, title: String,
        status: PetStoryStatus, note: String
    ) = PetStorySpec(
        alertId = type.key, title = title,
        kind = PetStoryKind.LIVE, status = status,
        priority = if (status ==
            PetStoryStatus.NEVER_PREEMPT)
            PRIORITY_NEVER_PREEMPT else PRIORITY_LIVE,
        exit = PetStoryExit.NONE, note = note,
        stateGate = "Never plays", hostKey = type.key)

    // Shared sources (one folder, several truthful uses).
    private val timerWind = frames(
        "piku_clock_timer", 36, settle = 27, end = 27)
    private val deliveryPush = frames(
        "piku_live_update_delivery", 36, settle = 20, end = 20)
    private val deliveryKnock = frames(
        "piku_live_update_delivery", 36,
        settle = 30, start = 21, end = 30)
    private val deliveryPresent = frames(
        "piku_live_update_delivery", 36,
        settle = 35, start = 31, end = 35)
    private val rideRiding = frames(
        "piku_live_update_ride", 36, settle = 27, end = 27)
    private val rideArrived = frames(
        "piku_live_update_ride", 36,
        settle = 35, start = 28, end = 35)

    val liveSpecs: List<PetStorySpec> = listOf(
        live(CardType.CHARGING, "charging", "Charging",
            chargingSource, chargingFace,
            "Real plugged/charging state (BatterySource)",
            "Landscape phone, flat USB-C insert -> face " +
                "pill -> tap = original wave card",
            priority = PRIORITY_LIVE + 10),
        live(CardType.MEDIA, "media", "Media playing",
            frames("piku_media", 36),
            face("piku_media", 20, 352),
            "MediaSession playing (disc spins only " +
                "after tonearm drop segment)"),
        live(CardType.MEDIA, "media_paused", "Media paused",
            frames("piku_media", 36, settle = 14, end = 14),
            face("piku_media", 10, 352),
            "MediaSession paused: haul segment only, " +
                "disc never spins"),
        live(CardType.GRAVL, "gravl_message", "Message",
            frames("piku_gravl_message", 36),
            face("piku_gravl_message", 21, 330),
            "Just-arrived non-private message " +
                "(msgCount>0); envelope never opened"),
        live(CardType.GRAVL, "gravl_notification",
            "Notification",
            frames("piku_gravl_notification", 36),
            face("piku_gravl_notification", 21, 305),
            "Just-arrived non-private notification; " +
                "bell pull is not an acknowledgement"),
        live(CardType.GRAVL, "gravl_rest", "Rest timer",
            timerWind, face("piku_clock_timer", 21, 278),
            "Gravl rest timer running; wind segment " +
                "only, no finish sparkle"),
        live(CardType.NAVIGATION, "navigation",
            "Navigation right",
            frames("piku_navigation", 36),
            face("piku_navigation", 20, 372),
            "Guiding with a right-family maneuver; " +
                "arrow locks right, real UI arrow kept"),
        live(CardType.NAVIGATION, "navigation_left",
            "Navigation left",
            frames("piku_navigation", 36, mirrorX = true),
            face("piku_navigation", 20, 372),
            "Guiding with a left-family maneuver; " +
                "whole frame mirrored, arrow locks left"),
        live(CardType.CLOCK, "clock_timer", "Timer",
            timerWind, face("piku_clock_timer", 21, 278),
            "Timer running, not paused, not zero; " +
                "wind segment only"),
        live(CardType.CLOCK, "clock_timer_finish",
            "Timer finished",
            frames("piku_clock_timer", 36,
                settle = 35, start = 24, end = 35),
            face("piku_clock_timer", 33, 278),
            "Timer at zero (timerState=zero); sparkle " +
                "segment only here"),
        live(CardType.CLOCK, "clock_stopwatch", "Stopwatch",
            PetStorySource.Procedural(
                "piku_clock_stopwatch",
                motion = ProceduralMotion.PRESS),
            face("piku_clock_stopwatch", 0, 205,
                file = "poster.webp"),
            "Stopwatch running, not paused"),
        live(CardType.CLOCK, "clock_pomodoro",
            "Pomodoro focus",
            frames("piku_clock_pomodoro", 36),
            face("piku_clock_pomodoro", 21, 270),
            "Pomodoro FOCUS phase confirmed, not paused"),
        live(CardType.CLOCK, "clock_pomodoro_break",
            "Pomodoro break",
            PetStorySource.Procedural(
                "piku_clock_pomodoro_break",
                motion = ProceduralMotion.POP),
            face("piku_clock_pomodoro_break", 0, 200,
                size = 120, file = "poster.webp"),
            "Pomodoro REST/LONG_REST phase, not paused"),
        PetStorySpec(
            alertId = "clock_alarm", title = "Alarm",
            kind = PetStoryKind.LIVE,
            status = PetStoryStatus.PLANNED,
            priority = PRIORITY_LIVE,
            exit = PetStoryExit.TO_COLLAPSED_PILL,
            note = "Alarm shake clip exists in the asset " +
                "pack but no ringing-alarm producer " +
                "exists in the catalogue (clock kinds are " +
                "timer/stopwatch); not shipped until a " +
                "real ringing state exists",
            stateGate = "Real ringing alarm (no producer yet)",
            hostKey = CardType.CLOCK.key),
        live(CardType.SCREEN_RECORDING, "screen_recording",
            "Screen recording",
            frames("piku_screen_recording", 36),
            face("piku_screen_recording", 21, 330),
            "Recording confirmed by recorder control " +
                "notification, not paused; red disc " +
                "segment only in this state"),
        live(CardType.SCREEN_RECORDING,
            "screen_recording_paused", "Recording paused",
            frames("piku_screen_recording", 36,
                settle = 11, end = 11),
            face("piku_screen_recording", 10, 300),
            "Recording paused: pre-press segment only, " +
                "no red disc"),
        live(CardType.SPORTS, "sports_score", "Sports live",
            frames("piku_sports_score", 30,
                settle = 13, end = 13),
            face("piku_sports_score", 10, 384),
            "Match live: dribble segment only, no kick/" +
                "celebrate implying a score"),
        live(CardType.SPORTS, "sports_finished",
            "Sports finished",
            frames("piku_sports_score", 30),
            face("piku_sports_score", 26, 384),
            "Match finished (status FT): full kick + " +
                "celebrate"),
        live(CardType.VOICE, "voice_recorder",
            "Voice recording",
            frames("piku_voice_recorder", 36),
            face("piku_voice_recorder", 21, 235),
            "Voice recorder recording (not paused/saved); " +
                "plays once, never loops as fake waveform"),
        live(CardType.VOICE, "voice_recorder_paused",
            "Voice paused",
            frames("piku_voice_recorder", 36,
                settle = 5, end = 5),
            face("piku_voice_recorder", 4, 235),
            "Voice recorder paused: pre-ring segment only"),
        live(CardType.PROGRESS, "progress_indication",
            "Download",
            frames("piku_progress_indication", 32,
                settle = 28, end = 28, scrub = true),
            face("piku_progress_indication", 20, 384),
            "Download percent 0..99: crate scrubbed by " +
                "real %, never ahead, no lid pop"),
        live(CardType.PROGRESS, "progress_complete",
            "Download complete",
            frames("piku_progress_indication", 32,
                settle = 31, start = 20, end = 31),
            face("piku_progress_indication", 30, 384),
            "Download percent >=100: landing + lid pop " +
                "only here; failed/indeterminate = no pet"),
        live(CardType.UNINSTALL, "app_uninstalled",
            "App uninstalled",
            frames("piku_app_uninstalled", 36),
            face("piku_app_uninstalled", 21, 325),
            "PACKAGE_REMOVED genuine uninstall " +
                "(not replacing); lid closes after removal"),
        live(CardType.LIVE_UPDATE, "live_update_delivery",
            "Delivery on the way",
            deliveryPush,
            face("piku_live_update_delivery", 14, 388),
            "Delivery stage confirmed/preparing/picked " +
                "up: push segment only"),
        live(CardType.LIVE_UPDATE,
            "live_update_delivery_arriving",
            "Delivery arriving",
            deliveryKnock,
            face("piku_live_update_delivery", 26, 388),
            "Delivery stage on-the-way/arriving: " +
                "knock segment only"),
        live(CardType.LIVE_UPDATE,
            "live_update_delivery_done", "Delivered",
            deliveryPresent,
            face("piku_live_update_delivery", 33, 388),
            "Delivery stage delivered: present segment " +
                "only"),
        live(CardType.LIVE_UPDATE, "live_update_ride",
            "Ride on the way",
            rideRiding, face("piku_live_update_ride", 14, 400),
            "Ride stage before arrival: riding segment, " +
                "no wave"),
        live(CardType.LIVE_UPDATE, "live_update_ride_arrived",
            "Ride arrived",
            rideArrived,
            face("piku_live_update_ride", 31, 400),
            "Ride stage arrived: wave segment only " +
                "after stop"),
        live(CardType.COUNTDOWN, "countdown", "Countdown",
            PetStorySource.Procedural(
                "piku_countdown",
                motion = ProceduralMotion.SLIDE_DOWN),
            face("piku_countdown", 0, 188,
                file = "poster.webp"),
            "Countdown card with real days remaining"),
        never(CardType.OTP, "OTP",
            PetStoryStatus.NEVER_PREEMPT,
            "No pet, preempts any story"),
        never(CardType.PAYMENT, "Payment",
            PetStoryStatus.NEVER_PREEMPT,
            "No pet, preempts any story"),
        PetStorySpec(
            alertId = "call", title = "Call",
            kind = PetStoryKind.LIVE,
            status = PetStoryStatus.NEVER_PREEMPT,
            priority = PRIORITY_NEVER_PREEMPT,
            exit = PetStoryExit.NONE,
            note = "No pet, preempts any story",
            stateGate = "Never plays", hostKey = "call"),
        never(CardType.FLASHLIGHT, "Flashlight",
            PetStoryStatus.NEVER_SURFACE,
            "Instant control, no story friction " +
                "(torch clip not shipped)"),
        never(CardType.VOLUME, "Volume",
            PetStoryStatus.NEVER_SURFACE,
            "Instant control, no story friction " +
                "(volume poster not shipped)"),
        never(CardType.BRIGHTNESS, "Brightness",
            PetStoryStatus.NEVER_SURFACE,
            "Instant control, no story friction " +
                "(brightness poster not shipped)"),
        never(CardType.WIDGET, "Widget",
            PetStoryStatus.NEVER_SURFACE,
            "User-opened surface"),
        never(CardType.TOOLBOX, "Toolbox",
            PetStoryStatus.NEVER_SURFACE,
            "User-opened surface"),
        never(CardType.SCANNER, "Scanner",
            PetStoryStatus.NEVER_SURFACE,
            "No pet over/near viewfinder, ever"),
        never(CardType.IDLE, "Idle",
            PetStoryStatus.NEVER_SURFACE,
            "Idle pill stays Time + Battery%"),
        never(CardType.MYQR, "My QR",
            PetStoryStatus.NEVER_SURFACE,
            "Display-only code, nothing decorates it")
    )

    private fun quick(
        event: CapsuleEvent, source: PetStorySource,
        gate: String, note: String = ""
    ) = PetStorySpec(
        alertId = event.name.lowercase(Locale.US),
        title = event.label, kind = PetStoryKind.QUICK,
        status = PetStoryStatus.READY,
        priority = PRIORITY_QUICK, exit = PetStoryExit.GONE,
        source = source, note = note, stateGate = gate,
        hostKey = event.name.lowercase(Locale.US))

    private fun quickFrames(
        event: CapsuleEvent, dir: String, count: Int,
        gate: String, reverse: Boolean = false,
        w: Int = 340, h: Int = 84, note: String = ""
    ) = quick(event,
        frames(dir, count, w, h,
            settle = if (reverse) 0 else count - 1,
            reverse = reverse),
        gate, note)

    private fun quickPoster(
        event: CapsuleEvent, dir: String, gate: String,
        motion: ProceduralMotion, reverse: Boolean = false,
        desaturate: Boolean = false,
        overlay: ProceduralOverlay = ProceduralOverlay.NONE
    ) = quick(event,
        PetStorySource.Procedural(dir, motion = motion,
            reverse = reverse, desaturate = desaturate,
            overlay = overlay),
        gate)

    val quickSpecs: List<PetStorySpec> = listOf(
        // Low battery: Live-A clip (plug falls short, red
        // fill never rises) at 680px; the 340px plug clip
        // with its charging-bolt segment is NOT shipped —
        // these capsules only fire while NOT charging.
        quickFrames(CapsuleEvent.LOW_BATTERY_20,
            "piku_low_battery_20", 36,
            "Battery crossed 20% while not charging " +
                "(threshold latch, once per crossing)",
            w = 680, h = 168),
        quickFrames(CapsuleEvent.LOW_BATTERY_10,
            "piku_low_battery_20", 36,
            "Battery crossed 10% while not charging",
            w = 680, h = 168, note = "Shares 20% clip"),
        quickFrames(CapsuleEvent.LOW_BATTERY_5,
            "piku_low_battery_20", 36,
            "Battery crossed 5% while not charging",
            w = 680, h = 168, note = "Shares 20% clip"),
        quickFrames(CapsuleEvent.DEVICE_UNLOCKED,
            "piku_device_unlocked", 28,
            "ACTION_USER_PRESENT: keyguard dismissed, " +
                "shackle pops only after unlock"),
        quickFrames(CapsuleEvent.APP_UPDATED,
            "piku_app_updated", 36,
            "ACTION_MY_PACKAGE_REPLACED: install " +
                "success confirmed before seal"),
        quickFrames(CapsuleEvent.WIFI_CONNECTED,
            "piku_wifi_connected", 28,
            "NetworkCapabilities WiFi transport " +
                "confirmed; waves only when connected"),
        quickFrames(CapsuleEvent.WIFI_DISCONNECTED,
            "piku_wifi_connected", 28,
            "WiFi transport lost (confirmed change)",
            reverse = true, note = "Reverse playback"),
        quickFrames(CapsuleEvent.HEADPHONES_CONNECTED,
            "piku_headphones_connected", 28,
            "Headset plug / A2DP-HFP-LE profile " +
                "STATE_CONNECTED confirmed"),
        quickFrames(CapsuleEvent.HEADPHONES_DISCONNECTED,
            "piku_headphones_connected", 28,
            "Headset unplug / profile disconnected " +
                "confirmed", reverse = true,
            note = "Reverse playback"),
        quickPoster(CapsuleEvent.BLUETOOTH_CONNECTED,
            "piku_bluetooth_connected",
            "ACL/profile STATE_CONNECTED confirmed " +
                "after debounce; arcs only in this state, " +
                "never during pairing",
            ProceduralMotion.POP,
            overlay = ProceduralOverlay.ARCS),
        quickPoster(CapsuleEvent.BLUETOOTH_DISCONNECTED,
            "piku_bluetooth_connected",
            "ACL/profile disconnected confirmed",
            ProceduralMotion.POP, reverse = true,
            desaturate = true),
        quickFrames(CapsuleEvent.AIRPLANE_MODE_ON,
            "piku_airplane_mode_on", 28,
            "ACTION_AIRPLANE_MODE_CHANGED state=true"),
        quickFrames(CapsuleEvent.AIRPLANE_MODE_OFF,
            "piku_airplane_mode_on", 28,
            "ACTION_AIRPLANE_MODE_CHANGED state=false",
            reverse = true, note = "Reverse playback"),
        quickPoster(CapsuleEvent.HOTSPOT_ENABLED,
            "piku_hotspot_enabled",
            "WIFI_AP_STATE enabled (13) confirmed; " +
                "rings only after AP enabled",
            ProceduralMotion.POP,
            overlay = ProceduralOverlay.ARCS),
        quickPoster(CapsuleEvent.HOTSPOT_DISABLED,
            "piku_hotspot_enabled",
            "WIFI_AP_STATE disabled (11) confirmed",
            ProceduralMotion.POP, reverse = true,
            desaturate = true),
        quickFrames(CapsuleEvent.VPN_ENABLED,
            "piku_vpn_enabled", 28,
            "NetworkCapabilities VPN transport " +
                "confirmed; shield closes only then"),
        quickFrames(CapsuleEvent.VPN_DISABLED,
            "piku_vpn_enabled", 28,
            "VPN transport lost (confirmed change)",
            reverse = true, note = "Reverse playback"),
        quickPoster(CapsuleEvent.DND_ENABLED,
            "piku_dnd_enabled",
            "Interruption filter != ALL confirmed; " +
                "moon only after zen mode on",
            ProceduralMotion.SLIDE_DOWN),
        quickPoster(CapsuleEvent.DND_DISABLED,
            "piku_dnd_enabled",
            "Interruption filter back to ALL confirmed",
            ProceduralMotion.SLIDE_UP, desaturate = true),
        quickPoster(CapsuleEvent.ADAPTIVE_BRIGHTNESS_ENABLED,
            "piku_adaptive_brightness_enabled",
            "SCREEN_BRIGHTNESS_MODE adaptive confirmed " +
                "(external change, not own sheet echo)",
            ProceduralMotion.ROTATE_CW),
        quickPoster(
            CapsuleEvent.ADAPTIVE_BRIGHTNESS_DISABLED,
            "piku_adaptive_brightness_enabled",
            "Adaptive brightness off confirmed",
            ProceduralMotion.ROTATE_CCW, desaturate = true),
        quickPoster(CapsuleEvent.DARK_THEME_ENABLED,
            "piku_dark_theme_enabled",
            "Configuration night mode on confirmed",
            ProceduralMotion.SLIDE_DOWN),
        quickPoster(CapsuleEvent.DARK_THEME_DISABLED,
            "piku_dark_theme_enabled",
            "Configuration night mode off confirmed",
            ProceduralMotion.SLIDE_UP, desaturate = true),
        quickPoster(CapsuleEvent.AUTO_ROTATE_ENABLED,
            "piku_auto_rotate_enabled",
            "ACCELEROMETER_ROTATION on confirmed",
            ProceduralMotion.ROTATE_CW),
        quickPoster(CapsuleEvent.AUTO_ROTATE_DISABLED,
            "piku_auto_rotate_enabled",
            "ACCELEROMETER_ROTATION off confirmed",
            ProceduralMotion.ROTATE_CCW, desaturate = true),
        quickPoster(CapsuleEvent.SOUND_PROFILE_SILENT,
            "piku_sound_profile_sound",
            "RINGER_MODE_SILENT read back confirmed; " +
                "dome overlay, bell static",
            ProceduralMotion.POP,
            overlay = ProceduralOverlay.DOME),
        quickPoster(CapsuleEvent.SOUND_PROFILE_VIBRATE,
            "piku_sound_profile_sound",
            "RINGER_MODE_VIBRATE read back confirmed; " +
                "shake motion only in this state",
            ProceduralMotion.SHAKE),
        quickPoster(CapsuleEvent.SOUND_PROFILE_SOUND,
            "piku_sound_profile_sound",
            "RINGER_MODE_NORMAL read back confirmed; " +
                "arcs only in this state",
            ProceduralMotion.POP,
            overlay = ProceduralOverlay.ARCS),
        quickFrames(CapsuleEvent.USB_MOUNTED,
            "piku_usb_mounted", 28,
            "ACTION_USB_DEVICE_ATTACHED confirmed; " +
                "frames keep LED grey (no mounted claim " +
                "beyond attach)"),
        quickFrames(CapsuleEvent.USB_UNMOUNTED,
            "piku_usb_mounted", 28,
            "ACTION_USB_DEVICE_DETACHED confirmed",
            reverse = true, note = "Reverse playback")
    )

    val allSpecs: List<PetStorySpec> = liveSpecs + quickSpecs
    private val byId: Map<String, PetStorySpec> =
        allSpecs.associateBy { it.alertId }

    fun spec(alertId: String): PetStorySpec? = byId[alertId]
    fun alertId(event: CapsuleEvent): String =
        event.name.lowercase(Locale.US)

    /** First catalogue entry for a host type (never-checks
     *  and gallery grouping; variant choice is
     *  [specForCard]). */
    fun specFor(type: CardType, isCall: Boolean): PetStorySpec? =
        if (isCall) byId["call"]
        else liveSpecs.firstOrNull { it.hostKey == type.key }

    fun specFor(event: CapsuleEvent): PetStorySpec? =
        byId[alertId(event)]

    // Owner 2026-12-26: pet ONLY on charging for now.
    // Other alerts get pet later only when he names
    // them; catalogue/code stays, surface gate here.
    val ENABLED_ALERTS = setOf(
        // Core waiting-companion (psychology research
        // 2026-12-26): infrequent, bounded, semantic.
        "charging", "clock_timer", "clock_timer_finish",
        "clock_stopwatch", "clock_pomodoro",
        "clock_pomodoro_break", "progress_indication",
        "progress_complete", "live_update_delivery",
        "live_update_delivery_arriving",
        "live_update_delivery_done", "live_update_ride",
        "live_update_ride_arrived", "app_uninstalled",
        "headphones_connected", "low_battery_20",
        "low_battery_10", "low_battery_5",
        "usb_mounted",
        // Conditional milestone/micro.
        "media", "sports_score", "sports_finished",
        "countdown")
        // OFF: message/notification, navigation,
        // recording, unlock, wifi, airplane, vpn,
        // hotspot, dnd, sound, dark, rotate,
        // brightness, app_updated, bluetooth auto.

    fun readyQuick(event: CapsuleEvent): PetStorySpec? =
        specFor(event)?.takeIf {
            it.isReady && it.alertId in ENABLED_ALERTS }

    /** Private/sensitive/redacted content never gets a
     *  pet, including mid-transition. Producers stamp
     *  extra["private"] (generic notification branch);
     *  redacted placeholders count as private. */
    fun isPrivate(extra: Map<String, String>): Boolean =
        extra["private"] == "true" ||
            extra["sensitive"] == "true" ||
            extra["redacted"] == "true"

    fun isPreempt(type: CardType, isCall: Boolean): Boolean =
        specFor(type, isCall)?.status ==
            PetStoryStatus.NEVER_PREEMPT

    fun isNeverSurface(type: CardType): Boolean =
        specFor(type, isCall = false)?.status ==
            PetStoryStatus.NEVER_SURFACE

    private val RIGHT_MANEUVERS = setOf(
        "RIGHT", "SLIGHT_RIGHT", "SHARP_RIGHT",
        "EXIT_RIGHT", "FORK_RIGHT", "KEEP_RIGHT")
    private val LEFT_MANEUVERS = setOf(
        "LEFT", "SLIGHT_LEFT", "SHARP_LEFT",
        "EXIT_LEFT", "FORK_LEFT", "KEEP_LEFT")
    private val RIDE_PKGS = setOf(
        "com.ubercab", "com.olacabs.customer",
        "com.rapido.passenger")

    /**
     * Variant + state gate for a real card. Null = no pet
     * for this exact state (OTP/payment/call/private,
     * failed/indeterminate download, nav straight/
     * roundabout/unknown/rerouting/arrived, paused timer/
     * stopwatch/pomodoro, saved voice, never surfaces).
     * Pure and unit-tested; producers supply the state.
     */
    fun specForCard(card: CardData): PetStorySpec? {
        if (card.extra["call"] == "true" ||
            isPrivate(card.extra)) return null
        val id: String? = when (card.type) {
            CardType.CHARGING ->
                if (card.isOn) "charging" else null
            CardType.MEDIA ->
                if (card.isPlaying) "media"
                else "media_paused"
            CardType.GRAVL -> when {
                card.extra["kind"] == RestTimerLogic.KIND ->
                    "gravl_rest"
                (card.extra["msgCount"]?.toIntOrNull()
                    ?: 0) > 0 -> "gravl_message"
                else -> "gravl_notification"
            }
            CardType.NAVIGATION -> {
                val phase = card.extra["phase"] ?: "GUIDING"
                val maneuver = card.extra["maneuver"]
                    ?: "UNKNOWN"
                when {
                    phase != "GUIDING" -> null
                    maneuver in RIGHT_MANEUVERS ->
                        "navigation"
                    maneuver in LEFT_MANEUVERS ->
                        "navigation_left"
                    else -> null
                }
            }
            CardType.CLOCK -> {
                val paused = card.extra["paused"] == "true"
                when {
                    card.extra["pomodoro"] == "true" -> when {
                        paused -> null
                        card.extra["pomoPhase"] == "FOCUS" ||
                            card.extra["pomodoroPhase"] ==
                            "FOCUS" -> "clock_pomodoro"
                        else -> "clock_pomodoro_break"
                    }
                    card.extra["kind"] == "stopwatch" ->
                        if (paused) null
                        else "clock_stopwatch"
                    card.extra["timerState"] == "zero" ->
                        "clock_timer_finish"
                    paused -> null
                    else -> "clock_timer"
                }
            }
            CardType.SCREEN_RECORDING ->
                if (card.extra["paused"] == "true" ||
                    !card.isOn) "screen_recording_paused"
                else "screen_recording"
            CardType.SPORTS ->
                if (card.extra["status"] == "FT")
                    "sports_finished" else "sports_score"
            CardType.VOICE -> when {
                card.extra["saved"] == "true" -> null
                card.extra["paused"] == "true" ||
                    card.title == "Paused" ->
                    "voice_recorder_paused"
                else -> "voice_recorder"
            }
            CardType.PROGRESS -> when {
                card.extra["failed"] == "true" -> null
                card.percent >= 100 -> "progress_complete"
                card.percent in 0..99 ->
                    "progress_indication"
                else -> null
            }
            CardType.UNINSTALL -> "app_uninstalled"
            CardType.LIVE_UPDATE -> {
                val stage = card.extra["stageIndex"]
                    ?.toIntOrNull()
                    ?: Regex("stage(\\d+)").find(
                        card.extra["liveState"] ?: "")
                        ?.groupValues?.get(1)?.toIntOrNull()
                    ?: if (card.progress >= 0f)
                        (card.progress * 4).toInt()
                            .coerceIn(0, 4)
                    else 0
                if (card.packageName in RIDE_PKGS) {
                    if (stage >= 4) "live_update_ride_arrived"
                    else "live_update_ride"
                } else when {
                    stage >= 4 -> "live_update_delivery_done"
                    stage == 3 ->
                        "live_update_delivery_arriving"
                    else -> "live_update_delivery"
                }
            }
            CardType.COUNTDOWN -> "countdown"
            else -> null
        }
        return id?.let { byId[it] }?.takeIf { it.isReady }
    }

    fun readyLive(card: CardData): PetStorySpec? =
        specForCard(card)?.takeIf {
            it.alertId in ENABLED_ALERTS }

    /** Surface gate (charging only, owner 2026-12-26). */
    fun specForCardSurface(card: CardData): PetStorySpec? =
        readyLive(card)

    /** Story label: safe state text only — never a
     *  message/notification title or body. */
    fun labelFor(card: CardData, spec: PetStorySpec): String =
        when (spec.alertId) {
            "charging" -> "Charging · " +
                "${card.percent.coerceIn(0, 100)}%"
            "progress_indication" ->
                "Downloading · ${card.percent.coerceIn(0, 99)}%"
            "progress_complete" -> "Download complete"
            "navigation", "navigation_left" ->
                card.extra["distanceText"]
                    ?.takeIf { it.isNotBlank() }
                    ?.let { "Navigation · $it" }
                    ?: "Navigation"
            "sports_score", "sports_finished" ->
                card.extra["score"]?.takeIf {
                    it.isNotBlank() }
                    ?.let { "Score · $it" } ?: spec.title
            "live_update_delivery",
            "live_update_delivery_arriving",
            "live_update_delivery_done",
            "live_update_ride",
            "live_update_ride_arrived" ->
                card.subtitle.takeIf { it.isNotBlank() }
                    ?: spec.title
            "countdown" -> card.title.ifBlank { spec.title }
            else -> spec.title
        }

    fun canPreempt(
        incoming: PetStorySpec, playing: PetStorySpec
    ): Boolean = when {
        incoming.status == PetStoryStatus.NEVER_PREEMPT ->
            true
        !incoming.isReady -> false
        incoming.kind == PetStoryKind.QUICK &&
            playing.kind == PetStoryKind.LIVE -> true
        incoming.kind == playing.kind ->
            incoming.priority >= playing.priority
        else -> false
    }

    enum class ArrivalAction {
        START, REPLACE, KEEP_PLAYING, CANCEL_AND_NONE, NONE
    }

    fun decideArrival(
        petOn: Boolean,
        incoming: PetStorySpec?,
        playing: PetStorySpec?,
        isNewCard: Boolean,
        isRepeatOfPlaying: Boolean = false,
        incomingPrivate: Boolean = false
    ): ArrivalAction {
        if (incoming == null) return ArrivalAction.NONE
        if (incomingPrivate ||
            incoming.status == PetStoryStatus.NEVER_PREEMPT ||
            incoming.status == PetStoryStatus.NEVER_SURFACE
        ) return if (playing != null)
            ArrivalAction.CANCEL_AND_NONE
        else ArrivalAction.NONE
        if (!petOn || !incoming.isReady)
            return ArrivalAction.NONE
        if (playing != null && isRepeatOfPlaying)
            return ArrivalAction.KEEP_PLAYING
        if (!isNewCard) return if (playing != null)
            ArrivalAction.KEEP_PLAYING else ArrivalAction.NONE
        if (playing == null) return ArrivalAction.START
        return if (canPreempt(incoming, playing))
            ArrivalAction.REPLACE
        else ArrivalAction.KEEP_PLAYING
    }

    val galleryLive: List<PetStorySpec> get() =
        liveSpecs.filter {
            it.status == PetStoryStatus.READY ||
                it.status == PetStoryStatus.PLANNED
        }
    val galleryQuick: List<PetStorySpec> get() = quickSpecs
    val galleryNever: List<PetStorySpec> get() =
        liveSpecs.filter {
            it.status == PetStoryStatus.NEVER_PREEMPT ||
                it.status == PetStoryStatus.NEVER_SURFACE
        }

    fun validate(): List<String> {
        val problems = mutableListOf<String>()
        val ids = allSpecs.map { it.alertId }
        if (ids.size != ids.toSet().size)
            problems += "duplicate alertIds"
        CardType.entries.forEach { type ->
            if (liveSpecs.none { it.hostKey == type.key })
                problems += "missing live host ${type.key}"
        }
        if (spec("call") == null) problems += "missing call"
        CapsuleEvent.entries.forEach { event ->
            if (specFor(event) == null)
                problems += "missing quick spec ${event.name}"
        }
        allSpecs.forEach { s ->
            when (s.status) {
                PetStoryStatus.READY -> {
                    if (s.source == null)
                        problems += "${s.alertId}: READY, no source"
                    if (s.durationMs <= 0)
                        problems += "${s.alertId}: READY, no duration"
                    if (s.stateGate.isBlank())
                        problems += "${s.alertId}: READY, no gate"
                    if (s.kind == PetStoryKind.LIVE &&
                        s.collapsedFace ==
                        PetCollapsedFace.Identity
                    ) problems +=
                        "${s.alertId}: live READY needs a face"
                    if (s.kind == PetStoryKind.QUICK &&
                        s.exit != PetStoryExit.GONE
                    ) problems +=
                        "${s.alertId}: quick must exit GONE"
                }
                PetStoryStatus.PLANNED -> {
                    if (s.source != null)
                        problems += "${s.alertId}: PLANNED source"
                }
                PetStoryStatus.NEVER_PREEMPT,
                PetStoryStatus.NEVER_SURFACE -> {
                    if (s.source != null)
                        problems += "${s.alertId}: NEVER source"
                    if (s.exit != PetStoryExit.NONE)
                        problems += "${s.alertId}: NEVER exit"
                }
            }
            (s.source as? PetStorySource.Frames)?.let { src ->
                if (!src.assetDir.startsWith("piku_"))
                    problems += "${s.alertId}: assetDir"
                if (src.startFrame < 0 ||
                    src.segmentEnd >= src.frameCount ||
                    src.startFrame > src.segmentEnd ||
                    src.settleFrame !in
                    src.startFrame..src.segmentEnd)
                    problems += "${s.alertId}: segment bounds"
            }
            (s.source as? PetStorySource.Procedural)?.let {
                if (!it.assetDir.startsWith("piku_"))
                    problems += "${s.alertId}: poster dir"
            }
            (s.collapsedFace as?
                PetCollapsedFace.FrameCrop)?.let { face ->
                val src = s.source as? PetStorySource.Frames
                val w = src?.frameWidthPx ?: 680
                val h = src?.frameHeightPx ?: 168
                if (face.cropXPx + face.cropSizePx > w ||
                    face.cropYPx + face.cropSizePx > h)
                    problems += "${s.alertId}: face crop bounds"
                if (src != null && face.file == null &&
                    face.frame !in 0 until src.frameCount)
                    problems += "${s.alertId}: face frame"
            }
        }
        return problems
    }
}

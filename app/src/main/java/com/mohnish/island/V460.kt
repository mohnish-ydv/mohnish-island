package com.mohnish.island

/**
 * v4.2.60 bugfix-only pure decisions. No new features; each
 * object is the testable core of one audit fix, wired by the
 * existing Android/UI adapters.
 */

// ---- 1. Media toggle: buffering-aware verify + double-fire ----

/**
 * Play/pause verification. Buffering/connecting is playing-like:
 * pausing from buffering succeeds only when the session leaves
 * playing/buffering, and pressing play succeeds when it reaches
 * playing OR buffering (the old verify required STATE_PLAYING,
 * so a buffering result fell through to the next route and the
 * extra route could toggle the player back).
 * State values mirror android.media.session.PlaybackState.
 */
object MediaToggleLogic {
    const val STATE_NONE = 0
    const val STATE_STOPPED = 1
    const val STATE_PAUSED = 2
    const val STATE_PLAYING = 3
    const val STATE_FAST_FORWARDING = 4
    const val STATE_REWINDING = 5
    const val STATE_BUFFERING = 6
    const val STATE_ERROR = 7
    const val STATE_CONNECTING = 8
    const val STATE_SKIPPING_TO_PREVIOUS = 9
    const val STATE_SKIPPING_TO_NEXT = 10
    const val STATE_SKIPPING_TO_QUEUE_ITEM = 11

    /** Icon/pause-decision truth: buffering counts as playing. */
    fun isPlayingLike(state: Int?): Boolean =
        state == STATE_PLAYING || state == STATE_BUFFERING ||
            state == STATE_CONNECTING

    /** Action a toggle tap sends for the current state. */
    fun toggleAction(state: Int?): String =
        if (isPlayingLike(state)) "pause" else "play"

    /**
     * Did [action] land? Pause: was playing-like, now is not
     * (paused/stopped/none). Play: was not playing-like, now is
     * (playing, buffering or connecting all prove the command
     * was accepted — never retry into a toggle-back).
     */
    fun verified(action: String, before: Int?, after: Int?): Boolean =
        when (action) {
            "pause" -> isPlayingLike(before) && !isPlayingLike(after)
            "play" -> !isPlayingLike(before) && isPlayingLike(after)
            else -> false
        }

    /** One physical tap, two click deliveries: ignore the twin. */
    const val DOUBLE_FIRE_WINDOW_MS = 450L
}

/** Double-fire guard for the play/pause toggle only. */
class MediaToggleGuard(
    private val windowMs: Long = MediaToggleLogic.DOUBLE_FIRE_WINDOW_MS
) {
    private var lastPkg: String? = null
    private var lastAtMs = Long.MIN_VALUE / 2

    /** True = accept this tap; false = twin of the last one. */
    @Synchronized
    fun accept(pkg: String, nowMs: Long): Boolean {
        if (pkg == lastPkg && nowMs - lastAtMs in 0..windowMs) {
            return false
        }
        lastPkg = pkg
        lastAtMs = nowMs
        return true
    }
}

// ---- 2. Download-complete text ----

/**
 * Completion text classification. Explicit completion phrases
 * win BEFORE the "downloading" veto ("Download complete.
 * Downloading next file…" is complete), and saved/successful
 * forms count. A bare "downloading…" never does.
 */
object DownloadCompleteTextLogic {
    private val EXPLICIT = listOf(
        "finished downloading", "download complete",
        "download completed", "download finished",
        "download done", "download successful",
        "successfully downloaded", "downloaded successfully",
        "download saved", "saved to downloads",
        "saved in downloads", "file saved"
    )
    private val VETO = listOf(
        "download failed", "download paused",
        "download starting", "downloading", "download now",
        "will download", "download pending", "download queued",
        "download stopped", "download cancelled",
        "download canceled", "download error",
        "tap to download", "download will", "download incomplete"
    )

    fun isComplete(title: String, text: String): Boolean {
        val s = (title + " " + text).lowercase()
        if (EXPLICIT.any { s.contains(it) }) return true
        if (VETO.any { s.contains(it) }) return false
        // Saved/successful with a download/file context.
        if ((s.contains("saved") || s.contains("successful")) &&
            (s.contains("download") || s.contains("file"))
        ) return true
        // Legacy Chrome-style bare completion (progress-card
        // context only; callers gate on that).
        return listOf(
            "downloaded", "complete", "finished", "done"
        ).any { s.contains(it) }
    }

    /** Moment-celebration form: stricter, no bare "done". */
    fun isMomentComplete(allLower: String): Boolean {
        if (EXPLICIT.any { allLower.contains(it) }) return true
        if (VETO.any { allLower.contains(it) }) return false
        return (allLower.contains("saved") ||
            allLower.contains("successful")) &&
            (allLower.contains("download") ||
                allLower.contains("file"))
    }
}

// ---- 3. Watt label ----

/** Watts are battery-side; say so wherever the number shows. */
object WattLabelLogic {
    fun intoBattery(wattsText: String): String =
        if (wattsText.isBlank()) "" else "$wattsText into battery"
}

// ---- 8/9/13. Repair + Home honesty copy ----

object RepairCopyLogic {
    /** Xiaomi family (HyperOS/MIUI): floating notifications are
     *  a per-app system toggle our banner block cannot stop. */
    fun isXiaomi(manufacturer: String?, brand: String?): Boolean {
        val m = listOfNotNull(manufacturer, brand)
            .joinToString(" ").lowercase()
        return "xiaomi" in m || "redmi" in m || "poco" in m
    }

    const val DUPLICATE_HELP =
        "Turn on Hide phone banners in Notifications. " +
            "Sound and shade stay.\n" +
            "Xiaomi / HyperOS: also turn off Floating " +
            "notifications for that app in phone Settings — " +
            "HyperOS shows those itself, so Hide phone " +
            "banners alone cannot stop the duplicate."

    const val XIAOMI_REPAIR_TITLE = "Duplicate pop-ups on Xiaomi?"
    const val XIAOMI_REPAIR_BODY =
        "HyperOS Floating notifications are per app: " +
            "phone Settings → Apps → the app → " +
            "Notifications → turn off Floating notifications. " +
            "Hide phone banners cannot stop those."
}

// ---- 11. Onboarding decisions ----

object OnboardingGateLogic {
    /**
     * Setup may complete only with notification access AND a
     * floating route (Accessibility, or Show-over-apps when
     * Accessibility was skipped). Later-tapping through with
     * both missing used to mark setup complete on a dead island.
     */
    fun canComplete(
        listenerBound: Boolean,
        accessibilityBound: Boolean,
        overlayGranted: Boolean
    ): Boolean = listenerBound &&
        (accessibilityBound || overlayGranted)

    /** Overlay step appears only when Accessibility is skipped. */
    fun needsOverlayStep(
        accessibilityBound: Boolean,
        accessibilitySkipped: Boolean,
        overlayGranted: Boolean
    ): Boolean = !accessibilityBound && accessibilitySkipped &&
        !overlayGranted

    fun isSamsung(manufacturer: String?, brand: String?): Boolean {
        val m = listOfNotNull(manufacturer, brand)
            .joinToString(" ").lowercase()
        return "samsung" in m
    }

    const val SAMSUNG_A11Y_HINT =
        "Samsung: Settings → Accessibility → Installed " +
            "apps → Mohnish Island → On."
}

// ---- 12. Live Update row + artwork box ----

object LiveUpdateRowLogic {
    /** Promoted Live Updates exist on Android 16 (SDK 36)+. */
    fun supported(sdkInt: Int): Boolean = sdkInt >= 36

    fun subtitle(sdkInt: Int): String =
        if (supported(sdkInt)) {
            "Downloads and timers, Android 16"
        } else {
            "Needs Android 16 — not on this phone"
        }
}

object ArtworkBoxLogic {
    /**
     * Wide artwork (video thumbs, aspect > 1.3) gets the wide
     * box whatever app sent it; square/portrait art keeps the
     * square box. Unknown size falls back to the package rule.
     */
    fun isWide(bitmapWidth: Int, bitmapHeight: Int): Boolean =
        bitmapWidth > 0 && bitmapHeight > 0 &&
            bitmapWidth.toFloat() / bitmapHeight > 1.3f

    fun widthDp(
        pkg: String?, condensed: Boolean,
        bitmapWidth: Int, bitmapHeight: Int
    ): Int = when {
        isWide(bitmapWidth, bitmapHeight) && condensed -> 76
        isWide(bitmapWidth, bitmapHeight) -> 96
        bitmapWidth > 0 && bitmapHeight > 0 ->
            if (condensed) 48 else 60
        else -> MediaCardLogic.artWidthDp(pkg, condensed)
    }

    fun heightDp(
        pkg: String?, condensed: Boolean,
        bitmapWidth: Int, bitmapHeight: Int
    ): Int = when {
        isWide(bitmapWidth, bitmapHeight) && condensed -> 43
        isWide(bitmapWidth, bitmapHeight) -> 54
        bitmapWidth > 0 && bitmapHeight > 0 ->
            if (condensed) 48 else 60
        else -> MediaCardLogic.artHeightDp(pkg, condensed)
    }
}

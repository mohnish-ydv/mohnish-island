package com.mohnish.island

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.os.Handler
import android.os.Looper
import android.os.SystemClock

/**
 * Built-in preview cards for Supported Apps play buttons.
 * Studies 2026-12-15: previews are pill-first — present() lands
 * collapsed on the pill, tap expands, collapse returns to the
 * pill, swipe swaps through the rotation. A preview auto-closes
 * after 5s (v4.2.21 owner bug: it stayed forever, even after
 * leaving the app) or immediately when the app leaves the
 * foreground. The timer is scoped to the exact preview card id
 * + generation and re-checks isPreview before removing, so it
 * can never kill a real live alert (locked: real live alerts
 * never auto-hide). Every preview is tagged
 * isPreview (immune to live-source deletion) and the charging
 * preview shows the real battery level.
 */
object Previews {
    private val handler = Handler(Looper.getMainLooper())
    private var progressGeneration = 0
    private var closeGeneration = 0
    private val closeRunnables = mutableMapOf<String, Runnable>()

    const val AUTO_CLOSE_MS = 5_000L

    /** Remove every preview card now (app leaving foreground).
     *  Real cards are untouched: removePreviewCards filters
     *  isPreview only. */
    fun clearAll() {
        closeGeneration++
        closeRunnables.values.forEach { handler.removeCallbacks(it) }
        closeRunnables.clear()
        progressGeneration++
        GlimpseHub.clearPreviewOtp("preview_otp")
        IslandState.removePreviewCards()
        OverlayController.refreshVisibility()
    }

    /** Extend the auto-close window (calibration sliders). */
    fun rearm() {
        val preview = IslandState.state.value.cards
            .firstOrNull { it.isPreview } ?: return
        scheduleAutoClose(preview.id)
    }

    private fun scheduleAutoClose(
        cardId: String, delayMs: Long = AUTO_CLOSE_MS
    ) {
        val generation = ++closeGeneration
        closeRunnables.remove(cardId)?.let {
            handler.removeCallbacks(it)
        }
        val runnable = Runnable {
            closeRunnables.remove(cardId)
            val card = IslandState.state.value.cards
                .firstOrNull { it.id == cardId }
            // Scope guard: only this exact preview may close.
            if (card != null && card.isPreview) {
                if (cardId == "preview_otp") {
                    GlimpseHub.clearPreviewOtp(cardId)
                }
                IslandState.removeCard(cardId)
                OverlayController.refreshVisibility()
            }
        }
        closeRunnables[cardId] = runnable
        handler.postDelayed(runnable, delayMs)
    }

    private fun sampleArt(): Bitmap {
        val bmp = Bitmap.createBitmap(296, 296, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.shader = LinearGradient(
            0f, 0f, 296f, 296f,
            intArrayOf(0xFFCFE6F7.toInt(), 0xFF6F9FC4.toInt(), 0xFF274B6B.toInt()),
            null, Shader.TileMode.CLAMP
        )
        canvas.drawRect(0f, 0f, 296f, 296f, paint)
        paint.shader = null
        paint.color = 0xFFFFFFFF.toInt()
        paint.textSize = 34f
        paint.isFakeBoldText = true
        paint.textAlign = Paint.Align.CENTER
        canvas.drawText("KILLERS", 148f, 130f, paint)
        return bmp
    }

    private var liveUpdateTap = 0
    private val variantTaps = mutableMapOf<String, Int>()

    /** Each tap cycles that preview's story variants. */
    private fun variant(key: String): Int {
        val tap = variantTaps[key] ?: 0
        variantTaps[key] = tap + 1
        return PreviewCatalog457.variantAt(key, tap)
    }

    fun show(context: Context, key: String) {
        Prefs.init(context)
        if (!MasterSwitchLogic.previewAllowed(Prefs.masterEnabled)) {
            // Master off: never a silent dead button — a
            // readable popup (owner popup-not-toast rule).
            ImportantPopupHub.show(
                context, "preview_master_off",
                "Island is off",
                "Turn on the power switch on Home, " +
                    "then tap preview again."
            )
            return
        }
        IslandService.start(context)
        OverlayController.attach(context)
        val card: CardData = when (key) {
            "media" -> CardData(
                type = CardType.MEDIA, id = "preview_media", isPreview = true,
                title = "Glamorous Indie Rock & Roll", subtitle = "The Killers",
                artBitmap = sampleArt(),
                isPlaying = variant("media") == 0,
                positionMs = 87_000, durationMs = 253_000, progress = 87f / 253f
            )
            // Gravl = workout rest timer: lime hourglass, 00:45
            // "Rest time", counts down live in pill and card.
            "gravl" -> CardData(
                type = CardType.GRAVL, id = "preview_gravl",
                isPreview = true, isOngoing = true,
                title = RestTimerLogic.format(
                    RestTimerLogic.PREVIEW_SECONDS * 1000
                ),
                subtitle = RestTimerLogic.LABEL,
                labelText = RestTimerLogic.LABEL,
                appName = "Gravl",
                accent = androidx.compose.ui.graphics.Color(
                    RestTimerLogic.LIME_ARGB
                ),
                extra = mapOf(
                    "kind" to RestTimerLogic.KIND,
                    // Down anchor = deadline (ElapsedAnchorLogic).
                    "anchorElapsedMs" to (SystemClock.elapsedRealtime() +
                        RestTimerLogic.PREVIEW_SECONDS * 1000).toString(),
                    "anchorUp" to "false", "paused" to "false",
                    "frozenMs" to "0"
                )
            )
            // Message/call alerts: their own key (was "gravl").
            // Cycles message/grouped/incoming/outgoing/ongoing
            // for QA (FIX425-MESSAGE-CALL §8.6).
            "message_alerts" -> CardData(
                type = CardType.GRAVL, id = "preview_message_alerts",
                isPreview = true,
                title = "Sam Beckman",
                subtitle = "Hello there — kal milte hain, pakka?",
                body = "Hello there — kal milte hain, pakka?",
                appName = "WhatsApp", packageName = "com.whatsapp",
                accent = androidx.compose.ui.graphics.Color(0xFF25D366),
                actions = listOf(
                    CardAction("read", "Mark as read"),
                    CardAction("mute", "Mute"),
                    CardAction(
                        "reply", "Reply", remoteInputKey = "reply",
                        remoteInputLabel = "Message…"
                    ),
                    CardAction("decline", "Decline"),
                    CardAction("video", "Video"),
                    CardAction("answer", "Answer"),
                    CardAction("hangup", "Hang up"),
                    CardAction("speaker", "Speaker"),
                    CardAction("hold", "Hold")
                ),
                extra = mapOf(
                    "previewCycle" to "true", "call" to "false",
                    "msgCount" to "1",
                    "postTime" to System.currentTimeMillis().toString()
                )
            )
            "navigation" -> {
                val phase = listOf(
                    "GUIDING", "REROUTING", "ARRIVED"
                )[variant("navigation")]
                CardData(
                    type = CardType.NAVIGATION, id = "preview_nav",
                    isPreview = true,
                    title = when (phase) {
                        "REROUTING" -> "Rerouting…"
                        "ARRIVED" -> "You have arrived"
                        else ->
                            "350 m · At the roundabout, take the 2nd exit"
                    },
                    subtitle = "6 min · 4.9 km · Arrive 12:12",
                    progress = 0.4f,
                    extra = mapOf(
                        "maneuver" to "ROUNDABOUT", "phase" to phase,
                        "distanceText" to "350 m", "hasExit" to "true"
                    ),
                    actions = listOf(
                        CardAction("exit", "Exit navigation"))
                )
            }
            "flashlight" -> {
                FlashlightSource.start(context, from = "preview", publishAfter = false)
                val card = CardData(
                    type = CardType.FLASHLIGHT, id = "preview_flashlight", isPreview = true,
                    title = "Flashlight",
                    subtitle = FlashlightSource.subtitle(),
                    percent = FlashlightSource.displayPercent(),
                    progress = FlashlightSource.displayFraction(),
                    isOn = FlashlightSource.isOn,
                    extra = mapOf(
                        "strengthSupported" to
                            FlashlightSource.strengthSupported.toString(),
                        "sliderInteractive" to
                            FlashlightSource.sliderInteractive.toString(),
                        "maxLevel" to
                            FlashlightSource.effectiveMaxLevel.toString(),
                        "level" to FlashlightSource.currentLevel.toString()
                    )
                )
                present(card)
                return
            }
            // Timer preview: 00:04:59 counting down, grey label,
            // pill = hourglass + 04m. Trio + "+1 min" actions so
            // the scalloped trio / circle +1m all show.
            "clock" -> {
                // Cycle: timer, stopwatch, pomodoro
                // focus / rest / long rest stories.
                val v = variant("clock")
                val pomoPhase = listOf(
                    null, null, "FOCUS", "REST", "LONG_REST")[v]
                CardData(
                    type = CardType.CLOCK, id = "preview_clock",
                    isPreview = true,
                    title = when (v) {
                        1 -> "00:01:23"
                        2 -> "24:59"
                        3 -> "04:59"
                        4 -> "14:59"
                        else -> "00:04:59"
                    },
                    subtitle = when (v) {
                        1 -> "Stopwatch"
                        2 -> "Focus"
                        3 -> "Rest"
                        4 -> "Long rest"
                        else -> "Timer"
                    },
                    timeText = "00:04:59",
                    labelText = when (v) {
                        1 -> "Stopwatch"
                        2, 3, 4 -> "Pomodoro"
                        else -> "Timer"
                    },
                    extra = buildMap {
                        put("kind",
                            if (v == 1) "stopwatch" else "timer")
                        put("anchorElapsedMs",
                            (SystemClock.elapsedRealtime() +
                                if (v == 1) -83_000
                                else ClockPillLogic.PREVIEW_TIMER_MS)
                                .toString())
                        put("anchorUp",
                            if (v == 1) "true" else "false")
                        put("paused", "false")
                        put("frozenMs", "0")
                        if (pomoPhase != null) {
                            put("pomodoro", "true")
                            put("pomodoroPhase", pomoPhase)
                            put("durationMs", "1500000")
                        }
                    },
                    actions = listOf(
                        CardAction("pause", "Pause"),
                        CardAction("add_minute", "+1 min"),
                        CardAction("reset", "Reset"),
                        CardAction("close", "✕")
                    )
                )
            }
            "screen_recording" -> CardData(
                type = CardType.SCREEN_RECORDING,
                id = "preview_screen_recording", isPreview = true,
                title = "Screen recording", subtitle = "recording",
                isOn = true,
                extra = mapOf(
                    "route" to "displayOnly",
                    "paused" to (variant("screen_recording") == 1)
                        .toString(),
                    "anchorElapsedMs" to
                        (SystemClock.elapsedRealtime() - 65_000)
                            .toString(),
                    "anchorUp" to "true", "frozenMs" to "0"
                )
            )
            "charging" -> {
                BatterySource.refresh(context)
                val fullVariant = variant("charging") == 1
                val real = IslandState.cardOf(CardType.CHARGING)
                if (real != null && !real.isPreview &&
                    !fullVariant) {
                    IslandState.bringToTopId(real.id)
                    // Piku on: replay the exact owner flow
                    // on the real card (story -> collapsed
                    // pill -> tap = original wave card).
                    if (!IslandState.startPikuLiveStory(real) &&
                        !IslandState
                            .scheduleTestPreviewStory(real)) {
                        IslandState.setExpanded(
                            PreviewPresentation.INITIAL_EXPANDED
                        )
                    }
                    OverlayController.refreshVisibility()
                    return
                }
                // Tap 1: real battery. Tap 2: full-charge
                // unplug story preview (labelled by card).
                // Blank snapshot (not charging / no sample yet)
                // seeds sample stats so the preview never shows
                // the frozen --V/--W card of v457; real values
                // always win when present.
                val level = when {
                    fullVariant -> 100
                    BatterySource.level in 1..100 ->
                        BatterySource.level
                    else -> 56
                }
                val seedV = BatterySource.voltageText
                    .ifBlank { "4.2 V" }
                val seedW = BatterySource.wattsText
                    .ifBlank { "~18 W" }
                val seedA = BatterySource.ampsText
                    .ifBlank { "4.3 A" }
                val seedTemp = BatterySource.tempText
                    .ifBlank { "34°" }
                val seedTempC = BatterySource.tempCText
                    .ifBlank { "34.0" }
                val seedRemain = BatterySource.remainText
                    .ifBlank { "~38 min to full" }
                CardData(
                    type = CardType.CHARGING, id = "preview_charging", isPreview = true,
                    title = "Charging",
                    subtitle = if (fullVariant) "Fully charged"
                    else seedRemain,
                    percent = level,
                    progress = level / 100f, isOn = true,
                    extra = mapOf(
                        "voltageText" to seedV,
                        "wattsText" to seedW,
                        "ampsText" to seedA,
                        "tempText" to seedTemp,
                        "calibrated" to
                            BatterySource.wattsCalibrated.toString(),
                        "provisional" to
                            BatterySource.wattsProvisional
                                .toString(),
                        "remain" to if (fullVariant)
                            "Fully charged" else seedRemain,
                        "eta" to if (fullVariant)
                            "Fully charged" else seedRemain,
                        "tempC" to seedTempC
                    )
                )
            }
            // Delivery & rides seed (was missing: play button
            // did nothing). Each tap cycles the journey stage
            // confirmed -> preparing -> picked up -> on the
            // way -> delivered, pet work follows the stage.
            "live_update" -> {
                val stage = PreviewCatalog454.liveStageAt(
                    liveUpdateTap++)
                val segments = (0..3).map {
                    LiveUpdateLogic.Segment(25, 0)
                }
                CardData(
                    type = CardType.LIVE_UPDATE,
                    id = "preview_live_update",
                    isPreview = true, isOngoing = true,
                    title = PreviewCatalog454.LIVE_STAGES[stage],
                    subtitle = "Arriving in 12 min",
                    appName = "Delivery",
                    percent = stage * 25,
                    progress = PreviewCatalog454
                        .liveFraction(stage),
                    accent = androidx.compose.ui.graphics.Color(
                        0xFF00B8A9
                    ),
                    extra = mapOf(
                        "stageIndex" to stage.toString(),
                        "segments" to LiveUpdateLogic
                            .encodeSegments(segments),
                        "points" to LiveUpdateLogic.encodePoints(
                            (0..4).map {
                                LiveUpdateLogic.Point(it * 25, 0)
                            }),
                        "styledByProgress" to "true",
                        "shortCritical" to "12 min"
                    )
                )
            }
            "sports_score" -> sportsCard()
            // Voice preview counts up from 00:00 (anchor = now).
            "voice_recorder" -> CardData(
                type = CardType.VOICE, id = "preview_voice", isPreview = true,
                title = "Recording", subtitle = "00:00", timeText = "00:00",
                isOn = true,
                extra = mapOf(
                    "anchorElapsedMs" to
                        SystemClock.elapsedRealtime().toString(),
                    "anchorUp" to "true",
                    "paused" to (variant("voice_recorder") == 1)
                        .toString(),
                    "frozenMs" to "0"
                ),
                actions = listOf(CardAction("pause", "Pause"), CardAction("stop", "Stop"))
            )
            // Progress preview animates 0 -> 100 in ~8s (see
            // startProgressPreview); it starts at the 0 frame.
            "progress_indication" -> {
                // Cycle: downloading, complete, failed.
                when (variant("progress_indication")) {
                    1 -> CardData(
                        type = CardType.PROGRESS,
                        id = "preview_progress", isPreview = true,
                        isOngoing = true, title = "Download complete",
                        subtitle = "file.zip", appName = "Chrome",
                        percent = 100, progress = 1f)
                    2 -> CardData(
                        type = CardType.PROGRESS,
                        id = "preview_progress", isPreview = true,
                        isOngoing = true, title = "Download failed",
                        subtitle = "file.zip", appName = "Chrome",
                        percent = 62, progress = 0.62f,
                        extra = mapOf("failed" to "true"))
                    else -> {
                        val frame = ProgressPreviewLogic.frame(0L)
                        val card = CardData(
                            type = CardType.PROGRESS,
                            id = "preview_progress",
                            isPreview = true, isOngoing = true,
                            title = "Downloading file…",
                            subtitle = frame.subtitle,
                            appName = "Chrome",
                            percent = frame.percent,
                            progress = frame.fraction
                        )
                        present(card)
                        startProgressPreview(card)
                        return
                    }
                }
            }
            "app_uninstalled" -> CardData(
                type = CardType.UNINSTALL, id = "preview_uninstall",
                isPreview = true, isOngoing = true,
                title = "Example app", subtitle = "Uninstalled",
                appName = "Example app"
            )
            // v4.2.27: OTP/payment previews (were missing, so the
            // Live activities play buttons did nothing).
            "otp" -> {
                val card = CardData(
                    type = CardType.OTP, id = "preview_otp",
                    isPreview = true,
                    title = "Messages", appName = "Messages",
                    accent = androidx.compose.ui.graphics.Color(
                        0xFFFFB040
                    ),
                    extra = mapOf(
                        "arrivedElapsedMs" to
                            SystemClock.elapsedRealtime().toString(),
                        "undo" to "false",
                        "redacted" to "false",
                        "source" to "preview"
                    )
                )
                present(card)
                // Sample code, preview only; cleared on auto-close.
                GlimpseHub.seedPreviewOtp(card.id, "482913")
                return
            }
            "payment" -> CardData(
                type = CardType.PAYMENT, id = "preview_payment",
                isPreview = true,
                title = "Paid", appName = "Google Pay",
                accent = androidx.compose.ui.graphics.Color(
                    0xFF30D158
                ),
                extra = mapOf(
                    "amountText" to "₹499",
                    "amountValue" to "499.0",
                    "payee" to "Chai Point",
                    "celebrate" to "true"
                )
            )
            "countdown" -> CardData(
                type = CardType.COUNTDOWN, id = "preview_countdown",
                isPreview = true, title = "Boards · 17 Feb",
                subtitle = "54 days to go", percent = -1,
                extra = mapOf("days" to "54")
            )
            "volume" -> { VolumeSource.show(context); OverlayController.refreshVisibility(); return }
            "widget" -> { Actions.run(context, "widget"); return }
            else -> return
        }
        present(card)
    }

    /**
     * Pet gallery test: one deterministic preview card per
     * READY live variant, presented through the exact
     * production path (upsert -> story strip -> collapsed
     * pill -> tap = original card). Tagged isPreview;
     * state fields mirror the real producers so the
     * registry gate selects exactly this variant.
     */
    fun showPetVariant(context: Context, alertId: String) {
        if (alertId == "charging") {
            show(context, "charging"); return
        }
        Prefs.init(context)
        if (!MasterSwitchLogic.previewAllowed(
                Prefs.masterEnabled)) {
            ImportantPopupHub.show(
                context, "preview_master_off",
                "Island is off",
                "Turn on the power switch on Home, " +
                    "then tap preview again.")
            return
        }
        IslandService.start(context)
        OverlayController.attach(context)
        val now = SystemClock.elapsedRealtime()
        fun anchor(up: Boolean, offsetMs: Long) = mapOf(
            "anchorElapsedMs" to (now + offsetMs).toString(),
            "anchorUp" to up.toString(),
            "paused" to "false", "frozenMs" to "0")
        val card: CardData = when (alertId) {
            "media", "media_paused" -> CardData(
                type = CardType.MEDIA, id = "preview_media",
                isPreview = true,
                title = "Glamorous Indie Rock & Roll",
                subtitle = "The Killers",
                artBitmap = sampleArt(),
                isPlaying = alertId == "media",
                positionMs = 87_000, durationMs = 253_000,
                progress = 87f / 253f)
            "gravl_message" -> CardData(
                type = CardType.GRAVL,
                id = "preview_message_alerts",
                isPreview = true, title = "Sam Beckman",
                subtitle = "Hello there — kal milte hain",
                body = "Hello there — kal milte hain",
                appName = "WhatsApp",
                packageName = "com.whatsapp",
                accent = androidx.compose.ui.graphics
                    .Color(0xFF25D366),
                extra = mapOf("msgCount" to "1",
                    "call" to "false"))
            "gravl_notification" -> CardData(
                type = CardType.GRAVL,
                id = "preview_notification",
                isPreview = true, title = "Example app",
                subtitle = "Something happened",
                appName = "Example app",
                extra = mapOf("msgCount" to "0"))
            "gravl_rest" -> CardData(
                type = CardType.GRAVL, id = "preview_gravl",
                isPreview = true, isOngoing = true,
                title = RestTimerLogic.format(45_000),
                subtitle = RestTimerLogic.LABEL,
                labelText = RestTimerLogic.LABEL,
                appName = "Gravl",
                extra = mapOf(
                    "kind" to RestTimerLogic.KIND) +
                    anchor(false, 45_000))
            "navigation", "navigation_left" -> CardData(
                type = CardType.NAVIGATION, id = "preview_nav",
                isPreview = true,
                title = if (alertId == "navigation")
                    "350 m · Turn right" else "350 m · Turn left",
                subtitle = "6 min · 4.9 km",
                progress = 0.4f,
                extra = mapOf(
                    "maneuver" to if (alertId == "navigation")
                        "RIGHT" else "LEFT",
                    "phase" to "GUIDING",
                    "distanceText" to "350 m"))
            "clock_timer", "clock_timer_finish",
            "clock_stopwatch", "clock_pomodoro",
            "clock_pomodoro_break" -> CardData(
                type = CardType.CLOCK, id = "preview_clock",
                isPreview = true, isOngoing = true,
                title = when (alertId) {
                    "clock_stopwatch" -> "00:01:23"
                    "clock_pomodoro" -> "24:59"
                    "clock_pomodoro_break" -> "04:59"
                    "clock_timer_finish" -> "00:00"
                    else -> "00:04:59"
                },
                subtitle = when (alertId) {
                    "clock_stopwatch" -> "Stopwatch"
                    "clock_pomodoro" -> "Focus"
                    "clock_pomodoro_break" -> "Rest"
                    else -> "Timer"
                },
                labelText = when (alertId) {
                    "clock_stopwatch" -> "Stopwatch"
                    "clock_pomodoro",
                    "clock_pomodoro_break" -> "Pomodoro"
                    else -> "Timer"
                },
                extra = buildMap {
                    put("kind", if (alertId ==
                        "clock_stopwatch") "stopwatch"
                        else "timer")
                    putAll(anchor(
                        alertId == "clock_stopwatch",
                        if (alertId == "clock_stopwatch")
                            -83_000 else 299_000))
                    if (alertId == "clock_timer_finish")
                        put("timerState", "zero")
                    if (alertId.startsWith("clock_pomodoro")) {
                        put("pomodoro", "true")
                        put("pomoPhase",
                            if (alertId == "clock_pomodoro")
                                "FOCUS" else "REST")
                        put("durationMs", "1500000")
                    }
                })
            "screen_recording",
            "screen_recording_paused" -> CardData(
                type = CardType.SCREEN_RECORDING,
                id = "preview_screen_recording",
                isPreview = true, title = "Screen recording",
                subtitle = if (alertId ==
                    "screen_recording_paused") "paused"
                    else "recording",
                isOn = alertId == "screen_recording",
                extra = mapOf(
                    "paused" to (alertId ==
                        "screen_recording_paused").toString()) +
                    anchor(true, -65_000))
            "sports_score", "sports_finished" -> sportsCard()
                .copy(extra = sportsCard().extra + mapOf(
                    "status" to if (alertId ==
                        "sports_finished") "FT" else "LIVE"))
            "voice_recorder", "voice_recorder_paused" ->
                CardData(
                    type = CardType.VOICE, id = "preview_voice",
                    isPreview = true,
                    title = if (alertId ==
                        "voice_recorder_paused") "Paused"
                        else "Recording",
                    subtitle = "00:42", timeText = "00:42",
                    isOn = alertId == "voice_recorder",
                    extra = mapOf("paused" to (alertId ==
                        "voice_recorder_paused").toString()) +
                        anchor(true, -42_000))
            "progress_indication", "progress_complete" -> {
                val complete = alertId == "progress_complete"
                val card = CardData(
                    type = CardType.PROGRESS,
                    id = "preview_progress", isPreview = true,
                    isOngoing = true,
                    title = if (complete)
                        "Download complete"
                        else "Downloading file…",
                    subtitle = "file.zip", appName = "Chrome",
                    percent = if (complete) 100 else 0,
                    progress = if (complete) 1f else 0f)
                present(card)
                if (!complete) startProgressPreview(card)
                return
            }
            "app_uninstalled" -> CardData(
                type = CardType.UNINSTALL,
                id = "preview_uninstall", isPreview = true,
                isOngoing = true, title = "Example app",
                subtitle = "Uninstalled",
                appName = "Example app")
            "live_update_delivery",
            "live_update_delivery_arriving",
            "live_update_delivery_done",
            "live_update_ride",
            "live_update_ride_arrived" -> {
                val ride = alertId.contains("ride")
                val stage = when (alertId) {
                    "live_update_delivery_arriving" -> 3
                    "live_update_delivery_done",
                    "live_update_ride_arrived" -> 4
                    else -> 2
                }
                CardData(
                    type = CardType.LIVE_UPDATE,
                    id = "preview_live_update",
                    isPreview = true, isOngoing = true,
                    title = when (stage) {
                        4 -> if (ride) "Driver arrived"
                            else "Delivered"
                        3 -> "Arriving in 2 min"
                        else -> if (ride) "Driver on the way"
                            else "Order picked up"
                    },
                    subtitle = when (stage) {
                        4 -> if (ride) "Arrived" else "Delivered"
                        3 -> "Out for delivery"
                        else -> "Picked up"
                    },
                    appName = if (ride) "Ride" else "Delivery",
                    packageName = if (ride) "com.ubercab"
                        else "in.swiggy.android",
                    percent = stage * 25,
                    progress = stage / 4f,
                    extra = mapOf(
                        "stageIndex" to stage.toString(),
                        "liveState" to "stage$stage",
                        "shortCritical" to "12 min"))
            }
            "countdown" -> CardData(
                type = CardType.COUNTDOWN,
                id = "preview_countdown", isPreview = true,
                title = "Boards · 17 Feb",
                subtitle = "54 days to go", percent = -1,
                extra = mapOf("days" to "54"))
            else -> return
        }
        present(card)
    }

    /** Pill-first presentation: current pill = this preview,
     *  collapsed. Tap expands, outside-tap/chevron collapses back
     *  to the pill, swipe swaps. Auto-closes after 5s. */
    private fun present(card: CardData) {
        IslandState.upsertCard(card)
        IslandState.bringToTopId(card.id)
        // Piku on + eligible: upsert already started the
        // story (or replay it here for a repeat tap);
        // then collapsed pill, tap = original card.
        // Else pill-first exactly as before.
        // Auto-close = story + pill look.
        val pikuStory = IslandState.state.value
            .pikuStoryCardId == card.id ||
            IslandState.startPikuLiveStory(card)
        val story = pikuStory ||
            IslandState.scheduleTestPreviewStory(card)
        if (!story) {
            IslandState.setExpanded(
                PreviewPresentation.INITIAL_EXPANDED)
        }
        OverlayController.refreshVisibility()
        scheduleAutoClose(
            card.id,
            when {
                // Story + collapsed-pill look; download
                // scrub preview stays long enough to watch
                // the crate follow real percent to 100.
                pikuStory -> (PetStoryRegistry
                    .readyLive(card)?.totalMs
                    ?: PikuPetLogic.storyTotalMs) +
                    if (card.type == CardType.PROGRESS)
                        6_500L else 2_500L
                story -> StoryClock457.previewAutoCloseMs(card)
                else -> AUTO_CLOSE_MS
            })
    }

    /** Drive the progress preview 0 -> 100 over ~8s, updating
     *  percent/fraction and the MB/ETA subtitle from the formula.
     *  Stops if the card leaves or a re-tap restarts it; the
     *  5s preview auto-close still applies. */
    private fun startProgressPreview(card: CardData) {
        val generation = ++progressGeneration
        val startElapsed = SystemClock.elapsedRealtime()
        fun tick() {
            if (generation != progressGeneration) return
            val current = IslandState.state.value.cards
                .firstOrNull { it.id == card.id } ?: return
            val frame = ProgressPreviewLogic.frame(
                SystemClock.elapsedRealtime() - startElapsed
            )
            IslandState.upsertCard(
                current.copy(
                    percent = frame.percent,
                    progress = frame.fraction,
                    subtitle = frame.subtitle
                )
            )
            if (!frame.complete) {
                handler.postDelayed(
                    { tick() }, ProgressPreviewLogic.TICK_MS
                )
            }
        }
        handler.postDelayed({ tick() }, ProgressPreviewLogic.TICK_MS)
    }

    /** Single sports state (no cycling): Test match day 3. */
    private fun sportsCard(): CardData = CardData(
        type = CardType.SPORTS, id = "preview_sports", isPreview = true,
        title = "TEST MATCH · DAY 3", subtitle = "Australia lead by 74 runs",
        percent = -1, progress = 0.5f,
        extra = mapOf(
            "league" to "TEST MATCH · DAY 3", "status" to "LIVE",
            "session" to "SESSION 2",
            "team1" to "Australia", "team2" to "India",
            "score" to "286/4", "score2" to "212/10", "overs" to "92.3 overs",
            "batters" to "S. Smith 108* (214)\nT. Head 42* (67)",
            "bowler" to "J. Bumrah\n2/64",
            "lead" to "Australia lead by 74 runs",
            "timeline" to "Day 1|Day 2|Day 3|Day 4|Day 5",
            "timelinePos" to "2", "timelineLabel" to "DAY 3 · SESSION 2",
            "flag1" to "AU", "flag2" to "IN"
        )
    )
}

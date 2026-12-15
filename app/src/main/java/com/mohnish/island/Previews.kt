package com.mohnish.island

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.os.Handler
import android.os.Looper

/**
 * Built-in preview cards for Supported Apps play buttons.
 * v4.1: every preview is tagged isPreview (immune to live-source
 * deletion), expiry uses generation tokens (re-tap cannot be killed by
 * an old timer) and collapse-then-remove, and the charging preview
 * shows the real battery level instead of a fake 90%.
 */
object Previews {
    private var sportsIndex = 0
    private val tokens = PreviewTokens()
    private val handler = Handler(Looper.getMainLooper())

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

    fun show(context: Context, key: String) {
        IslandService.start(context)
        OverlayController.attach(context)
        val card: CardData = when (key) {
            "media" -> CardData(
                type = CardType.MEDIA, id = "preview_media", isPreview = true,
                title = "Glamorous Indie Rock & Roll", subtitle = "The Killers",
                artBitmap = sampleArt(), isPlaying = true,
                positionMs = 87_000, durationMs = 253_000, progress = 87f / 253f
            )
            "gravl" -> CardData(
                type = CardType.GRAVL, id = "preview_gravl", isPreview = true,
                title = "Mohnish", subtitle = "Island reply test — exact copy chahiye!",
                appName = "WhatsApp", packageName = "com.whatsapp",
                accent = androidx.compose.ui.graphics.Color(0xFF25D366),
                actions = listOf(
                    CardAction("read", "Mark as read"),
                    CardAction("mute", "Mute"),
                    CardAction("reply", "Reply", remoteInputKey = "reply", remoteInputLabel = "Message…")
                ),
                extra = mapOf("time" to "now")
            )
            "navigation" -> CardData(
                type = CardType.NAVIGATION, id = "preview_nav", isPreview = true,
                title = "350 m · At the roundabout, take the 2nd exit",
                subtitle = "6 min · 4.9 km · Arrive 12:12",
                progress = 0.4f,
                actions = listOf(CardAction("exit", "Exit navigation"))
            )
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
            "clock" -> CardData(
                type = CardType.CLOCK, id = "preview_clock", isPreview = true,
                title = "00:00:33", subtitle = "Elapsed time",
                timeText = "00:00:33", labelText = "Elapsed time",
                extra = mapOf("kind" to "stopwatch"),
                actions = listOf(
                    CardAction("pause", "Pause"),
                    CardAction("reset", "Reset"),
                    CardAction("close", "✕")
                )
            )
            "charging" -> {
                BatterySource.refresh(context)
                val real = IslandState.cardOf(CardType.CHARGING)
                if (real != null && !real.isPreview) {
                    IslandState.bringToTopId(real.id)
                    IslandState.setExpanded(true)
                    OverlayController.refreshVisibility()
                    return
                }
                // Real battery values, not the reference screenshot's 90%.
                val level = BatterySource.level
                CardData(
                    type = CardType.CHARGING, id = "preview_charging", isPreview = true,
                    title = "Charging",
                    subtitle = BatterySource.remainText.ifBlank { "Charging" },
                    percent = level,
                    progress = level / 100f, isOn = true,
                    extra = mapOf(
                        "voltage" to BatterySource.voltageText,
                        "watts" to BatterySource.wattsText,
                        "temp" to BatterySource.tempText,
                        "remain" to BatterySource.remainText
                    )
                )
            }
            "sports_score" -> sportsCard()
            "voice_recorder" -> CardData(
                type = CardType.VOICE, id = "preview_voice", isPreview = true,
                title = "Recording", subtitle = "00:23", timeText = "00:23",
                isOn = true,
                actions = listOf(CardAction("pause", "Pause"), CardAction("stop", "Stop"))
            )
            "progress_indication" -> CardData(
                type = CardType.PROGRESS, id = "preview_progress", isPreview = true,
                title = "Downloading file…", subtitle = "2.5 GB of 3.4 GB · 2s left",
                appName = "Chrome", percent = 75, progress = 0.75f
            )
            "volume" -> { VolumeSource.show(context); OverlayController.refreshVisibility(); return }
            "widget" -> { Actions.run(context, "widget"); return }
            else -> return
        }
        present(card)
    }

    private fun present(card: CardData) {
        IslandState.upsertCard(card)
        IslandState.bringToTopId(card.id)
        IslandState.setExpanded(true)
        OverlayController.refreshVisibility()
        val token = tokens.next(card.id)
        handler.postDelayed({
            if (tokens.isCurrent(card.id, token)) {
                IslandState.removeCard(card.id) // collapse-then-remove
            }
        }, 15_000)
    }

    private fun sportsCard(): CardData {
        val states = listOf(
            CardData(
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
            ),
            CardData(
                type = CardType.SPORTS, id = "preview_sports", isPreview = true,
                title = "IPL · LIVE", subtitle = "CSK need 8 off 2 balls",
                progress = 0.98f,
                extra = mapOf(
                    "league" to "IPL", "status" to "LIVE", "session" to "2ND INNINGS",
                    "team1" to "CSK", "team2" to "MI",
                    "score" to "175/5", "score2" to "182/8", "overs" to "19.4 ov · target 183",
                    "batters" to "Dhoni 32* (14)\nJadeja 18* (9)",
                    "bowler" to "Bumrah\n2/28",
                    "lead" to "CSK need 8 off 2 balls",
                    "timeline" to "1st Inn|2nd Inn", "timelinePos" to "1",
                    "timelineLabel" to "2ND INNINGS · 19.4 OV",
                    "flag1" to "CSK", "flag2" to "MI"
                )
            ),
            CardData(
                type = CardType.SPORTS, id = "preview_sports", isPreview = true,
                title = "Premier League · LIVE", subtitle = "Arsenal lead",
                progress = 0.72f,
                extra = mapOf(
                    "league" to "PREMIER LEAGUE", "status" to "LIVE", "session" to "2H",
                    "team1" to "Arsenal", "team2" to "Chelsea",
                    "score" to "2", "score2" to "1", "overs" to "67′",
                    "batters" to "Saka 34′\nØdegaard 58′",
                    "bowler" to "Palmer 45′",
                    "lead" to "Arsenal lead by 1",
                    "timeline" to "1H|HT|2H|FT", "timelinePos" to "2",
                    "timelineLabel" to "SECOND HALF · 67′",
                    "flag1" to "ARS", "flag2" to "CHE"
                )
            )
        )
        val card = states[sportsIndex % states.size]
        sportsIndex++
        return card
    }
}

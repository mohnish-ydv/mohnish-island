package com.mohnish.island

import android.app.Notification
import android.content.ComponentName
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Handler
import android.os.Looper
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import androidx.compose.ui.graphics.Color

/**
 * Gravl notification engine: classifies notifications into island cards
 * (recorder → clock → navigation → sports → progress → call → generic).
 */
class GravlNotificationListenerService : NotificationListenerService() {
    enum class DismissResult { DISMISSED, NOT_CLEARABLE, LISTENER_DEAD, NOT_FOUND }

    private val handler = Handler(Looper.getMainLooper())
    private val autoHide = mutableMapOf<String, Runnable>()
    private val autoHideSequences = mutableMapOf<String, Int>()
    private var autoHideCounter = 0

    override fun onListenerConnected() {
        super.onListenerConnected()
        instance = this
        Prefs.init(this)
        DiagLog.init(this)
        DiagLog.log(DiagLog.NOTIF, "listener connected")
        // Migration-bucket snapshot: which defaults/choices this phone
        // is actually in (never-set vs explicit), greppable in one line.
        DiagLog.log(
            DiagLog.NOTIF,
            "notifConfig enabled=${Prefs.notificationsEnabled} " +
                "enabledSet=${Prefs.notificationsEnabledSet} " +
                "appsConfigured=${Prefs.notificationAppsConfigured} " +
                "appsCount=${Prefs.notificationApps.size} " +
                "mode=${Prefs.notificationMode} " +
                "autoHide=${Prefs.notificationAutoHideSeconds} " +
                "blockBanner=${Prefs.blockAndroidBanner} " +
                "blockSet=${Prefs.blockAndroidBannerSet} " +
                "headsUpApplied=${Prefs.headsUpAppliedByUs}"
        )
        // Anchor: if ColorOS rebinds the listener after a kill, bring the
        // island back directly instead of relying on a blocked FGS start.
        if (Prefs.masterEnabled) {
            IslandService.armHeartbeat(this)
            IslandService.start(this)
            OverlayController.attach(this)
            FlashlightSource.start(this, from = "listener")
            BatterySource.start(this)
            CapsuleHub.start(this)
            MediaSource.start(this)
            HeadsUpBlock.reapply(this, "listener-connect", force = true)
        }
        try {
            val active = activeNotifications?.toList() ?: emptyList()
            DiagLog.log(DiagLog.SOURCE, "listener replay active=${active.size}")
            // Prune cards whose notification died while disconnected.
            IslandState.pruneStaleNotificationCards(active.map { it.key }.toSet())
            active.forEach { process(it, isNew = false) }
        } catch (e: Exception) {
            DiagLog.log(DiagLog.NOTIF, "replay failed ${e.javaClass.simpleName}: ${e.message}")
        }
    }

    override fun onListenerDisconnected() {
        instance = null
        try {
            requestRebind(ComponentName(this, GravlNotificationListenerService::class.java))
        } catch (e: Exception) { /* ignore */ }
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        sbn ?: return
        // Armour (root cause 3): a bad notification degrades to "no pill
        // for that notification", never process death / all pills gone.
        try {
            process(sbn, isNew = true)
        } catch (e: Exception) {
            DiagLog.log(
                DiagLog.NOTIF,
                "process FAILED pkg=${sbn.packageName} keyHash=${DiagLog.idHash(sbn.key)} " +
                    "${e.javaClass.simpleName}: ${e.message}"
            )
        }
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        sbn ?: return
        val key = sbn.key
        DiagLog.log(
            DiagLog.NOTIF,
            "removed pkg=${sbn.packageName} keyHash=${DiagLog.idHash(key)}"
        )
        if (dismissedKeys.remove(key)) {
            DiagLog.log(
                DiagLog.NOTIF,
                "removed suppressed (swipe-dismissed) keyHash=${DiagLog.idHash(key)}"
            )
            return
        }
        handler.postDelayed({
            try {
                // 360ms debounce against rapid re-posts (spec)
                val stillThere = try {
                    activeNotifications?.any { it.key == key } == true
                } catch (e: Exception) { false }
                if (!stillThere) {
                    cancelAutoHide("notif_$key")
                    // Only cards carrying this exact sbnKey; synthetic
                    // status cards (charging) can never match.
                    IslandState.removeBySbnKey(key)
                }
            } catch (e: Exception) {
                DiagLog.log(
                    DiagLog.NOTIF,
                    "removal FAILED keyHash=${DiagLog.idHash(key)} ${e.javaClass.simpleName}"
                )
            }
        }, 360)
    }

    private fun process(sbn: StatusBarNotification, isNew: Boolean) {
        if (sbn.packageName == packageName) return
        if (!Prefs.masterEnabled) {
            DiagLog.log(
                DiagLog.NOTIF,
                "decision=filtered reason=master_off pkg=${sbn.packageName} " +
                    "keyHash=${DiagLog.idHash(sbn.key)} new=$isNew"
            )
            return
        }
        if (!isNew && sbn.key in dismissedKeys) {
            DiagLog.log(
                DiagLog.NOTIF,
                "decision=filtered reason=dismissed_replay pkg=${sbn.packageName} " +
                    "keyHash=${DiagLog.idHash(sbn.key)}"
            )
            return
        }
        if (isNew) dismissedKeys.remove(sbn.key)
        DiagLog.log(
            DiagLog.NOTIF,
            "posted pkg=${sbn.packageName} keyHash=${DiagLog.idHash(sbn.key)} " +
                "new=$isNew ongoing=${sbn.isOngoing} " +
                "summary=${sbn.notification.flags and Notification.FLAG_GROUP_SUMMARY != 0} " +
                "category=${sbn.notification.category}"
        )
        val n = sbn.notification ?: return
        val extras = n.extras
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString() ?: ""
        val text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString() ?: ""
        val bigText = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString() ?: ""
        val subText = extras.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString() ?: ""
        val category = n.category ?: ""
        val pkg = sbn.packageName
        val appName = try {
            packageManager.getApplicationLabel(
                packageManager.getApplicationInfo(pkg, 0)
            ).toString()
        } catch (e: Exception) { pkg }
        val icon = loadIcon(sbn)
        val actions = extractActions(n)
        val isOngoing = sbn.isOngoing

        // 1) Voice recorder
        if (Prefs.integrationEnabled("voice_recorder") && isRecorder(pkg, title, text, actions)) {
            val saved = listOf(
                "saved to recorder", "recording saved", "saved recording",
                "recording complete", "recording finished", "recording saved successfully"
            ).any { (title + text).contains(it, true) }
            val paused = (title + text).contains("paused", true)
            val time = extractTime(title, text, extras)
            IslandState.upsertCard(
                CardData(
                    type = CardType.VOICE, id = "notif_${sbn.key}",
                    title = when { saved -> "Saved to Recorder"; paused -> "Paused"; else -> "Recording" },
                    subtitle = time, timeText = time,
                    appName = appName, packageName = pkg, iconBitmap = icon,
                    isOn = !paused && !saved,
                    actions = actions, contentIntent = n.contentIntent,
                    extra = mapOf("sbnKey" to sbn.key, "saved" to saved.toString()),
                    isOngoing = true
                )
            )
            DiagLog.log(DiagLog.NOTIF, "branch=recorder pkg=$pkg")
            return
        }
        if (isRecorder(pkg, title, text, actions)) {
            DiagLog.log(
                DiagLog.NOTIF,
                "branch=dropped:recorder-integration-off pkg=$pkg"
            )
        }

        // 2) Clock timer/stopwatch
        if (Prefs.integrationEnabled("clock") && isClock(pkg) &&
            n.flags and Notification.FLAG_GROUP_SUMMARY == 0
        ) {
            val time = extractTime(title, text, extras)
            val label = when {
                title.contains("timer", true) -> title
                text.contains("timer", true) -> "Timer"
                else -> "Elapsed time"
            }
            val kinds = actions.map { ActionMatch.classify(it.label, it.semanticAction) }
            val paused = ClockTimeLogic.isPaused(kinds)
            val showChronometer =
                extras.getBoolean("android.showChronometer", false)
            val countDown =
                extras.getBoolean("android.chronometerCountDown", false)
            // Paused: freeze at the time text Clock itself shows.
            val pausedElapsedMs = if (paused) parseTimeMs(time) else 0L
            IslandState.upsertCard(
                CardData(
                    type = CardType.CLOCK, id = "clock_" + if (label.contains("timer", true)) "timer" else "stopwatch",
                    title = time, subtitle = label,
                    timeText = time, labelText = label,
                    appName = appName, packageName = pkg, iconBitmap = icon,
                    isOn = !paused,
                    actions = actions, contentIntent = n.contentIntent,
                    extra = mapOf(
                        "sbnKey" to sbn.key,
                        "kind" to if (label.contains("timer", true)) "timer" else "stopwatch",
                        // Chronometer base IS notification.when (wall
                        // clock) + showChronometer. The old
                        // "android.chronometerBase" extra does not
                        // exist — that blanked stopwatch digits (D1).
                        "showChronometer" to showChronometer.toString(),
                        "countDown" to countDown.toString(),
                        "when" to sbn.notification.`when`.toString(),
                        "paused" to paused.toString(),
                        "pausedElapsedMs" to pausedElapsedMs.toString(),
                        "clearable" to sbn.isClearable.toString()
                    )
                )
            )
            DiagLog.log(
                DiagLog.NOTIF,
                "branch=clock pkg=$pkg showChronometer=$showChronometer " +
                    "countDown=$countDown paused=$paused " +
                    "actions=${actions.map { it.label }} semantics=${actions.map { it.semanticAction }}"
            )
            return
        }
        if (isClock(pkg)) {
            DiagLog.log(
                DiagLog.NOTIF, "branch=dropped:clock-integration-off pkg=$pkg"
            )
        }

        // 3) Navigation (Maps)
        if (Prefs.integrationEnabled("navigation") &&
            (pkg == "com.google.android.apps.maps" || category == Notification.CATEGORY_NAVIGATION)
        ) {
            val progressMax = extras.getInt(Notification.EXTRA_PROGRESS_MAX, 0)
            val progress = extras.getInt(Notification.EXTRA_PROGRESS, 0)
            val fraction = if (progressMax > 0) progress.toFloat() / progressMax else -1f
            IslandState.upsertCard(
                CardData(
                    type = CardType.NAVIGATION, id = "notif_${sbn.key}",
                    title = title.ifBlank { text },
                    subtitle = if (title.isNotBlank()) text else subText,
                    appName = appName, packageName = pkg, iconBitmap = icon,
                    progress = fraction,
                    actions = actions, contentIntent = n.contentIntent,
                    extra = mapOf("sbnKey" to sbn.key)
                )
            )
            DiagLog.log(DiagLog.NOTIF, "branch=nav pkg=$pkg")
            return
        }
        if (pkg == "com.google.android.apps.maps" ||
            category == Notification.CATEGORY_NAVIGATION
        ) {
            DiagLog.log(
                DiagLog.NOTIF, "branch=dropped:nav-integration-off pkg=$pkg"
            )
        }

        // 4) Sports (Google app)
        if (Prefs.integrationEnabled("sports_score") &&
            pkg == "com.google.android.googlequicksearchbox" &&
            isSports(title, text, bigText)
        ) {
            IslandState.upsertCard(
                parseSports(sbn, title, text, bigText, appName, icon, actions, n)
            )
            DiagLog.log(DiagLog.NOTIF, "branch=sports pkg=$pkg")
            return
        }

        // 5) Progress indication
        val progressMax = extras.getInt(Notification.EXTRA_PROGRESS_MAX, 0)
        val progressVal = extras.getInt(Notification.EXTRA_PROGRESS, 0)
        val indeterminate = extras.getBoolean(Notification.EXTRA_PROGRESS_INDETERMINATE, false)
        if (Prefs.integrationEnabled("progress_indication") &&
            (progressMax > 0 || indeterminate) &&
            pkg != "com.google.android.apps.maps" &&
            progressAllowed(pkg)
        ) {
            val pct = if (progressMax > 0) progressVal * 100 / progressMax else -1
            IslandState.upsertCard(
                CardData(
                    type = CardType.PROGRESS, id = "notif_${sbn.key}",
                    title = title.ifBlank { "Downloading file…" },
                    subtitle = text,
                    appName = appName, packageName = pkg, iconBitmap = icon,
                    percent = pct,
                    progress = if (progressMax > 0) progressVal.toFloat() / progressMax else -1f,
                    actions = actions, contentIntent = n.contentIntent,
                    extra = mapOf("sbnKey" to sbn.key, "indeterminate" to indeterminate.toString())
                )
            )
            if (pct >= 100) {
                handler.postDelayed({ IslandState.removeCard("notif_${sbn.key}") }, 2500)
            }
            DiagLog.log(DiagLog.NOTIF, "branch=progress pkg=$pkg pct=$pct")
            return
        }
        if (progressMax > 0 || indeterminate) {
            DiagLog.log(
                DiagLog.NOTIF,
                "branch=dropped:progress-filter pkg=$pkg " +
                    "integration=${Prefs.integrationEnabled("progress_indication")} " +
                    "allowed=${progressAllowed(pkg)}"
            )
        }

        // 6) Calls via Gravl card
        if (category == Notification.CATEGORY_CALL) {
            IslandState.upsertCard(
                CardData(
                    type = CardType.GRAVL, id = "notif_${sbn.key}",
                    title = title.ifBlank { "Incoming call" },
                    subtitle = text.ifBlank { "Incoming call" },
                    appName = appName, packageName = pkg, iconBitmap = icon,
                    accent = Color(0xFF34C759),
                    actions = actions, contentIntent = n.contentIntent,
                    extra = mapOf("sbnKey" to sbn.key, "call" to "true"),
                    isOngoing = true
                )
            )
            if (isNew) IslandState.setExpanded(true)
            DiagLog.log(DiagLog.NOTIF, "branch=call pkg=$pkg")
            return
        }

        // 7) Generic notifications. v4.2.1: ON for all apps unless the
        // user explicitly chose otherwise (user order; the reference
        // ships OFF + empty allowlist, which meant zero pills).
        // Group summaries stay dropped: the per-chat child carries the
        // Reply action; showing the summary would duplicate/break it.
        val ranking = Ranking()
        val rankingFound = try {
            currentRanking.getRanking(sbn.key, ranking)
        } catch (e: Exception) { false }
        val imp = NotificationGate.importance(
            rankingFound = rankingFound,
            rankingImportance = ranking.importance,
            channelImportance = try { ranking.channel?.importance } catch (e: Exception) { null }
        )
        val decision = NotificationGate.decision(
            notificationsEnabled = Prefs.notificationsEnabled,
            gravlEnabled = Prefs.integrationEnabled("gravl"),
            appsConfigured = Prefs.notificationAppsConfigured,
            allowedApps = Prefs.notificationApps,
            pkg = pkg,
            groupSummary = n.flags and Notification.FLAG_GROUP_SUMMARY != 0,
            ambient = rankingFound && ranking.isAmbient,
            importance = imp.value,
            ongoingService = isOngoing && category == Notification.CATEGORY_SERVICE,
            replayOk = NotificationGate.replayAllowed(
                isNew, isOngoing, sbn.postTime,
                System.currentTimeMillis(), Prefs.notificationAutoHideSeconds
            )
        )
        if (decision != "shown") {
            DiagLog.log(
                DiagLog.NOTIF,
                "decision=filtered reason=$decision pkg=$pkg " +
                    "keyHash=${DiagLog.idHash(sbn.key)} importance=${imp.value} " +
                    "src=${imp.source} ongoing=$isOngoing category=$category new=$isNew"
            )
            return
        }

        val accent = appAccent(pkg)
        IslandState.upsertCard(
            CardData(
                type = CardType.GRAVL, id = "notif_${sbn.key}",
                title = title.take(80), subtitle = text.take(120),
                body = bigText.take(240),
                appName = appName, packageName = pkg, iconBitmap = icon,
                accent = accent,
                actions = actions, contentIntent = n.contentIntent,
                extra = mapOf(
                    "sbnKey" to sbn.key, "time" to "now",
                    "clearable" to sbn.isClearable.toString()
                ),
                isOngoing = isOngoing
            )
        )
        DiagLog.log(
            DiagLog.NOTIF,
            "decision=shown reason=shown pkg=$pkg " +
                "keyHash=${DiagLog.idHash(sbn.key)} importance=${imp.value} " +
                "src=${imp.source} ongoing=$isOngoing category=$category new=$isNew " +
                "store=${ActivityStores.storeFor(CardType.GRAVL.key, isOngoing)}"
        )
        DiagLog.log(DiagLog.NOTIF, "branch=generic pkg=$pkg ongoing=$isOngoing")
        Prefs.noteRecentNotifPkg(pkg)
        // By id, not type: the pill just posted becomes current. On
        // replay, never steal current from a live status pill.
        if (isNew || IslandState.state.value.currentCard == null) {
            IslandState.bringToTopId("notif_${sbn.key}")
        }
        if (Prefs.notificationMode == "expanded" && isNew) {
            IslandState.setExpanded(true)
        }
        // Persistence policy: ongoing status (order tracking, upload)
        // never auto-hides; only transient notifications get the timer.
        if (PillPersistence.autoHideAllowed(CardType.GRAVL.key, isOngoing, false)) {
            scheduleAutoHide("notif_${sbn.key}")
        } else {
            cancelAutoHide("notif_${sbn.key}")
        }
    }

    private fun cancelAutoHide(cardId: String) {
        if (autoHide.remove(cardId)?.let { handler.removeCallbacks(it) } != null) {
            DiagLog.log(DiagLog.NOTIF, "auto-hide cancelled ${DiagLog.idField(cardId)}")
        }
    }

    private fun scheduleAutoHide(cardId: String) {
        autoHide.remove(cardId)?.let { handler.removeCallbacks(it) }
        // Identity + sequence guard (reference pattern): a stale timer
        // for an older presentation cannot dismiss a newer one.
        val sequence = ++autoHideCounter
        autoHideSequences[cardId] = sequence
        val r = Runnable {
            if (autoHideSequences[cardId] != sequence) {
                DiagLog.log(DiagLog.NOTIF, "auto-hide stale timer ignored ${DiagLog.idField(cardId)}")
                return@Runnable
            }
            try {
                val card = IslandState.state.value.cards.firstOrNull { it.id == cardId }
                when {
                    card == null || card.isPreview ||
                        PillPersistence.isStatusType(card.type.key) ||
                        card.isOngoing -> {
                        // Status pill: timer must not remove it.
                        autoHide.remove(cardId)
                        DiagLog.log(DiagLog.NOTIF, "auto-hide no-op (status) ${DiagLog.idField(cardId)}")
                    }
                    !IslandState.state.value.expanded -> {
                        autoHide.remove(cardId)
                        DiagLog.log(DiagLog.NOTIF, "auto-hide fire ${DiagLog.idField(cardId)}")
                        // Notification store ONLY; status pill resurfaces.
                        IslandState.expireNotification(cardId)
                    }
                    else -> {
                        // Re-check after collapse instead of keeping it forever.
                        scheduleAutoHide(cardId)
                    }
                }
            } catch (e: Exception) {
                DiagLog.log(DiagLog.NOTIF, "auto-hide FAILED ${DiagLog.idField(cardId)} ${e.javaClass.simpleName}")
            }
        }
        autoHide[cardId] = r
        DiagLog.log(
            DiagLog.NOTIF,
            "auto-hide scheduled ${DiagLog.idField(cardId)} in ${Prefs.notificationAutoHideSeconds}s"
        )
        handler.postDelayed(r, Prefs.notificationAutoHideSeconds * 1000L)
    }

    private fun extractActions(n: Notification): List<CardAction> {
        val list = mutableListOf<CardAction>()
        try {
            n.actions?.forEachIndexed { i, action ->
                try {
                    val label = action.title?.toString() ?: return@forEachIndexed
                    // Null-PI actions render as dead buttons: drop.
                    val pi = action.actionIntent ?: run {
                        DiagLog.log(
                            DiagLog.NOTIF,
                            "extractAction[$i] dropped null pendingIntent label=$label"
                        )
                        return@forEachIndexed
                    }
                    val remote = action.remoteInputs?.firstOrNull()
                    list.add(
                        CardAction(
                            id = "action_$i",
                            label = label,
                            pendingIntent = pi,
                            remoteInputKey = remote?.resultKey,
                            remoteInputLabel = remote?.label?.toString(),
                            semanticAction = try {
                                action.semanticAction
                            } catch (e: Exception) { 0 }
                        )
                    )
                } catch (e: Exception) {
                    DiagLog.log(
                        DiagLog.NOTIF,
                        "extractAction[$i] failed ${e.javaClass.simpleName}"
                    )
                }
            }
        } catch (e: Exception) {
            DiagLog.log(DiagLog.NOTIF, "extractActions failed ${e.javaClass.simpleName}")
        }
        return list
    }

    private fun loadIcon(sbn: StatusBarNotification): Bitmap? {
        return try {
            val drawable = packageManager.getApplicationIcon(sbn.packageName)
            val bmp = Bitmap.createBitmap(144, 144, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bmp)
            drawable.setBounds(0, 0, 144, 144)
            drawable.draw(canvas)
            bmp
        } catch (e: Exception) { null }
    }

    private fun appAccent(pkg: String): Color = when {
        pkg.contains("whatsapp") -> Color(0xFF25D366)
        pkg.contains("telegram") -> Color(0xFF2AABEE)
        pkg.contains("instagram") -> Color(0xFFE1306C)
        pkg.contains("messenger") -> Color(0xFF0084FF)
        else -> Color(0xFF3B82F6)
    }

    private fun isRecorder(pkg: String, title: String, text: String, actions: List<CardAction>): Boolean {
        val known = setOf(
            "com.google.android.apps.recorder", "com.google.android.apps.recorder.debug",
            "com.google.android.soundrecorder", "com.coloros.soundrecorder",
            "com.oplus.soundrecorder", "com.oneplus.soundrecorder",
            "com.android.soundrecorder", "com.motorola.audiorecorder",
            "com.sec.android.app.voicenote", "com.samsung.android.app.voicenote",
            "com.samsung.android.soundrecorder", "com.miui.soundrecorder",
            "com.vivo.soundrecorder", "com.transsion.soundrecorder",
            "com.huawei.soundrecorder", "com.realme.soundrecorder", "com.android.recorder"
        )
        if (pkg in known) return true
        if (pkg.contains("screenrecord", true) || pkg.contains("screen_record", true)) return false
        val hay = "$title $text".lowercase()
        val keywords = listOf(
            "currently recording", "recording in progress", "recording paused",
            "recording…", "recording...", "voice memo", "voice notes",
            "sound record", "audio record"
        )
        if (keywords.any { hay.contains(it) }) return true
        val pkgHints = listOf(
            "recorder", "voice_note", "voicenote", "voice_memo",
            "voicememo", "soundmemo", "audio_record", "audiorecord"
        )
        return pkgHints.any { pkg.contains(it, true) } &&
            actions.any {
                it.label.contains("pause", true) || it.label.contains("stop", true) ||
                    it.label.contains("resume", true)
            }
    }

    private fun isClock(pkg: String): Boolean =
        pkg in setOf(
            "com.google.android.deskclock", "com.android.deskclock",
            "app.expressiveclock", "app.expressiveclock.debug"
        ) || pkg.contains("deskclock") || pkg.contains("clock") && pkg.contains("coloros")

    private fun parseTimeMs(time: String): Long {
        val parts = time.trim().split(":")
        if (parts.size !in 2..3 || parts.any { it.isEmpty() || !it.all { c -> c.isDigit() } }) {
            return 0L
        }
        val nums = parts.map { it.toLong() }
        val sec = if (nums.size == 3) nums[0] * 3600 + nums[1] * 60 + nums[2]
            else nums[0] * 60 + nums[1]
        return sec * 1000L
    }

    private fun extractTime(title: String, text: String, extras: android.os.Bundle): String {
        val regex = Regex("""\d{1,2}:\d{2}(:\d{2})?""")
        return regex.find(title)?.value ?: regex.find(text)?.value ?: ""
    }

    private fun isSports(title: String, text: String, big: String): Boolean {
        val hay = "$title $text $big".lowercase()
        val keys = listOf(
            "live score", "sports", "premier league", "epl", "champions league",
            "la liga", "serie a", "nba", "nfl", "mlb", "nhl", "basketball",
            "hockey", "soccer", "football", "cricket", "wicket", "overs",
            "stumps", "big bash", "bbl", "ipl", "wbbl", "odi", "t20",
            "test match", "innings", "quarter", "period", "goal", "kickoff"
        )
        return keys.any { hay.contains(it) } ||
            Regex("""\d+\s*/\s*\d+""").containsMatchIn(hay)
    }

    private fun parseSports(
        sbn: StatusBarNotification, title: String, text: String, big: String,
        appName: String, icon: Bitmap?, actions: List<CardAction>, n: Notification
    ): CardData {
        val combined = "$title\n$text\n$big"
        val scoreMatches = Regex("""(\d+\s*/\s*\d+)""").findAll(combined).toList()
        val score = scoreMatches.getOrNull(0)?.value?.replace(" ", "")
            ?: Regex("""(\d+\s*[-–]\s*\d+)""").find(combined)?.value?.replace(" ", "")
            ?: title
        val score2 = scoreMatches.getOrNull(1)?.value?.replace(" ", "") ?: ""
        val vsMatch = Regex("""([A-Za-z .]+?)\s+(?:vs\.?|versus|v)\s+([A-Za-z .]+)""", RegexOption.IGNORE_CASE)
            .find(combined)
        val team1 = vsMatch?.groupValues?.get(1)?.trim()?.take(18) ?: "Team 1"
        val team2 = vsMatch?.groupValues?.get(2)?.trim()?.take(18) ?: "Team 2"
        val overs = Regex("""([\d.]+)\s*(overs|ov)""", RegexOption.IGNORE_CASE).find(combined)?.value ?: ""
        val league = when {
            combined.contains("test match", true) -> "TEST MATCH"
            combined.contains("ipl", true) -> "IPL"
            combined.contains("premier league", true) -> "PREMIER LEAGUE"
            combined.contains("nba", true) -> "NBA"
            else -> "LIVE SCORE"
        }
        val finished = combined.contains("full-time", true) ||
            combined.contains("final", true) || combined.contains("won by", true)
        return CardData(
            type = CardType.SPORTS, id = "notif_${sbn.key}",
            title = league, subtitle = text,
            appName = appName, packageName = sbn.packageName, iconBitmap = icon,
            progress = if (finished) 1f else 0.6f,
            actions = actions, contentIntent = n.contentIntent,
            extra = mapOf(
                "sbnKey" to sbn.key,
                "league" to league,
                "status" to if (finished) "FT" else "LIVE",
                "session" to "",
                "team1" to team1, "team2" to team2,
                "score" to score, "score2" to score2, "overs" to overs,
                "batters" to text, "bowler" to big.take(80),
                "lead" to text,
                "timeline" to "", "timelinePos" to "0", "timelineLabel" to "",
                "flag1" to team1.take(3).uppercase(), "flag2" to team2.take(3).uppercase()
            )
        )
    }

    private fun progressAllowed(pkg: String): Boolean {
        val set = Prefs.progressFilterPackages
        return if (Prefs.progressSelectedOnly) pkg in set else pkg !in set
    }

    companion object {
        @Volatile var instance: GravlNotificationListenerService? = null

        /** Keys dismissed by swipe: suppress removal-collapse race
         *  and replay resurrection (v4.2.2). Static so suppression
         *  survives listener death/rebind in-process. */
        val dismissedKeys = mutableSetOf<String>()

        /** Exact-component check (substring matching false-positives on
         *  a package merely containing ours). */
        fun isEnabled(context: android.content.Context): Boolean {
            val flat = android.provider.Settings.Secure.getString(
                context.contentResolver, "enabled_notification_listeners"
            )
            return AccessibilityParse.isEnabled(
                flat, context.packageName,
                GravlNotificationListenerService::class.java.name
            )
        }

        /** Granted in Settings AND actually bound (ColorOS can leave a
         *  listener granted-but-dead; symptom = no pills). */
        fun isBound(): Boolean = instance != null

        fun cancelNotification(key: String) {
            try { instance?.cancelNotification(key) } catch (e: Exception) { /* ignore */ }
        }

        /**
         * Swipe-dismiss commit (v4.2.2): cancel the shade copy and
         * arm suppression so onNotificationRemoved cannot collapse
         * the stack and replay cannot resurrect it. NOT_FOUND counts
         * as success for local removal; LISTENER_DEAD still records
         * suppression (user intent wins).
         */
        fun dismissNotification(key: String, cardId: String): DismissResult {
            val svc = instance
            if (svc == null) {
                dismissedKeys.add(key)
                DiagLog.log(
                    DiagLog.NOTIF,
                    "dismiss LISTENER_DEAD keyHash=${DiagLog.idHash(key)}"
                )
                return DismissResult.LISTENER_DEAD
            }
            val sbn = try {
                svc.activeNotifications?.firstOrNull { it.key == key }
            } catch (e: Exception) { null }
            if (sbn == null) {
                dismissedKeys.add(key)
                DiagLog.log(
                    DiagLog.NOTIF,
                    "dismiss NOT_FOUND keyHash=${DiagLog.idHash(key)}"
                )
                return DismissResult.NOT_FOUND
            }
            if (!sbn.isClearable) {
                DiagLog.log(
                    DiagLog.NOTIF,
                    "dismiss NOT_CLEARABLE keyHash=${DiagLog.idHash(key)}"
                )
                return DismissResult.NOT_CLEARABLE
            }
            svc.cancelAutoHide(cardId)
            dismissedKeys.add(key)
            return try {
                svc.cancelNotification(key)
                DiagLog.log(
                    DiagLog.NOTIF,
                    "dismiss DISMISSED keyHash=${DiagLog.idHash(key)}"
                )
                DismissResult.DISMISSED
            } catch (e: Exception) {
                DiagLog.log(
                    DiagLog.NOTIF,
                    "dismiss FAILED keyHash=${DiagLog.idHash(key)} ${e.javaClass.simpleName}"
                )
                DismissResult.LISTENER_DEAD
            }
        }

        /** Record suppression when local removal happened while the
         *  listener was dead (shade copy may still exist). */
        fun noteDismissedWhileDead(key: String) {
            dismissedKeys.add(key)
        }
    }
}

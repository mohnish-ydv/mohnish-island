package com.mohnish.island

import android.app.Notification
import android.content.ComponentName
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Handler
import android.os.SystemClock
import android.os.Looper
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import androidx.compose.ui.graphics.Color

/**
 * Notification text caps (v446 P1-1): title/text/bigText are
 * capped at entry, before redaction, OTP/payment/nav regex
 * suites and card storage, so one pathological notification
 * cannot stall the main thread or bloat state. Caps sit far
 * above real notification lengths; display truncates anyway.
 */
internal object NotificationTextCaps {
    const val TITLE = 500
    const val TEXT = 1_000
    const val BIG_TEXT = 4_000
    const val SUB_TEXT = 500
    const val MESSAGE = 1_000

    /** Cap without copying the full string first. */
    fun cap(value: CharSequence?, max: Int): String {
        if (value == null || max <= 0) return ""
        if (value.length <= max) return value.toString()
        var end = max
        // Never split a surrogate pair at the cut.
        if (end > 0 && value[end - 1].isHighSurrogate()) end--
        return try {
            value.subSequence(0, end).toString()
        } catch (t: Throwable) {
            value.toString().take(end)
        }
    }
}

/**
 * Gravl notification engine: classifies notifications into island cards
 * (recorder → clock → navigation → sports → progress → call → generic).
 */
class GravlNotificationListenerService : NotificationListenerService() {
    enum class DismissResult {
        CANCELLED, HIDDEN_NOT_CLEARABLE, HIDDEN_NOT_FOUND,
        HIDDEN_LISTENER_DEAD, HIDDEN_CALL
    }

    private val handler = Handler(Looper.getMainLooper())
    private var lastTransportShownLogMs = 0L
    private val autoHide = mutableMapOf<String, Runnable>()
    private val autoHideSequences = mutableMapOf<String, Int>()
    private var autoHideCounter = 0
    private var suppressedReplayCount = 0
    private val suppressedLogAt = mutableMapOf<String, Long>()
    private val suppressedCounts = mutableMapOf<String, Int>()
    // v4.2.5 navigation dedupe + diag throttle; recording session set.
    private val navDedupe = mutableMapOf<String, String>()
    private val liveDedupe = mutableMapOf<String, String>()
    private val navDiagAt = mutableMapOf<String, Long>()
    private val navDiagSig = mutableMapOf<String, String>()
    private val navDiagReposts = mutableMapOf<String, Int>()
    private val recSession = mutableMapOf<String, RecSnapshot>()
    // Progress completion tombstones (v4.2.19): sbn key -> done-at.
    private val completedProgress = mutableMapOf<String, Long>()
    // Terminal live/download tombstones (v4.2.76): delivered /
    // cancelled / failed cards expire after the display time
    // and a repost of the same terminal update must not
    // resurrect them. sbn key -> terminal-at (elapsed).
    private val terminalCards = mutableMapOf<String, Long>()
    // v4.2.6 freshness/diag state (FIX426-A).
    @Volatile private var connectWatermarkMs: Long = 0L
    private val freshDiagAt = mutableMapOf<String, Long>()
    private val freshDiagCounts = mutableMapOf<String, Int>()
    private val msgDiagAt = mutableMapOf<String, Long>()
    private val otpDiagAt = mutableMapOf<String, Long>()
    @Volatile private var navSweepScheduled = false
    // v4.2.30 payDiag / posted-repost throttles + sweep state.
    private val payDiagAt = mutableMapOf<String, Long>()
    private val postedLogAt = mutableMapOf<String, Long>()
    private var sweepIdleLogMs = 0L
    private var lastNavRetopSig = ""
    private var navStaleSinceMs = 0L
    @Volatile private var lastWearableRemoteCount: Int = 0
    private var callStyleDiag: String = ""
    // Icon/accent cache: rendering a 144px icon + sampling its
    // accent on every repost is wasted work; icons are never
    // mutated after render, so sharing the bitmap is safe.
    private val iconCache = LinkedHashMap<String, Bitmap>(16, 0.75f, true)
    private val accentCache = LinkedHashMap<String, Color>(16, 0.75f, true)

    /** Throttled shape-only diag: first per key, then 60s summary. */
    private fun throttledDiag(
        atMap: MutableMap<String, Long>, key: String, line: String
    ) {
        val now = System.currentTimeMillis()
        // Bound diag-throttle maps even if a removal is missed.
        if (atMap.size > 256 && key !in atMap) {
            val iter = atMap.entries.iterator()
            repeat(atMap.size - 192) {
                if (iter.hasNext()) { iter.next(); iter.remove() }
            }
        }
        if (now - (atMap[key] ?: 0L) >= 60_000L) {
            atMap[key] = now
            DiagLog.log(DiagLog.NOTIF, line)
        }
    }

    /** Ingest extras every branch stores (FIX423-SWIPE §3.1). */
    private fun ingestExtra(
        sbn: StatusBarNotification, fingerprint: String,
        vararg pairs: Pair<String, String>
    ): Map<String, String> = mapOf(
        "sbnKey" to sbn.key,
        "clearable" to sbn.isClearable.toString(),
        "ongoing" to sbn.isOngoing.toString(),
        "postTime" to sbn.postTime.toString(),
        "fp" to fingerprint,
        // Session identity (FIX424-NOTIF-HIDE §3.2). tag/channel
        // stored only as hash / id for matching, never logged raw
        // for user content; channel id is safe to log.
        "channelId" to (sbn.notification.channelId ?: ""),
        "category" to (sbn.notification.category ?: ""),
        "notifId" to sbn.id.toString(),
        "tagHash" to (sbn.tag?.let {
            NotificationFingerprint.hash("tag", sbn.packageName, listOf(it))
        } ?: ""),
        "whenMs" to sbn.notification.`when`.toString(),
        "showChronometer" to sbn.notification.extras
            .getBoolean("android.showChronometer", false).toString()
    ) + pairs.toMap()

    private fun templateSimple(extras: android.os.Bundle): String =
        extras.getString("android.template")
            ?.substringAfterLast('.') ?: "none"

    private fun identityOf(
        sbn: StatusBarNotification, typeKey: String
    ): SessionHideLogic.SessionIdentity =
        SessionHideLogic.SessionIdentity(
            key = sbn.key, pkg = sbn.packageName, notifId = sbn.id,
            tagHash = sbn.tag?.let {
                NotificationFingerprint.hash("tag", sbn.packageName, listOf(it))
            } ?: "",
            channelId = sbn.notification.channelId ?: "",
            category = sbn.notification.category ?: "",
            typeKey = typeKey
        )

    /** Typed state signature for resurrection exceptions. */
    private fun stateSigOf(card: CardData): String = when (card.type) {
        CardType.CLOCK -> listOf(
            card.extra["kind"] ?: "stopwatch",
            card.extra["paused"] ?: "false",
            card.extra["frozenMs"] ?: "0",
            card.extra["timerState"] ?: ""
        ).joinToString("|")
        CardType.SCREEN_RECORDING ->
            if (card.extra["paused"] == "true") "paused" else "recording"
        CardType.PROGRESS -> when {
            card.extra["failed"] == "true" -> "failed"
            (card.percent ?: -1) >= 100 -> "complete"
            else -> "running"
        }
        CardType.VOICE -> when {
            card.extra["saved"] == "true" -> "saved"
            card.title == "Paused" -> "paused"
            else -> "recording"
        }
        CardType.SPORTS -> card.extra["status"] ?: "LIVE"
        CardType.NAVIGATION -> card.extra["liveState"] ?: ""
        CardType.LIVE_UPDATE -> card.extra["liveState"] ?: ""
        else -> ""
    }

    /**
     * Single publish gate (FIX423-SWIPE §4.2): every delivery path
     * (posted, update, reconnect rescan) funnels here. A tombstone
     * match suppresses with no side effects; same key + different
     * fingerprint is genuinely new content and resurrects.
     */
    private fun publish(
        card: CardData, fingerprint: String,
        sbn: StatusBarNotification, isNew: Boolean,
        bypassSuppression: Boolean = false,
        novelty: NoveltyLogic.Novelty = NoveltyLogic.Novelty.UNKNOWN,
        noveltyGate: Boolean = false
    ): Boolean {
        // Session-hide gate FIRST (FIX424-NOTIF-HIDE §4.2): content
        // changes never resurrect a live session. Clock/recording
        // bypass the fingerprint gate only, never this one.
        val identity = identityOf(sbn, card.type.key)
        when (val decision = SessionHideLogic.sessionDecision(
            records = SuppressionStore.records(),
            identity = identity,
            fingerprint = fingerprint,
            postTimeMs = sbn.postTime,
            whenMs = sbn.notification.`when`,
            showChronometer = sbn.notification.extras
                .getBoolean("android.showChronometer", false),
            nowMs = System.currentTimeMillis(),
            stateSig = stateSigOf(card)
        )) {
            is SessionHideLogic.SessionDecision.Suppress -> {
                if (decision.unstamp) {
                    SuppressionStore.update(
                        decision.record.copy(removedAtWallMs = 0L)
                    )
                    DiagLog.log(
                        DiagLog.NOTIF,
                        "session-hide removal-cancelled " +
                            "keyHash=${DiagLog.idHash(sbn.key)} " +
                            "pkg=${sbn.packageName} type=${card.type.key}"
                    )
                }
                if (!isNew) suppressedReplayCount++
                val count = (suppressedCounts[sbn.key] ?: 0) + 1
                suppressedCounts[sbn.key] = count
                val now = System.currentTimeMillis()
                if (now - (suppressedLogAt[sbn.key] ?: 0L) >= 60_000) {
                    suppressedLogAt[sbn.key] = now
                    DiagLog.log(
                        DiagLog.NOTIF,
                        "session-hide suppressed " +
                            "keyHash=${DiagLog.idHash(sbn.key)} " +
                            "pkg=${sbn.packageName} type=${card.type.key} " +
                            "via=${decision.via.name.lowercase()} " +
                            "fpChangedIgnored=${decision.fpChangedIgnored} " +
                            "new=$isNew count=$count"
                    )
                }
                return false
            }
            is SessionHideLogic.SessionDecision.ClearAndShow -> {
                SuppressionStore.remove(decision.record)
                DiagLog.log(
                    DiagLog.NOTIF,
                    "session-hide cleared " +
                        "keyHash=${DiagLog.idHash(sbn.key)} " +
                        "pkg=${sbn.packageName} type=${card.type.key} " +
                        "reason=${decision.reason}"
                )
                DiagLog.log(
                    DiagLog.NOTIF,
                    "liveHide resurrect type=${card.type.key} " +
                        "reason=${decision.reason}"
                )
            }
            SessionHideLogic.SessionDecision.None -> Unit
        }
        if (!bypassSuppression) {
            val records = SuppressionStore.records()
            val match = SuppressionLogic.match(
                records, sbn.key, sbn.packageName, card.type.key, fingerprint
            )
            if (match != null) {
                if (!isNew) suppressedReplayCount++
                val count = (suppressedCounts[sbn.key] ?: 0) + 1
                suppressedCounts[sbn.key] = count
                val now = System.currentTimeMillis()
                if (now - (suppressedLogAt[sbn.key] ?: 0L) >= 60_000) {
                    suppressedLogAt[sbn.key] = now
                    DiagLog.log(
                        DiagLog.NOTIF,
                        "suppression suppressed-repost " +
                            "keyHash=${DiagLog.idHash(sbn.key)} " +
                            "pkg=${sbn.packageName} type=${card.type.key} " +
                            "fp=${fingerprint.take(12)} " +
                            "via=${match.second.name.lowercase()} " +
                            "new=$isNew count=$count"
                    )
                }
                return false
            }
            val changed = SuppressionLogic.meaningfulChangeRecord(
                records, sbn.key, fingerprint
            )
            // Generic path: only NEW_MESSAGE clears a tombstone
            // (FIX426-A §5.3); volatile-fingerprint churn never does.
            if (changed != null && noveltyGate &&
                novelty != NoveltyLogic.Novelty.NEW_MESSAGE
            ) {
                val count = (suppressedCounts[sbn.key] ?: 0) + 1
                suppressedCounts[sbn.key] = count
                val now = System.currentTimeMillis()
                if (now - (suppressedLogAt[sbn.key] ?: 0L) >= 60_000) {
                    suppressedLogAt[sbn.key] = now
                    DiagLog.log(
                        DiagLog.NOTIF,
                        "suppression tombstone-kept " +
                            "keyHash=${DiagLog.idHash(sbn.key)} " +
                            "pkg=${sbn.packageName} " +
                            "novelty=${novelty.name.lowercase()} " +
                            "count=$count"
                    )
                }
                return false
            }
            if (changed != null) {
                SuppressionStore.remove(changed)
                DiagLog.log(
                    DiagLog.NOTIF,
                    "suppression resurrect-meaningful-change " +
                        "keyHash=${DiagLog.idHash(sbn.key)} " +
                        "pkg=${sbn.packageName} type=${card.type.key} " +
                        "oldFp=${changed.fingerprint.take(12)} " +
                        "newFp=${fingerprint.take(12)}"
                )
            }
        }
        // Rescan/replay (isNew=false) never steals the pill;
        // a genuinely new live notification does (v4.2.19).
        IslandState.upsertCard(card, stealIfNew = isNew)
        return true
    }

    /** Seen-registry write from a card's hash-only extras. */
    private fun writeSeenFromCard(card: CardData, decision: String) {
        val identity = card.extra["identityHash"] ?: return
        val now = System.currentTimeMillis()
        SeenStore.record(
            SeenRecord(
                identityHash = identity,
                stableFp = card.extra["stableFp"] ?: card.extra["fp"] ?: "",
                latestMsgTs = card.extra["latestMsgTs"]
                    ?.toLongOrNull() ?: 0L,
                msgCount = card.extra["msgCount"]?.toIntOrNull() ?: 0,
                firstSeenWallMs = now,
                lastSeenWallMs = now,
                lastDecision = decision
            )
        )
    }

    /** Removal clear-check after grace (FIX424-NOTIF-HIDE §4.3). */
    private fun scheduleSessionClearCheck(recordKey: String) {
        handler.postDelayed({
            try {
                val record = SuppressionStore.recordForKey(recordKey)
                    ?: return@postDelayed
                if (record.kind != SuppressionKind.SESSION_HIDE ||
                    record.removedAtWallMs == 0L
                ) return@postDelayed
                val active = try {
                    activeNotifications?.toList() ?: emptyList()
                } catch (e: Exception) { emptyList() }
                val match = active.firstOrNull { sbn ->
                    // Opposite recording verdict never matches.
                    val typeKey = if (
                        ScreenRecLogic.isRecorderPackage(sbn.packageName)
                    ) {
                        val verdict = ScreenRecLogic.classify(
                            sbn.packageName,
                            sbn.notification.extras.getCharSequence(
                                Notification.EXTRA_TITLE
                            )?.toString() ?: "",
                            sbn.notification.extras.getCharSequence(
                                Notification.EXTRA_TEXT
                            )?.toString() ?: "",
                            sbn.notification.category ?: "",
                            sbn.isOngoing,
                            sbn.notification.extras.getBoolean(
                                "android.showChronometer", false
                            ),
                            (sbn.notification.actions?.map {
                                ScreenRecLogic.recActionKind(
                                    it.title?.toString() ?: ""
                                )
                            } ?: emptyList()),
                            sbn.notification.channelId ?: ""
                        )
                        if (verdict == ScreenRecLogic.Verdict.CONTROL) {
                            "screen_recording"
                        } else "gravl"
                    } else record.typeKey
                    SessionHideLogic.sessionMatch(
                        record, identityOf(sbn, typeKey)
                    ) != null
                }
                when {
                    match == null -> {
                        SuppressionStore.remove(record)
                        DiagLog.log(
                            DiagLog.NOTIF,
                            "session-hide cleared " +
                                "keyHash=${DiagLog.idHash(recordKey)} " +
                                "reason=removed"
                        )
                    }
                    (match.postTime != 0L &&
                        record.postTimeMs != 0L &&
                        match.postTime != record.postTimeMs &&
                        match.postTime > record.removedAtWallMs) -> {
                        SuppressionStore.remove(record)
                        DiagLog.log(
                            DiagLog.NOTIF,
                            "session-hide cleared " +
                                "keyHash=${DiagLog.idHash(recordKey)} " +
                                "reason=new-instance"
                        )
                        process(match, isNew = true)
                    }
                    else -> {
                        SuppressionStore.update(
                            record.copy(removedAtWallMs = 0L)
                        )
                        DiagLog.log(
                            DiagLog.NOTIF,
                            "session-hide removal-cancelled " +
                                "keyHash=${DiagLog.idHash(recordKey)}"
                        )
                    }
                }
            } catch (e: Exception) {
                DiagLog.log(
                    DiagLog.NOTIF,
                    "session clear-check FAILED ${e.javaClass.simpleName}"
                )
            }
        }, SessionHideLogic.GRACE_MS + 100)
    }

    /**
     * Cause class + capped message for diag (OTP/replay
     * hardening). Digit runs of 4+ are redacted so a code can
     * never ride an exception message into the log. The root
     * cause is included: an initializer error's own message
     * is often empty while its cause names the fault.
     */
    private fun diagCause(t: Throwable): String {
        fun capped(m: String?): String = (m ?: "")
            .replace(Regex("\\d{4,}"), "####")
            .replace(Regex("\\s+"), " ")
            .trim().take(120)
        val cause = t.cause
        return if (cause != null && cause !== t) {
            "${t.javaClass.name} cause=${cause.javaClass.name} " +
                "msg=${capped(t.message)}/${capped(cause.message)}"
        } else {
            "${t.javaClass.name} msg=${capped(t.message)}"
        }
    }

    /** Re-run active notifications (integration re-enable). */
    fun rescanActive() {
        try {
            val active = activeNotifications?.toList() ?: emptyList()
            active.forEach { sbn ->
                // Per-item isolation: one poisoned notification
                // must not abort replay of the rest.
                try {
                    process(
                        sbn, isNew = false,
                        FreshnessLogic.Source.RESCAN
                    )
                } catch (t: Throwable) {
                    DiagLog.log(
                        DiagLog.NOTIF,
                        "replay item failed pkg=${sbn.packageName} " +
                            diagCause(t)
                    )
                }
            }
            DiagLog.log(
                DiagLog.NOTIF, "rescanActive active=${active.size}"
            )
        } catch (e: Exception) {
            DiagLog.log(
                DiagLog.NOTIF,
                "rescanActive FAILED " + diagCause(e)
            )
        }
    }

    override fun onListenerConnected() {
        super.onListenerConnected()
        instance = this
        // QA v4.2.7: prelude anchors isolated too.
        LaunchGuard.run("listener-prefs") { Prefs.init(this) }
        LaunchGuard.run("listener-diagLog") { DiagLog.init(this) }
        LaunchGuard.run("listener-suppressionStore") {
            SuppressionStore.init(this)
        }
        LaunchGuard.run("listener-seenStore") { SeenStore.init(this) }
        connectWatermarkMs = System.currentTimeMillis()
        LaunchGuard.run("listener-liveHide") { LiveHide.init(this) }
        LaunchGuard.run("listener-log") {
            DiagLog.log(
                DiagLog.NOTIF,
                "listener connected revivalDeltaMs=" +
                    RevivalLogic.deltaMs(
                        Prefs.revivalStampMs,
                        System.currentTimeMillis()
                    )
            )
        }
        // Migration-bucket snapshot: which defaults/choices this phone
        // is actually in (never-set vs explicit), greppable in one line.
        LaunchGuard.run("listener-configLog") { DiagLog.log(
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
        ) }
        // Anchor: if ColorOS rebinds the listener after a kill, bring the
        // island back directly instead of relying on a blocked FGS start.
        val master = try { Prefs.masterEnabled } catch (t: Throwable) {
            LaunchGuard.run("listener-masterRead") { throw t }; false
        }
        if (master) {
            // v4.2.7: listener-connect anchors isolated; a
            // Throwable skips that anchor, never the process
            // (listener rebind after install must not crash-loop).
            LaunchGuard.run("listener-heartbeat") {
                IslandService.armHeartbeat(this)
            }
            LaunchGuard.run("listener-service") {
                IslandService.start(this)
            }
            LaunchGuard.run("listener-overlay") {
                OverlayController.attach(this)
            }
            LaunchGuard.run("listener-flashlight") {
                FlashlightSource.start(this, from = "listener")
            }
            LaunchGuard.run("listener-battery") {
                BatterySource.start(this)
            }
            LaunchGuard.run("listener-capsule") {
                CapsuleHub.start(this)
            }
            LaunchGuard.run("listener-media") { MediaSource.start(this) }
            LaunchGuard.run("listener-integrationC") {
                IntegrationCSources.start(this)
            }
            LaunchGuard.run("listener-headsup") {
                HeadsUpBlock.reapply(
                    this, "listener-connect", force = true
                )
            }
        }
        try {
            val active = activeNotifications?.toList() ?: emptyList()
            DiagLog.log(DiagLog.SOURCE, "listener replay active=${active.size}")
            // Tombstones: stamp records that left the shade, never
            // delete outright (FIX423-SWIPE §4.2/§4.5).
            SuppressionStore.stampAbsent(active.map { it.key }.toSet())
            SuppressionStore.records()
                .filter {
                    it.kind == SuppressionKind.SESSION_HIDE &&
                        it.removedAtWallMs > 0L
                }
                .forEach { scheduleSessionClearCheck(it.key) }
            suppressedReplayCount = 0
            // Prune cards whose notification died while disconnected.
            IslandState.pruneStaleNotificationCards(active.map { it.key }.toSet())
            // One-time stale sweep (FIX426-A §5.5): accumulated old
            // transient cards expire on connect; live cards untouched.
            val sweepNow = System.currentTimeMillis()
            IslandState.state.value.cards.filter { card ->
                card.type == CardType.GRAVL && !card.isOngoing &&
                    !card.isPreview && card.extra["call"] != "true" &&
                    (card.extra["eventTimeMs"]?.toLongOrNull()?.let {
                        sweepNow - it > FreshnessLogic.FRESH_AGE_MS
                    } ?: false)
            }.forEach { stale ->
                writeSeenFromCard(stale, "expired_sweep")
                IslandState.expireNotification(stale.id)
                DiagLog.log(
                    DiagLog.NOTIF,
                    "freshDiag v=1 decision=suppress reason=stale_sweep " +
                        "pkg=${stale.packageName}"
                )
            }
            active.forEach { sbn ->
                // Per-item isolation: one poisoned notification
                // must not abort replay of the rest.
                try {
                    process(
                        sbn, isNew = false,
                        FreshnessLogic.Source.RESCAN
                    )
                } catch (t: Throwable) {
                    DiagLog.log(
                        DiagLog.NOTIF,
                        "replay item failed pkg=${sbn.packageName} " +
                            diagCause(t)
                    )
                }
            }
            // v4.2.28: sweep always armed on connect (it
            // re-checks active notifications; nav may start
            // after connect without a candidate ever reaching
            // the nav branch). v4.2.30: pull it forward on
            // connect + on every a11y Maps window transition.
            MapsPipHub.onTransition = { pullNavSweepForward() }
            pullNavSweepForward()
            DiagLog.log(
                DiagLog.NOTIF,
                "suppression rescan active=${active.size} " +
                    "records=${SuppressionStore.count()} " +
                    "sessionRecords=${SuppressionStore.sessionCount()} " +
                    "suppressed=$suppressedReplayCount"
            )
        } catch (t: Throwable) {
            DiagLog.log(DiagLog.NOTIF, "replay failed " + diagCause(t))
        }
    }

    override fun onListenerDisconnected() {
        navSweepScheduled = false
        handler.removeCallbacks(navSweepRunnable)
        MapsPipHub.onTransition = null
        // Identity guard: an old instance's disconnect after a
        // rebind must not null the live instance (bound=false while
        // notifications kept arriving).
        if (instance === this) instance = null
        safeCallback("listenerDisconnected") {
            // Rebind only while access is still granted; if revoked,
            // the setup screen says so honestly.
            if (isEnabled(this)) {
                DiagLog.log(
                    DiagLog.NOTIF,
                    "listener disconnected, requesting rebind"
                )
                requestRebind(
                    ComponentName(
                        this, GravlNotificationListenerService::class.java
                    )
                )
            } else {
                DiagLog.log(
                    DiagLog.NOTIF,
                    "listener disconnected, access not granted"
                )
            }
        }
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        sbn ?: return
        if (instance !== this) instance = this // receiving == bound
        // Armour (root cause 3): a bad notification degrades to "no pill
        // for that notification", never process death / all pills gone.
        try {
            process(sbn, isNew = true)
        } catch (t: Throwable) {
            DiagLog.log(
                DiagLog.NOTIF,
                "process FAILED pkg=${sbn.packageName} keyHash=${DiagLog.idHash(sbn.key)} " +
                    "${t.javaClass.simpleName}"
            )
        }
    }

    override fun onNotificationRemoved(
        sbn: StatusBarNotification?,
        rankingMap: RankingMap?,
        reason: Int
    ) {
        sbn ?: return
        safeCallback("notificationRemoved") {
            onNotificationRemovedInner(sbn, reason)
        }
    }

    private fun onNotificationRemovedInner(
        sbn: StatusBarNotification, reason: Int = -1
    ) {
        val key = sbn.key
        pruneDiagForKey(key, sbn.packageName)
        val wasNavCard = IslandState.state.value.cards.any {
            it.id == "notif_$key" &&
                it.type == CardType.NAVIGATION
        }
        // Completed download: apps commonly auto-cancel the
        // notification at/just after 100% (or swap keys), which
        // used to delete the tick card after the 360ms debounce —
        // "progress disappears after completion". The display-time
        // hold owns that card's removal; only the USER dismissing
        // or opening it in the shade ends it early. Shade entry
        // itself is the app's: we never cancel it here.
        val userShadeDismissal = reason in setOf(
            NotificationListenerService.REASON_CLICK,
            NotificationListenerService.REASON_CANCEL,
            NotificationListenerService.REASON_CANCEL_ALL
        )
        val progressCompleteHold = !userShadeDismissal &&
            IslandState.state.value.cards.any {
                it.id == "notif_$key" &&
                    it.type == CardType.PROGRESS &&
                    it.percent >= 100 &&
                    it.extra["failed"] != "true"
            }
        // Terminal India/download card (delivered, cancelled,
        // failed): the display-time expiry owns removal, same
        // as progress-complete; app auto-cancel must not yank
        // it after 360ms. User shade dismissal ends it now.
        val terminalHold = !userShadeDismissal &&
            IslandState.state.value.cards.any {
                it.id == "notif_$key" &&
                    it.extra["terminal"] == "true"
            }
        DiagLog.log(
            DiagLog.NOTIF,
            "removed pkg=${sbn.packageName} keyHash=${DiagLog.idHash(key)} " +
                "reason=$reason"
        )
        if (sbn.packageName == MapsPipHub.MAPS_PKG || wasNavCard) {
            DiagLog.log(
                DiagLog.NOTIF,
                "navDiag removal reason=$reason " +
                    "maps=" +
                    MapsPipHub.window.name.lowercase() +
                    " wasNavCard=$wasNavCard " +
                    "keyHash=${DiagLog.idHash(key)}"
            )
        }
        SuppressionStore.stampRemoved(key)
        MediaArtBridge.clear(sbn.packageName)
        // Keep the completion tombstone while the tick card is
        // held (repost must not resurrect/reset it); a new run
        // (<100%) clears it. User shade dismissal clears it too.
        if (!progressCompleteHold && !terminalHold) {
            completedProgress.remove(key)
        }
        if (userShadeDismissal || !terminalHold) {
            terminalCards.remove(key)
        }
        // v4.2.5 session bookkeeping: nav dedupe clears so the next
        // trip publishes; recording session ends on start-channel
        // removal, or republishes from a surviving CONTROL sibling.
        if (navDedupe.remove(key) != null) {
            DiagLog.log(
                DiagLog.NOTIF,
                "navDiag session-end keyHash=${DiagLog.idHash(key)}"
            )
            // v4.2.26: trip over — clear the matching suppression
            // record so the next trip can never be buried by it.
            SuppressionStore.recordForKey(key)?.let { rec ->
                if (rec.typeKey == "navigation") {
                    SuppressionStore.remove(rec)
                }
            }
        }
        liveDedupe.remove(key)
        val removedRec = recSession.remove(key)
        if (removedRec != null) {
            val wasStart = ScreenRecLogic.isRecorderPackage(
                sbn.packageName
            ) && sbn.notification.channelId ==
                "start_record_channel_id"
            val survivor = recSession.values.firstOrNull {
                it.verdict == ScreenRecLogic.Verdict.CONTROL
            }
            if (wasStart && survivor == null) {
                RecordingControlHub.onSessionEnd()
            } else if (survivor != null &&
                removedRec.verdict == ScreenRecLogic.Verdict.CONTROL
            ) {
                val sn = survivor.sbn.notification
                publishScreenRecording(
                    survivor.sbn, sn,
                    sn.extras.getCharSequence(Notification.EXTRA_TITLE)
                        ?.toString() ?: "",
                    sn.extras.getCharSequence(Notification.EXTRA_TEXT)
                        ?.toString() ?: "",
                    survivor.sbn.packageName,
                    loadIcon(survivor.sbn), isNew = false
                )
            }
        }
        val record = SuppressionStore.recordForKey(key)
        if (record != null) {
            // Our dismiss/hide: skip the collapse-first race. A
            // session-hide schedules the grace clear-check so the
            // NEXT instance shows (FIX424-NOTIF-HIDE §4.3).
            DiagLog.log(
                DiagLog.NOTIF,
                "removed suppressed (swipe-dismissed) " +
                    "keyHash=${DiagLog.idHash(key)} kind=${record.kind}"
            )
            if (record.kind == SuppressionKind.SESSION_HIDE) {
                DiagLog.log(
                    DiagLog.NOTIF,
                    "session-hide removal-pending " +
                        "keyHash=${DiagLog.idHash(key)} " +
                        "graceMs=${SessionHideLogic.GRACE_MS}"
                )
                scheduleSessionClearCheck(key)
            }
            return
        }
        if (wasNavCard) {
            // v4.2.30 removal grace: Maps removes the nav
            // notification while foreground / in PiP — that is
            // not trip end. Keep the card while Maps is
            // present; otherwise 5s grace, then remove.
            if (MapsPipHub.window != MapsPipHub.MapsWindow.ABSENT) {
                DiagLog.log(
                    DiagLog.NOTIF,
                    "navDiag removal decision=kept_maps_present " +
                        "maps=" +
                        MapsPipHub.window.name.lowercase()
                )
                return
            }
            handler.postDelayed({
                try {
                    val stillThere = try {
                        activeNotifications?.any {
                            it.key == key
                        } == true
                    } catch (e: Exception) { false }
                    if (!stillThere &&
                        MapsPipHub.window ==
                        MapsPipHub.MapsWindow.ABSENT
                    ) {
                        cancelAutoHide("notif_$key")
                        IslandState.removeBySbnKey(key)
                        DiagLog.log(
                            DiagLog.NOTIF,
                            "navDiag removal " +
                                "decision=grace_removed"
                        )
                    } else {
                        DiagLog.log(
                            DiagLog.NOTIF,
                            "navDiag removal " +
                                "decision=grace_kept " +
                                "maps=" + MapsPipHub.window
                                    .name.lowercase()
                        )
                    }
                } catch (e: Exception) {
                    DiagLog.log(
                        DiagLog.NOTIF,
                        "nav removal grace FAILED " +
                            e.javaClass.simpleName
                    )
                }
            }, 5_000L)
            return
        }
        if (progressCompleteHold) {
            // App auto-cancelled at completion: tick card stays
            // for the display-time hold (tap opens the file).
            DiagLog.log(
                DiagLog.NOTIF,
                "progress complete held after removal " +
                    "pkg=${sbn.packageName} reason=$reason " +
                    "keyHash=${DiagLog.idHash(key)}"
            )
            return
        }
        if (terminalHold) {
            DiagLog.log(
                DiagLog.NOTIF,
                "terminal card held after removal " +
                    "pkg=${sbn.packageName} reason=$reason " +
                    "keyHash=${DiagLog.idHash(key)}"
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

    private fun process(
        sbn: StatusBarNotification, isNew: Boolean,
        source: FreshnessLogic.Source = FreshnessLogic.Source.POSTED
    ) {
        if (sbn.packageName == packageName) return
        // v4.2.28: Maps diag at the EARLIEST entry — owner diag
        // had zero navDiag lines, so we could not tell whether
        // Maps ever reached the listener. Structure only.
        if (sbn.packageName == "com.google.android.apps.maps") {
            // Throttled: nav reposts can arrive every second.
            val entryKey = "entry:" + sbn.key
            val entryNow = System.currentTimeMillis()
            if (entryNow - (navDiagAt[entryKey] ?: 0L) >= 60_000L) {
                navDiagAt[entryKey] = entryNow
                DiagLog.log(
                DiagLog.NOTIF,
                "navDiag entry pkg=maps new=$isNew " +
                    "source=$source ongoing=${sbn.isOngoing} " +
                    "clearable=${sbn.isClearable} " +
                    "category=${sbn.notification.category ?: "empty"} " +
                    "channelHash=" +
                    DiagLog.idHash(sbn.notification.channelId) +
                    " master=${Prefs.masterEnabled} " +
                    "integration=" +
                    Prefs.integrationEnabled("navigation") +
                    " keyHash=${DiagLog.idHash(sbn.key)}"
                )
            }
            startNavSweep()
        }
        if (!Prefs.masterEnabled) {
            DiagLog.log(
                DiagLog.NOTIF,
                "decision=filtered reason=master_off pkg=${sbn.packageName} " +
                    "keyHash=${DiagLog.idHash(sbn.key)} new=$isNew"
            )
            return
        }
        // v4.2.30: throttle identical repost logs (nav/media
        // repost ~1s); first sight + 60s heartbeat still log.
        val postedNow = System.currentTimeMillis()
        val logPosted = isNew ||
            postedNow - (postedLogAt[sbn.key] ?: 0L) >= 60_000L
        if (logPosted) {
            postedLogAt[sbn.key] = postedNow
            if (postedLogAt.size > 256) {
                val iter = postedLogAt.entries.iterator()
                repeat(postedLogAt.size - 192) {
                    if (iter.hasNext()) { iter.next(); iter.remove() }
                }
            }
        }
        if (logPosted) DiagLog.log(
            DiagLog.NOTIF,
            "posted pkg=${sbn.packageName} keyHash=${DiagLog.idHash(sbn.key)} " +
                "new=$isNew ongoing=${sbn.isOngoing} " +
                "clearable=${sbn.isClearable} " +
                "summary=${sbn.notification.flags and Notification.FLAG_GROUP_SUMMARY != 0} " +
                "category=${sbn.notification.category}" +
                if (sbn.packageName in setOf(
                        "com.android.systemui", "android"
                    )
                ) " channelHash=${DiagLog.idHash(sbn.notification.channelId)}" else ""
        )
        val n = sbn.notification ?: return
        val extras = n.extras
        // Capped at entry (v446 P1-1) before any regex work.
        val rawTitle = NotificationTextCaps.cap(
            extras.getCharSequence(Notification.EXTRA_TITLE),
            NotificationTextCaps.TITLE
        )
        val rawText = NotificationTextCaps.cap(
            extras.getCharSequence(Notification.EXTRA_TEXT),
            NotificationTextCaps.TEXT
        )
        val rawBigText = NotificationTextCaps.cap(
            extras.getCharSequence(Notification.EXTRA_BIG_TEXT),
            NotificationTextCaps.BIG_TEXT
        )
        val rawSubText = NotificationTextCaps.cap(
            extras.getCharSequence(Notification.EXTRA_SUB_TEXT),
            NotificationTextCaps.SUB_TEXT
        )
        // v4.2.27 ASI redaction: Android 15+ replaces OTP bodies
        // with a placeholder for untrusted listeners. Detect it in
        // every field incl. MessagingStyle messages, then sanitize
        // so the placeholder can never render in any branch.
        val messageTexts = extractMessageTexts(extras)
        val redacted = RedactionLogic.isRedacted(
            rawTitle, rawText, rawBigText, rawSubText,
            *messageTexts.toTypedArray()
        )
        val title = RedactionLogic.sanitize(rawTitle)
        val text = RedactionLogic.sanitize(rawText)
        val bigText = RedactionLogic.sanitize(rawBigText)
        val subText = RedactionLogic.sanitize(rawSubText)
        val category = n.category ?: ""
        val pkg = sbn.packageName

        // 0a) Own overlay warning (AlertWindowNotification): posted
        // by the system as pkg="android", tag naming our package,
        // so the own-package guard above never catches it and it
        // became a gravl card. Filter island-only, shade untouched,
        // no tombstone; also drops any card an earlier build made.
        val ownOverlayMatch = OwnOverlayFilter.match(
            pkg = pkg,
            tag = sbn.tag,
            channelId = n.channelId,
            title = title,
            text = text,
            opPkg = if (android.os.Build.VERSION.SDK_INT >= 29) {
                try { sbn.opPkg } catch (e: Exception) { null }
            } else null,
            ownPackage = packageName,
            ownLabel = if (pkg in OwnOverlayFilter.SYSTEM_PKGS) {
                try {
                    packageManager.getApplicationLabel(
                        applicationInfo
                    ).toString()
                } catch (e: Exception) { "" }
            } else ""
        )
        if (ownOverlayMatch != null) {
            cancelAutoHide("notif_${sbn.key}")
            IslandState.removeBySbnKey(sbn.key)
            DiagLog.log(
                DiagLog.NOTIF,
                "decision=filtered reason=own_overlay pkg=$pkg " +
                    "keyHash=${DiagLog.idHash(sbn.key)} " +
                    "channelHash=${DiagLog.idHash(n.channelId)} " +
                    "matchedBy=${ownOverlayMatch.name.lowercase()} " +
                    "ongoing=${sbn.isOngoing} category=$category " +
                    "new=$isNew"
            )
            return
        }

        // Media transport notification (v4.2.19): stash its large
        // icon (YouTube video thumbnail) for MediaSource, and do
        // not publish a generic twin — the media card IS the
        // presentation. QA fix: suppress ONLY when the Music
        // integration is on AND MediaSource will render this
        // package's session; otherwise (Music off, another
        // session chosen, no renderable metadata, live-hide
        // suppressed) fall through so the notification shows
        // instead of nothing at all.
        val isTransport = category ==
            android.app.Notification.CATEGORY_TRANSPORT ||
            extras.containsKey("android.mediaSession")
        if (isTransport) {
            MediaArtBridge.offer(pkg, loadLargeIcon(sbn, n), title)
            // Token + actions + contentIntent bridge:
            // control fallback when the session is stale
            // or missing from active sessions (BitChord,
            // YT Morphe pause-stuck reports).
            MediaControlBridge.offer(
                pkg,
                token = try {
                    @Suppress("DEPRECATION")
                    extras.getParcelable(
                        "android.mediaSession")
                        as? android.media.session
                            .MediaSession.Token
                } catch (e: Exception) { null },
                actions = (n.actions?.toList()
                    ?: emptyList()).mapIndexedNotNull { i, a ->
                    val pi = a.actionIntent
                        ?: return@mapIndexedNotNull null
                    // Icon-only actions (BitChord) have blank
                    // titles — fall back to icon resource name,
                    // then standard media order prev/play/next.
                    var label = a.title?.toString().orEmpty()
                    if (label.isBlank() && a.icon != 0) {
                        label = try {
                            packageManager
                                .getResourcesForApplication(pkg)
                                .getResourceEntryName(a.icon)
                        } catch (e: Exception) { "" }
                    }
                    if (label.isBlank()) {
                        label = when {
                            (n.actions?.size ?: 0) >= 3 && i == 0 ->
                                "previous"
                            (n.actions?.size ?: 0) >= 3 && i == 1 ->
                                "play pause"
                            (n.actions?.size ?: 0) >= 3 && i == 2 ->
                                "next"
                            else -> "action$i"
                        }
                    }
                    label to pi
                },
                contentIntent = n.contentIntent
            )
            if (extras.containsKey("android.mediaSession") &&
                MediaSource.willRender(this, pkg)
            ) {
                cancelAutoHide("notif_${sbn.key}")
                IslandState.removeBySbnKey(sbn.key)
                DiagLog.log(
                    DiagLog.NOTIF,
                    "branch=media_transport pkg=$pkg " +
                        "thumb=${MediaArtBridge.artFor(pkg) != null}"
                )
                return
            }
            if (extras.containsKey("android.mediaSession")) {
                // Throttled: transport reposts arrive ~1s apart.
                val nowMs = System.currentTimeMillis()
                if (nowMs - lastTransportShownLogMs > 60_000) {
                    lastTransportShownLogMs = nowMs
                    DiagLog.log(
                        DiagLog.NOTIF,
                        "branch=media_transport_shown pkg=$pkg " +
                            "music=${Prefs.integrationEnabled("media")} " +
                            "reason=media_card_not_rendering"
                    )
                }
            }
        }

        val appName = try {
            packageManager.getApplicationLabel(
                packageManager.getApplicationInfo(pkg, 0)
            ).toString()
        } catch (e: Exception) { pkg }
        val icon = loadIcon(sbn)
        val actions = extractActions(n, pkg)
        val isOngoing = sbn.isOngoing

        // 0c) OTP glimpse + redacted fallback (v4.2.27), before
        // every other branch so an OTP always replaces the
        // message pill for the same notification (one pill only).
        // Just-arrived only; code never logged or stored to disk.
        val glimpseFresh = isNew && !isOngoing &&
            n.flags and Notification.FLAG_GROUP_SUMMARY == 0 &&
            source == FreshnessLogic.Source.POSTED &&
            System.currentTimeMillis() - sbn.postTime in -60_000..120_000 &&
            Prefs.notificationsEnabled &&
            Prefs.notificationAppAllowed(pkg)
        // v4.2.30 payment freshness: master + Payment toggle
        // only. The old glimpseFresh gate (notificationsEnabled
        // + per-app allowlist) silently killed payment cards
        // for users who never allowlisted their UPI/bank app.
        val payFresh = isNew && !isOngoing &&
            n.flags and Notification.FLAG_GROUP_SUMMARY == 0 &&
            source == FreshnessLogic.Source.POSTED &&
            System.currentTimeMillis() - sbn.postTime in -60_000..120_000
        val payEventElapsedMs = SystemClock.elapsedRealtime()
        val navLike = pkg in NavParseLogic.KNOWN_NAV_PKGS ||
            category == Notification.CATEGORY_NAVIGATION ||
            category == Notification.CATEGORY_CALL
        val otpTextField = text.ifBlank {
            messageTexts.lastOrNull {
                !RedactionLogic.isRedacted(it)
            }?.let { RedactionLogic.sanitize(it) } ?: ""
        }
        // v4.2.43 OTP v2: classify the source first (package /
        // category / style / actions / SMS sender header), then
        // extract. Prose sources (chat/AI/news/shop/file) are
        // strict T3; ambiguous parses abstain to the normal pill.
        val otpCopyAction = actions.firstOrNull {
            it.pendingIntent != null &&
                (it.label.contains("copy", ignoreCase = true) ||
                    it.iconName.contains("copy", ignoreCase = true))
        }
        // OTP poison hardening: OtpLogicV2 is touched ONLY on
        // the gated path (fresh + OTP on + not nav/call). With
        // OTP off or a non-fresh arrival nothing here may
        // initialize that object, so a fault in it can never
        // take down ordinary notifications or replay. The
        // whole OTP section below is try/caught (body kept at
        // its original indent to keep the diff reviewable):
        // any Throwable logs cause class + capped message and
        // falls through to payment/generic handling.
        val otpGate = glimpseFresh && Prefs.otpEnabled && !navLike
        val otpHandled = try {
            run {
        val otpSource = if (otpGate) OtpLogicV2.Source(
            pkg = pkg,
            category = category,
            template = templateSimple(extras),
            hasCopyAction = otpCopyAction != null,
            copyActionLabel = otpCopyAction?.let {
                it.label + " " + it.iconName
            } ?: "",
            hasReplyAction = actions.any {
                it.semanticAction ==
                    Notification.Action.SEMANTIC_ACTION_REPLY ||
                    it.remoteInputKey != null ||
                    it.label.contains("reply", ignoreCase = true)
            },
            // SMS-app titles are sender headers (VM-HDFCBK etc).
            sender = if (
                OtpLogicV2.pkgClassOf(pkg) ==
                OtpLogicV2.PkgClass.SMS
            ) title else "",
            redacted = redacted
        ) else null
        val otpOutcome = if (otpGate && otpSource != null) {
            OtpLogicV2.parseV2(
                otpSource, title, otpTextField, bigText
            )
        } else null
        val otp = otpOutcome?.result
        val freshReason = when {
            glimpseFresh -> "fresh"
            !isNew -> "not_new"
            isOngoing -> "ongoing"
            n.flags and Notification.FLAG_GROUP_SUMMARY != 0 ->
                "group_summary"
            source != FreshnessLogic.Source.POSTED -> "rescan"
            !Prefs.notificationsEnabled -> "notifications_off"
            !Prefs.notificationAppAllowed(pkg) -> "app_not_allowed"
            else -> "stale_post"
        }
        // Diag base only when the parser actually ran. The
        // old fallback re-parsed empty fields just to
        // classify, touching OtpLogicV2 for EVERY notification
        // (OTP off and replay included) - exactly how one bad
        // pattern poisoned all notifications. Gated out now:
        // parser=skipped, no OtpLogicV2 touch.
        val otpDiagBase = otpOutcome?.diag
        fun otpDiag(route: String) {
            // Diag v4: structure only — no package, code,
            // content, sender or hash (v4.2.43).
            val line = (otpDiagBase?.line(route)
                ?: "otpDiag v=4 parser=skipped route=$route") +
                " fresh=$glimpseFresh reason=$freshReason " +
                "detected=${otp != null} " +
                "otpOn=${Prefs.otpEnabled} " +
                "ongoing=$isOngoing new=$isNew"
            // Every fresh/redacted/detected evaluation logs;
            // routine non-fresh reposts throttle per package.
            if (glimpseFresh || redacted || otp != null) {
                DiagLog.log(DiagLog.NOTIF, line)
            } else {
                throttledDiag(otpDiagAt, "otp:$pkg", line)
            }
        }
        if (otp != null) {
            val existingOtp = IslandState.state.value.cards
                .firstOrNull { it.id == "notif_${sbn.key}" }
            val upgradingFallback =
                existingOtp?.extra?.get("redacted") == "true"
            // v4.2.28: swallow only while real card showing.
            if (GlimpseHub.shouldSwallowDuplicate(otp.code) &&
                !upgradingFallback
            ) {
                otpDiag("deduped")
                return@run true
            }
            val expandedMode = Prefs.otpMode != "Compact"
            val fp = NotificationFingerprint.hash(
                "otp", pkg, listOf(sbn.key, sbn.postTime.toString())
            )
            val card = CardData(
                type = CardType.OTP, id = "notif_${sbn.key}",
                title = OtpLogic.senderLabel(title, appName),
                appName = appName, packageName = pkg,
                iconBitmap = icon,
                accent = Color(0xFFFFB040),
                contentIntent = n.contentIntent,
                extra = ingestExtra(sbn, fp) + mapOf(
                    "arrivedElapsedMs" to
                        SystemClock.elapsedRealtime().toString(),
                    "undo" to "false",
                    "redacted" to "false",
                    "source" to "notification"
                ),
                isOngoing = false
            )
            val published = publish(card, fp, sbn, isNew)
            if (published) {
                GlimpseHub.onOtpPublished(
                    this, card, otp.code, expandedMode
                )
                IslandState.bringToTopId(card.id)
                val callCurrent = IslandState.state.value
                    .cards.any {
                        it.extra["call"] == "true" &&
                            it.id != card.id
                    }
                if (expandedMode && !callCurrent) {
                    IslandState.setExpanded(true)
                }
                OverlayController.refreshVisibility()
            }
            otpDiag(
                if (published) "notification" else "suppressed"
            )
            return@run true
        }
        val redactedFallbackOk = redacted && otpGate &&
            otpSource != null &&
            OtpLogicV2.redactedFallbackAllowed(otpSource)
        if (redacted && otpGate && !redactedFallbackOk) {
            // Redacted prose (chat/AI/news) with no Copy action
            // is not evidence of an OTP: normal pill, sanitized.
            otpDiag("redacted_rejected")
        }
        if (redactedFallbackOk) {
            // v4.2.28: suppress redacted twins even after the
            // real card was copied/dismissed (Truecaller diag
            // 15:14:13/48). Primary SMS app exempt when the SMS
            // route is off (fallback is its only signal).
            val smsRouteOn = Prefs.smsOtpEnabled &&
                checkSelfPermission(
                    android.Manifest.permission.RECEIVE_SMS
                ) == android.content.pm.PackageManager
                    .PERMISSION_GRANTED
            if (GlimpseHub.shouldSuppressRedacted(pkg, smsRouteOn)) {
                otpDiag("deduped_real")
                return@run true
            }
            val expandedMode = Prefs.otpMode != "Compact"
            val fp = NotificationFingerprint.hash(
                "otp_redacted", pkg,
                listOf(sbn.key, sbn.postTime.toString())
            )
            // v4.2.28: Copy action may carry a blank/localised
            // label with only an icon name — match both, and
            // log action kinds (shape only) so a missing Copy
            // is provable from diagnostics.
            val copyAction = otpCopyAction
            DiagLog.log(
                DiagLog.NOTIF,
                "otpDiag v=4 fallbackActions=" +
                    actions.joinToString(",") {
                        ActionMatch.classify(
                            it.label, it.semanticAction, it.iconName
                        ).name + ":" + it.semanticAction +
                            ":labelLen=" + it.label.length +
                            ":icon=" + it.iconName.ifBlank { "none" }
                    } + " copyFound=${copyAction != null}"
            )
            val card = CardData(
                type = CardType.OTP, id = "notif_${sbn.key}",
                title = OtpLogic.senderLabel(title, appName),
                subtitle = "OTP received",
                appName = appName, packageName = pkg,
                iconBitmap = icon,
                accent = Color(0xFFFFB040),
                actions = listOfNotNull(copyAction),
                contentIntent = n.contentIntent,
                extra = ingestExtra(sbn, fp) + mapOf(
                    "arrivedElapsedMs" to
                        SystemClock.elapsedRealtime().toString(),
                    "undo" to "false",
                    "redacted" to "true",
                    "source" to "redacted"
                ),
                isOngoing = false
            )
            // v4.2.41: hold fallback INVISIBLY while SMS /
            // Shizuku / repost race. Real code = first render,
            // direct expanded, no "OTP received" flicker.
            // Fallback publishes only if hold expires.
            val shizukuReady = ShizukuHelper.isReady()
            val holdMs = OtpHoldLogic.holdMs(
                smsRouteOn, shizukuReady)
            val held = GlimpseHub.holdFallback(
                card.id, holdMs) {
                val published = publish(card, fp, sbn, isNew)
                if (published) {
                    GlimpseHub.onRedactedOtpPublished(
                        this, card, expandedMode)
                    IslandState.bringToTopId(card.id)
                    val callCurrent = IslandState.state.value
                        .cards.any {
                            it.extra["call"] == "true" &&
                                it.id != card.id
                        }
                    if (expandedMode && !callCurrent) {
                        IslandState.setExpanded(true)
                    }
                    OverlayController.refreshVisibility()
                }
                DiagLog.log(DiagLog.NOTIF,
                    "otpDiag v=4 route=" +
                        "fallback_after_hold holdMs=$holdMs " +
                        "published=$published")
            }
            if (!held) {
                otpDiag("deduped_hold")
                return@run true
            }
            if (shizukuReady) {
                // Opportunistic only: Shizuku is never required
                // for OTP (one-time rule); if it happens to be
                // running, the dump may upgrade the fallback.
                startShizukuOtpUpgrade(card, pkg, sbn.postTime)
            }
            DiagLog.log(DiagLog.NOTIF,
                "otpDiag v=4 route=hold " +
                    "holdMs=$holdMs sms=$smsRouteOn " +
                    "shizuku=$shizukuReady")
            return@run true
        }
        if (!redacted || !glimpseFresh || !Prefs.otpEnabled ||
            navLike || redactedFallbackOk
        ) {
            otpDiag("none")
        }
        false
            }
        } catch (t: Throwable) {
            // OTP fault must never kill the notification: log
            // and fall through to payment/generic below.
            DiagLog.log(
                DiagLog.NOTIF,
                "otpDiag v=4 route=error fresh=$glimpseFresh " +
                    "otpOn=${Prefs.otpEnabled} " + diagCause(t)
            )
            false
        }
        if (otpHandled) return

        // 0d) Payment success (v4.2.30): evaluated right after
        // OTP, before recorder/nav/live/progress/call can claim
        // the notification. Notification route is the fallback
        // (a11y success screen is instant primary; banks delay
        // or never send). Fields include subText + messageTexts
        // + textLines, which the old branch never fed the
        // parser. payDiag v=1 on every candidate, structure
        // only; non-candidates silent, reposts throttled.
        run {
            val payFields = listOf(subText) + messageTexts.map {
                RedactionLogic.sanitize(it)
            }
            val payHay = (listOf(title, text, bigText) + payFields)
                .filter { it.isNotBlank() }.joinToString(" · ")
            val payPattern = PaymentLogic.patternClass(payHay)
            val payCandidate = pkg in PaymentLogic.UPI_PKGS ||
                pkg.contains("bank", ignoreCase = true) ||
                (pkg in PaymentLogic.SMS_PKGS &&
                    PaymentLogic.isBankSender(title)) ||
                payPattern != "none"
            if (payCandidate && !navLike) {
                if (!Prefs.paymentEnabled) {
                    throttledDiag(
                        payDiagAt, "payoff:$pkg",
                        "payDiag v=1 pkg=$pkg route=notification " +
                            "fresh=$payFresh pattern=$payPattern " +
                            "hasAmount=" +
                            PaymentLogic.hasAmountToken(payHay) +
                            " hasPayee=false redacted=$redacted " +
                            "decision=payment_off latencyMs=0"
                    )
                } else if (!payFresh) {
                    throttledDiag(
                        payDiagAt, "payfresh:$pkg",
                        "payDiag v=1 pkg=$pkg route=notification " +
                            "fresh=false pattern=$payPattern " +
                            "hasAmount=" +
                            PaymentLogic.hasAmountToken(payHay) +
                            " hasPayee=false redacted=$redacted " +
                            "decision=not_fresh latencyMs=0"
                    )
                } else {
                    val payment = PaymentLogic.parse(
                        pkg, title, text, bigText,
                        isMessageStyle = extras
                            .containsKey("android.messages"),
                        extraFields = payFields
                    )
                    if (payment == null) {
                        PaymentPublisher.logDiag(
                            pkg, "notification", null, "rejected",
                            payEventElapsedMs,
                            pattern = payPattern,
                            hasAmount = PaymentLogic
                                .hasAmountToken(payHay),
                            hasPayee = PaymentLogic
                                .extractPayee(payHay).isNotEmpty(),
                            redacted = redacted
                        )
                    } else {
                        val fp = NotificationFingerprint.hash(
                            "payment_card", pkg, listOf(sbn.key)
                        )
                        PaymentPublisher.publish(
                            context = this,
                            pkg = pkg,
                            result = payment,
                            route = "notification",
                            eventElapsedMs = payEventElapsedMs,
                            cardId = "notif_${sbn.key}",
                            icon = icon,
                            contentIntent = n.contentIntent,
                            extra = ingestExtra(sbn, fp),
                            gate = { card ->
                                publish(card, fp, sbn, isNew)
                            }
                        )
                        // Published / twin-deduped / suppressed:
                        // this notification is claimed either
                        // way, never a generic twin.
                        return
                    }
                }
            }
        }

        // 0) SystemUI torch duplicate (FIX424-TORCH-FILTER): own
        // FLASHLIGHT card is enough. Island only — shade untouched,
        // never cancelNotification, no tombstone.
        val torchMatch = SystemUiTorchFilter.match(
            pkg, n.channelId, title, text, bigText, subText,
            actions.map { it.label }
        )
        if (torchMatch != null) {
            cancelAutoHide("notif_${sbn.key}")
            IslandState.removeBySbnKey(sbn.key)
            DiagLog.log(
                DiagLog.NOTIF,
                "decision=filtered reason=systemui_torch pkg=$pkg " +
                    "keyHash=${DiagLog.idHash(sbn.key)} " +
                    "channelHash=${DiagLog.idHash(n.channelId)} " +
                    "matchedBy=${torchMatch.name.lowercase()} " +
                    "ongoing=$isOngoing category=$category new=$isNew"
            )
            return
        }

        // 0b) Screen recording: STRICT proven shape only —
        // com.oplus.screenrecorder on start_record_channel_id
        // (= CONTROL, no actions at all) / init_record_channel_id
        // (= preparing, no card). Voice recorders and every
        // generic "recording" notification fall through to the
        // voice branch below / generic handling.
        val recCandidate = ScreenRecLogic.isCandidate(
            pkg, title, text, category, isOngoing,
            extras.getBoolean("android.showChronometer", false),
            actions.map { it.label }, n.channelId ?: ""
        )
        if (recCandidate) {
            val showChronometerRec =
                extras.getBoolean("android.showChronometer", false)
            val pausedGuess = (title + text).contains("paused", true)
            val recKinds = ScreenRecLogic.classifyActions(
                actions.map { it.label },
                actions.map { it.iconName }, pausedGuess
            )
            val verdict = ScreenRecLogic.classify(
                pkg, title, text, category, isOngoing,
                showChronometerRec, recKinds, n.channelId ?: ""
            )
            val timeToken = ElapsedAnchorLogic.extractTimeToken(title, text)
            val nowWall = System.currentTimeMillis()
            val actionDump = actions.mapIndexed { i, a ->
                val kind = recKinds.getOrNull(i)
                "$i:kind=$kind:icon=${if (a.hasIcon) 1 else 0}" +
                    ":iconName=${a.iconName.ifBlank { "none" }}" +
                    ":semantic=${a.semanticAction}" +
                    ":pi=${a.pendingIntent != null}" +
                    ":titleShape=${RecDiagLogic.textShape(a.label)}" +
                    ":titleLen=${a.label.length}"
            }
            DiagLog.log(
                DiagLog.NOTIF,
                "screenRecDiag v=3 event=post pkg=$pkg " +
                    "keyHash=${DiagLog.idHash(sbn.key)} id=${sbn.id} " +
                    "channelHash=${DiagLog.idHash(n.channelId)} category=$category " +
                    "ongoing=$isOngoing clearable=${sbn.isClearable} " +
                    "summary=${n.flags and Notification.FLAG_GROUP_SUMMARY != 0} " +
                    "flags=${Integer.toHexString(n.flags)} " +
                    "chronometer=$showChronometerRec " +
                    "countDown=${extras.getBoolean("android.chronometerCountDown", false)} " +
                    "whenDeltaSec=${if (n.`when` > 0) (nowWall - n.`when`) / 1000 else -1} " +
                    "postDeltaSec=${(nowWall - sbn.postTime) / 1000} " +
                    "template=${templateSimple(extras)} " +
                    "extrasKeys=${extras.keySet().sorted()} " +
                    "titleLen=${title.length} textLen=${text.length} " +
                    "bigTextLen=${bigText.length} subTextLen=${subText.length} " +
                    "pausedWord=${(title + text).contains("paused", true)} " +
                    "recordingWord=${(title + text).contains("recording", true)} " +
                    "savedWord=${listOf("saved", "complete", "finished").any { (title + text).contains(it, true) }} " +
                    "backgroundPhrase=${(title + text).contains("running in the background", true)} " +
                    "timeTokenShape=${if (timeToken.isBlank()) "none" else if (timeToken.count { it == ':' } >= 2) "HMMSS" else "MMSS"} " +
                    "contentIntent=${n.contentIntent != null} " +
                    "deleteIntent=${n.deleteIntent != null} " +
                    "contentView=${n.contentView != null} " +
                    "bigContentView=${n.bigContentView != null} " +
                    "headsUpView=${n.headsUpContentView != null} " +
                    "fullscreenIntent=${n.fullScreenIntent != null} " +
                    "visibility=${n.visibility} " +
                    "actions=${actions.size} $actionDump " +
                    "verdict=$verdict new=$isNew route=displayOnly"
            )
            // QA v4.2.6: feed confirmed notification paused
            // signal to the hub state machine.
            if (ScreenRecLogic.isRecorderPackage(pkg)) {
                val hasResume =
                    ScreenRecLogic.RecActionKind.RESUME in recKinds
                val hasPause =
                    ScreenRecLogic.RecActionKind.PAUSE in recKinds
                RecordingControlHub.onNotifPausedSignal(
                    when {
                        (hasResume || pausedGuess) && !hasPause -> true
                        hasPause -> false
                        else -> null
                    }
                )
            }
            // Session snapshot for merge/donor handling.
            recSession[sbn.key] = RecSnapshot(
                sbn = sbn, verdict = verdict, actions = actions,
                kinds = recKinds
            )
            val isStartChannel = ScreenRecLogic.isRecorderPackage(pkg) &&
                n.channelId == "start_record_channel_id"
            val isInitChannel = ScreenRecLogic.isRecorderPackage(pkg) &&
                n.channelId == "init_record_channel_id"
            if (isInitChannel) {
                // Preparing: no card, no generic twin. A new
                // recording is starting, so clear the End
                // tombstone HERE — this early return means the
                // init branch in publishScreenRecording is
                // unreachable, and without this a recording
                // started within the 15s tombstone window would
                // never publish its card (QA v4.2.10).
                RecordingControlHub.clearEndConfirmed()
                return
            }
            if (verdict == ScreenRecLogic.Verdict.CONTROL &&
                Prefs.integrationEnabled("screen_recording")
            ) {
                publishScreenRecording(
                    sbn, n, title, text, appName, icon, isNew
                )
                return
            }
            if (verdict == ScreenRecLogic.Verdict.CONTROL) {
                DiagLog.log(
                    DiagLog.NOTIF,
                    "branch=dropped:recording-integration-off pkg=$pkg"
                )
            }
            if (isStartChannel) {
                // Integration off: respect it, but never show the
                // generic twin for the proven control notification.
                return
            }
            // BACKGROUND_NOTICE / TERMINAL / donor fall through to
            // generic exactly as before (donor actions already in
            // the session map for the control card).
        }

        // 1) Voice recorder
        if (Prefs.integrationEnabled("voice_recorder") && isRecorder(pkg, title, text, actions)) {
            val saved = listOf(
                "saved to recorder", "recording saved", "saved recording",
                "recording complete", "recording finished", "recording saved successfully"
            ).any { (title + text).contains(it, true) }
            val paused = (title + text).contains("paused", true)
            val time = extractTime(title, text, extras)
            val fp = NotificationFingerprint.voice(
                pkg, when { saved -> "saved"; paused -> "paused"; else -> "recording" }
            )
            // Live elapsed anchor (reference copy): pill/card
            // timer ticks + digit-rolls locally instead of
            // waiting for the recorder to repost its text.
            // Chronometer `when` wins, then the time token at
            // post, then first-seen; reposts keep the previous
            // anchor (derive() stale-text guard). Paused/saved
            // freeze at the shown time.
            val existingVoice = IslandState.state.value.cards
                .firstOrNull { it.id == "notif_${sbn.key}" }
            val derived = ElapsedAnchorLogic.derive(
                isTimer = false, paused = paused || saved,
                showChronometer = extras.getBoolean(
                    "android.showChronometer", false
                ),
                countDown = false, whenMs = n.`when`,
                textMs = if (time.isBlank()) null
                    else parseTimeMs(time),
                postTimeMs = sbn.postTime,
                wallNowMs = System.currentTimeMillis(),
                elapsedNowMs = SystemClock.elapsedRealtime(),
                isNew = isNew,
                previous = previousAnchor(existingVoice)
            )
            publish(
                CardData(
                    type = CardType.VOICE, id = "notif_${sbn.key}",
                    title = when { saved -> "Saved to Recorder"; paused -> "Paused"; else -> "Recording" },
                    subtitle = time, timeText = time,
                    appName = appName, packageName = pkg, iconBitmap = icon,
                    isOn = !paused && !saved,
                    actions = actions, contentIntent = n.contentIntent,
                    extra = ingestExtra(sbn, fp, "saved" to saved.toString()) +
                        anchorExtra(derived.anchor),
                    isOngoing = true
                ), fp, sbn, isNew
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

        // 2) Clock timer/stopwatch (FIX424-CLOCK §5): content
        // signal required — an alarm notification from the Clock
        // package must not overwrite a running stopwatch card.
        if (isClock(pkg) &&
            n.flags and Notification.FLAG_GROUP_SUMMARY == 0
        ) {
            val kinds = actions.map {
                ActionMatch.classify(it.label, it.semanticAction)
            }
            val showChronometer =
                extras.getBoolean("android.showChronometer", false)
            val countDown =
                extras.getBoolean("android.chronometerCountDown", false)
            val signal = ClockClassifyLogic.hasSignal(
                category, showChronometer, kinds, title, text
            )
            if (signal == null) {
                DiagLog.log(
                    DiagLog.NOTIF,
                    "branch=dropped:clock-no-signal pkg=$pkg " +
                        "category=$category clearable=${sbn.isClearable}"
                )
            } else if (!Prefs.integrationEnabled("clock")) {
                DiagLog.log(
                    DiagLog.NOTIF,
                    "branch=dropped:clock-integration-off pkg=$pkg"
                )
            } else {
                val time = extractTime(title, text, extras)
                val textMs = ElapsedAnchorLogic.parseTimeMs(time)
                val clockKind = ClockClassifyLogic.kind(
                    countDown, kinds, category, title, text
                )
                val label = if (clockKind == "timer") "Timer"
                else "Elapsed time"
                val paused = ClockClassifyLogic.isPaused(
                    kinds, showChronometer, time.isNotEmpty()
                )
                val existing = IslandState.state.value.cards
                    .firstOrNull { it.id == "clock_$clockKind" }
                val ownerKey = existing?.extra?.get("ownerSbnKey")
                if (existing != null && !existing.isPreview &&
                    ownerKey != null && ownerKey != sbn.key
                ) {
                    DiagLog.log(
                        DiagLog.NOTIF,
                        "clockCollision kind=$clockKind " +
                            "ownerHash=${DiagLog.idHash(ownerKey)} " +
                            "newHash=${DiagLog.idHash(sbn.key)}"
                    )
                }
                val previous = if (ownerKey == sbn.key) {
                    previousAnchor(existing)
                } else null
                val wallNow = System.currentTimeMillis()
                val elapsedNow = SystemClock.elapsedRealtime()
                val derived = ElapsedAnchorLogic.derive(
                    isTimer = clockKind == "timer", paused = paused,
                    showChronometer = showChronometer,
                    countDown = countDown, whenMs = n.`when`,
                    textMs = textMs, postTimeMs = sbn.postTime,
                    wallNowMs = wallNow, elapsedNowMs = elapsedNow,
                    isNew = isNew, previous = previous
                )
                val displayed = ElapsedAnchorLogic.displayedMs(
                    derived.anchor, elapsedNow
                )
                val timerState = if (
                    clockKind == "timer" && !paused && displayed <= 0L
                ) "zero" else ""
                if (timerState == "zero") {
                    DiagLog.log(
                        DiagLog.NOTIF, "clockDiag timer-zero pkg=$pkg"
                    )
                }
                val clockFp = NotificationFingerprint.clock(pkg, clockKind)
                val published = publish(
                    CardData(
                        type = CardType.CLOCK, id = "clock_$clockKind",
                        title = time, subtitle = label,
                        timeText = time, labelText = label,
                        appName = appName, packageName = pkg,
                        iconBitmap = icon,
                        isOn = !paused,
                        actions = actions, contentIntent = n.contentIntent,
                        extra = ingestExtra(sbn, clockFp) +
                            anchorExtra(derived.anchor) + mapOf(
                                "kind" to clockKind,
                                "countDown" to countDown.toString(),
                                "when" to n.`when`.toString(),
                                "ownerSbnKey" to sbn.key,
                                "timerState" to timerState,
                                "liveState" to listOf(
                                    clockKind, paused.toString(),
                                    derived.anchor.frozenMs.toString(),
                                    timerState
                                ).joinToString("|")
                            )
                    ), clockFp, sbn, isNew, bypassSuppression = true
                )
                DiagLog.log(
                    DiagLog.NOTIF,
                    "clockDiag pkg=$pkg kind=$clockKind signal=$signal " +
                        "showChronometer=$showChronometer " +
                        "countDown=$countDown " +
                        "whenDelta=${if (n.`when` > 0) wallNow - n.`when` else -1} " +
                        "postDelta=${wallNow - sbn.postTime} " +
                        "textTime=$time paused=$paused " +
                        "actions=${actions.map { it.label }} " +
                        "category=$category ongoing=$isOngoing " +
                        "clearable=${sbn.isClearable} new=$isNew " +
                        "anchorSource=${derived.anchor.source} " +
                        "reanchor=${derived.reanchor} " +
                        "published=$published"
                )
                return
            }
        }


        // 2b) Gravl rest timer (study): the "gravl" integration
        // is the workout rest timer — lime hourglass countdown.
        // Message/call alerts are gated by message_alerts below.
        if (RestTimerLogic.isRestTimer(pkg, appName, title, text)) {
            if (!Prefs.integrationEnabled("gravl")) {
                DiagLog.log(
                    DiagLog.NOTIF,
                    "branch=dropped:gravl-integration-off pkg=$pkg"
                )
            } else {
                val time = extractTime(title, text, extras)
                val textMs = ElapsedAnchorLogic.parseTimeMs(time)
                val existing = IslandState.state.value.cards
                    .firstOrNull { it.id == "notif_${sbn.key}" }
                val derived = ElapsedAnchorLogic.derive(
                    isTimer = true, paused = false,
                    showChronometer = extras.getBoolean(
                        "android.showChronometer", false
                    ),
                    countDown = extras.getBoolean(
                        "android.chronometerCountDown", true
                    ),
                    whenMs = n.`when`, textMs = textMs,
                    postTimeMs = sbn.postTime,
                    wallNowMs = System.currentTimeMillis(),
                    elapsedNowMs = SystemClock.elapsedRealtime(),
                    isNew = isNew,
                    previous = previousAnchor(existing)
                )
                val fp = NotificationFingerprint.clock(pkg, "rest")
                publish(
                    CardData(
                        type = CardType.GRAVL, id = "notif_${sbn.key}",
                        title = time.ifBlank {
                            RestTimerLogic.format(
                                RestTimerLogic.PREVIEW_SECONDS * 1000
                            )
                        },
                        subtitle = RestTimerLogic.LABEL,
                        labelText = RestTimerLogic.LABEL,
                        appName = appName, packageName = pkg,
                        iconBitmap = icon,
                        accent = Color(RestTimerLogic.LIME_ARGB),
                        actions = actions,
                        contentIntent = n.contentIntent,
                        extra = ingestExtra(sbn, fp) +
                            anchorExtra(derived.anchor) + mapOf(
                                "kind" to RestTimerLogic.KIND,
                                "totalMs" to (textMs ?: 0L).toString(),
                                "liveState" to "rest"
                            ),
                        isOngoing = true
                    ), fp, sbn, isNew, bypassSuppression = true
                )
                DiagLog.log(DiagLog.NOTIF, "branch=gravl-rest pkg=$pkg")
            }
            return
        }

        // 3) Navigation (FIX425-NAV-DETECT): candidate tightening
        // replaces "any Maps notification" — strong/weak candidates
        // become the nav card (RAW degradation, never absence);
        // non-ongoing Maps promos fall to generic.
        val navPlausible = pkg in NavParseLogic.KNOWN_NAV_PKGS ||
            category == Notification.CATEGORY_NAVIGATION
        val navInfoText = if (!navPlausible) "" else extras.getCharSequence(
            Notification.EXTRA_INFO_TEXT
        )?.toString() ?: ""
        // v4.2.26 Maps Live Update form: distance-to-turn in
        // shortCriticalText, remaining = progressMax - progress.
        val navSct = if (!navPlausible) "" else extras.getCharSequence(
            "android.shortCriticalText"
        )?.toString() ?: ""
        val navProgress = extras.getInt(Notification.EXTRA_PROGRESS, 0)
        val navProgressMax =
            extras.getInt(Notification.EXTRA_PROGRESS_MAX, 0)
        var navTitleField = title
        var navTextField = text
        var navSubField = subText
        var navRemoteViews = false
        fun parseNav() = NavParseLogic.parse(
            navTitleField, navTextField, navSubField, bigText,
            navInfoText, shortCriticalText = navSct,
            progress = navProgress, progressMax = navProgressMax,
            isMaps = pkg == "com.google.android.apps.maps"
        )
        var navState = if (!navPlausible) {
            NavParseLogic.NavState()
        } else parseNav()
        // RemoteViews fallback: blank extras, or text-blank with a
        // custom layout that parsed RAW (old Maps form).
        if (navPlausible &&
            (n.contentView != null || n.bigContentView != null) &&
            ((title.isBlank() && text.isBlank()) ||
                (text.isBlank() &&
                    navState.quality == NavParseLogic.Quality.RAW))
        ) {
            remoteViewsFields(sbn, n)?.let { fields ->
                navTitleField = fields.first
                navTextField = fields.second
                navSubField = fields.third
                navRemoteViews = true
                navState = parseNav()
            }
        }
        val navExitAction = actions.firstOrNull {
            ActionMatch.classify(
                it.label, it.semanticAction, it.iconName
            ) == ActionMatch.Kind.EXIT
        }
        val navLargeIcon = if (navPlausible) loadLargeIcon(sbn, n) else null
        val navCandidate = NavParseLogic.candidate(
            pkg, category, isOngoing, navState.quality,
            hasExitAction = navExitAction != null,
            hasLargeIcon = navLargeIcon != null,
            channelId = n.channelId ?: "",
            hasSctDistance = NavParseLogic.hasDistance(navSct),
            hasProgress = navProgressMax > 0,
            progressStyle = (extras.getString("android.template")
                ?: "").endsWith("ProgressStyle"),
            hasSegments = progressSegmentsOf(extras).isNotEmpty() ||
                progressPointsOf(extras).isNotEmpty(),
            promoted = n.flags and 0x40000 != 0 ||
                extras.getBoolean(
                    "android.requestPromotedOngoing", false
                ),
            hasSct = navSct.isNotBlank(),
            // v4.2.30: group summary never nav; indeterminate
            // ProgressStyle-alone is a WEAK candidate.
            groupSummary = n.flags and
                Notification.FLAG_GROUP_SUMMARY != 0,
            indeterminate = extras.getBoolean(
                Notification.EXTRA_PROGRESS_INDETERMINATE, false
            )
        )
        if (navCandidate != NavParseLogic.Candidate.NONE) {
            startNavSweep()
        }
        if (navPlausible &&
            navCandidate == NavParseLogic.Candidate.NONE
        ) {
            // Never silent (v4.2.26): one test drive must prove why.
            logNavDiag(
                sbn, n, navState, navCandidate,
                decision = "candidate-none",
                largeIcon = navLargeIcon,
                remoteViews = navRemoteViews, isNew = isNew
            )
        }
        if (navCandidate != NavParseLogic.Candidate.NONE) {
            if (!Prefs.integrationEnabled("navigation")) {
                // Respect the owner's switch, but never silently:
                // navDiag + Setup surface, then generic fallthrough
                // (which will usually importance-filter it).
                Prefs.navSeenWhileOff = true
                logNavDiag(
                    sbn, n, navState, navCandidate,
                    decision = "integration-off",
                    largeIcon = navLargeIcon,
                    remoteViews = navRemoteViews, isNew = isNew,
                    force = true
                )
                DiagLog.log(
                    DiagLog.NOTIF,
                    "branch=dropped:nav-integration-off pkg=$pkg"
                )
            } else {
                val fraction = NavParseLogic.progressFraction(
                    extras.getInt(Notification.EXTRA_PROGRESS, 0),
                    extras.getInt(Notification.EXTRA_PROGRESS_MAX, 0)
                )
                val actionKinds = actions.map {
                    ActionMatch.classify(it.label, it.semanticAction).name
                }.joinToString(",")
                val iconHash = navLargeIcon?.let { bmp ->
                    // Content hash (QA v4.2.5): a fresh Bitmap is
                    // built per repost, so identity hashing broke
                    // identical-repost dedupe. Sample <=16x16 grid.
                    val stepX = maxOf(1, bmp.width / 16)
                    val stepY = maxOf(1, bmp.height / 16)
                    val sampled = mutableListOf<Int>()
                    var y = 0
                    while (y < bmp.height) {
                        var x = 0
                        while (x < bmp.width) {
                            sampled += try {
                                bmp.getPixel(x, y)
                            } catch (e: Exception) { 0 }
                            x += stepX
                        }
                        y += stepY
                    }
                    DiagLog.idHash(
                        NavParseLogic.iconSig(
                            bmp.width, bmp.height, sampled
                        )
                    )
                } ?: "none"
                val dedupeSig = navState.dedupeSig(actionKinds, iconHash)
                if (navDedupe[sbn.key] == dedupeSig &&
                    IslandState.state.value.cards.any {
                        it.id == "notif_${sbn.key}"
                    }
                ) {
                    logNavDiag(
                        sbn, n, navState, navCandidate,
                        decision = "deduped",
                        largeIcon = navLargeIcon,
                        remoteViews = navRemoteViews, isNew = isNew
                    )
                    MapsPipHub.onRealNavCard()
                    // Pill visibility (v4.2.27): a deduped repost
                    // must still surface if nothing is current.
                    if (IslandState.state.value.currentCard == null) {
                        IslandState.bringToTopId("notif_${sbn.key}")
                        OverlayController.refreshVisibility()
                    }
                    return
                }
                val existedBefore = IslandState.state.value.cards
                    .any { it.id == "notif_${sbn.key}" }
                val prevManeuver = IslandState.state.value.cards
                    .firstOrNull { it.id == "notif_${sbn.key}" }
                    ?.extra?.get("maneuver")
                val fp = NotificationFingerprint.navigation(
                    pkg, navState.instruction, navState.maneuver.name
                )
                val published = publish(
                    CardData(
                        type = CardType.NAVIGATION,
                        id = "notif_${sbn.key}",
                        title = navState.title.ifBlank {
                            title.ifBlank { text }.ifBlank { appName }
                        },
                        subtitle = navState.subtitle,
                        appName = appName, packageName = pkg,
                        iconBitmap = icon, artBitmap = navLargeIcon,
                        accent = Color(0xFF3B82F6),
                        progress = fraction,
                        actions = actions,
                        contentIntent = n.contentIntent,
                        extra = ingestExtra(sbn, fp) + mapOf(
                            "maneuver" to navState.maneuver.name,
                            "phase" to navState.phase.name,
                            "distanceText" to navState.distanceToTurnText,
                            "instruction" to navState.instruction,
                            "parseQuality" to navState.quality.name,
                            "hasExit" to (navExitAction != null).toString(),
                            "liveState" to navState.stateSig
                        ),
                        isOngoing = true
                    ), fp, sbn, isNew,
                    // Live session: fingerprint tombstones never
                    // bury a trip (session-hide still applies,
                    // with manoeuvre/near-turn resurrection).
                    bypassSuppression = true
                )
                if (published) {
                    navDedupe[sbn.key] = dedupeSig
                    // First appearance brings the pill current;
                    // a manoeuvre change re-tops it (v4.2.26) so
                    // the turn is never buried under media/charging.
                    if (!existedBefore ||
                        prevManeuver != navState.maneuver.name
                    ) {
                        IslandState.bringToTopId("notif_${sbn.key}")
                    }
                    if (!existedBefore) {
                        IslandState.bringToTopId("notif_${sbn.key}")
                        DiagLog.log(
                            DiagLog.NOTIF,
                            "navDiag session-start " +
                                "keyHash=${DiagLog.idHash(sbn.key)}"
                        )
                    }
                } else {
                    // Hidden/suppressed: clear dedupe so a later
                    // reveal/session is never deduped away.
                    navDedupe.remove(sbn.key)
                }
                if (published) {
                    MapsPipHub.onRealNavCard()
                    OverlayController.refreshVisibility()
                }
                logNavDiag(
                    sbn, n, navState, navCandidate,
                    decision = if (published) "published" else "suppressed",
                    largeIcon = navLargeIcon,
                    remoteViews = navRemoteViews, isNew = isNew,
                    force = !existedBefore
                )
                DiagLog.log(DiagLog.NOTIF, "branch=nav pkg=$pkg")
                return
            }
        }

        // 3b) Android 16 Live Updates / ProgressStyle (v4.2.26):
        // after navigation (nav card wins), before classic
        // progress so a stepper never lands in the download card.
        if (Prefs.integrationEnabled("live_update") &&
            !navPlausible
        ) {
            val sct = extras.getCharSequence(
                "android.shortCriticalText"
            )?.toString() ?: ""
            // India live stages (v4.2.76): Zomato/Swiggy/
            // Blinkit/Zepto/Ola/Uber/Rapido/Amazon/Flipkart/
            // Meesho + transit, parsed after the OTP/payment
            // guards above (parser abstains on both, promo
            // and unknown providers). A real ProgressStyle
            // notification keeps the existing branch below —
            // its segments are the app's own truth. India
            // stages need no ongoing flag and no progress
            // extras: headline/detail/stage/plate/ETA come
            // from the text, redacted by the parser.
            val hasProgressStyle =
                (extras.getString("android.template") ?: "")
                    .endsWith("ProgressStyle") ||
                    progressSegmentsOf(extras).isNotEmpty()
            val india = if (!hasProgressStyle &&
                category != Notification.CATEGORY_CALL &&
                n.flags and Notification.FLAG_GROUP_SUMMARY == 0
            ) {
                try {
                    IndiaStageParser.parse(
                        IndiaStageParser.Input(
                            packageName = pkg, title = title,
                            text = text, bigText = bigText,
                            subText = subText))
                } catch (t: Throwable) { null }
            } else null
            if (india != null) {
                val cardId = "notif_${sbn.key}"
                val existed = IslandState.state.value.cards
                    .any { it.id == cardId }
                // Terminal replay/tombstone: a delivered /
                // cancelled update still sitting in the shade
                // must not re-show on rescan or repost.
                if (india.isTerminal && !existed &&
                    (!isNew || sbn.key in terminalCards)
                ) {
                    DiagLog.log(
                        DiagLog.NOTIF,
                        "branch=india_stage_terminal_suppressed " +
                            "pkg=$pkg stage=${india.stage}")
                    return
                }
                val sig = "india|" + india.dedupeKey + "|" +
                    india.headline + "|" + india.detail
                if (liveDedupe[sbn.key] == sig && existed) {
                    return // identical repost: no steal
                }
                val fraction = if (india.isTerminal) 1f else {
                    (india.stageIndex + 0.5f) /
                        india.stageCount.coerceAtLeast(1)
                }
                val liveState = "india|" + india.provider.name +
                    "|" + india.stage.name + "|" +
                    (india.plate ?: "")
                val prevStage = IslandState.state.value.cards
                    .firstOrNull { it.id == cardId }
                    ?.extra?.get("liveState")
                val fp = NotificationFingerprint.hash(
                    "live_update", pkg,
                    listOf(india.dedupeKey, india.headline,
                        india.detail))
                val chip = india.etaMinutes?.let { "$it min" }
                    ?: india.etaClock?.let { "by $it" }
                    ?: india.plate ?: ""
                val published = publish(
                    CardData(
                        type = CardType.LIVE_UPDATE, id = cardId,
                        title = india.headline,
                        subtitle = india.detail.takeIf {
                            it.isNotBlank() &&
                                it != india.headline
                        } ?: india.provider.label,
                        appName = appName, packageName = pkg,
                        iconBitmap = icon,
                        artBitmap = trackerIconOf(extras)
                            ?: loadLargeIcon(sbn, n),
                        accent = appAccent(pkg, icon),
                        progress = fraction,
                        percent = (fraction * 100).toInt(),
                        actions = actions.filter {
                            it.label.isNotBlank()
                        },
                        contentIntent = n.contentIntent,
                        extra = ingestExtra(sbn, fp) + mapOf(
                            "tier" to "INDIA_STAGE",
                            "shortCritical" to chip,
                            "segments" to LiveUpdateLogic
                                .encodeSegments(
                                    List(india.stageCount) {
                                        LiveUpdateLogic
                                            .Segment(1, 0)
                                    }),
                            "points" to "",
                            "styledByProgress" to "true",
                            "liveState" to liveState,
                            "indiaProvider" to
                                india.provider.name,
                            "indiaCategory" to
                                india.category.name,
                            "indiaStage" to india.stage.name,
                            "stageIndex" to
                                india.stageIndex.toString(),
                            "stageCount" to
                                india.stageCount.toString(),
                            "stageLabel" to india.stageLabel,
                            "headline" to india.headline,
                            "detail" to india.detail,
                            "etaMinutes" to
                                (india.etaMinutes
                                    ?.toString() ?: ""),
                            "etaClock" to
                                (india.etaClock ?: ""),
                            "plate" to (india.plate ?: ""),
                            "vehicleType" to
                                india.vehicleType.name,
                            "vehicleLabel" to
                                (india.vehicleLabel ?: ""),
                            "waitingMinutes" to
                                (india.waitingMinutes
                                    ?.toString() ?: ""),
                            "nextStop" to
                                (india.nextStop ?: ""),
                            "platform" to
                                (india.platform ?: ""),
                            "delayMinutes" to
                                (india.delayMinutes
                                    ?.toString() ?: ""),
                            "lineName" to
                                (india.lineName ?: ""),
                            "trainNumber" to
                                (india.trainNumber ?: ""),
                            "destination" to
                                (india.destination ?: ""),
                            "confidence" to
                                india.confidence.name,
                            "terminal" to
                                india.isTerminal.toString(),
                            "dedupeKey" to india.dedupeKey
                        ),
                        // Live until task end/dismiss;
                        // terminal expires on display time.
                        isOngoing = !india.isTerminal
                    ), fp, sbn, isNew, bypassSuppression = true
                )
                if (published) {
                    liveDedupe[sbn.key] = sig
                    if (india.isTerminal) {
                        scheduleTerminalCardRemoval(
                            sbn.key, pkg)
                    } else {
                        terminalCards.remove(sbn.key)
                    }
                    if (!existed || prevStage != liveState) {
                        IslandState.bringToTopId(cardId)
                    }
                } else {
                    liveDedupe.remove(sbn.key)
                }
                DiagLog.log(
                    DiagLog.NOTIF,
                    "branch=india_stage pkg=$pkg " +
                        "provider=${india.provider} " +
                        "stage=${india.stage} " +
                        "terminal=${india.isTerminal} " +
                        "published=$published")
                return
            }
            val live = LiveUpdateLogic.classify(
                LiveUpdateLogic.Input(
                    pkg = pkg, category = category,
                    ongoing = isOngoing,
                    groupSummary = n.flags and
                        Notification.FLAG_GROUP_SUMMARY != 0,
                    template = extras.getString("android.template")
                        ?: "",
                    promoted = n.flags and 0x40000 != 0,
                    requestPromoted = extras.getBoolean(
                        "android.requestPromotedOngoing", false
                    ),
                    shortCriticalText = sct,
                    title = title, text = text,
                    progress = extras.getInt(
                        Notification.EXTRA_PROGRESS, 0
                    ),
                    progressMax = extras.getInt(
                        Notification.EXTRA_PROGRESS_MAX, 0
                    ),
                    indeterminate = extras.getBoolean(
                        Notification.EXTRA_PROGRESS_INDETERMINATE,
                        false
                    ),
                    segments = progressSegmentsOf(extras),
                    points = progressPointsOf(extras),
                    styledByProgress = extras.getBoolean(
                        "android.progressStyledByProgress", true
                    )
                )
            )
            if (live != null) {
                val sig = live.dedupeSig()
                val cardId = "notif_${sbn.key}"
                val existed = IslandState.state.value.cards
                    .any { it.id == cardId }
                if (liveDedupe[sbn.key] == sig && existed) {
                    return // identical repost: no publish, no steal
                }
                val prevStage = IslandState.state.value.cards
                    .firstOrNull { it.id == cardId }
                    ?.extra?.get("liveState")
                val fp = NotificationFingerprint.hash(
                    "live_update", pkg,
                    listOf(live.stageText, live.shortCritical)
                )
                val published = publish(
                    CardData(
                        type = CardType.LIVE_UPDATE, id = cardId,
                        title = title.ifBlank { appName },
                        subtitle = live.stageText,
                        appName = appName, packageName = pkg,
                        iconBitmap = icon,
                        artBitmap = trackerIconOf(extras)
                            ?: loadLargeIcon(sbn, n),
                        accent = appAccent(pkg, icon),
                        progress = live.fraction,
                        actions = actions.filter {
                            it.label.isNotBlank()
                        },
                        contentIntent = n.contentIntent,
                        extra = ingestExtra(sbn, fp) + mapOf(
                            "tier" to live.tier.name,
                            "shortCritical" to live.shortCritical,
                            "segments" to LiveUpdateLogic
                                .encodeSegments(live.segments),
                            "points" to LiveUpdateLogic
                                .encodePoints(live.points),
                            "styledByProgress" to
                                live.styledByProgress.toString(),
                            "liveState" to live.liveState
                        ),
                        isOngoing = true
                    ), fp, sbn, isNew, bypassSuppression = true
                )
                if (published) {
                    liveDedupe[sbn.key] = sig
                    // Steal only on first appearance + stage change.
                    if (!existed || prevStage != live.liveState) {
                        IslandState.bringToTopId(cardId)
                    }
                } else {
                    liveDedupe.remove(sbn.key)
                }
                DiagLog.log(
                    DiagLog.NOTIF,
                    "branch=live_update pkg=$pkg tier=${live.tier} " +
                        "published=$published"
                )
                return
            }
        }

        // 4) Sports (Google app)
        if (Prefs.integrationEnabled("sports_score") &&
            pkg == "com.google.android.googlequicksearchbox" &&
            isSports(title, text, bigText)
        ) {
            val sportsCard = parseSports(
                sbn, title, text, bigText, appName, icon, actions, n
            )
            val fp = NotificationFingerprint.sports(
                pkg,
                sportsCard.extra["score"] ?: "",
                sportsCard.extra["score2"] ?: "",
                sportsCard.extra["status"] ?: ""
            )
            publish(
                sportsCard.copy(
                    extra = sportsCard.extra + ingestExtra(sbn, fp),
                    isOngoing = isOngoing
                ), fp, sbn, isNew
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
            val rawPct = if (progressMax > 0) {
                (progressVal.toLong() * 100 / progressMax).toInt()
            } else -1
            // Shade already says complete while extras
            // lag at 80/90%: complete text in ANY field
            // (title/text/big/sub) forces the 100 tick.
            val pct = if (rawPct in 0..99 &&
                ProgressCompleteLogic.isCompleteText(
                    title,
                    listOf(text, bigText, subText)
                        .joinToString(" "))
            ) 100 else rawPct
            val progressExisted =
                IslandState.state.value.cards.any { it.id == "notif_${sbn.key}" }
            val completeAction = ProgressCompleteLogic.action(
                percent = pct,
                alreadyCompleted = sbn.key in completedProgress,
                cardExisted = progressExisted,
                isNewPost = isNew
            )
            if (completeAction ==
                ProgressCompleteLogic.Action.SUPPRESS_REPOST
            ) {
                // Completed download reposting 100%: never resurrect.
                IslandState.removeBySbnKey(sbn.key)
                DiagLog.log(
                    DiagLog.NOTIF,
                    "branch=progress_complete_suppressed pkg=$pkg"
                )
                return
            }
            if (completeAction ==
                ProgressCompleteLogic.Action.RUNNING
            ) {
                completedProgress.remove(sbn.key) // new run
            }
            val fp = NotificationFingerprint.progress(pkg, title, text)
            // Text broadening: file name / bytes / speed /
            // ETA / failed state from the words when the
            // extras only carry a bare percent.
            val dlText = try {
                DownloadTextParser.parse(
                    DownloadTextParser.Input(
                        packageName = pkg, title = title,
                        text = text, bigText = bigText,
                        extrasPercent = pct.takeIf {
                            it in 0..100 },
                        extrasIndeterminate = indeterminate))
            } catch (t: Throwable) { null }
            val published = publish(
                CardData(
                    type = CardType.PROGRESS, id = "notif_${sbn.key}",
                    title = title.ifBlank {
                        dlText?.fileName ?: "Downloading file…"
                    },
                    subtitle = text.ifBlank {
                        dlText?.let { downloadDetailText(it) }
                            ?: ""
                    },
                    appName = appName, packageName = pkg, iconBitmap = icon,
                    percent = pct,
                    progress = if (pct >= 100) 1f
                        else if (progressMax > 0) {
                            progressVal.toFloat() / progressMax
                        } else -1f,
                    actions = actions, contentIntent = n.contentIntent,
                    extra = ingestExtra(
                        sbn, fp,
                        "indeterminate" to indeterminate.toString(),
                        "failed" to (
                            title.contains("fail", true) ||
                                text.contains("fail", true) ||
                                text.contains("error", true) ||
                                dlText?.state ==
                                    DownloadTextParser
                                        .State.FAILED
                            ).toString(),
                        "downloadState" to
                            (dlText?.state?.name ?: ""),
                        "fileName" to
                            (dlText?.fileName ?: ""),
                        "speedText" to
                            (dlText?.speedText ?: ""),
                        "etaText" to (dlText?.etaText ?: ""),
                        // v4.2.42 download detail: raw
                        // current/max for MB when byte-like.
                        "progressCurrent" to progressVal.toString(),
                        "progressMax" to progressMax.toString()
                    ),
                    // Complete is terminal even if the app keeps
                    // the ongoing flag: direct-dismissible, and the
                    // display-time hold below owns its removal.
                    isOngoing = isOngoing && completeAction ==
                        ProgressCompleteLogic.Action.RUNNING
                ), fp, sbn, isNew
            )
            // 100%: tick card stays for the user-set notification
            // display time (tap opens the file), then removes
            // itself — island only, shade entry untouched.
            // Tombstone first so reposts cannot revive it.
            if (published && completeAction ==
                ProgressCompleteLogic.Action.SHOW_TICK_AND_REMOVE
            ) {
                scheduleProgressCompleteRemoval(sbn.key, pkg)
            }
            DiagLog.log(
                DiagLog.NOTIF,
                "branch=progress pkg=$pkg pct=$pct action=$completeAction"
            )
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

        // 5b) Progress completion without progress extras (Chrome
        // swaps to a "Download complete" notification): tick card
        // held for the display time, tap opens the file via this
        // notification's contentIntent; reposts suppressed by
        // tombstone. The completion often arrives under a NEW key
        // while the running card lives under the old one — match
        // the app's sole running progress card too, else the
        // completion fell through to the generic branch (often
        // importance-filtered) and the progress pill just vanished.
        val progressCards = IslandState.state.value.cards.filter {
            it.type == CardType.PROGRESS && !it.isPreview
        }
        val sameKeyProgress = progressCards.firstOrNull {
            it.id == "notif_${sbn.key}"
        }
        val runningProgress = progressCards.filter {
            it.packageName == pkg && it.percent < 100 &&
                it.extra["failed"] != "true"
        }.maxByOrNull { it.updatedAt }
        val existingProgress = sameKeyProgress ?: runningProgress
        if ((existingProgress != null || sbn.key in completedProgress) &&
            ProgressCompleteLogic.isCompleteText(
                title,
                listOf(text, bigText, subText)
                    .joinToString(" "))
        ) {
            if (sbn.key in completedProgress && existingProgress == null) {
                IslandState.removeBySbnKey(sbn.key)
                DiagLog.log(
                    DiagLog.NOTIF,
                    "branch=progress_complete_suppressed pkg=$pkg"
                )
                return
            }
            val fp = NotificationFingerprint.progress(pkg, title, text)
            val published = publish(
                CardData(
                    type = CardType.PROGRESS, id = "notif_${sbn.key}",
                    title = title.ifBlank {
                        existingProgress?.title ?: "Download complete"
                    },
                    subtitle = text.ifBlank { "Complete" },
                    appName = appName, packageName = pkg,
                    iconBitmap = icon, percent = 100, progress = 1f,
                    actions = actions, contentIntent = n.contentIntent,
                    extra = ingestExtra(
                        sbn, fp,
                        "indeterminate" to "false",
                        "failed" to "false"
                    ),
                    isOngoing = false
                ), fp, sbn, isNew
            )
            if (published) {
                // Different-key completion replaces the running
                // card: drop it + tombstone its key so its later
                // removal/repost cannot resurrect a second pill.
                val replaced = existingProgress?.takeIf {
                    it.id != "notif_${sbn.key}"
                }
                if (replaced != null) {
                    replaced.extra["sbnKey"]?.let { oldKey ->
                        completedProgress[oldKey] =
                            SystemClock.elapsedRealtime()
                    }
                    IslandState.removeCard(replaced.id)
                }
                if (sbn.key !in completedProgress ||
                    replaced != null
                ) {
                    scheduleProgressCompleteRemoval(sbn.key, pkg)
                }
            }
            DiagLog.log(
                DiagLog.NOTIF, "branch=progress_complete_text pkg=$pkg"
            )
            return
        }

        // 5c) Text-only downloads (v4.2.76 broadening):
        // browsers / file apps that post progress only in
        // words ("45% · 12 MB / 27 MB · 1.2 MB/s", "Download
        // paused", "Download failed") with no progress
        // extras. Parser abstains on promo/OTP/payment and
        // bare "Downloading…" from unknown apps. Same
        // integration + per-app progress filter as branch 5.
        if (Prefs.integrationEnabled("progress_indication") &&
            pkg != "com.google.android.apps.maps" &&
            category != Notification.CATEGORY_CALL &&
            category != Notification.CATEGORY_TRANSPORT &&
            n.flags and Notification.FLAG_GROUP_SUMMARY == 0 &&
            progressAllowed(pkg)
        ) {
            val dl = try {
                DownloadTextParser.parse(
                    DownloadTextParser.Input(
                        packageName = pkg, title = title,
                        text = text, bigText = bigText,
                        extrasPercent = null,
                        extrasIndeterminate = indeterminate))
            } catch (t: Throwable) { null }
            if (dl != null) {
                val cardId = "notif_${sbn.key}"
                val existed = IslandState.state.value.cards
                    .any { it.id == cardId }
                if (dl.isTerminal && !existed &&
                    (!isNew || sbn.key in terminalCards ||
                        (dl.state ==
                            DownloadTextParser.State.COMPLETE &&
                            sbn.key in completedProgress))
                ) {
                    DiagLog.log(
                        DiagLog.NOTIF,
                        "branch=download_text_terminal_" +
                            "suppressed pkg=$pkg " +
                            "state=${dl.state}")
                    return
                }
                val detail = downloadDetailText(dl)
                val sig = "dl|" + dl.dedupeKey + "|" + detail
                if (liveDedupe[sbn.key] == sig && existed) {
                    return
                }
                val pct = dl.percent ?: -1
                val fp = NotificationFingerprint.progress(
                    pkg, title, text)
                val published = publish(
                    CardData(
                        type = CardType.PROGRESS, id = cardId,
                        title = dl.fileName ?: title.ifBlank {
                            when (dl.state) {
                                DownloadTextParser.State
                                    .COMPLETE ->
                                    "Download complete"
                                DownloadTextParser.State
                                    .FAILED -> "Download failed"
                                DownloadTextParser.State
                                    .CANCELLED ->
                                    "Download cancelled"
                                DownloadTextParser.State
                                    .UPLOADING -> "Uploading…"
                                else -> "Downloading file…"
                            }
                        },
                        subtitle = detail.ifBlank { text },
                        appName = appName, packageName = pkg,
                        iconBitmap = icon,
                        percent = pct,
                        progress = if (pct >= 0) {
                            pct / 100f
                        } else -1f,
                        actions = actions,
                        contentIntent = n.contentIntent,
                        extra = ingestExtra(
                            sbn, fp,
                            "indeterminate" to
                                dl.indeterminate.toString(),
                            "failed" to (dl.state ==
                                DownloadTextParser.State
                                    .FAILED).toString(),
                            "terminal" to
                                dl.isTerminal.toString(),
                            "downloadState" to dl.state.name,
                            "fileName" to
                                (dl.fileName ?: ""),
                            "bytesDoneText" to
                                (dl.bytesDoneText ?: ""),
                            "bytesTotalText" to
                                (dl.bytesTotalText ?: ""),
                            "speedText" to
                                (dl.speedText ?: ""),
                            "etaText" to (dl.etaText ?: ""),
                            "sourceKind" to
                                dl.sourceKind.name,
                            "progressCurrent" to "-1",
                            "progressMax" to "-1"
                        ),
                        isOngoing = !dl.isTerminal
                    ), fp, sbn, isNew
                )
                if (published) {
                    liveDedupe[sbn.key] = sig
                    when {
                        dl.state == DownloadTextParser.State
                            .COMPLETE ->
                            scheduleProgressCompleteRemoval(
                                sbn.key, pkg)
                        dl.isTerminal ->
                            scheduleTerminalCardRemoval(
                                sbn.key, pkg)
                        else -> {
                            terminalCards.remove(sbn.key)
                            completedProgress.remove(sbn.key)
                        }
                    }
                    if (!existed) {
                        IslandState.bringToTopId(cardId)
                    }
                } else {
                    liveDedupe.remove(sbn.key)
                }
                DiagLog.log(
                    DiagLog.NOTIF,
                    "branch=download_text pkg=$pkg " +
                        "state=${dl.state} pct=$pct " +
                        "published=$published")
                return
            }
        }

        // 6) Calls via Gravl card (FIX425-MESSAGE-CALL §6):
        // detection beyond category (ODialer outgoing), state +
        // never-reset duration anchor, real photo avatar.
        // CallStyle extras synthesis (FIX426-B §2.1): answer/
        // decline/hang-up PendingIntents may live only in extras,
        // with icon-only or empty n.actions. Blank-label actions
        // are kept; classification uses semantic -> label -> icon.
        val callTypeExtra = try {
            extras.getInt(Notification.EXTRA_CALL_TYPE, 0)
        } catch (e: Exception) { 0 }
        val callActions = run {
            val merged = actions.toMutableList()
            fun synthesise(
                extraKey: String, kind: ActionMatch.Kind, label: String
            ): Boolean {
                val pi = try {
                    if (android.os.Build.VERSION.SDK_INT >= 33) {
                        extras.getParcelable(
                            extraKey, android.app.PendingIntent::class.java
                        )
                    } else {
                        @Suppress("DEPRECATION")
                        extras.getParcelable<android.app.PendingIntent>(
                            extraKey
                        )
                    }
                } catch (e: Exception) { null } ?: return false
                val exists = merged.any {
                    it.pendingIntent == pi ||
                        ActionMatch.classify(
                            it.label, it.semanticAction, it.iconName
                        ) == kind
                }
                if (!exists) {
                    merged += CardAction(
                        id = "callstyle_${kind.name.lowercase()}",
                        label = label, pendingIntent = pi,
                        sourcePkg = pkg
                    )
                }
                return true
            }
            val hasAnswerExtra = synthesise(
                Notification.EXTRA_ANSWER_INTENT,
                ActionMatch.Kind.ANSWER, "Answer"
            )
            val hasDeclineExtra = synthesise(
                Notification.EXTRA_DECLINE_INTENT,
                ActionMatch.Kind.DECLINE, "Decline"
            )
            val hasHangUpExtra = synthesise(
                Notification.EXTRA_HANG_UP_INTENT,
                ActionMatch.Kind.HANGUP, "Hang up"
            )
            callStyleDiag = "answer=$hasAnswerExtra " +
                "decline=$hasDeclineExtra hangup=$hasHangUpExtra"
            merged.toList()
        }
        val callKinds = callActions.map {
            ActionMatch.classify(it.label, it.semanticAction, it.iconName)
        }
        if (MessageCallLogic.isCall(pkg, category, title, text, callKinds) ||
            callTypeExtra in 1..3
        ) {
            val textState = MessageCallLogic.callState(
                title, text, callKinds
            )
            // EXTRA_CALL_TYPE is stronger than text (1 incoming,
            // 2 ongoing, 3 screening); outgoing text wins over 2.
            val state = when (callTypeExtra) {
                1 -> MessageCallLogic.CallState.INCOMING
                3 -> MessageCallLogic.CallState.SCREENING
                2 -> if (textState == MessageCallLogic.CallState.OUTGOING) {
                    textState
                } else MessageCallLogic.CallState.ONGOING
                else -> textState
            }
            val stateKey = state.name.lowercase()
            val existingCall = IslandState.state.value.cards
                .firstOrNull { it.id == "notif_${sbn.key}" }
            val anchor = MessageCallLogic.durationAnchor(
                existingAnchorMs = existingCall
                    ?.extra?.get("callStartElapsedMs")?.toLongOrNull(),
                existingState = existingCall?.extra?.get("callState") ?: "",
                newState = state,
                showChronometer = extras.getBoolean(
                    "android.showChronometer", false
                ),
                whenMs = n.`when`,
                postTimeMs = sbn.postTime,
                textOffsetMs = ElapsedAnchorLogic.parseTimeMs(
                    ElapsedAnchorLogic.extractTimeToken(title, text)
                ),
                wallNowMs = System.currentTimeMillis(),
                elapsedNowMs = SystemClock.elapsedRealtime()
            )
            val avatar = loadLargeIcon(sbn, n)
            val fp = NotificationFingerprint.call(pkg, title, stateKey)
            val published = publish(
                CardData(
                    type = CardType.GRAVL, id = "notif_${sbn.key}",
                    title = title.ifBlank {
                        when (state) {
                            MessageCallLogic.CallState.INCOMING ->
                                "Incoming call"
                            MessageCallLogic.CallState.OUTGOING ->
                                "Calling…"
                            else -> "Ongoing call"
                        }
                    },
                    subtitle = text,
                    appName = appName, packageName = pkg,
                    iconBitmap = icon, artBitmap = avatar,
                    accent = appAccent(pkg, icon),
                    // Blank-label icon actions kept (FIX426-B).
                    actions = callActions,
                    contentIntent = n.contentIntent,
                    extra = ingestExtra(
                        sbn, fp,
                        "call" to "true",
                        "callState" to stateKey,
                        "callStartElapsedMs" to anchor.toString(),
                        "notifHolding" to
                            (CallControlLogic.notifHolding(
                                callActions.map { it.label }
                            )?.toString() ?: ""),
                        "liveState" to stateKey
                    ),
                    isOngoing = true
                ), fp, sbn, isNew
            )
            if (published && isNew &&
                state == MessageCallLogic.CallState.INCOMING
            ) {
                IslandState.setExpanded(true)
            }
            if (published) CallControlHub.onCallCardAppeared(this)
            val callDiagState = CallControlHub.state.value
            throttledDiag(
                msgDiagAt, "call:$pkg",
                "branch=call v=2 pkg=$pkg callState=$stateKey " +
                    "callTypeExtra=$callTypeExtra " +
                    "hasAvatar=${avatar != null} " +
                    "actions=${callActions.mapIndexed { i, a ->
                        "${callKinds.getOrNull(i)}:${a.semanticAction}:" +
                            "icon=${if (a.hasIcon) 1 else 0}:" +
                            "label=${if (a.label.isNotBlank()) 1 else 0}"
                    }} callStyle={$callStyleDiag} " +
                    "mode=${callDiagState.mode} " +
                    "route=${callDiagState.routeLabel.ifBlank { "earpiece" }} " +
                    "micMute=${callDiagState.micMuted} " +
                    "companion=${if (callDiagState.companionBound) "bound" else "unbound"} " +
                    "capsHold=${callDiagState.companionCapHold} " +
                    "shizuku=${callDiagState.shizukuReady} " +
                    "answerPerm=${callDiagState.answerPermGranted}"
            )
            return
        }

        // 7) Generic notifications (FIX426-A): MessagingStyle parse
        // -> stable fingerprint + novelty -> freshness gate. Only
        // messages arriving now show; live status branches above
        // are exempt by construction.
        val ranking = Ranking()
        val rankingFound = try {
            currentRanking.getRanking(sbn.key, ranking)
        } catch (e: Exception) { false }
        val imp = NotificationGate.importance(
            rankingFound = rankingFound,
            rankingImportance = ranking.importance,
            channelImportance = try { ranking.channel?.importance } catch (e: Exception) { null }
        )
        val nowWall = System.currentTimeMillis()

        // --- MessagingStyle parse with fallback + proof (§5.1) ---
        val templateName = extras.getString("android.template")
            ?.substringAfterLast('.') ?: "none"
        var styleOutcome = "none"
        var styleError = ""
        val messagingStyle = try {
            androidx.core.app.NotificationCompat.MessagingStyle
                .extractMessagingStyleFromNotification(n)
        } catch (t: Throwable) {
            styleError = t.javaClass.simpleName
            null
        }
        data class MsgEntry(
            val text: String, val sender: String, val ts: Long,
            val personIcon: androidx.core.graphics.drawable.IconCompat?,
            val personBitmap: Bitmap? = null
        )
        var entries: List<MsgEntry> = emptyList()
        // v4.2.7 (audit C): full message count for novelty/count
        // logic, while retained entries are capped (below) so a
        // shade full of group chats cannot OOM the listener
        // rescan. Only the latest entry is ever rendered.
        var totalEntryCount = 0
        var historicCount = 0
        if (messagingStyle != null &&
            messagingStyle.messages.isNotEmpty()
        ) {
            styleOutcome = "parsed"
            totalEntryCount = messagingStyle.messages.size
            entries = messagingStyle.messages.takeLast(20).map { m ->
                MsgEntry(
                    m.text?.toString() ?: "",
                    m.person?.name?.toString() ?: "",
                    m.timestamp, m.person?.icon
                )
            }
            historicCount = try {
                messagingStyle.historicMessages.size
            } catch (t: Throwable) { 0 }
        } else if (extras.containsKey("android.messages")) {
            // Manual parse: separates classloader failure from
            // genuinely absent style.
            try {
                extras.classLoader = classLoader
                @Suppress("DEPRECATION")
                val bundles = extras.getParcelableArray("android.messages")
                @Suppress("DEPRECATION")
                val historicBundles =
                    extras.getParcelableArray("android.messages.historic")
                // Cap before parsing: retain at most the last 20
                // messages; historic messages are count-only and
                // are never parsed or rasterised.
                totalEntryCount = bundles?.size ?: 0
                historicCount = historicBundles?.size ?: 0
                val parsed = android.app.Notification.MessagingStyle
                    .Message.getMessagesFromBundleArray(
                        bundles?.filterIsInstance<android.os.Bundle>()
                            ?.takeLast(20)?.toTypedArray()
                    ) ?: emptyList()
                // Rasterise ONLY the latest entry's sender icon
                // (v4.2.7): previously every message got a
                // 144x144 bitmap (~83KB each) retained in entries
                // although only the latest is ever used — an OOM
                // risk on listener rescan (OutOfMemoryError is an
                // Error, uncaught by catch (e: Exception)).
                val latestParsed = parsed.maxByOrNull { it.timestamp }
                entries = parsed.map { m ->
                    MsgEntry(
                        m.text?.toString() ?: "",
                        m.senderPerson?.name?.toString() ?: "",
                        m.timestamp, null,
                        if (m !== latestParsed) null else try {
                            m.senderPerson?.icon
                                ?.loadDrawable(this@GravlNotificationListenerService)
                                ?.let { drawable ->
                                    val bmp = Bitmap.createBitmap(
                                        144, 144, Bitmap.Config.ARGB_8888
                                    )
                                    val canvas = Canvas(bmp)
                                    drawable.setBounds(0, 0, 144, 144)
                                    drawable.draw(canvas)
                                    bmp
                                }
                        } catch (t: Throwable) { null }
                    )
                }
                if (entries.isNotEmpty()) styleOutcome = "manual"
            } catch (t: Throwable) {
                styleError = t.javaClass.simpleName
            }
        }
        val textLinesList = extras
            .getCharSequenceArray(Notification.EXTRA_TEXT_LINES)
            ?.map { it.toString() } ?: emptyList()
        val extraNumber = try {
            extras.getInt("android.number", 0)
        } catch (e: Exception) { 0 }
        val isMessageStyle = entries.isNotEmpty()
        if (!isMessageStyle && textLinesList.isNotEmpty()) {
            styleOutcome = "fallback"
        }
        val msgCount = maxOf(
            if (extraNumber > 0) extraNumber else 0,
            totalEntryCount + historicCount,
            if (!isMessageStyle) textLinesList.size else 0
        )
        val latestEntry = entries.maxByOrNull { it.ts }
        val latestMsgTs = latestEntry?.ts ?: 0L
        val convTitle = messagingStyle?.conversationTitle?.toString()
            ?.takeIf { it.isNotBlank() }
            ?: extras.getCharSequence(
                Notification.EXTRA_CONVERSATION_TITLE
            )?.toString()?.takeIf { it.isNotBlank() }
        val shortcutId = try {
            extras.getString("android.shortcutId") ?: ""
        } catch (e: Exception) { "" }
        val groupConv = try {
            messagingStyle?.isGroupConversation
        } catch (e: Exception) { null }
        val msgLines = when {
            entries.size >= 2 -> entries
                .sortedBy { it.ts }.takeLast(2).joinToString("\n") { m ->
                    if (m.sender.isNotBlank()) "${m.sender}: ${m.text}"
                    else m.text
                }
            !isMessageStyle && textLinesList.size >= 2 ->
                textLinesList.takeLast(2).joinToString("\n")
            else -> ""
        }
        val personAvatar = latestEntry?.personBitmap ?: try {
            latestEntry?.personIcon?.loadDrawable(this)
                ?.let { drawable ->
                    val bmp = Bitmap.createBitmap(
                        144, 144, Bitmap.Config.ARGB_8888
                    )
                    val canvas = Canvas(bmp)
                    drawable.setBounds(0, 0, 144, 144)
                    drawable.draw(canvas)
                    bmp
                }
        } catch (t: Throwable) {
            styleError = t.javaClass.simpleName
            null
        }
        val largeIcon = loadLargeIcon(sbn, n)
        val avatar = largeIcon ?: personAvatar
        val avatarRung = when {
            largeIcon != null -> "large"
            personAvatar != null -> "person"
            else -> "none"
        }
        val event = FreshnessLogic.eventTime(
            latestMsgTs, n.`when`, sbn.postTime, nowWall
        )
        throttledDiag(
            msgDiagAt, "msg:$pkg:${DiagLog.idHash(sbn.key)}",
            "msgDiag v=1 pkg=$pkg keyHash=${DiagLog.idHash(sbn.key)} " +
                "template=$templateName style=$styleOutcome " +
                "msgs=$totalEntryCount historic=$historicCount " +
                "count=$msgCount " +
                "latestAge=${FreshnessLogic.ageBucket(latestMsgTs, nowWall)} " +
                "avatar=$avatarRung " +
                "summary=${n.flags and Notification.FLAG_GROUP_SUMMARY != 0} " +
                "group=${groupConv ?: "unknown"}" +
                if (styleError.isNotBlank()) " error=$styleError" else ""
        )

        val baseDecision = NotificationGate.decision(
            notificationsEnabled = Prefs.notificationsEnabled,
            gravlEnabled = Prefs.messageAlertsEnabled(),
            appsConfigured = Prefs.notificationAppsConfigured,
            allowedApps = Prefs.notificationApps,
            pkg = pkg,
            groupSummary = n.flags and Notification.FLAG_GROUP_SUMMARY != 0,
            ambient = rankingFound && ranking.isAmbient,
            importance = imp.value,
            ongoingService = isOngoing &&
                category == Notification.CATEGORY_SERVICE
        )
        if (baseDecision != "shown") {
            DiagLog.log(
                DiagLog.NOTIF,
                "decision=filtered reason=$baseDecision pkg=$pkg " +
                    "keyHash=${DiagLog.idHash(sbn.key)} importance=${imp.value} " +
                    "src=${imp.source} ongoing=$isOngoing " +
                    "clearable=${sbn.isClearable} category=$category new=$isNew"
            )
            return
        }

        val accent = appAccent(pkg, icon)
        val textLines = textLinesList.joinToString("\n")
        val bubbleBody = when {
            bigText.length > text.length -> bigText
            textLines.length > text.length -> textLines
            else -> text
        }
        // Stable fingerprint (§5.3): volatile fields excluded.
        val lastContent = latestEntry?.text
            ?: textLinesList.lastOrNull()
            ?: text.ifBlank { bigText }
        val fp = if (isOngoing) {
            NotificationFingerprint.genericOngoing(
                pkg, title, text, bigText, category
            )
        } else {
            NotificationFingerprint.stableGeneric(
                pkg = pkg,
                title = convTitle ?: title,
                lastContent = lastContent,
                latestSender = latestEntry?.sender ?: "",
                latestMsgTs = latestMsgTs
            )
        }
        val identityHash = NotificationFingerprint.identityHash(
            pkg = pkg,
            tagHash = sbn.tag?.let {
                NotificationFingerprint.hash("tag", pkg, listOf(it))
            } ?: "",
            notifId = sbn.id,
            channelId = n.channelId ?: "",
            conversationHash = NotificationFingerprint.hash(
                "conv", pkg,
                listOf(convTitle ?: shortcutId)
            )
        )
        val cardId = "notif_${sbn.key}"
        val existingCard = IslandState.state.value.cards
            .firstOrNull { it.id == cardId }
        val seen = SeenStore.find(identityHash)
        val suppressionRecord = SuppressionStore.recordForKey(sbn.key)
        val recordTs = seen?.latestMsgTs
            ?: suppressionRecord?.latestMsgTs ?: 0L
        val recordCount = seen?.msgCount
            ?: suppressionRecord?.msgCount ?: 0
        val novelty = NoveltyLogic.novelty(
            recordLatestMsgTs = recordTs,
            recordMsgCount = recordCount,
            newLatestMsgTs = latestMsgTs,
            newMsgCount = msgCount,
            stableFpChanged = seen == null || seen.stableFp != fp
        )
        val messageLike = isMessageStyle || styleOutcome == "fallback" ||
            category == Notification.CATEGORY_MESSAGE ||
            convTitle != null
        val exemptOngoing = isOngoing && !messageLike
        val freshDecision = if (existingCard == null) {
            FreshnessLogic.creationDecision(
                exemptOngoing = exemptOngoing,
                event = event,
                nowMs = nowWall,
                processWatermarkMs =
                    IslandApplication.processWatermarkMs,
                connectWatermarkMs = connectWatermarkMs,
                source = source,
                seenExists = seen != null,
                novelty = novelty
            )
        } else {
            FreshnessLogic.Decision(true, "update")
        }
        val repostCount = (freshDiagCounts[sbn.key] ?: 0) + 1
        freshDiagCounts[sbn.key] = repostCount
        fun freshDiag(decision: String, reason: String) {
            throttledDiag(
                freshDiagAt, sbn.key,
                "freshDiag v=1 pkg=$pkg keyHash=${DiagLog.idHash(sbn.key)} " +
                    "source=${source.name.lowercase()} decision=$decision " +
                    "reason=$reason novelty=${novelty.name.lowercase()} " +
                    "eventAge=${FreshnessLogic.ageBucket(event.ms, nowWall, event.future)} " +
                    "postAge=${FreshnessLogic.ageBucket(sbn.postTime, nowWall)} " +
                    "existing=${existingCard != null} seen=${seen != null} " +
                    "msgCount=$msgCount ongoing=$isOngoing " +
                    "summary=${n.flags and Notification.FLAG_GROUP_SUMMARY != 0} " +
                    "reposts=$repostCount"
            )
        }
        if (!freshDecision.create) {
            // Silent suppression: no card, no pill steal, no timer,
            // shade untouched. Seen memory updated (§5.4).
            SeenStore.record(
                SeenRecord(
                    identityHash = identityHash, stableFp = fp,
                    latestMsgTs = latestMsgTs, msgCount = msgCount,
                    firstSeenWallMs = nowWall, lastSeenWallMs = nowWall,
                    lastDecision = freshDecision.reason
                )
            )
            freshDiag("suppress", freshDecision.reason)
            return
        }
        val loud = existingCard == null || FreshnessLogic.loudUpdate(
            novelty, event, nowWall, IslandApplication.processWatermarkMs
        )
        // Identical-repost fast path (FIX426-A §5.5, QA v4.2.6):
        // same fingerprint/count/timestamp/content/actions on a
        // visible card is a no-op — no republication churn, no
        // steal, no timer reset.
        if (existingCard != null && !loud &&
            existingCard.extra["stableFp"] == fp &&
            existingCard.extra["msgCount"] == msgCount.toString() &&
            existingCard.extra["latestMsgTs"] ==
                latestMsgTs.toString() &&
            existingCard.title == (convTitle ?: title).take(80) &&
            existingCard.body == bubbleBody.take(480) &&
            (existingCard.extra["msgLines"] ?: "") == msgLines &&
            existingCard.actions.map {
                Triple(it.label, it.semanticAction, it.remoteInputKey)
            } == actions.filter {
                it.label.isNotBlank() || it.remoteInputKey != null
            }.map {
                Triple(it.label, it.semanticAction, it.remoteInputKey)
            }
        ) {
            freshDiag("update_silent", "repost_deduped")
            return
        }
        // Stack bound: max 5 transient cards (§5.5).
        if (existingCard == null && !isOngoing) {
            val transient = IslandState.state.value.cards.filter {
                it.type == CardType.GRAVL && !it.isOngoing &&
                    !it.isPreview && it.extra["call"] != "true"
            }.sortedBy {
                it.extra["firstShownElapsedMs"]?.toLongOrNull()
                    ?: it.updatedAt
            }
            var excess = transient.size -
                (FreshnessLogic.MAX_TRANSIENT_CARDS - 1)
            for (old in transient) {
                if (excess <= 0) break
                if (IslandState.state.value.replyCardId == old.id) continue
                writeSeenFromCard(old, "expired_stack_bound")
                cancelAutoHide(old.id)
                IslandState.expireNotification(old.id)
                excess--
            }
        }
        val firstShown = existingCard?.extra?.get("firstShownElapsedMs")
            ?: SystemClock.elapsedRealtime().toString()
        val published = publish(
            CardData(
                type = CardType.GRAVL, id = cardId,
                title = RedactionLogic.sanitize(convTitle ?: title)
                    .ifBlank { appName }.take(80),
                subtitle = RedactionLogic.sanitize(text)
                    .ifBlank {
                        if (redacted) "New notification" else ""
                    }.take(240),
                body = RedactionLogic.sanitize(bubbleBody)
                    .ifBlank {
                        if (redacted) "New notification" else ""
                    }.take(480),
                appName = appName, packageName = pkg,
                iconBitmap = icon, artBitmap = avatar,
                accent = accent,
                actions = actions.filter {
                    it.label.isNotBlank() || it.remoteInputKey != null
                },
                contentIntent = n.contentIntent,
                extra = ingestExtra(
                    sbn, fp,
                    "msgCount" to msgCount.toString(),
                    "msgLines" to RedactionLogic.sanitize(msgLines),
                    "hasAvatar" to (avatar != null).toString(),
                    "avatarSource" to avatarRung,
                    "latestMsgTs" to latestMsgTs.toString(),
                    "eventTimeMs" to event.ms.toString(),
                    "stableFp" to fp,
                    "identityHash" to identityHash,
                    "firstShownElapsedMs" to firstShown,
                    // Piku no-pet gate: redacted placeholder
                    // or secret/private visibility = private
                    // content, pet never surfaces it.
                    "private" to (redacted ||
                        n.visibility ==
                        android.app.Notification
                            .VISIBILITY_SECRET ||
                        n.visibility ==
                        android.app.Notification
                            .VISIBILITY_PRIVATE).toString()
                ),
                isOngoing = isOngoing
            ), fp, sbn, isNew,
            novelty = novelty, noveltyGate = !isOngoing
        )
        if (!published) {
            freshDiag("suppress", "tombstone")
            return
        }
        SeenStore.record(
            SeenRecord(
                identityHash = identityHash, stableFp = fp,
                latestMsgTs = latestMsgTs, msgCount = msgCount,
                firstSeenWallMs = nowWall, lastSeenWallMs = nowWall,
                lastDecision = if (loud) "shown" else "update_silent"
            )
        )
        freshDiag(
            when {
                existingCard == null -> "create"
                loud -> "update_loud"
                else -> "update_silent"
            },
            freshDecision.reason
        )
        // Reply shape diag (§2.4): counts only, never labels/text.
        val selection = replySelectionFor(
            IslandState.state.value.cards.firstOrNull { it.id == cardId }
                ?: CardData(type = CardType.GRAVL, actions = actions)
        )
        throttledDiag(
            msgDiagAt, "reply:$pkg:${DiagLog.idHash(sbn.key)}",
            "replyDiag v=1 pkg=$pkg keyHash=${DiagLog.idHash(sbn.key)} " +
                "actions=${actions.size} " +
                "remote=${actions.count { it.remoteInputKey != null }} " +
                "wearableRemote=$lastWearableRemoteCount " +
                "secondary=${selection.secondaryIndices.size} " +
                "overflow=${selection.overflowCount} " +
                "swallowedRemote=${selection.swallowedRemoteCount} " +
                "choiceMode=${selection.choiceMode} " +
                "summary=${n.flags and Notification.FLAG_GROUP_SUMMARY != 0}"
        )
        DiagLog.log(
            DiagLog.NOTIF,
            "branch=generic pkg=$pkg ongoing=$isOngoing " +
                "msgCount=$msgCount hasAvatar=${avatar != null} " +
                "style=$styleOutcome loud=$loud"
        )
        Prefs.noteRecentNotifPkg(pkg)
        // Silent updates never steal the pill / reset the timer /
        // re-expand (§5.5). Creation and loud updates do.
        if (loud && (isNew || existingCard == null ||
                IslandState.state.value.currentCard == null)
        ) {
            IslandState.bringToTopId(cardId)
        }
        if (Prefs.notificationMode == "expanded" && loud && isNew) {
            IslandState.setExpanded(true)
        }
        if (PillPersistence.autoHideAllowed(
                CardType.GRAVL.key, isOngoing, false,
                isCall = IslandState.state.value.cards
                    .firstOrNull { it.id == cardId }
                    ?.extra?.get("call") == "true"
            )
        ) {
            if (loud) scheduleAutoHide(cardId)
        } else {
            cancelAutoHide(cardId)
        }
    }

    private fun anchorExtra(
        anchor: ElapsedAnchorLogic.Anchor
    ): Map<String, String> = mapOf(
        "anchorElapsedMs" to anchor.anchorElapsedMs.toString(),
        "anchorUp" to anchor.directionUp.toString(),
        "paused" to anchor.paused.toString(),
        "frozenMs" to anchor.frozenMs.toString(),
        "anchorSource" to anchor.source.name
    )

    private fun previousAnchor(card: CardData?): ElapsedAnchorLogic.Anchor? {
        card ?: return null
        val anchorElapsed = card.extra["anchorElapsedMs"]?.toLongOrNull()
            ?: return null
        return ElapsedAnchorLogic.Anchor(
            directionUp = card.extra["anchorUp"] != "false",
            anchorElapsedMs = anchorElapsed,
            paused = card.extra["paused"] == "true",
            frozenMs = card.extra["frozenMs"]?.toLongOrNull() ?: 0L,
            source = try {
                ElapsedAnchorLogic.Source.valueOf(
                    card.extra["anchorSource"] ?: "NONE"
                )
            } catch (e: Exception) { ElapsedAnchorLogic.Source.NONE }
        )
    }

    private data class RecSnapshot(
        val sbn: StatusBarNotification,
        val verdict: ScreenRecLogic.Verdict,
        val actions: List<CardAction>,
        val kinds: List<ScreenRecLogic.RecActionKind>
    )

    /**
     * Publish/update the one SCREEN_RECORDING card (FIX426-C §6):
     * elapsed-only, monotonic anchor, confirmed-paused only, Open
     * controls reveal. Donor actions are never rendered; no
     * Pause/Resume/End buttons exist in v4.2.6.
     */
    private fun publishScreenRecording(
        sbn: StatusBarNotification, n: Notification,
        title: String, text: String, appName: String,
        icon: android.graphics.Bitmap?, isNew: Boolean
    ) {
        val pkg = sbn.packageName
        // v4.2.9: End already confirmed (preview window); a
        // repost before notification removal must not resurrect.
        if (RecordingControlHub.endConfirmed &&
            ScreenRecLogic.isRecorderPackage(pkg)
        ) {
            if (n.channelId == "init_record_channel_id") {
                RecordingControlHub.clearEndConfirmed()
            } else return
        }
        val isStartChannel = ScreenRecLogic.isRecorderPackage(pkg) &&
            n.channelId == "start_record_channel_id"
        // Donor kinds only feed the paused signal + diag; the
        // actions themselves are not rendered (proof gate §5.2).
        val donors = recSession.values.filter {
            it.verdict == ScreenRecLogic.Verdict.CONTROL ||
                it.kinds.any { k ->
                    k != ScreenRecLogic.RecActionKind.OTHER
                }
        }
        val mergedKinds = donors.flatMap { it.kinds }.distinct()
        val existing = IslandState.cardOf(CardType.SCREEN_RECORDING)
        val existingIsStart = existing?.extra?.get("channelId") ==
            "start_record_channel_id"
        val sameSession = existing != null && !existing.isPreview &&
            (existing.extra["postTime"] == sbn.postTime.toString() ||
                existing.extra["ownerSbnKey"] == sbn.key ||
                (existingIsStart && !isStartChannel) ||
                // v4.2.8: key+postTime both churn on repost; a live
                // start-channel card from same pkg is same session,
                // anchor must never reset.
                (existingIsStart && isStartChannel &&
                    existing.packageName == pkg &&
                    RecordingControlHub.sessionLive))
        val wallNow = System.currentTimeMillis()
        val elapsedNow = SystemClock.elapsedRealtime()
        // Paused: confirmed signals only. The hub session state
        // (fix 2) is authoritative while a session is live, so a
        // repost/collapse — even one recreating the card — can
        // never un-pause a really-paused recording or resurrect
        // a counted-ahead anchor. A new session may start paused
        // only on a recorder-package notification signal.
        val notifPausedSignal = ScreenRecLogic.isRecorderPackage(pkg) &&
            ScreenRecLogic.isPaused(mergedKinds, title, text)
        val hubPaused = RecordingControlHub.sessionPausedOrNull()
        val hubFrozenMs = RecordingControlHub.sessionFrozenMsOrNull()
        val paused = hubPaused ?: if (sameSession) {
            existing.extra["paused"] == "true"
        } else notifPausedSignal
        val previous = if (sameSession) previousAnchor(existing) else null
        val anchor = when {
            previous != null -> previous.copy(
                paused = paused,
                frozenMs = if (paused) {
                    hubFrozenMs ?: previous.frozenMs
                } else previous.frozenMs
            )
            isStartChannel -> ElapsedAnchorLogic.Anchor(
                directionUp = true,
                anchorElapsedMs = RecElapsedLogic.anchorFromPost(
                    sbn.postTime, wallNow, elapsedNow
                ),
                paused = paused,
                frozenMs = if (paused) {
                    hubFrozenMs
                        ?: (wallNow - sbn.postTime).coerceAtLeast(0)
                } else 0L,
                source = ElapsedAnchorLogic.Source.START_CHANNEL_POST
            )
            else -> ElapsedAnchorLogic.Anchor(
                // Donor CONTROL without start channel: first seen.
                directionUp = true,
                anchorElapsedMs = elapsedNow,
                paused = paused,
                frozenMs = if (paused) {
                    hubFrozenMs
                        ?: (wallNow - sbn.postTime).coerceAtLeast(0)
                } else 0L,
                source = ElapsedAnchorLogic.Source.FIRST_SEEN
            )
        }
        val state = if (paused) "paused" else "recording"
        val fp = NotificationFingerprint.screenRecording(pkg, state)
        val route = "directToolbar"
        val highWater = if (paused && hubFrozenMs != null) {
            hubFrozenMs
        } else if (sameSession) {
            existing.extra["displayHighWaterMs"]?.toLongOrNull() ?: 0L
        } else 0L
        val published = publish(
            CardData(
                type = CardType.SCREEN_RECORDING,
                id = CardType.SCREEN_RECORDING.key,
                title = "Screen recording",
                subtitle = state,
                appName = appName, packageName = pkg, iconBitmap = icon,
                accent = Tokens.RecordingRed,
                isOn = !paused,
                actions = emptyList(), contentIntent = n.contentIntent,
                extra = ingestExtra(sbn, fp) + anchorExtra(anchor) +
                    (if (existingIsStart && !isStartChannel &&
                        existing != null
                    ) {
                        mapOf(
                            "sbnKey" to (existing.extra["sbnKey"] ?: sbn.key),
                            "postTime" to (existing.extra["postTime"]
                                ?: sbn.postTime.toString()),
                            "channelId" to "start_record_channel_id",
                            "ownerSbnKey" to (existing.extra["ownerSbnKey"]
                                ?: sbn.key)
                        )
                    } else emptyMap()) +
                    mapOf(
                        "ownerSbnKey" to (if (existingIsStart &&
                            !isStartChannel && existing != null
                        ) existing.extra["ownerSbnKey"] ?: sbn.key
                        else sbn.key),
                        "route" to route,
                        "channelId" to (if (existingIsStart &&
                            !isStartChannel
                        ) "start_record_channel_id"
                        else n.channelId ?: ""),
                        "displayHighWaterMs" to highWater.toString(),
                        "liveState" to state
                    ) + (existing?.extra?.get("pendingVerb")
                        ?.takeIf { sameSession && it.isNotBlank() }
                        ?.let { mapOf("pendingVerb" to it) }
                        ?: emptyMap()),
                isOngoing = true
            ), fp, sbn, isNew, bypassSuppression = true
        )
        DiagLog.log(
            DiagLog.NOTIF,
            "screenRecSession v=3 channelHash=${DiagLog.idHash(n.channelId)} " +
                "anchorSource=${anchor.source} " +
                "elapsedAtPostSec=${(wallNow - sbn.postTime) / 1000} " +
                "candidates=${donors.map { it.sbn.packageName }} " +
                "mergedKinds=$mergedKinds paused=$paused route=$route " +
                "published=$published"
        )
        if (isStartChannel) {
            RecordingControlHub.onSession(this, sbn.key, sbn.postTime)
        }
    }

    /** Drop per-notification diag/dedupe bookkeeping on removal so
     *  the maps cannot grow for the life of the process. Suppression
     *  records themselves live in SuppressionStore, untouched. */
    private fun pruneDiagForKey(key: String, pkg: String) {
        suppressedLogAt.remove(key)
        suppressedCounts.remove(key)
        freshDiagAt.remove(key)
        freshDiagCounts.remove(key)
        navDiagAt.remove(key)
        navDiagSig.remove(key)
        navDiagReposts.remove(key)
        val hash = DiagLog.idHash(key)
        msgDiagAt.remove("msg:$pkg:$hash")
        msgDiagAt.remove("reply:$pkg:$hash")
    }

    /**
     * Hold the completed tick card for the user-set notification
     * display time, then remove it from the island ONLY — the
     * shade entry is never cancelled by us (banner block is
     * heads-up-only; shade + sound stay the app's/system's).
     * "Until dismissed" schedules nothing: swipe, tap-to-open or
     * shade dismissal ends it.
     */
    /** "45% · 12 MB / 27 MB · 1.2 MB/s · 2 min left". */
    private fun downloadDetailText(
        dl: DownloadTextParser.Card
    ): String {
        val parts = mutableListOf<String>()
        when (dl.state) {
            DownloadTextParser.State.PAUSED -> parts += "Paused"
            DownloadTextParser.State.QUEUED -> parts += "Queued"
            DownloadTextParser.State.FAILED -> parts += "Failed"
            DownloadTextParser.State.CANCELLED ->
                parts += "Cancelled"
            DownloadTextParser.State.COMPLETE ->
                parts += "Complete"
            else -> Unit
        }
        dl.percent?.takeIf { dl.state !=
            DownloadTextParser.State.COMPLETE }
            ?.let { parts += "$it%" }
        if (dl.bytesDoneText != null &&
            dl.bytesTotalText != null
        ) {
            parts += "${dl.bytesDoneText} / " +
                dl.bytesTotalText
        }
        dl.speedText?.let { parts += it }
        dl.etaText?.let { parts += it }
        return parts.distinct().joinToString(" · ")
    }

    /**
     * Terminal card expiry (delivered/cancelled/failed):
     * stays for the user-set display time, then removes
     * itself — island only, shade untouched. Tombstone
     * stays so a repost/rescan cannot resurrect it; a new
     * non-terminal update for the key clears it.
     */
    private fun scheduleTerminalCardRemoval(
        key: String, pkg: String
    ) {
        val stamp = SystemClock.elapsedRealtime()
        terminalCards[key] = stamp
        if (terminalCards.size > 64) {
            val oldest = terminalCards
                .minByOrNull { it.value }?.key
            if (oldest != null && oldest != key) {
                terminalCards.remove(oldest)
            }
        }
        val holdMs = ProgressCompleteLogic.holdMs(
            Prefs.notificationAutoHideSeconds)
        DiagLog.log(
            DiagLog.NOTIF,
            "terminal card hold pkg=$pkg " +
                "holdMs=${holdMs ?: -1} " +
                "keyHash=${DiagLog.idHash(key)}")
        if (holdMs == null) return // until dismissed
        fun fire() {
            if (terminalCards[key] != stamp) return
            val card = IslandState.state.value.cards
                .firstOrNull { it.id == "notif_$key" } ?: return
            if (card.extra["terminal"] != "true") return
            if (IslandState.state.value.expanded) {
                handler.postDelayed({ fire() }, 1_000L)
                return
            }
            IslandState.removeCard("notif_$key")
            DiagLog.log(
                DiagLog.NOTIF,
                "terminal card removed pkg=$pkg " +
                    "keyHash=${DiagLog.idHash(key)}")
        }
        handler.postDelayed({ fire() }, holdMs)
    }

    private fun scheduleProgressCompleteRemoval(key: String, pkg: String) {
        val stamp = SystemClock.elapsedRealtime()
        completedProgress[key] = stamp
        // Bound tombstones if a removal event is ever missed.
        if (completedProgress.size > 64) {
            val oldest = completedProgress.minByOrNull { it.value }?.key
            if (oldest != null && oldest != key) {
                completedProgress.remove(oldest)
            }
        }
        val holdMs = ProgressCompleteLogic.holdMs(
            Prefs.notificationAutoHideSeconds
        )
        DiagLog.log(
            DiagLog.NOTIF,
            "progress complete hold pkg=$pkg holdMs=${holdMs ?: -1} " +
                "keyHash=${DiagLog.idHash(key)}"
        )
        if (holdMs == null) return
        fun fire() {
            // A newer completion/new run reused the key: its own
            // hold (or running state) owns the card now.
            if (completedProgress[key] != stamp) return
            val card = IslandState.state.value.cards
                .firstOrNull { it.id == "notif_$key" } ?: return
            if (card.type == CardType.PROGRESS &&
                card.percent < 100
            ) {
                return
            }
            if (IslandState.state.value.expanded) {
                // User is reading the stack: re-check shortly
                // instead of yanking the card mid-read.
                handler.postDelayed({ fire() }, 1_000L)
                return
            }
            IslandState.removeCard("notif_$key")
            DiagLog.log(
                DiagLog.NOTIF,
                "progress complete removed pkg=$pkg " +
                    "keyHash=${DiagLog.idHash(key)}"
            )
        }
        handler.postDelayed({ fire() }, holdMs)
    }

    private fun cancelAutoHide(cardId: String) {
        autoHideSequences.remove(cardId)
        if (autoHide.remove(cardId)?.let { handler.removeCallbacks(it) } != null) {
            DiagLog.log(DiagLog.NOTIF, "auto-hide cancelled ${DiagLog.idField(cardId)}")
        }
    }

    private fun scheduleAutoHide(cardId: String) {
        autoHide.remove(cardId)?.let { handler.removeCallbacks(it) }
        if (NotifDisplayLogic.isNever(Prefs.notificationAutoHideSeconds)) {
            // Until dismissed: no timer, swipe-dismiss only.
            autoHideSequences.remove(cardId)
            DiagLog.log(
                DiagLog.NOTIF,
                "auto-hide off (until dismissed) ${DiagLog.idField(cardId)}"
            )
            return
        }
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
                        card.isOngoing ||
                        card.extra["call"] == "true" -> {
                        // Status pill: timer must not remove it.
                        autoHide.remove(cardId)
                        DiagLog.log(DiagLog.NOTIF, "auto-hide no-op (status) ${DiagLog.idField(cardId)}")
                    }
                    !IslandState.state.value.expanded -> {
                        autoHide.remove(cardId)
                        DiagLog.log(DiagLog.NOTIF, "auto-hide fire ${DiagLog.idField(cardId)}")
                        // Seen memory: expiry must not resurrect.
                        writeSeenFromCard(card, "expired")
                        // Notification store ONLY; status pill resurfaces.
                        IslandState.expireNotification(cardId)
                    }
                    else -> {
                        // Expanded hold cap (FIX426-A §5.5): a fresh
                        // card may be read, not become furniture.
                        // The replying card is exempt while replying.
                        val firstShown = card.extra["firstShownElapsedMs"]
                            ?.toLongOrNull() ?: 0L
                        val heldMs = SystemClock.elapsedRealtime() -
                            firstShown
                        if (firstShown > 0 &&
                            heldMs > FreshnessLogic.EXPANDED_HOLD_CAP_MS &&
                            IslandState.state.value.replyCardId != cardId
                        ) {
                            autoHide.remove(cardId)
                            writeSeenFromCard(card, "expired_hold_cap")
                            DiagLog.log(
                                DiagLog.NOTIF,
                                "auto-hide hold-cap expire " +
                                    DiagLog.idField(cardId)
                            )
                            IslandState.expireNotification(cardId)
                        } else {
                            scheduleAutoHide(cardId)
                        }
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

    /**
     * Capture every action (FIX425 + FIX426-A §4.4): null/empty
     * titles survive (icon-only), WearableExtender actions merged
     * (reply may live only there), RemoteInput shape recorded.
     * Null-PendingIntent actions dropped with shape-only log —
     * never the raw label.
     */
    private fun extractActions(
        n: Notification, pkg: String = ""
    ): List<CardAction> {
        val list = mutableListOf<CardAction>()
        lastWearableRemoteCount = 0
        try {
            n.actions?.forEachIndexed { i, action ->
                try {
                    val titleNull = action.title == null
                    val label = action.title?.toString() ?: ""
                    val semantic = try {
                        action.semanticAction
                    } catch (e: Exception) { 0 }
                    val pi = action.actionIntent ?: run {
                        DiagLog.log(
                            DiagLog.NOTIF,
                            "extractAction[$i] dropped null pendingIntent " +
                                "kind=${ActionMatch.classify(label, semantic)} " +
                                "titleNull=$titleNull"
                        )
                        return@forEachIndexed
                    }
                    val remote = action.remoteInputs?.firstOrNull()
                    var iconRes = 0
                    var hasIcon = false
                    var iconName = ""
                    try {
                        val icon = action.getIcon()
                        if (icon != null) {
                            hasIcon = true
                            if (icon.type ==
                                android.graphics.drawable.Icon.TYPE_RESOURCE
                            ) {
                                iconRes = icon.resId
                                val resPkg = icon.resPackage ?: pkg
                                iconName = try {
                                    packageManager
                                        .getResourcesForApplication(resPkg)
                                        .getResourceEntryName(iconRes)
                                } catch (e: Exception) { "" }
                            }
                        }
                    } catch (e: Exception) { /* icon optional */ }
                    list.add(
                        CardAction(
                            id = "action_$i",
                            label = label,
                            pendingIntent = pi,
                            remoteInputKey = remote?.resultKey,
                            remoteInputLabel = remote?.label?.toString(),
                            semanticAction = semantic,
                            iconRes = iconRes,
                            hasIcon = hasIcon,
                            iconName = iconName,
                            sourcePkg = pkg,
                            titleNull = titleNull,
                            remoteInputAllowFreeForm =
                                remote?.allowFreeFormInput ?: true,
                            remoteInputChoices = remote?.choices
                                ?.map { it.toString().take(40) }
                                ?.take(4) ?: emptyList()
                        )
                    )
                } catch (e: Exception) {
                    DiagLog.log(
                        DiagLog.NOTIF,
                        "extractAction[$i] failed ${e.javaClass.simpleName}"
                    )
                }
            }
            // WearableExtender scan: merge every wearable action
            // (reply may live only there); duplicates of the normal
            // actions are removed by purpose below, NOT by exact
            // (semantic, label, remoteInputKey) — WhatsApp's
            // wearable copies carry semantic tags the normal copies
            // lack, so the exact triple never matched and the card
            // showed two "Mark as read" buttons.
            try {
                val wearable = androidx.core.app.NotificationCompat
                    .WearableExtender(n).actions
                wearable.forEachIndexed { i, action ->
                    val label = action.title?.toString() ?: ""
                    val remote = action.remoteInputs?.firstOrNull()
                    val pi = action.actionIntent ?: return@forEachIndexed
                    if (remote != null) lastWearableRemoteCount++
                    list.add(
                        CardAction(
                            id = "wearable_$i",
                            label = label,
                            pendingIntent = pi,
                            remoteInputKey = remote?.resultKey,
                            remoteInputLabel = remote?.label?.toString(),
                            semanticAction = action.semanticAction,
                            hasIcon = action.icon != null,
                            sourcePkg = pkg,
                            titleNull = action.title == null,
                            remoteInputAllowFreeForm =
                                remote?.allowFreeFormInput ?: true,
                            remoteInputChoices = remote?.choices
                                ?.map { it.toString().take(40) }
                                ?.take(4) ?: emptyList(),
                            fromWearable = true
                        )
                    )
                }
            } catch (e: Exception) {
                DiagLog.log(
                    DiagLog.NOTIF,
                    "wearable scan failed ${e.javaClass.simpleName}"
                )
            }
        } catch (e: Exception) {
            DiagLog.log(DiagLog.NOTIF, "extractActions failed ${e.javaClass.simpleName}")
        }
        // Purpose dedupe over normal + wearable copies (also
        // collapses duplicates inside n.actions itself). Keeps
        // the working reply RemoteInput and every distinct
        // action; shape-only log, never labels.
        val deduped = NotificationActionDedupe.dedupe(list) { _, a ->
            NotificationActionDedupe.Input(
                label = a.label,
                semanticAction = a.semanticAction,
                iconName = a.iconName,
                hasRemoteInput = a.remoteInputKey != null,
                remoteInputKey = a.remoteInputKey,
                allowFreeForm = a.remoteInputAllowFreeForm,
                choiceCount = a.remoteInputChoices.size,
                hasPendingIntent = a.pendingIntent != null,
                fromWearable = a.fromWearable
            )
        }
        if (deduped.size < list.size) {
            DiagLog.log(
                DiagLog.NOTIF,
                "extractActions deduped dropped=" +
                    "${list.size - deduped.size} kept=${deduped.size}"
            )
        }
        return deduped
    }

    /** Maps turn-arrow large icon, as posted (primary visual). */
    /** ProgressStyle segments from raw extras (API 36 shape;
     *  readable on all versions, no dependency bump). Inner bundle
     *  keys length/color/id; any shape surprise degrades to empty. */
    private fun progressSegmentsOf(
        extras: android.os.Bundle
    ): List<LiveUpdateLogic.Segment> = try {
        extras.classLoader = classLoader
        val list = if (android.os.Build.VERSION.SDK_INT >= 33) {
            extras.getParcelableArrayList(
                "android.progressSegments",
                android.os.Bundle::class.java
            )
        } else {
            @Suppress("DEPRECATION")
            extras.getParcelableArrayList<android.os.Bundle>(
                "android.progressSegments"
            )
        }
        list?.mapNotNull { b ->
            val len = b.getInt("length", 0)
            if (len <= 0) null else LiveUpdateLogic.Segment(
                len, b.getInt("color", 0)
            )
        } ?: emptyList()
    } catch (e: Exception) { emptyList() }

    private fun progressPointsOf(
        extras: android.os.Bundle
    ): List<LiveUpdateLogic.Point> = try {
        extras.classLoader = classLoader
        val list = if (android.os.Build.VERSION.SDK_INT >= 33) {
            extras.getParcelableArrayList(
                "android.progressPoints",
                android.os.Bundle::class.java
            )
        } else {
            @Suppress("DEPRECATION")
            extras.getParcelableArrayList<android.os.Bundle>(
                "android.progressPoints"
            )
        }
        list?.map { b ->
            LiveUpdateLogic.Point(
                b.getInt("position", 0), b.getInt("color", 0)
            )
        } ?: emptyList()
    } catch (e: Exception) { emptyList() }

    /** ProgressStyle tracker icon, rasterised small (pill/card). */
    private fun trackerIconOf(extras: android.os.Bundle): Bitmap? =
        try {
            extras.classLoader = classLoader
            val icon = if (android.os.Build.VERSION.SDK_INT >= 33) {
                extras.getParcelable(
                    "android.progressTrackerIcon",
                    android.graphics.drawable.Icon::class.java
                )
            } else {
                @Suppress("DEPRECATION")
                extras.getParcelable<android.graphics.drawable.Icon>(
                    "android.progressTrackerIcon"
                )
            }
            icon?.loadDrawable(this)?.let { drawable ->
                val bmp = Bitmap.createBitmap(
                    96, 96, Bitmap.Config.ARGB_8888
                )
                val canvas = Canvas(bmp)
                drawable.setBounds(0, 0, 96, 96)
                drawable.draw(canvas)
                bmp
            }
        } catch (e: Exception) { null }

    private fun loadLargeIcon(
        sbn: StatusBarNotification, n: Notification
    ): Bitmap? {
        try {
            val drawable = n.getLargeIcon()?.loadDrawable(this)
            if (drawable != null) {
                val w = drawable.intrinsicWidth.coerceIn(1, 512)
                val h = drawable.intrinsicHeight.coerceIn(1, 512)
                val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                val canvas = Canvas(bmp)
                drawable.setBounds(0, 0, w, h)
                drawable.draw(canvas)
                return bmp
            }
        } catch (e: Exception) { /* fall through */ }
        return try {
            @Suppress("DEPRECATION")
            n.extras.getParcelable<Bitmap>(Notification.EXTRA_LARGE_ICON)
        } catch (e: Exception) { null }
    }

    /**
     * Older Maps RemoteViews form (FIX425-NAV-DETECT §4.4): extras
     * blank, fields in the custom layout. Inflate a copy with the
     * posting package context and read TextViews by resource entry
     * name (title/text/header_text). Guarded; failure = RAW card.
     */
    private fun remoteViewsFields(
        sbn: StatusBarNotification, n: Notification
    ): Triple<String, String, String>? {
        val views = n.bigContentView ?: n.contentView ?: return null
        return try {
            val pkgCtx = createPackageContext(
                sbn.packageName, android.content.Context.CONTEXT_IGNORE_SECURITY
            )
            val parent = android.widget.FrameLayout(pkgCtx)
            val root = views.apply(pkgCtx, parent)
            val found = mutableMapOf<String, String>()
            fun walk(view: android.view.View, depth: Int) {
                if (depth > 10) return
                if (view is android.widget.TextView) {
                    val entry = try {
                        if (view.id != android.view.View.NO_ID) {
                            pkgCtx.resources.getResourceEntryName(view.id)
                        } else ""
                    } catch (e: Exception) { "" }
                    val value = view.text?.toString()?.trim() ?: ""
                    if (entry.isNotBlank() && value.isNotBlank()) {
                        found[entry] = value
                    }
                }
                if (view is android.view.ViewGroup) {
                    for (i in 0 until view.childCount) {
                        walk(view.getChildAt(i), depth + 1)
                    }
                }
            }
            walk(root, 0)
            val title = found["title"] ?: ""
            val text = found["text"] ?: ""
            val header = found["header_text"] ?: ""
            if (title.isBlank() && text.isBlank() && header.isBlank()) {
                null
            } else Triple(title, text, header)
        } catch (e: Exception) {
            DiagLog.log(
                DiagLog.NOTIF,
                "navDiag remoteviews FAILED ${e.javaClass.simpleName}"
            )
            null
        }
    }

    /**
     * navDiag (FIX425-NAV-DETECT §7): structure only — lengths,
     * hashes, enums, buckets; never instruction/road/destination
     * text or the raw key. Throttled: first sight, signature
     * change, or 60s heartbeat; identical reposts counted.
     */

    /** MessagingStyle / text-lines bodies for redaction + OTP
     *  detection only. Never logged. Capped, latest kept. */
    private fun extractMessageTexts(
        extras: android.os.Bundle
    ): List<String> {
        val out = mutableListOf<String>()
        try {
            // Latest lines only, each capped (v446 P1-1);
            // final takeLast(8) below is unchanged.
            extras.getCharSequenceArray(
                Notification.EXTRA_TEXT_LINES
            )?.takeLast(16)?.forEach {
                out += NotificationTextCaps.cap(
                    it, NotificationTextCaps.MESSAGE
                )
            }
        } catch (e: Exception) { /* shape surprise */ }
        try {
            extras.classLoader = classLoader
            @Suppress("DEPRECATION")
            val bundles = extras.getParcelableArray("android.messages")
            bundles?.filterIsInstance<android.os.Bundle>()
                ?.takeLast(5)?.forEach { bundle ->
                    bundle.getCharSequence("text")?.let {
                        out += NotificationTextCaps.cap(
                            it, NotificationTextCaps.MESSAGE
                        )
                    }
                }
        } catch (t: Throwable) { /* shape surprise */ }
        try {
            extras.getCharSequence(
                Notification.EXTRA_SUMMARY_TEXT
            )?.let {
                out += NotificationTextCaps.cap(
                    it, NotificationTextCaps.MESSAGE
                )
            }
            extras.getCharSequence(
                Notification.EXTRA_INFO_TEXT
            )?.let {
                out += NotificationTextCaps.cap(
                    it, NotificationTextCaps.MESSAGE
                )
            }
        } catch (e: Exception) { /* shape surprise */ }
        return out.filter { it.isNotBlank() }.takeLast(8)
    }

    /**
     * v4.2.27 Shizuku route: one-shot async dumpsys --noredact
     * (shell uid) for a redacted OTP arrival only — never polling.
     * The dump is parsed in memory for this package only and
     * discarded; neither dump nor code is logged or stored.
     * Failure leaves the clean fallback card untouched.
     */
    private fun startShizukuOtpUpgrade(
        card: CardData, pkg: String, anchorPostTimeMs: Long
    ) {
        if (!Regex("""[A-Za-z0-9_.]+""").matches(pkg)) return
        val appContext = applicationContext
        Thread {
            var result = "failed"
            var digits = 0
            var dumpLen = 0
            var recordCount = 0
            try {
                // Grep in-shell so the 32k shell-output cap cannot
                // truncate away the matching record.
                val command = "dumpsys notification --noredact " +
                    "2>/dev/null | grep -F -A 160 -B 2 'pkg=$pkg'"
                val dump = ShizukuHelper.exec(
                    appContext, command, 6_000
                )
                dumpLen = dump?.length ?: 0
                if (dump.isNullOrBlank()) {
                    result = "no_dump"
                } else {
                    recordCount =
                        DumpsysOtpLogic.recordsFor(dump, pkg).size
                    // Stamp window -15s..+10s around the
                    // redacted arrival: no stale-code upgrades.
                    val otp = DumpsysOtpLogic.findOtp(
                        dump, pkg, anchorPostTimeMs
                    )
                    if (otp == null) {
                        result = "no_code"
                    } else if (GlimpseHub
                            .shouldSwallowDuplicate(otp.code)
                    ) {
                        result = "deduped"
                    } else {
                        digits = otp.code.length
                        handler.post {
                            val current = IslandState.state.value
                                .cards.firstOrNull { it.id == card.id }
                                // Still in invisible hold: publish
                                // real directly, fallback never
                                // renders (v4.2.41).
                                ?: card.takeIf {
                                    GlimpseHub
                                        .pendingFallbackCardId ==
                                        card.id
                                }
                            if (current != null &&
                                current.extra["redacted"] == "true"
                            ) {
                                val expandedMode =
                                    Prefs.otpMode != "Compact"
                                val upgraded = current.copy(
                                    subtitle = "",
                                    extra = current.extra + mapOf(
                                        "redacted" to "false",
                                        "source" to "shizuku",
                                        "undo" to "false"
                                    ),
                                    updatedAt =
                                        System.currentTimeMillis()
                                )
                                IslandState.upsertCard(
                                    upgraded, stealIfNew = false
                                )
                                GlimpseHub.onOtpPublished(
                                    appContext, upgraded,
                                    otp.code, expandedMode
                                )
                                IslandState.bringToTopId(card.id)
                                val callCurrent = IslandState.state
                                    .value.cards.any {
                                        it.extra["call"] == "true" &&
                                            it.id != card.id
                                    }
                                if (expandedMode && !callCurrent) {
                                    IslandState.setExpanded(true)
                                }
                                OverlayController
                                    .refreshVisibility()
                            }
                        }
                        result = "upgraded"
                    }
                }
            } catch (t: Throwable) {
                result = "failed"
            }
            DiagLog.log(
                DiagLog.NOTIF,
                "otpDiag v=4 route=shizuku " +
                    "result=$result digits=$digits " +
                    "dumpLen=$dumpLen records=$recordCount " +
                    "smsPrimary=${Prefs.smsOtpEnabled}"
            )
        }.start()
    }

    /**
     * v4.2.27 nav sweep: while a navigation notification exists,
     * cheap-check every 15s that its pill card exists (nav may
     * have started before an island/listener restart, or the
     * card may have been pruned while Maps stopped reposting in
     * PiP). Session-hide suppression still wins inside publish,
     * so a user-dismissed nav pill is never resurrected by this.
     * Stops itself when no nav notification remains.
     */
    private fun startNavSweep() {
        if (navSweepScheduled) return
        navSweepScheduled = true
        handler.postDelayed(navSweepRunnable, NAV_SWEEP_MS)
    }

    /** Pull the sweep forward (listener connect, a11y Maps
     *  window transition): run now instead of at cadence. */
    fun pullNavSweepForward() {
        if (instance !== this) return
        handler.removeCallbacks(navSweepRunnable)
        navSweepScheduled = true
        handler.post(navSweepRunnable)
    }

    private val navSweepRunnable: Runnable = Runnable {
        runNavSweep()
    }

    /**
     * v4.2.30 nav sweep, main-thread handler (the raw Thread
     * is gone: process()/IslandState are main-thread state).
     * While a nav notification exists, cheap-check that its
     * card exists; while Maps is in PiP, ensure the synthetic
     * presence card. Idle heartbeat diag throttled to 5min.
     * Every failure logs and re-arms — the sweep never dies
     * silently. Retop only on first appearance / manoeuvre
     * change, never periodic pill steal. Republish is
     * key-scoped with per-item try/catch.
     */
    private fun runNavSweep() {
        var nextDelayMs = NAV_SWEEP_MS
        try {
            val active = try {
                activeNotifications?.toList() ?: emptyList()
            } catch (e: Exception) { emptyList() }
            val navSbns = active.filter {
                (it.packageName in NavParseLogic.KNOWN_NAV_PKGS ||
                    it.notification.category ==
                    Notification.CATEGORY_NAVIGATION) &&
                    it.notification.flags and
                    Notification.FLAG_GROUP_SUMMARY == 0
            }
            if (MapsPipHub.window == MapsPipHub.MapsWindow.PIP) {
                MapsPipHub.ensureSynthetic(this, "sweep")
            }
            val realNavCard = IslandState.state.value.cards
                .firstOrNull {
                    it.type == CardType.NAVIGATION &&
                        it.id != MapsPipHub.SYNTHETIC_ID &&
                        !it.isPreview
                }
            if (navSbns.isEmpty()) {
                nextDelayMs = 60_000L
                // Stale real card cleanup: no nav notification
                // + Maps absent for the 5s grace = trip over.
                if (realNavCard != null &&
                    MapsPipHub.window ==
                    MapsPipHub.MapsWindow.ABSENT
                ) {
                    val now = SystemClock.elapsedRealtime()
                    if (navStaleSinceMs == 0L) {
                        navStaleSinceMs = now
                        nextDelayMs = 5_000L
                    } else if (now - navStaleSinceMs >= 5_000L) {
                        navStaleSinceMs = 0L
                        IslandState.removeCardNow(realNavCard.id)
                        OverlayController.refreshVisibility()
                        DiagLog.log(
                            DiagLog.NOTIF,
                            "navDiag sweep " +
                                "decision=stale_card_removed"
                        )
                    } else {
                        nextDelayMs = 5_000L
                    }
                } else {
                    navStaleSinceMs = 0L
                }
                val now = SystemClock.elapsedRealtime()
                if (now - sweepIdleLogMs >= 300_000L) {
                    sweepIdleLogMs = now
                    DiagLog.log(
                        DiagLog.NOTIF,
                        "navDiag sweepIdle maps=" +
                            MapsPipHub.window.name.lowercase() +
                            " hasNavCard=${realNavCard != null} " +
                            "pipCard=" +
                            MapsPipHub.syntheticShowing() +
                            " integration=" +
                            Prefs.integrationEnabled("navigation")
                    )
                }
            } else {
                navStaleSinceMs = 0L
                if (realNavCard != null) {
                    // Retop only first / manoeuvre change.
                    val sig = realNavCard.id + "|" +
                        (realNavCard.extra["maneuver"] ?: "")
                    val st = IslandState.state.value
                    if (sig != lastNavRetopSig) {
                        lastNavRetopSig = sig
                        val callCurrent = st.cards.any {
                            it.extra["call"] == "true"
                        }
                        if (st.currentCardId != realNavCard.id &&
                            !st.expanded && !callCurrent
                        ) {
                            IslandState.bringToTopId(realNavCard.id)
                            OverlayController.refreshVisibility()
                            DiagLog.log(
                                DiagLog.NOTIF,
                                "navDiag sweep decision=retop"
                            )
                        }
                    }
                } else {
                    // Key-scoped republish: only nav keys with
                    // no card, each isolated.
                    val missing = navSbns.filter { sbn ->
                        IslandState.state.value.cards.none {
                            it.id == "notif_${sbn.key}"
                        }
                    }
                    if (missing.isNotEmpty()) {
                        DiagLog.log(
                            DiagLog.NOTIF,
                            "navDiag sweep decision=" +
                                "sweep_republish " +
                                "keys=${missing.size}"
                        )
                        missing.forEach { sbn ->
                            try {
                                process(
                                    sbn, isNew = false,
                                    FreshnessLogic.Source.RESCAN
                                )
                            } catch (t: Throwable) {
                                DiagLog.log(
                                    DiagLog.NOTIF,
                                    "navDiag sweep FAILED " +
                                        "keyHash=" +
                                        DiagLog.idHash(sbn.key) +
                                        " " +
                                        t.javaClass.simpleName
                                )
                            }
                        }
                        OverlayController.refreshVisibility()
                    }
                }
            }
        } catch (t: Throwable) {
            DiagLog.log(
                DiagLog.NOTIF,
                "navDiag sweep FAILED ${t.javaClass.simpleName}"
            )
        } finally {
            // Always re-arm (unless disconnected meanwhile).
            if (navSweepScheduled) {
                handler.removeCallbacks(navSweepRunnable)
                handler.postDelayed(navSweepRunnable, nextDelayMs)
            }
        }
    }

    private fun logNavDiag(
        sbn: StatusBarNotification, n: Notification,
        state: NavParseLogic.NavState,
        candidate: NavParseLogic.Candidate, decision: String,
        largeIcon: Bitmap?, remoteViews: Boolean, isNew: Boolean,
        force: Boolean = false
    ) {
        val extras = n.extras
        val sig = listOf(
            decision, state.quality.name, state.maneuver.name,
            state.phase.name, candidate.name
        ).joinToString("|")
        val now = System.currentTimeMillis()
        val reposts = (navDiagReposts[sbn.key] ?: 0) + 1
        navDiagReposts[sbn.key] = reposts
        if (!force && navDiagSig[sbn.key] == sig &&
            now - (navDiagAt[sbn.key] ?: 0L) < 60_000L
        ) return
        navDiagSig[sbn.key] = sig
        navDiagAt[sbn.key] = now
        navDiagReposts[sbn.key] = 0
        val ranking = Ranking()
        val rankingFound = try {
            currentRanking.getRanking(sbn.key, ranking)
        } catch (e: Exception) { false }
        val imp = NotificationGate.importance(
            rankingFound = rankingFound,
            rankingImportance = ranking.importance,
            channelImportance = try {
                ranking.channel?.importance
            } catch (e: Exception) { null }
        )
        fun len(key: String): Int =
            extras.getCharSequence(key)?.length ?: 0
        val fields = buildString {
            append(if (len(Notification.EXTRA_TITLE) > 0) "T" else "-")
            append(if (len(Notification.EXTRA_TEXT) > 0) "t" else "-")
            append(if (len(Notification.EXTRA_SUB_TEXT) > 0) "S" else "-")
            append(if (len(Notification.EXTRA_BIG_TEXT) > 0) "B" else "-")
        }
        val actionKinds = (n.actions?.map {
            ActionMatch.classify(
                it.title?.toString() ?: "",
                try { it.semanticAction } catch (e: Exception) { 0 }
            ).name
        } ?: emptyList()).joinToString(",")
        val progressMax = extras.getInt(Notification.EXTRA_PROGRESS_MAX, 0)
        DiagLog.log(
            DiagLog.NOTIF,
            "navDiag pkg=${sbn.packageName} " +
                "keyHash=${DiagLog.idHash(sbn.key)} id=${sbn.id} " +
                "new=$isNew ongoing=${sbn.isOngoing} " +
                "clearable=${sbn.isClearable} " +
                "summary=${n.flags and Notification.FLAG_GROUP_SUMMARY != 0} " +
                "category=${n.category ?: "empty"} channelHash=${DiagLog.idHash(n.channelId)} " +
                "importance=${imp.value} impSrc=${imp.source} " +
                "integration=${Prefs.integrationEnabled("navigation")} " +
                "candidate=$candidate " +
                "titleLen=${len(Notification.EXTRA_TITLE)} " +
                "textLen=${len(Notification.EXTRA_TEXT)} " +
                "subLen=${len(Notification.EXTRA_SUB_TEXT)} " +
                "bigLen=${len(Notification.EXTRA_BIG_TEXT)} " +
                "fields=$fields distField=${state.distanceField} " +
                "etaField=${state.etaField} " +
                "parse=${if (remoteViews) "remoteviews" else state.quality.name.lowercase()} " +
                "maneuver=${state.maneuver} phase=${state.phase} " +
                "distBucket=${NavParseLogic.distBucket(state.distanceToTurnM)} " +
                "hasEta=${state.etaText.isNotBlank()} " +
                "hasRemain=${state.remainingDistanceText.isNotBlank()} " +
                "largeIcon=${largeIcon?.let { "${it.width}x${it.height}" } ?: "absent"} " +
                "template=${extras.getString("android.template") ?: "none"} " +
                "actions=[$actionKinds] " +
                "contentIntent=${n.contentIntent != null} " +
                "chronometer=${extras.getBoolean("android.showChronometer", false)} " +
                "progress=${if (progressMax > 0) "${extras.getInt(Notification.EXTRA_PROGRESS, 0)}/$progressMax" else "none"} " +
                "promoted=${n.flags and 0x40000 != 0} " +
                "hasSct=${(extras.getCharSequence("android.shortCriticalText")?.length ?: 0) > 0} " +
                "sctLen=${extras.getCharSequence("android.shortCriticalText")?.length ?: 0} " +
                "segments=${progressSegmentsOf(extras).size} " +
                "flags=${Integer.toHexString(n.flags)} " +
                "postDeltaMs=${now - sbn.postTime} " +
                "decision=$decision reposts=$reposts"
        )
    }

    private fun loadIcon(sbn: StatusBarNotification): Bitmap? {
        synchronized(iconCache) {
            iconCache[sbn.packageName]?.let { return it }
        }
        val bmp = try {
            val drawable = packageManager.getApplicationIcon(sbn.packageName)
            val rendered =
                Bitmap.createBitmap(144, 144, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(rendered)
            drawable.setBounds(0, 0, 144, 144)
            drawable.draw(canvas)
            rendered
        } catch (e: Exception) { null } ?: return null
        synchronized(iconCache) {
            iconCache[sbn.packageName] = bmp
            while (iconCache.size > 48) {
                iconCache.remove(iconCache.keys.first())
            }
        }
        return bmp
    }

    private fun appAccent(pkg: String, icon: Bitmap? = null): Color {
        if (icon != null) synchronized(accentCache) {
            accentCache[pkg]?.let { return it }
        }
        val computed = when {
            pkg.contains("whatsapp") -> Color(0xFF25D366)
            pkg.contains("telegram") -> Color(0xFF2AABEE)
            pkg.contains("instagram") -> Color(0xFFE1306C)
            pkg.contains("messenger") -> Color(0xFF0084FF)
            pkg.contains("dialer") || pkg == "com.android.phone" ->
                Color(0xFF34C759)
            pkg.contains("messaging") || pkg.contains("messages") ->
                Color(0xFF1A73E8)
            pkg.contains("gmail") || pkg.contains("mail") ->
                Color(0xFFEA4335)
            pkg == "com.twitter.android" -> Color(0xFFFFFFFF)
            pkg.contains("snapchat") -> Color(0xFFFFFC00)
            pkg.contains("signal") -> Color(0xFF3A76F0)
            else -> derivedAccent(icon) ?: Color(0xFF3B82F6)
        }
        if (icon != null) synchronized(accentCache) {
            accentCache[pkg] = computed
            while (accentCache.size > 48) {
                accentCache.remove(accentCache.keys.first())
            }
        }
        return computed
    }

    /** Dominant saturated colour from the app icon (12x12 sample,
     *  saturation/lightness clamped) — kills default-blue. */
    private fun derivedAccent(icon: Bitmap?): Color? {
        icon ?: return null
        return try {
            val small = Bitmap.createScaledBitmap(icon, 12, 12, true)
            var best: Int? = null
            var bestScore = 0f
            val hsv = FloatArray(3)
            for (y in 0 until 12) for (x in 0 until 12) {
                val px = small.getPixel(x, y)
                if (android.graphics.Color.alpha(px) < 200) continue
                android.graphics.Color.colorToHSV(px, hsv)
                val score = hsv[1] * (1f - kotlin.math.abs(hsv[2] - 0.55f))
                if (hsv[1] >= 0.35f && score > bestScore) {
                    bestScore = score
                    best = px
                }
            }
            best?.let { px ->
                android.graphics.Color.colorToHSV(px, hsv)
                hsv[1] = hsv[1].coerceAtLeast(0.35f)
                hsv[2] = hsv[2].coerceIn(0.45f, 0.65f)
                Color(android.graphics.Color.HSVToColor(hsv))
            }
        } catch (e: Exception) { null }
    }

    /** Voice gate lives in VoiceRecLogic (pure, tested):
     *  known Google/ColorOS voice packages, screen excluded,
     *  no bare "recording"/"recorder" generic signals. */
    private fun isRecorder(pkg: String, title: String, text: String, actions: List<CardAction>): Boolean =
        VoiceRecLogic.isVoiceRecorder(
            pkg, title, text, actions.map { it.label }
        )

    private fun isClock(pkg: String): Boolean =
        ClockClassifyLogic.isClockPackage(pkg)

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

    private fun isSports(title: String, text: String, big: String): Boolean =
        SportsClassifyLogic.isSports(title, text, big)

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
        private const val NAV_SWEEP_MS = 15_000L
        @Volatile var instance: GravlNotificationListenerService? = null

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

        /** A11y connect / Maps transition pull-forward. */
        fun pullNavSweep() {
            try {
                instance?.pullNavSweepForward()
            } catch (e: Exception) { /* listener not bound */ }
        }

        fun cancelNotification(key: String) {
            try { instance?.cancelNotification(key) } catch (e: Exception) { /* ignore */ }
        }

        private fun recordFromCard(
            card: CardData, key: String, fingerprint: String,
            kind: SuppressionKind,
            mode: SwipeDismissLogic.DismissMode
        ): SuppressionRecord = SuppressionRecord(
            key = key,
            pkg = card.packageName,
            typeKey = card.type.key,
            fingerprint = fingerprint,
            mode = mode,
            dismissedAtWallMs = System.currentTimeMillis(),
            postTimeMs = card.extra["postTime"]?.toLongOrNull() ?: 0L,
            transient = card.extra["ongoing"] != "true" && !card.isOngoing,
            kind = kind,
            channelId = card.extra["channelId"] ?: "",
            category = card.extra["category"] ?: "",
            notifId = card.extra["notifId"]?.toIntOrNull() ?: 0,
            tagHash = card.extra["tagHash"] ?: "",
            whenMs = card.extra["whenMs"]?.toLongOrNull()
                ?: card.extra["when"]?.toLongOrNull() ?: 0L,
            showChronometer = card.extra["showChronometer"] == "true",
            latestMsgTs = card.extra["latestMsgTs"]?.toLongOrNull() ?: 0L,
            msgCount = card.extra["msgCount"]?.toIntOrNull() ?: 0,
            stateSig = card.extra["liveState"] ?: when (card.type) {
                CardType.PROGRESS -> when {
                    card.extra["failed"] == "true" -> "failed"
                    (card.percent ?: -1) >= 100 -> "complete"
                    else -> "running"
                }
                CardType.VOICE -> when {
                    card.extra["saved"] == "true" -> "saved"
                    card.title == "Paused" -> "paused"
                    else -> "recording"
                }
                CardType.SPORTS -> card.extra["status"] ?: "LIVE"
                else -> ""
            }
        )

        private fun fingerprintOf(card: CardData): String =
            card.extra["fp"] ?: if (
                card.extra["ongoing"] == "true" || card.isOngoing
            ) {
                NotificationFingerprint.genericOngoing(
                    card.packageName, card.title, card.subtitle, card.body, ""
                )
            } else {
                NotificationFingerprint.stableGeneric(
                    card.packageName, card.title,
                    card.body.ifBlank { card.subtitle }, "",
                    card.extra["latestMsgTs"]?.toLongOrNull() ?: 0L
                )
            }

        /**
         * Live ✕ commit (FIX424-LIVE-DISMISS §4): persist the
         * session-hide FIRST, remove twins, NEVER cancel the
         * notification or stop the activity.
         */
        fun liveHideNotification(card: CardData) {
            val key = card.extra["sbnKey"] ?: return
            val record = recordFromCard(
                card, key, fingerprintOf(card),
                SuppressionKind.SESSION_HIDE,
                SwipeDismissLogic.DismissMode.HIDE
            )
            SuppressionStore.add(record)
            instance?.cancelAutoHide(card.id)
            IslandState.removeCardsMatchingSession(
                SessionHideLogic.SessionIdentity(
                    key = key, pkg = card.packageName,
                    notifId = record.notifId, tagHash = record.tagHash,
                    channelId = record.channelId,
                    category = record.category,
                    typeKey = card.type.key
                ),
                excludeId = card.id
            )
            DiagLog.log(
                DiagLog.NOTIF,
                "liveHide commit type=${card.type.key} " +
                    "keyHash=${DiagLog.idHash(key)} kind=SESSION_HIDE"
            )
            DiagLog.log(
                DiagLog.NOTIF,
                "session-hide record keyHash=${DiagLog.idHash(key)} " +
                    "pkg=${card.packageName} type=${card.type.key}"
            )
        }

        /**
         * Direct swipe commit (clearable notifications): live
         * lookup FIRST decides the kind from live isClearable
         * (FIX424-NOTIF-HIDE §4.1). Clearable: fingerprint record
         * + cancel from shade. Non-clearable/call/live type:
         * session-hide, never cancel. Cancel failure upgrades
         * the record to session-hide so reposts stay gone.
         */
        fun dismissNotification(
            card: CardData,
            mode: SwipeDismissLogic.DismissMode,
            direction: String = "right",
            fling: Boolean = false
        ): DismissResult {
            val key = card.extra["sbnKey"]
                ?: return DismissResult.HIDDEN_NOT_FOUND
            val fingerprint = fingerprintOf(card)
            val isCall = card.extra["call"] == "true"
            val svc = instance
            val sbn = try {
                svc?.activeNotifications?.firstOrNull { it.key == key }
            } catch (e: Exception) { null }
            // QA v4.2.4: terminal progress/voice/sports direct
            // swipe is a normal notification dismiss (island +
            // shade), not a session-hide.
            val terminal = CardGestureLogic.isTerminalState(
                card.type.key, card.percent,
                card.extra["failed"] == "true",
                card.extra["saved"] == "true",
                card.extra["status"] ?: ""
            ) && !card.isOngoing
            val liveType = card.type.key in CardGestureLogic.LIVE_TYPES &&
                !terminal
            val kind = if (liveType) {
                SuppressionKind.SESSION_HIDE
            } else {
                SessionHideLogic.dismissKind(
                    isCall = isCall,
                    liveClearable = sbn?.isClearable,
                    listenerDead = svc == null,
                    extraClearable = card.extra["clearable"]
                        ?.toBooleanStrictOrNull()
                )
            }
            SuppressionStore.add(
                recordFromCard(card, key, fingerprint, kind, mode)
            )
            val result = when {
                isCall -> DismissResult.HIDDEN_CALL
                kind == SuppressionKind.SESSION_HIDE ->
                    DismissResult.HIDDEN_NOT_CLEARABLE
                svc == null -> DismissResult.HIDDEN_LISTENER_DEAD
                sbn == null -> DismissResult.HIDDEN_NOT_FOUND
                !sbn.isClearable -> DismissResult.HIDDEN_NOT_CLEARABLE
                else -> try {
                    svc.cancelAutoHide(card.id)
                    svc.cancelNotification(key)
                    DismissResult.CANCELLED
                } catch (e: Exception) {
                    // Upgrade: reposts must stay hidden.
                    SuppressionStore.add(
                        recordFromCard(
                            card, key, fingerprint,
                            SuppressionKind.SESSION_HIDE,
                            SwipeDismissLogic.DismissMode.HIDE
                        )
                    )
                    DismissResult.HIDDEN_LISTENER_DEAD
                }
            }
            if (result != DismissResult.CANCELLED) {
                svc?.cancelAutoHide(card.id)
            }
            DiagLog.log(
                DiagLog.NOTIF,
                "swipeDismiss commit card=${DiagLog.idHash(card.id)} " +
                    "type=${card.type.key} mode=$mode kind=$kind " +
                    "result=$result liveClearable=${sbn?.isClearable} " +
                    "liveOngoing=${sbn?.isOngoing} " +
                    "category=${card.extra["category"]} " +
                    "fp=${fingerprint.take(12)} dir=$direction fling=$fling"
            )
            return result
        }
    }
}

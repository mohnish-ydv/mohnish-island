package com.mohnish.island

import android.os.Handler
import android.os.Looper
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update

enum class CapsulePhase { HIDDEN, APPEARING, VISIBLE, DISAPPEARING }

/**
 * v4.2.0 structural split (BUG-ROOT-CAUSE.md §A): status activities and
 * transient notifications are separate stores merged at render.
 * Notification arrival/removal/auto-hide code cannot touch the status
 * store — the display-time timer only ever calls [IslandState.expireNotification],
 * which operates on [notificationActivities] alone. When a notification
 * expires or is removed, current falls back to the highest-priority
 * status activity (charging resurfaces).
 */
data class IslandUiState(
    val statusActivities: Map<String, CardData> = emptyMap(),
    val notificationActivities: Map<String, CardData> = emptyMap(),
    val currentCardId: String? = null,
    val expanded: Boolean = false,
    val sheet: CardType? = null,
    val capsule: CapsuleData? = null,
    val capsulePhase: CapsulePhase = CapsulePhase.HIDDEN,
    val masterEnabled: Boolean = true,
    val gateHidden: Boolean = false,
    val replyCardId: String? = null,
    val calibrationTick: Int = 0,
    /** One live-reveal at a time (FIX424-LIVE-DISMISS §3.5): card
     *  id + session identity. Hoisted here so slider/scroll/root can
     *  close it; tick resets the 4s timeout on touch. */
    val revealedCardKey: String? = null,
    val revealTouchTick: Int = 0,
    /** Message cards expanded to full text (v4.2.23 chevron). */
    val expandedMessageIds: Set<String> = emptySet(),
    /** Message cards with inline reply field open (v4.2.23). */
    val replyOpenIds: Set<String> = emptySet(),
    /** Notification cards with long-press actions revealed
     *  (v4.2.25): default card is clean, no visible buttons. */
    val actionsRevealedIds: Set<String> = emptySet(),
    /** Animation preset change tick (v4.2.26): overlay recomposes
     *  live when the preset changes in settings. */
    val animPresetTick: Int = 0,
    /** Pure black island (v4.2.42): reactive so the toggle
     *  flips the overlay instantly, no recompose luck. */
    val pureBlackIsland: Boolean = false,
    /** Alert colours change tick (v4.2.62): overlay/cards
     *  recompose live when a colour choice changes. */
    val alertColourTick: Int = 0,
    /** Four-finger glow summon start (elapsedRealtime), 0=off. */
    val glowSummonAtMs: Long = 0L,
    /** v4.2.57: card in story-strip preview + its frozen
     *  spec id + story start on the elapsedRealtime clock.
     *  One clock owns scene, deadline and collapse. */
    val previewStripCardId: String? = null,
    val previewStripSpecId: String? = null,
    val previewStripStartedAtElapsedMs: Long = 0L,
    /** Piku story phase (owner flow 2026-12-26): live
     *  host card id XOR quick capsule identity while the
     *  story strip plays. Clearing the live id is the
     *  shrink-to-collapsed-pill transition; the card
     *  itself stays (live alerts never auto-hide). Quick
     *  story clearing rides capsule expiry (story->gone).
     *  Both null = pet-off / no story, exact old island. */
    val pikuStoryCardId: String? = null,
    val pikuStoryCapsuleId: String? = null,
    val pikuStoryStartedAtElapsedMs: Long = 0L,
    /** Registry variant frozen at story start: a state
     *  update mid-story (pause toggle, percent tick)
     *  never swaps/restarts the playing clip. */
    val pikuStoryAlertId: String? = null
) {
    // v4.2.26 (opt Fix 5 stage 2): derived lists memoised per state
    // instance (state is immutable; each emission is a new copy).
    // Previously every access re-sorted + re-parsed card order,
    // several times per morph frame.
    /** Merged view, priority order (Prefs.cardOrder). */
    val cards: List<CardData> by lazy {
        (statusActivities.values + notificationActivities.values)
            .sortedBy { IslandState.priorityIndex(it) }
    }
    val currentCard: CardData? by lazy {
        cards.firstOrNull { it.id == currentCardId }
            ?: statusActivities.values.minByOrNull {
                IslandState.priorityIndex(it)
            }
            ?: cards.firstOrNull()
    }
    val currentType: CardType? get() = currentCard?.type
    /** Stack order: shown/tapped activity full on top, rest below. */
    val orderedCards: List<CardData> by lazy {
        val all = cards
        val cur = currentCard
        if (cur == null) all
        else listOf(cur) + all.filter { it.id != cur.id }
    }
    val hasActivity: Boolean
        get() = statusActivities.isNotEmpty() ||
            notificationActivities.isNotEmpty() || capsule != null || sheet != null
}

/**
 * Single source of truth. v4.1 reliability rules kept: previews immune to
 * source removeType; top/last removal while expanded collapses first;
 * current tracked by id; sheet dismissal atomic.
 * v4.2.0: dual-store separation, no status-arrival current-stealing
 * (Expressive keeps the charging pill when recording/stopwatch starts;
 * swipe swaps), state-change callback so window visibility is
 * state-driven, diagnostic logging on every mutation.
 */
object IslandState {
    private val _state = MutableStateFlow(IslandUiState())
    val state: StateFlow<IslandUiState> = _state
    private val handler = Handler(Looper.getMainLooper())
    private var pendingCapsule: CapsuleData? = null
    /** Newest live card id: expiry fallback lands here first. */
    @Volatile private var lastStatusArrivalId: String? = null
    private var capsuleGeneration: Int = 0
    private var capsuleRunnable: Runnable? = null
    private var lastGuardLogAtMs: Long = 0L
    private val pendingRemovals = mutableSetOf<String>()

    // ---- Test-preview story clock (settings demos only) ----
    // Real alerts never auto-expand (v4.2.62 owner order);
    // this scheduler only serves scheduleTestPreviewStory.
    private var previewGeneration = 0
    private var previewCardId: String? = null
    private var previewResets = 0
    private var previewRunnable: Runnable? = null
    /** True while a settings test-preview story is live. */
    @Volatile var previewActive = false
        private set

    // ---- Piku story clock (live arrival -> collapsed;
    // quick story -> gone). One generation, one runnable;
    // preempt/cancel is synchronous state clearing so the
    // overlay snaps the strip away in the same pass. ----
    private var pikuStoryGeneration = 0
    private var pikuStoryRunnable: Runnable? = null

    /** Capsule identity shared with the overlay snapshot. */
    fun pikuCapsuleId(data: CapsuleData): String =
        "capsule:${data.event.name}:${data.postedAtElapsed}"

    val pikuStoryActive: Boolean
        get() = _state.value.let {
            it.pikuStoryCardId != null ||
                it.pikuStoryCapsuleId != null
        }

    /** Instant stop. [dismissQuick] also removes a quick
     *  story capsule itself (OTP/call preempt: the story
     *  must not leave a capsule pill behind either). */
    fun cancelPikuStory(
        reason: String, dismissQuick: Boolean = false
    ) {
        val st = _state.value
        if (st.pikuStoryCardId == null &&
            st.pikuStoryCapsuleId == null
        ) return
        pikuStoryGeneration++
        pikuStoryRunnable?.let { handler.removeCallbacks(it) }
        pikuStoryRunnable = null
        val wasQuick = st.pikuStoryCapsuleId != null
        _state.update {
            it.copy(
                pikuStoryCardId = null,
                pikuStoryCapsuleId = null,
                pikuStoryAlertId = null)
        }
        DiagLog.log(DiagLog.STATE,
            "piku story cancel reason=$reason quick=$wasQuick")
        if (dismissQuick && wasQuick) dismissCapsule()
        notifyChanged()
    }

    /** Start (or replay, for the Pet-page test) the live
     *  story for [card]. Caller guarantees eligibility
     *  context; revalidated here so no call site can
     *  pet-ify OTP/payment/call or an expanded stack. */
    fun startPikuLiveStory(card: CardData): Boolean {
        val st = _state.value
        if (!Prefs.pikuPetEnabled || !Prefs.masterEnabled ||
            st.expanded || st.sheet != null ||
            st.replyCardId != null || st.capsule != null ||
            st.currentCardId != card.id ||
            st.cards.none { it.id == card.id } ||
            !PikuPetLogic.liveStoryEligible(card)
        ) return false
        pikuStoryGeneration++
        val gen = pikuStoryGeneration
        pikuStoryRunnable?.let { handler.removeCallbacks(it) }
        val startMs = android.os.SystemClock.elapsedRealtime()
        _state.update {
            it.copy(
                pikuStoryCardId = card.id,
                pikuStoryCapsuleId = null,
                pikuStoryStartedAtElapsedMs = startMs,
                pikuStoryAlertId = PetStoryRegistry
                    .readyLive(card)?.alertId)
        }
        val runnable = Runnable {
            if (gen != pikuStoryGeneration) return@Runnable
            pikuStoryRunnable = null
            val now = _state.value
            // Story over: shrink to the collapsed pill.
            // The live card stays exactly as it was; tap
            // expands the original card. Stale host (gone /
            // no longer current) just clears, never revives.
            if (now.pikuStoryCardId == card.id) {
                _state.update {
                    it.copy(
                        pikuStoryCardId = null,
                        pikuStoryAlertId = null)
                }
                DiagLog.log(DiagLog.STATE,
                    "piku story end -> collapsed " +
                        "type=${card.type.key}")
                notifyChanged()
            }
        }
        // Clock from registry spec + placement:
        // collapsed = 450..850ms micro-action, notch
        // (conditional) / story = full spec duration.
        val specMs = PetStoryRegistry.readyLive(card)
            ?.let {
                PetPlacementGeometry.storyDurationMs(
                    Prefs.pikuPetPlacement, it)
            } ?: PikuPetLogic.storyTotalMs
        pikuStoryRunnable = runnable
        handler.postDelayed(runnable, specMs)
        DiagLog.log(DiagLog.STATE,
            "piku story start type=${card.type.key} " +
                "ms=$specMs")
        notifyChanged()
        return true
    }

    /** Quick story: fields only; lifetime/exit ride the
     *  capsule expiry clock (story duration, then gone). */
    private fun startPikuQuickStory(data: CapsuleData) {
        pikuStoryGeneration++
        pikuStoryRunnable?.let { handler.removeCallbacks(it) }
        pikuStoryRunnable = null
        _state.update {
            it.copy(
                pikuStoryCardId = null,
                pikuStoryCapsuleId = pikuCapsuleId(data),
                pikuStoryStartedAtElapsedMs =
                    android.os.SystemClock.elapsedRealtime(),
                pikuStoryAlertId = PetStoryRegistry
                    .readyQuick(data.event)?.alertId)
        }
        DiagLog.log(DiagLog.STATE,
            "piku quick story start event=${data.event}")
    }

    private fun cancelPreview(reason: String) {
        if (!previewActive && previewRunnable == null) return
        previewRunnable?.let { handler.removeCallbacks(it) }
        previewRunnable = null
        previewActive = false
        previewCardId = null
        previewResets = 0
        previewGeneration++
        _state.update {
            it.copy(
                previewStripCardId = null,
                previewStripSpecId = null)
        }
        DiagLog.log(DiagLog.STATE, "preview cancel reason=$reason")
    }

    /** Any touch on the expanded card = user owns it now;
     *  the preview timer dies permanently for this card. */
    fun notePreviewTouch() {
        if (previewActive) cancelPreview("touch")
    }

    private fun schedulePreview(card: CardData, resets: Int) {
        previewRunnable?.let { handler.removeCallbacks(it) }
        previewActive = true
        previewCardId = card.id
        previewResets = resets
        val gen = ++previewGeneration
        val startElapsedMs =
            android.os.SystemClock.elapsedRealtime()
        val spec = if (Prefs.petEnabled)
            Story457.forCard(card) else null
        _state.update {
            it.copy(
                // Strip only when pet on + story exists;
                // pet off keeps full-card preview exactly.
                previewStripCardId =
                    if (spec != null) card.id else null,
                previewStripSpecId = spec?.id,
                previewStripStartedAtElapsedMs = startElapsedMs
            )
        }
        // Single clock: morph-in, then story; collapse lands
        // at story end. Pet-off keeps its old lifetime.
        val deadline = if (spec != null)
            startElapsedMs + StoryClock457.MORPH_IN_MS +
                spec.durationMs
        else startElapsedMs + 350L +
            (StoryCatalog456.forCard(card)?.durationMs
                ?: 2600L)
        val runnable = Runnable {
            // Revalidate generation + expanded + card before
            // collapsing: no resurrection, no stale collapse.
            val st = _state.value
            if (gen != previewGeneration || !previewActive) {
                return@Runnable
            }
            if (!st.expanded || st.currentCardId != previewCardId ||
                st.cards.none { it.id == previewCardId }
            ) {
                cancelPreview("stale")
                return@Runnable
            }
            DiagLog.log(DiagLog.STATE,
                "preview collapse type=${card.type.key}")
            previewActive = false
            previewRunnable = null
            previewCardId = null
            // Exit sequence: collapse FIRST with the strip
            // still composed (clip-reveal in reverse, content
            // alpha delayed), clear only after the shell
            // lands. Clearing strip+collapse same frame was
            // the exit-flash / blank-pill bug.
            setExpanded(false)
            val stripCardId = card.id
            handler.postDelayed({
                if (gen == previewGeneration &&
                    !previewActive &&
                    _state.value.previewStripCardId ==
                        stripCardId
                ) {
                    _state.update {
                        it.copy(
                            previewStripCardId = null,
                            previewStripSpecId = null)
                    }
                }
            }, StoryClock457.EXIT_MS)
        }
        previewRunnable = runnable
        handler.postDelayed(
            runnable,
            (deadline -
                android.os.SystemClock.elapsedRealtime())
                .coerceAtLeast(0L))
        DiagLog.log(DiagLog.STATE,
            "preview start type=${card.type.key} resets=$resets")
    }

    /**
     * Test-preview story (v4.2.57): explicit preview tap plays
     * the story strip, then collapses to the pill. RED /
     * user-driven / pet-off previews stay pill-first exactly
     * as before. Auto-close = story + pill look (Previews);
     * real alerts are never touched by this scheduler.
     */
    fun scheduleTestPreviewStory(card: CardData): Boolean {
        if (!Prefs.petEnabled) return false
        if (Story457.forCard(card) == null) return false
        _state.update { it.copy(currentCardId = card.id) }
        setExpanded(true)
        schedulePreview(card, resets = 0)
        return true
    }

    fun toggleMessageExpanded(id: String) {
        _state.update {
            it.copy(expandedMessageIds =
                if (id in it.expandedMessageIds) {
                    it.expandedMessageIds - id
                } else it.expandedMessageIds + id)
        }
    }

    fun setActionsRevealed(id: String, revealed: Boolean) {
        _state.update {
            it.copy(actionsRevealedIds =
                if (revealed) it.actionsRevealedIds + id
                else it.actionsRevealedIds - id)
        }
    }

    fun toggleReplyOpen(id: String) {
        _state.update {
            it.copy(replyOpenIds =
                if (id in it.replyOpenIds) it.replyOpenIds - id
                else it.replyOpenIds + id)
        }
    }

    /** OverlayController hooks this: card arrival re-shows a GONE window. */
    @Volatile var onStateChanged: (() -> Unit)? = null

    /** Last swipe-dismissed card + time. The stack exit animation
     *  must not retain a ghost for a card whose exit slide already
     *  played (mid-stack remove animation, study §4). */
    @Volatile var lastDismissedId: String? = null
        private set
    @Volatile var lastDismissedAtMs: Long = 0L
        private set

    private fun notifyChanged() {
        try { onStateChanged?.invoke() } catch (e: Throwable) {
            DiagLog.log(DiagLog.STATE, "onStateChanged failed: ${e.javaClass.simpleName}")
        }
    }

    fun refreshMaster() {
        val before = _state.value.masterEnabled
        _state.update {
            it.copy(
                masterEnabled = Prefs.masterEnabled,
                pureBlackIsland = Prefs.pureBlackIsland
            )
        }
        if (!_state.value.masterEnabled) {
            cancelPikuStory("master-off")
        }
        // Opt Fix 10: no visibility churn when nothing changed.
        if (_state.value.masterEnabled != before) notifyChanged()
    }

    fun setPureBlackIsland(value: Boolean) {
        Prefs.pureBlackIsland = value
        // Alert colours sync (v4.2.62): ON writes All=Pure
        // black (group overrides kept); OFF returns All to
        // Default only when All was Pure black, so an All=
        // Material You choice survives the toggle.
        if (value) {
            Prefs.alertColourAll =
                AlertColourChoice.PURE_BLACK.key
        } else if (Prefs.alertColourAll ==
            AlertColourChoice.PURE_BLACK.key
        ) {
            Prefs.alertColourAll =
                AlertColourChoice.DEFAULT.key
        }
        _state.update {
            it.copy(
                pureBlackIsland = value,
                alertColourTick = it.alertColourTick + 1
            )
        }
        notifyChanged()
    }

    /** All-alerts colour choice; keeps the pure-black toggle
     *  in sync so the two controls can never disagree. */
    fun setAlertColourAll(choice: AlertColourChoice) {
        Prefs.alertColourAll = choice.key
        val pure = choice == AlertColourChoice.PURE_BLACK
        Prefs.pureBlackIsland = pure
        _state.update {
            it.copy(
                pureBlackIsland = pure,
                alertColourTick = it.alertColourTick + 1
            )
        }
        notifyChanged()
    }

    /** Per-group choice; null = Same as All. */
    fun setAlertColourGroup(
        group: AlertGroup, choice: AlertColourChoice?
    ) {
        Prefs.setAlertColourGroup(group, choice?.key)
        bumpAlertColours()
    }

    /** Clear every alert-colour choice + pure-black toggle. */
    fun resetAlertColours() {
        Prefs.alertColourAll = null
        AlertGroup.entries.forEach {
            Prefs.setAlertColourGroup(it, null)
        }
        Prefs.pureBlackIsland = false
        _state.update {
            it.copy(
                pureBlackIsland = false,
                alertColourTick = it.alertColourTick + 1
            )
        }
        notifyChanged()
    }

    fun bumpAlertColours() {
        _state.update {
            it.copy(alertColourTick = it.alertColourTick + 1)
        }
        notifyChanged()
    }

    fun bumpAnimPreset() {
        _state.update { it.copy(animPresetTick = it.animPresetTick + 1) }
        notifyChanged()
    }

    fun setGateHidden(hidden: Boolean) {
        // Screen off/lock mid-story: end it now, the
        // collapsed pill is what returns on unlock.
        if (hidden) cancelPikuStory("gate-hidden")
        val before = _state.value.gateHidden
        _state.update { if (it.gateHidden == hidden) it else it.copy(gateHidden = hidden) }
        if (before != hidden) {
            DiagLog.log(DiagLog.GATE, "gateHidden $before -> $hidden")
            notifyChanged()
        }
    }

    fun bumpCalibration() {
        _state.update { it.copy(calibrationTick = it.calibrationTick + 1) }
        notifyChanged() // profile on/off flip re-evaluates the gate
    }

    // Opt Fix 5 stage 1: priority index cached per type, rebuilt
    // only when the (already cached) order list instance changes.
    @Volatile private var priorityCacheOrder: List<String>? = null
    @Volatile private var priorityCache: Map<String, Int> = emptyMap()

    internal fun priorityIndex(card: CardData): Int {
        val order = try { Prefs.cardOrder } catch (e: Exception) { emptyList() }
        if (order !== priorityCacheOrder) {
            priorityCacheOrder = order
            priorityCache = order.withIndex()
                .associate { (i, key) -> key to i }
        }
        return priorityCache[card.type.key]
            ?: (order.size + card.type.ordinal)
    }

    private fun sortedIds(map: Map<String, CardData>): List<String> =
        map.values.sortedBy { priorityIndex(it) }.map { it.id }

    /** Re-point current if it vanished: status first, then notifications. */
    private fun IslandUiState.withValidCurrent(): IslandUiState {
        val all = statusActivities + notificationActivities
        if (currentCardId != null && all.containsKey(currentCardId)) return this
        return copy(
            currentCardId = ActivityStores.fallbackId(
                sortedIds(statusActivities), sortedIds(notificationActivities)
            )
        )
    }

    fun upsertCard(card: CardData, stealIfNew: Boolean = true) {
        // Defence-in-depth (FIX424-LIVE-DISMISS §5.2): a stamped
        // card whose session is live-hidden never re-enters, even
        // if a producer gate is bypassed. Preview cards unstamped.
        val stamped = card.extra["liveSession"]
        if (!stamped.isNullOrEmpty() && !card.isPreview) {
            val hidden = try {
                SuppressionStore.liveRecord(card.type.key)
            } catch (e: Exception) { null }
            if (hidden != null && hidden.sessionKeyHash == stamped) {
                val now = System.currentTimeMillis()
                if (now - lastGuardLogAtMs > 60_000L) {
                    lastGuardLogAtMs = now
                    DiagLog.log(
                        DiagLog.STATE,
                        "upsert guard dropped type=${card.type.key} " +
                            "session=${stamped.take(12)}"
                    )
                }
                return
            }
        }
        pendingRemovals.remove(card.id)
        // Opt Fix 10: identical repost (ignoring updatedAt) is a
        // no-op — no emission, no visibility churn. Equality
        // implies not-new, so steal semantics are untouched.
        val existingCard = _state.value.statusActivities[card.id]
            ?: _state.value.notificationActivities[card.id]
        if (existingCard != null && !card.isPreview &&
            existingCard.copy(updatedAt = card.updatedAt) == card
        ) {
            return
        }
        val store = ActivityStores.storeFor(
            card.type.key, card.isOngoing,
            isCall = card.extra["call"] == "true"
        )
        var isNew = false
        var stole = false
        _state.update { s ->
            isNew = !s.statusActivities.containsKey(card.id) &&
                !s.notificationActivities.containsKey(card.id)
            val (rawStatus, rawNotif) = ActivityStores.upsert(
                s.statusActivities, s.notificationActivities, card.id, card, store
            )
            // v4.2.50: idle/pet card is lowest priority — any real
            // card (recording, call, media…) evicts it so the two
            // never stack/overlap in the expanded island.
            val status = if (card.type != CardType.IDLE && !card.isPreview)
                rawStatus - V449Cards.IDLE_ID else rawStatus
            val notif = if (card.type != CardType.IDLE && !card.isPreview)
                rawNotif - V449Cards.IDLE_ID else rawNotif
            // Newest live alert takes the collapsed pill (v4.2.19):
            // a NEW status card steals unless a guard applies
            // (expanded / call / fresh transient notification).
            // Updates never steal; swipe-swap still cycles all.
            val current = s.currentCard
            stole = stealIfNew && LivePriorityLogic.shouldSteal(
                isNewCard = isNew,
                isStatusStore =
                    store == ActivityStores.Store.STATUS,
                isPreview = card.isPreview,
                expanded = s.expanded,
                currentIsCall = current?.extra?.get("call") == "true",
                newIsCall = card.extra["call"] == "true",
                currentIsTransientNotif = current != null &&
                    current.id in s.notificationActivities &&
                    !current.isOngoing,
                currentAgeMs = current?.let {
                    System.currentTimeMillis() - it.updatedAt
                } ?: Long.MAX_VALUE,
                notifDisplayMs = NotifDisplayLogic.displayMs(
                    Prefs.notificationAutoHideSeconds
                )
            )
            if (isNew && store == ActivityStores.Store.STATUS &&
                !card.isPreview
            ) {
                lastStatusArrivalId = card.id
            }
            val currentId = when {
                stole -> card.id
                s.currentCardId != null &&
                    (status.containsKey(s.currentCardId) ||
                        notif.containsKey(s.currentCardId)) -> s.currentCardId
                else -> ActivityStores.fallbackId(sortedIds(status), sortedIds(notif))
            }
            s.copy(
                statusActivities = status,
                notificationActivities = notif,
                currentCardId = currentId
            )
        }
        if (isNew) {
            val s = _state.value
            DiagLog.log(
                DiagLog.STATE,
                "upsert new ${DiagLog.idField(card.id)} type=${card.type.key} store=$store stole=$stole " +
                    "status=${DiagLog.idsHash(s.statusActivities.keys)} " +
                    "notif=${DiagLog.idsHash(s.notificationActivities.keys)} " +
                    "current=${DiagLog.idHash(s.currentCardId)}"
            )
        }
        // Piku story phase (pet-off: all no-ops, exact old
        // behaviour). OTP/payment/call preempt instantly,
        // story or quick-story capsule alike, and never
        // get a pet. A genuinely new eligible live alert
        // that owns the collapsed pill starts its story;
        // updates (percent/watt ticks) never replay it. A
        // steal away from the story host ends the story.
        val stNow = _state.value
        when {
            PikuPetLogic.isPreemptType(
                card.type, card.extra["call"] == "true") ||
                PetStoryRegistry.isNeverSurface(card.type) ||
                PetStoryRegistry.isPrivate(card.extra) ->
                // OTP/payment/call/private/MyQR/scanner/
                // toolbox/volume/brightness/idle: no pet,
                // playing story cut instantly, no pet in
                // the transition either.
                cancelPikuStory(
                    "preempt-${card.type.key}",
                    dismissQuick = true)
            stNow.pikuStoryCardId != null &&
                stNow.currentCardId != stNow.pikuStoryCardId ->
                cancelPikuStory("current-changed")
            PikuPetLogic.shouldStartLiveStory(
                petOn = Prefs.pikuPetEnabled,
                card = card,
                isNewCard = isNew,
                isCurrent = stNow.currentCardId == card.id,
                expanded = stNow.expanded,
                sheetOpen = stNow.sheet != null,
                replyOpen = stNow.replyCardId != null,
                capsuleShowing = stNow.capsule != null
            ) -> startPikuLiveStory(card)
        }
        notifyChanged()
        // v4.2.49 moments: classify genuinely new/changed
        // cards only (identical reposts returned above).
        // MomentHub never upserts, so no recursion; guarded
        // so a classifier fault can never break publishing.
        try {
            MomentHub.onCard(card)
        } catch (t: Throwable) { }
        try {
            PetBondStore.onCard(card)
        } catch (t: Throwable) { }
        // v4.2.62 (owner order): NO auto-expand preview for
        // real alerts. Arrivals go straight to the collapsed
        // pill (newest live takes it via steal logic above);
        // expand is tap-only. Urgent direct-expand surfaces
        // (OTP expanded mode, incoming call, payment) expand
        // at their publish sites, untouched. Settings demo
        // previews stay pill-first with 5s auto-close.
    }

    private fun removeFromStores(s: IslandUiState, id: String): IslandUiState =
        s.copy(
            statusActivities = s.statusActivities - id,
            notificationActivities = s.notificationActivities - id,
            replyCardId = if (s.replyCardId == id) null else s.replyCardId,
            pikuStoryCardId =
                if (s.pikuStoryCardId == id) null
                else s.pikuStoryCardId
        ).withValidCurrent().let {
            if (it.statusActivities.isEmpty() &&
                it.notificationActivities.isEmpty() && it.sheet == null
            ) it.copy(expanded = false) else it
        }

    fun removeCardNow(id: String) {
        pendingRemovals.remove(id)
        val existed = _state.value.let {
            it.statusActivities.containsKey(id) ||
                it.notificationActivities.containsKey(id)
        }
        if (!existed) {
            pendingRemovals.remove(id)
            return // opt Fix 10: nothing removed, no churn
        }
        _state.update { removeFromStores(it, id) }
        drainPendingCapsule()
        if (existed) {
            val s = _state.value
            DiagLog.log(
                DiagLog.STATE,
                "remove ${DiagLog.idField(id)} " +
                    "status=${DiagLog.idsHash(s.statusActivities.keys)} " +
                    "notif=${DiagLog.idsHash(s.notificationActivities.keys)} " +
                    "current=${DiagLog.idHash(s.currentCardId)}"
            )
        }
        notifyChanged()
    }

    /**
     * Display-time expiry: notification store ONLY. Structurally cannot
     * remove a status pill. Current falls back to status (charging).
     */
    fun expireNotification(id: String) {
        pendingRemovals.remove(id)
        val wasCurrent = _state.value.currentCardId == id
        _state.update { s ->
            val next = s.copy(
                notificationActivities =
                    ActivityStores.expireNotification(s.notificationActivities, id),
                replyCardId = if (s.replyCardId == id) null else s.replyCardId,
                pikuStoryCardId =
                    if (s.pikuStoryCardId == id) null
                    else s.pikuStoryCardId
            )
            // Land on the newest live pill, not priority order.
            val newest = lastStatusArrivalId
            if (wasCurrent && newest != null &&
                newest in next.statusActivities
            ) {
                next.copy(currentCardId = newest)
            } else {
                next.withValidCurrent()
            }
        }
        val s = _state.value
        DiagLog.log(
            DiagLog.STATE,
            "expireNotification ${DiagLog.idField(id)} wasCurrent=$wasCurrent " +
                "status=${DiagLog.idsHash(s.statusActivities.keys)} " +
                "current=${DiagLog.idHash(s.currentCardId)}"
        )
        notifyChanged()
    }

    /**
     * Notification removed by the system: remove only cards carrying that
     * exact sbnKey (clock/voice/nav/progress/sports are status-store but
     * notification-backed). Synthetic status cards have no sbnKey and
     * can never match.
     */
    fun removeBySbnKey(key: String) {
        val victims = _state.value.cards
            .filter { it.extra["sbnKey"] == key }
            .map { it.id }
        DiagLog.log(DiagLog.STATE, "removeBySbnKey hash=${DiagLog.idHash(key)} victims=${DiagLog.idsHash(victims)}")
        victims.forEach { removeCard(it) }
    }

    /** Twin removal: every card matching a session identity. */
    fun removeCardsMatchingSession(
        identity: SessionHideLogic.SessionIdentity,
        excludeId: String? = null
    ) {
        val records = listOf(
            SuppressionRecord(
                key = identity.key, pkg = identity.pkg,
                typeKey = identity.typeKey, fingerprint = "",
                mode = SwipeDismissLogic.DismissMode.HIDE,
                dismissedAtWallMs = 0, postTimeMs = 0,
                transient = false, kind = SuppressionKind.SESSION_HIDE,
                channelId = identity.channelId,
                category = identity.category,
                notifId = identity.notifId, tagHash = identity.tagHash
            )
        )
        val victims = _state.value.cards.filter { card ->
            if (card.id == excludeId) return@filter false
            val key = card.extra["sbnKey"] ?: return@filter false
            val cardIdentity = SessionHideLogic.SessionIdentity(
                key = key, pkg = card.packageName ?: "",
                notifId = card.extra["notifId"]?.toIntOrNull() ?: 0,
                tagHash = card.extra["tagHash"] ?: "",
                channelId = card.extra["channelId"] ?: "",
                category = card.extra["category"] ?: "",
                typeKey = card.type.key
            )
            SessionHideLogic.sessionMatch(records[0], cardIdentity) != null
        }.map { it.id }
        victims.forEach { dismissCard(it) }
    }

    /** Listener reconnect prune: drop notification-backed cards whose
     *  notification died while disconnected. Synthetic cards untouched. */
    fun pruneStaleNotificationCards(activeSbnKeys: Set<String>) {
        val victims = _state.value.cards
            .filter { card ->
                val key = card.extra["sbnKey"]
                key != null && key !in activeSbnKeys && !card.isPreview
            }
            .map { it.id }
        if (victims.isNotEmpty()) {
            DiagLog.log(DiagLog.STATE, "prune stale notification cards ${DiagLog.idsHash(victims)}")
            victims.forEach { removeCardNow(it) }
        }
    }

    /** Collapse-then-remove when the expanded top/last card leaves. */
    fun removeCard(id: String) {
        val s = _state.value
        if (s.cards.none { it.id == id }) return
        val isTop = s.orderedCards.firstOrNull()?.id == id
        if (s.expanded && (isTop || s.cards.size == 1)) {
            if (!pendingRemovals.add(id)) return
            setExpanded(false)
            handler.postDelayed({ removeCardNow(id) }, 450)
        } else {
            removeCardNow(id)
        }
    }

    /**
     * Swipe-dismiss removal (v4.2.2): immediate, stack stays
     * expanded, current = next card below (not status-first
     * fallback — dismissing [Notif A, Notif B, Charging] must glide
     * B up, not reshuffle). Never collapse-then-delay; that is
     * removeCard's job for system-initiated removal.
     */
    fun dismissCard(id: String): Boolean {
        pendingRemovals.remove(id)
        var removed = false
        _state.update { s ->
            if (s.cards.none { it.id == id }) return@update s
            removed = true
            val orderedIds = s.orderedCards.map { it.id }
            val nextCurrent = SwipeDismissLogic.nextCurrentId(
                orderedIds, id, s.currentCard?.id
            )
            val status = s.statusActivities - id
            val notif = s.notificationActivities - id
            s.copy(
                statusActivities = status,
                notificationActivities = notif,
                currentCardId = nextCurrent,
                replyCardId = if (s.replyCardId == id) null else s.replyCardId,
                pikuStoryCardId =
                    if (s.pikuStoryCardId == id) null
                    else s.pikuStoryCardId,
                expanded = if (status.isEmpty() && notif.isEmpty() &&
                    s.sheet == null
                ) false else s.expanded
            )
        }
        if (removed) {
            drainPendingCapsule()
            lastDismissedId = id
            lastDismissedAtMs = System.currentTimeMillis()
            DiagLog.log(
                DiagLog.STATE,
                "dismissCard ${DiagLog.idField(id)} " +
                    "current=${DiagLog.idHash(_state.value.currentCardId)} " +
                    "expanded=${_state.value.expanded}"
            )
            notifyChanged()
        }
        return removed
    }

    /** Live sources delete by type; previews are immune. Status store
     *  only in practice (these types classify as status). */
    fun removeType(type: CardType) {
        val s = _state.value
        val victims = s.cards.filter { it.type == type && !it.isPreview }
        if (victims.isEmpty()) return
        DiagLog.log(DiagLog.STATE, "removeType ${type.key} victims=${DiagLog.idsHash(victims.map { it.id })}")
        val topId = s.orderedCards.firstOrNull()?.id
        val topVictim = victims.firstOrNull { it.id == topId }
        if (s.expanded && topVictim != null) {
            victims.filter { it.id != topVictim.id }.forEach { removeCardNow(it.id) }
            removeCard(topVictim.id)
        } else {
            victims.forEach { removeCardNow(it.id) }
        }
    }

    /** Master-off: preview cards never resurrect on master-on.
     *  Live cards stay; their sources re-validate on restart. */
    fun removePreviewCards() {
        _state.value.cards.filter { it.isPreview }
            .forEach { removeCardNow(it.id) }
    }

    fun cardOf(type: CardType): CardData? =
        _state.value.cards.firstOrNull { it.type == type && !it.isPreview }
            ?: _state.value.cards.firstOrNull { it.type == type }

    fun hasPreview(type: CardType): Boolean =
        _state.value.cards.any { it.type == type && it.isPreview }

    fun setExpanded(expanded: Boolean) {
        // Tap-to-expand (or OTP/call direct-expand) owns
        // the surface now: story stops in the same pass
        // and the ORIGINAL expanded card shows, pet-free.
        // Collapse does not cancel: the story phase is a
        // collapsed-surface phase by construction.
        if (expanded) cancelPikuStory("expand")
        if (!expanded && previewActive) {
            // Outside tap / swipe / dismiss paths land here.
            previewRunnable?.let { handler.removeCallbacks(it) }
            previewRunnable = null
            previewActive = false
            previewCardId = null
            previewGeneration++
            _state.update {
                it.copy(
                    previewStripCardId = null,
                    previewStripSpecId = null)
            }
        }
        val beforeExpanded = _state.value.expanded
        _state.update { s ->
            var status = s.statusActivities
            var notif = s.notificationActivities
            if (!expanded) {
                // Off-state flashlight card leaves on collapse (scoped).
                status = status.filterValues {
                    !(it.type == CardType.FLASHLIGHT && !it.isOn && !it.isPreview)
                }
                notif = notif.filterValues {
                    !(it.type == CardType.FLASHLIGHT && !it.isOn && !it.isPreview)
                }
                // v4.2.50: idle/pet card leaves on collapse; the
                // synthetic idle pill takes over (no stale card
                // blocking tap-to-expand or stacking later).
                status = status - V449Cards.IDLE_ID
                notif = notif - V449Cards.IDLE_ID
                // v4.2.64: QR display is one-time. Any collapse
                // (outside tap, back, pill tap, watchdog) removes
                // it entirely: no collapsed QR pill is kept.
                status = status.filterValues {
                    it.type != CardType.MYQR
                }
                notif = notif.filterValues {
                    it.type != CardType.MYQR
                }
            }
            s.copy(
                statusActivities = status,
                notificationActivities = notif,
                expanded = expanded,
                replyCardId = if (expanded) s.replyCardId else null
            ).withValidCurrent()
        }
        if (!expanded) setRevealed(null)
        if (beforeExpanded != expanded || expanded) notifyChanged()
        if (!expanded) drainPendingCapsule()
    }

    fun setSheet(sheet: CardType?) {
        if (sheet != null) cancelPikuStory("sheet")
        val before = _state.value.sheet
        _state.update { it.copy(sheet = sheet, expanded = sheet != null || it.expanded) }
        if (before != sheet) notifyChanged()
    }

    /**
     * Stale-sheet repair (audit 2026-12-23 item 4): the sheet's
     * card is gone but the sheet flag survived, rendering a
     * collapsed pill whose taps hit the outside-tap layer.
     * One emission: sheet cleared; the stack stays expanded if
     * other cards remain, otherwise it collapses with the sheet.
     * Unlike setSheet(null), expanded can never outlive an
     * empty stack here.
     */
    fun clearStaleSheet() {
        var cleared: CardType? = null
        _state.update { s ->
            cleared = s.sheet
            if (s.sheet == null) s else s.copy(
                sheet = null,
                expanded = s.expanded && s.cards.isNotEmpty(),
                replyCardId = if (s.cards.isEmpty()) null
                    else s.replyCardId
            ).withValidCurrent()
        }
        if (cleared != null) {
            DiagLog.log(DiagLog.STATE,
                "clearStaleSheet sheet=$cleared " +
                    "expanded=${_state.value.expanded} " +
                    "cards=${_state.value.cards.size}")
            notifyChanged()
            drainPendingCapsule()
        }
    }

    /**
     * Atomic toolbox open (audit 2026-12-23 item 8): card
     * upsert + sheet + current + expanded in ONE emission.
     * The old upsert/setSheet/bringToTop/setExpanded chain let
     * a concurrent arrival steal `current` between emissions,
     * leaving a stale current under an open toolbox.
     */
    fun openToolbox(card: CardData) {
        cancelPikuStory("toolbox")
        pendingRemovals.remove(card.id)
        val store = ActivityStores.storeFor(
            card.type.key, card.isOngoing)
        var isNew = false
        _state.update { s ->
            isNew = !s.statusActivities.containsKey(card.id) &&
                !s.notificationActivities.containsKey(card.id)
            val (status, notif) = ActivityStores.upsert(
                s.statusActivities, s.notificationActivities,
                card.id, card, store
            )
            s.copy(
                statusActivities = status,
                notificationActivities = notif,
                currentCardId = card.id,
                sheet = CardType.TOOLBOX,
                expanded = true
            )
        }
        DiagLog.log(DiagLog.STATE,
            "toolbox open atomic isNew=$isNew store=$store " +
                "current=${DiagLog.idHash(_state.value.currentCardId)}")
        notifyChanged()
    }

    fun setGlowSummon(atMs: Long) {
        _state.update { it.copy(glowSummonAtMs = atMs) }
        notifyChanged()
    }

    /** Atomic sheet dismissal (no resurrect race). */
    fun collapseSheet() {
        cancelPikuStory("collapse-sheet")
        _state.update { s ->
            val sheet = s.sheet
            if (sheet == null) {
                s.copy(
                    statusActivities = s.statusActivities
                        .filterValues { it.type != CardType.MYQR },
                    notificationActivities = s.notificationActivities
                        .filterValues { it.type != CardType.MYQR },
                    expanded = false, replyCardId = null
                ).withValidCurrent()
            } else {
                s.copy(
                    statusActivities = s.statusActivities.filterValues {
                        (it.type != sheet && it.type != CardType.MYQR) ||
                            (it.isPreview && it.type != CardType.MYQR)
                    },
                    notificationActivities = s.notificationActivities.filterValues {
                        (it.type != sheet && it.type != CardType.MYQR) ||
                            (it.isPreview && it.type != CardType.MYQR)
                    },
                    sheet = null, expanded = false, replyCardId = null
                ).withValidCurrent()
            }
        }
        setRevealed(null)
        notifyChanged()
        drainPendingCapsule()
    }

    /**
     * Atomic pin-note save (v4.2.32): toolbox sheet out,
     * pinned card in, expanded, keyboard (reply) released —
     * one emission + one visibility pass, instead of a chain
     * of close/upsert/bring/expand transitions each firing
     * refreshVisibility+updateGate on the main thread while
     * the keyboard hides and the morph runs.
     */
    fun showPinnedNote(card: CardData) = replaceToolboxWith(card)

    /** Atomic toolbox -> tool swap (pin/timer/stopwatch):
     *  one emission, expanded throughout, so the island
     *  morphs instead of collapsing and re-expanding. */
    fun replaceToolboxWith(card: CardData) {
        cancelPikuStory("toolbox-swap")
        pendingRemovals.remove(card.id)
        pendingRemovals.remove("toolbox")
        val store = ActivityStores.storeFor(
            card.type.key, card.isOngoing)
        _state.update { s ->
            val (status, notif) = ActivityStores.upsert(
                s.statusActivities - "toolbox",
                s.notificationActivities - "toolbox",
                card.id, card, store
            )
            s.copy(
                statusActivities = status,
                notificationActivities = notif,
                currentCardId = card.id,
                expanded = true,
                sheet = null,
                replyCardId = null,
                revealedCardKey = null
            )
        }
        notifyChanged()
    }

    fun bringToTop(type: CardType) {
        val host = _state.value.pikuStoryCardId
        if (host != null &&
            _state.value.cards.firstOrNull {
                it.type == type
            }?.id != host
        ) cancelPikuStory("bring-to-top")
        _state.update { s ->
            val target = s.cards.firstOrNull { it.type == type } ?: return@update s
            s.copy(currentCardId = target.id)
        }
        notifyChanged()
    }

    fun bringToTopId(id: String) {
        val host = _state.value.pikuStoryCardId
        if (host != null && host != id) {
            cancelPikuStory("bring-to-top")
        }
        _state.update { s ->
            if (s.statusActivities.containsKey(id) ||
                s.notificationActivities.containsKey(id)
            ) s.copy(currentCardId = id) else s
        }
        notifyChanged()
    }

    fun swapCurrent(direction: Int) {
        var from: String? = null
        var to: String? = null
        _state.update { s ->
            // Rotate over s.cards (stable priority order, both stores:
            // charging/status/notification pills all included). NOT
            // orderedCards — see PillRotation. Resolve the shown card
            // via currentCard (fallback-aware), not raw currentCardId,
            // so a null/stale id still steps from the pill on screen.
            // Computed inside update{} so a card removed concurrently
            // cannot leave currentCardId pointing at a dead card.
            from = s.currentCard?.id
            to = PillRotation.nextId(s.cards.map { it.id }, from, direction)
            if (to == null || to == s.currentCardId) s
            else s.copy(currentCardId = to)
        }
        if (to != null && to != from) {
            // Swipe-swap away from the story host ends it.
            if (_state.value.pikuStoryCardId != null &&
                _state.value.pikuStoryCardId != to
            ) cancelPikuStory("swap")
            DiagLog.log(
                DiagLog.STATE,
                "swap dir=$direction from=${DiagLog.idHash(from)} " +
                    "to=${DiagLog.idHash(to)}"
            )
        }
        notifyChanged()
    }

    fun setReplyCard(id: String?) {
        if (id != null) cancelPikuStory("reply")
        _state.update { it.copy(replyCardId = id, expanded = id != null || it.expanded) }
        notifyChanged()
    }

    fun setRevealed(key: String?) {
        _state.update {
            if (it.revealedCardKey == key) it
            else it.copy(revealedCardKey = key)
        }
    }

    fun touchReveal() {
        _state.update { it.copy(revealTouchTick = it.revealTouchTick + 1) }
    }

    fun showCapsule(data: CapsuleData) {
        // Marshal to main: network callbacks arrive off-thread and
        // raced the queue (FIX424-QUICK-ALERT §1.2).
        if (Looper.myLooper() != Looper.getMainLooper()) {
            handler.post { showCapsule(data) }
            return
        }
        val s = _state.value
        // Piku coalesce: a repeat of the quick event whose
        // story is playing never restarts the clip (real
        // events only; gallery previews may replay).
        if (Prefs.pikuPetEnabled && !data.isPreview &&
            s.capsule?.event == data.event &&
            s.pikuStoryCapsuleId != null &&
            s.pikuStoryCapsuleId == s.capsule?.let {
                pikuCapsuleId(it)
            }) {
            DiagLog.log(DiagLog.STATE,
                "piku quick coalesce ${data.event}")
            return
        }
        val action = CapsulePreemptLogic.decide(
            showingEvent = s.capsule?.event?.name,
            expanded = s.expanded,
            incomingEvent = data.event.name,
            enabled = data.isPreview ||
                Prefs.capsuleEventEnabled(data.event.key),
            masterEnabled = Prefs.masterEnabled
        )
        when (action) {
            CapsulePreemptLogic.Action.IGNORE -> return
            CapsulePreemptLogic.Action.PEND -> {
                pendingCapsule = data
                DiagLog.log(
                    DiagLog.STATE,
                    "capsule PEND ${data.event} (latest-only)"
                )
            }
            CapsulePreemptLogic.Action.PRESENT -> presentCapsule(data, false)
            CapsulePreemptLogic.Action.REPLACE -> {
                DiagLog.log(
                    DiagLog.STATE,
                    "capsule REPLACE ${s.capsule?.event} -> ${data.event}"
                )
                presentCapsule(data, true)
            }
            CapsulePreemptLogic.Action.REFRESH -> {
                DiagLog.log(
                    DiagLog.STATE, "capsule REFRESH ${data.event}"
                )
                // Capsule->capsule restarts arc + bounce even
                // for the same event: present the fresh data
                // (new identity) and reset the timer.
                presentCapsule(data, replaced = true)
            }
        }
    }

    private fun presentCapsule(data: CapsuleData, replaced: Boolean) {
        DiagLog.log(
            DiagLog.STATE,
            "capsule ${data.event} replaced=$replaced visibleMs=" +
                CapsulePreemptLogic.visibleMs(
                    data.event.name, Prefs.capsuleDurationSeconds
                )
        )
        _state.update {
            it.copy(
                capsule = data,
                capsulePhase = if (replaced) CapsulePhase.VISIBLE
                else CapsulePhase.APPEARING
            )
        }
        // Piku: a quick alert preempts a live story (quick
        // alerts always preempt the pill). An eligible
        // quick alert plays its own story instead, then
        // is gone — no collapsed pill remains.
        if (PikuPetLogic.shouldStartQuickStory(
                Prefs.pikuPetEnabled, data.event,
                _state.value.expanded)
        ) {
            startPikuQuickStory(data)
        } else {
            cancelPikuStory("capsule-${data.event.name}")
        }
        notifyChanged()
        scheduleCapsuleExpiry(data, replaced)
    }

    private fun scheduleCapsuleExpiry(data: CapsuleData, replaced: Boolean) {
        capsuleGeneration++
        val generation = capsuleGeneration
        capsuleRunnable?.let { handler.removeCallbacks(it) }
        val settingSeconds = Prefs.capsuleDurationSeconds
        val baseDisappearAt = CapsulePreemptLogic.disappearAtMs(
            0L, data.event.name, settingSeconds, replaced
        )
        // v4.2.57 single clock: pet-on quick story lifetime
        // IS the story duration (no settle pad, no sound-
        // profile/user-duration frozen tail). Pet-off keeps
        // the old capsule timing exactly.
        val disappearAt = when {
            // Piku quick story lifetime IS the animation
            // duration (morph-in + frames), then exit.
            _state.value.pikuStoryCapsuleId ==
                pikuCapsuleId(data) ->
                PetStoryRegistry.readyQuick(data.event)
                    ?.let {
                        PetPlacementGeometry
                            .storyDurationMs(
                                Prefs.pikuPetPlacement, it)
                    } ?: PikuPetLogic.storyTotalMs
            Prefs.petEnabled ->
                StoryClock457.quickStoryMs(data.event)
            else -> baseDisappearAt
        }
        val disappearMs = CapsulePreemptLogic.disappearMs(data.event.name)
        val toDisappear = Runnable {
            if (generation != capsuleGeneration) return@Runnable
            _state.update {
                it.copy(capsulePhase = CapsulePhase.DISAPPEARING)
            }
            notifyChanged()
            val toHidden = Runnable {
                if (generation != capsuleGeneration) return@Runnable
                _state.update {
                    it.copy(
                        capsule = null,
                        capsulePhase = CapsulePhase.HIDDEN,
                        pikuStoryCapsuleId =
                            if (it.pikuStoryCapsuleId ==
                                pikuCapsuleId(data)
                            ) null else it.pikuStoryCapsuleId,
                        pikuStoryAlertId =
                            if (it.pikuStoryCapsuleId ==
                                pikuCapsuleId(data)
                            ) null else it.pikuStoryAlertId
                    )
                }
                notifyChanged()
                drainPendingCapsule()
            }
            capsuleRunnable = toHidden
            handler.postDelayed(toHidden, disappearMs)
        }
        capsuleRunnable = toDisappear
        handler.postDelayed(toDisappear, disappearAt)
        if (!replaced) {
            val toVisible = Runnable {
                if (generation != capsuleGeneration) return@Runnable
                if (_state.value.capsulePhase == CapsulePhase.APPEARING) {
                    _state.update {
                        it.copy(capsulePhase = CapsulePhase.VISIBLE)
                    }
                    notifyChanged()
                }
            }
            handler.postDelayed(
                toVisible, CapsulePreemptLogic.appearMs(data.event.name)
            )
        }
    }

    /** Drain the single pending alert on every collapse path. */
    fun drainPendingCapsule() {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            handler.post { drainPendingCapsule() }
            return
        }
        val pending = pendingCapsule ?: return
        val s = _state.value
        if (s.expanded) return
        pendingCapsule = null
        if (!Prefs.capsuleEventEnabled(pending.event.key) ||
            !Prefs.masterEnabled
        ) return
        if (s.capsule != null) {
            // Fresh identity either way: arc + bounce restart.
            presentCapsule(pending, replaced = true)
        } else {
            presentCapsule(pending, replaced = false)
        }
    }

    fun dismissCapsule() {
        capsuleGeneration++
        capsuleRunnable?.let { handler.removeCallbacks(it) }
        pendingCapsule = null
        _state.update {
            it.copy(
                capsule = null,
                capsulePhase = CapsulePhase.HIDDEN,
                pikuStoryCapsuleId = null,
                pikuStoryAlertId = null)
        }
        notifyChanged()
    }
}

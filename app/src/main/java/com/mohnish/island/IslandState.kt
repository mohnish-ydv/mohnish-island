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
    val calibrationTick: Int = 0
) {
    /** Merged view, priority order (Prefs.cardOrder). */
    val cards: List<CardData>
        get() = (statusActivities.values + notificationActivities.values)
            .sortedBy { IslandState.priorityIndex(it) }
    val currentCard: CardData?
        get() = cards.firstOrNull { it.id == currentCardId }
            ?: statusActivities.values.minByOrNull { IslandState.priorityIndex(it) }
            ?: cards.firstOrNull()
    val currentType: CardType? get() = currentCard?.type
    /** Stack order: shown/tapped activity full on top, rest below. */
    val orderedCards: List<CardData>
        get() {
            val all = cards
            val cur = currentCard ?: return all
            return listOf(cur) + all.filter { it.id != cur.id }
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
 * (reference keeps the charging pill when recording/stopwatch starts;
 * swipe swaps), state-change callback so window visibility is
 * state-driven, diagnostic logging on every mutation.
 */
object IslandState {
    private val _state = MutableStateFlow(IslandUiState())
    val state: StateFlow<IslandUiState> = _state
    private val handler = Handler(Looper.getMainLooper())
    private val capsuleQueue = ArrayDeque<CapsuleData>()
    private var capsuleRunnable: Runnable? = null
    private val pendingRemovals = mutableSetOf<String>()

    /** OverlayController hooks this: card arrival re-shows a GONE window. */
    @Volatile var onStateChanged: (() -> Unit)? = null

    private fun notifyChanged() {
        try { onStateChanged?.invoke() } catch (e: Exception) {
            DiagLog.log(DiagLog.STATE, "onStateChanged failed: ${e.javaClass.simpleName}")
        }
    }

    fun refreshMaster() {
        _state.update { it.copy(masterEnabled = Prefs.masterEnabled) }
        notifyChanged()
    }

    fun setGateHidden(hidden: Boolean) {
        val before = _state.value.gateHidden
        _state.update { if (it.gateHidden == hidden) it else it.copy(gateHidden = hidden) }
        if (before != hidden) {
            DiagLog.log(DiagLog.GATE, "gateHidden $before -> $hidden")
            notifyChanged()
        }
    }

    fun bumpCalibration() =
        _state.update { it.copy(calibrationTick = it.calibrationTick + 1) }

    internal fun priorityIndex(card: CardData): Int {
        val order = try { Prefs.cardOrder } catch (e: Exception) { emptyList() }
        val idx = order.indexOf(card.type.key)
        return if (idx >= 0) idx else order.size + card.type.ordinal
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

    fun upsertCard(card: CardData) {
        pendingRemovals.remove(card.id)
        val store = ActivityStores.storeFor(card.type.key, card.isOngoing)
        var isNew = false
        _state.update { s ->
            isNew = !s.statusActivities.containsKey(card.id) &&
                !s.notificationActivities.containsKey(card.id)
            val (status, notif) = ActivityStores.upsert(
                s.statusActivities, s.notificationActivities, card.id, card, store
            )
            // A newly arriving STATUS activity does not steal the pill
            // (charging stays while recording/stopwatch starts — swipe
            // swaps). Transient notifications swap in via bringToTopId
            // from the listener. First card ever becomes current.
            val currentId = when {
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
                "upsert new ${DiagLog.idField(card.id)} type=${card.type.key} store=$store " +
                    "status=${DiagLog.idsHash(s.statusActivities.keys)} " +
                    "notif=${DiagLog.idsHash(s.notificationActivities.keys)} " +
                    "current=${DiagLog.idHash(s.currentCardId)}"
            )
        }
        notifyChanged()
    }

    private fun removeFromStores(s: IslandUiState, id: String): IslandUiState =
        s.copy(
            statusActivities = s.statusActivities - id,
            notificationActivities = s.notificationActivities - id,
            replyCardId = if (s.replyCardId == id) null else s.replyCardId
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
        _state.update { removeFromStores(it, id) }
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
            s.copy(
                notificationActivities =
                    ActivityStores.expireNotification(s.notificationActivities, id),
                replyCardId = if (s.replyCardId == id) null else s.replyCardId
            ).withValidCurrent()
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
                expanded = if (status.isEmpty() && notif.isEmpty() &&
                    s.sheet == null
                ) false else s.expanded
            )
        }
        if (removed) {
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

    fun cardOf(type: CardType): CardData? =
        _state.value.cards.firstOrNull { it.type == type && !it.isPreview }
            ?: _state.value.cards.firstOrNull { it.type == type }

    fun hasPreview(type: CardType): Boolean =
        _state.value.cards.any { it.type == type && it.isPreview }

    fun setExpanded(expanded: Boolean) {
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
            }
            s.copy(
                statusActivities = status,
                notificationActivities = notif,
                expanded = expanded,
                replyCardId = if (expanded) s.replyCardId else null
            ).withValidCurrent()
        }
        notifyChanged()
        if (!expanded && _state.value.capsule == null && capsuleQueue.isNotEmpty()) {
            capsuleQueue.removeFirstOrNull()?.let { presentCapsule(it) }
        }
    }

    fun setSheet(sheet: CardType?) {
        _state.update { it.copy(sheet = sheet, expanded = sheet != null || it.expanded) }
        notifyChanged()
    }

    /** Atomic sheet dismissal (no resurrect race). */
    fun collapseSheet() {
        _state.update { s ->
            val sheet = s.sheet
            if (sheet == null) {
                s.copy(expanded = false, replyCardId = null)
            } else {
                s.copy(
                    statusActivities = s.statusActivities.filterValues {
                        it.type != sheet || it.isPreview
                    },
                    notificationActivities = s.notificationActivities.filterValues {
                        it.type != sheet || it.isPreview
                    },
                    sheet = null, expanded = false, replyCardId = null
                ).withValidCurrent()
            }
        }
        notifyChanged()
    }

    fun bringToTop(type: CardType) {
        _state.update { s ->
            val target = s.cards.firstOrNull { it.type == type } ?: return@update s
            s.copy(currentCardId = target.id)
        }
        notifyChanged()
    }

    fun bringToTopId(id: String) {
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
            DiagLog.log(
                DiagLog.STATE,
                "swap dir=$direction from=${DiagLog.idHash(from)} " +
                    "to=${DiagLog.idHash(to)}"
            )
        }
        notifyChanged()
    }

    fun setReplyCard(id: String?) {
        _state.update { it.copy(replyCardId = id, expanded = id != null || it.expanded) }
        notifyChanged()
    }

    fun showCapsule(data: CapsuleData) {
        if (!Prefs.capsuleEventEnabled(data.event.key)) return
        if (!Prefs.masterEnabled) return
        val s = _state.value
        if (s.capsule != null || s.expanded) {
            if (capsuleQueue.size < 4 && capsuleQueue.none { it.event == data.event }) {
                capsuleQueue.addLast(data)
            }
            return
        }
        presentCapsule(data)
    }

    private fun presentCapsule(data: CapsuleData) {
        capsuleRunnable?.let { handler.removeCallbacks(it) }
        val isAppUpdated = data.event == CapsuleEvent.APP_UPDATED
        val appearMs = if (isAppUpdated) 300L else 650L
        // Sound-profile capsule lasts ~5.5s total on reference
        // (2026-12-14: 18.75-24.25s), then the status pill returns.
        val visibleMs = when {
            isAppUpdated -> 2000L
            data.event.isSoundProfile -> 4000L
            else -> Prefs.capsuleDurationSeconds * 1000L
        }
        val disappearMs = if (isAppUpdated) 800L else 850L
        DiagLog.log(DiagLog.STATE, "capsule ${data.event} visibleMs=$visibleMs")
        _state.update { it.copy(capsule = data, capsulePhase = CapsulePhase.APPEARING) }
        notifyChanged()
        val toVisible = Runnable {
            _state.update { it.copy(capsulePhase = CapsulePhase.VISIBLE) }
            val toDisappear = Runnable {
                _state.update { it.copy(capsulePhase = CapsulePhase.DISAPPEARING) }
                val toHidden = Runnable {
                    _state.update { it.copy(capsule = null, capsulePhase = CapsulePhase.HIDDEN) }
                    notifyChanged()
                    if (!_state.value.expanded) {
                        capsuleQueue.removeFirstOrNull()?.let { presentCapsule(it) }
                    }
                }
                capsuleRunnable = toHidden
                handler.postDelayed(toHidden, disappearMs)
            }
            capsuleRunnable = toDisappear
            handler.postDelayed(toDisappear, visibleMs)
        }
        capsuleRunnable = toVisible
        handler.postDelayed(toVisible, appearMs)
    }

    fun dismissCapsule() {
        capsuleRunnable?.let { handler.removeCallbacks(it) }
        capsuleQueue.clear()
        _state.update { it.copy(capsule = null, capsulePhase = CapsulePhase.HIDDEN) }
        notifyChanged()
    }
}

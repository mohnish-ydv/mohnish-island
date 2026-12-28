package com.mohnish.island

import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.compose.ui.graphics.Color
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * v4.2.49 workstream F integration glue: the small stateful
 * hubs the pure modules (IdlePet / MyQrUpi / V449Features)
 * deliberately did not own. Everything here is thin:
 * Prefs in, IslandState card out, no OverlayController edit.
 *
 * Coordinator (OverlayController) still owns: idle snapshot
 * production + preemption, pill tap -> expand, What's New
 * popup host, carousel swipe, moment overlay rendering, and
 * applying [MyQrBoost] to the overlay window brightness.
 */

// ------------------------------------------------------------------
// Card factories (extra-key contract shared with IslandPill/Cards)
// ------------------------------------------------------------------

object BatterySnapshot {
    /** Live (pct, charging) from sticky battery intent; null if unreadable. */
    fun read(context: Context): Pair<Int, Boolean>? {
        val intent = try {
            context.registerReceiver(null,
                android.content.IntentFilter(
                    android.content.Intent.ACTION_BATTERY_CHANGED))
        } catch (t: Throwable) { null } ?: return null
        val level = intent.getIntExtra(
            android.os.BatteryManager.EXTRA_LEVEL, -1)
        val scale = intent.getIntExtra(
            android.os.BatteryManager.EXTRA_SCALE, 100)
        if (level < 0 || scale <= 0) return null
        val status = intent.getIntExtra(
            android.os.BatteryManager.EXTRA_STATUS, -1)
        val plugged = intent.getIntExtra(
            android.os.BatteryManager.EXTRA_PLUGGED, 0)
        return (level * 100 / scale).coerceIn(0, 100) to
            (plugged > 0 ||
                status == android.os.BatteryManager.BATTERY_STATUS_CHARGING ||
                status == android.os.BatteryManager.BATTERY_STATUS_FULL)
    }
}

object V449Cards {
    const val IDLE_ID = "idle"
    const val MYQR_ID = "my_qr"

    /**
     * Idle home card. [timeText] null hides the time side
     * (pet-only home); [batteryPct] -1 hides the battery side.
     * The overlay refreshes this snapshot (minute / battery
     * change) with stealIfNew=false; it must only publish
     * while [IdleLogic.shouldShowIdle] is true.
     */
    fun idleCard(
        timeText: String?,
        batteryPct: Int,
        charging: Boolean
    ): CardData = CardData(
        type = CardType.IDLE,
        id = IDLE_ID,
        title = timeText ?: "",
        percent = batteryPct,
        isOn = charging,
        accent = if (batteryPct >= 0) Color(
            IdleLogic.bandColorArgb(batteryPct)
        ) else Color.White,
        extra = mapOf(
            "timeText" to (timeText ?: ""),
            "charging" to charging.toString(),
            "pet" to Prefs.petEnabled.toString()
        ),
        isOngoing = true
    )

    fun myQrCard(qrId: String? = null): CardData = CardData(
        type = CardType.MYQR,
        id = MYQR_ID,
        title = "QR",
        accent = Color(0xFF64D2FF),
        extra = mapOf(
            "pillText" to "QR",
            "qrId" to (qrId ?: "")
        ),
        isOngoing = true
    )

    /** App QR page "Show in island": clean display only. */
    fun showQrInIsland(context: Context, qrId: String) {
        if (!Prefs.masterEnabled) {
            ImportantPopupHub.show(
                context, "qr-island-off", "Island is off",
                "Turn the island on to show this QR."
            )
            return
        }
        IslandService.start(context)
        OverlayController.attach(context)
        IslandState.upsertCard(myQrCard(qrId))
        IslandState.bringToTopId(MYQR_ID)
        IslandState.setExpanded(true)
        OverlayController.refreshVisibility()
    }

    /**
     * Toolbox My QR (v4.2.63): show the selected (or first)
     * saved QR in the island; empty library shows the
     * island empty state. Never opens the creator.
     */
    fun showSavedQrInIsland(context: Context) {
        showQrInIsland(context, QrLibrary.selected()?.id ?: "")
    }

    /**
     * Separate Create / edit button on the island QR card:
     * opens the app QR page directly, BAL-safe.
     */
    fun openQrPage(context: Context) {
        AppNav.pendingPage.value = "qr"
        BalLaunch.startActivity(
            context,
            android.content.Intent(
                context, MainActivity::class.java
            ).putExtra(AppNav.EXTRA_PAGE, "qr")
                .addFlags(
                    android.content.Intent
                        .FLAG_ACTIVITY_CLEAR_TOP or
                        android.content.Intent
                            .FLAG_ACTIVITY_SINGLE_TOP
                )
        )
    }
}

/**
 * My QR brightness boost request. IslandCards flips this
 * while a QR is on screen (and always back on dispose);
 * the coordinator collects it and sets the overlay window
 * screenBrightness to 1f / restores the previous value.
 * Until that lands this is a diag-logged no-op, never a
 * silent system-brightness write.
 */
object MyQrBoost {
    private val _boost = MutableStateFlow(false)
    val boost: StateFlow<Boolean> = _boost

    fun set(on: Boolean) {
        if (_boost.value == on) return
        _boost.value = on
        DiagLog.log(DiagLog.STATE, "myqr brightnessBoost=$on")
    }
}

// ------------------------------------------------------------------
// Pet bond persistence
// ------------------------------------------------------------------

object PetBondStore {
    /** Last interaction (wall ms); drives HAPPY mood. */
    private val _lastInteractionMs = MutableStateFlow(0L)
    val lastInteractionMs: StateFlow<Long> = _lastInteractionMs
    /** Last phone activity seen (card/interaction); sleep gate. */
    @Volatile var lastActivityMs: Long = System.currentTimeMillis()
    /** Bond tick: UI re-reads Prefs when this changes. */
    private val _bondTick = MutableStateFlow(0)
    val bondTick: StateFlow<Int> = _bondTick
    /** One deferred celebration (TTL in PetReactions). */
    private val _deferred =
        MutableStateFlow<PetReactions.Deferred?>(null)
    val deferred: StateFlow<PetReactions.Deferred?> = _deferred

    fun interact(action: PetAction) {
        earn(PetLogic.bondFor(action))
    }

    /** Earn bond (daily cap 20). Returns gained. */
    fun earn(amount: Int): Int {
        val today = LocalDate.now().toEpochDay()
        val bondToday =
            if (Prefs.petBondDay == today) Prefs.petBondToday else 0
        val (bond, earnedToday, gained) = PetGrowth.earn(
            Prefs.petBond, bondToday, amount
        )
        Prefs.petBond = bond
        Prefs.petBondToday = earnedToday
        Prefs.petBondDay = today
        _lastInteractionMs.value = System.currentTimeMillis()
        lastActivityMs = _lastInteractionMs.value
        _bondTick.value++
        return gained
    }

    /** Greet on card open: together-days (never resets),
     *  pet birthday = first greet day. */
    fun greet() {
        val today = LocalDate.now().toEpochDay()
        if (Prefs.petBirthdayDay <= 0L) Prefs.petBirthdayDay = today
        val (days, last) = PetGrowth.togetherAfter(
            Prefs.petTogetherDays, Prefs.petLastGreetDay, today
        )
        Prefs.petTogetherDays = days
        Prefs.petLastGreetDay = last
        lastActivityMs = System.currentTimeMillis()
        _bondTick.value++
    }

    /** Feed from IslandState arrivals: allowlist guest corner +
     *  deferred celebration. Denied types never touch the pet. */
    fun onCard(card: CardData) {
        lastActivityMs = System.currentTimeMillis()
        if (!Prefs.petEnabled || card.isPreview) return
        // Companion event animation; the real card always
        // wins the island, pet only reacts in its corner/idle.
        PetEventLogic.eventForCard(card.type, card.percent)
            ?.let { PetEventHub.post(it) }
        if (card.type == CardType.GRAVL &&
            card.extra["call"] != "true"
        ) {
            // Perk up, then yield to the real card.
            PetEventHub.post(PetEvent.NOTIFICATION)
        }
        val reaction = PetReactions.forCard(
            card.type, card.percent, card.isOn
        ) ?: return
        if (reaction == PetReaction.DOWNLOAD ||
            reaction == PetReaction.FULL
        ) {
            _deferred.value = PetReactions.Deferred(
                reaction, System.currentTimeMillis()
            )
        }
    }

    /** Queue one deferred idle celebration (TTL-bound). Used
     *  where the surface itself is vetoed/data-full (bluetooth
     *  buds %, call end) — generic, no content ever. */
    fun defer(reaction: PetReaction) {
        if (!Prefs.petEnabled) return
        _deferred.value = PetReactions.Deferred(
            reaction, System.currentTimeMillis())
    }

    fun takeDeferred(): PetReaction? {
        val d = _deferred.value
        _deferred.value = null
        return if (PetReactions.deferredAlive(
                d, System.currentTimeMillis())) d?.reaction else null
    }

    fun mood(
        batteryPct: Int?,
        charging: Boolean,
        musicPlaying: Boolean = false
    ): PetMood {
        val now = System.currentTimeMillis()
        val last = _lastInteractionMs.value
        val since = if (last <= 0L) Long.MAX_VALUE else now - last
        return PetWorld.mood(
            batteryPct = batteryPct,
            charging = charging,
            musicPlaying = musicPlaying,
            hour24 = java.time.LocalTime.now().hour,
            msSinceInteraction = since,
            msSinceActivity = now - lastActivityMs
        )
    }

    /** Legacy Int overload: -1 means unknown, never fake. */
    fun mood(
        batteryPct: Int,
        charging: Boolean,
        musicPlaying: Boolean = false
    ): PetMood = mood(
        batteryPct.takeIf { it >= 0 }, charging, musicPlaying
    )
}

// ------------------------------------------------------------------
// Scheduled pins (Share Shelf 2.0)
// ------------------------------------------------------------------

object ScheduledPinHub {

    fun load(): List<ScheduledPinLogic.ScheduledPin> =
        ScheduledPinLogic.decodePins(Prefs.scheduledPinsEncoded)

    fun save(pins: List<ScheduledPinLogic.ScheduledPin>) {
        Prefs.scheduledPinsEncoded =
            ScheduledPinLogic.encodePins(pins)
    }

    fun add(pin: ScheduledPinLogic.ScheduledPin) =
        save(load() + pin)

    fun delete(id: String) =
        save(load().filter { it.id != id })

    /**
     * Fire every due pin as an island card (COUNTDOWN shell,
     * same as the pinned note) and persist markFired so a
     * reboot/repost can never double-fire. Called from the
     * IslandService 60s verify loop, service create/start,
     * and Toolbox open. Cheap when nothing is due: one
     * prefs read + decode. Returns how many fired.
     */
    fun checkDue(
        context: Context,
        nowMs: Long = System.currentTimeMillis()
    ): Int {
        val pins = try {
            load()
        } catch (t: Throwable) {
            return 0
        }
        if (pins.isEmpty()) return 0
        val zone = ZoneId.systemDefault()
        val due = ScheduledPinLogic.duePins(pins, nowMs, zone)
        if (due.isEmpty()) return 0
        val dueIds = due.map { it.id }.toSet()
        save(pins.map { pin ->
            if (pin.id in dueIds) {
                val occ = ScheduledPinLogic
                    .latestOccurrenceAtOrBefore(pin, nowMs, zone)
                    ?: nowMs
                ScheduledPinLogic.markFired(pin, occ)
            } else pin
        })
        for (pin in due) {
            IslandState.upsertCard(
                CardData(
                    type = CardType.COUNTDOWN,
                    id = "scheduled_pin_${pin.id}",
                    title = pin.title,
                    subtitle = listOf(
                        pin.category.label, pin.note
                    ).filter { it.isNotBlank() }
                        .joinToString(" · "),
                    accent = Color(0xFFFF9F0A),
                    extra = mapOf(
                        "kind" to "scheduled_pin",
                        "pillText" to pin.category.label
                    ),
                    isOngoing = true
                )
            )
        }
        IslandState.setExpanded(true)
        OverlayController.refreshVisibility()
        Actions.haptic(context)
        DiagLog.log(
            DiagLog.STATE,
            "scheduledPins fired=${due.size}"
        )
        return due.size
    }
}

// ------------------------------------------------------------------
// Moment celebrations
// ------------------------------------------------------------------

/**
 * Moment gate + current celebration. IslandState.upsertCard
 * feeds every genuinely-new/changed card here (identical
 * reposts already no-op before that point); this object
 * classifies, dedupes via [MomentLogic.celebrationDue],
 * and auto-clears after the moment's duration. It never
 * upserts a card, so there is no recursion path. The
 * coordinator renders [current] with
 * MomentCelebrationOverlay and calls [dismiss] on tap.
 */
object MomentHub {
    private val _current =
        MutableStateFlow<MomentLogic.Moment?>(null)
    val current: StateFlow<MomentLogic.Moment?> = _current

    private val handler = Handler(Looper.getMainLooper())
    private var clearRunnable: Runnable? = null
    private var lastKey: String? = null
    private var lastAtMs: Long = 0L

    fun onCard(card: CardData) {
        if (card.isPreview) return
        // Only notification-shaped cards can carry a moment;
        // our own scheduled-pin / idle / toolbox cards and
        // OTP/payment cards never celebrate.
        if (card.type != CardType.GRAVL &&
            card.type != CardType.PROGRESS &&
            card.type != CardType.SPORTS
        ) return
        if (card.extra["kind"] == "scheduled_pin") return
        if (card.extra["call"] == "true") return
        val enabled = try {
            Prefs.momentsEnabled
        } catch (t: Throwable) {
            false
        }
        if (!enabled) return
        val moment = MomentLogic.classify(
            card.title,
            card.body.ifBlank { card.subtitle }
        ) ?: return
        // Payment moments follow the single payment switch
        // (Notifications, disclaimer gate). Moments alone
        // never turns payment reading on.
        if (moment.kind == MomentLogic.Kind.PAYMENT_SUCCESS &&
            !Prefs.paymentEnabled
        ) return
        val now = System.currentTimeMillis()
        if (!MomentLogic.celebrationDue(
                moment, lastKey, lastAtMs, now
            )
        ) return
        lastKey = moment.key
        lastAtMs = now
        _current.value = moment
        clearRunnable?.let { handler.removeCallbacks(it) }
        val clear = Runnable {
            if (_current.value?.key == moment.key) {
                _current.value = null
            }
        }
        clearRunnable = clear
        handler.postDelayed(
            clear, MomentLogic.durationMs(moment.kind)
        )
        DiagLog.log(
            DiagLog.STATE, "moment kind=${moment.kind}"
        )
    }

    fun dismiss() {
        clearRunnable?.let { handler.removeCallbacks(it) }
        clearRunnable = null
        _current.value = null
    }
}

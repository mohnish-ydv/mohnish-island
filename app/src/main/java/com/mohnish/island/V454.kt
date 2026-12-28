package com.mohnish.island

/**
 * v4.2.54 (LOCAL): pet choreography for every live type and
 * capsule event, preview catalogue/cycling, and the battery
 * provisional-divisor choice. Pure logic only.
 *
 * Owner rule: real relevant work in the 5s expanded preview at
 * the data anchor, then a DIFFERENT collapsed-pill action.
 * Never pet stuck in a corner. Privacy RED surfaces (OTP,
 * payment, call, message, My QR, scanner camera/UPI, pin HUD,
 * widget, scheduled-pin content) get no pet at all, by
 * construction: the table returns null works for them.
 * Keyed only to type/phase/percent — never to content.
 */

enum class PetTier { RED, AMBER, GREEN }

enum class PetAnchor {
    SEEK_BAR, RING, PROGRESS_BAR, NAV_ARROW, STAGE_TRACK,
    TIME_ROW, DATE_ROW, ICON_PATH, BEAM, REC_DOT, WAVEFORM,
    SCORE_ROW, SLIDER, TIMER_RING, TOP_RIM, RESULT_STRIP,
    PET_HOME, NONE
}

enum class PillPetMode {
    /** Pet stays as the left slot (glyph redundant with value). */
    STAY,
    /** ~0.9s flourish in the left slot, then a clipped peek
     *  over the identity/data glyph edge. */
    FLOURISH_PEEK,
    NONE
}

data class PetChoreography(
    val tier: PetTier,
    val expandedWork: PetWork?,
    val pillWork: PetWork?,
    val anchor: PetAnchor,
    val pillMode: PillPetMode,
    /** Auto 5s expanded preview on arrival (PreviewCollapse). */
    val previewEligible: Boolean
)

object PetChoreo454 {
    private fun red() = PetChoreography(
        PetTier.RED, null, null, PetAnchor.NONE,
        PillPetMode.NONE, previewEligible = false
    )

    private fun green(
        expanded: PetWork, pill: PetWork, anchor: PetAnchor,
        mode: PillPetMode = PillPetMode.FLOURISH_PEEK,
        preview: Boolean = true
    ) = PetChoreography(
        PetTier.GREEN, expanded, pill, anchor, mode, preview
    )

    fun forCard(card: CardData): PetChoreography = forCard(
        card.type, card.percent, card.isOn, card.isPlaying,
        card.extra
    )

    /** Exhaustive over CardType: a new type fails compile here
     *  until its choreography (or RED veto) is decided. */
    fun forCard(
        type: CardType, percent: Int, isOn: Boolean,
        isPlaying: Boolean = false,
        extra: Map<String, String> = emptyMap()
    ): PetChoreography {
        if (extra["call"] == "true" ||
            !extra["callState"].isNullOrBlank()
        ) return red()
        return when (type) {
            CardType.MEDIA -> if (isPlaying) green(
                PetWork.MUSIC_DANCE, PetWork.HEADPHONE_BOB,
                PetAnchor.SEEK_BAR
            ) else green(
                PetWork.SIT_SWING, PetWork.SLEEP_PEEK,
                PetAnchor.SEEK_BAR
            )
            CardType.GRAVL -> when {
                extra["kind"] == RestTimerLogic.KIND -> green(
                    PetWork.SPOT_LIFTER, PetWork.DUMBBELL_CURL,
                    PetAnchor.TIMER_RING, PillPetMode.STAY
                )
                // Message/notification/call/scheduled-pin
                // content: total veto, no deferred reaction.
                else -> red()
            }
            CardType.NAVIGATION -> when (extra["phase"]) {
                "REROUTING" -> green(
                    PetWork.SPIN_SIGN, PetWork.DIZZY_PEEK,
                    PetAnchor.NAV_ARROW
                )
                "ARRIVED" -> green(
                    PetWork.FLAG_PLANT, PetWork.FLAG_CHEER,
                    PetAnchor.NAV_ARROW
                )
                else -> green(
                    PetWork.COPILOT_MAP, PetWork.POINT_TURN,
                    PetAnchor.NAV_ARROW
                )
            }
            CardType.FLASHLIGHT -> green(
                PetWork.TORCH_HOLD, PetWork.SWITCH_FLICK,
                PetAnchor.BEAM, preview = false
            )
            CardType.CLOCK -> when {
                extra["pomodoro"] == "true" ->
                    when (extra["pomodoroPhase"]) {
                        "REST" -> green(
                            PetWork.STRETCH_SIP,
                            PetWork.WAKE_STRETCH,
                            PetAnchor.TIME_ROW, PillPetMode.STAY
                        )
                        "LONG_REST" -> green(
                            PetWork.HAMMOCK_NAP,
                            PetWork.SLEEP_PEEK,
                            PetAnchor.TIME_ROW, PillPetMode.STAY
                        )
                        else -> green(
                            PetWork.STUDY_BOOK,
                            PetWork.BOOK_READ,
                            PetAnchor.TIME_ROW, PillPetMode.STAY
                        )
                    }
                extra["kind"] == "stopwatch" -> green(
                    PetWork.LAP_RUN, PetWork.STOPWATCH_CLICK,
                    PetAnchor.TIME_ROW, PillPetMode.STAY
                )
                else -> green(
                    PetWork.WIND_CLOCK, PetWork.HOURGLASS_FLIP,
                    PetAnchor.TIME_ROW, PillPetMode.STAY
                )
            }
            CardType.SCREEN_RECORDING ->
                if (extra["paused"] == "true") green(
                    PetWork.PAUSE_SIGN, PetWork.CLAPPER,
                    PetAnchor.REC_DOT
                ) else green(
                    PetWork.CLAPPER, PetWork.CLAPPER_THUMP,
                    PetAnchor.REC_DOT
                )
            CardType.CHARGING -> if (percent >= 100) green(
                PetWork.UNPLUG_STRETCH, PetWork.CHECK_HOP,
                PetAnchor.RING
            ) else green(
                PetWork.CHARGE_CRANK, PetWork.PLUG_CABLE,
                PetAnchor.RING
            )
            CardType.SPORTS -> green(
                PetWork.FLAG_CHEER, PetWork.FLAG_WAVE,
                PetAnchor.SCORE_ROW
            )
            CardType.VOICE ->
                if (extra["paused"] == "true") green(
                    PetWork.MIC_DOWN, PetWork.MIC_TAP,
                    PetAnchor.WAVEFORM
                ) else green(
                    PetWork.MIC_HOLD, PetWork.MIC_TAP,
                    PetAnchor.WAVEFORM
                )
            CardType.PROGRESS -> when {
                extra["failed"] == "true" -> green(
                    PetWork.TRIP_SPILL, PetWork.SWEAT_PEEK,
                    PetAnchor.PROGRESS_BAR
                )
                percent >= 100 -> green(
                    PetWork.TAPE_BOX, PetWork.BOX_CHECK,
                    PetAnchor.PROGRESS_BAR
                )
                else -> green(
                    PetWork.THROW_FILES, PetWork.TOSS_BOX,
                    PetAnchor.PROGRESS_BAR
                )
            }
            CardType.UNINSTALL -> green(
                PetWork.SWEEP_DUSTBIN, PetWork.CARRY_BIN,
                PetAnchor.ICON_PATH, PillPetMode.STAY
            )
            CardType.VOLUME -> when (
                extra["ringer"]?.toIntOrNull()
            ) {
                // AudioManager: 0 silent, 1 vibrate, 2 normal.
                0 -> green(
                    PetWork.COVER_EARS, PetWork.SHUSH,
                    PetAnchor.SLIDER, PillPetMode.STAY,
                    preview = false
                )
                1 -> green(
                    PetWork.SLIDER_PUSH, PetWork.BUZZ,
                    PetAnchor.SLIDER, PillPetMode.STAY,
                    preview = false
                )
                else -> green(
                    PetWork.SLIDER_PUSH, PetWork.SPEAKER_HOLD,
                    PetAnchor.SLIDER, PillPetMode.STAY,
                    preview = false
                )
            }
            CardType.BRIGHTNESS ->
                if (extra["auto"] == "true") green(
                    PetWork.SHADES, PetWork.SUN_HOLD,
                    PetAnchor.SLIDER, PillPetMode.STAY,
                    preview = false
                ) else green(
                    PetWork.SUN_PULL, PetWork.SUN_HOLD,
                    PetAnchor.SLIDER, PillPetMode.STAY,
                    preview = false
                )
            CardType.WIDGET -> red()
            CardType.OTP -> red()
            CardType.PAYMENT -> red()
            CardType.LIVE_UPDATE -> when (
                extra["stageIndex"]?.toIntOrNull()
                    ?: extra["stage"]?.toIntOrNull() ?: 3
            ) {
                0 -> green(
                    PetWork.PACK_PARCEL, PetWork.STAMP_THUMP,
                    PetAnchor.STAGE_TRACK
                )
                1 -> green(
                    PetWork.STIR_POT, PetWork.STIR_SPOON,
                    PetAnchor.STAGE_TRACK
                )
                2 -> green(
                    PetWork.LOAD_SCOOTER, PetWork.LIFT_BOX,
                    PetAnchor.STAGE_TRACK
                )
                4 -> green(
                    PetWork.HAND_PARCEL, PetWork.BOW_PARCEL,
                    PetAnchor.STAGE_TRACK
                )
                else -> green(
                    PetWork.SCOOTER_PARCEL, PetWork.HELMET_PEEK,
                    PetAnchor.STAGE_TRACK
                )
            }
            CardType.TOOLBOX -> when (extra["mode"]) {
                // HUD work reuses the clock/countdown jobs at
                // the HUD anchor; private HUDs stay RED.
                "timer", "pomodoro" -> green(
                    PetWork.WIND_CLOCK, PetWork.HOURGLASS_FLIP,
                    PetAnchor.TIME_ROW, preview = false
                )
                "countdown" -> green(
                    PetWork.TEAR_CALENDAR, PetWork.CIRCLE_DATE,
                    PetAnchor.DATE_ROW, preview = false
                )
                "pin_entry", "scans", "storage", "draw",
                "scheduled_pins" -> red()
                else -> green(
                    PetWork.GREET, PetWork.PEEK_WAVE,
                    PetAnchor.TOP_RIM, preview = false
                )
            }
            CardType.COUNTDOWN -> green(
                PetWork.TEAR_CALENDAR, PetWork.CIRCLE_DATE,
                PetAnchor.DATE_ROW, PillPetMode.STAY
            )
            CardType.SCANNER ->
                if (PetWorkLogic.scannerSaved(extra)) {
                    PetChoreography(
                        PetTier.AMBER, PetWork.STAMP_DOC,
                        PetWork.STAMP_THUMP,
                        PetAnchor.RESULT_STRIP,
                        PillPetMode.FLOURISH_PEEK,
                        previewEligible = false
                    )
                } else red() // camera phases + UPI result
            CardType.IDLE -> PetChoreography(
                // The pet home IS the card; idle pill is its
                // own two-zone layout (deferred-reaction stage).
                PetTier.GREEN, null, null, PetAnchor.PET_HOME,
                PillPetMode.NONE, previewEligible = false
            )
            CardType.MYQR -> red()
        }
    }

    enum class CapsuleSlot { LEFT, MARK }

    data class CapsuleChoreo(
        val work: PetWork, val slot: CapsuleSlot
    )

    /** All 30 capsule events. Data (low-battery %, buds %/name)
     *  always wins its slot — caller checks before placing. */
    fun forCapsule(event: CapsuleEvent): CapsuleChoreo =
        when (event) {
            CapsuleEvent.LOW_BATTERY_20,
            CapsuleEvent.LOW_BATTERY_10,
            CapsuleEvent.LOW_BATTERY_5 -> CapsuleChoreo(
                PetWork.DROOP_BOWL, CapsuleSlot.LEFT)
            CapsuleEvent.DEVICE_UNLOCKED -> CapsuleChoreo(
                PetWork.WAKE_STRETCH, CapsuleSlot.MARK)
            CapsuleEvent.APP_UPDATED -> CapsuleChoreo(
                PetWork.CARRY_ARROW, CapsuleSlot.LEFT)
            CapsuleEvent.WIFI_CONNECTED -> CapsuleChoreo(
                PetWork.CATCH_ARCS, CapsuleSlot.MARK)
            CapsuleEvent.WIFI_DISCONNECTED -> CapsuleChoreo(
                PetWork.UMBRELLA_SHRUG, CapsuleSlot.MARK)
            CapsuleEvent.HEADPHONES_CONNECTED,
            CapsuleEvent.BLUETOOTH_CONNECTED ->
                CapsuleChoreo(
                    PetWork.WEAR_DEVICE, CapsuleSlot.MARK)
            CapsuleEvent.HEADPHONES_DISCONNECTED,
            CapsuleEvent.BLUETOOTH_DISCONNECTED ->
                CapsuleChoreo(
                    PetWork.WAVE_BYE, CapsuleSlot.MARK)
            CapsuleEvent.AIRPLANE_MODE_ON -> CapsuleChoreo(
                PetWork.PAPER_PLANE, CapsuleSlot.MARK)
            CapsuleEvent.AIRPLANE_MODE_OFF -> CapsuleChoreo(
                PetWork.PLANE_CATCH, CapsuleSlot.MARK)
            CapsuleEvent.HOTSPOT_ENABLED -> CapsuleChoreo(
                PetWork.ANTENNA_HOLD, CapsuleSlot.MARK)
            CapsuleEvent.HOTSPOT_DISABLED -> CapsuleChoreo(
                PetWork.ANTENNA_FOLD, CapsuleSlot.MARK)
            CapsuleEvent.VPN_ENABLED -> CapsuleChoreo(
                PetWork.SHIELD_HOOD, CapsuleSlot.MARK)
            CapsuleEvent.VPN_DISABLED -> CapsuleChoreo(
                PetWork.HOOD_DOWN, CapsuleSlot.MARK)
            CapsuleEvent.DND_ENABLED -> CapsuleChoreo(
                PetWork.MOON_SIGN, CapsuleSlot.MARK)
            CapsuleEvent.DND_DISABLED -> CapsuleChoreo(
                PetWork.SUN_SIGN, CapsuleSlot.MARK)
            CapsuleEvent.ADAPTIVE_BRIGHTNESS_ENABLED ->
                CapsuleChoreo(PetWork.SHADES, CapsuleSlot.MARK)
            CapsuleEvent.ADAPTIVE_BRIGHTNESS_DISABLED ->
                CapsuleChoreo(
                    PetWork.SUN_HOLD, CapsuleSlot.MARK)
            CapsuleEvent.DARK_THEME_ENABLED -> CapsuleChoreo(
                PetWork.BLANKET_NIGHT, CapsuleSlot.MARK)
            CapsuleEvent.DARK_THEME_DISABLED -> CapsuleChoreo(
                PetWork.LAMP_UP, CapsuleSlot.MARK)
            CapsuleEvent.AUTO_ROTATE_ENABLED -> CapsuleChoreo(
                PetWork.CARTWHEEL, CapsuleSlot.MARK)
            CapsuleEvent.AUTO_ROTATE_DISABLED -> CapsuleChoreo(
                PetWork.HOLD_STEADY, CapsuleSlot.MARK)
            CapsuleEvent.SOUND_PROFILE_SILENT -> CapsuleChoreo(
                PetWork.SHUSH, CapsuleSlot.MARK)
            CapsuleEvent.SOUND_PROFILE_VIBRATE -> CapsuleChoreo(
                PetWork.BUZZ, CapsuleSlot.MARK)
            CapsuleEvent.SOUND_PROFILE_SOUND -> CapsuleChoreo(
                PetWork.BELL_RING, CapsuleSlot.MARK)
            CapsuleEvent.USB_MOUNTED -> CapsuleChoreo(
                PetWork.PLUG_USB, CapsuleSlot.MARK)
            CapsuleEvent.USB_UNMOUNTED -> CapsuleChoreo(
                PetWork.COIL_CABLE, CapsuleSlot.MARK)
        }

    /** Bluetooth pet plays with the actual device kind; buds /
     *  headphones wear, everything else holds/uses it. */
    fun capsuleWork(event: CapsuleEvent, btKind: BtKind?): PetWork =
        if (event == CapsuleEvent.BLUETOOTH_CONNECTED &&
            btKind != null && btKind != BtKind.BUDS &&
            btKind != BtKind.HEADPHONES
        ) PetWork.DEVICE_PLAY else forCapsule(event).work
}

// ------------------------------------------------------------------
// Battery: provisional divisor (instant watts, verifier behind)
// ------------------------------------------------------------------

object ProvisionalWattage454 {
    /** Poll window after plug: calibration verifier samples for
     *  90s even while collapsed, then stops (unless card open). */
    const val PLUG_POLL_MS = 90_000L

    /**
     * Pick the divisor for the FIRST sample so watts show
     * instantly. Candidates are 10x apart; keep only readings
     * passing the same plausibility gates as display (SOC
     * envelope + ETA cross-check — never clamp, never fake),
     * then prefer the amps closest (log scale) to the
     * ETA-implied average, else a typical 1.2A charge. The
     * background calibrator verifies/corrects this divisor;
     * until it disagrees with proof, the number stays up.
     * Null = no believable reading (sentinel/implausible):
     * show no watts rather than invent one.
     */
    fun provisionalDivisor(
        rawCurrent: Int, volts: Float?, socPct: Int,
        etaMs: Long?, capacityWh: Float,
        priorDivisor: Double? = null
    ): Double? {
        if (volts == null || volts <= 0f) return null
        val candidates = WattageLogic.DIVISORS.mapNotNull { d ->
            val amps = WattageLogic.amps(rawCurrent, d)
                ?: return@mapNotNull null
            val watts = volts * amps
            if (!WattageLogic.plausible(
                    watts, socPct, etaMs, capacityWh)
            ) null else d to amps
        }
        if (candidates.isEmpty()) return null
        // Ambiguity + prior (v4.2.60): two divisors can both
        // be plausible (1.2A vs 12A). With no ETA evidence the
        // 1.2A typical is a guess; a divisor measured on this
        // phone before is evidence — prefer it. Real ETA
        // evidence still wins over the prior. The background
        // calibrator verifies either way.
        val etaEvidence = etaMs != null && etaMs > 0 &&
            capacityWh > 0f && socPct in 0..99
        if (candidates.size > 1 && !etaEvidence &&
            priorDivisor != null &&
            candidates.any { it.first == priorDivisor }
        ) return priorDivisor
        val expectedAmps = expectedAmps(
            socPct, etaMs, capacityWh, volts)
        return candidates.minByOrNull { (_, amps) ->
            val ratio = maxOf(
                amps / expectedAmps, expectedAmps / amps)
            ratio
        }?.first
    }

    fun expectedAmps(
        socPct: Int, etaMs: Long?, capacityWh: Float,
        volts: Float
    ): Float {
        if (etaMs != null && etaMs > 0 && capacityWh > 0f &&
            socPct in 0..99 && volts > 0f
        ) {
            val remainWh = capacityWh * (100 - socPct) / 100f
            val impliedW = remainWh / (etaMs / 3_600_000f)
            val amps = impliedW / volts
            if (amps in 0.05f..20f) return amps
        }
        return 1.2f
    }

    /** Poll while the charging card is open OR inside the 90s
     *  post-plug verifier window. Never unplugged/master-off. */
    fun shouldPoll(
        charging: Boolean, masterEnabled: Boolean,
        integrationEnabled: Boolean, statsVisible: Boolean,
        plugAtMs: Long, nowMs: Long
    ): Boolean = charging && masterEnabled &&
        integrationEnabled &&
        (statsVisible ||
            (plugAtMs > 0L && nowMs - plugAtMs < PLUG_POLL_MS))
}

// ------------------------------------------------------------------
// Test previews: latest sequence, variant cycling
// ------------------------------------------------------------------

object PreviewCatalog454 {
    /** Every Supported/Features preview key, latest order.
     *  Previews.show must seed a card for each (live_update
     *  was missing — its play button did nothing). */
    val KEYS = listOf(
        "otp", "payment", "media", "gravl", "message_alerts",
        "navigation", "live_update", "flashlight", "clock",
        "screen_recording", "charging", "sports_score",
        "voice_recorder", "progress_indication",
        "app_uninstalled", "volume", "widget"
    )

    /** Live-update preview stages, cycled per tap. */
    val LIVE_STAGES = listOf(
        "Order confirmed", "Preparing", "Picked up",
        "On the way", "Delivered"
    )

    fun liveStageAt(tapIndex: Int): Int =
        ((tapIndex % LIVE_STAGES.size) + LIVE_STAGES.size) %
            LIVE_STAGES.size

    fun liveFraction(stage: Int): Float =
        stage.coerceIn(0, 4) / 4f
}

object CapsulePreviewCycle454 {
    /**
     * Variant cycling for the Quick-alerts preview buttons:
     * each tap advances that row's variant (on -> off, low
     * battery 20 -> 10 -> 5, sound silent -> vibrate -> sound,
     * Bluetooth through device kinds). [tapIndex] is the row's
     * own tap count (0 = first tap).
     */
    fun eventFor(rowKeys: List<String>, tapIndex: Int): CapsuleEvent? {
        val events = CapsuleEvent.entries.filter {
            it.key in rowKeys
        }
        if (events.isEmpty()) return null
        // Low battery shares one key for 20/10/5; sound shares
        // one key for silent/vibrate/sound — entries order is
        // the cycle order in both cases.
        val i = ((tapIndex % events.size) + events.size) %
            events.size
        return events[i]
    }

    fun btKindFor(event: CapsuleEvent, tapIndex: Int): BtKind? =
        when (event) {
            CapsuleEvent.HEADPHONES_CONNECTED,
            CapsuleEvent.HEADPHONES_DISCONNECTED -> BtKind.BUDS
            CapsuleEvent.BLUETOOTH_CONNECTED,
            CapsuleEvent.BLUETOOTH_DISCONNECTED -> {
                val kinds = BtKind.entries
                kinds[((tapIndex % kinds.size) + kinds.size) %
                    kinds.size]
            }
            else -> null
        }
}

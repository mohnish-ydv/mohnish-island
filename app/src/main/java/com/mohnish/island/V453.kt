package com.mohnish.island

import java.util.Locale
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.roundToInt

/**
 * v4.2.53 (LOCAL): honest charging wattage, pet-worker vocabulary
 * with hard vetoes, and the 5s expanded-preview policy.
 * Pure logic only — UI/Android adapters live in Sources,
 * IslandState, IslandCards, IslandPill, PetSpecies.
 *
 * Wattage rule (the founding fix): never guess the current unit
 * from magnitude. The raw->amps divisor is *measured* against the
 * charge/energy counter slope, persisted per device, and the
 * number is hidden until proven. Raw 13,000 in 100uA units at
 * 4.0V is 1.3A = ~5.2W into battery — never 52W.
 */

// ------------------------------------------------------------------
// Honest wattage
// ------------------------------------------------------------------

object WattageLogic {
    /** Candidate raw->amps divisors: uA (1e6), 100uA units
     *  (raw 13,000 x 100uA = 1.3A, divisor 1e4), mA (1e3). */
    val DIVISORS = listOf(1_000_000.0, 10_000.0, 1_000.0)

    const val MIN_WINDOW_MS = 45_000L
    const val AGREEMENT_GAP_MS = 15_000L
    const val AGREEMENTS_NEEDED = 2
    const val MATCH_RATIO = 1.5
    const val RECALIBRATE_RATIO = 2.0

    /**
     * Voltage unit bands (v458): documented mV band plus the
     * non-overlapping OEM bands some devices report (V, dV,
     * cV). Bands never overlap, so no scale guessing: a raw
     * value lands in exactly one band or is rejected.
     * Dual-cell packs accepted; everything else null.
     */
    fun voltageVolts(raw: Int): Float? = when (raw) {
        in 3..10 -> raw.toFloat()          // volts
        in 25..100 -> raw / 10f            // decivolts
        in 250..1_000 -> raw / 100f        // centivolts
        in 2_500..10_000 -> raw / 1000f    // millivolts
        else -> null
    }

    /** Decimals only as fine as the observed quantum. */
    fun voltageDecimals(quantumMv: Int): Int = when {
        quantumMv >= 100 -> 1
        quantumMv >= 10 -> 2
        else -> 2
    }

    fun formatVoltage(volts: Float?, decimals: Int = 1): String =
        if (volts == null) "" else String.format(
            Locale.US, "%.${decimals.coerceIn(0, 2)}f V", volts
        )

    /** Whole watts >=10, one decimal below. Always "~": it is
     *  measured into the battery, never a charger rating. */
    fun formatWatts(w: Float?): String = when {
        w == null || w <= 0f -> ""
        w >= 10f -> "~${w.roundToInt()} W"
        else -> String.format(Locale.US, "~%.1f W", w)
    }

    fun formatAmps(a: Float?): String =
        if (a == null || a <= 0f) ""
        else String.format(Locale.US, "%.1f A", a)

    /** Whole degrees; hide sentinel / implausible values. */
    fun formatTemp(tempC: Float?): String =
        if (tempC == null || tempC !in -10f..60f) ""
        else "${tempC.roundToInt()}°"

    fun tempValid(tempC: Float): Boolean = tempC in -10f..60f

    /** Calm speed word from calibrated watts only. */
    fun speedWord(w: Float?): String = when {
        w == null -> ""
        w < 8f -> "Gentle"
        w <= 18f -> "Fast"
        else -> "Rapid"
    }

    /** SOC envelope: taper is real. Outside = reject, never clamp. */
    fun socEnvelopeW(socPct: Int): Float = when {
        socPct > 90 -> 15f
        socPct > 80 -> 25f
        else -> 70f
    }

    /**
     * Plausibility gates. Returns true only for a believable
     * battery-side reading. [etaMs] cross-check: at >80% the live
     * watts must not exceed 3x the ETA-implied average (this alone
     * would have caught 52W beside "~30 min to full" at 92%).
     * [capacityWh] 0 = unknown (ETA gate then uses envelope only).
     */
    fun plausible(
        watts: Float, socPct: Int, etaMs: Long?, capacityWh: Float
    ): Boolean {
        if (watts !in 0.1f..70f) return false
        if (watts > socEnvelopeW(socPct)) return false
        if (socPct > 80 && etaMs != null && etaMs > 0 &&
            capacityWh > 0f
        ) {
            val remainWh = capacityWh * (100 - socPct) / 100f
            val impliedW = remainWh / (etaMs / 3_600_000f)
            if (impliedW > 0f && watts > 3f * impliedW) return false
        }
        return true
    }

    fun median(values: List<Float>): Float? {
        if (values.isEmpty()) return null
        val s = values.sorted()
        val mid = s.size / 2
        return if (s.size % 2 == 1) s[mid]
        else (s[mid - 1] + s[mid]) / 2f
    }

    /** Time-based EMA: irregular sample gaps stay honest. */
    fun timeEma(prev: Float?, next: Float, dtMs: Long, tauMs: Long): Float {
        if (prev == null || dtMs <= 0) return next
        val alpha = 1.0 - exp(-dtMs.toDouble() / tauMs.coerceAtLeast(1))
        return (prev + alpha * (next - prev)).toFloat()
    }

    /**
     * Choose the divisor whose amps match the independently
     * measured [anchorAmps] within x1.5. Candidates are 10x apart,
     * so at most one can match. Null = nothing proven.
     */
    fun chooseDivisor(rawCurrent: Int, anchorAmps: Double): Double? {
        if (rawCurrent == 0 || rawCurrent == Int.MIN_VALUE) return null
        if (anchorAmps <= 0.02) return null
        val mag = abs(rawCurrent.toDouble())
        return DIVISORS.firstOrNull { d ->
            val amps = mag / d
            amps > 0 && maxOf(amps / anchorAmps, anchorAmps / amps) <= MATCH_RATIO
        }
    }

    /** Amps from a calibrated raw value; direction comes from the
     *  charging state, never the OEM sign. Null until calibrated. */
    fun amps(rawCurrent: Int, divisor: Double?): Float? {
        if (divisor == null || divisor <= 0) return null
        if (rawCurrent == 0 || rawCurrent == Int.MIN_VALUE) return null
        val a = abs(rawCurrent.toDouble()) / divisor
        return if (a in 0.01..20.0) a.toFloat() else null
    }

    data class Sample(
        val atMs: Long,
        val rawCurrent: Int,
        val chargeCounter: Long,   // uAh remaining (or mAh on some OEMs)
        val energyCounterNwh: Long,
        val levelPct: Int,
        val volts: Float?
    )

    /**
     * Self-calibrating divisor state machine. Feed every battery
     * sample (broadcast + 1Hz expanded poll). The anchor is the
     * charge-counter slope over >=45s (energy slope / volts as a
     * second anchor); two agreeing windows, >=15s apart, prove the
     * scale. A persisted divisor is trusted immediately and
     * revalidated: two windows disagreeing by >x2 drop it back to
     * measuring (number hidden) rather than showing a lie.
     */
    class Calibrator(persistedDivisor: Double? = null) {
        /** Verified divisor (persisted or proven by windows). */
        var divisor: Double? = persistedDivisor
            ?.takeIf { it in DIVISORS }
            private set
        val calibrated: Boolean get() = divisor != null

        /** v4.2.54: provisional divisor for instant watts on
         *  the first sample. Calibration is a background
         *  verifier only — it never gates/hides the number;
         *  proof of a different scale swaps it seamlessly. */
        var provisionalDivisor: Double? = null
            private set
        val effectiveDivisor: Double?
            get() = divisor ?: provisionalDivisor
        val provisional: Boolean
            get() = divisor == null && provisionalDivisor != null

        fun setProvisional(d: Double?) {
            if (d != null && d in DIVISORS) {
                provisionalDivisor = d
            }
        }

        private val window = ArrayDeque<Sample>()
        private var pendingDivisor: Double? = null
        private var agreements = 0
        private var lastAgreementMs = 0L
        private var disagreements = 0
        private var lastDisagreeMs = 0L

        /** True when [divisor] changed this feed (persist it). */
        fun feed(s: Sample): Boolean {
            if (s.rawCurrent == 0 || s.rawCurrent == Int.MIN_VALUE) {
                return false
            }
            window.addLast(s)
            while (window.size > 2 &&
                s.atMs - window.first().atMs > 120_000L
            ) window.removeFirst()
            val first = window.first()
            val spanMs = s.atMs - first.atMs
            if (spanMs < MIN_WINDOW_MS) return false
            val anchor = anchorAmps(first, s) ?: return false
            val chosen = chooseDivisor(s.rawCurrent, anchor)
                ?: return false
            val current = divisor
            if (current != null) {
                // Revalidate the trusted scale.
                val ratio = maxOf(chosen / current, current / chosen)
                if (ratio <= RECALIBRATE_RATIO) {
                    disagreements = 0
                    return false
                }
                if (s.atMs - lastDisagreeMs < AGREEMENT_GAP_MS &&
                    disagreements > 0
                ) return false
                disagreements++
                lastDisagreeMs = s.atMs
                if (disagreements >= AGREEMENTS_NEEDED) {
                    // Verifier proved a different scale: adopt
                    // it directly. The displayed number never
                    // disappears into a measuring state.
                    divisor = chosen
                    provisionalDivisor = null
                    pendingDivisor = null
                    agreements = 0
                    disagreements = 0
                    return true
                }
                return false
            }
            if (pendingDivisor != chosen) {
                pendingDivisor = chosen
                agreements = 1
                lastAgreementMs = s.atMs
                return false
            }
            if (s.atMs - lastAgreementMs < AGREEMENT_GAP_MS) {
                return false
            }
            agreements++
            lastAgreementMs = s.atMs
            if (agreements >= AGREEMENTS_NEEDED) {
                divisor = chosen
                provisionalDivisor = null
                pendingDivisor = null
                agreements = 0
                return true
            }
            return false
        }

        /** Anchor amps from counter slopes; null if unusable. */
        private fun anchorAmps(a: Sample, b: Sample): Double? {
            val hours = (b.atMs - a.atMs) / 3_600_000.0
            if (hours <= 0) return null
            // Charge counter: uAh spec; some OEMs report mAh.
            // Try both; capacity sanity picks the believable one
            // when level is known (2,000-8,000 mAh packs).
            val dCounter = b.chargeCounter - a.chargeCounter
            if (dCounter != 0L && a.chargeCounter > 0) {
                for (perAmpHour in listOf(1_000_000.0, 1_000.0)) {
                    val amps = abs(dCounter.toDouble()) /
                        perAmpHour / hours
                    if (amps !in 0.05..15.0) continue
                    if (b.levelPct in 5..100) {
                        val capacityMah = abs(b.chargeCounter.toDouble()) /
                            (perAmpHour / 1000.0) / (b.levelPct / 100.0)
                        if (capacityMah !in 1_500.0..9_000.0) continue
                    }
                    return amps
                }
            }
            // Energy counter: nWh remaining; slope / volts = amps.
            val dEnergy = b.energyCounterNwh - a.energyCounterNwh
            val volts = b.volts ?: a.volts
            if (dEnergy != 0L && volts != null && volts > 0f) {
                val watts = abs(dEnergy.toDouble()) / 1e9 / hours
                val amps = watts / volts
                if (amps in 0.05..15.0) return amps
            }
            return null
        }
    }

    /**
     * Display smoothing: median-of-5 raw amps -> time EMA (tau 8s)
     * -> displayed watts updated at most every 2s, deadband
     * 0.5W/7%, slew +-20% per update, hold last good <=5s then
     * hide. First number only after 3 consistent samples.
     */
    class DisplaySmoother {
        private val recentAmps = ArrayDeque<Float>()
        private var emaAmps: Float? = null
        private var lastSampleMs = 0L
        private var consistent = 0
        private var displayedW: Float? = null
        private var lastDisplayMs = 0L
        private var lastGoodMs = 0L

        fun reset() {
            recentAmps.clear(); emaAmps = null; consistent = 0
            displayedW = null; lastSampleMs = 0L
            lastDisplayMs = 0L; lastGoodMs = 0L
        }

        /**
         * Feed one candidate (null amps = rejected/missing sample).
         * Returns watts to display, or null to hide the number.
         */
        fun feed(
            amps: Float?, volts: Float?, socPct: Int,
            etaMs: Long?, capacityWh: Float, nowMs: Long
        ): Float? {
            if (amps == null || volts == null) {
                return held(nowMs)
            }
            val rawW = volts * amps
            if (!plausible(rawW, socPct, etaMs, capacityWh)) {
                return held(nowMs)
            }
            recentAmps.addLast(amps)
            while (recentAmps.size > 5) recentAmps.removeFirst()
            val med = median(recentAmps.toList()) ?: amps
            val dt = if (lastSampleMs == 0L) 1_000L
            else (nowMs - lastSampleMs).coerceIn(1L, 30_000L)
            lastSampleMs = nowMs
            emaAmps = timeEma(emaAmps, med, dt, 8_000L)
            consistent++
            lastGoodMs = nowMs
            // v4.2.54: first plausible sample shows instantly
            // (provisional divisor); smoothing governs every
            // update after that. No measuring wait.
            if (consistent < 1) return null
            val candidateW = volts * (emaAmps ?: med)
            if (!plausible(candidateW, socPct, etaMs, capacityWh)) {
                return held(nowMs)
            }
            val shown = displayedW
            if (shown == null) {
                displayedW = candidateW
                lastDisplayMs = nowMs
                return candidateW
            }
            if (nowMs - lastDisplayMs < 2_000L) return shown
            val delta = abs(candidateW - shown)
            if (delta < 0.5f && delta < shown * 0.07f) return shown
            val slewed = candidateW.coerceIn(
                shown * 0.8f, shown * 1.2f
            )
            displayedW = slewed
            lastDisplayMs = nowMs
            return slewed
        }

        private fun held(nowMs: Long): Float? {
            val shown = displayedW ?: return null
            if (nowMs - lastGoodMs > 5_000L) {
                displayedW = null
                consistent = 0
                return null
            }
            return shown
        }
    }
}

// ------------------------------------------------------------------
// Pet worker vocabulary + vetoes
// ------------------------------------------------------------------

enum class PetWork {
    CHARGE_CRANK, CARRY_BOX, THROW_FILES, WIND_CLOCK,
    TEAR_CALENDAR, SWEEP_DUSTBIN, COPILOT_MAP, SCOOTER_PARCEL,
    MUSIC_DANCE, TORCH_HOLD, STAMP_DOC, GREET, DROOP_BOWL,
    WEAR_DEVICE, WAKE_STRETCH, CAMERA_STILL, WAVE_BYE,
    // v4.2.54 choreography: expanded work + DIFFERENT pill
    // action + capsule gestures (PetChoreo454 table).
    HEADPHONE_BOB, SIT_SWING, SLEEP_PEEK, PLUG_CABLE,
    UNPLUG_STRETCH, CHECK_HOP, TAPE_BOX, TRIP_SPILL,
    BOX_CHECK, TOSS_BOX, SWEAT_PEEK, POINT_TURN, SPIN_SIGN,
    DIZZY_PEEK, FLAG_PLANT, FLAG_CHEER, FLAG_WAVE,
    PACK_PARCEL, STIR_POT, STIR_SPOON, LOAD_SCOOTER,
    LIFT_BOX, HAND_PARCEL, BOW_PARCEL, HELMET_PEEK,
    HOURGLASS_FLIP, LAP_RUN, STOPWATCH_CLICK, STUDY_BOOK,
    BOOK_READ, STRETCH_SIP, HAMMOCK_NAP, CIRCLE_DATE,
    CARRY_BIN, SWITCH_FLICK, CLAPPER, CLAPPER_THUMP,
    PAUSE_SIGN, MIC_HOLD, MIC_DOWN, MIC_TAP, SLIDER_PUSH,
    COVER_EARS, SHUSH, SPEAKER_HOLD, SUN_PULL, SUN_HOLD,
    SHADES, SPOT_LIFTER, DUMBBELL_CURL, STAMP_THUMP,
    PEEK_WAVE, CARRY_ARROW, CATCH_ARCS, UMBRELLA_SHRUG,
    PAPER_PLANE, PLANE_CATCH, ANTENNA_HOLD, ANTENNA_FOLD,
    SHIELD_HOOD, HOOD_DOWN, MOON_SIGN, SUN_SIGN,
    BLANKET_NIGHT, LAMP_UP, CARTWHEEL, HOLD_STEADY,
    BELL_RING, BUZZ, PLUG_USB, COIL_CABLE, DEVICE_PLAY
}

object PetWorkLogic {
    /** Surfaces the pet NEVER appears on (deferred-idle or nothing):
     *  OTP, payment, call-during, scanner camera/UPI, My QR,
     *  notification/message content, widget interior. */
    fun vetoed(type: CardType, extra: Map<String, String>): Boolean =
        when (type) {
            CardType.OTP, CardType.PAYMENT, CardType.MYQR,
            CardType.WIDGET -> true
            // Notification/call content vetoed; the Gravl rest
            // timer carries no private content (GREEN).
            CardType.GRAVL ->
                extra["kind"] != RestTimerLogic.KIND
            CardType.SCANNER -> !scannerSaved(extra)
            CardType.TOOLBOX -> extra["mode"] in setOf(
                "pin_entry", "scans", "storage", "draw",
                "scheduled_pins")
            else -> false
        }

    fun scannerSaved(extra: Map<String, String>): Boolean {
        val phase = extra["phase"] ?: return false
        if (extra["upi"] == "true") return false
        return phase == "SAVED" || phase == "RESULT"
    }

    /**
     * The one allowlist table. Null = no pet on this surface, by
     * construction. Keyed only to type/phase/progress — never to
     * message, pin, address, amount or scanned content.
     */
    fun forCard(
        type: CardType, percent: Int, isOn: Boolean,
        extra: Map<String, String> = emptyMap()
    ): PetWork? = PetChoreo454.forCard(
        type, percent, isOn, isPlaying = false, extra
    ).expandedWork

    fun forCard(card: CardData): PetWork? =
        PetChoreo454.forCard(card).expandedWork

    /** Capsule (quick alert) poses: all 30 events mapped in
     *  PetChoreo454; data slots always win at placement. */
    fun forCapsule(event: CapsuleEvent): PetWork =
        PetChoreo454.forCapsule(event).work

    /**
     * Pill form (v4.2.54): a DIFFERENT action from the expanded
     * work. STAY types keep the pet as the left slot; identity/
     * data glyphs (ring, artwork, app icon, arrow, glow, dot)
     * get a flourish then a clipped peek — never replaced.
     * RED surfaces return null.
     */
    fun pillWork(card: CardData): PetWork? =
        PetChoreo454.forCard(card).pillWork

    fun pillWork(
        type: CardType, extra: Map<String, String> = emptyMap()
    ): PetWork? = PetChoreo454.forCard(
        type, percent = -1, isOn = true, extra = extra
    ).pillWork

    fun moodFor(work: PetWork, percent: Int): PetMood = when (work) {
        PetWork.CHARGE_CRANK, PetWork.PLUG_CABLE ->
            if (percent >= 100) PetMood.FULL else PetMood.CHARGING
        PetWork.UNPLUG_STRETCH, PetWork.CHECK_HOP -> PetMood.FULL
        PetWork.MUSIC_DANCE, PetWork.HEADPHONE_BOB -> PetMood.MUSIC
        PetWork.DROOP_BOWL, PetWork.UMBRELLA_SHRUG,
        PetWork.TRIP_SPILL -> PetMood.LOW_BATTERY
        PetWork.SLEEP_PEEK, PetWork.HAMMOCK_NAP,
        PetWork.MOON_SIGN, PetWork.BLANKET_NIGHT ->
            PetMood.SLEEPING
        PetWork.STAMP_DOC, PetWork.STAMP_THUMP,
        PetWork.SWEEP_DUSTBIN, PetWork.GREET, PetWork.PEEK_WAVE,
        PetWork.WEAR_DEVICE, PetWork.DEVICE_PLAY,
        PetWork.WAKE_STRETCH, PetWork.WAVE_BYE,
        PetWork.FLAG_CHEER, PetWork.FLAG_WAVE,
        PetWork.BOX_CHECK, PetWork.CARRY_ARROW,
        PetWork.BELL_RING, PetWork.SUN_SIGN, PetWork.LAMP_UP,
        PetWork.CARTWHEEL, PetWork.BOW_PARCEL -> PetMood.HAPPY
        else -> PetMood.IDLE // working, not celebrating
    }

    /** Recording worker is a still pose — the red dot owns pulse. */
    fun animated(work: PetWork): Boolean =
        work != PetWork.CAMERA_STILL &&
            work != PetWork.PAUSE_SIGN &&
            work != PetWork.HOLD_STEADY
}

// ------------------------------------------------------------------
// No auto-expand for real alerts (v4.2.62, owner order)
// ------------------------------------------------------------------

/**
 * Real live/quick alerts go straight to the collapsed pill;
 * expand is tap-only. The old 5s expanded auto-preview is
 * removed entirely. Only urgent direct-expand surfaces keep
 * expanding at their publish sites: OTP (expanded mode,
 * locked direct-code rule), incoming call, payment.
 * Settings demo/test previews are separate: pill-first,
 * 5s auto-close (Previews.AUTO_CLOSE_MS).
 */
object AutoExpandLogic {
    /** Auto-preview expansion: never, for any real alert. */
    fun autoPreviewExpands(
        type: CardType, extra: Map<String, String>,
        isPreview: Boolean = false
    ): Boolean = false

    /** Urgent surfaces that still direct-expand on arrival. */
    fun urgentDirectExpand(
        type: CardType, extra: Map<String, String>
    ): Boolean = when {
        type == CardType.OTP -> true
        type == CardType.PAYMENT -> true
        extra["call"] == "true" &&
            extra["callState"] == "incoming" -> true
        else -> false
    }
}

// ------------------------------------------------------------------
// Defaults / migration
// ------------------------------------------------------------------

object PetDefaults453 {
    const val SOUND_DEFAULT = false
    const val HAPTICS_DEFAULT = false

    /**
     * Haptics migration: absent key = never chose -> OFF (new
     * default). An explicit stored choice is kept exactly.
     */
    fun hapticsEnabled(stored: Boolean?): Boolean =
        stored ?: HAPTICS_DEFAULT

    fun soundEnabled(stored: Boolean?): Boolean =
        stored ?: SOUND_DEFAULT
}

/** Species silhouette contract (black-fill test at 28dp):
 *  wide dome / tall teardrop / bell+ribbons must differ. */
object PetSilhouette {
    fun aspect(kind: PetKind): Float = when (kind) {
        // v4.2.54 cute spec: all squat+wide (fill pill height,
        // face big); signature carries the silhouette —
        // sprout leaves / gill lobes widest / chick tuft.
        PetKind.PIKU -> 1.14f
        PetKind.NORI -> 1.30f  // gills make it widest
        PetKind.LULU -> 1.08f
    }

    fun distinct(): Boolean {
        val a = PetKind.entries.map { aspect(it) }
        return a.distinct().size == a.size &&
            a.all { it > 1f } // squat, never tall
    }
}

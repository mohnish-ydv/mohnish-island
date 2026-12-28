package com.mohnish.island

import android.Manifest
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.bluetooth.BluetoothProfile
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.net.TrafficStats
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import android.os.BatteryManager
import android.os.Handler
import android.os.Looper
import android.provider.CalendarContract
import android.provider.Settings
import androidx.compose.ui.graphics.Color
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.util.concurrent.Executors
import kotlin.math.roundToInt

/** Battery / charging source. Plug state trusts the broadcast action
 *  over the sticky intent (BatteryGate) — the v4.0.1 "pill late" race. */
object BatterySource {
    private var chargeCount = -1
    private var wasCharging: Boolean? = null
    private var lowLatch = 0
    private var receiver: BroadcastReceiver? = null
    private val handler = Handler(Looper.getMainLooper())
    @Volatile var level = 0; private set
    @Volatile var charging = false; private set
    @Volatile var voltageText = ""; private set
    @Volatile var wattsText = ""; private set
    @Volatile var ampsText = ""; private set
    @Volatile var tempText = ""; private set
    @Volatile var tempCText = ""; private set
    @Volatile var wattsCalibrated = false; private set
    /** v4.2.54: true while watts ride the provisional divisor
     *  (background verifier still proving the scale). */
    @Volatile var wattsProvisional = false; private set
    @Volatile var remainText = ""; private set
    // v4.2.3 live charging stats (FIX423-SWIPE §7).
    private var appContext: Context? = null
    @Volatile private var statsVisible = false
    // v4.2.53 honest wattage: measured divisor + display
    // smoothing. No magnitude guessing, no dumpsys/Shizuku path.
    private var calibrator: WattageLogic.Calibrator? = null
    private val wattSmoother = WattageLogic.DisplaySmoother()
    private var plugLevel = -1
    private var lastVoltageRaw = 0
    private var voltageQuantumMv = 0
    private var lastStatsLogMs = 0L
    private var lastScaleKey = ""
    private var unavailableLogged = false
    private var lastPublishedStatsKey = ""
    private var lastStatsPollErrorMs = 0L
    private var plugAtMs = 0L
    private var plugPollUntilMs = 0L
    private var lastPlugEventMs = 0L
    private var lastPlugEventConnected: Boolean? = null
    private var smoothedRemainMs: Long? = null
    // Opt Fix 13: last BATTERY_CHANGED intent + remain cache.
    private var lastBatteryIntent: Intent? = null
    private var cachedRemainMs: Long = -1L
    private var cachedRemainAtMs: Long = 0L

    private val statsPoll = object : Runnable {
        override fun run() {
            val app = appContext ?: return
            // Throwable guard + finally repost (v446 P0-4):
            // one throw (incl. type-unsafe pref read) must
            // neither crash the process nor kill the poll
            // chain while the stats card is visible.
            var repost = true
            try {
                // Watchdog: poll while the card is open OR in
                // the 90s post-plug verifier window (v454);
                // never unplugged / master off.
                if (!ProvisionalWattage454.shouldPoll(
                        charging, Prefs.masterEnabled,
                        Prefs.integrationEnabled("charging"),
                        statsVisible, plugAtMs,
                        System.currentTimeMillis())
                ) {
                    statsVisible = false
                    plugPollUntilMs = 0L
                    repost = false
                    DiagLog.log(
                        DiagLog.SOURCE,
                        "chargeStats poll stop " +
                            "reason=watchdog charging=$charging"
                    )
                    return
                }
                update(app, fromStatsPoll = true)
            } catch (t: Throwable) {
                val now = System.currentTimeMillis()
                if (now - lastStatsPollErrorMs >= 60_000L) {
                    lastStatsPollErrorMs = now
                    try {
                        DiagLog.log(
                            DiagLog.SOURCE,
                            "chargeStats poll FAILED " +
                                t.javaClass.simpleName
                        )
                    } catch (ignored: Throwable) { }
                }
            } finally {
                if (repost && (statsVisible ||
                        System.currentTimeMillis() <
                        plugPollUntilMs)
                ) {
                    handler.postDelayed(this, 1000)
                }
            }
        }
    }

    /** Expanded stack contains the charging card (condensed counts). */
    fun setStatsVisible(visible: Boolean, reason: String) {
        if (visible == statsVisible) return
        statsVisible = visible
        DiagLog.log(
            DiagLog.SOURCE,
            "chargeStats poll ${if (visible) "start" else "stop"} reason=$reason"
        )
        handler.removeCallbacks(statsPoll)
        // Collapsing inside the 90s plug window keeps the
        // verifier polling; it stops itself at the window end.
        if (visible ||
            System.currentTimeMillis() < plugPollUntilMs
        ) handler.post(statsPoll)
    }

    /** Start the 90s post-plug verifier poll (v454). */
    private fun startPlugPoll(nowMs: Long) {
        plugPollUntilMs = nowMs +
            ProvisionalWattage454.PLUG_POLL_MS
        DiagLog.log(DiagLog.SOURCE,
            "chargeStats plugPoll start windowMs=" +
                ProvisionalWattage454.PLUG_POLL_MS)
        handler.removeCallbacks(statsPoll)
        handler.post(statsPoll)
    }

    fun start(context: Context) {
        val app = context.applicationContext
        appContext = app
        Prefs.init(app)
        if (receiver != null) {
            // Already registered: still re-query, so integration
            // re-enable / anchor restart while already charging shows
            // the pill now instead of at the next BATTERY_CHANGED.
            DiagLog.log(
                DiagLog.SOURCE,
                "battery start re-query charging=$charging level=$level"
            )
            update(app)
            return
        }
        val newReceiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context, intent: Intent) =
                safeCallback("batteryReceiver") { onReceiveInner(c, intent) }
            private fun onReceiveInner(c: Context, intent: Intent) {
                when (intent.action) {
                    Intent.ACTION_POWER_CONNECTED -> {
                        // Plug flicker debounce: an opposite
                        // toggle inside 450ms is contact noise.
                        val now = System.currentTimeMillis()
                        if (lastPlugEventConnected == false &&
                            !ChargingCinemaLogic.plugAccepted(
                                lastPlugEventMs, now)
                        ) return
                        lastPlugEventConnected = true
                        lastPlugEventMs = now
                        OverlayController.attach(app)
                        update(app, forcePlug = true)
                        OverlayController.refreshVisibility()
                        // Belt-and-braces retries if sticky data lags.
                        handler.postDelayed({ update(app, forcePlug = true) }, 300)
                        handler.postDelayed({ update(app) }, 1500)
                        // StandBy fallback: plugged in while
                        // locked/screen-off and the system
                        // dream is not configured.
                        handler.postDelayed({
                            StandByActivation
                                .maybeFallbackLaunch(app)
                        }, 1200)
                    }
                    Intent.ACTION_POWER_DISCONNECTED -> {
                        val now = System.currentTimeMillis()
                        if (lastPlugEventConnected == true &&
                            !ChargingCinemaLogic.plugAccepted(
                                lastPlugEventMs, now)
                        ) return
                        lastPlugEventConnected = false
                        lastPlugEventMs = now
                        update(app, forceUnplug = true)
                        handler.postDelayed({ update(app, forceUnplug = true) }, 300)
                    }
                    Intent.ACTION_SCREEN_OFF -> {
                        // Owner case: already charging, lock
                        // timeout turns screen off -> StandBy
                        // fallback opens over the lock screen
                        // when the dream cannot run.
                        handler.postDelayed({
                            StandByActivation
                                .maybeFallbackLaunch(app)
                        }, 900)
                    }
                    Intent.ACTION_BATTERY_CHANGED -> update(app, intent)
                }
            }
        }
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_BATTERY_CHANGED)
            addAction(Intent.ACTION_POWER_CONNECTED)
            addAction(Intent.ACTION_POWER_DISCONNECTED)
            addAction(Intent.ACTION_SCREEN_OFF)
        }
        try {
            app.registerReceiver(newReceiver, filter)
            // Latch only after success: a throw retries on next start
            // instead of disabling charging detection for the process.
            receiver = newReceiver
            DiagLog.log(DiagLog.SOURCE, "battery receiver registered")
        } catch (e: Exception) {
            DiagLog.log(
                DiagLog.SOURCE,
                "battery register FAILED ${e.javaClass.simpleName} " +
                    "(will retry on next start)"
            )
        }
        update(app)
    }

    fun refresh(context: Context) = update(context.applicationContext)

    private fun update(
        context: Context,
        batteryIntent: Intent? = null,
        forcePlug: Boolean = false,
        forceUnplug: Boolean = false,
        fromStatsPoll: Boolean = false
    ) {
        Prefs.init(context)
        appContext = context.applicationContext
        if (batteryIntent != null) lastBatteryIntent = batteryIntent
        // Stats poll reuses the receiver-delivered intent instead
        // of a sticky-intent IPC every second; all other paths
        // query fresh exactly as before.
        val intent = batteryIntent
            ?: (if (fromStatsPoll) lastBatteryIntent else null)
            ?: context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            ?: return
        if (lastBatteryIntent == null) lastBatteryIntent = intent
        val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
        val plugged = intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0)
        val rawLevel = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
        level = if (rawLevel >= 0 && scale > 0) (rawLevel * 100 / scale).coerceIn(0, 100) else 0
        val rawVoltageExtra = intent.getIntExtra(BatteryManager.EXTRA_VOLTAGE, 0)
        val tempC = intent.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) / 10f

        val decision = BatteryGate.decide(
            wasCharging = wasCharging,
            chargeCount = chargeCount,
            plugged = plugged > 0,
            statusChargingOrFull = status == BatteryManager.BATTERY_STATUS_CHARGING ||
                status == BatteryManager.BATTERY_STATUS_FULL,
            forcePlug = forcePlug,
            forceUnplug = forceUnplug,
            integrationEnabled = Prefs.integrationEnabled("charging") && Prefs.masterEnabled
        )
        val prevCharging = wasCharging
        chargeCount = decision.chargeCount
        wasCharging = decision.isCharging
        charging = decision.isCharging
        if (prevCharging != decision.isCharging) {
            DiagLog.log(
                DiagLog.SOURCE,
                if (decision.isCharging) {
                    "battery plug connected level=$level " +
                        "-> showCard=${decision.showCard}"
                } else {
                    "battery unplug level=$level -> removeCard"
                }
            )
        }

        // Plug epoch (FIX424-LIVE-DISMISS §5.3): first observation
        // already charging seeds without increment; plug-type
        // change while charging counts as a replug.
        LiveHide.init(context)
        if (decision.isCharging) {
            val lastPlug = SuppressionStore.lastPlugType()
            if (prevCharging == null) {
                SuppressionStore.setLastPlugType(plugged)
            } else if (prevCharging == false) {
                SuppressionStore.bumpEpoch("charging")
                SuppressionStore.setLastPlugType(plugged)
                LiveHide.clear("charging", "replug")
            } else if (plugged != 0 && lastPlug != 0 &&
                plugged != lastPlug
            ) {
                SuppressionStore.bumpEpoch("charging")
                SuppressionStore.setLastPlugType(plugged)
                LiveHide.clear("charging", "plugTypeChange")
            } else if (plugged != 0) {
                SuppressionStore.setLastPlugType(plugged)
            }
        } else if (prevCharging == true) {
            LiveHide.clear("charging", "unplug")
            SuppressionStore.setLastPlugType(0)
        }

        if (level > 20) lowLatch = 0
        if (!decision.isCharging) {
            val threshold = when {
                level <= 5 -> 5
                level <= 10 -> 10
                level <= 20 -> 20
                else -> 0
            }
            if (threshold != 0 && (lowLatch == 0 || threshold < lowLatch)) {
                lowLatch = threshold
                val event = when (threshold) {
                    5 -> CapsuleEvent.LOW_BATTERY_5
                    10 -> CapsuleEvent.LOW_BATTERY_10
                    else -> CapsuleEvent.LOW_BATTERY_20
                }
                IslandState.showCapsule(CapsuleData(event, "Low Battery $level%"))
            }
        }

        val bm = context.getSystemService(BatteryManager::class.java)
        val nowMs = System.currentTimeMillis()
        if (prevCharging != true && decision.isCharging) {
            plugAtMs = nowMs
            smoothedRemainMs = null
            // Lock wake (default OFF): brief, dim, never
            // blocks unlock. No-op when unlocked/disabled.
            if (prevCharging == false) {
                ChargingLockActivity.maybeShow(context, level)
            }
            unavailableLogged = false
            wattSmoother.reset()
            plugLevel = level
            startPlugPoll(nowMs)
        }
        if (!decision.isCharging) {
            wattSmoother.reset()
            plugLevel = -1
            plugPollUntilMs = 0L
            wattsText = ""; ampsText = ""
            wattsProvisional = false
            if (statsVisible) setStatsVisible(false, "unplug")
        }
        // Voltage: documented mV extra only (dual-cell ok).
        // No dumpsys/Shizuku fallback — Shizuku is one-time only.
        val voltage = ChargingStatsLogic.voltage(rawVoltageExtra)
        val voltageSource = if (voltage.volts != null) "intent" else "none"
        if (rawVoltageExtra > 0 && lastVoltageRaw > 0 &&
            rawVoltageExtra != lastVoltageRaw
        ) {
            val diff = kotlin.math.abs(rawVoltageExtra - lastVoltageRaw)
            if (voltageQuantumMv == 0 || diff < voltageQuantumMv) {
                voltageQuantumMv = diff
            }
        }
        if (rawVoltageExtra > 0) lastVoltageRaw = rawVoltageExtra
        val displayVoltage = ChargingStatsLogic.Voltage(
            voltage.volts, voltage.scale,
            WattageLogic.voltageDecimals(voltageQuantumMv))

        // Current: calibrated divisor only. Feed the calibrator
        // every sample (broadcast + 1Hz expanded poll); the
        // charge/energy counter slope proves the unit scale.
        val bm2 = bm
        fun intProp(prop: Int): Int = try {
            bm2?.getIntProperty(prop) ?: Int.MIN_VALUE
        } catch (e: Exception) { Int.MIN_VALUE }
        fun longProp(prop: Int): Long = try {
            bm2?.getLongProperty(prop) ?: Long.MIN_VALUE
        } catch (e: Exception) { Long.MIN_VALUE }
        val rawCurrentNow = intProp(
            BatteryManager.BATTERY_PROPERTY_CURRENT_NOW)
        val rawCurrentAvg = intProp(
            BatteryManager.BATTERY_PROPERTY_CURRENT_AVERAGE)
        val chargeCounter = longProp(
            BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER)
        val energyCounter = longProp(
            BatteryManager.BATTERY_PROPERTY_ENERGY_COUNTER)
        if (calibrator == null) {
            val device = android.os.Build.MODEL + "|" +
                android.os.Build.FINGERPRINT.hashCode()
            val persisted = if (Prefs.chargingDivisorDevice == device)
                Prefs.chargingCurrentDivisor.toDouble()
                    .takeIf { it in WattageLogic.DIVISORS }
            else null
            calibrator = WattageLogic.Calibrator(persisted)
        }
        val cal = calibrator!!
        if (decision.isCharging) {
            val changed = cal.feed(WattageLogic.Sample(
                atMs = nowMs,
                rawCurrent = if (rawCurrentNow != Int.MIN_VALUE &&
                    rawCurrentNow != 0) rawCurrentNow else rawCurrentAvg,
                chargeCounter = chargeCounter,
                energyCounterNwh = energyCounter,
                levelPct = level,
                volts = displayVoltage.volts))
            if (changed) {
                val device = android.os.Build.MODEL + "|" +
                    android.os.Build.FINGERPRINT.hashCode()
                Prefs.chargingDivisorDevice = device
                Prefs.chargingCurrentDivisor =
                    cal.divisor?.toLong() ?: 0L
                DiagLog.log(DiagLog.SOURCE,
                    "chargeStats divisor=${cal.divisor} " +
                        "calibrated=${cal.calibrated}")
            }
        }
        wattsCalibrated = cal.calibrated
        var current = ChargingStatsLogic.current(
            rawCurrentNow, rawCurrentAvg, cal.effectiveDivisor)
        var currentSource = current.source
        var currentScale = current.scale
        var amps = current.amps
        // Learned capacity for the ETA cross-check gate.
        val capacityWh = if (chargeCounter > 0 && level in 5..100 &&
            displayVoltage.volts != null
        ) {
            val capMah = chargeCounter / 1000.0 / (level / 100.0)
            if (capMah in 1500.0..9000.0)
                (capMah / 1000.0 * displayVoltage.volts).toFloat()
            else 0f
        } else 0f
        val usingMore = decision.isCharging && plugLevel >= 0 &&
            level <= plugLevel - 2
        // ETA first (gate input), computed below via remainMs;
        // watts display smoothing runs after remainText. Placeholder
        // values are replaced there before publishing.
        var watts: Float? = null
        voltageText = ChargingStatsLogic.formatVoltage(displayVoltage)
        tempText = WattageLogic.formatTemp(
            tempC.takeIf { WattageLogic.tempValid(it) })
        tempCText = if (WattageLogic.tempValid(tempC))
            tempC.toString() else ""
        // Minute-granularity text: compute at most every 10s.
        val remainMs = if (nowMs - cachedRemainAtMs < 10_000L &&
            cachedRemainAtMs != 0L
        ) cachedRemainMs else try {
            (bm?.computeChargeTimeRemaining() ?: -1L).also {
                cachedRemainMs = it
                cachedRemainAtMs = nowMs
            }
        } catch (e: Exception) { -1L }
        smoothedRemainMs = ChargingCinemaLogic.smoothEta(
            smoothedRemainMs,
            remainMs.takeIf { it in 1..86_400_000L }
        )
        remainText = ChargingCinemaLogic.etaText(
            smoothedRemainMs, level
        )
        // v4.2.54 instant watts: no verified divisor yet ->
        // pick the provisional divisor on this first sample
        // (plausibility-gated, ~ label). The calibrator keeps
        // verifying in the background and swaps the scale
        // seamlessly if it proves a different one. There is
        // no measuring state anymore.
        if (decision.isCharging &&
            cal.effectiveDivisor == null
        ) {
            val rawForScale =
                if (rawCurrentNow != Int.MIN_VALUE &&
                    rawCurrentNow != 0
                ) rawCurrentNow else rawCurrentAvg
            val provisional =
                ProvisionalWattage454.provisionalDivisor(
                    rawForScale, displayVoltage.volts, level,
                    smoothedRemainMs, capacityWh,
                    priorDivisor = Prefs.chargingCurrentDivisor
                        .toDouble()
                        .takeIf { it in WattageLogic.DIVISORS })
            if (provisional != null) {
                cal.setProvisional(provisional)
                current = ChargingStatsLogic.current(
                    rawCurrentNow, rawCurrentAvg, provisional)
                currentSource = current.source
                currentScale = "provisional"
                amps = current.amps
                DiagLog.log(DiagLog.SOURCE,
                    "chargeStats provisionalDivisor=" +
                        "$provisional raw=$rawForScale " +
                        "level=$level")
            }
        }
        wattsProvisional = cal.provisional
        watts = if (decision.isCharging && !usingMore) {
            wattSmoother.feed(
                amps = amps, volts = displayVoltage.volts,
                socPct = level, etaMs = smoothedRemainMs,
                capacityWh = capacityWh, nowMs = nowMs)
        } else {
            if (usingMore) wattSmoother.reset()
            null
        }
        wattsText = WattageLogic.formatWatts(watts)
        ampsText = if (watts != null) WattageLogic.formatAmps(amps)
        else ""

        // Raw-value proof (FIX423-SWIPE §7.4): plug, scale/source
        // change, then every 10s while polling. Never per-tick spam.
        val scaleKey = "${displayVoltage.scale}|$voltageSource|" +
            "$currentSource|$currentScale"
        if (decision.isCharging &&
            (prevCharging != decision.isCharging || scaleKey != lastScaleKey ||
                lastStatsLogMs == 0L ||
                (statsVisible && nowMs - lastStatsLogMs >= 10_000))
        ) {
            lastScaleKey = scaleKey
            lastStatsLogMs = nowMs
            DiagLog.log(
                DiagLog.SOURCE,
                "chargeStats rawVoltageExtra=$rawVoltageExtra " +
                    "voltageScale=${displayVoltage.scale} " +
                    "voltageV=${displayVoltage.volts?.let {
                        String.format(Locale.US, "%.2f", it)
                    } ?: "none"} voltageSource=$voltageSource " +
                    "rawCurrentNow=$rawCurrentNow rawCurrentAvg=$rawCurrentAvg " +
                    "currentSource=$currentSource currentScale=$currentScale " +
                    "currentA=${amps?.let {
                        String.format(Locale.US, "%.3f", it)
                    } ?: "none"} divisor=${cal.effectiveDivisor} " +
                    "provisional=${cal.provisional} " +
                    "calibrated=${cal.calibrated} watts=${watts?.let {
                        String.format(Locale.US, "%.1f", it)
                    } ?: "none"} level=$level plugged=$plugged " +
                    "status=$status tempC=${String.format(Locale.US, "%.1f", tempC)}"
            )
        }
        if (decision.isCharging && !unavailableLogged &&
            (displayVoltage.volts == null || watts == null) &&
            nowMs - plugAtMs > 6000
        ) {
            // Only after the ladder had a chance; still logged with
            // raw values so a blank is proven, never asserted.
            unavailableLogged = true
            DiagLog.log(
                DiagLog.SOURCE,
                "chargeStats unavailable reason=" +
                    when {
                        displayVoltage.volts == null ->
                            "voltage_raw_$rawVoltageExtra"
                        current.amps == null -> "current_sentinel"
                        else -> "watts_out_of_range"
                    } + " rawVoltageExtra=$rawVoltageExtra " +
                    "rawCurrentNow=$rawCurrentNow rawCurrentAvg=$rawCurrentAvg"
            )
        }

        // Never publish over / delete a charging preview.
        if (IslandState.hasPreview(CardType.CHARGING)) return

        if (!decision.showCard) {
            lastPublishedStatsKey = ""
            IslandState.removeType(CardType.CHARGING)
            return
        }
        val chargingSession = LiveHideLogic.sessionHash(
            "charging:${LiveHide.bootCount()}:" +
                SuppressionStore.epoch("charging")
        )
        if (!LiveHide.epochGate("charging", chargingSession)) {
            lastPublishedStatsKey = ""
            return
        }
        // Publish the displayed (quantised) stats so the card
        // updates live when a visible digit changes — the old
        // level|eta key froze watts between percent ticks.
        val statsKey = "$level|$remainText|$wattsText|" +
            "$voltageText|$ampsText|$tempText|$wattsCalibrated|" +
            "$wattsProvisional"
        if (statsKey == lastPublishedStatsKey &&
            IslandState.cardOf(CardType.CHARGING) != null
        ) return
        lastPublishedStatsKey = statsKey
        IslandState.upsertCard(
            CardData(
                type = CardType.CHARGING,
                title = "Charging",
                subtitle = remainText.ifBlank { "Charging" },
                percent = level,
                progress = level / 100f,
                isOn = true,
                extra = mapOf(
                    "remain" to remainText,
                    "eta" to remainText,
                    "wattsText" to wattsText,
                    "voltageText" to voltageText,
                    "ampsText" to ampsText,
                    "tempText" to tempText,
                    "calibrated" to wattsCalibrated.toString(),
                    "provisional" to wattsProvisional.toString(),
                    "usingMore" to usingMore.toString(),
                    "tempC" to tempC.toString(),
                    "speedWord" to WattageLogic.speedWord(watts),
                    "plugAtMs" to plugAtMs.toString(),
                    "liveSession" to chargingSession,
                    "liveState" to when { level < 20 -> "low"; level <= 50 -> "mid"; else -> "high" }
                )
            )
        )
    }
}


/**
 * Conflated single worker for slider writes: at most one
 * task running + one pending, latest pending wins. A drag
 * can never queue an IPC storm behind a slow write, and a
 * superseded write simply never runs.
 */
private class ConflatedWorker(private val name: String) {
    private val lock = Any()
    private var running = false
    private var pending: (() -> Unit)? = null

    fun submit(task: () -> Unit) {
        synchronized(lock) {
            pending = task
            if (running) return
            running = true
        }
        Thread({
            while (true) {
                val next = synchronized(lock) {
                    val t = pending
                    pending = null
                    if (t == null) running = false
                    t
                } ?: break
                try {
                    next()
                } catch (t: Throwable) {
                    DiagLog.log(
                        DiagLog.STATE,
                        "$name worker FAILED ${t.javaClass.simpleName}"
                    )
                }
            }
        }, name).start()
    }
}

/**
 * Volume + ringer profile, no-Shizuku rework.
 *
 * Crash/hang root causes removed: the main-thread adjust
 * loop (up to 162 IPC pairs at a 160-step stream), the
 * shell fallback, per-frame AudioManager writes, and
 * AudioManager/Shizuku IPC on tap + in composition.
 *
 * Contract now:
 * - Open is cache-atomic: [show] publishes one immutable
 *   [Snapshot] read, zero IPC; a throttled off-main refresh
 *   reconciles the open sheet if hardware truth differs.
 * - Slider writes are percent-quantised, coalesced
 *   latest-wins 50ms, applied on a conflated worker.
 * - Release/tap settle-verifies at 80/200/450ms, learns
 *   the step quantum (persisted), displays the settled
 *   percent. No adjust loop, no shell, ever.
 * - Silent via DND policy access; without it, a popup
 *   routes to the grant screen. [cachedSilentCapable] is
 *   the only thing composition may read.
 * - Every entry point is Throwable-guarded (a linkage
 *   error in diag must not take the sheet, or the phone,
 *   down) and diag is throttled.
 */
object VolumeSource {
    private val handler = Handler(Looper.getMainLooper())
    private val writeWorker = ConflatedWorker("volume-write")
    private val io = Executors.newSingleThreadExecutor { r ->
        Thread(r, "volume-io").apply { isDaemon = true }
    }

    /** Immutable cache; swapped atomically, never mutated. */
    data class Snapshot(
        val percent: Int,
        val ringer: Int,
        val silentCapable: Boolean,
        val maxStep: Int,
        val step: Int
    )

    @Volatile private var snapshot = Snapshot(
        percent = 70,
        ringer = VolumeLogic.MODE_NORMAL,
        silentCapable = Build.VERSION.SDK_INT < 35,
        maxStep = -1,
        step = -1
    )
    @Volatile private var quantumState = VolumeLogic.QuantumState()
    @Volatile private var prefsSeeded = false
    @Volatile private var weSetDnd = false

    private val coalescer =
        LatestWinsCoalescer<Int>(VolumeLogic.COALESCE_MS)
    private var flushRunnable: Runnable? = null
    @Volatile private var lastEmittedPercent = -1
    @Volatile private var writeGeneration = 0L
    private val selfVolume = SelfBroadcastSuppressor()
    private val selfRinger = SelfBroadcastSuppressor()
    @Volatile private var selfRingerFromSheet = false

    @Volatile private var lastRefreshMs = 0L
    @Volatile private var lastDiagMs = 0L
    @Volatile private var lastDiagKey = ""

    // Auto-hide state (generation-guarded, held by finger).
    @Volatile private var autoHideGeneration = 0L
    @Volatile private var autoHideDeadlineMs = 0L
    @Volatile private var interacting = false
    @Volatile private var interactingSinceMs = 0L
    private var autoHideRunnable: Runnable? = null

    fun isInteracting(): Boolean = interacting
    fun cachedSnapshot(): Snapshot = snapshot
    fun cachedPercent(): Int = snapshot.percent
    fun cachedRinger(): Int = snapshot.ringer

    /** Composition-safe: volatile read, zero IPC. */
    fun cachedSilentCapable(): Boolean = snapshot.silentCapable

    /** Throttled diag: same key at most once per 2s. */
    private fun diag(key: String, message: String) {
        val now = System.currentTimeMillis()
        if (key == lastDiagKey && now - lastDiagMs < 2_000L) return
        lastDiagKey = key
        lastDiagMs = now
        try {
            DiagLog.log(DiagLog.STATE, message)
        } catch (t: Throwable) { /* diag must never crash */ }
    }

    // ---------------- Cache reads (zero IPC) ----------------

    /** Cached percent; schedules a throttled truth refresh. */
    fun percent(context: Context): Int = try {
        refreshAsync(context)
        snapshot.percent
    } catch (t: Throwable) {
        snapshot.percent
    }

    /** Cached ringer mode; schedules a throttled refresh. */
    fun ringerMode(context: Context): Int = try {
        refreshAsync(context)
        snapshot.ringer
    } catch (t: Throwable) {
        snapshot.ringer
    }

    /** Card from one atomic snapshot read. Zero IPC. */
    fun card(
        context: Context,
        percentOverride: Int? = null,
        ringerOverride: Int? = null
    ): CardData {
        val snap = snapshot
        val pct = (percentOverride ?: snap.percent).coerceIn(0, 100)
        val mode = ringerOverride ?: snap.ringer
        return CardData(
            type = CardType.VOLUME,
            title = "Volume",
            subtitle = "$pct% volume",
            percent = pct,
            progress = pct / 100f,
            extra = mapOf("ringer" to mode.toString())
        )
    }

    /** Open from cache atomically; refresh reconciles after. */
    fun show(context: Context) {
        try {
            val app = context.applicationContext
            IslandState.upsertCard(card(app))
            IslandState.setSheet(CardType.VOLUME)
            IslandState.bringToTop(CardType.VOLUME)
            IslandState.setExpanded(true)
            pokeAutoHide()
            refreshAsync(app, reconcileSheet = true, force = true)
        } catch (t: Throwable) {
            diag("show", "volume show FAILED ${t.javaClass.simpleName}")
        }
    }

    // ---------------- Off-main truth refresh ----------------

    fun refreshAsync(
        context: Context,
        reconcileSheet: Boolean = false,
        force: Boolean = false
    ) {
        try {
            val now = System.currentTimeMillis()
            if (!force && now - lastRefreshMs < 800L) return
            lastRefreshMs = now
            val app = context.applicationContext
            io.execute {
                try {
                    refreshNow(app, reconcileSheet)
                } catch (t: Throwable) {
                    diag(
                        "refresh",
                        "volume refresh FAILED ${t.javaClass.simpleName}"
                    )
                }
            }
        } catch (t: Throwable) { /* cache stands */ }
    }

    /** Worker-thread only: the one place geometry is read. */
    private fun refreshNow(app: Context, reconcileSheet: Boolean) {
        seedPrefs(app)
        val am = app.getSystemService(AudioManager::class.java)
            ?: return
        val max = VolumeLogic.freshMaxStep(
            snapshot.maxStep,
            try {
                am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
            } catch (t: Throwable) { -1 }
        )
        val step = try {
            am.getStreamVolume(AudioManager.STREAM_MUSIC)
        } catch (t: Throwable) { -1 }
        val ringer = try {
            am.ringerMode
        } catch (t: Throwable) { snapshot.ringer }
        val capable = VolumeLogic.silentCapable(
            Build.VERSION.SDK_INT, policyAccess(app)
        )
        val before = snapshot
        val next = Snapshot(
            percent = if (interacting) before.percent
            else if (step >= 0) {
                VolumeLogic.percentForStep(step, max)
            } else before.percent,
            ringer = ringer,
            silentCapable = capable,
            maxStep = max,
            step = if (interacting) before.step
            else if (step >= 0) step else before.step
        )
        snapshot = next
        persist(app)
        if (reconcileSheet && next != before) {
            handler.post {
                try {
                    if (IslandState.state.value.sheet ==
                        CardType.VOLUME && !interacting
                    ) {
                        IslandState.upsertCard(card(app))
                    }
                } catch (t: Throwable) { /* sheet gone */ }
            }
        }
    }

    private fun policyAccess(app: Context): Boolean = try {
        app.getSystemService(NotificationManager::class.java)
            ?.isNotificationPolicyAccessGranted == true
    } catch (t: Throwable) { false }

    // ---------------- Slider writes (off-main) ----------------

    /**
     * Apply a slider [fraction]. Main-thread cost is pure
     * maths + coalescer bookkeeping only; the AudioManager
     * write runs on the conflated worker. Returns the
     * requested percent for display; the settled percent
     * reconciles the card after a forced write.
     */
    fun setFraction(
        context: Context,
        fraction: Float,
        force: Boolean = false
    ): Int {
        val percent = VolumeLogic.percentForFraction(fraction)
        try {
            val app = context.applicationContext
            // Optimistic cache so card/open stay coherent.
            snapshot = snapshot.copy(percent = percent)
            val decision = coalescer.offer(
                percent, System.currentTimeMillis(), force
            )
            when {
                decision.emit != null -> {
                    flushRunnable?.let { handler.removeCallbacks(it) }
                    flushRunnable = null
                    enqueueWrite(app, decision.emit, force)
                }
                decision.flushAtMs != null -> {
                    val runnable = Runnable {
                        flushRunnable = null
                        try {
                            val flushed = coalescer.flush(
                                System.currentTimeMillis()
                            )
                            flushed.emit?.let {
                                enqueueWrite(app, it, force = false)
                            }
                        } catch (t: Throwable) {
                            diag(
                                "flush",
                                "volume flush FAILED " +
                                    t.javaClass.simpleName
                            )
                        }
                    }
                    flushRunnable = runnable
                    handler.postDelayed(
                        runnable,
                        (decision.flushAtMs -
                            System.currentTimeMillis())
                            .coerceAtLeast(0L)
                    )
                }
                else -> Unit // pending; flush already scheduled
            }
        } catch (t: Throwable) {
            diag("apply", "volume apply FAILED ${t.javaClass.simpleName}")
        }
        return percent
    }

    fun setPercent(context: Context, percent: Int) {
        setFraction(
            context, percent.coerceIn(0, 100) / 100f, force = true
        )
    }

    private fun enqueueWrite(app: Context, percent: Int, force: Boolean) {
        if (!VolumeLogic.shouldApplyPercent(
                percent, lastEmittedPercent, force
            )
        ) return
        val generation = ++writeGeneration
        writeWorker.submit { applyWrite(app, percent, force, generation) }
    }

    /** Worker-thread only. One write; settle polls if forced.
     *
     * v4.2.61 root-cause fix (owner diagnostics: max=160,
     * requested 0/160, readback stuck 120 then 90, settle
     * FAILED): ColorOS silently ignores some background
     * setStreamVolume writes — no exception, no movement.
     * The old code trusted the write and displayed the
     * requested percent, so the slider jumped 56/100/0
     * while real volume never moved. Now closed-loop:
     * direct set -> immediate readback -> if not landed,
     * adjustStreamVolume stepping toward target with
     * readback each step (the route Oppo honours) -> if
     * still far on a forced write, one retry with
     * FLAG_SHOW_UI. Snapshot always carries readback
     * truth, never the requested value alone. Learned
     * quantum quantisation is gone: it could poison the
     * grid coarse and jump the slider. */
    private fun applyWrite(
        app: Context, percent: Int, force: Boolean, generation: Long
    ) {
        seedPrefs(app)
        val am = app.getSystemService(AudioManager::class.java)
        if (am == null) {
            diag("apply", "volumeDiag route=app result=no-audio-manager")
            return
        }
        fun readStep(): Int = try {
            am.getStreamVolume(AudioManager.STREAM_MUSIC)
        } catch (t: Throwable) { -1 }
        var max = snapshot.maxStep
        if (max <= 0 || force) {
            max = VolumeLogic.freshMaxStep(
                max,
                try {
                    am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
                } catch (t: Throwable) { -1 }
            )
        }
        // Exact percent->step, no learned-quantum grid.
        val step = VolumeLogic.stepForPercent(percent, max, 1)
        val before = readStep().takeIf { it >= 0 } ?: snapshot.step
        selfVolume.noteSelf(step, System.currentTimeMillis())
        var route = "set"
        var readback = before
        try {
            am.setStreamVolume(
                AudioManager.STREAM_MUSIC, step,
                VolumeLogic.writeFlags(force, step))
            readback = readStep()
            // Closed-loop adjust stepping when the direct
            // write did not land (silently ignored).
            var guard = 0
            var noMove = 0
            while (readback >= 0 && readback != step &&
                guard < 48 && noMove < 3 &&
                generation == writeGeneration
            ) {
                val dir = VolumeLogic.adjustDirection(readback, step)
                if (dir == 0) break
                // Stop if one adjust would overshoot by more
                // than it gains and we are already close.
                am.adjustStreamVolume(
                    AudioManager.STREAM_MUSIC,
                    if (dir > 0) AudioManager.ADJUST_RAISE
                    else AudioManager.ADJUST_LOWER,
                    0)
                route = "adjust"
                guard++
                val next = readStep()
                if (next == readback) noMove++ else noMove = 0
                if (next >= 0) {
                    val crossed = (dir > 0 && next > step) ||
                        (dir < 0 && next < step)
                    readback = next
                    if (crossed) {
                        // Landed past target on a coarse grid:
                        // one exact set to settle, then stop.
                        try {
                            am.setStreamVolume(
                                AudioManager.STREAM_MUSIC, step, 0)
                            readStep().takeIf { it >= 0 }
                                ?.let { readback = it }
                        } catch (t: Throwable) { }
                        break
                    }
                } else break
            }
            // Last resort on forced writes only: FLAG_SHOW_UI
            // retry (some OEMs only honour volume writes that
            // show the system panel). Island stays visible
            // alongside it by design.
            if (force && readback >= 0 &&
                kotlin.math.abs(readback - step) >
                    VolumeLogic.snapToleranceFor(max)
            ) {
                am.setStreamVolume(
                    AudioManager.STREAM_MUSIC, step,
                    AudioManager.FLAG_SHOW_UI or
                        VolumeLogic.writeFlags(force, step))
                route = "set-ui"
                readStep().takeIf { it >= 0 }?.let { readback = it }
            }
        } catch (t: Throwable) {
            lastEmittedPercent = -1
            diag(
                "write",
                "volumeDiag route=$route step=$step/$max FAILED " +
                    t.javaClass.simpleName
            )
        }
        lastEmittedPercent = percent
        // Snapshot = readback truth when we have it.
        snapshot = if (readback >= 0) snapshot.copy(
            percent = VolumeLogic.percentForStep(readback, max),
            maxStep = max, step = readback
        ) else snapshot.copy(
            percent = percent, maxStep = max, step = step
        )
        diag(
            "write",
            "volumeDiag route=$route percent=$percent " +
                "step=$step/$max before=$before " +
                "readback=$readback force=$force"
        )
        if (force) {
            scheduleSettle(app, step, before, max, generation)
        }
    }

    /** Readback polls at 80/200/450ms; display settled truth. */
    private fun scheduleSettle(
        app: Context,
        requested: Int,
        before: Int,
        max: Int,
        generation: Long
    ) {
        val polls = mutableListOf<Int>()
        VolumeLogic.SETTLE_POLL_MS.forEachIndexed { index, delay ->
            handler.postDelayed({
                io.execute {
                    try {
                        if (generation != writeGeneration) {
                            return@execute // newer write owns truth
                        }
                        val am = app.getSystemService(
                            AudioManager::class.java
                        )
                        val readback = try {
                            am?.getStreamVolume(
                                AudioManager.STREAM_MUSIC
                            ) ?: -1
                        } catch (t: Throwable) { -1 }
                        synchronized(polls) { polls.add(readback) }
                        val done = readback == requested ||
                            index == VolumeLogic.SETTLE_POLL_MS.lastIndex
                        if (!done) return@execute
                        val reads = synchronized(polls) { polls.toList() }
                        finishSettle(
                            app, requested, before, max, reads,
                            generation
                        )
                    } catch (t: Throwable) {
                        diag(
                            "settle",
                            "volume settle FAILED " +
                                t.javaClass.simpleName
                        )
                    }
                }
            }, delay)
        }
    }

    private fun finishSettle(
        app: Context,
        requested: Int,
        before: Int,
        max: Int,
        polls: List<Int>,
        generation: Long
    ) {
        if (generation != writeGeneration) return
        val settle = VolumeLogic.classifySettle(
            requested, before, polls,
            snapTolerance = VolumeLogic.snapToleranceFor(max),
            maxStep = max
        )
        val settled = polls.lastOrNull { it >= 0 } ?: -1
        if (settled >= 0) {
            // Learn only from landed writes, never FAILED.
            if (settle == VolumeLogic.Settle.VERIFIED ||
                settle == VolumeLogic.Settle.SNAPPED
            ) {
                quantumState = VolumeLogic.learnQuantum(
                    quantumState, settled, max
                )
            }
            snapshot = snapshot.copy(
                percent = VolumeLogic.percentForStep(settled, max),
                maxStep = max,
                step = settled
            )
            persist(app)
        }
        diag(
            "settle-$settle",
            "volumeDiag settle=$settle requested=$requested/$max " +
                "polls=$polls quantum=" +
                "${quantumState.quantum}(${quantumState.observations}) " +
                "verified=${settle == VolumeLogic.Settle.VERIFIED}"
        )
        // Display settled, never requested.
        handler.post {
            try {
                if (IslandState.state.value.sheet == CardType.VOLUME &&
                    !interacting
                ) {
                    IslandState.upsertCard(card(app))
                }
            } catch (t: Throwable) { /* sheet gone */ }
        }
    }

    // ---------------- Ringer / silent (no Shizuku) ----------------

    /**
     * Set ringer mode off-main; optimistic cache now, truth
     * reconciles the sheet after. Silent: DND policy access
     * route, else popup to the grant screen.
     */
    fun setRingerMode(
        context: Context,
        mode: Int,
        fromSheet: Boolean = true
    ) {
        try {
            val app = context.applicationContext
            snapshot = snapshot.copy(ringer = mode)
            selfRingerFromSheet = fromSheet
            selfRinger.noteSelf(mode, System.currentTimeMillis())
            io.execute {
                try {
                    applyRinger(app, mode)
                } catch (t: Throwable) {
                    diag(
                        "ringer",
                        "volume ringer FAILED ${t.javaClass.simpleName}"
                    )
                }
            }
        } catch (t: Throwable) {
            diag("ringer", "volume ringer FAILED ${t.javaClass.simpleName}")
        }
    }

    /** Worker-thread only. */
    private fun applyRinger(app: Context, mode: Int) {
        val am = app.getSystemService(AudioManager::class.java)
            ?: return
        when (mode) {
            AudioManager.RINGER_MODE_SILENT -> {
                val route = VolumeLogic.silentRoute(
                    Build.VERSION.SDK_INT, policyAccess(app)
                )
                when (route) {
                    VolumeLogic.SilentRoute.POPUP -> {
                        diag(
                            "silent",
                            "volumeDiag silent route=popup " +
                                "policyAccess=false"
                        )
                        showSilentPopup(app)
                    }
                    else -> {
                        try {
                            am.ringerMode = mode
                        } catch (t: Throwable) {
                            diag(
                                "silent",
                                "volumeDiag silent route=$route " +
                                    "FAILED ${t.javaClass.simpleName}"
                            )
                        }
                        // Policy access held but direct silent
                        // still refused: DND NONE is the
                        // sanctioned equivalent. Tracked so
                        // leaving Mute restores the filter.
                        if (route == VolumeLogic.SilentRoute.POLICY &&
                            am.ringerMode !=
                            AudioManager.RINGER_MODE_SILENT
                        ) {
                            try {
                                app.getSystemService(
                                    NotificationManager::class.java
                                )?.setInterruptionFilter(
                                    NotificationManager
                                        .INTERRUPTION_FILTER_NONE
                                )
                                weSetDnd = true
                            } catch (t: Throwable) {
                                diag(
                                    "silent",
                                    "volumeDiag silent dnd FAILED " +
                                        t.javaClass.simpleName
                                )
                            }
                        }
                        diag(
                            "silent",
                            "volumeDiag silent route=$route " +
                                "readback=${am.ringerMode}"
                        )
                    }
                }
            }
            else -> {
                if (weSetDnd) {
                    try {
                        app.getSystemService(
                            NotificationManager::class.java
                        )?.setInterruptionFilter(
                            NotificationManager.INTERRUPTION_FILTER_ALL
                        )
                    } catch (t: Throwable) { /* mode still applies */ }
                    weSetDnd = false
                }
                try {
                    am.ringerMode = mode
                } catch (t: Throwable) {
                    diag(
                        "ringer",
                        "volume ringerMode=$mode FAILED " +
                            t.javaClass.simpleName
                    )
                }
                if (mode == AudioManager.RINGER_MODE_NORMAL) {
                    restoreRingStream(am)
                }
            }
        }
        reconcileRingerLater(app, mode)
    }

    /** Ring profile must be audible: un-zero the ring stream. */
    private fun restoreRingStream(am: AudioManager) {
        try {
            val max = am.getStreamMaxVolume(AudioManager.STREAM_RING)
            if (max > 0 &&
                am.getStreamVolume(AudioManager.STREAM_RING) == 0
            ) {
                am.setStreamVolume(
                    AudioManager.STREAM_RING, max / 2, 0
                )
                diag(
                    "ring-restore",
                    "volume ring restored step=" +
                        "${am.getStreamVolume(AudioManager.STREAM_RING)}" +
                        "/$max"
                )
            }
        } catch (t: Throwable) {
            diag(
                "ring-restore",
                "volume ring restore FAILED ${t.javaClass.simpleName}"
            )
        }
    }

    /** Publish the real mode so the indicator settles on truth. */
    private fun reconcileRingerLater(app: Context, expected: Int) {
        handler.postDelayed({
            io.execute {
                try {
                    val am = app.getSystemService(
                        AudioManager::class.java
                    ) ?: return@execute
                    val actual = am.ringerMode
                    snapshot = snapshot.copy(
                        ringer = actual,
                        silentCapable = VolumeLogic.silentCapable(
                            Build.VERSION.SDK_INT, policyAccess(app)
                        )
                    )
                    persist(app)
                    if (actual != expected) {
                        diag(
                            "ringer-reconcile",
                            "volume ringer reconcile " +
                                "expected=$expected actual=$actual"
                        )
                    }
                    handler.post {
                        try {
                            if (IslandState.state.value.sheet ==
                                CardType.VOLUME && !interacting
                            ) {
                                val reconciled = card(
                                    app, ringerOverride = actual
                                )
                                IslandState.upsertCard(
                                    if (actual != expected) {
                                        // Force an emission, else
                                        // the optimistic indicator
                                        // sticks on the wrong mode.
                                        reconciled.copy(
                                            extra = reconciled.extra +
                                                ("ringerReconcile" to
                                                    System
                                                        .currentTimeMillis()
                                                        .toString())
                                        )
                                    } else reconciled
                                )
                            }
                        } catch (t: Throwable) { /* sheet gone */ }
                    }
                } catch (t: Throwable) { /* cache stands */ }
            }
        }, 300L)
    }

    fun cycleMode(context: Context) {
        val next = when (snapshot.ringer) {
            AudioManager.RINGER_MODE_NORMAL ->
                AudioManager.RINGER_MODE_VIBRATE
            AudioManager.RINGER_MODE_VIBRATE ->
                AudioManager.RINGER_MODE_SILENT
            else -> AudioManager.RINGER_MODE_NORMAL
        }
        setRingerMode(context, next, fromSheet = false)
    }

    /** Mute without policy access: explain, offer the grant. */
    fun showSilentPopup(context: Context) {
        try {
            val app = context.applicationContext
            ImportantPopupHub.show(
                app,
                "needs_dnd_access",
                "Allow Do Not Disturb access",
                "Mute needs it on this Android version.",
                actionLabel = "Allow"
            ) { openDndAccessSettings(app) }
        } catch (t: Throwable) { /* popup is best-effort */ }
    }

    fun openDndAccessSettings(context: Context) {
        try {
            context.applicationContext.startActivity(
                Intent(
                    Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS
                ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        } catch (t: Throwable) {
            diag(
                "silent",
                "volume dnd settings FAILED ${t.javaClass.simpleName}"
            )
        }
    }

    // ---------------- Observer hooks (CapsuleHub) ----------------

    /** True when a volume broadcast echoes our own write. */
    fun isSelfVolumeBroadcast(step: Int?): Boolean =
        selfVolume.isSelf(
            step, System.currentTimeMillis(),
            tolerance = quantumState.trustedQuantum
        )

    /**
     * Read the real ringer mode off-main, update cache, and
     * report (mode, selfFromSheet) on the main thread.
     */
    fun readRingerOffMain(
        context: Context,
        callback: (mode: Int, selfFromSheet: Boolean) -> Unit
    ) {
        try {
            val app = context.applicationContext
            io.execute {
                val mode = try {
                    app.getSystemService(AudioManager::class.java)
                        ?.ringerMode ?: snapshot.ringer
                } catch (t: Throwable) { snapshot.ringer }
                snapshot = snapshot.copy(ringer = mode)
                val self = selfRingerFromSheet &&
                    selfRinger.isSelf(
                        mode, System.currentTimeMillis()
                    )
                handler.post {
                    try {
                        callback(mode, self)
                    } catch (t: Throwable) { /* observer gone */ }
                }
            }
        } catch (t: Throwable) { /* cache stands */ }
    }

    // ---------------- Persistence (quantum + cache seed) ----------------

    private fun prefs(app: Context) =
        app.getSharedPreferences("mohnish_volume", Context.MODE_PRIVATE)

    /** Worker-thread only, once: seed cache + learned quantum. */
    private fun seedPrefs(app: Context) {
        if (prefsSeeded) return
        prefsSeeded = true
        try {
            val p = prefs(app)
            // v4.2.61: learned quantum retired (poisoned
            // grids jumped the slider); always exact.
            quantumState = VolumeLogic.QuantumState()
            if (snapshot.maxStep <= 0) {
                snapshot = snapshot.copy(
                    percent = p.getInt("percent", snapshot.percent)
                        .coerceIn(0, 100),
                    ringer = p.getInt("ringer", snapshot.ringer),
                    maxStep = p.getInt("maxStep", -1)
                )
            }
        } catch (t: Throwable) { /* defaults stand */ }
    }

    /** Worker-thread only. */
    private fun persist(app: Context) {
        try {
            val snap = snapshot
            prefs(app).edit()
                .putInt("percent", snap.percent)
                .putInt("ringer", snap.ringer)
                .putInt("maxStep", snap.maxStep)
                .putInt("quantum", quantumState.quantum)
                .putInt("quantumObs", quantumState.observations)
                .putInt("quantumLast", quantumState.lastSettled)
                .apply()
        } catch (t: Throwable) { /* cache is in-memory truth */ }
    }

    // ---------------- Auto-hide ----------------

    fun pokeAutoHide() {
        try {
            val generation = ++autoHideGeneration
            autoHideDeadlineMs = VolumeLogic.deadlineAfter(
                System.currentTimeMillis()
            )
            autoHideRunnable?.let { handler.removeCallbacks(it) }
            val runnable = Runnable { fireAutoHide(generation) }
            autoHideRunnable = runnable
            handler.postDelayed(runnable, VolumeLogic.AUTO_HIDE_MS)
        } catch (t: Throwable) { /* timer is best-effort */ }
    }

    /**
     * Finger down: hold the timer, zero IPC. Geometry/cache
     * refresh runs off-main and never republishes mid-drag.
     */
    fun beginInteraction(context: Context) {
        try {
            interacting = true
            interactingSinceMs = System.currentTimeMillis()
            autoHideRunnable?.let { handler.removeCallbacks(it) }
            autoHideRunnable = null
            lastEmittedPercent = -1
            refreshAsync(context, force = true)
        } catch (t: Throwable) {
            interacting = true
        }
    }

    /** Finger up (finally-guarded by callers): restart window. */
    fun endInteraction() {
        try {
            interacting = false
            if (IslandState.state.value.sheet == CardType.VOLUME) {
                pokeAutoHide()
            }
        } catch (t: Throwable) {
            interacting = false
        }
    }

    fun cancelAutoHide() {
        try {
            autoHideGeneration++
            interacting = false
            autoHideRunnable?.let { handler.removeCallbacks(it) }
            autoHideRunnable = null
        } catch (t: Throwable) {
            interacting = false
        }
    }

    private fun fireAutoHide(generation: Long) {
        try {
            val now = System.currentTimeMillis()
            // A lost finger-up must never wedge the sheet open.
            val held = interacting && now - interactingSinceMs < 15_000L
            val due = VolumeLogic.isAutoHideDue(
                nowMs = now,
                deadlineMs = autoHideDeadlineMs,
                interacting = held,
                sheetIsVolume =
                    IslandState.state.value.sheet == CardType.VOLUME,
                timerGeneration = generation,
                currentGeneration = autoHideGeneration
            )
            if (!due) {
                if (held && generation == autoHideGeneration &&
                    IslandState.state.value.sheet == CardType.VOLUME
                ) {
                    val runnable = Runnable { fireAutoHide(generation) }
                    autoHideRunnable = runnable
                    handler.postDelayed(runnable, 400L)
                }
                return
            }
            autoHideRunnable = null
            diag("auto-hide", "volume sheet auto-hide")
            IslandState.collapseSheet()
        } catch (t: Throwable) { /* sheet state stands */ }
    }
}

/**
 * Brightness sheet, no-Shizuku rework. Only route is the
 * app's Settings identity under WRITE_SETTINGS; without it
 * [BrightnessLogic.Route.NONE] + popup to the grant screen.
 * Open/card/composition read one atomic cached [Snapshot]
 * (canWrite/adaptive cached, refreshed off-main); slider
 * writes are percent-quantised, coalesced latest-wins
 * 50ms, off-main on a conflated worker. Manual writes int
 * + float and settle-verifies; adaptive writes float only
 * with wider, honest tolerance. Diag throttled, every
 * entry point Throwable-guarded.
 */
object BrightnessSource {
    private val handler = Handler(Looper.getMainLooper())
    private val writeWorker = ConflatedWorker("brightness-write")
    private val io = Executors.newSingleThreadExecutor { r ->
        Thread(r, "brightness-io").apply { isDaemon = true }
    }

    data class Snapshot(
        val percent: Int,
        val adaptive: Boolean,
        val canWrite: Boolean,
        val rawValue: Int
    )

    @Volatile private var snapshot = Snapshot(
        percent = 60, adaptive = false, canWrite = false, rawValue = -1
    )
    @Volatile private var prefsSeeded = false

    private val coalescer =
        LatestWinsCoalescer<Int>(VolumeLogic.COALESCE_MS)
    private var flushRunnable: Runnable? = null
    @Volatile private var lastEmittedPercent = -1
    @Volatile private var writeGeneration = 0L
    private val selfAdaptive = SelfBroadcastSuppressor()

    @Volatile private var lastRefreshMs = 0L
    @Volatile private var lastDiagMs = 0L
    @Volatile private var lastDiagKey = ""

    @Volatile private var autoHideGeneration = 0L
    @Volatile private var autoHideDeadlineMs = 0L
    @Volatile private var interacting = false
    @Volatile private var interactingSinceMs = 0L
    private var autoHideRunnable: Runnable? = null

    fun isInteracting(): Boolean = interacting
    fun cachedSnapshot(): Snapshot = snapshot

    /** Composition-safe: volatile reads, zero IPC. */
    fun cachedCanWrite(): Boolean = snapshot.canWrite
    fun cachedAdaptive(): Boolean = snapshot.adaptive
    fun cachedPercent(): Int = snapshot.percent

    private fun diag(key: String, message: String) {
        val now = System.currentTimeMillis()
        if (key == lastDiagKey && now - lastDiagMs < 2_000L) return
        lastDiagKey = key
        lastDiagMs = now
        try {
            DiagLog.log(DiagLog.STATE, message)
        } catch (t: Throwable) { /* diag must never crash */ }
    }

    // ---------------- Cache reads (zero IPC) ----------------

    fun percent(context: Context): Int = try {
        refreshAsync(context)
        snapshot.percent
    } catch (t: Throwable) {
        snapshot.percent
    }

    fun adaptive(context: Context): Boolean = try {
        refreshAsync(context)
        snapshot.adaptive
    } catch (t: Throwable) {
        snapshot.adaptive
    }

    fun canWrite(context: Context): Boolean = try {
        refreshAsync(context)
        snapshot.canWrite
    } catch (t: Throwable) {
        snapshot.canWrite
    }

    /** Card from one atomic snapshot read. Zero IPC. */
    fun card(
        context: Context,
        percentOverride: Int? = null,
        adaptiveOverride: Boolean? = null
    ): CardData {
        val snap = snapshot
        val pct = (percentOverride ?: snap.percent).coerceIn(0, 100)
        val ad = adaptiveOverride ?: snap.adaptive
        return CardData(
            type = CardType.BRIGHTNESS,
            title = "Brightness",
            subtitle = "$pct% · " + if (ad) "Adaptive" else "Manual",
            percent = pct,
            progress = pct / 100f,
            isOn = ad
        )
    }

    /** Open from cache atomically; refresh reconciles after. */
    fun show(context: Context) {
        try {
            val app = context.applicationContext
            IslandState.upsertCard(card(app))
            IslandState.setSheet(CardType.BRIGHTNESS)
            IslandState.bringToTop(CardType.BRIGHTNESS)
            IslandState.setExpanded(true)
            pokeAutoHide()
            refreshAsync(app, reconcileSheet = true, force = true)
        } catch (t: Throwable) {
            diag(
                "show",
                "brightness show FAILED ${t.javaClass.simpleName}"
            )
        }
    }

    // ---------------- Off-main truth refresh ----------------

    fun refreshAsync(
        context: Context,
        reconcileSheet: Boolean = false,
        force: Boolean = false
    ) {
        try {
            val now = System.currentTimeMillis()
            if (!force && now - lastRefreshMs < 800L) return
            lastRefreshMs = now
            val app = context.applicationContext
            io.execute {
                try {
                    refreshNow(app, reconcileSheet)
                } catch (t: Throwable) {
                    diag(
                        "refresh",
                        "brightness refresh FAILED " +
                            t.javaClass.simpleName
                    )
                }
            }
        } catch (t: Throwable) { /* cache stands */ }
    }

    /** Worker-thread only. */
    private fun refreshNow(app: Context, reconcileSheet: Boolean) {
        seedPrefs(app)
        val raw = readRaw(app)
        val ad = readAdaptive(app)
        val write = readCanWrite(app)
        val before = snapshot
        val next = Snapshot(
            percent = if (raw >= 0) {
                BrightnessLogic.percentForValue(raw)
            } else before.percent,
            adaptive = ad,
            canWrite = write,
            rawValue = if (raw >= 0) raw else before.rawValue
        )
        snapshot = next
        persist(app)
        if (reconcileSheet && next != before) {
            handler.post {
                try {
                    if (IslandState.state.value.sheet ==
                        CardType.BRIGHTNESS && !interacting
                    ) {
                        IslandState.upsertCard(card(app))
                    }
                } catch (t: Throwable) { /* sheet gone */ }
            }
        }
    }

    // Worker-thread Settings reads (never main/composition).
    private fun readRaw(app: Context): Int = try {
        Settings.System.getInt(
            app.contentResolver, Settings.System.SCREEN_BRIGHTNESS
        )
    } catch (t: Throwable) { -1 }

    private fun readFloat(app: Context): Float = try {
        Settings.System.getFloat(
            app.contentResolver, BrightnessLogic.FLOAT_KEY, -1f
        )
    } catch (t: Throwable) { -1f }

    private fun readAdaptive(app: Context): Boolean = try {
        Settings.System.getInt(
            app.contentResolver,
            Settings.System.SCREEN_BRIGHTNESS_MODE
        ) == Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC
    } catch (t: Throwable) { snapshot.adaptive }

    private fun readCanWrite(app: Context): Boolean = try {
        Settings.System.canWrite(app)
    } catch (t: Throwable) { false }

    // ---------------- Slider writes (off-main) ----------------

    /**
     * Apply a slider [fraction]: pure maths + coalescer on
     * the caller thread, Settings write on the worker.
     * Returns the requested percent; settled percent
     * reconciles the card after a forced write.
     */
    fun setFraction(
        context: Context, fraction: Float, force: Boolean = false
    ): Int {
        val percent = VolumeLogic.percentForFraction(fraction)
        try {
            val app = context.applicationContext
            snapshot = snapshot.copy(percent = percent)
            val decision = coalescer.offer(
                percent, System.currentTimeMillis(), force
            )
            when {
                decision.emit != null -> {
                    flushRunnable?.let { handler.removeCallbacks(it) }
                    flushRunnable = null
                    enqueueWrite(app, decision.emit, force)
                }
                decision.flushAtMs != null -> {
                    val runnable = Runnable {
                        flushRunnable = null
                        try {
                            coalescer.flush(
                                System.currentTimeMillis()
                            ).emit?.let {
                                enqueueWrite(app, it, force = false)
                            }
                        } catch (t: Throwable) {
                            diag(
                                "flush",
                                "brightness flush FAILED " +
                                    t.javaClass.simpleName
                            )
                        }
                    }
                    flushRunnable = runnable
                    handler.postDelayed(
                        runnable,
                        (decision.flushAtMs -
                            System.currentTimeMillis())
                            .coerceAtLeast(0L)
                    )
                }
                else -> Unit
            }
        } catch (t: Throwable) {
            diag(
                "apply",
                "brightness apply FAILED ${t.javaClass.simpleName}"
            )
        }
        return percent
    }

    fun setPercent(context: Context, percent: Int) {
        setFraction(
            context, percent.coerceIn(0, 100) / 100f, force = true
        )
    }

    private fun enqueueWrite(app: Context, percent: Int, force: Boolean) {
        if (!BrightnessLogic.shouldApply(
                percent, lastEmittedPercent, force
            )
        ) return
        val generation = ++writeGeneration
        writeWorker.submit { applyWrite(app, percent, force, generation) }
    }

    /** Worker-thread only. Route rechecked fresh here, so a
     *  just-granted WRITE_SETTINGS works on the next drag
     *  even if the cached gate was stale. */
    private fun applyWrite(
        app: Context, percent: Int, force: Boolean, generation: Long
    ) {
        seedPrefs(app)
        val write = readCanWrite(app)
        val ad = readAdaptive(app)
        snapshot = snapshot.copy(canWrite = write, adaptive = ad)
        val route = BrightnessLogic.route(write)
        if (route == BrightnessLogic.Route.NONE) {
            lastEmittedPercent = -1
            diag(
                "route-none",
                "brightnessDiag route=none percent=$percent " +
                    "canWrite=false"
            )
            if (force) reconcileCard(app)
            return
        }
        val before = if (force && !ad) readRaw(app) else -1
        var wrote = true
        try {
            if (ad) {
                // Adaptive: float only, nudge the baseline;
                // an int write would be overwritten by the
                // engine and fight it.
                Settings.System.putFloat(
                    app.contentResolver, BrightnessLogic.FLOAT_KEY,
                    BrightnessLogic.floatForPercent(percent)
                )
            } else {
                // Manual: int + float so panel, QS and float
                // readers all agree on the level.
                Settings.System.putInt(
                    app.contentResolver,
                    Settings.System.SCREEN_BRIGHTNESS,
                    BrightnessLogic.valueForPercent(percent)
                )
                Settings.System.putFloat(
                    app.contentResolver, BrightnessLogic.FLOAT_KEY,
                    BrightnessLogic.floatForPercent(percent)
                )
            }
        } catch (t: Throwable) {
            wrote = false
            lastEmittedPercent = -1
            diag(
                "write",
                "brightnessDiag route=settings percent=$percent " +
                    "adaptive=$ad FAILED ${t.javaClass.simpleName}"
            )
        }
        if (wrote) {
            lastEmittedPercent = percent
            diag(
                "write",
                "brightnessDiag route=settings percent=$percent " +
                    "adaptive=$ad force=$force"
            )
        }
        if (force) {
            scheduleSettle(app, percent, before, ad, generation)
        }
    }

    /** Readback polls at 80/200/450ms; display settled truth. */
    private fun scheduleSettle(
        app: Context,
        percent: Int,
        before: Int,
        adaptive: Boolean,
        generation: Long
    ) {
        val intPolls = mutableListOf<Int>()
        val floatPolls = mutableListOf<Float>()
        VolumeLogic.SETTLE_POLL_MS.forEachIndexed { index, delay ->
            handler.postDelayed({
                io.execute {
                    try {
                        if (generation != writeGeneration) {
                            return@execute
                        }
                        val last =
                            index == VolumeLogic.SETTLE_POLL_MS.lastIndex
                        if (adaptive) {
                            val readback = readFloat(app)
                            synchronized(floatPolls) {
                                floatPolls.add(readback)
                            }
                            val verified = readback in 0f..1f &&
                                kotlin.math.abs(
                                    readback -
                                        BrightnessLogic
                                            .floatForPercent(percent)
                                ) <= BrightnessLogic
                                    .ADAPTIVE_VERIFY_TOLERANCE
                            if (!verified && !last) return@execute
                            val reads = synchronized(floatPolls) {
                                floatPolls.toList()
                            }
                            finishAdaptiveSettle(
                                app, percent, reads, generation
                            )
                        } else {
                            val readback = readRaw(app)
                            synchronized(intPolls) {
                                intPolls.add(readback)
                            }
                            val requested =
                                BrightnessLogic.valueForPercent(percent)
                            if (readback != requested && !last) {
                                return@execute
                            }
                            val reads = synchronized(intPolls) {
                                intPolls.toList()
                            }
                            finishManualSettle(
                                app, requested, before, reads,
                                generation
                            )
                        }
                    } catch (t: Throwable) {
                        diag(
                            "settle",
                            "brightness settle FAILED " +
                                t.javaClass.simpleName
                        )
                    }
                }
            }, delay)
        }
    }

    private fun finishManualSettle(
        app: Context,
        requested: Int,
        before: Int,
        polls: List<Int>,
        generation: Long
    ) {
        if (generation != writeGeneration) return
        val settle = BrightnessLogic.classifyManualSettle(
            requested, before, polls
        )
        val settled = polls.lastOrNull {
            it in BrightnessLogic.MIN_VALUE..BrightnessLogic.MAX_VALUE
        } ?: -1
        if (settled >= 0) {
            snapshot = snapshot.copy(
                percent = BrightnessLogic.percentForValue(settled),
                rawValue = settled
            )
            persist(app)
        }
        diag(
            "settle-$settle",
            "brightnessDiag settle=$settle adaptive=false " +
                "requested=$requested polls=$polls " +
                "verified=${settle == VolumeLogic.Settle.VERIFIED}"
        )
        reconcileCard(app)
    }

    private fun finishAdaptiveSettle(
        app: Context,
        percent: Int,
        polls: List<Float>,
        generation: Long
    ) {
        if (generation != writeGeneration) return
        val requested = BrightnessLogic.floatForPercent(percent)
        val settle = BrightnessLogic.classifyAdaptiveSettle(
            requested, polls
        )
        val settled = polls.lastOrNull { it in 0f..1f } ?: -1f
        if (settled >= 0f) {
            // Display the settled baseline, honestly: drift
            // shows as the drifted percent, not the request.
            snapshot = snapshot.copy(
                percent = BrightnessLogic.percentForFloat(settled)
            )
            persist(app)
        }
        diag(
            "settle-adaptive-$settle",
            "brightnessDiag settle=$settle adaptive=true " +
                "requested=$requested polls=$polls " +
                "verified=" +
                "${settle == BrightnessLogic.AdaptiveSettle.VERIFIED}"
        )
        reconcileCard(app)
    }

    private fun reconcileCard(app: Context) {
        handler.post {
            try {
                if (IslandState.state.value.sheet ==
                    CardType.BRIGHTNESS && !interacting
                ) {
                    IslandState.upsertCard(card(app))
                }
            } catch (t: Throwable) { /* sheet gone */ }
        }
    }

    // ---------------- Adaptive toggle ----------------

    /**
     * Toggle adaptive off-main; returns the optimistic
     * value for the switch, readback truth reconciles the
     * card (toggle snaps back if the write was refused).
     * Without WRITE_SETTINGS: popup route, returns cache.
     */
    fun setAdaptive(context: Context, on: Boolean): Boolean {
        try {
            val app = context.applicationContext
            pokeAutoHide()
            if (!snapshot.canWrite) {
                // Cache may be stale after a fresh grant:
                // verify off-main, popup only if truly none.
                io.execute {
                    try {
                        if (readCanWrite(app)) {
                            snapshot = snapshot.copy(canWrite = true)
                            applyAdaptive(app, on)
                        } else {
                            diag(
                                "adaptive-none",
                                "brightnessDiag adaptive=$on " +
                                    "route=none canWrite=false"
                            )
                            showWritePopup(app)
                            reconcileCard(app)
                        }
                    } catch (t: Throwable) { /* cache stands */ }
                }
                return snapshot.adaptive
            }
            snapshot = snapshot.copy(adaptive = on)
            io.execute {
                try {
                    applyAdaptive(app, on)
                } catch (t: Throwable) {
                    diag(
                        "adaptive",
                        "brightness adaptive FAILED " +
                            t.javaClass.simpleName
                    )
                }
            }
            return on
        } catch (t: Throwable) {
            return snapshot.adaptive
        }
    }

    /** Worker-thread only; readback is the truth. */
    private fun applyAdaptive(app: Context, on: Boolean) {
        selfAdaptive.noteSelf(
            if (on) 1 else 0, System.currentTimeMillis()
        )
        try {
            Settings.System.putInt(
                app.contentResolver,
                Settings.System.SCREEN_BRIGHTNESS_MODE,
                if (on) {
                    Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC
                } else {
                    Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL
                }
            )
        } catch (t: Throwable) {
            diag(
                "adaptive",
                "brightnessDiag adaptive=$on FAILED " +
                    t.javaClass.simpleName
            )
        }
        val readback = readAdaptive(app)
        snapshot = snapshot.copy(
            adaptive = readback, canWrite = readCanWrite(app)
        )
        persist(app)
        diag(
            "adaptive",
            "brightnessDiag adaptive requested=$on " +
                "readback=$readback route=settings " +
                "verified=${readback == on}"
        )
        reconcileCard(app)
    }

    /** No WRITE_SETTINGS: explain, offer the grant screen. */
    fun showWritePopup(context: Context) {
        try {
            val app = context.applicationContext
            ImportantPopupHub.show(
                app,
                "needs_write_settings",
                "Allow modify system settings",
                "Brightness needs it.",
                actionLabel = "Allow"
            ) { openWriteSettings(app) }
        } catch (t: Throwable) { /* popup is best-effort */ }
    }

    fun openWriteSettings(context: Context) {
        try {
            val app = context.applicationContext
            app.startActivity(
                Intent(
                    Settings.ACTION_MANAGE_WRITE_SETTINGS,
                    Uri.parse("package:" + app.packageName)
                ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        } catch (t: Throwable) {
            diag(
                "write-settings",
                "brightness write settings FAILED " +
                    t.javaClass.simpleName
            )
        }
    }

    // ---------------- Observer hook (CapsuleHub) ----------------

    /**
     * Read real adaptive mode off-main, update cache, and
     * report (adaptive, isSelf) on the main thread. Self =
     * our own toggle echoing through the settings observer.
     */
    fun refreshAdaptiveOffMain(
        context: Context,
        callback: (adaptive: Boolean, isSelf: Boolean) -> Unit
    ) {
        try {
            val app = context.applicationContext
            io.execute {
                val ad = readAdaptive(app)
                snapshot = snapshot.copy(
                    adaptive = ad, canWrite = readCanWrite(app)
                )
                val self = selfAdaptive.isSelf(
                    if (ad) 1 else 0, System.currentTimeMillis()
                )
                handler.post {
                    try {
                        callback(ad, self)
                    } catch (t: Throwable) { /* observer gone */ }
                }
            }
        } catch (t: Throwable) { /* cache stands */ }
    }

    // ---------------- Persistence (cache seed) ----------------

    private fun prefs(app: Context) = app.getSharedPreferences(
        "mohnish_brightness", Context.MODE_PRIVATE
    )

    private fun seedPrefs(app: Context) {
        if (prefsSeeded) return
        prefsSeeded = true
        try {
            val p = prefs(app)
            snapshot = snapshot.copy(
                percent = p.getInt("percent", snapshot.percent)
                    .coerceIn(0, 100),
                adaptive = p.getBoolean("adaptive", snapshot.adaptive),
                canWrite = p.getBoolean("canWrite", snapshot.canWrite)
            )
        } catch (t: Throwable) { /* defaults stand */ }
    }

    private fun persist(app: Context) {
        try {
            val snap = snapshot
            prefs(app).edit()
                .putInt("percent", snap.percent)
                .putBoolean("adaptive", snap.adaptive)
                .putBoolean("canWrite", snap.canWrite)
                .apply()
        } catch (t: Throwable) { /* in-memory cache stands */ }
    }

    // ---------------- Auto-hide (mirrors volume) ----------------

    fun pokeAutoHide() {
        try {
            val generation = ++autoHideGeneration
            autoHideDeadlineMs = VolumeLogic.deadlineAfter(
                System.currentTimeMillis()
            )
            autoHideRunnable?.let { handler.removeCallbacks(it) }
            val runnable = Runnable { fireAutoHide(generation) }
            autoHideRunnable = runnable
            handler.postDelayed(
                runnable, BrightnessLogic.AUTO_HIDE_MS
            )
        } catch (t: Throwable) { /* timer is best-effort */ }
    }

    /** Finger down: hold timer, zero IPC, refresh off-main. */
    fun beginInteraction(context: Context) {
        try {
            interacting = true
            interactingSinceMs = System.currentTimeMillis()
            autoHideRunnable?.let { handler.removeCallbacks(it) }
            autoHideRunnable = null
            lastEmittedPercent = -1
            refreshAsync(context, force = true)
        } catch (t: Throwable) {
            interacting = true
        }
    }

    fun endInteraction() {
        try {
            interacting = false
            if (IslandState.state.value.sheet ==
                CardType.BRIGHTNESS
            ) {
                pokeAutoHide()
            }
        } catch (t: Throwable) {
            interacting = false
        }
    }

    fun cancelAutoHide() {
        try {
            autoHideGeneration++
            interacting = false
            autoHideRunnable?.let { handler.removeCallbacks(it) }
            autoHideRunnable = null
        } catch (t: Throwable) {
            interacting = false
        }
    }

    private fun fireAutoHide(generation: Long) {
        try {
            val now = System.currentTimeMillis()
            val held = interacting &&
                now - interactingSinceMs < 15_000L
            val due = VolumeLogic.isAutoHideDue(
                nowMs = now,
                deadlineMs = autoHideDeadlineMs,
                interacting = held,
                sheetIsVolume =
                    IslandState.state.value.sheet ==
                        CardType.BRIGHTNESS,
                timerGeneration = generation,
                currentGeneration = autoHideGeneration
            )
            if (!due) {
                if (held && generation == autoHideGeneration &&
                    IslandState.state.value.sheet ==
                        CardType.BRIGHTNESS
                ) {
                    val runnable =
                        Runnable { fireAutoHide(generation) }
                    autoHideRunnable = runnable
                    handler.postDelayed(runnable, 400L)
                }
                return
            }
            autoHideRunnable = null
            diag("auto-hide", "brightness sheet auto-hide")
            IslandState.collapseSheet()
        } catch (t: Throwable) { /* sheet state stands */ }
    }
}

// ------------------------------------------------------------------
// Integration C producers (v4.2.76): Privacy Pause, network
// speed (opt-in), Battery Saver policy. Decision logic lives
// in PrivacyNetworkBattery.kt; these objects only feed real
// snapshots in and act on the returned decision.
// ------------------------------------------------------------------

/** Type-safe pref reads (a legacy wrong-type value = absent). */
private fun prefBool(key: String, def: Boolean): Boolean =
    try {
        Prefs.raw.all[key] as? Boolean ?: def
    } catch (t: Throwable) { def }

private fun prefLong(key: String, def: Long): Long =
    try {
        (Prefs.raw.all[key] as? Number)?.toLong() ?: def
    } catch (t: Throwable) { def }

/**
 * Privacy Pause (default ON, NO toggle — owner rule): when BT
 * audio disconnects mid-playback, pause before the speaker
 * takes over. The route is snapshotted continuously while a
 * BT audio device is present (1s poll of the active playback
 * device), because at disconnect time Android has usually
 * already re-routed to speaker and a fresh read would lie.
 */
object PrivacyPauseSource {
    private val handler = Handler(Looper.getMainLooper())
    private var appContext: Context? = null
    private var registered = false
    private var lastPauseAtMs = 0L
    @Volatile private var routeBefore: PrivacyPauseLogic.Route =
        PrivacyPauseLogic.Route.UNKNOWN
    @Volatile private var routeAtMs = 0L
    @Volatile private var btAudioPresent = false
    private var polling = false

    private val routePoll = object : Runnable {
        override fun run() {
            val app = appContext ?: run {
                polling = false; return
            }
            try {
                btAudioPresent = btAudioPresent(app)
                if (btAudioPresent) {
                    routeBefore = currentRoute(app)
                    routeAtMs = SystemClock.elapsedRealtime()
                    handler.postDelayed(this, 1_000L)
                } else {
                    polling = false
                }
            } catch (t: Throwable) {
                polling = false
            }
        }
    }

    fun start(context: Context) {
        val app = context.applicationContext
        appContext = app
        Prefs.init(app)
        if (!registered) {
            val receiver = object : BroadcastReceiver() {
                override fun onReceive(c: Context, i: Intent) =
                    safeCallback("privacyPause") {
                        onProfileEvent(app, i)
                    }
            }
            val filter = IntentFilter().apply {
                addAction(
                    "android.bluetooth.a2dp.profile.action." +
                        "CONNECTION_STATE_CHANGED")
                addAction(
                    "android.bluetooth.headset.profile.action." +
                        "CONNECTION_STATE_CHANGED")
                addAction(
                    "android.bluetooth.le_audio.profile.action." +
                        "LE_AUDIO_CONNECTION_STATE_CHANGED")
            }
            try {
                if (Build.VERSION.SDK_INT >= 33) {
                    app.registerReceiver(
                        receiver, filter,
                        Context.RECEIVER_EXPORTED)
                } else {
                    app.registerReceiver(receiver, filter)
                }
                registered = true
            } catch (e: Exception) {
                DiagLog.log(
                    DiagLog.SOURCE,
                    "privacyPause register FAILED " +
                        e.javaClass.simpleName)
            }
            // Audio-device removal is the truest "BT audio
            // gone" signal (no permission, actual route set).
            try {
                val am = app.getSystemService(
                    AudioManager::class.java)
                am?.registerAudioDeviceCallback(
                    object : AudioDeviceCallback() {
                        override fun onAudioDevicesAdded(
                            added: Array<out AudioDeviceInfo>
                        ) {
                            if (added.any { isBtAudio(it.type) }) {
                                btAudioPresent = true
                                ensurePolling()
                            }
                        }
                        override fun onAudioDevicesRemoved(
                            removed: Array<out AudioDeviceInfo>
                        ) {
                            if (removed.any {
                                    isBtAudio(it.type)
                                }) {
                                onBtAudioDisconnected(app)
                            }
                        }
                    }, handler)
            } catch (t: Throwable) { /* profile route stays */ }
        }
        btAudioPresent = btAudioPresent(app)
        if (btAudioPresent) ensurePolling()
    }

    private fun onProfileEvent(app: Context, intent: Intent) {
        when (intent.getIntExtra(
            BluetoothProfile.EXTRA_STATE, -1)) {
            BluetoothProfile.STATE_CONNECTED -> {
                btAudioPresent = true
                ensurePolling()
            }
            BluetoothProfile.STATE_DISCONNECTED ->
                onBtAudioDisconnected(app)
        }
    }

    private fun ensurePolling() {
        if (polling) return
        polling = true
        handler.removeCallbacks(routePoll)
        handler.post(routePoll)
    }

    private fun isBtAudio(type: Int): Boolean = type in setOf(
        AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
        AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
        AudioDeviceInfo.TYPE_BLE_HEADSET,
        AudioDeviceInfo.TYPE_BLE_SPEAKER,
        AudioDeviceInfo.TYPE_HEARING_AID
    )

    private fun btAudioPresent(app: Context): Boolean = try {
        val am = app.getSystemService(AudioManager::class.java)
            ?: return false
        am.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
            .any { isBtAudio(it.type) }
    } catch (t: Throwable) { false }

    /**
     * Route media is actually using right now: the active
     * playback configuration's device when the platform
     * reports one, else the A2DP/wired flags, else speaker
     * (BT present but not routed = already audible).
     */
    private fun currentRoute(
        app: Context
    ): PrivacyPauseLogic.Route {
        val am = app.getSystemService(AudioManager::class.java)
            ?: return PrivacyPauseLogic.Route.UNKNOWN
        try {
            // playerState is hidden API; the first config
            // carrying a device is the routed playback.
            val active = am.activePlaybackConfigurations
                .firstOrNull { it.audioDeviceInfo != null }
            val type = active?.audioDeviceInfo?.type
            if (type != null) {
                return when {
                    isBtAudio(type) ->
                        PrivacyPauseLogic.Route.BLUETOOTH
                    type == AudioDeviceInfo.TYPE_WIRED_HEADSET ||
                        type ==
                            AudioDeviceInfo.TYPE_WIRED_HEADPHONES ||
                        type == AudioDeviceInfo.TYPE_USB_HEADSET ->
                        PrivacyPauseLogic.Route.WIRED
                    type ==
                        AudioDeviceInfo.TYPE_BUILTIN_SPEAKER ||
                        type ==
                            AudioDeviceInfo.TYPE_BUILTIN_EARPIECE ->
                        PrivacyPauseLogic.Route.SPEAKER
                    else -> PrivacyPauseLogic.Route.UNKNOWN
                }
            }
        } catch (t: Throwable) { /* flags below */ }
        @Suppress("DEPRECATION")
        return when {
            am.isWiredHeadsetOn ->
                PrivacyPauseLogic.Route.WIRED
            @Suppress("DEPRECATION")
            am.isBluetoothA2dpOn ->
                PrivacyPauseLogic.Route.BLUETOOTH
            else -> PrivacyPauseLogic.Route.SPEAKER
        }
    }

    private fun onBtAudioDisconnected(app: Context) {
        if (!PrivacyPauseLogic.ENABLED) return
        // Snapshot BEFORE acting: cached route (polled while
        // BT was present), playing/call/DND read now.
        // Poll ticks 1s while BT is present, so a real
        // disconnect has a fresh route; a stale cache (old
        // session, late profile event) must not pause media
        // that is already on the speaker.
        val routeAgeMs = SystemClock.elapsedRealtime() -
            routeAtMs
        val route = if (routeAtMs > 0L && routeAgeMs <= 5_000L) {
            routeBefore
        } else PrivacyPauseLogic.Route.UNKNOWN
        val am = app.getSystemService(AudioManager::class.java)
        val callActive = am?.mode == AudioManager.MODE_IN_CALL ||
            am?.mode == AudioManager.MODE_IN_COMMUNICATION
        val nm = app.getSystemService(
            NotificationManager::class.java)
        val filter = nm?.currentInterruptionFilter
            ?: NotificationManager.INTERRUPTION_FILTER_ALL
        val dnd = filter !=
            NotificationManager.INTERRUPTION_FILTER_ALL &&
            filter !=
                NotificationManager.INTERRUPTION_FILTER_UNKNOWN
        val snapshot = PrivacyPauseLogic.Snapshot(
            event = PrivacyPauseLogic.Event
                .BT_AUDIO_DISCONNECTED,
            mediaPlaying = MediaSource.isAnyPlaying(app),
            routeBefore = route,
            callActive = callActive,
            dndActive = dnd
        )
        val now = SystemClock.elapsedRealtime()
        val decision = PrivacyPauseLogic.decide(
            snapshot, now, lastPauseAtMs)
        DiagLog.log(
            DiagLog.SOURCE,
            "privacyPause route=$route " +
                "playing=${snapshot.mediaPlaying} " +
                "call=$callActive dnd=$dnd " +
                "decision=${decision.reason}")
        if (decision.shouldPause) {
            lastPauseAtMs = now
            MediaSource.pauseForPrivacy(app)
        }
        // Re-evaluate presence: another BT device may remain.
        btAudioPresent = btAudioPresent(app)
        if (btAudioPresent) ensurePolling()
    }
}

/**
 * Network speed (opt-in, default OFF): TrafficStats is read
 * ONLY while the pref is on (pref-change listener starts /
 * stops the 1s poll; no background polling when off).
 * Publishes pill text for the idle pill; hidden under
 * 1 KB/s total so idle stays clean.
 */
object NetworkSpeedSource {
    private val handler = Handler(Looper.getMainLooper())
    private var appContext: Context? = null
    private var listenerRegisteredOn: SharedPreferences? = null
    private var polling = false
    private var prev: NetworkSpeedLogic.Sample? = null
    private var smoothed: NetworkSpeedLogic.Speed? = null

    private val _pillText = MutableStateFlow<String?>(null)
    /** "↓ 1.5 MB/s  ↑ 320 KB/s", or null = show nothing. */
    val pillText: StateFlow<String?> = _pillText
    private val _downWing = MutableStateFlow<String?>(null)
    private val _upWing = MutableStateFlow<String?>(null)
    /** Compact wing pair for the idle pill (v4.2.78). */
    val downWing: StateFlow<String?> = _downWing
    val upWing: StateFlow<String?> = _upWing
    private fun publishSpeed(speed: NetworkSpeedLogic.Speed?) {
        val show = speed != null &&
            NetworkSpeedLogic.shouldShow(enabled = true, speed)
        _pillText.value = if (show)
            NetworkSpeedLogic.formatPair(speed!!) else null
        _downWing.value = if (show)
            NetworkSpeedLogic.formatDownWing(speed!!) else null
        _upWing.value = if (show)
            NetworkSpeedLogic.formatUpWing(speed!!) else null
    }

    val enabled: Boolean
        get() = prefBool(
            NetworkSpeedLogic.PREF_KEY,
            NetworkSpeedLogic.DEFAULT_ENABLED)

    private val poll = object : Runnable {
        override fun run() {
            val app = appContext ?: run {
                polling = false; return
            }
            try {
                if (!enabled) {
                    stopPolling()
                    return
                }
                // Master off / screen gated: no stats read,
                // no text; the tick only re-checks the gate.
                if (!Prefs.masterEnabled ||
                    IslandState.state.value.gateHidden
                ) {
                    publishSpeed(null)
                    prev = null; smoothed = null
                } else {
                    val cur = NetworkSpeedLogic.Sample(
                        rxBytes = TrafficStats
                            .getTotalRxBytes(),
                        txBytes = TrafficStats
                            .getTotalTxBytes(),
                        atMs = SystemClock.elapsedRealtime()
                    )
                    val p = prev
                    prev = cur
                    if (p != null) {
                        val raw = NetworkSpeedLogic
                            .speedBetween(p, cur)
                        if (raw == null) {
                            // Counter reset / unsupported:
                            // re-baseline, show nothing.
                            smoothed = null
                            publishSpeed(null)
                        } else {
                            val sm = NetworkSpeedLogic
                                .smooth(smoothed, raw)
                            smoothed = sm
                            publishSpeed(sm)
                        }
                    }
                }
            } catch (t: Throwable) {
                publishSpeed(null)
                prev = null; smoothed = null
            }
            if (polling) handler.postDelayed(this, 1_000L)
        }
    }

    fun start(context: Context) {
        val app = context.applicationContext
        appContext = app
        Prefs.init(app)
        // Prefs can swap its underlying store during init;
        // re-register when the object identity changes.
        val raw = try { Prefs.raw } catch (t: Throwable) { null }
        if (raw != null && raw !== listenerRegisteredOn) {
            try {
                listenerRegisteredOn
                    ?.unregisterOnSharedPreferenceChangeListener(
                        prefListener)
                raw.registerOnSharedPreferenceChangeListener(
                    prefListener)
                listenerRegisteredOn = raw
            } catch (t: Throwable) { /* anchor re-checks */ }
        }
        if (enabled) startPolling() else stopPolling()
    }

    private val prefListener =
        SharedPreferences.OnSharedPreferenceChangeListener {
                _, key ->
            if (key == NetworkSpeedLogic.PREF_KEY) {
                if (enabled) startPolling() else stopPolling()
            }
            if (key == BatterySaverPolicy.PREF_KEY ||
                key == BatterySaverPolicy
                    .PREF_SUGGEST_DISMISSED_AT
            ) {
                appContext?.let { BatterySaverSource.refresh(it) }
            }
        }

    private fun startPolling() {
        if (polling) return
        polling = true
        prev = null; smoothed = null
        handler.removeCallbacks(poll)
        handler.post(poll)
        DiagLog.log(DiagLog.SOURCE, "networkSpeed poll start")
    }

    private fun stopPolling() {
        if (polling) {
            DiagLog.log(DiagLog.SOURCE, "networkSpeed poll stop")
        }
        polling = false
        handler.removeCallbacks(poll)
        prev = null; smoothed = null
        publishSpeed(null)
    }
}

/**
 * Battery Saver policy read: user toggle pref + system
 * power-save + live battery level/charging feed
 * [BatterySaverPolicy.policy]. Refreshed on power-save
 * broadcasts and pref changes; consumers gate decorative
 * motion (vinyl) / blur on it. Never hides the island.
 */
object BatterySaverSource {
    private var registered = false
    private val _policy =
        MutableStateFlow<BatterySaverPolicy.Policy?>(null)
    val policyFlow: StateFlow<BatterySaverPolicy.Policy?> =
        _policy

    fun start(context: Context) {
        val app = context.applicationContext
        Prefs.init(app)
        if (!registered) {
            val receiver = object : BroadcastReceiver() {
                override fun onReceive(c: Context, i: Intent) =
                    safeCallback("batterySaver") { refresh(app) }
            }
            try {
                app.registerReceiver(
                    receiver,
                    IntentFilter(
                        PowerManager
                            .ACTION_POWER_SAVE_MODE_CHANGED))
                registered = true
            } catch (e: Exception) {
                DiagLog.log(
                    DiagLog.SOURCE,
                    "batterySaver register FAILED " +
                        e.javaClass.simpleName)
            }
        }
        refresh(app)
    }

    fun refresh(context: Context) {
        _policy.value = policy(context)
    }

    /** Current policy, read live (safe from any thread). */
    fun policy(context: Context): BatterySaverPolicy.Policy {
        val app = context.applicationContext
        Prefs.init(app)
        val pm = app.getSystemService(PowerManager::class.java)
        val level = BatterySource.level
        return BatterySaverPolicy.policy(
            BatterySaverPolicy.Input(
                userEnabled = prefBool(
                    BatterySaverPolicy.PREF_KEY,
                    BatterySaverPolicy.DEFAULT_ENABLED),
                systemPowerSaveMode =
                    pm?.isPowerSaveMode == true,
                // 0 = not read yet: unknown, never "low".
                batteryPercent = if (level > 0) level else -1,
                isCharging = BatterySource.charging,
                suggestionDismissedAtMs = prefLong(
                    BatterySaverPolicy
                        .PREF_SUGGEST_DISMISSED_AT, 0L),
                nowMs = System.currentTimeMillis()
            )
        )
    }
}

/**
 * Clean status bar reconcile anchor (never-stuck net).
 * [CleanStatusBar.reconcile] is the only writer; this object
 * only decides WHEN it runs: service/boot anchors (via
 * IslandService), master toggle and the feature's own
 * toggle/slots (pref listener, so a toggle made while the
 * service is alive — or a backup restore writing the pref —
 * reconciles without waiting for the next service start).
 * Exact restore is [CleanStatusBarLogic.restoreWrite]'s
 * contract: original snapshot back verbatim, key deleted
 * when it was absent, later user edits preserved.
 * Reconcile is idempotent (applied+readback = NOOP), so
 * overlapping anchors cannot double-apply. The listener
 * ignores the device-state keys reconcile itself writes
 * (applied/written/attempts/readback/original), so it can
 * never self-trigger.
 */
object CleanStatusBarAnchor {
    private var appContext: Context? = null
    private var listenerRegisteredOn: SharedPreferences? = null

    private val prefListener =
        SharedPreferences.OnSharedPreferenceChangeListener {
                _, key ->
            if (key == "master_enabled" ||
                key == "clean_status_bar_enabled" ||
                key == "clean_status_bar_slots"
            ) {
                appContext?.let { reconcileNow(it, "pref:$key") }
            }
        }

    /** Register the toggle listener + one reconcile pass. */
    fun start(context: Context) {
        val app = context.applicationContext
        appContext = app
        Prefs.init(app)
        // Prefs can swap its underlying store during init;
        // re-register when the object identity changes
        // (NetworkSpeedSource pattern).
        val raw = try { Prefs.raw } catch (t: Throwable) { null }
        if (raw != null && raw !== listenerRegisteredOn) {
            try {
                listenerRegisteredOn
                    ?.unregisterOnSharedPreferenceChangeListener(
                        prefListener)
                raw.registerOnSharedPreferenceChangeListener(
                    prefListener)
                listenerRegisteredOn = raw
            } catch (t: Throwable) { /* anchors re-check */ }
        }
        reconcileNow(app, "anchor-start")
    }

    /**
     * One reconcile pass. [masterOverride] lets boot/service
     * anchors force the restore side (master off / safe mode)
     * even if the stored master pref still reads on: desired
     * = enabled && master, so a false override can only
     * restore-or-noop, never apply.
     */
    fun reconcileNow(
        context: Context, reason: String,
        masterOverride: Boolean? = null
    ) {
        LaunchGuard.run("cleanStatusBar-reconcile-$reason") {
            val app = context.applicationContext
            Prefs.init(app)
            val master = masterOverride ?: Prefs.masterEnabled
            val action = CleanStatusBar.reconcile(
                app, Prefs.cleanStatusBarStore, master)
            DiagLog.log(
                DiagLog.SOURCE,
                "cleanStatusBar reconcile reason=$reason " +
                    "master=$master action=$action")
        }
    }
}

/**
 * Calendar next-event pill producer. Default OFF
 * (calendar_pill_enabled); inert without the READ_CALENDAR
 * grant even when the stored choice is on — the grant is
 * requested only from the settings toggle, never here.
 *
 * Query: CalendarContract.Instances over [now-24h, now+24h]
 * (the past half catches a long ongoing event; finished
 * ones are filtered by [CalendarPillLogic.nextEvent]),
 * off-main on a conflated worker. Publish: only ongoing /
 * starting-soon (lead 60 min) — an upcoming event hours
 * away is clutter and a live pill never auto-hides, so it
 * must not squat. No polling: one boundary wakeup from
 * [CalendarPillLogic.refreshDelayMs] (start-lead / start /
 * end, capped 15 min), a content observer for calendar
 * edits, pref listener for toggles, and service/boot
 * anchors. While the pill is visible a minute-aligned tick
 * republishes the countdown from the CACHED event list
 * (no query) so "in 5 min" stays true.
 *
 * Surface: reuses the COUNTDOWN card (80dp title+subtitle)
 * and its uniform 136x41 two-zone pill (calendar glyph
 * left, short countdown in the notch-safe right slot) —
 * there is no calendar CardType and a title across the
 * centre would sit under the camera. extra private=true
 * keeps the pet off it. stealIfNew=false: a calendar pill
 * never steals the collapsed slot from a live alert; it
 * surfaces when the slot frees / on swipe-cycle.
 */
object CalendarPillSource {
    const val CARD_ID = "calendar_next"
    private val ACCENT = Color(0xFF5AC8FA)

    private val handler = Handler(Looper.getMainLooper())
    private val worker = ConflatedWorker("calendar-pill")
    private var appContext: Context? = null
    private var listenerRegisteredOn: SharedPreferences? = null
    private var observerRegistered = false
    @Volatile private var generation = 0

    // Last queried events + published identity, for the
    // minute tick and swipe-dismiss inference.
    @Volatile private var cachedEvents:
        List<CalendarPillLogic.EventInput> = emptyList()
    private var lastPublishedIdentity: String? = null
    private var dismissedIdentity: String? = null
    private var countdownDismissedSnapshot: Boolean? = null

    private val boundaryWake = Runnable {
        appContext?.let { refresh(it, "boundary") }
    }
    private val minuteTick = Runnable {
        appContext?.let { publishCached(it, "minute") }
    }
    private val observerRefresh = Runnable {
        appContext?.let { refresh(it, "observer") }
    }
    private val contentObserver =
        object : ContentObserver(handler) {
            override fun onChange(selfChange: Boolean) {
                // Debounce: one edit can fire several rows.
                handler.removeCallbacks(observerRefresh)
                handler.postDelayed(observerRefresh, 500L)
            }
        }
    private val prefListener =
        SharedPreferences.OnSharedPreferenceChangeListener {
                _, key ->
            if (key == "calendar_pill_enabled" ||
                key == "master_enabled"
            ) {
                // A fresh toggle-on is a fresh consent to
                // show: clear any swipe-dismiss suppression.
                if (key == "calendar_pill_enabled") {
                    dismissedIdentity = null
                }
                appContext?.let { refresh(it, "pref:$key") }
            }
        }

    /** Gate: pref ON + master ON + grant held. Fail-closed. */
    private fun gateOpen(app: Context): Boolean = try {
        Prefs.init(app)
        Prefs.calendarPillEnabled && Prefs.masterEnabled &&
            app.checkSelfPermission(
                Manifest.permission.READ_CALENDAR
            ) == PackageManager.PERMISSION_GRANTED
    } catch (t: Throwable) { false }

    fun start(context: Context) {
        val app = context.applicationContext
        appContext = app
        Prefs.init(app)
        val raw = try { Prefs.raw } catch (t: Throwable) { null }
        if (raw != null && raw !== listenerRegisteredOn) {
            try {
                listenerRegisteredOn
                    ?.unregisterOnSharedPreferenceChangeListener(
                        prefListener)
                raw.registerOnSharedPreferenceChangeListener(
                    prefListener)
                listenerRegisteredOn = raw
            } catch (t: Throwable) { /* anchors re-check */ }
        }
        refresh(app, "anchor-start")
    }

    /**
     * Full re-evaluate: gate, query (off-main), publish,
     * schedule the next boundary. Gate closed (off / master
     * off / no grant) removes the card and every wakeup —
     * no observer, no timer, no query while off.
     */
    fun refresh(context: Context, reason: String) {
        val app = context.applicationContext
        appContext = app
        if (!gateOpen(app)) {
            teardown(app, reason)
            return
        }
        setObserver(app, true)
        val gen = ++generation
        worker.submit {
            val now = System.currentTimeMillis()
            val events = queryInstances(app, now)
            handler.post {
                // Stale result (toggle/refresh raced the
                // query): the newer pass owns the surface.
                if (gen != generation) return@post
                cachedEvents = events
                publish(app, events, now, reason)
                scheduleBoundary(events, now)
            }
        }
    }

    /**
     * Hard remove for anchors that must not publish even if
     * the stored prefs read on (safe mode, master-off stop):
     * card gone, wakeups/observer cancelled, in-flight query
     * invalidated. The next healthy anchor re-evaluates.
     */
    fun remove(context: Context, reason: String) {
        teardown(context.applicationContext, reason)
    }

    private fun teardown(app: Context, reason: String) {
        generation++
        handler.removeCallbacks(boundaryWake)
        handler.removeCallbacks(minuteTick)
        handler.removeCallbacks(observerRefresh)
        setObserver(app, false)
        cachedEvents = emptyList()
        lastPublishedIdentity = null
        dismissedIdentity = null
        IslandState.removeCardNow(CARD_ID)
        DiagLog.log(
            DiagLog.SOURCE,
            "calendarPill off reason=$reason")
    }

    private fun setObserver(app: Context, on: Boolean) {
        if (on == observerRegistered) return
        try {
            if (on) {
                app.contentResolver.registerContentObserver(
                    CalendarContract.Events.CONTENT_URI,
                    true, contentObserver)
            } else {
                app.contentResolver
                    .unregisterContentObserver(contentObserver)
            }
            observerRegistered = on
        } catch (t: Throwable) {
            // No observer = boundary/anchor refresh only;
            // never crash an anchor over calendar edits.
            DiagLog.log(
                DiagLog.SOURCE,
                "calendarPill observer FAILED " +
                    t.javaClass.simpleName)
        }
    }

    private fun scheduleBoundary(
        events: List<CalendarPillLogic.EventInput>, now: Long
    ) {
        handler.removeCallbacks(boundaryWake)
        // Null = nothing in the horizon; the observer and
        // the next service/boot/toggle anchor re-check.
        val delay = CalendarPillLogic.refreshDelayMs(events, now)
            ?: return
        handler.postDelayed(boundaryWake, delay)
    }

    /** Minute tick: countdown text from cache, no query. */
    private fun publishCached(app: Context, reason: String) {
        if (!gateOpen(app)) {
            refresh(app, "tick-gate-closed")
            return
        }
        publish(app, cachedEvents,
            System.currentTimeMillis(), reason)
    }

    private fun publish(
        app: Context,
        events: List<CalendarPillLogic.EventInput>,
        now: Long, reason: String
    ) {
        handler.removeCallbacks(minuteTick)
        val next = CalendarPillLogic.nextEvent(events, now)
        if (!CalendarPillLogic.pillVisible(next) || next == null) {
            lastPublishedIdentity = null
            IslandState.removeCardNow(CARD_ID)
            return
        }
        val ev = next.event
        val identity = "${ev.id}:${ev.startMs}"
        if (identity != dismissedIdentity) {
            dismissedIdentity = null
        }
        val present = IslandState.state.value.cards.any {
            it.id == CARD_ID
        }
        // Swipe-dismiss inference (CountdownSource pattern):
        // we published this exact event, it is gone, and the
        // gate is still open = the user dismissed it (or
        // swipe-cleared the stack; locked rule: no
        // resurrection). Suppress this event only; the next
        // event shows normally. The overlay's COUNTDOWN
        // dismiss path also flips the real countdown's
        // dismissed pref — restore the snapshot taken at
        // publish when no real countdown card is present,
        // so dismissing a calendar pill can never hide the
        // user's countdown.
        if (!present && lastPublishedIdentity == identity &&
            dismissedIdentity == null
        ) {
            dismissedIdentity = identity
            val snapshot = countdownDismissedSnapshot
            val realCountdownPresent =
                IslandState.state.value.cards.any {
                    it.id == "countdown"
                }
            if (snapshot == false && !realCountdownPresent &&
                Prefs.countdownDismissed
            ) {
                Prefs.countdownDismissed = false
            }
            DiagLog.log(
                DiagLog.SOURCE,
                "calendarPill dismissed event suppressed")
        }
        if (dismissedIdentity == identity) {
            // Still wake at the boundary so the NEXT event
            // is picked up; no minute tick while hidden.
            return
        }
        countdownDismissedSnapshot = Prefs.countdownDismissed
        lastPublishedIdentity = identity
        IslandState.upsertCard(
            CardData(
                type = CardType.COUNTDOWN, id = CARD_ID,
                title = CalendarPillLogic.pillTitle(
                    ev.title, maxChars = 40),
                subtitle = subtitle(app, next),
                accent = ACCENT,
                contentIntent = eventIntent(app, ev),
                extra = mapOf(
                    "calendar" to "true",
                    "private" to "true",
                    "pillText" to pillText(next),
                    "calendarEventId" to ev.id.toString(),
                    "calendarStartMs" to ev.startMs.toString(),
                    "calendarEndMs" to
                        ev.effectiveEndMs.toString(),
                    "calendarPhase" to next.phase.name
                ),
                isOngoing = true
            ),
            stealIfNew = false
        )
        // Minute-aligned countdown freshness while visible.
        val toNextMinute = 60_000L - (now % 60_000L) + 250L
        handler.postDelayed(minuteTick, toNextMinute)
        DiagLog.log(
            DiagLog.SOURCE,
            "calendarPill publish reason=$reason " +
                "phase=${next.phase}")
    }

    /** Short right-slot text: fits the 56dp notch-safe slot. */
    private fun pillText(
        next: CalendarPillLogic.NextEvent
    ): String {
        if (next.phase == CalendarPillLogic.Phase.ONGOING) {
            val leftMin =
                (next.endsInMs + 59_999L) / 60_000L
            return if (leftMin <= 1L) "now"
                else "${leftMin}m left"
        }
        val mins = ((next.startsInMs + 30_000L) / 60_000L)
            .coerceAtLeast(1L)
        return when {
            mins < 60 -> "in ${mins}m"
            mins % 60L == 0L -> "in ${mins / 60}h"
            else -> "in ${mins / 60}h${mins % 60}m"
        }
    }

    private fun subtitle(
        app: Context, next: CalendarPillLogic.NextEvent
    ): String {
        val fmt = android.text.format.DateFormat
            .getTimeFormat(app)
        val ev = next.event
        val range = fmt.format(Date(ev.startMs)) + "–" +
            fmt.format(Date(ev.effectiveEndMs))
        val where = ev.location?.trim()
            ?.takeIf { it.isNotEmpty() }
        return buildString {
            append(CalendarPillLogic.countdownText(next))
            append(" · ").append(range)
            if (where != null) append(" · ").append(where)
        }
    }

    /** Tap opens the event in the calendar app. */
    private fun eventIntent(
        app: Context, ev: CalendarPillLogic.EventInput
    ): PendingIntent? = try {
        val uri = ContentUris.withAppendedId(
            CalendarContract.Events.CONTENT_URI, ev.id)
        val intent = Intent(Intent.ACTION_VIEW, uri)
            .putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME,
                ev.startMs)
            .putExtra(CalendarContract.EXTRA_EVENT_END_TIME,
                ev.effectiveEndMs)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        PendingIntent.getActivity(
            app, CARD_ID.hashCode(), intent,
            PendingIntent.FLAG_UPDATE_CURRENT or
                PendingIntent.FLAG_IMMUTABLE)
    } catch (t: Throwable) { null }

    /**
     * Instances in [now-24h, now+24h]. Rich projection
     * first (declined/cancelled truth); if an OEM provider
     * rejects a column, fall back to the basic set rather
     * than showing nothing forever. Any failure = empty
     * list = no pill, never a crash.
     */
    private fun queryInstances(
        app: Context, now: Long
    ): List<CalendarPillLogic.EventInput> {
        val rich = arrayOf(
            CalendarContract.Instances.EVENT_ID,
            CalendarContract.Instances.TITLE,
            CalendarContract.Instances.BEGIN,
            CalendarContract.Instances.END,
            CalendarContract.Instances.ALL_DAY,
            CalendarContract.Instances.EVENT_LOCATION,
            CalendarContract.Instances.CALENDAR_DISPLAY_NAME,
            CalendarContract.Instances.SELF_ATTENDEE_STATUS,
            "eventStatus" /* EventsColumns.EVENT_STATUS */
        )
        val basic = rich.copyOfRange(0, 7)
        return try {
            queryWith(app, now, rich)
        } catch (t: Throwable) {
            try {
                queryWith(app, now, basic)
            } catch (t2: Throwable) {
                DiagLog.log(
                    DiagLog.SOURCE,
                    "calendarPill query FAILED " +
                        t2.javaClass.simpleName)
                emptyList()
            }
        }
    }

    private fun queryWith(
        app: Context, now: Long, projection: Array<String>
    ): List<CalendarPillLogic.EventInput> {
        val begin = now - CalendarPillLogic.DEFAULT_HORIZON_MS
        val end = now + CalendarPillLogic.DEFAULT_HORIZON_MS
        val uri = CalendarContract.Instances.CONTENT_URI
            .buildUpon().apply {
                ContentUris.appendId(this, begin)
                ContentUris.appendId(this, end)
            }.build()
        val out = ArrayList<CalendarPillLogic.EventInput>()
        app.contentResolver.query(
            uri, projection, null, null,
            CalendarContract.Instances.BEGIN + " ASC"
        )?.use { c ->
            fun col(name: String) = c.getColumnIndex(name)
            val idI = col(CalendarContract.Instances.EVENT_ID)
            val titleI = col(CalendarContract.Instances.TITLE)
            val beginI = col(CalendarContract.Instances.BEGIN)
            val endI = col(CalendarContract.Instances.END)
            val allDayI = col(CalendarContract.Instances.ALL_DAY)
            val locI = col(
                CalendarContract.Instances.EVENT_LOCATION)
            val calI = col(
                CalendarContract.Instances.CALENDAR_DISPLAY_NAME)
            val selfI = col(
                CalendarContract.Instances.SELF_ATTENDEE_STATUS)
            val statusI = col(
                "eventStatus" /* EventsColumns.EVENT_STATUS */)
            while (c.moveToNext() && out.size < 200) {
                out += CalendarPillLogic.EventInput(
                    id = if (idI >= 0) c.getLong(idI) else 0L,
                    title = if (titleI >= 0)
                        c.getString(titleI) ?: "" else "",
                    startMs = if (beginI >= 0)
                        c.getLong(beginI) else 0L,
                    endMs = if (endI >= 0) c.getLong(endI) else 0L,
                    allDay = allDayI >= 0 &&
                        c.getInt(allDayI) != 0,
                    location = if (locI >= 0)
                        c.getString(locI) else null,
                    calendarName = if (calI >= 0)
                        c.getString(calI) else null,
                    declined = selfI >= 0 &&
                        c.getInt(selfI) ==
                        CalendarContract.Attendees
                            .ATTENDEE_STATUS_DECLINED,
                    cancelled = statusI >= 0 &&
                        c.getInt(statusI) ==
                        CalendarContract.Events.STATUS_CANCELED
                )
            }
        }
        return out
    }
}

/** One anchor for the Integration C producers. */
object IntegrationCSources {
    fun start(context: Context) {
        LaunchGuard.run("integrationC-privacyPause") {
            PrivacyPauseSource.start(context)
        }
        LaunchGuard.run("integrationC-networkSpeed") {
            NetworkSpeedSource.start(context)
        }
        LaunchGuard.run("integrationC-batterySaver") {
            BatterySaverSource.start(context)
        }
        LaunchGuard.run("integrationC-calendarPill") {
            CalendarPillSource.start(context)
        }
        LaunchGuard.run("integrationC-cleanStatusBar") {
            CleanStatusBarAnchor.start(context)
        }
    }
}

package com.mohnish.island

import android.app.NotificationManager
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.os.Handler
import android.os.Looper
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin

/**
 * Completion chimes for the island's own timer / Pomodoro /
 * countdown. Synthesised bell PCM via [AudioTrack] — no audio
 * assets, no INTERNET, no new permission.
 *
 * One short pass only (about 1.0–1.6 s), never a looping
 * alarm: the card + haptic already surface the event, the
 * chime just makes it audible from across the room. A tap on
 * the card stops it early — the coordinator wires its tap /
 * dismiss / stop paths to [CompletionSounds.stop].
 *
 * Respect rules, all checked at play time:
 *  - user toggle off        -> silent
 *  - ringer silent / vibrate -> silent (haptic still fires)
 *  - DND on (priority / none / alarms-only) -> silent
 *  - in a call / ringing     -> silent
 * Playback uses USAGE_NOTIFICATION, so the ring/notification
 * volume the user already set governs loudness; this code
 * never raises any stream volume. Audio focus is
 * GAIN_TRANSIENT_MAY_DUCK, so music dips under the chime and
 * comes back after, instead of pausing.
 */
enum class CompletionSound {
    TIMER_DONE,
    POMODORO_FOCUS_DONE,
    POMODORO_BREAK_DONE,
    COUNTDOWN_DONE,
    // Decide (v4.2.78): quiet wheel tick + win arpeggio.
    // One-shot chimes on the notification stream, never
    // the alarm loop below.
    DECIDE_TICK,
    DECIDE_WIN
}

/**
 * Pure decision + pattern logic. Android constants are kept
 * as plain ints (same convention as [VolumeLogic]) so this
 * stays unit-testable on the JVM without Android stubs.
 */
object CompletionSoundLogic {

    // AudioManager ringer modes.
    const val RINGER_SILENT = 0
    const val RINGER_VIBRATE = 1
    const val RINGER_NORMAL = 2

    // NotificationManager interruption filters (DND).
    const val DND_UNKNOWN = 0
    const val DND_ALL = 1
    const val DND_PRIORITY = 2
    const val DND_NONE = 3
    const val DND_ALARMS = 4

    // AudioManager audio modes.
    const val AUDIO_MODE_NORMAL = 0
    const val AUDIO_MODE_RINGTONE = 1
    const val AUDIO_MODE_IN_CALL = 2
    const val AUDIO_MODE_IN_COMMUNICATION = 3

    /**
     * May a completion chime sound right now?
     *
     * Only an ordinary, audible phone state qualifies: toggle
     * on, ringer normal, and DND either off ([DND_ALL]) or
     * unreadable ([DND_UNKNOWN], e.g. no notification-policy
     * access — the ringer check still applied). Priority /
     * none / alarms-only DND all suppress: a timer finishing
     * is not an alarm clock and not a starred contact.
     */
    fun shouldPlay(
        ringerMode: Int,
        interruptionFilter: Int,
        enabled: Boolean
    ): Boolean =
        enabled &&
            ringerMode == RINGER_NORMAL &&
            (interruptionFilter == DND_ALL ||
                interruptionFilter == DND_UNKNOWN)

    /** [shouldPlay] plus the in-call / ringing guard. */
    fun shouldPlay(
        ringerMode: Int,
        interruptionFilter: Int,
        enabled: Boolean,
        audioMode: Int
    ): Boolean =
        shouldPlay(ringerMode, interruptionFilter, enabled) &&
            audioMode == AUDIO_MODE_NORMAL

    /** One bell note; notes may overlap and blend. */
    data class Note(
        val freqHz: Float,
        val startMs: Int,
        val durationMs: Int
    )

    /**
     * Distinct, recognisable patterns in a pleasant register
     * (C5–C6, no shrill top end):
     *  - timer:     double rising ding — "done, done"
     *  - focus end: descending — wind down into the break
     *  - break end: ascending — back to work
     *  - countdown: four-note rising arpeggio — the moment
     *    arrived
     */
    fun pattern(sound: CompletionSound): List<Note> =
        when (sound) {
            CompletionSound.TIMER_DONE -> listOf(
                Note(659.25f, 0, 320),    // E5
                Note(880.00f, 220, 460),  // A5
                Note(659.25f, 820, 320),  // E5
                Note(880.00f, 1040, 560)  // A5
            )
            CompletionSound.POMODORO_FOCUS_DONE -> listOf(
                Note(783.99f, 0, 380),    // G5
                Note(659.25f, 300, 380),  // E5
                Note(523.25f, 600, 640)   // C5
            )
            CompletionSound.POMODORO_BREAK_DONE -> listOf(
                Note(523.25f, 0, 320),    // C5
                Note(659.25f, 240, 320),  // E5
                Note(783.99f, 480, 560)   // G5
            )
            CompletionSound.COUNTDOWN_DONE -> listOf(
                Note(523.25f, 0, 300),    // C5
                Note(659.25f, 170, 300),  // E5
                Note(783.99f, 340, 300),  // G5
                Note(1046.50f, 510, 700)  // C6
            )
            CompletionSound.DECIDE_TICK -> listOf(
                Note(1567.98f, 0, 70)     // G6, feather tick
            )
            CompletionSound.DECIDE_WIN -> listOf(
                Note(659.25f, 0, 260),    // E5
                Note(783.99f, 140, 260),  // G5
                Note(1046.50f, 280, 520)  // C6
            )
        }

    // ---- repeating completion ALARM (v4.2.78) -------------
    // Research (OPPO ColorOS Clock + Android alarm stream):
    // a finished timer is an ALARM, not a notification.
    // ColorOS Clock sounds+vibrates until Stop; Snooze
    // re-rings in 5 min; alarms/timers are not muted by
    // DND and ring through silent/vibrate because they use
    // the alarm stream (own volume slider). The old two
    // beeps on USAGE_NOTIFICATION failed a sleeping user.
    // Design here: USAGE_ALARM loop until Stop/Snooze on
    // the pill/card (pill tap = stop), gain escalates over
    // the first 30 s, hard cap 5 min of ringing (ColorOS
    // "ring duration" family), then silence with the done
    // card left standing. Ringer/DND do NOT gate (system
    // alarm-stream policy still applies — total-silence /
    // mode alarm blocks are the user's explicit choice and
    // we never raise stream volume). The user's own
    // completion-sound toggle DOES gate, and a live call
    // suppresses audio (vibration + card still surface).

    /** Hard cap on one ring session. */
    const val ALARM_MAX_RING_MS = 5L * 60_000L
    /** Snooze re-ring delay (ColorOS alarm pattern). */
    const val ALARM_SNOOZE_MS = 5L * 60_000L
    /** Silence between pattern repeats. */
    const val ALARM_CYCLE_GAP_MS = 900L

    /** Escalating gain scale by ring age: gentle first
     *  10 s (awake user taps stop), full after 30 s. */
    fun alarmGainAt(ringAgeMs: Long): Float = when {
        ringAgeMs < 10_000L -> 0.55f
        ringAgeMs < 30_000L -> 0.80f
        else -> 1.35f
    }

    /** May the alarm ring? Toggle + not in a call. Ringer
     *  silent/vibrate and DND deliberately absent: alarm
     *  stream semantics, like the Clock timer. */
    fun shouldRingAlarm(enabled: Boolean, audioMode: Int): Boolean =
        enabled && audioMode == AUDIO_MODE_NORMAL

    fun alarmExpired(ringAgeMs: Long): Boolean =
        ringAgeMs >= ALARM_MAX_RING_MS

    /** End of the last note, ms from pattern start. */
    fun totalMs(sound: CompletionSound): Int =
        pattern(sound).maxOf { it.startMs + it.durationMs }
}

object CompletionSounds {

    private const val SAMPLE_RATE = 22050

    // Peak of a single note is ~0.44 of full scale on the
    // notification stream: clearly audible at a normal ring
    // volume, never a blast. Overlapping notes are clamped.
    private const val GAIN = 0.30f
    private const val CLAMP = 0.92f

    private val lock = Any()
    private val mainHandler = Handler(Looper.getMainLooper())

    private var track: AudioTrack? = null
    private var focusRequest: AudioFocusRequest? = null
    private var audioManager: AudioManager? = null
    private var releaseRunnable: Runnable? = null
    private var generation = 0

    /**
     * Play [sound] once if the phone state allows it (see
     * [CompletionSoundLogic.shouldPlay]); ringer mode, DND
     * filter and call state are read from [context] here.
     * [enabled] is the user's completion-sound toggle — pass
     * the pref when one exists; defaults on, like a normal
     * timer. A new chime replaces any chime still playing.
     *
     * Returns true only if playback actually started, so the
     * coordinator can tell "rang" from "suppressed".
     * Never throws.
     */
    fun play(
        context: Context,
        sound: CompletionSound,
        enabled: Boolean = true
    ): Boolean = try {
        val app = context.applicationContext
        val am = app.getSystemService(AudioManager::class.java)
        if (am == null) {
            false
        } else {
            val nm = app.getSystemService(
                NotificationManager::class.java
            )
            play(
                app, sound, enabled,
                ringerMode = am.ringerMode,
                interruptionFilter = nm?.currentInterruptionFilter
                    ?: CompletionSoundLogic.DND_UNKNOWN,
                audioMode = am.mode
            )
        }
    } catch (t: Throwable) {
        false
    }

    /**
     * Same as [play] with the phone state passed in, for a
     * coordinator that already read it. Values are the raw
     * AudioManager / NotificationManager ints.
     */
    fun play(
        context: Context,
        sound: CompletionSound,
        enabled: Boolean,
        ringerMode: Int,
        interruptionFilter: Int,
        audioMode: Int = CompletionSoundLogic.AUDIO_MODE_NORMAL
    ): Boolean {
        if (!CompletionSoundLogic.shouldPlay(
                ringerMode, interruptionFilter, enabled, audioMode
            )
        ) {
            DiagLog.log(
                DiagLog.STATE,
                "completionSound suppressed sound=$sound " +
                    "enabled=$enabled ringer=$ringerMode " +
                    "dnd=$interruptionFilter mode=$audioMode"
            )
            return false
        }
        // A ringing completion alarm outranks one-shot
        // chimes (Decide tick/win): never cut it for a tick.
        if (alarmRingingFlow.value) return false
        // A new completion replaces a chime still playing.
        // Stop first, before requesting focus, so the old
        // request's focus-loss callback can never land after
        // the swap and kill the new chime.
        stopChimeOnly()
        var grantedFocus: AudioFocusRequest? = null
        var focusManager: AudioManager? = null
        var handedOver = false
        return try {
            val app = context.applicationContext
            val am = app.getSystemService(AudioManager::class.java)
                ?: return false
            focusManager = am
            val attrs = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_NOTIFICATION)
                .setContentType(
                    AudioAttributes.CONTENT_TYPE_SONIFICATION
                )
                .build()
            lateinit var focus: AudioFocusRequest
            focus = AudioFocusRequest.Builder(
                AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK
            )
                .setAudioAttributes(attrs)
                .setOnAudioFocusChangeListener(
                    { change ->
                        // Something more important took focus
                        // (call, another alarm): stop, don't
                        // fight it. CAN_DUCK keeps playing.
                        // Identity guard: a stale callback for
                        // a replaced chime must not stop the
                        // current one.
                        val mine = synchronized(lock) {
                            focusRequest === focus
                        }
                        if (mine && (change ==
                            AudioManager.AUDIOFOCUS_LOSS ||
                            change ==
                            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT)
                        ) stop()
                    },
                    mainHandler
                )
                .build()
            if (am.requestAudioFocus(focus) !=
                AudioManager.AUDIOFOCUS_REQUEST_GRANTED
            ) {
                DiagLog.log(
                    DiagLog.STATE,
                    "completionSound focus denied sound=$sound"
                )
                return false
            }
            grantedFocus = focus

            val samples = synth(sound)
            val newTrack = AudioTrack.Builder()
                .setAudioAttributes(attrs)
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setSampleRate(SAMPLE_RATE)
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setChannelMask(
                            AudioFormat.CHANNEL_OUT_MONO
                        )
                        .build()
                )
                .setBufferSizeInBytes(samples.size * 2)
                .setTransferMode(AudioTrack.MODE_STATIC)
                .build()
            newTrack.write(samples, 0, samples.size)

            synchronized(lock) {
                // Concurrent play() race: whoever swaps last
                // wins, the loser's track/focus are released.
                stopLocked()
                val gen = ++generation
                track = newTrack
                focusRequest = focus
                audioManager = am
                handedOver = true
                val release = Runnable {
                    synchronized(lock) {
                        // A newer chime replaced this one;
                        // its own release is already queued.
                        if (gen == generation) stopLocked()
                    }
                }
                releaseRunnable = release
                mainHandler.postDelayed(
                    release,
                    CompletionSoundLogic.totalMs(sound) + 200L
                )
            }
            newTrack.play()
            DiagLog.log(
                DiagLog.STATE,
                "completionSound play sound=$sound"
            )
            true
        } catch (t: Throwable) {
            DiagLog.log(
                DiagLog.STATE,
                "completionSound FAILED ${t.javaClass.simpleName}"
            )
            if (handedOver) {
                stop()
            } else if (grantedFocus != null) {
                // Focus was granted but playback never took
                // ownership: hand it back or music stays
                // ducked forever.
                runCatching {
                    focusManager?.abandonAudioFocusRequest(
                        grantedFocus
                    )
                }
            }
            false
        }
    }

    /**
     * Stop the chime now and hand audio focus back (music
     * un-ducks). This is the tap callback: wire card tap /
     * swipe-dismiss / timer-stop / Pomodoro-stop to it.
     * Safe from any thread, safe when nothing is playing.
     * Returns true if a chime was actually cut short.
     */
    fun stop(): Boolean {
        val wasRinging = alarmRingingFlow.value ||
            snoozeRunnable != null
        cancelAlarmLocked()
        val cut = synchronized(lock) { stopLocked() }
        return cut || wasRinging
    }

    private fun stopChimeOnly(): Boolean =
        synchronized(lock) { stopLocked() }

    /** Tap-handler form of [stop], for `onClick =` wiring. */
    fun onTap(): () -> Unit = { stop() }

    fun isPlaying(): Boolean = synchronized(lock) {
        track?.playState == AudioTrack.PLAYSTATE_PLAYING
    }

    /** Caller must hold [lock]. */
    private fun stopLocked(): Boolean {
        val oldTrack = track
        val oldFocus = focusRequest
        val am = audioManager
        val release = releaseRunnable
        track = null
        focusRequest = null
        audioManager = null
        releaseRunnable = null
        if (release != null) {
            mainHandler.removeCallbacks(release)
        }
        if (oldTrack == null) return false
        runCatching { oldTrack.pause() }
        runCatching { oldTrack.flush() }
        runCatching { oldTrack.release() }
        if (am != null && oldFocus != null) {
            runCatching { am.abandonAudioFocusRequest(oldFocus) }
        }
        return true
    }

    // ---- repeating alarm engine ---------------------------
    private val alarmRingingFlow =
        kotlinx.coroutines.flow.MutableStateFlow(false)
    /** True while a completion alarm is ringing; the done
     *  card shows Stop/Snooze from this. */
    val alarmRinging: kotlinx.coroutines.flow.StateFlow<Boolean> =
        alarmRingingFlow
    private var alarmRunnable: Runnable? = null
    private var snoozeRunnable: Runnable? = null
    private var alarmSound: CompletionSound? = null
    private var alarmApp: Context? = null
    private var alarmStartedAtMs = 0L
    private var alarmCycle = 0
    private var alarmGeneration = 0

    fun isAlarmRinging(): Boolean = alarmRingingFlow.value
    fun isAlarmSnoozed(): Boolean = snoozeRunnable != null

    /**
     * Start the repeating completion alarm (timer /
     * Pomodoro phase / countdown moment). Rings on the
     * alarm stream until [stop] (pill/card tap, Stop) or
     * [snoozeAlarm], escalating, capped at
     * [CompletionSoundLogic.ALARM_MAX_RING_MS]. Returns
     * false when suppressed (toggle off / in a call) —
     * caller still surfaces card + haptic.
     */
    fun startAlarm(
        context: Context,
        sound: CompletionSound,
        enabled: Boolean = true
    ): Boolean {
        val app = context.applicationContext
        val am = app.getSystemService(AudioManager::class.java)
            ?: return false
        if (!CompletionSoundLogic.shouldRingAlarm(
                enabled, am.mode)) {
            DiagLog.log(
                DiagLog.STATE,
                "completionAlarm suppressed sound=$sound " +
                    "enabled=$enabled mode=${am.mode}")
            return false
        }
        cancelAlarmLocked()
        stopChimeOnly()
        val gen = synchronized(lock) {
            alarmSound = sound
            alarmApp = app
            alarmStartedAtMs = System.currentTimeMillis()
            alarmCycle = 0
            ++alarmGeneration
        }
        alarmRingingFlow.value = true
        DiagLog.log(
            DiagLog.STATE, "completionAlarm start sound=$sound")
        playAlarmCycle(gen)
        return true
    }

    /** Snooze: silence now, ring again in 5 min (ColorOS
     *  pattern). No-op when nothing is ringing/snoozed. */
    fun snoozeAlarm(): Boolean {
        val sound = alarmSound ?: return false
        val app = alarmApp ?: return false
        if (!alarmRingingFlow.value &&
            snoozeRunnable == null) return false
        // Stop the ring but keep the pending re-ring.
        alarmRunnable?.let { mainHandler.removeCallbacks(it) }
        alarmRunnable = null
        alarmRingingFlow.value = false
        stopChimeOnly()
        snoozeRunnable?.let { mainHandler.removeCallbacks(it) }
        val gen = synchronized(lock) { ++alarmGeneration }
        val r = Runnable {
            synchronized(lock) {
                if (gen != alarmGeneration) return@Runnable
                snoozeRunnable = null
            }
            startAlarm(app, sound,
                enabled = Prefs.completionSoundEnabled)
        }
        snoozeRunnable = r
        mainHandler.postDelayed(
            r, CompletionSoundLogic.ALARM_SNOOZE_MS)
        DiagLog.log(
            DiagLog.STATE, "completionAlarm snoozed sound=$sound")
        return true
    }

    private fun cancelAlarmLocked() {
        synchronized(lock) { alarmGeneration++ }
        alarmRunnable?.let { mainHandler.removeCallbacks(it) }
        alarmRunnable = null
        snoozeRunnable?.let { mainHandler.removeCallbacks(it) }
        snoozeRunnable = null
        if (alarmRingingFlow.value) {
            DiagLog.log(DiagLog.STATE, "completionAlarm stop")
        }
        alarmRingingFlow.value = false
    }

    private fun playAlarmCycle(gen: Int) {
        val sound = alarmSound ?: return
        val app = alarmApp ?: return
        val age = System.currentTimeMillis() - alarmStartedAtMs
        if (CompletionSoundLogic.alarmExpired(age)) {
            DiagLog.log(
                DiagLog.STATE,
                "completionAlarm cap reached sound=$sound")
            cancelAlarmLocked()
            stopChimeOnly()
            return
        }
        try {
            val am = app.getSystemService(AudioManager::class.java)
                ?: return
            // Call started mid-ring: yield, don't blast.
            if (am.mode !=
                CompletionSoundLogic.AUDIO_MODE_NORMAL) {
                cancelAlarmLocked()
                stopChimeOnly()
                return
            }
            val attrs = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ALARM)
                .setContentType(
                    AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()
            // Hold focus for the whole ring (duck music);
            // re-requesting each cycle is idempotent here
            // because stopLocked abandons the old request
            // only when the track slot swaps below.
            lateinit var focus: AudioFocusRequest
            focus = AudioFocusRequest.Builder(
                AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK
            )
                .setAudioAttributes(attrs)
                .setOnAudioFocusChangeListener(
                    { change ->
                        val mine = synchronized(lock) {
                            focusRequest === focus
                        }
                        if (mine && (change ==
                            AudioManager.AUDIOFOCUS_LOSS ||
                            change == AudioManager
                                .AUDIOFOCUS_LOSS_TRANSIENT)
                        ) stop()
                    },
                    mainHandler
                )
                .build()
            if (am.requestAudioFocus(focus) !=
                AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
                // Focus denied (call etc.): retry next cycle
                // slot rather than dying silently forever.
                scheduleNextAlarmCycle(gen, sound)
                return
            }
            val samples = synth(
                sound,
                CompletionSoundLogic.alarmGainAt(age))
            val newTrack = AudioTrack.Builder()
                .setAudioAttributes(attrs)
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setSampleRate(SAMPLE_RATE)
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setChannelMask(
                            AudioFormat.CHANNEL_OUT_MONO)
                        .build()
                )
                .setBufferSizeInBytes(samples.size * 2)
                .setTransferMode(AudioTrack.MODE_STATIC)
                .build()
            newTrack.write(samples, 0, samples.size)
            synchronized(lock) {
                if (gen != alarmGeneration) {
                    runCatching { newTrack.release() }
                    runCatching {
                        am.abandonAudioFocusRequest(focus)
                    }
                    return
                }
                stopLocked()
                track = newTrack
                focusRequest = focus
                audioManager = am
                releaseRunnable = null
            }
            newTrack.play()
            // Vibration: first cycle + every 4th (~10 s),
            // a sleeping user feels it through the pillow.
            if (alarmCycle % 4 == 0) {
                Actions.hapticKind(
                    app, Actions.HapticKind.ALARM)
            }
            alarmCycle++
        } catch (t: Throwable) {
            DiagLog.log(
                DiagLog.STATE,
                "completionAlarm FAILED ${t.javaClass.simpleName}")
        }
        scheduleNextAlarmCycle(gen, sound)
    }

    private fun scheduleNextAlarmCycle(
        gen: Int, sound: CompletionSound
    ) {
        val r = Runnable {
            if (gen != alarmGeneration) return@Runnable
            if (!alarmRingingFlow.value) return@Runnable
            playAlarmCycle(gen)
        }
        alarmRunnable = r
        mainHandler.postDelayed(
            r,
            CompletionSoundLogic.totalMs(sound) +
                CompletionSoundLogic.ALARM_CYCLE_GAP_MS)
    }

    /**
     * Bell-ish PCM: fundamental + soft 2nd/3rd harmonics,
     * fast attack (no click), exponential decay. ~30k
     * samples, synthesised synchronously in a few ms so
     * [stop] semantics stay exact — no thread race where a
     * tap lands before playback starts.
     */
    private fun synth(
        sound: CompletionSound, gainScale: Float = 1f
    ): ShortArray {
        val notes = CompletionSoundLogic.pattern(sound)
        val totalSamples =
            SAMPLE_RATE * CompletionSoundLogic.totalMs(sound) / 1000
        val mix = FloatArray(totalSamples)
        for (note in notes) {
            val start = SAMPLE_RATE * note.startMs / 1000
            val count = SAMPLE_RATE * note.durationMs / 1000
            val attack = (SAMPLE_RATE * 8 / 1000).coerceAtLeast(1)
            for (i in 0 until count) {
                val idx = start + i
                if (idx >= mix.size) break
                val t = i.toFloat() / SAMPLE_RATE
                val frac = i.toFloat() / count
                val attackGain =
                    if (i < attack) i.toFloat() / attack else 1f
                // Exponential bell decay + clean tail to zero.
                val tail =
                    if (frac > 0.85f) (1f - frac) / 0.15f else 1f
                val env = attackGain *
                    exp(-3.0f * frac) * tail
                val phase = 2.0 * PI * note.freqHz * t
                val value = sin(phase) +
                    0.35 * sin(2.0 * phase) +
                    0.12 * sin(3.0 * phase)
                mix[idx] += (value * env).toFloat()
            }
        }
        return ShortArray(totalSamples) { i ->
            (mix[i] * GAIN * gainScale).coerceIn(-CLAMP, CLAMP)
                .times(Short.MAX_VALUE).toInt().toShort()
        }
    }
}

package com.mohnish.island

import android.app.NotificationManager
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import kotlin.math.PI
import kotlin.math.sin

/** v4.2.50 pet chirps: synthesised PCM, no audio assets.
 *  Sound default OFF; respects silent / DND / call / music. */
enum class PetChirp { TAP, TICKLE, HOP, EAT, LEVEL_UP, BOOP }

object PetSound {
    fun play(context: Context, chirp: PetChirp, force: Boolean = false) {
        if (!force && !Prefs.petSoundEnabled) return
        try {
            val am = context.getSystemService(AudioManager::class.java)
                ?: return
            if (am.ringerMode != AudioManager.RINGER_MODE_NORMAL) return
            if (am.mode == AudioManager.MODE_IN_CALL ||
                am.mode == AudioManager.MODE_IN_COMMUNICATION
            ) return
            if (am.isMusicActive) return
            val nm = context.getSystemService(
                NotificationManager::class.java
            )
            if (nm != null &&
                nm.currentInterruptionFilter !=
                NotificationManager.INTERRUPTION_FILTER_ALL &&
                nm.currentInterruptionFilter !=
                NotificationManager.INTERRUPTION_FILTER_UNKNOWN
            ) return
            val notes = when (chirp) {
                PetChirp.TAP -> listOf(880f to 70)
                PetChirp.BOOP -> listOf(660f to 60, 990f to 80)
                PetChirp.TICKLE -> listOf(990f to 50, 1320f to 50, 990f to 50, 1480f to 70)
                PetChirp.HOP -> listOf(523f to 60, 784f to 90)
                PetChirp.EAT -> listOf(440f to 60, 587f to 60, 880f to 90)
                PetChirp.LEVEL_UP -> listOf(523f to 80, 659f to 80, 784f to 80, 1046f to 140)
            }
            Thread {
                try {
                    val rate = 22050
                    val totalMs = notes.sumOf { it.second }
                    val samples = ShortArray(rate * totalMs / 1000)
                    var idx = 0
                    for ((freq, ms) in notes) {
                        val n = rate * ms / 1000
                        for (i in 0 until n) {
                            if (idx >= samples.size) break
                            val t = i.toFloat() / rate
                            val env = sin(PI * i / n).toFloat()
                            // Gentle chirp: slight pitch rise.
                            val f = freq * (1f + 0.12f * i / n)
                            samples[idx++] = (sin(2 * PI * f * t) *
                                env * 0.35 * Short.MAX_VALUE).toInt()
                                .toShort()
                        }
                    }
                    val track = AudioTrack.Builder()
                        .setAudioAttributes(
                            AudioAttributes.Builder()
                                .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                                .build()
                        )
                        .setAudioFormat(
                            AudioFormat.Builder()
                                .setSampleRate(rate)
                                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                                .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                                .build()
                        )
                        .setBufferSizeInBytes(samples.size * 2)
                        .setTransferMode(AudioTrack.MODE_STATIC)
                        .build()
                    track.write(samples, 0, samples.size)
                    track.play()
                    Thread.sleep(totalMs + 120L)
                    track.release()
                } catch (t: Throwable) { }
            }.start()
        } catch (t: Throwable) { }
    }
}

object PetHaptics {
    fun play(context: Context, chirp: PetChirp) {
        if (!Prefs.petHapticsEnabled) return
        try {
            val vibrator: Vibrator? = if (Build.VERSION.SDK_INT >= 31) {
                context.getSystemService(VibratorManager::class.java)
                    ?.defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                context.getSystemService(Vibrator::class.java)
            }
            val timings = when (chirp) {
                PetChirp.TAP, PetChirp.BOOP -> longArrayOf(0, 18)
                PetChirp.TICKLE -> longArrayOf(0, 14, 40, 14, 40, 14)
                PetChirp.HOP -> longArrayOf(0, 12, 60, 22)
                PetChirp.EAT -> longArrayOf(0, 16, 50, 16, 50, 24)
                PetChirp.LEVEL_UP -> longArrayOf(0, 20, 60, 20, 60, 36)
            }
            val amps = IntArray(timings.size) { if (it == 0) 0 else 140 }
            vibrator?.vibrate(
                VibrationEffect.createWaveform(timings, amps, -1)
            )
        } catch (t: Throwable) { }
    }
}

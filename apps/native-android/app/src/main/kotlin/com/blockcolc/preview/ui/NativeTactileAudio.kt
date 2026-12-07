package com.blockcolc.preview.ui

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.provider.Settings
import java.util.concurrent.Executors
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin

/** Whisper-quiet procedural sonification cues matching the Gallery demo's
 * tick, bounce, and building-completion chime. Respects device ringer mode
 * and system sound-effects settings, and never requests audio focus. */
internal object NativeTactileAudio {
    private const val SAMPLE_RATE = 22_050
    private val tickWorker = Executors.newSingleThreadExecutor { r ->
        Thread(r, "blockcolc-tactile-sfx").apply { isDaemon = true }
    }
    private val chimeWorker = Executors.newSingleThreadExecutor { r ->
        Thread(r, "blockcolc-tactile-chime").apply { isDaemon = true }
    }
    private val pendingCue = java.util.concurrent.atomic.AtomicReference<(() -> Unit)?>(null)
    private val cueScheduled = java.util.concurrent.atomic.AtomicBoolean(false)

    private fun allowed(context: Context): Boolean = runCatching {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return false
        if (am.ringerMode != AudioManager.RINGER_MODE_NORMAL) return false
        Settings.System.getInt(context.contentResolver, Settings.System.SOUND_EFFECTS_ENABLED, 1) != 0
    }.getOrDefault(false)

    private fun enqueueLatestCue(task: () -> Unit) {
        pendingCue.set(task)
        if (cueScheduled.compareAndSet(false, true)) {
            tickWorker.execute {
                try {
                    while (true) {
                        val next = pendingCue.getAndSet(null) ?: break
                        next()
                    }
                } finally {
                    cueScheduled.set(false)
                    if (pendingCue.get() != null && cueScheduled.compareAndSet(false, true)) {
                        tickWorker.execute {
                            try {
                                while (true) {
                                    val next = pendingCue.getAndSet(null) ?: break
                                    next()
                                }
                            } finally {
                                cueScheduled.set(false)
                            }
                        }
                    }
                }
            }
        }
    }

    fun tick(context: Context, freqHz: Float = 1180f) {
        val appCtx = context.applicationContext
        enqueueLatestCue {
            if (allowed(appCtx)) playPcm(synthSweep(freqHz, freqHz * 0.42f, 22, 0.09f, triangle = true))
        }
    }

    fun bounce(context: Context, amplitude: Float = 0.7f) {
        val amp = amplitude.coerceIn(0.15f, 1f)
        val appCtx = context.applicationContext
        enqueueLatestCue {
            if (allowed(appCtx)) playPcm(synthSweep(320f + amp * 130f, 165f, 44, 0.12f * amp, triangle = false))
        }
    }

    fun chime(context: Context) {
        val appCtx = context.applicationContext
        chimeWorker.execute { if (allowed(appCtx)) playPcm(synthChime()) }
    }

    /** Radiant ascending 4-note golden bell arpeggio for daily goal attainment. */
    fun goalChime(context: Context) {
        val appCtx = context.applicationContext
        chimeWorker.execute { if (allowed(appCtx)) playPcm(synthGoalChime()) }
    }

    /** Crisp 5-note celesta harmonic flourish (D major 9th) for achievement unlocks. */
    fun achievementChime(context: Context) {
        val appCtx = context.applicationContext
        chimeWorker.execute { if (allowed(appCtx)) playPcm(synthAchievementChime()) }
    }

    private fun synthSweep(startHz: Float, endHz: Float, durationMs: Int, gain: Float, triangle: Boolean): ShortArray {
        val count = (SAMPLE_RATE * durationMs / 1000).coerceAtLeast(64)
        val out = ShortArray(count)
        var phase = 0.0
        for (i in 0 until count) {
            val t = i.toFloat() / count.toFloat()
            val freq = startHz * Math.pow((endHz / startHz).toDouble(), t.toDouble()).toFloat()
            phase += 2.0 * PI * freq / SAMPLE_RATE
            val env = exp(-5.2 * t) * (if (i < 24) i / 24.0 else 1.0)
            val wave = if (triangle) {
                val p = (phase / (2.0 * PI)) % 1.0
                (4.0 * kotlin.math.abs(p - 0.5) - 1.0)
            } else {
                sin(phase)
            }
            out[i] = (wave * env * gain * Short.MAX_VALUE).toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
        }
        return out
    }

    private fun synthChime(): ShortArray {
        val notes = floatArrayOf(392f, 523.25f, 659.25f)
        val totalMs = 920
        val count = SAMPLE_RATE * totalMs / 1000
        val mix = DoubleArray(count)
        notes.forEachIndexed { idx, hz ->
            val start = idx * (SAMPLE_RATE * 58 / 1000)
            val noteGain = 0.14 / (idx + 1)
            for (i in start until count) {
                val sec = (i - start).toDouble() / SAMPLE_RATE
                val attack = (sec / 0.018).coerceAtMost(1.0)
                val decay = exp(-3.4 * sec)
                mix[i] += sin(2.0 * PI * hz * sec) * attack * decay * noteGain
            }
        }
        return ShortArray(count) { i ->
            (mix[i] * Short.MAX_VALUE).toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
        }
    }

    private fun synthGoalChime(): ShortArray {
        val notes = floatArrayOf(523.25f, 659.25f, 783.99f, 1046.50f)
        val totalMs = 1120
        val count = SAMPLE_RATE * totalMs / 1000
        val mix = DoubleArray(count)
        notes.forEachIndexed { idx, hz ->
            val start = idx * (SAMPLE_RATE * 66 / 1000)
            val noteGain = 0.13 / (1.0 + idx * 0.35)
            for (i in start until count) {
                val sec = (i - start).toDouble() / SAMPLE_RATE
                val attack = (sec / 0.015).coerceAtMost(1.0)
                val decay = exp(-3.1 * sec)
                val body = sin(2.0 * PI * hz * sec)
                val shimmer = 0.22 * sin(2.0 * PI * hz * 2.0 * sec) * exp(-5.0 * sec)
                mix[i] += (body + shimmer) * attack * decay * noteGain
            }
        }
        return ShortArray(count) { i ->
            (mix[i] * Short.MAX_VALUE).toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
        }
    }

    private fun synthAchievementChime(): ShortArray {
        // D5 -> F#5 -> A5 -> D6 -> E6 sparkling celesta flourish with glassy 3rd harmonic.
        val notes = floatArrayOf(587.33f, 739.99f, 880.00f, 1174.66f, 1318.51f)
        val offsetsMs = intArrayOf(0, 56, 112, 184, 244)
        val totalMs = 1280
        val count = SAMPLE_RATE * totalMs / 1000
        val mix = DoubleArray(count)
        notes.forEachIndexed { idx, hz ->
            val start = SAMPLE_RATE * offsetsMs[idx] / 1000
            val noteGain = if (idx >= 3) 0.085 else 0.115 / (1.0 + idx * 0.22)
            for (i in start until count) {
                val sec = (i - start).toDouble() / SAMPLE_RATE
                val attack = (sec / 0.009).coerceAtMost(1.0)
                val decay = exp(-(2.7 + idx * 0.18) * sec)
                val fundamental = sin(2.0 * PI * hz * sec)
                val glassOvertone = 0.24 * sin(2.0 * PI * hz * 3.0 * sec) * exp(-7.5 * sec)
                val warmOctave = 0.14 * sin(2.0 * PI * hz * 2.0 * sec) * exp(-4.8 * sec)
                mix[i] += (fundamental + warmOctave + glassOvertone) * attack * decay * noteGain
            }
        }
        return ShortArray(count) { i ->
            (mix[i] * Short.MAX_VALUE).toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
        }
    }

    private fun playPcm(samples: ShortArray) {
        runCatching {
            val bytes = samples.size * 2
            val attrs = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()
            val format = AudioFormat.Builder()
                .setSampleRate(SAMPLE_RATE)
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                .build()
            val track = AudioTrack.Builder()
                .setAudioAttributes(attrs)
                .setAudioFormat(format)
                .setBufferSizeInBytes(bytes)
                .setTransferMode(AudioTrack.MODE_STATIC)
                .build()
            try {
                track.write(samples, 0, samples.size)
                track.play()
                val durationMs = (samples.size * 1000L / SAMPLE_RATE) + 35L
                Thread.sleep(durationMs)
            } finally {
                runCatching { track.stop() }
                runCatching { track.release() }
            }
        }
    }
}

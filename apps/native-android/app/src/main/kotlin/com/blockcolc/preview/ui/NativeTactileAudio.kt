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
    private val chimePool = Executors.newFixedThreadPool(3) { r ->
        Thread(r, "blockcolc-tactile-chime").apply { isDaemon = true }
    }
    private val pendingCue = java.util.concurrent.atomic.AtomicReference<(() -> Unit)?>(null)
    private val cueScheduled = java.util.concurrent.atomic.AtomicBoolean(false)

    // Pre-synthesized PCM buffers so milestone/festive/easter-egg cues play
    // immediately without re-running trig synthesis on every trigger.
    private val cachedChime by lazy { synthChime() }
    private val cachedGoalChime by lazy { synthGoalChime() }
    private val cachedAchievementChime by lazy { synthAchievementChime() }
    private val cachedFestiveChime by lazy { synthFestiveChime() }
    private val cachedTrophyStone by lazy { synthTrophyFanfare(0) }
    private val cachedTrophyBronze by lazy { synthTrophyFanfare(1) }
    private val cachedTrophySilver by lazy { synthTrophyFanfare(2) }
    private val cachedTrophyGold by lazy { synthTrophyFanfare(3) }
    private val cachedEggSprout by lazy { synthEasterEgg("sprout") }
    private val cachedEggChest by lazy { synthEasterEgg("chest") }
    private val cachedEggClock by lazy { synthEasterEgg("clock") }
    private val cachedEggTarget by lazy { synthEasterEgg("target") }
    private val cachedEggHourglass by lazy { synthEasterEgg("hourglass") }
    private val cachedAnimalBird by lazy { synthAnimalTap(0) }
    private val cachedAnimalWater by lazy { synthAnimalTap(1) }
    private val cachedAnimalHop by lazy { synthAnimalTap(2) }

    private fun allowed(context: Context): Boolean = runCatching {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return false
        if (am.ringerMode != AudioManager.RINGER_MODE_NORMAL) return false
        Settings.System.getInt(context.contentResolver, Settings.System.SOUND_EFFECTS_ENABLED, 1) != 0
    }.getOrDefault(false)

    internal fun enqueueLatestCueForDrain(task: () -> Unit) {
        pendingCue.set(task)
        scheduleCueDrain()
    }

    private fun enqueueLatestCue(task: () -> Unit) = enqueueLatestCueForDrain(task)

    private fun scheduleCueDrain() {
        if (!cueScheduled.compareAndSet(false, true)) return
        try {
            tickWorker.execute {
                try {
                    while (true) {
                        val next = pendingCue.getAndSet(null) ?: break
                        next()
                    }
                } finally {
                    cueScheduled.set(false)
                    if (pendingCue.get() != null) scheduleCueDrain()
                }
            }
        } catch (error: Throwable) {
            cueScheduled.set(false)
            throw error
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
        chimePool.execute { if (allowed(appCtx)) playPcm(cachedChime) }
    }

    /** Radiant ascending 4-note golden bell arpeggio for daily goal attainment. */
    fun goalChime(context: Context) {
        val appCtx = context.applicationContext
        chimePool.execute { if (allowed(appCtx)) playPcm(cachedGoalChime) }
    }

    /** Crisp 5-note celesta harmonic flourish (D major 9th) for achievement unlocks. */
    fun achievementChime(context: Context) {
        val appCtx = context.applicationContext
        chimePool.execute { if (allowed(appCtx)) playPcm(cachedAchievementChime) }
    }

    /** Sparkling 5-note sleigh-bell / music-box arpeggio for holiday & birthday gifts. */
    fun festiveChime(context: Context) {
        val appCtx = context.applicationContext
        chimePool.execute { if (allowed(appCtx)) playPcm(cachedFestiveChime) }
    }

    /** Tier-graded harmonic fanfare for Stone / Bronze / Silver / Gold countdown trophies. */
    fun trophyFanfare(context: Context, tier: String) {
        val appCtx = context.applicationContext
        val pcm = when (tier.lowercase()) {
            "gold" -> cachedTrophyGold
            "silver" -> cachedTrophySilver
            "bronze" -> cachedTrophyBronze
            else -> cachedTrophyStone
        }
        chimePool.execute { if (allowed(appCtx)) playPcm(pcm) }
    }

    /** Playful signature micro-sound for hidden easter egg interactions. */
    fun easterEgg(context: Context, kind: String) {
        val appCtx = context.applicationContext
        val pcm = when (kind) {
            "sprout" -> cachedEggSprout
            "chest" -> cachedEggChest
            "clock" -> cachedEggClock
            "target" -> cachedEggTarget
            else -> cachedEggHourglass
        }
        chimePool.execute { if (allowed(appCtx)) playPcm(pcm) }
    }

    /** Gentle acoustic feedback when tapping wildlife in the 3D settlement. */
    fun animalTap(context: Context, variant: Int = 0) {
        val appCtx = context.applicationContext
        val pcm = when (kotlin.math.abs(variant) % 3) {
            0 -> cachedAnimalBird
            1 -> cachedAnimalWater
            else -> cachedAnimalHop
        }
        enqueueLatestCue { if (allowed(appCtx)) playPcm(pcm) }
    }

    private fun synthFestiveChime(): ShortArray {
        // G5 -> B5 -> D6 -> F#6 -> G6 warm glockenspiel / music-box chord.
        val notes = floatArrayOf(783.99f, 987.77f, 1174.66f, 1479.98f, 1567.98f)
        val offsetsMs = intArrayOf(0, 62, 124, 192, 258)
        val totalMs = 1220
        val count = SAMPLE_RATE * totalMs / 1000
        val mix = DoubleArray(count)
        notes.forEachIndexed { idx, hz ->
            val start = SAMPLE_RATE * offsetsMs[idx] / 1000
            val noteGain = 0.11 / (1.0 + idx * 0.18)
            for (i in start until count) {
                val sec = (i - start).toDouble() / SAMPLE_RATE
                val attack = (sec / 0.008).coerceAtMost(1.0)
                val decay = exp(-(2.8 + idx * 0.2) * sec)
                val body = sin(2.0 * PI * hz * sec)
                val bell = 0.28 * sin(2.0 * PI * hz * 2.756 * sec) * exp(-8.5 * sec)
                mix[i] += (body + bell) * attack * decay * noteGain
            }
        }
        return ShortArray(count) { i ->
            (mix[i] * Short.MAX_VALUE).toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
        }
    }

    private fun synthTrophyFanfare(tierIndex: Int): ShortArray {
        val notes = when (tierIndex) {
            0 -> floatArrayOf(293.66f, 369.99f, 440.00f) // Stone: warm D4 triad
            1 -> floatArrayOf(392.00f, 493.88f, 587.33f, 783.99f) // Bronze: G4 major
            2 -> floatArrayOf(440.00f, 554.37f, 659.25f, 880.00f, 1108.73f) // Silver: A4 radiant
            else -> floatArrayOf(523.25f, 659.25f, 783.99f, 987.77f, 1174.66f, 1567.98f) // Gold: C5 maj9th bloom
        }
        val stepMs = when (tierIndex) { 0 -> 85; 1 -> 72; 2 -> 60; else -> 54 }
        val totalMs = 950 + tierIndex * 180
        val count = SAMPLE_RATE * totalMs / 1000
        val mix = DoubleArray(count)
        notes.forEachIndexed { idx, hz ->
            val start = SAMPLE_RATE * (idx * stepMs) / 1000
            val noteGain = (0.125 + tierIndex * 0.008) / (1.0 + idx * 0.20)
            for (i in start until count) {
                val sec = (i - start).toDouble() / SAMPLE_RATE
                val attack = (sec / 0.012).coerceAtMost(1.0)
                val decay = exp(-(2.6 + (3 - tierIndex) * 0.35) * sec)
                val body = sin(2.0 * PI * hz * sec)
                val shimmer = (0.12 + tierIndex * 0.06) * sin(2.0 * PI * hz * 2.0 * sec) * exp(-5.0 * sec)
                mix[i] += (body + shimmer) * attack * decay * noteGain
            }
        }
        return ShortArray(count) { i ->
            (mix[i] * Short.MAX_VALUE).toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
        }
    }

    private fun synthEasterEgg(kind: String): ShortArray = when (kind) {
        "sprout" -> {
            val a = synthSweep(420f, 860f, 95, 0.12f, triangle = false)
            val b = synthSweep(660f, 1180f, 110, 0.10f, triangle = true)
            ShortArray(a.size + b.size) { idx -> if (idx < a.size) a[idx] else b[idx - a.size] }
        }
        "chest" -> {
            val k1 = synthSweep(260f, 120f, 45, 0.16f, triangle = false)
            val k2 = synthSweep(540f, 780f, 85, 0.11f, triangle = true)
            ShortArray(k1.size + k2.size) { idx -> if (idx < k1.size) k1[idx] else k2[idx - k1.size] }
        }
        "clock" -> {
            val c1 = synthSweep(1480f, 920f, 26, 0.11f, triangle = true)
            val c2 = synthSweep(1720f, 1080f, 28, 0.10f, triangle = true)
            ShortArray(c1.size + c2.size + 260) { idx ->
                when {
                    idx < c1.size -> c1[idx]
                    idx >= c1.size + 260 -> c2[idx - c1.size - 260]
                    else -> 0
                }
            }
        }
        "target" -> synthSweep(880f, 1320f, 130, 0.12f, triangle = false)
        else -> synthSweep(1040f, 760f, 75, 0.10f, triangle = true)
    }

    private fun synthAnimalTap(variant: Int): ShortArray = when (variant) {
        0 -> {
            val c1 = synthSweep(1240f, 1760f, 55, 0.09f, triangle = false)
            val c2 = synthSweep(1580f, 2040f, 45, 0.08f, triangle = false)
            ShortArray(c1.size + c2.size + 180) { idx ->
                when {
                    idx < c1.size -> c1[idx]
                    idx >= c1.size + 180 -> c2[idx - c1.size - 180]
                    else -> 0
                }
            }
        }
        1 -> synthSweep(520f, 1120f, 65, 0.11f, triangle = false)
        else -> synthSweep(380f, 210f, 52, 0.12f, triangle = true)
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

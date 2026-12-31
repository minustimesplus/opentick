package org.opentick.android.ui.focus

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import kotlin.concurrent.thread
import kotlin.math.PI
import kotlin.math.sin
import kotlin.random.Random

/** Ambient focus sounds matching web/src/lib/prefs.ts FOCUS_SOUNDS. */
enum class FocusSound(val key: String, val label: String, val emoji: String) {
    NONE("none", "None", "🔇"),
    WHITE("white", "White Noise", "📻"),
    PINK("pink", "Pink Noise", "🌸"),
    BROWN("brown", "Brown Noise", "🪵"),
    RAIN("rain", "Rain", "🌧️"),
    OCEAN("ocean", "Ocean Waves", "🌊"),
    TICKING("ticking", "Clock Ticking", "🕰️");

    companion object {
        fun of(key: String?): FocusSound = entries.firstOrNull { it.key == key } ?: NONE
    }
}

/**
 * Lightweight real-time procedural ambient sound generator backed by [AudioTrack].
 * Generates white/pink/brown noise, rain, ocean waves, and clock ticking with zero
 * bundled audio assets.
 */
object FocusAudio {
    private const val SAMPLE_RATE = 22050
    private const val CHUNK_SAMPLES = 2048

    @Volatile private var playing = false
    @Volatile private var activeSound: FocusSound = FocusSound.NONE
    @Volatile private var volume: Float = 0.45f
    private var worker: Thread? = null

    @Synchronized
    fun start(sound: FocusSound, vol: Float) {
        volume = vol.coerceIn(0f, 1f)
        if (sound == FocusSound.NONE) {
            stop()
            return
        }
        if (playing && activeSound == sound) return
        stop()
        activeSound = sound
        playing = true
        worker = thread(name = "opentick-focus-audio", isDaemon = true) {
            runLoop(sound)
        }
    }

    fun setVolume(vol: Float) {
        volume = vol.coerceIn(0f, 1f)
    }

    @Synchronized
    fun stop() {
        playing = false
        activeSound = FocusSound.NONE
        worker?.interrupt()
        worker = null
    }

    private fun runLoop(sound: FocusSound) {
        val minBuf = AudioTrack.getMinBufferSize(
            SAMPLE_RATE,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
        ).coerceAtLeast(CHUNK_SAMPLES * 2)

        val track = runCatching {
            AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build(),
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(SAMPLE_RATE)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build(),
                )
                .setBufferSizeInBytes(minBuf * 2)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()
        }.getOrNull() ?: return

        val buf = ShortArray(CHUNK_SAMPLES)
        val rng = Random(System.nanoTime())
        // Pink noise filter state (Paul Kellet)
        var b0 = 0.0; var b1 = 0.0; var b2 = 0.0; var b3 = 0.0; var b4 = 0.0; var b5 = 0.0; var b6 = 0.0
        // Brown noise integrator state
        var brown = 0.0
        var sampleIndex = 0L

        try {
            track.play()
            while (playing && !Thread.currentThread().isInterrupted) {
                val gain = volume * 0.45f
                for (i in 0 until CHUNK_SAMPLES) {
                    val white = rng.nextDouble(-1.0, 1.0)
                    val raw = when (sound) {
                        FocusSound.NONE -> 0.0
                        FocusSound.WHITE -> white * 0.35
                        FocusSound.PINK -> {
                            b0 = 0.99886 * b0 + white * 0.0555179
                            b1 = 0.99332 * b1 + white * 0.0750759
                            b2 = 0.96900 * b2 + white * 0.1538520
                            b3 = 0.86650 * b3 + white * 0.3104856
                            b4 = 0.55000 * b4 + white * 0.5329522
                            b5 = -0.7616 * b5 - white * 0.0168980
                            val p = (b0 + b1 + b2 + b3 + b4 + b5 + b6 + white * 0.5362) * 0.11
                            b6 = white * 0.115926
                            p
                        }
                        FocusSound.BROWN -> {
                            brown = (brown + 0.02 * white) / 1.02
                            brown * 2.8
                        }
                        FocusSound.RAIN -> {
                            b0 = 0.99886 * b0 + white * 0.0555179
                            b1 = 0.99332 * b1 + white * 0.0750759
                            b2 = 0.96900 * b2 + white * 0.1538520
                            val bed = (b0 + b1 + b2 + white * 0.18) * 0.22
                            val drop = if (rng.nextInt(900) == 0) rng.nextDouble(-0.7, 0.7) else 0.0
                            bed + drop
                        }
                        FocusSound.OCEAN -> {
                            brown = (brown + 0.018 * white) / 1.018
                            val t = sampleIndex.toDouble() / SAMPLE_RATE
                            val swell = 0.45 + 0.55 * (0.5 + 0.5 * sin(2.0 * PI * 0.11 * t))
                            (brown * 3.0 + white * 0.06) * swell
                        }
                        FocusSound.TICKING -> {
                            val posInSec = (sampleIndex % SAMPLE_RATE).toInt()
                            val isTock = ((sampleIndex / SAMPLE_RATE) % 2L) == 1L
                            if (posInSec < 180) {
                                val env = 1.0 - (posInSec / 180.0)
                                val freq = if (isTock) 1600.0 else 2100.0
                                sin(2.0 * PI * freq * posInSec / SAMPLE_RATE) * env * env * 0.8
                            } else {
                                0.0
                            }
                        }
                    }
                    sampleIndex++
                    val scaled = (raw * gain * Short.MAX_VALUE).toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
                    buf[i] = scaled.toShort()
                }
                track.write(buf, 0, CHUNK_SAMPLES)
            }
        } catch (_: Throwable) {
            // AudioTrack released or thread interrupted on stop.
        } finally {
            runCatching { track.stop() }
            runCatching { track.release() }
        }
    }
}

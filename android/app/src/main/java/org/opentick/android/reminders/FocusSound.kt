package org.opentick.android.reminders

import android.app.Notification
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Build
import android.os.IBinder
import androidx.core.app.ServiceCompat
import androidx.core.content.IntentCompat
import org.opentick.android.data.Prefs
import kotlin.concurrent.thread
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

/** The white noise of the focus timer, by setting value (web lib/focusSound.ts). */
val AMBIENT_SOUNDS = listOf(
    "none" to "None", "white" to "White noise", "pink" to "Pink noise", "brown" to "Brown noise",
    "rain" to "Rain", "ocean" to "Ocean waves", "ticking" to "Ticking clock",
)

/** A stretch of [sound] to repeat, made here so the app ships no audio files. */
fun ambientLoop(sound: String, rate: Int, random: Random = Random.Default): ShortArray {
    if (sound == "ticking") return FloatArray(rate) { i ->
        // A click every second, like a kitchen timer.
        val t = i.toFloat() / rate
        if (t > 0.03f) 0f else (if (sin(2 * PI * 2400 * t) >= 0) 0.5f else -0.5f) * exp(-t * 280)
    }.toPcm()
    // One swell of the ocean takes a loop, so it repeats without a jump.
    val seconds = if (sound == "ocean") 1 / 0.12 else 4.0
    val length = (rate * seconds).toInt()
    val fade = rate / 4
    val raw = when (sound) {
        "white" -> FloatArray(length + fade) { (random.nextFloat() * 2 - 1) * 0.5f }
        "brown", "ocean" -> brown(length + fade, random)
        else -> pink(length + fade, random)
    }
    if (sound == "rain") {
        raw.filter(rate, 400.0, high = true)
        raw.filter(rate, 7000.0, high = false)
    }
    // The end runs into the start: no click where the loop repeats.
    val out = FloatArray(length) { i ->
        if (i >= fade) raw[i] else sqrt(i.toFloat() / fade) * raw[i] + sqrt(1 - i.toFloat() / fade) * raw[length + i]
    }
    if (sound == "ocean") for (i in out.indices) out[i] *= (0.55 + 0.45 * sin(2 * PI * i / length)).toFloat()
    return out.toPcm()
}

/** Paul Kellet's filter. */
private fun pink(n: Int, random: Random): FloatArray {
    val b = FloatArray(7)
    return FloatArray(n) {
        val w = random.nextFloat() * 2 - 1
        b[0] = 0.99886f * b[0] + w * 0.0555179f
        b[1] = 0.99332f * b[1] + w * 0.0750759f
        b[2] = 0.969f * b[2] + w * 0.153852f
        b[3] = 0.8665f * b[3] + w * 0.3104856f
        b[4] = 0.55f * b[4] + w * 0.5329522f
        b[5] = -0.7616f * b[5] - w * 0.016898f
        ((b.sum() + w * 0.5362f) * 0.11f).also { b[6] = w * 0.115926f }
    }
}

private fun brown(n: Int, random: Random): FloatArray {
    var last = 0f
    return FloatArray(n) {
        last = (last + 0.02f * (random.nextFloat() * 2 - 1)) / 1.02f
        last * 3.5f
    }
}

/** A second-order Butterworth filter. */
private fun FloatArray.filter(rate: Int, frequency: Double, high: Boolean) {
    val w = 2 * PI * frequency / rate
    val alpha = sin(w) / sqrt(2.0)
    val a0 = 1 + alpha
    val b1 = (if (high) -(1 + cos(w)) else 1 - cos(w)) / a0
    val b0 = (if (high) -b1 else b1) / 2
    val a1 = -2 * cos(w) / a0
    val a2 = (1 - alpha) / a0
    var x1 = 0.0; var x2 = 0.0; var y1 = 0.0; var y2 = 0.0
    for (i in indices) {
        val x = this[i].toDouble()
        val y = b0 * x + b1 * x1 + b0 * x2 - a1 * y1 - a2 * y2
        x2 = x1; x1 = x; y2 = y1; y1 = y
        this[i] = y.toFloat()
    }
}

private fun FloatArray.toPcm() = ShortArray(size) { (this[it].coerceIn(-1f, 1f) * Short.MAX_VALUE).toInt().toShort() }

/** Plays while focusing, also with the screen off. */
class FocusSoundService : Service() {
    private var track: AudioTrack? = null
    private var playing: String? = null
    private var volume = 0f

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val notification = intent?.let { IntentCompat.getParcelableExtra(it, "notification", Notification::class.java) }
        if (notification == null) {
            stopSelf()
            return START_NOT_STICKY
        }
        val type = if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK else 0
        ServiceCompat.startForeground(this, FocusAlarm.RUNNING_ID, notification, type)
        volume = intent.getFloatExtra("volume", 0.5f) * 0.6f
        val sound = intent.getStringExtra("sound") ?: "none"
        if (sound == playing) {
            track?.setVolume(volume)
        } else {
            playing = sound
            release()
            thread { val loop = ambientLoop(sound, RATE); mainExecutor.execute { if (playing == sound) play(loop) } }
        }
        return START_NOT_STICKY
    }

    private fun play(loop: ShortArray) {
        release()
        runCatching {
            track = AudioTrack.Builder()
                .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
                .setAudioFormat(AudioFormat.Builder().setSampleRate(RATE).setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                .setTransferMode(AudioTrack.MODE_STATIC)
                .setBufferSizeInBytes(loop.size * 2)
                .build()
                .apply {
                    write(loop, 0, loop.size)
                    setLoopPoints(0, loop.size, -1)
                    setVolume(this@FocusSoundService.volume)
                    play()
                }
        }
    }

    private fun release() {
        track?.release()
        track = null
    }

    override fun onDestroy() {
        playing = null
        release()
        super.onDestroy()
    }

    companion object {
        private const val RATE = 44_100
        fun intent(context: Context, settings: Prefs.FocusSettings, notification: Notification): Intent =
            Intent(context, FocusSoundService::class.java).putExtra("sound", settings.sound).putExtra("volume", settings.soundVolume).putExtra("notification", notification)
    }
}

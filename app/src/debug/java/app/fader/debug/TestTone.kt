package app.fader.debug

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import kotlin.concurrent.thread
import kotlin.math.PI
import kotlin.math.pow
import kotlin.math.sin

/**
 * A steady sine wave played as ordinary media, used to measure what the gain stage does.
 * Frequency and level can be changed while it plays, without a gap or a click.
 */
internal object TestTone {
    private const val SAMPLE_RATE = 48_000

    @Volatile
    private var playing = false

    @Volatile
    private var frequencyHz = 1_000.0

    @Volatile
    private var amplitude = 0.1f

    private var worker: Thread? = null

    @Synchronized
    fun set(levelDb: Float? = null, hz: Float? = null) {
        if (levelDb != null) amplitude = 10f.pow(levelDb / 20f)
        if (hz != null) frequencyHz = hz.toDouble()
    }

    @Synchronized
    fun start() {
        if (playing) return
        playing = true
        worker = thread(name = "fader-test-tone") { play() }
    }

    @Synchronized
    fun stop() {
        playing = false
        worker?.join(1_000)
        worker = null
    }

    private fun play() {
        val format = AudioFormat.Builder()
            .setSampleRate(SAMPLE_RATE)
            .setEncoding(AudioFormat.ENCODING_PCM_FLOAT)
            .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
            .build()
        val frames = SAMPLE_RATE / 50
        val track = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build()
            )
            .setAudioFormat(format)
            .setBufferSizeInBytes(frames * 2 * 4 * 4)
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
        val buffer = FloatArray(frames * 2)
        var phase = 0.0
        var level = 0f
        track.play()
        try {
            while (playing) {
                val step = 2.0 * PI * frequencyHz / SAMPLE_RATE
                val target = amplitude
                for (i in 0 until frames) {
                    level += (target - level) * 0.002f
                    val sample = (sin(phase) * level).toFloat()
                    buffer[2 * i] = sample
                    buffer[2 * i + 1] = sample
                    phase += step
                    if (phase > 2.0 * PI) phase -= 2.0 * PI
                }
                track.write(buffer, 0, buffer.size, AudioTrack.WRITE_BLOCKING)
            }
        } finally {
            track.pause()
            track.flush()
            track.release()
        }
    }
}

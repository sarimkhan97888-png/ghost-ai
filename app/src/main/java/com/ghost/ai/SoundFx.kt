package com.ghost.ai

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Handler
import android.os.Looper
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.min
import kotlin.math.sin

/**
 * Soft bell chimes, synthesised. Generated in code so the app needs no audio assets.
 */
object SoundFx {

    enum class Kind { ACTIVATE, DONE, ERROR }

    private const val SAMPLE_RATE = 22050
    private val handler = Handler(Looper.getMainLooper())

    /** Approximate length of the sound, so callers can wait before opening the mic. */
    fun durationMs(kind: Kind): Long = when (kind) {
        Kind.ACTIVATE -> 380L
        Kind.DONE -> 300L
        Kind.ERROR -> 300L
    }

    fun play(kind: Kind) {
        try {
            val samples = render(kind)
            val track = AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(SAMPLE_RATE)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build()
                )
                .setBufferSizeInBytes(samples.size * 2)
                .setTransferMode(AudioTrack.MODE_STATIC)
                .build()
            track.write(samples, 0, samples.size)
            track.play()
            val lengthMs = samples.size * 1000L / SAMPLE_RATE
            handler.postDelayed({
                try {
                    track.stop()
                } catch (_: Exception) {
                }
                track.release()
            }, lengthMs + 150L)
        } catch (_: Exception) {
            // Sound is decoration only: never let it break the flow.
        }
    }

    private fun render(kind: Kind): ShortArray = when (kind) {
        Kind.ACTIVATE -> bell(0.38, 0.0 to 659.3, 0.09 to 987.8)
        Kind.DONE -> bell(0.30, 0.0 to 987.8, 0.08 to 1318.5)
        Kind.ERROR -> bell(0.30, 0.0 to 329.6, 0.10 to 261.6)
    }

    /** Struck-metal notes: a fundamental with two quickly fading inharmonic partials. */
    private fun bell(seconds: Double, vararg notes: Pair<Double, Double>): ShortArray {
        val data = DoubleArray((SAMPLE_RATE * seconds).toInt())
        for ((start, hz) in notes) {
            val first = (start * SAMPLE_RATE).toInt()
            for (index in first until data.size) {
                val t = (index - first).toDouble() / SAMPLE_RATE
                val attack = min(1.0, t / 0.004)
                data[index] += attack * 0.28 * (
                    sin(2 * PI * hz * t) * exp(-11.0 * t) +
                        0.35 * sin(2 * PI * hz * 2.76 * t) * exp(-24.0 * t) +
                        0.12 * sin(2 * PI * hz * 5.40 * t) * exp(-40.0 * t)
                    )
            }
        }
        val fade = SAMPLE_RATE / 50
        return ShortArray(data.size) {
            val tail = min(1.0, (data.size - it).toDouble() / fade)
            (data[it].coerceIn(-1.0, 1.0) * tail * Short.MAX_VALUE).toInt().toShort()
        }
    }
}

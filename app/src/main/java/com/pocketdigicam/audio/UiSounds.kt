package com.pocketdigicam.audio

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import com.pocketdigicam.diag.DiagLog
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.min
import kotlin.math.sin

/**
 * The camera's own sounds, synthesised at first use so the app ships no audio files.
 * Playback runs on one thread so clips never overlap.
 */
object UiSounds {
    private const val RATE = 22_050
    private val executor: ExecutorService = Executors.newSingleThreadExecutor { r ->
        Thread(r, "pd-sound").apply { isDaemon = true }
    }

    private val shutterPcm: ShortArray by lazy { makeShutter() }
    private val beepStartPcm: ShortArray by lazy { makeBeep(1_000.0, 0.12) }
    private val beepStopPcm: ShortArray by lazy { makeBeep(660.0, 0.2) }

    /** Mechanical shutter: a short click, then a decaying burst of noise. */
    fun shutter() = play(shutterPcm)

    /** Movie started. */
    fun beepStart() = play(beepStartPcm)

    /** Movie stopped. */
    fun beepStop() = play(beepStopPcm)

    private fun play(pcm: ShortArray) {
        executor.execute {
            try {
                val track = AudioTrack.Builder()
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                            .build(),
                    )
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setSampleRate(RATE)
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                            .build(),
                    )
                    .setBufferSizeInBytes(pcm.size * 2)
                    .setTransferMode(AudioTrack.MODE_STATIC)
                    .build()
                track.write(pcm, 0, pcm.size)
                track.play()
                Thread.sleep(pcm.size * 1_000L / RATE + 50)
                track.release()
            } catch (e: Exception) {
                // Sounds are decoration; a failed clip must never affect capture.
                DiagLog.w(TAG, "Sound playback failed", e)
            }
        }
    }

    private fun makeShutter(): ShortArray {
        val n = (RATE * 0.13).toInt()
        var seed = 0x9E3779B9.toInt()
        return ShortArray(n) { i ->
            val t = i / RATE.toDouble()
            // xorshift noise: deterministic, so the clip is the same every build
            seed = seed xor (seed shl 13)
            seed = seed xor (seed ushr 17)
            seed = seed xor (seed shl 5)
            val noise = (seed.toDouble() / Int.MAX_VALUE)
            val burst = noise * 0.5 * exp(-t * 45.0)
            val click = if (t < 0.006) sin(2 * PI * 2_800.0 * t) * 0.6 * exp(-t * 400.0) else 0.0
            (min(1.0, burst + click).coerceIn(-1.0, 1.0) * Short.MAX_VALUE).toInt().toShort()
        }
    }

    private fun makeBeep(freq: Double, seconds: Double): ShortArray {
        val n = (RATE * seconds).toInt()
        val fade = (RATE * 0.008).toInt()
        return ShortArray(n) { i ->
            val t = i / RATE.toDouble()
            val envelope = min(1.0, min(i / fade.toDouble(), (n - i) / fade.toDouble()))
            (sin(2 * PI * freq * t) * 0.3 * envelope * Short.MAX_VALUE).toInt().toShort()
        }
    }

    private const val TAG = "UiSounds"
}

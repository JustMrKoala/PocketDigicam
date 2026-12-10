package com.pocketdigicam.audio

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import com.pocketdigicam.diag.DiagLog
import kotlin.math.max

/** Receives processed mono 16-bit PCM at the chain's target rate. */
fun interface PcmSink {
    /** [ptsSamples] is the position of the first sample in this block, in target-rate samples. */
    fun onPcm(samples: ShortArray, count: Int, ptsSamples: Long)
}

/**
 * Captures from the camcorder microphone at 44.1 kHz and runs it through [CheapMicChain].
 * Caller must hold RECORD_AUDIO. Runs on its own thread until [stop].
 */
class AudioCapture(private val params: AudioParams = AudioParams()) {
    @Volatile private var running = false
    /** Set from any thread; the capture thread starts the zoom motor sound and clears it. */
    @Volatile private var motorRequested = false

    /** Adds a short zoom-motor whirr to the sound, as when the zoom moves while filming. */
    fun zoomMotor() {
        motorRequested = true
    }
    private var thread: Thread? = null
    private var record: AudioRecord? = null

    /** Target rate of the processed output. */
    val outputRate: Int get() = TARGET_RATE

    @SuppressLint("MissingPermission")
    fun start(sink: PcmSink): Boolean {
        val minBuffer = AudioRecord.getMinBufferSize(SOURCE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        if (minBuffer <= 0) return false
        val rec = AudioRecord(
            MediaRecorder.AudioSource.CAMCORDER,
            SOURCE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
            max(minBuffer * 2, BLOCK * 4),
        )
        if (rec.state != AudioRecord.STATE_INITIALIZED) {
            rec.release()
            return false
        }
        record = rec
        running = true
        thread = Thread({ loop(rec, sink) }, "pd-audio").apply { start() }
        return true
    }

    fun stop() {
        running = false
        thread?.join(2_000)
        thread = null
        record?.let {
            try {
                it.stop()
            } catch (_: IllegalStateException) {
                // Already stopped; release below still runs.
            }
            it.release()
        }
        record = null
    }

    private fun loop(rec: AudioRecord, sink: PcmSink) {
        val chain = CheapMicChain(SOURCE_RATE, TARGET_RATE, params)
        val input = ShortArray(BLOCK)
        val floats = FloatArray(BLOCK)
        val processed = FloatArray(chain.maxOutputFor(BLOCK))
        val pcm = ShortArray(processed.size)
        var written = 0L
        try {
            rec.startRecording()
            while (running) {
                val n = rec.read(input, 0, BLOCK)
                if (n <= 0) continue
                if (motorRequested) {
                    motorRequested = false
                    chain.zoomMotor()
                }
                for (i in 0 until n) floats[i] = input[i] / 32768f
                val m = chain.process(floats, n, processed)
                for (i in 0 until m) pcm[i] = (processed[i] * 32767f).toInt().toShort()
                if (m > 0) sink.onPcm(pcm, m, written)
                written += m
            }
        } catch (e: IllegalStateException) {
            DiagLog.w(TAG, "Audio capture stopped unexpectedly", e)
        }
    }

    companion object {
        private const val TAG = "AudioCapture"
        const val SOURCE_RATE = 44100
        const val TARGET_RATE = 22050
        private const val BLOCK = 1024
    }
}

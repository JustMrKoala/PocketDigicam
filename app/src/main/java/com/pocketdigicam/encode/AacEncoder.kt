package com.pocketdigicam.encode

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import java.nio.ByteOrder
import kotlin.math.min

/** Mono AAC-LC encoder for the processed microphone signal. */
class AacEncoder(private val sampleRate: Int, bitrate: Int) {
    private val codec: MediaCodec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
    private var track = -1

    init {
        val format = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, sampleRate, 1).apply {
            setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
            setInteger(MediaFormat.KEY_BIT_RATE, bitrate)
            setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16 * 1024)
        }
        codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        codec.start()
    }

    /**
     * Queues [count] samples starting at [firstSample] (position in samples since recording
     * start) and drains whatever is ready. Runs on the capture thread.
     */
    fun encode(pcm: ShortArray, count: Int, firstSample: Long, writer: MovieWriter) {
        var offset = 0
        while (offset < count) {
            val index = codec.dequeueInputBuffer(TIMEOUT_US)
            if (index < 0) {
                drain(writer, endOfStream = false)
                continue
            }
            val buffer = checkNotNull(codec.getInputBuffer(index))
            val chunk = min(count - offset, buffer.capacity() / 2)
            buffer.clear()
            buffer.order(ByteOrder.nativeOrder()).asShortBuffer().put(pcm, offset, chunk)
            val ptsUs = (firstSample + offset) * 1_000_000L / sampleRate
            codec.queueInputBuffer(index, 0, chunk * 2, ptsUs, 0)
            offset += chunk
        }
        drain(writer, endOfStream = false)
    }

    /** Sends end-of-stream and waits for the last packets. Call after audio capture has stopped. */
    fun finish(writer: MovieWriter) {
        var index: Int
        do {
            index = codec.dequeueInputBuffer(TIMEOUT_US)
        } while (index < 0)
        codec.queueInputBuffer(index, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
        drain(writer, endOfStream = true)
    }

    fun release() {
        try {
            codec.stop()
        } catch (_: IllegalStateException) {
            // Already stopped.
        }
        codec.release()
    }

    private fun drain(writer: MovieWriter, endOfStream: Boolean) {
        val info = MediaCodec.BufferInfo()
        while (true) {
            val index = codec.dequeueOutputBuffer(info, if (endOfStream) TIMEOUT_US else 0)
            when {
                index == MediaCodec.INFO_TRY_AGAIN_LATER -> if (!endOfStream) return
                index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> track = writer.addTrack(codec.outputFormat)
                index >= 0 -> {
                    val buffer = codec.getOutputBuffer(index)
                    val isConfig = info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0
                    if (buffer != null && info.size > 0 && !isConfig && track >= 0) {
                        writer.writeSample(track, buffer, info)
                    }
                    codec.releaseOutputBuffer(index, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return
                }
            }
        }
    }

    private companion object {
        const val TIMEOUT_US = 10_000L
    }
}

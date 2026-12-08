package com.pocketdigicam.edit

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.os.ParcelFileDescriptor
import com.pocketdigicam.diag.DiagLog
import com.pocketdigicam.audio.AudioCapture
import com.pocketdigicam.audio.AudioParams
import com.pocketdigicam.audio.CheapMicChain
import com.pocketdigicam.camera.MediaSaver
import com.pocketdigicam.encode.AacEncoder
import com.pocketdigicam.encode.MovieWriter
import com.pocketdigicam.encode.VideoEncoder
import com.pocketdigicam.encode.VideoSpec
import com.pocketdigicam.render.LookRenderer
import com.pocketdigicam.render.RecordFrameSink
import com.pocketdigicam.render.RenderSettings
import java.nio.ByteOrder
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import kotlin.math.max

/**
 * Runs a gallery movie through the same look and encoders as a recording.
 *
 * Video: the decoder writes into a GL texture. Each decoded frame is rendered by the renderer
 * and the importer waits for that frame to be encoded before releasing the next one, so the
 * decoder never runs ahead of the GPU.
 *
 * Audio: decoded on its own thread, run through [CheapMicChain] and AAC-encoded into the same
 * file, so the movie has the cheap-mic sound as well.
 *
 * One importer runs one movie. Call [run] once.
 */
class VideoImporter(
    private val context: Context,
    private val renderer: LookRenderer,
    private val saver: MediaSaver,
    private val spec: VideoSpec,
    private val settings: RenderSettings,
    private val audioParams: AudioParams,
    private val onProgress: (Float) -> Unit,
) {
    @Volatile
    private var cancelled = false

    /** Paced hand-off: one permit per frame the GL thread has finished encoding. */
    private val frameDone = Semaphore(0)

    private var movieUri: Uri? = null
    private var outPfd: ParcelFileDescriptor? = null
    private var writer: MovieWriter? = null
    private var encoder: VideoEncoder? = null
    private var source: LookRenderer.FrameSource? = null
    private var decoder: MediaCodec? = null
    private var attached = false
    private var audioThread: Thread? = null

    /** Stops at the next frame. The partly written movie is discarded. */
    fun cancel() {
        cancelled = true
        frameDone.release()
    }

    /** Imports [uri] and returns the saved movie name. Throws after cleaning up on failure. */
    fun run(uri: Uri): String {
        val resolver = context.contentResolver
        val input = resolver.openFileDescriptor(uri, "r") ?: error("Could not open the movie")
        var ok = false
        val extractor = MediaExtractor()
        val movieName = saver.nextMovieName()
        try {
            extractor.setDataSource(input.fileDescriptor)
            val videoTrack = findTrack(extractor, "video/") ?: error("This file has no video track")
            val audioTrack = findTrack(extractor, "audio/") ?: -1
            val format = extractor.getTrackFormat(videoTrack)
            val durationUs = if (format.containsKey(MediaFormat.KEY_DURATION)) format.getLong(MediaFormat.KEY_DURATION) else 0L

            val (outUri, pfd) = saver.beginMovie(movieName)
            movieUri = outUri
            outPfd = pfd
            val muxer = MovieWriter(pfd.fileDescriptor, expectedTracks = if (audioTrack >= 0) 2 else 1)
            writer = muxer
            val enc = VideoEncoder(spec.width, spec.height, spec.fps, spec.bitrate)
            encoder = enc
            val src = renderer.createSource()
            source = src
            src.setSize(format.getInteger(MediaFormat.KEY_WIDTH), format.getInteger(MediaFormat.KEY_HEIGHT))

            val dec = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!)
            decoder = dec
            dec.configure(format, src.surface, null, 0)
            dec.start()
            extractor.selectTrack(videoTrack)

            if (audioTrack >= 0) {
                audioThread = Thread({ runAudio(uri, audioTrack, muxer) }, "pd-import-audio").apply { start() }
            }

            renderer.attachImport(src, enc.inputSurface, settings, ImportSink(enc, muxer, 1_000_000_000L / spec.fps))
            attached = true
            decodeVideo(extractor, dec, durationUs)
            check(!cancelled) { "Cancelled" }

            // The GL thread has stopped writing once detachRecorder returns.
            detach()
            enc.signalEndOfStream()
            enc.drain(muxer, endOfStream = true)
            dec.stop()
            dec.release()
            decoder = null
            releaseSource()
            audioThread?.join()
            audioThread = null
            check(!cancelled) { "Cancelled" }

            muxer.finish()
            enc.release()
            encoder = null
            writer = null
            pfd.close()
            outPfd = null
            saver.finishMovie(outUri)
            ok = true
            return movieName
        } finally {
            extractor.release()
            input.close()
            if (!ok) teardownAfterFailure()
        }
    }

    private fun decodeVideo(extractor: MediaExtractor, dec: MediaCodec, durationUs: Long) {
        val info = MediaCodec.BufferInfo()
        var inputDone = false
        while (!cancelled) {
            if (!inputDone) inputDone = feedDecoder(dec, extractor)
            val index = dec.dequeueOutputBuffer(info, TIMEOUT_US)
            if (index < 0) continue
            val render = info.size > 0
            val last = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
            dec.releaseOutputBuffer(index, render)
            if (render) {
                if (!frameDone.tryAcquire(FRAME_TIMEOUT_S, TimeUnit.SECONDS)) error("Video processing stalled")
                if (durationUs > 0) onProgress((info.presentationTimeUs.toFloat() / durationUs).coerceIn(0f, 1f))
            }
            if (last) return
        }
    }

    private fun runAudio(uri: Uri, track: Int, muxer: MovieWriter) {
        val pfd = context.contentResolver.openFileDescriptor(uri, "r") ?: return
        var extractor: MediaExtractor? = null
        var dec: MediaCodec? = null
        var aac: AacEncoder? = null
        try {
            val ex = MediaExtractor().also { extractor = it }
            ex.setDataSource(pfd.fileDescriptor)
            ex.selectTrack(track)
            val format = ex.getTrackFormat(track)
            val rate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            val channels = if (format.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) format.getInteger(MediaFormat.KEY_CHANNEL_COUNT) else 1
            val d = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!)
            dec = d
            d.configure(format, null, null, 0)
            d.start()
            val encoder = AacEncoder(AudioCapture.TARGET_RATE, AUDIO_BITRATE)
            aac = encoder
            val chain = CheapMicChain(rate, AudioCapture.TARGET_RATE, audioParams)

            var mono = FloatArray(4096)
            var out = FloatArray(chain.maxOutputFor(4096))
            var pcm = ShortArray(out.size)
            var written = 0L
            val info = MediaCodec.BufferInfo()
            var inputDone = false
            while (!cancelled) {
                if (!inputDone) inputDone = feedDecoder(d, ex)
                val index = d.dequeueOutputBuffer(info, TIMEOUT_US)
                if (index < 0) continue
                val last = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                if (info.size > 0) {
                    val bytes = checkNotNull(d.getOutputBuffer(index))
                    bytes.position(info.offset)
                    bytes.limit(info.offset + info.size)
                    val shorts = bytes.slice().order(ByteOrder.nativeOrder()).asShortBuffer()
                    val frames = shorts.remaining() / channels
                    if (mono.size < frames) mono = FloatArray(frames)
                    for (f in 0 until frames) {
                        var sum = 0f
                        for (c in 0 until channels) sum += shorts.get(f * channels + c)
                        mono[f] = sum / channels / 32768f
                    }
                    val need = chain.maxOutputFor(frames)
                    if (out.size < need) {
                        out = FloatArray(need)
                        pcm = ShortArray(need)
                    }
                    val m = chain.process(mono, frames, out)
                    for (i in 0 until m) pcm[i] = (out[i] * 32767f).coerceIn(-32768f, 32767f).toInt().toShort()
                    if (m > 0) encoder.encode(pcm, m, written, muxer)
                    written += m
                }
                d.releaseOutputBuffer(index, false)
                if (last) break
            }
            if (!cancelled) encoder.finish(muxer)
        } catch (e: Exception) {
            // A broken audio track must not sink the video: record it as video-only.
            DiagLog.w(TAG, "Audio import failed, continuing without it", e)
            muxer.setExpectedTracks(1)
        } finally {
            try {
                dec?.stop()
            } catch (_: IllegalStateException) {
                // Never started.
            }
            dec?.release()
            aac?.release()
            extractor?.release()
            pfd.close()
        }
    }

    /** Hands one decoded-frame callback to [encoder] and wakes the decode loop. */
    private inner class ImportSink(
        private val encoder: VideoEncoder,
        private val muxer: MovieWriter,
        private val stepNs: Long,
    ) : RecordFrameSink {
        private var base = -1L
        private var nextNs = 0L

        /** Keeps frames at the target rate (never duplicates them) and returns their time. */
        override fun onCameraFrame(cameraTimestampNs: Long): Long? {
            if (base < 0) base = cameraTimestampNs
            val rel = max(0L, cameraTimestampNs - base)
            if (rel + stepNs / 4 < nextNs) return null
            nextNs = max(nextNs, rel) + stepNs
            return rel
        }

        override fun onFrameWritten() {
            encoder.drain(muxer, endOfStream = false)
            frameDone.release()
        }
    }

    private fun detach() {
        if (attached) {
            attached = false
            renderer.detachRecorder()
        }
    }

    private fun releaseSource() {
        source?.let { renderer.releaseSource(it) }
        source = null
    }

    private fun teardownAfterFailure() {
        cancelled = true
        try {
            detach()
        } catch (e: IllegalStateException) {
            DiagLog.w(TAG, "Renderer already released", e)
        }
        decoder?.let {
            try {
                it.stop()
            } catch (_: IllegalStateException) {
                // Not started.
            }
            it.release()
        }
        decoder = null
        audioThread?.join(JOIN_TIMEOUT_MS)
        audioThread = null
        try {
            releaseSource()
        } catch (e: IllegalStateException) {
            DiagLog.w(TAG, "Renderer already released", e)
        }
        encoder?.release()
        encoder = null
        try {
            writer?.finish()
        } catch (e: IllegalStateException) {
            // The muxer never started, so there is nothing to finalise.
            DiagLog.w(TAG, "Muxer not started", e)
        }
        writer = null
        outPfd?.close()
        outPfd = null
        movieUri?.let { saver.discard(it) }
        movieUri = null
    }

    private companion object {
        const val TAG = "VideoImporter"
        const val TIMEOUT_US = 10_000L
        const val FRAME_TIMEOUT_S = 5L
        const val JOIN_TIMEOUT_MS = 5_000L
        const val AUDIO_BITRATE = 40_000

        fun findTrack(extractor: MediaExtractor, prefix: String): Int? {
            for (i in 0 until extractor.trackCount) {
                val mime = extractor.getTrackFormat(i).getString(MediaFormat.KEY_MIME) ?: continue
                if (mime.startsWith(prefix)) return i
            }
            return null
        }

        /** Pushes one compressed sample into the decoder. Returns true once the input is exhausted. */
        fun feedDecoder(decoder: MediaCodec, extractor: MediaExtractor): Boolean {
            val index = decoder.dequeueInputBuffer(TIMEOUT_US)
            if (index < 0) return false
            val buffer = checkNotNull(decoder.getInputBuffer(index))
            val size = extractor.readSampleData(buffer, 0)
            if (size < 0) {
                decoder.queueInputBuffer(index, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                return true
            }
            decoder.queueInputBuffer(index, 0, size, extractor.sampleTime, 0)
            extractor.advance()
            return false
        }
    }
}

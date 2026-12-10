package com.pocketdigicam.encode

import android.net.Uri
import android.os.ParcelFileDescriptor
import com.pocketdigicam.audio.AudioCapture
import com.pocketdigicam.audio.AudioParams
import com.pocketdigicam.camera.MediaSaver
import com.pocketdigicam.render.LookRenderer
import com.pocketdigicam.render.RecordFrameSink
import java.util.Random
import kotlin.math.max

/** Output size, frame rate and bitrate for a movie. Bitrate sits in the 1.5–3 Mbps range. */
data class VideoSpec(val width: Int, val height: Int, val fps: Int) {
    val bitrate: Int get() = if (width >= 640) 2_500_000 else 1_500_000

    companion object {
        fun of(qvga: Boolean, fps15: Boolean) = VideoSpec(
            width = if (qvga) 320 else 640,
            height = if (qvga) 240 else 480,
            fps = if (fps15) 15 else 30,
        )
    }
}

/**
 * One movie from start to finish: camera frames through the look into H.264, microphone
 * through the audio chain into AAC, both muxed into DCIM/PocketDigicam/MOVnnnnn.MP4.
 *
 * Timing: video presentation times come from camera frame timestamps with a little random
 * jitter (old sensors were not clock-accurate), and a rare dropped frame. Audio times come
 * from the sample count, which is exact.
 */
class RecordingSession(
    private val renderer: LookRenderer,
    private val saver: MediaSaver,
    private val spec: VideoSpec,
    private val withAudio: Boolean,
    private val audioParams: AudioParams,
) {
    private var uri: Uri? = null
    private var name: String = ""
    private var pfd: ParcelFileDescriptor? = null
    private var writer: MovieWriter? = null
    private var video: VideoEncoder? = null
    private var aac: AacEncoder? = null
    private var audio: AudioCapture? = null
    private val frames = FrameSink(spec.fps)

    /** Starts encoding. Returns the file name. Throws if an encoder or the file cannot start. */
    fun start(): String {
        name = saver.nextMovieName()
        val (movieUri, descriptor) = saver.beginMovie(name)
        uri = movieUri
        pfd = descriptor
        try {
            val muxer = MovieWriter(descriptor.fileDescriptor, expectedTracks = if (withAudio) 2 else 1)
            writer = muxer
            val encoder = VideoEncoder(spec.width, spec.height, spec.fps, spec.bitrate)
            video = encoder
            renderer.attachRecorder(encoder.inputSurface, frames)

            if (withAudio) {
                val audioEncoder = AacEncoder(AudioCapture.TARGET_RATE, AUDIO_BITRATE)
                aac = audioEncoder
                val capture = AudioCapture(audioParams)
                val started = capture.start { pcm, count, firstSample ->
                    audioEncoder.encode(pcm, count, firstSample, muxer)
                }
                if (started) {
                    audio = capture
                } else {
                    // The microphone is unavailable: keep recording video only.
                    muxer.setExpectedTracks(1)
                }
            }
            return name
        } catch (e: Exception) {
            abort()
            throw e
        }
    }

    /** The zoom moved: the movie's sound gets a short motor whirr. */
    fun zoomMotor() {
        audio?.zoomMotor()
    }

    /** Stops capture and finalises the file. Returns the saved name. */
    fun stop(): String {
        val movieUri = checkNotNull(uri) { "not started" }
        renderer.detachRecorder()
        audio?.stop()
        aac?.finish(checkNotNull(writer))
        video?.let {
            it.signalEndOfStream()
            it.drain(checkNotNull(writer), endOfStream = true)
        }
        writer?.finish()
        releaseEncoders()
        pfd?.close()
        saver.finishMovie(movieUri)
        return name
    }

    /** Tears everything down and deletes the partly written file. */
    fun abort() {
        try {
            renderer.detachRecorder()
        } catch (_: IllegalStateException) {
            // Renderer already released.
        }
        audio?.stop()
        writer?.finish()
        releaseEncoders()
        pfd?.close()
        uri?.let { saver.discard(it) }
    }

    private fun releaseEncoders() {
        aac?.release()
        video?.release()
        aac = null
        video = null
    }

    /**
     * Runs on the GL thread for each camera frame. Keeps every [skip]-th frame so a 30 fps
     * camera can feed a 15 fps movie, and adds jitter to the timestamps.
     */
    private inner class FrameSink(fps: Int) : RecordFrameSink {
        private val skip = max(1, CAMERA_FPS / fps)
        private val random = Random(0x2003)
        private var seen = 0L
        private var base = -1L
        private var lastPtsNs = -1L

        override fun onCameraFrame(cameraTimestampNs: Long): Long? {
            val index = seen++
            if (index % skip != 0L) return null
            if (random.nextDouble() < DROP_PROBABILITY) return null
            if (base < 0) base = cameraTimestampNs
            val jitter = (random.nextGaussian() * JITTER_SIGMA_NS).toLong()
            val pts = max(cameraTimestampNs - base + jitter, lastPtsNs + MIN_STEP_NS)
            lastPtsNs = pts
            return pts
        }

        override fun onFrameWritten() {
            val encoder = video ?: return
            val movieWriter = writer ?: return
            encoder.drain(movieWriter, endOfStream = false)
        }
    }

    private companion object {
        const val CAMERA_FPS = 30
        const val AUDIO_BITRATE = 40_000
        const val DROP_PROBABILITY = 0.004
        const val JITTER_SIGMA_NS = 2_000_000.0
        const val MIN_STEP_NS = 1_000_000L
    }
}

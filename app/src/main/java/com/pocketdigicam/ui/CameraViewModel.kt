package com.pocketdigicam.ui

import android.Manifest
import android.app.Application
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import androidx.camera.core.ImageProxy
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.viewModelScope
import com.pocketdigicam.audio.UiSounds
import com.pocketdigicam.camera.CameraController
import com.pocketdigicam.camera.FlashMode
import com.pocketdigicam.camera.MediaSaver
import com.pocketdigicam.camera.Presets
import com.pocketdigicam.camera.TuningStore
import com.pocketdigicam.camera.resolve
import com.pocketdigicam.diag.DiagLog
import com.pocketdigicam.encode.RecordingSession
import com.pocketdigicam.encode.VideoSpec
import com.pocketdigicam.render.DateStampRenderer
import com.pocketdigicam.render.DateStampText
import com.pocketdigicam.render.Look
import com.pocketdigicam.render.LookRenderer
import com.pocketdigicam.render.RenderSettings
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.Calendar
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/** Digital zoom steps, shown as 1x, 2x and 4x like an early digicam's zoom. */
val ZoomSteps = intArrayOf(1, 2, 4)

enum class CaptureMode { PHOTO, VIDEO }

/** The settings the camera screen's buttons change. [CameraViewModel] is the real one. */
interface CameraControls {
    fun setMode(mode: CaptureMode)
    fun selectPreset(delta: Int)
    fun setIntensity(value: Float)
    fun toggleLoRes()
    fun cycleZoom()
    fun cycleFlash()
    fun toggleStamp()
    fun toggleVideoSize()
    fun toggleVideoFps()
}

data class CameraUiState(
    val mode: CaptureMode = CaptureMode.PHOTO,
    val presetIndex: Int = 0,
    /** 0 = neutral, 1 = preset as designed, up to 1.5. */
    val intensity: Float = 1f,
    val loRes: Boolean = false,
    val zoom: Int = 1,
    val flash: FlashMode = FlashMode.OFF,
    val hasFlash: Boolean = false,
    val stampOn: Boolean = Presets.all[0].stampByDefault,
    /** Video options. Set from the preset when the preset changes; the user may change them. */
    val videoQvga: Boolean = Presets.all[0].defaultVideoWidth == 320,
    val videoFps15: Boolean = Presets.all[0].defaultVideoFps == 15,
    val busy: Boolean = false,
    val recording: Boolean = false,
    val recordStartMs: Long = 0L,
    val lastSaved: String? = null,
    val message: String? = null,
) {
    val preset get() = Presets.all[presetIndex]
    val videoSpec: VideoSpec get() = VideoSpec.of(videoQvga, videoFps15)
}

/**
 * Owns the GL renderer, the camera binding, photo capture and movie recording for the camera
 * screen. Survives configuration changes, so rotation never restarts the GL context.
 *
 * Every visible setting lives in [CameraUiState]. [renderSettings] derives the GPU settings
 * from it, so the viewfinder, stills and movies always match.
 */
class CameraViewModel(application: Application) : AndroidViewModel(application), CameraControls {
    val renderer = LookRenderer().also { it.start() }
    private val camera = CameraController(application, renderer)
    private val saver = MediaSaver(application)
    private val tuning = TuningStore.of(application)
    private val worker: ExecutorService = Executors.newSingleThreadExecutor { r ->
        Thread(r, "pd-capture").apply { isDaemon = true }
    }

    private val _state = MutableStateFlow(CameraUiState())
    val state: StateFlow<CameraUiState> = _state.asStateFlow()

    private var session: RecordingSession? = null
    private var stampText = ""
    private var stampBitmap: Bitmap? = null
    private var refreshJob: Job? = null

    init {
        refreshJob = viewModelScope.launch {
            while (true) {
                refreshLive()
                delay(5_000)
            }
        }
    }

    suspend fun bind(owner: LifecycleOwner) {
        camera.bind(owner)
        DiagLog.d("Camera", "bound to lifecycle, flash=${camera.hasFlash}")
        _state.update { it.copy(hasFlash = camera.hasFlash) }
        camera.setFlashMode(_state.value.flash)
        refreshLive()
    }

    override fun setMode(mode: CaptureMode) {
        if (_state.value.recording) return
        _state.update { it.copy(mode = mode) }
        refreshLive()
    }

    override fun selectPreset(delta: Int) {
        val count = Presets.all.size
        _state.update { s ->
            val index = ((s.presetIndex + delta) % count + count) % count
            val preset = Presets.all[index]
            s.copy(
                presetIndex = index,
                stampOn = preset.stampByDefault,
                videoQvga = preset.defaultVideoWidth == 320,
                videoFps15 = preset.defaultVideoFps == 15,
            )
        }
        refreshLive()
    }

    override fun setIntensity(value: Float) {
        _state.update { it.copy(intensity = value.coerceIn(0f, 1.5f)) }
        refreshLive()
    }

    override fun toggleLoRes() {
        _state.update { it.copy(loRes = !it.loRes) }
        refreshLive()
    }

    override fun cycleZoom() {
        _state.update { s ->
            s.copy(zoom = ZoomSteps[(ZoomSteps.indexOf(s.zoom) + 1) % ZoomSteps.size])
        }
        // A real zoom motor is heard on the movie's sound track while it moves.
        session?.zoomMotor()
        refreshLive()
    }

    override fun cycleFlash() {
        val next = when (_state.value.flash) {
            FlashMode.OFF -> FlashMode.FLASH
            FlashMode.FLASH -> FlashMode.TORCH
            FlashMode.TORCH -> FlashMode.OFF
        }
        _state.update { it.copy(flash = next) }
        camera.setFlashMode(next)
        refreshLive()
    }

    override fun toggleStamp() {
        _state.update { it.copy(stampOn = !it.stampOn) }
        refreshLive()
    }

    override fun toggleVideoSize() {
        if (_state.value.recording) return
        _state.update { it.copy(videoQvga = !it.videoQvga) }
        refreshLive()
    }

    override fun toggleVideoFps() {
        if (_state.value.recording) return
        _state.update { it.copy(videoFps15 = !it.videoFps15) }
        refreshLive()
    }

    /** The big button: takes a photo, or starts or stops a movie, depending on mode. */
    fun shutter() {
        when (_state.value.mode) {
            CaptureMode.PHOTO -> takePhoto()
            CaptureMode.VIDEO -> if (_state.value.recording) stopRecording() else startRecording()
        }
    }

    fun takePhoto() {
        if (_state.value.busy) return
        _state.update { it.copy(busy = true, message = null) }
        camera.takePhoto(
            worker,
            onImage = { image -> processCapture(image) },
            onError = { e -> fail(e.message ?: "Capture failed") },
        )
    }

    fun startRecording() {
        val s = _state.value
        if (s.recording || s.busy) return
        val withAudio = hasPermission(Manifest.permission.RECORD_AUDIO)
        worker.execute {
            try {
                val recording = RecordingSession(renderer, saver, s.videoSpec, withAudio, tuning.audioParams())
                recording.start()
                session = recording
                _state.update {
                    it.copy(recording = true, recordStartMs = System.currentTimeMillis(), message = null)
                }
                refreshLive()
                UiSounds.beepStart()
            } catch (e: Exception) {
                fail(e.message ?: "Could not start recording")
            }
        }
    }

    fun stopRecording() {
        worker.execute {
            val active = session ?: return@execute
            session = null
            val name = try {
                active.stop()
            } catch (e: Exception) {
                active.abort()
                _state.update { it.copy(recording = false, message = e.message ?: "Recording failed") }
                refreshLive()
                return@execute
            }
            _state.update { it.copy(recording = false, lastSaved = name) }
            refreshLive()
            UiSounds.beepStop()
        }
    }

    /** Called when the camera screen comes back, so debug-screen changes take effect. */
    fun reloadTuning() = refreshLive()

    /** Movies cannot keep recording in the background, so finish the file cleanly instead. */
    fun onAppBackgrounded() {
        if (_state.value.recording) {
            stopRecording()
            _state.update { it.copy(message = "Saved: app went to background") }
        }
    }

    override fun onCleared() {
        refreshJob?.cancel()
        // Abort first: the encoder needs the GL thread alive to detach cleanly.
        session?.abort()
        session = null
        camera.unbind()
        worker.shutdown()
        renderer.release()
    }

    /** Runs on the capture thread: decode → GPU look → JPEG → MediaStore. */
    private fun processCapture(image: ImageProxy) {
        val bytes: ByteArray
        val rotation: Int
        try {
            val buffer = image.planes[0].buffer
            bytes = ByteArray(buffer.remaining()).also { buffer.get(it) }
            rotation = image.imageInfo.rotationDegrees
        } finally {
            image.close()
        }
        try {
            val s = _state.value
            val resolved = s.preset.resolve(s.intensity, s.loRes)
            val source = decodeUpright(bytes, rotation)
            val still = try {
                renderer.renderStill(source, renderSettings(s, s.preset.photoWidth, s.preset.photoHeight, video = false))
            } finally {
                source.recycle()
            }
            val saved = saver.saveJpeg(still, resolved.jpegQuality)
            still.recycle()
            _state.update { it.copy(busy = false, lastSaved = saved.name) }
            UiSounds.shutter()
        } catch (e: Exception) {
            fail(e.message ?: "Could not save photo")
        }
    }

    private fun fail(message: String) = _state.update { it.copy(busy = false, message = message) }

    private fun hasPermission(permission: String): Boolean =
        ContextCompat.checkSelfPermission(getApplication(), permission) == PackageManager.PERMISSION_GRANTED

    private fun decodeUpright(bytes: ByteArray, rotation: Int): Bitmap {
        val decoded = checkNotNull(BitmapFactory.decodeByteArray(bytes, 0, bytes.size)) { "Bad capture data" }
        if (rotation == 0) return decoded
        val matrix = Matrix().apply { postRotate(rotation.toFloat()) }
        return Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, matrix, true)
            .also { decoded.recycle() }
    }

    /** Pushes the current state to the live viewfinder (and to the encoder while recording). */
    private fun refreshLive() {
        val s = _state.value
        val (w, h) = if (s.mode == CaptureMode.VIDEO) {
            s.videoSpec.width to s.videoSpec.height
        } else {
            VIEWFINDER_WIDTH to VIEWFINDER_HEIGHT
        }
        renderer.settings = renderSettings(s, w, h, video = s.recording)
    }

    /**
     * GPU settings for one output size, derived from a single state snapshot. [video] turns on
     * the movie-only passes: compression blocks and temporal soft motion.
     */
    private fun renderSettings(s: CameraUiState, width: Int, height: Int, video: Boolean): RenderSettings {
        val resolved = s.preset.resolve(s.intensity, s.loRes)
        val flashStrength = if (s.flash == FlashMode.OFF) 0f else s.preset.flashStrength
        return RenderSettings(
            look = tuning.applyLook(resolved.look).with(Look.FLASH_SIM, flashStrength),
            outWidth = width,
            outHeight = height,
            zoom = s.zoom,
            loRes = resolved.loResFactor,
            video = video,
            stamp = if (s.stampOn) currentStamp() else null,
            stampScale = s.preset.stampScale,
        )
    }

    /** Re-renders the stamp only when the minute changes. Bitmap identity keeps the GL upload cached. */
    private fun currentStamp(): Bitmap {
        val text = DateStampText.format(Calendar.getInstance())
        if (text != stampText || stampBitmap == null) {
            stampText = text
            stampBitmap = DateStampRenderer.render(text, STAMP_DIGIT_PX)
        }
        return checkNotNull(stampBitmap)
    }

    private companion object {
        const val VIEWFINDER_WIDTH = 640
        const val VIEWFINDER_HEIGHT = 480
        const val STAMP_DIGIT_PX = 40
    }
}

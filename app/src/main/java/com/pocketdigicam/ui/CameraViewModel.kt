package com.pocketdigicam.ui

import android.app.Application
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import androidx.camera.core.ImageProxy
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.viewModelScope
import com.pocketdigicam.camera.CameraController
import com.pocketdigicam.camera.FlashMode
import com.pocketdigicam.camera.MediaSaver
import com.pocketdigicam.render.DateStampRenderer
import com.pocketdigicam.render.DateStampText
import com.pocketdigicam.render.Look
import com.pocketdigicam.render.LookParams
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

data class CameraUiState(
    val flash: FlashMode = FlashMode.OFF,
    val hasFlash: Boolean = false,
    val stampOn: Boolean = true,
    val busy: Boolean = false,
    val lastSaved: String? = null,
    val message: String? = null,
)

/**
 * Owns the GL renderer, the camera binding and the capture flow for the camera screen.
 * Survives configuration changes, so rotation never restarts the GL context.
 */
class CameraViewModel(application: Application) : AndroidViewModel(application) {
    val renderer = LookRenderer().also { it.start() }
    private val camera = CameraController(application, renderer)
    private val saver = MediaSaver(application)
    private val capture: ExecutorService = Executors.newSingleThreadExecutor { r ->
        Thread(r, "pd-capture").apply { isDaemon = true }
    }

    private val _state = MutableStateFlow(CameraUiState())
    val state: StateFlow<CameraUiState> = _state.asStateFlow()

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
        _state.update { it.copy(hasFlash = camera.hasFlash) }
        camera.setFlashMode(_state.value.flash)
        refreshLive()
    }

    fun cycleFlash() {
        val next = when (_state.value.flash) {
            FlashMode.OFF -> FlashMode.FLASH
            FlashMode.FLASH -> FlashMode.TORCH
            FlashMode.TORCH -> FlashMode.OFF
        }
        _state.update { it.copy(flash = next) }
        camera.setFlashMode(next)
        refreshLive()
    }

    fun toggleStamp() {
        _state.update { it.copy(stampOn = !it.stampOn) }
        refreshLive()
    }

    fun takePhoto() {
        if (_state.value.busy) return
        _state.update { it.copy(busy = true, message = null) }
        camera.takePhoto(
            capture,
            onImage = { image -> processCapture(image) },
            onError = { e -> fail(e.message ?: "Capture failed") },
        )
    }

    override fun onCleared() {
        refreshJob?.cancel()
        camera.unbind()
        renderer.release()
        capture.shutdown()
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
            val source = decodeUpright(bytes, rotation)
            val still = try {
                renderer.renderStill(source, stillSettings())
            } finally {
                source.recycle()
            }
            val saved = saver.saveJpeg(still, JPEG_QUALITY)
            still.recycle()
            _state.update { it.copy(busy = false, lastSaved = saved.name) }
        } catch (e: Exception) {
            fail(e.message ?: "Could not save photo")
        }
    }

    private fun fail(message: String) = _state.update { it.copy(busy = false, message = message) }

    private fun decodeUpright(bytes: ByteArray, rotation: Int): Bitmap {
        val decoded = checkNotNull(BitmapFactory.decodeByteArray(bytes, 0, bytes.size)) { "Bad capture data" }
        if (rotation == 0) return decoded
        val matrix = Matrix().apply { postRotate(rotation.toFloat()) }
        return Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, matrix, true)
            .also { decoded.recycle() }
    }

    private fun stillSettings(): RenderSettings {
        val s = _state.value
        return RenderSettings(
            look = lookFor(s.flash),
            outWidth = PHOTO_WIDTH,
            outHeight = PHOTO_HEIGHT,
            stamp = if (s.stampOn) currentStamp() else null,
        )
    }

    /** Pushes the current state to the live viewfinder. */
    private fun refreshLive() {
        val s = _state.value
        renderer.settings = RenderSettings(
            look = lookFor(s.flash),
            outWidth = VIEWFINDER_WIDTH,
            outHeight = VIEWFINDER_HEIGHT,
            stamp = if (s.stampOn) currentStamp() else null,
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

    private fun lookFor(flash: FlashMode): LookParams =
        LookParams().with(Look.FLASH_SIM, if (flash == FlashMode.OFF) 0f else FLASH_SIM_STRENGTH)

    private companion object {
        const val VIEWFINDER_WIDTH = 640
        const val VIEWFINDER_HEIGHT = 480
        const val PHOTO_WIDTH = 1600
        const val PHOTO_HEIGHT = 1200
        const val JPEG_QUALITY = 70
        const val STAMP_DIGIT_PX = 40
        const val FLASH_SIM_STRENGTH = 0.8f
    }
}

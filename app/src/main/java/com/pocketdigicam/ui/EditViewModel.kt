package com.pocketdigicam.ui

import android.app.Application
import android.graphics.Bitmap
import android.net.Uri
import com.pocketdigicam.diag.DiagLog
import com.pocketdigicam.camera.MediaSaver
import com.pocketdigicam.camera.Presets
import com.pocketdigicam.camera.TuningStore
import com.pocketdigicam.camera.resolve
import com.pocketdigicam.edit.PhotoImporter
import com.pocketdigicam.edit.VideoImporter
import com.pocketdigicam.encode.VideoSpec
import com.pocketdigicam.render.DateStampRenderer
import com.pocketdigicam.render.DateStampText
import com.pocketdigicam.render.Look
import com.pocketdigicam.render.LookRenderer
import com.pocketdigicam.render.RenderSettings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.util.Calendar
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

enum class EditKind { PHOTO, VIDEO }

data class EditUiState(
    val kind: EditKind? = null,
    val presetIndex: Int = 0,
    val intensity: Float = 1f,
    val loRes: Boolean = false,
    val stampOn: Boolean = Presets.all[0].stampByDefault,
    val busy: Boolean = false,
    /** 0..1 while a movie is being processed. */
    val progress: Float = 0f,
    val message: String? = null,
    val lastSaved: String? = null,
) {
    val preset get() = Presets.all[presetIndex]
}

/**
 * Turns one gallery photo or movie into a CCD-look copy in DCIM/PocketDigicam. Uses its own
 * GL renderer, separate from the camera's, so the two never share state.
 *
 * Created by [EditScreen] and released with [close]. Not a ViewModel: its lifetime is the
 * edit screen's, and [close] must be called when that screen leaves.
 */
class EditViewModel(application: Application) {
    private val context = application
    private val renderer = LookRenderer().also { it.start() }
    private val saver = MediaSaver(application)
    private val tuning = TuningStore.of(application)
    private val worker: ExecutorService = Executors.newSingleThreadExecutor { r ->
        Thread(r, "pd-edit").apply { isDaemon = true }
    }

    private val _state = MutableStateFlow(EditUiState())
    val state = _state.asStateFlow()

    private var sourceUri: Uri? = null

    @Volatile
    private var importer: VideoImporter? = null

    /** Called with the picked gallery item. The kind comes from its MIME type. */
    fun onPicked(uri: Uri) {
        val isVideo = context.contentResolver.getType(uri)?.startsWith("video/") == true
        sourceUri = uri
        _state.update {
            it.copy(
                kind = if (isVideo) EditKind.VIDEO else EditKind.PHOTO,
                message = null,
                lastSaved = null,
                progress = 0f,
            )
        }
    }

    fun selectPreset(delta: Int) {
        val count = Presets.all.size
        _state.update { s -> s.copy(presetIndex = ((s.presetIndex + delta) % count + count) % count) }
    }

    fun setIntensity(value: Float) = _state.update { it.copy(intensity = value.coerceIn(0f, 1.5f)) }

    fun toggleLoRes() = _state.update { it.copy(loRes = !it.loRes) }

    fun toggleStamp() = _state.update { it.copy(stampOn = !it.stampOn) }

    /** Starts processing the picked item in the background. */
    fun process() {
        val s = _state.value
        val uri = sourceUri ?: return
        val kind = s.kind ?: return
        if (s.busy) return
        _state.update { it.copy(busy = true, progress = 0f, message = null) }
        worker.execute {
            try {
                val name = when (kind) {
                    EditKind.PHOTO -> processPhoto(uri, s)
                    EditKind.VIDEO -> processVideo(uri, s)
                }
                _state.update { it.copy(busy = false, progress = 1f, lastSaved = name, message = "Saved $name") }
            } catch (e: Exception) {
                DiagLog.w(TAG, "Edit failed", e)
                _state.update { it.copy(busy = false, message = e.message ?: "Could not process this file") }
            }
        }
    }

    /** Cancels any running movie, then frees the GL context once the worker is idle. */
    fun close() {
        importer?.cancel()
        worker.execute { renderer.release() }
        worker.shutdown()
    }

    private fun processPhoto(uri: Uri, s: EditUiState): String {
        val source = PhotoImporter.decodeUpright(context.contentResolver, uri)
        val still = try {
            renderer.renderStill(
                source,
                settingsFor(s, s.preset.photoWidth, s.preset.photoHeight, video = false),
            )
        } finally {
            source.recycle()
        }
        val quality = s.preset.resolve(s.intensity, s.loRes).jpegQuality
        val saved = try {
            saver.saveJpeg(still, quality)
        } finally {
            still.recycle()
        }
        return saved.name
    }

    private fun processVideo(uri: Uri, s: EditUiState): String {
        val spec = VideoSpec.of(
            qvga = s.preset.defaultVideoWidth == 320,
            fps15 = s.preset.defaultVideoFps == 15,
        )
        val run = VideoImporter(
            context = context,
            renderer = renderer,
            saver = saver,
            spec = spec,
            settings = settingsFor(s, spec.width, spec.height, video = true),
            audioParams = tuning.audioParams(),
            onProgress = { p -> _state.update { it.copy(progress = p) } },
        )
        importer = run
        try {
            return run.run(uri)
        } finally {
            importer = null
        }
    }

    /** Same look as the camera, built from one snapshot of the edit state. */
    private fun settingsFor(s: EditUiState, width: Int, height: Int, video: Boolean): RenderSettings {
        val resolved = s.preset.resolve(s.intensity, s.loRes)
        val stamp: Bitmap? = if (s.stampOn) {
            DateStampRenderer.render(DateStampText.format(Calendar.getInstance()), STAMP_DIGIT_PX)
        } else {
            null
        }
        return RenderSettings(
            look = tuning.applyLook(resolved.look).with(Look.FLASH_SIM, 0f),
            outWidth = width,
            outHeight = height,
            zoom = 1,
            loRes = resolved.loResFactor,
            video = video,
            stamp = stamp,
            stampScale = s.preset.stampScale,
        )
    }

    private companion object {
        const val TAG = "EditViewModel"
        const val STAMP_DIGIT_PX = 40
    }
}

package com.pocketdigicam.camera

import android.content.Context
import android.util.Size
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import com.pocketdigicam.render.LookRenderer
import java.util.concurrent.Executor
import kotlin.coroutines.resume
import kotlin.coroutines.suspendCoroutine

/** Flash behaviour for stills and the torch. The look's flash simulation follows [isOn]. */
enum class FlashMode { OFF, FLASH, TORCH }

/**
 * Binds the back camera to the lifecycle. Preview frames are routed into [renderer]'s camera
 * texture; the look is applied on the GPU, not by CameraX. Stills come from [ImageCapture]
 * at 2048×1536 and are processed by the same pipeline.
 */
class CameraController(private val context: Context, private val renderer: LookRenderer) {
    var camera: Camera? = null
        private set

    private var provider: ProcessCameraProvider? = null
    private var imageCapture: ImageCapture? = null

    val hasFlash: Boolean get() = camera?.cameraInfo?.hasFlashUnit() == true

    suspend fun bind(owner: LifecycleOwner) {
        val cameraProvider = provider ?: awaitProvider().also { provider = it }
        val fourThree = AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY

        val previewSelector = ResolutionSelector.Builder()
            .setAspectRatioStrategy(fourThree)
            .setResolutionStrategy(
                ResolutionStrategy(Size(1280, 960), ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER),
            )
            .build()
        val preview = Preview.Builder()
            .setResolutionSelector(previewSelector)
            .build()

        val mainExecutor = ContextCompat.getMainExecutor(context)
        preview.setSurfaceProvider(mainExecutor) { request ->
            val size = request.resolution
            val surface = renderer.provideCameraSurface(size.width, size.height)
            request.provideSurface(surface, mainExecutor) { /* the renderer keeps the surface */ }
        }

        val captureSelector = ResolutionSelector.Builder()
            .setAspectRatioStrategy(fourThree)
            .setResolutionStrategy(
                ResolutionStrategy(Size(2048, 1536), ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER),
            )
            .build()
        val capture = ImageCapture.Builder()
            .setResolutionSelector(captureSelector)
            .setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY)
            .build()
        imageCapture = capture

        cameraProvider.unbindAll()
        camera = cameraProvider.bindToLifecycle(
            owner,
            CameraSelector.DEFAULT_BACK_CAMERA,
            preview,
            capture,
        )
    }

    /** Applies the flash mode: a flash for the next still, or a continuous torch. */
    fun setFlashMode(mode: FlashMode) {
        val cam = camera ?: return
        imageCapture?.flashMode = if (mode == FlashMode.FLASH) ImageCapture.FLASH_MODE_ON else ImageCapture.FLASH_MODE_OFF
        if (cam.cameraInfo.hasFlashUnit()) {
            cam.cameraControl.enableTorch(mode == FlashMode.TORCH)
        }
    }

    /**
     * Captures one still. [onImage] runs on [executor] and owns the ImageProxy; close it when
     * done. [onError] is called on the same executor.
     */
    fun takePhoto(
        executor: Executor,
        onImage: (ImageProxy) -> Unit,
        onError: (Exception) -> Unit,
    ) {
        val capture = imageCapture ?: run {
            onError(IllegalStateException("Camera is not bound"))
            return
        }
        capture.takePicture(executor, object : ImageCapture.OnImageCapturedCallback() {
            override fun onCaptureSuccess(image: ImageProxy) = onImage(image)
            override fun onError(exception: ImageCaptureException) = onError(exception)
        })
    }

    fun unbind() {
        provider?.unbindAll()
        camera = null
        imageCapture = null
    }

    private suspend fun awaitProvider(): ProcessCameraProvider = suspendCoroutine { cont ->
        val future = ProcessCameraProvider.getInstance(context)
        future.addListener(
            { cont.resume(future.get()) },
            ContextCompat.getMainExecutor(context),
        )
    }
}

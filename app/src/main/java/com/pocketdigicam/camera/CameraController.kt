package com.pocketdigicam.camera

import android.content.Context
import android.util.Size
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import com.pocketdigicam.render.LookRenderer
import kotlin.coroutines.resume
import kotlin.coroutines.suspendCoroutine

/**
 * Binds the back camera to the lifecycle. Preview frames are routed into [renderer]'s camera
 * texture; the look is applied on the GPU, not by CameraX.
 */
class CameraController(private val context: Context, private val renderer: LookRenderer) {
    var camera: Camera? = null
        private set

    private var provider: ProcessCameraProvider? = null

    suspend fun bind(owner: LifecycleOwner) {
        val cameraProvider = provider ?: awaitProvider().also { provider = it }
        val previewSelector = ResolutionSelector.Builder()
            .setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY)
            .setResolutionStrategy(
                ResolutionStrategy(
                    Size(1280, 960),
                    ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER,
                ),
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

        cameraProvider.unbindAll()
        camera = cameraProvider.bindToLifecycle(
            owner,
            CameraSelector.DEFAULT_BACK_CAMERA,
            preview,
        )
    }

    fun unbind() {
        provider?.unbindAll()
        camera = null
    }

    private suspend fun awaitProvider(): ProcessCameraProvider = suspendCoroutine { cont ->
        val future = ProcessCameraProvider.getInstance(context)
        future.addListener(
            { cont.resume(future.get()) },
            ContextCompat.getMainExecutor(context),
        )
    }
}

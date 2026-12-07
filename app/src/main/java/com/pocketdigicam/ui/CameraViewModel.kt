package com.pocketdigicam.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import com.pocketdigicam.camera.CameraController
import com.pocketdigicam.render.LookRenderer

/**
 * Owns the GL renderer and camera binding for the camera screen. Lives in the ViewModel so
 * rotation or other configuration changes do not restart the GL context.
 */
class CameraViewModel(application: Application) : AndroidViewModel(application) {
    val renderer = LookRenderer().also { it.start() }
    val cameraController = CameraController(application, renderer)

    override fun onCleared() {
        cameraController.unbind()
        renderer.release()
    }
}

package com.pocketdigicam.render

import android.graphics.SurfaceTexture
import android.opengl.EGLSurface
import android.opengl.GLES11Ext
import android.opengl.GLES30
import android.util.Log
import android.view.Surface

/**
 * Owns the GL context and the camera input texture. All methods are safe to call from the
 * main thread; work is marshalled to [gl].
 *
 * Milestone 1: camera frames are drawn straight to the viewfinder. The look passes are added
 * in milestone 2 between the camera texture and the presentation step.
 */
class LookRenderer {
    private val gl = GlThread("PocketDigicam-GL")

    private var egl: EglCore? = null
    private var oesTexture = 0
    private var cameraTexture: SurfaceTexture? = null
    private var cameraSurface: Surface? = null
    private var passthrough: GlProgram? = null
    private var viewfinder: EGLSurface? = null
    private val texMatrix = FloatArray(16)

    /** Creates the GL context and camera texture. Must be called once before use. */
    fun start() = gl.runSync {
        val core = EglCore()
        egl = core
        core.makeCurrentPbuffer()
        Quad.init()
        oesTexture = GlUtil.createOesTexture()
        val st = SurfaceTexture(oesTexture)
        st.setOnFrameAvailableListener({ onCameraFrame() }, gl.handler)
        cameraTexture = st
        cameraSurface = Surface(st)
        passthrough = GlProgram(Shaders.VERTEX, Shaders.PASSTHROUGH_OES)
        GlUtil.checkGl("LookRenderer.start")
    }

    /**
     * Returns the Surface CameraX should write preview frames into. Sets the buffer size to
     * the resolution CameraX negotiated.
     */
    fun provideCameraSurface(width: Int, height: Int): Surface = gl.runSync {
        cameraTexture?.setDefaultBufferSize(width, height)
        checkNotNull(cameraSurface) { "start() was not called" }
    }

    /** Attaches or detaches the on-screen viewfinder. Blocks until the GL side has updated. */
    fun setViewfinder(surface: Surface?) = gl.runSync {
        val core = egl ?: return@runSync
        viewfinder?.let { core.destroySurface(it) }
        viewfinder = null
        if (surface != null && surface.isValid) {
            viewfinder = try {
                core.createWindowSurface(surface)
            } catch (e: IllegalStateException) {
                Log.w(TAG, "Viewfinder surface unavailable", e)
                null
            }
        }
    }

    /** Stops the GL thread and frees everything it owns. */
    fun release() {
        gl.runSync {
            val core = egl ?: return@runSync
            viewfinder?.let { core.destroySurface(it) }
            viewfinder = null
            passthrough?.release()
            cameraTexture?.setOnFrameAvailableListener(null)
            cameraSurface?.release()
            cameraTexture?.release()
            cameraSurface = null
            cameraTexture = null
            core.makeCurrentPbuffer()
            core.release()
            egl = null
        }
        gl.quit()
    }

    /** Runs on the GL thread every time CameraX delivers a frame. */
    private fun onCameraFrame() {
        val st = cameraTexture ?: return
        val core = egl ?: return
        st.updateTexImage()
        val vf = viewfinder ?: return
        st.getTransformMatrix(texMatrix)

        core.makeCurrent(vf)
        val w = core.surfaceWidth(vf)
        val h = core.surfaceHeight(vf)
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
        GLES30.glViewport(0, 0, w, h)
        GLES30.glClearColor(0f, 0f, 0f, 1f)
        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT)

        val program = passthrough ?: return
        program.use()
        val rect = fitRect(w, h, 4f / 3f)
        program.setVec4("uRect", rect[0], rect[1], rect[2], rect[3])
        program.setMat4("uTexMatrix", texMatrix)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, oesTexture)
        program.setInt("uTex", 0)
        Quad.draw()

        core.swapBuffers(vf)
    }

    companion object {
        private const val TAG = "LookRenderer"

        /**
         * Clip-space rectangle that fits a [contentAspect] frame inside a w×h surface with
         * letterboxing. Returns (offsetX, offsetY, scaleX, scaleY).
         */
        fun fitRect(w: Int, h: Int, contentAspect: Float): FloatArray {
            val viewAspect = w.toFloat() / h.toFloat()
            return if (viewAspect > contentAspect) {
                floatArrayOf(0f, 0f, contentAspect / viewAspect, 1f)
            } else {
                floatArrayOf(0f, 0f, 1f, viewAspect / contentAspect)
            }
        }
    }
}

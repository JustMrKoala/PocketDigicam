package com.pocketdigicam.render

import android.graphics.Bitmap
import android.graphics.SurfaceTexture
import android.opengl.EGLSurface
import android.opengl.GLES11Ext
import android.opengl.GLES30
import com.pocketdigicam.diag.DiagLog
import android.view.Surface
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.max
import kotlin.math.roundToInt

/** Everything the pipeline needs for one frame. Replaced atomically by the UI thread. */
data class RenderSettings(
    val look: LookParams = LookParams(),
    val outWidth: Int = 640,
    val outHeight: Int = 480,
    /** Digital zoom step: 1, 2 or 4. Crops the source, like an old camera's zoom. */
    val zoom: Int = 1,
    /** Below 1 the input is resampled to a smaller stage first, which blurs and blocks it. */
    val loRes: Float = 1f,
    /** Video frames get the compression-block pass and temporal soft motion. */
    val video: Boolean = false,
    /** Date-stamp artwork (premultiplied alpha), composited bottom-right. Null for no stamp. */
    val stamp: Bitmap? = null,
    /** Multiplies the stamp's size. */
    val stampScale: Float = 1f,
)

/**
 * Called on the GL thread for every camera frame while a recorder is attached.
 * The recorder decides timing; the renderer only obeys.
 */
interface RecordFrameSink {
    /** Presentation time in ns for this camera frame, or null to skip it. */
    fun onCameraFrame(cameraTimestampNs: Long): Long?

    /** Called after the frame has been swapped into the encoder's input surface. */
    fun onFrameWritten()
}

/**
 * Owns the GL context, the camera input texture and the look pipeline. Public methods are
 * safe to call from any thread; GL work runs on [gl].
 *
 * Pipeline per frame:
 *   1. resample  camera/bitmap → stage (box-filtered, cropped for zoom, optional lo-res)
 *   2. look      stage → ping/pong (all CCD effects, see Shaders.LOOK)
 *   3. blocks    (video only) → ping/pong
 *   4. present   final → each output surface, letterboxed
 */
class LookRenderer {
    private val gl = GlThread("PocketDigicam-GL")

    /** Read on the GL thread once per frame. Assign a new copy to change the look live. */
    @Volatile
    var settings: RenderSettings = RenderSettings()

    private var egl: EglCore? = null
    private var oesTexture = 0
    private var cameraTexture: SurfaceTexture? = null
    private var cameraSurface: Surface? = null
    private val texMatrix = FloatArray(16)
    private val flipMatrix = floatArrayOf(
        1f, 0f, 0f, 0f,
        0f, -1f, 0f, 0f,
        0f, 0f, 1f, 0f,
        0f, 1f, 0f, 1f,
    )

    private lateinit var resampleOes: GlProgram
    private lateinit var rawOes: GlProgram
    private lateinit var resample2d: GlProgram
    private lateinit var look: GlProgram
    private lateinit var blocks: GlProgram
    private lateinit var presentProgram: GlProgram
    private lateinit var lightsProgram: GlProgram
    private lateinit var flareProgram: GlProgram
    private lateinit var columnProgram: GlProgram

    private var viewfinder: EGLSurface? = null
    /** Pixel size of the viewfinder, from the SurfaceView's own callback (not an EGL query). */
    private var viewfinderWidth = 0
    private var viewfinderHeight = 0
    private var cameraFrames = 0
    /** Set for sampled frames: reads back pixels after each pass to find where output goes black. */
    private var probeNow = false
    private var lastLookFbo = 0
    private var recordEgl: EGLSurface? = null
    private var recordSink: RecordFrameSink? = null
    private var importSource: FrameSource? = null
    private var importSettings: RenderSettings? = null
    private val sourceMatrix = FloatArray(16)
    private var stage: RenderTarget? = null
    /** Half-size light-energy map, and the flare and smear targets built from it. */
    private var lights: RenderTarget? = null
    private var flareTmp: RenderTarget? = null
    private var flareA: RenderTarget? = null
    private var flareB: RenderTarget? = null
    private var column: RenderTarget? = null

    /** Null until first tried: whether light energy can be kept in half-float targets. */
    private var halfFloatLights: Boolean? = null

    /** Light energy is stored times this; 1 with half floats, smaller for 8-bit targets. */
    private val energyScale: Float get() = if (halfFloatLights == true) 1f else 1f / 24f
    private var ping: RenderTarget? = null
    private var pong: RenderTarget? = null
    /** Holds the stamped output so the stamp never feeds back into the motion-blend history. */
    private var scratch: RenderTarget? = null
    private var lastFinal: RenderTarget? = null
    private var stampTexture = 0
    private var stampSource: Bitmap? = null
    private var frame = 0

    /** Creates the GL context, camera texture and programs. Call once before use. */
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
        resampleOes = GlProgram(Shaders.VERTEX, Shaders.RESAMPLE_OES)
        rawOes = GlProgram(Shaders.VERTEX, Shaders.RAW_OES)
        resample2d = GlProgram(Shaders.VERTEX, Shaders.RESAMPLE_2D)
        look = GlProgram(Shaders.VERTEX, Shaders.LOOK)
        blocks = GlProgram(Shaders.VERTEX, Shaders.BLOCKS)
        presentProgram = GlProgram(Shaders.VERTEX, Shaders.PRESENT_2D)
        lightsProgram = GlProgram(Shaders.VERTEX, Shaders.LIGHTS)
        flareProgram = GlProgram(Shaders.VERTEX, Shaders.FLARE)
        columnProgram = GlProgram(Shaders.VERTEX, Shaders.COLUMN)
        GlUtil.checkGl("LookRenderer.start")
    }

    /**
     * Returns the Surface CameraX should write preview frames into. Sets the buffer size to
     * the resolution CameraX negotiated.
     */
    fun provideCameraSurface(width: Int, height: Int, rotationDegrees: Int = 0): Surface = gl.runSync {
        cameraTexture?.setDefaultBufferSize(width, height)
        cameraWidth = width
        cameraHeight = height
        cameraRotation = ((rotationDegrees % 360) + 360) % 360
        DiagLog.d(TAG, "camera buffer ${width}x$height rotate=$cameraRotation")
        checkNotNull(cameraSurface) { "start() was not called" }
    }

    /** Attaches or detaches the on-screen viewfinder. Blocks until the GL side has updated. */
    fun setViewfinder(surface: Surface?, width: Int = 0, height: Int = 0) = gl.runSync {
        val core = egl ?: return@runSync
        viewfinder?.let { core.destroySurface(it) }
        viewfinder = null
        viewfinderWidth = width
        viewfinderHeight = height
        DiagLog.d(TAG, "viewfinder ${width}x$height valid=${surface?.isValid}")
        if (surface != null && surface.isValid) {
            viewfinder = try {
                core.createWindowSurface(surface)
            } catch (e: IllegalStateException) {
                DiagLog.w(TAG, "Viewfinder surface unavailable", e)
                null
            }
        }
    }

    /**
     * Routes every frame into the encoder's input surface. The GL thread stops writing when
     * [detachRecorder] returns, so the caller may then signal end-of-stream safely.
     */
    fun attachRecorder(surface: Surface, sink: RecordFrameSink) = gl.runSync {
        attachOutput(surface, sink, importFrom = null, importSettings = null)
    }

    /** Movie import: frames from [source] are rendered with [importSettings] into [surface]. */
    fun attachImport(source: FrameSource, surface: Surface, importSettings: RenderSettings, sink: RecordFrameSink) =
        gl.runSync {
            attachOutput(surface, sink, importFrom = source, importSettings = importSettings)
        }

    private fun attachOutput(surface: Surface, sink: RecordFrameSink, importFrom: FrameSource?, importSettings: RenderSettings?) {
        val core = egl ?: return
        recordEgl?.let { core.destroySurface(it) }
        recordEgl = core.createWindowSurface(surface)
        recordSink = sink
        importSource = importFrom
        this.importSettings = importSettings
    }

    fun detachRecorder() = gl.runSync {
        val core = egl ?: return@runSync
        recordSink = null
        importSource = null
        importSettings = null
        recordEgl?.let { core.destroySurface(it) }
        recordEgl = null
    }

    /** Stops the GL thread and frees everything it owns. */
    fun release() {
        gl.runSync {
            val core = egl ?: return@runSync
            viewfinder?.let { core.destroySurface(it) }
            viewfinder = null
            recordEgl?.let { core.destroySurface(it) }
            recordEgl = null
            recordSink = null
            cameraTexture?.setOnFrameAvailableListener(null)
            cameraSurface?.release()
            cameraTexture?.release()
            cameraSurface = null
            cameraTexture = null
            stage?.delete(); ping?.delete(); pong?.delete(); scratch?.delete()
            stage = null; ping = null; pong = null; scratch = null; lastFinal = null
            deleteLightTargets()
            if (stampTexture != 0) GLES30.glDeleteTextures(1, intArrayOf(stampTexture), 0)
            stampTexture = 0; stampSource = null
            core.makeCurrentPbuffer()
            core.release()
            egl = null
        }
        gl.quit()
    }

    /** GL thread: runs for every camera frame CameraX delivers. */
    private fun onCameraFrame() {
        val st = cameraTexture ?: return
        st.updateTexImage()
        st.getTransformMatrix(texMatrix)
        applyRotation(texMatrix, cameraRotation)
        probeNow = cameraFrames % 60 == 0
        if (probeNow) DiagLog.d(TAG, "camera texMatrix=${texMatrix.joinToString(",") { "%.2f".format(it) }}")
        if (++cameraFrames % 120 == 1) {
            DiagLog.d(TAG, "camera frame #$cameraFrames viewfinder=${viewfinder != null} ${viewfinderWidth}x$viewfinderHeight")
        }
        // While a movie is being imported the camera is ignored, so its frames never mix in.
        if (importSource != null || egl == null) return
        // The camera transform turns the buffer to the natural (portrait) orientation and
        // applyRotation turns it back to the landscape screen, so the sampled picture has the
        // buffer's own width and height. Swapping them would crop and stretch it vertically.
        val input = InputTexture(
            GLES11Ext.GL_TEXTURE_EXTERNAL_OES, oesTexture, texMatrix.copyOf(),
            cameraWidth, cameraHeight,
        )
        produceFrame(input, st.timestamp, fromImport = false)
    }

    /** GL thread: a decoded frame arrived in an imported source. */
    private fun onSourceFrame(source: FrameSource) {
        val st = source.surfaceTexture
        st.updateTexImage()
        if (source !== importSource) return
        st.getTransformMatrix(sourceMatrix)
        val input = InputTexture(
            GLES11Ext.GL_TEXTURE_EXTERNAL_OES, source.texture, sourceMatrix.copyOf(),
            source.width, source.height,
        )
        produceFrame(input, st.timestamp, fromImport = true)
    }

    /**
     * Runs the look once and sends the result to whichever outputs are attached. The viewfinder
     * shows camera frames only. The encoder gets everything the sink accepts, and imports always
     * call [RecordFrameSink.onFrameWritten] so the importer can pace itself.
     */
    private fun produceFrame(input: InputTexture, timestampNs: Long, fromImport: Boolean) {
        val core = egl ?: return
        val vf = if (fromImport) null else viewfinder
        val rec = recordEgl
        val sink = recordSink
        val pts: Long? = if (rec != null && sink != null) sink.onCameraFrame(timestampNs) else null
        if (pts == null && vf == null) {
            if (fromImport) sink?.onFrameWritten()
            return
        }

        val out = runLook(input, if (fromImport) importSettings ?: settings else settings)

        if (vf != null) {
            core.makeCurrent(vf)
            presentTo(out, viewfinderWidth, viewfinderHeight)
            if (probeNow) probe("window", viewfinderWidth, viewfinderHeight, defaultFramebuffer = true)
            if (!core.swapBuffers(vf)) DiagLog.w(TAG, "viewfinder swap failed")
        }
        if (rec != null && pts != null) {
            core.makeCurrent(rec)
            presentTo(out, core.surfaceWidth(rec), core.surfaceHeight(rec))
            core.setPresentationTimeNanos(rec, pts)
            core.swapBuffers(rec)
        }
        if (fromImport || (rec != null && pts != null)) sink?.onFrameWritten()
    }

    /**
     * A decoder-backed input for movie import. [surface] is handed to a MediaCodec decoder.
     * Each rendered frame triggers the importer's callback through [RecordFrameSink].
     */
    class FrameSource internal constructor(
        internal val texture: Int,
        internal val surfaceTexture: SurfaceTexture,
    ) {
        val surface: Surface = Surface(surfaceTexture)

        @Volatile
        internal var width = 0

        @Volatile
        internal var height = 0

        /** Sets the decoded frame size. Call before the decoder starts. */
        fun setSize(width: Int, height: Int) {
            this.width = width
            this.height = height
            surfaceTexture.setDefaultBufferSize(width, height)
        }
    }

    /** Creates a decoder input. Must be released with [releaseSource]. */
    fun createSource(): FrameSource = gl.runSync {
        val texture = GlUtil.createOesTexture()
        val st = SurfaceTexture(texture)
        val source = FrameSource(texture, st)
        st.setOnFrameAvailableListener({ onSourceFrame(source) }, gl.handler)
        source
    }

    fun releaseSource(source: FrameSource) = gl.runSync {
        source.surfaceTexture.setOnFrameAvailableListener(null)
        source.surface.release()
        source.surfaceTexture.release()
        GLES30.glDeleteTextures(1, intArrayOf(source.texture), 0)
    }

    /** Camera buffer size as set by [provideCameraSurface]. */
    @Volatile
    private var cameraWidth = 1280

    @Volatile
    private var cameraHeight = 960

    /**
     * Clockwise turn, in degrees, still needed after the SurfaceTexture transform. The camera's
     * own transform only makes the frame upright in the device's natural orientation (portrait
     * on phones); the activity is landscape, so the rest of the turn happens here.
     */
    @Volatile
    private var cameraRotation = 0

    /**
     * Turns [m] (output uv → texture uv) so the sampled picture is rotated clockwise by
     * [degrees] around the frame centre: m = m · R, with R mapping output uv to source uv.
     */
    private fun applyRotation(m: FloatArray, degrees: Int) {
        // R as a column-major 4x4 acting on (u, v, 0, 1).
        val r = when (degrees) {
            90 -> floatArrayOf(0f, 1f, 0f, 0f, -1f, 0f, 0f, 0f, 0f, 0f, 1f, 0f, 1f, 0f, 0f, 1f)
            180 -> floatArrayOf(-1f, 0f, 0f, 0f, 0f, -1f, 0f, 0f, 0f, 0f, 1f, 0f, 1f, 1f, 0f, 1f)
            270 -> floatArrayOf(0f, -1f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 1f, 0f, 1f)
            else -> return
        }
        val out = FloatArray(16)
        android.opengl.Matrix.multiplyMM(out, 0, m, 0, r, 0)
        out.copyInto(m)
    }

    private class InputTexture(
        val target: Int,
        val texture: Int,
        val matrix: FloatArray,
        val width: Int,
        val height: Int,
    )

    /** GL thread. Runs passes 1–3 and returns the final target. */
    private fun runLook(input: InputTexture, s: RenderSettings): RenderTarget {
        val outW = s.outWidth
        val outH = s.outHeight
        ensureTargets(outW, outH, s.loRes)
        val stageTarget = checkNotNull(stage)

        if (probeNow && input.target == GLES11Ext.GL_TEXTURE_EXTERNAL_OES) {
            // Diagnostic: the raw camera texture, no crop or downscale.
            val raw = checkNotNull(scratch)
            raw.bind()
            rawOes.use()
            GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
            GLES30.glBindTexture(input.target, input.texture)
            rawOes.setInt("uTex", 0)
            rawOes.setMat4("uTexMatrix", input.matrix)
            rawOes.setVec4("uRect", 0f, 0f, 1f, 1f)
            Quad.draw()
            probe("raw", raw.width, raw.height)
        }

        // 1. resample into the stage
        stageTarget.bind()
        val program = if (input.target == GLES11Ext.GL_TEXTURE_EXTERNAL_OES) resampleOes else resample2d
        program.use()
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(input.target, input.texture)
        program.setInt("uTex", 0)
        program.setMat4("uTexMatrix", input.matrix)
        // Every program shares Shaders.VERTEX; without a full-frame uRect the quad collapses
        // to a point and the pass draws nothing (black output).
        program.setVec4("uRect", 0f, 0f, 1f, 1f)
        val crop = cropWindow(input.width, input.height, outW.toFloat() / outH, s.zoom)
        program.setVec4("uCrop", crop[0], crop[1], crop[2], crop[3])
        // One output pixel spans crop[2]/stageW of the source; uTap is a quarter of that, the
        // spacing of the shader's 4x4 tap grid.
        program.setVec2("uTap", 0.25f * crop[2] / stageTarget.width, 0.25f * crop[3] / stageTarget.height)
        Quad.draw()
        if (probeNow) probe("stage", stageTarget.width, stageTarget.height)

        // 1b. stray light: light map, scratch flares and CCD smear (only when the look uses them)
        val strayLight = s.look[Look.STREAK] > 0f || s.look[Look.CCD_SMEAR] > 0f
        if (strayLight) renderStrayLight(stageTarget, outW.toFloat() / outH, s.look[Look.STREAK_LENGTH])

        // 2. look from stage into whichever of ping/pong is not last frame's output
        val prev = lastFinal?.takeIf { it.width == outW && it.height == outH }
        val lookTarget = if (prev === ping) checkNotNull(pong) else checkNotNull(ping)
        lookTarget.bind()
        lastLookFbo = lookTarget.framebuffer
        look.use()
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, stageTarget.texture)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE1)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, (prev ?: stageTarget).texture)
        // Unused samplers still need a valid texture; the stage stands in.
        val stray = listOf(flareA, flareB, column).map { if (strayLight) checkNotNull(it).texture else stageTarget.texture }
        for ((i, tex) in stray.withIndex()) {
            GLES30.glActiveTexture(GLES30.GL_TEXTURE2 + i)
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, tex)
        }
        look.setInt("uSrc", 0)
        look.setInt("uPrev", 1)
        look.setInt("uFlareA", 2)
        look.setInt("uFlareB", 3)
        look.setInt("uColumn", 4)
        look.setFloat("uEnergyScale", energyScale)
        look.setVec4("uRect", 0f, 0f, 1f, 1f)
        look.setVec2("uSrcTexel", 1f / stageTarget.width, 1f / stageTarget.height)
        // Noise grain is one sensor pixel: at least a 480-line pixel, and at least one stage texel.
        look.setFloat("uNoiseScale", max(max(outH / 480f, 1f), outH.toFloat() / stageTarget.height))
        look.setFloat("uFrame", (frame++ % 100_000).toFloat())
        look.setFloat("uPrevMix", if (s.video && prev != null) s.look[Look.MOTION_SOFT] else 0f)
        applyLookUniforms(look, s.look)
        Quad.draw()
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        if (probeNow) probe("look", outW, outH)

        var result = lookTarget

        // 3. compression blocks (video only)
        if (s.video && s.look[Look.BLOCKINESS] > 0f) {
            val blockTarget = if (lookTarget === ping) checkNotNull(pong) else checkNotNull(ping)
            blockTarget.bind()
            blocks.use()
            GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, lookTarget.texture)
            blocks.setInt("uSrc", 0)
            blocks.setVec4("uRect", 0f, 0f, 1f, 1f)
            blocks.setVec2("uOutSize", outW.toFloat(), outH.toFloat())
            blocks.setFloat("uBlockiness", s.look[Look.BLOCKINESS])
            blocks.setFloat("uFrame", frame.toFloat())
            Quad.draw()
            result = blockTarget
        }

        // Motion history is the un-stamped frame.
        lastFinal = result

        // 4. date stamp: copy into scratch and composite the stamp on top
        val stamp = s.stamp ?: return result
        val out = checkNotNull(scratch)
        out.bind()
        presentProgram.use()
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, result.texture)
        presentProgram.setInt("uTex", 0)
        presentProgram.setVec4("uRect", 0f, 0f, 1f, 1f)
        Quad.draw()
        drawStamp(stamp, out, s.stampScale)
        return out
    }

    /** Alpha-composites the stamp bitmap bottom-right, sized from the target's height. */
    private fun drawStamp(stamp: Bitmap, target: RenderTarget, scale: Float) {
        val tex = uploadStamp(stamp)
        val stampHeightPx = target.height * 0.055f * scale
        val stampWidthPx = stampHeightPx * stamp.width / stamp.height.toFloat()
        val marginPx = target.height * 0.035f
        // Clip space spans 2 units per axis. A W-pixel-wide quad is W/targetW of the width,
        // so its half-extent in clip units is W/targetW. uRect's scale is that half-extent.
        val halfW = stampWidthPx / target.width
        val halfH = stampHeightPx / target.height
        val cx = 1f - 2f * marginPx / target.width - halfW
        val cy = -1f + 2f * marginPx / target.height + halfH

        GLES30.glEnable(GLES30.GL_BLEND)
        GLES30.glBlendFunc(GLES30.GL_ONE, GLES30.GL_ONE_MINUS_SRC_ALPHA) // premultiplied alpha
        presentProgram.use()
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, tex)
        presentProgram.setInt("uTex", 0)
        presentProgram.setVec4("uRect", cx, cy, halfW, halfH)
        Quad.draw()
        GLES30.glDisable(GLES30.GL_BLEND)
    }

    private fun uploadStamp(stamp: Bitmap): Int {
        if (stamp === stampSource && stampTexture != 0) return stampTexture
        if (stampTexture != 0) GLES30.glDeleteTextures(1, intArrayOf(stampTexture), 0)
        stampTexture = GlUtil.createTexture2D(stamp.width, stamp.height)
        android.opengl.GLUtils.texSubImage2D(GLES30.GL_TEXTURE_2D, 0, 0, 0, stamp)
        stampSource = stamp
        return stampTexture
    }

    /**
     * Runs a still photo through the same pipeline and reads the result back as a bitmap
     * (upright, ARGB). Blocks the caller until the GPU is done. Not for use on the GL thread.
     */
    fun renderStill(source: Bitmap, settings: RenderSettings): Bitmap = gl.runSync {
        val core = checkNotNull(egl) { "start() was not called" }
        core.makeCurrentPbuffer()
        val tex = GlUtil.createTexture2D(source.width, source.height)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, tex)
        android.opengl.GLUtils.texImage2D(GLES30.GL_TEXTURE_2D, 0, source, 0)
        val input = InputTexture(GLES30.GL_TEXTURE_2D, tex, flipMatrix, source.width, source.height)
        try {
            val result = runLook(input, settings.copy(video = false))
            result.bind()
            val w = result.width
            val h = result.height
            val pixels = ByteBuffer.allocateDirect(w * h * 4).order(ByteOrder.nativeOrder())
            GLES30.glReadPixels(0, 0, w, h, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, pixels)
            GlUtil.checkGl("glReadPixels")
            GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
            // GL rows start at the bottom; flip while copying into the bitmap.
            val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            pixels.rewind()
            bitmap.copyPixelsFromBuffer(pixels)
            val flipped = Bitmap.createBitmap(
                bitmap, 0, 0, w, h,
                android.graphics.Matrix().apply { postScale(1f, -1f, w / 2f, h / 2f) },
                false,
            )
            bitmap.recycle()
            flipped
        } finally {
            GLES30.glDeleteTextures(1, intArrayOf(tex), 0)
        }
    }

    /** GL thread. Draws [target] letterboxed into the viewfinder's current surface. */
    /** Logs the average colour of a 4x4 patch at the centre of the bound framebuffer. */
    private fun probe(label: String, width: Int, height: Int, defaultFramebuffer: Boolean = false) {
        if (!defaultFramebuffer) GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, currentFbo(label))
        val px = ByteBuffer.allocateDirect(4 * 4 * 4).order(ByteOrder.nativeOrder())
        GLES30.glReadPixels(width / 2 - 2, height / 2 - 2, 4, 4, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, px)
        var r = 0
        var g = 0
        var b = 0
        for (i in 0 until 16) {
            r += px.get(i * 4).toInt() and 255
            g += px.get(i * 4 + 1).toInt() and 255
            b += px.get(i * 4 + 2).toInt() and 255
        }
        DiagLog.d(TAG, "probe $label ${width}x$height avg rgb=${r / 16},${g / 16},${b / 16} err=0x${Integer.toHexString(GLES30.glGetError())}")
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
    }

    private fun currentFbo(label: String): Int = when (label) {
        "stage" -> stage?.framebuffer ?: 0
        "look" -> lastLookFbo
        else -> 0
    }

    private fun presentTo(target: RenderTarget, width: Int, height: Int) {
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
        GLES30.glViewport(0, 0, width, height)
        GLES30.glClearColor(0f, 0f, 0f, 1f)
        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT)
        presentProgram.use()
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, target.texture)
        presentProgram.setInt("uTex", 0)
        val rect = fitRect(width, height, target.width.toFloat() / target.height)
        presentProgram.setVec4("uRect", rect[0], rect[1], rect[2], rect[3])
        Quad.draw()
    }

    /**
     * GL thread. Builds the stray-light textures from the stage: the light-energy map, a flare
     * along each of the two scratch directions, and the per-column CCD smear.
     */
    private fun renderStrayLight(stageTarget: RenderTarget, aspect: Float, length: Float) {
        val lw = max(16, stageTarget.width / 2)
        val lh = max(16, stageTarget.height / 2)
        if (lights?.width != lw || lights?.height != lh) {
            deleteLightTargets()
            if (halfFloatLights == null) {
                halfFloatLights = try {
                    RenderTarget(16, 16, halfFloat = true).delete()
                    true
                } catch (e: IllegalStateException) {
                    DiagLog.w(TAG, "No half-float render targets, light energy uses 8 bits", e)
                    false
                }
            }
            val hf = halfFloatLights == true
            lights = RenderTarget(lw, lh, halfFloat = hf)
            flareTmp = RenderTarget(lw, lh, halfFloat = hf)
            flareA = RenderTarget(lw, lh, halfFloat = hf)
            flareB = RenderTarget(lw, lh, halfFloat = hf)
            column = RenderTarget(lw, 1, halfFloat = hf)
        }
        val lt = checkNotNull(lights)

        lt.bind()
        lightsProgram.use()
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, stageTarget.texture)
        lightsProgram.setInt("uSrc", 0)
        lightsProgram.setVec4("uRect", 0f, 0f, 1f, 1f)
        // One light texel covers 2 stage texels; the 4x4 grid spans it.
        lightsProgram.setVec2("uSpan", 0.5f / stageTarget.width, 0.5f / stageTarget.height)
        lightsProgram.setFloat("uEnergyScale", energyScale)
        Quad.draw()

        // Two scratch directions a few degrees either side of horizontal.
        flare(lt, checkNotNull(flareA), -FLARE_ANGLE, aspect, length)
        flare(lt, checkNotNull(flareB), FLARE_ANGLE, aspect, length)

        checkNotNull(column).bind()
        columnProgram.use()
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, lt.texture)
        columnProgram.setInt("uSrc", 0)
        columnProgram.setVec4("uRect", 0f, 0f, 1f, 1f)
        Quad.draw()
    }

    /** Four FLARE passes (lights → tmp → out → tmp → out), each reaching four times further. */
    private fun flare(lights: RenderTarget, out: RenderTarget, angle: Float, aspect: Float, length: Float) {
        val tmp = checkNotNull(flareTmp)
        // A full streak is FLARE_STEPS base steps long; uv x is scaled so the angle is true on screen.
        val bx = kotlin.math.cos(angle) * length / aspect / FLARE_STEPS
        val by = kotlin.math.sin(angle) * length / FLARE_STEPS
        flareProgram.use()
        flareProgram.setInt("uSrc", 0)
        flareProgram.setVec4("uRect", 0f, 0f, 1f, 1f)
        flareProgram.setVec3("uAtten", 0.9876f, 0.9864f, 0.9852f)
        var src = lights
        var power = 1f
        for (pass in 0 until 4) {
            val dst = if (pass % 2 == 0) tmp else out
            dst.bind()
            GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, src.texture)
            flareProgram.setVec2("uStep", bx * power, by * power)
            flareProgram.setFloat("uPower", power)
            Quad.draw()
            src = dst
            power *= 4f
        }
    }

    private fun deleteLightTargets() {
        lights?.delete(); flareTmp?.delete(); flareA?.delete(); flareB?.delete(); column?.delete()
        lights = null; flareTmp = null; flareA = null; flareB = null; column = null
    }

    private fun ensureTargets(outW: Int, outH: Int, loRes: Float) {
        val stageW = max(16, (outW * loRes).roundToInt())
        val stageH = max(16, (outH * loRes).roundToInt())
        if (ping?.width != outW || ping?.height != outH) {
            ping?.delete(); pong?.delete(); scratch?.delete()
            ping = RenderTarget(outW, outH)
            pong = RenderTarget(outW, outH)
            scratch = RenderTarget(outW, outH)
            lastFinal = null
        }
        if (stage?.width != stageW || stage?.height != stageH) {
            stage?.delete()
            stage = RenderTarget(stageW, stageH)
        }
    }

    private fun applyLookUniforms(program: GlProgram, params: LookParams) {
        for (p in Look.entries) {
            program.setFloat(UNIFORM_NAMES[p.index], params[p])
        }
    }

    companion object {
        private const val TAG = "LookRenderer"

        /** Half-angle between the two scratch flares, in radians (about 7.5 degrees). */
        private const val FLARE_ANGLE = 0.13f

        /** Reach of four FLARE passes in base steps: 3 * (1 + 4 + 16 + 64). */
        private const val FLARE_STEPS = 255f

        /** "exposureEv" → "uExposureEv", matching the uniform names in Shaders.LOOK. */
        private val UNIFORM_NAMES: Array<String> = Array(Look.count) { i ->
            "u" + Look.entries[i].key.replaceFirstChar { it.uppercaseChar() }
        }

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

        /**
         * Source window (in source uv) that fills an outAspect frame, centred, at the given
         * digital zoom. Returns (originX, originY, sizeX, sizeY).
         */
        fun cropWindow(srcW: Int, srcH: Int, outAspect: Float, zoom: Int): FloatArray {
            val srcAspect = srcW.toFloat() / srcH.toFloat()
            var cw: Float
            var ch: Float
            if (srcAspect > outAspect) {
                ch = 1f; cw = outAspect / srcAspect
            } else {
                cw = 1f; ch = srcAspect / outAspect
            }
            cw /= zoom
            ch /= zoom
            return floatArrayOf(0.5f - cw / 2f, 0.5f - ch / 2f, cw, ch)
        }
    }
}

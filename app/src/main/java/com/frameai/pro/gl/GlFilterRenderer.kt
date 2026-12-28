package com.frameai.pro.gl

import android.content.Context
import android.graphics.SurfaceTexture
import android.opengl.GLES11Ext
import android.opengl.GLES30
import android.opengl.GLSurfaceView
import android.opengl.Matrix
import android.os.SystemClock
import com.frameai.pro.R
import com.frameai.pro.core.model.FilmLook
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.util.concurrent.atomic.AtomicBoolean
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10

/**
 * High-performance OpenGL ES 3.0 camera preview renderer with real hardware-interpolated
 * 3D LUT film emulation, halation bloom, grain, vignette, hold-to-compare, and focus peaking.
 */
class GlFilterRenderer(
    private val context: Context,
    private val onSurfaceTextureReady: (SurfaceTexture) -> Unit,
    private val onFrameRendered: () -> Unit
) : GLSurfaceView.Renderer {

    private var program = 0
    private var oesTexId = 0
    private var lutTexId = 0
    private var lutSize = 17f
    private var surfaceTexture: SurfaceTexture? = null

    private val frameAvailable = AtomicBoolean(false)
    private val texMatrix = FloatArray(16)
    private val vertexMatrix = FloatArray(16)

    private var viewWidth = 1
    private var viewHeight = 1
    private var streamWidth = 1080
    private var streamHeight = 1440

    private val startTimeMs = SystemClock.elapsedRealtime()

    // Shader uniform locations
    private var uTexMatrixLoc = -1
    private var uVertexMatrixLoc = -1
    private var uCameraTexLoc = -1
    private var uLutTexLoc = -1
    private var uLutSizeLoc = -1
    private var uFilterIntensityLoc = -1
    private var uHasLutLoc = -1
    private var uGrainAmountLoc = -1
    private var uVignetteAmountLoc = -1
    private var uHalationAmountLoc = -1
    private var uCompareModeLoc = -1
    private var uFocusPeakingLoc = -1
    private var uExposureEvLoc = -1
    private var uTimeLoc = -1
    private var uTexelSizeLoc = -1

    // Volatile render state updated cleanly from Compose/ViewModel thread
    @Volatile
    private var activeLook: FilmLook = FilmLookCatalog.allLooks.first()

    @Volatile
    private var pendingLutUpload: Lut3D? = null

    @Volatile
    private var filterIntensity: Float = 0.85f

    @Volatile
    private var compareMode: Boolean = false

    @Volatile
    private var focusPeakingEnabled: Boolean = false

    @Volatile
    private var exposureEvTrim: Float = 0f

    private val quadVertices = floatArrayOf(
        // X,    Y,    U,    V
        -1f, -1f, 0f, 0f,
         1f, -1f, 1f, 0f,
        -1f,  1f, 0f, 1f,
         1f,  1f, 1f, 1f
    )

    private val vertexBuffer: FloatBuffer = ByteBuffer
        .allocateDirect(quadVertices.size * 4)
        .order(ByteOrder.nativeOrder())
        .asFloatBuffer()
        .put(quadVertices)
        .apply { position(0) }

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        GLES30.glClearColor(0.02f, 0.02f, 0.03f, 1f)
        val vs = GlShaderUtils.readRawText(context, R.raw.camera_vertex)
        val fs = GlShaderUtils.readRawText(context, R.raw.camera_fragment)
        program = GlShaderUtils.buildProgram(vs, fs)

        uTexMatrixLoc = GLES30.glGetUniformLocation(program, "uTexMatrix")
        uVertexMatrixLoc = GLES30.glGetUniformLocation(program, "uVertexMatrix")
        uCameraTexLoc = GLES30.glGetUniformLocation(program, "uCameraTex")
        uLutTexLoc = GLES30.glGetUniformLocation(program, "uLutTex")
        uLutSizeLoc = GLES30.glGetUniformLocation(program, "uLutSize")
        uFilterIntensityLoc = GLES30.glGetUniformLocation(program, "uFilterIntensity")
        uHasLutLoc = GLES30.glGetUniformLocation(program, "uHasLut")
        uGrainAmountLoc = GLES30.glGetUniformLocation(program, "uGrainAmount")
        uVignetteAmountLoc = GLES30.glGetUniformLocation(program, "uVignetteAmount")
        uHalationAmountLoc = GLES30.glGetUniformLocation(program, "uHalationAmount")
        uCompareModeLoc = GLES30.glGetUniformLocation(program, "uCompareMode")
        uFocusPeakingLoc = GLES30.glGetUniformLocation(program, "uFocusPeaking")
        uExposureEvLoc = GLES30.glGetUniformLocation(program, "uExposureEv")
        uTimeLoc = GLES30.glGetUniformLocation(program, "uTime")
        uTexelSizeLoc = GLES30.glGetUniformLocation(program, "uTexelSize")

        oesTexId = GlShaderUtils.createExternalOesTexture()

        // Initialize a tiny identity 3D LUT so sampler3D is always bound safely
        val identity = Lut3D(
            2,
            floatArrayOf(
                0f, 0f, 0f,  1f, 0f, 0f,
                0f, 1f, 0f,  1f, 1f, 0f,
                0f, 0f, 1f,  1f, 0f, 1f,
                0f, 1f, 1f,  1f, 1f, 1f
            )
        )
        lutTexId = GlShaderUtils.createOrUpdate3DLutTexture(0, identity)
        lutSize = 2f

        Matrix.setIdentityM(texMatrix, 0)
        Matrix.setIdentityM(vertexMatrix, 0)

        val st = SurfaceTexture(oesTexId).apply {
            setOnFrameAvailableListener {
                frameAvailable.set(true)
                onFrameRendered()
            }
        }
        surfaceTexture = st
        onSurfaceTextureReady(st)
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
        viewWidth = width.coerceAtLeast(1)
        viewHeight = height.coerceAtLeast(1)
        GLES30.glViewport(0, 0, viewWidth, viewHeight)
        updateVertexCropMatrix()
    }

    override fun onDrawFrame(gl: GL10?) {
        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT)
        val st = surfaceTexture ?: return

        if (frameAvailable.compareAndSet(true, false)) {
            runCatching {
                st.updateTexImage()
                st.getTransformMatrix(texMatrix)
            }
        }

        // Upload newly selected 3D LUT texture seamlessly on the GL thread
        pendingLutUpload?.let { newLut ->
            pendingLutUpload = null
            lutTexId = GlShaderUtils.createOrUpdate3DLutTexture(lutTexId, newLut)
            lutSize = newLut.size.toFloat()
        }

        val look = activeLook
        val hasLut = !look.isBypass && lutTexId != 0
        val elapsedSec = (SystemClock.elapsedRealtime() - startTimeMs) / 1000f

        GLES30.glUseProgram(program)

        // Vertex attributes
        vertexBuffer.position(0)
        GLES30.glEnableVertexAttribArray(0)
        GLES30.glVertexAttribPointer(0, 2, GLES30.GL_FLOAT, false, 16, vertexBuffer)
        vertexBuffer.position(2)
        GLES30.glEnableVertexAttribArray(1)
        GLES30.glVertexAttribPointer(1, 2, GLES30.GL_FLOAT, false, 16, vertexBuffer)

        // Matrices
        GLES30.glUniformMatrix4fv(uTexMatrixLoc, 1, false, texMatrix, 0)
        GLES30.glUniformMatrix4fv(uVertexMatrixLoc, 1, false, vertexMatrix, 0)

        // External OES camera texture on unit 0
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, oesTexId)
        GLES30.glUniform1i(uCameraTexLoc, 0)

        // 3D LUT texture on unit 1
        GLES30.glActiveTexture(GLES30.GL_TEXTURE1)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_3D, lutTexId)
        GLES30.glUniform1i(uLutTexLoc, 1)

        // Shader parameters
        GLES30.glUniform1f(uLutSizeLoc, lutSize)
        GLES30.glUniform1f(uFilterIntensityLoc, filterIntensity.coerceIn(0f, 1f))
        GLES30.glUniform1f(uHasLutLoc, if (hasLut) 1f else 0f)
        GLES30.glUniform1f(uGrainAmountLoc, look.grainAmount)
        GLES30.glUniform1f(uVignetteAmountLoc, look.vignetteAmount)
        GLES30.glUniform1f(uHalationAmountLoc, look.halationAmount)
        GLES30.glUniform1f(uCompareModeLoc, if (compareMode) 1f else 0f)
        GLES30.glUniform1f(uFocusPeakingLoc, if (focusPeakingEnabled) 1f else 0f)
        GLES30.glUniform1f(uExposureEvLoc, exposureEvTrim)
        GLES30.glUniform1f(uTimeLoc, elapsedSec)
        GLES30.glUniform2f(uTexelSizeLoc, 1f / streamWidth.coerceAtLeast(1), 1f / streamHeight.coerceAtLeast(1))

        GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4)

        GLES30.glDisableVertexAttribArray(0)
        GLES30.glDisableVertexAttribArray(1)
    }

    fun setStreamResolution(width: Int, height: Int) {
        // Store upright portrait proportions
        streamWidth = minOf(width, height).coerceAtLeast(1)
        streamHeight = maxOf(width, height).coerceAtLeast(1)
        updateVertexCropMatrix()
    }

    fun setFilmLook(look: FilmLook, lut: Lut3D?) {
        activeLook = look
        if (lut != null) {
            pendingLutUpload = lut
        }
    }

    fun setFilterIntensity(intensity: Float) {
        filterIntensity = intensity.coerceIn(0f, 1f)
    }

    fun setCompareMode(enabled: Boolean) {
        compareMode = enabled
    }

    fun setFocusPeaking(enabled: Boolean) {
        focusPeakingEnabled = enabled
    }

    fun setExposureEvTrim(ev: Float) {
        exposureEvTrim = ev
    }

    /**
     * Center-crops the camera stream inside the view without stretching or distortion.
     */
    private fun updateVertexCropMatrix() {
        Matrix.setIdentityM(vertexMatrix, 0)
        val viewAspect = viewWidth.toFloat() / viewHeight.toFloat()
        val streamAspect = streamWidth.toFloat() / streamHeight.toFloat()
        if (streamAspect > viewAspect) {
            val scaleX = streamAspect / viewAspect
            Matrix.scaleM(vertexMatrix, 0, scaleX, 1f, 1f)
        } else {
            val scaleY = viewAspect / streamAspect
            Matrix.scaleM(vertexMatrix, 0, 1f, scaleY, 1f)
        }
    }

    fun release() {
        runCatching { surfaceTexture?.release() }
        surfaceTexture = null
    }
}

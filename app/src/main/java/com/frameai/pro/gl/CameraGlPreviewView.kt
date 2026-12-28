package com.frameai.pro.gl

import android.content.Context
import android.graphics.SurfaceTexture
import android.opengl.GLSurfaceView
import android.view.Surface
import androidx.camera.core.Preview
import androidx.camera.core.SurfaceRequest
import java.util.concurrent.Executors

/**
 * GLSurfaceView configured for OpenGL ES 3.0 that acts directly as a CameraX
 * [Preview.SurfaceProvider] for zero-copy GPU film look previewing at up to 60 fps.
 */
class CameraGlPreviewView(context: Context) : GLSurfaceView(context) {

    private val glExecutor = Executors.newSingleThreadExecutor()
    private var pendingSurfaceRequest: SurfaceRequest? = null
    private var activeSurfaceTexture: SurfaceTexture? = null
    private var activeSurface: Surface? = null

    val renderer: GlFilterRenderer

    val surfaceProvider: Preview.SurfaceProvider = Preview.SurfaceProvider { request ->
        pendingSurfaceRequest = request
        val st = activeSurfaceTexture
        if (st != null) {
            provideToRequest(request, st)
        }
        requestRender()
    }

    init {
        setEGLContextClientVersion(3)
        preserveEGLContextOnPause = true
        renderer = GlFilterRenderer(
            context = context,
            onSurfaceTextureReady = { st ->
                activeSurfaceTexture = st
                pendingSurfaceRequest?.let { req -> provideToRequest(req, st) }
            },
            onFrameRendered = {
                requestRender()
            }
        )
        setRenderer(renderer)
        renderMode = RENDERMODE_WHEN_DIRTY
    }

    private fun provideToRequest(request: SurfaceRequest, st: SurfaceTexture) {
        val resolution = request.resolution
        st.setDefaultBufferSize(resolution.width, resolution.height)
        renderer.setStreamResolution(resolution.width, resolution.height)

        activeSurface?.release()
        val surface = Surface(st)
        activeSurface = surface

        request.provideSurface(surface, glExecutor) {
            runCatching { surface.release() }
            if (activeSurface === surface) activeSurface = null
        }
        pendingSurfaceRequest = null
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        runCatching { activeSurface?.release() }
        renderer.release()
        glExecutor.shutdownNow()
    }
}

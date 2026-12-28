package com.frameai.pro.camera

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.ImageFormat
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CameraMetadata
import android.hardware.camera2.CaptureFailure
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.DngCreator
import android.hardware.camera2.TotalCaptureResult
import android.media.ImageReader
import android.net.Uri
import android.os.Handler
import android.os.HandlerThread
import com.frameai.pro.core.model.ManualControlsState
import com.frameai.pro.core.utils.StorageRepository
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeout
import java.io.IOException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * True Camera2 DNG RAW capture helper using [DngCreator] + [ImageFormat.RAW_SENSOR].
 * Invoked cleanly after temporarily releasing the CameraX session when RAW mode is enabled.
 */
class RawCaptureHelper(
    private val context: Context,
    private val storageRepository: StorageRepository
) {
    private val cameraManager = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager

    fun supportsRaw(cameraId: String): Boolean {
        val ch = runCatching { cameraManager.getCameraCharacteristics(cameraId) }.getOrNull() ?: return false
        val caps = ch.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES) ?: IntArray(0)
        if (!caps.contains(CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_RAW)) return false
        val map = ch.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP) ?: return false
        return map.getOutputSizes(ImageFormat.RAW_SENSOR)?.isNotEmpty() == true
    }

    @SuppressLint("MissingPermission")
    suspend fun captureDng(
        cameraId: String,
        manualControls: ManualControlsState,
        orientationDegrees: Int
    ): Uri = withTimeout(12_000L) {
        val characteristics = cameraManager.getCameraCharacteristics(cameraId)
        val map = characteristics.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
            ?: throw IOException("No stream map for camera $cameraId")
        val rawSize = map.getOutputSizes(ImageFormat.RAW_SENSOR)
            ?.maxByOrNull { it.width.toLong() * it.height.toLong() }
            ?: throw IOException("RAW_SENSOR output unavailable")

        val thread = HandlerThread("FrameAI-RAW").apply { start() }
        val handler = Handler(thread.looper)
        val reader = ImageReader.newInstance(rawSize.width, rawSize.height, ImageFormat.RAW_SENSOR, 2)
        var cameraDevice: CameraDevice? = null

        try {
            cameraDevice = openCamera(cameraId, handler)
            val session = createSession(cameraDevice, listOf(reader.surface), handler)

            val requestBuilder = cameraDevice.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE).apply {
                addTarget(reader.surface)
                set(CaptureRequest.STATISTICS_LENS_SHADING_MAP_MODE, CaptureRequest.STATISTICS_LENS_SHADING_MAP_MODE_ON)
                set(CaptureRequest.CONTROL_MODE, CaptureRequest.CONTROL_MODE_AUTO)
                set(CaptureRequest.JPEG_ORIENTATION, orientationDegrees)

                if (!manualControls.autoIso || !manualControls.autoShutter) {
                    set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_OFF)
                    set(CaptureRequest.SENSOR_SENSITIVITY, manualControls.iso)
                    set(CaptureRequest.SENSOR_EXPOSURE_TIME, manualControls.shutterSpeedNs)
                } else {
                    set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON)
                    set(CaptureRequest.CONTROL_AE_EXPOSURE_COMPENSATION, manualControls.evIndex)
                }

                if (!manualControls.autoFocus) {
                    set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_OFF)
                    val minFocus = characteristics.get(CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE) ?: 0f
                    set(CaptureRequest.LENS_FOCUS_DISTANCE, manualControls.focusDistanceNormalized * minFocus)
                } else {
                    set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE)
                }
            }

            val (result, image) = suspendCancellableCoroutine<Pair<TotalCaptureResult, android.media.Image>> { cont ->
                var capturedResult: TotalCaptureResult? = null
                var capturedImage: android.media.Image? = null

                fun tryComplete() {
                    val r = capturedResult
                    val img = capturedImage
                    if (r != null && img != null && cont.isActive) {
                        cont.resume(r to img)
                    }
                }

                reader.setOnImageAvailableListener({ rdr ->
                    val img = rdr.acquireNextImage()
                    if (img != null) {
                        capturedImage = img
                        tryComplete()
                    }
                }, handler)

                session.capture(
                    requestBuilder.build(),
                    object : CameraCaptureSession.CaptureCallback() {
                        override fun onCaptureCompleted(
                            session: CameraCaptureSession,
                            request: CaptureRequest,
                            res: TotalCaptureResult
                        ) {
                            capturedResult = res
                            tryComplete()
                        }

                        override fun onCaptureFailed(
                            session: CameraCaptureSession,
                            request: CaptureRequest,
                            failure: CaptureFailure
                        ) {
                            if (cont.isActive) {
                                cont.resumeWithException(IOException("RAW capture failed: ${failure.reason}"))
                            }
                        }
                    },
                    handler
                )
            }

            val (uri, _) = storageRepository.createPendingDngUri()
            try {
                context.contentResolver.openOutputStream(uri)?.use { out ->
                    DngCreator(characteristics, result).use { dng ->
                        dng.setOrientation(exifOrientationFromDegrees(orientationDegrees))
                        dng.writeImage(out, image)
                    }
                } ?: throw IOException("Could not open DNG output stream")
                storageRepository.finalizePendingUri(uri)
                uri
            } catch (t: Throwable) {
                storageRepository.deleteUri(uri)
                throw t
            } finally {
                image.close()
            }
        } finally {
            runCatching { cameraDevice?.close() }
            runCatching { reader.close() }
            thread.quitSafely()
        }
    }

    @SuppressLint("MissingPermission")
    private suspend fun openCamera(cameraId: String, handler: Handler): CameraDevice =
        suspendCancellableCoroutine { cont ->
            cameraManager.openCamera(
                cameraId,
                object : CameraDevice.StateCallback() {
                    override fun onOpened(camera: CameraDevice) {
                        if (cont.isActive) cont.resume(camera) else camera.close()
                    }

                    override fun onDisconnected(camera: CameraDevice) {
                        camera.close()
                        if (cont.isActive) cont.resumeWithException(IOException("Camera disconnected"))
                    }

                    override fun onError(camera: CameraDevice, error: Int) {
                        camera.close()
                        if (cont.isActive) cont.resumeWithException(IOException("Camera open error: $error"))
                    }
                },
                handler
            )
        }

    @Suppress("DEPRECATION")
    private suspend fun createSession(
        camera: CameraDevice,
        surfaces: List<android.view.Surface>,
        handler: Handler
    ): CameraCaptureSession = suspendCancellableCoroutine { cont ->
        camera.createCaptureSession(
            surfaces,
            object : CameraCaptureSession.StateCallback() {
                override fun onConfigured(session: CameraCaptureSession) {
                    if (cont.isActive) cont.resume(session)
                }

                override fun onConfigureFailed(session: CameraCaptureSession) {
                    if (cont.isActive) cont.resumeWithException(IOException("RAW session configure failed"))
                }
            },
            handler
        )
    }

    private fun exifOrientationFromDegrees(deg: Int): Int = when (((deg % 360) + 360) % 360) {
        90 -> android.media.ExifInterface.ORIENTATION_ROTATE_90
        180 -> android.media.ExifInterface.ORIENTATION_ROTATE_180
        270 -> android.media.ExifInterface.ORIENTATION_ROTATE_270
        else -> android.media.ExifInterface.ORIENTATION_NORMAL
    }
}

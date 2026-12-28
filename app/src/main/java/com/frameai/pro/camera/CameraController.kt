package com.frameai.pro.camera

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.params.RggbChannelVector
import android.os.Handler
import android.os.Looper
import android.util.Range
import android.util.Size
import android.view.animation.PathInterpolator
import androidx.camera.camera2.interop.Camera2CameraControl
import androidx.camera.camera2.interop.Camera2CameraInfo
import androidx.camera.camera2.interop.CaptureRequestOptions
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.SurfaceOrientedMeteringPointFactory
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.extensions.ExtensionMode
import androidx.camera.extensions.ExtensionsManager
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.concurrent.futures.await
import androidx.core.content.ContextCompat
import androidx.exifinterface.media.ExifInterface
import androidx.lifecycle.LifecycleOwner
import com.frameai.pro.core.model.CameraMode
import com.frameai.pro.core.model.DeviceCapabilities
import com.frameai.pro.core.model.FlashOption
import com.frameai.pro.core.model.LensOption
import com.frameai.pro.core.model.ManualControlsState
import com.frameai.pro.core.utils.StorageRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.ByteArrayInputStream
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Production CameraX 1.4+ controller with Camera2 Interop, Extensions (HDR/Night/Bokeh),
 * Ultra HDR 10-bit JPEG detection, Zero Shutter Lag, physical lens switching,
 * smooth animated zooming, and manual Pro overrides.
 */
class CameraController(
    private val context: Context,
    private val lensManager: LensManager
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val analysisExecutor: ExecutorService = Executors.newSingleThreadExecutor()
    private val captureExecutor: ExecutorService = Executors.newSingleThreadExecutor()

    private var cameraProvider: ProcessCameraProvider? = null
    private var extensionsManager: ExtensionsManager? = null
    private var activeCamera: Camera? = null
    private var previewUseCase: Preview? = null
    private var imageCaptureUseCase: ImageCapture? = null
    private var imageAnalysisUseCase: ImageAnalysis? = null
    private var surfaceProvider: Preview.SurfaceProvider? = null

    private var zoomAnimator: ValueAnimator? = null
    private var currentLensId: String? = null
    private var currentCameraId: String = "0"

    var discovered: LensManager.DiscoveredCameras = lensManager.discover()
        private set

    var capabilities: DeviceCapabilities = discovered.capabilities
        private set

    data class CapturedFrameData(
        val bitmap: Bitmap?,
        val rawJpegBytes: ByteArray,
        val isUltraHdr: Boolean,
        val rotationDegrees: Int,
        val exif: StorageRepository.ExifMetadata
    )

    suspend fun initialize() {
        val provider = ProcessCameraProvider.getInstance(context).await()
        cameraProvider = provider
        extensionsManager = runCatching {
            ExtensionsManager.getInstanceAsync(context, provider).await()
        }.getOrNull()

        // Probe CameraX Extensions availability on default back selector
        val ext = extensionsManager
        val backSelector = CameraSelector.DEFAULT_BACK_CAMERA
        capabilities = capabilities.copy(
            supportsHdrExtension = ext?.isExtensionAvailable(backSelector, ExtensionMode.HDR) == true,
            supportsNightExtension = ext?.isExtensionAvailable(backSelector, ExtensionMode.NIGHT) == true,
            supportsBokehExtension = ext?.isExtensionAvailable(backSelector, ExtensionMode.BOKEH) == true
        )
    }

    fun setPreviewSurfaceProvider(provider: Preview.SurfaceProvider) {
        this.surfaceProvider = provider
        previewUseCase?.setSurfaceProvider(provider)
    }

    /**
     * Binds Preview (1080p), ImageAnalysis (640px), and ImageCapture (max res JPEG 100 / Ultra HDR / ZSL)
     * with graceful fallback across CameraX extensions and physical lenses.
     */
    suspend fun bindCamera(
        lifecycleOwner: LifecycleOwner,
        lens: LensOption,
        mode: CameraMode,
        hdrEnabled: Boolean,
        flashOption: FlashOption,
        manualControls: ManualControlsState,
        analyzer: ImageAnalysis.Analyzer?,
        onZoomRangeUpdated: (Float, Float) -> Unit,
        onError: (String) -> Unit
    ) {
        val provider = cameraProvider ?: initialize().let { cameraProvider } ?: run {
            onError("Camera provider unavailable")
            return
        }

        val baseSelector = buildSelectorForLens(lens)
        val desiredExtensionMode = when {
            lens.isFront || lens.useDirectPhysicalCamera -> ExtensionMode.NONE
            mode == CameraMode.NIGHT && capabilities.supportsNightExtension -> ExtensionMode.NIGHT
            mode == CameraMode.PORTRAIT && capabilities.supportsBokehExtension -> ExtensionMode.BOKEH
            hdrEnabled && capabilities.supportsHdrExtension && mode != CameraMode.PRO -> ExtensionMode.HDR
            else -> ExtensionMode.NONE
        }

        val finalSelector = if (
            desiredExtensionMode != ExtensionMode.NONE &&
            extensionsManager?.isExtensionAvailable(baseSelector, desiredExtensionMode) == true
        ) {
            extensionsManager!!.getExtensionEnabledCameraSelector(baseSelector, desiredExtensionMode)
        } else {
            baseSelector
        }

        // 1080p preview target for fluid 60fps OpenGL ES 3.0 shader + LUT rendering
        val previewResSelector = ResolutionSelector.Builder()
            .setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY)
            .setResolutionStrategy(
                ResolutionStrategy(
                    Size(1440, 1080),
                    ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER
                )
            )
            .build()

        // 640px analysis target for zero-lag, cool-running on-device AI Shot Finder
        val analysisResSelector = ResolutionSelector.Builder()
            .setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY)
            .setResolutionStrategy(
                ResolutionStrategy(
                    Size(640, 480),
                    ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER
                )
            )
            .build()

        // Full maximum sensor capture resolution
        val captureResSelector = ResolutionSelector.Builder()
            .setResolutionStrategy(ResolutionStrategy.HIGHEST_AVAILABLE_STRATEGY)
            .build()

        val preview = Preview.Builder()
            .setResolutionSelector(previewResSelector)
            .setTargetFrameRate(Range(30, 60))
            .build()

        surfaceProvider?.let { preview.setSurfaceProvider(it) }

        val zslPreferred = mode != CameraMode.NIGHT && capabilities.supportsZsl && desiredExtensionMode == ExtensionMode.NONE
        val captureBuilder = ImageCapture.Builder()
            .setResolutionSelector(captureResSelector)
            .setJpegQuality(100)
            .setFlashMode(mapFlashMode(flashOption))
            .setCaptureMode(
                if (zslPreferred) ImageCapture.CAPTURE_MODE_ZERO_SHUTTER_LAG
                else ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY
            )

        // Probe Ultra HDR (10-bit gain map JPEG) support safely
        val supportsUltraHdrNow = runCatching {
            val camInfo = provider.availableCameraInfos.firstOrNull {
                runCatching { Camera2CameraInfo.from(it).cameraId == lens.cameraId }.getOrDefault(false)
            } ?: provider.availableCameraInfos.firstOrNull()
            if (camInfo != null) {
                val imgCaps = ImageCapture.getImageCaptureCapabilities(camInfo)
                imgCaps.supportedOutputFormats.contains(ImageCapture.OUTPUT_FORMAT_JPEG_ULTRA_HDR)
            } else false
        }.getOrDefault(false)

        capabilities = capabilities.copy(supportsUltraHdr = supportsUltraHdrNow)

        if (supportsUltraHdrNow && hdrEnabled && mode != CameraMode.PRO) {
            captureBuilder.setOutputFormat(ImageCapture.OUTPUT_FORMAT_JPEG_ULTRA_HDR)
        } else {
            captureBuilder.setOutputFormat(ImageCapture.OUTPUT_FORMAT_JPEG)
        }

        val capture = captureBuilder.build()

        val analysis = if (analyzer != null && !lens.isFront) {
            ImageAnalysis.Builder()
                .setResolutionSelector(analysisResSelector)
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_YUV_420_888)
                .build()
                .apply { setAnalyzer(analysisExecutor, analyzer) }
        } else null

        try {
            provider.unbindAll()
            val useCases = listOfNotNull(preview, capture, analysis).toTypedArray()
            val camera = provider.bindToLifecycle(lifecycleOwner, finalSelector, *useCases)
            activeCamera = camera
            previewUseCase = preview
            imageCaptureUseCase = capture
            imageAnalysisUseCase = analysis
            currentLensId = lens.id
            currentCameraId = runCatching { Camera2CameraInfo.from(camera.cameraInfo).cameraId }
                .getOrDefault(lens.cameraId)

            val zoomState = camera.cameraInfo.zoomState.value
            val minZ = zoomState?.minZoomRatio ?: capabilities.minZoomRatio
            val maxZ = zoomState?.maxZoomRatio ?: capabilities.maxZoomRatio
            onZoomRangeUpdated(minZ, maxZ)

            // Apply initial torch / zoom / manual settings cleanly
            camera.cameraControl.enableTorch(flashOption == FlashOption.TORCH)
            animateZoomTo(lens.targetZoomRatio.coerceIn(minZ, maxZ), durationMs = 280L)
            applyManualControls(manualControls)
        } catch (t: Throwable) {
            // Smart fallback: retry without extension or ZSL if HAL rejected the combo
            try {
                provider.unbindAll()
                val safeCapture = ImageCapture.Builder()
                    .setResolutionSelector(captureResSelector)
                    .setJpegQuality(100)
                    .setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY)
                    .build()
                val safeUseCases = listOfNotNull(preview, safeCapture, analysis).toTypedArray()
                val camera = provider.bindToLifecycle(lifecycleOwner, baseSelector, *safeUseCases)
                activeCamera = camera
                previewUseCase = preview
                imageCaptureUseCase = safeCapture
                imageAnalysisUseCase = analysis
                currentLensId = lens.id
                currentCameraId = lens.cameraId
                camera.cameraControl.enableTorch(flashOption == FlashOption.TORCH)
                applyManualControls(manualControls)
            } catch (fallbackErr: Throwable) {
                onError("Unable to open lens ${lens.label}: ${fallbackErr.localizedMessage ?: "error"}")
            }
        }
    }

    fun unbindAll() {
        zoomAnimator?.cancel()
        runCatching { cameraProvider?.unbindAll() }
        activeCamera = null
    }

    fun setFlashMode(flash: FlashOption) {
        imageCaptureUseCase?.flashMode = mapFlashMode(flash)
        activeCamera?.cameraControl?.enableTorch(flash == FlashOption.TORCH)
    }

    /**
     * Smoothly animates optical/logical zoom ratio with cinematic cubic bezier easing.
     * Used by both lens selector taps and AI Shot Finder auto-framing.
     */
    fun animateZoomTo(
        targetRatio: Float,
        durationMs: Long = 520L,
        onProgress: ((Float) -> Unit)? = null
    ) {
        val cam = activeCamera ?: return
        val zoomState = cam.cameraInfo.zoomState.value ?: return
        val clampedTarget = targetRatio.coerceIn(zoomState.minZoomRatio, zoomState.maxZoomRatio)
        val startRatio = zoomState.zoomRatio

        mainHandler.post {
            zoomAnimator?.cancel()
            if (kotlin.math.abs(clampedTarget - startRatio) < 0.02f) {
                cam.cameraControl.setZoomRatio(clampedTarget)
                onProgress?.invoke(clampedTarget)
                return@post
            }
            zoomAnimator = ValueAnimator.ofFloat(startRatio, clampedTarget).apply {
                duration = durationMs
                interpolator = PathInterpolator(0.22f, 1.0f, 0.36f, 1.0f) // silky iOS-like easeOutQuint
                addUpdateListener { anim ->
                    val ratio = anim.animatedValue as Float
                    cam.cameraControl.setZoomRatio(ratio)
                    onProgress?.invoke(ratio)
                }
                start()
            }
        }
    }

    fun setZoomImmediate(ratio: Float) {
        val cam = activeCamera ?: return
        val zoomState = cam.cameraInfo.zoomState.value ?: return
        mainHandler.post { zoomAnimator?.cancel() }
        cam.cameraControl.setZoomRatio(ratio.coerceIn(zoomState.minZoomRatio, zoomState.maxZoomRatio))
    }

    fun focusAtNormalizedPoint(normX: Float, normY: Float) {
        val cam = activeCamera ?: return
        val factory = SurfaceOrientedMeteringPointFactory(1f, 1f)
        val point = factory.createPoint(normX.coerceIn(0f, 1f), normY.coerceIn(0f, 1f))
        val action = FocusMeteringAction.Builder(point, FocusMeteringAction.FLAG_AF or FocusMeteringAction.FLAG_AE)
            .setAutoCancelDuration(4, TimeUnit.SECONDS)
            .build()
        cam.cameraControl.startFocusAndMetering(action)
    }

    /**
     * Applies ISO, shutter speed, exposure compensation, white balance Kelvin gains,
     * and manual focus distance through Camera2 Interop.
     */
    fun applyManualControls(state: ManualControlsState) {
        val cam = activeCamera ?: return
        cam.cameraControl.setExposureCompensationIndex(
            state.evIndex.coerceIn(capabilities.evRange.lower, capabilities.evRange.upper)
        )

        val cam2Control = Camera2CameraControl.from(cam.cameraControl)
        val options = CaptureRequestOptions.Builder().apply {
            // AE / ISO / Shutter Speed
            if (!state.autoIso || !state.autoShutter) {
                setCaptureRequestOption(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_OFF)
                val safeIso = state.iso.coerceIn(capabilities.isoRange.lower, capabilities.isoRange.upper)
                val safeShutter = state.shutterSpeedNs.coerceIn(
                    capabilities.exposureTimeRangeNs.lower,
                    capabilities.exposureTimeRangeNs.upper
                )
                setCaptureRequestOption(CaptureRequest.SENSOR_SENSITIVITY, safeIso)
                setCaptureRequestOption(CaptureRequest.SENSOR_EXPOSURE_TIME, safeShutter)
            } else {
                setCaptureRequestOption(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON)
            }

            // White Balance Kelvin -> RGGB gains
            if (!state.autoWhiteBalance) {
                val (rGain, bGain) = LensManager.kelvinToRggbGains(state.whiteBalanceKelvin)
                setCaptureRequestOption(CaptureRequest.CONTROL_AWB_MODE, CaptureRequest.CONTROL_AWB_MODE_OFF)
                setCaptureRequestOption(
                    CaptureRequest.COLOR_CORRECTION_MODE,
                    CaptureRequest.COLOR_CORRECTION_MODE_TRANSFORM_MATRIX
                )
                setCaptureRequestOption(
                    CaptureRequest.COLOR_CORRECTION_GAINS,
                    RggbChannelVector(rGain, 1.0f, 1.0f, bGain)
                )
            } else {
                setCaptureRequestOption(CaptureRequest.CONTROL_AWB_MODE, CaptureRequest.CONTROL_AWB_MODE_AUTO)
            }

            // Manual Focus Distance
            if (!state.autoFocus && capabilities.minFocusDistanceDiopters > 0f) {
                setCaptureRequestOption(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_OFF)
                val diopters = (state.focusDistanceNormalized.coerceIn(0f, 1f)) * capabilities.minFocusDistanceDiopters
                setCaptureRequestOption(CaptureRequest.LENS_FOCUS_DISTANCE, diopters)
            } else {
                setCaptureRequestOption(
                    CaptureRequest.CONTROL_AF_MODE,
                    CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE
                )
            }
        }.build()

        runCatching { cam2Control.setCaptureRequestOptions(options) }
    }

    /**
     * Captures a full-resolution photo into memory for our computational photography pipeline.
     */
    suspend fun capturePhotoInMemory(
        filmLookName: String,
        flashFired: Boolean,
        location: android.location.Location?
    ): CapturedFrameData {
        val capture = imageCaptureUseCase ?: error("ImageCapture is not bound")
        val isUltraHdr = capture.outputFormat == ImageCapture.OUTPUT_FORMAT_JPEG_ULTRA_HDR

        val imageProxy = suspendCancellableCoroutine<ImageProxy> { cont ->
            capture.takePicture(
                captureExecutor,
                object : ImageCapture.OnImageCapturedCallback() {
                    override fun onCaptureSuccess(image: ImageProxy) {
                        if (cont.isActive) cont.resume(image) else image.close()
                    }

                    override fun onError(exception: ImageCaptureException) {
                        if (cont.isActive) cont.resumeWithException(exception)
                    }
                }
            )
        }

        return withContext(Dispatchers.Default) {
            try {
                val rotation = imageProxy.imageInfo.rotationDegrees
                val buffer = imageProxy.planes[0].buffer
                val bytes = ByteArray(buffer.remaining())
                buffer.get(bytes)

                // Read embedded EXIF metadata from camera HAL
                val parsedExif = runCatching { ExifInterface(ByteArrayInputStream(bytes)) }.getOrNull()
                val exifMeta = StorageRepository.ExifMetadata(
                    orientation = ExifInterface.ORIENTATION_NORMAL,
                    iso = parsedExif?.getAttribute(ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY)?.toIntOrNull(),
                    exposureTimeSec = parsedExif?.getAttribute(ExifInterface.TAG_EXPOSURE_TIME)?.toDoubleOrNull(),
                    fNumber = parsedExif?.getAttribute(ExifInterface.TAG_F_NUMBER)?.toDoubleOrNull(),
                    focalLengthMm = parsedExif?.getAttributeDouble(ExifInterface.TAG_FOCAL_LENGTH, -1.0)
                        ?.takeIf { it > 0 },
                    whiteBalanceMode = if (parsedExif?.getAttributeInt(ExifInterface.TAG_WHITE_BALANCE, 0) == 0) "AUTO" else "MANUAL",
                    flashFired = flashFired,
                    filmLookName = filmLookName,
                    location = location
                )

                val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                val rotated = decoded?.let { rotateBitmapIfNeeded(it, rotation) }

                CapturedFrameData(
                    bitmap = rotated,
                    rawJpegBytes = bytes,
                    isUltraHdr = isUltraHdr,
                    rotationDegrees = rotation,
                    exif = exifMeta
                )
            } finally {
                imageProxy.close()
            }
        }
    }

    fun getCurrentCameraId(): String = currentCameraId

    fun release() {
        zoomAnimator?.cancel()
        runCatching { cameraProvider?.unbindAll() }
        analysisExecutor.shutdownNow()
        captureExecutor.shutdownNow()
    }

    private fun buildSelectorForLens(lens: LensOption): CameraSelector {
        return when {
            lens.isFront -> CameraSelector.DEFAULT_FRONT_CAMERA
            lens.useDirectPhysicalCamera -> CameraSelector.Builder()
                .addCameraFilter { infos ->
                    infos.filter { info ->
                        runCatching { Camera2CameraInfo.from(info).cameraId == lens.cameraId }
                            .getOrDefault(false)
                    }.ifEmpty { infos }
                }
                .build()
            else -> CameraSelector.DEFAULT_BACK_CAMERA
        }
    }

    private fun mapFlashMode(flash: FlashOption): Int = when (flash) {
        FlashOption.OFF, FlashOption.TORCH -> ImageCapture.FLASH_MODE_OFF
        FlashOption.AUTO -> ImageCapture.FLASH_MODE_AUTO
        FlashOption.ON -> ImageCapture.FLASH_MODE_ON
    }

    private fun rotateBitmapIfNeeded(bitmap: Bitmap, rotationDegrees: Int): Bitmap {
        if (rotationDegrees == 0) return bitmap
        val matrix = Matrix().apply { postRotate(rotationDegrees.toFloat()) }
        val rotated = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
        if (rotated !== bitmap) bitmap.recycle()
        return rotated
    }
}

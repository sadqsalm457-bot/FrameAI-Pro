package com.frameai.pro.ui.state

import android.annotation.SuppressLint
import android.app.Application
import android.content.Context
import android.location.Location
import android.location.LocationManager
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.viewModelScope
import com.frameai.pro.ai.AiShotFinder
import com.frameai.pro.ai.ShotFinderStatus
import com.frameai.pro.ai.ShotFinderUiState
import com.frameai.pro.ai.SuggestedShot
import com.frameai.pro.camera.CameraController
import com.frameai.pro.camera.LensManager
import com.frameai.pro.camera.RawCaptureHelper
import com.frameai.pro.core.model.AspectRatioOption
import com.frameai.pro.core.model.CameraMode
import com.frameai.pro.core.model.CapturedPhoto
import com.frameai.pro.core.model.DeviceCapabilities
import com.frameai.pro.core.model.FilmLook
import com.frameai.pro.core.model.FlashOption
import com.frameai.pro.core.model.GridOption
import com.frameai.pro.core.model.LensOption
import com.frameai.pro.core.model.ManualControlsState
import com.frameai.pro.core.model.ProcessingStage
import com.frameai.pro.core.model.TimerOption
import com.frameai.pro.core.permissions.PermissionManager
import com.frameai.pro.core.utils.HapticHelper
import com.frameai.pro.core.utils.OrientationSensor
import com.frameai.pro.core.utils.StorageRepository
import com.frameai.pro.gl.CameraGlPreviewView
import com.frameai.pro.gl.FilmLookCatalog
import com.frameai.pro.processing.ImageProcessingPipeline
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Unified immutable UI state for the FrameAI Pro camera experience.
 */
data class CameraUiState(
    val mode: CameraMode = CameraMode.AI_FRAME,
    val aspectRatio: AspectRatioOption = AspectRatioOption.RATIO_3_4,
    val flashOption: FlashOption = FlashOption.OFF,
    val hdrEnabled: Boolean = true,
    val rawEnabled: Boolean = false,
    val gridOption: GridOption = GridOption.OFF,
    val timerOption: TimerOption = TimerOption.OFF,
    val backLenses: List<LensOption> = emptyList(),
    val frontLens: LensOption? = null,
    val activeLens: LensOption? = null,
    val isFrontCamera: Boolean = false,
    val currentZoomRatio: Float = 1f,
    val minZoomRatio: Float = 0.5f,
    val maxZoomRatio: Float = 10f,
    val capabilities: DeviceCapabilities = DeviceCapabilities(),
    val manualControls: ManualControlsState = ManualControlsState(),
    val selectedLook: FilmLook = FilmLookCatalog.allLooks.first(),
    val filterIntensity: Float = 0.85f,
    val showFilterStrip: Boolean = false,
    val showManualControls: Boolean = false,
    val showGallerySheet: Boolean = false,
    val isComparingOriginal: Boolean = false,
    val focusPointNormalized: Pair<Float, Float>? = null,
    val countdownRemaining: Int = 0,
    val shutterFlashPulse: Boolean = false,
    val processingStage: ProcessingStage = ProcessingStage.IDLE,
    val recentPhotos: List<CapturedPhoto> = emptyList(),
    val shotFinderState: ShotFinderUiState = ShotFinderUiState(),
    val statusBanner: String? = null,
    val horizonRollDeg: Float = 0f,
    val autoZoomEnabled: Boolean = true
)

/**
 * MVVM ViewModel connecting CameraX, Camera2 Interop, OpenGL ES 3.0 3D LUT engine,
 * AI Shot Finder, DNG RAW capture, computational photography pipeline, and MediaStore gallery.
 */
class CameraViewModel(application: Application) : AndroidViewModel(application) {

    private val ctx: Context = application.applicationContext
    private val haptic = HapticHelper(ctx)
    private val orientationSensor = OrientationSensor(ctx)
    private val storageRepository = StorageRepository(ctx)
    private val lensManager = LensManager(ctx)
    private val cameraController = CameraController(ctx, lensManager)
    private val rawCaptureHelper = RawCaptureHelper(ctx, storageRepository)
    private val imagePipeline = ImageProcessingPipeline(ctx)

    private val _uiState = MutableStateFlow(CameraUiState())
    val uiState: StateFlow<CameraUiState> = _uiState.asStateFlow()

    private var previewView: CameraGlPreviewView? = null
    private var lifecycleOwner: LifecycleOwner? = null
    private var lastAutoZoomShotId = -1L

    private val aiShotFinder = AiShotFinder(
        orientationSensor = orientationSensor,
        onShotNewlyFound = { shot ->
            viewModelScope.launch {
                val st = _uiState.value
                if (st.mode == CameraMode.AI_FRAME && !st.isFrontCamera) {
                    haptic.shotFound()
                    if (st.autoZoomEnabled && shot.id != lastAutoZoomShotId) {
                        lastAutoZoomShotId = shot.id
                        // Smoothly animate zoom ratio toward the AI-framed subject (no instant jump)
                        cameraController.animateZoomTo(shot.recommendedZoomRatio, durationMs = 680L) { ratio ->
                            _uiState.update { it.copy(currentZoomRatio = ratio) }
                            aiShotFinderCurrentZoom(ratio)
                        }
                    }
                }
            }
        }
    )

    init {
        val discovered = cameraController.discovered
        val defaultLens = discovered.backLenses.firstOrNull { it.label == "1x" }
            ?: discovered.backLenses.firstOrNull()

        _uiState.update {
            it.copy(
                backLenses = discovered.backLenses,
                frontLens = discovered.frontLens,
                activeLens = defaultLens,
                capabilities = discovered.capabilities,
                minZoomRatio = discovered.capabilities.minZoomRatio,
                maxZoomRatio = discovered.capabilities.maxZoomRatio
            )
        }

        orientationSensor.start()

        // Stream AI Shot Finder updates into unified UI state
        viewModelScope.launch {
            aiShotFinder.state.collect { aiState ->
                _uiState.update {
                    it.copy(
                        shotFinderState = aiState,
                        horizonRollDeg = aiState.horizonAngleDeg
                    )
                }
            }
        }

        refreshGallery()
    }

    fun attachPreviewAndBind(owner: LifecycleOwner, glView: CameraGlPreviewView) {
        lifecycleOwner = owner
        previewView = glView
        cameraController.setPreviewSurfaceProvider(glView.surfaceProvider)
        applyGlState()

        viewModelScope.launch {
            cameraController.initialize()
            _uiState.update { it.copy(capabilities = cameraController.capabilities) }
            rebindCamera()
        }
    }

    private fun rebindCamera() {
        val owner = lifecycleOwner ?: return
        val st = _uiState.value
        val lens = st.activeLens ?: return

        aiShotFinder.isEnabled = (st.mode == CameraMode.AI_FRAME && !lens.isFront)
        aiShotFinder.currentZoomRatio = st.currentZoomRatio

        viewModelScope.launch {
            cameraController.bindCamera(
                lifecycleOwner = owner,
                lens = lens,
                mode = st.mode,
                hdrEnabled = st.hdrEnabled,
                flashOption = st.flashOption,
                manualControls = st.manualControls,
                analyzer = if (st.mode == CameraMode.AI_FRAME && !lens.isFront) aiShotFinder else null,
                onZoomRangeUpdated = { minZ, maxZ ->
                    aiShotFinder.minZoomRatio = minZ
                    aiShotFinder.maxZoomRatio = maxZ
                    _uiState.update { it.copy(minZoomRatio = minZ, maxZoomRatio = maxZ) }
                },
                onError = { msg -> showBanner(msg) }
            )
            _uiState.update { it.copy(capabilities = cameraController.capabilities) }
        }
    }

    fun selectMode(mode: CameraMode) {
        if (_uiState.value.mode == mode) return
        haptic.subtleTick()
        _uiState.update {
            it.copy(
                mode = mode,
                showManualControls = mode == CameraMode.PRO,
                showFilterStrip = if (mode == CameraMode.PRO) false else it.showFilterStrip
            )
        }
        if (mode == CameraMode.AI_FRAME) {
            aiShotFinder.cancelSuggestion()
        }
        // Smart film look suggestion when switching into Night mode if still on Original
        if (mode == CameraMode.NIGHT && _uiState.value.selectedLook.isBypass) {
            showBanner("Tip: Try CineStill 800T for night neon")
        }
        rebindCamera()
    }

    fun selectLens(lens: LensOption) {
        haptic.subtleTick()
        val current = _uiState.value
        val sameCamera = current.activeLens?.cameraId == lens.cameraId &&
            current.activeLens?.useDirectPhysicalCamera == lens.useDirectPhysicalCamera &&
            !current.isFrontCamera && !lens.isFront

        _uiState.update {
            it.copy(
                activeLens = lens,
                isFrontCamera = lens.isFront
            )
        }

        if (sameCamera) {
            // Smooth optical/logical zoom without rebinding pipeline
            cameraController.animateZoomTo(lens.targetZoomRatio, durationMs = 420L) { ratio ->
                _uiState.update { it.copy(currentZoomRatio = ratio) }
                aiShotFinderCurrentZoom(ratio)
            }
        } else {
            rebindCamera()
        }
    }

    fun toggleFrontBack() {
        haptic.subtleTick()
        val st = _uiState.value
        val front = st.frontLens ?: run {
            showBanner("Front camera unavailable")
            return
        }
        val nextLens = if (st.isFrontCamera) {
            st.backLenses.firstOrNull { it.label == "1x" } ?: st.backLenses.firstOrNull() ?: return
        } else {
            front
        }
        _uiState.update {
            it.copy(
                activeLens = nextLens,
                isFrontCamera = nextLens.isFront
            )
        }
        rebindCamera()
    }

    fun onPinchZoom(scaleFactor: Float) {
        val st = _uiState.value
        val newRatio = (st.currentZoomRatio * scaleFactor).coerceIn(st.minZoomRatio, st.maxZoomRatio)
        cameraController.setZoomImmediate(newRatio)
        _uiState.update { it.copy(currentZoomRatio = newRatio) }
        aiShotFinderCurrentZoom(newRatio)
    }

    fun cycleFlash() {
        haptic.subtleTick()
        val next = when (_uiState.value.flashOption) {
            FlashOption.OFF -> FlashOption.AUTO
            FlashOption.AUTO -> FlashOption.ON
            FlashOption.ON -> FlashOption.TORCH
            FlashOption.TORCH -> FlashOption.OFF
        }
        _uiState.update { it.copy(flashOption = next) }
        cameraController.setFlashMode(next)
    }

    fun toggleHdr() {
        haptic.subtleTick()
        val next = !_uiState.value.hdrEnabled
        _uiState.update { it.copy(hdrEnabled = next) }
        showBanner(
            when {
                next && _uiState.value.capabilities.supportsUltraHdr -> "Ultra HDR 10-bit ON"
                next && _uiState.value.capabilities.supportsHdrExtension -> "HDR Extension ON"
                next -> "Smart Local Tone Mapping HDR"
                else -> "HDR OFF"
            }
        )
        rebindCamera()
    }

    fun toggleRaw() {
        haptic.subtleTick()
        val st = _uiState.value
        if (!st.capabilities.supportsRawDng && !st.rawEnabled) {
            showBanner("DNG RAW not exposed on this lens — JPEG 100 active")
            return
        }
        val next = !st.rawEnabled
        _uiState.update { it.copy(rawEnabled = next) }
        showBanner(if (next) "RAW/DNG + JPEG 100 ON" else "RAW OFF")
    }

    fun cycleAspectRatio() {
        haptic.subtleTick()
        val values = AspectRatioOption.entries
        val next = values[(_uiState.value.aspectRatio.ordinal + 1) % values.size]
        _uiState.update { it.copy(aspectRatio = next) }
    }

    fun cycleGrid() {
        haptic.subtleTick()
        val values = GridOption.entries
        val next = values[(_uiState.value.gridOption.ordinal + 1) % values.size]
        _uiState.update { it.copy(gridOption = next) }
    }

    fun cycleTimer() {
        haptic.subtleTick()
        val values = TimerOption.entries
        val next = values[(_uiState.value.timerOption.ordinal + 1) % values.size]
        _uiState.update { it.copy(timerOption = next) }
    }

    fun toggleFilterStrip() {
        haptic.subtleTick()
        _uiState.update {
            val open = !it.showFilterStrip
            it.copy(showFilterStrip = open, showManualControls = if (open) false else it.showManualControls)
        }
    }

    fun toggleManualControls() {
        haptic.subtleTick()
        _uiState.update {
            val open = !it.showManualControls
            it.copy(showManualControls = open, showFilterStrip = if (open) false else it.showFilterStrip)
        }
    }

    fun setGalleryOpen(open: Boolean) {
        if (open) refreshGallery()
        _uiState.update { it.copy(showGallerySheet = open) }
    }

    fun selectFilmLook(look: FilmLook) {
        haptic.subtleTick()
        _uiState.update { it.copy(selectedLook = look) }
        val lut = FilmLookCatalog.getLut(ctx, look)
        previewView?.renderer?.setFilmLook(look, lut)
    }

    fun setFilterIntensity(value: Float) {
        val clamped = value.coerceIn(0f, 1f)
        _uiState.update { it.copy(filterIntensity = clamped) }
        previewView?.renderer?.setFilterIntensity(clamped)
    }

    fun setCompareOriginal(comparing: Boolean) {
        _uiState.update { it.copy(isComparingOriginal = comparing) }
        previewView?.renderer?.setCompareMode(comparing)
    }

    fun updateManualControls(transform: (ManualControlsState) -> ManualControlsState) {
        val updated = transform(_uiState.value.manualControls)
        _uiState.update { it.copy(manualControls = updated) }
        cameraController.applyManualControls(updated)
        previewView?.renderer?.setFocusPeaking(updated.focusPeakingEnabled)
        previewView?.renderer?.setExposureEvTrim(updated.evIndex * _uiState.value.capabilities.evStep)
    }

    fun onViewfinderTap(normX: Float, normY: Float) {
        haptic.subtleTick()
        cameraController.focusAtNormalizedPoint(normX, normY)
        _uiState.update { it.copy(focusPointNormalized = normX to normY) }

        if (_uiState.value.mode == CameraMode.AI_FRAME && !_uiState.value.isFrontCamera) {
            aiShotFinder.setCustomFrame(normX, normY)
            // Center-bias zoom smoothly on user custom frame
            _uiState.value.shotFinderState.activeShot?.let { shot ->
                cameraController.animateZoomTo(shot.recommendedZoomRatio, durationMs = 520L) { r ->
                    _uiState.update { it.copy(currentZoomRatio = r) }
                }
            }
        }

        viewModelScope.launch {
            delay(1300L)
            _uiState.update { it.copy(focusPointNormalized = null) }
        }
    }

    fun cancelAiSuggestion() {
        haptic.cancel()
        lastAutoZoomShotId = -1L
        aiShotFinder.cancelSuggestion()
        // Smoothly glide back to neutral 1x
        val baseZoom = _uiState.value.activeLens?.targetZoomRatio ?: 1f
        cameraController.animateZoomTo(baseZoom, durationMs = 450L) { r ->
            _uiState.update { it.copy(currentZoomRatio = r) }
            aiShotFinderCurrentZoom(r)
        }
    }

    fun swipeNextAiShot() {
        val next = aiShotFinder.cycleNextSuggestion() ?: return
        haptic.shotFound()
        cameraController.animateZoomTo(next.recommendedZoomRatio, durationMs = 540L) { r ->
            _uiState.update { it.copy(currentZoomRatio = r) }
            aiShotFinderCurrentZoom(r)
        }
    }

    fun triggerCapture() {
        val st = _uiState.value
        if (st.processingStage == ProcessingStage.CAPTURING || st.countdownRemaining > 0) return

        val delaySec = st.timerOption.seconds
        if (delaySec > 0) {
            viewModelScope.launch {
                for (t in delaySec downTo 1) {
                    _uiState.update { it.copy(countdownRemaining = t) }
                    haptic.subtleTick()
                    delay(1000L)
                }
                _uiState.update { it.copy(countdownRemaining = 0) }
                performCapture()
            }
        } else {
            performCapture()
        }
    }

    private fun performCapture() {
        val st = _uiState.value
        haptic.shutterPress()
        _uiState.update {
            it.copy(
                processingStage = ProcessingStage.CAPTURING,
                shutterFlashPulse = true
            )
        }
        viewModelScope.launch {
            delay(110L)
            _uiState.update { it.copy(shutterFlashPulse = false) }
        }

        viewModelScope.launch {
            try {
                val location = getLastKnownLocation()

                // RAW DNG capture when enabled and supported on the active camera
                if (st.rawEnabled && rawCaptureHelper.supportsRaw(cameraController.getCurrentCameraId())) {
                    val camId = cameraController.getCurrentCameraId()
                    _uiState.update { it.copy(processingStage = ProcessingStage.SAVING_RAW) }
                    cameraController.unbindAll()
                    try {
                        rawCaptureHelper.captureDng(
                            cameraId = camId,
                            manualControls = st.manualControls,
                            orientationDegrees = 90
                        )
                        showBanner("Saved DNG RAW to DCIM/FrameAI")
                    } finally {
                        rebindCamera()
                    }
                    refreshGallery()
                    _uiState.update { it.copy(processingStage = ProcessingStage.SAVED) }
                    delay(1100L)
                    _uiState.update { it.copy(processingStage = ProcessingStage.IDLE) }
                    return@launch
                }

                // Full-resolution JPEG 100 / Ultra HDR capture
                val captured = cameraController.capturePhotoInMemory(
                    filmLookName = st.selectedLook.name,
                    flashFired = st.flashOption == FlashOption.ON,
                    location = location
                )

                // If Ultra HDR gain-map JPEG & bypass filter selected -> save raw Ultra HDR bytes intact!
                if (captured.isUltraHdr && st.selectedLook.isBypass && st.hdrEnabled) {
                    storageRepository.saveRawBytes(
                        bytes = captured.rawJpegBytes,
                        extension = "jpg",
                        mimeType = "image/jpeg",
                        exif = captured.exif
                    )
                    showBanner("Ultra HDR 10-bit saved")
                } else {
                    _uiState.update { it.copy(processingStage = ProcessingStage.ENHANCING) }
                    val sourceBitmap = captured.bitmap
                        ?: error("Failed to decode captured image buffer")

                    val processed = imagePipeline.process(
                        source = sourceBitmap,
                        options = ImageProcessingPipeline.PipelineOptions(
                            mode = st.mode,
                            look = st.selectedLook,
                            filterIntensity = st.filterIntensity,
                            aspectRatio = st.aspectRatio,
                            faceBoxesNormalized = aiShotFinder.latestFaceBoxes(),
                            isLowLight = st.shotFinderState.isLowLight
                        )
                    )
                    storageRepository.saveProcessedJpeg(processed, captured.exif)
                    if (processed !== sourceBitmap) sourceBitmap.recycle()
                    processed.recycle()
                }

                refreshGallery()
                _uiState.update { it.copy(processingStage = ProcessingStage.SAVED) }
                delay(1200L)
                _uiState.update { it.copy(processingStage = ProcessingStage.IDLE) }
            } catch (t: Throwable) {
                showBanner("Capture error: ${t.localizedMessage ?: "retry"}")
                _uiState.update { it.copy(processingStage = ProcessingStage.IDLE) }
            }
        }
    }

    fun deletePhoto(photo: CapturedPhoto) {
        viewModelScope.launch {
            if (storageRepository.deleteUri(photo.uri)) {
                refreshGallery()
                showBanner("Photo deleted")
            }
        }
    }

    fun refreshGallery() {
        viewModelScope.launch {
            val photos = storageRepository.loadRecentPhotos()
            _uiState.update { it.copy(recentPhotos = photos) }
        }
    }

    private fun applyGlState() {
        val st = _uiState.value
        val lut = FilmLookCatalog.getLut(ctx, st.selectedLook)
        previewView?.renderer?.apply {
            setFilmLook(st.selectedLook, lut)
            setFilterIntensity(st.filterIntensity)
            setFocusPeaking(st.manualControls.focusPeakingEnabled)
            setCompareMode(st.isComparingOriginal)
        }
    }

    private fun aiShotFinderCurrentZoom(ratio: Float) {
        aiShotFinder.currentZoomRatio = ratio
    }

    private fun showBanner(message: String) {
        _uiState.update { it.copy(statusBanner = message) }
        viewModelScope.launch {
            delay(2400L)
            if (_uiState.value.statusBanner == message) {
                _uiState.update { it.copy(statusBanner = null) }
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun getLastKnownLocation(): Location? {
        if (!PermissionManager.hasLocationPermission(ctx)) return null
        val lm = ctx.getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return null
        return runCatching {
            lm.getLastKnownLocation(LocationManager.GPS_PROVIDER)
                ?: lm.getLastKnownLocation(LocationManager.NETWORK_PROVIDER)
        }.getOrNull()
    }

    override fun onCleared() {
        super.onCleared()
        orientationSensor.stop()
        aiShotFinder.release()
        cameraController.release()
    }
}

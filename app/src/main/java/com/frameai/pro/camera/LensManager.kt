package com.frameai.pro.camera

import android.content.Context
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CameraMetadata
import android.os.Build
import android.util.Range
import android.util.Size
import com.frameai.pro.core.model.DeviceCapabilities
import com.frameai.pro.core.model.LensOption
import kotlin.math.abs
import kotlin.math.hypot

/**
 * Discovers logical multi-camera zoom ranges and all accessible physical lenses
 * (ultra-wide, main, macro/tele if exposed, and front camera) tailored for Xiaomi
 * Redmi Note 15 Pro 5G and general Android Camera2 devices.
 */
class LensManager(private val context: Context) {

    private val cameraManager = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager

    data class DiscoveredCameras(
        val backLenses: List<LensOption>,
        val frontLens: LensOption?,
        val logicalBackCameraId: String,
        val capabilities: DeviceCapabilities
    )

    fun discover(): DiscoveredCameras {
        val ids = runCatching { cameraManager.cameraIdList }.getOrDefault(emptyArray())
        val backCharacteristics = mutableListOf<Pair<String, CameraCharacteristics>>()
        var frontPair: Pair<String, CameraCharacteristics>? = null

        for (id in ids) {
            val ch = runCatching { cameraManager.getCameraCharacteristics(id) }.getOrNull() ?: continue
            val facing = ch.get(CameraCharacteristics.LENS_FACING) ?: continue
            if (facing == CameraCharacteristics.LENS_FACING_BACK) {
                backCharacteristics.add(id to ch)
            } else if (facing == CameraCharacteristics.LENS_FACING_FRONT && frontPair == null) {
                frontPair = id to ch
            }
        }

        // Prefer logical multi-camera back ID when exposed (smooth optical/zoom switching).
        val logicalBack = backCharacteristics.firstOrNull { (_, ch) ->
            val caps = ch.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES) ?: IntArray(0)
            caps.contains(CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_LOGICAL_MULTI_CAMERA)
        } ?: backCharacteristics.firstOrNull()

        val primaryId = logicalBack?.first ?: "0"
        val primaryCh = logicalBack?.second

        val zoomRange: Range<Float> = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && primaryCh != null) {
            primaryCh.get(CameraCharacteristics.CONTROL_ZOOM_RATIO_RANGE) ?: Range(1f, 8f)
        } else {
            val maxDigital = primaryCh?.get(CameraCharacteristics.SCALER_AVAILABLE_MAX_DIGITAL_ZOOM) ?: 8f
            Range(1f, maxDigital.coerceAtLeast(1f))
        }

        val minZoom = zoomRange.lower.coerceAtLeast(0.5f)
        val maxZoom = zoomRange.upper.coerceAtLeast(2f)

        // Inspect standalone & nested physical cameras to find ultra-wide, macro, and telephoto.
        val physicalEquivMap = mutableMapOf<String, Int>()
        val extraBackIds = mutableSetOf<String>()
        primaryCh?.physicalCameraIds?.let { extraBackIds.addAll(it) }
        backCharacteristics.forEach { extraBackIds.add(it.first) }

        var ultraWidePhysical: Pair<String, Int>? = null
        var macroPhysical: Pair<String, Int>? = null

        for (pid in extraBackIds) {
            val ch = runCatching { cameraManager.getCameraCharacteristics(pid) }.getOrNull() ?: continue
            if (ch.get(CameraCharacteristics.LENS_FACING) != CameraCharacteristics.LENS_FACING_BACK) continue
            val equiv35 = compute35mmEquivalentFocalLength(ch)
            physicalEquivMap[pid] = equiv35
            val minFocus = ch.get(CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE) ?: 0f

            // Ultra-wide lenses typically have 35mm-equiv <= 18mm.
            if (equiv35 in 10..18 && (ultraWidePhysical == null || equiv35 < ultraWidePhysical.second)) {
                ultraWidePhysical = pid to equiv35
            }
            // Dedicated macro sensors typically allow focus >= 15 diopters (<6.6cm) or expose short focal length with high diopters.
            if (pid != primaryId && minFocus >= 15f && equiv35 in 19..50 && macroPhysical == null) {
                macroPhysical = pid to equiv35
            }
        }

        val backLenses = mutableListOf<LensOption>()
        val primaryFocal = primaryCh?.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.firstOrNull() ?: 5.5f
        val primaryEquiv = primaryCh?.let { compute35mmEquivalentFocalLength(it) } ?: 24

        // 0.5x Ultra-wide (via logical zoom ratio if supported, otherwise direct physical lens switch)
        when {
            minZoom <= 0.72f -> {
                backLenses.add(
                    LensOption(
                        id = "ultrawide_logical",
                        label = if (minZoom <= 0.55f) "0.5x" else "0.6x",
                        cameraId = primaryId,
                        targetZoomRatio = minZoom.coerceIn(0.5f, 0.72f),
                        isUltraWide = true,
                        useDirectPhysicalCamera = false,
                        focalLengthMm = primaryFocal,
                        equivFocalLength35mm = 15
                    )
                )
            }
            ultraWidePhysical != null -> {
                val uwId = ultraWidePhysical.first
                val uwCh = runCatching { cameraManager.getCameraCharacteristics(uwId) }.getOrNull()
                backLenses.add(
                    LensOption(
                        id = "ultrawide_physical_$uwId",
                        label = "0.5x",
                        cameraId = uwId,
                        targetZoomRatio = 1f,
                        isUltraWide = true,
                        useDirectPhysicalCamera = true,
                        focalLengthMm = uwCh?.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.firstOrNull() ?: 2.0f,
                        equivFocalLength35mm = ultraWidePhysical.second
                    )
                )
            }
        }

        // 1x Main Wide (200MP/50MP sensor binned for max dynamic range & full res JPEG)
        backLenses.add(
            LensOption(
                id = "main",
                label = "1x",
                cameraId = primaryId,
                targetZoomRatio = 1f,
                focalLengthMm = primaryFocal,
                equivFocalLength35mm = primaryEquiv
            )
        )

        // 2x Lossless/In-sensor crop or logical multi-camera transition
        if (maxZoom >= 2f) {
            backLenses.add(
                LensOption(
                    id = "zoom_2x",
                    label = "2x",
                    cameraId = primaryId,
                    targetZoomRatio = 2f,
                    focalLengthMm = primaryFocal * 2f,
                    equivFocalLength35mm = primaryEquiv * 2
                )
            )
        }

        // 3x Tele / Portrait zoom preset
        if (maxZoom >= 3f) {
            backLenses.add(
                LensOption(
                    id = "zoom_3x",
                    label = "3x",
                    cameraId = primaryId,
                    targetZoomRatio = 3f,
                    focalLengthMm = primaryFocal * 3f,
                    equivFocalLength35mm = primaryEquiv * 3
                )
            )
        }

        // Dedicated Macro lens if OEM exposes it cleanly
        macroPhysical?.let { (macroId, equiv) ->
            val mCh = runCatching { cameraManager.getCameraCharacteristics(macroId) }.getOrNull()
            backLenses.add(
                LensOption(
                    id = "macro_$macroId",
                    label = "M",
                    cameraId = macroId,
                    targetZoomRatio = 1f,
                    isMacro = true,
                    useDirectPhysicalCamera = true,
                    focalLengthMm = mCh?.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.firstOrNull() ?: 2.0f,
                    equivFocalLength35mm = equiv
                )
            )
        }

        val frontLens = frontPair?.let { (fid, fch) ->
            LensOption(
                id = "front",
                label = "FRONT",
                cameraId = fid,
                targetZoomRatio = 1f,
                isFront = true,
                useDirectPhysicalCamera = true,
                focalLengthMm = fch.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.firstOrNull() ?: 3.5f,
                equivFocalLength35mm = compute35mmEquivalentFocalLength(fch)
            )
        }

        val caps = primaryCh?.let { ch ->
            extractCapabilities(
                ch = ch,
                hasUltraWide = backLenses.any { it.isUltraWide },
                hasMacro = backLenses.any { it.isMacro },
                minZoom = minZoom,
                maxZoom = maxZoom
            )
        } ?: DeviceCapabilities()

        return DiscoveredCameras(
            backLenses = backLenses,
            frontLens = frontLens,
            logicalBackCameraId = primaryId,
            capabilities = caps
        )
    }

    fun getCharacteristics(cameraId: String): CameraCharacteristics? =
        runCatching { cameraManager.getCameraCharacteristics(cameraId) }.getOrNull()

    private fun extractCapabilities(
        ch: CameraCharacteristics,
        hasUltraWide: Boolean,
        hasMacro: Boolean,
        minZoom: Float,
        maxZoom: Float
    ): DeviceCapabilities {
        val reqCaps = ch.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES) ?: IntArray(0)
        val supportsRaw = reqCaps.contains(CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_RAW)
        val supportsZsl = reqCaps.contains(CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_PRIVATE_REPROCESSING) ||
            reqCaps.contains(CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_YUV_REPROCESSING)

        val isoRange = ch.get(CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE) ?: Range(100, 3200)
        val expRange = ch.get(CameraCharacteristics.SENSOR_INFO_EXPOSURE_TIME_RANGE)
            ?: Range(100_000L, 1_000_000_000L)
        val minFocus = ch.get(CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE) ?: 0f
        val evRange = ch.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_RANGE) ?: Range(-12, 12)
        val evStep = ch.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_STEP)?.toFloat() ?: (1f / 3f)

        val map = ch.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
        val jpegSizes = map?.getOutputSizes(android.graphics.ImageFormat.JPEG).orEmpty()
        val maxRes = jpegSizes.maxByOrNull { it.width.toLong() * it.height.toLong() }
            ?: Size(4000, 3000)

        val hwLevel = when (ch.get(CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL)) {
            CameraMetadata.INFO_SUPPORTED_HARDWARE_LEVEL_3 -> "LEVEL_3"
            CameraMetadata.INFO_SUPPORTED_HARDWARE_LEVEL_FULL -> "FULL"
            CameraMetadata.INFO_SUPPORTED_HARDWARE_LEVEL_LIMITED -> "LIMITED"
            CameraMetadata.INFO_SUPPORTED_HARDWARE_LEVEL_EXTERNAL -> "EXTERNAL"
            else -> "LEGACY"
        }

        return DeviceCapabilities(
            hasUltraWide = hasUltraWide,
            hasMacro = hasMacro,
            supportsRawDng = supportsRaw,
            supportsZsl = supportsZsl,
            isoRange = isoRange,
            exposureTimeRangeNs = expRange,
            minFocusDistanceDiopters = minFocus,
            evRange = evRange,
            evStep = evStep,
            maxCaptureResolution = maxRes,
            minZoomRatio = minZoom,
            maxZoomRatio = maxZoom,
            hardwareLevel = hwLevel
        )
    }

    private fun compute35mmEquivalentFocalLength(ch: CameraCharacteristics): Int {
        val focal = ch.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.firstOrNull() ?: return 24
        val sensorSize = ch.get(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE) ?: return 24
        val sensorDiag = hypot(sensorSize.width.toDouble(), sensorSize.height.toDouble())
        if (sensorDiag <= 0.1) return 24
        // 35mm full-frame diagonal = 43.2666mm
        val cropFactor = 43.2666 / sensorDiag
        val equiv = (focal * cropFactor).toInt()
        return equiv.coerceIn(10, 200)
    }

    companion object {
        fun formatShutterSpeed(ns: Long): String {
            val sec = ns / 1_000_000_000.0
            return when {
                sec >= 0.5 -> String.format("%.1f\"", sec)
                else -> "1/${(1.0 / sec).toInt().coerceAtLeast(1)}"
            }
        }

        /**
         * Converts correlated color temperature (Kelvin) to approximate RGGB white balance gains
         * for Camera2 COLOR_CORRECTION_TRANSFORM / COLOR_CORRECTION_GAINS.
         */
        fun kelvinToRggbGains(kelvin: Int): Pair<Float, Float> {
            val k = kelvin.coerceIn(2200, 10000) / 100f
            val red = if (k <= 66f) 255f else 329.69873f * Math.pow((k - 60f).toDouble(), -0.13320476).toFloat()
            val green = if (k <= 66f) {
                99.4708f * kotlin.math.ln(k.toDouble()).toFloat() - 161.11957f
            } else {
                288.12216f * Math.pow((k - 60f).toDouble(), -0.07551485).toFloat()
            }
            val blue = when {
                k >= 66f -> 255f
                k <= 19f -> 0f
                else -> 138.51773f * kotlin.math.ln((k - 10f).toDouble()).toFloat() - 305.0448f
            }
            val r = (red.coerceIn(1f, 255f) / green.coerceIn(1f, 255f))
            val b = (blue.coerceIn(1f, 255f) / green.coerceIn(1f, 255f))
            // Inverse tint balance to neutral target.
            val rGain = (1.85f / r.coerceAtLeast(0.4f)).coerceIn(0.9f, 3.2f)
            val bGain = (1.65f / b.coerceAtLeast(0.4f)).coerceIn(0.9f, 3.4f)
            return rGain to bGain
        }

        fun nearestManualShutterPreset(targetNs: Long, presets: List<Long>): Long =
            presets.minByOrNull { abs(it - targetNs) } ?: targetNs
    }
}

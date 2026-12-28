package com.frameai.pro.core.model

import android.net.Uri
import android.util.Range
import android.util.Size

/**
 * Shooting modes displayed in the bottom mode deck.
 */
enum class CameraMode(val label: String) {
    AI_FRAME("AI FRAME"),
    PHOTO("PHOTO"),
    PORTRAIT("PORTRAIT"),
    NIGHT("NIGHT"),
    PRO("PRO")
}

/**
 * Supported capture/viewfinder aspect ratios.
 */
enum class AspectRatioOption(val label: String, val ratio: Float) {
    RATIO_4_5("4:5", 4f / 5f),
    RATIO_3_4("3:4", 3f / 4f),
    RATIO_1_1("1:1", 1f),
    RATIO_9_16("9:16", 9f / 16f)
}

/**
 * Flash cycle options.
 */
enum class FlashOption(val label: String) {
    OFF("OFF"),
    AUTO("AUTO"),
    ON("ON"),
    TORCH("TORCH")
}

/**
 * Self-timer options in seconds.
 */
enum class TimerOption(val seconds: Int, val label: String) {
    OFF(0, "OFF"),
    THREE(3, "3s"),
    TEN(10, "10s")
}

/**
 * Grid guide overlay styles (also used as subtle fallback when AI finds no shot in 4s).
 */
enum class GridOption(val label: String) {
    OFF("OFF"),
    RULE_OF_THIRDS("3×3"),
    GOLDEN_RATIO("Φ"),
    DIAGONAL("╳")
}

/**
 * Physical or logical zoom presets discovered dynamically from Camera2 characteristics.
 */
data class LensOption(
    val id: String,
    val label: String,               // "0.5x", "1x", "2x", "3x", "MACRO", "FRONT"
    val cameraId: String,
    val targetZoomRatio: Float,      // Zoom ratio relative to logical camera or 1.0 on physical lens
    val isFront: Boolean = false,
    val isMacro: Boolean = false,
    val isUltraWide: Boolean = false,
    val useDirectPhysicalCamera: Boolean = false,
    val focalLengthMm: Float = 0f,
    val equivFocalLength35mm: Int = 24
)

/**
 * Hardware capabilities detected at runtime for graceful fallbacks.
 */
data class DeviceCapabilities(
    val hasUltraWide: Boolean = false,
    val hasMacro: Boolean = false,
    val supportsRawDng: Boolean = false,
    val supportsUltraHdr: Boolean = false,
    val supportsZsl: Boolean = false,
    val supportsHdrExtension: Boolean = false,
    val supportsNightExtension: Boolean = false,
    val supportsBokehExtension: Boolean = false,
    val isoRange: Range<Int> = Range(100, 3200),
    val exposureTimeRangeNs: Range<Long> = Range(100_000L, 1_000_000_000L), // 1/10000s .. 1s
    val minFocusDistanceDiopters: Float = 0f,
    val evRange: Range<Int> = Range(-12, 12),
    val evStep: Float = 1f / 3f,
    val maxCaptureResolution: Size = Size(4000, 3000),
    val minZoomRatio: Float = 1f,
    val maxZoomRatio: Float = 10f,
    val hardwareLevel: String = "LIMITED"
)

/**
 * Manual Pro Camera2 control state.
 */
data class ManualControlsState(
    val autoIso: Boolean = true,
    val iso: Int = 100,
    val autoShutter: Boolean = true,
    val shutterSpeedNs: Long = 8_000_000L, // 1/125s
    val evIndex: Int = 0,
    val autoWhiteBalance: Boolean = true,
    val whiteBalanceKelvin: Int = 5500,
    val autoFocus: Boolean = true,
    val focusDistanceNormalized: Float = 0f, // 0f = infinity, 1f = closest macro
    val focusPeakingEnabled: Boolean = false
)

/**
 * Captured media item displayed in the swipe-up gallery sheet.
 */
data class CapturedPhoto(
    val uri: Uri,
    val displayName: String,
    val timestampMs: Long,
    val mimeType: String,
    val width: Int = 0,
    val height: Int = 0,
    val sizeBytes: Long = 0L,
    val isRaw: Boolean = false,
    val iso: String? = null,
    val exposureTime: String? = null,
    val fNumber: String? = null,
    val focalLength: String? = null,
    val filmLook: String? = null
)

/**
 * Status messages surfaced discreetly inside the camera HUD.
 */
enum class ProcessingStage(val label: String?) {
    IDLE(null),
    CAPTURING("Capturing..."),
    ENHANCING("Developing film & tone map..."),
    SAVING_RAW("Writing DNG RAW..."),
    SAVED("Saved to DCIM/FrameAI")
}

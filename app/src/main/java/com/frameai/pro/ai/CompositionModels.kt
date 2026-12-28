package com.frameai.pro.ai

import android.graphics.RectF

/**
 * Exact UI status states requested for AI Shot Finder.
 */
enum class ShotFinderStatus {
    LOOKING,         // "LOOKING..."
    FOUND,           // "Found a shot"
    LOCKED,          // Framing settled + zoom applied -> show "TAKE THE PHOTO"
    CUSTOM_FRAME,    // User tapped/dragged their own frame
    FALLBACK_GUIDES  // No strong shot found in 4 seconds -> subtle composition guides
}

/**
 * Breakdown across all 8 computational photography composition metrics (each 0f..1f).
 */
data class CompositionScore(
    val ruleOfThirds: Float = 0f,
    val goldenRatio: Float = 0f,
    val symmetry: Float = 0f,
    val leadingLines: Float = 0f,
    val subjectIsolation: Float = 0f,
    val lightContrast: Float = 0f,
    val colorHarmony: Float = 0f,
    val negativeSpace: Float = 0f
) {
    val total: Float
        get() = (
            ruleOfThirds * 0.16f +
                goldenRatio * 0.12f +
                symmetry * 0.12f +
                leadingLines * 0.13f +
                subjectIsolation * 0.15f +
                lightContrast * 0.12f +
                colorHarmony * 0.10f +
                negativeSpace * 0.10f
            ).coerceIn(0f, 1f)

    val percent: Int get() = (total * 100f).toInt()
}

/**
 * A single suggested shot candidate computed on-device in normalized [0..1] viewfinder coordinates.
 */
data class SuggestedShot(
    val id: Long,
    val rect: RectF,                   // Normalized crop box in portrait preview space (0..1)
    val label: String,                 // e.g. "Neon Street", "Portrait", "Symmetry", "Architecture"
    val source: String,                // "FACE", "OBJECT", "SALIENCY", "SYMMETRY", "CUSTOM"
    val recommendedZoomRatio: Float,   // Smooth zoom ratio suggestion (e.g. 0.5x .. 3.0x)
    val score: CompositionScore,
    val horizonAngleDeg: Float = 0f
)

/**
 * Complete UI state emitted by [AiShotFinder].
 */
data class ShotFinderUiState(
    val status: ShotFinderStatus = ShotFinderStatus.LOOKING,
    val statusText: String = "LOOKING...",
    val activeShot: SuggestedShot? = null,
    val candidates: List<SuggestedShot> = emptyList(),
    val candidateIndex: Int = 0,
    val sceneTags: List<String> = emptyList(),
    val faceBoxesNormalized: List<RectF> = emptyList(),
    val horizonAngleDeg: Float = 0f,
    val showFallbackGuides: Boolean = false,
    val avgLuma: Float = 0.5f,
    val isLowLight: Boolean = false,
    val saliencyPeakX: Float = 0.5f,
    val saliencyPeakY: Float = 0.5f
)

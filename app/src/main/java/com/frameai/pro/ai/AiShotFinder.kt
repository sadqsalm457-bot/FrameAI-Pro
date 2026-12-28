package com.frameai.pro.ai

import android.graphics.Rect
import android.graphics.RectF
import android.os.SystemClock
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import com.frameai.pro.core.utils.OrientationSensor
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.face.FaceDetection
import com.google.mlkit.vision.face.FaceDetectorOptions
import com.google.mlkit.vision.label.ImageLabeling
import com.google.mlkit.vision.label.defaults.ImageLabelerOptions
import com.google.mlkit.vision.objects.ObjectDetection
import com.google.mlkit.vision.objects.defaults.ObjectDetectorOptions
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * Core real-time offline AI Shot Finder engine.
 *
 * Runs on 640px YUV frames at a thermal-friendly cadence (~6 fps) combining:
 *  - ML Kit Object Detection (bundled offline STREAM_MODE)
 *  - ML Kit Image Labeling (bundled offline scene understanding: neon, street, architecture, sky, etc.)
 *  - ML Kit Face Detection (portrait framing & skin-tone protection regions)
 *  - Multi-cue Saliency Analyzer (contrast, chroma/neon, edge energy)
 *  - Horizon Detector (gravity sensor + image-space edge fusion)
 *  - 8-metric Composition Scorer
 *
 * State machine:
 *   "LOOKING..." -> "Found a shot" -> locked framing + "TAKE THE PHOTO"
 *   If no compelling shot is detected within 4 seconds -> subtle composition guides fallback.
 */
class AiShotFinder(
    private val orientationSensor: OrientationSensor,
    private val onShotNewlyFound: (SuggestedShot) -> Unit = {}
) : ImageAnalysis.Analyzer {

    private val _state = MutableStateFlow(ShotFinderUiState())
    val state: StateFlow<ShotFinderUiState> = _state.asStateFlow()

    @Volatile
    var isEnabled: Boolean = true

    @Volatile
    var minZoomRatio: Float = 0.5f

    @Volatile
    var maxZoomRatio: Float = 5f

    @Volatile
    var currentZoomRatio: Float = 1f

    // Offline bundled ML Kit clients
    private val objectDetector = ObjectDetection.getClient(
        ObjectDetectorOptions.Builder()
            .setDetectorMode(ObjectDetectorOptions.STREAM_MODE)
            .enableMultipleObjects()
            .enableClassification()
            .build()
    )

    private val imageLabeler = ImageLabeling.getClient(
        ImageLabelerOptions.Builder()
            .setConfidenceThreshold(0.55f)
            .build()
    )

    private val faceDetector = FaceDetection.getClient(
        FaceDetectorOptions.Builder()
            .setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_FAST)
            .setMinFaceSize(0.10f)
            .build()
    )

    private val saliencyAnalyzer = SaliencyAnalyzer()
    private val horizonDetector = HorizonDetector()
    private val scorer = CompositionScorer()

    private val isBusy = AtomicBoolean(false)
    private val shotIdCounter = AtomicLong(1L)
    private var lastAnalyzedMs = 0L
    private var searchStartMs = SystemClock.elapsedRealtime()
    private var lockStartMs = 0L
    private var lastReportedShotId = -1L

    private var cachedSceneTags: List<String> = emptyList()
    private var cachedObjects: List<Pair<RectF, String>> = emptyList()
    private var cachedFaces: List<RectF> = emptyList()

    private var frameCounter = 0

    // Photographic tags we actively prioritize
    private val prizedKeywords = mapOf(
        "neon" to "Neon",
        "night" to "Night Scene",
        "street" to "Street",
        "city" to "Cityscape",
        "building" to "Architecture",
        "architecture" to "Architecture",
        "sky" to "Sky",
        "sunset" to "Golden Hour",
        "sunrise" to "Golden Hour",
        "light" to "Light Play",
        "reflection" to "Reflection",
        "water" to "Reflection",
        "person" to "Portrait",
        "human" to "Portrait",
        "smile" to "Portrait",
        "car" to "Street Detail",
        "flower" to "Close-Up",
        "plant" to "Nature",
        "tree" to "Nature",
        "coffee" to "Lifestyle",
        "food" to "Food"
    )

    override fun analyze(imageProxy: ImageProxy) {
        val now = SystemClock.elapsedRealtime()
        // Thermal optimization: throttle to ~6.5 FPS (150ms interval)
        if (!isEnabled || now - lastAnalyzedMs < 150L || !isBusy.compareAndSet(false, true)) {
            imageProxy.close()
            return
        }
        lastAnalyzedMs = now
        frameCounter++

        val mediaImage = imageProxy.image
        if (mediaImage == null) {
            isBusy.set(false)
            imageProxy.close()
            return
        }

        val rotation = imageProxy.imageInfo.rotationDegrees
        val srcW = imageProxy.width
        val srcH = imageProxy.height
        val uprightW = if (rotation == 90 || rotation == 270) srcH else srcW
        val uprightH = if (rotation == 90 || rotation == 270) srcW else srcH

        // Step 1: Zero-allocation YUV saliency & horizon pass
        val yBuf = imageProxy.planes[0].buffer
        val uBuf = imageProxy.planes[1].buffer
        val vBuf = imageProxy.planes[2].buffer
        val yBytes = ByteArray(yBuf.remaining()).also { yBuf.duplicate().get(it) }
        val uBytes = ByteArray(uBuf.remaining()).also { uBuf.duplicate().get(it) }
        val vBytes = ByteArray(vBuf.remaining()).also { vBuf.duplicate().get(it) }

        val saliencySummary = saliencyAnalyzer.analyzeYuv(
            yPlane = yBytes,
            yRowStride = imageProxy.planes[0].rowStride,
            uPlane = uBytes,
            vPlane = vBytes,
            uvRowStride = imageProxy.planes[1].rowStride,
            uvPixelStride = imageProxy.planes[1].pixelStride,
            srcWidth = srcW,
            srcHeight = srcH,
            rotationDegrees = rotation
        )

        val horizonDeg = horizonDetector.detectHorizonAngleDeg(
            saliency = saliencyAnalyzer,
            sensorRollDeg = orientationSensor.rollDegrees
        )

        // Step 2: Run offline ML Kit detectors staggered slightly to avoid overheating
        val inputImage = InputImage.fromMediaImage(mediaImage, rotation)
        val runLabels = (frameCounter % 3 == 0)

        val objTask = objectDetector.process(inputImage)
        val faceTask = faceDetector.process(inputImage)
        val labelTask = if (runLabels) imageLabeler.process(inputImage) else null

        var pending = if (labelTask != null) 3 else 2

        fun onDetectorComplete() {
            pending--
            if (pending > 0) return

            updateState(
                saliencySummary = saliencySummary,
                horizonDeg = horizonDeg,
                nowMs = now
            )
            isBusy.set(false)
            imageProxy.close()
        }

        objTask
            .addOnSuccessListener { objects ->
                cachedObjects = objects.mapNotNull { obj ->
                    val rect = normalizeRect(obj.boundingBox, uprightW, uprightH)
                    if (rect.width() < 0.08f || rect.height() < 0.08f) return@mapNotNull null
                    val label = obj.labels.firstOrNull()?.text ?: "Subject"
                    rect to label
                }
            }
            .addOnCompleteListener { onDetectorComplete() }

        faceTask
            .addOnSuccessListener { faces ->
                cachedFaces = faces.map { face ->
                    val r = normalizeRect(face.boundingBox, uprightW, uprightH)
                    // Expand slightly upward & downward for pleasing head-and-shoulders framing
                    RectF(
                        (r.left - r.width() * 0.45f).coerceAtLeast(0.03f),
                        (r.top - r.height() * 0.35f).coerceAtLeast(0.04f),
                        (r.right + r.width() * 0.45f).coerceAtMost(0.97f),
                        (r.bottom + r.height() * 0.85f).coerceAtMost(0.96f)
                    )
                }
            }
            .addOnCompleteListener { onDetectorComplete() }

        labelTask
            ?.addOnSuccessListener { labels ->
                cachedSceneTags = labels
                    .sortedByDescending { it.confidence }
                    .take(5)
                    .map { it.text }
            }
            ?.addOnCompleteListener { onDetectorComplete() }
    }

    private fun updateState(
        saliencySummary: SaliencyAnalyzer.SaliencySummary,
        horizonDeg: Float,
        nowMs: Long
    ) {
        val current = _state.value
        val isLowLight = saliencySummary.avgLuma < 0.25f

        // Do not overwrite user's manual custom framing until cancelled/reset
        if (current.status == ShotFinderStatus.CUSTOM_FRAME) {
            _state.value = current.copy(
                horizonAngleDeg = horizonDeg,
                avgLuma = saliencySummary.avgLuma,
                isLowLight = isLowLight,
                faceBoxesNormalized = cachedFaces
            )
            return
        }

        // Build candidate frames from Faces, Objects, Saliency hotspots, and Symmetry
        val candidates = mutableListOf<SuggestedShot>()
        val prizedTag = findPrizedSceneLabel(cachedSceneTags, saliencySummary.hasNeonHighlight, isLowLight)

        // 1. Face / Portrait candidates
        cachedFaces.take(2).forEach { faceRect ->
            val sc = scorer.score(faceRect, saliencyAnalyzer, isFace = true)
            if (sc.total >= 0.44f) {
                candidates.add(
                    SuggestedShot(
                        id = shotIdCounter.incrementAndGet(),
                        rect = faceRect,
                        label = "Portrait",
                        source = "FACE",
                        recommendedZoomRatio = computeZoomForRect(faceRect, preferPortrait = true),
                        score = sc,
                        horizonAngleDeg = horizonDeg
                    )
                )
            }
        }

        // 2. ML Kit detected objects
        cachedObjects.take(3).forEach { (rect, rawLabel) ->
            val sc = scorer.score(rect, saliencyAnalyzer, isFace = false)
            if (sc.total >= 0.45f) {
                val niceLabel = if (rawLabel.equals("Fashion good", true)) "Style" else prizedTag ?: rawLabel
                candidates.add(
                    SuggestedShot(
                        id = shotIdCounter.incrementAndGet(),
                        rect = rect,
                        label = niceLabel,
                        source = "OBJECT",
                        recommendedZoomRatio = computeZoomForRect(rect, preferPortrait = false),
                        score = sc,
                        horizonAngleDeg = horizonDeg
                    )
                )
            }
        }

        // 3. Multi-cue visual saliency hotspots (neon, reflections, light pools, street details)
        saliencySummary.hotRegions.forEach { hotRect ->
            val sc = scorer.score(hotRect, saliencyAnalyzer, isFace = false)
            if (sc.total >= 0.48f) {
                val label = when {
                    saliencySummary.hasNeonHighlight -> "Neon"
                    sc.symmetry > 0.72f -> "Symmetry"
                    sc.leadingLines > 0.65f -> "Leading Lines"
                    prizedTag != null -> prizedTag
                    sc.lightContrast > 0.68f -> "Light & Shadow"
                    else -> "Strong Shot"
                }
                candidates.add(
                    SuggestedShot(
                        id = shotIdCounter.incrementAndGet(),
                        rect = hotRect,
                        label = label,
                        source = "SALIENCY",
                        recommendedZoomRatio = computeZoomForRect(hotRect, preferPortrait = false),
                        score = sc,
                        horizonAngleDeg = horizonDeg
                    )
                )
            }
        }

        // 4. Center architectural symmetry fallback shot
        val centerRect = RectF(0.18f, 0.20f, 0.82f, 0.80f)
        val centerScore = scorer.score(centerRect, saliencyAnalyzer, isFace = false)
        if (centerScore.symmetry > 0.70f && centerScore.total >= 0.50f) {
            candidates.add(
                SuggestedShot(
                    id = shotIdCounter.incrementAndGet(),
                    rect = centerRect,
                    label = "Symmetry",
                    source = "SYMMETRY",
                    recommendedZoomRatio = (minZoomRatio.coerceAtLeast(0.5f)).coerceAtMost(1.2f),
                    score = centerScore,
                    horizonAngleDeg = horizonDeg
                )
            )
        }

        val deduped = deduplicateCandidates(candidates).sortedByDescending { it.score.total }.take(4)

        if (deduped.isNotEmpty()) {
            val activeIdx = current.candidateIndex.coerceIn(0, deduped.lastIndex)
            val chosen = if (current.activeShot != null &&
                (current.status == ShotFinderStatus.FOUND || current.status == ShotFinderStatus.LOCKED)
            ) {
                // Smooth temporal stabilization to prevent jittering rectangle
                val matched = deduped.minByOrNull { rectDistance(it.rect, current.activeShot.rect) }
                val target = if (matched != null && rectDistance(matched.rect, current.activeShot.rect) < 0.22f) {
                    matched
                } else {
                    deduped[activeIdx]
                }
                target.copy(
                    id = current.activeShot.id,
                    rect = lerpRect(current.activeShot.rect, target.rect, 0.32f),
                    recommendedZoomRatio = current.activeShot.recommendedZoomRatio * 0.7f +
                        target.recommendedZoomRatio * 0.3f
                )
            } else {
                deduped[activeIdx]
            }

            if (current.status == ShotFinderStatus.LOOKING || current.status == ShotFinderStatus.FALLBACK_GUIDES) {
                lockStartMs = nowMs
                if (chosen.id != lastReportedShotId) {
                    lastReportedShotId = chosen.id
                    onShotNewlyFound(chosen)
                }
            }

            val settled = (nowMs - lockStartMs) >= 650L
            val nextStatus = if (settled) ShotFinderStatus.LOCKED else ShotFinderStatus.FOUND

            _state.value = ShotFinderUiState(
                status = nextStatus,
                statusText = "Found a shot",
                activeShot = chosen,
                candidates = deduped,
                candidateIndex = activeIdx,
                sceneTags = cachedSceneTags,
                faceBoxesNormalized = cachedFaces,
                horizonAngleDeg = horizonDeg,
                showFallbackGuides = false,
                avgLuma = saliencySummary.avgLuma,
                isLowLight = isLowLight,
                saliencyPeakX = saliencySummary.peakX,
                saliencyPeakY = saliencySummary.peakY
            )
        } else {
            // No good shot found -> after 4 seconds show subtle composition guides
            val elapsedMs = nowMs - searchStartMs
            val showGuides = elapsedMs >= 4_000L
            _state.value = ShotFinderUiState(
                status = if (showGuides) ShotFinderStatus.FALLBACK_GUIDES else ShotFinderStatus.LOOKING,
                statusText = "LOOKING...",
                activeShot = null,
                candidates = emptyList(),
                candidateIndex = 0,
                sceneTags = cachedSceneTags,
                faceBoxesNormalized = cachedFaces,
                horizonAngleDeg = horizonDeg,
                showFallbackGuides = showGuides,
                avgLuma = saliencySummary.avgLuma,
                isLowLight = isLowLight,
                saliencyPeakX = saliencySummary.peakX,
                saliencyPeakY = saliencySummary.peakY
            )
        }
    }

    /**
     * Cancels active suggestion and restarts the 4-second AI search cycle.
     */
    fun cancelSuggestion() {
        searchStartMs = SystemClock.elapsedRealtime()
        lockStartMs = 0L
        lastReportedShotId = -1L
        _state.value = _state.value.copy(
            status = ShotFinderStatus.LOOKING,
            statusText = "LOOKING...",
            activeShot = null,
            candidateIndex = 0,
            showFallbackGuides = false
        )
    }

    /**
     * Cycles to the next suggested composition when the user swipes on the viewfinder.
     */
    fun cycleNextSuggestion(): SuggestedShot? {
        val current = _state.value
        if (current.candidates.isEmpty()) return null
        val nextIdx = (current.candidateIndex + 1) % current.candidates.size
        val nextShot = current.candidates[nextIdx]
        lockStartMs = SystemClock.elapsedRealtime()
        _state.value = current.copy(
            status = ShotFinderStatus.FOUND,
            statusText = "Found a shot",
            activeShot = nextShot,
            candidateIndex = nextIdx,
            showFallbackGuides = false
        )
        onShotNewlyFound(nextShot)
        return nextShot
    }

    /**
     * Lets the user tap anywhere to create their own custom framing box.
     */
    fun setCustomFrame(centerXNorm: Float, centerYNorm: Float, halfW: Float = 0.22f, halfH: Float = 0.26f) {
        val rect = RectF(
            (centerXNorm - halfW).coerceIn(0.03f, 0.90f),
            (centerYNorm - halfH).coerceIn(0.05f, 0.88f),
            (centerXNorm + halfW).coerceIn(0.10f, 0.97f),
            (centerYNorm + halfH).coerceIn(0.12f, 0.95f)
        )
        val sc = scorer.score(rect, saliencyAnalyzer, isFace = false)
        val customShot = SuggestedShot(
            id = shotIdCounter.incrementAndGet(),
            rect = rect,
            label = "Custom Frame",
            source = "CUSTOM",
            recommendedZoomRatio = computeZoomForRect(rect, preferPortrait = false),
            score = sc,
            horizonAngleDeg = _state.value.horizonAngleDeg
        )
        _state.value = _state.value.copy(
            status = ShotFinderStatus.CUSTOM_FRAME,
            statusText = "Found a shot",
            activeShot = customShot,
            showFallbackGuides = false
        )
    }

    fun latestFaceBoxes(): List<RectF> = cachedFaces

    fun release() {
        runCatching { objectDetector.close() }
        runCatching { imageLabeler.close() }
        runCatching { faceDetector.close() }
    }

    private fun computeZoomForRect(rect: RectF, preferPortrait: Boolean): Float {
        val maxSpan = maxOf(rect.width(), rect.height()).coerceIn(0.22f, 0.95f)
        val desiredFill = if (preferPortrait) 0.68f else 0.72f
        val target = currentZoomRatio * (desiredFill / maxSpan)
        return target.coerceIn(minZoomRatio.coerceAtLeast(0.5f), maxZoomRatio.coerceAtMost(2.8f))
    }

    private fun findPrizedSceneLabel(tags: List<String>, hasNeon: Boolean, isLowLight: Boolean): String? {
        if (hasNeon && isLowLight) return "Neon Night"
        for (tag in tags) {
            val lower = tag.lowercase()
            for ((k, v) in prizedKeywords) {
                if (lower.contains(k)) return v
            }
        }
        return null
    }

    private fun deduplicateCandidates(list: List<SuggestedShot>): List<SuggestedShot> {
        val result = mutableListOf<SuggestedShot>()
        for (item in list.sortedByDescending { it.score.total }) {
            val overlaps = result.any { rectDistance(it.rect, item.rect) < 0.18f }
            if (!overlaps) result.add(item)
        }
        return result
    }

    private fun normalizeRect(box: Rect, w: Int, h: Int): RectF = RectF(
        (box.left.toFloat() / w).coerceIn(0f, 1f),
        (box.top.toFloat() / h).coerceIn(0f, 1f),
        (box.right.toFloat() / w).coerceIn(0f, 1f),
        (box.bottom.toFloat() / h).coerceIn(0f, 1f)
    )

    private fun rectDistance(a: RectF, b: RectF): Float =
        kotlin.math.hypot(a.centerX() - b.centerX(), a.centerY() - b.centerY())

    private fun lerpRect(a: RectF, b: RectF, t: Float): RectF = RectF(
        a.left + (b.left - a.left) * t,
        a.top + (b.top - a.top) * t,
        a.right + (b.right - a.right) * t,
        a.bottom + (b.bottom - a.bottom) * t
    )
}

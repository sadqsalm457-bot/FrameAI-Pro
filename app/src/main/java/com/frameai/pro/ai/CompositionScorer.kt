package com.frameai.pro.ai

import android.graphics.RectF
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.min

/**
 * Evaluates candidate shot rectangles across all 8 computational photography metrics:
 *  1. Rule of Thirds
 *  2. Golden Ratio (phi = 0.382 / 0.618)
 *  3. Symmetry (horizontal & vertical mirror balance)
 *  4. Leading Lines (gradient vectors converging toward subject)
 *  5. Subject Isolation (foreground vs surround saliency & edge drop-off)
 *  6. Light Contrast (local RMS dynamic range)
 *  7. Color Harmony (complementary / warm-cool chroma balance)
 *  8. Negative Space (low-texture breathing room around the focal box)
 */
class CompositionScorer {

    private val thirdPoints = arrayOf(
        0.333f to 0.333f,
        0.667f to 0.333f,
        0.333f to 0.667f,
        0.667f to 0.667f
    )

    private val phiPoints = arrayOf(
        0.382f to 0.382f,
        0.618f to 0.382f,
        0.382f to 0.618f,
        0.618f to 0.618f
    )

    fun score(
        rect: RectF,
        saliency: SaliencyAnalyzer,
        isFace: Boolean = false
    ): CompositionScore {
        val cx = rect.centerX()
        val cy = rect.centerY()

        val ruleOfThirds = scoreAnchorProximity(cx, cy, thirdPoints)
        val goldenRatio = scoreAnchorProximity(cx, cy, phiPoints)
        val symmetry = scoreSymmetry(rect, saliency)
        val leadingLines = scoreLeadingLines(cx, cy, saliency)
        val isolation = scoreSubjectIsolation(rect, saliency)
        val lightContrast = scoreLightContrast(rect, saliency)
        val colorHarmony = scoreColorHarmony(rect, saliency)
        val negativeSpace = scoreNegativeSpace(rect, saliency)

        val faceLift = if (isFace) 0.12f else 0f
        return CompositionScore(
            ruleOfThirds = (ruleOfThirds + faceLift).coerceIn(0f, 1f),
            goldenRatio = (goldenRatio + faceLift * 0.5f).coerceIn(0f, 1f),
            symmetry = symmetry,
            leadingLines = leadingLines,
            subjectIsolation = (isolation + faceLift).coerceIn(0f, 1f),
            lightContrast = lightContrast,
            colorHarmony = colorHarmony,
            negativeSpace = negativeSpace
        )
    }

    private fun scoreAnchorProximity(cx: Float, cy: Float, anchors: Array<Pair<Float, Float>>): Float {
        var minDist = 1f
        for ((ax, ay) in anchors) {
            val d = hypot(cx - ax, cy - ay)
            if (d < minDist) minDist = d
        }
        return (1f - minDist / 0.36f).coerceIn(0f, 1f)
    }

    private fun scoreSymmetry(rect: RectF, s: SaliencyAnalyzer): Float {
        val w = s.gridW
        val h = s.gridH
        val x0 = (rect.left * w).toInt().coerceIn(0, w - 2)
        val x1 = (rect.right * w).toInt().coerceIn(x0 + 2, w - 1)
        val y0 = (rect.top * h).toInt().coerceIn(0, h - 2)
        val y1 = (rect.bottom * h).toInt().coerceIn(y0 + 2, h - 1)
        val half = (x1 - x0) / 2
        if (half < 2) return 0f

        var diffSum = 0f
        var samples = 0
        for (y in y0 until y1 step 2) {
            val row = y * w
            for (dx in 0 until half step 2) {
                val left = s.luma[row + x0 + dx]
                val right = s.luma[row + x1 - dx]
                diffSum += abs(left - right)
                samples++
            }
        }
        val meanDiff = if (samples > 0) diffSum / samples else 1f
        return (1f - meanDiff * 3.1f).coerceIn(0f, 1f)
    }

    private fun scoreLeadingLines(cx: Float, cy: Float, s: SaliencyAnalyzer): Float {
        val w = s.gridW
        val h = s.gridH
        var aligned = 0f
        var total = 0f

        for (y in 2 until h - 2 step 2) {
            val ny = y.toFloat() / h
            for (x in 2 until w - 2 step 2) {
                val nx = x.toFloat() / w
                val idx = y * w + x
                val mag = s.gradMag[idx]
                if (mag < 0.22f) continue

                // Tangent direction along edge is perpendicular to gradient vector
                val tx = -s.gradY[idx]
                val ty = s.gradX[idx]
                val dirToSubjectX = cx - nx
                val dirToSubjectY = cy - ny
                val d = hypot(dirToSubjectX, dirToSubjectY)
                if (d < 0.14f) continue

                val edgeLen = hypot(tx, ty)
                if (edgeLen < 0.01f) continue
                val cosSim = abs((tx * dirToSubjectX + ty * dirToSubjectY) / (edgeLen * d))
                if (cosSim > 0.78f) aligned += mag
                total += mag
            }
        }
        if (total < 1f) return 0f
        return ((aligned / total) * 2.1f).coerceIn(0f, 1f)
    }

    private fun scoreSubjectIsolation(rect: RectF, s: SaliencyAnalyzer): Float {
        val insideSal = s.meanInRect(s.saliency, rect)
        val insideEdge = s.meanInRect(s.gradMag, rect)
        val expanded = RectF(
            (rect.left - 0.14f).coerceAtLeast(0f),
            (rect.top - 0.14f).coerceAtLeast(0f),
            (rect.right + 0.14f).coerceAtMost(1f),
            (rect.bottom + 0.14f).coerceAtMost(1f)
        )
        val outerEdge = s.meanInRect(s.gradMag, expanded)
        val pop = (insideSal - outerEdge * 0.65f + (insideEdge - outerEdge) * 0.6f)
        return (pop * 1.45f).coerceIn(0f, 1f)
    }

    private fun scoreLightContrast(rect: RectF, s: SaliencyAnalyzer): Float {
        val std = s.stdDevLumaInRect(rect)
        // Sweet spot around 0.20..0.34 RMS contrast
        return ((std - 0.06f) / 0.26f).coerceIn(0f, 1f)
    }

    private fun scoreColorHarmony(rect: RectF, s: SaliencyAnalyzer): Float {
        val w = s.gridW
        val h = s.gridH
        val x0 = (rect.left * w).toInt().coerceIn(0, w - 1)
        val x1 = (rect.right * w).toInt().coerceIn(x0 + 1, w)
        val y0 = (rect.top * h).toInt().coerceIn(0, h - 1)
        val y1 = (rect.bottom * h).toInt().coerceIn(y0 + 1, h)

        var warmWeight = 0f
        var coolWeight = 0f
        var satSum = 0f
        var n = 0

        for (y in y0 until y1 step 2) {
            val row = y * w
            for (x in x0 until x1 step 2) {
                val idx = row + x
                val c = s.chroma[idx]
                satSum += c
                n++
                if (c > 0.14f) {
                    val hue = Math.toDegrees(atan2(s.vGrid[idx].toDouble(), s.uGrid[idx].toDouble())).toFloat()
                    // V>0, U<0 warm red/amber/gold; V<0, U>0 cool cyan/teal/blue
                    if (hue in -15f..110f) warmWeight += c else coolWeight += c
                }
            }
        }
        val avgSat = if (n > 0) satSum / n else 0f
        val complementBalance = if (warmWeight + coolWeight > 0.1f) {
            val ratio = min(warmWeight, coolWeight) / (warmWeight + coolWeight)
            // Peaks at complementary ~50/50 split OR pleasing clean monochromatic
            (ratio * 2.2f).coerceIn(0f, 1f)
        } else 0.55f

        return (avgSat * 0.45f + complementBalance * 0.55f).coerceIn(0f, 1f)
    }

    private fun scoreNegativeSpace(rect: RectF, s: SaliencyAnalyzer): Float {
        val area = (rect.width() * rect.height()).coerceIn(0.05f, 1f)
        // Ideal focal area leaves 45%–82% breathing room
        val areaScore = when {
            area in 0.12f..0.48f -> 1f
            area < 0.12f -> area / 0.12f
            else -> ((1f - area) / 0.52f).coerceIn(0f, 1f)
        }
        val globalEdge = s.meanInRect(s.gradMag, RectF(0f, 0f, 1f, 1f))
        val subjectEdge = s.meanInRect(s.gradMag, rect)
        val calmScore = ((subjectEdge - globalEdge * 0.5f) * 2.4f + 0.35f).coerceIn(0f, 1f)
        return (areaScore * 0.6f + calmScore * 0.4f).coerceIn(0f, 1f)
    }
}

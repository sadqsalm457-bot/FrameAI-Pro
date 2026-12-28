package com.frameai.pro.ai

import kotlin.math.abs
import kotlin.math.atan2

/**
 * Fuses device gravity sensor roll angle with dominant image-space edge orientation
 * (Sobel gradient histogram) to detect tilted horizons reliably outdoors and indoors.
 */
class HorizonDetector {
    private val binCount = 36 // -18° .. +18° in 1° steps
    private val hist = FloatArray(binCount)

    fun detectHorizonAngleDeg(
        saliency: SaliencyAnalyzer,
        sensorRollDeg: Float
    ): Float {
        hist.fill(0f)
        val w = saliency.gridW
        val h = saliency.gridH

        // Sample middle 60% vertical band where horizons typically lie
        val yStart = (h * 0.2f).toInt()
        val yEnd = (h * 0.8f).toInt()
        var strongEdges = 0

        for (y in yStart until yEnd) {
            val row = y * w
            for (x in 1 until w - 1) {
                val idx = row + x
                val mag = saliency.gradMag[idx]
                if (mag < 0.28f) continue
                val gx = saliency.gradX[idx]
                val gy = saliency.gradY[idx]
                // Horizon edges have dominant vertical gradient (gx ≈ 0, |gy| high)
                if (abs(gy) > abs(gx) * 1.5f) {
                    val angleDeg = Math.toDegrees(atan2(-gx.toDouble(), gy.toDouble())).toFloat()
                    if (angleDeg in -17.5f..17.5f) {
                        val bin = (angleDeg + 18f).toInt().coerceIn(0, binCount - 1)
                        hist[bin] += mag
                        strongEdges++
                    }
                }
            }
        }

        if (strongEdges < 24) {
            return sensorRollDeg.coerceIn(-45f, 45f)
        }

        var bestBin = binCount / 2
        var bestWeight = 0f
        for (i in 0 until binCount) {
            if (hist[i] > bestWeight) {
                bestWeight = hist[i]
                bestBin = i
            }
        }

        val visualAngle = (bestBin - 18f)
        // Only trust visual horizon when it agrees reasonably with gravity sensor
        return if (abs(visualAngle - sensorRollDeg) < 10f) {
            sensorRollDeg * 0.65f + visualAngle * 0.35f
        } else {
            sensorRollDeg
        }.coerceIn(-45f, 45f)
    }
}

package com.frameai.pro.processing

import android.content.Context
import android.graphics.Bitmap
import android.graphics.RectF
import com.frameai.pro.core.model.AspectRatioOption
import com.frameai.pro.core.model.CameraMode
import com.frameai.pro.core.model.FilmLook
import com.frameai.pro.gl.FilmLookCatalog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sqrt

/**
 * Full-resolution post-capture computational photography pipeline.
 *
 * Stages:
 *  1. Aspect-ratio center crop (matches viewfinder crop exactly)
 *  2. YCbCr skin-tone protection mask fused with ML Kit detected face boxes
 *     (ensures natural faces with zero plastic over-smoothing)
 *  3. Edge-preserving bilateral/guided denoise (stronger in shadows/sky, gentle on edges & skin)
 *  4. Dynamic range recovery & local tone mapping (shadow lift + filmic highlight shoulder)
 *  5. Auto white balance / gentle color harmony correction
 *  6. Halo-free luminance unsharp-mask sharpening (attenuated on skin & deep noise)
 *  7. Identical 3D LUT film look grading at 0..100% intensity + organic grain + optical vignette
 */
class ImageProcessingPipeline(private val context: Context) {

    data class PipelineOptions(
        val mode: CameraMode,
        val look: FilmLook,
        val filterIntensity: Float,
        val aspectRatio: AspectRatioOption,
        val faceBoxesNormalized: List<RectF> = emptyList(),
        val isLowLight: Boolean = false
    )

    suspend fun process(source: Bitmap, options: PipelineOptions): Bitmap =
        withContext(Dispatchers.Default) {
            val cropped = cropToAspect(source, options.aspectRatio)
            val w = cropped.width
            val h = cropped.height
            val pixelCount = w * h

            val pixels = IntArray(pixelCount)
            cropped.getPixels(pixels, 0, w, 0, 0, w, h)

            // Allocate normalized RGB + luma working arrays
            val rArr = FloatArray(pixelCount)
            val gArr = FloatArray(pixelCount)
            val bArr = FloatArray(pixelCount)
            val lumaArr = FloatArray(pixelCount)
            val skinMask = FloatArray(pixelCount)

            var rSum = 0.0
            var gSum = 0.0
            var bSum = 0.0
            var lumSum = 0.0

            val faceRectsPx = options.faceBoxesNormalized.map { rf ->
                RectF(rf.left * w, rf.top * h, rf.right * w, rf.bottom * h)
            }

            // Unpack & compute skin protection mask
            for (i in 0 until pixelCount) {
                val c = pixels[i]
                val r = ((c ushr 16) and 0xFF) / 255f
                val g = ((c ushr 8) and 0xFF) / 255f
                val b = (c and 0xFF) / 255f
                rArr[i] = r
                gArr[i] = g
                bArr[i] = b
                val lum = 0.2126f * r + 0.7152f * g + 0.0722f * b
                lumaArr[i] = lum
                rSum += r
                gSum += g
                bSum += b
                lumSum += lum

                // YCbCr skin locus (fast, reliable across warm/olive/deep skin tones)
                val cb = 128f - 0.168736f * (r * 255f) - 0.331264f * (g * 255f) + 0.5f * (b * 255f)
                val cr = 128f + 0.5f * (r * 255f) - 0.418688f * (g * 255f) - 0.081312f * (b * 255f)
                val ycbcrSkin = if (cb in 77f..127f && cr in 133f..173f && lum > 0.12f) 0.85f else 0f

                val py = (i / w).toFloat()
                val px = (i % w).toFloat()
                val inFace = faceRectsPx.any { it.contains(px, py) }
                skinMask[i] = if (inFace) max(ycbcrSkin, 0.92f) else ycbcrSkin
            }

            val avgLuma = (lumSum / pixelCount).toFloat().coerceIn(0.01f, 0.99f)
            val avgR = (rSum / pixelCount).toFloat().coerceAtLeast(0.01f)
            val avgG = (gSum / pixelCount).toFloat().coerceAtLeast(0.01f)
            val avgB = (bSum / pixelCount).toFloat().coerceAtLeast(0.01f)

            // Gentle gray-world color balance (only 18% strength so intentional sunsets/neon stay authentic)
            val grayTarget = (avgR + avgG + avgB) / 3f
            val wbR = (1f + ((grayTarget / avgR) - 1f) * 0.18f).coerceIn(0.92f, 1.08f)
            val wbG = (1f + ((grayTarget / avgG) - 1f) * 0.12f).coerceIn(0.95f, 1.05f)
            val wbB = (1f + ((grayTarget / avgB) - 1f) * 0.18f).coerceIn(0.92f, 1.08f)

            // Parameters tuned by shooting mode
            val shadowLift = when {
                options.mode == CameraMode.NIGHT || options.isLowLight -> 0.42f
                avgLuma < 0.36f -> 0.28f
                else -> 0.14f
            }
            val denoiseStrength = when {
                options.mode == CameraMode.NIGHT || options.isLowLight -> 0.65f
                options.mode == CameraMode.PRO -> 0.18f
                else -> 0.32f
            }
            val sharpenStrength = when {
                options.mode == CameraMode.PORTRAIT -> 0.26f
                options.mode == CameraMode.PRO -> 0.22f
                else -> 0.38f
            }

            // Stage 2: Fast 3x3 edge-preserving luminance blur for denoise + unsharp mask
            val smoothLuma = FloatArray(pixelCount)
            for (y in 0 until h) {
                val yOff = y * w
                val yUp = max(0, y - 1) * w
                val yDn = min(h - 1, y + 1) * w
                for (x in 0 until w) {
                    val idx = yOff + x
                    val xL = max(0, x - 1)
                    val xR = min(w - 1, x + 1)
                    val center = lumaArr[idx]
                    val rangeSigma = if (options.isLowLight) 0.085f else 0.055f
                    val inv2Sig2 = 1f / (2f * rangeSigma * rangeSigma)

                    var sum = center
                    var wSum = 1f

                    val n1 = lumaArr[yUp + x]
                    val n2 = lumaArr[yDn + x]
                    val n3 = lumaArr[yOff + xL]
                    val n4 = lumaArr[yOff + xR]

                    val d1 = n1 - center; val wt1 = exp(-d1 * d1 * inv2Sig2)
                    val d2 = n2 - center; val wt2 = exp(-d2 * d2 * inv2Sig2)
                    val d3 = n3 - center; val wt3 = exp(-d3 * d3 * inv2Sig2)
                    val d4 = n4 - center; val wt4 = exp(-d4 * d4 * inv2Sig2)

                    sum += n1 * wt1 + n2 * wt2 + n3 * wt3 + n4 * wt4
                    wSum += wt1 + wt2 + wt3 + wt4
                    smoothLuma[idx] = sum / wSum
                }
            }

            val lut = FilmLookCatalog.getLut(context, options.look)
            val useLut = !options.look.isBypass && lut != null && options.filterIntensity > 0.005f
            val intensity = options.filterIntensity.coerceIn(0f, 1f)
            val lutOut = FloatArray(3)
            val grainAmt = options.look.grainAmount * intensity
            val vigAmt = options.look.vignetteAmount * intensity
            val halfW = w * 0.5f
            val halfH = h * 0.5f
            val invRad2 = 1f / (halfW * halfW + halfH * halfH)

            // Stages 3..7 fused into a single memory-friendly pass
            for (y in 0 until h) {
                val dy = (y - halfH)
                val rowOff = y * w
                for (x in 0 until w) {
                    val idx = rowOff + x
                    val origL = lumaArr[idx]
                    val smL = smoothLuma[idx]
                    val skin = skinMask[idx]

                    // Skin protection: never over-smooth faces or push harsh sharpening on skin
                    val effectiveDenoise = denoiseStrength * (1f - skin * 0.72f) * (1f - origL * 0.45f)
                    val denoisedL = origL + (smL - origL) * effectiveDenoise

                    // Local tone mapping: shadow lift + soft highlight recovery
                    val lifted = if (denoisedL < 0.45f) {
                        val factor = (1f - denoisedL / 0.45f)
                        denoisedL + factor * factor * shadowLift * 0.14f
                    } else if (denoisedL > 0.78f) {
                        // Gentle filmic shoulder highlight roll-off
                        val excess = (denoisedL - 0.78f) / 0.22f
                        0.78f + (1f - exp(-excess * 1.35f)) * 0.22f
                    } else denoisedL

                    // Unsharp mask detail recovery (halo-clamped & skin-protected)
                    val detail = (origL - smL).coerceIn(-0.08f, 0.08f)
                    val effectiveSharpen = sharpenStrength * (1f - skin * 0.65f)
                    val finalL = (lifted + detail * effectiveSharpen).coerceIn(0f, 1f)

                    val ratio = if (origL > 0.008f) (finalL / origL).coerceIn(0.45f, 1.85f) else 1f
                    // Color correction reduced slightly on skin to avoid shifting flesh tones
                    val wbBlend = 1f - skin * 0.60f
                    var r = (rArr[idx] * ratio * (1f + (wbR - 1f) * wbBlend)).coerceIn(0f, 1f)
                    var g = (gArr[idx] * ratio * (1f + (wbG - 1f) * wbBlend)).coerceIn(0f, 1f)
                    var b = (bArr[idx] * ratio * (1f + (wbB - 1f) * wbBlend)).coerceIn(0f, 1f)

                    // Apply exact same 3D LUT film look as OpenGL ES 3.0 live preview
                    if (useLut && lut != null) {
                        lut.sampleTrilinear(r, g, b, lutOut)
                        r += (lutOut[0] - r) * intensity
                        g += (lutOut[1] - g) * intensity
                        b += (lutOut[2] - b) * intensity
                    }

                    // Organic analog film grain weighted toward midtones
                    if (grainAmt > 0.001f) {
                        val l = 0.2126f * r + 0.7152f * g + 0.0722f * b
                        val midW = 4f * l * (1f - l)
                        val hash = fastNoise(x, y)
                        val delta = hash * grainAmt * (0.45f + 0.55f * midW)
                        r = (r + delta).coerceIn(0f, 1f)
                        g = (g + delta).coerceIn(0f, 1f)
                        b = (b + delta).coerceIn(0f, 1f)
                    }

                    // Subtle optical lens vignette
                    if (vigAmt > 0.001f) {
                        val dx = (x - halfW)
                        val distNorm = (dx * dx + dy * dy) * invRad2
                        val vig = (1f - (distNorm * distNorm) * vigAmt).coerceIn(0.45f, 1f)
                        r *= vig
                        g *= vig
                        b *= vig
                    }

                    val ri = (r * 255f).toInt().coerceIn(0, 255)
                    val gi = (g * 255f).toInt().coerceIn(0, 255)
                    val bi = (b * 255f).toInt().coerceIn(0, 255)
                    pixels[idx] = (0xFF shl 24) or (ri shl 16) or (gi shl 8) or bi
                }
            }

            val output = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            output.setPixels(pixels, 0, w, 0, 0, w, h)
            if (cropped !== source) cropped.recycle()
            output
        }

    private fun cropToAspect(src: Bitmap, aspect: AspectRatioOption): Bitmap {
        val targetRatio = aspect.ratio
        val w = src.width
        val h = src.height
        val srcRatio = w.toFloat() / h.toFloat()
        if (abs(srcRatio - targetRatio) < 0.015f) return src

        return if (srcRatio > targetRatio) {
            val cropW = (h * targetRatio).toInt().coerceAtMost(w)
            val xOff = (w - cropW) / 2
            Bitmap.createBitmap(src, xOff, 0, cropW, h)
        } else {
            val cropH = (w / targetRatio).toInt().coerceAtMost(h)
            val yOff = (h - cropH) / 2
            Bitmap.createBitmap(src, 0, yOff, w, cropH)
        }
    }

    private fun fastNoise(x: Int, y: Int): Float {
        var h = x * 374761393 + y * 668265263
        h = (h xor (h ushr 13)) * 1274126177
        h = h xor (h ushr 16)
        return ((h and 0xFFFF) / 32767.5f) - 1f
    }
}

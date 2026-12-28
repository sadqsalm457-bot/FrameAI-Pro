package com.frameai.pro.gl

import android.content.Context
import java.io.BufferedReader
import java.io.InputStreamReader
import kotlin.math.roundToInt

/**
 * Holds a 3D LUT in both RGBA byte format (for OpenGL ES 3.0 GL_TEXTURE_3D)
 * and normalized float RGB format (for precision full-res CPU trilinear interpolation).
 */
class Lut3D(
    val size: Int,
    val rgbFloat: FloatArray // length = size * size * size * 3
) {
    /**
     * Converts packed float RGB (0..1) into RGBA8 ByteArray ordered (R fastest, G, B slowest)
     * as expected by GLES30.glTexImage3D.
     */
    fun toRgba8Bytes(): ByteArray {
        val count = size * size * size
        val out = ByteArray(count * 4)
        for (i in 0 until count) {
            val r = (rgbFloat[i * 3].coerceIn(0f, 1f) * 255f).roundToInt().toByte()
            val g = (rgbFloat[i * 3 + 1].coerceIn(0f, 1f) * 255f).roundToInt().toByte()
            val b = (rgbFloat[i * 3 + 2].coerceIn(0f, 1f) * 255f).roundToInt().toByte()
            out[i * 4] = r
            out[i * 4 + 1] = g
            out[i * 4 + 2] = b
            out[i * 4 + 3] = 255.toByte()
        }
        return out
    }

    /**
     * Trilinear interpolation identical to GPU hardware sampler3D lookup.
     */
    fun sampleTrilinear(r: Float, g: Float, b: Float, out: FloatArray) {
        val maxIdx = size - 1
        val rf = r.coerceIn(0f, 1f) * maxIdx
        val gf = g.coerceIn(0f, 1f) * maxIdx
        val bf = b.coerceIn(0f, 1f) * maxIdx

        val r0 = rf.toInt().coerceIn(0, maxIdx)
        val g0 = gf.toInt().coerceIn(0, maxIdx)
        val b0 = bf.toInt().coerceIn(0, maxIdx)
        val r1 = (r0 + 1).coerceAtMost(maxIdx)
        val g1 = (g0 + 1).coerceAtMost(maxIdx)
        val b1 = (b0 + 1).coerceAtMost(maxIdx)

        val dr = rf - r0
        val dg = gf - g0
        val db = bf - b0

        val s2 = size * size
        fun idx(ri: Int, gi: Int, bi: Int) = (bi * s2 + gi * size + ri) * 3

        val i000 = idx(r0, g0, b0)
        val i100 = idx(r1, g0, b0)
        val i010 = idx(r0, g1, b0)
        val i110 = idx(r1, g1, b0)
        val i001 = idx(r0, g0, b1)
        val i101 = idx(r1, g0, b1)
        val i011 = idx(r0, g1, b1)
        val i111 = idx(r1, g1, b1)

        for (c in 0..2) {
            val c00 = rgbFloat[i000 + c] + (rgbFloat[i100 + c] - rgbFloat[i000 + c]) * dr
            val c10 = rgbFloat[i010 + c] + (rgbFloat[i110 + c] - rgbFloat[i010 + c]) * dr
            val c01 = rgbFloat[i001 + c] + (rgbFloat[i101 + c] - rgbFloat[i001 + c]) * dr
            val c11 = rgbFloat[i011 + c] + (rgbFloat[i111 + c] - rgbFloat[i011 + c]) * dr
            val c0 = c00 + (c10 - c00) * dg
            val c1 = c01 + (c11 - c01) * dg
            out[c] = (c0 + (c1 - c0) * db).coerceIn(0f, 1f)
        }
    }
}

/**
 * Parses standard Adobe .cube 3D LUT files stored in app assets.
 */
object CubeLutLoader {
    fun loadFromAssets(context: Context, assetPath: String): Lut3D? = runCatching {
        context.assets.open(assetPath).use { stream ->
            BufferedReader(InputStreamReader(stream)).use { reader ->
                var size = 0
                val values = ArrayList<Float>(17 * 17 * 17 * 3)
                var line: String?
                while (reader.readLine().also { line = it } != null) {
                    val trimmed = line!!.trim()
                    if (trimmed.isEmpty() || trimmed.startsWith("#")) continue
                    when {
                        trimmed.startsWith("TITLE") ||
                            trimmed.startsWith("DOMAIN_MIN") ||
                            trimmed.startsWith("DOMAIN_MAX") ||
                            trimmed.startsWith("LUT_1D_SIZE") -> continue
                        trimmed.startsWith("LUT_3D_SIZE") -> {
                            size = trimmed.split(Regex("\\s+")).last().toInt()
                        }
                        else -> {
                            val parts = trimmed.split(Regex("\\s+"))
                            if (parts.size >= 3) {
                                values.add(parts[0].toFloat())
                                values.add(parts[1].toFloat())
                                values.add(parts[2].toFloat())
                            }
                        }
                    }
                }
                if (size < 2 || values.size != size * size * size * 3) return@use null
                val arr = FloatArray(values.size)
                for (i in values.indices) arr[i] = values[i]
                Lut3D(size, arr)
            }
        }
    }.getOrNull()
}

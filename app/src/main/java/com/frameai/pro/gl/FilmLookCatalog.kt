package com.frameai.pro.gl

import android.content.Context
import com.frameai.pro.core.model.FilmCategory
import com.frameai.pro.core.model.FilmLook
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.PI
import kotlin.math.max
import kotlin.math.sin

/**
 * Complete catalog of 22 authentic film & cinema 3D LUT looks (+ Original bypass).
 * Uses bundled Adobe .cube assets where specified and generates mathematically
 * accurate 17×17×17 3D LUTs on-demand for instant startup and minimal APK size.
 */
object FilmLookCatalog {

    private const val PROCEDURAL_LUT_SIZE = 17
    private val cache = ConcurrentHashMap<String, Lut3D>()

    val allLooks: List<FilmLook> = listOf(
        FilmLook("original", "Original", "RAW", FilmCategory.NATURAL, "Unfiltered natural sensor render", 0xFF8E8E93, isBypass = true, grainAmount = 0f, vignetteAmount = 0f),
        FilmLook("portra_400", "Kodak Portra 400", "P400", FilmCategory.PORTRAIT, "Warm skin tones, soft lifted shadows", 0xFFE5B887, cubeAssetPath = "luts/kodak_portra_400.cube", grainAmount = 0.024f, vignetteAmount = 0.12f),
        FilmLook("portra_800", "Kodak Portra 800", "P800", FilmCategory.PORTRAIT, "Rich golden push for dusk portraits", 0xFFDF9E63, grainAmount = 0.036f, vignetteAmount = 0.16f),
        FilmLook("gold_200", "Kodak Gold 200", "G200", FilmCategory.NATURAL, "Nostalgic sunlit amber nostalgia", 0xFFF2C14E, grainAmount = 0.028f, vignetteAmount = 0.14f),
        FilmLook("ektar_100", "Kodak Ektar 100", "EK100", FilmCategory.NATURAL, "Ultra-vivid daylight punch", 0xFFEF6C4C, grainAmount = 0.015f, vignetteAmount = 0.16f),
        FilmLook("trix_400", "Kodak Tri-X 400", "TX400", FilmCategory.BW, "Gritty classic documentary monochrome", 0xFFB0B0B5, grainAmount = 0.052f, vignetteAmount = 0.24f, isMonochrome = true),
        FilmLook("fuji_400h", "Fujifilm 400H", "400H", FilmCategory.PORTRAIT, "Airy pastel greens & clean highlights", 0xFF7EC4A8, grainAmount = 0.022f, vignetteAmount = 0.10f),
        FilmLook("fuji_velvia", "Fujifilm Velvia 50", "VEL50", FilmCategory.NATURAL, "Deep emerald & magenta landscape slide", 0xFF3E9E75, grainAmount = 0.014f, vignetteAmount = 0.18f),
        FilmLook("classic_chrome", "Classic Chrome", "CCHR", FilmCategory.COLOR, "Muted editorial reportage palette", 0xFF7B8E9B, grainAmount = 0.026f, vignetteAmount = 0.18f),
        FilmLook("cinestill_800t", "CineStill 800T", "800T", FilmCategory.NIGHT, "Tungsten night neon + red halation", 0xFFFF5A36, cubeAssetPath = "luts/cinestill_800t.cube", grainAmount = 0.038f, vignetteAmount = 0.22f, halationAmount = 0.34f),
        FilmLook("cinestill_50d", "CineStill 50D", "50D", FilmCategory.COLOR, "Fine-grain motion picture daylight", 0xFF6AB1D7, grainAmount = 0.018f, vignetteAmount = 0.14f, halationAmount = 0.12f),
        FilmLook("leica_mono", "Leica Monochrome", "MONO", FilmCategory.BW, "Deep silver shadows, sculpted midtones", 0xFFE5E5EA, grainAmount = 0.022f, vignetteAmount = 0.26f, isMonochrome = true),
        FilmLook("ilford_hp5", "Ilford HP5 Plus", "HP5", FilmCategory.BW, "Wide-latitude smooth street B&W", 0xFF98989D, grainAmount = 0.042f, vignetteAmount = 0.18f, isMonochrome = true),
        FilmLook("teal_orange", "Teal & Orange", "T&O", FilmCategory.COLOR, "Blockbuster cyan shadows, warm skin", 0xFF2EC4B6, grainAmount = 0.020f, vignetteAmount = 0.20f),
        FilmLook("moody_street", "Moody Street", "MOOD", FilmCategory.NIGHT, "Desaturated urban grit & deep blacks", 0xFF5D737E, grainAmount = 0.034f, vignetteAmount = 0.28f),
        FilmLook("golden_hour", "Golden Hour", "GOLD", FilmCategory.NATURAL, "Warm low-sun amber radiance", 0xFFFFB703, grainAmount = 0.020f, vignetteAmount = 0.14f),
        FilmLook("clean_portrait", "Clean Portrait", "SKIN", FilmCategory.PORTRAIT, "Bright neutral whites, true skin tones", 0xFFF4C2C2, grainAmount = 0.010f, vignetteAmount = 0.08f),
        FilmLook("vintage_90s", "Vintage 90s", "90S", FilmCategory.NATURAL, "Faded matte black, soft cyan-green cast", 0xFFC59B6D, grainAmount = 0.046f, vignetteAmount = 0.24f),
        FilmLook("tokyo_neon", "Tokyo Neon", "NEON", FilmCategory.NIGHT, "Electric magenta/cyan night reflections", 0xFFFF2D95, grainAmount = 0.030f, vignetteAmount = 0.22f, halationAmount = 0.24f),
        FilmLook("nordic_minimal", "Nordic Minimal", "NORD", FilmCategory.COLOR, "Crisp cool slate & desaturated warmth", 0xFF94A8B8, grainAmount = 0.016f, vignetteAmount = 0.12f),
        FilmLook("desert_warm", "Desert Warm", "SAND", FilmCategory.NATURAL, "Terracotta shadows & warm linen sky", 0xFFD9824C, grainAmount = 0.024f, vignetteAmount = 0.16f),
        FilmLook("bleach_bypass", "Bleach Bypass", "BLCH", FilmCategory.COLOR, "High-contrast silver retention look", 0xFF6C757D, grainAmount = 0.040f, vignetteAmount = 0.26f),
        FilmLook("emerald_night", "Emerald Night", "EMRLD", FilmCategory.NIGHT, "Wong Kar-wai emerald shadows & amber", 0xFF1B998B, grainAmount = 0.035f, vignetteAmount = 0.24f, halationAmount = 0.18f)
    )

    fun getLut(context: Context, look: FilmLook): Lut3D? {
        if (look.isBypass) return null
        cache[look.id]?.let { return it }

        val loaded = look.cubeAssetPath?.let { path ->
            CubeLutLoader.loadFromAssets(context, path)
        } ?: buildProceduralLut(look.id)

        cache[look.id] = loaded
        return loaded
    }

    private fun sCurve(x: Float, contrast: Float): Float {
        val v = 0.5f + (x - 0.5f) * (1f + contrast) - 0.055f * contrast * sin(2.0 * PI * x).toFloat()
        return v.coerceIn(0f, 1f)
    }

    private fun luma(r: Float, g: Float, b: Float): Float = 0.2126f * r + 0.7152f * g + 0.0722f * b

    private fun buildProceduralLut(id: String): Lut3D {
        val n = PROCEDURAL_LUT_SIZE
        val data = FloatArray(n * n * n * 3)
        var ptr = 0

        for (bi in 0 until n) {
            val bIn = bi.toFloat() / (n - 1)
            for (gi in 0 until n) {
                val gIn = gi.toFloat() / (n - 1)
                for (ri in 0 until n) {
                    val rIn = ri.toFloat() / (n - 1)
                    val (ro, go, bo) = transformPixel(id, rIn, gIn, bIn)
                    data[ptr++] = ro.coerceIn(0f, 1f)
                    data[ptr++] = go.coerceIn(0f, 1f)
                    data[ptr++] = bo.coerceIn(0f, 1f)
                }
            }
        }
        return Lut3D(n, data)
    }

    private fun transformPixel(id: String, r0: Float, g0: Float, b0: Float): Triple<Float, Float, Float> {
        var r = r0
        var g = g0
        var b = b0
        val lum0 = luma(r, g, b)
        val sh = max(0f, 0.5f - lum0) * 2f
        val hi = max(0f, lum0 - 0.5f) * 2f

        when (id) {
            "portra_800" -> {
                r = sCurve(r, 0.12f) * 1.04f + 0.025f
                g = sCurve(g, 0.10f) * 1.00f + 0.018f
                b = sCurve(b, 0.08f) * 0.90f + 0.028f
                r += 0.03f * hi
                b -= 0.025f * hi
            }
            "gold_200" -> {
                r = sCurve(r, 0.15f) * 1.05f + 0.01f
                g = sCurve(g, 0.12f) * 1.02f + 0.008f
                b = sCurve(b, 0.10f) * 0.86f + 0.015f
                r += 0.03f * sh
                g += 0.015f * sh
            }
            "ektar_100" -> {
                r = sCurve(r, 0.24f)
                g = sCurve(g, 0.22f)
                b = sCurve(b, 0.24f)
                val l = luma(r, g, b)
                r = l + (r - l) * 1.28f
                g = l + (g - l) * 1.22f
                b = l + (b - l) * 1.24f
            }
            "trix_400" -> {
                val bw = sCurve(0.299f * r + 0.587f * g + 0.114f * b, 0.34f)
                val matte = bw * 0.95f + 0.025f
                r = matte; g = matte; b = matte
            }
            "fuji_400h" -> {
                r = sCurve(r, 0.06f) * 0.98f + 0.028f
                g = sCurve(g, 0.07f) * 1.02f + 0.032f
                b = sCurve(b, 0.06f) * 1.01f + 0.035f
                g += 0.024f * sh
                b += 0.022f * sh
                val l = luma(r, g, b)
                r = l + (r - l) * 0.90f
                g = l + (g - l) * 0.92f
                b = l + (b - l) * 0.90f
            }
            "fuji_velvia" -> {
                r = sCurve(r, 0.28f)
                g = sCurve(g, 0.26f)
                b = sCurve(b, 0.28f)
                val l = luma(r, g, b)
                r = l + (r - l) * 1.32f
                g = l + (g - l) * 1.30f
                b = l + (b - l) * 1.26f
                g += 0.015f
            }
            "classic_chrome" -> {
                r = sCurve(r, 0.18f)
                g = sCurve(g, 0.18f)
                b = sCurve(b, 0.16f)
                val l = luma(r, g, b)
                r = l + (r - l) * 0.74f
                g = l + (g - l) * 0.78f
                b = l + (b - l) * 0.72f
                b += 0.025f * sh
                r += 0.018f * hi
            }
            "cinestill_50d" -> {
                r = sCurve(r, 0.14f) * 1.02f + 0.012f
                g = sCurve(g, 0.13f) * 1.01f + 0.014f
                b = sCurve(b, 0.14f) * 1.02f + 0.020f
                b += 0.03f * sh
                r += 0.028f * hi
            }
            "leica_mono" -> {
                val base = 0.24f * r + 0.62f * g + 0.14f * b
                val sculpted = sCurve(base, 0.42f)
                r = sculpted; g = sculpted; b = sculpted
            }
            "ilford_hp5" -> {
                val base = 0.27f * r + 0.59f * g + 0.14f * b
                val soft = sCurve(base, 0.20f) * 0.92f + 0.045f
                r = soft; g = soft; b = soft
            }
            "teal_orange" -> {
                r = sCurve(r, 0.18f)
                g = sCurve(g, 0.16f)
                b = sCurve(b, 0.18f)
                r += -0.06f * sh + 0.075f * hi
                g += 0.02f * sh + 0.015f * hi
                b += 0.085f * sh - 0.065f * hi
            }
            "moody_street" -> {
                r = sCurve(r, 0.26f)
                g = sCurve(g, 0.24f)
                b = sCurve(b, 0.24f)
                val l = luma(r, g, b)
                r = l + (r - l) * 0.68f - 0.015f * sh
                g = l + (g - l) * 0.72f + 0.008f * sh
                b = l + (b - l) * 0.78f + 0.035f * sh
            }
            "golden_hour" -> {
                r = sCurve(r, 0.10f) * 1.07f + 0.015f
                g = sCurve(g, 0.09f) * 1.01f + 0.010f
                b = sCurve(b, 0.08f) * 0.84f
                r += 0.045f * hi
                g += 0.02f * hi
            }
            "clean_portrait" -> {
                r = sCurve(r, 0.05f) * 1.02f + 0.012f
                g = sCurve(g, 0.05f) * 1.01f + 0.012f
                b = sCurve(b, 0.05f) * 1.00f + 0.015f
                val l = luma(r, g, b)
                r = l + (r - l) * 0.96f
                g = l + (g - l) * 0.95f
                b = l + (b - l) * 0.96f
            }
            "vintage_90s" -> {
                r = sCurve(r, 0.08f) * 0.92f + 0.055f
                g = sCurve(g, 0.06f) * 0.91f + 0.058f
                b = sCurve(b, 0.05f) * 0.86f + 0.068f
                r += 0.03f * hi
                b -= 0.02f * hi
                val l = luma(r, g, b)
                r = l + (r - l) * 0.84f
                g = l + (g - l) * 0.82f
                b = l + (b - l) * 0.78f
            }
            "tokyo_neon" -> {
                r = sCurve(r, 0.24f)
                g = sCurve(g, 0.20f)
                b = sCurve(b, 0.24f)
                r += 0.05f * hi - 0.02f * sh
                g += -0.02f * hi + 0.025f * sh
                b += 0.07f * sh + 0.045f * hi
                val l = luma(r, g, b)
                r = l + (r - l) * 1.24f
                g = l + (g - l) * 1.12f
                b = l + (b - l) * 1.30f
            }
            "nordic_minimal" -> {
                r = sCurve(r, 0.12f) * 0.96f + 0.02f
                g = sCurve(g, 0.12f) * 0.99f + 0.02f
                b = sCurve(b, 0.12f) * 1.03f + 0.025f
                val l = luma(r, g, b)
                r = l + (r - l) * 0.72f
                g = l + (g - l) * 0.76f
                b = l + (b - l) * 0.82f
            }
            "desert_warm" -> {
                r = sCurve(r, 0.14f) * 1.06f + 0.02f
                g = sCurve(g, 0.12f) * 0.99f + 0.015f
                b = sCurve(b, 0.10f) * 0.86f + 0.02f
                r += 0.04f * sh
                b -= 0.03f * sh
            }
            "bleach_bypass" -> {
                val l = luma(r, g, b)
                val highC = sCurve(l, 0.45f)
                r = (r * 0.48f + highC * 0.52f)
                g = (g * 0.48f + highC * 0.52f)
                b = (b * 0.48f + highC * 0.52f)
                r = sCurve(r, 0.18f)
                g = sCurve(g, 0.18f)
                b = sCurve(b, 0.18f)
            }
            "emerald_night" -> {
                r = sCurve(r, 0.22f)
                g = sCurve(g, 0.20f)
                b = sCurve(b, 0.20f)
                r += -0.055f * sh + 0.06f * hi
                g += 0.055f * sh + 0.02f * hi
                b += 0.025f * sh - 0.035f * hi
            }
            else -> {
                // Default subtle film response (used if portra_400/cinestill_800t asset missing)
                r = sCurve(r, 0.10f) * 1.02f + 0.018f
                g = sCurve(g, 0.09f) * 1.00f + 0.016f
                b = sCurve(b, 0.08f) * 0.95f + 0.022f
            }
        }
        return Triple(r, g, b)
    }
}

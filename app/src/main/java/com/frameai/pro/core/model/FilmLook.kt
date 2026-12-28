package com.frameai.pro.core.model

/**
 * Film look category for filter strip grouping and badges.
 */
enum class FilmCategory(val label: String) {
    NATURAL("Film"),
    COLOR("Cinema"),
    BW("B&W"),
    PORTRAIT("Portrait"),
    NIGHT("Night")
}

/**
 * Defines a real-time 3D LUT film emulation look applied identically in
 * OpenGL ES 3.0 preview and full-resolution post-capture processing.
 */
data class FilmLook(
    val id: String,
    val name: String,
    val shortName: String,
    val category: FilmCategory,
    val description: String,
    val accentHex: Long,
    val cubeAssetPath: String? = null, // Optional Adobe .cube asset path
    val grainAmount: Float = 0.025f,   // 0..0.12
    val vignetteAmount: Float = 0.14f, // 0..0.55
    val halationAmount: Float = 0.0f,  // CineStill red highlight glow
    val isMonochrome: Boolean = false,
    val isBypass: Boolean = false
)

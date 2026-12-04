package com.djvdoedit.render.effects

enum class EffectCategory(val label: String) {
    COLOR("Color"),
    BLUR("Blur"),
    GLITCH("Glitch"),
    DISTORT("Distort"),
    RETRO("Retro"),
    LIGHT("Light"),
    MOTION("Motion"),
    ARTISTIC("Artistic"),
    FRAME("Frame"),
}

/**
 * One real, named effect: a shader algorithm ([kind], see effects_es2.glsl) with its fixed parameters.
 * The thumbnail (assets/fxthumbs/<id>.jpg) is the same sample photo with this effect applied, rendered
 * with the very same shader. Ids are stored in projects, so never rename or remove one.
 */
class EffectDef(
    val id: String,
    val name: String,
    val category: EffectCategory,
    val kind: Int,
    val params: FloatArray,
) {
    val thumbnailAsset: String get() = "fxthumbs/$id.jpg"

    /** True when the picture changes with time, so a cached chunk also depends on where in the layer it starts. */
    val animated: Boolean get() = kind in ANIMATED_KINDS

    private companion object {
        val ANIMATED_KINDS = setOf(5, 14, 15, 16, 17, 18, 20, 24, 31, 32, 33, 35, 36, 37, 38, 42, 44, 45, 49, 50)
    }
}

object EffectCatalog {
    val all: List<EffectDef> by lazy { build() }
    private val byId: Map<String, EffectDef> by lazy { all.associateBy { it.id } }
    private val byCategory: Map<EffectCategory, List<EffectDef>> by lazy { all.groupBy { it.category } }

    fun find(id: String): EffectDef? = byId[id]
    fun inCategory(category: EffectCategory): List<EffectDef> = byCategory[category] ?: emptyList()

    /** [p] holds up to 16 floats: four vec4 columns (p0..p3) of the shader's `uP` matrix. */
    private fun fx(id: String, name: String, category: EffectCategory, kind: Int, vararg p: Float): EffectDef {
        val params = FloatArray(16)
        p.copyInto(params)
        return EffectDef(id, name, category, kind, params)
    }

    private fun build(): List<EffectDef> = listOf(
        fx("black_white", "Black & White", EffectCategory.COLOR, 1, 0f, 1.1f, 0f, 0f),
        fx("sepia", "Sepia", EffectCategory.COLOR, 1, 0f, 1f, 0f, 0f, 1.25f, 1f, 0.7f, 1f),
        fx("vivid", "Vivid", EffectCategory.COLOR, 1, 0f, 1.15f, 1.5f, 0f),
        fx("warm", "Warm", EffectCategory.COLOR, 1, 0.02f, 1.05f, 1.1f, 0f, 1.1f, 0.98f, 0.84f, 0.7f),
        fx("cool", "Cool", EffectCategory.COLOR, 1, 0f, 1.05f, 1.05f, 0f, 0.84f, 0.95f, 1.12f, 0.7f),
        fx("teal_orange", "Teal & Orange", EffectCategory.COLOR, 1, 0f, 1.1f, 1.1f, 0f, 0f, 0f, 0f, 0f, 0f, 0.12f, 0.16f, 0.4f, 0.2f, 0.08f, 0f, 0.35f),
        fx("cinematic", "Cinematic", EffectCategory.COLOR, 1, 0f, 1.15f, 0.9f, 0f, 0f, 0f, 0f, 0f, 0f, 0.08f, 0.12f, 0.4f, 0.12f, 0.06f, 0f, 0.3f),
        fx("vintage", "Vintage", EffectCategory.COLOR, 1, 0.03f, 0.95f, 0.7f, 0f, 1.1f, 0.98f, 0.8f, 0.7f),
        fx("faded", "Faded", EffectCategory.COLOR, 1, 0.06f, 0.85f, 0.8f, 0f),
        fx("cyberpunk", "Cyberpunk", EffectCategory.COLOR, 1, 0f, 1.15f, 1.3f, 0f, 0f, 0f, 0f, 0f, 0.12f, 0f, 0.2f, 0.5f, 0f, 0.16f, 0.2f, 0.4f),
        fx("bleach_bypass", "Bleach Bypass", EffectCategory.COLOR, 1, 0f, 1.4f, 0.4f, 0f),
        fx("invert", "Invert", EffectCategory.COLOR, 28, 0f, 0f, 0f, 0f),
        fx("solarize", "Solarize", EffectCategory.COLOR, 28, 1f, 0.5f, 0f, 0f),
        fx("duotone_blue_pink", "Duotone Blue Pink", EffectCategory.COLOR, 2, 0.05f, 0.05f, 0.4f, 1f, 1f, 0.45f, 0.7f, 1f, 1.3f, 0f, 0f, 0f),
        fx("duotone_green", "Duotone Green", EffectCategory.COLOR, 2, 0f, 0.12f, 0.05f, 1f, 0.7f, 1f, 0.5f, 1f, 1.3f, 0f, 0f, 0f),
        fx("thermal", "Thermal", EffectCategory.COLOR, 3, 0f, 0f, 0.3f, 1f, 1f, 0.1f, 0.1f, 1f, 1f, 1f, 0.2f, 1f),
        fx("neon_map", "Neon Map", EffectCategory.COLOR, 3, 0.05f, 0f, 0.2f, 1f, 1f, 0f, 0.8f, 1f, 0f, 1f, 1f, 1f),
        fx("ice", "Ice", EffectCategory.COLOR, 3, 0f, 0.05f, 0.2f, 1f, 0.4f, 0.7f, 1f, 1f, 1f, 1f, 1f, 1f),
        fx("fire", "Fire", EffectCategory.COLOR, 3, 0.1f, 0f, 0f, 1f, 0.9f, 0.2f, 0f, 1f, 1f, 0.9f, 0.3f, 1f),
        fx("hue_cycle", "Hue Cycle", EffectCategory.COLOR, 37, 0.3f, 1.2f, 0f, 0f),
        fx("splash_red", "Colour Splash Red", EffectCategory.COLOR, 43, 0f, 0.08f, 0f, 0f),
        fx("splash_blue", "Colour Splash Blue", EffectCategory.COLOR, 43, 0.6f, 0.1f, 0f, 0f),
        fx("splash_green", "Colour Splash Green", EffectCategory.COLOR, 43, 0.33f, 0.1f, 0f, 0f),
        fx("posterize", "Posterize", EffectCategory.COLOR, 27, 5f, 1.4f, 0f, 0f),
        fx("gaussian_blur", "Gaussian Blur", EffectCategory.BLUR, 6, 0.03f, 0f, 0f, 0f),
        fx("soft_blur", "Soft Blur", EffectCategory.BLUR, 6, 0.01f, 0f, 0f, 0f),
        fx("heavy_blur", "Heavy Blur", EffectCategory.BLUR, 6, 0.07f, 0f, 0f, 0f),
        fx("directional_blur", "Direction Blur", EffectCategory.BLUR, 9, 0f, 0.12f, 0f, 0f),
        fx("directional_blur_diag", "Direction Blur 45°", EffectCategory.BLUR, 9, 0.125f, 0.12f, 0f, 0f),
        fx("vertical_blur", "Vertical Blur", EffectCategory.BLUR, 9, 0.25f, 0.1f, 0f, 0f),
        fx("motion_blur", "Motion Blur", EffectCategory.BLUR, 9, 0f, 0.16f, 1f, 0f),
        fx("motion_blur_diag", "Motion Blur Diagonal", EffectCategory.BLUR, 9, 0.08f, 0.16f, 1f, 0f),
        fx("zoom_blur", "Zoom Blur", EffectCategory.BLUR, 7, 0.5f, 0.5f, 0.3f, 0f),
        fx("zoom_blur_left", "Zoom Blur Left", EffectCategory.BLUR, 7, 0.25f, 0.5f, 0.4f, 0f),
        fx("spin_blur", "Spin Blur", EffectCategory.BLUR, 45, 0.5f, 0.5f, 0.12f, 0f),
        fx("spin_blur_strong", "Spin Blur Strong", EffectCategory.BLUR, 45, 0.5f, 0.5f, 0.3f, 0f),
        fx("tilt_shift", "Tilt Shift", EffectCategory.BLUR, 8, 0f, 0.5f, 0.12f, 0.06f),
        fx("tilt_shift_vertical", "Tilt Shift Vertical", EffectCategory.BLUR, 8, 1f, 0.5f, 0.12f, 0.06f),
        fx("rgb_split", "RGB Split", EffectCategory.GLITCH, 13, 0.015f, 0f, 0f, 0f),
        fx("rgb_split_diagonal", "RGB Split Diagonal", EffectCategory.GLITCH, 13, 0.02f, 0.125f, 0f, 0f),
        fx("chromatic", "Chromatic Aberration", EffectCategory.GLITCH, 13, 0.005f, 0f, 0f, 0f),
        fx("glitch", "Glitch", EffectCategory.GLITCH, 14, 0.7f, 24f, 1f, 0f),
        fx("glitch_heavy", "Glitch Heavy", EffectCategory.GLITCH, 14, 1.2f, 48f, 2f, 0f),
        fx("slice_shift", "Slice Shift", EffectCategory.GLITCH, 49, 14f, 0.12f, 1f, 0f),
        fx("static_noise", "TV Static", EffectCategory.GLITCH, 38, 0.6f, 0f, 0f, 0f),
        fx("rolling_static", "Rolling Static", EffectCategory.GLITCH, 38, 0.7f, 0.3f, 0f, 0f),
        fx("prism", "Prism", EffectCategory.GLITCH, 48, 0.015f, 0f, 0f, 0f),
        fx("prism_diag", "Prism Diagonal", EffectCategory.GLITCH, 48, 0.02f, 0.125f, 0f, 0f),
        fx("wave", "Wave", EffectCategory.DISTORT, 17, 0.02f, 6f, 1f, 0f),
        fx("wave_vertical", "Wave Vertical", EffectCategory.DISTORT, 17, 0.02f, 6f, 1f, 1f),
        fx("ripple", "Ripple", EffectCategory.DISTORT, 18, 0.015f, 14f, 1f, 0f),
        fx("mirror_lr", "Mirror Left", EffectCategory.DISTORT, 19, 0f, 0f, 0f, 0f),
        fx("mirror_rl", "Mirror Right", EffectCategory.DISTORT, 19, 1f, 0f, 0f, 0f),
        fx("mirror_tb", "Mirror Top", EffectCategory.DISTORT, 19, 2f, 0f, 0f, 0f),
        fx("mirror_bt", "Mirror Bottom", EffectCategory.DISTORT, 19, 3f, 0f, 0f, 0f),
        fx("mirror_quad", "Mirror Quad", EffectCategory.DISTORT, 19, 4f, 0f, 0f, 0f),
        fx("kaleidoscope_6", "Kaleidoscope", EffectCategory.DISTORT, 20, 6f, 0f, 0.05f, 0f),
        fx("kaleidoscope_12", "Kaleidoscope 12", EffectCategory.DISTORT, 20, 12f, 0.3f, 0f, 0f),
        fx("bulge", "Bulge", EffectCategory.DISTORT, 21, 1.5f, 0f, 0f, 0f),
        fx("fisheye", "Fisheye", EffectCategory.DISTORT, 21, 3.5f, 0f, 0f, 0f),
        fx("pinch", "Pinch", EffectCategory.DISTORT, 21, -1.2f, 0f, 0f, 0f),
        fx("swirl", "Swirl", EffectCategory.DISTORT, 22, 0.6f, 0.6f, 0f, 0f),
        fx("swirl_reverse", "Swirl Reverse", EffectCategory.DISTORT, 22, -0.6f, 0.6f, 0f, 0f),
        fx("tile_2", "Tile 2x", EffectCategory.DISTORT, 34, 2f, 0f, 0f, 0f),
        fx("tile_3_mirror", "Tile 3x Mirror", EffectCategory.DISTORT, 34, 3f, 1f, 0f, 0f),
        fx("film_grain", "Film Grain", EffectCategory.RETRO, 5, 0.18f, 300f, 1f, 0f),
        fx("heavy_grain", "Heavy Grain", EffectCategory.RETRO, 5, 0.4f, 180f, 0f, 0f),
        fx("crt", "CRT Monitor", EffectCategory.RETRO, 23, 240f, 0.4f, 0f, 0f),
        fx("crt_curved", "CRT Curved", EffectCategory.RETRO, 23, 200f, 0.5f, 0.3f, 0f),
        fx("vhs", "VHS", EffectCategory.RETRO, 24, 1.5f, 0.8f, 0f, 0f),
        fx("old_film", "Old Film", EffectCategory.RETRO, 35, 0.2f, 1f, 0.12f, 0.8f),
        fx("night_vision", "Night Vision", EffectCategory.RETRO, 36, 1.8f, 0.2f, 0f, 0f),
        fx("flicker", "Flicker", EffectCategory.RETRO, 32, 0.3f, 12f, 0f, 0f),
        fx("dither", "Dither", EffectCategory.RETRO, 51, 3f, 3f, 0f, 0f),
        fx("dither_bw", "Dither 1-bit", EffectCategory.RETRO, 51, 1.5f, 2f, 0f, 0f),
        fx("glow", "Glow", EffectCategory.LIGHT, 30, 0.55f, 0.015f, 1f, 0f, 1f, 1f, 1f, 0f),
        fx("warm_glow", "Warm Glow", EffectCategory.LIGHT, 30, 0.5f, 0.025f, 1.4f, 0f, 1f, 0.8f, 0.5f, 0f),
        fx("vignette", "Vignette", EffectCategory.LIGHT, 4, 0.8f, 0.4f, 0.6f, 0f),
        fx("vignette_white", "White Vignette", EffectCategory.LIGHT, 4, 0.7f, 0.45f, 0.5f, 0f, 1f, 1f, 1f, 0f),
        fx("light_leak_orange", "Light Leak Orange", EffectCategory.LIGHT, 33, 0.85f, 0.3f, 0.4f, 0f, 1f, 0.5f, 0.15f, 0f),
        fx("light_leak_pink", "Light Leak Pink", EffectCategory.LIGHT, 33, 0.1f, 0.7f, 0.4f, 0f, 1f, 0.3f, 0.6f, 0f),
        fx("strobe", "Strobe", EffectCategory.LIGHT, 31, 1.5f, 0.6f, 0f, 0f, 1f, 1f, 1f, 0f),
        fx("brightness_pulse", "Brightness Pulse", EffectCategory.LIGHT, 44, 0.3f, 1.5f, 0f, 0f),
        fx("shake", "Shake", EffectCategory.MOTION, 15, 0.02f, 1f, 0f, 0f),
        fx("shake_strong", "Shake Strong", EffectCategory.MOTION, 15, 0.045f, 2f, 0f, 0f),
        fx("zoom_pulse", "Zoom Pulse", EffectCategory.MOTION, 16, 0.15f, 1.5f, 0f, 0f),
        fx("slow_zoom_in", "Slow Zoom In", EffectCategory.MOTION, 42, 1f, 1.5f, 3f, 0f),
        fx("slow_zoom_out", "Slow Zoom Out", EffectCategory.MOTION, 42, 1.5f, 1f, 3f, 0f),
        fx("slow_zoom_pan", "Slow Zoom + Pan", EffectCategory.MOTION, 42, 1f, 1.6f, 3f, 1f),
        fx("tilt_rotate", "Tilt", EffectCategory.MOTION, 41, 0.04f, 1.3f, 0f, 0f),
        fx("echo", "Echo", EffectCategory.MOTION, 50, 0.05f, 0.02f, 0f, 1.15f),
        fx("flip_h", "Flip Horizontal", EffectCategory.MOTION, 40, 0f, 0f, 0f, 0f),
        fx("flip_v", "Flip Vertical", EffectCategory.MOTION, 40, 1f, 0f, 0f, 0f),
        fx("rotate_180", "Rotate 180°", EffectCategory.MOTION, 40, 2f, 0f, 0f, 0f),
        fx("pixelate", "Pixelate", EffectCategory.ARTISTIC, 10, 40f, 0f, 0f, 0f),
        fx("mosaic_large", "Mosaic Large", EffectCategory.ARTISTIC, 10, 16f, 0f, 0f, 0f),
        fx("halftone", "Halftone", EffectCategory.ARTISTIC, 11, 50f, 1f, 0f, 0f),
        fx("halftone_colour", "Halftone Colour", EffectCategory.ARTISTIC, 11, 50f, 0f, 0f, 0f),
        fx("edges", "Edges", EffectCategory.ARTISTIC, 25, 2.5f, 0f, 0f, 0f),
        fx("sketch", "Sketch", EffectCategory.ARTISTIC, 25, 2.5f, 1f, 0f, 0f),
        fx("outline", "Outline", EffectCategory.ARTISTIC, 25, 3f, 2f, 0f, 0f, 1f, 0.2f, 0.2f, 1f),
        fx("neon_edges", "Neon Edges", EffectCategory.ARTISTIC, 25, 3f, 3f, 0f, 0f, 0.1f, 1f, 0.9f, 1f),
        fx("emboss", "Emboss", EffectCategory.ARTISTIC, 26, 0.125f, 3f, 0f, 0f),
        fx("sharpen", "Sharpen", EffectCategory.ARTISTIC, 29, 1.5f, 0f, 0f, 0f),
        fx("cartoon", "Cartoon", EffectCategory.ARTISTIC, 46, 5f, 3f, 0f, 0f),
        fx("oil_paint", "Oil Paint", EffectCategory.ARTISTIC, 47, 8f, 0f, 0f, 0f),
        fx("threshold", "Threshold", EffectCategory.ARTISTIC, 12, 0.5f, 0f, 0f, 0f, 0.05f, 0.05f, 0.2f, 1f, 1f, 0.9f, 0.5f, 1f),
        fx("threshold_bw", "Threshold B&W", EffectCategory.ARTISTIC, 12, 0.45f, 0f, 0f, 0f, 0f, 0f, 0f, 1f, 1f, 1f, 1f, 1f),
        fx("cinema_bars", "Cinema Bars", EffectCategory.FRAME, 39, 2.39f, 0f, 0f, 0f, 0f, 0f, 0f, 1f),
        fx("letterbox", "Letterbox 1.85", EffectCategory.FRAME, 39, 1.85f, 0f, 0f, 0f, 0f, 0f, 0f, 1f),
        fx("white_bars", "White Bars", EffectCategory.FRAME, 39, 2f, 0f, 0f, 0f, 1f, 1f, 1f, 1f),
    )
}

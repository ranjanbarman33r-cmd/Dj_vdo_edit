package com.djvdoedit.render.effects

enum class ParamType { SLIDER, INT, ANGLE, TOGGLE, CHOICE, COLOR }

/**
 * One adjustable value of an effect. [slot] is the index into the shader's 16 parameters
 * (four vec4 columns); a COLOR uses three slots (r, g, b) starting at [slot].
 */
class ParamSpec(
    val label: String,
    val slot: Int,
    val type: ParamType,
    val min: Float = 0f,
    val max: Float = 1f,
    val options: List<String> = emptyList(),
    /** Shown after the number, e.g. "%". [displayScale] converts the stored value to what is displayed. */
    val unit: String = "",
    val displayScale: Float = 1f,
)

/** Every effect algorithm and all of its controls: nothing the shader reads is left un-adjustable. */
object EffectSchemas {
    private fun s(label: String, slot: Int, min: Float, max: Float, unit: String = "", scale: Float = 1f) =
        ParamSpec(label, slot, ParamType.SLIDER, min, max, unit = unit, displayScale = scale)

    private fun pct(label: String, slot: Int, min: Float = 0f, max: Float = 1f) = s(label, slot, min, max, "%", 100f)
    private fun i(label: String, slot: Int, min: Float, max: Float) = ParamSpec(label, slot, ParamType.INT, min, max)
    private fun angle(label: String, slot: Int) = ParamSpec(label, slot, ParamType.ANGLE, 0f, 1f, unit = "°", displayScale = 360f)
    private fun toggle(label: String, slot: Int) = ParamSpec(label, slot, ParamType.TOGGLE)
    private fun choice(label: String, slot: Int, vararg o: String) =
        ParamSpec(label, slot, ParamType.CHOICE, 0f, (o.size - 1).toFloat(), options = o.toList())
    private fun color(label: String, slot: Int) = ParamSpec(label, slot, ParamType.COLOR)

    private val schemas: Map<Int, List<ParamSpec>> = mapOf(
        1 to listOf(
            s("Brightness", 0, -0.5f, 0.5f), s("Contrast", 1, 0f, 2f), s("Saturation", 2, 0f, 2f),
            angle("Hue shift", 3),
            color("Tint colour", 4), pct("Tint amount", 7),
            color("Shadows colour", 8), pct("Shadows amount", 11),
            color("Highlights colour", 12), pct("Highlights amount", 15),
        ),
        2 to listOf(color("Dark colour", 0), color("Light colour", 4), s("Contrast", 8, 0.3f, 3f)),
        3 to listOf(color("Dark colour", 0), color("Middle colour", 4), color("Light colour", 8)),
        4 to listOf(pct("Strength", 0), pct("Size", 1), pct("Softness", 2), color("Colour", 4)),
        5 to listOf(pct("Amount", 0, 0f, 0.8f), s("Grain size (cells)", 1, 80f, 900f), toggle("Monochrome", 2)),
        6 to listOf(pct("Radius", 0, 0f, 0.1f)),
        7 to listOf(pct("Centre X", 0), pct("Centre Y", 1), pct("Strength", 2)),
        8 to listOf(
            choice("Direction", 0, "Horizontal", "Vertical"), pct("Focus position", 1),
            pct("Sharp band", 2, 0f, 0.5f), pct("Blur radius", 3, 0f, 0.12f),
        ),
        9 to listOf(angle("Direction", 0), pct("Length", 1, 0f, 0.4f), toggle("Trail (one-sided)", 2)),
        10 to listOf(i("Pixels across", 0, 6f, 400f)),
        11 to listOf(i("Dots across", 0, 15f, 220f), toggle("Monochrome", 1)),
        12 to listOf(pct("Level", 0), color("Dark colour", 4), color("Light colour", 8)),
        13 to listOf(pct("Amount", 0, 0f, 0.1f), angle("Direction", 1)),
        14 to listOf(s("Intensity", 0, 0f, 2f), i("Bands", 1, 4f, 140f), s("Speed", 2, 0f, 5f)),
        15 to listOf(pct("Amount", 0, 0f, 0.1f), s("Speed", 1, 0f, 6f)),
        16 to listOf(pct("Depth", 0, 0f, 0.7f), s("Speed (Hz)", 1, 0f, 6f)),
        17 to listOf(
            pct("Amount", 0, 0f, 0.1f), s("Waves", 1, 1f, 50f), s("Speed", 2, 0f, 5f),
            choice("Direction", 3, "Horizontal", "Vertical"),
        ),
        18 to listOf(pct("Amount", 0, 0f, 0.08f), s("Rings", 1, 1f, 50f), s("Speed", 2, 0f, 5f)),
        19 to listOf(choice("Mirror", 0, "Left → Right", "Right → Left", "Top → Bottom", "Bottom → Top", "Quad")),
        20 to listOf(i("Segments", 0, 2f, 24f), s("Spin speed", 1, 0f, 2f), angle("Start angle", 2)),
        21 to listOf(s("Bulge (+) / Pinch (−)", 0, -3f, 4f)),
        22 to listOf(s("Twist (turns)", 0, -3f, 3f), pct("Radius", 1, 0.05f, 1.4f)),
        23 to listOf(i("Scan lines", 0, 60f, 900f), pct("Line strength", 1), pct("Screen curve", 2, 0f, 0.6f)),
        24 to listOf(s("Intensity", 0, 0f, 4f), s("Noise", 1, 0f, 2.5f)),
        25 to listOf(
            s("Strength", 0, 0f, 10f),
            choice("Style", 1, "Edges", "Sketch", "Outline", "Neon"),
            color("Line colour", 4),
        ),
        26 to listOf(angle("Light direction", 0), s("Depth", 1, 0f, 8f)),
        27 to listOf(i("Colour levels", 0, 2f, 20f), s("Saturation", 1, 0f, 2.5f)),
        28 to listOf(choice("Mode", 0, "Invert", "Solarize"), pct("Solarize threshold", 1)),
        29 to listOf(s("Amount", 0, 0f, 6f)),
        30 to listOf(pct("Threshold", 0), pct("Radius", 1, 0f, 0.08f), s("Brightness", 2, 0f, 3.5f), color("Glow colour", 4)),
        31 to listOf(s("Speed (Hz)", 0, 0f, 14f), pct("Intensity", 1), color("Flash colour", 4)),
        32 to listOf(pct("Amount", 0, 0f, 0.9f), s("Rate", 1, 1f, 50f)),
        33 to listOf(pct("Position X", 0), pct("Position Y", 1), pct("Size", 2, 0.05f, 1f), s("Drift speed", 3, 0f, 1.2f), color("Colour", 4)),
        34 to listOf(i("Tiles", 0, 1f, 8f), toggle("Mirror tiles", 1)),
        35 to listOf(pct("Flicker", 0, 0f, 0.6f), s("Scratches", 1, 0f, 2.5f), pct("Grain", 2, 0f, 0.6f), pct("Sepia", 3)),
        36 to listOf(s("Gain", 0, 0.5f, 4f), pct("Noise", 1, 0f, 0.7f)),
        37 to listOf(s("Cycle speed", 0, 0f, 3f), s("Saturation", 1, 0f, 2.5f)),
        38 to listOf(pct("Amount", 0), pct("Roll", 1)),
        39 to listOf(s("Frame ratio", 0, 1f, 4f), color("Bar colour", 4)),
        40 to listOf(choice("Mode", 0, "Flip horizontal", "Flip vertical", "Rotate 180°")),
        41 to listOf(s("Angle", 0, -0.5f, 0.5f, "°", 360f), s("Zoom", 1, 0.5f, 3.5f)),
        42 to listOf(s("Start zoom", 0, 0.5f, 3.5f), s("End zoom", 1, 0.5f, 3.5f), s("Duration (s)", 2, 0.5f, 30f), toggle("Pan", 3)),
        43 to listOf(angle("Colour kept", 0), pct("Width", 1, 0f, 0.5f)),
        44 to listOf(pct("Depth", 0), s("Speed (Hz)", 1, 0f, 6f)),
        45 to listOf(pct("Centre X", 0), pct("Centre Y", 1), s("Sweep (turns)", 2, 0f, 1f)),
        46 to listOf(i("Colour levels", 0, 2f, 14f), s("Line strength", 1, 0f, 10f)),
        47 to listOf(s("Brush size", 0, 1f, 20f)),
        48 to listOf(pct("Spread", 0, 0f, 0.08f), angle("Direction", 1)),
        49 to listOf(i("Slices", 0, 2f, 80f), pct("Shift", 1, 0f, 0.5f), s("Speed", 2, 0f, 5f)),
        50 to listOf(pct("Offset X", 0, -0.25f, 0.25f), pct("Offset Y", 1, -0.25f, 0.25f), s("Ghost zoom", 3, 0.5f, 2.5f)),
        51 to listOf(i("Colour levels", 0, 1f, 10f), i("Dot size (px)", 1, 1f, 10f)),
    )

    fun forKind(kind: Int): List<ParamSpec> = schemas[kind] ?: emptyList()

    /** Colours offered as quick picks next to the RGB sliders. */
    val swatches: List<Triple<Float, Float, Float>> = listOf(
        Triple(0f, 0f, 0f), Triple(1f, 1f, 1f), Triple(1f, 0.15f, 0.15f), Triple(1f, 0.55f, 0.1f),
        Triple(1f, 0.9f, 0.2f), Triple(0.2f, 0.9f, 0.3f), Triple(0.1f, 0.9f, 0.9f), Triple(0.2f, 0.4f, 1f),
        Triple(0.6f, 0.3f, 1f), Triple(1f, 0.3f, 0.7f),
    )
}

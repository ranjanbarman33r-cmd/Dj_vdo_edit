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
    /** TOGGLE only: the stored value 0 means "on" (used where the shader's default of 0 is the enabled state). */
    val inverted: Boolean = false,
)

/** Every effect algorithm and all of its controls: nothing the shader reads is left un-adjustable. */
object EffectSchemas {
    private fun s(label: String, slot: Int, min: Float, max: Float, unit: String = "", scale: Float = 1f) =
        ParamSpec(label, slot, ParamType.SLIDER, min, max, unit = unit, displayScale = scale)

    private fun pct(label: String, slot: Int, min: Float = 0f, max: Float = 1f) = s(label, slot, min, max, "%", 100f)
    private fun i(label: String, slot: Int, min: Float, max: Float) = ParamSpec(label, slot, ParamType.INT, min, max)
    private fun angle(label: String, slot: Int) = ParamSpec(label, slot, ParamType.ANGLE, 0f, 1f, unit = "°", displayScale = 360f)
    private fun extendEdges() = ParamSpec("Extend edges", 15, ParamType.TOGGLE, inverted = true)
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
        6 to listOf(pct("Radius", 0, 0f, 0.1f), extendEdges()),
        7 to listOf(pct("Centre X", 0), pct("Centre Y", 1), pct("Strength", 2), extendEdges()),
        8 to listOf(
            choice("Direction", 0, "Horizontal", "Vertical"), pct("Focus position", 1),
            pct("Sharp band", 2, 0f, 0.5f), pct("Blur radius", 3, 0f, 0.12f),
        ),
        9 to listOf(angle("Direction", 0), pct("Length", 1, 0f, 0.4f), toggle("Trail (one-sided)", 2), extendEdges()),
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
        45 to listOf(pct("Centre X", 0), pct("Centre Y", 1), s("Sweep (turns)", 2, 0f, 1f), extendEdges()),
        46 to listOf(i("Colour levels", 0, 2f, 14f), s("Line strength", 1, 0f, 10f)),
        47 to listOf(s("Brush size", 0, 1f, 20f)),
        48 to listOf(pct("Spread", 0, 0f, 0.08f), angle("Direction", 1)),
        49 to listOf(i("Slices", 0, 2f, 80f), pct("Shift", 1, 0f, 0.5f), s("Speed", 2, 0f, 5f)),
        50 to listOf(pct("Offset X", 0, -0.25f, 0.25f), pct("Offset Y", 1, -0.25f, 0.25f), s("Ghost zoom", 3, 0.5f, 2.5f)),
        51 to listOf(i("Colour levels", 0, 1f, 10f), i("Dot size (px)", 1, 1f, 10f)),
        52 to listOf(i("Lines", 0, 20f, 260f), angle("Angle", 1), s("Contrast", 2, 0.3f, 2.5f), color("Ink colour", 4), color("Paper colour", 8)),
        53 to listOf(i("Line density", 0, 20f, 200f), pct("Ink strength", 1), pct("Colour kept", 2), color("Ink colour", 4)),
        54 to listOf(pct("Centre X", 0), pct("Centre Y", 1), pct("Sharp radius", 2, 0f, 0.8f), pct("Falloff", 3, 0.02f, 0.8f), pct("Blur radius", 4, 0f, 0.1f)),
        55 to listOf(pct("Threshold", 0), pct("Length", 1, 0f, 0.6f), s("Strength", 2, 0f, 4f), color("Streak colour", 4)),
        56 to listOf(pct("Radius", 0, 0f, 0.12f), s("Highlight boost", 1, 0f, 8f)),
        57 to listOf(i("Cells across", 0, 6f, 120f)),
        58 to listOf(i("Cells across", 0, 5f, 80f), pct("Edge width", 1, 0f, 0.2f), s("Colour boost", 2, 0f, 2.5f)),
        59 to listOf(s("Contrast", 0, 0.4f, 3f), toggle("Invert", 1)),
        60 to listOf(s("Contrast", 0, 0.4f, 3f), s("Edge glow", 1, 0f, 3f), color("Tint colour", 4)),
        61 to listOf(s("Foliage brightness", 0, 0.4f, 2.5f), angle("Hue shift", 1)),
        62 to listOf(choice("Order", 0, "RGB", "RBG", "GRB", "GBR", "BRG", "BGR")),
        63 to listOf(s("Amount", 0, 0f, 4f), pct("Radius", 1, 0.002f, 0.05f)),
        64 to listOf(pct("Lift shadows", 0), pct("Recover highlights", 1), s("Blacks", 2, -1f, 1f), s("Whites", 3, -1f, 1f)),
        65 to listOf(s("Temperature", 0, -1f, 1f), s("Tint", 1, -1f, 1f), s("Exposure", 2, -2f, 2f), s("Gamma", 3, 0.4f, 2.5f)),
        66 to listOf(
            s("Lift red", 0, -0.3f, 0.3f), s("Lift green", 1, -0.3f, 0.3f), s("Lift blue", 2, -0.3f, 0.3f),
            s("Gamma red", 4, 0.4f, 2f), s("Gamma green", 5, 0.4f, 2f), s("Gamma blue", 6, 0.4f, 2f),
            s("Gain red", 8, 0f, 2f), s("Gain green", 9, 0f, 2f), s("Gain blue", 10, 0f, 2f),
        ),
        67 to listOf(angle("Colour picked", 0), pct("Range", 1, 0.02f, 0.5f), s("Hue shift", 2, -0.5f, 0.5f, "°", 360f), s("Saturation", 3, 0f, 3f)),
        68 to listOf(pct("Black lift", 0, 0f, 0.4f), pct("White level", 1, 0.5f, 1f), s("Contrast", 2, 0.4f, 1.8f), pct("Desaturate", 3)),
        69 to listOf(pct("Amount", 0), s("Contrast", 1, 0.5f, 2f), pct("Desaturate", 2)),
        70 to listOf(pct("Red curve", 0), pct("Green curve", 1), pct("Blue lift", 2)),
        71 to listOf(pct("Amount", 0, 0f, 0.08f), s("Waves", 1, 1f, 20f), s("Speed", 2, 0f, 6f)),
        72 to listOf(s("Barrel (+) / Pincushion (−)", 0, -1f, 2f), s("Edge curve", 1, -1f, 1.5f), s("Zoom", 2, 0.5f, 2.5f)),
        73 to listOf(s("Zoom", 0, 0.5f, 3f), angle("Rotation", 1), s("Radius", 2, 0.3f, 3f)),
        74 to listOf(s("Shear X", 0, -1f, 1f), s("Shear Y", 1, -1f, 1f)),
        75 to listOf(s("Tilt X", 0, -1.2f, 1.2f), s("Tilt Y", 1, -1.2f, 1.2f), s("Zoom", 2, 0.5f, 2f)),
        76 to listOf(pct("Corner radius", 0, 0f, 0.4f), pct("Border width", 1, 0f, 0.25f), color("Frame colour", 4)),
        77 to listOf(pct("Side border", 0, 0f, 0.2f), pct("Bottom border", 1, 0f, 0.4f), color("Paper colour", 4)),
        78 to listOf(pct("Bar width", 0, 0.03f, 0.2f), i("Holes", 1, 3f, 24f)),
        79 to listOf(pct("Strength", 0), s("Speed", 1, 0f, 3f), pct("Size", 2, 0.1f, 1.2f), color("Colour A", 4), color("Colour B", 8)),
        80 to listOf(pct("Source X", 0, -0.5f, 1.5f), pct("Source Y", 1, -0.5f, 1.5f), s("Strength", 2, 0f, 3f), pct("Threshold", 3), color("Ray colour", 4)),
        81 to listOf(pct("Amount", 0), s("Flake size", 1, 0.3f, 3f), s("Fall speed", 2, 0f, 5f), s("Wind", 3, -3f, 3f)),
        82 to listOf(pct("Smear length", 0, 0f, 0.12f)),
        83 to listOf(pct("Threshold", 0), pct("Radius", 1, 0f, 0.1f), s("Strength", 2, 0f, 3f), color("Glow colour", 4)),
        84 to listOf(pct("Amount", 0), s("Grain scale", 1, 20f, 400f), pct("Fibre", 2)),
        85 to listOf(pct("Scatter", 0, 0f, 0.15f)),
        86 to listOf(pct("Position", 0), choice("Stretch", 1, "Right side", "Left side", "Upper side", "Lower side")),
        87 to listOf(i("Tiles across", 0, 3f, 60f), pct("Shift", 1, 0f, 0.3f), s("Speed", 2, 0f, 6f)),
        88 to listOf(i("Levels", 0, 3f, 40f), s("Line width (px)", 1, 0.5f, 5f), pct("Image kept", 2), color("Line colour", 4), color("Background", 8)),
        89 to listOf(i("Cell size (px)", 0, 5f, 32f), pct("Colour kept", 1), s("Contrast", 2, 0.4f, 2.5f), color("Ink colour", 4)),
        90 to listOf(pct("Amount", 0, 0f, 0.06f), s("Scale", 1, 2f, 30f), s("Speed", 2, 0f, 6f)),
        91 to listOf(pct("Horizon", 0, 0.1f, 0.9f), pct("Ripple", 1, 0f, 0.06f), pct("Darken", 2), color("Water colour", 4)),
        92 to listOf(s("Repeat", 0, 0.3f, 6f), s("Speed", 1, -2f, 2f), s("Spiral", 2, -3f, 3f)),
        93 to listOf(i("Blinds", 0, 3f, 80f), pct("Opening", 1), angle("Angle", 2), color("Blind colour", 4)),
        94 to listOf(i("Cells", 0, 2f, 60f), s("Line width (px)", 1, 0.5f, 8f), pct("Opacity", 2), color("Line colour", 4)),
        95 to listOf(pct("Blur radius", 0, 0f, 0.1f), pct("Strength", 1)),
        96 to listOf(pct("Radius", 0, 0f, 0.05f), pct("Edge keep", 1, 0.01f, 0.6f), pct("Detail kept", 2)),
    )

    fun forKind(kind: Int): List<ParamSpec> = schemas[kind] ?: emptyList()

    /** Colours offered as quick picks next to the RGB sliders. */
    val swatches: List<Triple<Float, Float, Float>> = listOf(
        Triple(0f, 0f, 0f), Triple(1f, 1f, 1f), Triple(1f, 0.15f, 0.15f), Triple(1f, 0.55f, 0.1f),
        Triple(1f, 0.9f, 0.2f), Triple(0.2f, 0.9f, 0.3f), Triple(0.1f, 0.9f, 0.9f), Triple(0.2f, 0.4f, 1f),
        Triple(0.6f, 0.3f, 1f), Triple(1f, 0.3f, 0.7f),
    )
}

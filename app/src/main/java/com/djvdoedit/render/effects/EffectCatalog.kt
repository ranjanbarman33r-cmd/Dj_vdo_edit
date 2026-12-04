package com.djvdoedit.render.effects

enum class EffectCategory(val label: String) {
    LOOKS("Looks"),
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
 * One effect preset: a shader algorithm ([kind], see effects_es2.glsl) plus its 16 parameters
 * (four vec4 columns). Presets are generated, so the [id] ("k<kind>_<n>") must stay stable:
 * never reorder or remove generator steps, only append new ones at the end of [build].
 */
class EffectDef(
    val id: String,
    val name: String,
    val category: EffectCategory,
    val kind: Int,
    val params: FloatArray,
    val swatch: Int,
    val swatch2: Int,
) {
    /** True when the picture changes with time, so a cached chunk also depends on where in the layer it starts. */
    val animated: Boolean get() = kind in ANIMATED_KINDS

    private companion object {
        val ANIMATED_KINDS = setOf(5, 14, 15, 16, 17, 18, 20, 24, 31, 32, 33, 35, 36, 37, 38, 42, 44)
    }
}

object EffectCatalog {
    val all: List<EffectDef> by lazy { Generator().build() }
    private val byId: Map<String, EffectDef> by lazy { all.associateBy { it.id } }
    private val byCategory: Map<EffectCategory, List<EffectDef>> by lazy { all.groupBy { it.category } }

    fun find(id: String): EffectDef? = byId[id]
    fun inCategory(category: EffectCategory): List<EffectDef> = byCategory[category] ?: emptyList()
}

private val Z = floatArrayOf(0f, 0f, 0f, 0f)

private fun f(a: Float = 0f, b: Float = 0f, c: Float = 0f, d: Float = 0f) = floatArrayOf(a, b, c, d)

private fun hsv(h: Float, s: Float, v: Float): FloatArray {
    val hh = (((h % 360f) + 360f) % 360f) / 60f
    val i = hh.toInt()
    val ff = hh - i
    val p = v * (1f - s)
    val q = v * (1f - s * ff)
    val t = v * (1f - s * (1f - ff))
    return when (i % 6) {
        0 -> floatArrayOf(v, t, p)
        1 -> floatArrayOf(q, v, p)
        2 -> floatArrayOf(p, v, t)
        3 -> floatArrayOf(p, q, v)
        4 -> floatArrayOf(t, p, v)
        else -> floatArrayOf(v, p, q)
    }
}

private fun argb(h: Float, s: Float, v: Float): Int {
    val c = hsv(h, s, v)
    return (0xFF shl 24) or ((c[0] * 255f).toInt() shl 16) or ((c[1] * 255f).toInt() shl 8) or (c[2] * 255f).toInt()
}

private fun rgba(h: Float, s: Float, v: Float, a: Float): FloatArray {
    val c = hsv(h, s, v)
    return floatArrayOf(c[0], c[1], c[2], a)
}

private fun deg(h: Int) = "${h}°"

private class Generator {
    private val out = ArrayList<EffectDef>(2000)
    private val counters = IntArray(64)

    private fun add(
        cat: EffectCategory,
        kind: Int,
        name: String,
        p0: FloatArray = Z,
        p1: FloatArray = Z,
        p2: FloatArray = Z,
        p3: FloatArray = Z,
        hue: Float = -1f,
    ) {
        val n = counters[kind]++
        val params = FloatArray(16)
        p0.copyInto(params, 0)
        p1.copyInto(params, 4)
        p2.copyInto(params, 8)
        p3.copyInto(params, 12)
        val h = if (hue >= 0f) hue else (n * 47f) % 360f
        out += EffectDef("k${kind}_$n", name, cat, kind, params, argb(h, 0.65f, 0.95f), argb((h + 40f) % 360f, 0.85f, 0.45f))
    }

    fun build(): List<EffectDef> {
        looks()
        tints()
        basicGrades()
        duotones()
        gradientMaps()
        vignettes()
        grains()
        blurs()
        pixelAndHalftone()
        thresholds()
        chromatic()
        glitches()
        shakes()
        pulses()
        waves()
        ripples()
        mirrors()
        kaleidoscopes()
        lenses()
        swirls()
        crts()
        vhs()
        edges()
        embosses()
        posterize()
        invert()
        sharpen()
        glows()
        strobes()
        flickers()
        lightLeaks()
        tiles()
        oldFilm()
        nightVision()
        hueCycles()
        staticNoise()
        bars()
        flips()
        rotations()
        slowZooms()
        colorSplash()
        brightnessPulse()
        return out
    }

    // ---------------------------------------------------------------------------------- colour

    private class Look(
        val name: String,
        val p0: FloatArray,
        val p1: FloatArray = Z,
        val p2: FloatArray = Z,
        val p3: FloatArray = Z,
        val hue: Float,
    )

    private fun looks() {
        val list = listOf(
            Look("Vivid", f(0f, 1.15f, 1.45f), hue = 20f),
            Look("Warm", f(0.02f, 1.05f, 1.1f), f(1.08f, 0.98f, 0.86f, 0.6f), hue = 35f),
            Look("Cool", f(0f, 1.05f, 1.05f), f(0.86f, 0.95f, 1.1f, 0.6f), hue = 205f),
            Look("Teal & Orange", f(0f, 1.1f, 1.1f), p2 = f(0f, 0.12f, 0.16f, 0.35f), p3 = f(0.18f, 0.08f, 0f, 0.3f), hue = 185f),
            Look("Faded", f(0.06f, 0.85f, 0.8f), hue = 60f),
            Look("Noir", f(-0.02f, 1.35f, 0f), hue = 0f),
            Look("Matte", f(0.04f, 0.9f, 0.9f), p2 = f(0.05f, 0.05f, 0.07f, 0.5f), hue = 240f),
            Look("Pastel", f(0.08f, 0.85f, 0.75f), f(1.05f, 0.95f, 1.05f, 0.5f), hue = 320f),
            Look("Sunset", f(0f, 1.1f, 1.2f), f(1.12f, 0.9f, 0.75f, 0.7f), hue = 15f),
            Look("Golden Hour", f(0.03f, 1.05f, 1.15f), f(1.15f, 1.0f, 0.7f, 0.7f), hue = 45f),
            Look("Moody", f(-0.05f, 1.2f, 0.8f), f(0.9f, 0.95f, 1.05f, 0.5f), hue = 250f),
            Look("Cinematic", f(0f, 1.15f, 0.9f), p2 = f(0f, 0.08f, 0.12f, 0.4f), p3 = f(0.12f, 0.06f, 0f, 0.3f), hue = 195f),
            Look("Film", f(0f, 1.05f, 0.9f), f(1.04f, 1f, 0.94f, 0.5f), p2 = f(0.03f, 0.02f, 0f, 0.4f), hue = 90f),
            Look("Vintage", f(0.03f, 0.95f, 0.7f), f(1.1f, 0.98f, 0.8f, 0.7f), hue = 40f),
            Look("Bleach Bypass", f(0f, 1.4f, 0.4f), hue = 210f),
            Look("Cross Process", f(0f, 1.15f, 1.2f), p2 = f(0f, 0.08f, 0.16f, 0.5f), p3 = f(0.2f, 0.12f, -0.05f, 0.4f), hue = 160f),
            Look("Sepia", f(0f, 1.0f, 0f), f(1.25f, 1.0f, 0.7f, 1f), hue = 30f),
            Look("Dreamy", f(0.08f, 0.9f, 1.1f), f(1.05f, 0.98f, 1.1f, 0.5f), hue = 290f),
            Look("Punch", f(0f, 1.3f, 1.3f), hue = 5f),
            Look("HDR", f(0.02f, 1.25f, 1.25f), hue = 120f),
            Look("Soft", f(0.05f, 0.85f, 0.95f), hue = 330f),
            Look("Cyberpunk", f(0f, 1.15f, 1.3f), p2 = f(0.12f, 0f, 0.2f, 0.5f), p3 = f(0f, 0.16f, 0.2f, 0.4f), hue = 280f),
            Look("Autumn", f(0f, 1.05f, 1.15f), f(1.1f, 0.95f, 0.78f, 0.6f), hue = 25f),
            Look("Arctic", f(0.04f, 1f, 0.85f), f(0.85f, 0.95f, 1.1f, 0.7f), hue = 200f),
        )
        for (look in list) {
            for (step in 0 until 12) {
                val p0 = look.p0.copyOf()
                p0[3] = step / 12f
                val name = if (step == 0) look.name else "${look.name} · ${deg(step * 30)}"
                add(EffectCategory.LOOKS, 1, name, p0, look.p1, look.p2, look.p3, hue = (look.hue + step * 30f) % 360f)
            }
        }
    }

    private fun tints() {
        val strengths = listOf("Soft" to 0.25f, "Medium" to 0.5f, "Strong" to 0.8f)
        for (h in 0 until 360 step 10) {
            for ((label, amt) in strengths) {
                val c = hsv(h.toFloat(), 0.7f, 1f)
                add(EffectCategory.COLOR, 1, "Tint ${deg(h)} · $label", f(0f, 1f, 1f), floatArrayOf(c[0], c[1], c[2], amt), hue = h.toFloat())
            }
        }
    }

    private fun basicGrades() {
        for (i in 0..10) {
            val s = i * 0.2f
            add(EffectCategory.COLOR, 1, "Saturation ${"%.1f".format(s)}", f(0f, 1f, s), hue = 340f - i * 25f)
        }
        for (b in listOf(-0.3f, -0.2f, -0.1f, 0.1f, 0.2f, 0.3f)) {
            add(EffectCategory.COLOR, 1, "Brightness ${"%+.1f".format(b)}", f(b, 1f, 1f), hue = 50f)
        }
        for (i in 0..10) {
            val c = 0.6f + i * 0.1f
            add(EffectCategory.COLOR, 1, "Contrast ${"%.1f".format(c)}", f(0f, c, 1f), hue = 220f)
        }
    }

    private fun duotones() {
        for (h in 0 until 360 step 15) {
            for (contrast in listOf(1f, 1.3f, 1.7f)) {
                add(
                    EffectCategory.COLOR, 2, "Duotone ${deg(h)} · ${"%.1f".format(contrast)}",
                    rgba(h.toFloat(), 0.9f, 0.25f, 1f), rgba(h + 40f, 0.5f, 1f, 1f), f(contrast), hue = h.toFloat(),
                )
            }
        }
    }

    private fun gradientMaps() {
        val named = listOf(
            Triple("Thermal", f(0f, 0f, 0.3f), Triple(f(1f, 0.1f, 0.1f), f(1f, 1f, 0.2f), 0f)),
            Triple("Ocean", f(0f, 0.05f, 0.2f), Triple(f(0f, 0.5f, 0.7f), f(0.8f, 1f, 1f), 190f)),
            Triple("Forest", f(0.02f, 0.1f, 0.05f), Triple(f(0.2f, 0.6f, 0.2f), f(0.9f, 1f, 0.6f), 120f)),
            Triple("Candy", f(0.3f, 0.05f, 0.4f), Triple(f(1f, 0.4f, 0.7f), f(1f, 0.95f, 0.8f), 320f)),
            Triple("Fire", f(0.1f, 0f, 0f), Triple(f(0.9f, 0.2f, 0f), f(1f, 0.9f, 0.3f), 15f)),
            Triple("Ice", f(0f, 0.05f, 0.2f), Triple(f(0.4f, 0.7f, 1f), f(1f, 1f, 1f), 210f)),
            Triple("Neon", f(0.05f, 0f, 0.2f), Triple(f(1f, 0f, 0.8f), f(0f, 1f, 1f), 300f)),
            Triple("Rose", f(0.15f, 0.02f, 0.08f), Triple(f(0.9f, 0.35f, 0.5f), f(1f, 0.9f, 0.9f), 345f)),
            Triple("Gold", f(0.1f, 0.05f, 0f), Triple(f(0.8f, 0.55f, 0.1f), f(1f, 0.95f, 0.6f), 45f)),
            Triple("Toxic", f(0.02f, 0.08f, 0f), Triple(f(0.4f, 0.9f, 0f), f(0.95f, 1f, 0.5f), 85f)),
            Triple("Dusk", f(0.05f, 0.03f, 0.15f), Triple(f(0.6f, 0.25f, 0.5f), f(1f, 0.75f, 0.5f), 275f)),
            Triple("Mono Blue", f(0f, 0f, 0.1f), Triple(f(0.2f, 0.4f, 0.9f), f(0.9f, 0.95f, 1f), 225f)),
        )
        for ((name, dark, rest) in named) {
            add(EffectCategory.COLOR, 3, "Gradient · $name", dark, rest.first, rest.second, hue = rest.third)
        }
        for (h in 0 until 360 step 10) {
            add(
                EffectCategory.COLOR, 3, "Gradient ${deg(h)}",
                rgba(h.toFloat(), 0.8f, 0.15f, 1f), rgba(h + 25f, 0.8f, 0.8f, 1f), rgba(h + 55f, 0.35f, 1f, 1f), hue = h.toFloat(),
            )
        }
    }

    // ----------------------------------------------------------------------------------- light

    private fun vignettes() {
        val colors = listOf(
            "Black" to f(0f, 0f, 0f), "White" to f(1f, 1f, 1f), "Warm" to f(0.25f, 0.06f, 0f), "Cool" to f(0f, 0.06f, 0.25f),
        )
        for ((strength, sLabel) in listOf(0.4f to "Light", 0.7f to "Medium", 1f to "Heavy")) {
            for ((radius, rLabel) in listOf(0.35f to "Wide", 0.5f to "Normal", 0.65f to "Tight")) {
                for ((cName, c) in colors) {
                    add(EffectCategory.LIGHT, 4, "Vignette · $cName $sLabel $rLabel", f(strength, radius, 0.5f), c, hue = 30f)
                }
            }
        }
    }

    private fun glows() {
        val tints = listOf("White" to f(1f, 1f, 1f), "Warm" to f(1f, 0.85f, 0.6f), "Cool" to f(0.7f, 0.85f, 1f))
        for (th in listOf(0.4f, 0.55f, 0.7f)) {
            for (r in listOf(0.008f, 0.016f, 0.03f)) {
                for (amt in listOf(0.8f, 1.4f)) {
                    for ((tName, t) in tints) {
                        add(EffectCategory.LIGHT, 30, "Glow · $tName ${"%.0f".format(th * 100)}/${"%.0f".format(r * 1000)}/${"%.1f".format(amt)}", f(th, r, amt), t, hue = 50f)
                    }
                }
            }
        }
    }

    private fun lightLeaks() {
        val spots = listOf(f(0.1f, 0.5f), f(0.5f, 0.1f), f(0.9f, 0.6f))
        val spotNames = listOf("Left", "Top", "Right")
        for (h in 0 until 360 step 30) {
            for ((i, spot) in spots.withIndex()) {
                for ((drift, dName) in listOf(0f to "Still", 0.15f to "Drift")) {
                    add(EffectCategory.LIGHT, 33, "Light Leak ${deg(h)} · ${spotNames[i]} $dName", f(spot[0], spot[1], 0.35f, drift), rgba(h.toFloat(), 0.75f, 0.9f, 1f), hue = h.toFloat())
                }
            }
        }
    }

    private fun brightnessPulse() {
        for (depth in listOf(0.1f, 0.25f, 0.5f)) {
            for (speed in listOf(0.5f, 1f, 2f, 4f)) {
                add(EffectCategory.LIGHT, 44, "Pulse · ${"%.0f".format(depth * 100)}% @ ${"%.1f".format(speed)}Hz", f(depth, speed), hue = 55f)
            }
        }
    }

    // ------------------------------------------------------------------------------------ retro

    private fun grains() {
        for (amount in listOf(0.08f, 0.15f, 0.25f, 0.4f)) {
            for (cells in listOf(180f to "Coarse", 300f to "Medium", 540f to "Fine")) {
                for ((mono, mName) in listOf(1f to "Mono", 0f to "Colour")) {
                    add(EffectCategory.RETRO, 5, "Grain · ${"%.0f".format(amount * 100)}% ${cells.second} $mName", f(amount, cells.first, mono), hue = 40f)
                }
            }
        }
    }

    private fun crts() {
        for (lines in listOf(120f, 240f, 360f, 540f, 800f)) {
            for (strength in listOf(0.2f, 0.4f, 0.6f)) {
                for (curve in listOf(0f, 0.15f, 0.35f)) {
                    add(EffectCategory.RETRO, 23, "CRT · ${"%.0f".format(lines)} lines ${"%.0f".format(strength * 100)}% curve ${"%.2f".format(curve)}", f(lines, strength, curve), hue = 150f)
                }
            }
        }
    }

    private fun vhs() {
        for (intensity in listOf(0.5f, 1f, 1.5f, 2.2f, 3f)) {
            for (noise in listOf(0.3f, 0.7f, 1.2f)) {
                add(EffectCategory.RETRO, 24, "VHS · ${"%.1f".format(intensity)} / ${"%.1f".format(noise)}", f(intensity, noise), hue = 270f)
            }
        }
    }

    private fun flickers() {
        for (amount in listOf(0.1f, 0.2f, 0.35f, 0.5f)) {
            for (rate in listOf(6f, 12f, 24f)) {
                add(EffectCategory.RETRO, 32, "Flicker · ${"%.0f".format(amount * 100)}% @ ${"%.0f".format(rate)}", f(amount, rate), hue = 60f)
            }
        }
    }

    private fun oldFilm() {
        for (flicker in listOf(0.1f, 0.25f)) {
            for (scratch in listOf(0.5f, 1f)) {
                for (grain in listOf(0.08f, 0.2f)) {
                    for (sepia in listOf(0f, 0.8f)) {
                        add(EffectCategory.RETRO, 35, "Old Film · F${"%.2f".format(flicker)} S${"%.1f".format(scratch)} G${"%.2f".format(grain)}${if (sepia > 0f) " Sepia" else ""}", f(flicker, scratch, grain, sepia), hue = 35f)
                    }
                }
            }
        }
    }

    private fun nightVision() {
        for (gain in listOf(1.2f, 1.6f, 2f)) {
            for (noise in listOf(0.1f, 0.3f)) {
                add(EffectCategory.RETRO, 36, "Night Vision · ${"%.1f".format(gain)}x ${"%.1f".format(noise)}", f(gain, noise), hue = 120f)
            }
        }
    }

    // ------------------------------------------------------------------------------------ blur

    private fun blurs() {
        for (r in listOf(0.004f, 0.008f, 0.012f, 0.016f, 0.02f, 0.025f, 0.03f, 0.035f, 0.04f, 0.05f, 0.06f, 0.08f)) {
            add(EffectCategory.BLUR, 6, "Blur · ${"%.1f".format(r * 100)}%", f(r), hue = 200f)
        }
        val centers = listOf("Centre" to f(0.5f, 0.5f), "Left" to f(0.3f, 0.5f), "Right" to f(0.7f, 0.5f))
        for ((cName, c) in centers) {
            for (s in listOf(0.05f, 0.1f, 0.15f, 0.2f, 0.3f, 0.4f, 0.5f, 0.7f)) {
                add(EffectCategory.BLUR, 7, "Zoom Blur · $cName ${"%.2f".format(s)}", f(c[0], c[1], s), hue = 215f)
            }
        }
        for ((o, oName) in listOf(0f to "Horizontal", 1f to "Vertical")) {
            for (w in listOf(0.08f, 0.15f, 0.22f)) {
                for (r in listOf(0.03f, 0.06f)) {
                    add(EffectCategory.BLUR, 8, "Tilt Shift · $oName ${"%.2f".format(w)}/${"%.2f".format(r)}", f(o, 0.5f, w, r), hue = 180f)
                }
            }
        }
        for (a in 0 until 8) {
            for (len in listOf(0.03f, 0.06f, 0.1f, 0.15f, 0.2f)) {
                add(EffectCategory.BLUR, 9, "Motion Blur · ${deg(a * 45)} ${"%.2f".format(len)}", f(a / 8f, len), hue = 230f)
            }
        }
    }

    // ---------------------------------------------------------------------------------- artistic

    private fun pixelAndHalftone() {
        for (cells in listOf(16, 24, 32, 48, 64, 80, 100, 128, 160, 200, 256, 320)) {
            add(EffectCategory.ARTISTIC, 10, "Pixelate · $cells", f(cells.toFloat()), hue = 100f)
        }
        for (cells in listOf(30, 45, 60, 80, 100, 130)) {
            for ((mono, mName) in listOf(0f to "Colour", 1f to "Mono")) {
                add(EffectCategory.ARTISTIC, 11, "Halftone · $cells $mName", f(cells.toFloat(), mono), hue = 310f)
            }
        }
    }

    private fun thresholds() {
        val schemes = listOf(
            Triple("B&W", f(0.02f, 0.02f, 0.02f), f(1f, 1f, 1f)),
            Triple("Blue/Yellow", f(0.05f, 0.1f, 0.5f), f(1f, 0.9f, 0.2f)),
            Triple("Red/Cream", f(0.55f, 0.05f, 0.1f), f(1f, 0.95f, 0.8f)),
            Triple("Navy/Pink", f(0.05f, 0.05f, 0.25f), f(1f, 0.6f, 0.8f)),
            Triple("Green/White", f(0.0f, 0.3f, 0.12f), f(1f, 1f, 1f)),
        )
        for (level in listOf(0.2f, 0.3f, 0.4f, 0.5f, 0.6f, 0.7f)) {
            for ((name, dark, light) in schemes) {
                add(EffectCategory.ARTISTIC, 12, "Threshold · $name ${"%.1f".format(level)}", f(level), dark, light, hue = 15f)
            }
        }
    }

    private fun edges() {
        for (strength in listOf(1.5f, 3f, 5f)) {
            add(EffectCategory.ARTISTIC, 25, "Edges · White ${"%.1f".format(strength)}", f(strength, 0f), hue = 0f)
            add(EffectCategory.ARTISTIC, 25, "Sketch · Ink ${"%.1f".format(strength)}", f(strength, 1f), hue = 30f)
        }
        for (h in 0 until 360 step 45) {
            for (strength in listOf(2f, 4f)) {
                add(EffectCategory.ARTISTIC, 25, "Outline ${deg(h)} · ${"%.0f".format(strength)}", f(strength, 2f), rgba(h.toFloat(), 0.9f, 1f, 1f), hue = h.toFloat())
            }
        }
        for (h in 0 until 360 step 30) {
            for (strength in listOf(2f, 4f)) {
                add(EffectCategory.ARTISTIC, 25, "Neon Edges ${deg(h)} · ${"%.0f".format(strength)}", f(strength, 3f), rgba(h.toFloat(), 0.9f, 1f, 1f), hue = h.toFloat())
            }
        }
    }

    private fun embosses() {
        for (a in 0 until 8) {
            for (s in listOf(1.5f, 3f)) {
                add(EffectCategory.ARTISTIC, 26, "Emboss · ${deg(a * 45)} ${"%.1f".format(s)}", f(a / 8f, s), hue = 200f)
            }
        }
    }

    private fun posterize() {
        for (levels in listOf(2, 3, 4, 5, 6, 8, 10, 12)) {
            for ((sat, sName) in listOf(1f to "Natural", 1.5f to "Bold")) {
                add(EffectCategory.ARTISTIC, 27, "Posterize · $levels $sName", f(levels.toFloat(), sat), hue = 350f)
            }
        }
    }

    private fun invert() {
        add(EffectCategory.ARTISTIC, 28, "Invert", f(0f), hue = 180f)
        for (t in listOf(0.2f, 0.3f, 0.4f, 0.5f, 0.6f, 0.7f, 0.8f)) {
            add(EffectCategory.ARTISTIC, 28, "Solarize · ${"%.1f".format(t)}", f(1f, t), hue = 170f)
        }
    }

    private fun sharpen() {
        for (a in listOf(0.5f, 1f, 1.5f, 2f, 3f, 4f)) {
            add(EffectCategory.ARTISTIC, 29, "Sharpen · ${"%.1f".format(a)}", f(a), hue = 190f)
        }
    }

    // ------------------------------------------------------------------------------------ glitch

    private fun chromatic() {
        for (amount in listOf(0.003f, 0.006f, 0.01f, 0.015f, 0.02f, 0.03f, 0.04f, 0.06f)) {
            for (a in listOf(0f, 0.125f, 0.25f, 0.375f, 0.5f, 0.625f)) {
                add(EffectCategory.GLITCH, 13, "RGB Split · ${"%.1f".format(amount * 100)}% ${deg((a * 360).toInt())}", f(amount, a), hue = 0f)
            }
        }
    }

    private fun glitches() {
        for (intensity in listOf(0.3f, 0.5f, 0.7f, 0.9f, 1.2f)) {
            for (bands in listOf(12f, 24f, 48f, 96f)) {
                for (speed in listOf(0.5f, 1f, 2f)) {
                    add(EffectCategory.GLITCH, 14, "Glitch · ${"%.1f".format(intensity)} × ${"%.0f".format(bands)} @ ${"%.1f".format(speed)}", f(intensity, bands, speed), hue = 320f)
                }
            }
        }
    }

    private fun staticNoise() {
        for (amount in listOf(0.2f, 0.4f, 0.6f, 0.8f, 1f)) {
            for ((roll, rName) in listOf(0f to "Still", 0.3f to "Rolling")) {
                add(EffectCategory.GLITCH, 38, "Static · ${"%.0f".format(amount * 100)}% $rName", f(amount, roll), hue = 0f)
            }
        }
    }

    // ----------------------------------------------------------------------------------- distort

    private fun waves() {
        for (amp in listOf(0.006f, 0.015f, 0.03f, 0.05f)) {
            for (freq in listOf(2f, 4f, 8f, 14f, 24f)) {
                for (speed in listOf(0.3f, 0.8f, 1.5f)) {
                    for ((o, oName) in listOf(0f to "H", 1f to "V")) {
                        add(EffectCategory.DISTORT, 17, "Wave $oName · ${"%.1f".format(amp * 100)}% × ${"%.0f".format(freq)} @ ${"%.1f".format(speed)}", f(amp, freq, speed, o), hue = 195f)
                    }
                }
            }
        }
    }

    private fun ripples() {
        for (amp in listOf(0.004f, 0.01f, 0.02f, 0.035f)) {
            for (freq in listOf(4f, 8f, 14f, 24f)) {
                for (speed in listOf(0.3f, 0.8f, 1.6f)) {
                    add(EffectCategory.DISTORT, 18, "Ripple · ${"%.1f".format(amp * 100)}% × ${"%.0f".format(freq)} @ ${"%.1f".format(speed)}", f(amp, freq, speed), hue = 185f)
                }
            }
        }
    }

    private fun mirrors() {
        val names = listOf("Left to Right", "Right to Left", "Top to Bottom", "Bottom to Top", "Quad")
        for ((i, n) in names.withIndex()) add(EffectCategory.DISTORT, 19, "Mirror · $n", f(i.toFloat()), hue = 250f + i * 10f)
    }

    private fun kaleidoscopes() {
        for (seg in listOf(3, 4, 5, 6, 8, 10, 12, 16)) {
            for (speed in listOf(0f, 0.3f, 0.8f)) {
                add(EffectCategory.DISTORT, 20, "Kaleidoscope · $seg ${if (speed == 0f) "Still" else "Spin ${"%.1f".format(speed)}"}", f(seg.toFloat(), speed), hue = 300f)
            }
        }
    }

    private fun lenses() {
        for (s in listOf(-1.5f, -1f, -0.6f, -0.3f, 0.3f, 0.6f, 1f, 1.5f, 2f, 3f)) {
            add(EffectCategory.DISTORT, 21, if (s > 0) "Bulge · ${"%.1f".format(s)}" else "Pinch · ${"%.1f".format(-s)}", f(s), hue = 160f)
        }
    }

    private fun swirls() {
        for (t in listOf(-1f, -0.6f, -0.3f, 0.3f, 0.6f, 1f, 1.5f)) {
            for (r in listOf(0.35f, 0.6f, 0.9f)) {
                add(EffectCategory.DISTORT, 22, "Swirl · ${"%.1f".format(t)} r${"%.2f".format(r)}", f(t, r), hue = 260f)
            }
        }
    }

    // ------------------------------------------------------------------------------------ motion

    private fun shakes() {
        for (amp in listOf(0.004f, 0.008f, 0.012f, 0.02f, 0.03f, 0.045f)) {
            for (speed in listOf(0.3f, 0.6f, 1f, 1.6f, 2.5f)) {
                add(EffectCategory.MOTION, 15, "Shake · ${"%.1f".format(amp * 100)}% @ ${"%.1f".format(speed)}", f(amp, speed), hue = 25f)
            }
        }
    }

    private fun pulses() {
        for (depth in listOf(0.05f, 0.1f, 0.15f, 0.2f, 0.3f, 0.45f)) {
            for (speed in listOf(0.5f, 1f, 1.5f, 2f, 3f)) {
                add(EffectCategory.MOTION, 16, "Zoom Pulse · ${"%.0f".format(depth * 100)}% @ ${"%.1f".format(speed)}Hz", f(depth, speed), hue = 35f)
            }
        }
    }

    private fun strobes() {
        for ((color, cName) in listOf(f(1f, 1f, 1f) to "White", f(0f, 0f, 0f) to "Black")) {
            for (speed in listOf(1f, 2f, 3f, 4f, 6f, 8f)) {
                for (intensity in listOf(0.3f, 0.6f, 0.9f)) {
                    add(EffectCategory.MOTION, 31, "Strobe $cName · ${"%.0f".format(speed)}Hz ${"%.0f".format(intensity * 100)}%", f(speed, intensity), color, hue = 55f)
                }
            }
        }
    }

    private fun slowZooms() {
        val ranges = listOf(1f to 1.25f, 1f to 1.5f, 1f to 2f, 1.5f to 1f, 2f to 1f, 1.25f to 1f)
        for ((pan, pName) in listOf(0f to "", 1f to " + Pan")) {
            for ((from, to) in ranges) {
                for (dur in listOf(2f, 4f, 8f)) {
                    add(EffectCategory.MOTION, 42, "Slow Zoom ${"%.2f".format(from)}→${"%.2f".format(to)} · ${"%.0f".format(dur)}s$pName", f(from, to, dur, pan), hue = 70f)
                }
            }
        }
    }

    // ------------------------------------------------------------------------------------- color

    private fun hueCycles() {
        for (speed in listOf(0.05f, 0.1f, 0.2f, 0.35f, 0.5f, 0.8f, 1.2f, 2f)) {
            for (sat in listOf(1f, 1.4f)) {
                add(EffectCategory.COLOR, 37, "Hue Cycle · ${"%.2f".format(speed)}/s S${"%.1f".format(sat)}", f(speed, sat), hue = 90f + speed * 100f)
            }
        }
    }

    private fun colorSplash() {
        for (h in 0 until 12) {
            for (w in listOf(0.04f, 0.08f, 0.14f)) {
                add(EffectCategory.COLOR, 43, "Colour Splash ${deg(h * 30)} · ${"%.2f".format(w)}", f(h / 12f, w), hue = h * 30f)
            }
        }
    }

    // ------------------------------------------------------------------------------------- frame

    private fun tiles() {
        for (cols in listOf(2, 3, 4, 5, 6)) {
            add(EffectCategory.FRAME, 34, "Tile · ${cols}×", f(cols.toFloat(), 0f), hue = 140f)
            add(EffectCategory.FRAME, 34, "Mirror Tile · ${cols}×", f(cols.toFloat(), 1f), hue = 150f)
        }
    }

    private fun bars() {
        for ((color, cName) in listOf(f(0f, 0f, 0f) to "Black", f(1f, 1f, 1f) to "White")) {
            for (ratio in listOf(2.76f, 2.39f, 2f, 1.85f, 1.66f)) {
                add(EffectCategory.FRAME, 39, "Cinema Bars · ${"%.2f".format(ratio)} $cName", f(ratio), color, hue = 0f)
            }
        }
    }

    private fun flips() {
        listOf("Flip Horizontal", "Flip Vertical", "Rotate 180°").forEachIndexed { i, n ->
            add(EffectCategory.FRAME, 40, n, f(i.toFloat()), hue = 100f + i * 20f)
        }
    }

    private fun rotations() {
        for (angle in listOf(-0.25f, -0.125f, -0.0625f, -0.03f, 0.03f, 0.0625f, 0.125f, 0.25f, 0.5f)) {
            for (zoom in listOf(1f, 1.3f, 1.7f)) {
                add(EffectCategory.FRAME, 41, "Rotate ${deg((angle * 360).toInt())} · ${"%.1f".format(zoom)}x", f(angle, zoom), hue = 130f)
            }
        }
    }
}

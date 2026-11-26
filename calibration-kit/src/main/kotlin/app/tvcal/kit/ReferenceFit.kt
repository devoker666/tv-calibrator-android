package app.tvcal.kit

import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * Making a camera profile without a colorimeter: a display whose colours can be trusted (a factory-
 * calibrated laptop screen showing colour-managed sRGB patches) stands in for the meter. Each patch's
 * real colour is worked out from its sRGB value, the phone reads it, and the camera RGB -> XYZ matrix is
 * fitted to the pairs, the way the Mac lab tool fits one against a colorimeter.
 *
 * Not part of upstream. The result is only as good as the reference display, and holds best on TVs that
 * make light the way it does (LCD with an LED backlight).
 */
object ReferenceFit {
    /** One patch: 8-bit sRGB, as a web page shows it. */
    data class Patch(val id: String, val r: Int, val g: Int, val b: Int) {
        val css: String get() = "rgb($r,$g,$b)"
        val isBlack: Boolean get() = r == 0 && g == 0 && b == 0
    }

    data class Sample(val patch: Patch, val camera: Vec3)

    data class PatchError(val id: String, val de: Double)

    data class Result(
        /** Camera RGB (dark-corrected signal per second) -> XYZ in cd/m². */
        val matrix: Mat3,
        /** How well the fitted matrix reproduces the reference patches (dE2000). Not accuracy against a meter. */
        val deAvg: Double,
        val deMax: Double,
        val errors: List<PatchError>,
    )

    /** Black first (its reading is the display's leakage plus room light, taken off every other patch). */
    val patches: List<Patch> = buildList {
        add(Patch("black", 0, 0, 0))
        add(Patch("white", 255, 255, 255))
        for (p in listOf(80, 65, 50, 35, 20)) {
            val v = (p * 255 / 100.0).roundToInt()
            add(Patch("grey$p", v, v, v))
        }
        val hues = listOf("red" to Triple(1, 0, 0), "green" to Triple(0, 1, 0), "blue" to Triple(0, 0, 1),
            "cyan" to Triple(0, 1, 1), "magenta" to Triple(1, 0, 1), "yellow" to Triple(1, 1, 0))
        for ((n, c) in hues) add(Patch(n, c.first * 255, c.second * 255, c.third * 255))
        for ((n, c) in hues) add(Patch("$n-mid", c.first * 153, c.second * 153, c.third * 153))
        // pastels: every channel lit, the mixes a white-balance error shows up in
        for ((n, c) in hues) {
            add(Patch("$n-pale", 153 + c.first * 102, 153 + c.second * 102, 153 + c.third * 102))
        }
    }

    fun srgbToLinear(v: Double): Double = if (v <= 0.04045) v / 12.92 else ((v + 0.055) / 1.055).pow(2.4)

    /** The patch's real colour on an accurate sRGB display whose white is `whiteNits` cd/m². */
    fun targetXYZ(p: Patch, whiteNits: Double): Vec3 {
        val lin = Vec3(srgbToLinear(p.r / 255.0), srgbToLinear(p.g / 255.0), srgbToLinear(p.b / 255.0))
        return ColourMath.matvec(ColourMath.m709, lin) * whiteNits
    }

    /**
     * Fits the matrix. Each patch counts by its chromaticity, not its brightness (weights of 1 / (X+Y+Z)),
     * so dark greys matter as much as white. Null when there's too little to go on.
     */
    fun fit(samples: List<Sample>, whiteNits: Double): Result? {
        val black = samples.firstOrNull { it.patch.isBlack }?.camera ?: Vec3.ZERO
        val rows = samples.filter { !it.patch.isBlack }.map { s ->
            Triple(s.patch, (s.camera - black).map { if (it > 0) it else 0.0 }, targetXYZ(s.patch, whiteNits))
        }.filter { it.second.sum() > 0 }
        if (rows.size < 6) return null
        val a = Array(3) { DoubleArray(3) }      // sum of w² c cᵀ
        val b = Array(3) { DoubleArray(3) }      // sum of w² X cᵀ
        for ((_, c, x) in rows) {
            val w = 1 / x.sum()
            val w2 = w * w
            for (i in 0 until 3) for (j in 0 until 3) {
                a[i][j] += w2 * c[i] * c[j]
                b[i][j] += w2 * x[i] * c[j]
            }
        }
        val am: Mat3 = a.map { it.toList() }
        val det = am[0][0] * (am[1][1] * am[2][2] - am[1][2] * am[2][1]) -
            am[0][1] * (am[1][0] * am[2][2] - am[1][2] * am[2][0]) +
            am[0][2] * (am[1][0] * am[2][1] - am[1][1] * am[2][0])
        val scale = abs(am[0][0] * am[1][1] * am[2][2])
        if (!(scale > 0) || abs(det) < 1e-9 * scale) return null      // the patches didn't differ in colour
        val m = ColourMath.matmul(b.map { it.toList() }, ColourMath.inverse(am))
        if (m.any { row -> row.any { !it.isFinite() } }) return null
        val white = ColourMath.xyYToXYZ(ColourMath.d65, whiteNits)
        val errors = rows.map { (p, c, x) ->
            PatchError(p.id, ColourMath.de2000(ColourMath.xyzToLab(ColourMath.matvec(m, c), white), ColourMath.xyzToLab(x, white)))
        }
        return Result(m, errors.sumOf { it.de } / errors.size, errors.maxOf { it.de }, errors)
    }
}

package app.tvcal.kit

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sqrt

// Guided calibration: the TV plays one pattern at a time (a 10-minute file from the USB stick), the
// camera reads continuously, and the app says in plain words which control to move and which way.

/** The patches each guided step uses. */
data class GuidePlan(
    /** Bright end (Gain) and dark end (Offset) patches. */
    val gain: String,
    val offset: String,
    /** Greys for the bright / middle / dark check. */
    val check: List<String>,
    /** Greys of the before/after quick check (the colours are added to them). */
    val quick: List<String>,
    /** Greys for multipoint fine-tuning. */
    val fine: List<String>,
) {
    /** The before/after check: the quick greys plus the six colours. */
    val quickWithColours: List<String> get() = quick + Patterns.colourIDs

    companion object {
        fun forHDR(hdr: Boolean): GuidePlan =
            if (hdr) GuidePlan(gain = "G65", offset = "G35", check = listOf("G65", "G50", "G35"),
                quick = Patterns.quickIDs(true).take(6), fine = listOf("G40", "G50", "G60", "G70"))
            else GuidePlan(gain = "W0", offset = "G30", check = listOf("W0", "G50", "G30"),
                quick = Patterns.quickIDs(false).take(6), fine = listOf("G20", "G40", "G60", "G80"))
    }
}

/** A colour the TV can't reach with its current primaries: how close it can get. */
data class OutOfReach(
    /** Sliders that would have to go below zero ("R", "G", "B"). */
    val channels: List<String>,
    val bestDE: Double,
)

/** Plain-language state of one pattern: how far off it is, and what to do about it. */
data class LiveReading(
    val id: String,
    val name: String,
    val kind: PatchKind,
    val Y: Double,
    val xy: Point2,
    val uv: Point2,
    val d65uv: Point2,

    // greys and whites
    /** Red and blue relative to green, minus 1 (0 = on target). */
    val qR: Double? = null,
    val qB: Double? = null,
    val de: Double? = null,
    val ok: Boolean = false,

    // colours
    val tuv: Point2? = null,
    val hue: Double? = null,
    val sat: Double? = null,
    val lum: Double? = null,
    val toward: String? = null,
    /** R/G/B slider menus: which slider moves this colour toward its target (share of the main slider). */
    val rgbHint: Vec3? = null,
    /** The hint uses ideal primaries (the Before check didn't measure all three). */
    val rgbApprox: Boolean = false,
    val outOfReach: OutOfReach? = null,

    // filled in by the live session
    val steady: Boolean = false,
    val averaged: Int = 0,
    val need: Int = 3,
    val jitter: Double = 0.0,
    val latestY: Double = 0.0,
    val mismatch: String? = null,
)

/** The result of [Guided.settledAverage]: the XYZ, how many readings were averaged, and the wobble as a fraction. */
data class SettledAverage(val xyz: Vec3, val count: Int, val wobble: Double)

object Guided {
    fun liveReading(patch: Patch, xyz: Vec3, hdr: Boolean, whiteY: Double?, basis: List<Vec3>?): LiveReading {
        val p = patch
        val XYZ = xyz
        val xy = ColourMath.xyzToXY(XYZ)
        val out = LiveReading(id = p.id, name = p.name, kind = p.kind, Y = XYZ.y, xy = xy, uv = ColourMath.upvp(xy),
            d65uv = ColourMath.upvp(ColourMath.d65))
        if (p.kind == PatchKind.WHITE || p.kind == PatchKind.GREY) {
            val rgb = ColourMath.xyzToRGB709(XYZ)
            val g = if (rgb.y > 0) rgb.y else 1e-9
            val qR = rgb.x / g - 1
            val qB = rgb.z / g - 1
            return out.copy(qR = qR, qB = qB, de = ColourMath.whiteDE(XYZ),
                ok = abs(qR) <= 0.012 && abs(qB) <= 0.012)
        }
        val targets = Patterns.colourTargets(hdr)
        val tg = targets[p.id] ?: return out
        val lvl = Analysis.colourLevel(hdr)
        val wY: Double? = if ((whiteY ?: 0.0) != 0.0) whiteY else if (hdr) 100.0 else null
        val m = ColourMath.polar(xy)
        val t = ColourMath.polar(tg.xy)
        val hue = ColourMath.wrap(m.angle - t.angle)
        val sat = (m.r / t.r - 1) * 100
        var lum: Double? = null
        var de: Double? = null
        if (wY != null) {
            val expY = wY * tg.Yrel * lvl
            val Wn = ColourMath.xyYToXYZ(ColourMath.d65, wY)
            lum = (XYZ.y / expY - 1) * 100
            de = ColourMath.de2000(ColourMath.xyzToLab(XYZ, Wn),
                ColourMath.xyzToLab(ColourMath.xyYToXYZ(tg.xy, expY), Wn))
        }
        var toward: String? = null
        val i = Patterns.hueOrder.indexOf(p.id)
        if (i >= 0) {
            for (cand in listOf(Patterns.hueOrder[(i + 1) % 6], Patterns.hueOrder[(i + 5) % 6])) {
                val c = targets[cand] ?: continue
                if ((ColourMath.wrap(ColourMath.polar(c.xy).angle - t.angle) > 0) == (hue > 0)) {
                    toward = cand
                }
            }
        }
        val ok = if (de != null) de <= 2.0 else abs(hue) < 2 && abs(sat) < 3

        var b = basis
        var rgbApprox = false
        if (wY != null && (b == null || b.isEmpty())) {
            // no measured primaries: use the standard ones - the direction of each slider hint is
            // still right, only the size is approximate
            b = listOf("RED", "GREEN", "BLUE").map {
                val std = targets.getValue(it)
                ColourMath.xyYToXYZ(std.xy, wY * std.Yrel * lvl)
            }
            rgbApprox = true
        }
        var rgbHint: Vec3? = null
        var outOfReach: OutOfReach? = null
        if (b != null && b.size == 3 && wY != null) {
            val M: Mat3 = List(3) { r -> List(3) { c -> b[c][r] } }
            val targetXYZ = ColourMath.xyYToXYZ(tg.xy, wY * tg.Yrel * lvl)
            val cur = ColourMath.solve3(M, XYZ)
            val tgt = ColourMath.solve3(M, targetXYZ)
            val peak = swiftMax(tgt.x, tgt.y, tgt.z)
            // each change as a share of the colour's main slider, so a tiny trace of green on red
            // doesn't outrank red being 25% too bright
            val hint = (tgt - cur) / swiftMax(peak, 1e-6)
            if (hint.x.isFinite() && hint.y.isFinite() && hint.z.isFinite()) {
                rgbHint = hint
                // A slider can't go below zero. If the target needs a negative amount of a primary, it
                // lies outside what this TV's red, green and blue can mix: say so, and how close it can get.
                val short = (0 until 3).filter { tgt[it] < -0.02 * peak }
                if (short.isNotEmpty()) {
                    val reach = Vec3(swiftMax(0.0, tgt.x), swiftMax(0.0, tgt.y), swiftMax(0.0, tgt.z))
                    val XYZr = ColourMath.matvec(M, reach)
                    val Wn = ColourMath.xyYToXYZ(ColourMath.d65, wY)
                    val best = ColourMath.de2000(ColourMath.xyzToLab(XYZr, Wn), ColourMath.xyzToLab(targetXYZ, Wn))
                    outOfReach = OutOfReach(channels = short.map { listOf("R", "G", "B")[it] }, bestDE = pyRound(best, 1))
                }
            }
        }
        return out.copy(tuv = ColourMath.upvp(tg.xy), hue = hue, sat = sat, lum = lum, de = de, toward = toward, ok = ok,
            rgbHint = rgbHint, rgbApprox = rgbApprox, outOfReach = outOfReach)
    }

    /**
     * Averages the readings since the last real change on the TV.
     *
     * Some TVs (Samsung Micro RGB, many mini-LEDs) wobble from reading to reading. Averaging hides the
     * wobble, but a long average would also hide the effect of a click on the remote. So: judge the
     * normal wobble from reading-to-reading steps, find the point where the average clearly shifted (a
     * setting change) and average only the readings after it.
     * Returns the XYZ, how many readings were averaged, and the wobble as a fraction.
     */
    fun settledAverage(rs: List<Vec3>): SettledAverage {
        val n = rs.size
        if (n == 0) return SettledAverage(Vec3(0.0, 0.0, 0.0), 0, 0.0)
        // per reading: [X/Y, Z/Y]
        val cs: List<DoubleArray> = rs.map { doubleArrayOf(it.x / swiftMax(it.y, 1e-6), it.z / swiftMax(it.y, 1e-6)) }
        val sig = DoubleArray(2)
        for (k in 0 until 2) {
            val d = cs.zipWithNext { a, b -> abs(a[k] - b[k]) }.sorted()
            var scale = cs.map { abs(it[k]) }.swiftMaxOrNull() ?: 0.0
            if (scale == 0.0) scale = 1.0
            sig[k] = swiftMax(if (d.isEmpty()) 0.0 else d[d.size / 2] / 0.954, 0.0015 * scale, 1e-6)
        }
        var start = 0
        var best = 0.0
        for (m in 2 until n - 1) {          // last m readings vs the ones before them
            val old = cs.subList(0, n - m)
            val new = cs.subList(n - m, n)
            var t = Double.NEGATIVE_INFINITY
            for (k in 0 until 2) {
                val meanNew = new.sumOf { it[k] } / m.toDouble()
                val meanOld = old.sumOf { it[k] } / old.size.toDouble()
                t = swiftMax(t, abs(meanNew - meanOld) / (sig[k] * sqrt(1 / m.toDouble() + 1 / old.size.toDouble())))
            }
            if (t > 4.0 && t > best) {
                best = t
                start = n - m
            }
        }
        if (n - start == 1) {
            start = n - 1
        } else if (n >= 2 && start == 0) {
            // a big jump on the very newest reading: show it straight away
            val jump = (0 until 2).map { abs(cs[n - 1][it] - cs[n - 2][it]) / (sig[it] * 1.414) }.swiftMaxOrNull() ?: 0.0
            if (jump > 6) start = n - 1
        }
        val tail = (max(start, n - 10) until n).toList()
        val m = tail.size.toDouble()
        val cx = tail.sumOf { cs[it][0] } / m
        val cz = tail.sumOf { cs[it][1] } / m
        val Y = tail.sumOf { rs[it].y } / m
        val wobble = (0 until 2).map { sig[it] / swiftMax(abs(cs[n - 1][it]), 0.05) }.swiftMaxOrNull() ?: 0.0
        return SettledAverage(Vec3(cx * Y, Y, cz * Y), tail.size, pyRound(wobble, 4))
    }

    /** How many averaged readings it takes to call a reading steady, for how jumpy this TV is. */
    fun readingsNeeded(jitter: Double): Int = if (jitter < 0.004) 3 else if (jitter < 0.01) 5 else 8

    /** Does the reading look like the pattern we asked for? Catches the wrong file playing. */
    fun mismatch(patch: Patch, xyz: Vec3, hdr: Boolean, whiteY: Double?): String? {
        val p = patch
        val XYZ = xyz
        if (XYZ.y <= 0) return "The camera sees black."
        val r = ColourMath.polar(ColourMath.xyzToXY(XYZ)).r
        val neutral = p.kind == PatchKind.WHITE || p.kind == PatchKind.GREY
        if (neutral && r > 0.05) return "The camera is seeing a colour, not a grey."
        if (p.kind == PatchKind.COLOUR && r < 0.03) return "The camera is seeing a grey, not a colour."
        val level = p.level
        if (whiteY != null && whiteY != 0.0 && neutral && level != null) {
            val exp = if (hdr) ColourMath.pqDecode(level) * whiteY / 100.0 else whiteY * level.pow(2.4)
            if (exp > 0 && !(0.4 < XYZ.y / exp && XYZ.y / exp < 2.5)) {
                return "The brightness doesn't match this pattern."
            }
        }
        return null
    }

    /** Everything the live view needs from the latest readings of one pattern. */
    fun evaluate(patch: Patch, readings: List<Vec3>, hdr: Boolean, whiteY: Double?, basis: List<Vec3>?): LiveReading? {
        val latest = readings.lastOrNull() ?: return null
        val avg = settledAverage(readings)
        val out = liveReading(patch, avg.xyz, hdr, whiteY, basis)
        val need = readingsNeeded(avg.wobble)
        val mismatch = mismatch(patch, avg.xyz, hdr, whiteY)
        val ok = out.ok && mismatch == null
        return out.copy(
            averaged = avg.count,
            jitter = avg.wobble,
            need = need,
            steady = ok && avg.count >= need,
            latestY = latest.y,
            mismatch = mismatch,
            ok = ok,
        )
    }
}

// The free-running live meter

data class LiveAnalysis(
    val kind: Kind,
    val Y: Double,
    val xy: Point2,
    val uv: Point2,
    val d65uv: Point2,
    // white
    val bal: Vec3? = null,
    val de: Double? = null,
    val advice: String? = null,
    // colour
    val name: String? = null,
    val sat: Double? = null,
    val hue: Double? = null,
    val tuv: Point2? = null,
) {
    enum class Kind { WHITE, COLOUR }

    companion object {
        /** Reads whatever is on screen: a white (balance + advice) or the nearest target colour. */
        fun of(xyz: Vec3, hdr: Boolean): LiveAnalysis {
            val XYZ = xyz
            val xy = ColourMath.xyzToXY(XYZ)
            val pol = ColourMath.polar(xy)
            val uv = ColourMath.upvp(xy)
            val out = LiveAnalysis(kind = Kind.WHITE, Y = XYZ.y, xy = xy, uv = uv, d65uv = ColourMath.upvp(ColourMath.d65))
            if (pol.r < 0.03) {
                val rgb = ColourMath.xyzToRGB709(XYZ)
                val bal = if (XYZ.y > 0) rgb / XYZ.y else Vec3(1.0, 1.0, 1.0)
                val vals = listOf(bal.x, bal.y, bal.z)
                // the first highest and the first lowest, as Swift's max(by:) / min(by:) pick them
                var mx = 0
                var mn = 0
                for (j in 1 until 3) {
                    if (vals[mx] < vals[j]) mx = j
                    if (vals[j] < vals[mn]) mn = j
                }
                val names = listOf("Red", "Green", "Blue")
                val advice = if (vals[mx] - vals[mn] <= 0.01) "White is on target."
                else "${names[mx]} is high and ${names[mn]} is low: lower ${names[mx]} or raise ${names[mn]}."
                return out.copy(bal = bal, de = ColourMath.whiteDE(XYZ), advice = advice)
            }
            val tg = Patterns.colourTargets(hdr)
            fun dist(id: String): Double {
                val u = ColourMath.upvp(tg.getValue(id).xy)
                return hypot(uv.x - u.x, uv.y - u.y)
            }
            var name = Patterns.colourIDs.firstOrNull() ?: "RED"
            for (cand in Patterns.colourIDs.drop(1)) {
                if (dist(cand) < dist(name)) name = cand
            }
            val target = tg.getValue(name)
            val t = ColourMath.polar(target.xy)
            return out.copy(kind = Kind.COLOUR, name = name, sat = (pol.r / t.r - 1) * 100,
                hue = ColourMath.wrap(pol.angle - t.angle), tuv = ColourMath.upvp(target.xy))
        }
    }
}

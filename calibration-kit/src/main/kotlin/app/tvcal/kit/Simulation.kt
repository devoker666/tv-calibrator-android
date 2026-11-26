package app.tvcal.kit

import kotlinx.coroutines.yield
import kotlinx.serialization.Serializable
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

// A made-up TV and meter, used by the tests and by the app's demo mode (so the app can be tried, and
// reviewed, without a TV). Ported from the Python engine's SimTV / SimMeter.

/**
 * Small, seedable random numbers (SplitMix64), so a demo TV is the same every time.
 * The seed is an unsigned 64-bit number, passed as the same bits in a Long.
 */
class SeededRandom(seed: Long) {
    private var state: ULong = seed.toULong() + GOLDEN

    fun next(): ULong {
        state += GOLDEN
        var z = state
        z = (z xor (z shr 30)) * 0xBF58_476D_1CE4_E5B9uL
        z = (z xor (z shr 27)) * 0x94D0_49BB_1331_11EBuL
        return z xor (z shr 31)
    }

    /** 0 ..< 1 */
    fun unit(): Double = (next() shr 11).toLong().toDouble() / (1L shl 53).toDouble()

    fun uniform(a: Double, b: Double): Double = a + (b - a) * unit()

    fun gauss(mu: Double, sigma: Double): Double {
        val u1 = swiftMax(unit(), 1e-12)
        val u2 = unit()
        return mu + sigma * sqrt(-2 * ln(u1)) * cos(2 * Math.PI * u2)
    }

    private companion object {
        const val GOLDEN: ULong = 0x9E37_79B9_7F4A_7C15uL
    }
}

/**
 * A TV with white-balance, gamma and colour errors that responds to menu changes roughly the way a
 * real one does (not exactly like the engine's model).
 */
class SimTV(val hdr: Boolean, state: State? = null, seed: Long = 7) {
    @Serializable
    data class State(
        val peak: Double,
        val gainErr: List<Double>,
        val offErr: List<Double>,
        val gamma: List<Double>,
        val colErr: Map<String, List<Double>>,
        val ctrl: Map<String, Double>,
        /** Each multipoint control acts this far (0-1) above its label. */
        val p20Shift: Double,
    )

    /** The TV's state. A State never changes: [apply] swaps in a new one, so a copy taken earlier stays as it was. */
    @Volatile
    var s: State

    internal val kTrue = 0.0075
    internal val gainStep = listOf(0.0045, 0.0040, 0.0055)
    internal val offStep = listOf(0.0030, 0.0035, 0.0110)        // blue offset ~3x stronger, like the Micro RGB
    internal val p20Step = listOf(0.0070, 0.0050, 0.0040)

    /** Hue/sat/lum menus in the demo: degrees, % and % per click. */
    internal val hslStep = mapOf("hue" to 1.2, "sat" to 0.9, "lum" to 1.1)

    init {
        if (state != null) {
            s = state
        } else {
            val rnd = SeededRandom(seed)
            val col = LinkedHashMap<String, List<Double>>()
            for ((n, _) in Patterns.colours) {
                col[n] = listOf(rnd.uniform(-0.06, 0.06), rnd.uniform(-0.06, 0.06), rnd.uniform(-0.06, 0.06))
            }
            s = State(
                peak = if (hdr) 700.0 else 160.0,
                gainErr = listOf(rnd.uniform(-0.06, 0.0), rnd.uniform(-0.02, 0.0), rnd.uniform(-0.06, 0.0)),
                offErr = listOf(rnd.uniform(-0.03, 0.03), rnd.uniform(-0.03, 0.03), rnd.uniform(-0.03, 0.03)),
                gamma = listOf(2.4 + rnd.uniform(-0.12, 0.12), 2.4 + rnd.uniform(-0.12, 0.12), 2.4 + rnd.uniform(-0.12, 0.12)),
                colErr = col, ctrl = emptyMap(), p20Shift = 0.0,
            )
        }
    }

    /** Menu changes, in clicks. Menus stop at +/-50. */
    fun apply(changes: Map<String, Int>) {
        val ctrl = LinkedHashMap(s.ctrl)
        for ((k, v) in changes) {
            ctrl[k] = clamp((ctrl[k] ?: 0.0) + v.toDouble(), -50.0, 50.0)
        }
        s = s.copy(ctrl = ctrl)
    }

    /**
     * Power limiter: if the brightest channel at full white would exceed the panel's max, everything
     * is scaled down (so raising all gains together does nothing).
     */
    internal fun limit(s: State): Double {
        val m = (0 until 3).map { chanRaw(s, it, 1.0, null) }.swiftMaxOrNull() ?: 1.0
        return if (m > 1) 1 / m else 1.0
    }

    internal fun chan(s: State, c: Int, level: Double, keyLevel: Double? = null): Double =
        chanRaw(s, c, level, keyLevel) * limit(s)

    internal fun chanRaw(s: State, c: Int, level: Double, keyLevel: Double?): Double {
        val C = RGB[c]
        val kl = keyLevel ?: level
        val g = s.ctrl["gain:$C"] ?: 0.0
        val o = s.ctrl["offset:$C"] ?: 0.0
        // multipoint: tent interpolation between 5% points, spilling into neighbours
        var p = 0.0
        val prefix = "p20:$C:"
        for ((key, v) in s.ctrl) {
            if (!key.startsWith(prefix)) continue
            val parts = key.split(":").filter { it.isNotEmpty() }
            if (parts.size != 3) continue
            val lvInt = parts[2].toDoubleOrNull() ?: continue
            val lv = lvInt / 100
            p += v * swiftMax(0.0, 1 - abs(kl - (lv + s.p20Shift)) / 0.09)
        }
        val base = level.pow(s.gamma[c])
        var value = base * (1 + s.gainErr[c] + g * gainStep[c]) * (1 + p * p20Step[c])
        value += (s.offErr[c] + o * offStep[c]) * 0.02 * (1 - level).pow(2) * (1 - exp(-30 * level))
        return swiftMax(value, 0.0)
    }

    /** What a meter on the centre of the screen sees for a patch. */
    fun render(patch: Patch): Vec3 {
        val s = this.s          // one state for the whole patch, even if a menu change lands meanwhile
        val peak = s.peak
        if (patch.kind == PatchKind.WHITE || patch.kind == PatchKind.GREY) {
            val rgb = DoubleArray(3)
            val nits = patch.nits?.x
            if (hdr && nits != null) {
                val lvl = if (nits < peak) (nits / peak).pow(1 / 2.4) else 1.0
                for (c in 0 until 3) rgb[c] = swiftMin(chan(s, c, swiftMin(lvl, 1.0), patch.level), 1.02) * peak
            } else {
                for (c in 0 until 3) rgb[c] = chan(s, c, patch.level ?: 0.0) * peak
            }
            return ColourMath.matvec(ColourMath.m709, Vec3(rgb[0], rgb[1], rgb[2]))
        }
        // colour: native primaries a bit wider than the target, plus per-colour errors + menu sliders
        val name = patch.id
        val target = patch.rgb ?: Vec3(0.0, 0.0, 0.0)
        val lvl = if (hdr) (100 / peak).pow(1 / 2.4) else 0.75
        val mix = DoubleArray(3)
        for ((j, C) in RGB.withIndex()) {
            val cms = (s.ctrl["cms:$name:$C"] ?: 0.0) * kTrue
            mix[j] = swiftMax(0.0, target[j] + (s.colErr[name]?.get(j) ?: 0.0) + cms) * chan(s, j, lvl) * peak
        }
        val native: List<Point2> = if (hdr) Gamut.p3.primaries
        else listOf(Point2(0.655, 0.325), Point2(0.290, 0.615), Point2(0.150, 0.058))
        var XYZ = ColourMath.matvec(ColourMath.rgbToXYZMatrix(native), Vec3(mix[0], mix[1], mix[2]))
        // demo extra: hue / saturation / brightness sliders move the colour around D65
        val h = s.ctrl["hsl:$name:hue"] ?: 0.0
        val sa = s.ctrl["hsl:$name:sat"] ?: 0.0
        val lu = s.ctrl["hsl:$name:lum"] ?: 0.0
        if (h != 0.0 || sa != 0.0 || lu != 0.0) {
            val xy = ColourMath.xyzToXY(XYZ)
            val w = ColourMath.d65
            val ang = h * (hslStep["hue"] ?: 1.0) * Math.PI / 180
            val scale = 1 + sa * (hslStep["sat"] ?: 1.0) / 100
            val dx = (xy.x - w.x) * scale
            val dy = (xy.y - w.y) * scale
            val nx = w.x + dx * cos(ang) - dy * sin(ang)
            val ny = w.y + dx * sin(ang) + dy * cos(ang)
            XYZ = ColourMath.xyYToXYZ(Point2(nx, ny), XYZ.y * (1 + lu * (hslStep["lum"] ?: 1.0) / 100))
        }
        return XYZ
    }

    /** A sync flash at a drive level (SDR signal, or HDR nits converted to this TV's drive). */
    internal fun renderSync(value: Double): Vec3 {
        val s = this.s
        val lvl = if (hdr) (value / s.peak).pow(1 / 2.4) else value
        val rgb = Vec3(chan(s, 0, lvl) * s.peak, chan(s, 1, lvl) * s.peak, chan(s, 2, lvl) * s.peak)
        return ColourMath.matvec(ColourMath.m709, rgb)
    }

    private companion object {
        val RGB = listOf("R", "G", "B")
    }
}

/**
 * Virtual clock + a pattern video playing + a SimTV. Runs much faster than real time unless
 * `realTime` is set (the demo uses 0.1: ten times faster than real, so progress is watchable).
 */
class SimMeter(
    internal val tv: SimTV,
    sequence: PatternSequence,
    internal val playAt: Double = 3.0,
    internal val realTime: Double = 0.0,
    seed: Long = 1,
) : Meter {
    internal val seq: PatternSequence = sequence
    private val offsets: List<Double> = sequence.offsets
    internal var t = 0.0
    internal val rnd = SeededRandom(seed)

    override val integration: Double get() = 0.25
    override fun now(): Double = t

    override suspend fun sleep(seconds: Double) {
        if (seconds > 0) {
            t += seconds
            if (realTime > 0) MeterClock.sleep(seconds * realTime) else yield()
        }
    }

    internal sealed class Showing {
        object Blank : Showing()
        class Sync(val level: Double) : Showing()
        class PatchShown(val patch: Patch) : Showing()
    }

    internal fun showing(time: Double): Showing {
        var v = time - playAt
        if (v < Patterns.lead) return Showing.Blank
        v -= Patterns.lead
        if (v < 3 * Patterns.syncHold) {
            val which = (v / Patterns.syncHold).toInt()
            return Showing.Sync(if (which == 1) seq.syncHigh else seq.syncLow)
        }
        v -= 3 * Patterns.syncHold
        for ((i, p) in seq.patches.withIndex()) {
            val off = offsets[i]
            if (off <= v && v < off + p.hold) return Showing.PatchShown(p)
        }
        return Showing.Blank
    }

    internal fun render(s: Showing): Vec3 = when (s) {
        is Showing.Blank -> Vec3(0.03, 0.03, 0.035)
        is Showing.Sync -> tv.renderSync(s.level)
        is Showing.PatchShown -> tv.render(s.patch)
    }

    override suspend fun read(): MeterReading {
        val t0 = t
        val Y = render(showing(t0 + 0.3)).y
        val dur = 0.9 + 0.25 * rnd.unit() + (if (Y < 5) 1.6 / swiftMax(Y, 0.05).pow(0.5) else 0.0)
        t += dur
        if (realTime > 0) MeterClock.sleep(dur * realTime) else yield()
        // a real meter integrates over a short window, so readings across a change are mixed
        val win = 0.5
        var sum = Vec3(0.0, 0.0, 0.0)
        for (k in 0 until 5) {
            sum += render(showing(t - win + win * (k.toDouble() + 0.5) / 5))
        }
        val common = 1 + rnd.gauss(0.0, 0.003)                             // brightness noise
        val XYZ = sum / 5.0 * common * (1 + rnd.gauss(0.0, 0.0006))        // small colour noise
        return MeterReading(start = t0, end = t, xyz = XYZ)
    }
}

/** The pattern the app is currently asking for, readable from any thread (the demo meter uses it). */
class ShownPatch {
    @Volatile
    var patch: Patch? = null
}

/**
 * Demo mode for the guided steps: reads whichever patch the app is asking for (as if the right file
 * were playing), in real time.
 */
class SimLiveMeter(internal val tv: SimTV, internal val shown: ShownPatch) : Meter {
    internal val rnd = SeededRandom(99)

    internal fun showing(): Patch? = shown.patch

    override val integration: Double get() = 0.1
    override fun now(): Double = MeterClock.now()
    override suspend fun sleep(seconds: Double) = MeterClock.sleep(seconds)

    override suspend fun read(): MeterReading {
        val t0 = now()
        val p = showing()
        var XYZ = p?.let { tv.render(it) } ?: Vec3(0.03, 0.03, 0.035)
        XYZ = XYZ * (1 + rnd.gauss(0.0, 0.002))
        XYZ = XYZ.with(0, XYZ.x * (1 + rnd.gauss(0.0, 0.0015)))
        XYZ = XYZ.with(2, XYZ.z * (1 + rnd.gauss(0.0, 0.0015)))
        MeterClock.sleep(if (XYZ.y > 5) 0.35 else 0.8)
        return MeterReading(start = t0, end = now(), xyz = XYZ)
    }
}

package app.tvcal.kit

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** The signal the TV is calibrated for. Each one has its own folder of pattern videos. */
@Serializable
enum class SignalMode(val raw: String) {
    @SerialName("sdr") SDR("sdr"),
    @SerialName("hdr10") HDR10("hdr10"),
    @SerialName("hdr10p") HDR10P("hdr10p"),
    @SerialName("dv") DV("dv");

    val id: String get() = raw
    val isHDR: Boolean get() = this != SDR
    val label: String
        get() = when (this) {
            SDR -> "SDR"
            HDR10 -> "HDR10"
            HDR10P -> "HDR10+"
            DV -> "Dolby Vision"
        }

    /** What the TV shows as its badge when the right signal arrives. */
    val badge: String
        get() = when (this) {
            SDR -> "SDR"
            HDR10 -> "HDR"
            HDR10P -> "HDR10+"
            DV -> "Dolby Vision"
        }

    /** File-name prefix of the pattern videos, e.g. "DV 03 - Grey 50 (middle).mp4" in "Dolby Vision". */
    val packPrefix: String
        get() = when (this) {
            SDR -> "SDR"
            HDR10 -> "HDR10"
            HDR10P -> "HDR10+"
            DV -> "DV"
        }
    val packFolder: String
        get() = when (this) {
            SDR -> "SDR"
            HDR10 -> "HDR10"
            HDR10P -> "HDR10+"
            DV -> "Dolby Vision"
        }

    companion object {
        fun fromRaw(raw: String): SignalMode? = entries.firstOrNull { it.raw == raw }
    }
}

@Serializable
enum class PatchKind {
    @SerialName("white") WHITE,
    @SerialName("grey") GREY,
    @SerialName("colour") COLOUR,
}

/** One measured pattern: a centred window (10% of the screen) of a grey, white or colour. */
@Serializable
data class Patch(
    val id: String,
    val kind: PatchKind,
    /** SDR: signal level 0-1. HDR greys/whites: PQ code value 0-1. HDR colours: null. */
    val level: Double? = null,
    val name: String,
    /** SDR: R'G'B' signal 0-1. */
    val signal: Vec3? = null,
    /** HDR: linear RGB in nits, in the colour's own gamut (P3). */
    val nits: Vec3? = null,
    /** Colours: which primaries are on (1/0). */
    val rgb: Vec3? = null,
    /** Seconds on screen in the videos. */
    val hold: Double = Patterns.hold,
) {
    /** Grey/white level as the video's own percentage (SDR signal % or PQ %), e.g. 50 for "G50". */
    val percent: Double get() = (level ?: 0.0) * 100
}

/** A pattern video's timeline: black, three sync flashes (grey, white, grey), then the patches. */
data class PatternSequence(
    val hdr: Boolean,
    /** The sync flashes: SDR signal levels, or HDR nits. */
    val syncLow: Double,
    val syncHigh: Double,
    val patches: List<Patch>,
) {
    /** Start time of each patch, in seconds after the sync. */
    val offsets: List<Double>
        get() {
            val out = ArrayList<Double>(patches.size)
            var t = 0.0
            for (p in patches) {
                out.add(t)
                t += p.hold
            }
            return out
        }

    /** Same order and timing rules, only some patches (the quick-check videos). */
    fun keeping(ids: List<String>): PatternSequence = copy(patches = patches.filter { it.id in ids })
}

data class ColourTarget(val xy: Point2, val Yrel: Double)

data class PackFile(val key: String, val label: String)

object Patterns {
    /** Seconds of black before the sync. */
    const val lead = 10.0

    /** Low / high / low sync flashes, seconds each. */
    const val syncHold = 6.0

    /** Seconds per measured patch. */
    const val hold = 7.0

    /** HDR colours: very saturated light can make a meter integrate for several seconds. */
    const val hdrColourHold = 12.0

    /** Point-finder greys. */
    const val finderHold = 5.0

    val colours: List<Pair<String, Vec3>> = listOf(
        "RED" to Vec3(1.0, 0.0, 0.0), "GREEN" to Vec3(0.0, 1.0, 0.0), "BLUE" to Vec3(0.0, 0.0, 1.0),
        "CYAN" to Vec3(0.0, 1.0, 1.0), "MAGENTA" to Vec3(1.0, 0.0, 1.0), "YELLOW" to Vec3(1.0, 1.0, 0.0),
    )
    val colourIDs = listOf("RED", "GREEN", "BLUE", "CYAN", "MAGENTA", "YELLOW")
    val hueOrder = listOf("RED", "YELLOW", "GREEN", "CYAN", "BLUE", "MAGENTA")

    /** The order colour menus list them in. */
    val menuOrder = listOf("RED", "GREEN", "BLUE", "YELLOW", "CYAN", "MAGENTA")

    internal fun f0(x: Double): String = fmt(x, 0)

    /** The full automatic-round sequence (the long tvcal_auto video). */
    fun sequence(hdr: Boolean): PatternSequence {
        val pats = ArrayList<Patch>()
        if (!hdr) {
            pats.add(Patch("W0", PatchKind.WHITE, 1.0, "100% WHITE", signal = Vec3.ONE))
            for (p in 5..100 step 5) {
                val l = p / 100.0
                pats.add(Patch("G$p", PatchKind.GREY, l, "$p% GREY", signal = Vec3(l, l, l)))
            }
            for ((n, c) in colours) {
                pats.add(Patch(n, PatchKind.COLOUR, 0.75, "$n 75%", signal = c * 0.75, rgb = c))
            }
            pats.add(Patch("W1", PatchKind.WHITE, 1.0, "100% WHITE (drift check)", signal = Vec3.ONE))
            return PatternSequence(hdr = false, syncLow = 0.30, syncHigh = 1.0, patches = pats)
        }
        pats.add(Patch("W0", PatchKind.WHITE, ColourMath.pqEncode(100.0), "100 nit WHITE",
            nits = Vec3(100.0, 100.0, 100.0)))
        for (p in 25..75 step 5) {
            val n = ColourMath.pqDecode(p / 100.0)
            pats.add(Patch("G$p", PatchKind.GREY, p / 100.0, "PQ $p% GREY (${f0(n)} nits)", nits = Vec3(n, n, n)))
        }
        for ((n, c) in colours) {
            pats.add(Patch(n, PatchKind.COLOUR, null, "P3 $n", nits = c * 100.0, rgb = c, hold = hdrColourHold))
        }
        pats.add(Patch("W1", PatchKind.WHITE, ColourMath.pqEncode(100.0), "100 nit WHITE (drift check)",
            nits = Vec3(100.0, 100.0, 100.0)))
        return PatternSequence(hdr = true, syncLow = 25.0, syncHigh = 200.0, patches = pats)
    }

    fun patch(hdr: Boolean, id: String): Patch? = sequence(hdr).patches.firstOrNull { it.id == id }

    /** Length of the automatic-round video in seconds. */
    fun videoLength(hdr: Boolean): Int =
        (lead + 3 * syncHold).toInt() + sequence(hdr).patches.sumOf { it.hold }.toInt()

    /** The point-finder video: the same sync, then finely spaced greys (5 s each). */
    fun finderSequence(hdr: Boolean): PatternSequence {
        val base = sequence(hdr)
        val pats = ArrayList<Patch>()
        pats.add(
            if (hdr) Patch("FW", PatchKind.WHITE, ColourMath.pqEncode(100.0), "WHITE",
                nits = Vec3(100.0, 100.0, 100.0), hold = finderHold)
            else Patch("FW", PatchKind.WHITE, 1.0, "WHITE", signal = Vec3.ONE, hold = finderHold)
        )
        if (!hdr) {
            for (p in 10..100 step 5) {
                val l = p / 100.0
                pats.add(Patch("F$p", PatchKind.GREY, l, "$p% GREY", signal = Vec3(l, l, l), hold = finderHold))
            }
        } else {
            for (i in 0 until 25) {
                val pq = 20 + 2.5 * i
                val n = ColourMath.pqDecode(pq / 100)
                pats.add(Patch("F${(pq * 10).toInt()}", PatchKind.GREY, pq / 100,
                    "PQ ${fmtG(pq)}% GREY (${f0(n)} nits)", nits = Vec3(n, n, n), hold = finderHold))
            }
        }
        return base.copy(patches = pats)
    }

    /** The patches in the one-to-two-minute quick-check videos. */
    fun quickIDs(hdr: Boolean): List<String> =
        if (hdr) listOf("W0", "G30", "G40", "G50", "G60", "G70", "RED", "GREEN", "BLUE", "CYAN", "MAGENTA", "YELLOW")
        else listOf("W0", "G20", "G40", "G60", "G80", "G100", "RED", "GREEN", "BLUE", "CYAN", "MAGENTA", "YELLOW")

    fun quickSequence(hdr: Boolean, ids: List<String>? = null): PatternSequence =
        sequence(hdr).keeping(ids ?: quickIDs(hdr))

    /** The pattern pack on the USB stick: (patch id or "QUICK", file label), in file order. */
    fun packFiles(hdr: Boolean): List<PackFile> {
        if (!hdr) {
            return listOf(
                PackFile("QUICK", "00 - Quick check (play from the start)"), PackFile("W0", "01 - White (bright end)"),
                PackFile("G30", "02 - Grey 30 (dark end)"), PackFile("G50", "03 - Grey 50 (middle)"),
                PackFile("G20", "04 - Grey 20"), PackFile("G40", "05 - Grey 40"), PackFile("G60", "06 - Grey 60"),
                PackFile("G80", "07 - Grey 80"), PackFile("RED", "08 - Red"), PackFile("GREEN", "09 - Green"),
                PackFile("BLUE", "10 - Blue"), PackFile("CYAN", "11 - Cyan"), PackFile("MAGENTA", "12 - Magenta"),
                PackFile("YELLOW", "13 - Yellow"),
            )
        }
        return listOf(
            PackFile("QUICK", "00 - Quick check (play from the start)"), PackFile("G65", "01 - Grey 65 (bright end)"),
            PackFile("G35", "02 - Grey 35 (dark end)"), PackFile("G50", "03 - Grey 50 (middle)"),
            PackFile("G40", "04 - Grey 40"), PackFile("G60", "05 - Grey 60"), PackFile("G70", "06 - Grey 70"),
            PackFile("RED", "07 - Red"), PackFile("GREEN", "08 - Green"), PackFile("BLUE", "09 - Blue"),
            PackFile("CYAN", "10 - Cyan"), PackFile("MAGENTA", "11 - Magenta"), PackFile("YELLOW", "12 - Yellow"),
        )
    }

    /** File name (without .mp4) of the pattern video for a patch, e.g. "SDR 02 - Grey 30 (dark end)". */
    fun packFile(mode: SignalMode, id: String): String? =
        packFiles(mode.isHDR).firstOrNull { it.key == id }?.let { "${mode.packPrefix} ${it.label}" }

    /** The point-finder video for a mode, e.g. "SDR 00b - Point finder (play from the start)". */
    fun finderFile(mode: SignalMode): String = "${mode.packPrefix} 00b - Point finder (play from the start)"

    /** The long automatic-round video. */
    fun autoFile(hdr: Boolean): String = if (hdr) "tvcal_auto_HDR" else "tvcal_auto_SDR"

    /** Colour targets: chromaticity and brightness relative to white (Rec.709 for SDR, P3 for HDR). */
    fun colourTargets(hdr: Boolean): Map<String, ColourTarget> {
        val M = ColourMath.rgbToXYZMatrix((if (hdr) Gamut.p3 else Gamut.rec709).primaries)
        val out = LinkedHashMap<String, ColourTarget>()
        for ((n, c) in colours) {
            val v = ColourMath.matvec(M, c)
            out[n] = ColourTarget(ColourMath.xyzToXY(v), v.y)
        }
        return out
    }
}

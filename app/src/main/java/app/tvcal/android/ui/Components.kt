package app.tvcal.android.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.tvcal.android.storage.PanelType
import app.tvcal.kit.Analysis
import app.tvcal.kit.ColourMath
import app.tvcal.kit.Gamut
import app.tvcal.kit.Point2
import app.tvcal.kit.Report
import app.tvcal.kit.clamp
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

// The measurement visuals, following the iPhone app's (its Figma pages 02 Components and 04 Measurement
// visuals): score tiles, centred balance bars, the white-point target, the colour chart and the greyscale
// chart. The charts are drawn by hand on a Canvas.

// Shared drawing helpers

/**
 * One line of text that shrinks to fit (down to `minScale` of its size) before it is cut off: SwiftUI's
 * lineLimit(1) with minimumScaleFactor.
 */
@Composable
fun FitText(text: String, style: TextStyle, modifier: Modifier = Modifier, colour: Color = style.color, minScale: Float = 0.7f) {
    BasicText(
        text = text, modifier = modifier, style = style.copy(color = colour), maxLines = 1, overflow = TextOverflow.Ellipsis,
        autoSize = TextAutoSize.StepBased(minFontSize = style.fontSize * minScale, maxFontSize = style.fontSize, stepSize = 0.5.sp),
    )
}

/** A soft glow: about what a disc of `radius` looks like blurred by `blur`. Works on every Android version. */
internal fun DrawScope.drawBloom(center: Offset, radius: Float, blur: Float, colour: Color) {
    val reach = radius + 2 * blur
    if (reach <= 0f) return
    val core = if (blur > 0f) 1f - exp(-(radius * radius) / (2 * blur * blur)) else 1f
    drawCircle(
        Brush.radialGradient(
            0f to colour.copy(alpha = colour.alpha * core),
            (radius / reach) to colour.copy(alpha = colour.alpha * core * 0.5f),
            1f to colour.copy(alpha = 0f),
            center = center, radius = reach,
        ),
        radius = reach, center = center,
    )
}

/** A small on-target tick starting at `at`: down `a`, then up to the right. */
private fun DrawScope.drawTick(at: Offset, short: Float, long: Float, rise: Float, width: Float) {
    val tick = Path().apply {
        moveTo(at.x, at.y)
        lineTo(at.x + short, at.y + short)
        lineTo(at.x + long, at.y - rise)
    }
    drawPath(tick, Theme.green, style = Stroke(width = width, cap = StrokeCap.Round, join = StrokeJoin.Round))
}

private val Point2.finite: Boolean get() = x.isFinite() && y.isFinite()

// Score tile

/** The words, colours and bands behind a score ([ScoreTile] the composable draws one). */
object ScoreTile {
    /**
     * Greys and colours. Colours get wider bands: a good TV rarely matches every colour exactly, and
     * a phone isn't a professional meter.
     */
    enum class Kind { GREY, COLOUR }

    /** Upper limits for Perfect, Excellent, Very good and Good; above the last is "Noticeably off". */
    fun bands(kind: Kind): List<Double> = if (kind == Kind.GREY) listOf(1.0, 2.0, 4.0, 7.0) else listOf(1.0, 3.0, 6.0, 10.0)

    /** The word for a dE. */
    fun word(de: Double?, kind: Kind = Kind.GREY): String {
        if (de == null || !de.isFinite()) return "–"
        val b = bands(kind)
        return if (de < b[0]) "Perfect" else if (de < b[1]) "Excellent" else if (de < b[2]) "Very good"
        else if (de < b[3]) "Good" else "Noticeably off"
    }

    /** Green up to Excellent for greys and Very good for colours, white for Good, orange beyond. */
    fun tint(de: Double?, kind: Kind = Kind.GREY): Color {
        if (de == null || !de.isFinite()) return Theme.textSecondary
        val b = bands(kind)
        return if (de < b[if (kind == Kind.GREY) 1 else 2]) Theme.green else if (de < b[3]) Color.White else Theme.limit
    }
}

/**
 * A result tile. dE scores (`digits` 1) show a word ("Very good", green "Perfect") with the dE beside it
 * and "was 4.8" at the top right; other numbers (gamma, HDR brightness) show the number big with
 * "target 2.40 · was 2.18" beside it.
 *
 * `caption`: on dE tiles it replaces the score word; on number tiles it is the line beside the number
 * ("target 2.40"). `unit`: number tiles, appended to the number and to "was", e.g. "%".
 */
@Composable
fun ScoreTile(
    label: String,
    value: Double?,
    modifier: Modifier = Modifier,
    was: Double? = null,
    digits: Int = 1,
    caption: String? = null,
    unit: String = "",
    kind: ScoreTile.Kind = ScoreTile.Kind.GREY,
) {
    val hasValue = value != null && value.isFinite()
    val hasWas = was != null && was.isFinite()
    Card(modifier.semantics(mergeDescendants = true) {}, spacing = 12.dp) {
        if (digits == 1) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(label, style = Type.caption, color = Theme.textSecondary, modifier = Modifier.weight(1f).alignByBaseline())
                if (hasWas) {
                    Text("was ${fmt(was, digits)}", style = Type.small, color = Theme.textSecondary, modifier = Modifier.alignByBaseline())
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                FitText(
                    caption ?: ScoreTile.word(value, kind),
                    Type.cardTitle.copy(fontSize = 27.sp, letterSpacing = (-0.7).sp, lineHeight = 33.sp),
                    Modifier.weight(1f, fill = false).alignByBaseline(), colour = ScoreTile.tint(value, kind),
                )
                if (hasValue) {
                    Text("${fmt(value, digits)} dE", style = Type.callout14, color = Theme.textSecondary, modifier = Modifier.alignByBaseline())
                }
            }
        } else {
            val parts = ArrayList<String>()
            if (caption != null) parts.add(caption)
            if (hasWas) parts.add("was " + fmt(was, digits) + unit)
            val detail = parts.joinToString(" · ")
            Text(label, style = Type.caption, color = Theme.textSecondary)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FitText(fmt(value, digits) + (if (hasValue) unit else ""), Type.reading(34), Modifier.alignByBaseline())
                Spacer(Modifier.weight(1f))
                if (detail.isNotEmpty()) {
                    Text(detail, style = Type.caption, color = Theme.textSecondary, textAlign = TextAlign.End,
                        modifier = Modifier.alignByBaseline())
                }
            }
        }
    }
}

// Balance bar

/**
 * One channel: its name and a big reading, over a centred track. Left of the white target line is
 * "too little", right is "too much"; the green zone is the tolerance. Within tolerance the reading
 * turns green with a tick and the bar shrinks to a green pip on the line.
 *
 * `value` is a fraction (0.03 = 3% high); `fullScale` is how much fills half the bar; `readingSize` is the
 * reading's size (the design uses 34 and 38).
 */
@Composable
fun BalanceBar(
    label: String,
    value: Double?,
    colour: Color,
    modifier: Modifier = Modifier,
    fullScale: Double = 0.05,
    tolerance: Double = 0.012,
    valueText: String? = null,
    readingSize: Int = 34,
) {
    // The value when it's a real number.
    val v = value?.takeIf { it.isFinite() }
    val onTarget = v != null && abs(v) <= tolerance
    val reading = valueText ?: if (v == null) "–" else (signed(v * 100, 1) + "%").replace("-", "−")
    Column(
        modifier.fillMaxWidth().clearAndSetSemantics { contentDescription = "$label: $reading${if (onTarget) ", on target" else ""}" },
        verticalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(label, style = Type.headline, maxLines = 1)
            Spacer(Modifier.weight(1f))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (onTarget) {
                    Icon(Icons.Outlined.Check, contentDescription = null, tint = Theme.green,
                        modifier = Modifier.size((readingSize * 0.8f).dp))
                }
                FitText(reading, Type.reading(readingSize).copy(letterSpacing = (-1).sp),
                    colour = if (onTarget) Theme.green else Color.White, minScale = 0.5f)
            }
        }
        Canvas(Modifier.fillMaxWidth().height(20.dp).clip(RoundedCornerShape(6.dp))) {
            val d = 1.dp.toPx()
            val mid = size.width / 2
            val off = (if (fullScale > 0) clamp((v ?: 0.0) / fullScale, -1.0, 1.0) else 0.0).toFloat() * mid
            val tol = min(max((if (fullScale > 0) tolerance / fullScale else 0.0).toFloat() * mid, 6 * d), mid)
            val len = if (onTarget) 8 * d else max(abs(off), 4 * d)
            drawRect(Color.White.copy(alpha = 0.07f))
            drawRect(Theme.green.copy(alpha = 0.16f), topLeft = Offset(mid - tol, 0f), size = Size(tol * 2, size.height))
            if (v != null) {
                val x = if (onTarget) mid - len / 2 else if (off < 0) mid - len else mid
                drawRoundRect(if (onTarget) Theme.green else colour, topLeft = Offset(x, (size.height - 10 * d) / 2),
                    size = Size(len, 10 * d), cornerRadius = CornerRadius(4 * d))
            }
            drawRect(Color.White, topLeft = Offset(mid - d, 0f), size = Size(2 * d, size.height))
        }
    }
}

/** The labels under a set of balance bars: "Too little · On target · Too much". */
@Composable
fun BalanceScaleLabels(modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth().clearAndSetSemantics { }, horizontalArrangement = Arrangement.SpaceBetween) {
        Text("Too little", style = Type.tiny, color = Theme.textSecondary)
        Text("On target", style = Type.tiny, color = Theme.green)
        Text("Too much", style = Type.tiny, color = Theme.textSecondary)
    }
}

// White-point target

/**
 * The app icon's colours as a wheel around white: each hue lies the way that colour lies from the white
 * point (red toward the red primary, cyan directly opposite it, and so on). It tints the inside of the
 * colour triangle and the ring around the D65 target, so a position reads as a colour at a glance.
 */
object HueWheel {
    private val red = Color(1f, 0.10f, 0.10f)
    private val green = Color(0.13f, 1f, 0.24f)
    private val blue = Color(0.23f, 0.17f, 1f)
    private val cyan = Color(0f, 0.88f, 1f)
    private val magenta = Color(1f, 0.06f, 0.48f)
    private val yellow = Color(1f, 0.93f, 0f)

    private fun mix(a: Color, b: Color, t: Float): Color =
        Color(a.red + (b.red - a.red) * t, a.green + (b.green - a.green) * t, a.blue + (b.blue - a.blue) * t)

    /**
     * `corners`: the red, green and blue primaries on screen; `white`: the white point on screen.
     * A primary's opposite colour (cyan for red) lies straight across white from it.
     */
    fun shading(corners: List<Offset>, white: Offset): Brush {
        if (corners.size != 3) return SolidColor(Color.Transparent)
        val twoPi = 2 * PI
        fun angle(p: Offset): Double {
            val a = atan2((p.y - white.y).toDouble(), (p.x - white.x).toDouble())
            return if (a < 0) a + twoPi else a
        }
        fun across(a: Double): Double = if (a + PI >= twoPi) a - PI else a + PI
        val r = angle(corners[0])
        val g = angle(corners[1])
        val b = angle(corners[2])
        val hues = listOf(r to red, across(r) to cyan, g to green, across(g) to magenta, b to blue, across(b) to yellow)
            .sortedBy { it.first }
        // A sweep gradient always starts at 3 o'clock, so the wheel is closed there: the colour at the seam
        // is the mix of the last hue and the first that falls on it.
        val first = hues.first()
        val last = hues.last()
        val gap = first.first + twoPi - last.first
        val seam = if (gap > 0) mix(last.second, first.second, ((twoPi - last.first) / gap).toFloat()) else first.second
        val stops = ArrayList<Pair<Float, Color>>()
        stops.add(0f to seam)
        for (h in hues) stops.add((h.first / twoPi).toFloat().coerceIn(0f, 1f) to h.second)
        stops.add(1f to seam)
        return Brush.sweepGradient(*stops.toTypedArray(), center = white)
    }
}

/** Inner ring radius in u'v' (about dE 2); the outer ring is the design's 2x. */
private const val whiteTargetInner = 0.0045
private const val whiteTargetOuter = whiteTargetInner * 130 / 64.24

/**
 * The white point against D65, in u'v'. The teal inner ring is the target zone; the dot is the TV's
 * white: yellow while off, green with a tick once inside. `was`: where the white was before calibrating,
 * a hollow dot joined to where it is now.
 */
@Composable
fun WhiteTarget(uv: Point2, d65: Point2, ok: Boolean, modifier: Modifier = Modifier, was: Point2? = null) {
    Box(
        modifier.aspectRatio(1f).clearAndSetSemantics { contentDescription = if (ok) "White is on target" else "White is off target" },
        contentAlignment = Alignment.BottomCenter,
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val side = size.minDimension
            if (side <= 0f) return@Canvas
            val d = 1.dp.toPx()
            val c = center
            val outerR = side / 2 * (130f / 146f)
            val sc = outerR / whiteTargetOuter
            val innerR = (whiteTargetInner * sc).toFloat()

            // Between the rings, a faint tint of the colour that lies each way from white; at the centre,
            // the icon's white hot spot.
            val primaries = Gamut.rec709.primaries.map { ColourMath.upvp(it) }.map {
                Offset(c.x + ((it.x - d65.x) * sc).toFloat(), c.y - ((it.y - d65.y) * sc).toFloat())
            }
            if (d65.finite) {
                val soft = max(3 * d, side * 0.04f) * 1.5f
                val from = innerR + 2 * d
                val to = outerR - 2 * d
                val middle = (from + to) / 2
                val reach = to + soft
                drawIntoCanvas { canvas ->
                    canvas.saveLayer(Rect(Offset.Zero, size), Paint().apply { alpha = 0.24f })
                    drawCircle(HueWheel.shading(primaries, c), radius = reach, center = c)
                    // the band's soft edges
                    drawCircle(
                        Brush.radialGradient(
                            (max(from - soft, 0f) / reach) to Color.Transparent,
                            (min(from + soft, middle) / reach) to Color.Black,
                            (max(to - soft, middle) / reach) to Color.Black,
                            1f to Color.Transparent,
                            center = c, radius = reach,
                        ),
                        radius = reach, center = c, blendMode = BlendMode.DstIn,
                    )
                    canvas.restore()
                }
            }
            drawCircle(
                Brush.radialGradient(
                    listOf(Color.White.copy(alpha = 0.6f), Color.White.copy(alpha = 0.18f), Color.White.copy(alpha = 0f)),
                    center = c, radius = innerR * 1.5f,
                ),
                radius = innerR * 1.5f, center = c,
            )

            drawCircle(Color.White.copy(alpha = 0.2f), radius = outerR, center = c, style = Stroke(d))
            drawCircle(Theme.tealBright, radius = innerR, center = c, style = Stroke(1.5f * d))

            val cross = Color.White.copy(alpha = 0.6f)
            drawLine(cross, Offset(c.x - 10 * d, c.y), Offset(c.x + 10 * d, c.y), strokeWidth = d)
            drawLine(cross, Offset(c.x, c.y - 10 * d), Offset(c.x, c.y + 10 * d), strokeWidth = d)

            // a white, kept inside the outer ring so it never leaves the picture
            fun place(p: Point2): Offset? {
                if (!p.finite || !d65.finite) return null
                var dx = ((p.x - d65.x) * sc).toFloat()
                var dy = -((p.y - d65.y) * sc).toFloat()
                val dist = sqrt(dx * dx + dy * dy)
                if (dist > outerR && dist > 0) {
                    dx *= outerR / dist
                    dy *= outerR / dist
                }
                return Offset(c.x + dx, c.y + dy)
            }
            val m = place(uv) ?: return@Canvas
            val dotR = max(5 * d, side * 5 / 146)
            val b = was?.let { place(it) }
            if (b != null) {
                drawLine(Color.White.copy(alpha = 0.45f), b, m, strokeWidth = 1.2f * d)
                drawCircle(Theme.background, radius = dotR * 0.8f, center = b)
                drawCircle(Color.White.copy(alpha = 0.75f), radius = dotR * 0.8f, center = b, style = Stroke(1.3f * d))
            }
            if (ok) {
                // on target: the dot blooms
                drawBloom(m, dotR * 1.8f, dotR, Theme.green.copy(alpha = 0.85f))
            }
            drawCircle(if (ok) Theme.green else Theme.accent, radius = dotR, center = m)
            if (ok) drawTick(Offset(m.x + dotR + 4 * d, m.y - 2 * d), short = 3 * d, long = 9 * d, rise = 4 * d, width = 1.6f * d)
        }
        Text("D65", style = Type.micro, color = Theme.textSecondary, modifier = Modifier.padding(bottom = 1.dp))
    }
}

// Colour chart

/** The colour chart's data ([GamutChart] the composable draws it). */
object GamutChart {
    /** One colour: where the TV shows it and where it should be, in u'v'. `de`: how far off, when known. */
    data class Dot(val id: String, val uv: Point2, val target: Point2, val de: Double? = null) {
        /** Under dE 3 (or, with no dE, within 0.004 in u'v') gets the on-target tick. */
        val onTarget: Boolean
            get() {
                if (de != null && de.isFinite()) return de < 3
                val du = uv.x - target.x
                val dv = uv.y - target.y
                return sqrt(du * du + dv * dv) < 0.004
            }
    }

    /** The design's colour for each patch. */
    fun colour(id: String): Color = when (id.uppercase()) {
        "RED" -> Theme.red
        "GREEN" -> Theme.green
        "BLUE" -> Theme.blue
        "YELLOW" -> Theme.accent
        "MAGENTA" -> Theme.dolbyVision
        else -> Theme.swatch(id.uppercase())
    }

    fun dots(rep: Report): List<Dot> =
        rep.colours.map { Dot(id = it.name, uv = ColourMath.upvp(it.xy), target = ColourMath.upvp(it.txy), de = it.de) }
}

/**
 * The colours in CIE 1976 u'v', over the real Rec.709 (SDR) or P3 (HDR) gamut triangle: rings are the
 * targets, dots are the TV, a line joins each pair, and a green tick marks a colour that's on target.
 * `highlight` (a colour id, e.g. "RED") brings the current colour forward and dims the rest.
 * `before`: where each colour was before calibrating, a small hollow dot joined to where it is now.
 */
@Composable
fun GamutChart(
    dots: List<GamutChart.Dot>,
    hdr: Boolean,
    modifier: Modifier = Modifier,
    highlight: String? = null,
    before: List<GamutChart.Dot> = emptyList(),
) {
    val active = highlight ?: if (dots.size == 1) dots.first().id else null
    val summary = when {
        dots.isEmpty() -> "Colour chart"
        dots.size == 1 -> {
            val only = dots.first()
            "Colour chart: ${only.id.lowercase().replaceFirstChar { it.uppercase() }} is ${if (only.onTarget) "on target" else "off target"}"
        }
        else -> "Colour chart: ${dots.count { it.onTarget }} of ${dots.size} colours on target"
    }
    val measurer = rememberTextMeasurer()
    // which triangle this is
    val gamutName = remember(measurer, hdr) {
        measurer.measure(if (hdr) "P3 (HDR)" else "Rec. 709 (SDR)", Type.micro.copy(color = Theme.textSecondary))
    }
    Canvas(modifier.aspectRatio(1.4f).clearAndSetSemantics { contentDescription = summary }) {
        if (size.minDimension <= 0f) return@Canvas
        val d = 1.dp.toPx()
        val gamut = (if (hdr) Gamut.p3 else Gamut.rec709).primaries.map { ColourMath.upvp(it) }
        val shown = dots.filter { it.uv.finite && it.target.finite }
        val fit = gamut + shown.map { it.target }
        val uMin = fit.minOf { it.x }
        val uMax = fit.maxOf { it.x }
        val vMin = fit.minOf { it.y }
        val vMax = fit.maxOf { it.y }
        val pad = 16 * d
        // one scale for both axes, so the triangle keeps its true shape
        val sc = min((size.width - pad * 2) / max(uMax - uMin, 0.01), (size.height - pad * 2) / max(vMax - vMin, 0.01))
        val ox = (size.width - (uMax - uMin) * sc) / 2
        val oy = (size.height - (vMax - vMin) * sc) / 2

        fun at(p: Point2): Offset = Offset((ox + (p.x - uMin) * sc).toFloat(), (size.height - oy - (p.y - vMin) * sc).toFloat())
        fun inside(p: Offset): Offset =
            Offset(min(max(p.x, 6 * d), size.width - 6 * d), min(max(p.y, 6 * d), size.height - 6 * d))

        /** Where the line from `v` through `w` meets the line through `a` and `b`. */
        fun hit(v: Offset, w: Offset, a: Offset, b: Offset): Offset {
            val d1 = w - v
            val d2 = b - a
            val den = d1.x * d2.y - d1.y * d2.x
            if (abs(den) <= 0.000001f) return w
            val t = ((a.x - v.x) * d2.y - (a.y - v.y) * d2.x) / den
            return Offset(v.x + d1.x * t, v.y + d1.y * t)
        }

        // the gamut triangle, and a line from each primary through white to the opposite side
        val corners = gamut.map { at(it) }
        val tri = Path().apply {
            moveTo(corners[0].x, corners[0].y)
            lineTo(corners[1].x, corners[1].y)
            lineTo(corners[2].x, corners[2].y)
            close()
        }
        val white = at(ColourMath.upvp(ColourMath.d65))
        // Inside the triangle, the icon's colours: each hue toward its own corner, white in the middle.
        drawIntoCanvas { canvas ->
            canvas.saveLayer(Rect(Offset.Zero, size), Paint().apply { alpha = if (active == null) 0.3f else 0.2f })
            drawPath(tri, HueWheel.shading(corners, white))
            drawPath(tri, Brush.radialGradient(listOf(Color.White.copy(alpha = 0.9f), Color.White.copy(alpha = 0f)),
                center = white, radius = size.minDimension * 0.3f))
            canvas.restore()
        }
        drawText(gamutName, topLeft = Offset(size.width - 2 * d - gamutName.size.width, size.height - 2 * d - gamutName.size.height))
        for (i in 0 until 3) {
            drawLine(Color.White.copy(alpha = 0.13f), corners[i], hit(corners[i], white, corners[(i + 1) % 3], corners[(i + 2) % 3]),
                strokeWidth = d)
        }
        drawPath(tri, Color.White.copy(alpha = 0.45f), style = Stroke(d))

        // the current colour last, on top
        val order = shown.filter { it.id != active } + shown.filter { it.id == active }
        for (dot in order) {
            val col = GamutChart.colour(dot.id)
            val isActive = dot.id == active
            val dim = active != null && !isActive
            val t = at(dot.target)
            val m = inside(at(dot.uv))
            val ringR = (if (isActive) 9f else 8f) * d
            if (dot.onTarget && !dim) {
                // on target: the ring blooms in its colour
                drawBloom(t, ringR + 3 * d, 6 * d, col.copy(alpha = 0.8f))
                drawCircle(col.copy(alpha = 0.2f), radius = ringR, center = t)
            }
            drawCircle(col.copy(alpha = if (dim) 0.45f else 0.9f), radius = ringR, center = t,
                style = Stroke((if (isActive) 2f else 1.2f) * d))
            drawLine(col.copy(alpha = if (dim) 0.5f else 1f), t, m, strokeWidth = (if (isActive) 1.5f else 1f) * d)
            val was = before.firstOrNull { it.id == dot.id && it.uv.finite }
            if (was != null) {
                val b = inside(at(was.uv))
                drawLine(col.copy(alpha = 0.45f), b, m, strokeWidth = d,
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(3 * d, 3 * d)))
                drawCircle(Theme.background, radius = 3 * d, center = b)
                drawCircle(col.copy(alpha = 0.8f), radius = 3 * d, center = b, style = Stroke(1.2f * d))
            }
            drawCircle(col.copy(alpha = if (dim) 0.65f else 1f), radius = (if (isActive) 5f else 4f) * d, center = m)
            if (dot.onTarget) {
                drawTick(Offset(t.x + ringR + 3 * d, t.y - 3 * d), short = 2.5f * d, long = 7.5f * d, rise = 3 * d, width = 1.4f * d)
            }
        }
    }
}

// Greyscale chart

private class BalancePoint(val level: Double, val value: Double, val channel: String, val series: String)

private fun balancePoints(report: Report, before: Report?, hdr: Boolean): List<BalancePoint> {
    fun pts(rep: Report, series: String): List<BalancePoint> =
        rep.greys.filter { hdr || it.level >= 0.099 }.flatMap { g ->
            listOf(
                BalancePoint(g.level * 100, g.bal.x * 100, "R", series + "R"),
                BalancePoint(g.level * 100, g.bal.y * 100, "G", series + "G"),
                BalancePoint(g.level * 100, g.bal.z * 100, "B", series + "B"),
            )
        }
    // before first, so the after traces draw on top
    return (before?.let { pts(it, "was") } ?: emptyList()) + pts(report, "now")
}

/** A smooth line through the points that never overshoots them (monotone cubic), left to right. */
private fun monotonePath(pts: List<Offset>): Path {
    val path = Path()
    if (pts.isEmpty()) return path
    path.moveTo(pts[0].x, pts[0].y)
    val n = pts.size
    if (n == 2) path.lineTo(pts[1].x, pts[1].y)
    if (n < 3) return path
    val dx = FloatArray(n - 1) { pts[it + 1].x - pts[it].x }
    val slope = FloatArray(n - 1) { if (dx[it] != 0f) (pts[it + 1].y - pts[it].y) / dx[it] else 0f }
    val tangent = FloatArray(n)
    tangent[0] = slope[0]
    tangent[n - 1] = slope[n - 2]
    for (i in 1 until n - 1) {
        tangent[i] = if (slope[i - 1] * slope[i] <= 0f) 0f else {
            val w1 = 2 * dx[i] + dx[i - 1]
            val w2 = dx[i] + 2 * dx[i - 1]
            (w1 + w2) / (w1 / slope[i - 1] + w2 / slope[i])
        }
    }
    for (i in 0 until n - 1) {
        val h = dx[i] / 3
        path.cubicTo(pts[i].x + h, pts[i].y + tangent[i] * h, pts[i + 1].x - h, pts[i + 1].y - tangent[i + 1] * h,
            pts[i + 1].x, pts[i + 1].y)
    }
    return path
}

/**
 * Red, green and blue in each grey (100 = on target, the white line). With a `before`, its traces sit
 * faded behind the solid after traces. 160 dp tall.
 */
@Composable
fun GreyBalanceChart(report: Report, hdr: Boolean, modifier: Modifier = Modifier, before: Report? = null) {
    val pts = balancePoints(report, before, hdr).filter { it.value.isFinite() && it.level.isFinite() }
    val dev = pts.maxOfOrNull { abs(it.value - 100) } ?: 0.0
    val grid = max(5.0, ceil(dev / 5) * 5)                 // the faint lines: ±grid %
    val span = grid * 1.45
    val lo = pts.minOfOrNull { it.level } ?: 0.0
    val hi = max(pts.maxOfOrNull { it.level } ?: 100.0, lo + 1)
    val ticks = (if (hdr) listOf(0.0, 25.0, 50.0, 75.0, 100.0) else listOf(10.0, 30.0, 50.0, 70.0, 100.0))
        .filter { it >= lo - 0.5 && it <= hi + 0.5 }
    val measurer = rememberTextMeasurer()
    val labels = remember(measurer, ticks) {
        ticks.map { measurer.measure("${it.roundToInt()}%", Type.tiny.copy(color = Theme.textSecondary)) }
    }
    Canvas(
        modifier.fillMaxWidth().height(160.dp)
            .clearAndSetSemantics { contentDescription = "Greyscale chart: red, green and blue against the target line" },
    ) {
        if (size.minDimension <= 0f) return@Canvas
        val d = 1.dp.toPx()
        val labelH = (labels.maxOfOrNull { it.size.height } ?: 0).toFloat()
        val plotH = max(size.height - labelH - 4 * d, 1f)
        fun xOf(level: Double): Float = ((level - lo) / (hi - lo)).toFloat() * size.width
        fun yOf(value: Double): Float = (1 - (value - (100 - span)) / (2 * span)).toFloat() * plotH

        for (line in listOf(100 + grid, 100 - grid)) {
            drawLine(Theme.hairline, Offset(0f, yOf(line)), Offset(size.width, yOf(line)), strokeWidth = d)
        }
        for ((series, trace) in pts.groupBy { it.series }) {
            val was = series.startsWith("was")
            val path = monotonePath(trace.sortedBy { it.level }.map { Offset(xOf(it.level), yOf(it.value)) })
            drawPath(path, Theme.channel(trace.first().channel).copy(alpha = if (was) 0.3f else 1f),
                style = Stroke(width = (if (was) 1.5f else 2f) * d, cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
        drawLine(Theme.textSecondary, Offset(0f, yOf(100.0)), Offset(size.width, yOf(100.0)), strokeWidth = d)
        ticks.forEachIndexed { i, tick ->
            val label = labels.getOrNull(i) ?: return@forEachIndexed
            val left = min(max(xOf(tick) - label.size.width / 2f, 0f), max(size.width - label.size.width, 0f))
            drawText(label, topLeft = Offset(left, plotH + 4 * d))
        }
    }
}

// Results

/** The score tiles for one measurement: greyscale, colours, and gamma (SDR). */
@Composable
fun ResultScores(report: Report, hdr: Boolean, modifier: Modifier = Modifier, before: Report? = null) {
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        ScoreTile(label = "Greyscale", value = Analysis.greyAverage(report, hdr), was = before?.let { Analysis.greyAverage(it, hdr) })
        if (report.colours.isNotEmpty()) {
            ScoreTile(label = "Colours", value = Analysis.colourAverage(report),
                was = before?.let { if (it.colours.isEmpty()) null else Analysis.colourAverage(it) }, kind = ScoreTile.Kind.COLOUR)
        }
        // HDR brightness isn't scored: no step adjusts it, and TVs differ in how bright they show HDR.
        if (!hdr) {
            ScoreTile(label = "Gamma", value = Analysis.gamma(report), was = before?.let { Analysis.gamma(it) }, digits = 2,
                caption = "target 2.40")
        }
    }
}

/**
 * The measurement's warnings, in the limit colour. Draws one line of text per warning straight into the
 * column it is called from (and nothing when there are none), so that column's spacing applies.
 */
@Composable
fun ResultWarnings(warnings: List<String>) {
    for (w in warnings) {
        Text(w, style = Type.small, color = Theme.limit, modifier = Modifier.fillMaxWidth())
    }
}

/**
 * The greyscale and colour detail cards. `showsColours`: false where the colour chart is already on
 * screen (in the report panel).
 */
@Composable
fun ResultCharts(report: Report, hdr: Boolean, modifier: Modifier = Modifier, before: Report? = null, showsColours: Boolean = true) {
    val levels = report.greys.filter { hdr || it.level >= 0.099 }.map { it.level * 100 }
    val greyTitle = if (levels.isEmpty()) "Greyscale" else "Greyscale · ${levels.min().roundToInt()}–${levels.max().roundToInt()}%"
    val total = report.colours.size
    val ok = report.colours.count { it.de < 3 }
    val colourTitle = if (ok == total) (if (total == 6) "Colours · all six on target" else "Colours · all on target")
    else "Colours · $ok of $total on target"

    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (report.greys.isNotEmpty()) {
            Card {
                Text(greyTitle, style = Type.bodyStrong)
                GreyBalanceChart(report = report, hdr = hdr, before = before)
                Text(if (before != null) "Before faded · after solid · flat target line" else "Flat line is the target",
                    style = Type.small, color = Theme.textSecondary)
            }
        }
        if (showsColours && report.colours.isNotEmpty()) {
            Card {
                Text(colourTitle, style = Type.bodyStrong)
                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                    GamutChart(dots = GamutChart.dots(report), hdr = hdr, modifier = Modifier.widthIn(max = 340.dp),
                        before = before?.let { GamutChart.dots(it) } ?: emptyList())
                }
                Text(if (before != null) "Rings: target · hollow: before · dots: after" else "Rings: target · dots: your TV",
                    style = Type.small, color = Theme.textSecondary)
            }
        }
    }
}

object ReportSummary {
    /** The dE explanation under the score tiles. */
    const val deExplainer = "How far off (dE): under 1 is perfect. Greys under 2 and colours under 3 are excellent; " +
        "TVs rarely match every colour exactly."
}

/**
 * Scores, warnings and charts for one measurement. `margin`: the kind of screen, for the phone's margin of
 * error; null hides it (the demo's readings are simulated).
 */
@Composable
fun ReportSummary(report: Report, hdr: Boolean, modifier: Modifier = Modifier, before: Report? = null, margin: PanelType? = null) {
    val app = LocalApp.current
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        ReportPanel {
            ReportHero(report = report, hdr = hdr, before = before, margin = margin?.let { app.profiles.marginDE(it) })
        }
        ResultWarnings(report.warnings)
        ResultCharts(report = report, hdr = hdr, before = before, showsColours = false)
        ScoreInfo(margin = margin)
    }
}

/** The phone's margin of error under the scores: how close its camera profile got to a professional meter. */
@Composable
fun MarginNote(panel: PanelType, modifier: Modifier = Modifier) {
    val text = LocalApp.current.profiles.marginNote(panel) ?: return
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Top) {
        Icon(Icons.Outlined.Info, contentDescription = null, tint = Theme.tealBright, modifier = Modifier.padding(top = 1.dp).size(14.dp))
        Text(text, style = Type.small, color = Theme.textSecondary, modifier = Modifier.weight(1f))
    }
}

package app.tvcal.android.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowForward
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.tvcal.android.storage.PanelType
import app.tvcal.kit.Analysis
import app.tvcal.kit.ColourMath
import app.tvcal.kit.GreyResult
import app.tvcal.kit.Point2
import app.tvcal.kit.Report
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

// A measurement as a picture rather than a page of text: each score on a gauge that shows before and
// after, the white point against D65 and the colours against their targets. Used by the results, the
// starting point, the screen home and the image people share.

// The dE gauge

/**
 * One score on a scale from "off" (left) to "perfect" (right): orange, white and green zones, a hollow
 * marker where it was, a solid one where it is now, and a line between them. The soft band around the
 * marker is the phone's margin of error (`margin`, in dE). `animated`: false for the shared image, which
 * is drawn once.
 */
@Composable
fun DeGauge(
    value: Double?,
    modifier: Modifier = Modifier,
    was: Double? = null,
    kind: ScoreTile.Kind = ScoreTile.Kind.GREY,
    margin: Double? = null,
    animated: Boolean = true,
) {
    val progress = remember { Animatable(if (animated) 0f else 1f) }
    LaunchedEffect(animated) {
        if (animated && progress.value == 0f) {
            delay(250)
            progress.animateTo(1f, spring(dampingRatio = 0.82f, stiffness = 49f))
        }
    }

    val bands = ScoreTile.bands(kind)
    val greenBand = bands[if (kind == ScoreTile.Kind.GREY) 1 else 2]
    // Where the scale ends (its left edge), in dE: a little past "Good".
    val top = bands[3] * 1.3
    // 0 (the left edge, far off) to 1 (the right edge, perfect).
    fun fraction(de: Double): Float = (1 - min(max(de / top, 0.0), 1.0)).toFloat()
    val zones = remember(kind) {
        val good = fraction(bands[3])
        val green = fraction(greenBand)
        Brush.horizontalGradient(
            0f to Theme.limit.copy(alpha = 0.6f), good to Theme.limit.copy(alpha = 0.6f),
            good to Color.White.copy(alpha = 0.32f), green to Color.White.copy(alpha = 0.32f),
            green to Theme.green.copy(alpha = 0.75f), 1f to Theme.green.copy(alpha = 0.75f),
        )
    }
    val now = value?.takeIf { it.isFinite() }
    val before = was?.takeIf { it.isFinite() }

    Canvas(modifier.fillMaxWidth().height(22.dp).clearAndSetSemantics { }) {
        val d = 1.dp.toPx()
        val t = if (animated) progress.value.toDouble() else 1.0
        // The marker travels from where it was to where it is now.
        val shown: Double? = now?.let { n -> (before ?: n) + (n - (before ?: n)) * t }
        val r = 9 * d
        val span = max(size.width - 2 * r, 1f)
        val cy = size.height / 2
        drawRoundRect(zones, topLeft = Offset(0f, cy - 3 * d), size = Size(size.width, 6 * d), cornerRadius = CornerRadius(3 * d))
        if (shown != null && margin != null && margin > 0) {
            val half = max(span * (margin / top).toFloat(), r)
            drawRoundRect(Color.White.copy(alpha = 0.13f), topLeft = Offset(r + span * fraction(shown) - half, cy - 9 * d),
                size = Size(half * 2, 18 * d), cornerRadius = CornerRadius(9 * d))
        }
        if (before != null && shown != null) {
            val a = r + span * fraction(before)
            val b = r + span * fraction(shown)
            drawRoundRect(Color.White.copy(alpha = 0.55f), topLeft = Offset(min(a, b), cy - d), size = Size(abs(b - a), 2 * d),
                cornerRadius = CornerRadius(d))
            drawCircle(Theme.background, radius = 5 * d, center = Offset(a, cy))
            drawCircle(Color.White.copy(alpha = 0.75f), radius = 4.25f * d, center = Offset(a, cy), style = Stroke(1.5f * d))
        }
        if (shown != null) {
            val at = Offset(r + span * fraction(shown), cy)
            // In the green zone, the marker blooms.
            if (shown < greenBand) drawBloom(at, r, 3.5f * d, Theme.green.copy(alpha = 0.9f))
            drawCircle(ScoreTile.tint(value, kind), radius = r, center = at)
            drawCircle(Theme.background, radius = r - d, center = at, style = Stroke(2 * d))
        }
    }
}

/** "Greyscale" and "4.8 → 1.2 dE", the word for it ("Excellent") in its colour, and the gauge. */
@Composable
fun ScoreGaugeRow(
    label: String,
    value: Double?,
    modifier: Modifier = Modifier,
    was: Double? = null,
    kind: ScoreTile.Kind = ScoreTile.Kind.GREY,
    margin: Double? = null,
    animated: Boolean = true,
) {
    val hasWas = was != null && was.isFinite()
    val numbers = if (hasWas) "${fmt(was, 1)} → ${fmt(value, 1)} dE" else "${fmt(value, 1)} dE"
    val word = ScoreTile.word(value, kind)
    Column(
        modifier.fillMaxWidth().clearAndSetSemantics {
            contentDescription = label
            stateDescription = "$word, $numbers"
        },
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(label, style = Type.caption, color = Theme.textSecondary, modifier = Modifier.alignByBaseline())
            Spacer(Modifier.weight(1f))
            Text(numbers, style = Type.small.copy(fontFeatureSettings = "tnum"), color = Theme.textSecondary,
                modifier = Modifier.alignByBaseline())
        }
        FitText(word, Type.stepTitle.copy(fontSize = 26.sp, letterSpacing = (-0.5).sp, lineHeight = 32.sp),
            colour = ScoreTile.tint(value, kind))
        DeGauge(value = value, was = was, kind = kind, margin = margin, animated = animated)
    }
}

/** Under the gauges: which end is which, and the before / after markers. */
@Composable
fun GaugeLegend(hasBefore: Boolean, modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth().clearAndSetSemantics { }, horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Text("Off", style = Type.micro, color = Theme.textSecondary)
        Spacer(Modifier.weight(1f))
        if (hasBefore) {
            Box(Modifier.size(7.dp).border(1.2.dp, Color.White.copy(alpha = 0.75f), CircleShape))
            Text("before", style = Type.micro, color = Theme.textSecondary)
            Box(Modifier.padding(start = 6.dp).size(7.dp).background(Color.White, CircleShape))
            Text("after", style = Type.micro, color = Theme.textSecondary)
            Spacer(Modifier.weight(1f))
        }
        Text("Perfect", style = Type.micro, color = Theme.textSecondary)
    }
}

// The report

private fun brightest(r: Report?): GreyResult? = r?.greys?.maxByOrNull { it.level }

private fun whiteUV(g: GreyResult): Point2 = ColourMath.upvp(ColourMath.xyzToXY(g.xyz))

/**
 * A measurement at a glance: the greyscale and colour scores on their gauges, then the white point
 * against D65 and the colours against their targets, with where each started when there's a `before`.
 * `margin`: the phone's margin of error, in dE (ProfileService.marginDE); null hides it.
 */
@Composable
fun ReportHero(
    report: Report,
    hdr: Boolean,
    modifier: Modifier = Modifier,
    before: Report? = null,
    margin: Double? = null,
    animated: Boolean = true,
) {
    val colourWas = if (before != null && before.colours.isNotEmpty()) Analysis.colourAverage(before) else null
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        ScoreGaugeRow(label = "Greyscale", value = Analysis.greyAverage(report, hdr), was = before?.let { Analysis.greyAverage(it, hdr) },
            kind = ScoreTile.Kind.GREY, margin = margin, animated = animated)
        if (report.colours.isNotEmpty()) {
            ScoreGaugeRow(label = "Colours", value = Analysis.colourAverage(report), was = colourWas,
                kind = ScoreTile.Kind.COLOUR, margin = margin, animated = animated)
        }
        GaugeLegend(hasBefore = before != null)

        val white = brightest(report)
        if (white != null || report.colours.isNotEmpty()) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                if (white != null) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp),
                        horizontalAlignment = Alignment.CenterHorizontally) {
                        WhiteTarget(uv = whiteUV(white), d65 = ColourMath.upvp(ColourMath.d65), ok = white.de < 2,
                            modifier = Modifier.widthIn(max = 132.dp), was = brightest(before)?.let { whiteUV(it) })
                        Text("White point", style = Type.tiny, color = Theme.textSecondary)
                    }
                }
                if (report.colours.isNotEmpty()) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp),
                        horizontalAlignment = Alignment.CenterHorizontally) {
                        GamutChart(dots = GamutChart.dots(report), hdr = hdr, before = before?.let { GamutChart.dots(it) } ?: emptyList())
                        Text("${report.colours.count { it.de < 3 }} of ${report.colours.size} colours on target",
                            style = Type.tiny, color = Theme.textSecondary)
                    }
                }
            }
        }

        val gamma = if (hdr) null else Analysis.gamma(report)
        if (gamma != null) {
            Row(Modifier.semantics(mergeDescendants = true) {}, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Gamma", style = Type.small, color = Theme.textSecondary)
                Text(fmt(gamma, 2), style = Type.small.copy(fontFeatureSettings = "tnum"))
                Text("· target 2.40", style = Type.small, color = Theme.textSecondary)
            }
        }
    }
}

/** The teal panel a report sits on. */
@Composable
fun ReportPanel(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    val shape = RoundedCornerShape(22.dp)
    Column(
        modifier.fillMaxWidth().clip(shape).background(Theme.tealGradient).border(1.dp, Theme.hairline, shape).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
        content = content,
    )
}

/**
 * "What the numbers mean": closed by default, so the explanation is there without being in the way.
 * `margin`: the kind of screen, for the phone's margin of error; null leaves it out (the demo).
 */
@Composable
fun ScoreInfo(modifier: Modifier = Modifier, margin: PanelType? = null) {
    var open by rememberSaveable { mutableStateOf(false) }
    Column(modifier) {
        Row(
            Modifier.defaultMinSize(minHeight = 36.dp)
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, role = Role.Button) { open = !open }
                .semantics { stateDescription = if (open) "Expanded" else "Collapsed" },
            horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Outlined.Info, contentDescription = null, tint = Theme.tealBright, modifier = Modifier.size(14.dp))
            Text("What the numbers mean", style = Type.small, color = Theme.tealBright)
            Icon(if (open) Icons.Outlined.KeyboardArrowUp else Icons.Outlined.KeyboardArrowDown, contentDescription = null,
                tint = Theme.tealBright, modifier = Modifier.size(14.dp))
        }
        AnimatedVisibility(open, enter = expandVertically(tween(200)) + fadeIn(tween(200)),
            exit = shrinkVertically(tween(200)) + fadeOut(tween(200))) {
            Column(Modifier.padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(ReportSummary.deExplainer, style = Type.small, color = Theme.textSecondary)
                if (margin != null) MarginNote(margin)
            }
        }
    }
}

// Small pictures for the steps

/**
 * A little TV with a play button, in a format's colour: "play this on the TV". Fills the size it is given
 * (the play card uses 92 x 64 dp).
 */
@Composable
fun TVPlayArt(modifier: Modifier = Modifier, tint: Color = Theme.tealBright) {
    Column(
        modifier.fillMaxSize().background(Theme.surface, RoundedCornerShape(12.dp)).clearAndSetSemantics { },
        verticalArrangement = Arrangement.spacedBy(3.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        val screen = RoundedCornerShape(5.dp)
        Box(Modifier.size(64.dp, 38.dp).background(Theme.background, screen).border(1.5.dp, tint, screen),
            contentAlignment = Alignment.Center) {
            Icon(Icons.Filled.PlayArrow, contentDescription = null, tint = tint, modifier = Modifier.size(24.dp))
        }
        Box(Modifier.size(20.dp, 2.dp).background(tint, CircleShape))
    }
}

/** What to do, in order, as numbered tiles: "1 Tap Measure → 2 Start the video". */
@Composable
fun OrderStrip(steps: List<String>, modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically) {
        steps.forEachIndexed { i, text ->
            if (i > 0) {
                Icon(Icons.AutoMirrored.Outlined.ArrowForward, contentDescription = null, tint = Theme.textSecondary,
                    modifier = Modifier.size(13.dp))
            }
            Row(
                Modifier.weight(1f).fillMaxHeight().defaultMinSize(minHeight = 52.dp)
                    .background(Theme.card, RoundedCornerShape(14.dp)).padding(10.dp).semantics(mergeDescendants = true) {},
                horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.size(22.dp).background(Theme.accent, CircleShape), contentAlignment = Alignment.Center) {
                    Text("${i + 1}", style = Type.badge, color = Theme.background)
                }
                Text(text, style = Type.captionStrong, modifier = Modifier.weight(1f))
            }
        }
    }
}

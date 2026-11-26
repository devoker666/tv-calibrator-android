package app.tvcal.android.ui

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.Lightbulb
import androidx.compose.material.icons.outlined.Timer
import androidx.compose.material.icons.outlined.Tv
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.tvcal.android.profiles.onYouTube
import app.tvcal.kit.ColourMenu
import app.tvcal.kit.SignalMode
import kotlinx.coroutines.launch
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

// A swipeable, one-idea-per-page walkthrough, and the small illustrations it uses.

/**
 * One page of a walkthrough.
 * - `symbol`: an icon shown on the teal illustration panel when the page has no `art` (null: none).
 * - `art`: a picture above the text, drawn on the teal illustration panel (replaces the symbol).
 * - `extra`: controls under the text (buttons, choices).
 * - `eyebrow`: the small teal line above the title. When null the walkthrough shows "<section> · 2 of 6".
 * - `lead`: a larger white sentence before `text` (17 sp), for the one thing to do on this page.
 */
class WalkPage(
    val symbol: ImageVector? = null,
    val tint: Color = Theme.tealBright,
    val title: String,
    val text: String = "",
    val bullets: List<String> = emptyList(),
    val art: (@Composable () -> Unit)? = null,
    val extra: (@Composable () -> Unit)? = null,
    val eyebrow: String? = null,
    val lead: String? = null,
)

/**
 * Pages you swipe (or tap Next) through. The last page's button finishes.
 * The yellow Next / finish button is declared with [PinnedAction], so the hosting screen
 * ([PinnedActionHost]) pins it at the bottom; the page dots and Back sit under the page.
 *
 * - `section`: the eyebrow's prefix: "Set up" gives "Set up · 5 of 6".
 * - `titleStyle`: page titles are 22 sp semibold, the same as a step's title.
 * - `artHeight`: height of the illustration panel for pages with `art`.
 * - `canAdvance`: whether the user may leave page i (e.g. a name is filled in).
 *
 * It is as tall as its content: put it in a scrolling column. To start again from the first page when
 * something changes (the format, say), wrap it in `key(thatThing) { ... }`.
 */
@Composable
fun Walkthrough(
    pages: List<WalkPage>,
    modifier: Modifier = Modifier,
    finishTitle: String = "Done",
    section: String? = null,
    titleStyle: TextStyle = Type.stepTitle,
    artHeight: Dp = 170.dp,
    canAdvance: (Int) -> Boolean = { true },
    onFinish: () -> Unit,
) {
    // A page that can't be left yet is where the pager ends for now, so a swipe can't pass it either.
    val reachable by rememberUpdatedState(max((pages.indices.firstOrNull { !canAdvance(it) }?.plus(1) ?: pages.size), 1))
    val pager = rememberPagerState { reachable }
    val scope = rememberCoroutineScope()
    val current = min(pager.currentPage, max(pages.size - 1, 0))
    val onLastPage = current >= pages.size - 1

    // Leaving a page with a text box (the screen's name) closes the keyboard: the pages after it have nothing to type.
    val focus = LocalFocusManager.current
    LaunchedEffect(pager.targetPage) { focus.clearFocus() }

    fun next() {
        val i = pager.currentPage
        if (i < pages.size - 1 && canAdvance(i)) scope.launch { pager.animateScrollToPage(i + 1, animationSpec = tween(280)) }
    }

    fun back() {
        val i = pager.currentPage
        if (i > 0) scope.launch { pager.animateScrollToPage(i - 1, animationSpec = tween(280)) }
    }

    fun eyebrow(p: WalkPage, i: Int): String? {
        if (p.eyebrow != null) return p.eyebrow
        if (pages.size <= 1) return section
        val count = "${i + 1} of ${pages.size}"
        return if (section != null) "$section · $count" else count
    }

    PinnedAction(if (onLastPage) finishTitle else "Next", enabled = canAdvance(current)) {
        // Read the page at tap time: the host keeps the action while the title stays the same.
        if (pager.currentPage >= pages.size - 1) onFinish() else next()
    }

    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(20.dp)) {
        if (pages.isNotEmpty()) {
            HorizontalPager(
                state = pager,
                modifier = Modifier.fillMaxWidth().animateContentSize(),
                pageSpacing = 24.dp,
                verticalAlignment = Alignment.Top,
            ) { i ->
                val page = pages.getOrNull(i)
                if (page != null) WalkPageView(page, eyebrow(page, i), titleStyle, artHeight)
            }

            // Back (a teal link) on the left, the page dots in the middle.
            Box(Modifier.fillMaxWidth().defaultMinSize(minHeight = 44.dp), contentAlignment = Alignment.Center) {
                if (pages.size > 1) PageDots(count = pages.size, index = current)
                if (current > 0) {
                    LinkButton("Back", Modifier.align(Alignment.CenterStart), style = Type.body) { back() }
                }
            }
        }
    }
}

@Composable
private fun WalkPageView(p: WalkPage, eyebrow: String?, titleStyle: TextStyle, artHeight: Dp) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (eyebrow != null) Eyebrow(eyebrow)
        Text(p.title, style = titleStyle.copy(letterSpacing = (-0.4).sp), color = Color.White)
        val art = p.art
        if (art != null) {
            WalkArtPanel(height = artHeight) { art() }
        } else if (p.symbol != null) {
            WalkArtPanel(height = 120.dp) {
                Icon(p.symbol, contentDescription = null, tint = p.tint, modifier = Modifier.size(52.dp))
            }
        }
        if (p.lead != null) {
            Text(p.lead, style = Type.headline.copy(fontWeight = Type.body.fontWeight, lineHeight = 26.sp))
        }
        if (p.text.isNotEmpty()) {
            Text(p.text, style = Type.body.copy(lineHeight = 23.5.sp), color = Theme.textSecondary)
        }
        if (p.bullets.isNotEmpty()) {
            Card(spacing = 10.dp) {
                for (b in p.bullets) {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.Top) {
                        Icon(Icons.Outlined.CheckCircle, contentDescription = null, tint = p.tint,
                            modifier = Modifier.padding(top = 2.dp).size(16.dp))
                        Text(b, style = Type.body, modifier = Modifier.weight(1f))
                    }
                }
            }
        }
        p.extra?.invoke()
    }
}

/** The illustration panel: the brand teal surface, 18 dp corners, the picture centred. */
@Composable
fun WalkArtPanel(modifier: Modifier = Modifier, height: Dp = 170.dp, content: @Composable BoxScope.() -> Unit) {
    Box(
        modifier.fillMaxWidth().height(height).clip(RoundedCornerShape(18.dp)).background(Theme.surface),
        contentAlignment = Alignment.Center, content = content,
    )
}

// Illustrations
// Flat line drawings: teal outlines on the panel, the screen in the background colour,
// the grey centre patch and the yellow measuring box.

private object ArtColour {
    val line = Theme.tealBright
    val screen = Theme.background
    val patch = Color(0xFF777D7E)
    val track = Color.White.copy(alpha = 0.14f)
}

/**
 * The TV with a grey patch in the middle, and the phone on its stand facing it. Fills the space it is
 * given (an illustration panel).
 */
@Composable
fun PlacementArt(modifier: Modifier = Modifier) {
    val measurer = rememberTextMeasurer()
    val caption = remember(measurer) {
        measurer.measure("15–30 cm · facing the centre", Type.tiny.copy(color = Theme.textSecondary), softWrap = false, maxLines = 1)
    }
    Canvas(
        modifier.fillMaxSize().clearAndSetSemantics {
            contentDescription = "A phone on a stand, 15 to 30 centimetres from the TV, facing the grey patch in the middle"
        },
    ) {
        // Drawn on a 325 × 160 canvas (the design's frame), scaled to fit.
        val s = max(0.01f, min(size.width / 325f, size.height / 160f))
        val perPixel = 1f / density
        withTransform({
            translate((size.width - 325f * s) / 2, (size.height - 160f * s) / 2)
            scale(s, s, pivot = Offset.Zero)
        }) {
            // TV and its stand
            drawRoundRect(ArtColour.screen, topLeft = Offset(28f, 20f), size = Size(228f, 86f), cornerRadius = CornerRadius(7f))
            drawRoundRect(ArtColour.line, topLeft = Offset(28f, 20f), size = Size(228f, 86f), cornerRadius = CornerRadius(7f),
                style = Stroke(2f))
            drawRoundRect(ArtColour.patch, topLeft = Offset(28f + (228f - 76f) / 2, 20f + (86f - 60f) / 2), size = Size(76f, 60f),
                cornerRadius = CornerRadius(1f))
            drawRect(ArtColour.line, topLeft = Offset(28f + (228f - 40f) / 2, 111f), size = Size(40f, 3f))
            // Phone with the measuring box
            drawRoundRect(ArtColour.screen, topLeft = Offset(270f, 60f), size = Size(35f, 62f), cornerRadius = CornerRadius(6f))
            drawRoundRect(ArtColour.line, topLeft = Offset(270f, 60f), size = Size(35f, 62f), cornerRadius = CornerRadius(6f),
                style = Stroke(2f))
            drawRoundRect(Theme.accent, topLeft = Offset(282.5f, 86f), size = Size(10f, 10f), cornerRadius = CornerRadius(1f),
                style = Stroke(1.5f))
            // Its stand: a stem and two legs
            val x = 287.5f
            val stand = Path().apply {
                moveTo(x, 122f)
                lineTo(x, 136f)
                moveTo(x - 21f, 147f)
                lineTo(x, 136f)
                lineTo(x + 21f, 147f)
            }
            drawPath(stand, ArtColour.line, style = Stroke(1.5f, cap = StrokeCap.Round, join = StrokeJoin.Round))
            // The caption was measured in pixels: bring it down to the drawing's own scale.
            withTransform({
                translate(45f, 135f)
                scale(perPixel, perPixel, pivot = Offset.Zero)
            }) {
                drawText(caption)
            }
        }
    }
}

/** Lights off, TV warming up. */
@Composable
fun DarkRoomArt(modifier: Modifier = Modifier) {
    Row(modifier.semantics(mergeDescendants = true) {}, horizontalArrangement = Arrangement.spacedBy(30.dp),
        verticalAlignment = Alignment.Top) {
        DarkRoomItem(Icons.Outlined.Lightbulb, "Lights off", slashed = true)
        DarkRoomItem(Icons.Outlined.Tv, "TV on")
        DarkRoomItem(Icons.Outlined.Timer, "20–30 min")
    }
}

@Composable
private fun DarkRoomItem(icon: ImageVector, label: String, slashed: Boolean = false) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.height(44.dp), contentAlignment = Alignment.Center) {
            Icon(icon, contentDescription = null, tint = ArtColour.line, modifier = Modifier.size(40.dp))
            if (slashed) {
                // "Off": a line struck through the bulb, with a gap of the panel's colour beside it.
                Canvas(Modifier.size(40.dp)) {
                    val from = Offset(size.width * 0.14f, size.height * 0.14f)
                    val to = Offset(size.width * 0.86f, size.height * 0.86f)
                    drawLine(Theme.surface, from, to, strokeWidth = 6.dp.toPx(), cap = StrokeCap.Round)
                    drawLine(ArtColour.line, from, to, strokeWidth = 2.5.dp.toPx(), cap = StrokeCap.Round)
                }
            }
        }
        Text(label, style = Type.small, color = Theme.textSecondary)
    }
}

/** The four formats, in the order to calibrate them, with the current one highlighted. */
@Composable
fun FormatOrderArt(current: SignalMode, modifier: Modifier = Modifier) {
    Column(
        modifier.fillMaxWidth().clearAndSetSemantics {
            contentDescription = "Calibrate in order: SDR, HDR10, HDR10+, Dolby Vision. Now: ${current.label}"
        },
        verticalArrangement = Arrangement.spacedBy(14.dp), horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically) {
            for (m in SignalMode.entries) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp),
                    horizontalAlignment = Alignment.CenterHorizontally) {
                    FitText(
                        m.label, Type.badge.copy(textAlign = TextAlign.Center),
                        Modifier.fillMaxWidth()
                            .background(if (m == current) m.tint else m.tint.copy(alpha = 0.13f), RoundedCornerShape(8.dp))
                            .padding(6.dp),
                        colour = if (m == current) Theme.background else m.tint,
                    )
                    Text(if (m.onYouTube) "YouTube" else "USB file", style = Type.micro, color = Theme.textSecondary, maxLines = 1)
                }
                if (m != SignalMode.entries.last()) {
                    Icon(Icons.Outlined.ChevronRight, contentDescription = null, tint = Theme.textSecondary,
                        modifier = Modifier.padding(bottom = 16.dp).size(12.dp))
                }
            }
        }
        Text("Each format has its own picture settings on the TV", style = Type.small, color = Theme.textSecondary,
            textAlign = TextAlign.Center, modifier = Modifier.padding(horizontal = 16.dp))
    }
}

/** The TV outline that the menu illustrations draw their sliders in, fitted to any size. */
private fun artTVRect(size: Size): Rect {
    val pad = max(1f, min(size.width, size.height) * 0.12f)
    val h = max(1f, size.height - pad * 2)
    val w = max(1f, min(size.width - pad * 2, h * 2.6f))
    return Rect(Offset((size.width - w) / 2, (size.height - h) / 2), Size(w, h))
}

private fun DrawScope.drawArtTV(tv: Rect) {
    val r = CornerRadius(min(9.dp.toPx(), tv.height * 0.1f))
    drawRoundRect(ArtColour.screen, topLeft = tv.topLeft, size = tv.size, cornerRadius = r)
    drawRoundRect(ArtColour.line, topLeft = tv.topLeft, size = tv.size, cornerRadius = r, style = Stroke(1.5.dp.toPx()))
}

/**
 * A white-balance menu on the TV: R, G and B sliders for 2-point, or one slider per point
 * (10 or 20). Everything is sized from the frame, so it always fits. Fills the space it is given.
 */
@Composable
fun WhiteBalanceArt(points: Int, modifier: Modifier = Modifier) {
    Canvas(
        modifier.fillMaxSize().clearAndSetSemantics {
            contentDescription = if (points <= 3) "Red, green and blue sliders" else "$points sliders"
        },
    ) {
        val d = 1.dp.toPx()
        val tv = artTVRect(size)
        drawArtTV(tv)
        val n = if (points <= 3) 3 else points
        val inner = Rect(tv.left + tv.width * 0.12f, tv.top + tv.height * 0.1f, tv.right - tv.width * 0.12f, tv.bottom - tv.height * 0.1f)
        if (inner.width <= 0 || inner.height <= 0) return@Canvas
        val step = inner.width / n
        val track = min(4 * d, max(d, step * 0.3f))
        val knob = min(min(14 * d, max(3 * d, step * 0.72f)), inner.height * 0.3f)
        val heights = listOf(0.15f, 0.4f, 0.5f)
        for (i in 0 until n) {
            val x = inner.left + step * (i + 0.5f)
            drawRoundRect(ArtColour.track, topLeft = Offset(x - track / 2, inner.top), size = Size(track, inner.height),
                cornerRadius = CornerRadius(track / 2))
            val f = if (n == 3) heights[i] else 0.45f + 0.3f * sin(i * 1.1).toFloat()
            val span = max(0f, inner.height - knob)
            val y = inner.top + knob / 2 + span * min(max(f, 0f), 1f)
            val colour = if (i % 3 == 0) Theme.red else if (i % 3 == 1) Theme.green else Theme.blue
            drawCircle(colour, radius = knob / 2, center = Offset(x, y))
        }
    }
}

/**
 * A colour menu on the TV: three slider rows (Hue / Saturation / Brightness, or Red / Green / Blue),
 * or an empty screen when the TV has none. Fills the space it is given.
 */
@Composable
fun ColourMenuArt(menu: ColourMenu, modifier: Modifier = Modifier) {
    val labels = when (menu) {
        ColourMenu.HSL -> listOf("H", "S", "B")
        ColourMenu.RGB_SLIDERS -> listOf("R", "G", "B")
        ColourMenu.OFF -> emptyList()
    }
    val colours = listOf(Theme.red, Theme.green, Theme.blue)
    val measurer = rememberTextMeasurer()
    val none = remember(measurer) { measurer.measure("No colour sliders", Type.tiny.copy(color = Theme.textSecondary)) }
    val letters = remember(measurer, menu) {
        labels.mapIndexed { i, l ->
            measurer.measure(l, Type.micro.copy(color = if (menu == ColourMenu.RGB_SLIDERS) colours[i] else Theme.textSecondary))
        }
    }
    Canvas(
        modifier.fillMaxSize().clearAndSetSemantics {
            contentDescription = when (menu) {
                ColourMenu.OFF -> "No colour menu"
                ColourMenu.HSL -> "Hue, saturation and brightness sliders"
                ColourMenu.RGB_SLIDERS -> "Red, green and blue sliders"
            }
        },
    ) {
        val d = 1.dp.toPx()
        val tv = artTVRect(size)
        drawArtTV(tv)
        if (menu == ColourMenu.OFF) {
            drawText(none, topLeft = Offset(tv.center.x - none.size.width / 2f, tv.center.y - none.size.height / 2f))
            return@Canvas
        }
        val inner = Rect(tv.left + tv.width * 0.12f, tv.top + tv.height * 0.16f, tv.right - tv.width * 0.12f, tv.bottom - tv.height * 0.16f)
        if (inner.width <= 0 || inner.height <= 0) return@Canvas
        val rowStep = inner.height / 3
        val track = min(4 * d, max(d, rowStep * 0.15f))
        val knob = min(14 * d, max(3 * d, rowStep * 0.55f))
        val labelW = if (inner.width > 80 * d) 16 * d else 0f
        val positions = listOf(0.27f, 0.42f, 0.58f)
        for (i in 0 until 3) {
            val y = inner.top + rowStep * (i + 0.5f)
            val letter = letters.getOrNull(i)
            if (labelW > 0 && letter != null) {
                drawText(letter, topLeft = Offset(inner.left + labelW / 2 - 4 * d - letter.size.width / 2f, y - letter.size.height / 2f))
            }
            val x0 = inner.left + labelW
            val w = max(1f, inner.width - labelW)
            drawRoundRect(ArtColour.track, topLeft = Offset(x0, y - track / 2), size = Size(w, track), cornerRadius = CornerRadius(track / 2))
            val x = x0 + knob / 2 + max(0f, w - knob) * positions[i]
            drawCircle(colours[i], radius = knob / 2, center = Offset(x, y))
        }
    }
}

package app.tvcal.android.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Lightbulb
import androidx.compose.material.icons.outlined.RemoveCircleOutline
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.tvcal.android.profiles.onYouTube
import app.tvcal.android.storage.colourSwatch
import app.tvcal.kit.SignalMode

// The design system, following the iPhone app's (its Figma file "Calibrator"). Every screen is built from
// these tokens and parts. Type is the system font.

// Colour

object Theme {
    /** Screens: near-black with a teal cast. */
    val background = Color(0xFF05171A)

    /** Hero cards and illustration panels. */
    val surface = Color(0xFF0D3B42)
    val teal = surface

    /** Links, back arrows, icons, eyebrows, the SDR format. */
    val tealBright = Color(0xFF40B8B0)

    /** The one main action per screen, the current step, the HDR10 format. */
    val accent = Color(0xFFFFD133)
    val accentPressed = Color(0xFFDAB025)

    /** On target, done. */
    val green = Color(0xFF4DCC73)

    /** At the TV's limit, warnings. */
    val limit = Color(0xFFFFB36B)
    val red = Color(0xFFF2544D)
    val blue = Color(0xFF548CFA)
    val hdr10Plus = Color(0xFF9E85FA)
    val dolbyVision = Color(0xFFED73BF)

    /** Card fill: white 6%. */
    val card = Color.White.copy(alpha = 0.06f)

    /** Hairline borders and empty tracks: white 9%. */
    val hairline = Color.White.copy(alpha = 0.09f)
    val textSecondary = Color.White.copy(alpha = 0.6f)

    /** The camera preview's empty fill. */
    val previewFill = Color(0xFF30383A)
    val tealGradient = Brush.linearGradient(listOf(Color(0.07f, 0.30f, 0.33f), surface))

    fun channel(c: String): Color = if (c == "R") red else if (c == "G") green else blue

    fun swatch(name: String): Color {
        val s = colourSwatch[name] ?: Triple(0.8, 0.8, 0.8)
        return Color(s.first.toFloat(), s.second.toFloat(), s.third.toFloat())
    }

    fun deColour(de: Double?): Color {
        if (de == null || de.isNaN()) return textSecondary
        return if (de < 1) green else if (de < 3) Color.White else limit
    }
}

/** Each format has its own colour, so it's always clear which videos belong to which. */
val SignalMode.tint: Color
    get() = when (this) {
        SignalMode.SDR -> Theme.tealBright
        SignalMode.HDR10 -> Theme.accent
        SignalMode.HDR10P -> Theme.hdr10Plus
        SignalMode.DV -> Theme.dolbyVision
    }

/** SDR and HDR10 come first (YouTube); HDR10+ and Dolby Vision are advanced (files played on the TV). */
val SignalMode.isAdvanced: Boolean get() = !onYouTube

/** Recommended order, from 1. */
val SignalMode.order: Int get() = SignalMode.entries.indexOf(this) + 1

val SignalMode.blurb: String
    get() = when (this) {
        SignalMode.SDR -> "Everyday TV. Start here."
        SignalMode.HDR10 -> "HDR films. After SDR."
        SignalMode.HDR10P -> "Pattern files on a USB stick. After HDR10."
        SignalMode.DV -> "Pattern files on a USB stick. After HDR10."
    }

// Type

object Type {
    private fun brand(size: Int, weight: FontWeight = FontWeight.Normal, tracking: Double = 0.0) =
        TextStyle(fontSize = size.sp, fontWeight = weight, letterSpacing = tracking.sp, color = Color.White,
            lineHeight = (size * 1.3).sp)

    /** 28 regular: screen headlines. */
    val display = brand(28, tracking = -0.6).copy(lineHeight = 33.sp)

    /** 25 regular: walkthrough page titles. */
    val pageTitle = brand(25, tracking = -0.6)

    /** 22 semibold: a step's title. */
    val stepTitle = brand(22, FontWeight.SemiBold, -0.4)

    /** 23 regular: card headings ("1 SDR"). */
    val cardTitle = brand(23)

    /** 18 semibold: section headings ("Your screens"). */
    val section = brand(18, FontWeight.SemiBold)

    /** 17 semibold: emphasised titles, video names. */
    val headline = brand(17, FontWeight.SemiBold)

    /** 15: body text; semibold for names and links. */
    val body = brand(15)
    val bodyStrong = brand(15, FontWeight.SemiBold)

    /** 14: format card descriptions. */
    val callout14 = brand(14)

    /** 13: secondary text; semibold for eyebrows and small links. */
    val caption = brand(13)
    val captionStrong = brand(13, FontWeight.SemiBold)

    /** 12: small labels; bold for format badges. */
    val small = brand(12)
    val badge = brand(12, FontWeight.Bold)

    /** 11 and 10: step numbers, format progress labels. */
    val tiny = brand(11)
    val micro = brand(10)

    /** Live readings, readable from across the room (numeric scale: 56 / 40 / 30). */
    fun reading(size: Int = 40) = TextStyle(fontSize = size.sp, fontWeight = FontWeight.SemiBold, color = Color.White,
        fontFeatureSettings = "tnum", lineHeight = (size * 1.15).sp)

    val mono = TextStyle(fontSize = 11.sp, fontFamily = FontFamily.Monospace, color = Color.White.copy(alpha = 0.6f))
}

/** "–" for a missing number, else printf-style %.Nf. */
fun fmt(v: Double?, digits: Int = 1): String =
    if (v == null || v.isNaN() || v.isInfinite()) "–" else app.tvcal.kit.fmt(v, digits)

fun signed(v: Double?, digits: Int = 1): String =
    if (v == null || v.isNaN() || v.isInfinite()) "–" else app.tvcal.kit.fmtSigned(v, digits)

/** The little markdown the texts use: **bold**. */
fun md(text: String): AnnotatedString = buildAnnotatedString {
    var bold = false
    for ((i, part) in text.split("**").withIndex()) {
        if (i > 0) bold = !bold
        if (bold) withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) { append(part) } else append(part)
    }
}

// Buttons

/** The main action: a yellow capsule, dark label, at least 52 dp tall. */
@Composable
fun PrimaryButton(title: String, modifier: Modifier = Modifier, enabled: Boolean = true, onClick: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    Box(
        modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 52.dp)
            .clip(CircleShape)
            .background(if (enabled) (if (pressed) Theme.accentPressed else Theme.accent) else Theme.accent.copy(alpha = 0.2f))
            .clickable(interactionSource = source, indication = null, enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(title, style = Type.body, color = if (enabled) Theme.background else Theme.textSecondary, textAlign = TextAlign.Center)
    }
}

/** A secondary action: a teal-outlined capsule. */
@Composable
fun SecondaryButton(title: String, modifier: Modifier = Modifier, enabled: Boolean = true, onClick: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    Box(
        modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 52.dp)
            .clip(CircleShape)
            .background(if (pressed) Theme.card else Color.Transparent)
            .border(BorderStroke(1.dp, if (enabled) Theme.tealBright else Theme.hairline), CircleShape)
            .clickable(interactionSource = source, indication = null, enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(title, style = Type.body, color = if (enabled) Color.White else Theme.textSecondary, textAlign = TextAlign.Center)
    }
}

/** A text link: teal, semibold, at least 44 dp tall. */
@Composable
fun LinkButton(title: String, modifier: Modifier = Modifier, style: TextStyle = Type.bodyStrong, enabled: Boolean = true,
               colour: Color = Theme.tealBright, onClick: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    Box(
        modifier
            .defaultMinSize(minHeight = 44.dp)
            .clickable(interactionSource = source, indication = null, enabled = enabled, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.CenterStart,
    ) {
        Text(title, style = style, color = (if (enabled) colour else Theme.textSecondary).copy(alpha = if (pressed) 0.6f else 1f))
    }
}

// Surfaces

/** A card: white 6%, hairline border, 18 dp corners, 16 dp padding. */
@Composable
fun Card(modifier: Modifier = Modifier, spacing: Dp = 12.dp, hero: Boolean = false, onClick: (() -> Unit)? = null,
         content: @Composable ColumnScope.() -> Unit) {
    val shape = RoundedCornerShape(18.dp)
    Column(
        modifier
            .fillMaxWidth()
            .clip(shape)
            .background(if (hero) Theme.surface else Theme.card)
            .border(1.dp, Theme.hairline, shape)
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(spacing),
        content = content,
    )
}

/** An icon in a round bubble (36, 44 or 64 dp). */
@Composable
fun IconBubble(icon: ImageVector, tint: Color = Theme.tealBright, size: Dp = 44.dp) {
    Box(Modifier.size(size).background(tint.copy(alpha = 0.1f), CircleShape), contentAlignment = Alignment.Center) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(size * 0.5f))
    }
}

/** "SDR" / "HDR10" ... in the format's colour on a tint of it. */
@Composable
fun ModeBadge(mode: SignalMode) {
    Text(mode.label, style = Type.badge, color = mode.tint,
        modifier = Modifier.background(mode.tint.copy(alpha = 0.13f), RoundedCornerShape(8.dp)).padding(horizontal = 10.dp, vertical = 5.dp))
}

/** A small eyebrow line above a title: "Set up · 5 of 6", "Before → after". */
@Composable
fun Eyebrow(text: String, colour: Color = Theme.tealBright) {
    Text(text, style = Type.small, color = colour)
}

enum class TipTone { TODO, OK, LIMIT }

/** One tip: to do (teal, lightbulb), on target (green, check) or at the TV's limit (orange, minus). */
@Composable
fun TipRow(tone: TipTone, text: String, modifier: Modifier = Modifier) {
    val colour = when (tone) {
        TipTone.OK -> Theme.green
        TipTone.LIMIT -> Theme.limit
        TipTone.TODO -> Theme.tealBright
    }
    val icon = when (tone) {
        TipTone.OK -> Icons.Outlined.CheckCircle
        TipTone.LIMIT -> Icons.Outlined.RemoveCircleOutline
        TipTone.TODO -> Icons.Outlined.Lightbulb
    }
    Row(
        modifier.fillMaxWidth().background(colour.copy(alpha = 0.07f), RoundedCornerShape(16.dp)).padding(14.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.Top,
    ) {
        Icon(icon, contentDescription = null, tint = colour, modifier = Modifier.size(20.dp))
        Text(md(text), style = Type.caption, color = if (tone == TipTone.TODO) Color.White else colour, modifier = Modifier.weight(1f))
    }
}

/** Page dots: 6 dp, the current one 8 dp and yellow. */
@Composable
fun PageDots(count: Int, index: Int, modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth().semantics { contentDescription = "Page ${index + 1} of $count" },
        horizontalArrangement = Arrangement.spacedBy(7.dp, Alignment.CenterHorizontally), verticalAlignment = Alignment.CenterVertically) {
        for (i in 0 until count) {
            Box(Modifier.size(if (i == index) 8.dp else 6.dp)
                .background(if (i == index) Theme.accent else Color.White.copy(alpha = 0.25f), CircleShape))
        }
    }
}

/** A thin progress track (4 dp) in a colour. */
@Composable
fun ProgressTrack(value: Double, colour: Color = Theme.tealBright, modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth().height(4.dp).background(Theme.hairline, CircleShape)) {
        Box(Modifier.fillMaxWidth(value.coerceIn(0.0, 1.0).toFloat()).height(4.dp).background(colour, CircleShape))
    }
}

@Composable
fun VSpace(h: Dp) = Spacer(Modifier.height(h))

@Composable
fun HSpace(w: Dp) = Spacer(Modifier.width(w))

// The pinned main action

/**
 * A screen's main action, declared by whatever composable is showing (a step, a page) with [PinnedAction]
 * and drawn pinned at the bottom by the screen that hosts it ([PinnedActionHost]).
 */
class PinnedActionState {
    var title by mutableStateOf<String?>(null)
    var enabled by mutableStateOf(true)
    var action: () -> Unit = {}
    internal var owner: Any? = null
}

val LocalPinnedAction = compositionLocalOf<PinnedActionState?> { null }

/** Declares this screen's main (yellow) action. A null title declares none (while measuring, say). */
@Composable
fun PinnedAction(title: String?, enabled: Boolean = true, action: () -> Unit) {
    val state = LocalPinnedAction.current ?: return
    val owner = remember { Any() }
    SideEffect {
        state.owner = owner
        state.title = title
        state.enabled = enabled
        state.action = action
    }
    DisposableEffect(owner) {
        onDispose {
            if (state.owner === owner) {
                state.owner = null
                state.title = null
            }
        }
    }
}

/** Pins the main action declared inside `content` at the bottom of the screen. */
@Composable
fun PinnedActionHost(modifier: Modifier = Modifier, content: @Composable BoxScope.() -> Unit) {
    val state = remember { PinnedActionState() }
    CompositionLocalProvider(LocalPinnedAction provides state) {
        Column(modifier.fillMaxSize()) {
            Box(Modifier.weight(1f).fillMaxWidth(), content = content)
            val title = state.title
            if (title != null) {
                Box(Modifier.fillMaxWidth().background(Theme.background.copy(alpha = 0.96f)).navigationBarsPadding()
                    .padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 8.dp)) {
                    PrimaryButton(title, enabled = state.enabled) { state.action() }
                }
            }
        }
    }
}

/** A fixed bottom bar for a screen's one main action, when the screen builds it itself. */
@Composable
fun BottomActionBar(content: @Composable () -> Unit) {
    Box(Modifier.fillMaxWidth().background(Theme.background.copy(alpha = 0.96f)).navigationBarsPadding()
        .padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 8.dp)) { content() }
}

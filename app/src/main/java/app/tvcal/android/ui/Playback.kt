package app.tvcal.android.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ArrowDownward
import androidx.compose.material.icons.outlined.CropFree
import androidx.compose.material.icons.outlined.NorthEast
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.tvcal.android.measure.SweepRunner
import app.tvcal.android.profiles.onYouTube
import app.tvcal.kit.ColourMath
import app.tvcal.kit.Patch
import app.tvcal.kit.PatchKind
import app.tvcal.kit.Patterns
import app.tvcal.kit.SignalMode
import kotlin.math.log10
import kotlin.math.max

// Playing pattern videos and measuring them: the "play this on the TV" card and the progress while a
// video is measured.

/** 14 semibold: a video's title in the small cards. */
private val fileTitle = Type.callout14.copy(fontWeight = FontWeight.SemiBold)

private val cardShape = RoundedCornerShape(18.dp)

/** The play cards' own surface: the card fill and hairline, 18 dp corners (each card adds its 12 dp padding). */
private fun Modifier.playCard(): Modifier =
    fillMaxWidth().clip(cardShape).background(Theme.card).border(1.dp, Theme.hairline, cardShape)

/**
 * "Play on the TV": a little TV in the format's colour, the video's title, and a link to open it on
 * YouTube (or get the USB file). The whole card is the link when there is one; with no link yet it only
 * says where the video comes from.
 *
 * `compact`: the small card beside a live reading ("Play on the TV · SDR · YouTube", the title and, with
 * `patch`, a swatch of the pattern on screen and its name: "100% white").
 */
@Composable
fun PlayFileCard(
    file: String,
    mode: SignalMode,
    modifier: Modifier = Modifier,
    fromStart: Boolean = false,
    compact: Boolean = false,
    patch: Patch? = null,
) {
    val sourceLabel = if (mode.onYouTube) "YouTube" else "USB file"
    val playLabel = if (fromStart) "Play on the TV, from the start" else "Play on the TV"

    if (compact) {
        Column(modifier.playCard().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("$playLabel · ${mode.label} · $sourceLabel", style = Type.tiny, color = Theme.tealBright)
            Text(file, style = fileTitle)
            if (patch != null) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(24.dp, 18.dp).background(patchColour(patch.kind, patch.id, patch.level), RoundedCornerShape(2.dp)))
                    Text(patchLabel(patch.name), style = Type.tiny, color = Theme.textSecondary)
                }
            }
        }
        return
    }

    // The video itself on YouTube (or its playlist), or the pattern download.
    val links = LocalApp.current.links.links
    val context = LocalContext.current
    val url = if (mode.onYouTube) (links.video(file) ?: links.playlist(mode)) else links.download(mode)
    val linkText = if (mode.onYouTube) "Open on YouTube" else "Get the USB file"
    Row(
        modifier.playCard()
            .then(if (url != null) Modifier.clickable(onClickLabel = linkText, role = Role.Button) { openUrl(context, url) } else Modifier)
            .padding(12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        TVPlayArt(Modifier.size(92.dp, 64.dp), tint = mode.tint)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(playLabel.uppercase(), style = Type.micro.copy(fontWeight = FontWeight.SemiBold, letterSpacing = 0.6.sp), color = mode.tint)
            Text(file, style = Type.bodyStrong)
            if (url != null) {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(linkText, style = Type.small, color = Theme.tealBright)
                    Icon(if (mode.onYouTube) Icons.Outlined.NorthEast else Icons.Outlined.ArrowDownward, contentDescription = null,
                        tint = Theme.tealBright, modifier = Modifier.size(12.dp))
                }
            } else {
                Text(if (mode.onYouTube) "YouTube · on your TV" else "USB file", style = Type.small, color = Theme.textSecondary)
            }
        }
    }
}

/**
 * Progress while a video is measured: waiting for its flashes, then each patch in turn.
 * Shows the screen's headline ("Start the video on the TV", "Measuring 50% grey") unless `showsTitle` is
 * false. The Cancel button is pinned by the hosting screen; pass `showsCancel = true` to draw it in the
 * card instead. Draws nothing while the runner is idle, done or failed.
 */
@Composable
fun MeasuringCard(
    runner: SweepRunner,
    file: String,
    mode: SignalMode,
    modifier: Modifier = Modifier,
    showsTitle: Boolean = true,
    showsCancel: Boolean = false,
) {
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        when (runner.phase) {
            SweepRunner.Phase.Waiting -> WaitingForFlashes(file, mode, showsTitle)
            SweepRunner.Phase.Measuring -> MeasuringPatches(runner, mode, showsTitle)
            else -> {}
        }
        // Stays in place from waiting through measuring, so the camera's picture isn't torn down between them.
        if (runner.usesCamera && runner.running) {
            CameraSees(runner, waiting = runner.phase == SweepRunner.Phase.Waiting)
        }
        if (showsCancel && runner.running) {
            SecondaryButton("Cancel") { runner.cancel() }
        }
    }
}

/**
 * What the camera sees while it measures: its live picture with the measuring box, and its latest reading.
 * (An addition to the iPhone app's screen, which shows neither: it makes plain whether the camera is
 * pointed at the pattern and whether readings are arriving at all.)
 */
@Composable
private fun CameraSees(runner: SweepRunner, waiting: Boolean) {
    val camera = LocalApp.current.camera
    val approximate = LocalApp.current.profiles.isStandard
    Card(spacing = 10.dp) {
        Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
            CameraViewfinder(camera = camera, modifier = Modifier.width(84.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("What the camera sees", style = Type.captionStrong, color = Theme.tealBright)
                val xyz = runner.latest
                when {
                    !camera.running ->
                        Text("The camera is off. ${camera.message}", style = Type.caption, color = Theme.limit)
                    runner.misses >= 3 ->
                        Text("No readings are coming from the camera.", style = Type.caption, color = Theme.limit)
                    xyz == null ->
                        Text("Taking the first reading…", style = Type.caption, color = Theme.textSecondary)
                    else -> {
                        val xy = ColourMath.xyzToXY(xyz)
                        Text((if (approximate) "about " else "") + fmt(xyz.y, if (xyz.y < 10) 2 else 1) + " cd/m²",
                            style = Type.reading(22))
                        Text("x ${fmt(xy.x, 3)}  y ${fmt(xy.y, 3)} · ${runner.readings} readings",
                            style = Type.small, color = Theme.textSecondary)
                    }
                }
                Sparkline(values = runner.recent, modifier = Modifier.fillMaxWidth().height(28.dp))
            }
        }
        if (waiting) {
            Text("Keep the yellow box on the middle of the TV. The number should jump when the video's white flash comes up.",
                style = Type.caption, color = Theme.textSecondary)
        }
    }
}

// Waiting for the flashes

@Composable
private fun ColumnScope.WaitingForFlashes(file: String, mode: SignalMode, showsTitle: Boolean) {
    if (showsTitle) {
        Text("Start the video on the TV", style = Type.stepTitle)
    }
    Card(spacing = 12.dp, hero = true) {
        val pulse by rememberInfiniteTransition(label = "waiting").animateFloat(
            initialValue = 1f, targetValue = 0.35f, animationSpec = infiniteRepeatable(tween(900), RepeatMode.Reverse), label = "pulse")
        Box(Modifier.fillMaxWidth().height(120.dp), contentAlignment = Alignment.Center) {
            Icon(Icons.Outlined.CropFree, contentDescription = null, tint = Theme.tealBright, modifier = Modifier.size(64.dp).alpha(pulse))
        }
        Text("Waiting for its flashes…", style = Type.bodyStrong, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
    }
    WaitingFileCard(file, mode)
    Text(
        if (mode.onYouTube) "Its title starts with ${mode.packPrefix}. Ads are fine: the app keeps waiting."
        else "Its file name starts with ${mode.packPrefix}.",
        style = Type.caption, color = Theme.textSecondary,
    )
}

// Measuring each patch

@Composable
private fun ColumnScope.MeasuringPatches(runner: SweepRunner, mode: SignalMode, showsTitle: Boolean) {
    val patches = runner.patches
    val index = runner.index
    val current = patches.getOrNull(index)
    val doneCount = patches.count { it.done }
    // How each pattern looks on screen: grey levels come from the format's own patterns.
    val levels = remember(mode.isHDR) { Patterns.sequence(mode.isHDR).patches.associate { it.id to it.level } }
    fun colour(p: SweepRunner.PatchProgress): Color = patchColour(p.kind, p.id, levels[p.id])

    if (showsTitle) {
        Text(if (current != null) "Measuring ${patchLabel(current.name)}" else "Measuring…", style = Type.stepTitle)
    }
    Card(spacing = 12.dp, hero = true) {
        val shown by animateColorAsState(if (current != null) colour(current) else Theme.card, tween(300), label = "patch")
        Box(Modifier.fillMaxWidth().height(130.dp), contentAlignment = Alignment.Center) {
            Box(Modifier.size(110.dp).background(shown, RoundedCornerShape(9.dp)))
        }
        Text("$doneCount of ${patches.size} patches",
            style = Type.section.copy(fontSize = 19.sp, fontFeatureSettings = "tnum"), textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth())
    }
    Card(spacing = 16.dp) {
        Row(
            Modifier.fillMaxWidth().clearAndSetSemantics { contentDescription = "$doneCount of ${patches.size} patches measured" },
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            patches.forEachIndexed { i, p ->
                val shape = RoundedCornerShape(3.dp)
                Box(
                    Modifier.weight(1f).height(28.dp)
                        .background(if (p.done) (if (p.Y == null) Theme.limit else colour(p)) else Theme.card, shape)
                        .border(1.dp, if (!p.done && i == index) Theme.accent else Theme.hairline, shape),
                )
            }
        }
        Sparkline(values = runner.recent, modifier = Modifier.fillMaxWidth().height(62.dp))
        val latest = runner.latestY
        val reading = "${fmt(latest, if ((latest ?: 0.0) < 10) 2 else 1)} cd/m²"
        Text(
            buildAnnotatedString {
                append("Camera sees ")
                withStyle(SpanStyle(fontWeight = FontWeight.SemiBold, color = Color.White)) { append(reading) }
            },
            style = Type.caption, color = Theme.textSecondary,
        )
    }
    Text("Keep the TV menu closed and the phone still.", style = Type.caption, color = Theme.textSecondary)
}

/** The video to play while waiting: its format, where it comes from and its title. */
@Composable
fun WaitingFileCard(file: String, mode: SignalMode, modifier: Modifier = Modifier) {
    Column(modifier.playCard().padding(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            ModeBadge(mode)
            Spacer(Modifier.weight(1f))
            Text(if (mode.onYouTube) "YouTube · on your TV" else "USB file", style = Type.small, color = Theme.textSecondary,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Text(file, style = fileTitle)
    }
}

/** How a pattern looks on screen: its colour, or its grey level. */
private fun patchColour(kind: PatchKind, id: String, level: Double?): Color {
    if (kind == PatchKind.COLOUR) return Theme.swatch(id)
    val white = (level ?: 1.0).coerceIn(0.0, 1.0).toFloat()
    return Color(white, white, white)
}

/** "100% WHITE" -> "100% white", "PQ 50% GREY (92 nits)" -> "50% grey (92 nits)". */
private fun patchLabel(name: String): String = name.replace("PQ ", "").lowercase()

/** The camera's recent brightness readings, as a line. Give it a height (the measuring card uses 62 dp). */
@Composable
fun Sparkline(values: List<Double>, modifier: Modifier = Modifier, colour: Color = Theme.tealBright) {
    Canvas(modifier) {
        val logs = values.filter { it.isFinite() }.map { log10(max(it, 0.01)) }
        if (logs.size < 2) return@Canvas
        val lo = logs.min()
        val hi = max(logs.max(), lo + 0.5)
        val path = Path()
        logs.forEachIndexed { i, v ->
            val x = size.width * i / (logs.size - 1)
            val y = 1.dp.toPx() + (size.height - 2.dp.toPx()) * (1 - ((v - lo) / (hi - lo)).toFloat())
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        drawPath(path, colour, style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}

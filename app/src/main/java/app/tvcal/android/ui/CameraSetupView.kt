package app.tvcal.android.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ArrowDownward
import androidx.compose.material.icons.outlined.DarkMode
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.tvcal.android.AppModel
import app.tvcal.android.camera.CameraMeter
import app.tvcal.android.measure.FreeMeter
import app.tvcal.android.profiles.ProfileService
import app.tvcal.kit.LiveAnalysis
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlin.math.min

// Getting the camera ready: profile, start, darkness, placement (the iPhone app's Views/CameraSetupView.swift),
// and the free-running live meter.

/** Digits that don't jump about as a number changes. */
private fun TextStyle.tabular(): TextStyle = copy(fontFeatureSettings = "tnum")

/** "RED" -> "Red". */
private fun String.capitalised(): String = lowercase().replaceFirstChar { it.uppercase() }

/** What a test reading gave. */
private sealed class TestOutcome {
    class Reading(val luminance: Double, val x: Double, val y: Double, val uneven: Boolean) : TestOutcome()
    class Failed(val why: String) : TestOutcome()
}

/** Where the setup is: one main (yellow) action per stage. */
private enum class SetupStage { START, DARKNESS, PLACEMENT, READY }

/** The setup screen's own state, and everything worked out from it and the camera. */
private class CameraSetup(val app: AppModel) {
    val camera: CameraMeter get() = app.camera
    val profiles: ProfileService get() = app.profiles

    var test by mutableStateOf<TestOutcome?>(null)
    var showLog by mutableStateOf(false)

    /** Measuring the darkness again (after a system update, say) while a measurement is already kept. */
    var redoDark by mutableStateOf(false)

    val testPassed: Boolean get() = (test as? TestOutcome.Reading)?.let { !it.uneven } ?: false

    val stage: SetupStage
        get() = when {
            !camera.running -> SetupStage.START
            camera.dark == null || redoDark -> SetupStage.DARKNESS
            testPassed -> SetupStage.READY
            else -> SetupStage.PLACEMENT
        }

    /**
     * The camera's own message, when it says something the stages don't: progress (teal) or a problem
     * (orange), such as light getting in while measuring the darkness.
     */
    val messageTip: Pair<TipTone, String>?
        get() {
            val m = camera.message
            val quiet = listOf("The camera is off.", "Cover the lens and measure the darkness once.", "Ready to measure.",
                "Ready. Point the box at the centre of the TV.")
            if (m.isEmpty() || m in quiet) return null
            // "Measuring with the lens covered…" would contradict the screen-up instructions; the button
            // being busy says enough.
            if (m.startsWith("Measuring")) return null
            return (if (m.endsWith("…")) TipTone.TODO else TipTone.LIMIT) to m
        }

    val darknessActionTitle: String
        get() = if (redoDark || messageTip?.first == TipTone.LIMIT) "Measure the darkness again" else "Measure the darkness"

    /** "4 setup checks complete" / "2 of 4 setup checks complete". */
    val checksText: String
        get() {
            val done = listOf(profiles.profile != null, camera.running, camera.running && camera.dark != null && !redoDark, testPassed)
                .count { it }
            return if (done == 4) "4 setup checks complete" else "$done of 4 setup checks complete"
        }

    /** The steps already done, shown above the next one. */
    val doneSoFar: String get() = if (profiles.profile != null) "✓ Profile · ✓ camera locked" else "✓ Camera locked"

    val lockedText: String
        get() {
            val s = camera.settings
            val ap = s.aperture?.let { "aperture f/${fmt(it, 1)}" } ?: "fixed aperture"
            val size = if (camera.engine.capturedSize.isEmpty()) "" else ", RAW photos ${camera.engine.capturedSize}"
            return "Locked: back main camera, ISO ${(s.iso ?: 0.0).toInt()}, $ap, focus closest$size"
        }

    /** One line for the ready summary. */
    val lockedSummary: String
        get() {
            val s = camera.settings
            val ap = s.aperture?.let { "f/${fmt(it, 1)}" } ?: "fixed aperture"
            return "Settings locked · ISO ${(s.iso ?: 0.0).toInt()} · $ap · focus fixed"
        }

    suspend fun measureDark() {
        test = null
        camera.measureDark()
        if (camera.message.startsWith("Ready")) redoDark = false
    }

    suspend fun runTest() {
        val meter = app.freeMeter()
        if (meter == null) {
            test = TestOutcome.Failed(app.cameraBlocker ?: "The camera isn't ready.")
            return
        }
        try {
            val xyz = meter.read().xyz
            if (xyz == null) {
                test = TestOutcome.Failed("No reading. Is the TV showing something bright in the box?")
                return
            }
            val a = LiveAnalysis.of(xyz, hdr = false)
            val uneven = (camera.lastReading?.uneven ?: 0.0) > 0.05
            test = TestOutcome.Reading(luminance = xyz.y, x = a.xy.x, y = a.xy.y, uneven = uneven)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            test = TestOutcome.Failed(e.message ?: "The camera couldn't take a reading.")
        }
    }
}

/** This app's page in the system settings, where a refused camera permission can be allowed. */
private fun openAppSettings(context: Context) {
    try {
        context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (_: ActivityNotFoundException) {
    }
}

/**
 * Camera setup: start -> darkness -> placement/test reading -> ready. Used as the pushed Route.Camera screen
 * and inside CameraSetupSheet; it draws its own content only (no top bar), and calls `onDone` when the
 * user finishes ("Done").
 */
@Composable
fun CameraSetupView(onDone: () -> Unit) {
    val app = LocalApp.current
    val camera = app.camera
    val profiles = app.profiles
    val setup = remember(app) { CameraSetup(app) }
    val startCamera = rememberCameraStarter()
    val scope = rememberCoroutineScope()
    val stage = setup.stage

    val running = camera.running
    LaunchedEffect(running) {
        if (!running) {
            setup.test = null
            setup.redoDark = false
        }
    }

    Column(Modifier.fillMaxSize().background(Theme.background)) {
        // The preview stays put while the steps scroll underneath.
        Column(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 4.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(Modifier.fillMaxWidth().height(240.dp), contentAlignment = Alignment.Center) {
                CameraViewfinder(camera = camera, modifier = Modifier.size(width = 180.dp, height = 240.dp))
            }
            Text("Blurry on purpose: it averages out the TV's pixels", style = Type.small, color = Theme.textSecondary,
                modifier = Modifier.fillMaxWidth())
        }

        Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (profiles.isStandard) {
                TipRow(tone = TipTone.LIMIT, text = "Using an approximate camera profile: readings are approximate.")
            }
            Crossfade(targetState = stage, animationSpec = tween(200), label = "stage") { shown ->
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    when (shown) {
                        SetupStage.START -> StartStep(setup)
                        SetupStage.DARKNESS -> DarknessStep(setup)
                        SetupStage.PLACEMENT -> PlacementStep(setup)
                        SetupStage.READY -> ReadySummary(setup)
                    }
                }
            }
            if (stage != SetupStage.START || camera.logLines.isNotEmpty()) {
                CameraLog(setup)
            }
        }

        // The pinned main action.
        BottomActionBar {
            when (stage) {
                SetupStage.START -> PrimaryButton(if (camera.needsPermission) "Allow the camera" else "Start the camera",
                    enabled = profiles.profile != null && profiles.cameraProblem == null && !camera.busy) { startCamera() }
                SetupStage.DARKNESS -> PrimaryButton(setup.darknessActionTitle, enabled = !camera.busy) {
                    scope.launch { setup.measureDark() }
                }
                SetupStage.PLACEMENT -> PrimaryButton("Test reading",
                    enabled = camera.ready && !camera.busy && profiles.profile != null) {
                    scope.launch { setup.runTest() }
                }
                SetupStage.READY -> PrimaryButton("Done", onClick = onDone)
            }
        }
    }
}

// Stages

/** Steps 1 and 2: the camera profile, then starting the camera. */
@Composable
private fun ColumnScope.StartStep(setup: CameraSetup) {
    val camera = setup.camera
    val profiles = setup.profiles
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val problem = profiles.cameraProblem
    // A start that failed for the same reason the card below gives is said once.
    val tip = setup.messageTip?.takeIf { it.second != problem }
    if (tip != null) {
        TipRow(tone = tip.first, text = tip.second)
    }
    if (camera.needsPermission) {
        // Refused: the main button asks again, and Android stops asking after the second no.
        LinkButton("Open the app's settings") { openAppSettings(context) }
    }
    if (problem != null) {
        // This phone's camera can't be used as a meter at all.
        Card {
            Text(problem, style = Type.body)
            Text("The app measures with RAW photos at a fixed exposure, which this phone's camera doesn't offer. " +
                "You can still see how everything works with the demo screen on the home screen.",
                style = Type.caption, color = Theme.textSecondary)
        }
        return
    }
    StepCard("1 · Camera profile") {
        if (profiles.profile != null && profiles.isStandard) {
            // No profile of its own for this model: the approximate one, and what that means.
            Text(profiles.summary, style = Type.body)
        } else if (profiles.profile != null) {
            Text(profiles.summary, style = Type.bodyStrong)
        } else {
            Text(profiles.summary, style = Type.body)
            SecondaryButton("Check again") { scope.launch { profiles.refresh() } }
        }
    }
    StepCard("2 · Start camera") {
        Text("Exposure and focus stay locked after you start.", style = Type.body)
    }
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("Next: measure darkness", style = Type.body)
            Text("Then place your phone on a stand", style = Type.caption, color = Theme.textSecondary)
        }
        Icon(Icons.Outlined.ArrowDownward, contentDescription = null, tint = Theme.tealBright, modifier = Modifier.size(20.dp))
    }
}

/** Step 3: the sensor's baseline with the lens in total darkness. */
@Composable
private fun ColumnScope.DarknessStep(setup: CameraSetup) {
    StepCard(setup.doneSoFar) {
        Text("3 · Measure darkness", style = Type.cardTitle.copy(letterSpacing = (-0.6).sp))
        DarknessIllustration()
        Text(md("This needs **total darkness**: lay the phone screen-up on a table, so the camera is pressed flat against it. " +
            "A fingertip isn't enough."), style = Type.caption, color = Theme.textSecondary)
        if (setup.redoDark && !setup.camera.busy) {
            LinkButton("Keep the last measurement", style = Type.captionStrong) { setup.redoDark = false }
        }
    }
    val tip = setup.messageTip
    if (tip != null) {
        TipRow(tone = tip.first, text = tip.second)
    }
}

/** Step 4: the phone on a stand, pointing at the middle of the TV, and a test reading. */
@Composable
private fun ColumnScope.PlacementStep(setup: CameraSetup) {
    Text("4 · Place the phone", style = Type.stepTitle)
    PlacementIllustration()
    Text("A hand's length (15–30 cm) from the TV, square to it, level with the centre. The grey patch should fill the " +
        "yellow box with room to spare.", style = Type.body, color = Theme.textSecondary)
    val tip = setup.messageTip
    if (tip != null) {
        TipRow(tone = tip.first, text = tip.second)
    }
    when (val t = setup.test) {
        is TestOutcome.Reading -> {
            TipRow(tone = TipTone.OK, text = "Test reading received")
            if (t.uneven) {
                TipRow(tone = TipTone.LIMIT, text = "The box isn't evenly lit: move closer so the patch fills it.")
            }
            Card {
                Text("${fmt(t.luminance, if (t.luminance < 10) 2 else 1)} cd/m²", style = Type.bodyStrong.tabular())
                Text("x ${fmt(t.x, 4)} · y ${fmt(t.y, 4)}", style = Type.caption.tabular(), color = Theme.textSecondary)
            }
        }
        is TestOutcome.Failed -> TipRow(tone = TipTone.LIMIT, text = t.why)
        null -> {}
    }
}

/** Everything done: the green summary. */
@Composable
private fun ColumnScope.ReadySummary(setup: CameraSetup) {
    Card {
        Text(setup.doneSoFar, style = Type.small, color = Theme.green)
        Text("✓ Darkness measured", style = Type.body, color = Theme.green)
        Text("✓ Phone placement checked", style = Type.body, color = Theme.green)
        Text(setup.lockedSummary, style = Type.caption, color = Theme.textSecondary)
    }
    TipRow(tone = TipTone.OK, text = "Ready to measure. Keep the phone still.")
}

// Camera log

@Composable
private fun CameraLog(setup: CameraSetup) {
    val camera = setup.camera
    val context = LocalContext.current
    val stage = setup.stage
    val shown = setup.showLog
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        val turn by animateFloatAsState(if (shown) 180f else 0f, tween(200), label = "chevron")
        Row(
            Modifier.fillMaxWidth().heightIn(min = 48.dp)
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, role = Role.Button) {
                    setup.showLog = !setup.showLog
                }
                .semantics(mergeDescendants = true) { stateDescription = if (shown) "Shown" else "Hidden" },
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("Camera log", style = Type.body)
                Text(setup.checksText, style = Type.caption, color = Theme.textSecondary)
            }
            Icon(Icons.Outlined.KeyboardArrowDown, contentDescription = null, tint = Theme.tealBright,
                modifier = Modifier.size(20.dp).rotate(turn))
        }

        if (shown) {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (camera.running) {
                    Text(setup.lockedText, style = Type.caption, color = Theme.textSecondary)
                    Column {
                        if (camera.dark != null && stage != SetupStage.DARKNESS) {
                            LinkButton("Measure the darkness again", style = Type.captionStrong, enabled = !camera.busy) {
                                setup.test = null
                                setup.redoDark = true
                            }
                        }
                        if (stage == SetupStage.READY) {
                            LinkButton("Test again", style = Type.captionStrong, enabled = !camera.busy) { setup.test = null }
                        }
                        LinkButton("Stop the camera", style = Type.captionStrong, enabled = !camera.busy) { camera.stop() }
                    }
                }
                if (camera.logLines.isNotEmpty()) {
                    LinkButton("Share the log", style = Type.captionStrong) {
                        shareText(context, camera.logLines.joinToString("\n"), "Camera log")
                    }
                }
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    for (line in camera.logLines.takeLast(40)) {
                        Text(line, style = Type.mono)
                    }
                }
            }
        }
    }
}

// Parts

/** A step card: a teal eyebrow ("1 · Camera profile"), then the step. */
@Composable
private fun StepCard(eyebrow: String, content: @Composable ColumnScope.() -> Unit) {
    Card(spacing = 12.dp) {
        Text(eyebrow, style = Type.small, color = Theme.tealBright)
        content()
    }
}

/** The phone lying screen-up on a table, in the dark (design: darkness "Instruction illustration"). */
@Composable
private fun DarknessIllustration() {
    Column(
        Modifier.fillMaxWidth().height(100.dp).background(Theme.surface, RoundedCornerShape(18.dp)).clearAndSetSemantics {
            contentDescription = "The phone lying screen-up on a table, its back camera pressed flat against it"
        },
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(Icons.Outlined.DarkMode, contentDescription = null, tint = Theme.accent, modifier = Modifier.padding(top = 10.dp).size(28.dp))
        Box(Modifier.padding(top = 10.dp).size(width = 160.dp, height = 18.dp).background(Theme.background, RoundedCornerShape(8.dp))
            .border(2.dp, Theme.tealBright, RoundedCornerShape(8.dp)))
        Box(Modifier.padding(top = 2.dp).padding(horizontal = 20.dp).fillMaxWidth().height(2.dp).background(Theme.tealBright))
        Text("Screen facing up", style = Type.tiny, color = Theme.textSecondary, modifier = Modifier.padding(top = 5.dp))
    }
}

/**
 * The TV with a grey patch in the middle, and the phone on its stand facing it (design: placement
 * "Instruction illustration", 190 dp tall). Drawn on the design's 353 dp canvas, centred; scaled down on a
 * screen too narrow for it.
 */
@Composable
private fun PlacementIllustration() {
    val measurer = rememberTextMeasurer()
    val caption = remember(measurer) {
        measurer.measure("15–30 cm · facing the centre", Type.tiny.copy(color = Theme.textSecondary), softWrap = false, maxLines = 1)
    }
    Canvas(
        Modifier.fillMaxWidth().height(190.dp).clip(RoundedCornerShape(18.dp)).background(Theme.surface).clearAndSetSemantics {
            contentDescription = "The phone on a stand, 15 to 30 centimetres from the TV, facing the middle of the screen"
        },
    ) {
        val d = 1.dp.toPx()
        val fit = min(1f, size.width / (300 * d))
        val k = d * fit                                  // pixels per design point
        val ox = (size.width - 353 * k) / 2
        val oy = (size.height - 190 * k) / 2

        fun fill(colour: Color, x: Float, y: Float, w: Float, h: Float, r: Float) =
            drawRoundRect(colour, topLeft = Offset(ox + x * k, oy + y * k), size = Size(w * k, h * k), cornerRadius = CornerRadius(r * k))

        // A border drawn inside the shape's edge.
        fun border(colour: Color, x: Float, y: Float, w: Float, h: Float, r: Float, line: Float) =
            drawRoundRect(colour, topLeft = Offset(ox + (x + line / 2) * k, oy + (y + line / 2) * k),
                size = Size((w - line) * k, (h - line) * k), cornerRadius = CornerRadius((r - line / 2) * k), style = Stroke(line * k))

        // TV, its grey centre patch, and its stand.
        fill(Theme.background, 28f, 20f, 228f, 116f, 7f)
        fill(Color(0xFF777D7E), 104f, 33f, 76f, 90f, 1f)
        border(Theme.tealBright, 28f, 20f, 228f, 116f, 7f, 2f)
        drawRect(Theme.tealBright, topLeft = Offset(ox + 122 * k, oy + 141 * k), size = Size(40 * k, 3 * k))
        // The phone, its measuring box, and the stand.
        fill(Theme.background, 270f, 90f, 35f, 62f, 6f)
        border(Theme.tealBright, 270f, 90f, 35f, 62f, 6f, 2f)
        border(Theme.accent, 282f, 115f, 10f, 10f, 1f, 1.5f)
        val x = ox + 287.5f * k
        val foot = Offset(x, oy + 166 * k)
        drawLine(Theme.tealBright, Offset(x, oy + 152 * k), foot, strokeWidth = 2 * k, cap = StrokeCap.Round)
        drawLine(Theme.tealBright, foot, Offset(ox + 268 * k, oy + 176 * k), strokeWidth = 2 * k, cap = StrokeCap.Round)
        drawLine(Theme.tealBright, foot, Offset(ox + 307 * k, oy + 176 * k), strokeWidth = 2 * k, cap = StrokeCap.Round)
        // The caption was measured at full size: bring it down with the drawing on a narrow screen.
        withTransform({
            translate(ox + 45 * k, oy + 165 * k)
            scale(fit, fit, pivot = Offset.Zero)
        }) {
            drawText(caption)
        }
    }
}

// Live meter

/** A two-way switch, like the iPhone's segmented control: the chosen side is raised. */
@Composable
private fun SegmentedPicker(label: String, options: List<String>, selected: Int, onSelect: (Int) -> Unit) {
    Row(
        Modifier.fillMaxWidth().height(44.dp).background(Theme.card, RoundedCornerShape(10.dp)).padding(2.dp).selectableGroup()
            .semantics { contentDescription = label },
    ) {
        options.forEachIndexed { i, text ->
            val on = i == selected
            Box(
                Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(8.dp))
                    .background(if (on) Color.White.copy(alpha = 0.16f) else Color.Transparent)
                    .selectable(selected = on, interactionSource = remember { MutableInteractionSource() }, indication = null,
                        role = Role.RadioButton) { onSelect(i) },
                contentAlignment = Alignment.Center,
            ) {
                Text(text, style = if (on) Type.bodyStrong else Type.body)
            }
        }
    }
}

/** Whatever the camera sees: white balance or the nearest colour (Route.Live), with its own Screen top bar. */
@Composable
fun LiveMeterView() {
    val app = LocalApp.current
    val nav = LocalNav.current
    val meter = remember { FreeMeter() }
    var hdr by rememberSaveable { mutableStateOf(false) }
    val blocker = app.cameraBlocker

    // Starts when the screen appears, when the targets change, and when the camera becomes ready.
    LaunchedEffect(hdr, blocker == null) {
        val source = app.freeMeter()
        if (source != null) meter.start(source, hdr)
    }
    DisposableEffect(meter) {
        onDispose { meter.stop() }
    }

    Screen(title = "Live meter", onBack = { nav.pop() }) {
        Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Box(Modifier.padding(bottom = 2.dp)) {
                SegmentedPicker(label = "Targets", options = listOf("SDR", "HDR"), selected = if (hdr) 1 else 0) { hdr = it == 1 }
            }

            if (blocker != null) {
                TipRow(tone = TipTone.LIMIT, text = blocker)
                LinkButton("Set up the camera") { nav.push(Route.Camera) }
            }
            val error = meter.error
            if (error != null) {
                TipRow(tone = TipTone.LIMIT, text = error)
            }
            val a = meter.analysis
            if (a != null) {
                val bal = a.bal
                val name = a.name
                val target = a.tuv
                if (a.kind == LiveAnalysis.Kind.WHITE && bal != null) {
                    val onTarget = (a.de ?: 9.0) < 1
                    Eyebrow("Live · greyscale")
                    MeterFigure(a)
                    Row(Modifier.fillMaxWidth().heightIn(min = 110.dp), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                        WhiteTarget(modifier = Modifier.size(110.dp), uv = a.uv, d65 = a.d65uv, ok = onTarget)
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("White point", style = Type.bodyStrong)
                            Text("D65 target · dE ${fmt(a.de, 2)}", style = Type.caption.tabular(),
                                color = if (onTarget) Theme.green else Theme.textSecondary)
                        }
                    }
                    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        BalanceBar(label = "Red", value = bal.x - 1, colour = Theme.red)
                        BalanceBar(label = "Green", value = bal.y - 1, colour = Theme.green)
                        BalanceBar(label = "Blue", value = bal.z - 1, colour = Theme.blue)
                    }
                    val advice = a.advice
                    if (advice != null) {
                        TipRow(tone = if (onTarget) TipTone.OK else TipTone.TODO, text = advice)
                    }
                } else if (name != null && target != null) {
                    Eyebrow("Live · colour · ${name.capitalised()}")
                    MeterFigure(a)
                    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                        GamutChart(modifier = Modifier.widthIn(max = 320.dp).heightIn(max = 225.dp),
                            dots = listOf(GamutChart.Dot(id = name, uv = a.uv, target = target)), hdr = hdr)
                    }
                    Card {
                        Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                            LabelledFigure("Hue", "${signed(a.hue)}°")
                            LabelledFigure("Saturation", "${signed(a.sat)}%")
                        }
                    }
                } else {
                    MeterFigure(a)
                }
            } else if (blocker == null) {
                Row(Modifier.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    CircularProgressIndicator(Modifier.size(20.dp), color = Theme.textSecondary, strokeWidth = 2.dp)
                    Text("Reading…", style = Type.body, color = Theme.textSecondary)
                }
            }
            Text("Point the measuring box at a solid patch. Readings stay on this phone.", style = Type.small, color = Theme.textSecondary)
        }
    }
}

/** The light level, big enough to read from across the room, and its chromaticity. */
@Composable
private fun MeterFigure(a: LiveAnalysis) {
    Column(Modifier.fillMaxWidth().semantics(mergeDescendants = true) { }, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        FitText(text = fmt(a.Y, if (a.Y < 10) 2 else 1), style = Type.reading(76).copy(letterSpacing = (-1).sp), minScale = 0.5f)
        Text("cd/m²", style = Type.headline.copy(fontWeight = FontWeight.Normal))
        Text("x ${fmt(a.xy.x, 4)} · y ${fmt(a.xy.y, 4)}", style = Type.caption.tabular(), color = Theme.textSecondary)
    }
}

/** A labelled figure: "Hue" over "+2.4°". */
@Composable
private fun RowScope.LabelledFigure(label: String, value: String) {
    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(label, style = Type.caption, color = Theme.textSecondary)
        FitText(text = value, style = Type.reading(34).copy(letterSpacing = (-1).sp), minScale = 0.6f)
    }
}

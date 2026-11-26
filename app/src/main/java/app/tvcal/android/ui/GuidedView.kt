package app.tvcal.android.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowForward
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.CheckBox
import androidx.compose.material.icons.outlined.DarkMode
import androidx.compose.material.icons.outlined.FileDownload
import androidx.compose.material.icons.outlined.FormatListNumbered
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material.icons.outlined.PhoneAndroid
import androidx.compose.material.icons.outlined.PlayCircle
import androidx.compose.material.icons.outlined.SmartDisplay
import androidx.compose.material.icons.outlined.Usb
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.max
import androidx.compose.ui.unit.sp
import app.tvcal.android.Chime
import app.tvcal.android.measure.GuidedController
import app.tvcal.android.measure.QuickWhich
import app.tvcal.android.measure.SweepRunner
import app.tvcal.android.profiles.onYouTube
import app.tvcal.android.storage.Brand
import app.tvcal.android.storage.GamutCheck
import app.tvcal.android.storage.GuideStep
import app.tvcal.android.storage.Multipoint
import app.tvcal.kit.Analysis
import app.tvcal.kit.GreyResult
import app.tvcal.kit.Measurements
import app.tvcal.kit.Patterns
import app.tvcal.kit.Report
import app.tvcal.kit.SignalMode
import kotlinx.coroutines.launch
import java.util.Date
import kotlin.math.abs

// The guided calibration, one step per screen (the iPhone app's 07 Set up, 08 Before / Check / After,
// 10 Check and fine-tune, and the seven-step bar).

@Composable
fun GuidedView(guided: GuidedController) {
    var showingCamera by rememberSaveable { mutableStateOf(false) }
    // Bumped when the camera setup closes during a live step, so the step starts reading again.
    var restarts by remember { mutableIntStateOf(0) }
    val step = guided.progress.step

    // The hands-on steps (bright end, dark end, colours, fine-tune) show a one-line context;
    // the others show the screen, the format and the seven-step bar.
    val compactContext = step == GuideStep.BRIGHT || step == GuideStep.DARK || step == GuideStep.COLOURS || step == GuideStep.FINE

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        GuidedContextHeader(guided, compact = compactContext)
        val message = guided.message
        if (message != null) {
            TipRow(tone = TipTone.LIMIT, text = message)
            if (!guided.tv.isDemo && guided.app.cameraBlocker != null) {
                SecondaryButton("Set up the camera") { showingCamera = true }
            }
        }
        key(guided.mode, step, restarts) {
            when (step) {
                GuideStep.SETUP -> SetupStep(guided = guided, openCamera = { showingCamera = true })
                GuideStep.BEFORE -> QuickStep(guided = guided, which = QuickWhich.BEFORE)
                GuideStep.BRIGHT -> WhiteBalanceStep(guided = guided, kind = WBKind.GAIN, pid = guided.plan.gain)
                GuideStep.DARK -> WhiteBalanceStep(guided = guided, kind = WBKind.OFFSET, pid = guided.plan.offset)
                GuideStep.CHECK -> CheckStep(guided = guided)
                GuideStep.COLOURS -> ColoursStep(guided = guided)
                GuideStep.AFTER -> QuickStep(guided = guided, which = QuickWhich.AFTER)
                GuideStep.FINE -> FineStep(guided = guided)
            }
        }
    }

    // A sheet over the step, so the step (and its place in the calibration) stays as it is underneath.
    if (showingCamera) {
        CameraSetupSheet(onDismiss = {
            showingCamera = false
            // Back from the camera setup: forget the "start the camera" message once it no longer applies, and
            // let a live step begin reading.
            if (guided.app.cameraBlocker == null) {
                guided.message = null
                if (compactContext) restarts += 1
            }
        })
    }
}

/** Camera setup opened from a calibration step. */
@Composable
fun CameraSetupSheet(onDismiss: () -> Unit) {
    Sheet(onDismiss = onDismiss, title = "Set up the camera") {
        CameraSetupView(onDone = onDismiss)
    }
}

/**
 * One step of the guided calibration as its own screen, shown from the screen home (TVHomeView) in place
 * of its content; `onBack` returns to it. The step's main action is pinned at the bottom (`PinnedAction` in
 * the step, `PinnedActionHost` here); while a video is being measured, Cancel takes its place.
 */
@Composable
fun GuidedScreen(guided: GuidedController, onBack: () -> Unit) {
    val step = guided.progress.step
    val running = guided.runner.running
    val title = if (step == GuideStep.CHECK && guided.checkReport != null && !running) "Check and fine-tune" else step.label

    // Measuring takes minutes with nobody touching the phone (and the demo has no camera to keep it awake).
    val view = LocalView.current
    DisposableEffect(guided, view) {
        val was = view.keepScreenOn
        view.keepScreenOn = true
        onDispose {
            guided.stopLive()
            view.keepScreenOn = was
        }
    }

    Screen(title = title, onBack = onBack) {
        // With Cancel underneath, the bottom of the screen is taken care of there.
        PinnedActionHost(Modifier.weight(1f).then(if (running) Modifier.consumeWindowInsets(WindowInsets.navigationBars) else Modifier)) {
            val pinned = LocalPinnedAction.current?.title != null
            val scroll = rememberScrollState()
            // Each step starts at its top.
            LaunchedEffect(guided.mode, step) { scroll.scrollTo(0) }
            Column(
                Modifier.fillMaxSize().verticalScroll(scroll)
                    .then(if (pinned) Modifier else Modifier.navigationBarsPadding())
                    .padding(horizontal = 20.dp, vertical = 12.dp),
            ) {
                GuidedView(guided)
            }
        }
        if (running) {
            Box(Modifier.fillMaxWidth().background(Theme.background.copy(alpha = 0.96f)).navigationBarsPadding()
                .padding(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 10.dp)) {
                SecondaryButton("Cancel") { guided.runner.cancel() }
            }
        }
    }
}

/**
 * "Living room OLED" and the format badge, then the seven-step bar; or, compact,
 * "Living room OLED · Step 3 of 7" and the badge.
 */
@Composable
private fun GuidedContextHeader(guided: GuidedController, compact: Boolean) {
    var navigating by rememberSaveable { mutableStateOf(false) }

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            if (compact) {
                // The hands-on steps keep the bar out of the way: "Step 3 of 7" opens the step list.
                Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                    Row(
                        Modifier.defaultMinSize(minHeight = 32.dp).clip(CircleShape).background(Theme.card)
                            .border(1.dp, Theme.hairline, CircleShape)
                            .clickable(onClickLabel = "show all the steps, to go back or ahead", role = Role.Button) { navigating = true }
                            .padding(horizontal = 10.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("${guided.tv.name} · ${stepPosition(guided.progress.step)}", style = Type.captionStrong,
                            color = Theme.tealBright, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false))
                        Icon(Icons.Outlined.FormatListNumbered, contentDescription = null, tint = Theme.tealBright,
                            modifier = Modifier.size(14.dp))
                    }
                }
            } else {
                Text(guided.tv.name, style = Type.caption, color = Theme.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f))
            }
            ModeBadge(guided.mode)
        }
        if (!compact) {
            StepBar(guided)
        }
    }

    if (navigating) {
        StepNavigatorSheet(guided = guided, screenName = guided.tv.name, mode = guided.mode, open = {}, onDismiss = { navigating = false })
    }
}

/** The step shown as current: fine-tuning belongs to the Check step. */
private fun shownStep(step: GuideStep): GuideStep = if (step == GuideStep.FINE) GuideStep.CHECK else step

/** "Step 3 of 7". */
internal fun stepPosition(step: GuideStep): String {
    val i = GuideStep.stepper.indexOf(shownStep(step)).coerceAtLeast(0) + 1
    return "Step $i of ${GuideStep.stepper.size}"
}

/**
 * The seven steps as buttons: done in teal with a tick, the current one in yellow with its number, the rest
 * outlined. Under them, the current step's name and "Step 3 of 7 · tap a step to jump". Tapping goes there.
 */
@Composable
fun StepBar(guided: GuidedController) {
    val current = shownStep(guided.progress.step)
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.Top) {
            GuideStep.stepper.forEachIndexed { i, step ->
                val now = step == current
                val done = !now && step in guided.progress.done
                val shape = RoundedCornerShape(8.dp)
                Box(
                    Modifier.weight(1f).defaultMinSize(minHeight = 30.dp).clip(shape)
                        .background(if (now) Theme.accent else if (done) Theme.tealBright else Theme.card)
                        .border(1.dp, if (now || done) Color.Transparent else Theme.hairline, shape)
                        .clickable(role = Role.Button) { guided.go(step) }
                        .semantics { contentDescription = "${step.label}, step ${i + 1}${if (now) ", current" else if (done) ", done" else ""}" },
                    contentAlignment = Alignment.Center,
                ) {
                    if (done) {
                        Icon(Icons.Outlined.Check, contentDescription = null, tint = Theme.background, modifier = Modifier.size(15.dp))
                    } else {
                        Text("${i + 1}", style = Type.captionStrong, color = if (now) Theme.background else Theme.textSecondary,
                            modifier = Modifier.clearAndSetSemantics { })
                    }
                }
            }
        }
        Row {
            Text(current.label, style = Type.caption, color = Theme.accent, modifier = Modifier.alignByBaseline())
            Spacer(Modifier.weight(1f).defaultMinSize(minWidth = 8.dp))
            Text(stepPosition(guided.progress.step) + " · tap a step to jump", style = Type.small, color = Theme.textSecondary,
                modifier = Modifier.alignByBaseline())
        }
    }
}

// 1. Set up

/** Getting ready, one idea per page: the format, the videos, the TV's settings, the room, the phone, the camera. */
@Composable
fun SetupStep(guided: GuidedController, openCamera: () -> Unit) {
    val mode = guided.mode
    val brand = guided.tv.brand
    val brandName = if (brand == Brand.OTHER) "TV" else brand.label
    val isDemo = guided.tv.isDemo
    val open by rememberUpdatedState(openCamera)

    val pages = remember(mode, brand, isDemo) {
        val formatText = when (mode) {
            SignalMode.SDR -> "Start with everyday TV. Each format keeps its own settings on the TV."
            SignalMode.HDR10 -> "The TV has separate settings for HDR, so it’s calibrated after SDR."
            SignalMode.HDR10P, SignalMode.DV -> "Advanced: do SDR and HDR10 first. ${mode.label} has its own settings on the TV."
        }
        val list = ArrayList<WalkPage>()
        list += WalkPage(symbol = Icons.Outlined.Layers, tint = mode.tint, title = "Calibrating ${mode.label}", text = formatText,
            art = { FormatOrderArt(current = mode) })
        list += WalkPage(symbol = if (mode.onYouTube) Icons.Outlined.PlayCircle else Icons.Outlined.Usb, tint = mode.tint,
            title = if (mode.onYouTube) "The ${mode.label} videos are on YouTube" else "Download the ${mode.label} patterns",
            art = { GuidedSourceHero(mode) },
            extra = {
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    GuidedNoticeCard(
                        title = if (mode.onYouTube) "Only play videos whose title starts with ‘${mode.packPrefix}’"
                        else "Only play files whose name starts with ‘${mode.packPrefix}’",
                        titleColour = Theme.accent,
                        text = (if (mode == SignalMode.SDR) "The TV should show no HDR badge. " else "The TV should show its ${mode.badge} badge. ") +
                            "You start each video with the TV's remote.",
                    )
                    PatternLinkButton(mode)
                }
            })
        list += WalkPage(tint = Theme.accent, title = if (isDemo) "On a real TV: picture settings" else "Set up the $brandName",
            text = "On the TV, open Picture and match these.",
            extra = {
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    GuidedSettingsList(items = brand.setup(mode))
                    Text("Menu names may vary a little by $brandName model.", style = Type.caption, color = Theme.textSecondary)
                }
            })
        list += WalkPage(symbol = Icons.Outlined.DarkMode, title = "Dim the room", art = { DarkRoomArt() },
            extra = {
                Text("Lights off, curtains closed, and the TV on for 20–30 minutes first: screens shift as they warm up.",
                    style = Type.body.copy(lineHeight = 23.5.sp), color = Theme.textSecondary)
            })
        list += WalkPage(symbol = Icons.Outlined.PhoneAndroid, title = "Place the phone",
            text = "Keep the yellow box inside the grey patch, and don’t move the phone once you start.",
            art = { PlacementArt() },
            lead = "A hand's length (15–30 cm) from the TV, facing its middle, not touching the screen.")
        if (!isDemo) {
            list += WalkPage(title = "Get the camera ready",
                extra = {
                    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        CameraStatusRow(onClick = { open() })
                        Text("Next, the app measures the TV as it is, for your before and after. About two minutes.",
                            style = Type.caption, color = Theme.textSecondary)
                    }
                })
        }
        list
    }

    // Another format starts again from the first page.
    key(mode) {
        Walkthrough(pages = pages, finishTitle = "Start: measure the TV as it is", section = "Getting ready",
            onFinish = { guided.go(GuideStep.BEFORE, markDone = GuideStep.SETUP) })
    }
}

/** The big "where the videos come from" instruction on the teal panel. */
@Composable
private fun GuidedSourceHero(mode: SignalMode) {
    Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically)) {
        Icon(if (mode.onYouTube) Icons.Outlined.PlayCircle else Icons.Outlined.Usb, contentDescription = null, tint = Theme.tealBright,
            modifier = Modifier.size(40.dp))
        // Shrinks a little before it would run out of the panel.
        BasicText(
            text = if (mode.onYouTube) "Play the videos in your TV’s YouTube app, or cast from your phone."
            else "Copy the ${mode.packFolder} folder to a USB stick and play the files with the TV’s media player.",
            style = Type.section.copy(fontSize = 20.sp, lineHeight = 26.sp),
            autoSize = TextAutoSize.StepBased(minFontSize = 16.sp, maxFontSize = 20.sp, stepSize = 0.5.sp),
        )
    }
}

/** A card with a coloured title and a line of secondary text. */
@Composable
private fun GuidedNoticeCard(title: String, titleColour: Color, text: String, big: Boolean = false) {
    Card(spacing = 12.dp) {
        Text(title, style = if (big) Type.section else Type.bodyStrong, color = titleColour)
        Text(text, style = if (big) Type.body else Type.caption, color = Theme.textSecondary)
    }
}

/** One TV setting: "Picture mode" over "Filmmaker Mode". */
private class GuidedSettingRow(val label: String?, val value: String)

/** The TV settings to make, ticked: each "Name: value" from the brand's list as a label over its value. */
@Composable
private fun GuidedSettingsList(items: List<String>) {
    val rows = remember(items) {
        val rows = ArrayList<GuidedSettingRow>()
        for (item in items) {
            // "Gamma: BT.1886, Colour Temperature: Warm 50" holds two settings.
            val parts = if (item.split(": ").size > 2) item.split(", ") else listOf(item)
            for (part in parts) {
                val at = part.indexOf(": ")
                rows += if (at >= 0) GuidedSettingRow(part.substring(0, at), part.substring(at + 2)) else GuidedSettingRow(null, part)
            }
        }
        rows
    }
    Card(spacing = 0.dp) {
        for (row in rows) {
            Row(Modifier.fillMaxWidth().padding(vertical = 10.dp).semantics(mergeDescendants = true) {},
                horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.Top) {
                Icon(Icons.Outlined.CheckBox, contentDescription = null, tint = Theme.tealBright,
                    modifier = Modifier.padding(top = if (row.label == null) 0.dp else 8.dp).size(20.dp))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    if (row.label != null) {
                        Text(row.label, style = Type.small, color = Theme.textSecondary)
                    }
                    Text(row.value, style = if (row.label == null) Type.body else Type.bodyStrong)
                }
            }
        }
    }
}

/** A secondary (teal-outlined) button with an icon before its title. */
@Composable
private fun GuidedOutlineButton(icon: ImageVector, title: String, onClick: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    Row(
        Modifier.fillMaxWidth().defaultMinSize(minHeight = 52.dp).clip(CircleShape)
            .background(if (pressed) Theme.card else Color.Transparent)
            .border(BorderStroke(1.dp, Theme.tealBright), CircleShape)
            .clickable(interactionSource = source, indication = null, role = Role.Button, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally), verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
        Text(title, style = Type.body, color = Color.White, textAlign = TextAlign.Center, modifier = Modifier.weight(1f, fill = false))
    }
}

/** Opens this format's YouTube playlist, or its pattern download. Draws nothing when there's no link for it. */
@Composable
fun PatternLinkButton(mode: SignalMode) {
    val links = LocalApp.current.links.links
    val context = LocalContext.current
    if (mode.onYouTube) {
        val url = links.playlist(mode) ?: return
        GuidedOutlineButton(Icons.Outlined.SmartDisplay, "Open the ${mode.label} playlist") { openUrl(context, url) }
    } else {
        val url = links.download(mode) ?: return
        GuidedOutlineButton(Icons.Outlined.FileDownload, "Download the ${mode.label} patterns") { openUrl(context, url) }
    }
}

/** Where this mode's pattern videos come from: YouTube (SDR, HDR10) or a download (HDR10+, Dolby Vision). */
@Composable
fun PatternSourceCard(mode: SignalMode) {
    Card(spacing = 12.dp) {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            ModeBadge(mode)
            Text(if (mode.onYouTube) "Patterns on YouTube" else "Pattern files to download", style = Type.headline)
        }
        Text(
            if (mode.onYouTube) "Play the ${mode.label} patterns from the TV Calibrator playlist on YouTube, in the TV’s YouTube app or " +
                "cast from your phone, at the highest quality."
            else "Copy the ${mode.packFolder} folder to a USB stick and play the files with the TV’s media player.",
            style = Type.caption, color = Theme.textSecondary,
        )
        PatternLinkButton(mode)
    }
}

// Measuring a quick-check video (Before, Check, After)

/** Ready to measure: the headline, the video to play and how. Pins "Measure (about two minutes)". */
@Composable
private fun GuidedQuickReady(title: String, file: String, mode: SignalMode, measure: () -> Unit) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(title, style = Type.stepTitle)
        PlayFileCard(file = file, mode = mode, fromStart = true)
        OrderStrip(steps = listOf("Tap Measure", "Start the video on the TV"))
        Text(if (mode.onYouTube) "Keep the phone still. Ads are fine: the app waits for the pattern." else "Keep the phone still.",
            style = Type.caption, color = Theme.textSecondary)
    }
    PinnedAction("Measure (about two minutes)", action = measure)
}

/**
 * The measurement failed, most often because a video for another format (or another video) played.
 * Pins "I'll replay the SDR video", which goes back to the ready state.
 */
@Composable
private fun GuidedWrongVideo(file: String, mode: SignalMode, why: String, replay: () -> Unit) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Is the ${mode.label} video playing?", style = Type.stepTitle)
        Card(spacing = 12.dp) {
            Row(
                Modifier.fillMaxWidth().clearAndSetSemantics { contentDescription = "${mode.label} expected. Nothing was saved." },
                horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically,
            ) {
                ModeBadge(mode)
                Icon(Icons.AutoMirrored.Outlined.ArrowForward, contentDescription = null, tint = Theme.textSecondary,
                    modifier = Modifier.size(18.dp))
                Text("?", style = Type.badge, color = Theme.limit,
                    modifier = Modifier.background(Theme.limit.copy(alpha = 0.13f), RoundedCornerShape(8.dp))
                        .padding(horizontal = 10.dp, vertical = 5.dp))
                Spacer(Modifier.weight(1f))
                Text("Nothing was saved", style = Type.small, color = Theme.textSecondary)
            }
            Text("Replay the ${mode.label} video from the start, then measure again.", style = Type.bodyStrong)
            Text(why, style = Type.caption, color = Theme.textSecondary)
        }
        PlayFileCard(file = file, mode = mode, fromStart = true)
    }
    PinnedAction("I’ll replay the ${mode.label} video", action = replay)
}

/**
 * Why the last measurement failed, for the step that is on screen. A failure left over from another step's
 * measurement doesn't belong here: it is forgotten when the step appears.
 */
@Composable
private fun stepFailure(guided: GuidedController): String? {
    var stale by remember { mutableStateOf(guided.runner.phase is SweepRunner.Phase.Failed) }
    LaunchedEffect(Unit) {
        if (stale) {
            guided.runner.reset()
            stale = false
        }
    }
    return if (stale) null else (guided.runner.phase as? SweepRunner.Phase.Failed)?.why
}

// 2 + 7. Before / after

@Composable
fun QuickStep(guided: GuidedController, which: QuickWhich) {
    var remeasure by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val failure = stepFailure(guided)

    // The step's own result stays on screen when coming back to it (until a new session starts).
    val session = guided.lastSession
    val now: Measurements? = if (which == QuickWhich.BEFORE) session?.before else session?.after
    val before: Measurements? = if (which == QuickWhich.BEFORE) null else session?.before

    fun measure() {
        remeasure = true
        scope.launch {
            guided.measureQuick(which)
            val phase = guided.runner.phase
            // Back to the results when it worked (or was cancelled); a failure stays on screen.
            if (phase == SweepRunner.Phase.Done || phase == SweepRunner.Phase.Cancelled) remeasure = false
            // The final results arrive with the success chime.
            if (which == QuickWhich.AFTER && phase == SweepRunner.Phase.Done) Chime.play()
        }
    }

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (guided.runner.running) {
            MeasuringCard(runner = guided.runner, file = guided.quickFile, mode = guided.mode)
        } else if (failure != null) {
            GuidedWrongVideo(file = guided.quickFile, mode = guided.mode, why = failure) { guided.runner.reset() }
        } else if (now != null && !remeasure) {
            QuickResults(guided = guided, which = which, now = now, before = before) { remeasure = true }
        } else {
            GuidedQuickReady(title = if (which == QuickWhich.BEFORE) "Measure your starting point" else "One final check",
                file = guided.quickFile, mode = guided.mode) { measure() }
        }
    }
}

@Composable
private fun QuickResults(guided: GuidedController, which: QuickWhich, now: Measurements, before: Measurements?, measureAgain: () -> Unit) {
    val hdr = guided.hdr
    val report = remember(now, hdr) { Analysis.analyse(now, hdr) }
    val beforeReport = remember(before, hdr) { before?.let { Analysis.analyse(it, hdr) } }
    val isDemo = guided.tv.isDemo

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (which == QuickWhich.BEFORE) {
            Text("Your starting point", style = Type.stepTitle)
            val note = if (isDemo) null else GamutCheck.note(report, guided.mode, guided.tv.brand)
            if (note != null) {
                TipRow(tone = TipTone.LIMIT, text = note)
            }
            ReportSummary(report = report, hdr = hdr, before = null, margin = if (isDemo) null else guided.tv.panel)
        } else {
            ResultsView(report = report, before = beforeReport, hdr = hdr, mode = guided.mode, tvName = guided.tv.name,
                date = stampDate(guided.lastSession?.finished) ?: Date(), margin = if (isDemo) null else guided.tv.panel)
            val limits = guided.progress.limits.filter { it in Patterns.colourIDs }
                .map { it.lowercase().replaceFirstChar { c -> c.uppercase() } }
            if (limits.isNotEmpty()) {
                TipRow(tone = TipTone.LIMIT,
                    text = "${limits.joinToString(", ")}: as close as this TV gets (its controls were at their limit).")
            }
        }
        LinkButton("Measure again", Modifier.align(Alignment.CenterHorizontally), onClick = measureAgain)
    }
    PinnedAction(if (which == QuickWhich.BEFORE) "Next: fix the white balance" else "Start a new session") {
        if (which == QuickWhich.BEFORE) guided.go(GuideStep.BRIGHT, markDone = GuideStep.BEFORE) else guided.newSession()
    }
}

// 5. Check the greyscale

private fun greyOnTarget(g: GreyResult): Boolean = abs(g.redVsGreen) <= 0.015 && abs(g.blueVsGreen) <= 0.015

/** The headline from the average grey dE. */
private fun checkVerdict(average: Double): String {
    if (!average.isFinite()) return "Here are your greys"
    if (average < 1) return "On target"
    if (average < 2) return "A very good result"
    if (average < 3) return "A good result"
    return "Some greys need another pass"
}

private fun checkTip(off: List<GreyResult>, count: Int): String {
    if (off.isEmpty()) return "Every grey is on target."
    val ends = ArrayList<String>()
    if (off.any { it.level <= 0.4 }) ends += "dark end"
    if (off.any { it.level > 0.4 && it.level < 0.55 }) ends += "middle greys"
    if (off.any { it.level >= 0.55 }) ends += "bright end"
    val which = ends.joinToString(" and the ")
    if (off.size * 2 <= count) return "Most greys are on target. The $which could be a little closer."
    return "The $which could be closer: redo it below, or fine-tune."
}

/** "-1.1" -> "−1.1" (a real minus sign). */
private fun typographicMinus(s: String): String = s.replace("-", "−")

@Composable
fun CheckStep(guided: GuidedController) {
    val scope = rememberCoroutineScope()
    val failure = stepFailure(guided)

    // Fine-tuning needs a TV with 10- or 20-point white balance.
    val canFineTune = !(guided.tv.multipointKnown && guided.tv.multipoint == Multipoint.NONE)
    val fineTuneTitle = if (guided.tv.multipoint != Multipoint.NONE && !guided.finderReady && !guided.finderSkipped) "Find my TV’s points"
    else "Fine-tune a grey (optional)"

    fun measure() {
        scope.launch { guided.measureQuick(QuickWhich.CHECK) }
    }

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        val report = guided.checkReport
        if (guided.runner.running) {
            MeasuringCard(runner = guided.runner, file = guided.quickFile, mode = guided.mode)
        } else if (failure != null) {
            GuidedWrongVideo(file = guided.quickFile, mode = guided.mode, why = failure) { guided.runner.reset() }
        } else if (report != null) {
            CheckSummary(guided = guided, report = report, canFineTune = canFineTune, fineTuneTitle = fineTuneTitle) { measure() }
        } else {
            GuidedQuickReady(title = "Check the greys", file = guided.quickFile, mode = guided.mode) { measure() }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                if (canFineTune) {
                    LinkButton(fineTuneTitle, style = Type.caption) { guided.go(GuideStep.FINE) }
                }
                Spacer(Modifier.weight(1f).defaultMinSize(minWidth = 8.dp))
                LinkButton("Next: colours", style = Type.caption) { guided.go(GuideStep.COLOURS, markDone = GuideStep.CHECK) }
            }
        }
    }
}

@Composable
private fun CheckSummary(guided: GuidedController, report: Report, canFineTune: Boolean, fineTuneTitle: String, measure: () -> Unit) {
    val hdr = guided.hdr
    val greys = report.greys.filter { hdr || it.level >= 0.099 }
    val off = greys.filter { !greyOnTarget(it) }
    val average = Analysis.greyAverage(report, hdr)

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(checkVerdict(average), style = Type.stepTitle, modifier = Modifier.weight(1f).alignByBaseline())
            Text("dE ${fmt(average, 1)}", style = Type.captionStrong.copy(fontFeatureSettings = "tnum"), color = ScoreTile.tint(average),
                modifier = Modifier.alignByBaseline())
        }
        Card {
            GreyBalanceChart(report = report, hdr = hdr)
        }
        TipRow(tone = if (off.isEmpty()) TipTone.OK else TipTone.TODO, text = checkTip(off, greys.size))
        CheckGreyTable(guided = guided, greys = greys)
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            LinkButton("Measure again", style = Type.caption, onClick = measure)
            Spacer(Modifier.weight(1f).defaultMinSize(minWidth = 8.dp))
            if (canFineTune) {
                LinkButton(fineTuneTitle, style = Type.caption) { guided.go(GuideStep.FINE) }
            }
        }
        ScoreInfo(margin = if (guided.tv.isDemo) null else guided.tv.panel)
    }
    PinnedAction("Continue to colours") { guided.go(GuideStep.COLOURS, markDone = GuideStep.CHECK) }
}

/** Grey by grey: how far red and blue are from green, the dE, and what to redo where one is off. */
@Composable
private fun CheckGreyTable(guided: GuidedController, greys: List<GreyResult>) {
    val style = Type.caption.copy(fontFeatureSettings = "tnum")
    val names = greys.map { shortName(it.name) }
    val reds = greys.map { typographicMinus(signed(it.redVsGreen * 100)) }
    val blues = greys.map { typographicMinus(signed(it.blueVsGreen * 100)) }
    val des = greys.map { fmt(it.de, 1) }

    // Columns as wide as their widest cell (and no narrower than the design's), like a grid.
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val widths = remember(names, reds, blues, des, density, measurer) {
        fun column(least: Dp, cells: List<String>): Dp {
            val widest = cells.maxOfOrNull { measurer.measure(it, style, softWrap = false, maxLines = 1).size.width } ?: 0
            return max(least, with(density) { widest.toDp() } + 1.dp)
        }
        listOf(column(43.dp, names), column(48.dp, reds), column(48.dp, blues), column(40.dp, des))
    }
    val heading = Type.tiny.copy(color = Theme.textSecondary)

    Card(spacing = 0.dp) {
        Row(Modifier.fillMaxWidth().padding(bottom = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Grey", style = heading, modifier = Modifier.width(widths[0]))
            Text("Red", style = heading, modifier = Modifier.width(widths[1]))
            Text("Blue", style = heading, modifier = Modifier.width(widths[2]))
            Text("dE", style = heading, modifier = Modifier.width(widths[3]))
        }
        greys.forEachIndexed { i, g ->
            Row(Modifier.fillMaxWidth().defaultMinSize(minHeight = 42.dp), horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Text(names[i], style = style, maxLines = 1, softWrap = false, modifier = Modifier.width(widths[0]))
                Text(reds[i], style = style, maxLines = 1, softWrap = false, modifier = Modifier.width(widths[1]))
                Text(blues[i], style = style, maxLines = 1, softWrap = false, modifier = Modifier.width(widths[2]))
                Text(des[i], style = style, maxLines = 1, softWrap = false, modifier = Modifier.width(widths[3]))
                Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                    if (greyOnTarget(g)) {
                        Text("✓", style = Type.tiny, color = Theme.tealBright,
                            modifier = Modifier.clearAndSetSemantics { contentDescription = "On target" })
                    } else {
                        val target = if (g.level >= 0.55) GuideStep.BRIGHT else if (g.level <= 0.4) GuideStep.DARK else GuideStep.FINE
                        LinkButton(
                            when (target) {
                                GuideStep.BRIGHT -> "Redo bright end"
                                GuideStep.DARK -> "Redo dark end"
                                else -> "Fine-tune"
                            },
                            style = Type.tiny,
                        ) { guided.go(target) }
                    }
                }
            }
        }
    }
}

/** "50% GREY" -> "50%", "PQ 50% GREY (92 nits)" -> "50% (92 nits)". */
fun shortName(name: String): String =
    name.replace("PQ ", "").replace(" GREY", "").replace("100% WHITE", "100%").replace("100 nit WHITE", "100 nits")

package app.tvcal.android.ui

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowForward
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.FileDownload
import androidx.compose.material.icons.outlined.MoreHoriz
import androidx.compose.material.icons.outlined.RadioButtonChecked
import androidx.compose.material.icons.outlined.RadioButtonUnchecked
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.Tv
import androidx.compose.material.icons.outlined.Usb
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.tvcal.android.measure.GuidedController
import app.tvcal.android.storage.GuideStep
import app.tvcal.android.storage.GuidedSession
import app.tvcal.android.storage.TVRecord
import app.tvcal.kit.Analysis
import app.tvcal.kit.Report
import app.tvcal.kit.SignalMode
import java.util.Date
import kotlin.math.max
import kotlin.math.min

/** The fill of this screen's menu and dialog: a dark teal, a step above the background (as on the home screen). */
private val popupSurface = Color(0xFF0B2B30)

/**
 * The screen home (the iPhone app's 06 Screen home · new / progress / calibrated / menu / advanced / step
 * navigator): the formats to calibrate and how far each has got. The guided steps are their own screen
 * (`GuidedScreen`), shown in place of this one by the pinned main action.
 */
@Composable
fun TVHomeView(tvID: String) {
    val app = LocalApp.current
    val nav = LocalNav.current
    val context = LocalContext.current

    val tv = app.tv(tvID)
    if (tv == null) {
        Screen(title = "", onBack = { nav.pop() }) {
            Text("This screen was removed.", style = Type.body, color = Theme.textSecondary,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp))
        }
        return
    }

    // The format last chosen for this screen is kept between launches.
    val prefs = remember(context) { context.getSharedPreferences("tvcal", Context.MODE_PRIVATE) }
    var mode by remember(tvID) {
        mutableStateOf(SignalMode.fromRaw(prefs.getString("mode-$tvID", null) ?: "") ?: SignalMode.SDR)
    }
    val guided = remember(tvID) { GuidedController(app, tv, mode) }

    var editing by rememberSaveable { mutableStateOf(false) }
    var askAdvanced by remember { mutableStateOf<SignalMode?>(null) }
    var deleting by rememberSaveable { mutableStateOf(false) }
    var showingSteps by rememberSaveable { mutableStateOf(false) }
    var navigating by rememberSaveable { mutableStateOf(false) }
    var menuOpen by remember { mutableStateOf(false) }

    fun select(m: SignalMode) {
        if (m == mode) return
        mode = m
        prefs.edit().putString("mode-$tvID", m.raw).apply()
        guided.reload(tv, m)
    }

    fun choose(m: SignalMode) {
        if (!m.isAdvanced || prefs.getBoolean("advanced-ok-$tvID", false)) select(m) else askAdvanced = m
    }

    // The screen's own settings changed (Screen settings, or a menu question answered inside a step).
    LaunchedEffect(tv) {
        if (guided.tv != tv) guided.reload(tv, mode)
    }
    // Leaving this screen for the home screen: nothing should keep measuring behind the user's back.
    DisposableEffect(guided) {
        onDispose {
            guided.runner.cancel()
            guided.stopLive()
        }
    }

    val total = GuideStep.stepper.size
    val done = guided.progress.done.size
    val calibrated = done >= total - 1
    val sessions = guided.state.sessions
    val latest = remember(sessions, mode) { latestReport(sessions, mode.isHDR) }
    val mainTitle = if (done == 0) "Start with ${mode.label}" else if (calibrated) "View ${mode.label} results" else "Continue ${mode.label}"

    if (showingSteps) {
        GuidedScreen(guided = guided, onBack = { showingSteps = false })
    } else {
        Screen(
            title = tv.name,
            onBack = { nav.pop() },
            actions = {
                // The screen's menu: its settings, its history, delete.
                Box {
                    IconButton44(Icons.Outlined.MoreHoriz, "Screen options") { menuOpen = true }
                    DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }, containerColor = popupSurface) {
                        DropdownMenuItem(
                            text = { Text("Screen settings", style = Type.body) },
                            leadingIcon = { Icon(Icons.Outlined.Edit, contentDescription = null, tint = Theme.tealBright) },
                            onClick = {
                                menuOpen = false
                                editing = true
                            },
                        )
                        DropdownMenuItem(
                            text = { Text("Export history", style = Type.body) },
                            leadingIcon = { Icon(Icons.Outlined.Share, contentDescription = null, tint = Theme.tealBright) },
                            onClick = {
                                menuOpen = false
                                app.store.export(tv, app.profiles.profile)?.let { shareFile(context, it, "application/json") }
                            },
                        )
                        HorizontalDivider(color = Theme.hairline)
                        DropdownMenuItem(
                            text = { Text("Delete this screen", style = Type.body, color = Theme.red) },
                            leadingIcon = { Icon(Icons.Outlined.Delete, contentDescription = null, tint = Theme.red) },
                            onClick = {
                                menuOpen = false
                                deleting = true
                            },
                        )
                    }
                }
            },
        ) {
            Column(
                Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                // The report first, then the formats.
                if (latest != null) {
                    ScreenReportCard(report = latest.report, before = latest.before, hdr = mode.isHDR, mode = mode, date = latest.date,
                        finished = latest.finished, margin = if (tv.isDemo) null else app.profiles.marginDE(tv.panel)) {
                        guided.go(if (latest.finished) GuideStep.AFTER else GuideStep.BEFORE)
                        showingSteps = true
                    }
                } else {
                    // Nothing measured yet: the picture of what's about to happen.
                    WalkArtPanel(height = 150.dp) { PlacementArt() }
                }
                ModeSelector(tv = tv, mode = mode, choose = { choose(it) })
                if (done > 0 && !calibrated) {
                    // The bar opens "Jump to a step" (the step navigator).
                    Box(Modifier.padding(top = 4.dp)) {
                        Box(Modifier.clearAndSetSemantics { }) { StepBar(guided) }
                        Box(Modifier.matchParentSize()
                            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, role = Role.Button) {
                                navigating = true
                            }
                            .semantics { contentDescription = "Jump to a step" })
                    }
                }
                if (tv.isDemo) {
                    Row(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.Top) {
                        Icon(Icons.Outlined.AutoAwesome, contentDescription = null, tint = Theme.tealBright, modifier = Modifier.size(16.dp))
                        Text("Demo: simulated readings. The on-screen buttons stand in for the TV's remote.", style = Type.caption,
                            color = Theme.textSecondary, modifier = Modifier.weight(1f))
                    }
                }
            }
            BottomActionBar {
                PrimaryButton(mainTitle) { showingSteps = true }
            }
        }
    }

    if (editing) {
        TVSetupFlow(tv = tv, onDismiss = { editing = false })
    }
    askAdvanced?.let { m ->
        AdvancedFormatSheet(
            mode = m,
            confirm = {
                prefs.edit().putBoolean("advanced-ok-$tvID", true).apply()
                select(m)
            },
            onDismiss = { askAdvanced = null },
        )
    }
    if (navigating) {
        StepNavigatorSheet(guided = guided, screenName = tv.name, mode = mode, open = { showingSteps = true },
            onDismiss = { navigating = false })
    }
    if (deleting) {
        AlertDialog(
            onDismissRequest = { deleting = false },
            title = { Text("Delete ${tv.name}?", style = Type.headline) },
            text = {
                Text("Its measurements and calibration progress are removed from this phone.", style = Type.body,
                    color = Theme.textSecondary)
            },
            confirmButton = {
                TextButton(onClick = {
                    deleting = false
                    guided.runner.cancel()
                    guided.stopLive()
                    app.delete(tv)
                    nav.pop()
                }) { Text("Delete the screen and its history", style = Type.bodyStrong, color = Theme.red) }
            },
            dismissButton = {
                TextButton(onClick = { deleting = false }) { Text("Cancel", style = Type.bodyStrong, color = Theme.tealBright) }
            },
            containerColor = popupSurface,
        )
    }
}

/** The latest results for a format: the report, where it started, when, and whether it's a finished calibration. */
private class LatestReport(val report: Report, val before: Report?, val date: Date?, val finished: Boolean)

/**
 * The latest finished calibration (its After check, with where it started), or else the latest
 * starting point.
 */
private fun latestReport(sessions: List<GuidedSession>, hdr: Boolean): LatestReport? {
    val finished = sessions.lastOrNull { it.after != null }
    val after = finished?.after
    if (finished != null && after != null) {
        return LatestReport(Analysis.analyse(after, hdr), finished.before?.let { Analysis.analyse(it, hdr) },
            stampDate(finished.finished), true)
    }
    val started = sessions.lastOrNull { it.before != null }
    val before = started?.before
    if (started != null && before != null) {
        return LatestReport(Analysis.analyse(before, hdr), null, stampDate(started.started), false)
    }
    return null
}

/**
 * The latest results, first thing on the screen home: the report panel (scores on their gauges, the
 * white point, the colours), opening the full results.
 */
@Composable
private fun ScreenReportCard(report: Report, before: Report?, hdr: Boolean, mode: SignalMode, date: Date?, finished: Boolean,
                             margin: Double?, open: () -> Unit) {
    ReportPanel {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(if (finished) "CALIBRATED" else "STARTING POINT", style = Type.badge.copy(letterSpacing = 0.8.sp),
                color = if (finished) Theme.green else Theme.accent)
            ModeBadge(mode)
            Spacer(Modifier.weight(1f))
            if (date != null) {
                Text(dayText(date), style = Type.small, color = Theme.textSecondary)
            }
        }
        ReportHero(report = report, hdr = hdr, before = before, margin = margin)
        IconLinkButton(if (finished) "Full results" else "See the starting point", Icons.Outlined.ChevronRight,
            style = Type.captionStrong, iconAfter = true, iconSize = 14.dp, onClick = open)
    }
}

/**
 * Which format to calibrate: SDR then HDR10 (YouTube) as format cards, with HDR10+ and Dolby Vision
 * in the Advanced card.
 */
@Composable
fun ModeSelector(tv: TVRecord, mode: SignalMode, choose: (SignalMode) -> Unit) {
    val app = LocalApp.current
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        // Side by side and as tall as each other, also when one's line wraps on a narrow phone.
        Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            for (m in listOf(SignalMode.SDR, SignalMode.HDR10)) {
                // How far this format has got, read when the selector comes on screen.
                val done = remember(tv.id, m) { app.store.guideState(tv, m).progress.done.size }
                FormatCard(m = m, selected = m == mode, done = done, modifier = Modifier.weight(1f).fillMaxHeight()) { choose(m) }
            }
        }

        // HDR10+ and Dolby Vision: USB files, after SDR and HDR10.
        val shape = RoundedCornerShape(18.dp)
        Row(
            Modifier.fillMaxWidth().defaultMinSize(minHeight = 52.dp).clip(shape).background(Theme.card)
                .border(if (mode.isAdvanced) 1.5.dp else 1.dp, if (mode.isAdvanced) mode.tint.copy(alpha = 0.7f) else Theme.hairline, shape)
                .padding(horizontal = 14.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("Advanced", style = Type.captionStrong, maxLines = 1)
            FitText(text = "USB files", style = Type.small, modifier = Modifier.weight(1f), colour = Theme.textSecondary)
            for (m in listOf(SignalMode.HDR10P, SignalMode.DV)) {
                Box(
                    Modifier.defaultMinSize(minHeight = 44.dp).clickable(role = Role.Button) { choose(m) }.semantics { selected = m == mode },
                    contentAlignment = Alignment.Center,
                ) {
                    // The format badge; filled in the format's colour when it's the one being calibrated.
                    if (m == mode) {
                        Text(m.label, style = Type.badge, color = Theme.background, maxLines = 1,
                            modifier = Modifier.background(m.tint, RoundedCornerShape(8.dp)).padding(horizontal = 10.dp, vertical = 5.dp))
                    } else {
                        ModeBadge(m)
                    }
                }
            }
        }
    }
}

/** A format tile: its badge and a status mark, how far it has got, a short line, and its progress. */
@Composable
private fun FormatCard(m: SignalMode, selected: Boolean, done: Int, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val total = GuideStep.stepper.size
    val calibrated = done >= total - 1
    val progress = if (calibrated) 1.0 else min(done, total).toDouble() / max(total, 1)
    val shape = RoundedCornerShape(18.dp)
    Column(
        modifier.clip(shape).background(Theme.card)
            .border(if (selected) 1.5.dp else 1.dp, if (selected) m.tint.copy(alpha = 0.7f) else Theme.hairline, shape)
            .clickable(role = Role.Button, onClick = onClick).semantics { this.selected = selected }
            .padding(14.dp),
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                ModeBadge(m)
                Spacer(Modifier.weight(1f))
                Icon(
                    if (calibrated) Icons.Filled.CheckCircle else if (selected) Icons.Outlined.RadioButtonChecked
                    else Icons.Outlined.RadioButtonUnchecked,
                    contentDescription = null,
                    tint = if (calibrated) Theme.green else if (selected) m.tint else Theme.textSecondary,
                    modifier = Modifier.size(20.dp),
                )
            }
            FitText(text = if (done == 0) "Not started" else if (calibrated) "Calibrated" else "$done of $total steps",
                style = Type.bodyStrong, colour = if (calibrated) Theme.green else Color.White, minScale = 0.8f)
            Text(m.blurb, style = Type.small, color = Theme.textSecondary, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        ProgressTrack(value = progress, colour = if (calibrated) Theme.green else m.tint, modifier = Modifier.padding(top = 10.dp))
    }
}

/** Asked before an advanced format (HDR10+, Dolby Vision) the first time on this screen. */
@Composable
private fun AdvancedFormatSheet(mode: SignalMode, confirm: () -> Unit, onDismiss: () -> Unit) {
    Sheet(onDismiss = onDismiss, title = "Advanced formats") {
        Column(
            Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            ModeBadge(mode)
            Text("${mode.label} needs a USB drive", style = Type.stepTitle)
            WalkArtPanel(height = 120.dp) {
                Row(Modifier.clearAndSetSemantics { }, horizontalArrangement = Arrangement.spacedBy(18.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Outlined.FileDownload, contentDescription = null, tint = Theme.tealBright, modifier = Modifier.size(38.dp))
                    Icon(Icons.AutoMirrored.Outlined.ArrowForward, contentDescription = null, tint = Theme.textSecondary,
                        modifier = Modifier.size(16.dp))
                    Icon(Icons.Outlined.Usb, contentDescription = null, tint = Theme.tealBright, modifier = Modifier.size(38.dp))
                    Icon(Icons.AutoMirrored.Outlined.ArrowForward, contentDescription = null, tint = Theme.textSecondary,
                        modifier = Modifier.size(16.dp))
                    Icon(Icons.Outlined.Tv, contentDescription = null, tint = Theme.tealBright, modifier = Modifier.size(38.dp))
                }
            }
            Text("YouTube can't play ${mode.label}: download the pattern files, copy them to a USB drive and play them on the TV. " +
                "Do SDR and HDR10 first; this builds on those settings.",
                style = Type.body.copy(lineHeight = 23.5.sp), color = Theme.textSecondary)
        }
        BottomActionBar {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                PrimaryButton("Calibrate ${mode.label} anyway") {
                    confirm()
                    onDismiss()
                }
                SecondaryButton("Not now") { onDismiss() }
            }
        }
    }
}

/**
 * "Jump to a step": the seven steps with Done / Current / Upcoming; pick one and go there.
 * `open` is called after jumping, to open the step screen.
 */
@Composable
fun StepNavigatorSheet(guided: GuidedController, screenName: String, mode: SignalMode, open: () -> Unit, onDismiss: () -> Unit) {
    var picked by remember { mutableStateOf<GuideStep?>(null) }
    // The fine-tune step lives under Check in the bar.
    val currentStep = if (guided.progress.step == GuideStep.FINE) GuideStep.CHECK else guided.progress.step
    val target = picked ?: currentStep

    Sheet(onDismiss = onDismiss, title = "Jump to a step") {
        Column(
            Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(screenName, style = Type.body, modifier = Modifier.weight(1f))
                ModeBadge(mode)
            }
            Card(spacing = 0.dp) {
                GuideStep.stepper.forEachIndexed { i, step ->
                    val done = step in guided.progress.done
                    val isCurrent = step == currentStep
                    val isTarget = step == target
                    Row(
                        Modifier.fillMaxWidth().defaultMinSize(minHeight = 48.dp)
                            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, role = Role.Button) {
                                picked = step
                            }
                            .semantics { selected = isTarget },
                        horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(if (done && !isTarget) "✓" else "${i + 1}", style = Type.body.copy(fontSize = 16.sp),
                            color = if (isTarget) Theme.accent else if (done) Theme.tealBright else Theme.textSecondary,
                            modifier = Modifier.width(20.dp))
                        Text(step.label, style = if (isTarget) Type.bodyStrong else Type.body,
                            color = if (isTarget) Theme.accent else Color.White, modifier = Modifier.weight(1f))
                        Text(if (isCurrent) "Current" else if (done) "Done" else "Upcoming", style = Type.small, color = Theme.textSecondary)
                    }
                }
            }
        }
        BottomActionBar {
            PrimaryButton("Go to ${target.label.lowercase()}") {
                guided.go(target)
                open()
                onDismiss()
            }
        }
    }
}

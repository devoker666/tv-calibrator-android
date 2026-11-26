package app.tvcal.android.ui

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.CropFree
import androidx.compose.material.icons.outlined.DarkMode
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.PhotoCamera
import androidx.compose.material.icons.outlined.Slideshow
import androidx.compose.material.icons.outlined.Sync
import androidx.compose.material.icons.outlined.ToggleOn
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.Tv
import androidx.compose.material.icons.outlined.VideocamOff
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.tvcal.android.profiles.ProfileService
import app.tvcal.android.storage.GuideStep
import app.tvcal.android.storage.TVRecord
import app.tvcal.kit.Analysis
import app.tvcal.kit.SignalMode
import kotlinx.coroutines.delay

/**
 * The app: the home screen with whatever was opened from it on top (the last entry of the Navigator's
 * stack), and the opening screen over everything for a moment at launch.
 */
@Composable
fun RootView() {
    val nav = LocalNav.current
    var intro by rememberSaveable { mutableStateOf(true) }
    LaunchedEffect(Unit) {
        if (intro) {
            delay(1700)
            intro = false
        }
    }

    val route = nav.stack.lastOrNull()
    // The system back gesture goes back one screen. A screen's own BackHandler, declared after this one, wins.
    BackHandler(enabled = route != null) { nav.pop() }

    // Each entry of the stack keeps its saved state (scroll position and the like) while it is underneath.
    val holder = rememberSaveableStateHolder()
    val entries = listOf(homeKey) + nav.stack.mapIndexed { i, r -> "${i + 1}:${r.stateKey}" }
    val known = remember { HashSet<String>() }
    SideEffect {
        // A screen that left the stack starts fresh the next time it is opened.
        for (gone in known - entries.toSet()) holder.removeState(gone)
        known.clear()
        known.addAll(entries)
    }

    Box(Modifier.fillMaxSize().background(Theme.background)) {
        holder.SaveableStateProvider(entries.last()) { RouteScreen(route) }
        AnimatedVisibility(visible = intro, enter = EnterTransition.None, exit = fadeOut(tween(600))) {
            IntroView()
        }
    }
}

private const val homeKey = "home"

private val Route.stateKey: String
    get() = when (this) {
        is Route.TV -> "tv:$id"
        Route.Camera -> "camera"
        Route.Live -> "live"
        Route.Settings -> "settings"
        Route.Lab -> "lab"
    }

@Composable
private fun RouteScreen(route: Route?) {
    val app = LocalApp.current
    val nav = LocalNav.current
    when (route) {
        null -> TVListView()
        is Route.TV -> {
            if (app.tv(route.id) != null) {
                TVHomeView(tvID = route.id)
            } else {
                Screen(onBack = { nav.pop() }) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text("This screen was removed.", style = Type.body, color = Theme.textSecondary)
                    }
                }
            }
        }
        Route.Camera -> Screen(title = "Set up the camera", onBack = { nav.pop() }) {
            CameraSetupView(onDone = { nav.pop() })
        }
        Route.Live -> LiveMeterView()
        Route.Settings -> SettingsView()
        Route.Lab -> LabModeView()
    }
}

// Home

/** The home screen: the camera's state, the saved screens and the tools. */
@Composable
private fun TVListView() {
    val app = LocalApp.current
    val nav = LocalNav.current
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("tvcal", Context.MODE_PRIVATE) }
    // "How it works" (WelcomeView) opens by itself once, on the first launch.
    var welcomeSeen by remember { mutableStateOf(prefs.getBoolean(welcomeSeenKey, false)) }
    var welcoming by rememberSaveable { mutableStateOf(false) }
    var adding by rememberSaveable { mutableStateOf(false) }
    var managing by rememberSaveable { mutableStateOf(false) }
    var doomed by remember { mutableStateOf<TVRecord?>(null) }

    fun markWelcomeSeen() {
        welcomeSeen = true
        prefs.edit().putBoolean(welcomeSeenKey, true).apply()
    }

    LaunchedEffect(Unit) {
        // After the opening screen has faded.
        if (welcomeSeen || app.tvs.isNotEmpty()) return@LaunchedEffect
        delay(2100)
        if (!welcomeSeen) welcoming = true
    }

    Screen {
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).navigationBarsPadding()
                .padding(start = 20.dp, end = 20.dp, bottom = 20.dp),
        ) {
            HomeNavigationBar(openSettings = { nav.push(Route.Settings) })

            Column(Modifier.fillMaxWidth().padding(vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                // The headline is for a first visit; with screens saved, they come first.
                if (app.tvs.isEmpty()) {
                    Text("See it the way\nit was made.", style = Type.display)
                    Text("Calibrate your TV’s picture with your phone as the meter.", style = Type.body, color = Theme.textSecondary)
                }

                CameraStatusRow(onClick = { nav.push(Route.Camera) })

                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("Your screens", style = Type.section, modifier = Modifier.weight(1f).semantics { heading() })
                    HSpace(8.dp)
                    LinkButton("Manage Screens", style = Type.captionStrong) { managing = true }
                }

                if (app.tvs.isEmpty()) {
                    EmptyScreensCard(howItWorks = { welcoming = true })
                }
                for (tv in app.tvs) {
                    key(tv.id) {
                        HomeScreenCard(tv = tv, open = { nav.push(Route.TV(tv.id)) }, delete = { doomed = tv })
                    }
                }

                PrimaryButton("Add a Screen") { adding = true }
                if (app.tvs.none { it.isDemo }) {
                    SecondaryButton("Try the demo, no screen needed") {
                        val tv = app.addDemoTV()
                        nav.push(Route.TV(tv.id))
                    }
                }

                ToolTile(icon = Icons.Outlined.Slideshow, title = "How it works", text = "What you need, how it works",
                    onClick = { welcoming = true })
                ToolTile(icon = Icons.Outlined.CropFree, title = "Read any colour on screen", text = "Live meter",
                    onClick = { nav.push(Route.Live) })
                ToolTile(icon = Icons.Outlined.ToggleOn, title = "Settings", text = "Camera profile, videos", boxed = false,
                    onClick = { nav.push(Route.Settings) })
            }
        }
    }

    if (adding) {
        TVSetupFlow(tv = null, onAdded = { tv -> nav.push(Route.TV(tv.id)) }, onDismiss = { adding = false })
    }
    if (managing) {
        ManageScreensView(onDismiss = { managing = false })
    }
    if (welcoming) {
        // Closing it counts as having seen it, like finishing it.
        Sheet(title = "Welcome", onDismiss = {
            markWelcomeSeen()
            welcoming = false
        }) {
            WelcomeView(onFinish = { markWelcomeSeen() }, onDismiss = { welcoming = false })
        }
    }
    DeleteScreenDialog(doomed = doomed, onDismiss = { doomed = null }, delete = { tv -> app.delete(tv) })
}

private const val welcomeSeenKey = "welcome.seen"

/** The home screen's own bar: the app's name on the left, settings on the right (48 dp, as in the design). */
@Composable
private fun HomeNavigationBar(openSettings: () -> Unit) {
    Row(Modifier.fillMaxWidth().height(48.dp), horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Text("TV Calibrator", style = Type.headline, maxLines = 1, modifier = Modifier.weight(1f).semantics { heading() })
        // The icon sits on the screen's right margin; its touch area reaches into the margin.
        Box(Modifier.offset(x = 10.dp)) {
            IconButton44(Icons.Outlined.Tune, "Settings", onClick = openSettings)
        }
    }
}

/** No screens yet: how to place the phone, and what happens next. */
@Composable
private fun EmptyScreensCard(howItWorks: () -> Unit) {
    Card(spacing = 12.dp) {
        PlacementPanel()
        LinkButton("New to this? See how it works", style = Type.captionStrong, onClick = howItWorks)
    }
}

/** The TV with its grey centre patch, and the phone on its stand facing it. */
@Composable
private fun PlacementPanel() {
    val measurer = rememberTextMeasurer()
    val caption = remember(measurer) {
        measurer.measure("15–30 cm · facing the centre", Type.tiny.copy(color = Theme.textSecondary), softWrap = false, maxLines = 1)
    }
    Canvas(
        Modifier.fillMaxWidth().height(100.dp).clip(RoundedCornerShape(18.dp)).background(Theme.surface).clearAndSetSemantics {
            contentDescription = "Put the phone on a stand 15 to 30 centimetres from the TV, facing the centre of the screen"
        },
    ) {
        val d = 1.dp.toPx()
        val s = size.width / 321f                 // the design's frame is 321 wide; the TV stretches with it
        val phoneX = size.width - 51 * d
        val stemX = phoneX + 17.5f * d
        // TV, with the grey patch in the middle
        val tv = Offset(28 * s, 20 * d)
        val tvSize = Size(228 * s, 36 * d)
        drawRoundRect(Theme.background, topLeft = tv, size = tvSize, cornerRadius = CornerRadius(7 * d))
        drawRoundRect(Theme.tealBright, topLeft = Offset(tv.x + d, tv.y + d), size = Size(tvSize.width - 2 * d, tvSize.height - 2 * d),
            cornerRadius = CornerRadius(6 * d), style = Stroke(2 * d))
        drawRoundRect(Color(0xFF777D7E), topLeft = Offset(tv.x + (tvSize.width - 76 * s) / 2, tv.y + (tvSize.height - 18 * d) / 2),
            size = Size(76 * s, 18 * d), cornerRadius = CornerRadius(d))
        drawText(caption, topLeft = Offset(45 * s, 75 * d))
        // Stand
        val stand = Path().apply {
            moveTo(stemX, 66 * d)
            lineTo(stemX, 76 * d)
            moveTo(stemX - 20 * d, 86 * d)
            lineTo(stemX, 76 * d)
            lineTo(stemX + 20 * d, 86 * d)
        }
        drawPath(stand, Theme.tealBright, style = Stroke(2 * d, cap = StrokeCap.Round, join = StrokeJoin.Round))
        // Phone, with the measuring box
        val phone = Offset(phoneX, 5 * d)
        drawRoundRect(Theme.background, topLeft = phone, size = Size(35 * d, 62 * d), cornerRadius = CornerRadius(6 * d))
        drawRoundRect(Theme.tealBright, topLeft = Offset(phone.x + d, phone.y + d), size = Size(33 * d, 60 * d),
            cornerRadius = CornerRadius(5 * d), style = Stroke(2 * d))
        drawRoundRect(Theme.accent, topLeft = Offset(phone.x + 13.25f * d, phone.y + 26.75f * d), size = Size(8.5f * d, 8.5f * d),
            cornerRadius = CornerRadius(d), style = Stroke(1.5f * d))
    }
}

/** A screen's card on the home list: a tap opens it, a long press offers Delete. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun HomeScreenCard(tv: TVRecord, open: () -> Unit, delete: () -> Unit) {
    var menu by remember { mutableStateOf(false) }
    Box {
        TVCard(tv = tv, modifier = Modifier.clip(RoundedCornerShape(18.dp))
            .combinedClickable(role = Role.Button, onLongClickLabel = "More", onLongClick = { menu = true }, onClick = open))
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }, containerColor = dialogFill) {
            DropdownMenuItem(
                text = { Text("Delete", style = Type.body, color = Theme.red) },
                leadingIcon = { Icon(Icons.Outlined.Delete, contentDescription = null, tint = Theme.red) },
                onClick = {
                    menu = false
                    delete()
                },
            )
        }
    }
}

/** One TV on the home screen: name, brand and how far each format has got. */
@Composable
fun TVCard(tv: TVRecord, modifier: Modifier = Modifier) {
    val app = LocalApp.current
    val states = remember(tv) { SignalMode.entries.associateWith { app.store.guideState(tv, it) } }
    // The greyscale score of the latest finished calibration (SDR first), shown as its word.
    val score: Double? = remember(states) {
        SignalMode.entries.firstNotNullOfOrNull { m ->
            states[m]?.sessions?.lastOrNull { it.after != null }?.after
                ?.let { Analysis.greyAverage(Analysis.analyse(it, m.isHDR), m.isHDR) }
                ?.takeIf { it.isFinite() }
        }
    }

    // Filled when a format is calibrated, half when started, an outline when not started.
    fun stage(m: SignalMode): FormatStage {
        val done = states[m]?.progress?.done?.size ?: 0
        return if (done >= GuideStep.stepper.size - 1) FormatStage.DONE else if (done > 0) FormatStage.STARTED else FormatStage.NOT_STARTED
    }

    Card(modifier.semantics(mergeDescendants = true) {}, spacing = 12.dp) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            IconBubble(if (tv.isDemo) Icons.Outlined.AutoAwesome else Icons.Outlined.Tv, size = 44.dp)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(tv.name, style = Type.bodyStrong)
                Text(if (tv.isDemo) "Demo: simulated readings" else tv.brand.label, style = Type.caption, color = Theme.textSecondary)
            }
            Icon(Icons.Outlined.ChevronRight, contentDescription = null, tint = Theme.tealBright, modifier = Modifier.size(20.dp))
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            for (m in SignalMode.entries) FormatChip(m, stage(m))
            if (score != null) {
                Text(ScoreTile.word(score), style = Type.captionStrong, color = ScoreTile.tint(score), maxLines = 1,
                    softWrap = false, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.End, modifier = Modifier.weight(1f))
            }
        }
    }
}

private enum class FormatStage { NOT_STARTED, STARTED, DONE }

/**
 * A format on a screen's card: filled in its colour with a tick when calibrated, outlined in its colour
 * when started, faint when not started.
 */
@Composable
private fun FormatChip(mode: SignalMode, stage: FormatStage) {
    val shape = RoundedCornerShape(6.dp)
    val colour = when (stage) {
        FormatStage.DONE -> Theme.background
        FormatStage.STARTED -> mode.tint
        FormatStage.NOT_STARTED -> Theme.textSecondary
    }
    val outline = when (stage) {
        FormatStage.DONE -> Color.Transparent
        FormatStage.STARTED -> mode.tint.copy(alpha = 0.7f)
        FormatStage.NOT_STARTED -> Theme.hairline
    }
    val state = when (stage) {
        FormatStage.DONE -> "calibrated"
        FormatStage.STARTED -> "started"
        FormatStage.NOT_STARTED -> "not started"
    }
    Row(
        Modifier
            .background(if (stage == FormatStage.DONE) mode.tint else Color.Transparent, shape)
            .border(1.dp, outline, shape)
            .padding(horizontal = 7.dp, vertical = 4.dp)
            .clearAndSetSemantics { contentDescription = "${mode.label}: $state" },
        horizontalArrangement = Arrangement.spacedBy(3.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        if (stage == FormatStage.DONE) {
            Icon(Icons.Outlined.Check, contentDescription = null, tint = colour, modifier = Modifier.size(10.dp))
        }
        Text(mode.label, style = Type.micro.copy(fontWeight = FontWeight.SemiBold), color = colour, maxLines = 1, softWrap = false)
    }
}

/**
 * A home-screen row: a label over a secondary line, with a teal icon on the right. Boxed in a card
 * (the live meter) or bare (settings).
 */
@Composable
fun ToolTile(icon: ImageVector, title: String, text: String, modifier: Modifier = Modifier, boxed: Boolean = true,
             onClick: (() -> Unit)? = null) {
    val shape = RoundedCornerShape(18.dp)
    Row(
        modifier
            .fillMaxWidth()
            .then(if (boxed) Modifier.clip(shape).background(Theme.card).border(1.dp, Theme.hairline, shape) else Modifier)
            .then(if (onClick != null) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier)
            .padding(if (boxed) 12.dp else 0.dp)
            .defaultMinSize(minHeight = 48.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(title, style = Type.body)
            Text(text, style = Type.caption, color = Theme.textSecondary)
        }
        Box(Modifier.size(22.dp), contentAlignment = Alignment.Center) {
            Icon(icon, contentDescription = null, tint = Theme.tealBright, modifier = Modifier.size(22.dp))
        }
    }
}

// Camera status

private enum class CameraPhase { CHECKING, UNAVAILABLE, SET_UP, DARKNESS, STANDARD, READY }

/**
 * The camera's state at a glance: checking, set up, measure the darkness, ready, approximate profile or
 * unavailable. Something for the user to do (set up, measure the darkness) is the teal card; otherwise
 * it is one line. `onClick` makes it a button (it opens the camera setup).
 */
@Composable
fun CameraStatusRow(modifier: Modifier = Modifier, onClick: (() -> Unit)? = null) {
    val app = LocalApp.current
    val profiles = app.profiles
    val camera = app.camera

    val phase = when {
        profiles.profile == null -> if (profiles.status == ProfileService.Status.Checking) CameraPhase.CHECKING else CameraPhase.UNAVAILABLE
        !camera.running -> CameraPhase.SET_UP
        camera.dark == null -> CameraPhase.DARKNESS
        profiles.isStandard -> CameraPhase.STANDARD
        else -> CameraPhase.READY
    }
    val needsAction = phase == CameraPhase.SET_UP || phase == CameraPhase.DARKNESS || phase == CameraPhase.UNAVAILABLE
    val icon = when (phase) {
        CameraPhase.CHECKING -> Icons.Outlined.Sync
        CameraPhase.UNAVAILABLE -> Icons.Outlined.VideocamOff
        CameraPhase.SET_UP -> Icons.Outlined.PhotoCamera
        CameraPhase.DARKNESS -> Icons.Outlined.DarkMode
        CameraPhase.STANDARD -> Icons.Outlined.WarningAmber
        CameraPhase.READY -> Icons.Outlined.CheckCircle
    }
    val colour = when (phase) {
        CameraPhase.CHECKING, CameraPhase.SET_UP, CameraPhase.DARKNESS -> Theme.tealBright
        CameraPhase.UNAVAILABLE, CameraPhase.STANDARD -> Theme.limit
        CameraPhase.READY -> Theme.green
    }
    val title = when (phase) {
        CameraPhase.CHECKING -> "Checking this phone"
        CameraPhase.UNAVAILABLE -> "Camera not available"
        CameraPhase.SET_UP -> "Set up the camera"
        CameraPhase.DARKNESS -> "Measure the darkness"
        CameraPhase.STANDARD -> "Approximate profile"
        CameraPhase.READY -> "Ready to measure"
    }

    if (needsAction) {
        val detail = when (phase) {
            CameraPhase.UNAVAILABLE -> profiles.summary
            CameraPhase.DARKNESS -> "Cover the camera to set its baseline."
            else -> "A minute, before your first reading."
        }
        Card(modifier.semantics(mergeDescendants = true) {}, hero = true, onClick = onClick) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                IconBubble(icon, tint = colour, size = 36.dp)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(title, style = Type.headline, color = colour)
                    Text(detail, style = Type.caption, color = Theme.textSecondary)
                }
                Icon(Icons.Outlined.ChevronRight, contentDescription = null, tint = Theme.tealBright, modifier = Modifier.size(18.dp))
            }
        }
    } else {
        val shape = RoundedCornerShape(16.dp)
        Row(
            modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 48.dp)
                .clip(shape)
                .background(Theme.card)
                .border(1.dp, Theme.hairline, shape)
                .then(
                    if (onClick != null) Modifier.clickable(role = Role.Button, onClick = onClick)
                    else Modifier.semantics(mergeDescendants = true) {},
                )
                .padding(horizontal = 14.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(19.dp), contentAlignment = Alignment.Center) {
                if (phase == CameraPhase.CHECKING) {
                    CircularProgressIndicator(Modifier.size(16.dp), color = Theme.tealBright, strokeWidth = 2.dp)
                } else {
                    Icon(icon, contentDescription = null, tint = colour, modifier = Modifier.size(19.dp))
                }
            }
            Text(title, style = Type.captionStrong, color = colour, maxLines = 1)
            Text(if (phase == CameraPhase.STANDARD) "Readings approximate" else "Phone camera", style = Type.small,
                color = Theme.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            Icon(Icons.Outlined.ChevronRight, contentDescription = null, tint = Theme.tealBright, modifier = Modifier.size(16.dp))
        }
    }
}

// Manage Screens

/**
 * Every saved screen, as a sheet: edit its menus, or delete it. Show it while managing, and hide it in
 * `onDismiss`.
 */
@Composable
fun ManageScreensView(onDismiss: () -> Unit) {
    val app = LocalApp.current
    var editing by remember { mutableStateOf<TVRecord?>(null) }
    var doomed by remember { mutableStateOf<TVRecord?>(null) }
    var adding by rememberSaveable { mutableStateOf(false) }

    Sheet(onDismiss = onDismiss, title = "Manage Screens") {
        Box(Modifier.weight(1f).fillMaxWidth()) {
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                for (tv in app.tvs) {
                    key(tv.id) {
                        ManagedScreenRow(tv = tv, onEdit = { editing = tv }, onDelete = { doomed = tv })
                    }
                }
                SecondaryButton("Add a Screen") { adding = true }
                // Room for "No screens yet." under the button.
                if (app.tvs.isEmpty()) Spacer(Modifier.height(120.dp))
            }
            if (app.tvs.isEmpty()) {
                Text("No screens yet.", style = Type.body, color = Theme.textSecondary, modifier = Modifier.align(Alignment.Center))
            }
        }
        BottomActionBar {
            SecondaryButton("Done", onClick = onDismiss)
        }
    }

    editing?.let { tv -> TVSetupFlow(tv = tv, onDismiss = { editing = null }) }
    if (adding) {
        TVSetupFlow(tv = null, onDismiss = { adding = false })
    }
    DeleteScreenDialog(doomed = doomed, onDismiss = { doomed = null }, delete = { tv -> app.delete(tv) })
}

/** One saved screen: name and progress, with edit (teal) and delete (red) buttons. */
@Composable
private fun ManagedScreenRow(tv: TVRecord, onEdit: () -> Unit, onDelete: () -> Unit) {
    val app = LocalApp.current
    // "LG · SDR calibrated", "Samsung · Not started".
    val detail = remember(tv) {
        val full = GuideStep.stepper.size - 1
        val counts = SignalMode.entries.map { it to app.store.guideState(tv, it).progress.done.size }
        val calibrated = counts.filter { it.second >= full }.map { it.first.label }
        val started = counts.firstOrNull { it.second > 0 }
        val progress = when {
            calibrated.isNotEmpty() -> calibrated.joinToString(", ") + " calibrated"
            started != null -> started.first.label + " in progress"
            else -> "Not started"
        }
        (if (tv.isDemo) "Demo" else tv.brand.label) + " · " + progress
    }
    val shape = RoundedCornerShape(18.dp)
    Row(
        Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 72.dp)
            .background(Theme.card, shape)
            .border(1.dp, Theme.hairline, shape)
            .padding(start = 16.dp, end = 6.dp, top = 12.dp, bottom = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).semantics(mergeDescendants = true) {}, verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Text(tv.name, style = Type.bodyStrong)
            Text(detail, style = Type.caption, color = Theme.textSecondary)
        }
        if (!tv.isDemo) {
            IconButton44(Icons.Outlined.Edit, "Edit ${tv.name}", onClick = onEdit)
        }
        IconButton44(Icons.Outlined.Delete, "Delete ${tv.name}", tint = Theme.red, onClick = onDelete)
    }
}

/** The fill of the app's small dialogs and menus: a dark teal, a step above the background. */
private val dialogFill = Color(0xFF0B2B30)

/** "Delete Living room OLED?" with Cancel and Delete, shown while `doomed` holds a screen. */
@Composable
private fun DeleteScreenDialog(doomed: TVRecord?, onDismiss: () -> Unit, delete: (TVRecord) -> Unit) {
    val tv = doomed ?: return
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Delete ${tv.name}?", style = Type.headline) },
        text = {
            Text("Delete the screen and its history. Its measurements and calibration progress are removed from this phone.",
                style = Type.body, color = Theme.textSecondary)
        },
        confirmButton = {
            TextButton(onClick = {
                delete(tv)
                onDismiss()
            }) { Text("Delete", style = Type.bodyStrong, color = Theme.red) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel", style = Type.bodyStrong, color = Theme.tealBright) }
        },
        containerColor = dialogFill,
    )
}

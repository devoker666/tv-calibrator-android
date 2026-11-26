package app.tvcal.android.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import app.tvcal.android.AppModel
import app.tvcal.android.profiles.ReferenceServer
import app.tvcal.kit.CameraProfile
import app.tvcal.kit.ColourMath
import app.tvcal.kit.PanelMatrix
import app.tvcal.kit.ProfileStats
import app.tvcal.kit.ReferenceFit
import app.tvcal.kit.Vec3
import app.tvcal.kit.sumVec
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.max

// Making a camera profile without a colorimeter (not in upstream): a laptop with a factory-calibrated
// screen shows sRGB patches from a page this phone serves, the phone reads each one, and the matrix is
// fitted to the pairs (ReferenceFit). Reached from Settings > Camera profile.

/** The Settings row that opens the profiling sheet. */
@Composable
fun ReferenceProfileEntry() {
    var open by rememberSaveable { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        LinkButton("Make a profile with a reference display…") { open = true }
        Text("No colorimeter? A laptop with a factory-calibrated screen (a MacBook, say) can stand in for one. " +
            "Best for LED and QLED TVs.", style = Type.caption, color = Theme.textSecondary)
    }
    if (open) ReferenceProfileSheet(onDismiss = { open = false })
}

private class RunOutcome(val result: ReferenceFit.Result, val whiteDE: Double, val whiteNits: Double)

/** Shows every patch, reads it, and fits. Returns the outcome, or throws IllegalStateException with what to tell the user. */
private suspend fun runPatches(app: AppModel, server: ReferenceServer, whiteNits: Double,
                               progress: (Int, Int, String) -> Unit): RunOutcome {
    val patches = ReferenceFit.patches
    val samples = ArrayList<ReferenceFit.Sample>()
    for ((i, p) in patches.withIndex()) {
        progress(i, patches.size, p.id)
        val seq = server.show(p.css)
        var waited = 0
        while (server.acked != seq) {
            delay(50)
            waited += 50
            if (waited > 6000) error("The laptop's page stopped answering. Keep it open and in front, then try again.")
        }
        delay(700)                                   // the panel and the camera's exposure settle
        val reads = ArrayList<Vec3>()
        var problem: String? = null
        repeat(3) {
            if (reads.size < 2) {
                val (r, why) = app.camera.measure()
                if (r != null) reads.add(Vec3(r.rgb[0], r.rgb[1], r.rgb[2])) else problem = why
            }
        }
        if (reads.isEmpty()) error(problem ?: "The camera couldn't read a patch.")
        samples.add(ReferenceFit.Sample(p, reads.sumVec() / reads.size.toDouble()))
    }
    val result = ReferenceFit.fit(samples, whiteNits)
        ?: error("The patches all read alike, so there's nothing to fit. Check the phone is aimed at the laptop's screen and the page is full screen.")
    val black = samples.first { it.patch.isBlack }.camera
    val white = samples.first { it.patch.id == "white" }.camera - black
    return RunOutcome(result, ColourMath.whiteDE(ColourMath.matvec(result.matrix, white)), whiteNits)
}

@Composable
fun ReferenceProfileSheet(onDismiss: () -> Unit) {
    val app = LocalApp.current
    val scope = rememberCoroutineScope()
    val server = remember { ReferenceServer() }
    var port by remember { mutableStateOf(0) }
    val address = remember { ReferenceServer.localAddress() }
    var connected by remember { mutableStateOf(false) }
    var nitsText by rememberSaveable { mutableStateOf("500") }
    var job by remember { mutableStateOf<Job?>(null) }
    var step by remember { mutableStateOf<Triple<Int, Int, String>?>(null) }
    var failure by remember { mutableStateOf<String?>(null) }
    var outcome by remember { mutableStateOf<RunOutcome?>(null) }
    var saved by remember { mutableStateOf(false) }
    val view = LocalView.current

    DisposableEffect(Unit) {
        port = server.start()
        server.show("rgb(0,0,0)", "Connected. Start on the phone when you're ready.")
        view.keepScreenOn = true
        onDispose {
            job?.cancel()
            server.stop()
            view.keepScreenOn = false
        }
    }
    LaunchedEffect(Unit) {
        while (true) {
            connected = server.connected
            delay(400)
        }
    }

    val nits = nitsText.trim().toDoubleOrNull()?.takeIf { it in 20.0..2000.0 }
    val running = job?.isActive == true
    val blocker = app.cameraBlocker
    val cameraReady = app.camera.ready

    Sheet(onDismiss = onDismiss, title = "Profile with a reference display") {
        PinnedActionHost {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)) {
                val done = outcome
                if (done != null) {
                    ResultCard(done, saved)
                } else if (running) {
                    val s = step
                    Card(hero = true) {
                        Text("Reading the patches", style = Type.headline)
                        Text(if (s != null) "Patch ${s.first + 1} of ${s.second} · ${s.third}" else "Starting…",
                            style = Type.body, color = Theme.textSecondary)
                        ProgressTrack(value = if (s != null) s.first.toDouble() / s.second else 0.0, colour = Theme.accent)
                        Text("Don't move the phone or touch the laptop until it finishes (about two minutes).",
                            style = Type.caption, color = Theme.textSecondary)
                    }
                    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                        Box(Modifier.width(150.dp)) { CameraViewfinder(app.camera) }
                    }
                } else {
                    Text("A laptop whose screen is calibrated at the factory shows colours this phone can trust. The phone " +
                        "reads each one and works out its own camera profile from them.", style = Type.body, color = Theme.textSecondary)
                    Card {
                        Text("1 · On the laptop", style = Type.bodyStrong)
                        Text(md("Leave its display profile on the built-in one (**Color LCD** on a MacBook). Turn off **True Tone**, " +
                            "**Night Shift** and **automatic brightness**, set brightness to **maximum**, and let the screen warm up " +
                            "for 15 minutes. Darken the room."), style = Type.caption, color = Theme.textSecondary)
                    }
                    Card {
                        Text("2 · Open this address in its browser", style = Type.bodyStrong)
                        if (address != null && port != 0) {
                            Text("http://$address:$port", style = Type.headline, color = Theme.accent)
                            Text("Same Wi-Fi as this phone. Then press Full screen on the page.", style = Type.caption,
                                color = Theme.textSecondary)
                        } else {
                            Text("This phone isn't on a Wi-Fi network, so the laptop can't reach it.", style = Type.caption,
                                color = Theme.limit)
                        }
                        TipRow(if (connected) TipTone.OK else TipTone.TODO,
                            if (connected) "The laptop's page is connected." else "Waiting for the laptop to open the page…")
                    }
                    Card {
                        Text("3 · The screen's brightness", style = Type.bodyStrong)
                        EntryField(value = nitsText, onValueChange = { nitsText = it.filter { c -> c.isDigit() || c == '.' }.take(6) },
                            label = "White, in cd/m² (nits)",
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Done))
                        Text("What full white measures at the brightness you set. A MacBook Air at maximum is about 500. " +
                            "This only sets the profile's brightness scale; colour doesn't depend on it.",
                            style = Type.caption, color = if (nits == null) Theme.limit else Theme.textSecondary)
                    }
                    Card {
                        Text("4 · Aim the phone", style = Type.bodyStrong)
                        Text("On a stand, 15–30 cm from the middle of the laptop's screen, square to it, like measuring a TV.",
                            style = Type.caption, color = Theme.textSecondary)
                        if (cameraReady) {
                            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                                Box(Modifier.width(170.dp)) { CameraViewfinder(app.camera) }
                            }
                        } else {
                            TipRow(TipTone.LIMIT, (if (app.profiles.cameraProblem != null) app.profiles.cameraProblem!!
                            else blocker ?: "Start the camera (Camera setup).") +
                                " Close this, finish Camera setup from the home screen, then come back.")
                        }
                    }
                    failure?.let { TipRow(TipTone.LIMIT, it) }
                }
                VSpace(8.dp)
            }
            val done = outcome
            when {
                done != null && !saved -> PinnedAction("Use this profile") {
                    val model = app.profiles.model
                    // The fit's own error says how well the patches agree, not how close the phone is to a real
                    // meter: never claim better than 1.5 dE on the screen types it suits.
                    val panel = PanelMatrix(matrix = done.result.matrix, deAvg = max(done.result.deAvg, 1.5), derived = true)
                    app.profiles.useMeasured(CameraProfile(
                        model = model, name = "$model (reference display)", version = 0, matrix = done.result.matrix,
                        camera = app.camera.settings,
                        stats = ProfileStats(deAvg = max(done.result.deAvg, 1.5), tvs = listOf("Reference display")),
                        panels = mapOf("lcd" to panel, "qdlcd" to panel)))
                    saved = true
                }
                done != null -> PinnedAction("Done") { onDismiss() }
                running -> PinnedAction("Cancel") {
                    job?.cancel()
                    job = null
                    server.show("rgb(0,0,0)", "Cancelled. Start again on the phone.")
                }
                else -> PinnedAction("Start", enabled = cameraReady && connected && nits != null) {
                    failure = null
                    val white = nits ?: return@PinnedAction
                    job = scope.launch {
                        try {
                            outcome = runPatches(app, server, white) { i, n, id -> step = Triple(i, n, id) }
                            server.show("rgb(0,0,0)", "Finished. You can close this page.")
                        } catch (e: IllegalStateException) {
                            failure = e.message
                            server.show("rgb(0,0,0)", "Stopped. Check the phone.")
                        } finally {
                            job = null
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ResultCard(o: RunOutcome, saved: Boolean) {
    val r = o.result
    val good = r.deAvg < 2.0 && r.deMax < 6.0
    Card(hero = true) {
        Text(if (saved) "Profile saved" else if (good) "The patches fit well" else "The fit is loose", style = Type.headline,
            color = if (good) Theme.green else Theme.limit)
        Text("Average ${fmt(r.deAvg, 1)} dE, worst ${fmt(r.deMax, 1)} dE (${r.errors.maxByOrNull { it.de }?.id ?: "–"}) " +
            "across ${r.errors.size} patches. White reads ${fmt(o.whiteDE, 1)} dE from D65 at ${fmt(o.whiteNits, 0)} cd/m².",
            style = Type.body, color = Theme.textSecondary)
    }
    if (!good) {
        TipRow(TipTone.LIMIT, "A loose fit usually means something changed during the run: True Tone or Night Shift on, " +
            "the screen dimming, room light on the screen, or the phone moving. You can close this and run it again.")
    }
    TipRow(TipTone.TODO, "These numbers say how well one conversion explains the laptop's colours, not how close the phone is " +
        "to a real meter. Expect readings within about 3 dE on LED and QLED TVs, and less on OLED, which makes its light differently.")
    if (saved) {
        TipRow(TipTone.OK, "The phone now uses this profile. Set each screen's type (LED or Quantum dot) in its Screen settings. " +
            "To go back, use Remove imported profile in Settings.")
    }
}

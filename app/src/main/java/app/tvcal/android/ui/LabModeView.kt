package app.tvcal.android.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.DesktopMac
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import app.tvcal.android.lab.FoundMac
import app.tvcal.android.profiles.ProfileImport
import kotlinx.coroutines.launch

// Lab mode: pairing this phone with the Mac lab tool of the original TV Calibrator project (upstream's
// mac-lab, with a colorimeter), which trains a camera profile for this phone model. Reached from
// Settings > About.

/**
 * Lab mode: pair with the Mac app and answer its camera readings while it trains this phone model
 * against its colorimeter.
 */
@Composable
fun LabModeView() {
    val app = LocalApp.current
    val nav = LocalNav.current
    val lab = app.lab
    val camera = app.camera
    val startCamera = rememberCameraStarter()
    val scope = rememberCoroutineScope()

    // Looks for the Mac (or follows the paired one) while this screen is open.
    DisposableEffect(lab) {
        lab.start()
        onDispose { lab.stop() }
    }

    Screen(title = "Lab mode", onBack = { nav.pop() }) {
        Column(
            Modifier.fillMaxSize().imePadding().verticalScroll(rememberScrollState()).navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                "Lab mode pairs this phone with the Mac lab tool from the original TV Calibrator project, to train a " +
                    "camera profile for this phone model against a colorimeter.",
                style = Type.body, color = Theme.textSecondary,
            )
            Text(
                "On the Mac: open TV Calibrator, turn on Pro tools, and use “Train the iPhone camera” on each TV (the " +
                    "more TVs, the better the profile for TVs it has never seen). Then export the profile from Camera " +
                    "profiles and import it below.",
                style = Type.caption, color = Theme.textSecondary,
            )

            Card(spacing = 8.dp) {
                Eyebrow("Camera")
                if (camera.ready) {
                    Row(Modifier.defaultMinSize(minHeight = 44.dp).semantics(mergeDescendants = true) {},
                        horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Outlined.CheckCircle, contentDescription = null, tint = Theme.green, modifier = Modifier.size(20.dp))
                        Text("Camera ready", style = Type.body, color = Theme.green)
                    }
                } else {
                    Text("Start the camera and measure the darkness first.", style = Type.body, color = Theme.textSecondary)
                    if (!camera.running) {
                        LinkButton("Start the camera") { startCamera() }
                    }
                    LinkButton("Measure darkness (cover the lens)", enabled = camera.running && !camera.busy) {
                        scope.launch { camera.measureDark() }
                    }
                    // Why the camera didn't start (no permission, say), or what to do next.
                    Text(camera.message, style = Type.caption, color = Theme.textSecondary)
                }
            }

            Card(spacing = 8.dp) {
                Eyebrow("Test a profile")
                LabProfileImport()
            }

            if (lab.isPaired) {
                Card(spacing = 8.dp) {
                    Eyebrow("Mac")
                    LabeledRow("Paired with", lab.macName)
                    LabeledRow("Status", if (lab.connected) "Connected" else "Not reachable")
                    LabeledRow("Readings sent", "${lab.readingsSent}")
                    if (lab.lastError.isNotEmpty()) {
                        Text(lab.lastError, style = Type.caption, color = Theme.limit)
                    }
                    LinkButton("Forget this Mac", colour = Theme.red) { lab.forget() }
                }
            } else {
                PairingCards()
            }
        }
    }
}

/** Not paired yet: the Macs found on the Wi-Fi, the Mac's address typed by hand, and the code. */
@Composable
private fun PairingCards() {
    val lab = LocalApp.current.lab
    val scope = rememberCoroutineScope()
    var chosen by remember { mutableStateOf<FoundMac?>(null) }
    var address by rememberSaveable { mutableStateOf("") }
    var port by rememberSaveable { mutableStateOf("8765") }
    var code by rememberSaveable { mutableStateOf("") }
    var problem by rememberSaveable { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }

    val host = address.trim()
    val portNumber = port.toIntOrNull()?.takeIf { it in 1..65535 }
    // A Mac picked from the list, or else the address typed in.
    val mac = chosen?.takeIf { c -> lab.found.any { it.id == c.id } }
    val target: String? = mac?.name ?: if (host.isNotEmpty() && portNumber != null) "$host:$portNumber" else null

    Card(spacing = 8.dp) {
        Eyebrow("Macs nearby")
        if (lab.found.isEmpty()) {
            Row(Modifier.defaultMinSize(minHeight = 44.dp), horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(18.dp), color = Theme.tealBright, strokeWidth = 2.dp)
                Text("Looking for TV Calibrator on your Wi-Fi…", style = Type.body, color = Theme.textSecondary)
            }
        }
        for (found in lab.found) {
            key(found.id) {
                val picked = mac?.id == found.id
                Row(
                    Modifier.fillMaxWidth().defaultMinSize(minHeight = 48.dp)
                        .clickable(role = Role.Button) {
                            chosen = found
                            problem = null
                        }
                        .semantics { selected = picked },
                    horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Outlined.DesktopMac, contentDescription = null, tint = if (picked) Theme.accent else Theme.tealBright,
                        modifier = Modifier.size(22.dp))
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(found.name, style = Type.body)
                        Text("${found.ip}:${found.port}", style = Type.small, color = Theme.textSecondary)
                    }
                    if (picked) {
                        Icon(Icons.Outlined.Check, contentDescription = null, tint = Theme.accent, modifier = Modifier.size(20.dp))
                    }
                }
            }
        }
        Text("The pairing code and the Mac’s address are in the Mac app’s sidebar, under iPhone.", style = Type.caption,
            color = Theme.textSecondary)
    }

    Card(spacing = 8.dp) {
        Eyebrow("Or type the Mac’s address")
        Text("If the Mac doesn’t show up above, type the address it shows as “This Mac”.", style = Type.caption,
            color = Theme.textSecondary)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            EntryField(
                value = address,
                onValueChange = {
                    address = it
                    chosen = null
                    problem = null
                },
                modifier = Modifier.weight(1f), placeholder = "e.g. 192.168.1.20", label = "The Mac’s address", minHeight = 48.dp,
                keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Uri, imeAction = ImeAction.Done),
            )
            EntryField(
                value = port,
                onValueChange = { text ->
                    port = text.filter { it.isDigit() }.take(5)
                    problem = null
                },
                modifier = Modifier.weight(0.45f), placeholder = "8765", label = "Port", minHeight = 48.dp,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
            )
        }
    }

    Card(spacing = 12.dp) {
        Eyebrow(if (target != null) "Pair with $target" else "Pair")
        EntryField(
            value = code,
            onValueChange = { text -> code = text.filter { it.isDigit() }.take(4) },
            placeholder = "4-digit code", label = "4-digit code", minHeight = 48.dp,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
        )
        PrimaryButton(if (busy) "Pairing…" else "Pair", enabled = code.length == 4 && !busy && target != null) {
            busy = true
            scope.launch {
                try {
                    problem = if (mac != null) lab.pair(mac, code) else lab.pair(host, portNumber ?: 8765, code)
                } finally {
                    busy = false
                }
            }
        }
        problem?.let { Text(it, style = Type.caption, color = Theme.limit) }
    }
}

/** "Paired with … Studio Mac": a label with its value on the right. */
@Composable
private fun LabeledRow(label: String, value: String) {
    Row(Modifier.fillMaxWidth().defaultMinSize(minHeight = 36.dp).semantics(mergeDescendants = true) {},
        horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = Type.body, modifier = Modifier.weight(1f))
        Text(value, style = Type.body, color = Theme.textSecondary)
    }
}

/**
 * Import a camera profile from a file, or stop using the imported one. A profile is trained for a phone
 * model with the Mac lab tool and exported there (Camera profiles › Export). Draws its rows straight into
 * the column it is called from (Settings' camera-profile card, Lab mode).
 */
@Composable
fun LabProfileImport() {
    val profiles = LocalApp.current.profiles
    val scope = rememberCoroutineScope()
    var error by rememberSaveable { mutableStateOf<String?>(null) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            error = try {
                profiles.importProfile(uri)
                null
            } catch (e: ProfileImport.Problem) {
                e.text
            } catch (e: Exception) {
                "Couldn’t read that file."
            }
        }
    }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        LinkButton("Import a profile file…") {
            try {
                picker.launch(arrayOf("application/json", "*/*"))
            } catch (e: Exception) {
                error = "This phone has no app to choose a file with."
            }
        }
        if (profiles.isImported) {
            Text("Using ${profiles.profileLabel}", style = Type.caption, color = Theme.green)
            LinkButton("Remove imported profile") {
                error = null
                scope.launch { profiles.clearImported() }
            }
        }
        error?.let { Text(it, style = Type.caption, color = Theme.limit) }
        Text("A profile trained for this phone model and exported from the Mac lab tool (Camera profiles › Export).",
            style = Type.caption, color = Theme.textSecondary)
    }
}

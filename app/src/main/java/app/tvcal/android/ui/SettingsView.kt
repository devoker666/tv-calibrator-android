package app.tvcal.android.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.HelpOutline
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.ArrowCircleDown
import androidx.compose.material.icons.outlined.Camera
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material.icons.outlined.PhotoCamera
import androidx.compose.material.icons.outlined.Science
import androidx.compose.material3.Icon
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import app.tvcal.android.BuildConfig
import app.tvcal.android.Chime
import app.tvcal.android.profiles.Config
import app.tvcal.android.profiles.PatternLinks
import app.tvcal.android.profiles.onYouTube
import app.tvcal.kit.Patterns
import app.tvcal.kit.SignalMode
import kotlinx.coroutines.launch
import java.text.DateFormat

/** Where the app this one is a port of lives. */
private const val upstreamURL = "https://github.com/slidebean/tv-calibrator"

/** Settings: the camera profile, the pattern videos (and your own links to them), sounds and about, each on a card. */
@Composable
fun SettingsView() {
    val nav = LocalNav.current
    Screen(title = "Settings", onBack = { nav.pop() }) {
        Column(
            Modifier.fillMaxSize().imePadding().verticalScroll(rememberScrollState()).navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            ProfileCard()
            VideosCard()
            SoundsCard()
            AboutCard()
        }
    }
}

// Camera profile

@Composable
private fun ProfileCard() {
    val profiles = LocalApp.current.profiles
    val scope = rememberCoroutineScope()
    Card(spacing = 12.dp) {
        Eyebrow("Camera profile")
        val p = profiles.profile
        SettingsRow(title = "This phone", detail = if (p == null) profiles.model else "${profiles.model} · ${profiles.profileLabel}",
            icon = Icons.Outlined.PhotoCamera)
        if (p != null) {
            if (profiles.isStandard) {
                Text(profiles.summary, style = Type.caption, color = Theme.limit)
            }
            val matched = p.stats.tvs.size
            SettingsRow(title = "TVs matched",
                detail = if (matched == 0) "Not matched on a TV yet" else "Matched on $matched TV${if (matched == 1) "" else "s"}",
                icon = Icons.Outlined.Check)
            val unseen = p.stats.unseen
            val trained = p.stats.deAvg
            if (unseen != null) {
                SettingsRow(title = "Accuracy: ${p.accuracyWord}", detail = "dE ${fmt(unseen, 2)} on a new TV", icon = Icons.Outlined.Info)
            } else if (trained != null) {
                SettingsRow(title = "Accuracy: ${p.accuracyWord}", detail = "dE ${fmt(trained, 2)} in training", icon = Icons.Outlined.Info)
            }
            p.camera.aperture?.let { aperture ->
                SettingsRow(title = "Aperture", detail = "f/${fmt(aperture, 1)}", icon = Icons.Outlined.Camera)
            }
        } else {
            Text(profiles.summary, style = Type.caption, color = Theme.textSecondary)
        }
        // Only a build with a profile server has anywhere to look.
        if (Config.serverConfigured) {
            Column {
                LinkButton("Check for a newer profile") { scope.launch { profiles.refresh() } }
                profiles.lastChecked?.let { d ->
                    Text("Last checked ${DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(d)}",
                        style = Type.small, color = Theme.textSecondary)
                }
            }
        }
        Text(
            "Each phone model’s camera has to be matched to a professional colorimeter, so the readings mean the same " +
                "thing on every phone. A phone without its own profile uses an approximate one, worked out from its sensor.",
            style = Type.caption, color = Theme.textSecondary,
        )
        LabProfileImport()
        ReferenceProfileEntry()
    }
}

// Pattern videos

@Composable
private fun VideosCard() {
    val links = LocalApp.current.links.links
    val context = LocalContext.current
    Card(spacing = 12.dp) {
        Eyebrow("Pattern videos")
        val playlists = listOf(SignalMode.SDR, SignalMode.HDR10).mapNotNull { m -> links.playlist(m)?.let { m to it } }
        val downloads = listOf(SignalMode.HDR10P, SignalMode.DV).mapNotNull { m -> links.download(m)?.let { m to it } }
        val help = links.helpURL
        for ((m, url) in playlists) {
            SettingsRow(title = "${m.label} playlist", detail = "YouTube", icon = Icons.AutoMirrored.Outlined.OpenInNew,
                onClick = { openUrl(context, url) })
        }
        for ((m, url) in downloads) {
            SettingsRow(title = "${m.label} patterns", detail = "USB download", icon = Icons.Outlined.ArrowCircleDown,
                onClick = { openUrl(context, url) })
        }
        if (help != null) {
            SettingsRow(title = "Help and videos", icon = Icons.AutoMirrored.Outlined.HelpOutline, onClick = { openUrl(context, help) })
        }
        if (playlists.isEmpty() && downloads.isEmpty() && help == null) {
            Text("No playlist or download links yet. You can add your own below.", style = Type.caption)
        }
        Text(
            "SDR and HDR10 patterns play from YouTube in the TV’s own YouTube app. HDR10+ and Dolby Vision patterns are " +
                "a download, played from a USB stick or a media app.",
            style = Type.caption, color = Theme.textSecondary,
        )
        Box(Modifier.fillMaxWidth().height(1.dp).background(Theme.hairline))
        OwnLinksEditor()
    }
}

// Your own links

/** One link the user can set: its key for LinksService.setMine, and what it is called. */
private class OwnLink(val key: String, val label: String)

/**
 * A format's links: its playlist (YouTube formats) or download (file formats), then one per pattern video.
 * Only the YouTube formats open a video by its own link; the file formats come as one download.
 */
private fun ownLinks(mode: SignalMode): List<OwnLink> {
    val out = ArrayList<OwnLink>()
    if (mode.onYouTube) out.add(OwnLink("playlist:${mode.raw}", "${mode.label} playlist"))
    else out.add(OwnLink("download:${mode.raw}", "${mode.label} patterns (download)"))
    val perVideo = mode.onYouTube
    if (perVideo) {
        // In file order: 00 quick check, 00b point finder, 01 ...
        Patterns.packFiles(mode.isHDR).forEachIndexed { i, f ->
            Patterns.packFile(mode, f.key)?.let { out.add(OwnLink(it, it)) }
            if (i == 0) Patterns.finderFile(mode).let { out.add(OwnLink(it, it)) }
        }
    }
    return out
}

/** What the user saved for a key ("playlist:sdr", "download:dv" or a video's title), or "". */
private fun PatternLinks.saved(key: String): String = when {
    key.startsWith("playlist:") -> playlists[key.removePrefix("playlist:")]
    key.startsWith("download:") -> downloads[key.removePrefix("download:")]
    else -> videos[key]
} ?: ""

/** Only https links count, and only once there is something after "https://". */
private fun isLink(text: String): Boolean = text.startsWith("https://") && text.length > "https://".length

/**
 * The user's own links to the pattern videos, format by format. Draws its rows straight into the column it
 * is called from (the pattern videos card).
 */
@Composable
private fun OwnLinksEditor() {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text("Your own links", style = Type.bodyStrong)
        Text(
            "Made the pattern videos yourself and put them online? Paste their links here. They take the place of the " +
                "app’s own links on each step’s play card. Only https links count.",
            style = Type.caption, color = Theme.textSecondary,
        )
        for (mode in SignalMode.entries) {
            key(mode) { OwnLinksGroup(mode) }
        }
    }
}

/** One format's links, folded away until opened: "SDR · 2 of 17 set". */
@Composable
private fun OwnLinksGroup(mode: SignalMode) {
    val mine = LocalApp.current.links.mine
    var open by rememberSaveable { mutableStateOf(false) }
    val entries = remember(mode) { ownLinks(mode) }
    val set = entries.count { isLink(mine.saved(it.key).trim()) }
    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().defaultMinSize(minHeight = 48.dp)
                .clickable(role = Role.Button) { open = !open }
                .semantics { stateDescription = if (open) "Expanded" else "Collapsed" },
            horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically,
        ) {
            ModeBadge(mode)
            Text(if (entries.size == 1) (if (set == 1) "Link set" else "No link yet") else "$set of ${entries.size} set",
                style = Type.caption, color = Theme.textSecondary, modifier = Modifier.weight(1f))
            Icon(if (open) Icons.Outlined.KeyboardArrowUp else Icons.Outlined.KeyboardArrowDown, contentDescription = null,
                tint = Theme.tealBright, modifier = Modifier.size(22.dp))
        }
        AnimatedVisibility(open) {
            Column(Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                for (entry in entries) {
                    key(entry.key) { OwnLinkField(entry) }
                }
            }
        }
    }
}

/** A link's name over a box to paste it into. Saved as it is typed; cleared when the box is emptied. */
@Composable
private fun OwnLinkField(entry: OwnLink) {
    val links = LocalApp.current.links
    var text by rememberSaveable { mutableStateOf(links.mine.saved(entry.key)) }
    val trimmed = text.trim()
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(entry.label, style = Type.caption)
        EntryField(
            value = text,
            onValueChange = {
                text = it
                val link = it.trim()
                links.setMine(entry.key, if (isLink(link)) link else "")
            },
            placeholder = "https://…", label = "Link for ${entry.label}", minHeight = 46.dp, textStyle = Type.callout14,
            keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Uri, imeAction = ImeAction.Done),
        )
        if (trimmed.isNotEmpty() && !isLink(trimmed)) {
            Text("A link starts with https://", style = Type.small, color = Theme.limit)
        }
    }
}

// Sounds

@Composable
private fun SoundsCard() {
    var sounds by remember { mutableStateOf(Chime.enabled) }
    Card(spacing = 12.dp) {
        Eyebrow("Sounds")
        Row(
            Modifier.fillMaxWidth().toggleable(value = sounds, role = Role.Switch, onValueChange = {
                sounds = it
                Chime.enabled = it
            }),
            horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically,
        ) {
            SettingsLabel(title = "Sounds", detail = "A chime when a setting reaches its target",
                modifier = Modifier.weight(1f).defaultMinSize(minHeight = 48.dp))
            Switch(
                checked = sounds, onCheckedChange = null,
                colors = SwitchDefaults.colors(
                    checkedThumbColor = Color.White, checkedTrackColor = Theme.tealBright, checkedBorderColor = Color.Transparent,
                    uncheckedThumbColor = Color.White, uncheckedTrackColor = Theme.hairline, uncheckedBorderColor = Color.Transparent,
                ),
            )
        }
    }
}

// About

@Composable
private fun AboutCard() {
    val nav = LocalNav.current
    val context = LocalContext.current
    Card(spacing = 12.dp) {
        SettingsRow(title = "TV Calibrator for Android", detail = "Version ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})",
            icon = Icons.Outlined.Info)
        Text("An independent Android port of TV Calibrator by Slidebean. Not affiliated with Slidebean. Licensed CC BY-NC 4.0.",
            style = Type.caption, color = Theme.textSecondary)
        SettingsRow(title = "The original iPhone app", detail = "github.com/slidebean/tv-calibrator",
            icon = Icons.AutoMirrored.Outlined.OpenInNew, onClick = { openUrl(context, upstreamURL) })
        SettingsRow(title = "Lab mode", detail = "Train a camera profile for this phone with the Mac", icon = Icons.Outlined.Science,
            onClick = { nav.push(Route.Lab) })
        Text(
            if (Config.serverConfigured) "Measurements stay on this phone; the app only downloads camera profiles and video links."
            else "Measurements stay on this phone.",
            style = Type.caption, color = Theme.textSecondary,
        )
    }
}

/** A settings row: a label over a secondary line, with a teal icon on the right. `onClick` makes it a link. */
@Composable
private fun SettingsRow(title: String, modifier: Modifier = Modifier, detail: String? = null, icon: ImageVector? = null,
                        onClick: (() -> Unit)? = null) {
    Row(
        modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 48.dp)
            .then(
                if (onClick != null) Modifier.clickable(role = Role.Button, onClick = onClick)
                else Modifier.semantics(mergeDescendants = true) {},
            ),
        horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        SettingsLabel(title = title, detail = detail, modifier = Modifier.weight(1f))
        if (icon != null) {
            Box(Modifier.size(22.dp), contentAlignment = Alignment.Center) {
                Icon(icon, contentDescription = null, tint = Theme.tealBright, modifier = Modifier.size(22.dp))
            }
        }
    }
}

/** A row's words: the label over its secondary line. */
@Composable
private fun SettingsLabel(title: String, detail: String?, modifier: Modifier = Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically)) {
        Text(title, style = Type.body)
        if (detail != null) Text(detail, style = Type.caption, color = Theme.textSecondary)
    }
}

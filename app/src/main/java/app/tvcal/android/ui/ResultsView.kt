package app.tvcal.android.ui

import android.content.Context
import android.graphics.Bitmap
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
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ShowChart
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.tvcal.android.storage.PanelType
import app.tvcal.kit.Analysis
import app.tvcal.kit.Report
import app.tvcal.kit.SignalMode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.text.DateFormat
import java.time.Instant
import java.util.Date

// Dates, as the results show them

/** A saved ISO 8601 stamp (GuidedSession.started / finished) as a date. */
internal fun stampDate(stamp: String?): Date? = stamp?.let { runCatching { Date.from(Instant.parse(it)) }.getOrNull() }

/** "26 Nov 2026": the day, abbreviated, in the phone's own format. */
internal fun dayText(date: Date): String = DateFormat.getDateInstance(DateFormat.MEDIUM).format(date)

/** "26 November 2026": the day in full, in the phone's own format. */
internal fun longDayText(date: Date): String = DateFormat.getDateInstance(DateFormat.LONG).format(date)

/** A teal text link with an icon before (or after) its words, at least 44 dp tall: a labelled link button. */
@Composable
internal fun IconLinkButton(
    title: String,
    icon: ImageVector,
    modifier: Modifier = Modifier,
    style: TextStyle = Type.bodyStrong,
    iconAfter: Boolean = false,
    iconSize: Dp = 16.dp,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val base = if (enabled) Theme.tealBright else Theme.textSecondary
    val colour = if (pressed) base.copy(alpha = base.alpha * 0.6f) else base
    Row(
        modifier
            .defaultMinSize(minHeight = 44.dp)
            .clickable(interactionSource = source, indication = null, enabled = enabled, role = Role.Button, onClick = onClick),
        horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        if (!iconAfter) Icon(icon, contentDescription = null, tint = colour, modifier = Modifier.size(iconSize))
        Text(title, style = style, color = colour)
        if (iconAfter) Icon(icon, contentDescription = null, tint = colour, modifier = Modifier.size(iconSize))
    }
}

/**
 * The results of a calibration (Before vs After): one report panel (the headline, each score on its
 * gauge, the white point and the colours, all with where they started), then the grey-by-grey chart
 * (opened over the screen) and the image to share.
 * Shown by the After step; the step screen around it supplies the title and the pinned main action.
 *
 * `date`: when the After check was measured (the date line and the shared summary).
 * `margin`: the kind of screen, for the phone's margin of error; null hides it (the demo's readings are simulated).
 */
@Composable
fun ResultsView(report: Report, before: Report? = null, hdr: Boolean, mode: SignalMode, tvName: String, date: Date = Date(),
                margin: PanelType? = null) {
    val app = LocalApp.current
    var showingCharts by rememberSaveable { mutableStateOf(false) }
    val marginDE = margin?.let { app.profiles.marginDE(it) }
    val headline = if (before == null) "Your picture, measured." else {
        val now = Analysis.greyAverage(report, hdr)
        val was = Analysis.greyAverage(before, hdr)
        if (now.isFinite() && was.isFinite() && now > was + 0.3) "Not quite there yet." else "A more natural picture."
    }

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        // The report: the headline, each score on its gauge, the white point and the colours.
        ReportPanel {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(if (before != null) "BEFORE → AFTER" else "MEASURED", style = Type.badge.copy(letterSpacing = 0.8.sp),
                    color = Theme.accent, modifier = Modifier.alignByBaseline())
                Spacer(Modifier.weight(1f))
                // The screen's name and format are in the step's header, just above.
                Text(dayText(date), style = Type.small, color = Theme.textSecondary, modifier = Modifier.alignByBaseline())
            }
            Text(headline, style = Type.pageTitle)
            ReportHero(report = report, hdr = hdr, before = before, margin = marginDE)
        }

        ResultWarnings(warnings = report.warnings)

        Row(Modifier.fillMaxWidth().defaultMinSize(minHeight = 44.dp), horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically) {
            IconLinkButton("Grey by grey", Icons.AutoMirrored.Outlined.ShowChart, style = Type.callout14) { showingCharts = true }
            Spacer(Modifier.weight(1f))
            ShareResultsButton(report = report, before = before, hdr = hdr, mode = mode, tvName = tvName, date = date, margin = marginDE)
        }
        ScoreInfo(margin = margin)
    }

    if (showingCharts) {
        // "Grey by grey", over the step screen (the iPhone app pushes it).
        Dialog(onDismissRequest = { showingCharts = false },
            properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
            Screen(title = "Grey by grey", onBack = { showingCharts = false }) {
                ResultsChartsView(report = report, before = before, hdr = hdr, mode = mode, tvName = tvName)
            }
        }
    }
}

/**
 * "Share": draws the summary card (393 x 660 at 3x, like the iPhone app's image) into a picture, saves it as a
 * PNG in the shared folder and opens the share sheet. The card is only composed while the image is made,
 * and never shown on screen.
 */
@Composable
private fun ShareResultsButton(report: Report, before: Report?, hdr: Boolean, mode: SignalMode, tvName: String, date: Date,
                               margin: Double?) {
    val context = LocalContext.current
    val layer = rememberGraphicsLayer()
    var sharing by remember { mutableStateOf(false) }
    var recorded by remember { mutableStateOf(false) }

    Box(contentAlignment = Alignment.Center) {
        IconLinkButton("Share", Icons.Outlined.Share, style = Type.callout14, enabled = !sharing) {
            recorded = false
            sharing = true
        }
        if (sharing) {
            // Takes no room and draws nothing on screen: its drawing goes into `layer` only.
            Box(Modifier.size(0.dp).clearAndSetSemantics { }) {
                CompositionLocalProvider(LocalDensity provides Density(3f, 1f)) {
                    Box(
                        Modifier.requiredSize(393.dp, 660.dp).drawWithContent {
                            layer.record { this@drawWithContent.drawContent() }
                            recorded = true
                        },
                    ) {
                        ShareSummaryCard(report = report, before = before, hdr = hdr, mode = mode, tvName = tvName, date = date,
                            margin = margin)
                    }
                }
            }
        }
    }

    LaunchedEffect(sharing) {
        if (!sharing) return@LaunchedEffect
        try {
            // Wait until the card has been drawn once.
            val drawn = withTimeoutOrNull(4000) { snapshotFlow { recorded }.first { it } }
            if (drawn != null) {
                val image = layer.toImageBitmap()
                val file = writeSharePng(context, image, fileName(tvName) + " - calibration results.png")
                if (file != null) shareFile(context, file, "image/png", title = "$tvName · calibration results")
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // The picture couldn't be made on this phone: there is nothing to share.
        } finally {
            recorded = false
            sharing = false
        }
    }
}

private fun fileName(name: String): String = name.replace(Regex("[/\\\\:*?\"<>|]"), "-").trim().ifEmpty { "TV" }

private suspend fun writeSharePng(context: Context, image: ImageBitmap, name: String): File? = withContext(Dispatchers.IO) {
    runCatching {
        val got = image.asAndroidBitmap()
        // The snapshot can live on the graphics chip: bring it into memory before writing it out.
        val bitmap = if (got.config == Bitmap.Config.HARDWARE) got.copy(Bitmap.Config.ARGB_8888, false) else got
        val file = File(sharedDir(context), name)
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        file
    }.getOrNull()
}

// Charts

/**
 * "Your picture, in detail": the greyscale and colour charts, opened from ResultsView. This is the page's
 * scrolling content; whatever shows it supplies the "Grey by grey" title bar (a Screen or a Sheet).
 */
@Composable
fun ResultsChartsView(report: Report, before: Report? = null, hdr: Boolean, mode: SignalMode, tvName: String) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).navigationBarsPadding().padding(horizontal = 20.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(tvName, style = Type.bodyStrong, modifier = Modifier.weight(1f))
            ModeBadge(mode)
        }
        ResultCharts(report = report, hdr = hdr, before = before)
        ResultWarnings(warnings = report.warnings)
    }
}

// Shareable summary

/**
 * The image people share: the screen, the format and the date, then the same report as the results
 * (scores on their gauges, the white point, the colours), drawn once with no animation. Fills the space it
 * is given (the shared image is 393 x 660). `margin`: the phone's margin of error, in dE.
 */
@Composable
fun ShareSummaryCard(report: Report, before: Report? = null, hdr: Boolean, mode: SignalMode, tvName: String, date: Date = Date(),
                     margin: Double? = null) {
    val shape = RoundedCornerShape(24.dp)
    Column(
        Modifier.fillMaxSize().background(Theme.background, shape).background(Theme.tealGradient, shape)
            .border(1.dp, Theme.hairline, shape).padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("TV Calibrator", style = Type.bodyStrong)
            Spacer(Modifier.weight(1f))
            ModeBadge(mode)
        }
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            FitText(text = tvName, style = Type.display.copy(fontSize = 30.sp, lineHeight = 36.sp), minScale = 0.6f)
            Text((if (before != null) "Before → after · " else "Measured · ") + longDayText(date), style = Type.caption,
                color = Theme.textSecondary)
        }
        ReportHero(report = report, hdr = hdr, before = before, margin = margin, animated = false)
        Spacer(Modifier.weight(1f))
        Row(Modifier.fillMaxWidth()) {
            Text("TV Calibrator for Android", style = Type.callout14, color = Theme.accent, modifier = Modifier.alignByBaseline())
            Spacer(Modifier.weight(1f))
            Text("Measured with a phone", style = Type.tiny, color = Theme.textSecondary, modifier = Modifier.alignByBaseline())
        }
    }
}

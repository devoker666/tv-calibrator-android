package app.tvcal.android.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Remove
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.UnfoldMore
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.tvcal.android.Chime
import app.tvcal.android.measure.GuidedController
import app.tvcal.android.measure.SweepRunner
import app.tvcal.android.storage.Brand
import app.tvcal.android.storage.GamutCheck
import app.tvcal.android.storage.GuideStep
import app.tvcal.android.storage.Multipoint
import app.tvcal.kit.Analysis
import app.tvcal.kit.ColourMenu
import app.tvcal.kit.LiveReading
import app.tvcal.kit.Patterns
import app.tvcal.kit.PointFinder
import app.tvcal.kit.clamp
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

// The live guided steps, following the iPhone app's (Views/LiveSteps.swift): the white balance at the bright
// end, the dark end and each fine-tune grey, the six colours one at a time, and the point finder. Each one
// reads the pattern on the TV continuously and shows how far off it is.

enum class WBKind { GAIN, OFFSET, FINE }

enum class TipKind { TODO, OK, DONE, LIMIT }

/** Digits that don't jump about as a number changes. */
private fun TextStyle.tabular(): TextStyle = copy(fontFeatureSettings = "tnum")

/** 16 semibold: the name of a bar ("Red", "Saturation"). */
private val barLabel = Type.headline.copy(fontSize = 16.sp, lineHeight = 21.sp)

/** "RED" -> "Red". */
private fun String.capitalised(): String = lowercase().replaceFirstChar { it.uppercase() }

/** "This TV's readings wobble…" and "Average of 5 readings · latest 42.1 cd/m²  [Restart]". */
@Composable
fun AverageLine(reading: LiveReading, restart: () -> Unit) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        if (reading.jitter >= 0.004) {
            Text("This TV's readings wobble about ±${fmt(reading.jitter * 100)}%, so the bars show an average.",
                style = Type.small, color = Theme.textSecondary)
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                "Average of ${reading.averaged} reading${if (reading.averaged == 1) "" else "s"}" +
                    (if (reading.averaged < reading.need) " (needs ${reading.need} to call it steady)" else "") +
                    " · latest ${fmt(reading.latestY, if (reading.latestY < 10) 2 else 1)} cd/m²",
                style = Type.small.tabular(), color = Theme.textSecondary, modifier = Modifier.weight(1f),
            )
            // Use after changing a setting, to see its effect sooner.
            LinkButton("Restart", style = Type.captionStrong, onClick = restart)
        }
    }
}

/** The step's tips, each one a `TipRow` (to do, on target, at the TV's limit). */
@Composable
fun TipList(tips: List<Pair<String, TipKind>>) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        for ((text, kind) in tips) {
            TipRow(tone = tipTone(kind), text = text)
        }
    }
}

private fun tipTone(kind: TipKind): TipTone = when (kind) {
    TipKind.TODO -> TipTone.TODO
    TipKind.OK, TipKind.DONE -> TipTone.OK
    TipKind.LIMIT -> TipTone.LIMIT
}

// Shared parts of the live steps

/** A big signed reading with a true minus sign: "+3.2%", "−2.1". One decimal below 10, none above. */
private fun bigSigned(v: Double?, suffix: String = ""): String {
    if (v == null || !v.isFinite()) return "–"
    val digits = if (abs(v) < 9.95) 1 else 0
    return signed(v, digits).replace("-", "−") + suffix
}

/**
 * The success chime for one setting: told about every new value after the first one shown (the reading
 * that was already there when the bar appeared doesn't count).
 */
@Composable
private fun ChimeOnTarget(key: String?, value: Double?, tolerance: Double) {
    val first = remember(key) { booleanArrayOf(true) }
    LaunchedEffect(key, value) {
        if (first[0]) first[0] = false
        else Chime.observe(key, value != null && abs(value) <= tolerance)
    }
}

/** One channel of the white balance: "Red  +3.2%" over a centred bar with a green tolerance zone. */
@Composable
private fun ChannelBalanceRow(
    label: String,
    value: Double?,              // fraction, e.g. 0.032 = 3.2% too much
    colour: Color,
    fullScale: Double = 0.05,    // this much fills half the bar
    tolerance: Double = 0.012,
    /** Names this setting for the success chime (Chime); null: no chime. */
    chime: String? = null,
) {
    val ok = value != null && abs(value) <= tolerance
    ChimeOnTarget(chime, value, tolerance)
    Column(
        Modifier.fillMaxWidth().clearAndSetSemantics {
            contentDescription = label
            stateDescription = if (ok) "On target" else bigSigned(value?.let { it * 100 }, " percent")
        },
        verticalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(label, style = barLabel, maxLines = 1)
            Spacer(Modifier.weight(1f))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (ok) {
                    Icon(Icons.Outlined.Check, contentDescription = null, tint = Theme.green, modifier = Modifier.size(36.dp))
                }
                FitText(text = bigSigned(value?.let { it * 100 }, "%"), style = Type.reading(38).copy(letterSpacing = (-1).sp),
                    colour = if (ok) Theme.green else Color.White, minScale = 0.6f)
            }
        }
        CentredTrack(value = value, colour = colour, fullScale = fullScale, tolerance = tolerance, ok = ok)
    }
}

/**
 * The centred track: the white target line in the middle, the green tolerance zone around it, and the
 * channel's amount growing left (too little) or right (too much).
 */
@Composable
private fun CentredTrack(value: Double?, colour: Color, fullScale: Double, tolerance: Double, ok: Boolean) {
    val v = value?.takeIf { it.isFinite() }
    Canvas(Modifier.fillMaxWidth().height(20.dp).clip(RoundedCornerShape(6.dp))) {
        val d = 1.dp.toPx()
        val w = size.width
        val mid = w / 2
        val zone = min(w, max(4 * d, (tolerance / fullScale).toFloat() * mid * 2))
        val off = clamp((v ?: 0.0) / fullScale, -1.0, 1.0).toFloat() * mid
        val top = (size.height - 10 * d) / 2
        drawRect(Color.White.copy(alpha = 0.07f))
        drawRect(Theme.green.copy(alpha = 0.16f), topLeft = Offset(mid - zone / 2, 0f), size = Size(zone, size.height))
        if (v != null) {
            if (ok) {
                drawRoundRect(Theme.green, topLeft = Offset(mid - 4 * d, top), size = Size(8 * d, 10 * d),
                    cornerRadius = CornerRadius(4 * d))
            } else {
                drawRoundRect(colour, topLeft = Offset(if (off < 0) mid + off else mid, top),
                    size = Size(max(abs(off), 4 * d), 10 * d), cornerRadius = CornerRadius(4 * d))
            }
        }
        drawRect(Color.White, topLeft = Offset(mid - d, 0f), size = Size(2 * d, size.height))
    }
}

/**
 * One colour-menu control, drawn like the white balance bars: "Saturation  +3.1" over a centred track.
 * The centre line is the target; the bar grows right when it's too much (lower it) and left when it's too
 * little (raise it). Under it, what to do: "Too strong: lower it".
 */
@Composable
private fun ColourControlRow(
    label: String,
    value: Double?,              // signed error: + too much, − too little
    colour: Color,
    fullScale: Double,           // this much fills half the track
    tolerance: Double,
    caption: String? = null,
    /** Names this setting for the success chime (Chime); null: no chime. */
    chime: String? = null,
) {
    val ok = value != null && abs(value) <= tolerance
    ChimeOnTarget(chime, value, tolerance)
    Column(
        Modifier.fillMaxWidth().clearAndSetSemantics {
            contentDescription = label
            stateDescription = if (ok) "On target" else (caption ?: bigSigned(value))
        },
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(label, style = barLabel, maxLines = 1)
            Spacer(Modifier.weight(1f))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (ok) {
                    Icon(Icons.Outlined.Check, contentDescription = null, tint = Theme.green, modifier = Modifier.size(26.dp))
                }
                FitText(text = bigSigned(value), style = Type.reading(30).copy(letterSpacing = (-1).sp),
                    colour = if (ok) Theme.green else Color.White, minScale = 0.6f)
            }
        }
        CentredTrack(value = value, colour = colour, fullScale = fullScale, tolerance = tolerance, ok = ok)
        if (caption != null && !ok && value != null) {
            Text(caption, style = Type.small, color = Theme.textSecondary)
        }
    }
}

/** Demo TVs: what the readings are, in place of the video to play. */
@Composable
private fun DemoNote() {
    Card(hero = true) {
        Text("Demo · simulated readings", style = Type.captionStrong, color = Theme.accent)
        Text("Try the remote buttons below.", style = Type.small, color = Theme.textSecondary)
    }
}

/** Shown until the first reading arrives. */
@Composable
private fun WaitingForReading() {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        CircularProgressIndicator(Modifier.size(20.dp), color = Theme.tealBright, strokeWidth = 2.dp)
        Text("Start the video on the TV: readings appear as soon as the camera sees it.", style = Type.caption,
            color = Theme.textSecondary, modifier = Modifier.weight(1f))
    }
}

/** The finder's suggestions (grey id -> TV control), worked out again only when the finder's data changes. */
@Composable
private fun rememberSuggestions(guided: GuidedController): Map<String, Int> =
    remember(guided.state.finder, guided.hdr, guided.grid) { guided.suggestions }

// 3, 4 + fine-tune: live white balance

private const val stillText = "The bars haven't moved for a minute. If you've been adjusting, it may be the wrong control: " +
    "try the one a step above or below, and when you find it, pick it under “The control that moves this grey”."

/** Where the bars were when they last moved (fine-tune), and when that was (System.nanoTime). */
private class Still(val qR: Double, val qB: Double, val since: Long) {
    val seconds: Double get() = (System.nanoTime() - since) / 1e9
}

/** The live white-balance step: gain (bright end), offset (dark end) or one fine-tune point. `pid` is the patch id. */
@Composable
fun WhiteBalanceStep(guided: GuidedController, kind: WBKind, pid: String) {
    var still by remember { mutableStateOf<Still?>(null) }
    val brand = guided.tv.brand
    val suggestion = if (kind == WBKind.FINE) rememberSuggestions(guided)[pid] else null
    val patch = remember(guided.hdr, pid) { Patterns.patch(guided.hdr, pid) }

    fun nextGrey(after: String): String? {
        val f = guided.plan.fine
        val i = f.indexOf(after)
        return if (i >= 0 && i + 1 < f.size) f[i + 1] else null
    }

    // Moves on. The step is marked done only when it was on target and steady (or at the TV's limit).
    // Fine-tune works out the grey at call time: the pinned button can outlive this view.
    fun next(done: Boolean) {
        when (kind) {
            WBKind.GAIN -> guided.go(GuideStep.DARK, markDone = if (done) GuideStep.BRIGHT else null)
            WBKind.OFFSET -> guided.go(GuideStep.CHECK, markDone = if (done) GuideStep.DARK else null)
            WBKind.FINE -> {
                val cur = guided.progress.finePid ?: guided.plan.fine[0]
                val n = nextGrey(cur)
                if (n != null) {
                    guided.setFinePid(n)
                    guided.showLive(n)
                } else {
                    guided.go(GuideStep.CHECK)
                }
            }
        }
    }

    // "10% grey", "50% grey (92 nits)", "100 nits".
    val greyName = shortName(patch?.name ?: pid).replaceFirst("%", "% grey")

    // What to adjust: "Adjust Red and Blue Gain".
    val instructions = when (kind) {
        WBKind.GAIN -> "Adjust Red and Blue ${brand.gainName}"
        WBKind.OFFSET -> "Adjust Red and Blue ${brand.offsetName}"
        WBKind.FINE -> if (suggestion != null) "Adjust Red and Blue on the $suggestion% control"
        else "Adjust Red and Blue on the control nearest this grey"
    }

    val whereText = if (kind == WBKind.FINE) brand.whiteBalancePath.replace(" (set it to 2 Point)", "") + " › 10 or 20 Point"
    else brand.whiteBalancePath

    val nextTitle = when (kind) {
        WBKind.GAIN -> "Next: dark end"
        WBKind.OFFSET -> "Next: check"
        WBKind.FINE -> if (nextGrey(pid) != null) "Next grey" else "Back to the check"
    }

    // The reading, when it's for the pattern on screen.
    val reading = guided.live.reading
    val valid = reading?.takeIf { it.mismatch == null }

    // The success chime's name for one channel of this step: per TV, format, step and grey.
    fun chimeKey(channel: String): String = "${guided.tv.id}|${guided.mode.raw}|${kind.name.lowercase()}|$pid|$channel"

    PinnedAction(nextTitle) { next(done = guided.live.reading?.steady ?: false) }
    LaunchedEffect(pid) { guided.showLive(pid) }
    // Fine-tune: notice when the bars haven't moved for a minute (maybe the wrong control).
    LaunchedEffect(reading?.qR) {
        if (kind != WBKind.FINE) return@LaunchedEffect
        val r = guided.live.reading ?: return@LaunchedEffect
        val qR = r.qR ?: return@LaunchedEffect
        val qB = r.qB ?: return@LaunchedEffect
        val s = still
        if (s != null && abs(s.qR - qR) <= 0.006 && abs(s.qB - qB) <= 0.006) return@LaunchedEffect
        still = Still(qR, qB, System.nanoTime())
    }

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        // The instruction, then the white-point target, big: the dot has to land in the centre ring. Then the
        // video to play (the grey's details when fine-tuning).
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (kind == WBKind.FINE) {
                Eyebrow("Fine-tune $greyName")
            }
            Text(instructions, style = Type.stepTitle)
            Text("Until both bars sit on the line. Leave Green alone.", style = Type.caption, color = Theme.textSecondary)
        }
        if (valid != null) {
            BigWhiteTarget(valid)
        }
        if (guided.tv.isDemo) {
            DemoNote()
        } else {
            val file = guided.file(pid)
            if (file != null) {
                PlayFileCard(file = file, mode = guided.mode, compact = true, patch = patch)
            }
        }

        // The live bars.
        val error = guided.live.error
        if (error != null) {
            TipRow(tone = TipTone.LIMIT, text = error)
        }
        if (reading != null) {
            val mismatch = reading.mismatch
            if (mismatch != null) {
                TipRow(tone = TipTone.LIMIT, text = "$mismatch Is the right file playing, with the camera pointed at the centre?")
            } else {
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    ChannelBalanceRow(label = "Red", value = reading.qR, colour = Theme.red, chime = chimeKey("R"))
                    ChannelBalanceRow(label = "Blue", value = reading.qB, colour = Theme.blue, chime = chimeKey("B"))
                    BalanceScaleLabels()
                }
                // Fine-tune: the bars haven't moved for a minute, so it may be the wrong control.
                val s = still
                if (kind == WBKind.FINE && !reading.ok && s != null && s.seconds > 60) {
                    TipRow(tone = TipTone.LIMIT, text = stillText)
                }
            }
        } else {
            WaitingForReading()
        }

        if (guided.tv.isDemo) {
            val controls = when (kind) {
                WBKind.GAIN -> listOf("Red ${brand.gainName}" to "gain:R", "Blue ${brand.gainName}" to "gain:B")
                WBKind.OFFSET -> listOf("Red ${brand.offsetName}" to "offset:R", "Blue ${brand.offsetName}" to "offset:B")
                WBKind.FINE -> {
                    val p = suggestion ?: Math.round(patch?.percent ?: 50.0).toInt()
                    listOf("Red $p%" to "p20:R:$p", "Blue $p%" to "p20:B:$p")
                }
            }
            Box(Modifier.padding(top = 4.dp)) {
                DemoRemote(guided, controls)
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
            LinkButton("Can't get closer") {
                guided.markLimit(if (kind == WBKind.GAIN) "bright" else if (kind == WBKind.OFFSET) "dark" else "fine:$pid")
                next(done = true)
            }
            if (kind == WBKind.FINE && nextGrey(pid) != null) {
                LinkButton("Back to the check") { guided.go(GuideStep.CHECK) }
            }
        }
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("TV menu: $whereText", style = Type.small, color = Theme.textSecondary)
            if (valid != null) {
                AverageLine(valid) { guided.live.restartAverage() }
            }
        }
    }
}

/**
 * The white balance in words, one tip per channel with a click count: "Red is 3% too strong: lower Red Gain
 * about 4 clicks, then watch the bar." As in the iPhone app, the step itself shows the bars and not these
 * tips; they are kept so the two apps word things the same wherever tips are listed.
 */
internal fun whiteBalanceTips(r: LiveReading, kind: WBKind, brand: Brand, suggestion: Int?, stillSeconds: Double?): List<Pair<String, TipKind>> {
    if (r.steady) return listOf("Both channels are on target. Keep these TV settings." to TipKind.DONE)
    val out = arrayListOf(whiteBalanceTip("Red", r.qR ?: 0.0, kind, brand, suggestion),
        whiteBalanceTip("Blue", r.qB ?: 0.0, kind, brand, suggestion))
    if (kind == WBKind.FINE && !r.ok && stillSeconds != null && stillSeconds > 60) {
        out.add(stillText to TipKind.LIMIT)
    }
    return out
}

internal fun whiteBalanceTip(name: String, e: Double, kind: WBKind, brand: Brand, suggestion: Int?): Pair<String, TipKind> {
    if (abs(e) <= 0.012) return "$name is on target" to TipKind.OK
    val clicks = if (e.isFinite()) clamp(Math.round(abs(e) / 0.008).toInt(), 1, 10) else 1
    val control = when (kind) {
        WBKind.GAIN -> "$name ${brand.gainName}"
        WBKind.OFFSET -> "$name ${brand.offsetName}"
        WBKind.FINE -> if (suggestion != null) "$name on the $suggestion% control" else "$name on the multipoint control"
    }
    return ("$name is ${fmt(abs(e) * 100, 0)}% ${if (e > 0) "too strong" else "too weak"}: " +
        "${if (e > 0) "lower" else "raise"} $control about $clicks click${if (clicks > 1) "s" else ""}, then watch the bar.") to TipKind.TODO
}

/**
 * The white-point target, as big as the screen allows: where the grey is now (the dot) against D65 (the
 * centre). The main thing to watch while adjusting.
 */
@Composable
private fun BigWhiteTarget(reading: LiveReading) {
    // Beside its message, so the Red and Blue bars below still fit on screen.
    Row(
        Modifier.fillMaxWidth().padding(vertical = 4.dp).clearAndSetSemantics {
            contentDescription = "White point target"
            stateDescription = if (reading.steady) "On target" else "dE ${fmt(reading.de, 1)} from D65"
        },
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        WhiteTarget(modifier = Modifier.size(150.dp), uv = reading.uv, d65 = reading.d65uv, ok = reading.ok)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                if (reading.steady) "On target" else if (reading.ok) "In the ring. Hold still…" else "Bring the dot into the ring",
                style = Type.bodyStrong, color = if (reading.ok) Theme.green else Color.White,
            )
            Text("dE ${fmt(reading.de, 1)} from D65", style = Type.small.tabular(), color = Theme.textSecondary)
        }
    }
}

// 6. Colours, one at a time

/** One of the six colours: yellow ring when it's the one on screen, a check when done, a minus at the TV's limit. */
@Composable
private fun RowScope.ColourChip(id: String, selected: Boolean, done: Boolean, limit: Boolean, action: () -> Unit) {
    val c = Theme.swatch(id)
    val name = id.capitalised()
    Column(
        Modifier.weight(1f)
            .selectable(selected = selected, interactionSource = remember { MutableInteractionSource() }, indication = null,
                role = Role.Tab, onClick = action)
            .semantics { contentDescription = name + (if (limit) ", as close as this TV gets" else if (done) ", done" else "") },
        verticalArrangement = Arrangement.spacedBy(5.dp), horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier.size(32.dp).background(if (selected) c.copy(alpha = 0.15f) else Theme.card, CircleShape)
                .border(1.5.dp, if (selected) Theme.accent else c, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            if (done) {
                Icon(if (limit) Icons.Outlined.Remove else Icons.Outlined.Check, contentDescription = null, tint = c,
                    modifier = Modifier.size(14.dp))
            } else {
                Box(Modifier.size(5.dp).background(c, CircleShape))
            }
        }
        Text(name, style = Type.micro, color = if (selected) Color.White else Theme.textSecondary, maxLines = 1, softWrap = false,
            modifier = Modifier.clearAndSetSemantics { })
    }
}

@Composable
fun ColoursStep(guided: GuidedController) {
    if (!guided.tv.colourMenuKnown && !guided.tv.isDemo) {
        MenuQuestionCard(tv = guided.tv, colours = true)
    } else {
        ColoursLive(guided)
    }
}

@Composable
private fun ColoursLive(guided: GuidedController) {
    // "Next colour" was tapped before this colour got on target: ask whether it's as close as it gets.
    var unfinished by remember { mutableStateOf<String?>(null) }

    fun current(): String =
        guided.progress.colour ?: Patterns.colourIDs.firstOrNull { it !in guided.progress.colours } ?: "RED"

    fun show() {
        if (guided.progress.step == GuideStep.COLOURS) guided.showLive(current())
    }

    val cur = current()
    val name = cur.capitalised()
    val cms = guided.tv.colourMenu
    val demo = guided.tv.isDemo
    // Every other colour is already done.
    val isLastColour = Patterns.colourIDs.all { it == cur || it in guided.progress.colours }

    PinnedAction(if (isLastColour) "Finish colours" else "Next colour") {
        // Worked out at tap time: the pinned button can outlive this colour.
        val c = current()
        val r = guided.live.reading
        val onTarget = (r?.id == c && (r?.steady ?: false)) || guided.tv.colourMenu == ColourMenu.OFF
        if (onTarget) {
            guided.finishColour(c, done = true)
            show()
        } else {
            unfinished = c
        }
    }
    LaunchedEffect(Unit) { show() }

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (demo) DemoNote()
        Text("Bring $name onto its ring", style = Type.stepTitle)
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
            for (c in Patterns.colourIDs) {
                val done = c in guided.progress.colours
                ColourChip(id = c, selected = c == cur, done = done, limit = done && c in guided.progress.limits) {
                    guided.setColour(c)
                    guided.showLive(c)
                }
            }
        }
        val before = guided.latestBefore
        if (before == null) {
            TipRow(tone = TipTone.LIMIT, text = "Run the Before check first, so brightness can be judged against this TV's own white.")
        } else if (!demo) {
            val note = remember(before, guided.hdr, guided.mode, guided.tv.brand) {
                GamutCheck.note(Analysis.analyse(before, guided.hdr), guided.mode, guided.tv.brand)
            }
            if (note != null) {
                TipRow(tone = TipTone.LIMIT, text = note)
            }
        }
        if (!demo) {
            val file = guided.file(cur)
            if (file != null) PlayFileCard(file = file, mode = guided.mode)
        }
        ColourLiveView(guided, cur)
        if (demo && cms != ColourMenu.OFF) {
            val n = guided.tv.brand.cmsNames
            DemoRemote(guided,
                if (cms == ColourMenu.RGB_SLIDERS) listOf("$name Red" to "cms:$cur:R", "$name Green" to "cms:$cur:G", "$name Blue" to "cms:$cur:B")
                else listOf("$name ${n.hue}" to "hsl:$cur:hue", "$name ${n.saturation}" to "hsl:$cur:sat", "$name ${n.brightness}" to "hsl:$cur:lum"))
        }
        LinkButton("Can't get closer") {
            val c = current()
            guided.markLimit(c)
            guided.finishColour(c, done = true)
            show()
        }
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (cms == ColourMenu.OFF) {
                Text("No colour controls are set for this TV: just check the colours, or choose its colour menu in Screen settings.",
                    style = Type.small, color = Theme.textSecondary)
            }
            Text("TV menu: ${guided.tv.brand.colourMenuPath} › $name", style = Type.small, color = Theme.textSecondary)
        }
    }

    val asked = unfinished
    if (asked != null) {
        AlertDialog(
            onDismissRequest = { unfinished = null },
            containerColor = Theme.surface,
            title = { Text("${asked.capitalised()} isn't on target yet", style = Type.headline) },
            text = {
                Text("If the sliders have stopped bringing the dot closer to its ring, the TV has reached its limit for this " +
                    "colour. That's common, and the app will note it in your results.", style = Type.caption, color = Theme.textSecondary)
            },
            confirmButton = {
                LinkButton("Move on: it's as close as this TV gets") {
                    unfinished?.let { c ->
                        guided.markLimit(c)
                        guided.finishColour(c, done = true)
                        show()
                    }
                    unfinished = null
                }
            },
            dismissButton = {
                LinkButton("Keep adjusting", colour = Color.White) { unfinished = null }
            },
        )
    }
}

@Composable
private fun ColourLiveView(guided: GuidedController, cur: String) {
    val error = guided.live.error
    if (error != null) {
        TipRow(tone = TipTone.LIMIT, text = error)
    }
    val r = guided.live.reading
    if (r != null && r.id == cur) {
        val mismatch = r.mismatch
        if (mismatch != null) {
            TipRow(tone = TipTone.LIMIT, text = "$mismatch Is the right file playing, with the camera pointed at the centre?")
        } else {
            val t = r.tuv
            if (t != null) {
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp),
                    horizontalAlignment = Alignment.CenterHorizontally) {
                    GamutChart(modifier = Modifier.heightIn(max = 220.dp),
                        dots = listOf(GamutChart.Dot(id = cur, uv = r.uv, target = t, de = r.de)), hdr = guided.hdr)
                    Text("Ring: target · dot: now · dE ${fmt(r.de, 1)}", style = Type.small.tabular(), color = Theme.textSecondary)
                }
            }
            ColourControlRows(guided, r, cur)
            AverageLine(r) { guided.live.restartAverage() }
            TipList(colourTips(r, cur, guided.tv.colourMenu))
        }
    } else {
        WaitingForReading()
    }
}

@Composable
private fun ColourControlRows(guided: GuidedController, r: LiveReading, cur: String) {
    val colour = Theme.swatch(cur)

    // The success chime's name for one control of one colour: per TV, format, colour and control.
    fun chimeKey(control: String): String = "${guided.tv.id}|${guided.mode.raw}|colour|$cur|$control"

    if (guided.tv.colourMenu == ColourMenu.RGB_SLIDERS) {
        val h = r.rgbHint
        val stuck = r.outOfReach?.channels ?: emptyList()
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            listOf("Red", "Green", "Blue").forEachIndexed { j, label ->
                // The hint says how far to move the slider (+ raise); drawn as the error (+ too much).
                val v: Double? = if (h == null || listOf("R", "G", "B")[j] in stuck) null else -h[j] * 100
                ColourControlRow(label = label, value = v, colour = colour, fullScale = 20.0, tolerance = 3.0,
                    caption = v?.let { if (it > 0) "Too much: lower it" else "Too little: raise it" }, chime = chimeKey(label))
            }
            BalanceScaleLabels()
        }
        if (r.rgbApprox) {
            Text("Estimated: the Before check didn't get all three primaries.", style = Type.small, color = Theme.textSecondary)
        }
    } else {
        val n = guided.tv.brand.cmsNames
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            ColourControlRow(label = n.hue, value = r.hue, colour = colour, fullScale = 10.0, tolerance = 2.0,
                caption = "Leans toward ${r.toward?.capitalised() ?: "a neighbour"}: move ${n.hue} a click and keep going the way that shrinks the bar",
                chime = chimeKey("hue"))
            ColourControlRow(label = n.saturation, value = r.sat, colour = colour, fullScale = 15.0, tolerance = 3.0,
                caption = if ((r.sat ?: 0.0) > 0) "Too strong: lower ${n.saturation}" else "Too weak: raise ${n.saturation}",
                chime = chimeKey("sat"))
            ColourControlRow(label = n.brightness, value = r.lum, colour = colour, fullScale = 25.0, tolerance = 5.0,
                caption = if ((r.lum ?: 0.0) > 0) "Too bright: lower ${n.brightness}" else "Too dim: raise ${n.brightness}",
                chime = chimeKey("lum"))
            BalanceScaleLabels()
        }
    }
}

private fun colourTips(d: LiveReading, cur: String, cms: ColourMenu): List<Pair<String, TipKind>> {
    val name = cur.capitalised()
    if (d.steady) return listOf("$name is on target. Nice." to TipKind.DONE)
    val t = ArrayList<Pair<String, TipKind>>()
    when (cms) {
        ColourMenu.OFF -> return listOf("Nothing to adjust on this TV; just note the numbers." to TipKind.OK)
        ColourMenu.HSL -> {}                        // each bar says what to do
        ColourMenu.RGB_SLIDERS -> {
            if (d.rgbHint == null) {
                return listOf("Run the Before check first: the Red/Green/Blue hints need this TV's white as a reference." to TipKind.TODO)
            }
            val names = listOf("Red", "Green", "Blue")
            val stuck = (d.outOfReach?.channels ?: emptyList()).map { listOf("R", "G", "B").indexOf(it) }.filter { it >= 0 }
            val o = d.outOfReach                    // otherwise each bar says what to do
            if (o != null) {
                val others = listOf(0, 1, 2).filter { it !in stuck }.joinToString(" and ") { names[it].lowercase() }
                t.add(("**Out of reach:** to match exactly, $name would need ${stuck.joinToString(" and ") { names[it] }} below zero. " +
                    "$name sits beyond what this TV's $others can mix, so that slider stops helping once it reaches zero. " +
                    "The best this colour can get is about **dE ${fmt(o.bestDE)}**. When you're there, use **Can't get closer**.") to TipKind.LIMIT)
            }
        }
    }
    if (t.isEmpty() && d.ok) t.add("Close enough - holding steady…" to TipKind.OK)
    return t
}

// Fine-tune (multipoint) and the point finder

/** Multipoint fine-tune: the point finder, then the per-point white balance. */
@Composable
fun FineStep(guided: GuidedController) {
    // Keeps the point finder on screen through its second measurement and its result page (where the
    // user is told to put the controls back), even though the finder's map is ready by then.
    var holdingFinder by remember { mutableStateOf(false) }

    if (!guided.tv.multipointKnown && !guided.tv.isDemo) {
        MenuQuestionCard(tv = guided.tv, colours = false)
    } else if (guided.tv.multipoint == Multipoint.NONE) {
        PinnedAction("Back to the check") { guided.go(GuideStep.CHECK) }
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Fine-tune", style = Type.stepTitle)
            Text("This TV has only 2-point white balance (Screen settings), so there's nothing to fine-tune beyond the bright and dark ends.",
                style = Type.body, color = Theme.textSecondary)
        }
    } else if (holdingFinder || (!guided.finderReady && !guided.finderSkipped)) {
        PointFinderView(guided, holding = holdingFinder, onHolding = { holdingFinder = it })
    } else {
        FineTuneView(guided)
    }
}

@Composable
fun FineTuneView(guided: GuidedController) {
    val cur = guided.progress.finePid ?: guided.plan.fine[0]
    val sugg = rememberSuggestions(guided)
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        key(cur) {
            WhiteBalanceStep(guided, kind = WBKind.FINE, pid = cur)
        }
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Eyebrow("Greys")
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(vertical = 1.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (pid in guided.plan.fine) {
                    val selected = pid == cur
                    val suggested = sugg[pid]
                    Text(
                        shortName(Patterns.patch(guided.hdr, pid)?.name ?: pid) +
                            (if (suggested != null) " → TV $suggested%" else "") +
                            (if (guided.state.finder.overrides[pid] != null) " ✓" else ""),
                        style = Type.caption, color = if (selected) Color.White else Theme.textSecondary,
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(if (selected) Theme.surface else Theme.card)
                            .border(if (selected) 1.5.dp else 1.dp, if (selected) Theme.accent else Theme.hairline, CircleShape)
                            .selectable(selected = selected, interactionSource = remember { MutableInteractionSource() },
                                indication = null, role = Role.Tab) {
                                guided.setFinePid(pid)
                                guided.showLive(pid)
                            }
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                    )
                }
            }
        }
        Card(spacing = 8.dp) {
            if (!guided.finderSkipped) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("The control that moves this grey", style = Type.bodyStrong, modifier = Modifier.weight(1f))
                    ControlPicker(guided, cur, measured = sugg[cur])
                }
                Text("If you pick one, it's remembered for this TV, and the suggestions for nearby greys adjust to match.",
                    style = Type.small, color = Theme.textSecondary)
                LinkButton("Run the point finder again", style = Type.captionStrong) { guided.resetFinder() }
            } else {
                Text("If the bars don't move, try the control one step lower or higher.", style = Type.small, color = Theme.textSecondary)
            }
        }
    }
}

/** The menu that picks which TV control moves the grey on screen: the measured one, or any of the TV's points. */
@Composable
private fun ControlPicker(guided: GuidedController, cur: String, measured: Int?) {
    var open by remember { mutableStateOf(false) }
    val selection = guided.state.finder.overrides[cur] ?: 0
    val measuredLabel = if (measured != null) "TV $measured% (measured)" else "Measured"
    fun label(v: Int): String = if (v == 0) measuredLabel else "TV $v%"
    Box {
        Row(
            Modifier.heightIn(min = 44.dp)
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, role = Role.DropdownList) { open = true }
                .semantics(mergeDescendants = true) { contentDescription = "The control that moves this grey" },
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(label(selection), style = Type.body, color = Theme.tealBright)
            Icon(Icons.Outlined.UnfoldMore, contentDescription = null, tint = Theme.tealBright, modifier = Modifier.size(16.dp))
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }, containerColor = Theme.surface) {
            for (v in listOf(0) + (guided.grid..100 step guided.grid)) {
                DropdownMenuItem(
                    text = { Text(label(v), style = Type.body) },
                    trailingIcon = if (v == selection) {
                        { Icon(Icons.Outlined.Check, contentDescription = "Selected", tint = Theme.tealBright, modifier = Modifier.size(18.dp)) }
                    } else null,
                    onClick = {
                        open = false
                        guided.setOverride(cur, if (v == 0) null else v)
                    },
                )
            }
        }
    }
}

private enum class FinderStatus { DONE, ACTIVE, WAITING }

/** One line of the point finder's progress: done (check), happening now (spinner) or still to come (clock). */
@Composable
private fun FinderStatusRow(text: String, state: FinderStatus) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(text, style = Type.body, color = if (state == FinderStatus.WAITING) Theme.textSecondary else Color.White,
            modifier = Modifier.weight(1f))
        Box(Modifier.size(20.dp), contentAlignment = Alignment.Center) {
            when (state) {
                FinderStatus.DONE -> Icon(Icons.Outlined.Check, contentDescription = "Done", tint = Theme.tealBright, modifier = Modifier.size(20.dp))
                FinderStatus.ACTIVE -> CircularProgressIndicator(Modifier.size(16.dp), color = Theme.tealBright, strokeWidth = 2.dp)
                FinderStatus.WAITING -> Icon(Icons.Outlined.Schedule, contentDescription = "Still to come", tint = Theme.tealBright,
                    modifier = Modifier.size(20.dp))
            }
        }
    }
}

/**
 * The point finder: measure the greys as they are, nudge four controls, measure again. `holding` is true from
 * the second measurement until the result page is left (it keeps this view on screen); `onHolding` sets it.
 */
@Composable
fun PointFinderView(guided: GuidedController, @Suppress("UNUSED_PARAMETER") holding: Boolean, onHolding: (Boolean) -> Unit) {
    var showingResult by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    val haveBase = guided.state.finder.base != null
    val running = guided.runner.running
    // 1: measure as it is, 2: nudge four controls, 3: measure again.
    val step = if (!haveBase) 1 else if (running) 3 else 2

    // The main action for the state on screen; none while measuring (Cancel is in the page).
    val pinnedTitle = when {
        showingResult -> "Fine-tune with these points"
        running -> null
        haveBase -> "I've made the four changes - measure"
        else -> "Measure (about 2½ minutes)"
    }
    PinnedAction(pinnedTitle) {
        if (showingResult) {
            showingResult = false
            onHolding(false)
            guided.go(GuideStep.FINE)
        } else if (guided.runner.running) {
            // measuring: nothing to do
        } else if (guided.state.finder.base != null) {
            onHolding(true)
            scope.launch {
                guided.measureFinder(nudged = true)
                if (guided.finderMap.size >= 2) showingResult = true else onHolding(false)
            }
        } else {
            scope.launch { guided.measureFinder(nudged = false) }
        }
    }

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (showingResult) {
            Text("Here's what each control moves", style = Type.stepTitle)
            Text("TV control → moves the grey at", style = Type.body, color = Theme.textSecondary)
            Card(spacing = 4.dp) {
                for (m in guided.finderMap) {
                    val shift = m.level - m.point
                    Box(Modifier.fillMaxWidth().heightIn(min = 52.dp).semantics(mergeDescendants = true) { },
                        contentAlignment = Alignment.CenterStart) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("${if (m.channel == "R") "Red" else if (m.channel == "B") "Blue" else "TV"} ${m.point}",
                                style = Type.body.copy(fontSize = 16.sp), modifier = Modifier.weight(1f).alignByBaseline())
                            Column(Modifier.alignByBaseline(), verticalArrangement = Arrangement.spacedBy(2.dp),
                                horizontalAlignment = Alignment.End) {
                                Text("→ ${fmt(m.level, 0)}%", style = Type.body.copy(fontSize = 17.sp), color = Theme.tealBright)
                                Text("Shift ${signed(shift, 0)}", style = Type.tiny, color = if (abs(shift) >= 5) Theme.limit else Theme.green)
                            }
                        }
                    }
                }
            }
            TipRow(tone = TipTone.TODO,
                text = "**Now put them back.** Set those four controls back to where they were (−10 each) before fine-tuning.")
        } else {
            Text(if (running) "Finding your TV's points" else "Find your TV's controls", style = Type.stepTitle)
            Card(hero = true) {
                Eyebrow("Optional · about 6 minutes")
                Text("Step $step of 3", style = Type.cardTitle.copy(letterSpacing = (-0.6).sp))
                when (step) {
                    1 -> Text(md("Measure the greys as they are. Tap Measure, then play **${guided.finderFile}** on the TV."),
                        style = Type.body)
                    2 -> {
                        Text("Nudge four controls in the multipoint menu, exactly as listed:", style = Type.body)
                        // One row per control: which one, which channel, how much.
                        Row(horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                for (n in PointFinder.nudges) Text("TV ${n.point}% control", style = Type.body)
                            }
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                for (n in PointFinder.nudges) {
                                    Text(if (n.channel == "R") "Red" else "Blue", style = Type.body, color = Theme.channel(n.channel))
                                }
                            }
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                for (n in PointFinder.nudges) Text("+${PointFinder.nudge}", style = Type.body)
                            }
                        }
                        Text("Then measure again with the same video. The app compares the two and finds each control.",
                            style = Type.caption, color = Theme.textSecondary)
                    }
                    else -> Text("Measure again with the same video. The app compares the two and finds each control.", style = Type.body)
                }
                Row(Modifier.fillMaxWidth().clearAndSetSemantics { }, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                    for (i in 1..3) {
                        Box(Modifier.weight(1f).height(6.dp).background(if (i <= step) Theme.tealBright else Theme.hairline, CircleShape))
                    }
                }
            }
            Text("A TV's “40%” control often moves a different grey. This finds where each one really acts.",
                style = Type.caption, color = Theme.textSecondary)
            val phase = guided.runner.phase
            if (phase is SweepRunner.Phase.Failed) {
                TipRow(tone = TipTone.LIMIT, text = phase.why)
            }
            if (running) {
                MeasuringCard(runner = guided.runner, file = guided.finderFile, mode = guided.mode)
            }
            Card(spacing = 0.dp) {
                FinderStatusRow("Measure the greys as they are",
                    if (haveBase) FinderStatus.DONE else if (running) FinderStatus.ACTIVE else FinderStatus.WAITING)
                FinderStatusRow("Nudge four controls (+${PointFinder.nudge} each)",
                    if (step == 3) FinderStatus.DONE else if (step == 2) FinderStatus.ACTIVE else FinderStatus.WAITING)
                FinderStatusRow("Measure again and find each control",
                    if (step == 3) FinderStatus.ACTIVE else FinderStatus.WAITING)
            }
            if (running) {
                SecondaryButton("Cancel") { guided.runner.cancel() }
            } else {
                LinkButton("Skip: fine-tune without it") { guided.skipFinder() }
            }
        }
    }
}

// Demo remote

/** Demo TVs only: − / + buttons that stand in for the TV's menus. `controls`: (label, key). */
@Composable
fun DemoRemote(guided: GuidedController, controls: List<Pair<String, String>>) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        for ((label, key) in controls) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(label, style = Type.body, modifier = Modifier.weight(1f))
                RemoteKey("−", "$label down") { guided.demoPress(mapOf(key to -1)) }
                RemoteKey("+", "$label up") { guided.demoPress(mapOf(key to 1)) }
            }
        }
    }
}

@Composable
private fun RemoteKey(symbol: String, accessibility: String, action: () -> Unit) {
    Box(
        Modifier.size(width = 48.dp, height = 44.dp)
            .clip(CircleShape)
            .background(Theme.surface)
            .border(1.dp, Theme.tealBright, CircleShape)
            .clickable(role = Role.Button, onClick = action)
            .semantics { contentDescription = accessibility },
        contentAlignment = Alignment.Center,
    ) {
        Text(symbol, style = Type.body.copy(fontSize = 24.sp, lineHeight = 28.sp), color = Theme.tealBright,
            modifier = Modifier.clearAndSetSemantics { })
    }
}

package app.tvcal.android.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.HelpOutline
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.Tv
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.tvcal.android.storage.Brand
import app.tvcal.android.storage.Multipoint
import app.tvcal.android.storage.PanelType
import app.tvcal.android.storage.TVRecord
import app.tvcal.kit.ColourMenu

/**
 * Add (or edit) a TV, one page at a time: name and brand, the kind of screen, then what its white-balance
 * and colour menus look like. Either menu can be "not sure": the app asks again at the step that needs it.
 *
 * It presents itself as a sheet: show it while adding or editing, and hide it in `onDismiss`.
 * `onAdded` runs with the new TV after it is saved (and after `onDismiss`).
 */
@Composable
fun TVSetupFlow(tv: TVRecord?, onAdded: (TVRecord) -> Unit = {}, onDismiss: () -> Unit) {
    val app = LocalApp.current
    var name by rememberSaveable { mutableStateOf(tv?.name ?: "") }
    var brand by rememberSaveable { mutableStateOf(tv?.brand ?: Brand.LG) }
    var multipoint by rememberSaveable { mutableStateOf(tv?.multipoint ?: Brand.LG.multipoint) }
    var multipointKnown by rememberSaveable { mutableStateOf(tv?.multipointKnown ?: false) }
    var colourMenu by rememberSaveable { mutableStateOf(tv?.colourMenu ?: Brand.LG.colourMenu) }
    var colourMenuKnown by rememberSaveable { mutableStateOf(tv?.colourMenuKnown ?: false) }
    var panel by rememberSaveable { mutableStateOf(tv?.panel ?: PanelType.UNKNOWN) }
    val trimmedName = name.trim()

    fun save() {
        val t = (tv ?: TVRecord(name = "")).copy(
            name = trimmedName, brand = brand, multipoint = multipoint, multipointKnown = multipointKnown,
            colourMenu = colourMenu, colourMenuKnown = colourMenuKnown, panel = panel,
        )
        if (tv == null) {
            app.add(t)
            onDismiss()
            onAdded(t)
        } else {
            app.update(t)
            onDismiss()
        }
    }

    val pages = listOf(
        WalkPage(
            title = "Which screen is this?",
            text = "You can change these details later.",
            extra = {
                NameAndBrand(name = name, onName = { name = it }, brand = brand, onBrand = { b ->
                    brand = b
                    if (!multipointKnown) multipoint = b.multipoint
                    if (!colourMenuKnown) colourMenu = b.colourMenu
                })
            },
        ),
        WalkPage(
            title = "What kind of screen is it?",
            text = "The camera reads each kind differently. The model name or the box usually says.",
            extra = { PanelChoice(selection = panel, onSelect = { panel = it }) },
        ),
        WalkPage(
            title = "Its white balance menu",
            text = "On the TV, open ${brand.whiteBalancePath}",
            extra = {
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    WalkArtPanel(height = 130.dp) { WhiteBalanceArt(points = multipoint.artPoints) }
                    MultipointChoice(brand = brand, selection = multipoint, known = multipointKnown, onChange = { m, known ->
                        multipoint = m
                        multipointKnown = known
                    })
                }
            },
        ),
        WalkPage(
            title = "Its colour menu",
            text = "On the TV, open ${brand.colourMenuPath}. Which controls can you see?",
            extra = {
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    WalkArtPanel(height = 130.dp) { ColourMenuArt(menu = colourMenu) }
                    ColourMenuChoice(brand = brand, selection = colourMenu, known = colourMenuKnown, onChange = { c, known ->
                        colourMenu = c
                        colourMenuKnown = known
                    })
                }
            },
        ),
    )

    Sheet(onDismiss = onDismiss, title = if (tv == null) "Add a Screen" else "Screen settings") {
        PinnedActionHost(modifier = Modifier.imePadding()) {
            Column(
                Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 12.dp),
            ) {
                Walkthrough(
                    pages = pages,
                    finishTitle = if (tv == null) "Add this screen" else "Save",
                    section = "Screen details",
                    canAdvance = { i -> i != 0 || trimmedName.isNotEmpty() },
                    onFinish = { save() },
                )
            }
        }
    }
}

@Composable
private fun NameAndBrand(name: String, onName: (String) -> Unit, brand: Brand, onBrand: (Brand) -> Unit) {
    val focus = LocalFocusManager.current
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Screen name", style = Type.caption)
            EntryField(
                value = name, onValueChange = onName, placeholder = "e.g. Living room OLED", label = "Screen name",
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words, imeAction = ImeAction.Done),
            )
        }
        Text("Brand", style = Type.caption)
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(9.dp)) {
            for (row in Brand.entries.chunked(3)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                    for (b in row) {
                        BrandTile(brand = b, selected = b == brand, modifier = Modifier.weight(1f)) {
                            // The keyboard would otherwise stay over the brands and the menus that follow.
                            focus.clearFocus()
                            onBrand(b)
                        }
                    }
                    repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
        Text("Choose the name you’ll recognise from the sofa.", style = Type.caption, color = Theme.textSecondary)
    }
}

@Composable
private fun BrandTile(brand: Brand, selected: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val shape = RoundedCornerShape(13.dp)
    Box(
        modifier
            .defaultMinSize(minHeight = 49.dp)
            .clip(shape)
            .background(if (selected) Theme.accent.copy(alpha = 0.1f) else Theme.card)
            .border(1.dp, if (selected) Theme.accent else Theme.hairline, shape)
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        FitText(
            text = brand.label,
            style = if (selected) Type.callout14.copy(fontWeight = FontWeight.SemiBold) else Type.callout14,
            colour = if (selected) Theme.accent else Color.White,
            minScale = 0.8f,
        )
    }
}

/**
 * A one-line text box in the design's style: the card fill, 14 dp corners and a hairline border that
 * turns teal while the box has the focus. `label` names it for screen readers. The keyboard's Done key
 * closes the keyboard, then runs `onDone`.
 */
@Composable
fun EntryField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    placeholder: String = "",
    label: String? = null,
    minHeight: Dp = 54.dp,
    textStyle: TextStyle = Type.body.copy(fontSize = 16.sp),
    keyboardOptions: KeyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
    onDone: (() -> Unit)? = null,
) {
    val source = remember { MutableInteractionSource() }
    val focused by source.collectIsFocusedAsState()
    val focus = LocalFocusManager.current
    val shape = RoundedCornerShape(14.dp)
    BasicTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = modifier.fillMaxWidth().semantics { if (label != null) contentDescription = label },
        textStyle = textStyle,
        singleLine = true,
        keyboardOptions = keyboardOptions,
        keyboardActions = KeyboardActions(onDone = {
            focus.clearFocus()
            onDone?.invoke()
        }),
        interactionSource = source,
        cursorBrush = SolidColor(Theme.tealBright),
        decorationBox = { inner ->
            Box(
                Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = minHeight)
                    .background(Theme.card, shape)
                    .border(1.dp, if (focused) Theme.tealBright else Theme.hairline, shape)
                    .padding(horizontal = 16.dp),
                contentAlignment = Alignment.CenterStart,
            ) {
                if (value.isEmpty()) {
                    Text(placeholder, style = textStyle, color = Theme.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                inner()
            }
        },
    )
}

/** How many sliders the white-balance illustration shows. */
private val Multipoint.artPoints: Int
    get() = when (this) {
        Multipoint.NONE -> 2
        Multipoint.TEN -> 10
        Multipoint.TWENTY -> 20
    }

/**
 * A big tappable option: an icon, a title (with optional detail and note) and a radio.
 * Selected: yellow 1.5 dp border on a yellow tint, the icon and radio in yellow.
 *
 * - `detail`: a secondary line under the title ("Gain and Offset").
 * - `note`: a teal line under it ("Usual for LG").
 * - `art`: the icon, in a 28 dp box. An `Icon` with no tint of its own is teal, and yellow when selected.
 */
@Composable
fun ChoiceTile(title: String, detail: String? = null, note: String? = null, selected: Boolean, onClick: () -> Unit,
               art: @Composable () -> Unit = {}) {
    val shape = RoundedCornerShape(16.dp)
    Row(
        Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 64.dp)
            .clip(shape)
            .background(if (selected) Theme.accent.copy(alpha = 0.05f) else Theme.card)
            .border(if (selected) 1.5.dp else 1.dp, if (selected) Theme.accent else Theme.hairline, shape)
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
            .padding(12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(28.dp), contentAlignment = Alignment.Center) {
            CompositionLocalProvider(LocalContentColor provides if (selected) Theme.accent else Theme.tealBright) { art() }
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(title, style = Type.body)
            if (detail != null) Text(detail, style = Type.small, color = Theme.textSecondary)
            if (note != null) Text(note, style = Type.small, color = Theme.tealBright)
        }
        if (selected) {
            Box(Modifier.size(20.dp).background(Theme.accent, CircleShape))
        } else {
            Box(Modifier.size(20.dp).border(1.5.dp, Color.White.copy(alpha = 0.35f), CircleShape))
        }
    }
}

/** Three sliders, lying down (a colour menu) or standing (a white-balance menu). Takes the tile's colour. */
@Composable
private fun SlidersIcon(vertical: Boolean) {
    Icon(Icons.Outlined.Tune, contentDescription = null, modifier = Modifier.size(24.dp).rotate(if (vertical) 90f else 0f))
}

/** The kind of screen: OLED, QD-OLED, quantum dot or mini-LED, LED, RGB backlight, plasma, or not sure. */
@Composable
fun PanelChoice(selection: PanelType, onSelect: (PanelType) -> Unit) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        for (p in PanelType.entries) {
            ChoiceTile(title = p.label, detail = p.detail, selected = selection == p, onClick = { onSelect(p) }, art = {
                Icon(if (p == PanelType.UNKNOWN) Icons.AutoMirrored.Outlined.HelpOutline else Icons.Outlined.Tv,
                    contentDescription = null, modifier = Modifier.size(24.dp))
            })
        }
    }
}

/**
 * 2-point only, 10 points or 20 points, or not sure. `onChange` gets the new choice and whether it is
 * known ("not sure" gives the brand's usual menu and false).
 */
@Composable
fun MultipointChoice(brand: Brand, selection: Multipoint, known: Boolean, onChange: (Multipoint, Boolean) -> Unit) {
    fun title(m: Multipoint): String = when (m) {
        Multipoint.NONE -> "Only 2 points"
        Multipoint.TEN -> "10 points"
        Multipoint.TWENTY -> "20 points"
    }

    fun detail(m: Multipoint): String = when (m) {
        Multipoint.NONE -> "Gain and ${brand.offsetName}"
        Multipoint.TEN -> "10%, 20% … 100%"
        Multipoint.TWENTY -> "5%, 10% … 100%"
    }

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        for (m in listOf(Multipoint.NONE, Multipoint.TEN, Multipoint.TWENTY)) {
            ChoiceTile(
                title = title(m), detail = detail(m), note = if (m == brand.multipoint) "Usual for ${brand.label}" else null,
                selected = known && selection == m, onClick = { onChange(m, true) }, art = { SlidersIcon(vertical = true) },
            )
        }
        ChoiceTile(title = "Not sure: ask me when we get there", selected = !known,
            onClick = { onChange(brand.multipoint, false) }, art = { SlidersIcon(vertical = true) })
    }
}

/**
 * Hue / Saturation / Brightness, Red / Green / Blue, none, or not sure. `onChange` gets the new choice
 * and whether it is known ("not sure" gives the brand's usual menu and false).
 */
@Composable
fun ColourMenuChoice(brand: Brand, selection: ColourMenu, known: Boolean, onChange: (ColourMenu, Boolean) -> Unit) {
    fun title(c: ColourMenu): String = when (c) {
        ColourMenu.HSL -> brand.cmsMenuLabel
        ColourMenu.RGB_SLIDERS -> "Red / Green / Blue"
        ColourMenu.OFF -> "No colour menu"
    }

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        for (c in listOf(ColourMenu.HSL, ColourMenu.RGB_SLIDERS, ColourMenu.OFF)) {
            ChoiceTile(
                title = title(c), note = if (c == brand.colourMenu) "Usual for ${brand.label}" else null,
                selected = known && selection == c, onClick = { onChange(c, true) }, art = { SlidersIcon(vertical = false) },
            )
        }
        ChoiceTile(title = "Not sure", selected = !known, onClick = { onChange(brand.colourMenu, false) },
            art = { SlidersIcon(vertical = false) })
    }
}

/**
 * Asked at the step that needs it, when the user said "not sure" while adding the TV. Saves the answer
 * to the TV. Its Continue is the screen's pinned main action ([PinnedAction]; the guided screen pins it).
 */
@Composable
fun MenuQuestionCard(tv: TVRecord, colours: Boolean) {
    val app = LocalApp.current
    var multipoint by remember(tv.id) { mutableStateOf(tv.multipoint) }
    var colourMenu by remember(tv.id) { mutableStateOf(tv.colourMenu) }
    var known by remember(tv.id, colours) { mutableStateOf(false) }

    PinnedAction("Continue", enabled = known) {
        app.update(
            if (colours) tv.copy(colourMenu = colourMenu, colourMenuKnown = true)
            else tv.copy(multipoint = multipoint, multipointKnown = true),
        )
    }

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(if (colours) "First: your TV’s colour menu" else "First: your TV’s white balance menu", style = Type.stepTitle)
        Text(
            if (colours) "On the TV, open ${tv.brand.colourMenuPath}. Which sliders does each colour have?"
            else "On the TV, open ${tv.brand.whiteBalancePath} and look for a 10 or 20 point option. Which does it have?",
            style = Type.body.copy(lineHeight = 23.5.sp), color = Theme.textSecondary,
        )
        if (colours) {
            WalkArtPanel(height = 130.dp) { ColourMenuArt(menu = colourMenu) }
            ColourMenuChoice(brand = tv.brand, selection = colourMenu, known = known, onChange = { c, k ->
                colourMenu = c
                known = k
            })
        } else {
            WalkArtPanel(height = 130.dp) { WhiteBalanceArt(points = multipoint.artPoints) }
            MultipointChoice(brand = tv.brand, selection = multipoint, known = known, onChange = { m, k ->
                multipoint = m
                known = k
            })
        }
    }
}

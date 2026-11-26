package app.tvcal.android.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.dp

/** Near-black #030F11 with the faintest teal (#082A2C) behind the name. */
private val introBase = Color(0xFF030F11)
private val introGlow = Color(0xFF082A2C)

/**
 * The opening screen: only the app's name under a small picture of what it does (a TV with the yellow
 * measuring box), on a near-black with a faint teal glow, for a moment at launch.
 */
@Composable
fun IntroView(modifier: Modifier = Modifier) {
    val shown = remember { Animatable(0f) }
    LaunchedEffect(Unit) { shown.animateTo(1f, tween(900, easing = LinearOutSlowInEasing)) }

    Box(
        modifier
            .fillMaxSize()
            .background(introBase)
            // Nothing underneath can be tapped while the opening screen is up.
            .pointerInput(Unit) {}
            .clearAndSetSemantics { contentDescription = "TV Calibrator for Android" },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier.fillMaxSize().graphicsLayer { alpha = shown.value }.drawBehind {
                drawRect(Brush.radialGradient(listOf(introGlow, introBase), center = center, radius = 320.dp.toPx()))
            },
        )
        Column(
            Modifier.graphicsLayer {
                alpha = shown.value
                scaleX = 0.92f + 0.08f * shown.value
                scaleY = 0.92f + 0.08f * shown.value
            },
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Canvas(Modifier.size(width = 84.dp, height = 60.dp)) {
                val d = 1.dp.toPx()
                // The TV, its stand and the measuring box in the middle of the screen.
                drawRoundRect(Theme.background, topLeft = Offset(d, d), size = Size(82 * d, 48 * d), cornerRadius = CornerRadius(7 * d))
                drawRoundRect(Theme.tealBright, topLeft = Offset(d, d), size = Size(82 * d, 48 * d), cornerRadius = CornerRadius(7 * d),
                    style = Stroke(2 * d))
                drawRect(Theme.accent, topLeft = Offset(35 * d, 18 * d), size = Size(14 * d, 14 * d), style = Stroke(1.5f * d))
                drawLine(Theme.tealBright, Offset(30 * d, 57 * d), Offset(54 * d, 57 * d), strokeWidth = 2 * d, cap = StrokeCap.Round)
            }
            VSpace(20.dp)
            Text("TV Calibrator", style = Type.display)
            VSpace(4.dp)
            Text("for Android", style = Type.body, color = Theme.tealBright)
        }
    }
}

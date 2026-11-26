package app.tvcal.android.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CenterFocusWeak
import androidx.compose.material.icons.outlined.Tv
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/**
 * For people new to calibration: what it is, how the app does it and what you need. Shown once on the
 * first launch, and again from "How it works" on the home screen.
 *
 * This is the content of a sheet (the caller draws the sheet and its close button). The last page's
 * button runs `onFinish`, then `onDismiss`.
 */
@Composable
fun WelcomeView(onFinish: () -> Unit, onDismiss: () -> Unit) {
    val pages = remember { welcomePages() }
    PinnedActionHost {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 12.dp)) {
            Walkthrough(pages = pages, finishTitle = "Get started", section = "How it works", onFinish = {
                onFinish()
                onDismiss()
            })
        }
    }
}

private fun welcomePages(): List<WalkPage> = listOf(
    WalkPage(
        symbol = Icons.Outlined.Tv,
        title = "Make your TV look the way the film was made",
        text = "Most TVs come out of the box too blue, too bright and too saturated. TV Calibrator walks you through " +
            "your TV’s own picture settings until they match the standard that films and shows are made to.",
    ),
    WalkPage(
        symbol = Icons.Outlined.CenterFocusWeak,
        title = "Your phone is the meter",
        text = "The TV plays test-pattern videos, from YouTube or from a USB stick. Your phone’s camera reads each " +
            "colour, and the app tells you which setting to change and by how much. Nothing is installed on the TV.",
        bullets = listOf(
            "Start from the most accurate picture mode (often Filmmaker Mode), then fine-tune it",
            "One step at a time: white, greys, then colours",
            "A before and after score at the end",
        ),
    ),
    WalkPage(
        title = "What you need",
        text = "No TV handy? Try the demo on the home screen to see how it works.",
        bullets = listOf(
            "Your TV’s remote",
            "The YouTube app on the TV, or a USB stick for the pattern videos",
            "Something to stand the phone on, 15–30 cm from the screen",
            "A dark room",
        ),
        art = { PlacementArt() },
    ),
)

package app.tvcal.android.ui

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.FileProvider
import app.tvcal.android.AppModel
import java.io.File

/** Where the app can go from the home screen. */
sealed class Route {
    data class TV(val id: String) : Route()
    object Camera : Route()
    object Live : Route()
    object Settings : Route()
    object Lab : Route()
}

/** A plain back stack: the home screen is underneath, the last entry is on screen. */
class Navigator {
    val stack = mutableStateListOf<Route>()
    fun push(route: Route) {
        stack.add(route)
    }

    fun pop() {
        if (stack.isNotEmpty()) stack.removeAt(stack.size - 1)
    }

    fun popToRoot() = stack.clear()

    companion object {
        /**
         * Keeps the stack when Android rebuilds the activity (a system setting changed, or the app comes back
         * after its process was closed), so the user returns to the screen they were on, not to the home screen.
         */
        val Saver = listSaver<Navigator, String>(
            save = { nav ->
                nav.stack.map { route ->
                    when (route) {
                        is Route.TV -> "tv:${route.id}"
                        Route.Camera -> "camera"
                        Route.Live -> "live"
                        Route.Settings -> "settings"
                        Route.Lab -> "lab"
                    }
                }
            },
            restore = { saved ->
                Navigator().apply {
                    for (key in saved) {
                        stack.add(when {
                            key.startsWith("tv:") -> Route.TV(key.removePrefix("tv:"))
                            key == "camera" -> Route.Camera
                            key == "live" -> Route.Live
                            key == "settings" -> Route.Settings
                            else -> Route.Lab
                        })
                    }
                }
            },
        )
    }
}

val LocalNav = staticCompositionLocalOf<Navigator> { error("No Navigator") }
val LocalApp = staticCompositionLocalOf<AppModel> { error("No AppModel") }

/** A round 44 dp icon button, teal by default. */
@Composable
fun IconButton44(icon: ImageVector, label: String, tint: androidx.compose.ui.graphics.Color = Theme.tealBright, onClick: () -> Unit) {
    Box(Modifier.size(44.dp).clip(CircleShape).clickable(onClickLabel = label, onClick = onClick), contentAlignment = Alignment.Center) {
        Icon(icon, contentDescription = label, tint = tint, modifier = Modifier.size(24.dp))
    }
}

/**
 * A pushed screen: status-bar padding, a top bar (teal back arrow, optional title and trailing actions) and
 * the content underneath, on the app background. `onBack` null hides the arrow (the home screen).
 */
@Composable
fun Screen(
    title: String? = null,
    onBack: (() -> Unit)? = null,
    actions: @Composable RowScope.() -> Unit = {},
    content: @Composable ColumnScope.() -> Unit,
) {
    if (onBack != null) BackHandler(onBack = onBack)
    Column(Modifier.fillMaxSize().background(Theme.background).statusBarsPadding()) {
        if (onBack != null || title != null) {
            Row(Modifier.fillMaxWidth().height(52.dp).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                if (onBack != null) IconButton44(Icons.AutoMirrored.Outlined.ArrowBack, "Back", onClick = onBack)
                Text(title ?: "", style = Type.headline, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f).padding(horizontal = 8.dp))
                actions()
            }
        }
        content()
    }
}

/**
 * A sheet: a full-screen page over the current one with a close button, like the iPhone app's sheets.
 * `onDismiss` runs for the close button and the system back gesture.
 */
@Composable
fun Sheet(onDismiss: () -> Unit, title: String? = null, showClose: Boolean = true, content: @Composable ColumnScope.() -> Unit) {
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Column(Modifier.fillMaxSize().background(Theme.background).statusBarsPadding().navigationBarsPadding()) {
            if (showClose || title != null) {
                Row(Modifier.fillMaxWidth().height(52.dp).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(title ?: "", style = Type.headline, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f).padding(horizontal = 12.dp))
                    if (showClose) IconButton44(Icons.Outlined.Close, "Close", onClick = onDismiss)
                }
            }
            content()
        }
    }
}

// Leaving the app

/** Opens an https link (YouTube opens in its app when installed). */
fun openUrl(context: Context, url: String?) {
    if (url == null || !url.startsWith("https://")) return
    try {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (_: ActivityNotFoundException) {
    }
}

/** Shares a file from the app's cache/shared folder with the system share sheet. */
fun shareFile(context: Context, file: File, mime: String, title: String = "Share") {
    try {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", file)
        val send = Intent(Intent.ACTION_SEND).setType(mime).putExtra(Intent.EXTRA_STREAM, uri)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        // The share sheet itself reads the file for its preview: the chooser only gets that grant from the clip.
        send.clipData = ClipData.newRawUri(null, uri)
        context.startActivity(Intent.createChooser(send, title).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (_: Exception) {
    }
}

fun shareText(context: Context, text: String, title: String = "Share") {
    try {
        val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
        context.startActivity(Intent.createChooser(send, title).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (_: Exception) {
    }
}

/** The folder shared files are written to (see res/xml/file_paths.xml). */
fun sharedDir(context: Context): File = File(context.cacheDir, "shared").apply { mkdirs() }

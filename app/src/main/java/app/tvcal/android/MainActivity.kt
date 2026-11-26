package app.tvcal.android

import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.graphics.Color
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import app.tvcal.android.ui.LocalApp
import app.tvcal.android.ui.LocalNav
import app.tvcal.android.ui.Navigator
import app.tvcal.android.ui.RootView
import app.tvcal.android.ui.Theme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )
        val model = (application as TVCalApp).model
        setContent {
            val nav = rememberSaveable(saver = Navigator.Saver) { Navigator() }
            // The phone sits on a stand while it measures: keep the screen on while the camera runs.
            val cameraOn = model.camera.running
            LaunchedEffect(cameraOn) {
                if (cameraOn) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            }
            LaunchedEffect(Unit) {
                model.profiles.refresh()
                model.links.refresh()
            }
            MaterialTheme(colorScheme = darkColorScheme(
                primary = Theme.accent, onPrimary = Theme.background, secondary = Theme.tealBright,
                background = Theme.background, surface = Theme.background, onBackground = Color.White, onSurface = Color.White,
            )) {
                CompositionLocalProvider(LocalApp provides model, LocalNav provides nav) {
                    RootView()
                }
            }
        }
    }

    private var cameraWasRunning = false

    override fun onStop() {
        super.onStop()
        // Another app may want the camera while this one is in the background: let go of it, and take it
        // back when the app returns, so measuring picks up where it left off.
        val camera = (application as TVCalApp).model.camera
        if (!isChangingConfigurations && camera.running) {
            cameraWasRunning = true
            camera.stop()
        }
    }

    override fun onStart() {
        super.onStart()
        if (cameraWasRunning) {
            cameraWasRunning = false
            lifecycleScope.launch { (application as TVCalApp).model.startCamera() }
        }
    }
}

package app.tvcal.android.ui

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch

/**
 * Returns "start the camera": asks for the camera permission first if the app doesn't have it yet, then
 * starts the camera the way the profile needs (AppModel.startCamera). Use it for every Start button.
 * If the user refuses, `app.camera.message` says what to do and the camera stays off.
 */
@Composable
fun rememberCameraStarter(): () -> Unit {
    val app = LocalApp.current
    val scope = rememberCoroutineScope()
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { _ ->
        // Granted or not, startCamera sets the right message.
        scope.launch { app.startCamera() }
    }
    return {
        if (app.camera.hasPermission) scope.launch { app.startCamera() }
        else launcher.launch(Manifest.permission.CAMERA)
    }
}

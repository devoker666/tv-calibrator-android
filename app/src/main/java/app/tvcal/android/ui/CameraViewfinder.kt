package app.tvcal.android.ui

import android.graphics.SurfaceTexture
import android.view.Surface
import android.view.TextureView
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import app.tvcal.android.camera.CameraMeter

/**
 * The camera preview: 3:4, 14 dp corners, #30383A when the camera is off, and a yellow 1.5 dp box exactly
 * 10% of the width and height in the centre: what is measured.
 */
@Composable
fun CameraViewfinder(camera: CameraMeter, modifier: Modifier = Modifier) {
    val running = camera.running
    Box(
        modifier
            .fillMaxWidth()
            .aspectRatio(3f / 4f)
            .clip(RoundedCornerShape(14.dp))
            .background(Theme.previewFill)
            .clearAndSetSemantics {
                contentDescription = if (running) "Camera view with the measuring box in the middle"
                else "Camera off. The measuring box is in the middle"
            },
        contentAlignment = Alignment.Center,
    ) {
        if (running) {
            // The 3:4 frame matches the sensor (shown turned upright), so the yellow box marks exactly the
            // middle 10% of the picture that is measured.
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { context ->
                    TextureView(context).apply {
                        surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                            private var surface: Surface? = null
                            override fun onSurfaceTextureAvailable(st: SurfaceTexture, width: Int, height: Int) {
                                val size = camera.engine.info?.previewSize
                                if (size != null) st.setDefaultBufferSize(size.width, size.height)
                                surface = Surface(st).also { camera.engine.addPreview(it) }
                            }

                            override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, width: Int, height: Int) {}
                            override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
                                // The camera session still draws on this surface: release it (and the
                                // texture) only once the camera has let go, or the camera can fail.
                                val s = surface
                                surface = null
                                if (s == null) return true
                                camera.engine.removePreview(s) {
                                    s.release()
                                    st.release()
                                }
                                return false
                            }

                            override fun onSurfaceTextureUpdated(st: SurfaceTexture) {}
                        }
                    }
                },
            )
        }
        Box(Modifier.fillMaxWidth(0.1f).fillMaxHeight(0.1f).border(1.5.dp, Theme.accent))
    }
}

package com.github.yuriysemen.resipark

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.github.yuriysemen.resipark.ui.theme.ResiParkTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        applySystemBars()
        setContent {
            MaterialTheme {
                LivePlateDetectionScreen()
            }
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        // Android can bring the bars back when the window regains focus (after a dialog, the
        // permission prompt, returning from another app), so hide them again each time.
        if (hasFocus) applySystemBars()
    }

    /** True while the camera screen is showing: then the status bar is hidden too. */
    private var cameraScreen = true

    /** Called by [LivePlateDetectionScreen] when it switches between the camera and Settings. */
    fun setCameraScreen(on: Boolean) {
        if (cameraScreen == on) return
        cameraScreen = on
        applySystemBars()
    }

    /**
     * Hides the system navigation bar (the gesture pill or three buttons) so the camera preview
     * gets the whole screen, and on the camera screen the status bar (clock, notification icons)
     * as well. A swipe from the bottom or top edge shows them briefly over the app, then they hide
     * again by themselves. Settings keeps the status bar; full-screen dialogs (access list,
     * monitoring) are their own windows and show it as usual.
     */
    private fun applySystemBars() {
        WindowCompat.getInsetsController(window, window.decorView).apply {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsetsCompat.Type.navigationBars())
            if (cameraScreen) hide(WindowInsetsCompat.Type.statusBars())
            else show(WindowInsetsCompat.Type.statusBars())
        }
    }
}

@Composable
fun Greeting(name: String, modifier: Modifier = Modifier) {
    Text(
        text = "Hello $name!",
        modifier = modifier
    )
}

@Preview(showBackground = true)
@Composable
fun GreetingPreview() {
    ResiParkTheme {
        Greeting("Hi!")
    }
}

package com.github.yuriysemen.platesdetector.training

import android.app.NotificationChannel
import android.app.NotificationManager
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
import com.github.yuriysemen.platesdetector.training.ui.theme.PlatesDetectorTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        createNotificationChannel()
        hideNavigationBar()
        val openContribute = intent.getBooleanExtra(EXTRA_OPEN_CONTRIBUTE, false)
        setContent {
            MaterialTheme {
                LivePlateDetectionScreen(openContribute = openContribute)
            }
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        // Android can bring the bar back when the window regains focus (after a dialog, the
        // permission prompt, returning from another app), so hide it again each time.
        if (hasFocus) hideNavigationBar()
    }

    /**
     * Hides the system navigation bar (the gesture pill or three buttons) so the camera preview
     * gets the whole screen. A swipe up from the bottom edge shows it briefly over the app, then
     * it hides again by itself. The status bar stays visible. Same as the end-user app.
     */
    private fun hideNavigationBar() {
        WindowCompat.getInsetsController(window, window.decorView).apply {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsetsCompat.Type.navigationBars())
        }
    }

    private fun createNotificationChannel() {
        val channel = NotificationChannel(
            DATASET_CHANNEL_ID,
            "Dataset",
            NotificationManager.IMPORTANCE_DEFAULT
        ).apply {
            description = "Auto-upload status for collected training data"
        }
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }

    companion object {
        const val DATASET_CHANNEL_ID   = "dataset"
        const val EXTRA_OPEN_CONTRIBUTE = "open_contribute"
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
    PlatesDetectorTheme {
        Greeting("Hi!")
    }
}
package com.github.yuriysemen.platesdetector.training

import android.content.Context
import android.util.Log
import androidx.camera.core.CameraSelector
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat

/**
 * What the back camera supports, for the camera controls (exposure, flashlight) in [SettingsScreen].
 *
 * Read from the camera's static characteristics via [ProcessCameraProvider.getCameraInfo], so it
 * works while Settings is open and the camera isn't bound (no camera permission needed either).
 */
data class CameraCapabilities(
    val exposureSupported: Boolean,
    val exposureMinIndex: Int,
    val exposureMaxIndex: Int,
    /** EV per exposure index step. */
    val exposureStep: Float,
    val hasFlash: Boolean
)

private fun readBackCameraCapabilities(provider: ProcessCameraProvider): CameraCapabilities? =
    runCatching {
        val info = provider.getCameraInfo(CameraSelector.DEFAULT_BACK_CAMERA)
        val exposure = info.exposureState
        CameraCapabilities(
            exposureSupported = exposure.isExposureCompensationSupported,
            exposureMinIndex = exposure.exposureCompensationRange.lower,
            exposureMaxIndex = exposure.exposureCompensationRange.upper,
            exposureStep = exposure.exposureCompensationStep.toFloat(),
            hasFlash = info.hasFlashUnit()
        )
    }.onFailure { Log.w("CameraCapabilities", "Could not read back camera info", it) }
        .getOrNull()

/** Back camera capabilities, or null while loading / when there is no usable back camera. */
@Composable
fun rememberBackCameraCapabilities(): CameraCapabilities? {
    val context: Context = LocalContext.current
    var caps by remember { mutableStateOf<CameraCapabilities?>(null) }
    DisposableEffect(Unit) {
        var active = true
        val future = ProcessCameraProvider.getInstance(context)
        future.addListener({
            val provider = runCatching { future.get() }.getOrNull() ?: return@addListener
            val result = readBackCameraCapabilities(provider)
            if (active) caps = result
        }, ContextCompat.getMainExecutor(context))
        onDispose { active = false }
    }
    return caps
}

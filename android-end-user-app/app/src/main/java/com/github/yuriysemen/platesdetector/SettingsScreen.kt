package com.github.yuriysemen.platesdetector

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import kotlin.math.roundToInt
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import java.util.Locale
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.clickable
import androidx.activity.compose.BackHandler
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll

private val SCAN_OPTIONS = listOf(
    5000 to "5 seconds",
    2000 to "2 seconds",
    1000 to "1 second",
    500  to "½ second",
    0    to "No delay"
)

private fun msToStep(ms: Int): Float =
    SCAN_OPTIONS.indexOfFirst { it.first == ms }.coerceAtLeast(0).toFloat()

private fun stepToMs(step: Float): Int =
    SCAN_OPTIONS.getOrNull(step.toInt().coerceIn(0, SCAN_OPTIONS.lastIndex))?.first ?: 1000

@Composable
fun SettingsScreen(
    onClose: () -> Unit,
    confidence: Float,
    onConfidenceChange: (Float) -> Unit,
    scanIntervalMs: Int,
    onScanIntervalMsChange: (Int) -> Unit,
    exposureIndex: Int,
    onExposureIndexChange: (Int) -> Unit,
    torchEnabled: Boolean,
    onTorchEnabledChange: (Boolean) -> Unit,
    plateAutoExposure: Boolean,
    onPlateAutoExposureChange: (Boolean) -> Unit
) {
    // No model picker: the app only ever has its one bundled model (REQ-043).
    var currentConf by rememberSaveable { mutableFloatStateOf(confidence) }

    BackHandler { onClose() }

    Scaffold(contentWindowInsets = WindowInsets.safeDrawing) { padding ->
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(padding)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onClose) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                }
                Text("Settings", style = MaterialTheme.typography.titleLarge)
            }

            // Confidence threshold for the bundled model
            Text(
                "Confidence threshold: ${"%.2f".format(Locale.ROOT, currentConf)}",
                style = MaterialTheme.typography.titleMedium
            )
            Slider(
                value = currentConf,
                onValueChange = { newValue ->
                    currentConf = newValue
                    onConfidenceChange(newValue)
                },
                valueRange = 0.05f..0.95f
            )

            // Scan interval
            val scanLabel = SCAN_OPTIONS.firstOrNull { it.first == scanIntervalMs }?.second ?: "1 second"
            Text(
                "Scan interval: $scanLabel",
                style = MaterialTheme.typography.titleMedium
            )
            Slider(
                value = msToStep(scanIntervalMs),
                onValueChange = { onScanIntervalMsChange(stepToMs(it)) },
                valueRange = 0f..(SCAN_OPTIONS.lastIndex.toFloat()),
                steps = SCAN_OPTIONS.lastIndex - 1
            )

            CameraControlsSection(
                exposureIndex = exposureIndex,
                onExposureIndexChange = onExposureIndexChange,
                torchEnabled = torchEnabled,
                onTorchEnabledChange = onTorchEnabledChange,
                plateAutoExposure = plateAutoExposure,
                onPlateAutoExposureChange = onPlateAutoExposureChange
            )
        }
    }
}

/**
 * Zoom shortcuts, exposure compensation and torch — moved here from the camera screen so the live
 * preview stays uncluttered. Values are applied to the camera when detection resumes.
 */
@Composable
private fun CameraControlsSection(
    exposureIndex: Int,
    onExposureIndexChange: (Int) -> Unit,
    torchEnabled: Boolean,
    onTorchEnabledChange: (Boolean) -> Unit,
    plateAutoExposure: Boolean,
    onPlateAutoExposureChange: (Boolean) -> Unit
) {
    val caps = rememberBackCameraCapabilities() ?: return

    Text("Camera", style = MaterialTheme.typography.titleMedium)

    // Plate-aware auto exposure (REQ-044)
    SettingSwitchRow(
        title = "Auto exposure for plates",
        subtitle = "Sets exposure on a detected plate so its number stays readable " +
            "(e.g. bright reflective plates at night)",
        checked = plateAutoExposure,
        onCheckedChange = onPlateAutoExposureChange
    )

    // Exposure compensation
    if (caps.exposureSupported && caps.exposureMaxIndex > caps.exposureMinIndex) {
        val index = exposureIndex.coerceIn(caps.exposureMinIndex, caps.exposureMaxIndex)
        val ev = index * caps.exposureStep
        // While plate auto exposure is on, the camera owns exposure: the manual slider is disabled
        // (and EV 0 is applied); the saved manual value comes back when auto is turned off.
        Text(
            if (plateAutoExposure) {
                "Exposure: Auto"
            } else {
                "Exposure: EV ${if (ev >= 0f) "+" else ""}${"%.1f".format(Locale.ROOT, ev)}"
            },
            style = MaterialTheme.typography.bodyMedium
        )
        Slider(
            value = if (plateAutoExposure) 0f else index.toFloat(),
            onValueChange = { onExposureIndexChange(it.roundToInt()) },
            enabled = !plateAutoExposure,
            valueRange = caps.exposureMinIndex.toFloat()..caps.exposureMaxIndex.toFloat(),
            steps = (caps.exposureMaxIndex - caps.exposureMinIndex - 1).coerceAtLeast(0)
        )
    }

    // Torch
    if (caps.hasFlash) {
        SettingSwitchRow(
            title = "Flashlight",
            subtitle = "On while detecting; turns off when the app is in the background",
            checked = torchEnabled,
            onCheckedChange = onTorchEnabledChange
        )
    }
}

@Composable
private fun SettingSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onCheckedChange(!checked) },
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyMedium)
            Text(subtitle, style = MaterialTheme.typography.bodySmall)
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

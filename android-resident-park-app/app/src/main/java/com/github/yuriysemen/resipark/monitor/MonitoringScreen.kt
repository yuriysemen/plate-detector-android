package com.github.yuriysemen.resipark.monitor

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Bitmap
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import com.github.yuriysemen.resipark.gate.GateViewModel
import com.github.yuriysemen.resipark.monitor.protocol.MonitorProtocol
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter

/**
 * ⋮ → Monitoring… (REQ-048 §7): the on/off switch (off by default; needs an allowed address), the
 * allowed IP addresses, this phone's addresses, pairing a monitor by QR code, the paired monitors
 * with their "May control the gate", "Listen" and "Talk back" switches, and the talk-back volume.
 */
@Composable
fun MonitoringScreen(vm: GateViewModel, onClose: () -> Unit) {
    val config by vm.monitorConfig.collectAsState()
    val hub by vm.monitor.ui.collectAsState()
    val alarmEnabled = vm.state.collectAsState().value.alarmEnabled
    val context = LocalContext.current
    var newEntry by remember { mutableStateOf("") }
    var entryError by remember { mutableStateOf<String?>(null) }
    var pairName by remember { mutableStateOf<String?>(null) }
    var pairingText by remember { mutableStateOf<String?>(null) }
    var confirmRemoveAll by remember { mutableStateOf(false) }
    var gateName by remember(config.gateName) { mutableStateOf(config.gateName) }

    LaunchedEffect(Unit) { vm.monitor.refreshAddresses() }

    var permTick by remember { mutableStateOf(0) }
    val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        permTick++
        vm.setMonitoringEnabled(true)
        vm.monitor.refreshAddresses()
    }
    val localNetMissing = remember(permTick, config.enabled) { !hasLocalNetworkPermission(context) }

    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        // Surface, not just a background: it also sets the text colour (the camera screen's is white).
        Surface(Modifier.fillMaxSize()) {
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onClose) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
                Text("Monitoring", style = MaterialTheme.typography.titleLarge)
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Gate Monitor phones", fontWeight = FontWeight.Bold)
                    Text(
                        when {
                            config.allowList.isEmpty() -> "Add an allowed address first."
                            !config.enabled -> "Off: nothing listens on the network, the microphone isn't used."
                            hub.error != null -> hub.error!!
                            hub.connected.isEmpty() -> "On, port ${MonitorProtocol.PORT}. No monitor connected."
                            else -> "Connected: " + hub.connected.joinToString()
                        },
                        style = MaterialTheme.typography.bodySmall
                    )
                    if (config.enabled && localNetMissing) {
                        Text(
                            "No local network permission: monitors can't connect.",
                            color = Color(0xFFD32F2F), style = MaterialTheme.typography.bodySmall
                        )
                        TextButton(onClick = { permLauncher.launch(monitoringPermissions()) }) { Text("Allow") }
                    }
                    if (config.enabled && !hub.micAvailable) {
                        Text(
                            "No microphone permission: monitors get no gate audio.",
                            color = Color(0xFFD32F2F), style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
                Switch(
                    checked = config.enabled,
                    enabled = config.allowList.isNotEmpty(),
                    onCheckedChange = { on ->
                        val missing = monitoringPermissions().any {
                            ContextCompat.checkSelfPermission(context, it) != PackageManager.PERMISSION_GRANTED
                        }
                        if (on && missing) permLauncher.launch(monitoringPermissions())
                        else vm.setMonitoringEnabled(on)
                    }
                )
            }

            HorizontalDivider()
            Text("Allowed IP addresses", fontWeight = FontWeight.Bold)
            Text(
                "Monitors can connect only from these. A pattern like 192.168.*.* or a single address like 192.168.1.10.",
                style = MaterialTheme.typography.bodySmall
            )
            config.allowList.forEach { e ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(e, Modifier.weight(1f))
                    IconButton(onClick = { vm.removeAllowedAddress(e) }) { Icon(Icons.Default.Delete, "Remove $e") }
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = newEntry,
                    onValueChange = { newEntry = it; entryError = null },
                    label = { Text("Address or pattern") },
                    singleLine = true,
                    isError = entryError != null,
                    supportingText = entryError?.let { { Text(it) } },
                    modifier = Modifier.weight(1f)
                )
                Spacer(Modifier.width(8.dp))
                OutlinedButton(onClick = {
                    if (vm.addAllowedAddress(newEntry)) newEntry = ""
                    else entryError = "Four parts, each 0–255 or *"
                }) { Text("Add") }
            }

            HorizontalDivider()
            Text("This phone", fontWeight = FontWeight.Bold)
            Text(
                if (hub.addresses.isEmpty()) "No network address (Wi-Fi or Ethernet off?)"
                else hub.addresses.joinToString { "$it:${MonitorProtocol.PORT}" },
                style = MaterialTheme.typography.bodyMedium
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = gateName,
                    onValueChange = { gateName = it },
                    label = { Text("Gate name (shown on monitors)") },
                    singleLine = true,
                    modifier = Modifier.weight(1f)
                )
                Spacer(Modifier.width(8.dp))
                OutlinedButton(onClick = { vm.setGateName(gateName) }, enabled = gateName.trim() != config.gateName) {
                    Text("Save")
                }
            }

            HorizontalDivider()
            Text("Paired monitors", fontWeight = FontWeight.Bold)
            if (config.monitors.isEmpty()) Text("None yet.", style = MaterialTheme.typography.bodySmall)
            config.monitors.forEach { m ->
                Column {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(m.name + if (m.name in hub.connected) "  · connected" else "", Modifier.weight(1f))
                        IconButton(onClick = { vm.removeMonitor(m.idHex) }) { Icon(Icons.Default.Delete, "Remove ${m.name}") }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            if (alarmEnabled) "May control the gate (open, close, siren off)"
                            else "May control the gate (open, close)",
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.weight(1f)
                        )
                        Switch(checked = m.mayControl, onCheckedChange = { vm.setMonitorMayControl(m.idHex, it) })
                    }
                    // Off: the monitor hides that button, and the gate refuses it.
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            "Listen (hear the gate microphone)",
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.weight(1f)
                        )
                        Switch(checked = m.mayListen, onCheckedChange = { vm.setMonitorMayListen(m.idHex, it) })
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            "Talk back (speak at the gate)",
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.weight(1f)
                        )
                        Switch(checked = m.mayTalk, onCheckedChange = { vm.setMonitorMayTalk(m.idHex, it) })
                    }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { pairName = "" }) { Text("Pair a new monitor") }
                if (config.monitors.isNotEmpty()) {
                    TextButton(onClick = { confirmRemoveAll = true }) { Text("Remove all") }
                }
            }

            HorizontalDivider()
            Text("Talk-back volume", fontWeight = FontWeight.Bold)
            var volume by remember(config.talkVolume) { mutableStateOf(config.talkVolume) }
            Slider(value = volume, onValueChange = { volume = it }, onValueChangeFinished = { vm.setTalkVolume(volume) })
            Text("${(volume * 100).toInt()}% of the media volume while a monitor speaks", style = MaterialTheme.typography.bodySmall)
        }
        }
    }

    pairName?.let { name ->
        AlertDialog(
            onDismissRequest = { pairName = null },
            title = { Text("Pair a new monitor") },
            text = {
                Column {
                    Text("A name for the monitor phone, e.g. \"Guard phone\".")
                    OutlinedTextField(value = name, onValueChange = { pairName = it }, singleLine = true)
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    pairingText = vm.pairMonitor(name, hub.addresses.firstOrNull().orEmpty())
                    pairName = null
                }) { Text("Show QR code") }
            },
            dismissButton = { TextButton(onClick = { pairName = null }) { Text("Cancel") } }
        )
    }

    pairingText?.let { text ->
        val qr = remember(text) { qrBitmap(text, 720) }
        AlertDialog(
            onDismissRequest = { pairingText = null },
            title = { Text("Scan with the Gate Monitor") },
            text = {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Image(qr.asImageBitmap(), contentDescription = "Pairing QR code", modifier = Modifier.size(260.dp))
                    Spacer(Modifier.size(8.dp))
                    Text(
                        "Or paste this code in the monitor. It works for this one monitor only; don't share it.",
                        style = MaterialTheme.typography.bodySmall
                    )
                    SelectionContainer { Text(text, style = MaterialTheme.typography.bodySmall) }
                }
            },
            confirmButton = { TextButton(onClick = { pairingText = null }) { Text("Done") } }
        )
    }

    if (confirmRemoveAll) {
        AlertDialog(
            onDismissRequest = { confirmRemoveAll = false },
            title = { Text("Remove all monitors?") },
            text = { Text("Every monitor is disconnected and has to be paired again.") },
            confirmButton = {
                TextButton(onClick = { vm.removeAllMonitors(); confirmRemoveAll = false }) { Text("Remove all") }
            },
            dismissButton = { TextButton(onClick = { confirmRemoveAll = false }) { Text("Cancel") } }
        )
    }
}

/** Android 17 (API 37) added a runtime permission for local-network access. */
private const val ACCESS_LOCAL_NETWORK = "android.permission.ACCESS_LOCAL_NETWORK"

/** What monitoring asks for: the microphone, and on Android 17+ the local network. */
fun monitoringPermissions(): Array<String> =
    if (android.os.Build.VERSION.SDK_INT >= 37) arrayOf(Manifest.permission.RECORD_AUDIO, ACCESS_LOCAL_NETWORK)
    else arrayOf(Manifest.permission.RECORD_AUDIO)

fun hasLocalNetworkPermission(context: android.content.Context): Boolean =
    android.os.Build.VERSION.SDK_INT < 37 ||
        ContextCompat.checkSelfPermission(context, ACCESS_LOCAL_NETWORK) == PackageManager.PERMISSION_GRANTED

/** A black-on-white QR code for [text]. */
fun qrBitmap(text: String, size: Int): Bitmap {
    val matrix = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, size, size, mapOf(EncodeHintType.MARGIN to 1))
    val pixels = IntArray(size * size) { i ->
        if (matrix[i % size, i / size]) 0xFF000000.toInt() else 0xFFFFFFFF.toInt()
    }
    return Bitmap.createBitmap(pixels, size, size, Bitmap.Config.ARGB_8888)
}

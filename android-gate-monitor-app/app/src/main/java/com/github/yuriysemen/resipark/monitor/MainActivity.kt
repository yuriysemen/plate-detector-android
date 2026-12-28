package com.github.yuriysemen.resipark.monitor

import android.Manifest
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.github.yuriysemen.resipark.monitor.protocol.PairingInfo
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions

/** Android 17 (API 37) added a runtime permission for local-network access. */
const val ACCESS_LOCAL_NETWORK = "android.permission.ACCESS_LOCAL_NETWORK"

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        MonitorRuntime.init(this)
        // The screen never times out (and so never locks) while the app is in front;
        // listening goes on with the screen off through ListenService.
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                Surface(Modifier.fillMaxSize()) { MonitorApp() }
            }
        }
    }
}

@Composable
private fun MonitorApp() {
    val gateId by MonitorRuntime.gateId.collectAsState()
    // Notifications (the listening notification) and, on Android 17+, local network access,
    // without which no gate can be reached or found.
    val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { }
    DisposableEffect(Unit) {
        val wanted = buildList {
            if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
            if (Build.VERSION.SDK_INT >= 37) add(ACCESS_LOCAL_NETWORK)
        }
        if (wanted.isNotEmpty()) permLauncher.launch(wanted.toTypedArray())
        onDispose { }
    }
    val id = gateId
    if (id == null) {
        GateListScreen(onOpen = { MonitorRuntime.connect(it) })
    } else {
        BackHandler { MonitorRuntime.disconnect() }
        LiveScreen(onBack = { MonitorRuntime.disconnect() })
    }
}

/** Paired gates (with addresses NSD found), and pairing a new one by QR code or pasted code. */
@Composable
private fun GateListScreen(onOpen: (String) -> Unit) {
    val context = LocalContext.current
    val store = MonitorRuntime.store
    val gates by store.gates.collectAsState()
    val found = remember { mutableStateListOf<FoundGate>() }
    var pasteText by remember { mutableStateOf<String?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    var removing by remember { mutableStateOf<PairingInfo?>(null) }

    DisposableEffect(Unit) {
        val d = GateDiscovery(context) { g ->
            found.removeAll { it.host == g.host && it.port == g.port }
            found += g
            g.gateIdHex?.let { store.updateHost(it, g.host, g.port) }
        }
        d.start()
        onDispose { d.stop() }
    }

    fun pair(text: String?) {
        val p = text?.let { PairingInfo.parse(it) }
        if (p == null) {
            message = "That isn't a ResiPark pairing code."
            return
        }
        store.add(p)
        message = "Paired with ${p.gateName} as \"${p.monitorName}\"."
    }

    val scanLauncher = rememberLauncherForActivityResult(ScanContract()) { r -> if (r.contents != null) pair(r.contents) }

    Column(
        Modifier
            .fillMaxSize()
            .windowInsetsPadding(WindowInsets.safeDrawing)
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("ResiPark Monitor", style = MaterialTheme.typography.headlineSmall)
        if (Build.VERSION.SDK_INT >= 37 && androidx.core.content.ContextCompat.checkSelfPermission(context, ACCESS_LOCAL_NETWORK) !=
            android.content.pm.PackageManager.PERMISSION_GRANTED
        ) {
            Text(
                "No local network permission: gates can't be found or reached. Allow it in the app's settings.",
                color = androidx.compose.ui.graphics.Color(0xFFFF8A80), style = MaterialTheme.typography.bodyMedium
            )
        }
        Text("Gates", fontWeight = FontWeight.Bold)
        if (gates.isEmpty()) {
            Text(
                "No gate paired yet. On the gate phone: ⋮ → Monitoring… → Pair a new monitor, then scan its QR code.",
                style = MaterialTheme.typography.bodyMedium
            )
        }
        gates.forEach { g ->
            val seen = found.any { it.gateIdHex == g.gateIdHex }
            Card(Modifier.fillMaxWidth().clickable { onOpen(g.gateIdHex) }) {
                Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(g.gateName, style = MaterialTheme.typography.titleMedium)
                        Text(
                            "${g.host.ifEmpty { "address unknown" }}:${g.port}" + if (seen) "  · on this network" else "",
                            style = MaterialTheme.typography.bodySmall
                        )
                        Text("This phone: ${g.monitorName}", style = MaterialTheme.typography.bodySmall)
                    }
                    IconButton(onClick = { removing = g }) { Icon(Icons.Default.Delete, "Forget ${g.gateName}") }
                }
            }
        }
        val unpaired = found.filter { f -> gates.none { it.gateIdHex == f.gateIdHex } }
        if (unpaired.isNotEmpty()) {
            Text("Found on this network (not paired)", fontWeight = FontWeight.Bold)
            unpaired.forEach { Text("${it.name} — ${it.host}:${it.port}", style = MaterialTheme.typography.bodySmall) }
        }
        Spacer(Modifier.size(4.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = {
                scanLauncher.launch(
                    ScanOptions().setDesiredBarcodeFormats(ScanOptions.QR_CODE)
                        .setPrompt("Scan the pairing QR code on the gate phone")
                        .setBeepEnabled(false)
                        .setOrientationLocked(false)
                )
            }) {
                Icon(Icons.Default.QrCodeScanner, null)
                Spacer(Modifier.size(6.dp))
                Text("Scan pairing code")
            }
            TextButton(onClick = { pasteText = "" }) { Text("Paste code") }
        }
        message?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
    }

    pasteText?.let { t ->
        AlertDialog(
            onDismissRequest = { pasteText = null },
            title = { Text("Paste the pairing code") },
            text = { OutlinedTextField(value = t, onValueChange = { pasteText = it }, minLines = 3) },
            confirmButton = { TextButton(onClick = { pair(t); pasteText = null }) { Text("Pair") } },
            dismissButton = { TextButton(onClick = { pasteText = null }) { Text("Cancel") } }
        )
    }
    removing?.let { g ->
        AlertDialog(
            onDismissRequest = { removing = null },
            title = { Text("Forget ${g.gateName}?") },
            text = { Text("To watch it again, pair again from the gate phone.") },
            confirmButton = { TextButton(onClick = { store.remove(g.gateIdHex); removing = null }) { Text("Forget") } },
            dismissButton = { TextButton(onClick = { removing = null }) { Text("Cancel") } }
        )
    }
}

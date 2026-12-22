package com.github.yuriysemen.resipark.gate

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.github.yuriysemen.resipark.gate.ble.BlePermissions
import com.github.yuriysemen.resipark.gate.ble.BleGateProtocol
import com.github.yuriysemen.resipark.gate.ble.LinkState

/** Short text for the link status, shown in the dialog and under the gate status. */
internal fun linkStateText(state: LinkState): String = when (state) {
    LinkState.NOT_SET_UP -> "Gate controller not set up"
    LinkState.NO_PERMISSION -> "Bluetooth permission needed"
    LinkState.BLUETOOTH_OFF -> "Bluetooth is off"
    LinkState.CONNECTING -> "Connecting to gate controller…"
    LinkState.PAIRING -> "Pairing: enter the controller's PIN"
    LinkState.READY -> "Gate controller connected"
    LinkState.DISCONNECTED -> "Gate controller lost, reconnecting…"
}

/** The controller's answer to the last command, in plain words (codes: esp32-gate-driver/DESIGN.md §5.3). */
internal fun answerText(answer: String): String {
    val why = when (answer.substringAfter("ERR ", missingDelimiterValue = "").trim()) {
        "" -> return answer // "OK …"
        "busy" -> "ignored: the relay was pulsed less than a second ago"
        "disabled" -> "refused: closing is off (\"Gate closes by itself\")"
        "range" -> "refused: value out of range"
        "auth" -> "refused: wrong shared secret; enter the controller's secret"
        "replay" -> "refused: old command (the controller restarted); reconnecting fixes it"
        "bad command" -> "refused: the controller didn't recognise the command"
        "serial only" -> "refused: that command works only over USB"
        else -> "refused"
    }
    return "$answer — $why"
}

/**
 * "Gate controller…": the ESP32 gate controller over Bluetooth (scan and pick), its shared secret,
 * and the gate closing mode (REQ-047 §4a, §8).
 */
@Composable
fun GateControllerDialog(state: GateUiState, vm: GateViewModel, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val link = state.link
    var secretText by remember { mutableStateOf("") }
    var secretError by remember { mutableStateOf(false) }
    var secondsText by remember {
        mutableStateOf(link.autoCloseS.toString())
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { result ->
        if (result.values.all { it }) {
            vm.onBluetoothPermissionsGranted()
            vm.startScan()
        }
    }

    DisposableEffect(Unit) { onDispose { vm.stopScan() } }

    fun applyClosing() {
        val s = secondsText.toIntOrNull() ?: BleGateProtocol.DEFAULT_AUTO_CLOSE_S
        vm.setAutoClose(s)
    }

    AlertDialog(
        onDismissRequest = { applyClosing(); onDismiss() },
        confirmButton = {
            TextButton(onClick = {
                applyClosing()
                // A typed secret is saved by Done too, so it can't be lost by skipping "Save secret".
                if (secretText.isBlank() || vm.setSecret(secretText)) onDismiss() else secretError = true
            }) { Text("Done") }
        },
        title = { Text("Gate controller") },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                run {
                    Text(linkStateText(link.linkState), style = MaterialTheme.typography.bodyMedium)
                    link.lastResult?.let {
                        Text("Last answer: ${answerText(it)}", style = MaterialTheme.typography.bodySmall)
                    }
                    HorizontalDivider()

                    Text("Controller", style = MaterialTheme.typography.titleSmall)
                    Text(
                        link.address.ifEmpty { "None chosen" },
                        style = MaterialTheme.typography.bodySmall
                    )
                    TextButton(onClick = {
                        if (link.scanning) vm.stopScan()
                        else if (BlePermissions.granted(context)) vm.startScan()
                        else permissionLauncher.launch(BlePermissions.required())
                    }) { Text(if (link.scanning) "Stop scanning" else "Find controllers nearby") }
                    link.found.forEach { f ->
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clickable { vm.setGateAddress(f.address) }
                                .padding(vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(f.name, style = MaterialTheme.typography.bodyMedium)
                                Text(f.address, style = MaterialTheme.typography.bodySmall)
                            }
                            // −80 dBm or stronger is fine for the mounting place (REQ-047 §9).
                            Text("${f.rssi} dBm", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    if (link.scanning && link.found.isEmpty()) {
                        Text("Searching…", style = MaterialTheme.typography.bodySmall)
                    }
                    HorizontalDivider()

                    Text("Shared secret", style = MaterialTheme.typography.titleSmall)
                    Text(
                        if (link.secretSet) "Set. Enter a new one to replace it." else
                            "Using the built-in development secret. For a real gate, enter the 64 " +
                                "characters from the controller's secrets.h (GATE_SECRET_HEX).",
                        style = MaterialTheme.typography.bodySmall
                    )
                    OutlinedTextField(
                        value = secretText,
                        onValueChange = { secretText = it; secretError = false },
                        singleLine = true,
                        isError = secretError,
                        placeholder = { Text("64 hex characters") },
                        modifier = Modifier.fillMaxWidth()
                    )
                    if (secretError) Text("Needs exactly 64 characters 0–9, a–f.", color = MaterialTheme.colorScheme.error)
                    TextButton(
                        enabled = secretText.isNotBlank(),
                        onClick = {
                            if (vm.setSecret(secretText)) secretText = "" else secretError = true
                        }
                    ) { Text("Save secret") }
                    HorizontalDivider()
                }

                Text("Gate closing", style = MaterialTheme.typography.titleSmall)
                run {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Close the gate after ")
                        OutlinedTextField(
                            value = secondsText,
                            onValueChange = { secondsText = it.filter(Char::isDigit).take(3) },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            modifier = Modifier.weight(1f)
                        )
                        Text(" s (${BleGateProtocol.AUTO_CLOSE_MIN_S}–${BleGateProtocol.AUTO_CLOSE_MAX_S})")
                    }
                    Text(
                        "Counted from when the gate is fully open. Relay 3 goes to the gate's CLOSE " +
                            "input, and its photocells must work. A gate that closes by itself " +
                            "doesn't need relay 3: leave it unwired.",
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }
        }
    )
}

package com.github.yuriysemen.resipark.gate

import androidx.compose.foundation.layout.Box
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import com.github.yuriysemen.resipark.monitor.MonitoringScreen

/**
 * The app's only menu, top left on the camera screen. First level: the list below; second level:
 * the screen each item opens (Settings, the access list, the gate controller, monitoring).
 * "Every car allowed" is a switch at the top of the access list.
 */
@Composable
fun MainMenuButton(
    state: GateUiState,
    vm: GateViewModel,
    onOpenSettings: () -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    var showAccessList by remember { mutableStateOf(false) }
    var showGateController by remember { mutableStateOf(false) }
    var showMonitoring by remember { mutableStateOf(false) }

    Box {
        IconButton(onClick = { expanded = true }) {
            Icon(Icons.Default.Menu, contentDescription = "Menu", tint = Color.White)
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            DropdownMenuItem(
                text = { Text("Access list…") },
                onClick = { expanded = false; showAccessList = true }
            )
            HorizontalDivider()
            DropdownMenuItem(
                text = { Text("Gate controller…") },
                onClick = { expanded = false; showGateController = true }
            )
            DropdownMenuItem(
                text = { Text("Monitoring…") },
                onClick = { expanded = false; showMonitoring = true }
            )
            HorizontalDivider()
            DropdownMenuItem(
                text = { Text("Settings…") },
                onClick = { expanded = false; onOpenSettings() }
            )
        }
    }

    if (showAccessList) AccessListScreen(state = state, vm = vm, onClose = { showAccessList = false })
    if (showGateController) GateControllerDialog(state = state, vm = vm, onDismiss = { showGateController = false })
    if (showMonitoring) MonitoringScreen(vm = vm, onClose = { showMonitoring = false })
}

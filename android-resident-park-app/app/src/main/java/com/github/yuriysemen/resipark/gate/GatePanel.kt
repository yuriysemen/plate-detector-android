package com.github.yuriysemen.resipark.gate

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val PANEL_BG = Color(0xE6101418)
private val GREEN = Color(0xFF00E676)
private val AMBER = Color(0xFFFFC400)
private val RED = Color(0xFFFF1744)
private val DIM = Color(0xFFB0BEC5)

internal fun statusColor(status: GateStatus): Color = when (status) {
    GateStatus.CLOSED -> GREEN
    GateStatus.OPEN -> RED
    GateStatus.OPENING, GateStatus.CLOSING -> AMBER
    GateStatus.STOPPED -> AMBER
}

/**
 * One line under the status: the Bluetooth link when it isn't connected, the close countdown, or
 * how far open the gate is.
 */
internal fun statusDetail(
    gate: GateSnapshot,
    autoCloseInMs: Long?,
    link: com.github.yuriysemen.resipark.gate.ble.LinkState = com.github.yuriysemen.resipark.gate.ble.LinkState.READY,
): String = when {
    link != com.github.yuriysemen.resipark.gate.ble.LinkState.READY -> linkStateText(link)
    autoCloseInMs != null -> "Closes in ${(autoCloseInMs + 999) / 1000} s"
    gate.status == GateStatus.OPEN -> "Closes by itself"
    gate.status == GateStatus.OPENING || gate.status == GateStatus.CLOSING ||
        gate.status == GateStatus.STOPPED -> "${(gate.position * 100).toInt()}% open"
    else -> ""
}

/**
 * Gate control panel drawn over the bottom of the camera screen: gate picture and state (or the
 * gate controller link status), Open, alarm, call, alerts, the access result for the last unknown
 * plate, the event log, the access list and the gate controller settings.
 */
@Composable
fun GatePanel(
    state: GateUiState,
    vm: GateViewModel,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val gate = state.gate
    var showLog by remember { mutableStateOf(false) }
    var showMenu by remember { mutableStateOf(false) }
    var showAccessList by remember { mutableStateOf(false) }
    var showCallNumber by remember { mutableStateOf(false) }
    var showGateController by remember { mutableStateOf(false) }
    // Plate from the "not allowed" banner being added to the access list.
    var addingDenied by remember { mutableStateOf<String?>(null) }

    val sirenFlash = rememberInfiniteTransition(label = "siren")
        .animateFloat(0f, 1f, infiniteRepeatable(tween(400), RepeatMode.Reverse), label = "flash")
    val borderColor = if (gate.sirenOn) RED.copy(alpha = 0.3f + 0.7f * sirenFlash.value) else Color.Transparent

    fun call() {
        vm.logCall()
        val uri = Uri.parse("tel:" + state.callNumber.filter { it.isDigit() || it == '+' })
        try {
            context.startActivity(Intent(Intent.ACTION_DIAL, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (_: ActivityNotFoundException) {
            // No dialer on this device (tablet): the call stays only in the log.
        }
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(PANEL_BG, RoundedCornerShape(16.dp))
            .border(3.dp, borderColor, RoundedCornerShape(16.dp))
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            GateGraphic(gate, Modifier.size(width = 88.dp, height = 44.dp))
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = "GATE " + gate.status.name,
                    color = statusColor(gate.status),
                    fontWeight = FontWeight.Bold,
                    style = MaterialTheme.typography.titleMedium
                )
                val detail = statusDetail(gate, state.autoCloseInMs, state.link.linkState)
                if (detail.isNotEmpty()) Text(detail, color = DIM, style = MaterialTheme.typography.bodySmall)
            }
            IconButton(onClick = { showLog = !showLog }) {
                Icon(Icons.Default.History, contentDescription = "Event log", tint = Color.White)
            }
            Box {
                IconButton(onClick = { showMenu = true }) {
                    Icon(Icons.Default.MoreVert, contentDescription = "Gate menu", tint = Color.White)
                }
                DropdownMenu(expanded = showMenu, onDismissRequest = { showMenu = false }) {
                    DropdownMenuItem(
                        text = { Text("Access list…") },
                        onClick = { showMenu = false; showAccessList = true }
                    )
                    DropdownMenuItem(
                        text = { Text("Call number…") },
                        onClick = { showMenu = false; showCallNumber = true }
                    )
                    DropdownMenuItem(
                        text = { Text("Gate controller…") },
                        onClick = { showMenu = false; showGateController = true }
                    )
                }
            }
        }

        if (gate.alerts.isNotEmpty()) {
            Banner(color = RED) {
                Text(
                    text = gate.alerts.last().message +
                        if (gate.alerts.size > 1) "  (+${gate.alerts.size - 1} more)" else "",
                    color = Color.White,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.weight(1f)
                )
                TextButton(onClick = vm::acknowledgeAlerts) { Text("OK", color = Color.White) }
            }
        }

        gate.lastDeniedPlate?.let { plate ->
            Banner(color = Color(0xFF37474F)) {
                Text(
                    "$plate is not allowed",
                    color = Color.White,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.weight(1f)
                )
                TextButton(onClick = vm::openForDenied) { Text("Open", color = AMBER) }
                TextButton(onClick = { addingDenied = plate }) {
                    Text("Add", color = GREEN)
                }
            }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
            PanelButton("Open", Modifier.weight(1f), onClick = vm::open)
            IconButton(onClick = vm::toggleSiren) {
                Icon(
                    Icons.Default.NotificationsActive,
                    contentDescription = if (gate.sirenOn) "Siren off" else "Siren on",
                    tint = if (gate.sirenOn) RED else Color.White
                )
            }
            IconButton(onClick = ::call) {
                Icon(Icons.Default.Call, contentDescription = "Call", tint = GREEN)
            }
        }

        if (showLog) EventLog(gate.events)
    }

    if (showAccessList) {
        AccessListScreen(state = state, vm = vm, onClose = { showAccessList = false })
    }
    if (showGateController) {
        GateControllerDialog(state = state, vm = vm, onDismiss = { showGateController = false })
    }
    if (showCallNumber) {
        CallNumberDialog(state.callNumber, onSave = vm::setCallNumber, onDismiss = { showCallNumber = false })
    }
    addingDenied?.let { plate ->
        AccessEntryEditor(
            entry = null,
            initialPlate = plate,
            existing = state.accessList,
            onSave = { p, note, until ->
                vm.saveEntry(null, p, note, until)
                // The car is waiting at the gate: let it in if the new entry allows it now.
                if (until == null || until >= System.currentTimeMillis()) vm.openForDenied()
                addingDenied = null
            },
            onDismiss = { addingDenied = null }
        )
    }
}

@Composable
private fun Banner(color: Color, content: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(color, RoundedCornerShape(8.dp))
            .padding(start = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        content = content
    )
}

@Composable
private fun PanelButton(text: String, modifier: Modifier, onClick: () -> Unit) {
    OutlinedButton(
        onClick = onClick,
        modifier = modifier,
        contentPadding = PaddingValues(horizontal = 4.dp, vertical = 8.dp)
    ) {
        Text(text, color = Color.White, maxLines = 1)
    }
}

/** Top-down sliding gate: two posts and a leaf that slides away as [GateSnapshot.position] grows. */
@Composable
private fun GateGraphic(gate: GateSnapshot, modifier: Modifier) {
    val color = statusColor(gate.status)
    Canvas(modifier) {
        val postW = 6.dp.toPx()
        val leafH = 14.dp.toPx()
        val midY = size.height / 2f
        val opening = size.width - 2 * postW
        // Posts
        drawRect(DIM, Offset(0f, midY - leafH), Size(postW, leafH * 2))
        drawRect(DIM, Offset(size.width - postW, midY - leafH), Size(postW, leafH * 2))
        // Leaf: slides out to the left as the gate opens.
        val leafLeft = postW - opening * gate.position
        val left = leafLeft.coerceAtLeast(0f)
        val right = (leafLeft + opening).coerceAtLeast(left)
        drawRect(color, Offset(left, midY - leafH / 2), Size(right - left, leafH))
    }
}

@Composable
private fun EventLog(events: List<GateEvent>) {
    val fmt = remember { SimpleDateFormat("HH:mm:ss", Locale.getDefault()) }
    LazyColumn(Modifier.fillMaxWidth().heightIn(max = 160.dp)) {
        items(events) { e ->
            val color = when (e.kind) {
                EventKind.ACCESS_GRANTED -> GREEN
                EventKind.ACCESS_DENIED -> AMBER
                EventKind.ALERT -> RED
                else -> DIM
            }
            Text(
                "${fmt.format(Date(e.wallMs))}  ${e.text}",
                color = color,
                fontSize = 12.sp,
                modifier = Modifier.padding(vertical = 1.dp)
            )
        }
    }
}

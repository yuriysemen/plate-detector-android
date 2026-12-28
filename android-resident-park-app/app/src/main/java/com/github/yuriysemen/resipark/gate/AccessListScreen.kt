package com.github.yuriysemen.resipark.gate

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SelectableDates
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

private val ACTIVE_GREEN = Color(0xFF2E7D32)
private val EXPIRING_AMBER = Color(0xFFEF6C00)
private val EXPIRED_RED = Color(0xFFC62828)

/** What an entry's validity looks like in the list. */
internal fun validityText(entry: AccessEntry, nowMs: Long): String {
    val until = entry.validUntilMs ?: return "Permanent"
    if (!entry.isActive(nowMs)) return "Expired ${AccessDates.format(until)}"
    return when (val days = AccessDates.daysLeft(nowMs, until)) {
        0 -> "Until today, ${AccessDates.format(until)}"
        1 -> "Until tomorrow, ${AccessDates.format(until)}"
        else -> "Until ${AccessDates.format(until)} ($days days)"
    }
}

private fun validityColor(entry: AccessEntry, nowMs: Long): Color {
    val until = entry.validUntilMs ?: return ACTIVE_GREEN
    return when {
        !entry.isActive(nowMs) -> EXPIRED_RED
        AccessDates.daysLeft(nowMs, until) <= 1 -> EXPIRING_AMBER
        else -> ACTIVE_GREEN
    }
}

/** Active entries first (permanent, then by end date), expired ones at the bottom. */
internal fun sortedForDisplay(entries: List<AccessEntry>, nowMs: Long): List<AccessEntry> =
    entries.sortedWith(
        compareBy<AccessEntry> { !it.isActive(nowMs) }
            .thenBy { it.validUntilMs ?: Long.MIN_VALUE }
            .thenBy { it.plate }
    )

/**
 * Full-screen list of plates that open the gate. Tap an entry to edit it, the bin to remove it,
 * "Add plate" for a new one. Shown as a full-screen dialog over the camera, which keeps running.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AccessListScreen(state: GateUiState, vm: GateViewModel, onClose: () -> Unit) {
    var editing by remember { mutableStateOf<EditTarget?>(null) }
    var confirmDelete by remember { mutableStateOf<AccessEntry?>(null) }
    val now = System.currentTimeMillis()
    val entries = sortedForDisplay(state.accessList, now)
    val expiredCount = entries.count { !it.isActive(now) }

    Dialog(
        onDismissRequest = onClose,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Scaffold(
            topBar = {
                TopAppBar(
                    title = { Text("Access list") },
                    navigationIcon = {
                        IconButton(onClick = onClose) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                        }
                    },
                    actions = {
                        if (expiredCount > 0) {
                            TextButton(onClick = vm::removeExpired) { Text("Remove expired ($expiredCount)") }
                        }
                    }
                )
            },
            floatingActionButton = {
                ExtendedFloatingActionButton(
                    onClick = { editing = EditTarget(entry = null, plate = "") },
                    icon = { Icon(Icons.Default.Add, contentDescription = null) },
                    text = { Text("Add plate") }
                )
            }
        ) { padding ->
          Column(Modifier.fillMaxSize().padding(padding)) {
            // "Every car allowed" (e.g. an exit camera): the list below is then ignored.
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { vm.setEveryCarAllowed(!state.everyCarAllowed) }
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    Text("Every car allowed", style = MaterialTheme.typography.titleMedium)
                    Text(
                        if (state.everyCarAllowed) "Every car opens the gate, read or not. The list below is ignored."
                        else "Only the plates below open the gate.",
                        style = MaterialTheme.typography.bodySmall
                    )
                }
                Switch(checked = state.everyCarAllowed, onCheckedChange = { vm.setEveryCarAllowed(it) })
            }
            HorizontalDivider()
            if (entries.isEmpty()) {
                Text(
                    if (state.everyCarAllowed) "No plates yet." else "No plates yet. Nobody opens the gate automatically.",
                    modifier = Modifier.padding(24.dp),
                    style = MaterialTheme.typography.bodyLarge
                )
            } else {
                LazyColumn(Modifier.fillMaxSize()) {
                    items(entries, key = { it.id }) { entry ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { editing = EditTarget(entry, entry.plate) }
                                .padding(start = 16.dp, top = 10.dp, bottom = 10.dp, end = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(
                                    entry.plate,
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold
                                )
                                if (entry.note.isNotBlank()) {
                                    Text(entry.note, style = MaterialTheme.typography.bodyMedium)
                                }
                                Text(
                                    validityText(entry, now),
                                    color = validityColor(entry, now),
                                    style = MaterialTheme.typography.bodySmall
                                )
                            }
                            IconButton(onClick = { confirmDelete = entry }) {
                                Icon(Icons.Default.Delete, contentDescription = "Remove ${entry.plate}")
                            }
                        }
                        HorizontalDivider()
                    }
                }
            }
          }
        }

        editing?.let { target ->
            AccessEntryEditor(
                entry = target.entry,
                initialPlate = target.plate,
                existing = state.accessList,
                onSave = { plate, note, until ->
                    vm.saveEntry(target.entry?.id, plate, note, until)
                    editing = null
                },
                onDismiss = { editing = null }
            )
        }

        confirmDelete?.let { entry ->
            AlertDialog(
                onDismissRequest = { confirmDelete = null },
                title = { Text("Remove ${entry.plate}?") },
                text = { Text("This car will no longer open the gate.") },
                confirmButton = {
                    TextButton(onClick = { vm.removeEntry(entry.id); confirmDelete = null }) { Text("Remove") }
                },
                dismissButton = { TextButton(onClick = { confirmDelete = null }) { Text("Cancel") } }
            )
        }
    }
}

private data class EditTarget(val entry: AccessEntry?, val plate: String)

/**
 * Add / edit one entry: plate, who it is, and either permanent access or access until a date
 * (quick picks for 1 day / 1 week / 1 month, or any date from a calendar).
 */
@OptIn(ExperimentalMaterial3Api::class, androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun AccessEntryEditor(
    entry: AccessEntry?,
    initialPlate: String,
    existing: List<AccessEntry>,
    onSave: (plate: String, note: String, validUntilMs: Long?) -> Unit,
    onDismiss: () -> Unit,
) {
    val now = remember { System.currentTimeMillis() }
    var plate by remember { mutableStateOf(initialPlate) }
    var note by remember { mutableStateOf(entry?.note.orEmpty()) }
    var temporary by remember { mutableStateOf(entry?.validUntilMs != null) }
    var until by remember { mutableStateOf(entry?.validUntilMs ?: AccessDates.endOfDayPlus(now, 7)) }
    var showPicker by remember { mutableStateOf(false) }

    val key = GateController.normalizePlate(plate)
    val duplicate = existing.firstOrNull { it.key == key && it.id != entry?.id }
    val untilInPast = temporary && until < now

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (entry == null) "Add plate" else "Edit plate") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = plate,
                    onValueChange = { plate = it },
                    label = { Text("Plate, e.g. AA 1234 BC") },
                    singleLine = true,
                    isError = duplicate != null,
                    supportingText = duplicate?.let { { Text("Already on the list. Saving updates that entry") } },
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters),
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = note,
                    onValueChange = { note = it },
                    label = { Text("Who (optional): flat, worker, tenant…") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                    modifier = Modifier.fillMaxWidth()
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Temporary access", style = MaterialTheme.typography.bodyLarge)
                        Text(
                            if (temporary) "Opens the gate until the end of the chosen day" else "Permanent",
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                    Switch(checked = temporary, onCheckedChange = { temporary = it })
                }
                if (temporary) {
                    OutlinedButton(onClick = { showPicker = true }, modifier = Modifier.fillMaxWidth()) {
                        Text("Until ${AccessDates.format(until)}")
                    }
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("Today" to 0, "1 day" to 1, "1 week" to 7, "1 month" to 30).forEach { (label, days) ->
                            AssistChip(
                                onClick = { until = AccessDates.endOfDayPlus(now, days) },
                                label = { Text(label) }
                            )
                        }
                    }
                    if (untilInPast) {
                        Text("This date has passed: the plate won't open the gate.", color = EXPIRED_RED,
                            style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onSave(plate, note, if (temporary) until else null) },
                enabled = key.isNotEmpty()
            ) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )

    if (showPicker) {
        val todayPicker = AccessDates.toPickerMs(now)
        val pickerState = rememberDatePickerState(
            initialSelectedDateMillis = AccessDates.toPickerMs(until),
            selectableDates = object : SelectableDates {
                override fun isSelectableDate(utcTimeMillis: Long) = utcTimeMillis >= todayPicker
            }
        )
        DatePickerDialog(
            onDismissRequest = { showPicker = false },
            confirmButton = {
                TextButton(onClick = {
                    pickerState.selectedDateMillis?.let { until = AccessDates.pickerToEndOfDay(it) }
                    showPicker = false
                }) { Text("OK") }
            },
            dismissButton = { TextButton(onClick = { showPicker = false }) { Text("Cancel") } }
        ) {
            DatePicker(state = pickerState)
        }
    }
}

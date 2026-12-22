package com.github.yuriysemen.resipark.gate

import android.app.Application
import android.content.Context
import android.os.SystemClock
import androidx.core.content.edit
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import com.github.yuriysemen.resipark.gate.ble.BleGateClient
import com.github.yuriysemen.resipark.gate.ble.BleGateDevice
import com.github.yuriysemen.resipark.gate.ble.BleGateProtocol
import com.github.yuriysemen.resipark.gate.ble.BleGateScanner
import com.github.yuriysemen.resipark.gate.ble.CommandSigner
import com.github.yuriysemen.resipark.gate.ble.FoundController
import com.github.yuriysemen.resipark.gate.ble.LinkState
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/** The "Gate controller" settings and link status (REQ-047 §8). */
data class GateLinkUi(
    val linkState: LinkState,
    val address: String,
    val secretSet: Boolean,
    /** The controller closes the gate this many seconds after it's fully open. */
    val autoCloseS: Int,
    val scanning: Boolean,
    val found: List<FoundController>,
    /** The controller's answer to the last command. */
    val lastResult: String?,
)

data class GateUiState(
    val gate: GateSnapshot,
    /**
     * When the gate will close: the gate controller's countdown in the "App closes the gate" mode.
     * Null when unknown (a gate operator doesn't report its own timer).
     */
    val autoCloseInMs: Long?,
    /** In the order they were added. */
    val accessList: List<AccessEntry>,
    val callNumber: String,
    val link: GateLinkUi,
)

/**
 * Owns the gate device and its [GateController] for the whole activity, so the gate keeps its state
 * (and its log) while Settings is open or the screen rotates. The device is the real gate through
 * the ESP32 controller ([BleGateDevice] + [BleGateClient]), set up in "Gate controller…". The
 * access list, the "call" number and the gate settings are kept in SharedPreferences. Everything
 * runs on the main thread.
 */
class GateViewModel(app: Application) : AndroidViewModel(app) {

    private val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private var address = prefs.getString(KEY_ADDRESS, "").orEmpty()
    private var secretHex = prefs.getString(KEY_SECRET, "").orEmpty()
    /** Always on (no "gate closes by itself" mode any more); an old 0 means the default. */
    private var autoCloseS = prefs.getInt(KEY_AUTO_CLOSE_S, 0).let {
        if (it <= 0) BleGateProtocol.DEFAULT_AUTO_CLOSE_S else it
    }

    private var client: BleGateClient? = null
    private var bleDevice: BleGateDevice? = null
    private var gate: GateDevice = buildDevice()
    private var controller = GateController(gate)

    private val scanner = BleGateScanner(app)
    private var scanning = false
    private var found: List<FoundController> = emptyList()

    private var accessList: List<AccessEntry> = loadAccessList()
    private var callNumber: String = prefs.getString(KEY_CALL_NUMBER, "").orEmpty()

    private val _state = MutableStateFlow(buildState())
    val state: StateFlow<GateUiState> = _state.asStateFlow()

    init {
        prefs.edit { remove(KEY_LEGACY_SOURCE) }
        controller.accessList = accessList
        client?.start()
        viewModelScope.launch {
            while (isActive) {
                controller.tick(now())
                publish()
                delay(TICK_MS)
            }
        }
    }

    fun open() = act { controller.open(now(), "button") }
    fun toggleSiren() = act { controller.setSiren(!_state.value.gate.sirenOn, "button") }
    fun acknowledgeAlerts() = act { controller.acknowledgeAlerts() }
    fun logCall() = act { controller.logCall(callNumber.ifBlank { "(no number set)" }) }

    fun openForDenied() = act { controller.acceptDenied(now()) }

    /** Plate numbers resolved in one camera frame. */
    fun onPlatesRecognized(plates: List<String>) {
        if (plates.isEmpty()) return
        // A car is still in front of the gate: don't let an app-controlled close start now.
        if (gate.autoCloseInMs != null) gate.hold(HOLD_WHILE_IN_VIEW_S)
        act { plates.forEach { controller.onPlateRecognized(it, now()) } }
    }

    /**
     * Adds an entry ([id] null) or replaces the one with [id]. A plate is never on the list twice:
     * adding a plate that's already there updates that entry instead.
     */
    fun saveEntry(id: String?, plate: String, note: String, validUntilMs: Long?) = act {
        val display = plate.trim().uppercase()
        val key = GateController.normalizePlate(display)
        if (key.isEmpty()) return@act
        val targetId = id ?: accessList.firstOrNull { it.key == key }?.id ?: UUID.randomUUID().toString()
        val entry = AccessEntry(targetId, display, note.trim(), validUntilMs)
        accessList = if (accessList.any { it.id == targetId }) {
            accessList.map { if (it.id == targetId) entry else it }
        } else {
            accessList + entry
        }
        // An edit may have changed the plate to one another entry already has.
        accessList = accessList.filter { it.id == targetId || it.key != key }
        saveAccessList()
    }

    fun removeEntry(id: String) = act {
        accessList = accessList.filterNot { it.id == id }
        saveAccessList()
    }

    fun removeExpired() = act {
        val now = System.currentTimeMillis()
        accessList = accessList.filter { it.isActive(now) }
        saveAccessList()
    }

    fun setCallNumber(number: String) = act {
        callNumber = number.trim()
        prefs.edit { putString(KEY_CALL_NUMBER, callNumber) }
    }

    // ---- Gate controller settings ----

    /** Saves a controller picked from the scan list. */
    fun setGateAddress(newAddress: String) = act {
        stopScan()
        address = newAddress
        prefs.edit { putString(KEY_ADDRESS, newAddress) }
        rebuildGate()
    }

    /** Returns false (and keeps the old one) if [hex] isn't a 64-character secret. */
    fun setSecret(hex: String): Boolean {
        if (CommandSigner.parseSecret(hex) == null) return false
        act {
            secretHex = hex.trim().lowercase()
            prefs.edit { putString(KEY_SECRET, secretHex) }
            rebuildGate()
        }
        return true
    }

    /** The gate controller closes the gate [seconds] after it's fully open (always on). */
    fun setAutoClose(seconds: Int) = act {
        autoCloseS = seconds.coerceIn(BleGateProtocol.AUTO_CLOSE_MIN_S, BleGateProtocol.AUTO_CLOSE_MAX_S)
        prefs.edit { putInt(KEY_AUTO_CLOSE_S, autoCloseS) }
        gate.setAppAutoClose(autoCloseS)
    }

    fun startScan() = act {
        found = emptyList()
        scanning = scanner.start { list ->
            found = list
            publish()
        }
    }

    fun stopScan() = act {
        scanner.stop()
        scanning = false
    }

    /** After the user granted the Bluetooth permissions: connect now instead of at the next retry. */
    fun onBluetoothPermissionsGranted() = act { rebuildGate() }

    override fun onCleared() {
        scanner.stop()
        client?.stop()
        super.onCleared()
    }

    // ---- Internals ----

    private inline fun act(block: () -> Unit) {
        block()
        controller.tick(now())
        publish()
    }

    private fun publish() {
        _state.value = buildState()
    }

    private fun buildState() = GateUiState(
        gate = controller.snapshot(),
        autoCloseInMs = gate.autoCloseInMs,
        accessList = accessList,
        callNumber = callNumber,
        link = GateLinkUi(
            linkState = bleDevice?.linkState ?: LinkState.NOT_SET_UP,
            address = address,
            secretSet = secretHex.isNotEmpty(),
            autoCloseS = autoCloseS,
            scanning = scanning,
            found = found,
            lastResult = bleDevice?.lastResult,
        ),
    )

    /** The device for the current settings; starts nothing (the caller starts [client]). */
    private fun buildDevice(): GateDevice {
        client = null
        bleDevice = null
        val secret = CommandSigner.parseSecret(secretHex.ifEmpty { BleGateProtocol.DEV_SECRET_HEX })
        val device: GateDevice = if (secret != null && address.isNotEmpty()) {
            lateinit var ble: BleGateDevice
            val c = BleGateClient(getApplication(), address, object : BleGateClient.Listener {
                override fun onLinkState(state: LinkState) = act { ble.onLinkState(state) }
                override fun onInfo(json: String) = act { ble.onInfo(json) }
                override fun onState(json: String) = act { ble.onState(json, now()) }
                override fun onResult(text: String) = act { ble.onResult(text) }
            })
            ble = BleGateDevice(secret, { line -> c.write(line) }, startNowMs = now())
            client = c
            bleDevice = ble
            ble
        } else {
            // No controller chosen yet: an offline placeholder, so the panel says so.
            BleGateDevice(ByteArray(32), { }, startNowMs = now()).also {
                it.onLinkState(LinkState.NOT_SET_UP)
                bleDevice = it
            }
        }
        device.setAppAutoClose(autoCloseS)
        return device
    }

    /** Swaps the device after a settings change. The log starts again; the access list stays. */
    private fun rebuildGate() {
        client?.stop()
        gate = buildDevice()
        controller = GateController(gate).also { it.accessList = accessList }
        client?.start()
    }

    private fun loadAccessList(): List<AccessEntry> {
        prefs.getString(KEY_ACCESS_LIST, null)?.let { json ->
            return runCatching {
                val arr = JSONArray(json)
                (0 until arr.length()).map { i ->
                    val o = arr.getJSONObject(i)
                    AccessEntry(
                        id = o.getString("id"),
                        plate = o.getString("plate"),
                        note = o.optString("note", ""),
                        validUntilMs = if (o.isNull("validUntilMs")) null else o.getLong("validUntilMs"),
                    )
                }
            }.getOrDefault(emptyList())
        }
        // First run, or the earlier plain residents list (one plate per line): all permanent.
        val plates = prefs.getString(KEY_LEGACY_RESIDENTS, null)
            ?.split('\n')?.map { it.trim() }?.filter { it.isNotEmpty() }
            ?: DEMO_PLATES
        return plates.map { AccessEntry(UUID.randomUUID().toString(), it, "", null) }
    }

    private fun saveAccessList() {
        controller.accessList = accessList
        val arr = JSONArray()
        accessList.forEach { e ->
            arr.put(
                JSONObject()
                    .put("id", e.id)
                    .put("plate", e.plate)
                    .put("note", e.note)
                    .put("validUntilMs", e.validUntilMs ?: JSONObject.NULL)
            )
        }
        prefs.edit {
            putString(KEY_ACCESS_LIST, arr.toString())
            remove(KEY_LEGACY_RESIDENTS)
        }
    }

    private companion object {
        const val PREFS = "gate_prefs"
        const val KEY_ACCESS_LIST = "access_list"
        const val KEY_LEGACY_RESIDENTS = "residents"
        const val KEY_CALL_NUMBER = "call_number"
        /** Earlier builds: "dummy gate" or "Bluetooth". No longer read; removed on start. */
        const val KEY_LEGACY_SOURCE = "gate_source"
        const val KEY_ADDRESS = "gate_address"
        const val KEY_SECRET = "gate_secret"
        const val KEY_AUTO_CLOSE_S = "gate_auto_close_s"
        const val HOLD_WHILE_IN_VIEW_S = 10
        const val TICK_MS = 100L
        val DEMO_PLATES = listOf("AA 1234 BC", "KA 0001 AB")

        fun now() = SystemClock.elapsedRealtime()
    }
}

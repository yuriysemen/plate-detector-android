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
import com.github.yuriysemen.resipark.monitor.IpAllowList
import com.github.yuriysemen.resipark.monitor.MonitorConfig
import com.github.yuriysemen.resipark.monitor.MonitorHub
import com.github.yuriysemen.resipark.monitor.MonitorSettings
import com.github.yuriysemen.resipark.monitor.PairedMonitor
import com.github.yuriysemen.resipark.monitor.protocol.MonitorProtocol
import com.github.yuriysemen.resipark.monitor.protocol.PairingInfo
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
    /** The gate has one step-by-step input (open / stop / close) on relay 3. */
    val singleInput: Boolean,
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
    /** Every car opens the gate (exit camera); the access list is ignored. */
    val everyCarAllowed: Boolean,
    /** "Siren (alarm)" setting (REQ-049): off hides the siren button and never sounds it. */
    val alarmEnabled: Boolean,
    val link: GateLinkUi,
)

/**
 * Owns the gate device and its [GateController] for the whole activity, so the gate keeps its state
 * (and its log) while Settings is open or the screen rotates. The device is the real gate through
 * the ESP32 controller ([BleGateDevice] + [BleGateClient]), set up in "Gate controller…". The
 * access list, and the gate settings are kept in SharedPreferences. Everything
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

    private var singleInput = prefs.getBoolean(KEY_SINGLE_INPUT, false)

    private var client: BleGateClient? = null
    private var bleDevice: BleGateDevice? = null
    private var gate: GateDevice = buildDevice()
    private var controller = GateController(gate)

    private val scanner = BleGateScanner(app)
    private var scanning = false
    private var found: List<FoundController> = emptyList()

    private var accessList: List<AccessEntry> = loadAccessList()
    private var everyCarAllowed: Boolean = prefs.getBoolean(KEY_EVERY_CAR, false)
    private var alarmEnabled: Boolean = prefs.getBoolean(KEY_ALARM, true)

    private val _state = MutableStateFlow(buildState())
    val state: StateFlow<GateUiState> = _state.asStateFlow()

    // ---- Gate Monitor (REQ-048) ----

    private val monitorSettings = MonitorSettings(app)
    private val _monitorConfig = MutableStateFlow(monitorSettings.load())
    val monitorConfig: StateFlow<MonitorConfig> = _monitorConfig.asStateFlow()

    /** Access list check for the monitor's box colours; read from the camera analysis thread. */
    @Volatile private var allowCheck: (String) -> Boolean = { false }

    val monitor = MonitorHub(app, object : MonitorHub.Bridge {
        override fun openByMonitor(name: String): String {
            var answer = "Open sent"
            act {
                controller.open(now(), "by monitor $name")
                if (!gate.online) answer = "Not opened: gate controller not connected"
            }
            return answer
        }
        override fun closeByMonitor(name: String): String {
            var answer = ""
            act { answer = controller.close("by monitor $name") }
            return answer
        }
        override fun sirenOffByMonitor(name: String): String {
            var answer = ""
            act { answer = controller.sirenOff("by monitor $name") }
            return answer
        }
        override fun log(text: String) = act { controller.logInfo(text) }
        override fun isAllowed(plate: String): Boolean = allowCheck(plate)
    })

    init {
        prefs.edit { remove(KEY_LEGACY_SOURCE); remove("call_number") }  // both features removed
        controller.accessList = accessList
        controller.everyCarAllowed = everyCarAllowed
        controller.setAlarmEnabled(alarmEnabled, log = false)
        client?.start()
        updateAllowCheck()
        monitor.apply(_monitorConfig.value)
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

    fun openForDenied() = act { controller.acceptDenied(now()) }

    /** Plate numbers resolved in one camera frame, and how many plates in it weren't read. */
    fun onPlatesRecognized(plates: List<String>, unread: Int = 0) {
        if (plates.isEmpty() && unread == 0) return
        // A car is still in front of the gate: the countdown runs again from the user's close
        // delay (it only ever extends, never shortens). Not a fixed 10 s: with a 5 s delay that
        // doubled the wait after a second scan.
        if (gate.autoCloseInMs != null) gate.hold(autoCloseS)
        act {
            plates.forEach { controller.onPlateRecognized(it, now()) }
            if (unread > 0 && plates.isEmpty()) controller.onUnreadPlate(now())
        }
    }

    fun setEveryCarAllowed(on: Boolean) = act {
        everyCarAllowed = on
        controller.everyCarAllowed = on
        updateAllowCheck()
        prefs.edit { putBoolean(KEY_EVERY_CAR, on) }
        controller.logInfo(if (on) "Every car allowed: on" else "Every car allowed: off (access list)")
    }

    /** The "Siren (alarm)" setting (REQ-049). */
    fun setAlarmEnabled(on: Boolean) = act {
        alarmEnabled = on
        controller.setAlarmEnabled(on)
        prefs.edit { putBoolean(KEY_ALARM, on) }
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

    /** Gate input mode: one step-by-step input on relay 3 (true) or separate OPEN / CLOSE inputs. */
    fun setSingleInput(on: Boolean) = act {
        singleInput = on
        prefs.edit { putBoolean(KEY_SINGLE_INPUT, on) }
        gate.setSingleInput(on)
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

    // ---- Monitoring settings (⋮ → Monitoring…) ----

    private fun updateMonitorConfig(change: (MonitorConfig) -> MonitorConfig) {
        val c = change(_monitorConfig.value).let { if (it.allowList.isEmpty()) it.copy(enabled = false) else it }
        monitorSettings.save(c)
        _monitorConfig.value = c
        monitor.apply(c)
    }

    /** Can only turn on with at least one allowed address. */
    fun setMonitoringEnabled(on: Boolean) = updateMonitorConfig { it.copy(enabled = on && it.allowList.isNotEmpty()) }

    /** Returns false if [entry] isn't a valid address or pattern. */
    fun addAllowedAddress(entry: String): Boolean {
        val e = IpAllowList.parseEntry(entry) ?: return false
        updateMonitorConfig { if (e in it.allowList) it else it.copy(allowList = it.allowList + e) }
        return true
    }

    fun removeAllowedAddress(entry: String) = updateMonitorConfig { it.copy(allowList = it.allowList - entry) }

    fun setGateName(name: String) = updateMonitorConfig { it.copy(gateName = name.trim().ifEmpty { "Gate" }) }

    fun setTalkVolume(v: Float) = updateMonitorConfig { it.copy(talkVolume = v.coerceIn(0f, 1f)) }

    /**
     * Pairs a new monitor called [name]: creates its id and secret, and returns the text for the
     * QR code the monitor scans. [host] is this phone's address put in the code.
     */
    fun pairMonitor(name: String, host: String): String {
        val m = PairedMonitor(
            idHex = MonitorProtocol.toHex(MonitorProtocol.randomBytes(MonitorProtocol.ID_LEN)),
            name = name.trim().ifEmpty { "Monitor" },
            secretHex = MonitorProtocol.toHex(MonitorProtocol.randomBytes(MonitorProtocol.SECRET_LEN)),
            mayControl = true,
            mayListen = true,
            mayTalk = true,
        )
        updateMonitorConfig { it.copy(monitors = it.monitors + m) }
        act { controller.logInfo("Monitor paired: ${m.name}") }
        val c = _monitorConfig.value
        return PairingInfo(host, MonitorProtocol.PORT, c.gateIdHex, c.gateName, m.idHex, m.secretHex, m.name).toText()
    }

    fun removeMonitor(idHex: String) = updateMonitorConfig { c -> c.copy(monitors = c.monitors.filterNot { it.idHex == idHex }) }

    fun removeAllMonitors() = updateMonitorConfig { it.copy(monitors = emptyList()) }

    fun setMonitorMayControl(idHex: String, may: Boolean) = updateMonitorConfig { c ->
        c.copy(monitors = c.monitors.map { if (it.idHex == idHex) it.copy(mayControl = may) else it })
    }

    fun setMonitorMayListen(idHex: String, may: Boolean) = updateMonitorConfig { c ->
        c.copy(monitors = c.monitors.map { if (it.idHex == idHex) it.copy(mayListen = may) else it })
    }

    fun setMonitorMayTalk(idHex: String, may: Boolean) = updateMonitorConfig { c ->
        c.copy(monitors = c.monitors.map { if (it.idHex == idHex) it.copy(mayTalk = may) else it })
    }

    override fun onCleared() {
        monitor.shutdown()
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
        if (monitor.hasClients) monitor.publishStatus(monitorStatus(_state.value))
    }

    private fun updateAllowCheck() {
        val list = accessList
        val every = everyCarAllowed
        allowCheck = { plate ->
            every || GateController.normalizePlate(plate).let { key ->
                list.any { it.key == key && it.isActive(System.currentTimeMillis()) }
            }
        }
    }

    /** The gate status a monitor shows (REQ-048 §6). */
    private fun monitorStatus(s: GateUiState): JSONObject = JSONObject()
        .put("gate", s.gate.status.name)
        .put("position", s.gate.position.toDouble())
        .put("siren", s.gate.sirenOn)
        .put("alarm", s.alarmEnabled)
        .put("autoCloseInS", s.autoCloseInMs?.let { (it + 999) / 1000 } ?: -1)
        .put("controllerOnline", gate.online)
        .put("link", s.link.linkState.name)
        .put("everyCar", s.everyCarAllowed)
        .put("alerts", JSONArray().apply { s.gate.alerts.forEach { put(it.message) } })
        .put("recent", JSONArray().apply {
            s.gate.recentPlates.forEach {
                put(JSONObject().put("plate", it.plate).put("decision", it.decision.name)
                    .put("detail", it.detail).put("t", it.wallMs))
            }
        })

    private fun buildState() = GateUiState(
        gate = controller.snapshot(),
        autoCloseInMs = gate.autoCloseInMs,
        accessList = accessList,
        everyCarAllowed = everyCarAllowed,
        alarmEnabled = alarmEnabled,
        link = GateLinkUi(
            linkState = bleDevice?.linkState ?: LinkState.NOT_SET_UP,
            address = address,
            secretSet = secretHex.isNotEmpty(),
            autoCloseS = autoCloseS,
            singleInput = singleInput,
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
        device.setSingleInput(singleInput)
        return device
    }

    /** Swaps the device after a settings change. The log starts again; the access list stays. */
    private fun rebuildGate() {
        client?.stop()
        gate = buildDevice()
        controller = GateController(gate).also {
            it.accessList = accessList
            it.everyCarAllowed = everyCarAllowed
            it.setAlarmEnabled(alarmEnabled, log = false)
        }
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
        updateAllowCheck()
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
        /** Earlier builds: "dummy gate" or "Bluetooth". No longer read; removed on start. */
        const val KEY_LEGACY_SOURCE = "gate_source"
        const val KEY_ADDRESS = "gate_address"
        const val KEY_SECRET = "gate_secret"
        const val KEY_EVERY_CAR = "every_car_allowed"
        const val KEY_ALARM = "alarm_enabled"
        const val KEY_AUTO_CLOSE_S = "gate_auto_close_s"
        const val KEY_SINGLE_INPUT = "gate_single_input"
        const val TICK_MS = 100L
        val DEMO_PLATES = listOf("AA 1234 BC", "KA 0001 AB")

        fun now() = SystemClock.elapsedRealtime()
    }
}

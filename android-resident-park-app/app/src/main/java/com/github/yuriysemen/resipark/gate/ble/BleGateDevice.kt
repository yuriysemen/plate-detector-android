package com.github.yuriysemen.resipark.gate.ble

import com.github.yuriysemen.resipark.gate.GateCommand
import com.github.yuriysemen.resipark.gate.GateDevice
import com.github.yuriysemen.resipark.gate.GateMotion

/** Where the Bluetooth connection to the gate controller is. */
enum class LinkState {
    /** No controller chosen yet, or no secret. */
    NOT_SET_UP,
    NO_PERMISSION,
    BLUETOOTH_OFF,
    CONNECTING,
    /** Waiting for the user to enter the controller's PIN in the system dialog. */
    PAIRING,
    READY,
    /** Lost; reconnecting by itself. */
    DISCONNECTED,
}

/** Sends one signed command line to the controller's `command` characteristic. */
fun interface GateLink {
    fun write(line: String)
}

/**
 * The real gate, through the ESP32 gate controller over Bluetooth LE (REQ-047 §8). It turns the
 * controller's `state` notifications into the [GateDevice] view [GateController] already uses:
 * the two reed switches, plus a motion worked out from which end the gate left. Commands are
 * signed with [CommandSigner]. Pure Kotlin: the Android Bluetooth side is [BleGateClient], which
 * feeds this class on the main thread.
 */
class BleGateDevice(
    secret: ByteArray,
    private val link: GateLink,
    /** A full travel of the gate. Longer than this between the ends counts as stopped part-way. */
    private val travelMs: Long = 20_000L,
    /** No `state` for this long (it's sent at least every 5 s) means the controller is offline. */
    private val offlineAfterMs: Long = 15_000L,
    startNowMs: Long = 0L,
) : GateDevice {

    private val signer = CommandSigner(secret)
    private var nowMs = startNowMs
    private var state: GateStateMessage? = null
    private var lastStateAtMs: Long? = null
    private var lastEnd: String? = null
    private var motionSinceMs = startNowMs
    private var desiredAutoCloseS = 0
    private var configSentFor: Int? = null
    private var desiredSingleInput = false
    private var inputSentFor: Boolean? = null
    private var sirenWanted = false
    private var lastSirenSentMs = Long.MIN_VALUE / 2
    private var lastHoldMs = Long.MIN_VALUE / 2

    var linkState: LinkState = LinkState.CONNECTING
        private set

    /** The controller's answer to the last command, e.g. "OK OPEN" or "ERR busy". */
    var lastResult: String? = null
        private set

    override var motion: GateMotion = GateMotion.IDLE
        private set

    override val online: Boolean
        get() = linkState == LinkState.READY && signer.ready &&
            lastStateAtMs?.let { nowMs - it < offlineAfterMs } == true

    override val closedSwitch: Boolean get() = state?.closedSwitch ?: false
    override val openSwitch: Boolean get() = state?.openSwitch ?: false

    override val position: Float
        get() {
            if (closedSwitch && !openSwitch) return 0f
            if (openSwitch && !closedSwitch) return 1f
            val frac = ((nowMs - motionSinceMs).toFloat() / travelMs).coerceIn(0.1f, 0.9f)
            return when (motion) {
                GateMotion.OPENING -> frac
                GateMotion.CLOSING -> 1f - frac
                GateMotion.IDLE -> 0.5f
            }
        }

    override val autoCloseInMs: Long?
        get() = if (!online) null else state?.autoCloseInS?.takeIf { it >= 0 }?.let { it * 1000L }

    override val closeFailed: Boolean get() = state?.closeFailed == true

    // ---- From BleGateClient ----

    fun onLinkState(newState: LinkState) {
        linkState = newState
        if (newState != LinkState.READY) {
            configSentFor = null
            inputSentFor = null
        }
    }

    /** The controller's `info` JSON, read after every connect: carries the boot nonce. */
    fun onInfo(json: String) {
        val nonce = GateStateMessage.fields(json)["nonce"]?.trim('"') ?: return
        signer.reset(nonce)
    }

    fun onState(json: String, nowMs: Long) {
        val msg = GateStateMessage.parse(json) ?: return
        this.nowMs = nowMs
        val previous = state?.gate
        when (msg.gate) {
            "closed", "open" -> {
                motion = GateMotion.IDLE
                lastEnd = msg.gate
            }
            "between" -> if (previous != null && previous != "between") {
                motion = if (lastEnd == "open") GateMotion.CLOSING else GateMotion.OPENING
                motionSinceMs = nowMs
            }
            else -> motion = GateMotion.IDLE // fault
        }
        state = msg
        lastStateAtMs = nowMs
        syncAutoClose()
        syncInput()
    }

    fun onResult(text: String) {
        lastResult = text
        if (text.startsWith("ERR")) refusals += text
    }

    private val refusals = mutableListOf<String>()

    override fun takeRefusals(): List<String> = refusals.toList().also { refusals.clear() }

    // ---- GateDevice ----

    override fun send(command: GateCommand) {
        when (command) {
            GateCommand.OPEN -> sendSigned("OPEN")
            GateCommand.CLOSE -> sendSigned("CLOSE")
        }
    }

    override fun setSiren(on: Boolean) {
        sirenWanted = on
        sendSigned(if (on) "SIREN ON" else "SIREN OFF")
        lastSirenSentMs = nowMs
    }

    override fun hold(seconds: Int) {
        if ((state?.autoCloseInS ?: -1) < 0 || nowMs - lastHoldMs < HOLD_MIN_GAP_MS) return
        if (sendSigned("HOLD $seconds")) lastHoldMs = nowMs
    }

    override fun setAppAutoClose(seconds: Int) {
        desiredAutoCloseS = seconds
        configSentFor = null
        syncAutoClose()
    }

    override fun setSingleInput(on: Boolean) {
        desiredSingleInput = on
        inputSentFor = null
        syncInput()
    }

    override fun tick(nowMs: Long) {
        this.nowMs = nowMs
        // Between the ends for longer than a full travel: stopped part-way.
        if (motion != GateMotion.IDLE && nowMs - motionSinceMs > travelMs) motion = GateMotion.IDLE
        // The controller turns the siren off by itself after 60 s; keep it going while wanted.
        if (sirenWanted && online && nowMs - lastSirenSentMs >= SIREN_REFRESH_MS) {
            sendSigned("SIREN ON")
            lastSirenSentMs = nowMs
        }
    }

    // ---- Internals ----

    /** Tells the controller the "Gate closing" setting when it reports a different one. */
    private fun syncAutoClose() {
        val s = state ?: return
        if (!online || s.autoCloseS == desiredAutoCloseS || configSentFor == desiredAutoCloseS) return
        val cmd = if (desiredAutoCloseS == 0) "CONFIG AUTOCLOSE OFF" else "CONFIG AUTOCLOSE $desiredAutoCloseS"
        if (sendSigned(cmd)) configSentFor = desiredAutoCloseS
    }

    /**
     * Tells the controller the gate input mode when it reports a different one. Firmware older than
     * 0.2.0 reports none: it's then only told when single input is wanted (it answers "ERR bad
     * command", which shows in the log), so a separate-input setup keeps working quietly.
     */
    private fun syncInput() {
        val s = state ?: return
        val current = s.singleInput ?: false
        if (!online || current == desiredSingleInput || inputSentFor == desiredSingleInput) return
        if (sendSigned(if (desiredSingleInput) "CONFIG INPUT SINGLE" else "CONFIG INPUT SEPARATE")) {
            inputSentFor = desiredSingleInput
        }
    }

    private fun sendSigned(command: String): Boolean {
        if (linkState != LinkState.READY) return false
        val line = signer.sign(command) ?: return false
        link.write(line)
        return true
    }

    private companion object {
        const val HOLD_MIN_GAP_MS = 3_000L
        const val SIREN_REFRESH_MS = 30_000L
    }
}

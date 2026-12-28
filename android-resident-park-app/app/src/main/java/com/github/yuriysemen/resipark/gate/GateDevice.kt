package com.github.yuriysemen.resipark.gate

/**
 * The inputs of the gate operator that the app "presses" through a relay. There's no STOP: the
 * operator stops its own motor. Closing is normally done by the gate controller itself after the
 * close delay ([GateDevice.setAppAutoClose]); [CLOSE] is only sent when a Gate Monitor asks to close
 * early (REQ-048 §6a).
 */
enum class GateCommand { OPEN, CLOSE }

/** What the motor is doing right now. */
enum class GateMotion { IDLE, OPENING, CLOSING }

/**
 * The physical side of a gate: what the ESP32 would see and drive. The controller only talks to a
 * gate through this; the real one is [com.github.yuriysemen.resipark.gate.ble.BleGateDevice], the
 * ESP32 gate controller over Bluetooth LE.
 */
interface GateDevice {
    /** 0 = fully closed, 1 = fully open. Estimated (the gate only reports its end switches); for the panel picture. */
    val position: Float
    val motion: GateMotion

    /** Reed sensor at the closed end. */
    val closedSwitch: Boolean

    /** Reed sensor at the open end. */
    val openSwitch: Boolean

    fun send(command: GateCommand)

    /** Advances the device to [nowMs] (monotonic clock). */
    fun tick(nowMs: Long)

    /** False while the link to the gate controller is down. */
    val online: Boolean get() = true

    /** Time until the gate closes, when the device knows it; null otherwise. */
    val autoCloseInMs: Long? get() = null

    /** "App closes the gate" mode: the last close didn't reach the closed end. */
    val closeFailed: Boolean get() = false

    fun setSiren(on: Boolean) {}

    /** Refusals from the controller since the last call (e.g. "ERR busy"), oldest first. */
    fun takeRefusals(): List<String> = emptyList()

    /** Asks for at least [seconds] more before an app-controlled close (a car is still in view). */
    fun hold(seconds: Int) {}

    /** "Gate closing" setting: 0 = the gate closes by itself, else the app closes it after [seconds]. */
    fun setAppAutoClose(seconds: Int) {}

    /**
     * Gate input mode (esp32-gate-driver DESIGN.md §4.6): true = the gate has one step-by-step input
     * (open / stop / close / stop) on relay 3, and the controller pulses it only when that can't stop
     * the gate; false = separate OPEN (relay 1) and CLOSE (relay 3) inputs.
     */
    fun setSingleInput(on: Boolean) {}
}

package com.github.yuriysemen.resipark.gate

/**
 * Test double: a simulated sliding gate with no hardware behind it (the app itself only drives
 * the real gate controller). It behaves like a typical operator: a full
 * travel takes [travelMs], it stops at the end switches, and it closes by itself [autoCloseMs]
 * after it's fully open (another OPEN restarts that timer). It can also be opened by its own
 * controls, a remote or the control panel ([openWithRemote]), as the real gate can.
 */
class SimulatedGate(
    private val travelMs: Long = 8_000L,
    private val ownAutoCloseMs: Long = 15_000L,
    startNowMs: Long = 0L,
) : GateDevice {

    override var position: Float = 0f
        private set
    override var motion: GateMotion = GateMotion.IDLE
        private set

    private var lastTickMs = startNowMs

    /** The operator's own timer, or the app's delay in the "App closes the gate" mode. */
    private var autoCloseMs = ownAutoCloseMs

    /** When the operator's auto-close timer started (gate fully open), or null when not running. */
    private var openSinceMs: Long? = null

    /** Milliseconds until the gate closes by itself; null when it isn't waiting to. Demo display only. */
    override val autoCloseInMs: Long?
        get() = openSinceMs?.let { (it + autoCloseMs - lastTickMs).coerceAtLeast(0L) }

    override val closedSwitch: Boolean get() = position <= 0f
    override val openSwitch: Boolean get() = position >= 1f

    override fun send(command: GateCommand) {
        when (command) {
            GateCommand.OPEN -> if (openSwitch) {
                if (motion == GateMotion.IDLE) openSinceMs = lastTickMs // restart the timer
            } else {
                motion = GateMotion.OPENING
            }
            GateCommand.CLOSE -> if (!closedSwitch) {
                motion = GateMotion.CLOSING
                openSinceMs = null
            }
        }
    }

    /**
     * Someone opens the gate with its own controls (a remote or the control panel), not through
     * the app. To the gate it's the same as an OPEN; the app only sees the gate start moving.
     */
    fun openWithRemote() = send(GateCommand.OPEN)

    var sirenOn = false
        private set

    override fun setSiren(on: Boolean) { sirenOn = on }

    override fun setAppAutoClose(seconds: Int) {
        autoCloseMs = if (seconds > 0) seconds * 1000L else ownAutoCloseMs
    }

    override fun tick(nowMs: Long) {
        val dt = (nowMs - lastTickMs).coerceAtLeast(0L)
        lastTickMs = nowMs
        if (dt == 0L) return

        val step = dt.toFloat() / travelMs
        position = when (motion) {
            GateMotion.OPENING -> position + step
            GateMotion.CLOSING -> position - step
            GateMotion.IDLE -> position
        }.coerceIn(0f, 1f)

        if (motion == GateMotion.OPENING && openSwitch) {
            motion = GateMotion.IDLE
            openSinceMs = nowMs
        }
        if (motion == GateMotion.CLOSING && closedSwitch) motion = GateMotion.IDLE
        if (motion != GateMotion.IDLE || !openSwitch) openSinceMs = null

        // The operator's own auto-close.
        val since = openSinceMs
        if (since != null && nowMs - since >= autoCloseMs) {
            motion = GateMotion.CLOSING
            openSinceMs = null
        }
    }
}

package com.github.yuriysemen.resipark.gate.ble

import com.github.yuriysemen.resipark.gate.AlertType
import com.github.yuriysemen.resipark.gate.GateCommand
import com.github.yuriysemen.resipark.gate.GateController
import com.github.yuriysemen.resipark.gate.GateMotion
import com.github.yuriysemen.resipark.gate.GateStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BleGateDeviceTest {

    private val secret = CommandSigner.parseSecret(
        "00112233445566778899aabbccddeeff00112233445566778899aabbccddeeff"
    )!!

    private fun state(gate: String, autoclose: Int = 0, inS: Int = -1, failed: Int = 0): String {
        val closed = if (gate == "closed" || gate == "fault") 1 else 0
        val open = if (gate == "open" || gate == "fault") 1 else 0
        return """{"gate":"$gate","closed":$closed,"open":$open,"siren":0,"relays":[0,0,0,0],""" +
            """"autoclose":$autoclose,"autoclose_in":$inS,"close_failed":$failed,"uptime":1,"seq":1}"""
    }

    private class Rig(secret: ByteArray) {
        val written = mutableListOf<String>()
        val device = BleGateDevice(secret, { written += it })
        fun connect(nowMs: Long = 0, gate: String = "closed") {
            device.onInfo("""{"fw":"0.1.0","nonce":"0102030405060708","pulse_ms":500}""")
            device.onLinkState(LinkState.READY)
            device.onState(stateJson(gate), nowMs)
        }
        fun commands() = written.map { it.split(' ').drop(1).dropLast(1).joinToString(" ") }
        private fun stateJson(gate: String) =
            """{"gate":"$gate","closed":${if (gate == "closed") 1 else 0},"open":${if (gate == "open") 1 else 0},"autoclose":0,"autoclose_in":-1,"close_failed":0,"seq":1}"""
    }

    @Test
    fun signerMatchesFirmwareReferenceVector() {
        // Same vector as esp32-gate-driver/test/test_core (computed with Python's hmac).
        val signer = CommandSigner(secret) { 1_767_225_600_000L }  // clock at the counter's epoch
        signer.reset("0102030405060708")
        assertEquals("1 OPEN 51f86f4d23173b48", signer.sign("OPEN"))
        assertTrue(signer.sign("OPEN")!!.startsWith("2 OPEN "))
    }

    @Test
    fun restartedSignerContinuesAboveTheOldCounter() {
        // The controller keeps its session (same nonce) while the app restarts.
        var now = 1_767_225_600_000L + 60_000  // one minute after the epoch → 600
        val before = CommandSigner(secret) { now }
        before.reset("0102030405060708")
        val c1 = before.sign("OPEN")!!.substringBefore(' ').toLong()
        val c2 = before.sign("OPEN")!!.substringBefore(' ').toLong()  // same tenth → +1
        assertEquals(600L, c1)
        assertEquals(601L, c2)
        now += 5_000  // the app is reinstalled 5 s later
        val after = CommandSigner(secret) { now }
        after.reset("0102030405060708")
        assertTrue(after.sign("OPEN")!!.substringBefore(' ').toLong() > c2)
    }

    @Test
    fun signerNeedsNonceAndValidSecret() {
        assertNull(CommandSigner(secret).sign("OPEN"))
        assertNull(CommandSigner.parseSecret("abc"))
        assertNull(CommandSigner.parseSecret("zz" + "0".repeat(62)))
    }

    @Test
    fun parsesStateJson() {
        val m = GateStateMessage.parse(state("open", autoclose = 20, inS = 14))!!
        assertEquals("open", m.gate)
        assertTrue(m.openSwitch)
        assertFalse(m.closedSwitch)
        assertEquals(20, m.autoCloseS)
        assertEquals(14, m.autoCloseInS)
        assertNull(m.singleInput) // firmware before 0.2.0
        assertEquals(true, GateStateMessage.parse("""{"gate":"closed","input":"single"}""")!!.singleInput)
        assertEquals(false, GateStateMessage.parse("""{"gate":"closed","input":"separate"}""")!!.singleInput)
        assertNull(GateStateMessage.parse("{}"))
    }

    @Test
    fun openIsSignedAndOnlySentWhenReady() {
        val r = Rig(secret)
        r.device.send(GateCommand.OPEN)
        assertTrue(r.written.isEmpty())
        r.connect()
        r.device.send(GateCommand.OPEN)
        // Counter from the clock (see CommandSigner); the format is "<counter> OPEN <mac16>".
        assertEquals(1, r.written.size)
        assertTrue(Regex("""\d+ OPEN [0-9a-f]{16}""").matches(r.written.single()))
    }

    @Test
    fun motionFollowsReedChanges() {
        val r = Rig(secret)
        r.connect(0, "closed")
        assertEquals(GateMotion.IDLE, r.device.motion)
        assertEquals(0f, r.device.position)
        r.device.onState(state("between"), 1_000)
        assertEquals(GateMotion.OPENING, r.device.motion)
        r.device.onState(state("open"), 9_000)
        assertEquals(GateMotion.IDLE, r.device.motion)
        assertEquals(1f, r.device.position)
        r.device.onState(state("between"), 20_000)
        assertEquals(GateMotion.CLOSING, r.device.motion)
        r.device.tick(41_000) // longer than a full travel: stopped part-way
        assertEquals(GateMotion.IDLE, r.device.motion)
    }

    @Test
    fun offlineWithoutStateFor15s() {
        val r = Rig(secret)
        assertFalse(r.device.online)
        r.connect(0)
        assertTrue(r.device.online)
        r.device.tick(14_999)
        assertTrue(r.device.online)
        r.device.tick(15_000)
        assertFalse(r.device.online)
        r.device.onLinkState(LinkState.DISCONNECTED)
        r.device.onState(state("closed"), 15_100)
        assertFalse(r.device.online)
    }

    @Test
    fun autoCloseSettingIsSentWhenControllerDiffers() {
        val r = Rig(secret)
        r.device.setAppAutoClose(20)
        assertTrue(r.written.isEmpty()) // not connected yet
        r.connect()
        assertEquals(listOf("CONFIG AUTOCLOSE 20"), r.commands())
        r.device.onState(state("closed"), 100) // still reports 0: not sent twice
        assertEquals(1, r.written.size)
        r.device.onState(state("closed", autoclose = 20), 200)
        r.device.setAppAutoClose(0)
        assertEquals("CONFIG AUTOCLOSE OFF", r.commands().last())
    }

    @Test
    fun singleInputSettingIsSentWhenControllerDiffers() {
        val r = Rig(secret)
        r.device.setSingleInput(true)
        assertTrue(r.written.isEmpty()) // not connected yet
        r.connect()
        assertEquals(listOf("CONFIG INPUT SINGLE"), r.commands())
        r.device.onState(state("closed"), 100) // still reports separate: not sent twice
        assertEquals(1, r.written.size)
        val single = """{"gate":"closed","closed":1,"open":0,"autoclose":0,"autoclose_in":-1,"input":"single","seq":2}"""
        r.device.onState(single, 200)
        r.device.setSingleInput(false)
        assertEquals("CONFIG INPUT SEPARATE", r.commands().last())
    }

    @Test
    fun separateInputIsNotSentToOldFirmware() {
        val r = Rig(secret)
        r.device.setSingleInput(false)
        r.connect() // reports no "input" at all
        assertTrue(r.commands().none { it.startsWith("CONFIG INPUT") })
    }

    @Test
    fun holdOnlyWhileCountingAndThrottled() {
        val r = Rig(secret)
        r.device.setAppAutoClose(20)
        r.connect(0, "open")
        r.written.clear() // the CONFIG sent on connect
        r.device.hold(10)
        assertTrue(r.written.isEmpty()) // no countdown
        r.device.onState(state("open", autoclose = 20, inS = 18), 1_000)
        assertEquals(18_000L, r.device.autoCloseInMs)
        r.device.hold(10)
        r.device.tick(2_000)
        r.device.hold(10)
        r.device.tick(4_000)
        r.device.hold(10)
        assertEquals(listOf("HOLD 10", "HOLD 10"), r.commands())
    }

    @Test
    fun sirenIsRefreshedWhileWanted() {
        val r = Rig(secret)
        r.connect(0)
        r.device.setSiren(true)
        r.device.onState(state("closed"), 29_000)
        r.device.tick(29_000)
        r.device.onState(state("closed"), 30_000)
        r.device.tick(30_000)
        r.device.setSiren(false)
        assertEquals(listOf("SIREN ON", "SIREN ON", "SIREN OFF"), r.commands())
    }

    @Test
    fun controllerRaisesOfflineAndCloseFailedAlerts() {
        val r = Rig(secret)
        var wall = 0L
        val controller = GateController(r.device, wallClock = { wall })
        controller.tick(0)
        controller.tick(9_000)
        assertTrue(controller.snapshot().alerts.isEmpty())
        controller.tick(10_000)
        assertEquals(AlertType.GATE_OFFLINE, controller.snapshot().alerts.single().type)

        r.connect(11_000, "closed")
        controller.tick(11_000)
        assertTrue(controller.snapshot().alerts.isEmpty())
        assertEquals(GateStatus.CLOSED, controller.snapshot().status)

        r.device.onState(state("between", autoclose = 20, failed = 1), 12_000)
        controller.tick(12_000)
        assertEquals(AlertType.CLOSE_FAILED, controller.snapshot().alerts.single().type)
        controller.acknowledgeAlerts()
        controller.tick(12_500)
        assertTrue(controller.snapshot().alerts.isEmpty()) // not raised again for the same failure
    }

    @Test
    fun remoteOpeningSeenFromReeds() {
        val r = Rig(secret)
        val controller = GateController(r.device, wallClock = { 0L })
        r.connect(0, "closed")
        controller.tick(0)
        r.device.onState(state("between"), 1_000)
        controller.tick(1_000)
        assertEquals(GateStatus.OPENING, controller.snapshot().status)
        assertTrue(controller.snapshot().events.any { it.text == "Gate opened by remote or control panel" })
    }
}

class OpenWhileOfflineTest {
    @Test
    fun openWhileOfflineRaisesAnAlertAndRefusalsAreLogged() {
        val secret = CommandSigner.parseSecret("00".repeat(32))!!
        val written = mutableListOf<String>()
        val device = BleGateDevice(secret, { written += it })
        val controller = GateController(device, wallClock = { 0L })
        controller.open(0, "button")
        assertTrue(written.isEmpty())
        assertEquals(AlertType.NOT_OPENED, controller.snapshot().alerts.single().type)

        controller.acknowledgeAlerts()
        device.onInfo("""{"nonce":"0102030405060708"}""")
        device.onLinkState(LinkState.READY)
        device.onState("""{"gate":"closed","closed":1,"open":0,"autoclose":0,"autoclose_in":-1,"seq":1}""", 0)
        controller.open(0, "button")
        assertEquals(1, written.size)
        device.onResult("ERR busy")
        controller.tick(10)
        assertTrue(controller.snapshot().events.any { it.text == "Gate controller refused: ERR busy" })
    }
}

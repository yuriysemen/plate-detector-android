package com.github.yuriysemen.resipark.gate

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GateControllerTest {

    private var now = 0L
    private val gate = SimulatedGate(travelMs = 8_000L, startNowMs = 0L)
    private val controller = GateController(gate, GateController.Config(), wallClock = { now }).apply {
        accessList = listOf(AccessEntry("r1", "AA 1234 BC", "Flat 1", null))
    }

    /** Advances time in 100 ms ticks, like the view model does. */
    private fun run(ms: Long) {
        val end = now + ms
        while (now < end) {
            now += 100
            controller.tick(now)
        }
    }

    /** A plate read in two frames in a row: enough to confirm a rejection. */
    private fun seenTwice(plate: String) {
        controller.onPlateRecognized(plate, now)
        controller.onPlateRecognized(plate, now + 500)
    }

    private fun alertTypes() = controller.snapshot().alerts.map { it.type }

    @Test
    fun residentPlateOpensThenAutoCloses() {
        controller.onPlateRecognized("AA 1234 BC", now)
        assertEquals(GateStatus.OPENING, controller.status())
        run(8_100)
        assertEquals(GateStatus.OPEN, controller.status())
        assertTrue(gate.autoCloseInMs!! in 14_700L..15_000L)
        run(15_000) // the gate's own timer, not the app
        assertEquals(GateStatus.CLOSING, controller.status())
        run(8_100)
        assertEquals(GateStatus.CLOSED, controller.status())
        assertTrue(alertTypes().isEmpty())
    }

    @Test
    fun unknownPlateIsRefused() {
        seenTwice("BC 9999 AA")
        run(500)
        assertEquals(GateStatus.CLOSED, controller.status())
        assertEquals("BC 9999 AA", controller.snapshot().lastDeniedPlate)
        assertEquals(EventKind.ACCESS_DENIED, controller.snapshot().events.first().kind)
    }

    @Test
    fun samePlateIsIgnoredDuringCooldown() {
        controller.onPlateRecognized("BC 9999 AA", now)
        controller.onPlateRecognized("BC 9999 AA", now + 1_000)
        assertEquals(1, controller.snapshot().events.count { it.kind == EventKind.ACCESS_DENIED })
    }

    @Test
    fun cyrillicAndSpacingMatchResident() {
        assertEquals("AA1234BC", GateController.normalizePlate("аа 1234 вс"))
        controller.onPlateRecognized("АА1234ВС", now)
        assertEquals(GateStatus.OPENING, controller.status())
    }

    @Test
    fun openWhileOpenRestartsTheGatesOwnTimer() {
        controller.open(now, "test")
        run(8_100 + 10_000)
        controller.onPlateRecognized("AA 1234 BC", now) // resident arrives while it's still open
        run(10_000)
        assertEquals(GateStatus.OPEN, controller.status())
        run(5_100)
        assertEquals(GateStatus.CLOSING, controller.status())
        assertTrue(controller.snapshot().events.any { it.text == "Gate closing" })
    }

    @Test
    fun temporaryAccessOpensUntilItsEndDate() {
        now = 1_000_000L
        controller.accessList = listOf(AccessEntry("w1", "BC 5555 AA", "Plumber", validUntilMs = now + 60_000))
        controller.onPlateRecognized("BC 5555 AA", now)
        assertEquals(GateStatus.OPENING, controller.status())
        assertEquals(EventKind.ACCESS_GRANTED, controller.snapshot().events.last { it.kind != EventKind.COMMAND }.kind)
    }

    @Test
    fun expiredAccessIsRefusedWithReason() {
        now = 1_000_000L
        controller.accessList = listOf(AccessEntry("w1", "BC 5555 AA", "Plumber", validUntilMs = now - 1))
        seenTwice("BC 5555 AA")
        run(500)
        assertEquals(GateStatus.CLOSED, controller.status())
        val e = controller.snapshot().events.first { it.kind == EventKind.ACCESS_DENIED }
        assertTrue(e.text.contains("expired"))
        assertEquals("BC 5555 AA", controller.snapshot().lastDeniedPlate)
    }

    @Test
    fun activeEntryWinsOverExpiredDuplicate() {
        now = 1_000_000L
        controller.accessList = listOf(
            AccessEntry("old", "BC 5555 AA", "", validUntilMs = now - 1),
            AccessEntry("new", "BC5555AA", "", validUntilMs = null),
        )
        controller.onPlateRecognized("BC 5555 AA", now)
        assertEquals(GateStatus.OPENING, controller.status())
    }

    @Test
    fun recentPlatesShowDecisionsNewestFirstAndKeepThree() {
        controller.onPlateRecognized("AA 1234 BC", now)
        seenTwice("BC 0001 AA")
        seenTwice("BC 0002 AA")
        seenTwice("BC 0003 AA")
        val recent = controller.snapshot().recentPlates
        assertEquals(listOf("BC 0003 AA", "BC 0002 AA", "BC 0001 AA"), recent.map { it.plate })
        // The gate was opening for AA 1234 BC, so they came in behind it.
        assertTrue(recent.all { it.decision == PlateDecision.FOLLOWED_IN })
    }

    @Test
    fun samePlateNotRepeatedWithinTwoMinutes() {
        controller.onPlateRecognized("AA 1234 BC", now)
        run(119_000)
        controller.onPlateRecognized("AA 1234 BC", now)
        assertEquals(1, controller.snapshot().recentPlates.size)
        assertEquals(PlateDecision.AUTO_ACCEPTED, controller.snapshot().recentPlates[0].decision)
        run(1_100)
        controller.onPlateRecognized("AA 1234 BC", now)
        assertEquals(2, controller.snapshot().recentPlates.size)
    }

    @Test
    fun manualAcceptMarksRejectedPlate() {
        seenTwice("BC 0001 AA")
        controller.acceptDenied(now)
        val r = controller.snapshot().recentPlates.single()
        assertEquals(PlateDecision.ACCEPTED_MANUALLY, r.decision)
        assertEquals(GateStatus.OPENING, controller.status())
        assertNull(controller.snapshot().lastDeniedPlate)
    }

    @Test
    fun singleMisreadIsNotRejected() {
        controller.onPlateRecognized("BC 9999 AA", now)
        assertTrue(controller.snapshot().recentPlates.isEmpty())
        assertNull(controller.snapshot().lastDeniedPlate)
    }

    @Test
    fun readingsFarApartDoNotConfirmARejection() {
        controller.onPlateRecognized("BC 9999 AA", now)
        controller.onPlateRecognized("BC 9999 AA", now + 6_000)
        assertTrue(controller.snapshot().recentPlates.isEmpty())
    }

    @Test
    fun misreadAfterAllowedCarIsIgnored() {
        controller.accessList = listOf(AccessEntry("r", "AA 2345 BC", "", null))
        controller.onPlateRecognized("AA 2345 BC", now)
        run(3_000)
        seenTwice("AA 2345 BO")
        val snap = controller.snapshot()
        assertEquals(listOf(PlateDecision.AUTO_ACCEPTED), snap.recentPlates.map { it.decision })
        assertNull(snap.lastDeniedPlate)
        assertTrue(snap.events.any { it.text.startsWith("Ignored AA 2345 BO") })
    }

    @Test
    fun misreadRejectedBeforeTheGoodReadIsRemovedFromTheCard() {
        controller.accessList = listOf(AccessEntry("r", "AA 2345 BC", "", null))
        seenTwice("AA 2345 BO")
        assertEquals(PlateDecision.REJECTED, controller.snapshot().recentPlates.single().decision)
        controller.onPlateRecognized("AA 2345 BC", now + 1_000)
        val snap = controller.snapshot()
        assertEquals(listOf("AA 2345 BC"), snap.recentPlates.map { it.plate })
        assertNull(snap.lastDeniedPlate)
    }

    @Test
    fun nearMatchNeverOpensTheGate() {
        controller.accessList = listOf(AccessEntry("r", "AA 2345 BC", "", null))
        seenTwice("AA 2345 BO") // no car was let in: it's a real rejection
        run(500)
        assertEquals(GateStatus.CLOSED, controller.status())
        assertEquals(PlateDecision.REJECTED, controller.snapshot().recentPlates.single().decision)
    }

    @Test
    fun allowedCarSeenAgainReopensClosedGateWithoutNewRow() {
        controller.onPlateRecognized("AA 1234 BC", now)
        run(8_100 + 15_000 + 8_100) // opens, closes by itself
        assertEquals(GateStatus.CLOSED, controller.status())
        controller.onPlateRecognized("AA 1234 BC", now)
        assertEquals(GateStatus.OPENING, controller.status())
        assertEquals(1, controller.snapshot().recentPlates.size)
    }

    @Test
    fun oneEditDistance() {
        assertTrue(GateController.withinOneEdit("AA2345BC", "AA2345BO"))
        assertTrue(GateController.withinOneEdit("AA2345BC", "AA2345B"))
        assertTrue(GateController.withinOneEdit("AA2345BC", "AA23455BC"))
        assertFalse(GateController.withinOneEdit("AA2345BC", "AA2345OO"))
        assertFalse(GateController.withinOneEdit("AA2345BC", "KA2345BO"))
    }

    @Test
    fun unknownCarBehindAllowedOneIsRecordedNotRejected() {
        controller.onPlateRecognized("AA 1234 BC", now)
        run(5_000)
        seenTwice("KA 7777 XX")
        val snap = controller.snapshot()
        assertEquals(PlateDecision.FOLLOWED_IN, snap.recentPlates.first().decision)
        assertEquals("not on the list", snap.recentPlates.first().detail)
        assertNull(snap.lastDeniedPlate) // no "not allowed" banner with Open / Add
        assertTrue(snap.events.any { it.text.startsWith("KA 7777 XX came in through the open gate") })
    }

    @Test
    fun unknownCarAfterGateClosedIsRejected() {
        controller.onPlateRecognized("AA 1234 BC", now)
        run(8_100 + 15_000 + 8_100)
        seenTwice("KA 7777 XX")
        assertEquals(PlateDecision.REJECTED, controller.snapshot().recentPlates.first().decision)
    }

    @Test
    fun remoteOpenIsRecordedWithoutAlarm() {
        gate.openWithRemote()
        run(100)
        val snap = controller.snapshot()
        assertEquals(GateStatus.OPENING, snap.status)
        assertTrue(snap.alerts.isEmpty())
        assertFalse(snap.sirenOn)
        assertTrue(snap.events.any { it.text == "Gate opened by remote or control panel" })
        run(8_000 + 15_000 + 8_100) // closes by itself as usual
        assertEquals(GateStatus.CLOSED, controller.status())
    }

    @Test
    fun appOpenIsNotTakenForRemote() {
        controller.open(now, "button")
        run(100)
        assertFalse(controller.snapshot().events.any { it.text.contains("remote") })
    }

    @Test
    fun unknownCarAfterRemoteOpenIsLetInByRemote() {
        gate.openWithRemote()
        run(2_000)
        seenTwice("KA 7777 XX")
        val row = controller.snapshot().recentPlates.single()
        assertEquals(PlateDecision.LET_IN_BY_REMOTE, row.decision)
        assertNull(controller.snapshot().lastDeniedPlate)
    }

    @Test
    fun remoteOpenRightAfterRejectionMarksThatCar() {
        seenTwice("KA 7777 XX")
        assertEquals("KA 7777 XX", controller.snapshot().lastDeniedPlate)
        run(3_000)
        gate.openWithRemote() // the guard lets the refused car in with the remote
        run(100)
        val snap = controller.snapshot()
        assertEquals(PlateDecision.LET_IN_BY_REMOTE, snap.recentPlates.single().decision)
        assertNull(snap.lastDeniedPlate)
    }

    @Test
    fun heldOpenAlertWhenGateDoesNotCloseByItself() {
        val stuckOpen = object : GateDevice {
            override val position = 1f
            override val motion = GateMotion.IDLE
            override val closedSwitch = false
            override val openSwitch = true
            override fun send(command: GateCommand) = Unit
            override fun tick(nowMs: Long) = Unit
        }
        val c = GateController(stuckOpen, wallClock = { 0L })
        c.tick(0)
        c.tick(60_000)
        assertTrue(AlertType.HELD_OPEN in c.snapshot().alerts.map { it.type })
    }

    @Test
    fun everyCarAllowedOpensForUnknownPlates() {
        controller.everyCarAllowed = true
        controller.onPlateRecognized("BC 9999 AA", now)  // one read is enough, like a listed plate
        assertEquals(GateStatus.OPENING, controller.status())
        val recent = controller.snapshot().recentPlates.first()
        assertEquals(PlateDecision.AUTO_ACCEPTED, recent.decision)
        assertEquals(GateController.EVERY_CAR_NOTE, recent.detail)
        assertNull(controller.snapshot().lastDeniedPlate)
    }

    @Test
    fun everyCarAllowedOpensForUnreadPlateAfterTwoFrames() {
        controller.onUnreadPlate(now)
        controller.onUnreadPlate(now + 300)
        assertEquals(GateStatus.CLOSED, controller.status())  // mode off: nothing happens

        controller.everyCarAllowed = true
        run(2_000)
        controller.onUnreadPlate(now)  // one stray box: not yet
        assertEquals(GateStatus.CLOSED, controller.status())
        controller.onUnreadPlate(now + 300)
        assertEquals(GateStatus.OPENING, controller.status())
    }

    @Test
    fun turningEveryCarOffGoesBackToTheList() {
        controller.everyCarAllowed = true
        controller.everyCarAllowed = false
        seenTwice("BC 9999 AA")
        assertEquals(GateStatus.CLOSED, controller.status())
        assertEquals("BC 9999 AA", controller.snapshot().lastDeniedPlate)
    }


    // ---- Gate Monitor actions (REQ-048 §6a) ----

    @Test
    fun monitorCloseNowClosesAnOpenGate() {
        controller.open(now, "by monitor Guard")
        run(8_100)
        assertEquals(GateStatus.OPEN, controller.status())
        assertEquals("Close sent", controller.close("by monitor Guard"))
        run(100)
        assertEquals(GateStatus.CLOSING, controller.status())
        run(8_100)
        assertEquals(GateStatus.CLOSED, controller.status())
        assertTrue(controller.snapshot().events.any { it.text == "Close: by monitor Guard" })
    }

    @Test
    fun monitorCloseOnClosedGateDoesNothing() {
        assertEquals("The gate is already closed", controller.close("by monitor Guard"))
        run(500)
        assertEquals(GateStatus.CLOSED, controller.status())
    }

    @Test
    fun monitorCloseWhileControllerOfflineIsRefused() {
        val offline = object : GateDevice by SimulatedGate() {
            override val online: Boolean get() = false
        }
        val c = GateController(offline, wallClock = { 0L })
        assertEquals("Not closed: gate controller not connected", c.close("by monitor Guard"))
    }

    @Test
    fun alarmOffNeverSoundsTheSiren() {
        controller.setAlarmEnabled(false)
        controller.setSiren(true, "button")
        assertFalse(gate.sirenOn)
        assertFalse(controller.snapshot().sirenOn)
        assertTrue(AlertType.MANUAL_ALARM !in alertTypes())
        assertEquals("Siren not sounded (button): alarm is off", controller.snapshot().events.first().text)
        assertEquals("The siren is already off", controller.sirenOff("by monitor Guard"))
    }

    @Test
    fun alarmTurnedOffWhileSoundingStopsTheSiren() {
        controller.setSiren(true, "button")
        assertTrue(gate.sirenOn)
        controller.setAlarmEnabled(false)
        assertFalse(gate.sirenOn)
        assertFalse(controller.snapshot().sirenOn)
        assertTrue(AlertType.MANUAL_ALARM !in alertTypes())
        assertEquals("Alarm turned off — siren stopped", controller.snapshot().events.first().text)
    }

    @Test
    fun alertsAreStillRaisedWithTheAlarmOff() {
        val sim = SimulatedGate()
        val offline = object : GateDevice by sim {
            override val online: Boolean get() = false
        }
        val c = GateController(offline, wallClock = { 0L })
        c.setAlarmEnabled(false)
        c.open(0L, "button")
        assertTrue(c.snapshot().alerts.any { it.type == AlertType.NOT_OPENED })
        assertFalse(sim.sirenOn)
    }

    @Test
    fun alarmBackOnSoundsAgainAndRestoringDoesNotLog() {
        controller.setAlarmEnabled(false, log = false)
        assertTrue(controller.snapshot().events.isEmpty())
        controller.setAlarmEnabled(true)
        assertEquals("Alarm on", controller.snapshot().events.first().text)
        controller.setSiren(true, "button")
        assertTrue(gate.sirenOn)
    }

    @Test
    fun monitorSirenOffSilencesAndClearsTheAlarm() {
        controller.setSiren(true, "button")
        assertTrue(gate.sirenOn)
        assertTrue(AlertType.MANUAL_ALARM in alertTypes())
        assertEquals("Siren off", controller.sirenOff("by monitor Guard"))
        assertFalse(gate.sirenOn)
        assertFalse(controller.snapshot().sirenOn)
        assertFalse(AlertType.MANUAL_ALARM in alertTypes())
        assertEquals("The siren is already off", controller.sirenOff("by monitor Guard"))
    }
}

package com.github.yuriysemen.resipark.monitor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ListenStateTest {

    @Test
    fun startsOff() {
        assertFalse(ListenState().listening(0))
    }

    @Test
    fun talkWithListeningOffListensWhileHeldAndTenSecondsAfter() {
        var s = ListenState().onTalkPressed()
        assertTrue(s.listening(1_000))
        assertNull(s.secondsLeft(1_000))
        s = s.onTalkReleased(5_000)
        assertTrue(s.listening(5_000))
        assertEquals(10, s.secondsLeft(5_000))
        assertEquals(3, s.secondsLeft(12_500))
        assertTrue(s.listening(14_999))
        assertFalse(s.listening(15_000))
        assertFalse(s.tick(15_000).listening(15_000))
        assertNull(s.tick(15_000).tempUntilMs)
    }

    @Test
    fun pressingTalkAgainRestartsTheTenSecondsFromTheNextRelease() {
        var s = ListenState().onTalkPressed().onTalkReleased(0)
        s = s.onTalkPressed()
        assertTrue(s.listening(20_000)) // held: no countdown
        s = s.onTalkReleased(20_000)
        assertTrue(s.listening(29_999))
        assertFalse(s.listening(30_000))
    }

    @Test
    fun talkWithListeningOnNeverTurnsItOff() {
        var s = ListenState().onListenButton(0)
        assertTrue(s.listening(0))
        s = s.onTalkPressed().onTalkReleased(1_000)
        assertTrue(s.listening(1_000))
        assertTrue(s.listening(1_000_000))
        assertNull(s.secondsLeft(2_000))
    }

    @Test
    fun listenButtonDuringTheTenSecondsMakesItPermanent() {
        var s = ListenState().onTalkPressed().onTalkReleased(0)
        assertTrue(s.temporary(1_000))
        s = s.onListenButton(1_000)
        assertFalse(s.temporary(1_000))
        assertTrue(s.listening(60_000))
    }

    @Test
    fun stopDuringTheTenSecondsEndsItAtOnce() {
        val s = ListenState().onTalkPressed().onTalkReleased(0).stop()
        assertFalse(s.listening(1))
    }

    @Test
    fun listenButtonTogglesOnAndOff() {
        val on = ListenState().onListenButton(0)
        assertTrue(on.listening(0))
        assertFalse(on.onListenButton(1).listening(1))
    }
}

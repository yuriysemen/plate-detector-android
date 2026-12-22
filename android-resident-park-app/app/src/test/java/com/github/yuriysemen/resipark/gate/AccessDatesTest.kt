package com.github.yuriysemen.resipark.gate

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar

class AccessDatesTest {

    private fun local(y: Int, m: Int, d: Int, h: Int = 12) =
        Calendar.getInstance().apply { clear(); set(y, m - 1, d, h, 0, 0) }.timeInMillis

    @Test
    fun endOfDayPlusCoversTheWholeLastDay() {
        val now = local(2026, 12, 18, 9)
        val until = AccessDates.endOfDayPlus(now, 7)
        assertTrue(until > local(2026, 12, 25, 23) )
        assertTrue(until < local(2026, 12, 26, 0))
    }

    @Test
    fun pickerRoundTripKeepsTheDate() {
        val until = AccessDates.endOfDayPlus(local(2026, 12, 18), 3)
        val back = AccessDates.pickerToEndOfDay(AccessDates.toPickerMs(until))
        assertEquals(until, back)
    }

    @Test
    fun daysLeftCountsCalendarDays() {
        val now = local(2026, 12, 18, 22)
        assertEquals(0, AccessDates.daysLeft(now, AccessDates.endOfDayPlus(now, 0)))
        assertEquals(1, AccessDates.daysLeft(now, AccessDates.endOfDayPlus(now, 1)))
        assertEquals(-2, AccessDates.daysLeft(now, AccessDates.endOfDayPlus(now, -2)))
    }

    @Test
    fun entryActiveThroughItsLastDay() {
        val until = AccessDates.endOfLocalDay(local(2026, 12, 20))
        val e = AccessEntry("1", "AA 1234 BC", "", until)
        assertTrue(e.isActive(local(2026, 12, 20, 23)))
        assertFalse(e.isActive(local(2026, 12, 21, 0) + 1))
        assertTrue(AccessEntry("2", "AA 1234 BC", "", null).isActive(Long.MAX_VALUE))
    }

    @Test
    fun displayOrderActiveFirstExpiredLast() {
        val now = local(2026, 12, 18)
        val expired = AccessEntry("e", "EE 0000 EE", "", now - 1)
        val perm = AccessEntry("p", "PP 0000 PP", "", null)
        val soon = AccessEntry("s", "SS 0000 SS", "", now + 1000)
        assertEquals(listOf("p", "s", "e"), sortedForDisplay(listOf(expired, soon, perm), now).map { it.id })
        assertEquals("Permanent", validityText(perm, now))
        assertTrue(validityText(expired, now).startsWith("Expired"))
    }

    @Test
    fun allowsChecksPlateAndExpiry() {
        val now = local(2026, 12, 18)
        val list = listOf(
            AccessEntry("a", "AA 1234 BC", "", null),
            AccessEntry("b", "BC 5555 AA", "", now - 1),
        )
        assertTrue(list.allows("АА1234ВС", now))
        assertFalse(list.allows("BC 5555 AA", now))
        assertFalse(list.allows("KA 0000 KA", now))
        assertFalse(list.allows("", now))
    }
}

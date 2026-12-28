package com.github.yuriysemen.resipark.monitor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class IpAllowListTest {

    @Test
    fun parsesPatternsAndSingleAddresses() {
        assertEquals("192.168.*.*", IpAllowList.parseEntry(" 192.168.*.* "))
        assertEquals("192.168.1.10", IpAllowList.parseEntry("192.168.1.10"))
        assertEquals("203.0.113.54", IpAllowList.parseEntry("203.0.113.54"))
        assertEquals("10.0.5.*", IpAllowList.parseEntry("10.0.5.*"))
        assertEquals("10.0.5.7", IpAllowList.parseEntry("010.000.005.007"))
    }

    @Test
    fun refusesInvalidEntries() {
        listOf("", "192.168.1", "192.168.1.1.1", "300.1.1.1", "19*.1.1.1", "a.b.c.d", "1.2.3.-4", "1..2.3", "1.2.3.1000")
            .forEach { assertNull(it, IpAllowList.parseEntry(it)) }
    }

    @Test
    fun matchesWildcardsAndExactAddresses() {
        val list = listOf("192.168.*.*", "203.0.113.54")
        assertTrue(IpAllowList.matches(list, "192.168.1.10"))
        assertTrue(IpAllowList.matches(list, "192.168.200.3"))
        assertTrue(IpAllowList.matches(list, "203.0.113.54"))
        assertFalse(IpAllowList.matches(list, "203.0.113.55"))
        assertFalse(IpAllowList.matches(list, "10.0.0.1"))
        assertFalse(IpAllowList.matches(list, "192.169.1.1"))
    }

    @Test
    fun emptyListMatchesNothing() {
        assertFalse(IpAllowList.matches(emptyList(), "192.168.1.10"))
    }

    @Test
    fun malformedAddressNeverMatches() {
        assertFalse(IpAllowList.matches(listOf("*.*.*.*"), "fe80::1"))
        assertFalse(IpAllowList.matches(listOf("*.*.*.*"), "1.2.3"))
        assertTrue(IpAllowList.matches(listOf("*.*.*.*"), "1.2.3.4"))
    }
}

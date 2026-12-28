package com.github.yuriysemen.resipark.monitor

/**
 * The addresses monitors may connect from (REQ-048 §2c). IPv4 only. An entry is four octets, each
 * a number 0–255 or `*` for any value: `192.168.*.*`, `10.0.5.*`, `192.168.1.10`,
 * `203.0.113.54`. Pure Kotlin, unit-tested.
 */
object IpAllowList {

    /** The entry in canonical form (no spaces, no leading zeros), or null if it isn't valid. */
    fun parseEntry(text: String): String? {
        val parts = text.trim().split('.')
        if (parts.size != 4) return null
        val out = parts.map { p ->
            when {
                p == "*" -> "*"
                p.isEmpty() || p.length > 3 || p.any { it !in '0'..'9' } -> return null
                else -> p.toInt().takeIf { it in 0..255 }?.toString() ?: return null
            }
        }
        return out.joinToString(".")
    }

    /** True if [ip] (dotted IPv4) matches any of the canonical [entries]. */
    fun matches(entries: List<String>, ip: String): Boolean {
        val octets = ip.trim().split('.')
        if (octets.size != 4 || octets.any { o -> o.toIntOrNull()?.let { it in 0..255 } != true }) return false
        val values = octets.map { it.toInt().toString() }
        return entries.any { entry ->
            val e = entry.split('.')
            e.size == 4 && e.indices.all { e[it] == "*" || e[it] == values[it] }
        }
    }
}

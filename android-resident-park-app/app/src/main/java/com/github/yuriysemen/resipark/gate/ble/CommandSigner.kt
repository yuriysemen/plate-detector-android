package com.github.yuriysemen.resipark.gate.ble

import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * Signs commands for the gate controller (esp32-gate-driver/DESIGN.md §5.2):
 * `"<counter> <command> <mac16>"`, where mac16 is the first 16 hex chars of
 * HMAC-SHA256(secret, "<nonce> <counter> <command>"). The controller makes a new nonce at every
 * boot (and connection) and accepts each counter value once, in increasing order.
 *
 * The counter follows the clock (tenths of a second since 2026-01-01, +1 when commands come
 * faster), not 1, 2, 3…: Android can keep the Bluetooth link to a paired controller up while the
 * app restarts (reinstall, process death), so the controller keeps its session and would refuse
 * a restarted app counting from 1 again as replays ("ERR replay"). Fits the controller's 32-bit
 * counter until ~2039.
 */
class CommandSigner(secret: ByteArray, private val clockMs: () -> Long = System::currentTimeMillis) {
    private val key = SecretKeySpec(secret, "HmacSHA256")
    private var nonce: String? = null
    private var counter = 0L

    /** A fresh nonce from the controller's `info`; the counter starts again. */
    fun reset(newNonce: String) {
        nonce = newNonce
        counter = 0
    }

    val ready: Boolean get() = nonce != null

    /** Null until [reset] has been called with the controller's nonce. */
    fun sign(command: String): String? {
        val n = nonce ?: return null
        counter = maxOf(counter + 1, (clockMs() - EPOCH_MS) / 100)
        return "$counter $command ${mac16(n, counter, command)}"
    }

    private fun mac16(nonce: String, counter: Long, command: String): String {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(key)
        val digest = mac.doFinal("$nonce $counter $command".toByteArray(Charsets.UTF_8))
        return digest.take(8).joinToString("") { "%02x".format(it) }
    }

    companion object {
        /** 2026-01-01T00:00:00Z. */
        private const val EPOCH_MS = 1_767_225_600_000L

        /** 64 hex chars → 32 bytes; null if the text isn't a valid secret. */
        fun parseSecret(hex: String): ByteArray? {
            val clean = hex.trim().lowercase()
            if (clean.length != 64 || clean.any { it !in "0123456789abcdef" }) return null
            return ByteArray(32) { i -> clean.substring(2 * i, 2 * i + 2).toInt(16).toByte() }
        }
    }
}

// SHARED TEST: an identical copy lives in both apps, next to MonitorProtocol.kt.
package com.github.yuriysemen.resipark.monitor.protocol

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import kotlin.concurrent.thread

class MonitorProtocolTest {

    private val monitorId = MonitorProtocol.toHex(MonitorProtocol.randomBytes(16))
    private val secret = MonitorProtocol.randomBytes(32)

    /** A real localhost TCP connection; the gate side runs the server handshake on a thread. */
    private fun connect(serverSecret: ByteArray?, clientSecret: ByteArray = secret): Pair<SecureChannel?, Result<SecureChannel>> {
        val ss = ServerSocket(0, 1, InetAddress.getLoopbackAddress())
        var server: SecureChannel? = null
        val t = thread {
            val sock = ss.accept()
            server = runCatching {
                Handshake.server(sock.getInputStream(), sock.getOutputStream()) { if (it == monitorId) serverSecret else null }.channel
            }.getOrNull()
            if (server == null) sock.close()
        }
        val sock = Socket(InetAddress.getLoopbackAddress(), ss.localPort)
        sock.soTimeout = 5_000
        val client = runCatching { Handshake.client(sock.getInputStream(), sock.getOutputStream(), monitorId, clientSecret) }
        t.join(5_000)
        ss.close()
        return server to client
    }

    @Test
    fun handshakeAndRecordsBothWays() {
        val (server, client) = connect(secret)
        val c = client.getOrThrow()
        val s = server!!
        c.send(MonitorProtocol.C_OPEN)
        c.send(MonitorProtocol.C_TALK_AUDIO, ByteArray(MonitorProtocol.CHUNK_BYTES) { it.toByte() })
        val r1 = s.receive()
        assertEquals(MonitorProtocol.C_OPEN, r1.type)
        assertEquals(0, r1.payload.size)
        val r2 = s.receive()
        assertEquals(MonitorProtocol.C_TALK_AUDIO, r2.type)
        assertArrayEquals(ByteArray(MonitorProtocol.CHUNK_BYTES) { it.toByte() }, r2.payload)
        s.send(MonitorProtocol.S_STATUS, "{\"gate\":\"OPEN\"}".toByteArray())
        assertEquals("{\"gate\":\"OPEN\"}", String(c.receive().payload))
    }

    @Test
    fun unknownMonitorIsRefused() {
        val (server, client) = connect(serverSecret = null)
        assertNull(server)
        assertTrue(client.exceptionOrNull() is HandshakeException)
    }

    @Test
    fun wrongSecretIsRefused() {
        val (server, client) = connect(serverSecret = secret, clientSecret = MonitorProtocol.randomBytes(32))
        assertNull(server)
        assertTrue(client.isFailure)
    }

    @Test
    fun tamperedRecordFailsAuthentication() {
        val key = MonitorProtocol.randomBytes(32)
        val buf = java.io.ByteArrayOutputStream()
        SecureChannel(java.io.ByteArrayInputStream(ByteArray(0)), buf, key, key).send(MonitorProtocol.C_OPEN)
        val bytes = buf.toByteArray()
        bytes[bytes.size - 1] = (bytes[bytes.size - 1].toInt() xor 1).toByte()
        val rx = SecureChannel(java.io.ByteArrayInputStream(bytes), java.io.ByteArrayOutputStream(), key, key)
        try {
            rx.receive(); fail("tampered record accepted")
        } catch (e: HandshakeException) { /* expected */ }
    }

    @Test
    fun replayedRecordFailsAuthentication() {
        val key = MonitorProtocol.randomBytes(32)
        val buf = java.io.ByteArrayOutputStream()
        SecureChannel(java.io.ByteArrayInputStream(ByteArray(0)), buf, key, key).send(MonitorProtocol.C_OPEN)
        val once = buf.toByteArray()
        val rx = SecureChannel(java.io.ByteArrayInputStream(once + once), java.io.ByteArrayOutputStream(), key, key)
        assertEquals(MonitorProtocol.C_OPEN, rx.receive().type)
        try {
            rx.receive(); fail("replayed record accepted")
        } catch (e: HandshakeException) { /* expected */ }
    }

    @Test
    fun pairingTextRoundTrip() {
        val p = PairingInfo("192.168.1.20", 47800, "a".repeat(32), "Main gate & co", monitorId,
            MonitorProtocol.toHex(secret), "Guard phone")
        assertEquals(p, PairingInfo.parse(p.toText()))
        assertNull(PairingInfo.parse("hello"))
        assertNull(PairingInfo.parse(p.toText().replace("&k=", "&k=zz")))
    }

    @Test
    fun framePayloadRoundTrip() {
        val packed = FramePayload.pack("{\"w\":640}".toByteArray(), byteArrayOf(1, 2, 3))
        val (header, off) = FramePayload.unpack(packed)!!
        assertEquals("{\"w\":640}", String(header))
        assertArrayEquals(byteArrayOf(1, 2, 3), packed.copyOfRange(off, packed.size))
    }
}

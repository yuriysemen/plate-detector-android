// SHARED FILE: an identical copy lives in both apps (REQ-048):
//   android-resident-park-app/…/monitor/protocol/MonitorProtocol.kt
//   android-gate-monitor-app/…/monitor/protocol/MonitorProtocol.kt
// Change both together; MonitorProtocolTest in each app checks the same behaviour.
package com.github.yuriysemen.resipark.monitor.protocol

import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.URLDecoder
import java.net.URLEncoder
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Gate Monitor wire protocol (REQ-048). One TCP connection per monitor:
 *
 * 1. Handshake (plain bytes, no secrets on the wire):
 *    - gate → monitor: `MAGIC`, server nonce (16)
 *    - monitor → gate: `MAGIC`, monitor id (16), client nonce (16),
 *      HMAC(secret, "c" | sn | cn | id) (32)
 *    - gate → monitor: HMAC(secret, "s" | sn | cn | id) (32), proving the gate knows the secret too.
 *    An unknown monitor id or a wrong MAC: the gate closes the connection without answering.
 * 2. Records: `[length:int32][AES-256-GCM(type:byte | payload)]`. One key per direction, derived
 *    from the monitor's own secret and both nonces; the GCM nonce is a per-direction counter, so a
 *    record can't be replayed, reordered or reused in another session.
 */
object MonitorProtocol {
    const val PORT = 47800
    /** NSD (mDNS) service type the gate announces. */
    const val SERVICE_TYPE = "_resipark._tcp."
    /** TXT attribute: the gate's id (hex), so a monitor can match a found gate to a paired one. */
    const val TXT_GATE_ID = "gid"

    val MAGIC: ByteArray = "RPMON1".toByteArray(Charsets.US_ASCII)
    const val NONCE_LEN = 16
    const val ID_LEN = 16
    const val SECRET_LEN = 32
    const val MAC_LEN = 32
    const val MAX_RECORD = 2 shl 20

    // Audio: 16-bit mono PCM, 48 kHz, 20 ms chunks (REQ-048 §4).
    const val SAMPLE_RATE = 48_000
    const val CHUNK_SAMPLES = 960
    const val CHUNK_BYTES = CHUNK_SAMPLES * 2

    // ---- Gate → monitor ----
    /** JSON gate status (state, siren, countdown, recent plates, alerts, permissions). */
    const val S_STATUS = 1
    /** `[headerLen:int32][header JSON][JPEG]`: one detection frame with its boxes. */
    const val S_FRAME = 2
    /** One chunk of gate microphone PCM. */
    const val S_AUDIO = 3
    /** JSON `{"ok":bool,"text":"…"}`: the answer to a command. */
    const val S_RESULT = 4

    // ---- Monitor → gate ----
    /** 1 byte: 1 = send me gate audio, 0 = stop. */
    const val C_LISTEN = 10
    /** 1 byte: 1 = send me frames (live view on screen), 0 = stop. */
    const val C_VIDEO = 11
    const val C_TALK_START = 12
    /** One chunk of talk-back PCM. */
    const val C_TALK_AUDIO = 13
    const val C_TALK_END = 14
    const val C_OPEN = 15
    const val C_CLOSE = 16
    const val C_SIREN_OFF = 17
    const val C_PING = 18

    private val random = SecureRandom()

    fun randomBytes(n: Int): ByteArray = ByteArray(n).also { random.nextBytes(it) }

    fun hmac(key: ByteArray, vararg parts: ByteArray): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(key, "HmacSHA256"))
        parts.forEach { mac.update(it) }
        return mac.doFinal()
    }

    fun toHex(b: ByteArray): String = b.joinToString("") { "%02x".format(it.toInt() and 0xff) }

    fun fromHex(s: String): ByteArray? {
        val t = s.trim().lowercase()
        if (t.length % 2 != 0 || t.any { it !in '0'..'9' && it !in 'a'..'f' }) return null
        return ByteArray(t.length / 2) { t.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
    }

    fun boolPayload(on: Boolean) = byteArrayOf(if (on) 1 else 0)
}

/** Thrown when the other side isn't a paired gate / monitor, or breaks the protocol. */
class HandshakeException(message: String) : IOException(message)

/** A decrypted record. */
class Record(val type: Int, val payload: ByteArray)

/**
 * The encrypted record stream after a handshake. [send] may be called from several threads;
 * [receive] from one reader thread only.
 */
class SecureChannel(
    input: InputStream,
    output: OutputStream,
    sendKey: ByteArray,
    recvKey: ByteArray,
) {
    private val inp = DataInputStream(input)
    private val out = DataOutputStream(output)
    private val sendKeySpec = SecretKeySpec(sendKey, "AES")
    private val recvKeySpec = SecretKeySpec(recvKey, "AES")
    private val sendCipher = Cipher.getInstance("AES/GCM/NoPadding")
    private val recvCipher = Cipher.getInstance("AES/GCM/NoPadding")
    private var sendCounter = 0L
    private var recvCounter = 0L

    @Synchronized
    fun send(type: Int, payload: ByteArray = EMPTY, offset: Int = 0, length: Int = payload.size) {
        val plain = ByteArray(1 + length)
        plain[0] = type.toByte()
        System.arraycopy(payload, offset, plain, 1, length)
        sendCipher.init(Cipher.ENCRYPT_MODE, sendKeySpec, GCMParameterSpec(128, nonce(sendCounter++)))
        val sealed = sendCipher.doFinal(plain)
        out.writeInt(sealed.size)
        out.write(sealed)
        out.flush()
    }

    /** Blocks for the next record. Throws [EOFException] at the end of the stream. */
    fun receive(): Record {
        val len = inp.readInt()
        if (len <= 16 || len > MonitorProtocol.MAX_RECORD) throw HandshakeException("bad record length $len")
        val sealed = ByteArray(len)
        inp.readFully(sealed)
        recvCipher.init(Cipher.DECRYPT_MODE, recvKeySpec, GCMParameterSpec(128, nonce(recvCounter++)))
        val plain = try {
            recvCipher.doFinal(sealed)
        } catch (e: Exception) {
            throw HandshakeException("record failed authentication")
        }
        return Record(plain[0].toInt() and 0xff, plain.copyOfRange(1, plain.size))
    }

    private fun nonce(counter: Long): ByteArray =
        ByteBuffer.allocate(12).putInt(0).putLong(counter).array()

    private companion object {
        val EMPTY = ByteArray(0)
    }
}

object Handshake {

    class ServerResult(val monitorIdHex: String, val channel: SecureChannel)

    /**
     * Gate side. [secretFor] returns the secret of a paired monitor id (hex), or null if it isn't
     * paired (any more).
     */
    fun server(input: InputStream, output: OutputStream, secretFor: (String) -> ByteArray?): ServerResult {
        val inp = DataInputStream(input)
        val sn = MonitorProtocol.randomBytes(MonitorProtocol.NONCE_LEN)
        output.write(MonitorProtocol.MAGIC)
        output.write(sn)
        output.flush()

        readMagic(inp)
        val id = ByteArray(MonitorProtocol.ID_LEN).also { inp.readFully(it) }
        val cn = ByteArray(MonitorProtocol.NONCE_LEN).also { inp.readFully(it) }
        val macC = ByteArray(MonitorProtocol.MAC_LEN).also { inp.readFully(it) }
        val idHex = MonitorProtocol.toHex(id)
        val secret = secretFor(idHex) ?: throw HandshakeException("unknown monitor")
        val expected = MonitorProtocol.hmac(secret, C, sn, cn, id)
        if (!MessageDigest.isEqual(expected, macC)) throw HandshakeException("wrong monitor key")

        output.write(MonitorProtocol.hmac(secret, S, sn, cn, id))
        output.flush()
        return ServerResult(
            idHex,
            SecureChannel(input, output, sendKey = key(secret, S2C, sn, cn), recvKey = key(secret, C2S, sn, cn))
        )
    }

    /** Monitor side. Throws [HandshakeException] if the gate doesn't prove it knows [secret]. */
    fun client(input: InputStream, output: OutputStream, monitorIdHex: String, secret: ByteArray): SecureChannel {
        val inp = DataInputStream(input)
        val id = MonitorProtocol.fromHex(monitorIdHex)
            ?.takeIf { it.size == MonitorProtocol.ID_LEN } ?: throw HandshakeException("bad monitor id")
        readMagic(inp)
        val sn = ByteArray(MonitorProtocol.NONCE_LEN).also { inp.readFully(it) }
        val cn = MonitorProtocol.randomBytes(MonitorProtocol.NONCE_LEN)
        output.write(MonitorProtocol.MAGIC)
        output.write(id)
        output.write(cn)
        output.write(MonitorProtocol.hmac(secret, C, sn, cn, id))
        output.flush()

        val macS = ByteArray(MonitorProtocol.MAC_LEN)
        try {
            inp.readFully(macS)
        } catch (e: EOFException) {
            throw HandshakeException("refused by the gate (not paired, or removed)")
        }
        if (!MessageDigest.isEqual(MonitorProtocol.hmac(secret, S, sn, cn, id), macS)) {
            throw HandshakeException("the gate didn't prove its key")
        }
        return SecureChannel(input, output, sendKey = key(secret, C2S, sn, cn), recvKey = key(secret, S2C, sn, cn))
    }

    private fun readMagic(inp: DataInputStream) {
        val m = ByteArray(MonitorProtocol.MAGIC.size)
        inp.readFully(m)
        if (!m.contentEquals(MonitorProtocol.MAGIC)) throw HandshakeException("not a ResiPark monitor connection")
    }

    private fun key(secret: ByteArray, label: ByteArray, sn: ByteArray, cn: ByteArray) =
        MonitorProtocol.hmac(secret, label, sn, cn)

    private val C = "c".toByteArray()
    private val S = "s".toByteArray()
    private val C2S = "k-c2s".toByteArray()
    private val S2C = "k-s2c".toByteArray()
}

/**
 * What a monitor learns from the gate's pairing QR code: where the gate is, and its own id and
 * secret. Text form: `resipark-monitor:1?h=192.168.1.20&p=47800&g=<gate id>&n=<gate name>&m=<monitor id>&k=<secret>&mn=<monitor name>`.
 */
data class PairingInfo(
    val host: String,
    val port: Int,
    val gateIdHex: String,
    val gateName: String,
    val monitorIdHex: String,
    val secretHex: String,
    val monitorName: String,
) {
    fun toText(): String = buildString {
        append(PREFIX)
        append("h=").append(enc(host))
        append("&p=").append(port)
        append("&g=").append(gateIdHex)
        append("&n=").append(enc(gateName))
        append("&m=").append(monitorIdHex)
        append("&k=").append(secretHex)
        append("&mn=").append(enc(monitorName))
    }

    companion object {
        const val PREFIX = "resipark-monitor:1?"

        fun parse(text: String): PairingInfo? {
            val t = text.trim()
            if (!t.startsWith(PREFIX)) return null
            val fields = t.removePrefix(PREFIX).split('&').mapNotNull {
                val i = it.indexOf('=')
                if (i <= 0) null else it.substring(0, i) to dec(it.substring(i + 1))
            }.toMap()
            val port = fields["p"]?.toIntOrNull()?.takeIf { it in 1..65535 } ?: return null
            val gateId = fields["g"]?.takeIf { MonitorProtocol.fromHex(it)?.size == MonitorProtocol.ID_LEN } ?: return null
            val monitorId = fields["m"]?.takeIf { MonitorProtocol.fromHex(it)?.size == MonitorProtocol.ID_LEN } ?: return null
            val secret = fields["k"]?.takeIf { MonitorProtocol.fromHex(it)?.size == MonitorProtocol.SECRET_LEN } ?: return null
            return PairingInfo(
                host = fields["h"].orEmpty(),
                port = port,
                gateIdHex = gateId.lowercase(),
                gateName = fields["n"].orEmpty().ifBlank { "Gate" },
                monitorIdHex = monitorId.lowercase(),
                secretHex = secret.lowercase(),
                monitorName = fields["mn"].orEmpty(),
            )
        }

        private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")
        private fun dec(s: String) = runCatching { URLDecoder.decode(s, "UTF-8") }.getOrDefault(s)
    }
}

/** Frame record payload: `[headerLen:int32][header][jpeg]`. */
object FramePayload {
    fun pack(header: ByteArray, jpeg: ByteArray): ByteArray =
        ByteBuffer.allocate(4 + header.size + jpeg.size).putInt(header.size).put(header).put(jpeg).array()

    /** (header, jpeg offset); null if malformed. */
    fun unpack(payload: ByteArray): Pair<ByteArray, Int>? {
        if (payload.size < 4) return null
        val hl = ByteBuffer.wrap(payload, 0, 4).int
        if (hl < 0 || 4 + hl > payload.size) return null
        return payload.copyOfRange(4, 4 + hl) to 4 + hl
    }
}

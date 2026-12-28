package com.github.yuriysemen.resipark.monitor

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Log
import com.github.yuriysemen.resipark.monitor.protocol.FramePayload
import com.github.yuriysemen.resipark.monitor.protocol.Handshake
import com.github.yuriysemen.resipark.monitor.protocol.HandshakeException
import com.github.yuriysemen.resipark.monitor.protocol.MonitorProtocol
import com.github.yuriysemen.resipark.monitor.protocol.PairingInfo
import com.github.yuriysemen.resipark.monitor.protocol.SecureChannel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.Executors

enum class LinkPhase { CONNECTING, CONNECTED, RECONNECTING }

data class LinkUi(val phase: LinkPhase, val detail: String? = null)

/** One plate box on a frame, in frame pixels; colour `g` allowed, `r` not allowed, `y` not read. */
data class FrameBox(val l: Float, val t: Float, val r: Float, val b: Float, val colour: Char, val plate: String)

class FrameUi(val bitmap: Bitmap, val width: Int, val height: Int, val boxes: List<FrameBox>, val seq: Long)

/**
 * The connection to one gate (REQ-048 §2): connects, does the handshake, keeps it alive (ping every
 * 5 s) and reconnects by itself (2 s, backing off to 10 s). Gate audio goes to [player] while
 * listening. All network I/O is off the main thread; the public methods may be called from any
 * thread.
 */
class GateConnection(
    private val gateIdHex: String,
    private val store: GateStore,
    private val player: GateAudioPlayer,
) {
    private val _link = MutableStateFlow(LinkUi(LinkPhase.CONNECTING))
    val link: StateFlow<LinkUi> = _link.asStateFlow()
    private val _status = MutableStateFlow<JSONObject?>(null)
    val status: StateFlow<JSONObject?> = _status.asStateFlow()
    private val _frame = MutableStateFlow<FrameUi?>(null)
    val frame: StateFlow<FrameUi?> = _frame.asStateFlow()
    private val _results = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val results: SharedFlow<String> = _results.asSharedFlow()
    private val _fps = MutableStateFlow(0f)
    val fps: StateFlow<Float> = _fps.asStateFlow()

    private val sender = Executors.newSingleThreadExecutor { Thread(it, "monitor-send") }
    @Volatile private var channel: SecureChannel? = null
    @Volatile private var socket: Socket? = null
    @Volatile private var stopped = false
    @Volatile private var wantListen = false
    @Volatile private var wantVideo = false
    private var frameSeq = 0L
    private val frameTimes = ArrayDeque<Long>()

    private val talk = TalkRecorder { chunk -> sendNow(MonitorProtocol.C_TALK_AUDIO, chunk) }

    private val loop = Thread({ runLoop() }, "monitor-link").apply { start() }

    fun setListening(on: Boolean) {
        wantListen = on
        if (on) player.start() else player.stop()
        send(MonitorProtocol.C_LISTEN, MonitorProtocol.boolPayload(on))
    }

    fun setVideo(on: Boolean) {
        wantVideo = on
        send(MonitorProtocol.C_VIDEO, MonitorProtocol.boolPayload(on))
    }

    /** Caller checked RECORD_AUDIO. */
    fun talkStart(): Boolean {
        send(MonitorProtocol.C_TALK_START)
        player.setMuted(true)
        return talk.start()
    }

    fun talkEnd() {
        talk.stop()
        player.setMuted(false)
        send(MonitorProtocol.C_TALK_END)
    }

    fun open() = send(MonitorProtocol.C_OPEN)
    fun close() = send(MonitorProtocol.C_CLOSE)
    fun sirenOff() = send(MonitorProtocol.C_SIREN_OFF)

    fun stop() {
        stopped = true
        talk.stop()
        player.stop()
        runCatching { socket?.close() }
        loop.interrupt()
        sender.shutdown()
    }

    private fun send(type: Int, payload: ByteArray = ByteArray(0)) {
        if (stopped) return
        runCatching { sender.execute { sendNow(type, payload) } }
    }

    private fun sendNow(type: Int, payload: ByteArray) {
        val ch = channel ?: return
        try {
            ch.send(type, payload)
        } catch (e: Exception) {
            runCatching { socket?.close() } // the reader notices and reconnects
        }
    }

    private fun runLoop() {
        var delayMs = 2_000L
        while (!stopped) {
            val gate = store.get(gateIdHex)
            if (gate == null) {
                _link.value = LinkUi(LinkPhase.RECONNECTING, "Not paired any more")
                return
            }
            try {
                _link.value = LinkUi(if (_status.value == null) LinkPhase.CONNECTING else LinkPhase.RECONNECTING, gate.host)
                session(gate)
                delayMs = 2_000L
            } catch (e: Exception) {
                if (stopped) break
                val why = when (e) {
                    is HandshakeException -> e.message
                    is java.net.ConnectException, is java.net.SocketTimeoutException -> "Gate not reachable at ${gate.host}"
                    else -> e.message ?: e.javaClass.simpleName
                }
                Log.w(TAG, "link: $why")
                _link.value = LinkUi(LinkPhase.RECONNECTING, why)
            }
            channel = null
            if (stopped) break
            try {
                Thread.sleep(delayMs)
            } catch (e: InterruptedException) {
                break
            }
            delayMs = (delayMs * 2).coerceAtMost(10_000L)
        }
    }

    private fun session(gate: PairingInfo) {
        val s = Socket()
        socket = s
        try {
            s.connect(InetSocketAddress(gate.host, gate.port), 5_000)
            s.tcpNoDelay = true
            s.soTimeout = 20_000
            val secret = MonitorProtocol.fromHex(gate.secretHex) ?: throw HandshakeException("bad secret")
            val ch = Handshake.client(s.getInputStream(), s.getOutputStream(), gate.monitorIdHex, secret)
            channel = ch
            _link.value = LinkUi(LinkPhase.CONNECTED)
            // Tell the gate what this monitor wants (a reconnect starts from scratch on its side).
            sender.execute {
                sendNow(MonitorProtocol.C_LISTEN, MonitorProtocol.boolPayload(wantListen))
                sendNow(MonitorProtocol.C_VIDEO, MonitorProtocol.boolPayload(wantVideo))
            }
            val pinger = Thread({
                try {
                    while (!stopped && channel === ch) {
                        Thread.sleep(5_000)
                        sendNow(MonitorProtocol.C_PING, ByteArray(0))
                    }
                } catch (_: InterruptedException) {
                }
            }, "monitor-ping").apply { isDaemon = true; start() }
            try {
                while (!stopped) {
                    val r = ch.receive()
                    when (r.type) {
                        MonitorProtocol.S_STATUS -> _status.value = JSONObject(String(r.payload))
                        MonitorProtocol.S_AUDIO -> if (wantListen) player.write(r.payload)
                        MonitorProtocol.S_FRAME -> onFrame(r.payload)
                        MonitorProtocol.S_RESULT ->
                            _results.tryEmit(JSONObject(String(r.payload)).optString("text"))
                    }
                }
            } finally {
                pinger.interrupt()
            }
        } finally {
            channel = null
            runCatching { s.close() }
        }
    }

    private fun onFrame(payload: ByteArray) {
        val (header, offset) = FramePayload.unpack(payload) ?: return
        val bmp = BitmapFactory.decodeByteArray(payload, offset, payload.size - offset) ?: return
        val h = JSONObject(String(header))
        val boxes = h.optJSONArray("boxes") ?: JSONArray()
        val list = (0 until boxes.length()).map {
            val b = boxes.getJSONArray(it)
            FrameBox(
                b.getDouble(0).toFloat(), b.getDouble(1).toFloat(), b.getDouble(2).toFloat(), b.getDouble(3).toFloat(),
                b.optString(4, "y").firstOrNull() ?: 'y', b.optString(5, "")
            )
        }
        val now = System.currentTimeMillis()
        frameTimes.addLast(now)
        while (frameTimes.isNotEmpty() && now - frameTimes.first() > 2_000) frameTimes.removeFirst()
        _fps.value = frameTimes.size / 2f
        _frame.value = FrameUi(bmp, h.optInt("w", bmp.width), h.optInt("h", bmp.height), list, ++frameSeq)
    }

    private companion object { const val TAG = "GateConnection" }
}

package com.github.yuriysemen.resipark.monitor

import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import androidx.core.content.ContextCompat
import com.github.yuriysemen.resipark.Detection
import com.github.yuriysemen.resipark.monitor.protocol.FramePayload
import com.github.yuriysemen.resipark.monitor.protocol.Handshake
import com.github.yuriysemen.resipark.monitor.protocol.HandshakeException
import com.github.yuriysemen.resipark.monitor.protocol.MonitorProtocol
import com.github.yuriysemen.resipark.monitor.protocol.SecureChannel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/** What the Monitoring screen and the camera screen show about monitoring. */
data class MonitorHubUi(
    val running: Boolean = false,
    /** Names of the connected monitors. */
    val connected: List<String> = emptyList(),
    /** Name of the monitor talking right now. */
    val talking: String? = null,
    val micAvailable: Boolean = true,
    val error: String? = null,
    /** This phone's IPv4 addresses, for the Monitoring screen and the QR code. */
    val addresses: List<String> = emptyList(),
)

/**
 * The gate side of REQ-048: a TCP server for paired Gate Monitor phones. It streams the detection
 * frames, the gate microphone and the gate status, plays talk-back, and passes Open / Close /
 * Siren off to the gate (through [Bridge], on the main thread). Only runs while monitoring is on
 * ([MonitorConfig.active]); only answers addresses on the allow list; never connects out.
 *
 * Threads: an accept thread; per monitor a reader and a writer thread; the microphone thread; one
 * frame encoder thread. Nothing here blocks the camera analysis thread ([offerFrame] returns at
 * once) or the main thread.
 */
class MonitorHub(private val context: Context, private val bridge: Bridge) {

    /** Gate actions for the monitors. Called on the main thread. */
    interface Bridge {
        /** Returns the answer shown on the monitor. */
        fun openByMonitor(name: String): String
        fun closeByMonitor(name: String): String
        fun sirenOffByMonitor(name: String): String
        /** A line for the gate's event log. */
        fun log(text: String)
        /** Box colour on the monitor: is this plate allowed in? Any thread. */
        fun isAllowed(plate: String): Boolean
    }

    private val main = Handler(Looper.getMainLooper())
    @Volatile private var config: MonitorConfig? = null
    private var server: ServerSocket? = null
    private val sessions = CopyOnWriteArrayList<Session>()
    private val mic = MicCapture { chunk -> sessions.forEach { if (it.listening) it.queueAudio(chunk) } }
    private val talkPlayer = TalkPlayer(context)
    @Volatile private var talker: Session? = null
    private val encoder = Executors.newSingleThreadExecutor { Thread(it, "monitor-jpeg") }
    private val encoding = AtomicBoolean(false)
    @Volatile private var lastFrameAtMs = 0L
    @Volatile private var lastStatus: JSONObject? = null
    private val nsd = context.getSystemService(Context.NSD_SERVICE) as NsdManager
    private var nsdListener: NsdManager.RegistrationListener? = null

    private val _ui = MutableStateFlow(MonitorHubUi())
    val ui: StateFlow<MonitorHubUi> = _ui.asStateFlow()

    val hasClients: Boolean get() = sessions.isNotEmpty()

    /** Starts, stops or updates the server for [c]. Main thread. */
    fun apply(c: MonitorConfig) {
        val old = config
        config = c
        if (c.active && (old?.active != true || server == null)) startServer(c)
        if (!c.active) stopServer()
        if (c.active && old != null && old.gateName != c.gateName) {
            unregisterNsd(); registerNsd(c)
        }
        // Monitors removed or moved off the allow list are disconnected straight away; a monitor
        // whose Listen or Talk back was switched off stops that at once.
        sessions.forEach { s ->
            val m = c.monitors.firstOrNull { it.idHex == s.monitorId }
            when {
                m == null -> s.close("monitor removed")
                !IpAllowList.matches(c.allowList, s.ip) -> s.close("address no longer allowed")
                else -> {
                    s.name = m.name
                    if (!m.mayListen) s.listening = false
                    if (!m.mayTalk) stopTalk(s)
                }
            }
        }
        updateMic()
        lastStatus?.let { publishStatus(it) }
        updateUi()
    }

    fun refreshAddresses() = updateUi()

    fun shutdown() {
        stopServer()
        encoder.shutdownNow()
    }

    // ---- Gate status (main thread) ----

    /** The gate status from the view model; sent to each monitor when it changes. */
    fun publishStatus(base: JSONObject) {
        lastStatus = base
        if (sessions.isEmpty()) return
        val videoLive = SystemClock.elapsedRealtime() - lastFrameAtMs < VIDEO_STALE_MS
        val c = config ?: return
        sessions.forEach { s ->
            val m = c.monitors.firstOrNull { it.idHex == s.monitorId }
            val json = JSONObject(base.toString())
                .put("gateName", c.gateName)
                .put("mayControl", m?.mayControl == true)
                .put("mayListen", m?.mayListen == true)
                .put("mayTalk", m?.mayTalk == true)
                .put("video", videoLive)
                .put("audio", if (micPermitted()) "ok" else "no_permission")
                .put("talkBusy", talker != null && talker !== s)
                .put("talking", talker === s)
            s.queueStatus(json.toString())
        }
    }

    // ---- Frames (camera analysis thread) ----

    /**
     * The frame the detector just used, with its detections. Returns at once: if no monitor
     * watches, or the previous frame is still being encoded, the frame is skipped (latest wins).
     * The bitmap is copied, so the caller may recycle it right after.
     */
    fun offerFrame(frame: Bitmap, dets: List<Detection>) {
        if (sessions.none { it.video }) return
        val now = SystemClock.elapsedRealtime()
        if (now - lastFrameAtMs < MIN_FRAME_GAP_MS) return
        if (!encoding.compareAndSet(false, true)) return
        val copy = try {
            frame.copy(Bitmap.Config.ARGB_8888, false)
        } catch (e: Throwable) {
            encoding.set(false); return
        } ?: run { encoding.set(false); return }
        lastFrameAtMs = now
        val boxes = JSONArray()
        dets.forEach { d ->
            val plate = d.ocrText
            val colour = when {
                plate.isNullOrEmpty() -> "y"
                bridge.isAllowed(plate) -> "g"
                else -> "r"
            }
            boxes.put(
                JSONArray().put(d.leftPx.toDouble()).put(d.topPx.toDouble())
                    .put(d.rightPx.toDouble()).put(d.bottomPx.toDouble())
                    .put(colour).put(plate ?: "")
            )
        }
        try {
            encoder.execute {
                try {
                    val out = ByteArrayOutputStream(48 * 1024)
                    copy.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, out)
                    val header = JSONObject().put("w", copy.width).put("h", copy.height).put("boxes", boxes)
                        .toString().toByteArray()
                    val payload = FramePayload.pack(header, out.toByteArray())
                    sessions.forEach { if (it.video) it.queueFrame(payload) }
                } catch (e: Throwable) {
                    Log.w(TAG, "Frame encode failed", e)
                } finally {
                    copy.recycle()
                    encoding.set(false)
                }
            }
        } catch (e: Exception) {
            copy.recycle()
            encoding.set(false)
        }
    }

    // ---- Server ----

    private fun startServer(c: MonitorConfig) {
        stopServer()
        val ss = try {
            ServerSocket().apply {
                reuseAddress = true
                bind(InetSocketAddress(MonitorProtocol.PORT))
            }
        } catch (e: Exception) {
            Log.w(TAG, "Can't listen on ${MonitorProtocol.PORT}", e)
            _ui.value = _ui.value.copy(running = false, error = "Can't open port ${MonitorProtocol.PORT}: ${e.message}")
            return
        }
        server = ss
        Thread({ acceptLoop(ss) }, "monitor-accept").start()
        registerNsd(c)
        updateUi()
    }

    private fun stopServer() {
        unregisterNsd()
        runCatching { server?.close() }
        server = null
        sessions.forEach { it.close("monitoring off") }
        sessions.clear()
        updateMic()
        stopTalk(null)
    }

    private fun acceptLoop(ss: ServerSocket) {
        while (!ss.isClosed) {
            val socket = try {
                ss.accept()
            } catch (e: SocketException) {
                break
            } catch (e: Exception) {
                Log.w(TAG, "accept", e); continue
            }
            val c = config
            val addr = socket.inetAddress
            val ip = (addr as? Inet4Address)?.hostAddress
            if (c == null || !c.active || ip == null || !IpAllowList.matches(c.allowList, ip)) {
                // Not on the allow list: closed before any byte of the protocol.
                runCatching { socket.close() }
                val who = ip ?: addr?.hostAddress ?: "?"
                main.post { bridge.log("Refused monitor from $who (not on the allow list)") }
                continue
            }
            Thread({ handshake(socket, ip) }, "monitor-hs").start()
        }
    }

    private fun handshake(socket: Socket, ip: String) {
        try {
            socket.soTimeout = HANDSHAKE_TIMEOUT_MS
            socket.tcpNoDelay = true
            val result = Handshake.server(socket.getInputStream(), socket.getOutputStream()) { idHex ->
                config?.monitors?.firstOrNull { it.idHex == idHex }?.let { MonitorProtocol.fromHex(it.secretHex) }
            }
            val m = config?.monitors?.firstOrNull { it.idHex == result.monitorIdHex }
                ?: throw HandshakeException("monitor removed")
            socket.soTimeout = READ_TIMEOUT_MS
            // The same phone reconnecting replaces its old connection.
            sessions.filter { it.monitorId == m.idHex }.forEach { it.close("reconnected") }
            if (sessions.size >= MAX_MONITORS) {
                runCatching { socket.close() }
                main.post { bridge.log("Refused monitor ${m.name}: already $MAX_MONITORS connected") }
                return
            }
            val s = Session(socket, result.channel, m.idHex, m.name, ip)
            sessions += s
            s.start()
            main.post {
                bridge.log("Monitor connected: ${m.name} ($ip)")
                lastStatus?.let { publishStatus(it) }
                updateUi()
            }
        } catch (e: Exception) {
            runCatching { socket.close() }
            val why = if (e is HandshakeException) e.message else e.javaClass.simpleName
            main.post { bridge.log("Refused monitor from $ip: $why") }
        }
    }

    private fun onRecord(s: Session, type: Int, payload: ByteArray) {
        when (type) {
            MonitorProtocol.C_LISTEN -> {
                s.listening = payload.firstOrNull() == 1.toByte() && monitorOf(s)?.mayListen == true
                main.post { updateMic() }
            }
            MonitorProtocol.C_VIDEO -> s.video = payload.firstOrNull() == 1.toByte()
            MonitorProtocol.C_PING -> Unit
            MonitorProtocol.C_TALK_START -> main.post { startTalk(s) }
            MonitorProtocol.C_TALK_AUDIO -> if (talker === s) talkPlayer.write(payload)
            MonitorProtocol.C_TALK_END -> main.post { stopTalk(s) }
            MonitorProtocol.C_OPEN, MonitorProtocol.C_CLOSE, MonitorProtocol.C_SIREN_OFF -> main.post {
                val m = config?.monitors?.firstOrNull { it.idHex == s.monitorId }
                val answer = when {
                    m == null -> "Not paired"
                    !m.mayControl -> "This monitor may not control the gate"
                    type == MonitorProtocol.C_OPEN -> bridge.openByMonitor(m.name)
                    type == MonitorProtocol.C_CLOSE -> bridge.closeByMonitor(m.name)
                    else -> bridge.sirenOffByMonitor(m.name)
                }
                s.queueResult(answer)
            }
        }
    }

    private fun onSessionClosed(s: Session, why: String) {
        sessions.remove(s)
        main.post {
            bridge.log("Monitor disconnected: ${s.name} ($why)")
            stopTalk(s)
            updateMic()
            updateUi()
        }
    }

    // ---- Talk-back (main thread) ----

    private fun monitorOf(s: Session): PairedMonitor? = config?.monitors?.firstOrNull { it.idHex == s.monitorId }

    private fun startTalk(s: Session) {
        if (s !in sessions) return
        if (monitorOf(s)?.mayTalk != true) {
            s.queueResult("Talking back is off for this monitor")
            return
        }
        val current = talker
        if (current != null && current !== s) {
            s.queueResult("Busy: ${current.name} is talking")
            return
        }
        if (current === s) return
        talker = s
        talkPlayer.start(config?.talkVolume ?: 1f)
        bridge.log("Monitor speaking: ${s.name}")
        lastStatus?.let { publishStatus(it) }
        updateUi()
    }

    private fun stopTalk(s: Session?) {
        val current = talker ?: return
        if (s != null && current !== s) return
        talker = null
        talkPlayer.stop()
        lastStatus?.let { publishStatus(it) }
        updateUi()
    }

    // ---- Microphone (main thread) ----

    private fun micPermitted() =
        ContextCompat.checkSelfPermission(context, android.Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED

    /** The microphone runs only while a connected monitor listens. */
    private fun updateMic() {
        val want = sessions.any { it.listening }
        if (want && !mic.isRunning && micPermitted()) {
            if (!mic.start()) Log.w(TAG, "Microphone unavailable")
        } else if (!want && mic.isRunning) {
            mic.stop()
        }
        updateUi()
    }

    // ---- NSD ----

    private fun registerNsd(c: MonitorConfig) {
        if (nsdListener != null) return
        val info = NsdServiceInfo().apply {
            serviceName = c.gateName
            serviceType = MonitorProtocol.SERVICE_TYPE
            port = MonitorProtocol.PORT
            setAttribute(MonitorProtocol.TXT_GATE_ID, c.gateIdHex)
        }
        val l = object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(info: NsdServiceInfo) = Unit
            override fun onRegistrationFailed(info: NsdServiceInfo, code: Int) {
                Log.w(TAG, "NSD registration failed: $code")
            }
            override fun onServiceUnregistered(info: NsdServiceInfo) = Unit
            override fun onUnregistrationFailed(info: NsdServiceInfo, code: Int) = Unit
        }
        runCatching { nsd.registerService(info, NsdManager.PROTOCOL_DNS_SD, l) }
            .onSuccess { nsdListener = l }
            .onFailure { Log.w(TAG, "NSD", it) }
    }

    private fun unregisterNsd() {
        nsdListener?.let { runCatching { nsd.unregisterService(it) } }
        nsdListener = null
    }

    private fun updateUi() {
        val update = {
            _ui.value = MonitorHubUi(
                running = server != null,
                connected = sessions.map { it.name },
                talking = talker?.name,
                micAvailable = micPermitted(),
                error = if (server == null && config?.active == true) _ui.value.error else null,
                addresses = localAddresses(),
            )
        }
        if (Looper.myLooper() == Looper.getMainLooper()) update() else main.post(update)
    }

    // ---- One monitor connection ----

    private inner class Session(
        private val socket: Socket,
        private val channel: SecureChannel,
        val monitorId: String,
        @Volatile var name: String,
        val ip: String,
    ) {
        @Volatile var listening = false
        @Volatile var video = false
        private val lock = Object()
        private var status: String? = null
        private val results = ArrayDeque<String>()
        private val audio = ArrayDeque<ByteArray>()
        private var frame: ByteArray? = null
        @Volatile private var closed = false
        private var closeReason = "connection lost"

        fun start() {
            Thread({ readLoop() }, "monitor-read").start()
            Thread({ writeLoop() }, "monitor-write").start()
        }

        fun queueStatus(json: String) = synchronized(lock) {
            if (json == lastSentStatus) return
            status = json
            lock.notifyAll()
        }

        fun queueResult(text: String) = synchronized(lock) {
            results.addLast(text); lock.notifyAll()
        }

        fun queueAudio(chunk: ByteArray) {
            val overflow = synchronized(lock) {
                audio.addLast(chunk)
                lock.notifyAll()
                audio.size > MAX_AUDIO_QUEUE
            }
            // Audio is never dropped (REQ-048 §4); a link this slow is closed and reconnects.
            if (overflow) close("link too slow for audio")
        }

        fun queueFrame(payload: ByteArray) = synchronized(lock) {
            frame = payload; lock.notifyAll()
        }

        fun close(reason: String) {
            if (closed) return
            closeReason = reason
            closed = true
            runCatching { socket.close() }
            synchronized(lock) { lock.notifyAll() }
        }

        private var lastSentStatus: String? = null

        private fun readLoop() {
            try {
                while (!closed) {
                    val r = channel.receive()
                    onRecord(this, r.type, r.payload)
                }
            } catch (e: EOFException) {
                if (!closed) closeReason = "monitor closed the connection"
            } catch (e: Exception) {
                if (!closed) closeReason = e.message ?: e.javaClass.simpleName
            } finally {
                close(closeReason)
                onSessionClosed(this, closeReason)
            }
        }

        private fun writeLoop() {
            try {
                while (!closed) {
                    var st: String? = null
                    var res: List<String> = emptyList()
                    var aud: List<ByteArray> = emptyList()
                    var fr: ByteArray? = null
                    synchronized(lock) {
                        while (!closed && status == null && results.isEmpty() && audio.isEmpty() && frame == null) {
                            lock.wait(1_000)
                        }
                        st = status; status = null
                        res = results.toList(); results.clear()
                        aud = audio.toList(); audio.clear()
                        fr = frame; frame = null
                    }
                    if (closed) break
                    st?.let {
                        channel.send(MonitorProtocol.S_STATUS, it.toByteArray())
                        lastSentStatus = it
                    }
                    res.forEach {
                        channel.send(MonitorProtocol.S_RESULT, JSONObject().put("text", it).toString().toByteArray())
                    }
                    aud.forEach { channel.send(MonitorProtocol.S_AUDIO, it) }
                    fr?.let { if (video) channel.send(MonitorProtocol.S_FRAME, it) }
                }
            } catch (e: Exception) {
                close(e.message ?: "write failed")
            }
        }
    }

    companion object {
        private const val TAG = "MonitorHub"
        const val MAX_MONITORS = 2
        private const val HANDSHAKE_TIMEOUT_MS = 5_000
        /** Monitors ping every 5 s; nothing for this long means the link is gone. */
        private const val READ_TIMEOUT_MS = 20_000
        /** At most 10 frames per second (REQ-048 §3). */
        private const val MIN_FRAME_GAP_MS = 100L
        private const val VIDEO_STALE_MS = 2_000L
        private const val JPEG_QUALITY = 70
        /** 10 s of 20 ms chunks. */
        private const val MAX_AUDIO_QUEUE = 500

        /** This phone's IPv4 addresses (Wi-Fi, Ethernet), loopback excluded. */
        fun localAddresses(): List<String> = runCatching {
            NetworkInterface.getNetworkInterfaces().toList()
                .filter { it.isUp && !it.isLoopback }
                .flatMap { it.inetAddresses.toList() }
                .filterIsInstance<Inet4Address>()
                .mapNotNull { it.hostAddress }
        }.getOrDefault(emptyList())
    }
}

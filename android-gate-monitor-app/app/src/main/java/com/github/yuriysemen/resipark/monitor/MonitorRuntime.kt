package com.github.yuriysemen.resipark.monitor

import android.annotation.SuppressLint
import android.content.Context
import android.os.SystemClock
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Process-wide state of the monitor: the paired gates, the one open [GateConnection], and the
 * listening state (REQ-048 §4a). Lives outside the UI so listening goes on with the screen off; the
 * [ListenService] keeps the process in the foreground while listening. Main thread.
 */
@SuppressLint("StaticFieldLeak") // application context only
object MonitorRuntime {
    private lateinit var app: Context
    lateinit var store: GateStore
        private set
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val player = GateAudioPlayer()

    private val _connection = MutableStateFlow<GateConnection?>(null)
    val connection: StateFlow<GateConnection?> = _connection.asStateFlow()
    private val _gateId = MutableStateFlow<String?>(null)
    val gateId: StateFlow<String?> = _gateId.asStateFlow()

    private val _listen = MutableStateFlow(ListenState())
    val listen: StateFlow<ListenState> = _listen.asStateFlow()
    /** Ticks four times a second, so the "Listening · 7 s" countdown redraws. */
    private val _now = MutableStateFlow(SystemClock.elapsedRealtime())
    val now: StateFlow<Long> = _now.asStateFlow()

    private var appliedListening = false

    fun init(context: Context) {
        if (::app.isInitialized) return
        app = context.applicationContext
        store = GateStore(app)
        scope.launch {
            while (isActive) {
                delay(250)
                val t = SystemClock.elapsedRealtime()
                _now.value = t
                val ticked = _listen.value.tick(t)
                if (ticked != _listen.value) setListen(ticked)
            }
        }
    }

    /** Opens the live view of a gate. Listening starts off (REQ-048 §4a). */
    fun connect(gateIdHex: String) {
        if (_gateId.value == gateIdHex && _connection.value != null) return
        disconnect()
        _gateId.value = gateIdHex
        val c = GateConnection(gateIdHex, store, player)
        _connection.value = c
        // The gate can switch Listen off for this monitor (per monitor, in ResiPark): then
        // listening stops at once, even with the live view closed.
        audioWatch = scope.launch {
            c.status.collect { st -> if (!listenAllowed(st)) stopListening() else applyListening() }
        }
    }

    private var audioWatch: Job? = null

    /** "mayListen" from the gate status; missing (an older gate) means allowed. */
    fun listenAllowed(status: org.json.JSONObject?): Boolean = status?.optBoolean("mayListen", true) != false

    /** "mayTalk" from the gate status; missing (an older gate) means allowed. */
    fun talkAllowed(status: org.json.JSONObject?): Boolean = status?.optBoolean("mayTalk", true) != false

    fun disconnect() {
        audioWatch?.cancel()
        audioWatch = null
        _listen.value = ListenState()
        applyListening()
        _connection.value?.stop()
        _connection.value = null
        _gateId.value = null
    }

    fun onListenButton() = setListen(_listen.value.onListenButton(SystemClock.elapsedRealtime()))

    fun stopListening() = setListen(_listen.value.stop())

    fun onTalkPressed(): Boolean {
        val c = _connection.value ?: return false
        setListen(_listen.value.onTalkPressed())
        return c.talkStart()
    }

    fun onTalkReleased() {
        _connection.value?.talkEnd()
        setListen(_listen.value.onTalkReleased(SystemClock.elapsedRealtime()))
    }

    private fun setListen(s: ListenState) {
        _listen.value = s
        applyListening()
    }

    /** Tells the gate, starts/stops playback, and keeps the foreground service in step. */
    private fun applyListening() {
        val conn = _connection.value
        // Talking normally turns listening on too (to hear the answer); not if the gate forbids it.
        val on = _listen.value.listening(SystemClock.elapsedRealtime()) && conn != null &&
            listenAllowed(conn.status.value)
        if (on == appliedListening) return
        appliedListening = on
        _connection.value?.setListening(on)
        if (on) {
            ContextCompat.startForegroundService(app, ListenService.intent(app))
        } else {
            app.stopService(ListenService.intent(app))
        }
    }

    fun gateName(): String = _gateId.value?.let { store.get(it)?.gateName } ?: "gate"
}

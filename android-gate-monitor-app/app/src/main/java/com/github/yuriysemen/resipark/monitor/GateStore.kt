package com.github.yuriysemen.resipark.monitor

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.core.content.edit
import com.github.yuriysemen.resipark.monitor.protocol.MonitorProtocol
import com.github.yuriysemen.resipark.monitor.protocol.PairingInfo
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray

/**
 * Gates this phone is paired with (each from a scanned [PairingInfo]), in SharedPreferences. The
 * host is updated when NSD finds the gate at another address.
 */
class GateStore(context: Context) {
    private val prefs = context.getSharedPreferences("gates", Context.MODE_PRIVATE)
    private val _gates = MutableStateFlow(load())
    val gates: StateFlow<List<PairingInfo>> = _gates.asStateFlow()

    fun add(p: PairingInfo) = save(_gates.value.filterNot { it.gateIdHex == p.gateIdHex } + p)

    fun remove(gateIdHex: String) = save(_gates.value.filterNot { it.gateIdHex == gateIdHex })

    fun updateHost(gateIdHex: String, host: String, port: Int) {
        val list = _gates.value
        if (list.none { it.gateIdHex == gateIdHex && (it.host != host || it.port != port) }) return
        save(list.map { if (it.gateIdHex == gateIdHex) it.copy(host = host, port = port) else it })
    }

    fun get(gateIdHex: String): PairingInfo? = _gates.value.firstOrNull { it.gateIdHex == gateIdHex }

    private fun load(): List<PairingInfo> = runCatching {
        val a = JSONArray(prefs.getString(KEY, "[]"))
        (0 until a.length()).mapNotNull { PairingInfo.parse(a.getString(it)) }
    }.getOrDefault(emptyList())

    private fun save(list: List<PairingInfo>) {
        prefs.edit { putString(KEY, JSONArray(list.map { it.toText() }).toString()) }
        _gates.value = list
    }

    private companion object { const val KEY = "paired" }
}

/** A gate announced on the local network. */
data class FoundGate(val gateIdHex: String?, val name: String, val host: String, val port: Int)

/**
 * Finds ResiPark gates on the local network with NSD (mDNS). Resolves one service at a time
 * (older Android allows only one resolve in flight).
 */
class GateDiscovery(context: Context, private val onFound: (FoundGate) -> Unit) {
    private val nsd = context.getSystemService(Context.NSD_SERVICE) as NsdManager
    private val main = Handler(Looper.getMainLooper())
    private val pending = ArrayDeque<NsdServiceInfo>()
    private var resolving = false
    private var listener: NsdManager.DiscoveryListener? = null

    fun start() {
        if (listener != null) return
        val l = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(serviceType: String) = Unit
            override fun onDiscoveryStopped(serviceType: String) = Unit
            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                Log.w(TAG, "discovery failed $errorCode")
            }
            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) = Unit
            override fun onServiceFound(info: NsdServiceInfo) = main.post { pending.addLast(info); next() }.let { }
            override fun onServiceLost(info: NsdServiceInfo) = Unit
        }
        runCatching { nsd.discoverServices(MonitorProtocol.SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, l) }
            .onSuccess { listener = l }
    }

    fun stop() {
        listener?.let { runCatching { nsd.stopServiceDiscovery(it) } }
        listener = null
        pending.clear()
    }

    @Suppress("DEPRECATION")
    private fun next() {
        if (resolving) return
        val info = pending.removeFirstOrNull() ?: return
        resolving = true
        nsd.resolveService(info, object : NsdManager.ResolveListener {
            override fun onResolveFailed(info: NsdServiceInfo, errorCode: Int) {
                main.post { resolving = false; next() }
            }
            override fun onServiceResolved(info: NsdServiceInfo) {
                val host = info.host?.hostAddress
                val gid = info.attributes[MonitorProtocol.TXT_GATE_ID]?.let { String(it) }
                main.post {
                    resolving = false
                    if (host != null && !host.contains(':')) onFound(FoundGate(gid, info.serviceName, host, info.port))
                    next()
                }
            }
        })
    }

    private companion object { const val TAG = "GateDiscovery" }
}

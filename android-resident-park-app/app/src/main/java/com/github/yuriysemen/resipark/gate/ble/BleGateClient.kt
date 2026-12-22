package com.github.yuriysemen.resipark.gate.ble

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.core.content.ContextCompat
import java.util.UUID

/** Bluetooth permissions the gate link needs on this Android version. */
object BlePermissions {
    fun required(): Array<String> = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
    } else {
        arrayOf(Manifest.permission.ACCESS_FINE_LOCATION) // BLE scanning before Android 12
    }

    fun granted(context: Context): Boolean = required().all {
        ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED
    }

    fun canConnect(context: Context): Boolean = Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
        ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) ==
        PackageManager.PERMISSION_GRANTED
}

/**
 * Android side of the gate controller link: connects to the controller at [address], bonds
 * (the system asks for the controller's PIN), reads `info`, turns on `state` / `result`
 * notifications and writes commands. GATT operations run one at a time from a queue. All
 * [Listener] calls happen on the main thread. After a lost link it reconnects by itself, retrying
 * after 1, 2, 5, 10 s, then every 10 s. Once paired, every other attempt is Android's background
 * connect ("autoConnect", which catches the controller as soon as it's back in range), capped at
 * 30 s. Bluetooth switched back on → connects straight away.
 */
@SuppressLint("MissingPermission") // checked in connect(): BlePermissions.canConnect
class BleGateClient(
    private val context: Context,
    private val address: String,
    private val listener: Listener,
) {
    interface Listener {
        fun onLinkState(state: LinkState)
        fun onInfo(json: String)
        fun onState(json: String)
        fun onResult(text: String)
    }

    private sealed class Op {
        data class Read(val uuid: UUID) : Op()
        class Write(val uuid: UUID, val value: ByteArray) : Op()
        data class Notify(val uuid: UUID) : Op()
        object Ready : Op()
    }

    private val main = Handler(Looper.getMainLooper())
    private val adapter: BluetoothAdapter? = context.getSystemService(BluetoothManager::class.java)?.adapter
    private var gatt: BluetoothGatt? = null
    private var stopped = true
    private var ready = false
    private var retryIndex = 0
    private val ops = ArrayDeque<Op>()
    private var opInFlight: Op? = null
    private var bondReceiver: BroadcastReceiver? = null
    private var adapterReceiver: BroadcastReceiver? = null
    private val opTimeout = Runnable { Log.w(TAG, "GATT op timed out: $opInFlight"); dropConnection() }
    private val retry = Runnable { connect() }
    private val backgroundLimit = Runnable { if (!ready && gatt != null) dropConnection() }

    fun start() {
        if (!stopped) return
        stopped = false
        registerAdapterReceiver()
        connect()
    }

    fun stop() {
        stopped = true
        main.removeCallbacks(retry)
        unregisterAdapterReceiver()
        dropConnection(reconnect = false)
    }

    /** Queues one signed command line; ignored while not connected. */
    fun write(line: String) {
        if (!ready) return
        enqueue(Op.Write(BleGateProtocol.COMMAND, line.toByteArray(Charsets.UTF_8)))
    }

    // ---- Connection ----

    private fun connect() {
        if (stopped) return
        if (!BlePermissions.canConnect(context)) {
            listener.onLinkState(LinkState.NO_PERMISSION)
            scheduleRetry()
            return
        }
        val a = adapter
        if (a == null || !a.isEnabled) {
            listener.onLinkState(LinkState.BLUETOOTH_OFF)
            scheduleRetry() // a fallback; the adapter receiver reconnects as soon as it's back on
            return
        }
        listener.onLinkState(LinkState.CONNECTING)
        val device = try {
            a.getRemoteDevice(address)
        } catch (e: IllegalArgumentException) {
            Log.w(TAG, "Bad address $address", e)
            listener.onLinkState(LinkState.NOT_SET_UP)
            return
        }
        // First attempt: a direct connect (fast when in range). After that, for a paired controller,
        // a background connect that completes whenever it's back in range: a direct connect times
        // out after ~10 s, so walking out of range and back could otherwise miss the window.
        // Every other retry; a background connect can be slow on some phones, so it's capped at
        // 30 s and alternates with direct attempts.
        val background = retryIndex > 0 && retryIndex % 2 == 0 && device.bondState == BluetoothDevice.BOND_BONDED
        gatt = device.connectGatt(context, background, callback, BluetoothDevice.TRANSPORT_LE)
        if (background) {
            Log.i(TAG, "Waiting for the gate controller to come back in range")
            main.postDelayed(backgroundLimit, BACKGROUND_CONNECT_MS)
        }
    }

    private fun scheduleRetry() {
        if (stopped) return
        val delays = longArrayOf(1_000, 2_000, 5_000, 10_000)
        val delay = delays[retryIndex.coerceAtMost(delays.size - 1)]
        retryIndex++
        main.removeCallbacks(retry)
        main.postDelayed(retry, delay)
    }

    private fun dropConnection(reconnect: Boolean = true) {
        main.removeCallbacks(opTimeout)
        main.removeCallbacks(backgroundLimit)
        unregisterBondReceiver()
        ops.clear()
        opInFlight = null
        ready = false
        gatt?.let {
            it.disconnect()
            it.close()
        }
        gatt = null
        if (!stopped) {
            listener.onLinkState(LinkState.DISCONNECTED)
            if (reconnect) scheduleRetry()
        }
    }

    private fun onServicesReady(g: BluetoothGatt) {
        if (g.getService(BleGateProtocol.SERVICE) == null) {
            Log.w(TAG, "Not a ResiPark gate controller: $address")
            dropConnection()
            return
        }
        if (g.device.bondState == BluetoothDevice.BOND_BONDED) {
            setUpLink()
        } else {
            listener.onLinkState(LinkState.PAIRING)
            registerBondReceiver()
            if (g.device.bondState != BluetoothDevice.BOND_BONDING && !g.device.createBond()) dropConnection()
        }
    }

    private fun setUpLink() {
        enqueue(Op.Read(BleGateProtocol.INFO))
        enqueue(Op.Notify(BleGateProtocol.STATE))
        enqueue(Op.Notify(BleGateProtocol.RESULT))
        enqueue(Op.Read(BleGateProtocol.STATE))
        enqueue(Op.Ready)
    }

    /** Bluetooth switched off: drop the link now. Switched on: connect now, not at the next retry. */
    private fun registerAdapterReceiver() {
        if (adapterReceiver != null) return
        val r = object : BroadcastReceiver() {
            override fun onReceive(c: Context, intent: Intent) {
                when (intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, BluetoothAdapter.ERROR)) {
                    BluetoothAdapter.STATE_TURNING_OFF, BluetoothAdapter.STATE_OFF -> {
                        main.removeCallbacks(retry)
                        dropConnection(reconnect = false)
                        if (!stopped) listener.onLinkState(LinkState.BLUETOOTH_OFF)
                    }
                    BluetoothAdapter.STATE_ON -> if (!stopped && gatt == null) {
                        retryIndex = 0
                        main.removeCallbacks(retry)
                        // The stack needs a moment after STATE_ON before it accepts connections.
                        main.postDelayed(retry, ADAPTER_ON_DELAY_MS)
                    }
                }
            }
        }
        adapterReceiver = r
        ContextCompat.registerReceiver(
            context, r, IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED), ContextCompat.RECEIVER_EXPORTED
        )
    }

    private fun unregisterAdapterReceiver() {
        adapterReceiver?.let { runCatching { context.unregisterReceiver(it) } }
        adapterReceiver = null
    }

    private fun registerBondReceiver() {
        if (bondReceiver != null) return
        val r = object : BroadcastReceiver() {
            override fun onReceive(c: Context, intent: Intent) {
                val dev: BluetoothDevice? = if (Build.VERSION.SDK_INT >= 33) {
                    intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
                } else {
                    @Suppress("DEPRECATION") intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)
                }
                if (dev?.address != address) return
                when (intent.getIntExtra(BluetoothDevice.EXTRA_BOND_STATE, BluetoothDevice.BOND_NONE)) {
                    BluetoothDevice.BOND_BONDED -> {
                        unregisterBondReceiver()
                        setUpLink()
                    }
                    BluetoothDevice.BOND_NONE -> {
                        Log.w(TAG, "Pairing failed or was cancelled")
                        unregisterBondReceiver()
                        dropConnection()
                    }
                }
            }
        }
        bondReceiver = r
        ContextCompat.registerReceiver(
            context, r, IntentFilter(BluetoothDevice.ACTION_BOND_STATE_CHANGED), ContextCompat.RECEIVER_EXPORTED
        )
    }

    private fun unregisterBondReceiver() {
        bondReceiver?.let { runCatching { context.unregisterReceiver(it) } }
        bondReceiver = null
    }

    // ---- GATT operation queue (main thread) ----

    private fun enqueue(op: Op) {
        ops.addLast(op)
        if (opInFlight == null) next()
    }

    private fun next() {
        main.removeCallbacks(opTimeout)
        val g = gatt ?: return
        val op = ops.removeFirstOrNull() ?: run { opInFlight = null; return }
        opInFlight = op
        val service = g.getService(BleGateProtocol.SERVICE)
        val ok = when (op) {
            is Op.Read -> service?.getCharacteristic(op.uuid)?.let { g.readCharacteristic(it) } ?: false
            is Op.Write -> service?.getCharacteristic(op.uuid)?.let { writeCharacteristic(g, it, op.value) } ?: false
            is Op.Notify -> service?.getCharacteristic(op.uuid)?.let { enableNotify(g, it) } ?: false
            Op.Ready -> {
                ready = true
                retryIndex = 0
                listener.onLinkState(LinkState.READY)
                opInFlight = null
                next()
                return
            }
        }
        if (!ok) {
            Log.w(TAG, "GATT op failed to start: $op")
            dropConnection()
            return
        }
        main.postDelayed(opTimeout, OP_TIMEOUT_MS)
    }

    private fun opDone() {
        main.removeCallbacks(opTimeout)
        opInFlight = null
        next()
    }

    @Suppress("DEPRECATION")
    private fun writeCharacteristic(g: BluetoothGatt, c: BluetoothGattCharacteristic, value: ByteArray): Boolean =
        if (Build.VERSION.SDK_INT >= 33) {
            g.writeCharacteristic(c, value, BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT) == BluetoothGatt.GATT_SUCCESS
        } else {
            c.writeType = BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
            c.value = value
            g.writeCharacteristic(c)
        }

    @Suppress("DEPRECATION")
    private fun enableNotify(g: BluetoothGatt, c: BluetoothGattCharacteristic): Boolean {
        if (!g.setCharacteristicNotification(c, true)) return false
        val d = c.getDescriptor(BleGateProtocol.CCCD) ?: return false
        val v = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
        return if (Build.VERSION.SDK_INT >= 33) {
            g.writeDescriptor(d, v) == BluetoothGatt.GATT_SUCCESS
        } else {
            d.value = v
            g.writeDescriptor(d)
        }
    }

    private fun deliver(uuid: UUID, value: ByteArray) {
        val text = String(value, Charsets.UTF_8)
        when (uuid) {
            BleGateProtocol.INFO -> listener.onInfo(text)
            BleGateProtocol.STATE -> listener.onState(text)
            BleGateProtocol.RESULT -> listener.onResult(text)
        }
    }

    // ---- Callbacks (binder thread → main) ----

    private val callback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
            main.post {
                if (g != gatt) return@post
                if (newState == BluetoothProfile.STATE_CONNECTED && status == BluetoothGatt.GATT_SUCCESS) {
                    if (!g.requestMtu(BleGateProtocol.MTU)) g.discoverServices()
                } else {
                    Log.i(TAG, "Disconnected (status $status)")
                    dropConnection()
                }
            }
        }

        override fun onMtuChanged(g: BluetoothGatt, mtu: Int, status: Int) {
            main.post { if (g == gatt) g.discoverServices() }
        }

        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
            main.post {
                if (g != gatt) return@post
                if (status == BluetoothGatt.GATT_SUCCESS) onServicesReady(g) else dropConnection()
            }
        }

        override fun onCharacteristicRead(g: BluetoothGatt, c: BluetoothGattCharacteristic, value: ByteArray, status: Int) {
            main.post { onRead(g, c.uuid, value, status) }
        }

        @Deprecated("Before Android 13")
        @Suppress("DEPRECATION")
        override fun onCharacteristicRead(g: BluetoothGatt, c: BluetoothGattCharacteristic, status: Int) {
            val v = c.value ?: ByteArray(0)
            main.post { onRead(g, c.uuid, v, status) }
        }

        override fun onCharacteristicWrite(g: BluetoothGatt, c: BluetoothGattCharacteristic, status: Int) {
            main.post {
                if (g != gatt) return@post
                if (status != BluetoothGatt.GATT_SUCCESS) Log.w(TAG, "Write failed: $status")
                opDone()
            }
        }

        override fun onDescriptorWrite(g: BluetoothGatt, d: BluetoothGattDescriptor, status: Int) {
            main.post {
                if (g != gatt) return@post
                if (status != BluetoothGatt.GATT_SUCCESS) {
                    Log.w(TAG, "Enabling notifications failed: $status")
                    dropConnection()
                } else {
                    opDone()
                }
            }
        }

        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic, value: ByteArray) {
            main.post { if (g == gatt) deliver(c.uuid, value) }
        }

        @Deprecated("Before Android 13")
        @Suppress("DEPRECATION")
        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic) {
            val v = c.value ?: return
            main.post { if (g == gatt) deliver(c.uuid, v) }
        }
    }

    private fun onRead(g: BluetoothGatt, uuid: UUID, value: ByteArray, status: Int) {
        if (g != gatt) return
        if (status != BluetoothGatt.GATT_SUCCESS) {
            // Usually: the controller forgot this phone (UNPAIR) but the phone still has the old
            // bond. The fix is to forget ResiPark-Gate in the phone's Bluetooth settings.
            Log.w(TAG, "Read of $uuid failed: $status")
            dropConnection()
            return
        }
        deliver(uuid, value)
        opDone()
    }

    private companion object {
        const val TAG = "BleGateClient"
        const val OP_TIMEOUT_MS = 30_000L
        const val ADAPTER_ON_DELAY_MS = 500L
        const val BACKGROUND_CONNECT_MS = 30_000L // long enough to type the PIN when a read triggers pairing
    }
}

/** A gate controller found by scanning. */
data class FoundController(val address: String, val name: String, val rssi: Int)

/** Scans for gate controllers by service UUID (for the pairing screen). Main-thread callbacks. */
@SuppressLint("MissingPermission")
class BleGateScanner(private val context: Context) {
    private val scanner = context.getSystemService(BluetoothManager::class.java)?.adapter?.bluetoothLeScanner
    private var callback: android.bluetooth.le.ScanCallback? = null
    private val found = LinkedHashMap<String, FoundController>()

    /** Returns false if scanning can't start (Bluetooth off, no permission). */
    fun start(onUpdate: (List<FoundController>) -> Unit): Boolean {
        stop()
        val s = scanner ?: return false
        if (!BlePermissions.granted(context)) return false
        found.clear()
        val cb = object : android.bluetooth.le.ScanCallback() {
            override fun onScanResult(callbackType: Int, result: android.bluetooth.le.ScanResult) {
                val name = result.scanRecord?.deviceName ?: result.device.name ?: BleGateProtocol.DEVICE_NAME
                found[result.device.address] = FoundController(result.device.address, name, result.rssi)
                onUpdate(found.values.sortedByDescending { it.rssi })
            }
        }
        val filter = android.bluetooth.le.ScanFilter.Builder()
            .setServiceUuid(android.os.ParcelUuid(BleGateProtocol.SERVICE)).build()
        val settings = android.bluetooth.le.ScanSettings.Builder()
            .setScanMode(android.bluetooth.le.ScanSettings.SCAN_MODE_LOW_LATENCY).build()
        return runCatching { s.startScan(listOf(filter), settings, cb) }.isSuccess.also { if (it) callback = cb }
    }

    fun stop() {
        callback?.let { cb -> runCatching { scanner?.stopScan(cb) } }
        callback = null
    }
}

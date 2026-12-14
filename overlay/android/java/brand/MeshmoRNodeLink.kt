package com.bitchat.android.brand

import android.Manifest
import android.annotation.SuppressLint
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
import android.util.Log
import androidx.annotation.Keep
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.ByteArrayOutputStream
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Byte stream to an RNode, as consumed by meshmo_rnode.KotlinStream. The method names
 * are called from Python through Chaquopy; keep them stable. A USB transport would be a
 * second implementation of this interface.
 */
@Keep
interface MeshmoRNodeStream {
    /** Connect if needed and wait until bytes can flow. */
    fun open(timeoutMs: Long): Boolean
    fun isConnected(): Boolean
    /** Non-blocking: everything received since the last call, possibly empty. */
    fun read(): ByteArray
    /** Bytes accepted, or -1 when the radio link rejected the write. */
    fun write(data: ByteArray): Int
    /** Drop the current connection; a later [open] reconnects. */
    fun close()
}

/**
 * RNode over Bluetooth LE: GATT client for the Nordic UART service that RNode firmware
 * exposes. Uses the BLUETOOTH_CONNECT permission the app already holds and runs inside the
 * process kept alive by MeshForegroundService. Does not scan: the RNode must be bonded or
 * known by address.
 */
@Keep // Called from Python through Chaquopy.
@SuppressLint("MissingPermission") // Every entry point checks hasConnectPermission().
class MeshmoRNodeLink(context: Context, private val deviceAddress: String) : MeshmoRNodeStream {
    enum class State { IDLE, BONDING, CONNECTING, READY, NO_PERMISSION, BLUETOOTH_OFF, FAILED }

    companion object {
        private const val TAG = "MeshmoRNodeLink"
        /** Phone to radio (write). */
        val RX: UUID = UUID.fromString("6e400002-b5a3-f393-e0a9-e50e24dcca9e")
        /** Radio to phone (notify). */
        val TX: UUID = UUID.fromString("6e400003-b5a3-f393-e0a9-e50e24dcca9e")
        private val CCCD: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
        private const val TARGET_MTU = 517
        private const val ATT_OVERHEAD = 3
        private const val BASE_MTU = 23
        /** Longest value a GATT characteristic can carry, whatever the MTU. */
        private const val MAX_ATT_VALUE = 512
        private const val WRITE_TIMEOUT_MS = 3_000L
        private const val BOND_TIMEOUT_MS = 60_000L
        /** RNode frames are at most a few hundred bytes; this only bounds a stalled reader. */
        private const val MAX_BUFFERED = 64 * 1024
        private const val RECONNECT_MIN_MS = 2_000L
        private const val RECONNECT_MAX_MS = 60_000L
        /** How long a reconnect attempt started here waits for the link to come up. */
        private const val RECONNECT_OPEN_TIMEOUT_MS = 60_000L
    }

    private val app = context.applicationContext
    private val lock = Object()
    private val writeLock = Object()
    private val received = ByteArrayOutputStream()
    private val reconnector = Executors.newSingleThreadScheduledExecutor()

    private val _state = MutableStateFlow(State.IDLE)
    val state: StateFlow<State> = _state

    @Volatile private var gatt: BluetoothGatt? = null
    @Volatile private var rx: BluetoothGattCharacteristic? = null
    @Volatile private var mtu = BASE_MTU
    @Volatile private var ready = false
    @Volatile private var readyLatch = CountDownLatch(1)
    @Volatile private var writeLatch: CountDownLatch? = null
    @Volatile private var writeStatus = BluetoothGatt.GATT_FAILURE
    /** True while the app wants a connection; cleared by [close] and [shutdown]. */
    @Volatile private var wanted = false
    @Volatile private var shutDown = false
    /** Android's pairing prompt is shown at most once per link, never again by the reconnect loops. */
    @Volatile private var bondRequested = false
    private var reconnectDelay = RECONNECT_MIN_MS

    private fun hasConnectPermission(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
            ContextCompat.checkSelfPermission(app, Manifest.permission.BLUETOOTH_CONNECT) ==
            PackageManager.PERMISSION_GRANTED

    /** The radio's Bluetooth device. Null while it cannot be reached; Bluetooth off is also published in [state]. */
    private fun reachableDevice(): BluetoothDevice? {
        val adapter = app.getSystemService(BluetoothManager::class.java)?.adapter ?: return null
        if (!adapter.isEnabled) {
            _state.value = State.BLUETOOTH_OFF
            return null
        }
        return runCatching { adapter.getRemoteDevice(deviceAddress) }.getOrNull()
    }

    override fun open(timeoutMs: Long): Boolean {
        if (shutDown) return false
        if (ready) return true
        if (!hasConnectPermission()) {
            _state.value = State.NO_PERMISSION
            return false
        }
        val device = reachableDevice() ?: return false
        wanted = true
        if (!ensureBonded(device)) {
            _state.value = State.FAILED
            return false
        }
        val latch = synchronized(lock) {
            // shutdown() may have run while this call waited for the bond: nothing connects after it.
            if (shutDown) return false
            if (gatt == null) {
                readyLatch = CountDownLatch(1)
                _state.value = State.CONNECTING
                gatt = device.connectGatt(app, false, callback, BluetoothDevice.TRANSPORT_LE)
            }
            readyLatch
        }
        latch.await(timeoutMs, TimeUnit.MILLISECONDS)
        return ready
    }

    /**
     * RNode firmware requires an encrypted, bonded link. Android shows the PIN prompt, once:
     * open() runs again from both reconnect loops (here and in meshmo_rnode.py), and a
     * refused or lost bond must not bring the prompt back every few seconds.
     */
    private fun ensureBonded(device: BluetoothDevice): Boolean {
        if (device.bondState == BluetoothDevice.BOND_BONDED) return true
        val firstRequest = synchronized(lock) {
            val first = !bondRequested
            bondRequested = true
            first
        }
        if (device.bondState == BluetoothDevice.BOND_NONE && !firstRequest) return false
        val bonded = CountDownLatch(1)
        val receiver = registerBondStateReceiver(app, deviceAddress) { bondState ->
            if (bondState != BluetoothDevice.BOND_BONDING) bonded.countDown()
        }
        try {
            _state.value = State.BONDING
            if (device.bondState == BluetoothDevice.BOND_NONE && !device.createBond()) return false
            bonded.await(BOND_TIMEOUT_MS, TimeUnit.MILLISECONDS)
        } finally {
            runCatching { app.unregisterReceiver(receiver) }
        }
        return device.bondState == BluetoothDevice.BOND_BONDED
    }

    override fun isConnected(): Boolean = ready

    override fun read(): ByteArray = synchronized(received) {
        val data = received.toByteArray()
        received.reset()
        data
    }

    override fun write(data: ByteArray): Int = synchronized(writeLock) {
        val characteristic = rx
        val current = gatt
        if (!ready || characteristic == null || current == null) return -1
        val chunk = (mtu - ATT_OVERHEAD).coerceIn(BASE_MTU - ATT_OVERHEAD, MAX_ATT_VALUE)
        var offset = 0
        while (offset < data.size) {
            val part = data.copyOfRange(offset, minOf(offset + chunk, data.size))
            if (!writeChunk(current, characteristic, part)) return -1
            offset += part.size
        }
        data.size
    }

    /** One outstanding GATT write at a time, as Android requires. */
    private fun writeChunk(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic, part: ByteArray): Boolean {
        val latch = CountDownLatch(1)
        writeLatch = latch
        writeStatus = BluetoothGatt.GATT_FAILURE
        val type = BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
        val started = if (Build.VERSION.SDK_INT >= 33) {
            gatt.writeCharacteristic(characteristic, part, type) == BluetoothGatt.GATT_SUCCESS
        } else {
            @Suppress("DEPRECATION")
            run {
                characteristic.writeType = type
                characteristic.value = part
                gatt.writeCharacteristic(characteristic)
            }
        }
        if (!started) return false
        return latch.await(WRITE_TIMEOUT_MS, TimeUnit.MILLISECONDS) && writeStatus == BluetoothGatt.GATT_SUCCESS
    }

    override fun close() {
        wanted = false
        disconnect()
    }

    /** Permanent: used when LXMF stops or the radio is forgotten. */
    fun shutdown() {
        shutDown = true
        close()
        reconnector.shutdownNow()
    }

    private fun disconnect() {
        val current = synchronized(lock) {
            val g = gatt
            gatt = null
            rx = null
            ready = false
            mtu = BASE_MTU
            readyLatch.countDown()
            g
        }
        writeLatch?.countDown()
        synchronized(received) { received.reset() }
        if (current != null && hasConnectPermission()) {
            runCatching { current.disconnect() }
            runCatching { current.close() }
        }
        if (_state.value == State.READY || _state.value == State.CONNECTING) _state.value = State.IDLE
    }

    private fun scheduleReconnect() {
        if (!wanted || shutDown) return
        val delay = reconnectDelay
        reconnectDelay = (reconnectDelay * 2).coerceAtMost(RECONNECT_MAX_MS)
        runCatching {
            reconnector.schedule({ if (wanted && !ready) open(RECONNECT_OPEN_TIMEOUT_MS) }, delay, TimeUnit.MILLISECONDS)
        }
    }

    private fun fail(reason: String) {
        Log.w(TAG, "RNode link: $reason")
        disconnect()
        _state.value = State.FAILED
        scheduleReconnect()
    }

    private val callback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
            if (g != gatt) return
            when {
                newState == BluetoothProfile.STATE_CONNECTED && status == BluetoothGatt.GATT_SUCCESS ->
                    if (!g.requestMtu(TARGET_MTU)) g.discoverServices()
                newState == BluetoothProfile.STATE_DISCONNECTED -> fail("disconnected ($status)")
                else -> fail("connection error ($status)")
            }
        }

        override fun onMtuChanged(g: BluetoothGatt, newMtu: Int, status: Int) {
            if (g != gatt) return
            if (status == BluetoothGatt.GATT_SUCCESS) mtu = newMtu
            if (!g.discoverServices()) fail("service discovery did not start")
        }

        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
            if (g != gatt) return
            val service = g.getService(MeshmoAntennaRules.UART_SERVICE)
            val write = service?.getCharacteristic(RX)
            val notify = service?.getCharacteristic(TX)
            val descriptor = notify?.getDescriptor(CCCD)
            if (status != BluetoothGatt.GATT_SUCCESS || write == null || notify == null || descriptor == null) {
                fail("no RNode UART service")
                return
            }
            rx = write
            if (!g.setCharacteristicNotification(notify, true)) {
                fail("notifications refused")
                return
            }
            val value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
            val started = if (Build.VERSION.SDK_INT >= 33) {
                g.writeDescriptor(descriptor, value) == BluetoothGatt.GATT_SUCCESS
            } else {
                @Suppress("DEPRECATION")
                run {
                    descriptor.value = value
                    g.writeDescriptor(descriptor)
                }
            }
            if (!started) fail("could not enable notifications")
        }

        override fun onDescriptorWrite(g: BluetoothGatt, descriptor: BluetoothGattDescriptor, status: Int) {
            if (g != gatt || descriptor.uuid != CCCD) return
            if (status != BluetoothGatt.GATT_SUCCESS) {
                fail("notification subscription failed ($status)")
                return
            }
            ready = true
            reconnectDelay = RECONNECT_MIN_MS
            _state.value = State.READY
            readyLatch.countDown()
        }

        override fun onCharacteristicWrite(g: BluetoothGatt, characteristic: BluetoothGattCharacteristic, status: Int) {
            if (g != gatt) return
            writeStatus = status
            writeLatch?.countDown()
        }

        override fun onCharacteristicChanged(g: BluetoothGatt, characteristic: BluetoothGattCharacteristic, value: ByteArray) {
            if (g == gatt && characteristic.uuid == TX) append(value)
        }

        @Deprecated("Used before Android 13")
        override fun onCharacteristicChanged(g: BluetoothGatt, characteristic: BluetoothGattCharacteristic) {
            @Suppress("DEPRECATION")
            if (Build.VERSION.SDK_INT < 33 && g == gatt && characteristic.uuid == TX) append(characteristic.value ?: return)
        }
    }

    private fun append(value: ByteArray) = synchronized(received) {
        if (received.size() + value.size > MAX_BUFFERED) {
            Log.w(TAG, "RNode receive buffer full, dropping ${received.size()} bytes")
            received.reset()
        }
        received.write(value)
    }
}

/**
 * Calls [onBondState] with each new bond state of the Bluetooth device at [address]. The
 * caller unregisters the returned receiver from [context] when it has its answer.
 */
internal fun registerBondStateReceiver(context: Context, address: String, onBondState: (Int) -> Unit): BroadcastReceiver {
    val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val changed = if (Build.VERSION.SDK_INT >= 33) {
                intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
            } else {
                @Suppress("DEPRECATION") intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)
            }
            if (changed?.address != address) return
            onBondState(intent.getIntExtra(BluetoothDevice.EXTRA_BOND_STATE, BluetoothDevice.BOND_NONE))
        }
    }
    ContextCompat.registerReceiver(
        context, receiver, IntentFilter(BluetoothDevice.ACTION_BOND_STATE_CHANGED),
        ContextCompat.RECEIVER_NOT_EXPORTED,
    )
    return receiver
}

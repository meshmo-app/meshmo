package com.bitchat.android.brand

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.location.LocationManager
import android.os.Build
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.core.location.LocationManagerCompat
import com.bitchat.android.onboarding.PermissionManager
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withTimeoutOrNull

/** What keeps the phone from looking for an antenna, read from the app's permission helper. */
enum class MeshmoAntennaBlocker { NONE, UNAVAILABLE, PERMISSION, BLUETOOTH_OFF, LOCATION_OFF }

/**
 * Finds RNode radios advertising over Bluetooth LE and bonds with the chosen one. Runs only
 * while the "link an antenna" page is open; the mesh keeps its own scanner.
 */
@SuppressLint("MissingPermission") // Every entry point checks blocker() first.
class MeshmoAntennaScanner(context: Context) {
    data class Found(val address: String, val name: String, val rssi: Int)

    companion object {
        private const val TAG = "MeshmoAntennaScanner"
        private const val BOND_TIMEOUT_MS = 90_000L

        /** The Bluetooth and location permissions of the app's own list (PermissionManager). */
        fun permissions(context: Context): List<String> {
            val wanted = setOf(
                Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT,
                Manifest.permission.BLUETOOTH, Manifest.permission.BLUETOOTH_ADMIN,
                Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACCESS_FINE_LOCATION,
            )
            return PermissionManager(context).getRequiredPermissions().filter { it in wanted }
        }

        /** [forScan]: Android returns no scan result while location services are off. */
        fun blocker(context: Context, forScan: Boolean = false): MeshmoAntennaBlocker {
            val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter
                ?: return MeshmoAntennaBlocker.UNAVAILABLE
            val manager = PermissionManager(context)
            if (!permissions(context).all(manager::isPermissionGranted)) return MeshmoAntennaBlocker.PERMISSION
            // Protected adapter properties are read only once the permissions are granted.
            if (!runCatching { adapter.isEnabled }.getOrDefault(false)) return MeshmoAntennaBlocker.BLUETOOTH_OFF
            val location = context.getSystemService(LocationManager::class.java)
            val locationOn = location != null && LocationManagerCompat.isLocationEnabled(location)
            return if (forScan && !locationOn) MeshmoAntennaBlocker.LOCATION_OFF else MeshmoAntennaBlocker.NONE
        }
    }

    private val app = context.applicationContext
    private val seen = LinkedHashMap<String, Found>()
    private val _found = MutableStateFlow<List<Found>>(emptyList())
    private val _scanning = MutableStateFlow(false)
    /** Nearest first. */
    val found: StateFlow<List<Found>> = _found
    val scanning: StateFlow<Boolean> = _scanning

    private fun adapter(): BluetoothAdapter? = app.getSystemService(BluetoothManager::class.java)?.adapter

    private val callback = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult) = accept(result)
        override fun onBatchScanResults(results: MutableList<ScanResult>) = results.forEach(::accept)
        override fun onScanFailed(errorCode: Int) {
            Log.w(TAG, "Antenna scan failed ($errorCode)")
            _scanning.value = false
        }
    }

    private fun accept(result: ScanResult) {
        val record = result.scanRecord
        val name = record?.deviceName ?: runCatching { result.device.name }.getOrNull()
        val services = record?.serviceUuids?.map { it.uuid }.orEmpty()
        if (!MeshmoAntennaRules.isAntenna(name, services)) return
        val address = result.device.address ?: return
        synchronized(seen) {
            seen[address] = Found(address, MeshmoAntennaRules.displayName(name, address), result.rssi)
            _found.value = seen.values.sortedByDescending { it.rssi }
        }
    }

    /** Starts looking; false when [blocker] forbids it or the system refused. */
    fun start(): Boolean {
        if (_scanning.value) return true
        if (blocker(app, forScan = true) != MeshmoAntennaBlocker.NONE) return false
        val scanner = adapter()?.bluetoothLeScanner ?: return false
        val settings = ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build()
        // No hardware filter: a name prefix cannot be one, so results are filtered in accept().
        return runCatching { scanner.startScan(null, settings, callback) }
            .onFailure { Log.w(TAG, "Antenna scan did not start", it) }
            .isSuccess.also { _scanning.value = it }
    }

    fun stop() {
        if (!_scanning.value) return
        _scanning.value = false
        if (blocker(app) != MeshmoAntennaBlocker.NONE) return
        runCatching { adapter()?.bluetoothLeScanner?.stopScan(callback) }
    }

    /**
     * Bonds with the radio at [address]; Android shows its PIN dialog. True once bonded.
     * RNode firmware only talks over a bonded, encrypted link.
     */
    suspend fun bond(address: String): Boolean {
        if (blocker(app) != MeshmoAntennaBlocker.NONE) return false
        val device = runCatching { adapter()?.getRemoteDevice(address) }.getOrNull() ?: return false
        if (device.bondState == BluetoothDevice.BOND_BONDED) return true
        val result = CompletableDeferred<Boolean>()
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                val changed = if (Build.VERSION.SDK_INT >= 33) {
                    intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
                } else {
                    @Suppress("DEPRECATION") intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)
                }
                if (changed?.address != address) return
                when (intent.getIntExtra(BluetoothDevice.EXTRA_BOND_STATE, BluetoothDevice.BOND_NONE)) {
                    BluetoothDevice.BOND_BONDED -> result.complete(true)
                    BluetoothDevice.BOND_NONE -> result.complete(false)
                }
            }
        }
        ContextCompat.registerReceiver(
            app, receiver, IntentFilter(BluetoothDevice.ACTION_BOND_STATE_CHANGED),
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        return try {
            val started = device.bondState == BluetoothDevice.BOND_BONDING || device.createBond()
            if (!started) false
            else withTimeoutOrNull(BOND_TIMEOUT_MS) { result.await() } ?: (device.bondState == BluetoothDevice.BOND_BONDED)
        } catch (e: SecurityException) {
            Log.w(TAG, "Bonding refused", e)
            false
        } finally {
            runCatching { app.unregisterReceiver(receiver) }
        }
    }
}

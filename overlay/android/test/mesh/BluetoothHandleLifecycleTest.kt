package com.bitchat.android.mesh

import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothGattServer
import android.bluetooth.BluetoothManager
import android.bluetooth.le.AdvertiseCallback
import android.bluetooth.le.AdvertiseData
import android.bluetooth.le.AdvertiseSettings
import android.bluetooth.le.BluetoothLeAdvertiser
import android.bluetooth.le.BluetoothLeScanner
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.os.ParcelUuid
import com.bitchat.android.util.AppConstants
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.kotlin.*
import org.robolectric.RobolectricTestRunner

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class BluetoothHandleLifecycleTest {
    private class Fixture(val serverRole: Boolean) {
        val scheduler = TestCoroutineScheduler()
        val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(scheduler))
        val context = mock<Context>()
        val bluetooth = mock<BluetoothManager>()
        val adapter = mock<BluetoothAdapter>()
        val permissions = mock<BluetoothPermissionManager>()
        val power = mock<PowerManager>()
        val tracker = mock<BluetoothConnectionTracker>()
        val advertiser = mock<BluetoothLeAdvertiser>()
        val scanner = mock<BluetoothLeScanner>()
        val replacementAdvertiser = mock<BluetoothLeAdvertiser>()
        val replacementScanner = mock<BluetoothLeScanner>()
        val server: BluetoothGattServerManager?
        val client: BluetoothGattClientManager?

        init {
            whenever(context.getSystemService(Context.BLUETOOTH_SERVICE)).thenReturn(bluetooth)
            whenever(bluetooth.adapter).thenReturn(adapter)
            whenever(adapter.isMultipleAdvertisementSupported).thenReturn(true)
            whenever(bluetooth.openGattServer(eq(context), any())).thenReturn(mock<BluetoothGattServer>())
            whenever(power.getAdvertiseSettings()).thenReturn(AdvertiseSettings.Builder().build())
            whenever(power.getScanSettings()).thenReturn(ScanSettings.Builder().build())
            val profile = mock<PowerManager.RuntimePerformanceProfile>()
            whenever(profile.ble).thenReturn(PowerManager.BleSchedule(1000, 0, true))
            whenever(power.profile).thenReturn(MutableStateFlow(profile))
            // The adapter is initially off and exposes no advertiser/scanner.
            server = if (serverRole) BluetoothGattServerManager(context, scope, tracker, permissions, power, null, "0011223344556677") else null
            client = if (!serverRole) BluetoothGattClientManager(context, scope, tracker, permissions, power, null) else null
        }

        fun start(): Boolean = server?.start() ?: client!!.start()
        fun stop() { if (serverRole) server!!.stop() else client!!.stop(); scheduler.runCurrent() }
        fun ready() {
            whenever(permissions.hasBluetoothPermissions()).thenReturn(true)
            whenever(adapter.isEnabled).thenReturn(true)
        }
        fun exposeHandle(replacement: Boolean = false) {
            whenever(adapter.bluetoothLeAdvertiser).thenReturn(if (replacement) replacementAdvertiser else advertiser)
            whenever(adapter.bluetoothLeScanner).thenReturn(if (replacement) replacementScanner else scanner)
        }
        fun runStartup() {
            scheduler.runCurrent()
            // Server startup: 100 ms GATT cleanup delay, then 300 ms before advertising.
            if (serverRole) { scheduler.advanceTimeBy(401); scheduler.runCurrent() }
        }
        fun verifyNoAcquisition() {
            verify(adapter, never()).bluetoothLeAdvertiser
            verify(adapter, never()).bluetoothLeScanner
        }
        fun verifyAcquisitionCount(count: Int) {
            if (serverRole) verify(adapter, times(count)).bluetoothLeAdvertiser
            else verify(adapter, times(count)).bluetoothLeScanner
        }
    }

    private fun bothRoles(block: (Fixture) -> Unit) {
        for (server in listOf(true, false)) {
            val fixture = Fixture(server)
            try { block(fixture) } finally { fixture.scope.cancel() }
        }
    }

    @Test
    fun `construction and failed prerequisites never acquire BLE handles`() = bothRoles { f ->
        f.verifyNoAcquisition()
        assertFalse(f.start())
        f.verifyNoAcquisition()
        whenever(f.permissions.hasBluetoothPermissions()).thenReturn(true)
        assertFalse(f.start())
        f.verifyNoAcquisition()
        f.ready()
        f.exposeHandle()
        assertTrue(f.start())
        f.verifyAcquisitionCount(1)
    }

    @Test
    fun `same manager recovers from unavailable handle without process recreation`() = bothRoles { f ->
        f.ready()
        assertFalse(f.start())
        f.exposeHandle()
        assertTrue(f.start())
        f.runStartup()
        f.verifyAcquisitionCount(2)
        if (f.serverRole) verify(f.advertiser).startAdvertising(any(), any(), any(), any())
        else verify(f.scanner).startScan(any<List<ScanFilter>>(), any<ScanSettings>(), any<ScanCallback>())
    }

    @Test
    fun `active start is idempotent and stop uses original handle and callback`() = bothRoles { f ->
        f.ready()
        f.exposeHandle()
        assertTrue(f.start())
        f.runStartup()
        f.exposeHandle(replacement = true)
        assertTrue(f.start())
        f.stop()
        f.verifyAcquisitionCount(1)
        if (f.serverRole) {
            val callback = argumentCaptor<AdvertiseCallback>()
            verify(f.advertiser).startAdvertising(any(), any(), any(), callback.capture())
            verify(f.advertiser).stopAdvertising(same(callback.firstValue))
            verifyNoInteractions(f.replacementAdvertiser)
        } else {
            val callback = argumentCaptor<ScanCallback>()
            verify(f.scanner).startScan(any<List<ScanFilter>>(), any<ScanSettings>(), callback.capture())
            verify(f.scanner).stopScan(same(callback.firstValue))
            verifyNoInteractions(f.replacementScanner)
        }
    }

    @Test
    fun `stopped manager reacquires current handle on next start`() = bothRoles { f ->
        f.ready()
        f.exposeHandle()
        assertTrue(f.start())
        f.runStartup()
        f.stop()
        f.exposeHandle(replacement = true)
        assertTrue(f.start())
        f.verifyAcquisitionCount(2)
    }

    @Test
    fun `recovered advertiser and scanner retain upstream wire discovery parameters`() = bothRoles { f ->
        f.ready()
        assertFalse(f.start())
        f.exposeHandle()
        assertTrue(f.start())
        f.runStartup()
        val uuid = ParcelUuid(AppConstants.Mesh.Gatt.SERVICE_UUID)
        if (f.serverRole) {
            val data = argumentCaptor<AdvertiseData>()
            val response = argumentCaptor<AdvertiseData>()
            verify(f.advertiser).startAdvertising(any(), data.capture(), response.capture(), any())
            assertEquals(listOf(uuid), data.firstValue.serviceUuids)
            assertFalse(data.firstValue.includeDeviceName)
            assertFalse(data.firstValue.includeTxPowerLevel)
            assertArrayEquals(byteArrayOf(0x00, 0x11, 0x22, 0x33, 0x44, 0x55, 0x66, 0x77), response.firstValue.serviceData[uuid])
        } else {
            val filters = argumentCaptor<List<ScanFilter>>()
            verify(f.scanner).startScan(filters.capture(), any<ScanSettings>(), any<ScanCallback>())
            assertEquals(1, filters.firstValue.size)
            assertEquals(uuid, filters.firstValue.single().serviceUuid)
        }
    }
}

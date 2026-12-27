package com.bitchat.android.brand

import android.Manifest
import android.app.Application
import android.content.Context
import android.content.Intent
import android.location.LocationManager
import android.os.Build
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.test.core.app.ApplicationProvider
import com.bitchat.android.mesh.BluetoothPermissionManager
import com.bitchat.android.onboarding.LocationStatus
import com.bitchat.android.onboarding.LocationStatusManager
import com.bitchat.android.onboarding.PermissionManager
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class BrandPermissionsTest {
    private val app: Application get() = ApplicationProvider.getApplicationContext()
    private val location = listOf(Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACCESS_FINE_LOCATION)
    private val bluetooth = listOf(
        Manifest.permission.BLUETOOTH_ADVERTISE,
        Manifest.permission.BLUETOOTH_CONNECT,
        Manifest.permission.BLUETOOTH_SCAN,
    )

    @Test
    @Config(sdk = [31, 34, 35])
    fun `from Android 12 the mesh starts without location`() {
        shadowOf(app).denyPermissions(*location.toTypedArray())
        shadowOf(app).grantPermissions(*bluetooth.toTypedArray())

        assertEquals(bluetooth, PermissionManager(app).getRequiredPermissions())
        assertTrue(PermissionManager(app).areRequiredPermissionsGranted())
        assertTrue(BluetoothPermissionManager(app).hasBluetoothPermissions())
    }

    @Test
    @Config(sdk = [31, 34, 35])
    fun `from Android 12 the mesh still needs the Bluetooth permissions`() {
        shadowOf(app).grantPermissions(*bluetooth.toTypedArray())
        shadowOf(app).denyPermissions(Manifest.permission.BLUETOOTH_SCAN)

        assertFalse(BluetoothPermissionManager(app).hasBluetoothPermissions())
    }

    @Test
    @Config(sdk = [29, 30])
    fun `up to Android 11 the mesh still needs location`() {
        shadowOf(app).grantPermissions(Manifest.permission.BLUETOOTH, Manifest.permission.BLUETOOTH_ADMIN)
        shadowOf(app).denyPermissions(*location.toTypedArray())
        assertTrue(PermissionManager(app).getRequiredPermissions().containsAll(location))
        assertFalse(BluetoothPermissionManager(app).hasBluetoothPermissions())

        shadowOf(app).grantPermissions(*location.toTypedArray())
        assertTrue(BluetoothPermissionManager(app).hasBluetoothPermissions())
    }

    @Test
    @Config(sdk = [29, 30, 31, 35])
    fun `background location is never requested`() {
        val permissions = PermissionManager(app)
        assertFalse(permissions.needsBackgroundLocationPermission())
        assertTrue(permissions.getMissingBackgroundLocationPermission().isEmpty())
    }

    @Test
    @Config(sdk = [31, 35])
    fun `from Android 12 switching location off does not interrupt the app`() {
        val system = app.getSystemService(Context.LOCATION_SERVICE) as LocationManager
        val activity = Robolectric.buildActivity(ComponentActivity::class.java).create()
        var interruptions = 0
        val manager = LocationStatusManager(
            activity = activity.get(),
            context = app,
            onLocationEnabled = { interruptions++ },
            onLocationDisabled = { interruptions++ },
        )

        shadowOf(system).setLocationEnabled(false)
        app.sendBroadcast(Intent(LocationManager.MODE_CHANGED_ACTION))
        shadowOf(Looper.getMainLooper()).idle()

        assertEquals(LocationStatus.ENABLED, manager.checkLocationStatus())
        assertEquals(0, interruptions)
        manager.cleanup()
        activity.destroy()
    }

    @Test
    fun `rooms by area ask for the approximate location from Android 12`() {
        assertArrayEquals(location.toTypedArray(), BrandPermissions.forRooms(Build.VERSION_CODES.R))
        assertArrayEquals(arrayOf(Manifest.permission.ACCESS_COARSE_LOCATION), BrandPermissions.forRooms(Build.VERSION_CODES.S))
    }

    @Test
    fun `sharing over Wi-Fi is hidden on Android 12 only`() {
        assertTrue(BrandPermissions.canShareOverWifi(Build.VERSION_CODES.R))
        assertFalse(BrandPermissions.canShareOverWifi(Build.VERSION_CODES.S))
        assertFalse(BrandPermissions.canShareOverWifi(Build.VERSION_CODES.S_V2))
        assertTrue(BrandPermissions.canShareOverWifi(Build.VERSION_CODES.TIRAMISU))
    }

    @Test
    fun `place notes are hidden from Android 12`() {
        assertTrue(BrandPermissions.canUsePlaceNotes(Build.VERSION_CODES.R))
        assertFalse(BrandPermissions.canUsePlaceNotes(Build.VERSION_CODES.S))
        assertFalse(BrandPermissions.canUsePlaceNotes(Build.VERSION_CODES.VANILLA_ICE_CREAM))
    }
}

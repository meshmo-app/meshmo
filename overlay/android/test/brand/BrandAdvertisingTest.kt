package com.bitchat.android.brand

import com.bitchat.android.mesh.PowerManager.PowerMode
import com.bitchat.android.mesh.PowerManager.PowerMode.BALANCED
import com.bitchat.android.mesh.PowerManager.PowerMode.PERFORMANCE
import com.bitchat.android.mesh.PowerManager.PowerMode.POWER_SAVER
import com.bitchat.android.mesh.PowerManager.PowerMode.ULTRA_LOW_POWER
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BrandAdvertisingTest {
    private fun restarts(
        running: PowerMode?,
        wanted: PowerMode,
        connected: Boolean
    ) = BrandAdvertising.shouldRestart(running, wanted, connected)

    @Test
    fun `opening the camera and coming back keeps the address while a phone is connected`() {
        assertFalse(restarts(BALANCED, POWER_SAVER, connected = true))
        assertFalse(restarts(BALANCED, BALANCED, connected = true))
        assertFalse(restarts(PERFORMANCE, BALANCED, connected = true))
    }

    @Test
    fun `the weaker mode applies once nobody is connected`() {
        assertTrue(restarts(BALANCED, POWER_SAVER, connected = false))
        assertTrue(restarts(PERFORMANCE, ULTRA_LOW_POWER, connected = false))
        assertFalse(restarts(POWER_SAVER, POWER_SAVER, connected = false))
    }

    @Test
    fun `a stronger mode applies at once`() {
        assertTrue(restarts(POWER_SAVER, BALANCED, connected = true))
        assertTrue(restarts(ULTRA_LOW_POWER, POWER_SAVER, connected = true))
    }

    @Test
    fun `stopped advertising starts again as before`() {
        assertTrue(restarts(null, BALANCED, connected = true))
        assertTrue(restarts(null, POWER_SAVER, connected = false))
    }
}

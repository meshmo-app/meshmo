package com.bitchat.android.brand

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MeshmoRadioProfileTest {
    @Test
    fun `transmit power never exceeds 22 dBm`() {
        assertTrue(MeshmoRadioProfile.MAX_TX_POWER_DBM <= 22)
        assertTrue(MeshmoRadioProfile.TX_POWER_DBM in 0..MeshmoRadioProfile.MAX_TX_POWER_DBM)
        assertTrue((MeshmoRadioProfile.asConfig().getValue("txpower") as Int) <= 22)
    }

    @Test
    fun `profile is the fixed European 869 MHz setting`() {
        val config = MeshmoRadioProfile.asConfig()
        assertEquals(869_525_000L, config["frequency"])
        assertEquals(250_000L, config["bandwidth"])
        assertEquals(11, config["spreadingfactor"])
        assertEquals(5, config["codingrate"])
        assertEquals(22, config["txpower"])
        assertEquals(10.0, config["airtime_limit_long"])
        assertEquals(25.0, config["airtime_limit_short"])
    }

    @Test
    fun `channel stays inside the 869_4 to 869_65 MHz sub-band`() {
        val half = MeshmoRadioProfile.BANDWIDTH_HZ / 2
        assertTrue(MeshmoRadioProfile.FREQUENCY_HZ - half >= 869_400_000L)
        assertTrue(MeshmoRadioProfile.FREQUENCY_HZ + half <= 869_650_000L)
    }

    @Test
    fun `a borrowed antenna announces as rarely as our own`() {
        val own = MeshmoLxmf.Options(rnodeDevice = "AA:BB:CC:DD:EE:FF")
        val borrowed = MeshmoLxmf.Options(relay = true)
        assertEquals(900, MeshmoLxmf.announceIntervalSeconds(own))
        assertEquals(900, MeshmoLxmf.announceIntervalSeconds(borrowed))
        assertEquals(30, MeshmoLxmf.announceIntervalSeconds(MeshmoLxmf.Options(debugTcpPort = 4242)))
    }

    @Test
    fun `long airtime limit respects the 10 percent duty cycle`() {
        assertTrue(MeshmoRadioProfile.AIRTIME_LIMIT_LONG <= 10.0)
    }

    @Test
    fun `keys are the Reticulum RNodeInterface option names`() {
        assertEquals(
            listOf("frequency", "bandwidth", "txpower", "spreadingfactor", "codingrate",
                "airtime_limit_long", "airtime_limit_short"),
            MeshmoRadioProfile.asConfig().keys.toList()
        )
    }
}

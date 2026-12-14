package com.bitchat.android.brand

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class MeshmoLxmfStoreTest {
    private val address = "0123456789abcdef0123456789abcdef"
    private val other = "fedcba9876543210fedcba9876543210"
    private val contact = "contact_" + "ab".repeat(32)
    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
    }

    @After
    fun tearDown() {
        store().clear()
    }

    private fun store() = MeshmoLxmfStore(context.getSharedPreferences("meshmo-lxmf-test", Context.MODE_PRIVATE))

    @Test
    fun `address must be 32 lowercase hex digits`() {
        val links = emptyMap<String, String>()
        assertTrue(MeshmoLxmfLinkRules.canBind(contact, address, links))
        assertFalse(MeshmoLxmfLinkRules.canBind(contact, address.uppercase(), links))
        assertFalse(MeshmoLxmfLinkRules.canBind(contact, address.dropLast(1), links))
        assertFalse(MeshmoLxmfLinkRules.canBind(contact, address + "0", links))
        assertFalse(MeshmoLxmfLinkRules.canBind(contact, "g" + address.drop(1), links))
    }

    @Test
    fun `only verified contacts or the matching LXMF-only conversation can be linked`() {
        val links = emptyMap<String, String>()
        assertTrue(MeshmoLxmfLinkRules.canBind("lxmf_$address", address, links))
        assertFalse(MeshmoLxmfLinkRules.canBind("lxmf_$other", address, links))
        assertFalse(MeshmoLxmfLinkRules.canBind("0123456789abcdef", address, links))
        assertFalse(MeshmoLxmfLinkRules.canBind("nostr_abc", address, links))
        assertFalse(MeshmoLxmfLinkRules.canBind("contact_1234", address, links))
    }

    @Test
    fun `an address belongs to one conversation`() {
        val keys = store()
        assertTrue(keys.bind(contact, address))
        assertFalse(keys.bind("lxmf_$address", address))
        assertTrue(keys.bind(contact, other))
        assertTrue(keys.bind("lxmf_$address", address))
        assertEquals(mapOf(contact to other, "lxmf_$address" to address), keys.links())
    }

    @Test
    fun `links and identity survive a new store instance`() {
        val key = ByteArray(64) { it.toByte() }
        assertTrue(store().bind(contact, address))
        assertTrue(store().saveIdentityKey(key))

        val reopened = store()
        assertEquals(address, reopened.address(contact))
        assertEquals(contact, reopened.contact(address))
        assertArrayEquals(key, reopened.identityKey())
    }

    @Test
    fun `clear erases identity, links and radio choice`() {
        val keys = store()
        keys.saveIdentityKey(ByteArray(64))
        keys.bind(contact, address)
        assertTrue(keys.setRNodeDevice("AA:BB:CC:DD:EE:FF"))

        assertTrue(keys.clear())
        val reopened = store()
        assertNull(reopened.identityKey())
        assertTrue(reopened.links().isEmpty())
        assertNull(reopened.rnodeDevice())
    }

    @Test
    fun `radio device must be a Bluetooth address`() {
        val keys = store()
        assertFalse(keys.setRNodeDevice("not-a-device"))
        assertFalse(keys.setRNodeDevice("aa:bb:cc:dd:ee:ff"))
        assertTrue(keys.setRNodeDevice("AA:BB:CC:DD:EE:FF"))
        assertEquals("AA:BB:CC:DD:EE:FF", keys.rnodeDevice())
        assertTrue(keys.setRNodeDevice(null))
        assertNull(keys.rnodeDevice())
    }

    @Test
    fun `antenna name is kept with the device and forgotten with it`() {
        val keys = store()
        assertTrue(keys.setRNodeDevice("AA:BB:CC:DD:EE:FF", "  RNode 3F2A\n"))
        assertEquals("RNode 3F2A", store().rnodeName())
        // A new choice without a name does not keep the previous one.
        assertTrue(keys.setRNodeDevice("11:22:33:44:55:66"))
        assertNull(keys.rnodeName())
        assertTrue(keys.setRNodeDevice("AA:BB:CC:DD:EE:FF", "RNode 3F2A"))
        assertTrue(keys.setRNodeDevice(null))
        assertNull(keys.rnodeDevice())
        assertNull(keys.rnodeName())
        // Forgetting the antenna leaves links alone.
        assertTrue(keys.bind(contact, address))
        assertTrue(keys.setRNodeDevice(null))
        assertEquals(address, keys.address(contact))
    }

    @Test
    fun `delivery routes are stored apart from links and wiped with the rest`() {
        val keys = store()
        assertTrue(keys.bind(contact, address))
        keys.updateRoutes(mapOf("m1" to "a:1", "m2" to "b:2"), emptyList())
        assertEquals(mapOf("m1" to "a:1", "m2" to "b:2"), store().routes())
        assertEquals(mapOf(contact to address), keys.links())
        keys.updateRoutes(mapOf("m3" to "a:3"), listOf("m1"))
        assertEquals(setOf("m2", "m3"), store().routes().keys)
        assertTrue(keys.clear())
        assertTrue(store().routes().isEmpty())
    }

    @Test
    fun `routes reach the store once delivered, and only the Bluetooth route of upstream counts`() {
        val keys = store()
        keys.updateRoutes(mapOf("old" to "b:1"), emptyList())
        MeshmoRoutes.forget()
        try {
            MeshmoRoutes.attach { keys }
            // attach() reads the store on its own thread: wait until the stored route is back.
            val deadline = System.currentTimeMillis() + 5_000
            while ("old" !in MeshmoRoutes.records.value && System.currentTimeMillis() < deadline) Thread.sleep(10)
            assertEquals(MeshmoRouteRecord(bluetooth = true), MeshmoRoutes.records.value["old"])

            MeshmoRoutes.routed("mesh", MeshmoRoutes.MESH_ROUTE)
            MeshmoRoutes.routed("nostr", "NOSTR")
            MeshmoRoutes.antennaQueued("pending")
            MeshmoRoutes.antennaQueued("antenna")
            MeshmoRoutes.antennaResult("antenna", delivered = true, alreadyDelivered = false)
            MeshmoRoutes.receivedByAntenna("received")
            assertEquals(setOf("old", "mesh", "pending", "antenna", "received"), MeshmoRoutes.records.value.keys)
        } finally {
            // forget() returns once the writes queued before it have landed.
            MeshmoRoutes.forget()
        }
        assertTrue(MeshmoRoutes.records.value.isEmpty())
        val byAntenna = MeshmoRouteRecord(antenna = MeshmoRouteRecord.Antenna.DELIVERED)
        val byBluetooth = MeshmoRouteRecord(bluetooth = true)
        // A route still pending is not worth keeping across restarts.
        assertEquals(
            mapOf("old" to byBluetooth, "mesh" to byBluetooth, "antenna" to byAntenna, "received" to byAntenna),
            store().routes().mapValues { MeshmoRouteRules.decode(it.value) },
        )
    }

    @Test
    fun `scanned keys are kept only while their address is linked`() {
        val keys = store()
        val key = ByteArray(64) { (it + 1).toByte() }
        assertFalse(keys.saveScannedKey("not-an-address", key))
        assertTrue(keys.saveScannedKey(address, key))
        assertTrue(keys.scannedKeys().isEmpty())
        assertTrue(keys.bind("lxmf_$address", address))
        val restored = store().scannedKeys()
        assertEquals(setOf(address), restored.keys)
        assertArrayEquals(key, restored.getValue(address))
        assertEquals(mapOf("lxmf_$address" to address), keys.links())
    }

    @Test
    fun `LXMF addresses can be blocked and the list is wiped with the store`() {
        val keys = store()
        assertFalse(keys.blockAddress("not-an-address"))
        assertTrue(keys.blockAddress(address))
        assertEquals(setOf(address), store().blockedAddresses())
        // Blocking leaves links alone.
        assertTrue(keys.bind("lxmf_$address", address))
        assertEquals(address, keys.address("lxmf_$address"))
        assertTrue(keys.unblockAddress(address))
        assertTrue(store().blockedAddresses().isEmpty())
        assertTrue(keys.blockAddress(other))
        assertTrue(keys.clear())
        assertTrue(store().blockedAddresses().isEmpty())
    }

    @Test
    fun `LXMF-only conversations are recognised`() {
        assertTrue(MeshmoLxmfLinkRules.isLxmfOnlyContact("lxmf_$address"))
        assertFalse(MeshmoLxmfLinkRules.isLxmfOnlyContact(contact))
        assertFalse(MeshmoLxmfLinkRules.isLxmfOnlyContact("lxmf_xyz"))
    }
}

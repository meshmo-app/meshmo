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
    fun `LXMF-only conversations are recognised`() {
        assertTrue(MeshmoLxmfLinkRules.isLxmfOnlyContact("lxmf_$address"))
        assertFalse(MeshmoLxmfLinkRules.isLxmfOnlyContact(contact))
        assertFalse(MeshmoLxmfLinkRules.isLxmfOnlyContact("lxmf_xyz"))
    }
}

package com.bitchat.android.brand

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.bitchat.android.noise.AuthenticatedNoiseSession
import com.bitchat.android.services.ContactIdentityResolver
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class MeshmoLxmfExchangeTest {
    // Reference vector from rns 1.6.2: RNS.Identity.from_bytes(bytes(range(64))).
    private val publicKeyHex =
        "8f40c5adb68f25624ae5b214ea767a6ec94d829d3d7b5e1ad1ba6f3e2138285f" +
            "29acbae141bccaf0b22e1a94d34d0bc7361e526d0bfe12c89794bc9322966dd7"
    private val addressHex = "fae321c442e3c9bdcd7a3e79d850e03c"
    private val address = MeshmoLxmfAddress(unhex(addressHex), unhex(publicKeyHex))

    private val context: Context = ApplicationProvider.getApplicationContext()
    private fun store() = MeshmoLxmfStore(context.getSharedPreferences("meshmo-lxmf-exchange-test", Context.MODE_PRIVATE))

    @After
    fun tearDown() {
        store().clear()
    }

    @Test
    fun `delivery hash matches Reticulum`() {
        assertArrayEquals(unhex(addressHex), MeshmoLxmfAddressCodec.deliveryHash(unhex(publicKeyHex)))
        assertTrue(MeshmoLxmfAddressCodec.matches(address))
        val wrongHash = unhex(addressHex).also { it[0] = (it[0].toInt() xor 1).toByte() }
        assertFalse(MeshmoLxmfAddressCodec.matches(MeshmoLxmfAddress(wrongHash, unhex(publicKeyHex))))
    }

    @Test
    fun `encode and decode round trip`() {
        val wire = MeshmoLxmfAddressCodec.encode(address)
        assertEquals(82, wire.size)
        assertEquals(0xFA.toByte(), wire[0])
        assertEquals(0x01.toByte(), wire[1])
        assertEquals(address, MeshmoLxmfAddressCodec.decode(wire))
        assertEquals(addressHex, MeshmoLxmfAddressCodec.decode(wire)!!.hex)
        assertTrue(MeshmoLxmfExchange.isExchange(wire))
    }

    @Test
    fun `decode rejects wrong length, version and type`() {
        val wire = MeshmoLxmfAddressCodec.encode(address)
        assertNull(MeshmoLxmfAddressCodec.decode(wire.copyOf(81)))
        assertNull(MeshmoLxmfAddressCodec.decode(wire + 0))
        assertNull(MeshmoLxmfAddressCodec.decode(ByteArray(0)))
        assertNull(MeshmoLxmfAddressCodec.decode(wire.copyOf().also { it[1] = 0x02 }))
        assertNull(MeshmoLxmfAddressCodec.decode(wire.copyOf().also { it[0] = 0x01 }))
        // BitChat payload types never reach the exchange hook.
        assertFalse(MeshmoLxmfExchange.isExchange(byteArrayOf(0x01) + wire.copyOfRange(1, wire.size)))
        assertFalse(MeshmoLxmfExchange.isExchange(ByteArray(0)))
    }

    @Test
    fun `address leaves once per peer and Noise generation`() {
        val exchanger = MeshmoLxmfExchanger()
        val link = FakeLink()
        link.sessions["peer-a"] = session(1, 1)
        link.sessions["peer-b"] = session(2, 2)

        assertFalse(exchanger.offer(link, "peer-a", null))
        assertFalse(exchanger.offer(link, "peer-c", address))
        assertTrue(exchanger.offer(link, "peer-a", address))
        // A received exchange in the same generation is not answered again.
        assertFalse(exchanger.offer(link, "peer-a", address))
        assertTrue(exchanger.offer(link, "peer-b", address))
        // A new handshake is a new generation: the address goes out once more.
        link.sessions["peer-a"] = session(1, 3)
        assertTrue(exchanger.offer(link, "peer-a", address))
        assertFalse(exchanger.offer(link, "peer-a", address))
        assertEquals(listOf("peer-a", "peer-b", "peer-a"), link.sent.map { it.first })
        link.sent.forEach { assertArrayEquals(MeshmoLxmfAddressCodec.encode(address), it.second) }

        exchanger.clear()
        assertTrue(exchanger.offer(link, "peer-a", address))
    }

    @Test
    fun `a generation whose send failed is not retried`() {
        val exchanger = MeshmoLxmfExchanger()
        val link = FakeLink(accept = false)
        link.sessions["peer-a"] = session(1, 1)
        assertFalse(exchanger.offer(link, "peer-a", address))
        assertFalse(exchanger.offer(link, "peer-a", address))
        assertEquals(1, link.sent.size)
    }

    @Test
    fun `a new address replaces the old one, another contact cannot take it`() {
        val keys = store()
        val alice = ContactIdentityResolver.contactConversationIdForNoiseKey(ByteArray(32) { 1 })
        val mallory = ContactIdentityResolver.contactConversationIdForNoiseKey(ByteArray(32) { 2 })
        val newer = "0123456789abcdef0123456789abcdef"

        assertTrue(keys.bind(alice, addressHex))
        assertFalse(keys.bind(mallory, addressHex))
        assertNull(keys.address(mallory))
        assertEquals(alice, keys.contact(addressHex))

        assertTrue(keys.bind(alice, newer))
        assertEquals(newer, keys.address(alice))
        assertNull(keys.contact(addressHex))
        // The released address may now belong to someone else.
        assertTrue(keys.bind(mallory, addressHex))
        assertFalse(keys.bind(alice, addressHex))
    }

    @Test
    fun `QR form parses and validates`() {
        val qr = MeshmoLxmfAddressCodec.qr(address)
        assertEquals("meshmo://lxmf?d=$addressHex&k=$publicKeyHex", qr)
        assertEquals(address, MeshmoLxmfAddressCodec.parseQr(qr))
        assertEquals(address, MeshmoLxmfAddressCodec.parseQr("meshmo://lxmf?k=$publicKeyHex&d=$addressHex"))
        assertEquals(address, MeshmoLxmfAddressCodec.parseQr(qr.uppercase().replace("MESHMO://LXMF?D=", "meshmo://lxmf?d=").replace("&K=", "&k=")))

        val otherHash = "0123456789abcdef0123456789abcdef"
        listOf(
            "meshmo://lxmf?d=$otherHash&k=$publicKeyHex",
            "meshmo://lxmf?d=$addressHex",
            "meshmo://lxmf?d=$addressHex&k=$publicKeyHex&x=1",
            "meshmo://lxmf?d=$addressHex&d=$addressHex",
            "meshmo://lxmf?d=${addressHex.drop(1)}&k=$publicKeyHex",
            "meshmo://lxmf?d=$addressHex&k=${publicKeyHex}00",
            "meshmo://lxmf?d=$addressHex&k=g${publicKeyHex.drop(1)}",
            "meshmo://other?d=$addressHex&k=$publicKeyHex",
            "bitchat://lxmf?d=$addressHex&k=$publicKeyHex",
            ""
        ).forEach { assertNull(it, MeshmoLxmfAddressCodec.parseQr(it)) }
    }

    private class FakeLink(private val accept: Boolean = true) : MeshmoLxmfExchanger.Link {
        val sessions = mutableMapOf<String, AuthenticatedNoiseSession>()
        val sent = mutableListOf<Pair<String, ByteArray>>()
        override fun session(peerID: String) = sessions[peerID]
        override fun send(plaintext: ByteArray, peerID: String, session: AuthenticatedNoiseSession): Boolean {
            sent += peerID to plaintext
            return accept
        }
    }

    private fun session(key: Int, token: Int) =
        AuthenticatedNoiseSession(ByteArray(32) { key.toByte() }, ByteArray(32) { token.toByte() })

    private fun unhex(text: String) =
        ByteArray(text.length / 2) { text.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
}

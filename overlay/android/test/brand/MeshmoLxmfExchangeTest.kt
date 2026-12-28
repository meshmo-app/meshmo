package com.bitchat.android.brand

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.bitchat.android.noise.AuthenticatedNoiseSession
import com.bitchat.android.services.ContactIdentityResolver
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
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
    @Test fun oneRetryPerOutage() {
        for (ready in listOf(8_000L, 11_000L, 86_400_000L)) {
            val attempts = RelayAttempts()
            val first = requireNotNull(attempts.select("a"))
            val retry = requireNotNull(attempts.failed(first))
            assertNull(attempts.failed(first))
            assertEquals(10_000L, RelayAttempts.DELAY_MS)
            repeat(10) { assertNull(attempts.select("a")) }
            assertTrue(attempts.valid(retry, "a"))
            if (RelayAttempts.DELAY_MS >= ready) {
                attempts.reset()
                assertFalse(attempts.valid(retry, "a"))
                assertTrue(attempts.select("a")!!.first)
            } else {
                assertNull(attempts.failed(retry))
                repeat(100) {
                    attempts.cancel()
                    assertNull(attempts.select("a"))
                }
                val manual = requireNotNull(attempts.select("a", manual = true))
                assertNull(attempts.failed(manual))
            }
        }
    }

    @Test fun manualFirstAndCancelledSelection() {
        val attempts = RelayAttempts()
        val manual = requireNotNull(attempts.select("a", manual = true))
        assertFalse(manual.first)
        assertNull(attempts.failed(manual))
        assertNull(attempts.select("a"))

        attempts.reset()
        val pending = requireNotNull(attempts.select("a"))
        attempts.cancel()
        assertFalse(attempts.valid(pending, "a"))
        assertNull(attempts.failed(pending))
        assertTrue(attempts.select("a")!!.first)
    }

    @Test fun staleRelayWorkCannotStart() {
        val attempts = RelayAttempts()
        val retry = requireNotNull(attempts.failed(attempts.select("a")!!))
        assertFalse(attempts.valid(retry, null))
        assertFalse(attempts.valid(retry, "b"))
        attempts.select("a", manual = true)
        assertFalse(attempts.valid(retry, "a"))
        val other = requireNotNull(attempts.select("b"))
        attempts.cancel()
        assertNull(attempts.failed(other))
        assertFalse(attempts.valid(other, "b"))
    }

    // Reference vector from rns 1.6.2: RNS.Identity.from_bytes(bytes(range(64))).
    private val publicKeyHex =
        "8f40c5adb68f25624ae5b214ea767a6ec94d829d3d7b5e1ad1ba6f3e2138285f" +
            "29acbae141bccaf0b22e1a94d34d0bc7361e526d0bfe12c89794bc9322966dd7"
    private val addressHex = "fae321c442e3c9bdcd7a3e79d850e03c"
    private val address = MeshmoLxmfAddress(unhex(addressHex), unhex(publicKeyHex))
    // Exchange v2 vector (docs/LXMF-ADDRESS-EXCHANGE.md), signed by rns 1.6.2.
    private val senderNoise = ByteArray(32) { (0x40 + it).toByte() }
    private val recipientNoise = ByteArray(32) { (0x60 + it).toByte() }
    private val signatureHex =
        "4270f5382eb79127559ca217473dbb4e271470a42e02c9faceb0bfb594712af4" +
            "00db84ecc432f5a148a4fb87717992951336331e3117bf7658d02c39e7e31008"
    private val vector = unhex("fa02$addressHex$publicKeyHex$signatureHex")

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
    fun `shared v2 vector decodes and verifies byte for byte`() {
        assertEquals(146, MeshmoLxmfAddressCodec.SIZE)
        assertEquals(146, vector.size)
        val exchange = MeshmoLxmfAddressCodec.decode(vector)!!
        assertEquals(address, exchange.address)
        assertArrayEquals(unhex(signatureHex), exchange.signature)
        assertArrayEquals(
            "meshmo-lxmf-bind-v2".toByteArray() + senderNoise + recipientNoise + unhex(addressHex),
            MeshmoLxmfAddressCodec.signedData(senderNoise, recipientNoise, unhex(addressHex))
        )
        assertTrue(MeshmoLxmfAddressCodec.verify(exchange, senderNoise, recipientNoise))
        assertTrue(MeshmoLxmfExchange.isExchange(vector))
    }

    @Test
    fun `the app signs the same bytes as Reticulum`() {
        val identity = MeshmoLxmfIdentity(ByteArray(64) { it.toByte() })
        assertEquals(address, identity.address)
        assertArrayEquals(vector, identity.exchangePayload(senderNoise, recipientNoise))
        assertFalse(MeshmoLxmfIdentity.newKey().contentEquals(MeshmoLxmfIdentity.newKey()))
        assertTrue(runCatching { MeshmoLxmfIdentity(ByteArray(63)) }.isFailure)
    }

    @Test
    fun `our address is ready without an antenna and changes after a wipe`() = runBlocking {
        val keys = store()
        MeshmoLxmf.store = keys
        try {
            suspend fun startedAddress(): MeshmoLxmfAddress {
                MeshmoLxmf.startIfConfigured(context)
                return withTimeout(10_000) {
                    while (MeshmoLxmf.exchangeAddress() == null) delay(10)
                    MeshmoLxmf.exchangeAddress()!!
                }
            }
            val first = startedAddress()
            assertEquals(MeshmoLxmf.Engine.STOPPED, MeshmoLxmf.engine.value)
            assertEquals(first, MeshmoLxmfIdentity(keys.identityKey()!!).address)
            val payload = MeshmoLxmfAddressCodec.decode(MeshmoLxmf.exchangePayload(senderNoise, recipientNoise)!!)!!
            assertEquals(first, payload.address)
            assertTrue(MeshmoLxmfAddressCodec.verify(payload, senderNoise, recipientNoise))

            MeshmoLxmf.forgetAll(context)
            assertNull(MeshmoLxmf.exchangeAddress())
            assertNull(MeshmoLxmf.exchangePayload(senderNoise, recipientNoise))
            assertNull(keys.identityKey())
            assertFalse(first == startedAddress())
        } finally {
            MeshmoLxmf.forgetAll(context)
            MeshmoLxmf.store = null
            MeshmoLxmf.links = null
        }
    }

    @Test
    fun `an exchange decrypted by another session is refused`() {
        val exchange = MeshmoLxmfAddressCodec.decode(vector)!!
        // Copied and resent by another phone: its Noise static key differs.
        assertFalse(MeshmoLxmfAddressCodec.verify(exchange, ByteArray(32), recipientNoise))
        // Meant for someone else.
        assertFalse(MeshmoLxmfAddressCodec.verify(exchange, senderNoise, ByteArray(32)))
        assertFalse(MeshmoLxmfAddressCodec.verify(exchange, recipientNoise, senderNoise))
        assertFalse(MeshmoLxmfAddressCodec.verify(exchange, senderNoise.copyOf(31), recipientNoise))
    }

    @Test
    fun `tampered exchanges are refused`() {
        for (position in 2 until vector.size) {
            val tampered = vector.copyOf().also { it[position] = (it[position].toInt() xor 1).toByte() }
            val exchange = MeshmoLxmfAddressCodec.decode(tampered)!!
            assertFalse("byte $position", MeshmoLxmfAddressCodec.verify(exchange, senderNoise, recipientNoise))
        }
    }

    @Test
    fun `decode accepts only the exact v2 format`() {
        assertNull(MeshmoLxmfAddressCodec.decode(vector.copyOf(145)))
        assertNull(MeshmoLxmfAddressCodec.decode(vector + 0))
        assertNull(MeshmoLxmfAddressCodec.decode(ByteArray(0)))
        assertNull(MeshmoLxmfAddressCodec.decode(vector.copyOf().also { it[1] = 0x01 }))
        assertNull(MeshmoLxmfAddressCodec.decode(vector.copyOf().also { it[0] = 0x01 }))
        // Version 1 (82 bytes, no signature) is ignored.
        assertNull(MeshmoLxmfAddressCodec.decode(byteArrayOf(0xFA.toByte(), 0x01) + unhex(addressHex) + unhex(publicKeyHex)))
        // BitChat payload types never reach the exchange hook.
        assertFalse(MeshmoLxmfExchange.isExchange(byteArrayOf(0x01) + vector.copyOfRange(1, vector.size)))
        assertFalse(MeshmoLxmfExchange.isExchange(ByteArray(0)))
    }

    @Test
    fun `address leaves for each peer and Noise generation, once at a time`() {
        val exchanger = MeshmoLxmfExchanger(nowMs = { 0L })
        val link = FakeLink()
        val signer = FakeSigner()
        link.sessions["peer-a"] = session(1, 1)
        link.sessions["peer-b"] = session(2, 2)

        assertFalse(exchanger.offer(link, "peer-a", null))
        assertFalse(exchanger.offer(link, "peer-c", signer))
        assertTrue(exchanger.offer(link, "peer-a", signer))
        // A received exchange in the same generation is not answered again, nor signed again.
        assertFalse(exchanger.offer(link, "peer-a", signer))
        assertTrue(exchanger.offer(link, "peer-b", signer))
        // A new handshake is a new generation: the address goes out once more.
        link.sessions["peer-a"] = session(1, 3)
        assertTrue(exchanger.offer(link, "peer-a", signer))
        assertFalse(exchanger.offer(link, "peer-a", signer))
        assertEquals(listOf("peer-a", "peer-b", "peer-a"), link.sent.map { it.first })
        // Each payload is signed for the remote static key of its session.
        assertEquals(listOf(1, 2, 1), signer.remotes.map { it[0].toInt() })
        link.sent.forEach { assertEquals(146, it.second.size) }

        exchanger.clear()
        assertTrue(exchanger.offer(link, "peer-a", signer))
    }

    @Test
    fun `nothing leaves without a signed payload`() {
        val exchanger = MeshmoLxmfExchanger()
        val link = FakeLink()
        link.sessions["peer-a"] = session(1, 1)
        assertFalse(exchanger.offer(link, "peer-a", MeshmoLxmfExchanger.Signer { null }))
        assertFalse(exchanger.offer(link, "peer-a", MeshmoLxmfExchanger.Signer { ByteArray(82) }))
        assertTrue(link.sent.isEmpty())
        // The generation was not used up.
        assertTrue(exchanger.offer(link, "peer-a", FakeSigner()))
    }

    @Test
    fun `a lost exchange is sent again, a few times, and less once the peer answered`() {
        var now = 0L
        val exchanger = MeshmoLxmfExchanger(nowMs = { now })
        val link = FakeLink(accept = false)
        val silent = session(1, 1)
        val answering = session(2, 1)
        link.sessions["silent"] = silent
        link.sessions["answering"] = answering
        fun offerBoth() = listOf("silent", "answering").forEach { exchanger.offer(link, it, FakeSigner()) }

        offerBoth()
        now = 14_999
        offerBoth()
        assertEquals(2, link.sent.size)
        exchanger.admit("answering", answering)
        now = 15_000
        offerBoth()
        assertEquals(4, link.sent.size)
        now += 60_000
        offerBoth()
        now += 3_600_000
        offerBoth()
        assertEquals(3, link.sent.count { it.first == "silent" })
        assertEquals(2, link.sent.count { it.first == "answering" })
    }

    @Test
    fun `the key of an exchanged address is kept with its link`() {
        val keys = store()
        val links = MeshmoLxmfLinks(keys)
        val publicKey = unhex(publicKeyHex)
        // Heard only: the key is known while the process lives, and nothing is written.
        assertEquals(MeshmoLxmfLinks.Bound.MEMORY, links.bindExchange(contact(7), addressHex, keep = false, publicKey = publicKey))
        assertArrayEquals(publicKey, links.keys().getValue(addressHex))
        assertTrue(keys.linkedKeys().isEmpty())
        // A conversation exists: the key is stored with the link, for the next start of Reticulum.
        assertTrue(links.persist(contact(7)))
        assertArrayEquals(publicKey, MeshmoLxmfLinks(store()).keys().getValue(addressHex))
    }

    @Test
    fun `one received exchange per peer and Noise generation`() {
        val exchanger = MeshmoLxmfExchanger()
        assertTrue(exchanger.admit("peer-a", session(1, 1)))
        assertFalse(exchanger.admit("peer-a", session(1, 1)))
        assertTrue(exchanger.admit("peer-b", session(2, 1)))
        assertTrue(exchanger.admit("peer-a", session(1, 2)))
        exchanger.clear()
        assertTrue(exchanger.admit("peer-a", session(1, 1)))
    }

    @Test
    fun `exchanged addresses stay in memory unless kept, within the cap`() {
        val keys = store()
        val links = MeshmoLxmfLinks(keys, maxStored = 2)
        val alice = contact(1)
        val bob = contact(2)
        val carol = contact(3)
        val other = "0123456789abcdef0123456789abcdef"

        assertEquals(MeshmoLxmfLinks.Bound.MEMORY, links.bindExchange(alice, addressHex, keep = false))
        assertTrue(keys.links().isEmpty())
        assertEquals(addressHex, links.address(alice))
        assertEquals(alice, links.contact(addressHex))
        // Taken in memory is taken: nobody else, not even a scanned conversation, gets it.
        assertEquals(MeshmoLxmfLinks.Bound.REFUSED, links.bindExchange(bob, addressHex, keep = true))
        assertFalse(links.bindScanned(addressHex))
        // A conversation now exists: the link is written.
        assertTrue(links.persist(alice))
        assertEquals(mapOf(alice to addressHex), keys.links())
        assertFalse(links.inMemory(alice))

        assertEquals(MeshmoLxmfLinks.Bound.STORED, links.bindExchange(bob, other, keep = true))
        // The cap is reached: a third kept contact stays in memory.
        val third = "fedcba9876543210fedcba9876543210"
        assertEquals(MeshmoLxmfLinks.Bound.MEMORY, links.bindExchange(carol, third, keep = true))
        assertFalse(links.persist(carol))
        assertEquals(setOf(alice, bob), keys.links().keys)
        // A contact already stored is updated whatever the cap.
        val newer = "00000000000000000000000000000001"
        assertEquals(MeshmoLxmfLinks.Bound.STORED, links.bindExchange(alice, newer, keep = false))
        assertEquals(newer, keys.address(alice))

        links.forgetMemory()
        assertNull(links.address(carol))
    }

    @Test
    fun `an address received before the first message is stored once the contact is kept`() {
        val keys = store()
        val links = MeshmoLxmfLinks(keys)
        val alice = contact(1)
        links.persistKept { error("Nothing waits: the conversations are not read") }
        links.bindExchange(alice, addressHex, keep = false, publicKey = unhex(publicKeyHex))
        links.persistKept { setOf(contact(2)) }
        assertTrue(keys.links().isEmpty())
        links.persistKept { setOf(alice, contact(2)) }
        assertEquals(mapOf(alice to addressHex), keys.links())
        assertArrayEquals(unhex(publicKeyHex), keys.linkedKeys()[addressHex])
        assertFalse(links.inMemory(alice))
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
    fun `a scanned address opens its own conversation, or names the contact that has it`() {
        val keys = store()
        MeshmoLxmf.store = keys
        MeshmoLxmf.links = null
        try {
            val conversation = "lxmf_$addressHex"
            assertEquals(MeshmoLxmf.Scan.Open(conversation), MeshmoLxmf.acceptScanned(context, address))
            assertEquals(mapOf(conversation to addressHex), keys.links())
            assertArrayEquals(unhex(publicKeyHex), keys.linkedKeys().getValue(addressHex))
            // Scanned again: the same conversation.
            assertEquals(MeshmoLxmf.Scan.Open(conversation), MeshmoLxmf.acceptScanned(context, address))

            // An address a Bluetooth contact already has is named, never opened in its place.
            val otherKey = ByteArray(64) { (it + 1).toByte() }
            val other = MeshmoLxmfAddress(MeshmoLxmfAddressCodec.deliveryHash(otherKey), otherKey)
            val alice = contact(1)
            assertEquals(MeshmoLxmfLinks.Bound.STORED, MeshmoLxmf.links(context).bindExchange(alice, other.hex, keep = true))
            assertEquals(MeshmoLxmf.Scan.LinkedTo(alice), MeshmoLxmf.acceptScanned(context, other))
            assertNull(keys.address("lxmf_${other.hex}"))

            // A hash that does not belong to the key is refused.
            val forged = MeshmoLxmfAddress(unhex(addressHex), otherKey)
            assertEquals(MeshmoLxmf.Scan.Refused, MeshmoLxmf.acceptScanned(context, forged))
        } finally {
            MeshmoLxmf.store = null
            MeshmoLxmf.links = null
        }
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

    private class FakeSigner : MeshmoLxmfExchanger.Signer {
        val remotes = mutableListOf<ByteArray>()
        override fun payload(remoteStaticKey: ByteArray): ByteArray {
            remotes += remoteStaticKey
            return ByteArray(MeshmoLxmfAddressCodec.SIZE)
        }
    }

    private fun contact(seed: Int) = ContactIdentityResolver.contactConversationIdForNoiseKey(ByteArray(32) { seed.toByte() })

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

/** Antenna sharing (docs/ANTENNA-RELAY.md): wire format and choice of the nearby antenna, as on iOS. */
class MeshmoRelayTest {
    private val packet = ByteArray(40) { 0x42 }

    @Test
    fun wireFormatMatchesIos() {
        assertArrayEquals(byteArrayOf(0xFB.toByte(), 0x01, 0x01), MeshmoRelayCodec.encode(MeshmoRelayCodec.Kind.OFFER))
        val frame = MeshmoRelayCodec.encode(MeshmoRelayCodec.Kind.TO_ANTENNA, packet)!!
        assertArrayEquals(byteArrayOf(0xFB.toByte(), 0x01, 0x02), frame.copyOfRange(0, 3))
        val decoded = MeshmoRelayCodec.decode(frame)!!
        assertEquals(MeshmoRelayCodec.Kind.TO_ANTENNA, decoded.kind)
        assertArrayEquals(packet, decoded.packet)
        assertEquals(MeshmoRelayCodec.Kind.FROM_ANTENNA,
            MeshmoRelayCodec.decode(byteArrayOf(0xFB.toByte(), 0x01, 0x03) + packet)?.kind)
        assertTrue(MeshmoRelay.isRelay(frame))
        assertFalse(MeshmoRelay.isRelay(byteArrayOf(MeshmoLxmfAddressCodec.TYPE)))
    }

    @Test
    fun theScannedNoticeCarriesNothing() {
        val notice = byteArrayOf(0xFB.toByte(), 0x01, 0x04)
        assertArrayEquals(notice, MeshmoRelayCodec.encode(MeshmoRelayCodec.Kind.SCANNED))
        assertEquals(MeshmoRelayCodec.Kind.SCANNED, MeshmoRelayCodec.decode(notice)?.kind)
        assertNull(MeshmoRelayCodec.encode(MeshmoRelayCodec.Kind.SCANNED, packet))
        assertNull(MeshmoRelayCodec.decode(notice + packet))
    }

    @Test
    fun malformedPayloadsAreDropped() {
        assertNull(MeshmoRelayCodec.decode(byteArrayOf(0xFB.toByte(), 0x02, 0x01)))
        assertNull(MeshmoRelayCodec.decode(byteArrayOf(0xFB.toByte(), 0x01, 0x09) + packet))
        assertNull(MeshmoRelayCodec.decode(byteArrayOf(0xFB.toByte(), 0x01, 0x01) + packet))
        assertNull(MeshmoRelayCodec.decode(byteArrayOf(0xFB.toByte(), 0x01, 0x02)))
        assertNull(MeshmoRelayCodec.encode(MeshmoRelayCodec.Kind.FROM_ANTENNA, ByteArray(MeshmoRelayCodec.MAX_PACKET + 1)))
        assertNull(MeshmoRelayCodec.decode(byteArrayOf(0xFB.toByte(), 0x01)))
    }

    @Test
    fun hopsFromTheTtlLeft() {
        assertEquals(0, MeshmoRelayRules.hops(7, 7))
        assertEquals(2, MeshmoRelayRules.hops(5, 7))
        assertEquals(0, MeshmoRelayRules.hops(9, 7))
        assertEquals(2, MeshmoRelayRules.phonesAway(1))
    }

    @Test
    fun closestFreshOfferWinsAndTheCurrentOneIsKept() {
        val now = 1_000_000L
        val offers = listOf(
            MeshmoRelayRules.Offer("a", 2, now),
            MeshmoRelayRules.Offer("b", 0, now - MeshmoRelayRules.OFFER_LIFETIME_MS - 1),
            MeshmoRelayRules.Offer("c", MeshmoRelayRules.MAX_HOPS + 1, now),
        )
        assertEquals("a", MeshmoRelayRules.best(offers, null, now)?.peerID)
        val more = offers + MeshmoRelayRules.Offer("d", 2, now - 5_000)
        assertEquals("d", MeshmoRelayRules.best(more, "d", now)?.peerID)
        val closer = more + MeshmoRelayRules.Offer("b", 1, now)
        assertEquals("b", MeshmoRelayRules.best(closer, "d", now)?.peerID)
        assertNull(MeshmoRelayRules.best(emptyList(), "a", now))
    }
}

/** "Se scanner": the peer a verification code names, and Meshmo's QR code. */
class BrandScanTest {
    @Test
    fun theConnectedPeerWithTheScannedNoiseKeyOpens() {
        val keys = mapOf("aaaa" to ByteArray(32) { 1 }, "bbbb" to ByteArray(32) { 2 })
        val wanted = MeshmoLxmfAddressCodec.hex(ByteArray(32) { 2 }).uppercase()
        assertEquals("bbbb", BrandScanRules.peerWithNoiseKey(listOf("aaaa", "bbbb"), wanted) { keys[it] })
        assertNull(BrandScanRules.peerWithNoiseKey(listOf("aaaa"), wanted) { keys[it] })
    }

    @Test
    fun aCodeOutOfRangeIsTriedAgainWhileTheCameraIsUp() {
        assertTrue(BrandScanRules.retries("code", scanning = true, handled = false, stillValid = true))
        assertFalse(BrandScanRules.retries(null, scanning = true, handled = false, stillValid = true))
        assertFalse(BrandScanRules.retries("code", scanning = false, handled = false, stillValid = true))
        assertFalse(BrandScanRules.retries("code", scanning = true, handled = true, stillValid = true))
        assertFalse(BrandScanRules.retries("code", scanning = true, handled = false, stillValid = false))
    }

    @Test
    fun bothWaysTheSecondScanOpensTheConversation() {
        // A scans B first: A shows its code and waits, B's notice turns B to its camera.
        assertFalse(BrandScanRules.opensAfterScan("bbbb", scannedBy = null))
        assertEquals(BrandScanRules.SignalAction.SCAN, BrandScanRules.actionOnSignal("aaaa", waitingFor = null))
        // B scans A back: B opens at once, and B's notice opens A's conversation.
        assertTrue(BrandScanRules.opensAfterScan("aaaa", scannedBy = "aaaa"))
        assertEquals(BrandScanRules.SignalAction.OPEN, BrandScanRules.actionOnSignal("bbbb", waitingFor = "bbbb"))
        // Someone else's notice or scan does not open the wrong conversation.
        assertEquals(BrandScanRules.SignalAction.IGNORE, BrandScanRules.actionOnSignal("cccc", waitingFor = "bbbb"))
        assertFalse(BrandScanRules.opensAfterScan("cccc", scannedBy = "aaaa"))
    }

    @Test
    fun theLogoLeavesFinderPatternsAndMostOfTheCodeAlone() {
        val matrix = BrandQRMatrix.of("bitchat://verify?" + "a".repeat(400))!!
        assertTrue(matrix.count >= 21)
        assertTrue(matrix.isFinder(0, 0) && matrix.isFinder(matrix.count - 1, 0) && !matrix.isFinder(matrix.count - 1, matrix.count - 1))
        val logo = matrix.logoCells
        assertFalse(logo.contains(6, 6))
        // At most 5 % of the modules sit under the logo, well within what level Q recovers.
        assertTrue(logo.width * logo.width * 100 <= matrix.count * matrix.count * 5)
        assertEquals(0, (matrix.count - logo.width) % 2)
    }
}

class BrandAliasTest {
    @Test
    fun anAliasIsTrimmedAndKeptShort() {
        assertEquals("Maman", BrandAliasRules.clean("  Maman  "))
        assertEquals("Tante Lou", BrandAliasRules.clean("Tante \n  Lou"))
        assertEquals("", BrandAliasRules.clean("   "))
        assertEquals(BrandAliasRules.MAX_LENGTH, BrandAliasRules.clean("a".repeat(80)).length)
    }
}

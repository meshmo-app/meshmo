package com.bitchat.android.brand

import com.bitchat.android.model.RequestSyncPacket
import com.bitchat.android.protocol.BitchatPacket
import com.bitchat.android.protocol.MessageType
import com.bitchat.android.protocol.SpecialRecipients
import com.bitchat.android.sync.GossipSyncManager
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Backfill of group messages by gossip sync, as bitchat iOS v1.8.0 does it. */
@OptIn(ExperimentalCoroutinesApi::class)
class MeshmoGroupSyncTest {
    private var now = 1_797_000_100_000L
    private val sender = ByteArray(8) { (it + 1).toByte() }

    private fun packet(
        payload: ByteArray = byteArrayOf(1, 2, 3),
        timestampMs: Long = now,
        type: UByte = MeshmoGroupEnvelope.PACKET_TYPE,
        recipient: ByteArray? = null,
        from: ByteArray = sender,
    ) = BitchatPacket(type = type, senderID = from, recipientID = recipient, timestamp = timestampMs.toULong(), payload = payload, ttl = 7u)

    private class Sync(val scope: TestScope, val gossip: GossipSyncManager) {
        val broadcast = ArrayList<BitchatPacket>()
        val direct = ArrayList<Pair<String, BitchatPacket>>()
    }

    private fun sync(): Sync {
        val dispatcher = StandardTestDispatcher()
        val scope = TestScope(dispatcher)
        val gossip = GossipSyncManager(
            myPeerID = "0102030405060708",
            scope = scope,
            configProvider = object : GossipSyncManager.ConfigProvider {
                override fun seenCapacity(): Int = 100
                override fun gcsMaxBytes(): Int = 256
                override fun gcsTargetFpr(): Double = 0.01
            },
            syncIntervalProvider = { 5_000L },
            ioDispatcher = dispatcher,
            wallClockMs = { now }
        )
        val sync = Sync(scope, gossip)
        gossip.delegate = object : GossipSyncManager.Delegate {
            override fun sendPacket(packet: BitchatPacket) { sync.broadcast.add(packet) }
            override fun sendPacketToPeer(peerID: String, packet: BitchatPacket) { sync.direct.add(peerID to packet) }
            override fun signPacketForBroadcast(packet: BitchatPacket): BitchatPacket = packet
        }
        return sync
    }

    /** A request whose filter holds nothing, so that every packet is missing. */
    private fun emptyRequest(types: ByteArray?) = RequestSyncPacket(p = 7, m = 1, data = ByteArray(0), types = types)

    private fun served(sync: Sync, types: ByteArray?): List<BitchatPacket> {
        sync.direct.clear()
        sync.gossip.handleRequestSync("1112131415161718", emptyRequest(types))
        sync.scope.advanceUntilIdle()
        return sync.direct.map { it.second }
    }

    // MARK: - Packet store

    @Test
    fun `only broadcasts of type 0x25 with a payload are group broadcasts`() {
        assertTrue(MeshmoGroupPackets.isGroupBroadcast(packet()))
        assertTrue(MeshmoGroupPackets.isGroupBroadcast(packet(recipient = SpecialRecipients.BROADCAST)))
        assertFalse(MeshmoGroupPackets.isGroupBroadcast(packet(recipient = ByteArray(8) { 9 })))
        assertFalse(MeshmoGroupPackets.isGroupBroadcast(packet(payload = ByteArray(0))))
        assertFalse(MeshmoGroupPackets.isGroupBroadcast(packet(type = MessageType.MESSAGE.value)))
    }

    @Test
    fun `a request names group messages with bit 10 of its little-endian types`() {
        assertArrayEquals(byteArrayOf(0x04, 0x00, 0x02, 0x03, 0x04), MeshmoGroupPackets.REQUEST_TYPES_TLV)
        assertTrue(MeshmoGroupPackets.asksForGroups(byteArrayOf(0x03, 0x04)))
        assertTrue(MeshmoGroupPackets.asksForGroups(byteArrayOf(0x00, 0x04, 0x00)))
        assertFalse(MeshmoGroupPackets.asksForGroups(byteArrayOf(0x03)))
        assertFalse(MeshmoGroupPackets.asksForGroups(byteArrayOf(0x03, 0x03)))
        assertFalse(MeshmoGroupPackets.asksForGroups(ByteArray(0)))
        assertFalse(MeshmoGroupPackets.asksForGroups(ByteArray(9) { 0xFF.toByte() }))
        assertFalse(MeshmoGroupPackets.asksForGroups(null))
    }

    @Test
    fun `the store keeps 200 fresh packets, oldest out first`() {
        val store = MeshmoGroupPackets { now }
        repeat(205) { store.offer("id$it", packet(payload = byteArrayOf(it.toByte()), timestampMs = now - 205 + it)) }
        val kept = store.fresh().map { it.first }
        assertEquals(200, kept.size)
        assertEquals("id5", kept.first())
        assertEquals("id204", kept.last())

        // Not kept: too old, dated too far ahead, addressed to one peer, another type.
        store.clear()
        store.offer("old", packet(timestampMs = now - MeshmoGroupPackets.MAX_AGE_MS - 1))
        store.offer("future", packet(timestampMs = now + MeshmoGroupPackets.MAX_FUTURE_SKEW_MS + 1))
        store.offer("direct", packet(recipient = ByteArray(8) { 9 }))
        store.offer("message", packet(type = MessageType.MESSAGE.value))
        assertTrue(store.fresh().isEmpty())
        store.offer("edge", packet(timestampMs = now - MeshmoGroupPackets.MAX_AGE_MS))
        store.offer("ahead", packet(timestampMs = now + MeshmoGroupPackets.MAX_FUTURE_SKEW_MS))
        assertEquals(listOf("edge", "ahead"), store.fresh().map { it.first })
    }

    @Test
    fun `the store holds at most 4 MiB of payload`() {
        val store = MeshmoGroupPackets { now }
        val megabyte = ByteArray(1024 * 1024)
        repeat(5) { store.offer("id$it", packet(payload = megabyte)) }
        assertEquals(listOf("id1", "id2", "id3", "id4"), store.fresh().map { it.first })
        store.offer("huge", packet(payload = ByteArray(MeshmoGroupPackets.BYTE_BUDGET + 1)))
        assertEquals(4, store.fresh().size)
    }

    @Test
    fun `packets age out and leave with their sender`() {
        val store = MeshmoGroupPackets { now }
        val other = ByteArray(8) { 0x55 }
        store.offer("a", packet(timestampMs = now - 800_000))
        store.offer("b", packet(payload = byteArrayOf(9), from = other))
        assertTrue(store.removeSender("5555555555555555"))
        assertFalse(store.removeSender("5555555555555555"))
        assertEquals(listOf("a"), store.fresh().map { it.first })
        now += 200_000
        assertTrue(store.fresh().isEmpty())
    }

    // MARK: - GossipSyncManager hooks

    @Test
    fun `a sync request names announces, messages and group messages for an iPhone to answer with all three`() {
        val sync = sync()
        sync.gossip.start()
        sync.scope.advanceTimeBy(5_001L)
        sync.scope.runCurrent()
        sync.gossip.stop()

        val request = sync.broadcast.single()
        assertEquals(MessageType.REQUEST_SYNC.value, request.type)
        assertArrayEquals(MeshmoGroupPackets.REQUEST_TYPES_TLV, request.payload.takeLast(5).toByteArray())
        val decoded = RequestSyncPacket.decode(request.payload)!!
        assertArrayEquals(byteArrayOf(0x03, 0x04), decoded.types)
        assertTrue(MeshmoGroupPackets.asksForGroups(decoded.types))
    }

    @Test
    fun `a request without the types field still decodes, with no types`() {
        val plain = RequestSyncPacket(p = 7, m = 128, data = byteArrayOf(1, 2)).encode()
        val decoded = RequestSyncPacket.decode(plain)!!
        assertEquals(null, decoded.types)
        assertEquals(128L, decoded.m)
    }

    @Test
    fun `group messages are kept and served only to a request that names them`() {
        val sync = sync()
        val group = packet(payload = byteArrayOf(7, 7, 7))
        val public = packet(payload = "bonjour".toByteArray(), type = MessageType.MESSAGE.value, recipient = SpecialRecipients.BROADCAST)
        sync.gossip.onPublicPacketSeen(group)
        sync.gossip.onPublicPacketSeen(public)
        // Never kept: a 0x25 packet addressed to one peer, and one that is too old.
        sync.gossip.onPublicPacketSeen(packet(payload = byteArrayOf(8), recipient = ByteArray(8) { 9 }))
        sync.gossip.onPublicPacketSeen(packet(payload = byteArrayOf(9), timestampMs = now - MeshmoGroupPackets.MAX_AGE_MS - 1))

        // An iPhone's message round: announces, messages, group messages.
        val asked = served(sync, byteArrayOf(0x03, 0x04))
        assertEquals(setOf(group.type, public.type), asked.map { it.type }.toSet())
        assertEquals(2, asked.size)
        val servedGroup = asked.first { it.type == MeshmoGroupEnvelope.PACKET_TYPE }
        assertArrayEquals(group.payload, servedGroup.payload)
        assertEquals(0u.toUByte(), servedGroup.ttl)

        // An older client, or an iPhone round for other types: no group message.
        assertEquals(listOf(public.type), served(sync, null).map { it.type })
        assertEquals(listOf(public.type), served(sync, byteArrayOf(0x20)).map { it.type })
    }

    @Test
    fun `a group message leaves the sync store when it ages out, when its sender goes and on clear`() {
        val sync = sync()
        sync.gossip.onPublicPacketSeen(packet(payload = byteArrayOf(1)))
        assertEquals(1, served(sync, byteArrayOf(0x00, 0x04)).size)
        now += MeshmoGroupPackets.MAX_AGE_MS + 1
        assertTrue(served(sync, byteArrayOf(0x00, 0x04)).isEmpty())

        sync.gossip.onPublicPacketSeen(packet(payload = byteArrayOf(2)))
        assertEquals(1, served(sync, byteArrayOf(0x00, 0x04)).size)
        sync.gossip.removeAnnouncementForPeer("0102030405060708")
        assertTrue(served(sync, byteArrayOf(0x00, 0x04)).isEmpty())

        sync.gossip.onPublicPacketSeen(packet(payload = byteArrayOf(3)))
        sync.gossip.clear()
        assertTrue(served(sync, byteArrayOf(0x00, 0x04)).isEmpty())
    }
}

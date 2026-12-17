package com.bitchat.android.brand

import com.bitchat.android.protocol.BitchatPacket

/**
 * Group message broadcasts kept for gossip sync backfill, after the groupMessages store of
 * bitchat iOS v1.8.0 GossipSyncManager.swift: opaque ciphertext to non-members, carried and
 * served like any other broadcast so that members get what they missed from any relay.
 * Owned by one GossipSyncManager, which keeps its own packet id as the key.
 */
class MeshmoGroupPackets(private val nowMs: () -> Long = System::currentTimeMillis) {
    companion object {
        const val CAPACITY = 200
        const val BYTE_BUDGET = 4 * 1024 * 1024

        /** Same window as whole public messages on iOS. */
        const val MAX_AGE_MS = 900_000L

        /** A packet dated further ahead than the ingress skew is never stored or served. */
        const val MAX_FUTURE_SKEW_MS = 120_000L

        /** Bit of the group message type in the REQUEST_SYNC types bitfield (TLV 0x04). */
        private const val GROUP_BIT = 10

        /**
         * REQUEST_SYNC TLV 0x04 naming announces (bit 0), messages (bit 1) and group messages
         * (bit 10), little-endian: what an iPhone asks for in its message round. Without it an
         * iPhone answers with announces and messages only. Older clients ignore the TLV.
         */
        val REQUEST_TYPES_TLV: ByteArray = byteArrayOf(0x04, 0x00, 0x02, 0x03, 0x04)

        /** A 0x25 packet for everyone (no recipient, or eight 0xFF) with a payload. */
        fun isGroupBroadcast(packet: BitchatPacket): Boolean {
            if (packet.type != MeshmoGroupEnvelope.PACKET_TYPE || packet.payload.isEmpty()) return false
            val recipient = packet.recipientID ?: return true
            return recipient.size == 8 && recipient.all { it == 0xFF.toByte() }
        }

        /** Whether a request's types bitfield (1 to 8 bytes, little-endian) names group messages. */
        fun asksForGroups(types: ByteArray?): Boolean {
            if (types == null || types.size !in 1..8) return false
            val index = GROUP_BIT / 8
            return index < types.size && (types[index].toInt() shr (GROUP_BIT % 8)) and 1 == 1
        }
    }

    private val packets = LinkedHashMap<String, BitchatPacket>()
    private var payloadBytes = 0L

    fun isFresh(packet: BitchatPacket): Boolean {
        val now = nowMs()
        val timestamp = packet.timestamp.toLong()
        // A timestamp past the signed range is in the far future.
        if (timestamp < 0 || timestamp - now > MAX_FUTURE_SKEW_MS) return false
        return timestamp >= now - MAX_AGE_MS
    }

    /**
     * Keeps a fresh group broadcast under [id], evicting oldest first until the count and the
     * byte budget both hold. True when the packet is one this store takes, kept or not.
     */
    @Synchronized
    fun offer(id: String, packet: BitchatPacket): Boolean {
        if (packet.type != MeshmoGroupEnvelope.PACKET_TYPE) return false
        if (!isGroupBroadcast(packet) || !isFresh(packet) || packet.payload.size > BYTE_BUDGET) return true
        packets.put(id, packet)?.let { payloadBytes -= it.payload.size }
        payloadBytes += packet.payload.size
        val oldest = packets.entries.iterator()
        while ((packets.size > CAPACITY || payloadBytes > BYTE_BUDGET) && oldest.hasNext()) {
            payloadBytes -= oldest.next().value.payload.size
            oldest.remove()
        }
        return true
    }

    /** The fresh packets with their ids, oldest first; the stale ones are dropped. */
    @Synchronized
    fun fresh(): List<Pair<String, BitchatPacket>> {
        remove { !isFresh(it) }
        return packets.map { it.key to it.value }
    }

    /** Drops the packets of a sender (16 hex digits) whose announce is gone. True if any went. */
    @Synchronized
    fun removeSender(senderHex: String): Boolean =
        remove { MeshmoGroupBytes.hex(it.senderID).equals(senderHex, ignoreCase = true) }

    @Synchronized
    fun clear() {
        packets.clear()
        payloadBytes = 0
    }

    private fun remove(shouldRemove: (BitchatPacket) -> Boolean): Boolean {
        var removed = false
        val entries = packets.entries.iterator()
        while (entries.hasNext()) {
            val packet = entries.next().value
            if (shouldRemove(packet)) {
                payloadBytes -= packet.payload.size
                entries.remove()
                removed = true
            }
        }
        return removed
    }
}

package com.bitchat.android.brand

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** What Meshmo knows about the way one private message travelled. */
data class MeshmoRouteRecord(
    /** The BitChat router handed it to the Bluetooth mesh. */
    val bluetooth: Boolean = false,
    val antenna: Antenna = Antenna.NONE,
) {
    enum class Antenna {
        NONE,
        /** Handed to LXMF, no answer yet. */
        PENDING,
        /** LXMF delivered it before any other route did, or it arrived by LXMF. */
        DELIVERED,
        /** LXMF failed, or confirmed after another route had already delivered. */
        NOT_USED,
    }
}

/** The line under one of my messages. */
enum class MeshmoRouteLabel { DELIVERED_BLUETOOTH, DELIVERED_ANTENNA, ANTENNA_PENDING }

/** Route display rules. Pure, so they can be unit tested. */
object MeshmoRouteRules {
    /** [delivered]: the recipient acknowledged the message (delivered or read). */
    fun label(delivered: Boolean, record: MeshmoRouteRecord?): MeshmoRouteLabel? = when {
        record == null -> null
        delivered && record.antenna == MeshmoRouteRecord.Antenna.DELIVERED -> MeshmoRouteLabel.DELIVERED_ANTENNA
        delivered && record.bluetooth -> MeshmoRouteLabel.DELIVERED_BLUETOOTH
        !delivered && record.antenna == MeshmoRouteRecord.Antenna.PENDING -> MeshmoRouteLabel.ANTENNA_PENDING
        else -> null
    }

    /**
     * Whether the latest completed exchange of a conversation used the antenna. Each item
     * is one message, newest first: true for the antenna, false for another route, null
     * while unknown (not delivered yet, system line).
     */
    fun lastDeliveryByAntenna(newestFirst: Sequence<Boolean?>): Boolean =
        newestFirst.firstOrNull { it != null } == true

    /** One message of [lastDeliveryByAntenna]. */
    fun usedAntenna(mine: Boolean, delivered: Boolean, record: MeshmoRouteRecord?): Boolean? = when {
        !mine -> record?.antenna == MeshmoRouteRecord.Antenna.DELIVERED
        !delivered -> null
        else -> label(true, record) == MeshmoRouteLabel.DELIVERED_ANTENNA
    }

    /** Stored form of a record worth keeping across restarts, or null. */
    fun encode(record: MeshmoRouteRecord): String? = when {
        record.antenna == MeshmoRouteRecord.Antenna.DELIVERED -> "a"
        record.bluetooth -> "b"
        else -> null
    }

    fun decode(code: String): MeshmoRouteRecord? = when (code.substringBefore(':')) {
        "a" -> MeshmoRouteRecord(antenna = MeshmoRouteRecord.Antenna.DELIVERED)
        "b" -> MeshmoRouteRecord(bluetooth = true)
        else -> null
    }
}

/**
 * Bounded route memory: the newest [capacity] message ids. Not thread safe; [MeshmoRoutes]
 * serialises access.
 */
class MeshmoRouteLog(private val capacity: Int = 400) {
    private val records = LinkedHashMap<String, MeshmoRouteRecord>()

    fun snapshot(): Map<String, MeshmoRouteRecord> = LinkedHashMap(records)

    /** Applies [change] to the record of [id]; returns the ids dropped to stay within capacity. */
    fun update(id: String, change: (MeshmoRouteRecord) -> MeshmoRouteRecord): List<String> {
        val next = change(records[id] ?: MeshmoRouteRecord())
        // Re-insert so the map stays ordered by last change.
        records.remove(id)
        records[id] = next
        val dropped = ArrayList<String>()
        val oldest = records.keys.iterator()
        while (records.size > capacity && oldest.hasNext()) {
            dropped += oldest.next()
            oldest.remove()
        }
        return dropped
    }

    fun routed(id: String, bluetooth: Boolean) = update(id) { it.copy(bluetooth = it.bluetooth || bluetooth) }

    fun antennaQueued(id: String) = update(id) {
        if (it.antenna == MeshmoRouteRecord.Antenna.DELIVERED) it else it.copy(antenna = MeshmoRouteRecord.Antenna.PENDING)
    }

    fun antennaResult(id: String, delivered: Boolean, alreadyDelivered: Boolean) = update(id) {
        val used = delivered && !alreadyDelivered
        it.copy(antenna = if (used) MeshmoRouteRecord.Antenna.DELIVERED else MeshmoRouteRecord.Antenna.NOT_USED)
    }

    fun receivedByAntenna(id: String) = update(id) { it.copy(antenna = MeshmoRouteRecord.Antenna.DELIVERED) }

    /** Loads stored records, oldest first; returns the stored ids that no longer fit or parse. */
    fun restore(stored: Map<String, String>): List<String> {
        val dropped = ArrayList<String>()
        // Stored values carry their write time, so the oldest are the first to go.
        stored.entries
            .sortedBy { it.value.substringAfter(':', "0").toLongOrNull() ?: 0L }
            .forEach { (id, code) ->
                val record = MeshmoRouteRules.decode(code)
                if (record == null) dropped += id
                else if (id !in records) dropped += update(id) { record }
            }
        return dropped
    }

    fun clear() = records.clear()
}

/**
 * Delivery route per private message id, for the line under my messages and the header.
 * Kept in memory and, for delivered routes only, in Meshmo's own encrypted preferences
 * ([MeshmoLxmfStore]): BitChat's message storage is not touched.
 */
object MeshmoRoutes {
    /** Name of MessageRouter's route for a message handed to the Bluetooth mesh. */
    const val MESH_ROUTE = "MESH"
    private val log = MeshmoRouteLog()
    private val io = Executors.newSingleThreadExecutor { Thread(it, "MeshmoRoutes").apply { isDaemon = true } }
    @Volatile private var store: MeshmoLxmfStore? = null
    private val _records = MutableStateFlow<Map<String, MeshmoRouteRecord>>(emptyMap())
    val records: StateFlow<Map<String, MeshmoRouteRecord>> = _records

    /** Loads the stored routes once; later changes are written through [store]. */
    fun attach(open: () -> MeshmoLxmfStore) = io.execute {
        if (store != null) return@execute
        val opened = runCatching(open).getOrNull() ?: return@execute
        val stored = runCatching { opened.routes() }.getOrDefault(emptyMap())
        val dropped = synchronized(log) {
            store = opened
            log.restore(stored).also { _records.value = log.snapshot() }
        }
        runCatching { opened.updateRoutes(emptyMap(), dropped) }
    }

    private fun change(id: String, action: MeshmoRouteLog.(String) -> List<String>) = synchronized(log) {
        val before = log.snapshot()[id]?.let(MeshmoRouteRules::encode)
        val dropped = log.action(id)
        val snapshot = log.snapshot()
        _records.value = snapshot
        val code = snapshot[id]?.let(MeshmoRouteRules::encode)
        val target = store ?: return@synchronized
        val added = if (code == null || code == before) emptyMap() else mapOf(id to "$code:${System.currentTimeMillis()}")
        if (added.isEmpty() && dropped.isEmpty()) return@synchronized
        // Queued under the lock, so forget() can wait for every write that precedes it.
        io.execute { runCatching { target.updateRoutes(added, dropped) } }
    }

    /** Called by ChatViewModel with the name of MessageRouter's route for a private message. */
    fun routed(messageId: String, route: String) {
        if (route == MESH_ROUTE) change(messageId) { routed(it, bluetooth = true) }
    }

    fun antennaQueued(messageId: String) = change(messageId) { antennaQueued(it) }

    fun antennaResult(messageId: String, delivered: Boolean, alreadyDelivered: Boolean) =
        change(messageId) { antennaResult(it, delivered, alreadyDelivered) }

    fun receivedByAntenna(messageId: String) = change(messageId) { receivedByAntenna(it) }

    /**
     * Panic wipe: forgets the routes in memory and stops writing. The stored ones go when the
     * caller clears [MeshmoLxmfStore], after the writes already queued here have landed.
     */
    fun forget() {
        synchronized(log) {
            store = null
            log.clear()
            _records.value = emptyMap()
        }
        runCatching { io.submit {}.get(5, TimeUnit.SECONDS) }
    }
}

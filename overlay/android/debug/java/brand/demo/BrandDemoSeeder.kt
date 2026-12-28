package com.bitchat.android.brand.demo

import com.bitchat.android.brand.BrandDemo
import com.bitchat.android.brand.MeshmoLxmf
import com.bitchat.android.brand.MeshmoRequest
import com.bitchat.android.brand.MeshmoRequests
import com.bitchat.android.brand.MeshmoRoutes
import com.bitchat.android.model.BitchatMessage
import com.bitchat.android.model.DeliveryStatus
import com.bitchat.android.services.AppStateStore
import com.bitchat.android.services.PrivateMessageArrivalOrder
import com.bitchat.android.ui.ChatViewModel
import java.util.Calendar
import java.util.Date
import kotlinx.coroutines.runBlocking

/**
 * Puts [BrandDemoScript] into the in-memory state the screens read: AppStateStore timelines,
 * delivery routes and the antenna status. Conversation persistence is detached first, so
 * nothing of the demo reaches the app's message database; route records are not stored
 * either, since the demo never attaches the route store.
 */
object BrandDemoSeeder {
    @Volatile private var seeded = false

    fun seed(viewModel: ChatViewModel, script: BrandDemoScript.Script) {
        check(BrandDemo.active) { "Demo state outside the demo process" }
        if (seeded) return
        seeded = true
        val me = viewModel.nickname.value
        // The app and the view model both load the phone's saved conversations while they start.
        // Once that is done, detach the database, then empty the memory: the real conversations
        // stay on disk and off the screenshots, and nothing of the demo is saved.
        runBlocking { AppStateStore.awaitConversationPersistence() }
        AppStateStore.setConversationRepositoryForTest(null)
        AppStateStore.clear()
        AppStateStore.setNickname(me)

        MeshmoLxmf.showDemoAntenna(
            MeshmoLxmf.Antenna(BrandDemoScript.ANTENNA_BLUETOOTH_ADDRESS, script.antennaName),
            MeshmoLxmf.RadioStats(batteryPercent = script.antennaBattery, airtimePercent = script.antennaAirtimePercent),
            BrandDemoScript.MY_LXMF_ADDRESS,
        )
        AppStateStore.setPeers(script.people.filter { it.inRange }.map { it.peerID })

        val byName = script.people.associateBy { it.name }
        // Conversation lists order by arrival, so messages are added in time order.
        data class Event(val minute: Int, val add: () -> Unit)
        val events = ArrayList<Event>()

        script.conversations.forEach { conversation ->
            val person = conversation.with
            conversation.lines.forEachIndexed { index, line ->
                val id = "demo-dm-${person.peerID}-$index"
                events += Event(line.minute) {
                    val message = if (line.from == null) BitchatMessage(
                        id = id,
                        sender = me,
                        content = line.text,
                        timestamp = at(line.minute),
                        isPrivate = true,
                        recipientNickname = person.name,
                        senderPeerID = BrandDemoScript.MY_PEER_ID,
                        deliveryStatus = DeliveryStatus.Delivered(person.name, at(line.minute)),
                    ) else BitchatMessage(
                        id = id,
                        sender = person.name,
                        content = line.text,
                        timestamp = at(line.minute),
                        isPrivate = true,
                        senderPeerID = person.peerID,
                    )
                    // The list shows when a message arrived; make that the script's time, not now.
                    PrivateMessageArrivalOrder.record(id, message.timestamp.time)
                    AppStateStore.addPrivateMessage(person.peerID, message, forceRead = true)
                    when {
                        conversation.route == BrandDemoScript.Route.ANTENNA && line.from != null ->
                            MeshmoRoutes.receivedByAntenna(id)
                        line.from != null -> Unit
                        conversation.route == BrandDemoScript.Route.ANTENNA ->
                            MeshmoRoutes.antennaResult(id, delivered = true, alreadyDelivered = false)
                        else -> MeshmoRoutes.routed(id, MeshmoRoutes.MESH_ROUTE)
                    }
                }
            }
        }
        script.aroundMe.forEachIndexed { index, line ->
            val author = byName.getValue(line.from!!)
            events += Event(line.minute) {
                AppStateStore.addPublicMessage(
                    BitchatMessage(
                        id = "demo-room-$index",
                        sender = author.name,
                        content = line.text,
                        timestamp = at(line.minute),
                        senderPeerID = author.peerID,
                    )
                )
            }
        }
        script.fartherAway.forEachIndexed { index, line ->
            val author = line.from!!
            events += Event(line.minute) {
                MeshmoLxmf.onRoomMessage?.invoke(
                    MeshmoLxmf.RoomMessage(
                        id = "demo-far-$index",
                        publicKey = hex(author, 64),
                        address = hex(author, 16),
                        nickname = author,
                        text = line.text,
                        timeMs = at(line.minute).time,
                    )
                )
            }
        }
        events.sortedBy { it.minute }.forEach { it.add() }
    }

    /** Two people outside the contacts who wrote by antenna, one of them heard in the room. */
    fun seedRequests(requests: List<BrandDemoScript.Request>) = MeshmoRequests.showDemo(
        requests.map { request ->
            MeshmoRequest(
                address = request.address ?: hex(request.name!!, 16),
                publicKey = hex(request.name ?: request.address!!, 64),
                name = request.name,
                messages = listOf(MeshmoRequest.Message("demo-request-${request.minute}", request.text, at(request.minute).time)),
            )
        }
    )

    private fun at(minute: Int): Date = Calendar.getInstance().apply {
        set(Calendar.HOUR_OF_DAY, minute / 60)
        set(Calendar.MINUTE, minute % 60)
        set(Calendar.SECOND, 0)
        set(Calendar.MILLISECOND, 0)
    }.time

    /** A stable fake key of [bytes] bytes for a room author, as lowercase hex. */
    private fun hex(seed: String, bytes: Int): String {
        val digest = java.security.MessageDigest.getInstance("SHA-512").digest(seed.toByteArray())
        return digest.take(bytes).joinToString("") { "%02x".format(it) }
    }
}

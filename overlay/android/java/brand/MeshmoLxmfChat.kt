package com.bitchat.android.brand

import android.app.Application
import androidx.lifecycle.viewModelScope
import com.bitchat.android.model.BitchatMessage
import com.bitchat.android.model.DeliveryStatus
import com.bitchat.android.services.AppStateStore
import com.bitchat.android.ui.ChatState
import com.bitchat.android.ui.ChatViewModel
import com.bitchat.android.ui.MessageManager
import com.bitchat.android.ui.PrivateChatManager
import com.bitchat.android.ui.PrivateMessageOrigin
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.Date

/** Connects [MeshmoLxmf] to the conversations of the current [ChatViewModel]. */
object MeshmoLxmfChat {
    /** Outlives every view model, so a message taken from the antenna is always stored. */
    private val storing = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    /** The view model whose conversations receive the antenna's messages. Main thread. */
    private var owner: ChatViewModel? = null

    fun attach(
        vm: ChatViewModel,
        messageManager: MessageManager,
        privateChatManager: PrivateChatManager,
        state: ChatState,
        nickname: (String) -> String?
    ) {
        owner = vm
        // Debug demo: only the antenna room timeline, fed in memory. No transport, no store.
        if (BrandDemo.active) {
            MeshmoRoomChat.attach(vm, messageManager, state)
            return
        }
        val scope = vm.viewModelScope
        val app = vm.getApplication<Application>()
        MeshmoRoutes.attach { MeshmoLxmf.store(app) }
        MeshmoLxmf.onDelivery = { contact, id, delivered ->
            reportDelivery(contact, id, delivered, { nickname(contact) }) { status ->
                if (scope.isActive) scope.launch { messageManager.updateMessageDeliveryStatus(id, status) }
                else AppStateStore.updatePrivateMessageStatus(id, status)
            }
        }
        MeshmoLxmf.setReceiver(receiver(scope, storing) { incoming ->
            val message = BitchatMessage(
                id = incoming.id,
                sender = nickname(incoming.contact) ?: "LXMF",
                senderPeerID = incoming.contact,
                content = incoming.text,
                timestamp = Date(incoming.timeMs),
                isRelay = false,
                isPrivate = true
            )
            val first = privateChatManager.handleIncomingPrivateMessageDurably(
                message,
                state.getSelectedPrivateChatPeerValue() == incoming.contact,
                PrivateMessageOrigin.LXMF
            )
            // False when the same message had already arrived over Bluetooth.
            if (first) MeshmoRoutes.receivedByAntenna(incoming.id)
        })
        MeshmoRoomChat.attach(vm, messageManager, state)
        MeshmoLxmf.loadAntenna(app)
        MeshmoLxmf.startIfConfigured(app)
        MeshmoLxmfExchange.start()
        // Antenna sharing (MeshmoRelay.kt) rides the same Noise sessions.
        MeshmoRelay.isBlocked = { peerID -> runCatching { privateChatManager.isPeerBlocked(peerID) }.getOrDefault(false) }
        MeshmoRelay.start(app)
    }

    /**
     * Called when [vm] is cleared, so that nothing here keeps it alive. Messages that arrive
     * before the next view model are kept by [MeshmoLxmf]; deliveries still reach the store.
     */
    fun detach(vm: ChatViewModel) {
        if (owner !== vm) return
        owner = null
        MeshmoRelay.isBlocked = MeshmoRelay.savedBlockList(vm.getApplication<Application>())
        MeshmoRoomChat.detach(vm)
        if (BrandDemo.active) return
        MeshmoLxmf.setReceiver(null)
        MeshmoLxmf.onDelivery = { contact, id, delivered ->
            reportDelivery(contact, id, delivered, { null }) { AppStateStore.updatePrivateMessageStatus(id, it) }
        }
    }

    /**
     * The sink given to [MeshmoLxmf.setReceiver]. A message is taken only while [owner] is
     * alive, and [store] then runs in [storing]: it reaches its end even when [owner] is
     * cleared right after the message was taken.
     */
    internal fun receiver(
        owner: CoroutineScope,
        storing: CoroutineScope,
        store: suspend (MeshmoLxmf.Incoming) -> Unit,
    ): (MeshmoLxmf.Incoming) -> Boolean = { incoming ->
        if (owner.isActive) {
            storing.launch { store(incoming) }
            true
        } else {
            false
        }
    }

    private fun reportDelivery(
        contact: String,
        id: String,
        delivered: Boolean,
        name: () -> String?,
        update: (DeliveryStatus) -> Unit,
    ) {
        // The antenna is the route only when no other transport was acknowledged first.
        MeshmoRoutes.antennaResult(id, delivered, alreadyDelivered = delivered && isAcknowledged(id))
        val status = when {
            delivered -> DeliveryStatus.Delivered(name() ?: contact, Date())
            // A linked BitChat contact may still receive the copy sent over the mesh.
            MeshmoLxmfLinkRules.isLxmfOnlyContact(contact) -> DeliveryStatus.Failed("LXMF delivery failed")
            else -> null
        }
        if (status != null) update(status)
    }

    /** True when the recipient already acknowledged the message [id] by another route. */
    private fun isAcknowledged(id: String): Boolean =
        AppStateStore.privateMessages.value.values.any { messages ->
            messages.any {
                it.id == id && (it.deliveryStatus is DeliveryStatus.Delivered || it.deliveryStatus is DeliveryStatus.Read)
            }
        }
}

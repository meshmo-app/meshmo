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
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.Date

/** Connects [MeshmoLxmf] to the conversations of the current [ChatViewModel]. */
object MeshmoLxmfChat {
    fun attach(
        vm: ChatViewModel,
        messageManager: MessageManager,
        privateChatManager: PrivateChatManager,
        state: ChatState,
        nickname: (String) -> String?
    ) {
        // Debug demo: only the antenna room timeline, fed in memory. No transport, no store.
        if (BrandDemo.active) {
            MeshmoRoomChat.attach(vm, messageManager, state)
            return
        }
        val scope = vm.viewModelScope
        val app = vm.getApplication<Application>()
        MeshmoRoutes.attach { MeshmoLxmf.store(app) }
        MeshmoLxmf.onDelivery = { contact, id, delivered ->
            // The antenna is the route only when no other transport was acknowledged first.
            MeshmoRoutes.antennaResult(id, delivered, alreadyDelivered = delivered && isAcknowledged(id))
            val status = when {
                delivered -> DeliveryStatus.Delivered(nickname(contact) ?: contact, Date())
                // A linked BitChat contact may still receive the copy sent over the mesh.
                MeshmoLxmfLinkRules.isLxmfOnlyContact(contact) -> DeliveryStatus.Failed("LXMF delivery failed")
                else -> null
            }
            if (status != null) {
                if (scope.isActive) scope.launch { messageManager.updateMessageDeliveryStatus(id, status) }
                else AppStateStore.updatePrivateMessageStatus(id, status)
            }
        }
        MeshmoLxmf.setReceiver { incoming ->
            if (!scope.isActive) return@setReceiver false
            scope.launch {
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
            }
            true
        }
        MeshmoRoomChat.attach(vm, messageManager, state)
        MeshmoLxmf.loadAntenna(app)
        MeshmoLxmf.startIfConfigured(app)
        MeshmoLxmfExchange.start()
    }

    /** True when the recipient already acknowledged the message [id] by another route. */
    private fun isAcknowledged(id: String): Boolean =
        AppStateStore.privateMessages.value.values.any { messages ->
            messages.any {
                it.id == id && (it.deliveryStatus is DeliveryStatus.Delivered || it.deliveryStatus is DeliveryStatus.Read)
            }
        }
}

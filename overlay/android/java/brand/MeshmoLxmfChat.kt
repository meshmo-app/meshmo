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
        val scope = vm.viewModelScope
        MeshmoLxmf.onDelivery = { contact, id, delivered ->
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
                privateChatManager.handleIncomingPrivateMessageDurably(
                    message,
                    state.getSelectedPrivateChatPeerValue() == incoming.contact,
                    PrivateMessageOrigin.LXMF
                )
            }
            true
        }
        MeshmoLxmf.startIfConfigured(vm.getApplication<Application>())
        MeshmoLxmfExchange.start()
    }
}

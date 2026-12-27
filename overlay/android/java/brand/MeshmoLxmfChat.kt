package com.bitchat.android.brand

import android.app.Application
import android.content.Context
import androidx.lifecycle.viewModelScope
import com.bitchat.android.model.BitchatMessage
import com.bitchat.android.model.DeliveryStatus
import com.bitchat.android.services.AppStateStore
import com.bitchat.android.services.ContactIdentityResolver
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

/**
 * Connects [MeshmoLxmf] to the conversations of the current [ChatViewModel], or straight to
 * bitchat's message storage while the app runs without a screen.
 */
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
        MeshmoLxmf.onDelivery = { contact, id, delivered ->
            reportDelivery(contact, id, delivered, { nickname(contact) }) { status ->
                if (scope.isActive) scope.launch { messageManager.updateMessageDeliveryStatus(id, status) }
                else AppStateStore.updatePrivateMessageStatus(id, status)
            }
        }
        MeshmoLxmf.setReceiver(receiver(scope, storing) { incoming ->
            val message = messageOf(incoming, nickname(incoming.contact) ?: BrandAliases.nameOf(incoming.contact))
            val first = privateChatManager.handleIncomingPrivateMessageDurably(
                message,
                state.getSelectedPrivateChatPeerValue() == incoming.contact,
                PrivateMessageOrigin.LXMF
            )
            // False when the same message had already arrived over Bluetooth.
            if (first) {
                MeshmoRoutes.receivedByAntenna(incoming.id)
                BrandNotifications.antennaMessage(app, incoming.contact, message)
            }
        })
        MeshmoRoomChat.attach(vm, messageManager, state)
        // Emits again once the saved conversations are read, with the names they were kept under.
        scope.launch { AppStateStore.privateConversationDisplayNames.collect { BrandContactNames.repairSaved() } }
        MeshmoRelay.isBlocked = { peerID -> runCatching { privateChatManager.isPeerBlocked(peerID) }.getOrDefault(false) }
        startTransports(app)
    }

    /**
     * The antenna without a screen, after a restart of the phone or of the process: private
     * messages are received and the antenna is lent as when the app was left. Called by the
     * foreground service each time it makes sure the mesh runs. Main thread.
     */
    fun startInBackground(context: Context) {
        if (BrandDemo.active || owner != null) return
        val app = context.applicationContext
        connectToStorage(app)
        startTransports(app)
    }

    private fun startTransports(app: Context) {
        MeshmoRoutes.attach { MeshmoLxmf.store(app) }
        MeshmoRequests.attach { MeshmoLxmf.store(app) }
        // Antenna conversations take their name from it, notifications included.
        BrandAliases.load(app)
        MeshmoLxmf.loadAntenna(app)
        MeshmoLxmf.startIfConfigured(app)
        MeshmoLxmfExchange.start()
        // Antenna sharing (MeshmoRelay.kt) rides the same Noise sessions.
        MeshmoRelay.start(app)
    }

    /**
     * Called when [vm] is cleared, so that nothing here keeps it alive. Messages and
     * deliveries then go straight to the store.
     */
    fun detach(vm: ChatViewModel) {
        if (owner !== vm) return
        owner = null
        MeshmoRelay.cancelRetry()
        MeshmoRelay.isBlocked = MeshmoRelay.savedBlockList(vm.getApplication<Application>())
        MeshmoRoomChat.detach(vm)
        if (BrandDemo.active) return
        connectToStorage(vm.getApplication<Application>())
    }

    private fun connectToStorage(app: Context) {
        MeshmoLxmf.onDelivery = { contact, id, delivered ->
            reportDelivery(contact, id, delivered, { null }) { AppStateStore.updatePrivateMessageStatus(id, it) }
        }
        MeshmoLxmf.setReceiver(receiver(storing, storing) { incoming ->
            val blocked = ContactIdentityResolver.fingerprintFromContactConversationId(incoming.contact)
                ?.let { MeshmoRelay.isSavedAsBlocked(app, it) } == true
            if (blocked) return@receiver
            val message = messageOf(incoming, runCatching { MeshmoLxmf.conversationName(incoming.contact) }.getOrNull())
            if (storeWithoutScreen(incoming.contact, message)) {
                MeshmoRoutes.receivedByAntenna(incoming.id)
                BrandNotifications.antennaMessage(app, incoming.contact, message)
            }
        })
    }

    /** False when the message was already there. As Bluetooth messages do, it waits for the disk. */
    internal suspend fun storeWithoutScreen(contact: String, message: BitchatMessage): Boolean =
        AppStateStore.addPrivateMessageDurably(contact, message)

    internal fun messageOf(incoming: MeshmoLxmf.Incoming, sender: String?) = BitchatMessage(
        id = incoming.id,
        sender = sender ?: "LXMF",
        senderPeerID = incoming.contact,
        content = incoming.text,
        timestamp = Date(incoming.timeMs),
        isRelay = false,
        isPrivate = true
    )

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

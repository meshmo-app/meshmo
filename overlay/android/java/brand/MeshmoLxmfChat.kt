package com.bitchat.android.brand

import android.app.Application
import android.content.Context
import android.os.SystemClock
import android.util.Log
import androidx.annotation.VisibleForTesting
import androidx.lifecycle.viewModelScope
import com.bitchat.android.model.BitchatMessage
import com.bitchat.android.model.BitchatMessageType
import com.bitchat.android.model.DeliveryStatus
import com.bitchat.android.service.MeshServiceHolder
import com.bitchat.android.services.AppStateStore
import com.bitchat.android.services.ContactIdentityResolver
import com.bitchat.android.ui.ChatState
import com.bitchat.android.ui.ChatViewModel
import com.bitchat.android.ui.MessageManager
import com.bitchat.android.ui.PrivateChatManager
import com.bitchat.android.ui.PrivateMessageOrigin
import com.bitchat.android.util.AppConstants
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Date

/** Which of my messages go out again by antenna. Pure, so they can be unit tested. */
object MeshmoResendRules {
    /** As long as bitchat's own router keeps trying. */
    const val MAX_AGE_MS = AppConstants.Router.OUTBOX_MESSAGE_TTL_MS
    /** A few messages at a time: each one takes seconds of radio time. */
    const val MAX_AT_ONCE = 10
    /** Shortest time between 2 tries of one message to someone just heard. */
    const val HEARD_GAP_MS = 60_000L
    /** The same when the antenna comes back, which says nothing about the recipient. */
    const val ONLINE_GAP_MS = 5 * 60_000L

    /** My text messages of one conversation that nobody confirmed, in the conversation's order. */
    fun unconfirmed(messages: List<BitchatMessage>, myPeerID: String, nowMs: Long): List<BitchatMessage> =
        messages.filter {
            it.isPrivate && it.type == BitchatMessageType.Message && it.senderPeerID == myPeerID &&
                it.deliveryStatus !is DeliveryStatus.Delivered && it.deliveryStatus !is DeliveryStatus.Read &&
                nowMs - it.timestamp.time < MAX_AGE_MS
        }
}

/**
 * Connects [MeshmoLxmf] to the conversations of the current [ChatViewModel], or straight to
 * bitchat's message storage while the app runs without a screen.
 */
object MeshmoLxmfChat {
    private const val TAG = "MeshmoLxmfChat"

    /** Outlives every view model, so a message taken from the antenna is always stored. */
    private val storing = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    /** The view model whose conversations receive the antenna's messages. Main thread. */
    private var owner: ChatViewModel? = null

    /** When each message last went out again (SystemClock.elapsedRealtime). Main thread. */
    private val resent = object : LinkedHashMap<String, Long>() {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Long>) = size > 1000
    }

    fun attach(
        vm: ChatViewModel,
        messageManager: MessageManager,
        privateChatManager: PrivateChatManager,
        state: ChatState,
        nickname: (String) -> String?
    ) {
        owner = vm
        BrandSends.attach(vm, messageManager)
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
        MeshmoLxmf.onStored = { AppStateStore.updatePrivateMessageStatus(it, DeliveryStatus.Sent) }
        MeshmoLxmf.onReachable = { contact -> sendAgain(app, MeshmoResendRules.HEARD_GAP_MS) { setOf(contact) } }
        MeshmoLxmf.onOnline = { sendAgain(app, MeshmoResendRules.ONLINE_GAP_MS) { MeshmoLxmf.links(app).all().keys } }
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
            if (isBlocked(app, incoming.contact)) return@receiver
            val message = messageOf(incoming, runCatching { MeshmoLxmf.conversationName(incoming.contact) }.getOrNull())
            if (storeWithoutScreen(incoming.contact, message)) {
                MeshmoRoutes.receivedByAntenna(incoming.id)
                BrandNotifications.antennaMessage(app, incoming.contact, message)
            }
        })
    }

    /**
     * Sends by antenna what the recipients have not confirmed. BitChat's router repeats a
     * message over Bluetooth and the Internet only. A recipient who already has the message
     * keeps one copy: the ID stays the same. [contacts] may read encrypted preferences.
     */
    private fun sendAgain(app: Context, gapMs: Long, contacts: () -> Set<String>) = storing.launch {
        try {
            val myPeerID = MeshServiceHolder.unifiedMeshService?.myPeerID ?: return@launch
            val reachable = withContext(Dispatchers.IO) { contacts().filterNot { isBlocked(app, it) } }
            sendAgain(reachable, myPeerID, gapMs) { contact, message ->
                MeshmoLxmf.dispatch(app, contact, message.content, message.id)
            }
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            Log.w(TAG, "Messages not sent again", e)
        }
    }

    @VisibleForTesting
    internal suspend fun sendAgain(
        contacts: List<String>,
        myPeerID: String,
        gapMs: Long,
        send: (String, BitchatMessage) -> Unit,
    ) {
        var left = MeshmoResendRules.MAX_AT_ONCE
        for (contact in contacts) {
            if (left == 0) return
            val known = AppStateStore.privateMessages.value[contact] ?: continue
            // Only the last message of a closed conversation is in memory.
            if (known.size == 1) AppStateStore.loadPrivateConversationHistory(contact)
            val now = SystemClock.elapsedRealtime()
            val messages = AppStateStore.privateMessages.value[contact].orEmpty()
            MeshmoResendRules.unconfirmed(messages, myPeerID, System.currentTimeMillis())
                .filter { !MeshmoLxmf.isPending(it.id) && resent[it.id].let { last -> last == null || now - last >= gapMs } }
                .take(left)
                .forEach {
                    left -= 1
                    resent[it.id] = now
                    // Shown as failed after the last try: it is on its way again.
                    if (it.deliveryStatus is DeliveryStatus.Failed) {
                        AppStateStore.updatePrivateMessageStatus(it.id, DeliveryStatus.Sending)
                    }
                    send(contact, it)
                }
        }
    }

    private fun isBlocked(app: Context, contact: String): Boolean =
        ContactIdentityResolver.fingerprintFromContactConversationId(contact)
            ?.let { MeshmoRelay.isSavedAsBlocked(app, it) } == true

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

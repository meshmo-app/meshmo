package com.bitchat.android.brand

import android.app.Application
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.lifecycle.viewModelScope
import com.bitchat.android.R
import com.bitchat.android.model.BitchatMessage
import com.bitchat.android.model.BitchatMessageType
import com.bitchat.android.model.DeliveryStatus
import com.bitchat.android.services.ContactDirectory
import com.bitchat.android.services.MessageRouter
import com.bitchat.android.ui.ChatViewModel
import com.bitchat.android.ui.MessageManager
import com.bitchat.android.ui.isFromSelf
import java.io.File
import java.util.Date
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Where the open conversation or room sends. Null where nothing can be sent, as to a blocked person. */
val LocalBrandOutgoing = compositionLocalOf<BrandOutgoing?> { null }

/**
 * What leaves one conversation ([peerID]) or public room beside the composer: the words that
 * follow a photo, and the messages that did not leave the first time. Main thread.
 */
data class BrandOutgoing(
    private val viewModel: ChatViewModel,
    val peerID: String?,
    private val channel: String?,
    /** The person or the room, as its header names it. */
    val name: String,
) {
    /** Sends [text] as a message of its own, once the photo at [path] has its bubble. */
    fun sendTextAfter(path: String, text: String) {
        val words = BrandOutgoingRules.plain(text.trim())
        if (words.isEmpty()) return
        viewModel.viewModelScope.launch {
            val shown = BrandSends.awaitBubble(viewModel, path) != null
            // In private the words go even if the photo could not: its own bubble says so.
            if (peerID != null) sendPrivately(peerID, words) else if (shown) sendInRoom(words)
        }
    }

    /** Sends a failed [message] again. Its new bubble takes the place of the failed one. */
    fun resend(message: BitchatMessage) {
        if (!canResend(message) || !BrandSends.start(message.id)) return
        val path = message.content.trim()
        when (BrandOutgoingRules.kind(message)) {
            BrandOutgoingKind.TEXT ->
                viewModel.sendPrivateChatSheetMessage(peerID ?: return, BrandOutgoingRules.plain(message.content)) { accepted ->
                    BrandSends.finish(message.id, replaced = accepted)
                }
            BrandOutgoingKind.IMAGE -> resendMedia(message, path) { viewModel.sendImageNote(peerID, channel, path) }
            BrandOutgoingKind.VOICE -> resendMedia(message, path) { viewModel.sendVoiceNote(peerID, channel, path) }
            BrandOutgoingKind.FILE -> resendMedia(message, path) { viewModel.sendFileNote(peerID, channel, path) }
        }
    }

    fun canResend(message: BitchatMessage): Boolean =
        message.deliveryStatus is DeliveryStatus.Failed && (peerID != null || message.type != BitchatMessageType.Message)

    private fun resendMedia(message: BitchatMessage, path: String, send: () -> Unit) {
        val before = BrandSends.bubbles(viewModel, path).mapTo(HashSet()) { it.id }
        send()
        viewModel.viewModelScope.launch {
            val again = BrandSends.awaitBubble(viewModel, path, before) { BrandSends.isResending(message.id) }
            BrandSends.finish(message.id, replaced = again != null)
        }
    }

    private suspend fun sendPrivately(peerID: String, words: String) {
        val conversation = ContactDirectory.canonicalConversationId(peerID)
        val open = viewModel.privateChatSheetPeer.value?.let(ContactDirectory::canonicalConversationId)
        if (open == conversation) {
            viewModel.sendPrivateChatSheetMessage(peerID, words)
            return
        }
        // Left while the photo was on its way: bitchat's own call would open the conversation again.
        val app = viewModel.getApplication<Application>()
        val mesh = viewModel.meshServiceFacade
        viewModel.privateChatManager.sendPrivateMessageDurably(
            words, conversation, mesh.getPeerNicknames()[peerID], viewModel.nickname.value, mesh.myPeerID,
        ) { content, to, nickname, id ->
            if (!MeshmoLxmf.dispatch(app, to, content, id)) {
                val route = MessageRouter.getInstance(app, mesh).sendPrivate(content, to, nickname, id)
                MeshmoRoutes.routed(id, route.name)
                if (route == MessageRouter.RouteResult.NOSTR) BrandSends.sent(id)
            }
        }
    }

    /** To the room the photo went to, whichever one is open by now. */
    private fun sendInRoom(words: String) {
        val mesh = viewModel.meshServiceFacade
        val mentions = BrandSends.post(viewModel, words, channel) ?: return
        mesh.sendMessage(words, mentions, channel)
    }
}

internal enum class BrandOutgoingKind { TEXT, IMAGE, VOICE, FILE }

/** Pure, so they can be unit tested. */
internal object BrandOutgoingRules {
    /** [text] as typed. bitchat runs what starts with "/" as a command: a space keeps it a message. */
    fun plain(text: String): String = if (text.startsWith("/")) " $text" else text

    /** The call that sends a message of this kind: bitchat names the first two JPEG and AAC whatever they are. */
    fun kind(message: BitchatMessage): BrandOutgoingKind {
        val extension = message.content.trim().substringAfterLast('.', "").lowercase()
        return when (message.type) {
            BitchatMessageType.Message -> BrandOutgoingKind.TEXT
            BitchatMessageType.Image -> if (extension == "jpg" || extension == "jpeg") BrandOutgoingKind.IMAGE else BrandOutgoingKind.FILE
            BitchatMessageType.Audio -> if (extension == "m4a") BrandOutgoingKind.VOICE else BrandOutgoingKind.FILE
            BitchatMessageType.File -> BrandOutgoingKind.FILE
        }
    }
}

/** The sends in progress of the current [ChatViewModel]. Main thread. */
object BrandSends {
    private const val STEP_MS = 100L
    /** Longer than the 15 s bitchat waits for the other phone before it gives up on a file. */
    private const val WAIT_MS = 20_000L

    private var messages: MessageManager? = null
    private var owner: ChatViewModel? = null

    /** Failed messages on their way again, until their new bubble replaces them. Not saved. */
    private val resending = mutableStateMapOf<String, Boolean>()

    fun attach(viewModel: ChatViewModel, messageManager: MessageManager) {
        owner = viewModel
        messages = messageManager
        resending.clear()
    }

    fun isResending(id: String): Boolean = resending.containsKey(id)

    internal fun start(id: String): Boolean = resending.put(id, true) == null

    internal fun finish(id: String, replaced: Boolean) {
        if (replaced) messages?.removeMessageById(id)
        resending.remove(id)
    }

    internal fun sent(id: String) {
        messages?.updateMessageDeliveryStatus(id, DeliveryStatus.Sent)
    }

    /**
     * A private file that bitchat refused before it had a bubble. It gets a failed one, which
     * says why and can be sent again, instead of a line in English about nothing visible. False
     * when no conversation is attached: upstream then writes its line.
     */
    fun failed(manager: MessageManager, conversationID: String, path: String, type: BitchatMessageType, reason: String): Boolean {
        val viewModel = owner?.takeIf { manager === messages } ?: return false
        val status = DeliveryStatus.Failed(reason)
        val known = bubbles(viewModel, path).filter { it.isPrivate && it.deliveryStatus is DeliveryStatus.Failed }
        if (known.isNotEmpty()) {
            known.forEach {
                manager.updateMessageDeliveryStatus(it.id, status)
                resending.remove(it.id)
            }
            return true
        }
        val message = BitchatMessage(
            sender = viewModel.nickname.value,
            content = path,
            type = type,
            timestamp = Date(),
            isRelay = false,
            isPrivate = true,
            senderPeerID = viewModel.meshServiceFacade.myPeerID,
            deliveryStatus = status,
        )
        viewModel.viewModelScope.launch { manager.addPrivateMessageDurably(conversationID, message, forceRead = true) }
        return true
    }

    /** Writes my [words] in a public room; the people they mention, or null when nothing is attached. */
    internal fun post(viewModel: ChatViewModel, words: String, channel: String?): List<String>? {
        val manager = messages?.takeIf { viewModel === owner } ?: return null
        val mesh = viewModel.meshServiceFacade
        val nickname = viewModel.nickname.value
        val mentions = manager.parseMentions(words, mesh.getPeerNicknames().values.toSet(), nickname)
        val message = BitchatMessage(
            sender = nickname,
            content = words,
            timestamp = Date(),
            isRelay = false,
            senderPeerID = mesh.myPeerID,
            mentions = mentions.ifEmpty { null },
            channel = channel,
        )
        if (channel != null) manager.addChannelMessage(channel, message) else manager.addMessage(message)
        return mentions
    }

    /** My messages that show the file at [path]. */
    internal fun bubbles(viewModel: ChatViewModel, path: String): List<BitchatMessage> =
        (viewModel.privateChats.value.values.asSequence().flatten() +
            viewModel.messages.value.asSequence() +
            viewModel.channelMessages.value.values.asSequence().flatten())
            .filter {
                it.type != BitchatMessageType.Message && it.content.trim() == path &&
                    it.isFromSelf(viewModel.nickname.value, viewModel.myPeerID)
            }
            .toList()

    /**
     * Waits for a bubble of [path] that is not in [before], as long as [going] holds. The
     * question asked before a send without end-to-end encryption can stay open: it does not count.
     */
    internal suspend fun awaitBubble(
        viewModel: ChatViewModel,
        path: String,
        before: Set<String> = emptySet(),
        going: () -> Boolean = { true },
    ): BitchatMessage? {
        var waited = 0L
        while (waited < WAIT_MS) {
            bubbles(viewModel, path).firstOrNull { it.id !in before }?.let { return it }
            if (!going()) return null
            delay(STEP_MS)
            if (viewModel.legacyPrivateMediaConsent.value == null) waited += STEP_MS
        }
        return null
    }

    /** Whether the file of a message is still there to be sent. */
    internal fun hasFile(message: BitchatMessage): Boolean =
        message.type == BitchatMessageType.Message || File(message.content.trim()).exists()
}

/** Why one of my messages did not leave, in plain words. */
enum class BrandSendFailure(val text: Int) {
    UNANSWERED(R.string.brand_failure_unanswered),
    OUTDATED(R.string.brand_failure_outdated),
    TOO_LARGE(R.string.brand_failure_too_large),
    FULL(R.string.brand_failure_full),
    DECLINED(R.string.brand_failure_declined),
    ENCRYPTION(R.string.brand_failure_encryption),
    UNPREPARED(R.string.brand_failure_unprepared),
    INTERRUPTED(R.string.brand_failure_interrupted),
    PLAIN(R.string.brand_delivery_failed);

    companion object {
        /** Written by Meshmo when the person refuses to send a file without end-to-end encryption. */
        const val DECLINED_REASON = "declined without end-to-end encryption"

        /** bitchat only keeps an English sentence, so its words are what tells the reason. */
        fun of(type: BitchatMessageType, reason: String): BrandSendFailure {
            if (type == BitchatMessageType.Message) return PLAIN
            val words = reason.lowercase()
            return when {
                words == DECLINED_REASON -> DECLINED
                "no active mesh route" in words || "timed out" in words || "no local transport" in words ||
                    "transport is unavailable" in words -> UNANSWERED
                "still pending" in words -> FULL
                "exceeds the private-media" in words -> TOO_LARGE
                "previously pinned" in words -> OUTDATED
                "could not encrypt" in words -> ENCRYPTION
                "failed to encode" in words || "could not sign" in words || "valid ed25519" in words -> UNPREPARED
                else -> INTERRUPTED
            }
        }
    }
}

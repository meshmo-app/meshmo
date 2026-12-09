package com.bitchat.android.brand

import android.content.Context
import android.os.SystemClock
import androidx.lifecycle.viewModelScope
import com.bitchat.android.model.BitchatMessage
import com.bitchat.android.ui.ChatState
import com.bitchat.android.ui.ChatViewModel
import com.bitchat.android.ui.MessageManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Date
import java.util.UUID

/**
 * Rules of the public antenna room "Plus loin" (docs/PUBLIC-ROOM-ANTENNA.md). Pure, so they
 * can be unit tested. The wire format itself lives in meshmo_room.py.
 */
object MeshmoRoomRules {
    /**
     * Internal id of the room's timeline in the named-channel storage. It is never joined and
     * never goes on the air: names typed by a person start with "#", area rooms with "geo:".
     */
    const val CHANNEL = "meshmo.room.v1"
    const val MAX_TEXT_BYTES = 240
    const val MAX_NICKNAME_BYTES = 24
    const val SEND_SPACING_MS = 5_000L
    private const val ID_PREFIX = "antenna-room:"
    private const val SHORT_ADDRESS = 4
    private val publicKey = Regex("[0-9a-f]{128}")

    enum class Gate { READY, OFFLINE, PREPARING, EMPTY, TOO_LONG, COMMAND, WAIT }

    fun isRoom(channel: String?): Boolean = channel == CHANNEL

    /** A Reticulum public key as it crosses from Python: 128 lowercase hex digits. */
    fun isPublicKey(value: String): Boolean = publicKey.matches(value)

    fun textBytes(text: String): Int = text.toByteArray(Charsets.UTF_8).size

    /** [nickname] cut to 24 UTF-8 bytes without splitting a character. */
    fun truncateNickname(nickname: String): String {
        var bytes = 0
        var end = 0
        while (end < nickname.length) {
            val codePoint = nickname.codePointAt(end)
            val size = String(Character.toChars(codePoint)).toByteArray(Charsets.UTF_8).size
            if (bytes + size > MAX_NICKNAME_BYTES) break
            bytes += size
            end += Character.charCount(codePoint)
        }
        return nickname.substring(0, end)
    }

    /**
     * Whether [text] may leave now. [sinceLastSendMs] is the time since the last message
     * posted in the room, or null when there was none.
     */
    fun gate(text: String, online: Boolean, addressReady: Boolean, sinceLastSendMs: Long? = null): Gate = when {
        !online -> Gate.OFFLINE
        !addressReady -> Gate.PREPARING
        text.isBlank() -> Gate.EMPTY
        // Over the limit the message is refused, never cut.
        textBytes(text) > MAX_TEXT_BYTES -> Gate.TOO_LONG
        // A command would otherwise be read by everyone in range.
        text.startsWith("/") -> Gate.COMMAND
        sinceLastSendMs != null && sinceLastSendMs < SEND_SPACING_MS -> Gate.WAIT
        else -> Gate.READY
    }

    /** True for the states the composer shows before any attempt to send. */
    fun blocksComposer(gate: Gate): Boolean = gate == Gate.OFFLINE || gate == Gate.PREPARING || gate == Gate.TOO_LONG

    /**
     * Name shown for a received message. Nicknames are not unique: one that upstream would
     * take for this phone's own ("name" or "name#…") becomes "name (start of the address)",
     * and an empty one is replaced by the start of the address.
     */
    fun displayName(nickname: String, address: String, ownNickname: String?): String {
        val clean = nickname.filter { !it.isISOControl() }.trim()
        val short = address.take(SHORT_ADDRESS)
        return when {
            clean.isEmpty() -> short
            !ownNickname.isNullOrEmpty() && (clean == ownNickname || clean.startsWith("$ownNickname#")) -> "$ownNickname ($short)"
            else -> clean
        }
    }

    /**
     * Id of a room message in the app's timeline. The prefix keeps it apart from Bluetooth
     * message ids; [generation] changes when the timeline is rebuilt after a block.
     */
    fun localId(messageId: String, generation: Int): String = "$ID_PREFIX${messageId.uppercase()}:$generation"

    fun relabel(localId: String, generation: Int): String = localId.substringBeforeLast(':') + ":$generation"

    /** [messages] without those of the author at [address], relabelled for [generation]. */
    fun withoutAuthor(messages: List<BitchatMessage>, address: String, generation: Int): List<BitchatMessage> =
        messages.filter { it.senderPeerID != MeshmoLxmfLinkRules.LXMF_CONTACT_PREFIX + address }
            .map { it.copy(id = relabel(it.id, generation)) }

    fun hexBytes(text: String): ByteArray =
        ByteArray(text.length / 2) { text.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
}

/**
 * Connects the public antenna room to the current [ChatViewModel].
 *
 * The timeline reuses upstream's named-channel storage under [MeshmoRoomRules.CHANNEL], held
 * in memory only. The channel is selected but never joined, so upstream neither saves it nor
 * lists it, and [intercept] takes every send before upstream can put it on the Bluetooth mesh.
 * Everything here runs on the main thread, except where noted.
 */
object MeshmoRoomChat {
    private const val MAX_AUTHORS = 500

    enum class Notice { COMMAND, WAIT, FAILED }

    private class Attached(val vm: ChatViewModel, val messageManager: MessageManager, val state: ChatState)

    @Volatile private var attached: Attached? = null
    /** Public key (hex) of the authors heard, by LXMF address. */
    private val authors = LinkedHashMap<String, String>()
    private var generation = 0
    @Volatile private var lastSendAt: Long? = null
    @Volatile private var sending = false
    private val _notice = MutableStateFlow<Notice?>(null)
    /** Why the last attempt to send was refused, until [clearNotice]. */
    val notice: StateFlow<Notice?> = _notice

    /** Panic wipe: forgets the authors heard and the send spacing. */
    fun forget() {
        synchronized(authors) { authors.clear() }
        lastSendAt = null
    }

    fun attach(vm: ChatViewModel, messageManager: MessageManager, state: ChatState) {
        val current = Attached(vm, messageManager, state)
        attached = current
        sending = false
        val scope = vm.viewModelScope
        MeshmoLxmf.onRoomMessage = { incoming ->
            // No history: a message heard while no screen exists is not kept.
            if (scope.isActive) scope.launch { if (attached === current) receive(current, incoming) }
        }
    }

    private fun receive(target: Attached, incoming: MeshmoLxmf.RoomMessage) {
        val text = incoming.text.trim()
        if (text.isEmpty()) return
        synchronized(authors) {
            authors.remove(incoming.address)
            authors[incoming.address] = incoming.publicKey
            while (authors.size > MAX_AUTHORS) authors.remove(authors.keys.first())
        }
        target.messageManager.addChannelMessage(
            MeshmoRoomRules.CHANNEL,
            BitchatMessage(
                id = MeshmoRoomRules.localId(incoming.id, generation),
                sender = MeshmoRoomRules.displayName(incoming.nickname, incoming.address, target.state.getNicknameValue()),
                content = text,
                timestamp = Date(incoming.timeMs),
                isRelay = false,
                senderPeerID = MeshmoLxmfLinkRules.LXMF_CONTACT_PREFIX + incoming.address,
                channel = MeshmoRoomRules.CHANNEL,
            )
        )
    }

    /** Shows the room in the public room screen. */
    fun open() {
        val target = attached ?: return
        target.state.setCurrentChannel(MeshmoRoomRules.CHANNEL)
        target.messageManager.clearChannelUnreadCount(MeshmoRoomRules.CHANNEL)
    }

    /** Leaves the room, back to the Bluetooth or area room selected before. */
    fun close() {
        val state = attached?.state ?: return
        if (MeshmoRoomRules.isRoom(state.getCurrentChannelValue())) state.setCurrentChannel(null)
    }

    fun clearNotice() {
        _notice.value = null
    }

    /**
     * Takes a message typed while the room is on screen. Returns false when the message is
     * not for the room; otherwise the message is posted by antenna, or refused, and upstream
     * must not send it. [onAccepted] tells the composer whether to clear the field.
     */
    fun intercept(content: String, onAccepted: (Boolean) -> Unit): Boolean {
        val target = attached ?: return false
        val state = target.state
        if (!MeshmoRoomRules.isRoom(state.getCurrentChannelValue())) return false
        // A private conversation opened over the room keeps upstream's private route.
        if (state.getSelectedPrivateChatPeerValue() != null || state.getPrivateChatSheetPeerValue() != null) return false

        val text = content.trim()
        val since = lastSendAt?.let { SystemClock.elapsedRealtime() - it }
        val gate = MeshmoRoomRules.gate(text, MeshmoLxmf.roomOnline.value, MeshmoLxmf.stampReady.value, since)
        if (gate != MeshmoRoomRules.Gate.READY || sending) {
            _notice.value = when (gate) {
                MeshmoRoomRules.Gate.COMMAND -> Notice.COMMAND
                MeshmoRoomRules.Gate.WAIT -> Notice.WAIT
                else -> _notice.value
            }
            onAccepted(false)
            return true
        }
        val nickname = state.getNicknameValue()
        val id = UUID.randomUUID().toString().uppercase()
        val scope = target.vm.viewModelScope
        sending = true
        _notice.value = null
        MeshmoLxmf.postRoom(text, MeshmoRoomRules.truncateNickname(nickname), id) { result ->
            sending = false
            scope.launch {
                if (result == MeshmoLxmf.RoomPost.SENT || result == MeshmoLxmf.RoomPost.TOO_SOON) {
                    lastSendAt = SystemClock.elapsedRealtime()
                }
                if (result == MeshmoLxmf.RoomPost.SENT) {
                    target.messageManager.addChannelMessage(
                        MeshmoRoomRules.CHANNEL,
                        BitchatMessage(
                            id = MeshmoRoomRules.localId(id, generation),
                            sender = nickname.ifEmpty { target.vm.myPeerID },
                            content = text,
                            timestamp = Date(),
                            isRelay = false,
                            senderPeerID = target.vm.myPeerID,
                            channel = MeshmoRoomRules.CHANNEL,
                        )
                    )
                } else {
                    _notice.value = if (result == MeshmoLxmf.RoomPost.TOO_SOON) Notice.WAIT else Notice.FAILED
                }
                onAccepted(result == MeshmoLxmf.RoomPost.SENT)
            }
        }
        return true
    }

    /** True for a room message written by someone else whose key is still known. */
    fun hasAuthor(message: BitchatMessage): Boolean = authorAddress(message) != null

    private fun authorAddress(message: BitchatMessage): MeshmoLxmfAddress? {
        if (!MeshmoRoomRules.isRoom(message.channel)) return null
        val address = message.senderPeerID?.removePrefix(MeshmoLxmfLinkRules.LXMF_CONTACT_PREFIX) ?: return null
        val key = synchronized(authors) { authors[address] } ?: return null
        return MeshmoLxmfAddress(MeshmoRoomRules.hexBytes(address), MeshmoRoomRules.hexBytes(key))
    }

    /**
     * The private conversation with the author of [message], linked from the public key the
     * message carried, as a scanned QR code would. Null when it cannot be opened.
     */
    suspend fun privateConversation(context: Context, message: BitchatMessage): String? {
        val address = authorAddress(message) ?: return null
        return withContext(Dispatchers.IO) { runCatching { MeshmoLxmf.acceptScanned(context, address) }.getOrNull() }
    }

    /**
     * Blocks the author of [message]: their messages leave the timeline and later ones are
     * dropped on arrival. Returns false when the block could not be stored.
     */
    suspend fun block(context: Context, message: BitchatMessage): Boolean {
        val target = attached ?: return false
        val address = authorAddress(message) ?: return false
        val stored = withContext(Dispatchers.IO) {
            runCatching { MeshmoLxmf.blockRoomAuthor(context, MeshmoLxmfAddressCodec.hex(address.publicKey), message.sender) }
                .getOrDefault(false)
        }
        if (!stored) return false
        // Upstream remembers the ids it has shown, so the messages kept get a new local id.
        generation += 1
        val kept = MeshmoRoomRules.withoutAuthor(
            target.state.getChannelMessagesValue()[MeshmoRoomRules.CHANNEL].orEmpty(), address.hex, generation
        )
        val viewing = MeshmoRoomRules.isRoom(target.state.getCurrentChannelValue())
        target.messageManager.clearChannelMessages(MeshmoRoomRules.CHANNEL)
        kept.forEach { target.messageManager.addChannelMessage(MeshmoRoomRules.CHANNEL, it) }
        if (viewing) target.messageManager.clearChannelUnreadCount(MeshmoRoomRules.CHANNEL)
        synchronized(authors) { authors.remove(address.hex) }
        return true
    }
}

package com.bitchat.android.brand

import android.content.Context
import android.util.Log
import com.bitchat.android.R
import com.bitchat.android.model.BitchatMessage
import com.bitchat.android.services.AppStateStore
import com.bitchat.android.ui.ChatViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.util.Date

/** What someone I do not know sent me by antenna, until I accept, delete or block. */
data class MeshmoRequest(
    /** Their LXMF address, 32 hex digits. */
    val address: String,
    /** Their Reticulum public key, 128 hex digits, which [address] derives from. */
    val publicKey: String,
    /** The name they had in "Plus loin", null when they were not heard there. */
    val name: String?,
    /** Oldest first. */
    val messages: List<Message>,
    /** False until the list of requests was opened since their last message. */
    val seen: Boolean = false,
) {
    data class Message(val id: String, val text: String, val timeMs: Long)

    val latestMs: Long get() = messages.maxOfOrNull { it.timeMs } ?: 0L
}

/** Rules of the message requests. Pure, so they can be unit tested. */
object MeshmoRequestRules {
    /** Strangers kept at once: past this, the oldest leaves, those never heard in the room first. */
    const val MAX_REQUESTS = 20
    /** Messages kept for each, the latest ones. */
    const val MAX_MESSAGES = 10
    const val MAX_TEXT_BYTES = 2000

    /** [requests] with [message] added, latest first. A copy already received changes nothing. */
    fun add(
        requests: List<MeshmoRequest>,
        address: String,
        publicKey: String,
        name: String?,
        message: MeshmoRequest.Message,
    ): List<MeshmoRequest> {
        if (message.text.isBlank()) return requests
        val known = requests.firstOrNull { it.address == address }
        if (known?.messages?.any { it.id == message.id } == true) return requests
        val messages = (known?.messages.orEmpty() + message.copy(text = cut(message.text)))
            .sortedBy { it.timeMs }
            .takeLast(MAX_MESSAGES)
        val updated = MeshmoRequest(address, publicKey, name ?: known?.name, messages)
        return bounded(updated, requests.filter { it.address != address })
    }

    private fun bounded(kept: MeshmoRequest, others: List<MeshmoRequest>): List<MeshmoRequest> {
        val extra = (others.size + 1 - MAX_REQUESTS).coerceAtLeast(0)
        val leaving = others.sortedWith(compareBy({ it.name != null }, { it.latestMs })).take(extra).toSet()
        return sorted(others.filter { it !in leaving } + kept)
    }

    fun sorted(requests: List<MeshmoRequest>): List<MeshmoRequest> = requests.sortedByDescending { it.latestMs }

    /** [text] cut to [MAX_TEXT_BYTES] of UTF-8 without splitting a character. */
    private fun cut(text: String): String {
        if (text.toByteArray(Charsets.UTF_8).size <= MAX_TEXT_BYTES) return text
        var bytes = 0
        var end = 0
        while (end < text.length) {
            val codePoint = text.codePointAt(end)
            bytes += String(Character.toChars(codePoint)).toByteArray(Charsets.UTF_8).size
            if (bytes > MAX_TEXT_BYTES) break
            end += Character.charCount(codePoint)
        }
        return text.substring(0, end)
    }

    /** The name an accepted conversation starts with: theirs, or the start of their address. */
    fun conversationName(request: MeshmoRequest): String = request.name ?: BrandBlockedRules.shortKey(request.address)

    fun encode(request: MeshmoRequest): String = JSONObject()
        .put("key", request.publicKey)
        .put("name", request.name)
        .put("seen", request.seen)
        .put("messages", JSONArray(request.messages.map {
            JSONObject().put("id", it.id).put("text", it.text).put("time", it.timeMs)
        }))
        .toString()

    fun decode(address: String, value: String): MeshmoRequest? = runCatching {
        val json = JSONObject(value)
        val messages = json.getJSONArray("messages")
        MeshmoRequest(
            address = address,
            publicKey = json.getString("key"),
            name = if (json.isNull("name")) null else json.getString("name"),
            messages = (0 until messages.length()).map { index ->
                messages.getJSONObject(index).let { MeshmoRequest.Message(it.getString("id"), it.getString("text"), it.getLong("time")) }
            },
            seen = json.optBoolean("seen"),
        )
    }.getOrNull()?.takeIf { it.messages.isNotEmpty() && MeshmoLxmfLinkRules.isAddress(address) }
}

/**
 * Private messages by antenna from addresses linked to no conversation. They stay out of
 * bitchat's conversations, in the antenna's encrypted preferences, until I decide: accepting
 * links the address as a scanned code does, and their messages join a normal conversation.
 */
object MeshmoRequests {
    private const val TAG = "MeshmoRequests"

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Any()
    private var loaded = false
    private val _all = MutableStateFlow<List<MeshmoRequest>>(emptyList())
    /** Latest first. */
    val all: StateFlow<List<MeshmoRequest>> = _all

    /** Reads the requests kept from before, off the main thread. */
    fun attach(open: () -> MeshmoLxmfStore) {
        scope.launch { runCatching { load(open()) }.onFailure { Log.e(TAG, "Requests not read", it) } }
    }

    private fun load(store: MeshmoLxmfStore) = synchronized(lock) {
        if (loaded) return@synchronized
        _all.value = MeshmoRequestRules.sorted(store.requests().mapNotNull { (address, value) -> MeshmoRequestRules.decode(address, value) })
        loaded = true
    }

    private fun replace(store: MeshmoLxmfStore, next: List<MeshmoRequest>) {
        val before = _all.value
        if (next == before) return
        val kept = next.map { it.address }.toSet()
        store.updateRequests(
            changed = next.filter { it !in before }.associate { it.address to MeshmoRequestRules.encode(it) },
            removed = before.map { it.address }.filter { it !in kept },
        )
        _all.value = next
    }

    /** Keeps a message from [address]. True when this person had no request yet. Blocking. */
    internal fun received(store: MeshmoLxmfStore, address: String, publicKey: String, message: MeshmoRequest.Message): Boolean =
        synchronized(lock) {
            load(store)
            val before = _all.value
            replace(store, MeshmoRequestRules.add(before, address, publicKey, MeshmoRoomChat.nameOf(address), message))
            before.none { it.address == address } && _all.value.any { it.address == address }
        }

    /** Someone was heard in the room under [name]: their waiting request takes it. */
    internal fun heard(store: MeshmoLxmfStore?, address: String, name: String) {
        if (store == null || _all.value.none { it.address == address && it.name != name }) return
        scope.launch {
            synchronized(lock) {
                replace(store, _all.value.map { if (it.address == address) it.copy(name = name) else it })
            }
        }
    }

    /** Removes the request of [address] and gives it back, null when there is none. Blocking. */
    internal fun take(store: MeshmoLxmfStore, address: String): MeshmoRequest? = synchronized(lock) {
        load(store)
        val request = _all.value.firstOrNull { it.address == address } ?: return@synchronized null
        replace(store, _all.value - request)
        request
    }

    /** The list of requests is on screen. */
    fun markSeen(context: Context) {
        BrandNotifications.requestsRead(context)
        if (_all.value.all { it.seen }) return
        change(context) { requests -> requests.map { it.copy(seen = true) } }
    }

    private fun change(context: Context, action: (List<MeshmoRequest>) -> List<MeshmoRequest>) {
        // The debug demo has no store of its own.
        if (BrandDemo.active) {
            _all.value = action(_all.value)
            return
        }
        val app = context.applicationContext
        scope.launch {
            runCatching {
                val store = MeshmoLxmf.store(app)
                synchronized(lock) { replace(store, action(_all.value)) }
            }.onFailure { Log.e(TAG, "Requests not saved", it) }
        }
    }

    /**
     * Opens a conversation with [request]'s person: their address is linked, their messages
     * move there under the name they had, and the request goes. Gives the conversation to open,
     * or null when it could not be done; the request then stays.
     */
    suspend fun accept(context: Context, request: MeshmoRequest): String? = withContext(Dispatchers.IO) {
        val app = context.applicationContext
        val contact = if (BrandDemo.active) {
            MeshmoLxmfLinkRules.LXMF_CONTACT_PREFIX + request.address
        } else {
            val address = runCatching {
                MeshmoLxmfAddress(MeshmoLxmfAddressCodec.unhex(request.address), MeshmoLxmfAddressCodec.unhex(request.publicKey))
            }.getOrNull() ?: return@withContext null
            when (val scan = runCatching { MeshmoLxmf.acceptScanned(app, address, joinRequest = false) }.getOrNull()) {
                is MeshmoLxmf.Scan.Open -> scan.conversation
                // Linked to a Bluetooth contact meanwhile: their messages already went there.
                is MeshmoLxmf.Scan.LinkedTo -> return@withContext scan.contact
                else -> return@withContext null
            }
        }
        val name = MeshmoRequestRules.conversationName(request)
        BrandAliases.set(app, contact, name)
        // Read again: a message may have come while the request was on screen.
        val messages = (_all.value.firstOrNull { it.address == request.address } ?: request).messages
        if (messages.any { !store(contact, it, name) }) return@withContext null
        AppStateStore.addPrivateMessage(
            contact,
            BitchatMessage(
                sender = "system",
                content = BrandText.s(R.string.brand_request_accepted),
                timestamp = Date(),
                isRelay = false,
                isPrivate = true,
                recipientNickname = name,
            ),
            forceRead = true,
        )
        remove(app, request)
        contact
    }

    /** False when [message] is in no conversation: it could not be written. */
    private suspend fun store(contact: String, message: MeshmoRequest.Message, name: String): Boolean {
        val stored = MeshmoLxmfChat.messageOf(MeshmoLxmf.Incoming(contact, message.id, message.text, message.timeMs), name)
        val added = if (BrandDemo.active) AppStateStore.addPrivateMessage(contact, stored, forceRead = true)
            else AppStateStore.addPrivateMessageDurably(contact, stored, forceRead = true)
        if (added) MeshmoRoutes.receivedByAntenna(message.id)
        return added || AppStateStore.hasSeenMessage(message.id)
    }

    /** Forgets [request]. The person is not told and may write again. */
    suspend fun delete(context: Context, request: MeshmoRequest) = withContext(Dispatchers.IO) { remove(context, request) }

    private fun remove(context: Context, request: MeshmoRequest) {
        if (BrandDemo.active) _all.value = _all.value.filter { it.address != request.address }
        else runCatching { take(MeshmoLxmf.store(context), request.address) }.onFailure { Log.e(TAG, "Request not removed", it) }
        if (_all.value.isEmpty()) BrandNotifications.requestsRead(context)
    }

    /**
     * Blocks [request]'s person, in the room too, as from an antenna conversation. False when
     * the block could not be stored; the request then stays.
     */
    suspend fun block(context: Context, viewModel: ChatViewModel, request: MeshmoRequest): Boolean {
        if (!BrandDemo.active) {
            val blocked = withContext(Dispatchers.IO) {
                // Someone without a name is listed by address, which covers the room as well.
                runCatching {
                    BrandBlockedPeople.of(context, viewModel)
                        .blockAntenna(request.address, request.publicKey.takeIf { request.name != null }, request.name)
                }.getOrDefault(false)
            }
            if (!blocked) return false
            MeshmoRoomChat.removeAuthor(request.address)
        }
        delete(context, request)
        return true
    }

    /** Panic wipe: the stored requests go with the antenna's preferences. */
    fun forget() = synchronized(lock) {
        _all.value = emptyList()
        loaded = true
    }

    /** Debug demo only ([BrandDemo]): fictional requests, held in memory. */
    internal fun showDemo(requests: List<MeshmoRequest>) {
        if (BrandDemo.active) _all.value = MeshmoRequestRules.sorted(requests)
    }
}

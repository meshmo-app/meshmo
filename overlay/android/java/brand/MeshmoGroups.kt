package com.bitchat.android.brand

import android.content.Context
import android.util.Log
import android.widget.Toast
import com.bitchat.android.R
import com.bitchat.android.mesh.BluetoothMeshService
import com.bitchat.android.model.BitchatMessage
import com.bitchat.android.model.DeliveryStatus
import com.bitchat.android.noise.AuthenticatedNoiseSession
import com.bitchat.android.protocol.BitchatPacket
import com.bitchat.android.service.MeshServiceHolder
import com.bitchat.android.services.AppStateStore
import com.bitchat.android.services.NicknameProvider
import com.bitchat.android.ui.ChatViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import java.text.BreakIterator
import java.util.Date
import java.util.UUID

/** Outcome of a group action, for the screen that asked for it. */
enum class MeshmoGroupResult {
    OK,
    EMPTY_NAME,
    NAME_TOO_LONG,
    IDENTITY_UNAVAILABLE,
    CREATE_FAILED,
    UNKNOWN_GROUP,
    CREATOR_ONLY,
    PEER_NOT_CONNECTED,
    PEER_IDENTITY_UNKNOWN,
    ALREADY_MEMBER,
    GROUP_FULL,
    INVITE_FAILED,
    MEMBER_NOT_FOUND,
    CANNOT_REMOVE_CREATOR,
    ROTATE_FAILED,
    SEND_FAILED
}

/** One line of a group conversation, before it becomes a stored chat message. */
class MeshmoGroupChatLine(
    val id: String,
    val senderName: String,
    /** Mesh peer id of the sender: the first 16 hex digits of their fingerprint. */
    val senderPeerID: String,
    val content: String,
    val timestampMs: Long,
    /** True for our own message, shown as sent: group messages have no acknowledgments. */
    val own: Boolean
)

/**
 * Private groups, after bitchat iOS v1.8.0 ChatGroupCoordinator.swift: creator-managed invites
 * and key rotation over Noise, and sealing and opening of group message broadcasts. Delivery is
 * fire-and-flood like public chat, with gossip sync backfill as the only catch-up.
 *
 * Local departures are remembered and current members are refreshed on reconnect, as
 * BrandGroupSync.swift does on iPhone. iOS drives create, invite, remove and leave from "/group"
 * commands on the open chat and on nicknames; here they take the group and the peer directly,
 * for a screen to call.
 */
class MeshmoGroupCoordinator(
    private val link: Link,
    private val store: MeshmoGroupStore,
    private val nowMs: () -> Long = System::currentTimeMillis
) {
    /** A peer's Noise fingerprint with the signing key of their signature-verified announce. */
    class Identity(val fingerprint: String, signingKey: ByteArray) {
        private val keyBytes = signingKey.copyOf()
        val signingKey: ByteArray get() = keyBytes.copyOf()
    }

    /** What the coordinator needs from the app, narrowed for tests. */
    interface Link {
        fun nickname(): String
        fun myPeerID(): String

        /** Fingerprint of our own Noise static key. */
        fun myFingerprint(): String
        fun mySigningKey(): ByteArray?
        fun sign(data: ByteArray): ByteArray?

        fun isPeerConnected(peerID: String): Boolean
        fun peerNickname(peerID: String): String?
        fun verifiedIdentity(peerID: String): Identity?

        /** The connected mesh peer whose fingerprint this is, if any. */
        fun connectedPeerID(fingerprint: String): String?
        fun isFingerprintBlocked(fingerprint: String): Boolean

        /** The authenticated session for [peerID], if established. */
        fun session(peerID: String): AuthenticatedNoiseSession?
        fun requestSession(peerID: String)

        fun scheduleFlush()
        fun sendState(type: Byte, payload: ByteArray, peerID: String, session: AuthenticatedNoiseSession): Boolean
        fun broadcast(envelope: ByteArray)

        /** False when the line was already in the conversation. */
        fun append(group: MeshmoGroup, line: MeshmoGroupChatLine): Boolean
        fun removeConversation(group: MeshmoGroup)
        fun joined(group: MeshmoGroup, inviter: String) {}
        fun removedFrom(group: MeshmoGroup) {}
    }

    companion object {
        private const val PENDING_LIFETIME_MS = 30_000L
        private const val MAX_PENDING = 64
        /** Waits before the second and the third sending of a state in the same session. */
        private val RESEND_DELAYS_MS = listOf(30_000L, 60_000L)
        const val MAX_GROUP_NAME_LENGTH = 40
        const val MAX_MESSAGE_LENGTH = 60_000

        /** Characters as a person counts them, like Swift's String.count. */
        internal fun characters(text: String): Int {
            val boundaries = BreakIterator.getCharacterInstance()
            boundaries.setText(text)
            var count = 0
            while (boundaries.next() != BreakIterator.DONE) count += 1
            return count
        }
    }

    // MARK: - Creator actions

    @Synchronized
    fun create(rawName: String): Pair<MeshmoGroupResult, MeshmoGroup?> {
        val name = rawName.trim()
        if (name.isEmpty()) return MeshmoGroupResult.EMPTY_NAME to null
        if (characters(name) > MAX_GROUP_NAME_LENGTH) return MeshmoGroupResult.NAME_TOO_LONG to null
        val fingerprint = link.myFingerprint()
        val signingKey = link.mySigningKey()
        if (fingerprint.isEmpty() || signingKey?.size != 32) return MeshmoGroupResult.IDENTITY_UNAVAILABLE to null
        val group = store.createGroup(name, MeshmoGroupMember(fingerprint, signingKey, link.nickname()))
            ?: return MeshmoGroupResult.CREATE_FAILED to null
        return MeshmoGroupResult.OK to group
    }

    /**
     * Adds a connected peer. The key rotates (epoch + 1) on every roster change, not just on
     * removals, so that two states can never share an epoch.
     */
    @Synchronized
    fun invite(groupID: ByteArray, peerID: String): MeshmoGroupResult {
        val group = store.group(groupID) ?: return MeshmoGroupResult.UNKNOWN_GROUP
        if (group.creatorFingerprint != link.myFingerprint()) return MeshmoGroupResult.CREATOR_ONLY
        if (!link.isPeerConnected(peerID)) return MeshmoGroupResult.PEER_NOT_CONNECTED
        val identity = link.verifiedIdentity(peerID) ?: return MeshmoGroupResult.PEER_IDENTITY_UNKNOWN
        if (group.isMember(identity.fingerprint)) return MeshmoGroupResult.ALREADY_MEMBER
        if (group.members.size >= MeshmoGroup.MAX_MEMBERS) return MeshmoGroupResult.GROUP_FULL

        if (link.isFingerprintBlocked(identity.fingerprint)) return MeshmoGroupResult.PEER_IDENTITY_UNKNOWN
        val member = MeshmoGroupMember(identity.fingerprint, identity.signingKey, link.peerNickname(peerID).orEmpty())
        val (updated, payload) = store.rotateKey(groupID, group.members + member, ::signedState)
            ?: return MeshmoGroupResult.INVITE_FAILED

        offer(updated, MeshmoGroupState.NOISE_INVITE, payload, peerID, identity.fingerprint)
        distribute(payload, updated, excluding = identity.fingerprint)
        return MeshmoGroupResult.OK
    }

    /**
     * Removes a member: the key rotates (epoch + 1) and the new state goes to every remaining
     * member, so that the removed member's key stops decrypting future traffic.
     */
    @Synchronized
    fun remove(groupID: ByteArray, fingerprint: String): MeshmoGroupResult {
        val group = store.group(groupID) ?: return MeshmoGroupResult.UNKNOWN_GROUP
        if (group.creatorFingerprint != link.myFingerprint()) return MeshmoGroupResult.CREATOR_ONLY
        val member = group.members.firstOrNull { it.fingerprint == fingerprint } ?: return MeshmoGroupResult.MEMBER_NOT_FOUND
        if (member.fingerprint == group.creatorFingerprint) return MeshmoGroupResult.CANNOT_REMOVE_CREATOR

        val remaining = group.members.filter { it.fingerprint != member.fingerprint }
        val (rotated, payload) = store.rotateKey(groupID, remaining, ::signedState)
            ?: return MeshmoGroupResult.ROTATE_FAILED

        pending.remove(group.groupIDHex to fingerprint)
        offered[fingerprint]?.states?.remove(group.groupIDHex)
        offered.values.removeAll { it.states.isEmpty() }
        requestedAt.remove(fingerprint)
        distribute(payload, rotated, excluding = null)
        notifyRemoved(member, rotated)
        return MeshmoGroupResult.OK
    }

    /** Local only: nothing tells the other members. */
    @Synchronized
    fun leave(groupID: ByteArray): MeshmoGroupResult {
        val group = store.group(groupID) ?: return MeshmoGroupResult.UNKNOWN_GROUP
        link.removeConversation(group)
        store.leaveGroup(group.groupID)
        pending.keys.removeAll { it.first == group.groupIDHex }
        for (member in group.members) {
            offered[member.fingerprint]?.states?.remove(group.groupIDHex)
            requestedAt.remove(member.fingerprint)
        }
        offered.values.removeAll { it.states.isEmpty() }
        return MeshmoGroupResult.OK
    }

    // MARK: - Sending

    @Synchronized
    fun send(conversationID: String, content: String): MeshmoGroupResult {
        if (content.isEmpty() || content.length > MAX_MESSAGE_LENGTH) return MeshmoGroupResult.SEND_FAILED
        val group = store.group(conversationID) ?: return MeshmoGroupResult.UNKNOWN_GROUP
        val key = store.key(group.groupID) ?: return MeshmoGroupResult.UNKNOWN_GROUP
        val signingKey = link.mySigningKey() ?: return MeshmoGroupResult.IDENTITY_UNAVAILABLE

        val messageID = UUID.randomUUID().toString().uppercase()
        val timestampMs = nowMs()
        val payload = try {
            MeshmoGroupCrypto.sealMessage(
                content = content,
                messageID = messageID,
                senderNickname = link.nickname(),
                senderSigningKey = signingKey,
                timestampMs = timestampMs,
                groupID = group.groupID,
                epoch = group.epoch,
                key = key,
                sign = link::sign
            )
        } catch (_: MeshmoGroupCryptoError) {
            return MeshmoGroupResult.SEND_FAILED
        }
        link.append(group, MeshmoGroupChatLine(messageID, link.nickname(), link.myPeerID(), content, timestampMs, own = true))
        link.broadcast(payload)
        return MeshmoGroupResult.OK
    }

    // MARK: - Receiving

    /**
     * An incoming 0x25 broadcast. Dropped silently for unknown groups (non-members relay but
     * never read), wrong epochs, bad sender signatures, senders missing from the pinned roster,
     * our own echoes and blocked members.
     */
    @Synchronized
    fun receivedMessage(payload: ByteArray) {
        val envelope = MeshmoGroupEnvelope.decode(payload) ?: return
        val group = store.group(envelope.groupID) ?: return
        if (envelope.epoch != group.epoch) return
        val key = store.key(group.groupID) ?: return
        val plaintext = try {
            MeshmoGroupCrypto.openMessage(envelope, key)
        } catch (_: MeshmoGroupCryptoError) {
            return
        }
        // Key possession alone is not authorship: the sender must be in the creator-signed roster.
        val member = group.member(plaintext.senderSigningKey) ?: return
        if (link.mySigningKey()?.contentEquals(plaintext.senderSigningKey) == true) return
        if (link.isFingerprintBlocked(member.fingerprint)) return

        // The authenticated inner timestamp, clamped so that a future-dated message cannot pin
        // itself to the bottom of the conversation.
        val now = nowMs()
        val timestampMs = plaintext.timestampMs.takeIf { it in 0..now } ?: now
        val senderName = member.nickname.ifEmpty { plaintext.senderNickname }
        link.append(
            group,
            MeshmoGroupChatLine(plaintext.messageID, senderName, member.fingerprint.take(16), plaintext.content, timestampMs, own = false)
        )
    }

    /**
     * A creator-signed state, invite or key update alike, from the Noise session whose remote
     * static key has [senderFingerprint]. That peer must BE the creator the state names, the
     * signature must verify against the creator key pinned in the roster, and for a group
     * already held the creator must be the stored one and the epoch must not go backwards. A
     * roster without us is a removal. A group we left only comes back by an invite: [type]
     * tells it from the key updates that follow every change of the roster.
     */
    @Synchronized
    fun receivedState(senderFingerprint: String?, payload: ByteArray, type: Byte) {
        val state = MeshmoGroupState.decode(payload) ?: return
        if (senderFingerprint == null || senderFingerprint != state.creatorFingerprint) return
        if (link.isFingerprintBlocked(senderFingerprint) || !state.verifyCreatorSignature()) return

        val group = state.asGroup
        val existing = store.group(state.groupID)
        if (existing != null) {
            // The checks above only prove the sender is the creator the state names: anyone
            // passes them by naming themselves and self-signing.
            if (!existing.hasSameCreator(group)) return
            // That includes a stale removal, which must not undo a later re-invite.
            if (state.epoch < existing.epoch) return
        } else if (type != MeshmoGroupState.NOISE_INVITE && store.hasLeft(state.groupID)) {
            return
        }

        val myFingerprint = link.myFingerprint()
        // A detached mesh service cannot tell us whether this update removes us.
        if (myFingerprint.isEmpty()) return
        if (state.members.none { it.fingerprint == myFingerprint }) {
            if (existing != null) {
                link.removeConversation(existing)
                store.removeGroup(existing.groupID)
                link.removedFrom(existing)
            }
            return
        }

        if (!store.upsert(group, state.key)) return
        if (existing == null) link.joined(group, group.creator?.nickname.orEmpty())
    }

    // MARK: - Internals

    private fun signedState(group: MeshmoGroup, key: ByteArray): ByteArray? =
        MeshmoGroupState.makeSigned(group, key, link::sign)?.encode()

    private class Offer(val epoch: Long, val count: Int, val atMs: Long)

    // No acknowledgement exists, and a state can be lost while the session stays open. The same
    // state goes up to 3 times per session, at the member's announcements: no timer runs.
    private class Offers(val session: AuthenticatedNoiseSession) {
        val states = mutableMapOf<String, Offer>()
    }

    private val offered = mutableMapOf<String, Offers>()
    private val requestedAt = mutableMapOf<String, Long>()

    /** Either the verified announcement or the completed session can arrive first. */
    @Synchronized
    fun peerAvailable(peerID: String) {
        val groups = store.groups.value
        if (groups.isEmpty() || !link.isPeerConnected(peerID)) return
        val identity = link.verifiedIdentity(peerID) ?: return
        val fingerprint = identity.fingerprint
        val me = link.myFingerprint()
        if (me.isEmpty() || me == fingerprint || link.isFingerprintBlocked(fingerprint)) return
        val signingKey = link.mySigningKey() ?: return
        val shared = groups.filter { group ->
            group.creatorFingerprint == me && group.creator?.hasSigningKey(signingKey) == true &&
                group.members.any { it.fingerprint == fingerprint && it.hasSigningKey(identity.signingKey) }
        }
        if (shared.isEmpty()) return

        val session = link.session(peerID)
        if (session == null) {
            requestSession(peerID, fingerprint)
            return
        }
        requestedAt.remove(fingerprint)
        if (MeshmoGroupBytes.hex(MeshmoGroupBytes.sha256(session.remoteStaticKey)) != fingerprint) return
        val sent = offered[fingerprint]?.takeIf { it.session == session }
        for (group in shared) {
            if (!isDue(sent?.states?.get(group.groupIDHex), group.epoch)) continue
            // The original invitation takes precedence even if this callback wins the race with the poll.
            val queued = pending[group.groupIDHex to fingerprint]
            if (queued != null && queued.epoch == group.epoch && queued.expiresAt >= nowMs()) continue
            val key = store.key(group.groupID) ?: continue
            val payload = signedState(group, key) ?: continue
            offer(group, MeshmoGroupState.NOISE_KEY_UPDATE, payload, peerID, fingerprint, session)
        }
    }

    private fun isDue(last: Offer?, epoch: Long): Boolean {
        if (last == null || last.epoch != epoch) return true
        val wait = RESEND_DELAYS_MS.getOrNull(last.count - 1) ?: return false
        // A clock set back must not hold the state until it catches up.
        return nowMs() - last.atMs !in 0L until wait
    }

    private fun requestSession(peerID: String, fingerprint: String) {
        val now = nowMs()
        val previous = requestedAt[fingerprint]
        if (previous != null && now - previous in 0L until PENDING_LIFETIME_MS) return
        requestedAt[fingerprint] = now
        link.requestSession(peerID)
    }

    private class Pending(
        val groupID: ByteArray, val epoch: Long, val type: Byte, val payload: ByteArray,
        val peerID: String, val fingerprint: String, val expiresAt: Long, val removal: Boolean
    )

    // The poll and both reconnect callbacks share the coordinator lock and the same record of handoffs.
    private val pending = linkedMapOf<Pair<String, String>, Pending>()

    private fun offer(group: MeshmoGroup, type: Byte, payload: ByteArray, peerID: String,
                      fingerprint: String, requiredSession: AuthenticatedNoiseSession? = null) {
        val id = group.groupIDHex to fingerprint
        val job = Pending(
            group.groupID, group.epoch, type, payload, peerID, fingerprint,
            nowMs() + PENDING_LIFETIME_MS, removal = !group.isMember(fingerprint)
        )
        if (trySend(job, requiredSession)) {
            pending.remove(id)
            return
        }
        // Only a roster change may queue a payload. Reconnect offers are bound to this session.
        if (requiredSession != null) return
        val start = pending.isEmpty()
        if (pending.size >= MAX_PENDING && id !in pending) pending.remove(pending.keys.first())
        pending[id] = job
        if (start) link.scheduleFlush()
        requestSession(peerID, fingerprint)
    }

    /** True on handoff or permanent discard, false while a session is unavailable. */
    private fun trySend(job: Pending, requiredSession: AuthenticatedNoiseSession? = null): Boolean {
        val group = store.group(job.groupID) ?: return true
        val fingerprint = job.fingerprint
        if (link.isFingerprintBlocked(fingerprint)) return true
        // A zero-key removal stays relevant through later changes unless the peer was invited back.
        if (job.removal) {
            if (group.isMember(fingerprint)) return true
        } else if (group.epoch != job.epoch || !group.isMember(fingerprint)) return true
        val session = link.session(job.peerID) ?: return false
        if (requiredSession != null && requiredSession != session) return false
        if (MeshmoGroupBytes.hex(MeshmoGroupBytes.sha256(session.remoteStaticKey)) != fingerprint) return true
        if (!link.sendState(job.type, job.payload, job.peerID, session)) return false
        requestedAt.remove(fingerprint)
        if (!job.removal) {
            val sent = offered[fingerprint]?.takeIf { it.session == session }
                ?: Offers(session).also { offered[fingerprint] = it }
            val earlier = sent.states[group.groupIDHex]?.takeIf { it.epoch == group.epoch }?.count ?: 0
            sent.states[group.groupIDHex] = Offer(group.epoch, earlier + 1, nowMs())
        }
        return true
    }

    @Synchronized
    internal fun flushPending(): Boolean {
        val now = nowMs()
        pending.values.removeAll { it.expiresAt < now || trySend(it) }
        return pending.isNotEmpty()
    }

    @Synchronized
    internal fun wipe(): Boolean {
        pending.clear()
        offered.clear()
        requestedAt.clear()
        return store.wipe()
    }

    /** Immediate distribution to connected roster members. Others catch up on reconnect. */
    private fun distribute(payload: ByteArray, group: MeshmoGroup, excluding: String?) {
        val myFingerprint = link.myFingerprint()
        for (member in group.members) {
            if (member.fingerprint == myFingerprint || member.fingerprint == excluding) continue
            val id = group.groupIDHex to member.fingerprint
            if (link.isFingerprintBlocked(member.fingerprint)) {
                pending.remove(id)
                continue
            }
            // Refresh a still-pending explicit invitation without extending its lifetime. Only
            // an invitation can restore a group that the recipient had previously left.
            val queued = pending[id]
            if (queued != null && queued.type == MeshmoGroupState.NOISE_INVITE && queued.expiresAt >= nowMs()) {
                pending[id] = Pending(group.groupID, group.epoch, queued.type, payload, queued.peerID,
                    member.fingerprint, queued.expiresAt, removal = false)
                continue
            }
            val peerID = link.connectedPeerID(member.fingerprint) ?: continue
            offer(group, MeshmoGroupState.NOISE_KEY_UPDATE, payload, peerID, member.fingerprint)
        }
    }

    /**
     * Tells a just-removed member they are out: a creator-signed state whose roster excludes
     * them. It carries an all-zero key, never the rotated one.
     */
    private fun notifyRemoved(removed: MeshmoGroupMember, rotated: MeshmoGroup) {
        val peerID = link.connectedPeerID(removed.fingerprint) ?: return
        val payload = signedState(rotated, ByteArray(MeshmoGroup.KEY_LENGTH)) ?: return
        offer(rotated, MeshmoGroupState.NOISE_KEY_UPDATE, payload, peerID, removed.fingerprint)
    }
}

/** Private groups on this phone: the hooks upstream code calls, and the calls a screen makes. */
object MeshmoGroups {
    private const val TAG = "MeshmoGroups"
    private const val BLOCK_PREFS = "bitchat_prefs"
    private const val BLOCK_KEY = "blocked_users"
    private const val PENDING_POLL_MS = 500L

    @Volatile private var store: MeshmoGroupStore? = null
    @Volatile private var coordinator: MeshmoGroupCoordinator? = null

    /** The view model whose block list is live; without one, the saved list is read. */
    @Volatile private var owner: ChatViewModel? = null

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    internal fun store(context: Context): MeshmoGroupStore =
        store ?: synchronized(this) {
            store ?: MeshmoGroupStore.encrypted(context.applicationContext).also { store = it }
        }

    private fun coordinator(context: Context): MeshmoGroupCoordinator =
        coordinator ?: synchronized(this) {
            coordinator ?: MeshmoGroupCoordinator(AppLink(context.applicationContext), store(context)).also { coordinator = it }
        }

    /** Called on the service IO scope. Ignore callbacks from a stopped service. */
    fun peerAvailable(context: Context, mesh: BluetoothMeshService, peerID: String) {
        if (MeshServiceHolder.meshService !== mesh) return
        try {
            coordinator(context).peerAvailable(peerID)
        } catch (e: Exception) {
            Log.w(TAG, "Group update unavailable: ${e.javaClass.simpleName}")
        }
    }

    // MARK: - For screens

    fun groups(context: Context): StateFlow<List<MeshmoGroup>> = store(context).groups

    fun isConversation(conversationID: String): Boolean = MeshmoGroup.isConversationID(conversationID)

    fun create(context: Context, name: String): Pair<MeshmoGroupResult, MeshmoGroup?> = coordinator(context).create(name)

    fun invite(context: Context, groupID: ByteArray, peerID: String): MeshmoGroupResult =
        coordinator(context).invite(groupID, peerID)

    fun remove(context: Context, groupID: ByteArray, fingerprint: String): MeshmoGroupResult =
        coordinator(context).remove(groupID, fingerprint)

    fun leave(context: Context, groupID: ByteArray): MeshmoGroupResult = coordinator(context).leave(groupID)

    // MARK: - Hooks

    /** Called by ChatViewModel when it is created and when it is cleared. */
    fun attach(vm: ChatViewModel) {
        owner = vm
    }

    fun detach(vm: ChatViewModel) {
        if (owner === vm) owner = null
    }

    /**
     * Called by ChatViewModel before a private message is routed: a message typed in a "group_"
     * conversation is sealed and broadcast here, and never reaches the private message router.
     */
    fun intercept(context: Context, conversationID: String, content: String, onAccepted: (Boolean) -> Unit): Boolean {
        if (!isConversation(conversationID)) return false
        val result = runCatching { coordinator(context).send(conversationID, content) }.getOrDefault(MeshmoGroupResult.SEND_FAILED)
        if (result != MeshmoGroupResult.OK) Log.w(TAG, "Group message not sent: $result")
        onAccepted(result == MeshmoGroupResult.OK)
        return true
    }

    /** Called by MessageHandler on decrypted Noise plaintext, before NoisePayload decoding. */
    fun isState(plaintext: ByteArray): Boolean =
        plaintext.isNotEmpty() &&
            (plaintext[0] == MeshmoGroupState.NOISE_INVITE || plaintext[0] == MeshmoGroupState.NOISE_KEY_UPDATE)

    /** A group state decrypted by [session]: the sender is whoever holds that session's static key. */
    fun receivedState(context: Context, plaintext: ByteArray, session: AuthenticatedNoiseSession) {
        runCatching {
            val fingerprint = MeshmoGroupBytes.hex(MeshmoGroupBytes.sha256(session.remoteStaticKey))
            coordinator(context).receivedState(fingerprint, plaintext.copyOfRange(1, plaintext.size), plaintext[0])
        }.onFailure { Log.w(TAG, "Group state dropped: ${it.javaClass.simpleName}") }
    }

    /** Called by the mesh service for a 0x25 packet: broadcast only, opaque to non-members. */
    fun receivedBroadcast(context: Context, packet: BitchatPacket) {
        if (!MeshmoGroupPackets.isGroupBroadcast(packet)) return
        runCatching { coordinator(context).receivedMessage(packet.payload) }
            .onFailure { Log.w(TAG, "Group message dropped: ${it.javaClass.simpleName}") }
    }

    /** Panic wipe: keys and rosters. The conversations go with the other private ones. */
    fun wipe(context: Context): Boolean {
        return runCatching { coordinator(context).wipe() }.getOrDefault(false)
    }

    private class AppLink(private val context: Context) : MeshmoGroupCoordinator.Link {
        private val mesh: BluetoothMeshService? get() = MeshServiceHolder.meshService

        override fun nickname(): String = NicknameProvider.getNickname(context, myPeerID())
        override fun myPeerID(): String = mesh?.myPeerID.orEmpty()
        override fun myFingerprint(): String = mesh?.getIdentityFingerprint().orEmpty()
        override fun mySigningKey(): ByteArray? = mesh?.groupSigningPublicKey()
        override fun sign(data: ByteArray): ByteArray? = mesh?.groupSign(data)

        override fun isPeerConnected(peerID: String): Boolean = mesh?.getPeerInfo(peerID)?.isConnected == true
        override fun peerNickname(peerID: String): String? = mesh?.getPeerNicknames()?.get(peerID)

        /**
         * The keys of the peer's signature-verified announce. The fingerprint must be the one
         * the peer id derives from and, when a Noise session is live, that session's.
         */
        override fun verifiedIdentity(peerID: String): MeshmoGroupCoordinator.Identity? {
            val mesh = mesh ?: return null
            val info = mesh.getPeerInfo(peerID)?.takeIf { it.hasVerifiedAnnouncement } ?: return null
            val noiseKey = info.noisePublicKey?.takeIf { it.size == 32 } ?: return null
            val signingKey = info.signingPublicKey?.takeIf { it.size == 32 } ?: return null
            if (info.verifiedAnnouncementNoisePublicKey?.contentEquals(noiseKey) == false) return null
            val fingerprint = MeshmoGroupBytes.hex(MeshmoGroupBytes.sha256(noiseKey))
            if (fingerprint.take(16) != peerID) return null
            val session = mesh.authenticatedNoiseSession(peerID)
            if (session != null && !session.remoteStaticKey.contentEquals(noiseKey)) return null
            return MeshmoGroupCoordinator.Identity(fingerprint, signingKey)
        }

        /** Mesh peer ids are the fingerprint's first 16 hex digits. */
        override fun connectedPeerID(fingerprint: String): String? =
            fingerprint.take(16).takeIf(::isPeerConnected)

        /** The live block list when a chat is open, else the list as bitchat saved it. Read only. */
        override fun isFingerprintBlocked(fingerprint: String): Boolean =
            owner?.brandBlockLists?.isUserBlocked(fingerprint)
                ?: context.getSharedPreferences(BLOCK_PREFS, Context.MODE_PRIVATE)
                    .getStringSet(BLOCK_KEY, emptySet()).orEmpty().contains(fingerprint)

        override fun session(peerID: String) = mesh?.authenticatedNoiseSession(peerID)

        override fun requestSession(peerID: String) {
            mesh?.initiateNoiseHandshake(peerID)
        }

        override fun scheduleFlush() {
            scope.launch {
                do {
                    delay(PENDING_POLL_MS)
                } while (coordinator(context).flushPending())
            }
        }

        override fun sendState(type: Byte, payload: ByteArray, peerID: String, session: AuthenticatedNoiseSession) =
            mesh?.sendNoisePlaintextForSession(byteArrayOf(type) + payload, peerID, session) == true

        override fun broadcast(envelope: ByteArray) {
            mesh?.broadcastGroupMessage(envelope)
        }

        /** Group chats are stored like private ones, under their "group_" conversation id. */
        override fun append(group: MeshmoGroup, line: MeshmoGroupChatLine): Boolean {
            val first = AppStateStore.addPrivateMessage(
                group.conversationID,
                BitchatMessage(
                    id = line.id,
                    sender = line.senderName,
                    content = line.content,
                    timestamp = Date(line.timestampMs),
                    isRelay = false,
                    isPrivate = true,
                    recipientNickname = group.name,
                    senderPeerID = line.senderPeerID,
                    deliveryStatus = if (line.own) DeliveryStatus.Sent else null
                ),
                forceRead = line.own
            )
            if (first) BrandNotifications.groupLine(context, group, line)
            return first
        }

        /** Closes the conversation first if it is on screen, then deletes it. */
        override fun removeConversation(group: MeshmoGroup) {
            val conversation = group.conversationID
            owner?.let { vm ->
                scope.launch(Dispatchers.Main) {
                    if (vm.privateChatSheetPeer.value == conversation) vm.hidePrivateChatSheet()
                    if (AppStateStore.selectedPrivateChatPeer.value == conversation) vm.endPrivateChat()
                }
            }
            AppStateStore.deletePrivateConversation(conversation)
        }

        /** The group opens with a line saying who added us, so that it shows on home at once. */
        override fun joined(group: MeshmoGroup, inviter: String) {
            Log.i(TAG, "Joined a group of ${group.members.size} at epoch ${group.epoch}")
            val text = context.getString(R.string.brand_group_joined, group.name, inviter.ifEmpty { "?" })
            AppStateStore.addPrivateMessage(
                group.conversationID,
                BitchatMessage(
                    sender = "system",
                    content = text,
                    timestamp = Date(),
                    isRelay = false,
                    isPrivate = true,
                    recipientNickname = group.name
                )
            )
            BrandNotifications.joinedGroup(context, group, text)
        }

        /** The group and its conversation are gone: a short notice says why. */
        override fun removedFrom(group: MeshmoGroup) {
            Log.i(TAG, "Removed from a group")
            val text = context.getString(R.string.brand_group_removed_from, group.name)
            scope.launch(Dispatchers.Main) { runCatching { Toast.makeText(context, text, Toast.LENGTH_LONG).show() } }
        }
    }
}

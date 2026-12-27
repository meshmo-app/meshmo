package com.bitchat.android.brand

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.bitchat.android.noise.AuthenticatedNoiseSession
import com.bitchat.android.model.BitchatMessage
import com.bitchat.android.services.ConversationRepository
import com.bitchat.android.services.InMemoryConversationStorageCipher
import java.util.Date
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.bouncycastle.crypto.params.Ed25519PrivateKeyParameters
import org.bouncycastle.crypto.signers.Ed25519Signer
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Group rules of bitchat iOS v1.8.0 ChatGroupCoordinator and GroupStore, on phones that only exist here. */
@RunWith(RobolectricTestRunner::class)
class MeshmoGroupsTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val prefsNames = ArrayList<String>()
    private var now = 1_797_000_100_000L

    /** One state sent inside a Noise session. */
    private class Sent(val type: Byte, val payload: ByteArray, val peerID: String, val fingerprint: String)

    /** A phone: its keys, its store, what it sent and what its conversations hold. */
    private inner class Phone(val name: String, seedByte: Int) : MeshmoGroupCoordinator.Link {
        private val privateKey = Ed25519PrivateKeyParameters(ByteArray(32) { seedByte.toByte() }, 0)
        val signingKey: ByteArray = privateKey.generatePublicKey().encoded
        val noiseKey = ByteArray(32) { (seedByte + 0x40).toByte() }
        val fingerprint: String = MeshmoGroupBytes.hex(MeshmoGroupBytes.sha256(noiseKey))
        val peerID: String = fingerprint.take(16)
        val prefs = "meshmo-groups-test-$name".also { prefsNames.add(it) }
        var store = newStore()
        var coordinator = MeshmoGroupCoordinator(this, store) { now }

        val connected = HashSet<Phone>()
        val unverified = HashSet<String>()
        val blocked = HashSet<String>()
        val states = ArrayList<Sent>()
        val broadcasts = ArrayList<ByteArray>()
        val lines = LinkedHashMap<String, MutableList<MeshmoGroupChatLine>>()
        val joined = ArrayList<String>()
        val removedFrom = ArrayList<String>()
        var canSign = true
        var token = 1
        var requests = 0
        var rejectSend = false
        var sessionPeer: Phone? = null
        var announcedKey: ByteArray? = null
        var identityReady = true
        var dropBroadcasts = false

        fun newStore() = MeshmoGroupStore(context.getSharedPreferences(prefs, Context.MODE_PRIVATE))

        /** Starts again from what is stored, as after a restart of the app. */
        fun restart() {
            store = newStore()
            coordinator = MeshmoGroupCoordinator(this, store) { now }
        }

        fun group(id: ByteArray) = store.group(id)

        override fun nickname() = name
        override fun myPeerID() = peerID
        override fun myFingerprint() = if (identityReady) fingerprint else ""
        override fun mySigningKey(): ByteArray = signingKey
        override fun sign(data: ByteArray): ByteArray? = if (!canSign) null else Ed25519Signer().run {
            init(true, privateKey)
            update(data, 0, data.size)
            generateSignature()
        }

        override fun isPeerConnected(peerID: String) = connected.any { it.peerID == peerID }
        override fun peerNickname(peerID: String) = connected.firstOrNull { it.peerID == peerID }?.name
        override fun verifiedIdentity(peerID: String) = connected.firstOrNull { it.peerID == peerID && peerID !in unverified }
            ?.let { MeshmoGroupCoordinator.Identity(it.fingerprint, announcedKey ?: it.signingKey) }

        override fun connectedPeerID(fingerprint: String) = connected.firstOrNull { it.fingerprint == fingerprint }?.peerID
        override fun isFingerprintBlocked(fingerprint: String) = fingerprint in blocked

        override fun session(peerID: String): AuthenticatedNoiseSession? {
            if (token == 0) return null
            val phone = sessionPeer ?: connected.firstOrNull { it.peerID == peerID } ?: return null
            return AuthenticatedNoiseSession(phone.noiseKey, ByteArray(32) { token.toByte() })
        }

        override fun requestSession(peerID: String) {
            requests++
        }

        override fun scheduleFlush() = Unit

        override fun sendState(type: Byte, payload: ByteArray, peerID: String, session: AuthenticatedNoiseSession): Boolean {
            if (rejectSend || session != this.session(peerID)) return false
            val fingerprint = MeshmoGroupBytes.hex(MeshmoGroupBytes.sha256(session.remoteStaticKey))
            states.add(Sent(type, payload, peerID, fingerprint))
            return true
        }

        override fun broadcast(envelope: ByteArray) {
            if (!dropBroadcasts) broadcasts.add(envelope)
        }

        override fun append(group: MeshmoGroup, line: MeshmoGroupChatLine): Boolean {
            val conversation = lines.getOrPut(group.conversationID) { ArrayList() }
            if (conversation.any { it.id == line.id }) return false
            conversation.add(line)
            return true
        }

        override fun removeConversation(group: MeshmoGroup) {
            lines.remove(group.conversationID)
        }

        override fun joined(group: MeshmoGroup, inviter: String) {
            joined.add("${group.name} by $inviter")
        }

        override fun removedFrom(group: MeshmoGroup) {
            removedFrom.add(group.name)
        }

        /** Delivers every state this phone sent since [from] to its recipient, as Noise would. */
        fun deliverStates(from: Int = 0) {
            states.drop(from).forEach { sent ->
                connected.first { it.peerID == sent.peerID }.coordinator.receivedState(fingerprint, sent.payload, sent.type)
            }
        }
    }

    /** A state received as an invite, the type that is never refused for itself. */
    private fun MeshmoGroupCoordinator.receivedState(senderFingerprint: String?, payload: ByteArray) =
        receivedState(senderFingerprint, payload, MeshmoGroupState.NOISE_INVITE)

    private val alice = Phone("Alice", 0x01)
    private val bob = Phone("Bob", 0x02)
    private val carol = Phone("Carol", 0x03)
    private val eve = Phone("Eve", 0x04)

    private fun connect(vararg phones: Phone) {
        phones.forEach { phone -> phone.connected.addAll(phones.filter { it !== phone }) }
    }

    /** Alice's group with Bob and Carol in it, all three holding the same state. */
    private fun groupOfThree(): ByteArray {
        connect(alice, bob, carol)
        val id = alice.coordinator.create("Lapins").second!!.groupID
        assertEquals(MeshmoGroupResult.OK, alice.coordinator.invite(id, bob.peerID))
        assertEquals(MeshmoGroupResult.OK, alice.coordinator.invite(id, carol.peerID))
        alice.deliverStates()
        return id
    }

    @Test
    fun `a reopened conversation is still reachable by the restored group id`() = runBlocking {
        val id = groupOfThree()
        val group = bob.group(id)!!
        val conversation = group.conversationID
        val cipher = InMemoryConversationStorageCipher()
        fun open() = ConversationRepository(
            context = context,
            dispatcher = Dispatchers.Unconfined,
            databaseName = "group-history-$conversation.db",
            storageCipher = cipher,
        )
        val message = BitchatMessage(
            sender = alice.name, content = "Bonjour", timestamp = Date(), isPrivate = true,
            recipientNickname = group.name, senderPeerID = alice.peerID,
        )
        val first = open()
        try {
            assertTrue(first.upsertMessageAndWait(conversation, emptySet(), group.name, message, false))
        } finally {
            first.closeForTest()
        }

        bob.restart()
        val reopened = open()
        try {
            val restored = bob.group(id)!!.conversationID
            val history = reopened.loadConversationAndWait(restored)
            assertEquals(listOf(message.id), history?.chats?.get(restored)?.map { it.id })
        } finally {
            reopened.closeForTest()
        }
    }

    @Test
    fun `missing identity during an update preserves the group and chat until the next state`() {
        val id = groupOfThree()
        val before = bob.group(id)!!
        assertEquals(MeshmoGroupResult.OK, bob.coordinator.send(before.conversationID, "Bonjour"))
        val first = alice.states.size
        assertEquals(MeshmoGroupResult.OK, alice.coordinator.remove(id, carol.fingerprint))

        bob.identityReady = false
        alice.deliverStates(first)
        bob.restart()
        assertEquals(before.epoch, bob.group(id)?.epoch)
        assertEquals("Bonjour", bob.lines[before.conversationID]?.single()?.content)
        assertTrue(bob.removedFrom.isEmpty())

        bob.identityReady = true
        alice.deliverStates(first)
        alice.deliverStates() // Older states and the duplicate cannot undo the update.
        bob.restart()
        assertEquals(before.epoch + 1, bob.group(id)?.epoch)
        assertEquals(2, bob.group(id)?.members?.size)
        assertEquals(1, bob.lines[before.conversationID]?.size)
    }

    @Test
    fun `a removal still takes effect when received again with identity available`() {
        val id = groupOfThree()
        val conversation = bob.group(id)!!.conversationID
        assertEquals(MeshmoGroupResult.OK, bob.coordinator.send(conversation, "Bonjour"))
        val first = alice.states.size
        assertEquals(MeshmoGroupResult.OK, alice.coordinator.remove(id, bob.fingerprint))
        bob.identityReady = false
        alice.deliverStates(first)
        assertTrue(bob.removedFrom.isEmpty())

        bob.identityReady = true
        alice.deliverStates(first)
        alice.deliverStates(first)
        bob.restart()
        assertNull(bob.group(id))
        assertNull(bob.lines[conversation])
        assertEquals(listOf("Lapins"), bob.removedFrom)
    }

    @Test
    fun `reconnecting does not replay a missed state but a later update restores reception`() {
        val id = groupOfThree()
        val before = bob.group(id)!!
        alice.connected.remove(bob)
        val first = alice.states.size
        assertEquals(MeshmoGroupResult.OK, alice.coordinator.remove(id, carol.fingerprint))
        alice.deliverStates(first)
        connect(alice, bob)
        bob.restart()
        assertEquals(before.epoch, bob.group(id)?.epoch)
        assertEquals(MeshmoGroupResult.OK, alice.coordinator.send(before.conversationID, "Perdu"))
        bob.coordinator.receivedMessage(alice.broadcasts.last())
        assertNull(bob.lines[before.conversationID])

        val next = alice.states.size
        assertEquals(MeshmoGroupResult.OK, alice.coordinator.invite(id, carol.peerID))
        alice.deliverStates(next)
        assertEquals(MeshmoGroupResult.OK, alice.coordinator.send(before.conversationID, "Reçu"))
        repeat(2) { bob.coordinator.receivedMessage(alice.broadcasts.last()) }
        assertEquals("Reçu", bob.lines[before.conversationID]?.single()?.content)
    }

    @Test
    fun `a multibyte message beyond the byte limit leaves no local copy or broadcast`() {
        val conversation = bob.group(groupOfThree())!!.conversationID
        val content = "é".repeat(40_000)
        assertEquals(MeshmoGroupResult.SEND_FAILED, bob.coordinator.send(conversation, content))
        assertTrue(bob.broadcasts.isEmpty())
        assertNull(bob.lines[conversation])
    }

    @Test
    fun `a lost broadcast leaves a local line but does not confirm delivery`() {
        val conversation = bob.group(groupOfThree())!!.conversationID
        bob.dropBroadcasts = true
        assertEquals(MeshmoGroupResult.OK, bob.coordinator.send(conversation, "Perdu"))
        bob.dropBroadcasts = false
        assertEquals(MeshmoGroupResult.OK, bob.coordinator.send(conversation, "Reçu"))
        alice.coordinator.receivedMessage(bob.broadcasts.single())
        assertEquals(listOf("Perdu", "Reçu"), bob.lines[conversation]?.map { it.content })
        assertEquals("Reçu", alice.lines[conversation]?.single()?.content)
    }

    @After
    fun tearDown() {
        prefsNames.forEach { context.getSharedPreferences(it, Context.MODE_PRIVATE).edit().clear().commit() }
    }

    // MARK: - Reconnect

    @Test
    fun `one current state after a month offline and twelve changes restores only future messages`() {
        val id = groupOfThree()
        val before = bob.group(id)!!
        val conversation = before.conversationID
        connect(alice, eve)
        alice.connected.remove(bob)
        bob.connected.clear()
        repeat(6) {
            now += 5L * 24 * 60 * 60 * 1000
            val invite = alice.states.size
            assertEquals(MeshmoGroupResult.OK, alice.coordinator.invite(id, eve.peerID))
            alice.deliverStates(invite)
            val remove = alice.states.size
            assertEquals(MeshmoGroupResult.OK, alice.coordinator.remove(id, eve.fingerprint))
            alice.deliverStates(remove)
            bob.restart()
            assertEquals(before.epoch, bob.group(id)?.epoch)
            assertEquals(alice.group(id)?.epoch, carol.group(id)?.epoch)
        }
        connect(alice, bob, carol)
        assertEquals(MeshmoGroupResult.OK, alice.coordinator.send(conversation, "avant"))
        bob.coordinator.receivedMessage(alice.broadcasts.last())
        assertNull(bob.lines[conversation])
        val next = alice.states.size
        val messages = alice.broadcasts.size
        val notices = bob.joined.size
        alice.restart()
        repeat(4) { alice.coordinator.peerAvailable(bob.peerID) }
        val update = alice.states.drop(next).single()
        assertEquals(MeshmoGroupState.NOISE_KEY_UPDATE, update.type)
        assertEquals(bob.peerID, update.peerID)
        assertEquals(before.epoch + 12, MeshmoGroupState.decode(update.payload)?.epoch)
        assertEquals(messages, alice.broadcasts.size)
        alice.deliverStates(next)
        assertEquals(notices, bob.joined.size)
        assertNull(bob.lines[conversation])
        alice.deliverStates(next)
        bob.restart()
        assertEquals(alice.group(id)?.epoch, bob.group(id)?.epoch)
        assertEquals(MeshmoGroupResult.OK, alice.coordinator.send(conversation, "après"))
        repeat(3) { bob.coordinator.receivedMessage(alice.broadcasts.last()) }
        assertEquals("après", bob.lines[conversation]?.single()?.content)

        // Separate, optional delivery from a cache, never triggered by the state update.
        repeat(2) { bob.coordinator.receivedMessage(alice.broadcasts.first()) }
        assertEquals(listOf("après", "avant"), bob.lines[conversation]?.map { it.content })
    }

    @Test
    fun `a state lost while the session stays open is sent again after 30 then 60 seconds`() {
        val id = groupOfThree()
        val next = alice.states.size
        assertEquals(MeshmoGroupResult.OK, alice.coordinator.remove(id, carol.fingerprint))
        fun toBob() = alice.states.drop(next).filter { it.peerID == bob.peerID }
        repeat(120) { alice.coordinator.peerAvailable(bob.peerID) }
        assertEquals(1, toBob().size)
        now += 29_999L
        alice.coordinator.peerAvailable(bob.peerID)
        assertEquals(1, toBob().size)
        now += 1L
        alice.coordinator.peerAvailable(bob.peerID)
        assertEquals(2, toBob().size)
        now += 59_999L
        alice.coordinator.peerAvailable(bob.peerID)
        assertEquals(2, toBob().size)
        now += 1L
        alice.coordinator.peerAvailable(bob.peerID)
        assertEquals(3, toBob().size)

        // Only the third one arrives.
        val notices = bob.joined.size
        assertEquals(3L, bob.group(id)?.epoch)
        alice.deliverStates(alice.states.lastIndex)
        assertEquals(alice.group(id)?.epoch, bob.group(id)?.epoch)
        assertEquals(notices, bob.joined.size)
        assertTrue(alice.broadcasts.isEmpty())
        assertEquals(0, alice.requests)
    }

    @Test
    fun `announcements never bring more than three sendings per session and change`() {
        val id = groupOfThree()
        val start = alice.states.size
        fun announceForAnHour() = repeat(240) {
            now += 15_000L
            alice.coordinator.peerAvailable(bob.peerID)
        }
        announceForAnHour()
        assertEquals(start + 2, alice.states.size)
        alice.token++
        announceForAnHour()
        assertEquals(start + 5, alice.states.size)
        connect(alice, eve)
        val beforeChange = alice.states.size
        assertEquals(MeshmoGroupResult.OK, alice.coordinator.invite(id, eve.peerID))
        announceForAnHour()
        assertEquals(3, alice.states.drop(beforeChange).count { it.peerID == bob.peerID })

        alice.token++
        val beforeClock = alice.states.size
        alice.coordinator.peerAvailable(bob.peerID)
        now -= 24L * 60 * 60 * 1000
        alice.coordinator.peerAvailable(bob.peerID)
        assertEquals("A clock set back does not hold the next sending", beforeClock + 2, alice.states.size)
    }

    @Test
    fun `sending again neither returns a left group nor reaches excluded or blocked people`() {
        val id = groupOfThree()
        assertEquals(MeshmoGroupResult.OK, bob.coordinator.leave(id))
        val left = alice.states.size
        assertEquals(MeshmoGroupResult.OK, alice.coordinator.remove(id, carol.fingerprint))
        connect(alice, eve)
        assertEquals(MeshmoGroupResult.OK, alice.coordinator.invite(id, eve.peerID))
        alice.deliverStates(left)
        alice.blocked.add(eve.fingerprint)
        val start = alice.states.size
        repeat(10) {
            now += 60_000L
            for (peer in listOf(bob, carol, eve)) alice.coordinator.peerAvailable(peer.peerID)
        }
        val again = alice.states.drop(start)
        assertEquals(2, again.size)
        assertTrue(again.all { it.peerID == bob.peerID && it.type == MeshmoGroupState.NOISE_KEY_UPDATE })
        alice.deliverStates(start)
        assertNull(bob.group(id))
        assertTrue(bob.store.hasLeft(id))
        assertNull(carol.group(id))
    }

    @Test
    fun `queued invitation and reconnect deliver one invitation in either order`() {
        connect(alice, bob)
        for (callbackFirst in listOf(true, false)) {
            val id = alice.coordinator.create("Lapins").second!!.groupID
            alice.token = 0
            assertEquals(MeshmoGroupResult.OK, alice.coordinator.invite(id, bob.peerID))
            val start = alice.states.size
            alice.token = 2
            if (callbackFirst) alice.coordinator.peerAvailable(bob.peerID)
            assertFalse(alice.coordinator.flushPending())
            repeat(2) { alice.coordinator.peerAvailable(bob.peerID) }
            assertEquals(MeshmoGroupState.NOISE_INVITE, alice.states.drop(start).single().type)
        }
    }

    @Test
    fun `removal replaces a queued invite and blocking stops the next pending send`() {
        connect(alice, bob)
        val id = alice.coordinator.create("Lapins").second!!.groupID
        alice.token = 0
        assertEquals(MeshmoGroupResult.OK, alice.coordinator.invite(id, bob.peerID))
        assertEquals(MeshmoGroupResult.OK, alice.coordinator.remove(id, bob.fingerprint))
        alice.token = 2
        alice.coordinator.peerAvailable(bob.peerID)
        assertFalse(alice.coordinator.flushPending())
        val removal = alice.states.single()
        assertEquals(MeshmoGroupState.NOISE_KEY_UPDATE, removal.type)
        assertArrayEquals(ByteArray(MeshmoGroup.KEY_LENGTH), MeshmoGroupState.decode(removal.payload)!!.key)
        alice.token = 0
        assertEquals(MeshmoGroupResult.OK, alice.coordinator.invite(id, bob.peerID))
        alice.blocked.add(bob.fingerprint)
        alice.token = 3
        assertFalse(alice.coordinator.flushPending())
        alice.coordinator.peerAvailable(bob.peerID)
        assertEquals(1, alice.states.size)
    }

    @Test
    fun `a pending explicit re-invite survives another rotation but carries only the latest state`() {
        val id = groupOfThree()
        assertEquals(MeshmoGroupResult.OK, bob.coordinator.leave(id))
        assertEquals(MeshmoGroupResult.OK, alice.coordinator.remove(id, bob.fingerprint))
        val start = alice.states.size
        alice.token = 0
        assertEquals(MeshmoGroupResult.OK, alice.coordinator.invite(id, bob.peerID))
        assertEquals(MeshmoGroupResult.OK, alice.coordinator.remove(id, carol.fingerprint))
        connect(alice, eve)
        assertEquals(MeshmoGroupResult.OK, alice.coordinator.invite(id, eve.peerID))
        alice.token = 2
        alice.coordinator.peerAvailable(bob.peerID)
        assertFalse(alice.coordinator.flushPending())
        alice.coordinator.peerAvailable(bob.peerID)
        val sent = alice.states.drop(start)
        assertEquals(MeshmoGroupState.NOISE_INVITE, sent.single { it.peerID == bob.peerID }.type)
        val removal = sent.single { it.peerID == carol.peerID }
        assertArrayEquals(ByteArray(MeshmoGroup.KEY_LENGTH), MeshmoGroupState.decode(removal.payload)!!.key)
        alice.deliverStates(start)
        assertEquals(alice.group(id)?.epoch, bob.group(id)?.epoch)
        assertNull(carol.group(id))
    }

    @Test
    fun `expired invitations do not turn reconnect into an explicit re-invite`() {
        val id = groupOfThree()
        assertEquals(MeshmoGroupResult.OK, bob.coordinator.leave(id))
        assertEquals(MeshmoGroupResult.OK, alice.coordinator.remove(id, bob.fingerprint))
        alice.token = 0
        assertEquals(MeshmoGroupResult.OK, alice.coordinator.invite(id, bob.peerID))
        now += 30_001L
        val start = alice.states.size
        alice.token = 2
        alice.coordinator.peerAvailable(bob.peerID)
        assertFalse(alice.coordinator.flushPending())
        assertEquals(MeshmoGroupState.NOISE_KEY_UPDATE, alice.states.drop(start).single().type)
        alice.deliverStates(start)
        assertNull(bob.group(id))
        assertTrue(bob.store.hasLeft(id))
    }

    @Test
    fun `one missed change recovers after announcement then session and retries only failed handoffs`() {
        val id = groupOfThree()
        alice.connected.remove(bob)
        assertEquals(MeshmoGroupResult.OK, alice.coordinator.remove(id, carol.fingerprint))
        val next = alice.states.size
        alice.coordinator.peerAvailable(bob.peerID)
        connect(alice, bob)
        alice.token = 0
        repeat(4) { alice.coordinator.peerAvailable(bob.peerID) }
        assertEquals(1, alice.requests)
        now += 30_000L
        alice.coordinator.peerAvailable(bob.peerID)
        assertEquals(2, alice.requests)
        alice.token = 2
        alice.rejectSend = true
        alice.coordinator.peerAvailable(bob.peerID)
        assertEquals(next, alice.states.size)
        alice.rejectSend = false
        repeat(3) { alice.coordinator.peerAvailable(bob.peerID) }
        assertEquals(next + 1, alice.states.size)
        alice.deliverStates(next)
        assertEquals(4L, bob.group(id)?.epoch)
        assertFalse(bob.group(id)!!.isMember(carol.fingerprint))
        alice.token++
        repeat(2) { alice.coordinator.peerAvailable(bob.peerID) }
        assertEquals(next + 2, alice.states.size)
        assertTrue(alice.broadcasts.isEmpty())
    }

    @Test
    fun `no offers to excluded or blocked peers or from another member`() {
        val id = groupOfThree()
        alice.connected.remove(bob)
        assertEquals(MeshmoGroupResult.OK, alice.coordinator.remove(id, bob.fingerprint))
        alice.restart()
        connect(alice, bob)
        val next = alice.states.size
        alice.blocked.add(carol.fingerprint)
        for (generation in 0..3) {
            alice.token = generation
            alice.coordinator.peerAvailable(bob.peerID)
            alice.coordinator.peerAvailable(carol.peerID)
            bob.coordinator.peerAvailable(carol.peerID)
        }
        assertEquals(0, alice.requests)
        assertEquals(next, alice.states.size)
        assertTrue(bob.states.isEmpty())
    }

    @Test
    fun `a session alone or mismatched identities cannot trigger an update`() {
        groupOfThree()
        val next = alice.states.size
        alice.coordinator.peerAvailable(bob.peerID)
        alice.token++
        alice.unverified.add(bob.peerID)
        alice.coordinator.peerAvailable(bob.peerID)
        alice.unverified.clear()
        alice.announcedKey = eve.signingKey
        alice.coordinator.peerAvailable(bob.peerID)
        alice.announcedKey = null
        alice.sessionPeer = eve
        alice.coordinator.peerAvailable(bob.peerID)
        alice.sessionPeer = null
        alice.canSign = false
        alice.coordinator.peerAvailable(bob.peerID)
        assertEquals(next, alice.states.size)
        alice.canSign = true
        alice.coordinator.peerAvailable(bob.peerID)
        assertEquals(next + 1, alice.states.size)
    }

    @Test
    fun `a reconnect update respects receiver blocks temporary identity loss and local departure`() {
        val id = groupOfThree()
        alice.connected.remove(bob)
        assertEquals(MeshmoGroupResult.OK, alice.coordinator.remove(id, carol.fingerprint))
        connect(alice, bob)
        val next = alice.states.size
        alice.coordinator.peerAvailable(bob.peerID)
        assertEquals(next + 1, alice.states.size)
        bob.blocked.add(alice.fingerprint)
        alice.deliverStates(next)
        assertEquals(3L, bob.group(id)?.epoch)
        bob.blocked.clear()
        bob.identityReady = false
        alice.deliverStates(next)
        assertEquals(3L, bob.group(id)?.epoch)
        assertTrue(bob.removedFrom.isEmpty())
        bob.identityReady = true
        assertEquals(MeshmoGroupResult.OK, bob.coordinator.leave(id))
        bob.restart()
        alice.deliverStates(next)
        assertNull(bob.group(id))
        assertTrue(bob.store.hasLeft(id))
    }

    // MARK: - Create and invite

    @Test
    fun `a new group starts at epoch 1 with its creator alone and a 32-byte key`() {
        val (result, group) = alice.coordinator.create("  Lapins  ")
        assertEquals(MeshmoGroupResult.OK, result)
        assertEquals("Lapins", group!!.name)
        assertEquals(1L, group.epoch)
        assertEquals(16, group.groupID.size)
        assertEquals(listOf(alice.fingerprint), group.members.map { it.fingerprint })
        assertEquals(alice.fingerprint, group.creatorFingerprint)
        assertEquals(32, alice.store.key(group.groupID)!!.size)
        assertTrue(alice.states.isEmpty() && alice.broadcasts.isEmpty())
    }

    @Test
    fun `a group name is 1 to 40 characters as a person counts them`() {
        assertEquals(MeshmoGroupResult.EMPTY_NAME, alice.coordinator.create("   ").first)
        assertEquals(MeshmoGroupResult.NAME_TOO_LONG, alice.coordinator.create("a".repeat(41)).first)
        assertEquals(MeshmoGroupResult.OK, alice.coordinator.create("é".repeat(40)).first)
        assertEquals(MeshmoGroupResult.OK, alice.coordinator.create("🐇".repeat(40)).first)
    }

    @Test
    fun `an invite rotates the key and reaches the invitee as 0x06 and the other members as 0x07`() {
        connect(alice, bob, carol)
        val id = alice.coordinator.create("Lapins").second!!.groupID
        val firstKey = alice.store.key(id)!!

        assertEquals(MeshmoGroupResult.OK, alice.coordinator.invite(id, bob.peerID))
        assertEquals(2L, alice.group(id)!!.epoch)
        assertFalse(firstKey.contentEquals(alice.store.key(id)!!))
        assertEquals(listOf(MeshmoGroupState.NOISE_INVITE), alice.states.map { it.type })
        assertEquals(bob.peerID, alice.states[0].peerID)
        assertEquals(bob.fingerprint, alice.states[0].fingerprint)

        assertEquals(MeshmoGroupResult.OK, alice.coordinator.invite(id, carol.peerID))
        assertEquals(3L, alice.group(id)!!.epoch)
        val second = alice.states.drop(1)
        assertEquals(listOf(MeshmoGroupState.NOISE_INVITE to carol.peerID, MeshmoGroupState.NOISE_KEY_UPDATE to bob.peerID), second.map { it.type to it.peerID })
        assertArrayEquals(second[0].payload, second[1].payload)

        val state = MeshmoGroupState.decode(second[0].payload)!!
        assertTrue(state.verifyCreatorSignature())
        assertArrayEquals(alice.store.key(id), state.key)
        assertEquals(listOf("Alice", "Bob", "Carol"), state.members.map { it.nickname })

        alice.deliverStates()
        assertEquals(alice.group(id), bob.group(id))
        assertEquals(alice.group(id), carol.group(id))
        assertArrayEquals(alice.store.key(id), bob.store.key(id))
        assertEquals(listOf("Lapins by Alice"), bob.joined)
        assertEquals(listOf("Lapins by Alice"), carol.joined)
    }

    @Test
    fun `an invite is refused for anyone but the creator, an absent or unverified peer, a member or a full group`() {
        val id = groupOfThree()
        connect(alice, bob, carol, eve)
        assertEquals(MeshmoGroupResult.UNKNOWN_GROUP, alice.coordinator.invite(ByteArray(16), eve.peerID))
        assertEquals(MeshmoGroupResult.CREATOR_ONLY, bob.coordinator.invite(id, eve.peerID))
        assertEquals(MeshmoGroupResult.ALREADY_MEMBER, alice.coordinator.invite(id, bob.peerID))
        assertEquals(MeshmoGroupResult.PEER_NOT_CONNECTED, alice.coordinator.invite(id, "0011223344556677"))
        alice.unverified.add(eve.peerID)
        assertEquals(MeshmoGroupResult.PEER_IDENTITY_UNKNOWN, alice.coordinator.invite(id, eve.peerID))
        alice.unverified.clear()

        // Fill the roster to 16 behind the coordinator's back, then try a 17th.
        val group = alice.group(id)!!
        val filler = (group.members.size until 16).map { MeshmoGroupMember("%064x".format(it), ByteArray(32) { 9 }, "n$it") }
        assertTrue(alice.store.upsert(group.with(members = group.members + filler), alice.store.key(id)!!))
        assertEquals(MeshmoGroupResult.GROUP_FULL, alice.coordinator.invite(id, eve.peerID))
        assertEquals(3L, alice.group(id)!!.epoch)
    }

    @Test
    fun `a failed invite keeps the saved group and can be retried`() {
        connect(alice, bob)
        val id = alice.coordinator.create("Lapins").second!!.groupID
        val key = alice.store.key(id)
        alice.canSign = false
        assertEquals(MeshmoGroupResult.INVITE_FAILED, alice.coordinator.invite(id, bob.peerID))
        assertTrue(alice.states.isEmpty())
        assertFalse(alice.group(id)!!.isMember(bob.fingerprint))
        alice.restart()
        assertEquals(1L, alice.group(id)!!.epoch)
        assertArrayEquals(key, alice.store.key(id))
        alice.canSign = true
        alice.coordinator.peerAvailable(bob.peerID)
        assertTrue(alice.states.isEmpty())
        assertEquals(MeshmoGroupResult.OK, alice.coordinator.invite(id, bob.peerID))
        assertEquals(2L, alice.group(id)!!.epoch)
    }

    @Test
    fun `a failed removal keeps the saved group and can be retried`() {
        val id = groupOfThree()
        val key = alice.store.key(id)
        val sent = alice.states.size
        alice.canSign = false
        assertEquals(MeshmoGroupResult.ROTATE_FAILED, alice.coordinator.remove(id, carol.fingerprint))
        assertEquals(sent, alice.states.size)
        assertTrue(alice.group(id)!!.isMember(carol.fingerprint))
        alice.restart()
        assertEquals(3L, alice.group(id)!!.epoch)
        assertArrayEquals(key, alice.store.key(id))
        alice.canSign = true
        assertEquals(MeshmoGroupResult.OK, alice.coordinator.remove(id, carol.fingerprint))
        assertEquals(4L, alice.group(id)!!.epoch)
    }

    // MARK: - Messages

    @Test
    fun `a message reaches the members once and is not echoed to its sender`() {
        val id = groupOfThree()
        val conversation = alice.group(id)!!.conversationID
        assertEquals(MeshmoGroupResult.OK, bob.coordinator.send(conversation, "bonjour à tous"))

        val own = bob.lines.getValue(conversation).single()
        assertTrue(own.own)
        assertEquals("Bob", own.senderName)
        assertEquals(bob.peerID, own.senderPeerID)
        assertEquals(now, own.timestampMs)

        val envelope = bob.broadcasts.single()
        assertEquals(3L, MeshmoGroupEnvelope.decode(envelope)!!.epoch)
        listOf(alice, bob, carol, eve).forEach { phone -> repeat(2) { phone.coordinator.receivedMessage(envelope) } }

        for (phone in listOf(alice, carol)) {
            val line = phone.lines.getValue(conversation).single()
            assertFalse(line.own)
            assertEquals(own.id, line.id)
            assertEquals("bonjour à tous", line.content)
            assertEquals("Bob", line.senderName)
            assertEquals(bob.peerID, line.senderPeerID)
        }
        assertEquals(1, bob.lines.getValue(conversation).size)
        assertTrue(eve.lines.isEmpty())
    }

    @Test
    fun `sending needs a known group and a message of 1 to 60000 characters`() {
        val id = groupOfThree()
        val conversation = alice.group(id)!!.conversationID
        assertEquals(MeshmoGroupResult.UNKNOWN_GROUP, eve.coordinator.send(conversation, "bonjour"))
        assertEquals(MeshmoGroupResult.UNKNOWN_GROUP, alice.coordinator.send("0123456789abcdef", "bonjour"))
        assertEquals(MeshmoGroupResult.SEND_FAILED, alice.coordinator.send(conversation, ""))
        assertEquals(MeshmoGroupResult.SEND_FAILED, alice.coordinator.send(conversation, "x".repeat(60_001)))
        assertTrue(alice.broadcasts.isEmpty() && alice.lines.isEmpty())
    }

    @Test
    fun `messages of another epoch, of a stranger holding the key or of a blocked member are dropped`() {
        val id = groupOfThree()
        val group = alice.group(id)!!
        val key = alice.store.key(id)!!
        fun sealed(phone: Phone, epoch: Long = group.epoch, withKey: ByteArray = key, text: String = "x") =
            MeshmoGroupCrypto.sealMessage(text, "ID-${phone.name}-$epoch-$text", phone.name, phone.signingKey, now, id, epoch, withKey, phone::sign)

        alice.coordinator.receivedMessage(sealed(bob, epoch = group.epoch - 1))
        alice.coordinator.receivedMessage(sealed(bob, epoch = group.epoch + 1))
        alice.coordinator.receivedMessage(sealed(bob, withKey = ByteArray(32) { 5 }))
        // Eve has the key (a removed member, say) but is not in the roster.
        alice.coordinator.receivedMessage(sealed(eve))
        alice.coordinator.receivedMessage(ByteArray(0))
        alice.coordinator.receivedMessage(byteArrayOf(1, 2, 3))
        assertTrue(alice.lines.isEmpty())

        alice.blocked.add(carol.fingerprint)
        alice.coordinator.receivedMessage(sealed(carol))
        assertTrue(alice.lines.isEmpty())
        alice.coordinator.receivedMessage(sealed(bob))
        assertEquals(1, alice.lines.getValue(group.conversationID).size)
    }

    @Test
    fun `a message dated in the future is shown at the time it arrived`() {
        val id = groupOfThree()
        val group = alice.group(id)!!
        val key = alice.store.key(id)!!
        fun sealed(timestampMs: Long, messageID: String) =
            MeshmoGroupCrypto.sealMessage("x", messageID, "Bob", bob.signingKey, timestampMs, id, group.epoch, key, bob::sign)

        alice.coordinator.receivedMessage(sealed(now + 3_600_000, "future"))
        alice.coordinator.receivedMessage(sealed(-1, "far future"))
        alice.coordinator.receivedMessage(sealed(now - 60_000, "past"))
        assertEquals(listOf(now, now, now - 60_000), alice.lines.getValue(group.conversationID).map { it.timestampMs })
    }

    // MARK: - Group state

    @Test
    fun `state is accepted only from the creator it names, with the creator's signature`() {
        connect(alice, bob, eve)
        val id = alice.coordinator.create("Lapins").second!!.groupID
        assertEquals(MeshmoGroupResult.OK, alice.coordinator.invite(id, bob.peerID))
        val payload = alice.states.single().payload

        // Relayed by someone else, or with no authenticated sender at all.
        bob.coordinator.receivedState(eve.fingerprint, payload)
        bob.coordinator.receivedState(null, payload)
        // Altered on the way.
        bob.coordinator.receivedState(alice.fingerprint, payload.copyOf().also { it[it.size - 1] = (it[it.size - 1].toInt() xor 1).toByte() })
        bob.coordinator.receivedState(alice.fingerprint, payload.copyOf(payload.size - 3))
        assertNull(bob.group(id))

        bob.coordinator.receivedState(alice.fingerprint, payload)
        assertNotNull(bob.group(id))
    }

    @Test
    fun `a state that does not list us is ignored when we never held the group`() {
        connect(alice, bob)
        val id = alice.coordinator.create("Lapins").second!!.groupID
        alice.coordinator.invite(id, bob.peerID)
        eve.coordinator.receivedState(alice.fingerprint, alice.states.single().payload)
        assertNull(eve.group(id))
        assertTrue(eve.joined.isEmpty() && eve.removedFrom.isEmpty())
    }

    @Test
    fun `a known group cannot be taken over by a self-signed state naming another creator`() {
        val id = groupOfThree()
        val before = bob.group(id)!!
        val beforeKey = bob.store.key(id)!!
        // Bob's fellow member Carol names herself creator of the same group id, with a valid signature of her own.
        val takeover = MeshmoGroup(id, "Lapins", before.epoch + 10, before.members, carol.fingerprint)
        val payload = MeshmoGroupState.makeSigned(takeover, ByteArray(32) { 7 }, carol::sign)!!.encode()!!
        assertTrue(MeshmoGroupState.decode(payload)!!.verifyCreatorSignature())

        bob.coordinator.receivedState(carol.fingerprint, payload)
        assertEquals(before, bob.group(id))
        assertArrayEquals(beforeKey, bob.store.key(id))

        // Same creator fingerprint, another signing key in the roster: refused as well.
        val swapped = before.members.map { if (it.fingerprint == alice.fingerprint) MeshmoGroupMember(it.fingerprint, eve.signingKey, it.nickname) else it }
        val rekeyed = MeshmoGroupState.makeSigned(before.with(epoch = before.epoch + 10, members = swapped), ByteArray(32) { 7 }, eve::sign)!!.encode()!!
        bob.coordinator.receivedState(alice.fingerprint, rekeyed)
        assertEquals(before, bob.group(id))
    }

    @Test
    fun `the epoch never goes backwards`() {
        connect(alice, bob, carol)
        val id = alice.coordinator.create("Lapins").second!!.groupID
        alice.coordinator.invite(id, bob.peerID)
        alice.coordinator.invite(id, carol.peerID)
        val epoch2 = alice.states[0].payload
        val epoch3 = alice.states[2].payload
        assertEquals(bob.peerID, alice.states[2].peerID)

        bob.coordinator.receivedState(alice.fingerprint, epoch3)
        bob.coordinator.receivedState(alice.fingerprint, epoch2)
        assertEquals(3L, bob.group(id)!!.epoch)
        assertEquals(3, bob.group(id)!!.members.size)
        // The same epoch again is accepted and changes nothing.
        bob.coordinator.receivedState(alice.fingerprint, epoch3)
        assertEquals(alice.group(id), bob.group(id))
        assertEquals(1, bob.joined.size)
    }

    // MARK: - Remove and leave

    @Test
    fun `removing a member rotates the key for those who stay and tells the one who goes`() {
        val id = groupOfThree()
        val conversation = alice.group(id)!!.conversationID
        bob.coordinator.send(conversation, "avant")
        carol.coordinator.receivedMessage(bob.broadcasts.single())
        assertEquals(1, carol.lines.getValue(conversation).size)
        val oldKey = alice.store.key(id)!!
        val sentBefore = alice.states.size

        assertEquals(MeshmoGroupResult.OK, alice.coordinator.remove(id, carol.fingerprint))
        assertEquals(4L, alice.group(id)!!.epoch)
        assertEquals(listOf(alice.fingerprint, bob.fingerprint), alice.group(id)!!.members.map { it.fingerprint })
        val newKey = alice.store.key(id)!!
        assertFalse(oldKey.contentEquals(newKey))

        val sent = alice.states.drop(sentBefore)
        assertEquals(listOf(bob.peerID, carol.peerID), sent.map { it.peerID })
        assertTrue(sent.all { it.type == MeshmoGroupState.NOISE_KEY_UPDATE })
        assertArrayEquals(newKey, MeshmoGroupState.decode(sent[0].payload)!!.key)
        // The removed member is told with an all-zero key, never the new one.
        val notice = MeshmoGroupState.decode(sent[1].payload)!!
        assertArrayEquals(ByteArray(32), notice.key)
        assertTrue(notice.verifyCreatorSignature())

        alice.deliverStates(sentBefore)
        assertArrayEquals(newKey, bob.store.key(id))
        assertNull(carol.group(id))
        assertNull(carol.store.key(id))
        assertFalse(conversation in carol.lines)
        assertEquals(listOf("Lapins"), carol.removedFrom)

        // What the group says next is closed to the removed member, who kept the old key.
        alice.coordinator.send(conversation, "après")
        carol.coordinator.receivedMessage(alice.broadcasts.single())
        assertTrue(carol.lines.isEmpty())
        bob.coordinator.receivedMessage(alice.broadcasts.single())
        assertEquals(listOf("avant", "après"), bob.lines.getValue(conversation).map { it.content })
    }

    @Test
    fun `a stale removal does not undo a later re-invite`() {
        val id = groupOfThree()
        val sentBefore = alice.states.size
        alice.coordinator.remove(id, carol.fingerprint)
        val removal = alice.states.last().payload
        alice.coordinator.invite(id, carol.peerID)
        val reinvite = alice.states.last { it.peerID == carol.peerID && it.type == MeshmoGroupState.NOISE_INVITE }.payload
        assertTrue(alice.states.size > sentBefore)

        carol.coordinator.receivedState(alice.fingerprint, reinvite)
        carol.coordinator.receivedState(alice.fingerprint, removal)
        assertEquals(5L, carol.group(id)!!.epoch)
        assertTrue(carol.removedFrom.isEmpty())
    }

    @Test
    fun `only the creator removes, and never themselves`() {
        val id = groupOfThree()
        assertEquals(MeshmoGroupResult.CREATOR_ONLY, bob.coordinator.remove(id, carol.fingerprint))
        assertEquals(MeshmoGroupResult.MEMBER_NOT_FOUND, alice.coordinator.remove(id, eve.fingerprint))
        assertEquals(MeshmoGroupResult.CANNOT_REMOVE_CREATOR, alice.coordinator.remove(id, alice.fingerprint))
        assertEquals(MeshmoGroupResult.UNKNOWN_GROUP, alice.coordinator.remove(ByteArray(16), carol.fingerprint))
        assertEquals(3L, alice.group(id)!!.epoch)
    }

    @Test
    fun `leaving drops the group, its key and its conversation, and sends nothing`() {
        val id = groupOfThree()
        val conversation = alice.group(id)!!.conversationID
        alice.coordinator.send(conversation, "salut")
        bob.coordinator.receivedMessage(alice.broadcasts.single())
        assertEquals(MeshmoGroupResult.OK, bob.coordinator.leave(id))
        assertNull(bob.group(id))
        assertNull(bob.store.key(id))
        assertTrue(bob.lines.isEmpty() && bob.states.isEmpty() && bob.broadcasts.isEmpty())
        assertEquals(MeshmoGroupResult.UNKNOWN_GROUP, bob.coordinator.leave(id))
    }

    @Test
    fun `a group left does not come back with the next change of its roster, only with an invite`() {
        val id = groupOfThree()
        assertEquals(MeshmoGroupResult.OK, bob.coordinator.leave(id))
        bob.restart()
        bob.joined.clear()

        // Alice was not told: she still counts Bob in, and sends him the state with Eve added.
        connect(alice, eve)
        val sent = alice.states.size
        assertEquals(MeshmoGroupResult.OK, alice.coordinator.invite(id, eve.peerID))
        alice.deliverStates(from = sent)
        assertNull(bob.group(id))
        assertTrue(bob.joined.isEmpty())
        assertNotNull(eve.group(id))

        // Taken out then invited again, he is back, and stays through later changes.
        assertEquals(MeshmoGroupResult.OK, alice.coordinator.remove(id, bob.fingerprint))
        val invited = alice.states.size
        assertEquals(MeshmoGroupResult.OK, alice.coordinator.invite(id, bob.peerID))
        alice.deliverStates(from = invited)
        assertEquals(1, bob.joined.size)
        assertFalse(bob.store.hasLeft(id))
    }

    // MARK: - An iPhone's group, byte for byte

    @Test
    fun `this phone joins a group signed by iOS, reads its message and obeys its removal`() {
        // The vectors of MeshmoGroupProtocolTest: this phone is the third member of the roster.
        val creator = "52fe6094743bfd4f9be4321d98adc7e23c1ab622b0ba830e271d1ee1cbfd7850"
        val member = "ce09bf69797db85e32328576dd1899c740ccd67e537a114a30d38fa3171109ab"
        val third = "4bf469546db4c45f0df5035610b66aa23b01cbfd53a2e7e32db3daa63d4d9c50"
        val phone = object : MeshmoGroupCoordinator.Link by eve {
            override fun myFingerprint() = third
        }
        val store = eve.store
        val coordinator = MeshmoGroupCoordinator(phone, store) { now }
        val vectors = MeshmoGroupProtocolTest()
        val id = MeshmoGroupBytes.unhex("c0c1c2c3c4c5c6c7c8c9cacbcccdcecf")!!

        // Not from the creator's session: nothing.
        coordinator.receivedState(member, vectors.statePayload)
        assertNull(store.group(id))

        coordinator.receivedState(creator, vectors.statePayload)
        val group = store.group(id)!!
        assertEquals("Les Lapins d'Alice", group.name)
        assertEquals(3L, group.epoch)
        assertEquals(listOf("Les Lapins d'Alice by Marius"), eve.joined)

        coordinator.receivedMessage(vectors.messageEnvelope)
        val line = eve.lines.getValue("group_c0c1c2c3c4c5c6c7c8c9cacbcccdcecf").single()
        assertEquals("Rendez-vous à 18 h, près du pont 🌉", line.content)
        assertEquals("Zoé 🐇", line.senderName)
        assertEquals(member.take(16), line.senderPeerID)
        assertEquals(1_797_000_000_123L, line.timestampMs)

        coordinator.receivedState(creator, vectors.removalPayload)
        assertNull(store.group(id))
        assertNull(store.key(id))
        assertTrue(eve.lines.isEmpty())
        assertEquals(listOf("Les Lapins d'Alice"), eve.removedFrom)
    }

    @Test
    fun `an iPhone creator brings this phone up to date, but not back into a group it left`() {
        val creator = "52fe6094743bfd4f9be4321d98adc7e23c1ab622b0ba830e271d1ee1cbfd7850"
        val member = "ce09bf69797db85e32328576dd1899c740ccd67e537a114a30d38fa3171109ab"
        val phone = object : MeshmoGroupCoordinator.Link by eve {
            override fun myFingerprint() = member
        }
        val store = eve.store
        val coordinator = MeshmoGroupCoordinator(phone, store) { now }
        val vectors = MeshmoGroupProtocolTest()
        val id = MeshmoGroupBytes.unhex("c0c1c2c3c4c5c6c7c8c9cacbcccdcecf")!!

        coordinator.receivedState(creator, vectors.statePayload)
        assertEquals(3L, store.group(id)?.epoch)
        repeat(2) { coordinator.receivedState(creator, vectors.returnedPayload, MeshmoGroupState.NOISE_KEY_UPDATE) }
        assertEquals(15L, store.group(id)?.epoch)
        assertEquals(listOf("Marius", "Zoé 🐇"), store.group(id)?.members?.map { it.nickname })
        assertEquals(1, eve.joined.size)

        assertEquals(MeshmoGroupResult.OK, coordinator.leave(id))
        coordinator.receivedState(creator, vectors.returnedPayload, MeshmoGroupState.NOISE_KEY_UPDATE)
        assertNull(store.group(id))
    }

    // MARK: - Store

    @Test
    fun `groups and keys survive a restart, in the order they were joined`() {
        val id = groupOfThree()
        val second = alice.coordinator.create("Deuxième").second!!
        val key = alice.store.key(id)!!
        val before = alice.store.groups.value
        alice.restart()
        assertEquals(before, alice.store.groups.value)
        assertEquals(listOf("Lapins", "Deuxième"), alice.store.groups.value.map { it.name })
        assertArrayEquals(key, alice.store.key(id))
        assertEquals(second, alice.store.group(second.conversationID))
        // The restarted phone still seals for its group.
        assertEquals(MeshmoGroupResult.OK, alice.coordinator.send(second.conversationID, "encore là"))
    }

    @Test
    fun `the store refuses a malformed group, a wrong key size and a change of creator`() {
        val id = groupOfThree()
        val group = alice.group(id)!!
        val key = alice.store.key(id)!!
        assertFalse(alice.store.upsert(group, ByteArray(31)))
        assertFalse(alice.store.upsert(group.with(members = emptyList()), key))
        assertFalse(alice.store.upsert(group.with(members = group.members.drop(1)), key))
        val seventeen = group.members + (0 until 14).map { MeshmoGroupMember("%064x".format(it), ByteArray(32), "n$it") }
        assertFalse(alice.store.upsert(group.with(members = seventeen), key))
        assertFalse(alice.store.upsert(MeshmoGroup(id, group.name, group.epoch, group.members, bob.fingerprint), key))
        assertFalse(alice.store.upsert(MeshmoGroup(ByteArray(15), "court", 1, group.members, alice.fingerprint), key))
        assertEquals(group, alice.group(id))
        assertNull(alice.store.rotateKey(ByteArray(16), group.members) { _, _ -> error("Unknown group") })
    }

    @Test
    fun `a group whose key is gone is not loaded`() {
        val id = groupOfThree()
        context.getSharedPreferences(alice.prefs, Context.MODE_PRIVATE).edit()
            .remove("key." + MeshmoGroupBytes.hex(id)).commit()
        alice.restart()
        assertTrue(alice.store.groups.value.isEmpty())
    }

    @Test
    fun `the panic wipe leaves no group and no key`() {
        val id = groupOfThree()
        assertTrue(alice.store.wipe())
        assertTrue(alice.store.groups.value.isEmpty())
        assertNull(alice.store.key(id))
        assertTrue(context.getSharedPreferences(alice.prefs, Context.MODE_PRIVATE).all.isEmpty())
        alice.restart()
        assertTrue(alice.store.groups.value.isEmpty())
        assertEquals(MeshmoGroupResult.UNKNOWN_GROUP, alice.coordinator.send(MeshmoGroup.CONVERSATION_PREFIX + MeshmoGroupBytes.hex(id), "x"))
    }
}

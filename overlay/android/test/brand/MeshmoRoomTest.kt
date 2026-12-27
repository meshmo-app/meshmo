package com.bitchat.android.brand

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.bitchat.android.model.BitchatMessage
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.nio.ByteBuffer
import java.util.Date
import java.util.UUID

/** Public antenna room "Plus loin" (docs/PUBLIC-ROOM-ANTENNA.md). */
@RunWith(RobolectricTestRunner::class)
class MeshmoRoomTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val store = MeshmoLxmfStore(context.getSharedPreferences("meshmo-room-test", Context.MODE_PRIVATE))

    @After
    fun tearDown() {
        store.clear()
    }

    // Shared vector, also in docs/PUBLIC-ROOM-ANTENNA.md and tests/test_meshmo_room.py.
    private val vectorId = "00112233-4455-6677-8899-AABBCCDDEEFF"
    private val vectorTimestamp = 1796817600000L
    private val vectorNickname = "Léa"
    private val vectorText = "Quelqu’un m’entend ? 📡"
    private val vectorPublicKey =
        "8f40c5adb68f25624ae5b214ea767a6ec94d829d3d7b5e1ad1ba6f3e2138285f" +
            "29acbae141bccaf0b22e1a94d34d0bc7361e526d0bfe12c89794bc9322966dd7"
    private val vectorAddress = "fae321c442e3c9bdcd7a3e79d850e03c"
    private val vectorMessage =
        "0100112233445566778899aabbccddeeff000001a25aacbe00" + vectorPublicKey + "044cc3a961" +
            "5175656c7175e28099756e206de28099656e74656e64203f20f09f93a1" +
            "fd95d67d8f1563548c7e6fa84cad45f5e5b51cf6207487120da5fa2888e20232" +
            "b59ad012faf7e1f310ba9c82162bf6d62527aceb312484c845454a2a588aa300"

    @Test
    fun `shared vector has the documented layout and gives the LXMF address`() {
        val data = MeshmoLxmfAddressCodec.unhex(vectorMessage)
        assertEquals(187, data.size)
        val buffer = ByteBuffer.wrap(data)
        assertEquals(1, buffer.get().toInt())
        val id = ByteArray(16).also { buffer.get(it) }
        val uuid = ByteBuffer.wrap(id).let { UUID(it.long, it.long) }
        assertEquals(vectorId, uuid.toString().uppercase())
        assertEquals(vectorTimestamp, buffer.long)
        val key = ByteArray(64).also { buffer.get(it) }
        assertEquals(vectorPublicKey, MeshmoLxmfAddressCodec.hex(key))
        val nameLength = buffer.get().toInt()
        val name = ByteArray(nameLength).also { buffer.get(it) }
        assertEquals(vectorNickname, String(name, Charsets.UTF_8))
        val text = ByteArray(buffer.remaining() - 64).also { buffer.get(it) }
        assertEquals(vectorText, String(text, Charsets.UTF_8))
        // The address the room shows, and the one "Écrire en privé" writes to, is derived here.
        assertEquals(vectorAddress, MeshmoLxmfAddressCodec.hex(MeshmoLxmfAddressCodec.deliveryHash(key)))
        assertTrue(MeshmoRoomRules.isPublicKey(vectorPublicKey))
        assertArrayEquals(key, MeshmoLxmfAddressCodec.unhex(vectorPublicKey))
    }

    @Test
    fun `public keys are 128 lowercase hex digits`() {
        assertFalse(MeshmoRoomRules.isPublicKey(vectorPublicKey.uppercase()))
        assertFalse(MeshmoRoomRules.isPublicKey(vectorPublicKey.drop(2)))
        assertFalse(MeshmoRoomRules.isPublicKey(vectorPublicKey + "00"))
        assertFalse(MeshmoRoomRules.isPublicKey("g" + vectorPublicKey.drop(1)))
    }

    @Test
    fun `text over 240 UTF-8 bytes is refused, never cut`() {
        val gate = { text: String -> MeshmoRoomRules.gate(text, online = true, addressReady = true) }
        assertEquals(MeshmoRoomRules.Gate.READY, gate("a".repeat(240)))
        assertEquals(MeshmoRoomRules.Gate.TOO_LONG, gate("a".repeat(241)))
        assertEquals(MeshmoRoomRules.Gate.READY, gate("é".repeat(120)))
        assertEquals(MeshmoRoomRules.Gate.TOO_LONG, gate("é".repeat(121)))
        assertEquals(MeshmoRoomRules.Gate.READY, gate("📡".repeat(60)))
        assertEquals(MeshmoRoomRules.Gate.TOO_LONG, gate("📡".repeat(60) + "a"))
        assertEquals(29, MeshmoRoomRules.textBytes(vectorText))
        assertTrue(MeshmoRoomRules.blocksComposer(MeshmoRoomRules.Gate.TOO_LONG))
    }

    @Test
    fun `nickname is cut to 24 bytes on a character boundary`() {
        val bytes = { name: String -> name.toByteArray(Charsets.UTF_8).size }
        assertEquals("a".repeat(24), MeshmoRoomRules.truncateNickname("a".repeat(30)))
        assertEquals("a".repeat(23), MeshmoRoomRules.truncateNickname("a".repeat(23) + "é"))
        assertEquals("é".repeat(12), MeshmoRoomRules.truncateNickname("é".repeat(13)))
        assertEquals("📡".repeat(6), MeshmoRoomRules.truncateNickname("📡".repeat(7)))
        assertEquals(vectorNickname, MeshmoRoomRules.truncateNickname(vectorNickname))
        assertEquals("", MeshmoRoomRules.truncateNickname(""))
        val mixed = MeshmoRoomRules.truncateNickname("Zoé 📡 la bricoleuse du port")
        assertTrue(bytes(mixed) <= MeshmoRoomRules.MAX_NICKNAME_BYTES)
        assertEquals("Zoé 📡 la bricoleuse ", mixed)
    }

    @Test
    fun `sending waits for the antenna, the address and 30 seconds`() {
        assertEquals(30_000L, MeshmoRoomRules.SEND_SPACING_MS)
        val gate = MeshmoRoomRules::gate
        assertEquals(MeshmoRoomRules.Gate.OFFLINE, gate("hello", false, true, null))
        assertEquals(MeshmoRoomRules.Gate.OFFLINE, gate("hello", false, false, null))
        assertEquals(MeshmoRoomRules.Gate.PREPARING, gate("hello", true, false, null))
        assertEquals(MeshmoRoomRules.Gate.READY, gate("hello", true, true, null))
        assertEquals(MeshmoRoomRules.Gate.WAIT, gate("hello", true, true, 29_999L))
        assertEquals(MeshmoRoomRules.Gate.READY, gate("hello", true, true, 30_000L))
        assertEquals(MeshmoRoomRules.Gate.EMPTY, gate("   ", true, true, null))
        assertEquals(MeshmoRoomRules.Gate.COMMAND, gate("/msg @ana hi", true, true, null))
        assertTrue(MeshmoRoomRules.blocksComposer(MeshmoRoomRules.Gate.OFFLINE))
        assertTrue(MeshmoRoomRules.blocksComposer(MeshmoRoomRules.Gate.PREPARING))
        assertFalse(MeshmoRoomRules.blocksComposer(MeshmoRoomRules.Gate.READY))
        // During the 30 s wait sending is off; commands are told after a tap.
        assertTrue(MeshmoRoomRules.blocksComposer(MeshmoRoomRules.Gate.WAIT))
        assertFalse(MeshmoRoomRules.blocksComposer(MeshmoRoomRules.Gate.COMMAND))
    }

    @Test
    fun `wait counts whole seconds down to 0`() {
        assertEquals(0, MeshmoRoomRules.waitSeconds(null))
        assertEquals(30, MeshmoRoomRules.waitSeconds(0L))
        assertEquals(30, MeshmoRoomRules.waitSeconds(1L))
        assertEquals(29, MeshmoRoomRules.waitSeconds(1_000L))
        assertEquals(1, MeshmoRoomRules.waitSeconds(29_999L))
        assertEquals(0, MeshmoRoomRules.waitSeconds(30_000L))
        assertEquals(0, MeshmoRoomRules.waitSeconds(3_600_000L))
    }

    @Test
    fun `room channel is apart from typed rooms and area rooms`() {
        assertTrue(MeshmoRoomRules.isRoom("meshmo.room.v1"))
        assertFalse(MeshmoRoomRules.isRoom("#meshmo.room.v1"))
        assertFalse(MeshmoRoomRules.isRoom("geo:u09tun"))
        assertFalse(MeshmoRoomRules.isRoom(null))
    }

    @Test
    fun `a nickname that reads as mine is told apart`() {
        assertEquals("Ana", MeshmoRoomRules.displayName("Ana", vectorAddress, "Léa"))
        assertEquals("Léa (fae3)", MeshmoRoomRules.displayName("Léa", vectorAddress, "Léa"))
        assertEquals("Léa (fae3)", MeshmoRoomRules.displayName("Léa#1234", vectorAddress, "Léa"))
        assertEquals("fae3", MeshmoRoomRules.displayName(" \u0007 ", vectorAddress, "Léa"))
        assertEquals("Ana", MeshmoRoomRules.displayName("A\u0000na", vectorAddress, null))
        // Case is ignored.
        assertEquals("LÉA (fae3)", MeshmoRoomRules.displayName("LÉA", vectorAddress, "Léa"))
    }

    @Test
    fun `invisible and bidirectional characters are removed from nicknames`() {
        assertEquals("Ana", MeshmoRoomRules.cleanNickname("A\u200Bna"))
        assertEquals("Ana", MeshmoRoomRules.cleanNickname("\u202EAna\u202C"))
        assertEquals("Ana", MeshmoRoomRules.cleanNickname("\uFEFFAna\u2066"))
        assertEquals("Zoé 📡", MeshmoRoomRules.cleanNickname("Zoé 📡"))
        // A zero-width space no longer hides a copy of my name.
        assertEquals("Léa (fae3)", MeshmoRoomRules.displayName("Lé\u200Ba", vectorAddress, "Léa"))
        assertEquals("fae3", MeshmoRoomRules.displayName("\u200B\u200E", vectorAddress, "Léa"))
    }

    @Test
    fun `a nickname that copies a contact gets the start of the address`() {
        val contacts = listOf("Bob", "Zoé")
        assertEquals("bob (fae3)", MeshmoRoomRules.displayName("bob", vectorAddress, "Léa", contacts))
        assertEquals("Zoé (fae3)", MeshmoRoomRules.displayName("Zo\u200Bé", vectorAddress, null, contacts))
        assertEquals("Ana", MeshmoRoomRules.displayName("Ana", vectorAddress, "Léa", contacts))
        assertEquals("Bobby", MeshmoRoomRules.displayName("Bobby", vectorAddress, "Léa", contacts))
    }

    @Test
    fun `block list keeps author keys and is wiped with the store`() {
        val other = "ab".repeat(64)
        assertTrue(store.blockedRoomAuthors().isEmpty())
        assertTrue(store.blockRoomAuthor(vectorPublicKey, "Léa"))
        assertTrue(store.blockRoomAuthor(other, ""))
        assertEquals(mapOf(vectorPublicKey to "Léa", other to ""), store.blockedRoomAuthors())
        // Anything but a public key is refused.
        assertFalse(store.blockRoomAuthor(vectorAddress, "Léa"))
        assertFalse(store.blockRoomAuthor(vectorPublicKey.uppercase(), "Léa"))
        assertTrue(store.unblockRoomAuthor(other))
        assertEquals(setOf(vectorPublicKey), store.blockedRoomAuthors().keys)
        // Other entries of the store are not read as blocks.
        assertTrue(store.bind("lxmf_$vectorAddress", vectorAddress))
        assertEquals(setOf(vectorPublicKey), store.blockedRoomAuthors().keys)
        assertTrue(store.clear())
        assertTrue(store.blockedRoomAuthors().isEmpty())
    }

    @Test
    fun `blocking removes the author's messages and relabels the rest`() {
        fun message(id: String, address: String) = BitchatMessage(
            id = MeshmoRoomRules.localId(id, 0),
            sender = address.take(4),
            content = "hi",
            timestamp = Date(0),
            senderPeerID = MeshmoLxmfLinkRules.LXMF_CONTACT_PREFIX + address,
            channel = MeshmoRoomRules.CHANNEL,
        )
        val other = "0123456789abcdef0123456789abcdef"
        val messages = listOf(message("a", vectorAddress), message("b", other), message("c", vectorAddress))
        val kept = MeshmoRoomRules.withoutAuthor(messages, vectorAddress, 1)
        assertEquals(listOf("antenna-room:B:1"), kept.map { it.id })
        assertEquals(listOf(MeshmoLxmfLinkRules.LXMF_CONTACT_PREFIX + other), kept.map { it.senderPeerID })
        // Messages already read stay so once the author is blocked.
        assertEquals(0, MeshmoRoomRules.unreadWithoutAuthor(messages, vectorAddress, 0))
        assertEquals(0, MeshmoRoomRules.unreadWithoutAuthor(messages, vectorAddress, 1))
        assertEquals(1, MeshmoRoomRules.unreadWithoutAuthor(messages, vectorAddress, 2))
    }
}

class BrandNicknameDraftTest {
    private val family = "👨‍👩‍👧‍👦"

    @Test fun limitsApplyToGraphemesAfterComposition() {
        val base = "a".repeat(23)
        for (last in listOf("e\u0301", "🇫🇷", "🌱", "👍🏽", family, "界")) {
            val name = base + last
            val draft = BrandNicknameDraft(" $name ")
            assertEquals(24, draft.characters)
            assertTrue(draft.canSave)
            assertEquals(name, draft.value)
            assertEquals(base, draft.room)
            assertEquals(BrandNicknameDraft.Error.LENGTH, BrandNicknameDraft(name + "x").error)
        }
        assertFalse(BrandNicknameDraft(" ").canSave)
        assertEquals(BrandNicknameDraft.Error.INVALID, BrandNicknameDraft(base + "\uD83C").error)
    }

    @Test fun announcementBoundaryMatchesEncoder() {
        for (size in 254..256) {
            val name = family.repeat(10) + "a".repeat(size - 250)
            val draft = BrandNicknameDraft(name)
            val bytes = com.bitchat.android.model.IdentityAnnouncement(name, ByteArray(32), ByteArray(32)).encode()
            assertEquals(size <= 255, draft.canSave)
            assertEquals(draft.canSave, bytes != null)
            if (bytes != null) assertArrayEquals(name.toByteArray(), bytes.copyOfRange(2, 2 + size))
        }
    }

    @Test fun aliasesKeepWholeCharacters() {
        assertEquals(family.repeat(24), BrandAliasRules.clean(family.repeat(25)))
        assertEquals("a".repeat(23) + "🌱", BrandAliasRules.clean("a".repeat(23) + "🌱x"))
        assertEquals("Léa", BrandAliasRules.clean("  Léa "))
        assertEquals("", BrandAliasRules.clean(" "))
    }

    @Test fun namesCutByTheRoomOrCodedOtherwiseDoNotPassForAContact() {
        val address = "fae3".repeat(8)
        fun shown(name: String, known: String) = MeshmoRoomRules.displayName(name, address, "Marius", listOf(known))
        for (known in listOf("Alexandrine de La Tourné", "é".repeat(20), family + "x")) {
            val cut = MeshmoRoomRules.truncateNickname(known)
            assertEquals("${MeshmoRoomRules.cleanNickname(cut)} (fae3)", shown(cut, known))
        }
        assertEquals("Le\u0301a (fae3)", shown("Le\u0301a", "Léa"))
        assertEquals("Le\u0301o", shown("Le\u0301o", "Léa"))
    }

    @Test fun transmittedPrefixesMatchPreview() {
        val six = "📡".repeat(6)
        val sixteen = "📡".repeat(16)
        for ((name, room, roster) in listOf(
            Triple(six, six, six), Triple(six + "x", six, six + "x"),
            Triple(sixteen, six, sixteen), Triple(sixteen + "x", six, sixteen),
            Triple(family + "x", "👨‍👩‍👧", family + "x"),
            Triple("🏴\uDB40\uDC67\uDB40\uDC62\uDB40\uDC65\uDB40\uDC6E\uDB40\uDC67\uDB40\uDC7F", "🏴", "🏴\uDB40\uDC67\uDB40\uDC62\uDB40\uDC65\uDB40\uDC6E\uDB40\uDC67\uDB40\uDC7F"),
            Triple("a" + "\u0301".repeat(40), "a" + "\u0301".repeat(11), "a" + "\u0301".repeat(31)),
            Triple("x" + family.repeat(3), "x", "x" + family.repeat(2))
        )) {
            val draft = BrandNicknameDraft(name)
            assertEquals(room, draft.room)
            assertEquals(roster, draft.roster)
            assertEquals(room, MeshmoRoomRules.truncateNickname(name))
            val member = MeshmoGroupMember("00".repeat(32), ByteArray(32), name)
            val encoded = requireNotNull(MeshmoGroupRoster.encode(listOf(member)))
            assertArrayEquals(roster.toByteArray(), encoded.copyOfRange(66, encoded.size))
            assertEquals(name, member.nickname)
        }
    }
}

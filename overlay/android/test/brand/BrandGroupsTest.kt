package com.bitchat.android.brand

import com.bitchat.android.R
import com.bitchat.android.model.BitchatMessage
import com.bitchat.android.model.BitchatMessageType
import com.bitchat.android.ui.ConversationSummary
import com.bitchat.android.ui.DirectMessageTransport
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.Date

/** Rules of the group screens: what home lists, who can be invited, what an answer says. */
@RunWith(RobolectricTestRunner::class)
class BrandGroupsTest {
    private val creator = "aa".repeat(32)
    private val zoe = "bb".repeat(32)

    private fun group(idByte: Int, name: String, members: List<Pair<String, String>> = listOf(creator to "Marius", zoe to "Zoé")) =
        MeshmoGroup(
            ByteArray(16) { idByte.toByte() },
            name,
            2,
            members.map { MeshmoGroupMember(it.first, ByteArray(32), it.second) },
            creator
        )

    private fun conversation(id: String, name: String = id) = ConversationSummary(
        conversationID = id,
        displayName = name,
        unreadCount = 0,
        latestMessageAt = 1,
        latestActivityOrder = 1,
        latestMessageType = BitchatMessageType.Message,
        latestMessagePreview = "",
        transport = DirectMessageTransport.MESH,
        nostrPubkey = null,
        identityAliases = emptySet()
    )

    private fun message(sender: String, content: String) = BitchatMessage(sender = sender, content = content, timestamp = Date(0), isPrivate = true)

    @Test
    fun `home keeps the order of the conversations and puts the silent groups last`() {
        val lapins = group(1, "Lapins")
        val silent = group(2, "Silence")
        val gone = "group_" + "0f".repeat(16)
        val rows = BrandGroupRules.rows(
            conversations = listOf(conversation("contact_a"), conversation(lapins.conversationID, "Zoé"), conversation(gone), conversation("contact_b")),
            groups = listOf(silent, lapins)
        )
        assertEquals(listOf("contact_a", lapins.conversationID, gone, "contact_b", silent.conversationID), rows.map { it.id })
        // The group's conversation is shown as the group, whatever name it was stored under.
        assertEquals("Lapins", rows[1].group?.name)
        assertEquals("Zoé", rows[1].conversation?.displayName)
        // A group that is gone leaves a plain conversation; a silent group has no conversation.
        assertNull(rows[2].group)
        assertNull(rows[4].conversation)
        assertNull(rows[0].group)
        assertTrue(BrandGroupRules.rows(emptyList(), emptyList()).isEmpty())
    }

    @Test
    fun `a group row shows who spoke last`() {
        val format = { sender: String, text: String -> "$sender : $text" }
        assertNull(BrandGroupRules.preview(null, "Marius", format))
        assertEquals("Zoé : à 18 h", BrandGroupRules.preview(message("Zoé", "à 18 h"), "Marius", format))
        assertEquals("d'accord", BrandGroupRules.preview(message("Marius", "d'accord"), "Marius", format))
        assertEquals("Tu as été ajouté", BrandGroupRules.preview(message("system", "Tu as été ajouté"), "Marius", format))
    }

    @Test
    fun `a group name is cut to 40 characters without splitting one`() {
        assertEquals("Lapins", BrandGroupRules.clippedName("Lapins"))
        assertEquals("a".repeat(40), BrandGroupRules.clippedName("a".repeat(45)))
        assertEquals("🐇".repeat(40), BrandGroupRules.clippedName("🐇".repeat(41)))
    }

    @Test
    fun `the group page lists the creator first`() {
        val listed = BrandGroupRules.members(group(1, "Lapins", listOf(zoe to "Zoé", "cc".repeat(32) to "Karim", creator to "Marius")))
        assertEquals(listOf("Marius", "Zoé", "Karim"), listed.map { it.name })
        assertEquals(listOf(true, false, false), listed.map { it.isCreator })
    }

    @Test
    fun `people in range are listed by name, without us or the blocked, with whether their phone has groups`() {
        val people = BrandGroupRules.people(
            connected = listOf("1111111111111111", "2222222222222222", "3333333333333333", "4444444444444444", "2222222222222222"),
            nicknames = mapOf("1111111111111111" to "moi", "2222222222222222" to "zoé", "3333333333333333" to "Karim", "4444444444444444" to "Inès"),
            myPeerID = "1111111111111111",
            isBlocked = { it == "4444444444444444" },
            capable = { it == "2222222222222222" },
        )
        assertEquals(listOf("Karim", "zoé"), people.map { it.name })
        assertEquals(listOf(false, true), people.map { it.supportsGroups })
        // Without a nickname, the peer id stands in.
        val unnamed = BrandGroupRules.people(listOf("5555555555555555"), mapOf("5555555555555555" to " "), "1", { false }, { true })
        assertEquals("5555555555555555", unnamed.single().name)
    }

    @Test
    fun `a member is recognised by the peer id their fingerprint starts with`() {
        val lapins = group(1, "Lapins")
        assertTrue(BrandGroupRules.isMember(lapins, zoe.take(16)))
        assertFalse(BrandGroupRules.isMember(lapins, "cc".repeat(8)))
        assertFalse(BrandGroupRules.isMember(lapins, ""))
        assertEquals(15, BrandGroupRules.MAX_INVITED)
    }

    @Test
    fun `every refusal has words of its own kind`() {
        assertNull(brandGroupMessageID(MeshmoGroupResult.OK))
        val refusals = MeshmoGroupResult.values().filter { it != MeshmoGroupResult.OK }
        assertTrue(refusals.all { brandGroupMessageID(it) != null })
        assertEquals(R.string.brand_group_error_not_connected, brandGroupMessageID(MeshmoGroupResult.PEER_NOT_CONNECTED))
        assertEquals(R.string.brand_group_error_already_member, brandGroupMessageID(MeshmoGroupResult.ALREADY_MEMBER))
        assertEquals(R.string.brand_group_error_full, brandGroupMessageID(MeshmoGroupResult.GROUP_FULL))
        assertEquals(R.string.brand_group_error_unknown, brandGroupMessageID(MeshmoGroupResult.UNKNOWN_GROUP))
    }
}

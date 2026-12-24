package com.bitchat.android.brand

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.bitchat.android.model.BitchatMessage
import com.bitchat.android.services.AppStateStore
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.Date

/**
 * What bitchat's notification manager is told of messages by antenna and in groups. It then
 * applies its own rules: nothing for a muted conversation, nor for the one on screen.
 */
@RunWith(RobolectricTestRunner::class)
class BrandNotificationsTest {
    private val app: Application = ApplicationProvider.getApplicationContext()
    private val contact = MeshmoLxmfLinkRules.LXMF_CONTACT_PREFIX + "0123456789abcdef0123456789abcdef"
    private val poster = BrandNotifications.poster
    private val isInBackground = BrandNotifications.isInBackground
    private val notices = mutableListOf<BrandNotifications.Notice>()

    @Before
    fun setUp() {
        BrandNotifications.poster = { _, notice -> notices += notice }
    }

    @After
    fun tearDown() {
        BrandNotifications.poster = poster
        BrandNotifications.isInBackground = isInBackground
        AppStateStore.setSelectedPrivateChatPeer(null)
    }

    private fun line(own: Boolean = false) = MeshmoGroupChatLine("id", "Léa", "ab".repeat(8), "salut", 1_000L, own)

    @Test
    fun `an antenna message names its conversation, the one on screen and whether the app is away`() {
        val message = BitchatMessage(sender = "LXMF", content = "bonjour", timestamp = Date(), isPrivate = true, senderPeerID = contact)
        BrandNotifications.isInBackground = { true }
        BrandNotifications.antennaMessage(app, contact, message)
        AppStateStore.setSelectedPrivateChatPeer(contact)
        BrandNotifications.isInBackground = { false }
        BrandNotifications.antennaMessage(app, contact, message)

        assertEquals(listOf(contact, contact), notices.map { it.conversationID })
        assertEquals(listOf("bonjour", "bonjour"), notices.map { it.text })
        assertEquals(listOf(true, false), notices.map { it.inBackground })
        assertEquals(listOf(null, contact), notices.map { it.openConversation })
    }

    @Test
    fun `a group is notified under its own name and conversation`() {
        val group = MeshmoGroup(ByteArray(MeshmoGroup.GROUP_ID_LENGTH) { 1 }, "Lapins", 1, emptyList(), "ab".repeat(32))
        BrandNotifications.joinedGroup(app, group, "bienvenue")
        assertEquals("Lapins", notices.single().title)
        assertEquals(group.conversationID, notices.single().conversationID)
    }

    @Test
    fun `my own lines and an old catch-up stay silent`() {
        assertTrue(BrandNotifications.isNewGroupLine(line(), nowMs = 1_000L + 5 * 60_000L))
        assertFalse(BrandNotifications.isNewGroupLine(line(), nowMs = 1_001L + 5 * 60_000L))
        assertFalse(BrandNotifications.isNewGroupLine(line(own = true), nowMs = 1_000L))
        BrandNotifications.groupLine(app, MeshmoGroup(ByteArray(16), "Lapins", 1, emptyList(), "ab"), line(own = true), nowMs = 1_000L)
        assertTrue(notices.isEmpty())
    }
}

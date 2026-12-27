package com.bitchat.android.brand

import android.Manifest
import android.app.Application
import android.app.Notification
import android.content.Context
import android.content.ContextWrapper
import android.content.res.Resources
import androidx.core.app.NotificationManagerCompat
import androidx.test.core.app.ApplicationProvider
import com.bitchat.android.R
import com.bitchat.android.identity.SecureIdentityStateManager
import com.bitchat.android.model.BitchatMessage
import com.bitchat.android.services.AppStateStore
import com.bitchat.android.ui.NotificationManager
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.Mockito
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.Date

/**
 * What bitchat's notification manager is told of messages by antenna and in groups. It then
 * applies its own rules: nothing for a muted conversation, nor for the one on screen. Then what
 * the phone shows of its notifications, hidden or not.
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
        BrandNotificationPrivacy.reset(app)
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

    /** Unit tests are built without the app's resources: a text is its number here. */
    @Suppress("DEPRECATION")
    private val phone = object : ContextWrapper(app) {
        private val texts = object : Resources(app.assets, app.resources.displayMetrics, app.resources.configuration) {
            override fun getText(id: Int): CharSequence = "text $id"
            override fun getQuantityText(id: Int, quantity: Int): CharSequence = "text $id"
            override fun getResourceName(id: Int): String = "resource $id"
        }
        override fun getResources(): Resources = texts
    }

    /** One of each kind that names someone or a place, with 2 senders and 2 rooms for the summaries. */
    private fun posted(): List<Notification> {
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        val system = app.getSystemService(Context.NOTIFICATION_SERVICE) as android.app.NotificationManager
        system.cancelAll()
        // The list of muted conversations needs the AndroidKeyStore: nothing is muted here.
        val manager = Mockito.mockConstruction(SecureIdentityStateManager::class.java).use {
            NotificationManager(phone, NotificationManagerCompat.from(app))
        }
        manager.setAppBackgroundState(true)
        manager.showPrivateMessageNotification(contact, "Léa", "rendez-vous ici")
        manager.showPrivateMessageNotification(contact, "Léa", "rendez-vous demain")
        manager.showPrivateMessageNotification("ab".repeat(32), "Karim", "rendez-vous")
        manager.showGeohashNotification("u09tv", "Léa", "rendez-vous @moi", isMention = true, locationName = "Paris")
        manager.showGeohashNotification("u0nd9", "Karim", "rendez-vous", locationName = "Paris")
        manager.showMeshMentionNotification("Léa", "rendez-vous @moi")
        manager.showVerificationNotification("Vérifié", "Léa est de confiance", contact)
        return shadowOf(system).allNotifications.toList()
    }

    /** Everything a notification carries that the phone could show, its actions included. */
    private fun shownBy(notification: Notification): String {
        val extras = notification.extras
        return buildList {
            @Suppress("DEPRECATION")
            extras.keySet().forEach { key ->
                val value = extras.get(key)
                add(if (value is Array<*>) value.joinToString() else value.toString())
            }
            add(notification.tickerText?.toString().orEmpty())
            add(notification.shortcutId.orEmpty())
            notification.actions?.forEach { add(it.title.toString()) }
        }.joinToString("\n")
    }

    @Test
    @Config(sdk = [35])
    fun `hidden by default, no notification says who, what or where`() {
        val all = posted()
        assertEquals(8, all.size)
        all.forEach { notification ->
            val shown = shownBy(notification)
            listOf("Léa", "Karim", "rendez-vous", "Paris", "u09tv", "u0nd9", "dm_").forEach {
                assertFalse("$it in: $shown", shown.contains(it))
            }
            assertTrue(notification.actions.isNullOrEmpty())
            assertTrue("A tap opens the app", notification.contentIntent != null)
        }
        val titles = all.map { it.extras.getCharSequence(Notification.EXTRA_TITLE).toString() }
        assertEquals(2, titles.count { it == phone.getString(R.string.notification_private_message) })
        assertEquals(2, titles.count { it == phone.getString(R.string.brand_notification_room_hidden) })
        assertTrue("Vérifié" in titles)
    }

    @Test
    @Config(sdk = [35])
    fun `a hidden private message still opens its conversation`() {
        val intents = posted().map { shadowOf(it.contentIntent).savedIntent }
        assertTrue(intents.any { it.getStringExtra(NotificationManager.EXTRA_SENDER_NICKNAME) == "Karim" })
        assertTrue(intents.any { it.getStringExtra(NotificationManager.EXTRA_GEOHASH) == "u09tv" })
    }

    @Test
    @Config(sdk = [35])
    fun `shown on request, notifications are the ones of bitchat until a wipe`() {
        BrandNotificationPrivacy.setHidden(app, false)
        val all = posted()
        assertTrue(all.any { shownBy(it).contains("rendez-vous demain") })
        assertTrue(all.any { it.actions?.size == 2 })

        BrandNotificationPrivacy.reset(app)
        assertTrue(BrandNotificationPrivacy.isHidden(app))
        assertFalse(posted().any { shownBy(it).contains("rendez-vous") })
    }
}

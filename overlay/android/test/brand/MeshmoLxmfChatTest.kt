package com.bitchat.android.brand

import com.bitchat.android.model.BitchatMessage
import com.bitchat.android.model.BitchatMessageType
import com.bitchat.android.model.DeliveryStatus
import com.bitchat.android.services.AppStateStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowSystemClock
import java.time.Duration
import java.util.Date

/** Messages taken from the antenna are always stored, and mine go out again until confirmed. */
@RunWith(RobolectricTestRunner::class)
class MeshmoLxmfChatTest {
    private val dispatcher = StandardTestDispatcher()
    private val owner = CoroutineScope(Job() + dispatcher)
    private val storing = CoroutineScope(Job() + dispatcher)
    private val stored = mutableListOf<String>()
    private val receiver = MeshmoLxmfChat.receiver(owner, storing) { stored += it.id }
    private val incoming = MeshmoLxmf.Incoming("contact", "id-1", "hello", 1L)

    @Test
    fun `a message taken before the view model is cleared is still stored`() {
        assertTrue(receiver(incoming))
        owner.cancel()
        dispatcher.scheduler.advanceUntilIdle()

        assertEquals(listOf("id-1"), stored)
    }

    @Test
    fun `a message is left to the next view model once this one is cleared`() {
        owner.cancel()

        assertFalse(receiver(incoming))
        dispatcher.scheduler.advanceUntilIdle()
        assertTrue(stored.isEmpty())
    }

    // Sending again by antenna

    private val me = "0123456789abcdef"
    private val friend = MeshmoLxmfLinkRules.LXMF_CONTACT_PREFIX + "ab".repeat(16)
    private val now = System.currentTimeMillis()

    private fun mine(id: String, status: DeliveryStatus? = DeliveryStatus.Sending, ageMs: Long = 0) = BitchatMessage(
        id = id, sender = "me", content = "text $id", timestamp = Date(now - ageMs), isPrivate = true,
        senderPeerID = me, deliveryStatus = status,
    )

    private fun sendAgain(gapMs: Long = MeshmoResendRules.HEARD_GAP_MS): List<String> {
        val sent = mutableListOf<String>()
        runBlocking { MeshmoLxmfChat.sendAgain(listOf(friend), me, gapMs) { _, message -> sent += message.id } }
        return sent
    }

    @After
    fun clearMessages() = AppStateStore.clear()

    @Test
    fun `only my recent text messages without a confirmation go out again`() {
        val messages = listOf(
            mine("failed", DeliveryStatus.Failed("no answer")),
            mine("sent", DeliveryStatus.Sent),
            mine("delivered", DeliveryStatus.Delivered("friend", Date())),
            mine("read", DeliveryStatus.Read("friend", Date())),
            mine("old", ageMs = MeshmoResendRules.MAX_AGE_MS),
            mine("photo").copy(type = BitchatMessageType.Image),
            mine("theirs").copy(senderPeerID = friend),
            mine("system").copy(senderPeerID = null),
            mine("public").copy(isPrivate = false),
        )

        assertEquals(listOf("failed", "sent"), MeshmoResendRules.unconfirmed(messages, me, now).map { it.id })
    }

    @Test
    fun `a failed message is shown on its way again, and waits before the next try`() {
        AppStateStore.addPrivateMessage(friend, mine("resend-1", DeliveryStatus.Failed("no answer")))

        assertEquals(listOf("resend-1"), sendAgain())
        val shown = AppStateStore.privateMessages.value.getValue(friend).single()
        assertEquals(DeliveryStatus.Sending, shown.deliveryStatus)
        assertTrue(sendAgain().isEmpty())

        ShadowSystemClock.advanceBy(Duration.ofMillis(MeshmoResendRules.HEARD_GAP_MS))
        assertTrue(sendAgain(MeshmoResendRules.ONLINE_GAP_MS).isEmpty())
        assertEquals(listOf("resend-1"), sendAgain())
    }

    @Test
    fun `a few messages go out at a time, the oldest first`() {
        val ids = (1..MeshmoResendRules.MAX_AT_ONCE + 2).map { "burst-$it" }
        ids.forEach { AppStateStore.addPrivateMessage(friend, mine(it)) }

        assertEquals(ids.take(MeshmoResendRules.MAX_AT_ONCE), sendAgain())
        assertEquals(ids.drop(MeshmoResendRules.MAX_AT_ONCE), sendAgain())
    }
}

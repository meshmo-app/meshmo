package com.bitchat.android.brand

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.bitchat.android.mesh.MeshService
import com.bitchat.android.mesh.PeerInfo
import com.bitchat.android.model.BitchatMessage
import com.bitchat.android.model.DeliveryStatus
import com.bitchat.android.services.AppStateStore
import com.bitchat.android.ui.ChatState
import com.bitchat.android.ui.MeshDelegateHandler
import com.bitchat.android.ui.MessageManager
import com.bitchat.android.ui.NotificationManager
import java.util.Date
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.kotlin.any
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.times
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The checks under my messages, and the setting that keeps read receipts to myself. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class BrandReadReceiptsTest {
    private val app: Application = ApplicationProvider.getApplicationContext()
    private val at = Date(1)

    @After
    fun tearDown() {
        BrandReadReceipts.set(app, true)
        AppStateStore.clear()
    }

    @Test
    fun `one thin check when sent, two when delivered, two bold when read`() {
        assertEquals(BrandDeliveryMark.Sending, BrandDeliveryMark.of(DeliveryStatus.Sending))
        assertEquals(BrandDeliveryMark.Checks(1, bold = false), BrandDeliveryMark.of(DeliveryStatus.Sent))
        assertEquals(BrandDeliveryMark.Checks(2, bold = false), BrandDeliveryMark.of(DeliveryStatus.Delivered("Léa", at)))
        assertEquals(BrandDeliveryMark.Checks(2, bold = true), BrandDeliveryMark.of(DeliveryStatus.Read("Léa", at)))
        assertEquals(BrandDeliveryMark.Failed, BrandDeliveryMark.of(DeliveryStatus.Failed("out of range")))
        assertEquals(BrandDeliveryMark.Members(2, 3), BrandDeliveryMark.of(DeliveryStatus.PartiallyDelivered(2, 3)))
    }

    @Test
    fun `receipts are on until the person turns them off`() {
        assertTrue(BrandReadReceipts.isOn(app))
        BrandReadReceipts.set(app, false)
        assertFalse(BrandReadReceipts.isOn(app))
        assertFalse(app.getSharedPreferences("meshmo_read_receipts", Context.MODE_PRIVATE).getBoolean("on", true))
    }

    @Test
    fun `off, a read message shows as delivered and the rest does not change`() {
        val read = DeliveryStatus.Read("Léa", at)
        assertEquals(read, BrandReadReceipts.shown(read, receiptsOn = true))
        assertEquals(DeliveryStatus.Delivered("Léa", at), BrandReadReceipts.shown(read, receiptsOn = false))
        listOf(DeliveryStatus.Sending, DeliveryStatus.Sent, DeliveryStatus.Failed("x")).forEach {
            assertEquals(it, BrandReadReceipts.shown(it, receiptsOn = false))
        }
    }

    @Test
    fun `a message read on screen sends its receipt only when they are on`() {
        val peerID = "1122334455667788"
        val scope = TestScope(UnconfinedTestDispatcher())
        val state = ChatState(scope).apply { setNickname("Moi") }
        val mesh = mock<MeshService>()
        val notifications = mock<NotificationManager>()
        whenever(notifications.getAppBackgroundState()).thenReturn(false)
        whenever(notifications.getCurrentPrivateChatPeer()).thenReturn(peerID)
        whenever(mesh.hasEstablishedSession(peerID)).thenReturn(true)
        whenever(mesh.getPeerInfo(peerID)).thenReturn(
            PeerInfo(peerID, "Léa", true, true, ByteArray(32) { 1 }, null, false, System.currentTimeMillis())
        )
        val read = mutableListOf<String>()
        val handler = MeshDelegateHandler(
            state = state,
            messageManager = MessageManager(state),
            channelManager = mock(),
            privateChatManager = mock(),
            notificationManager = notifications,
            coroutineScope = scope,
            onHapticFeedback = {},
            getMyPeerID = { "self" },
            getMeshService = { mesh },
            markMessageReadLocally = read::add,
            sendsReadReceipts = { BrandReadReceipts.isOn(app) },
            reconciliationDispatcher = UnconfinedTestDispatcher(scope.testScheduler),
        )
        fun receive(id: String) = handler.didReceiveMessage(
            BitchatMessage(id = id, sender = "Léa", content = id, timestamp = at, isPrivate = true, senderPeerID = peerID)
        )

        BrandReadReceipts.set(app, false)
        receive("off")
        verify(mesh, never()).sendReadReceipt(any(), any(), any())

        BrandReadReceipts.set(app, true)
        receive("on")
        verify(mesh, times(1)).sendReadReceipt("on", peerID, "Moi")
        assertEquals("Read on this phone either way", listOf("off", "on"), read)
        scope.cancel()
    }
}

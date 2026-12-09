package com.bitchat.android.services

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.bitchat.android.model.BitchatMessage
import com.bitchat.android.ui.ChatState
import com.bitchat.android.ui.DataManager
import com.bitchat.android.ui.MessageManager
import com.bitchat.android.ui.NoiseSessionDelegate
import com.bitchat.android.ui.PrivateChatManager
import com.bitchat.android.ui.PrivateMessageOrigin
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.TestScope
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.Date
import java.util.UUID

/** A private message that arrives over BitChat BLE and over LXMF shows as one bubble. */
@RunWith(RobolectricTestRunner::class)
class LxmfIncomingAdmissionTest {
    private lateinit var context: Context
    private lateinit var databaseName: String
    private lateinit var repository: ConversationRepository

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        databaseName = "lxmf-admission-test-${UUID.randomUUID()}.db"
        repository = ConversationRepository(
            context = context,
            dispatcher = Dispatchers.Unconfined,
            databaseName = databaseName,
            storageCipher = InMemoryConversationStorageCipher()
        )
        AppStateStore.setConversationRepositoryForTest(repository)
        AppStateStore.resumePrivateConversationsAfterPanic()
        AppStateStore.clear()
    }

    @After
    fun tearDown() {
        AppStateStore.resumePrivateConversationsAfterPanic()
        AppStateStore.clear()
        AppStateStore.setConversationRepositoryForTest(null)
        repository.closeForTest()
        context.deleteDatabase(databaseName)
    }

    @Test
    fun `LXMF and BitChat native admissions display one copy in either order`() = runBlocking {
        val state = ChatState(TestScope())
        val manager = PrivateChatManager(state, MessageManager(state), DataManager(context), noiseDelegate())
        val ids = mutableListOf<String>()
        for (meshFirst in listOf(true, false)) {
            val mesh = privateMessage(UUID.randomUUID().toString().uppercase())
            val lxmf = mesh.copy(sender = "LXMF", timestamp = Date(2500L))
            ids += mesh.id
            suspend fun receiveLxmf() =
                manager.handleIncomingPrivateMessageDurably(lxmf, true, PrivateMessageOrigin.LXMF)
            if (meshFirst) {
                assertTrue(IncomingMessageAdmission.admitToAppState(mesh))
                assertFalse(receiveLxmf())
            } else {
                assertTrue(receiveLxmf())
                assertFalse(IncomingMessageAdmission.admitToAppState(mesh))
            }
        }
        assertEquals(ids, AppStateStore.privateMessages.value.getValue("peer-a").map { it.id })
    }

    @Test
    fun `LXMF arrival is stored durably by the conversation manager`() = runBlocking {
        val state = ChatState(TestScope())
        val manager = PrivateChatManager(state, MessageManager(state), DataManager(context), noiseDelegate())
        val message = privateMessage(UUID.randomUUID().toString().uppercase())

        assertTrue(manager.handleIncomingPrivateMessageDurably(message, true, PrivateMessageOrigin.LXMF))
        repository.awaitPendingWrites()

        val saved = repository.loadConversationAndWait("peer-a")
        assertEquals(listOf(message.id), saved?.chats?.getValue("peer-a")?.map { it.id })
    }

    private fun privateMessage(id: String) = BitchatMessage(
        id = id,
        sender = "alice",
        content = "secret",
        timestamp = Date(1L),
        isPrivate = true,
        senderPeerID = "peer-a"
    )

    private fun noiseDelegate() = object : NoiseSessionDelegate {
        override fun hasEstablishedSession(peerID: String) = false
        override fun initiateHandshake(peerID: String) = Unit
        override fun getMyPeerID() = "self"
    }
}
